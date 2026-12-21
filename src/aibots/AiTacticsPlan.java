/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11c (user 19.11 quiz: "файл + исполнитель"): the play of each class from the Interlude guides - kb\class_tactics.json (written
 * by kb\tools\gen_class_tactics.py, hand edits without a build, //aibot reload): heals, emergency skills, control, openers by the kind
 * of enemy, Overlord's seals, the daggers' target-loss skills, PvE control of a second monster.
 * Body file (CLAUDE.md 2.3): skills of the core (casts go through AiCombat / AiTacticsFight steps).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.aibots.AiTactics.Step;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * The class plans (ARCHITECTURE 18zh): {@link #plan(Player)} by the class id; {@link #opener} - the guide's sequence against this kind of
 * enemy; {@link #emergency} - the class's own save (Ultimate Defense, Celestial Shield, Ultimate Evasion, Guts...); {@link #heal} - the
 * fastest heal that fits.
 */
final class AiTacticsPlan
{
	private static final Logger LOGGER = Logger.getLogger(AiTacticsPlan.class.getName());

	/** The kinds of enemy of the openers. */
	static final String[] KINDS =
	{
		"dagger",
		"melee",
		"tank",
		"archer",
		"mage",
		"summoner",
		"healer",
		"any"
	};

	/** Own HP % and when: "pvp" (a player hits it; ADR-0089 - a raid boss on it too), "melee" (a melee enemy on it), "any". */
	record Emergency(int skill, int hp, String when)
	{
	}

	static final class Plan
	{
		String name = "";
		int focus = 3;
		int[] heals = new int[0];
		int[] lastHeal = new int[0];
		int[] control = new int[0];
		int[] seals = new int[0];
		int[] detarget = new int[0];
		int[] addControl = new int[0];
		Emergency[] emergency = new Emergency[0];
		final Map<String, int[]> openers = new HashMap<>();

		int[] openers(String kind)
		{
			final int[] o = openers.get(kind);
			return (o != null) && (o.length > 0) ? o : openers.getOrDefault("any", new int[0]);
		}
	}

	private static volatile Map<Integer, Plan> PLANS = Map.of();
	/**
	 * ADR-0089 (owner report 20.12: "Haldir used Ultimate Defense just standing next to the raid boss, not even in a fight"): the skills
	 * some class plan binds to a situation (an emergency with "pvp" or "melee": Ultimate Defense / Evasion, Lionheart, Vengeance...).
	 * The core's auto use recast them whenever the effect was missing - they are {@link #emergency}'s only.
	 */
	private static volatile Set<Integer> SITUATIONAL = Set.of();
	private static final Plan NONE = new Plan();
	/** Bot name -> "target:skill" -> last cast of an opener that puts no lasting effect (a nuke of the sequence). */
	private static final Map<String, Map<String, Long>> OPENED = new ConcurrentHashMap<>();
	private static final long OPENER_NUKE_GAP_MS = 10_000;

	private AiTacticsPlan()
	{
	}

	/** Reads kb\class_tactics.json (AiTactics.load: start and //aibot reload). */
	static synchronized void load()
	{
		final Object root = AiData.readKb("class_tactics.json");
		if (root == null)
		{
			return;
		}
		final Set<Integer> pvpOnly = new HashSet<>();
		for (int id : ints(AiData.get(root, "pvpOnly")))
		{
			pvpOnly.add(id);
		}
		if (!pvpOnly.isEmpty())
		{
			AiTacticsOdds.setPvpOnly(pvpOnly);
		}
		final Map<Integer, Plan> plans = new HashMap<>();
		if (AiData.get(root, "classes") instanceof Map<?, ?> cm)
		{
			for (Map.Entry<?, ?> e : cm.entrySet())
			{
				final Object v = e.getValue();
				final Plan p = new Plan();
				try
				{
					p.name = AiData.getString(v, "name", "");
					p.focus = AiData.get(v, "focus") == null ? 3 : AiData.getInt(v, "focus");
					p.heals = ints(AiData.get(v, "heals"));
					p.lastHeal = ints(AiData.get(v, "lastHeal"));
					p.control = ints(AiData.get(v, "control"));
					p.seals = ints(AiData.get(v, "seals"));
					p.detarget = ints(AiData.get(v, "detarget"));
					p.addControl = ints(AiData.get(v, "addControl"));
					if (AiData.get(v, "emergency") instanceof List<?> el)
					{
						p.emergency = el.stream().filter(x -> (x instanceof List<?> l) && (l.size() >= 3)).map(x -> (List<?>) x).map(l -> new Emergency(num(l.get(0)), num(l.get(1)), String.valueOf(l.get(2)))).toArray(Emergency[]::new);
					}
					if (AiData.get(v, "openers") instanceof Map<?, ?> om)
					{
						for (Map.Entry<?, ?> o : om.entrySet())
						{
							p.openers.put(String.valueOf(o.getKey()), ints(o.getValue()));
						}
					}
					plans.put(Integer.parseInt(String.valueOf(e.getKey())), p);
				}
				catch (Exception ex)
				{
					LOGGER.warning("AiTacticsPlan: bad class " + e.getKey() + ": " + ex.getMessage());
				}
			}
		}
		PLANS = plans;
		SITUATIONAL = situationalOf(plans.values());
		LOGGER.info("AiTacticsPlan: " + plans.size() + " class plan(s) loaded.");
	}

	/** ADR-0089 (pure): the emergency skills of the plans whose "when" is a situation, not "any". */
	static Set<Integer> situationalOf(java.util.Collection<Plan> plans)
	{
		final Set<Integer> out = new HashSet<>();
		for (Plan p : plans)
		{
			for (Emergency e : p.emergency)
			{
				if (!"any".equals(e.when()))
				{
					out.add(e.skill());
				}
			}
		}
		return Set.copyOf(out);
	}

	/** ADR-0089: the skill is some class's save for a situation - never an auto buff of the core (AiReflex.lastingSelfBuff). */
	static boolean situational(int skillId)
	{
		return SITUATIONAL.contains(skillId);
	}

	private static int num(Object o)
	{
		return (int) Double.parseDouble(String.valueOf(o));
	}

	private static int[] ints(Object o)
	{
		if (!(o instanceof List<?> l))
		{
			return new int[0];
		}
		final int[] out = new int[l.size()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = num(l.get(i));
		}
		return out;
	}

	static Plan plan(Player p)
	{
		return PLANS.getOrDefault(p.getPlayerClass().getId(), NONE);
	}

	/** Focus order (user 19.11 "по гайдам"): 0 Bishop / Cardinal, 1 other healers, 2 Overlord, 3 damage, 4 buffers, 5 warriors, 6 tanks. */
	static int focus(Player p)
	{
		final Plan pl = PLANS.get(p.getPlayerClass().getId());
		if (pl != null)
		{
			return pl.focus;
		}
		return switch (AiTactics.role(p))
		{
			case HEALER -> 1;
			case BUFFER -> 4;
			case WARRIOR -> 5;
			case TANK -> 6;
			default -> 3;
		};
	}

	/** The enemy's kind for the openers. */
	static String kind(Creature enemy)
	{
		if (enemy instanceof Summon)
		{
			return "any";
		}
		if (!(enemy instanceof Player p))
		{
			return "any";
		}
		final Role r = AiTactics.role(p);
		return switch (r)
		{
			case DAGGER -> "dagger";
			case ARCHER -> "archer";
			case NUKER -> "mage";
			case SUMMONER -> "summoner";
			case HEALER, BUFFER -> "healer";
			case TANK -> "tank";
			default -> "melee";
		};
	}

	// ---------------------------------------------------------------- the executor

	/** The usable skill of the list for the target: ready, not obsolete, the chance and tries (AiTacticsOdds), the caller's check. */
	static Skill pick(AiBot bot, Player me, int[] ids, Creature target, Predicate<Skill> ok)
	{
		final AiTactics.Profile pr = AiTactics.profile(me);
		for (int id : ids)
		{
			final Skill s = AiTactics.ready(me, pr, id);
			if ((s == null) || ((ok != null) && !ok.test(s)))
			{
				continue;
			}
			if ((target != null) && ((target != me) && (!AiTacticsOdds.allowed(bot, me, target, s) || !s.checkCondition(me, target, false))))
			{
				continue;
			}
			return s;
		}
		return null;
	}

	/** The guide's sequence against this kind of enemy: each skill whose effect is not on it yet (a plain nuke at most every 10 s). */
	static Step opener(AiBot bot, Player me, Creature enemy, Predicate<Skill> ok, double d)
	{
		final int[] seq = plan(me).openers(kind(enemy));
		if (seq.length == 0)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final Map<String, Long> opened = OPENED.computeIfAbsent(bot.getName(), k -> new ConcurrentHashMap<>());
		final Skill s = pick(bot, me, seq, enemy, x ->
		{
			if ((ok != null) && !ok.test(x))
			{
				return false;
			}
			if ((x.getCastRange() > 0) && (d > (x.getCastRange() + 150)))
			{
				return false;
			}
			if (x.getAbnormalType().isNone() && !AiTacticsOdds.control(x))
			{
				return (now - opened.getOrDefault(enemy.getObjectId() + ":" + x.getId(), 0L)) > OPENER_NUKE_GAP_MS;
			}
			return !AiTactics.has(enemy, x) && !(AiTacticsOdds.control(x) && AiTactics.held(enemy));
		});
		if (s == null)
		{
			return null;
		}
		opened.put(enemy.getObjectId() + ":" + s.getId(), now);
		return Step.cast(s, s.getTargetType() == org.l2jmobius.gameserver.mechanics.skill.targets.TargetType.SELF ? me : enemy, "связка (" + kind(enemy) + ") - " + s.getName());
	}

	/** The class's own save: Ultimate Defense / Evasion, Celestial Shield, Guts, Zealot, Frenzy, Lionheart, Revival... */
	static Step emergency(AiBot bot, Player me, Creature enemy, Predicate<Skill> ok)
	{
		final Plan pl = plan(me);
		final double hp = me.getCurrentHpPercent();
		for (Emergency e : pl.emergency)
		{
			if (hp > e.hp())
			{
				continue;
			}
			final boolean when = switch (e.when())
			{
				// ADR-0089: a tank's Ultimate Defense under a raid boss too - it is no auto buff any more (SITUATIONAL).
				case "pvp" -> (enemy instanceof Player) || ((enemy != null) && enemy.isRaid() && AiBot.onMe(enemy, me));
				case "melee" -> (enemy != null) && AiTactics.melee(enemy) && AiBot.onMe(enemy, me) && (me.calculateDistance2D(enemy) < 250);
				default -> true;
			};
			if (!when || me.isAffectedBySkill(e.skill()))
			{
				continue;
			}
			if ((e.skill() == AiLimits.GUTS) && !AiLimits.gutsAllowed(me))
			{
				continue; // Core 26.11c (user quiz 26.11): Guts only while Frenzy is on cooldown - they share one effect slot.
			}
			final Skill s = me.getKnownSkill(e.skill());
			if ((s != null) && s.isActive() && !me.isSkillDisabled(s) && (me.getCurrentMp() >= (s.getMpConsume() + s.getMpInitialConsume())) && ((ok == null) || ok.test(s)) && s.checkCondition(me, me, false))
			{
				return Step.cast(s, me, "спасение - " + s.getName() + " (HP " + (int) hp + "%)");
			}
		}
		return null;
	}

	/**
	 * The heal of the class for {@code target}: the list's first ready one that fits (urgent - the fast ones first, cast up to 2.5 s);
	 * Benediction-like last heals only when the skill's own condition holds (the core refused Oros' Benediction at 2 580 MP, 19.11).
	 */
	static Skill heal(Player me, Player target, boolean urgent)
	{
		final Plan pl = plan(me);
		Skill slow = null;
		for (int id : pl.heals)
		{
			final Skill s = me.getKnownSkill(id);
			if ((s == null) || !s.isActive() || me.isSkillDisabled(s) || ((s.getMpConsume() + s.getMpInitialConsume()) > me.getCurrentMp()) || !AiBuffs.hasReagents(me, s) || !s.checkCondition(me, target, false))
			{
				continue;
			}
			if (!urgent || (s.getHitTime() <= 2500))
			{
				return s;
			}
			if (slow == null)
			{
				slow = s;
			}
		}
		if (slow != null)
		{
			return slow;
		}
		if ((me.getCurrentMp() * 4) < me.getMaxMp())
		{
			for (int id : pl.lastHeal)
			{
				final Skill s = me.getKnownSkill(id);
				if ((s != null) && !me.isSkillDisabled(s) && (s.getMpConsume() <= me.getCurrentMp()) && s.checkCondition(me, me, false))
				{
					return s;
				}
			}
		}
		return null;
	}

	/** The fight is over: the openers start again. */
	static void forget(AiBot bot)
	{
		OPENED.remove(bot.getName());
	}
}
