package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-1010 harness (owner 30-31.12): the recipe quests (AiRecipeQuest, the pack of AiFarmPack for them), the exchange (AiSwap), the crystals and
 * gems of a goal (AiCrystalWork) - the pure rules on their own numbers, the quests on the real KB, and by the text of the sources the hooks.
 */
public class RecipeSwapTest
{
	static int ok;
	static int bad;

	static void check(boolean cond, String what)
	{
		if (cond)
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

	static AiFarmPack.Crew crew(int size, boolean front, boolean healer)
	{
		return new AiFarmPack.Crew(size, front, healer, false);
	}

	static void visits()
	{
		System.out.println("A the visits");
		check(!AiRecipeQuest.over(AiRecipeQuest.SESSION_MS - 1) && AiRecipeQuest.over(AiRecipeQuest.SESSION_MS), "a visit is over by the time at the quest only");
		check((AiRecipeQuest.rest(true) == 3_600_000L) && (AiRecipeQuest.rest(false) > AiRecipeQuest.rest(true)), "an hour of rest, longer after a visit in vain");
		check((AiRecipeQuest.factor(true) > 1) && (AiRecipeQuest.factor(false) == 1), "a quest with a lacking reward goes first");
	}

	static void quests()
	{
		System.out.println("B the quests on the real KB");
		final AiData.RecipeQuest one = AiData.getRecipeQuest(376);
		final AiData.RecipeQuest two = AiData.getRecipeQuest(377);
		check((one != null) && (two != null) && (one.sets().size() == 4) && (two.sets().size() == 2), "the Giants' Cave: 4 and 2 sets of chapters");
		if ((one == null) || (two == null))
		{
			return;
		}
		check(one.sets().stream().allMatch(s -> (s.items().size() == 5) && (s.recipes().size() == 2)), "5 chapters a set, 2 recipes to get for it");
		check(one.sets().stream().anyMatch(s -> s.recipes().contains(5418)), "the recipe of the Sealed Tallum Plate Armor is there (the owner's example)");
		final List<Integer> first = one.sets().get(0).items();
		check((AiRecipeQuest.ready(one.sets(), id -> first.contains(id) ? 1 : 0) == 0) && (AiRecipeQuest.ready(one.sets(), id -> first.contains(id) && (id != first.get(4)) ? 9 : 0) == -1), "a full set pays, four chapters of five do not");
		final AiData.RecipeQuest dreams = AiData.getRecipeQuest(375);
		check((dreams != null) && AiRecipeQuest.ready(dreams, id -> 100) && !AiRecipeQuest.ready(dreams, id -> id == 5888 ? 500 : 99), "Whisper of Dreams 2: both trophies by a hundred");
		check(AiRecipeQuest.keyHeld(one, id -> id == 5890 ? 1 : 0) && !AiRecipeQuest.keyHeld(one, id -> id == 5944 ? 9 : 0), "the Mysterious Book opens the next step of the journal, a scroll does not");
		check(two.takes() == 5892, "part 2 asks for the dictionary of part 1");
		for (int id : new int[] { 374, 375, 376, 377 })
		{
			final AiData.RecipeQuest q = AiData.getRecipeQuest(id);
			final AiQuestPlan.Plan plan = AiQuestPlan.get(id);
			check((plan != null) && plan.repeatable() && !q.items().isEmpty() && !q.mobs().isEmpty() && (q.spots().length > 0) && (q.minutes() > 0), "#" + id + ": the plan, the monsters, the places and the minutes are known");
			final AiQuestPlan.Step s = AiRecipeQuest.step(q, 1, "x");
			check("hunt".equals(s.kind()) && (s.items().size() == q.items().size()) && s.mobs().equals(q.mobs()), "#" + id + ": a hunt step is made of them");
		}
		final AiData.CraftQuest books = AiData.getCraftQuest(376);
		check(AiRecipeQuest.pays(books, id -> id == 5418) && !AiRecipeQuest.pays(books, id -> id == 57), "wanted: one of its rewards is lacking");
		for (int id : new int[] { 617, 619, 647, 375, 376, 377 })
		{
			final AiFarmPack.Aim a = AiRecipeQuest.aim(AiData.getRecipeQuest(id), AiQuestPlan.get(id), false);
			check((a != null) && (a.zone() != null) && !a.mobs().isEmpty() && (a.quest() == id) && (a.mobLevel() > 0), "#" + id + ": a pack has a place" + (a == null ? "" : ": " + a.zone().name() + ", up to Lv " + a.mobLevel()));
		}
		check(!AiData.getRecipeQuest(374).shared() || (AiData.getRecipeQuest(374).zone() == 0), "Whisper of Dreams 1 is done alone");
	}

	static void chapters()
	{
		System.out.println("C the chapters");
		final List<AiData.BookSet> sets = List.of(new AiData.BookSet(List.of(1, 2, 3), List.of(100)), new AiData.BookSet(List.of(4, 5, 6), List.of(200)));
		final Map<Integer, Integer> bag = Map.of(1, 3, 2, 1, 4, 1);
		check(AiRecipeQuest.chaptersLacking(sets, id -> bag.getOrDefault(id, 0), id -> id == 100).equals(Map.of(3, 1)), "lacks the chapter of the set it wants, not of the other");
		check(AiRecipeQuest.chaptersSpare(sets, id -> bag.getOrDefault(id, 0), id -> id == 100).equals(Map.of(1, 2, 4, 1)), "parts with the second copies and with the set it does not want");
	}

	static void pack()
	{
		System.out.println("D the pack for a quest");
		final AiFarmPack.Aim quest = new AiFarmPack.Aim(0, "q", null, Set.of(1), 60, false, false, 376);
		final AiFarmPack.Aim hard = new AiFarmPack.Aim(0, "q", null, Set.of(1), 60, true, false, 376);
		check(AiFarmPack.ready(quest, crew(2, false, false)) && !AiFarmPack.ready(quest, crew(1, true, true)), "two are a pack at a quest");
		check(!AiFarmPack.ready(hard, crew(4, true, true)) && AiFarmPack.ready(hard, crew(5, true, true)), "after deaths - five with a front and a healer");
		check(new AiFarmPack.Aim(5, "i", null, Set.of(1), 60, false, false).quest() == 0, "a pack for an item has no quest");
	}

	static void swap()
	{
		System.out.println("E the exchange");
		final Map<Integer, Long> v = Map.of(1, 1000L, 2, 800L, 3, 10L, 4, 5000L);
		AiSwap.Trade t = AiSwap.pick(Map.of(1, 1), Map.of(1, 1), Map.of(2, 1), Map.of(2, 1), v::get, id -> id != 3, false);
		check((t != null) && (t.out() == 1) && (t.in() == 2) && (t.topUp() == 200), "a recipe for a recipe, the difference in adena: " + t);
		t = AiSwap.pick(Map.of(1, 1), Map.of(1, 1), Map.of(2, 1), Map.of(2, 1), v::get, id -> id != 3, true);
		check((t != null) && (t.topUp() == 0), "clanmates and friends do not count the difference");
		t = AiSwap.pick(Map.of(1, 1), Map.of(1, 1), Map.of(3, 500), Map.of(3, 300), v::get, id -> id != 3, false);
		check((t != null) && (t.outCount() == 1) && (t.inCount() == 100) && (t.topUp() == 0), "a recipe for materials of the same worth: " + t);
		t = AiSwap.pick(Map.of(1, 1), Map.of(1, 1), Map.of(3, 50), Map.of(3, 300), v::get, id -> id != 3, false);
		check((t != null) && (t.inCount() == 50) && (t.topUp() == 500), "too few materials - the rest in adena: " + t);
		t = AiSwap.pick(Map.of(1, 1, 4, 1), Map.of(1, 1, 4, 1), Map.of(2, 1), Map.of(2, 1), v::get, id -> id != 3, true);
		check((t != null) && (t.out() == 4), "the dearest thing first: " + t);
		check(AiSwap.pick(Map.of(1, 1), Map.of(9, 1), Map.of(2, 1), Map.of(2, 1), id -> v.getOrDefault(id, 0L), id -> true, true) == null, "nobody needs it there - no exchange");
		check(AiSwap.pick(Map.of(1, 1), Map.of(1, 1), Map.of(2, 1), Map.of(), v::get, id -> true, true) == null, "nothing needed here - no exchange");
		check(AiSwap.pick(Map.of(3, 9), Map.of(3, 9), Map.of(5, 9), Map.of(5, 9), id -> 10L, id -> false, true) == null, "materials for materials - not here");
		check((AiSwap.pieces(1000, 0, 5) == 0) && (AiSwap.pieces(1, 1000, 5) == 1) && (AiSwap.pieces(1_000_000, 1, 9999) == AiSwap.PIECES), "the pieces have bounds");
	}

	static void humans()
	{
		System.out.println("F a live player");
		check((AiSwap.TELL_MS == 600_000L) && AiSwap.mayTell(null, null, 0) && !AiSwap.mayTell(0L, null, 599_999L) && AiSwap.mayTell(0L, null, 600_000L), "one whisper in ten minutes to one player");
		check(!AiSwap.mayTell(null, 0L, AiSwap.SAME_MS - 1) && AiSwap.mayTell(null, 0L, AiSwap.SAME_MS), "the same thing once a day");
		check((AiSwap.price(1000, true, 0) == 600) && (AiSwap.price(1000, false, 0) == 1000) && (AiSwap.price(1000, false, 50) == 800) && (AiSwap.price(1000, false, -20) == 1000), "cheaper for a clanmate and a friend");
	}

	static void crystals()
	{
		System.out.println("G the crystals and gems");
		final AiCrystalWork.Piece ring = new AiCrystalWork.Piece(1, 7, 18_000, 32);
		final AiCrystalWork.Piece sword = new AiCrystalWork.Piece(2, 7, 409_500, 756);
		AiCrystalWork.Break b = AiCrystalWork.cheapest(List.of(ring, sword), 117, 975);
		check((b != null) && (b.piece() == ring) && (b.count() == 4) && (b.cost() == 72_000), "117 D crystals: four rings: " + b);
		b = AiCrystalWork.cheapest(List.of(ring, sword), 700, 975);
		check((b != null) && (b.piece() == sword) && (b.count() == 1), "700 - one sword: " + b);
		check(AiCrystalWork.cheapest(List.of(ring, sword), 10, 975) == null, "10 crystals are cheaper as they are");
		check(!AiCrystalWork.dualPays(1_934_000, 650, 534, 784, 3000) && AiCrystalWork.dualPays(1_934_000, 975, 517, 784, 4500) && !AiCrystalWork.dualPays(1_934_000, 975, 100, 784, 4500), "a C dual pays only for a big lack at the Luxury Shop's price");
		check((AiCrystalWork.dear(1000, 0) == 1500) && (AiCrystalWork.dear(1000, 1200) == 1140) && (AiCrystalWork.asking(1458, 777) == 777), "A / S gems dearer, under the Luxury Shop; the rest as it was");
		check(AiCrystalWork.waits(true, 40, 100, 100, null, 0) && !AiCrystalWork.waits(false, 40, 100, 100, null, 0) && !AiCrystalWork.waits(true, 40, 99, 100, null, 0) && !AiCrystalWork.waits(true, 100, 100, 100, null, 0) && !AiCrystalWork.waits(true, 0, 100, 0, null, 0) && !AiCrystalWork.waits(true, 40, 100, 100, 0L, AiCrystalWork.MAMMON_MS), "gems wait only while the seal stones would pay the Merchant of Mammon, two hours at most; enough AA in the bag - bought at once");
	}

	static String src(String root, String file) throws Exception
	{
		return Files.readString(Path.of(root, "src", "aibots", file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	static void hooks(String root) throws Exception
	{
		System.out.println("H the hooks by the text of the sources");
		final String[][] hooks =
		{
			{ "AiQuest.java", "AiRecipeQuest.wanted(_bot, player, p.id())" },
			{ "AiQuest.java", "AiRecipeQuest.paysNow(player, q.id())" },
			{ "AiQuest.java", "recipeQuest(player, plan, recipe, cond, now)" },
			{ "AiQuest.java", "AiRecipeQuest.together(_bot, player, plan, true" },
			{ "AiFarmPack.java", "AiRecipeQuest.takesPart(m, pack.aim.quest())" },
			{ "AiFarmPack.java", "AiRecipeQuest.invite(" },
			{ "AiSocial.java", "AiRecipeQuest.keeps(player, item.getId())" },
			{ "AiBot.java", "AiRecipeQuest.tick(this, p" },
			{ "AiGroup.java", "AiSwap.tick(_bot, p, now)" },
			{ "AiGroup.java", "AiSwap.forget(_bot)" },
			{ "AiBazaarBoard.java", "AiSwap.swap(p, " },
			{ "AiBazaarBoard.java", "swapHtml(p, l, sb, w)" },
			{ "AiTrip.java", "AiCrystalWork.step(this, _bot, me, _goalBuy)" },
			{ "AiTrip.java", "AiCrystalWork.smith(this, _bot, me)" },
			{ "AiTrip.java", "AiCrystalWork.waitsForMammon(" },
			{ "AiBazaarBot.java", "AiCrystalWork.asking(id, raw)" },
			{ "AiCrystalWork.java", "AiSignsTrade.buyGems(bot, me, mammon, gem, n)" },
			{ "AiCrystalWork.java", "!AiCrystal.config().enabled()" }
		};
		for (String[] h : hooks)
		{
			check(src(root, h[0]).contains(h[1]), h[0] + " calls " + h[1]);
		}
		final String group = src(root, "AiGroup.java");
		check(group.indexOf("AiSwap.tick(") < group.indexOf("AiFarmShare.tick("), "an exchange is tried before a gift or a sale");
		final String quest = src(root, "AiQuest.java");
		check(quest.contains("final boolean clocks = (recipe == null) || (_forced == plan.id()) || (journal == null) || !\"hunt\".equals(journal.kind());") && quest.contains("if (clocks && AiQuestWork.timedOut("), "no step timer for the hunt of a recipe quest, its talk steps keep it");
		check(src(root, "AiBazaar.java").contains("(lot.reservedFor != null) && !lot.reservedFor.equalsIgnoreCase(from.getName())"), "a private lot takes the offers of the one it is for");
	}

	public static void main(String[] args) throws Exception
	{
		visits();
		quests();
		chapters();
		pack();
		swap();
		humans();
		crystals();
		hooks(args[0]);
		System.out.println(bad == 0 ? "ALL OK (" + ok + ")" : bad + " FAILED, " + ok + " ok");
		System.exit(bad == 0 ? 0 : 1);
	}
}
