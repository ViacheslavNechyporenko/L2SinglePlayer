/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz "manor"): the castles' manor lives - a castle of a bot lord gets its seeds and its crop purchase from the
 * lord (by character: a greedy one sells the seeds dearer and buys the crops cheaper), a castle without an owner gets the server's standard
 * manor (every seed at its limit and reference price, every crop bought) - the core skips such castles; every bot with seeds of the land it
 * hunts in sows its monsters (the seed on a fresh monster) and harvests them (the Harvester on the corpse); the crops are sold to the
 * castle's manor for its reward, what the manor does not take goes to the Market, the reward materials to a crafter of the bot's clan
 * standing next to it.
 * Body file (CLAUDE.md 2.3): core calls allowed - manor, items, NPC dialogs.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.CastleManorManager;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.manor.CropProcure;
import org.l2jmobius.gameserver.mechanics.siege.manor.Seed;
import org.l2jmobius.gameserver.mechanics.siege.manor.SeedProduction;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * Castles every {@value #CASTLE_TICK_MS} ms ({@link #castleTick}); a bot's sowing in its reflexes ({@link #sowReflex}, the seed before
 * the first hit), the harvest at its kill ({@link #onKill}); the town job at the Manor Manager ({@link #pick}: crops sold, seeds and a
 * Harvester bought) through AiSigns' jobs.
 */
final class AiManor
{
	private static final Logger LOGGER = Logger.getLogger(AiManor.class.getName());

	static final int HARVESTER = 5125;
	private static final long CASTLE_TICK_MS = 5 * 60_000L;
	/** Castle id -> its Manor Managers (kb npcs.json, "Manor Manager" by castle). */
	private static final Map<Integer, Set<Integer>> MANAGERS = Map.of(1, Set.of(35103), 2, Set.of(35145), 3, Set.of(35187), 4, Set.of(35229, 35230, 35231), 5, Set.of(35277), 6, Set.of(35319), 7, Set.of(35366), 8, Set.of(35512), 9, Set.of(35558, 35644, 35645));
	private static final int SEEDS_BUY = 20;
	private static final int SEEDS_KEEP = 5;
	private static final long JOB_GAP_MS = 30 * 60_000L;
	/** Monsters the bot fought lately (npc ids) - the seeds it buys are for them. */
	private static final Map<String, Set<Integer>> FOUGHT = new ConcurrentHashMap<>();
	private static final Map<String, Long> NEXT_JOB = new ConcurrentHashMap<>();
	private static final Map<String, Long> SOWN_AT = new ConcurrentHashMap<>();
	/** Castle id -> the day of the year its standard manor was filled (the castles without an owner). */
	private static final Map<Integer, Integer> FILLED = new ConcurrentHashMap<>();
	/** Castle id -> the day of the year a bot lord set the next period. */
	private static final Map<Integer, Integer> LORD_SET = new ConcurrentHashMap<>();
	/** Seed ids of the castles' production without an item template (logged once each, then skipped quietly). */
	private static final Set<Integer> NO_TEMPLATE_SEEDS = ConcurrentHashMap.newKeySet();

	private AiManor()
	{
	}

	static void init()
	{
		ThreadPool.scheduleAtFixedRate(AiManor::castleTick, 90_000, CASTLE_TICK_MS);
	}

	private static boolean dbg(Player p)
	{
		return AiDebugLog.on(p.getName());
	}

	private static void dbg(Player p, String text)
	{
		AiDebugLog.log(p.getName(), "MANOR", text);
	}

	// ---------------------------------------------------------------- the castles

	static void castleTick()
	{
		try
		{
			final CastleManorManager manor = CastleManorManager.getInstance();
			if (manor.isUnderMaintenance())
			{
				return;
			}
			final int today = java.time.LocalDate.now().getDayOfYear();
			for (Castle c : CastleManager.getInstance().getCastles())
			{
				final int id = c.getResidenceId();
				if (manor.getSeedsForCastle(id).isEmpty())
				{
					continue;
				}
				final Clan owner = c.getOwner();
				if (owner == null)
				{
					if (FILLED.getOrDefault(id, -1) != today)
					{
						standard(manor, id);
						FILLED.put(id, today);
					}
					continue;
				}
				final AiBot lord = AiBotManager.getInstance().getBot(owner.getLeaderName());
				if ((lord != null) && manor.isModifiablePeriod() && (LORD_SET.getOrDefault(id, -1) != today))
				{
					lordSets(manor, c, lord);
					LORD_SET.put(id, today);
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("AiManor: castle tick failed: " + e);
		}
	}

	/**
	 * User 19.11 ("a castle of the NPC - the server's standard manor"): every seed of the castle at its limit and reference price, every
	 * crop bought at its limit and reference price (reward 1). The core's day change skips a castle without an owner, so the current lists
	 * are written here once a day (the manager's private maps - there is no setter for the current period).
	 */
	@SuppressWarnings("unchecked")
	private static void standard(CastleManorManager manor, int castleId)
	{
		final List<SeedProduction> seeds = new ArrayList<>();
		final List<CropProcure> crops = new ArrayList<>();
		for (Seed s : manor.getSeedsForCastle(castleId))
		{
			seeds.add(new SeedProduction(s.getSeedId(), s.getSeedLimit(), s.getSeedReferencePrice(), s.getSeedLimit()));
			crops.add(new CropProcure(s.getCropId(), s.getCropLimit(), 1, s.getCropLimit(), s.getCropReferencePrice()));
		}
		try
		{
			for (String field : new String[]
			{
				"_production",
				"_productionNext"
			})
			{
				final java.lang.reflect.Field f = CastleManorManager.class.getDeclaredField(field);
				f.setAccessible(true);
				((Map<Integer, List<SeedProduction>>) f.get(manor)).put(castleId, new ArrayList<>(seeds));
			}
			for (String field : new String[]
			{
				"_procure",
				"_procureNext"
			})
			{
				final java.lang.reflect.Field f = CastleManorManager.class.getDeclaredField(field);
				f.setAccessible(true);
				((Map<Integer, List<CropProcure>>) f.get(manor)).put(castleId, new ArrayList<>(crops));
			}
			LOGGER.info("AiManor: castle #" + castleId + " has no owner - the standard manor (" + seeds.size() + " seeds, " + crops.size() + " crops) for today.");
		}
		catch (Exception e)
		{
			LOGGER.warning("AiManor: cannot set the standard manor of castle #" + castleId + ": " + e);
		}
	}

	/**
	 * User 19.11 ("the bot lords set the seeds and the purchase themselves"): the next period by the lord's character - the seeds at
	 * (0.8 + 0.6 x greed) of the reference price, the crops bought at (1.2 - 0.5 x greed) of theirs, more of everything for a sociable
	 * lord; the whole cost within 70% of the treasury.
	 */
	private static void lordSets(CastleManorManager manor, Castle c, AiBot lord)
	{
		final AiPersona.Traits t = lord.getPersona().traits();
		final int id = c.getResidenceId();
		final double share = 0.4 + (0.5 * t.sociability());
		final List<SeedProduction> seeds = new ArrayList<>();
		final List<CropProcure> crops = new ArrayList<>();
		long cost = 0;
		for (Seed s : manor.getSeedsForCastle(id))
		{
			final int sPrice = clamp((int) Math.round(s.getSeedReferencePrice() * (0.8 + (0.6 * t.greed()))), s.getSeedMinPrice(), s.getSeedMaxPrice());
			final int sAmount = (int) (s.getSeedLimit() * share);
			final int cPrice = clamp((int) Math.round(s.getCropReferencePrice() * (1.2 - (0.5 * t.greed()))), s.getCropMinPrice(), s.getCropMaxPrice());
			final int cAmount = (int) (s.getCropLimit() * share * (1.1 - t.greed()));
			seeds.add(new SeedProduction(s.getSeedId(), sAmount, sPrice, sAmount));
			crops.add(new CropProcure(s.getCropId(), cAmount, t.honor() > 0.5 ? 1 : 2, cAmount, cPrice));
			cost += ((long) s.getSeedReferencePrice() * sAmount) + ((long) cPrice * cAmount);
		}
		final long budget = (long) (c.getTreasury() * 0.7);
		if ((cost > budget) && (cost > 0))
		{
			final double k = budget / (double) cost;
			final List<SeedProduction> s2 = new ArrayList<>();
			final List<CropProcure> c2 = new ArrayList<>();
			for (SeedProduction sp : seeds)
			{
				final int a = (int) (sp.getStartAmount() * k);
				s2.add(new SeedProduction(sp.getId(), a, sp.getPrice(), a));
			}
			for (CropProcure cp : crops)
			{
				final int a = (int) (cp.getStartAmount() * k);
				c2.add(new CropProcure(cp.getId(), a, cp.getReward(), a, cp.getPrice()));
			}
			seeds.clear();
			seeds.addAll(s2);
			crops.clear();
			crops.addAll(c2);
		}
		manor.setNextSeedProduction(seeds, id);
		manor.setNextCropProcure(crops, id);
		LOGGER.info("AiManor: lord " + lord.getName() + " of " + c.getName() + " set the manor of the next period: " + seeds.size() + " seeds, " + crops.size() + " crops, treasury " + c.getTreasury() + ".");
		lord.event("manor", "как владелец " + c.getName() + " назначил" + lord.getPersona().g("", "а") + " семена и закупку урожая на завтра (" + (t.greed() > 0.6 ? "подороже" : t.greed() < 0.35 ? "подешевле" : "по обычным ценам") + ")");
	}

	private static int clamp(int v, int min, int max)
	{
		return Math.max(min, max > 0 ? Math.min(max, v) : v);
	}

	// ---------------------------------------------------------------- sowing, harvesting (AiReflex / AiBot.onKill)

	/** The seed in the bag for this monster: a seed of the castle of the place whose level suits the monster (Sow.java +-5). */
	private static Item seedFor(Player me, Monster mob)
	{
		final int castle = MapRegionData.getInstance().getAreaCastle(me);
		if (castle <= 0)
		{
			return null;
		}
		for (Seed s : CastleManorManager.getInstance().getSeedsForCastle(castle))
		{
			if (Math.abs(s.getLevel() - mob.getLevel()) > 5)
			{
				continue;
			}
			final Item it = me.getInventory().getItemByItemId(s.getSeedId());
			if (it != null)
			{
				return it;
			}
		}
		return null;
	}

	/**
	 * User 19.11 ("all who have the seeds of their lands sow and harvest"): a fresh monster the bot attacks itself gets a seed first (the
	 * seed item - its Sowing skill, like a player). @return {@code true} if the bot sowed this tick
	 */
	static boolean sowReflex(AiBot bot, Player me)
	{
		if (!(me.getTarget() instanceof Monster mob) || mob.isAlikeDead() || mob.isRaid() || mob.isSeeded() || (mob.getCurrentHp() < (mob.getMaxHp() * 0.95)) || me.isCastingNow() || (me.getInventory().getItemByItemId(HARVESTER) == null))
		{
			return false;
		}
		final Player victim = AiBot.victimOf(mob) instanceof Player v ? v : null;
		if ((victim != null) && (victim != me))
		{
			return false; // Somebody else's fight.
		}
		final String key = me.getName() + "#" + mob.getObjectId();
		if (SOWN_AT.containsKey(key))
		{
			return false; // One try a monster.
		}
		final Item seed = seedFor(me, mob);
		if (seed == null)
		{
			return false;
		}
		SOWN_AT.put(key, System.currentTimeMillis());
		if (SOWN_AT.size() > 2000)
		{
			final long old = System.currentTimeMillis() - 600_000;
			SOWN_AT.values().removeIf(t -> t < old);
		}
		final boolean ok = use(me, seed);
		if (dbg(me))
		{
			dbg(me, "SOW " + seed.getName() + " on " + mob.getName() + " Lv" + mob.getLevel() + ": " + (ok ? "used" : "the game refused"));
		}
		return ok;
	}

	/** The bot's kill: the Harvester on a monster it sowed (a moment after, like the Sweeper); its id remembered for the seeds to buy. */
	static void onKill(AiBot bot, Player me, Attackable mob)
	{
		if ((me == null) || (mob == null))
		{
			return;
		}
		final Set<Integer> fought = FOUGHT.computeIfAbsent(me.getName(), k -> ConcurrentHashMap.newKeySet());
		fought.add(mob.getId());
		if (fought.size() > 40)
		{
			fought.remove(fought.iterator().next());
		}
		if (!(mob instanceof Monster m) || !m.isSeeded() || (m.getSeederId() != me.getObjectId()))
		{
			return;
		}
		final Item harvester = me.getInventory().getItemByItemId(HARVESTER);
		if (harvester == null)
		{
			return;
		}
		ThreadPool.schedule(() ->
		{
			if (!me.isDead() && m.isDead() && m.isSeeded())
			{
				me.setTarget(m);
				final boolean ok = use(me, harvester);
				if (dbg(me))
				{
					dbg(me, "HARVEST " + m.getName() + ": " + (ok ? "Harvester used" : "the game refused"));
				}
			}
		}, 900);
	}

	private static boolean use(Player me, Item it)
	{
		if ((it == null) || (it.getEtcItem() == null) || !AiAct.canUseItems(me))
		{
			return false;
		}
		final IItemHandler h = ItemHandler.getInstance().getHandler(it.getEtcItem());
		return (h != null) && h.onItemUse(me, it, false);
	}

	// ---------------------------------------------------------------- the Manor Manager (a town job of AiSigns)

	/** The crops, the seeds and a Harvester at the Manor Manager of this town's castle, as a job; {@code null} if nothing to do. */
	static AiSigns.Job pick(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		if ((now < NEXT_JOB.getOrDefault(me.getName(), 0L)) || !me.isInsideZone(ZoneId.PEACE))
		{
			return null;
		}
		final Npc manager = AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> MANAGERS.values().stream().anyMatch(s -> s.contains(n.getId())));
		if (manager == null)
		{
			return null;
		}
		final int castle = castleOf(manager.getId());
		final boolean crops = !cropsToSell(me, castle).isEmpty();
		final List<Seed> seeds = seedsToBuy(me, castle);
		if (!crops && seeds.isEmpty())
		{
			return null;
		}
		NEXT_JOB.put(me.getName(), now + JOB_GAP_MS);
		final AiSigns.Job j = new AiSigns.Job("манор: урожай и семена");
		final int managerId = manager.getId();
		j.stops.add(new AiSigns.Stop("Manor Manager", n -> n.getId() == managerId, (p, npc) -> managerVisit(bot, p, npc, castle)));
		return j;
	}

	private static int castleOf(int managerId)
	{
		for (Map.Entry<Integer, Set<Integer>> e : MANAGERS.entrySet())
		{
			if (e.getValue().contains(managerId))
			{
				return e.getKey();
			}
		}
		return 0;
	}

	/** The crops in the bag this castle buys now (its current procure with amount left). */
	private static List<CropProcure> cropsToSell(Player me, int castle)
	{
		final List<CropProcure> out = new ArrayList<>();
		final CastleManorManager manor = CastleManorManager.getInstance();
		if (!manor.isManorApproved() && !manor.isModifiablePeriod())
		{
			return out;
		}
		for (CropProcure cp : manor.getCropProcure(castle, false))
		{
			if ((cp.getAmount() > 0) && (me.getInventory().getInventoryItemCount(cp.getId(), -1) > 0))
			{
				out.add(cp);
			}
		}
		return out;
	}

	/** Seeds of this castle for the monsters the bot fought lately, on sale now, the bot has fewer than {@value #SEEDS_KEEP} of. */
	private static List<Seed> seedsToBuy(Player me, int castle)
	{
		final List<Seed> out = new ArrayList<>();
		final Set<Integer> fought = FOUGHT.getOrDefault(me.getName(), Set.of());
		if (fought.isEmpty())
		{
			return out;
		}
		final Set<Integer> levels = new HashSet<>();
		for (int npcId : fought)
		{
			final AiKb.Npc n = AiKb.getNpc(npcId);
			if (n != null)
			{
				levels.add(n.level());
			}
		}
		final CastleManorManager manor = CastleManorManager.getInstance();
		for (Seed s : manor.getSeedsForCastle(castle))
		{
			if (ItemData.getInstance().getTemplate(s.getSeedId()) == null)
			{
				if (NO_TEMPLATE_SEEDS.add(s.getSeedId()))
				{
					LOGGER.warning("AiManor: seed " + s.getSeedId() + " of castle #" + castle + " has no item template, skipped.");
					if (dbg(me))
					{
						dbg(me, "seed " + s.getSeedId() + " of castle #" + castle + " has no item template, skipped");
					}
				}
				continue;
			}
			final SeedProduction sp = manor.getSeedProduct(castle, s.getSeedId(), false);
			if ((sp == null) || (sp.getAmount() <= 0) || s.isAlternative() || (me.getInventory().getInventoryItemCount(s.getSeedId(), -1) >= SEEDS_KEEP))
			{
				continue;
			}
			if (levels.stream().anyMatch(l -> Math.abs(l - s.getLevel()) <= 5))
			{
				out.add(s);
			}
		}
		return out;
	}

	/**
	 * At the Manor Manager: the crops sold to the castle's procure for its reward (the same as RequestProcureCropList: the crops taken, the
	 * reward items given, the procure's amount down), the rest of the crops to the Market, the reward materials to a crafter of the clan
	 * next to the bot; then a Harvester (the manager's shop) and the seeds (RequestBuySeed: the adena to the castle's treasury).
	 */
	private static String managerVisit(AiBot bot, Player me, Npc npc, int castleId)
	{
		final List<String> done = new ArrayList<>();
		final CastleManorManager manor = CastleManorManager.getInstance();
		final Castle castle = CastleManager.getInstance().getCastleById(castleId);
		final Map<Integer, Integer> rewards = new HashMap<>();
		for (CropProcure cp : cropsToSell(me, castleId))
		{
			final Seed seed = manor.getSeedByCrop(cp.getId(), castleId);
			final ItemTemplate reward = seed == null ? null : ItemData.getInstance().getTemplate(seed.getReward(cp.getReward()));
			final int have = me.getInventory().getInventoryItemCount(cp.getId(), -1);
			final int n = Math.min(have, cp.getAmount());
			if ((reward == null) || (n <= 0) || (reward.getReferencePrice() <= 0))
			{
				continue;
			}
			final int count = (int) Math.max(1, ((long) cp.getPrice() * n) / reward.getReferencePrice());
			if (!AiBag.roomFor(me, reward.getId(), count, have == n ? 1 : 0, "manor reward for " + AiMultisell.name(cp.getId())))
			{
				continue; // Core 01.12c: no bag slot for the reward - the crop stays, sold at the next visit.
			}
			if (!cp.decreaseAmount(n) || !me.destroyItemByItemId(ItemProcessType.SELL, cp.getId(), n, npc, false))
			{
				continue;
			}
			me.addItem(ItemProcessType.REWARD, reward.getId(), count, npc, false);
			rewards.merge(reward.getId(), count, Integer::sum);
			done.add("сдал урожай " + AiMultisell.name(cp.getId()) + " x" + n + " замку за " + reward.getName() + " x" + count);
		}
		if (!rewards.isEmpty())
		{
			manor.updateCurrentProcure(castleId, manor.getCropProcure(castleId, false));
			final Player crafter = clanCrafter(me);
			if (crafter != null)
			{
				for (Map.Entry<Integer, Integer> e : rewards.entrySet())
				{
					if (AiSocial.giveItem(me, crafter, e.getKey(), e.getValue()) > 0)
					{
						done.add("отдал " + crafter.getName() + " (крафтер клана) " + AiMultisell.name(e.getKey()) + " x" + e.getValue());
					}
				}
			}
		}
		// The crops the castle does not buy: the Market at x1.3 of the reference price.
		listLeftCrops(bot, me, done);
		// A Harvester, then the seeds.
		final List<Seed> seeds = seedsToBuy(me, castleId);
		if (!seeds.isEmpty() && (me.getInventory().getItemByItemId(HARVESTER) == null))
		{
			final ItemTemplate h = ItemData.getInstance().getTemplate(HARVESTER);
			if ((h != null) && AiSocial.buyFromNpc(me, HARVESTER, 1, Math.max(1, h.getReferencePrice()), npc))
			{
				done.add("купил Harvester");
			}
		}
		for (Seed s : seeds)
		{
			final SeedProduction sp = manor.getSeedProduct(castleId, s.getSeedId(), false);
			if ((sp == null) || (castle == null))
			{
				continue;
			}
			final int n = Math.min(SEEDS_BUY, sp.getAmount());
			final long price = (long) sp.getPrice() * n;
			if ((n <= 0) || (price > (me.getAdena() / 4)) || !AiBag.roomFor(me, s.getSeedId(), n, 0, "manor seeds")) // Core 01.12c
			{
				continue;
			}
			if (!sp.decreaseAmount(n) || !me.reduceAdena(ItemProcessType.BUY, (int) price, npc, false))
			{
				continue;
			}
			castle.addToTreasuryNoTax(price);
			me.addItem(ItemProcessType.BUY, s.getSeedId(), n, npc, false);
			manor.updateCurrentProduction(castleId, manor.getSeedProduction(castleId, false));
			done.add("купил семена " + AiMultisell.name(s.getSeedId()) + " x" + n + " (" + price + " адены в казну замка)");
		}
		return done.isEmpty() ? null : String.join("; ", done);
	}

	/** A bot of the clan who crafts (a dwarf with Create Item) within 2000 of the bot. */
	private static Player clanCrafter(Player me)
	{
		if (me.getClan() == null)
		{
			return null;
		}
		final Player[] found = new Player[1];
		World.forEachVisibleObjectInRange(me, Player.class, 2000, p ->
		{
			if ((found[0] == null) && (p.getClanId() == me.getClanId()) && (p != me) && (p.getKnownSkill(172) != null) && AiBotManager.getInstance().isBot(p))
			{
				found[0] = p; // 172 Create Item: the craftsmen.
			}
		});
		return found[0];
	}

	/** The crops left in the bag (no castle buys them now) - one lot on the Market at x1.3 of the reference price, a piece. */
	private static void listLeftCrops(AiBot bot, Player me, List<String> done)
	{
		final Set<Integer> cropIds = CastleManorManager.getInstance().getCropIds();
		final List<AiBazaar.Line> lines = new ArrayList<>();
		final Set<Integer> listed = new HashSet<>();
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(me.getObjectId()))
		{
			for (AiBazaar.Line l : lot.lines)
			{
				listed.add(l.itemId);
			}
		}
		for (Item it : me.getInventory().getItems())
		{
			if (!cropIds.contains(it.getId()) || listed.contains(it.getId()) || (lines.size() >= AiBazaar.MAX_LINES))
			{
				continue;
			}
			final AiBazaar.Line l = new AiBazaar.Line(it.getId(), it.getCount(), 0, 0, 0);
			l.unitAdena = Math.max(1, Math.round(it.getTemplate().getReferencePrice() * 1.3));
			lines.add(l);
		}
		if (!lines.isEmpty() && AiBazaar.post(me, AiBazaar.Kind.SELL, true, lines, 0, List.of(), null).ok())
		{
			done.add("выставил урожай на Рынок (" + lines.size() + " вид(ов))");
		}
	}

	/** For the debug: what the bot knows of the manor here. */
	static String describe(Player me)
	{
		final int castle = MapRegionData.getInstance().getAreaCastle(me);
		final StringBuilder sb = new StringBuilder("castle area #" + castle + ", Harvester " + (me.getInventory().getItemByItemId(HARVESTER) != null ? "yes" : "no"));
		if (castle > 0)
		{
			int seeds = 0;
			for (Seed s : CastleManorManager.getInstance().getSeedsForCastle(castle))
			{
				seeds += me.getInventory().getInventoryItemCount(s.getSeedId(), -1);
			}
			sb.append(", seeds of the land ").append(seeds).append(", mode ").append(CastleManorManager.getInstance().getCurrentModeName());
		}
		return sb.toString();
	}
}
