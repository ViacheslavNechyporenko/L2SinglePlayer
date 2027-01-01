package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F1 harness (owner quiz 14.12: the targeted farm of recipes, parts and resources - AiFarm).
 * <ol>
 * <li>The level rule of the core on numbers: AiFarm.gapShare 100 / 82 / 64 / 46 / 28 / 10, a monster older than the bot - 100, other settings,
 * "fits" on the borders (7 and 8 levels).</li>
 * <li>The verdicts on the real kb\*.json (copies in data\aibots\kb of the run folder): 1941 Brigandine Temper and 2186 Recipe: Brigandine Tunic
 * at Lv 25 / 40 / 47 / 48 / 55 (WAIT - MOBS - ASK as the bot grows), a bot without Spoil gets no spoil rows, the ranking, the order of the
 * sources (MOBS, QUEST, MARKET, ASK / WAIT), the cap of the hunt's monsters.</li>
 * <li>The stock: +25 % (at least 1), a second kit below 100 %, one kit at 100 %; the kit of the real recipe 79; the plan kept with the spare kit.</li>
 * <li>The session on its own clock: 60 min, the pause of 2 h, the hour of the plain hunt, the early ends, no session in a party.</li>
 * <li>By the text of the sources: the hooks in AiHunt, AiFarm imports no core; spoiled copies are caught.</li>
 * </ol>
 */
public class FarmTest
{
	static int ok;
	static int bad;

