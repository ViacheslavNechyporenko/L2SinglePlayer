/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md, owner quizzes 19.12 and 20.12): the clan warehouse as the common stock -
 * pieces, recipes and materials by the book of needs (T8, T9) and the ready gear down the line by the dressing queue (T1, T11).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.ItemContainer;

/**
 * A bot at a warehouse keeper for its clan's common stock (AiClanLife.doWh, the trip step CLAN_WH). Logic, no core calls: getters of
 * Player / Item; the clan warehouse - only the primitives of AiClanCore (putItem / takeItem), the own one - AiSocial.withdraw. The rules
 * are AiClanNeeds (pure). A bot of a laboratory (AiCraftLab.isLab, AiQuestLab.is) gives and gets nothing here.
 * <ul>
 * <li><b>Parts</b>: the bot gives what the clan's book asks for - of what lies over its own plan, and for the goals of now of those
 * before it in the queue of what its own goal of now does not take; then takes what the queue allots to it.</li>
 * <li><b>Gear</b>: a borrowed piece it no longer wears goes back; an outgrown D - C piece a clanmate would wear goes in (B and above -
 * to a clanmate with a discount, AiBazaarBot.clanFirst, as before); a piece of the warehouse is taken by the first of the queue it is
 * an upgrade for - the others leave it to him ({@value #PASS_HOURS} hours; then the next one).</li>
 * </ul>
 */
final class AiClanStock
{
	/** Kinds of parts a bot gives / takes a visit (each move is a warehouse operation with its fee). */
	static final int GIVE_KINDS = 30;
	static final int TAKE_KINDS = 30;
	/** Ready pieces a bot gives / takes a visit. */
	static final int GEAR_GIVE = 6;
	static final int GEAR_TAKE = 4;
	/** A piece waits for the first of the queue this long; then the next one of the queue may take it. */
	static final int PASS_HOURS = 6;
	static final long PASS_MS = PASS_HOURS * 3_600_000L;
	/** The owner of a piece bought on the clan's money (AiClanFund): worn and returned, never a member's own. No character name has '#'. */
	static final String CLAN_OWNER = "#clan";

	/** What a member took from the common stock since its wish was counted (the wish by identity: a new one has it in its stocks). */
	private record Got(AiBrain.Wish wish, Map<Integer, Integer> items)
	{
	}

	/** A piece of a clan's warehouse and the member it waits for. */
	private record Wait(int clan, String name, long since, Set<String> passed)
	{
	}

	private static final Map<String, Got> GOT = new ConcurrentHashMap<>();
	private static final Map<Integer, Wait> WAITS = new ConcurrentHashMap<>();
	// The meter of the line CLAN STOCK (debug.log, with ECONOMY): since the start of the server.
	private static final AtomicLong PARTS_IN = new AtomicLong();
	private static final AtomicLong PARTS_OUT = new AtomicLong();
	private static final AtomicLong GEAR_IN = new AtomicLong();
	private static final AtomicLong GEAR_OUT = new AtomicLong();
	private static final AtomicLong GEAR_BACK = new AtomicLong();

	private AiClanStock()
	{
	}

	/** The members of one visit: the queue, what their goals and plans lack, their profiles and worn scores (counted when asked). */
	static final class Roll
	{
		final List<AiClanNeeds.Seat> queue;
		final Map<String, Map<Integer, Integer>> goals = new HashMap<>();
		final Map<String, Map<Integer, Integer>> plans = new HashMap<>();
		final Map<String, Player> players = new LinkedHashMap<>();
		/** The live players of the clan in the game (the queue is one for everybody - owner quiz 19.12). */
		final Set<String> live = new HashSet<>();
		private final Map<String, AiBrain.Profile> _profiles = new HashMap<>();
		private final Map<String, long[]> _worn = new HashMap<>();

		Roll(List<AiClanNeeds.Seat> seats)
		{
			queue = AiClanNeeds.queue(seats);
		}

		AiBrain.Profile profile(String name)
		{
			return _profiles.computeIfAbsent(name, k -> AiSocial.profile(players.get(k)));
		}

