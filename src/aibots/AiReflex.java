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
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * What a player does "by hand" between the decisions:
 * <ul>
 * <li>spoil like a spoiler ({@link #spoilReflex}, every {@value #REFLEX_MS} ms while the autoplay hunts): Spoil is the first
 * action on a new target, repeated (its reuse is 10 s) while the monster has more than {@value #SPOIL_MIN_HP}% HP; Sweeper after
 * the kill ({@link #onKill});</li>
 * <li>newbie buffs from the Newbie Guide of the starting village (level 8-25) before going out ({@link #newbieBuffs});</li>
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
		return (skill.getAbnormalTime() > 0) && (skill.getId() != 1320) && (skill.getId() != 1321) && (skill.getId() != 1322) && (skill.getId() != SNIPE) && (skill.getId() != AiLimits.GUTS) && (skill.getId() != AiLimits.ZEALOT);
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
			if (_bot.getMove().go(guide.getX(), guide.getY(), guide.getZ(), NPC_INTERACT - 50, "идёт к помощнику новичков за бафом") == AiMove.Result.BLOCKED)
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
	 * Spoil like a spoiler (rule C1: everybody has Spoil), every {@value #REFLEX_MS} ms while the autoplay hunts: Spoil is the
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
				return;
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
			if ((AiBot.victimOf(mob) != null) && (AiBot.victimOf(mob) != player) && AiBot.victimOf(mob).isPlayable())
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
	
	/** A monster this bot killed: sweep it if the bot spoiled it (the spoil goes to the bag, like a player's Sweeper). */
	void onKill(Attackable mob)
	{
		final Player player = _bot.getPlayer();
		if (dbg() && (player != null))
		{
			dbg("KILL", "killed " + mob.getName() + "#" + mob.getObjectId() + " Lv" + mob.getLevel() + " at " + AiBot.pos(mob) + (mob.isSpoiled() ? ", spoiled by " + (mob.getSpoilerObjectId() == player.getObjectId() ? "me" : "someone else") : ", not spoiled" + (mob.getObjectId() == _spoilTarget ? " (" + _spoilTries + " Spoil cast(s), " + _spoilOrders + " order(s))" : " (no Spoil cast)")) + ", my HP " + (int) player.getCurrentHp() + "/" + player.getMaxHp() + ", adena " + player.getAdena() + ", spoiled kills " + (_spoiledKills + (mob.isSpoiled() && (mob.getSpoilerObjectId() == player.getObjectId()) ? 1 : 0)) + "/" + (_allKills + 1));
		}
		_kills++;
		_allKills++;
		_bot.getMemory().recordKill(mob.getName()); // R4-fix P4: the kill journal by names.
		if (mob.isSpoiled() && (player != null) && (mob.getSpoilerObjectId() == player.getObjectId()))
		{
			_spoiledKills++;
		}
		_bot.event("kill", "убил мобов: " + _kills + " (последний " + mob.getName() + ", ур. " + mob.getLevel() + ")");
		if ((player == null) || player.isDead() || !mob.isSpoiled() || (mob.getSpoilerObjectId() != player.getObjectId()))
		{
			return;
		}
		final Skill sweeper = player.getKnownSkill(SWEEPER);
		if (sweeper == null)
		{
			if (dbg())
			{
				dbg("KILL", "spoiled but has NO Sweeper skill");
			}
			return;
		}
		ThreadPool.schedule(() ->
		{
			if (!player.isDead() && mob.isDead() && mob.isSpoiled())
			{
				if (dbg())
				{
					dbg("KILL", "Sweeper on " + mob.getName() + "#" + mob.getObjectId());
				}
				player.setTarget(mob);
				player.useMagic(sweeper, false, false);
			}
		}, 700);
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
		if ((fee < 0) || (player.getLevel() < AiBrain.professionLevel(tier)) || (player.getAdena() < fee) || _bot.getQuest().prefersQuest())
		{
			return;
		}
		try
		{
			if (buyProfession(player, current, player.getLevel(), fee))
			{
				player.giveAvailableSkills(false, true, true);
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
			final boolean due = (fee >= 0) && (level >= AiBrain.professionLevel(tier)) && !player.isSubClassActive();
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
