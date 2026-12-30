/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Bot reflexes (R1, split from AiHunt): spoil first / sweep, newbie buffs, level-up (skills, paid profession), auto skills.
 * Part of the bot body (core calls allowed, like AiBot / AiMove / AiHunt / AiSocial).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.function.IntPredicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * What a player does "by hand" between the decisions:
 * <ul>
 * <li>spoil like a spoiler ({@link #spoilReflex}, every {@value #REFLEX_MS} ms while the autoplay hunts): Spoil is the first
 * action on a new target, repeated (its reuse is 10 s) while the monster has more than {@value #SPOIL_MIN_HP}% HP; the sweep of
 * every spoiled corpse of the bot, whoever killed it, until it is swept or gone ({@link #onSpoiledCorpse}, {@link #sweepStep}; owner
 * report 11.12);</li>
 * <li>newbie buffs from the Newbie Guide of the starting village (level 8-25) before going out ({@link #newbieBuffs});</li>
 * <li>an HP potion while the autoplay is off - running away, clearing the monsters, reading an escape, walking ({@link #potionOnFoot},
 * ADR-0121);</li>
 * <li>level-up: skills without books, the paid profession at 20 / 40, auto skills and self-buffs ({@link #onLevelUp}).</li>
 * </ul>
 */
final class AiReflex
{
	private static final Logger LOGGER = Logger.getLogger(AiReflex.class.getName());
	private static final int SPOIL = 254;
	private static final int SWEEPER = 42;
	/** Talk distance to an NPC. */
	private static final int NPC_INTERACT = 200;
	/** Spoil reflex period (the bot tick is 3 s - too slow to cast Spoil before the first hits). */
	private static final long REFLEX_MS = 300;
	/** Spoil is retried while the monster has more HP than this (percent); below, it would die before the cast. */
	private static final int SPOIL_MIN_HP = 30;
	/** Core 17.11: no Spoil while the bot's own HP is below this share - the cast time goes to damage / escape. */
	private static final double SPOIL_MIN_OWN_HP = 0.6;
	/** Real Spoil casts per monster (a cast = the skill went into its 10 s reuse). */
	private static final int SPOIL_MAX_TRIES = 3;
	/** Spoil orders per monster (an order may end without a cast: the bot was still running, the autoplay took over). */
	private static final int SPOIL_MAX_ORDERS = 8;
	/** A Spoil order is given again only after this pause (the bot walks into the 40 cast range meanwhile). */
	private static final long SPOIL_ORDER_MS = 1500;
	/** In this distance (plus both collision radii) the cast starts at once, without a walk the autoplay can interrupt. */
	private static final int SPOIL_REACH = 60;
	/** Newbie Guides of the 5 starting villages: buffs for levels 8-25 (bypass "supportmagic", handlers/bypass/npc/SupportMagic). */
	private static final Set<Integer> NEWBIE_GUIDES = Set.of(30598, 30599, 30600, 30601, 30602);
	private static final int NEWBIE_BUFF_MIN_LEVEL = 8;
	private static final int NEWBIE_BUFF_MAX_LEVEL = 25;
	/** Wind Walk (4322) is the first newbie buff (levels 8-24): its absence means "not buffed". */
	private static final int NEWBIE_WIND_WALK = 4322;
	private static final int NEWBIE_GUIDE_RANGE = 4500;
	private static final long NEWBIE_RETRY_MS = 20 * 60_000;
	private static final long NEWBIE_BUDGET_MS = 3 * 60_000; // Core 06.11: the walk to the guide takes at most this long.
	
	private final AiBot _bot;
	private volatile int _spoilTarget; // Object id of the monster the spoil reflex works on.
	private volatile int _spoilTries; // Real casts on _spoilTarget.
	private volatile int _spoilOrders; // useMagic orders on _spoilTarget.
	private volatile boolean _spoilPending; // Ordered, the cast has not been seen yet.
	private volatile long _spoilOrderAt;
	private volatile ScheduledFuture<?> _task;
	private int _spoiledKills; // Kills of monsters this bot had spoiled / all kills (debug log, scorecard).
	private int _allKills;
	private int _kills;
	private long _newbieUntil; // No newbie-buff attempt before this (failed / not offered).
	
	AiReflex(AiBot bot)
	{
		_bot = bot;
	}
	
	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}
	
	private void dbg(String category, String message)
	{
		AiDebugLog.log(_bot.getName(), category, message);
	}
	
	// ---------------------------------------------------------------- ADR-0121: the HP potion with the autoplay off

	/** The HP potions, the best first (Core 17.11: Greater ~750 HP over 15 s, Healing ~360, Lesser ~120). */
	private static final int[] HP_POTIONS =
	{
		1539,
		1061,
		1060
	};

	/** The best HP potion of the bag, 0 - none; one choice for the autoplay ({@link AiBot#refreshSupplies}) and {@link #potionOnFoot}. */
	static int hpPotion(IntPredicate has)
	{
		for (int id : HP_POTIONS)
		{
			if (has.test(id))
			{
				return id;
			}
		}
		return 0;
	}

	/** What the bot is doing on its feet, for {@link #potionDue}: running away, the escape (clearing the monsters or reading), a walk. */
	static String onFoot(boolean fleesMonsters, boolean fleesPlayer, boolean escaping, boolean moving)
	{
		return fleesMonsters ? "runs from monsters" : fleesPlayer ? "runs from a player" : escaping ? "escape" : moving ? "on the road" : null;
	}

	/**
	 * The rule (harness): the core's auto potion with the autoplay off. {@code doing} - {@link #onFoot}, {@code null} - it stands (a rest,
	 * a talk): no potion. {@code ownRules} - {@link #ownPotionRules}. The percent is compared like the core does (AutoUseTaskManager).
	 */
	static boolean potionDue(boolean autoplay, String doing, boolean peace, boolean ownRules, int hpPercent, int limit)
	{
		return !autoplay && (doing != null) && !peace && !ownRules && (hpPercent < limit);
	}

	/**
	 * Where this rule is silent: the Olympiad, a duel, an event, a raid, a siege, the festival have their own; the guard run goes to die
	 * (AiHunt.guardTick) - a potion would only make it longer; a fight of AiCombat (it starts the auto use itself).
	 */
	private static boolean ownPotionRules(AiBot bot, Player p)
	{
		return p.isInOlympiadMode() || p.isInDuel() || p.isOnEvent() || p.isInsideZone(ZoneId.SIEGE) || bot.getHunt().guardRun() //
			|| (bot.getCombat().isFighting() && !bot.getCombat().isFleeing()) || AiRaid.busy(bot) || AiSiege.busy(bot) || AiFestival.busy(bot);
	}

	/**
	 * ADR-0121 (log 25.12: 2 760 of 4 164 runs from monsters ended in death, most with 10+ HP potions in the bag): stopping the autoplay
	 * stops the core's auto use too, and nothing else drank. Every pump of the bot (0.6 s): below the usual percent it drinks the potion the
	 * autoplay would. The auto use itself stays off - its buffs would stop the runner. The potion is a simultaneous cast of no time: it stops
	 * neither the run nor the reading (AiBot counts the reading itself).
	 */
	static void potionOnFoot(AiBot bot, Player p)
	{
		if (p.isAutoPlaying() || !AutoPlayConfig.ENABLE_AUTO_POTION || p.isSitting() || p.isMounted() || p.isTeleporting() || !AiAct.canUseItems(p))
		{
			return;
		}
		final int limit = AiLimits.potionPercent(p, AiBot.AUTO_POTION_PCT);
		final int hp = p.getCurrentHpPercent();
		if (hp >= limit)
		{
			return; // The cheap question first: 800 bots ask every 0.6 s.
		}
		final String doing = onFoot(bot.getHunt().isFleeing(), bot.getCombat().isFleeing(), bot.isEscaping(), p.isMoving());
		if (!potionDue(false, doing, p.isInsideZone(ZoneId.PEACE), ownPotionRules(bot, p), hp, limit) || potionReuse(p))
		{
			return;
		}
		final Item potion = p.getInventory().getItemByItemId(hpPotion(id -> p.getInventory().getItemByItemId(id) != null));
		if ((potion == null) || (p.getItemRemainingReuseTime(potion.getObjectId()) > 0))
		{
			return;
		}
		final IItemHandler handler = ItemHandler.getInstance().getHandler(potion.getEtcItem());
		if ((handler == null) || !handler.onItemUse(p, potion, false))
		{
			return;
		}
		if (potion.getReuseDelay() > 0)
		{
			p.addTimeStampItem(potion, potion.getReuseDelay()); // As the core's auto use does: it asks this stamp when the autoplay is back.
		}
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "POTION", "HP potion " + potion.getName() + " (" + doing + "): HP " + (int) p.getCurrentHp() + "/" + p.getMaxHp() + ", limit " + limit + "%, left " + potion.getCount());
		}
	}

	/** An HP potion of any kind was drunk within its reuse (by this rule or by the core): the last Greater one is not followed by a Healing one at once. */
	private static boolean potionReuse(Player p)
	{
		for (int id : HP_POTIONS)
		{
			final ItemTemplate template = ItemData.getInstance().getTemplate(id);
			if ((template == null) || (template.getSkills() == null))
			{
				continue;
			}
			for (SkillHolder holder : template.getSkills())
			{
				if (p.getSkillRemainingReuseTime(holder.getSkill().getReuseHashCode()) > 0)
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Starts the spoil reflex (with the autoplay). */
	synchronized void start()
	{
		if ((_task == null) || _task.isDone())
		{
			_task = ThreadPool.scheduleAtFixedRate(this::spoilReflex, REFLEX_MS, REFLEX_MS);
		}
	}
	
	/** Stops the spoil reflex (autoplay off). */
	synchronized void stop()
	{
		if (_task != null)
		{
			_task.cancel(false);
			_task = null;
		}
	}
	
	/**
	 * The autoplay rotation. Core 19.11 (user 19.11: "the bots fight with newbie skills - Wind Strike, the newbie Vampiric Touch at 70"):
	 * the strong skills of the class by AiTactics.autoSkills (kb\class_combat.json + the power rule), the old list is replaced - it
	 * used to be every known damage skill, the rotation cast them in turn. Call again after learning skills.
	 */
	static void refreshAutoSkills(Player player)
	{
		final List<Integer> autoSkills = player.getAutoUseSettings().getAutoSkills();
		final List<Integer> want = AiTactics.autoSkills(player);
		if (!autoSkills.equals(want))
		{
			autoSkills.clear();
			autoSkills.addAll(want);
			player.getAutoUseSettings().resetSkillOrder();
		}
	}

	/**
	 * Puts self-buffs (Might, Shield, Battle Roar...) into auto use; AutoUse recasts them when they run out.
	 * Core 06.11b (user: "mages heal all the time, even at full HP, then sit for mana"): only skills with a lasting effect -
	 * AutoUse recasts a buff whenever its effect is missing, and a heal never leaves one: Self Heal (1216) was cast every 10 s
	 * (5 s cast, 9 MP) by 662 autoplay starts of the run. Heals, crafts and Bandage are taken out; heals are AiCombat's job (HP < 65%).
	 */
	static void refreshAutoBuffs(Player player)
	{
		final java.util.Collection<Integer> autoBuffs = player.getAutoUseSettings().getAutoBuffs();
		autoBuffs.removeIf(id ->
		{
			final Skill known = player.getKnownSkill(id);
			return (known == null) || !lastingSelfBuff(known);
		});
		for (Skill skill : player.getAllSkills())
		{
			if (skill.isActive() && !skill.isToggle() && !skill.isDamage() && !skill.isDebuff() && (skill.getTargetType() == TargetType.SELF) && lastingSelfBuff(skill) && !autoBuffs.contains(skill.getId()))
			{
				autoBuffs.add(skill.getId());
			}
		}
	}

	/** A self skill worth recasting when it runs out: it leaves an effect with a duration, and it is not a heal. */
	static boolean lastingSelfBuff(Skill skill)
	{
		if (skill.hasEffectType(org.l2jmobius.gameserver.mechanics.effects.EffectType.HEAL, org.l2jmobius.gameserver.mechanics.effects.EffectType.CPHEAL, org.l2jmobius.gameserver.mechanics.effects.EffectType.MANAHEAL_BY_LEVEL, org.l2jmobius.gameserver.mechanics.effects.EffectType.MANAHEAL_PERCENT, org.l2jmobius.gameserver.mechanics.effects.EffectType.DISPEL, org.l2jmobius.gameserver.mechanics.effects.EffectType.DISPEL_BY_SLOT))
		{
			return false;
		}
		// Core 26.11c (user quiz 26.11): Guts and Zealot are the Destroyer's limit skills - AiLimits / AiTacticsPlan cast them (Guts only while
		// Frenzy is on cooldown: one effect slot; Zealot in a fight, a raid, after a drain), not the core's auto use.
		// ADR-0089 (owner report 20.12): nor the saves a class plan keeps for a situation (Ultimate Defense - a player or a raid boss on
		// it at low HP) - AiTacticsPlan.emergency casts them in the fight, the auto use cast them standing idle.
		return (skill.getAbnormalTime() > 0) && (skill.getId() != 1320) && (skill.getId() != 1321) && (skill.getId() != 1322) && (skill.getId() != SNIPE) && (skill.getId() != AiLimits.GUTS) && (skill.getId() != AiLimits.ZEALOT) && !AiTacticsPlan.situational(skill.getId());
	}

	/**
	 * Core 18.11 (18.11 run: Valvin / Kalan / Joriel, all Hawkeyes, were the top 3 of STUCK - 887 / 861 / 833 lines, ~35 min of 102 each
	 * "MOVEMENT DISABLED, IMMOBILIZED"): Snipe roots the archer while it lasts, so it is never an auto buff - an archer that walks to the
	 * next monster cannot stand still for it.
	 */
	private static final int SNIPE = 313;

	/**
	 * Level 8-25 in a starting village: walk to the Newbie Guide and take his buffs (bypass "supportmagic", the same handler a
	 * player's click runs; the server checks level, newbie status and class). Not offered (no Wind Walk after the call) or no
	 * way to him: no new try for {@value #NEWBIE_RETRY_MS} ms.
	 * @return {@code true} while busy with it (walking to the guide)
	 */
	boolean newbieBuffs(Player player)
	{
		final int level = player.getLevel();
		final long now = System.currentTimeMillis();
		final AiIntent intent = _bot.getIntent();
		if ((level < NEWBIE_BUFF_MIN_LEVEL) || (level > NEWBIE_BUFF_MAX_LEVEL) || (now < _newbieUntil) || player.isAffectedBySkill(NEWBIE_WIND_WALK) || (player.getPlayerClass().level() >= 3))
		{
			if (intent.holds(AiIntent.NEWBIE))
			{
				intent.release(AiIntent.NEWBIE, true, 0, "buffed / not needed any more");
			}
			return false;
		}
		// Core 06.11 (Torard / Pervin): the guide was looked for within 4500 on every tick, so crossing that circle on a road
		// switched the bot between the guide and its quest every 36 s. Started once, the walk is kept (hysteresis: up to twice the
		// range) until the guide is reached, the way is blocked or the budget is spent.
		final boolean committed = intent.holds(AiIntent.NEWBIE);
		final Npc guide = AiSocial.findNpc(player, committed ? NEWBIE_GUIDE_RANGE * 2 : NEWBIE_GUIDE_RANGE, n -> NEWBIE_GUIDES.contains(n.getId()));
		if (guide == null)
		{
			if (committed)
			{
				intent.release(AiIntent.NEWBIE, false, NEWBIE_RETRY_MS, "the guide is out of sight");
				_newbieUntil = now + NEWBIE_RETRY_MS;
			}
			return false;
		}
		if (!intent.claim(AiIntent.NEWBIE, AiIntent.PRIO_ERRAND, NEWBIE_BUDGET_MS, "newbie buffs at " + guide.getName()))
		{
			if (committed || intent.cooling(AiIntent.NEWBIE))
			{
				_newbieUntil = now + NEWBIE_RETRY_MS; // Budget spent or cooled down after an oscillation.
			}
			return false;
		}
		if (player.calculateDistance2D(guide) > NPC_INTERACT)
		{
			if (_bot.getMove().goAct(guide.getX(), guide.getY(), guide.getZ(), NPC_INTERACT - 50, "идёт к помощнику новичков за бафом") == AiMove.Result.BLOCKED)
			{
				_newbieUntil = now + NEWBIE_RETRY_MS;
				intent.release(AiIntent.NEWBIE, false, NEWBIE_RETRY_MS, "no way to the guide");
				if (dbg())
				{
					dbg("HUNT", "newbie buffs: no way to " + guide.getName() + " from " + AiBot.pos(player));
				}
				return false;
			}
			return true;
		}
		intent.release(AiIntent.NEWBIE, true, 0, "at the guide");
		_newbieUntil = now + NEWBIE_RETRY_MS;
		final IBypassHandler handler = BypassHandler.getInstance().getHandler("supportmagic");
		if (handler == null)
		{
			if (dbg())
			{
				dbg("HUNT", "newbie buffs: no 'supportmagic' bypass handler on this server");
			}
			return false;
		}
		player.setTarget(guide);
		handler.onCommand("supportmagic", player, guide);
		ThreadPool.schedule(() ->
		{
			final boolean buffed = player.isAffectedBySkill(NEWBIE_WIND_WALK);
			if (buffed)
			{
				_bot.event("buff", "взял баф у помощника новичков (" + guide.getName() + ")");
			}
			if (dbg())
			{
				dbg("HUNT", "newbie buffs at " + guide.getName() + " (Lv " + level + ", newbie " + player.isNewbie() + "): " + (buffed ? "BUFFED" : "not given (server refused: level / newbie status)"));
			}
		}, 4000);
		return true;
	}
	
	// ---------------------------------------------------------------- spoil / sweep / kills


	/**
	 * Spoil like a spoiler (whoever knows Spoil: the dwarves, everybody with life.ini SpoilDwarvesOnly = false - {@link AiSpoilRule}),
	 * every {@value #REFLEX_MS} ms while the autoplay hunts: Spoil is the
	 * first action on a new live monster target and is cast again when the 10 s reuse is over and the monster still has more than
	 * {@value #SPOIL_MIN_HP}% HP - up to {@value #SPOIL_MAX_TRIES} real casts. A cast is counted when Spoil goes into its reuse
	 * after our order (R3: 22:15 log - 4 orders in 1.2 s while the bot still ran to the monster, MP unchanged, no cast, then the
	 * autoplay turned the cast into an attack: 6 of 28 kills spoiled). An order is repeated every {@value #SPOIL_ORDER_MS} ms at
	 * most; a far bot gets one order (it walks into the 40 range itself), a near one casts at once.
	 */
	private void spoilReflex()
	{
		try
		{
			final Player player = _bot.getPlayer();
			if ((player == null) || player.isDead() || !player.isAutoPlaying() || player.isCastingNow() || (player.getQueuedSkill() != null))
			{
				if ((player != null) && !player.isDead() && player.isAutoPlaying() && player.isCastingNow() && !sweeping())
				{
					AiHuntSkills.whileCasting(_bot, player); // ADR-0132: the over-hit nuke right after the one in the hands.
				}
				return;
			}
			if (sweeping())
			{
				return; // Owner report 11.12 (quiz 11.12): the sweep first - no kiting / backstab step, sowing or Spoil on another target meanwhile.
			}
			if (AiTacticsFight.pveTick(_bot, player))
			{
				return; // Core 19.11: kiting, the point-blank skill, a backstab, a healer out of the melee.
			}
			if (AiManor.sowReflex(_bot, player))
			{
				return; // Core 19.11b: a seed of the land on a fresh monster before the first hit.
			}
			final Skill spoil = player.getKnownSkill(SPOIL);
			if ((spoil == null) || AiBag.lowRoom(player))
			{
				return; // Core 03.12 (user quiz 03.12): fewer than AiBag.RESERVE free slots - no spoil (the sweep would drop on the ground).
			}
			if (_spoilPending && player.isSkillDisabled(spoil))
			{
				_spoilPending = false; // The ordered cast happened (reuse started): one real try.
				_spoilTries++;
				if (dbg())
				{
					final WorldObject t = World.findObject(_spoilTarget);
					dbg("COMBAT", "Spoil cast " + _spoilTries + "/" + SPOIL_MAX_TRIES + " on #" + _spoilTarget + ": " + ((t instanceof Monster m) && m.isSpoiled() ? "SPOILED" : "failed") + ", MP " + (int) player.getCurrentMp());
				}
			}
			if (!(player.getTarget() instanceof Monster mob) || mob.isAlikeDead() || mob.isRaid())
			{
				return;
			}
			if (mob.getObjectId() != _spoilTarget)
			{
				_spoilTarget = mob.getObjectId();
				_spoilTries = 0;
				_spoilOrders = 0;
				_spoilPending = false;
			}
			if (mob.isSpoiled() || (_spoilTries >= SPOIL_MAX_TRIES) || (_spoilOrders >= SPOIL_MAX_ORDERS) || (mob.getCurrentHp() < ((mob.getMaxHp() * SPOIL_MIN_HP) / 100.0)))
			{
				return;
			}
			if (player.isSkillDisabled(spoil) || (player.getCurrentMp() < (spoil.getMpConsume() + spoil.getMpInitialConsume())))
			{
				return;
			}
			if (player.getCurrentHp() < (player.getMaxHp() * SPOIL_MIN_OWN_HP))
			{
				return; // Core 17.11 (Norus 12:16: two Spoil casts at 42% HP with a mob on him, died): survival first, the casts go to damage.
			}
			final Creature victim = AiBot.victimOf(mob); // ADR-0078 (run 17.12: three reads - the target was gone by the third, NullPointerException).
			if ((victim != null) && (victim != player) && victim.isPlayable())
			{
				return; // Somebody else's fight.
			}
			final long now = System.currentTimeMillis();
			final double reach = spoil.getCastRange() + player.getTemplate().getCollisionRadius() + mob.getTemplate().getCollisionRadius() + SPOIL_REACH;
			final double distance = player.calculateDistance2D(mob);
			if (_spoilPending && ((now - _spoilOrderAt) < SPOIL_ORDER_MS))
			{
				return; // Walking into range / about to cast.
			}
			if (_spoilPending && (distance > reach) && (player.getAI().getIntention() == Intention.CAST) && ((now - _spoilOrderAt) < (4 * SPOIL_ORDER_MS)))
			{
				return; // Still walking to cast.
			}
			_spoilPending = true;
			_spoilOrderAt = now;
			_spoilOrders++;
			if (dbg())
			{
				dbg("COMBAT", "Spoil on " + AiBot.describeObject(player, mob) + ", order " + _spoilOrders + "/" + SPOIL_MAX_ORDERS + ", casts " + _spoilTries + "/" + SPOIL_MAX_TRIES + (distance > reach ? ", walks into range" : ", in range") + ", MP " + (int) player.getCurrentMp() + (player.isAttackingNow() ? ", while attacking" : ""));
			}
			player.useMagic(spoil, false, false);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: spoil reflex failed for " + _bot.getName(), e);
		}
	}
	
	/** A monster this bot killed: the kill journal and counters (the sweep of a spoiled corpse - {@link #onSpoiledCorpse}, whoever killed it). */
	void onKill(Attackable mob)
	{
		final Player player = _bot.getPlayer();
		if (dbg() && (player != null))
		{
			final int levelGap = player.getLevel() - mob.getLevel();
			final String context = (levelGap >= 11) ? _bot.getHunt().lowLevelKillContext(mob.getId()) + ", levelGap=" + levelGap + ", npcId=" + mob.getId() : "";
			dbg("KILL", "killed " + mob.getName() + "#" + mob.getObjectId() + " Lv" + mob.getLevel() + " at " + AiBot.pos(mob) + (mob.isSpoiled() ? ", spoiled by " + (mob.getSpoilerObjectId() == player.getObjectId() ? "me" : "someone else") : ", not spoiled" + (mob.getObjectId() == _spoilTarget ? " (" + _spoilTries + " Spoil cast(s), " + _spoilOrders + " order(s))" : " (no Spoil cast)")) + ", my HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ", adena " + player.getAdena() + ", spoiled kills " + (_spoiledKills + (mob.isSpoiled() && (mob.getSpoilerObjectId() == player.getObjectId()) ? 1 : 0)) + "/" + (_allKills + 1) + context + AiHuntSkills.killed(mob));
		}
		_kills++;
		_allKills++;
		_bot.getMemory().recordKill(mob.getName()); // R4-fix P4: the kill journal by names.
		if (mob.isSpoiled() && (player != null) && (mob.getSpoilerObjectId() == player.getObjectId()))
		{
			_spoiledKills++;
		}
		_bot.event("kill", "убил мобов: " + _kills + " (последний " + mob.getName() + ", ур. " + mob.getLevel() + ")");
		// Owner report 11.12 (quiz 11.12): the Sweeper is no longer ordered here - AiBotManager hands every spoiled corpse of this bot, whoever
		// killed it, to the sweep queue (onSpoiledCorpse), which works until the corpse is swept or gone.
	}

	// ---------------------------------------------------------------- the sweep queue (owner report 11.12, quiz 11.12)

	/** What the sweep step does with the corpse in work ({@link #sweepStep}). */
	enum SweepStep
	{
		/** Keep the corpse and hold the bot: the cast is on, the rewards are not counted yet, the bot is stunned, the order pause. */
		WAIT,
		/** Walk to the corpse (out of the Sweeper range). */
		WALK,
		/** Target the corpse and cast Sweeper (in range, nothing cast now). */
		ORDER,
		/** Keep the corpse, let the bot fight / flee first (it may still be lying there afterwards). */
		LATER,
		/** Out of the queue without a sweep (the reason is logged). */
		DROP,
		/** Swept after our order(s). */
		DONE
	}

	/** The verdict of {@link #sweepStep}: the step and the reason (debug log). */
	record SweepVerdict(SweepStep step, String reason)
	{
	}

	/**
	 * The numbers the sweep step decides on (no core objects: the harness builds them).
	 * @param botDead the bot is dead or out of the world
	 * @param corpseGone the corpse is gone (decayed, respawned, not dead)
	 * @param sweepActive the corpse still holds its spoil ({@code Attackable#isSweepActive})
	 * @param corpseOld too little time left before the decay for a corpse skill ({@code Attackable#isOldCorpse})
	 * @param ageMs since the corpse came into the queue
	 * @param distance 2D distance bot - corpse
	 * @param reach the Sweeper cast range plus both collision radii
	 * @param lowRoom fewer free bag slots than the reserve ({@code AiBag.lowRoom})
	 * @param mpShort not enough MP for Sweeper
	 * @param orders Sweeper orders given on this corpse
	 * @param sinceOrderMs since the last order (any big number before the first)
	 * @param busy the bot flees or AiCombat fights (PvP, a partner's fight)
	 * @param hpRatio current HP / max HP of the bot
	 * @param underAttack a monster fights the bot
	 * @param canAct not stunned / paralyzed / asleep / control blocked ({@code AiAct.canUseItems})
	 * @param rooted the bot cannot move
	 * @param castBusy a cast is on, a skill is queued or Sweeper is in its reuse
	 * @param walkMs time walked to this corpse so far
	 * @param stallMs time walked without getting {@value #SWEEP_PROGRESS} closer
	 */
	record SweepFacts(boolean botDead, boolean corpseGone, boolean sweepActive, boolean corpseOld, long ageMs, double distance, double reach, boolean lowRoom, boolean mpShort, int orders, long sinceOrderMs, boolean busy, double hpRatio, boolean underAttack, boolean canAct, boolean rooted, boolean castBusy, long walkMs, long stallMs)
	{
	}

	/** Sweep step period. */
	static final long SWEEP_STEP_MS = 300;
	/**
	 * The spoil of a corpse is counted after the death event (Creature#doDie notifies OnCreatureDeath before calculateRewards): until this
	 * age "nothing to sweep" means "not counted yet".
	 */
	static final long SWEEP_GRACE_MS = 700;
	/** Hard ceiling of a queue entry (a corpse lies ~8-17 s; no entry holds the bot longer). */
	static final long SWEEP_MAX_MS = 20_000;
	/** A corpse farther than this is not walked to. */
	static final int SWEEP_MAX_RANGE = 1500;
	/** Pause between two Sweeper orders on one corpse (hit time 500 ms + the reuse; no order every step). */
	static final long SWEEP_ORDER_MS = 1200;
	/** Sweeper orders per corpse; after the last one and its pause without a sweep - dropped (weight, a failed condition). */
	static final int SWEEP_MAX_ORDERS = 4;
	/** Walking time per corpse at most. */
	static final long SWEEP_WALK_MS = 10_000;
	/** Walking without getting {@value #SWEEP_PROGRESS} closer this long - no way to the corpse. */
	static final long SWEEP_STALL_MS = 2500;
	/** Game units: "closer" for the stall check. */
	static final int SWEEP_PROGRESS = 20;
	/** A walk order is renewed after this even while the bot moves (the autoplay's pick-up may have turned it). */
	static final long SWEEP_WALK_RENEW_MS = 1000;
	/** {@link #sweeping} stays true this long after the last step that held the bot (lets go by itself if the task stopped). */
	static final long SWEEP_HOLD_MS = 1000;
	/**
	 * Owner report 11.12 (quiz 11.12): monsters on the bot do not stop the sweep - it is the first thing after the kill; only below this share
	 * of HP with a monster on it the bot fights back first, the sweep comes after if the corpse still lies there.
	 */
	static final double SWEEP_FIGHT_HP = 0.4;

	/**
	 * Owner report 11.12 (quiz 11.12): the decision of one sweep step on the corpse in work - pure (numbers in, a verdict out). The order: the
	 * bot or the corpse gone, the ceiling, swept / nothing to sweep, the corpse too old or too far, the bag, MP, the orders spent; then what
	 * keeps the corpse (flee / fight, low HP under a monster, stunned, a cast on); then the order in range or the walk out of it.
	 */
	static SweepVerdict sweepStep(SweepFacts f)
	{
		if (f.botDead())
		{
			return new SweepVerdict(SweepStep.DROP, "the bot is dead / out of the world");
		}
		if (f.corpseGone())
		{
			return new SweepVerdict(SweepStep.DROP, "the corpse is gone");
		}
		if (!f.sweepActive())
		{
			if (f.orders() > 0)
			{
				return new SweepVerdict(SweepStep.DONE, "swept");
			}
			if (f.ageMs() < SWEEP_GRACE_MS)
			{
				return new SweepVerdict(SweepStep.WAIT, "the spoil is not counted yet");
			}
			return new SweepVerdict(SweepStep.DROP, "nothing to sweep (an empty spoil or swept by a party mate)");
		}
		if (f.ageMs() > SWEEP_MAX_MS)
		{
			return new SweepVerdict(SweepStep.DROP, "in the queue over " + (SWEEP_MAX_MS / 1000) + " s");
		}
		if (f.corpseOld())
		{
			return new SweepVerdict(SweepStep.DROP, "the corpse is too old (about to decay)");
		}
		if (f.distance() > SWEEP_MAX_RANGE)
		{
			return new SweepVerdict(SweepStep.DROP, "the corpse is too far (" + (int) f.distance() + ")");
		}
		if (f.lowRoom())
		{
			return new SweepVerdict(SweepStep.DROP, "low on bag room");
		}
		if (f.mpShort())
		{
			return new SweepVerdict(SweepStep.DROP, "not enough MP for Sweeper");
		}
		if ((f.orders() >= SWEEP_MAX_ORDERS) && (f.sinceOrderMs() >= SWEEP_ORDER_MS))
		{
			return new SweepVerdict(SweepStep.DROP, f.orders() + " order(s) without a sweep");
		}
		if (f.busy())
		{
			return new SweepVerdict(SweepStep.LATER, "fleeing / fighting");
		}
		if ((f.hpRatio() < SWEEP_FIGHT_HP) && f.underAttack())
		{
			return new SweepVerdict(SweepStep.LATER, "HP below " + (int) (SWEEP_FIGHT_HP * 100) + "% with a monster on me - fights back first");
		}
		if (!f.canAct())
		{
			return new SweepVerdict(SweepStep.WAIT, "cannot act (stun / sleep / paralysis)");
		}
		if (f.castBusy())
		{
			return new SweepVerdict(SweepStep.WAIT, "a cast is on");
		}
		if (f.distance() <= f.reach())
		{
			if (f.sinceOrderMs() < SWEEP_ORDER_MS)
			{
				return new SweepVerdict(SweepStep.WAIT, "the order pause");
			}
			return new SweepVerdict(SweepStep.ORDER, "in range");
		}
		if (f.walkMs() > SWEEP_WALK_MS)
		{
			return new SweepVerdict(SweepStep.DROP, "no way to the corpse (walked " + (f.walkMs() / 1000) + " s)");
		}
		if (f.stallMs() > SWEEP_STALL_MS)
		{
			return new SweepVerdict(SweepStep.DROP, "no way to the corpse (no progress for " + (f.stallMs() / 1000) + " s)");
		}
		if (f.rooted())
		{
			return new SweepVerdict(SweepStep.WAIT, "cannot move");
		}
		return new SweepVerdict(SweepStep.WALK, "out of range (" + (int) f.distance() + " > " + (int) f.reach() + ")");
	}

	/** A spoiled corpse of this bot waiting for the sweep. */
	private static final class Corpse
	{
		final Attackable mob;
		final int objectId;
		final String name;
		final String killer;
		final long since;
		int orders;
		long orderAt;
		long walkMs;
		long walkTickAt; // 0 - not walking at the last step.
		long walkOrderAt;
		boolean walked; // A walk to it was ordered once (the move reset, the log line).
		double bestDistance = Double.MAX_VALUE;
		long progressAt;
		boolean laterLogged;

		Corpse(Attackable mob, String killer, long now)
		{
			this.mob = mob;
			objectId = mob.getObjectId();
			name = mob.getName();
			this.killer = killer;
			since = now;
			progressAt = now;
		}
	}

	/** Spoiled corpses of this bot not swept yet (guarded by this). */
	private final List<Corpse> _corpses = new ArrayList<>();
	/** The corpse in work (one of {@link #_corpses}), {@code null} - the nearest is taken next (guarded by this). */
	private Corpse _corpse;
	/** The sweep step task: runs while {@link #_corpses} is not empty, with or without the autoplay (guarded by this). */
	private ScheduledFuture<?> _sweepTask;
	/** {@link #sweeping} is true until this moment. */
	private volatile long _sweepHoldUntil;

	/**
	 * Owner report 11.12 (quiz 11.12): a monster this bot spoiled died - by its hand, a party mate's, a pet's or a summon's (AiBotManager). The
	 * corpse joins the queue; the sweep step ({@link #sweepTick}) runs every {@value #SWEEP_STEP_MS} ms until the queue is empty.
	 */
	void onSpoiledCorpse(Attackable mob, String killer)
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead())
		{
			return;
		}
		if (player.getKnownSkill(SWEEPER) == null)
		{
			if (dbg())
			{
				dbg("KILL", "spoiled " + mob.getName() + "#" + mob.getObjectId() + " died (killer " + killer + ") but I have NO Sweeper skill");
			}
			return;
		}
		final int queued;
		synchronized (this)
		{
			for (Corpse c : _corpses)
			{
				if (c.objectId == mob.getObjectId())
				{
					return;
				}
			}
			_corpses.add(new Corpse(mob, killer, System.currentTimeMillis()));
			queued = _corpses.size();
			if ((_sweepTask == null) || _sweepTask.isDone())
			{
				_sweepTask = ThreadPool.scheduleAtFixedRate(this::sweepTick, SWEEP_STEP_MS, SWEEP_STEP_MS);
			}
		}
		_sweepHoldUntil = System.currentTimeMillis() + SWEEP_HOLD_MS; // Hold from the death on: nothing walks the bot off before the first step.
		if (dbg())
		{
			dbg("KILL", "SWEEP queued " + mob.getName() + "#" + mob.getObjectId() + " (killer " + killer + ") at " + AiBot.pos(mob) + ", " + (int) player.calculateDistance2D(mob) + " away, queue " + queued);
		}
	}

	/**
	 * Owner report 11.12 (quiz 11.12): a spoiled corpse is being swept - walked to, cast at, or waited for (a cast on, the rewards not counted
	 * yet); false while the sweep waits for a fight (below {@link #SWEEP_FIGHT_HP} HP with a monster on the bot, a flee) and with no corpse.
	 */
	boolean sweeping()
	{
		return System.currentTimeMillis() < _sweepHoldUntil;
	}

	/** One sweep step: the corpse in work is decided on ({@link #sweepStep}); dropped / done corpses leave the queue, the next is taken at once. */
	private void sweepTick()
	{
		try
		{
			final Player player = _bot.getPlayer();
			for (int guard = 0; guard < 16; guard++)
			{
				final Corpse c;
				synchronized (this)
				{
					if (_corpses.isEmpty())
					{
						_corpse = null;
						_sweepHoldUntil = 0;
						if (_sweepTask != null)
						{
							_sweepTask.cancel(false);
							_sweepTask = null;
						}
						return;
					}
					if ((_corpse == null) || !_corpses.contains(_corpse))
					{
						_corpse = nearest(player);
					}
					c = _corpse;
				}
				final long now = System.currentTimeMillis();
				final SweepFacts facts = facts(player, c, now);
				final SweepVerdict verdict = sweepStep(facts);
				switch (verdict.step())
				{
					case DONE:
					case DROP:
					{
						synchronized (this)
						{
							_corpses.remove(c);
							_corpse = null;
						}
						if (dbg())
						{
							if (verdict.step() == SweepStep.DONE)
							{
								dbg("KILL", "SWEPT " + c.name + "#" + c.objectId + " after " + c.orders + " order(s), " + (now - c.since) + " ms (killer " + c.killer + ")");
							}
							else
							{
								dbg("KILL", "SWEEP dropped: " + verdict.reason() + " - " + c.name + "#" + c.objectId + " (killer " + c.killer + "), " + c.orders + " order(s), " + (now - c.since) + " ms");
							}
						}
						continue; // The next corpse at once.
					}
					case LATER:
					{
						_sweepHoldUntil = 0;
						stillWalking(c, now, false);
						if (dbg() && !c.laterLogged)
						{
							c.laterLogged = true;
							dbg("KILL", "SWEEP later: " + verdict.reason() + " - " + c.name + "#" + c.objectId + ", my HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp());
						}
						return;
					}
					case WAIT:
					{
						_sweepHoldUntil = now + SWEEP_HOLD_MS;
						stillWalking(c, now, false);
						return;
					}
					case WALK:
					{
						_sweepHoldUntil = now + SWEEP_HOLD_MS;
						walkTo(player, c, now);
						return;
					}
					case ORDER:
					{
						_sweepHoldUntil = now + SWEEP_HOLD_MS;
						stillWalking(c, now, false);
						order(player, c, now);
						return;
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: sweep step failed for " + _bot.getName(), e);
		}
	}

	/** The queued corpse nearest to the bot (the first one without a player). Called under the monitor. */
	private Corpse nearest(Player player)
	{
		Corpse best = _corpses.get(0);
		if (player == null)
		{
			return best;
		}
		double bestDistance = Double.MAX_VALUE;
		for (Corpse c : _corpses)
		{
			final double d = player.calculateDistance2D(c.mob);
			if (d < bestDistance)
			{
				bestDistance = d;
				best = c;
			}
		}
		return best;
	}

	/** The numbers of {@link #sweepStep} for this corpse now; the walk progress is updated here. */
	private SweepFacts facts(Player player, Corpse c, long now)
	{
		final Attackable mob = c.mob;
		final boolean botDead = (player == null) || player.isDead() || !player.isOnline();
		final boolean gone = (mob == null) || !mob.isDead() || mob.isDecayed() || (World.findObject(c.objectId) != mob);
		final Skill sweeper = botDead ? null : player.getKnownSkill(SWEEPER);
		if (botDead || gone || (sweeper == null))
		{
			return new SweepFacts(botDead || (sweeper == null), gone, false, false, now - c.since, 0, 0, false, false, c.orders, Long.MAX_VALUE, false, 1, false, true, false, false, 0, 0);
		}
		final double distance = player.calculateDistance2D(mob);
		final double reach = sweeper.getCastRange() + player.getTemplate().getCollisionRadius() + mob.getTemplate().getCollisionRadius();
		if (distance < (c.bestDistance - SWEEP_PROGRESS))
		{
			c.bestDistance = distance;
			c.progressAt = now;
		}
		final boolean busy = _bot.getCombat().isFighting() || _bot.getCombat().isFleeing() || _bot.getHunt().isFleeing();
		final boolean castBusy = player.isCastingNow() || (player.getQueuedSkill() != null) || player.isSkillDisabled(sweeper);
		final boolean mpShort = player.getCurrentMp() < (sweeper.getMpConsume() + sweeper.getMpInitialConsume());
		final boolean old = mob.isOldCorpse(null, NpcConfig.CORPSE_CONSUME_SKILL_ALLOWED_TIME_BEFORE_DECAY, false);
		return new SweepFacts(false, false, mob.isSweepActive(), old, now - c.since, distance, reach, AiBag.lowRoom(player), mpShort, c.orders, c.orders == 0 ? Long.MAX_VALUE : now - c.orderAt, busy, player.getCurrentHp() / Math.max(1, player.getMaxHp()), _bot.isUnderAttack(), AiAct.canUseItems(player), player.isMovementDisabled(), castBusy, c.walkMs, now - c.progressAt);
	}

	/** Walk time and progress bookkeeping: only the time of WALK steps counts; any other step restarts the stall clock. */
	private static void stillWalking(Corpse c, long now, boolean walking)
	{
		if (walking)
		{
			if (c.walkTickAt > 0)
			{
				c.walkMs += now - c.walkTickAt;
			}
			c.walkTickAt = now;
			return;
		}
		c.walkTickAt = 0;
		c.bestDistance = Double.MAX_VALUE;
		c.progressAt = now;
	}

	/** WALK: the bot walks to the corpse itself (an order of the core's CAST walk would lose its target to the autoplay on the way). */
	private void walkTo(Player player, Corpse c, long now)
	{
		final boolean first = !c.walked;
		c.walked = true;
		stillWalking(c, now, true);
		if (player.isSitting())
		{
			_bot.stand();
			return;
		}
		if (first)
		{
			_bot.getMove().reset(); // No walk of another goal is pumped on between the sweep's own orders.
		}
		if (!player.isMoving() || ((now - c.walkOrderAt) > SWEEP_WALK_RENEW_MS))
		{
			c.walkOrderAt = now;
			player.setTarget(c.mob); // The autoplay sees a dead target and takes no live one (AiHunt.autoPlayTarget gives none while sweeping).
			player.getAI().setIntentionMoveTo(new Location(c.mob.getX(), c.mob.getY(), c.mob.getZ()));
			if (dbg() && first)
			{
				dbg("KILL", "SWEEP walks to " + c.name + "#" + c.objectId + ", " + (int) player.calculateDistance2D(c.mob) + " away");
			}
		}
	}

	/** ORDER: target the corpse and cast Sweeper (in range: the cast starts at once, the autoplay skips a casting player). */
	private void order(Player player, Corpse c, long now)
	{
		final Skill sweeper = player.getKnownSkill(SWEEPER);
		if (sweeper == null)
		{
			return;
		}
		if (player.isSitting())
		{
			_bot.stand();
			return;
		}
		c.orders++;
		c.orderAt = now;
		player.setTarget(c.mob);
		final boolean started = player.useMagic(sweeper, false, false);
		if (dbg())
		{
			dbg("KILL", "Sweeper on " + c.name + "#" + c.objectId + ", order " + c.orders + "/" + SWEEP_MAX_ORDERS + (started ? "" : " (not started)") + ", " + (int) player.calculateDistance2D(c.mob) + " away");
		}
	}

	/** A new kill counter starts after anything else happened (the journal line "killed N" counts one hunt). */
	void resetKills()
	{
		_kills = 0;
	}

	// ---------------------------------------------------------------- level-up

	/**
	 * Level reached (also called on spawn to catch up): learn the skills the level allows (server rule: auto-learn without
	 * spellbooks, the same as for players), buy the next profession at 20 / 40 at the Class Manager price
	 * ({@link AiBrain#professionFee}; only if the bot has the adena), refresh auto skills and buffs.
	 * Core 07.11b: the 3rd profession (Lv 76) is bought the same way (BotProfessionFee3).
	 */
	/**
	 * N1 (31.10 night log: only 4 of 19 bots got a profession - the purchase was checked only at the moment of a level-up, when the
	 * money had just gone on gear): called every minute (AiBot slow tick) - a due profession is bought as soon as the adena is there.
	 */
	void professionCheck()
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead() || player.isSubClassActive())
		{
			return;
		}
		final PlayerClass current = player.getPlayerClass();
		final int tier = current.level();
		if (AiCompanion.gifted(_bot))
		{
			if (!current.getNextClasses().isEmpty() && (player.getLevel() >= AiBrain.professionLevel(tier)))
			{
				grantProfession(); // Companion (09.12, owner quiz): on service the due profession is free, never bought (Claude only, ADR-0037).
			}
			return;
		}
		final int fee = AiBrain.professionFee(tier);
		if ((fee < 0) || !AiBrain.classManagerOpen() || (player.getLevel() < AiBrain.professionLevel(tier)) || (player.getAdena() < fee) || _bot.getQuest().prefersQuest())
		{
			return;
		}
		try
		{
			if (buyProfession(player, current, player.getLevel(), fee))
			{
				player.giveAvailableSkills(false, true, true);
				AiSpoilRule.apply(player); // ADR-0108 (owner quiz 24.12): the core gives Spoil / Sweeper to every class - only a dwarf keeps them.
				refreshAutoSkills(player);
				refreshAutoBuffs(player);
				_bot.equipBestNow();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: profession purchase failed for " + _bot.getName(), e);
		}
	}

	/** Pays the Class Manager fee and changes the class (server rule C3). @return {@code true} if the class changed */
	private boolean buyProfession(Player player, PlayerClass current, int level, int fee)
	{
		// Core 01.12c (bug report 01.12 #1, review): no bag slot check for the class change coupons - 8869 / 8870 are is_dropable = false in the
		// datapack, the core never drops them (Player#addItem drops only a dropable item), and a full bag must not hold the profession back.
		if (!player.reduceAdena(ItemProcessType.FEE, fee, player, false))
		{
			return false;
		}
		final List<Integer> options = new ArrayList<>();
		for (PlayerClass next : current.getNextClasses())
		{
			options.add(next.getId());
		}
		final int chosen = AiBrain.chooseNextClass(options, _bot.getName());
		if (dbg())
		{
			dbg("LEVEL", "paid " + fee + " for the profession, options " + options + ", chosen " + chosen);
		}
		if (chosen < 0)
		{
			player.addAdena(ItemProcessType.REFUND, fee, player, false); // No next class: the fee goes back.
			return false;
		}
		player.setPlayerClass(chosen);
		player.setBaseClass(chosen);
		// Core 07.11d: the village masters give Shadow Item Exchange Coupons with the 1st / 2nd class change (15 D / 15 C, datapack
		// village_master scripts) - the Class Manager does too, for bots and players alike (LiveServer); the bot trades them for a
		// Shadow weapon of its role at a weapon merchant (AiTrip COUPON step).
		final int[] coupons = AiData.classChangeCoupons(player.getPlayerClass().level());
		if (coupons != null)
		{
			player.addItem(ItemProcessType.REWARD, coupons[0], coupons[1], player, false);
			if (dbg())
			{
				dbg("LEVEL", "class change reward: " + coupons[1] + " x item " + coupons[0] + " (Shadow Item Exchange Coupon)");
			}
		}
		player.rewardSkills();
		player.storeMe();
		player.broadcastUserInfo();
		LOGGER.info("AiBot: " + _bot.getName() + " bought profession " + current + " -> " + player.getPlayerClass() + " at Lv " + level + " for " + fee + " adena.");
		_bot.event("profession", "сменил" + _bot.getPersona().g("", "а") + " профессию на " + player.getPlayerClass() + " за " + fee + " адены");
		_bot.getQuest().onClassChanged();
		return true;
	}

	/** Companion (09.12, owner quiz): the due profession at once and free - no fee, no coupons. @return true if the class changed */
	boolean grantProfession()
	{
		if (!AiCompanion.gifted(_bot))
		{
			return false; // The owner quiz exception is Claude's on service only (ADR-0037: not another companion): never a free profession for another bot.
		}
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead() || player.isSubClassActive())
		{
			return false;
		}
		final PlayerClass current = player.getPlayerClass();
		final int tier = current.level();
		final int level = player.getLevel();
		if (level < AiBrain.professionLevel(tier))
		{
			return false;
		}
		final List<Integer> options = new ArrayList<>();
		for (PlayerClass next : current.getNextClasses())
		{
			options.add(next.getId());
		}
		final int chosen = AiBrain.chooseNextClass(options, _bot.getName());
		if (dbg())
		{
			dbg("LEVEL", "free profession (companion) at Lv " + level + ": options " + options + ", chosen " + chosen);
		}
		if (chosen < 0)
		{
			return false;
		}
		try
		{
			player.setPlayerClass(chosen);
			player.setBaseClass(chosen);
			player.rewardSkills();
			player.giveAvailableSkills(false, true, true);
			AiSpoilRule.apply(player); // ADR-0108 (owner quiz 24.12)
			refreshAutoSkills(player);
			refreshAutoBuffs(player);
			player.storeMe();
			player.broadcastUserInfo();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: free profession failed for " + _bot.getName(), e);
		}
		if (player.getPlayerClass() == current)
		{
			return false;
		}
		LOGGER.info("AiBot: " + _bot.getName() + " got profession " + current + " -> " + player.getPlayerClass() + " at Lv " + level + " for free (companion).");
		_bot.event("profession", "сменил" + _bot.getPersona().g("", "а") + " профессию на " + player.getPlayerClass() + " - сразу и бесплатно");
		_bot.getQuest().onClassChanged();
		return true;
	}

	void onLevelUp()
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || player.isDead())
		{
			return;
		}
		try
		{
			final PlayerClass current = player.getPlayerClass();
			final int tier = current.level();
			final int level = player.getLevel();
			final int fee = AiBrain.professionFee(tier);
			final boolean due = (fee >= 0) && AiBrain.classManagerOpen() && (level >= AiBrain.professionLevel(tier)) && !player.isSubClassActive();
			final Set<Integer> skillsBefore = new HashSet<>();
			if (dbg())
			{
				for (Skill s : player.getAllSkills())
				{
					skillsBefore.add(s.getId());
				}
				dbg("LEVEL", "level check: Lv " + level + " " + current + " (tier " + tier + "), next profession " + (fee < 0 ? "none by NPC" : "at Lv " + AiBrain.professionLevel(tier) + " for " + fee + " adena") + ", due " + due + ", adena " + player.getAdena());
			}
			if (AiCompanion.gifted(_bot) && !player.isSubClassActive() && !current.getNextClasses().isEmpty() && (level >= AiBrain.professionLevel(tier)))
			{
				grantProfession(); // Companion (09.12, owner quiz): on service every due profession at once and free, never bought.
			}
			else if (due && _bot.getQuest().prefersQuest())
			{
				if (dbg())
				{
					dbg("LEVEL", "profession due, earned by the class quests instead of buying (AiQuest)");
				}
			}
			else if (due && (player.getAdena() < fee))
			{
				LOGGER.info("AiBot: " + _bot.getName() + " wants the next profession but has " + player.getAdena() + "/" + fee + " adena.");
			}
			else if (due)
			{
				buyProfession(player, current, level, fee);
			}
			final int learned = player.giveAvailableSkills(false, true, true); // Server rule: no spellbooks (AutoLearnSkillsWithoutItems).
			AiSpoilRule.apply(player); // ADR-0108 (owner quiz 24.12)
			if (learned > 0)
			{
				LOGGER.info("AiBot: " + _bot.getName() + " learned " + learned + " new skill(s) at Lv " + level + ".");
			}
			refreshAutoSkills(player);
			refreshAutoBuffs(player);
			if (dbg())
			{
				final List<String> fresh = new ArrayList<>();
				for (Skill s : player.getAllSkills())
				{
					if (!skillsBefore.contains(s.getId()))
					{
						fresh.add(s.getName() + "(" + s.getId() + ") Lv" + s.getLevel());
					}
				}
				dbg("LEVEL", "learned " + learned + " skill(s): " + fresh + "; auto skills " + AiBot.skillNames(player, player.getAutoUseSettings().getAutoSkills()) + ", auto buffs " + AiBot.skillNames(player, player.getAutoUseSettings().getAutoBuffs()));
			}
			_bot.equipBestNow();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiBot: level-up handling failed for " + _bot.getName(), e);
		}
	}
}
