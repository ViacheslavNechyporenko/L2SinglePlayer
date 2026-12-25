package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0112 harness: a mage of any role (healer, buffer, nuker, summoner) wears the Devotion set before a D set. On the real kb\*.json: the rule
 * AiFirstSet, the purchases of a trip, the reason of the trip, the Market, the No grade rows of the class table; a fighter - as before.
 * Argument: the project folder (the text checks and the spoiled copies). Run from a folder with data\aibots\kb.
 */
public class FirstSetTest
{
	static int ok;
	static int bad;
	static final List<Integer> DEVOTION = List.of(1101, 1104, 44);
	static final List<Integer> MITHRIL = List.of(437, 470, 2450);
	/** Apprentice's Tunic / Stockings, Wooden Helmet, Low Boots, Necklace of Knowledge - what the Cleric of 25.12 wore. */
	static final List<Integer> RAGS = List.of(425, 461, 43, 38, 906);
	/** Second professions of every robe class; the first one of its chain with them. */
	static final int[][] MAGES =
	{
		{12, 11, 10}, {13, 11, 10}, {14, 11, 10}, {16, 15, 10}, {17, 15, 10}, {27, 26, 25}, {28, 26, 25}, {30, 29, 25}, {40, 39, 38}, {41, 39, 38}, {43, 42, 38}, {51, 50, 49}, {52, 50, 49}
	};

	static void check(boolean c, String what)
	{
		ok += c ? 1 : 0;
		bad += c ? 0 : 1;
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
	}

