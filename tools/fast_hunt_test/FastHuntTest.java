/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0128: the harness of the fast hunt. See run.ps1.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.aibots.AiLootRules.Herb;
import org.l2jmobius.gameserver.aibots.AiLootRules.Mate;

public final class FastHuntTest
{
	private static int _ok;
	private static int _bad;

	private static void check(boolean ok, String what)
	{
		if (ok)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("  BAD: " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			final Path src = Path.of(args[0]);
			killFirst();
			party();
			hand();
			answers();
			herbs(Path.of(args[1]));
			wiring(src);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			_bad++;
		}
		System.out.println(_bad == 0 ? "FAST HUNT TEST ALL OK (" + _ok + ")" : "FAST HUNT TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	private static void killFirst()
	{
		System.out.println("--- a mage alone: the monster or the drop");
		check(AiLootRules.killFirst(true, 1, 700, 600, false, false), "one corpse, the next at 700 of 780 - kills first");
		check(AiLootRules.killFirst(true, 2, 780, 600, false, false), "two corpses, exactly at +30 % - kills first");
		check(!AiLootRules.killFirst(true, 1, 781, 600, false, false), "beyond +30 % - collects");
		check(!AiLootRules.killFirst(true, 3, 100, 600, false, false), "three corpses - collects");
		check(!AiLootRules.killFirst(true, 1, 100, 600, true, false), "a stranger near - collects");
		check(!AiLootRules.killFirst(true, 1, 100, 600, false, true), "low on MP / HP - collects");
		check(!AiLootRules.killFirst(false, 1, 100, 600, false, false), "a fighter collects at once");
		check(!AiLootRules.killFirst(true, 1, -1, 600, false, false), "no monster - collects");
	}

	private static Mate healer(int id, double mp, double dist)
	{
		return new Mate(id, true, true, true, true, 1, mp, dist);
	}

	private static Mate mage(int id, double hp, double mp, double dist)
	{
		return new Mate(id, false, true, true, true, hp, mp, dist);
	}

	private static Mate fighter(int id, double hp, double dist)
	{
		return new Mate(id, false, false, true, true, hp, 1, dist);
	}

	private static Mate busy(Mate m)
	{
		return new Mate(m.id(), m.support(), m.mage(), m.bot(), false, m.hp(), m.mp(), m.dist());
	}

	private static Mate living(Mate m)
	{
		return new Mate(m.id(), m.support(), m.mage(), false, m.free(), m.hp(), m.mp(), m.dist());
	}

	private static List<Integer> takers(Herb herb, boolean shared, Mate... mates)
	{
		final List<Integer> out = new ArrayList<>();
		for (Mate m : mates)
		{
			if (AiLootRules.mine(herb, m.id(), List.of(mates), shared))
			{
				out.add(m.id());
			}
		}
		return out;
	}

	private static void party()
	{
		System.out.println("--- a party: who takes it");
		check(AiLootRules.mine(Herb.NONE, 1, List.of(), true), "alone - everything");
		check(takers(Herb.NONE, true, healer(1, 1, 800), fighter(2, 1, 300)).equals(List.of(1)), "the drop - the healer, though a fighter is nearer");
		check(takers(Herb.NONE, true, healer(1, 1, 800), fighter(2, 1, 100)).equals(List.of(1, 2)), "at the feet of a fighter - he too");
		check(takers(Herb.NONE, true, healer(1, 1, 800), fighter(2, 1, 101)).equals(List.of(1)), "101 - not at his feet");
		check(takers(Herb.NONE, true, healer(1, 1, 800), healer(3, 1, 400)).equals(List.of(3)), "two supports - the nearer one, not both");
		check(takers(Herb.NONE, true, busy(healer(1, 1, 800)), fighter(2, 1, 300), fighter(4, 1, 500)).equals(List.of(2)), "the healer sits - the nearest fighter");
		check(takers(Herb.NONE, true, fighter(2, 1, 300), fighter(4, 1, 500)).equals(List.of(2)), "no healer - the nearest");
		check(takers(Herb.NONE, false, healer(1, 1, 800), fighter(2, 1, 300)).equals(List.of(2)), "finders keepers - the nearest, not the healer");
		check(takers(Herb.NONE, true, living(healer(1, 1, 10)), fighter(2, 1, 300)).equals(List.of(2)), "a living healer is not counted on");
		check(takers(Herb.NONE, true, fighter(4, 1, 300), fighter(2, 1, 300)).equals(List.of(2)), "equal ones - one of them, the same for all");

		check(takers(Herb.MP, true, healer(1, 0.6, 500), mage(2, 1, 0.1, 5)).equals(List.of(1)), "a mana herb at the feet of a mage - the support's");
		check(takers(Herb.MP, true, healer(1, 0.6, 100), healer(3, 0.3, 500)).equals(List.of(3)), "the support with less mana");
		check(takers(Herb.MP, true, healer(1, 0.9, 100), mage(2, 1, 0.49, 50)).equals(List.of(2)), "the support is full - the mage below half");
		check(takers(Herb.MP, true, healer(1, 0.9, 100), mage(2, 1, 0.5, 50)).isEmpty(), "the support is full, the mage at half - it stays");
		check(takers(Herb.MP, true, healer(1, 0.9, 100), healer(3, 0.89, 100), mage(2, 1, 0.1, 50)).equals(List.of(3)), "one support is not full - his");
		check(takers(Herb.MP, true, healer(1, 0.95, 100), new Mate(5, false, false, true, true, 1, 0.1, 10)).isEmpty(), "a fighter leaves the mana herbs");
		check(takers(Herb.MP, true, mage(2, 1, 0.7, 50), new Mate(5, false, false, true, true, 1, 0.1, 10)).equals(List.of(2)), "no support - the mage first");
		check(takers(Herb.MP, true, busy(healer(1, 0.2, 100)), mage(2, 1, 0.1, 5)).equals(List.of(1)), "the support sits - still his (he gets up for it)");
		check(takers(Herb.MP, true, healer(1, 0.2, 700), mage(2, 1, 0.1, 5)).equals(List.of(2)), "the support is farther than 600 - nobody walks for it");

		check(takers(Herb.HP, true, healer(1, 0.2, 5), fighter(2, 0.5, 300), fighter(4, 0.8, 10)).equals(List.of(2)), "a life herb - the most wounded, not the healer");
		check(takers(Herb.HP, true, new Mate(1, true, true, true, true, 0.1, 1, 5), fighter(2, 0.95, 300)).isEmpty(), "nobody wounded but the healer - it stays");
		check(takers(Herb.FIGHTER, true, healer(1, 1, 5), mage(2, 1, 1, 10), fighter(4, 1, 300)).equals(List.of(4)), "power - a fighter");
		check(takers(Herb.MAGIC, true, healer(1, 1, 5), mage(2, 1, 1, 200), fighter(4, 1, 30)).equals(List.of(2)), "magic - a mage, not the healer");
		check(takers(Herb.SPEED, true, healer(1, 1, 5), mage(2, 1, 1, 200), fighter(4, 1, 30)).equals(List.of(4)), "speed - the nearest who fights");
		check(takers(Herb.BOTH, true, healer(1, 0.5, 5), fighter(4, 0.2, 30)).equals(List.of(1)), "recovery - the mana first");
		check(takers(Herb.BOTH, true, healer(1, 1, 5), fighter(4, 0.2, 30)).equals(List.of(4)), "recovery, the support is full - the wounded");

		final Random rnd = new Random(7);
		int many = 0;
		for (int i = 0; i < 20_000; i++)
		{
			final Mate[] mates = new Mate[2 + rnd.nextInt(8)];
			for (int k = 0; k < mates.length; k++)
			{
				mates[k] = new Mate(k + 1, rnd.nextInt(4) == 0, rnd.nextBoolean(), rnd.nextInt(6) > 0, rnd.nextInt(3) > 0, rnd.nextDouble(), rnd.nextDouble(), AiLootRules.AT_FEET + 1 + rnd.nextInt(900));
			}
			for (Herb herb : Herb.values())
			{
				many += takers(herb, rnd.nextBoolean(), mates).size() > 1 ? 1 : 0;
			}
		}
		check(many == 0, "20000 random parties: never two run for one item (" + many + ")");
	}

	private static void hand()
	{
		System.out.println("--- the hand");
		check(AiLootRules.aim(0, 0, 149, 0, 0.5, 0.5, true, false) == null, "149 away - the click at once");
		final Random rnd = new Random(3);
		double least = 1e9;
		double most = 0;
		long quick = Long.MAX_VALUE;
		long slow = 0;
		long sum = 0;
		boolean turns = true;
		for (int i = 0; i < 20_000; i++)
		{
			final double a = rnd.nextDouble() * Math.PI * 2;
			final double d = 150 + rnd.nextInt(1100);
			final int x = (int) (Math.cos(a) * d);
			final int y = (int) (Math.sin(a) * d);
			if (Math.hypot(x, y) < AiLootRules.DIRECT)
			{
				continue;
			}
			final boolean miss = rnd.nextInt(17) == 0;
			final double r = rnd.nextDouble();
			final int[] aim = AiLootRules.aim(0, 0, x, y, rnd.nextInt(101) / 100.0, r, rnd.nextBoolean(), miss);
			final double off = Math.hypot(aim[0] - x, aim[1] - y);
			least = Math.min(least, off);
			most = Math.max(most, off);
			final double way = Math.hypot(aim[0], aim[1]);
			final double at = AiLootRules.turnAt(way, r, miss);
			turns &= miss ? at == 0 : (at <= 250) && (at <= (way * 0.6) + 1e-6) && (at > 50);
			final long ms = AiLootRules.reactionMs(rnd.nextDouble(), rnd.nextDouble());
			quick = Math.min(quick, ms);
			slow = Math.max(slow, ms);
			sum += ms;
		}
		check((least >= 38) && (most <= 172), "beside the item: " + (int) least + " - " + (int) most);
		check(turns, "the turn: 100-250 before the point, never more than 60 % of the way; a miss runs to its end");
		check((quick >= 100) && (slow <= 600) && ((sum / 20_000) < 230), "the reaction " + quick + " - " + slow + " ms, " + (sum / 20_000) + " on average");
		check(AiLootRules.runMs(500, 125) == 4000, "500 at 125 - 4 s");
		check((AiLootRules.runMs(-5, 125) == 0) && (AiLootRules.runMs(30, 0) == 1000), "no way, no speed - no endless wait");
		check((AiLootRules.sweep("Ralf") == AiLootRules.sweep("ralf")) && (AiLootRules.sweep("Ralf") >= 0) && (AiLootRules.sweep("Ralf") <= 1), "the style is the bot's own, always the same");
	}

	private static void answers()
	{
		System.out.println("--- the leader's answer");
		for (String yes : List.of("да", "Да!", "ок", "давай", "ну давай".substring(3), "хорошо, ставь", "рандом", "ok", "yes", "Конечно, собирай"))
		{
			check(AiLoot.answer(yes) == 1, "yes: " + yes);
		}
		for (String no : List.of("нет", "Нет, не надо", "не", "no", "неа"))
		{
			check(AiLoot.answer(no) == -1, "no: " + no);
		}
		for (String other : List.of("", "пошли дальше", "а что такое рандом?", "да ну его, пойдём лучше в катакомбы", "бей этого", "кто тут хилер"))
		{
			check(AiLoot.answer(other) == 0, "not an answer: " + other);
		}
	}

	/** Every item of the datapack named "Herb ..." in the ranges of the herbs is known, and nothing else is. */
	private static void herbs(Path items) throws Exception
	{
		System.out.println("--- the ids of the herbs");
		int seen = 0;
		try (var files = Files.list(items))
		{
			for (Path file : files.filter(f -> f.toString().endsWith(".xml")).toList())
			{
				final Matcher m = Pattern.compile("<item id=\"(\\d+)\"[^>]*name=\"([^\"]*)\"").matcher(Files.readString(file, StandardCharsets.UTF_8));
				while (m.find())
				{
					final int id = Integer.parseInt(m.group(1));
					final String name = m.group(2);
					final String low = name.toLowerCase();
					final Herb herb = AiLootRules.herb(id);
					if (herb == Herb.NONE)
					{
						if ((id >= 8000) && name.startsWith("Herb of")) // 3832-3834: quest items.
						{
							check(false, id + " \"" + name + "\" is a herb the rules do not know");
						}
						continue;
					}
					seen++;
					final boolean fits = switch (herb)
					{
						case HP -> low.contains("life");
						case MP -> low.contains("mana");
						case BOTH -> low.contains("recovery");
						case SPEED -> low.contains("speed");
						default -> true;
					};
					check(low.contains("herb") && fits, id + " \"" + name + "\" is " + herb);
				}
			}
		}
		check(seen == 21, "all the known herbs are in the datapack: " + seen);
	}

	private record Rule(String name, String file, String text)
	{
	}

	private static final List<Rule> RULES = List.of( //
		new Rule("the kill starts it", "AiBotManager.java", "AiLoot.killed(target.asAttackable(), event.getAttacker().asPlayer());"), //
		new Rule("the leader's word before the old request", "AiBotManager.java", "if (AiLoot.onWord(sender, type, text))"), //
		new Rule("the socket waits for the drop", "AiHunt.java", "if (_loot.leads() || lootWaiting())"), //
		new Rule("the collector of a party gets no target", "AiHunt.java", "if (_loot.leads() && me.isInParty() && AiLoot.support(me) && !_bot.isUnderAttack())"), //
		new Rule("the autoplay does not pick up", "AiHunt.java", "settings.setPickup(!_loot.minds(player));"), //
		new Rule("nor does the tick switch it on", "AiHunt.java", "final boolean off = low || _loot.minds(player) || AiCursed.swordNear(player);"), //
		new Rule("the old pick-up asks the roles", "AiHunt.java", "(!AiLoot.on() || AiLoot.takes(player, i))"), //
		new Rule("the pump yields", "AiBot.java", "if (_hunt.looting().leads())"), //
		new Rule("the party's tick yields", "AiGoals.java", "if (_bot.getHunt().looting().leads())"), //
		new Rule("the walk to a monster is pumped", "AiMove.java", "(player.isAutoPlaying() && !toMob(player))"), //
		new Rule("only without a target", "AiMove.java", "return AiLoot.on() && (player.getTarget() == null) && (why != null) && why.startsWith(AiHunt.TO_MOB)"), //
		new Rule("no strolling meanwhile", "AiMove.java", "_bot.getHunt().looting().leads() || _bot.getCombat().isFighting()"), //
		new Rule("the search under the goals' monitor", "AiGoals.java", "synchronized void seekSoon()"), //
		new Rule("the switch", "AiLoot.java", "return AiLife.fastHunt();"), //
		new Rule("a raid keeps its own drop", "AiLoot.java", "!mob.isMonster() || mob.isRaid() || mob.isRaidMinion()"), //
		new Rule("a player's death drop is not its business", "AiLoot.java", "(AiPkDrop.of(i) == null) && AiPkDrop.free(i, p) && AiCursed.mayLoot(p, i) && takes(p, i)"), //
		new Rule("the healing before the drop", "AiLoot.java", "if ((party != null) && support && !partyWell(p, party))"), //
		new Rule("one timer a bot", "AiLoot.java", "if (turn != _turn.get())"), //
		new Rule("the sweep first", "AiLoot.java", "if (_bot.getHunt().sweeping())"));

	private static List<String> broken(java.util.Map<String, String> text)
	{
		return RULES.stream().filter(r -> !text.get(r.file()).contains(r.text())).map(Rule::name).toList();
	}

	private static void wiring(Path src) throws Exception
	{
		System.out.println("--- the wiring by the text");
		final java.util.Map<String, String> text = new java.util.HashMap<>();
		for (Rule r : RULES)
		{
			if (!text.containsKey(r.file()))
			{
				text.put(r.file(), Files.readString(src.resolve(r.file())).replace("\r\n", "\n"));
			}
		}
		final List<String> broken = broken(text);
		check(broken.isEmpty(), RULES.size() + " rules hold - " + broken);
		for (Rule r : RULES)
		{
			final var copy = new java.util.HashMap<>(text);
			copy.put(r.file(), text.get(r.file()).replace(r.text(), ""));
			check(broken(copy).contains(r.name()), "spoiled - caught: " + r.name());
		}
		final String loot = text.get("AiLoot.java");
		final String hunt = text.get("AiHunt.java");
		check(!loot.contains("synchronized"), "AiLoot takes no lock of its own (it calls the goals and the core)");
		check(!loot.contains("scheduleAtFixedRate"), "no periodic check: every step sets the next one");
		check(hunt.split("strikesUpstart\\(player\\)", -1).length - 1 == 1, "the quarrel over a monster is still decided in one place");
		check(!Files.readString(src.resolve("AiLootRules.java")).contains("import org.l2jmobius"), "AiLootRules: only the JDK");
		final String socket = hunt.substring(hunt.indexOf("Creature autoPlayTarget("), hunt.indexOf("the party follows its leader - the module"));
		check(!socket.contains("nearestFree(") && !socket.contains("findTarget("), "no search in the autoplay's socket");
		final int threat = text.get("AiGoals.java").indexOf("_bot.attack(threat);");
		check((threat > 0) && (threat < text.get("AiGoals.java").indexOf("if (_bot.getHunt().looting().leads())")), "the monsters on the bot before the drop");
	}
}
