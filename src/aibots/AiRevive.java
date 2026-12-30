/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11 (user 19.11): a dead bot waits for a resurrection, the allies resurrect it (skill or scroll), resurrection scrolls and
 * the consumables before a siege / a raid / the festival (clanmates chip in for the poor one; Core 05.12 - bought, nothing is free).
 * Body file (CLAUDE.md 2.3): core calls allowed - skills, items, resurrection.
 */
package org.l2jmobius.gameserver.aibots;

import static org.l2jmobius.gameserver.aibots.AiTactics.moveTo;
import static org.l2jmobius.gameserver.aibots.AiTactics.role;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * Resurrection and preparation (ARCHITECTURE 18zf): {@link #awaitRes} / {@link #stillWaiting} for AiBot's death, {@link #resTick} for
 * AiCombat.support, {@link #prep} for AiSiege / AiRaid. Core 27.11f (ARCHITECTURE 18zq): the mana potions before a real siege
 * ({@link #siegeMana}) and the one-time gift of {@value AiBrain#MANA_GIFT} to every bot ({@link #manaGiftInit}, {@code data\aibots\mana_gift.json}).
 */
final class AiRevive
{
	private static final Logger LOGGER = Logger.getLogger(AiRevive.class.getName());
	/** Owner quiz 25.12 (ADR-0117): two minutes; was three (Core 19.11). */
	static final long RES_WAIT_MS = 2 * 60_000L;
	/** ADR-0117 (owner 25.12): "everyone always has resurrection scrolls; fewer than 20 - topped up to 20 on a town trip" (AiBrain.planTrip). */
	static final int RES_CARRY = 20;
	/** ADR-0117: a dead member of a party waits while a live member is this near. */
	static final int MATE_NEAR = 2500;
	/** ADR-0117: how many scrolls a dead bot hands to a survivor at once ({@link #handOver}). */
	static final int HAND_OVER = 5;
	static final int RES_SCROLL = 737;
	static final int BLESSED_RES_SCROLL = 3936;
	/** Dead bots that wait for a resurrection: name -> since. */
	private static final Map<String, Long> WAITING = new ConcurrentHashMap<>();

	private AiRevive()
	{
	}

	// ---------------------------------------------------------------- resurrection

	/** Can someone near resurrect this dead bot: a party / clan member alive within 1500 with Resurrection or a scroll. */
	private static boolean reviverNear(Player dead)
	{
		for (Player p : World.getVisibleObjectsInRange(dead, Player.class, 1500))
		{
			if (p.isDead() || !((dead.isInParty() && (p.getParty() == dead.getParty())) || ((dead.getClanId() > 0) && (p.getClanId() == dead.getClanId()))))
			{
				continue;
			}
			if ((p.getInventory().getItemByItemId(RES_SCROLL) != null) || (p.getInventory().getItemByItemId(BLESSED_RES_SCROLL) != null))
			{
				return true;
			}
			for (Skill s : p.getAllSkills())
			{
				if (s.isActive() && s.hasEffectType(EffectType.RESURRECTION))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * User 19.11: "a healer focused and killed lies and waits for the allies' resurrection" - a dead bot with a reviver near waits.
	 * @return {@code true} if it waits (AiBot does not send it to town now)
	 */
	static boolean awaitRes(AiBot bot, Player dead)
	{
		if ((dead == null) || dead.isInsideZone(ZoneId.PEACE) || dead.isInOlympiadMode())
		{
			return false;
		}
		if (AiRaid.busy(bot) || AiSiege.busy(bot) || waits(reviverNear(dead), dead.isInParty(), mateNear(dead, true), mateNear(dead, false), resScroll(dead) != null))
		{
			WAITING.put(bot.getName(), System.currentTimeMillis());
			return true;
		}
		return false;
	}

	/**
	 * Pure, ADR-0117 (owner 25.12: "the dead of a party do not go to town at once, they wait for a resurrection - a scroll or a skill";
	 * "the dead with scrolls can hand them to the survivors"): a dead bot waits with a reviver near; in a party - while a live member
	 * of it is near (somebody of the dead may hand it a scroll); with scrolls of its own - while a live party or clan ally is near.
	 */
	static boolean waits(boolean reviverNear, boolean inParty, boolean partyMateNear, boolean allyNear, boolean ownScrolls)
	{
		return reviverNear || (inParty && partyMateNear) || (ownScrolls && allyNear);
	}

	/** A live member of the dead one's party within {@value #MATE_NEAR} ({@code party}), or a live party / clan ally within 1500. */
	private static boolean mateNear(Player dead, boolean party)
	{
		for (Player p : World.getVisibleObjectsInRange(dead, Player.class, party ? MATE_NEAR : 1500))
		{
			if (!p.isDead() && ((dead.isInParty() && (p.getParty() == dead.getParty())) || (!party && (dead.getClanId() > 0) && (p.getClanId() == dead.getClanId()))))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * ADR-0117 (owner 25.12, 2.4): no live party / clan member near can resurrect, and this dead bot has scrolls - it hands up to
	 * {@value #HAND_OVER} of them to a live bot of its party or clan that came to it (a real trade, AiSocial.giveFromDead; the
	 * survivor walks to such a body in {@link #resTick}). Bots of the laboratories take no part. Called while the bot waits (AiBot.resWait).
	 */
	static void handOver(AiBot bot, Player dead)
	{
		if ((dead == null) || !dead.isDead() || AiCraftLab.isLab(dead.getName()) || AiQuestLab.is(dead.getName()) || reviverNear(dead))
		{
			return;
		}
		final Item scroll = resScroll(dead);
		if (scroll == null)
		{
			return;
		}
		for (Player p : World.getVisibleObjectsInRange(dead, Player.class, AiSocial.TRADE_RANGE))
		{
			if (p.isDead() || !AiBotManager.getInstance().isBot(p) || AiCraftLab.isLab(p.getName()) || AiQuestLab.is(p.getName()) || !((dead.isInParty() && (p.getParty() == dead.getParty())) || ((dead.getClanId() > 0) && (p.getClanId() == dead.getClanId()))))
			{
				continue;
			}
			final int got = AiSocial.giveFromDead(dead, p, scroll.getId(), (int) Math.min(HAND_OVER, scroll.getCount()));
			if (got > 0)
			{
				bot.event("res", "лёжа передал " + got + " свитков воскрешения " + p.getName());
				AiDebugLog.log(bot.getName(), "DEATH", "handed " + got + " resurrection scroll(s) to " + p.getName() + " - nobody alive near could resurrect");
				return;
			}
		}
	}

	/** Still waiting: dead, waited less than {@value #RES_WAIT_MS} ms, a reviver still near (or a raid / siege). */
	static boolean stillWaiting(AiBot bot, Player dead)
	{
		final Long since = WAITING.get(bot.getName());
		if ((since == null) || (dead == null) || !dead.isDead())
		{
			WAITING.remove(bot.getName());
			return false;
		}
		if (((System.currentTimeMillis() - since) > RES_WAIT_MS) || !(AiRaid.busy(bot) || AiSiege.busy(bot) || waits(reviverNear(dead), dead.isInParty(), mateNear(dead, true), mateNear(dead, false), resScroll(dead) != null)))
		{
			WAITING.remove(bot.getName());
			return false;
		}
		return true;
	}

	static boolean waiting(String name)
	{
		return WAITING.containsKey(name);
	}

	// ---------------------------------------------------------------- Core 06.12: one reviver per body

	/** Core 06.12 (user quiz 06.12 "a booking on the body"): who resurrects a body now - its object id -> the reviver and until when. */
	private record Booking(String by, long until)
	{
	}

	private static final Map<Integer, Booking> BOOKED = new ConcurrentHashMap<>();
	/** When a body was first seen waiting - the better revivers near have {@value #PRIORITY_MS} ms to take it before anyone may. */
	private static final Map<Integer, Long> SEEN = new ConcurrentHashMap<>();
	/** A booking lasts the cast and this much more; walking to a body with a scroll - {@value #WALK_BOOK_MS} ms, renewed while it walks. */
	static final long BOOK_EXTRA_MS = 3_000;
	static final long WALK_BOOK_MS = 8_000;
	static final long SCROLL_BOOK_MS = 6_000;
	static final long PRIORITY_MS = 4_000;
	/** A body seen longer ago than this is a new death. */
	static final long SEEN_STALE_MS = 5 * 60_000L;
	/** Mass Resurrection when it raises this many free clan bodies or more. */
	static final int MASS_RES_MIN = 2;

	/** A reviver's place in the queue, smaller first: a skill before a scroll, then a healer before the others, then the nearer. */
	static long rank(boolean skill, boolean healer, double distance)
	{
		return (((skill ? 0L : 2L) + (healer ? 0L : 1L)) * 100_000L) + Math.max(0, Math.min(99_999L, Math.round(distance)));
	}

	/** The body is booked by somebody else and the booking still holds (an old one is dropped). */
	static boolean bookedByOther(int bodyId, String me, long now)
	{
		final Booking b = BOOKED.get(bodyId);
		if (b == null)
		{
			return false;
		}
		if (b.until() < now)
		{
			BOOKED.remove(bodyId, b); // The cast broke or the reviver went away - free for the next one.
			return false;
		}
		return !b.by().equals(me);
	}

	static void book(int bodyId, String by, long until)
	{
		BOOKED.put(bodyId, new Booking(by, until));
	}

	/** A reviver that stopped (a fight, its death): its bookings are free at once, not after the cast time. */
	static void release(String by)
	{
		BOOKED.values().removeIf(b -> b.by().equals(by));
	}

	/** The first time a waiting body was seen (a new death after {@value #SEEN_STALE_MS} ms). */
	static long seen(int bodyId, long now)
	{
		final Long at = SEEN.get(bodyId);
		if ((at == null) || ((now - at) > SEEN_STALE_MS))
		{
			if (SEEN.size() > 1_000)
			{
				SEEN.values().removeIf(t -> (now - t) > SEEN_STALE_MS);
			}
			SEEN.put(bodyId, now);
			return now;
		}
		return at;
	}

	/** A ready resurrection skill of this target type (PC_BODY - one body, CORPSE_CLAN - Mass Resurrection), or null. */
	private static Skill resSkill(Player p, TargetType type)
	{
		for (Skill s : p.getAllSkills())
		{
			if (s.isActive() && !p.isSkillDisabled(s) && s.hasEffectType(EffectType.RESURRECTION) && (s.getTargetType() == type) && ((s.getMpConsume() + s.getMpInitialConsume()) <= p.getCurrentMp()))
			{
				return s;
			}
		}
		return null;
	}

	private static Item resScroll(Player p)
	{
		final Item blessed = p.getInventory().getItemByItemId(BLESSED_RES_SCROLL);
		return blessed != null ? blessed : p.getInventory().getItemByItemId(RES_SCROLL);
	}

	/** Somebody (a live player or a bot) is casting a resurrection that takes this body - a skill or a scroll on it, or a Mass Resurrection over it. */
	private static boolean beingRaised(Player dead, Player me)
	{
		for (Player p : World.getVisibleObjectsInRange(dead, Player.class, 1_500))
		{
			if ((p == me) || p.isDead() || !p.isCastingNow())
			{
				continue;
			}
			final Skill s = p.getLastSkillCast();
			if ((s == null) || !s.hasEffectType(EffectType.RESURRECTION))
			{
				continue;
			}
			if ((p.getTarget() == dead) || ((s.getTargetType() == TargetType.CORPSE_CLAN) && (p.getClanId() > 0) && (p.getClanId() == dead.getClanId()) && (p.calculateDistance2D(dead) <= s.getAffectRange())))
			{
				return true;
			}
		}
		return false;
	}

	/** A bot ally near the body that would do it better (rank) and is free to: alive, not casting, not under attack (or a healer). */
	private static boolean betterNear(Player dead, Player me, long myRank)
	{
		for (Player p : World.getVisibleObjectsInRange(dead, Player.class, 900))
		{
			if ((p == me) || p.isDead() || p.isCastingNow() || !((dead.isInParty() && (p.getParty() == dead.getParty())) || ((dead.getClanId() > 0) && (p.getClanId() == dead.getClanId()))))
			{
				continue;
			}
			final AiBot other = AiBotManager.getInstance().getBot(p.getName());
			if ((other == null) || (other.isUnderAttack() && (role(p) != AiTactics.Role.HEALER)))
			{
				continue; // A live player is not waited for (only its cast counts); a bot in a fight cannot.
			}
			final boolean skill = resSkill(p, TargetType.PC_BODY) != null;
			if ((skill || (resScroll(p) != null)) && (rank(skill, role(p) == AiTactics.Role.HEALER, p.calculateDistance2D(dead)) < myRank))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0126: how far from a body the monsters that would be on it are looked for; "RES WAITS" is written once per body this often. */
	static final int BODY_RANGE = 1500;
	private static final long BODY_LOG_MS = 30_000;
	private static final Map<Integer, Long> BODY_LOGGED = new ConcurrentHashMap<>();

	/**
	 * Pure (user 25.12: "let them not raise under the blows of monsters"): the monster would be on the raised one - it fights the body already,
	 * or it is aggressive, fights nobody and the body lies in its aggro range.
	 * @param onBody its victim is the dead one
	 * @param busy its victim is somebody else, alive
	 */
	static boolean onRaised(boolean onBody, boolean busy, boolean aggressive, int aggroRange, double distance)
	{
		return onBody || (!busy && aggressive && (aggroRange > 0) && (distance <= (aggroRange + AiFrail.AGGRO_MARGIN)));
	}

	/**
	 * ADR-0126 (run of 25.12: 8 of 14 bots raised in a party with a monster on them died again within 5 minutes): a dead bot is not raised while
	 * a monster would be on it at once; it waits its {@value #RES_WAIT_MS} ms. Not in a raid, a siege and the festival (the monsters there
	 * never end), not for a live player (it chooses itself when to get up).
	 */
	private static boolean underMonsters(AiBot bot, Player dead, long now)
	{
		if (!AiBotManager.getInstance().isBot(dead) || AiRaid.busy(bot) || AiSiege.busy(bot) || AiFestival.busy(bot))
		{
			return false;
		}
		for (Monster m : World.getVisibleObjectsInRange(dead, Monster.class, BODY_RANGE))
		{
			if (m.isAlikeDead())
			{
				continue;
			}
			final Creature victim = AiBot.victimOf(m);
			if (onRaised(victim == dead, (victim != null) && (victim != dead) && !victim.isDead(), m.isAggressive(), m.getAggroRange(), dead.calculateDistance2D(m)))
			{
				final Long told = BODY_LOGGED.get(dead.getObjectId());
				if ((told == null) || ((now - told) > BODY_LOG_MS))
				{
					BODY_LOGGED.values().removeIf(t -> (now - t) > BODY_LOG_MS);
					BODY_LOGGED.put(dead.getObjectId(), now);
					AiDebugLog.log(bot.getName(), "DEATH", "RES WAITS: " + dead.getName() + " is not raised under " + m.getName() + " Lv" + m.getLevel() + ", " + (int) dead.calculateDistance2D(m) + " from the body");
				}
				return true;
			}
		}
		return false;
	}

	/**
	 * Resurrect a dead party / clan member near (AiCombat.support, every second): no enemy on the bot within 600, the skill or a scroll
	 * (Blessed first). The healer of a fight resurrects first, the others only out of a fight. Core 06.12 (user quiz 06.12): one reviver
	 * per body - a body booked by another, or being raised by anybody (a live player too), is left alone; for the first
	 * {@value #PRIORITY_MS} ms a bot leaves it to a better free ally (a skill before a scroll, a healer first, the nearer first); several
	 * bodies - each takes its own; Mass Resurrection over {@value #MASS_RES_MIN}+ free clan bodies books them all; a broken cast frees
	 * the body after its time (or at once when the reviver stops).
	 * @return {@code true} if it started one
	 */
	static boolean resTick(AiBot bot, Player me, boolean fighting)
	{
		if ((me == null) || me.isDead() || me.isCastingNow())
		{
			return false;
		}
		// ADR-0117 (owner 25.12): every fighter of the party is down - a vulnerable support raises one with the monster still on it.
		// ADR-0144 (owner 27.12: "somebody fell - raise him at once; the mages and whoever is free, not the melee"): so does the lab's squad.
		final boolean desperate = (AiFrail.is(me) && AiFrail.fightersDown(me)) || AiDungeonLab.raidReviver(me);
		if (fighting && !desperate && (role(me) != AiTactics.Role.HEALER))
		{
			release(me.getName());
			return false;
		}
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 600))
		{
			if (!desperate && AiBot.onMe(m, me))
			{
				release(me.getName());
				return false;
			}
		}
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if ((p != me) && AiBot.onMe(p, me))
			{
				release(me.getName());
				return false;
			}
		}
		final long now = System.currentTimeMillis();
		final List<Player> bodies = new ArrayList<>();
		for (Player dead : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if (!dead.isDead() || dead.isReviveRequested() || !((me.isInParty() && (dead.getParty() == me.getParty())) || ((me.getClanId() > 0) && (dead.getClanId() == me.getClanId()))))
			{
				continue;
			}
			if (AiBotManager.getInstance().isBot(dead) && !waiting(dead.getName()) && !AiDungeonLab.is(dead.getName()))
			{
				continue; // It went to town already. ADR-0144: a lab's bot never goes - it lies until the reset (it was skipped here: nobody raised it).
			}
			seen(dead.getObjectId(), now);
			if (!bookedByOther(dead.getObjectId(), me.getName(), now) && !beingRaised(dead, me) && (desperate || !underMonsters(bot, dead, now)))
			{
				bodies.add(dead);
			}
		}
		if (bodies.isEmpty())
		{
			return false;
		}
		bodies.sort((a, b) -> Double.compare(me.calculateDistance2D(a), me.calculateDistance2D(b)));
		if (desperate)
		{
			bodies.sort((a, b) -> Boolean.compare(AiFrail.is(a), AiFrail.is(b))); // A fighter first (the sort is stable: the nearer one).
		}
		final Skill mass = resSkill(me, TargetType.CORPSE_CLAN);
		if (mass != null)
		{
			final List<Player> raised = new ArrayList<>();
			for (Player dead : bodies)
			{
				if ((me.getClanId() > 0) && (dead.getClanId() == me.getClanId()) && (me.calculateDistance2D(dead) <= mass.getAffectRange()))
				{
					raised.add(dead);
				}
			}
			if (raised.size() >= MASS_RES_MIN)
			{
				for (Player dead : raised)
				{
					book(dead.getObjectId(), me.getName(), now + mass.getHitTime() + BOOK_EXTRA_MS);
				}
				me.setTarget(raised.get(0));
				me.useMagic(mass, true, false);
				bot.event("res", "воскрешает " + raised.size() + " сразу (" + mass.getName() + ")");
				return true;
			}
		}
		final Skill single = resSkill(me, TargetType.PC_BODY);
		final Item scroll = single == null ? resScroll(me) : null;
		if ((single == null) && (scroll == null))
		{
			// ADR-0117 (owner 25.12, 2.4): nothing to resurrect with - it comes to a body that has scrolls and gets them (handOver).
			for (Player dead : bodies)
			{
				if (AiBotManager.getInstance().isBot(dead) && (resScroll(dead) != null) && (AiQuestLab.is(dead.getName()) == AiQuestLab.is(me.getName())) && (AiCraftLab.isLab(dead.getName()) == AiCraftLab.isLab(me.getName())))
				{
					return (me.calculateDistance2D(dead) > (AiSocial.TRADE_RANGE / 2)) && moveTo(me, new Location(dead.getX(), dead.getY(), dead.getZ()));
				}
			}
			return false;
		}
		final boolean healer = role(me) == AiTactics.Role.HEALER;
		for (Player dead : bodies)
		{
			final int id = dead.getObjectId();
			final double dist = me.calculateDistance2D(dead);
			if (((now - seen(id, now)) < PRIORITY_MS) && betterNear(dead, me, rank(single != null, healer, dist)))
			{
				continue; // A better reviver is free near this body - another one, if any, is ours.
			}
			if (single != null)
			{
				book(id, me.getName(), now + single.getHitTime() + BOOK_EXTRA_MS);
				me.setTarget(dead);
				me.useMagic(single, true, false);
				bot.event("res", "воскрешает " + dead.getName() + " (" + single.getName() + ")");
				return true;
			}
			if (dist <= 400)
			{
				final IItemHandler h = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
				if ((h != null) && AiAct.canUseItems(me))
				{
					book(id, me.getName(), now + SCROLL_BOOK_MS);
					me.setTarget(dead);
					h.onItemUse(me, scroll, false);
					bot.event("res", "воскрешает " + dead.getName() + " свитком");
					return true;
				}
				continue;
			}
			book(id, me.getName(), now + WALK_BOOK_MS);
			return moveTo(me, new Location(dead.getX(), dead.getY(), dead.getZ()));
		}
		return false;
	}

	// ---------------------------------------------------------------- before a siege / a raid

	/** Resurrection scrolls carried before a siege / raid (user 19.11: "at least 20-30 each"); everyday carry is AiBrain's 5. */
	static final int RES_BEFORE = 25;
	static final int RES_MIN = 20;
	private static final Map<String, AiErrand> PREP = new ConcurrentHashMap<>();
	private static final Map<String, Long> PREP_DONE = new ConcurrentHashMap<>();
	private static final long PREP_AGAIN_MS = 30 * 60_000L;

	private static int resScrolls(Player me)
	{
		return me.getInventory().getInventoryItemCount(RES_SCROLL, -1) + me.getInventory().getInventoryItemCount(BLESSED_RES_SCROLL, -1);
	}

	/** Core 05.12: the consumables still to buy before the event (item id, count) - planned once when the preparation starts. */
	private static final Map<String, Deque<int[]>> PREP_BUY = new ConcurrentHashMap<>();

	/**
	 * User 19.11: before a siege or a raid every bot has {@value #RES_MIN}-{@value #RES_BEFORE} resurrection scrolls - bought on an
	 * errand; a bot without the money gets scrolls (or the adena for them) from a clanmate who has plenty. Core 05.12 (user quiz 05.12,
	 * round 2: "before all this it stocks up - before it says it is ready at a raid gathering it quickly buys what it needs"): then the
	 * consumables below {@value AiSupply#PREP_TOP_UP_PCT} % of their stock (AiSupply.plan, paid; was Core 15.11 - the shots free up to
	 * 10 000), one errand an item (the nearest seller: the GM shop or a merchant).
	 * @return {@code true} while busy
	 */
	static boolean prep(AiBot bot, Player me, String why)
	{
		return prep(bot, me, why, true);
	}

	/** Core 05.12: before the festival - the consumables only (no resurrection scrolls). @return {@code true} while busy */
	static boolean prepSupplies(AiBot bot, Player me, String why)
	{
		return prep(bot, me, why, false);
	}

	private static boolean prep(AiBot bot, Player me, String why, boolean scrolls)
	{
		final String k = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final Long done = PREP_DONE.get(k);
		if ((done != null) && ((now - done) < PREP_AGAIN_MS) && !PREP.containsKey(k) && !PREP_BUY.containsKey(k))
		{
			return false;
		}
		AiErrand e = PREP.get(k);
		if ((e == null) && !PREP_BUY.containsKey(k))
		{
			if (scrolls)
			{
				int have = resScrolls(me);
				if (have < RES_MIN)
				{
					chipIn(bot, me, RES_BEFORE - have);
					have = resScrolls(me);
				}
				if (have < RES_MIN)
				{
					e = new AiErrand(bot, AiErrand.Kind.BUY, RES_SCROLL, RES_BEFORE - have, "");
					PREP.put(k, e);
					bot.event("prep", "перед " + why + " покупает свитки воскрешения: есть " + have + ", нужно " + RES_BEFORE);
				}
			}
			PREP_BUY.put(k, supplyList(bot, me, why));
		}
		while (true)
		{
			if (e == null)
			{
				e = nextBuy(bot, k);
				if (e == null)
				{
					break;
				}
			}
			if (e.tick() == AiErrand.Status.RUNNING)
			{
				return true;
			}
			PREP.remove(k);
			e = null;
		}
		PREP_BUY.remove(k);
		PREP_DONE.put(k, now);
		return false;
	}

	/**
	 * ADR-0089 (owner quiz 20.12: "quick shopping and to the rally"): the time for the purchases is over - the errand and the rest of
	 * the list are dropped, the preparation counts as done (the bot goes with what it has).
	 */
	static void prepStop(AiBot bot)
	{
		final String k = bot.getName().toLowerCase();
		final boolean running = (PREP.remove(k) != null) | (PREP_BUY.remove(k) != null);
		if (running)
		{
			PREP_DONE.put(k, System.currentTimeMillis());
			bot.event("prep", "время на закупку вышло - иду на сбор с тем, что есть");
		}
	}

	/** The consumables below {@value AiSupply#PREP_TOP_UP_PCT} % of their stock the bag can pay (AiSupply.plan with prep). */
	private static Deque<int[]> supplyList(AiBot bot, Player me, String why)
	{
		final AiBrain.Snapshot s = AiSocial.snapshot(me, 0, Set.of());
		final AiSupply.Plan plan = AiSupply.plan(s, bot.getSupply().rates(), Math.max(0, me.getAdena() - AiBuffs.owedBy(me.getName()) - s.travelReserve()), 0, true);
		final Deque<int[]> out = new ArrayDeque<>();
		plan.buy().forEach((id, n) -> out.add(new int[]
		{
			id,
			n
		}));
		if (!out.isEmpty())
		{
			bot.event("prep", "перед " + why + " докупает расходники: " + plan.why());
		}
		return out;
	}

	/** The next purchase of the list as an errand (registered in PREP), or null when the list is done. */
	private static AiErrand nextBuy(AiBot bot, String k)
	{
		final Deque<int[]> list = PREP_BUY.get(k);
		final int[] next = list == null ? null : list.poll();
		if (next == null)
		{
			return null;
		}
		final AiErrand e = new AiErrand(bot, AiErrand.Kind.BUY, next[0], next[1], "");
		PREP.put(k, e);
		return e;
	}

	/** A clanmate bot with plenty of scrolls gives some; else a rich one gives the adena for them. */
	private static void chipIn(AiBot bot, Player me, int need)
	{
		if ((me.getClan() == null) || (need <= 0))
		{
			return;
		}
		final int price = Math.max(2400, org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(RES_SCROLL).getReferencePrice());
		if (me.getAdena() >= ((long) price * need * 2))
		{
			return; // It buys them itself.
		}
		for (AiBot b : AiClan.bots(me.getClan()))
		{
			final Player p = b.getPlayer();
			if ((p == null) || (p == me) || p.isDead())
			{
				continue;
			}
			final int spare = resScrolls(p) - RES_BEFORE;
			if (spare >= 5)
			{
				final int n = AiSocial.giveItem(p, me, p.getInventory().getItemByItemId(RES_SCROLL) != null ? RES_SCROLL : BLESSED_RES_SCROLL, Math.min(spare, need));
				if (n > 0)
				{
					bot.event("prep", p.getName() + " из клана дал" + b.getPersona().g("", "а") + " свитки воскрешения: " + n);
					return;
				}
			}
		}
		for (AiBot b : AiClan.bots(me.getClan()))
		{
			final Player p = b.getPlayer();
			final long sum = (long) price * need * 2;
			if ((p != null) && (p != me) && !p.isDead() && (p.getAdena() > (sum * 10)) && (AiSocial.giveItem(p, me, 57, (int) Math.min(Integer.MAX_VALUE, sum)) > 0))
			{
				bot.event("prep", p.getName() + " из клана скинул" + b.getPersona().g("", "а") + " адены на свитки воскрешения: " + sum);
				return;
			}
		}
	}

	// ---------------------------------------------------------------- Core 27.11f: the mana potions

	/** Adena the bag keeps after the mana potions before a siege (the road back). */
	static final int MANA_KEEP_ADENA = 20_000;
	private static final Map<String, AiErrand> MANA_PREP = new ConcurrentHashMap<>();
	private static final Map<String, Long> MANA_DONE = new ConcurrentHashMap<>();

	/**
	 * Core 27.11f (user quiz 27.11, round 7: "before a siege, not a test one, buy more - mages up to 500, warriors up to 200; if the money
	 * is short, do not spend the bank's reserve - as many as it pays"): a bot on the duty of a real siege tops its mana potions up to
	 * {@link AiBrain#manaSiegeStock} in the GM shop ({@value AiBrain#MANA_PRICE} each), paid from the bag (the warehouse is not touched;
	 * {@value #MANA_KEEP_ADENA} stay for the road); once per siege.
	 * @return {@code true} while it goes for them
	 */
	static boolean siegeMana(AiBot bot, Player me)
	{
		final String k = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final Long done = MANA_DONE.get(k);
		if ((done != null) && ((now - done) < PREP_AGAIN_MS) && !MANA_PREP.containsKey(k))
		{
			return false;
		}
		AiErrand e = MANA_PREP.get(k);
		if (e == null)
		{
			final int target = AiBrain.manaSiegeStock(AiSocial.profile(me));
			final long have = me.getInventory().getInventoryItemCount(AiBrain.MANA_POTION, -1);
			if (have >= target)
			{
				MANA_DONE.put(k, now);
				return false;
			}
			final long cash = Math.max(0, (long) me.getAdena() - AiBuffs.owedBy(me.getName()) - MANA_KEEP_ADENA);
			final int n = (int) Math.min(target - have, cash / AiBrain.MANA_PRICE);
			MANA_DONE.put(k, now);
			if (n <= 0)
			{
				bot.event("prep", "перед осадой банок маны " + have + " из " + target + " - на большее в сумке нет адены (резерв в банке не трогаю)");
				return false;
			}
			e = new AiErrand(bot, AiErrand.Kind.BUY, AiBrain.MANA_POTION, n, "");
			MANA_PREP.put(k, e);
			bot.event("prep", "перед осадой покупает банки маны: есть " + have + ", +" + n + " (до " + target + ", по " + AiBrain.MANA_PRICE + ")" + ((have + n) < target ? " - на остальное адены в сумке нет" : ""));
		}
		if (e.tick() == AiErrand.Status.RUNNING)
		{
			return true;
		}
		MANA_PREP.remove(k);
		MANA_DONE.put(k, now);
		if (e.result() != null)
		{
			bot.event("prep", "банки маны перед осадой: " + e.result());
		}
		return false;
	}

	private static final Path GIFT_FILE = Path.of("data", "aibots", "mana_gift.json");
	private static final Pattern GIFT_LIST = Pattern.compile("\"(pending|given)\"\\s*:\\s*\\[([^\\]]*)\\]");
	private static final Pattern GIFT_NAME = Pattern.compile("\"([^\"]+)\"");
	/** Bots that are to get the gift (the server's bots at the first start after Core 27.11f) and those that got it. */
	private static final Set<String> GIFT_PENDING = ConcurrentHashMap.newKeySet();
	private static final Set<String> GIFT_GIVEN = ConcurrentHashMap.newKeySet();
	private static volatile boolean _giftLoaded;

	/**
	 * Core 27.11f (user 27.11: "give every bot on the server 500 mana potions, once"): at the first start after the build every bot of
	 * the server goes on the list ({@code data\aibots\mana_gift.json}); each gets {@value AiBrain#MANA_GIFT} when it is in the world - at
	 * once, or at its next login. Bots made later are not on the list. Called by AiBotManager.init after the bots are restored.
	 */
	static synchronized void manaGiftInit(Collection<AiBot> bots)
	{
		if (Files.exists(GIFT_FILE))
		{
			loadGift();
		}
		else
		{
			for (AiBot b : bots)
			{
				if (!AiCompanion.is(b.getName())) // Companion (09.12, owner quiz): she is not on the gift list - her level comes for free, her gear from her master.
				{
					GIFT_PENDING.add(b.getName().toLowerCase());
				}
			}
		}
		_giftLoaded = true;
		int n = 0;
		for (AiBot b : bots)
		{
			if (b.isSpawned() && manaGiftNow(b, b.getPlayer()))
			{
				n++;
			}
		}
		saveGift();
		if (n > 0)
		{
			LOGGER.info("AiRevive: " + n + " bot(s) got " + AiBrain.MANA_GIFT + " mana potions (one-time gift); waiting for it: " + GIFT_PENDING.size() + ".");
		}
	}

	/** Core 27.11f: a bot of the gift list that comes into the world later (a login after a disconnect, a failed restore). */
	static synchronized void manaGiftSpawned(AiBot bot, Player me)
	{
		if (_giftLoaded && manaGiftNow(bot, me))
		{
			saveGift();
		}
	}

	private static boolean manaGiftNow(AiBot bot, Player me)
	{
		final String k = bot.getName().toLowerCase();
		if ((me == null) || !GIFT_PENDING.contains(k) || GIFT_GIVEN.contains(k) || AiCompanion.is(bot.getName()))
		{
			return false; // Companion (09.12, owner quiz): she gets no gift, even from an older list.
		}
		if (!AiBag.roomFor(me, AiBrain.MANA_POTION, AiBrain.MANA_GIFT, 0, "mana potion gift"))
		{
			return false; // Core 01.12c: no bag slot - the gift stays on the list (next login, the end of a town trip).
		}
		me.addItem(org.l2jmobius.gameserver.entity.item.enums.ItemProcessType.REWARD, AiBrain.MANA_POTION, AiBrain.MANA_GIFT, null, false);
		GIFT_PENDING.remove(k);
		GIFT_GIVEN.add(k);
		bot.event("gift", "получил" + bot.getPersona().g("", "а") + " в подарок " + AiBrain.MANA_GIFT + " банок маны");
		return true;
	}

	private static void loadGift()
	{
		try
		{
			final Matcher m = GIFT_LIST.matcher(Files.readString(GIFT_FILE, StandardCharsets.UTF_8));
			while (m.find())
			{
				final Set<String> into = m.group(1).equals("pending") ? GIFT_PENDING : GIFT_GIVEN;
				final Matcher n = GIFT_NAME.matcher(m.group(2));
				while (n.find())
				{
					into.add(n.group(1).toLowerCase());
				}
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiRevive: cannot read " + GIFT_FILE + ": " + e);
		}
	}

	private static void saveGift()
	{
		try
		{
			Files.createDirectories(GIFT_FILE.getParent());
			Files.writeString(GIFT_FILE, "{\"potions\": " + AiBrain.MANA_GIFT + ", \"pending\": " + quoted(GIFT_PENDING) + ", \"given\": " + quoted(GIFT_GIVEN) + "}", StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiRevive: cannot write " + GIFT_FILE + ": " + e);
		}
	}

	private static String quoted(Set<String> names)
	{
		final List<String> list = new ArrayList<>();
		for (String s : new java.util.TreeSet<>(names))
		{
			list.add("\"" + s + "\"");
		}
		return "[" + String.join(", ", list) + "]";
	}
}