	static AiBrain.Profile bot(int[] chain, int level, List<Integer> bag, List<Integer> worn, Map<String, String> career)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int c : chain)
		{
			ids.add(c);
		}
		final AiBrain.Profile base = AiBrain.profile(ids);
		final Map<String, Integer> on = new HashMap<>();
		worn.forEach(id -> on.put(AiData.getGear(id).slot(), id));
		final List<Integer> all = new ArrayList<>(bag);
		all.addAll(worn);
		return base.withOutfit(AiOutfitFit.Choice.of(chain[0], true, base.role(), base.armor(), "First" + chain[0], 0.5, level, AiOutfitFit.Have.of(all, on), career::get, career::put));
	}

	static AiBrain.Snapshot snap(int[] chain, int level, List<Integer> bag, List<Integer> worn, int adena, int fund)
	{
		final AiBrain.Profile p = bot(chain, level, bag, worn, new HashMap<>());
		final long[] w = new long[AiBrain.SLOTS.length];
		for (int id : worn)
		{
			w[AiBrain.worstSlot(AiData.getGear(id).slot(), w)] = Math.max(1, AiBrain.score(AiData.getGear(id), p, level));
		}
		final Map<Integer, Integer> have = new HashMap<>();
		bag.forEach(id -> have.put(id, 1));
		return new AiBrain.Snapshot(level, p, adena, have, new HashMap<>(), w, 0, false, 0, 0, 0, false, 0, 1100, 0, fund);
	}

	static AiBrain.TripPlan trip(AiBrain.Snapshot s)
	{
		return AiBrain.planTrip(s, 0);
	}

	static String names(List<Integer> ids)
	{
		return ids.stream().map(AiBrain::itemName).toList().toString();
	}

	static void rule()
	{
		for (int[] c : MAGES)
		{
			final AiBrain.Snapshot s = snap(c, 33, List.of(), RAGS, 390_000, 0);
			check(Set.copyOf(AiFirstSet.due(s)).equals(Set.copyOf(DEVOTION)), "class " + c[0] + " (" + s.profile().role() + ") Lv 33 in rags: the whole set is due");
			final AiBrain.TripPlan t = trip(s);
			check(t.gmGear().containsAll(DEVOTION), "class " + c[0] + ": the trip buys it " + names(t.gmGear()));
			check(t.gmGear().stream().map(AiData::getGear).noneMatch(g -> (g.grade() >= 1) && Set.of("chest", "legs", "head").contains(g.slot())), "class " + c[0] + ": no D body piece on that trip");
			check((AiBrain.gearNeed(s, t) != null) && AiBrain.gearNeed(s, t).contains("первый сет"), "class " + c[0] + ": the set is worth a trip");
			check(Set.copyOf(s.profile().plan(0).set1()).equals(Set.copyOf(DEVOTION)), "class " + c[0] + ": the No grade choice is Devotion");
		}
		final int[] cleric = {15, 10};
		final Map<String, String> old = new HashMap<>(Map.of("outfit.NONE", "a=Cotton Set;w=177;sa=Acumen;by=model;asked=1"));
		check(Set.copyOf(bot(cleric, 33, List.of(), RAGS, old).plan(0).set1()).equals(Set.copyOf(DEVOTION)), "a kept choice of Cotton is made again: Devotion");
		check(AiFirstSet.due(snap(cleric, 19, List.of(), RAGS, 390_000, 0)).isEmpty(), "Lv 19: silent");
		check(!AiFirstSet.due(snap(cleric, 20, List.of(), RAGS, 390_000, 0)).isEmpty() && !AiFirstSet.due(snap(cleric, 44, List.of(), RAGS, 390_000, 0)).isEmpty(), "Lv 20 and 44: due");
		check(AiFirstSet.due(snap(cleric, 45, List.of(), RAGS, 390_000, 0)).isEmpty(), "Lv 45: silent");
		check(AiFirstSet.due(snap(cleric, 33, List.of(), DEVOTION, 390_000, 0)).isEmpty(), "in Devotion: silent");
		check(AiFirstSet.due(snap(cleric, 33, DEVOTION, RAGS, 390_000, 0)).isEmpty(), "Devotion in the bag: nothing to buy");
		check(AiFirstSet.due(snap(cleric, 33, List.of(), MITHRIL, 390_000, 0)).isEmpty(), "in the whole Mithril set: silent");
		check(AiFirstSet.due(snap(cleric, 42, List.of(), List.of(439), 390_000, 0)).isEmpty(), "a C tunic: silent");
		check(AiFirstSet.due(snap(cleric, 33, List.of(), List.of(1101, 461), 390_000, 0)).size() == 2, "the tunic worn: two parts are due");

		final AiBrain.Snapshot loose = snap(cleric, 36, List.of(), List.of(425, 470), 300_000, 0);
		check(trip(loose).gmGear().containsAll(DEVOTION), "a loose Mithril Stockings: the whole set all the same");
		final AiBrain.Profile both = bot(cleric, 36, DEVOTION, List.of(425, 470), new HashMap<>());
		check(both.outfit().target().setId() == 2, "Devotion gathered over a loose D piece goes on whole");
		check(bot(cleric, 36, MITHRIL, DEVOTION, new HashMap<>()).outfit().target().setId() == 8, "Mithril gathered over Devotion goes on whole");

		final AiBrain.Snapshot saving = snap(cleric, 27, List.of(), RAGS, 140_000, 0);
		check(trip(saving).gmGear().containsAll(DEVOTION), "140 000 adena, a D weapon out of reach: the set first " + trip(saving).reason());
		check(trip(snap(cleric, 33, List.of(), RAGS, 100_000, 0)).gmGear().contains(1101), "100 000 adena, a craft goal of the D set: the tunic is bought (the bug of 25.12) " + names(trip(snap(cleric, 33, List.of(), RAGS, 100_000, 0)).gmGear()));
		final AiBrain.Snapshot poor = snap(cleric, 27, List.of(), RAGS, 30_000, 0);
		check(trip(poor).gmGear().stream().map(AiData::getGear).noneMatch(g -> g.slot().matches("chest|legs|head") && !DEVOTION.contains(g.id())), "30 000 adena: no other body piece " + names(trip(poor).gmGear()));
		final AiBrain.Snapshot prof = snap(cleric, 38, List.of(), RAGS, 250_000, 250_000);
		check(!trip(prof).gmGear().containsAll(DEVOTION), "the fee of the profession is not spent on the set");

		final AiData.Gear tunic = AiData.getGear(437);
		final AiBrain.Snapshot rags = snap(cleric, 33, List.of(), RAGS, 390_000, 0);
		check(AiFirstSet.waits(rags.profile(), AiFirstSet.due(rags), tunic), "a Mithril Tunic waits for Devotion");
		check(!AiFirstSet.waits(rags.profile(), AiFirstSet.due(rags), AiData.getGear(2450)), "the gloves do not wait");
		final AiBrain.Snapshot dressed = snap(cleric, 33, List.of(), DEVOTION, 390_000, 0);
		check(!AiFirstSet.waits(dressed.profile(), AiFirstSet.due(dressed), tunic), "in Devotion the D set is open");
		check(AiCraft.candidates(snap(cleric, 33, List.of(), DEVOTION, 100_000, 0), null).stream().anyMatch(t -> MITHRIL.contains(t.item())), "in Devotion the craft goal of the D set stays");
		check(AiCraft.candidates(snap(cleric, 33, List.of(), RAGS, 100_000, 0), null).stream().anyMatch(t -> MITHRIL.contains(t.item())), "in rags too (100 000 adena: the D set is a craft goal, it does not close the slots)");

		for (int[] c : new int[][] {{1, 0}, {4, 0}, {7, 0}, {19, 18}, {21, 19, 18}, {45, 44}, {56, 53}})
		{
			check(AiFirstSet.due(snap(c, 33, List.of(), List.of(), 390_000, 0)).isEmpty() && AiFirstSet.parts(bot(c, 33, List.of(), List.of(), new HashMap<>())).isEmpty(), "class " + c[0] + " (a fighter): silent");
		}
	}

	static void text(Path root) throws Exception
	{
		final Map<String, String> need = Map.of(
			"AiGearDeal.java", "crafted.removeAll(AiFirstSet.slots(p));",
			"AiBrain.java", "AiFirstSet.due(s); // ADR-0112",
			"AiBazaarBot.java", "AiFirstSet.waits(prof, AiFirstSet.due(prof");
		for (Map.Entry<String, String> e : need.entrySet())
		{
			check(Files.readString(root.resolve("src/aibots").resolve(e.getKey())).contains(e.getValue()), "text: " + e.getKey() + " asks AiFirstSet");
		}
		check(!Files.readString(root.resolve("src/aibots/AiFirstSet.java")).contains("import org.l2jmobius"), "text: AiFirstSet imports no core");
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			AiData.loadKb();
			AiGearDeal.gmLive = id -> -1; // No core multisells here: the KB gmPrice.
			rule();
			text(Path.of(args[0]));
			System.out.println(bad == 0 ? "FIRST SET TEST ALL OK (" + ok + ")" : "FIRST SET TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("FIRST SET TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
