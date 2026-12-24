package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0088 harness (package P2, owner quizzes 19.12 and 20.12): the clan dresses its own.
 * <ul>
 * <li>Q - the dressing queue: the front (tanks, the Destroyer line), the support, the others; inside a group the higher level first;</li>
 * <li>B - the book of needs: what a member gives (over its plan - to anybody; outside its goal of now - to the goals of those before
 * it), never more than is asked;</li>
 * <li>A - the common stock by the queue: the goals of now, then the plans;</li>
 * <li>G - the ready gear down the line: the first of the queue it is an upgrade for, one piece per slot, the pass;</li>
 * <li>F - the treasury's purchase: the band of levels, the weapon first, half the treasury, the higher shares;</li>
 * <li>C - the carry to a live player: who carries, when it gives up, the record that lives through a restart;</li>
 * <li>W - the wiring by the text of the sources, with spoils (a broken copy of the text must fail a check).</li>
 * </ul>
 * No game, no database, no knowledge base: only the pure rules and the texts. Run by run.ps1: args = the project root, the copy of
 * src\aibots. The last line: "CLAN NEEDS TEST ALL OK (N)" or "CLAN NEEDS TEST FAILED (...)".
 */
public class ClanNeedsTest
{
	static int _ok;
	static int _bad;

	static void check(boolean c, String what)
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
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : ".");
			final Path src = args.length > 1 ? Path.of(args[1]) : root.resolve("src").resolve("aibots");
			queue();
			book();
			allot();
			gear();
			fund();
			carry();
			wiring(src);
			System.out.println(_bad == 0 ? "CLAN NEEDS TEST ALL OK (" + _ok + ")" : "CLAN NEEDS TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("CLAN NEEDS TEST FAILED (exception " + e + ")");
		}
		System.exit(code);
	}

	static AiClanNeeds.Seat seat(String name, int rank, int level)
	{
		return new AiClanNeeds.Seat(name, rank, level);
	}

	static List<String> names(List<AiClanNeeds.Seat> q)
	{
		final List<String> out = new ArrayList<>();
		for (AiClanNeeds.Seat s : q)
		{
			out.add(s.name());
		}
		return out;
	}

	@SafeVarargs
	static <K, V> Map<K, V> map(Object... kv)
	{
		final Map<K, V> out = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 2)
		{
			@SuppressWarnings("unchecked")
			final K k = (K) kv[i];
			@SuppressWarnings("unchecked")
			final V v = (V) kv[i + 1];
			out.put(k, v);
		}
		return out;
	}

	// ---------------------------------------------------------------- Q

	static void queue()
	{
		System.out.println("Q the dressing queue (owner quiz 20.12: by the role, inside a role by the level)");
		check(AiClanNeeds.rank(true, false) == AiClanNeeds.RANK_FRONT, "a tank / a destroyer is the front");
		check(AiClanNeeds.rank(true, true) == AiClanNeeds.RANK_FRONT, "the front wins over the support (a Paladin heals - still a tank)");
		check(AiClanNeeds.rank(false, true) == AiClanNeeds.RANK_SUPPORT, "a healer / a buffer is the support");
		check(AiClanNeeds.rank(false, false) == AiClanNeeds.RANK_DAMAGE, "a damage dealer / a battle mage is the damage");
		check((AiClanNeeds.RANK_FRONT < AiClanNeeds.RANK_DAMAGE) && (AiClanNeeds.RANK_DAMAGE < AiClanNeeds.RANK_SUPPORT), "ADR-0091 (owner quiz 21.12): the front, then the damage, then the support");
		check(AiClanNeeds.DESTROYERS.equals(Set.of(45, 46, 113)), "the destroyers: Orc Raider 45, Destroyer 46, Titan 113");
		final List<AiClanNeeds.Seat> q = AiClanNeeds.queue(List.of(seat("Mage40", 1, 40), seat("Heal20", 2, 20), seat("Tank22", 0, 22), seat("Dest25", 0, 25), seat("Buff31", 2, 31), seat("Arch60", 1, 60)));
		check(names(q).equals(List.of("Dest25", "Tank22", "Arch60", "Mage40", "Buff31", "Heal20")), "the order: front 25, 22; damage 60, 40; support 31, 20 - " + names(q));
		check(names(AiClanNeeds.queue(List.of(seat("Bb", 0, 30), seat("Aa", 0, 30)))).equals(List.of("Aa", "Bb")), "the same role and level: by the name (a stable order)");
		check(names(AiClanNeeds.queue(List.of(seat("Rest80", 2, 80), seat("Tank20", 0, 20)))).equals(List.of("Tank20", "Rest80")), "a tank of 20 stands before anybody of 80: the role first");
		check(AiClanNeeds.queue(List.of()).isEmpty(), "an empty clan - an empty queue");
	}

	// ---------------------------------------------------------------- B

	static void book()
	{
		System.out.println("B the book of needs and what a member gives");
		check(AiClanNeeds.items(map(57, 5000, 1864, 10, 1865, 0)).equals(map(1864, 10)), "items: no adena, no empty rows");
		check(AiClanNeeds.less(map(1864, 10, 1865, 4), map(1864, 3, 1865, 9)).equals(map(1864, 7)), "less: what was taken already is not asked again");
		check(AiClanNeeds.less(map(1864, 10), Map.of()).equals(map(1864, 10)), "less: nothing taken - the need as it is");
		check(AiClanNeeds.over(map(1864, 10), map(1864, 13, 1870, 2)).equals(map(1864, 3, 1870, 2)), "over: taken above the goal goes off the plan");
		final Map<String, Map<Integer, Integer>> goals = map("Tank", map(1864, 10), "Heal", map(1864, 5, 1870, 1), "Mage", map(1880, 7));
		final Map<String, Map<Integer, Integer>> plans = map("Tank", map(1864, 100), "Heal", Map.of(), "Mage", map(1870, 2));
		check(AiClanNeeds.book(goals, plans, "Mage").equals(map(1864, 115, 1870, 1)), "book: the goals and the plans of everybody but the giver - " + AiClanNeeds.book(goals, plans, "Mage"));
		check(AiClanNeeds.book(goals, plans, "").get(1880) == 7, "book: no giver - everybody");
		final List<AiClanNeeds.Seat> q = AiClanNeeds.queue(List.of(seat("Tank", 0, 22), seat("Heal", 1, 21), seat("Mage", 2, 30)));
		check(AiClanNeeds.above(q, goals, "Mage").equals(map(1864, 15, 1870, 1)), "above: the goals of now of those before the giver");
		check(AiClanNeeds.above(q, goals, "Tank").isEmpty(), "above: nobody stands before the first");
		check(AiClanNeeds.above(q, goals, "Heal").equals(map(1864, 10)), "above: the plans are not counted, only the goals of now");
		// free: what a member holds outside its goal of now.
		final Map<Integer, Integer> free = AiClanNeeds.free(map(1864, 50, 1870, 3, 1458, 600, 9000, 1, 5550, 2), map(1864, 20), map(1864, 5), Set.of(5550), map(1458, 400), 9000);
		check(free.equals(map(1864, 25, 1870, 3, 1458, 200)), "free: over the goal's whole need (used + lacks), over the Luxury crystals, no hoard, one recipe its own - " + free);
		check(AiClanNeeds.free(map(1864, 20), map(1864, 20), map(1864, 30), Set.of(), Map.of(), 0).isEmpty(), "free: a goal that still lacks the item gives none of it");
		check(AiClanNeeds.free(map(9000, 3), Map.of(), Map.of(), Set.of(), Map.of(), 9000).equals(map(9000, 2)), "free: spare copies of the goal's recipe are free, one stays");
		// toGive.
		final Map<Integer, Integer> none = Map.of();
		check(AiClanNeeds.toGive(map(1864, 30), map(1864, 30), map(1864, 20), none, none).equals(map(1864, 20)), "give: the spare - what the book asks, not more");
		check(AiClanNeeds.toGive(map(1864, 30), map(1864, 30), map(1864, 20), none, map(1864, 15)).equals(map(1864, 5)), "give: less what the stock holds already");
		check(AiClanNeeds.toGive(map(1864, 30), map(1864, 30), map(1864, 20), none, map(1864, 25)).isEmpty(), "give: the stock covers the book - nothing");
		check(AiClanNeeds.toGive(none, map(1864, 40), map(1864, 100), none, none).isEmpty(), "give: the stock of its own plan is not given to the plans of the others");
		check(AiClanNeeds.toGive(none, map(1864, 40), map(1864, 100), map(1864, 25), none).equals(map(1864, 25)), "give: but it is given to the goals of now of those before it in the queue");
		check(AiClanNeeds.toGive(none, map(1864, 40), map(1864, 100), map(1864, 60), none).equals(map(1864, 40)), "give: never more than it holds outside its goal");
		check(AiClanNeeds.toGive(map(1864, 10), map(1864, 40), map(1864, 100), map(1864, 25), none).equals(map(1864, 25)), "give: the spare and the help are one pile - the larger ask, not the sum");
		check(AiClanNeeds.toGive(map(1864, 30), map(1864, 40), map(1864, 100), map(1864, 25), none).equals(map(1864, 30)), "give: the spare for the book above the front's ask");
		check(AiClanNeeds.toGive(map(1870, 3), map(1870, 3), none, none, none).isEmpty(), "give: what nobody lacks stays (the Market, as before)");
		check(AiClanNeeds.toGive(map(1864, 5), map(1864, 5, 1870, 9), map(1864, 9, 1870, 4), map(1870, 4), map(1870, 1)).equals(map(1864, 5, 1870, 3)), "give: every item by its own ask");
	}

	// ---------------------------------------------------------------- A

	static void allot()
	{
		System.out.println("A the common stock by the queue");
		final List<AiClanNeeds.Seat> q = AiClanNeeds.queue(List.of(seat("Tank", 0, 22), seat("Dest", 0, 25), seat("Heal", 1, 21), seat("Mage", 2, 30)));
		final Map<String, Map<Integer, Integer>> goals = map("Tank", map(1864, 10, 1870, 2), "Dest", map(1864, 10), "Heal", map(1864, 10), "Mage", map(1880, 1));
		Map<Integer, Integer> stock = new HashMap<>(Map.of(1864, 15, 1870, 5, 1880, 3));
		Map<String, Map<Integer, Integer>> out = AiClanNeeds.allot(q, goals, stock);
		check(out.get("Dest").equals(map(1864, 10)) && out.get("Tank").equals(map(1864, 5, 1870, 2)) && !out.containsKey("Heal"), "one tier: the first of the queue is filled first, the next gets the rest - " + out);
		check(out.get("Mage").equals(map(1880, 1)), "one tier: an item only one member lacks goes to him wherever he stands");
		check(stock.equals(Map.of(1864, 0, 1870, 3, 1880, 2)), "one tier: what is given out is off the stock - " + stock);
		final Map<String, Map<Integer, Integer>> plans = map("Tank", map(1864, 50), "Dest", map(1864, 50), "Heal", Map.of(), "Mage", map(1870, 4));
		stock = new HashMap<>(Map.of(1864, 40, 1870, 5));
		final Map<Integer, Integer> before = new HashMap<>(stock);
		out = AiClanNeeds.allot(q, goals, plans, stock);
		check(stock.equals(before), "two tiers: the stock of the caller is not changed");
		check(out.get("Heal").equals(map(1864, 10)), "two tiers: the healer's goal of now is filled before anybody's plan - " + out);
		check(out.get("Dest").equals(map(1864, 20)) && out.get("Tank").equals(map(1864, 10, 1870, 2)), "two tiers: the rest goes to the plan of the first of the queue (10 for the goal + 10 for the plan)");
		check(out.get("Mage").equals(map(1870, 3)), "two tiers: the mage's plan gets what the goals left of 1870");
		check(AiClanNeeds.allot(q, goals, plans, new HashMap<>()).isEmpty(), "an empty stock - nobody gets anything");
		check(AiClanNeeds.allot(q, Map.of(), Map.of(), new HashMap<>(Map.of(1864, 9))).isEmpty(), "nobody lacks anything - the stock stays");
	}

	// ---------------------------------------------------------------- G

	static void gear()
	{
		System.out.println("G the ready gear down the line");
		check(!AiClanNeeds.upgrade(0, 0) && AiClanNeeds.upgrade(1, 0), "a piece nobody may wear (score 0) is no upgrade; any piece is one for an empty slot");
		check(!AiClanNeeds.upgrade(1_050, 1_000) && AiClanNeeds.upgrade(1_051, 1_000), "an upgrade beats the worn piece by more than 5 %");
		final int weapon = AiBrain.worstSlot("weapon", new long[AiBrain.SLOTS.length]);
		final int chest = AiBrain.worstSlot("chest", new long[AiBrain.SLOTS.length]);
		check((weapon >= 0) && (chest >= 0) && (weapon != chest), "the slots of AiBrain.SLOTS: a weapon and a chest");
		final List<AiClanNeeds.Seat> q = AiClanNeeds.queue(List.of(seat("Tank", 0, 22), seat("Dest", 0, 25), seat("Mage", 2, 30)));
		final Map<String, long[]> worn = new HashMap<>();
		for (String n : List.of("Tank", "Dest", "Mage"))
		{
			worn.put(n, new long[AiBrain.SLOTS.length]);
		}
		worn.get("Dest")[weapon] = 900;
		// Pieces: 1 - a sword 1000, 2 - a sword 1200, 3 - a chest 800, 4 - a robe only the mage wears.
		final Map<String, List<AiClanNeeds.View>> views = new HashMap<>();
		views.put("Dest", List.of(new AiClanNeeds.View(1, "weapon", 1000), new AiClanNeeds.View(2, "weapon", 1200), new AiClanNeeds.View(3, "chest", 800)));
		views.put("Tank", List.of(new AiClanNeeds.View(1, "weapon", 1000), new AiClanNeeds.View(2, "weapon", 1200), new AiClanNeeds.View(3, "chest", 800)));
		views.put("Mage", List.of(new AiClanNeeds.View(4, "chest", 500)));
		Map<Integer, String> to = AiClanNeeds.assign(q, worn, views);
		check("Dest".equals(to.get(2)) && "Dest".equals(to.get(3)), "the first of the queue takes its best piece of every slot - " + to);
		check("Tank".equals(to.get(1)), "the next of the queue takes what is left");
		check("Mage".equals(to.get(4)), "a piece only the last one wears goes to him");
		check(worn.get("Dest")[weapon] == 900, "the worn scores of the caller are not changed");
		views.put("Dest", List.of(new AiClanNeeds.View(1, "weapon", 940)));
		views.put("Tank", List.of(new AiClanNeeds.View(1, "weapon", 940)));
		to = AiClanNeeds.assign(q, worn, views);
		check("Tank".equals(to.get(1)), "a piece 4 % better than the first one's own is not his - the next one of the queue gets it");
		views.put("Tank", List.of());
		check(!AiClanNeeds.assign(q, worn, views).containsKey(1), "a piece nobody would wear waits for nobody (the Market, as before)");
		// Two rings: the worse finger first.
		final long[] rings = new long[AiBrain.SLOTS.length];
		final Map<String, long[]> wornR = new HashMap<>(Map.of("Tank", rings));
		final Map<String, List<AiClanNeeds.View>> viewsR = new HashMap<>(Map.of("Tank", List.of(new AiClanNeeds.View(7, "finger", 300), new AiClanNeeds.View(8, "finger", 300), new AiClanNeeds.View(9, "finger", 300))));
		final Map<Integer, String> toR = AiClanNeeds.assign(List.of(seat("Tank", 0, 22)), wornR, viewsR);
		check(toR.size() == 2, "three equal rings: two fingers - two rings, the third is left - " + toR);
		check(!AiClanNeeds.passed(0, AiClanStock.PASS_MS, AiClanStock.PASS_MS) && AiClanNeeds.passed(0, AiClanStock.PASS_MS + 1, AiClanStock.PASS_MS), "the pass: after " + AiClanStock.PASS_HOURS + " hours the next one of the queue");
		check((AiClanStock.PASS_HOURS == 6) && (AiClanStock.GEAR_TAKE == 4) && (AiClanStock.GEAR_GIVE == 6), "the numbers: 6 hours, 4 pieces taken and 6 given a visit");
		check(AiClanStock.CLAN_OWNER.contains("#"), "the clan as an owner: a name no character can have");
	}

	// ---------------------------------------------------------------- F

	static AiClanFund.Offer offer(int item, String slot, long score, int price)
	{
		return new AiClanFund.Offer(item, slot, score, price);
	}

	static List<AiClanFund.Offer> offers()
	{
		return List.of(offer(1, "weapon", 900, 1_400_000), offer(2, "weapon", 700, 300_000), offer(3, "chest", 800, 180_000), offer(4, "chest", 850, 299_000), offer(5, "gloves", 100, 20_000));
	}

	static void fund()
	{
		System.out.println("F the treasury dresses the first of the queue (owner quiz 19.12: the middle D together)");
		check(!AiClanFund.inBand(19) && AiClanFund.inBand(20) && AiClanFund.inBand(39) && !AiClanFund.inBand(40), "the band: 20 - 39 (D is worn from 20, from 40 the way is C)");
		check((AiClanFund.budget(1_000_000, 0) == 500_000) && (AiClanFund.budget(0, 0) == 0) && (AiClanFund.budget(-5, 0) == 0), "one piece - at most half the treasury");
		check((AiClanFund.budget(1_000_000, 400_000) == 300_000) && (AiClanFund.budget(1_000_000, 2_000_000) == 0) && (AiClanFund.budget(1_000_000, -7) == 500_000), "the adena of the leader's errand (the clan's level, its skills) is not spent on gear");
		check(AiClanFund.without(offers(), Set.of()).size() == 5, "the member buys nothing itself - every offer stands");
		check(AiClanFund.without(offers(), Set.of("weapon")).stream().noneMatch(o -> o.slot().equals("weapon")) && (AiClanFund.without(offers(), Set.of("weapon")).size() == 3), "the member buys its weapon itself on this trip - the clan pays for another slot");
		check(AiClanFund.without(offers(), Set.of("weapon", "chest", "gloves")).isEmpty(), "the member buys every offered slot itself - no order");
		check(AiClanFund.slotsOf(List.of()).isEmpty(), "no purchases of its own - no slots");
		final List<AiClanFund.Offer> offers = offers();
		check(AiClanFund.choose(offers, 2_000_000).item() == 1, "the weapon first, the best one the money reaches");
		check(AiClanFund.choose(offers, 500_000).item() == 2, "the best weapon is too dear - the weapon the money reaches");
		check(AiClanFund.choose(offers, 299_000).item() == 4, "no weapon within the money - the armor: the best chest");
		check(AiClanFund.choose(offers, 200_000).item() == 3, "the best chest is too dear - the chest the money reaches");
		check(AiClanFund.choose(offers, 50_000).item() == 5, "only the gloves are within the money - the gloves");
		check(AiClanFund.choose(offers, 10_000) == null, "nothing within the money - the clan saves");
		check(AiClanFund.choose(List.of(), 9_999_999) == null, "nothing to buy - no order");
		check(AiClanFund.choose(List.of(offer(8, "chest", 500, 90), offer(9, "chest", 500, 70)), 100).item() == 9, "two equal pieces - the cheaper one");
		check(AiClanFund.SLOTS.equals(List.of("weapon", "chest", "legs", "head", "gloves", "feet")), "the slots: the weapon, then the armor; no jewels");
		check(Math.abs(AiClanFund.share(0.05, true) - 0.10) < 1e-9, "dressing: the lowest share 5 % becomes 10 %");
		check(Math.abs(AiClanFund.share(0.20, true) - 0.40) < 1e-9, "dressing: the highest share 20 % becomes 40 %");
		check(Math.abs(AiClanFund.share(0.35, true) - 0.40) < 1e-9, "dressing: never above 40 %");
		check(Math.abs(AiClanFund.share(0.12, false) - 0.12) < 1e-9, "not dressing: the share as it was");
		check(!AiClanFund.dressing((String) null, 1000) && !AiClanFund.dressing("junk", 1000), "no mark or a broken one - not dressing");
		check(AiClanFund.dressing("2000", 1000) && !AiClanFund.dressing("1000", 1000) && !AiClanFund.dressing("500", 1000), "the mark holds until its time");
		check(AiClanFund.DRESS_MS == (2 * 3_600_000L), "the mark lives 2 hours after the last visit that found somebody waiting");
	}

	// ---------------------------------------------------------------- C

	static void carry()
	{
		System.out.println("C a chief brings the piece to a live player (owner quiz 20.12)");
		check(AiClanBring.mayCarry(true, true, true), "a chief carries");
		check(!AiClanBring.mayCarry(false, true, true), "a plain member does not while the clan has bot chiefs");
		check(AiClanBring.mayCarry(false, true, false), "no bot is a chief (a live leader, no officers) - any full member carries");
		check(!AiClanBring.mayCarry(false, false, false), "an academy pupil never carries");
		check(!AiClanBring.givesUp(0, AiClanBring.GIVE_UP_MS, 0) && AiClanBring.givesUp(0, AiClanBring.GIVE_UP_MS + 1, 0), "the player did not come to a town for " + AiClanBring.GIVE_UP_HOURS + " hours - passed");
		check(AiClanBring.givesUp(0, 1, AiClanBring.TRADE_TRIES) && !AiClanBring.givesUp(0, 1, AiClanBring.TRADE_TRIES - 1), "the trade fell through " + AiClanBring.TRADE_TRIES + " times - passed");
		final String rec = AiClanBring.record(268_500_123, 2_376, "Aldric", 1_797_000_000_000L);
		final Object[] back = AiClanBring.parse(rec);
		check((back != null) && back[0].equals(268_500_123) && back[1].equals(2_376) && back[2].equals("Aldric") && back[3].equals(1_797_000_000_000L), "the record of a carry reads back - " + rec);
		check((AiClanBring.parse(null) == null) && (AiClanBring.parse("") == null) && (AiClanBring.parse("1:2:Name") == null) && (AiClanBring.parse("a:2:Name:5") == null) && (AiClanBring.parse("0:2:Name:5") == null) && (AiClanBring.parse("1:2::5") == null), "a broken record is no carry");
	}

	// ---------------------------------------------------------------- W

	static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** The text from {@code from} to the first {@code to} after it; "" - not found. */
	static String block(String text, String from, String to)
	{
		final int a = text.indexOf(from);
		final int b = a < 0 ? -1 : text.indexOf(to, a + from.length());
		return (a < 0) || (b < 0) ? "" : text.substring(a, b);
	}

	static final String END = "\n\t}\n";

	/** Every check of the wiring: name -> holds. */
	static Map<String, Boolean> wires(Map<String, String> src)
	{
		final Map<String, Boolean> r = new LinkedHashMap<>();
		final String life = src.get("AiClanLife.java");
		final String stock = src.get("AiClanStock.java");
		final String fund = src.get("AiClanFund.java");
		final String bring = src.get("AiClanBring.java");
		final String needs = src.get("AiClanNeeds.java");
		final String social = src.get("AiSocial.java");
		final String trip = src.get("AiTrip.java");
		final String tripGear = src.get("AiTripGear.java");
		final String craft = src.get("AiCraft.java");
		final String bot = src.get("AiBot.java");
		final String board = src.get("AiClanBoard.java");
		final String lifeTick = src.get("AiLife.java");

		r.put("AiClanLife.doWh: the common stock is the visit of AiClanStock", life.contains("AiClanStock.visit(bot, me, s, clan, keeper, town, done);") && !life.contains("private static void gear("));
		r.put("AiClanLife.doWh without prices orders nothing", block(life, "static List<String> doWh(AiBot bot, Player me, Npc keeper)", END).contains("return doWh(bot, me, keeper, null);"));
		r.put("AiClanLife.share: higher while the clan dresses its own", block(life, "static double share(AiBot bot, AiClan.State s, Clan clan)", END).contains("return AiClanFund.share(0.05 + (0.15 * Math.max(0, Math.min(1, x))), AiClanFund.dressing(s));"));

		final String visit = block(stock, "static void visit(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, AiClanFund.Town town, List<String> done)", END);
		r.put("AiClanStock.visit: a bot of a laboratory gives and gets nothing", visit.contains("if (lab(bot.getName()))") && block(stock, "static boolean lab(String name)", END).contains("AiCraftLab.isLab(name) || AiQuestLab.is(name)"));
		r.put("AiClanStock.visit: the parts, the gear, the live player's piece, the order", (visit.indexOf("parts(") > 0) && (visit.indexOf("parts(") < visit.indexOf("gear(")) && (visit.indexOf("gear(") < visit.indexOf("AiClanBring.pick(")) && (visit.indexOf("AiClanBring.pick(") < visit.indexOf("AiClanFund.plan(")));
		final String roll = block(stock, "static Roll roll(Clan clan)", END);
		r.put("AiClanStock.roll: the pupils too, the live players in the game, no laboratory", roll.contains("AiClan.everyBot(clan)") && roll.contains("AiClanCore.online(clan)") && roll.contains("lab(b.getName())") && roll.contains("!AiBotManager.getInstance().isBot(p)"));
		r.put("AiClanStock.roll: what was taken since the wish was counted is not asked again", roll.contains("(got.wish() == wish) ? got.items() : Map.of()") && roll.contains("AiClanNeeds.less(goal, taken)") && roll.contains("AiCraft.bill(name).planLacks()"));
		final String parts = block(stock, "private static void parts(", END);
		r.put("AiClanStock.parts: a pupil gives nothing", parts.contains("if (AiClanCore.may(me, AiClanCore.ClanPart.SHARE))"));
		r.put("AiClanStock.parts: gives by the book, takes by the queue", parts.contains("AiClanNeeds.toGive(AiMarket.surplusOf(bot), help(bot, me, wish), AiClanNeeds.book(roll.goals, roll.plans, name), AiClanNeeds.above(roll.queue, roll.goals, name), stock)") && parts.contains("AiClanNeeds.allot(roll.queue, roll.goals, roll.plans, stock).getOrDefault(name, Map.of())"));
		r.put("AiClanStock.parts: a full bag takes nothing new", parts.contains("!AiBag.roomToTake(me, e.getKey(), e.getValue(), false)"));
		r.put("AiClanStock.pooled: no consumables", block(stock, "static boolean pooled(int itemId)", END).contains("AiMarket.tradable(itemId) && !AiBrain.isBagSupply(itemId)"));
		final String help = block(stock, "static Map<Integer, Integer> help(AiBot bot, Player me, AiBrain.Wish wish)", END);
		r.put("AiClanStock.help: the goal of now keeps its own", help.contains("AiClanNeeds.free(held, AiCraft.bill(bot.getName()).goalUsed(), wish.missing(), wish.stock().keySet(), AiMarket.luxuryKept(me), r == null ? 0 : r.recipeItem())") && help.contains("!it.isEquipped() && pooled(it.getId())"));
		final String gear = block(stock, "private static void gear(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, Roll roll, List<String> done)", END);
		r.put("AiClanStock.gear: not the enchant spare, not the PK spare, D - C only", gear.contains("item.isEquipped() || spares.contains(item.getObjectId()) ? null : AiData.getGear(item.getId())") && gear.contains("(item.getObjectId() == pkSpare)") && gear.contains("(g.grade() < 1) || (g.grade() >= AiCraft.GRADE_B) || g.sealed() || (g.temp() > 0)"));
		r.put("AiClanStock.gear: only a piece a clanmate would wear", gear.contains("if (wearers(roll, name, g) <= inStock.getOrDefault(g.id(), 0))"));
		r.put("AiClanStock.gear: its own upgrade and the next grade stay", gear.contains("((slot >= 0) && (mine > worn[slot])) || ((mine == 0) && (g.grade() == (levelGrade + 1)) && (AiBrain.score(g, profile, 99) > 0))"));
		r.put("AiClanStock.gear: taken only by the one the queue names", gear.contains("name.equalsIgnoreCase(to.get(item.getObjectId())) ? AiData.getGear(item.getId()) : null") && gear.contains("final Map<Integer, String> to = assign(s, clan, roll, System.currentTimeMillis());"));
		r.put("AiClanStock.gear: a borrowed piece goes back, the clan's own too", gear.contains("(l != null) && l[1].equalsIgnoreCase(name) && !item.isEquipped() && (AiClanCore.putItem(me, item, 1, keeper) > 0)"));
		r.put("AiClanStock.gear: the clan's piece stays the clan's", gear.contains("if (owner.isEmpty())") && gear.contains("l[1] = name;") && gear.contains("final boolean clans = owner.equals(CLAN_OWNER);"));
		final String view = block(stock, "static long view(Roll roll, String member, AiData.Gear g)", END);
		r.put("AiClanStock.view: the slot is open, no D after 45", view.contains("!AiBrain.slotOpen(prof, g)") && view.contains("AiCraft.dStopped(p.getLevel(), g.grade(), worn[slot])"));
		final String assign = block(stock, "static Map<Integer, String> assign(AiClan.State s, Clan clan, Roll roll, long now)", END);
		r.put("AiClanStock.assign: the pass after the wait, its own lent piece waits for a clanmate", assign.contains("AiClanNeeds.passed(w.since(), now, PASS_MS)") && assign.contains("l[0].equalsIgnoreCase(seat.name())") && assign.contains("AiClanNeeds.assign(roll.queue, worn, views)"));
		r.put("AiClanNeeds.rankOf: the tanks and the Destroyer line, then the support", block(needs, "static int rankOf(Player p)", END).contains("rank(AiGroup.isTank(p) || DESTROYERS.contains(p.getPlayerClass().getId()), AiGroup.isSupport(p))"));

		final String sort = block(social, "private static Map<AiBrain.Use, List<Item>> sortBag(", "\n\t/**");
		r.put("AiSocial.sortBag: the clan's piece is kept, never sold or stored", sort.contains("final java.util.Set<Integer> clanHeld = AiClanStock.heldForClan(player);") && sort.contains("if (petKeep.contains(item.getId()) || clanHeld.contains(item.getObjectId()))"));
		r.put("AiSocial.countsAsGear: a carried piece is not the carrier's gear", block(social, "public static boolean countsAsGear(Player player, Item item)", END).contains("(!AiClanBring.carried(item.getObjectId()) && wearable(player, item))"));
		r.put("AiSocial.equipBest: a carried piece is not put on", block(social, "public static int equipBest(Player player, AiBrain.Profile profile)", END).contains("(AiData.getGear(item.getId()) != null) && !AiClanBring.carried(item.getObjectId())"));

		r.put("AiTrip: the step CLAN_GEAR right after CLAN_WH", trip.contains("\t\tCLAN_WH,\n\t\t/** ADR-0088: the piece the clan's treasury pays for by the dressing queue (AiClanFund) - at a merchant of this town. */\n\t\tCLAN_GEAR,\n"));
		r.put("AiTrip: the clan warehouse visit knows the prices of this town and the bot's own purchases", trip.contains("AiClanLife.doWh(_bot, me, keeper, new AiClanFund.Town(id -> _gear.priceHere(me, id), AiClanFund.slotsOf(_trip.gmGear())))"));
		r.put("AiTrip: CLAN_GEAR only with an order, bought by AiTripGear", trip.contains("case CLAN_GEAR -> AiClanFund.order(_bot) != null;") && trip.contains("if (_gear.clanStep(me, AiClanFund.order(_bot)))"));
		final String step = block(tripGear, "boolean clanStep(Player me, AiClanFund.Order order)", END);
		r.put("AiTripGear.clanStep: the treasury pays the whole price at the counter", step.contains("AiSocial.buyFromNpc(me, order.item(), 1, price, merchant, me.getClan(), price)") && step.contains("(price >= 0) && (price <= order.price())"));
		r.put("AiTripGear.clanStep: the ECONOMY line and the clan's book", step.contains("AiEconomy.made(AiEconomy.Way.MERCHANT, order.item(), 1, _bot.getName());") && step.contains("AiClanFund.bought(_bot, me,") && step.contains("AiClanFund.missed(_bot,"));
		r.put("AiTripGear.priceHere: a merchant, never the GM shop", block(tripGear, "int priceHere(Player me, int itemId)", END).contains("cheapestMerchant(me, itemId)") && block(tripGear, "private Npc cheapestMerchant(Player me, int itemId)", END).contains("npcId == AiGmShop.NPC_ID ? -1"));

		final String plan = block(fund, "static void plan(AiBot bot, Player me, AiClan.State s, Clan clan, AiClanStock.Roll roll, Town town, List<String> done)", END);
		r.put("AiClanFund.plan: the old order is gone, the band, half the treasury", plan.contains("ORDERS.remove(key(name));") && plan.contains("!inBand(seat.level())") && plan.contains("final long budget = budget(AiClanCore.treasury(clan), (errand == null) || errand.withdrawn ? 0 : errand.withdraw);"));
		r.put("AiClanFund.plan: the bot's own purchase of this trip is not bought twice", plan.contains("without(offers(roll, seat.name(), cached), seat.name().equalsIgnoreCase(name) ? town.ownSlots() : Set.of())"));
		r.put("AiClanStock.gear: the lasting piece under a Shadow one stays", gear.contains("if ((slot >= 0) && shadow[slot] && (mine > 0) && (mine >= worn[slot]))"));
		r.put("AiClanStock.assign: the wait marks of another clan are not touched", assign.contains("WAITS.entrySet().removeIf(e -> (e.getValue().clan() == clan.getId()) && !present.contains(e.getKey()) && !AiClanBring.carried(e.getKey()));"));
		r.put("AiClanFund.plan: the queue is strict - nothing within the money, everybody waits", block(plan, "if (piece == null)", "final boolean mine").contains("return;"));
		r.put("AiClanFund.plan: its own turn, or a live player's by a carrier", plan.contains("if (mine || (live && AiClanBring.mayCarry(s, clan, bot) && AiClanBring.free(bot)))"));
		r.put("AiClanFund.plan: the mark of the higher shares", plan.contains("s.data.put(DRESS_KEY, Long.toString(now + DRESS_MS));"));
		final String offers = block(fund, "static List<Offer> offers(AiClanStock.Roll roll, String member, IntUnaryOperator priceHere)", END);
		r.put("AiClanFund.offers: D of a merchant, an upgrade, not held", offers.contains("(g.grade() != GRADE_D) || !SLOTS.contains(g.slot())") && offers.contains("AiKb.sellersOf(g.id()).isEmpty()") && offers.contains("!AiClanNeeds.upgrade(sc, worn[slot]) || (p.getInventory().getItemByItemId(g.id()) != null)"));
		final String bought = block(fund, "static void bought(AiBot bot, Player me, Order o)", END);
		r.put("AiClanFund.bought: the piece is the clan's, a live wearer's goes with the carrier", bought.contains("AiClanStock.CLAN_OWNER,") && bought.contains("AiClanBring.carry(bot, me, s, piece, o.wearer());"));

		final String tick = block(bring, "static boolean tick(AiBot bot, Player me)", END);
		r.put("AiClanBring.tick: only to a player in a town, never in the middle of a trip", tick.contains("if (!owner.isInsideZone(ZoneId.PEACE))") && tick.contains("bot.getGoals().isOnTrip()"));
		r.put("AiClanBring.tick: a real trade, then the piece is the player's", tick.contains("AiSocial.giveItem(me, owner, c.itemId, 1) > 0") && tick.contains("s.lent.remove(c.objectId);"));
		r.put("AiClanBring.tick: the road is AiClanDuty.travel", tick.contains("AiClanDuty.travel(bot, me, owner.getX(), owner.getY(), owner.getZ(),"));
		final String pick = block(bring, "static void pick(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, AiClanStock.Roll roll, List<String> done)", END);
		r.put("AiClanBring.pick: a piece not handed over goes back and the player is passed", pick.contains("AiClanStock.pass(clan, old.objectId, old.player);") && pick.contains("givesUp(old.since, now, old.failed)"));
		r.put("AiClanBring.pick: only a live player's piece, one at a time", pick.contains("if (roll.live.isEmpty() || !mayCarry(s, clan, bot))") && pick.contains("if (!roll.live.contains(e.getValue()) || carried(e.getKey()))"));
		r.put("AiClanBring.carry: written into the clan's state", block(bring, "static void carry(AiBot bot, Player me, AiClan.State s, Item piece, String player)", END).contains("s.data.put(DATA_KEY + bot.getName().toLowerCase(), record(c.objectId, c.itemId, c.player, c.since));"));

		final String wish = block(craft, "static AiBrain.Wish wish(AiBrain.Snapshot s, String bot, double income)", END);
		r.put("AiCraft.wish: the bill for the clan's book", wish.contains("BILLS.put(bot, new Bill(Map.copyOf(goal.used()), Map.copyOf(planLacks)));") && wish.contains("more.leaves().forEach((k, v) -> planLacks.merge(k, v, Integer::sum));") && wish.contains("BILLS.remove(bot);"));
		r.put("AiCraft.forget: the bill goes with the goal", block(craft, "static void forget(long now)", END).contains("BILLS.keySet().retainAll(STICKY.keySet());"));
		r.put("AiBot: the carrier's tick after the dropped things", bot.contains("AiClanBring.tick(this, p)") && (bot.indexOf("AiPkDrop.tick(this, p)") < bot.indexOf("AiClanBring.tick(this, p)")));
		r.put("AiLife: the line CLAN STOCK with ECONOMY", lifeTick.contains("AiDebugLog.log(\"-\", \"SYS\", AiClanStock.line());") && block(stock, "static String line()", END).contains("\"CLAN STOCK parts in \""));
		final String mine = block(board, "private static void mine(StringBuilder sb, int w, Player viewer)", END);
		r.put("AiClanBoard: the tab My clan - the queue and the book", board.contains("case \"mine\" -> mine(sb, w, p);") && mine.contains("AiClanStock.assign(s, c, roll, System.currentTimeMillis())") && mine.contains("AiClanNeeds.book(roll.goals, roll.plans, \"\")"));
		r.put("AiClanBoard: no bgcolor, no empty cell, six tabs of 100", !board.contains("bgcolor") && !mine.contains("<td></td>") && board.contains("sb.append(\"<td width=100>\").append(t[0].equals(tab)") && board.contains("Math.max(10, w - 600)"));
		return r;
	}

	static void wiring(Path dir) throws IOException
	{
		System.out.println("W the wiring by the text of the sources");
		final Map<String, String> src = new HashMap<>();
		for (String f : List.of("AiClanLife.java", "AiClanStock.java", "AiClanFund.java", "AiClanBring.java", "AiClanNeeds.java", "AiSocial.java", "AiTrip.java", "AiTripGear.java", "AiCraft.java", "AiBot.java", "AiClanBoard.java", "AiLife.java"))
		{
			src.put(f, read(dir.resolve(f)));
		}
		final Map<String, Boolean> base = wires(src);
		base.forEach((name, ok) -> check(ok, name));
		System.out.println("S the spoils: a broken copy of the text fails a check");
		final String[][] spoils =
		{
			{"AiClanStock.java", "if (lab(bot.getName()))", "if (false)"},
			{"AiClanStock.java", "if (AiClanCore.may(me, AiClanCore.ClanPart.SHARE))", "if (true)"},
			{"AiClanStock.java", "item.isEquipped() || spares.contains(item.getObjectId()) ? null", "item.isEquipped() ? null"},
			{"AiClanStock.java", "(item.getObjectId() == pkSpare) || ", ""},
			{"AiClanStock.java", "(g.grade() >= AiCraft.GRADE_B) || ", ""},
			{"AiClanStock.java", "if (wearers(roll, name, g) <= inStock.getOrDefault(g.id(), 0))", "if (false)"},
			{"AiClanStock.java", "name.equalsIgnoreCase(to.get(item.getObjectId())) ? AiData.getGear(item.getId()) : null", "AiData.getGear(item.getId())"},
			{"AiClanStock.java", "AiCraft.dStopped(p.getLevel(), g.grade(), worn[slot])", "false"},
			{"AiClanStock.java", "!AiBag.roomToTake(me, e.getKey(), e.getValue(), false)", "false"},
			{"AiClanStock.java", "AiClanNeeds.above(roll.queue, roll.goals, name)", "AiClanNeeds.book(roll.goals, roll.plans, name)"},
			{"AiClanStock.java", "AiMarket.tradable(itemId) && !AiBrain.isBagSupply(itemId)", "AiMarket.tradable(itemId)"},
			{"AiClanStock.java", "l[1] = name;", "s.lent.remove(item.getObjectId());"},
			{"AiClanLife.java", "AiClanFund.share(0.05 + (0.15 * Math.max(0, Math.min(1, x))), AiClanFund.dressing(s))", "0.05 + (0.15 * Math.max(0, Math.min(1, x)))"},
			{"AiSocial.java", " || clanHeld.contains(item.getObjectId()))", ")"},
			{"AiSocial.java", "(!AiClanBring.carried(item.getObjectId()) && wearable(player, item))", "wearable(player, item)"},
			{"AiSocial.java", " && !AiClanBring.carried(item.getObjectId()))\n\t\t\t\t{\n\t\t\t\t\titems.add(item);", ")\n\t\t\t\t{\n\t\t\t\t\titems.add(item);"},
			{"AiTrip.java", "case CLAN_GEAR -> AiClanFund.order(_bot) != null;", "case CLAN_GEAR -> true;"},
			{"AiTrip.java", "AiClanLife.doWh(_bot, me, keeper, new AiClanFund.Town(id -> _gear.priceHere(me, id), AiClanFund.slotsOf(_trip.gmGear())))", "AiClanLife.doWh(_bot, me, keeper)"},
			{"AiTripGear.java", "AiSocial.buyFromNpc(me, order.item(), 1, price, merchant, me.getClan(), price)", "AiSocial.buyFromNpc(me, order.item(), 1, price, merchant)"},
			{"AiTripGear.java", "(price >= 0) && (price <= order.price()) && ", ""},
			{"AiClanFund.java", "!inBand(seat.level()) || ", ""},
			{"AiClanFund.java", "final long budget = budget(AiClanCore.treasury(clan), (errand == null) || errand.withdrawn ? 0 : errand.withdraw);", "final long budget = AiClanCore.treasury(clan);"},
			{"AiClanFund.java", "seat.name().equalsIgnoreCase(name) ? town.ownSlots() : Set.of()", "Set.of()"},
			{"AiClanStock.java", "if ((slot >= 0) && shadow[slot] && (mine > 0) && (mine >= worn[slot]))", "if (false)"},
			{"AiClanStock.java", "(e.getValue().clan() == clan.getId()) && !present.contains(e.getKey())", "!present.contains(e.getKey())"},
			{"AiClanFund.java", "if (mine || (live && AiClanBring.mayCarry(s, clan, bot) && AiClanBring.free(bot)))", "if (true)"},
			{"AiClanFund.java", "AiClanStock.CLAN_OWNER,", "\"\","},
			{"AiClanFund.java", "(g.grade() != GRADE_D) || ", ""},
			{"AiClanBring.java", "if (!owner.isInsideZone(ZoneId.PEACE))", "if (false)"},
			{"AiClanBring.java", " || bot.getGoals().isOnTrip()", ""},
			{"AiClanBring.java", "if (roll.live.isEmpty() || !mayCarry(s, clan, bot))", "if (roll.live.isEmpty())"},
			{"AiClanBring.java", "AiClanStock.pass(clan, old.objectId, old.player);", ""},
			{"AiCraft.java", "BILLS.put(bot, new Bill(Map.copyOf(goal.used()), Map.copyOf(planLacks)));", ""},
			{"AiBot.java", "AiClanBring.tick(this, p)", "false"},
			{"AiClanBoard.java", "case \"mine\" -> mine(sb, w, p);", ""},
		};
		for (String[] sp : spoils)
		{
			final String text = src.get(sp[0]);
			if (!text.contains(sp[1]))
			{
				check(false, "spoil of " + sp[0] + ": the text to break is not there - " + sp[1]);
				continue;
			}
			final Map<String, String> broken = new HashMap<>(src);
			broken.put(sp[0], text.replace(sp[1], sp[2]));
			check(wires(broken).containsValue(Boolean.FALSE), "spoil caught: " + sp[0] + " without \"" + (sp[1].length() > 70 ? sp[1].substring(0, 70) + "..." : sp[1]).replace("\n", " ").replace("\t", "") + "\"");
		}
	}
}
