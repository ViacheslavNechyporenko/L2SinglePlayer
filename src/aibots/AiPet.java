/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 15.11e (user 15.11: "do the bots use their summons - cats, unicorns, the necromancer his skeleton - do they use shots, buff the
 * pet, buy buffs for it, heal it and control it?"; the 15.11 15:15 log: not one of the 7 summoners - Torra, Ulen, Valus, Corek,
 * Rusor, Fenek, Ignis - ever summoned: a summon skill is neither a damage skill nor a lasting self buff, so it never reached the
 * auto use lists, and no code cast it; they fought as weak mages with Wind Strike and Aura Burn of their first profession).
 * Quiz answers: crystals for summoning 1 adena for the bots in the GM shop (Core 16.11: free, 2 000 kept); Beast Soulshot / Spiritshot free for the bots there;
 * the strongest hitting servitor of the level; heal it and give it MP, re-summon; its own servitor buffs; buy buffs for it from
 * the buffers (AiBuffs); cubics (knights, Warlock, Elemental / Phantom Summoner), Dark Panther (Dark Avenger), Mechanic Golem
 * (Warsmith) too.
 * Body file (CLAUDE.md 2.3): core calls allowed - summon, servitor heal / buffs, cubics, the pet's shots.
 * Core 17.11 (the 17.11 11:22-13:44 run: 20 bots "REFUSED by the core" every 20 s for 2 h - Isiel 310, Aris 283 - with ~2 000 crystals
 * and full MP; Corix did not gain a level): the core's canSummon condition refuses while CharSummonTable holds the servitor saved at
 * the last shutdown. A player gets it back on his first client action (Player.onActionRequest); a bot never sends one, so the entry
 * stayed forever. Now the bot restores it like a login does (or drops a stale entry), waits out teleport protection, tries the next
 * servitor when one is refused, and no longer casts a summon it outgrew (Kat the Cat / Boxer / Shadow 1-4 of a Sorcerer,
 * Spellsinger, Spellhowler, Necromancer: 6 h reuse, a pet 20+ levels below the bot that eats 30-90% of the exp).
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharSummonTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.enums.creature.Race;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.effects.AbstractEffect;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.AbnormalType;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.EffectScope;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * The pet of a bot (ARCHITECTURE 18u): summon it, keep it alive and buffed, feed it shots.
 * <ul>
 * <li><b>Which</b>: of the bot's servitor skills (effect "Summon": cats, unicorns, shadows, the necromancer's dead, Dark Panther,
 * Mechanic Golem) the strongest hitter - P. Atk x attack speed of the NPC template (+ a third of the magic) x (0.25 + 0.75 x the share
 * of the experience the bot keeps: Mew the Cat eats 90 %, Kat 30 %, Feline Queen 5 %), the necromancer's dead x1.15; siege golems and
 * cannons never.</li>
 * <li><b>When</b>: hunting out of town, not on a town trip, nobody hitting the bot, MP and crystals enough (the summon costs its crystals
 * and eats more every 4 min). A corpse summon (Reanimated / Corrupted / Cursed Man) is cast on a fresh corpse within 600.</li>
 * <li><b>Care</b>: Servitor Heal below 55 % of its HP in a fight (80 % out of it), Servitor Recharge below 30 % MP for a pet that
 * casts; the servitor buffs (Servitor Haste / Shield / Magic Shield / Wind Walk / Bright / Mighty Servitor...) kept on it out of a
 * fight; cubics kept up to the bot's cubic count; Core 07.12b - the pet's shots by its type (AiPetBuffs: a fighter Beast Soulshot, a mage
 * Blessed Beast Spiritshot, the buffer none); the buffer (Feline Queen, Unicorn Seraphim) is never the main summon - it is called only for
 * its buffs (AiPetBuffs).</li>
 * <li><b>Control</b>: the core's auto play sends the pet at the bot's target (AutoPlayTaskManager); a pet left behind (> 2000) is
 * called back.</li>
 * </ul>
 */
