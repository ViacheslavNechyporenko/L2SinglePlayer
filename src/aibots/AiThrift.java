/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1011 (owner quiz 01.01.2027: "half of the income" / "from grade C the weapon and the full set of its grade, a real set; No grade and D -
 * the weapon and the body armor" / "speed potions, scrolls and mana potions, not the buffs" / "raid, siege, PvP, catacombs"): the thrift of a
 * bot that is not dressed for its level yet - what it saves on, so that the adena goes to the gear.
 * Logic (CLAUDE.md 2.3): no Mobius core API - AiBrain.Snapshot, AiCraftGrade, AiSupply.
 */
package org.l2jmobius.gameserver.aibots;

/**
 * The thrift (ADR-1011). A bot is <b>dressed</b> ({@link #dressed}) when it wears a lasting weapon of the grade of its level (a Shadow weapon
 * of a coupon is not one) and, below C, the body armor of that grade (chest and legs, a full armor is both); from C - the full set of its
 * table in that grade (AiCraftGrade.armorGrade). Until then ({@link #on}):
 * <ul>
 * <li>the shots, the pet's supplies, the attack reagents and the CP potions of a trip cost at most {@code ThriftSharePercent} (50) % of what
 * the bot earned in the fight hours since it last paid for them ({@link #allowance}, AiSupply.plan); a line the allowance does not pay an
 * hour of starts no trip of its own and does not hold the bot out of a party (AiSupply.paused);</li>
 * <li>a mystic buys plain spiritshots, not the blessed ones ({@link #shot});</li>
 * <li>no speed potions, no mana potions, {@value #RES_CARRY} resurrection scrolls, not 20 (AiBrain.planTrip, AiSupply.catalogue).</li>
 * </ul>
 * The HP potions and the ore of the buffs are never cut ({@link #capped}). At a raid, a siege, in PvP and in the catacombs the allowance is
 * not counted (AiSupply.Meter.lavish; the stock before a raid / siege / festival - {@code prep} of AiSupply.plan).
 */
final class AiThrift
{
	/** The resurrection scrolls a thrifty bot carries (a dressed one - AiRevive.RES_CARRY). */
	static final int RES_CARRY = 2;
	/** The allowance grows for this many fight hours at most - a bot long out of town does not spend a day's income at once. */
	static final double MAX_HOURS = 4;
	/** The fight hours a bot starts with (a new one, the server restarted) - it is not left without shots for its first hours. */
	static final double START_HOURS = 2;
	/** {@link AiSupply.Rates#allowance()}: nothing is counted (the income is not measured yet; a raid, a siege, PvP, the catacombs). */
	static final long FREE = -1;

	private AiThrift()
	{
	}

	/** life.ini ThriftSharePercent above 0 and the bot is not {@link #dressed}. */
	static boolean on(AiBrain.Snapshot s)
	{
		return (AiLife.thriftSharePercent() > 0) && (s != null) && (s.profile() != null) && !dressed(s);
	}

	/**
	 * The bot wears what its level asks for: a lasting weapon of the level's grade and - No grade, D - the chest and the legs of that grade
	 * (an empty slot is not dressed at any grade), from C - the whole set of its table (AiCraftGrade.armorGrade: every slot the set names).
	 */
	static boolean dressed(AiBrain.Snapshot s)
	{
		final int grade = AiBrain.gradeForLevel(s.level());
		if (!worn(s, "weapon", grade))
		{
			return false;
		}
		if (grade < AiCraftGrade.GRADE_C)
		{
			return worn(s, "chest", grade) && worn(s, "legs", grade);
		}
		return AiCraftGrade.armorGrade(s) >= grade;
	}

	/** The slot holds a lasting piece of the grade or above (Snapshot.worn: the score's billions are the grade, 0 - empty). */
	private static boolean worn(AiBrain.Snapshot s, String slot, int grade)
	{
		final int at = s.worn() == null ? -1 : AiBrain.worstSlot(slot, s.worn());
		return (at >= 0) && (s.worn()[at] > 0) && ((s.worn()[at] / 1_000_000_000L) >= grade);
	}

	/** The groups the allowance pays: everything but the HP potions (survival) and the ore of the buffs (owner: "not on the buffs"). */
	static boolean capped(AiSupply.Group group)
	{
		return (group != AiSupply.Group.HP) && (group != AiSupply.Group.BUFF);
	}

	/** The shots the bot buys for its weapon: AiBrain.shotFor, a thrifty mystic - the plain spiritshots of the grade. */
	static int shot(AiBrain.Snapshot s)
	{
		return shot(s, false);
	}

	/** @param prep the stock before a raid / siege / festival - the blessed ones as ever */
	static int shot(AiBrain.Snapshot s, boolean prep)
	{
		return !prep && s.profile().mage() && on(s) ? AiBrain.plainSpiritshotFor(s.weaponGrade()) : AiBrain.shotFor(s.profile(), s.weaponGrade());
	}

	/**
	 * The adena a thrifty bot may pay for the capped groups now: {@code share} % of its income an hour for the fight hours since it last
	 * paid, {@link #MAX_HOURS} at most. {@link #FREE} - the income is not known, or the share is off.
	 */
	static long allowance(double incomePerHour, double fightHours, int share)
	{
		if ((incomePerHour < 0) || (share <= 0))
		{
			return FREE;
		}
		return Math.round((incomePerHour * Math.min(100, share) * Math.max(0, Math.min(MAX_HOURS, fightHours))) / 100.0);
	}

	/** The fight hours a payment of so much adena takes off ({@link #allowance} backwards); 0 - nothing is counted. */
	static double hoursPaid(long adena, double incomePerHour, int share)
	{
		return (adena <= 0) || (incomePerHour <= 0) || (share <= 0) ? 0 : (adena * 100.0) / (incomePerHour * Math.min(100, share));
	}

	/** The allowance of the bot by its rates, {@link #FREE} when the thrift is off for it (dressed, {@code prep}) or nothing is counted. */
	static long allowance(AiBrain.Snapshot s, AiSupply.Rates r, boolean prep)
	{
		return prep || (r.allowance() < 0) || !on(s) ? FREE : r.allowance();
	}
}
