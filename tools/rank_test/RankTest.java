package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.item.type.EtcItemType;

/**
 * The page "Rating" (ADR-0105) without the game: the race and the role of every class of the core, the JSON of the page, the clans, the
 * daily history file (sums, a line cut by a crash, a second record of the same day). No database, no knowledge base.
 */
public class RankTest
{
	private static final PlayerClass[] CLASSES = PlayerClass.values();
	private static int _count;
	private static int _failed;

	private static void check(boolean ok, String name)
	{
		_count++;
		if (!ok)
		{
			_failed++;
		}
		System.out.println((ok ? "  ok   " : "  FAIL ") + name);
	}

	private static AiMapRank.Row row(String name, int level, PlayerClass prof, String clan, int pvp, int pk, long adena, boolean human)
	{
		return new AiMapRank.Row(name, level, prof, clan, clan.isEmpty() ? "" : "member", pvp, pk, adena, human);
	}

	private static Object get(Object from, String... path)
	{
		Object at = from;
		for (String key : path)
		{
			at = ((Map<?, ?>) at).get(key);
		}
		return at;
	}

	private static long number(Object list, int index)
	{
		return ((Number) ((List<?>) list).get(index)).longValue();
	}

	private static void roles()
	{
		final Set<String> roles = new TreeSet<>();
		for (PlayerClass c : CLASSES)
		{
			final String role = AiMapRank.role(c);
			roles.add(role);
			check(!AiMapRank.race(c).isEmpty(), c + " has a race");
			check((c.level() == 0) == role.equals("none"), c + ": no role only without a profession (" + role + ")");
			check((c.level() < 3) || role.equals(AiMapRank.role(c.getParent())), c + ": the 3rd profession does what the 2nd does");
			check((!role.equals("spoiler") && !role.equals("crafter")) || AiMapRank.race(c).equals("DWARF"), c + ": only dwarves spoil and craft");
		}
		check(roles.size() == 12, "12 roles: " + roles);
		check(AiMapRank.role(null).equals("none") && AiMapRank.race(null).isEmpty(), "an unknown class");
	}

	private static List<AiMapRank.Row> people()
	{
		final List<AiMapRank.Row> rows = new ArrayList<>();
		for (int i = 0; i < 900; i++)
		{
			rows.add(row("B" + i, 1 + (i % 80), CLASSES[i % CLASSES.length], (i % 2) == 0 ? "" : "Cl", (i % 5) == 0 ? i : 0, i == 7 ? 3 : 0, i * 10_000_000_000L, (i % 300) == 0));
		}
		return rows;
	}

	private static void page(List<AiMapRank.Row> people)
	{
		final Object json = AiData.parseJson(AiMapRank.toJson(5, people, List.of()));
		check(((List<?>) get(json, "people")).size() == 900, "the page gets all the characters");
		final Map<?, ?> one = (Map<?, ?>) ((List<?>) get(json, "people")).get(3);
		check(one.get("race").equals("HUMAN") && one.containsKey("role") && one.get("cls").equals(CLASSES[3].name()), "race, role, class of a character");
		check(AiData.parseJson(AiMapRank.toJson(5, List.of(), List.of())) instanceof Map, "nobody at all is still a JSON");
		check(AiMapRank.topClans(List.of(new AiMapRank.ClanRow("A", 0, "x", 10, 0, 5, 0, 0), new AiMapRank.ClanRow("B", 0, "x", 10, 0, 9_000_000_000L, 0, 0), new AiMapRank.ClanRow("C", 1, "x", 9, 0, 1, 0, 0))).stream().map(AiMapRank.ClanRow::name).toList().equals(List.of("C", "B", "A")), "clans: level first, adena last");
		final Map<String, long[]> kills = AiMapRank.kills(List.of(row("a", 1, CLASSES[0], "X", 3, 1, 0, false), row("b", 1, CLASSES[0], "X", 4, 2, 0, true), row("c", 1, CLASSES[0], "", 9, 9, 0, false)));
		check((kills.size() == 1) && (kills.get("X")[0] == 7) && (kills.get("X")[1] == 3), "PvP and PK of a clan - the sum of its members");
		check(AiMapRank.unfinished(false, 1, 0), "a bot of level 1 without adena, offline - a creation cut short");
		check(!AiMapRank.unfinished(true, 1, 0) && !AiMapRank.unfinished(false, 1, 5) && !AiMapRank.unfinished(false, 2, 0), "a live player, a bot with adena, a bot of level 2 stay");
	}

	private static void posts(List<AiMapRank.Row> people)
	{
		check(AiMapRank.post(true, true, true, 0).equals("leader"), "the leader is the leader whatever else");
		check(AiMapRank.post(false, true, true, 0).equals("officer") && AiMapRank.post(false, true, false, 100).equals("officer"), "an officer, also of a guard");
		check(AiMapRank.post(false, false, true, 0).equals("captain"), "the head of a guard");
		check(AiMapRank.post(false, false, false, 0).equals("member") && AiMapRank.post(false, false, false, 1001).equals("member"), "a member of the main clan and of the knights");
		check(AiMapRank.post(false, true, false, -1).equals("academy"), "an academy pupil is never an officer");
		final List<?> rows = (List<?>) get(AiData.parseJson(AiMapRank.toJson(5, people, List.of())), "people");
		check(((Map<?, ?>) rows.get(0)).get("post").equals("") && ((Map<?, ?>) rows.get(1)).get("post").equals("member"), "the page gets the place in the clan");
	}

