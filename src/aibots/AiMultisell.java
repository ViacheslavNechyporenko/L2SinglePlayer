/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11: "the bots use the Merchant / Blacksmith of Mammon fully - unseal the gear, use everything they offer"): a
 * multisell exchange of a bot the way a player's client does it - the NPC opens the list (MultisellData.separateAndSend, like the
 * "multisell" / "exc_multisell" bypass), the bot picks a line, the server takes the ingredients and gives the products like the core's
 * MultiSellChoose (a bot has no client to send that packet).
 * Owner report 11.12 (quiz 11.12): also the live GM shop price index ({@code gmPrice}) - the Market caps the bots' prices under it.
 * ADR-0076 (owner quiz 16.12: "the Luxury Shop - yes, and buy the missing crystals"): also the price and the exchange of a Luxury Shop piece.
 * Body file (CLAUDE.md 2.3): core calls allowed - multisell data, inventory.
 */
package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.multisell.Entry;
import org.l2jmobius.gameserver.mechanics.multisell.Ingredient;
import org.l2jmobius.gameserver.mechanics.multisell.ListContainer;
import org.l2jmobius.gameserver.mechanics.multisell.PreparedListContainer;

/**
 * {@link #open} shows the list to the bot (the NPC must allow it, the bot stands next to it), {@link #choose} exchanges one line once:
 * the same checks as MultiSellChoose - the NPC of the list, the distance, the ingredients (special ones like clan reputation through
 * MultisellData), a free slot; the main weapon / armor ingredient of an "exc" list keeps its enchant on the product (maintainEnchantment),
 * equipped items are never taken.
 */
final class AiMultisell
{
	private static final Logger LOGGER = Logger.getLogger(AiMultisell.class.getName());

	/** The adena item id (the core's PreparedEntry.ADENA_ID, MultisellData.parseEntry: {@code ingredient.getItemId() == 57}). */
	private static final int ADENA = 57;
	/** Owner report 11.12 (quiz 11.12): the live GM shop price index is built again when older than this (ms); {@link #dropGmPrices} at once. */
	private static final long GM_PRICES_TTL_MS = 5 * 60_000L;
	private static final Object GM_LOCK = new Object();
	/** Item id -> adena a piece in the GM shop; {@code null} = not built yet / dropped. */
	private static volatile Map<Integer, Long> _gmPrices;
	private static volatile long _gmPricesAt;
	private static volatile boolean _gmWarned;

	private AiMultisell()
	{
	}

	// ---------------------------------------------------------------- the live GM shop prices

	/** One ingredient or product of a multisell line for the price index (no core classes - the harness builds them by hand). */
	record GmPart(int id, long count, int enchant)
	{
	}

	/** One multisell line: what is paid (tax-base adena left out) and what is given. */
	record GmEntry(List<GmPart> ingredients, List<GmPart> products)
	{
	}

	/** One multisell list: {@code gmShop} = the list names the GM shop NPC among its {@code <npcs>}. */
	record GmList(int listId, boolean gmShop, List<GmEntry> entries)
	{
	}

	/**
	 * Owner report 11.12 (quiz 11.12: "the bots sell cheaper than the GM shop - by what the GM shop really has, every owner fills it on
	 * his server"): adena a piece the GM shop ({@link AiBrain#GM_SHOP_NPC}) sells this item for right now, read from the server's loaded
	 * multisells; -1 = the GM shop does not sell it for adena (0 is a legal price - a free line). Cached {@value #GM_PRICES_TTL_MS} ms.
	 * T1 (owner 14.12): while the GM shop is closed - the price of the Luxury Shop (AiTraders.price), -1 for an item it does not sell.
	 */
	static long gmPrice(int itemId)
	{
		if (!AiGmShop.open())
		{
			return AiTraders.price(itemId); // G1a / T1 (owner 14.12): the GM shop is closed - the cap is the Luxury Shop's price, -1 for what it does not sell.
		}
		if (AiGmStock.custom())
		{
			return AiGmStock.price(AiGmStock.stock(), itemId); // ADR-1002: the owner's stock is the truth - what anybody can buy for adena.
		}
		Map<Integer, Long> index = _gmPrices;
		if ((index == null) || ((System.currentTimeMillis() - _gmPricesAt) > GM_PRICES_TTL_MS))
		{
			index = buildGmPrices();
		}
		final Long price = index.get(itemId);
		return price == null ? -1 : price;
	}

