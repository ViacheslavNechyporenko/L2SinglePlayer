package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.aibots.AiHuntSkills.Fate;
import org.l2jmobius.gameserver.aibots.AiHuntSkills.Kind;
import org.l2jmobius.gameserver.aibots.AiHuntSkills.Step;
import org.l2jmobius.gameserver.aibots.AiHuntSkills.Track;
import org.l2jmobius.gameserver.aibots.AiTactics.Profile;
import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * ADR-0132 harness (user 26.12). Arguments: the folder with data\stats (a copy made by run.ps1), src\aibots.
 */
public class HuntSkillsTest
{
	private static int ok;
	private static int bad;

	private static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
		}
		else
		{
			bad++;
		}
		System.out.println((c ? "ok   " : "FAIL ") + what);
	}

	public static void main(String[] args)
	{
		try
		{
			final Path src = Path.of(args[1]);
			decisions();
			finishers();
			fight();
			hexAndFiller();
			skills(new File(args[0]), src.resolve("..").resolve("..").resolve("kb").normalize());
			wiring(src);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "HUNT SKILLS TEST ALL OK (" + ok + ")" : "HUNT SKILLS TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	private static Step decide(double hp, double rate, double others, double damage)
	{
		return AiHuntSkills.decide(hp, rate, others, damage, 1, 8, false);
	}

	private static void decisions()
	{
		check(decide(1400, 300, 0, 2000) == Step.FINISH, "1400 HP, a blow of 2000 (70 %) - finish");
		check(decide(1401, 300, 0, 2000) == Step.HOLD, "a little more - wait for the end");
		check(decide(3000, 300, 0, 2000) == Step.HOLD, "a weak monster - the only blow is kept for the end");
		check(decide(20000, 300, 0, 2000) == Step.NOW, "a fat monster - the blow is ready again long before the end");
		check(decide(5799, 300, 0, 2000) == Step.HOLD, "the reuse of 8 s x 300 HP a second: just under");
		check(decide(5800, 300, 0, 2000) == Step.NOW, "just enough");
		check(decide(5800, 900, 0, 2000) == Step.HOLD, "a party kills it faster - kept earlier");
		check(decide(5000, 0, 0, 2000) == Step.HOLD, "the speed is not known, not much HP - keep");
		check(decide(7000, 0, 0, 2000) == Step.NOW, "the speed is not known, much HP - strike");
		check(decide(900, 1000, 1000, 2000) == Step.HOLD, "the others kill it before the blow lands - no blow");
		check(decide(2300, 1000, 1000, 2000) == Step.FINISH, "the others bring it down while the blow is cast - start earlier");
		check(AiHuntSkills.decide(20000, 300, 0, 200, 1, 8, true) == Step.HOLD, "an old blow is not cast before the end");
		check(AiHuntSkills.decide(140, 300, 0, 200, 1, 8, true) == Step.FINISH, "an old blow finishes");
	}

	private static void finishers()
	{
		final Track t = new Track();
		final long now = 1_000_000;
		check(t.best(7, now) == null, "nobody bids - no finisher");
		t.bid("Anna", 7, 0.10, 1500, now);
		t.bid("Boris", 7, 0.20, 2500, now);
		t.bid("Other", 8, 0.25, 9000, now);
		check("Boris".equals(t.best(7, now).bot()), "the best over-hit of the party finishes, another party does not count");
		t.bid("Anna", 7, 0.10, 1500, now + 1400);
		check("Anna".equals(t.best(7, now + AiHuntSkills.BID_MS + 1).bot()), "Boris is stunned / dead (no new bid) - Anna takes over");
		check(t.best(7, now + 10_000) == null, "all bids are gone");
		final Track same = new Track();
		same.bid("Boris", 7, 0.2, 1, now);
		same.bid("Anna", 7, 0.2, 1, now);
		check("Anna".equals(same.best(7, now).bot()), "equal bids - one and the same finisher for everybody");
		check(AiHuntSkills.score(2500, 5000, 1) > AiHuntSkills.score(1500, 5000, 1), "a stronger blow is worth more");
		check(AiHuntSkills.score(2500, 5000, 1) > AiHuntSkills.score(2500, 5000, 3), "a slow cast is worth less");
		check(AiHuntSkills.score(90000, 5000, 0) == 0.25, "the core gives 25 % at most");
		check(AiHuntSkills.leavesEnd(5000, 1000, 2000) && !AiHuntSkills.leavesEnd(2300, 1000, 2000), "the others do not take the end away");
		final Track r = new Track();
		check((r.rate(5000, now) == 0) && (r.rate(4900, now + 300) == 0) && (r.rate(4000, now + 2000) == 500), "HP a second: 1000 in 2 s = 500");
		r.cast("Hex");
		r.cast("Hex");
		check("{Hex=2}".equals(r.casts()), "the casts for the KILL line");
	}

	/** A fighter alone: 450 by hand every 1.2 s, a blow of 2000, monsters of 1500-12000 HP: every one ends by the over-hit. */
	private static void fight()
	{
		int over = 0;
		int all = 0;
		double early = 0;
		for (int max = 1500; max <= 12_000; max += 250)
		{
			final Track t = new Track();
			double hp = max;
			double hit = 1.2;
			double ready = 0;
			boolean finished = false;
			for (double s = 0; (hp > 0) && (s < 120); s += 0.3)
			{
				final double rate = t.rate(hp, 1_000_000 + (long) (s * 1000));
				final Step step = s < ready ? null : AiHuntSkills.decide(hp, rate, 0, 2000, 1, 8, false);
				if ((step == Step.NOW) || (step == Step.FINISH))
				{
					finished = hp <= 2000;
					hp -= 2000;
					ready = s + 8;
					hit = s + 2.2;
					early += step == Step.NOW ? 1 : 0;
					s += 0.9;
				}
				else if (s >= hit)
				{
					hp -= 450;
					hit = s + 1.2;
					finished = false;
				}
			}
			all++;
			over += finished ? 1 : 0;
		}
		System.out.println("     alone: " + over + " of " + all + " monsters finished by the over-hit, " + (int) early + " blows before the end");
		check(over >= (all * 0.9), "a fighter alone finishes at least 90 % of the monsters by the over-hit");
		check(early > 0, "and does not keep the blow all the fight on a fat one");
	}

	private static void hexAndFiller()
	{
		check(!AiHuntSkills.hexPays(25, 60, 1, 1.2), "Hex lands in 25 % (the cap of the server) - a fighter alone does not cast it");
		check(AiHuntSkills.hexPays(25, 60, 3, 1.2), "three fighters on a long fight - it pays");
		check(!AiHuntSkills.hexPays(25, 4, 3, 1.2), "the monster dies in 4 s - no");
		check(AiHuntSkills.fits(2, 2) && !AiHuntSkills.fits(0.5, 2), "Aura Bolt only in a real pause of the main nuke");
	}

	private static Skill at(int id, int level)
	{
		Skill best = null;
		for (int l = 1; l <= SkillData.getInstance().getMaxLevel(id); l++)
		{
			final Skill s = SkillData.getInstance().getSkill(id, l);
			if (s == null)
			{
				break;
			}
			if (s.getMagicLevel() <= level)
			{
				best = s;
			}
		}
		return best;
	}

	private static Map<Fate, Set<String>> fates(Map<?, ?> cls, boolean fighter, int level)
	{
		final List<Skill> skills = new ArrayList<>();
		final List<Kind> kinds = new ArrayList<>();
		if (cls.get("nuke") instanceof List<?> l)
		{
			for (Object o : l)
			{
				final Skill s = at((int) Double.parseDouble(String.valueOf(o)), level);
				if (s != null)
				{
					skills.add(s);
					kinds.add(AiHuntSkills.kind(level, s));
				}
			}
		}
		final Map<Fate, Set<String>> out = new HashMap<>();
		for (Fate f : Fate.values())
		{
			out.put(f, new TreeSet<>());
		}
		for (int i = 0; i < skills.size(); i++)
		{
			out.get(AiHuntSkills.fate(fighter, kinds.get(i), AiHuntSkills.best(fighter, kinds))).add(skills.get(i).getName());
		}
		return out;
	}

	private static Player player(PlayerClass cls, int level, int... ids) throws Exception
	{
		for (Constructor<?> c : Player.class.getDeclaredConstructors())
		{
			if (c.getParameterCount() == 4)
			{
				c.setAccessible(true);
				final Player p = (Player) c.newInstance(1000 + cls.getId(), PlayerTemplateData.getInstance().getTemplate(cls), "", new PlayerAppearance((byte) 0, (byte) 0, (byte) 0, false));
				p.getStat().setLevel((byte) level);
				for (int id : ids)
				{
					p.addSkill(at(id, level), false);
				}
				p.setCurrentMp(p.getMaxMp());
				return p;
			}
		}
		throw new IllegalStateException("no Player constructor of 4 arguments");
	}

	private static void skills(File datapack, Path kb) throws Exception
	{
		ServerConfig.DATAPACK_ROOT = datapack;
		PlayerConfig.PLAYER_MAXIMUM_LEVEL = 81;
		ThreadPool.init();
		ExperienceData.getInstance();
		PlayerTemplateData.getInstance();
		// The effects say what a skill does (damage, slow, bleeding): the handlers of the datapack, compiled by run.ps1.
		Class.forName("handlers.EffectMasterHandler").getMethod("main", String[].class).invoke(null, (Object) null);
		SkillData.getInstance();
		check(at(1235, 58).isDamage() && at(105, 52).hasEffectType(org.l2jmobius.gameserver.mechanics.effects.EffectType.DEBUFF), "the effects of the skills are loaded");
		final Map<?, ?> classes = (Map<?, ?>) AiData.get(AiData.parseJson(Files.readString(kb.resolve("class_combat.json"))), "classes");
		final Set<String> needless = Set.of("Sting", "Drain Health", "Freezing Strike", "Life Leech", "Entangle", "Hamstring", "Cripple", "Holy Strike", "Slow", "Frost Bolt", "Ice Dagger");
		int fighters = 0;
		int mages = 0;
		for (Object o : classes.values())
		{
			final Map<?, ?> c = (Map<?, ?>) o;
			final String name = AiData.getString(c, "name", "?");
			final Role role = Role.valueOf(AiData.getString(c, "role", "WARRIOR"));
			final boolean fighter = AiHuntSkills.fighter(role);
			if (!fighter && (role != Role.NUKER))
			{
				continue;
			}
			for (int level : new int[]
			{
				15,
				30,
				52,
				76
			})
			{
				final Map<Fate, Set<String>> f = fates(c, fighter, level);
				final Set<String> used = new TreeSet<>();
				f.forEach((k, v) ->
				{
					if (k != Fate.OUT)
					{
						used.addAll(v);
					}
				});
				used.retainAll(needless);
				check(used.isEmpty(), name + " " + level + ": nothing needless " + used);
				if (fighter)
				{
					check(f.get(Fate.ROTATION).isEmpty() && f.get(Fate.DRAIN).isEmpty() && f.get(Fate.FILLER).isEmpty(), name + " " + level + ": only blows " + f.get(Fate.STRIKE) + ", to finish " + f.get(Fate.FINISH_ONLY));
				}
			}
			fighters += fighter ? 1 : 0;
			mages += fighter ? 0 : 1;
		}
		check((fighters > 40) && (mages >= 9), "classes checked: fighters " + fighters + ", mages " + mages);
		final Map<Fate, Set<String>> singer = fates((Map<?, ?>) classes.get("27"), false, 58);
		check(singer.get(Fate.ROTATION).equals(Set.of("Hydro Blast")) && singer.get(Fate.STRIKE).contains("Solar Flare") && singer.get(Fate.FILLER).contains("Aura Bolt"), "Spellsinger 58: " + singer);
		final Map<Fate, Set<String>> howler = fates((Map<?, ?>) classes.get("40"), false, 58);
		check(howler.get(Fate.ROTATION).equals(Set.of("Hurricane", "Death Spike")) && howler.get(Fate.STRIKE).contains("Shadow Flare") && howler.get(Fate.DRAIN).containsAll(Set.of("Vampiric Claw", "Curse Death Link")), "Spellhowler 58: " + howler);
		check(fates((Map<?, ?>) classes.get("12"), false, 58).get(Fate.ROTATION).equals(Set.of("Prominence")), "Sorcerer 58: Prominence");
		check(fates((Map<?, ?>) classes.get("13"), false, 58).get(Fate.ROTATION).equals(Set.of("Death Spike")), "Necromancer 58: Death Spike");
		final Map<Fate, Set<String>> knight = fates((Map<?, ?>) classes.get("33"), true, 52);
		check(!knight.get(Fate.STRIKE).contains("Power Strike") && knight.get(Fate.FINISH_ONLY).contains("Power Strike"), "Shillien Knight 52: Power Strike only finishes " + knight);
		final Kind stab = new Kind(true, false, false, false, false, 11_000, 800, true);
		check(AiHuntSkills.fate(true, stab, 800) == Fate.STRIKE, "a Rogue of 52 without the 2nd profession keeps Mortal Blow");
		check(AiHuntSkills.fate(true, stab, 2000) == Fate.OUT, "with a stronger blow the old stab goes");
		check(fates((Map<?, ?>) classes.get("0"), true, 15).get(Fate.STRIKE).contains("Power Strike"), "a fighter of 15 strikes with Power Strike as before");
		check(fates((Map<?, ?>) classes.get("46"), true, 52).get(Fate.STRIKE).contains("Fatal Strike"), "Destroyer 52: Fatal Strike");

		// The list the core gets, with a real Player: a profile is set by hand (the table is read by the server only).
		final java.lang.reflect.Field table = AiTactics.class.getDeclaredField("PROFILES");
		table.setAccessible(true);
		final Map<Integer, Profile> profiles = new HashMap<>();
		for (int id : new int[]
		{
			13,
			27,
			33,
			49
		})
		{
			final Map<?, ?> c = (Map<?, ?>) classes.get(String.valueOf(id));
			final Profile p = new Profile();
			p.classId = id;
			p.role = Role.valueOf(AiData.getString(c, "role", "WARRIOR"));
			p.lists.put("nuke", ((List<?>) c.get("nuke")).stream().mapToInt(x -> (int) Double.parseDouble(String.valueOf(x))).toArray());
			if (c.get("never") instanceof List<?> never)
			{
				never.forEach(x -> p.never.add((int) Double.parseDouble(String.valueOf(x))));
			}
			profiles.put(id, p);
		}
		table.set(null, profiles);
		check(rotation(player(PlayerClass.SPELLSINGER, 58, 1235, 1265, 1236, 1275, 1237), profiles).equals(List.of(1235)), "Spellsinger in the game: Hydro Blast alone in turn");
		check(rotation(player(PlayerClass.NECROMANCER, 52, 1234, 1148), profiles).equals(List.of(1234)), "a Necromancer without bones keeps Vampiric Claw - never empty hands");
		check(rotation(player(PlayerClass.SHILLIEN_KNIGHT, 52, 223, 70, 105), profiles).isEmpty(), "Shillien Knight in the game: no poison, no magic in turn");
		check(rotation(player(PlayerClass.ORC_MAGE, 15, 1090), profiles).equals(List.of(1090)), "an Orc Mystic keeps its only spell");
		check(AiHuntSkills.rotation(player(PlayerClass.BISHOP, 52), new Profile(), Role.HEALER) == null, "a healer keeps the old rule");
	}

	private static List<Integer> rotation(Player p, Map<Integer, Profile> profiles)
	{
		final Profile pr = profiles.get(p.getPlayerClass().getId());
		return AiHuntSkills.rotation(p, pr, pr.role);
	}

	private static void wired(Path src, String file, String line, String what) throws Exception
	{
		final String text = Files.readString(src.resolve(file)).replace("\r\n", "\n");
		check(text.contains(line), file + ": " + what);
		check(!text.replace(line, "").contains(line), file + ": taken out - it is noticed (" + what + ")");
	}

	private static void wiring(Path src) throws Exception
	{
		wired(src, "AiTactics.java", "final List<Integer> hunt = AiHuntSkills.rotation(me, pr, role);", "the rotation of the core");
		wired(src, "AiTacticsFight.java", "return AiHuntSkills.strike(bot, me) || (!me.isMovementDisabled() && pveStep(bot, me)) || AiHuntSkills.fill(bot, me);", "the order of the tick");
		wired(src, "AiTacticsFight.java", "&& AiHuntSkills.worthSlow(me, on))", "a slow only when it is worth it");
		wired(src, "AiReflex.java", "AiHuntSkills.whileCasting(_bot, player);", "the over-hit nuke in the queue");
		wired(src, "AiReflex.java", "+ AiHuntSkills.killed(mob));", "casts and over-hit in the KILL line");
		wired(src, "AiCombat.java", "player.addListener(_castListener);", "the listener of the casts");
		wired(src, "AiCombat.java", "player.removeListener(_castListener);", "and its end");
	}
}
