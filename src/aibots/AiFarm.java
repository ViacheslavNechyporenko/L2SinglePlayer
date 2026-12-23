/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * 14.12 (owner quiz 14.12: "the D and C grade craft too, and they go to spoil or knock out the recipes and the pieces they need"): the farm
 * session - an hour on the monsters of one missing recipe / part / resource of the craft goal, then back to the plain hunt.
 * No core calls here: the KB (AiData, AiCraftChain), the bots' surplus (AiMarket.offered), the hunt's own zone check (AiRoutes.chooseZone).
 * The state lives only in the memory of the process (no file): after a restart the pauses start from zero.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The farm of the craft goal's leaves (ARCHITECTURE: the targeted farm):
 * <ol>
 * <li><b>The level rule of the core</b> ({@link #gapShare}): the drop and the spoil of a monster lower than the killer are cut like in the
 * core (NpcTemplate.calculateUngroupedDrops, MathUtil.scaleToRange; RatesConfig DropItemMinLevelDifference / DropItemMaxLevelDifference /
 * DropItemMinLevelGapChance, default 5 / 10 / 10): a monster "fits" while its share is at least {@value #FIT_SHARE_PCT} %.</li>
 * <li><b>The verdict</b> ({@link #verdict}) of one item for one bot, computed anew at every try: fitting monsters ({@link Verdict#MOBS}),
 * a resource quest of its level ({@link Verdict#QUEST}), a bot's surplus on the Market ({@link Verdict#MARKET}), every monster outgrown -
 * ask a bot of a fitting level ({@link Verdict#ASK}), the monsters still above the bot ({@link Verdict#WAIT}).</li>
 * <li><b>The session</b> ({@link #tick}): the zone and the monsters of the best fitting row are set directly in the hunt (AiHunt, like the
 * quest place) for {@value #FARM_SESSION_MS} ms at most; then the item rests {@value #FARM_PAUSE_MS} ms and the bot hunts plainly
 * {@value #FARM_BACK_MS} ms before any next session. Early ends: collected, away (a trip / another mode), a death or an escape, the place
 * closed for the hunt (empty, unreachable, AiCoach), a party, other business (a quest, a dungeon, karma).</li>
 * <li><b>The stock</b> ({@link #collect}, {@link #keepPlan}): the need of the goal + a second full kit when the recipe's chance is below
 * 100 % + {@value #SALE_SHARE_PCT} % for sale (at least 1), within the same hour.</li>
 * </ol>
 */
final class AiFarm
{
	/** Percent: a monster whose drop / spoil share (the core's level rule) is at least this fits the farm (the bot at most 7 levels above it by default). */
	static final int FIT_SHARE_PCT = 50;
	/** Percent of the farmed need collected over it for sale, at least one piece (owner quiz 14.12). */
	static final int SALE_SHARE_PCT = 25;
	/** Kits of the goal's leaves farmed when the recipe's chance is below 100 % (owner quiz 14.12: a second full kit); 1 at 100 %. */
	static final int SPARE_KITS = 2;
	/** Milliseconds: one item is farmed at most this long in a row (owner quiz 14.12: an hour). */
	static final long FARM_SESSION_MS = 60 * 60_000L;
	/** Milliseconds: after a session the item rests this long (owner quiz 14.12: 2 hours; like AiSupply.UNSOLD_PAUSE_MS). */
	static final long FARM_PAUSE_MS = 2 * 60 * 60_000L;
	/** Milliseconds: after a session the bot hunts plainly this long before any next session (owner quiz 14.12: an hour). */
	static final long FARM_BACK_MS = 60 * 60_000L;
	/** Milliseconds: a free bot without a session looks for one at most this often (the verdicts and the zone check cost). */
	static final long FARM_CHECK_MS = 5 * 60_000L;
	/** Milliseconds: the hunt did not ask for the session this long - the bot was away (a town trip, another mode, a party): the session ends. */
	static final long FARM_GAP_MS = 2 * 60_000L;
	/** Skill id of Spoil - the same id as AiReflex.SPOIL (AiReflex.java:47); a bot without it gets no spoil rows. */
	static final int SPOIL_SKILL = 254;

	/** The core's level rule (RatesConfig), set by AiBotManager at the start and at //aibot reload; until then the core's defaults 5 / 10 / 10. */
	private static volatile int _gapMin = 5;
	private static volatile int _gapMax = 10;
	private static volatile double _gapFloor = 10;

	private static final Map<String, State> STATES = new ConcurrentHashMap<>();

	/** The verdict of one item for one bot (computed anew at every try - no "never again" flag). */
	enum Verdict
	{
		/** Fitting monsters: the bot farms them itself. */
		MOBS,
		/** A resource quest of its level gives it (AiCraftChain.source). */
		QUEST,
		/** Another bot holds it to sell (AiMarket.offered). */
		MARKET,
		/** Every monster of the item is outgrown (or none the bot can use) and nothing else: ask a bot of a fitting level (next step). */
		ASK,
		/** The monsters are still above the bot (or their places closed for now): the item waits, like before. */
		WAIT
	}

	/** Why a session ended. */
	enum End
	{
		GOT,
		TIME,
		AWAY,
		DANGER,
		CLOSED,
		PARTY,
		BUSY
	}

	/**
	 * A verdict with its fitting monsters (best first) and the reason in words for the log.
	 * @param fit the fitting rows, best first (empty unless {@link Verdict#MOBS})
	 */
	record Judgement(Verdict verdict, List<AiData.FarmMob> fit, String why)
	{
	}

	/** The farm place for the hunt: the zone and the monsters to prefer there. */
	record Target(AiData.Zone zone, Set<Integer> mobs)
	{
	}

	/**
	 * What the hunt tells AiFarm every tick (AiHunt reads the world; the costly values only when asked).
	 * @param free not in a party, no quest place, no manual / dungeon / revenge place, no karma, not a serving companion, not a lab bot
	 * @param workLevel the hunt's working level (AiHunt.workLevel - the zone check of the hunt takes it)
	 * @param mobCap the highest monster level the hunt fights (AiHunt.findTarget's cap of a solo bot)
	 * @param adena the adena the hunt's zone choice counts the ways with (0 while the gatekeepers are off)
	 * @param excluded the zones the hunt avoids now (bad, banned)
	 * @param bag item -> count in the bag
	 * @param blocker first failed farm condition, empty when free
	 */
	record Facts(AiBot bot, int level, boolean free, boolean inParty, boolean sweeping, IntSupplier workLevel, IntSupplier mobCap, BooleanSupplier canSpoil, int x, int y, int z, long adena, Supplier<Set<Integer>> excluded, IntUnaryOperator bag, long now, String blocker)
	{
	}

	/** One running session. */
	static final class Session
	{
		final int item;
		final String name;
		final AiData.Zone zone;
		final Set<Integer> mobs;
		final long start;
		final int bagAtStart;
		final int collect;
		volatile boolean danger;

		Session(int item, String name, AiData.Zone zone, Set<Integer> mobs, long start, int bagAtStart, int collect)
		{
			this.item = item;
			this.name = name;
			this.zone = zone;
			this.mobs = mobs;
			this.start = start;
			this.bagAtStart = bagAtStart;
			this.collect = collect;
		}
	}

	/** The farm memory of one bot. */
	static final class State
	{
		volatile Session session;
		final Map<Integer, Long> paused = new HashMap<>();
		long backUntil;
		long nextCheck;
		long lastTick;
		final Map<Integer, Verdict> verdicts = new ConcurrentHashMap<>();
		/** F2: the facts of the last hunt tick - {@link #judge} rates another bot's request with them (the bot's own thread). */
		volatile Facts facts;
	}

	private AiFarm()
	{
	}

	// ---------------------------------------------------------------- the level rule of the core

	/** AiBotManager: the core's RatesConfig values DropItemMinLevelDifference, DropItemMaxLevelDifference, DropItemMinLevelGapChance. */
	static void setLevelGap(int min, int max, double floorPct)
	{
		_gapMin = min;
		_gapMax = max;
		_gapFloor = floorPct;
	}

	/**
	 * Pure (harness): the percent of the drop / spoil chance left by the level gap - the core's rule: {@code diff = mob - bot}, clamped to
	 * [-max, -min] and scaled to [floor, 100]; a monster older than the bot (or not more than {@code min} younger) - 100.
	 */
	static double gapShare(int mobLevel, int botLevel, int min, int max, double floorPct)
	{
		final int diff = mobLevel - botLevel;
		if (max <= min)
		{
			return diff >= -min ? 100 : floorPct; // Degenerate settings (the core would divide by zero): a step.
		}
		final double clamped = Math.max(-max, Math.min(-min, diff));
		return (((clamped + max) * (100 - floorPct)) / (max - min)) + floorPct;
	}

	/** The share with the server's settings. */
	static double gapShare(int mobLevel, int botLevel)
	{
		return gapShare(mobLevel, botLevel, _gapMin, _gapMax, _gapFloor);
	}

	/** Pure (harness): the monster's share is at least {@value #FIT_SHARE_PCT} % for the bot. */
	static boolean fits(int mobLevel, int botLevel)
	{
		return gapShare(mobLevel, botLevel) >= FIT_SHARE_PCT;
	}

	/** Pure (harness): the yield of a row for the bot - chance x share x monsters of the zone. */
	static double score(AiData.FarmMob m, int level)
	{
		return m.chance() * (gapShare(m.level(), level) / 100.0) * m.count();
	}

	// ---------------------------------------------------------------- the verdict

	/**
	 * Pure on its inputs (harness): the fitting rows of an item, best yield first - a spoil row only for a bot with Spoil, the share at
	 * least {@value #FIT_SHARE_PCT} %, the monster not above {@code mobCap}, its zone passing the hunt's check {@code zoneOk}.
	 */
	static List<AiData.FarmMob> ranked(List<AiData.FarmMob> rows, int level, boolean canSpoil, int mobCap, Predicate<AiData.Zone> zoneOk)
	{
		final List<AiData.FarmMob> out = new ArrayList<>();
		for (AiData.FarmMob m : rows)
		{
			if ((m.spoil() && !canSpoil) || !fits(m.level(), level) || (m.level() > mobCap))
			{
				continue;
			}
			final AiData.Zone zone = AiData.getZone(m.zoneId());
			if ((zone != null) && zoneOk.test(zone))
			{
				out.add(m);
			}
		}
		out.sort((a, b) -> Double.compare(score(b, level), score(a, level)));
		return out;
	}

	/** The verdict with the live sources: the quest rule of AiCraftChain.source, the bots' surplus of AiMarket.offered. */
	static Judgement verdict(int itemId, int level, boolean canSpoil, int mobCap, Predicate<AiData.Zone> zoneOk)
	{
		return verdict(itemId, level, canSpoil, mobCap, zoneOk, id -> questSource(id, level), id -> AiMarket.offered(id) > 0);
	}

	/**
	 * Pure on its inputs (harness): (1) fitting monsters - MOBS; (2) a resource quest - QUEST; (3) a bot's surplus - MARKET; (4) monsters
	 * of the item exist but the bot outgrew every one it may use (or may use none of them) - ASK; else WAIT.
	 */
	static Judgement verdict(int itemId, int level, boolean canSpoil, int mobCap, Predicate<AiData.Zone> zoneOk, IntPredicate quest, IntPredicate market)
	{
		final List<AiData.FarmMob> rows = AiData.getFarmMobs(itemId);
		final List<AiData.FarmMob> fit = ranked(rows, level, canSpoil, mobCap, zoneOk);
		if (!fit.isEmpty())
		{
			final AiData.FarmMob best = fit.get(0);
			return new Judgement(Verdict.MOBS, fit, "zone #" + best.zoneId() + " npc " + best.npcId() + " Lv " + best.level() + " " + (best.spoil() ? "spoil" : "drop") + " " + best.chance() + "% x" + best.count() + ", share " + Math.round(gapShare(best.level(), level)) + "%");
		}
		if (quest.test(itemId))
		{
			return new Judgement(Verdict.QUEST, List.of(), "a resource quest of Lv " + level);
		}
		if (market.test(itemId))
		{
			return new Judgement(Verdict.MARKET, List.of(), "a bot sells it");
		}
		int usable = 0;
		int outgrown = 0;
		int top = 0;
		for (AiData.FarmMob m : rows)
		{
			if (m.spoil() && !canSpoil)
			{
				continue;
			}
			usable++;
			top = Math.max(top, m.level());
			if (!fits(m.level(), level))
			{
				outgrown++;
			}
		}
		if (rows.isEmpty())
		{
			return new Judgement(Verdict.WAIT, List.of(), "no monster, quest or seller known");
		}
		if (usable == 0)
		{
			return new Judgement(Verdict.ASK, List.of(), "only spoiled and the bot has no Spoil");
		}
		if (outgrown == usable)
		{
			return new Judgement(Verdict.ASK, List.of(), "outgrown: the monsters up to Lv " + top + ", the bot Lv " + level);
		}
		return new Judgement(Verdict.WAIT, List.of(), "the monsters above Lv " + mobCap + " or their places closed for now");
	}

	/** A resource quest of the bot's level gives the item - the rule of AiCraftChain.source (a merchant's item is not farmed at all). */
	private static boolean questSource(int itemId, int level)
	{
		final String src = AiCraftChain.source(itemId, level);
		return (src != null) && src.startsWith("quest ");
	}

	/** A merchant (or the GM shop) sells the item: the trip buys it, it is not farmed. */
	private static boolean shopItem(int itemId, int level)
	{
		final String src = AiCraftChain.source(itemId, level);
		return "shop".equals(src) || "GM shop".equals(src);
	}

	/**
	 * The hunt's own zone check (AiRoutes.chooseZone with only the one zone allowed): avoided zones, a Seven Signs dungeon, the weakest
	 * monster above the working level + 4, no way within the hunt's limit - the same cuts as the plain hunt. Memoized for one look.
	 */
	static Predicate<AiData.Zone> huntCut(int workLevel, int x, int y, int z, long adena, Set<Integer> excluded)
	{
		final Set<Integer> others = new HashSet<>(excluded);
		for (AiData.Zone zone : AiData.getZones())
		{
			others.add(zone.id());
		}
		final Map<Integer, Boolean> memo = new HashMap<>();
		return zone ->
		{
			final Boolean known = memo.get(zone.id());
			if (known != null)
			{
				return known;
			}
			boolean ok = false;
			if (!excluded.contains(zone.id()))
			{
				others.remove(zone.id());
				final AiData.Zone chosen = AiRoutes.chooseZone(workLevel, x, y, z, Set.of(), others, adena);
				others.add(zone.id());
				ok = (chosen != null) && (chosen.id() == zone.id());
			}
			memo.put(zone.id(), ok);
			return ok;
		};
	}

	// ---------------------------------------------------------------- the stock

	/** Pure (harness): kits of the goal's leaves farmed for a recipe of this chance (percent). */
	static int kits(int ratePct)
	{
		return ratePct < 100 ? SPARE_KITS : 1;
	}

	/**
	 * Pure (harness): how many more pieces a session collects - what one kit still lacks, a full spare kit per extra kit, and
	 * {@value #SALE_SHARE_PCT} % of that for sale (at least 1). 0 - nothing lacks.
	 * @param lack what the goal still lacks of the item (AiBrain.Wish.missing)
	 * @param kitNeed what one kit of the goal takes of the item from scratch
	 * @param ratePct the chance of the goal's recipe
	 */
	static int collect(int lack, int kitNeed, int ratePct)
	{
		if (lack <= 0)
		{
			return 0;
		}
		final long need = lack + ((long) (kits(ratePct) - 1) * Math.max(0, kitNeed));
		final long sale = Math.max(1, ((need * SALE_SHARE_PCT) + 99) / 100);
		return (int) Math.min(Integer.MAX_VALUE, need + sale);
	}

	/** The leaves (and the Resource Crafter's intermediates) of {@code times} kits of a recipe from scratch, item -> count. */
	static Map<Integer, Integer> kitOf(AiData.Recipe r, int times)
	{
		final Map<Integer, Integer> out = new LinkedHashMap<>();
		if ((r == null) || (times <= 0))
		{
			return out;
		}
		final AiCraftChain.Bom bom = AiCraftChain.expand(AiCraftChain.needOf(r, times), new HashMap<>(), -1);
		bom.leaves().forEach((k, v) -> out.merge(k, v, Integer::sum));
		bom.make().forEach((k, v) -> out.merge(k, v, Integer::sum));
		return out;
	}

	/**
	 * The plan kept by count with the spare kit (for AiCraftChain.surplus - the second kit of a recipe below 100 % is not sold before its
	 * time): the wish's plan + (kits - 1) kits of the goal's recipe from scratch. A goal at 100 % or without a recipe - the plan itself.
	 */
	static Map<Integer, Integer> keepPlan(AiBrain.Wish wish)
	{
		return keepPlan(wish.plan(), wish.recipe());
	}

	/** The same for a plan and the goal's recipe id (0 - none): for the place that builds the wish (AiCraft.wish). */
	static Map<Integer, Integer> keepPlan(Map<Integer, Integer> plan, int recipeId)
	{
		final AiData.Recipe r = recipeId > 0 ? AiData.getRecipe(recipeId) : null;
		if ((r == null) || (kits(r.rate()) <= 1))
		{
			return plan;
		}
		final Map<Integer, Integer> out = new LinkedHashMap<>(plan);
		kitOf(r, kits(r.rate()) - 1).forEach((k, v) -> out.merge(k, v, Integer::sum));
		return out;
	}

	/** Pure (harness): the farm candidates of a wish - its missing leaves that are trade goods and neither crystals nor gems, in order. */
	static List<Integer> leaves(AiBrain.Wish wish)
	{
		final List<Integer> out = new ArrayList<>();
		for (Map.Entry<Integer, Integer> e : wish.missing().entrySet())
		{
			final AiData.Good good = AiData.getGood(e.getKey());
			if ((e.getValue() > 0) && (good != null) && !good.cls().equals("crystal") && !good.cls().equals("gem"))
			{
				out.add(e.getKey());
			}
		}
		return out;
	}

	/** The missing recipe item of the current D-grade gear goal. */
	static int goalRecipeD(AiBrain.Wish wish)
	{
		if (wish == null)
		{
			return 0;
		}
		final AiData.Recipe recipe = AiData.getRecipe(wish.recipe());
		final AiData.Gear gear = AiData.getGear(wish.item());
		return (recipe != null) && (gear != null) && (gear.grade() == AiData.grade("D")) && (wish.missing().getOrDefault(recipe.recipeItem(), 0) > 0) ? recipe.recipeItem() : 0;
	}

	// ---------------------------------------------------------------- the session (pure steps on the caller's clock)

	/** Pure (harness): why the running session ends now, or {@code null} - it goes on. */
	static End endOf(Session s, long now, long lastTick, int bag, boolean inParty, boolean free, boolean closed)
	{
		if (inParty)
		{
			return End.PARTY;
		}
		if (!free)
		{
			return End.BUSY;
		}
		if ((lastTick > 0) && ((now - lastTick) > FARM_GAP_MS))
		{
			return End.AWAY;
		}
		if (s.danger)
		{
			return End.DANGER;
		}
		if (closed)
		{
			return End.CLOSED;
		}
		if ((bag - s.bagAtStart) >= s.collect)
		{
			return End.GOT;
		}
		if ((now - s.start) >= FARM_SESSION_MS)
		{
			return End.TIME;
		}
		return null;
	}

	/** Pure (harness): a session ended - the item rests {@value #FARM_PAUSE_MS} ms, the bot hunts plainly {@value #FARM_BACK_MS} ms. */
	static void close(State st, long now)
	{
		final Session s = st.session;
		st.session = null;
		if (s != null)
		{
			st.paused.put(s.item, now + FARM_PAUSE_MS);
		}
		st.backUntil = now + FARM_BACK_MS;
	}

	/** Pure (harness): the bot may look for a session now - none running, free, not in a party, not sweeping, the plain hunt and the check due. */
	static boolean mayLook(State st, long now, boolean free, boolean inParty, boolean sweeping)
	{
		return (st.session == null) && free && !inParty && !sweeping && (now >= st.backUntil) && (now >= st.nextCheck);
	}

	/** Pure (harness): the item rests after its last session. */
	static boolean paused(State st, int item, long now)
	{
		final Long until = st.paused.get(item);
		return (until != null) && (now < until);
	}

	// ---------------------------------------------------------------- the hunt's calls

	private static State state(String bot)
	{
		return STATES.computeIfAbsent(bot.toLowerCase(), k -> new State());
	}

	/** The verdicts of the bot's last look, item -> verdict (for the request to another bot, the next step). */
	static Map<Integer, Verdict> verdicts(String bot)
	{
		final State st = STATES.get(bot.toLowerCase());
		return st == null ? Map.of() : Map.copyOf(st.verdicts);
	}

	/** F2 (AiFarmAsk): the bot's farm session runs now. */
	static boolean inSession(String bot)
	{
		final State st = STATES.get(bot.toLowerCase());
		return (st != null) && (st.session != null);
	}

	/**
	 * F2 (AiFarmAsk): the verdict of any item for this bot with the facts of its last hunt tick (call from the bot's own thread - the
	 * suppliers read its hunt); {@code null} - no hunt tick yet, or a merchant sells the item.
	 */
	static Verdict judge(String bot, int itemId)
	{
		final State st = STATES.get(bot.toLowerCase());
		final Facts f = st == null ? null : st.facts;
		if ((f == null) || shopItem(itemId, f.level()))
		{
			return null;
		}
		return verdict(itemId, f.level(), f.canSpoil().getAsBoolean(), f.mobCap().getAsInt(), huntCut(f.workLevel().getAsInt(), f.x(), f.y(), f.z(), f.adena(), f.excluded().get())).verdict();
	}

	/** AiHunt.onDeath: a death or an escape - the place turned dangerous, the running session ends at the next tick. */
	static void onDeath(String bot)
	{
		final State st = STATES.get(bot.toLowerCase());
		final Session s = st == null ? null : st.session;
		if (s != null)
		{
			s.danger = true;
		}
	}

	/**
	 * AiHunt.chooseZone, every hunt tick: keeps, ends or starts the session.
	 * @return the farm place, or {@code null} - the plain hunt
	 */
	static Target tick(Facts f)
	{
		final String name = f.bot().getName();
		final State st = state(name);
		synchronized (st)
		{
			final long lastTick = st.lastTick;
			st.lastTick = f.now();
			st.facts = f;
			final Session s = st.session;
			if (s != null)
			{
				final int bag = f.bag().applyAsInt(s.item);
				final End end = endOf(s, f.now(), lastTick, bag, f.inParty(), f.free(), f.excluded().get().contains(s.zone.id()));
				if (end == null)
				{
					return new Target(s.zone, s.mobs);
				}
				close(st, f.now());
				log(name, "FARM end " + s.name + " (#" + s.item + ") zone #" + s.zone.id() + " " + s.zone.name() + ": " + end + ", got " + Math.max(0, bag - s.bagAtStart) + " of " + s.collect + " in " + ((f.now() - s.start) / 60_000) + " min - the item rests " + (FARM_PAUSE_MS / 60_000) + " min, the plain hunt " + (FARM_BACK_MS / 60_000) + " min" + interruptionDetail(end, f, lastTick));
				return null;
			}
			if (!mayLook(st, f.now(), f.free(), f.inParty(), f.sweeping()))
			{
				return null;
			}
			st.nextCheck = f.now() + FARM_CHECK_MS;
			return look(f, st, name);
		}
	}

	private static String interruptionDetail(End end, Facts f, long lastTick)
	{
		if (end == End.BUSY)
		{
			return ", blocker=" + f.blocker();
		}
		if ((end == End.AWAY) && AiDebugLog.on(f.bot().getName()))
		{
			final String trip = f.bot().getGoals().debugTrip();
			return ", tickGapMs=" + (f.now() - lastTick) + (trip.isEmpty() ? ", townTripAtCheck=none" : ", townTripAtCheck=active" + trip);
		}
		return "";
	}

	/**
	 * One look: the verdict of every candidate leaf (a change goes to the log), the first MOBS one not resting starts a session. F2: the
	 * item of another bot's request this bot took (AiFarmAsk.ordersOf, item -> what the lot still asks) comes first, collected by that count.
	 */
	private static Target look(Facts f, State st, String name)
	{
		final AiBrain.Wish wish = f.bot().getGoals().getWish();
		final List<Integer> leaves = wish == null ? List.of() : leaves(wish);
		final Map<Integer, Integer> orders = AiFarmAsk.ordersOf(name);
		final List<Integer> items = new ArrayList<>(orders.keySet());
		for (int leaf : leaves)
		{
			if (!items.contains(leaf))
			{
				items.add(leaf);
			}
		}
		if (items.isEmpty())
		{
			return null;
		}
		final int level = f.level();
		final int goalRecipe = goalRecipeD(wish);
		final boolean canSpoil = f.canSpoil().getAsBoolean();
		final int mobCap = f.mobCap().getAsInt();
		final Predicate<AiData.Zone> zoneOk = huntCut(f.workLevel().getAsInt(), f.x(), f.y(), f.z(), f.adena(), f.excluded().get());
		for (int item : items)
		{
			if (paused(st, item, f.now()) || shopItem(item, level))
			{
				continue;
			}
			final Judgement j = verdict(item, level, canSpoil, mobCap, zoneOk);
			final AiData.Good good = AiData.getGood(item);
			final String itemName = good == null ? String.valueOf(item) : good.name();
			final boolean order = orders.containsKey(item);
			if (order)
			{
				if (j.verdict() != Verdict.MOBS)
				{
					log(name, "FARM order " + itemName + " (#" + item + "): " + j.verdict() + " - " + j.why() + " (Lv " + level + ", Spoil " + canSpoil + ")");
				}
			}
			else if (st.verdicts.put(item, j.verdict()) != j.verdict())
			{
				log(name, "FARM verdict " + itemName + " (#" + item + "): " + j.verdict() + " - " + j.why() + " (Lv " + level + ", Spoil " + canSpoil + ")");
			}
			if (j.verdict() != Verdict.MOBS)
			{
				continue;
			}
			if (!order && (item == goalRecipe) && f.bot().getBazaar().getDRecipeBeforeFarm(wish, item))
			{
				return null; // Recompute the wish before picking the next farm item.
			}
			final AiData.FarmMob best = j.fit().get(0);
			final AiData.Zone zone = AiData.getZone(best.zoneId());
			final Set<Integer> mobs = new LinkedHashSet<>();
			for (AiData.FarmMob m : j.fit())
			{
				if (m.zoneId() == best.zoneId())
				{
					mobs.add(m.npcId());
				}
			}
			final Set<Integer> fixed = Set.copyOf(mobs);
			if (order)
			{
				final int asked = orders.get(item);
				st.session = new Session(item, itemName, zone, fixed, f.now(), f.bag().applyAsInt(item), asked);
				log(name, "FARM start " + itemName + " (#" + item + ") in zone #" + zone.id() + " " + zone.name() + ", mobs " + mobs + ", collect " + asked + " for another bot's request (AiFarmAsk), at most " + (FARM_SESSION_MS / 60_000) + " min");
				return new Target(zone, fixed);
			}
			final AiData.Recipe r = wish.recipe() > 0 ? AiData.getRecipe(wish.recipe()) : null;
			final int rate = r == null ? 100 : r.rate();
			final int lack = wish.missing().getOrDefault(item, 0);
			final int kitNeed = kitOf(r, 1).getOrDefault(item, lack);
			final int collect = collect(lack, kitNeed, rate);
			st.session = new Session(item, itemName, zone, fixed, f.now(), f.bag().applyAsInt(item), collect);
			log(name, "FARM start " + itemName + " (#" + item + ") in zone #" + zone.id() + " " + zone.name() + ", mobs " + mobs + ", collect " + collect + " (lacks " + lack + ", kits " + kits(rate) + " at " + rate + "%, " + SALE_SHARE_PCT + "% for sale), at most " + (FARM_SESSION_MS / 60_000) + " min");
			return new Target(zone, fixed);
		}
		return null;
	}

	private static void log(String bot, String message)
	{
		if (AiDebugLog.on(bot))
		{
			AiDebugLog.log(bot, "FARM", message);
		}
	}
}
