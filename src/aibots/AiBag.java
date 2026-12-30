/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 28.11b (user quiz 28.11, after the craft lab of 28.11: "spellbooks to the NPC; life stones into the own weapon, try to catch a
 * useful skill, the extra ones to the Market; what the bot does not know - to the warehouse; old arrows and other consumables not of the
 * level - to the NPC; unload the bag, sell the obvious junk, keep only the useful; clan eggs and things like Lunargent, Moonstone Shard -
 * to the Market when not needed; enchant the weapon to +6 when a scroll comes, the armor and jewels to +6 too").
 * Logic file: only getters of Player / Item / ItemTemplate; the hands are AiSocial / AiTrip / AiEnchant.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;

/**
 * What the bag keeps (ARCHITECTURE 18zv). Before 28.11b everything the KB does not know (AiBrain.use: no trade good, no gear) stayed in the
 * bag forever: the life stones, enchant scrolls and spellbooks are not stackable (one slot each), the free shots and arrows of the old
 * grades stayed too. The 28.11 run (13:51-18:22): bags of 200-640 slots at the limit of 250 (Player.ini MaximumSlotsForNoDwarf,
 * AutoLootSlotLimit = True), 3 376 Market deals "Your bag is full" (the goals' recipes: Blue Wolf Gloves 268, Doom Gloves 136, Sealed
 * Majestic Boots 132), 753 merchant purchases "no inventory slot" (the goals' crystals / gems), 911 warehouse withdrawals of 0 - no gear
 * was crafted at all. {@link #refine} decides those items now: KEEP only what the bot uses.
 */
final class AiBag
{
	/** Free slots a craft visit makes in the bag before it takes the materials out and buys the crystals / gems (AiTrip CRAFT_BUY). */
	static final int ROOM_CRAFT = 10;
	/** Free slots a Market deal needs: below them the bot does not try to buy (AiBazaarBot.buy) until its next trip unloads the bag. */
	static final int ROOM_BUY = 3;
	/** Outgrown gear waits for its Market lot in the bag (AiBazaarBot.holdForMarket) only while this many slots are free. */
	static final int ROOM_HOLD = 40;
	/** Life stones of the bot's own level kept for its weapon (a re-roll when the skill is not a useful one). */
	static final int KEEP_STONES = 2;
	/** Life stones / enchant scrolls kept for the Market at most (bag + warehouse, the dearest first); the rest goes to the merchant. */
	static final int MARKET_STONES = 20;
	static final int MARKET_SCROLLS = 20;
	/** Lunargent: 5 of them are the Noblesse quest (#241, Q00241_PossessorOfAPreciousSoul1: takeItems LUNARGENT 5) - kept. */
	static final int LUNARGENT = 6029;
	static final int LUNARGENT_KEEP = 5;
	/** Moonstone Shard: the alchemy of quest #373 only (Q00373_SupplierOfReagents) - the Market. */
	static final int MOONSTONE_SHARD = 6013;
	/** Life stones (core AbstractRefinePacket: 8723-8762, grade = (id - 8723) / 10, level = (id - 8723) % 10). */
	static final int STONE_FIRST = 8723;
	static final int STONE_LAST = 8762;
	/** The player level of a life stone level (core AbstractRefinePacket.LifeStone.LEVELS). */
	private static final int[] STONE_PLAYER_LEVEL =
	{
		46,
		49,
		52,
		55,
		58,
		61,
		64,
		67,
		70,
		76,
		80
	};
	/** Shots by grade (NONE, D, C, B, A, S; kb\items.json roles). */
	private static final int[] SOULSHOTS =
	{
		1835,
		1463,
		1464,
		1465,
		1466,
		1467
	};
	private static final int[] SPIRITSHOTS =
	{
		2509,
		2510,
		2511,
		2512,
		2513,
		2514
	};
	private static final int[] BLESSED_SPIRITSHOTS =
	{
		3947,
		3948,
		3949,
		3950,
		3951,
		3952
	};
	private static final int[] ARROWS =
	{
		17,
		1341,
		1342,
		1343,
		1344,
		1345
	};
	/** Beginner shots (newbie quests, No grade, not sellable). */
	private static final int BEGINNER_SOULSHOT = AiBrain.BEGINNER_SOULSHOT;
	private static final int BEGINNER_SPIRITSHOT = AiBrain.BEGINNER_SPIRITSHOT;
	/** The skill books (kb\items.json role skill_book, minus the clan eggs): bots learn skills without them (AutoLearnSkillsWithoutItems). */
	private static final String[] BOOK_PREFIXES =
	{
		"Spellbook:",
		"Spellbook -",
		"Amulet:",
		"Amulet -",
		"Blueprint:",
		"Ancient Spellbook:",
		"Ancient Tactical Manual:",
		"Ancient Book -"
	};

	private AiBag()
	{
	}

	/** One sortBag pass: what the bot wears and uses now, and which copies of the life stones / scrolls stay, go to the Market or out. */
	record Context(Player player, int weaponGrade, boolean weapon, boolean bow, boolean mage, boolean leader, boolean whFull, Set<Integer> keepStones, Set<Integer> marketStones, Set<Integer> usableScrolls, Set<Integer> marketScrolls)
	{
	}

	/** Free slots of the bag (the core's limit counts the stacks that are not quest items). */
	static int freeSlots(Player p)
	{
		return p.getInventoryLimit() - p.getInventory().getNonQuestSize();
	}

	// ---------------------------------------------------------------- Core 01.12c: a free slot before every item the module gives

	/**
	 * Core 01.12c (bug report 01.12 #1, "the bots throw the loot on the ground"): the share of the bag's slots (%) from which the bag is
	 * unloaded now - the town trip does not wait for the hourly pause (AiTrip), the outgrown gear does not wait for its Market lot in it.
	 */
	static final int UNLOAD_PCT = 80;

	/**
	 * The stacks the core counts against the bag's limit (PlayerInventory#getNonQuestSize - every stack of the bag, the worn ones too;
	 * PlayerInventory#validateCapacity: stacks + new slots <= Player#getInventoryLimit).
	 */
	static int stacks(Player p)
	{
		return p.getInventory().getNonQuestSize();
	}

	/**
	 * Core 03.12 (user quiz 03.12: "keep at least 20 free slots: short of them the bot does not spoil and does not pick up, it goes to unload
	 * at once"): the free slots the bag always keeps - the core drops every new stack of a full bag on the ground (Player#addItem: the sweep,
	 * a quest reward, a craft).
	 */
	static final int RESERVE = 20;

	/** Core 03.12: fewer than {@value #RESERVE} free slots - no spoil, no pick-up (AiHunt, AiReflex), the unload now ({@link #mustUnload}). */
	static boolean lowRoom(Player p)
	{
		return freeSlots(p) < RESERVE;
	}

	/** Core 01.12c: the bag holds {@value #UNLOAD_PCT} % of its slots or more. Core 03.12: or fewer than {@value #RESERVE} slots are free. */
	static boolean mustUnload(int stacks, int limit)
	{
		return ((stacks * 100L) >= ((long) limit * UNLOAD_PCT)) || ((limit - stacks) < RESERVE);
	}

	// ---------------------------------------------------------------- Core 03.12: the dear items (never to a merchant)

	/** The item ids the user marked dear (the map's tab «Дорогие», {@code data\aibots\keep_items.json}): never sold to a merchant. */
	static final Path KEEP_FILE = Path.of("data", "aibots", "keep_items.json");
	private static volatile Set<Integer> _keep = Set.of();
	private static volatile long _keepMtime = -1;
	private static volatile long _keepChecked;

	/** The dear item ids (the file read again when it changed, at most every 10 s). */
	static Set<Integer> keepIds()
	{
		final long now = System.currentTimeMillis();
		if ((now - _keepChecked) > 10_000)
		{
			_keepChecked = now;
			try
			{
				final long m = Files.exists(KEEP_FILE) ? Files.getLastModifiedTime(KEEP_FILE).toMillis() : 0;
				if (m != _keepMtime)
				{
					_keepMtime = m;
					_keep = m == 0 ? Set.of() : parseIds(Files.readString(KEEP_FILE, StandardCharsets.UTF_8));
				}
			}
			catch (Exception e)
			{
				java.util.logging.Logger.getLogger(AiBag.class.getName()).warning("AiBag: cannot read " + KEEP_FILE + ": " + e.getMessage());
			}
		}
		return _keep;
	}

	/** Core 03.12: the user marked the item dear - the Market, the warehouse, never a merchant. */
	static boolean expensive(int itemId)
	{
		return keepIds().contains(itemId);
	}

	/** Pure: the item ids of a text - every number in it ("57, 1234;5678" -> 57, 1234, 5678), 1 and up. */
	static Set<Integer> parseIds(String text)
	{
		final Set<Integer> out = new java.util.TreeSet<>();
		final java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d{1,6}").matcher(text == null ? "" : text);
		while (m.find())
		{
			final int id = Integer.parseInt(m.group());
			if (id > 0)
			{
				out.add(id);
			}
		}
		return out;
	}

	/** The map's tab: {@code {"ids":[...],"items":[{"id":N,"name":"..."}]}}. */
	static String keepJson()
	{
		final StringBuilder sb = new StringBuilder("{\"ids\":[");
		final StringBuilder items = new StringBuilder();
		boolean first = true;
		for (int id : new java.util.TreeSet<>(keepIds()))
		{
			final ItemTemplate t = ItemData.getInstance().getTemplate(id);
			sb.append(first ? "" : ",").append(id);
			items.append(first ? "" : ",").append("{\"id\":").append(id).append(",\"name\":").append(AiLlm.jsonString(t == null ? "? (нет такого предмета)" : t.getName())).append('}');
			first = false;
		}
		return sb.append("],\"items\":[").append(items).append("]}").toString();
	}

	/** The map's tab saves the list ({@code {"ids":"57, 1234"}}): written at once, the bots take it within 10 s. */
	static String saveKeep(Object body)
	{
		final Object ids = body instanceof Map<?, ?> m ? m.get("ids") : null;
		final Set<Integer> set = parseIds(ids == null ? "" : String.valueOf(ids));
		try
		{
			Files.createDirectories(KEEP_FILE.getParent());
			final StringBuilder sb = new StringBuilder("{\"ids\": [");
			boolean first = true;
			for (int id : set)
			{
				sb.append(first ? "" : ", ").append(id);
				first = false;
			}
			Files.writeString(KEEP_FILE, sb.append("]}\n").toString(), StandardCharsets.UTF_8);
		}
		catch (Exception e)
		{
			return "{\"error\":" + AiLlm.jsonString("cannot write " + KEEP_FILE + ": " + e.getMessage()) + "}";
		}
		_keep = Set.copyOf(set);
		_keepMtime = -1;
		_keepChecked = 0;
		return keepJson();
	}

	/**
	 * Core 03.12 (user quiz 03.12: "the resources with no room in the warehouse and not needed for its craft - to the merchant, but not the
	 * parts and recipes of B / A / S"): a STORE item that goes to the merchant once the warehouse has no slot for it - not a dear one
	 * ({@link #expensive}), not one of the bot's goals ({@code wish}); a part / recipe only below B and not top (AiBrain.cheapGood, Core 16.11),
	 * a resource (material, ore, crystal, gem) when not top. ADR-0078 (owner quiz 17.12): a recipe nobody needs is SELL already (AiBrain.use -
	 * AiMarket.toMerchant); a recipe waiting for its own Market lot never (AiSocial.sortBag passes {@code false} for it); a shot recipe not for a full
	 * warehouse - only after its time on the Market (AiMarket.toMerchant with the owner, AiSocial.sortBag).
	 */
	static boolean npcWhenFull(int itemId, Set<Integer> wish)
	{
		if (expensive(itemId) || wish.contains(itemId))
		{
			return false;
		}
		final AiData.Good good = AiData.getGood(itemId);
		if (good == null)
		{
			return false;
		}
		return ("part".equals(good.cls()) || "recipe".equals(good.cls())) ? AiBrain.cheapGood(itemId) : !good.top();
	}

	/**
	 * Core 01.12c: the bag's unload goes now (no hourly pause of own trips) - {@link #mustUnload}, unless the last trip could not bring the
	 * bag below it (only kept items) and its retry time ({@code retryUntil}, AiTrip FULL_RETRY_MS after that trip) is not over yet.
	 */
	static boolean unloadNow(int stacks, int limit, long now, long retryUntil)
	{
		return mustUnload(stacks, limit) && (now >= retryUntil);
	}

	/**
	 * Core 01.12c: the new slots an item takes in the bag - a stackable one already there none (the core adds to its stack and never drops
	 * it, Player#addItem: lastChange MODIFIED), a new stack one, a not stackable item one a piece.
	 */
	static int newSlots(boolean stackable, boolean inBag, int count)
	{
		if (stackable)
		{
			return inBag ? 0 : 1;
		}
		return Math.max(1, count);
	}

	/**
	 * Core 01.12c: the item fits without the core dropping it - Player#addItem drops a new stack / a not stackable item when the bag has more
	 * stacks than its limit after the add (PlayerInventory#validateCapacity(0, ...)). {@code freed} - the stacks the same operation takes out of
	 * the bag first (the item crystallized, the coupon exchanged, the crop sold).
	 */
	static boolean roomFor(int newSlots, int stacks, int limit, int freed)
	{
		return (newSlots == 0) || (((stacks - freed) + newSlots) <= limit);
	}

	/** The new slots {@code count} of the item take in this bag now. */
	static int newSlots(Player p, int itemId, int count)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		final boolean stackable = (t != null) && t.isStackable();
		return newSlots(stackable, stackable && (p.getInventory().getItemByItemId(itemId) != null), count);
	}

	/** The new slots a list of items (item id -> count) takes in this bag now. */
	static int newSlots(Player p, Map<Integer, Integer> items)
	{
		int n = 0;
		for (Map.Entry<Integer, Integer> e : items.entrySet())
		{
			n += newSlots(p, e.getKey(), e.getValue());
		}
		return n;
	}

	/** Core 01.12c: one more of the item fits the bag now. */
	static boolean roomFor(Player p, int itemId)
	{
		return roomFor(p, itemId, 1, 0, null);
	}

	/**
	 * Core 01.12c: {@code count} of the item fit the bag now ({@code freed} stacks taken out by the same operation first). No room and
	 * {@code what} given - the debug line of the postponed item.
	 */
	static boolean roomFor(Player p, int itemId, int count, int freed, String what)
	{
		final int stacks = stacks(p);
		final int limit = p.getInventoryLimit();
		if (roomFor(newSlots(p, itemId, count), stacks, limit, freed))
		{
			return true;
		}
		if ((what != null) && AiDebugLog.on(p.getName()))
		{
			final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
			AiDebugLog.log(p.getName(), "WH", "BAG no slot for " + (t == null ? "item " + itemId : t.getName()) + " (" + what + ") - postponed, bag " + stacks + "/" + limit);
		}
		return false;
	}

	/**
	 * Core 01.12c: an item out of the warehouse (ItemContainer#transferItem never drops, it fills the bag over its limit - every later new
	 * stack is dropped then). What is spent at once on this trip (the craft's materials, the adena) needs a real slot only; anything else is
	 * not taken when the bag would hold {@value #UNLOAD_PCT} % of its slots after it.
	 */
	static boolean roomToTake(int newSlots, int stacks, int limit, boolean spendNow)
	{
		if (newSlots == 0)
		{
			return true;
		}
		return roomFor(newSlots, stacks, limit, 0) && (spendNow || !mustUnload(stacks + newSlots, limit));
	}

	/** Core 01.12c: {@link #roomToTake} for this bag; no room - the debug line of the postponed withdrawal. */
	static boolean roomToTake(Player p, int itemId, int count, boolean spendNow)
	{
		final int stacks = stacks(p);
		final int limit = p.getInventoryLimit();
		if (roomToTake(newSlots(p, itemId, count), stacks, limit, spendNow))
		{
			return true;
		}
		if (AiDebugLog.on(p.getName()))
		{
			final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
			AiDebugLog.log(p.getName(), "WH", "BAG no slot for " + (t == null ? "item " + itemId : t.getName()) + " (warehouse withdrawal" + (spendNow ? ", spent at once" : ", kept under " + UNLOAD_PCT + "%") + ") - postponed, bag " + stacks + "/" + limit);
		}
		return false;
	}

	/** Core 01.12c: all the items (item id -> count) fit the bag together; no room - one debug line of the postponed items. */
	static boolean roomForAll(Player p, Map<Integer, Integer> items, String what)
	{
		final int stacks = stacks(p);
		final int limit = p.getInventoryLimit();
		final int need = newSlots(p, items);
		if (roomFor(need, stacks, limit, 0))
		{
			return true;
		}
		if (AiDebugLog.on(p.getName()))
		{
			final List<String> names = new ArrayList<>();
			for (int id : items.keySet())
			{
				final ItemTemplate t = ItemData.getInstance().getTemplate(id);
				names.add(t == null ? "item " + id : t.getName());
			}
			AiDebugLog.log(p.getName(), "WH", "BAG no slot for " + String.join(", ", names) + " (" + what + ", " + need + " new slots) - postponed, bag " + stacks + "/" + limit);
		}
		return false;
	}

	/**
	 * Core 01.12c: outgrown gear waits in the bag for its Market lot (AiBazaarBot.holdForMarket) only while the bag has room
	 * ({@link #ROOM_HOLD} free slots, or its lot is up) and is not to be unloaded ({@link #mustUnload}) - then it goes to the merchant.
	 */
	static boolean mayHold(boolean roomy, boolean listed, boolean unloading)
	{
		return !unloading && (roomy || listed);
	}

	/**
	 * Core 01.12c (the user's quiz 01.12, bug #1: "junk to the merchant, resources and the good ones to the warehouse; the warehouse full -
	 * the cheap ones to the merchant, the good ones to the Market; what nobody takes stays"): where an item of the bag goes when the bag is
	 * unloaded (AiSocial.sortBag, the town trip's SHOP and WAREHOUSE_IN steps):
	 * <ul>
	 * <li>SELL - the merchant (ADR-0078: a recipe nobody needs too); one it will not buy - the warehouse while it has a slot for it, else it
	 * stays (Core 08.11);</li>
	 * <li>STORE - a cheap part / recipe (AiBrain.cheapGood) the merchant once the warehouse is (nearly) full (Core 16.11); the rest the
	 * warehouse while it has a slot for it, else it stays;</li>
	 * <li>TRADE - the warehouse while it has a slot, else it stays in the bag for the Market (AiBazaarBot lists the bag's TRADE gear);</li>
	 * <li>KEEP - stays.</li>
	 * </ul>
	 * @param sellable a merchant buys it (not a quest item, sellable)
	 * @param depositable the warehouse takes it
	 * @param whRoom the warehouse has a slot for it (it adds to a stack there, or a free slot is left after this pass's other items)
	 * @param whFull the warehouse is nearly full (AiSocial WH_FREE_SLOTS) - for a new stack of it
	 * @param cheap AiBrain.cheapGood
	 */
	static AiBrain.Use unloadTo(AiBrain.Use use, boolean sellable, boolean depositable, boolean whRoom, boolean whFull, boolean cheap)
	{
		switch (use)
		{
			case SELL:
			{
				return sellable ? AiBrain.Use.SELL : (depositable && whRoom) ? AiBrain.Use.STORE : AiBrain.Use.KEEP;
			}
			case STORE:
			{
				if (cheap && whFull && sellable)
				{
					return AiBrain.Use.SELL;
				}
				return depositable && whRoom ? AiBrain.Use.STORE : AiBrain.Use.KEEP;
			}
			default:
			{
				return use;
			}
		}
	}

	static boolean isLifeStone(int itemId)
	{
		return (itemId >= STONE_FIRST) && (itemId <= STONE_LAST);
	}

	/** Life stone grade: 0 normal, 1 mid, 2 high, 3 top. */
	static int stoneGrade(int itemId)
	{
		return (itemId - STONE_FIRST) / 10;
	}

	/** Life stone level 0-9 (the generator's level). */
	static int stoneLevel(int itemId)
	{
		return (itemId - STONE_FIRST) % 10;
	}

	/** The player level a life stone needs. */
	static int stonePlayerLevel(int itemId)
	{
		return STONE_PLAYER_LEVEL[stoneLevel(itemId)];
	}

	/** Grade first, then level: the better stone for the bot's own weapon. */
	static int stoneRank(int itemId)
	{
		return (stoneGrade(itemId) * 100) + stoneLevel(itemId);
	}

	static boolean isSkillBook(ItemTemplate t)
	{
		if ((t == null) || isClanEgg(t.getId()))
		{
			return false;
		}
		final String name = t.getName();
		for (String p : BOOK_PREFIXES)
		{
			if (name.startsWith(p))
			{
				return true;
			}
		}
		return false;
	}

	/** The clan skill items (pledgeSkillTree.xml, AiClanCore.EGGS). */
	static boolean isClanEgg(int itemId)
	{
		for (int e : AiClanCore.EGGS)
		{
			if (e == itemId)
			{
				return true;
			}
		}
		return false;
	}

	/** Grade of a shot / arrow of the tables above (-1 = not one of them). */
	private static int gradeIn(int[] table, int itemId)
	{
		for (int i = 0; i < table.length; i++)
		{
			if (table[i] == itemId)
			{
				return i;
			}
		}
		return -1;
	}

	/**
	 * A consumable of a grade the bot no longer uses: shots and spiritshots below the grade of its worn weapon, arrows below the grade of
	 * its bow (all arrows without a bow), the beginner shots once the weapon is graded. Nothing while no weapon is worn (a broken one - the
	 * old grade may be needed again).
	 */
	static boolean obsolete(Context c, int itemId)
	{
		if (!c.weapon())
		{
			return false;
		}
		if ((itemId == BEGINNER_SOULSHOT) || (itemId == BEGINNER_SPIRITSHOT))
		{
			return c.weaponGrade() > 0;
		}
		final int arrow = gradeIn(ARROWS, itemId);
		if (arrow >= 0)
		{
			return !c.bow() || (arrow < c.weaponGrade());
		}
		for (int[] table : new int[][]
		{
			SOULSHOTS,
			SPIRITSHOTS,
			BLESSED_SPIRITSHOTS
		})
		{
			final int g = gradeIn(table, itemId);
			if (g >= 0)
			{
				return g < c.weaponGrade();
			}
		}
		return false;
	}

	/**
	 * The pass over the bag (and the warehouse for the Market caps): the life stones the bot keeps for its own weapon
	 * ({@link #KEEP_STONES} of the best it may use, while its weapon can take a useful skill), the ones for the Market (the dearest
	 * {@link #MARKET_STONES} of the rest, counting those in the warehouse already), the enchant scrolls it reads now (a worn piece takes
	 * them) and the ones for the Market ({@link #MARKET_SCROLLS}).
	 */
	static Context context(Player p, AiBrain.Profile profile, boolean whFull)
	{
		final Item w = AiSocial.fightWeapon(p); // ADR-0107: a Shadow weapon taken off in town is still the bot's weapon - its shots are not old.
		final int weaponGrade = AiSocial.weaponGrade(p);
		final boolean bow = (w != null) && AiSocial.hasBow(p);
		final boolean leader = (p.getClan() != null) && (p.getClan().getLeaderId() == p.getObjectId());
		final Set<Integer> keepStones = new HashSet<>();
		final Set<Integer> marketStones = new HashSet<>();
		final Set<Integer> usable = new HashSet<>();
		final Set<Integer> marketScrolls = new HashSet<>();
		final List<Item> stones = new ArrayList<>();
		final List<Item> scrolls = new ArrayList<>();
		for (Item it : p.getInventory().getItems())
		{
			if (it.isEquipped())
			{
				continue;
			}
			if (isLifeStone(it.getId()))
			{
				stones.add(it);
			}
			else if (AiBazaarBot.isEnchantScroll(it.getTemplate()))
			{
				if (AiEnchant.usableScroll(p, it))
				{
					usable.add(it.getObjectId());
				}
				else
				{
					scrolls.add(it);
				}
			}
		}
		// Life stones: the best usable ones for the weapon first.
		if (AiEnchant.wantsStone(p))
		{
			stones.sort(Comparator.comparingInt((Item it) -> stoneRank(it.getId())).reversed());
			for (Item it : stones)
			{
				if ((keepStones.size() < KEEP_STONES) && (stonePlayerLevel(it.getId()) <= p.getLevel()))
				{
					keepStones.add(it.getObjectId());
				}
			}
		}
		int stonesInWh = 0;
		int scrollsInWh = 0;
		for (Item it : p.getWarehouse().getItems())
		{
			stonesInWh += isLifeStone(it.getId()) ? it.getCount() : 0;
			scrollsInWh += AiBazaarBot.isEnchantScroll(it.getTemplate()) ? it.getCount() : 0;
		}
		final Comparator<Item> dearest = Comparator.comparingLong((Item it) -> it.getTemplate().getReferencePrice()).reversed();
		stones.sort(dearest);
		int room = MARKET_STONES - stonesInWh;
		for (Item it : stones)
		{
			if (!keepStones.contains(it.getObjectId()) && (room > 0))
			{
				marketStones.add(it.getObjectId());
				room--;
			}
		}
		scrolls.sort(dearest);
		room = MARKET_SCROLLS - scrollsInWh;
		for (Item it : scrolls)
		{
			if (room > 0)
			{
				marketScrolls.add(it.getObjectId());
				room--;
			}
		}
		return new Context(p, weaponGrade, w != null, bow, (profile != null) && profile.mage(), leader, whFull, keepStones, marketStones, usable, marketScrolls);
	}

	/**
	 * Core 28.11b: the use of an item AiBrain.use keeps (an item the KB does not know, a bag supply) and that is not gear nor a goal item:
	 * <ul>
	 * <li>quest items - KEEP (the core does not count them in the bag's limit);</li>
	 * <li>ADR-0058: the manor (AiManor.bagUse) - the needed seeds, one Harvester, the crops KEEP; a spare seed TRADE; an extra Harvester
	 * SELL;</li>
	 * <li>life stones - KEEP for the own weapon ({@link Context#keepStones}), TRADE for the Market ({@link Context#marketStones}), the
	 * rest SELL;</li>
	 * <li>enchant scrolls - KEEP when a worn piece takes them (AiEnchant reads them), STORE for the Market (it lists the warehouse's
	 * scrolls), the rest SELL;</li>
	 * <li>ADR-0107: an exchange coupon whose weapon the bot needs - KEEP;</li>
	 * <li>spellbooks - SELL; clan eggs - KEEP for a clan leader (his clan's skills), TRADE for the others; Lunargent - 5 KEEP, the rest
	 * TRADE; Moonstone Shard - TRADE;</li>
	 * <li>shots / arrows of an old grade - SELL;</li>
	 * <li>the bag supplies of the bot's grade - KEEP;</li>
	 * <li>anything else unknown - STORE (the warehouse), SELL when the warehouse is full or takes nothing, KEEP when nobody takes it.</li>
	 * </ul>
	 */
	static AiBrain.Use refine(Context c, Item item, boolean supply)
	{
		final int id = item.getId();
		if (item.isQuestItem())
		{
			return AiBrain.Use.KEEP;
		}
		// ADR-0058 (owner quiz 13.12, run 12.12: 221 Harvesters and ~20 000 seeds bought again - all of them went to the warehouse as
		// unknown): the manor's tools stay in the bag - the needed seeds, one Harvester, the crops; a spare seed waits for the Market
		// (TRADE, like a Moonstone Shard), an extra Harvester goes to the merchant (AiManor.bagUse).
		if ((c.player() != null) && AiManor.isManorItem(id))
		{
			return AiManor.bagUse(c.player(), item);
		}
		// ADR-0107 (run 24.12: 502 bots stored their 15 class change coupons as unknown, nobody took them back): a coupon whose weapon the bot
		// needs waits in the bag for the COUPON step; one of no use goes to the warehouse below, as before.
		if ((c.player() != null) && (AiSocial.couponProduct(c.player(), id) != 0))
		{
			return AiBrain.Use.KEEP;
		}
		if (isLifeStone(id))
		{
			return c.keepStones().contains(item.getObjectId()) ? AiBrain.Use.KEEP : c.marketStones().contains(item.getObjectId()) ? AiBrain.Use.TRADE : AiBrain.Use.SELL;
		}
		if (AiBazaarBot.isEnchantScroll(item.getTemplate()))
		{
			return c.usableScrolls().contains(item.getObjectId()) ? AiBrain.Use.KEEP : c.marketScrolls().contains(item.getObjectId()) && !c.whFull() ? AiBrain.Use.STORE : AiBrain.Use.SELL;
		}
		if (isClanEgg(id))
		{
			return c.leader() ? AiBrain.Use.KEEP : AiBrain.Use.TRADE;
		}
		if (id == LUNARGENT)
		{
			return item.getCount() <= LUNARGENT_KEEP ? AiBrain.Use.KEEP : AiBrain.Use.TRADE;
		}
		if (id == MOONSTONE_SHARD)
		{
			return AiBrain.Use.TRADE;
		}
		if (isSkillBook(item.getTemplate()))
		{
			return AiBrain.Use.SELL;
		}
		if (obsolete(c, id))
		{
			return AiBrain.Use.SELL;
		}
		if (supply)
		{
			return AiBrain.Use.KEEP; // A bag supply of the bot's grade (AiBrain.BAG_SUPPLIES): potions, shots, scrolls of escape, ore...
		}
		if (item.isDepositable(true) && !c.whFull())
		{
			return AiBrain.Use.STORE;
		}
		return item.isSellable() ? AiBrain.Use.SELL : AiBrain.Use.KEEP;
	}

	/** An obsolete consumable nobody takes (the beginner shots: not sellable, not depositable) - destroyed on a trip (AiSocial.trash). */
	static boolean trash(Context c, Item item)
	{
		return !item.isEquipped() && !item.isQuestItem() && obsolete(c, item.getId()) && !item.isSellable() && !item.isDepositable(true);
	}

	/**
	 * The goods of this bot for the Market that the KB does not price (AiBazaarBot.list): life stones not kept for the weapon, clan eggs
	 * (not of a clan leader), Lunargent above {@link #LUNARGENT_KEEP}, Moonstone Shards - item id -> count of the bag and the warehouse.
	 */
	static Map<Integer, Integer> marketGoods(Player p, AiBrain.Profile profile)
	{
		final Context c = context(p, profile, false);
		final Map<Integer, Integer> out = new HashMap<>();
		for (Item it : p.getInventory().getItems())
		{
			if (it.isEquipped() || !it.isTradeable())
			{
				continue;
			}
			final int id = it.getId();
			if ((isLifeStone(id) && c.marketStones().contains(it.getObjectId())) || (isClanEgg(id) && !c.leader()) || (id == MOONSTONE_SHARD))
			{
				out.merge(id, (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
			else if ((id == LUNARGENT) && (it.getCount() > LUNARGENT_KEEP))
			{
				out.merge(id, it.getCount() - LUNARGENT_KEEP, Integer::sum);
			}
		}
		for (Item it : p.getWarehouse().getItems())
		{
			final int id = it.getId();
			if (it.isTradeable() && (isLifeStone(id) || (isClanEgg(id) && !c.leader()) || (id == MOONSTONE_SHARD) || (id == LUNARGENT)))
			{
				out.merge(id, (int) Math.min(Integer.MAX_VALUE, it.getCount()), Integer::sum);
			}
		}
		return out;
	}

	/** One of the goods {@link #marketGoods} lists (the Market prices it by the item's reference price, AiBazaarBot.value). */
	static boolean marketGood(int itemId)
	{
		return isLifeStone(itemId) || isClanEgg(itemId) || (itemId == LUNARGENT) || (itemId == MOONSTONE_SHARD);
	}
}