final class AiPet
{
	static final int CRYSTAL_D = 1458;
	static final int CRYSTAL_C = 1459;
	static final int BEAST_SOULSHOT = 6645;
	static final int BEAST_SPIRITSHOT = 6646;
	static final int BLESSED_BEAST_SPIRITSHOT = 6647;
	/**
	 * Core 05.12 (user quiz 05.12): the pet's supplies are paid and kept in hours of use (AiSupply group PET; was Core 16.11: 2 000
	 * crystals free in the GM shop). Use per hour before the meter knows the bot - measured, java1.log 03.12 22:24 - 04.12 12:12: Crystal D
	 * 84 (cubics, Kat / Shadow), Crystal C 39 (Feline Queen eats 3 C every 4 min - ~45), Beast Soulshot 1 005; estimate - Blessed Beast
	 * Spiritshot 400, other crystals (A for the summons of 79) 10. Core 07.12b: the shot rates are of Kai / Merrow (3-4 soul, 2 spirit a hit) -
	 * scaled by the main fighter's template (AiPetBuffs.soulPerHour / spiritPerHour).
	 */
	static final double CRYSTAL_D_PER_HOUR = 85;
	static final double CRYSTAL_C_PER_HOUR = 40;
	static final double CRYSTAL_OTHER_PER_HOUR = 10;
	static final double PET_SOULSHOTS_PER_HOUR = 1_000;
	static final double PET_SPIRITSHOTS_PER_HOUR = 400;
	/** HP share of the pet below which it is healed in a fight / out of it. */
	private static final double HEAL_FIGHT = 0.55;
	private static final double HEAL_CALM = 0.80;
	private static final double RECHARGE_BELOW = 0.30;
	/** A refused summon (no corpse, the core said no) is not tried again for this long. */
	private static final long SUMMON_RETRY_MS = 20_000;
	/** Core 17.11: a servitor skill the core refused is skipped this long - the next one gets its turn. */
	private static final long SKILL_REFUSED_MS = 5 * 60_000L;
	/** Core 17.11: a summon with a reuse longer than this, {@value #OUTGROWN_LEVELS}+ levels below the bot, is a leftover of its first class. */
	private static final int OUTGROWN_REUSE_MS = 10 * 60_000;
	private static final int OUTGROWN_LEVELS = 10;
	/** Skills never cast as a pet: Siege Golem, Wild Hog / Swoop Cannon, Big Boom (passive, explodes). */
	private static final Set<Integer> NEVER = Set.of(13, 299, 448, 301);

	/** What a summon skill makes. */
	enum Kind
	{
		SERVITOR,
		CUBIC
	}

	/**
	 * Core 07.12b (user quiz 07.12): what a servitor is for, by its NPC template - a buffer (the template has the parameter Buff1: Feline
	 * Queen, Unicorn Seraphim - called only for its buffs, AiPetBuffs), a mage (an active magic damage skill: Merrow, Magnus...), else a fighter.
	 */
	enum Type
	{
		FIGHTER,
		MAGE,
		BUFFER
	}

	/** One summon skill: the NPC (servitor) or the cubic, the score of a servitor, whether it needs a corpse, its type (null for a cubic). */
	record Info(Kind kind, int id, double score, boolean corpse, double exp, int upkeepItem, Type type)
	{
	}

	/** skill id * 1000 + level -> what it summons (null value = not a summon skill). */
	private static final Map<Integer, Info> INFO = new ConcurrentHashMap<>();
	private static final Info NONE = new Info(null, 0, 0, false, 0, 0, null);

	private final AiBot _bot;
	/** Core 07.12b: the buffer summon swap and the shots by type. */
	private final AiPetBuffs _buffs;
	private long _summonBlockedUntil;
	/** Since when the best (corpse) summon waits for a corpse - after {@value #CORPSE_WAIT_MS} ms the next servitor is taken. */
	private long _corpseWaitSince;
	private static final long CORPSE_WAIT_MS = 120_000;
	private long _castAt;
	/** Core 18.11: a servitor buff that did not land is tried again only after this long. */
	private static final long BUFF_RETRY_MS = 2 * 60_000L;
	/** Core 18.11: servitor buff skill id -> when it was last cast on the pet. */
	private final Map<Integer, Long> _buffTried = new ConcurrentHashMap<>();
	/** Core 18.11: buffs whose "did not land" is already in the log (one line per miss). */
	private final Set<Integer> _buffMissLogged = ConcurrentHashMap.newKeySet();
	private long _lastLog;
	private String _lastSummon = "";
	/** Core 17.11: servitor skill id -> refused by the core until (the next servitor is tried meanwhile). */
	private final Map<Integer, Long> _refusedUntil = new HashMap<>();

