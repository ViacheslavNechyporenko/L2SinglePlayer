/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0109 (user 24.12: "Execution Grounds is a popular place on the real servers, I found almost nobody there"): the popular hunting
 * places. The choice of a zone by level knows the level, the road and the crowd, so a place far from a teleporter stays empty and no place
 * is ever full. A place of kb\popular_places.json pulls the bots whose level it fits until it has its number of them.
 * User 24.12 ("Orc Barracks is empty, the monsters are x2 there, a very good place for fighters, small groups can press the fat ones"):
 * the fat zones (kb\fat_zones.json, monsters with x2 HP) - lone fighters and small fighter groups like them, a lone mystic is not called.
 * Logic file (CLAUDE.md 2.3): no Mobius core API - only the numbers AiHunt gives.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

final class AiPopular
{
	private static final Logger LOGGER = Logger.getLogger(AiPopular.class.getName());

	/** Levels of mismatch a popular place takes off: more than the longest road to one (Execution Grounds ~2.7) and the usual gap to the next zone. */
	static final double PULL = 5;
	/** Levels of mismatch a full place adds: the usual choice does not go over its number either. */
	static final double FULL = 8;
	/** Levels per bot for one monster of the zone (0.1 a bot in a zone of 50): the zones of one place fill by their size. */
	static final double SPREAD = 5;
	/** User 25.12 ("100 bots, or 1000 more?"): however few bots there are, a place takes one party - as many as the smallest and the biggest one of Cruma Tower. */
	static final int FEW_FROM = 6;
	static final int FEW_TO = 9;
	/** ... and however many there are, so many monsters are left for a bot (unless the file itself names more bots). */
	static final int MOBS_A_BOT = 2;
	/** From so many times more bots than in the file a zone of a place is counted too: full with a bot for {@value #MOBS_A_BOT} monsters. */
	static final double CROWDED_SERVER = 1.1;
	/** The monsters of a zone the KB does not count. */
	static final int USUAL_MOBS = 50;
	/** User 24.12: 3-6 fighters; ADR-0114 (user 25.12): with their 1-3 healers - up to nine. */
	static final int PACK_MAX = 9;
	/** Levels of mismatch a fat zone takes off for a lone fighter and a fighter group. */
	static final double FAT_LIKE = 1.5;
	/** ADR-0114 (user 25.12): ... and so much for a party of 4-6 fighters - fat monsters are what it is gathered for. */
	static final double FAT_LIKE_BIG = 3;
	/** Levels a fat zone adds for a lone mystic: twice the mana a monster. */
	static final double FAT_LONE_MYSTIC = 3;
	/** Levels a fat zone full of aggressive monsters (share 1.0) adds for a lone fighter: he keeps to its edge. */
	static final double FAT_LONE_AGGRO = 4;

	/**
	 * A popular place: its hunting zones and how many bots it wants - it calls new ones below {@code from}; a party may fill it up to
	 * {@code to}, and those already there stay up to {@code to}; both follow the number of bots on the server ({@link AiPopular#from}). {@code priority} (by hand, 0 - usual) - levels the place pulls stronger, and
	 * that many levels above its window it still calls (never a bot below its window: the monsters would be too strong). {@code mystics} (user
	 * 25.12: Field of Silence, monsters with half of the HP) - it calls only lone mystics and parties of mostly mystics. {@code min} and
	 * {@code max} (user 25.12: Cruma Tower - fighters, 6-9 together; Sea of Spores - at most two mages and mana help; max 0 - any) - the size of a party it calls.
	 */
	record Place(String name, Set<Integer> zones, int from, int to, int priority, boolean mystics, int min, int max)
	{
		boolean sized()
		{
			return max > 0;
		}

		/** Bots gather a party for it first: it does not call a lone one. */
		boolean gathers()
		{
			return sized() && (min > 1);
		}

		/** Does it call these bots into its zone: the size it names, mystics or (a place that gathers) mostly fighters; else - the rule of the fat zones. */
		boolean suits(Hunter who, int zone)
		{
			if (mystics && !who.mostlyMystics())
			{
				return false;
			}
			if (sized())
			{
				return (who.size() >= min) && (who.size() <= max) && (mystics || who.mostlyFighters());
			}
			return !fat(zone) || who.forFat() || who.melee(); // ADR-0116: a fighter with his healer too.
		}
	}

