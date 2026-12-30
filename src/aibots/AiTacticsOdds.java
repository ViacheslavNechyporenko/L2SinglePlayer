/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11c (user 19.11 quiz): combat by the guides - will a skill land / hit at all (the core's own formulas), how many tries a
 * fight, the sleeping target nobody hits, Trance only in PvP, who is stronger (retreat by the odds and the character).
 * Body file (CLAUDE.md 2.3): core calls allowed - stats, formulas of the core, skills.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.actor.instance.SiegeFlag;
import org.l2jmobius.gameserver.entity.item.enums.ShotType;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.stats.BaseStat;
import org.l2jmobius.gameserver.mechanics.stats.Formulas;
import org.l2jmobius.gameserver.mechanics.stats.Stat;

/**
 * The odds of a fight (ARCHITECTURE 18zh).
 * <ul>
 * <li><b>Landing chance</b> of an effect skill, as {@code Formulas#calcEffectSuccess} counts it (checked 19.11):
 * {@code ((magic level - target level + 3) x lvlBonusRate + activateRate + 30 - target's base stat) x element x trait x M.Atk/M.Def x
 * debuff vulnerability}, clamped to the skill's / server's min and max ({@code Player.ini} 0 / 25 %).</li>
 * <li><b>Hit chance</b> of a damage spell, as {@code Formulas#calcMagicSuccess}: a miss of 1.3^(target level - magic level) %.</li>
 * <li><b>Tries</b> (user 19.11): below {@value #MIN_LAND} % never; a control skill below {@value #GOOD_LAND} % once a fight ("Anchor, Doom,
 * Root - once a fight is worth it"), {@value #GOOD_LAND}-{@value #GREAT_LAND} % twice, above three times; other debuffs twice; a spell
 * that misses more than {@value #MAX_MISS} % of its casts is not cast.</li>
 * <li><b>Sleep</b> (user 19.11): a target in Trance / Sleep is not hit (any damage wakes it) - the others switch to the next enemy or
 * put non-damage debuffs on it; Trance only on players (and NPCs of a siege), never on monsters and raid bosses.</li>
 * <li><b>Odds and character</b> (user 19.11 "оценка + характер, некоторые не отступают вовсе; хилы всегда аккуратны"): the power of the
 * two sides near; a bot losing clearly retreats, the threshold by its bravery; the stubborn never retreat; healers always early.</li>
 * </ul>
 */
final class AiTacticsOdds
{
	static final double MIN_LAND = 5;
	static final double GOOD_LAND = 12;
	static final double GREAT_LAND = 20;
	static final double MAX_MISS = 30;
	/** Trance (kb\class_tactics.json "pvpOnly" overrides). */
	private static volatile Set<Integer> PVP_ONLY = Set.of(1394);

	/** Bot name -> "target object id:skill id" -> tries this fight. */
	private static final Map<String, Map<String, Integer>> TRIES = new ConcurrentHashMap<>();

	private AiTacticsOdds()
	{
	}

	static void setPvpOnly(Set<Integer> ids)
	{
		PVP_ONLY = Set.copyOf(ids);
	}

	// ---------------------------------------------------------------- the core's formulas

	/** The skill puts an effect that has to land (a debuff with an activate rate). */
	static boolean rolls(Skill s)
	{
		final int rate = s.getActivateRate();
		return (rate >= 0) && (rate <= 99) && (s.getBasicProperty() != BaseStat.NONE);
	}

	/** The expected landing chance in % (100 when the skill does not roll). */
	static double landChance(Player me, Creature target, Skill s)
	{
		if ((target instanceof Door) || (target instanceof SiegeFlag) || target.isDoor())
		{
			return 0;
		}
		if (!rolls(s))
		{
			return 100;
		}
		if (s.isDebuff() && (target.calcStat(Stat.DEBUFF_IMMUNITY, 0, me, s) > 0))
		{
			return 0;
		}
		int magicLevel = s.getMagicLevel();
		if (magicLevel <= -1)
		{
			magicLevel = target.getLevel() + 3;
		}
		final int stat = switch (s.getBasicProperty())
		{
			case STR -> target.getSTR();
			case DEX -> target.getDEX();
			case CON -> target.getCON();
			case INT -> target.getINT();
			case MEN -> target.getMEN();
			case WIT -> target.getWIT();
			default -> 0;
		};
		final double base = ((((magicLevel - target.getLevel()) + 3) * s.getLvlBonusRate()) + s.getActivateRate() + 30.0) - stat;
		final double element = Formulas.calcAttributeBonus(me, target, s);
		final double trait = Formulas.calcGeneralTraitBonus(me, target, s.getTraitType(), false);
		if (trait <= 0)
		{
			return 0;
		}
		final double vuln = 1 + (target.calcStat(s.isDebuff() ? Stat.DEBUFF_VULN : Stat.BUFF_VULN, 1, null, null) / 100);
		double mAtkMod = 1;
		if (s.isMagic())
		{
			final double mAtk = me.getMAtk(null, null);
			final double val = (me.isChargedShot(ShotType.BLESSED_SPIRITSHOTS) ? mAtk * 3.0 : 0) + mAtk;
			mAtkMod = (Math.sqrt(val) / Math.max(1, target.getMDef(null, null))) * 11.0;
		}
		final double rate = base * element * trait * mAtkMod * vuln;
		return Math.max(s.getMinChance(), Math.min(s.getMaxChance(), rate));
	}

	/** The expected hit chance in % of a damage spell (the miss "resisted" of the core; 100 for physical skills). */
	static double hitChance(Player me, Creature target, Skill s)
	{
		if (!s.isMagic() || !s.isDamage() || (s.getPower() == -1))
		{
			return 100;
		}
		final int lvl = PlayerConfig.CALCULATE_MAGIC_SUCCESS_BY_SKILL_MAGIC_LEVEL && (s.getMagicLevel() > 0) ? s.getMagicLevel() : me.getLevel();
		final double miss = Math.pow(1.3, target.getLevel() - lvl) * target.calcStat(Stat.MAGIC_SUCCESS_RES, 1, null, s);
		return Math.max(0, Math.min(100, 100 - Math.round(miss)));
	}

	/** Control: sleep, root, stun, paralyze, fear, silence (a try of it is worth more than a plain debuff). */
	static boolean control(Skill s)
	{
		return s.hasEffectType(EffectType.SLEEP, EffectType.ROOT, EffectType.STUN, EffectType.PARALYZE, EffectType.FEAR, EffectType.MUTE);
	}

	/** A skill against an enemy (damage, debuff, control). */
	static boolean offensive(Skill s)
	{
		return s.isDebuff() || s.isDamage() || control(s) || harms(s);
	}

	static boolean sleepKind(Skill s)
	{
		return s.hasEffectType(EffectType.SLEEP);
	}

	/** A skill that does damage now or over time - it would wake a sleeping target. */
	static boolean harms(Skill s)
	{
		return s.isDamage() || s.hasEffectType(EffectType.DMG_OVER_TIME, EffectType.DMG_OVER_TIME_PERCENT, EffectType.DEATH_LINK);
	}

	// ---------------------------------------------------------------- the decision

	/**
	 * May the bot use {@code s} on {@code target} now: Trance only in PvP / a siege, no sleep on a raid boss, nothing that harms a
	 * sleeping player, the chance and the tries of this fight.
	 */
	static boolean allowed(AiBot bot, Player me, Creature target, Skill s)
	{
		return allowed(bot, me, target, s, true);
	}

	/** {@link #allowed(AiBot, Player, Creature, Skill)}; {@code counted} false - whatever the tries (AiFrail: a support leaving a fight). */
	static boolean allowed(AiBot bot, Player me, Creature target, Skill s, boolean counted)
	{
		if ((target == null) || (target == me) || !offensive(s))
		{
			return true;
		}
		if (PVP_ONLY.contains(s.getId()) && !pvpTarget(bot, target))
		{
			return false;
		}
		if (sleepKind(s) && target.isRaid())
		{
			return false;
		}
		if (asleep(target) && (harms(s) || sleepKind(s)))
		{
			return false;
		}
		if (s.isDamage() && (hitChance(me, target, s) < (100 - MAX_MISS)))
		{
			return false;
		}
		if (!rolls(s))
		{
			return true;
		}
		final double chance = landChance(me, target, s);
		if (chance < MIN_LAND)
		{
			return false;
		}
		if (s.isDamage())
		{
			return true; // A nuke with a rider (Frost Bolt's slow) - the damage is the point.
		}
		final int limit = control(s) ? (chance >= GREAT_LAND ? 3 : chance >= GOOD_LAND ? 2 : 1) : 2;
		return !counted || (tries(bot, target, s) < limit);
	}

	/** Trance's targets: a player, his pet, or an NPC of a siege the bot fights in. */
	static boolean pvpTarget(AiBot bot, Creature target)
	{
		return (target instanceof Player) || (target instanceof Summon) || (AiSiege.busy(bot) && target.isAttackable() && !target.isRaid());
	}

	/** A target that sleeps (Trance, Sleep, Dreaming Spirit...). */
	static boolean asleep(Creature c)
	{
		return (c != null) && c.isSleeping();
	}

	static int tries(AiBot bot, Creature target, Skill s)
	{
		final Map<String, Integer> m = TRIES.get(bot.getName());
		return m == null ? 0 : m.getOrDefault(target.getObjectId() + ":" + s.getId(), 0);
	}

	/** A cast of a rolling skill on the target (AiCombat.cast through AiTacticsFight). */
	static void noteTry(AiBot bot, Creature target, Skill s)
	{
		if ((target != null) && offensive(s) && rolls(s))
		{
			TRIES.computeIfAbsent(bot.getName(), k -> new ConcurrentHashMap<>()).merge(target.getObjectId() + ":" + s.getId(), 1, Integer::sum);
		}
	}

	/** The fight is over: the tries start again in the next one. */
	static void forget(AiBot bot)
	{
		TRIES.remove(bot.getName());
	}

	// ---------------------------------------------------------------- the odds of the two sides

	/** The worth of a fighter: level squared, HP and CP left, the role (a healer counts less in a brawl, a tank more). */
	static double power(Player p)
	{
		final double lvl = p.getLevel() / 80.0;
		final double hp = p.getCurrentHp() / Math.max(1, p.getMaxHp());
		final double cp = p.getMaxCp() > 0 ? p.getCurrentCp() / p.getMaxCp() : 0;
		final double role = switch (AiTactics.role(p))
		{
			case HEALER, BUFFER -> 0.7;
			case TANK -> 1.2;
			default -> 1.0;
		};
		return lvl * lvl * ((0.25 + (0.6 * hp) + (0.15 * cp))) * role;
	}

	/** Same side as the bot: party, clan, alliance. */
	static boolean ally(Player me, Player p)
	{
		return (p != me) && ((me.isInParty() && (p.getParty() == me.getParty())) || ((me.getClanId() > 0) && (p.getClanId() == me.getClanId())) || ((me.getAllyId() > 0) && (p.getAllyId() == me.getAllyId())));
	}

	/** Enemy power / own side's power within 1200 (the enemies: the one fought and the players on the bot or its side). */
	static double ratio(Player me, Creature enemy)
	{
		double mine = power(me);
		double theirs = enemy instanceof Player ep ? power(ep) : 0.6;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 1200))
		{
			if (p.isDead() || (p == enemy))
			{
				continue;
			}
			if (ally(me, p))
			{
				mine += power(p);
			}
			else if ((AiBot.victimOf(p) instanceof Player v) && ((v == me) || ally(me, v)))
			{
				theirs += power(p);
			}
		}
		return theirs / Math.max(0.01, mine);
	}

	/** Never retreats (user 19.11 "некоторые не отступают вовсе"): very brave, or an orc of honor; never a healer. */
	static boolean stubborn(AiBot bot, Player me)
	{
		if (AiGroup.isHealer(me))
		{
			return false;
		}
		final AiPersona.Traits t = bot.getPersona().traits();
		return (t.bravery() >= 0.74) || ("ORC".equals(bot.getPersona().race()) && (t.honor() >= 0.75));
	}

	/**
	 * Retreat now: the odds are clearly against it and its HP is below its own threshold (bravery 0.2 - 50 %, 0.8 - 20 %); a healer at
	 * 1.3 odds already below 60 %, any bot whatever its odds below 12 % when nobody of its side is near.
	 */
	static boolean shouldRetreat(AiBot bot, Player me, Creature enemy)
	{
		if (stubborn(bot, me) || me.isInDuel() || me.isInOlympiadMode())
		{
			return false;
		}
		final double hp = me.getCurrentHpPercent();
		final double odds = ratio(me, enemy);
		if (AiGroup.isHealer(me))
		{
			return (odds >= 1.3) && (hp < 60);
		}
		final double brave = bot.getPersona().traits().bravery();
		final double threshold = 58 - (brave * 48);
		return ((odds >= 1.4) && (hp < threshold)) || ((hp < 12) && (odds >= 0.9));
	}
}