		long[] worn(String name)
		{
			return _worn.computeIfAbsent(name, k -> AiSocial.lastingScores(players.get(k), profile(k), null));
		}
	}

	static boolean lab(String name)
	{
		return AiCraftLab.isLab(name) || AiQuestLab.is(name);
	}

	/** The clan's members now: its bots (the academy pupils too - the clan's help is theirs) and its live players in the game. */
	static Roll roll(Clan clan)
	{
		final List<AiClanNeeds.Seat> seats = new ArrayList<>();
		final Map<String, Player> players = new LinkedHashMap<>();
		final Map<String, Map<Integer, Integer>> goals = new HashMap<>();
		final Map<String, Map<Integer, Integer>> plans = new HashMap<>();
		final Set<String> live = new HashSet<>();
		for (AiBot b : AiClan.everyBot(clan))
		{
			final Player p = b.getPlayer();
			if ((p == null) || lab(b.getName()))
			{
				continue;
			}
			final String name = p.getName();
			seats.add(new AiClanNeeds.Seat(name, AiClanNeeds.rankOf(p), p.getLevel()));
			players.put(name, p);
			final AiBrain.Wish wish = b.getGoals().getWish();
			final Got got = GOT.get(name);
			final Map<Integer, Integer> taken = (got != null) && (got.wish() == wish) ? got.items() : Map.of();
			final Map<Integer, Integer> goal = AiClanNeeds.items(wish.missing());
			goals.put(name, AiClanNeeds.less(goal, taken));
			plans.put(name, AiClanNeeds.less(AiClanNeeds.items(AiCraft.bill(name).planLacks()), AiClanNeeds.over(goal, taken)));
		}
		for (Player p : AiClanCore.online(clan))
		{
			if (!players.containsKey(p.getName()) && !AiBotManager.getInstance().isBot(p))
			{
				seats.add(new AiClanNeeds.Seat(p.getName(), AiClanNeeds.rankOf(p), p.getLevel()));
				players.put(p.getName(), p);
				live.add(p.getName());
			}
		}
		final Roll roll = new Roll(seats);
		roll.players.putAll(players);
		roll.goals.putAll(goals);
		roll.plans.putAll(plans);
		roll.live.addAll(live);
		return roll;
	}

	/**
	 * The clan warehouse visit of a bot: the parts, the gear, the piece for a live player, the order of the treasury.
	 * @param town the merchants in reach of this town and what the bot buys itself on this trip; {@code null} - no orders
	 */
	static void visit(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, AiClanFund.Town town, List<String> done)
	{
		if (lab(bot.getName()))
		{
			return;
		}
		final Roll roll = roll(clan);
		parts(bot, me, s, clan, keeper, roll, done);
		AiClanWork.payCraft(bot, me, s, clan, done); // ADR-1008: the gems and crystals of a craft that waits only for them.
		gear(bot, me, s, clan, keeper, roll, done);
		AiClanBring.pick(bot, me, s, clan, keeper, roll, done);
		AiClanFund.plan(bot, me, s, clan, roll, town, done);
	}

	/** The pieces of the bag that are the clan's business, not the bot's gear: borrowed ones and the one it carries to a live player. */
	static Set<Integer> heldForClan(Player player)
	{
		final int carried = AiClanBring.carriedBy(player.getName());
		final Set<Integer> lent = lentTo(player);
		if (carried == 0)
		{
			return lent;
		}
		final Set<Integer> out = new HashSet<>(lent);
		out.add(carried);
		return out;
	}

	// ---------------------------------------------------------------- parts, recipes, materials (T8, T9)

	/** An item of the common stock: what the bots trade among themselves (materials, parts, recipes, crystals), not a consumable. */
	static boolean pooled(int itemId)
	{
		return AiMarket.tradable(itemId) && !AiBrain.isBagSupply(itemId);
	}