	/**
	 * Who chooses a zone: the bots with it (1 - alone) and how many of them hit with a weapon (no mystics). ADR-0116: {@code blades} - the
	 * fighters without a bow, {@code shooters} - the bows and the nukers (healers and buffers are in neither).
	 */
	record Hunter(int size, int fighters, int blades, int shooters)
	{
		Hunter(int size, int fighters)
		{
			this(size, fighters, fighters, size - fighters);
		}

		/** ADR-0116: more melee fighters than bows and nukers, up to a full party - they want x2-x4 monsters everywhere ({@link AiFatMobs}). */
		boolean melee()
		{
			return (blades > shooters) && (size <= PACK_MAX);
		}

		boolean loneMystic()
		{
			return (size == 1) && (fighters == 0);
		}

		/** A lone fighter or a small group of mostly fighters: a popular place of fat monsters calls only them. */
		boolean forFat()
		{
			return size == 1 ? fighters == 1 : pack();
		}

		boolean mostlyMystics()
		{
			return (fighters * 2) < size;
		}

		boolean mostlyFighters()
		{
			return (fighters * 2) > size;
		}

		boolean pack()
		{
			return (size > 1) && (size <= PACK_MAX) && mostlyFighters();
		}
	}

	/**
	 * What {@link AiRoutes#chooseZone} adds to the choice by level: {@code pull} - zone id -> levels taken off by a popular place, below 0 -
	 * added by a full one; {@code taste} - zone id -> levels a fat zone adds (below 0 - liked); {@code who} - who chooses, {@code null} - not told.
	 */
	record Call(Map<Integer, Double> pull, Map<Integer, Double> taste, Hunter who)
	{
		static final Call NONE = new Call(Map.of(), Map.of(), null);
	}

	private static volatile List<Place> _places = List.of();
	/** Zone id -> its priority (only above 0). */
	private static volatile Map<Integer, Integer> _priority = Map.of();
	/** Zone id -> monsters in it. */
	private static volatile Map<Integer, Integer> _mobs = Map.of();
	/** The fat zones: id -> share of aggressive monsters. */
	private static volatile Map<Integer, Double> _fat = Map.of();

	/** The bots on the server the numbers of the file are written for ({@code bots}); 0 - the numbers do not depend on it. */
	private static volatile int _norm;
	/** The bots on the server now; 0 - not told yet, the numbers are taken as they are in the file. */
	private static volatile int _population;

	private AiPopular()
	{
	}

	/** Reads kb\fat_zones.json; no file - no fat zones. @param aggro the known zones: id -> share of aggressive monsters */
	static void loadFat(Object root, Map<Integer, Double> aggro)
	{
		final Map<Integer, Double> fat = new HashMap<>();
		for (Object z : root == null ? List.of() : AiData.getList(root, "zones"))
		{
			final Double share = aggro.get(AiData.getInt(z, "id"));
			if (share != null)
			{
				fat.put(AiData.getInt(z, "id"), share);
			}
			else
			{
				LOGGER.warning("AiPopular: fat zone " + AiData.getInt(z, "id") + " is unknown, skipped - run kb\\tools\\kb_fat_zones.py again.");
			}
		}
		_fat = Map.copyOf(fat);
	}

	/** A zone where at least half of the monsters have x2 HP and more. */
	static boolean fat(int zone)
	{
		return _fat.containsKey(zone);
	}

