/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 03.12 (user quiz 03.12): a cancel that takes 1..max random buffs (songs and dances too), instead of every buff at once (DispelAll of
 * the monsters' NPC Cancel Magic) or the newest ones one by one (DispelByCategory). Registered by setup\10_server_rules (section 13): one
 * line in handlers\EffectMasterHandler.java; the skills that use it are edited there too.
 */
package handlers.skill.effects;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.mechanics.conditions.Condition;
import org.l2jmobius.gameserver.mechanics.effects.AbstractEffect;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.enums.SkillFinishType;
import org.l2jmobius.gameserver.mechanics.stats.Formulas;
import org.l2jmobius.gameserver.mechanics.stats.Stat;
import org.l2jmobius.gameserver.util.StatSet;

/**
 * Parameters (skill XML, {@code <effect name="DispelRandom">}):
 * <ul>
 * <li>{@code max} - at most this many buffs are taken, the number drawn 1..max, the buffs drawn at random (default 3);</li>
 * <li>{@code chance} - the cast lands with this base % (the target's cancel resistance and the level gap count, as in
 * Formulas#calcCancelEffects); -1 (default) - it always lands;</li>
 * <li>{@code skillRate} - true: it lands when the skill's own debuff roll succeeds (Formulas#calcEffectSuccess - the activate rate and
 * the basic stat of the skill: Touch of Death 40 % / CON).</li>
 * </ul>
 * A raid boss as the target is never cancelled (as DispelByCategory).
 */
public class DispelRandom extends AbstractEffect
{
	private final int _max;
	private final int _chance;
	private final boolean _skillRate;

	public DispelRandom(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		_max = Math.max(1, params.getInt("max", 3));
		_chance = params.getInt("chance", -1);
		_skillRate = params.getBoolean("skillRate", false);
	}

	@Override
	public EffectType getEffectType()
	{
		return EffectType.DISPEL;
	}

	@Override
	public boolean isInstant()
	{
		return true;
	}

	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		if ((effected == null) || effected.isDead() || effected.isRaid())
		{
			return;
		}
		if (_skillRate && !Formulas.calcEffectSuccess(effector, effected, skill))
		{
			return;
		}
		if (_chance >= 0)
		{
			final double vuln = effected.calcStat(Stat.CANCEL_VULN, 0, effected, null);
			final double prof = effector.calcStat(Stat.CANCEL_PROF, 0, effected, null);
			final double resMod = Math.max(0.1, 1 + (((vuln + prof) * -1) / 100));
			final int magicLevel = (skill != null) && (skill.getMagicLevel() > 0) ? skill.getMagicLevel() : effector.getLevel();
			final double rate = (_chance / resMod) * (1 + ((magicLevel - effected.getLevel()) / 100.0));
			if (Rnd.get(100) >= Math.max(5, Math.min(95, rate)))
			{
				return;
			}
		}
		final List<BuffInfo> buffs = new ArrayList<>();
		if (effected.getEffectList().hasBuffs())
		{
			buffs.addAll(effected.getEffectList().getBuffs());
		}
		if (effected.getEffectList().hasDances())
		{
			buffs.addAll(effected.getEffectList().getDances());
		}
		buffs.removeIf(info -> (info.getSkill() == null) || !info.getSkill().canBeStolen());
		if (buffs.isEmpty())
		{
			return;
		}
		Collections.shuffle(buffs);
		final int n = Math.min(buffs.size(), Rnd.get(1, _max));
		for (int i = 0; i < n; i++)
		{
			effected.getEffectList().stopSkillEffects(SkillFinishType.REMOVED, buffs.get(i).getSkill());
		}
	}
}