	/** ADR-1002: item id - adena a piece of every line the GM shop's loaded multisells sell for adena (the first stock of the page "GM shop"). */
	static Map<Integer, Long> gmListPrices()
	{
		return buildGmPrices();
	}

	/** Owner report 11.12 (quiz 11.12): forget the GM shop price index - the next {@link #gmPrice} reads the multisells again (//aibot reload). */
	static void dropGmPrices()
	{
		_gmPrices = null;
	}

	/**
	 * Owner report 11.12 (quiz 11.12): the price index from multisell lists - only the lists of the GM shop (a list without {@code <npcs>}
	 * is "for everyone", not the GM shop's), only the lines with exactly one ingredient - adena - and exactly one product (a real item,
	 * id &gt; 0, not adena, enchant 0): a piece = adena / count rounded up; the cheapest line of an item wins.
	 */
	static Map<Integer, Long> gmPriceIndex(Collection<GmList> lists)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (GmList list : lists)
		{
			if ((list == null) || !list.gmShop())
			{
				continue;
			}
			for (GmEntry e : list.entries())
			{
				if ((e.ingredients().size() != 1) || (e.products().size() != 1))
				{
					continue;
				}
				final GmPart pay = e.ingredients().get(0);
				final GmPart got = e.products().get(0);
				if ((pay.id() != ADENA) || (pay.count() < 0) || (got.id() <= 0) || (got.id() == ADENA) || (got.count() <= 0) || (got.enchant() != 0))
				{
					continue;
				}
				final long unit = (pay.count() + got.count() - 1) / got.count();
				out.merge(got.id(), unit, Math::min);
			}
		}
		return out;
	}

	/**
	 * Reads the loaded lists of the core (MultisellData keeps them in its private map {@code _entries} - no public listing, so by
	 * reflection). Prices: the counts as loaded (GeneralConfig.CORRECT_PRICES is already applied by the parser); a tax ingredient is left
	 * out - it is paid only as the castle tax (applyTaxes, a castle with an owner), the price is the one a player pays without a castle
	 * tax; useRate is not used by the core at a purchase. No field / an error: one warning, an empty index (no cap - as before).
	 */
	private static Map<Integer, Long> buildGmPrices()
	{
		synchronized (GM_LOCK)
		{
			final long now = System.currentTimeMillis();
			final Map<Integer, Long> cached = _gmPrices;
			if ((cached != null) && ((now - _gmPricesAt) <= GM_PRICES_TTL_MS))
			{
				return cached;
			}
			Map<Integer, Long> index = Map.of();
			try
			{
				final Field f = MultisellData.class.getDeclaredField("_entries");
				f.setAccessible(true);
				final Object raw = f.get(MultisellData.getInstance());
				if (raw instanceof Map<?, ?> map)
				{
					final List<GmList> lists = new ArrayList<>();
					for (Object o : map.values())
					{
						if (o instanceof ListContainer list)
						{
							lists.add(gmList(list));
						}
					}
					index = gmPriceIndex(lists);
				}
				else if (!_gmWarned)
				{
					_gmWarned = true;
					LOGGER.warning("AiMultisell: MultisellData._entries is not a map - no GM shop price cap on the Market.");
				}
			}
			catch (Exception e)
			{
				if (!_gmWarned)
				{
					_gmWarned = true;
					LOGGER.warning("AiMultisell: cannot read the GM shop multisells (" + e + ") - no GM shop price cap on the Market.");
				}
			}
			_gmPrices = index;
			_gmPricesAt = now;
			return index;
		}
	}

	/** A core list as plain records; the lines only for a list of the GM shop. */
	private static GmList gmList(ListContainer list)
	{
		final boolean gmShop = list.isNpcAllowed(AiBrain.GM_SHOP_NPC);
		final List<GmEntry> entries = new ArrayList<>();
		if (gmShop)
		{
			for (Entry e : list.getEntries())
			{
				final List<GmPart> pay = new ArrayList<>();
				for (Ingredient i : e.getIngredients())
				{
					if (!i.isTaxIngredient())
					{
						pay.add(new GmPart(i.getItemId(), i.getItemCount(), i.getEnchantLevel()));
					}
				}
				final List<GmPart> got = new ArrayList<>();
				for (Ingredient p : e.getProducts())
				{
					got.add(new GmPart(p.getItemId(), p.getItemCount(), p.getEnchantLevel()));
				}
				entries.add(new GmEntry(pay, got));
			}
		}
		return new GmList(list.getListId(), gmShop, entries);
	}

	// ---------------------------------------------------------------- the Luxury Shop (ADR-0076)

	/** ADR-0076: hours of its pet's crystals (AiSupply.Use.perHour) a summoner keeps out of an exchange. */
	static final double PET_HOURS = 4;

	/** ADR-0076: pieces of the crystal kept for the bot's pet / skills ({@code reagents} - AiSocial.reagents); 0 - it burns none. */
	static int luxuryReserve(int crystal, Map<Integer, AiSupply.Use> reagents)
	{
		final AiSupply.Use use = reagents.get(crystal);
		return use == null ? 0 : (int) Math.ceil(use.perHour() * PET_HOURS);
	}

	/** ADR-0076 (second pass, "leave the craft as it is"): the D / C crystals of the bot's craft plan (AiBrain.Wish.plan), id -> count. */
	static Map<Integer, Integer> craftCrystals(Map<Integer, Integer> plan)
	{
		final Map<Integer, Integer> out = new HashMap<>(plan);
		out.keySet().retainAll(List.of(AiPet.CRYSTAL_D, AiPet.CRYSTAL_C));
		return out;
	}

	/**
	 * ADR-0076 (second pass), the one rule (pure): the bot's crystals that do not pay for this piece, crystal id -> count - the stock of the pet /
	 * skills, the shot kit of the trip and the craft plan; for a weapon not the craft plan ("the weapon first" - else its price and the craft goal
	 * would swing each other).
	 * @param craft {@link #craftCrystals}
	 * @param kit AiShotKit.Kit.crystals
	 */
	static Map<Integer, Integer> crystalsKept(AiKb.LuxuryGood good, Map<Integer, AiSupply.Use> reagents, Map<Integer, Integer> craft, Map<Integer, Integer> kit)
	{
		final boolean weapon = AiData.getGear(good.itemId()).slot().equals("weapon");
		final Map<Integer, Integer> out = new HashMap<>();
		for (int id : good.pay().keySet())
		{
			out.put(id, luxuryReserve(id, reagents) + (weapon ? 0 : craft.getOrDefault(id, 0)) + kit.getOrDefault(id, 0));
		}
		return out;
	}

	/**
	 * ADR-0076 (pure): what comes out of the warehouse for the exchange, crystal id -> count - the bag then has the bot's own part of the price and
	 * {@code bagKept} (the pet's stock and the shot kit; the craft plan's crystals stay where they are).
	 * @param lack {@link #luxuryMissing}
	 */
	static Map<Integer, Integer> luxuryTake(AiKb.LuxuryGood good, IntUnaryOperator bag, IntUnaryOperator stored, Map<Integer, Integer> bagKept, Map<Integer, Integer> lack)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		good.pay().forEach((id, count) ->
		{
			final int n = Math.min(stored.applyAsInt(id), (count + bagKept.getOrDefault(id, 0)) - lack.getOrDefault(id, 0) - bag.applyAsInt(id));
			if (n > 0)
			{
				out.put(id, n);
			}
		});
		return out;
	}

	/**
	 * ADR-0076 (pure): the crystals the bot lacks for the piece, crystal id -> count; empty - all its own.
	 * @param held pieces of a crystal in the bag + the warehouse
	 * @param kept {@link #crystalsKept}
	 */
	static Map<Integer, Integer> luxuryMissing(AiKb.LuxuryGood good, IntUnaryOperator held, Map<Integer, Integer> kept)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		good.pay().forEach((id, count) ->
		{
			final int lack = count - Math.max(0, held.applyAsInt(id) - kept.getOrDefault(id, 0));
			if (lack > 0)
			{
				out.put(id, lack);
			}
		});
		return out;
	}

	/** ADR-0076: adena for these crystals at the counter (AiTraders.counterPrice; 0 for none), AiGearDeal.NO_PRICE - one of them is not sold now. */
	static long luxuryCost(Map<Integer, Integer> crystals)
	{
		long sum = 0;
		for (Map.Entry<Integer, Integer> e : crystals.entrySet())
		{
			final int unit = AiTraders.counterPrice(e.getKey());
			if (unit < 0)
			{
				return AiGearDeal.NO_PRICE;
			}
			sum += (long) unit * e.getValue();
		}
		return sum;
	}

	/**
	 * ADR-0076: what a piece of the Luxury Shop costs this bot - adena for the crystals it lacks, 0 - all of them are its own;
	 * AiGearDeal.NO_PRICE - not in the Luxury Shop, a missing crystal is not sold, or the bot left the shop out (Snapshot.luxuryOff).
	 */
	static long luxuryPrice(int itemId, AiBrain.Snapshot s)
	{
		final AiKb.LuxuryGood good = s.luxuryOff() ? null : AiKb.luxury(itemId);
		return good == null ? AiGearDeal.NO_PRICE : luxuryCost(luxuryMissing(good, s::have, crystalsKept(good, s.reagents(), s.craftCrystals(), Map.of())));
	}

	/** ADR-0076: the exchange at the Luxury Shop's NPC (the bot stands next to it, the crystals are in the bag). @return the piece is in the bag */
	static boolean luxuryExchange(Player me, Npc npc, AiKb.LuxuryGood good)
	{
		final Entry e = first(me, open(me, npc, good.listId(), false), x -> (product(x) == good.itemId()) && (x.getIngredients().size() == good.pay().size()) && good.pay().entrySet().stream().allMatch(p -> needs(x, p.getKey()) == p.getValue()));
		return (e != null) && (choose(me, npc, e) != null);
	}

	/** The list as the NPC shows it to this bot ({@code inventoryOnly} = an "exc_multisell": only what the bot can exchange). */
	static List<Entry> open(Player me, Npc npc, int listId, boolean inventoryOnly)
	{
		if ((me == null) || (npc == null) || !npc.isInsideRadius3D(me, Npc.INTERACTION_DISTANCE))
		{
			return List.of();
		}
		MultisellData.getInstance().separateAndSend(listId, me, npc, inventoryOnly);
		final PreparedListContainer list = me.getMultiSell();
		if ((list == null) || (list.getListId() != listId) || !list.isNpcAllowed(npc.getId()) || !list.checkNpcObjectId(npc.getObjectId()))
		{
			return List.of();
		}
		return new ArrayList<>(list.getEntries());
	}

	/** The first line of the open list matching {@code pick} that the bot can pay now, or {@code null}. */
	static Entry first(Player me, List<Entry> entries, Predicate<Entry> pick)
	{
		for (Entry e : entries)
		{
			if (pick.test(e) && (missing(me, e) == null))
			{
				return e;
			}
		}
		return null;
	}

	/** The count of an item an entry asks for (0 = it does not ask for it). */
	static int needs(Entry e, int itemId)
	{
		int n = 0;
		for (Ingredient i : e.getIngredients())
		{
			if (i.getItemId() == itemId)
			{
				n += i.getItemCount();
			}
		}
		return n;
	}

	/** The id of the first product of an entry (0 = none). */
	static int product(Entry e)
	{
		return e.getProducts().isEmpty() ? 0 : e.getProducts().get(0).getItemId();
	}

	/** {@code null} if the bot has all the ingredients of the entry, else the first missing one ("Blank Scroll x30"). */
	static String missing(Player me, Entry e)
	{
		for (Ingredient i : e.getIngredients())
		{
			if (i.getItemId() < 0)
			{
				if (!MultisellData.hasSpecialIngredient(i.getItemId(), i.getItemCount(), me))
				{
					return "special " + i.getItemId();
				}
				continue;
			}
			final long have = i.getItemInfo() != null ? free(me, i.getItemId(), i.getItemInfo().getEnchantLevel()).size() : i.isStackable() ? me.getInventory().getInventoryItemCount(i.getItemId(), -1, false) : free(me, i.getItemId(), -1).size();
			if (have < i.getItemCount())
			{
				return name(i.getItemId()) + " x" + i.getItemCount();
			}
		}
		return null;
	}

	/**
	 * Exchanges the entry once at the NPC whose list is open (the bot's own MultiSellChoose).
	 * @return the first product, or {@code null} if something was missing / the list is not open at this NPC (nothing is taken then)
	 */
	static synchronized Item choose(Player me, Npc npc, Entry e)
	{
		final PreparedListContainer list = me.getMultiSell();
		if ((list == null) || (npc == null) || !list.isNpcAllowed(npc.getId()) || !list.checkNpcObjectId(npc.getObjectId()) || !npc.isInsideRadius3D(me, Npc.INTERACTION_DISTANCE) || !list.getEntries().contains(e) || (missing(me, e) != null))
		{
			return null;
		}
		int slots = 0;
		for (Ingredient p : e.getProducts())
		{
			if ((p.getItemId() > 0) && (!p.isStackable() || (me.getInventory().getItemByItemId(p.getItemId()) == null)))
			{
				slots += p.isStackable() ? 1 : p.getItemCount();
			}
		}
		if (!me.getInventory().validateCapacity(slots))
		{
			return null;
		}
		// Take: specials, stacks, then the pieces (the enchant of a kept main ingredient goes over to the product).
		int enchant = 0;
		for (Ingredient i : e.getIngredients())
		{
			if (i.getItemId() < 0)
			{
				if (!MultisellData.takeSpecialIngredient(i.getItemId(), i.getItemCount(), me))
				{
					return null;
				}
				continue;
			}
			if (i.isStackable())
			{
				if (!me.destroyItemByItemId(ItemProcessType.FEE, i.getItemId(), i.getItemCount(), npc, false))
				{
					return null;
				}
				continue;
			}
			final List<Item> pieces = free(me, i.getItemId(), i.getItemInfo() != null ? i.getItemInfo().getEnchantLevel() : -1);
			pieces.sort((a, b) -> Integer.compare(a.getEnchantLevel(), b.getEnchantLevel())); // The plainest pieces go first.
			for (int n = 0; n < i.getItemCount(); n++)
			{
				final Item piece = pieces.get(n);
				if (list.getMaintainEnchantment() && i.isArmorOrWeapon())
				{
					enchant = Math.max(enchant, piece.getEnchantLevel());
				}
				if (!me.destroyItem(ItemProcessType.FEE, piece, npc, false))
				{
					return null;
				}
			}
		}
		Item first = null;
		for (Ingredient p : e.getProducts())
		{
			if (p.getItemId() < 0)
			{
				MultisellData.giveSpecialProduct(p.getItemId(), p.getItemCount(), me);
				continue;
			}
			if (p.isStackable())
			{
				final Item it = me.getInventory().addItem(ItemProcessType.BUY, p.getItemId(), p.getItemCount(), me, npc);
				first = first == null ? it : first;
				continue;
			}
			for (int n = 0; n < p.getItemCount(); n++)
			{
				final Item it = me.getInventory().addItem(ItemProcessType.BUY, p.getItemId(), 1, me, npc);
				if ((it != null) && (enchant > 0) && p.isArmorOrWeapon())
				{
					it.setEnchantLevel(enchant);
					it.updateDatabase();
				}
				first = first == null ? it : first;
			}
		}
		me.sendItemList(false);
		me.broadcastUserInfo();
		return first;
	}

	static String name(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return t == null ? "item " + itemId : t.getName();
	}

	/** Not equipped pieces of an item in the bag ({@code enchant} -1 = any). */
	private static List<Item> free(Player me, int itemId, int enchant)
	{
		final List<Item> out = new ArrayList<>();
		final Collection<Item> all = me.getInventory().getAllItemsByItemId(itemId, false);
		for (Item it : all)
		{
			if (!it.isEquipped() && ((enchant < 0) || (it.getEnchantLevel() == enchant)))
			{
				out.add(it);
			}
		}
		return out;
	}
}
