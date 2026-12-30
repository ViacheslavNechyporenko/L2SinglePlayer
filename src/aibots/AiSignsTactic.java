/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1005 (owner 28.12: "teach the usual bots what the lab bots learned... how they act inside, with the packs"): the rules of the
 * dungeon lab (AiDungeonLabTactic) for the live bots in the Seven Signs dungeons, by the released copy of the textbook (AiTextbook).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a live bot in a catacomb or a necropolis takes from the lab, and when it goes there at all.
 * <ul>
 * <li><b>The pack</b>: one pull takes as many monsters as the group can hold - 1 alone, 2 for two or three, 3 for four or five, 4 for
 * more ({@link #crowded}; before: 2 for any party, no rule for a bot alone).</li>
 * <li><b>The level</b>: no new monster above the group's level by more than the lab's number ({@link #tooStrong}); a strong melee
 * class alone - up to its own number (owner 28.12: "a dwarf of 40 in the Brigandine set stands where the monsters are 45").</li>
 * <li><b>The rest</b>: no new pull while the one who pulls is low on HP, or the healer on mana with fighters enough
 * ({@link #rests}).</li>
 * <li><b>Alone</b> (owner's quiz 28.12): only a strong melee class in the weapon and the armor of its grade; a mage - less often;
 * anybody else - with a crew. One that died or fled alone soon after the entry "did not manage": it calls for help - the next
 * outings are with a crew ({@link #solo}, {@link #ended}).</li>
 * <li><b>How often</b> (owner's quiz 28.12: "from half an hour to three hours a day for a bot, every day its own way, not all the
 * time there"): every bot has minutes for the day ({@link #quota}); an outing lasts a part of them, then a pause
 * ({@link #goes}, {@link #outingMs}).</li>
 * </ul>
 * The pull to a corridor point, the choice of the one who pulls and the walk room by room are the lab's own code led over the
 * live groups (AiSignsWalk - AiDungeonLabDrive).
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only. The world around a bot - AiPull.dungeonSkips, AiCoach.soloFit, AiSignsDungeon.
 */
final class AiSignsTactic
{
	/** kb\class_gear.json: the roles that stand in heavy armor and hit in melee, and the dwarves (owner 28.12: "destroyers, gladiators, dwarves - strong dense classes"). */
	static final Set<String> STRONG_ROLES = Set.of("TANK", "WARRIOR", "DUELIST", "POLEARM", "DESTROYER", "DWARF_HEAVY", "DWARF_LIGHT");
	static final Set<String> MAGE_ROLES = Set.of("NUKER", "SUMMONER");
	/** A bot that did not manage alone goes with a crew for this long (ms). */
	static final long HELP_MS = 6 * 3_600_000L;
	/** The look at the dungeons from a town: not more often than this (ms). */
	static final long LOOK_MS = 10 * 60_000L;
	private static final long DAY_MS = 86_400_000L;

	/** Who a bot is for the rule of going alone. */
	enum Solo
	{
		STRONG,
		MAGE,
		NO
	}

	/** A bot's day in the dungeons: the day, the minutes spent, when it last came out, until when it calls for help. */
	private static final class Days
	{
		long day;
		int spent;
		long lastEnd;
		long helpUntil;
	}

	private static final Map<String, Days> DAYS = new ConcurrentHashMap<>();

	private AiSignsTactic()
	{
	}

	private static AiTextbook.Rules rules()
	{
		return AiTextbook.live();
	}

	// ---------------------------------------------------------------- inside

	/** How many monsters one pull of a live group takes. */
	static int pack(int members)
	{
		return AiDungeonLabTactic.packSize(rules(), members);
	}

	/** A monster with this many free aggressive neighbours would bring more than the pack: not taken now. */
	static boolean crowded(int neighbours, int members)
	{
		return neighbours > (pack(members) - 1);
	}

	/**
	 * A monster nobody fights yet is too strong for the group: above its level by more than the lab's number.
	 * @param strongAlone a strong melee class alone (its own, bigger number)
	 */
	static boolean tooStrong(int groupLevel, int mobLevel, int members, boolean strongAlone)
	{
		final AiTextbook.Rules r = rules();
		final int above = strongAlone && (members <= 1) ? Math.max(r.of("soloAbove"), r.of("levelAbove")) : AiDungeonLabTactic.corridor(r, members) ? r.of("levelAbove") : r.of("levelAboveBig");
		return mobLevel > (groupLevel + above);
	}

	/** A mage alone takes only monsters clearly below it. */
	static boolean tooStrongForMage(int level, int mobLevel)
	{
		return mobLevel > (level - rules().of("soloMageBelow"));
	}

	/**
	 * No new pull yet.
	 * @param pullerHp the HP of the one who chooses the monster, percent
	 * @param healerMp the mana of the party's healer near, percent; below 0 - no healer near
	 * @param fighters the members that are no casters
	 */
	static boolean rests(int pullerHp, int healerMp, int fighters, int members)
	{
		final AiTextbook.Rules r = rules();
		return (pullerHp < r.of("pullerHp")) || ((healerMp >= 0) && ((fighters * 2) >= members) && (healerMp < r.of("healerMp")));
	}

	/**
	 * Owner 29.12 ("no clean monster - take the lightest one"): which of the free monsters is taken when none fits the pack.
	 * @param joiners for every candidate, nearest first: how many free monsters would come with it
	 * @return the index of the one with the fewest (the nearest of equals); -1 - one of them fits the pack (the rule chooses), or none
	 */
	static int lightest(int[] joiners, int members)
	{
		int best = -1;
		for (int i = 0; i < joiners.length; i++)
		{
			if (!crowded(joiners[i], members))
			{
				return -1;
			}
			if ((best < 0) || (joiners[i] < joiners[best]))
			{
				best = i;
			}
		}
		return best;
	}

	/** Owner 29.12: the classes that may take the crowd of a room alone - with a polearm, dressed by the grade, buffed. */
	static final Set<String> POLE_ROLES = Set.of("POLEARM", "DESTROYER", "DWARF_HEAVY", "DWARF_LIGHT");
	/** That many buffs on it at least. */
	static final int POLE_BUFFS = 8;

	/**
	 * Owner 29.12 ("one at a time under the ground; the exceptions - a destroyer, a warlord, a dwarf with a polearm, well dressed
	 * by the grade and buffed"): this bot alone is not held by the rule of the pack.
	 * @param need the grade asked of its level (AiCoach.dungeonReady's rule for a strong class)
	 */
	static boolean poleCrowd(String role, boolean polearm, int weaponGrade, int armorGrade, int need, int buffs)
	{
		return (role != null) && POLE_ROLES.contains(role) && polearm && (weaponGrade >= need) && (armorGrade >= need) && (buffs >= POLE_BUFFS);
	}

	// ---------------------------------------------------------------- alone or with a crew

	static Solo soloKind(String role)
	{
		return role == null ? Solo.NO : STRONG_ROLES.contains(role) ? Solo.STRONG : MAGE_ROLES.contains(role) ? Solo.MAGE : Solo.NO;
	}

	/**
	 * May the bot go into a dungeon alone (on top of AiCoach.dungeonReady: a weapon, shots, potions)?
	 * @param weaponGrade the grade of its weapon, {@code armorGrade} - the lowest grade of its armor pieces (-1 - a piece is missing)
	 * @param need the grade of its level (up to C - AiCoach.dungeonReady's rule)
	 * @param help it did not manage alone lately
	 * @param roll 0.. - the same for the bot within an hour (a mage goes one time of several)
	 */
	static boolean solo(Solo kind, int weaponGrade, int armorGrade, int need, boolean help, int roll)
	{
		if (help || (kind == Solo.NO) || (weaponGrade < need))
		{
			return false;
		}
		return kind == Solo.STRONG ? armorGrade >= need : Math.floorMod(roll, Math.max(1, rules().of("soloMageOneIn"))) == 0;
	}

	/** Why not alone (English, for the debug log). */
	static String soloWhy(Solo kind, int weaponGrade, int armorGrade, int need, boolean help)
	{
		return help ? "did not manage alone lately - calls for help" : kind == Solo.NO ? "not a class that stands alone" : weaponGrade < need ? "weapon grade " + weaponGrade + " of " + need : (kind == Solo.STRONG) && (armorGrade < need) ? "armor grade " + armorGrade + " of " + need + " (the whole set)" : "a mage goes alone one time of " + rules().of("soloMageOneIn");
	}

	// ---------------------------------------------------------------- how often

	/** The minutes of this bot in the dungeons on this day: between the two numbers of the textbook, by the name and the day. */
	static int quota(String name, long day)
	{
		final AiTextbook.Rules r = rules();
		final int min = r.of("quotaMin");
		final int max = Math.max(min, r.of("quotaMax"));
		return min + Math.floorMod((name.toLowerCase(java.util.Locale.ROOT).hashCode() * 31) + (int) (day * 2_654_435_761L), (max - min) + 1);
	}

	static long dayOf(long now)
	{
		return now / DAY_MS;
	}

	private static Days days(String name, long now)
	{
		final Days d = DAYS.computeIfAbsent(name.toLowerCase(java.util.Locale.ROOT), k -> new Days());
		final long day = dayOf(now);
		if (d.day != day)
		{
			d.day = day;
			d.spent = 0;
		}
		return d;
	}

	/** Pure: it has minutes left for the day and the pause after the last outing is over. */
	static boolean goes(int spent, int quota, long sinceLastEnd)
	{
		return (spent < quota) && (sinceLastEnd >= (rules().of("gapMin") * 60_000L));
	}

	/** Does the bot go to the dungeons now (a town visit)? */
	static boolean goes(String name, long now)
	{
		final Days d = days(name, now);
		return goes(d.spent, quota(name, d.day), d.lastEnd == 0 ? Long.MAX_VALUE : now - d.lastEnd);
	}

	/** The review of 29.12 (second look): has the bot any of its day's minutes left (a member of a party is asked before the way in too). */
	static boolean hasLeft(String name, long now)
	{
		final Days d = days(name, now);
		return d.spent < quota(name, d.day);
	}

	/** Owner 29.12: what a member whose own time is up does while its party goes on. */
	enum Stay
	{
		FREE,
		PAY,
		LEAVE
	}

	/** A friend is one the bot likes at least this much (AiPersona.affinity; the same number as AiCombat's friend). */
	static final int STAY_FRIEND = 25;
	/** The pay for staying: adena for a minute for every level of the bot, before its greed. */
	static final int STAY_ADENA = 100; // Owner 29.12 (third look): "a good pay".
	/** The leader pays when it keeps at least this many times the pay. */
	static final int STAY_PURSE = 3;

	/**
	 * Owner 29.12 ("it goes for the least outing, and may sit there longer if the others of the group still need it - but it may
	 * ask for extra pay; if they are its friends or clan mates it may stay for free too, by its character"): the own time of a
	 * party member is up and its party goes on.
	 * @param kin the leader is of its clan or a friend
	 * @param greed its greed 0..1, {@code sociability} 0..1
	 * @return for kin - free, unless it is greedy (then for pay); for a stranger - for pay, unless it is generous and sociable (free)
	 */
	static Stay stay(boolean kin, double greed, double sociability)
	{
		return kin ? greed >= 0.7 ? Stay.PAY : Stay.FREE : (greed <= 0.3) && (sociability >= 0.5) ? Stay.FREE : Stay.PAY;
	}

	/** The pay it asks for {@code minutes} more: by its level and its greed. */
	static long stayPrice(int level, int minutes, double greed)
	{
		return Math.round(Math.max(1, level) * (double) STAY_ADENA * Math.max(1, minutes) * (0.5 + Math.max(0, Math.min(1, greed))));
	}

	/** The leader pays for it: it keeps {@value #STAY_PURSE} times the pay at least. */
	static boolean paysStay(long leaderAdena, long price)
	{
		return leaderAdena >= (price * STAY_PURSE);
	}

	/** The pause after an outing (ms). */
	static long gapMs()
	{
		return rules().of("gapMin") * 60_000L;
	}

	/**
	 * Pure: how long an outing lasts (ms) - between the two numbers of the textbook, not over what is left of the day's minutes
	 * (but never under the least: a shorter one is not worth the way).
	 */
	static long outingMs(int left, int roll)
	{
		final AiTextbook.Rules r = rules();
		final int min = r.of("outingMin");
		final int max = Math.max(min, r.of("outingMax"));
		return Math.max(min, Math.min(left, min + Math.floorMod(roll, (max - min) + 1))) * 60_000L;
	}

	static long outingMs(String name, long now, int roll)
	{
		final Days d = days(name, now);
		return outingMs(quota(name, d.day) - d.spent, roll);
	}

	/** Pure: an outing alone that ended so did not work - the bot calls for help. */
	static boolean failed(String endKey, int minutes, boolean alone)
	{
		return alone && ("death".equals(endKey) || "panic".equals(endKey)) && (minutes < rules().of("soloFailMin"));
	}

	/**
	 * AiSignsDungeon.endOuting: the minutes are counted to the bot's day; a quick death or flight alone - help is called for
	 * {@link #HELP_MS}.
	 * @return it calls for help from now on
	 */
	static boolean ended(String name, String endKey, int minutes, boolean alone, long now)
	{
		final Days d = days(name, now);
		d.spent += Math.max(0, minutes);
		d.lastEnd = now;
		final boolean help = failed(endKey, minutes, alone);
		if (help)
		{
			d.helpUntil = now + HELP_MS;
		}
		if (AiDebugLog.on(name))
		{
			AiDebugLog.log(name, "SIGNS", "OUTING DAY " + d.spent + " of " + quota(name, d.day) + " min today, the next outing not before " + rules().of("gapMin") + " min" + (help ? "; alone it did not work (" + endKey + " after " + minutes + " min) - with a crew for the next " + (HELP_MS / 3_600_000L) + " h" : ""));
		}
		return help;
	}

	/** It did not manage alone lately: with a crew now. */
	static boolean help(String name, long now)
	{
		return now < days(name, now).helpUntil;
	}

	/** "37 of 120 min today" - for the debug log. */
	static String dayText(String name, long now)
	{
		final Days d = days(name, now);
		return d.spent + " of " + quota(name, d.day) + " min today";
	}

	/** The harness: nobody has a day. */
	static void forget()
	{
		DAYS.clear();
	}

	// ---------------------------------------------------------------- the walk by the rooms (AiSignsWalk)

	/** The number of a group of the world for the lab's driver: below zero - the lab's own groups are 1..9. */
	static int walkKey(int leaderObjectId)
	{
		return -1 - (leaderObjectId & 0x3fffffff);
	}

	/**
	 * The order a group walks the rooms of a dungeon in: from where it stands to the nearest room, from that one to the nearest
	 * of the rest, and so on - the lab's "forward only" on a dungeon nobody ordered by hand.
	 * @param points the middles of the rooms {x, y}
	 * @return the indexes of the rooms in the order of the walk
	 */
	static int[] walkOrder(int[][] points, int x, int y)
	{
		final int[] out = new int[points.length];
		final boolean[] used = new boolean[points.length];
		long cx = x;
		long cy = y;
		for (int n = 0; n < out.length; n++)
		{
			int best = -1;
			double near = Double.MAX_VALUE;
			for (int i = 0; i < points.length; i++)
			{
				final double d = Math.hypot(points[i][0] - cx, points[i][1] - cy);
				if (!used[i] && (d < near))
				{
					near = d;
					best = i;
				}
			}
			used[best] = true;
			out[n] = best;
			cx = points[best][0];
			cy = points[best][1];
		}
		return out;
	}
}
