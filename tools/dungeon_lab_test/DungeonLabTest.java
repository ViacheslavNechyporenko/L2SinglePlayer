package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * ADR-0143 harness (owner quiz 25.12): the dungeon lab - the names, the record and its two files, the timeline, the paths, the chat
 * bridge, and the places of the source that must ask the lab. No game, no database, no KB: only the logic files of the family
 * (AiDungeonLabState, AiDungeonLabLog, AiDungeonLabApi) run; the bodies are read as text. Runs from an empty folder of its own; the
 * project root is the argument.
 */
public class DungeonLabTest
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
			System.out.println("FAIL: " + what);
		}
	}

	private static String src(Path root, String file) throws Exception
	{
		return Files.readString(root.resolve("src").resolve("aibots").resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** ADR-1001: the plan of the dungeons - the datapack's spawn territories read as rooms. */
	private static void plan(Path root) throws Exception
	{
		final String xml = "<list>\n<spawn zone=\"b_room\">\n<territory minZ=\"-5121\" maxZ=\"-4971\">\n<node x=\"0\" y=\"0\" />\n<node x=\"1000\" y=\"0\" />\n<node x=\"1000\" y=\"400\" />\n<node x=\"0\" y=\"400\" />\n</territory>\n<npc id=\"21208\" count=\"2\" respawnDelay=\"139\" /> <!-- Hallowed Watchman -->\n<npc id=\"21209\" count=\"3\" respawnDelay=\"139\" />\n</spawn>\n<spawn zone=\"a_room\">\n<territory minZ=\"-100\" maxZ=\"100\">\n<node x=\"5000\" y=\"5000\" />\n<node x=\"5600\" y=\"5000\" />\n<node x=\"5300\" y=\"5600\" />\n</territory>\n<npc id=\"1\" count=\"1\" />\n</spawn>\n<spawn zone=\"no_npc\"><territory minZ=\"0\" maxZ=\"1\"><node x=\"1\" y=\"1\" /><node x=\"2\" y=\"1\" /><node x=\"2\" y=\"2\" /></territory></spawn>\n</list>";
		final List<AiDungeonPlan.Area> areas = AiDungeonPlan.parse(xml);
		check((areas.size() == 2) && "a_room".equals(areas.get(0).name()) && "b_room".equals(areas.get(1).name()), "a spawn territory with monsters is a room, in the order of the names; one without monsters is none");
		final AiDungeonPlan.Area b = areas.get(1);
		check((b.x() == 500) && (b.y() == 200) && (b.z() == -5046) && (b.minZ() == -5121) && (b.maxZ() == -4971) && (b.monsters() == 5) && (b.npcs()[1][0] == 21209), "its middle, heights and monsters");
		check(b.reach() == 539, "its reach - the farthest corner from the middle");
		final int[] o = b.outline();
		check((o.length == 8) && AiDungeonPlan.inside(o, 950, 380) && !AiDungeonPlan.inside(o, 1001, 200) && !AiDungeonPlan.inside(o, 500, -1), "a point is inside the outline or not - a corner of a long room is inside, a step out is not");
		check(AiDungeonPlan.near(o, 1100, 200, 150) && AiDungeonPlan.near(o, 500, -150, 150) && !AiDungeonPlan.near(o, 1151, 200, 150) && !AiDungeonPlan.near(o, 1120, 520, 150), "a monster a step over the border is still the room's, farther - not");
		check(!AiDungeonPlan.inside(null, 0, 0) && !AiDungeonPlan.near(new int[4], 0, 0, 150), "no outline holds nothing");
		final Path dir = root.resolve("server/game/data/spawns/Catacombs");
		if (Files.isDirectory(dir))
		{
			final java.util.Map<String, List<AiDungeonPlan.Area>> plan = AiDungeonPlan.read(dir);
			int rooms = 0;
			for (List<AiDungeonPlan.Area> l : plan.values())
			{
				rooms += l.size();
			}
			check((plan.size() == 14) && (rooms == 429), "the server's files give the 14 dungeons and 429 rooms: " + plan.size() + " / " + rooms);
			check(plan.containsKey("Necropolis of Sacrifice") && (plan.get("Necropolis of Sacrifice").size() == 38), "Necropolis of Sacrifice has 38 rooms");
		}
		else
		{
			System.out.println("  skip  the server's spawn files are not here: " + dir);
		}
		check(AiDungeonPlan.read(root.resolve("no_such_folder")).isEmpty(), "no files - an empty plan, no error");
		// Owner 28.12: "everybody of the level may go there, but not all of them at once".
		check((AiDungeonPlan.seats(38) == 76) && !AiDungeonPlan.full(75, 38) && AiDungeonPlan.full(76, 38) && AiDungeonPlan.full(90, 38), "a dungeon takes two bots per room - then it is full");
		check(!AiDungeonPlan.full(0, 0) && !AiDungeonPlan.full(500, 0), "a dungeon without a plan is never full");
		has(root, "AiSignsParty.java", "(d != null) && AiSignsRules.hasSeat(d))");
		has(root, "AiSignsRules.java", "return !AiDungeonPlan.full(inside(d), AiDungeonPlan.areas(d.name()).size());");
		has(root, "AiHunt.java", "zone.near(m.getX(), m.getY(), AiRoutes.IN_SPOT + 400) || dungeonRoom(zone, m))");
		has(root, "AiHunt.java", "return (zone == _dungeonZone) && (_dungeonUntil > 0) && AiDungeonPlan.room(m.getX(), m.getY(), m.getZ());");
		has(root, "AiMap.java", "case \"/api/dungeons\" -> AiMapDungeons.json();");
		// Owner 28.12: "let the points they make be shown ... the one I fixed they must not change".
		has(root, "AiDungeonLabDrive.java", "AiDungeonLabState.setFound(campKey(g, to), w.camp);");
		has(root, "AiDungeonLabDrive.java", "final int[] mark = (r == null) || !w.corridor ? null : AiDungeonLabState.camp(campKey(g, r));");
		has(root, "AiMapDungeons.java", "final int[] camp = fixed != null ? fixed : AiDungeonLabState.found(r.id());");
		has(root, "AiMap.java", "final byte[] png = AiMapDungeons.plan(q.get(\"name\"));");
		hasNot(root, "AiMapDungeons.java", "putRoom(");
	}

	private static void has(Path root, String file, String text) throws Exception
	{
		check(src(root, file).contains(text), file + " lacks: " + text);
	}

	private static void hasNot(Path root, String file, String text) throws Exception
	{
		check(!src(root, file).contains(text), file + " must not have: " + text);
	}

	private static boolean json(String s)
	{
		try
		{
			return AiData.parseJson(s) instanceof Map<?, ?>;
		}
		catch (RuntimeException e)
		{
			return false;
		}
	}

	private static Map<?, ?> obj(String s)
	{
		return (Map<?, ?>) AiData.parseJson(s);
	}

	private static Object body(String s)
	{
		return AiData.parseJson(s);
	}

	private static void fresh() throws Exception
	{
		Files.deleteIfExists(AiDungeonLabState.labFile);
		Files.deleteIfExists(AiDungeonLabState.roomsFile);
		AiDungeonLabState.load();
		AiDungeonLabLog.reset();
	}

	public static void main(String[] args) throws Exception
	{
		final Path root = Path.of(args[0]);
		AiDungeonLabState.labFile = Path.of("dungeon_lab.json");
		AiDungeonLabState.roomsFile = Path.of("dungeon_rooms.json");
		AiDungeonLabLog.file = Path.of("dungeon_lab.log");
		Files.deleteIfExists(AiDungeonLabLog.file);
		names();
		bots();
		groups();
		rooms();
		files();
		timeline();
		bridge();
		paths();
		tactics();
		wiring(root);
		System.out.println(_bad == 0 ? "DUNGEON LAB TEST ALL OK (" + _ok + ")" : "DUNGEON LAB TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
		System.exit(_bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- names

	private static void names() throws Exception
	{
		fresh();
		check(AiDungeonLabState.nameOf(1, "BISHOP").equals("Dl1Bishop"), "name of a bishop");
		check(AiDungeonLabState.nameOf(12, "ELEMENTAL_SUMMONER").equals("Dl12ElementalSu"), "a long class word is cut: " + AiDungeonLabState.nameOf(12, "ELEMENTAL_SUMMONER"));
		check(AiDungeonLabState.nameOf(999, "SHILLIEN_TEMPLAR").length() <= 16, "a name fits 16 signs");
		check(AiBot.isValidName(AiDungeonLabState.nameOf(999, "SHILLIEN_TEMPLAR")), "a lab name is a valid character name");
		check(AiDungeonLabState.nameOf(3, null).equals("Dl3Bot"), "no class word");
		check(AiDungeonLabState.labName("Dl1Bishop") && AiDungeonLabState.labName("Dl999A"), "the pattern takes lab names");
		check(!AiDungeonLabState.labName("Dlana") && !AiDungeonLabState.labName("Dl1") && !AiDungeonLabState.labName("Dl1bishop") && !AiDungeonLabState.labName("Ql1Bishop") && !AiDungeonLabState.labName(null), "the pattern refuses the names of the world");
		check(!AiDungeonLabState.is("Dl1Bishop"), "a name of the pattern the lab did not give is not the lab's");
		final StringBuilder why = new StringBuilder();
		final AiDungeonLabState.Spec s = AiDungeonLabState.add(16, "BISHOP", 40, -1, 0, 1, Map.of(), why);
		check((s != null) && AiDungeonLabState.is(s.name()) && AiDungeonLabState.is(s.name().toLowerCase()) && AiDungeonLabState.is(s.name().toUpperCase()), "a given name is the lab's, case ignored");
		check(!AiDungeonLabState.is("Bishop") && !AiDungeonLabState.is("") && !AiDungeonLabState.is(null) && !AiDungeonLabState.is("-"), "other names are not");
		AiDungeonLabState.retire(s.name());
		check(AiDungeonLabState.is(s.name()) && (AiDungeonLabState.bot(s.name()) == null) && AiDungeonLabState.toDelete().contains(s.name()), "a retired name stays the lab's until its character is deleted");
		AiDungeonLabState.deleted(s.name());
		check(!AiDungeonLabState.is(s.name()) && AiDungeonLabState.toDelete().isEmpty(), "a deleted name is free");
	}

	// ---------------------------------------------------------------- bots

	private static void bots() throws Exception
	{
		fresh();
		final StringBuilder why = new StringBuilder();
		check(AiDungeonLabState.add(16, "BISHOP", 0, -1, 0, 1, Map.of(), why) == null, "level 0 refused");
		check(AiDungeonLabState.add(16, "BISHOP", 81, -1, 0, 1, Map.of(), why) == null, "level 81 refused");
		check(AiDungeonLabState.add(16, "BISHOP", 40, -1, 0, 0, Map.of(), why) == null, "group 0 refused");
		check(AiDungeonLabState.add(16, "BISHOP", 40, -1, 0, AiDungeonLabState.MAX_GROUPS + 1, Map.of(), why) == null, "group 10 refused");
		final AiDungeonLabState.Spec a = AiDungeonLabState.add(16, "BISHOP", 40, 9, 99, 1, Map.of(3031, 500), why);
		check((a != null) && (a.grade() == 5) && (a.enchant() == 16) && (a.supplies().get(3031) == 500), "grade and enchant are clamped, supplies kept");
		for (int i = 1; i < AiDungeonLabState.GROUP_SIZE; i++)
		{
			check(AiDungeonLabState.add(2, "GLADIATOR", 40, -1, 0, 1, Map.of(), why) != null, "member " + i + " of group 1");
		}
		why.setLength(0);
		check((AiDungeonLabState.add(2, "GLADIATOR", 40, -1, 0, 1, Map.of(), why) == null) && why.toString().contains("full"), "the tenth of a group is refused: " + why);
		check(AiDungeonLabState.members(1).size() == AiDungeonLabState.GROUP_SIZE, "nine in the group");
		final Set<String> names = new java.util.HashSet<>();
		AiDungeonLabState.bots().forEach(s -> names.add(s.name()));
		check(names.size() == AiDungeonLabState.GROUP_SIZE, "every name is its own");
		check(AiDungeonLabState.regroup(a.name(), 2) == null, "a bot moves to group 2");
		check((AiDungeonLabState.bot(a.name()).group() == 2) && (AiDungeonLabState.members(1).size() == 8) && (AiDungeonLabState.group(2) != null), "the move is seen");
		check(AiDungeonLabState.regroup("Nobody", 2) != null, "nobody to move");
		check(AiDungeonLabState.regroup(a.name(), 0) != null, "no group 0");
		for (int g = 2; AiDungeonLabState.bots().size() < AiDungeonLabState.MAX_BOTS; g = (g % AiDungeonLabState.MAX_GROUPS) + 1)
		{
			if (AiDungeonLabState.members(g).size() < AiDungeonLabState.GROUP_SIZE)
			{
				AiDungeonLabState.add(2, "GLADIATOR", 40, -1, 0, g, Map.of(), why);
			}
		}
		why.setLength(0);
		check((AiDungeonLabState.add(2, "GLADIATOR", 40, -1, 0, 9, Map.of(), why) == null) && why.toString().contains("at most"), "the lab's limit of bots: " + why);
	}

	// ---------------------------------------------------------------- groups

	private static void groups() throws Exception
	{
		fresh();
		final StringBuilder why = new StringBuilder();
		final AiDungeonLabState.Spec a = AiDungeonLabState.add(46, "DESTROYER", 45, -1, 0, 1, Map.of(), why);
		final AiDungeonLabState.Spec b = AiDungeonLabState.add(16, "BISHOP", 45, -1, 0, 2, Map.of(), why);
		final String r1 = AiDungeonLabState.putRoom("", "Catacomb", "Hall 1", 100, 200, -5000, 700, "four guards", "Guard Lv 40 x4");
		final String r2 = AiDungeonLabState.putRoom("", "Catacomb", "Hall 2", 2100, 200, -5000, 0, "", "");
		AiDungeonLabState.Group g = AiDungeonLabState.group(1);
		check((g != null) && (g.mode == AiDungeonLabState.Mode.HOLD) && (g.param("emptySec") == 20) && (g.param("flee") == 1) && (g.param("radius") == 0), "a new group stands, its numbers are the defaults");
		check(AiDungeonLabState.setGroup(1, "Catacomb", new int[]
		{
			1,
			2,
			3
		}, AiDungeonLabState.Mode.SWEEP, List.of(r1, r2), Map.of("emptySec", 5, "flee", 0), null) == null, "a group is set");
		g = AiDungeonLabState.group(1);
		check(g.dungeon.equals("Catacomb") && (g.start[2] == 3) && (g.mode == AiDungeonLabState.Mode.SWEEP) && g.rooms.equals(List.of(r1, r2)) && (g.param("emptySec") == 5) && (g.param("flee") == 0) && (g.param("trainSize") == 6), "what was set is read back, the rest stays default");
		check(AiDungeonLabState.setGroup(1, null, null, null, List.of("nowhere"), null, null) != null, "an unknown room is refused");
		check(AiDungeonLabState.setGroup(1, null, null, null, null, Map.of("emptySec", 1), null) != null, "a number below its range is refused");
		check(AiDungeonLabState.setGroup(1, null, null, null, null, Map.of("speed", 1), null) != null, "an unknown number is refused");
		check(AiDungeonLabState.setGroup(1, null, null, null, null, null, b.name()) != null, "a puller of another group is refused");
		check(AiDungeonLabState.setGroup(1, null, null, AiDungeonLabState.Mode.TRAIN, null, null, a.name()) == null, "a puller of the group is taken");
		check(AiDungeonLabState.group(1).rooms.equals(List.of(r1, r2)) && AiDungeonLabState.group(1).dungeon.equals("Catacomb"), "null fields stay");
		check(AiDungeonLabState.setGroup(0, null, null, null, null, null, null) != null, "no group 0");
		AiDungeonLabState.progress(1, 1, 77, "PULL", 88);
		g = AiDungeonLabState.group(1);
		check((g.roomAt == 1) && (g.emptySince == 77) && g.phase.equals("PULL") && (g.phaseSince == 88), "the driver's notes are kept");
		g.roomAt = 5;
		check(AiDungeonLabState.group(1).roomAt == 1, "a reader gets a copy");
		AiDungeonLabState.setGroup(1, null, null, AiDungeonLabState.Mode.ROOM, null, null, null);
		g = AiDungeonLabState.group(1);
		check((g.roomAt == 0) && g.phase.isEmpty(), "a new behaviour begins from the first room");
		check(json(AiDungeonLabState.groupJson(g)) && obj(AiDungeonLabState.groupJson(g)).get("mode").equals("ROOM"), "a group is valid JSON");
		check(AiDungeonLabState.PARAMS.keySet().equals(Set.of("radius", "emptySec", "trainSize", "trainSec", "pullerHp", "waitHp", "waitMp", "flee")), "the numbers of a behaviour: " + AiDungeonLabState.PARAMS.keySet());
		for (Map.Entry<String, int[]> e : AiDungeonLabState.PARAMS.entrySet())
		{
			check((e.getValue()[1] <= e.getValue()[0]) && (e.getValue()[0] <= e.getValue()[2]), "the default of " + e.getKey() + " is inside its range");
		}
	}

	// ---------------------------------------------------------------- rooms

	private static void rooms() throws Exception
	{
		fresh();
		check(AiDungeonLabState.roomId("Hall 1", Set.of()).equals("hall_1"), "an id from a name");
		check(AiDungeonLabState.roomId("Зал у входа", Set.of()).equals("room"), "a Russian name gives the word room");
		check(AiDungeonLabState.roomId("Hall 1", Set.of("hall_1", "hall_1_2")).equals("hall_1_3"), "a taken id gets a number");
		// The review of 29.12 (third look), owner: the rooms the live walk makes for itself live in memory, the file is the owner's.
		AiDungeonLabState.memoryOnly(true);
		final String mem = AiDungeonLabState.putRoom("", "Catacomb", "Walk room", 900, 900, -5000, 300, "from the core's spawns", "");
		AiDungeonLabState.memoryOnly(false);
		AiLateWrite.flush();
		check(!mem.startsWith("!") && AiDungeonLabState.inMemoryOnly(mem) && AiDungeonLabState.rooms().stream().anyMatch(r -> r.id().equals(mem)), "a room of the live walk is known to the driver");
		check(!AiDungeonLabState.roomsJson().contains(mem) && !Files.exists(AiDungeonLabState.roomsFile), "review 29.12 (3): a room of the live walk is not in the lab's file nor on its page, and the file is not written for it");
		AiDungeonLabState.putRoom(mem, "", "Walk room (mine)", 0, 0, 0, 0, "", "");
		AiLateWrite.flush();
		check(!AiDungeonLabState.inMemoryOnly(mem) && AiDungeonLabState.roomsJson().contains(mem), "review 29.12 (3): the owner changes it on the page - it is his now, and in the file");
		AiDungeonLabState.dropRoom(mem);
		Files.deleteIfExists(AiDungeonLabState.roomsFile);
		final String id = AiDungeonLabState.putRoom("", "Catacomb", "Hall 1", 100, 200, -5000, 0, "note", "mobs");
		AiDungeonLabState.Room r = AiDungeonLabState.room(id);
		check(id.equals("hall_1") && (r.radius() == 700) && (r.x() == 100) && r.note().equals("note"), "a new room, the default radius");
		check(AiDungeonLabState.putRoom(id, "", "", 0, 0, 0, 5000, "other", null).equals(id), "a room is changed");
		r = AiDungeonLabState.room(id);
		check((r.radius() == 3000) && (r.x() == 100) && r.note().equals("other") && r.mobs().equals("mobs") && r.name().equals("Hall 1") && r.dungeon().equals("Catacomb"), "the radius is clamped, empty fields stay");
		AiDungeonLabState.putRoom(id, "", "", 7, 8, 9, 0, null, null);
		r = AiDungeonLabState.room(id);
		check((r.x() == 7) && (r.z() == 9) && (r.radius() == 3000) && r.note().equals("other"), "a new point keeps the rest");
		check(AiDungeonLabState.putRoom("nowhere", "", "", 0, 0, 0, 0, null, null).startsWith("!"), "an unknown id is refused");
		final StringBuilder why = new StringBuilder();
		AiDungeonLabState.add(2, "GLADIATOR", 40, -1, 0, 1, Map.of(), why);
		AiDungeonLabState.setGroup(1, null, null, null, List.of(id), null, null);
		check(AiDungeonLabState.dropRoom(id) && (AiDungeonLabState.room(id) == null) && AiDungeonLabState.group(1).rooms.isEmpty(), "a deleted room leaves the groups");
		check(!AiDungeonLabState.dropRoom(id), "nothing to delete twice");
	}

	// ---------------------------------------------------------------- ADR-1001: the rules of AUTO, the pull points, the report

	private static void tactics() throws Exception
	{
		fresh();
		// Owner 26.12, confirmed 27.12: up to three pull to a corridor, more clear the room where they stand.
		check(AiDungeonLabTactic.corridor(1) && AiDungeonLabTactic.corridor(3) && !AiDungeonLabTactic.corridor(4) && !AiDungeonLabTactic.corridor(9), "up to three pull to a point, four and more do not");
		// Instruction 4: 1 / 2 / 3 / 4 monsters with 1 / 2-3 / 4-5 / 6+ members.
		check((AiDungeonLabTactic.packSize(1) == 1) && (AiDungeonLabTactic.packSize(2) == 2) && (AiDungeonLabTactic.packSize(3) == 2) && (AiDungeonLabTactic.packSize(4) == 3) && (AiDungeonLabTactic.packSize(5) == 3) && (AiDungeonLabTactic.packSize(6) == 4) && (AiDungeonLabTactic.packSize(9) == 4), "the size of a pull by the members");
		check(AiDungeonLabTactic.roomLevel("Gigant Slave Lv 21 x3, Hallowed Seer Lv 22 aggr x1, Hallowed Watchman Lv 20 x1, Lith Scout Lv 21 x1") == 21, "the level of a room by the counts");
		check(AiDungeonLabTactic.roomLevel("Monster Lv 28, Other Lv 30") == 29, "a room without counts - one of each");
		check((AiDungeonLabTactic.roomLevel("") == 0) && (AiDungeonLabTactic.roomLevel(null) == 0) && (AiDungeonLabTactic.roomLevel("from the spawn map: Gigant Slave") == 0), "no level written - 0");
		// Quiz 28.12: from 3 below to 2 above the group's level; a group of more than three - to 4 above.
		check(AiDungeonLabTactic.fits(24, 21, 3) && !AiDungeonLabTactic.fits(24, 20, 3) && AiDungeonLabTactic.fits(24, 26, 3) && !AiDungeonLabTactic.fits(24, 27, 3), "a small group: -3 .. +2");
		check(AiDungeonLabTactic.fits(24, 28, 4) && !AiDungeonLabTactic.fits(24, 29, 4) && AiDungeonLabTactic.fits(24, 21, 6) && !AiDungeonLabTactic.fits(24, 20, 6), "a big group: -3 .. +4");
		check(AiDungeonLabTactic.fits(24, 0, 1) && AiDungeonLabTactic.fits(60, 0, 9), "a room of an unknown level fits");
		final int[] levels =
		{
			21,
			21,
			25,
			0,
			29,
			25
		};
		check(AiDungeonLabTactic.nextFit(levels, 0, 22, 3) == 0, "the first room of the level");
		check(AiDungeonLabTactic.nextFit(levels, 0, 26, 3) == 2, "a grown group passes the weak rooms by");
		check(AiDungeonLabTactic.nextFit(levels, 3, 26, 3) == 3, "an unknown room is not passed by");
		check(AiDungeonLabTactic.nextFit(levels, 4, 26, 3) == 5, "a room too strong is passed by, the next one fits");
		check(AiDungeonLabTactic.nextFit(levels, 4, 26, 4) == 4, "a big group takes the stronger room");
		check((AiDungeonLabTactic.nextFit(levels, 6, 26, 3) == -1) && (AiDungeonLabTactic.nextFit(levels, -5, 22, 3) == 0), "past the end - none; forward only from the start");
		check(AiDungeonLabTactic.end(levels, 6, 26, 3) == AiDungeonLabTactic.End.PATH, "the list is walked to its end");
		check(AiDungeonLabTactic.end(new int[]
		{
			21,
			22
		}, 0, 30, 3) == AiDungeonLabTactic.End.OUTGREW, "every room is too weak - the group outgrew the dungeon");
		check(AiDungeonLabTactic.end(new int[]
		{
			21,
			40
		}, 1, 22, 3) == AiDungeonLabTactic.End.STRONG, "the rooms left are too strong");
		check(AiDungeonLabTactic.end(new int[0], 0, 22, 3) == AiDungeonLabTactic.End.NO_ROOMS, "no rooms at all");
		// Quiz 28.12: mana by the last pull and a quarter on top; fighters for half of the group - only the healer, below 30 %.
		check((AiDungeonLabTactic.manaNeed(-1, 40) == 40) && (AiDungeonLabTactic.manaNeed(20, 40) == 25) && (AiDungeonLabTactic.manaNeed(0, 40) == 0) && (AiDungeonLabTactic.manaNeed(90, 40) == AiDungeonLabTactic.MP_NEED_MAX), "the mana a caster needs for the next pull");
		check(!AiDungeonLabTactic.waitsMana(2, 3, false, false, 0, 40), "a fighter is never waited for with its mana");
		check(AiDungeonLabTactic.waitsMana(2, 4, true, true, 29, 80) && !AiDungeonLabTactic.waitsMana(2, 4, true, true, 30, 80), "fighters for half: the healer below 30 %");
		check(!AiDungeonLabTactic.waitsMana(2, 4, true, false, 5, 80), "fighters for half: a mage's mana is not waited for");
		check(AiDungeonLabTactic.waitsMana(1, 3, true, false, 50, 60) && !AiDungeonLabTactic.waitsMana(1, 3, true, false, 60, 60) && AiDungeonLabTactic.waitsMana(0, 1, true, true, 39, 40), "casters are the most: everybody by its own need");
		// Instruction 4: the melee fighter pulls; no fighter, or alone - it pulls itself.
		check(AiDungeonLabTactic.puller(List.of("HEALER", "WARRIOR", "TANK"), 0) == 2, "a tank pulls first");
		check(AiDungeonLabTactic.puller(List.of("NUKER", "DAGGER", "WARRIOR"), 0) == 2, "then a warrior");
		check(AiDungeonLabTactic.puller(List.of("NUKER", "DAGGER", "HEALER"), 0) == 1, "then a dagger");
		check((AiDungeonLabTactic.puller(List.of("BUFFER", "HEALER"), 1) == 1) && (AiDungeonLabTactic.puller(List.of("BUFFER", "HEALER"), -1) == 0) && (AiDungeonLabTactic.puller(List.of("ARCHER"), 5) == 0), "no fighter and no mage - the leader, else the first");
		check((AiDungeonLabTactic.puller(List.of("HEALER", "NUKER", "ARCHER"), 0) == 2) && (AiDungeonLabTactic.puller(List.of("HEALER", "SUMMONER", "NUKER"), 0) == 2) && (AiDungeonLabTactic.puller(List.of("HEALER", "SUMMONER"), 0) == 1), "owner 29.12: an archer before a caster; with no fighter - a mage, then a summoner, a support last");
		check(AiDungeonLabTactic.puller(List.of(), 0) == -1, "nobody alive - nobody pulls");
		// Owner 26.12, 27.12: "to the start" as a fan - nobody inside another.
		final Set<String> places = new java.util.HashSet<>();
		double nearest = Double.MAX_VALUE;
		for (int i = 0; i < AiDungeonLabState.GROUP_SIZE; i++)
		{
			final int[] a = AiDungeonLabTactic.fan(i);
			places.add(a[0] + ":" + a[1]);
			for (int k = 0; k < i; k++)
			{
				final int[] b = AiDungeonLabTactic.fan(k);
				nearest = Math.min(nearest, Math.hypot(a[0] - b[0], a[1] - b[1]));
			}
		}
		check((AiDungeonLabTactic.fan(0)[0] == 0) && (AiDungeonLabTactic.fan(0)[1] == 0) && (places.size() == AiDungeonLabState.GROUP_SIZE) && (nearest >= 80), "the fan of a full group: the first on the point, everybody else apart (the nearest two " + (int) nearest + ")");
		check(Math.hypot(AiDungeonLabTactic.fan(9)[0], AiDungeonLabTactic.fan(9)[1]) > (AiDungeonLabTactic.FAN_STEP * 1.5), "the second ring is farther out");
		// The record: the behaviour, the owner's pull point of a room, the report of a walk - written, read back, deleted with the room.
		final StringBuilder why = new StringBuilder();
		AiDungeonLabState.add(2, "GLADIATOR", 24, -1, 0, 1, Map.of(), why);
		final String r1 = AiDungeonLabState.putRoom("", "Necropolis", "A", 1000, 2000, -5000, 600, "", "Slave Lv 21 x3");
		final String r2 = AiDungeonLabState.putRoom("", "Necropolis", "B", 4000, 2000, -5000, 600, "", "");
		check(AiDungeonLabState.setGroup(1, "Necropolis", null, AiDungeonLabState.Mode.AUTO, List.of(r1, r2), null, null) == null, "AUTO is a behaviour of a group, without a puller");
		check((AiDungeonLabState.camp(r1) == null) && (AiDungeonLabState.setCamp(r1, new int[]
		{
			1500,
			2900,
			-5010
		}) == null) && (AiDungeonLabState.camp(r1)[1] == 2900), "the owner's pull point of a room");
		check((AiDungeonLabState.setCamp("nowhere", new int[3]) != null) && (AiDungeonLabState.setCamp(r2, new int[3]) != null) && (AiDungeonLabState.camp(r2) == null), "no room, or a point of zeros - refused");
		// Owner 28.12: the point a group found itself is kept apart from the owner's fixed one and is shown on the map.
		AiDungeonLabState.setFound(r2, new int[]
		{
			4300,
			2100,
			-5001
		});
		AiDungeonLabState.setFound("nowhere", new int[3]);
		check((AiDungeonLabState.found(r2)[0] == 4300) && (AiDungeonLabState.camp(r2) == null) && (AiDungeonLabState.found(r1) == null) && (AiDungeonLabState.found("nowhere") == null), "the point a group found is not the owner's; a room nobody pulled at has none");
		check(AiDungeonLabState.roomsJson().contains("\"found\":[4300,2100,-5001]"), "the found point is in the rooms' file");
		AiDungeonLabState.report(1, "2026-12-28 16:00 AUTO is over: the last room of its level is cleared.");
		check(AiDungeonLabState.group(1).report.startsWith("2026-12-28") && json(AiDungeonLabState.groupJson(AiDungeonLabState.group(1))) && String.valueOf(obj(AiDungeonLabState.groupJson(AiDungeonLabState.group(1))).get("report")).contains("AUTO is over"), "the report of a walk is in the group's JSON");
		check(json(AiDungeonLabState.roomsJson()) && AiDungeonLabState.roomsJson().contains("\"camp\":[1500,2900,-5010]") && (AiDungeonLabState.roomsJson().split("\"camp\"").length == 2), "the pull point is in the rooms' file, only at its room");
		AiDungeonLabState.load();
		check((AiDungeonLabState.camp(r1) != null) && (AiDungeonLabState.camp(r1)[2] == -5010) && (AiDungeonLabState.camp(r2) == null), "the pull point is read back");
		check((AiDungeonLabState.found(r2) != null) && (AiDungeonLabState.found(r2)[1] == 2100), "the found point is read back");
		check(AiDungeonLabState.group(1).report.contains("AUTO is over") && (AiDungeonLabState.group(1).mode == AiDungeonLabState.Mode.HOLD), "the report is read back; after a restart the group holds");
		String out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"id\":\"" + r2 + "\",\"camp\":[4100,2950,-5000]}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (AiDungeonLabState.camp(r2)[0] == 4100) && (AiDungeonLabState.room(r2).x() == 4000), "a pull point over the path leaves the room as it is: " + out);
		out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"id\":\"" + r2 + "\",\"camp\":\"none\"}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (AiDungeonLabState.camp(r2) == null), "\"none\" takes the pull point away: " + out);
		out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"id\":\"" + r2 + "\",\"camp\":\"somewhere\"}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")) && (AiDungeonLabState.camp(r2) == null), "an unknown word for the pull point changes nothing: " + out);
		out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"id\":\"nowhere\",\"camp\":[1,2,3]}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "a pull point of an unknown room is refused: " + out);
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GROUP, true, Map.of(), body("{\"id\":1,\"mode\":\"auto\"}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (AiDungeonLabState.group(1).mode == AiDungeonLabState.Mode.AUTO), "AUTO over the path: " + out);
		check(AiDungeonLabState.dropRoom(r1) && (AiDungeonLabState.camp(r1) == null) && !AiDungeonLabState.roomsJson().contains("\"camp\""), "a deleted room takes its pull point with it");
	}

	// ---------------------------------------------------------------- files

	private static void files() throws Exception
	{
		fresh();
		final StringBuilder why = new StringBuilder();
		final AiDungeonLabState.Spec a = AiDungeonLabState.add(46, "DESTROYER", 45, 2, 3, 1, new TreeMap<>(Map.of(3031, 500, 1061, 7)), why);
		final AiDungeonLabState.Spec gone = AiDungeonLabState.add(16, "BISHOP", 45, -1, 0, 1, Map.of(), why);
		AiDungeonLabState.retire(gone.name());
		final String r1 = AiDungeonLabState.putRoom("", "Catacomb", "Hall \"1\"", 100, 200, -5000, 900, "line one\nline two \\ \"quoted\"", "Guard x4");
		final String r2 = AiDungeonLabState.putRoom("", "Catacomb", "Hall 2", 2100, 200, -5000, 0, "", "");
		AiDungeonLabState.setGroup(1, "Catacomb", new int[]
		{
			11,
			22,
			-33
		}, AiDungeonLabState.Mode.TRAIN, List.of(r1, r2), Map.of("trainSize", 12), a.name());
		final int draft = AiDungeonLabState.draft("pull one by one");
		final int held = AiDungeonLabState.draft("the healer stands behind");
		check(AiDungeonLabState.settle(held, true) && !AiDungeonLabState.settle(999, true), "an instruction is confirmed only by its number");
		check(json(Files.readString(AiDungeonLabState.labFile)) && json(Files.readString(AiDungeonLabState.roomsFile)), "both files are valid JSON");
		check(!Files.exists(Path.of("dungeon_lab.json.tmp")), "no temporary file is left");
		AiDungeonLabState.load();
		final AiDungeonLabState.Spec back = AiDungeonLabState.bot(a.name());
		check((back != null) && (back.classId() == 46) && (back.level() == 45) && (back.grade() == 2) && (back.enchant() == 3) && (back.group() == 1) && back.supplies().equals(Map.of(3031, 500, 1061, 7)), "a bot comes back whole");
		check(AiDungeonLabState.is(gone.name()) && AiDungeonLabState.toDelete().contains(gone.name()) && (AiDungeonLabState.bot(gone.name()) == null), "a name to delete comes back");
		final AiDungeonLabState.Group g = AiDungeonLabState.group(1);
		check(g.dungeon.equals("Catacomb") && (g.start[0] == 11) && (g.start[2] == -33) && g.rooms.equals(List.of(r1, r2)) && (g.param("trainSize") == 12) && g.puller.equals(a.name()), "a group comes back");
		check(g.mode == AiDungeonLabState.Mode.HOLD, "after a restart every group stands");
		final AiDungeonLabState.Room room = AiDungeonLabState.room(r1);
		check((room != null) && room.name().equals("Hall \"1\"") && room.note().equals("line one\nline two \\ \"quoted\"") && (room.radius() == 900) && room.mobs().equals("Guard x4"), "a room comes back with its words");
		final List<AiDungeonLabState.Instruction> ins = AiDungeonLabState.instructions();
		check((ins.size() == 2) && !ins.get(0).confirmed() && ins.get(1).confirmed() && ins.get(0).text().equals("pull one by one"), "the instructions come back, a draft stays a draft");
		check(AiDungeonLabState.draft("next") > held, "the numbers of the instructions go on");
		check(AiDungeonLabState.settle(draft, false) && (AiDungeonLabState.instructions().size() == 2), "a refused draft is gone");
		final AiDungeonLabState.Spec next = AiDungeonLabState.add(2, "GLADIATOR", 40, -1, 0, 1, Map.of(), why);
		check(!next.name().equals(a.name()) && !next.name().equals(gone.name()), "a new name after a restart is not a taken one");
		Files.writeString(AiDungeonLabState.labFile, "{broken");
		Files.writeString(AiDungeonLabState.roomsFile, "[1, 2");
		AiDungeonLabState.load();
		check(AiDungeonLabState.bots().isEmpty() && AiDungeonLabState.rooms().isEmpty(), "broken files are an empty record, no exception");
		Files.writeString(AiDungeonLabState.labFile, "{\"format\":1,\"bots\":[{\"name\":\"Hacker\",\"classId\":1,\"level\":80,\"group\":1},{\"name\":\"Dl5Bishop\",\"classId\":16,\"level\":40,\"group\":77}]}");
		AiDungeonLabState.load();
		check(!AiDungeonLabState.is("Hacker") && AiDungeonLabState.is("Dl5Bishop") && (AiDungeonLabState.bot("Dl5Bishop").group() == AiDungeonLabState.MAX_GROUPS), "a name outside the pattern is not taken from the file, a wrong group is clamped");
	}

	// ---------------------------------------------------------------- timeline

	private static void timeline() throws Exception
	{
		fresh();
		check(AiDungeonLabLog.last() == 0, "a clean timeline");
		final long a = AiDungeonLabLog.add("INTENT", "Dl1Bishop", "HUNT: target");
		final long b = AiDungeonLabLog.add("FACT", "Dl1Bishop", "HP 50%", 1, 2, 3);
		final long c = AiDungeonLabLog.add("MARK", "Owner", "look here\nnow", 4, 5, 6);
		final long d = AiDungeonLabLog.add("OWNER", "Owner", "why did he run");
		final long e = AiDungeonLabLog.add("WHATEVER", "Dl2Gladiator", "odd kind");
		check((a == 1) && (b == 2) && (e == 5) && (AiDungeonLabLog.last() == 5), "the numbers grow by one");
		check(AiDungeonLabLog.since(0, null, null, 100).size() == 5, "everything since 0");
		check(AiDungeonLabLog.since(c, null, null, 100).size() == 2, "after a number");
		check(AiDungeonLabLog.since(0, Set.of("MARK", "OWNER"), null, 100).size() == 2, "by kinds");
		check(AiDungeonLabLog.since(0, null, "dl1bishop", 100).size() == 2, "by a bot, case ignored");
		check(AiDungeonLabLog.since(0, null, null, 2).get(1).seq() == 2, "the oldest first, at most so many");
		check(AiDungeonLabLog.tail(2, null, null).get(0).seq() == 4, "the tail, the oldest first");
		check(AiDungeonLabLog.tail(10, Set.of("FACT"), null).size() == 1, "the tail by kinds");
		check(AiDungeonLabLog.since(0, null, null, 100).get(4).kind().equals("SYS"), "an unknown kind is SYS");
		check(!AiDungeonLabLog.since(0, null, null, 100).get(2).text().contains("\n"), "a line break does not get into a line");
		check(AiDungeonLabLog.kinds("fact, MARK,nonsense").equals(Set.of("FACT", "MARK")) && AiDungeonLabLog.kinds(null).isEmpty(), "the kinds of a query");
		check(AiDungeonLabLog.INBOX.equals(Set.of("MARK", "OWNER")), "what Claude waits for");
		final String json = AiDungeonLabLog.json(AiDungeonLabLog.since(0, null, null, 100));
		check(json(json) && (((Number) obj(json).get("last")).intValue() == 5) && (((List<?>) obj(json).get("entries")).size() == 5), "the answer is valid JSON");
		final AiDungeonLabLog.Entry fact = AiDungeonLabLog.since(1, null, null, 1).get(0);
		check(fact.line().contains("FACT") && fact.line().contains("Dl1Bishop") && fact.line().endsWith("@1,2,3"), "a line of the file: " + fact.line());
		check(!AiDungeonLabLog.since(0, null, null, 1).get(0).line().contains("@"), "no place - no @");
		AiDungeonLabLog.flush();
		final List<String> lines = Files.readAllLines(AiDungeonLabLog.file);
		check(lines.size() == 5, "five lines on the disk: " + lines.size());
		AiDungeonLabLog.flush();
		check(Files.readAllLines(AiDungeonLabLog.file).size() == 5, "a second flush writes nothing twice");
		AiDungeonLabLog.add("SYS", "", "six");
		AiDungeonLabLog.flush();
		check(Files.readAllLines(AiDungeonLabLog.file).size() == 6, "only the new line is added");
		for (int i = 0; i < (AiDungeonLabLog.KEEP + 50); i++)
		{
			AiDungeonLabLog.add("FACT", "Dl1Bishop", "n" + i);
		}
		check(AiDungeonLabLog.since(0, null, null, AiDungeonLabLog.PAGE).size() == AiDungeonLabLog.PAGE, "one answer is a page at most");
		check(AiDungeonLabLog.since(0, null, null, 1).get(0).seq() == ((AiDungeonLabLog.last() - AiDungeonLabLog.KEEP) + 1), "the memory keeps the last " + AiDungeonLabLog.KEEP);
		AiDungeonLabLog.reset();
	}

	// ---------------------------------------------------------------- the chat bridge

	private static void bridge() throws Exception
	{
		fresh();
		check(AiDungeonLabApi.word("-почему он убежал") == AiDungeonLabApi.Word.OWNER, "a word to Claude");
		check(AiDungeonLabApi.word("- new instructions") == AiDungeonLabApi.Word.OWNER, "a word with a space");
		check(AiDungeonLabApi.word("=вот тут он встал") == AiDungeonLabApi.Word.MARK, "a mark");
		check(AiDungeonLabApi.word("=room Hall 1 | four guards") == AiDungeonLabApi.Word.ROOM, "a room");
		check(AiDungeonLabApi.word("=комната Зал") == AiDungeonLabApi.Word.ROOM && (AiDungeonLabApi.word("=komnata") == AiDungeonLabApi.Word.ROOM), "a room in Russian and in translit");
		check(AiDungeonLabApi.word("=roommate is here") == AiDungeonLabApi.Word.MARK, "a word that only begins like room is a mark");
		for (String plain : new String[]
		{
			"=)",
			"=",
			"-",
			"-_-",
			"--",
			"- ",
			"привет",
			"бей Гоблина",
			"1-2",
			"",
			" -text"
		})
		{
			check(AiDungeonLabApi.word(plain) == AiDungeonLabApi.Word.NONE, "ordinary chat: \"" + plain + "\"");
		}
		check(AiDungeonLabApi.word(null) == AiDungeonLabApi.Word.NONE, "no text");
		String[] w = AiDungeonLabApi.roomWords("=room Hall 1 | four guards, pull one | by one");
		check(w[0].equals("Hall 1") && w[1].equals("four guards, pull one | by one"), "the name and the words of a room");
		w = AiDungeonLabApi.roomWords("=room");
		check(w[0].isEmpty() && w[1].isEmpty(), "a room without words");
		w = AiDungeonLabApi.roomWords("=комната Зал у входа");
		check(w[0].equals("Зал у входа") && w[1].isEmpty(), "a room with a name only");
		final boolean[] marked = new boolean[1];
		check(!AiDungeonLabApi.heard(false, "Player", "-hello", 1, 2, 3, () -> marked[0] = true) && (AiDungeonLabLog.last() == 0), "a player who is not a GM is not heard by the lab");
		check(!AiDungeonLabApi.heard(true, "Owner", "бей Гоблина", 1, 2, 3, () -> marked[0] = true) && (AiDungeonLabLog.last() == 0), "a GM's ordinary line goes on to the bots");
		check(AiDungeonLabApi.heard(true, "Owner", "  -почему он убежал  ", 1, 2, 3, () -> marked[0] = true), "a GM's word is the lab's");
		final AiDungeonLabLog.Entry e = AiDungeonLabLog.tail(1, null, null).get(0);
		check(e.kind().equals("OWNER") && e.who().equals("Owner") && e.text().equals("почему он убежал") && (e.x() == 1) && (e.z() == 3) && !marked[0], "the word is in the timeline with his place");
		check(AiDungeonLabApi.heard(true, "Owner", "=вот тут", 1, 2, 3, () -> marked[0] = true) && marked[0], "a mark calls the lab's hands");
		check(AiDungeonLabApi.cut("x".repeat(5000)).length() == AiDungeonLabApi.TEXT_MAX, "a long line is cut");
	}

	// ---------------------------------------------------------------- the paths

	private static void paths() throws Exception
	{
		fresh();
		check(AiDungeonLabApi.handle("/api/quests", false, Map.of(), null) == null, "another family's path is not the lab's");
		check(AiDungeonLabApi.handle("/api/dlab/nothing", true, Map.of(), body("{}")) == null, "an unknown path of the prefix");
		check(AiDungeonLabApi.handle(null, false, null, null) == null, "no path");
		for (String path : AiDungeonLabApi.WRITES)
		{
			final String get = AiDungeonLabApi.handle(path, false, Map.of(), null);
			check((get != null) && get.contains("POST only"), "GET of " + path + " changes nothing");
			final String bad = AiDungeonLabApi.handle(path, true, Map.of(), body("[1]"));
			check((bad != null) && bad.contains("not a JSON object"), "a body that is not an object: " + path);
		}
		for (String path : AiDungeonLabApi.READS)
		{
			check(!AiDungeonLabApi.WRITES.contains(path), path + " only shows");
		}
		check((AiDungeonLabApi.READS.size() == 4) && (AiDungeonLabApi.WRITES.size() == 18), "the count of the paths: " + AiDungeonLabApi.READS.size() + " + " + AiDungeonLabApi.WRITES.size());
		for (String path : AiDungeonLabApi.WRITES)
		{
			check(path.startsWith(AiDungeonLabApi.PREFIX), path + " has the prefix");
		}
		check(AiDungeonLabApi.supplies(body("{\"3031\": 500, \"1061\": 7}")).equals(Map.of(3031, 500, 1061, 7)), "supplies");
		check(AiDungeonLabApi.supplies(null).isEmpty(), "no supplies");
		check((AiDungeonLabApi.supplies(body("{\"abc\": 5}")) == null) && (AiDungeonLabApi.supplies(body("{\"57\": 0}")) == null) && (AiDungeonLabApi.supplies(body("{\"57\": \"many\"}")) == null) && (AiDungeonLabApi.supplies(body("[57]")) == null) && (AiDungeonLabApi.supplies(body("{\"-5\": 1}")) == null), "wrong supplies are an error");
		final StringBuilder why = new StringBuilder();
		final AiDungeonLabState.Spec a = AiDungeonLabState.add(46, "DESTROYER", 45, -1, 0, 1, Map.of(), why);
		final AiDungeonLabState.Spec b = AiDungeonLabState.add(16, "BISHOP", 45, -1, 0, 1, Map.of(), why);
		final AiDungeonLabState.Spec c = AiDungeonLabState.add(16, "BISHOP", 45, -1, 0, 2, Map.of(), why);
		check(AiDungeonLabApi.targets("all").size() == 3, "all");
		check(AiDungeonLabApi.targets("group:1").equals(List.of(a.name(), b.name())), "a group");
		check(AiDungeonLabApi.targets("GROUP: 2").equals(List.of(c.name())), "a group, any case");
		check(AiDungeonLabApi.targets(a.name().toLowerCase()).equals(List.of(a.name())), "one bot by any case");
		check(AiDungeonLabApi.targets("group:x").isEmpty() && AiDungeonLabApi.targets("Nobody").isEmpty() && AiDungeonLabApi.targets(null).isEmpty() && AiDungeonLabApi.targets("group:7").isEmpty(), "nobody");
		// The log paths.
		AiDungeonLabLog.reset();
		AiDungeonLabLog.add("FACT", a.name(), "one");
		AiDungeonLabLog.add("OWNER", "Owner", "two");
		AiDungeonLabLog.add("MARK", "Owner", "three");
		AiDungeonLabLog.add("INTENT", b.name(), "four");
		check(((List<?>) obj(AiDungeonLabApi.handle(AiDungeonLabApi.LOG, false, Map.of(), null)).get("entries")).size() == 4, "the log without a number is the tail");
		check(((List<?>) obj(AiDungeonLabApi.handle(AiDungeonLabApi.LOG, false, Map.of("since", "2"), null)).get("entries")).size() == 2, "the log after a number");
		check(((List<?>) obj(AiDungeonLabApi.handle(AiDungeonLabApi.LOG, false, Map.of("since", "0", "kinds", "FACT,INTENT", "who", b.name()), null)).get("entries")).size() == 1, "the log by kinds and a bot");
		check(((List<?>) obj(AiDungeonLabApi.handle(AiDungeonLabApi.LOG, false, Map.of("since", "abc"), null)).get("entries")).size() == 4, "a broken number is the tail");
		check(((List<?>) obj(AiDungeonLabApi.handle(AiDungeonLabApi.INBOX, false, Map.of("since", "0", "kinds", "FACT"), null)).get("entries")).size() == 2, "the inbox is the owner's words and marks whatever the query asks");
		check(((List<?>) obj(AiDungeonLabApi.handle(AiDungeonLabApi.INBOX, false, Map.of("since", "3"), null)).get("entries")).isEmpty(), "an inbox with nothing new");
		// Rooms, groups, instructions over the paths.
		String out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"name\":\"Hall 1\",\"x\":100,\"y\":200,\"z\":-5000,\"radius\":800,\"note\":\"guards\",\"dungeon\":\"Catacomb\"}"));
		check(json(out) && Boolean.TRUE.equals(obj(out).get("ok")) && obj(out).get("id").equals("hall_1"), "a room by coordinates: " + out);
		AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"name\":\"Hall 2\",\"x\":2100,\"y\":200,\"z\":-5000}"));
		out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"id\":\"hall_1\",\"note\":\"other words\"}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && AiDungeonLabState.room("hall_1").note().equals("other words") && (AiDungeonLabState.room("hall_1").x() == 100) && (AiDungeonLabState.room("hall_1").radius() == 800), "a room's words are changed, the rest stays");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM, true, Map.of(), body("{\"id\":\"nowhere\",\"note\":\"x\"}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "an unknown room over the path");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GROUP, true, Map.of(), body("{\"id\":1,\"mode\":\"sweep\",\"rooms\":[\"hall_1\",\"hall_2\"],\"params\":{\"emptySec\":9},\"start\":[5,6,7],\"dungeon\":\"Catacomb\",\"puller\":\"" + a.name() + "\"}"));
		AiDungeonLabState.Group g = AiDungeonLabState.group(1);
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (g.mode == AiDungeonLabState.Mode.SWEEP) && (g.rooms.size() == 2) && (g.param("emptySec") == 9) && (g.start[1] == 6) && g.puller.equals(a.name()), "a group over the path: " + out);
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GROUP, true, Map.of(), body("{\"id\":1,\"mode\":\"dance\"}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")) && (AiDungeonLabState.group(1).mode == AiDungeonLabState.Mode.SWEEP), "an unknown behaviour changes nothing");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GROUP, true, Map.of(), body("{\"id\":1,\"start\":\"somewhere\"}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "a wrong start");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GROUP, true, Map.of(), body("{\"id\":1,\"params\":{\"emptySec\":\"long\"}}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "a number that is not a number");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GROUP, true, Map.of(), body("{\"id\":1,\"params\":{\"flee\":0}}"));
		g = AiDungeonLabState.group(1);
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (g.param("flee") == 0) && (g.mode == AiDungeonLabState.Mode.SWEEP) && g.puller.equals(a.name()) && (g.rooms.size() == 2), "one number changes only itself");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.REGROUP, true, Map.of(), body("{\"name\":\"" + c.name() + "\",\"group\":1}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (AiDungeonLabState.members(1).size() == 3), "a bot is moved over the path");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.ROOM_DELETE, true, Map.of(), body("{\"id\":\"hall_2\"}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && (AiDungeonLabState.group(1).rooms.size() == 1), "a room is deleted over the path");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.INSTRUCTION, true, Map.of(), body("{\"text\":\"the healer stands behind the tank\"}"));
		final int id = ((Number) obj(out).get("id")).intValue();
		check(Boolean.TRUE.equals(obj(out).get("ok")) && !AiDungeonLabState.instructions().get(0).confirmed(), "an instruction is written down as a draft");
		check(AiDungeonLabLog.tail(1, Set.of("CLAUDE"), null).get(0).text().contains("waits for the owner's word"), "the draft is seen in the timeline");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.INSTRUCTION_SETTLE, true, Map.of(), body("{\"id\":" + id + ",\"confirm\":true}"));
		check(Boolean.TRUE.equals(obj(out).get("ok")) && AiDungeonLabState.instructions().get(0).confirmed(), "the owner's word confirms it");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.INSTRUCTION, true, Map.of(), body("{\"text\":\"   \"}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "an empty instruction");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.COMMAND, true, Map.of(), body("{\"to\":\"Nobody\",\"cmds\":[\"look\"]}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "a command to nobody");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.REMOVE, true, Map.of(), body("{\"name\":\"Nobody\"}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "nobody to remove");
		out = AiDungeonLabApi.handle(AiDungeonLabApi.GIVE, true, Map.of(), body("{\"to\":\"all\",\"supplies\":{}}"));
		check(Boolean.FALSE.equals(obj(out).get("ok")), "nothing to give");
		check(json(AiDungeonLabApi.error("a \"quoted\" reason")), "an error is valid JSON");
	}

	// ---------------------------------------------------------------- the source

	private static void wiring(Path root) throws Exception
	{
		// The bot: held by the lab, lies dead, no life of the world.
		has(root, "AiBot.java", "if ((p != null) && AiDungeonLab.tick(this, p))");
		has(root, "AiBot.java", "if (AiDungeonLab.onDeath(this, killer))");
		has(root, "AiBot.java", "!AiCompanion.serving(this) && !AiDungeonLab.is(_name)");
		final String bot = src(root, "AiBot.java");
		check(bot.indexOf("AiAgent.tick(this, p)") < bot.indexOf("AiDungeonLab.tick(this, p)"), "the lab's hold stands right after the agent's");
		check(bot.indexOf("AiDungeonLab.tick(this, p)") < bot.indexOf("AiCompanion.serving(this))\n\t\t\t{\n\t\t\t\t// Companion (09.12, owner quiz): on service the business"), "the lab's hold stands before the business of the world's bots");
		check(bot.indexOf("AiDungeonLab.onDeath(this, killer)") < bot.indexOf("AiRevive.awaitRes(this, _player)"), "a dead lab bot does not go the way of the world's bots");
		// ADR-1001: AUTO is led by the driver, a start begins the walk anew, the rules are asked from the pure file.
		has(root, "AiDungeonLabDrive.java", "case AUTO -> auto(bot, me, live, g);");
		has(root, "AiDungeonLabDrive.java", "autoTick(g, bots, now);");
		has(root, "AiDungeonLab.java", "AiDungeonLabDrive.opens(group);");
		has(root, "AiDungeonLabDrive.java", "final int hpNeed = auto ? AiDungeonLabTactic.pullerHp() : g.param(\"waitHp\");");
		has(root, "AiDungeonLabDrive.java", "AiDungeonLabTactic.waitsMana(fighters, bots.size(), AiGroup.isMystic(p), AiGroup.isHealer(p), m, need)");
		has(root, "AiDungeonLabDrive.java", "AiDungeonLabState.report(g.id, text);");
		final String tactic = src(root, "AiDungeonLabTactic.java");
		check(!tactic.contains("import org.l2jmobius") && !tactic.contains("World.") && !tactic.contains("Player"), "the rules of AUTO are a logic file: the JDK only");
		has(root, "AiDungeonLab.java", "final int[] d = AiDungeonLabTactic.fan(n);");
		check(src(root, "web/dlab.js").contains("AUTO: '"), "the page names the behaviour AUTO");
		// The hunt: the room's leash in both pickers, no run when told, no coach.
		has(root, "AiHunt.java", "(!_labRoom || labOk(player, m))");
		has(root, "AiHunt.java", "return _labRoom && (picked instanceof Monster m) && !labOk(me, m) ? null : picked;");
		has(root, "AiHunt.java", "_manualByPlayer = true;\n\t\t_fallbackSince = System.currentTimeMillis();\n\t\t_townReplanUntil = 0;\n\t\t_zone = null;\n\t\t_inZone = true;");
		final String hunt = src(root, "AiHunt.java");
		check(hunt.split("if \\(_labStay\\)\n\t\t\\{\n\t\t\treturn false;", -1).length == 3, "panic and panicDue both ask the lab's switch");
		has(root, "AiHunt.java", "if (AiDungeonLab.is(_bot.getName()))\n\t\t{\n\t\t\treturn; // ADR-0143: a death or an escape in the dungeon lab");
		has(root, "AiHunt.java", "return (victim == me) || ((victim != null) && (victim == me.getSummon())) || (!_labStrict && (victim instanceof Player v)");
		// Cut off from the world.
		has(root, "AiCraftLab.java", "return isCraftLab(name) || AiQuestLab.is(name) || AiDungeonLab.is(name);");
		check(src(root, "AiSocial.java").split("if \\(labApart\\(", -1).length == 3, "both ways into a party ask labApart");
		has(root, "AiSocial.java", "return (la != lb) && AiBotManager.getInstance().isBot(la ? b : a);");
		// The timeline's sink.
		has(root, "AiDebugLog.java", "if (AiDungeonLabState.is(who))\n\t\t{\n\t\t\tAiDungeonLab.intent(who, category, message);");
		has(root, "AiDebugLog.java", "if (!_enabled || !on(who))");
		has(root, "AiDungeonLab.java", "if (!\"STATE\".equals(category))");
		// Start, chat, web.
		has(root, "AiBotManager.java", "AiDungeonLab.init();");
		has(root, "AiBotManager.java", "if (AiDungeonLabApi.heard(sender.isGM(), sender.getName(), text,");
		final String manager = src(root, "AiBotManager.java");
		check(manager.indexOf("AiDungeonLabApi.heard(sender.isGM()") < manager.indexOf("AiPuppet.onChat(sender, type, target, text)"), "the lab's line is taken before the bots and the revived hear it");
		check(manager.indexOf("isBot(sender))\n\t\t{\n\t\t\treturn;\n\t\t}") < manager.indexOf("AiDungeonLabApi.heard(sender.isGM()"), "a bot's line is never the lab's");
		has(root, "AiMap.java", "final String lab = AiDungeonLabApi.handle(path, post, q, body);");
		has(root, "AiMap.java", "!\"1\".equals(ex.getRequestHeaders().getFirst(\"X-AiMap\"))");
		// The lab's own rules.
		has(root, "AiDungeonLab.java", "if (!is(name))\n\t\t{\n\t\t\treturn \"not a bot of the dungeon lab\";");
		has(root, "AiDungeonLab.java", "private static boolean removeNow(String name)\n\t{\n\t\tif (!is(name))\n\t\t{\n\t\t\treturn false;");
		has(root, "AiDungeonLabOwner.java", "gm.setInvul(true);");
		has(root, "AiDungeonLabOwner.java", "gm.setInvul(false);");
		has(root, "AiDungeonLab.java", "if (!_showcase.isEmpty())\n\t\t{\n\t\t\treturn \"the showcase mode is on - switch it off first\";");
		has(root, "AiDungeonLabOwner.java", "pl.isGM() && !AiBotManager.getInstance().isBot(pl)");
		hasNot(root, "AiDungeonLabOwner.java", "addItem(");
		has(root, "AiDungeonLab.java", "AiDungeonLabOwner.keep();");
		// ADR-1001 (owner 28.12): a room without its monsters takes them from the core's spawns, never over what the owner saw.
		has(root, "AiDungeonLabOwner.java", "SpawnTable.getInstance().getSpawnTable().values()");
		has(root, "AiDungeonLabOwner.java", "if (r.mobs().isBlank())\n\t\t\t{\n\t\t\t\tempty.add(r);");
		has(root, "AiDungeonLabOwner.java", "t.getName() + \" Lv \" + t.getLevel() + (t.isAggressive() ? \" aggr\" : \"\")");
		has(root, "AiDungeonLab.java", "AiDungeonLabOwner.fillMobs(); // ADR-1001");
		// ADR-1001 (owner 28.12: "every catacomb and every necropolis in one go"): rooms from the spawn territories.
		has(root, "AiDungeonLabOwner.java", "AiDungeonPlan.inside(outline, r.x(), r.y());");
		has(root, "AiDungeonLabOwner.java", "for (AiDungeonPlan.Area area : AiDungeonPlan.areas(d.name()))");
		// ADR-1001 (owner 28.12: "the bot must see the whole room"): the room by its outline.
		has(root, "AiDungeonLabDrive.java", "bot.getHunt().labShape(shape(use));");
		has(root, "AiHunt.java", "shape != null ? AiDungeonPlan.near(shape, m.getX(), m.getY(), AiDungeonPlan.EDGE) : ((dx * dx) + (dy * dy)) <= (leash * leash)");
		has(root, "AiHunt.java", "_labShape = null; // The lab names the outline after the room, every time (labShape).");
		plan(root);
		has(root, "AiDungeonLabApi.java", "AiDungeonLabOwner.roomsFromSpawns(str(body, \"dungeon\"));");
		has(root, "web/dlab.js", "post('/api/dlab/room', { spawns: true }, 'roomErr')");
		check(AiDungeonLabState.MAX_ROOMS >= 500, "the 429 spawn territories of the 14 dungeons and the owner's rooms fit");
		check("Sacrifice 03".equals(AiDungeonLabTactic.roomName("Necropolis of Sacrifice", 3)) && "Pilgrim's 12".equals(AiDungeonLabTactic.roomName("The Pilgrim's Necropolis", 12)) && "Heretic 01".equals(AiDungeonLabTactic.roomName("Catacomb of the Heretic", 1)) && "Dark Omens 29".equals(AiDungeonLabTactic.roomName("Catacomb of Dark Omens", 29)) && "Room 01".equals(AiDungeonLabTactic.roomName("", 1)), "a room of a territory is named by its dungeon and number");
		check((AiDungeonLabTactic.roomRadius(0) == 300) && (AiDungeonLabTactic.roomRadius(497) == 597) && (AiDungeonLabTactic.roomRadius(9000) == 1500), "its radius: the reach and 100 more, 300..1500");
		has(root, "AiDungeonLabApi.java", "AiDungeonLabOwner.fillMobs(); // ADR-1001");
		check(AiDungeonLabTactic.roomLevel("Hallowed Seer Lv 22 aggr x2, Lith Scout Lv 21 x2") > 0, "the words written from the spawns give a level");
		has(root, "AiBotManager.java", "return bot.getHunt().labAutoPlay(player, picked);");
		has(root, "AiHunt.java", "return _labRoom && (picked instanceof Monster m) && !labOk(me, m) ? null : picked;");
		hasNot(root, "AiDungeonLab.java", "addAdena(");
		hasNot(root, "AiDungeonLab.java", "STARTED.add(g.id)");
		check(src(root, "AiDungeonLab.java").split("STARTED\\.add\\(", -1).length == 2, "a group starts in one place only - the owner's start");
		has(root, "AiDungeonLabState.java", "g.mode = Mode.HOLD; // After a restart nothing acts by itself.");
		has(root, "AiDungeonLabDrive.java", "new AiAgentRun(bot, by, \"\", 0, AiAgentRun.Right.LAB)");
		has(root, "AiDungeonLabDrive.java", "if (!AiDungeonLab.is(name))");
		for (String logic : new String[]
		{
			"AiDungeonLabState.java",
			"AiDungeonLabLog.java",
			"AiDungeonLabApi.java"
		})
		{
			hasNot(root, logic, "import org.l2jmobius.gameserver.entity");
			hasNot(root, logic, "import org.l2jmobius.gameserver.data");
		}
		// The page: GET only shows, values as text.
		final String js = Files.readString(root.resolve("src").resolve("aibots").resolve("web").resolve("dlab.js"), StandardCharsets.UTF_8);
		check(!js.contains("innerHTML") && !js.contains("insertAdjacentHTML") && !js.contains("document.write"), "the page puts server values in as text only");
		check(js.contains("'X-AiMap': '1'") && js.contains("method: 'POST'"), "the page's changes are POSTs with the header");
		for (String path : AiDungeonLabApi.WRITES)
		{
			// Two paths are Claude's alone: his line into the game and the draft of an instruction.
			check(js.contains("'" + path + "'") != (path.equals(AiDungeonLabApi.SAY) || path.equals(AiDungeonLabApi.INSTRUCTION)), "the page and " + path);
		}
		final String html = Files.readString(root.resolve("src").resolve("aibots").resolve("web").resolve("dlab.html"), StandardCharsets.UTF_8);
		check(html.contains("<script src=\"dlab.js\"></script>") && !html.contains("onclick="), "the page loads its script, no inline handlers");
	}
}
