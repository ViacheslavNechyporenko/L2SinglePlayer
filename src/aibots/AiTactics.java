/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11 (user 18-19.11 quiz): combat v2 - the skills of the class by use (kb\class_combat.json), no obsolete "newbie" skills,
 * distance and kiting, gap closers, backstabs, the pet first, the party's focus and its healer, waiting for a resurrection.
 * Body file (CLAUDE.md 2.3): core calls allowed - skills, movement (geodata), servitors. The fight itself - AiTacticsFight, resurrection and
 * the preparation before a siege / a raid - AiRevive (split by the ~800 lines rule).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.type.WeaponType;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * Combat v2 (ARCHITECTURE 18zf). One place for "what a class does in a fight":
 * <ul>
 * <li><b>Profiles</b> ({@code kb\class_combat.json}, written by Claude from the datapack skill trees, edited by hand, read at start and on
 * {@code //aibot reload}): per class the role and the skill ids by use - close (point-blank fast: Aura Flare / Aura Flash), nuke, slow,
 * stun, root, weaken (Surrender...), vortex, dot, fear, sleep, silence, cancel, aoe, behind (Backstab), bluff, taunt, burst, gap
 * (Dash / Sprint), charge (Sonic Focus / Focused Force), never; the roles' distances and the focus priority.</li>
 * <li><b>No newbie skills</b> (user: "Wind Strike, the newbie Vampiric Touch at 70 - no"): a damage skill of the "never" list, or with less
 * than {@value #WEAK_MAGIC} (magic) / {@value #WEAK_PHYSICAL} (physical) of the power of the strongest one the bot knows (reuse up to
 * 10 / 30 s, at its own skill levels), is not used - not in the autoplay rotation, not in a fight.</li>
 * <li><b>Distance</b> (quiz: PvP and PvE): archers, mages, healers, buffers, summoners keep it - a step back from a melee enemy that
 * closes in (geodata checked, towards their own fighters when near), archers between shots, Dash when hurt; a mage with a fast
 * point-blank skill hammers it when the enemy is in its face, else slows / roots the one coming (Frost Bolt, Slow, Surrender...),
 * debuffs, nukes. Melee close in: Dash / Sprint, slows, stuns; no chase longer than {@value #CHASE_MS} ms (then the nearest enemy).</li>
 * <li><b>Daggers</b>: Dash to close in, Bluff (stun and turn), Backstab from behind (they walk behind a target that fights someone else),
 * the front blows otherwise.</li>
 * <li><b>The pet first</b> (summoners, necromancer, Warsmith's golem): it is sent at the enemy and uses its own skills; the summoner
 * debuffs and stays back, its own nukes only while the pet is dead; the necromancer keeps Transfer Pain on in a fight.</li>
 * <li><b>Focus</b> (group PvP): the damage dealers of a party hit one target - healer, mage, archer / dagger, buffer, warrior, tank
 * (then the lowest HP); tanks and melee peel the enemies that go for their healer.</li>
 * <li><b>Resurrection</b> (AiRevive): a dead bot with a reviver near (party / clan: Resurrection or a scroll) lies and waits up to
 * {@value AiRevive#RES_WAIT_MS} ms (a healer killed in focus too); the others resurrect it when no enemy hits them.</li>
 * </ul>
 */
final class AiTactics
{
	private static final Logger LOGGER = Logger.getLogger(AiTactics.class.getName());

	enum Role
	{
		WARRIOR,
		TANK,
		DAGGER,
		ARCHER,
		NUKER,
		SUMMONER,
		HEALER,
		BUFFER
	}

	/** Distances of a role: keep = the distance it wants, near = an enemy closer than this makes it step back; priority 0 = killed first. */
	record RoleInfo(boolean kite, int keep, int near, int priority)
	{
	}

	/** The combat profile of a class. */
	static final class Profile
	{
		int classId;
		String name = "";
		Role role = Role.WARRIOR;
		boolean buffer;
		String pet = "";
		boolean ownNukes = true;
		final Map<String, int[]> lists = new HashMap<>();
		final Set<Integer> never = new HashSet<>();

		int[] list(String key)
		{
			final int[] l = lists.get(key);
			return l == null ? new int[0] : l;
		}
	}

	static final double WEAK_MAGIC = 0.45;
	static final double WEAK_PHYSICAL = 0.30;
	static final long CHASE_MS = 10_000;
	private static final int TRANSFER_PAIN = 1262;
	private static final int BACKSTAB = 30;
	static final int CLOSE_RANGE = 220;
	static final long KITE_GAP_MAGE_MS = 2500;
	static final long KITE_GAP_ARCHER_MS = 1600;
	static final int KITE_STEP = 330;
	static final long FOCUS_MS = 4000;

	private static volatile Map<Integer, Profile> PROFILES = Map.of();
	private static volatile Map<Role, RoleInfo> ROLES = defaults();

	/** What one bot remembers between ticks. */
	static final class State
	{
		long lastKite;
		long chaseSince;
		int chaseTarget;
		long lastBehind;
		long lastPetOrder;
		int petTarget;
		/** ADR-0056: the last step behind the pet. */
		long petShieldAt;
		boolean toggled;
		long lastToggle;
		long autoRefresh;
		long cancelAt;
		/** Core 19.11c: the Overlord's dive into a crowd - since, and no new one before. */
		long diveSince;
		long diveRest;
		/** Core 19.11c: the last sleep / root on a second monster (PvE). */
		long lastAdd;
		final Map<Integer, Long> controlled = new ConcurrentHashMap<>();
		final Map<Integer, Long> weakened = new ConcurrentHashMap<>();
	}

	private static final Map<String, State> STATES = new ConcurrentHashMap<>();

	private AiTactics()
	{
	}

	static State state(AiBot bot)
	{
		return STATES.computeIfAbsent(bot.getName(), k -> new State());
	}

	private static Map<Role, RoleInfo> defaults()
	{
		final Map<Role, RoleInfo> m = new EnumMap<>(Role.class);
		m.put(Role.WARRIOR, new RoleInfo(false, 0, 0, 4));
		m.put(Role.TANK, new RoleInfo(false, 0, 0, 5));
		m.put(Role.DAGGER, new RoleInfo(false, 0, 0, 2));
		m.put(Role.ARCHER, new RoleInfo(true, 650, 300, 2));
		m.put(Role.NUKER, new RoleInfo(true, 650, 250, 1));
		m.put(Role.SUMMONER, new RoleInfo(true, 700, 350, 1));
		m.put(Role.HEALER, new RoleInfo(true, 700, 350, 0));
		m.put(Role.BUFFER, new RoleInfo(true, 650, 300, 3));
		return m;
	}

	// ---------------------------------------------------------------- the profiles

	/** Reads kb\class_combat.json (AiData.loadKb, //aibot reload). */
	static synchronized void load()
	{
		forgetUsing(); // ADR-0056: the skills may have been reloaded too.
		final Object root = AiData.readKb("class_combat.json");
		if (root == null)
		{
			return;
		}
		final Map<Role, RoleInfo> roles = defaults();
		final Object r = AiData.get(root, "roles");
		if (r instanceof Map<?, ?> rm)
		{
			for (Map.Entry<?, ?> e : rm.entrySet())
			{
				try
				{
					final Role role = Role.valueOf(String.valueOf(e.getKey()));
					final Object v = e.getValue();
					roles.put(role, new RoleInfo(Boolean.parseBoolean(String.valueOf(AiData.get(v, "kite"))), AiData.getInt(v, "keep"), AiData.getInt(v, "near"), AiData.getInt(v, "priority")));
				}
				catch (Exception ex)
				{
					LOGGER.warning("AiTactics: bad role " + e.getKey());
				}
			}
		}
		final Map<Integer, Profile> profiles = new HashMap<>();
		final Object c = AiData.get(root, "classes");
		if (c instanceof Map<?, ?> cm)
		{
			for (Map.Entry<?, ?> e : cm.entrySet())
			{
				final Object v = e.getValue();
				final Profile p = new Profile();
				try
				{
					p.classId = Integer.parseInt(String.valueOf(e.getKey()));
					p.name = AiData.getString(v, "name", "");
					p.role = Role.valueOf(AiData.getString(v, "role", "WARRIOR"));
				}
				catch (Exception ex)
				{
					LOGGER.warning("AiTactics: bad class " + e.getKey());
					continue;
				}
				p.buffer = Boolean.parseBoolean(String.valueOf(AiData.get(v, "buffer")));
				p.pet = AiData.getString(v, "pet", "");
				final Object own = AiData.get(v, "ownNukes");
				p.ownNukes = (own == null) || Boolean.parseBoolean(String.valueOf(own));
				if (v instanceof Map<?, ?> vm)
				{
					for (Map.Entry<?, ?> f : vm.entrySet())
					{
						if (f.getValue() instanceof List<?> l)
						{
							final int[] ids = new int[l.size()];
							for (int i = 0; i < ids.length; i++)
							{
								ids[i] = (int) Double.parseDouble(String.valueOf(l.get(i)));
							}
							if ("never".equals(f.getKey()))
							{
								for (int id : ids)
								{
									p.never.add(id);
								}
							}
							else
							{
								p.lists.put(String.valueOf(f.getKey()), ids);
							}
						}
					}
				}
				profiles.put(p.classId, p);
			}
		}
		ROLES = roles;
		PROFILES = profiles;
		LOGGER.info("AiTactics: " + profiles.size() + " class combat profile(s) loaded.");
		AiTacticsPlan.load(); // Core 19.11c: the class plans from the guides (kb\class_tactics.json).
	}

	/** The class has its own profile in kb\class_combat.json (else - by AiGroup roles and the power rule). */
	static boolean hasProfile(Player p)
	{
		return PROFILES.containsKey(p.getPlayerClass().getId());
	}

	static Profile profile(Player p)
	{
		final Profile pr = PROFILES.get(p.getPlayerClass().getId());
		if (pr != null)
		{
			return pr;
		}
		final Profile d = new Profile(); // No file yet: a role by the old rules, the power rule decides the skills.
		d.classId = p.getPlayerClass().getId();
		d.role = AiGroup.isHealer(p) ? Role.HEALER : AiGroup.isBuffer(p) ? Role.BUFFER : AiGroup.isTank(p) ? Role.TANK : p.getPlayerClass().isMage() ? Role.NUKER : Role.WARRIOR;
		return d;
	}

	/** The role in a fight: a rogue line with a bow is an archer, with a dagger a dagger. */
	static Role role(Player p)
	{
		final Role r = profile(p).role;
		if ((r == Role.DAGGER) || (r == Role.ARCHER))
		{
			return p.getAttackType() == WeaponType.BOW ? Role.ARCHER : Role.DAGGER;
		}
		return r;
	}

	static RoleInfo info(Role r)
	{
		return ROLES.getOrDefault(r, defaults().get(r));
	}

	/** Focus priority (Core 19.11c, user 19.11 "по гайдам"): 0 Bishop / Cardinal ... 6 tank - kb\class_tactics.json "focus". */
	static int priority(Player p)
	{
		return AiTacticsPlan.focus(p);
	}

	static boolean ranged(Player p)
	{
		return info(role(p)).kite();
	}

	/** Core 27.11i: Orc Raider, Destroyer, Titan. */
	private static final Set<Integer> DESTROYERS = Set.of(45, 46, 113);
	/** Core 27.11i: Orc Monk, Tyrant, Grand Khavatari. */
	private static final Set<Integer> TYRANTS = Set.of(47, 48, 114);
	/** Core 27.11i: a dagger / tyrant this close to the one choosing is killed right after the archers. */
	static final int CLOSE_MELEE = 500;

	static boolean destroyer(Player p)
	{
		return DESTROYERS.contains(p.getPlayerClass().getId());
	}

	static boolean tyrant(Player p)
	{
		return TYRANTS.contains(p.getPlayerClass().getId());
	}

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9: "they fight in a heap because nobody focuses the mages"): the kill order of a PvP fight,
	 * lower first - 0 healer, 1 mage / summoner, 2 buffer, 3 archer, 4 a dagger / tyrant within {@value #CLOSE_MELEE} of {@code me}, 5 a
	 * warrior (a far dagger / tyrant too), 6 a destroyer (debuffed and kited - AiTacticsFight), 7 a tank.
	 */
	static int killOrder(Player me, Player o)
	{
		if (destroyer(o))
		{
			return 6;
		}
		if (tyrant(o))
		{
			return (me != null) && (me.calculateDistance2D(o) < CLOSE_MELEE) ? 4 : 5;
		}
		return switch (role(o))
		{
			case HEALER -> 0;
			case NUKER, SUMMONER -> 1;
			case BUFFER -> 2;
			case ARCHER -> 3;
			case DAGGER -> (me != null) && (me.calculateDistance2D(o) < CLOSE_MELEE) ? 4 : 5;
			case TANK -> 7;
			default -> 5;
		};
	}

	// ---------------------------------------------------------------- skills

	private static boolean magicKind(Skill s)
	{
		return s.isMagic() || s.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.HP_DRAIN);
	}

	/** Skill id and level -> the weapon / armor type conditions of the skill (the datapack's {@code <using kind="...">}). */
	private static final Map<Long, org.l2jmobius.gameserver.mechanics.conditions.Condition[]> USING = new ConcurrentHashMap<>();
	/** ADR-0124: the same for the target race conditions ({@code <target race="...">}). */
	private static final Map<Long, org.l2jmobius.gameserver.mechanics.conditions.Condition[]> RACE = new ConcurrentHashMap<>();
	private static final org.l2jmobius.gameserver.mechanics.conditions.Condition[] NO_USING = new org.l2jmobius.gameserver.mechanics.conditions.Condition[0];
	private static volatile java.lang.reflect.Field _preConditionField;
	private static volatile boolean _preConditionFailed;

	/**
	 * ADR-0056 (owner report 12.12: two fighters of 15-16 traded plain hits for 6 minutes; the run: a Human Fighter with a sword had
	 * the rotation [Mortal Blow, Power Shot] - a dagger and a bow skill - and Power Strike was dropped as "weak" against them): the core
	 * lets the bot use the skill with what it wears now - only the {@code <using kind>} conditions of the skill are asked (weapon and
	 * armor type), never the ones that change by the second (charges, HP, the target). A skill without such a condition fits.
	 */
	static boolean fitsWeapon(Player me, Skill s)
	{
		if ((me == null) || (s == null))
		{
			return false;
		}
		for (org.l2jmobius.gameserver.mechanics.conditions.Condition c : usingConditions(s))
		{
			if (!c.testImpl(me, null, s, null))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * ADR-0124 (user 25.12: "Aeldor stands, a Breka Orc Warrior hits it, it only heals itself"): the skill works on the race of this target -
	 * only the {@code <target race>} conditions are asked (Disrupt Undead, Might of Heaven: the undead). A skill without one works on
	 * everybody; one with it does not count while there is no target.
	 */
	static boolean fitsRace(Skill s, Creature target)
	{
		if (s == null)
		{
			return false;
		}
		for (org.l2jmobius.gameserver.mechanics.conditions.Condition c : conditions(s, RACE, org.l2jmobius.gameserver.mechanics.conditions.ConditionTargetRace.class))
		{
			if ((target == null) || !c.testImpl(null, target, s, null))
			{
				return false;
			}
		}
		return true;
	}

	private static org.l2jmobius.gameserver.mechanics.conditions.Condition[] usingConditions(Skill s)
	{
		return conditions(s, USING, org.l2jmobius.gameserver.mechanics.conditions.ConditionUsingItemType.class);
	}

	/** The conditions of this kind the skill has, read once per skill and level into {@code cache}. */
	private static org.l2jmobius.gameserver.mechanics.conditions.Condition[] conditions(Skill s, Map<Long, org.l2jmobius.gameserver.mechanics.conditions.Condition[]> cache, Class<? extends org.l2jmobius.gameserver.mechanics.conditions.Condition> kind)
	{
		final long key = ((long) s.getId() << 16) | (s.getLevel() & 0xFFFF);
		final org.l2jmobius.gameserver.mechanics.conditions.Condition[] known = cache.get(key);
		if (known != null)
		{
			return known;
		}
		org.l2jmobius.gameserver.mechanics.conditions.Condition[] out = NO_USING;
		if (!_preConditionFailed)
		{
			try
			{
				java.lang.reflect.Field f = _preConditionField;
				if (f == null)
				{
					f = Skill.class.getDeclaredField("_preCondition");
					f.setAccessible(true);
					_preConditionField = f;
				}
				final Object list = f.get(s);
				if (list instanceof List<?> conditions)
				{
					final List<org.l2jmobius.gameserver.mechanics.conditions.Condition> found = new ArrayList<>();
					for (Object o : conditions)
					{
						collect(o, kind, found);
					}
					out = found.toArray(NO_USING);
				}
			}
			catch (ReflectiveOperationException | RuntimeException e)
			{
				_preConditionFailed = true; // The core changed: every skill fits, as before ADR-0056 / ADR-0124.
				LOGGER.warning("AiTactics: the skill conditions cannot be read (" + e + ") - the weapon and the target race of a skill are not checked.");
			}
		}
		cache.put(key, out);
		return out;
	}

	private static void collect(Object o, Class<? extends org.l2jmobius.gameserver.mechanics.conditions.Condition> kind, List<org.l2jmobius.gameserver.mechanics.conditions.Condition> found)
	{
		if (kind.isInstance(o))
		{
			found.add(kind.cast(o));
		}
		else if (o instanceof org.l2jmobius.gameserver.mechanics.conditions.ConditionLogicAnd and)
		{
			for (org.l2jmobius.gameserver.mechanics.conditions.Condition c : and.conditions)
			{
				collect(c, kind, found);
			}
		}
	}

	/** A damage skill reaches further than this - it is a ranged attack ({@link #hasRanged}). */
	static final int RANGED_SKILL_REACH = 200;

	/**
	 * ADR-0056 (owner report 12.12: the Orc Mystic Garka of 5 "casts Spoil and runs away, does not even hit" - 55 minutes without a kill;
	 * the four lowest bots of the world were all Orc Mystics): does the bot have anything to hit with from a distance - a bow in its
	 * hands, a live servitor that fights for it, or a single target damage skill of more than {@value #RANGED_SKILL_REACH} reach it can
	 * use with its weapon and pay for at full MP. Without one a "ranged" role does not keep its distance: it fights with the weapon in
	 * its hands like a fighter (quiz 12.12) until the first attack spell is learned.
	 */
	static boolean hasRanged(Player me)
	{
		if (me == null)
		{
			return false;
		}
		if (me.getAttackType() == WeaponType.BOW)
		{
			return true;
		}
		final Summon pet = me.getSummon();
		if ((pet != null) && !pet.isDead())
		{
			return true;
		}
		for (Skill s : me.getAllSkills())
		{
			if (s.isActive() && !s.isToggle() && s.isDamage() && (s.getCastRange() > RANGED_SKILL_REACH) && ((s.getMpConsume() + s.getMpInitialConsume()) <= me.getMaxMp()) && fitsWeapon(me, s))
			{
				return true;
			}
		}
		return false;
	}

	/** {@code //aibot reload} / a skill reload: the conditions are read again. */
	static void forgetUsing()
	{
		USING.clear();
		RACE.clear();
	}

	/**
	 * The power of the strongest damage skill of the kind the bot knows (magic: reuse up to 10 s, physical up to 30 s) and can use with the
	 * weapon in its hands (ADR-0056).
	 */
	private static double bestPower(Player me, boolean magic)
	{
		double best = 0;
		for (Skill s : me.getAllSkills())
		{
			if (s.isActive() && !s.isToggle() && s.isDamage() && (magicKind(s) == magic) && (s.getReuseDelay() <= (magic ? 10_000 : 30_000)) && (s.getTargetType() == TargetType.ONE) && fitsWeapon(me, s))
			{
				best = Math.max(best, s.getPower());
			}
		}
		return best;
	}

	/** Core 19.11c: magic level this far below the bot's level - the skill is obsolete (a spell misses 51 % at 15, 37 % at 14). */
	static final int OBSOLETE_GAP = 14;

	/** Core 03.12: {@code s} is as strong as the strongest single target damage skill of its kind the bot knows. */
	static boolean bestOfKind(Player me, Skill s)
	{
		return s.isDamage() && (s.getPower() > 0) && (s.getPower() >= bestPower(me, magicKind(s)));
	}

	/** User 18-19.11: an obsolete damage skill (the "never" list, or far weaker than the best of its kind at the bot's levels). */
	static boolean weak(Player me, Profile pr, Skill s)
	{
		if (pr.never.contains(s.getId()) && outranked(me, pr, s))
		{
			return true;
		}
		// Core 19.11c (user 19.11: "нубские скиллы, которые никогда не пройдут"): the skill's magic level is far below the bot's - a spell
		// misses a target of the bot's level 1.3^gap % of its casts, a debuff loses 2 points of chance a level (Formulas, checked 19.11).
		// Core 03.12 (user quiz 03.12: "a mage without the 2nd profession hits with the hands"): the best damage skill of its kind the bot knows
		// is never obsolete - an old nuke beats the staff (the class quests or the fee bring the new ones; AiHunt hunts lower meanwhile).
		if ((s.getMagicLevel() > 0) && ((me.getLevel() - s.getMagicLevel()) >= OBSOLETE_GAP) && ((s.isMagic() && s.isDamage() && !bestOfKind(me, s)) || (s.isDebuff() && AiTacticsOdds.rolls(s))))
		{
			return true;
		}
		if (!s.isDamage() || (s.getPower() <= 0))
		{
			return false;
		}
		final boolean magic = magicKind(s);
		return s.getPower() < (bestPower(me, magic) * (magic ? WEAK_MAGIC : WEAK_PHYSICAL));
	}

	/**
	 * A "never" skill is dropped only when the bot already knows a stronger single target damage skill of the same kind outside that list
	 * (a Sorcerer of 40 without Prominence yet keeps Blaze - the list is made at the class's max level).
	 */
	private static boolean outranked(Player me, Profile pr, Skill never)
	{
		if (!never.isDamage())
		{
			return true;
		}
		final boolean magic = magicKind(never);
		for (Skill s : me.getAllSkills())
		{
			if ((s != never) && s.isActive() && !s.isToggle() && s.isDamage() && (magicKind(s) == magic) && (s.getTargetType() == TargetType.ONE) && !pr.never.contains(s.getId()) && (s.getPower() >= never.getPower()) && fitsWeapon(me, s))
			{
				return true;
			}
		}
		return false;
	}

	/** A known skill ready now: active, not on reuse, MP, reagents (ore), charges, not weak. */
	static Skill ready(Player me, Profile pr, int id)
	{
		final Skill s = me.getKnownSkill(id);
		if ((s == null) || !s.isActive() || me.isSkillDisabled(s) || ((s.getMpConsume() + s.getMpInitialConsume()) > me.getCurrentMp()) || !AiBuffs.hasReagents(me, s) || !fitsWeapon(me, s))
		{
			return null;
		}
		if ((s.getChargeConsumeCount() > 0) && (me.getCharges() < s.getChargeConsumeCount()))
		{
			return null;
		}
		return weak(me, pr, s) ? null : s;
	}

	/** The first ready skill of a list for the target (the caller's check: refusals, reuse gaps, conditions). */
	static Skill first(Player me, Profile pr, String list, Creature target, Predicate<Skill> ok)
	{
		for (int id : pr.list(list))
		{
			final Skill s = ready(me, pr, id);
			if ((s != null) && ((ok == null) || ok.test(s)) && ((target == null) || s.checkCondition(me, target, false)))
			{
				return s;
			}
		}
		return null;
	}

	/** The target has an effect of the skill (or the same abnormal kind). */
	static boolean has(Creature target, Skill s)
	{
		if (target.isAffectedBySkill(s.getId()))
		{
			return true;
		}
		return !s.getAbnormalType().isNone() && (target.getEffectList().getBuffInfoByAbnormalType(s.getAbnormalType()) != null);
	}

	/**
	 * The autoplay rotation (AutoUseTaskManager casts the auto skills in turn): the strong nukes of the class by power, the charge skill
	 * first (Sonic Focus...), a summoner - its pet's attack skills (the autoplay makes the pet cast what the owner does not know) and no
	 * nukes of its own. Close (point-blank), area and long-reuse skills stay out - pveTick casts the close ones itself.
	 * ADR-0132 (user 26.12): fighters and damage mages - only the charges / the main nuke; the rest is cast by {@link AiHuntSkills}.
	 */
	static List<Integer> autoSkills(Player me)
	{
		final Profile pr = profile(me);
		final Role role = role(me);
		final List<Integer> out = new ArrayList<>();
		for (int id : pr.list("charge"))
		{
			if (me.getKnownSkill(id) != null)
			{
				out.add(id);
			}
		}
		final List<Integer> hunt = AiHuntSkills.rotation(me, pr, role); // ADR-0132: the fighters and the damage mages.
		if (hunt != null)
		{
			out.addAll(hunt);
		}
		else if ((role != Role.SUMMONER) || pr.ownNukes)
		{
			final List<Skill> nukes = new ArrayList<>();
			final Set<Integer> listed = new HashSet<>();
			for (String key : new String[]
			{
				"nuke",
				"slow"
			})
			{
				for (int id : pr.list(key))
				{
					listed.add(id);
					final Skill s = me.getKnownSkill(id);
					if ((s != null) && s.isActive() && !s.isToggle() && fitsWeapon(me, s) && !weak(me, pr, s) && (s.getReuseDelay() <= 60_000))
					{
						nukes.add(s);
					}
				}
			}
			if (!hasProfile(me))
			{
				for (Skill s : me.getAllSkills()) // No profile: the damage skills of one target by the power rule.
				{
					if (!listed.contains(s.getId()) && s.isActive() && !s.isToggle() && s.isDamage() && (s.getTargetType() == TargetType.ONE) && fitsWeapon(me, s) && !weak(me, pr, s) && (s.getReuseDelay() <= 60_000) && (s.getCastRange() > 200))
					{
						nukes.add(s);
					}
				}
			}
			nukes.sort(Comparator.comparingDouble((Skill s) -> s.getPower()).reversed());
			for (Skill s : nukes)
			{
				if (!out.contains(s.getId()))
				{
					out.add(s.getId());
				}
			}
		}
		final Summon pet = me.getSummon();
		if ((pet != null) && !pet.isDead())
		{
			for (Skill s : pet.getAllSkills())
			{
				if (s.isActive() && (s.isDamage() || s.isDebuff()) && (s.getTargetType() == TargetType.ONE) && !out.contains(s.getId()) && (me.getKnownSkill(s.getId()) == null))
				{
					out.add(s.getId());
				}
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- movement

	private static boolean canWalk(Player me, int x, int y, int z)
	{
		return GeoEngine.getInstance().canMoveToTarget(me.getX(), me.getY(), me.getZ(), x, y, z, me.getInstanceId());
	}

	/**
	 * A point {@code step} away from the enemy, geodata walkable: straight away, then +-35 / 70 / 110 degrees; leaning towards an own
	 * fighter within 900 (user: "run to your warriors so they help").
	 */
	static Location away(Player me, Creature enemy, int step)
	{
		double ax = me.getX() - enemy.getX();
		double ay = me.getY() - enemy.getY();
		final double len = Math.max(1, Math.hypot(ax, ay));
		ax /= len;
		ay /= len;
		// Core 27.11c (user quiz 27.11 "the ranged kite"): a siege defender steps back towards its post's depth, never to the doors.
		final AiSiegePlan.Pt depth = AiSiegeDefence.kiteBack(me);
		final double dl = depth == null ? 0 : Math.hypot(depth.x() - me.getX(), depth.y() - me.getY());
		final Player friend = depth != null ? null : guardian(me, 900);
		if ((depth != null) && (dl > 120))
		{
			ax = (ax * 0.5) + (((depth.x() - me.getX()) / dl) * 0.5);
			ay = (ay * 0.5) + (((depth.y() - me.getY()) / dl) * 0.5);
			final double l2 = Math.max(0.001, Math.hypot(ax, ay));
			ax /= l2;
			ay /= l2;
		}
		if (friend != null)
		{
			final double fx = friend.getX() - me.getX();
			final double fy = friend.getY() - me.getY();
			final double fl = Math.hypot(fx, fy);
			if (fl > 150)
			{
				ax = (ax * 0.6) + ((fx / fl) * 0.4);
				ay = (ay * 0.6) + ((fy / fl) * 0.4);
				final double l2 = Math.max(0.001, Math.hypot(ax, ay));
				ax /= l2;
				ay /= l2;
			}
		}
		final double base = Math.atan2(ay, ax);
		for (double deg : new double[]
		{
			0,
			35,
			-35,
			70,
			-70,
			110,
			-110
		})
		{
			final double a = base + Math.toRadians(deg);
			final int x = (int) (me.getX() + (Math.cos(a) * step));
			final int y = (int) (me.getY() + (Math.sin(a) * step));
			final int z = GeoEngine.getInstance().getHeight(x, y, me.getZ());
			if ((Math.abs(z - me.getZ()) < 150) && AiMove.edgeSafe(me.getX(), me.getY(), x, y) && canWalk(me, x, y, z) && (Math.hypot(x - enemy.getX(), y - enemy.getY()) > me.calculateDistance2D(enemy)))
			{
				return new Location(x, y, z);
			}
		}
		return null;
	}

	/** An own fighter (party, else clan) within range: tank / warrior / dagger, alive. */
	static Player guardian(Player me, int range)
	{
		Player best = null;
		double bestD = Double.MAX_VALUE;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if (p.isDead() || !((me.isInParty() && (p.getParty() == me.getParty())) || ((me.getClanId() > 0) && (p.getClanId() == me.getClanId()))))
			{
				continue;
			}
			final Role r = role(p);
			if ((r == Role.TANK) || (r == Role.WARRIOR) || (r == Role.DAGGER))
			{
				final double d = me.calculateDistance2D(p);
				if (d < bestD)
				{
					best = p;
					bestD = d;
				}
			}
		}
		return best;
	}

	/** A point just behind the target (its back is away from where it faces). */
	static Location behind(Player me, Creature target)
	{
		final double a = Math.toRadians((target.getHeading() / 65536.0) * 360.0);
		for (int d : new int[]
		{
			60,
			90
		})
		{
			final int x = (int) (target.getX() - (Math.cos(a) * d));
			final int y = (int) (target.getY() - (Math.sin(a) * d));
			final int z = GeoEngine.getInstance().getHeight(x, y, target.getZ());
			if (canWalk(me, x, y, z))
			{
				return new Location(x, y, z);
			}
		}
		return null;
	}

	static boolean moveTo(Player me, Location loc)
	{
		if ((loc == null) || me.isMovementDisabled() || me.isCastingNow())
		{
			return false;
		}
		me.getAI().setIntentionMoveTo(loc);
		return true;
	}

	/** An enemy that fights in melee: a monster, or a player without a bow who is no mystic. */
	static boolean melee(Creature c)
	{
		if (c instanceof Player p)
		{
			return !p.getPlayerClass().isMage() && (p.getAttackType() != WeaponType.BOW);
		}
		return !(c instanceof Monster m) || (m.getTemplate().getBaseAttackRange() <= 150);
	}

	static boolean held(Creature c)
	{
		return c.isRooted() || c.isStunned() || c.isSleeping() || c.isMovementDisabled() || (c.getMoveSpeed() < 60);
	}

	// ---------------------------------------------------------------- the pet

	/** ADR-0056 (owner quiz 12.12): the owner stands this far behind its pet, and is "behind" within {@value #BEHIND_PET_OK} of that point. */
	static final int BEHIND_PET = 200;
	static final int BEHIND_PET_OK = 150;

	/**
	 * ADR-0056 (run 12.12, Yaznyr - a wizard with a servitor took 3-8 monsters on himself, 4 deaths): the point behind the pet as seen
	 * from the monster - the pet between the monster and its owner.
	 * @return {x, y}, or {@code null} when the owner is there already / the monster stands on the pet
	 */
	static double[] behindPet(double meX, double meY, double petX, double petY, double mobX, double mobY)
	{
		final double dx = petX - mobX;
		final double dy = petY - mobY;
		final double len = Math.hypot(dx, dy);
		if (len < 1)
		{
			return null;
		}
		final double x = petX + ((dx / len) * BEHIND_PET);
		final double y = petY + ((dy / len) * BEHIND_PET);
		return Math.hypot(x - meX, y - meY) <= BEHIND_PET_OK ? null : new double[]
		{
			x,
			y
		};
	}

	/** ADR-0056: a mystic's live fighting pet next to it (a buffer pet - Feline Queen, Seraphim - is no shield). */
	static Summon shieldPet(Player me)
	{
		final Summon pet = me.getSummon();
		return (pet != null) && !pet.isDead() && AiGroup.isMystic(me) && (AiPet.typeOf(pet) != AiPet.Type.BUFFER) && (me.calculateDistance3D(pet) <= 900) ? pet : null;
	}

	/**
	 * The pet first (quiz): a summoner's / necromancer's / Warsmith's servitor is sent at the enemy (the owner's command, as the action
	 * bar does) every few seconds, and casts its own attack skill when it has one ready.
	 */
	static void petAttack(AiBot bot, Player me, Creature enemy)
	{
		final Summon pet = me.getSummon();
		if ((pet == null) || pet.isDead() || (enemy == null) || enemy.isDead() || (pet.calculateDistance3D(enemy) > 2000))
		{
			return;
		}
		if (!enemy.isDoor() && AiSiegeWar.isEngine(pet) && AiSiegeWar.machineOrdered(me))
		{
			return; // Core 27.11e: a siege machine sent to a gate / wall stays on it (AiSiegeWar.engine), not on the owner's fight.
		}
		final State st = state(bot);
		final long now = System.currentTimeMillis();
		if ((st.petTarget != enemy.getObjectId()) || ((now - st.lastPetOrder) > 4000))
		{
			st.petTarget = enemy.getObjectId();
			st.lastPetOrder = now;
			pet.setTarget(enemy);
			pet.doSummonAttack(enemy);
		}
		if (!pet.isCastingNow() && (Rnd.get(3) == 0))
		{
			for (Skill s : pet.getAllSkills())
			{
				if (s.isActive() && (s.isDamage() || (s.isDebuff() && !has(enemy, s))) && (s.getTargetType() == TargetType.ONE) && !pet.isSkillDisabled(s) && (pet.getCurrentMp() >= (s.getMpConsume() + s.getMpInitialConsume())))
				{
					pet.setTarget(enemy);
					pet.useMagic(s, true, false);
					break;
				}
			}
		}
	}

	/** Necromancer (quiz): Transfer Pain on while it fights with a servitor, off after. */
	static void toggles(AiBot bot, Player me, boolean fight)
	{
		final Profile pr = profile(me);
		final State st = state(bot);
		if ((System.currentTimeMillis() - st.lastToggle) < 3000)
		{
			return;
		}
		for (int id : pr.list("fightToggles"))
		{
			final Skill s = me.getKnownSkill(id);
			if (s == null)
			{
				continue;
			}
			final boolean on = me.isAffectedBySkill(id);
			final boolean want = fight && ((id != TRANSFER_PAIN) || ((me.getSummon() != null) && !me.getSummon().isDead()));
			if (want != on)
			{
				if (want && (me.getCurrentMp() < (me.getMaxMp() * 0.2)))
				{
					continue;
				}
				me.useMagic(s, false, false);
				st.toggled = want;
				st.lastToggle = System.currentTimeMillis();
			}
		}
	}

	// ---------------------------------------------------------------- a fight (AiCombat.fightTick)

	enum Kind
	{
		NONE,
		CAST,
		MOVED,
		SWITCH,
		GIVE_UP,
		/** Core 19.11c: losing by the odds and the character - back to its own / away (AiCombat). */
		RETREAT
	}

	/** What the fight tick does now. */
	record Step(Kind kind, Skill skill, Creature target, String why)
	{
		static final Step NONE = new Step(Kind.NONE, null, null, "");

		static Step cast(Skill s, Creature t, String why)
		{
			return new Step(Kind.CAST, s, t, why);
		}
	}

	// ---------------------------------------------------------------- the table for the user / the panel

	/** A text of the profile of a class: role and lists by names (for //aibot tactics and the docs). */
	static String describe(Player me)
	{
		final Profile pr = profile(me);
		final StringBuilder sb = new StringBuilder();
		sb.append(pr.name.isEmpty() ? me.getPlayerClass().name() : pr.name).append(": ").append(role(me));
		final Map<String, List<String>> used = new LinkedHashMap<>();
		for (Map.Entry<String, int[]> e : pr.lists.entrySet())
		{
			for (int id : e.getValue())
			{
				final Skill s = me.getKnownSkill(id);
				if (s != null)
				{
					used.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(s.getName() + (weak(me, pr, s) ? " (слабый - нет)" : ""));
				}
			}
		}
		used.forEach((k, v) -> sb.append(" | ").append(k).append(": ").append(String.join(", ", v)));
		return sb.toString();
	}
}
