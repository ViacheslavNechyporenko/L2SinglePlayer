package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * ADR-0059 (owner quiz 13.12): the quest lab without the game.
 * <ul>
 * <li>{@link AiQuestLabRun#casting} on every plan of the real kb\quest_plan.json - a fit cast, or in the "no cast" list with its reason;</li>
 * <li>the matrix on its own clock: a batch of 10 at most, PASS by DONE, FAIL by DROPPED with the code, FAIL NPC_REFUSED, deaths, the timeout
 * exactly at minute 40 with the step and the place, SKIP NOT_IN_PLAN, stop, the file and the "restart" (active quests back in the queue, their
 * bots removed first), end, clear, format 2, a broken file;</li>
 * <li>names: the prefix, the pattern, the refusal to delete a foreign name; hook H12 and the craft lab's speed are 1 for a quest lab bot and stay
 * for a craft lab bot; the events of a lab bot go to the sink, not to the journal of the live bots;</li>
 * <li>a removal that failed: clear refused, the bot still a lab bot and still to remove after a restart, retried once per 5 minutes with one
 * journal line per failed try, clear after the confirmed removal; the file's {@code remove} key round trip, a file without the key;</li>
 * <li>the wiring by the text of src\aibots (both commands and init in AiBotManager; deleteBot only behind {@code is(name)}).</li>
 * </ul>
 * Arguments: the project root, a temp folder. The last line: "QUEST LAB TEST ALL OK (N)" or "QUEST LAB TEST FAILED (...)".
 */
public final class QuestLabTest
{
	private static int _ok;
	private static int _bad;

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAILED: " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args[0]);
			final Path tmp = Path.of(args[1]);
			Files.createDirectories(tmp);
			AiQuestPlan.loadPlan(AiData.parseJson(Files.readString(root.resolve("kb").resolve("quest_plan.json"), StandardCharsets.UTF_8)));
			AiQuestLabRun.file = tmp.resolve("questlab.json");
			AiQuestLabRun.logFile = tmp.resolve("questlab.log");
			AiQuestLog.dir = tmp;
			AiQuestLog.forgetLoaded();
			AiQuestLabRun.forgetLoaded();
			casting();
			stagedPlan();
			limits();
			matrix(tmp);
			files(tmp);
			names();
			rates();
			leftovers();
			wiring(root);
			System.out.println(_bad == 0 ? "QUEST LAB TEST ALL OK (" + _ok + ")" : "QUEST LAB TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("QUEST LAB TEST FAILED (exception " + t + ")");
		}
		System.exit(code);
	}

	// ---------------------------------------------------------------- ADR-0145: the plan of the quests the lab of 27.12 failed at

	/** ADR-0147: the accessory quests - things to bring, the nested chain of the formal wear, reward choices, worn rewards, lab resources. */
	private static void accessories()
	{
		final Map<Integer, Integer> bag = new HashMap<>();
		final AiQuestPlan.Plan q32 = AiQuestPlan.get(32);
		check(q32 != null, "32 An Obvious Lie is in the plan");
		if (q32 == null)
		{
			return;
		}
		final AiQuestPlan.Extra e32 = AiQuestPlan.extra(32);
		check(e32.choices().equals(List.of("cat", "rabbit", "racoon")), "32: three rewards to choose from: " + e32.choices());
		check(e32.wear().equals(Set.of(6843, 7680, 7683)), "32: the ears are put on when the quest is done: " + e32.wear());
		check(has(e32.resources(), 3031, 500) && has(e32.resources(), 1868, 1000) && has(e32.resources(), 1866, 500) && (e32.resources().size() == 3), "32: the lab's bot gets 500 Spirit Ore, 1000 Thread, 500 Suede");
		AiQuestPlan.Stage g = stageOf(q32.step(5), bag);
		check((g != null) && (g.run().size() == 1) && g.run().get(0).equals("buy Spirit Ore | 500"), "32 cond 5: no Spirit Ore - bought of a merchant");
		bag.put(3031, 500);
		check(talks(stageOf(q32.step(5), bag), 30094), "32 cond 5: 500 Spirit Ore - Gentler");
		g = stageOf(q32.step(8), bag);
		check((g != null) && (g.buy() != null) && (g.buy()[0] == 1868) && (g.buy()[1] == 1000), "32 cond 8: no Thread - the bots' Market");
		bag.put(1868, 1000);
		g = stageOf(q32.step(8), bag);
		check((g != null) && (g.buy() != null) && (g.buy()[0] == 1866) && (g.buy()[1] == 500), "32 cond 8: Thread in the bag, no Suede - the Market again");
		bag.put(1866, 500);
		check(talks(stageOf(q32.step(8), bag), 30094), "32 cond 8: everything in the bag - Gentler");
		check(AiQuestWork.rewardLinks(e32.choices(), List.of("cat", "racoon", "rabbit")).size() == 3, "the reward page: three links to choose from");
		check(AiQuestWork.rewardLinks(e32.choices(), List.of("30094-10.htm", "cat")).isEmpty() && AiQuestWork.rewardLinks(List.of(), List.of("a", "b")).isEmpty(), "one reward link or a quest without choices - nothing to choose");
		check((AiQuestWork.lookValue(true, false) == AiQuestWork.LOOK_VALUE) && (AiQuestWork.lookValue(true, true) == 0) && (AiQuestWork.lookValue(false, false) == 0), "a quest for the looks is worth more only to a bot without the thing");
		// The formal wear: Q37 holds Q34 - Q36 at cond 6 and Q33 at cond 7.
		final AiQuestPlan.Plan q37 = AiQuestPlan.get(37);
		check((q37 != null) && (AiQuestPlan.get(33) != null) && (AiQuestPlan.get(34) != null) && (AiQuestPlan.get(35) != null) && (AiQuestPlan.get(36) != null), "33 - 37, the formal wear chain, are in the plan");
		if (q37 == null)
		{
			return;
		}
		for (int id = 34; id <= 36; id++)
		{
			final int[] in = AiQuestPlan.extra(id).inside();
			check((in != null) && (in[0] == 37) && (in[1] == 6), id + ": taken inside 37 at cond 6");
		}
		final int[] in33 = AiQuestPlan.extra(33).inside();
		check((in33 != null) && (in33[0] == 37) && (in33[1] == 7), "33: taken inside 37 at cond 7");
		check(AiQuestPlan.extra(37).inside() == null, "37 itself is taken like any quest");
		check(AiQuestWork.insideOpen(in33, 7) && !AiQuestWork.insideOpen(in33, 6) && AiQuestWork.insideOpen(null, 3), "a quest inside another is open only at its cond");
		bag.clear();
		g = stageOf(q37.step(6), bag);
		check((g != null) && (g.quests() != null) && (g.quests().length == 1) && (g.quests()[0] == 34), "37 cond 6: no cloth - quest 34 first");
		bag.put(7076, 1);
		g = stageOf(q37.step(6), bag);
		check((g != null) && (g.quests() != null) && (g.quests()[0] == 35), "37 cond 6: the cloth is in the bag - quest 35");
		bag.put(7077, 1);
		g = stageOf(q37.step(6), bag);
		check((g != null) && (g.quests() != null) && (g.quests()[0] == 36), "37 cond 6: then quest 36");
		bag.put(7078, 1);
		check(talks(stageOf(q37.step(6), bag), 31520), "37 cond 6: all three - Leikar");
		g = stageOf(q37.step(7), bag);
		check((g != null) && (g.quests() != null) && (g.quests()[0] == 33), "37 cond 7: no shoes - quest 33");
		bag.put(7113, 1);
		check(talks(stageOf(q37.step(7), bag), 31520), "37 cond 7: the shoes - Leikar");
		check((AiQuestWork.nextInside(new int[]{34, 35, 36}, Set.of()) == 34) && (AiQuestWork.nextInside(new int[]{34, 35, 36}, Set.of(34)) == 35) && (AiQuestWork.nextInside(new int[]{34}, Set.of(34)) == 0) && (AiQuestWork.nextInside(null, Set.of()) == 0), "the next quest of a chain: the first not closed, none - 0");
		final List<int[]> r37 = AiQuestPlan.extra(37).resources();
		check(has(r37, 7076, 1) && has(r37, 7077, 1) && has(r37, 7078, 1) && has(r37, 7113, 1), "37: the lab's bot gets the rewards of 33 - 36 (it takes no quest inside)");
		check(has(AiQuestPlan.extra(33).resources(), 57, 500000) && has(AiQuestPlan.extra(33).resources(), 1882, 200) && has(AiQuestPlan.extra(33).resources(), 1868, 600), "33: 500 000 adena of its talks, 200 Leather, 600 Thread");
		check(has(AiQuestPlan.extra(34).resources(), 1866, 3000) && has(AiQuestPlan.extra(34).resources(), 1868, 5000), "34: 3000 Suede, 5000 Thread");
		check(has(AiQuestPlan.extra(216).resources(), 1458, 70) && has(AiQuestPlan.extra(221).resources(), 1867, 100) && has(AiQuestPlan.extra(221).resources(), 1458, 10), "216 / 221: the crystals and the skins of their stages are quest resources");
		check(AiQuestPlan.extra(1).resources().isEmpty() && AiQuestPlan.extra(1).wear().isEmpty() && (AiQuestPlan.extra(999999) == AiQuestPlan.Extra.NONE), "a quest without resources - nothing extra");
		int plans = 0;
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			plans += AiQuestPlan.extra(p.id()).resources().isEmpty() ? 0 : 1;
		}
		check(plans == 8, "quests with resources: 32 - 37, 216, 221 (" + plans + ")");
	}

	private static boolean has(List<int[]> list, int item, int count)
	{
		return list.stream().anyMatch(i -> (i[0] == item) && (i[1] == count));
	}

	private static AiQuestPlan.Stage stageOf(AiQuestPlan.Step step, Map<Integer, Integer> bag)
	{
		final int at = AiQuestWork.stage(step.more().stages(), id -> bag.getOrDefault(id, 0));
		return at < 0 ? null : step.more().stages().get(at);
	}

	private static boolean talks(AiQuestPlan.Stage g, int npc)
	{
		return (g != null) && "talk".equals(g.step().kind()) && (g.step().npc() == npc) && (g.step().xyz() != null) && (g.step().xyz().length == 3);
	}

	/** The real kb\quest_plan.json: quests 212, 216, 217, 221 as their scripts ask. */
	private static void stagedPlan()
	{
		// 217 cond 2: every item has its own spawners.
		final AiQuestPlan.Step s217 = AiQuestPlan.get(217).step(2);
		check(s217.more().sources().get(2746).equals(Set.of(20036, 20044, 27120)), "217 cond 2: Breath of Winds - Lirein, Lirein Elder, Luell: " + s217.more().sources().get(2746));
		check(s217.more().sources().get(2747).equals(Set.of(20013, 20019, 27121)), "217 cond 2: Seed of Verdure - Dryad, Dryad Elder, Actea: " + s217.more().sources().get(2747));
		final Set<Integer> after = AiQuestWork.useful(s217.mobs(), s217.items(), id -> id == 2747 ? 1 : 0, AiQuestWork.drops(s217.more().sources(), Map.of()));
		check(after.equals(Set.of(20036, 20044, 27120)), "217 cond 2: with the seed in the bag only the monsters of the breath are hunted: " + after);
		// 212 cond 2: the Old Knight Sword when the Spirit of Sir Herod is in sight.
		final AiQuestPlan.Step s212 = AiQuestPlan.get(212).step(2);
		check((s212.more().equip() == 3027) && s212.more().equipFor().equals(Set.of(27119)), "212 cond 2: the Old Knight Sword (3027) for the Spirit of Sir Herod (27119)");
		check(s212.mobs().containsAll(Set.of(20190, 20191, 27119)), "212 cond 2: the skeletons and the spirit are hunted");
		check((AiQuestPlan.get(401).step(5).more().equip() == 1142) && AiQuestPlan.get(401).step(5).more().equipFor().isEmpty(), "401 cond 5: the Rusted Bronze Sword for the whole step (its monsters have spawns)");
		check(AiQuestPlan.get(1).step(1).more() == AiQuestPlan.More.NONE, "a plain step has nothing more");
		// ADR-0146: the bot's own craft. 216 cond 6 - seven rings, 221 cond 8 - the Key of Titan.
		final AiQuestPlan.Step s216r = AiQuestPlan.get(216).step(6);
		final Map<Integer, Integer> craft = new HashMap<>();
		craft.put(3134, 7);
		craft.put(3138, 7);
		AiQuestPlan.Stage c = stageOf(s216r, craft);
		check((c != null) && c.run().equals(List.of("buy Crystal: D-Grade | 70")), "216 cond 6: gems and beads without crystals - 70 D-grade crystals are bought");
		craft.put(1458, 70);
		c = stageOf(s216r, craft);
		check((c != null) && (c.make() == 3024) && c.run().isEmpty(), "216 cond 6: with the crystals a ring is made by the recipe 3024");
		craft.put(3134, 1);
		craft.put(3138, 1);
		craft.put(1458, 10);
		craft.put(3139, 6);
		c = stageOf(s216r, craft);
		check((c != null) && (c.make() == 3024), "216 cond 6: six rings - the seventh is made, Valkon waits");
		craft.clear();
		craft.put(3139, 7);
		check(talks(stageOf(s216r, craft), 30103), "216 cond 6: seven rings - Valkon");
		final AiQuestPlan.Step s221k = AiQuestPlan.get(221).step(8);
		craft.clear();
		craft.put(3273, 20);
		craft.put(3274, 10);
		craft.put(3275, 10);
		c = stageOf(s221k, craft);
		check((c != null) && c.run().equals(List.of("buy Crystal: D-Grade | 10")), "221 cond 8: the materials without crystals - 10 D-grade crystals are bought");
		craft.put(1458, 10);
		c = stageOf(s221k, craft);
		check((c != null) && (c.make() == 3023), "221 cond 8: the Key of Titan is made by the recipe 3023");
		craft.clear();
		craft.put(3030, 1);
		check(talks(stageOf(s221k, craft), 30622), "221 cond 8: the key - the Box of Titan");
		check(AiQuestPlan.get(221).minutes() > 153, "221: the estimate counts the stages of cond 8: " + AiQuestPlan.get(221).minutes());
		// ADR-0146: the pure rules of the second batch.
		check((AiQuestWork.marketNeed(new int[]{1867, 100}, 0)[1] == 100) && (AiQuestWork.marketNeed(new int[]{1867, 100}, 64)[1] == 36) && (AiQuestWork.marketNeed(new int[]{1867, 100}, 100) == null) && (AiQuestWork.marketNeed(null, 0) == null), "a Market stage wants what the bag lacks, nothing when it has enough");
		check((AiQuestWork.questLimit(27.0, 90 * 60_000L) == (90 * 60_000L)) && (AiQuestWork.questLimit(276.0, 90 * 60_000L) == (414 * 60_000L)), "the quest limit: 90 minutes for a short quest, the plan's estimate x 1.5 for a long one (223: 414 minutes)");
		check((AiRoutes.trapCost(29_600, 900) == (29_600 + (900 * 19) + 30_000)) && (AiRoutes.trapCost(29_600, 900) < 180_000) && (AiRoutes.trapCost(600, 5_000) == ((600 * 20) + 30_000)), "a trap prices its stretch of the edge, not the whole edge: 29 600 with 900 at the trap - 76 700 (was 622 000)");
		final int[][] road = {{0, 0, 0}, {1000, 0, 0}, {2000, 0, 0}, {3000, 0, 0}, {4000, 0, 0}};
		check((AiRoutes.trapStretch(road, 2100, 200, 50) == 2000) && (AiRoutes.trapStretch(road, 2100, 900, 0) == 0) && (AiRoutes.trapStretch(road, 2100, 0, 900) == 0) && (AiRoutes.trapStretch(road, 4000, 100, 0) == 1000), "the stretch at a trap: the hops at its point; a trap aside or on another floor - none");
		check(AiMove.otherLevel(true, -606) && !AiMove.otherLevel(true, 250) && !AiMove.otherLevel(false, -606), "a walk to a level: 606 below is another level, 250 is a slope; a plain walk does not ask");
		check((AiHunt.toMiddle(new int[]{6317, 184549, -3161, 1}, 6254, 184499, -2584) > 800) && AiHunt.walksOn(false, false, AiHunt.toMiddle(new int[]{6317, 184549, -3161, 1}, 6254, 184499, -2584)), "211 cond 4: 80 from Gorr's spot by the map and 577 above it - not the middle, the bot walks on down");
		check(AiHunt.toMiddle(new int[]{6317, 184549, -3161, 1}, 6254, 184499, -3100) < 100, "on Gorr's level the middle is the middle");
		// 216 cond 5: the two chains by the bag.
		final AiQuestPlan.Step s216 = AiQuestPlan.get(216).step(5);
		final Map<Integer, Integer> bag = new HashMap<>();
		bag.put(3122, 1);
		bag.put(3123, 1);
		bag.put(3124, 1);
		check(talks(stageOf(s216, bag), 30210), "216 cond 5: Altran's recommendations - Norman first");
		bag.remove(3123);
		bag.put(3125, 1);
		bag.put(3126, 1);
		check(talks(stageOf(s216, bag), 30688), "216 cond 5: Norman's receipt - Duning");
		bag.remove(3126);
		bag.put(3127, 1);
		AiQuestPlan.Stage g = stageOf(s216, bag);
		check((g != null) && "hunt".equals(g.step().kind()) && (g.step().items().get(0).id() == 3128) && (g.step().items().get(0).count() == 30) && g.step().mobs().equals(Set.of(20267, 20268, 20269, 20270, 20271)) && (g.step().spots().length > 0), "216 cond 5: Duning's instructions - 30 keys of the Breka orcs");
		bag.put(3128, 30);
		check(talks(stageOf(s216, bag), 30688), "216 cond 5: 30 keys - back to Duning");
		bag.remove(3127);
		check(talks(stageOf(s216, bag), 30210), "216 cond 5: the keys without Duning's instructions - Norman");
		bag.remove(3128);
		bag.put(3129, 1);
		bag.put(3130, 70);
		bag.put(3131, 70);
		bag.put(3132, 63);
		g = stageOf(s216, bag);
		check((g != null) && "hunt".equals(g.step().kind()) && (g.step().items().size() == 4), "216 cond 5: Norman's list - the four materials");
		final Set<Integer> rest = g == null ? Set.of() : AiQuestWork.useful(g.step().mobs(), g.step().items(), id -> bag.getOrDefault(id, 0), AiQuestWork.drops(g.step().more().sources(), Map.of()));
		check(rest.equals(Set.of(20202, 20168)), "216 cond 5: powder and whetstones in full - only Dead Seeker and Silenos: " + rest);
		bag.put(3132, 70);
		bag.put(3133, 70);
		check(talks(stageOf(s216, bag), 30210), "216 cond 5: four times 70 - Norman");
		for (int id : new int[] {3125, 3129, 3130, 3131, 3132, 3133})
		{
			bag.remove(id);
		}
		bag.put(3134, 7);
		check(talks(stageOf(s216, bag), 30298), "216 cond 5: the gems are here - Pinter with the second recommendation");
		bag.remove(3124);
		bag.put(3135, 1);
		g = stageOf(s216, bag);
		check((g != null) && "hunt".equals(g.step().kind()) && (g.step().items().get(0).id() == 3136) && g.step().mobs().equals(Set.of(20079, 20080)), "216 cond 5: Pinter's instructions - amber beads of the ants");
		bag.put(3136, 70);
		check(talks(stageOf(s216, bag), 30298), "216 cond 5: 70 beads - Pinter");
		// 221 cond 1: the four proofs.
		final AiQuestPlan.Step s221 = AiQuestPlan.get(221).step(1);
		bag.clear();
		bag.put(3239, 1);
		check(talks(stageOf(s221, bag), 30531), "221 cond 1: nothing yet - Lockirin for the license");
		bag.put(3246, 1);
		for (int notice = 3247; notice <= 3251; notice++)
		{
			bag.put(notice, 1);
		}
		// Balanki's chain (two debtors and the skins) is checked apart, below: here its receipt is in the bag already.
		bag.remove(3248);
		bag.put(3259, 1);
		final int[][] guild = {{3247, 30532, 30517, 3252, 3258}, {3249, 30534, 30555, 3263, 3260}, {3250, 30535, 30554, 3257, 3261}, {3251, 30536, 30556, 3256, 3262}};
		for (int[] w : guild)
		{
			// The notice to the master, the paper of the debtor, the paper to the master, the receipt.
			check(talks(stageOf(s221, bag), w[1]), "221 cond 1: notice " + w[0] + " - master " + w[1]);
			bag.remove(w[0]);
			g = stageOf(s221, bag);
			check(talks(g, w[2]), "221 cond 1: after notice " + w[0] + " - debtor " + w[2]);
			check((w[2] != 30556) || ((g != null) && (g.places().length == 3)), "221 cond 1: Toma has no spawn - his three places");
			bag.put(w[3], 1);
			check(talks(stageOf(s221, bag), w[1]), "221 cond 1: paper " + w[3] + " - back to master " + w[1]);
			bag.remove(w[3]);
			bag.put(w[4], 1);
		}
		check(talks(stageOf(s221, bag), 30531), "221 cond 1: five receipts - Lockirin");
		bag.remove(3259);
		bag.put(3248, 1);
		check(talks(stageOf(s221, bag), 30533), "221 cond 1: notice 2 - Balanki");
		bag.remove(3248);
		check(talks(stageOf(s221, bag), 30519), "221 cond 1: Mion's contribution first");
		bag.put(3253, 1);
		check(talks(stageOf(s221, bag), 30553), "221 cond 1: then Maryse");
		bag.put(3255, 1);
		g = stageOf(s221, bag);
		check((g != null) && g.run().isEmpty() && (g.buy() != null) && (g.buy()[0] == 1867) && (g.buy()[1] == 100), "221 cond 1: Maryse's request - 100 animal skins from the bots' Market (owner quiz 28.12)");
		bag.put(1867, 100);
		check(talks(stageOf(s221, bag), 30553), "221 cond 1: 100 skins - Maryse");
		bag.remove(1867);
		bag.remove(3255);
		bag.put(3254, 1);
		check(talks(stageOf(s221, bag), 30533), "221 cond 1: both contributions - Balanki");
		bag.remove(3253);
		bag.remove(3254);
		bag.put(3259, 1);
		check(talks(stageOf(s221, bag), 30531), "221 cond 1: five receipts - Lockirin");
		accessories();
		for (int id = 3246; id <= 3262; id++)
		{
			bag.remove(id);
		}
		bag.put(3241, 1);
		check(talks(stageOf(s221, bag), 30597), "221 cond 1: the account book is here - Piotur for the seed");
		bag.put(3242, 1);
		check(talks(stageOf(s221, bag), 30466), "221 cond 1: Bright for his list");
		bag.put(3264, 1);
		g = stageOf(s221, bag);
		check((g != null) && "hunt".equals(g.step().kind()) && (g.step().items().size() == 2), "221 cond 1: Bright's list - petals and moss");
		bag.put(3265, 20);
		bag.put(3266, 10);
		check(talks(stageOf(s221, bag), 30466), "221 cond 1: petals and moss - Bright");
		bag.remove(3264);
		bag.remove(3265);
		bag.remove(3266);
		bag.put(3267, 1);
		check(talks(stageOf(s221, bag), 30620), "221 cond 1: the bouquet - Emily");
		bag.remove(3267);
		bag.put(3243, 1);
		check(talks(stageOf(s221, bag), 30005), "221 cond 1: Wilford for the brooch");
		bag.put(3428, 1);
		check(talks(stageOf(s221, bag), 30368), "221 cond 1: the brooch - Lilith");
		bag.remove(3428);
		bag.put(3244, 1);
		check(stageOf(s221, bag) == null, "221 cond 1: four proofs - no stage (the script has set cond 2 by then)");
	}

	/** ADR-0145 (owner quiz 27.12): a quest by its number - the plan's estimate x 1.5, at least 40 minutes; the matrix - 40. */
	private static void limits()
	{
		check(AiQuestLabRun.limitMs(10.0, false) == AiQuestLabRun.LIMIT_MS, "a short quest by its number - 40 minutes");
		check(AiQuestLabRun.limitMs(276.0, false) == (414 * 60_000L), "276 minutes of the plan - 414 minutes by its number");
		check(AiQuestLabRun.limitMs(276.0, true) == AiQuestLabRun.LIMIT_MS, "the matrix - 40 minutes for any quest");
		check(AiQuestLabRun.limitMs(0.0, false) == AiQuestLabRun.LIMIT_MS, "no estimate - 40 minutes");
	}

	// ---------------------------------------------------------------- the cast on every plan

	private static void casting()
	{
		int fit = 0;
		final Map<Integer, String> none = new TreeMap<>();
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			final AiQuestLabRun.Cast c = AiQuestLabRun.casting(p);
			if (c == null)
			{
				final String why = AiQuestLabRun.castWhy(p);
				check(!why.isEmpty(), "#" + p.id() + ": no cast and no reason");
				none.put(p.id(), why);
				continue;
			}
			fit++;
			final String where = "#" + p.id() + " " + p.name() + " cast " + c;
			check((c.level() >= 1) && (c.level() <= AiQuestLabRun.MAX_LEVEL), where + ": level 1-80");
			check((p.max() <= 0) || (c.level() <= p.max()), where + ": level not above the plan's max " + p.max());
			check(AiQuestLab.classTier(c.classId()) >= 0, where + ": a known class");
			check(AiQuestLab.classTier(c.classId()) <= AiQuestLabRun.tierFor(c.level()), where + ": the class's tier fits the level");
			check(c.race().equals(AiQuestLab.classRace(c.classId())), where + ": the race is the class's race");
			check(c.baseClassId() == AiCareer.baseOf(c.classId()), where + ": the base class grows into the class");
			if (!p.classes().isEmpty())
			{
				check(p.classes().contains(c.classId()), where + ": the class is one of the plan's");
			}
			else if (!AiQuestPlan.races(p.id()).isEmpty())
			{
				check(AiQuestPlan.races(p.id()).contains(c.race()), where + ": the race is one of the plan's races");
			}
			final String name = AiQuestLabRun.nameFor(p.id(), c.classId());
			check(name.length() <= 16, where + ": name " + name + " at most 16");
			check(AiQuestLab.labName(name), where + ": name " + name + " matches the lab's pattern");
			check(name.matches("^[A-Za-z][A-Za-z0-9]{2,15}$"), where + ": name " + name + " is a valid bot name (AiBot.NAME_PATTERN)");
		}
		check(fit + none.size() == AiQuestPlan.planCount(), "every plan is cast or listed");
		check(AiQuestPlan.planCount() > 200, "the real quest plan is loaded (" + AiQuestPlan.planCount() + " quests)");
		System.out.println("casting: " + fit + " of " + AiQuestPlan.planCount() + " plans cast, " + none.size() + " without a cast");
		none.forEach((id, why) -> System.out.println("  no cast #" + id + " " + AiQuestPlan.get(id).name() + ": " + why));
		// Q1 Letters of Love: no classes, no races, the start NPC on Talking Island - the human village by the shot quest 257.
		final AiQuestLabRun.Cast q1 = AiQuestLabRun.casting(AiQuestPlan.get(1));
		check((q1 != null) && "HUMAN".equals(q1.race()) && (q1.level() == Math.min(AiQuestPlan.get(1).min() + 2, AiQuestPlan.get(1).max())) && (AiQuestLab.classTier(q1.classId()) == 0), "Q1: a human base class at min + 2 (" + q1 + ")");
		// Q2 What Women Want: the plan's classes (elves and humans), Lv 4 - a base class of the list.
		final AiQuestLabRun.Cast q2 = AiQuestLabRun.casting(AiQuestPlan.get(2));
		check((q2 != null) && AiQuestPlan.get(2).classes().contains(q2.classId()) && (AiQuestLab.classTier(q2.classId()) == 0) && (q2.level() == 4), "Q2: a base class of the plan's list at Lv 4 (" + q2 + ")");
		check(AiQuestLabRun.tierFor(19) == 0 && AiQuestLabRun.tierFor(20) == 1 && AiQuestLabRun.tierFor(39) == 1 && AiQuestLabRun.tierFor(40) == 2 && AiQuestLabRun.tierFor(75) == 2 && AiQuestLabRun.tierFor(76) == 3, "the tiers by level: <20, 20-39, 40-75, 76+");
		check(AiQuestLab.grow(AiQuestLab.baseFighter("HUMAN"), 2) > 0 && AiQuestLab.classTier(AiQuestLab.grow(AiQuestLab.baseFighter("ORC"), 3)) == 3, "a base fighter grows into the 2nd and 3rd profession");
	}

	// ---------------------------------------------------------------- the matrix

	private static final List<AiQuestLog.Event> SEEN = new ArrayList<>();

	private static void note(long t, String bot, int quest, AiQuestLog.Ev ev, int cond, String code)
	{
		AiQuestLog.note(new AiQuestLog.Event(t, bot, quest, "", ev, cond, code, "test", 100, 200, 300));
	}

	private static Map<?, ?> page(long now)
	{
		final String json = AiQuestLabRun.json(now);
		check(json.startsWith("{\"format\":1,"), "the page JSON starts with format 1");
		return (Map<?, ?>) AiData.parseJson(json);
	}

	private static Map<?, ?> resultOf(Map<?, ?> page, int quest)
	{
		for (Object o : AiData.getList(page, "results"))
		{
			if (AiData.getInt(o, "quest") == quest)
			{
				return (Map<?, ?>) o;
			}
		}
		return null;
	}

	private static List<AiQuestLabRun.Action> creates(List<AiQuestLabRun.Action> all)
	{
		final List<AiQuestLabRun.Action> out = new ArrayList<>();
		for (AiQuestLabRun.Action a : all)
		{
			if (a.create())
			{
				out.add(a);
			}
		}
		return out;
	}

	private static List<String> removals(List<AiQuestLabRun.Action> all)
	{
		final List<String> out = new ArrayList<>();
		for (AiQuestLabRun.Action a : all)
		{
			if (!a.create())
			{
				out.add(a.bot());
			}
		}
		return out;
	}

	private static void matrix(Path tmp) throws Exception
	{
		AiQuestLog.labSink(new AiQuestLog.Sink()
		{
			@Override
			public boolean owns(String bot)
			{
				return AiQuestLab.is(bot);
			}

			@Override
			public void on(AiQuestLog.Event e)
			{
				SEEN.add(e);
				AiQuestLabRun.on(e);
			}
		});
		final List<Integer> ids = new ArrayList<>();
		for (AiQuestPlan.Plan p : new TreeMap<>(planMap()).values())
		{
			if ((AiQuestLabRun.casting(p) != null) && (ids.size() < 12))
			{
				ids.add(p.id());
			}
		}
		check(ids.size() == 12, "12 castable quests for the matrix");
		final long t0 = 1_000_000_000_000L;
		AiQuestLabRun.start(ids, false, t0);
		List<AiQuestLabRun.Action> acts = AiQuestLabRun.due(t0);
		final List<AiQuestLabRun.Action> first = creates(acts);
		check(first.size() == AiQuestLabRun.BATCH, "the first batch is " + AiQuestLabRun.BATCH + " bots (" + first.size() + ")");
		final String[] bot = new String[12];
		for (int i = 0; i < first.size(); i++)
		{
			final AiQuestLabRun.Action a = first.get(i);
			check(a.quest() == ids.get(i), "the batch keeps the queue's order (" + i + ")");
			bot[i] = a.bot();
			check(AiQuestLabRun.awaits(a.quest(), a.bot()), a.bot() + " awaits its creation");
			AiQuestLabRun.created(a.quest(), a.bot(), null, t0);
			check(!AiQuestLabRun.awaits(a.quest(), a.bot()), a.bot() + " no longer awaits after created");
			check(AiQuestLab.is(a.bot()), a.bot() + " is a quest lab bot");
		}
		Map<?, ?> pg = page(t0);
		check(AiData.getInt(pg, "queue") == 2, "2 quests wait in the queue");
		check(AiData.getList(pg, "active").size() == 10, "10 active");
		check(creates(AiQuestLabRun.due(t0 + 1000)).isEmpty(), "no 11th bot while 10 are active");
		// COND, then DONE -> PASS.
		note(t0 + 60_000, bot[0], ids.get(0), AiQuestLog.Ev.COND, 2, "");
		pg = page(t0 + 60_000);
		boolean condSeen = false;
		for (Object o : AiData.getList(pg, "active"))
		{
			condSeen |= bot[0].equals(AiData.getString(o, "bot", "")) && (AiData.getInt(o, "cond") == 2);
		}
		check(condSeen, "COND moves the active quest's cond");
		note(t0 + 5 * 60_000, bot[0], ids.get(0), AiQuestLog.Ev.DONE, 2, "");
		Map<?, ?> r = resultOf(page(t0 + 5 * 60_000), ids.get(0));
		check((r != null) && "PASS".equals(AiData.getString(r, "verdict", "")) && (AiData.getInt(r, "minutes") == 5) && bot[0].equals(AiData.getString(r, "bot", "")), "DONE -> PASS, 5 min, the bot named");
		acts = AiQuestLabRun.due(t0 + 6 * 60_000);
		check(removals(acts).contains(bot[0]), "the bot of a finished quest is to be removed");
		check((creates(acts).size() == 1) && (creates(acts).get(0).quest() == ids.get(10)), "the freed place takes the next quest");
		bot[10] = creates(acts).get(0).bot();
		AiQuestLabRun.created(ids.get(10), bot[10], null, t0 + 6 * 60_000);
		AiQuestLabRun.removed(bot[0]);
		check(!removals(AiQuestLabRun.due(t0 + 6 * 60_000)).contains(bot[0]), "a removed bot is not removed again");
		// DROPPED with a code, REFUSED without one.
		note(t0 + 7 * 60_000, bot[1], ids.get(1), AiQuestLog.Ev.DROPPED, 1, AiQuestLog.CODE_NO_PATH);
		r = resultOf(page(t0 + 7 * 60_000), ids.get(1));
		check((r != null) && "FAIL".equals(AiData.getString(r, "verdict", "")) && "NO_PATH".equals(AiData.getString(r, "code", "")), "DROPPED -> FAIL with the event's code");
		note(t0 + 8 * 60_000, bot[2], ids.get(2), AiQuestLog.Ev.REFUSED, 0, "");
		r = resultOf(page(t0 + 8 * 60_000), ids.get(2));
		check((r != null) && "FAIL".equals(AiData.getString(r, "verdict", "")) && "NPC_REFUSED".equals(AiData.getString(r, "code", "")), "REFUSED without a code -> FAIL NPC_REFUSED");
		// Another quest's event of a lab bot is ignored.
		note(t0 + 9 * 60_000, bot[3], ids.get(0), AiQuestLog.Ev.DONE, 9, "");
		check(resultOf(page(t0 + 9 * 60_000), ids.get(3)) == null, "an event of another quest does not end the bot's quest");
		// Deaths: alive -> dead counts once.
		AiQuestLabRun.observe(bot[3], 11, 22, 33, true, t0 + 9 * 60_000);
		AiQuestLabRun.observe(bot[3], 11, 22, 33, true, t0 + 9 * 60_000 + 30_000);
		AiQuestLabRun.observe(bot[3], 11, 22, 33, false, t0 + 10 * 60_000);
		AiQuestLabRun.observe(bot[3], 44, 55, 66, true, t0 + 11 * 60_000);
		AiQuestLabRun.observe(bot[3], 44, 55, 66, false, t0 + 12 * 60_000);
		final AiQuestPlan.Plan p3 = AiQuestPlan.get(ids.get(3));
		final int cond3 = p3.steps().isEmpty() ? 1 : p3.steps().get(p3.steps().size() - 1).cond();
		note(t0 + 13 * 60_000, bot[3], ids.get(3), AiQuestLog.Ev.COND, cond3, "");
		AiQuestLabRun.observe(bot[3], 44, 55, 66, false, t0 + 14 * 60_000);
		// The timeout: not at 39:59.999, exactly at minute 40.
		acts = AiQuestLabRun.due(t0 + AiQuestLabRun.LIMIT_MS - 1);
		check(resultOf(page(t0 + AiQuestLabRun.LIMIT_MS - 1), ids.get(3)) == null, "no timeout before minute 40");
		check((creates(acts).size() == 1) && (creates(acts).get(0).quest() == ids.get(11)), "the last queued quest takes a freed place");
		bot[11] = creates(acts).get(0).bot();
		AiQuestLabRun.created(ids.get(11), bot[11], null, t0 + AiQuestLabRun.LIMIT_MS - 1);
		acts = AiQuestLabRun.due(t0 + AiQuestLabRun.LIMIT_MS);
		r = resultOf(page(t0 + AiQuestLabRun.LIMIT_MS), ids.get(3));
		final AiQuestPlan.Step s3 = p3.step(cond3);
		check((r != null) && "FAIL".equals(AiData.getString(r, "verdict", "")) && "TIMEOUT".equals(AiData.getString(r, "code", "")), "minute 40 -> FAIL TIMEOUT");
		check((r != null) && (AiData.getInt(r, "minutes") == 40) && (AiData.getInt(r, "cond") == cond3) && AiData.getString(r, "step", "?").equals(s3 == null ? "" : s3.title()), "the timeout keeps the minutes, the cond and the step title");
		check((r != null) && (AiData.getInt(r, "x") == 44) && (AiData.getInt(r, "y") == 55) && (AiData.getInt(r, "z") == 66), "the timeout keeps the bot's last place");
		check((r != null) && (AiData.getInt(r, "deaths") == 2), "two deaths counted (alive -> dead twice), no failure by themselves");
		check(removals(acts).contains(bot[3]), "the timed out bot is to be removed");
		check(resultOf(page(t0 + AiQuestLabRun.LIMIT_MS), ids.get(10)) == null, "the quest created at minute 6 has not timed out yet");
		// The lab bots' events went to the sink, never to the live bots' journal.
		check(!SEEN.isEmpty(), "the sink got the lab bots' events");
		check(!AiQuestLog.json(Map.of()).contains(bot[0]) && !AiQuestLog.json(Map.of()).contains(bot[3]), "the live bots' journal has no lab bot");
		// SKIP NOT_IN_PLAN.
		int missing = 9_999;
		while (AiQuestPlan.get(missing) != null)
		{
			missing++;
		}
		AiQuestLabRun.start(List.of(missing), false, t0 + AiQuestLabRun.LIMIT_MS);
		r = resultOf(page(t0 + AiQuestLabRun.LIMIT_MS), missing);
		check((r != null) && "SKIP".equals(AiData.getString(r, "verdict", "")) && "NOT_IN_PLAN".equals(AiData.getString(r, "code", "")), "a quest not in the plan -> SKIP NOT_IN_PLAN");
		check(AiQuestLabRun.start(List.of(ids.get(0)), true, t0).contains("runs"), "all is refused while a run goes on");
		// clear is refused while running; stop empties the queue only.
		check(AiQuestLabRun.clear().contains("runs"), "clear is refused while the lab runs");
		AiQuestLabRun.start(List.of(ids.get(0)), false, t0 + AiQuestLabRun.LIMIT_MS);
		check(AiData.getInt(page(t0 + AiQuestLabRun.LIMIT_MS), "queue") == 1, "a quest added to the running lab waits in the queue");
		AiQuestLabRun.stop();
		pg = page(t0 + AiQuestLabRun.LIMIT_MS);
		check((AiData.getInt(pg, "queue") == 0) && (AiData.getList(pg, "active").size() == 2), "stop: the queue empty, the 2 active play on");
		final Map<?, ?> sum = (Map<?, ?>) AiData.get(pg, "summary");
		check((AiData.getInt(sum, "pass") == 1) && (AiData.getInt(sum, "skip") == 1) && (AiData.getInt(sum, "left") == 2), "the summary counts PASS 1, SKIP 1, left 2");
		check(AiData.get(sum, "byCode") instanceof Map<?, ?> codes && (AiData.getInt(codes, "TIMEOUT") == 7), "byCode: 7 timeouts (the 7 bots created at minute 0 and still on)");
		// The file and the "restart".
		final String text = read(AiQuestLabRun.file);
		check(text.startsWith("{\"format\":1,"), "questlab.json: format first");
		final List<String> before = AiQuestLabRun.activeBots();
		AiQuestLabRun.forgetLoaded();
		AiQuestLabRun.load();
		check(AiQuestLabRun.activeBots().isEmpty(), "after the restart nothing is active");
		pg = page(t0 + AiQuestLabRun.LIMIT_MS + 60_000);
		check(AiData.getInt(pg, "queue") == 2, "after the restart the 2 active quests are back in the queue");
		check(resultOf(pg, ids.get(0)) != null && "PASS".equals(AiData.getString(resultOf(pg, ids.get(0)), "verdict", "")), "the results live through the restart");
		acts = AiQuestLabRun.due(t0 + AiQuestLabRun.LIMIT_MS + 60_000);
		check(removals(acts).containsAll(before), "the bots of the active quests are to be removed after the restart");
		check(creates(acts).isEmpty(), "the same quests are not recreated while their old bots (the same names) are not removed");
		for (String b : removals(acts))
		{
			check(AiQuestLab.is(b), b + " (to remove) is a quest lab bot");
			AiQuestLabRun.removed(b);
		}
		acts = AiQuestLabRun.due(t0 + AiQuestLabRun.LIMIT_MS + 120_000);
		check(creates(acts).size() == 2, "after the removal the 2 quests get their bots again");
		check(removals(acts).isEmpty(), "nothing left to remove");
		// end: the active quests end as SKIP GM, their bots to remove; clear only after.
		final List<String> ended = AiQuestLabRun.endAll(t0 + AiQuestLabRun.LIMIT_MS + 180_000);
		check(ended.size() == 2, "end gives the 2 bots to remove now");
		check(!AiQuestLabRun.running(), "after end nothing runs");
		r = resultOf(page(t0 + AiQuestLabRun.LIMIT_MS + 180_000), ids.get(10));
		check((r != null) && "SKIP".equals(AiData.getString(r, "verdict", "")) && "GM".equals(AiData.getString(r, "code", "")), "end: SKIP GM");
		for (String b : ended)
		{
			AiQuestLabRun.removed(b);
		}
		check(AiQuestLabRun.report(t0).size() > 2, "the text report has the totals and the FAIL lines");
		check(AiQuestLabRun.clear().contains("erased"), "clear works when nothing runs");
		check(AiData.getList(page(t0), "results").isEmpty(), "clear erases the results");
		check(!AiQuestLab.is(bot[0]), "after clear an old lab name is no longer known");
	}

	private static Map<Integer, AiQuestPlan.Plan> planMap()
	{
		final Map<Integer, AiQuestPlan.Plan> m = new TreeMap<>();
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			m.put(p.id(), p);
		}
		return m;
	}

	// ---------------------------------------------------------------- format 2, a broken file

	private static void files(Path tmp) throws Exception
	{
		final String newer = "{\"format\":2,\"run\":{\"id\":5},\"queue\":[1],\"active\":[],\"results\":{}}";
		Files.writeString(AiQuestLabRun.file, newer, StandardCharsets.UTF_8);
		AiQuestLabRun.forgetLoaded();
		AiQuestLabRun.load();
		check(!AiQuestLabRun.running(), "format 2: nothing read");
		AiQuestLabRun.start(List.of(1), false, 1_000L);
		check(read(AiQuestLabRun.file).equals(newer), "format 2: the file is not touched by a change");
		AiQuestLabRun.endAll(2_000L);
		Files.writeString(AiQuestLabRun.file, "{\"format\":1,\"queue\":[1,", StandardCharsets.UTF_8);
		AiQuestLabRun.forgetLoaded();
		AiQuestLabRun.load();
		check(!Files.exists(AiQuestLabRun.file), "a broken file is moved aside");
		boolean bad = false;
		try (DirectoryStream<Path> ds = Files.newDirectoryStream(tmp, "questlab.json.bad-*"))
		{
			for (Path p : ds)
			{
				bad = true;
			}
		}
		check(bad, "the broken file is kept as questlab.json.bad-<time>");
		check(!AiQuestLabRun.running() && AiData.getList(page(1L), "results").isEmpty(), "after a broken file the lab starts empty");
		AiQuestLabRun.start(List.of(1), false, 3_000L);
		check(read(AiQuestLabRun.file).startsWith("{\"format\":1,"), "after a broken file the next change writes a new file");
		AiQuestLabRun.endAll(4_000L);
		for (String b : AiQuestLabRun.resultBots())
		{
			AiQuestLabRun.removed(b);
		}
		AiQuestLabRun.clear();
	}

	// ---------------------------------------------------------------- names, rates

	private static void names()
	{
		check(AiQuestLab.labName("Ql101Gladiator"), "Ql101Gladiator has the lab's pattern");
		check(!AiQuestLab.labName("Aldren") && !AiQuestLab.labName("Qlarion") && !AiQuestLab.labName("Lb51Gladiator") && !AiQuestLab.labName("ql1Fighter"), "the bots' own names and the craft lab's are not the quest lab's");
		check(!AiQuestLab.is("Ql101Gladiator"), "a name of the pattern the lab did not make is not a lab bot");
		check(!AiQuestLab.removeNow("Aldren"), "the removal refuses a foreign name");
		check(!AiQuestLab.removeNow("Ql101Gladiator"), "the removal refuses a pattern name the lab did not make");
	}

	@SuppressWarnings("unchecked")
	private static void rates() throws Exception
	{
		final long t = 5_000_000L;
		AiQuestLabRun.start(List.of(1), false, t);
		final List<AiQuestLabRun.Action> acts = creates(AiQuestLabRun.due(t));
		check(acts.size() == 1, "one bot for Q1");
		final String ql = acts.get(0).bot();
		check(AiQuestLab.is(ql) && AiCraftLab.isLab(ql), ql + ": AiCraftLab.isLab knows the quest lab bot (the isolation)");
		check(AiCraftLab.labSide(ql) && !AiCraftLab.sameMarket(ql, "Aldren"), ql + ": the lab's own Market");
		check(AiCraftLab.questItemBonus(ql) == 1f, ql + ": hook H12 is 1 (quest items as on the server)");
		check(AiCraftLab.speed(ql) == 1, ql + ": the craft lab's speed is 1");
		final Field f = AiCraftLab.class.getDeclaredField("MEMBERS");
		f.setAccessible(true);
		final Map<String, AiCraftLab.Member> members = (Map<String, AiCraftLab.Member>) f.get(null);
		members.put("lb51gladiator", new AiCraftLab.Member("Lb51Gladiator", 2, 51, false));
		try
		{
			check(AiCraftLab.questItemBonus("Lb51Gladiator") == AiCraftLab.QUEST_ITEM_BONUS, "a craft lab bot keeps hook H12 x" + AiCraftLab.QUEST_ITEM_BONUS);
			check(AiCraftLab.speed("Lb51Gladiator") == AiCraftLab.SPEED, "a craft lab bot keeps its speed x" + AiCraftLab.SPEED);
			check(AiCraftLab.questItemBonus(ql) == 1f, ql + ": still 1 while the craft lab runs");
			check(AiCraftLab.questItemBonus("Aldren") == 1f, "a usual bot: 1");
		}
		finally
		{
			members.clear();
		}
		AiQuestLabRun.endAll(t + 1);
		for (String b : AiQuestLabRun.resultBots())
		{
			AiQuestLabRun.removed(b);
		}
		AiQuestLabRun.clear();
	}

	// ---------------------------------------------------------------- a removal that failed, the remove key

	private static int failLines(String bot) throws java.io.IOException
	{
		AiQuestLabRun.flushLog();
		if (!Files.exists(AiQuestLabRun.logFile))
		{
			return 0;
		}
		int n = 0;
		for (String l : read(AiQuestLabRun.logFile).split("\n"))
		{
			if (l.contains("REMOVE FAILED " + bot + ":"))
			{
				n++;
			}
		}
		return n;
	}

	private static void leftovers() throws Exception
	{
		final long t = 9_000_000L;
		final long retry = AiQuestLabRun.REMOVE_RETRY_MS;
		check(retry == 5 * 60_000L, "a failed removal is retried every 5 minutes");
		AiQuestLabRun.start(List.of(1), false, t);
		final List<AiQuestLabRun.Action> made = creates(AiQuestLabRun.due(t));
		check(made.size() == 1, "one bot for Q1 (leftovers)");
		final String ql = made.get(0).bot();
		AiQuestLabRun.created(1, ql, null, t);
		final int linesBefore = failLines(ql);
		final List<String> ended = AiQuestLabRun.endAll(t + 1_000);
		check(ended.contains(ql), "end gives the bot to remove");
		AiQuestLabRun.removeFailed(ql, t + 1_000); // The deletion failed.
		check(failLines(ql) == linesBefore + 1, "a failed removal writes one journal line");
		check(AiQuestLabRun.clear().contains("still to be removed"), "clear is refused while a lab bot is still to remove");
		check(AiQuestLab.is(ql), "a bot whose removal failed is still a lab bot");
		// The retry: not at every tick, once per 5 minutes.
		check(!removals(AiQuestLabRun.due(t + 1_000 + 30_000)).contains(ql), "no retry 30 s after the failed try");
		check(!removals(AiQuestLabRun.due(t + 1_000 + retry - 1)).contains(ql), "no retry before 5 minutes");
		check(removals(AiQuestLabRun.due(t + 1_000 + retry)).contains(ql), "the retry 5 minutes after the failed try");
		check(!removals(AiQuestLabRun.due(t + 1_000 + retry + 30_000)).contains(ql), "the retry is handed once, not again at the next tick");
		AiQuestLabRun.removeFailed(ql, t + 1_000 + retry);
		check(failLines(ql) == linesBefore + 2, "the second failed try: one more journal line (two in all)");
		check(!removals(AiQuestLabRun.due(t + 1_000 + retry + retry - 1)).contains(ql), "the next retry waits 5 minutes after the second failure");
		// The file keeps the bots to remove; the restart.
		final String text = read(AiQuestLabRun.file);
		check(text.contains("\"remove\":[\"" + ql + "\"]"), "questlab.json keeps the bot to remove (" + ql + ")");
		AiQuestLabRun.forgetLoaded();
		AiQuestLabRun.load();
		check(AiQuestLab.is(ql), "after the restart the leftover is still a lab bot");
		check(removals(AiQuestLabRun.due(t + 3 * retry)).contains(ql), "after the restart the leftover is still to remove");
		check(AiQuestLabRun.clear().contains("still to be removed"), "after the restart clear is still refused");
		AiQuestLabRun.removed(ql);
		check(!read(AiQuestLabRun.file).contains("\"remove\":[\"" + ql + "\"]"), "the confirmed removal leaves the file's list");
		check(AiQuestLabRun.clear().contains("erased"), "after the confirmed removal clear works");
		check(!AiQuestLab.is(ql), "after the removal and clear the name is no longer known");
		// A file without the key: no bot to remove.
		Files.writeString(AiQuestLabRun.file, "{\"format\":1,\"run\":{\"id\":5,\"started\":5,\"mode\":\"one\"},\"queue\":[],\"active\":[],\"results\":{\"1\":{\"verdict\":\"PASS\",\"bot\":\"Ql1Fighter\"}}}", StandardCharsets.UTF_8);
		AiQuestLabRun.forgetLoaded();
		AiQuestLabRun.load();
		check(removals(AiQuestLabRun.due(t + 4 * retry)).isEmpty(), "a file without the remove key: no bot to remove");
		check(AiQuestLabRun.clear().contains("erased"), "a file without the remove key: clear works");
		// A file with the key and an active quest: both lists joined.
		Files.writeString(AiQuestLabRun.file, "{\"format\":1,\"run\":{\"id\":6,\"started\":6,\"mode\":\"one\"},\"queue\":[],\"active\":[{\"bot\":\"Ql2Mage\",\"quest\":2}],\"remove\":[\"Ql3Fighter\",\"\"],\"results\":{}}", StandardCharsets.UTF_8);
		AiQuestLabRun.forgetLoaded();
		AiQuestLabRun.load();
		final List<String> both = removals(AiQuestLabRun.due(t + 5 * retry));
		check(both.contains("Ql3Fighter") && both.contains("Ql2Mage") && (both.size() == 2), "the file's remove list and the active quest's bot are both to remove (" + both + ")");
		check(AiQuestLab.is("Ql3Fighter") && AiQuestLab.is("Ql2Mage"), "both are lab bots after the load");
		final String round = read(AiQuestLabRun.file);
		check(round.contains("\"remove\":[\"Ql3Fighter\",\"Ql2Mage\"]"), "the joined list is written back on the restart");
		final List<String> last = AiQuestLabRun.endAll(t + 5 * retry);
		check(last.contains("Ql3Fighter") && last.contains("Ql2Mage"), "end gives the leftovers too");
		for (String b : last)
		{
			AiQuestLabRun.removed(b);
		}
		check(!AiQuestLabRun.running() && AiQuestLabRun.clear().contains("erased"), "the round trip ends empty");
	}

	// ---------------------------------------------------------------- the wiring by the text

	private static void wiring(Path root) throws Exception
	{
		final String manager = read(root.resolve("src").resolve("aibots").resolve("AiBotManager.java"));
		final String lab = read(root.resolve("src").resolve("aibots").resolve("AiQuestLab.java"));
		final String craft = read(root.resolve("src").resolve("aibots").resolve("AiCraftLab.java"));
		final String bot = read(root.resolve("src").resolve("aibots").resolve("AiBot.java"));
		check(manager.contains("case \"questlab\":") && manager.contains("AiQuestLab.command(gm, arg, rest.toString())"), "AiBotManager: //aibot questlab -> AiQuestLab.command");
		check(manager.contains("case \"quest\":") && manager.contains(".getQuest().force(questId, false)") && manager.contains(".getQuest().gmDrop(") && manager.contains(".getQuest().resetBans()") && manager.contains(".getQuest().status()"), "AiBotManager: //aibot quest <bot> take | drop | status | reset");
		final int init = manager.indexOf("AiQuestLab.init();");
		check((init > 0) && (init > manager.indexOf("AiCraftLab.init();")), "AiBotManager.init: AiQuestLab.init() next to AiCraftLab.init()");
		check(manager.contains("AiQuestLab.is(target.getName())"), "AiBotManager: party invites / duels of a lab bot refused");
		final int remove = lab.indexOf("static boolean removeNow(String name)");
		final int guard = lab.indexOf("if (!is(name))", remove);
		final int delete = lab.indexOf("deleteBot(", remove);
		check((remove > 0) && (guard > remove) && (delete > guard), "AiQuestLab.removeNow: is(name) before deleteBot");
		check(lab.indexOf("deleteBot(") == delete && lab.indexOf("deleteBot(", delete + 1) < 0, "AiQuestLab: deleteBot only in removeNow");
		check(lab.contains(".getQuest().force(a.quest(), true)"), "AiQuestLab: the quest forced strictly");
		check(lab.contains("AiQuestLog.labSink("), "AiQuestLab.init: the sink of AiQuestLog");
		check(craft.contains("return isCraftLab(name) ? SPEED : 1;") && craft.contains("return isCraftLab(name) ? QUEST_ITEM_BONUS : 1f;") && craft.contains("return isCraftLab(name) || AiQuestLab.is(name) || AiDungeonLab.is(name);"), "AiCraftLab: isLab knows the quest lab, the rates only the craft lab");
		check(bot.contains("Pattern.compile(\"^[A-Za-z][A-Za-z0-9]{2,15}$\")"), "AiBot.NAME_PATTERN is the copy this harness checks the names with");
	}

	private static String read(Path p) throws java.io.IOException
	{
		return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
	}
}
