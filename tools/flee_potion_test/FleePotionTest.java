package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Predicate;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.appearance.PlayerAppearance;
import org.l2jmobius.gameserver.entity.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.mechanics.effects.EffectFlag;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * ADR-0121 harness: a bot drinks an HP potion with the autoplay off - running away, clearing the monsters, reading an escape, walking.
 * The rule on plain values; the potions of the real datapack; a real AiBot with a real Player and the real item handler (no database, no
 * world); the wiring by the text of the sources, each check with a spoiled copy that must fail.
 * Arguments: the project root, the folder with server\game (its data is only read).
 */
public class FleePotionTest
{
	private static final int GREATER = 1539;
	private static final int HEALING = 1061;
	private static final int LESSER = 1060;
	private static int ok;
	private static int bad;

	static void check(boolean c, String what)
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
		int code = 1;
		try
		{
			rule();
			wiring(Path.of(args[0], "src", "aibots"));
			live(new File(args[1]));
			System.out.println(bad == 0 ? "FLEE POTION TEST ALL OK (" + ok + ")" : "FLEE POTION TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			System.out.println("FLEE POTION TEST FAILED: " + t);
		}
		System.exit(code); // The core's thread pool would hold the JVM.
	}

	// ---------------------------------------------------------------- the rule

	static void rule()
	{
		System.out.println("--- the rule");
		final int usual = AiBot.AUTO_POTION_PCT;
		check(usual == 60, "the usual limit is 60 %");
		check(AiReflex.potionDue(false, "x", false, false, 59, usual), "59 % on its feet, autoplay off - drinks");
		check(!AiReflex.potionDue(false, "x", false, false, 60, usual), "60 % - not yet (below the limit, as the core)");
		check(!AiReflex.potionDue(true, "x", false, false, 10, usual), "the autoplay is on - the core drinks");
		check(!AiReflex.potionDue(false, null, false, false, 10, usual), "it stands (rest, talk) - no");
		check(!AiReflex.potionDue(false, "x", true, false, 10, usual), "in a peace zone - no");
		check(!AiReflex.potionDue(false, "x", false, true, 10, usual), "a mode with its own rules - no");
		check(!AiReflex.potionDue(false, "x", false, false, 15, AiLimits.LIMITS_POTION_PCT) && AiReflex.potionDue(false, "x", false, false, 14, AiLimits.LIMITS_POTION_PCT), "a Destroyer under the limits - below 15 % only");

		check(AiReflex.onFoot(false, false, false, false) == null, "stands - nothing to drink for");
		check(AiReflex.onFoot(true, false, false, false).contains("monsters"), "runs from monsters, also while its walk is being planned");
		check(AiReflex.onFoot(false, true, false, false).contains("player"), "runs from a player");
		check("escape".equals(AiReflex.onFoot(false, false, true, false)), "clears the monsters / reads the scroll");
		check("on the road".equals(AiReflex.onFoot(false, false, false, true)), "walks");

		check(AiReflex.hpPotion(id -> true) == GREATER, "all three in the bag - Greater");
		check(AiReflex.hpPotion(id -> id != GREATER) == HEALING, "no Greater - Healing");
		check(AiReflex.hpPotion(id -> id == LESSER) == LESSER, "only Lesser - Lesser");
		check(AiReflex.hpPotion(id -> false) == 0, "none - 0");
		check(Set.copyOf(AiSupply.HP_POTIONS).equals(Set.of(LESSER, HEALING, GREATER)), "the supply line counts the same three potions");
	}

	// ---------------------------------------------------------------- the wiring

	/** The check holds on the source and fails on the spoiled copy. */
	static void wired(String source, Predicate<String> rule, String from, String to, String what)
	{
		check(rule.test(source), what);
		check(source.contains(from) && !rule.test(source.replace(from, to)), "  spoiled copy is caught: " + what);
	}

	static String body(String source, String head)
	{
		final int at = source.indexOf(head);
		final int end = at < 0 ? -1 : source.indexOf("\n\t}\n", at);
		return end < 0 ? "" : source.substring(at, end);
	}

