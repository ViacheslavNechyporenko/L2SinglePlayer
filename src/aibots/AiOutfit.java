/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 08.12 (owner quiz 08.12): the gear plan of a class from the class table of kb\class_gear.json ("class_plan", "sets",
 * "piece_type", "jewels_common", "epic_order"). Each grade of a 2nd profession lists armor variants (a set or a group of pieces, "off" -
 * undesirable) and weapon variants with their special abilities; a bot before its 2nd profession takes No grade / D from "pre" of the
 * profession it is heading for. About 30 % of the bots take a variant other than the first: the chance is 0.30 x (0.5 + curiosity), the
 * alternatives weigh half of the one before, "off" is never taken on purpose. The choice is the bot's own (a fixed random of its name,
 * class and grade) and lives in its career map ("outfit.<GRADE>") by ids, not by places in the list; an id gone from the table - chosen
 * anew. A bot that already owns parts of an allowed variant keeps it (the live bots). The model may choose from the code's list once a
 * grade ({@link #options}, {@link #question}, {@link #applyAnswer}); every answer it cannot use leaves the code's choice. A KB without
 * "class_plan" - the old plan of the role (AiData.gearPlan).
 * Logic file: no core calls - the KB (AiData parser), the career map through accessors, AiPersona for the wrapper.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class AiOutfit
{
	private static final Logger LOGGER = Logger.getLogger(AiOutfit.class.getName());

	/** Owner quiz 08.12: the share of the bots taking an alternative at curiosity 0.5 (the chance is this x (0.5 + curiosity)). */
	public static final double ALT_SHARE = 0.30;
	/** The career map key of the choice of a grade: {@value}GRADE (outfit.C). */
	public static final String CAREER_PREFIX = "outfit.";
	/** Most options the model is shown. */
	public static final int MAX_OPTIONS = 4;

	/**
	 * An armor variant of a grade of the class table.
	 * @param set the set id (kb "sets"), 0 = a group of pieces without a set
	 * @param parts the item ids of the variant
	 * @param type HEAVY / LIGHT / MAGIC
	 * @param grade 0 (No grade) .. 5 (S)
	 * @param off undesirable - never chosen on purpose
	 */
	public record Variant(String name, int set, List<Integer> parts, String type, int grade, boolean off)
	{
		/** @return what the career map keeps: the set id, or the cleaned name of a variant without a set */
		public String key()
		{
			return set > 0 ? Integer.toString(set) : clean(name);
		}
	}

	/** A weapon variant: the weapons (alternatives, the table's lead first) and their special abilities (best first). */
	public record WeaponVariant(List<Integer> ids, List<String> sa)
	{
	}

	/** One grade of a class: armor and weapon variants in the table's order. */
	public record GradePlan(List<Variant> armor, List<WeaponVariant> weapons)
	{
		/** @return the armor variants a bot may choose (not "off"), in the table's order */
		public List<Variant> allowed()
		{
			return armor.stream().filter(v -> !v.off()).toList();
		}
	}

	/** A life stone skill of the class's preference list ("ls"); skill 0 = not known. */
	public record Ls(String name, int skill)
	{
	}

	/**
	 * The class table of one 2nd profession.
	 * @param grades grade -> plan
	 * @param pre grade -> plan before the 2nd profession (No grade, D)
	 * @param sa special abilities, best first
	 */
	public record ClassPlan(int classId, String name, Map<Integer, GradePlan> grades, Map<Integer, GradePlan> pre, List<String> sa, List<Ls> ls)
	{
	}

	/** The new sections of kb\class_gear.json. */
	public record Kb(AiOutfitFit.Sets sets, Map<Integer, ClassPlan> plans, Map<Integer, List<List<Integer>>> jewels, List<Integer> epic)
	{
		public static final Kb EMPTY = new Kb(AiOutfitFit.Sets.EMPTY, Map.of(), Map.of(), List.of());
	}

	/**
	 * The choice of a bot for a grade, as kept in its career map.
	 * @param armor {@link Variant#key()} ("" = the grade has no armor variant)
	 * @param weapon the weapon item id (0 = none)
	 * @param sa the special ability wanted on it ("" = none)
	 * @param by "code" or "model"
	 * @param asked the model was asked for this grade (once a grade)
	 */
	public record Pick(int grade, String armor, int weapon, String sa, String by, boolean asked)
	{
		public String encode()
		{
			return "a=" + clean(armor) + ";w=" + weapon + ";sa=" + clean(sa) + ";by=" + by + ";asked=" + (asked ? 1 : 0);
		}

		/** @return the pick of a career value, or {@code null} (none, broken) */
		public static Pick decode(int grade, String value)
		{
			if ((value == null) || value.isBlank())
			{
				return null;
			}
			final Map<String, String> m = new LinkedHashMap<>();
			for (String part : value.split(";"))
			{
				final int eq = part.indexOf('=');
				if (eq > 0)
				{
					m.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
				}
			}
			if (!m.containsKey("a") || !m.containsKey("w"))
			{
				return null;
			}
			try
			{
				return new Pick(grade, m.get("a"), Integer.parseInt(m.get("w")), m.getOrDefault("sa", ""), "model".equals(m.get("by")) ? "model" : "code", "1".equals(m.get("asked")));
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}

		public Pick withAsked()
		{
			return new Pick(grade, armor, weapon, sa, by, true);
		}
	}

	/** One line the model chooses from: the armor variant, the weapon and its special ability, and the words shown. */
	public record Option(String armor, int weapon, String sa, String text)
	{
	}

	private static volatile Kb _kb = Kb.EMPTY;

	private AiOutfit()
	{
	}

	// ---------------------------------------------------------------- loading

	/** @param root the parsed kb\class_gear.json ({@code null} - nothing) */
	public static void load(Object root)
	{
		Kb kb;
		try
		{
			kb = parse(root);
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiOutfit: cannot read the class table of class_gear.json - the role plans are used", e);
			kb = Kb.EMPTY;
		}
		_kb = kb;
		if (!kb.plans().isEmpty())
		{
			LOGGER.info("AiOutfit: class table - " + kb.plans().size() + " classes, " + kb.sets().sets().size() + " sets, " + kb.sets().pieceType().size() + " typed pieces, " + kb.epic().size() + " epics.");
		}
	}

	public static void reset()
	{
		_kb = Kb.EMPTY;
	}

	public static Kb kb()
	{
		return _kb;
	}

	public static AiOutfitFit.Sets sets()
	{
		return _kb.sets();
	}

	/** @return {@code true} if the KB has the class table */
	public static boolean hasPlan()
	{
		return !_kb.plans().isEmpty();
	}

	/** @return the new sections of a parsed kb\class_gear.json; {@link Kb#EMPTY} if there is no "class_plan" */
	public static Kb parse(Object root)
	{
		return AiOutfitFit.parseKb(root);
	}

	/** A value safe for the career map line (no ';' or '='). */
	static String clean(String s)
	{
		return s == null ? "" : s.replace(';', ',').replace('=', '-').trim();
	}

	// ---------------------------------------------------------------- the class and its grade

	/** @return the first class of the chain (the calling first before the 2nd profession, AiSocial.gearChain) that has a class table, or -1 */
	public static int classKey(List<Integer> chain)
	{
		final Map<Integer, ClassPlan> plans = _kb.plans();
		for (int id : chain)
		{
			if (plans.containsKey(id))
			{
				return id;
			}
		}
		return -1;
	}

	public static ClassPlan classPlan(int classKey)
	{
		return _kb.plans().get(classKey);
	}

	/**
	 * @param pre the bot has no 2nd profession yet: No grade / D come from "pre" when it has them
	 * @return the plan of the grade, or {@code null}
	 */
	public static GradePlan gradePlan(int classKey, int grade, boolean pre)
	{
		final ClassPlan cp = classPlan(classKey);
		if (cp == null)
		{
			return null;
		}
		if (pre && (grade <= 1))
		{
			final GradePlan p = cp.pre().get(grade);
			if (p != null)
			{
				return p;
			}
		}
		return cp.grades().get(grade);
	}

	public static String careerKey(int grade)
	{
		return CAREER_PREFIX + AiData.GRADES.get(Math.max(0, Math.min(5, grade)));
	}

	// ---------------------------------------------------------------- the choice

	/**
	 * The bot's choice for a grade: the kept one while its ids are in the table (and it can get them, or owns a part); else a variant the
	 * bot owns parts of (2 or more, or the chest of the variant worn); else the bot's own random among the variants it can get
	 * ({@link #reachable}; none - all allowed). Kept in the career map; a choice made anew is not "asked" - the model may be asked about it.
	 * @param curiosity 0..1 (AiPersona.Traits)
	 * @param owned item ids in the bag and worn
	 * @param wornChest the worn chest, 0 = none
	 * @return the pick, or {@code null} if the class has no plan for the grade
	 */
	public static Pick pick(String botName, double curiosity, int classKey, int grade, boolean pre, Collection<Integer> owned, int wornChest, Function<String, String> careerGet, BiConsumer<String, String> careerSet)
	{
		final GradePlan gp = gradePlan(classKey, grade, pre);
		if (gp == null)
		{
			return null;
		}
		final String key = careerKey(grade);
		final Pick stored = Pick.decode(grade, careerGet.apply(key));
		final Set<Integer> have = new HashSet<>(owned);
		final List<Variant> allowed = gp.allowed();
		final List<Variant> open = openArmor(allowed);
		final List<WeaponVariant> openWeapons = openWeapons(gp.weapons());
		Variant av = stored == null ? null : armorOf(allowed, stored.armor());
		if ((av != null) && !open.contains(av) && partsOf(av).stream().noneMatch(have::contains))
		{
			av = null; // Kept before the bots knew it cannot be got, and nothing of it is owned.
		}
		WeaponVariant wv = stored == null ? null : weaponOf(gp.weapons(), stored.weapon());
		if ((wv != null) && !openWeapons.contains(wv) && !have.contains(stored.weapon()))
		{
			wv = null;
		}
		final boolean armorOk = (av != null) || allowed.isEmpty();
		final boolean weaponOk = (wv != null) || gp.weapons().isEmpty();
		if ((stored != null) && armorOk && weaponOk)
		{
			return stored;
		}
		final long seed = AiOutfitFit.seed(botName, classKey, grade);
		final double chance = altChance(curiosity);
		if ((av == null) && !allowed.isEmpty())
		{
			av = ownedArmor(allowed, have, wornChest);
			if (av == null)
			{
				av = open.get(AiOutfitFit.roll(open.size(), chance, seed ^ 0x41524D4FL));
			}
		}
		int weapon = (stored != null) && (wv != null) ? stored.weapon() : 0;
		if ((wv == null) && !gp.weapons().isEmpty())
		{
			wv = ownedWeapon(gp.weapons(), have);
			if (wv == null)
			{
				wv = openWeapons.get(AiOutfitFit.roll(openWeapons.size(), chance, seed ^ 0x5745415AL));
			}
			weapon = 0;
			for (int id : wv.ids())
			{
				if (have.contains(id))
				{
					weapon = id;
					break;
				}
			}
			if (weapon == 0)
			{
				weapon = wv.ids().stream().filter(AiOutfit::reachable).findFirst().orElse(wv.ids().get(0));
			}
		}
		final List<String> sas = wv == null ? List.of() : saFor(classPlan(classKey), wv);
		final String sa = (stored != null) && (wv != null) && (stored.weapon() == weapon) && !stored.sa().isEmpty() ? stored.sa() : sas.isEmpty() ? "" : sas.get(0);
		final Pick p = new Pick(grade, av == null ? "" : av.key(), weapon, sa, "code", false);
		careerSet.accept(key, p.encode());
		return p;
	}

	/**
	 * Core 08.12: an item a bot can get on its own - the GM shop, a recipe, a coupon, or the recipe of its Sealed piece (a blacksmith
	 * unseals it, AiCraft.sealedOf); not: the Clan Oath sets of the academy, drops only.
	 */
	public static boolean reachable(int itemId)
	{
		final AiData.Gear g = AiData.getGear(itemId);
		if (g == null)
		{
			return false;
		}
		// An NPC merchant counts too: Gloves of Knowledge / Reinforced Leather Boots are not in the GM shop, town armorers sell them.
		if (g.gmShop() || !g.recipes().isEmpty() || (g.coupon() > 0) || !AiKb.sellersOf(itemId).isEmpty())
		{
			return true;
		}
		final AiData.Gear sealed = AiCraft.sealedOf(itemId);
		return (sealed != null) && !sealed.recipes().isEmpty();
	}

	/** @return the allowed variants every part of which the bot can get; none such - all allowed */
	static List<Variant> openArmor(List<Variant> allowed)
	{
		final List<Variant> out = allowed.stream().filter(v -> !partsOf(v).isEmpty() && partsOf(v).stream().allMatch(AiOutfit::reachable)).toList();
		return out.isEmpty() ? allowed : out;
	}

	/** @return the weapon variants with a weapon the bot can get; none such - all */
	static List<WeaponVariant> openWeapons(List<WeaponVariant> weapons)
	{
		final List<WeaponVariant> out = weapons.stream().filter(w -> w.ids().stream().anyMatch(AiOutfit::reachable)).toList();
		return out.isEmpty() ? weapons : out;
	}

	/** @return the chance of an alternative: {@value #ALT_SHARE} x (0.5 + curiosity), curiosity clamped to 0..1 */
	public static double altChance(double curiosity)
	{
		final double c = Double.isNaN(curiosity) ? 0.5 : Math.max(0, Math.min(1, curiosity));
		return ALT_SHARE * (0.5 + c);
	}

	private static Variant armorOf(List<Variant> list, String key)
	{
		return list.stream().filter(v -> v.key().equals(key)).findFirst().orElse(null);
	}

	private static WeaponVariant weaponOf(List<WeaponVariant> list, int itemId)
	{
		return list.stream().filter(w -> w.ids().contains(itemId)).findFirst().orElse(null);
	}

	/** @return the item ids of an armor variant: its parts, else the parts of its set */
	public static List<Integer> partsOf(Variant v)
	{
		if (!v.parts().isEmpty() || (v.set() <= 0))
		{
			return v.parts();
		}
		final AiOutfitFit.SetDef s = _kb.sets().get(v.set());
		return s == null ? List.of() : List.copyOf(s.parts().values());
	}

	private static int chestOf(Variant v)
	{
		final AiOutfitFit.SetDef s = v.set() > 0 ? _kb.sets().get(v.set()) : null;
		return s == null ? 0 : s.chest();
	}

	/** The live bots: the allowed variant with most owned parts (2 or more, or its chest worn); a tie - the table's order. */
	private static Variant ownedArmor(List<Variant> allowed, Set<Integer> have, int wornChest)
	{
		Variant best = null;
		int bestCount = 0;
		for (Variant v : allowed)
		{
			int count = 0;
			for (int id : partsOf(v))
			{
				count += have.contains(id) ? 1 : 0;
			}
			final boolean chest = (wornChest > 0) && (chestOf(v) == wornChest);
			if (((count >= 2) || chest) && (count > bestCount))
			{
				best = v;
				bestCount = count;
			}
		}
		return best;
	}

	private static WeaponVariant ownedWeapon(List<WeaponVariant> weapons, Set<Integer> have)
	{
		return weapons.stream().filter(w -> w.ids().stream().anyMatch(have::contains)).findFirst().orElse(null);
	}

	/** @return the special abilities wanted on the weapon: the variant's in the class's order, then the rest of the variant's; none - the class's */
	public static List<String> saFor(ClassPlan cp, WeaponVariant w)
	{
		final List<String> classSa = cp == null ? List.of() : cp.sa();
		if (w.sa().isEmpty())
		{
			return classSa;
		}
		final Set<String> out = new LinkedHashSet<>();
		for (String s : classSa)
		{
			if (w.sa().contains(s))
			{
				out.add(s);
			}
		}
		out.addAll(w.sa());
		return List.copyOf(out);
	}

	/** @return the life stone skills of the class, best first */
	public static List<Ls> lsOrder(int classKey)
	{
		final ClassPlan cp = classPlan(classKey);
		return cp == null ? List.of() : cp.ls();
	}

	/** @return the place of an epic jewel in "epic_order" (0 = most wanted), -1 = not an epic of the list */
	public static int epicRank(int itemId)
	{
		return _kb.epic().indexOf(itemId);
	}

	/**
	 * @return the set ids the bot wants, for AiOutfitFit.target: per grade (S first) its kept choice, then the allowed variants of the
	 *         table; the "off" ones are not named
	 */
	public static List<Integer> setPrefs(int classKey, boolean pre, Function<String, String> careerGet)
	{
		final Set<Integer> out = new LinkedHashSet<>();
		for (int g = 5; g >= 0; g--)
		{
			final GradePlan gp = gradePlan(classKey, g, pre);
			if (gp == null)
			{
				continue;
			}
			final Pick p = Pick.decode(g, careerGet.apply(careerKey(g)));
			final Variant chosen = p == null ? null : armorOf(gp.allowed(), p.armor());
			if ((chosen != null) && (chosen.set() > 0))
			{
				out.add(chosen.set());
			}
			for (Variant v : gp.allowed())
			{
				if (v.set() > 0)
				{
					out.add(v.set());
				}
			}
		}
		return List.copyOf(out);
	}

	// ---------------------------------------------------------------- the plan

	/** {@link #plan(int, String, Pick, int, boolean)} of a bot with its 2nd profession. */
	public static AiData.GearPlan plan(int classKey, String role, Pick pick, int grade)
	{
		return plan(classKey, role, pick, grade, false);
	}

	/**
	 * The plan of the grade in the old form: set 1 - the bot's choice, set 2 - the next allowed variant; weapons - the chosen variant
	 * (the chosen id first), then the others in the table's order; jewels - "jewels_common"; shields - the role's plan. No class table -
	 * the role's plan (AiData.gearPlan).
	 * @param pick the bot's choice ({@code null} - the table's first)
	 */
	public static AiData.GearPlan plan(int classKey, String role, Pick pick, int grade, boolean pre)
	{
		final GradePlan gp = gradePlan(classKey, grade, pre);
		if (gp == null)
		{
			return AiData.gearPlan(role, grade);
		}
		final List<Variant> allowed = gp.allowed();
		Variant one = pick == null ? null : armorOf(allowed, pick.armor());
		if ((one == null) && !allowed.isEmpty())
		{
			one = allowed.get(0);
		}
		Variant two = null;
		if (one != null)
		{
			// Core 08.12: set 2 - the next variant the bot can get.
			final List<Variant> open = openArmor(allowed);
			final int at = open.indexOf(one);
			for (int i = 1; i <= open.size(); i++)
			{
				final Variant v = open.get(Math.floorMod(at + i, open.size()));
				if (v != one)
				{
					two = v;
					break;
				}
			}
		}
		final Set<Integer> weapons = new LinkedHashSet<>();
		final WeaponVariant chosen = pick == null ? null : weaponOf(gp.weapons(), pick.weapon());
		if (chosen != null)
		{
			weapons.add(pick.weapon());
			weapons.addAll(chosen.ids());
		}
		for (WeaponVariant w : gp.weapons())
		{
			weapons.addAll(w.ids());
		}
		final List<Integer> jewels = new ArrayList<>();
		for (List<Integer> group : _kb.jewels().getOrDefault(grade, List.of()))
		{
			jewels.addAll(group);
		}
		final AiData.GearPlan old = AiData.gearPlan(role, grade);
		return new AiData.GearPlan(List.copyOf(weapons), idSet(one), one == null ? "" : one.name(), idSet(two), two == null ? "" : two.name(), List.copyOf(jewels), old == null ? List.of() : old.shields());
	}

	private static Set<Integer> idSet(Variant v)
	{
		return v == null ? Set.of() : Collections.unmodifiableSet(new LinkedHashSet<>(partsOf(v)));
	}

	// ---------------------------------------------------------------- the model's choice

	/**
	 * The options for the model on reaching a grade: 2-4 kits of the table (the i-th allowed armor with the i-th weapon), the code's
	 * pick among them (it replaces the last one when it is not there).
	 * @param itemName item id -> name (AiData.getGear)
	 * @return the options; fewer than 2 - nothing to ask
	 */
	public static List<Option> options(int classKey, int grade, boolean pre, Pick code, IntFunction<String> itemName)
	{
		final GradePlan gp = gradePlan(classKey, grade, pre);
		if ((gp == null) || (code == null))
		{
			return List.of();
		}
		final ClassPlan cp = classPlan(classKey);
		final List<Variant> armors = openArmor(gp.allowed());
		final List<WeaponVariant> weapons = openWeapons(gp.weapons());
		final int n = Math.min(MAX_OPTIONS, Math.max(armors.size(), weapons.size()));
		final List<Option> out = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			final Variant a = armors.isEmpty() ? null : armors.get(Math.min(i, armors.size() - 1));
			final WeaponVariant w = weapons.isEmpty() ? null : weapons.get(Math.min(i, weapons.size() - 1));
			final List<String> sas = w == null ? List.of() : saFor(cp, w);
			final int weapon = w == null ? 0 : w.ids().stream().filter(AiOutfit::reachable).findFirst().orElse(w.ids().get(0));
			final Option o = option(a, weapon, sas.isEmpty() ? "" : sas.get(0), itemName);
			if (indexOf(out, o.armor(), o.weapon()) < 0)
			{
				out.add(o);
			}
		}
		if (codeIndex(out, code) < 0)
		{
			final Option o = option(armorOf(gp.allowed(), code.armor()), code.weapon(), code.sa(), itemName);
			if (out.size() >= MAX_OPTIONS)
			{
				out.set(out.size() - 1, o);
			}
			else
			{
				out.add(o);
			}
		}
		return out.size() < 2 ? List.of() : List.copyOf(out);
	}

	private static Option option(Variant a, int weapon, String sa, IntFunction<String> itemName)
	{
		final StringBuilder sb = new StringBuilder();
		if (a != null)
		{
			sb.append(a.name()).append(" (").append(typeWord(a.type())).append(", ").append(AiData.GRADES.get(a.grade())).append(')');
		}
		if (weapon > 0)
		{
			final String name = itemName == null ? null : itemName.apply(weapon);
			sb.append(sb.length() > 0 ? "; оружие " : "оружие ").append(name == null ? "#" + weapon : name);
			if (!sa.isEmpty())
			{
				sb.append(" [").append(sa).append(']');
			}
		}
		return new Option(a == null ? "" : a.key(), weapon, sa, sb.toString());
	}

	private static int indexOf(List<Option> options, String armor, int weapon)
	{
		for (int i = 0; i < options.size(); i++)
		{
			if (options.get(i).armor().equals(armor) && (options.get(i).weapon() == weapon))
			{
				return i;
			}
		}
		return -1;
	}

	/** @return the index of the code's pick among the options, or -1 */
	public static int codeIndex(List<Option> options, Pick code)
	{
		return code == null ? -1 : indexOf(options, code.armor(), code.weapon());
	}

	private static String typeWord(String type)
	{
		return switch (type == null ? "" : type)
		{
			case "HEAVY" -> "тяжёлая броня";
			case "LIGHT" -> "лёгкая броня";
			case "MAGIC" -> "роба";
			default -> "броня";
		};
	}

	/** @return the bot's traits in a few words for the question */
	static String traitsText(AiPersona.Traits t)
	{
		if (t == null)
		{
			return "обычный";
		}
		final List<String> words = new ArrayList<>();
		words.add(t.curiosity() >= 0.65 ? "любопытный, любит пробовать новое" : t.curiosity() <= 0.35 ? "консервативный, держится проверенного" : "в меру любопытный");
		words.add(t.aggression() >= 0.65 ? "агрессивный" : t.aggression() <= 0.35 ? "спокойный" : "сдержанный");
		words.add(t.bravery() >= 0.65 ? "смелый" : t.bravery() <= 0.35 ? "осторожный" : "рассудительный");
		words.add(t.greed() >= 0.65 ? "прижимистый" : t.greed() <= 0.35 ? "не считает деньги" : "бережливый");
		return String.join(", ", words);
	}

	/** The system line of the question. */
	public static final String SYSTEM = "Ты — персонаж Lineage 2 Interlude и выбираешь, какой комплект собирать на новом грейде. Выбирай только из предложенных номеров, по своему характеру.";

	/** @return the JSON schema of the answer: {"choice": 1..n} */
	public static String schema(int n)
	{
		return "{\"type\":\"object\",\"properties\":{\"choice\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + n + "}},\"required\":[\"choice\"]}";
	}

	/** @return the question for the model: class, level, grade, traits and "N) set; weapon [SA]" */
	public static String question(String className, int level, int grade, String traits, List<Option> options)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("Ты — ").append(className).append(", уровень ").append(level).append(". Ты переходишь на ").append(AiData.GRADES.get(Math.max(0, Math.min(5, grade)))).append("-грейд и решаешь, какой комплект собирать.\n");
		sb.append("Твой характер: ").append(traits == null || traits.isBlank() ? "обычный" : traits).append(".\n");
		sb.append("Варианты:\n");
		for (int i = 0; i < options.size(); i++)
		{
			sb.append(i + 1).append(") ").append(options.get(i).text()).append('\n');
		}
		sb.append("Ответь JSON: choice — номер варианта от 1 до ").append(options.size()).append('.');
		return sb.toString();
	}

	/**
	 * Applies the model's answer. No answer ({@code null}) - nothing changes (it may be asked again). Any answer marks the grade as
	 * asked; a number out of the list, a non-number, or an answer after the first part of the pick was bought / worn ({@code committed})
	 * keeps the code's choice.
	 * @param answer the parsed JSON ({"choice": n}), a number, or a string of digits
	 * @return the pick now kept
	 */
	public static Pick applyAnswer(Object answer, List<Option> options, Pick current, boolean committed, BiConsumer<String, String> careerSet)
	{
		if ((answer == null) || (current == null))
		{
			return current;
		}
		final int n = choiceOf(answer);
		Pick p = current.withAsked();
		if (!committed && (n >= 1) && (n <= options.size()))
		{
			final Option o = options.get(n - 1);
			p = new Pick(current.grade(), o.armor(), o.weapon(), o.sa(), "model", true);
		}
		careerSet.accept(careerKey(p.grade()), p.encode());
		return p;
	}

	/** @return the number of an answer, -1 if it has none */
	static int choiceOf(Object answer)
	{
		final Object v = answer instanceof Map<?, ?> ? AiData.get(answer, "choice") : answer;
		if (v instanceof Double d)
		{
			return (d == Math.rint(d)) && (Math.abs(d) < 1_000) ? d.intValue() : -1;
		}
		if ((v instanceof Integer) || (v instanceof Long))
		{
			return ((Number) v).intValue();
		}
		if ((v instanceof String s) && s.trim().matches("\\d{1,3}"))
		{
			return Integer.parseInt(s.trim());
		}
		return -1;
	}

	/** @return {@code true} if the bot owns a part of the picked armor variant or the picked weapon (a late answer is not applied) */
	public static boolean committed(int classKey, int grade, boolean pre, Pick pick, Collection<Integer> owned)
	{
		final GradePlan gp = gradePlan(classKey, grade, pre);
		if ((gp == null) || (pick == null))
		{
			return false;
		}
		if ((pick.weapon() > 0) && owned.contains(pick.weapon()))
		{
			return true;
		}
		final Variant v = armorOf(gp.allowed(), pick.armor());
		if (v != null)
		{
			for (int id : partsOf(v))
			{
				if (owned.contains(id))
				{
					return true;
				}
			}
		}
		return false;
	}
}
