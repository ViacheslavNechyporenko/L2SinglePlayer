package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-1008 / ADR-1009 harness (owner quizzes 30.12): the packs for an item (AiFarmPack), the exchange inside a party (AiFarmShare), the clan's
 * tasks (AiClanWork), the work of the dwarves (AiDwarfWork), the weight of the quests (AiQuestWork.gearFactor) - the pure rules on their own
 * numbers, the aim on the real KB, and by the text of the sources the hooks.
 */
public class FarmPackTest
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

	static AiFarmPack.Aim aim(boolean hard, boolean spoilOnly)
	{
		return new AiFarmPack.Aim(1941, "test", null, Set.of(1), 40, hard, spoilOnly);
	}

	static AiFarmPack.Crew crew(int size, boolean front, boolean healer, boolean spoiler)
	{
		return new AiFarmPack.Crew(size, front, healer, spoiler);
	}

	static void pack()
	{
		System.out.println("A the pack");
		check(!AiFarmPack.ready(aim(false, false), crew(2, true, true, true)) && AiFarmPack.ready(aim(false, false), crew(3, false, false, false)), "an ordinary place - from 3, no roles asked");
		check(!AiFarmPack.ready(aim(true, false), crew(4, true, true, true)) && AiFarmPack.ready(aim(true, false), crew(5, true, true, false)), "a hard place - from 5");
		check(!AiFarmPack.ready(aim(true, false), crew(7, false, true, false)), "a hard place without a tank / Destroyer - no");
		check(!AiFarmPack.ready(aim(true, false), crew(7, true, false, false)), "a hard place without a healer - no");
		check(!AiFarmPack.ready(aim(false, true), crew(5, true, true, false)) && AiFarmPack.ready(aim(false, true), crew(3, false, false, true)), "an item only spoiled - with a spoiler");
		check(AiFarmPack.takes(aim(true, false), crew(4, false, false, false), false, false, false), "4 without roles: one more seat for anybody");
		check(!AiFarmPack.takes(aim(true, false), crew(5, false, false, false), false, false, false) && AiFarmPack.takes(aim(true, false), crew(5, false, false, false), true, false, false), "5 without roles: the last two seats are the front's and the healer's");
		check(!AiFarmPack.takes(aim(true, false), crew(6, true, false, false), true, false, false) && AiFarmPack.takes(aim(true, false), crew(6, true, false, false), false, true, false), "6 with a front: the last seat is the healer's");
		check(!AiFarmPack.takes(aim(false, false), crew(7, true, true, true), true, true, true), "7 - full");
		check(AiFarmPack.circle(true, true, true, 99) == AiFarmPack.Circle.SAME_ITEM && AiFarmPack.circle(false, true, true, 99) == AiFarmPack.Circle.SAME_PLACE && AiFarmPack.circle(false, false, true, 99) == AiFarmPack.Circle.CLAN && AiFarmPack.circle(false, false, false, AiFarmShare.FRIEND) == AiFarmPack.Circle.FRIEND && AiFarmPack.circle(false, false, false, 0) == AiFarmPack.Circle.STRANGER, "the circles: the item, the place, the clan, a friend, a stranger");
		double last = 1;
		boolean falls = true;
		for (AiFarmPack.Circle c : AiFarmPack.Circle.values())
		{
			falls &= AiFarmPack.chance(c, 1) < last;
			last = AiFarmPack.chance(c, 1);
		}
		check(falls, "the one that needs the same comes the most willingly, a stranger the least");
		check(AiFarmPack.levelFits(40, 40) && !AiFarmPack.levelFits(40, 33) && AiFarmPack.levelFits(40, 34) && !AiFarmPack.levelFits(40, 55), "the level: at most 6 below the monsters, not outgrown");
		check((AiFarmPack.overWhy(AiFarmPack.CALL_MS, 0, false, true) == null) && (AiFarmPack.overWhy(AiFarmPack.CALL_MS + 1, 0, false, true) != null), "not gathered in 15 minutes - they part");
		check((AiFarmPack.CALL_MS == 900_000L) && (AiFarmPack.overWhy(0, AiFarmPack.PACK_MS, true, true) == null) && (AiFarmPack.overWhy(0, AiFarmPack.PACK_MS + 1, true, true) != null), "hunts 90 minutes at most");
		check(AiFarmPack.overWhy(0, 1, true, false) != null, "nobody needs it any more - they part");
	}

	static void aims()
	{
		System.out.println("B the aim on the real KB (1941 Brigandine Temper)");
		final List<AiData.FarmMob> rows = new ArrayList<>(AiData.getFarmMobs(1941));
		check(!rows.isEmpty(), "the KB knows its monsters (" + rows.size() + ")");
		if (rows.isEmpty())
		{
			return;
		}
		final AiFarmPack.Aim a = AiFarmPack.aim(1941, "Brigandine Temper", rows, true);
		check((a.zone() != null) && (a.zone().id() == rows.get(0).zoneId()) && a.mobs().contains(rows.get(0).npcId()) && a.hard(), "the place of the best row, hard when it is above the bot");
		check(a.mobs().stream().allMatch(id -> rows.stream().anyMatch(r -> (r.npcId() == id) && (r.zoneId() == a.zone().id()))), "only the monsters of that place");
		check(AiFarmPack.needsPlace(Map.of(1941, 1), a) && !AiFarmPack.needsPlace(Map.of(1941, 0), a) && !AiFarmPack.needsPlace(Map.of(57, 5), a), "who needs the place: lacks something of its monsters");
	}

	static void share()
	{
		System.out.println("C the exchange in a party");
		check(AiFarmShare.deal(true, 0, 1) == AiFarmShare.Deal.GIFT && AiFarmShare.deal(false, AiFarmShare.FRIEND, 1) == AiFarmShare.Deal.GIFT, "a clanmate, a friend - a gift");
		check(AiFarmShare.deal(false, 0, 0.5) == AiFarmShare.Deal.SELL && AiFarmShare.deal(false, 5, 0.1) == AiFarmShare.Deal.GIFT, "a stranger - a sale; the generous gives to one it likes");
		check(AiFarmShare.deal(true, AiFarmShare.FOE, 0) == AiFarmShare.Deal.NONE, "a bad relation - nothing, a clanmate too");
		check((AiFarmShare.count(5, 3, 9) == 3) && (AiFarmShare.count(5, 9, 2) == 2) && (AiFarmShare.count(0, 9, 2) == 0) && (AiFarmShare.count(5, 5, -1) == 0), "never more than the surplus, the bag, the need");
	}

	static String cls(int id)
	{
		return id == 1 ? "recipe" : id == 2 ? "part" : id == 3 ? "material" : id == 4 ? "gem" : id == 5 ? "crystal" : null;
	}

	static void clan()
	{
		System.out.println("D the clan's tasks");
		final Map<Integer, Integer> tank = new LinkedHashMap<>();
		tank.put(1, 1);
		tank.put(2, 14);
		final Map<Integer, Integer> mage = new LinkedHashMap<>();
		mage.put(3, 200);
		mage.put(4, 10);
		mage.put(5, 10);
		final List<AiClanWork.Need> queue = List.of(new AiClanWork.Need("Tank", false, tank), new AiClanWork.Need("Mage", true, mage));
		Map<Integer, Integer> open = AiClanWork.open(queue, "Other", false, Map.of(), Map.of(), FarmPackTest::cls);
		check(new ArrayList<>(open.keySet()).equals(List.of(1, 2, 3)), "the fighters' half: the tank's needs first; gems and crystals are no task: " + open);
		check((open.get(1) == 1) && (open.get(2) == AiClanWork.PARTS) && (open.get(3) == AiClanWork.MATERIALS), "not much on one member: 1 recipe, 10 parts, 60 materials");
		check(new ArrayList<>(AiClanWork.open(queue, "Other", true, Map.of(), Map.of(), FarmPackTest::cls).keySet()).equals(List.of(3, 1, 2)), "the mages' half: the mage's needs first");
		open = AiClanWork.open(queue, "Other", false, Map.of(2, 4), Map.of(1, 1, 2, 7), FarmPackTest::cls);
		check(!open.containsKey(1) && (open.get(2) == 3), "less the clan stock and what others farm already: " + open);
		check(!AiClanWork.open(queue, "tank", false, Map.of(), Map.of(), FarmPackTest::cls).containsKey(1), "its own needs are its own goal, not a task");
		check((AiClanWork.dropBonus(0) == 0) && (AiClanWork.dropBonus(2) == 2) && (AiClanWork.dropBonus(50) == AiClanWork.DROP_MAX) && (AiClanWork.DROP_MAX < 5), "a raid boss with the needed drop comes nearer, a quest boss still first");
		check(AiClanWork.poorlyDressed(0.49) && !AiClanWork.poorlyDressed(0.5), "fewer than half dressed - the gear before the clan hall");
		check((AiClanWork.help(400, 1000, 0) == 400) && (AiClanWork.help(600, 1000, 0) == 0) && (AiClanWork.help(400, 1000, 500) == 0) && (AiClanWork.help(0, 1000, 0) == 0), "the treasury: the whole shortfall up to its half, less the leader's errand, or nothing");
	}

	static void dwarves()
	{
		System.out.println("E the dwarves");
		final Map<Integer, Integer> d = AiDwarfWork.deficit(List.of(Map.of(3, 100, 2, 5, 4, 9), Map.of(1, 1, 2, 5, 5, 3)), id -> id == 2 ? 4 : 0, FarmPackTest::cls, id -> 10);
		check(new ArrayList<>(d.keySet()).equals(List.of(1, 2, 3)) && (d.get(2) == 6), "recipes, parts, materials; less what is offered; no gems, no crystals: " + d);
		check(AiDwarfWork.worthBreaking(790, 10, 100) && !AiDwarfWork.worthBreaking(810, 10, 100) && !AiDwarfWork.worthBreaking(0, 10, 100) && !AiDwarfWork.worthBreaking(10, 0, 100), "a piece to break costs at most 80 % of its crystals");
		check(AiDwarfWork.worthMaking(200, 100, 60) && !AiDwarfWork.worthMaking(200, 100, 50), "for sale only at a gain, the chance counted");
		check((AiDwarfWork.lack(20, 0, 0) == 20) && (AiDwarfWork.lack(20, 20, 20) == 20) && (AiDwarfWork.lack(20, 40, 20) == 0) && (AiDwarfWork.lack(20, 5, 10) == 25), "a craft for others: the own goal is served first");
	}

	static void quests()
	{
		System.out.println("F the quests");
		check((AiQuestWork.gearFactor(true, true) == 1) && (AiQuestWork.gearFactor(false, false) == 1) && (AiQuestWork.gearFactor(true, false) < 0.5), "an ordinary quest waits while the gear lacks something, a useful one does not");
	}

	static String src(String root, String file) throws Exception
	{
		return Files.readString(Path.of(root, "src", "aibots", file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	static void hooks(String root) throws Exception
	{
		System.out.println("G the hooks by the text of the sources");
		final String[][] hooks =
		{
			{ "AiFarm.java", "AiFarmPack.afterDeaths(" },
			{ "AiFarm.java", "AiFarmPack.tooHard(" },
			{ "AiFarm.java", "AiFarmPack.together(" },
			{ "AiFarm.java", "AiClanWork.jobs(" },
			{ "AiHunt.java", "AiFarmPack.place(player" },
			{ "AiGroup.java", "AiFarmPack.seek(_bot, p, now)" },
			{ "AiGroup.java", "AiFarmPack.packTick(_bot, p, now)" },
			{ "AiGroup.java", "AiFarmPack.left(_bot)" },
			{ "AiGroup.java", "AiFarmPack.forget(_bot)" },
			{ "AiGroup.java", "AiFarmShare.tick(_bot, p, now)" },
			{ "AiQuest.java", "AiFarmPack.inPack(player)" },
			{ "AiQuest.java", "AiQuestWork.gearFactor(" },
			{ "AiClan.java", "AiClanWork.poorlyDressed(" },
			{ "AiClanStock.java", "AiClanWork.payCraft(" },
			{ "AiClanStock.java", "AiClanWork.delivered(" },
			{ "AiRaid.java", "AiClanWork.dropBonus(" },
			{ "AiBazaarBot.java", "AiClanWork.holds(" },
			{ "AiBazaarBot.java", "AiDwarfWork.holds(" },
			{ "AiBazaarBot.java", "AiDwarfWork.buyToBreak(" },
			{ "AiSocial.java", "AiDwarfWork.ownCraft(" },
			{ "AiSocial.java", "AiDwarfWork.withBook(" },
			{ "AiTrip.java", "AiDwarfWork.shopping(" },
			{ "AiTrip.java", "AiDwarfWork.atKeeper(" },
			{ "AiBot.java", "AiDwarfWork.tick(" }
		};
		for (String[] h : hooks)
		{
			check(src(root, h[0]).contains(h[1]), h[0] + " calls " + h[1]);
		}
		final String group = src(root, "AiGroup.java");
		check(group.indexOf("AiFarmPack.seek(") < group.indexOf("if (professionCalls(p) || (farmHold(now) != null))"), "the call goes before the farm hold of a lone bot");
	}

	public static void main(String[] args) throws Exception
	{
		pack();
		aims();
		share();
		clan();
		dwarves();
		quests();
		hooks(args[0]);
		System.out.println(bad == 0 ? "ALL OK (" + ok + ")" : bad + " FAILED, " + ok + " ok");
		System.exit(bad == 0 ? 0 : 1);
	}
}
