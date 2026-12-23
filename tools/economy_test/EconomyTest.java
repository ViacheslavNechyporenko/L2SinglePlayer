/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0085 (owner quiz 19.12, package P6 of docs\craft_spec_2026-12-19.md): the harness of the ECONOMY line (AiEconomy) - without the game,
 * on the real kb\*.json: the level bands of the grades, the share of the dressed bots, the items most bots lack, the whole line by the
 * letter, the counters of the gear made, the row of a bot by the rules of the craft goals (the set by the slots of the table's set), the
 * pieces "to grow into", the wiring by the text of the sources.
 * Arguments: the folder of the module sources; a folder with spoiled copies (the text checks read a copy there first).
 * Last line: "checks: N ok, M failed"; exit code 0 = all ok.
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EconomyTest
{
	static final int D = 1;
	static final int C = 2;
	static final int B = 3;
	static int ok;
	static int bad;
	static Path sources;
	static Path spoiled;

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

	static void eq(Object got, Object want, String what)
	{
		final boolean same = String.valueOf(got).equals(String.valueOf(want));
		check(same, what + (same ? "" : "\n       got:  " + got + "\n       want: " + want));
	}

	static String read(String name) throws Exception
	{
		final Path copy = spoiled == null ? null : spoiled.resolve(name + ".java");
		return Files.readString((copy != null) && Files.exists(copy) ? copy : sources.resolve(name + ".java")).replace("\r\n", "\n");
	}

	static int count(String text, String part)
	{
		int n = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
		{
			n++;
		}
		return n;
	}

	static AiEconomy.Row row(int level, int weapon, int armor, int goal, int held)
	{
		return new AiEconomy.Row(level, weapon, armor, goal, held);
	}

	// ---------------------------------------------------------------- 1. the bands

	static void bands()
	{
		System.out.println("1 the level bands of the grades");
		eq(Arrays.toString(AiEconomy.band(0)), "[1, 19]", "No grade is the grade of Lv 1-19");
		eq(Arrays.toString(AiEconomy.band(D)), "[20, 39]", "D is the grade of Lv 20-39");
		eq(Arrays.toString(AiEconomy.band(C)), "[40, 51]", "C is the grade of Lv 40-51");
		eq(Arrays.toString(AiEconomy.band(B)), "[52, 60]", "B is the grade of Lv 52-60");
		eq(Arrays.toString(AiEconomy.band(4)), "[61, 75]", "A is the grade of Lv 61-75");
		eq(Arrays.toString(AiEconomy.band(5)), "[76, 85]", "S is the grade from Lv 76");
		eq(Arrays.toString(AiEconomy.aheadBand(D)), "[10, 19]", "D is planned ahead of the level at Lv 10-19 (ADR-0084)");
		eq(Arrays.toString(AiEconomy.aheadBand(C)), "[30, 39]", "C is planned ahead of the level at Lv 30-39 (ADR-0084)");
		check((AiEconomy.aheadBand(B)[1] < AiEconomy.aheadBand(B)[0]) && (AiEconomy.aheadBand(4)[1] < AiEconomy.aheadBand(4)[0]) && (AiEconomy.aheadBand(5)[1] < AiEconomy.aheadBand(5)[0]), "B, A and S are not planned ahead of the level - no band");
		boolean inside = true;
		for (int grade = 1; grade < AiEconomy.GRADES; grade++)
		{
			final int mark = AiEconomy.DRESSED_FROM[grade];
			inside &= (mark == 0) || ((mark > AiEconomy.band(grade)[0]) && (mark <= AiEconomy.band(grade)[1]));
		}
		check(inside && (AiEconomy.DRESSED_FROM[D] == 25) && (AiEconomy.DRESSED_FROM[C] == 45) && (AiEconomy.DRESSED_FROM[B] == 56), "the marks of requirement T5 lie inside their bands: D by 25, C by 45, B by 56");
		check((AiEconomy.EVERY_TICKS == 40) && (AiEconomy.TOP_NEEDS == 5), "the line every 40 ticks, 5 items of the need");
	}

	// ---------------------------------------------------------------- 2. the dressed share

	static void dressed()
	{
		System.out.println("2 the share of the dressed bots");
		final List<AiEconomy.Row> rows = List.of(row(19, 0, 0, 0, 0), row(20, D, D, 0, 0), row(25, D, 0, 0, 0), row(30, 0, 0, 0, 0), row(39, C, C, 0, 0), row(40, C, D, 0, 0));
		eq(AiEconomy.dressed(rows, D, 20, 39), "4 bots, weapon 75%, set 50%", "Lv 20-39: 4 bots, 3 weapons and 2 sets of D or better");
		eq(AiEconomy.dressed(rows, D, 25, 39), "3 bots, weapon 67%, set 33%", "Lv 25-39: the share is rounded");
		eq(AiEconomy.dressed(rows, C, 40, 51), "1 bots, weapon 100%, set 0%", "Lv 40-51: a C weapon, the set still D");
		eq(AiEconomy.dressed(rows, B, 52, 60), "0 bots", "no bot of the band - no share");
		eq(AiEconomy.dressed(List.of(row(39, C, C, 0, 0)), D, 20, 39), "1 bots, weapon 100%, set 100%", "a C weapon and set at Lv 39 count as dressed in D (the grade or better)");
		eq(AiEconomy.dressed(List.of(row(30, D, 0, 0, 0)), D, 20, 39), "1 bots, weapon 100%, set 0%", "the weapon and the set are counted apart");
		eq(AiEconomy.dressed(List.of(row(30, 0, D, 0, 0)), D, 20, 39), "1 bots, weapon 0%, set 100%", "the set without the weapon");
	}

	// ---------------------------------------------------------------- 3. the needs

	static void needs()
	{
		System.out.println("3 the items most bots lack");
		final Map<Integer, long[]> demand = new HashMap<>();
		demand.put(100, new long[]
		{
			3,
			30
		});
		demand.put(200, new long[]
		{
			3,
			40
		});
		demand.put(300, new long[]
		{
			5,
			5
		});
		demand.put(400, new long[]
		{
			1,
			1000
		});
		demand.put(500, new long[]
		{
			3,
			40
		});
		demand.put(600, new long[]
		{
			1,
			1
		});
		demand.put(700, new long[]
		{
			2,
			2
		});
		final List<AiEconomy.Need> top = AiEconomy.needs(demand, id -> "item" + id, id -> id / 100, 5);
		eq(top.stream().map(AiEconomy.Need::item).toList(), List.of(300, 200, 500, 100, 700), "the order: by the bots, then by the pieces, then by the id");
		check((top.get(0).bots() == 5) && (top.get(0).pieces() == 5) && top.get(0).name().equals("item300") && (top.get(0).onSale() == 3), "a need carries the bots, the pieces, the name and what is on sale");
		check(AiEconomy.needs(demand, id -> "", id -> 0, 2).size() == 2, "the first N only");
		check(AiEconomy.needs(demand, id -> "", id -> 0, 50).size() == 7, "fewer items than N - all of them");
		check(AiEconomy.needs(new HashMap<>(), id -> "", id -> 0, 5).isEmpty(), "no demand - no need");

		final Map<Integer, long[]> sum = new HashMap<>();
		final Map<Integer, Integer> missing = new LinkedHashMap<>();
		missing.put(57, 5000);
		missing.put(100, 3);
		missing.put(200, 0);
		AiEconomy.demand(sum, new AiBrain.Wish(missing, List.of(), 0, 0, Set.of(), Map.of(), Map.of(), Map.of()));
		check((sum.size() == 1) && (sum.get(100)[0] == 1) && (sum.get(100)[1] == 3), "a goal's demand: adena and a zero are no need " + sum.keySet());
		AiEconomy.demand(sum, new AiBrain.Wish(Map.of(100, 4, 300, 1), List.of(), 0, 0, Set.of(), Map.of(), Map.of(), Map.of()));
		check((sum.get(100)[0] == 2) && (sum.get(100)[1] == 7) && (sum.get(300)[0] == 1), "two bots: the bots and the pieces add up");
		AiEconomy.demand(sum, null);
		check(sum.size() == 2, "a bot without a goal adds nothing");
	}

	// ---------------------------------------------------------------- 4. the line

	static void line()
	{
		System.out.println("4 the whole line");
		final List<AiEconomy.Row> rows = List.of(row(12, 0, 0, D, 1), row(15, 0, 0, 0, 0), row(22, D, 0, D, 0), row(27, D, D, D, 0), row(33, D, D, C, 2), row(36, D, D, D, 0), row(41, D, D, C, 0), row(47, C, C, 0, 0), row(55, C, C, B, 0), row(58, B, B, 0, 0), row(62, B, B, 4, 0), row(78, 4, 4, 5, 0));
		final List<AiEconomy.Need> needs = List.of(new AiEconomy.Need(1, "Iron Ore", 3, 30, 12), new AiEconomy.Need(2, "Coal", 1, 5, 0));
		final long[] made = new long[AiEconomy.Way.values().length * AiEconomy.GRADES];
		made[(AiEconomy.Way.CRAFT.ordinal() * AiEconomy.GRADES) + D] = 2;
		made[(AiEconomy.Way.CRAFT.ordinal() * AiEconomy.GRADES) + C] = 1;
		made[AiEconomy.Way.MERCHANT.ordinal() * AiEconomy.GRADES] = 5;
		made[(AiEconomy.Way.MERCHANT.ordinal() * AiEconomy.GRADES) + D] = 3;
		made[(AiEconomy.Way.LUXURY.ordinal() * AiEconomy.GRADES) + C] = 1;
		made[(AiEconomy.Way.MARKET.ordinal() * AiEconomy.GRADES) + D] = 4;
		made[(AiEconomy.Way.MARKET.ordinal() * AiEconomy.GRADES) + B] = 1;
		final String want = "bots 12 | dress D 20-39: 4 bots, weapon 100%, set 75% (25+: 3 bots, weapon 100%, set 100%); C 40-51: 2 bots, weapon 50%, set 50% (45+: 1 bots, weapon 100%, set 100%); B 52-60: 2 bots, weapon 50%, set 50% (56+: 1 bots, weapon 100%, set 100%); A 61-75: 1 bots, weapon 0%, set 0%; S 76-85: 1 bots, weapon 0%, set 0%" + " | ahead D 10-19: 2 bots, goal 1, hold 1; C 30-39: 2 bots, goal 1, hold 1" + " | need Iron Ore: 3 bots, 30 pcs, 12 on sale; Coal: 1 bots, 5 pcs, 0 on sale" + " | made since start craft D 2, C 1; gm shop -; merchant NG 5, D 3; luxury C 1; market D 4, B 1";
		eq(AiEconomy.line(rows, needs, made), want, "the line by the letter: the dress by the grades with the marks of T5, the goals ahead, the needs, the gear made");
		final String empty = "bots 0 | dress D 20-39: 0 bots (25+: 0 bots); C 40-51: 0 bots (45+: 0 bots); B 52-60: 0 bots (56+: 0 bots); A 61-75: 0 bots; S 76-85: 0 bots" + " | ahead D 10-19: 0 bots, goal 0, hold 0; C 30-39: 0 bots, goal 0, hold 0 | need - | made since start craft -; gm shop -; merchant -; luxury -; market -";
		eq(AiEconomy.line(List.of(), List.of(), null), empty, "an empty world: the same parts, no numbers");
		check(!AiEconomy.line(rows, needs, made).contains("\n") && (AiEconomy.line(rows, needs, made).length() < 1200), "one line, under 1 200 characters (" + AiEconomy.line(rows, needs, made).length() + ")");
		final String ahead = AiEconomy.line(List.of(row(33, D, D, D, 0), row(34, D, D, C, 0), row(35, D, D, B, 3)), List.of(), null);
		check(ahead.contains("C 30-39: 3 bots, goal 2, hold 1"), "ahead: a goal of the planned grade or above counts, a goal of the grade worn does not; \"hold\" - any piece of the next grade");
	}

	// ---------------------------------------------------------------- 5. the counters

	static void counters() throws Exception
	{
		System.out.println("5 the gear made since the start (the real KB)");
		final int dWeapon = AiData.gearPlan("WARRIOR", D).weapons().get(0);
		final int cChest = AiData.gearPlan("WARRIOR", C).set1().iterator().next();
		final int ngChest = AiData.gearPlan("WARRIOR", 0).set1().iterator().next();
		check((AiData.getGear(dWeapon).grade() == D) && (AiData.getGear(cChest).grade() == C) && (AiData.getGear(ngChest).grade() == 0) && (AiData.getGear(57) == null), "the fixture: a D weapon, a C and a No grade piece of the fighter's table; adena is no gear");
		AiEconomy.reset();
		check(Arrays.stream(AiEconomy.madeNow()).sum() == 0, "the counters start at zero");
		AiEconomy.made(AiEconomy.Way.CRAFT, dWeapon, 1, "Bot");
		AiEconomy.made(AiEconomy.Way.MARKET, cChest, 2, "Bot");
		AiEconomy.made(AiEconomy.Way.MERCHANT, ngChest, 1, "Bot");
		AiEconomy.made(AiEconomy.Way.GM_SHOP, dWeapon, 1, "Bot");
		AiEconomy.made(AiEconomy.Way.LUXURY, cChest, 1, "Bot");
		final long[] now = AiEconomy.madeNow();
		check((now[(AiEconomy.Way.CRAFT.ordinal() * AiEconomy.GRADES) + D] == 1) && (now[(AiEconomy.Way.MARKET.ordinal() * AiEconomy.GRADES) + C] == 2) && (now[AiEconomy.Way.MERCHANT.ordinal() * AiEconomy.GRADES] == 1) && (now[(AiEconomy.Way.GM_SHOP.ordinal() * AiEconomy.GRADES) + D] == 1) && (now[(AiEconomy.Way.LUXURY.ordinal() * AiEconomy.GRADES) + C] == 1), "a piece counts by its way and its grade; two pieces of a lot - two");
		check(Arrays.stream(now).sum() == 6, "nothing else is counted (" + Arrays.stream(now).sum() + ")");
		AiEconomy.made(AiEconomy.Way.MERCHANT, 57, 100, "Bot");
		AiEconomy.made(AiEconomy.Way.CRAFT, dWeapon, 0, "Bot");
		AiEconomy.made(AiEconomy.Way.CRAFT, dWeapon, -3, "Bot");
		AiEconomy.made(null, dWeapon, 1, "Bot");
		AiEconomy.made(AiEconomy.Way.MARKET, 0, 1, "Bot");
		check(Arrays.stream(AiEconomy.madeNow()).sum() == 6, "not gear, no count, no way - not counted");
		final Field members = AiCraftLab.class.getDeclaredField("MEMBERS");
		members.setAccessible(true);
		@SuppressWarnings("unchecked")
		final Map<String, AiCraftLab.Member> lab = (Map<String, AiCraftLab.Member>) members.get(null);
		lab.put("labbot", new AiCraftLab.Member("LabBot", 0, 1, false));
		try
		{
			AiEconomy.made(AiEconomy.Way.CRAFT, dWeapon, 1, "LabBot");
			check(Arrays.stream(AiEconomy.madeNow()).sum() == 6, "a bot of the craft laboratory is not counted");
			AiEconomy.made(AiEconomy.Way.CRAFT, dWeapon, 1, "Bot");
			check(Arrays.stream(AiEconomy.madeNow()).sum() == 7, "a living bot beside the laboratory is");
		}
		finally
		{
			lab.remove("labbot");
		}
		final String text = AiEconomy.line(List.of(), List.of(), AiEconomy.madeNow());
		check(text.endsWith("made since start craft D 2; gm shop D 1; merchant NG 1; luxury C 1; market C 2"), "the counters in the line: " + text.substring(text.indexOf("made since")));
		AiEconomy.reset();
	}

	// ---------------------------------------------------------------- 6. the row of a bot

	static AiBrain.Profile fighter()
	{
		return new AiBrain.Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false, "WARRIOR");
	}

	static long[] wear(AiBrain.Profile p, int level, List<Integer> ids)
	{
		final long[] worn = new long[AiBrain.SLOTS.length];
		for (int id : ids)
		{
			final AiData.Gear g = AiData.getGear(id);
			for (int i = 0; (g != null) && (i < AiBrain.SLOTS.length); i++)
			{
				if (AiBrain.SLOTS[i].equals(g.slot()) && (worn[i] == 0))
				{
					worn[i] = Math.max(1, AiBrain.score(g, p, level));
					if (g.slot().equals("chest") && g.full())
					{
						worn[2] = worn[i];
					}
					break;
				}
			}
		}
		return worn;
	}

	static AiBrain.Snapshot snap(AiBrain.Profile p, int level, List<Integer> worn, Map<Integer, Integer> bag, Map<Integer, Integer> bank)
	{
		return new AiBrain.Snapshot(level, p, 0, bag, bank, wear(p, level, worn), 0, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	static AiBrain.Wish goal(int item)
	{
		return new AiBrain.Wish(Map.of(), List.of(), 0, item, Set.of(), Map.of(), Map.of(), Map.of());
	}

	static void rows()
	{
		System.out.println("6 the row of a bot (the real KB, the rules of the craft goals)");
		final AiBrain.Profile f = fighter();
		final AiData.GearPlan planD = AiData.gearPlan("WARRIOR", D);
		final AiData.GearPlan planC = AiData.gearPlan("WARRIOR", C);
		final List<Integer> setD = new ArrayList<>(planD.set1());
		final int weaponD = planD.weapons().get(0);
		final int chestC = planC.set1().stream().filter(id -> AiData.getGear(id).slot().equals("chest")).findFirst().orElseThrow();
		final int jewelD = planD.jewels().get(0);
		final int robeD = AiData.gearPlan("NUKER", D).set1().stream().filter(id -> AiData.getGear(id).slot().equals("chest")).findFirst().orElseThrow();
		final List<Integer> wornD = new ArrayList<>(setD);
		wornD.add(weaponD);
		final AiEconomy.Row inD = AiEconomy.row(snap(f, 32, wornD, Map.of(), Map.of()), null);
		eq(inD, row(32, D, D, 0, 0), "a fighter Lv 32 in the D set of its table and a D weapon, no gloves and boots: weapon D, set D (owner quiz 19.12: only the slots of the set), no goal");
		final AiEconomy.Row bare = AiEconomy.row(snap(f, 32, List.of(weaponD), Map.of(), Map.of()), goal(chestC));
		eq(bare, row(32, D, 0, C, 0), "the same with the weapon alone and a C chest for the goal: weapon D, no set, goal C");
		final List<Integer> noHelmet = new ArrayList<>(wornD);
		noHelmet.removeIf(id -> AiData.getGear(id).slot().equals("head"));
		check(AiEconomy.row(snap(f, 32, noHelmet, Map.of(), Map.of()), null).armor() == 0, "the D set without its helmet is no set");
		check(AiEconomy.row(snap(f, 32, wornD, Map.of(), Map.of()), goal(57)).goal() == 0, "a goal that is no gear has no grade");
		check(AiEconomy.heldAhead(snap(f, 32, wornD, Map.of(chestC, 1), Map.of())) == 1, "Lv 32: a C chest in the bag is a piece of the next grade");
		check(AiEconomy.heldAhead(snap(f, 15, List.of(), Map.of(), Map.of(weaponD, 1))) == 1, "Lv 15: a D weapon in the warehouse is a piece of the next grade");
		check(AiEconomy.heldAhead(snap(f, 32, wornD, Map.of(weaponD, 1), Map.of())) == 0, "Lv 32: a D weapon is not ahead - D is the grade of the level");
		check(AiEconomy.heldAhead(snap(f, 15, List.of(), Map.of(chestC, 1), Map.of())) == 0, "Lv 15: a C chest is two grades away - not counted");
		check(AiEconomy.heldAhead(snap(f, 15, List.of(), Map.of(jewelD, 2), Map.of())) == 0, "Lv 15: jewels are not counted (armor and weapon only)");
		check(AiEconomy.heldAhead(snap(f, 15, List.of(), Map.of(robeD, 1), Map.of())) == 0, "Lv 15: a D robe is no piece of a fighter");
		check(AiEconomy.heldAhead(snap(f, 15, List.of(), Map.of(weaponD, 1), Map.of(weaponD, 2))) == 3, "the bag and the warehouse add up");
		check(AiEconomy.heldAhead(snap(null, 15, List.of(), Map.of(weaponD, 1), Map.of())) == 0, "no class profile - nothing");
	}

	// ---------------------------------------------------------------- 7. the wiring (the text of the sources)

	static void wiring() throws Exception
	{
		System.out.println("7 the wiring by the text");
		final String life = read("AiLife");
		check(life.contains("if (((_tickNo % AiEconomy.EVERY_TICKS) == 0) && AiDebugLog.on(\"-\"))") && (count(life, "AiEconomy.log(bots);") == 1), "AiLife.tick: the line every EVERY_TICKS ticks, once, under the system log switch");
		final Matcher tick = Pattern.compile("TICK_MS = ([0-9_]+);").matcher(life);
		check(tick.find() && ((Long.parseLong(tick.group(1).replace("_", "")) * AiEconomy.EVERY_TICKS) == 600_000L), "EVERY_TICKS ticks of AiLife are 10 minutes");
		check(count(read("AiTrip"), "AiEconomy.made(AiEconomy.Way.CRAFT, r.product(), 1, _bot.getName());") == 1, "AiTrip: a crafted piece of gear is counted once");
		final String gear = read("AiTripGear");
		check((count(gear, "AiEconomy.made(AiEconomy.Way.GM_SHOP, itemId, 1, _bot.getName());") == 1) && (count(gear, "AiEconomy.made(AiEconomy.Way.MERCHANT, itemId, 1, _bot.getName());") == 1) && (count(gear, "AiEconomy.made(AiEconomy.Way.LUXURY, itemId, 1, _bot.getName());") == 1), "AiTripGear: the GM shop, the merchant and the Luxury Shop are counted, once each");
		final String bazaar = read("AiBazaarBot");
		check((count(bazaar, "AiEconomy.made(AiEconomy.Way.MARKET, ") == 3) && bazaar.contains("AiEconomy.made(AiEconomy.Way.MARKET, ids[i], q[i], p.getName());") && bazaar.contains("AiEconomy.made(AiEconomy.Way.MARKET, bought, 1, p.getName());") && bazaar.contains("AiEconomy.made(AiEconomy.Way.MARKET, it.getId(), 1, best.getName());"), "AiBazaarBot: the three purchases of a bot on the Market are counted, the item taken before the deal");
		final String economy = read("AiEconomy");
		final String code = economy.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
		final Matcher imports = Pattern.compile("(?m)^import\\s+(\\S+);").matcher(code);
		final List<String> foreign = new ArrayList<>();
		while (imports.find())
		{
			if (!imports.group(1).startsWith("java.") && !imports.group(1).equals("org.l2jmobius.gameserver.entity.actor.Player"))
			{
				foreign.add(imports.group(1));
			}
		}
		check(foreign.isEmpty(), "AiEconomy imports the JDK and Player only " + foreign);
		check(!Pattern.compile("\\b(World|ThreadPool|Npc|Spawn|NpcData|ItemData|Creature|Item|Inventory)\\b").matcher(code).find(), "AiEconomy names no other core class");
		final Matcher calls = Pattern.compile("\\bplayer\\.(\\w+)\\(").matcher(code);
		final Set<String> getters = new java.util.TreeSet<>();
		while (calls.find())
		{
			getters.add(calls.group(1));
		}
		check(getters.equals(Set.of("getLevel")), "of Player it reads the level alone " + getters);
		final Matcher social = Pattern.compile("\\bAiSocial\\.(\\w+)\\(").matcher(code);
		final Set<String> used = new java.util.TreeSet<>();
		while (social.find())
		{
			used.add(social.group(1));
		}
		check(used.equals(Set.of("bagCounts", "lastingScores", "profile", "warehouseCounts", "weaponGrade")), "of AiSocial it calls the readers alone (no deal, no word) " + used);
		check(!Pattern.compile("AiBazaar\\.|AiSocial\\.snapshot\\(|\\.say\\(|giveItem|giveAdena|setPlan|\\.event\\(").matcher(code).find(), "it changes nothing of a bot: no Market, no plan, no chat, no planner snapshot");
		check(code.contains("|| AiCraftLab.isLab(bot))") && code.contains("|| AiCraftLab.isLab(bot.getName()))"), "the bots of the laboratories are left out of the counters and of the line");
		check(code.contains("catch (RuntimeException e)") && code.contains("skipped++"), "a bot that cannot be read now is skipped and counted");
		check(economy.split("\n").length < 800, "AiEconomy is under 800 lines (" + economy.split("\n").length + ")");
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			sources = Path.of(args[0]);
			spoiled = args.length > 1 ? Path.of(args[1]) : null;
			AiData.loadKb();
			bands();
			dressed();
			needs();
			line();
			counters();
			rows();
			wiring();
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
			System.out.println("  FAIL exception: " + e);
		}
		System.out.println("checks: " + ok + " ok, " + bad + " failed");
		System.out.flush();
		Runtime.getRuntime().halt(bad == 0 ? 0 : 1);
	}
}
