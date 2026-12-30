/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * One commanded errand with arguments (buy an item, warehouse, walk to an NPC / town / player), executed tick by tick.
 * Uses only AiBot / AiSocial / AiBrain / AiData / AiKb (no core calls besides Player / Npc getters, like AiTrip).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * An errand the LLM put into a plan, with real arguments (item id resolved by AiKb, count, target name):
 * <ul>
 * <li>BUY - the nearest merchant that sells the item (KB buylists); not in a town - read a Scroll of Escape if the town is
 * far, else walk to the nearest town first; then walk to the merchant and buy what the adena allows.</li>
 * <li>DEPOSIT / WITHDRAW - the nearest warehouse keeper; one item (count 0 = all) or "everything the bot keeps there".</li>
 * <li>GO_TO - a player online, an NPC by name (nearest spawn), a town or a named place; R5-W: any distance by the journey
 * planner (AiJourney: walking, teleports, SoE).</li>
 * <li>GO_TOWN - the nearest town (Scroll of Escape if far away and the bot has one).</li>
 * </ul>
 * The result is a true sentence in Russian ({@link #result()}): it goes to the journal and back to the player who asked.
 */
final class AiErrand
{
	enum Kind
	{
		BUY,
		DEPOSIT,
		WITHDRAW,
		GO_TO,
		GO_TOWN,
		TELEPORT,
		TALK
	}

	enum Status
	{
		RUNNING,
		DONE,
		FAILED
	}

	private static final int NPC_SEARCH_RANGE = 9000;
	private static final int INTERACT = 200;
	/** R5-S: an NPC is talked to from this close (Npc.INTERACTION_DISTANCE 250, 3D). */
	private static final int TALK_DISTANCE = 230;
	private static final long TALK_WAIT_MS = 6000;
	private static final int SOE_DISTANCE = 2500; // Core 06.11b: farther than this from a town - SoE, without one /unstuck (was 8000).
	private static final int WAREHOUSE_FEE = 30;

	private final AiBot _bot;
	private final Kind _kind;
	private final int _itemId;
	private final int _count;
	private final String _target;
	private final Set<Integer> _unreachable = new HashSet<>();
	private boolean _escapeTried;
	/** R5-W: TELEPORT - the teleporter and destination chosen once. */
	private AiJourney.Offer _offer;
	/** R5-S: TALK - when the NPC was clicked (0 = not yet). */
	private long _clickedAt;
	private String _result = "";
	private volatile String _activity;

	AiErrand(AiBot bot, Kind kind, int itemId, int count, String target)
	{
		_bot = bot;
		_kind = kind;
		_itemId = itemId;
		_count = count;
		_target = target == null ? "" : target.trim();
		_activity = describeStart();
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String message)
	{
		AiDebugLog.log(_bot.getName(), "PLAN", "errand " + _kind + ": " + message);
	}

	private String itemName()
	{
		final AiKb.Item item = AiKb.getItem(_itemId);
		return item == null ? "item " + _itemId : item.name();
	}

	/** "купить 2x Lesser Healing Potion", for the step description. */
	String describeStart()
	{
		return switch (_kind)
		{
			case BUY -> "купить " + (_count > 0 ? _count + "x " : "") + itemName();
			case DEPOSIT -> "положить на склад " + (_itemId > 0 ? (_count > 0 ? _count + "x " : "") + itemName() : "лишнее из сумки");
			case WITHDRAW -> "взять со склада " + (_count > 0 ? _count + "x " : "") + itemName();
			case GO_TO -> "дойти до " + _target;
			case GO_TOWN -> "дойти до ближайшего города";
			case TELEPORT -> "улететь через телепортиста в " + _target;
			case TALK -> "поговорить с " + _target;
		};
	}

	/** What the bot is doing right now for this errand (chat persona). */
	String activity()
	{
		return _activity;
	}

	/** True sentence about the outcome (set when {@link #tick} returned DONE / FAILED). */
	String result()
	{
		return _result;
	}

	private Status done(String text)
	{
		_result = text;
		if (dbg())
		{
			dbg("DONE: " + text);
		}
		return Status.DONE;
	}

	private Status failed(String text)
	{
		_result = text;
		if (dbg())
		{
			dbg("FAILED: " + text);
		}
		return Status.FAILED;
	}

	/** Called every bot tick while this errand is the current plan step. */
	Status tick()
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead())
		{
			return failed("не смог: " + describeStart() + " - погиб по дороге");
		}
		if (me.isTeleporting())
		{
			return Status.RUNNING;
		}
		// Attacked on the way: fight back like a player, the errand waits.
		if (_bot.isUnderAttack() || (me.isAutoPlaying() && (me.getTarget() instanceof Creature c) && c.isMonster() && !c.isAlikeDead()))
		{
			if (_bot.isUnderAttack())
			{
				_bot.fightBack(); // R4-fix2: escape when about to die, the attacker first.
			}
			_bot.setHunting(true);
			_activity = describeStart() + " (по дороге отбиваюсь от моба)";
			return Status.RUNNING;
		}
		_bot.setHunting(false);
		_bot.stand();
		return switch (_kind)
		{
			case BUY -> buyTick(me);
			case DEPOSIT, WITHDRAW -> warehouseTick(me);
			case GO_TO -> goToTick(me);
			case GO_TOWN -> goTownTick(me);
			case TELEPORT -> teleportTick(me);
			case TALK -> talkTick(me);
		};
	}

	// ---------------------------------------------------------------- shared steps

	private boolean inTown(Player me)
	{
		return me.isInsideZone(ZoneId.PEACE) || (AiRoutes.nearestTown(me.getX(), me.getY()) >= 0);
	}

	/**
	 * Gets the bot to the nearest town: a Scroll of Escape once if the town is far, otherwise walking.
	 * @return {@code null} while on the way, else the final status (FAILED when no way)
	 */
	private Status toTown(Player me, String purpose)
	{
		final int town = AiRoutes.nearestTownAnyDistance(me.getX(), me.getY());
		if (town < 0)
		{
			return failed("не смог " + purpose + ": не знаю, где ближайший город");
		}
		final AiData.Town t = AiData.getTowns().get(town);
		final double d = Math.hypot(me.getX() - t.x(), me.getY() - t.y());
		// ADR-0055 (owner quiz 12.12): the escape only where it lands in a town - from a ground it returns to the bot walks out first.
		if (!_escapeTried && (d > SOE_DISTANCE) && _bot.escapeLandsInTown())
		{
			if (_bot.useEscapeScroll("errand " + _kind))
			{
				_escapeTried = true;
				_activity = describeStart() + ": читаю SoE (10 с), лечу в город";
				return null;
			}
			// Core 06.11b (user): no SoE - /unstuck (20 s), not a long walk.
			if (_bot.castUnstuck("errand " + _kind + ": no Scroll of Escape - /unstuck"))
			{
				_escapeTried = true;
				_activity = describeStart() + ": свитков нет - читаю /unstuck (20 с)";
			}
			return null; // ADR-0119: nothing was read (stunned, asleep...) - not a try, the next tick asks again.
		}
		_activity = describeStart() + ": иду в город " + AiKb.townName(town) + " (ещё ~" + (int) d + " шагов)";
		if (_bot.go(t.x(), t.y(), t.z(), 1500, "идёт в город (" + describeStart() + ")") == AiMove.Result.BLOCKED)
		{
			return failed("не смог " + purpose + ": не нашёл дорогу до города " + AiKb.townName(town));
		}
		return null;
	}

	/** @return {@code true} when next to the NPC; walks there otherwise (an unreachable NPC is skipped) */
	private boolean walkTo(Player me, Npc npc)
	{
		final double d = me.calculateDistance2D(npc);
		if (d <= INTERACT)
		{
			return true;
		}
		_activity = describeStart() + ": иду к " + npc.getName() + " (ещё ~" + (int) d + " шагов)";
		if (_bot.getMove().goNpc(npc, INTERACT - 30, "идёт к NPC " + npc.getName() + " (" + describeStart() + ")") == AiMove.Result.BLOCKED)
		{
			_unreachable.add(npc.getObjectId());
			if (dbg())
			{
				dbg(npc.getName() + " UNREACHABLE - trying another one");
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- TELEPORT (R4-fix U6)

	/**
	 * R5-W: to the teleporter that flies to the place the player named - any teleporter of the world (AiJourney.offers), the one
	 * whose journey (getting to him + his fee) is the cheapest; on the way the journey may use other teleports or SoE. Check the
	 * price, pay and fly - like a player. Before R5-W: only the gatekeeper of the nearest town.
	 */
	private Status teleportTick(Player me)
	{
		if (_offer == null)
		{
			final List<AiJourney.Offer> offers = AiJourney.offers(_target);
			if (offers.isEmpty())
			{
				return failed("не улетел в " + _target + ": ни один телепортист туда не летает");
			}
			final AiJourney.Reach reach = AiJourney.reach(AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel(), _bot.getName()), AiJourney.budget(me.getAdena()), _bot.escapeArrival());
			double best = Double.MAX_VALUE;
			for (AiJourney.Offer o : offers)
			{
				final double c = AiJourney.toPoint(reach, o.tp().x(), o.tp().y(), o.tp().z()).cost() + (o.dest().fee() * AiJourney.FEE_WEIGHT);
				if (c < best)
				{
					best = c;
					_offer = o;
				}
			}
			if (_offer == null)
			{
				final AiJourney.Offer o = offers.get(0);
				return failed("не улетел в " + o.dest().label() + ": не нашёл дороги ни к одному телепортисту, который туда летает (ближайший - " + o.tp().name() + ", " + o.tp().where() + ")");
			}
			if (dbg())
			{
				dbg("TELEPORT to " + _target + ": " + _offer.tp().name() + " (" + _offer.tp().where() + ") -> " + _offer.dest().label() + " for " + _offer.dest().fee() + " of " + offers.size() + " offer(s)");
			}
		}
		final AiJourney.Teleporter tp = _offer.tp();
		final AiJourney.Dest dest = _offer.dest();
		if (me.getAdena() < dest.fee())
		{
			return failed("не улетел в " + dest.label() + ": не хватает " + (dest.fee() - me.getAdena()) + " адены (телепорт стоит " + dest.fee() + ", у меня " + me.getAdena() + ")");
		}
		final double d = Math.hypot(me.getX() - tp.x(), me.getY() - tp.y());
		if (d > NPC_SEARCH_RANGE)
		{
			final Status s = journeyTo(me, tp.x(), tp.y(), tp.z(), "телепортиста " + tp.name(), INTERACT - 30, dest.fee());
			return s == null ? Status.RUNNING : s;
		}
		final Npc gk = AiSocial.findNpc(me, NPC_SEARCH_RANGE, n -> (n.getId() == tp.npc()) && !_unreachable.contains(n.getObjectId()));
		if (gk == null)
		{
			return failed("не улетел в " + dest.label() + ": не нашёл телепортиста " + tp.name());
		}
		if (!walkTo(me, gk))
		{
			return _unreachable.contains(gk.getObjectId()) ? failed("не улетел в " + dest.label() + ": не смог подойти к " + tp.name()) : Status.RUNNING;
		}
		if (!_bot.payAndTeleport(dest.fee(), new org.l2jmobius.gameserver.entity.Location(dest.x(), dest.y(), dest.z()), gk))
		{
			return failed("не улетел в " + dest.label() + ": телепортист не принял плату (у меня " + me.getAdena() + " адены)");
		}
		_bot.getMove().reset();
		return done(dest.fee() > 0 ? "заплатил " + tp.name() + " " + dest.fee() + " адены и улетел в " + dest.label() : "попросил " + tp.name() + " перенести меня: " + dest.label());
	}

	/** @return {@code true} if some teleporter in the world flies to the place (AiTools checks the model's plan with it) */
	static boolean isTeleportPlace(String target)
	{
		return !AiJourney.offers(target).isEmpty();
	}

	/**
	 * R5-W: gets to a far point the way a player would (AiJourney): walk, or the first leg of a chain of teleports / SoE; the next
	 * tick plans again from the new place.
	 * @param keep adena not to spend on the way (the fee of the teleport the bot goes to pay)
	 * @return {@code null} when arrived, RUNNING on the way, FAILED with honest words
	 */
	private Status journeyTo(Player me, int x, int y, int z, String what, int arrive, int keep)
	{
		final AiRoutes.Field field = AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel(), _bot.getName()); // User quiz 25.12: without what deadly monsters shut for this bot.
		final int[] soe = _bot.escapeArrival();
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(me.getAdena() - keep), soe), x, y, z);
		if (!plan.exists())
		{
			final AiJourney.Plan rich = AiJourney.toPoint(AiJourney.reach(field, Long.MAX_VALUE, soe), x, y, z);
			return failed(rich.exists() ? "до " + what + " не добраться: на телепорты нужно " + rich.fee() + " адены, а у меня " + me.getAdena() + " (" + rich.describe() + ")" : "до " + what + " нет дороги ни пешком, ни телепортами");
		}
		if (plan.walkOnly())
		{
			_activity = describeStart() + ": иду к " + what + " (ещё ~" + (int) plan.cost() + " шагов)";
			final AiMove.Result r = _bot.go(x, y, z, arrive, "идёт к " + what + " (" + describeStart() + ")");
			if (r == AiMove.Result.ARRIVED)
			{
				return null;
			}
			if ((r == AiMove.Result.BLOCKED) && _bot.getMove().anotherWay(x, y))
			{
				return Status.RUNNING; // User quiz 25.12: deadly monsters on this way - the next tick plans another one.
			}
			return r == AiMove.Result.BLOCKED ? failed("не дошёл до " + what + ": не нашёл дорогу") : Status.RUNNING;
		}
		_activity = describeStart() + ": добираюсь до " + what + " - " + plan.describe();
		if (AiJourney.advance(_bot, me, plan, describeStart()) == AiJourney.Step.FAILED)
		{
			if (_bot.getMove().anotherWay(x, y))
			{
				return Status.RUNNING;
			}
			return failed("не добрался до " + what + ": " + AiJourney.lastFailure(_bot));
		}
		return Status.RUNNING;
	}

	// ---------------------------------------------------------------- BUY

	private Status buyTick(Player me)
	{
		// Core 27.11f: an item of the bots' GM shop (the mana potions before a siege) - the GM shop NPC at the bots' price.
		// T1 (owner 14.12): the counter - while the GM shop is closed the Luxury Shop of Giran sells its goods next to the merchants.
		final int counter = AiTraders.counterPrice(_itemId);
		final boolean gm = (counter >= 0) && AiGmShop.open(); // The review of 29.12 (second look): 0 is a price (given free), -1 - no offer.
		final AiKb.Item item = AiKb.getItem(_itemId);
		if ((item == null) && (counter < 0))
		{
			return failed("не понял, что купить");
		}
		final String name = item != null ? item.name() : AiBrain.itemName(_itemId);
		final Set<Integer> sellers = gm ? Set.of(AiBrain.GM_SHOP_NPC) : new HashSet<>(AiGmShop.sellers(_itemId, AiKb.sellersOf(_itemId)));
		if (!gm && (counter >= 0))
		{
			sellers.add(AiTraders.LUXURY_NPC);
		}
		if (sellers.isEmpty())
		{
			return failed("не купил " + name + ": NPC это не продают");
		}
		final Npc seller = AiSocial.findNpc(me, NPC_SEARCH_RANGE, n -> sellers.contains(n.getId()) && !_unreachable.contains(n.getObjectId()) && !AiLearned.isNpcBanned(n.getId()));
		if (seller == null)
		{
			if (!inTown(me))
			{
				return orRunning(toTown(me, "купить " + name));
			}
			final List<String> where = new ArrayList<>();
			for (int id : sellers)
			{
				final AiKb.Npc n = AiKb.getNpc(id);
				if ((n != null) && !n.region().isEmpty() && !where.contains(n.region()) && (where.size() < 3))
				{
					where.add(n.region());
				}
			}
			return failed("не купил " + name + ": в этом городе его никто не продаёт" + (where.isEmpty() ? "" : " (продают в: " + String.join(", ", where) + ")"));
		}
		if (!walkTo(me, seller))
		{
			return Status.RUNNING;
		}
		final boolean luxury = !gm && AiTraders.luxuryAt(seller.getId()) && (counter > 0);
		final int price = gm || luxury ? counter : AiBrain.botPrice(_itemId, Math.max(1, AiKb.shopPrice(seller.getId(), _itemId))); // Core 05.12: the GM shop's reference price or the merchant's - no bot discount; T1: the Luxury Shop's price.
		final int want = Math.max(1, _count);
		final int n = Math.min(luxury ? Math.min(want, AiTraders.MAX_COUNT) : want, price <= 0 ? Integer.MAX_VALUE : me.getAdena() / price); // Third look: 0 is a price - the free item is taken whole, nothing is divided by it.
		if (n <= 0)
		{
			return failed("не купил " + name + " у " + seller.getName() + ": не хватает адены (стоит " + price + ", у меня " + me.getAdena() + ")");
		}
		final String refused = luxury ? AiTraders.buy(me, seller, _itemId, n) : (AiSocial.buyFromNpc(me, _itemId, n, price, seller) ? null : "сумка полная или слишком тяжело");
		if (refused != null)
		{
			return failed("не купил " + name + " у " + seller.getName() + ": " + refused);
		}
		_bot.equipBestNow();
		return done("купил " + n + "x " + name + " у " + seller.getName() + " за " + ((long) n * price) + " адены" + (n < want ? " (на " + want + " не хватило адены)" : "") + ", осталось " + me.getAdena() + " адены");
	}

	private static Status orRunning(Status status)
	{
		return status == null ? Status.RUNNING : status;
	}

	// ---------------------------------------------------------------- warehouse

	private Status warehouseTick(Player me)
	{
		final String purpose = _kind == Kind.DEPOSIT ? "положить вещи на склад" : "взять вещи со склада";
		final Npc keeper = AiSocial.findNpc(me, NPC_SEARCH_RANGE, n -> n.isWarehouse() && !_unreachable.contains(n.getObjectId()) && !AiLearned.isNpcBanned(n.getId()));
		if (keeper == null)
		{
			if (!inTown(me))
			{
				return orRunning(toTown(me, purpose));
			}
			return failed("не смог " + purpose + ": не нашёл кладовщика рядом");
		}
		if (!walkTo(me, keeper))
		{
			return Status.RUNNING;
		}
		if (_kind == Kind.WITHDRAW)
		{
			final int have = AiSocial.warehouseCounts(me).getOrDefault(_itemId, 0);
			if (have <= 0)
			{
				return failed("на складе нет " + itemName());
			}
			final int taken = AiSocial.withdraw(me, _itemId, _count > 0 ? Math.min(_count, have) : have, keeper);
			return taken > 0 ? done("взял со склада " + taken + "x " + itemName()) : failed("не смог взять " + itemName() + " со склада (сумка полная?)");
		}
		final List<Item> items = new ArrayList<>();
		if (_itemId > 0)
		{
			for (Item i : me.getInventory().getItems())
			{
				if ((i.getId() == _itemId) && !i.isEquipped())
				{
					items.add(i);
				}
			}
			if (items.isEmpty())
			{
				return failed("в сумке нет " + itemName() + " (или он надет)");
			}
		}
		else
		{
			final Map<AiBrain.Use, List<Item>> bag = AiSocial.sortBag(me, AiSocial.profile(me), _bot.getGoals().getWish().items());
			items.addAll(bag.get(AiBrain.Use.STORE));
			items.addAll(bag.get(AiBrain.Use.TRADE));
			if (items.isEmpty())
			{
				return done("проверил сумку: класть на склад нечего, всё нужное с собой");
			}
		}
		if (me.getAdena() < WAREHOUSE_FEE)
		{
			return failed("не положил на склад: склад берёт " + WAREHOUSE_FEE + " адены за вещь, а у меня " + me.getAdena());
		}
		if ((_itemId > 0) && (_count > 0) && (items.get(0).getCount() > _count))
		{
			final int n = AiSocial.depositCount(me, items.get(0), _count, keeper);
			return n > 0 ? done("положил на склад " + n + "x " + itemName()) : failed("не смог положить " + itemName() + " на склад");
		}
		final int n = AiSocial.deposit(me, items, keeper);
		if (n <= 0)
		{
			return failed("не положил ничего на склад (не хватило адены на оплату или склад полон)");
		}
		final List<String> names = new ArrayList<>();
		for (Item i : items)
		{
			if (names.size() < 4)
			{
				names.add(i.getTemplate().getName());
			}
		}
		return done("положил на склад " + n + " вещ." + " (" + String.join(", ", names) + (items.size() > 4 ? "..." : "") + ")" + (n < items.size() ? ", остальное не влезло / не хватило адены" : ""));
	}

	// ---------------------------------------------------------------- walking

	/**
	 * R5-W: a player online, an NPC by name, a town or a named place (AiJourney.findPlace: a teleport destination, a hunting zone) -
	 * near ones on foot, far ones by the journey planner (walking, teleports, SoE) at any distance.
	 */
	private Status goToTick(Player me)
	{
		// 1. A player online.
		final Player player = _bot.findPlayer(_target);
		if (player != null)
		{
			final Status s = journeyTo(me, player.getX(), player.getY(), player.getZ(), "игрока " + player.getName(), 200, 0);
			return s == null ? done("подошёл к " + player.getName()) : s;
		}
		// Core 15.11f (15.11 20:14: Orard's GO_TO «Oren Castle Town» became the NPC «Blacksmith» of the name search - «нет дороги ни пешком,
		// ни телепортами»): a town named by its whole name is the town (its gatekeeper), before any NPC.
		final int townIndex = exactTown(_target);
		if (townIndex >= 0)
		{
			final AiData.Town t = AiData.getTowns().get(townIndex);
			final AiKb.Npc gk = AiKb.getNpc(t.gk());
			final int tx = (gk != null) && ((gk.x() != 0) || (gk.y() != 0)) ? gk.x() : t.x();
			final int ty = (gk != null) && ((gk.x() != 0) || (gk.y() != 0)) ? gk.y() : t.y();
			final int tz = (gk != null) && ((gk.x() != 0) || (gk.y() != 0)) ? gk.z() : t.z();
			final Status s = journeyTo(me, tx, ty, tz, AiKb.townName(townIndex), 300, 0);
			return s == null ? done("дошёл до " + AiKb.townName(townIndex)) : s;
		}
		// 2. An NPC by name: a spawned one near, else the nearest spawn of the KB (the journey plans to it).
		final Set<Integer> ids = new HashSet<>();
		AiKb.Npc known = null;
		for (AiKb.Npc n : AiKb.findNpcs(_target, 8))
		{
			if (AiKb.norm(n.name()).equals(AiKb.norm(_target)) || ids.isEmpty())
			{
				ids.add(n.id());
				if ((known == null) || (Math.hypot(n.x() - me.getX(), n.y() - me.getY()) < Math.hypot(known.x() - me.getX(), known.y() - me.getY())))
				{
					known = n;
				}
			}
		}
		if (!ids.isEmpty())
		{
			final Npc npc = AiSocial.findNpc(me, NPC_SEARCH_RANGE, n -> ids.contains(n.getId()) && !_unreachable.contains(n.getObjectId()));
			if (npc != null)
			{
				if (walkTo(me, npc))
				{
					return done("дошёл до " + npc.getName());
				}
				return _unreachable.contains(npc.getObjectId()) ? failed("не смог подойти к " + npc.getName() + ": не нашёл дорогу") : Status.RUNNING;
			}
			if ((known != null) && ((known.x() != 0) || (known.y() != 0)))
			{
				final Status s = journeyTo(me, known.x(), known.y(), known.z(), known.name(), INTERACT - 30, 0);
				return s == null ? Status.RUNNING : s; // Arrived near the spawn: the next tick finds him nearby.
			}
		}
		// 3. A town or a named place.
		final AiJourney.Place place = AiJourney.findPlace(_target);
		if (place != null)
		{
			final Status s = journeyTo(me, place.x(), place.y(), place.z(), place.name(), 1200, 0);
			return s == null ? done("дошёл до " + place.name()) : s;
		}
		return failed("не знаю, где «" + _target + "» (нет такого игрока онлайн, NPC, города или места)");
	}

	/** Core 15.11f: a town index whose whole name is the text («Oren Castle Town», «town of oren» - not «Blacksmith of Oren»); -1 = none. */
	private static int exactTown(String text)
	{
		final String q = AiKb.norm(text);
		if (q.isEmpty())
		{
			return -1;
		}
		for (Map.Entry<Integer, String> e : AiKb.townNames().entrySet())
		{
			final String n = AiKb.norm(e.getValue());
			if (n.equals(q) || n.equals("town of " + q) || q.equals("town of " + n) || n.equals(q + " castle town") || n.equals(q + " town") || n.equals(q + " village"))
			{
				return e.getKey();
			}
		}
		return -1;
	}

	/**
	 * R5-S: to the NPC (any distance, the journey planner) and click him like a player (AiAct.click); his window comes back through
	 * the core hook H5 - the outcome is its text and buttons, the model then presses one (choose).
	 */
	private Status talkTick(Player me)
	{
		if (_clickedAt > 0)
		{
			final AiAct.Dialog d = AiAct.dialogSince(_bot, _clickedAt);
			if (d != null)
			{
				return done("поговорил с " + d.npcName() + ". " + d.forPrompt());
			}
			if ((System.currentTimeMillis() - _clickedAt) > TALK_WAIT_MS)
			{
				return failed("подошёл к " + _target + ", но он ничего не ответил (нет диалога)");
			}
			return Status.RUNNING;
		}
		final Set<Integer> ids = new HashSet<>();
		AiKb.Npc known = null;
		for (AiKb.Npc n : AiKb.findNpcs(_target, 8))
		{
			if (AiKb.norm(n.name()).equals(AiKb.norm(_target)) || ids.isEmpty())
			{
				ids.add(n.id());
				if ((known == null) || (Math.hypot(n.x() - me.getX(), n.y() - me.getY()) < Math.hypot(known.x() - me.getX(), known.y() - me.getY())))
				{
					known = n;
				}
			}
		}
		if (ids.isEmpty())
		{
			return failed("не знаю NPC «" + _target + "»");
		}
		final Npc npc = AiSocial.findNpc(me, NPC_SEARCH_RANGE, n -> ids.contains(n.getId()) && !_unreachable.contains(n.getObjectId()));
		if (npc == null)
		{
			if ((known != null) && ((known.x() != 0) || (known.y() != 0)))
			{
				final Status s = journeyTo(me, known.x(), known.y(), known.z(), known.name(), INTERACT - 30, 0);
				return s == null ? Status.RUNNING : s;
			}
			return failed("не нашёл " + _target + " в мире");
		}
		if (me.calculateDistance3D(npc) > TALK_DISTANCE)
		{
			_activity = describeStart() + ": иду к " + npc.getName() + " (ещё ~" + (int) me.calculateDistance2D(npc) + " шагов)";
			if (_bot.getMove().goNpc(npc, TALK_DISTANCE - 60, "идёт поговорить с " + npc.getName()) == AiMove.Result.BLOCKED)
			{
				_unreachable.add(npc.getObjectId());
				return failed("не смог подойти к " + npc.getName() + ": не нашёл дорогу");
			}
			return Status.RUNNING;
		}
		final String why = AiAct.click(_bot, npc);
		if (why != null)
		{
			return failed("не поговорил с " + npc.getName() + ": " + why);
		}
		_clickedAt = System.currentTimeMillis() - 1;
		final AiAct.Dialog d = AiAct.dialogSince(_bot, _clickedAt);
		return d != null ? done("поговорил с " + d.npcName() + ". " + d.forPrompt()) : Status.RUNNING;
	}

	private Status goTownTick(Player me)
	{
		if (me.isInsideZone(ZoneId.PEACE))
		{
			return done("я в городе");
		}
		final int near = AiRoutes.nearestTown(me.getX(), me.getY());
		if (near >= 0)
		{
			final AiData.Town t = AiData.getTowns().get(near);
			if (Math.hypot(me.getX() - t.x(), me.getY() - t.y()) <= 1500)
			{
				return done("дошёл до города " + AiKb.townName(near));
			}
		}
		return orRunning(toTown(me, "дойти до города"));
	}
}
