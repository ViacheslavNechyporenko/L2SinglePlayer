/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0108 (owner quiz 24.12): Spoil and Sweeper only for the dwarves - life.ini SpoilDwarvesOnly (true / false, default true), for the bots
 * and for the live players. The rules step (setup 10, rule C1) put both skills into the trees of the nine starting classes as auto-get ones,
 * so the core gives them to everybody at a login, a level and a class change (Player#rewardSkills); this file takes them back from who is no
 * dwarf. Only from the memory (store = false): the world base is not written, and the key switched off - or the module removed - gives the
 * skills back by the core's own auto-get.
 * Body file (CLAUDE.md 2.3): core calls allowed - Player skills, World.getPlayers, ThreadPool.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.creature.Race;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * Who may spoil (ADR-0108, owner quiz 24.12). {@link #apply} brings one player to the rule: AiBotManager calls it after a login and a level,
 * AiReflex where the module itself teaches a bot. The core gives the skills back in other places too (a subclass, the class change scripts,
 * the labs), so a light round over the players online ({@link #sweep}, every {@value #PERIOD_MS} ms, two skill lookups a player) finds them.
 */
final class AiSpoilRule
{
	private static final Logger LOGGER = Logger.getLogger(AiSpoilRule.class.getName());

	/** Skill ids: Spoil and Sweeper (setup 10, rule C1; the same as in AiReflex). */
	static final int SPOIL = 254;
	static final int SWEEPER = 42;
	/** ms: the pause between two rounds over the players online. */
	static final long PERIOD_MS = 45_000;
	/** ms: the first round after the start (the offline traders are already in the world, the bots come and are ruled one by one). */
	private static final long FIRST_MS = 5_000;
	/** The core's auto-get takes the levels of a skill in no fixed order: it is asked again until the level stops growing, at most so many times. */
	private static final int RESTORE_TRIES = 12;

	/** What {@link #decide} wants. */
	enum Act
	{
		NONE,
		REMOVE,
		RESTORE
	}

	/** One round at a time; a call during a round asks for one more after it ({@link #_again}). */
	private static final AtomicBoolean BUSY = new AtomicBoolean();
	private static volatile boolean _again;
	/** The rule at the last {@link #settingRead} ({@code null} - life.ini not read yet, the rounds are not started). */
	private static Boolean _seen;

	private AiSpoilRule()
	{
	}

	/** @return may only a dwarf spoil (life.ini SpoilDwarvesOnly; the only reader of the key) */
	static boolean dwarvesOnly()
	{
		return AiLife.spoilDwarvesOnly();
	}

	/**
	 * @return does the player know Spoil and may keep it ({@code null} - no): the plans that count on a spoil ask it. The skill the core has
	 *         just given to a class that loses it in a second is no skill - a plan must not change for that second.
	 */
	static boolean canSpoil(Player player)
	{
		return (player != null) && (player.getKnownSkill(SPOIL) != null) && (decide(dwarvesOnly(), player.getRace() == Race.DWARF, true, true) != Act.REMOVE);
	}

	/**
	 * Pure (harness).
	 * @param rule only the dwarves may spoil
	 * @param dwarf the player is one
	 * @param spoil he knows Spoil
	 * @param sweeper he knows Sweeper
	 * @return REMOVE - the skills he has go (the rule on, no dwarf); RESTORE - one is missing while everybody may have both (the rule off)
	 */
	static Act decide(boolean rule, boolean dwarf, boolean spoil, boolean sweeper)
	{
		if (rule)
		{
			return !dwarf && (spoil || sweeper) ? Act.REMOVE : Act.NONE;
		}
		return spoil && sweeper ? Act.NONE : Act.RESTORE;
	}

	/** Brings the player (a bot or a live one) to the rule. Any thread; {@code null} or offline - nothing; never throws. */
	static void apply(Player player)
	{
		change(player);
	}

	/** {@link #apply}. @return did his skills change */
	private static boolean change(Player player)
	{
		if ((player == null) || !player.isOnline())
		{
			return false;
		}
		try
		{
			final Skill spoil = player.getKnownSkill(SPOIL);
			final Skill sweeper = player.getKnownSkill(SWEEPER);
			final boolean changed = switch (decide(dwarvesOnly(), player.getRace() == Race.DWARF, spoil != null, sweeper != null))
			{
				case REMOVE -> remove(player, spoil) | remove(player, sweeper);
				case RESTORE -> restore(player);
				case NONE -> false;
			};
			if (changed)
			{
				player.sendSkillList();
			}
			return changed;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiSpoilRule: the Spoil / Sweeper rule failed for " + player.getName(), e);
			return false;
		}
	}

	/** Out of the player's memory only (store = false): his row in the world base stays. */
	private static boolean remove(Player player, Skill skill)
	{
		return (skill != null) && (player.removeSkill(skill, false) != null);
	}

	/** The auto-get skills of his class and level by the core itself. @return did he get Spoil or Sweeper (a server without rule C1 - no) */
	private static boolean restore(Player player)
	{
		final int sweeper = player.getSkillLevel(SWEEPER);
		final int first = player.getSkillLevel(SPOIL);
		int level = first;
		for (int i = 0; i < RESTORE_TRIES; i++)
		{
			player.giveAvailableAutoGetSkills();
			final int now = player.getSkillLevel(SPOIL);
			if (now <= level)
			{
				break;
			}
			level = now;
		}
		return (level > first) || (player.getSkillLevel(SWEEPER) > sweeper);
	}

	/**
	 * AiLife after every reading of life.ini (start, //aibot reload, the settings page; under the AiLife lock): the first call starts the
	 * rounds, a changed rule is brought to everybody at once - both in the thread pool.
	 */
	static synchronized void settingRead()
	{
		final boolean rule = dwarvesOnly();
		final Boolean before = _seen;
		_seen = rule;
		if (before == null)
		{
			ThreadPool.scheduleAtFixedRate(AiSpoilRule::sweep, FIRST_MS, PERIOD_MS);
		}
		else if (before.booleanValue() != rule)
		{
			ThreadPool.execute(AiSpoilRule::sweep);
		}
	}

	/** A round over every player online, the bots and the live ones; two calls never run side by side. */
	private static void sweep()
	{
		_again = true;
		while (_again && BUSY.compareAndSet(false, true))
		{
			_again = false;
			try
			{
				round();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiSpoilRule: a round over the players failed", e);
			}
			finally
			{
				BUSY.set(false);
			}
		}
	}

	private static void round()
	{
		final boolean rule = dwarvesOnly();
		int changed = 0;
		for (Player player : World.getPlayers())
		{
			if (change(player))
			{
				changed++;
			}
		}
		if (changed > 0)
		{
			LOGGER.info("AiSpoilRule: life.ini SpoilDwarvesOnly = " + rule + " - Spoil and Sweeper " + (rule ? "taken from " : "given back to ") + changed + " player(s)" + (rule ? " who are no dwarves." : "."));
		}
	}
}