	/**
	 * Reads kb\popular_places.json; unknown zones and broken places are skipped with a warning, no file - no popular places.
	 * @param mobs the known zones: id -> monsters in it
	 */
	static void load(Object root, Map<Integer, Integer> mobs)
	{
		final Set<Integer> known = mobs.keySet();
		final Map<Integer, Integer> priorities = new HashMap<>();
		final List<Place> places = new ArrayList<>();
		final Set<Integer> taken = new LinkedHashSet<>();
		for (Object p : root == null ? List.of() : AiData.getList(root, "places"))
		{
			final String name = AiData.getString(p, "name", "?");
			final Set<Integer> zones = new LinkedHashSet<>();
			for (Object id : AiData.getList(p, "zones"))
			{
				final int zone = id instanceof Number n ? n.intValue() : 0;
				if (known.contains(zone) && taken.add(zone))
				{
					zones.add(zone);
				}
				else
				{
					LOGGER.warning("AiPopular: " + name + " - zone " + id + " is unknown or belongs to another place, skipped.");
				}
			}
			final int from = AiData.getInt(p, "from");
			final int to = AiData.getInt(p, "to");
			if (zones.isEmpty() || (from < 1) || (to < from))
			{
				LOGGER.warning("AiPopular: " + name + " - no zones or a wrong number of bots (" + from + "-" + to + "), skipped.");
				continue;
			}
			final int priority = Math.max(0, AiData.getInt(p, "priority"));
			final List<?> group = AiData.getList(p, "group");
			final int min = (group.size() == 2) && (group.get(0) instanceof Number n) ? n.intValue() : 1;
			final int max = (group.size() == 2) && (group.get(1) instanceof Number n) ? n.intValue() : 0;
			final boolean sized = (min >= 1) && (max >= min) && (max <= AiGroup.MAX_MEMBERS);
			if (!sized && !group.isEmpty())
			{
				LOGGER.warning("AiPopular: " + name + " - a wrong group " + group + ", any party is called.");
			}
			places.add(new Place(name, Set.copyOf(zones), from, to, priority, "mystics".equals(AiData.getString(p, "for", "")), sized ? min : 1, sized ? max : 0));
			if (priority > 0)
			{
				zones.forEach(z -> priorities.put(z, priority));
			}
		}
		_norm = root == null ? 0 : Math.max(0, AiData.getInt(root, "bots"));
		_mobs = Map.copyOf(mobs);
		_priority = Map.copyOf(priorities);
		_places = List.copyOf(places);
	}

	static List<Place> places()
	{
		return _places;
	}

	static boolean any()
	{
		return !_places.isEmpty() || !_fat.isEmpty();
	}

	/** How many bots the server has: the numbers of the places follow it ({@link #from}, {@link #to}). */
	static void population(int bots)
	{
		_population = bots;
	}

	/** The place calls new bots below this number: the one of the file for its usual server, less or more with the bots there are. */
	static int from(Place place)
	{
		return scaled(place, place.from(), FEW_FROM);
	}

	/** The most bots the place takes, as {@link #from}. */
	static int to(Place place)
	{
		return scaled(place, place.to(), FEW_TO);
	}

	private static int scaled(Place place, int number, int few)
	{
		return Math.max(Math.min(few, number), (int) Math.round(number * times(place))); // A place written smaller than a party stays so.
	}

	/** How many times more bots than in the file the place takes now (below 1 - fewer): as the server has, while the monsters are enough. */
	private static double times(Place place)
	{
		if ((_norm < 1) || (_population < 1))
		{
			return 1;
		}
		final double times = (double) _population / _norm;
		if (times <= 1)
		{
			return times;
		}
		final int mobs = place.zones().stream().mapToInt(z -> _mobs.getOrDefault(z, USUAL_MOBS)).sum();
		return Math.min(times, Math.max(1, (double) mobs / MOBS_A_BOT / place.to()));
	}

	/** Does the popular zone call a bot of this level: its window, wider upwards by the priority set by hand. */
	static boolean calls(AiData.Zone zone, int level)
	{
		return AiRoutes.fits(zone, level) || ((zone.lvlMedian() < level) && AiRoutes.fits(zone.lvlMedian() + _priority.getOrDefault(zone.id(), 0), zone.lvlMin(), level));
	}

	/** Pure (harness): does the place take {@code mine} more bots with {@code here} others in it? {@code inside} - they hunt there already. */
	static boolean takes(Place place, int here, int mine, boolean inside)
	{
		return (inside || (here < from(place))) && ((here + mine) <= to(place));
	}