	static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring");
		final String bot = Files.readString(src.resolve("AiBot.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final String reflex = Files.readString(src.resolve("AiReflex.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final String call = "AiReflex.potionOnFoot(this, p);";
		wired(bot, s ->
		{
			final String b = body(s, "private void pump()");
			return b.contains(call) && (b.indexOf(call) < b.indexOf("if (isEscaping())")) && (b.indexOf(call) < b.indexOf("_hunt.isFleeing()"));
		}, call, "", "the pump asks the rule before its returns for an escape and a flight");
		wired(bot, s -> body(s, "static void refreshSupplies(").contains("AiReflex.hpPotion("), "AiReflex.hpPotion(", "other(", "the autoplay takes its potion by the same choice");
		final String head = "static void potionOnFoot(";
		wired(reflex, s -> body(s, head).contains("!AiAct.canUseItems(p)"), "!AiAct.canUseItems(p)", "false", "only when the bot may use items (ADR-0052)");
		wired(reflex, s -> body(s, head).contains("AiLimits.potionPercent(p, AiBot.AUTO_POTION_PCT)"), "AiLimits.potionPercent(p, AiBot.AUTO_POTION_PCT)", "60", "the limit is AiLimits.potionPercent");
		wired(reflex, s -> body(s, head).contains("p.addTimeStampItem(potion, potion.getReuseDelay())"), "p.addTimeStampItem(potion, potion.getReuseDelay())", "", "the reuse is stamped for the core's auto use");
		wired(reflex, s -> !body(s, head).contains("startAutoUseTask"), "final int limit = AiLimits", "AutoUseTaskManager.getInstance().startAutoUseTask(p); final int limit = AiLimits", "the core's auto use is not started");
		for (String own : new String[]
		{
			"p.isInOlympiadMode()",
			"p.isInDuel()",
			"p.isOnEvent()",
			"p.isInsideZone(ZoneId.SIEGE)",
			"bot.getHunt().guardRun()",
			"AiRaid.busy(bot)",
			"AiSiege.busy(bot)",
			"AiFestival.busy(bot)"
		})
		{
			wired(reflex, s -> body(s, "private static boolean ownPotionRules(").contains(own), own, "false", "silent at: " + own);
		}
	}

	// ---------------------------------------------------------------- a real bot, a real player, the real handler

	static Field field(Class<?> c, String name) throws Exception
	{
		final Field f = c.getDeclaredField(name);
		f.setAccessible(true);
		return f;
	}

	static void live(File game) throws Exception
	{
		System.out.println("--- a real AiBot and Player");
		ServerConfig.DATAPACK_ROOT = game;
		PlayerConfig.load(); // No Player.ini in the folder of the run: the defaults of the core.
		AutoPlayConfig.ENABLE_AUTO_POTION = true;
		Arrays.fill(ClassBalanceConfig.SKILL_REUSE_MULTIPLIERS, 1f);
		ThreadPool.init();
		((Method) Class.forName("handlers.EffectMasterHandler").getMethod("main", String[].class)).invoke(null, (Object) null);
		ItemHandler.getInstance().registerHandler((org.l2jmobius.gameserver.handler.IItemHandler) Class.forName("handlers.items.ItemSkills").getConstructor().newInstance());
		org.l2jmobius.gameserver.handler.TargetHandler.getInstance().registerHandler((org.l2jmobius.gameserver.handler.ITargetTypeHandler) Class.forName("handlers.skill.targets.Self").getConstructor().newInstance());
		ExperienceData.getInstance();
		SkillData.getInstance();
		ItemData.getInstance();

		int lastPower = Integer.MAX_VALUE;
		for (int id : new int[]
		{
			GREATER,
			HEALING,
			LESSER
		})
		{
			final var t = ItemData.getInstance().getTemplate(id);
			final Skill s = t.getSkills()[0].getSkill();
			check((t.getReuseDelay() == 10_000) && (s.getReuseDelay() == 10_000), t.getName() + ": reuse 10 s of the item and the skill");
			check((s.isSimultaneousCast() || (t.hasImmediateEffect() && s.isStatic())) && ((s.getHitTime() + s.getCoolTime()) == 0), t.getName() + ": a simultaneous cast of no time - stops neither a run nor a cast");
			check(s.getAbnormalLevel() < lastPower, t.getName() + ": weaker than the one before it in the choice");
			lastPower = s.getAbnormalLevel();
		}

		final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(0);
		final Constructor<Player> make = Player.class.getDeclaredConstructor(int.class, PlayerTemplate.class, String.class, PlayerAppearance.class);
		make.setAccessible(true);
		final Player p = make.newInstance(0x10000001, template, "test", new PlayerAppearance((byte) 0, (byte) 0, (byte) 0, false));
		field(Player.class, "_accessLevel").set(p, new org.l2jmobius.gameserver.data.holders.AccessLevel());
		field(org.l2jmobius.gameserver.entity.WorldObject.class, "_name").set(p, "PotionBot"); // Player#setName asks the database.
		final AiBot bot = new AiBot("PotionBot");
		field(AiBot.class, "_player").set(bot, p);
		check(bot.getPlayer() == p, "a real AiBot is made and holds a real Player");

		final Item greater = give(p, 0x10000011, GREATER, 1);
		final Item healing = give(p, 0x10000012, HEALING, 50);
		final Field fleeHunt = field(AiHunt.class, "_fleeUntil");
		final Field fleeCombat = field(AiCombat.class, "_fleeUntil");
		final Field reading = field(AiBot.class, "_escapeUntil");
		final Field clearing = field(AiBot.class, "_clearing");
		final long later = System.currentTimeMillis() + 600_000;

		hp(p, 0.3);
		AiReflex.potionOnFoot(bot, p);
		check((greater.getCount() == 1) && (healing.getCount() == 50), "30 % HP but it stands - drinks nothing");

		fleeHunt.setLong(bot.getHunt(), later);
		hp(p, 0.7);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "runs away with 70 % - drinks nothing");
		hp(p, 0.3);
		blocked(bot, p, greater, "setSitting", "sits");
		p.setInsideZone(ZoneId.PEACE, true);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "in a peace zone - drinks nothing");
		p.setInsideZone(ZoneId.PEACE, false);
		p.setInsideZone(ZoneId.SIEGE, true);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "in a siege zone - drinks nothing");
		p.setInsideZone(ZoneId.SIEGE, false);
		field(AiHunt.class, "_guardRun").setBoolean(bot.getHunt(), true);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "on its way to die at the guards - drinks nothing");
		field(AiHunt.class, "_guardRun").setBoolean(bot.getHunt(), false);
		final Field flags = field(p.getEffectList().getClass(), "_effectFlags");
		for (EffectFlag flag : new EffectFlag[]
		{
			EffectFlag.STUNNED,
			EffectFlag.SLEEP,
			EffectFlag.FEAR
		})
		{
			flags.setInt(p.getEffectList(), flag.getMask());
			AiReflex.potionOnFoot(bot, p);
			check(greater.getCount() == 1, flag + " - drinks nothing");
		}
		flags.setInt(p.getEffectList(), 0);
		p.setInOlympiadMode(true);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "the Olympiad - drinks nothing");
		p.setInOlympiadMode(false);
		field(Player.class, "_isInDuel").setBoolean(p, true);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "a duel - drinks nothing");
		field(Player.class, "_isInDuel").setBoolean(p, false);
		p.setAutoPlaying(true);
		AiReflex.potionOnFoot(bot, p);
		check(greater.getCount() == 1, "the autoplay is on - left to the core");
		p.setAutoPlaying(false);
		final int before = (int) p.getCurrentHp();

		// The run: the AI walks, the potion must not change that.
		p.getAI().setIntentionMoveTo(new Location(3000, 0, 0));
		final Intention intention = p.getAI().getIntention();
		final boolean moving = p.isMoving();
		AiReflex.potionOnFoot(bot, p);
		check(p.getInventory().getItemByItemId(GREATER) == null, "runs from monsters, 30 % HP - the Greater potion is drunk");
		check(p.getEffectList().getBuffInfoBySkillId(2037) != null, "the healing is on it");
		// 29.12 (owner): "still moving" is not asked - the walk of the test's character ends by itself within 400 ms, potion or no potion
		// (no world under it: the core's movement task drops the move); the potion must leave the order to run as it was.
		check(moving && (p.getAI().getIntention() == intention) && (intention == Intention.MOVE_TO), "it was running and its order to run is untouched (intention " + intention + " -> " + p.getAI().getIntention() + ")");
		check(!p.isCastingNow() && !p.isCastingSimultaneouslyNow(), "no cast is left on it");
		AiReflex.potionOnFoot(bot, p);
		check(healing.getCount() == 50, "the last Greater one is not followed by a Healing one at once");
		Thread.sleep(3500);
		check(p.getCurrentHp() > (before + 50), "HP goes up: " + before + " -> " + (int) p.getCurrentHp());

		// The reuse is over: every other state drinks one Healing, a second call at once - none.
		fleeHunt.setLong(bot.getHunt(), 0);
		p.stopMove(null);
		state(bot, p, healing, "runs from a player", () -> fleeCombat.setLong(bot.getCombat(), later), () -> fleeCombat.setLong(bot.getCombat(), 0));
		state(bot, p, healing, "clears the monsters before reading", () -> clearing.setBoolean(bot, true), () -> clearing.setBoolean(bot, false));
		state(bot, p, healing, "reads an escape", () -> reading.setLong(bot, later), () ->
		{
			check(bot.isReadingEscape(), "the reading goes on after the potion");
			reading.setLong(bot, 0);
		});
		state(bot, p, healing, "walks", () -> p.getAI().setIntentionMoveTo(new Location(3000, 0, 0)), () -> p.stopMove(null));

		// The pump of the bot itself.
		reset(p);
		hp(p, 0.3);
		field(org.l2jmobius.gameserver.entity.WorldObject.class, "_isSpawned").setBoolean(p, true);
		fleeHunt.setLong(bot.getHunt(), later);
		final int count = healing.getCount();
		final Method pump = AiBot.class.getDeclaredMethod("pump");
		pump.setAccessible(true);
		pump.invoke(bot);
		pump.invoke(bot);
		check(healing.getCount() == (count - 1), "two pumps of a running bot - one potion");
	}

	interface Act
	{
		void run() throws Exception;
	}

	static void state(AiBot bot, Player p, Item potion, String what, Act on, Act off) throws Exception
	{
		reset(p);
		hp(p, 0.3);
		on.run();
		final int count = potion.getCount();
		AiReflex.potionOnFoot(bot, p);
		check(potion.getCount() == (count - 1), what + " - one potion");
		AiReflex.potionOnFoot(bot, p);
		check(potion.getCount() == (count - 1), what + " - the second waits for the reuse");
		check(p.getItemRemainingReuseTime(potion.getObjectId()) > 9000, what + " - the stamp the core's auto use asks is set: the autoplay back on drinks no second one");
		off.run();
	}

	static void blocked(AiBot bot, Player p, Item potion, String setter, String what) throws Exception
	{
		final Method m = Player.class.getMethod(setter, boolean.class);
		m.invoke(p, true);
		AiReflex.potionOnFoot(bot, p);
		check(potion.getCount() == 1, what + " - drinks nothing");
		m.invoke(p, false);
	}

	static void hp(Player p, double share)
	{
		p.setCurrentHp(p.getMaxHp() * share);
	}

	/** As if the 10 s had passed. */
	static void reset(Player p) throws Exception
	{
		p.getEffectList().stopAllEffects();
		for (String name : new String[]
		{
			"_reuseTimeStampsSkills",
			"_reuseTimeStampsItems",
			"_disabledSkills"
		})
		{
			final Object map = field(Creature.class, name).get(p);
			if (map != null)
			{
				((java.util.Map<?, ?>) map).clear();
			}
		}
	}

	static Item give(Player p, int objectId, int itemId, int count) throws Exception
	{
		final Item item = new Item(objectId, itemId);
		item.setCount(count);
		item.setOwnerId(p.getObjectId());
		final Method add = ItemContainer.class.getDeclaredMethod("addItem", Item.class);
		add.setAccessible(true);
		add.invoke(p.getInventory(), item);
		return item;
	}
}
