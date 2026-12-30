/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0114 (user 25.12: "2 mages and a cleric, 2 mages and a warrior - what for?"): who levels with whom on the hunting spots.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The make-up of a party that levels on a spot, from level {@link AiGroup#YOUNG_BELOW} (raids, sieges, fights and Seven Signs crews have rules
 * of their own; a party with a live player and a young party too).
 * <ul>
 * <li><b>Mages</b>: 1-2 nukers and one who fills their mana (Shillien Elder first, then Elven Elder). Nobody else (ADR-0130, user 26.12: "Bishops,
 * Warcryers, Overlords, Prophets look for melee fighters; with mages - only the mana help"): no patience, friendship or luck changes it.</li>
 * <li><b>Fighters</b>: 2-3 and one healer (Cleric, Bishop, Prophet; then an Elder); 4-6 and two healers, three with six fighters. One knight,
 * one buffer (shaman, Overlord, Warcryer) at most; with him 3-6 fighters, mostly 4-6 (ADR-0135). With a spoiler among them the mana help is as welcome as a healer (ADR-0130).</li>
 * <li><b>On the average</b>: these are weights, not bans. {@link Style#SECOND} and {@link Style#MIXED} come after a while of looking, for a
 * clanmate or a friend, or by luck. Hard are only the level band, the size, "a healer without mana help and a buffer never with mages alone" and "a
 * Shillien Oracle / Elder never hunts alone".</li>
 * </ul>
 * Logic file (CLAUDE.md 2.3): getters of Player only; everything but {@link #unit} is pure (harness tools\party_mix_test).
 */
final class AiPartyMix
{
	enum Kind
	{
		NUKER,
		FIGHTER,
		TANK,
		HEALER,
		CHARGER,
		BUFFER
	}

	/** How a party agrees with the table. */
	enum Style
	{
		/** By the table. */
		NORMAL,
		/** An Elder heals fighters: fine, but the mages come first. */
		SECOND,
		/** Mages and fighters together. */
		MIXED,
		/** Never. */
		BAD
	}

	/** One member: his class, level and whether he is a mystic. */
	record Unit(int cls, int level, boolean mystic)
	{
		Kind kind()
		{
			return kindOf(cls, mystic);
		}
	}

	/** @param refusal null - may join; @param score the more the better */
	record Verdict(String refusal, int score, Style style)
	{
	}

	private static final Set<Integer> SHILLIEN = Set.of(42, 43, 112);
	private static final Set<Integer> CHARGERS = Set.of(29, 30, 105, 42, 43, 112);
	private static final Set<Integer> PROPHETS = Set.of(17, 98);
	/** Cleric, Bishop, Prophet, Cardinal, Hierophant. A Prophet keeps the heals of the Cleric (levels 20-35) and learns no new ones. */
	private static final Set<Integer> HEALERS = Set.of(15, 16, 97, 17, 98);
	private static final Set<Integer> BUFFERS = Set.of(50, 51, 52, 115, 116);
	/** Scavenger, Bounty Hunter, Fortune Seeker: Spoil and Sweeper eat the mana. */
	private static final Set<Integer> SPOILERS = Set.of(54, 55, 117);
	private static final Set<Integer> TANKS = Set.of(4, 5, 6, 19, 20, 32, 33, 90, 91, 99, 106);

	static final int MAX_NUKERS = 2;
	static final int MAX_FIGHTERS = 6;
	static final int SMALL_FIGHTERS = 3;
	static final int SAME_FIGHTERS = 3;
	/** ADR-0135: a fighter and a party with a buffer are so much dearer to each other (a point is a thousand of distance). */
	static final int BUFFED_SCORE = 15;
	/** ADR-0135: ... and a buffer goes to the bigger party: points for each of its fighters. */
	static final int BUFFER_A_FIGHTER = 5;
	/** Mages and fighters together: a small party only. */
	static final int MAX_MIXED = 4;

	/** An Elder looks for mages this long before the fighters. */
	static final long SECOND_AFTER_MS = 180_000;
	/** Nobody by the table for this long: mages and fighters together ({@link Style#MIXED}). */
	static final long EXCEPTION_AFTER_MS = 600_000;
	/** A window of luck (an exception right away) is rolled once in this time. */
	static final long LUCK_ROLL_MS = 600_000;
	static final double LUCK = 0.10;
	/** A party that is broken by the table (two mages without mana help, a healer with nobody to heal) waits this long for the missing one. */
	static final long BROKEN_MS = 600_000;

	private AiPartyMix()
	{
	}

	static Kind kindOf(int cls, boolean mystic)
	{
		return CHARGERS.contains(cls) ? Kind.CHARGER : HEALERS.contains(cls) ? Kind.HEALER : BUFFERS.contains(cls) ? Kind.BUFFER : TANKS.contains(cls) ? Kind.TANK : mystic ? Kind.NUKER : Kind.FIGHTER;
	}

	/** A Shillien Oracle / Elder / Saint: never hunts alone (user 25.12). */
	static boolean shillien(int cls)
	{
		return SHILLIEN.contains(cls);
	}

	static Unit unit(Player p)
	{
		return new Unit(p.getPlayerClass().getId(), p.getLevel(), AiGroup.isMystic(p));
	}

	static List<Unit> units(List<Player> members)
	{
		return members.stream().map(AiPartyMix::unit).toList();
	}

	static int count(List<Unit> units, Kind kind)
	{
		return (int) units.stream().filter(u -> u.kind() == kind).count();
	}

	/** Fighters with the knight. */
	static int fighters(List<Unit> units)
	{
		return count(units, Kind.FIGHTER) + count(units, Kind.TANK);
	}

	static int healers(List<Unit> units)
	{
		return count(units, Kind.HEALER) + count(units, Kind.CHARGER);
	}

	/** Healers so many fighters want. */
	static int healersFor(int fighters)
	{
		return fighters <= 0 ? 0 : fighters <= SMALL_FIGHTERS ? 1 : 2;
	}

	/** Healers so many fighters take at most. */
	static int healersMax(int fighters)
	{
		return fighters >= MAX_FIGHTERS ? 3 : Math.max(1, healersFor(fighters));
	}

	/** Pure: what kind of party this is. Two mages without mana help are BAD: a lone mage levels alone and goes on looking. */
	static Style style(List<Unit> units)
	{
		final int nukers = count(units, Kind.NUKER);
		final int fighters = fighters(units);
		final int healers = healers(units);
		final int buffers = count(units, Kind.BUFFER);
		if ((nukers > MAX_NUKERS) || (fighters > MAX_FIGHTERS) || (count(units, Kind.TANK) > 1) || (buffers > 1) || (healers > healersMax(fighters)))
		{
			return Style.BAD;
		}
		for (Unit u : units)
		{
			if ((u.kind() == Kind.FIGHTER) && (units.stream().filter(o -> o.cls() == u.cls()).count() > SAME_FIGHTERS))
			{
				return Style.BAD;
			}
		}
		if ((nukers + fighters) == 0)
		{
			return units.size() <= 1 ? Style.NORMAL : Style.BAD; // Two supports: nobody to help.
		}
		if ((nukers > 0) && (fighters > 0))
		{
			return (nukers + fighters) > MAX_MIXED ? Style.BAD : Style.MIXED;
		}
		if (nukers > 0)
		{
			final boolean charged = count(units, Kind.CHARGER) > 0;
			return (count(units, Kind.HEALER) + buffers) > 0 ? Style.BAD : (nukers > 1) && !charged ? Style.BAD : Style.NORMAL;
		}
		return (count(units, Kind.CHARGER) > 0) && !spoils(units) ? Style.SECOND : Style.NORMAL;
	}

	/** Pure, ADR-0130: a spoiler among them. */
	static boolean spoils(List<Unit> units)
	{
		return units.stream().anyMatch(u -> SPOILERS.contains(u.cls()));
	}

	/** Pure, ADR-0130: a healer without mana help or a buffer left with mages only (the fighters are gone, a quest pack is over): it goes to look for fighters. */
	static boolean misplaced(Unit me, List<Unit> party)
	{
		return ((me.kind() == Kind.HEALER) || (me.kind() == Kind.BUFFER)) && (count(party, Kind.NUKER) > 0) && (fighters(party) == 0);
	}

	/**
	 * Pure: may the joiner come to these members, and how good it is.
	 * @param bond a clanmate or a friend; @param waited how long the joiner looks for a party; @param ownerWaited the same of the one who
	 *            posted, counted while he is alone; @param luck one of them has a window of luck; @param target how many fighters the party wants
	 */
	static Verdict judge(Unit joiner, List<Unit> members, boolean bond, long waited, long ownerWaited, boolean luck, int target)
	{
		for (Unit m : members)
		{
			final int band = joiner.mystic() || m.mystic() ? AiGroup.BAND_MYSTIC : AiGroup.BAND;
			if (Math.abs(m.level() - joiner.level()) > band)
			{
				return no("разница уровней " + Math.abs(m.level() - joiner.level()) + " больше " + band);
			}
		}
		final List<Unit> after = new ArrayList<>(members);
		after.add(joiner);
		final Style style = after.size() > AiGroup.MAX_MEMBERS ? Style.BAD : style(after);
		final Kind kind = joiner.kind();
		if (style == Style.BAD)
		{
			return no("такой состав не нужен");
		}
		final boolean fighter = (kind == Kind.FIGHTER) || (kind == Kind.TANK);
		if (fighter && (fighters(members) >= Math.max(1, target)))
		{
			return no("бойцов хватает");
		}
		// The patience of the one who settles for less: the joiner and, while he is alone, the one who posted.
		final long patience = members.size() == 1 ? Math.min(waited, ownerWaited) : waited;
		if (style == Style.SECOND)
		{
			final boolean lone = members.size() == 1;
			final long elder = kind == Kind.CHARGER ? waited : lone && (members.get(0).kind() == Kind.CHARGER) ? ownerWaited : Long.MAX_VALUE;
			if (!bond && !luck && (elder < SECOND_AFTER_MS))
			{
				return no("сначала ищет магов");
			}
		}
		else if ((style == Style.MIXED) && (!bond || !luck || (patience < EXCEPTION_AFTER_MS)))
		{
			return no("маги и физы порознь");
		}
		int score = switch (style)
		{
			case NORMAL -> 100;
			case SECOND -> 70;
			default -> 10;
		};
		score += bond ? 20 : 0;
		score += needs(kind, members) ? 15 : 0;
		score += fighter && buffed(members) ? BUFFED_SCORE : kind == Kind.BUFFER ? fighters(members) * BUFFER_A_FIGHTER : 0;
		if ((kind == Kind.CHARGER) ? shillien(joiner.cls()) : (members.size() == 1) && shillien(members.get(0).cls()))
		{
			score += count(after, Kind.NUKER) > 0 ? 10 : 0; // Shillien Elder before Elven Elder for the mages: Empower.
		}
		if (PROPHETS.contains(joiner.cls()) && (healers(members) == 0))
		{
			score -= 5; // Weaker heals: better as the second healer.
		}
		return new Verdict(null, score, style);
	}

	private static Verdict no(String why)
	{
		return new Verdict(why, 0, Style.BAD);
	}

	/** Pure: the party lacks exactly this one: mana for the mages, a healer for the fighters, somebody to hit for a lone support. */
	static boolean needs(Kind kind, List<Unit> members)
	{
		final int nukers = count(members, Kind.NUKER);
		final int fighters = fighters(members);
		return switch (kind)
		{
			case CHARGER -> healers(members) < (nukers > 0 ? 1 : healersFor(fighters));
			case HEALER -> (nukers == 0) && (healers(members) < healersFor(fighters));
			case BUFFER -> false;
			default -> (nukers + fighters) == 0;
		};
	}

	/** Pure: whom the party calls now, in words of the post; null - it is complete. */
	static String need(List<Unit> members, int target)
	{
		final int nukers = count(members, Kind.NUKER);
		final int fighters = fighters(members);
		final int healers = healers(members);
		if ((nukers > 0) && (fighters > 0))
		{
			return healers == 0 ? "лекарь" : null;
		}
		if (nukers > 0)
		{
			return count(members, Kind.CHARGER) == 0 ? "заливка для магов" : nukers < MAX_NUKERS ? "маг" : null;
		}
		return fighters == 0 ? "кто-нибудь с уроном" : healers < healersFor(fighters) ? (spoils(members) ? "лекарь или заливка" : "лекарь") : fighters < target ? "боец" : null;
	}

	/** Pure: the party makes no sense any more (after somebody left); null - it does. */
	static String broken(List<Unit> members)
	{
		if ((count(members, Kind.NUKER) + fighters(members)) == 0)
		{
			return "в группе некому бить";
		}
		return (count(members, Kind.NUKER) > 1) && (fighters(members) == 0) && ((healers(members) + count(members, Kind.BUFFER)) == 0) ? "маги без заливки" : null;
	}

	/** Pure: how many fighters a leader gathers. @param roll 0-1; @param fat he hunts where the monsters have x2 HP and more */
	static int target(double roll, boolean fat)
	{
		return fat ? (roll < 0.30 ? SMALL_FIGHTERS : roll < 0.50 ? 4 : roll < 0.70 ? 5 : MAX_FIGHTERS) : roll < 0.65 ? SMALL_FIGHTERS : roll < 0.80 ? 4 : roll < 0.92 ? 5 : MAX_FIGHTERS;
	}

	/**
	 * Pure, ADR-0135 (user 26.12: "Warcryers are to level with the melee, their buffs are great for fighters", "big parties for the Warcryers"):
	 * how many fighters a party with a shaman, an Overlord or a Warcryer gathers - 3-6, mostly 4-6, wherever it hunts.
	 */
	static int buffedTarget(double roll)
	{
		return roll < 0.15 ? SMALL_FIGHTERS : roll < 0.40 ? 4 : roll < 0.65 ? 5 : MAX_FIGHTERS;
	}

	/** Pure, ADR-0135: a shaman, an Overlord or a Warcryer among them. */
	static boolean buffed(List<Unit> units)
	{
		return count(units, Kind.BUFFER) > 0;
	}

	/** Pure: "N2 F0 H0 C1 B0" - the key of the make-up in the statistics (a knight is a fighter). */
	static String key(List<Unit> units)
	{
		return "N" + count(units, Kind.NUKER) + " F" + fighters(units) + " H" + count(units, Kind.HEALER) + " C" + count(units, Kind.CHARGER) + " B" + count(units, Kind.BUFFER);
	}
}