	private static AiMapRank.Thing thing(int id, int enchant, long count, int mana, boolean worn)
	{
		return new AiMapRank.Thing(id, enchant, count, mana, worn);
	}

	private static void things()
	{
		final List<AiMapRank.Thing> lines = AiMapRank.merged(List.of(thing(1, 0, 1, -1, false), thing(2, 0, 3_000_000_000L, -1, false), thing(1, 0, 1, -1, false), thing(1, 3, 1, -1, false), thing(1, 0, 1, -1, true), thing(1, 0, 1, 40, false), thing(2, 0, 5, -60, false)));
		check(lines.equals(List.of(thing(1, 0, 2, -1, false), thing(2, 0, 3_000_000_005L, -1, false), thing(1, 3, 1, -1, false), thing(1, 0, 1, -1, true), thing(1, 0, 1, 40, false))), "the same things - one line; enchanted, worn and Shadow ones - apart: " + lines);
		check(AiMapRank.merged(List.of()).isEmpty(), "an empty bag");
		check(AiMapRank.icon("icon.Weapon_Saber_i00").equals("weapon_saber_i00") && AiMapRank.icon("x").equals("x") && AiMapRank.icon(null).isEmpty(), "the file of an icon");
		check(AiMapRank.kind(EtcItemType.NONE, "SOULSHOT").equals("supply") && AiMapRank.kind(EtcItemType.NONE, "SUMMON_SPIRITSHOT").equals("supply") && AiMapRank.kind(EtcItemType.ARROW, "EQUIP").equals("supply") && AiMapRank.kind(EtcItemType.POTION, "SKILL_REDUCE").equals("supply"), "shots, arrows, potions - supplies");
		check(AiMapRank.kind(EtcItemType.MATERIAL, "NONE").equals("res") && AiMapRank.kind(EtcItemType.RECIPE, "RECIPE").equals("recipe") && AiMapRank.kind(EtcItemType.COUPON, "null").equals("other"), "materials, recipes, the rest");
	}

	private static void history(List<AiMapRank.Row> people) throws Exception
	{
		final Path file = Path.of("history", "rank_history.jsonl");
		final LocalDate day = LocalDate.of(2026, 12, 24);
		check(!AiMapRank.recorded(file, day) && AiMapRank.days(file).isEmpty(), "no file - no days");
		AiMapRank.record(file, day, List.of());
		check(!Files.exists(file), "nobody - no record");
		AiMapRank.record(file, day, people);
		check(AiMapRank.recorded(file, day) && !AiMapRank.recorded(file, day.plusDays(1)), "the day is recorded, the next one is not");
		final Object first = AiData.parseJson(AiMapRank.days(file).get(0));
		for (String group : new String[]
		{
			"all",
			"bots",
			"live"
		})
		{
			for (String by : new String[]
			{
				"race",
				"role"
			})
			{
				for (int i = 0; i < 5; i++)
				{
					long sum = 0;
					for (Object values : ((Map<?, ?>) get(first, group, by)).values())
					{
						sum += number(values, i);
					}
					check(sum == number(get(first, group, "sum"), i), "history: " + group + " by " + by + " gives the whole, number " + i);
				}
			}
		}
		for (int i = 0; i < 5; i++)
		{
			check(number(get(first, "all", "sum"), i) == (number(get(first, "bots", "sum"), i) + number(get(first, "live", "sum"), i)), "history: bots and live ones are all, number " + i);
		}
		check((number(get(first, "all", "sum"), 0) == 900) && (number(get(first, "live", "sum"), 0) == 3), "history: how many");
		check(number(get(first, "all", "sum"), 2) == people.stream().mapToLong(AiMapRank.Row::adena).sum(), "history: adena over int");
		Files.writeString(file, "\n{\"day\":\"2026-12-25\",\"all\":{\"su", StandardOpenOption.APPEND);
		check(!AiMapRank.recorded(file, day.plusDays(1)), "a line cut by a crash is not a day");
		AiMapRank.record(file, day.plusDays(1), people.subList(1, 3));
		check(AiMapRank.days(file).size() == 2, "the record after a cut line is whole");
		check(number(get(AiData.parseJson(AiMapRank.days(file).get(1)), "live", "sum"), 0) == 0, "a day without live players");
	}

	public static void main(String[] args) throws Exception
	{
		roles();
		final List<AiMapRank.Row> people = people();
		page(people);
		posts(people);
		things();
		history(people);
		System.out.println(_failed == 0 ? "RANK TEST ALL OK (" + _count + ")" : "RANK TEST FAILED (" + _failed + " of " + _count + ")");
		System.exit(_failed == 0 ? 0 : 1);
	}
}
