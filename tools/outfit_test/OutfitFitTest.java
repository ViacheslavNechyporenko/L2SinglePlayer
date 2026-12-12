package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Core 08.12 harness (owner quiz 08.12, rules 1-2): whole sets and no armor type "soup" - AiOutfitFit.completeSets / target / mayWear /
 * changes / upgrade (equipBest's armor part, simulated round by round) on the fixture kb (tools\outfit_test\fixture_class_gear.json, ids of kb\gear.json). Pure functions: no KB of the server, no
 * core. Argument: the fixture path.
 */
public class OutfitFitTest
{
	static int ok;
	static int bad;
	static final List<String> FAILS = new ArrayList<>();

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			FAILS.add(what);
			System.out.println("FAIL " + what);
		}
	}

	/** Slot, grade and full-body facts of the fixture items (kb\gear.json). */
	static final Map<Integer, String> SLOT = new HashMap<>();
	static final Map<Integer, Integer> GRADE = new HashMap<>();
	static final Set<Integer> FULL = Set.of(2406, 60);

	static void item(int id, String slot, int grade)
	{
		SLOT.put(id, slot);
		GRADE.put(id, grade);
	}

	static
	{
		// D
		item(436, "chest", 1);
		item(469, "legs", 1);
		item(2447, "gloves", 1);
		item(437, "chest", 1);
		item(470, "legs", 1);
		item(2450, "gloves", 1);
		// C
		item(439, "chest", 2);
		item(471, "legs", 2);
		item(2454, "gloves", 2);
		item(441, "chest", 2);
		item(472, "legs", 2);
		item(2459, "gloves", 2);
		item(2414, "head", 2);
		item(60, "chest", 2);
		item(517, "head", 2);
		// B
		item(2406, "chest", 3);
		item(2415, "head", 3);
		item(5716, "gloves", 3);
		item(5732, "feet", 3);
		item(2398, "chest", 3);
		item(2403, "legs", 3);
		item(2416, "head", 3);
		item(5718, "gloves", 3);
		item(5735, "feet", 3);
		item(5720, "gloves", 3);
		item(5736, "feet", 3);
		item(2380, "legs", 3);
	}

	/** A score like AiBrain.score: by grade, nothing above the level's grade. */
	static long score(int id, int maxGrade)
	{
		final Integer g = GRADE.get(id);
		return (g == null) || (g > maxGrade) ? 0 : ((g + 1) * 1_000L) + (id % 997);
	}

	/**
	 * equipBest's armor part on ids, as the body runs it (AiSocial.equipBest): AiOutfitFit.changes applied, then AiOutfitFit.upgrade
	 * round by round on the worn scores (a worn item counts at least 1, the legs under a full body armor count as the chest). The core's
	 * part is simulated: a full body armor pushes the legs into the bag, legs push a full body armor out.
	 * @param out out: [0] - items changed, [1] - candidates kept out of a locked slot (summed over the rounds)
	 * @return the worn armor after the call
	 */
	static Map<String, Integer> dress(AiOutfitFit.Target t, Map<String, Integer> worn, List<Integer> bag, int maxGrade, int[] out)
	{
		final Map<String, Integer> w = new LinkedHashMap<>(worn);
		final List<Integer> b = new ArrayList<>(bag);
		int changed = 0;
		int kept = 0;
		for (Map.Entry<String, Integer> e : AiOutfitFit.changes(t, w).entrySet())
		{
			if (e.getValue() == 0)
			{
				final Integer off = w.remove(e.getKey());
				if (off != null)
				{
					b.add(off);
				}
			}
			else
			{
				put(w, b, e.getValue());
			}
			changed++;
		}
		final Set<Integer> tried = new java.util.HashSet<>();
		final int[] keptOut = new int[1];
		while (changed < 15)
		{
			final long[] ws = new long[AiBrain.SLOTS.length];
			for (int i = 1; i <= 6; i++)
			{
				final Integer id = w.get(AiBrain.SLOTS[i]);
				ws[i] = id == null ? 0 : Math.max(1, score(id, maxGrade));
			}
			final Integer chest = w.get("chest");
			if ((chest != null) && FULL.contains(chest))
			{
				ws[2] = ws[1];
			}
			final List<Integer> cand = new ArrayList<>();
			for (int id : b)
			{
				if (!tried.contains(id) && SLOT.containsKey(id))
				{
					cand.add(id);
				}
			}
			final int[] ids = new int[cand.size()];
			final String[] slots = new String[cand.size()];
			final long[] scores = new long[cand.size()];
			for (int i = 0; i < ids.length; i++)
			{
				ids[i] = cand.get(i);
				slots[i] = SLOT.get(ids[i]);
				scores[i] = score(ids[i], maxGrade);
			}
			final int at = AiOutfitFit.upgrade(ws, ids, slots, scores, t, keptOut);
			kept += keptOut[0] >= 0 ? 1 : 0;
			if (at < 0)
			{
				break;
			}
			tried.add(ids[at]);
			put(w, b, ids[at]);
			changed++;
		}
		out[0] = changed;
		out[1] = kept;
		return w;
	}

	/** The core's equip of one item: the old one of the slot to the bag; a full body armor and the legs push each other out. */
	static void put(Map<String, Integer> w, List<Integer> b, int id)
	{
		final String slot = SLOT.get(id);
		b.remove(Integer.valueOf(id));
		final Integer old = w.put(slot, id);
		if (old != null)
		{
			b.add(old);
		}
		if (FULL.contains(id) && w.containsKey("legs"))
		{
			b.add(w.remove("legs"));
		}
		final Integer chest = w.get("chest");
		if (slot.equals("legs") && (chest != null) && FULL.contains(chest))
		{
			b.add(w.remove("chest"));
		}
	}

	/** {@link #dress}, then a second call on the result: it must change nothing (no back and forth). */
	static Map<String, Integer> dressTwice(AiOutfitFit.Target t, Map<String, Integer> worn, List<Integer> bag, int maxGrade, int[] out, String what)
	{
		final Map<String, Integer> first = dress(t, worn, bag, maxGrade, out);
		final List<Integer> rest = new ArrayList<>(bag);
		rest.addAll(worn.values());
		rest.removeAll(first.values());
		final int[] again = new int[2];
		final Map<String, Integer> second = dress(t, first, rest, maxGrade, again);
		check((again[0] == 0) && second.equals(first), what + ": a second call changes nothing (" + again[0] + ")");
		return first;
	}

	static Map<String, Integer> worn(int... slotIds)
	{
		final Map<String, Integer> m = new LinkedHashMap<>();
		for (int id : slotIds)
		{
			m.put(SLOT.get(id), id);
		}
		return m;
	}

	static List<Integer> all(Map<String, Integer> worn, int... bag)
	{
		final List<Integer> out = new ArrayList<>(worn.values());
		for (int id : bag)
		{
			out.add(id);
		}
		return out;
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			run(args);
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
			FAILS.add("exception " + e);
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAIL " + bad + " of " + (ok + bad) + ": " + String.join("; ", FAILS));
		System.exit(bad == 0 ? 0 : 1);
	}

	static void run(String[] args) throws Exception
	{
		final Object root = AiData.parseJson(Files.readString(Path.of(args[0]), StandardCharsets.UTF_8));
		final AiOutfit.Kb kb = AiOutfit.parse(root);
		final AiOutfitFit.Sets sets = kb.sets();
		check(sets.sets().size() == 15, "fixture: 15 sets (" + sets.sets().size() + ")");
		check(sets.pieceType().get(5718).equals("HEAVY") && sets.pieceType().get(5720).equals("MAGIC"), "fixture: piece types read");
		AiOutfit.load(root);
		final List<Integer> magePrefs = AiOutfit.setPrefs(12, false, k -> null);
		check(magePrefs.indexOf(30) >= 0 && magePrefs.indexOf(21) >= 0 && !magePrefs.contains(14), "mage prefs name the robe sets, not the off Light/Heavy (" + magePrefs + ")");

		// completeSets: all parts, the shield not required, a set needs its chest.
		final List<Integer> brig = AiOutfitFit.completeSets(List.of(352, 2378, 2411), sets);
		check(brig.equals(List.of(3)), "Brigandine without its shield is complete (" + brig + ")");
		check(AiOutfitFit.completeSets(List.of(352, 2378), sets).isEmpty(), "Brigandine without the helmet is not complete");

		// 1) Full Karmian worn + Avadon Gloves in the bag (B level): the gloves are not put on, the free feet slot takes Avadon Boots.
		{
			final Map<String, Integer> w = worn(439, 471, 2454);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(5716, 5732), w, "MAGIC", magePrefs, 3, sets);
			check(t.setId() == 21, "1: target stays Karmian (" + t.setId() + ")");
			check(!t.mayWear(5716, "gloves"), "1: Avadon Gloves may not replace Karmian Gloves");
			check(t.mayWear(2454, "gloves"), "1: Karmian Gloves stay");
			check(t.mayWear(5732, "feet"), "1: Avadon Boots - Robe go into the feet slot (not a Karmian part)");
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(5716, 5732), 3, n, "1");
			check(p.get("gloves") == 2454, "1: gloves stay Karmian (" + p + ")");
			check(p.get("chest") == 439 && p.get("legs") == 471, "1: chest / legs stay Karmian");
			check(p.get("feet") == 5732 && (n[0] == 1), "1: the feet take Avadon Boots - the only change (" + n[0] + ")");
			check(n[1] > 0, "1: Avadon Gloves reported as kept out of the locked slot");
		}
		// 2) + the rest of Avadon Robe: the whole Avadon at once, the legs emptied under the full robe.
		{
			final Map<String, Integer> w = worn(439, 471, 2454);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(5716, 2406, 2415, 5732), w, "MAGIC", magePrefs, 3, sets);
			check(t.setId() == 30, "2: target Avadon Robe (" + t.setId() + ")");
			final Map<String, Integer> ch = AiOutfitFit.changes(t, w);
			check(ch.keySet().equals(Set.of("chest", "head", "gloves", "feet")), "2: changes list every Avadon part at once (" + ch + ")");
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(5716, 2406, 2415, 5732), 3, n, "2");
			final Map<String, Integer> want = new HashMap<>();
			want.put("chest", 2406);
			want.put("head", 2415);
			want.put("gloves", 5716);
			want.put("feet", 5732);
			check(p.equals(want) && (n[0] == 4), "2: whole Avadon in one call, the legs off under the full robe (" + p + ", " + n[0] + " changes)");
			check(!t.mayWear(471, "legs"), "2: Karmian Stockings may not stay under the full robe");
		}
		// 3) Full Karmian + Full Plate Helmet: the helmet is put on (head is not a Karmian slot, the helmet has no type).
		{
			final Map<String, Integer> w = worn(439, 471, 2454);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(2414), w, "MAGIC", magePrefs, 2, sets);
			check(t.setId() == 21, "3: target Karmian");
			check(t.mayWear(2414, "head"), "3: Full Plate Helmet may be worn with Karmian");
			final int[] n = new int[2];
			check(dressTwice(t, w, List.of(2414), 2, n, "3").get("head") == 2414 && (n[0] == 1), "3: the head takes Full Plate Helmet");
		}
		// 4) Blue Wolf Tunic + Stockings on a mage, no full set: heavy gloves and light boots never, robe gloves and the shared helmet yes.
		{
			final Map<String, Integer> w = worn(2398, 2403);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(5718, 5735, 5720, 2416), w, "MAGIC", magePrefs, 3, sets);
			check(t.setId() == 0, "4: no full set - loose pieces (" + t.setId() + ")");
			check(!t.mayWear(5718, "gloves"), "4: Blue Wolf Gloves - Heavy Armor: no");
			check(!t.mayWear(5735, "feet"), "4: Blue Wolf Boots - Light Armor: no");
			check(t.mayWear(5720, "gloves"), "4: Blue Wolf Gloves - Robe: yes");
			check(t.mayWear(2416, "head"), "4: Blue Wolf Helmet (shared): yes");
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(5718, 5735, 5720, 2416), 3, n, "4");
			check(p.get("gloves") == 5720 && p.get("head") == 2416 && !p.containsKey("feet"), "4: robe gloves, helmet, no boots (" + p + ")");
			// The same pieces on a fighter in a heavy chest: the heavy gloves fit, the robe gloves do not.
			final Map<String, Integer> wf = new LinkedHashMap<>();
			wf.put("chest", 358);
			final AiOutfitFit.Target tf = AiOutfitFit.target(List.of(5718, 5720), wf, "HEAVY", List.of(), 3, sets);
			check(tf.mayWear(5718, "gloves") && !tf.mayWear(5720, "gloves"), "4: heavy chest - heavy gloves yes, robe gloves no");
		}
		// 5) Full D set worn against two Karmian parts in the bag: the D set stays.
		{
			final Map<String, Integer> w = worn(436, 469, 2447);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(439, 471), w, "MAGIC", magePrefs, 2, sets);
			check(t.setId() == 11, "5: target stays Tunic of Knowledge (" + t.setId() + ")");
			check(!t.mayWear(439, "chest") && !t.mayWear(471, "legs"), "5: Karmian Tunic / Stockings are not put on");
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(439, 471), 2, n, "5");
			check(p.equals(w) && (n[0] == 0) && (n[1] > 0), "5: the D set stays, Karmian kept out (" + p + ")");
		}
		// 6) No full set: piece by piece, another type excluded.
		{
			final Map<String, Integer> w = new LinkedHashMap<>();
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(439, 469, 5718, 2459, 2380), w, "MAGIC", magePrefs, 3, sets);
			check(t.setId() == 0, "6: no full set");
			check(!t.mayWear(2380, "legs") && t.mayWear(469, "legs"), "6: heavy gaiters no, robe stockings yes");
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(439, 469, 5718, 2459, 2380), 3, n, "6");
			check(p.get("chest") == 439 && p.get("legs") == 469 && p.get("gloves") == 2459, "6: chest Karmian, legs Knowledge, gloves Demon - not the heavy B gloves (" + p + ")");
		}
		// 7) A piece of another type worn comes off; a fitting one of the bag takes the slot.
		{
			final Map<String, Integer> w = worn(2398, 2403, 5718);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(5720), w, "MAGIC", magePrefs, 3, sets);
			check(AiOutfitFit.changes(t, w).equals(Map.of("gloves", 0)), "7: heavy gloves on a robe - changes take them off (" + AiOutfitFit.changes(t, w) + ")");
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(5720), 3, n, "7");
			check(p.get("gloves") == 5720 && (n[0] == 2), "7: off, then the robe gloves on (" + p + ")");
			final int[] m = new int[2];
			final Map<String, Integer> bare = dressTwice(t, w, List.of(), 3, m, "7b");
			check(!bare.containsKey("gloves") && (m[0] == 1), "7: nothing fitting in the bag - the slot stays empty");
		}
		// 8) A full body armor against a two-part one (no set complete): the better chest wins once, the legs follow it; no swing back.
		{
			final Map<String, Integer> w = worn(2398, 2403);
			final AiOutfitFit.Target t = AiOutfitFit.target(List.of(2406), w, "MAGIC", magePrefs, 3, sets);
			final int[] n = new int[2];
			final Map<String, Integer> p = dressTwice(t, w, List.of(2406), 3, n, "8");
			final boolean full = (score(2406, 3) > score(2398, 3));
			check(full ? (p.get("chest") == 2406) && !p.containsKey("legs") : p.equals(w), "8: two-part -> full robe when it scores higher, the legs off (" + p + ")");
			final Map<String, Integer> back = worn(2406);
			final int[] m = new int[2];
			final Map<String, Integer> q = dressTwice(t, back, List.of(2398, 2403), 3, m, "8b");
			check(full ? q.equals(back) : (q.get("chest") == 2398), "8: the full robe worn - the two parts in the bag stay there (" + q + ")");
		}
		// Order and limits of the target.
		{
			final AiOutfitFit.Target capped = AiOutfitFit.target(List.of(2406, 2415, 5716, 5732, 439, 471, 2454), Map.of(), "MAGIC", magePrefs, 2, sets);
			check(capped.setId() == 21, "grade cap: full Avadon above the level's grade is no target, Karmian is (" + capped.setId() + ")");
			final AiOutfitFit.Target low = AiOutfitFit.target(List.of(436, 469, 2447), Map.of(), "MAGIC", magePrefs, 3, sets);
			check(low.setId() == 11, "rule 1: a full worse set (D at B level) beats loose pieces");
			final AiOutfitFit.Target foreign = AiOutfitFit.target(List.of(60, 517), Map.of(), "MAGIC", magePrefs, 2, sets);
			check(foreign.setId() == 0, "a full set of another type not named by the class is no target for a mage");
			final AiOutfitFit.Target own = AiOutfitFit.target(List.of(60, 517), Map.of(), "HEAVY", List.of(), 2, sets);
			check(own.setId() == 14, "a full set of the bot's type is a target without a table (Composite for HEAVY)");
			final AiOutfitFit.Target named = AiOutfitFit.target(List.of(60, 517), Map.of(), "MAGIC", List.of(14), 2, sets);
			check(named.setId() == 14, "a set of another type named by the preferences is a target");
			// Choice first: Divine (2nd of the table) chosen by the bot beats Karmian when both are full.
			final List<Integer> divineFirst = new ArrayList<>(magePrefs);
			divineFirst.remove(Integer.valueOf(20));
			divineFirst.add(0, 20);
			final List<Integer> both = List.of(439, 471, 2454, 442, 473, 2463);
			check(AiOutfitFit.target(both, Map.of(), "MAGIC", magePrefs, 2, sets).setId() == 21, "two full C sets: table order - Karmian");
			check(AiOutfitFit.target(both, Map.of(), "MAGIC", divineFirst, 2, sets).setId() == 20, "two full C sets: the bot's choice first - Divine");
			// Others of the bot's type: the worn one wins a tie.
			final Map<String, Integer> wornDemon = worn(441, 472, 2459);
			check(AiOutfitFit.target(all(wornDemon, 439, 471, 2454), wornDemon, "MAGIC", List.of(), 2, sets).setId() == 19, "no preferences: the worn full set stays (Demon over Karmian)");
			check(AiOutfitFit.target(List.of(), Map.of(), "MAGIC", magePrefs, 5, sets).setId() == 0, "nothing owned - no target");
		}
		// mayWear directly.
		{
			final Map<String, Integer> locked = Map.of("gloves", 2454, "legs", 0);
			check(!AiOutfitFit.mayWear(471, "legs", locked, "MAGIC", sets.pieceType()), "mayWear: a slot locked empty takes nothing");
			check(AiOutfitFit.mayWear(2454, "gloves", locked, "MAGIC", sets.pieceType()), "mayWear: a locked slot takes its part");
			check(AiOutfitFit.mayWear(919, "neck", locked, "MAGIC", sets.pieceType()), "mayWear: a jewel fits all");
			check(!AiOutfitFit.mayWear(5734, "feet", locked, "LIGHT", sets.pieceType()), "mayWear: heavy boots on a light bot - no");
		}
	}
}