	static void check(boolean cond, String what)
	{
		if (cond)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	// ---------------------------------------------------------------- 1. the level rule

	static void gap()
	{
		System.out.println("G the level rule of the core (AiFarm.gapShare)");
		AiFarm.setLevelGap(5, 10, 10);
		final int[] above = { 0, 5, 6, 7, 8, 9, 10, 11, 20 };
		final double[] want = { 100, 100, 82, 64, 46, 28, 10, 10, 10 };
		for (int i = 0; i < above.length; i++)
		{
			final double got = AiFarm.gapShare(40, 40 + above[i]);
			check(Math.abs(got - want[i]) < 1e-9, "the bot " + above[i] + " level(s) above the monster: " + want[i] + "% (got " + got + ")");
		}
		check(AiFarm.gapShare(45, 40) == 100, "a monster 5 levels older than the bot: 100%");
		check(AiFarm.gapShare(80, 20) == 100, "a monster 60 levels older than the bot: 100%");
		check(Math.abs(AiFarm.gapShare(40, 46, 5, 10, 10) - 82) < 1e-9, "the explicit settings 5 / 10 / 10 give the same 82%");
		check(Math.abs(AiFarm.gapShare(40, 44, 3, 8, 20) - 84) < 1e-9, "other settings 3 / 8 / 20: 4 above - (4 x 80 / 5) + 20 = 84%");
		check(AiFarm.gapShare(40, 49, 5, 5, 10) == 10, "degenerate settings (min = max): a step, no division by zero");
		check(AiFarm.gapShare(40, 45, 5, 5, 10) == 100, "degenerate settings: within min - 100%");
		AiFarm.setLevelGap(3, 8, 20);
		check(Math.abs(AiFarm.gapShare(40, 44) - 84) < 1e-9, "setLevelGap changes the server's rule (3 / 8 / 20)");
		AiFarm.setLevelGap(5, 10, 10);
		check(AiFarm.fits(40, 47), "fits: the bot 7 levels above (64%)");
		check(!AiFarm.fits(40, 48), "does not fit: the bot 8 levels above (46%)");
		check(AiFarm.fits(40, 30), "fits: a monster 10 levels older (no lower limit of the level, the hunt's cap decides)");
		check(AiFarm.FIT_SHARE_PCT == 50, "the fit share is 50%");
	}

	// ---------------------------------------------------------------- 2. the verdicts on the real KB

	/** The test's model of the hunt's zone check: the weakest monster at most level + 4, no Seven Signs dungeon. */
	static Predicate<AiData.Zone> model(int level)
	{
		return z -> (z.lvlMin() <= (level + 4)) && (AiData.dungeonOf(z.id()) == null);
	}

	static AiFarm.Judgement v(int item, int level, boolean spoil)
	{
		return AiFarm.verdict(item, level, spoil, level + 2, model(level), id -> false, id -> false);
	}

	static void kb()
	{
		System.out.println("K the verdicts on the real KB");
		check(AiData.getFarmMobs(1941).size() == 12, "1941 Brigandine Temper has 12 farm rows (" + AiData.getFarmMobs(1941).size() + ")");
		check(AiData.getFarmMobs(2186).size() == 12, "2186 Recipe: Brigandine Tunic has 12 farm rows (" + AiData.getFarmMobs(2186).size() + ")");
		check(AiData.getZone(433) != null, "zone 433 is in the KB");
		AiFarm.Judgement j = v(1941, 25, true);
		check(j.verdict() == AiFarm.Verdict.WAIT, "1941 at Lv 25: WAIT - the Lv 40 monsters are above the bot (" + j.verdict() + ": " + j.why() + ")");
		j = v(1941, 40, true);
		check(j.verdict() == AiFarm.Verdict.MOBS, "1941 at Lv 40: MOBS (" + j.verdict() + ": " + j.why() + ")");
		check(!j.fit().isEmpty() && (j.fit().get(0).zoneId() == 433) && (j.fit().get(0).npcId() == 20563), "1941 at Lv 40: the best row zone 433, npc 20563 (3.5978% x 9)");
		j = v(1941, 47, true);
		check(j.verdict() == AiFarm.Verdict.MOBS, "1941 at Lv 47: MOBS - 7 above, 64% (" + j.verdict() + ")");
		j = v(1941, 48, true);
		check(j.verdict() == AiFarm.Verdict.ASK, "1941 at Lv 48: ASK - 8 above, outgrown (" + j.verdict() + ": " + j.why() + ")");
		j = v(1941, 55, true);
		check(j.verdict() == AiFarm.Verdict.ASK, "1941 at Lv 55: ASK (" + j.verdict() + ")");
		j = v(2186, 25, true);
		check(j.verdict() == AiFarm.Verdict.WAIT, "2186 at Lv 25: WAIT (" + j.verdict() + ": " + j.why() + ")");
		j = v(2186, 40, true);
		check(j.verdict() == AiFarm.Verdict.MOBS, "2186 at Lv 40: MOBS (" + j.verdict() + ": " + j.why() + ")");
		check(!j.fit().isEmpty() && (j.fit().get(0).zoneId() == 381) && j.fit().get(0).spoil(), "2186 at Lv 40 with Spoil: the best row zone 381 spoil (2.3411% x 10)");
		boolean lowShare = false;
		for (AiData.FarmMob m : j.fit())
		{
			lowShare |= (m.level() == 33);
		}
		check(lowShare, "2186 at Lv 40: the Lv 33 monsters (7 below, 64%) are in the fitting list");
		j = v(2186, 55, true);
		check(j.verdict() == AiFarm.Verdict.ASK, "2186 at Lv 55: ASK (" + j.verdict() + ")");
		// Without Spoil.
		j = v(1941, 40, false);
		check(j.verdict() == AiFarm.Verdict.ASK, "1941 at Lv 40 without Spoil: ASK - spoil only (" + j.verdict() + ": " + j.why() + ")");
		j = v(2186, 40, false);
		boolean anySpoil = false;
		for (AiData.FarmMob m : j.fit())
		{
			anySpoil |= m.spoil();
		}
		check((j.verdict() == AiFarm.Verdict.MOBS) && !anySpoil && !j.fit().isEmpty(), "2186 at Lv 40 without Spoil: MOBS with drop rows only (" + j.fit().size() + " rows)");
		check(!j.fit().isEmpty() && (j.fit().get(0).zoneId() == 364), "2186 at Lv 40 without Spoil: the best drop row zone 364 (0.2849% x 18)");
		final List<AiData.FarmMob> all = AiFarm.ranked(AiData.getFarmMobs(2186), 40, true, 42, model(40));
		boolean sorted = true;
		for (int i = 1; i < all.size(); i++)
		{
			sorted &= AiFarm.score(all.get(i - 1), 40) >= AiFarm.score(all.get(i), 40);
		}
		check(sorted && (all.size() > 2), "the ranking: chance x share x count, best first (" + all.size() + " rows)");
		check(Math.abs(AiFarm.score(new AiData.FarmMob(1, 1, 33, false, 2.0, 10), 40) - (2.0 * 0.64 * 10)) < 1e-9, "the score: 2% x 64% x 10 = 12.8");
		// The order of the sources.
		check(AiFarm.verdict(1941, 55, true, 57, model(55), id -> true, id -> false).verdict() == AiFarm.Verdict.QUEST, "outgrown with a quest source: QUEST");
		check(AiFarm.verdict(1941, 55, true, 57, model(55), id -> false, id -> true).verdict() == AiFarm.Verdict.MARKET, "outgrown with a bot's surplus: MARKET");
		check(AiFarm.verdict(1941, 55, true, 57, model(55), id -> true, id -> true).verdict() == AiFarm.Verdict.QUEST, "a quest before the Market");
		check(AiFarm.verdict(1941, 40, true, 42, model(40), id -> true, id -> true).verdict() == AiFarm.Verdict.MOBS, "fitting monsters before a quest and the Market");
		check(AiFarm.verdict(1941, 40, true, 42, z -> false, id -> false, id -> false).verdict() == AiFarm.Verdict.WAIT, "the places closed for the hunt: WAIT, not ASK");
		check(AiFarm.verdict(1941, 25, true, 27, model(25), id -> false, id -> true).verdict() == AiFarm.Verdict.MARKET, "monsters above the bot and a bot's surplus: MARKET");
		check(AiFarm.verdict(1941, 38, true, 40, model(38), id -> false, id -> false).verdict() == AiFarm.Verdict.MOBS, "Lv 38, the hunt's cap 40: the Lv 40 monsters fit");
		check(AiFarm.verdict(1941, 38, true, 39, model(38), id -> false, id -> false).verdict() == AiFarm.Verdict.WAIT, "Lv 38, the hunt's cap 39: WAIT");
		check(AiFarm.verdict(-5, 40, true, 42, model(40), id -> false, id -> false).verdict() == AiFarm.Verdict.WAIT, "an item without farm rows and other sources: WAIT");
	}

	// ---------------------------------------------------------------- 3. the stock

	static void stock()
	{
		System.out.println("S the stock");
		check(AiFarm.kits(100) == 1, "a recipe at 100%: one kit");
		check(AiFarm.kits(99) == 2, "a recipe at 99%: two kits");
		check(AiFarm.collect(7, 7, 100) == 9, "lacks 7 at 100%: 7 + 25% (2) = 9 (" + AiFarm.collect(7, 7, 100) + ")");
		check(AiFarm.collect(7, 7, 60) == 18, "lacks 7 at 60%: 7 + a kit of 7 + 25% (4) = 18 (" + AiFarm.collect(7, 7, 60) + ")");
		check(AiFarm.collect(1, 1, 100) == 2, "lacks 1 at 100%: at least one for sale = 2");
		check(AiFarm.collect(3, 7, 60) == 13, "lacks 3 of a kit of 7 at 60%: 3 + 7 + 3 = 13 (" + AiFarm.collect(3, 7, 60) + ")");
		check(AiFarm.collect(4, 4, 100) == 5, "lacks 4 at 100%: 4 + 1 = 5");
		check(AiFarm.collect(0, 7, 60) == 0, "lacks nothing: no session (0)");
		final AiData.Recipe tunic = AiData.getRecipe(79);
		check((tunic != null) && (tunic.rate() == 100), "recipe 79 Brigandine Tunic in the KB at 100%");
		final Map<Integer, Integer> kit = AiFarm.kitOf(tunic, 1);
		check(kit.getOrDefault(1941, 0) == 7, "the kit of recipe 79: 7 Brigandine Temper (" + kit.get(1941) + ")");
		check(kit.getOrDefault(2186, 0) == 1, "the kit of recipe 79: 1 Recipe: Brigandine Tunic (the recipe item is a leaf)");
		final Map<Integer, Integer> plan = new LinkedHashMap<>(Map.of(1941, 3));
		final AiBrain.Wish full = new AiBrain.Wish(Map.of(1941, 4), List.of("Brigandine Tunic"), 79, 352, Set.of(1941), Map.of(), Map.of(), plan);
		final AiBrain.Wish missingD = new AiBrain.Wish(Map.of(2279, 1, 1941, 4), List.of("War Pick"), 172, 294, Set.of(2279), Map.of());
		final AiBrain.Wish missingC = new AiBrain.Wish(Map.of(2207, 1), List.of("Karmian Tunic"), 100, 439, Set.of(2207), Map.of());
		final AiBrain.Wish missingArrow = new AiBrain.Wish(Map.of(2250, 1), List.of("Bone Arrow"), 143, 1341, Set.of(2250), Map.of());
		check(AiFarm.goalRecipeD(missingD) == 2279, "a missing D weapon recipe is the first market purchase before its own farm");
		check(AiFarm.goalRecipeD(full) == 0, "missing D gear parts do not trigger this recipe purchase");
		check(AiFarm.goalRecipeD(missingC) == 0, "the early purchase leaves a C gear recipe to the regular market tick");
		check(AiFarm.goalRecipeD(missingArrow) == 0, "the early purchase only applies to gear, not a D-grade recipe for ammunition");
		check(AiFarm.keepPlan(full) == plan, "a goal at 100%: the plan kept as it is");
		AiData.Recipe low = null;
		for (AiData.Gear g : AiData.getAllGear())
		{
			for (int rid : g.recipes())
			{
				final AiData.Recipe r = AiData.getRecipe(rid);
				if ((low == null) && (r != null) && (r.rate() < 100) && (r.ingredients().length > 1))
				{
					low = r;
				}
			}
		}
		check(low != null, "a recipe below 100% in the KB (" + (low == null ? "-" : low.id() + " " + low.name() + " " + low.rate() + "%") + ")");
		if (low != null)
		{
			final int first = low.ingredients()[0][0];
			final AiBrain.Wish w = new AiBrain.Wish(Map.of(), List.of(low.name()), low.id(), low.product(), Set.of(), Map.of(), Map.of(), Map.of(first, 5));
			final Map<Integer, Integer> kept = AiFarm.keepPlan(w);
			final Map<Integer, Integer> spare = AiFarm.kitOf(low, 1);
			check(kept.getOrDefault(first, 0) == (5 + spare.getOrDefault(first, 0)), "a goal below 100%: the plan + one spare kit (" + first + ": " + kept.get(first) + ")");
			boolean covers = true;
			for (Map.Entry<Integer, Integer> e : spare.entrySet())
			{
				covers &= kept.getOrDefault(e.getKey(), 0) >= e.getValue();
			}
			check(covers, "a goal below 100%: every leaf of the spare kit is kept by count (" + spare.size() + " items)");
			final Map<Integer, Integer> held = new HashMap<>(Map.of(first, 5 + spare.getOrDefault(first, 0) + 2));
			check(AiCraftChain.surplus(held, Set.of(), kept).getOrDefault(first, 0) == 2, "AiCraftChain.surplus with the kept plan: only the 2 over the spare kit are for sale");
		}
		final Map<Integer, Integer> missing = new LinkedHashMap<>();
		missing.put(1941, 7);
		missing.put(1458, 90);
		missing.put(2130, 24);
		missing.put(2186, 1);
		missing.put(1883, 0);
		final List<Integer> leaves = AiFarm.leaves(new AiBrain.Wish(missing, List.of()));
		check(leaves.equals(List.of(1941, 2186)), "the farm leaves: no crystal, no gem, nothing lacking 0 - [1941, 2186] (" + leaves + ")");
	}

	// ---------------------------------------------------------------- 4. the session on its own clock

	static void session() throws Exception
	{
		System.out.println("T the session on its own clock");
		final long m = 60_000L;
		final long t0 = 1_000_000_000L;
		check(AiFarm.FARM_SESSION_MS == (60 * m) && AiFarm.FARM_PAUSE_MS == (120 * m) && AiFarm.FARM_BACK_MS == (60 * m), "60 min a session, 2 h the item's pause, 1 h of the plain hunt");
		final AiFarm.State st = new AiFarm.State();
		check(AiFarm.mayLook(st, t0, true, false, false), "a free bot without a session may look");
		check(!AiFarm.mayLook(st, t0, true, true, false), "in a party: no session starts");
		check(!AiFarm.mayLook(st, t0, false, false, false), "busy (a quest, a dungeon, karma, a companion, a lab bot): no session starts");
		check(!AiFarm.mayLook(st, t0, true, false, true), "sweeping: no session starts");
		final AiFarm.Session s = new AiFarm.Session(1941, "Brigandine Temper", AiData.getZone(433), Set.of(20563), t0, 2, 9);
		st.session = s;
		check(!AiFarm.mayLook(st, t0, true, false, false), "a session running: no new look");
		check(AiFarm.endOf(s, t0 + (59 * m), t0 + (59 * m) - 3000, 2, false, true, false) == null, "59 min, nothing collected: goes on");
		check(AiFarm.endOf(s, t0 + (60 * m), t0 + (60 * m) - 3000, 2, false, true, false) == AiFarm.End.TIME, "60 min: TIME");
		check(AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 10, false, true, false) == null, "8 of 9 collected: goes on");
		check(AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 11, false, true, false) == AiFarm.End.GOT, "9 of 9 collected: GOT");
		check(AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 2, true, true, false) == AiFarm.End.PARTY, "joined a party: PARTY");
		check(AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 2, false, false, false) == AiFarm.End.BUSY, "a quest / dungeon / karma came: BUSY");
		check(AiFarm.FARM_GAP_MS == (20 * m) && AiFarm.FARM_RETRY_MS == (15 * m) && AiFarm.ORDER_SESSION_MS == (120 * m) && AiFarm.DEATHS_MAX == 1, "ADR-1006: away after 20 min, an interrupted item rests 15 min, a request's session 2 h; ADR-1011 (owner quiz 01.01.2027; was 2): one death");
		check(AiFarm.endOf(s, t0 + (10 * m), t0 + (7 * m), 2, false, true, false) == null, "ADR-1006: the hunt did not ask for 3 min (a long fight, a rest): goes on");
		check(AiFarm.endOf(s, t0 + (30 * m), t0 + (10 * m), 2, false, true, false) == null, "ADR-1006: 20 min away (a town trip and back): goes on");
		check(AiFarm.endOf(s, t0 + (30 * m), t0 + (9 * m), 2, false, true, false) == AiFarm.End.AWAY, "ADR-1006: the hunt did not ask for 21 min (another mode): AWAY");
		check(AiFarm.holds(s, t0 + (9 * m), t0 + (10 * m)), "ADR-1006: a session asked for a minute ago holds the bot");
		check(!AiFarm.holds(s, t0 + (9 * m), t0 + (30 * m)), "ADR-1006: not asked for 21 min: holds nobody");
		check(!AiFarm.holds(s, t0 + (60 * m), t0 + (60 * m)), "ADR-1006: its time over: holds nobody");
		check(AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 2, false, true, true) == AiFarm.End.CLOSED, "the place closed for the hunt (empty, unreachable, AiCoach): CLOSED");
		final Field states = AiFarm.class.getDeclaredField("STATES");
		states.setAccessible(true);
		@SuppressWarnings("unchecked")
		final Map<String, AiFarm.State> map = (Map<String, AiFarm.State>) states.get(null);
		map.put("farmbot", st);
		AiFarm.onDeath("FarmBot");
		// ADR-1011 (owner quiz 01.01.2027: "one death - further with a group"; was: the first death - the bot comes back, the second - DANGER).
		check(s.danger && (s.deaths == 1) && (AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 2, false, true, false) == AiFarm.End.DANGER), "ADR-1011: the first death / escape (AiFarm.onDeath) ends the session of a lone bot: DANGER");
		AiFarm.onDeath("FarmBot");
		check(s.danger && (s.deaths == 2) && (AiFarm.endOf(s, t0 + (10 * m), t0 + (10 * m) - 3000, 2, false, true, false) == AiFarm.End.DANGER), "ADR-1011: a second one changes nothing: DANGER");
		map.remove("farmbot");
		for (AiFarm.End e : List.of(AiFarm.End.AWAY, AiFarm.End.DANGER, AiFarm.End.CLOSED, AiFarm.End.PARTY, AiFarm.End.BUSY))
		{
			final AiFarm.State cut = new AiFarm.State();
			cut.session = new AiFarm.Session(1941, "Brigandine Temper", AiData.getZone(433), Set.of(20563), t0, 2, 9);
			AiFarm.close(cut, t0 + (5 * m), e);
			final long rest = e == AiFarm.End.DANGER ? 120 * m : 15 * m; // ADR-1011 (was 15 min for every interruption): after a death the item rests two hours.
			check(AiFarm.paused(cut, 1941, t0 + (5 * m) + rest - m) && !AiFarm.paused(cut, 1941, t0 + (5 * m) + rest) && AiFarm.mayLook(cut, t0 + (5 * m), true, false, false), "ADR-1006: interrupted (" + e + ") - the item rests " + (rest / m) + " min, no hour of the plain hunt");
		}
		final AiFarm.State got = new AiFarm.State();
		got.session = new AiFarm.Session(1941, "Brigandine Temper", AiData.getZone(433), Set.of(20563), t0, 2, 9);
		AiFarm.close(got, t0 + (5 * m), AiFarm.End.GOT);
		check(AiFarm.paused(got, 1941, t0 + (124 * m)) && !AiFarm.mayLook(got, t0 + (64 * m), true, false, false) && AiFarm.mayLook(got, t0 + (65 * m), true, false, false), "collected (GOT): the item rests 2 h, an hour of the plain hunt");
		check(AiFarm.mayLook(got, t0 + (6 * m), true, false, false, true) && !AiFarm.mayLook(got, t0 + (6 * m), true, true, false, true), "ADR-1006: a request taken does not wait for the hour of the plain hunt (a party still stops it)");
		final AiFarm.State ord = new AiFarm.State();
		final AiFarm.Session os = new AiFarm.Session(1941, "Brigandine Temper", AiData.getZone(433), Set.of(20563), t0, 2, 9);
		os.order = true;
		os.limit = AiFarm.ORDER_SESSION_MS;
		ord.session = os;
		check(AiFarm.endOf(os, t0 + (119 * m), t0 + (119 * m) - 3000, 2, false, true, false) == null, "ADR-1006: a request's session at 119 min: goes on");
		check(AiFarm.endOf(os, t0 + (120 * m), t0 + (120 * m) - 3000, 2, false, true, false) == AiFarm.End.TIME, "ADR-1006: a request's session at 2 h: TIME");
		AiFarm.close(ord, t0 + (120 * m), AiFarm.End.TIME);
		check(!AiFarm.paused(ord, 1941, t0 + (120 * m)) && AiFarm.mayLook(ord, t0 + (120 * m), true, false, false), "ADR-1006: a request's session after its 2 h: no rest, no plain hunt - it starts anew");
		check((AiFarm.restOf(os, AiFarm.End.GOT) == (15 * m)) && (AiFarm.restOf(os, AiFarm.End.DANGER) == (15 * m)) && (AiFarm.backOf(os, AiFarm.End.GOT) == 0), "ADR-1006: a request delivered or dangerous: 15 min of rest, no plain hunt");
		final long t1 = t0 + (30 * m);
		AiFarm.close(st, t1);
		check(st.session == null, "closed: no session");
		check(AiFarm.paused(st, 1941, t1 + (119 * m)), "the item rests 1 h 59 min later");
		check(!AiFarm.paused(st, 1941, t1 + (120 * m)), "the item free again 2 h later");
		check(!AiFarm.paused(st, 2186, t1 + m), "another item does not rest");
		check(!AiFarm.mayLook(st, t1 + (59 * m), true, false, false), "59 min after a session: still the plain hunt");
		check(AiFarm.mayLook(st, t1 + (60 * m), true, false, false), "60 min after a session: may look again (another item)");
		st.nextCheck = t1 + (65 * m);
		check(!AiFarm.mayLook(st, t1 + (61 * m), true, false, false), "the next look not before its check time");
	}

	// ---------------------------------------------------------------- 5. the text of the sources

	static Map<String, String> sources(Path root) throws Exception
	{
		final Map<String, String> out = new LinkedHashMap<>();
		for (String f : List.of("AiFarm.java", "AiHunt.java", "AiReflex.java", "AiGroup.java", "AiQuest.java", "AiSignsCrew.java", "AiSignsWalk.java", "AiQuestMates.java"))
		{
			out.put(f, Files.readString(root.resolve("src").resolve("aibots").resolve(f), StandardCharsets.UTF_8).replace("\r\n", "\n"));
		}
		return out;
	}

	static String body(String text, String signature)
	{
		final int at = text == null ? -1 : text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; (open >= 0) && (i < text.length()); i++)
		{
			final char c = text.charAt(i);
			if (c == '{')
			{
				depth++;
			}
			else if ((c == '}') && (--depth == 0))
			{
				return text.substring(open, i + 1);
			}
		}
		return "";
	}

	static int constant(String text, String name)
	{
		final Matcher mm = Pattern.compile("static final int " + name + " = ([0-9_]+);").matcher(text);
		return mm.find() ? Integer.parseInt(mm.group(1).replace("_", "")) : -1;
	}

	/** Rule -> "" (kept) or what is wrong. */
	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final String farm = src.getOrDefault("AiFarm.java", "");
		final String hunt = src.getOrDefault("AiHunt.java", "");
		final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)\\S+").matcher(farm);
		r.put("AiFarm imports no core (JDK only)", farm.isEmpty() ? "no file" : imp.find() ? "imports " + imp.group() : "");
		final String code = farm.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
		final Matcher core = Pattern.compile("\\b(World|ThreadPool|Npc|Player|Monster|Creature|Spawn|NpcData|ItemData|Rnd|GeoEngine|getPlayer)\\b").matcher(code);
		r.put("AiFarm names no core class and calls no core", core.find() ? "names " + core.group() : "");
		r.put("AiFarm has no TODO and stays under 800 lines", !farm.contains("TODO") && (farm.split("\n").length < 800) ? "" : "TODO or too long");
		r.put("AiFarm leaves the sweep queue alone", !farm.contains("onSpoiledCorpse") && src.getOrDefault("AiReflex.java", "").contains("onSpoiledCorpse") ? "" : "touched");
		r.put("AiFarm: SALE_SHARE_PCT 25, SPARE_KITS 2, FIT_SHARE_PCT 50", (constant(farm, "SALE_SHARE_PCT") == 25) && (constant(farm, "SPARE_KITS") == 2) && (constant(farm, "FIT_SHARE_PCT") == 50) ? "" : "not so");
		final int farmBonus = constant(hunt, "FARM_TARGET_BONUS");
		final int questBonus = constant(hunt, "QUEST_TARGET_BONUS");
		r.put("AiHunt: FARM_TARGET_BONUS 1500, below the quest bonus", (farmBonus == 1500) && (farmBonus < questBonus) ? "" : "farm " + farmBonus + ", quest " + questBonus);
		r.put("AiHunt: the farm monsters next to the quest monsters", hunt.contains("private volatile Set<Integer> _farmMobs = Set.of();") && hunt.contains("private volatile AiData.Zone _farmZone;") ? "" : "no fields");
		final String find = body(hunt, "private Monster findTarget(Player player, AiData.Zone zone, int range)");
		r.put("findTarget: the farm monsters pass minLevel like the quest ones", find.contains("|| questMobs.contains(m.getId()) || farmMobs.contains(m.getId())) &&") ? "" : "no exception");
		r.put("findTarget: the farm bonus in the order", find.contains("- (farmMobs.contains(m.getId()) ? FARM_TARGET_BONUS : 0)") ? "" : "no bonus");
		r.put("findTarget: the farm monsters count with the high ones", find.contains("|| farmMobs.contains(m.getId()) || AiBot.onMe(m, player);") ? "" : "not high");
		r.put("findTarget: the farm monsters only in the farm zone", find.contains("(zone != null) && (zone == _farmZone) ? _farmMobs : Set.of()") ? "" : "not so");
		final String choose = body(hunt, "private AiData.Zone chooseZone(Player player)");
		final int quest = choose.indexOf("if (_questZone != null)");
		final int ret = choose.indexOf("return farm;");
		final int byLevel = choose.indexOf("zone = _zone;");
		r.put("chooseZone: the farm place directly after the manual / quest place, before the zone by level", choose.contains("final AiData.Zone farm = farmZone(player);") && (quest >= 0) && (ret > quest) && (byLevel > ret) ? "" : "not so");
		r.put("chooseZone: the wish zones stay a bonus of AiRoutes.chooseZone", choose.contains("_bot.getGoals().getWishZones(), excluded") ? "" : "gone");
		final String free = body(hunt, "private AiData.Zone farmZone(Player player)");
		final String blocker = body(hunt, "private String farmBlocker(Player player, String name, boolean inParty)");
		boolean allFree = free.contains("player.isInParty()") && free.contains("blocker.isEmpty()") && free.contains("_reflex.sweeping()");
		for (String cond : List.of("if (inParty)", "(_questZone != null)", "(_manualZone != null)", "(_dungeonUntil != 0)", "(_revengeUntil != 0)", "(player.getKarma() != 0)", "AiCompanion.serving(_bot)", "AiCraftLab.isLab(name)", "AiQuestLab.is(name)"))
		{
			allFree &= blocker.contains(cond);
		}
		r.put("farmZone: no party, quest, dungeon, karma, companion, lab bot; the sweep", allFree ? "" : "a condition is missing");
		r.put("onDeath ends the farm session", body(hunt, "void onDeath(Player player, String killer, int killerLevel, boolean escaped)").contains("AiFarm.onDeath(_bot.getName());") ? "" : "no call");
		final String huntBody = body(hunt, "private void hunt(Player player, AiData.Zone zone)");
		r.put("hunt: a farm target is not dropped as a weak one", huntBody.contains("!questMobs.contains(m.getId()) && !farmMobs.contains(m.getId()) && !wantsFat(player, m) && triesBetter(") ? "" : "dropped");
		r.put("hunt: the switch to a farm monster yields to the sweep", huntBody.contains("if (!farmMobs.isEmpty() && !_reflex.sweeping() && (target instanceof Monster m)") ? "" : "not so");
		// ADR-1006 (owner quiz 30.12): what does not interrupt a hunt for an item - a party of the bots, a crew, an ordinary quest.
		final String group = src.getOrDefault("AiGroup.java", "");
		r.put("ADR-1006 AiGroup: no party of the bots while the session is alive or a request is held", body(group, "private String farmHold(long now)").contains("AiFarmAsk.holdsOrder(name)") && body(group, "private String farmHold(long now)").contains("AiFarm.holds(name, now)") && body(group, "String partyLater(Player p, long now)").contains("farmHold(now)") && group.contains("if (professionCalls(p) || (farmHold(now) != null))") ? "" : "a gate is missing");
		r.put("ADR-1006 AiGroup: a live player's invitation is not asked about the hold", !body(group, "String stockWarning(Player p)").contains("farmHold") ? "" : "asked");
		r.put("ADR-1006 AiGroup: a member leaves for its request, the leader keeps the party", body(group, "private boolean orderCalls(Player p)").contains("!leadsHunt() && (humanIn(p.getParty()) == null) && AiFarmAsk.holdsOrder(_bot.getName())") ? "" : "not so");
		r.put("ADR-1006 AiGroup.bargain: a party gone is no error", body(group, "private void bargain(Player p, long now, double ratio, boolean quest)").contains("if (party == null)") ? "" : "no guard");
		r.put("ADR-1006 AiQuest: an ordinary quest waits, the profession and a forced quest do not", src.getOrDefault("AiQuest.java", "").contains("if ((_forced == 0) && (AiFarm.holds(_bot.getName(), now) || AiFarmPack.inPack(player)) && (proofPick(player) == null) && ((_active == null) || (!_active.kinds().contains(\"prof1\") && !_active.kinds().contains(\"prof2\"))))") ? "" : "no gate");
		r.put("ADR-1006 AiSignsCrew / AiSignsWalk / AiQuestMates: no crew, no walk, no call", src.getOrDefault("AiSignsCrew.java", "").contains("if (AiFarmAsk.holdsOrder(bot.getName()) || AiFarm.holds(bot.getName(), now))") && src.getOrDefault("AiSignsWalk.java", "").contains("|| AiFarmAsk.holdsOrder(bot.getName()) || AiFarm.holds(bot.getName(), now))") && src.getOrDefault("AiQuestMates.java", "").contains("|| AiFarmAsk.holdsOrder(b.getName()) || AiFarm.holds(b.getName(), System.currentTimeMillis()))") ? "" : "a gate is missing");
		r.put("ADR-1006 AiHunt: only the leader of a party of the bots with a request farms in a party", free.contains("final boolean ledOrder = player.isInParty() && _bot.getGroup().leadsHunt() && (AiGroup.humanIn(player.getParty()) == null) && AiFarmAsk.holdsOrder(name);") && free.contains("final boolean inParty = player.isInParty() && !ledOrder;") && free.contains("now, blocker), ledOrder);") ? "" : "not so");
		final Set<String> allowed = Set.of("tick", "Facts", "Target", "onDeath"); // ADR-0108: "can it spoil" is AiSpoilRule.canSpoil, not the skill id.
		final Matcher calls = Pattern.compile("\\bAiFarm\\.([A-Za-z_]+)").matcher(hunt.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", ""));
		String foreign = "";
		int used = 0;
		while (calls.find())
		{
			used++;
			if (!allowed.contains(calls.group(1)))
			{
				foreign = calls.group();
			}
		}
		r.put("AiHunt only calls AiFarm (tick, Facts, Target, onDeath)", used < 4 ? "only " + used + " uses" : foreign);
		r.put("AiHunt: the farm asks the one rule of the spoil (ADR-0108)", body(hunt, "private AiData.Zone farmZone(Player player)").contains("() -> AiSpoilRule.canSpoil(player)") ? "" : "not AiSpoilRule.canSpoil");
		return r;
	}

	static void spoil(Map<String, String> src, String file, String from, String to, String rule)
	{
		final String text = src.getOrDefault(file, "");
		if (!text.contains(from))
		{
			check(false, "spoil " + file + ": the text to spoil is in the file (" + from + ")");
			return;
		}
		final Map<String, String> copy = new HashMap<>(src);
		copy.put(file, text.replace(from, to));
		final String caught = textRules(copy).entrySet().stream().filter(e -> e.getKey().startsWith(rule) && !e.getValue().isEmpty()).map(Map.Entry::getKey).findFirst().orElse(null);
		check(caught != null, "spoil " + file + " (" + to.trim() + ") is caught by: " + rule);
	}

	static void text(Path root) throws Exception
	{
		System.out.println("W the text of the sources");
		final Map<String, String> src = sources(root);
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
		System.out.println("X spoiled copies");
		spoil(src, "AiFarm.java", "import java.util.ArrayList;", "import java.util.ArrayList;\nimport org.l2jmobius.gameserver.entity.World;", "AiFarm imports no core");
		spoil(src, "AiFarm.java", "final String name = f.bot().getName();", "final String name = f.bot().getName(); final Object w = World.getInstance();", "AiFarm names no core class");
		spoil(src, "AiHunt.java", "|| questMobs.contains(m.getId()) || farmMobs.contains(m.getId())) &&", "|| questMobs.contains(m.getId())) &&", "findTarget: the farm monsters pass minLevel");
		spoil(src, "AiHunt.java", "FARM_TARGET_BONUS = 1500;", "FARM_TARGET_BONUS = 3000;", "AiHunt: FARM_TARGET_BONUS 1500");
		spoil(src, "AiHunt.java", "return farm; //", "zone = farm; //", "chooseZone: the farm place directly");
		spoil(src, "AiHunt.java", "if (AiCompanion.serving(_bot))", "if (false)", "farmZone: no party");
		spoil(src, "AiHunt.java", "AiFarm.onDeath(_bot.getName());", "", "onDeath ends the farm session");
		spoil(src, "AiHunt.java", "&& !farmMobs.contains(m.getId()) && !wantsFat(player, m) && triesBetter(", "&& !wantsFat(player, m) && triesBetter(", "hunt: a farm target is not dropped");
		spoil(src, "AiHunt.java", "AiFarm.onDeath(_bot.getName());", "AiFarm.onDeath(_bot.getName()); final long hold = AiFarm.FARM_SESSION_MS;", "AiHunt only calls AiFarm");
		spoil(src, "AiFarm.java", "static final int SALE_SHARE_PCT = 25;", "static final int SALE_SHARE_PCT = 50;", "AiFarm: SALE_SHARE_PCT 25");
		spoil(src, "AiGroup.java", "if (professionCalls(p) || (farmHold(now) != null))", "if (professionCalls(p))", "ADR-1006 AiGroup: no party of the bots");
		spoil(src, "AiGroup.java", "final String hold = p.isInParty() ? null : farmHold(now);", "final String hold = null;", "ADR-1006 AiGroup: no party of the bots");
		spoil(src, "AiGroup.java", "return p.isInParty() && !leadsHunt() && (humanIn(p.getParty()) == null) && AiFarmAsk.holdsOrder(_bot.getName());", "return p.isInParty() && AiFarmAsk.holdsOrder(_bot.getName());", "ADR-1006 AiGroup: a member leaves for its request");
		spoil(src, "AiQuest.java", "if ((_forced == 0) && (AiFarm.holds(_bot.getName(), now) || AiFarmPack.inPack(player)) && (proofPick(player) == null) &&", "if (AiFarm.holds(_bot.getName(), now) &&", "ADR-1006 AiQuest: an ordinary quest waits");
		spoil(src, "AiSignsCrew.java", "if (AiFarmAsk.holdsOrder(bot.getName()) || AiFarm.holds(bot.getName(), now))", "if (false)", "ADR-1006 AiSignsCrew");
		spoil(src, "AiHunt.java", "final boolean inParty = player.isInParty() && !ledOrder;", "final boolean inParty = false;", "ADR-1006 AiHunt: only the leader");
	}

	public static void main(String[] args) throws Exception
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			gap();
			kb();
			stock();
			session();
			text(root);
			System.out.println(bad == 0 ? "FARM TEST ALL OK (" + ok + ")" : "FARM TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("FARM TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
