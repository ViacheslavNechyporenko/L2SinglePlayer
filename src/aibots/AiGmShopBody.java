/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1a (owner 14.12): the GM shop in the world by life.ini GmShop. Closed - every NPC of the GM shop leaves the world (its place is
 * remembered by AiGmShop), every live player whose open multisell is a GM shop list loses it (MultiSellChoose then refuses the
 * exchange: removing the NPC alone does not close a window), the live GM shop prices are dropped. Open - an NPC comes back to every
 * remembered place without one, without a respawn, as the script LiveServer spawns it (Quest.addSpawn: stopRespawn - a merchant does
 * not die). The world is walked only when the setting changes or on //aibot reload, never on a bot's tick.
 * Body file (CLAUDE.md 2.3): core calls allowed - World, Npc, Spawn, NpcData, Player multisell, ThreadPool. Part of the family AiGmShop:
 * called only by AiGmShop (settingRead -> syncSoon, sync -> sync).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.mechanics.multisell.PreparedListContainer;

/** Brings the world to the GM shop setting: {@link #sync} (idempotent), {@link #syncSoon} - the same in the thread pool. */
final class AiGmShopBody
{
	private static final Logger LOGGER = Logger.getLogger(AiGmShopBody.class.getName());

	private AiGmShopBody()
	{
	}

	/** AiGmShop.settingRead (AiLife, under its lock): the work in the world goes to the thread pool. */
	static void syncSoon()
	{
		ThreadPool.execute(AiGmShopBody::sync);
	}

	/** Brings the world to life.ini GmShop; a second call in the same state changes nothing. */
	static synchronized void sync()
	{
		final boolean open = AiGmShop.open();
		if (open)
		{
			final int spawned = reopen();
			LOGGER.info("AiGmShop: life.ini GmShop = true - the GM shop is open, " + spawned + " NPC(s) brought back (" + AiGmShop.places().size() + " place(s) known).");
		}
		else
		{
			final int removed = close();
			final int windows = closeWindows();
			AiMultisell.dropGmPrices();
			LOGGER.info("AiGmShop: life.ini GmShop = false - the GM shop is closed, " + removed + " NPC(s) taken out of the world, " + windows + " open GM shop window(s) closed.");
		}
		AiGmShop.applied(open);
	}

	/** ADR-1002 (AiGmShop.listsChanged): the lists of the shop were made again - an open window shows the old ones. */
	static int dropWindows()
	{
		return closeWindows();
	}

	/** The NPCs of the GM shop in the world now. */
	private static List<Npc> shops()
	{
		final List<Npc> out = new ArrayList<>();
		for (WorldObject o : World.getVisibleObjects())
		{
			if ((o != null) && o.isNpc() && (o.asNpc().getId() == AiGmShop.NPC_ID) && o.isSpawned())
			{
				out.add(o.asNpc());
			}
		}
		return out;
	}

	/** Every NPC of the GM shop: its place remembered, no respawn, out of the world. @return how many left the world */
	private static int close()
	{
		int removed = 0;
		for (Npc npc : shops())
		{
			AiGmShop.place(npc.getX(), npc.getY(), npc.getZ(), npc.getHeading());
			final Spawn spawn = npc.getSpawn();
			if (spawn != null)
			{
				spawn.stopRespawn();
			}
			npc.deleteMe();
			if (!npc.isSpawned())
			{
				removed++;
			}
		}
		return removed;
	}

	/** A live player's open GM shop list is dropped - MultiSellChoose refuses an exchange without it. @return how many */
	private static int closeWindows()
	{
		int closed = 0;
		for (Player p : World.getPlayers())
		{
			final PreparedListContainer list = p.getMultiSell();
			if ((list != null) && list.isNpcAllowed(AiGmShop.NPC_ID))
			{
				p.setMultiSell(null);
				closed++;
			}
		}
		return closed;
	}

	/** An NPC of the GM shop at every remembered place without one. @return how many came */
	private static int reopen()
	{
		final List<int[]> standing = new ArrayList<>();
		for (Npc npc : shops())
		{
			standing.add(new int[]
			{
				npc.getX(),
				npc.getY()
			});
		}
		final List<int[]> empty = AiGmShop.empty(AiGmShop.places(), standing);
		if (empty.isEmpty())
		{
			return 0;
		}
		final NpcTemplate template = NpcData.getInstance().getTemplate(AiGmShop.NPC_ID);
		if (template == null)
		{
			LOGGER.warning("AiGmShop: no NPC template " + AiGmShop.NPC_ID + " on the server - the GM shop cannot come back.");
			return 0;
		}
		int made = 0;
		for (int[] p : empty)
		{
			try
			{
				final Spawn spawn = new Spawn(template);
				spawn.setXYZ(p[0], p[1], p[2]);
				spawn.setAmount(1);
				spawn.setHeading(p[3]);
				spawn.init();
				spawn.stopRespawn(); // As Quest.addSpawn of the script: no respawn.
				final Npc npc = spawn.getLastSpawn();
				if ((npc != null) && npc.isSpawned())
				{
					made++;
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiGmShop: cannot spawn the GM shop at " + p[0] + ", " + p[1] + ", " + p[2], e);
			}
		}
		return made;
	}
}
