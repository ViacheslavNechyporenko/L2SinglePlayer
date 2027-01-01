package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * ADR-0101 harness (owner quiz 23.12: the guards' healers first, then the most dangerous by damage, a respawned guard at once; "target
 * held, no hit" fixed): the order of the guards on synthetic roles, the raid curse, the respawn diff, the "no hit" rule on the samples of
 * the run 22.12, the roles of real raid guards from the datapack (npcs + skills XML, the effect handlers for the magic effect types), the
 * wiring by the text of src/aibots with corruptions. No game, no database.
 * Args: the project root, the folder of the module sources (a copy), server/game/data/stats, the effect handlers folder.
 */
public final class RaidGuardsTest
{
	private static int _ok;
	private static int _bad;

	private static void check(String name, boolean ok)
	{
		if (ok)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("  FAIL " + name);
		}
	}

	private static AiRaidGuards.Guard<String> g(String name, AiRaidGuards.Kind kind, double danger, double hp, boolean curses)
	{
		return new AiRaidGuards.Guard<>(name, kind, danger, hp, curses);
	}

	public static void main(String[] args) throws Exception
	{
		final String srcDir = args.length > 1 ? args[1] : "src/aibots";
		final String statsDir = args.length > 2 ? args[2] : "server/game/data/stats";
		final String effectsDir = args.length > 3 ? args[3] : "server/game/data/scripts/handlers/skill/effects";
		order();
		roles();
		stuck();
		respawn();
		datapack(statsDir, effectsDir);
		wiring(srcDir);
		System.out.println(_bad == 0 ? "RAID GUARDS TEST ALL OK (" + _ok + ")" : "RAID GUARDS TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
		System.exit(_bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the order on synthetic roles

	private static void order()
	{
		final AiRaidGuards.Kind H = AiRaidGuards.Kind.HEALER;
		final AiRaidGuards.Kind C = AiRaidGuards.Kind.CASTER;
		final AiRaidGuards.Kind G = AiRaidGuards.Kind.GUARD;
		check("order: a weak healer before a strong caster and a strong guard", AiRaidGuards.order(List.of(g("guard", G, 900, 100, false), g("mage", C, 800, 100, false), g("healer", H, 10, 9000, false))).equals(List.of("healer", "guard", "mage")));
		check("order: a caster more dangerous than the guard goes first", AiRaidGuards.order(List.of(g("guard", G, 500, 100, false), g("mage", C, 800, 5000, false))).equals(List.of("mage", "guard")));
		check("order: a guard more dangerous than the caster goes first", AiRaidGuards.order(List.of(g("mage", C, 300, 100, false), g("guard", G, 800, 5000, false))).equals(List.of("guard", "mage")));
		check("order: equal danger - the weaker HP first", AiRaidGuards.order(List.of(g("full", G, 500, 4991, false), g("hurt", G, 500, 1200, false))).equals(List.of("hurt", "full")));
		check("order: two healers - the weaker first", AiRaidGuards.order(List.of(g("h1", H, 100, 9983, false), g("h2", H, 100, 300, false), g("x", G, 999, 1, false))).equals(List.of("h2", "h1", "x")));
		check("order: two healers, different danger - the more dangerous first", AiRaidGuards.order(List.of(g("h1", H, 100, 10, false), g("h2", H, 200, 9000, false))).equals(List.of("h2", "h1")));
		check("order: a cursing healer is skipped", AiRaidGuards.order(List.of(g("healer", H, 10, 10, true), g("guard", G, 500, 100, false))).equals(List.of("guard")));
		check("order: all cursing - nothing (the boss stays)", AiRaidGuards.order(List.of(g("a", H, 10, 10, true), g("b", G, 500, 100, true))).isEmpty());
		check("order: no guards - nothing", AiRaidGuards.order(new ArrayList<AiRaidGuards.Guard<String>>()).isEmpty());
		check("curse: 42 at a guard of 33 - petrified (the run 22.12)", AiRaidGuards.curses(42, 33));
		check("curse: 41 at 33 - no", !AiRaidGuards.curses(41, 33));
		// ADR-0118 (run 25.12): the roster by the lowest guard, not by the boss.
		check("roster: Soul Scavenger 25 with guards of 24 - counted from 24", AiRaidGuards.curseLevel(25, List.of(24, 24)) == 24);
		check("roster: Faedor 33 (603 casts, 3 with mana) does not go to it", AiRaidGuards.curses(33, AiRaidGuards.curseLevel(25, List.of(24, 24))));
		check("roster: a 32 goes", !AiRaidGuards.curses(32, AiRaidGuards.curseLevel(25, List.of(24, 24))));
		check("roster: Fenril 38 does not go to the Basilisk 30 (guards 29)", AiRaidGuards.curses(38, AiRaidGuards.curseLevel(30, List.of(29))));
		check("roster: no guards - the boss's own level", AiRaidGuards.curseLevel(28, List.of()) == 28);
		check("roster: stronger guards do not raise it", AiRaidGuards.curseLevel(28, List.of(30)) == 28);
		check("mana: a healer of 89 % sits, of 90 % does not, in a fight never", AiRaidReview.rests(89, 100, false) && !AiRaidReview.rests(90, 100, false) && !AiRaidReview.rests(10, 100, true));
		check("curse: 42 at the boss of 34 - no (boss + 8 is the roster's limit)", !AiRaidGuards.curses(42, 34));
		check("curse: the gap is the raid's own", AiRaid.CURSE_GAP == 8);
	}

	// ---------------------------------------------------------------- kinds and the danger numbers

	private static void roles()
	{
		check("kind: a heal of another makes a healer whatever else", AiRaidGuards.kind(true, true, true) == AiRaidGuards.Kind.HEALER);
		check("kind: a magic attack - caster", AiRaidGuards.kind(false, true, false) == AiRaidGuards.Kind.CASTER);
		check("kind: a ranged attack - caster", AiRaidGuards.kind(false, false, true) == AiRaidGuards.Kind.CASTER);
		check("kind: the rest - guard", AiRaidGuards.kind(false, false, false) == AiRaidGuards.Kind.GUARD);
		check("heal: a heal over time of another heals (Chant of Life)", AiRaidGuards.healsOthers("HealOverTime", false));
		check("heal: a heal of itself only does not", !AiRaidGuards.healsOthers("Heal", true));
		check("heal: mana and CP heals do not", !AiRaidGuards.healsOthers("ManaHealOverTime", false) && !AiRaidGuards.healsOthers("CpHeal", false));
		check("physical: 70 * P.Atk * P.Atk.Spd / 500", Math.abs(AiRaidGuards.physical(281, 253) - ((70.0 * 281 * 253) / 500)) < 1e-9);
		check("physical: nothing negative", AiRaidGuards.physical(-5, 253) == 0);
		check("magical: 91 * power * sqrt(M.Atk) over the cast time", Math.abs(AiRaidGuards.magical(31, 25, 2500, 0, 333) - ((91.0 * 31 * 5) / 2.5)) < 1e-9);
		check("magical: the reuse when longer than the cast", Math.abs(AiRaidGuards.magical(31, 25, 2500, 8000, 333) - ((91.0 * 31 * 5) / 8.0)) < 1e-9);
		check("magical: a faster caster casts more", AiRaidGuards.magical(31, 25, 2500, 0, 666) > AiRaidGuards.magical(31, 25, 2500, 0, 333));
		check("magical: no cast shorter than half a second", Math.abs(AiRaidGuards.magical(10, 100, 0, 0, 333) - ((91.0 * 10 * 10) / AiRaidGuards.MIN_CAST_S)) < 1e-9);
		check("danger: the stronger of the two", (AiRaidGuards.danger(10, 20) == 20) && (AiRaidGuards.danger(30, 20) == 30));
	}

	// ---------------------------------------------------------------- "target held, no hit"

	private static void stuck()
	{
		check("no hit: idle, no cast, no blow, no step, not held", AiRaidGuards.noHit(true, false, false, false, false));
		check("no hit: casting is a hit", !AiRaidGuards.noHit(true, true, false, false, false));
		check("no hit: attacking is a hit", !AiRaidGuards.noHit(true, false, true, false, false));
		check("no hit: walking to the target is not stuck", !AiRaidGuards.noHit(true, false, false, true, false));
		check("no hit: petrified (the raid curse) waits - not stuck", !AiRaidGuards.noHit(true, false, false, false, true));
		check("no hit: another intention (CAST, ATTACK) is not stuck", !AiRaidGuards.noHit(false, false, false, false, false));
		final long t0 = 1_000_000_000L;
		// The run 22.12 (Quadrin after the curse, 22:37:34 on): every 3 s look idle, not held - one fresh start after 6 s, the next one not
		// before 20 s.
		long since = 0;
		long redo = 0;
		int redos = 0;
		final List<Long> at = new ArrayList<>();
		for (long t = t0; t <= (t0 + 30_000); t += 3000)
		{
			since = AiRaidGuards.since(since, AiRaidGuards.noHit(true, false, false, false, false), t);
			if (AiRaidGuards.due(since, redo, t))
			{
				redos++;
				at.add(t - t0);
				since = 0;
				redo = t;
			}
		}
		check("stuck: the first fresh start at the third look (6 s)", !at.isEmpty() && (at.get(0) == 6000));
		check("stuck: the next fresh start only 20 s later", (at.size() >= 2) && ((at.get(1) - at.get(0)) >= AiRaidGuards.REDO_GAP_MS));
		check("stuck: two fresh starts in 30 s, not ten", redos == 2);
		// A caster that casts every other look is never "stuck".
		since = 0;
		redo = 0;
		boolean jerked = false;
		for (int i = 0; i <= 20; i++)
		{
			final long t = t0 + (i * 3000L);
			since = AiRaidGuards.since(since, AiRaidGuards.noHit(true, (i % 2) == 0, false, false, false), t);
			jerked |= AiRaidGuards.due(since, redo, t);
		}
		check("stuck: a caster casting every other look is not jerked", !jerked);
		// Petrified the whole time - never.
		since = 0;
		boolean petrified = false;
		for (int i = 0; i <= 40; i++)
		{
			final long t = t0 + (i * 3000L);
			since = AiRaidGuards.since(since, AiRaidGuards.noHit(true, false, false, false, true), t);
			petrified |= AiRaidGuards.due(since, 0, t);
		}
		check("stuck: petrified for 2 minutes - no fresh start (nothing would help)", !petrified);
		check("stuck: not due at 3 s", !AiRaidGuards.due(t0, 0, t0 + 3000));
		check("stuck: due at 6 s", AiRaidGuards.due(t0, 0, t0 + 6000));
		check("stuck: not due 10 s after the last fresh start", !AiRaidGuards.due(t0, t0 + 6000, t0 + 16_000));
		check("stuck: since keeps the first moment", AiRaidGuards.since(t0, true, t0 + 3000) == t0);
		check("stuck: a hit resets", AiRaidGuards.since(t0, false, t0 + 3000) == 0);
		check("switch: off the boss at once", AiRaidGuards.switchNow(true, false, t0, t0 + 1));
		check("switch: off a cursing guard at once", AiRaidGuards.switchNow(false, true, t0, t0 + 1));
		check("switch: guard to guard not within 6 s", !AiRaidGuards.switchNow(false, false, t0, t0 + 3000));
		check("switch: guard to guard after 6 s", AiRaidGuards.switchNow(false, false, t0, t0 + AiRaidGuards.SWITCH_GAP_MS));
		check("the pulse is the bot's fast tick (600 ms)", AiRaidGuards.PULSE_MS == 600);
	}

	// ---------------------------------------------------------------- the respawn

	private static void respawn()
	{
		check("fresh: nothing before the first look", AiRaidGuards.fresh(null, Set.of(1, 2)).isEmpty());
		check("fresh: a new guard", AiRaidGuards.fresh(Set.of(1, 2), Set.of(1, 2, 3)).equals(Set.of(3)));
		check("fresh: a dead guard is not fresh", AiRaidGuards.fresh(Set.of(1, 2), Set.of(2)).isEmpty());
		check("fresh: the same guard back after its death (same object id)", AiRaidGuards.fresh(Set.of(2), Set.of(1, 2)).equals(Set.of(1)));
		check("fresh: nothing changed", AiRaidGuards.fresh(Set.of(1, 2), Set.of(2, 1)).isEmpty());
		// The choice after a respawn: the member hits the boss (no guard alive); a healer and a guard come back - the healer, at once.
		final List<AiRaidGuards.Guard<String>> back = List.of(g("Shadow", AiRaidGuards.Kind.GUARD, 9958, 4991, false), g("Silhouette", AiRaidGuards.Kind.HEALER, 9958, 9983, false));
		final List<String> order = AiRaidGuards.order(back);
		check("respawn: the healer first", !order.isEmpty() && order.get(0).equals("Silhouette"));
		check("respawn: off the boss in the same pulse", AiRaidGuards.switchNow(true, false, System.currentTimeMillis(), System.currentTimeMillis()));
		final List<AiRaidGuards.Guard<String>> cursed = List.of(g("Shadow", AiRaidGuards.Kind.GUARD, 9958, 4991, AiRaidGuards.curses(42, 33)), g("Silhouette", AiRaidGuards.Kind.HEALER, 9958, 9983, AiRaidGuards.curses(42, 33)));
		check("respawn: a 42 keeps the boss of 34 - its 33 guards would petrify him", AiRaidGuards.order(cursed).isEmpty());
	}

	// ---------------------------------------------------------------- the datapack

	private record Sk(String operate, String target, int hitTime, int reuse, double power, List<String> effects)
	{
	}

	private static void datapack(String statsDir, String effectsDir) throws Exception
	{
		final File npcs = new File(statsDir, "npcs");
		final File skills = new File(statsDir, "skills");
		final File handlers = new File(effectsDir);
		if (!npcs.isDirectory() || !skills.isDirectory() || !handlers.isDirectory())
		{
			check("datapack: npcs, skills and the effect handlers are found (" + statsDir + ", " + effectsDir + ")", false);
			return;
		}
		// The magic effect types by the handlers: the names whose getEffectType is MAGICAL_ATTACK / HP_DRAIN / DEATH_LINK (the module asks
		// Skill#hasEffectType with these three).
		final Set<String> magicEffects = new HashSet<>();
		for (File f : handlers.listFiles((d, n) -> n.endsWith(".java")))
		{
			final String text = Files.readString(f.toPath(), StandardCharsets.UTF_8);
			if (text.contains("return EffectType.MAGICAL_ATTACK;") || text.contains("return EffectType.HP_DRAIN;") || text.contains("return EffectType.DEATH_LINK;"))
			{
				magicEffects.add(f.getName().replace(".java", ""));
			}
		}
		check("datapack: MagicalDamage and HpDrain are magic attacks", magicEffects.contains("MagicalDamage") && magicEffects.contains("HpDrain"));
		for (String h : AiRaidGuards.HEAL_EFFECTS)
		{
			check("datapack: the heal effect " + h + " has a handler", new File(handlers, h + ".java").isFile());
		}
		check("datapack: HealOverTime has no EffectType of its own (why the names decide)", !Files.readString(new File(handlers, "HealOverTime.java").toPath(), StandardCharsets.UTF_8).contains("getEffectType"));
		final Map<Integer, Element> npc = new HashMap<>();
		final File npcFile = new File(npcs, "25000-25099.xml");
		for (Element e : children(parse(npcFile).getDocumentElement(), "npc"))
		{
			npc.put(Integer.parseInt(e.getAttribute("id")), e);
		}
		// Boss -> expected kind of each guard id.
		final Map<Integer, Map<Integer, AiRaidGuards.Kind>> expect = new LinkedHashMap<>();
		expect.put(25020, Map.of(25021, AiRaidGuards.Kind.HEALER, 25022, AiRaidGuards.Kind.GUARD)); // Breka Warlock Pastu: Silhouette (Chant of Life), Shadow.
		expect.put(25007, Map.of(25008, AiRaidGuards.Kind.HEALER, 25009, AiRaidGuards.Kind.GUARD)); // Retreat Spider Cletu: Retainer (BOSS Heal), Pawn.
		expect.put(25001, Map.of(25002, AiRaidGuards.Kind.CASTER, 25003, AiRaidGuards.Kind.GUARD)); // Greyclaw Kutus: Guard (Windstrike), Pawn.
		expect.put(25004, Map.of(25005, AiRaidGuards.Kind.CASTER, 25006, AiRaidGuards.Kind.GUARD)); // Turek Mercenary Captain: Archer (bow 1100), Warrior.
		expect.put(25032, Map.of(25033, AiRaidGuards.Kind.CASTER, 25034, AiRaidGuards.Kind.GUARD)); // Eva's Guardian Millenu: Shaman (Life Drain), Warrior.
		final Map<Integer, Map<Integer, Sk>> skillCache = new HashMap<>();
		for (Map.Entry<Integer, Map<Integer, AiRaidGuards.Kind>> b : expect.entrySet())
		{
			final Element boss = npc.get(b.getKey());
			if (boss == null)
			{
				check("datapack: boss " + b.getKey() + " is in the npcs file", false);
				continue;
			}
			final int bossLevel = Integer.parseInt(boss.getAttribute("level"));
			final Set<Integer> minionIds = new HashSet<>();
			for (Element m : descendants(boss, "minions"))
			{
				for (Element n : children(m, "npc"))
				{
					minionIds.add(Integer.parseInt(n.getAttribute("id")));
				}
			}
			check("datapack: the guards of " + boss.getAttribute("name") + " are " + b.getValue().keySet(), minionIds.equals(b.getValue().keySet()));
			final List<AiRaidGuards.Guard<Integer>> guards = new ArrayList<>();
			for (int id : minionIds)
			{
				final Element m = npc.get(id);
				if (m == null)
				{
					check("datapack: guard " + id + " is in the npcs file", false);
					continue;
				}
				final Element attack = first(m, "attack");
				final int pAtk = (int) Double.parseDouble(attack.getAttribute("physical"));
				final int mAtk = (int) Double.parseDouble(attack.getAttribute("magical"));
				final int pAtkSpd = Integer.parseInt(attack.getAttribute("attackSpeed"));
				final int range = Integer.parseInt(attack.getAttribute("range"));
				boolean heals = false;
				boolean magic = false;
				double bestMagic = 0;
				for (Element s : children(first(m, "skillList"), "skill"))
				{
					final Sk sk = skill(skills, skillCache, Integer.parseInt(s.getAttribute("id")), Integer.parseInt(s.getAttribute("level")));
					if ((sk == null) || sk.operate().startsWith("P"))
					{
						continue;
					}
					for (String e : sk.effects())
					{
						heals |= AiRaidGuards.healsOthers(e, "SELF".equals(sk.target()));
						if (magicEffects.contains(e))
						{
							magic = true;
							bestMagic = Math.max(bestMagic, AiRaidGuards.magical(sk.power(), mAtk, sk.hitTime(), sk.reuse(), 333));
						}
					}
				}
				final AiRaidGuards.Kind kind = AiRaidGuards.kind(heals, magic, range > AiRaidGuards.RANGED);
				final double danger = AiRaidGuards.danger(AiRaidGuards.physical(pAtk, pAtkSpd), bestMagic);
				check("datapack: " + m.getAttribute("name") + " (" + id + ") is " + b.getValue().get(id) + " (got " + kind + ", danger " + Math.round(danger) + ")", kind == b.getValue().get(id));
				guards.add(new AiRaidGuards.Guard<>(id, kind, danger, Double.parseDouble(first(m, "vitals").getAttribute("hp")), false));
				final int guardLevel = Integer.parseInt(m.getAttribute("level"));
				check("datapack: a member at the roster's limit is not cursed by " + m.getAttribute("name"), !AiRaidGuards.curses(AiRaidGuards.curseLevel(bossLevel, List.of(guardLevel)) + AiRaid.CURSE_GAP, guardLevel));
				check("datapack: a member at the boss's limit (" + (bossLevel + AiRaid.CURSE_GAP) + ") is cursed by " + m.getAttribute("name") + " Lv" + guardLevel + " exactly when 9+ below", AiRaidGuards.curses(bossLevel + AiRaid.CURSE_GAP, guardLevel) == ((bossLevel + AiRaid.CURSE_GAP) > (guardLevel + 8)));
			}
			final List<Integer> order = AiRaidGuards.order(guards);
			final boolean hasHealer = b.getValue().containsValue(AiRaidGuards.Kind.HEALER);
			if (hasHealer)
			{
				check("datapack: the healer of " + boss.getAttribute("name") + " is hit first", !order.isEmpty() && (b.getValue().get(order.get(0)) == AiRaidGuards.Kind.HEALER));
			}
			else
			{
				// The most dangerous; of equal danger (Turek's Archer and Warrior: the same P.Atk and speed) - the lower HP (the task's tie rule).
				double top = -1;
				double topHp = Double.MAX_VALUE;
				int topId = -1;
				for (AiRaidGuards.Guard<Integer> gu : guards)
				{
					if ((gu.danger() > top) || ((gu.danger() == top) && (gu.hp() < topHp)))
					{
						top = gu.danger();
						topHp = gu.hp();
						topId = gu.ref();
					}
				}
				check("datapack: the most dangerous guard of " + boss.getAttribute("name") + " is hit first (" + topId + ")", !order.isEmpty() && (order.get(0) == topId));
			}
		}
		final Element shadow = npc.get(25022);
		check("datapack: Pastu's Shadow is 33, Pastu 34 - the 42s of the run were cursed by the Shadow, not by Pastu", (shadow != null) && "33".equals(shadow.getAttribute("level")) && "34".equals(npc.get(25020).getAttribute("level")) && AiRaidGuards.curses(42, 33) && !AiRaidGuards.curses(42, 34));
	}

	/** One skill level from the skills XML (the file by the id's hundred), the tables resolved; {@code null} - not found. */
	private static Sk skill(File dir, Map<Integer, Map<Integer, Sk>> cache, int id, int level) throws Exception
	{
		final int from = (id / 100) * 100;
		final File f = new File(dir, String.format("%05d-%05d.xml", from, from + 99));
		final Map<Integer, Sk> byLevel = cache.computeIfAbsent(id, k -> new HashMap<>());
		if (byLevel.containsKey(level))
		{
			return byLevel.get(level);
		}
		if (!f.isFile())
		{
			return null;
		}
		for (Element s : children(parse(f).getDocumentElement(), "skill"))
		{
			if (Integer.parseInt(s.getAttribute("id")) != id)
			{
				continue;
			}
			final Map<String, String[]> tables = new HashMap<>();
			for (Element t : children(s, "table"))
			{
				tables.put(t.getAttribute("name"), t.getTextContent().trim().split("\\s+"));
			}
			final List<String> effects = new ArrayList<>();
			final Element fx = first(s, "effects");
			if (fx != null)
			{
				for (Element e : children(fx, "effect"))
				{
					effects.add(e.getAttribute("name"));
				}
			}
			final Sk sk = new Sk(value(s, "operateType", tables, level, "A1"), value(s, "targetType", tables, level, "ONE"), (int) Double.parseDouble(value(s, "hitTime", tables, level, "0")), (int) Double.parseDouble(value(s, "reuseDelay", tables, level, "0")), Double.parseDouble(value(s, "power", tables, level, "0")), effects);
			byLevel.put(level, sk);
			return sk;
		}
		return null;
	}

	/** A direct child value of a skill, a "#table" resolved by the level (the last one past its end). */
	private static String value(Element skill, String tag, Map<String, String[]> tables, int level, String none)
	{
		for (Element c : children(skill, tag))
		{
			final String v = c.getTextContent().trim();
			if (v.startsWith("#"))
			{
				final String[] t = tables.get(v);
				return t == null ? none : t[Math.min(level, t.length) - 1];
			}
			return v;
		}
		return none;
	}

	private static Document parse(File f) throws Exception
	{
		final DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
		dbf.setNamespaceAware(false);
		dbf.setValidating(false);
		dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
		return dbf.newDocumentBuilder().parse(f);
	}

	private static List<Element> children(Element parent, String tag)
	{
		final List<Element> out = new ArrayList<>();
		if (parent == null)
		{
			return out;
		}
		for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling())
		{
			if ((n instanceof Element e) && e.getTagName().equals(tag))
			{
				out.add(e);
			}
		}
		return out;
	}

	private static List<Element> descendants(Element parent, String tag)
	{
		final List<Element> out = new ArrayList<>();
		final NodeList list = parent.getElementsByTagName(tag);
		for (int i = 0; i < list.getLength(); i++)
		{
			out.add((Element) list.item(i));
		}
		return out;
	}

	private static Element first(Element parent, String tag)
	{
		final List<Element> list = descendants(parent, tag);
		return list.isEmpty() ? null : list.get(0);
	}

	// ---------------------------------------------------------------- the wiring by the text, with corruptions

	private static void wiring(String dir) throws Exception
	{
		final String raid = read(dir, "AiRaid.java");
		final String guards = read(dir, "AiRaidGuards.java");
		final Map<String, Predicate<String>> raidRules = new LinkedHashMap<>();
		raidRules.put("firstTarget: the guards by AiRaidGuards (minion list + the guards round the boss), no 'weakest'", t ->
		{
			final String b = body(t, "private static Creature firstTarget(");
			return b.contains("AiRaidGuards.minions(boss)") && b.contains("m.getLeader() == boss") && b.contains("AiRaidGuards.pick(me, guards)") && b.contains("AiRaidGuards.watch(r, boss)") && !b.contains("weakest");
		});
		raidRules.put("firstTarget: not on an epic, not for the tank / healer / buffer, the plan's boss-first kept", t -> body(t, "private static Creature firstTarget(").contains("if ((r.epicId == 0) && (role != Role.TANK) && (role != Role.HEALER) && (role != Role.BUFFER) && !AiRaidReview.plan(r.clanId, r.bossId).bossFirst())"));
		raidRules.put("fight: the target by raidTarget", t -> body(t, "private static void fight(AiBot bot, Player me, Raid r, Role role)").contains("final Creature target = raidTarget(bot, me, boss, r, role);"));
		raidRules.put("raidTarget: the agent's focus unless it curses, else firstTarget", t ->
		{
			final String b = body(t, "private static Creature raidTarget(");
			return b.contains("AiAgentRaid.focus(r, boss)") && b.contains("!AiRaidGuards.curses(me, named)") && b.contains("firstTarget(bot, me, boss, r, role)");
		});
		raidRules.put("inFight: the damage dealers keep the order while AiCombat fights", t -> body(t, "static void inFight(AiBot bot, Player me)").contains("keepTarget(bot, me, r, boss, role);") && body(t, "static void inFight(AiBot bot, Player me)").contains("((role == Role.DD) || (role == Role.DESTROYER)) && !isBishop(me)"));
		raidRules.put("keepTarget: only the boss or its guard, not re-targeted on an epic, the switch gapped, the fresh start after abandon", t ->
		{
			final String b = body(t, "private static void keepTarget(");
			final int ab = b.indexOf("bot.getCombat().abandon(");
			final int en = b.lastIndexOf("bot.getCombat().engage(target, \"рейд: снова бьёт ");
			return b.contains("bot.getCombat().enemy()") && b.contains("final Creature target = r.epicId == 0 ? raidTarget(bot, me, boss, r, role) : enemy;") && b.contains("(enemy != boss) && !((enemy instanceof Monster m) && (m.getLeader() == boss))") && b.contains("AiRaidGuards.turn(bot.getName(), enemy == boss, cursed, now)") && b.contains("AiRaidGuards.stuck(bot.getName(), me, now)") && (ab > 0) && (en > ab);
		});
		raidRules.put("guardsUp: the respawn turns only damage dealers on the boss, in FIGHT, not on an epic", t ->
		{
			final String b = body(t, "static void guardsUp(Raid r, Npc boss)");
			return b.contains("(r.phase != Phase.FIGHT) || (r.epicId != 0)") && b.contains("(e.getValue() != Role.DD) && (e.getValue() != Role.DESTROYER)") && b.contains("(b.getCombat().enemy() != boss)") && b.contains("AiRaidGuards.turn(b.getName(), true, false,");
		});
		// ADR-0118.
		raidRules.put("fits: the curse by the lowest guard", t -> body(t, "static boolean fits(Player p, Role role, int bossLevel, int curseLevel, int bossId)").contains("!AiRaidGuards.curses(p.getLevel(), curseLevel)") && body(t, "static boolean fits(Player p, Role role, int bossLevel, int curseLevel)").contains("return fits(p, role, bossLevel, curseLevel, 0);") && t.contains("this.curseLevel = epicId > 0 ? boss.getLevel() : AiRaidGuards.curseLevel(boss);") && (t.split("compose\\((rest|mixed), boss\\.getId\\(\\), boss\\.getLevel\\(\\), r\\.curseLevel, ", -1).length == 4)); // ADR-1011: the third place - one more squad by the estimate of the kill.
		raidRules.put("tank and healer: whom the boss hits - only by victimOf", t -> body(t, "private static void tank(").contains("bossTarget = AiBot.victimOf(boss);") && body(t, "private static void heal(").contains("onMe = AiBot.victimOf(boss) == me;") && !t.contains("boss.getTarget()"));
		raidRules.put("heal: a healer that is whole heals the others", t -> body(t, "private static void heal(").contains("if (!meFirst)") && body(t, "private static void heal(").contains("Player worst = meFirst ? me : null;"));
		raidRules.put("the healers sit in BUFF and stand up in the fight", t -> body(t, "static boolean botTick(").contains("AiRaidReview.rests(me.getCurrentMp(), me.getMaxMp(), me.isInCombat())") && body(t, "private static void fight(AiBot bot, Player me, Raid r, Role role)").contains("if (me.isSitting())"));
		raidRules.put("the agent's two stepOut calls stay (agent_test)", t -> t.split("AiAgentRaid\\.stepOut\\(", -1).length == 3);
		final Map<String, String> raidCorruptions = new LinkedHashMap<>();
		raidCorruptions.put("AiRaidGuards.pick(me, guards)", "null");
		raidCorruptions.put("AiRaidGuards.watch(r, boss);", "");
		raidCorruptions.put("!AiRaidGuards.curses(p.getLevel(), curseLevel)", "(p.getLevel() <= (bossLevel + CURSE_GAP))");
		raidCorruptions.put("bossTarget = AiBot.victimOf(boss);", "bossTarget = boss.getTarget() instanceof Creature c ? c : null;");
		raidCorruptions.put("onMe = AiBot.victimOf(boss) == me;", "onMe = boss.getTarget() == me;");
		raidCorruptions.put("if (!meFirst)", "if (!onMe)");
		raidCorruptions.put("if (me.isSitting())", "if (false)");
		raidCorruptions.put("final Creature target = raidTarget(bot, me, boss, r, role);", "final Creature target = firstTarget(bot, me, boss, r, role);");
		raidCorruptions.put("!AiRaidGuards.curses(me, named)", "true");
		raidCorruptions.put("keepTarget(bot, me, r, boss, role); // ADR-0101", "// ADR-0101");
		raidCorruptions.put("AiRaidGuards.stuck(bot.getName(), me, now)", "false");
		raidCorruptions.put("r.epicId == 0 ? raidTarget(bot, me, boss, r, role) : enemy;", "raidTarget(bot, me, boss, r, role);");
		raidCorruptions.put("(r.phase != Phase.FIGHT) || (r.epicId != 0)", "(r.epicId != 0)");
		raidCorruptions.put("(b.getCombat().enemy() != boss)", "false");
		raidCorruptions.put("(role != Role.BUFFER) && !AiRaidReview.plan(r.clanId, r.bossId).bossFirst())\n\t\t{\n\t\t\tAiRaidGuards.watch", "(role != Role.BUFFER))\n\t\t{\n\t\t\tAiRaidGuards.watch");
		for (Map.Entry<String, Predicate<String>> rule : raidRules.entrySet())
		{
			check("wiring AiRaid: " + rule.getKey(), rule.getValue().test(raid));
		}
		for (Map.Entry<String, String> c : raidCorruptions.entrySet())
		{
			final boolean applies = raid.contains(c.getKey());
			check("corruption applies: " + c.getKey(), applies);
			if (applies)
			{
				final String bad = raid.replace(c.getKey(), c.getValue());
				boolean caught = false;
				for (Predicate<String> rule : raidRules.values())
				{
					caught |= !rule.test(bad);
				}
				check("corruption caught: " + c.getKey(), caught);
			}
		}
		final Map<String, Predicate<String>> guardRules = new LinkedHashMap<>();
		guardRules.put("a boss without a minion list is not given one", t ->
		{
			final String b = body(t, "static List<Monster> minions(Npc boss)");
			final int has = b.indexOf("master.hasMinions()");
			return (has > 0) && (has < b.indexOf("master.getMinionList()"));
		});
		guardRules.put("the pulse answers AiRaid.guardsUp and runs at PULSE_MS", t -> t.contains("AiRaid.guardsUp(e.getKey(), boss);") && t.contains("ThreadPool.scheduleAtFixedRate(AiRaidGuards::pulse, PULSE_MS, PULSE_MS);"));
		guardRules.put("the pulse reads only the minion list (no world scan)", t -> !body(t, "private static void pulse()").contains("World.") && body(t, "private static void pulse()").contains("minions(boss)"));
		guardRules.put("the look is cached by npc id", t -> t.contains("LOOKS.computeIfAbsent(t.getId(), id -> lookOf(t))"));
		guardRules.put("the curse as the core: raid, its curse on, the server's switch, the levels", t -> t.contains("!NpcConfig.RAID_DISABLE_CURSE && c.isRaid() && c.giveRaidCurse() && curses(me.getLevel(), c.getLevel())"));
		guardRules.put("the healers by the HEAL list and the heal effects not on itself", t -> body(t, "private static Look lookOf(NpcTemplate t)").contains("t.getAISkills(AISkillScope.HEAL)") && body(t, "private static Look lookOf(NpcTemplate t)").contains("healsOthers(e.getClass().getSimpleName(), self)"));
		guardRules.put("the casters by the three magic effect types", t -> body(t, "private static Look lookOf(NpcTemplate t)").contains("s.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.HP_DRAIN, EffectType.DEATH_LINK)"));
		final Map<String, String> guardCorruptions = new LinkedHashMap<>();
		guardCorruptions.put("(boss instanceof Monster master) && master.hasMinions()", "(boss instanceof Monster master) && (master.getMinionList() != null)");
		guardCorruptions.put("AiRaid.guardsUp(e.getKey(), boss);", "");
		guardCorruptions.put("LOOKS.computeIfAbsent(t.getId(), id -> lookOf(t))", "lookOf(t)");
		guardCorruptions.put("!NpcConfig.RAID_DISABLE_CURSE && ", "");
		guardCorruptions.put("healsOthers(e.getClass().getSimpleName(), self)", "false");
		guardCorruptions.put("EffectType.MAGICAL_ATTACK, EffectType.HP_DRAIN, EffectType.DEATH_LINK", "EffectType.MAGICAL_ATTACK");
		for (Map.Entry<String, Predicate<String>> rule : guardRules.entrySet())
		{
			check("wiring AiRaidGuards: " + rule.getKey(), rule.getValue().test(guards));
		}
		for (Map.Entry<String, String> c : guardCorruptions.entrySet())
		{
			final boolean applies = guards.contains(c.getKey());
			check("corruption applies: " + c.getKey(), applies);
			if (applies)
			{
				final String bad = guards.replace(c.getKey(), c.getValue());
				boolean caught = false;
				for (Predicate<String> rule : guardRules.values())
				{
					caught |= !rule.test(bad);
				}
				check("corruption caught: " + c.getKey(), caught);
			}
		}
		// Only AiRaid calls AiRaidGuards.
		final List<String> callers = new ArrayList<>();
		for (File f : new File(dir).listFiles((d, n) -> n.endsWith(".java")))
		{
			if (!f.getName().equals("AiRaid.java") && !f.getName().equals("AiRaidGuards.java") && Files.readString(f.toPath(), StandardCharsets.UTF_8).contains("AiRaidGuards."))
			{
				callers.add(f.getName());
			}
		}
		check("only AiRaid calls AiRaidGuards (others: " + callers + ")", callers.isEmpty());
	}

	private static String read(String dir, String file) throws Exception
	{
		return Files.readString(Path.of(dir, file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** The text of a method: from its signature to the first closing brace at one tab; "" when the signature is not found. */
	private static String body(String text, String signature)
	{
		final int from = text.indexOf(signature);
		if (from < 0)
		{
			return "";
		}
		final int to = text.indexOf("\n\t}\n", from);
		return to < 0 ? text.substring(from) : text.substring(from, to);
	}
}