	/** The stackable things of the clan warehouse, item -> count (adena is the treasury, not the stock). */
	static Map<Integer, Integer> stock(Clan clan)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		for (Item it : AiClanCore.clanItems(clan))
		{
			if (it.isStackable() && (it.getId() != AiClanNeeds.ADENA))
			{
				out.merge(it.getId(), it.getCount(), Integer::sum);
			}
		}
		return out;
	}

	/** What the bot holds outside its own goal of now: the bag (not worn) and its own warehouse, item -> count ({@link AiClanNeeds#free}). */
	static Map<Integer, Integer> help(AiBot bot, Player me, AiBrain.Wish wish)
	{
		final Map<Integer, Integer> held = new HashMap<>();
		for (Item it : me.getInventory().getItems())
		{
			if (!it.isEquipped() && pooled(it.getId()))
			{
				held.merge(it.getId(), it.getCount(), Integer::sum);
			}
		}
		for (Item it : me.getWarehouse().getItems())
		{
			if (pooled(it.getId()))
			{
				held.merge(it.getId(), it.getCount(), Integer::sum);
			}
		}
		final AiData.Recipe r = wish.recipe() > 0 ? AiData.getRecipe(wish.recipe()) : null;
		return AiClanNeeds.free(held, AiCraft.bill(bot.getName()).goalUsed(), wish.missing(), wish.stock().keySet(), AiMarket.luxuryKept(me), r == null ? 0 : r.recipeItem());
	}

	private static void parts(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, Roll roll, List<String> done)
	{
		final String name = me.getName();
		final Map<Integer, Integer> stock = stock(clan);
		final AiBrain.Wish wish = bot.getGoals().getWish();
		// 1. Gives: an academy pupil owes the clan nothing (ADR-0058) - he only gets.
		if (AiClanCore.may(me, AiClanCore.ClanPart.SHARE))
		{
			final Map<Integer, Integer> give = AiClanNeeds.toGive(AiMarket.surplusOf(bot), help(bot, me, wish), AiClanNeeds.book(roll.goals, roll.plans, name), AiClanNeeds.above(roll.queue, roll.goals, name), stock);
			final Map<Integer, Integer> gave = new LinkedHashMap<>();
			for (Map.Entry<Integer, Integer> e : give.entrySet())
			{
				if (gave.size() >= GIVE_KINDS)
				{
					break;
				}
				final int put = put(me, e.getKey(), e.getValue(), keeper);
				if (put > 0)
				{
					gave.put(e.getKey(), put);
					stock.merge(e.getKey(), put, Integer::sum);
					PARTS_IN.addAndGet(put);
				}
			}
			if (!gave.isEmpty())
			{
				AiClanWork.delivered(bot, s, gave); // ADR-1008: a task of the clan brought.
				AiClan.merit(s, name, Math.min(5, 1 + (gave.size() / 4)), "сдал в общий склад клана " + AiMarket.describe(gave));
				done.add("сдал" + bot.getPersona().g("", "а") + " в общий склад клана: " + AiMarket.describe(gave));
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "CLAN", "STOCK gave " + gave + " (the book asked, the stock before " + sizeOf(stock, gave) + ")");
				}
			}
		}
		// 2. Takes what the queue allots to it: the goals of now first, then the plans.
		final Map<Integer, Integer> mine = AiClanNeeds.allot(roll.queue, roll.goals, roll.plans, stock).getOrDefault(name, Map.of());
		final Map<Integer, Integer> took = new LinkedHashMap<>();
		final ItemContainer wh = AiClanCore.warehouse(clan);
		for (Map.Entry<Integer, Integer> e : mine.entrySet())
		{
			if (took.size() >= TAKE_KINDS)
			{
				break;
			}
			final Item it = wh == null ? null : wh.getItemByItemId(e.getKey());
			if ((it == null) || !AiBag.roomToTake(me, e.getKey(), e.getValue(), false))
			{
				continue;
			}
			final int before = (int) me.getInventory().getInventoryItemCount(e.getKey(), -1);
			if (AiClanCore.takeItem(me, it.getObjectId(), e.getValue(), keeper) != null)
			{
				final int got = Math.max(0, (int) me.getInventory().getInventoryItemCount(e.getKey(), -1) - before);
				if (got > 0)
				{
					took.put(e.getKey(), got);
					PARTS_OUT.addAndGet(got);
				}
			}
		}
		if (!took.isEmpty())
		{
			GOT.compute(name, (k, old) ->
			{
				final Map<Integer, Integer> all = new HashMap<>((old != null) && (old.wish() == wish) ? old.items() : Map.of());
				took.forEach((id, n) -> all.merge(id, n, Integer::sum));
				return new Got(wish, Map.copyOf(all));
			});
			s.dirty = true;
			done.add("взял" + bot.getPersona().g("", "а") + " из общего склада клана на свою вещь: " + AiMarket.describe(took));
			s.log(name + " взял" + bot.getPersona().g("", "а") + " из общего склада: " + AiMarket.describe(took));
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "CLAN", "STOCK took " + took + " by the queue (seat " + (seatOf(roll, name) + 1) + " of " + roll.queue.size() + ") for " + wish.targets());
			}
		}
	}

	private static Map<Integer, Integer> sizeOf(Map<Integer, Integer> stock, Map<Integer, Integer> gave)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		gave.forEach((id, n) -> out.put(id, stock.getOrDefault(id, 0) - n));
		return out;
	}

	static int seatOf(Roll roll, String name)
	{
		for (int i = 0; i < roll.queue.size(); i++)
		{
			if (roll.queue.get(i).name().equalsIgnoreCase(name))
			{
				return i;
			}
		}
		return -1;
	}

	/** Up to {@code count} of a stack into the clan warehouse: out of the bag, the rest through the bot's own warehouse. @return put in */
	private static int put(Player me, int itemId, int count, Npc keeper)
	{
		int put = 0;
		final Item inBag = me.getInventory().getItemByItemId(itemId);
		if ((inBag != null) && !inBag.isEquipped())
		{
			put += AiClanCore.putItem(me, inBag, Math.min(count, inBag.getCount()), keeper);
		}
		if (put < count)
		{
			final int out = AiSocial.withdraw(me, itemId, count - put, keeper, true);
			final Item again = out > 0 ? me.getInventory().getItemByItemId(itemId) : null;
			if ((again != null) && !again.isEquipped())
			{
				put += AiClanCore.putItem(me, again, Math.min(out, again.getCount()), keeper);
			}
		}
		return put;
	}

	// ---------------------------------------------------------------- ready gear down the line (T11)

	/** A piece as a member sees it: its score when the member may wear it and its slot takes it, else 0. */
	static long view(Roll roll, String member, AiData.Gear g)
	{
		final Player p = roll.players.get(member);
		final AiBrain.Profile prof = p == null ? null : roll.profile(member);
		if (prof == null)
		{
			return 0;
		}
		final long sc = AiBrain.score(g, prof, p.getLevel());
		if ((sc <= 0) || !AiBrain.slotOpen(prof, g))
		{
			return 0;
		}
		final long[] worn = roll.worn(member);
		final int slot = AiBrain.worstSlot(g.slot(), worn);
		// ADR-0084: from 45 a slot with D or better takes no other piece below C - from the clan warehouse either.
		return (slot < 0) || AiCraft.dStopped(p.getLevel(), g.grade(), worn[slot]) ? 0 : sc;
	}

	/** The clanmates (not {@code skip}) the piece is an upgrade for. */
	static int wearers(Roll roll, String skip, AiData.Gear g)
	{
		int n = 0;
		for (AiClanNeeds.Seat seat : roll.queue)
		{
			if (seat.name().equalsIgnoreCase(skip))
			{
				continue;
			}
			final long sc = view(roll, seat.name(), g);
			if (sc > 0)
			{
				final long[] worn = roll.worn(seat.name());
				final int slot = AiBrain.worstSlot(g.slot(), worn);
				n += (slot >= 0) && AiClanNeeds.upgrade(sc, worn[slot]) ? 1 : 0;
			}
		}
		return n;
	}

	/** The pieces the clan lent to this character (worn and returned): object ids. A bot keeps them out of every sale (AiSocial.sortBag). */
	static Set<Integer> lentTo(Player player)
	{
		final AiClan.State s = player.getClan() == null ? null : AiClan.stateOf(player);
		if (s == null)
		{
			return Set.of();
		}
		final Set<Integer> out = new HashSet<>();
		synchronized (s)
		{
			for (Map.Entry<Integer, String[]> e : s.lent.entrySet())
			{
				if (e.getValue()[1].equalsIgnoreCase(player.getName()))
				{
					out.add(e.getKey());
				}
			}
		}
		return out;
	}

	private static String[] lentOf(AiClan.State s, int objectId)
	{
		synchronized (s)
		{
			return s.lent.get(objectId);
		}
	}

	private static void gear(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, Roll roll, List<String> done)
	{
		AiBrain.Profile profile = AiSocial.profile(me);
		final boolean[] shadow = new boolean[AiBrain.SLOTS.length];
		final long[] worn = AiSocial.lastingScores(me, profile, shadow);
		final AiPersona.Traits t = bot.getPersona().traits();
		final String name = bot.getName();
		// 1. A borrowed piece (a clanmate's or the clan's own) the bot no longer wears goes back.
		for (Item item : new ArrayList<>(me.getInventory().getItems()))
		{
			final String[] l = lentOf(s, item.getObjectId());
			if ((l != null) && l[1].equalsIgnoreCase(name) && !item.isEquipped() && (AiClanCore.putItem(me, item, 1, keeper) > 0))
			{
				synchronized (s)
				{
					l[1] = "";
				}
				s.dirty = true;
				GEAR_BACK.incrementAndGet();
				done.add("вернул" + bot.getPersona().g("", "а") + " в склад клана " + item.getName() + (l[0].isEmpty() ? "" : l[0].equals(CLAN_OWNER) ? " (вещь клана)" : " (вещь " + l[0] + ")"));
			}
		}
		// 2. T11 (owner 19.12: "when they grow up - hand it to the clanmates the lower grade suits"): an outgrown piece a clanmate would
		// wear goes into the clan warehouse - not a matter of generosity any more. A greedy bot stays its owner (lent), the others gift it.
		final Set<Integer> spares = AiEnchantSpare.spareObjects(me); // A3 (review 14.12): the enchant spare is not spare gear - it stays.
		final int pkSpare = AiSocial.pkSpare(me, profile); // ADR-0086: nor the weapon kept for the day the core takes the coupon one off.
		final int levelGrade = AiBrain.gradeForLevel(me.getLevel());
		final Map<Integer, Integer> inStock = new HashMap<>();
		for (Item it : AiClanCore.clanItems(clan))
		{
			if (!it.isStackable())
			{
				inStock.merge(it.getId(), 1, Integer::sum);
			}
		}
		int given = 0;
		for (Item item : new ArrayList<>(me.getInventory().getItems()))
		{
			final AiData.Gear g = item.isEquipped() || spares.contains(item.getObjectId()) ? null : AiData.getGear(item.getId());
			// Core 26.11b (user 26.11: crafted grades go to a clanmate with a discount, else the market - AiBazaarBot.clanFirst): the clan
			// warehouse gets D - C gear only.
			if ((g == null) || (item.getObjectId() == pkSpare) || (g.grade() < 1) || (g.grade() >= AiCraft.GRADE_B) || g.sealed() || (g.temp() > 0) || (given >= GEAR_GIVE) || (lentOf(s, item.getObjectId()) != null))
			{
				continue;
			}
			final long mine = AiBrain.score(g, profile, me.getLevel());
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if (((slot >= 0) && (mine > worn[slot])) || ((mine == 0) && (g.grade() == (levelGrade + 1)) && (AiBrain.score(g, profile, 99) > 0)))
			{
				continue; // An upgrade for itself, or the next grade it grows into (AiSocial.sortBag keeps it too) - it wears it.
			}
			if ((slot >= 0) && shadow[slot] && (mine > 0) && (mine >= worn[slot]))
			{
				continue; // Core 07.11d: under a Shadow piece the bot's own lasting one is its spare for the day the Shadow one is gone.
			}
			if (wearers(roll, name, g) <= inStock.getOrDefault(g.id(), 0))
			{
				continue; // Nobody in the clan would wear it (or the warehouse holds enough of them) - the Market, as before.
			}
			final boolean lend = t.greed() > 0.55;
			final int objectId = item.getObjectId();
			if (AiClanCore.putItem(me, item, 1, keeper) > 0)
			{
				synchronized (s)
				{
					s.lent.put(objectId, new String[]
					{
						lend ? name : "",
						""
					});
				}
				s.dirty = true;
				given++;
				inStock.merge(g.id(), 1, Integer::sum);
				GEAR_IN.incrementAndGet();
				AiClan.merit(s, name, lend ? 2 : 4, (lend ? "дал поносить " : "подарил клану ") + g.name());
				done.add((lend ? "положил" + bot.getPersona().g("", "а") + " в склад клана поносить " : "передал" + bot.getPersona().g("", "а") + " клану ") + g.name() + " - вырос" + bot.getPersona().g("", "ла") + " из неё");
			}
		}
		// 3. T11 + T1: a piece of the clan warehouse goes to the first of the queue it is an upgrade for.
		final Map<Integer, String> to = assign(s, clan, roll, System.currentTimeMillis());
		int taken = 0;
		for (Item item : AiClanCore.clanItems(clan))
		{
			if (taken >= GEAR_TAKE)
			{
				break;
			}
			final AiData.Gear g = name.equalsIgnoreCase(to.get(item.getObjectId())) ? AiData.getGear(item.getId()) : null;
			if (g == null)
			{
				continue;
			}
			final long score = AiBrain.score(g, profile, me.getLevel());
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if ((slot < 0) || !AiClanNeeds.upgrade(score, worn[slot]) || !AiBrain.slotOpen(profile, g))
			{
				continue; // The bag changed since the queue was counted (a piece taken a moment ago filled the slot).
			}
			final String[] l = lentOf(s, item.getObjectId());
			final Item got = AiClanCore.takeItem(me, item.getObjectId(), 1, keeper);
			if (got == null)
			{
				continue;
			}
			taken++;
			worn[slot] = score;
			WAITS.remove(item.getObjectId());
			GEAR_OUT.incrementAndGet();
			profile = AiSocial.profile(me); // Core 08.12 (review): the piece is in the bag now - slotOpen sees it.
			final String owner = l == null ? "" : l[0];
			if (l != null)
			{
				synchronized (s)
				{
					if (owner.isEmpty())
					{
						s.lent.remove(item.getObjectId());
					}
					else
					{
						l[1] = name;
					}
				}
			}
			s.dirty = true;
			final boolean clans = owner.equals(CLAN_OWNER);
			if (!owner.isEmpty() && !clans)
			{
				AiClan.merit(s, owner, 5, "его вещь пригодилась " + name);
				bot.getPersona().adjust(owner, 8, 6, "дал поносить " + g.name());
			}
			done.add("взял" + bot.getPersona().g("", "а") + " из склада клана " + g.name() + (owner.isEmpty() ? " (подарок клана)" : clans ? " (вещь клана: поносить и вернуть)" : " (поносить, вещь " + owner + ")"));
			s.log(name + " взял" + bot.getPersona().g("", "а") + " из склада клана " + g.name() + " по очереди одевания" + (owner.isEmpty() || clans ? "" : " (вещь " + owner + ")"));
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "CLAN", "STOCK gear " + g.name() + " taken by the queue (seat " + (seatOf(roll, name) + 1) + " of " + roll.queue.size() + ")");
			}
		}
	}

	/**
	 * The ready pieces of the clan warehouse by the queue ({@link AiClanNeeds#assign}): piece (object id) -> the member it waits for, a
	 * live player too. A member that did not come for its piece in {@value #PASS_HOURS} hours is passed: the next one of the queue.
	 */
	static Map<Integer, String> assign(AiClan.State s, Clan clan, Roll roll, long now)
	{
		final List<Item> pieces = new ArrayList<>();
		final Set<Integer> present = new HashSet<>();
		for (Item item : AiClanCore.clanItems(clan))
		{
			final AiData.Gear g = item.isStackable() ? null : AiData.getGear(item.getId());
			if ((g != null) && !g.sealed())
			{
				pieces.add(item);
				present.add(item.getObjectId());
			}
		}
		if (pieces.isEmpty())
		{
			return Map.of();
		}
		Map<Integer, String> to = Map.of();
		for (int round = 0; round < 4; round++)
		{
			final Map<String, List<AiClanNeeds.View>> views = new HashMap<>();
			final Map<String, long[]> worn = new HashMap<>();
			for (AiClanNeeds.Seat seat : roll.queue)
			{
				final List<AiClanNeeds.View> seen = new ArrayList<>();
				for (Item item : pieces)
				{
					final String[] l = lentOf(s, item.getObjectId());
					final Wait w = WAITS.get(item.getObjectId());
					if (((l != null) && l[0].equalsIgnoreCase(seat.name())) || ((w != null) && w.passed().contains(seat.name().toLowerCase())))
					{
						continue; // Its own lent piece waits for a clanmate; a member passed for this piece.
					}
					final AiData.Gear g = AiData.getGear(item.getId());
					final long sc = view(roll, seat.name(), g);
					if (sc > 0)
					{
						seen.add(new AiClanNeeds.View(item.getObjectId(), g.slot(), sc));
					}
				}
				if (!seen.isEmpty())
				{
					views.put(seat.name(), seen);
					worn.put(seat.name(), roll.worn(seat.name()));
				}
			}
			to = AiClanNeeds.assign(roll.queue, worn, views);
			boolean again = false;
			for (Map.Entry<Integer, String> e : to.entrySet())
			{
				final Wait w = WAITS.get(e.getKey());
				if ((w == null) || !w.name().equalsIgnoreCase(e.getValue()))
				{
					WAITS.put(e.getKey(), new Wait(clan.getId(), e.getValue(), now, w == null ? ConcurrentHashMap.newKeySet() : w.passed()));
				}
				else if (AiClanNeeds.passed(w.since(), now, PASS_MS))
				{
					w.passed().add(w.name().toLowerCase());
					WAITS.put(e.getKey(), new Wait(clan.getId(), "", now, w.passed()));
					again = true;
				}
			}
			if (!again)
			{
				break;
			}
		}
		WAITS.entrySet().removeIf(e -> (e.getValue().clan() == clan.getId()) && !present.contains(e.getKey()) && !AiClanBring.carried(e.getKey()));
		return to;
	}

	/** A piece is on its way to a live player (AiClanBring) or came back: the wait of the queue starts anew for the next one. */
	static void pass(Clan clan, int objectId, String name)
	{
		final Wait w = WAITS.get(objectId);
		final Set<String> passed = w == null ? ConcurrentHashMap.newKeySet() : w.passed();
		passed.add(name.toLowerCase());
		WAITS.put(objectId, new Wait(clan.getId(), "", System.currentTimeMillis(), passed));
	}

	/** The words of a member's place: "3 из 14". */
	static String seatWords(Roll roll, String name)
	{
		final int seat = seatOf(roll, name);
		return seat < 0 ? "-" : (seat + 1) + " из " + roll.queue.size();
	}

	static void countOut()
	{
		GEAR_OUT.incrementAndGet();
	}

	/** The line of the meter for debug.log (every 10 minutes, with ECONOMY): the moves of the common stocks since the start. */
	static String line()
	{
		return "CLAN STOCK parts in " + PARTS_IN.get() + " out " + PARTS_OUT.get() + "; gear in " + GEAR_IN.get() + " out " + GEAR_OUT.get() + " back " + GEAR_BACK.get() + "; " + AiClanFund.line() + "; " + AiClanBring.line();
	}
}
