/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * G1b (owner 14.12: "some D / C sets are sold by the NPCs"): the gear of a town trip (AiBrain.TripPlan.gmGear, chosen by AiGearDeal) is
 * bought in the GM shop (the step GM_SHOP, moved here from AiTrip) or at a merchant of the town (the step GEAR_SHOP); EQUIP of AiTrip puts
 * it on (AiSocial.equipBest).
 * ADR-0076 (owner quiz 16.12: "the Luxury Shop - yes, and buy the missing crystals"): and the piece exchanged for crystals (the step LUXURY).
 * Like AiTrip: no core calls - the NPC search and the walk of AiTrip, the purchase AiSocial.buyFromNpc (the Luxury Shop's goods - AiTraders.buy,
 * the Market - AiSupplyShare.buyOnMarket), the exchange AiMultisell.luxuryExchange, the NPC getters getId / getName.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The gear steps of one bot's town trips: the GM shop takes what it sells at its price unless a merchant in reach sells it cheaper; a
 * merchant of the town takes the rest, the nearest list first; a piece nobody of a town sells is not planned again for
 * {@value #UNSOLD_PAUSE_MS} ms ({@link #unpaused}: the merchant may stand in another town - the bot does not fly there for gear).
 */
final class AiTripGear
{
	private static final Logger LOGGER = Logger.getLogger(AiTripGear.class.getName());

	/** A piece no NPC in reach sold is left out of the trips for this long (ms; the pause of the consumables, AiSupply.UNSOLD_PAUSE_MS). */
	static final long UNSOLD_PAUSE_MS = AiSupply.UNSOLD_PAUSE_MS;
	/** ADR-0074 (review 16.12): a weapon whose purchase failed is left out of the trips for this long (ms) - as the pause between ordinary trips. */
	static final long FAILED_PAUSE_MS = 60 * 60_000L;

	private final AiBot _bot;
	private final AiTrip _trip;
	/** The pieces of this trip done with: bought, tried, or nobody in reach sells them. */
	private final Set<Integer> _done = new HashSet<>();
	/** Item id -> until when it is left out of the trips (ms). Memory only. */
	private final Map<Integer, Long> _unsold = new HashMap<>();
	/** ADR-0076: free slots of the bag the step LUXURY starts with at least (two crystals and the piece). */
	private static final int LUXURY_SLOTS = 3;
	/** ADR-0076: the crystals still to buy on this trip; {@code null} - the checks of the step LUXURY are not done yet. */
	private Map<Integer, Integer> _lack;
	private boolean _luxuryMarket;
	private long _crystalAdena;

	AiTripGear(AiBot bot, AiTrip trip)
	{
		_bot = bot;
		_trip = trip;
	}

	/**
	 * ADR-0074 (review 16.12): a weapon nobody in reach sold, or whose purchase failed, is paused now - its price is not kept from the consumables
	 * (AiBrain.planTrip) and it starts no trip of its own.
	 */
	boolean weaponUnsold()
	{
		final long now = System.currentTimeMillis();
		for (Map.Entry<Integer, Long> e : _unsold.entrySet())
		{
			if ((e.getValue() > now) && isWeapon(e.getKey()))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isWeapon(int itemId)
	{
		final AiData.Gear g = AiData.getGear(itemId);
		return (g != null) && g.slot().equals("weapon");
	}

	/**
	 * ADR-0074 (review 16.12): the purchase failed (the bag, the weight, the money gone on the way) - a weapon is not planned again for
	 * {@value #FAILED_PAUSE_MS} ms, or its own trip would repeat every 10 minutes.
	 */
	private void failed(int itemId)
	{
		if (isWeapon(itemId))
		{
			_unsold.put(itemId, System.currentTimeMillis() + FAILED_PAUSE_MS);
			if (_trip.dbg())
			{
				_trip.dbg("NPC", "GEAR: the purchase of " + AiBrain.itemName(itemId) + " failed - not planned again for " + (FAILED_PAUSE_MS / 60_000) + " min");
			}
		}
	}

	/** A new trip: nothing is done yet. */
	void reset()
	{
		_done.clear();
		_lack = null;
		_luxuryMarket = false;
		_crystalAdena = 0;
	}

	/** @return some piece of the list is not done with yet (the step GEAR_SHOP has work) */
	boolean left(List<Integer> gear)
	{
		for (int id : gear)
		{
			if (!_done.contains(id))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The plan without the pieces nobody in reach sold within {@value #UNSOLD_PAUSE_MS} ms; the money planned out of the bank for them (at
	 * the KB price) stays there. ADR-0076: the piece of the Luxury Shop stays - its pause is AiGearDeal.luxuryFailed.
	 */
	AiBrain.TripPlan unpaused(AiBrain.TripPlan plan)
	{
		final long now = System.currentTimeMillis();
		_unsold.values().removeIf(until -> until <= now);
		if (_unsold.isEmpty() || plan.gmGear().isEmpty())
		{
			return plan;
		}
		final List<Integer> kept = new ArrayList<>();
		long removed = 0;
		for (int id : plan.gmGear())
		{
			final AiData.Gear g = AiData.getGear(id);
			if (_unsold.containsKey(id) && (g != null) && (id != plan.luxury()))
			{
				removed += g.price();
				continue;
			}
			kept.add(id);
		}
		return kept.size() == plan.gmGear().size() ? plan : plan.withGear(kept, (int) Math.max(0, plan.fromBank() - removed), plan.saveAdena(), plan.luxury());
	}

	/**
	 * One tick of the step GM_SHOP ({@code gmShop}) or GEAR_SHOP.
	 * @return the step is done
	 */
	boolean step(Player me, boolean gmShop, List<Integer> gear)
	{
		return gmShop ? gmShopStep(me, gear) : merchantStep(me, gear);
	}

	/** GM_SHOP: to the GM shop and every piece it sells - unless a merchant in reach sells it cheaper (then GEAR_SHOP buys it). */
	private boolean gmShopStep(Player me, List<Integer> gear)
	{
		final Npc shop = _trip.find(me, n -> n.getId() == AiGmShop.NPC_ID);
		if (shop == null)
		{
			if (_trip.dbg())
			{
				_trip.dbg("NPC", "GM_SHOP: GM shop " + AiGmShop.NPC_ID + " NOT FOUND in reach of " + AiBot.pos(me) + " - the gear " + gear + " at the merchants");
			}
			return true;
		}
		if (!_trip.walkTo(me, shop))
		{
			return false;
		}
		for (int itemId : gear)
		{
			final AiData.Gear g = AiData.getGear(itemId);
			if (_done.contains(itemId) || !AiGmShop.sellsGear(g))
			{
				continue;
			}
			final long price = AiGearDeal.gmPrice(g);
			final Npc merchant = cheapestMerchant(me, itemId);
			if ((price < 0) || (price > Integer.MAX_VALUE) || ((merchant != null) && (AiBrain.botPrice(itemId, AiKb.shopPrice(merchant.getId(), itemId)) < price)))
			{
				continue; // A merchant in reach sells it cheaper - GEAR_SHOP.
			}
			_done.add(itemId);
			if (AiSocial.buyFromNpc(me, itemId, 1, (int) price, shop))
			{
				AiEconomy.made(AiEconomy.Way.GM_SHOP, itemId, 1, _bot.getName()); // ADR-0085: the ECONOMY line.
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + g.name() + " for " + price + " adena in the GM shop.");
				_bot.event("buy", "купил в ГМ-шопе " + g.name() + " за " + price);
			}
			else
			{
				failed(itemId);
			}
		}
		return true;
	}

	/**
	 * GEAR_SHOP: the cheapest merchant in reach of the next piece not done with; at him - every piece of the list he sells. A piece no
	 * merchant in reach sells is left out of the trips for {@value #UNSOLD_PAUSE_MS} ms - only when the bot stands in a town (ADR-0119,
	 * user report 25.12: a trip that never reached a town paused the first set of a mage for two hours).
	 */
	private boolean merchantStep(Player me, List<Integer> gear)
	{
		Npc target = null;
		for (int itemId : gear)
		{
			if (_done.contains(itemId))
			{
				continue;
			}
			final Npc merchant = cheapestMerchant(me, itemId);
			if (merchant != null)
			{
				target = merchant;
				break;
			}
			_done.add(itemId);
			final boolean town = AiTrip.inTown(me.getX(), me.getY());
			if (town)
			{
				_unsold.put(itemId, System.currentTimeMillis() + UNSOLD_PAUSE_MS);
			}
			if (_trip.dbg())
			{
				_trip.dbg("NPC", "GEAR_SHOP: nobody in reach of " + AiBot.pos(me) + " sells " + AiBrain.itemName(itemId) + (town ? " - not planned again for " + (UNSOLD_PAUSE_MS / 60_000) + " min" : " - not in a town, stays in the plan"));
			}
		}
		if (target == null)
		{
			return true;
		}
		if (!_trip.walkTo(me, target))
		{
			return false; // Walking (an unreachable merchant is left out by AiTrip.find; the next tick takes another).
		}
		for (int itemId : gear)
		{
			final int listed = _done.contains(itemId) ? -1 : AiKb.shopPrice(target.getId(), itemId);
			if (listed < 0)
			{
				continue;
			}
			_done.add(itemId);
			final int price = AiBrain.botPrice(itemId, listed);
			if (AiSocial.buyFromNpc(me, itemId, 1, price, target))
			{
				AiEconomy.made(AiEconomy.Way.MERCHANT, itemId, 1, _bot.getName()); // ADR-0085: the ECONOMY line.
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + AiBrain.itemName(itemId) + " for " + price + " adena at " + target.getName() + ".");
				_bot.event("buy", "купил" + _bot.getPersona().g("", "а") + " " + AiBrain.itemName(itemId) + " у " + target.getName() + " за " + price);
			}
			else
			{
				failed(itemId);
			}
		}
		return false; // The next tick: the next merchant, or the step is done.
	}

	/**
	 * ADR-0076 (owner quiz 16.12: "the Luxury Shop - yes, and buy the missing crystals"), one tick of the step LUXURY in Giran: every check before
	 * anything is bought (the NPCs, the adena, the bag), the bot's own crystals out of the warehouse, the missing ones - the Market below the
	 * counter's price, the rest at the counter (the GM shop / the Luxury Shop while it is closed) - and the exchange. A refusal: the shop is no
	 * way for this bot for a while (AiGearDeal.luxuryFailed), what it has bought stays in its bag.
	 * @return the step is done
	 */
	boolean luxuryStep(Player me, int itemId)
	{
		final AiKb.LuxuryGood good = AiKb.luxury(itemId);
		final Npc desk = good == null ? null : _trip.find(me, n -> n.getId() == good.npcId());
		if (desk == null)
		{
			return refused(good == null ? "item " + itemId + " is not in its lists" : "its NPC " + good.npcId() + " is not in reach of " + AiBot.pos(me));
		}
		if (_lack == null)
		{
			// Second pass: the crystals of the craft plan, the shot kit of this trip and the pet's stock do not pay for the piece, nor does the kit's fee.
			final Map<Integer, AiSupply.Use> reagents = AiSocial.reagents(me);
			final AiShotKit.Kit kit = _trip.kit();
			final Map<Integer, Integer> kitCrystals = kit == null ? Map.of() : kit.crystals();
			final int kitFee = kit == null ? 0 : kit.fee();
			final Map<Integer, Integer> kept = AiMultisell.crystalsKept(good, reagents, AiMultisell.craftCrystals(_bot.getGoals().getWish().plan()), kitCrystals);
			final Map<Integer, Integer> lack = AiMultisell.luxuryMissing(good, id -> inBag(me, id) + stored(me, id), kept);
			final Map<Integer, Integer> take = AiMultisell.luxuryTake(good, id -> inBag(me, id), id -> stored(me, id), AiMultisell.crystalsKept(good, reagents, Map.of(), kitCrystals), lack);
			final long cost = AiMultisell.luxuryCost(lack);
			final Npc keeper = take.isEmpty() ? null : _trip.find(me, Npc::isWarehouse);
			final String why = cost < 0 ? "nobody sells the missing crystals " + lack : (cost + kitFee) > AiTrip.spendable(me) ? "the missing crystals " + lack + " cost " + cost + ", the shot kit's fee " + kitFee + ", adena " + AiTrip.spendable(me) : !lack.isEmpty() && (counter(me) == null) ? "nobody in reach sells crystals" : !take.isEmpty() && (keeper == null) ? "no warehouse keeper in reach" : AiBag.freeSlots(me) < LUXURY_SLOTS ? "free slots of the bag: " + AiBag.freeSlots(me) : null;
			if (why != null)
			{
				return refused(why);
			}
			if ((keeper != null) && !_trip.walkTo(me, keeper))
			{
				return false;
			}
			take.forEach((id, n) -> AiSocial.withdraw(me, id, n, keeper, true));
			for (Map.Entry<Integer, Integer> e : good.pay().entrySet())
			{
				if ((inBag(me, e.getKey()) + lack.getOrDefault(e.getKey(), 0)) < e.getValue())
				{
					return refused("its own " + AiBrain.itemName(e.getKey()) + " did not come out of the warehouse");
				}
			}
			_lack = lack;
		}
		if (!_lack.isEmpty() && !buyCrystals(me))
		{
			return _lack.isEmpty(); // Walking to the seller; after a refusal the list is empty - the step is done.
		}
		if (!_trip.walkTo(me, desk))
		{
			return false;
		}
		if (!AiMultisell.luxuryExchange(me, desk, good))
		{
			return refused(desk.getName() + " did not exchange " + good.pay() + " for " + AiBrain.itemName(itemId));
		}
		AiEconomy.made(AiEconomy.Way.LUXURY, itemId, 1, _bot.getName()); // ADR-0085: the ECONOMY line.
		final int c = good.pay().getOrDefault(AiPet.CRYSTAL_C, 0);
		final int d = good.pay().getOrDefault(AiPet.CRYSTAL_D, 0);
		LOGGER.info("AiBot: " + _bot.getName() + " bought " + AiBrain.itemName(itemId) + " in the Luxury Shop for " + c + " C + " + d + " D crystals (" + _crystalAdena + " adena for crystals).");
		_bot.event("buy", "купил" + _bot.getPersona().g("", "а") + " в Luxury Shop " + AiBrain.itemName(itemId) + " за кристаллы: " + c + " C и " + d + " D" + (_crystalAdena > 0 ? " (докупил" + _bot.getPersona().g("", "а") + " кристаллов на " + _crystalAdena + " адены)" : ""));
		return true;
	}

	/** The missing crystals: once the Market, cheaper than the counter, then the counter. @return all of them are bought */
	private boolean buyCrystals(Player me)
	{
		final int before = me.getAdena();
		if (!_luxuryMarket)
		{
			_luxuryMarket = true;
			for (Map.Entry<Integer, Integer> e : new ArrayList<>(_lack.entrySet()))
			{
				paid(e.getKey(), AiSupplyShare.buyOnMarket(_bot, me, e.getKey(), e.getValue(), AiTraders.counterPrice(e.getKey()), AiTrip.spendable(me)));
			}
			_crystalAdena += before - me.getAdena();
			if (_lack.isEmpty())
			{
				return true;
			}
		}
		final Npc seller = counter(me);
		if (seller == null)
		{
			_lack.clear();
			refused("nobody in reach sells crystals");
			return false;
		}
		if (!_trip.walkTo(me, seller))
		{
			return false;
		}
		final int cash = me.getAdena();
		while (!_lack.isEmpty())
		{
			final int id = _lack.keySet().iterator().next();
			final boolean luxury = AiTraders.luxuryAt(seller.getId());
			final int n = luxury ? Math.min(_lack.get(id), AiTraders.MAX_COUNT) : _lack.get(id);
			if (luxury ? AiTraders.buy(me, seller, id, n) != null : !AiSocial.buyFromNpc(me, id, n, AiTraders.counterPrice(id), seller))
			{
				_crystalAdena += cash - me.getAdena();
				refused(seller.getName() + " did not sell " + AiBrain.itemName(id) + " x" + n + " (adena " + me.getAdena() + ")");
				_lack.clear();
				return false;
			}
			paid(id, n);
		}
		_crystalAdena += cash - me.getAdena();
		return true;
	}

	/** {@code n} crystals came: less to buy. */
	private void paid(int id, int n)
	{
		_lack.computeIfPresent(id, (k, v) -> v > n ? v - n : null);
	}

	/** The seller of the crystals in reach: the GM shop, the Luxury Shop while it is closed (AiTraders.counterNpc); or null. */
	private Npc counter(Player me)
	{
		return _trip.find(me, n -> n.getId() == AiTraders.counterNpc());
	}

	private static int inBag(Player me, int itemId)
	{
		return AiSocial.bagCounts(me).getOrDefault(itemId, 0);
	}

	private static int stored(Player me, int itemId)
	{
		return me.getWarehouse().getInventoryItemCount(itemId, -1);
	}

	/** ADR-0076: the step LUXURY is over without the piece. @return {@code true} - done */
	private boolean refused(String why)
	{
		AiGearDeal.luxuryFailed(_bot.getName(), why);
		return true;
	}

	/**
	 * ADR-0088 (AiClanFund): what the cheapest merchant in reach of this town asks a bot for the item, -1 - nobody sells it here. The GM
	 * shop is no merchant of this list (AiClanFund buys "the middle D of the merchants").
	 */
	int priceHere(Player me, int itemId)
	{
		final Npc merchant = cheapestMerchant(me, itemId);
		return merchant == null ? -1 : AiBrain.botPrice(itemId, AiKb.shopPrice(merchant.getId(), itemId));
	}

	/**
	 * ADR-0088, the trip step CLAN_GEAR: the piece of the order at the cheapest merchant in reach, paid by the clan's treasury at the
	 * counter (AiSocial.buyFromNpc with the clan's share - the price whole); bought - it is the clan's (AiClanFund.bought).
	 * @return the step is done
	 */
	boolean clanStep(Player me, AiClanFund.Order order)
	{
		if (order == null)
		{
			return true;
		}
		final Npc merchant = cheapestMerchant(me, order.item());
		if (merchant == null)
		{
			AiClanFund.missed(_bot, "no merchant in reach of " + AiBot.pos(me) + " sells it");
			return true;
		}
		if (!_trip.walkTo(me, merchant))
		{
			return false; // Walking.
		}
		final int price = AiBrain.botPrice(order.item(), AiKb.shopPrice(merchant.getId(), order.item()));
		if ((price >= 0) && (price <= order.price()) && AiSocial.buyFromNpc(me, order.item(), 1, price, merchant, me.getClan(), price))
		{
			AiEconomy.made(AiEconomy.Way.MERCHANT, order.item(), 1, _bot.getName()); // ADR-0085: the ECONOMY line.
			LOGGER.info("AiBot: " + _bot.getName() + " bought " + AiBrain.itemName(order.item()) + " for " + price + " adena of the clan's treasury at " + merchant.getName() + " (for " + order.wearer() + ").");
			AiClanFund.bought(_bot, me, new AiClanFund.Order(order.item(), price, order.wearer(), order.at()));
		}
		else
		{
			AiClanFund.missed(_bot, "the purchase fell through at " + merchant.getName() + " (price " + price + ", ordered at " + order.price() + ")");
		}
		return true;
	}

	/** The merchant in reach (AiTrip.find) that sells the item cheapest by the KB buylists (0 is a price), the GM shop not counted; or null. */
	private Npc cheapestMerchant(Player me, int itemId)
	{
		Npc best = null;
		int bestPrice = Integer.MAX_VALUE;
		for (int npcId : AiKb.sellersOf(itemId))
		{
			final int price = npcId == AiGmShop.NPC_ID ? -1 : AiKb.shopPrice(npcId, itemId);
			final Npc n = (price >= 0) && (price < bestPrice) ? _trip.find(me, npc -> npc.getId() == npcId) : null;
			if (n != null)
			{
				best = n;
				bestPrice = price;
			}
		}
		return best;
	}
}
