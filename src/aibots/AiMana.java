/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 07.12b (user quiz 07.12): the mana of the mystics - no hits by hand on a hunt, a rest at 15 % MP up to a random 50-70 %, the
 * fight finished by a cast / a mana potion / the hand, Recharge of the Elders on the party's mystics.
 * Logic file: no core calls - getters of Player / Summon / Skill, AiBot.victimOf, JDK random; the actions are the bodies' (AiHunt,
 * AiBot, AiCombat, AiRaid).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * Core 07.12b (user quiz 07.12) - the mana of the mystics (one definition: {@link AiGroup#isMystic} - the human, elven, dark elven and
 * orc mystics and all their professions).
 * <ul>
 * <li><b>The hand</b> ({@link #hand}): a mystic does not hit monsters by hand on a hunt - the autoplay brings it in range and the auto
 * skills cast. Exceptions: the Olympiad; the last resort of the ladder ({@link Step#HAND}). The fighters - as before.</li>
 * <li><b>The rest</b>: out of mana ({@link #out}: MP at {@value #REST_AT} or below, or no MP for any of its attack skills - review
 * 07.12) - the mystic finishes its monster and sits; it stands at a random share {@value #STAND_MIN}-{@value #STAND_MAX} picked at
 * every sitting ({@link #sitDown}) and not before its MP pays for a skill ({@link #rested}).</li>
 * <li><b>Must fight</b> ({@link #mustFight}): it may not sit (and stands up) while a monster is on it, on its pet, on a healer / mystic
 * of the party that no standing fighter holds, or on a fighter below {@value #FIGHTER_LOW_HP} of HP that nobody helps. A fighter with
 * its own monster is no reason to stand.</li>
 * <li><b>The ladder</b> ({@link #step}): MP for a skill - cast; else a mana potion (only while it must fight or must sit but may not,
 * at most {@value #POTIONS_PER_FIGHT} a fight - the count ends with the fight or a sitting); none left - the hand; the fight over -
 * sit. A summoner's live pet finishes it: no potion, no hand. A mystic out of mana never stands idle.</li>
 * <li><b>Recharge</b> ({@link #rechargeTarget}): an Elder / Oracle with skill {@value #RECHARGE} fills a party mystic below
 * {@value #RECHARGE_BELOW} of MP while its own MP is above {@value #RECHARGE_KEEP}: at a raid boss the healer first, then the nukers,
 * then the other mystics; never itself, never a class that has Recharge (the skill's condition).</li>
 * </ul>
 * Kept in memory only (one per bot, AiBot.getMana): the stand threshold of this rest, the potions of this fight, the last resort.
 */
final class AiMana
{
	/** MP share at or below which a mystic rests (user quiz 07.12; was 0.25 in AiHunt). */
	static final double REST_AT = 0.15;
	/** The stand threshold of a rest is random within this range (user quiz 07.12), picked at every sitting. */
	static final double STAND_MIN = 0.50;
	static final double STAND_MAX = 0.70;
	/** A live player's stand threshold (it is not one of the bots) - the old field rest value. */
	static final double NOT_A_BOT_STAND = 0.70;
	/** Agent's assumption (07.12b): mana potions a mystic drinks in one fight it cannot leave, before the hand. */
	static final int POTIONS_PER_FIGHT = 3;
	/** A fighter below this HP share with a monster on it and nobody helping - the resting mystic must stand. */
	static final double FIGHTER_LOW_HP = 0.40;
	/** Recharge (dist\game\data\stats\skills\01000-01099.xml: targetType ONE, castRange 400, hitTime 6000, reuseDelay 12000). */
	static final int RECHARGE = 1013;
	/** Agent's assumption (07.12b): a mystic below this MP share is recharged... */
	static final double RECHARGE_BELOW = 0.40;
	/** ...by a caster whose own MP is above this share. */
	static final double RECHARGE_KEEP = 0.50;
	/** On a hunt: the skill's cast range - no walk to the target. */
	static final int RECHARGE_RANGE = 400;
	/** Agent's assumption (07.12b): at a raid boss the target may be this far - the core walks into the cast range (PlayerAI.thinkCast). */
	static final int RECHARGE_RAID_RANGE = 600;

	/** What a mystic low on mana does this tick. */
	enum Step
	{
		/** Not a mystic, or MP above {@link #REST_AT}: the usual hunt. */
		HUNT,
		/** Low, but MP for a skill: the auto skills finish the fight. */
		CAST,
		/** Low, no MP for a skill, must fight: a mana potion. */
		POTION,
		/** Low, no MP, no potion (or the fight's potions drunk), must fight: the hand - the last resort. */
		HAND,
		/** Low, no MP: the summoner's live pet finishes the fight. */
		PET,
		/** Low and free to sit. */
		SIT
	}

	/** Whom a monster pressing the bot's party fights. */
	enum Victim
	{
		ME,
		MY_PET,
		/** A healer / buffer / mystic of the party. */
		SUPPORT,
		FIGHTER,
		/** A party mate's pet. */
		OTHER
	}

	/**
	 * One monster on the bot or its party: whom it fights, that one's HP share, and whether a standing fighter of the party (other than
	 * the victim) holds it as the target.
	 */
	record Hit(Victim victim, double victimHp, boolean held)
	{
	}

	/** A party member for Recharge: me, dead, mystic, healer, support, has Recharge itself, MP share, distance from the caster. */
	record Mate(boolean me, boolean dead, boolean mystic, boolean healer, boolean support, boolean hasRecharge, double mp, double distance)
	{
	}

	private volatile double _standAt = NOT_A_BOT_STAND;
	private int _potions;
	private volatile boolean _lastResort;
	private Step _step = Step.HUNT;

	// ---------------------------------------------------------------- pure rules

	/** May the bot hit monsters by hand: a fighter - yes; on the Olympiad - yes; a mystic - only in the last resort. */
	static boolean hand(boolean mystic, boolean olympiad, boolean lastResort)
	{
		return !mystic || olympiad || lastResort;
	}

	/**
	 * ADR-0055 (owner report 12.12: "the mages with a cursed weapon do not hit monsters by hand"): the holder of a cursed weapon hits
	 * with it whatever its class - the core lets it cast nothing but the sword's own skills (Player#useMagic: Void Burst / Void Flow),
	 * so a mystic without the hand stood with a target and did nothing.
	 */
	static boolean hand(boolean mystic, boolean olympiad, boolean lastResort, boolean cursed)
	{
		return cursed || hand(mystic, olympiad, lastResort);
	}

	/**
	 * ADR-0055: the mana of a mystic means nothing while it holds a cursed weapon (it fights by hand) - not "out of mana", no rest
	 * for the mana, no mana potion, no last resort.
	 */
	static boolean manaMatters(boolean mystic, boolean cursed)
	{
		return mystic && !cursed;
	}

	/** MP share of a creature (0 with no max). */
	static double share(double current, double max)
	{
		return max <= 0 ? 0 : current / max;
	}

	/** A mystic at {@value #REST_AT} of MP or below. */
	static boolean low(boolean mystic, double mp)
	{
		return mystic && (mp <= REST_AT);
	}

	/** The stand threshold for a random number 0..1: {@value #STAND_MIN} + rnd x ({@value #STAND_MAX} - {@value #STAND_MIN}). */
	static double standPick(double rnd)
	{
		return STAND_MIN + (Math.max(0, Math.min(1, rnd)) * (STAND_MAX - STAND_MIN));
	}

	/**
	 * Must the bot fight (it may not sit, a resting one stands up): a monster on it or its pet; on a healer / mystic of the party that
	 * no standing fighter holds; on a fighter below {@value #FIGHTER_LOW_HP} of HP that nobody helps.
	 */
	static boolean mustFight(List<Hit> hits)
	{
		for (Hit h : hits)
		{
			if ((h.victim() == Victim.ME) || (h.victim() == Victim.MY_PET))
			{
				return true;
			}
			if ((h.victim() == Victim.SUPPORT) && !h.held())
			{
				return true;
			}
			if ((h.victim() == Victim.FIGHTER) && (h.victimHp() < FIGHTER_LOW_HP) && !h.held())
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Core 07.12b (review 07.12): a mystic is out of mana at {@value #REST_AT} of MP or below, or when it has an attack skill on auto use
	 * ({@code armed}) and its MP pays for none of them ({@code canCast} false) - a mystic of a low level holds little MP: at 16-30 % the
	 * skill may cost more than is left. With no attack skill - the MP share only.
	 */
	static boolean out(boolean mystic, double mp, boolean armed, boolean canCast)
	{
		return mystic && ((mp <= REST_AT) || (armed && !canCast));
	}

	/** Core 07.12b (review 07.12): rested for the mana - not a mystic, or MP at the rest's stand threshold AND enough for a skill (if armed). */
	static boolean rested(boolean mystic, double mp, double standAt, boolean armed, boolean canCast)
	{
		return !mystic || ((mp >= standAt) && (!armed || canCast));
	}

	/** Core 07.12b: the ladder with the MP share only, free to sit (the rule of the first version; the harness). */
	static Step step(boolean mystic, double mp, boolean canCast, boolean target, boolean mustFight, boolean petAlive, long potions, int used)
	{
		return step(mystic, mp, false, canCast, target, mustFight, true, petAlive, potions, used);
	}

	/**
	 * The ladder of a mystic out of mana ({@link #out}): it never stands idle - it sits, casts, drinks or hits.
	 * @param mystic {@link AiGroup#isMystic}
	 * @param mp the MP share
	 * @param armed an attack skill on auto use
	 * @param canCast MP enough for one of its auto skills
	 * @param target its live monster target
	 * @param mustFight {@link #mustFight}
	 * @param canSit the rest is allowed here and now (review 07.12: no aggressive monster close, no "rest does not heal" pause, not in a
	 *            siege - AiHunt.canSit); {@code false} - "must sit but may not": a potion, then the hand, as when it must fight
	 * @param petAlive a summoner's live servitor
	 * @param potions mana potions in the bag
	 * @param used potions drunk this fight
	 */
	static Step step(boolean mystic, double mp, boolean armed, boolean canCast, boolean target, boolean mustFight, boolean canSit, boolean petAlive, long potions, int used)
	{
		if (!out(mystic, mp, armed, canCast))
		{
			return Step.HUNT;
		}
		if (!target && !mustFight && canSit)
		{
			return Step.SIT;
		}
		if (canCast)
		{
			return Step.CAST;
		}
		if (petAlive)
		{
			return Step.PET;
		}
		if (!mustFight && canSit)
		{
			return Step.SIT; // Its monster fights somebody else who holds it: the party finishes it.
		}
		if ((potions > 0) && (used < POTIONS_PER_FIGHT))
		{
			return Step.POTION;
		}
		return Step.HAND;
	}

	/**
	 * The party mystic to recharge, or -1: the caster above {@value #RECHARGE_KEEP} of MP; a live mystic other than the caster, without
	 * Recharge itself, below {@value #RECHARGE_BELOW} of MP, within {@value #RECHARGE_RANGE} ({@value #RECHARGE_RAID_RANGE} at a raid
	 * boss). Order: at a raid boss the healer, then the nukers (mystics that are no support), then the other mystics; the lowest MP first.
	 */
	static int rechargeTarget(double myMp, boolean raid, List<Mate> mates)
	{
		if (myMp <= RECHARGE_KEEP)
		{
			return -1;
		}
		final int range = raid ? RECHARGE_RAID_RANGE : RECHARGE_RANGE;
		int best = -1;
		int bestRank = Integer.MAX_VALUE;
		double bestMp = Double.MAX_VALUE;
		for (int i = 0; i < mates.size(); i++)
		{
			final Mate m = mates.get(i);
			if (m.me() || m.dead() || !m.mystic() || m.hasRecharge() || (m.mp() >= RECHARGE_BELOW) || (m.distance() > range))
			{
				continue;
			}
			final int rank = raid && m.healer() ? 0 : !m.support() ? 1 : 2;
			if ((rank < bestRank) || ((rank == bestRank) && (m.mp() < bestMp)))
			{
				best = i;
				bestRank = rank;
				bestMp = m.mp();
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- state of one bot

	/** A rest starts: the stand threshold of this rest is picked, the fight's potions and the last resort are over. */
	synchronized void sitDown()
	{
		_standAt = standPick(ThreadLocalRandom.current().nextDouble());
		_potions = 0;
		_lastResort = false;
	}

	/** The MP share this bot stands up at (the threshold of its current / last rest). */
	double standAt()
	{
		return _standAt;
	}

	/** The step of this tick with the fight going on ({@link #update(Step, boolean)}). */
	synchronized Step update(Step step)
	{
		return update(step, false);
	}

	/**
	 * The step of this tick: the last resort is on only while the step is {@link Step#HAND}. The fight's potions end with a sitting or,
	 * Core 07.12b (review 07.12), with the fight - {@code fightOver}: nothing it must fight and the core's combat stance gone
	 * (AiHunt.manaFight); the next fight may take {@value #POTIONS_PER_FIGHT} again without a sitting between.
	 * @return the step before
	 */
	synchronized Step update(Step step, boolean fightOver)
	{
		final Step was = _step;
		_step = step;
		_lastResort = step == Step.HAND;
		if ((step == Step.SIT) || fightOver)
		{
			_potions = 0;
		}
		return was;
	}

	synchronized void drank()
	{
		_potions++;
	}

	synchronized int potionsUsed()
	{
		return _potions;
	}

	boolean lastResort()
	{
		return _lastResort;
	}

	// ---------------------------------------------------------------- over Player (getters only)

	/**
	 * May this bot hit monsters by hand now ({@link #hand}). {@code armed} - it has an attack skill on auto use; a mystic with none could
	 * never finish a monster (agent's assumption 07.12b: it counts as the last resort). ADR-0117 (user quiz 25.12): so does a healer whose
	 * only attack skill is for the undead, against anything else.
	 */
	boolean hand(Player p, boolean armed)
	{
		return hand(AiGroup.isMystic(p), p.isInOlympiadMode(), _lastResort || !armed, p.isCursedWeaponEquipped());
	}

	/** ADR-0055: a mystic whose mana counts now ({@link #manaMatters}: not while it holds a cursed weapon). */
	static boolean mysticOnMana(Player p)
	{
		return manaMatters(AiGroup.isMystic(p), p.isCursedWeaponEquipped());
	}

	/** The MP share a player stands up at: a bot - its rest's threshold, a live player {@value #NOT_A_BOT_STAND}. */
	static double standAt(Player p)
	{
		final AiBot bot = p == null ? null : AiBotManager.getInstance().getBot(p.getName());
		return bot == null ? NOT_A_BOT_STAND : bot.getMana().standAt();
	}

	/**
	 * The MP cost of the cheapest attack skill on auto use the player knows (AiReflex.refreshAutoSkills), or -1 with none. A skill dearer
	 * than the whole MP bar never counts (it could never be paid). ADR-0117: nor does a skill that does not work on the race of its target -
	 * an Oracle whose only attack skill is Disrupt Undead has nothing to cast at an orc.
	 */
	static int cheapestCast(Player p)
	{
		return cheapestCast(p, p.getTarget() instanceof Creature c ? c : null);
	}

	/** ADR-0117: {@link #cheapestCast(Player)} against this target ({@code null} - a skill for one race only does not count). */
	static int cheapestCast(Player p, Creature target)
	{
		int best = -1;
		for (Integer id : p.getAutoUseSettings().getAutoSkills())
		{
			final Skill s = p.getKnownSkill(id);
			if ((s == null) || !AiTactics.fitsRace(s, target))
			{
				continue;
			}
			final int cost = s.getMpConsume() + s.getMpInitialConsume();
			if ((cost <= p.getMaxMp()) && ((best < 0) || (cost < best)))
			{
				best = cost;
			}
		}
		return best;
	}

	/** An attack skill on auto use it can ever pay ({@link #cheapestCast}). */
	static boolean armed(Player p)
	{
		return cheapestCast(p) >= 0;
	}

	/** ADR-0117: the same against this target. */
	static boolean armed(Player p, Creature target)
	{
		return cheapestCast(p, target) >= 0;
	}

	/** Its MP pays for one of its auto attack skills now. */
	static boolean canCast(Player p)
	{
		final int cost = cheapestCast(p);
		return (cost >= 0) && (p.getCurrentMp() >= cost);
	}

	/** Core 07.12b (review 07.12): a mystic out of mana ({@link #out}: at {@value #REST_AT} or below, or no MP for any of its attack skills). */
	static boolean lowOnMana(Player p)
	{
		final int cost = cheapestCast(p);
		return out(mysticOnMana(p), share(p.getCurrentMp(), p.getMaxMp()), cost >= 0, (cost >= 0) && (p.getCurrentMp() >= cost));
	}

	/** Rested for the mana ({@link #rested}): not a mystic, or MP at its stand threshold and enough for one of its attack skills. */
	static boolean manaRested(Player p)
	{
		final int cost = cheapestCast(p);
		return rested(mysticOnMana(p), share(p.getCurrentMp(), p.getMaxMp()), standAt(p), cost >= 0, (cost >= 0) && (p.getCurrentMp() >= cost));
	}

	/** The {@link Hit} of a monster pressing {@code me} or its party (AiHunt.pressing). */
	static Hit hit(Player me, Monster m)
	{
		final Creature victim = AiBot.victimOf(m);
		final Victim kind;
		double hp = 1;
		if (victim == me)
		{
			kind = Victim.ME;
		}
		else if ((victim instanceof Summon s) && (s.getOwner() == me))
		{
			kind = Victim.MY_PET;
		}
		else if (victim instanceof Player p)
		{
			kind = AiGroup.isMystic(p) || AiGroup.isSupport(p) ? Victim.SUPPORT : Victim.FIGHTER;
			hp = share(p.getCurrentHp(), p.getMaxHp());
		}
		else
		{
			kind = Victim.OTHER;
		}
		boolean held = false;
		if (me.isInParty())
		{
			for (Player q : me.getParty().getMembers())
			{
				if ((q != victim) && !q.isDead() && !q.isSitting() && !AiGroup.isMystic(q) && (q.getTarget() == m))
				{
					held = true;
					break;
				}
			}
		}
		return new Hit(kind, hp, held);
	}

	/** The {@link Mate} of a party member for {@link #rechargeTarget}. */
	static Mate mate(Player me, Player p)
	{
		return new Mate(p == me, p.isDead(), AiGroup.isMystic(p), AiGroup.isHealer(p), AiGroup.isSupport(p), p.getKnownSkill(RECHARGE) != null, share(p.getCurrentMp(), p.getMaxMp()), me.calculateDistance3D(p));
	}
}
