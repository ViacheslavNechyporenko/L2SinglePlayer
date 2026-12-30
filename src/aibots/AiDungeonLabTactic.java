/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1001 (owner's words 26.12 - 27.12 and quiz 28.12): the numbers of a lab group's tactics in a dungeon - who pulls, how many
 * monsters a pull takes, which rooms are of the group's level, when the group waits for mana, where everybody stands at the start.
 * Logic file: only the JDK - no core, no world. The driver (AiDungeonLabDrive) asks, the harness checks every rule here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules of the behaviour {@code AUTO} (ARCHITECTURE 18zzzzg; family {@link AiDungeonLab}), all pure.
 * <ul>
 * <li>A group of up to {@value #CORRIDOR_MAX} pulls a few monsters out of the room and fights them at its pull point; a bigger one
 * clears the room where it stands and walks on (owner 26.12, confirmed 27.12).</li>
 * <li>A pull takes 1 / 2 / 3 / 4 monsters with 1 / 2-3 / 4-5 / 6+ members (instruction 4).</li>
 * <li>A room is the group's when its monsters are from {@value #LEVEL_BELOW} levels below the group's average level to
 * {@value #LEVEL_ABOVE} above it, {@value #LEVEL_ABOVE_BIG} above for a group of more than {@value #CORRIDOR_MAX} (quiz 28.12).</li>
 * <li>Mana before the next pull: with fighters for half of the group or more only the healer is waited for, below
 * {@value #HEALER_MP} %; else every caster needs what the last pull cost it and {@value #MP_SPARE} % of that on top (quiz 28.12).</li>
 * </ul>
 */
final class AiDungeonLabTactic
{
	/** The biggest group that pulls to a corridor. */
	static final int CORRIDOR_MAX = 3;
	static final int LEVEL_BELOW = 3;
	static final int LEVEL_ABOVE = 2;
	static final int LEVEL_ABOVE_BIG = 4;
	/** The pull point is this far before the edge of the room, on the way the group came by (game units). */
	static final int CAMP_GAP = 400;
	/** The leash of a pull point: what comes this close to it is fought (700 caught the monsters of the room itself - run of 26.12). */
	static final int CAMP_RADIUS = 350;
	/** AUTO: the puller goes for the next pull from this HP, percent (instruction 4); a train has its own number, {@code waitHp}. */
	static final int PULLER_HP = 30;
	static final int HEALER_MP = 30;
	static final int MP_SPARE = 25;
	static final int MP_NEED_MAX = 90;
	/** The start: the first member stands on the point, the others around it, {@value #FAN_RING} to a ring, this far apart. */
	static final int FAN_STEP = 120;
	static final int FAN_RING = 8;

	/** Why a walk through a dungeon is over. */
	enum End
	{
		/** The last room of the group's level is cleared. */
		PATH,
		/** Every room of the list is too weak for the group. */
		OUTGREW,
		/** The rooms left are too strong for the group. */
		STRONG,
		/** The group has no room at all. */
		NO_ROOMS
	}

	private static final Pattern LEVEL = Pattern.compile("Lv\\s*(\\d{1,2})");
	private static final Pattern COUNT = Pattern.compile("x\\s*(\\d{1,3})\\s*$");

	private AiDungeonLabTactic()
	{
	}

	/*
	 * ADR-1005: the numbers above are the defaults of the textbook (AiTextbook.KEYS). The lab works by the textbook's draft
	 * (the methods without {@code rules}), the live bots - by its released copy (AiSignsTactic passes it).
	 */
	static boolean corridor(int members)
	{
		return corridor(rules(), members);
	}

	static boolean corridor(AiTextbook.Rules rules, int members)
	{
		return members <= rules.of("corridorMax");
	}

	/** How many monsters one pull takes. */
	static int packSize(int members)
	{
		return packSize(rules(), members);
	}

	static int packSize(AiTextbook.Rules rules, int members)
	{
		return rules.of(members <= 1 ? "pack1" : members <= 3 ? "pack2" : members <= 5 ? "pack4" : "pack6");
	}

	private static final ThreadLocal<Boolean> LIVE = ThreadLocal.withInitial(() -> Boolean.FALSE);

	/**
	 * ADR-1005: the same rules lead a group of the lab and a group of the world's bots (AiSignsWalk) - the lab by the draft of the
	 * textbook, the world's bots by what is released to them. AiSignsWalk switches it on for its own calls of the driver and off after.
	 */
	static boolean live(boolean on)
	{
		final boolean was = LIVE.get();
		LIVE.set(on);
		return was; // The review of 29.12 (third look): the caller puts it back - a nested call does not switch the outer one off.
	}

	private static AiTextbook.Rules rules()
	{
		return LIVE.get() ? AiTextbook.live() : AiTextbook.lab();
	}

	/** The numbers by the textbook: the puller's HP, the healer's mana, how far below the group a room may be. */
	static int pullerHp()
	{
		return rules().of("pullerHp");
	}

	static int healerMp()
	{
		return rules().of("healerMp");
	}

	static int levelBelow()
	{
		return rules().of("levelBelow");
	}

	static int levelAbove(int members)
	{
		final AiTextbook.Rules r = rules();
		return corridor(r, members) ? r.of("levelAbove") : r.of("levelAboveBig");
	}

	/** ADR-1001: the name of a room made from a spawn territory - "Pilgrim's 07" (the dungeon's own word and the number). */
	static String roomName(String dungeon, int number)
	{
		String word = dungeon == null ? "" : dungeon.replace("Necropolis of", "").replace("Catacomb of", "").replace("Necropolis", "").replaceAll("\\b[Tt]he\\b", "").trim();
		if (word.isEmpty())
		{
			word = "Room";
		}
		return word + (number < 10 ? " 0" : " ") + number;
	}

	/** ADR-1001: the radius of a room made from a spawn territory - what its points reach and a little more, 300..1500. */
	static int roomRadius(double reach)
	{
		return (int) Math.max(300, Math.min(1500, Math.round(reach) + 100));
	}

	/** The level of a room by the monsters written to it ("Gigant Slave Lv 21 x3, Hallowed Seer Lv 22 aggr x1"): the average by the
	 * counts, rounded.
	 * @return 0 - the room has no level written
	 */
	static int roomLevel(String mobs)
	{
		if ((mobs == null) || mobs.isBlank())
		{
			return 0;
		}
		long sum = 0;
		long n = 0;
		for (String part : mobs.split(","))
		{
			final Matcher level = LEVEL.matcher(part);
			if (!level.find())
			{
				continue;
			}
			final Matcher count = COUNT.matcher(part.trim());
			final int c = count.find() ? Math.max(1, Integer.parseInt(count.group(1))) : 1;
			sum += (long) Integer.parseInt(level.group(1)) * c;
			n += c;
		}
		return n == 0 ? 0 : (int) Math.round((double) sum / n);
	}

	/** A room of an unknown level fits: nothing says it does not. */
	static boolean fits(int groupLevel, int roomLevel, int members)
	{
		return (roomLevel <= 0) || ((roomLevel >= (groupLevel - levelBelow())) && (roomLevel <= (groupLevel + levelAbove(members))));
	}

	/**
	 * The next room of the list that is of the group's level; the list is walked forward only (owner 26.12: "to the end of the
	 * dungeon, never back to the rooms passed").
	 * @param levels the levels of the group's rooms in the order of its list (0 - unknown)
	 * @param from the first index to look at
	 * @return the index, -1 - none
	 */
	static int nextFit(int[] levels, int from, int groupLevel, int members)
	{
		for (int i = Math.max(0, from); i < levels.length; i++)
		{
			if (fits(groupLevel, levels[i], members))
			{
				return i;
			}
		}
		return -1;
	}

	/** Why no room is left from {@code from} on. */
	static End end(int[] levels, int from, int groupLevel, int members)
	{
		if (levels.length == 0)
		{
			return End.NO_ROOMS;
		}
		boolean weak = true;
		for (int level : levels)
		{
			weak &= (level > 0) && (level < (groupLevel - levelBelow()));
		}
		if (weak)
		{
			return End.OUTGREW;
		}
		for (int i = Math.max(0, from); i < levels.length; i++)
		{
			if (levels[i] > (groupLevel + levelAbove(members)))
			{
				return End.STRONG;
			}
		}
		return End.PATH;
	}

	/**
	 * The mana a caster needs before the next pull, percent of its own.
	 * @param lastSpent what the last pull cost it, percent; below 0 - no pull yet
	 * @param waitMp the group's number for a caster without a measured pull
	 */
	static int manaNeed(int lastSpent, int waitMp)
	{
		return lastSpent < 0 ? waitMp : Math.min(MP_NEED_MAX, lastSpent + (((lastSpent * MP_SPARE) + 99) / 100));
	}

	/**
	 * @param fighters the members that are not casters
	 * @param need {@link #manaNeed} of this member
	 * @return the group waits for this member's mana
	 */
	static boolean waitsMana(int fighters, int members, boolean caster, boolean healer, int mp, int need)
	{
		if (!caster)
		{
			return false;
		}
		if ((fighters * 2) >= members)
		{
			return healer && (mp < healerMp()); // Owner 27.12: fighters enough to kill fast - nobody sits for mana but the healer.
		}
		return mp < need;
	}

	/**
	 * Who pulls: a tank, else a warrior, else a dagger; no melee fighter - the party's leader, else the first (instruction 4: "the
	 * melee fighter pulls; no fighter or alone - it pulls itself").
	 * @param roles AiTactics.Role names of the members alive, in the group's order
	 * @param leader the index of the party's leader in that list, -1 - none
	 * @return the index, -1 for an empty list
	 */
	static int puller(List<String> roles, int leader)
	{
		// Owner 29.12: a fighter pulls, not a caster - a caster only when the group has no fighter (it pulls by a spell, never by hand).
		for (String want : List.of("TANK", "WARRIOR", "DAGGER", "ARCHER", "NUKER", "SUMMONER"))
		{
			final int i = roles.indexOf(want);
			if (i >= 0)
			{
				return i;
			}
		}
		return roles.isEmpty() ? -1 : (leader >= 0) && (leader < roles.size()) ? leader : 0;
	}

	/** Where the n-th member stands at the start, as {dx, dy} from the point: nobody inside another (owner 26.12, 27.12). */
	static int[] fan(int n)
	{
		if (n <= 0)
		{
			return new int[]
			{
				0,
				0
			};
		}
		final int ring = ((n - 1) / FAN_RING) + 1;
		final double a = ((((n - 1) % FAN_RING) * 2 * Math.PI) / FAN_RING) + ((ring % 2) == 0 ? Math.PI / FAN_RING : 0);
		return new int[]
		{
			(int) Math.round(Math.cos(a) * ring * FAN_STEP),
			(int) Math.round(Math.sin(a) * ring * FAN_STEP)
		};
	}
}
