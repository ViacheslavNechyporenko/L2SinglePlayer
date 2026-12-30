/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1005 harness (owner's quiz 28.12): the textbook - the draft of the labs and what is released to the live bots - and the rules
 * the live bots take from the dungeon lab. No game, no database.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class TextbookTest
{
	private static int _checks;
	private static int _fails;

	private TextbookTest()
	{
	}

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (ok)
		{
			System.out.println("ok   " + what);
		}
		else
		{
			_fails++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final Path root = Path.of(args[0]);
		final Path file = Files.createTempFile("textbook", ".json");
		try
		{
			Files.delete(file);
			AiTextbook.use(file);
			book(file);
			lab();
			inside();
			alone();
			days();
			raids(file);
			page();
		}
		finally
		{
			Files.deleteIfExists(file);
		}
		AiTextbook.use(Files.createTempFile("textbook_none", ".json"));
		wiring(root);
		System.out.println(_fails == 0 ? "TEXTBOOK TEST ALL OK (" + _checks + ")" : "TEXTBOOK TEST FAILED (" + _fails + " of " + _checks + ")");
		System.exit(_fails == 0 ? 0 : 1);
	}

	/** The two copies, the button, the file. */
	private static void book(Path file) throws Exception
	{
		check((AiTextbook.version() == 1) && !AiTextbook.pending(), "no file: version 1, nothing waits for the button");
		check((AiTextbook.lab().of("corridorMax") == 3) && (AiTextbook.live().of("corridorMax") == 3) && (AiTextbook.live().of("pack1") == 1) && (AiTextbook.live().of("pack2") == 2) && (AiTextbook.live().of("pack4") == 3) && (AiTextbook.live().of("pack6") == 4), "the defaults are what the lab learned: a corridor up to three, packs 1 / 2 / 3 / 4 (ADR-1001)");
		check((AiTextbook.live().of("levelBelow") == 3) && (AiTextbook.live().of("levelAbove") == 2) && (AiTextbook.live().of("levelAboveBig") == 4) && (AiTextbook.live().of("pullerHp") == 30) && (AiTextbook.live().of("healerMp") == 30), "the defaults: monsters -3..+2 (a big group +4), the puller from 30 % HP, the healer from 30 % mana (quiz 28.12)");
		check((AiTextbook.live().of("quotaMin") == 30) && (AiTextbook.live().of("quotaMax") == 180), "the defaults: half an hour to three hours a day for a bot (owner 28.12)");
		check((AiTextbook.KEYS.size() == 19) && AiTextbook.KEYS.values().stream().allMatch(k -> (k.def() >= k.min()) && (k.def() <= k.max())), "every rule has its default inside its bounds (" + AiTextbook.KEYS.size() + ")");
		check("no such rule: nothing".equals(AiTextbook.set("nothing", 1)) && (AiTextbook.set("pack2", 9) != null) && (AiTextbook.set("pack2", 0) != null) && !AiTextbook.pending(), "a rule that is not there and a number out of the bounds are refused");
		check((AiTextbook.set("quotaMin", 200) != null) && (AiTextbook.set("outingMax", 20) != null), "the least over the most is refused (the day's minutes, the length of an outing)");
		check((AiTextbook.set("pack2", 3) == null) && (AiTextbook.lab().of("pack2") == 3) && (AiTextbook.live().of("pack2") == 2) && AiTextbook.pending(), "a number of the draft: the lab has it, the bots do not - it waits for the button");
		check(Files.exists(file), "the draft is in the file at once");
		AiTextbook.use(file);
		check((AiTextbook.lab().of("pack2") == 3) && (AiTextbook.live().of("pack2") == 2) && (AiTextbook.version() == 1), "after a restart: the draft is kept, the bots still have the old number");
		check((AiTextbook.release(5_000) == 2) && (AiTextbook.live().of("pack2") == 3) && !AiTextbook.pending(), "the button: the draft goes to the bots, the version grows");
		check(AiTextbook.release(6_000) == 2, "the button with nothing new: the version stays");
		AiTextbook.use(file);
		check((AiTextbook.version() == 2) && (AiTextbook.live().of("pack2") == 3), "after a restart the bots have the released number and the version");
		AiTextbook.set("pack2", 4);
		AiTextbook.revert();
		check((AiTextbook.lab().of("pack2") == 3) && !AiTextbook.pending(), "a try that did not work: the draft goes back to what the bots have");
		check((AiTextbook.set("pack2", 2) == null) && (AiTextbook.release(7_000) == 3) && (AiTextbook.live().of("pack2") == 2), "back to the lab's number - version 3");
		Files.writeString(file, "{\"format\":1,\"version\":7,\"dungeon\":{\"draft\":{\"pack2\":99,\"junk\":5},\"released\":{\"pack2\":-4}}}", StandardCharsets.UTF_8);
		AiTextbook.use(file);
		check((AiTextbook.lab().of("pack2") == 4) && (AiTextbook.live().of("pack2") == 1) && (AiTextbook.version() == 7), "a file edited by hand: a number out of the bounds is brought into them, an unknown key is dropped");
		Files.writeString(file, "broken", StandardCharsets.UTF_8);
		AiTextbook.use(file);
		check((AiTextbook.version() == 1) && (AiTextbook.live().of("pack2") == 2), "a broken file: the defaults, nothing is thrown");
		// The review of 29.12 (third look): the unread file is set aside, the next write does not wipe it.
		final Path bad = file.resolveSibling(file.getFileName() + ".bad");
		check(Files.exists(bad) && "broken".equals(Files.readString(bad, StandardCharsets.UTF_8)) && !Files.exists(file), "review 29.12 (3): a broken file is set aside as .bad with what was in it");
		check((AiTextbook.set("pack2", 3) == null) && Files.exists(file) && "broken".equals(Files.readString(bad, StandardCharsets.UTF_8)), "review 29.12 (3): the next write makes a new file, the .bad one stays");
		Files.writeString(file, "[1, 2]", StandardCharsets.UTF_8);
		AiTextbook.use(file);
		check((AiTextbook.version() == 1) && Files.exists(bad) && "[1, 2]".equals(Files.readString(bad, StandardCharsets.UTF_8)) && !Files.exists(file), "review 29.12 (3): a file that is no textbook is set aside too");
		Files.deleteIfExists(bad);
		Files.deleteIfExists(file);
		AiTextbook.use(file);
	}

	/** The lab works by the draft. */
	private static void lab()
	{
		check(AiDungeonLabTactic.corridor(3) && !AiDungeonLabTactic.corridor(4) && (AiDungeonLabTactic.packSize(1) == 1) && (AiDungeonLabTactic.packSize(3) == 2) && (AiDungeonLabTactic.packSize(5) == 3) && (AiDungeonLabTactic.packSize(8) == 4), "the lab by the defaults: as before the textbook");
		AiTextbook.set("corridorMax", 2);
		AiTextbook.set("pack2", 3);
		AiTextbook.set("levelAbove", 5);
		AiTextbook.set("pullerHp", 50);
		check(!AiDungeonLabTactic.corridor(3) && AiDungeonLabTactic.corridor(2) && (AiDungeonLabTactic.packSize(2) == 3) && (AiDungeonLabTactic.pullerHp() == 50), "the lab reads the draft: a corridor up to two, a pack of three for two, the puller from 50 %");
		check(AiDungeonLabTactic.fits(30, 35, 2) && !AiDungeonLabTactic.fits(30, 36, 2), "the lab's rooms by the draft: five levels above");
		check((AiSignsTactic.pack(2) == 2) && !AiSignsTactic.tooStrong(30, 32, 2, false) && AiSignsTactic.tooStrong(30, 33, 2, false), "the live bots do not see the draft: a pack of two, two levels above");
		AiTextbook.release(1);
		check((AiSignsTactic.pack(2) == 3) && !AiSignsTactic.tooStrong(30, 35, 2, false), "after the button the live bots go by it");
		AiTextbook.set("corridorMax", 3);
		AiTextbook.set("pack2", 2);
		AiTextbook.set("levelAbove", 2);
		AiTextbook.set("pullerHp", 30);
		AiTextbook.release(2);
	}

	/** Inside: the pack, the level, the rest. */
	private static void inside()
	{
		check((AiSignsTactic.pack(1) == 1) && (AiSignsTactic.pack(2) == 2) && (AiSignsTactic.pack(3) == 2) && (AiSignsTactic.pack(4) == 3) && (AiSignsTactic.pack(5) == 3) && (AiSignsTactic.pack(6) == 4) && (AiSignsTactic.pack(9) == 4), "the pack of a live group: 1 / 2 / 2 / 3 / 3 / 4 by its size (instruction 4 of the lab)");
		check(!AiSignsTactic.crowded(0, 1) && AiSignsTactic.crowded(1, 1), "alone: a monster with a free aggressive neighbour is not taken - one at a time");
		check(!AiSignsTactic.crowded(1, 2) && AiSignsTactic.crowded(2, 2) && !AiSignsTactic.crowded(2, 4) && AiSignsTactic.crowded(3, 5) && !AiSignsTactic.crowded(3, 6) && AiSignsTactic.crowded(4, 6), "a group: neighbours up to its pack less one");
		check(!AiSignsTactic.tooStrong(35, 37, 3, false) && AiSignsTactic.tooStrong(35, 38, 3, false), "a group up to three: monsters up to two levels above it");
		check(!AiSignsTactic.tooStrong(35, 39, 4, false) && AiSignsTactic.tooStrong(35, 40, 4, false), "a bigger group: up to four above");
		check(!AiSignsTactic.tooStrong(40, 45, 1, true) && AiSignsTactic.tooStrong(40, 46, 1, true), "a strong melee class alone: up to five above (owner 28.12: a dwarf of 40 where the monsters are 45)");
		check(AiSignsTactic.tooStrong(40, 43, 1, false) && !AiSignsTactic.tooStrong(40, 42, 1, false), "anybody else alone: the lab's two levels");
		check(AiSignsTactic.tooStrong(40, 43, 2, true) && !AiSignsTactic.tooStrong(40, 42, 2, true) && AiSignsTactic.tooStrong(40, 45, 5, true), "the strong class's number is for it alone, not for its party");
		check(AiSignsTactic.tooStrongForMage(40, 38) && !AiSignsTactic.tooStrongForMage(40, 37), "a mage alone: only monsters three levels below it");
		check(AiSignsTactic.rests(29, -1, 1, 1) && !AiSignsTactic.rests(30, -1, 1, 1), "no new pull while the one who pulls is below 30 % HP");
		check(AiSignsTactic.rests(90, 20, 2, 3) && !AiSignsTactic.rests(90, 30, 2, 3), "fighters for half of the group: the healer's mana below 30 % is waited for");
		check(!AiSignsTactic.rests(90, 20, 1, 3), "casters are the most of the group: the healer's mana alone does not hold the pull (the lab's rule)");
		check(!AiSignsTactic.rests(90, -1, 2, 2), "no healer near: nothing to wait for");
	}

	/** Alone or with a crew. */
	private static void alone()
	{
		for (String role : new String[]
		{
			"TANK",
			"WARRIOR",
			"DUELIST",
			"POLEARM",
			"DESTROYER",
			"DWARF_HEAVY",
			"DWARF_LIGHT"
		})
		{
			check(AiSignsTactic.soloKind(role) == AiSignsTactic.Solo.STRONG, role + " is a strong class that may stand alone (owner 28.12)");
		}
		check((AiSignsTactic.soloKind("NUKER") == AiSignsTactic.Solo.MAGE) && (AiSignsTactic.soloKind("SUMMONER") == AiSignsTactic.Solo.MAGE), "a mage and a summoner - less often");
		for (String role : new String[]
		{
			"DAGGER",
			"ARCHER",
			"FIST",
			"HEALER",
			"BUFFER"
		})
		{
			check(AiSignsTactic.soloKind(role) == AiSignsTactic.Solo.NO, role + " goes with a crew only");
		}
		check(AiSignsTactic.soloKind(null) == AiSignsTactic.Solo.NO, "a class without a role - with a crew");
		check(AiSignsTactic.solo(AiSignsTactic.Solo.STRONG, 1, 1, 1, false, 7), "a strong class in the weapon and the set of its grade goes alone");
		check(!AiSignsTactic.solo(AiSignsTactic.Solo.STRONG, 1, 0, 1, false, 7) && !AiSignsTactic.solo(AiSignsTactic.Solo.STRONG, 1, -1, 1, false, 7), "an armor piece below the grade, or missing - not alone (owner: \"in the set of the grade\")");
		check(!AiSignsTactic.solo(AiSignsTactic.Solo.STRONG, 0, 1, 1, false, 7), "a weapon below the grade - not alone");
		check(!AiSignsTactic.solo(AiSignsTactic.Solo.STRONG, 2, 2, 1, true, 7), "it did not manage alone lately - it calls for help whatever it wears");
		check(!AiSignsTactic.solo(AiSignsTactic.Solo.NO, 5, 5, 1, false, 0), "a class that does not stand alone - never");
		int mage = 0;
		for (int roll = 0; roll < 100; roll++)
		{
			mage += AiSignsTactic.solo(AiSignsTactic.Solo.MAGE, 1, -1, 1, false, roll) ? 1 : 0;
		}
		check(mage == 25, "a mage goes alone one time of four, its armor is not asked (" + mage + " of 100)");
		check(AiSignsTactic.soloWhy(AiSignsTactic.Solo.STRONG, 1, 0, 1, false).contains("armor grade 0 of 1") && AiSignsTactic.soloWhy(AiSignsTactic.Solo.STRONG, 2, 2, 1, true).contains("help"), "the debug line says why not alone");
		check((AiCoach.STRONG_GRADE_LAG == 10) && (Math.min(2, AiBrain.gradeForLevel(49 - AiCoach.STRONG_GRADE_LAG)) == 1) && (Math.min(2, AiBrain.gradeForLevel(40 - AiCoach.STRONG_GRADE_LAG)) == 1) && (Math.min(2, AiBrain.gradeForLevel(50 - AiCoach.STRONG_GRADE_LAG)) == 2), "a strong class: D lasts to 49, C is asked from 50 (owner: \"a destroyer in D grade at 40-49\")");
		check(AiSignsTactic.failed("death", 3, true) && AiSignsTactic.failed("panic", 9, true) && !AiSignsTactic.failed("death", 10, true), "dead or fled alone sooner than ten minutes inside - it did not manage");
		check(!AiSignsTactic.failed("death", 3, false) && !AiSignsTactic.failed("time", 3, true) && !AiSignsTactic.failed("other", 1, true), "a death in a party, the time up, a trip - no call for help");
	}

	/** How often and how long. */
	private static void days()
	{
		AiSignsTactic.forget();
		final Set<Integer> seen = new HashSet<>();
		boolean inBounds = true;
		boolean dayChanges = false;
		for (int i = 0; i < 300; i++)
		{
			final int q = AiSignsTactic.quota("Bot" + i, 20_000);
			inBounds &= (q >= 30) && (q <= 180);
			seen.add(q);
			dayChanges |= q != AiSignsTactic.quota("Bot" + i, 20_001);
		}
		check(inBounds, "every bot's minutes for the day are from 30 to 180");
		check(seen.size() > 60, "the bots have different minutes (" + seen.size() + " values of 300 bots)");
		check(dayChanges && (AiSignsTactic.quota("Halbert", 20_000) == AiSignsTactic.quota("halbert", 20_000)), "another day - another number; the same day - the same");
		check(AiSignsTactic.goes(0, 60, Long.MAX_VALUE) && !AiSignsTactic.goes(60, 60, Long.MAX_VALUE) && !AiSignsTactic.goes(75, 60, Long.MAX_VALUE), "it goes while it has minutes left for the day");
		check(!AiSignsTactic.goes(10, 60, 29 * 60_000L) && AiSignsTactic.goes(10, 60, 30 * 60_000L), "not sooner than 30 minutes after the last outing (\"not there all the time\")");
		check((AiSignsTactic.outingMs(120, 0) == 30 * 60_000L) && (AiSignsTactic.outingMs(120, 30) == 60 * 60_000L) && (AiSignsTactic.outingMs(120, 31) == 30 * 60_000L), "an outing lasts 30 to 60 minutes");
		check((AiSignsTactic.outingMs(40, 30) == 40 * 60_000L) && (AiSignsTactic.outingMs(5, 30) == 30 * 60_000L), "not over what is left of the day, never under the least");
		final long now = 20_000L * 86_400_000L;
		final String name = "Halbert";
		final int quota = AiSignsTactic.quota(name, 20_000);
		check(AiSignsTactic.goes(name, now), "a fresh day: the bot goes");
		check(!AiSignsTactic.ended(name, "time", 20, true, now + 1) && !AiSignsTactic.goes(name, now + 60_000) && AiSignsTactic.goes(name, now + 1 + (30 * 60_000L)), "after an outing - the pause, then again");
		AiSignsTactic.ended(name, "time", quota, false, now + 2);
		check(!AiSignsTactic.goes(name, now + (3 * 3_600_000L)) && AiSignsTactic.dayText(name, now + 3).startsWith((quota + 20) + " of " + quota), "the day's minutes are spent: no more outings today");
		check(AiSignsTactic.goes(name, now + 86_400_000L + (3 * 3_600_000L)), "the next day it goes again");
		check(AiSignsTactic.ended("Magda", "death", 2, true, now) && AiSignsTactic.help("Magda", now + 60_000) && AiSignsTactic.help("magda", now + AiSignsTactic.HELP_MS - 1) && !AiSignsTactic.help("Magda", now + AiSignsTactic.HELP_MS), "a quick death alone: help is called for the next six hours, then it may try again");
		check(!AiSignsTactic.ended("Edton", "death", 2, false, now) && !AiSignsTactic.help("Edton", now + 1), "a death in a party is no call for help");
		check((AiSignsTactic.gapMs() == 30 * 60_000L) && (AiSignsTactic.LOOK_MS <= AiSignsTactic.gapMs()), "the pause is the textbook's; the look from a town is not rarer than it");
		AiSignsTactic.forget();
		// The walk by the rooms.
		final int[] order = AiSignsTactic.walkOrder(new int[][]
		{
			{
				5000,
				0
			},
			{
				1000,
				0
			},
			{
				3000,
				0
			},
			{
				1200,
				900
			}
		}, 0, 0);
		check(java.util.Arrays.toString(order).equals("[1, 3, 2, 0]"), "the rooms are walked from the nearest one on, each next the nearest of the rest (" + java.util.Arrays.toString(order) + ")");
		check((AiSignsTactic.walkOrder(new int[0][], 0, 0).length == 0) && (AiSignsTactic.walkKey(268_500_000) < 0) && (AiSignsTactic.walkKey(1) != AiSignsTactic.walkKey(2)), "a group of the world has a number below zero - never one of the lab's groups");
		AiDungeonLabTactic.live(true);
		AiTextbook.set("pack2", 4);
		check(AiDungeonLabTactic.packSize(2) == 2, "the driver for the world's bots reads the released rules, not the draft");
		AiDungeonLabTactic.live(false);
		check(AiDungeonLabTactic.packSize(2) == 4, "the driver for the lab reads the draft");
		AiTextbook.revert();
		// The NPC buffer: the set or one by one. The news of the shops.
		check(AiBufferStock.takesSet(8, 0, 20, 100_000, 100_000) && AiBufferStock.takesSet(15, 4, 20, 100_000, 500_000), "a bot with almost nothing on it and the money takes the whole set at once");
		check(!AiBufferStock.takesSet(7, 0, 20, 100_000, 500_000) && !AiBufferStock.takesSet(12, 5, 20, 100_000, 500_000) && !AiBufferStock.takesSet(12, 0, 20, 100_000, 99_999) && !AiBufferStock.takesSet(12, 0, 5, 100_000, 500_000), "a few buffs missing, buffs worn, no money, a set cut down by the owner - one by one");
		final AiBufferStock.Stock all = AiBufferStock.defaults();
		check((AiBufferStock.botSet(all, false).size() <= AiBufferStock.SLOTS) && AiBufferStock.botSet(all, false).stream().allMatch(AiBufferStock.Sold::bots) && (AiBufferStock.total(AiBufferStock.botSet(all, true)) <= AiBufferStock.total(AiBufferStock.fullSet(all, true))), "the set for a bot: the buffs of the full set that are for the bots");
		AiShopNews.forget();
		check((AiShopNews.tell("GM shop", List.of(1, 2, 3), List.of(3, 2, 1), null) == null) && (AiShopNews.version() == 0), "a save that changed nothing a shop sells is no news");
		final String news = AiShopNews.tell("GM shop", List.of(1, 2, 3), List.of(2, 3, 7, 9), id -> id == 7 ? "Bow" : null);
		check("GM shop: appeared 2: Bow (7), #9; gone 1: #1".equals(news) && (AiShopNews.version() == 1) && AiShopNews.recent().equals(List.of(news)), "what appeared and what is gone, by name (" + news + ")");
		final List<Integer> many = new java.util.ArrayList<>();
		for (int i = 1; i <= 30; i++)
		{
			many.add(i);
		}
		check(AiShopNews.tell("NPC buffer", many, null, null).endsWith("and 22 more") && AiShopNews.tell("Luxury shop", null, List.of(5), null).equals("Luxury shop: appeared 1: #5"), "a long list is cut by the count; an empty shop before or after");
		for (int i = 0; i < 80; i++)
		{
			AiShopNews.tell("GM shop", List.of(), List.of(i), null);
		}
		check(AiShopNews.recent().size() == AiShopNews.KEEP, "the last " + AiShopNews.KEEP + " lines are kept");
		AiShopNews.forget();
	}

	/** The starting plans against the bosses. */
	private static void raids(Path file)
	{
		final AiRaidReview.Plan base = AiRaidReview.BASE;
		check((AiTextbook.raid(25001) == null) && AiRaidReview.start(25001).equals(base), "no plan in the textbook: a clan starts as before");
		check(AiTextbook.setRaid(0, new AiTextbook.Raid(2, 1, 4000, 90, 0, 0, false, "x")) != null, "no boss - refused");
		check(AiTextbook.setRaid(25001, new AiTextbook.Raid(4, 1, 4000, 90, 0, 0, false, "x")) != null, "a plan out of the bounds of a raid plan - refused");
		AiRaidReview.learned(25001, new AiRaidReview.Plan(3, 2, 7000, 90, 4, 1, true), "the win of a clan, 14 in the raid");
		check((AiTextbook.raidDraft(25001) != null) && (AiTextbook.raid(25001) == null) && AiRaidReview.start(25001).equals(base) && AiTextbook.pending(), "a clan's win puts its plan into the draft; the other clans do not have it before the button");
		AiTextbook.release(9);
		check(AiRaidReview.start(25001).equals(new AiRaidReview.Plan(3, 2, 7000, 90, 4, 1, true)) && AiRaidReview.start(25002).equals(base), "after the button a clan with no lesson of its own starts from that plan - against that boss only");
		AiTextbook.use(file);
		check((AiTextbook.raid(25001) != null) && "the win of a clan, 14 in the raid".equals(AiTextbook.raid(25001).from()) && AiTextbook.raid(25001).bossFirst(), "the plan survives a restart with where it came from");
		AiTextbook.setRaid(25001, null);
		check((AiTextbook.raidDraft(25001) == null) && (AiTextbook.raid(25001) != null) && AiTextbook.pending(), "taken out of the draft: the bots keep it until the button");
		AiTextbook.release(10);
		check((AiTextbook.raid(25001) == null) && AiRaidReview.start(25001).equals(base), "after the button it is gone for the bots too");
	}

	/** The page's requests. */
	private static void page()
	{
		final int before = AiTextbook.version();
		final String set = AiTextbook.post(AiData.parseJson("{\"set\":{\"gapMin\":45,\"pack6\":5}}"), 100);
		check(set.startsWith("{\"ok\":true") && (AiTextbook.lab().of("gapMin") == 45) && (AiTextbook.live().of("gapMin") == 30) && set.contains("\"pending\":true"), "the page saves numbers of the draft");
		final String bad = AiTextbook.post(AiData.parseJson("{\"set\":{\"gapMin\":1,\"junk\":3},\"release\":true}"), 100);
		check(bad.startsWith("{\"ok\":false") && bad.contains("gapMin is 5..240") && (AiTextbook.version() == before), "a refused number: an error, and nothing is released with it");
		final String raid = AiTextbook.post(AiData.parseJson("{\"raid\":{\"boss\":25010,\"healers\":3,\"tanks\":2,\"waitSec\":7,\"manaPct\":80,\"retreatDead\":5,\"margin\":2,\"bossFirst\":true}}"), 100);
		check(raid.startsWith("{\"ok\":true") && (AiTextbook.handDraft(25010) != null) && (AiTextbook.handDraft(25010).waitMs() == 7000) && "the page".equals(AiTextbook.handDraft(25010).from()) && (AiTextbook.raidDraft(25010) == null), "the page writes the owner's plan into the draft (not among the clans' won ones)");
		final String release = AiTextbook.post(AiData.parseJson("{\"release\":true}"), 200);
		check(release.startsWith("{\"ok\":true") && (AiTextbook.version() == (before + 1)) && (AiTextbook.live().of("gapMin") == 45) && (AiTextbook.raid(25010) != null) && release.contains("\"pending\":false") && release.contains("\"at\":200"), "the button of the page releases the draft");
		AiTextbook.post(AiData.parseJson("{\"set\":{\"gapMin\":60}}"), 300);
		final String revert = AiTextbook.post(AiData.parseJson("{\"revert\":true}"), 300);
		check(revert.startsWith("{\"ok\":true") && (AiTextbook.lab().of("gapMin") == 45), "the page takes the draft back to what the bots have");
		// Owner 29.12 (third look): a clan's win does not replace the owner's plan; the won plan goes first, the owner's is the spare one.
		final AiRaidReview.Plan won = new AiRaidReview.Plan(2, 1, 5000, 90, 0, 0, false);
		AiRaidReview.learned(25010, won, "the win of a clan, 12 in the raid");
		check((AiTextbook.handDraft(25010) != null) && (AiTextbook.handDraft(25010).healers() == 3) && (AiTextbook.raidDraft(25010) != null), "owner 29.12: a clan's win leaves the owner's plan of the boss as it was");
		AiTextbook.post(AiData.parseJson("{\"release\":true}"), 250);
		check(AiRaidReview.start(25010).equals(won) && (AiTextbook.won(25010) != null) && (AiTextbook.hand(25010) != null) && (AiTextbook.hand(25010).healers() == 3), "owner 29.12: a clan starts from the plan a clan won with; the owner's plan waits as the spare one");
		final String noPlan = AiTextbook.post(AiData.parseJson("{\"set\":{\"gapMin\":50},\"raidDrop\":25999}"), 260);
		check(noPlan.startsWith("{\"ok\":false") && noPlan.contains("no plan of a clan for the boss 25999") && (AiTextbook.lab().of("gapMin") == 45), "review 29.12 (3): a plan that is not there is refused before anything is changed");
		check(AiTextbook.post(AiData.parseJson("{\"raidDrop\":\"x\"}"), 260).startsWith("{\"ok\":false"), "review 29.12 (3): a boss id that is no number - refused");
		check(AiTextbook.post(AiData.parseJson("{\"raidDrop\":25010}"), 300).startsWith("{\"ok\":true") && (AiTextbook.raidDraft(25010) == null) && (AiTextbook.handDraft(25010) != null), "the page takes a clan's plan out of the draft");
		AiTextbook.post(AiData.parseJson("{\"release\":true}"), 300);
		check((AiTextbook.won(25010) == null) && AiRaidReview.start(25010).equals(new AiRaidReview.Plan(3, 2, 7000, 80, 5, 2, true)), "owner 29.12: no won plan - the clans start from the owner's");
		check(AiTextbook.post(AiData.parseJson("{\"handDrop\":25010}"), 300).startsWith("{\"ok\":true") && (AiTextbook.handDraft(25010) == null), "the page takes the owner's plan out of the draft");
		AiTextbook.post(AiData.parseJson("{\"release\":true}"), 300);
		unwritten();
		check(AiTextbook.post("nothing", 1).startsWith("{\"ok\":false"), "a request that is no object - an error");
		// The review of 29.12 (second look): a refused request changes nothing, whatever the order of its fields.
		final int qMin = AiTextbook.lab().of("quotaMin");
		final int qMax = AiTextbook.lab().of("quotaMax");
		final int gap = AiTextbook.lab().of("gapMin");
		final String half = AiTextbook.post(AiData.parseJson("{\"set\":{\"quotaMax\":" + (qMax + 20) + ",\"gapMin\":1}}"), 400);
		check(half.startsWith("{\"ok\":false") && (AiTextbook.lab().of("quotaMax") == qMax) && (AiTextbook.lab().of("gapMin") == gap), "review 29.12 (2): one number refused - no number of the request is set");
		final String both = AiTextbook.post(AiData.parseJson("{\"set\":{\"quotaMin\":" + (qMax + 20) + ",\"quotaMax\":" + (qMax + 60) + "}}"), 400);
		check(both.startsWith("{\"ok\":true") && (AiTextbook.lab().of("quotaMin") == (qMax + 20)) && (AiTextbook.lab().of("quotaMax") == (qMax + 60)), "review 29.12 (2): the least and the most moved together above the old most - taken, in this order of the fields");
		final String back = AiTextbook.post(AiData.parseJson("{\"set\":{\"quotaMax\":" + qMax + ",\"quotaMin\":" + qMin + "}}"), 400);
		check(back.startsWith("{\"ok\":true") && (AiTextbook.lab().of("quotaMin") == qMin) && (AiTextbook.lab().of("quotaMax") == qMax), "review 29.12 (2): and moved back together below the new least - in the other order");
		final String cross = AiTextbook.post(AiData.parseJson("{\"set\":{\"quotaMin\":" + (qMax + 5) + "},\"raidDrop\":1}"), 400);
		check(cross.startsWith("{\"ok\":false") && cross.contains("the least is over the most") && (AiTextbook.lab().of("quotaMin") == qMin), "review 29.12 (2): the least over the most - refused");
		final Object state = AiData.parseJson(AiTextbook.json());
		check((state instanceof Map<?, ?> m) && (m.get("keys") instanceof java.util.List<?> keys) && (keys.size() == AiTextbook.KEYS.size()) && (m.get("raid") instanceof Map<?, ?>), "the state of the page is a JSON with every rule and the plans");
	}

	/** The review of 29.12 (third look): the answer of the button is by the result of the write; the next press writes again. */
	private static void unwritten()
	{
		try
		{
			final Path block = Files.createTempFile("textbook-block", ".tmp"); // A file where the folder of the textbook should be: no write gets through.
			final Path file = block.resolve("textbook.json");
			AiTextbook.use(file);
			final int v = AiTextbook.version();
			final String first = AiTextbook.post(AiData.parseJson("{\"set\":{\"gapMin\":55},\"release\":true}"), 500);
			check(first.startsWith("{\"ok\":false") && first.contains("was not written") && (AiTextbook.version() == (v + 1)), "review 29.12 (3): the file is not written - the answer says so (the release lives in memory)");
			final String again = AiTextbook.post(AiData.parseJson("{\"release\":true}"), 501);
			check(again.startsWith("{\"ok\":false") && again.contains("was not written") && (AiTextbook.version() == (v + 1)), "review 29.12 (3): the second press with nothing new - still \"not written\", not \"released\"");
			Files.delete(block);
			Files.createDirectories(block);
			final String third = AiTextbook.post(AiData.parseJson("{\"release\":true}"), 502);
			check(third.startsWith("{\"ok\":true") && Files.exists(file) && (AiTextbook.version() == (v + 1)), "review 29.12 (3): the disk is back - the same press writes the file, no new version");
			AiTextbook.use(file);
			check((AiTextbook.version() == (v + 1)) && (AiTextbook.live().of("gapMin") == 55), "review 29.12 (3): and the release is there after a restart");
			Files.deleteIfExists(file);
			Files.deleteIfExists(block);
		}
		catch (java.io.IOException e)
		{
			check(false, "review 29.12 (3): the unwritten textbook - " + e);
		}
	}

	private static String read(Path root, String file) throws Exception
	{
		return new String(Files.readAllBytes(root.resolve(file)), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The places of the source that must ask the textbook. */
	private static void wiring(Path root) throws Exception
	{
		for (String logic : new String[]
		{
			"AiTextbook.java",
			"AiSignsTactic.java"
		})
		{
			check(!read(root, "src/aibots/" + logic).contains("import org.l2jmobius"), logic + " is a logic file: no import of the core");
		}
		check(read(root, "src/aibots/AiTextbook.java").contains("Path.of(\"data\", \"aibots\", \"textbook.json\")"), "the textbook is in data\\aibots\\textbook.json");
		final String tactic = read(root, "src/aibots/AiDungeonLabTactic.java");
		check(tactic.contains("return corridor(rules(), members);") && tactic.contains("return packSize(rules(), members);") && tactic.contains("return LIVE.get() ? AiTextbook.live() : AiTextbook.lab();"), "the lab's rules read the draft of the textbook, the same rules for the world's bots - the released copy");
		check(read(root, "src/aibots/AiSignsTactic.java").contains("return AiTextbook.live();") && !read(root, "src/aibots/AiSignsTactic.java").contains("AiTextbook.lab()"), "the live rules read only the released copy");
		final String pull = read(root, "src/aibots/AiPull.java");
		check(pull.contains("AiSignsTactic.tooStrong(level, m.getLevel(), near, kind == AiSignsTactic.Solo.STRONG)") && pull.contains("AiSignsTactic.rests((int) me.getCurrentHpPercent(), healerMp, fighters, near)") && pull.contains("return AiSignsTactic.crowded(look[0], look[1]);") && pull.contains("alone && pole(me) ? FREE : joiners(me, m, reach(me)),"), "AiPull.crewCrowded: the pack, the level and the rest of the textbook; the crowd is who would come with the monster (owner 29.12)");
		check(pull.contains("o.isInMyClan(m)") && pull.contains("o.isAggressive() && (segment(o.getX(), o.getY(), me.getX(), me.getY(), sx, sy) <= o.getAggroRange())"), "owner 29.12: who would come - the monster's clan in its help range and the aggressive ones on the way");
		// The review of 29.12 (second look) and the owner's answer: a member's own time, staying longer.
		check((AiSignsTactic.stay(true, 0.5, 0.5) == AiSignsTactic.Stay.FREE) && (AiSignsTactic.stay(true, 0.2, 0.1) == AiSignsTactic.Stay.FREE) && (AiSignsTactic.stay(true, 0.8, 0.9) == AiSignsTactic.Stay.PAY), "owner 29.12: for a friend or a clan mate it stays for free - unless it is greedy");
		check((AiSignsTactic.stay(false, 0.5, 0.9) == AiSignsTactic.Stay.PAY) && (AiSignsTactic.stay(false, 0.2, 0.3) == AiSignsTactic.Stay.PAY) && (AiSignsTactic.stay(false, 0.2, 0.7) == AiSignsTactic.Stay.FREE), "owner 29.12: for a stranger it asks for pay - unless it is generous and likes company");
		check((AiSignsTactic.stayPrice(60, 30, 0.5) == (60L * AiSignsTactic.STAY_ADENA * 30)) && (AiSignsTactic.stayPrice(60, 30, 1.0) > AiSignsTactic.stayPrice(60, 30, 0.0)) && (AiSignsTactic.stayPrice(40, 10, 0.5) < AiSignsTactic.stayPrice(60, 30, 0.5)) && (AiSignsTactic.stayPrice(0, 0, 0.5) > 0), "the pay for staying: by the level, the minutes and the greed; never nothing");
		check(AiSignsTactic.paysStay(3000, 1000) && !AiSignsTactic.paysStay(2999, 1000), "the leader pays only when it keeps " + AiSignsTactic.STAY_PURSE + " times the pay");
		final String signsWalk = read(root, "src/aibots/AiSignsWalk.java");
		final String signsDungeon = read(root, "src/aibots/AiSignsDungeon.java");
		final String signsParty = read(root, "src/aibots/AiSignsParty.java");
		check(signsWalk.contains("else if (!me.getParty().isLeader(me) && !((System.currentTimeMillis() > bot.getHunt().dungeonUntil()) && stays(bot, me, System.currentTimeMillis())))") && signsWalk.contains("AiSignsDungeon.outingTick(bot, me);") && signsWalk.contains("AiSocial.giveAdena(payer, me,") && signsWalk.contains("bot.getHunt().dungeonStay(more);"), "review 29.12 (2): a party member looks at its own time; it stays for free, for pay through a real trade, or leaves");
		// The review of 29.12 (third look), by the text only (the game is needed for the behaviour): a live player is asked too, the pay is waited for 2 minutes and buys 20, the one that leaves says so and leaves the party.
		check(signsWalk.contains("final Player human = AiGroup.humanIn(me.getParty());") && signsWalk.contains("paid = me.getAdena() >= (asked[2] + asked[1]);") && (AiSignsWalk.STAY_PAY_MS == 120_000) && (AiSignsWalk.STAY_MORE_MS == 20 * 60_000L), "review 29.12 (3): a bot asks a live player for pay to stay - 2 minutes to pay, 20 minutes more");
		check(signsWalk.contains("!AiSignsTactic.paysStay(payer.getAdena(), asked[1])") && signsWalk.contains("human != null ? 0 : payer.getObjectId()"), "review 29.12 (3): the purse is looked at again at the payment; the request remembers whom it asked");
		check(signsWalk.contains("parts(bot, me);") && signsWalk.contains("bot.leaveParty();") && read(root, "src/aibots/AiSignsDungeon.java").contains("!bot.isEscaping() && !AiSignsWalk.asks(bot))"), "review 29.12 (3): the one whose outing is over leaves the party; the outing does not end by time while the pay is waited for");
		check(signsWalk.contains("bot.getQuest().professionFocus()") && signsWalk.contains("other.getQuest().professionFocus()"), "review 29.12 (3): a bot on its profession quest joins nobody inside, and nobody joins it");
		check(signsParty.contains("AiSignsDungeon.rested(b, now) && AiSignsTactic.goes(m.getName(), now)") && signsDungeon.contains("!AiSignsTactic.hasLeft(bot.getName(), System.currentTimeMillis()) ? \"the day's minutes are spent\" : AiAct.choose(bot, label)"), "review 29.12 (2): the day's minutes of every member are asked before the order, and of everyone at the way in");
		{
			final long day = 1_800_000_000_000L;
			final String who = "QuotaHarnessBot";
			final boolean fresh = AiSignsTactic.hasLeft(who, day);
			AiSignsTactic.ended(who, "time", 600, false, day);
			check(fresh && !AiSignsTactic.hasLeft(who, day + 60_000) && !AiSignsTactic.goes(who, day + (3 * 3_600_000L)), "a bot whose day's minutes are spent has none left - no entry alone or in a party that day");
		}
		check(read(root, "src/aibots/AiHunt.java").contains("_manualByPlayer = false; // The review of 29.12 (second look)"), "review 29.12 (2): the end of an outing clears the walk's mark of a zone set by hand");
		check((AiSignsTactic.lightest(new int[] {3, 1, 2}, 1) == 1) && (AiSignsTactic.lightest(new int[] {3, 0, 2}, 1) == -1) && (AiSignsTactic.lightest(new int[] {2, 2}, 1) == 0) && (AiSignsTactic.lightest(new int[0], 1) == -1), "owner 29.12: no monster that comes alone - the one with the fewest, the nearest of equals; one that fits - the rule chooses");
		check(AiSignsTactic.poleCrowd("DESTROYER", true, 2, 2, 2, 8) && AiSignsTactic.poleCrowd("POLEARM", true, 2, 2, 2, 12) && AiSignsTactic.poleCrowd("DWARF_HEAVY", true, 1, 1, 1, 8) && !AiSignsTactic.poleCrowd("DESTROYER", false, 2, 2, 2, 8) && !AiSignsTactic.poleCrowd("DESTROYER", true, 1, 2, 2, 8) && !AiSignsTactic.poleCrowd("DESTROYER", true, 2, 1, 2, 8) && !AiSignsTactic.poleCrowd("DESTROYER", true, 2, 2, 2, 7) && !AiSignsTactic.poleCrowd("TANK", true, 2, 2, 2, 8) && !AiSignsTactic.poleCrowd(null, true, 2, 2, 2, 8), "owner 29.12: the crowd is for a destroyer, a warlord, a dwarf - with a polearm, dressed by the grade, buffed");
		check(pull.contains("AiSignsCrew.careful(alone || bot.getGroup().leadsHunt() || AiSignsWalk.walks(me), bot.getHunt().dungeonUntil() > 0) || AiBot.onMe(m, me) || (AiBot.victimOf(m) != null)"), "only under the ground, for the one who chooses (review 29.12 (3): a member of a group of the live walk too); a monster on somebody is fought anyway");
		check(read(root, "src/aibots/AiHunt.java").contains("if ((_dungeonUntil > 0) && (leadsParty || !player.isInParty()))\n\t\t{\n\t\t\tAiPull.lightest(_bot, player, found); // Owner 29.12: no monster that comes alone - the lightest one is let through the rule.\n\t\t\tfound.removeIf(m -> AiPull.crewCrowded(_bot, player, m));"), "AiHunt.findTarget asks the rule for a bot alone too; the lightest one first");
		final String dungeon = read(root, "src/aibots/AiSignsDungeon.java");
		check(dungeon.contains("!(AiSignsTactic.goes(bot.getName(), now) && (Rnd.get(2) == 0))") && dungeon.contains("o.nextOuting = now + AiSignsTactic.LOOK_MS;") && !dungeon.contains("(Rnd.get(3) != 0) && !AiSignsCrew.joins"), "an outing is picked by the day's minutes of the bot, not by the roll of three");
		check(dungeon.contains("AiSignsTactic.outingMs(bot.getName(), System.currentTimeMillis(), Rnd.get(0, 1000))") && dungeon.contains("st.restUntil = now + AiSignsTactic.gapMs();") && !dungeon.contains("OUTING_GAP_MS"), "the length of an outing and the pause after it are the textbook's");
		check(dungeon.contains("AiSignsTactic.ended(bot.getName(), end.key, (int) minutes, alone, now);") && (dungeon.indexOf("final boolean alone = (me == null) || !me.isInParty();") > 0) && (dungeon.indexOf("final boolean alone = (me == null) || !me.isInParty();") < dungeon.indexOf("bot.getHunt().leaveDungeon();")), "the end of an outing counts the minutes and notes a quick death alone - asked before the party made inside is left (the review of 29.12)");
		check(dungeon.contains("if (!AiSignsTactic.goes(bot.getName(), now) || ((!o.buffsDue || me.isInParty())"), "the review of 29.12: a bot whose day's minutes are spent joins no open crew either");
		check(dungeon.split("\n").length < 849, "AiSignsDungeon.java stays under its size guard (" + dungeon.split("\n").length + " lines)");
		final String coach = read(root, "src/aibots/AiCoach.java");
		check(coach.contains("geared && AiSignsTactic.solo(kind, grade, armor, need, help,") && coach.contains("AiSignsTactic.help(bot.getName(), now)") && coach.contains("AiSocial.armorGrade(me)"), "AiCoach.dungeonReady: alone only by the textbook's rule on top of the gear");
		final String review = read(root, "src/aibots/AiRaidReview.java");
		check(review.contains("return e == null ? start(bossId) : e.plan;") && review.contains("fresh.plan = start(r.bossId);") && review.contains("learned(r.bossId, was,"), "a raid starts from the textbook's plan; a win goes to its draft");
		check(read(root, "src/aibots/AiMap.java").contains("case \"/api/textbook\" -> post ? AiTextbook.post(body, System.currentTimeMillis()) : AiTextbook.json();"), "the page's path");
		check(read(root, "src/aibots/AiBuffs.java").contains("return (_deal != null) || (_npcVisit != null);"), "the outing waits for the visit to the NPC buffer");
		final String drive = read(root, "src/aibots/AiDungeonLabDrive.java");
		final String walk = read(root, "src/aibots/AiSignsWalk.java");
		// The review of 29.12.
		check((drive.indexOf("if ((w.camp == null) && (g.liveRooms != null) && nearerRoom(g, w, bots, now))") > drive.indexOf("AiDungeonLabState.setFound(campKey(g, to), w.camp);")) && !drive.contains("if ((g.liveRooms != null) && nearerRoom(g, w, bots, now))"), "review 29.12: the pull point of the room the group goes to is looked for before another room on the way - no turning between two rooms");
		final int leftAt = walk.indexOf("static void left(AiBot bot)");
		check((leftAt > 0) && (walk.indexOf("AiDungeonLabDrive.liveCloses(id);", leftAt) > leftAt) && (walk.indexOf("AiDungeonLabDrive.liveCloses(id);", leftAt) < walk.indexOf("if ((me == null) || !me.isInParty())", leftAt)) && walk.contains("((System.currentTimeMillis() - t[1]) > GONE_MS)"), "review 29.12: the walk ends with the outing of its bot; an old walk is not gone on with");
		check(drive.contains("if ((to != null) && !pullsFromAfar(pp))") && drive.contains("\"to the pull point, the pet goes for the room \""), "review 29.12: a summoner gets no order to walk into the room; it walks to the pull point while the pet goes");
		// Owner 29.12: carefully, and never by the weapon of a caster.
		check(drive.contains("if (hit(bot, me, far, spell))") && drive.contains("if (hit(bot, me, more, moreSpell))") && drive.contains("return me.useMagic(spell, false, false);") && drive.contains("with and does not pull by hand - holds the pull point\"") && (drive.split("bot\\.attack\\(", -1).length == 2), "owner 29.12: a mage, a support, a summoner takes a monster by a spell; without one it does not pull; the only hit by hand is the fighter's");
		check(drive.contains("final int with = AiPull.joiners(from, m, s != null ? Math.max(0, s.getCastRange() - 60) : from == me ? AiPull.reach(me) : 0);") && drive.contains("((on + 1 + AiPull.joiners(me, m, s != null ? span : AiPull.reach(me))) > packOf(g))") && drive.contains("w.pick = best.getObjectId();"), "owner 29.12: the puller takes the monster the fewest would come with and keeps to it; one more only when it fits the pull");
		check(drive.contains("w.pole = (g.liveRooms != null) && (bots.size() == 1) && AiPull.pole(bots.get(0).getPlayer());") && drive.contains("w.corridor = AiDungeonLabTactic.corridor(bots.size()) && !w.pole;"), "owner 29.12: a bot of the world alone with a polearm, dressed and buffed, takes the room; in the lab the way is the page's number");
		check(drive.contains("if (w.pole && (g.liveRooms != null) && pole(bot, me, live, g, w, roomOf(g, g.roomAt)))") && drive.contains("w.corner = corner(me);") && drive.contains("\"runs into the corner with \"") && drive.contains("geo.getValidLocation("), "owner 29.12: it gathers the room, runs into a corner the geodata shows and fights from there");
		// The review of 29.12, second look.
		check(drive.contains("return victim != null ? ours(me, victim) : (g.liveRooms == null) || !AiPull.tooStrong(me, m);") && drive.contains("if (!takeable(g, room, me, m) || (AiBot.victimOf(m) != null) || w.skip.contains(m.getObjectId()))") && drive.contains("if (!takeable(g, to, me, m) || (AiBot.victimOf(m) != null) || (me.calculateDistance2D(m) >= best))"), "review 29.12 (2): the puller never takes somebody else's monster, nor one outside the room; a monster too strong by the textbook is not taken by the walk either");
		check(drive.contains("!AiTactics.fitsRace(s, m)") && drive.contains("!s.checkCondition(me, m, false)") && drive.contains("w.skip.add(far.getObjectId());"), "review 29.12 (2): the spell is one for this very monster (its race, the skill's conditions); a cast refused three times - another monster");
		check(drive.contains("final Monster take = choose(bot, g, w, petRoom, me, pet, false);"), "review 29.12 (2): the pet's monster is chosen with the same care, by the pet's way");
		check(drive.contains("if (!now0.isEmpty() && !crew(now0).equals(w.members))") && drive.contains("final boolean changed = auto && (puller != null) && \"REST\".equals(g.phase) && !crew(bots).equals(w.pulls);"), "review 29.12 (2): the way of the walk and the puller follow the group as it is now - between rooms and at the rest");
		check(drive.contains("|| taken(g, r, p)) // The review of 29.12 (second look)") && drive.contains("final boolean none = (room != null) && (g.liveRooms != null) && live(pp, room, leashOf(g, room) + 200) && !anyTakeable(g, room, pp);"), "review 29.12 (2): a room strangers stand in is not taken on the way; a room with nothing to take is left");
		// The review of 29.12: the state files of the walk are written off the bot's thread.
		check(read(root, "src/aibots/AiDungeonLabState.java").contains("AiLateWrite.later(roomsFile, AiDungeonLabState::roomsJson);") && read(root, "src/aibots/AiCrewMemory.java").contains("AiLateWrite.later(_file, AiCrewMemory::text);") && read(root, "src/aibots/AiDungeonLab.java").contains("AiLateWrite.start();") && !read(root, "src/aibots/AiLateWrite.java").contains("import org.l2jmobius"), "review 29.12: the rooms file and the crews' memory go through the deferred write, started with the server");
		try
		{
			final java.nio.file.Path late = java.nio.file.Path.of("late_write.txt");
			java.nio.file.Files.deleteIfExists(late);
			// The review of 29.12 (third look): a disk that refuses - one warning a file in ten minutes, not one every round.
			final java.nio.file.Path deaf = java.nio.file.Path.of("no-such-disk-file");
			check(AiLateWrite.warn(deaf, "x") && !AiLateWrite.warn(deaf, "x") && !AiLateWrite.warn(deaf, "y") && AiLateWrite.warn(java.nio.file.Path.of("another-file"), "x") && (AiLateWrite.SAY_MS == 600_000), "review 29.12 (3): the warning about a file that is not written - once in ten minutes a file");
			AiLateWrite.later(late, () -> "one");
			final boolean atOnce = java.nio.file.Files.exists(late) && "one".equals(java.nio.file.Files.readString(late));
			AiLateWrite.start();
			final String[] text =
			{
				"two"
			};
			AiLateWrite.later(late, () -> text[0]);
			AiLateWrite.later(late, () -> text[0]);
			final boolean waits = "one".equals(java.nio.file.Files.readString(late)) && (AiLateWrite.waiting() == 1);
			text[0] = "three";
			AiLateWrite.flush();
			check(atOnce && waits && "three".equals(java.nio.file.Files.readString(late)) && (AiLateWrite.waiting() == 0), "the deferred write: at once before the start (a harness); after it the file waits for the writer and gets the newest text once");
			// The review of 29.12 (second look): two rounds at once - the first one took the old text and is held; the second must wait for it.
			final java.util.concurrent.CountDownLatch took = new java.util.concurrent.CountDownLatch(1);
			final java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
			AiLateWrite.later(late, () ->
			{
				took.countDown();
				try
				{
					go.await();
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
				}
				return "old";
			});
			final Thread one = new Thread(AiLateWrite::flush);
			one.start();
			took.await();
			AiLateWrite.later(late, () -> "new");
			final Thread two = new Thread(AiLateWrite::flush);
			two.start();
			Thread.sleep(300);
			final boolean held = two.isAlive();
			go.countDown();
			one.join();
			two.join();
			check(held && "new".equals(java.nio.file.Files.readString(late)) && (AiLateWrite.waiting() == 0), "review 29.12 (2): two rounds of writing never cross - the second waits, the newest text is what stays on the disk");
			// A write that failed stays in the queue and is done by the next round without a new request.
			final java.nio.file.Path wall = java.nio.file.Path.of("late_wall");
			java.nio.file.Files.deleteIfExists(wall);
			java.nio.file.Files.writeString(wall, "a file where a folder is asked for");
			final java.nio.file.Path under = wall.resolve("late_write.txt");
			AiLateWrite.later(under, () -> "kept");
			AiLateWrite.flush();
			final boolean stays = AiLateWrite.waiting() == 1;
			java.nio.file.Files.delete(wall);
			AiLateWrite.flush();
			check(stays && "kept".equals(java.nio.file.Files.readString(under)) && (AiLateWrite.waiting() == 0), "review 29.12 (2): a write that failed is tried again by the next round");
		}
		catch (java.io.IOException | InterruptedException e)
		{
			check(false, "the deferred write: " + e);
		}
		check(walk.contains("AiDungeonLabDrive.liveGroup(g, now);") && walk.contains("AiDungeonLabDrive.liveBot(bot, me, g);") && walk.contains("final boolean was = AiDungeonLabTactic.live(true);") && walk.contains("AiDungeonLabTactic.live(was);") && !walk.contains("AiDungeonLabTactic.live(false);"), "the walk of the world's bots is the lab's own driver, by the released rules");
		// The review of 29.12 (third look), by the text only - the behaviour needs the game (the list for the game is in the PR's file).
		check(drive.contains("&& ((g.liveRooms == null) || takeable(g, r, bots.get(0).getPlayer(), m)))") && drive.contains("final boolean late = auto && (g.liveRooms != null) && (walk.roomSince > 0) && ((now - walk.roomSince) >= ROOM_MAX_MS) && idle(bots);") && (AiDungeonLabDrive.ROOM_MAX_MS == 15 * 60_000L), "review 29.12 (3), text only: a live group that clears a room counts what it may take, and leaves the room after 15 min");
		check(drive.contains("enter(g, w, next, levels[next], now, bots.get(0).getPlayer());"), "review 29.12 (3), text only: the next room of a clearing group - through enter, the way is looked at again");
		check(drive.contains("if (hp < AiDungeonLabTactic.pullerHp())") && drive.contains("else if (!w.cornering && ((next == null) || !reach || (on >= POLE_PACK)"), "review 29.12 (3), text only: the polearm rests before a new gathering and fights when the next monster is out of reach");
		check(drive.contains("(!skip.contains(m.getObjectId()) && (pullSpell(puller, m, true) != null))") && drive.contains("final boolean ready = !spells || (pullSpell(me, m, false) != null);") && drive.contains("if ((kept != null) && (keptReady || !bestReady))"), "review 29.12 (3), text only: a monster the spell was refused on is no \"something to take\"; the one a spell is ready for goes first");
		check(drive.contains("w.members = crew(bots);") && drive.contains("w.pulls = crew(bots);"), "review 29.12 (3), text only: the group is compared by the names, not by the count");
		final String moveSrc = read(root, "src/aibots/AiMove.java");
		check(moveSrc.contains("(walker.calculateDistance3D(npc) <= OWN_LOOK) && !walkStraight(GeoEngine.getInstance(), walker.getX(), walker.getY(), walker.getZ(), own[0], own[1], own[2], walker.getInstanceId())") && moveSrc.contains("if ((_npcId > 0) && !_ownGoal && !AiGoalRoads.has(_gx, _gy, _gz))") && moveSrc.contains("result = go(npc.getX(), npc.getY(), npc.getZ(), arrive, why, npc);"), "review 29.12 (3), text only: the own place by an NPC is looked at from the bot; refused - to the NPC as before, and no ban for every bot");
		check(read(root, "src/aibots/AiErrand.java").contains("price <= 0 ? Integer.MAX_VALUE : me.getAdena() / price") && read(root, "src/aibots/AiTrip.java").contains("price <= 0 ? Integer.MAX_VALUE : spendable(me) / price") && read(root, "src/aibots/AiTrip.java").contains("unit <= 0 ? want : Math.min(want, spendable(me) / unit)"), "review 29.12 (3), text only: nothing is divided by a price of 0 - the free item is taken whole");
		check(read(root, "src/aibots/AiSocial.java").contains("AiGmShop.sellPrice(item.getId(), item.getTemplate().getReferencePrice() / 2)") && read(root, "setup/09_build_bots.ps1").contains("AIBOTS-HOOK H23a") && read(root, "setup/09_build_bots.ps1").contains("AIBOTS-HOOK H23b"), "owner 29.12: the sale to an NPC goes through AiGmShop.sellPrice - the bot's own, and the player's by the hooks H23a / H23b");
		final String buf = read(root, "src/aibots/AiBufferBody.java");
		check(buf.contains("if (_hours == null)\n\t\t{\n\t\t\tfirst(AiLife.buffs2Hours());") && buf.contains("if (open && (NpcData.getInstance().getTemplate(NPC_ID) == null))"), "review 29.12 (3), text only: the skills are loaded again at the first reading (before a bot enters); no NPC template - not \"put\", asked again");
		final boolean outer = AiDungeonLabTactic.live(true);
		final boolean inner = AiDungeonLabTactic.live(true);
		AiDungeonLabTactic.live(inner);
		final boolean kept = AiDungeonLabTactic.live(outer);
		check(!outer && inner && kept && !AiDungeonLabTactic.live(false), "review 29.12 (3): a nested \"live\" gives back what was - the outer one is not switched off");
		check(walk.contains("!AiBotManager.getInstance().isBot(lead)") && walk.contains("bot.getHunt().dungeonCleared();"), "a party led by a player is not led by the walk; no room left - the outing ends empty");
		check(dungeon.contains("AiSignsWalk.hunt(bot, me);") && read(root, "src/aibots/AiBot.java").contains("!p.getParty().isLeader(p) && (_hunt.dungeonUntil() > 0) && AiSignsWalk.tick(this, p)"), "the outing's hunt goes by the walk: the leader and a bot alone from AiSignsDungeon.tick, a member from AiBot.tick");
		check(drive.contains("if (g.liveRooms == null)\n\t\t{\n\t\t\tAiSocial.setLeader(pp.getParty(), pp);") && drive.contains("if (g.liveRooms == null)\n\t\t{\n\t\t\tAiDungeonLab.stop(g.id);"), "a group of the world: the party's leader is not changed, the lab's stop is not called");
		check(drive.contains("return freeOnly || (bestFree >= 0) ? bestFree : best;") && drive.contains("w.done.contains(r.id())") && drive.contains("!mine(g, other)"), "the next room of a group of the world: free of strangers first, a taken one only when none is free");
		check((drive.split("AiDungeonLabState\\.progress\\(g\\.id").length == 2) && !drive.contains("AiDungeonLabLog.add(\"SYS\", \"group \" + g.id, \"") && !drive.contains("AiDungeonLabTactic.nextFit(levels, g.roomAt + 1, level(bots), bots.size())"), "the driver writes a group's progress and lines through its own doors (the lab's record or the group of the world)");
		final String rival = read(root, "src/aibots/AiRival.java");
		check(rival.contains("if (AiSignsWalk.givesWay(_bot, me, killer.getName()) || outnumbered(me, killer))") && rival.contains("((now - _lastDispute) < DISPUTE_GAP_MS) || AiSignsWalk.givesWay(_bot, me, holder.getName()))"), "a dispute for the place inside a dungeon: a free room first (the warning and the strike at an upstart)");
		check(read(root, "src/aibots/AiHunt.java").contains("_labRoom = false; // ADR-1005") && read(root, "src/aibots/AiHunt.java").contains("_labStay = false;\n\t\t_dungeonUntil = 0;"), "the end of the outing drops the room of the walk");
		final String buffer = read(root, "src/aibots/AiBufferBody.java");
		check(buffer.contains("AiBufferStock.takesSet(offer(p, stock).size(), p.getEffectList().getBuffCount() + p.getEffectList().getDanceCount(), set.size(), setPrice, purse)") && (buffer.indexOf("AiBufferStock.takesSet(") < buffer.indexOf("taken += cast(npc, p, stock, List.of(s));")), "a bot at the NPC buffer: the whole set first when most is missing, then one by one");
		check(buffer.contains("AiShopNews.tell(\"NPC buffer\", before, botIds(stock)") && (read(root, "src/aibots/AiGmStockBody.java").split("news\\(before\\);").length == 3) && read(root, "src/aibots/AiTraders.java").contains("AiShopNews.tell(\"Luxury shop\", before, offerIds(), null);"), "every save of the buffer, the GM shop, the Luxury shop tells what appeared and what is gone");
		check(!read(root, "src/aibots/AiShopNews.java").contains("import org.l2jmobius"), "AiShopNews.java is a logic file: no import of the core");
		check(read(root, "src/aibots/web/dlab.html").contains("href=\"textbook.html\"") && read(root, "src/aibots/web/rlab.html").contains("href=\"textbook.html\""), "both lab pages lead to the textbook");
	}
}
