/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 08.12 (owner quiz 08.12): whole armor sets, no "soup" of armor types. The bot wears a FULL set when it has one - the best
 * one by grade (not above the grade of its level), then by its own choice and the class table, then any other full set of its armor
 * type; a full worse set beats loose better pieces, a required part of the worn full set is never swapped for a part of an unfinished
 * set, and the set changes as a whole once the new one is complete (bag + worn). A slot that is not a part of the worn set (a helmet
 * with Karmian) takes any allowed piece. A piece that belongs to one armor type (kb\class_gear.json "piece_type") is never worn with
 * another type of body armor - every slot, every class; pieces out of that list fit all.
 * Logic file: no core calls - pure functions on item ids; the sets and the piece types come as an argument ({@link Sets}), the body
 * (AiSocial) applies the changes ({@link #changes}, {@link #upgrade}). Also the pure parts of AiOutfit (the file limit): the bot's fixed roll of a variant and the
 * reading of the class table from the parsed kb\class_gear.json; the bot's choice carried by its profile ({@link Choice}) and the score
 * parts of the class table (AiBrain.score: the class's weapon list, the jewel groups, the epic order).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.IntToLongFunction;

public final class AiOutfitFit
{
	/** The armor slots of the paperdoll plan (gear.json slot names), the body armor first. */
	public static final List<String> ARMOR_SLOTS = List.of("chest", "legs", "head", "gloves", "feet", "shield");

	/**
	 * One armor set of kb\class_gear.json "sets".
	 * @param grade 0 (No grade) .. 5 (S)
	 * @param type HEAVY / LIGHT / MAGIC
	 * @param parts gear.json slot -> item id, only the slots the set has (no "legs" - the chest is a full body armor)
	 * @param shield the set's shield, 0 = none (never required)
	 */
	public record SetDef(int id, String name, int grade, String type, Map<String, Integer> parts, int shield)
	{
		public int chest()
		{
			final Integer c = parts.get("chest");
			return c == null ? 0 : c;
		}

		/** @return {@code true} if the set's chest covers the legs (the set has a chest and no legs part) */
		public boolean fullBody()
		{
			return (chest() > 0) && !parts.containsKey("legs");
		}
	}

	/**
	 * The set data the functions work on.
	 * @param sets set id -> set, in the order of the KB
	 * @param pieceType item id -> HEAVY / LIGHT / MAGIC of a piece that belongs to one armor type
	 */
	public record Sets(Map<Integer, SetDef> sets, Map<Integer, String> pieceType)
	{
		public static final Sets EMPTY = new Sets(Map.of(), Map.of());

		public SetDef get(int setId)
		{
			return sets.get(setId);
		}

		/** @return the armor type of an item: of the set whose chest it is, else its piece type, else {@code null} */
		public String typeOf(int itemId)
		{
			if (itemId <= 0)
			{
				return null;
			}
			for (SetDef s : sets.values())
			{
				if ((s.chest() == itemId) && (s.type() != null) && !s.type().isEmpty())
				{
					return s.type();
				}
			}
			return pieceType.get(itemId);
		}
	}

	/**
	 * What the bot wears.
	 * @param setId the set worn as a whole, 0 = none (loose pieces)
	 * @param locked slot -> item id of the target set (0 = the slot stays empty: the legs under a full body armor)
	 * @param type the armor type the free slots must fit
	 * @param pieceType the piece types (kb "piece_type")
	 */
	public record Target(int setId, Map<String, Integer> locked, String type, Map<Integer, String> pieceType)
	{
		/** @return {@code true} if the item may be put into the slot one by one */
		public boolean mayWear(int itemId, String slot)
		{
			return AiOutfitFit.mayWear(itemId, slot, locked, type, pieceType);
		}

		public boolean isLocked(String slot)
		{
			return locked.containsKey(slot);
		}
	}

	private AiOutfitFit()
	{
	}

	/** @return {@code true} if the two armor types fit (an empty or unknown type fits all) */
	public static boolean sameType(String a, String b)
	{
		return (a == null) || a.isEmpty() || (b == null) || b.isEmpty() || a.equalsIgnoreCase(b);
	}

	/**
	 * @param owned item ids the bot has (bag and worn)
	 * @return ids of the sets all of whose parts are owned (the shield is not required; a set without a chest is no set), in KB order
	 */
	public static List<Integer> completeSets(Collection<Integer> owned, Sets data)
	{
		final Set<Integer> have = owned instanceof Set<Integer> s ? s : new HashSet<>(owned);
		final List<Integer> out = new ArrayList<>();
		for (SetDef s : data.sets().values())
		{
			if ((s.chest() <= 0) || s.parts().isEmpty())
			{
				continue;
			}
			boolean all = true;
			for (int part : s.parts().values())
			{
				if (!have.contains(part))
				{
					all = false;
					break;
				}
			}
			if (all)
			{
				out.add(s.id());
			}
		}
		return out;
	}

	/**
	 * The set the bot wears as a whole. Order: the grade (highest first, never above {@code maxGrade}), then the preferences (the
	 * bot's choice, then the class table), then the worn set, then any other full set of the bot's armor type in KB order. A set of
	 * another type is a target only when the preferences name it.
	 * @param owned item ids in the bag (the worn ones are added from {@code worn})
	 * @param worn gear.json slot -> worn item id (0 / absent = empty)
	 * @param armorType the bot's body armor type (HEAVY / LIGHT / MAGIC; empty = any)
	 * @param prefs set ids, most wanted first
	 * @param maxGrade the highest grade worth wearing at the bot's level (AiBrain.gradeForLevel)
	 */
	public static Target target(Collection<Integer> owned, Map<String, Integer> worn, String armorType, List<Integer> prefs, int maxGrade, Sets data)
	{
		return target(owned, worn, armorType, prefs, maxGrade, data, Set.of());
	}

	/**
	 * ADR-0077 (owner quiz 16.12: "Devotion for the battle mages until C"): the same; a full No grade set all of whose parts the D row of the bot's
	 * plan names stands among the D sets once D may be worn.
	 * @param planD the parts of the plan's sets of D (empty - no such rule)
	 */
	public static Target target(Collection<Integer> owned, Map<String, Integer> worn, String armorType, List<Integer> prefs, int maxGrade, Sets data, Set<Integer> planD)
	{
		final Set<Integer> have = new HashSet<>(owned);
		for (Integer id : worn.values())
		{
			if ((id != null) && (id > 0))
			{
				have.add(id);
			}
		}
		final Integer wc = worn.get("chest");
		final int wornChest = wc == null ? 0 : wc;
		final List<Integer> order = new ArrayList<>(data.sets().keySet());
		SetDef best = null;
		long bestRank = Long.MAX_VALUE;
		for (int id : completeSets(have, data))
		{
			final SetDef s = data.get(id);
			if (s.grade() > maxGrade)
			{
				continue;
			}
			final int pref = prefs.indexOf(id);
			if ((pref < 0) && !sameType(s.type(), armorType))
			{
				continue; // Another type, not named by the class table.
			}
			// Lower is better: grade (high first), named before others by their order, the worn set, the KB order.
			final int grade = (s.grade() == 0) && (maxGrade >= 1) && planD.containsAll(s.parts().values()) ? 1 : s.grade(); // ADR-0077.
			final long rank = ((5L - grade) * 1_000_000_000L) + ((pref < 0 ? 100_000L : pref) * 1_000L) + (s.chest() == wornChest ? 0 : 500L) + Math.min(499, order.indexOf(id));
			if (rank < bestRank)
			{
				bestRank = rank;
				best = s;
			}
		}
		if (best == null)
		{
			final String chestType = data.typeOf(wornChest);
			return new Target(0, Map.of(), chestType != null ? chestType : armorType == null ? "" : armorType, data.pieceType());
		}
		final Map<String, Integer> locked = new LinkedHashMap<>(best.parts());
		if (best.fullBody())
		{
			locked.put("legs", 0);
		}
		final String type = (best.type() == null) || best.type().isEmpty() ? armorType == null ? "" : armorType : best.type();
		return new Target(best.id(), Collections.unmodifiableMap(locked), type, data.pieceType());
	}

	/**
	 * @param lockedSlots slot -> item id of the worn set (0 = must stay empty)
	 * @param armorType the armor type the free slots must fit
	 * @return {@code true} if the item may be put into the slot one by one: a locked slot takes only its set part; a free slot takes
	 *         anything but a piece of another armor type
	 */
	public static boolean mayWear(int itemId, String slot, Map<String, Integer> lockedSlots, String armorType, Map<Integer, String> pieceType)
	{
		if (itemId <= 0)
		{
			return false;
		}
		final Integer lock = lockedSlots.get(slot);
		if (lock != null)
		{
			return lock == itemId;
		}
		return sameType(pieceType.get(itemId), armorType);
	}

	/**
	 * Core 08.12: what the body changes in the armor slots before the one-by-one upgrades - every part of the target set not worn yet
	 * (the set goes on whole in one call; the part pushes out whatever holds its slot), then every worn piece of a free slot no rule
	 * allows (a piece of another armor type) comes off. The empty legs under a full body armor are the core's: not listed.
	 * @param worn gear.json slot -> worn item id (0 / absent = empty)
	 * @return slot -> the item id to put on, 0 = take off; the set's parts first
	 */
	public static Map<String, Integer> changes(Target t, Map<String, Integer> worn)
	{
		final Map<String, Integer> out = new LinkedHashMap<>();
		for (Map.Entry<String, Integer> e : t.locked().entrySet())
		{
			final Integer now = worn.get(e.getKey());
			if ((e.getValue() > 0) && ((now == null) || (now.intValue() != e.getValue())))
			{
				out.put(e.getKey(), e.getValue());
			}
		}
		for (String slot : ARMOR_SLOTS)
		{
			final Integer now = worn.get(slot);
			if ((now != null) && (now > 0) && !t.isLocked(slot) && !t.mayWear(now, slot))
			{
				out.put(slot, 0);
			}
		}
		return out;
	}

	/**
	 * Core 08.12: one round of equipBest's one-by-one upgrades (the body gives the numbers, this decides): the candidate with the
	 * biggest gain over the worst worn item of its slot (the first of equal ones); one the target set keeps out of its slot is skipped -
	 * the first such upgrade goes to {@code keptOut[0]} (-1 = none).
	 * @param wornScores AiBrain.SLOTS index -> the worn item's score (AiSocial.equippedScores)
	 * @param ids the candidates' item ids; {@code slots} - their gear.json slots; {@code scores} - their AiBrain.score (0 = no use)
	 * @param t the set worn whole, {@code null} - no rule
	 * @return the index of the candidate to put on, -1 = none
	 */
	public static int upgrade(long[] wornScores, int[] ids, String[] slots, long[] scores, Target t, int[] keptOut)
	{
		return upgrade(wornScores, ids, slots, scores, t, keptOut, Set.of(), Map.of());
	}

	/**
	 * ADR-0112 (run of 25.12): the same for a mage the first set is owed to - a part of it leaves its slot only for a piece of C or above and goes
	 * on over a loose piece below C (AiFirstSet.gain); a whole set goes on by {@link #changes} as before.
	 * @param firstSet AiFirstSet.owed (empty - no such rule)
	 * @param worn gear.json slot -> worn item id
	 */
	static int upgrade(long[] wornScores, int[] ids, String[] slots, long[] scores, Target t, int[] keptOut, Set<Integer> firstSet, Map<String, Integer> worn)
	{
		int best = -1;
		long bestGain = 0;
		keptOut[0] = -1;
		for (int i = 0; i < ids.length; i++)
		{
			final int slot = scores[i] <= 0 ? -1 : AiBrain.worstSlot(slots[i], wornScores);
			if ((t != null) && !t.mayWear(ids[i], slots[i]))
			{
				keptOut[0] = (keptOut[0] < 0) && (slot >= 0) && (scores[i] > wornScores[slot]) && t.isLocked(slots[i]) ? i : keptOut[0];
				continue;
			}
			final long gain = slot < 0 ? 0 : firstSet.isEmpty() ? scores[i] - wornScores[slot] : AiFirstSet.gain(firstSet, worn, slots[i], ids[i], scores[i], wornScores[slot]);
			if (gain > bestGain)
			{
				best = i;
				bestGain = gain;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- the bot's choice in its profile (AiBrain.Profile, AiSocial.profile)

	/**
	 * A weapon of the class table's list of its grade beats any weapon out of the list (AiBrain.score: those stay below 0.7 of a grade
	 * step): the base of the first place, the step of a place further down the list, the most places counted.
	 */
	static final long LIST_WEAPON_BASE = 900_000_000L;
	static final long LIST_STEP = 10_000_000L;
	static final int LIST_PLACES = 20;
	/** The special ability the bot picked beats another one on the same weapon (below a list step). */
	static final long SA_PICK_BONUS = 1_000_000L;
	/** A group of "jewels_common" one place higher in its grade (3 groups at most - far below the epic base). */
	static final long JEWEL_STEP = 10_000_000L;
	/** An epic one place higher in "epic_order"; the most places counted keep the epic below AiBrain's set bonus 2 (300 000 000). */
	static final long EPIC_STEP = 10_000_000L;
	static final int EPIC_PLACES = 9;

	/**
	 * What the bot has when its profile is built.
	 * @param owned item ids in the bag and worn (the picks, the "committed" test)
	 * @param wearable of them the ones the bot may put on now (worn, or the core's conditions hold) - the set it wears whole
	 * @param bag item ids in the bag, not worn (AiBrain.slotOpen: a part already gathered for a slot)
	 * @param worn gear.json slot -> worn item id of the armor slots
	 */
	public record Have(Collection<Integer> owned, Collection<Integer> wearable, Collection<Integer> bag, Map<String, Integer> worn)
	{
		/** @return all owned wearable; the bag - the owned not worn in the armor slots */
		public static Have of(Collection<Integer> owned, Map<String, Integer> worn)
		{
			final List<Integer> bag = new ArrayList<>(owned);
			bag.removeAll(worn.values());
			return new Have(owned, owned, bag, worn);
		}
	}

	/**
	 * Core 08.12: the bot's choice of the class table, made when its profile is built (AiSocial.profile) - never in a score. The picks of
	 * the grades up to one above its level's grade are kept in its career map; the higher ones are only read (a provisional pick of the
	 * same roll, not written). Immutable - a score on any thread reads it.
	 */
	public static final class Choice
	{
		private final int _classKey;
		private final boolean _pre;
		private final AiOutfit.Pick[] _picks = new AiOutfit.Pick[6];
		private final AiData.GearPlan[] _plans = new AiData.GearPlan[6];
		private final String[] _types = new String[6];
		private final List<Map<Integer, Integer>> _weaponRank = new ArrayList<>(6);
		private final List<Integer> _prefs;
		private final Set<Integer> _owned;
		private final List<Integer> _bag;
		private final Target _target;

		private Choice(int classKey, boolean pre, String role, String armor, String bot, double curiosity, int level, Have have, Function<String, String> careerGet, BiConsumer<String, String> careerSet)
		{
			_classKey = classKey;
			_pre = pre;
			_owned = Collections.unmodifiableSet(new HashSet<>(have.owned()));
			_bag = List.copyOf(have.bag());
			final Map<String, Integer> worn = have.worn();
			final Integer wc = worn.get("chest");
			final int wornChest = wc == null ? 0 : wc;
			final int maxGrade = AiBrain.gradeForLevel(level);
			final BiConsumer<String, String> none = (k, v) ->
			{
				// A grade far above the level: the pick is not kept yet.
			};
			for (int g = 0; g <= 5; g++)
			{
				final AiOutfit.Pick p = classKey < 0 ? null : AiOutfit.pick(bot, curiosity, classKey, g, pre, _owned, wornChest, careerGet, g <= (maxGrade + 1) ? careerSet : none);
				_picks[g] = p;
				_plans[g] = AiOutfit.plan(classKey, role, p, g, pre);
				final AiOutfit.GradePlan gp = classKey < 0 ? null : AiOutfit.gradePlan(classKey, g, pre);
				final Map<Integer, Integer> rank = new HashMap<>();
				if ((gp != null) && (_plans[g] != null))
				{
					final List<Integer> weapons = _plans[g].weapons();
					for (int i = 0; i < weapons.size(); i++)
					{
						rank.putIfAbsent(weapons.get(i), i);
					}
					for (AiOutfit.Variant v : gp.allowed())
					{
						if ((p != null) && v.key().equals(p.armor()))
						{
							_types[g] = v.type();
						}
					}
				}
				_weaponRank.add(Collections.unmodifiableMap(rank));
			}
			_prefs = classKey < 0 ? List.of() : AiOutfit.setPrefs(classKey, pre, careerGet);
			final String type = armorType(maxGrade);
			final Set<Integer> planD = new HashSet<>(); // ADR-0077.
			if (_plans[1] != null)
			{
				planD.addAll(_plans[1].set1());
				planD.addAll(_plans[1].set2());
			}
			_target = AiOutfitFit.target(have.wearable(), worn, type != null ? type : armor, _prefs, maxGrade, AiOutfit.sets(), planD);
		}

		/**
		 * @param classKey AiOutfit.classKey of the bot's chain (-1: no class table - the role's plans, the sets and the piece types still hold)
		 * @param pre the bot has no 2nd profession yet
		 * @param role the role of the profile (the shields, the plans without a class table)
		 * @param armor the role's body armor type (the type when the grade has no chosen variant)
		 * @param have what the bot has ({@link Have})
		 */
		public static Choice of(int classKey, boolean pre, String role, String armor, String bot, double curiosity, int level, Have have, Function<String, String> careerGet, BiConsumer<String, String> careerSet)
		{
			return new Choice(classKey, pre, role, armor, bot, curiosity, level, have, careerGet, careerSet);
		}

		public int classKey()
		{
			return _classKey;
		}

		public boolean pre()
		{
			return _pre;
		}

		/** @return item ids in the bag and worn when the profile was built */
		public Set<Integer> owned()
		{
			return _owned;
		}

		/** @return item ids in the bag (not worn) when the profile was built */
		public List<Integer> bag()
		{
			return _bag;
		}

		/** @return the set ids the bot wants (AiOutfit.setPrefs) */
		public List<Integer> prefs()
		{
			return _prefs;
		}

		/** @return what the bot wears as a whole set when the profile was built (the slots it locks) */
		public Target target()
		{
			return _target;
		}

		/** @return the bot's pick of the grade, or {@code null} (no class table for it) */
		public AiOutfit.Pick pick(int grade)
		{
			return (grade < 0) || (grade > 5) ? null : _picks[grade];
		}

		/** @return the plan of the grade: set 1 - the bot's choice (AiOutfit.plan); no class table - the role's; {@code null} - none */
		public AiData.GearPlan plan(int grade)
		{
			return (grade < 0) || (grade > 5) ? null : _plans[grade];
		}

		/** @return the armor type of the variant the bot picked for the grade, or {@code null} (none picked) */
		public String armorType(int grade)
		{
			return (grade < 0) || (grade > 5) ? null : _types[grade];
		}

		/** @return the place of a weapon (its base id) in the plan of its grade - the bot's pick first; -1 = out of the class list */
		public int weaponRank(int grade, int baseId)
		{
			if ((grade < 0) || (grade > 5))
			{
				return -1;
			}
			final Integer r = _weaponRank.get(grade).get(baseId);
			return r == null ? -1 : r;
		}

		/**
		 * @param sa the special ability of the weapon ({@code null} - none)
		 * @return the bonus of a weapon of the class list over its grade (AiBrain.score), -1 = out of the list
		 */
		public long weaponBonus(int grade, int baseId, String sa)
		{
			final int rank = weaponRank(grade, baseId);
			if (rank < 0)
			{
				return -1;
			}
			final AiOutfit.Pick p = pick(grade);
			final boolean picked = (sa != null) && (p != null) && (p.weapon() == baseId) && !p.sa().isEmpty() && p.sa().equalsIgnoreCase(sa);
			return (LIST_WEAPON_BASE - (Math.min(rank, LIST_PLACES) * LIST_STEP)) + (picked ? SA_PICK_BONUS : 0);
		}

		/** @return {@code true} if the piece belongs to another armor type than the one given (kb "piece_type") */
		public boolean foreign(int itemId, String type)
		{
			return !sameType(AiOutfit.sets().pieceType().get(itemId), type);
		}

		/** @return the special abilities the class table wants on the weapon: the bot's pick first, then its variant's, then the class's */
		public List<String> saList(int grade, int weaponId)
		{
			final AiOutfit.GradePlan gp = _classKey < 0 ? null : AiOutfit.gradePlan(_classKey, grade, _pre);
			if (gp == null)
			{
				return List.of();
			}
			final List<String> out = new ArrayList<>();
			final AiOutfit.Pick p = pick(grade);
			if ((p != null) && (p.weapon() == weaponId) && !p.sa().isEmpty())
			{
				out.add(p.sa());
			}
			AiOutfit.WeaponVariant variant = null;
			for (AiOutfit.WeaponVariant w : gp.weapons())
			{
				if (w.ids().contains(weaponId))
				{
					variant = w;
					break;
				}
			}
			final AiOutfit.ClassPlan cp = AiOutfit.classPlan(_classKey);
			for (String s : variant != null ? AiOutfit.saFor(cp, variant) : cp == null ? List.<String> of() : cp.sa())
			{
				if (!out.contains(s))
				{
					out.add(s);
				}
			}
			return out;
		}

		/** @return the town blacksmith's special ability of the class table for the weapon (the first one there is), or {@code null} */
		public AiData.Bestow saBestow(int grade, int weaponId)
		{
			for (String sa : saList(grade, weaponId))
			{
				for (AiData.Bestow b : AiData.bestowFor(weaponId))
				{
					if (!b.mammon() && b.sa().equalsIgnoreCase(sa))
					{
						return b;
					}
				}
			}
			return null;
		}
	}

	/**
	 * Core 08.12: the jewel bonus of AiBrain.score with a class table - the place of the jewel's group in "jewels_common" of its grade;
	 * an epic - its place in "epic_order" over the flat epic base.
	 * @param epic the jewel is an epic (AiGearGift.EPIC)
	 * @param epicBase the flat epic bonus (AiBrain.EPIC_BONUS)
	 */
	public static long jewelBonus(int itemId, int grade, boolean epic, long epicBase)
	{
		final int rank = AiOutfit.epicRank(itemId);
		if (rank >= 0)
		{
			return epicBase + (Math.min(EPIC_PLACES, AiOutfit.kb().epic().size() - rank) * EPIC_STEP);
		}
		if (epic)
		{
			return epicBase;
		}
		final List<List<Integer>> groups = AiOutfit.kb().jewels().getOrDefault(grade, List.of());
		for (int i = 0; i < groups.size(); i++)
		{
			if (groups.get(i).contains(itemId))
			{
				return Math.max(1, groups.size() - i) * JEWEL_STEP;
			}
		}
		return 0;
	}

	/**
	 * Core 08.12: the planned scores of the slots raised by the better gear the bag already holds (a part of a set not complete yet, a
	 * piece a locked slot keeps out) - the trip does not buy another one for the same slot.
	 * @param planned AiBrain.SLOTS index -> score (changed in place)
	 * @param score item id -> AiBrain.score (0 = no use)
	 * @param slotOf item id -> gear.json slot (null = not gear)
	 */
	public static void raiseByBag(long[] planned, Collection<Integer> bag, IntToLongFunction score, IntFunction<String> slotOf)
	{
		for (int id : bag)
		{
			final String slot = slotOf.apply(id);
			if ((slot == null) || AiBrain.isJewel(slot))
			{
				continue; // Rings and earrings are never locked - the bag's better one is worn at once.
			}
			final int si = AiBrain.worstSlot(slot, planned);
			final long sc = si < 0 ? 0 : score.applyAsLong(id);
			if ((sc > 0) && (sc > planned[si]))
			{
				planned[si] = sc;
			}
		}
	}

	// ---------------------------------------------------------------- the bot's own roll (AiOutfit.pick)

	/**
	 * @param chance the chance of an alternative
	 * @return index 0 (the first) unless the roll falls under the chance; then 1.. with weights 1, 1/2, 1/4...
	 */
	static int roll(int size, double chance, long seed)
	{
		if ((size <= 1) || (unit(seed, 0) >= chance))
		{
			return 0;
		}
		double total = 0;
		for (int i = 1; i < size; i++)
		{
			total += Math.pow(0.5, i - 1);
		}
		double r = unit(seed, 1) * total;
		for (int i = 1; i < size; i++)
		{
			r -= Math.pow(0.5, i - 1);
			if (r < 0)
			{
				return i;
			}
		}
		return size - 1;
	}

	/** A fixed seed of the bot, its class and the grade (String.hashCode is the same on every JVM). */
	static long seed(String botName, int classKey, int grade)
	{
		final long name = botName == null ? 0 : botName.toLowerCase(Locale.ROOT).hashCode();
		return mix((name * 0x9E3779B97F4A7C15L) + (classKey * 1_000_003L) + grade);
	}

	/** @return a number in [0, 1) of the seed and the draw (SplitMix64 finalizer - the same on every JVM) */
	static double unit(long seed, int draw)
	{
		return (mix(seed + ((draw + 1) * 0x9E3779B97F4A7C15L)) >>> 11) * 0x1.0p-53;
	}

	private static long mix(long z)
	{
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	// ---------------------------------------------------------------- reading the KB (AiOutfit.load / parse)

	/** @return the new sections of a parsed kb\class_gear.json; {@link AiOutfit.Kb#EMPTY} if there is no "class_plan" */
	static AiOutfit.Kb parseKb(Object root)
	{
		if (!(AiData.get(root, "class_plan") instanceof Map<?, ?> cmap))
		{
			return AiOutfit.Kb.EMPTY;
		}
		final Map<Integer, SetDef> sets = new LinkedHashMap<>();
		if (AiData.get(root, "sets") instanceof Map<?, ?> smap)
		{
			for (Map.Entry<?, ?> e : smap.entrySet())
			{
				final int id = number(e.getKey());
				if (id <= 0)
				{
					continue;
				}
				final Object s = e.getValue();
				final Map<String, Integer> parts = new LinkedHashMap<>();
				if (AiData.get(s, "parts") instanceof Map<?, ?> pmap)
				{
					for (Map.Entry<?, ?> p : pmap.entrySet())
					{
						final int item = p.getValue() instanceof Double d ? d.intValue() : 0;
						if (item > 0)
						{
							parts.put(String.valueOf(p.getKey()), item);
						}
					}
				}
				sets.put(id, new SetDef(id, AiData.getString(s, "name", "?"), gradeOf(AiData.get(s, "grade")), AiData.getString(s, "type", "").toUpperCase(Locale.ROOT), Collections.unmodifiableMap(parts), AiData.getInt(s, "shield")));
			}
		}
		final Map<Integer, String> pieceType = new LinkedHashMap<>();
		if (AiData.get(root, "piece_type") instanceof Map<?, ?> tmap)
		{
			for (Map.Entry<?, ?> e : tmap.entrySet())
			{
				final int id = number(e.getKey());
				if ((id > 0) && (e.getValue() instanceof String t) && !t.isEmpty())
				{
					pieceType.put(id, t.toUpperCase(Locale.ROOT));
				}
			}
		}
		final Map<Integer, AiOutfit.ClassPlan> plans = new LinkedHashMap<>();
		for (Map.Entry<?, ?> e : cmap.entrySet())
		{
			final int classId = number(e.getKey());
			if (classId < 0)
			{
				continue;
			}
			final Object c = e.getValue();
			final List<AiOutfit.Ls> ls = new ArrayList<>();
			for (Object l : AiData.getList(c, "ls"))
			{
				ls.add(new AiOutfit.Ls(AiData.getString(l, "name", "?"), AiData.getInt(l, "skill")));
			}
			plans.put(classId, new AiOutfit.ClassPlan(classId, AiData.getString(c, "name", "?"), gradePlans(AiData.get(c, "grades")), gradePlans(AiData.get(c, "pre")), strings(AiData.getList(c, "sa")), List.copyOf(ls)));
		}
		final Map<Integer, List<List<Integer>>> jewels = new LinkedHashMap<>();
		if (AiData.get(root, "jewels_common") instanceof Map<?, ?> jmap)
		{
			for (Map.Entry<?, ?> e : jmap.entrySet())
			{
				final List<List<Integer>> groups = new ArrayList<>();
				for (Object g : e.getValue() instanceof List<?> lst ? lst : List.of())
				{
					if (g instanceof List<?> ids)
					{
						groups.add(ints(ids));
					}
				}
				jewels.put(AiData.grade(String.valueOf(e.getKey())), List.copyOf(groups));
			}
		}
		return new AiOutfit.Kb(new Sets(Collections.unmodifiableMap(sets), Collections.unmodifiableMap(pieceType)), Collections.unmodifiableMap(plans), Collections.unmodifiableMap(jewels), ints(AiData.getList(root, "epic_order")));
	}

	private static Map<Integer, AiOutfit.GradePlan> gradePlans(Object node)
	{
		if (!(node instanceof Map<?, ?> gmap))
		{
			return Map.of();
		}
		final Map<Integer, AiOutfit.GradePlan> out = new LinkedHashMap<>();
		for (Map.Entry<?, ?> e : gmap.entrySet())
		{
			final int grade = AiData.grade(String.valueOf(e.getKey()));
			final List<AiOutfit.Variant> armor = new ArrayList<>();
			for (Object a : AiData.getList(e.getValue(), "armor"))
			{
				final Object g = AiData.get(a, "grade");
				armor.add(new AiOutfit.Variant(AiData.getString(a, "name", "?"), AiData.getInt(a, "set"), ints(AiData.getList(a, "parts")), AiData.getString(a, "type", "").toUpperCase(Locale.ROOT), g == null ? grade : gradeOf(g), AiData.getBoolean(a, "off", false)));
			}
			final List<AiOutfit.WeaponVariant> weapons = new ArrayList<>();
			for (Object w : AiData.getList(e.getValue(), "weapons"))
			{
				final List<Integer> ids = ints(AiData.getList(w, "ids"));
				if (!ids.isEmpty())
				{
					weapons.add(new AiOutfit.WeaponVariant(ids, strings(AiData.getList(w, "sa"))));
				}
			}
			out.put(grade, new AiOutfit.GradePlan(List.copyOf(armor), List.copyOf(weapons)));
		}
		return Collections.unmodifiableMap(out);
	}

	private static int gradeOf(Object g)
	{
		return g instanceof Double d ? Math.max(0, Math.min(5, d.intValue())) : AiData.grade(String.valueOf(g));
	}

	private static int number(Object key)
	{
		try
		{
			return Integer.parseInt(String.valueOf(key).trim());
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}

	private static List<Integer> ints(List<?> list)
	{
		final List<Integer> out = new ArrayList<>();
		for (Object o : list)
		{
			if ((o instanceof Double d) && (d.intValue() > 0))
			{
				out.add(d.intValue());
			}
		}
		return List.copyOf(out);
	}

	private static List<String> strings(List<?> list)
	{
		final List<String> out = new ArrayList<>();
		for (Object o : list)
		{
			if ((o instanceof String s) && !s.isBlank())
			{
				out.add(s.trim());
			}
		}
		return List.copyOf(out);
	}
}
