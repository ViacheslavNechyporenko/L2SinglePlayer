package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.creature.Race;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.util.StatSet;

/**
 * ADR-0124 harness (user 25.12): a healer whose only attack skill works on the undead hits everything else by hand. The real skills of the
 * datapack, a Player made without the database, monsters of two races; then the wiring by the text of the sources.
 * Arguments: the folder with data\stats (a copy made by run.ps1), src\aibots.
 */
public class HealerHandTest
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

	private static Player player(PlayerClass cls, int... skills) throws Exception
	{
		for (Constructor<?> c : Player.class.getDeclaredConstructors())
		{
			if (c.getParameterCount() == 4)
			{
				c.setAccessible(true);
				final Player p = (Player) c.newInstance(1000 + cls.getId(), PlayerTemplateData.getInstance().getTemplate(cls), "", new org.l2jmobius.gameserver.entity.actor.appearance.PlayerAppearance((byte) 0, (byte) 0, (byte) 0, false));
				for (int i = 0; i < skills.length; i += 2)
				{
					p.addSkill(SkillData.getInstance().getSkill(skills[i], skills[i + 1]), false);
					p.getAutoUseSettings().getAutoSkills().add(skills[i]);
				}
				return p;
			}
		}
		throw new IllegalStateException("no Player constructor of 4 arguments");
	}

	/** A monster of this race: no constructor (it asks for the world) - only its template is set. */
	private static Monster monster(Race race) throws Exception
	{
		final Field u = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
		u.setAccessible(true);
		final Object unsafe = u.get(null);
		final Monster m = (Monster) unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, Monster.class);
		final StatSet set = new StatSet();
		set.set("id", 1);
		set.set("displayId", 1);
		set.set("level", 33);
		set.set("type", "Monster");
		set.set("name", race.name());
		set.set("race", race);
		final Field t = Creature.class.getDeclaredField("_template");
		t.setAccessible(true);
		t.set(m, new NpcTemplate(set));
		return m;
	}

	private static void target(Player p, Creature c) throws Exception
	{
		final Field f = Creature.class.getDeclaredField("_target");
		f.setAccessible(true);
		f.set(p, c);
	}

	public static void main(String[] args)
	{
		try
		{
			run(new File(args[0]), Path.of(args[1]));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "HEALER HAND TEST ALL OK (" + ok + ")" : "HEALER HAND TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	private static void run(File datapack, Path src) throws Exception
	{
		sleepTables(src.resolve("..").resolve("..").resolve("kb").normalize());
		ServerConfig.DATAPACK_ROOT = datapack;
		PlayerConfig.PLAYER_MAXIMUM_LEVEL = 81;
		ThreadPool.init();
		ExperienceData.getInstance();
		PlayerTemplateData.getInstance();
		final SkillData data = SkillData.getInstance();
		final Skill disrupt = data.getSkill(1031, 8);
		final Skill might = data.getSkill(1028, 1);
		final Skill wind = data.getSkill(1177, 5);
		check((disrupt != null) && (might != null) && (wind != null), "Disrupt Undead, Might of Heaven, Wind Strike are in the datapack");

		final Monster orc = monster(Race.ORC);
		final Monster undead = monster(Race.UNDEAD);
		check((orc.getRace() == Race.ORC) && (undead.getRace() == Race.UNDEAD), "the monsters have their races");
		check(!AiTactics.fitsRace(disrupt, orc) && AiTactics.fitsRace(disrupt, undead), "Disrupt Undead: the undead only");
		check(!AiTactics.fitsRace(might, orc) && AiTactics.fitsRace(might, undead), "Might of Heaven: the undead only");
		check(AiTactics.fitsRace(wind, orc) && AiTactics.fitsRace(wind, undead) && AiTactics.fitsRace(wind, null), "Wind Strike: everybody, also with no target yet");
		check(!AiTactics.fitsRace(disrupt, null) && !AiTactics.fitsRace(null, orc), "no target / no skill - does not count");

		final AiMana mana = new AiMana();
		final Player oracle = player(PlayerClass.ORACLE, 1031, 8);
		target(oracle, orc);
		check(!AiMana.armed(oracle) && mana.hand(oracle, AiMana.armed(oracle)), "Aeldor's case: an Oracle with Disrupt Undead against an orc - hits by hand");
		target(oracle, undead);
		check(AiMana.armed(oracle) && !mana.hand(oracle, AiMana.armed(oracle)), "the same Oracle against an undead - casts, no hand");
		target(oracle, oracle);
		check(!AiMana.armed(oracle), "its own target while it heals itself - not armed");
		target(oracle, null);
		check(!AiMana.armed(oracle) && mana.hand(oracle, AiMana.armed(oracle)), "no target - the hand is allowed (the next monster is hit at once)");
		check(AiMana.armed(oracle, undead) && !AiMana.armed(oracle, orc), "armed against a given monster, not the target");
		final Player bishop = player(PlayerClass.BISHOP, 1028, 1);
		target(bishop, orc);
		check(mana.hand(bishop, AiMana.armed(bishop)), "a Bishop with Might of Heaven against an orc - hits by hand");
		final Player cleric = player(PlayerClass.CLERIC, 1031, 8, 1177, 5);
		target(cleric, orc);
		check(AiMana.armed(cleric) && !mana.hand(cleric, true) && (AiMana.cheapestCast(cleric) == (wind.getMpConsume() + wind.getMpInitialConsume())), "a Cleric with Wind Strike in the rotation - casts it, its cost counts");
		final Player wizard = player(PlayerClass.WIZARD, 1177, 5);
		for (Monster m : new Monster[]
		{
			orc,
			undead,
			null
		})
		{
			target(wizard, m);
			check(AiMana.armed(wizard) && !mana.hand(wizard, AiMana.armed(wizard)), "a Wizard with an ordinary nuke, target " + (m == null ? "none" : m.getRace()) + " - no hand, as before");
		}
		check(mana.hand(player(PlayerClass.FIGHTER), false) && mana.hand(player(PlayerClass.FIGHTER), true), "a fighter - always by hand");

		final String m = text(src, "AiMana.java");
		final String f = text(src, "AiTacticsFight.java");
		final String h = text(src, "AiHunt.java");
		wired(m, "(s == null) || !AiTactics.fitsRace(s, target)", "AiMana.cheapestCast asks the race");
		wired(f, "melee(on) && !held(on) && (!AiGroup.isMystic(me) || AiMana.armed(me, on) || (AiFrail.is(me) && me.isInParty())) &&", "the hunting tick does not step away from a monster hit by hand");
		wired(h, "_bot.getMana().hand(player, AiMana.armed(player))", "AiHunt.handAllowed - one rule");
		wired(h, ".mage() && !AiMana.armed(player, null) &&", "a healer with a spell for the undead only takes no monsters above its level");
	}

	private static final int SLEEP = 1069;
	private static final int TRANCE = 1394;
	private static final int SLEEPING_CLOUD = 1072;

	/** User 25.12: "mages do not sleep at all, in PvP or PvE; a mass sleep in rare cases; the Trance of the supports - use it": the real tables of kb. */
	private static void sleepTables(Path kb) throws Exception
	{
		final Map<?, ?> plans = classes(kb, "class_tactics.json");
		final Map<?, ?> profiles = classes(kb, "class_combat.json");
		int mages = 0;
		int trances = 0;
		int clouds = 0;
		for (Map.Entry<?, ?> e : profiles.entrySet())
		{
			final Object profile = e.getValue();
			final Object plan = plans.get(e.getKey());
			final String role = AiData.getString(profile, "role", "");
			final String name = AiData.getString(profile, "name", "?");
			clouds += holds(profile, SLEEPING_CLOUD) ? 1 : 0;
			if ("NUKER".equals(role) || "SUMMONER".equals(role))
			{
				mages++;
				check(plan != null, name + " has a plan");
				check(!holds(profile, SLEEP) && !holds(plan, SLEEP), name + ": a mage does not use Sleep");
			}
			else if (holds(plan, TRANCE))
			{
				trances++;
				check("HEALER".equals(role) && holds(profile, TRANCE), name + " keeps Trance");
			}
		}
		check(mages == 21, "the nukers and the summoners, their first and third professions too: " + mages);
		check(trances == 4, "Trance stays at Bishop, Cardinal, Elven Elder and Eva's Saint: " + trances);
		check(clouds == 4, "the mass sleep is not touched: " + clouds);
		final String sorcerer = "{\"control\": [1160, 1169], \"openers\": {\"mage\": [1083]}}";
		check(!holds(AiData.parseJson(sorcerer), SLEEP), "a plan without it");
		check(holds(AiData.parseJson(sorcerer.replace("1169", "1069")), SLEEP), "a Sleep put back into a plan is caught");
		check(holds(AiData.parseJson(sorcerer.replace("1083", "1069")), SLEEP), "into an opener too");
	}

	private static Map<?, ?> classes(Path kb, String name) throws Exception
	{
		return (Map<?, ?>) AiData.get(AiData.parseJson(Files.readString(kb.resolve(name))), "classes");
	}

	/** The skill id stands in any list of the class. */
	private static boolean holds(Object o, int id)
	{
		if (o instanceof Map<?, ?> map)
		{
			return map.values().stream().anyMatch(x -> holds(x, id));
		}
		if (o instanceof List<?> list)
		{
			return list.stream().anyMatch(x -> holds(x, id));
		}
		return (o instanceof Number n) && (n.intValue() == id);
	}

	private static String text(Path src, String name) throws Exception
	{
		return Files.readString(src.resolve(name)).replaceAll("\\r?\\n", "\n");
	}

	/** The text is there once, and a copy without it is caught. */
	private static void wired(String source, String piece, String what)
	{
		final int at = source.indexOf(piece);
		check((at >= 0) && (source.indexOf(piece, at + 1) < 0) && !source.replace(piece, "").contains(piece), what);
	}
}