	AiPet(AiBot bot)
	{
		_bot = bot;
		_buffs = new AiPetBuffs(this, bot);
	}

	AiPetBuffs buffs()
	{
		return _buffs;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "PET", text);
	}

	// ---------------------------------------------------------------- skills

	/** What a skill summons, read from its effects (handlers "Summon" / "SummonCubic" of the datapack: private fields, by reflection). */
	static Info info(Skill s)
	{
		if (s == null)
		{
			return null;
		}
		final Info cached = INFO.computeIfAbsent((s.getId() * 1000) + s.getLevel(), k -> read(s));
		return cached == NONE ? null : cached;
	}

	private static Info read(Skill s)
	{
		if (NEVER.contains(s.getId()) || !s.isActive())
		{
			return NONE;
		}
		final List<AbstractEffect> effects = s.getEffects(EffectScope.GENERAL);
		if (effects == null)
		{
			return NONE;
		}
		for (AbstractEffect e : effects)
		{
			final String name = e.getClass().getSimpleName();
			if ("Summon".equals(name))
			{
				final int npcId = intField(e, "_npcId");
				final NpcTemplate t = npcId > 0 ? NpcData.getInstance().getTemplate(npcId) : null;
				if ((t == null) || (t.getRace() == Race.SIEGE_WEAPON))
				{
					return NONE;
				}
				// expMultiplier = the share of the experience the OWNER keeps (Mew the Cat 0.1 - "consumes 90% of one's Exp", Kat 0.7,
				// Feline Queen 0.95): a pet that eats the bot's levels is a poor pick however hard it hits.
				final double keep = Math.max(0, Math.min(1, floatField(e, "_expMultiplier")));
				final TargetType tt = s.getTargetType();
				final boolean corpse = (tt == TargetType.CORPSE_MOB) || (tt == TargetType.CORPSE);
				final double score = score(t.getBasePAtk(), t.getBasePAtkSpd(), t.getBaseMAtk(), t.getBaseMAtkSpd(), keep, corpse);
				return new Info(Kind.SERVITOR, npcId, score, corpse, keep, holderId(e, "_consumeItem"), typeOf(t));
			}
			if ("SummonCubic".equals(name))
			{
				final int cubicId = intField(e, "_cubicId");
				return cubicId < 0 ? NONE : new Info(Kind.CUBIC, cubicId, s.getMagicLevel(), false, 0, 0, null);
			}
		}
		return NONE;
	}

	/**
	 * The score of a servitor: P. Atk x attack speed (+ a third of the magic) x (0.25 + 0.75 x the share of the experience the owner keeps);
	 * the necromancer's own dead (Reanimated / Corrupted / Cursed Man) a little before the cats he learned as a wizard.
	 */
	static double score(double pAtk, int pAtkSpd, double mAtk, int mAtkSpd, double keep, boolean corpse)
	{
		final double hit = (pAtk * pAtkSpd) + ((mAtk * mAtkSpd) / 3);
		return hit * (0.25 + (0.75 * keep)) * (corpse ? 1.15 : 1);
	}

	/** Core 07.12b: the type of a servitor by its template (see {@link Type}). */
	static Type typeOf(NpcTemplate t)
	{
		if (t == null)
		{
			return Type.FIGHTER;
		}
		boolean magic = false;
		for (Skill k : t.getSkills().values())
		{
			magic |= k.isActive() && k.isMagic() && k.isDamage();
		}
		return typeOf((t.getParameters() != null) && (t.getParameters().getSkillHolder("Buff1") != null), magic);
	}

	static Type typeOf(boolean buff1, boolean magicDamage)
	{
		return buff1 ? Type.BUFFER : magicDamage ? Type.MAGE : Type.FIGHTER;
	}

	/** Core 07.12b: the type of a live summon (null for none). */
	static Type typeOf(Summon pet)
	{
		return pet == null ? null : typeOf(pet.getTemplate());
	}

	private static int intField(Object o, String field)
	{
		try
		{
			final Field f = o.getClass().getDeclaredField(field);
			f.setAccessible(true);
			return f.getInt(o);
		}
		catch (Exception e)
		{
			return -1;
		}
	}

	/** The item id of an ItemHolder field (the servitor's upkeep crystals), 0 if none. */
	private static int holderId(Object o, String field)
	{
		try
		{
			final Field f = o.getClass().getDeclaredField(field);
			f.setAccessible(true);
			final Object h = f.get(o);
			return h instanceof org.l2jmobius.gameserver.entity.item.holders.ItemHolder ih ? ih.getId() : 0;
		}
		catch (Exception e)
		{
			return 0;
		}
	}

	private static double floatField(Object o, String field)
	{
		try
		{
			final Field f = o.getClass().getDeclaredField(field);
			f.setAccessible(true);
			return f.getFloat(o);
		}
		catch (Exception e)
		{
			return 0;
		}
	}

	/** The bot's servitor skills, the best first. */
	/** Core 27.11g: the siege machines (Siege Golem 13, Wild Hog Cannon 299, Swoop Cannon 448) - called only by AiSiegeWar.engine. */
	static final java.util.Set<Integer> SIEGE_MACHINES = java.util.Set.of(13, 299, 448);

	/** Core 27.11g: a bot that can call a siege machine (Warsmith / Maestro). */
	static boolean siegeEngineer(Player p)
	{
		for (int id : SIEGE_MACHINES)
		{
			if (p.getKnownSkill(id) != null)
			{
				return true;
			}
		}
		return false;
	}

	static List<Skill> servitorSkills(Player p)
	{
		final List<Skill> all = new ArrayList<>();
		final List<Info> infos = new ArrayList<>();
		for (Skill s : p.getAllSkills())
		{
			final Info i = info(s);
			if ((i != null) && (i.kind() == Kind.SERVITOR) && !outgrown(p, s) && !SIEGE_MACHINES.contains(s.getId()))
			{
				all.add(s);
				infos.add(i);
			}
		}
		final List<Skill> out = new ArrayList<>();
		for (int k : mainOrder(infos))
		{
			out.add(all.get(k));
		}
		return out;
	}

	/** Core 07.12b (user quiz 07.12): the main summons - never the buffer - the best score first (with 79 Feline King / Magnus / Spectral Lord). */
	static List<Integer> mainOrder(List<Info> infos)
	{
		final List<Integer> out = new ArrayList<>();
		for (int k = 0; k < infos.size(); k++)
		{
			if (infos.get(k).type() != Type.BUFFER)
			{
				out.add(k);
			}
		}
		out.sort(Comparator.comparingDouble((Integer k) -> infos.get(k).score()).reversed());
		return out;
	}

	/**
	 * Core 17.11: a servitor the bot outgrew - levels 1-4 of Kat the Cat / Boxer the Unicorn / Shadow (6 h reuse, 20 min life) kept by a
	 * Sorcerer, Necromancer, Spellsinger or Spellhowler at Lv 45+. A real summoner of that level has the 20 s levels by then; a Lv 35
	 * Warlock still uses its level 4.
	 */
	static boolean outgrown(Player p, Skill s)
	{
		return (s.getReuseDelay() > OUTGROWN_REUSE_MS) && (p.getLevel() >= (s.getMagicLevel() + OUTGROWN_LEVELS));
	}

	/** The bot's cubic skills, the highest first. */
	static List<Skill> cubicSkills(Player p)
	{
		final List<Skill> out = new ArrayList<>();
		for (Skill s : p.getAllSkills())
		{
			final Info i = info(s);
			if ((i != null) && (i.kind() == Kind.CUBIC) && (s.getTargetType() == TargetType.SELF))
			{
				out.add(s);
			}
		}
		out.sort(Comparator.comparingInt(Skill::getMagicLevel).reversed());
		return out;
	}

	/** A summoner of any kind (servitor or cubic skills) - its supplies are planned (crystals, the pet's shots). */
	static boolean hasPetSkills(Player p)
	{
		return !servitorSkills(p).isEmpty() || !cubicSkills(p).isEmpty();
	}

	/** Servitor skills on the servitor: heal (HEAL), recharge (MANAHEAL...), lasting buffs. */
	private static boolean onServitor(Skill s)
	{
		return (s.getTargetType() == TargetType.SERVITOR) || (s.getTargetType() == TargetType.SUMMON);
	}

	private static boolean isHeal(Skill s)
	{
		return s.hasEffectType(EffectType.HEAL);
	}

	private static boolean isRecharge(Skill s)
	{
		return s.hasEffectType(EffectType.MANAHEAL_BY_LEVEL, EffectType.MANAHEAL_PERCENT);
	}

	/** A servitor buff worth keeping: lasting, not one that roots the pet (Servitor Empowerment), not a dispel. */
	private static boolean isPetBuff(Skill s)
	{
		return s.isActive() && s.isContinuous() && !s.isDebuff() && (s.getAbnormalTime() >= 60) && !isHeal(s) && !isRecharge(s) && !"ImmobilePetBuff".equals(firstEffect(s));
	}

	private static String firstEffect(Skill s)
	{
		final List<AbstractEffect> effects = s.getEffects(EffectScope.GENERAL);
		return (effects == null) || effects.isEmpty() ? "" : effects.get(0).getClass().getSimpleName();
	}

	// ---------------------------------------------------------------- supplies (AiSocial.reagents, AiSupply)

	/**
	 * The pet supplies of the bot (Core 05.12: their group and use per hour, AiSupply): the crystals its summon skills burn (at cast and
	 * while the pet lives); Core 07.12b - only the shot line of the main fighter's type (Beast Soulshot / Blessed Beast Spiritshot, by the
	 * shots a hit of its template) and the small crystal line of the buffer swap (AiPetBuffs.supplies). Empty for a bot without pet skills.
	 */
	static Map<Integer, AiSupply.Use> stock(Player p)
	{
		final Map<Integer, AiSupply.Use> out = new HashMap<>();
		for (Skill s : p.getAllSkills())
		{
			final Info i = info(s);
			if (i == null)
			{
				continue;
			}
			for (int id : new int[]
			{
				s.getItemConsumeId(),
				i.upkeepItem()
			})
			{
				if (isPetCrystal(id))
				{
					out.merge(id, new AiSupply.Use(AiSupply.Group.PET, id == CRYSTAL_D ? CRYSTAL_D_PER_HOUR : id == CRYSTAL_C ? CRYSTAL_C_PER_HOUR : CRYSTAL_OTHER_PER_HOUR), (a, b) -> a);
				}
			}
		}
		AiPetBuffs.supplies(p, out);
		return out;
	}

	/** Core 05.12: a summon / cubic skill - its crystals are the pet's supplies (AiSocial.reagents leaves them to {@link #stock}). */
	static boolean isPetSkill(Skill s)
	{
		return info(s) != null;
	}

	static boolean isPetShot(int itemId)
	{
		return (itemId == BEAST_SOULSHOT) || (itemId == BEAST_SPIRITSHOT) || (itemId == BLESSED_BEAST_SPIRITSHOT);
	}

	/** A grade crystal D - S (Core 05.12: the summons of 79 burn A, Wild Hog Cannon B - were D / C only). */
	static boolean isPetCrystal(int itemId)
	{
		return (itemId >= CRYSTAL_D) && (itemId <= 1462);
	}

	// ---------------------------------------------------------------- the reflex (AiCombat.support, every second)

	/**
	 * @param fighting the bot fights a player (AiCombat) - only the pet's heal then
	 * @return a cast was started
	 */
	boolean tick(Player me, boolean fighting)
	{
		if ((me == null) || me.isDead() || me.isTeleporting() || me.isCastingNow() || me.isSitting() || _bot.isReadingEscape())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if ((now - _castAt) < 700)
		{
			return false; // The previous order is still starting.
		}
		if (_buffs.busy())
		{
			// Core 07.12b: the buffer swap runs (the fighter is away meanwhile); review 07.12b - a fight drops it, and this very tick goes on
			// (heal, the main summon when the fight allows it).
			final boolean acted = _buffs.step(me, now, fighting);
			if (acted || _buffs.busy())
			{
				return acted;
			}
		}
		final Summon pet = me.getSummon();
		final boolean alive = (pet != null) && !pet.isDead();
		if (alive && (me.calculateDistance3D(pet) <= 900))
		{
			final boolean pressed = pet.isInCombat() || me.isInCombat() || fighting;
			if ((pet.getCurrentHp() < (pet.getMaxHp() * (pressed ? HEAL_FIGHT : HEAL_CALM))) && cast(me, pet, best(me, AiPet::isHeal), "heal"))
			{
				return true;
			}
			if ((pet.getMaxMp() > 0) && (pet.getCurrentMp() < (pet.getMaxMp() * RECHARGE_BELOW)) && hasMagic(pet) && cast(me, pet, best(me, AiPet::isRecharge), "recharge"))
			{
				return true;
			}
		}
		if (fighting)
		{
			return false;
		}
		AiPetBuffs.shots(me); // Core 07.12b: by the type of the live summon.
		if (alive && (typeOf(pet) == Type.BUFFER) && !me.isInCombat() && !_bot.isUnderAttack() && AiPetBuffs.mayDismiss(pet))
		{
			// Core 07.12b: a buffer left out (restored after a restart, a swap given up) - only its buffs call it; review 07.12b - out of a
			// fight only (in a fight a weak summon beats none).
			pet.unSummon(me);
			return true;
		}
		// Core 27.11g (user 27.11 16:50: "why does the crafter call the ordinary small golem on its reuse? we agreed how the crafter acts"):
		// on a siege duty a dwarf with a siege machine calls no ordinary servitor (no Mechanic Golem) - only AiSiegeWar.engine calls, the
		// machines.
		if (!alive && siegeEngineer(me) && AiSiege.busy(_bot))
		{
			return false;
		}
		if (!alive && restoreSaved(me))
		{
			return true;
		}
		final boolean field = !me.isInsideZone(ZoneId.PEACE) && !_bot.getGoals().isOnTrip();
		if (!field)
		{
			return false;
		}
		if (cubics(me) || _buffs.startSelf(me, now))
		{
			return true;
		}
		if (!alive)
		{
			return summon(me, now);
		}
		if (me.calculateDistance3D(pet) > 2000)
		{
			pet.followOwner(); // Left behind (a teleport, a long run): back to the owner.
			return false;
		}
		if (!pet.isInCombat() && !me.isInCombat())
		{
			for (Skill s : me.getAllSkills())
			{
				if (onServitor(s) && isPetBuff(s) && !pet.isAffectedBySkill(s.getId()) && !coveredOrMissed(pet, s, now) && cast(me, pet, s, "buff"))
				{
					_buffTried.put(s.getId(), now);
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Core 18.11 (18.11 run: Arus cast Servitor Physical Shield on his Unicorn 422 times, every 3 s; Silan - Servitor Wind Walk 208,
	 * Torek - 85): the pet already had the same kind of buff, stronger or equal, from a buffer (Shield, Wind Walk), so the servitor
	 * skill was cast and never landed, and "not affected by this skill id" asked again on the next tick.
	 * @return {@code true} - skip the buff: the same abnormal type of at least this level is on the pet, or it was cast less than
	 *         {@value #BUFF_RETRY_MS} ms ago and did not land
	 */
	private boolean coveredOrMissed(Summon pet, Skill s, long now)
	{
		final AbnormalType type = s.getAbnormalType();
		if ((type != null) && (type != AbnormalType.NONE))
		{
			final BuffInfo on = pet.getEffectList().getBuffInfoByAbnormalType(type);
			if ((on != null) && (on.getSkill() != null) && (on.getSkill().getAbnormalLevel() >= s.getAbnormalLevel()))
			{
				return true;
			}
		}
		final Long tried = _buffTried.get(s.getId());
		if ((tried != null) && ((now - tried) < BUFF_RETRY_MS))
		{
			if (dbg() && ((now - tried) > 5_000) && !_buffMissLogged.contains(s.getId()))
			{
				_buffMissLogged.add(s.getId());
				dbg("buff: " + s.getName() + " on " + pet.getName() + " did not land - next try in " + ((BUFF_RETRY_MS - (now - tried)) / 1000) + " s");
			}
			return true;
		}
		_buffMissLogged.remove(s.getId());
		return false;
	}

	/** The pet uses magic (a caster servitor: Mirage, Unicorn Seraphim, Nightshade...). */
	private static boolean hasMagic(Summon pet)
	{
		for (Skill s : pet.getAllSkills())
		{
			if (s.isActive() && (s.getMpConsume() > 0))
			{
				return true;
			}
		}
		return false;
	}

	private static Skill best(Player me, java.util.function.Predicate<Skill> kind)
	{
		Skill best = null;
		for (Skill s : me.getAllSkills())
		{
			if (onServitor(s) && kind.test(s) && !me.isSkillDisabled(s) && ((s.getMpConsume() + s.getMpInitialConsume()) <= me.getCurrentMp()) && ((best == null) || (s.getMagicLevel() > best.getMagicLevel())))
			{
				best = s;
			}
		}
		return best;
	}

	/** Core 07.12b: package-private - AiPetBuffs calls the buffer with it. */
	boolean cast(Player me, WorldObject target, Skill s, String why)
	{
		if ((s == null) || me.isSkillDisabled(s) || ((s.getMpConsume() + s.getMpInitialConsume()) > me.getCurrentMp()))
		{
			return false;
		}
		final WorldObject saved = me.getTarget();
		me.setTarget(target);
		final boolean ok = me.useMagic(s, false, false);
		_castAt = System.currentTimeMillis();
		if (dbg())
		{
			dbg(why + ": " + s.getName() + " (" + s.getLevel() + ") on " + (target == null ? "-" : target.getName()) + (ok ? "" : " - REFUSED by the core") + ", MP " + (int) me.getCurrentMp());
		}
		if ((saved != null) && (saved != target) && (saved != me))
		{
			ThreadPool.schedule(() ->
			{
				if (me.getTarget() == target)
				{
					me.setTarget(saved);
				}
			}, 1500);
		}
		return ok;
	}

	/** Cubics kept up to the bot's cubic count (a missing one is cast; an extra one would push another out - never). */
	private boolean cubics(Player me)
	{
		final int max = Math.max(1, me.getStat().getMaxCubicCount());
		if (me.getCubics().size() >= max)
		{
			return false;
		}
		for (Skill s : cubicSkills(me))
		{
			final Info i = info(s);
			if ((me.getCubicById(i.id()) == null) && enough(me, s) && cast(me, me, s, "cubic"))
			{
				return true;
			}
		}
		return false;
	}

	/** MP and the crystals of the cast. */
	private static boolean enough(Player me, Skill s)
	{
		if (me.isSkillDisabled(s) || ((s.getMpConsume() + s.getMpInitialConsume()) > me.getCurrentMp()))
		{
			return false;
		}
		return (s.getItemConsumeId() <= 0) || (s.getItemConsumeCount() <= 0) || (me.getInventory().getInventoryItemCount(s.getItemConsumeId(), -1) >= s.getItemConsumeCount());
	}

	/** The best servitor the bot can summon now (crystals, MP, a corpse for the necromancer's). */
	private boolean summon(Player me, long now)
	{
		if ((now < _summonBlockedUntil) || _bot.isUnderAttack() || me.isInCombat())
		{
			return false;
		}
		if (me.isTeleportProtected() || me.isSpawnProtected() || me.isMounted())
		{
			return false; // Core 17.11: canSummon says no until the protection runs out (a few seconds after a teleport).
		}
		for (Skill s : servitorSkills(me))
		{
			if (!enough(me, s) || (_refusedUntil.getOrDefault(s.getId(), 0L) > now))
			{
				continue;
			}
			final Info i = info(s);
			WorldObject target = me;
			if (i.corpse())
			{
				target = freshCorpse(me);
				if (target == null)
				{
					if (_corpseWaitSince == 0)
					{
						_corpseWaitSince = now;
					}
					if ((now - _corpseWaitSince) < CORPSE_WAIT_MS)
					{
						return false; // The necromancer waits for the next kill's corpse (his own dead first).
					}
					continue; // No corpse for long - the next servitor.
				}
			}
			_corpseWaitSince = 0;
			if (cast(me, target, s, "summon"))
			{
				if (!_lastSummon.equals(s.getName()))
				{
					_lastSummon = s.getName();
					_bot.event("pet", "призвал" + _bot.getPersona().g("", "а") + " " + s.getName().replace("Summon ", ""));
				}
				_summonBlockedUntil = now + 8000; // The cast runs; do not stack another order on it.
				return true;
			}
			// Core 17.11: one refused servitor no longer blocks the others (a corpse summon only waits for the next corpse).
			_refusedUntil.put(s.getId(), now + (i.corpse() ? SUMMON_RETRY_MS : SKILL_REFUSED_MS));
			if (dbg())
			{
				dbg("summon " + s.getName() + " refused: " + whyRefused(me, s) + (i.corpse() ? "" : " - the next servitor in " + (SUMMON_RETRY_MS / 1000) + " s"));
			}
			_summonBlockedUntil = now + SUMMON_RETRY_MS;
			return false;
		}
		if (dbg() && ((now - _lastLog) > 300_000))
		{
			_lastLog = now;
			final List<Skill> all = servitorSkills(me);
			if (!all.isEmpty())
			{
				final Skill s = all.get(0);
				dbg("cannot summon " + s.getName() + ": MP " + (int) me.getCurrentMp() + "/" + (s.getMpConsume() + s.getMpInitialConsume()) + ", " + AiBrain.itemName(s.getItemConsumeId()) + " " + me.getInventory().getInventoryItemCount(s.getItemConsumeId(), -1) + "/" + s.getItemConsumeCount() + (info(s).corpse() ? ", needs a corpse" : ""));
			}
		}
		return false;
	}

	/**
	 * Core 17.11: the servitor / pet saved at the last shutdown (CharSummonTable, RestoreServitorOnReconnect). The core restores it on a
	 * player's first client action (Player.onActionRequest) and refuses every new summon while the entry is there; a bot sends no client
	 * action, so it gets its pet back here, like a login does, or the stale entry (no row, a skill it no longer has) is dropped.
	 * @return the pet is back
	 */
	private boolean restoreSaved(Player me)
	{
		final CharSummonTable table = CharSummonTable.getInstance();
		final int id = me.getObjectId();
		final boolean servitor = table.getServitors().containsKey(id);
		final boolean pet = table.getPets().containsKey(id);
		if ((!servitor && !pet) || me.hasSummon())
		{
			return false;
		}
		try
		{
			if (servitor)
			{
				table.restoreServitor(me);
				if (!me.hasSummon())
				{
					table.removeServitor(me);
				}
			}
			if (pet)
			{
				if (!me.hasSummon())
				{
					table.restorePet(me);
				}
				table.getPets().remove(id); // The core keeps it only to restore once; the pet item stays in the bag.
			}
		}
		catch (Exception e)
		{
			table.getServitors().remove(id);
			table.getPets().remove(id);
		}
		final Summon back = me.getSummon();
		if (dbg())
		{
			dbg("saved " + (servitor ? "servitor" : "pet") + " of the last shutdown: " + (back != null ? "restored " + back.getName() : "entry dropped (nothing to restore)") + " - summoning is free again");
		}
		if (back != null)
		{
			_bot.event("pet", "позвал" + _bot.getPersona().g("", "а") + " обратно " + back.getName());
		}
		return back != null;
	}

	/** Core 17.11: why the core said no to a summon (the conditions of canSummon and of the cast), for the log. */
	private static String whyRefused(Player me, Skill s)
	{
		if (me.hasSummon())
		{
			final Summon pet = me.getSummon();
			return "already has " + (pet == null ? "a summon" : pet.getName() + (pet.isDead() ? " (dead, not decayed)" : ""));
		}
		if (CharSummonTable.getInstance().getServitors().containsKey(me.getObjectId()) || CharSummonTable.getInstance().getPets().containsKey(me.getObjectId()))
		{
			return "a saved summon of the last shutdown";
		}
		if (me.isTeleportProtected() || me.isSpawnProtected())
		{
			return "teleport / spawn protection";
		}
		if (me.isSkillDisabled(s))
		{
			return "skill reuse";
		}
		if (me.isCastingNow() || me.isAllSkillsDisabled())
		{
			return "casting / skills disabled";
		}
		return "unknown (stunned, silenced, zone?)";
	}

	/** A dead monster within 600 that has not decayed yet. */
	private static Monster freshCorpse(Player me)
	{
		Monster best = null;
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 600))
		{
			if (m.isDead() && !m.isDecayed() && ((best == null) || (me.calculateDistance3D(m) < me.calculateDistance3D(best))))
			{
				best = m;
			}
		}
		return best;
	}

	/** For the chat persona and the panel: the pet now. */
	String describe()
	{
		final Player p = _bot.getPlayer();
		final Summon pet = p == null ? null : p.getSummon();
		if ((pet == null) || pet.isDead())
		{
			return "";
		}
		return pet.getName() + " " + (int) ((100 * pet.getCurrentHp()) / Math.max(1, pet.getMaxHp())) + "% HP";
	}
}
