/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * World journeys (R5-W): every teleporter of kb\teleports.json + the road graph -> chains of walks, teleports and SoE from any
 * point A to B within the bot's adena. No Mobius core API here except reading Player / Npc positions.
 * Core 07.11b: /unstuck is a leg too (a player without SoE does it to get to town), and the walking is costed for the bot's
 * level (AiRoutes danger: roads next to much stronger aggressive monsters cost more).
 * 11.12 (owner quiz 11.12c): NPC entrances (Kind.ENTER) - places no road leads to, entered at an NPC (the Seven Signs dungeon guides,
 * built in; kb\route_links.json over them); always the last leg, the doorman (AiSignsDungeon) plugged in from the module.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.ToDoubleFunction;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.aibots.AiData.Zone;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * R5-W (ARCHITECTURE 17c): the world map of journeys - how a player gets from any point A to any point B.
 * <ul>
 * <li><b>Data</b>: {@code kb\teleports.json} (kb_teleports.py) - every teleporter an ordinary player may use: 20 town gatekeepers,
 * the gatekeepers outside towns, the dungeon teleporters (Siff into the Elven Ruins and Tiramisa back out, the Cruma Tower floors,
 * the Ivory Tower lifts) with the place they stand and each destination with its fee.</li>
 * <li><b>Plan</b> ({@link #reach}, {@link #toZone}, {@link #toPoint}): Dijkstra over "standing at a teleporter" states. From the
 * start the bot walks (the road graph of AiRoutes, any distance) to any teleporter, or reads a Scroll of Escape (no scroll -
 * casts /unstuck, Core 07.11b) first; every
 * teleport lands at its destination, from where it walks to the next teleporter or to the goal. Cost = walking units +
 * {@value #HOP_COST} per teleport + the fee; the sum of fees never goes over the adena the bot may spend. Chains of any length:
 * "walk 33 000 to Roxxy -> Elven Ruins (830) -> walk to Siff -> inside the ruins -> walk to the monsters".</li>
 * <li><b>Run</b> ({@link #advance}): the first leg of the plan only - walk to the teleporter and pay, or read the SoE. The caller
 * plans again after every teleport (the plan from the new place is the rest of the same chain, or better).</li>
 * </ul>
 * No core calls here except reading the Player / Npc (positions, adena) - the teleports go through AiBot.
 */
public final class AiJourney
{
	/** A teleport counts as this much walking (talking to the teleporter, loading). */
	static final int HOP_COST = 2000;
	/** Reading a Scroll of Escape counts as this much walking (the cast, loading). */
	static final int SOE_COST = 1500;
	/**
	 * Core 07.11b: /unstuck without a scroll (20 s of casting, AiBot.UNSTUCK_CAST_MS) counts as this much walking: from the Giran
	 * outskirts a player casts it and takes the gatekeeper in town rather than walks 10 000 to him.
	 */
	static final int UNSTUCK_COST = 3000;
	/** Each adena of a fee counts as this much walking (a bot does not pay 18 000 to save a short walk). */
	static final double FEE_WEIGHT = 1.0;
	/** Adena kept after paying (a few potions / shots). */
	static final int RESERVE = 100;
	/**
	 * ADR-0109: "adena" of a bot no gatekeeper takes now (a red name, a failed teleporter): walking only. Adena 0 does not say it - the
	 * teleports between towns are free (Core 07.11b).
	 */
	static final long NO_TELEPORT = Long.MIN_VALUE;
	/** A teleporter is talked to from this close. */
	static final int INTERACT = 200;
	/** User quiz 25.12: "arrived" but still farther than {@link #INTERACT} - the bot goes right up to him, this close. */
	static final int INTERACT_CLOSE = 60;
	/** ADR-0120: this far above or below the NPC is another floor (the Ivory Tower's are 510 apart) - 54 bots used the Cubic through it. */
	private static final int SAME_FLOOR = 300;

	static boolean otherFloor(int z, int npcZ)
	{
		return Math.abs(z - npcZ) > SAME_FLOOR;
	}
	/** The teleporter NPC is looked for this far around the place he stands. */
	private static final int NPC_SEARCH = 3000;

	/**
	 * @param name the list name or the datapack comment ("TI Dungeon outside -> inside")
	 * @param label the name players know ("Elven Ruins inside"; kb_teleports.py)
	 */
	public record Dest(String name, String label, int x, int y, int z, int fee, String list, int index)
	{
	}

	/** @param maxLevel ADR-0120: the NPC sends nobody above this level (Mozella at the Cruma Tower: 55); 0 = everybody */
	public record Teleporter(int npc, String name, int x, int y, int z, int town, String region, List<Dest> dests, int maxLevel)
	{
		public Teleporter(int npc, String name, int x, int y, int z, int town, String region, List<Dest> dests)
		{
			this(npc, name, x, y, z, town, region, dests, 0);
		}

		boolean takes(int level)
		{
			return (maxLevel <= 0) || (level <= maxLevel);
		}

		public String where()
		{
			if ((town < 0) && !dests.isEmpty() && dests.get(0).name().contains("->"))
			{
				return dests.get(0).name().substring(0, dests.get(0).name().indexOf("->")).trim(); // "TI Dungeon inside", "Cruma Tower 2nd floor"
			}
			return !region.isEmpty() ? region : (town >= 0 ? AiKb.townName(town) : AiRoutes.areaName(x, y));
		}
	}

	public enum Kind
	{
		TELEPORT,
		SOE,
		/** Core 07.11b: /unstuck to the nearest town (no Scroll of Escape in the bag). */
		UNSTUCK,
		/**
		 * 11.12 (owner quiz 11.12c): an NPC puts the bot inside a place no road leads to (a Seven Signs dungeon guide). Always the last
		 * leg of a plan: nothing is planned on from inside ({@link #reach}).
		 */
		ENTER
	}

	/**
	 * One transport leg; the walk before it is implied (to the teleporter / the entrance NPC, nothing for SoE). ENTER: {@code tp} - the
	 * entrance NPC as a stop (no destinations), {@code dest} - the spot inside, {@code link} - the entrance.
	 */
	public record Leg(Kind kind, Teleporter tp, Dest dest, Link link)
	{
		public Leg(Kind kind, Teleporter tp, Dest dest)
		{
			this(kind, tp, dest, null);
		}

		public int fee()
		{
			return dest == null ? 0 : dest.fee();
		}

		public String text()
		{
			if (kind == Kind.SOE)
			{
				return "Scroll of Escape в город";
			}
			if (kind == Kind.UNSTUCK)
			{
				return "/unstuck в ближайший город";
			}
			if (kind == Kind.ENTER)
			{
				return "у " + tp.name() + " (" + tp.where() + ") вход «" + dest.label() + "»" + (dest.fee() > 0 ? " за " + dest.fee() + " адены" : "");
			}
			return "у " + tp.name() + " (" + tp.where() + ") телепорт «" + dest.label() + "»" + (dest.fee() > 0 ? " за " + dest.fee() + " адены" : " (бесплатно)");
		}
	}

	/**
	 * A journey: the legs in order, total cost (walking units), fees, walking at the start / at the end.
	 * No legs = just walk ({@code cost} = walking cost, MAX if there is no way at all).
	 */
	public record Plan(double cost, List<Leg> legs, int fee, double firstWalk, double lastWalk)
	{
		public boolean walkOnly()
		{
			return legs.isEmpty();
		}

		public boolean exists()
		{
			return cost < Double.MAX_VALUE;
		}

		public Leg first()
		{
			return legs.isEmpty() ? null : legs.get(0);
		}

		/** Honest words for the chat and the log: "пешком ~33000 -> у Roxxy ... -> пешком ~1400 -> ... -> пешком ~800". */
		public String describe()
		{
			if (!exists())
			{
				return "дороги туда нет ни пешком, ни телепортами";
			}
			if (legs.isEmpty())
			{
				return "пешком ~" + (int) cost + " шагов";
			}
			final StringBuilder sb = new StringBuilder();
			if (firstWalk > 300)
			{
				sb.append("пешком ~").append((int) firstWalk).append(" -> ");
			}
			for (int i = 0; i < legs.size(); i++)
			{
				if (i > 0)
				{
					sb.append(" -> ");
				}
				sb.append(legs.get(i).text());
			}
			if (lastWalk > 300)
			{
				sb.append(" -> пешком ~").append((int) lastWalk);
			}
			if (fee > 0)
			{
				sb.append(" (всего ").append(fee).append(" адены)");
			}
			return sb.toString();
		}
	}

	private static volatile List<Teleporter> _teleporters = List.of();
	/** @param nodes the road nodes a teleporter is walked to from [node id, off-road cost]; @param danger the monsters around him (AiRoutes.dangerLevel) */
	private record Stand(double[][] nodes, int danger)
	{
	}

	/** Road entry nodes of each teleporter (and their off-road cost), computed once per routes load. */
	private static final Map<Teleporter, Stand> ENTRIES = new ConcurrentHashMap<>();
	/**
	 * Walking field from each destination point per level band (Dijkstra over the road graph), cached. Keyed by the point: many
	 * gatekeepers fly to the same place (kb 07.11: 244 destinations, 134 points; ~32 KB a field).
	 */
	private static final Map<FieldKey, AiRoutes.Field> ARRIVAL_FIELDS = new ConcurrentHashMap<>();
	private static final int MAX_ARRIVAL_FIELDS = 3000;

	private record FieldKey(int x, int y, int z, int band)
	{
	}

	private AiJourney()
	{
	}

	/** Called by AiData.loadKb with the parsed kb\teleports.json ({@code null}: only town gatekeepers of travel.json). */
	static void load(Object root)
	{
		ENTRIES.clear();
		ARRIVAL_FIELDS.clear();
		final List<Teleporter> list = new ArrayList<>();
		if (root != null)
		{
			for (Object t : AiData.getList(root, "teleporters"))
			{
				final List<Dest> dests = new ArrayList<>();
				for (Object d : AiData.getList(t, "dests"))
				{
					dests.add(new Dest(AiData.getString(d, "name", ""), AiData.getString(d, "label", AiData.getString(d, "name", "")), AiData.getInt(d, "x"), AiData.getInt(d, "y"), AiData.getInt(d, "z"), AiData.getInt(d, "fee"), AiData.getString(d, "list", "NORMAL"), AiData.getInt(d, "index")));
				}
				list.add(new Teleporter(AiData.getInt(t, "npc"), AiData.getString(t, "name", "?"), AiData.getInt(t, "x"), AiData.getInt(t, "y"), AiData.getInt(t, "z"), AiData.getInt(t, "town"), AiData.getString(t, "region", ""), Collections.unmodifiableList(dests), AiData.getInt(t, "max_level")));
			}
		}
		else
		{
			// Old KB without teleports.json: the town gatekeepers of travel.json.
			final List<AiData.Town> towns = AiData.getTowns();
			for (int i = 0; i < towns.size(); i++)
			{
				final AiData.Town town = towns.get(i);
				final List<Dest> dests = new ArrayList<>();
				for (AiData.Hop h : town.hops())
				{
					dests.add(new Dest(h.name(), h.name(), h.x(), h.y(), h.z(), h.fee(), "NORMAL", dests.size()));
				}
				list.add(new Teleporter(town.gk(), String.valueOf(town.gk()), town.x(), town.y(), town.z(), i, "", Collections.unmodifiableList(dests)));
			}
		}
		_teleporters = Collections.unmodifiableList(list);
	}

	/** Road graph reloaded: cached fields and entries are stale. */
	static void clearCaches()
	{
		ENTRIES.clear();
		ARRIVAL_FIELDS.clear();
	}

	public static List<Teleporter> teleporters()
	{
		return _teleporters;
	}

	static String describeData()
	{
		int dests = 0;
		for (Teleporter t : _teleporters)
		{
			dests += t.dests().size();
		}
		int on = 0;
		for (Link l : _links)
		{
			on += l.on() ? 1 : 0;
		}
		return _teleporters.size() + " teleporters, " + dests + " destinations, " + on + " of " + _links.size() + " NPC entrances";
	}

	// ---------------------------------------------------------------- NPC entrances (11.12, owner quiz 11.12c)

	/** Link type: an NPC puts the player inside (a Seven Signs dungeon guide). */
	static final String TYPE_NPC = "npc";
	/** Link condition: none. */
	static final String COND_NONE = "";
	/** Link condition: the Seven Signs access of the dungeon's kind (registered by AiSignsDungeon on the live server). */
	static final String COND_SEVEN_SIGNS = "seven_signs";
	private static final Set<String> KNOWN_TYPES = Set.of(TYPE_NPC);
	private static final Set<String> KNOWN_CONDS = Set.of(COND_NONE, COND_SEVEN_SIGNS);
	/** {@code "format"} of kb\route_links.json this code reads. */
	static final int LINKS_FORMAT = 1;
	/** A link of the file replaces the built-in one of the same NPC whose from and to points lie this close (game units, 2D). */
	static final int LINK_MATCH = 300;
	/** A goal belongs to the place entered through an NPC within this far of the spot inside (game units, 2D; AiSignsRules.DUNGEON_RADIUS). */
	static final int ENTER_REACH = AiSignsRules.DUNGEON_RADIUS;
	/** ... and within this height of it (game units; below the 887 of the ground above a dungeon). */
	static final int ENTER_HEIGHT = 800;

	/**
	 * The priests of Dawn of the big towns the dungeon guides stand around (90-220 away): a copy of SevenSignsGuides.PRIESTS
	 * (src\datapack\scripts\custom\SevenSignsGuides\SevenSignsGuides.java:27-42) - the datapack script is not visible to the module. The
	 * walk ends at the guide found near ({@value #NPC_SEARCH}), as AiSignsDungeon finds him in the town ({@code AiSigns.TOWN_RANGE}).
	 */
	// @formatter:off
	private static final Object[][] GUIDE_TOWNS =
	{
		{"Gludin Village", -80555, 150387, -3040},
		{"Town of Gludio", -13953, 121454, -2984},
		{"Town of Dion", 16354, 142870, -2696},
		{"Town of Giran", 83369, 149273, -3400},
		{"Heine", 111386, 220908, -3544},
		{"Town of Oren", 83106, 54015, -1488},
		{"Town of Aden", 146983, 26645, -2200},
		{"Hunters Village", 115136, 74767, -2608},
		{"Town of Goddard", 148256, -55504, -2779},
		{"Town of Rune", 45664, -50368, -800},
		{"Town of Schuttgart", 86795, -143128, -1341}
	};
	// @formatter:on

	/**
	 * One entrance: {@code type} (only {@value #TYPE_NPC}), the NPC and the place he stands ({@code town} - its name for the words), the spot
	 * inside with its {@code label}, the fee, the condition key ({@link #registerCond}), a note, {@code on} (off: switched off by the file, or
	 * an unknown type / condition), {@code source} ("built-in" or the file).
	 */
	public record Link(String type, int npc, String npcName, String town, int fx, int fy, int fz, String label, int tx, int ty, int tz, int fee, String cond, String note, boolean on, String source)
	{
		Link off()
		{
			return new Link(type, npc, npcName, town, fx, fy, fz, label, tx, ty, tz, fee, cond, note, false, source);
		}

		boolean sameAs(Link o)
		{
			return (npc == o.npc) && (Math.hypot(fx - o.fx, fy - o.fy) <= LINK_MATCH) && (Math.hypot(tx - o.tx, ty - o.ty) <= LINK_MATCH);
		}

		String text()
		{
			return type + " " + npcName + " (" + npc + ") at " + fx + "," + fy + "," + fz + " -> " + label + " " + tx + "," + ty + "," + tz + (cond.isEmpty() ? "" : " if " + cond);
		}
	}

	/** An entrance as the planner sees it: the NPC as a stop with no destinations, the spot inside, the key of that spot. */
	private record Door(Link link, Teleporter guide, Dest inside, Dest spot)
	{
	}

	/** The result of a doorman's tick: MOVING (the window is coming), TELEPORTED (inside), FAILED with the bot's words. */
	public record EnterStep(Step step, String words)
	{
	}

	/** Who lets the bot in at an ENTER leg once it stands at the NPC (AiSignsDungeon: the guide's window). Module only, no core hook. */
	@FunctionalInterface
	interface Doorman
	{
		EnterStep enter(AiBot bot, Player me, Npc npc, Link link, String why);
	}

	private static final Logger LOGGER = Logger.getLogger(AiJourney.class.getName());
	private static volatile List<Link> _links = List.of();
	private static volatile List<Door> _doors = List.of();
	private static volatile Doorman _doorman;
	/** Condition key -> may this player use the link now ({@code null} player: the planner, the geography only). */
	private static final Map<String, BiPredicate<Player, Link>> COND_TESTS = new ConcurrentHashMap<>();

	/** 11.12: the doorman of the ENTER legs (AiSignsDungeon at its class load); {@code null} - none (the legs fail with the reason). */
	static void plugDoorman(Doorman doorman)
	{
		_doorman = doorman;
	}

	/** 11.12: the test of a condition key; {@code null} removes it. An unregistered known key is open (harnesses see the geography). */
	static void registerCond(String cond, BiPredicate<Player, Link> test)
	{
		if (test == null)
		{
			COND_TESTS.remove(cond);
		}
		else
		{
			COND_TESTS.put(cond, test);
		}
	}

	/** 11.12: the link is on and its condition holds for {@code who} ({@code null}: the planner - no player known). */
	static boolean open(Link link, Player who)
	{
		if ((link == null) || !link.on())
		{
			return false;
		}
		final BiPredicate<Player, Link> test = COND_TESTS.get(link.cond());
		return (test == null) || test.test(who, link);
	}

	/** Every entrance (on and off), built-in first. */
	static List<Link> links()
	{
		return _links;
	}

	/** 11.12: the built-in entrances - the guide of its kind in each town of {@link #GUIDE_TOWNS} to the spot inside of every dungeon. */
	static List<Link> builtInLinks()
	{
		final List<Link> out = new ArrayList<>();
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			for (Object[] t : GUIDE_TOWNS)
			{
				out.add(new Link(TYPE_NPC, d.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE, d.necro() ? "Necropolis Guide" : "Catacomb Guide", (String) t[0], (int) t[1], (int) t[2], (int) t[3], d.name(), d.x(), d.y(), d.z(), 0, COND_SEVEN_SIGNS, "Seven Signs dungeon guide (AiSignsRules.DUNGEONS)", true, "built-in"));
			}
		}
		return out;
	}

	/**
	 * Called by AiData.loadKb: the built-in entrances, then kb\route_links.json over them ({@code root} {@code null}: no file / unreadable -
	 * the built-in ones only). The file needs {@code "format": 1} (else one warning, nothing from it). A link of the file replaces the
	 * built-in one it matches ({@link Link#sameAs}), {@code "off": true} switches it off; an unknown type or condition, a malformed link -
	 * off, one warning for the whole file.
	 */
	static void loadLinks(Object root, String source)
	{
		final List<Link> links = new ArrayList<>(builtInLinks());
		if (root != null)
		{
			if (!(AiData.get(root, "format") instanceof Double f) || (f.intValue() != LINKS_FORMAT))
			{
				LOGGER.warning("AiJourney: " + source + " has no \"format\": " + LINKS_FORMAT + " - no entrances read from it.");
			}
			else
			{
				final List<String> bad = new ArrayList<>();
				final List<?> raw = AiData.getList(root, "links");
				for (int i = 0; i < raw.size(); i++)
				{
					Link l = parseLink(raw.get(i), source);
					if (l == null)
					{
						bad.add("#" + i + " malformed (needs from.npc, from.x/y/z, to.x/y/z, fee >= 0)");
						continue;
					}
					if (l.on() && (!KNOWN_TYPES.contains(l.type()) || !KNOWN_CONDS.contains(l.cond())))
					{
						bad.add("#" + i + " unknown " + (!KNOWN_TYPES.contains(l.type()) ? "type \"" + l.type() + "\"" : "cond \"" + l.cond() + "\""));
						l = l.off();
					}
					int same = -1;
					for (int k = 0; k < links.size(); k++)
					{
						if (links.get(k).sameAs(l))
						{
							same = k;
							break;
						}
					}
					if (same >= 0)
					{
						links.set(same, l);
					}
					else
					{
						links.add(l);
					}
				}
				if (!bad.isEmpty())
				{
					LOGGER.warning("AiJourney: " + source + ": " + bad.size() + " entrance(s) switched off - " + String.join("; ", bad));
				}
			}
		}
		final List<Door> doors = new ArrayList<>();
		final Map<String, Teleporter> guides = new HashMap<>();
		for (Link l : links)
		{
			if (!l.on())
			{
				continue;
			}
			final Teleporter guide = guides.computeIfAbsent(l.npc() + "@" + l.fx() + "," + l.fy() + "," + l.fz(), k -> new Teleporter(l.npc(), l.npcName(), l.fx(), l.fy(), l.fz(), -1, l.town(), List.of()));
			final Dest inside = new Dest(l.label(), l.label(), l.tx(), l.ty(), l.tz(), l.fee(), "ENTER", 0);
			doors.add(new Door(l, guide, inside, new Dest("", "", l.tx(), l.ty(), l.tz(), 0, "", 0)));
		}
		_links = Collections.unmodifiableList(links);
		_doors = Collections.unmodifiableList(doors);
		ENTRIES.clear();
	}

	/** One link of the file, or {@code null} if a required part is missing. */
	private static Link parseLink(Object o, String source)
	{
		final Object from = AiData.get(o, "from");
		final Object to = AiData.get(o, "to");
		for (Object[] need : new Object[][]
		{
			{from, "npc"},
			{from, "x"},
			{from, "y"},
			{from, "z"},
			{to, "x"},
			{to, "y"},
			{to, "z"}
		})
		{
			if (!(AiData.get(need[0], (String) need[1]) instanceof Double))
			{
				return null;
			}
		}
		if (AiData.getInt(o, "fee") < 0)
		{
			return null; // A negative fee would make the plan cheaper than walking.
		}
		final int npc = AiData.getInt(from, "npc");
		return new Link(AiData.getString(o, "type", ""), npc, AiData.getString(from, "name", "NPC " + npc), AiData.getString(from, "town", ""), AiData.getInt(from, "x"), AiData.getInt(from, "y"), AiData.getInt(from, "z"), AiData.getString(to, "label", "?"), AiData.getInt(to, "x"), AiData.getInt(to, "y"), AiData.getInt(to, "z"), AiData.getInt(o, "fee"), AiData.getString(o, "cond", COND_NONE), AiData.getString(o, "note", ""), !AiData.getBoolean(o, "off", false), source);
	}

	// ---------------------------------------------------------------- walking costs to a teleporter

	private static Stand entries(Teleporter t)
	{
		return ENTRIES.computeIfAbsent(t, k ->
		{
			final AiRoutes.Node[] nodes = AiRoutes.nodes();
			final List<double[]> out = new ArrayList<>();
			for (AiRoutes.Node n : nodes)
			{
				if ((n != null) && AiRoutes.offroad(n.x(), n.y(), n.z(), k.x(), k.y(), k.z(), AiRoutes.ENTRY_RADIUS))
				{
					out.add(new double[]
					{
						n.id(),
						Math.hypot(n.x() - k.x(), n.y() - k.y()) * AiRoutes.OFFROAD
					});
				}
			}
			// ADR-0120 (run 25.12: 144 bots walked over the Cruma Tower to the Cubic 3 100 below them): no entry "without the slope check" -
			// the four teleporters that had one (Cecile, Mariell, Merian, the Cubic) stand on a floor only another teleport leads to.
			return new Stand(out.toArray(new double[0][]), AiRoutes.dangerLevel(k.x(), k.y(), k.z()));
		});
	}

	/** Walking cost from the field's point to a teleporter (MAX if no way). */
	static double walk(AiRoutes.Field f, Teleporter t)
	{
		if (f.straightTo(t.x(), t.y(), t.z()))
		{
			return Math.hypot(t.x() - f.x, t.y() - f.y);
		}
		double best = Double.MAX_VALUE;
		final Stand stand = entries(t);
		final double[] dist = f.nodes(stand.danger());
		if (dist != null)
		{
			for (double[] e : stand.nodes())
			{
				final double d = dist[(int) e[0]];
				if ((d < Double.MAX_VALUE) && open(f, (int) e[0], t.x(), t.y(), t.z()))
				{
					best = Math.min(best, d + e[1]);
				}
			}
		}
		return best;
	}

	/** User quiz 25.12: the bot's own closures ({@link AiRoutes#shut}) leave the way from a road node to the point open. */
	private static boolean open(AiRoutes.Field f, int node, int x, int y, int z)
	{
		if (f.shut == null)
		{
			return true;
		}
		final AiRoutes.Node n = AiRoutes.nodes()[node];
		return !f.shut.on(n.x(), n.y(), n.z(), x, y, z);
	}

	/** Where a teleport lands; among monsters far above the band - no way on from there (AiRoutes.landingField). */
	static AiRoutes.Field arrivalField(Dest d, int band)
	{
		if (ARRIVAL_FIELDS.size() > MAX_ARRIVAL_FIELDS)
		{
			ARRIVAL_FIELDS.clear(); // Memory guard; normally ~134 points x the level bands in play.
		}
		return ARRIVAL_FIELDS.computeIfAbsent(new FieldKey(d.x(), d.y(), d.z(), band), k -> AiRoutes.landingField(k.x(), k.y(), k.z(), k.band()));
	}

	// ---------------------------------------------------------------- planning

	/** A place the bot can stand at after some legs (the start, after SoE, after a teleport): its field and how it got there. */
	public record Arrival(AiRoutes.Field field, double cost, int fee, List<Leg> legs, double firstWalk)
	{
	}

	/** Everything reachable from one start with one budget: compute once, then ask for any number of goals. */
	public static final class Reach
	{
		final AiRoutes.Field start;
		final List<Arrival> arrivals;
		/** 11.12 (owner quiz 11.12c): the places entered through an NPC (last leg ENTER) - goals near their spot inside only. */
		final List<Arrival> entered;

		Reach(AiRoutes.Field start, List<Arrival> arrivals)
		{
			this(start, arrivals, List.of());
		}

		Reach(AiRoutes.Field start, List<Arrival> arrivals, List<Arrival> entered)
		{
			this.start = start;
			this.arrivals = arrivals;
			this.entered = entered;
		}

		public List<Arrival> arrivals()
		{
			return arrivals;
		}
	}

	/**
	 * @param start walking field of the bot's place (AiRoutes.field)
	 * @param budget adena the bot may spend on fees (its adena minus the reserve; 0 = walking only, Long.MAX_VALUE = "if rich")
	 * @param soe where a Scroll of Escape / an /unstuck would take the bot (AiBot.escapeArrival: [x, y, z, 1 = scroll / 0 =
	 *            /unstuck]), {@code null} if it may not (in town, dead); the walking is costed for the start field's level band
	 */
	/** ADR-0056: a teleport that lands this close to where the bot stands is a round trip, not a way. */
	static final int ROUND_TRIP = 1500;
	private static final int ROUND_TRIP_HEIGHT = 1000;

	/**
	 * ADR-0056 (run 12.12, quest 260: Aneeth, Aelros, Galarin in the Elven Village - "fly to Talking Island and back to the Elven
	 * Village, then walk" was costed cheaper than the walk from where they stood, they went to the gatekeeper, the walk won there,
	 * they went back - 326-412 turns each, 26-31 min): a teleport does not lead to the place the bot is at.
	 */
	static boolean roundTrip(int fromX, int fromY, int fromZ, int toX, int toY, int toZ)
	{
		return (Math.hypot(toX - fromX, toY - fromY) <= ROUND_TRIP) && (Math.abs(toZ - fromZ) <= ROUND_TRIP_HEIGHT) && (AiRoutes.closedFloor(fromX, fromY, fromZ) == AiRoutes.closedFloor(toX, toY, toZ)); // ADR-0120: a lift of the Ivory Tower is a way.
	}

	/** ADR-0127: a teleporter and a landing this close in height stand in one hall. */
	private static final int HALL_HEIGHT = 300;

	/** ADR-0127: the teleporters (their numbers in {@code of}) of the hall a teleport lands in; another list of teleporters begins it anew. */
	private record Halls(List<Teleporter> of, Map<Dest, int[]> at)
	{
	}

	private static volatile Halls _halls = new Halls(List.of(), Map.of());

	/** ADR-0127: the teleport lands in the hall of this gatekeeper. */
	static boolean sameHall(Teleporter t, Dest d)
	{
		return (Math.abs(t.z() - d.z()) <= HALL_HEIGHT) && roundTrip(t.x(), t.y(), t.z(), d.x(), d.y(), d.z());
	}

	/**
	 * ADR-0127 (run 25.12, the 1st floor of the Cruma Tower: no road node in the hall, the ones around at the edge of ENTRY_RADIUS - from
	 * the landing the walk to Penelope was 11 952, 700 further on 35 603; "out by Ponti and in again by Mozella" was cheaper, the bots went to
	 * and fro between the two and nobody reached the 2nd floor): a gatekeeper the bot walks to stands where the teleport lands - the way
	 * through that hall is walked.
	 * @param walks the walks from the start to the teleporters
	 * @return the walking cost from the start to the landing, {@link Double#MAX_VALUE} - no such gatekeeper
	 */
	private static double onFoot(List<Teleporter> tps, double[] walks, Dest d)
	{
		Halls halls = _halls;
		if (halls.of() != tps)
		{
			halls = new Halls(tps, new ConcurrentHashMap<>());
			_halls = halls;
		}
		double best = Double.MAX_VALUE;
		for (int i : halls.at().computeIfAbsent(d, k -> java.util.stream.IntStream.range(0, tps.size()).filter(n -> sameHall(tps.get(n), k)).toArray()))
		{
			if (walks[i] < Double.MAX_VALUE)
			{
				best = Math.min(best, walks[i] + Math.hypot(d.x() - tps.get(i).x(), d.y() - tps.get(i).y()));
			}
		}
		return best;
	}

	public static Reach reach(AiRoutes.Field start, long budget, int[] soe)
	{
		final List<Arrival> arrivals = new ArrayList<>();
		arrivals.add(new Arrival(start, 0, 0, List.of(), 0));
		final List<Teleporter> tps = _teleporters;
		final int n = tps.size();
		if ((n == 0) && (soe == null))
		{
			return new Reach(start, arrivals, entered(start, arrivals, budget));
		}
		final double[] best = new double[n];
		final int[] fee = new int[n];
		final double[] firstWalk = new double[n];
		@SuppressWarnings("unchecked")
		final List<Leg>[] legs = new List[n];
		Arrays.fill(best, Double.MAX_VALUE);
		for (int i = 0; i < n; i++)
		{
			best[i] = walk(start, tps.get(i));
			legs[i] = List.of();
			firstWalk[i] = best[i];
		}
		final double[] walks = best.clone(); // ADR-0127: on foot from the start.
		if (soe != null)
		{
			final AiRoutes.Field sf = start.shut == null ? AiRoutes.bandField(soe[0], soe[1], soe[2], start.band) : AiRoutes.personalField(soe[0], soe[1], soe[2], start.band, start.shut);
			final boolean scroll = (soe.length < 4) || (soe[3] != 0);
			final int escapeCost = scroll ? SOE_COST : UNSTUCK_COST;
			final List<Leg> soeLegs = List.of(new Leg(scroll ? Kind.SOE : Kind.UNSTUCK, null, null));
			arrivals.add(new Arrival(sf, escapeCost, 0, soeLegs, 0));
			for (int i = 0; i < n; i++)
			{
				final double c = escapeCost + walk(sf, tps.get(i));
				if (c < best[i])
				{
					best[i] = c;
					legs[i] = soeLegs;
					firstWalk[i] = 0;
				}
			}
		}
		final boolean[] done = new boolean[n];
		final Map<Dest, Arrival> byDest = new HashMap<>();
		while (true)
		{
			int u = -1;
			for (int i = 0; i < n; i++)
			{
				if (!done[i] && (best[i] < Double.MAX_VALUE) && ((u < 0) || (best[i] < best[u])))
				{
					u = i;
				}
			}
			if (u < 0)
			{
				break;
			}
			done[u] = true;
			final Teleporter tp = tps.get(u);
			if ((start.band >= 0) && !tp.takes(AiRoutes.bandLevel(start.band)))
			{
				continue;
			}
			for (Dest d : tp.dests())
			{
				if (((long) fee[u] + d.fee()) > budget)
				{
					continue;
				}
				final boolean here = roundTrip(start.x, start.y, start.z, d.x(), d.y(), d.z());
				if (here && !start.straightTo(d.x(), d.y(), d.z()))
				{
					continue;
				}
				// ADR-0127: back to the place the bot is at, or to a hall it is quicker to walk to - the walk, not the teleport.
				final double foot = here ? Math.hypot(d.x() - start.x, d.y() - start.y) * AiRoutes.OFFROAD : onFoot(tps, walks, d);
				final double chain = best[u] + HOP_COST + (d.fee() * FEE_WEIGHT);
				final boolean walked = here || (foot < chain);
				final double c = walked ? foot : chain;
				final Arrival old = byDest.get(d);
				if ((old != null) && (old.cost() <= c))
				{
					continue;
				}
				final List<Leg> l = new ArrayList<>(legs[u]);
				l.add(new Leg(Kind.TELEPORT, tp, d));
				final Arrival arr = walked ? new Arrival(arrivalField(d, start.band), c, 0, List.of(), c) : new Arrival(arrivalField(d, start.band), c, fee[u] + d.fee(), Collections.unmodifiableList(l), firstWalk[u]);
				byDest.put(d, arr);
				for (int k = 0; k < n; k++)
				{
					if (done[k])
					{
						continue;
					}
					final double w = walk(arr.field(), tps.get(k));
					if ((w < Double.MAX_VALUE) && ((c + w) < best[k]))
					{
						best[k] = c + w;
						fee[k] = arr.fee();
						legs[k] = arr.legs();
						firstWalk[k] = walked ? c + w : arr.firstWalk();
					}
				}
			}
		}
		arrivals.addAll(byDest.values());
		return new Reach(start, arrivals, entered(start, arrivals, budget));
	}

	/**
	 * 11.12 (owner quiz 11.12c): the NPC entrances open to the planner from every arrival - the walk to the entrance NPC + {@value #HOP_COST}
	 * + the fee; the cheapest way into each spot inside. Terminal: these arrivals are not walked on to any teleporter (no transit through a
	 * dungeon). An entrance whose spot inside lies by the start ({@link #nearInside}: the bot is inside already) is not offered - no "SoE out
	 * and enter again" loop for a goal inside that no road reaches.
	 */
	private static List<Arrival> entered(AiRoutes.Field start, List<Arrival> arrivals, long budget)
	{
		final List<Door> doors = _doors;
		if (doors.isEmpty())
		{
			return List.of();
		}
		final Map<Teleporter, double[]> walks = new HashMap<>();
		final Map<Dest, Arrival> best = new HashMap<>();
		for (Door door : doors)
		{
			if (!open(door.link(), null) || nearInside(door.inside(), start.x, start.y, start.z))
			{
				continue;
			}
			final double[] w = walks.computeIfAbsent(door.guide(), g ->
			{
				final double[] out = new double[arrivals.size()];
				for (int i = 0; i < out.length; i++)
				{
					out[i] = walk(arrivals.get(i).field(), g);
				}
				return out;
			});
			for (int i = 0; i < w.length; i++)
			{
				final Arrival a = arrivals.get(i);
				if ((w[i] == Double.MAX_VALUE) || (((long) a.fee() + door.inside().fee()) > budget))
				{
					continue;
				}
				final double c = a.cost() + w[i] + HOP_COST + (door.inside().fee() * FEE_WEIGHT);
				final Arrival old = best.get(door.spot());
				if ((old != null) && (old.cost() <= c))
				{
					continue;
				}
				final List<Leg> l = new ArrayList<>(a.legs());
				l.add(new Leg(Kind.ENTER, door.guide(), door.inside(), door.link()));
				best.put(door.spot(), new Arrival(AiRoutes.bandField(door.inside().x(), door.inside().y(), door.inside().z(), start.band), c, a.fee() + door.inside().fee(), Collections.unmodifiableList(l), a.legs().isEmpty() ? w[i] : a.firstWalk()));
			}
		}
		return new ArrayList<>(best.values());
	}

	/** The spot inside of an ENTER arrival (its last leg's destination). */
	private static Dest inside(Arrival a)
	{
		return a.legs().get(a.legs().size() - 1).dest();
	}

	/**
	 * 11.12 (owner quiz 11.12c): a point belongs to the place entered at {@code inside} - within {@value #ENTER_REACH} of it and
	 * {@value #ENTER_HEIGHT} in height (the ground above a dungeon is 887 higher at the least, AiSignsRules.DUNGEON_ABOVE).
	 */
	static boolean nearInside(Dest inside, int x, int y, int z)
	{
		return (Math.hypot(x - inside.x(), y - inside.y()) <= ENTER_REACH) && (Math.abs(z - inside.z()) <= ENTER_HEIGHT);
	}

	/** 11.12: a spot of the zone (its centre if it has none) belongs to the place entered at {@code inside}. */
	private static boolean zoneInside(Dest inside, Zone zone)
	{
		if ((zone.spots() == null) || (zone.spots().length == 0))
		{
			return nearInside(inside, zone.x(), zone.y(), zone.z());
		}
		for (int[] s : zone.spots())
		{
			if (nearInside(inside, s[0], s[1], s[2]))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * User quiz 25.12: at most this many arrivals of one question are walked over again around the bot's own closures (~3 ms each, the fields
	 * are kept); the ones after them count as no way.
	 */
	private static final int SHUT_CHECKS = 12;

	/**
	 * User quiz 25.12: the cheapest journey of a bot with closures of its own ({@link AiRoutes#shut}). The fields of the arrivals are shared by
	 * every bot, so they do not know the closures; a walk around them is never shorter, so the arrivals are taken by the shared cost, and
	 * only the ones that may win are walked over again.
	 * @param all the arrivals to look at; @param walk the walking cost from a field to the goal
	 */
	private static Plan around(Reach r, List<Arrival> all, ToDoubleFunction<AiRoutes.Field> walk)
	{
		final List<double[]> order = new ArrayList<>(); // [total by the shared field, index]
		for (int i = 0; i < all.size(); i++)
		{
			final double w = walk.applyAsDouble(all.get(i).field());
			if (w < Double.MAX_VALUE)
			{
				order.add(new double[]
				{
					all.get(i).cost() + w,
					i
				});
			}
		}
		order.sort((a, b) -> Double.compare(a[0], b[0]));
		Plan best = new Plan(Double.MAX_VALUE, List.of(), 0, 0, 0);
		int checks = 0;
		for (double[] o : order)
		{
			if (o[0] >= best.cost())
			{
				break;
			}
			final Arrival a = all.get((int) o[1]);
			double w = walk.applyAsDouble(a.field());
			if (a.field().shut == null)
			{
				if (++checks > SHUT_CHECKS)
				{
					break;
				}
				if (!legsOpen(a.legs(), r.start))
				{
					continue;
				}
				w = walk.applyAsDouble(own(a.field(), r.start.shut));
			}
			if ((w < Double.MAX_VALUE) && ((a.cost() + w) < best.cost()))
			{
				best = new Plan(a.cost() + w, a.legs(), a.fee(), a.legs().isEmpty() ? a.cost() + w : a.firstWalk(), a.legs().isEmpty() ? a.cost() + w : w);
			}
		}
		return best;
	}

	/** The shared field of an arrival as the bot with these closures walks it; a landing among strong monsters stays what it is. */
	private static AiRoutes.Field own(AiRoutes.Field f, AiRoutes.Shut shut)
	{
		return f.landing ? f : AiRoutes.personalField(f.x, f.y, f.z, f.band, shut);
	}

	/** The walks between the teleports of a chain are still there around the closures (the walk to the first one was counted with them). */
	private static boolean legsOpen(List<Leg> legs, AiRoutes.Field start)
	{
		for (int i = 1; i < legs.size(); i++)
		{
			final Dest from = legs.get(i - 1).dest();
			if ((from != null) && (walk(own(arrivalField(from, start.band), start.shut), legs.get(i).tp()) == Double.MAX_VALUE))
			{
				return false;
			}
		}
		return true;
	}

	/** Cheapest journey to the nearest spot of the zone. */
	public static Plan toZone(Reach r, Zone zone)
	{
		final Plan open = toZone(r, zone, f -> f.zoneCost(zone));
		// User quiz 25.12: the place of a quest behind monsters far above the bot - like toPoint, by the last road alone.
		return open.exists() || (r.start.band < 0) || !AiRoutes.placeOnly(zone) ? open : toZone(r, zone, f -> f.lastCost(zone));
	}

	private static Plan toZone(Reach r, Zone zone, ToDoubleFunction<AiRoutes.Field> walk)
	{
		if (r.start.shut != null)
		{
			final List<Arrival> all = new ArrayList<>(r.arrivals);
			for (Arrival a : r.entered)
			{
				if (zoneInside(inside(a), zone))
				{
					all.add(a);
				}
			}
			return around(r, all, walk);
		}
		Plan best = new Plan(Double.MAX_VALUE, List.of(), 0, 0, 0);
		for (Arrival a : r.arrivals)
		{
			if (a.cost() >= best.cost())
			{
				continue;
			}
			final double w = walk.applyAsDouble(a.field());
			if ((w < Double.MAX_VALUE) && ((a.cost() + w) < best.cost()))
			{
				best = new Plan(a.cost() + w, a.legs(), a.fee(), a.legs().isEmpty() ? a.cost() + w : a.firstWalk(), a.legs().isEmpty() ? a.cost() + w : w);
			}
		}
		// 11.12 (owner quiz 11.12c): an entrance only for a zone inside its place, the last walk measured as above (from the spot inside).
		for (Arrival a : r.entered)
		{
			if ((a.cost() >= best.cost()) || !zoneInside(inside(a), zone))
			{
				continue;
			}
			final double w = walk.applyAsDouble(a.field());
			if ((w < Double.MAX_VALUE) && ((a.cost() + w) < best.cost()))
			{
				best = new Plan(a.cost() + w, a.legs(), a.fee(), a.firstWalk(), w);
			}
		}
		return best;
	}

	/**
	 * Cheapest journey to a point (an NPC, a player, a named place). The road exits of the point are found once (nodes within
	 * ENTRY_RADIUS without a cliff; none - the nodes within RELAXED_ENTRY_RADIUS, like AiRoutes for underground places), then each
	 * arrival costs only a look at those nodes.
	 */
	public static Plan toPoint(Reach r, int x, int y, int z)
	{
		final Plan open = toPoint(r, x, y, z, AiRoutes.dangerLevel(x, y, z));
		// User quiz 25.12: monsters far above the bot stand on the last road to a quiet goal - that road only, when no other leads there.
		return open.exists() || (r.start.band < 0) ? open : toPoint(r, x, y, z, AiRoutes.ON_THE_LAST_ROAD);
	}

	private static Plan toPoint(Reach r, int x, int y, int z, int danger)
	{
		final double[][] road = AiGoalRoads.exitTable(x, y, z); // E10: a goal with a goal road is left only along it.
		final double[][][] blind = new double[1][][]; // Found when first needed.
		Plan best = new Plan(Double.MAX_VALUE, List.of(), 0, 0, 0);
		final List<Arrival> all = new ArrayList<>(r.arrivals);
		for (Arrival a : r.entered)
		{
			if (nearInside(inside(a), x, y, z))
			{
				all.add(a); // 11.12 (owner quiz 11.12c): an entrance only for a point inside its place.
			}
		}
		if (r.start.shut != null)
		{
			return around(r, all, f -> f.shut != null ? f.cost(x, y, z, danger) : walkTo(f, danger, road, blind, x, y, z));
		}
		for (Arrival a : all)
		{
			if (a.cost() >= best.cost())
			{
				continue;
			}
			final double w = walkTo(a.field(), danger, road, blind, x, y, z);
			if ((w < Double.MAX_VALUE) && ((a.cost() + w) < best.cost()))
			{
				best = new Plan(a.cost() + w, a.legs(), a.fee(), a.legs().isEmpty() ? a.cost() + w : a.firstWalk(), a.legs().isEmpty() ? a.cost() + w : w);
			}
		}
		return best;
	}

	/**
	 * The walking cost from the field's place to the point (MAX - no way).
	 * @param danger the monsters around the point (AiRoutes.dangerLevel); @param road the exits of its goal roads, {@code null} - none
	 * @param blind the blind exits of the point, one array found at the first need
	 */
	private static double walkTo(AiRoutes.Field f, int danger, double[][] road, double[][][] blind, int x, int y, int z)
	{
		double w = f.straightTo(x, y, z) ? Math.hypot(x - f.x, y - f.y) : Double.MAX_VALUE;
		final double[] dist = f.nodes(danger); // User quiz 25.12: a goal among monsters far above the bot - over one last edge past them.
		if (dist != null)
		{
			double[][] exits = road;
			if ((exits == null) || !AiGoalRoads.reached(exits, dist))
			{
				// E10: no anchor of the goal's roads is reached from this arrival (a town for a red name, a trap) - the blind rule, as before.
				if (blind[0] == null)
				{
					blind[0] = blindExits(x, y, z);
				}
				exits = blind[0];
			}
			for (double[] e : exits)
			{
				final double d = dist[(int) e[0]];
				if (d < Double.MAX_VALUE)
				{
					w = Math.min(w, d + e[1]);
				}
			}
		}
		return w;
	}

	/** Road nodes a point is walked to from: [node id, off-road cost]. */
	static double[][] exits(int x, int y, int z)
	{
		final double[][] road = AiGoalRoads.exitTable(x, y, z); // E10: a goal with a goal road is left only along it (anchor node, road length, no factor).
		return road != null ? road : blindExits(x, y, z);
	}

	/** The blind exit rule: road nodes within ENTRY_RADIUS without a cliff, else within RELAXED_ENTRY_RADIUS - [node id, off-road cost]. */
	private static double[][] blindExits(int x, int y, int z)
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final List<double[]> out = new ArrayList<>();
		for (AiRoutes.Node n : nodes)
		{
			if ((n != null) && AiRoutes.offroad(n.x(), n.y(), n.z(), x, y, z, AiRoutes.ENTRY_RADIUS))
			{
				out.add(new double[]
				{
					n.id(),
					Math.hypot(n.x() - x, n.y() - y) * AiRoutes.OFFROAD
				});
			}
		}
		if (out.isEmpty() && (AiRoutes.closedFloor(x, y, z) == 0))
		{
			for (AiRoutes.Node n : nodes)
			{
				final double d = (n == null) ? Double.MAX_VALUE : Math.hypot(n.x() - x, n.y() - y);
				if (d <= AiRoutes.RELAXED_ENTRY_RADIUS)
				{
					out.add(new double[]
					{
						n.id(),
						d * AiRoutes.RELAXED_OFFROAD
					});
				}
			}
		}
		return out.toArray(new double[0][]);
	}

	/** Budget for fees: the bot's adena minus the reserve (never negative). */
	public static long budget(long adena)
	{
		if (adena == NO_TELEPORT)
		{
			return -1; // ADR-0109: below any fee, the free teleports between the towns too.
		}
		return Math.max(0, adena - RESERVE);
	}

	/** One-call plan for the chat / KB ("как добраться до X"): from (x, y, z) with this adena, SoE as given. */
	public static Plan plan(int x, int y, int z, long adena, int[] soe, int tx, int ty, int tz)
	{
		return plan(x, y, z, 0, adena, soe, tx, ty, tz);
	}

	/** @param level the bot's level (danger-aware walking, AiRoutes.band; 0 = no danger costs) */
	public static Plan plan(int x, int y, int z, int level, long adena, int[] soe, int tx, int ty, int tz)
	{
		return toPoint(reach(AiRoutes.field(x, y, z, level), budget(adena), soe), tx, ty, tz);
	}

	// ---------------------------------------------------------------- named places

	/** A place a player can name: a teleport destination, a hunting zone, a town. */
	public record Place(String name, int x, int y, int z, String kind)
	{
	}

	/** A place with its match score (AiKb.placeScore: 100+ = the whole name is in the text). */
	public record Scored(Place place, int score)
	{
	}

	/**
	 * The place a player named ("Elven Ruins", "эльфийские руины", "крума"): glossary slang of kind "place" adds the game name
	 * («крума» -> Cruma Tower); then teleport destinations (players name places by the gatekeeper lists), hunting zones, towns.
	 * @return the best place, or {@code null}
	 */
	public static Place findPlace(String text)
	{
		final List<Scored> list = findPlaces(text, 1);
		return list.isEmpty() ? null : list.get(0).place();
	}

	/** The best {@code limit} places for the text, one per name, best first. */
	/**
	 * Russian place names with endings ("в круму", "эльфийские руины", "до Хейна"): normalised stem pattern -> the game name.
	 * The glossary has the slang in one form only («крума»); these catch the declined forms of the common places.
	 */
	private static final String[][] PLACE_SLANG =
	{
		{"\\bkrum\\w*",	"cruma tower"},
		{"\\belf\\w* ruin\\w*|\\bruin\\w* elf\\w*",	"elven ruins"},
		{"\\bruin\\w* otchayan\\w*",	"ruins of despair"},
		{"\\bruin\\w* agoni\\w*",	"ruins of agony"},
		{"\\bmurav\\w*",	"ant nest"},
		{"\\bti\\b|\\bgovoryashch\\w* ostrov\\w*|\\btolking\\w*",	"talking island"},
		{"\\bheyn\\w*|\\bhein\\w*",	"heine"},
		{"\\bshut+gart\\w*",	"schuttgart"},
		{"\\brun\\w*\\b(?! ?ruin)",	"rune"},
		{"\\bgludin\\w*",	"gludin"},
		{"\\bgludio\\w*",	"gludio"},
		{"\\bgiran\\w*",	"giran"},
		{"\\bdion\\w*",	"dion"},
		{"\\boren\\w*",	"oren"},
		{"\\baden\\w*",	"aden"},
		{"\\bgoddard\\w*",	"goddard"},
		{"\\bdolin\\w* geroev",	"valley of heroes"},
		{"\\bbashn\\w* slonov\\w*|\\bivory\\w*|\\bbashn\\w* iz slonov\\w*",	"ivory tower"},
		{"\\bkladbishch\\w*",	"cemetery"},
		{"\\bpustyn\\w*",	"desert"},
		{"\\bdvarf\\w*|\\bgnom\\w*",	"dwarven village"},
		{"\\bork\\w* derevn\\w*|\\borkov\\w* derevn\\w*",	"orc village"},
		{"\\btemn\\w* elf\\w*|\\bdark elf\\w*",	"dark elf village"},
		{"\\belf\\w* derevn\\w*|\\bderevn\\w* elf\\w*",	"elven village"},
		{"\\bderevn\\w* ohotnik\\w*|\\bhunters\\w*",	"hunters village"}
	};

	private static final java.util.regex.Pattern[] SLANG_PATTERNS = new java.util.regex.Pattern[PLACE_SLANG.length];
	static
	{
		for (int i = 0; i < PLACE_SLANG.length; i++)
		{
			SLANG_PATTERNS[i] = java.util.regex.Pattern.compile(PLACE_SLANG[i][0]);
		}
	}

	/** The normalised text plus the game names of the place slang in it. */
	static String placeQuery(String text)
	{
		final String n = AiKb.norm(text);
		final StringBuilder qb = new StringBuilder(AiKb.norm(AiKb.expand(text)));
		for (int i = 0; i < PLACE_SLANG.length; i++)
		{
			if (SLANG_PATTERNS[i].matcher(n).find())
			{
				qb.append(' ').append(PLACE_SLANG[i][1]);
			}
		}
		return qb.toString();
	}

	public static List<Scored> findPlaces(String text, int limit)
	{
		final StringBuilder qb = new StringBuilder(placeQuery(text));
		for (Map.Entry<String, List<AiLore.Sense>> e : AiLore.findTerms(text).entrySet())
		{
			for (AiLore.Sense sense : e.getValue())
			{
				if ("place".equals(sense.kind()) && !sense.refs().isEmpty())
				{
					qb.append(' ').append(AiKb.norm(sense.refs().split(" #")[0])); // «крума» -> "cruma tower"
				}
			}
		}
		final String q = qb.toString().trim();
		final List<Scored> out = new ArrayList<>();
		if (q.isBlank())
		{
			return out;
		}
		final Map<String, Scored> best = new HashMap<>();
		for (Teleporter t : _teleporters)
		{
			for (Dest d : t.dests())
			{
				final int s = Math.max(AiKb.placeScore(AiKb.norm(d.name()), q), AiKb.placeScore(AiKb.norm(d.label()), q));
				keep(best, new Place(d.label().isEmpty() ? d.name() : d.label(), d.x(), d.y(), d.z(), "телепорт"), s);
			}
		}
		for (Zone z : AiData.getZones())
		{
			final int[] spot = z.spots()[0];
			keep(best, new Place(z.name(), spot[0], spot[1], spot[2], "место охоты, мобы " + z.lvlMin() + "-" + z.lvlMax() + " ур."), AiKb.placeScore(AiKb.norm(z.name()), q) - 1);
		}
		for (int t = 0; t < AiData.getTowns().size(); t++)
		{
			final AiData.Town town = AiData.getTowns().get(t);
			final String name = AiKb.townName(t);
			keep(best, new Place(name, town.x(), town.y(), town.z(), "город"), AiKb.placeScore(AiKb.norm(name), q) + 2); // A town over its gatekeeper's arrival point.
		}
		out.addAll(best.values());
		out.sort((a, b) -> Integer.compare(b.score(), a.score()));
		// Only real matches: a partial one far below the best is another place sharing a word ("Elven Village" for "Elven Ruins").
		final int top = out.isEmpty() ? 0 : out.get(0).score();
		out.removeIf(p -> (p.score() < 37) || (p.score() < (top - 30)));
		return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
	}

	private static void keep(Map<String, Scored> best, Place place, int score)
	{
		if (score <= 0)
		{
			return;
		}
		final String key = AiKb.norm(place.name());
		final Scored old = best.get(key);
		if ((old == null) || (old.score() < score))
		{
			best.put(key, new Scored(place, score));
		}
	}

	/** The teleporter that flies to a named place (players say "тп в Глудин"): the cheapest destination whose name matches. */
	public record Offer(Teleporter tp, Dest dest)
	{
	}

	/**
	 * Teleports to the place the player named: the destinations within {@value #OFFER_RADIUS} of that place (AiJourney.findPlace),
	 * cheapest first.
	 */
	public static List<Offer> offers(String target)
	{
		final List<Offer> out = new ArrayList<>();
		final Place place = (target == null) || target.isBlank() ? null : findPlace(target);
		if (place == null)
		{
			return out;
		}
		for (Teleporter t : _teleporters)
		{
			for (Dest d : t.dests())
			{
				if ((Math.hypot(d.x() - place.x(), d.y() - place.y()) <= OFFER_RADIUS) && (Math.abs(d.z() - place.z()) < 1500))
				{
					out.add(new Offer(t, d));
				}
			}
		}
		out.sort((a, b) -> Integer.compare(a.dest().fee(), b.dest().fee()));
		return out;
	}

	private static final int OFFER_RADIUS = 3000;

	// ---------------------------------------------------------------- running a plan (first leg)

	public enum Step
	{
		/** Walking to the teleporter (or nothing to do: the plan is walking only). */
		MOVING,
		/** The leg is done (teleported / read SoE): plan again from here. */
		TELEPORTED,
		/** The leg failed (no way to the teleporter, he is not there, the fee): see {@link #lastFailure}. */
		FAILED
	}

	private static final Map<String, String> FAILURES = new ConcurrentHashMap<>();

	/** Why the last {@link #advance} of this bot failed (honest words). */
	static String lastFailure(AiBot bot)
	{
		return FAILURES.getOrDefault(bot.getName(), "");
	}

	/**
	 * Does the first leg of the plan: reads the SoE / casts /unstuck, or walks to the teleporter and pays him (like a player at his
	 * dialog).
	 * @param why what for, in plain Russian ("на охоту: X", "к Biotin")
	 */
	static Step advance(AiBot bot, Player me, Plan plan, String why)
	{
		final Leg leg = plan.first();
		if (leg == null)
		{
			return Step.MOVING;
		}
		if (leg.kind() == Kind.SOE)
		{
			if (bot.useEscapeScroll("journey: " + why))
			{
				bot.noteJourneyEscape(); // Core 07.11c: no second journey escape for a while (no SoE <-> edge-of-town loop).
				bot.getMove().reset();
				log(bot, "read SoE (" + why + "), plan was: " + plan.describe());
				return Step.TELEPORTED;
			}
			return fail(bot, "не смог прочитать Scroll of Escape");
		}
		if (leg.kind() == Kind.UNSTUCK)
		{
			if (bot.castUnstuck("journey: " + why))
			{
				bot.noteJourneyEscape(); // Core 07.11c: see AiBot.escapeArrival.
				bot.getMove().reset();
				log(bot, "cast /unstuck (" + why + "), plan was: " + plan.describe());
				return Step.TELEPORTED;
			}
			return fail(bot, "не смог сделать /unstuck");
		}
		if (leg.kind() == Kind.ENTER)
		{
			return enter(bot, me, plan, leg, why); // 11.12 (owner quiz 11.12c): before the teleporter block - an entrance has no teleport list.
		}
		final Teleporter tp = leg.tp();
		final Dest dest = leg.dest();
		final Npc npc = AiSocial.findNpc(me, (int) Math.min(30_000, Math.hypot(tp.x() - me.getX(), tp.y() - me.getY()) + NPC_SEARCH), n -> (n.getId() == tp.npc()) && (Math.hypot(n.getX() - tp.x(), n.getY() - tp.y()) < NPC_SEARCH));
		final int gx = npc != null ? npc.getX() : tp.x();
		final int gy = npc != null ? npc.getY() : tp.y();
		final int gz = npc != null ? npc.getZ() : tp.z();
		if (Math.hypot(me.getX() - gx, me.getY() - gy) > INTERACT)
		{
			final AiMove.Result r = walkUp(bot, me, gx, gy, gz, "идёт к " + tp.name() + ", чтобы улететь: " + dest.label() + " (" + why + ")");
			if (r == AiMove.Result.BLOCKED)
			{
				return fail(bot, "не дошёл до телепортиста " + tp.name() + " (" + tp.where() + ")");
			}
			return Step.MOVING;
		}
		if (npc == null)
		{
			return fail(bot, "на месте нет телепортиста " + tp.name());
		}
		if (otherFloor(me.getZ(), gz))
		{
			return fail(bot, tp.name() + " стоит на другом этаже (" + tp.where() + ")");
		}
		if (!tp.takes(me.getLevel()))
		{
			return fail(bot, tp.name() + " не пускает выше " + tp.maxLevel() + " уровня");
		}
		if (me.getAdena() < dest.fee())
		{
			return fail(bot, "на телепорт «" + dest.label() + "» у " + tp.name() + " нужно " + dest.fee() + " адены, а у меня " + me.getAdena());
		}
		if (!bot.payAndTeleport(dest.fee(), new Location(dest.x(), dest.y(), dest.z()), npc))
		{
			return fail(bot, tp.name() + " не принял плату за «" + dest.label() + "»");
		}
		bot.getMove().reset();
		bot.event("travel", (dest.fee() > 0 ? "заплатил " + tp.name() + " " + dest.fee() + " адены и улетел" : "попросил " + tp.name() + " перенести меня") + ": " + dest.label() + " (" + why + ")");
		log(bot, "teleport " + tp.name() + " -> " + dest.name() + " fee " + dest.fee() + " (" + why + "), " + (plan.legs().size() - 1) + " leg(s) left of: " + plan.describe());
		FAILURES.remove(bot.getName());
		return Step.TELEPORTED;
	}

	/**
	 * 11.12 (owner quiz 11.12c): the ENTER leg - no doorman plugged: failed with the reason (no walk to a door nobody opens); the entrance
	 * closed for the bot ({@link #open} with its Player): failed; else walk to the entrance NPC like to a teleporter, then the doorman
	 * (AiSignsDungeon: the guide's window) does the rest over the next ticks.
	 */
	private static Step enter(AiBot bot, Player me, Plan plan, Leg leg, String why)
	{
		final Link link = leg.link();
		final Teleporter guide = leg.tp();
		final Dest inside = leg.dest();
		final Doorman doorman = _doorman;
		if ((link == null) || (doorman == null))
		{
			return fail(bot, "не знаю, как войти через " + guide.name() + " в «" + inside.label() + "»: исполнителя входа через NPC нет (" + (link == null ? "нет связи" : "тип " + link.type() + ", условие " + link.cond()) + ")");
		}
		if (!open(link, me))
		{
			return fail(bot, guide.name() + " сейчас не пустит меня в «" + inside.label() + "» (условие " + link.cond() + ")");
		}
		final Npc npc = AiSocial.findNpc(me, (int) Math.min(30_000, Math.hypot(guide.x() - me.getX(), guide.y() - me.getY()) + NPC_SEARCH), n -> (n.getId() == guide.npc()) && (Math.hypot(n.getX() - guide.x(), n.getY() - guide.y()) < NPC_SEARCH));
		final int gx = npc != null ? npc.getX() : guide.x();
		final int gy = npc != null ? npc.getY() : guide.y();
		final int gz = npc != null ? npc.getZ() : guide.z();
		if (Math.hypot(me.getX() - gx, me.getY() - gy) > INTERACT)
		{
			final AiMove.Result r = walkUp(bot, me, gx, gy, gz, "идёт к " + guide.name() + ", чтобы войти: " + inside.label() + " (" + why + ")");
			if (r == AiMove.Result.BLOCKED)
			{
				return fail(bot, "не дошёл до " + guide.name() + " (" + guide.where() + ")");
			}
			return Step.MOVING;
		}
		if (npc == null)
		{
			return fail(bot, "на месте нет " + guide.name());
		}
		if (me.getAdena() < inside.fee())
		{
			return fail(bot, "за вход «" + inside.label() + "» у " + guide.name() + " нужно " + inside.fee() + " адены, а у меня " + me.getAdena());
		}
		final EnterStep s = doorman.enter(bot, me, npc, link, why);
		if ((s == null) || (s.step() == Step.FAILED))
		{
			return fail(bot, s == null ? guide.name() + ": исполнитель входа не ответил" : s.words());
		}
		if (s.step() == Step.MOVING)
		{
			return Step.MOVING;
		}
		bot.getMove().reset();
		bot.event("travel", guide.name() + " впустил меня: " + inside.label() + " (" + why + ")");
		log(bot, "enter " + guide.name() + " -> " + inside.label() + " (" + why + "): " + s.words() + "; plan was: " + plan.describe());
		FAILURES.remove(bot.getName());
		return Step.TELEPORTED;
	}

	/**
	 * User quiz 25.12: up to the NPC who sends the bot on - no step out of the crowd around him ({@link AiMove#goAct}); a walk that says
	 * ARRIVED while the bot is still out of the talk distance goes on right up to him, it is not a tick spent standing.
	 */
	private static AiMove.Result walkUp(AiBot bot, Player me, int x, int y, int z, String why)
	{
		final AiMove.Result r = bot.getMove().goAct(x, y, z, INTERACT - 30, why);
		return closer(r, Math.hypot(me.getX() - x, me.getY() - y)) ? bot.getMove().goAct(x, y, z, INTERACT_CLOSE, why) : r;
	}

	/** @return {@code true} - the walk ended, but the NPC is still farther than {@link #INTERACT} */
	static boolean closer(AiMove.Result r, double left)
	{
		return (r == AiMove.Result.ARRIVED) && (left > INTERACT);
	}

	private static Step fail(AiBot bot, String reason)
	{
		FAILURES.put(bot.getName(), reason);
		log(bot, "leg FAILED: " + reason);
		return Step.FAILED;
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "TRAVEL", "JOURNEY " + text);
		}
	}

	/** Lowercase helper for callers matching names. */
	static String lower(String s)
	{
		return s == null ? "" : s.toLowerCase(Locale.ROOT);
	}
}
