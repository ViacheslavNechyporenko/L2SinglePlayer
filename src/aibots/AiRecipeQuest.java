/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1010 (owner 31.12: "let them take the quests for the recipes they need ... armor, weapons and jewelry too"): the quests that pay in
 * recipes. Logic file: no core calls - Player getters; a scroll is opened by AiAct.useItem, the group is called by AiFarmPack.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.script.QuestState;

/**
 * The rules of a recipe quest (ARCHITECTURE 18zzzzn):
 * <ol>
 * <li><b>Worth</b> ({@link #wanted}, {@link #factor}): a quest whose reward the bot's goal or its clan lacks goes before the others and may be
 * done again; the rest is done once.</li>
 * <li><b>By visits</b> ({@link #SESSION_MS}, {@link #REST_MS}): a thousand torches are not hunted in one go - after a visit the quest rests, what
 * is collected stays in the bag, and the farm of the goal has its turn. No step timer: only time decides, so a trip, a call of the clan or a
 * death does not count as "stuck" (run 30.12: Influx of Machines given up 21 times out of 21).</li>
 * <li><b>Chapters</b> ({@link #ready}, {@link #tick}): the parchments are opened on the spot, a full set of chapters goes to the NPC.</li>
 * <li><b>Together</b> ({@link #together}): a pack of AiFarmPack at the quest's monsters; the script gives every item to a random member who has
 * the quest, so only those who have it are of use - the others who want a recipe of it are told to take it first ({@link #invite}).</li>
 * </ol>
 */
final class AiRecipeQuest
{
	/** Milliseconds of one visit to the quest. */
	static final long SESSION_MS = 90 * 60_000L;
	/** Milliseconds the quest rests after a visit: the turn of the farm and of other work. */
	static final long REST_MS = 60 * 60_000L;
	/** Milliseconds it rests after a visit that brought nothing at all. */
	static final long NOTHING_MS = 3 * 60 * 60_000L;
	/** The worth of a quest with a reward the goal or the clan lacks, times. */
	static final double WANTED = 2.0;
	/** Milliseconds a bot remembers that it was told to take a quest. */
	static final long INVITE_MS = 10 * 60_000L;
	/** Milliseconds between two scrolls opened; the slots the core asks for (condition invSize of the skills 2172, 2173). */
	static final long OPEN_MS = 3_000L;
	static final int OPEN_SLOTS = 11;
	/** Levels above the quest's own till which the scrolls and chapters stay in the bag. */
	static final int KEEP_ABOVE = 5;

	private static final Map<String, Long> NEXT = new ConcurrentHashMap<>();

	private AiRecipeQuest()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** The first set of chapters that is full, -1 - none. */
	static int ready(List<AiData.BookSet> sets, IntUnaryOperator have)
	{
		for (int i = 0; i < sets.size(); i++)
		{
			if (!sets.get(i).items().isEmpty() && sets.get(i).items().stream().allMatch(id -> have.applyAsInt(id) > 0))
			{
				return i;
			}
		}
		return -1;
	}

	/** Something to hand in: a full set, or the whole count of every item of the quest's own hunt (a quest without them - the plan says). */
	static boolean ready(AiData.RecipeQuest q, IntUnaryOperator have)
	{
		return q.sets().isEmpty() ? !q.items().isEmpty() && q.items().stream().allMatch(i -> have.applyAsInt(i[0]) >= i[1]) : ready(q.sets(), have) >= 0;
	}

	/** An item that opens the next cond of the journal lies in the bag: the plan's step goes first. */
	static boolean keyHeld(AiData.RecipeQuest q, IntUnaryOperator have)
	{
		return q.keys().stream().anyMatch(id -> have.applyAsInt(id) > 0);
	}

	/** The visit is over: only the time the bot was at the quest counts, not its trips, calls of the clan and packs. */
	static boolean over(long visitMs)
	{
		return visitMs >= SESSION_MS;
	}

	/** Milliseconds the quest rests: a visit that brought nothing - longer. */
	static long rest(boolean gained)
	{
		return gained ? REST_MS : NOTHING_MS;
	}

