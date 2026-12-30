/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * User 25.12 (run 25.12: Fenril, Elder 51, went back for its things 12 times in 30 minutes and died every time): is it worth going for what
 * fell out at a death. The family of AiPkDrop - outside of it only AiPkDrop is named. Logic, no core calls: getters of Player / Monster,
 * the prices of the KB, the bot's own rest (AiHunt.prepareRoad); the live world comes from AiPkDrop as lists and levels.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * Weighs the way to dropped things (ARCHITECTURE 18zx): from afar by what stood around the body at the death, within {@value #APPROACH} of
 * the things by what stands there now. Monsters it can take ({@link #manageable}) - the bot rests, goes, kills those within
 * {@value #GUARD_RANGE} of the things one by one and only then picks up; too strong and the thing is dear ({@link #valuable}) - it calls its
 * party and clan (AiPkDropRally); too strong and a trifle - it is left at once. At most {@value #MAX_ATTEMPTS} deaths on the way. A friend
 * weighs the same way, but calls nobody.
 */
final class AiPkDropWeigh
{
	/** Aggressive monsters within this of the dropped things stand in the way. */
	static final int GUARD_RANGE = 600;
	/** Within this of the things the bot sees the place itself: the verdict is taken anew by the monsters there now. */
	static final int APPROACH = 1500;
	/** The killer and each monster near - at most this many levels above the bot. */
	static final int LEVELS_ABOVE = 2;
	/** At most this many monsters near for one bot. */
	static final int MAX_GUARDS = 2;
	/** Deaths on the way to the things (or at them) before the bot stops going alone. */
	static final int MAX_ATTEMPTS = 2;
	/** Things worth this much together (reference prices, adena) are worth a call; a piece of gear - at any price. */
	static final long DEAR_WORTH = 100_000;
	/** HP and MP share the bot sets out with. */
	static final double FIT = 0.8;
	/** A raid boss near the things counts as this level: nobody goes there for a drop. */
	static final int RAID_LEVEL = 100;
	/** The same monster not killed for this long (a rock, a wall) is left alone. */
	static final long GUARD_STUCK_MS = 90_000;
	private static final int ADENA = 57;

	/** What the bot does about the things that lie there. */
	enum Verdict
	{
		/** Goes, kills the monsters around the things, picks them up. */
		CLEAR_AND_PICK,
		/** Too strong for it, the things are dear: calls its party and clan. */
		CALL,
		/** Too strong for it, and a trifle - or everything was tried. */
		GIVE_UP
	}

	/** One step of the way: it holds the bot, lets the other business go on, or the way to the things is open. */
	enum Step
	{
		HOLD,
		YIELD,
		OPEN
	}

	/** What still lies at a place: the nearest thing (or {@code null}), its distance, all together. */
	record Goods(AiPkDrop.Drop nearest, double dist, long worth, boolean gear, String names, String killer)
	{
	}

	/** A bot's way to dropped things: whose, where, until when; what stood there at the death, how it went so far. */
	static final class Pick
	{
		final String owner;
		final boolean own;
		final int x;
		final int y;
		final int z;
		final long until;
		/** The monster that killed the owner: its level (0 - a player, a guard, unknown) and object id. */
		final int killerLevel;
		final int killerId;
		/** Levels of the aggressive monsters within {@link #GUARD_RANGE} of the body at the death. */
		final int[] near;
		/** Deaths on the way so far (user 25.12). */
		volatile int attempts;
		volatile boolean called;
		/** It has set out: a death now is an attempt. */
		volatile boolean out;
		volatile long diedAt;
		/** The monster being cleared, since when; the ones left alone. */
		volatile int targetId;
		volatile long targetSince;
		final Set<Integer> skip = ConcurrentHashMap.newKeySet();
		/** The last logged verdict (a line per change). */
		volatile String said = "";

		Pick(String owner, boolean own, int x, int y, int z, long until, int killerLevel, int killerId, int[] near)
		{
			this.owner = owner;
			this.own = own;
			this.x = x;
			this.y = y;
			this.z = z;
			this.until = until;
			this.killerLevel = killerLevel;
			this.killerId = killerId;
			this.near = near;
		}

		/** The bot died. @return {@code true} if it was on its way to these things: an attempt is spent */
		boolean died(long at)
		{
			if (!out)
			{
				return false;
			}
			out = false;
			targetId = 0;
			attempts++;
			diedAt = at;
			return true;
		}

		/** A death on the way to {@code old} dropped something too: the new way goes on with the attempts and the call of the old one. */
		void goOnFrom(Pick old, long at)
		{
			if ((old != null) && old.own && (old.diedAt == at))
			{
				attempts = old.attempts;
				called = old.called;
				diedAt = at;
			}
		}
	}

	/** Lower-case bot name -> its way to dropped things. */
	static final Map<String, Pick> PICKS = new ConcurrentHashMap<>();

	private AiPkDropWeigh()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/**
	 * User 25.12 (pure): one bot can take the place - the killer (0 - not a monster) and every monster near at most {@value #LEVELS_ABOVE}
	 * levels above it, no more than {@value #MAX_GUARDS} monsters.
	 */
	static boolean manageable(int level, int killerLevel, int[] near)
	{
		if ((killerLevel > (level + LEVELS_ABOVE)) || (near.length > MAX_GUARDS))
		{
			return false;
		}
		for (int l : near)
		{
			if (l > (level + LEVELS_ABOVE))
			{
				return false;
			}
		}
		return true;
	}

	/** User 25.12 (pure): worth calling the clan - a piece of gear at any price, or {@value #DEAR_WORTH}+ adena together. */
	static boolean valuable(boolean gear, long worth)
	{
		return gear || (worth >= DEAR_WORTH);
	}

	/** User 25.12 (pure): what the owner does about its things. */
	static Verdict verdict(boolean manageable, boolean valuable, int attempts, boolean called)
	{
		if (manageable && (attempts < MAX_ATTEMPTS))
		{
			return Verdict.CLEAR_AND_PICK;
		}
		return valuable && !called ? Verdict.CALL : Verdict.GIVE_UP;
	}

	/** User 25.12 (pure): rested enough to set out. */
	static boolean fit(double hp, double mp)
	{
		return (hp >= FIT) && (mp >= FIT);
	}

	// ---------------------------------------------------------------- the things and the verdict

	/** User 25.12: one unit by the reference price - the KB's value of a good, else the datapack's price; adena is itself. */
	static long unitWorth(int itemId)
	{
		if (itemId == ADENA)
		{
			return 1;
		}
		final AiData.Good good = AiData.getGood(itemId);
		return (good != null) && (good.value() > 0) ? good.value() : AiClanCore.refPrice(itemId);
	}

	/** User 25.12: the written-down things of the owner that lie at this place, the nearest to ({@code fromX}, {@code fromY}) first. */
	static Goods goods(Collection<AiPkDrop.Drop> drops, Pick pick, int fromX, int fromY)
	{
		AiPkDrop.Drop nearest = null;
		double best = Double.MAX_VALUE;
		long worth = 0;
		boolean gear = false;
		String killer = "";
		final StringBuilder names = new StringBuilder();
		for (AiPkDrop.Drop d : drops)
		{
			if (!AiPkDrop.key(d.owner()).equals(AiPkDrop.key(pick.owner)) || (Math.hypot(d.x() - pick.x, d.y() - pick.y) >= AiPkDrop.SCAN_RANGE))
			{
				continue;
			}
			killer = d.killer();
			worth += d.worth();
			gear |= d.gear();
			if (names.length() < 120)
			{
				names.append(names.length() == 0 ? "" : ", ").append(d.itemName()).append(d.count() > 1 ? " x" + d.count() : "");
			}
			final double dist = Math.hypot(d.x() - fromX, d.y() - fromY);
			if (dist < best)
			{
				best = dist;
				nearest = d;
			}
		}
		return new Goods(nearest, best, worth, gear, names.toString(), killer);
	}

	static boolean dear(Goods goods)
	{
		return valuable(goods.gear(), goods.worth());
	}

	/**
	 * User 25.12 ("analyse, do not rush headlong"): the verdict - from afar by what stood around the body at the death, within
	 * {@value #APPROACH} by what stands around the things now (the killer counts only while it stands there). Before the way the bot rests
	 * to {@link #FIT} of HP and MP and takes the newbie buffs (AiHunt.prepareRoad).
	 * @param sees it stands within {@value #APPROACH} of the things
	 * @param near levels of the monsters around the things
	 * @param killer the killer's level (0 - a player, or it is not there)
	 */
	static Step weigh(AiBot bot, Player me, Pick pick, Goods goods, boolean sees, int[] near, int killer, int x, int y)
	{
		final boolean able = manageable(me.getLevel(), killer, near);
		final Verdict verdict = pick.own ? verdict(able, dear(goods), pick.attempts, pick.called) : able ? Verdict.CLEAR_AND_PICK : Verdict.GIVE_UP;
		final String facts = "(killer Lv " + (killer == 0 ? "-" : killer) + ", " + near.length + " monsters near" + (near.length == 0 ? "" : " Lv " + Arrays.toString(near)) + ", worth " + goods.worth() + (goods.gear() ? " with gear" : "") + ")";
		final String said = verdict + (sees ? " at the place" : " from afar");
		if (!said.equals(pick.said))
		{
			pick.said = said;
			AiPkDrop.dbg(bot.getName(), "PK DROP: " + said + " - " + (pick.own ? "my things " : "the things of " + pick.owner + " ") + facts + ", I am Lv " + me.getLevel() + ", deaths on the way " + pick.attempts + " of " + MAX_ATTEMPTS);
		}
		switch (verdict)
		{
			case CALL:
			{
				if (me.getKarma() > 0)
				{
					return Step.YIELD; // A red name gathers nobody (AiKarma: it washes first); the things lie KEEP_MS.
				}
				if (!AiPkDropRally.call(bot, me, pick, goods, near, x, y))
				{
					giveUp(bot, pick, goods, "nobody to call " + facts);
					return Step.YIELD;
				}
				return Step.HOLD;
			}
			case GIVE_UP:
			{
				giveUp(bot, pick, goods, facts);
				return Step.YIELD;
			}
			default:
			{
				if (!pick.out)
				{
					if (!sees || (near.length > 0))
					{
						if (bot.getHunt().prepareRoad(me))
						{
							return Step.HOLD;
						}
						if (!fit(me.getCurrentHp() / Math.max(1, me.getMaxHp()), me.getCurrentMp() / Math.max(1, me.getMaxMp())))
						{
							return Step.YIELD; // No rest here and now (a fight, an aggressive monster close) - its other business meanwhile.
						}
					}
					pick.out = true;
					AiPkDrop.dbg(bot.getName(), "PK DROP: sets out for " + (pick.own ? "my things - attempt " + (pick.attempts + 1) + " of " + MAX_ATTEMPTS : "the things of " + pick.owner) + " " + facts);
				}
				return Step.OPEN;
			}
		}
	}

	/** The place is checked (or a friend is late): nothing lies there any more. */
	static void gone(AiBot bot, Player me, Pick pick)
	{
		PICKS.remove(AiPkDrop.key(me.getName()));
		if (pick.own)
		{
			bot.event("loot", "вернул" + bot.getPersona().g("ся", "ась") + " к месту своей смерти - моих вещей там уже нет: кто-то подобрал или они исчезли");
			bot.getPersona().remember("после смерти вернул" + bot.getPersona().g("ся", "ась") + " за своими вещами - их уже не было: подобрали или исчезли", null);
		}
		AiPkDrop.dbg(bot.getName(), "PK DROP: nothing of " + pick.owner + " lies there any more" + (pick.own ? " (checked the place: taken by somebody or gone)" : ""));
	}

	private static void giveUp(AiBot bot, Pick pick, Goods goods, String why)
	{
		PICKS.remove(AiPkDrop.key(bot.getName()), pick);
		if (pick.out)
		{
			bot.setHunting(false); // The next start of the hunt sets the pick-up of the autoplay again.
		}
		if (pick.own)
		{
			bot.event("loot", "за выпавшим при смерти (" + (goods.names().isEmpty() ? "уже ничего не лежит" : goods.names()) + ") не пойду: там слишком опасно");
		}
		AiPkDrop.dbg(bot.getName(), "PK DROP: GIVE_UP - leaves " + (pick.own ? "my things" : "the things of " + pick.owner) + " where they lie: " + why);
	}

	/** Free, or fighting the bot's own side; not left alone, no raid boss, not another pair's or a quest mate's. */
	private static boolean mayHit(Player me, Pick pick, Monster m)
	{
		if (pick.skip.contains(m.getObjectId()) || m.isRaid() || !m.isAutoAttackable(me) || AiHunt.otherPair(me, m) || AiQuestMates.handsOff(me, m))
		{
			return false;
		}
		final Creature victim = AiBot.victimOf(m);
		final Player fought = victim == null ? null : victim.asPlayer(); // A pet counts as its owner.
		return (fought == null) || (fought == me) || AiCombat.helpSide(me, fought);
	}

	/** The monster to kill now out of those the bot may hit: the one being cleared, else one the bot's side fights already, else the nearest. */
	static Monster next(Player me, Pick pick, List<Monster> guards)
	{
		Monster target = null;
		double best = Double.MAX_VALUE;
		for (Monster m : guards)
		{
			if (!mayHit(me, pick, m))
			{
				continue;
			}
			final double d = m.getObjectId() == pick.targetId ? -1 : me.calculateDistance2D(m) + (AiBot.victimOf(m) != null ? 0 : APPROACH + GUARD_RANGE);
			if (d < best)
			{
				best = d;
				target = m;
			}
		}
		return target;
	}

	/**
	 * Before the hit on {@link #next}: the place is clear, the bot rests before a new one, or the old one is out of reach.
	 * @return YIELD - nobody to kill; HOLD - rests / leaves this one alone; OPEN - hits {@code target}
	 */
	static Step ready(AiBot bot, Player me, Pick pick, Monster target, boolean lead)
	{
		final long now = System.currentTimeMillis();
		if (target == null)
		{
			if (lead && (pick.targetId != 0))
			{
				pick.targetId = 0;
				bot.setHunting(false);
				AiPkDrop.dbg(bot.getName(), "PK DROP: the place is clear - picks up");
			}
			return Step.YIELD;
		}
		if (target.getObjectId() != pick.targetId)
		{
			if (me.isSitting() || AiHunt.partyTired(me))
			{
				bot.setHunting(false);
				if (bot.getHunt().prepareRoad(me) || me.isInCombat())
				{
					return Step.HOLD; // Rests before the next one (right after a fight - as soon as the combat stance lets it sit).
				}
			}
			pick.targetId = target.getObjectId();
			pick.targetSince = now;
			AiPkDrop.dbg(bot.getName(), "PK DROP: clears the place first - " + AiBot.describeObject(me, target));
		}
		if (lead && ((now - pick.targetSince) > GUARD_STUCK_MS))
		{
			pick.skip.add(target.getObjectId());
			pick.targetId = 0;
			AiPkDrop.dbg(bot.getName(), "PK DROP: " + target.getName() + " not killed in " + (GUARD_STUCK_MS / 1000) + " s - left alone");
			return Step.HOLD;
		}
		return Step.OPEN;
	}
}
