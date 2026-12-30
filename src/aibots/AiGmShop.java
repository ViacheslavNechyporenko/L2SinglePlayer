/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1a (owner 14.12): the switch of the GM shop - life.ini GmShop (true / false, default true). Off - the whole GM shop is closed, for the
 * bots and for the live players: the NPC leaves the world (AiGmShopBody), an open GM shop window stops selling, the bots plan no GM shop
 * purchase (the gates in AiBrain.isGmShopItem, AiMultisell.gmPrice, sellsGear, sellers).
 * Logic (CLAUDE.md 2.3): no Mobius core API. The facade of the family AiGmShop / AiGmShopBody - outside it only AiGmShop.* is called
 * (settingRead - AiLife, sync - //aibot reload). Public: the datapack script LiveServer calls open() and place().
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Is the GM shop open, what it sells, where its NPC stands (memory of the process: the places come from the script LiveServer at the
 * start and from the world when the shop is closed; after a restart the script gives them again).
 */
public final class AiGmShop
{
	/** The GM shop merchant "Mirella" (src\datapack\stats\npcs\custom\LiveServer.xml, spawned by scripts\custom\LiveServer). */
	public static final int NPC_ID = 50100;
	/** Two places nearer than this (game units, on the ground plane) are one place - a place is remembered once. */
	static final int SAME_PLACE = 50;
	/** The places of the NPC: {x, y, z, heading}. */
	private static final List<int[]> PLACES = new ArrayList<>();
	/** The state the world was last brought to by AiGmShopBody.sync ({@code null} - never). */
	private static volatile Boolean _applied;

	private AiGmShop()
	{
	}

	/** @return is the GM shop open (life.ini GmShop; the only reader of the key) */
	public static boolean open()
	{
		return AiLife.gmShop();
	}

	/**
	 * @return does the GM shop sell this gear to a bot now: the shop open and - ADR-1002 - the owner's stock sells it to the bots
	 *         (page "GM shop"); while he has saved no stock - the KB flag of gear.json
	 */
	static boolean sellsGear(AiData.Gear g)
	{
		return (g != null) && open() && (AiGmStock.custom() ? botPrice(g.id()) >= 0 : g.gmShop());
	}

	/** ADR-1002: adena a piece the owner's stock sells the item for to a bot; -1 - not sold to the bots, the shop closed, no stock saved. */
	static long botPrice(int itemId)
	{
		return open() ? AiGmStock.botPrice(AiGmStock.stock(), itemId) : -1;
	}

	/**
	 * Core hooks H23a, H23b (RequestSellItem, SellList) and the bots' own sale (AiSocial.sellToNpc): what an NPC pays for a piece -
	 * {@link AiGmStock#sellPrice} by the owner's stock (whether the shop is open or not: what was taken free is not sold after the
	 * switch either). No stock saved - the core's price. Never throws.
	 */
	public static int sellPrice(int itemId, int core)
	{
		try
		{
			return (core <= 0) || !AiGmStock.custom() ? core : (int) AiGmStock.sellPrice(AiGmStock.stock(), itemId, core);
		}
		catch (RuntimeException e)
		{
			return core;
		}
	}

	/** @return the sellers of a supply (kb\supplies.json) a bot can buy from now: the GM shop left out while it is closed */
	static List<Integer> sellers(Collection<Integer> sellers)
	{
		return sellers(sellers, open());
	}

	/** ADR-1002: {@link #sellers(Collection)} of one item - the GM shop is left out too when the owner's stock does not sell it to the bots. */
	static List<Integer> sellers(int itemId, Collection<Integer> sellers)
	{
		return sellers(sellers, open() && (!AiGmStock.custom() || (botPrice(itemId) >= 0)));
	}

	/** {@link #sellers(Collection)} for a given state of the shop (pure). */
	static List<Integer> sellers(Collection<Integer> sellers, boolean open)
	{
		final List<Integer> out = new ArrayList<>();
		if (sellers == null)
		{
			return out;
		}
		for (Integer npcId : sellers)
		{
			if ((npcId != null) && (open || (npcId != NPC_ID)))
			{
				out.add(npcId);
			}
		}
		return out;
	}

	/**
	 * Remembers a place of the NPC (the script LiveServer for every town, AiGmShopBody for an NPC it takes away); a place within
	 * {@value #SAME_PLACE} of a remembered one is not added again.
	 */
	public static void place(int x, int y, int z, int heading)
	{
		synchronized (PLACES)
		{
			for (int[] p : PLACES)
			{
				if (samePlace(p, x, y))
				{
					return;
				}
			}
			PLACES.add(new int[]
			{
				x,
				y,
				z,
				heading
			});
		}
	}

	/** @return a copy of the remembered places {x, y, z, heading} */
	static List<int[]> places()
	{
		synchronized (PLACES)
		{
			final List<int[]> out = new ArrayList<>();
			for (int[] p : PLACES)
			{
				out.add(p.clone());
			}
			return out;
		}
	}

	/** @return is the point (x, y) the place {@code p} (within {@value #SAME_PLACE}) */
	static boolean samePlace(int[] p, int x, int y)
	{
		final long dx = (long) p[0] - x;
		final long dy = (long) p[1] - y;
		return ((dx * dx) + (dy * dy)) < ((long) SAME_PLACE * SAME_PLACE);
	}

	/**
	 * @param places the remembered places {x, y, z, heading}
	 * @param standing where the NPCs of the GM shop stand now {x, y}
	 * @return the places without an NPC - where AiGmShopBody spawns one when the shop opens
	 */
	static List<int[]> empty(List<int[]> places, List<int[]> standing)
	{
		final List<int[]> out = new ArrayList<>();
		for (int[] p : places)
		{
			boolean taken = false;
			for (int[] s : standing)
			{
				if (samePlace(p, s[0], s[1]))
				{
					taken = true;
					break;
				}
			}
			if (!taken)
			{
				out.add(p);
			}
		}
		return out;
	}

	/**
	 * AiLife after every reading of life.ini (start, //aibot reload, the settings page; under the AiLife lock): when the world is not
	 * in the state of the setting, AiGmShopBody brings it there in the thread pool.
	 */
	static void settingRead()
	{
		if (syncDue())
		{
			AiGmShopBody.syncSoon();
		}
		// ADR-1002: once - the owner's stock over the datapack's GM shop files. The review of 29.12: asked without a condition - with no
		// stock file it is this call that deletes the lists the page left behind (it chooses between the two itself).
		AiGmStockBody.startSoon();
	}

	/** //aibot reload: brings the world to the setting now, in the GM's thread (idempotent). */
	static void sync()
	{
		AiGmShopBody.sync();
	}

	/** ADR-1002 (AiGmStockBody.apply): the multisell lists of the shop were written again - every open GM shop window is closed. */
	static int listsChanged()
	{
		return AiGmShopBody.dropWindows();
	}

	/** AiGmShopBody.sync: the world is in this state now. */
	static void applied(boolean open)
	{
		_applied = open;
	}

	/** @return must the world be brought to the setting (life.ini read): AiLife asks AiGmShopBody.syncSoon only then */
	static boolean syncDue()
	{
		return syncDue(_applied, open());
	}

	/**
	 * @param applied the state the world was last brought to ({@code null} - never: the NPCs of the script stand, the shop is open)
	 * @param open the setting now
	 * @return must AiGmShopBody.sync run
	 */
	static boolean syncDue(Boolean applied, boolean open)
	{
		return applied == null ? !open : (applied.booleanValue() != open);
	}
}