	/** One of the rewards is a recipe or a piece somebody lacks. */
	static boolean pays(AiData.CraftQuest q, IntPredicate lacks)
	{
		return q.options().stream().anyMatch(o -> (o.item() > 0) && lacks.test(o.item()));
	}

	/** The chapters a bot lacks of the sets that pay with a recipe it wants. */
	static Map<Integer, Integer> chaptersLacking(List<AiData.BookSet> sets, IntUnaryOperator have, IntPredicate lacks)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (AiData.BookSet s : sets)
		{
			if (s.recipes().stream().anyMatch(lacks::test))
			{
				s.items().stream().filter(id -> have.applyAsInt(id) <= 0).forEach(id -> out.put(id, 1));
			}
		}
		return out;
	}

	/** The chapters a bot may part with: the second copies, and every copy of a set whose recipes it does not want. */
	static Map<Integer, Integer> chaptersSpare(List<AiData.BookSet> sets, IntUnaryOperator have, IntPredicate lacks)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (AiData.BookSet s : sets)
		{
			final int keep = s.recipes().stream().anyMatch(lacks::test) ? 1 : 0;
			for (int id : s.items())
			{
				final int n = have.applyAsInt(id) - keep;
				if (n > 0)
				{
					out.put(id, n);
				}
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- the worth

	/** The bot's goal, its stock of the next grade or its clan lacks the item. */
	static boolean lacks(AiBot bot, Player p, int item)
	{
		final AiBrain.Wish wish = bot.getGoals().getWish();
		return (wish.missing().getOrDefault(item, 0) > 0) || (wish.stock().getOrDefault(item, 0) > 0) || AiClanWork.needs(p, item);
	}

	static boolean wanted(AiBot bot, Player p, int quest)
	{
		final AiData.CraftQuest q = AiData.getCraftQuest(quest);
		return (q != null) && pays(q, id -> lacks(bot, p, id));
	}

	/** AiQuest.choose: how much the quest's score is multiplied. */
	static double factor(boolean wanted)
	{
		return wanted ? WANTED : 1.0;
	}

	/** The minutes of the quest's own hunt, or the plan's. */
	static double minutes(AiQuestPlan.Plan plan)
	{
		final AiData.RecipeQuest q = AiData.getRecipeQuest(plan.id());
		return (q != null) && (q.minutes() > 0) ? q.minutes() : plan.minutes();
	}

	/** The highest monster of the quest's own hunt, 0 - the plan has the hunt. */
	static int mobMax(int quest)
	{
		final AiData.RecipeQuest q = AiData.getRecipeQuest(quest);
		return q == null ? 0 : q.mobMax();
	}

	// ---------------------------------------------------------------- the hunt

	/** The hunt of a quest whose journal has none: the plan's step of the cond with the monsters and spots of the KB. */
	static AiQuestPlan.Step step(AiData.RecipeQuest q, int cond, String title)
	{
		final List<AiQuestPlan.Need> needs = new ArrayList<>();
		for (int[] i : q.items())
		{
			final AiKb.Item item = AiKb.getItem(i[0]);
			needs.add(new AiQuestPlan.Need(i[0], i[1], item == null ? String.valueOf(i[0]) : item.name()));
		}
		return new AiQuestPlan.Step(cond, "hunt", 0, null, needs, q.mobs(), q.spots(), title, q.mobMax(), List.of(), new AiQuestPlan.More(0, Set.of(), List.of(), q.of()));
	}

	/** AiSocial.sortBag: a scroll or a chapter of a quest the bot is still of a level for stays in the bag. */
	static boolean keeps(Player p, int item)
	{
		for (AiData.RecipeQuest q : AiData.getRecipeQuests())
		{
			if (of(q, item))
			{
				final AiQuestPlan.Plan plan = AiQuestPlan.get(q.id());
				return (plan == null) || (plan.max() <= 0) || (p.getLevel() <= (plan.max() + KEEP_ABOVE));
			}
		}
		return false;
	}

	private static boolean of(AiData.RecipeQuest q, int item)
	{
		return (q.takes() == item) || q.keys().contains(item) || q.items().stream().anyMatch(i -> i[0] == item) || q.sets().stream().anyMatch(s -> s.items().contains(item));
	}

	/** Everything collected for the quest that lies in the bag: a visit that adds nothing to it was in vain. */
	static long count(AiData.RecipeQuest q, Player p)
	{
		final Set<Integer> ids = new java.util.HashSet<>();
		q.items().forEach(i -> ids.add(i[0]));
		q.sets().forEach(s -> ids.addAll(s.items()));
		final AiData.CraftQuest cq = AiData.getCraftQuest(q.id());
		if (ids.isEmpty() && (cq != null) && (cq.collect() > 0))
		{
			ids.add(cq.collect());
		}
		return ids.stream().mapToLong(id -> p.getInventory().getInventoryItemCount(id, -1)).sum();
	}

	private static boolean started(Player p, int quest)
	{
		final AiQuestPlan.Plan plan = AiQuestPlan.get(quest);
		final QuestState qs = plan == null ? null : p.getQuestState(plan.script());
		return (qs != null) && qs.isStarted();
	}

	/** AiBot.tick: opens a scroll of a quest under way, one in {@value #OPEN_MS} ms, out of a fight. */
	static void tick(AiBot bot, Player p, long now)
	{
		if ((NEXT.getOrDefault(bot.getName(), 0L) > now) || p.isDead() || p.isInCombat() || p.isCastingNow() || p.isProcessingTransaction())
		{
			return;
		}
		NEXT.put(bot.getName(), now + OPEN_MS);
		for (AiData.RecipeQuest q : AiData.getRecipeQuests())
		{
			if (q.sets().isEmpty())
			{
				continue;
			}
			final Item scroll = p.getInventory().getItemByItemId(q.items().get(0)[0]);
			if ((scroll == null) || !started(p, q.id()) || (AiBag.freeSlots(p) < OPEN_SLOTS))
			{
				continue;
			}
			final Map<Integer, Integer> before = chapters(q, p);
			AiAct.useItem(bot, scroll.getName());
			chapters(q, p).forEach((id, n) ->
			{
				if ((n > before.getOrDefault(id, 0)) && AiDebugLog.on(bot.getName()))
				{
					AiDebugLog.log(bot.getName(), "QUEST", "QUEST #" + q.id() + ": opened " + scroll.getName() + " - " + AiBrain.itemName(id) + " (" + n + ")");
				}
			});
			return;
		}
	}

	private static Map<Integer, Integer> chapters(AiData.RecipeQuest q, Player p)
	{
		final Map<Integer, Integer> out = new HashMap<>();
		q.sets().forEach(s -> s.items().forEach(id -> out.put(id, p.getInventory().getInventoryItemCount(id, -1))));
		return out;
	}

	// ---------------------------------------------------------------- the exchange (AiSwap)

	/** The chapters this bot lacks (it has the quest). */
	static Map<Integer, Integer> chaptersLacking(AiBot bot, Player p)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (AiData.RecipeQuest q : AiData.getRecipeQuests())
		{
			if (!q.sets().isEmpty() && started(p, q.id()))
			{
				out.putAll(chaptersLacking(q.sets(), id -> p.getInventory().getInventoryItemCount(id, -1), id -> lacks(bot, p, id)));
			}
		}
		return out;
	}

	/** The chapters this bot may part with. */
	static Map<Integer, Integer> chaptersSpare(AiBot bot, Player p)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		for (AiData.RecipeQuest q : AiData.getRecipeQuests())
		{
			out.putAll(chaptersSpare(q.sets(), id -> p.getInventory().getInventoryItemCount(id, -1), id -> lacks(bot, p, id)));
		}
		return out;
	}

	/** What a chapter is worth: a share of the recipe it buys; 0 - not a chapter. */
	static long chapterValue(int item)
	{
		for (AiData.RecipeQuest q : AiData.getRecipeQuests())
		{
			for (AiData.BookSet s : q.sets())
			{
				if (s.items().contains(item))
				{
					return (long) (s.recipes().stream().mapToLong(AiBazaarBot::value).average().orElse(0) / s.items().size());
				}
			}
		}
		return 0;
	}

	// ---------------------------------------------------------------- together

	/** The bot has the quest under way and still collects for it: the script counts it in. */
	static boolean takesPart(Player p, int quest)
	{
		final AiData.RecipeQuest q = AiData.getRecipeQuest(quest);
		return (q != null) && started(p, quest) && !handsIn(q, p);
	}

	/** The quest is under way and its whole count lies in the bag: it is handed in before anything else, the rest of the quest waits for nothing. */
	static boolean paysNow(Player p, int quest)
	{
		final AiData.RecipeQuest q = AiData.getRecipeQuest(quest);
		return (q != null) && started(p, quest) && handsIn(q, p);
	}

	private static boolean handsIn(AiData.RecipeQuest q, Player p)
	{
		final IntUnaryOperator have = id -> p.getInventory().getInventoryItemCount(id, -1);
		final AiData.CraftQuest cq = AiData.getCraftQuest(q.id());
		return q.items().isEmpty() ? (cq != null) && !"exchange".equals(cq.mode()) && (cq.need() > 0) && (have.applyAsInt(cq.collect()) >= cq.need()) : ready(q, have);
	}

	/**
	 * AiQuest: the bot is about to hunt for the quest - calls a group once a visit. The sociable do it more often; after two deaths - always, and a
	 * hard one (a front and a healer).
	 */
	static void together(AiBot bot, Player p, AiQuestPlan.Plan plan, boolean deadly, long now)
	{
		final AiData.RecipeQuest q = AiData.getRecipeQuest(plan.id());
		final AiFarmPack.Aim aim = (q == null) || !q.shared() || (q.zone() <= 0) || p.isInParty() ? null : aim(q, plan, deadly);
		if ((aim != null) && (deadly || (Rnd.nextDouble() < (0.5 + (0.5 * AiBuffs.socialOf(bot))))))
		{
			AiFarmPack.call(bot, aim, deadly ? "дважды погиб там один" : "вместе быстрее, трофеи достаются всем по очереди", now);
		}
	}

	/** The place of the pack: the hunting zone with the most of the quest's monsters. */
	static AiFarmPack.Aim aim(AiData.RecipeQuest q, AiQuestPlan.Plan plan, boolean hard)
	{
		final Set<Integer> all = new java.util.HashSet<>(q.mobs());
		int top = q.mobMax();
		if (all.isEmpty())
		{
			for (AiQuestPlan.Step s : plan.steps())
			{
				all.addAll(s.mobs());
				top = Math.max(top, s.mobMax());
			}
		}
		final AiData.Zone zone = AiData.getZone(q.zone());
		if ((zone == null) || all.isEmpty())
		{
			return null;
		}
		return new AiFarmPack.Aim(0, "трофеи для квеста «" + plan.name() + "»", zone, Set.copyOf(all), top > 0 ? Math.min(top, zone.lvlMax()) : zone.lvlMax(), hard, false, q.id());
	}

	/**
	 * AiFarmPack.recruit: a bot without the quest that wants a recipe of it is told to take it; it comes when it has it.
	 * @return told now
	 */
	static boolean invite(AiBot caller, AiBot b, Player o, int quest, double chance)
	{
		final AiQuestPlan.Plan plan = AiQuestPlan.get(quest);
		if ((plan == null) || started(o, quest) || (o.getLevel() < plan.min()) || ((plan.max() > 0) && (o.getLevel() > plan.max())) || !wanted(b, o, quest) || (Rnd.nextDouble() > chance) || !b.getQuest().suggest(quest))
		{
			return false;
		}
		b.event("group", caller.getName() + " зовёт на квест «" + plan.name() + "» - мне оттуда тоже нужен рецепт, иду его брать");
		if (AiDebugLog.on(b.getName()))
		{
			AiDebugLog.log(b.getName(), "QUEST", "RECIPE QUEST #" + quest + " " + plan.name() + ": invited by " + caller.getName() + ", takes it first");
		}
		return true;
	}

	static void forget(AiBot bot)
	{
		NEXT.remove(bot.getName());
	}
}
