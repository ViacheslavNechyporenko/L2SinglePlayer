/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Town trips of one bot (economy): shops, GM shop, gatekeepers to Giran, market, warehouse, crystallize, craft, private store.
 * Uses only AiBot / AiSocial / AiBrain / AiData (no core calls).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Merchant;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * One town trip at a time, step by step ({@link TripStep}); planned by {@link AiBrain#planTrip} every {@value #TRIP_CHECK_MS} ms
 * while the bot hunts. The trip waits while the bot fights back or helps a player; NPCs it cannot walk to are skipped.
 */
final class AiTrip
{
	private static final Logger LOGGER = Logger.getLogger(AiTrip.class.getName());
	
	private static final long TRIP_CHECK_MS = 90_000;
	private static final long TRIP_STEP_TIMEOUT_MS = 150_000;
	private static final long TRIP_TIMEOUT_MS = 45 * 60_000;
	private static final long MARKET_HOLD_MS = 12 * 60_000;
	private static final long WTB_EVERY_MS = 30 * 60_000;
	/** R4-fix P3: farther than this from the nearest town's gatekeeper the bot reads a Scroll of Escape instead of walking. */
	private static final int SOE_DISTANCE = 2500;
	/** "Near a town" is up to 6000 from its gatekeeper (AiRoutes.nearestTown), and merchants stand up to ~2500 from it. */
	private static final int NPC_SEARCH_RANGE = 9000;
	/** Own town trips at most once per this period (user rule); a chat command or a full bag / overload goes anyway. */
	private static final long TRIP_MIN_INTERVAL_MS = 60 * 60_000;
	private static final int INTERACT = 200; // Next to the NPC (the walk ends up to 160 off an NPC standing on a blocked cell).
	private static final int GM_SHOP = 50100;
	private static final int SUPPLY_CRAFTER = 50111;
	static final int SQUARE_X = 82480; // Giran square (crafters ring r~420, stores further out).
	static final int SQUARE_Y = 148600;
	static final int SQUARE_Z = -3470;
	
	private enum TripStep
	{
		ESCAPE,
		/** Core 18.11c: the clan warehouse - the share, gear given / taken / returned, loans, raid loot, the leader's withdrawal. */
		CLAN_WH,
		/** ADR-0088: the piece the clan's treasury pays for by the dressing queue (AiClanFund) - at a merchant of this town. */
		CLAN_GEAR,
		/** Core 18.11c: the leader buys the clan's eggs / level items / mana potions in the GM shop (bots only). */
		CLAN_SHOP,
		/** Core 18.11c: the leader raises the clan level / learns clan skills at a village master. */
		CLAN_MASTER,
		/** Core 08.11: adena out of the warehouse for the shots / potions / escape scrolls the bag cannot pay (TripPlan.supplyFromBank). */
		SUPPLY_BANK,
		SHOP,
		/** Core 15.11: Scroll: Recovery of the bot's grade - in the nearest town that sells it (gatekeeper hops), read one by one. */
		RECOVERY,
		BANK_OUT, // R4-fix2b: adena out of the warehouse for GM shop gear (the bank is the gear fund).
		GM_SHOP,
		/** G1b (owner 14.12): the gear of the plan a merchant of this town sells (AiTripGear; the GM shop closed, or the merchant cheaper). */
		GEAR_SHOP,
		TRAVEL,
		/** ADR-0076 (owner quiz 16.12): a C piece for crystals in the Luxury Shop of Giran (AiTripGear) - before the steps that spend the crystals on shots and crafts. */
		LUXURY,
		/**
		 * ADR-0087 (owner quiz 19.12, round 5): the GM shop closed - the leader buys the item of the clan level 3-5 at the Luxury trader
		 * of Giran (bots only, AiClanLife.doLuxury; the trip goes to Giran for it).
		 */
		CLAN_LUXURY,
		/** ADR-0087: the clan level at a village master of Giran - CLAN_MASTER waited for the item (or its town had no master). */
		CLAN_GIRAN,
		MARKET_BUY,
		/** Core 14.11: buy missing goal items from another bot - it comes to this town (AiMarket, AiMeet sale). */
		BOT_MARKET,
		WAREHOUSE_OUT,
		/** Core 14.11: the goal's materials out of the warehouse, the crystals / gemstones it lacks from the GM shop / a merchant. */
		CRAFT_BUY,
		CRYSTALLIZE,
		CRAFT,
		/** Core 14.11: blacksmith - a crafted Sealed piece unsealed, the special ability on the weapon (AiCraft.smithJobs). */
		SMITH,
		MARKET_SELL,
		WAREHOUSE_IN,
		/** Core 07.11d: Miss Queen's weapon coupon, the Shadow coupons of a class change - taken and traded for a weapon of the role. */
		COUPON,
		EQUIP,
		DONE
	}
	
	/** Core 08.11: a bag still full after a trip starts no trip for this long. */
	private static final long FULL_RETRY_MS = 30 * 60_000L;
	private long _fullIgnoredUntil;
	/** Core 01.12c: the bag's slots in the debug log at most this often (BAG N/limit, BAG OVER LIMIT). */
	private static final long BAG_LOG_MS = 10 * 60_000L;
	private long _lastBagLog;
	/** Core 01.12c: this trip's unload - the bag's stacks at the start, the stacks sold and stored; the warehouse visited for room before the shop. */
	private int _bagStart;
	private int _soldStacks;
	private int _storedStacks;
	private boolean _roomTried;
	/** Core 05.12: the Market was searched for the consumables of this trip (AiSupplyShare.buyOnMarket). */
	private boolean _marketTried;
	/**
	 * Core 07.12 (user quiz 07.12): the SHOP step flies to this town for what nobody sells here (-1 - not flying); once a trip
	 * ({@code _shopTravelled}); {@code _shopWhy} - why the rest of the list was not bought (the INFO line of AiSupply.Meter#unsold).
	 */
	private int _shopTown = -1;
	private boolean _shopTravelled;
	private String _shopWhy = "";

	
	/** Core 07.11d: what the COUPON step does at {@code npc}: take the {@code giver}'s coupon, or trade {@code coupon} for {@code product}. */
	private record CouponTask(Npc npc, AiData.CouponGiver giver, int coupon, int product)
	{
	}
	
	private static final long WALK_STEP_TIMEOUT_MS = 10 * 60_000; // Walking to a town can take minutes.

	private final AiBot _bot;
	private final AiGoals _goals;
	private final AiTripGear _gear; // G1b: the steps GM_SHOP and GEAR_SHOP.
	private AiBrain.TripPlan _trip;
	private boolean _forced;
	private boolean _escapeTried;
	/** ADR-0055 (owner quiz 12.12): readings of one ESCAPE step - a reading broken by a fight is repeated up to this many. */
	static final int ESCAPE_READS = 3;
	private int _escapeReads;
	/** ADR-0055: the walk out of a ground the escape returns to found no way (the step reads where it stands); its line was logged. */
	private boolean _escapeWalkBlocked;
	private boolean _escapeWalkLogged;
	/** Core 07.11d: coupon givers / coupons tried during this trip (a refused giver is not asked again). */
	private final Set<Integer> _couponTried = new HashSet<>();
	/** ADR-0107: the town the COUPON step flies to (-1 - none), once a trip; no trip of its own for a coupon before {@code _couponRetryAt}. */
	private int _couponTown = -1;
	private boolean _couponTravelled;
	private long _couponRetryAt;
	/** NPCs (object ids) the bot could not walk to during this trip. */
	private final Set<Integer> _unreachable = new HashSet<>();
	private TripStep _tripStep;
	private long _tripStarted;
	private long _stepStarted;
	private long _nextTripCheck = System.currentTimeMillis() + 30_000;
	private long _lastTripStart; // 0 = no trip yet since login.
	private long _giftUntil; // R4-fix2: until then own trips ignore the hourly limit (money from a player).
	private static final long GIFT_WINDOW_MS = 10 * 60_000;
	/** R4-fix2: a bot that is in town anyway restocks at most this often without a real need. */
	private static final long IN_TOWN_TRIP_MS = 15 * 60_000;
	private long _lastKarmaLog; // R4: "no trips with karma" debug line at most every 5 min.
	private final Map<Integer, Integer> _toBuy = new HashMap<>();
	private final List<Integer> _toCraft = new ArrayList<>();
	private volatile AiBrain.Wish _wish = new AiBrain.Wish(Map.of(), List.of());
	private volatile Set<Integer> _wishZones = Set.of();
	private long _lastMarket;
	/** Core 15.11: the town the RECOVERY step travels to (-1 = here / not chosen yet) and the last scroll read. */
	private int _recoveryTown = -1;
	private long _recoveryRead;
	private int _recoveryFails;
	/** Core 14.11: the bot sale of this trip (AiMeet) - null before it starts / after it ended. */
	private AiMeet.Meeting _sale;
	private AiMarket.Offer _saleOffer;
	private int _salePrice;
	private int _saleTown = -1;
	/** Core 14.11: CRAFT_BUY - goods still to buy for the goal (item -> count), null = not planned yet. */
	private Map<Integer, Integer> _goalBuy;
	/**
	 * Core 06.12c: what the crafts of this trip before the goal change in its ingredients (item -> after - before, only non-zero; below 0 -
	 * an earlier craft eats it) - AiCraftChain.afterCrafts over _toCraft.
	 */
	private Map<Integer, Integer> _goalMade = Map.of();
	private boolean _goalOut;
	/** S (owner quiz 14.12): the shots' kit of this trip (AiShotKit) with its crafts left; null - none. */
	private AiShotKit.Kit _kit;
	/** ADR-1011: the SHOP step goes on at the merchant of D gear - pieces to break for the Market (AiCrystalWork.sells). */
	private boolean _crystalSale;
	/** Core 14.11: SMITH - the jobs of this visit, worked one by one. */
	private List<AiCraft.SmithJob> _smithJobs;
	private long _lastWtb;
	private long _marketUntil;
	private Location _storeSpot;
	
	AiTrip(AiBot bot, AiGoals goals)
	{
		_bot = bot;
		_goals = goals;
		_gear = new AiTripGear(bot, this);
	}

	boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	/** AiCrystalWork (ADR-1010): something was done - the clock of the step starts again. */
	void acted()
	{
		_stepStarted = System.currentTimeMillis();
	}

	/** Core 16.11e: the bag's adena without the money the bot owes live players (buffs paid and not given - kept aside for them). */
	static int spendable(Player me)
	{
		return Math.max(0, me.getAdena() - AiBuffs.owedBy(me.getName()));
	}

	void dbg(String category, String message)
	{
		AiDebugLog.log(_bot.getName(), category, message);
	}

	private static String npcText(Player me, Npc npc)
	{
		return npc == null ? "NOT FOUND" : AiBot.describeObject(me, npc) + " npcId " + npc.getId();
	}

	/** ", trip STEP 12s/340s" while a town trip runs, else "" (for the debug STATE / IDLE / STUCK lines). */
	synchronized String debugTrip()
	{
		if (_trip == null)
		{
			return "";
		}
		final long now = System.currentTimeMillis();
		return ", trip " + _tripStep + " " + ((now - _stepStarted) / 1000) + "s/" + ((now - _tripStarted) / 1000) + "s" + (_marketUntil > now ? " store until +" + ((_marketUntil - now) / 1000) + "s" : "");
	}

	/** Called after a revive in town: the next tick checks right away whether to shop (the bot is in town anyway). */
	void checkTripSoon()
	{
		_nextTripCheck = 0;
	}

	/** ADR-0090: a running trip waits for the end of a party / raid / fight this long at most (ms), then it is dropped. */
	static final long PARTY_WAIT_MS = 2 * 60_000L;
	/** Since when the running trip waits in a party (0 - it does not). */
	private long _partyWaitSince;

	/** The rule of the wait (pure): the trip waited from {@code since} (0 - not yet) longer than {@value #PARTY_WAIT_MS} ms. */
	static boolean partyWaitOver(long since, long now)
	{
		return (since > 0) && ((now - since) > PARTY_WAIT_MS);
	}

	/** Core 27.11e: a running trip is dropped (a siege duty came: no shop / warehouse trip over it); the next check after the usual gap. */
	synchronized void drop(String why)
	{
		if (_trip == null)
		{
			return;
		}
		if (dbg())
		{
			dbg("TRIP", "TRIP DROPPED (" + why + ") at step " + _tripStep);
		}
		_trip = null;
		_nextTripCheck = System.currentTimeMillis() + TRIP_CHECK_MS;
		_bot.getMove().reset();
	}

	/**
	 * R4-fix2: a player gave the bot money - it spends it soon like a human (potions, shots, gear), the hourly limit does not
	 * apply for {@value #GIFT_WINDOW_MS} ms (30.10: Oleok got 10 000 adena and kept running around without potions).
	 */
	void giftReceived()
	{
		_nextTripCheck = 0;
		_giftUntil = System.currentTimeMillis() + GIFT_WINDOW_MS;
	}

	/** Chat command "go shopping": the next HUNT tick plans a trip now (the journal says so if nothing is needed). */
	synchronized void force()
	{
		_nextTripCheck = 0;
		_forced = true;
	}

	/** While the bot is not in HUNT mode (helping a player...) a running trip waits: its timers do not run out. */
	synchronized void pause()
	{
		if (_trip != null)
		{
			final long now = System.currentTimeMillis();
			_stepStarted = now;
			_tripStarted = Math.max(_tripStarted, now - (TRIP_TIMEOUT_MS / 2));
		}
	}

	public boolean isOnTrip()
	{
		return _trip != null;
	}

	/** What the trip is doing, in Russian for the chat persona, or {@code null} without a trip. */
	synchronized String activity()
	{
		if (_trip == null)
		{
			return null;
		}
		return switch (_tripStep)
		{
			case ESCAPE -> "идёшь в ближайший город за покупками (" + (_trip.reason().isEmpty() ? "продать хлам" : _trip.reason()) + ")";
			case SHOP -> _toBuy.isEmpty() ? "в городе идёшь к торговцу продать хлам" : _shopTown >= 0 ? "летишь через телепортистов в " + AiKb.townName(_shopTown) + " купить: " + describe(_toBuy) : "в городе идёшь к торговцу купить: " + describe(_toBuy);
			case RECOVERY -> "снимаешь штраф смерти: свитки восстановления (" + AiBrain.itemName(AiBrain.recoveryFor(_bot.getPlayer() == null ? 1 : _bot.getPlayer().getLevel())) + ")" + (_recoveryTown >= 0 ? ", летишь за ними в " + AiKb.townName(_recoveryTown) : "");
			case BANK_OUT -> "идёшь к кладовщику взять из копилки на шмот";
			case SUPPLY_BANK -> "идёшь к кладовщику взять из копилки на заряды и банки";
			case CLAN_WH -> "идёшь к кладовщику: дела клана (взнос, склад клана)";
			case CLAN_GEAR -> "идёшь к торговцу за вещью, которую оплачивает казна клана";
			case CLAN_SHOP -> "идёшь в ГМ-шоп за вещами для клана";
			case CLAN_MASTER, CLAN_GIRAN -> "идёшь к магистру: уровень клана и клановые умения";
			case CLAN_LUXURY -> "идёшь к торговцу Luxury в Гиране за предметом на уровень клана";
			case GM_SHOP -> "идёшь в ГМ-шоп за экипировкой";
			case GEAR_SHOP -> "идёшь к торговцу за экипировкой";
			case TRAVEL -> "добираешься до Гирана через телепортистов";
			case LUXURY -> "идёшь в Luxury Shop Гирана за " + AiBrain.itemName(_trip.luxury());
			case MARKET_BUY -> "ищешь на рынке Гирана: " + describe(_wish.missing());
			case BOT_MARKET -> "покупаешь у другого бота то, чего не хватает на " + String.join(", ", _wish.targets());
			case CRAFT_BUY -> "докупаешь кристаллы и материалы на " + String.join(", ", _wish.targets());
			case SMITH -> "у кузнеца: распечатать вещь / вставить SA в оружие";
			case WAREHOUSE_OUT, WAREHOUSE_IN -> "идёшь к кладовщику (склад)";
			case COUPON -> "идёшь менять купон на оружие";
			case CRYSTALLIZE, CRAFT -> "крафтишь у крафтеров на площади Гирана";
			case MARKET_SELL -> "сидишь в личной лавке на площади Гирана";
			case EQUIP, DONE -> "переодеваешься в купленное";
		};
	}

	/** ADR-0076: the shot kit of this trip still to be crafted (CRYSTALLIZE), {@code null} - none; the step LUXURY leaves its crystals and fee. */
	AiShotKit.Kit kit()
	{
		return _kit;
	}

	/** Nearest NPC of the filter within the search range that the bot has not failed to reach during this trip. */
	Npc find(Player me, Predicate<Npc> filter)
	{
		return AiSocial.findNpc(me, NPC_SEARCH_RANGE, n -> !_unreachable.contains(n.getObjectId()) && !AiLearned.isNpcBanned(n.getId()) && filter.test(n)); // R4-fix P2: banned for every bot
	}
	
	/** Craft goal and what is missing for it (for the chat persona and //aibot list). */
	public AiBrain.Wish getWish()
	{
		return _wish;
	}
	
	/** Zones where wished items drop / are spoiled (AiBot prefers them when choosing where to hunt). */
	public Set<Integer> getWishZones()
	{
		return _wishZones;
	}
	
	private long minutesSinceMarket()
	{
		return _lastMarket == 0 ? Long.MAX_VALUE / 2 : (System.currentTimeMillis() - _lastMarket) / 60_000;
	}

	/** One snapshot per trip check of a bot at C-grade levels. */
	private void logCGradeTrip(Player me, AiBrain.Snapshot snap, AiBrain.TripPlan planned, String need, String decision)
	{
		final AiData.GearPlan outfit = snap.profile() == null ? null : snap.profile().plan(AiBrain.gradeForLevel(snap.level()));
		final Map<Integer, Integer> bag = snap.bag();
		final Map<Integer, Integer> warehouse = snap.wh();
		dbg("TRIP", "C_GRADE level=" + snap.level() + " class=" + me.getPlayerClass() + " professionTier=" + me.getPlayerClass().level() + " at=" + AiBot.pos(me)
			+ " professionFund=" + snap.professionFund() + " professionByQuest=" + snap.profByQuest() + " adena=" + me.getAdena() + " adenaAfterDebts=" + snap.adena() + " bank=" + snap.bank() + " travelReserve=" + snap.travelReserve()
			+ " crystalsBagD=" + bag.getOrDefault(AiPet.CRYSTAL_D, 0) + " crystalsBagC=" + bag.getOrDefault(AiPet.CRYSTAL_C, 0)
			+ " crystalsWarehouseD=" + warehouse.getOrDefault(AiPet.CRYSTAL_D, 0) + " crystalsWarehouseC=" + warehouse.getOrDefault(AiPet.CRYSTAL_C, 0)
			+ " weaponId=" + weaponId(me) + " weaponGrade=" + snap.weaponGrade() + " armorTargets=" + (outfit == null ? "[]" : "[" + outfit.set1Name() + ", " + outfit.set2Name() + "]")
			+ " plannedTownGear=" + planned.gmGear().stream().map(AiBrain::itemName).toList() + " plannedLuxury=" + (planned.luxury() == 0 ? "none" : AiBrain.itemName(planned.luxury()))
			+ " luxuryPaused=" + snap.luxuryOff() + " plannedGiran=" + planned.giran() + " plannedBankOut=" + planned.fromBank() + " decision=" + decision + " need=" + need + " plan=" + planned.reason());
	}
	
	/**
	 * HUNT mode: every {@value #TRIP_CHECK_MS} ms update the craft wish list and decide (AiBrain.planTrip) whether to go to town;
	 * then run the trip step by step.
	 * @return {@code true} while a trip is running (the hunt logic is paused)
	 */
	synchronized boolean tick()
	{
		final Player me = _bot.getPlayer();
		final long now = System.currentTimeMillis();
		if (me.isInParty() || _bot.getCombat().isGroupBusy())
		{
			// Never leave a party / raid / event / siege / fight; a running trip waits (R4) - but not for ever. ADR-0090 (run 20.12: nine
			// bots taken by a raid in the middle of a trip stood up to 2.3 hours in the raid's party, their own parties with them): a trip
			// waiting longer than PARTY_WAIT_MS is dropped, the next check plans a new one when the bot is free.
			if (_trip == null)
			{
				_partyWaitSince = 0;
				return false;
			}
			if (partyWaitOver(_partyWaitSince, now))
			{
				_partyWaitSince = 0;
				drop("ждал в пати дольше " + (PARTY_WAIT_MS / 60_000) + " мин");
				return false;
			}
			_partyWaitSince = _partyWaitSince == 0 ? now : _partyWaitSince;
			return true;
		}
		_partyWaitSince = 0;
		if (_trip != null)
		{
			if (_bot.isUnderAttack())
			{
				// Attacked on the way: fight back like a player (autoplay), the trip waits.
				if (dbg() && !me.isAutoPlaying())
				{
					dbg("TRIP", "trip step " + _tripStep + " PAUSED: attacked - fighting back (target " + AiBot.describeObject(me, me.getTarget()) + ")");
				}
				_bot.fightBack(); // R4-fix2: escape when about to die, the attacker first.
				_stepStarted = now;
				return true;
			}
			if (me.isAutoPlaying() && (me.getTarget() instanceof Creature c) && !c.isAlikeDead() && c.isMonster())
			{
				_stepStarted = now;
				return true; // Finish the monster the autoplay is fighting.
			}
			_bot.setHunting(false);
		}
		else
		{
			if (me.isInCombat() || (now < _nextTripCheck))
			{
				return false;
			}
			bagLog(me, now);
			if ((me.getKarma() > 0) && !_forced)
			{
				// A red name: guards attack in town and gatekeepers refuse (AltKarmaPlayerCanUseGK = False) - burn the karma on monsters first.
				// Core 03.12 (user quiz 03.12): out of potions / shots - its party / clan / friends are asked to bring them (AiKarma).
				AiKarma.askSupplies(_bot, me, AiSocial.snapshot(me, minutesSinceMarket(), Set.of()));
				if (dbg() && ((now - _lastKarmaLog) > 300_000))
				{
					_lastKarmaLog = now;
					dbg("TRIP", "no town trips with karma " + me.getKarma() + " - hunts monsters to wash it off");
				}
				_nextTripCheck = now + TRIP_CHECK_MS;
				return false;
			}
			_nextTripCheck = now + TRIP_CHECK_MS;
			_bot.equipBestNow(); // Loot worth wearing needs no trip.
			final AiBrain.Wish wish = AiBrain.wishlist(AiSocial.snapshot(me, minutesSinceMarket(), Set.of()), _bot.getName(), _bot.getSupply().rates().income()); // Core 06.12c: the jewels by the means.
			final Set<Integer> zones = AiBrain.wishZones(wish, AiSpoilRule.canSpoil(me)); // ADR-0108: a place where it is only spoiled - for who knows Spoil.
			if (!zones.equals(_wishZones))
			{
				_wishZones = zones;
				_bot.forgetZone(); // Re-choose the hunting zone with the new preference.
				if (!wish.targets().isEmpty())
				{
					LOGGER.info("AiBot: " + _bot.getName() + " now works towards " + wish.targets() + ", missing " + describe(wish.missing()) + ".");
				}
			}
			_wish = wish;
			AiBrain.Snapshot snap = AiSocial.snapshot(me, minutesSinceMarket(), wish.items());
			if (snap.full() && (now < _fullIgnoredUntil))
			{
				snap = snap.withoutFull(); // Core 08.11: the last trip could not lighten the bag - no new trip for it yet.
			}
			AiGearDeal.noteSaving(_bot.getName(), snap); // ADR-0074 (second pass 16.12): the Market knows of the weapon the bot saves for.
			// Core 05.12: the meter of the consumables (use per hour, income per hour) - Core 06.12: read by AiBot over the hours of fighting.
			final AiSupply.Rates rates = _bot.getSupply().rates();
			AiBrain.TripPlan plan = _gear.unpaused(AiBrain.planTrip(snap, _bot.getCareer().saveShare(), rates, _gear.weaponUnsold())); // G1b: no gear nobody here sold.
			// Core 14.11: the craft goal ready to be made, a blacksmith job, a bot that sells missing goal items.
			final int readyCost = AiCraftChain.readyCost(snap, wish);
			final boolean craftReady = (readyCost >= 0) && !AiGearDeal.jewelWaits(snap, wish.item(), readyCost); // ADR-0074 (owner quiz 16.12): a jewel waits for the weapon.
			final List<AiCraft.SmithJob> smithJobs = new ArrayList<>(AiCraft.smithJobs(snap, weaponId(me)));
			final AiCraft.SmithJob augment = AiEnchant.augmentJob(me); // Core 28.11b: a life stone for the weapon (town blacksmith).
			if ((augment != null) && !AiCraft.waitsForWeapon(augment, snap)) // ADR-0074: a paid re-roll waits for the weapon.
			{
				smithJobs.add(augment);
			}
			final Map<Integer, Integer> botWanted = AiMarket.wanted(wish);
			final boolean botDeal = false; // Core 15.11e: bot sales go through the Market (AiBazaarBot), not a meeting in town.
			if (craftReady || !smithJobs.isEmpty() || botDeal)
			{
				plan = plan.withCraft(craftReady, !smithJobs.isEmpty(), botDeal, (craftReady ? "craft " + wish.targets() : "") + (smithJobs.isEmpty() ? "" : " smith " + smithJobs.stream().map(AiCraft.SmithJob::what).toList()) + (botDeal ? " bots sell " + describe(botWanted) : ""));
			}
			// Core 28.11b (user quiz 28.11: "a burnt weapon - put on another one from the warehouse"): the warehouse holds a better piece.
			final List<Item> whGear = AiSocial.warehouseGear(me, snap.profile());
			if (!whGear.isEmpty())
			{
				plan = plan.withWarehouse("со склада: " + whGear.stream().map(it -> it.getTemplate().getName()).toList());
			}
			// A3 (owner quiz 14.12 evening): the enchant spare of a worn piece lies in the warehouse - the trip takes it (AiSocial.takeUseful).
			final List<Item> spareWh = AiEnchantSpare.sparesInWarehouse(me);
			if (!spareWh.isEmpty())
			{
				plan = plan.withWarehouse("запасная для заточки со склада: " + spareWh.stream().map(it -> it.getTemplate().getName() + " +" + it.getEnchantLevel()).toList());
			}
			// ADR-0107 (run 24.12: 439 of 483 bots never traded the 15 coupons of their class change): the coupons stored before come back with
			// any trip, all at once; in a town the bot always takes a whole spare, outside it goes only when its last weapon runs out (AiBrain.couponDue).
			if (!AiSocial.couponsInWarehouse(me).isEmpty())
			{
				plan = plan.withWarehouse("купоны на оружие со склада");
			}
			if (now >= _couponRetryAt)
			{
				_couponTried.clear(); // What the last trip tried does not close this one (giverOpen).
			}
			final String couponNeed = now < _couponRetryAt ? null : couponNeed(me, me.isInsideZone(ZoneId.PEACE));
			final boolean couponDue = couponNeed != null;
			if (couponDue)
			{
				plan = plan.withWarehouse(couponNeed);
			}
			// R4-fix P3: own trips only by need (supplies running out, full bag); gear, crafts, bank and market go along.
			// R4-fix2: also gear for an empty slot / a much better weapon, and the death penalty (AiBrain.tripNeed / gearNeed).
			String need = _forced ? "попросили" : AiBrain.tripNeed(snap, rates);
			// Core 05.12 (user quiz 05.12, round 3): a trip for the consumables is a decision point - the code goes; a model may answer later.
			final AiSupply.Line low = _forced ? null : AiSupply.needed(snap, rates, Math.max(0, snap.adena() - snap.travelReserve()), snap.bank());
			if ((need != null) && (low != null) && need.equals(AiSupply.words(low)))
			{
				final int pick = AiSupply.decide(_bot, new AiSupply.Decision(_bot.getName(), "supply trip", List.of("в город сейчас: " + need, "дотянуть до следующего похода"), 0, "stock " + low.target() + ", trip below " + low.tripBelow() + ", " + Math.round(low.perHour()) + "/h, " + _bot.getSupply().describe()));
				if (pick == 1)
				{
					need = null;
				}
			}
			if (need == null)
			{
				need = AiBrain.gearNeed(snap, plan);
			}
			if ((need == null) && !whGear.isEmpty() && (AiSocial.bareSlot(me) || _bot.getEnchant().burntRecently()))
			{
				need = "сгорело " + _bot.getEnchant().burnt() + " - на складе есть " + whGear.get(0).getTemplate().getName(); // Core 28.11b
			}
			if ((need == null) && couponDue)
			{
				need = couponNeed; // ADR-0107
			}
			if ((need == null) && craftReady)
			{
				need = "всё на " + wish.targets() + " собрано - в Гиран к крафтерам"; // Core 14.11
			}
			if ((need == null) && !smithJobs.isEmpty())
			{
				need = "к кузнецу: " + smithJobs.get(0).what();
			}
			if ((need == null) && botDeal)
			{
				need = "у ботов есть " + describe(botWanted) + " - куплю в городе";
			}
			if ((need == null) && me.isInsideZone(ZoneId.PEACE) && !plan.isEmpty() && ((now - _lastTripStart) > IN_TOWN_TRIP_MS))
			{
				need = "уже в городе (после смерти или по дороге) - заодно закуплюсь"; // R4-fix2: like a player after a revive.
			}
			// Core 18.11c: the clan leader's errand (the treasury holds the goal) - a trip of its own (clan warehouse, GM shop, master).
			if (need == null)
			{
				final String clanNeed = AiClanLife.tripNeed(_bot);
				if (clanNeed != null)
				{
					need = clanNeed;
					if (plan.isEmpty())
					{
						plan = new AiBrain.TripPlan(Map.of(), List.of(), List.of(), false, 0, true, false, "дела клана", 0, 0, 0);
					}
				}
			}
			final AiBrain.TripPlan considered = plan;
			if (!plan.isEmpty() && (need == null))
			{
				if (dbg())
				{
					dbg("TRIP", "trip possible (\"" + plan.reason() + "\") but NOT NEEDED (potions/shots enough, bag not full) - keeps hunting; gear and the bank wait for a real trip");
				}
				plan = AiBrain.TripPlan.NONE;
			}
			final long sinceLast = now - _lastTripStart;
			// R4-fix2: already in town (after a death, an escape) or just given money - no reason to wait for the hourly limit.
			final boolean cheap = me.isInsideZone(ZoneId.PEACE) || (now < _giftUntil);
			// R4-fix2b: urgent after AiCoach found "died without potions / shots" or "died undergeared" (and gear is affordable).
			// Core 28.11b: a burnt piece (enchant) or a bare weapon / body slot - its replacement does not wait for the hourly trip.
			// Core 01.12c (bug report 01.12 #1): a bag at 80 %+ of its slots - the unload does not wait for the hourly pause (AiBag.unloadNow).
			final boolean bagUrgent = AiBag.unloadNow(AiBag.stacks(me), me.getInventoryLimit(), now, _fullIgnoredUntil);
			final boolean urgent = bagUrgent || couponDue || AiClanLife.errandUrgent(_bot) || AiBrain.tripUrgent(snap, rates) || _bot.getHunt().diedWithoutSupplies() || (_bot.getHunt().diedUndergeared() && (AiBrain.gearNeed(snap, plan) != null)) || ((_bot.getEnchant().burntRecently() || AiSocial.bareSlot(me)) && (!whGear.isEmpty() || (AiBrain.gearNeed(snap, plan) != null)));
			final boolean weaponDue = AiGearDeal.weaponTripDue(snap, plan.gmGear(), sinceLast); // ADR-0074 (owner quiz 16.12): the money for the weapon is there - at once.
			final boolean tooSoon = !plan.isEmpty() && !_forced && !cheap && !urgent && !weaponDue && (_lastTripStart > 0) && (sinceLast < TRIP_MIN_INTERVAL_MS);
			if ((snap.level() >= 40) && (snap.level() < 52) && dbg())
			{
				logCGradeTrip(me, snap, considered, need, tooSoon ? "THROTTLED" : plan.isEmpty() ? "NO_TRIP" : "START");
			}
			if (tooSoon)
			{
				if (dbg())
				{
					dbg("TRIP", "trip wanted (\"" + plan.reason() + "\") but the last one started " + (sinceLast / 60_000) + " min ago - next own trip in " + ((TRIP_MIN_INTERVAL_MS - sinceLast) / 60_000) + " min");
				}
				return false;
			}
			if (dbg())
			{
				dbg("TRIP", "trip check at " + AiBot.pos(me) + ": Lv " + snap.level() + ", adena " + snap.adena() + ", junk " + snap.junk() + ", to store " + snap.toStore() + ", tradeables " + snap.tradeables() + ", bag full " + snap.full() + ", weapon grade " + snap.weaponGrade() + ", minutes since market " + (snap.minutesSinceMarket() > 100000 ? "never" : snap.minutesSinceMarket()) + ", craft goal " + wish.targets() + " missing " + describe(wish.missing()) + " -> " + (plan.isEmpty() ? "NO TRIP" : "TRIP"));
			}
			if (plan.isEmpty())
			{
				if (_forced)
				{
					_bot.event("shop", "проверил сумку: покупать в городе сейчас ничего не нужно");
				}
				_forced = false;
				return false;
			}
			if (AiClanLife.luxuryWork(_bot))
			{
				// ADR-0087 (owner quiz 19.12, round 5): the GM shop closed - the item of the clan level is at the Luxury trader of Giran.
				plan = plan.toGiran("за предметом на уровень клана - к торговцу Luxury");
			}
			// ADR-0101 (owner quiz 23.12): the pieces of the owner's list (ADR-0103) become crystals - a crystallizer breaks its own here, the others (and what
			// is above its skill) go through the Supply Crafter of Giran.
			final int lowLeft = AiCrystal.breakOwn(_bot, me, wish.items());
			if ((lowLeft > 0) && !plan.giran())
			{
				plan = plan.toGiran("разбить на кристаллы вещи из списка: " + lowLeft);
			}
			_forced = false;
			_escapeTried = false;
			_escapeReads = 0;
			_escapeWalkBlocked = false;
			_escapeWalkLogged = false;
			_unreachable.clear();
			_couponTried.clear();
			_couponTown = -1;
			_couponTravelled = false;
			_couponRetryAt = couponDue ? now + TRIP_MIN_INTERVAL_MS : _couponRetryAt; // ADR-0107: only after a failure - an exchange clears it (couponStep).
			_gear.reset();
			_bot.getMove().reset();
			_trip = plan;
			_crystalSale = false;
			_bot.getSupply().paid(AiSupply.thriftCost(snap, rates, plan.supplies())); // ADR-1011: the allowance of a bot not dressed yet.
			_toBuy.clear();
			_toBuy.putAll(plan.supplies());
			_toCraft.clear();
			_toCraft.addAll(plan.crafts());
			_sale = null;
			_saleOffer = null;
			_goalBuy = null;
			_goalMade = Map.of();
			_goalOut = false;
			_kit = null;
			_smithJobs = null;
			_recoveryTown = -1;
			_recoveryRead = 0;
			_bagStart = AiBag.stacks(me);
			_soldStacks = 0;
			_storedStacks = 0;
			_roomTried = false;
			_marketTried = false;
			_shopTown = -1;
			_shopTravelled = false;
			_shopWhy = "";
			_tripStarted = now;
			_lastTripStart = now;
			_tripStep = TripStep.ESCAPE;
			_stepStarted = now;
			_bot.setHunting(false);
			_bot.stand();
			LOGGER.info("AiBot: " + _bot.getName() + " goes to town (" + need + "):" + (plan.reason().isEmpty() ? "" : " " + plan.reason()) + (plan.sellJunk() > 0 ? ", sell " + plan.sellJunk() + " items" : "") + (plan.warehouse() ? ", warehouse" : "") + ".");
			if (dbg())
			{
				dbg("TRIP", "TRIP START from " + AiBot.pos(me) + ": NEED \"" + need + "\", plan \"" + plan.reason() + "\", supplies " + describe(plan.supplies()) + ", GM gear " + plan.gmGear() + (plan.luxury() == 0 ? "" : " (in the Luxury Shop: " + AiBrain.itemName(plan.luxury()) + ")") + ", crafts " + plan.crafts() + ", giran " + plan.giran() + ", sell junk " + plan.sellJunk() + ", warehouse " + plan.warehouse() + ", market " + plan.market());
			}
		}
		final boolean holding = ((_tripStep == TripStep.MARKET_SELL) && (_marketUntil > now)) || ((_tripStep == TripStep.BOT_MARKET) && (_sale != null)); // Core 14.11: a bot sale may take 15 min.
		final long stepTimeout = (_tripStep == TripStep.ESCAPE) || (_tripStep == TripStep.TRAVEL) || (_tripStep == TripStep.RECOVERY) || (_tripStep == TripStep.LUXURY) || ((_tripStep == TripStep.SHOP) && (_shopTown >= 0)) || ((_tripStep == TripStep.COUPON) && (_couponTown >= 0)) ? WALK_STEP_TIMEOUT_MS : TRIP_STEP_TIMEOUT_MS; // Core 07.12: SHOP flying to a seller's town. ADR-0076: LUXURY walks to three NPCs.
		if (!holding && (((now - _tripStarted) > TRIP_TIMEOUT_MS) || ((now - _stepStarted) > stepTimeout)))
		{
			LOGGER.info("AiBot: " + _bot.getName() + " gives up trip step " + _tripStep + " (timeout).");
			if (dbg())
			{
				dbg("TRIP", "TIMEOUT step " + _tripStep + " after " + ((now - _stepStarted) / 1000) + " s (trip " + ((now - _tripStarted) / 1000) + " s) at " + AiBot.pos(me) + ", last order: " + _bot.debugLastMove());
			}
			if (_tripStep == TripStep.MARKET_SELL)
			{
				AiSocial.closeStore(me);
			}
			if (_tripStep == TripStep.LUXURY)
			{
				luxuryMissed("the step timed out");
			}
			nextStep();
		}
		if (me.isTeleporting())
		{
			return true;
		}
		switch (_tripStep)
		{
			case ESCAPE:
			{
				escapeStep(me);
				break;
			}
			case SHOP:
			{
				shopStep(me);
				break;
			}
			case RECOVERY:
			{
				recoveryStep(me);
				break;
			}
			case CLAN_WH:
			{
				final Npc keeper = find(me, Npc::isWarehouse);
				if ((keeper == null) || walkTo(me, keeper))
				{
					if (keeper != null)
					{
						// ADR-0088: with the prices of this town's merchants - the treasury may order a piece for the first of the queue.
						for (String line : AiClanLife.doWh(_bot, me, keeper, new AiClanFund.Town(id -> _gear.priceHere(me, id), AiClanFund.slotsOf(_trip.gmGear()))))
						{
							_bot.event("clan", line);
						}
					}
					nextStep();
				}
				break;
			}
			case CLAN_GEAR:
			{
				if (_gear.clanStep(me, AiClanFund.order(_bot))) // ADR-0088: AiTripGear - the treasury pays at the merchant.
				{
					nextStep();
				}
				break;
			}
			case CLAN_SHOP:
			{
				final Npc shop = find(me, n -> n.getId() == GM_SHOP);
				if ((shop == null) || walkTo(me, shop))
				{
					if (shop != null)
					{
						for (String line : AiClanLife.doShop(_bot, me, shop))
						{
							_bot.event("clan", line);
						}
					}
					nextStep();
				}
				break;
			}
			case CLAN_LUXURY:
			{
				final Npc trader = find(me, n -> n.getId() == AiTraders.LUXURY_NPC);
				if ((trader == null) || walkTo(me, trader))
				{
					if (trader != null)
					{
						for (String line : AiClanLife.doLuxury(_bot, me, trader)) // ADR-0087: the clan level item, the GM shop closed.
						{
							_bot.event("clan", line);
						}
					}
					else
					{
						if (dbg())
						{
							dbg("TRIP", "the Luxury trader " + AiTraders.LUXURY_NPC + " is not in reach of " + AiBot.pos(me) + " - the clan level item is not bought, the errand ends");
						}
						AiClanLife.luxuryMissed(_bot);
					}
					nextStep();
				}
				break;
			}
			case CLAN_MASTER:
			case CLAN_GIRAN:
			{
				final Npc master = find(me, n -> n instanceof org.l2jmobius.gameserver.entity.actor.instance.VillageMaster);
				if ((master == null) || walkTo(me, master))
				{
					if (master != null)
					{
						for (String line : AiClanLife.doMaster(_bot, me, master))
						{
							_bot.event("clan", line);
						}
					}
					nextStep();
				}
				break;
			}
			case SUPPLY_BANK:
			{
				final Npc keeper = find(me, Npc::isWarehouse);
				if ((keeper == null) || walkTo(me, keeper))
				{
					if (keeper != null)
					{
						final int taken = AiSocial.withdraw(me, 57, _trip.supplyFromBank(), keeper);
						if (taken > 0)
						{
							_bot.event("bank", "взял из копилки " + taken + " адены на заряды и банки");
						}
						recipesOut(me, keeper);
					}
					else if (dbg())
					{
						dbg("NPC", "SUPPLY_BANK: warehouse keeper NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me) + " - supplies only from the adena in the bag");
					}
					nextStep();
				}
				break;
			}
			case BANK_OUT:
			{
				final Npc keeper = find(me, Npc::isWarehouse);
				if ((keeper == null) || walkTo(me, keeper))
				{
					if (keeper != null)
					{
						final int taken = AiSocial.withdraw(me, 57, _trip.fromBank(), keeper);
						if (taken > 0)
						{
							_bot.event("bank", "взял из копилки " + taken + " адены на шмот");
						}
					}
					else if (dbg())
					{
						dbg("NPC", "BANK_OUT: warehouse keeper NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me) + " - gear only from the adena in the bag");
					}
					nextStep();
				}
				break;
			}
			case GM_SHOP:
			case GEAR_SHOP:
			{
				if (_gear.step(me, _tripStep == TripStep.GM_SHOP, _trip.townGear())) // G1b: AiTripGear. ADR-0076: without the piece of the Luxury Shop.
				{
					nextStep();
				}
				break;
			}
			case TRAVEL:
			{
				travelStep(me);
				break;
			}
			case LUXURY:
			{
				if (_gear.luxuryStep(me, _trip.luxury())) // ADR-0076: AiTripGear.
				{
					nextStep();
				}
				break;
			}
			case MARKET_BUY:
			{
				marketBuyStep(me);
				break;
			}
			case BOT_MARKET:
			{
				botMarketStep(me);
				break;
			}
			case WAREHOUSE_OUT:
			{
				warehouseOutStep(me);
				break;
			}
			case CRAFT_BUY:
			{
				craftBuyStep(me);
				break;
			}
			case CRYSTALLIZE:
			{
				final Npc crafter = find(me, n -> n.getId() == SUPPLY_CRAFTER);
				if (dbg() && (crafter == null))
				{
					dbg("NPC", "CRYSTALLIZE: Supply Crafter " + SUPPLY_CRAFTER + " NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me));
				}
				if ((crafter == null) || walkTo(me, crafter))
				{
					if (crafter != null)
					{
						// ADR-0101 (owner quiz 23.12): only the pieces of the owner's list (AiCrystal, ADR-0103); a crystallizer bot standing here takes them for a
						// tenth of the crystals first, the Supply Crafter breaks the rest for its fee.
						AiCrystal.orderNear(_bot, me, AiCrystal.candidates(me, _wish.items()), _wish.items(), false);
						for (Item item : AiCrystal.candidates(me, _wish.items()))
						{
							AiSocial.crystallize(me, item.getObjectId(), crafter);
						}
						final int unbroken = AiCrystal.notBroken(me, _wish.items()); // Review 23.12: no new trip through Giran for them (no loop).
						if (dbg() && (unbroken > 0))
						{
							dbg("SHOP", "CRYSTALLIZE: " + unbroken + " piece(s) of the list not broken (fee / bag) - sold as junk later, not a reason for Giran");
						}
						final AiData.Recipe shots = _kit != null ? _kit.recipe() : AiBrain.shotRecipe(AiBrain.shotFor(AiSocial.profile(me), AiSocial.weaponGrade(me))); // ADR-1011: the kit's own shots.
						int made = 0;
						for (; (shots != null) && (made < AiShotKit.craftsNow(_kit, shots)) && (AiSocial.missingForCraft(me, shots) == null); made++) // S: 3 without a kit, else its crafts left, 10 a tick
						{
							AiSocial.craft(me, shots, crafter);
						}
						_kit = AiShotKit.crafted(_bot, _kit, shots, made, (shots != null) && (AiSocial.missingForCraft(me, shots) == null));
						if (_kit != null)
						{
							break; // S: the rest of the kit's crafts on the next tick.
						}
						_toCraft.removeIf(id -> (shots != null) && (id == shots.id()));
					}
					nextStep();
				}
				break;
			}
			case CRAFT:
			{
				craftStep(me);
				break;
			}
			case SMITH:
			{
				smithStep(me);
				break;
			}
			case MARKET_SELL:
			{
				marketSellStep(me, now);
				break;
			}
			case WAREHOUSE_IN:
			{
				final Npc keeper = find(me, Npc::isWarehouse);
				if (dbg() && (keeper == null))
				{
					dbg("NPC", "WAREHOUSE_IN: warehouse keeper NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me));
				}
				if ((keeper == null) || walkTo(me, keeper))
				{
					if (keeper != null)
					{
						AiDwarfWork.atKeeper(_bot, me, keeper); // ADR-1009: a thing for others, everything for it is there.
						final Map<AiBrain.Use, List<Item>> bag = AiSocial.sortBag(me, AiSocial.profile(me), _wish.items());
						final List<Item> store = new ArrayList<>(bag.get(AiBrain.Use.STORE));
						store.addAll(bag.get(AiBrain.Use.TRADE));
						if (dbg())
						{
							dbg("WH", "WAREHOUSE_IN: " + store.size() + " item(s) to deposit (store " + bag.get(AiBrain.Use.STORE).size() + ", trade " + bag.get(AiBrain.Use.TRADE).size() + ")");
						}
						AiSocial.trash(me); // Core 28.11b: obsolete consumables nobody takes (beginner shots).
						final int n = AiSocial.deposit(me, store, keeper);
						_storedStacks += n; // Core 01.12c: for the unload line of the trip.
						if (n > 0)
						{
							LOGGER.info("AiBot: " + _bot.getName() + " stored " + n + " item(s) in the warehouse (now " + me.getWarehouse().getSize() + " stacks there).");
						}
						// Core 28.11b: the better gear of the warehouse (a burnt piece) and the enchant scrolls a worn piece takes - EQUIP puts it on.
						final List<String> taken = AiSocial.takeUseful(me, keeper);
						if (!taken.isEmpty())
						{
							_bot.event("bank", "забрал" + _bot.getPersona().g("", "а") + " со склада: " + String.join(", ", taken));
						}
						saveAdena(me, keeper);
					}
					nextStep();
				}
				break;
			}
			case COUPON:
			{
				couponStep(me);
				break;
			}
			case EQUIP:
			{
				_bot.equipBestNow();
				nextStep();
				break;
			}
			case DONE:
			default:
			{
				LOGGER.info("AiBot: " + _bot.getName() + " finished the town trip (adena " + me.getAdena() + ").");
				if (dbg())
				{
					dbg("TRIP", "TRIP DONE after " + ((now - _tripStarted) / 1000) + " s at " + AiBot.pos(me) + ", adena " + me.getAdena() + ", bag " + me.getInventory().getSize() + " stacks, warehouse " + me.getWarehouse().getSize() + " stacks");
				}
				// Core 08.11 (08.11: 1 594 trips for "bag full"; Halys went 201 times, the bag stayed at 90% load - nothing a shop or the
				// warehouse takes): still full after the trip -> the bag does not start a trip for 30 min; the heaviest stacks are logged.
				unloadLog(me);
				if (AiSocial.snapshot(me, minutesSinceMarket(), _wish.items()).full())
				{
					_fullIgnoredUntil = now + FULL_RETRY_MS;
					if (dbg())
					{
						dbg("TRIP", "bag STILL FULL after the trip (bag " + AiBag.stacks(me) + "/" + me.getInventoryLimit() + " stacks) - no trip for the bag for " + (FULL_RETRY_MS / 60_000) + " min; heaviest: " + AiSocial.heaviest(me, 6));
					}
					_bot.event("trip", "сумка всё ещё тяжёлая - сдать и продать нечего, пока охочусь так");
				}
				// Core 01.12c: a gift postponed for want of a bag slot (AiRevive mana potions, AiGearGift) - tried again after the unload.
				AiRevive.manaGiftSpawned(_bot, me);
				AiGearGift.spawned(_bot, me);
				// Core 07.12: what the SHOP step left on the list (its time ran out on the road / at an unreachable merchant) - not bought.
				if (!_toBuy.isEmpty())
				{
					markUnsold(me, "the shopping ran out of time");
				}
				_kit = AiShotKit.crafted(_bot, _kit, null, 0, false); // S: a kit not crafted to the end - the shots paused.
				// Core 05.12: the purchases are in the bag - the meter's next window starts here.
				final AiBrain.Snapshot after = AiSocial.snapshot(me, minutesSinceMarket(), _wish.items());
				_bot.getSupply().mark(now, after.bag(), AiSupply.tracked(after), me.getAdena());
				_trip = null;
				_nextTripCheck = now + TRIP_CHECK_MS;
				_bot.getMove().reset();
				_bot.event("trip", "закончил поход в город");
				_goals.setMode(AiGoals.Mode.HUNT, null);
				return false;
			}
		}
		return true;
	}
	
	/**
	 * Core 01.12c (bug report 01.12 #1, the user's quiz: the measure in the bots' debug log): the bag's slots once in {@value #BAG_LOG_MS}
	 * ms - {@code BAG N/limit}, {@code BAG OVER LIMIT N/limit} above the limit (the core drops every new stack then), and why a bag at 80 %+
	 * waits (the last unload did not bring it below - only kept items).
	 */
	private void bagLog(Player me, long now)
	{
		if (!dbg() || ((now - _lastBagLog) < BAG_LOG_MS))
		{
			return;
		}
		_lastBagLog = now;
		final int stacks = AiBag.stacks(me);
		final int limit = me.getInventoryLimit();
		dbg("WH", "BAG " + stacks + "/" + limit);
		if (stacks > limit)
		{
			dbg("WH", "BAG OVER LIMIT " + stacks + "/" + limit);
		}
		if (AiBag.mustUnload(stacks, limit) && (now < _fullIgnoredUntil))
		{
			dbg("WH", "BAG unload waits " + (((_fullIgnoredUntil - now) / 60_000) + 1) + " min more: the last trip did not bring the bag below " + AiBag.UNLOAD_PCT + "% (" + stacks + "/" + limit + ", the rest is kept)");
		}
	}

	/** Core 01.12c: the unload of this trip (a bag at 80 %+ at its start, or anything sold / stored) and what nobody took. */
	private void unloadLog(Player me)
	{
		final int limit = me.getInventoryLimit();
		if (!dbg() || (!AiBag.mustUnload(_bagStart, limit) && ((_soldStacks + _storedStacks) == 0)))
		{
			return;
		}
		final int stacks = AiBag.stacks(me);
		final int market = AiSocial.sortBag(me, AiSocial.profile(me), _wish.items()).get(AiBrain.Use.TRADE).size();
		dbg("WH", "BAG unloaded: " + _bagStart + " -> " + stacks + " stacks (sold " + _soldStacks + ", stored " + _storedStacks + ", market " + market + ", kept " + (stacks - market) + ")");
		final List<Item> stuck = AiSocial.stuckInBag(me, _wish.items());
		if (!stuck.isEmpty())
		{
			dbg("WH", "BAG kept, nobody takes it (no merchant, no warehouse slot): " + stuck.size() + " stack(s) - " + stuck.stream().limit(8).map(it -> it.getTemplate().getName() + " x" + it.getCount()).toList());
		}
	}

	/**
	 * ADR-0078 (owner quiz 17.12: "the warehouse too - on the way"): at a warehouse keeper the trip visits anyway BEFORE its SHOP step
	 * (SUPPLY_BANK, the room before SHOP - after SHOP nobody buys them on this trip, and a bag near its limit starts a trip of its own), the
	 * stored recipes nobody needs (AiMarket.toMerchant against the bot's whole need - AiMarket.needs; not of a live lot of the bot) come out
	 * for the merchant, as many as the bag takes (AiSocial.withdraw - AiBag.roomToTake): the SHOP step ahead sells them. No step, no visit
	 * and no trip of their own.
	 */
	private void recipesOut(Player me, Npc keeper)
	{
		final List<String> taken = new ArrayList<>();
		final Set<Integer> needs = AiMarket.needs(_wish);
		for (Item it : new ArrayList<>(me.getWarehouse().getItems()))
		{
			if (AiMarket.toMerchant(me.getObjectId(), it.getId(), needs) && !AiMarket.inOwnLot(me.getObjectId(), it.getId())) // A shot recipe too, after its term on the Market.
			{
				final String name = it.getTemplate().getName();
				final int n = AiSocial.withdraw(me, it.getId(), it.getCount(), keeper);
				if (n <= 0)
				{
					break; // The bag has no room left for them.
				}
				taken.add(name + " x" + n);
			}
		}
		if (dbg() && !taken.isEmpty())
		{
			dbg("WH", "RECIPES out of the warehouse for the merchant (ADR-0078): " + taken);
		}
	}

	private static String describe(Map<Integer, Integer> items)
	{
		final List<String> names = new ArrayList<>();
		for (Map.Entry<Integer, Integer> e : items.entrySet())
		{
			final AiData.Good g = AiData.getGood(e.getKey());
			names.add((g != null ? g.name() : String.valueOf(e.getKey())) + " x" + e.getValue());
			if (names.size() >= 6)
			{
				names.add("...");
				break;
			}
		}
		return String.join(", ", names);
	}
	
	/**
	 * Savings for future crafts (AiBrain.SAVE_SHARE of the free adena, planned at the trip start): never more than what is left
	 * above the road reserve and the deposit fee after the shopping.
	 */
	private void saveAdena(Player me, Npc keeper)
	{
		final int planned = _trip.saveAdena();
		if (planned <= 0)
		{
			return;
		}
		final int free = spendable(me) - AiRoutes.travelReserve(me.getLevel(), me.getX(), me.getY(), me.getAdena()) - 30; // Core 16.11e: owed money stays in the bag.
		final int n = Math.min(planned, free);
		if (n <= 0)
		{
			if (dbg())
			{
				dbg("WH", "SAVE skipped: planned " + planned + ", adena " + me.getAdena() + " (road reserve and fee first)");
			}
			return;
		}
		final int saved = AiSocial.depositCount(me, me.getInventory().getAdenaInstance(), n, keeper);
		if (saved > 0)
		{
			final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
			LOGGER.info("AiBot: " + _bot.getName() + " put " + saved + " adena into the bank for crafts (bank " + bank + ").");
			_bot.event("bank", "отложил " + saved + " адены на склад на будущий крафт (на складе " + bank + ")");
			if (dbg())
			{
				dbg("WH", "SAVE " + saved + " adena (planned " + planned + "), bank now " + bank + ", adena left " + me.getAdena());
			}
		}
	}
	
	/** Order of the steps; skips the ones with nothing to do. */
	private void nextStep()
	{
		final TripStep from = _tripStep;
		final List<TripStep> skipped = new ArrayList<>();
		TripStep next = TripStep.values()[Math.min(_tripStep.ordinal() + 1, TripStep.DONE.ordinal())];
		while (next != TripStep.DONE)
		{
			final boolean useful = switch (next)
			{
				case SHOP -> !_toBuy.isEmpty() || (_trip.sellJunk() > 0);
				case RECOVERY -> recoveryUseful();
				case SUPPLY_BANK -> _trip.supplyFromBank() > 0;
				case CLAN_WH -> AiClanLife.whWork(_bot);
				case CLAN_GEAR -> AiClanFund.order(_bot) != null; // ADR-0088: the order of this trip's clan warehouse visit.
				case CLAN_SHOP -> AiClanLife.shopWork(_bot);
				case CLAN_MASTER -> AiClanLife.masterWork(_bot);
				case BANK_OUT -> _trip.fromBank() > 0; // N1: gear, or the profession fee.
				case GM_SHOP -> AiGmShop.open() && !_trip.townGear().isEmpty(); // G1a: a closed GM shop - no step.
				case GEAR_SHOP -> _gear.left(_trip.townGear()); // G1b: what the GM shop did not sell.
				case LUXURY -> _trip.luxury() != 0; // ADR-0076
				case CLAN_LUXURY -> _trip.giran() && AiClanLife.luxuryWork(_bot); // ADR-0087
				case CLAN_GIRAN -> _trip.giran() && AiClanLife.masterWork(_bot); // ADR-0087
				case TRAVEL, CRYSTALLIZE, WAREHOUSE_OUT -> _trip.giran();
				// Core 15.11e (user: "no time wasted sitting in stores - the chat and the Market"): the Giran stores and the meeting sales
				// are replaced by the Market (AiBazaarBot, every ~10 min out of a fight) - these steps are never taken.
				case MARKET_BUY, BOT_MARKET -> false;
				case CRAFT_BUY -> _trip.giran() && (_wish.recipe() > 0);
				case SMITH -> _trip.smith() || _trip.giran();
				case CRAFT -> _trip.giran();
				case MARKET_SELL -> false; // Core 15.11e: no private stores (the Market).
				case WAREHOUSE_IN -> _trip.warehouse() || (_trip.saveAdena() > 0);
				case COUPON -> (_bot.getPlayer() != null) && ((couponTask(_bot.getPlayer()) != null) || (couponTown(_bot.getPlayer()) >= 0)); // ADR-0107: the flight.
				default -> true;
			};
			if (useful)
			{
				break;
			}
			skipped.add(next);
			next = TripStep.values()[next.ordinal() + 1];
		}
		if (dbg())
		{
			dbg("TRIP", "step " + from + " -> " + next + " after " + ((System.currentTimeMillis() - _stepStarted) / 1000) + " s" + (skipped.isEmpty() ? "" : " (skipped " + skipped + ")"));
		}
		_tripStep = next;
		_stepStarted = System.currentTimeMillis();
	}
	
	/** ADR-0055, the rule (pure): the ESCAPE step reads now - the first reading, or again after a reading a fight broke, {@value #ESCAPE_READS} at most. */
	static boolean readAgain(boolean tried, boolean lastBroken, int reads)
	{
		return !tried || (lastBroken && (reads < ESCAPE_READS));
	}

	/**
	 * To town like a player: in / near a town - done; a Scroll of Escape in the bag - read it, /unstuck without one (a reading broken
	 * by a fight is repeated, ADR-0055); where the escape would land on this same ground the bot first walks out towards the town.
	 */
	private void escapeStep(Player me)
	{
		// R4-fix P3: "near a town" (6000 from its gatekeeper) no longer skips the scroll - 30.10 log: 3 SoE in 23 min, the rest walked.
		final int nearest = AiRoutes.nearestTownAnyDistance(me.getX(), me.getY());
		final double townDistance = nearest < 0 ? Double.MAX_VALUE : Math.hypot(AiData.getTowns().get(nearest).x() - me.getX(), AiData.getTowns().get(nearest).y() - me.getY());
		if (me.isInsideZone(ZoneId.PEACE) || (townDistance <= SOE_DISTANCE))
		{
			if (dbg())
			{
				dbg("TRIP", "ESCAPE: in/near a town (peace " + me.isInsideZone(ZoneId.PEACE) + ", town " + (int) townDistance + " away)");
			}
			nextStep();
			return;
		}
		// Core 06.11b (user: "bots run to town on foot - they must read SoE, without SoE /unstuck"): no walking to a far town.
		// ADR-0055 (owner quiz 12.12): a reading broken by a fight is read again, up to ESCAPE_READS readings of one step (it was one -
		// then SHOP with no merchant in sight, the trip "done" with nothing bought and started again in a minute).
		if (!readAgain(_escapeTried, _bot.escapeBroken(), _escapeReads))
		{
			nextStep(); // Read / cast already and still not in town (a peace zone at the arrival point is checked next tick).
			return;
		}
		// ADR-0055 (owner quiz 12.12: "by where it lands"): the escape here returns to this same ground (a starter ground...) - the bot
		// walks towards the town until the escape lands in a town, then reads. No way on foot - reads as before.
		if ((nearest >= 0) && !_escapeWalkBlocked && !_bot.escapeLandsInTown())
		{
			final AiData.Town town = AiData.getTowns().get(nearest);
			if (_bot.getMove().go(town.x(), town.y(), town.z(), 700, "выходит туда, откуда SoE / unstuck вернёт в город (" + AiKb.townName(nearest) + ")") != AiMove.Result.BLOCKED)
			{
				if (dbg() && !_escapeWalkLogged)
				{
					_escapeWalkLogged = true;
					dbg("TRIP", "ESCAPE: SoE / unstuck at " + AiBot.pos(me) + " lands on this same ground, not in a town - walks towards " + AiKb.townName(nearest) + " (" + (int) townDistance + " away) and reads where it works");
				}
				return;
			}
			_escapeWalkBlocked = true;
			if (dbg())
			{
				dbg("TRIP", "ESCAPE: no way on foot towards " + AiKb.townName(nearest) + " from " + AiBot.pos(me) + " - reads here");
			}
		}
		final boolean scroll = _bot.useEscapeScroll("town trip ESCAPE step (town " + (int) townDistance + " away)");
		if (!scroll && !_bot.castUnstuck("town trip ESCAPE step: no Scroll of Escape, town " + (int) townDistance + " away - /unstuck"))
		{
			return; // ADR-0119: nothing was read (stunned, asleep...) - not a try, the next tick asks again (the step has its own time limit).
		}
		_escapeTried = true;
		_escapeReads++;
		if (!scroll)
		{
			_bot.event("teleport", "свитков SoE нет - в город через /unstuck");
		}
	}

	/** ADR-0119: the bot stands in a town (the landing rule of the escape, AiBot.landsInTown) - only there "nobody sells it here" says something. */
	static boolean inTown(int x, int y)
	{
		final int nearest = AiRoutes.nearestTownAnyDistance(x, y);
		return (nearest >= 0) && AiBot.landsInTown(Math.hypot(AiData.getTowns().get(nearest).x() - x, AiData.getTowns().get(nearest).y() - y));
	}

	/** @return {@code true} when standing next to the NPC; otherwise walks towards it (an unreachable NPC is skipped) */
	boolean walkTo(Player me, Npc npc)
	{
		if (me.calculateDistance2D(npc) <= INTERACT)
		{
			if (dbg())
			{
				dbg("NPC", _tripStep + ": at " + npcText(me, npc));
			}
			return true;
		}
		if (_bot.getMove().goNpc(npc, INTERACT - 30, "идёт к NPC " + npc.getName()) == AiMove.Result.BLOCKED)
		{
			_unreachable.add(npc.getObjectId());
			_bot.event("blocked", "не смог дойти до NPC " + npc.getName() + " (не нашёл вход)");
			if (dbg())
			{
				dbg("NPC", _tripStep + ": " + npcText(me, npc) + " UNREACHABLE - skipped for this trip");
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- Core 07.11d: coupons

	/**
	 * What the coupons give this bot now (user 07.11: "the bots could take Shadow weapons for the coupon, fitting their class - carry
	 * one as a spare, but take them"): first a coupon to take - a giver of this town (Miss Queen) whose coupon is for the bot's class
	 * tier and level and was not taken before; then a coupon in the bag to trade at a merchant of its multisell, for the best item of
	 * the role that beats the bot's lasting gear, while it holds fewer than {@link AiBrain#SHADOW_SPARES} of them (one of a lasting kind).
	 * @return the task, or {@code null} if there is nothing to do here
	 */
	private CouponTask couponTask(Player me)
	{
		for (AiData.CouponGiver g : AiData.getCouponGivers())
		{
			if (!giverOpen(me, g))
			{
				continue;
			}
			final Npc npc = find(me, n -> n.getId() == g.npc());
			if (npc != null)
			{
				return new CouponTask(npc, g, g.coupon(), 0);
			}
		}
		CouponTask task = null;
		for (AiData.Coupon c : AiData.getCoupons())
		{
			if (_couponTried.contains(c.id()) || (me.getInventory().getInventoryItemCount(c.id(), -1) < 1))
			{
				continue;
			}
			final int product = couponProduct(me, c);
			if ((product == 0) || ((task != null) && (couponRank(product) <= couponRank(task.product()))))
			{
				continue; // ADR-0107: the higher grade first (no D weapon taken by a bot that has C coupons), a lasting weapon before a Shadow one.
			}
			final Npc npc = find(me, n -> c.npcs().contains(n.getId()));
			if (npc != null)
			{
				task = new CouponTask(npc, null, c.id(), product);
			}
		}
		return task;
	}

	private static int couponRank(int product)
	{
		final AiData.Gear g = AiData.getGear(product);
		return (g.grade() * 2) + (g.temp() > 0 ? 0 : 1);
	}

	/**
	 * @return the item the coupon should buy for this bot ({@link AiSocial#couponProduct}: the one rule of a needed coupon), 0 - none fits or
	 *         enough of them are held (ADR-0107: a Shadow one nearly worn out is not counted - the bot leaves the town with a fresh spare)
	 */
	private static int couponProduct(Player me, AiData.Coupon c)
	{
		final int best = c == null ? 0 : AiSocial.couponProduct(me, c.id());
		return (best != 0) && (AiData.getGear(best).temp() > 0 ? AiSocial.freshShadows(me, AiData.getGear(best).grade()) < AiBrain.SHADOW_SPARES : AiSocial.couponItemsHeld(me, c) < 1) ? best : 0;
	}

	/** ADR-0107: this giver (Miss Queen) has a coupon for the bot that gives something it needs. */
	private boolean giverOpen(Player me, AiData.CouponGiver g)
	{
		return (g.tier() == me.getPlayerClass().level()) && (me.getLevel() >= g.min()) && (me.getLevel() <= g.max()) && (me.getPkKills() <= 0) && !_couponTried.contains(-g.coupon()) && (me.getInventory().getInventoryItemCount(g.coupon(), -1) <= 0) && !AiSocial.couponTaken(me, g) && (couponProduct(me, AiData.getCoupon(g.coupon())) != 0);
	}

	/**
	 * ADR-0107: a coupon (of the bag, the warehouse or a giver's) is to be traded now - in a town for the whole spare, outside only when no Shadow
	 * weapon with minutes is left ({@link AiBrain#couponDue}): a reason for a trip of its own. @return the reason, {@code null} - none
	 */
	private String couponNeed(Player me, boolean town)
	{
		int id = 0;
		int grade = 0;
		for (AiData.Coupon c : AiData.getCoupons())
		{
			final boolean held = (me.getInventory().getInventoryItemCount(c.id(), -1) > 0) || (me.getWarehouse().getInventoryItemCount(c.id(), -1) > 0);
			final AiData.Gear g = held ? AiData.getGear(AiSocial.couponProduct(me, c.id())) : null;
			if ((g != null) && (g.grade() > grade))
			{
				grade = g.grade();
				id = g.id();
			}
		}
		for (AiData.CouponGiver giver : AiData.getCouponGivers())
		{
			final AiData.Gear g = giverOpen(me, giver) ? AiData.getGear(AiSocial.couponProduct(me, giver.coupon())) : null;
			if ((g != null) && (g.grade() > grade))
			{
				grade = g.grade();
				id = g.id();
			}
		}
		return (id != 0) && AiBrain.couponDue(town, AiSocial.freshShadows(me, grade), grade, AiSocial.lastingGrade(me)) ? "оружие по купону: " + AiBrain.itemName(id) : null;
	}

	/** ADR-0107: outside a town, the last Shadow weapon runs out and a coupon waits - a bot of a party leaves for it (AiGroup). {@code null} - no. */
	String weaponRunsOut(Player me)
	{
		return me.isInsideZone(ZoneId.PEACE) || (System.currentTimeMillis() < _couponRetryAt) ? null : couponNeed(me, false);
	}

	/**
	 * ADR-0107: nobody in this town takes or gives the coupon - once a trip the bot flies by gatekeepers ({@link #hopTowards}) to the nearest town
	 * where somebody does, the road paid above the reserve; for the whole spare too ({@link #couponNeed}). @return the town, -1 - none
	 */
	private int couponTown(Player me)
	{
		final int here = AiRoutes.nearestTown(me.getX(), me.getY());
		if (_couponTravelled || (here < 0) || (couponNeed(me, true) == null))
		{
			return -1;
		}
		final Set<Integer> towns = new HashSet<>();
		for (AiData.CouponGiver g : AiData.getCouponGivers())
		{
			if (giverOpen(me, g))
			{
				towns.addAll(AiSocial.townsWith(List.of(g.npc())));
			}
		}
		for (AiData.Coupon c : AiData.getCoupons())
		{
			if (!_couponTried.contains(c.id()) && (me.getInventory().getInventoryItemCount(c.id(), -1) > 0) && (couponProduct(me, c) != 0))
			{
				towns.addAll(AiSocial.townsWith(c.npcs()));
			}
		}
		towns.remove(here);
		final List<TownOffer> offers = new ArrayList<>();
		for (int town : new java.util.TreeSet<>(towns))
		{
			final List<AiData.Hop> route = AiRoutes.route(here, town);
			if ((route != null) && !route.isEmpty())
			{
				offers.add(new TownOffer(town, route.stream().mapToInt(AiData.Hop::fee).sum(), route.size(), 1, 0));
			}
		}
		final int pick = sellerTown(offers, (long) spendable(me) - AiRoutes.travelReserve(me.getLevel(), me.getX(), me.getY(), me.getAdena()));
		return pick < 0 ? -1 : offers.get(pick).town();
	}

	/** ADR-0107: the flight of the COUPON step. @return {@code true} - on the way (this tick is spent) */
	private boolean travelForCoupon(Player me)
	{
		if (_couponTown < 0)
		{
			_couponTown = couponTown(me);
			_couponTravelled = true;
			if (_couponTown < 0)
			{
				return false;
			}
			if (dbg())
			{
				dbg("TRIP", "COUPON: nobody here takes the coupon - flies to " + AiKb.townName(_couponTown));
			}
		}
		if ((AiRoutes.nearestTown(me.getX(), me.getY()) == _couponTown) || !hopTowards(me, _couponTown))
		{
			_couponTown = -1; // There (the next tick looks for the NPC) or no road.
			return false;
		}
		return true;
	}

	/** Takes the coupon of the giver, or trades coupons for the item (up to the spares), then the next coupon / step. */
	private void couponStep(Player me)
	{
		final CouponTask t = _couponTown >= 0 ? null : couponTask(me); // ADR-0107: on the way to another town - there first.
		if (t == null)
		{
			if (!travelForCoupon(me) && (couponTask(me) == null))
			{
				nextStep();
			}
			return;
		}
		if (!walkTo(me, t.npc()))
		{
			if (_unreachable.contains(t.npc().getObjectId()))
			{
				_couponTried.add(t.giver() != null ? -t.coupon() : t.coupon());
			}
			return;
		}
		if (t.giver() != null)
		{
			_couponTried.add(-t.coupon()); // Asked once per trip: the script decides (PK, taken before).
			if (AiSocial.takeCoupon(me, t.giver(), t.npc()))
			{
				_bot.event("coupon", "получил" + _bot.getPersona().g("", "а") + " у " + t.npc().getName() + " купон на оружие: " + AiData.getCoupon(t.coupon()).name());
			}
			return; // Next tick: the coupon is traded (Miss Queen trades her own coupons).
		}
		_couponTried.add(t.coupon());
		final AiData.Gear g = AiData.getGear(t.product());
		int traded = 0;
		while ((couponProduct(me, AiData.getCoupon(t.coupon())) == t.product()) && AiSocial.exchangeCoupon(me, t.coupon(), t.product(), t.npc()))
		{
			traded++;
		}
		if (traded > 0)
		{
			_couponRetryAt = 0; // ADR-0107: the pause is for a trip that got nothing.
			LOGGER.info("AiBot: " + _bot.getName() + " traded " + traded + " coupon(s) for " + g.name() + " at " + t.npc().getName() + ".");
			_bot.event("buy", "обменял" + _bot.getPersona().g("", "а") + " купон на " + g.name() + (g.temp() > 0 ? " (теневое, " + g.temp() + " мин в руках; своё оружие ношу запасным)" : ""));
		}
	}

	/**
	 * Core 05.12 (user quiz 05.12: "they buy on the Market, and in the GM shop if there is one, for money"): what one piece of an item costs
	 * at its cheapest seller in reach - a merchant of this town at his price or the GM shop at the reference price; -1 - nobody here sells it.
	 */
	private int bestPrice(Player me, int itemId)
	{
		final int gm = AiTraders.counterPrice(itemId); // T1 (owner 14.12): the counter - the GM shop, the Luxury Shop while it is closed.
		final Npc m = cheapestMerchant(me, itemId);
		final int mp = m == null ? -1 : AiBrain.botPrice(itemId, AiKb.shopPrice(m.getId(), itemId));
		if ((mp > 0) && ((gm < 0) || (mp <= gm)))
		{
			return mp;
		}
		return (gm >= 0) && (find(me, npc -> npc.getId() == AiTraders.counterNpc()) != null) ? gm : mp; // The review of 29.12 (second look): 0 is a price (given free), -1 - no offer.
	}

	/** The merchant in reach that sells the item cheapest (KB buylists), or null. */
	private Npc cheapestMerchant(Player me, int itemId)
	{
		final Set<Integer> sellers = AiKb.sellersOf(itemId);
		sellers.remove(AiBrain.GM_SHOP_NPC);
		if (sellers.isEmpty())
		{
			return null;
		}
		Npc best = null;
		int bestPrice = Integer.MAX_VALUE;
		for (int npcId : sellers)
		{
			final int price = AiKb.shopPrice(npcId, itemId);
			final Npc n = price > 0 ? find(me, npc -> npc.getId() == npcId) : null;
			if ((n != null) && (price < bestPrice))
			{
				best = n;
				bestPrice = price;
			}
		}
		return best;
	}

	/** The NPC this item is bought from here: the cheapest merchant, the GM shop when it is cheaper or the only one; null - nobody. */
	private Npc sellerOf(Player me, int itemId)
	{
		final int gm = AiTraders.counterPrice(itemId); // T1: the counter (the GM shop / the Luxury Shop while it is closed).
		final Npc m = cheapestMerchant(me, itemId);
		final Npc gmShop = gm >= 0 ? find(me, npc -> npc.getId() == AiTraders.counterNpc()) : null; // The review of 29.12 (second look): 0 is a price, -1 - no offer.
		if (m == null)
		{
			return gmShop;
		}
		if ((gmShop != null) && (AiBrain.botPrice(itemId, AiKb.shopPrice(m.getId(), itemId)) > gm))
		{
			return gmShop;
		}
		return m;
	}

	/**
	 * Core 05.12 (user quiz 05.12): the consumables of the list on the Market first - per-unit adena lots cheaper than the town's best
	 * price, from the bag's adena (AiSupplyShare.buyOnMarket); once a trip, before the merchants. Core 07.12 (user quiz 07.12): an item
	 * nobody in this town sells - the Market up to its reference price (AiSupply.price).
	 */
	private void marketSupplies(Player me)
	{
		for (Map.Entry<Integer, Integer> e : new ArrayList<>(_toBuy.entrySet()))
		{
			final int here = bestPrice(me, e.getKey());
			final int price = here < 0 ? AiShotKit.marketPrice(e.getKey()) : here; // bestPrice -1 - nobody here (S: a kit's shots - up to their craft cost); 0 / 1 - nothing is cheaper on the Market.
			if (price <= 1)
			{
				continue;
			}
			final int got = AiSupplyShare.buyOnMarket(_bot, me, e.getKey(), e.getValue(), price, spendable(me));
			if (got > 0)
			{
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + AiSupply.name(e.getKey()) + " x" + got + " on the Market.");
				if (got >= e.getValue())
				{
					_toBuy.remove(e.getKey());
				}
				else
				{
					_toBuy.put(e.getKey(), e.getValue() - got);
				}
			}
		}
	}

	/**
	 * Visits merchants that sell what is still on the list; sells junk (gear, parts and recipes nobody needs) to the first one. Core 05.12:
	 * the Market first, then for every item its cheapest seller in town (a merchant or the GM shop) - all paid, nothing is free.
	 */
	private void shopStep(Player me)
	{
		if (_crystalSale) // ADR-1011: the shopping is done - a crystallizer buys cheap D pieces to break for the Market.
		{
			if (!AiCrystalWork.sells(this, _bot, me))
			{
				_crystalSale = false;
				nextStep();
			}
			return;
		}
		if (!_marketTried)
		{
			_marketTried = true;
			AiDwarfWork.shopping(_bot, me).forEach((id, n) ->
			{
				if (sellerOf(me, id) != null) // ADR-1009: the gems of a thing a crafter makes for others - only where they are sold, no flight.
				{
					_toBuy.merge(id, n, Integer::sum);
				}
			});
			marketSupplies(me);
			final AiData.Recipe shots = AiBrain.shotRecipe(AiShotKit.shotIn(_toBuy, AiSocial.profile(me), AiSocial.weaponGrade(me))); // ADR-1011: a thrifty mystic's plain ones.
			if (AiShotKit.applies(shots, _toBuy, _trip.giran(), id -> sellerOf(me, id) != null)) // S (owner quiz 14.12): the shots nobody sells - a kit for the Supply Crafter.
			{
				_kit = AiShotKit.swap(_bot.getName(), _toBuy, shots, AiSocial.bagCounts(me), AiSocial.junkCrystals(me, AiShotKit.crystalOf(shots), _wish.items()));
				marketSupplies(me); // The kit's crystals and ore: own junk (CRYSTALLIZE) first, the Market, then the counter / a merchant.
			}
		}
		standIns(me);
		Npc target = null;
		for (int itemId : _toBuy.keySet())
		{
			final Npc n = sellerOf(me, itemId);
			if ((n != null) && ((target == null) || (me.calculateDistance2D(n) < me.calculateDistance2D(target))))
			{
				target = n;
			}
		}
		if ((target == null) && (_trip.sellJunk() > 0))
		{
			target = find(me, npc -> (npc instanceof Merchant) && AiData.isSupplySeller(npc.getId())); // A shop, not a manor / clan hall manager.
		}
		if (target == null)
		{
			// Core 07.12 (user quiz 07.12: "the server knows who sells what - fly to the right merchant"): a town that sells the rest.
			if (!_toBuy.isEmpty() && travelForSupplies(me))
			{
				return;
			}
			if (dbg())
			{
				dbg("SHOP", "SHOP: no merchant within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me) + " sells " + describe(_toBuy) + (_trip.sellJunk() > 0 ? " and no merchant to sell junk to" : "") + " - dropping the list");
			}
			if (!_toBuy.isEmpty())
			{
				_bot.event("shop", "не нашёл торговца, у которого есть " + describe(_toBuy));
				markUnsold(me, _shopWhy.isEmpty() ? "nobody sells it here" : _shopWhy);
			}
			_toBuy.clear(); // Nothing sells the rest in this town.
			nextStep();
			return;
		}
		// Core 01.12c (bug report 01.12 #1): the list needs more new bag slots than the bag has after the junk is sold - the warehouse first
		// (AiSocial.makeRoom), then the merchant; no keeper to reach - the purchases without a slot wait (AiBag.roomFor in buyFromNpc).
		if (!_roomTried)
		{
			final int need = AiBag.newSlots(me, _toBuy);
			final Npc keeper = need > (AiBag.freeSlots(me) + _trip.sellJunk()) ? find(me, Npc::isWarehouse) : null;
			if ((keeper != null) && !walkTo(me, keeper))
			{
				return; // On the way (an unreachable keeper is not found again).
			}
			_roomTried = true;
			if (keeper != null)
			{
				final int before = AiBag.stacks(me);
				final int free = AiSocial.makeRoom(me, keeper, need, _wish.items(), _toBuy.keySet());
				_storedStacks += Math.max(0, before - AiBag.stacks(me));
				if (target instanceof Merchant)
				{
					recipesOut(me, keeper); // ADR-0078: sold right below, before the purchases take the slots.
				}
				if (dbg())
				{
					dbg("WH", "SHOP: the list needs " + need + " new slot(s), the bag has " + free + " free after the warehouse");
				}
				_stepStarted = System.currentTimeMillis();
				return;
			}
		}
		if (!walkTo(me, target))
		{
			return;
		}
		if (dbg())
		{
			dbg("SHOP", "SHOP at " + npcText(me, target) + ": to buy " + describe(_toBuy) + ", junk to sell " + _trip.sellJunk() + ", adena " + me.getAdena());
		}
		int sold = 0;
		if (target instanceof Merchant)
		{
			final int before = AiBag.stacks(me);
			// ADR-0101 (owner quiz 23.12): going to Giran, only the pieces of the owner's list become crystals at the Supply Crafter (AiCrystal); the rest of the junk is sold.
			final Set<Integer> forCrystals = _trip.giran() ? AiCrystal.candidateIds(me, _wish.items()) : Set.of();
			final Set<Integer> needs = AiMarket.needs(_wish);
			for (Item item : AiSocial.junk(me, AiSocial.profile(me), _wish.items())) // ADR-0078: a recipe of the goal is no junk.
			{
				if ((AiMarket.recipeFate(item.getId()) != null) && needs.contains(item.getId()))
				{
					continue; // ADR-0078: a recipe of the bot's own plan or stock (AiMarket.needs) is not sold either.
				}
				if (!forCrystals.contains(item.getObjectId())) // Going to Giran: the pieces of the owner's list become crystals (ADR-0101, ADR-0103).
				{
					sold += AiSocial.sellToNpc(me, item, target);
				}
			}
			_soldStacks += Math.max(0, before - AiBag.stacks(me)); // Core 01.12c: for the unload line of the trip.
		}
		final int npcId = target.getId();
		for (Map.Entry<Integer, Integer> e : new ArrayList<>(_toBuy.entrySet()))
		{
			final Npc seller = sellerOf(me, e.getKey());
			if ((seller == null) || (seller.getId() != npcId))
			{
				continue; // Bought from another NPC of this town (cheaper / the only one) - the next visit.
			}
			final int price = (npcId == AiTraders.counterNpc()) && (AiTraders.counterPrice(e.getKey()) >= 0) ? AiTraders.counterPrice(e.getKey()) : AiBrain.botPrice(e.getKey(), AiKb.shopPrice(npcId, e.getKey()));
			final int n = Math.min(Math.min(e.getValue(), AiTraders.luxuryAt(npcId) ? AiTraders.MAX_COUNT : Integer.MAX_VALUE), price <= 0 ? Integer.MAX_VALUE : spendable(me) / price); // Third look: a free item is taken with an empty purse too.
			if (dbg() && (n < e.getValue()))
			{
				dbg("SHOP", "wants " + AiSupply.name(e.getKey()) + " x" + e.getValue() + " at " + price + " but can afford " + n + " (adena " + me.getAdena() + ")");
			}
			if ((n > 0) && (AiTraders.luxuryAt(npcId) ? AiTraders.buy(me, target, e.getKey(), n) == null : AiSocial.buyFromNpc(me, e.getKey(), n, price, target))) // T1: the Luxury Shop goods only by AiTraders.buy.
			{
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + AiSupply.name(e.getKey()) + " x" + n + " at " + price + (npcId == AiGmShop.NPC_ID ? " in the GM shop" : AiTraders.luxuryAt(npcId) ? " in the Luxury Shop" : "") + ".");
				_bot.event("buy", "купил" + _bot.getPersona().g("", "а") + " " + AiSupply.name(e.getKey()) + " x" + n + " у " + target.getName() + " по " + price + " адены");
			}
			else if (n <= 0)
			{
				_bot.event("buy", "не хватило адены на " + AiSupply.name(e.getKey()) + " (было " + me.getAdena() + " адены)");
			}
			_toBuy.remove(e.getKey());
		}
		if (sold > 0)
		{
			LOGGER.info("AiBot: " + _bot.getName() + " sold junk for " + sold + " adena.");
			_bot.event("sell", "продал хлам торговцу " + target.getName() + " за " + sold + " адены");
			// R4-fix2: the money from the junk goes to gear - the GM shop list is planned again with the new adena.
			final AiBrain.TripPlan fresh = _gear.unpaused(AiBrain.planTrip(AiSocial.snapshot(me, minutesSinceMarket(), _wish.items()), _bot.getCareer().saveShare(), _bot.getSupply().rates(), _gear.weaponUnsold()));
			if (!fresh.gmGear().equals(_trip.gmGear()) || (fresh.luxury() != _trip.luxury())) // ADR-0076: the way of a piece may change too.
			{
				if (dbg())
				{
					dbg("TRIP", "GM gear planned again after selling junk for " + sold + " (adena " + me.getAdena() + "): " + _trip.gmGear() + " -> " + fresh.gmGear() + " (" + fresh.reason() + ")");
				}
				_trip = _trip.withGear(fresh.gmGear(), fresh.fromBank(), fresh.saveAdena(), fresh.luxury());
			}
		}
		_bot.useRecoveryScrolls(); // R4-fix2: death penalty off right after buying the scrolls.
		_trip = _trip.withoutJunk();
		if (_toBuy.isEmpty())
		{
			_crystalSale = AiCrystalWork.plansSale(this, _bot, me); // ADR-1011
			if (!_crystalSale)
			{
				nextStep();
			}
		}
		_stepStarted = System.currentTimeMillis();
	}
	
	/**
	 * Core 07.12 (user quiz 07.12: "the best of those sold here"): an HP potion of the list nobody in this town sells is replaced by the
	 * best lower HP potion sold here, the same count (AiSupply.hpStandIn) - a village sells a bot of 20-39 Lesser Healing instead of Healing.
	 */
	private void standIns(Player me)
	{
		for (Map.Entry<Integer, Integer> e : new ArrayList<>(_toBuy.entrySet()))
		{
			if (!AiSupply.HP_POTIONS.contains(e.getKey()))
			{
				continue;
			}
			final int id = AiSupply.hpStandIn(e.getKey(), item -> sellerOf(me, item) != null);
			if ((id > 0) && (id != e.getKey()))
			{
				_toBuy.remove(e.getKey());
				_toBuy.merge(id, e.getValue(), Integer::sum);
				LOGGER.info("AiBot: " + _bot.getName() + " buys " + AiSupply.name(id) + " instead of " + AiSupply.name(e.getKey()) + ": nobody here sells it.");
			}
		}
	}

	/** Core 07.12: a town that sells some of what is left of the list - the road's fee (gatekeepers), its hops, how many items of the list it sells and their cost. */
	record TownOffer(int town, int fee, int hops, int covered, long cost)
	{
	}

	/**
	 * Core 07.12 (user quiz 07.12: "the server knows who sells what, with prices - fly to the right merchant"): the town to fly to - the
	 * cheapest road among the towns that sell something of the list and whose road and purchase {@code money} pays; an equal fee - more
	 * items of the list, then fewer hops, then the list order. @return an index into {@code offers}, -1 - none
	 */
	static int sellerTown(List<TownOffer> offers, long money)
	{
		int best = -1;
		for (int i = 0; i < offers.size(); i++)
		{
			final TownOffer o = offers.get(i);
			if ((o.covered() <= 0) || ((o.fee() + o.cost()) > money))
			{
				continue;
			}
			final TownOffer b = best < 0 ? null : offers.get(best);
			if ((b == null) || (o.fee() < b.fee()) || ((o.fee() == b.fee()) && ((o.covered() > b.covered()) || ((o.covered() == b.covered()) && (o.hops() < b.hops())))))
			{
				best = i;
			}
		}
		return best;
	}

	/**
	 * Core 07.12 (review 07.12): what of the list a flight to another town is for - not the items paused as not sold lately
	 * ({@code paused}, AiSupply.Rates#unsold; bought along the way only, where the bot is anyway) and not the Scroll: Recovery
	 * ({@code recovery} - the RECOVERY step flies for it).
	 */
	static Map<Integer, Integer> flightItems(Map<Integer, Integer> toBuy, Set<Integer> paused, int recovery)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, Integer> e : toBuy.entrySet())
		{
			if ((e.getKey() != recovery) && !paused.contains(e.getKey()) && (e.getValue() > 0))
			{
				out.put(e.getKey(), e.getValue());
			}
		}
		return out;
	}

	/** Core 07.12: town -> the cheapest unit price of the item there for a bot (KB buylists at the merchant's price, the GM shop at the reference one). */
	private static Map<Integer, Integer> townPrices(int itemId, Set<Integer> gmTowns)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		final int gm = AiTraders.counterPrice(itemId); // T1: the counter's price (gmTowns - the towns of the counter NPC).
		if (gm >= 0)
		{
			for (int town : gmTowns)
			{
				out.merge(town, gm, Integer::min);
			}
		}
		for (int npcId : AiKb.sellersOf(itemId))
		{
			final int shop = npcId == AiBrain.GM_SHOP_NPC ? -1 : AiKb.shopPrice(npcId, itemId);
			if (shop <= 0)
			{
				continue;
			}
			final int price = AiBrain.botPrice(itemId, shop);
			for (int town : AiSocial.townsWith(List.of(npcId)))
			{
				out.merge(town, price, Integer::min);
			}
		}
		return out;
	}

	/**
	 * Core 07.12 (user quiz 07.12): nobody in this town sells what is left of the list (after the Market and the HP stand-ins) - once a
	 * trip the bot flies by gatekeepers ({@link #hopTowards}, as RECOVERY does) to the town with the cheapest road that sells some of it,
	 * when the bag pays the road and the purchase above the road reserve; a merchant of a town on the way sells it too. The Scroll:
	 * Recovery is left to the RECOVERY step. @return {@code true} - flying (this tick is spent)
	 */
	private boolean travelForSupplies(Player me)
	{
		final int here = AiRoutes.nearestTown(me.getX(), me.getY());
		if (_shopTown < 0)
		{
			if (_shopTravelled || (here < 0))
			{
				return false;
			}
			_shopTravelled = true;
			// Core 07.12 (review 07.12): a flight only for what is not paused - a paused item is bought along the way only.
			final Map<Integer, Integer> wanted = flightItems(_toBuy, _bot.getSupply().rates().unsold(), AiBrain.recoveryFor(me.getLevel()));
			if (wanted.isEmpty())
			{
				_shopWhy = "paused, bought along the way only";
				if (dbg())
				{
					dbg("SHOP", "SHOP: nobody in town " + here + " sells " + describe(_toBuy) + " - no flight: all of it paused (not sold lately) or left to RECOVERY");
				}
				return false;
			}
			final Set<Integer> gmTowns = AiSocial.townsWith(List.of(AiTraders.counterNpc())); // T1: the GM shop's towns, Giran for the Luxury Shop.
			final Map<Integer, Long> costs = new java.util.TreeMap<>();
			final Map<Integer, Integer> covers = new HashMap<>();
			for (Map.Entry<Integer, Integer> e : wanted.entrySet())
			{
				for (Map.Entry<Integer, Integer> p : townPrices(e.getKey(), gmTowns).entrySet())
				{
					if (p.getKey() != here)
					{
						costs.merge(p.getKey(), (long) p.getValue() * e.getValue(), Long::sum);
						covers.merge(p.getKey(), 1, Integer::sum);
					}
				}
			}
			final List<TownOffer> offers = new ArrayList<>();
			for (Map.Entry<Integer, Long> c : costs.entrySet())
			{
				final List<AiData.Hop> route = AiRoutes.route(here, c.getKey());
				if ((route != null) && !route.isEmpty())
				{
					offers.add(new TownOffer(c.getKey(), route.stream().mapToInt(AiData.Hop::fee).sum(), route.size(), covers.get(c.getKey()), c.getValue()));
				}
			}
			final long money = (long) spendable(me) - AiRoutes.travelReserve(me.getLevel(), me.getX(), me.getY(), me.getAdena());
			final int pick = sellerTown(offers, money);
			if (pick < 0)
			{
				_shopWhy = offers.isEmpty() ? "no town reachable by gatekeepers sells it" : "no money for the road and the purchase, " + Math.max(0, money) + " adena free";
				if (dbg())
				{
					dbg("SHOP", "SHOP: nobody in town " + here + " sells " + describe(_toBuy) + " - no flight: " + _shopWhy + "; offers " + offers);
				}
				return false;
			}
			final TownOffer o = offers.get(pick);
			_shopTown = o.town();
			LOGGER.info("AiBot: " + _bot.getName() + " flies to " + AiKb.townName(o.town()) + " for " + describe(wanted) + ": nobody in " + AiKb.townName(here) + " sells it (road " + o.fee() + " adena, " + o.hops() + " hop(s), purchase ~" + o.cost() + ").");
			_bot.event("trip", "тут не продают " + describe(wanted) + " - лечу за этим в " + AiKb.townName(o.town()));
		}
		if (here == _shopTown)
		{
			_shopWhy = "nobody sells it in " + AiKb.townName(here) + " either";
			_shopTown = -1;
			return false;
		}
		if (!hopTowards(me, _shopTown))
		{
			_shopWhy = "the road to " + AiKb.townName(_shopTown) + " failed";
			_shopTown = -1;
			return false;
		}
		return true;
	}

	/**
	 * Core 07.12 (user quiz 07.12): what is left of the list was not bought anywhere - for {@link AiSupply#UNSOLD_PAUSE_MS} ms it starts no
	 * trip of its own and is not urgent (AiSupply.Meter#unsold - AiSupply.needed, also for AiGroup); one INFO line. Bought along the way still.
	 */
	private void markUnsold(Player me, String why)
	{
		final int recovery = AiBrain.recoveryFor(me.getLevel());
		final long until = System.currentTimeMillis() + AiSupply.UNSOLD_PAUSE_MS;
		final Set<Integer> paused = _bot.getSupply().rates().unsold();
		final List<String> names = new ArrayList<>();
		for (int itemId : _toBuy.keySet())
		{
			if ((itemId == recovery) || paused.contains(itemId))
			{
				continue; // The RECOVERY step flies for it; Core 07.12 (review): a pause running is not prolonged by a trip that only passed by.
			}
			_bot.getSupply().unsold(itemId, until);
			names.add(AiSupply.name(itemId));
		}
		if (!names.isEmpty())
		{
			final int here = AiRoutes.nearestTown(me.getX(), me.getY());
			LOGGER.info("AiBot: " + _bot.getName() + " could not buy " + String.join(", ", names) + " in " + (here < 0 ? AiBot.pos(me) : AiKb.townName(here)) + " (" + why + ") - no trip of its own for it until " + String.format(java.util.Locale.ROOT, "%tR", until) + ".");
		}
	}

	/** Core 15.11: the RECOVERY step has work - a death penalty, scrolls of the grade planned (or in the bag to read). */
	private boolean recoveryUseful()
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (me.getDeathPenaltyBuffLevel() <= 0))
		{
			return false;
		}
		final int id = AiBrain.recoveryFor(me.getLevel());
		return (me.getInventory().getInventoryItemCount(id, -1) > 0) || (_trip.supplies().getOrDefault(id, 0) > 0);
	}

	/**
	 * Core 15.11 (user: "buy Scroll of Recovery of your level and take the death penalty off; the scrolls are sold in different towns -
	 * Aden has the higher ones, but not only Aden"): scrolls in the bag are read one by one (the item reuse is 10 s); none - bought from
	 * a merchant of this town that sells the grade; nobody here sells it - gatekeeper hops to the nearest town that does (buylists: A
	 * in Dion, Giran, Aden, Goddard, Rune, Schuttgart). The other steps of the trip go on in the town the bot ends up in.
	 */
	private void recoveryStep(Player me)
	{
		final int id = AiBrain.recoveryFor(me.getLevel());
		final AiData.Supply sup = AiData.getSupply(id);
		final int penalty = me.getDeathPenaltyBuffLevel();
		if ((sup == null) || (penalty <= 0))
		{
			nextStep();
			return;
		}
		final long now = System.currentTimeMillis();
		if (me.getInventory().getInventoryItemCount(id, -1) > 0)
		{
			if ((now - _recoveryRead) >= RECOVERY_READ_MS)
			{
				_recoveryRead = now;
				if (_bot.useRecoveryScrolls() > 0)
				{
					_recoveryFails = 0;
				}
				else if (++_recoveryFails >= 3)
				{
					if (dbg())
					{
						dbg("TRIP", "RECOVERY: " + sup.name() + " cannot be read (3 tries) - the penalty stays " + penalty);
					}
					_recoveryFails = 0;
					nextStep();
					return;
				}
			}
			_stepStarted = now; // Reading 15 scrolls takes ~2.5 min.
			return;
		}
		final int planned = _trip.supplies().getOrDefault(id, 0);
		final int want = Math.min(penalty, Math.max(1, planned));
		final Npc seller = find(me, n -> AiShotKit.sellsAt(sup, n.getId())); // The review of 29.12 (second look): the GM shop only while it sells it to the bots, at its price.
		final int unit = seller == null ? -1 : AiShotKit.priceAt(sup, seller.getId());
		if ((seller != null) && (unit >= 0))
		{
			if (!walkTo(me, seller))
			{
				return;
			}
			if (spendable(me) < unit)
			{
				final Npc keeper = find(me, Npc::isWarehouse);
				final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
				if ((keeper != null) && (bank > 0))
				{
					if (!walkTo(me, keeper))
					{
						return;
					}
					AiSocial.withdraw(me, 57, (int) Math.min(bank, ((long) unit * want) - spendable(me)), keeper);
					_stepStarted = now;
					return; // Back to the merchant next tick.
				}
			}
			final int n = unit <= 0 ? want : Math.min(want, spendable(me) / unit); // Third look: a free item is taken with an empty purse too.
			if ((n > 0) && AiSocial.buyFromNpc(me, id, n, AiShotKit.priceAt(sup, seller.getId()), seller))
			{
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + sup.name() + " x" + n + " (death penalty " + penalty + ").");
				_bot.event("buy", "купил" + _bot.getPersona().g("", "а") + " " + sup.name() + " x" + n + " у " + seller.getName() + " - снимаю штраф смерти " + penalty);
				_recoveryRead = 0;
				_stepStarted = now;
				return; // Read next tick.
			}
			if (dbg())
			{
				dbg("TRIP", "RECOVERY: cannot buy " + sup.name() + " (adena " + me.getAdena() + ", price " + sup.price() + ") - the penalty stays " + penalty);
			}
			nextStep();
			return;
		}
		// Nobody here sells this grade: the nearest town that does, by gatekeepers.
		final int here = AiRoutes.nearestTown(me.getX(), me.getY());
		if (_recoveryTown < 0)
		{
			int best = -1;
			int bestFee = Integer.MAX_VALUE;
			for (int town : AiSocial.townsWith(sup.sellers()))
			{
				final List<AiData.Hop> route = here < 0 ? null : AiRoutes.route(here, town);
				final int fee = route == null ? Integer.MAX_VALUE : route.stream().mapToInt(AiData.Hop::fee).sum() + (route.size() * 1000); // Fewer hops first.
				if ((route != null) && (fee < bestFee))
				{
					best = town;
					bestFee = fee;
				}
			}
			if (best < 0)
			{
				if (dbg())
				{
					dbg("TRIP", "RECOVERY: no town reachable from " + here + " sells " + sup.name() + " - the penalty " + penalty + " stays");
				}
				nextStep();
				return;
			}
			_recoveryTown = best;
			if (dbg())
			{
				dbg("TRIP", "RECOVERY: " + sup.name() + " is not sold in town " + here + " - goes to " + AiKb.townName(best) + " for it (death penalty " + penalty + ")");
			}
			_bot.event("trip", "свитков " + sup.name() + " тут не продают - лечу за ними в " + AiKb.townName(best));
		}
		if (here == _recoveryTown)
		{
			if (dbg())
			{
				dbg("TRIP", "RECOVERY: in " + AiKb.townName(here) + " but no merchant of " + sup.name() + " within " + NPC_SEARCH_RANGE + " - gives up");
			}
			nextStep();
			return;
		}
		if (!hopTowards(me, _recoveryTown))
		{
			nextStep();
		}
	}

	/** Core 15.11: a scroll of Recovery has a 10 s item reuse. */
	private static final long RECOVERY_READ_MS = 10_500;

	/**
	 * Core 15.11: one gatekeeper hop towards a town (the cheapest route, fees like a player); outside a town the bot walks to the
	 * nearest one first.
	 * @return {@code false} if the town cannot be reached (no route, no money)
	 */
	private boolean hopTowards(Player me, int dest)
	{
		final int here = AiRoutes.nearestTown(me.getX(), me.getY());
		if (here < 0)
		{
			final int town = AiRoutes.nearestTownAnyDistance(me.getX(), me.getY());
			return (town >= 0) && (_bot.go(AiData.getTowns().get(town).x(), AiData.getTowns().get(town).y(), AiData.getTowns().get(town).z(), 1500, "идёт в город к телепортисту") != AiMove.Result.BLOCKED);
		}
		final List<AiData.Hop> route = AiRoutes.route(here, dest);
		final int total = route == null ? 0 : route.stream().mapToInt(AiData.Hop::fee).sum();
		if ((route == null) || route.isEmpty() || (me.getAdena() < total))
		{
			if (dbg())
			{
				dbg("TRIP", "hop to town " + dest + " impossible from " + here + ": " + (route == null ? "no route" : route.isEmpty() ? "empty route" : "need " + total + " adena, have " + me.getAdena()));
			}
			return false;
		}
		final AiData.Hop hop = route.get(0);
		final AiData.Town town = AiData.getTowns().get(here);
		final Npc gk = find(me, n -> n.getId() == town.gk());
		if ((gk != null) && !walkTo(me, gk))
		{
			return true;
		}
		if (_bot.payAndTeleport(hop.fee(), new Location(hop.x(), hop.y(), hop.z()), gk))
		{
			LOGGER.info("AiBot: " + _bot.getName() + " teleports to " + hop.name() + " (" + hop.fee() + " adena).");
			_stepStarted = System.currentTimeMillis();
		}
		return true;
	}

	/** ADR-0076: the trip does not get to its piece of the Luxury Shop - the shop is no way for this bot for a while (AiGearDeal.luxuryFailed). */
	private void luxuryMissed(String why)
	{
		if (_trip.luxury() != 0)
		{
			AiGearDeal.luxuryFailed(_bot.getName(), why);
		}
	}

	/** Gatekeeper hops to Giran (cheapest route), paying each fee like a player. */
	private void travelStep(Player me)
	{
		final int here = AiRoutes.nearestTown(me.getX(), me.getY());
		final int giran = AiRoutes.giranTown();
		if ((here >= 0) && (here == giran))
		{
			nextStep();
			return;
		}
		if (here < 0)
		{
			final int town = AiRoutes.nearestTownAnyDistance(me.getX(), me.getY());
			if (dbg())
			{
				dbg("TRIP", "TRAVEL: not in a known town at " + AiBot.pos(me) + " - walking to town " + town);
			}
			if ((town < 0) || (_bot.go(AiData.getTowns().get(town).x(), AiData.getTowns().get(town).y(), AiData.getTowns().get(town).z(), 1500, "идёт в город к телепортисту") == AiMove.Result.BLOCKED))
			{
				luxuryMissed("the walk to the gatekeeper is blocked");
				_tripStep = TripStep.MARKET_SELL; // nextStep() continues with warehouse / equip.
				nextStep();
			}
			return;
		}
		final List<AiData.Hop> route = AiRoutes.route(here, giran);
		final int total = route == null ? 0 : route.stream().mapToInt(AiData.Hop::fee).sum();
		if ((route == null) || route.isEmpty() || (me.getAdena() < total))
		{
			LOGGER.info("AiBot: " + _bot.getName() + " cannot get to Giran (" + (route == null ? "no route" : total + " adena needed") + ") - skips crafting and market.");
			if (dbg())
			{
				dbg("TRIP", "TRAVEL: cannot get from town " + here + " to Giran " + giran + ": " + (route == null ? "no route" : route.isEmpty() ? "empty route" : "need " + total + " adena, have " + me.getAdena()));
			}
			luxuryMissed("no road to Giran");
			_tripStep = TripStep.MARKET_SELL; // nextStep() continues with warehouse / equip.
			nextStep();
			return;
		}
		final AiData.Hop hop = route.get(0);
		final AiData.Town town = AiData.getTowns().get(here);
		final Npc gk = find(me, n -> n.getId() == town.gk());
		if (dbg() && (gk == null))
		{
			dbg("NPC", "TRAVEL: gatekeeper " + town.gk() + " of town " + here + " NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me) + " - teleporting without walking to him");
		}
		if ((gk != null) && !walkTo(me, gk))
		{
			return;
		}
		if (dbg())
		{
			dbg("TRIP", "TRAVEL: route " + route.stream().map(h -> h.name() + "(" + h.fee() + ")").toList() + ", total " + total + ", hop " + hop.name() + " -> " + hop.x() + "," + hop.y() + "," + hop.z());
		}
		if (_bot.payAndTeleport(hop.fee(), new Location(hop.x(), hop.y(), hop.z()), gk))
		{
			LOGGER.info("AiBot: " + _bot.getName() + " teleports to " + hop.name() + " (" + hop.fee() + " adena).");
			_stepStarted = System.currentTimeMillis();
		}
	}
	
	/** Giran: buy wished parts/recipes/materials from private stores (other bots or players); if nobody sells - WTB in the trade chat. */
	private void marketBuyStep(Player me)
	{
		final Map<Integer, Integer> wish = new HashMap<>(_wish.missing());
		final Player seller = AiSocial.findSellerOf(me, wish.keySet(), 2500);
		if (dbg())
		{
			dbg("MARKET", "MARKET_BUY: wish " + describe(wish) + ", seller " + (seller == null ? "NONE within 2500" : AiBot.describeObject(me, seller)));
		}
		if (seller != null)
		{
			if (me.calculateDistance2D(seller) > INTERACT)
			{
				if (_bot.go(seller.getX(), seller.getY(), seller.getZ(), INTERACT - 30, "идёт к лавке игрока " + seller.getName()) == AiMove.Result.BLOCKED)
				{
					nextStep();
				}
				return;
			}
			final int bought = AiSocial.buyFromStore(me, seller, wish);
			if (bought > 0)
			{
				LOGGER.info("AiBot: " + _bot.getName() + " bought " + bought + " wished item(s) from " + seller.getName() + "'s store.");
				_wish = AiBrain.wishlist(AiSocial.snapshot(me, minutesSinceMarket(), Set.of()), _bot.getName(), _bot.getSupply().rates().income());
				_stepStarted = System.currentTimeMillis();
				return; // Maybe another store has more.
			}
		}
		final long now = System.currentTimeMillis();
		if (!_wish.missing().isEmpty() && ((now - _lastWtb) > WTB_EVERY_MS))
		{
			_lastWtb = now;
			AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.TRADE, "WTB " + describe(wtb(_wish.missing())) + " - PM or open a store in Giran");
		}
		nextStep();
	}

	/** Core 06.12c: the leaves of the goal in the trade chat - at most {@value #WTB_LEAVES}, the dearest (count x reference value) first. */
	private static final int WTB_LEAVES = 5;

	private static Map<Integer, Integer> wtb(Map<Integer, Integer> leaves)
	{
		final List<Map.Entry<Integer, Integer>> list = new ArrayList<>(leaves.entrySet());
		list.sort((a, b) -> Long.compare((long) b.getValue() * AiCraftChain.unitValue(b.getKey()), (long) a.getValue() * AiCraftChain.unitValue(a.getKey())));
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<Integer, Integer> e : list.subList(0, Math.min(WTB_LEAVES, list.size())))
		{
			out.put(e.getKey(), e.getValue());
		}
		return out;
	}
	
	/** Giran warehouse: take out what the crafts need (recomputed with bag + warehouse) and the goods for the store. */
	private void warehouseOutStep(Player me)
	{
		final Npc keeper = find(me, Npc::isWarehouse);
		if (keeper == null)
		{
			if (dbg())
			{
				dbg("NPC", "WAREHOUSE_OUT: warehouse keeper NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me));
			}
			nextStep();
			return;
		}
		if (!walkTo(me, keeper))
		{
			return;
		}
		final AiBrain.Snapshot s = AiSocial.snapshot(me, minutesSinceMarket(), _wish.items());
		final Map<Integer, Integer> counts = new HashMap<>(s.bag());
		s.wh().forEach((k, v) -> counts.merge(k, v, Integer::sum));
		// Intermediate resources for the craft goal first (Resource Crafter), then the gear that can be made now.
		// Core 06.12c (owner quiz 06.12): the whole chain of the goal, then of the plan; the gear crafts see the stocks after them.
		// Core 14.11: the fee of a gear craft may come from the bank (the bank is the gear fund) - taken out below with the materials.
		final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
		final AiCraftChain.Made made = AiCraftChain.make(_wish.make(), counts, AiCraftChain.tripBudget(me.getAdena(), bank));
		final List<Integer> crafts = new ArrayList<>(made.crafts());
		for (int id : AiBrain.pickCrafts(s.level(), s.profile(), made.left(), s.worn(), (int) Math.max(0, Math.min(Integer.MAX_VALUE, (me.getAdena() + bank) - 100_000)), null, (id, fee) -> !AiGearDeal.jewelWaits(s, id, fee))) // ADR-0074
		{
			crafts.add(id);
		}
		for (int id : _toCraft)
		{
			if (!crafts.contains(id))
			{
				crafts.add(id);
			}
		}
		_toCraft.clear();
		_toCraft.addAll(crafts);
		// Core 06.12c: the net need - what an earlier craft of this trip makes is not taken out of the warehouse.
		final Map<Integer, Integer> need = new HashMap<>();
		final Map<Integer, Integer> produced = new HashMap<>();
		for (int id : crafts)
		{
			final AiData.Recipe r = AiData.getRecipe(id);
			if (r == null)
			{
				continue;
			}
			for (int[] ing : r.ingredients())
			{
				final int fromMade = Math.min(ing[1], produced.getOrDefault(ing[0], 0));
				if (fromMade > 0)
				{
					produced.merge(ing[0], -fromMade, Integer::sum);
				}
				if (ing[1] > fromMade)
				{
					need.merge(ing[0], ing[1] - fromMade, Integer::sum);
				}
			}
			produced.merge(r.product(), r.count(), Integer::sum);
		}
		if (dbg())
		{
			dbg("WH", "WAREHOUSE_OUT: crafts planned " + crafts.stream().map(id -> AiData.getRecipe(id) == null ? String.valueOf(id) : AiData.getRecipe(id).name()).toList() + ", materials needed " + describe(need) + ", market " + _trip.market());
		}
		for (Map.Entry<Integer, Integer> e : need.entrySet())
		{
			final int lack = e.getValue() - me.getInventory().getInventoryItemCount(e.getKey(), -1, false);
			if (lack > 0)
			{
				AiSocial.withdraw(me, e.getKey(), lack, keeper, true); // Core 01.12c: crafted on this trip - a free slot is enough.
			}
		}
		int fees = 0;
		for (int id : crafts)
		{
			fees += AiSocial.craftFee(me, AiData.getRecipe(id));
		}
		if ((fees > me.getAdena()) && (bank > 0))
		{
			AiSocial.withdraw(me, 57, (int) Math.min(bank, fees - me.getAdena()), keeper); // Core 14.11: the crafters' fee.
		}
		if (_trip.market())
		{
			for (Item item : new ArrayList<>(me.getWarehouse().getItems()))
			{
				if (AiBrain.use(item.getId(), false, _wish.items()) == AiBrain.Use.TRADE)
				{
					AiSocial.withdraw(me, item.getId(), item.getCount(), keeper);
				}
			}
		}
		nextStep();
	}

	/** Core 14.11: the worn weapon's item id (0 = none). */
	static int weaponId(Player me)
	{
		final Item w = me.getInventory().getPaperdollItem(org.l2jmobius.gameserver.entity.itemcontainer.Inventory.PAPERDOLL_RHAND);
		return w == null ? 0 : w.getId();
	}

	/**
	 * Core 14.11 (AiMarket): in town, the missing goal items no merchant sells - the best free bot that holds them is asked in
	 * whispers, they agree on the price and it comes here (AiMeet sale); the trip waits for the hand-over. The adena it lacks
	 * comes out of the warehouse first.
	 */
	private void botMarketStep(Player me)
	{
		if (_sale != null)
		{
			if (!_sale.over)
			{
				return; // AiMeet drives the bot until the sale ends.
			}
			if (dbg())
			{
				dbg("MARKET", "BOT_MARKET: sale with " + _sale.donor.getName() + " " + (_sale.success ? "DONE" : "FAILED") + ": " + _sale.why);
			}
			AiCraftLab.onBotSale(_sale.donor.getName(), _bot.getName(), _sale.success, _sale.why); // Core 26.11b: the lab's checklist.
			_sale = null;
			_saleOffer = null;
			_wish = AiBrain.wishlist(AiSocial.snapshot(me, minutesSinceMarket(), Set.of()), _bot.getName(), _bot.getSupply().rates().income());
			nextStep();
			return;
		}
		if (_saleOffer == null)
		{
			final Map<Integer, Integer> wanted = AiMarket.wanted(_wish);
			_saleTown = AiBuffs.nearestTown(me.getX(), me.getY());
			final AiMarket.Offer offer = AiMarket.bestOffer(_bot, wanted, _saleTown);
			if (dbg())
			{
				dbg("MARKET", "BOT_MARKET in " + (_saleTown < 0 ? "?" : AiKb.townName(_saleTown)) + ": wants " + describe(wanted) + ", offered by bots " + wanted.keySet().stream().map(id -> AiMarket.offered(id)).toList() + " -> " + (offer == null ? "NO free bot can come within " + AiMarket.MAX_ETA_S + " s" : offer.seller().getName() + " has " + AiMarket.describe(offer.goods()) + " (value " + offer.value() + ", ~" + offer.eta() + " s away)"));
			}
			if (offer == null)
			{
				nextStep();
				return;
			}
			_saleOffer = offer;
			_salePrice = (int) Math.min(Integer.MAX_VALUE, Math.round(offer.value() * 1.6)); // The most it may cost; the talk settles it.
		}
		if (me.getAdena() < _salePrice)
		{
			final Npc keeper = find(me, Npc::isWarehouse);
			final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
			if ((keeper != null) && (bank > 0))
			{
				if (!walkTo(me, keeper))
				{
					return;
				}
				AiSocial.withdraw(me, 57, (int) Math.min(bank, _salePrice - me.getAdena()), keeper);
			}
		}
		final AiMarket.Offer o = _saleOffer;
		if (!AiMarket.free(o.seller()))
		{
			_saleOffer = null; // Busy now: another seller next tick, or none.
			return;
		}
		final int price = AiMarket.haggle(_bot, o);
		if (me.getAdena() < price)
		{
			if (dbg())
			{
				dbg("MARKET", "BOT_MARKET: " + o.seller().getName() + " wants " + price + " for " + AiMarket.describe(o.goods()) + ", the bot has " + me.getAdena() + " - no deal");
			}
			AiSocial.whisper(me, o.seller().getPlayer(), "не, дороговато для меня пока. в другой раз");
			nextStep();
			return;
		}
		_sale = AiMeet.startSale(_bot, o.seller(), o.goods(), price, _saleTown);
		_stepStarted = System.currentTimeMillis();
	}

	/**
	 * Core 14.11: Giran - the goal's ingredients out of the warehouse, then the crystals / gemstones / merchant items it still lacks
	 * bought (GM shop, gem merchants) with the adena of the bag and the bank, then the goal goes to the crafters (CRAFT).
	 */
	private void craftBuyStep(Player me)
	{
		final AiData.Recipe r = AiData.getRecipe(_wish.recipe());
		if (r == null)
		{
			nextStep();
			return;
		}
		if (_goalBuy == null)
		{
			if (_toCraft.contains(r.id()))
			{
				nextStep(); // The trip crafts the goal already (AiBrain.pickCrafts): no second purchase of its crystals.
				return;
			}
			final AiBrain.Snapshot s = AiSocial.snapshot(me, minutesSinceMarket(), _wish.items());
			// Core 06.12c: the goal's ingredients after the crafts of this trip before it (the Resource Crafter makes its intermediates).
			final Map<Integer, Integer> before = AiCraftChain.holdings(s);
			final Map<Integer, Integer> after = AiCraftChain.afterCrafts(_toCraft, before);
			final Map<Integer, Integer> made = new HashMap<>();
			after.forEach((k, v) ->
			{
				final int d = v - before.getOrDefault(k, 0);
				if (d != 0)
				{
					made.put(k, d);
				}
			});
			final Map<Integer, Integer> buy = new HashMap<>();
			long cost = AiSocial.craftFee(me, r) + queuedFees(me); // Core 06.12c: the crafts before the goal are paid on CRAFT first.
			for (int[] ing : r.ingredients())
			{
				final int lack = ing[1] - after.getOrDefault(ing[0], 0);
				if (lack <= 0)
				{
					continue;
				}
				final AiData.Supply sup = AiData.getSupply(ing[0]);
				if ((sup == null) || (AiGmShop.sellers(sup.itemId(), sup.sellers()).isEmpty() && !AiShotKit.counterSells(sup))) // G1a: what only a closed GM shop sells - S: unless the Luxury Shop does.
				{
					if (dbg())
					{
						dbg("CRAFT", "CRAFT_BUY: goal " + _wish.targets() + " not ready - still lacks " + AiCraftChain.names(List.of(ing[0])) + " x" + lack + " (no merchant sells it)");
					}
					nextStep();
					return;
				}
				buy.put(ing[0], lack);
				cost += (long) AiShotKit.goalPrice(sup) * lack; // S: the counter's price for a Luxury Shop leaf.
			}
			final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
			if ((me.getAdena() + bank) < cost)
			{
				if (dbg())
				{
					dbg("CRAFT", "CRAFT_BUY: goal " + _wish.targets() + " needs " + cost + " adena (purchases " + describe(buy) + " + fee), the bot has " + me.getAdena() + " + bank " + bank);
				}
				nextStep();
				return;
			}
			if (AiGearDeal.jewelWaits(s, _wish.item(), cost)) // ADR-0074 (owner quiz 16.12): no jewel before the weapon.
			{
				if (dbg())
				{
					dbg("CRAFT", "CRAFT_BUY: goal " + _wish.targets() + " waits - the weapon first");
				}
				nextStep();
				return;
			}
			if (AiCrystalWork.waitsForMammon(this, _bot, me, buy, System.currentTimeMillis())) // ADR-1010: A / S gems for Ancient Adena first.
			{
				_bot.event("shop", "гемы на " + String.join(", ", _wish.targets()) + " возьму у Маммона за Ancient Adena, не за адену");
				nextStep();
				return;
			}
			_goalBuy = buy;
			_goalMade = made;
			_goalOut = false;
			AiCraftLab.onCraftBuy(_bot.getName(), describe(buy), cost); // Core 26.11b: crystals / gems of the goal from the merchants.
			if (dbg())
			{
				dbg("CRAFT", "CRAFT_BUY: goal " + _wish.targets() + " - takes the materials out, buys " + describe(buy) + ", cost with the fee " + cost);
			}
		}
		if (!_goalOut)
		{
			final Npc keeper = find(me, Npc::isWarehouse);
			if (keeper != null)
			{
				if (!walkTo(me, keeper))
				{
					return;
				}
				// Core 28.11b (28.11: "withdraw Doom Gloves Part: took 0/13", "CANNOT buy Crystal: B-Grade: no inventory slot"): room first.
				final Set<Integer> own = new HashSet<>(_goalBuy.keySet());
				for (int[] ing : r.ingredients())
				{
					own.add(ing[0]);
				}
				if (AiSocial.makeRoom(me, keeper, AiBag.ROOM_CRAFT, _wish.items(), own) < AiBag.ROOM_CRAFT)
				{
					if (dbg())
					{
						dbg("CRAFT", "CRAFT_BUY: the bag has " + AiBag.freeSlots(me) + " free slots after the warehouse - the goal waits for an emptier bag");
					}
					_goalBuy.clear();
					_goalMade = Map.of();
					nextStep();
					return;
				}
				for (int[] ing : r.ingredients())
				{
					// Core 06.12c: what this trip makes is not taken out; what an earlier craft eats is taken out on top.
					final int lack = ing[1] - me.getInventory().getInventoryItemCount(ing[0], -1, false) - _goalMade.getOrDefault(ing[0], 0);
					if ((lack > 0) && !_goalBuy.containsKey(ing[0]))
					{
						AiSocial.withdraw(me, ing[0], lack, keeper, true); // Core 01.12c: the goal is crafted on this trip.
					}
				}
				long cost = AiSocial.craftFee(me, r) + queuedFees(me);
				for (Map.Entry<Integer, Integer> e : _goalBuy.entrySet())
				{
					cost += (long) AiShotKit.goalPrice(AiData.getSupply(e.getKey())) * e.getValue();
				}
				final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
				if ((me.getAdena() < cost) && (bank > 0))
				{
					AiSocial.withdraw(me, 57, (int) Math.min(bank, cost - me.getAdena()), keeper);
				}
			}
			_goalOut = true;
			_stepStarted = System.currentTimeMillis();
		}
		if (AiCrystalWork.step(this, _bot, me, _goalBuy)) // ADR-1010: a crystallizer breaks a cheap piece of the merchant instead of buying crystals.
		{
			return;
		}
		for (Map.Entry<Integer, Integer> e : new ArrayList<>(_goalBuy.entrySet()))
		{
			final AiData.Supply sup = AiData.getSupply(e.getKey());
			final Npc seller = find(me, n -> AiShotKit.sellsAt(sup, n.getId())); // S: a Luxury Shop leaf at 30098.
			if (seller == null)
			{
				if (dbg())
				{
					dbg("CRAFT", "CRAFT_BUY: nobody within " + NPC_SEARCH_RANGE + " sells " + sup.name() + " - the goal waits");
				}
				_goalBuy.clear();
				_goalMade = Map.of();
				nextStep();
				return;
			}
			if (!walkTo(me, seller))
			{
				return;
			}
			for (Map.Entry<Integer, Integer> b : new ArrayList<>(_goalBuy.entrySet()))
			{
				final AiData.Supply bs = AiData.getSupply(b.getKey());
				if (AiShotKit.sellsAt(bs, seller.getId()))
				{
					if (AiTraders.luxuryAt(seller.getId()) ? AiTraders.buy(me, seller, b.getKey(), b.getValue()) == null : AiSocial.buyFromNpc(me, b.getKey(), b.getValue(), AiShotKit.priceAt(bs, seller.getId()), seller)) // S: the Luxury Shop goods only by AiTraders.buy. The review of 29.12 (second look): the price of this very seller, asked again here.
					{
						_bot.event("buy", "купил " + bs.name() + " x" + b.getValue() + " у " + seller.getName() + " на " + String.join(", ", _wish.targets()));
					}
					_goalBuy.remove(b.getKey());
				}
			}
			_stepStarted = System.currentTimeMillis();
			return;
		}
		if (AiCrystalWork.smith(this, _bot, me))
		{
			return;
		}
		final boolean ready = readyOnTrip(me, r);
		if (ready && !_toCraft.contains(r.id()))
		{
			_toCraft.add(r.id()); // At the end: CRAFT makes the intermediates first.
			LOGGER.info("AiBot: " + _bot.getName() + " has everything for " + r.name() + " - crafts it.");
		}
		else if (dbg() && !ready)
		{
			dbg("CRAFT", "CRAFT_BUY: still missing for " + r.name() + ": " + AiSocial.missingForCraft(me, r));
		}
		nextStep();
	}

	/** Core 06.12c: the fees of the crafts already in the trip's queue (the Resource Crafter chain, the gear crafts) - an unknown recipe is skipped. */
	private long queuedFees(Player me)
	{
		long fees = 0;
		for (int id : _toCraft)
		{
			final AiData.Recipe q = AiData.getRecipe(id);
			if (q != null)
			{
				fees += AiSocial.craftFee(me, q);
			}
		}
		return fees;
	}

	/**
	 * Core 06.12c: the goal can be crafted on this trip - every ingredient in the bag plus what the crafts before it make ({@link #_goalMade}),
	 * and the adena for its fee. With nothing made on the trip - AiSocial.missingForCraft.
	 */
	private boolean readyOnTrip(Player me, AiData.Recipe r)
	{
		for (int[] ing : r.ingredients())
		{
			if ((me.getInventory().getInventoryItemCount(ing[0], -1, false) + _goalMade.getOrDefault(ing[0], 0)) < ing[1])
			{
				return false;
			}
		}
		return me.getAdena() >= AiSocial.craftFee(me, r);
	}

	/**
	 * Core 14.11 (user 14.11: "let them buy the SA and insert it themselves"): blacksmith jobs one by one - the soul crystal from the
	 * GM shop and the gemstones from a merchant if the bag lacks them (adena from the bank), then the blacksmith's exchange
	 * (AiSocial.smithExchange: the weapon keeps its enchant); a crafted Sealed glove / boot becomes the piece of the bot's armor type.
	 */
	private void smithStep(Player me)
	{
		if (_smithJobs == null)
		{
			final AiBrain.Snapshot s = AiSocial.snapshot(me, minutesSinceMarket(), _wish.items());
			_smithJobs = new ArrayList<>(AiCraft.smithJobs(s, weaponId(me)));
			final AiCraft.SmithJob augment = AiEnchant.augmentJob(me); // Core 28.11b: a life stone into the weapon.
			if ((augment != null) && !AiCraft.waitsForWeapon(augment, s)) // ADR-0074: a paid re-roll waits for the weapon.
			{
				_smithJobs.add(augment);
			}
			if (dbg())
			{
				dbg("SMITH", "SMITH: jobs " + _smithJobs.stream().map(AiCraft.SmithJob::what).toList());
			}
		}
		if (_smithJobs.isEmpty())
		{
			nextStep();
			return;
		}
		final AiCraft.SmithJob job = _smithJobs.get(0);
		// 1. What the bag lacks: bought (soul crystal - GM shop, gemstones - a merchant), the adena out of the bank first.
		for (Map.Entry<Integer, Integer> e : job.extra().entrySet())
		{
			final int lack = e.getValue() - me.getInventory().getInventoryItemCount(e.getKey(), -1, false);
			if (lack <= 0)
			{
				continue;
			}
			final AiData.Supply sup = AiData.getSupply(e.getKey());
			final Npc seller = sup == null ? null : find(me, n -> AiShotKit.priceAt(sup, n.getId()) >= 0); // The review of 29.12 (second look): who sells it to a bot now.
			if (seller == null)
			{
				if (dbg())
				{
					dbg("SMITH", "SMITH " + job.what() + ": nobody within " + NPC_SEARCH_RANGE + " sells " + (sup == null ? e.getKey() : sup.name()) + " - next time");
				}
				_smithJobs.remove(0);
				return;
			}
			final long need = ((long) AiShotKit.priceAt(sup, seller.getId()) * lack) + job.adena();
			if (me.getAdena() < need)
			{
				final Npc keeper = find(me, Npc::isWarehouse);
				final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
				if ((keeper == null) || (bank < (need - me.getAdena())))
				{
					_smithJobs.remove(0);
					return;
				}
				if (!walkTo(me, keeper))
				{
					return;
				}
				if (AiSocial.withdraw(me, 57, (int) (need - me.getAdena()), keeper) <= 0)
				{
					// Core 28.11b (28.11: Lb51BountyHunter, 624 slots in the bag, tried every 3 s for 25 min): nothing came out - next job.
					if (dbg())
					{
						dbg("SMITH", "SMITH " + job.what() + ": the warehouse gave no adena (bag " + me.getInventory().getSize() + " stacks) - job dropped");
					}
					_smithJobs.remove(0);
					return;
				}
				_stepStarted = System.currentTimeMillis(); // Every NPC of the job is a walk across the town.
				return;
			}
			if (!walkTo(me, seller))
			{
				return;
			}
			if (AiSocial.buyFromNpc(me, e.getKey(), lack, AiShotKit.priceAt(sup, seller.getId()), seller))
			{
				_bot.event("buy", "купил " + sup.name() + " x" + lack + " у " + seller.getName() + " (" + job.what() + ")");
			}
			else
			{
				_smithJobs.remove(0);
			}
			_stepStarted = System.currentTimeMillis();
			return;
		}
		if (me.getAdena() < job.adena())
		{
			final Npc keeper = find(me, Npc::isWarehouse);
			final long bank = me.getWarehouse().getInventoryItemCount(57, -1);
			if ((keeper == null) || (bank < (job.adena() - me.getAdena())))
			{
				_smithJobs.remove(0);
				return;
			}
			if (!walkTo(me, keeper))
			{
				return;
			}
			if (AiSocial.withdraw(me, 57, job.adena() - me.getAdena(), keeper) <= 0)
			{
				if (dbg())
				{
					dbg("SMITH", "SMITH " + job.what() + ": the warehouse gave no adena - job dropped"); // Core 28.11b: no endless retry.
				}
				_smithJobs.remove(0);
				return;
			}
			_stepStarted = System.currentTimeMillis();
			return;
		}
		// 2. The blacksmith.
		final Npc smith = find(me, n -> job.npcs().contains(n.getId()));
		if (smith == null)
		{
			if (dbg())
			{
				dbg("SMITH", "SMITH " + job.what() + ": no blacksmith " + job.npcs() + " within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me));
			}
			_smithJobs.remove(0);
			return;
		}
		if (!walkTo(me, smith))
		{
			return;
		}
		if (job.product() == AiEnchant.AUGMENT)
		{
			// Core 28.11b (user quiz 28.11): the life stone into the worn weapon, a re-roll without a useful skill.
			final String result = AiEnchant.augment(me, smith, _bot);
			_smithJobs.remove(0);
			LOGGER.info("AiBot: " + _bot.getName() + " at " + smith.getName() + ": " + job.what() + " -> " + result + ".");
			if (dbg())
			{
				dbg("SMITH", "AUGMENT at " + smith.getName() + ": " + job.what() + " -> " + result);
			}
			_bot.equipBestNow();
			_stepStarted = System.currentTimeMillis();
			return;
		}
		final Item made = AiSocial.smithExchange(me, job.from(), job.extra(), job.adena(), job.product(), smith, job.what());
		_smithJobs.remove(0);
		if (made != null)
		{
			LOGGER.info("AiBot: " + _bot.getName() + " at " + smith.getName() + ": " + job.what() + " -> " + made.getTemplate().getName() + ".");
			_bot.event("smith", (job.sa() ? "вставил" + _bot.getPersona().g("", "а") + " SA у " + smith.getName() + ": " : "распечатал" + _bot.getPersona().g("", "а") + " у " + smith.getName() + ": ") + made.getTemplate().getName());
			if (job.sa())
			{
				AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.GENERAL, "yes! " + made.getTemplate().getName());
			}
			_bot.equipBestNow();
		}
		_stepStarted = System.currentTimeMillis();
	}

	/** Walks to the crafter of the next recipe and crafts it (failures are logged; materials are lost like in dwarven craft). */
	private void craftStep(Player me)
	{
		if (_toCraft.isEmpty())
		{
			nextStep();
			return;
		}
		final AiData.Recipe recipe = AiData.getRecipe(_toCraft.get(0));
		final int id = crafterOf(_toCraft.get(0));
		final Npc crafter = id < 0 ? null : find(me, n -> n.getId() == id);
		if ((recipe == null) || (crafter == null))
		{
			if (dbg())
			{
				dbg("CRAFT", "CRAFT: skip recipe " + _toCraft.get(0) + ": " + (recipe == null ? "unknown recipe" : "crafter " + id + " NOT FOUND within " + NPC_SEARCH_RANGE + " of " + AiBot.pos(me)));
			}
			_toCraft.remove(0);
			return;
		}
		if (!walkTo(me, crafter))
		{
			return;
		}
		// Up to 10 crafts per tick at the same crafter (resource chains are long).
		for (int i = 0; (i < 10) && !_toCraft.isEmpty(); i++)
		{
			final AiData.Recipe r = AiData.getRecipe(_toCraft.get(0));
			if ((r == null) || ((i > 0) && (crafterOf(r.id()) != id)))
			{
				break;
			}
			final AiSocial.CraftResult result = AiSocial.craft(me, r, crafter);
			if ((AiData.getGear(r.product()) != null) || !result.success())
			{
				LOGGER.info("AiBot: " + _bot.getName() + " at " + crafter.getName() + ": " + result.message());
			}
			if (result.success() && (AiData.getGear(r.product()) != null))
			{
				AiEconomy.made(AiEconomy.Way.CRAFT, r.product(), 1, _bot.getName()); // ADR-0085: the ECONOMY line.
				AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.GENERAL, "yes! " + r.name());
			}
			if (AiData.getGear(r.product()) != null)
			{
				AiCraftLab.onCraft(_bot.getName(), r, result.success(), result.message()); // Core 26.11b: the lab's checklist.
			}
			_toCraft.remove(0);
		}
		_stepStarted = System.currentTimeMillis();
	}
	
	private static int crafterOf(int recipeId)
	{
		for (AiData.Crafter c : AiData.getCrafters())
		{
			for (List<Integer> page : c.pages())
			{
				if (page.contains(recipeId))
				{
					return c.npcId();
				}
			}
		}
		return -1;
	}
	
	/**
	 * Giran: a private sell store with the top parts / recipes / gear the bot does not need, for {@value #MARKET_HOLD_MS} ms
	 * (or until sold out), with a WTS line in the trade chat. Players buy with the normal store window, bots in MARKET_BUY.
	 */
	private void marketSellStep(Player me, long now)
	{
		if (_marketUntil == 0)
		{
			if (_storeSpot == null)
			{
				final double a = Math.toRadians(org.l2jmobius.commons.util.Rnd.get(360));
				final int r = 600 + org.l2jmobius.commons.util.Rnd.get(300);
				_storeSpot = new Location(SQUARE_X + (int) (Math.cos(a) * r), SQUARE_Y + (int) (Math.sin(a) * r), SQUARE_Z);
			}
			if (Math.hypot(me.getX() - _storeSpot.getX(), me.getY() - _storeSpot.getY()) > 120)
			{
				if (_bot.go(_storeSpot.getX(), _storeSpot.getY(), _storeSpot.getZ(), 100, "идёт на площадь Гирана открыть лавку") == AiMove.Result.BLOCKED)
				{
					_storeSpot = null; // Another spot next tick.
				}
				return;
			}
			final List<Item> goods = AiSocial.sortBag(me, AiSocial.profile(me), _wish.items()).get(AiBrain.Use.TRADE);
			if (dbg())
			{
				dbg("MARKET", "MARKET_SELL: at store spot " + AiBot.pos(me) + ", " + goods.size() + " tradeable item(s) in the bag");
			}
			final String first = goods.isEmpty() ? "" : goods.get(0).getTemplate().getName();
			final int listed = AiSocial.openSellStore(me, goods, "WTS " + first);
			_storeSpot = null;
			if (listed == 0)
			{
				nextStep();
				return;
			}
			_marketUntil = now + MARKET_HOLD_MS;
			_lastMarket = now;
			final List<String> names = new ArrayList<>();
			for (Item item : goods)
			{
				if (names.size() < 4)
				{
					names.add(item.getTemplate().getName() + (item.getCount() > 1 ? " x" + item.getCount() : ""));
				}
			}
			LOGGER.info("AiBot: " + _bot.getName() + " opened a store in Giran with " + listed + " item(s): " + names + ".");
			AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.TRADE, "WTS " + String.join(", ", names) + (goods.size() > 4 ? " and more" : "") + " - my store in Giran");
			return;
		}
		if ((now < _marketUntil) && AiSocial.isSelling(me))
		{
			_stepStarted = now; // Holding the store.
			return;
		}
		AiSocial.closeStore(me);
		LOGGER.info("AiBot: " + _bot.getName() + " closed the store (adena " + me.getAdena() + ").");
		_marketUntil = 0;
		nextStep();
	}
}
