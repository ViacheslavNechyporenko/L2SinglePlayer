/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 03.12 (user quiz 03.12): the life of a red name - which monsters wash the karma, no town, potions and shots brought by its own.
 * Logic only: no core calls besides Player getters and World.getPlayer; the meeting is AiMeet, the walk AiMove.
 * Core 04.12 (user quiz 04.12): no way to a wash zone for {@value #GUARD_AFTER_MS} ms - the town guards (AiHunt.guardTick); the karma is
 * reset by force {@value #KARMA_RESET_MS} ms after the bot got it (AiBot.karmaClock); the holder of a cursed weapon is none of this.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * A red name (ARCHITECTURE 18zx):
 * <ul>
 * <li><b>Washing</b> - the core takes karma off in proportion to the exp of a kill ({@code Formulas.calculateKarmaLost}), and monsters far
 * below the level give little exp: the karma lasted for hours on grey monsters (the run 01.12: a Lv 70 washed on 55-62 ones). The zone
 * is chosen by the working level as the hunt does ({@link #washLevel}: not below the level -{@value #WASH_BELOW}), its monsters never
 * grey ({@link #washZone}: the median at most {@value #GREY_LEVELS} - 1 below the level). Potions or shots running out - a bit weaker
 * monsters (the level -{@value #LOW_SUPPLY_BELOW}) until they are brought.</li>
 * <li><b>No town</b> ({@link #inTown}) - guards kill a red name and the server keeps gatekeepers, merchants and the warehouse from it
 * (user quiz 03.12, setup 10: AltKarmaPlayerCanShop / UseWareHouse = False; UseGK was False already): AiMove does not walk a red name
 * to a town, its roads skip the towns (AiRoutes), the guards are circles to walk round.</li>
 * <li><b>Supplies brought</b> ({@link #askSupplies}) - out of potions or shots, the red name asks its party / clan / friends; one who has
 * them to spare in its bag brings them (AiMeet {@link AiMeet.Bring#SUPPLY}) for the bot price (free GM shop things - free).</li>
 * </ul>
 */
final class AiKarma
{
	/** The wash level is not below the bot's level minus this. */
	static final int WASH_BELOW = 6;
	/** Monsters whose median is this many levels below the bot are grey: never for washing. */
	static final int GREY_LEVELS = 10;
	/** Potions / shots running out: the wash level at most the bot's level minus this. */
	static final int LOW_SUPPLY_BELOW = 4;
	/** A red name keeps this far from a town point (AiData town): no walk there, no road node there. */
	static final int TOWN_RADIUS = 3500;
	/** A red name asks for supplies at most this often. */
	static final long ASK_GAP_MS = 15 * 60_000L;
	/** A friend farther than this (straight) is not asked. */
	static final int ASK_RANGE = 30_000;
	/** A donor gives at most this share of its own stock of an item it uses itself. */
	static final double SPARE_SHARE = 0.5;

	/**
	 * Core 04.12 (user quiz 04.12: "no way to monsters of its level for 5 min - it goes to beat the town guards"): the wash zone has no
	 * road / is farther than {@value #WASH_FAR} / the bot is on an island this long - it walks to the nearest town guard and attacks it.
	 * Every death takes a quarter of the karma off (the core: {@code Player#doDie}, below 200 - all of it).
	 */
	static final long GUARD_AFTER_MS = 5 * 60_000L;
	/** Core 04.12: a wash zone farther than this (straight) counts as "no way" for {@link #GUARD_AFTER_MS}. */
	static final int WASH_FAR = 20_000;
	/** Core 04.12 (user quiz 04.12: "after 30 minutes the karma is reset by force", counted from the bot getting it). */
	static final long KARMA_RESET_MS = 30 * 60_000L;
	/**
	 * ADR-0086 (owner quiz 19.12: "the bots cannot wash the karma off at all - let 2-3 monster kills or deaths do it"): life.ini
	 * KarmaWashRate - the karma a monster kill takes, times the core's own (the core: a monster of the bot's level takes 4-10 of the
	 * 720 of the first PK, about 150 kills; x60 - about 290 a kill at levels 12-30). 1 - as the core.
	 */
	static final int WASH_RATE_DEFAULT = 60;
	/** ADR-0086: life.ini KarmaDeathLossPercent - the share of the karma a death takes, percent (720 -> 180 -> 0: two deaths). */
	static final int DEATH_LOSS_DEFAULT = 75;
	/** The core's own share (Player.doDie: karma - karma / 4, below 200 - zero), percent. */
	static final int CORE_DEATH_LOSS = 25;
	/** A karma this high is a cursed weapon's (the core sets 9 999 999), not the player's own - no rule of the module touches it. */
	static final int CURSED_KARMA_FROM = 1_000_000;

	/** Lower-case red name -> the next ask not before. */
	private static final Map<String, Long> NEXT_ASK = new ConcurrentHashMap<>();

	private AiKarma()
	{
	}

	private static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- pure (harness)

	/**
	 * The level of the monsters a red name washes on: the hunt's working level, not below {@code level - }{@value #WASH_BELOW} and not
	 * above {@code level + 2}; running out of potions / shots - at most {@code level - }{@value #LOW_SUPPLY_BELOW}, not below
	 * {@code level - 7}.
	 */
	static int washLevel(int level, int work, boolean lowSupplies)
	{
		int w = Math.max(level - WASH_BELOW, Math.min(level + 2, work));
		if (lowSupplies)
		{
			w = Math.max(level - 7, Math.min(w, level - LOW_SUPPLY_BELOW));
		}
		return Math.max(1, w);
	}

	/** A zone fits the wash: as AiRoutes.fits for {@code wash}, and its median not grey for {@code level}. */
	static boolean washZone(int lvlMedian, int lvlMin, int level, int wash)
	{
		return (lvlMedian >= (wash - 3)) && (lvlMedian <= (wash + 2)) && (lvlMin <= (wash + 3)) && (lvlMedian > (level - GREY_LEVELS));
	}

	/**
	 * Core 04.12 (pure): a wash zone the red name can get to - one was found, it has a road (walking cost known) and lies within
	 * {@value #WASH_FAR}. Otherwise the "no way" clock runs ({@link #guardsDue}).
	 */
	static boolean washReachable(boolean found, double walkCost, double straight)
	{
		return found && (walkCost < Double.MAX_VALUE) && (straight <= WASH_FAR);
	}

	/** Core 04.12 (pure): no way to wash since {@code noWaySince} (0 - there is one) - the guards now. */
	static boolean guardsDue(long noWaySince, long now)
	{
		return (noWaySince > 0) && ((now - noWaySince) >= GUARD_AFTER_MS);
	}

	/**
	 * ADR-0086 (pure): the core's RateKarmaLost for a wash {@code rate} times faster than the core's own. The core divides the experience
	 * got by it (Formulas.calculateKarmaLost; Rates.ini -1 = RateXp, so the base experience of the monster counts) - the module writes
	 * RateXp / rate. A rate of 1 or less - {@code coreValue} (what the core read from Rates.ini) stays.
	 */
	static float washDivisor(float rateXp, float coreValue, int rate)
	{
		return (rate <= 1) || (rateXp <= 0) ? coreValue : rateXp / rate;
	}

	/**
	 * ADR-0086 (pure): the karma left after a death, from what the core left ({@code afterCore}: it took its quarter already), so that the
	 * death takes {@code lossPercent} of the karma before it in all. {@value #CORE_DEATH_LOSS} or less - the core's result stays.
	 */
	static int afterDeath(int afterCore, int lossPercent)
	{
		if ((afterCore <= 0) || (afterCore >= CURSED_KARMA_FROM) || (lossPercent <= CORE_DEATH_LOSS))
		{
			return Math.max(0, afterCore);
		}
		return (int) Math.max(0, Math.round((afterCore * (100.0 - Math.min(100, lossPercent))) / (100 - CORE_DEATH_LOSS)));
	}

	/** Core 04.12 (pure): red since {@code since} (0 - not red) - the karma is reset by force now; never the holder of a cursed weapon. */
	static boolean resetDue(long since, long now, boolean cursedHolder)
	{
		return !cursedHolder && (since > 0) && ((now - since) >= KARMA_RESET_MS);
	}

	/** (x, y) within {@value #TOWN_RADIUS} of a town point. */
	static boolean inTown(int x, int y)
	{
		for (AiData.Town t : AiData.getTowns())
		{
			if (Math.hypot(t.x() - x, t.y() - y) < TOWN_RADIUS)
			{
				return true;
			}
		}
		return false;
	}

	/** How much of {@code have} a donor gives: all of what it does not use itself, half of its own supply (rounded down). */
	static int spare(int have, boolean usesItself)
	{
		return usesItself ? (int) (have * SPARE_SHARE) : have;
	}

	// ---------------------------------------------------------------- supplies

	/**
	 * Potions / shots / arrows the red name runs out of: item id -> how many it would like (Core 05.12: AiSupply - what may start a
	 * trip, below its trip threshold; the stock less what it has). Empty - nothing runs out.
	 */
	static Map<Integer, Integer> lacking(AiBrain.Snapshot s)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (AiSupply.Line l : AiSupply.lines(s, AiSupply.Rates.NONE))
		{
			if ((l.group() == AiSupply.Group.HP || l.group() == AiSupply.Group.MAIN) && (l.have() < l.tripBelow()))
			{
				out.put(l.itemId(), l.target() - l.have());
			}
		}
		return out;
	}

	/** The red name runs out of potions / shots (a weaker wash zone meanwhile). */
	static boolean lowSupplies(AiBrain.Snapshot s)
	{
		return !lacking(s).isEmpty();
	}

	/** The bot price of {@code n} of an item (Core 05.12: the GM shop's reference price, else the merchant's; T1: the Luxury Shop's while the GM shop is closed). */
	private static long price(int itemId, int n)
	{
		final int counter = AiTraders.counterPrice(itemId);
		if (counter >= 0)
		{
			return (long) counter * n;
		}
		final AiData.Supply s = AiData.getSupply(itemId);
		return s == null ? 0 : (long) AiBrain.botPrice(itemId, s.price()) * n;
	}

	/**
	 * AiTrip (no town trip with karma): out of potions / shots - asks its party / clan / friends; the nearest one with the most of them
	 * to spare in its bag (and the will to) brings them in a meeting. At most once in {@value #ASK_GAP_MS} ms.
	 */
	static void askSupplies(AiBot red, Player me, AiBrain.Snapshot s)
	{
		final long now = System.currentTimeMillis();
		final Long next = NEXT_ASK.get(key(red.getName()));
		if (((next != null) && (now < next)) || (AiMeet.of(red) != null))
		{
			return;
		}
		final Map<Integer, Integer> want = lacking(s);
		if (want.isEmpty())
		{
			return;
		}
		NEXT_ASK.put(key(red.getName()), now + ASK_GAP_MS);
		AiBot best = null;
		Map<Integer, Integer> bestGoods = null;
		double bestDist = Double.MAX_VALUE;
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((b == red) || (p == null) || !b.isSpawned() || p.isDead() || (p.getKarma() > 0) || (AiMeet.of(b) != null) || b.getCombat().isFighting() || AiSiege.busy(b) || AiRaid.busy(b) || !red.getCombat().isFriendOf(me, p) || AiCompanion.serving(b))
			{
				continue; // Companion (09.12, owner quiz): on service she brings nothing to a red bot.
			}
			final double dist = Math.hypot(p.getX() - me.getX(), p.getY() - me.getY());
			if (dist > ASK_RANGE)
			{
				continue;
			}
			final AiBrain.Profile prof = AiSocial.profile(p);
			final int ownShot = AiBrain.shotFor(prof, AiSocial.weaponGrade(p));
			final int ownPotion = AiBrain.potionFor(p.getLevel());
			final Map<Integer, Integer> goods = new LinkedHashMap<>();
			for (Map.Entry<Integer, Integer> e : want.entrySet())
			{
				final int have = (int) Math.min(Integer.MAX_VALUE, p.getInventory().getInventoryItemCount(e.getKey(), -1, false));
				final int give = Math.min(e.getValue(), spare(have, (e.getKey() == ownShot) || (e.getKey() == ownPotion)));
				if (give >= Math.min(e.getValue(), 10))
				{
					goods.put(e.getKey(), give);
				}
			}
			if (goods.isEmpty() || !willing(b, red, me, p))
			{
				continue;
			}
			if ((best == null) || (goods.size() > bestGoods.size()) || ((goods.size() == bestGoods.size()) && (dist < bestDist)))
			{
				best = b;
				bestGoods = goods;
				bestDist = dist;
			}
		}
		final String what = AiMarket.describe(want);
		if (best == null)
		{
			if (AiDebugLog.on(red.getName()))
			{
				AiDebugLog.log(red.getName(), "TRIP", "KARMA SUPPLIES: needs " + what + " - nobody of my party / clan / friends has them to spare - washes on weaker monsters");
			}
			red.event("karma", "с красным именем в город нельзя, а " + what + " кончаются - никто из своих не может принести, отмываюсь на мобах послабее");
			return;
		}
		long cost = 0;
		for (Map.Entry<Integer, Integer> e : bestGoods.entrySet())
		{
			cost += price(e.getKey(), e.getValue());
		}
		final int pay = (int) Math.min(cost, Math.max(0, me.getAdena()));
		final Player donor = best.getPlayer();
		final ChatType channel = me.isInParty() && (me.getParty() == donor.getParty()) ? ChatType.PARTY : (me.getClanId() > 0) && (me.getClanId() == donor.getClanId()) ? ChatType.CLAN : null;
		final String ask = pick("Я красный, в город нельзя. " + donor.getName() + ", принеси " + AiMarket.describe(bestGoods) + (pay > 0 ? " - заплачу " + pay : "") + "?", donor.getName() + ", выручи: кончаются банки и заряды, а мне в город путь закрыт. Принесёшь?");
		if (channel != null)
		{
			AiSocial.say(me, channel, ask);
			AiSocial.say(donor, channel, pick("Несу, жди.", "Ок, иду к тебе.", "Держись, скоро буду."));
		}
		else
		{
			AiSocial.whisper(me, donor, ask);
			AiSocial.whisper(donor, me, pick("Ладно, несу.", "Иду, не помри там."));
		}
		if (AiDebugLog.on(red.getName()))
		{
			AiDebugLog.log(red.getName(), "TRIP", "KARMA SUPPLIES: needs " + what + " - " + donor.getName() + " brings " + AiMarket.describe(bestGoods) + " for " + pay + " (" + (int) bestDist + " away)");
		}
		AiMeet.startBring(red, best, bestGoods, pay, AiMeet.Bring.SUPPLY, "принести " + red.getName() + " банки / заряды - " + red.getPersona().g("ему", "ей") + " с красным именем в город нельзя");
	}

	/** The donor's will to walk to a red name with its supplies: its party / clan - yes; a friend - by honor, sociability, affinity. */
	private static boolean willing(AiBot donor, AiBot red, Player redPlayer, Player donorPlayer)
	{
		if (AiCombat.helpSide(donorPlayer, redPlayer))
		{
			return true;
		}
		final AiPersona.Traits t = donor.getPersona().traits();
		return ((t.honor() * 0.4) + (t.sociability() * 0.3) + (Math.min(100, donor.getPersona().affinity(red.getName())) / 200.0)) >= 0.45;
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
