package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.entity.Location;

/**
 * ADR-0109 harness: the popular hunting places (kb\\popular_places.json, AiPopular, AiRoutes.chooseZone with the pull), a bot no gatekeeper
 * takes (AiJourney.NO_TELEPORT), the shared zone ban, the road points of a mountain road (AiMove.passes) on the real geodata.
 * Arguments: the sources, the geodata folder, an empty datapack folder.
 */
public class PopularPlacesTest
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
	}

	public static void main(String[] args)
	{
		try
		{
			AiData.loadKb();
			AiData.getList(AiData.readKb("hunting_zones.json"), "zones").forEach(z -> MOBS.put(AiData.getInt(z, "id"), AiData.getInt(z, "mob_total")));
			file();
			rules();
			fat();
			fatMobs(Path.of(args[0]));
			sized();
			listedFloor();
			scale();
			// The levels of the run 24.12 (772 bots), then a grown server.
			fill("run 24.12", new int[][]{{25, 15}, {26, 26}, {27, 36}, {28, 81}, {29, 85}, {30, 123}, {31, 104}, {32, 77}, {33, 50}, {34, 65}, {35, 61}, {36, 24}, {37, 14}}, List.of("Plains of the Lizardmen", "Orc Barracks", "Partisan's Hideaway", "Execution Grounds", "The Ant Nest", "Wasteland", "Breka's Stronghold", "Bee Hive", "Cruma Marshlands"));
			fill("Lv 40-60", new int[][]{{41, 60}, {43, 80}, {45, 100}, {48, 100}, {51, 100}, {54, 100}, {56, 80}, {58, 60}}, List.of("Cruma Tower", "Sea of Spores", "Devil's Isle", "Dragon Valley", "The Cemetery", "Forsaken Plains"));
			fill("run 25.12 and a little later", new int[][]{{28, 60}, {29, 60}, {30, 80}, {31, 60}, {32, 60}, {33, 60}, {34, 60}, {35, 70}, {36, 60}, {38, 60}, {40, 60}, {42, 60}, {44, 40}}, List.of("Maille Lizardmen Barracks", "Plains of the Lizardmen", "Field of Silence", "Alligator Island", "Orc Barracks", "Partisan's Hideaway", "Execution Grounds"));
			fill("Lv 60-78", new int[][]{{60, 80}, {62, 80}, {65, 100}, {67, 100}, {70, 80}, {73, 100}, {75, 120}, {77, 120}}, List.of("Tower of Insolence", "Blazing Swamp", "Forest of the Dead", "Hot Springs", "Varka Silenos Barracks", "Ketra Orc Outpost"));
			AiPopular.population(1770);
			fill("1770 bots", new int[][]{{25, 34}, {26, 60}, {27, 83}, {28, 186}, {29, 195}, {30, 282}, {31, 239}, {32, 177}, {33, 115}, {34, 149}, {35, 140}, {36, 55}, {37, 32}}, List.of("Plains of the Lizardmen", "Orc Barracks", "Partisan's Hideaway", "Execution Grounds", "The Ant Nest", "Wasteland", "Breka's Stronghold", "Bee Hive", "Cruma Marshlands"));
			AiPopular.population(100);
			few(new int[][]{{25, 5}, {26, 5}, {27, 10}, {28, 10}, {29, 10}, {30, 15}, {31, 15}, {32, 10}, {33, 10}, {34, 10}});
			AiPopular.population(0);
			walking();
			wiring(Path.of(args[0]));
			road(args[1], args[2]);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			check(false, "an exception: " + t);
		}
		System.out.println(bad == 0 ? "POPULAR PLACES TEST ALL OK (" + ok + ")" : "POPULAR PLACES TEST FAILED " + bad + " of " + (ok + bad));
		System.out.flush();
		Runtime.getRuntime().halt(bad == 0 ? 0 : 1);
	}

	static final Map<String, Integer> PRIORITY = Map.of("Orc Barracks", 2, "Partisan's Hideaway", 2, "Field of Silence", 3, "Cruma Tower", 4, "Sea of Spores", 3);

	static void file()
	{
		System.out.println("--- kb/popular_places.json");
		check(AiPopular.places().size() == 25, "25 places: " + AiPopular.places().size());
		int zones = 0;
		for (AiPopular.Place p : AiPopular.places())
		{
			zones += p.zones().size();
			final boolean big = Set.of("Orc Barracks", "Partisan's Hideaway").contains(p.name());
			check((p.from() == (big ? 50 : 25)) && (p.to() == (big ? 60 : 30)) && (p.priority() == PRIORITY.getOrDefault(p.name(), 0)) && (p.mystics() == Set.of("Field of Silence", "Sea of Spores").contains(p.name())), p.name() + ": " + p.from() + "-" + p.to() + " bots, priority " + p.priority());
			check(p.zones().stream().allMatch(z -> (AiData.getZone(z) != null) && (AiData.dungeonOf(z) == null) && (AiData.getZone(z).spots().length > 0)), p.name() + ": every zone is known, open and has spots " + p.zones());
		}
		check(zones == AiData.getList(AiData.readKb("popular_places.json"), "places").stream().mapToInt(p -> AiData.getList(p, "zones").size()).sum(), "no zone of the file was skipped: " + zones);
	}

	static void rules()
	{
		System.out.println("--- the rules");
		final AiPopular.Place p = new AiPopular.Place("x", Set.of(1), 25, 30, 0, false, 1, 0);
		check(AiPopular.takes(p, 24, 1, false) && !AiPopular.takes(p, 25, 1, false), "a lone bot is called up to 25");
		check(AiPopular.takes(p, 24, 6, false) && !AiPopular.takes(p, 24, 7, false), "a party fills the place up to 30, not above");
		check(AiPopular.takes(p, 29, 1, true) && !AiPopular.takes(p, 30, 1, true), "a bot that hunts there stays up to 30");
		check(AiPopular.pull(Map.of(282, 25), ONE, 0).get(315) < 0, "a full place pushes away from every its zone");
		check(AiPopular.pull(Map.of(282, 25), ONE, 348).get(315) > 0, "... but its own bot may move inside it");
		check(AiPopular.pull(Map.of(282, 10), ONE, 0).get(282) < AiPopular.pull(Map.of(282, 10), ONE, 0).get(315), "an emptier zone of the place pulls stronger");
	}

	/** User 25.12: "are these numbers just fixed? and if I add 1000 bots, or wipe and start 100?" */
	static void scale()
	{
		System.out.println("--- the numbers follow the bots on the server");
		final AiPopular.Place usual = AiPopular.placeOf(394); // Field of Silence, 353 monsters.
		final AiPopular.Place big = AiPopular.placeOf(283);
		final AiPopular.Place small = AiPopular.placeOf(592); // Forsaken Plains, 62 monsters.
		for (int[] c : new int[][]{{770, 25, 30, 50, 60}, {0, 25, 30, 50, 60}, {100, 6, 9, 6, 9}, {1, 6, 9, 6, 9}, {385, 13, 15, 25, 30}, {1770, 57, 69, 115, 138}})
		{
			AiPopular.population(c[0]);
			check((AiPopular.from(usual) == c[1]) && (AiPopular.to(usual) == c[2]) && (AiPopular.from(big) == c[3]) && (AiPopular.to(big) == c[4]), c[0] + " bots: " + AiPopular.from(usual) + "-" + AiPopular.to(usual) + ", Orc Barracks " + AiPopular.from(big) + "-" + AiPopular.to(big));
		}
		for (int bots : new int[]{1, 100, 500, 772, 1770, 5000, 100_000})
		{
			AiPopular.population(bots);
			check(AiPopular.places().stream().allMatch(p -> (AiPopular.from(p) >= 6) && (AiPopular.from(p) <= AiPopular.to(p)) && (AiPopular.to(p) >= 9) && (AiPopular.to(p) <= Math.max(p.to(), (p.zones().stream().mapToInt(MOBS::get).sum() / 2) + 1))), bots + " bots: every place takes a party and leaves two monsters a bot (or keeps the number of the file)");
		}
		AiPopular.population(1770);
		check((AiPopular.to(small) == 31) && (AiPopular.from(small) == 26), "Forsaken Plains, 62 monsters: " + AiPopular.from(small) + "-" + AiPopular.to(small) + " however many bots there are");
		check((AiPopular.pull(Map.of(282, 25), ONE, 0).get(315) > 0) && (AiPopular.pull(Map.of(282, 58), ONE, 0).get(315) < 0), "1770 bots: 25 in Execution Grounds are not many, 58 are");
		AiPopular.population(100);
		check((AiPopular.pull(Map.of(282, 5), ONE, 0).get(315) > 0) && (AiPopular.pull(Map.of(282, 6), ONE, 0).get(315) < 0), "100 bots: the sixth is the last one called alone");
		check(AiPopular.gather(Map.of(), ONE, 0, 42) == AiPopular.placeOf(431), "100 bots: a party of 6-9 is still gathered for Cruma Tower");
		check(!AiPopular.takes(new AiPopular.Place("x", Set.of(1), 2, 3, 0, false, 1, 0), 2, 1, false), "a place written for 2-3 does not grow to a party");
		AiPopular.population(0);
	}

	/** A small server: no crowd in three places. */
	static void few(int[][] levels)
	{
		System.out.println("--- 100 bots choose one after another");
		final Map<Integer, Integer> now = run(levels, true);
		int places = 0;
		int inside = 0;
		for (AiPopular.Place p : AiPopular.places())
		{
			final int n = here(p, now);
			places += n > 0 ? 1 : 0;
			inside += n;
			check(n <= AiPopular.to(p), p.name() + ": " + n + " bots");
		}
		check(places >= 7, "the bots are in " + places + " places, " + inside + " of 100");
	}

	static final AiPopular.Hunter ONE = new AiPopular.Hunter(1, 1);
	static final AiPopular.Hunter MAGE = new AiPopular.Hunter(1, 0);

	static AiPopular.Hunter who(int size, int fighters)
	{
		return new AiPopular.Hunter(size, fighters);
	}

	static void fat()
	{
		System.out.println("--- the fat zones (x2 HP)");
		check(Set.of(268, 279, 280, 283, 284, 285, 286, 295, 303, 304, 305, 309, 310).stream().allMatch(AiPopular::fat), "Orc Barracks and Partisan's Hideaway are fat");
		check(Set.of(196, 197, 222, 242, 282, 315, 348).stream().noneMatch(AiPopular::fat), "Abandoned Camp and Execution Grounds are not");
		check((AiPopular.taste(ONE, 0.1) < 0) && (AiPopular.taste(ONE, 0.47) > 0), "a lone fighter likes the quiet edge (Footmen, Archers), not the Shamans and Warlords");
		check(AiPopular.taste(MAGE, 0) > 0, "a lone mystic does not like it");
		check((AiPopular.taste(who(5, 3), 0.47) < 0) && (AiPopular.taste(who(6, 4), 0.47) < 0), "a group, mostly fighters, likes it all");
		check((AiPopular.taste(who(10, 10), 0) == 0) && (AiPopular.taste(who(4, 1), 0) == 0), "a party above nine and a mystic party - no bonus");
		check((AiPopular.pull(Map.of(), MAGE, 0).get(283) == null) && (AiPopular.pull(Map.of(), MAGE, 0).get(282) > 0), "a lone mystic is called to Execution Grounds, not to Orc Barracks");
		check((AiPopular.pull(Map.of(), who(10, 6), 0).get(283) == null) && (AiPopular.pull(Map.of(), who(9, 6), 0).get(283) > 0), "nine are called (6 fighters and 3 healers, ADR-0114), ten are not");
		check((AiPopular.pull(Map.of(), who(5, 2), 0).get(283) == null) && (AiPopular.pull(Map.of(), who(5, 3), 0).get(283) > 0) && (AiPopular.pull(Map.of(), who(4, 2), 0).get(283) == null), "a group is called when more than half are fighters");
		check(AiPopular.pull(Map.of(283, 55), who(6, 5), 0).get(283) < 0, "full: 55 and six more - pushed away");
		check(AiPopular.pull(Map.of(286, 6, 309, 6), ONE, 0).get(286) < AiPopular.pull(Map.of(286, 6, 309, 6), ONE, 0).get(309), "one group fills a zone of 14 monsters more than one of 59");
		final AiData.Zone z = AiData.getZone(283); // median 27
		check(AiRoutes.fits(z, 29) && !AiRoutes.fits(z, 31) && AiPopular.calls(z, 31) && !AiPopular.calls(z, 32), "the priority 2: Orc Barracks calls 30-31 too, not 32");
		check(!AiPopular.calls(z, 23) && !AiRoutes.fits(z, 23), "... and nobody weaker than before");
		check(!AiPopular.calls(AiData.getZone(282), 60) && (AiPopular.calls(AiData.getZone(282), 32) == AiRoutes.fits(AiData.getZone(282), 32)), "no priority - the usual window");
		check((AiPopular.pull(Map.of(), MAGE, 0).get(428) > 0) && (AiPopular.pull(Map.of(), who(3, 1), 0).get(428) > 0), "Field of Silence calls a lone mystic and a party of mostly mystics");
		check((AiPopular.pull(Map.of(), ONE, 0).get(428) == null) && (AiPopular.pull(Map.of(), who(4, 2), 0).get(428) == null), "... not a lone fighter, not a mixed party");
		check(AiPopular.calls(AiData.getZone(428), 45) && !AiPopular.calls(AiData.getZone(428), 46), "... up to level 45");
	}

	static AiData.Zone from(AiData.Town t, int level, AiPopular.Hunter who, Map<Integer, Integer> heads)
	{
		return AiRoutes.chooseZone(level, t.x(), t.y(), t.z(), Set.of(), Set.of(), 300_000, heads, 0, AiHunt.zoneFloor(level), AiPopular.call(heads, who, 0));
	}

	/** ADR-0116 (user 25.12): fighters without a bow look for x2-x4 monsters everywhere, up to 5 levels lower. */
	static void fatMobs(Path src) throws Exception
	{
		System.out.println("--- x2-x4 monsters for melee fighters");
		check(AiFatMobs.fat(20500) == (AiData.get(AiData.get(AiData.readKb("fat_mobs.json"), "mobs"), "20500") != null), "the file is read");
		check(AiData.getZones().stream().filter(z -> AiPopular.fat(z.id())).allMatch(z -> AiFatMobs.want(new AiPopular.Hunter(3, 3), z.id(), z.lvlMedian()) != null || (AiPopular.placeOf(z.id()) != null)), "every fat zone has wanted monsters at its own level");
		check(AiFatMobs.wanted(29, 34) && !AiFatMobs.wanted(28, 34) && AiFatMobs.wanted(37, 34) && !AiFatMobs.wanted(38, 34), "from 5 below the working level to 3 above");
		final AiPopular.Hunter bow = new AiPopular.Hunter(1, 1, 0, 1);
		final AiPopular.Hunter pair = new AiPopular.Hunter(2, 1, 1, 0); // A knight and his healer.
		final AiPopular.Hunter three = new AiPopular.Hunter(4, 3, 3, 0);
		check(pair.melee() && three.melee() && ONE.melee() && !bow.melee() && !MAGE.melee(), "melee: alone, with a healer, a party - not a bow, not a mage");
		check(!new AiPopular.Hunter(3, 2, 1, 1).melee() && !new AiPopular.Hunter(3, 1, 1, 2).melee() && !new AiPopular.Hunter(10, 8, 8, 0).melee(), "not when the bows and nukers are as many, not above nine");
		check((AiFatMobs.want(three, 309, 34) != null) && (AiFatMobs.want(three, 309, 36) == null) && (AiFatMobs.want(three, 348, 34) == null) && (AiFatMobs.want(bow, 309, 32) == null), "Orc Barracks up to 34, Execution Grounds never, a bow never");
		check((AiFatMobs.want(three, 457, 42) == null) && (AiFatMobs.want(new AiPopular.Hunter(7, 6, 6, 0), 457, 42) != null), "Cruma Tower keeps the size of its parties");
		check(AiFatMobs.free(three, 363, 14) && !AiFatMobs.free(three, 363, 15), "36 monsters: a party of 4 is the last one after 14 others");
		check(AiFatMobs.instead(1000, 200) && !AiFatMobs.instead(1200, 200) && !AiFatMobs.instead(1450, 1300), "the target: at most 900 farther, never beyond 1400");
		for (int level = 30; level <= 36; level++)
		{
			final StringBuilder sb = new StringBuilder();
			int fat3 = 0;
			for (AiPopular.Hunter who : new AiPopular.Hunter[]{three, pair, ONE, bow})
			{
				final Map<String, Integer> to = new java.util.TreeMap<>();
				int n = 0;
				for (AiData.Town t : AiData.getTowns())
				{
					final AiData.Zone z = from(t, level, who, Map.of());
					n += (z != null) && (AiFatMobs.want(three, z.id(), level) != null) ? 1 : 0;
					to.merge(z == null ? "none" : String.valueOf(z.id()), 1, Integer::sum);
				}
				fat3 = who == three ? n : fat3;
				sb.append(who == three ? "party " : who == pair ? "; with a healer " : who == ONE ? "; alone " : "; bow ").append(n).append(' ').append(to);
			}
			check(fat3 == AiData.getTowns().size(), "work " + level + ", an empty world, towns from which x2 is chosen: " + sb);
		}
		// The run 25.12 05:03 by the working level, one after another.
		final Map<Integer, Integer> now = run(new int[][]{{30, 40}, {31, 60}, {32, 120}, {33, 150}, {34, 130}, {35, 110}, {36, 80}, {37, 50}, {38, 30}}, true);
		int fat = 0;
		int all = 0;
		for (Map.Entry<Integer, Integer> f : FIGHTERS.entrySet())
		{
			all += f.getValue();
			fat += AiPopular.fat(f.getKey()) ? f.getValue() : 0;
		}
		System.out.println("  the run 25.12: fighters in the x2 zones " + fat + " of " + all);
		for (AiPopular.Place p : AiPopular.places())
		{
			if (here(p, now) > 0)
			{
				System.out.println("       " + p.name() + ": " + here(p, now) + ", fighters " + here(p, FIGHTERS));
			}
			check(here(p, now) <= (AiPopular.to(p) + 9), p.name() + " is not overfull: " + here(p, now));
		}
		final String hunt = Files.readString(src.resolve("AiHunt.java")).replace("\r\n", "\n");
		for (String s : new String[]{"petFirst(me, fatFirst(me, picked))", "(m.getLevel() >= minLevel) || fat.test(m)", "|| fat.test(m) || questMobs", "&& !wantsFat(player, m) && triesBetter(", "(fat || AiRoutes.fits(zone, biased))", "if (chooses || looksForFat)", "blades += !mystic && !AiSocial.hasBow(m)"})
		{
			check(hunt.contains(s), "AiHunt: " + s);
		}
	}

	/** User 25.12: Cruma Tower - fighters, 6-9 together, only inside; Sea of Spores - mystics, at most two mages and mana help. */
	/** User 25.12 (the joining with ADR-0108): a party keeps the floor "senior - 5" everywhere but in a place of the lists - there the floor of a lone bot. */
	static void listedFloor()
	{
		check(AiPopular.listed(283) && AiPopular.listed(428), "Orc Barracks and Field of Silence are places of the lists");
		int plain = 0;
		for (AiData.Zone z : AiData.getZones())
		{
			plain += AiPopular.listed(z.id()) ? 0 : 1;
		}
		check(plain > 0, "... and there are zones of no list (" + plain + ")");
		int belowList = 0;
		int belowParty = 0;
		int opened = 0;
		int oldBelow = 0;
		int chosen = 0;
		final StringBuilder sample = new StringBuilder();
		for (int level = 25; level <= 70; level += 3)
		{
			final int party = AiHunt.partyZoneFloor(level);
			final int lone = AiHunt.zoneFloor(level);
			for (AiData.Town t : AiData.getTowns())
			{
				for (AiPopular.Hunter who : new AiPopular.Hunter[]{who(6, 6), who(7, 6), who(4, 2)})
				{
					final AiData.Zone z = AiRoutes.chooseZone(level - AiHunt.PARTY_BELOW_MAX, t.x(), t.y(), t.z(), Set.of(), Set.of(), 300_000, Map.of(), 0, party, lone, AiPopular.call(Map.of(), who, 0)); // The weakest pack: its working level is the senior's - 3.
					final AiData.Zone strict = AiRoutes.chooseZone(level - AiHunt.PARTY_BELOW_MAX, t.x(), t.y(), t.z(), Set.of(), Set.of(), 300_000, Map.of(), 0, party, AiPopular.call(Map.of(), who, 0));
					oldBelow += (strict != null) && (strict.lvlMedian() < party) ? 1 : 0;
					if (z == null)
					{
						continue;
					}
					chosen++;
					belowList += z.lvlMedian() < lone ? 1 : 0;
					final boolean listed = AiPopular.listed(z.id()) || (AiFatMobs.want(who, z.id(), level - AiHunt.PARTY_BELOW_MAX) != null);
					belowParty += (z.lvlMedian() < party) && !listed ? 1 : 0;
					if ((z.lvlMedian() < party) && listed)
					{
						if (opened++ == 0)
						{
							sample.append("level ").append(level).append(", ").append(z.name()).append(" (median ").append(z.lvlMedian()).append(", the party floor ").append(party).append(")");
						}
					}
				}
			}
		}
		check((chosen > 0) && (belowList == 0), "no zone below the floor of a lone bot, listed or not (" + chosen + " choices)");
		check(belowParty == 0, "no zone of no list below the party floor");
		check(oldBelow == 0, "the call without the second floor keeps one floor for every zone");
		check(opened > 0, "a place of the lists below the party floor is chosen (" + opened + "): " + sample);
	}

	static void sized()
	{
		System.out.println("--- the places with a size of the party");
		final AiPopular.Place cruma = AiPopular.placeOf(431);
		final AiPopular.Place spores = AiPopular.placeOf(435);
		check(cruma.gathers() && (cruma.min() == 6) && (cruma.max() == 9) && !spores.gathers() && (spores.min() == 1) && (spores.max() == 3), "6-9 and 1-3");
		check(cruma.zones().stream().allMatch(z -> AiData.getZone(z).z() < -8000), "every zone of Cruma Tower is inside the tower");
		check(AiPopular.placeOf(1) == null, "a usual zone has no place");
		for (int n = 1; n <= 9; n++)
		{
			check((AiPopular.pull(Map.of(), who(n, n), 0).get(457) != null) == (n >= 6), "Cruma Tower, " + n + " fighters: " + (n >= 6 ? "called" : "not called"));
			check((AiPopular.pull(Map.of(), who(n, 0), 0).get(435) != null) == (n <= 3), "Sea of Spores, " + n + " mystics: " + (n <= 3 ? "called" : "not called"));
		}
		check((AiPopular.pull(Map.of(), who(6, 3), 0).get(457) == null) && (AiPopular.pull(Map.of(), who(6, 4), 0).get(457) > 0), "more than half must be fighters");
		final List<AiPartyMix.Unit> six = List.of(new AiPartyMix.Unit(1, 42, false), new AiPartyMix.Unit(1, 42, false), new AiPartyMix.Unit(7, 42, false), new AiPartyMix.Unit(22, 42, false), new AiPartyMix.Unit(45, 42, false), new AiPartyMix.Unit(15, 42, true));
		check((AiPartyMix.style(six) == AiPartyMix.Style.NORMAL) && (AiPartyMix.broken(six) == null) && (AiPopular.pull(Map.of(), who(6, 5), 0).get(457) > 0), "Cruma Tower: five fighters and one healer are a good party and are called inside");
		check(AiPartyMix.need(six, AiPartyMix.MAX_FIGHTERS) != null, "... and call on for the second healer or the sixth fighter: " + AiPartyMix.need(six, AiPartyMix.MAX_FIGHTERS));
		check(AiPopular.pull(Map.of(), ONE, 0).get(435) == null, "no lone fighter in Sea of Spores");
		check(AiPopular.gather(Map.of(), ONE, 0, 42) == cruma, "a lone fighter of 42 gathers a party for the tower");
		check((AiPopular.gather(Map.of(), MAGE, 0, 42) == null) && (AiPopular.gather(Map.of(), ONE, 0, 30) == null) && (AiPopular.gather(Map.of(), ONE, 0, 70) == null), "not a mystic, not a bot of 30 or 70");
		check(AiPopular.gathersAt(42) && !AiPopular.gathersAt(30), "the level is asked first");
		check((AiPopular.gather(Map.of(431, 24), ONE, 0, 42) == cruma) && (AiPopular.gather(Map.of(431, 25), ONE, 0, 42) == null), "a full tower: nobody gathers");
		check(AiPopular.gather(Map.of(431, 24), who(6, 6), 431, 42) == cruma, "the party inside stays gathered");
		for (int level = 40; level <= 45; level++)
		{
			for (AiData.Town t : AiData.getTowns())
			{
				final AiData.Zone z = AiRoutes.chooseZone(level, t.x(), t.y(), t.z(), Set.of(), Set.of(), 300_000, Map.of(), 0, AiHunt.zoneFloor(level), AiPopular.call(Map.of(), who(7, 6), 0));
				final AiData.Zone m = AiRoutes.chooseZone(level, t.x(), t.y(), t.z(), Set.of(), Set.of(), 300_000, Map.of(), 0, AiHunt.zoneFloor(level), AiPopular.call(Map.of(394, 25), who(3, 0), 0));
				if ((z == null) || !cruma.zones().contains(z.id()))
				{
					TOWER.merge(level + ": " + (z == null ? "none" : z.name()), 1, Integer::sum);
				}
				if ((m == null) || !spores.zones().contains(m.id()))
				{
					SPORES.merge(level + ": " + (m == null ? "none" : m.name()), 1, Integer::sum);
				}
			}
		}
		check(TOWER.isEmpty(), "a party of 7 fighters of 40-45 goes to the tower from every town, else " + TOWER);
		check(SPORES.isEmpty(), "three mystics of 40-45 go to Sea of Spores (Field of Silence is full), else " + SPORES);
	}

	static final Map<String, Integer> TOWER = new java.util.TreeMap<>();
	static final Map<String, Integer> SPORES = new java.util.TreeMap<>();

	/** zone id -> fighters there after the last {@link #run}; the parties of 3-6 there. */
	static final Map<Integer, Integer> FIGHTERS = new HashMap<>();
	static final Map<Integer, Integer> PACKS = new HashMap<>();
	static final Map<Integer, Integer> LONE_MAGES = new HashMap<>();

	static final Map<Integer, Integer> MOBS = new HashMap<>();

	static Map<Integer, Integer> run(int[][] levels, boolean popular)
	{
		FIGHTERS.clear();
		PACKS.clear();
		LONE_MAGES.clear();
		final Random random = new Random(7);
		final Map<Integer, Integer> heads = new HashMap<>();
		final List<Integer> bots = new java.util.ArrayList<>();
		for (int[] l : levels)
		{
			for (int i = 0; i < l[1]; i++)
			{
				bots.add(l[0]);
			}
		}
		java.util.Collections.shuffle(bots, random);
		for (int i = 0; i < bots.size();)
		{
			final int size = Math.min(bots.size() - i, 1 + random.nextInt(random.nextInt(4) == 0 ? 9 : 6)); // Most parties stop at six in the fat zones.
			int fighters = 0;
			for (int k = 0; k < size; k++)
			{
				fighters += random.nextInt(100) < 55 ? 1 : 0; // The run 24.12: 45% mystics.
			}
			final int level = bots.get(i);
			final AiData.Town town = AiData.getTowns().get(random.nextInt(AiData.getTowns().size()));
			final AiData.Zone z = AiRoutes.chooseZone(level, town.x(), town.y(), town.z(), Set.of(), Set.of(), 50_000, heads, 0, AiHunt.zoneFloor(level), popular ? AiPopular.call(heads, who(size, fighters), 0) : AiPopular.Call.NONE);
			if (z != null)
			{
				heads.merge(z.id(), size, Integer::sum);
				FIGHTERS.merge(z.id(), fighters, Integer::sum);
				PACKS.merge(z.id(), size >= 3 ? 1 : 0, Integer::sum);
				LONE_MAGES.merge(z.id(), (size == 1) && (fighters == 0) ? 1 : 0, Integer::sum);
			}
			i += size;
		}
		return heads;
	}

	static int here(AiPopular.Place p, Map<Integer, Integer> heads)
	{
		return p.zones().stream().mapToInt(z -> heads.getOrDefault(z, 0)).sum();
	}

	static void fill(String what, int[][] levels, List<String> expected)
	{
		System.out.println("--- the bots choose one after another: " + what);
		final Map<Integer, Integer> before = run(levels, false);
		final Map<Integer, Integer> now = run(levels, true);
		for (AiPopular.Place p : AiPopular.places())
		{
			final int n = here(p, now);
			if (expected.contains(p.name()))
			{
				check((n >= AiPopular.from(p)) && (n <= AiPopular.to(p)), p.name() + ": " + here(p, before) + " -> " + n + " bots" + (AiPopular.fat(p.zones().iterator().next()) ? ", fighters " + here(p, FIGHTERS) + ", groups " + here(p, PACKS) + ", by zone " + p.zones().stream().map(z -> z + ":" + now.getOrDefault(z, 0)).toList() : ""));
				if (p.mystics())
				{
					check((here(p, FIGHTERS) * 2) < n, p.name() + ": most are mystics, fighters " + here(p, FIGHTERS) + " of " + n);
				}
				if (Set.of("Orc Barracks", "Partisan's Hideaway").contains(p.name()))
				{
					check((here(p, FIGHTERS) * 5) >= (n * 3), p.name() + ": fighters are 60% and more");
					check(here(p, LONE_MAGES) == 0, p.name() + ": no lone mystic");
					check(p.zones().stream().filter(z -> now.getOrDefault(z, 0) > 0).count() >= 3, p.name() + ": the groups are spread over the zones");
					check(p.zones().stream().allMatch(z -> (now.getOrDefault(z, 0) * 2) <= MOBS.get(z)), p.name() + ": two monsters a bot at least in every zone");
				}
			}
		}
	}

	static void walking()
	{
		System.out.println("--- no gatekeeper takes the bot");
		check((AiJourney.budget(AiJourney.NO_TELEPORT) < 0) && (AiJourney.budget(0) == 0) && (AiJourney.budget(-20_000) == 0), "the budget: walking only is not adena 0, a negative adena stays 0");
		int flew = 0;
		int far = 0;
		for (AiData.Town t : AiData.getTowns())
		{
			for (int level : new int[]{12, 25, 30, 45, 60, 75})
			{
				final AiRoutes.Field f = AiRoutes.field(t.x(), t.y(), t.z(), level);
				flew += AiJourney.reach(f, AiJourney.budget(0), null).arrivals().size() > 1 ? 1 : 0;
				far += AiJourney.reach(f, AiJourney.budget(AiJourney.NO_TELEPORT), null).arrivals().size() - 1;
				final AiData.Zone z = AiRoutes.chooseZone(level, t.x(), t.y(), t.z(), Set.of(), Set.of(), AiJourney.NO_TELEPORT);
				final AiData.Zone e = AiRoutes.easierZone(level, t.x(), t.y(), t.z(), Set.of(), true, 0, false);
				for (AiData.Zone c : new AiData.Zone[]{z, e})
				{
					if ((c != null) && !java.util.Arrays.stream(c.spots()).anyMatch(s -> f.cost(s[0], s[1], s[2]) < Double.MAX_VALUE))
					{
						far++;
					}
				}
			}
		}
		check(flew > 0, "adena 0 still flies between towns for free (" + flew + " starts)");
		check(far == 0, "walking only: no teleport, every zone chosen has a road on foot (" + far + " wrong)");
	}

	static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final String hunt = Files.readString(src.resolve("AiHunt.java")).replace("\r\n", "\n");
		check(broken(hunt) == 0, "AiHunt: the rules hold");
		check(hunt.contains("AiPopular.population(bots.size());"), "AiHunt tells how many bots there are");
		for (String[] s : new String[][]{{"if (tried && !walksOnly(player)", "if (!walksOnly(player)"}, {"spot of the zone has a way from here\", !_failedSpots.isEmpty()", "spot of the zone has a way from here\", true"}, {"aggroLevels, floor, listFloor, popular(player));", "aggroLevels, floor);"}, {"? AiJourney.NO_TELEPORT :", "? 0 :"}})
		{
			final String copy = hunt.replace(s[0], s[1]);
			check(!copy.equals(hunt) && (broken(copy) > 0), "spoiled (" + s[1] + ") - caught");
		}
		final String group = Files.readString(src.resolve("AiGroup.java")).replace("\r\n", "\n");
		for (String s : new String[]{"if (members.size() >= placeMax(owner))", "getMemberCount() >= placeMax(p))", "if ((place != null) && place.gathers())", "lacks(op) == null", "final String wants = lacks(p);", "_gather = !p.isInParty() || leadsHunt() ? _bot.getHunt().gatherPlace(p) : null;"})
		{
			check(group.contains(s), "AiGroup: " + s);
		}
		final int gate = group.indexOf("if (professionCalls(p) || (farmHold(now) != null))"); // ADR-1006: the same gate holds a bot on its hunt for an item.
		check((gate > 0) && (gate < group.indexOf("AiSignsCrew.wish(_bot, p)")) && group.substring(gate, gate + 500).contains("BOARD.remove(key(_bot.getName()));"), "a bot busy with its profession neither calls nor joins, a crew too");
		check(Files.readString(src.resolve("AiSignsCrew.java")).replace("\r\n", "\n").contains("long now, String how)\n	{\n		if (bot.getQuest().professionFocus())"), "... and signs up for no crew");
		check(hunt.contains("System.currentTimeMillis() - _chosenAt) || gathered(player, zone);"), "a gathered party chooses its place");
		check(Files.readString(src.resolve("AiMove.java")).contains("<= ROAD_ADVANCE) && passes("), "AiMove.roadStep asks passes");
	}

	static int broken(String hunt)
	{
		int out = 0;
		for (String s : new String[]{"if (tried && !walksOnly(player) && !AiGoalRoads.hasAny(zone.spots()))", "\"no spot of the zone has a way from here\", !_failedSpots.isEmpty());", "travelAdena(player), crowd(player), aggroLevels, floor, listFloor, popular(player));", "return walksOnly(player) ? AiJourney.NO_TELEPORT : player.getAdena();", "excluded, inTown, floor, !walksOnly(player));", "travelAdena(player), this::excludedZones", "return (player.getKarma() > 0) || (System.currentTimeMillis() < _noGkUntil);"})
		{
			out += hunt.contains(s) ? 0 : 1;
		}
		return out;
	}

	/** Tanor Canyon - Execution Grounds (kb\\routes.json): ticks of a walking bot, the core stops it where the geodata does. */
	static void road(String geodata, String datapack)
	{
		System.out.println("--- the mountain road on the geodata");
		ServerConfig.DATAPACK_ROOT = new File(datapack);
		GeoEngineConfig.GEODATA_PATH = Path.of(geodata);
		GeoEngineConfig.PATHFINDING = 2;
		GeoEngineConfig.PATHFIND_BUFFERS = "100x6;128x6;192x6;256x4;320x4;384x4;500x2";
		final int[][] pts = {{60376, 164296, -2872}, {58968, 162888, -2840}, {57560, 161480, -2648}, {57160, 161240, -2472}, {55752, 159832, -1416}, {54600, 158952, -1144}, {53144, 157608, -1080}, {51688, 156664, -1800}, {50008, 155592, -2752}, {48600, 154184, -2728}, {47112, 152856, -2752}};
		int before = 0;
		int now = 0;
		for (int step = 60; step <= 180; step += 5)
		{
			before += walk(pts, step, false) ? 1 : 0;
			now += walk(pts, step, true) ? 1 : 0;
		}
		check(before < 25, "the old rule (350 before the point is enough) gets stuck: " + before + " of 25 walks arrive");
		check(now == 25, "the new rule: " + now + " of 25 walks arrive");
	}

	static boolean walk(int[][] pts, int step, boolean rule)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		int x = pts[0][0];
		int y = pts[0][1];
		int z = pts[0][2];
		int i = 1;
		boolean walking = false;
		for (int tick = 0; tick < 2000; tick++)
		{
			while ((i < pts.length) && (Math.hypot(pts[i][0] - x, pts[i][1] - y) <= AiMove.ROAD_ADVANCE) && (!rule || AiMove.passes(x, y, z, pts[i], (i + 1) < pts.length ? pts[i + 1] : null, walking, 0)))
			{
				i++;
			}
			if (i >= pts.length)
			{
				return true;
			}
			// The core checks the way once, when the order is given, and then moves the bot along the line; AiMove orders again at the end or near a point.
			final Location to = geo.getValidLocation(x, y, z, pts[i][0], pts[i][1], pts[i][2], 0);
			final double d = Math.hypot(to.getX() - x, to.getY() - y);
			if (d < 2)
			{
				if (rule)
				{
					System.out.println("       stopped at " + x + "," + y + "," + z + " before point " + i + ", step " + step);
				}
				return false;
			}
			double gone = 0;
			final int fx = x;
			final int fy = y;
			final int fz = z;
			do
			{
				walking = true;
				gone = Math.min(d, gone + step);
				x = (int) Math.round(fx + (((to.getX() - fx) * gone) / d));
				y = (int) Math.round(fy + (((to.getY() - fy) * gone) / d));
				z = geo.getHeight(x, y, (int) (fz + (((to.getZ() - fz) * gone) / d)));
			}
			while ((gone < d) && ((Math.hypot(pts[i][0] - x, pts[i][1] - y) > AiMove.ROAD_ADVANCE) || (rule && !AiMove.passes(x, y, z, pts[i], (i + 1) < pts.length ? pts[i + 1] : null, true, 0))));
			walking = gone < d;
		}
		return false;
	}
}
