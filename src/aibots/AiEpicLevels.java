/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1002 (owner 28.12: "a switch of the epics: on - all of them level 80 from the start and no curse, their guards too; off - the
 * epics of their own level, and the penalty works, for the guards as for the boss"): life.ini EpicsLevel80 (true / false, default
 * true). The minor epics - Queen Ant, Core, Orfen, Zaken - and their retinue: on - level 80, so nobody is 9 levels over them and
 * the core's raid curse never fires; off - the levels of the datapack (40, 50, 50, 60 and the retinue's own), and a character
 * 9 levels over a boss or its guard is petrified by the core as on a classic server.
 * Setup step 10 (rule 11) writes level 80 into the server's NPC file; this file sets the level of the loaded NPC templates, so the
 * switch works at once, without a restart, on the bosses already standing in the world (an NPC reads its level from its template).
 * Body file (CLAUDE.md 2.3): core calls allowed - NpcData, NpcTemplate, ThreadPool.
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;

/** The levels of the minor epics and their retinue by life.ini EpicsLevel80: {@link #settingRead} after every reading of the file. */
final class AiEpicLevels
{
	private static final Logger LOGGER = Logger.getLogger(AiEpicLevels.class.getName());

	/** The level of every epic and guard while the switch is on. */
	static final int RAISED = 80;
	/** NPC id - its level in the datapack (the same ids as setup step 10, rule 11). */
	static final Map<Integer, Integer> OWN = own();
	/** The state the templates were last brought to ({@code null} - never). */
	private static volatile Boolean _applied;

	private AiEpicLevels()
	{
	}

	private static Map<Integer, Integer> own()
	{
		final Map<Integer, Integer> m = new TreeMap<>();
		// Queen Ant, her larva, nurses, guards, royal guards.
		m.put(29001, 40);
		m.put(29002, 38);
		m.put(29003, 35);
		m.put(29004, 37);
		m.put(29005, 39);
		// Core and its retinue.
		m.put(29006, 50);
		m.put(29007, 50);
		m.put(29008, 55);
		m.put(29009, 47);
		m.put(29010, 46);
		m.put(29011, 49);
		m.put(29012, 48);
		m.put(29013, 45);
		// Orfen and her retinue.
		m.put(29014, 50);
		m.put(29015, 48);
		m.put(29016, 49);
		m.put(29017, 48);
		m.put(29018, 49);
		// Zaken and his retinue.
		m.put(29022, 60);
		m.put(29023, 58);
		m.put(29024, 59);
		m.put(29026, 60);
		m.put(29027, 57);
		return Map.copyOf(m);
	}

	/** @return the level of this NPC for the state of the switch; an NPC that is no minor epic or guard - -1 */
	static int level(int npcId, boolean raised)
	{
		final Integer own = OWN.get(npcId);
		return own == null ? -1 : raised ? RAISED : own;
	}

	/** @return must the templates be brought to the setting: never done yet, or the setting changed */
	static boolean due(Boolean applied, boolean raised)
	{
		return (applied == null) || (applied.booleanValue() != raised);
	}

	/** AiLife after every reading of life.ini (under its lock): the templates are changed in the thread pool, only when needed. */
	static void settingRead()
	{
		if (due(_applied, AiLife.epicsLevel80()))
		{
			ThreadPool.execute(() -> apply(AiLife.epicsLevel80())); // The review of 29.12 (second look): the setting as it is when the task runs.
		}
	}

	/** Brings the loaded templates to the state; a second call in the same state changes nothing. */
	static synchronized void apply(boolean raised)
	{
		if (!due(_applied, raised))
		{
			return;
		}
		int changed = 0;
		int missing = 0;
		try
		{
			final Field field = NpcTemplate.class.getDeclaredField("_level");
			field.setAccessible(true);
			for (Map.Entry<Integer, Integer> e : OWN.entrySet())
			{
				final NpcTemplate t = NpcData.getInstance().getTemplate(e.getKey());
				if (t == null)
				{
					missing++;
					continue;
				}
				final byte want = (byte) level(e.getKey(), raised);
				if (t.getLevel() != want)
				{
					field.setByte(t, want);
					changed++;
				}
			}
		}
		catch (ReflectiveOperationException | RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiEpicLevels: cannot set the levels of the minor epics (life.ini EpicsLevel80) - they stay as the server's NPC file says", e);
			return;
		}
		_applied = raised;
		LOGGER.info("AiEpicLevels: life.ini EpicsLevel80 = " + raised + " - the minor epics and their retinue are " + (raised ? "level " + RAISED + " (no raid curse)" : "of their own levels (the raid curse works)") + ": " + changed + " NPC template(s) changed" + (missing > 0 ? ", " + missing + " not on the server" : "") + ".");
	}
}
