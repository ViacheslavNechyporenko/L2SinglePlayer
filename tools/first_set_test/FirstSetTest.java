package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0112 harness: a mage of any role (healer, buffer, nuker, summoner) wears the Devotion set before a D set. On the real kb\*.json: the rule
 * AiFirstSet, the purchases of a trip, the reason of the trip, the Market, the No grade rows of the class table; a fighter - as before. The run
 * of 25.12: a part is not sold, stored or swapped off its slot while the rule holds (a bag, a warehouse and a trip on item ids).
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
		// ADR-1011 (owner quiz 01.01.2027: "D is bought, crafted by occasion"; was: the craft goal of the D set stays): every piece of the D
		// set is still wanted - bought where somebody sells it, a craft goal where nobody does.
		for (List<Integer> worn : List.of(DEVOTION, RAGS))
		{
			final AiBrain.Snapshot s = snap(cleric, 33, List.of(), worn, 100_000, 0);
			final List<Integer> goals = AiCraft.candidates(s, null).stream().map(AiCraft.Target::item).toList();
			check(MITHRIL.stream().allMatch(id -> goals.contains(id) != AiGearDeal.deal(AiData.getGear(id), s, null).buys()), (worn == DEVOTION ? "in Devotion" : "in rags (100 000 adena)") + ": ADR-1011 a piece of the D set is bought where it is sold, else a craft goal " + MITHRIL.stream().map(id -> AiData.getGear(id).name() + " " + AiGearDeal.deal(AiData.getGear(id), s, null).way()).toList());
		}

		for (int[] c : new int[][] {{1, 0}, {4, 0}, {7, 0}, {19, 18}, {21, 19, 18}, {45, 44}, {56, 53}})
		{
			check(AiFirstSet.due(snap(c, 33, List.of(), List.of(), 390_000, 0)).isEmpty() && AiFirstSet.parts(bot(c, 33, List.of(), List.of(), new HashMap<>())).isEmpty(), "class " + c[0] + " (a fighter): silent");
		}
	}

	// ---------------------------------------------------------------- the run of 25.12: the parts sold and bought again

	/** Stockings of Knowledge (D), Karmian Tunic (C), Sage's Rag (D, a full body armor). */
	static final int D_LEGS = 469;
	static final int C_TUNIC = 439;
	static final int D_ROBE = 438;
	static final int[] SUMMONER = {14, 11, 10};

	/** A bot on item ids: the module's own rules (AiFirstSet, AiOutfitFit, AiBrain) in the order AiSocial asks them. */
	static class Bot
	{
		final int[] chain;
		final int level;
		final List<Integer> bag = new ArrayList<>();
		final List<Integer> wh = new ArrayList<>();
		final Map<String, Integer> on = new HashMap<>();
		/** {@code false} - without the rules of this fix (the test must see the bug then). */
		boolean fixed = true;

		Bot(int[] c, int lv, List<Integer> inBag, List<Integer> worn)
		{
			chain = c;
			level = lv;
			bag.addAll(inBag);
			worn.forEach(id -> on.put(AiData.getGear(id).slot(), id));
		}

		AiBrain.Profile profile()
		{
			return bot(chain, level, bag, List.copyOf(on.values()), new HashMap<>());
		}

		long[] worn(AiBrain.Profile p)
		{
			final long[] w = new long[AiBrain.SLOTS.length];
			for (int i = 0; i < w.length; i++)
			{
				final Integer id = on.get(AiBrain.SLOTS[i]);
				w[i] = id == null ? 0 : Math.max(1, AiBrain.score(AiData.getGear(id), p, level));
			}
			if (on.containsKey("chest") && AiData.getGear(on.get("chest")).full())
			{
				w[2] = w[1];
			}
			return w;
		}

		/** AiSocial.firstSetKept: the bag, then the warehouse. */
		List<List<Integer>> kept()
		{
			final AiBrain.Profile p = profile();
			final Set<Integer> held = new HashSet<>(on.values());
			final List<List<Integer>> out = List.of(new ArrayList<>(), new ArrayList<>());
			for (int place = 0; fixed && (place < 2); place++)
			{
				for (int id : place == 0 ? bag : wh)
				{
					if (AiFirstSet.keeps(p, level, worn(p), id, held::contains))
					{
						held.add(id);
						out.get(place).add(id);
					}
				}
			}
			return out;
		}

		/** The SELL of AiSocial.sortBag. */
		List<Integer> junk()
		{
			final AiBrain.Profile p = profile();
			final long[] w = worn(p);
			final List<Integer> keep = new ArrayList<>(kept().get(0));
			final List<Integer> out = new ArrayList<>();
			for (int id : bag)
			{
				final AiData.Gear g = AiData.getGear(id);
				final long sc = AiBrain.score(g, p, level);
				final boolean better = ((sc > 0) && (sc > w[AiBrain.worstSlot(g.slot(), w)])) | keep.remove(Integer.valueOf(id));
				if (AiBrain.use(id, better, Set.of()) == AiBrain.Use.SELL)
				{
					out.add(id);
				}
			}
			return out;
		}

		void put(int id)
		{
			final String slot = AiData.getGear(id).slot();
			bag.remove(Integer.valueOf(id));
			final Integer old = on.put(slot, id);
			if (old != null)
			{
				bag.add(old);
			}
			final boolean full = on.containsKey("chest") && AiData.getGear(on.get("chest")).full();
			if (full && on.containsKey("legs"))
			{
				bag.add(on.remove(slot.equals("legs") ? "chest" : "legs"));
			}
		}

		/** AiSocial.equipBest: the whole set, then one piece a round. @return the pieces put on */
		List<Integer> equip()
		{
			final List<Integer> put = new ArrayList<>();
			final AiBrain.Profile p = profile();
			final AiOutfitFit.Target t = p.outfit().target();
			for (Map.Entry<String, Integer> e : AiOutfitFit.changes(t, on).entrySet())
			{
				if (e.getValue() == 0)
				{
					bag.add(on.remove(e.getKey()));
				}
				else
				{
					put(e.getValue());
					put.add(e.getValue());
				}
			}
			final Set<Integer> tried = new HashSet<>();
			while (put.size() < 15)
			{
				final long[] w = worn(p);
				final List<Integer> c = bag.stream().filter(id -> !tried.contains(id)).toList();
				final int at = AiOutfitFit.upgrade(w, c.stream().mapToInt(id -> id).toArray(), c.stream().map(id -> AiData.getGear(id).slot()).toArray(String[]::new), c.stream().mapToLong(id -> AiBrain.score(AiData.getGear(id), p, level)).toArray(), t, new int[1], fixed ? AiFirstSet.owed(p, level, w) : Set.of(), on);
				if (at < 0)
				{
					break;
				}
				tried.add(c.get(at));
				put.add(c.get(at));
				put(c.get(at));
			}
			return put;
		}

		/** The parts of AiSocial.warehouseGear. */
		void takeOut()
		{
			for (int id : kept().get(1))
			{
				wh.remove(Integer.valueOf(id));
				bag.add(id);
			}
		}

		/** What the trip buys now. */
		List<Integer> buys(int adena)
		{
			final AiBrain.Profile p = profile();
			final Map<Integer, Integer> have = new HashMap<>();
			bag.forEach(id -> have.merge(id, 1, Integer::sum));
			final Map<Integer, Integer> bank = new HashMap<>();
			wh.forEach(id -> bank.merge(id, 1, Integer::sum));
			return trip(new AiBrain.Snapshot(level, p, adena, have, bank, worn(p), 0, false, 0, 0, 0, false, 0, 1100, 0, 0)).gmGear();
		}

		/** The steps of a trip in their order: SHOP sells the junk, the gear is planned again and bought, EQUIP. */
		List<List<Integer>> town(int adena)
		{
			final List<Integer> sold = junk();
			sold.forEach(bag::remove);
			final List<Integer> bought = buys(adena);
			bag.addAll(bought);
			equip();
			return List.of(sold, bought);
		}

		boolean wears(List<Integer> ids)
		{
			return on.values().containsAll(ids);
		}
	}

	static void keeping()
	{
		for (int[] c : MAGES)
		{
			final Bot b = new Bot(c, 41, List.of(1104), List.of(D_LEGS));
			check(b.junk().isEmpty(), "class " + c[0] + " Lv 41 in D stockings, Stockings of Devotion in the bag: not junk");
			b.equip();
			check((b.on.get("legs") == 1104) && b.equip().isEmpty(), "class " + c[0] + ": they go back on, a second call changes nothing");
		}
		// Margar (25.12): Wizard 41 called to be a Warlock, the tunic lost with a death.
		for (List<Integer> worn : List.of(List.of(D_LEGS), List.of(D_LEGS, 44), List.of(D_LEGS, 44, 2447)))
		{
			final Bot was = new Bot(SUMMONER, 41, List.of(1104), worn);
			was.fixed = false;
			final List<List<Integer>> bug = was.town(400_000);
			check(bug.get(0).contains(1104) && bug.get(1).contains(1104), "Margar " + names(worn) + " without the fix: sells and buys the stockings (the bug is seen) " + bug);
			final Bot now = new Bot(SUMMONER, 41, List.of(1104), worn);
			final List<List<Integer>> t = now.town(400_000);
			check(t.get(0).stream().noneMatch(DEVOTION::contains) && !t.get(1).contains(1104) && t.get(1).contains(1101), "Margar: sells no part, buys the tunic only " + t);
			check(now.wears(DEVOTION), "Margar: the whole set is on after the trip " + now.on);
			final List<List<Integer>> next = now.town(400_000);
			check(next.get(0).stream().noneMatch(DEVOTION::contains) && next.get(1).stream().noneMatch(DEVOTION::contains) && now.wears(DEVOTION), "Margar: the next trip moves no part " + next);
			final Bot equipped = new Bot(SUMMONER, 41, List.of(1104), worn);
			equipped.equip();
			final List<List<Integer>> e = equipped.town(400_000);
			check(!e.get(0).contains(1104) && !e.get(1).contains(1104) && equipped.wears(DEVOTION), "Margar: the same when he dressed before the trip " + e);
		}

		final Bot whole = new Bot(SUMMONER, 41, List.of(D_LEGS, 437), DEVOTION);
		check(whole.equip().isEmpty() && whole.wears(DEVOTION), "the whole Devotion, loose D pieces in the bag: nothing changes");
		final Bot part = new Bot(SUMMONER, 41, List.of(D_LEGS, 437), List.of(1101, 1104));
		check(part.equip().isEmpty(), "two parts worn, loose D pieces in the bag: nothing changes");
		part.fixed = false;
		check(!part.equip().isEmpty(), "without the fix they are swapped (the bug is seen)");
		final Bot c = new Bot(SUMMONER, 41, List.of(C_TUNIC), List.of(1101, 1104));
		check(c.equip().equals(List.of(C_TUNIC)), "a C tunic takes the slot of the Tunic of Devotion");
		check(new Bot(SUMMONER, 41, List.of(1101), List.of(C_TUNIC)).equip().isEmpty(), "a part does not go on over a C tunic");
		check(AiFirstSet.gain(Set.copyOf(DEVOTION), Map.of("chest", 1101), "chest", C_TUNIC, 2_000_000_001L, 500_030_021L) > 0, "the least C score is above a part");
		check(AiFirstSet.gain(Set.copyOf(DEVOTION), Map.of("chest", 1101), "chest", 437, 1_999_999_999L, 500_030_021L) <= 0, "the highest D score is not");
		final Bot robe = new Bot(SUMMONER, 41, List.of(1104), List.of(D_ROBE));
		check(robe.junk().isEmpty() && robe.equip().isEmpty(), "a full D robe: the stockings wait in the bag, the chest is not bared");
		final Bot ngRobe = new Bot(SUMMONER, 25, List.of(1104), List.of(431));
		check(ngRobe.junk().isEmpty() && ngRobe.equip().isEmpty(), "a full No grade robe: the same");
		final Bot robeAll = new Bot(SUMMONER, 41, DEVOTION, List.of(D_ROBE));
		robeAll.equip();
		check(robeAll.wears(DEVOTION), "the whole set in the bag goes on over the robe");

		// A whole D set of the table (the roles whose D row has no Devotion: SUMMONER, HEALER, BUFFER).
		for (int[] cls : new int[][] {SUMMONER, {16, 15, 10}, {17, 15, 10}, {30, 29, 25}, {43, 42, 38}})
		{
			final Bot d = new Bot(cls, 36, MITHRIL, DEVOTION);
			d.equip();
			check(d.wears(MITHRIL), "class " + cls[0] + ": the whole Mithril set goes on over Devotion");
			check(d.junk().containsAll(List.of(1101, 1104)) && d.equip().isEmpty(), "class " + cls[0] + ": Devotion is junk then " + names(d.junk()));
		}

		check(new Bot(SUMMONER, 46, List.of(1101, 1104), List.of(D_LEGS, 437)).junk().containsAll(List.of(1101, 1104)), "Lv 46: junk");
		check(new Bot(SUMMONER, 41, List.of(1104), List.of(C_TUNIC, D_LEGS)).junk().equals(List.of(1104)), "a C tunic worn: the stockings are junk");
		check(new Bot(new int[] {8, 7, 0}, 30, List.of(1101), List.of()).junk().equals(List.of(1101)), "a Rogue with a tunic picked up: junk");
		check(new Bot(SUMMONER, 41, List.of(1101), DEVOTION).junk().equals(List.of(1101)), "a copy of a worn part: junk");
		check(new Bot(SUMMONER, 41, List.of(1104, 1104), List.of(D_LEGS)).junk().equals(List.of(1104)), "two copies in the bag: one is junk");

		final Bot bank = new Bot(SUMMONER, 41, List.of(), List.of(1101, 44, D_LEGS));
		bank.wh.addAll(List.of(1104, 1104));
		check(AiFirstSet.due(bank.profile(), 41, bank.worn(bank.profile()), bank.wh::contains).isEmpty(), "a part in the warehouse is not bought");
		check(bank.kept().get(1).equals(List.of(1104)), "one copy of the warehouse is kept from the Market, the other is not");
		bank.takeOut();
		check(bank.bag.contains(1104) && bank.wh.equals(List.of(1104)), "the part comes out of the warehouse over a D piece in its slot");
		check(bank.kept().get(1).isEmpty(), "the second copy stays there");
		bank.equip();
		check(bank.wears(DEVOTION) && bank.kept().get(1).isEmpty(), "and the set is on");
		final Bot empty = new Bot(SUMMONER, 41, List.of(), List.of(1101, 44));
		empty.wh.add(1104);
		empty.takeOut();
		empty.equip();
		check(empty.wears(DEVOTION), "the same with an empty slot");
		final Bot old = new Bot(SUMMONER, 46, List.of(), List.of(D_LEGS));
		old.wh.add(1104);
		old.takeOut();
		check(old.bag.isEmpty(), "Lv 46: it stays in the warehouse");
	}

	/** The body of a method, spaces flattened. */
	static String body(String src, String head)
	{
		final int from = src.indexOf(head);
		final int to = from < 0 ? -1 : src.indexOf("\n\t}\n", from);
		return to < 0 ? "" : src.substring(from, to);
	}

	/** The rules of the run of 25.12 the text of the sources breaks; empty - none. */
	static List<String> broken(Map<String, String> src)
	{
		final String social = src.get("AiSocial.java");
		final String bazaar = src.get("AiBazaarBot.java");
		final String kept = body(social, "static java.util.Set<Integer> firstSetKept(");
		final String wh = body(social, "public static List<Item> warehouseGear(");
		final List<String> out = new ArrayList<>();
		final Map<String, Boolean> rules = new java.util.LinkedHashMap<>();
		rules.put("sortBag", body(social, "private static Map<AiBrain.Use, List<Item>> sortBag(").contains("better |= firstSet.contains(item.getObjectId());"));
		rules.put("kept: the rule", kept.contains("AiFirstSet.keeps(profile, player.getLevel(), worn, item.getId(), held::contains)"));
		rules.put("kept: the worn ones are held", kept.contains("held = new java.util.HashSet<>(wornArmor(player).values());"));
		rules.put("kept: the bag, then the warehouse", kept.contains("of(player.getInventory().getItems(), player.getWarehouse().getItems())"));
		rules.put("kept: what counts as gear", kept.contains("!item.isEquipped() && countsAsGear(player, item)"));
		rules.put("warehouseGear", wh.contains("firstSet.contains(it.getObjectId())") && wh.contains("parts.add(it);") && wh.contains("out.addAll(parts);"));
		rules.put("equipBest", body(social, "public static int equipBest(").contains("AiOutfitFit.upgrade(worn, ids, slots, scores, t, keptOut, firstSet, wornArmor(player))") && body(social, "public static int equipBest(").contains("firstSet = AiFirstSet.owed(profile, player.getLevel(), worn);"));
		rules.put("upgrade", src.get("AiOutfitFit.java").contains("AiFirstSet.gain(firstSet, worn, slots[i], ids[i], scores[i], wornScores[slot])"));
		rules.put("the Market list", body(bazaar, "private void list(Player p, AiBrain.Wish wish)").contains("firstSet = AiSocial.firstSetKept(p, profile);") && body(bazaar, "private void list(Player p, AiBrain.Wish wish)").contains("if (firstSet.contains(it.getObjectId()))"));
		rules.put("the swap", body(bazaar, "private List<Stock> stock(").contains("firstSet = AiSocial.firstSetKept(p, prof);") && body(bazaar, "private List<Stock> stock(").contains("|| firstSet.contains(it.getObjectId()))"));
		rules.forEach((k, v) ->
		{
			if (!v)
			{
				out.add(k);
			}
		});
		return out;
	}

	static void keepingText(Path root) throws Exception
	{
		final Map<String, String> src = new HashMap<>();
		for (String f : List.of("AiSocial.java", "AiBazaarBot.java", "AiOutfitFit.java"))
		{
			src.put(f, Files.readString(root.resolve("src/aibots").resolve(f)).replace("\r\n", "\n"));
		}
		check(broken(src).isEmpty(), "text: every path asks the rule " + broken(src));
		final String[][] spoils =
		{
			{"AiSocial.java", "better |= firstSet.contains(item.getObjectId());", "", "sortBag"},
			{"AiSocial.java", "AiFirstSet.keeps(profile, player.getLevel(), worn, item.getId(), held::contains)", "false", "kept: the rule"},
			{"AiSocial.java", "new java.util.HashSet<>(wornArmor(player).values());", "new java.util.HashSet<>();", "kept: the worn ones are held"},
			{"AiSocial.java", "of(player.getInventory().getItems(), player.getWarehouse().getItems())", "of(player.getInventory().getItems())", "kept: the bag, then the warehouse"},
			{"AiSocial.java", "out.addAll(parts);", "", "warehouseGear"},
			{"AiSocial.java", "t, keptOut, firstSet, wornArmor(player))", "t, keptOut)", "equipBest"},
			{"AiOutfitFit.java", "AiFirstSet.gain(firstSet, worn, slots[i], ids[i], scores[i], wornScores[slot])", "scores[i] - wornScores[slot]", "upgrade"},
			{"AiBazaarBot.java", "if (firstSet.contains(it.getObjectId()))", "if (false)", "the Market list"},
			{"AiBazaarBot.java", " || firstSet.contains(it.getObjectId()))", ")", "the swap"}
		};
		for (String[] s : spoils)
		{
			final Map<String, String> copy = new HashMap<>(src);
			copy.put(s[0], src.get(s[0]).replace(s[1], s[2]));
			check(src.get(s[0]).contains(s[1]) && broken(copy).equals(List.of(s[3])), "spoiled " + s[0] + " is caught: " + s[3] + " " + broken(copy));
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
			keeping();
			text(Path.of(args[0]));
			keepingText(Path.of(args[0]));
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
