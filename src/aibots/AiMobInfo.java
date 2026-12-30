/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0108 (owner quiz 24.12, round 3): what a player sees of a monster - its level and the marks [A] / [G] over its name ("Lv 25 [A] [G]"),
 * the window with its drop and spoil by Shift + click. The core can do both itself (config\NPC.ini ShowNpcLevel, ShowNpcAggression,
 * AltGameViewNpc, all False there): this file only puts life.ini ShowMobLevel, ShowMobAggro and MobDropInfo over those three values.
 * No core hook, no file of the core is written.
 * Body file (CLAUDE.md 2.3): core calls allowed - the fields of NpcConfig, World, Npc.sendInfo, ThreadPool.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * The level, the marks and the drop window of the monsters (ADR-0108, owner quiz 24.12, round 3). {@link #plug} runs after every reading of
 * life.ini (AiLife: the start, //aibot reload, the settings page).
 * <ul>
 * <li>The title is written by the core for every {@code isMonster()}, so the raid bosses have it too: "Lv 25", [A] - aggressive, [G] - calls
 * its clan for help; the monster's own title stays after them.</li>
 * <li>The window by Shift + click opens on any NPC, not only on a monster (AltGameViewNpc knows no difference). A GM's Shift + click always
 * opens the GM's own window of the core - there the same information is behind its button NpcView.</li>
 * <li>A key that is false means "as config\NPC.ini of the core says", not "off for sure".</li>
 * <li>The core's //reload config reads NPC.ini again and puts its values back until life.ini is read the next time.</li>
 * </ul>
 */
final class AiMobInfo
{
	private static final Logger LOGGER = Logger.getLogger(AiMobInfo.class.getName());

	/** Game units: more than the neighbour regions of the world grid reach (3 x 3 regions of 2048) - every monster the client has been told of. */
	private static final int RESEND_RANGE = 10_000;

	/** The core's own values {level, marks, window} as NPC.ini gave them, kept at the first {@link #plug} ({@code null} - not plugged yet). */
	private static boolean[] _core;

	private AiMobInfo()
	{
	}

	/**
	 * Puts the three keys of life.ini over the core's values. The clients hear of a new title only with the next NpcInfo of a monster, so
	 * after a change on a running server the monsters around the live players are sent again (in the thread pool, the caller holds the lock
	 * of AiLife). Never throws: without the core's classes everything stays as the core has it.
	 * @param level life.ini ShowMobLevel
	 * @param aggro life.ini ShowMobAggro
	 * @param drop life.ini MobDropInfo
	 */
	static synchronized void plug(boolean level, boolean aggro, boolean drop)
	{
		try
		{
			final boolean first = _core == null;
			if (first)
			{
				_core = new boolean[]
				{
					NpcConfig.SHOW_NPC_LEVEL,
					NpcConfig.SHOW_NPC_AGGRESSION,
					NpcConfig.ALT_GAME_VIEWNPC
				};
			}
			final boolean showLevel = level || _core[0];
			final boolean showAggro = aggro || _core[1];
			final boolean showDrop = drop || _core[2];
			final boolean title = (NpcConfig.SHOW_NPC_LEVEL != showLevel) || (NpcConfig.SHOW_NPC_AGGRESSION != showAggro);
			if (!title && (NpcConfig.ALT_GAME_VIEWNPC == showDrop))
			{
				return;
			}
			NpcConfig.SHOW_NPC_LEVEL = showLevel;
			NpcConfig.SHOW_NPC_AGGRESSION = showAggro;
			NpcConfig.ALT_GAME_VIEWNPC = showDrop;
			LOGGER.info("AiMobInfo: over the name of a monster - the level " + (showLevel ? "shown" : "hidden") + ", the marks [A] / [G] " + (showAggro ? "shown" : "hidden") + "; the drop and spoil window by Shift + click " + (showDrop ? "on" : "off") + " (life.ini ShowMobLevel, ShowMobAggro, MobDropInfo).");
			if (title && !first)
			{
				ThreadPool.execute(AiMobInfo::resend);
			}
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.warning("AiMobInfo: the level, the marks and the drop window of the monsters stay the core's own - " + e);
		}
	}

	/** The core's own {check on, range, heal} of the chase as NPC.ini gave them, kept at the first {@link #plugChase}. */
	private static int[] _coreChase;

	/**
	 * ADR-0117 (owner 25.12: "the aggro of a monster holds within 10000 of its spawn; farther it drops the target and walks home" - a bot
	 * led two monsters 33 000 away and off the map): life.ini MobChaseRange over the core's own check (config\NPC.ini
	 * AggroDistanceCheckEnabled / Range / RestoreLife: off, 2000, on). The core does the rest itself (AttackableAI.thinkAttack): the
	 * monster and its minions lose the aggro, are healed (owner quiz 25.12) and walk to the spawn. Raid bosses have their own keys of
	 * the core and a spawn with its own chaseRange keeps it - neither is touched. No core hook. Never throws.
	 * @param range game units; 0 - as the core's NPC.ini says
	 */
	static synchronized void plugChase(int range)
	{
		try
		{
			if (_coreChase == null)
			{
				_coreChase = new int[]
				{
					NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED ? 1 : 0,
					NpcConfig.AGGRO_DISTANCE_CHECK_RANGE,
					NpcConfig.AGGRO_DISTANCE_CHECK_RESTORE_LIFE ? 1 : 0
				};
			}
			final boolean on = range > 0 ? true : _coreChase[0] == 1;
			final int far = range > 0 ? range : _coreChase[1];
			final boolean heal = range > 0 ? true : _coreChase[2] == 1;
			if ((NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED == on) && (NpcConfig.AGGRO_DISTANCE_CHECK_RANGE == far) && (NpcConfig.AGGRO_DISTANCE_CHECK_RESTORE_LIFE == heal))
			{
				return;
			}
			NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED = on;
			NpcConfig.AGGRO_DISTANCE_CHECK_RANGE = far;
			NpcConfig.AGGRO_DISTANCE_CHECK_RESTORE_LIFE = heal;
			LOGGER.info("AiMobInfo: a monster chases " + (on ? "no farther than " + far + " from its spawn, then walks home" + (heal ? " healed" : "") : "without a limit") + " (life.ini MobChaseRange).");
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.warning("AiMobInfo: the chase range of the monsters stays the core's own - " + e);
		}
	}

	/** Every live player gets the monsters around him once more, with the new title (the core itself checks what he may see). */
	private static void resend()
	{
		try
		{
			for (Player player : World.getPlayers())
			{
				if (!player.isOnline() || AiBotManager.getInstance().isBot(player))
				{
					continue;
				}
				for (Monster monster : World.getVisibleObjectsInRange(player, Monster.class, RESEND_RANGE))
				{
					monster.sendInfo(player);
				}
			}
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.log(Level.WARNING, "AiMobInfo: the new titles of the monsters were not sent to every player", e);
		}
	}
}