	/**
	 * Pure (harness): the zones of the popular places - with room they pull, full ones push away (taken only when nothing else is left).
	 * A fat zone calls only lone fighters and small fighter groups ({@link Hunter#forFat}): for the others it is chosen by the usual rules.
	 * @param heads zone id -> other bots there; @param who the bot with its party; @param now the bot's zone (0 - none)
	 */
	static Call call(Map<Integer, Integer> heads, Hunter who, int now)
	{
		final Map<Integer, Double> taste = new HashMap<>();
		for (Map.Entry<Integer, Double> z : _fat.entrySet())
		{
			final double t = taste(who, z.getValue());
			if (t != 0)
			{
				taste.put(z.getKey(), t);
			}
		}
		return new Call(pull(heads, who, now), taste, who);
	}

	/** Pure (harness): levels a fat zone with this share of aggressive monsters adds for the hunter, below 0 - it is liked. */
	static double taste(Hunter who, double aggroShare)
	{
		if (who.loneMystic())
		{
			return FAT_LONE_MYSTIC;
		}
		return who.size() == 1 ? (aggroShare * FAT_LONE_AGGRO) - FAT_LIKE : who.pack() ? (who.fighters() > AiPartyMix.SMALL_FIGHTERS ? -FAT_LIKE_BIG : -FAT_LIKE) : 0; // A group without a healer is kept off the aggressive ones by AiHunt.
	}

	/** User 25.12: a zone of the lists - a popular place or a fat zone; a party the bots made keeps the floor of a lone bot for it (AiHunt.zoneFloor). */
	static boolean listed(int zone)
	{
		return fat(zone) || (placeOf(zone) != null);
	}

	/** The popular place of the zone, {@code null} - none. */
	static Place placeOf(int zone)
	{
		for (Place place : _places)
		{
			if (place.zones().contains(zone))
			{
				return place;
			}
		}
		return null;
	}

	/** Does any place that gathers a party ({@link Place#gathers}) call this level: asked before the bots are counted. */
	static boolean gathersAt(int level)
	{
		return _places.stream().anyMatch(p -> p.gathers() && callsAny(p, level));
	}

	private static boolean callsAny(Place place, int level)
	{
		return place.zones().stream().map(AiData::getZone).anyMatch(z -> (z != null) && calls(z, level));
	}

	/**
	 * User 25.12 (Cruma Tower: fighters, 6-9 together): the place these bots gather a party for where they are - it calls their level and has
	 * room for the smallest party it takes; {@code null} - none. {@code heads}, {@code who}, {@code now} as in {@link #call}.
	 */
	static Place gather(Map<Integer, Integer> heads, Hunter who, int now, int level)
	{
		for (Place place : _places)
		{
			if (place.gathers() && who.mostlyFighters() && (who.size() <= place.max()) && callsAny(place, level))
			{
				final int here = place.zones().stream().mapToInt(z -> heads.getOrDefault(z, 0)).sum();
				if (takes(place, here, Math.max(place.min(), who.size()), place.zones().contains(now)))
				{
					return place;
				}
			}
		}
		return null;
	}

	/** Pure (harness), {@link #call}: zone id -> levels of mismatch taken off, below 0 - added. */
	static Map<Integer, Double> pull(Map<Integer, Integer> heads, Hunter who, int now)
	{
		final int mine = who.size();
		final Map<Integer, Double> out = new HashMap<>();
		for (Place place : _places)
		{
			int here = 0;
			for (int zone : place.zones())
			{
				here += heads.getOrDefault(zone, 0);
			}
			final boolean room = takes(place, here, mine, place.zones().contains(now));
			final boolean crowded = times(place) >= CROWDED_SERVER; // Else one zone of a big place gets a bot for every monster.
			for (int zone : place.zones())
			{
				if (!room || (crowded && (zone != now) && (((heads.getOrDefault(zone, 0) + mine) * MOBS_A_BOT) > _mobs.getOrDefault(zone, USUAL_MOBS))))
				{
					out.put(zone, -(crowded ? Math.max(FULL, heads.getOrDefault(zone, 0) * AiRoutes.CROWD_LEVELS) : FULL)); // On a crowded server not less than the crowd of a usual zone adds.
				}
				else if (place.suits(who, zone))
				{
					out.put(zone, Math.max(0, (PULL + place.priority()) - ((heads.getOrDefault(zone, 0) * SPREAD) / Math.max(1, _mobs.getOrDefault(zone, USUAL_MOBS)))));
				}
			}
		}
		return out;
	}
}
