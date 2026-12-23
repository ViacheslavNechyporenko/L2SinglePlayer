/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095 (owner 21.12: "do not give it 11 actions, untie its hands"; quiz 21.12: "commands without code"): the body of the cloud agent - one
 * character that does a line of open commands. A body file: core calls are allowed here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.script.QuestState;

/**
 * A command is a line of text: {@code verb argument | argument | argument}. What is not a verb of this file is a simple movement (AiHandsBody), an
 * action of the goals (AiGoals.Action through AiTools - everything a bot can do) or a power; so a new wish needs no new code. Every command ends
 * with an honest outcome of the game. The right ({@link Right}) decides about the GM commands; the lists AiPowers.NEVER and VIA_POWER hold for
 * everyone. All calls come from the agent's pump under the lock of its mission.
 */
final class AiAgentRun
{
	enum Right
	{
		/** The owner asked in the powers mode: any GM command that is not forbidden for good. */
		OWNER,
		/** The test character of the quest lab: GM commands about itself, teleports, kills. */
		LAB,
		/** An ordinary bot: only what a player can do. */
		HONEST
	}

	private static final Set<AiGoals.Action> MODES = AiHands.MODES;
	private static final long STEP_MS = 90_000;
	private static final long WALK_MS = 8 * 60_000L;
	private static final long KILL_MS = 4 * 60_000L;
	private static final long HUNT_MS = 15 * 60_000L;
	private static final int NEAR = 100;
	private static final int SEE = 2200;
	/** The trail of the last walk: a point every so many units, at most so many points. */
	private static final int TRAIL_STEP = 150;
	private static final int TRAIL_MAX = 400;

	/** A command that goes on. {@code step} gives the outcome, {@code null} - not yet. */
	private record Doing(String line, Supplier<String> step, long until)
	{
	}

	final AiBot bot;
	private final String _asker;
	private final String _said;
	private final int _quest;
	private volatile Right _right;
	private final ArrayDeque<String> _queue = new ArrayDeque<>();
	private final List<String> _done = new ArrayList<>();
	private final ArrayDeque<int[]> _trail = new ArrayDeque<>();
	private Doing _doing;
	/** The bot lives by its own tick now: the quest engine or a mode (follow, assist, sit) works. */
	private volatile boolean _free;
	private boolean _mode;
	private long _goalTick;
	private int _failures;

	AiAgentRun(AiBot bot, String asker, String said, int quest, Right right)
	{
		this.bot = bot;
		_asker = asker;
		_said = said == null ? "" : said;
		_quest = quest;
		_right = right;
	}

	// ---------------------------------------------------------------- the line of commands

	/** New commands instead of what was in the line. */
	void order(List<String> cmds)
	{
		if ((_doing != null) || !_queue.isEmpty())
		{
			_done.add((_doing != null ? _doing.line() : _queue.peek()) + " -> прервано новой командой");
			drop();
		}
		_queue.addAll(cmds);
	}

	private void drop()
	{
		_queue.clear();
		_doing = null;
		_free = false;
		bot.getMove().reset();
	}

	boolean idle()
	{
		return (_doing == null) && _queue.isEmpty();
	}

	/** The bot's own tick stands still while a command is done by the agent. */
	boolean holds()
	{
		return !_free;
	}

	boolean inMode()
	{
		return _mode;
	}

	int failures()
	{
		return _failures;
	}

	/** The outcomes since the last question. */
	List<String> take()
	{
		final List<String> out = List.copyOf(_done);
		_done.clear();
		return out;
	}

	String doing()
	{
		return _doing == null ? "" : _doing.line();
	}

	void pump()
	{
		final long now = System.currentTimeMillis();
		final Player me = bot.getPlayer();
		if ((me == null) || !bot.isSpawned())
		{
			finish("не вышло: персонажа нет в игре", true);
			return;
		}
		trail(me);
		if (_doing == null)
		{
			final String line = _queue.poll();
			if (line == null)
			{
				defend(me);
				return;
			}
			_free = false;
			_mode = false;
			_doing = new Doing(line, () -> null, now + STEP_MS);
			try
			{
				_doing = begin(me, line.trim());
			}
			catch (RuntimeException e)
			{
				finish("не вышло: ошибка " + e, true);
				return;
			}
		}
		if (me.isDead() && !_doing.line().startsWith("gm") && !_doing.line().startsWith("engine"))
		{
			finish("не вышло: персонаж погиб", true);
			return;
		}
		final String out;
		try
		{
			out = _doing.step().get();
		}
		catch (RuntimeException e)
		{
			finish("не вышло: ошибка " + e, true);
			return;
		}
		if (out != null)
		{
			finish(out, failed(out));
		}
		else if (now > _doing.until())
		{
			finish("не вышло за отведённое время, сейчас " + AiAgentEyes.where(me), true);
		}
	}

	/** Pure: did the command fail. Only its first line says so: a page of a source or of a dialog may hold any words. */
	static boolean failed(String out)
	{
		final int end = out.indexOf('\n');
		return AiHands.bad(end < 0 ? out : out.substring(0, end));
	}

	private void finish(String out, boolean bad)
	{
		if (_doing != null)
		{
			_done.add(_doing.line() + " -> " + out);
			dbg(_doing.line() + " -> " + AiChronicle.cut(out, 300));
		}
		_doing = null;
		if (!_mode)
		{
			_free = false;
		}
		if (bad)
		{
			_failures++;
			if (!_queue.isEmpty())
			{
				_done.add("команды после неё не выполнялись: " + String.join("; ", _queue));
				_queue.clear();
			}
		}
	}

	/** Somebody hits the bot while it stands and thinks. */
	private void defend(Player me)
	{
		if (_free || me.isDead() || bot.getCombat().isFighting() || bot.getCombat().isFleeing() || !bot.isUnderAttack())
		{
			return;
		}
		final Creature foe = World.getNearestVisibleObjectInRange(me, Monster.class, 1200, m -> !m.isDead() && AiBot.onMe(m, me));
		if (foe != null)
		{
			bot.getCombat().engage(foe, "агент: отбивается");
		}
	}

	private void trail(Player me)
	{
		final int[] last = _trail.peekLast();
		if ((last != null) && (Math.hypot(last[0] - me.getX(), last[1] - me.getY()) < TRAIL_STEP))
		{
			return;
		}
		if ((last != null) && (Math.hypot(last[0] - me.getX(), last[1] - me.getY()) > 1500))
		{
			_trail.clear(); // A teleport: the way on foot starts anew.
		}
		_trail.addLast(new int[]
		{
			me.getX(),
			me.getY(),
			me.getZ()
		});
		while (_trail.size() > TRAIL_MAX)
		{
			_trail.pollFirst();
		}
	}

	// ---------------------------------------------------------------- the commands

	private Doing now(String line, String outcome)
	{
		return new Doing(line, () -> outcome, Long.MAX_VALUE);
	}

	private Doing goesOn(String line, long ms, Supplier<String> step)
	{
		return new Doing(line, step, System.currentTimeMillis() + ms);
	}

	static String arg(String[] a, int i)
	{
		return i < a.length ? a[i].trim() : "";
	}

	static int number(String s, int def)
	{
		try
		{
			return Integer.parseInt(s.trim());
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	private Doing begin(Player me, String line)
	{
		final int space = line.indexOf(' ');
		final String verb = (space < 0 ? line : line.substring(0, space)).toLowerCase(Locale.ROOT);
		final String[] a = (space < 0 ? "" : line.substring(space + 1)).split("\\|", -1);
		final String first = arg(a, 0);
		switch (verb)
		{
			// ---- eyes and books
			case "look":
			{
				return now(line, "\n" + AiHandsBody.eyes(bot, bot.findPlayer(_asker), _said));
			}
			case "self":
			{
				return now(line, self(me));
			}
			case "bag":
			{
				return now(line, AiAgentEyes.bag(me, first));
			}
			case "skills":
			{
				return now(line, String.join(", ", AiHandsBody.skills(me)));
			}
			case "quest":
			{
				return now(line, AiAgentEyes.quest(me, number(first, _quest)));
			}
			case "dialog":
			{
				final AiAct.Dialog d = AiAct.dialog(bot);
				return now(line, d == null ? "диалог не открыт" : d.forPrompt());
			}
			case "npc":
			{
				return now(line, AiAgentEyes.npc(me, first));
			}
			case "item":
			{
				final AiKb.Item i = number(first, 0) > 0 ? AiKb.getItem(number(first, 0)) : AiKb.resolveItem(first);
				return now(line, i == null ? "не нашлось такого предмета" : "номер " + i.id() + ": " + AiKb.describeItem(i, true));
			}
			case "kb":
			case "guide":
			case "web":
			case "route":
			{
				return now(line, AiTools.run(bot, AiTools.Tool.parse(verb), first));
			}
			case "how":
			{
				return now(line, AiHands.how(bot, first));
			}
			case "files":
			{
				return now(line, AiAgentFiles.list(first));
			}
			case "read":
			{
				return now(line, "\n" + AiAgentFiles.read(first, number(arg(a, 1), 1)));
			}
			case "find":
			{
				return now(line, "\n" + AiAgentFiles.find(first, arg(a, 1)));
			}
			// ---- the body
			case "go":
			{
				return go(me, line, first);
			}
			case "talk":
			{
				return talk(line, first);
			}
			case "press":
			{
				final long since = System.currentTimeMillis();
				final String res = AiAct.choose(bot, first);
				if (AiHands.bad(res))
				{
					return now(line, res);
				}
				return goesOn(line, STEP_MS, () ->
				{
					final AiAct.Dialog d = AiAct.dialogSince(bot, since);
					return (d == null) && ((System.currentTimeMillis() - since) < 2500) ? null : (res == null ? "нажал" : res) + (d == null ? ", нового окна нет" : ". " + d.forPrompt());
				});
			}
			case "wear":
			{
				return now(line, AiAct.equip(bot, AiAgentEyes.name(me, first)));
			}
			case "takeoff":
			{
				return now(line, AiAct.unequip(bot, AiAgentEyes.name(me, first)));
			}
			case "use":
			{
				return now(line, AiAct.useItem(bot, AiAgentEyes.name(me, first)));
			}
			case "skill":
			{
				final String no = AiHandsBody.refusal(bot, "use_skill", first, arg(a, 1));
				return now(line, no != null ? no : AiAct.useSkill(bot, first, arg(a, 1)));
			}
			case "attack":
			case "kill":
			{
				final Creature c = seen(me, first);
				return c == null ? now(line, "не вышло: не вижу рядом «" + first + "»") : kill(line, c);
			}
			case "hunt":
			{
				return hunt(me, line, first, Math.max(1, Math.min(100, number(arg(a, 1), 1))));
			}
			case "pickup":
			{
				return now(line, AiAct.pickup(bot));
			}
			case "say":
			{
				return now(line, say(me, "near", null, first));
			}
			case "shout":
			case "party":
			{
				return now(line, say(me, verb, null, first));
			}
			case "whisper":
			{
				return now(line, say(me, verb, first, arg(a, 1)));
			}
			case "wait":
			{
				final long until = System.currentTimeMillis() + (Math.max(1, Math.min(120, number(first, 5))) * 1000L);
				return goesOn(line, STEP_MS * 2, () -> System.currentTimeMillis() < until ? null : "подождал");
			}
			case "way":
			{
				return now(line, AiAgentEyes.way(bot, _asker, me, first, arg(a, 1)));
			}
			case "wayback":
			{
				return now(line, wayBack(first));
			}
			case "engine":
			{
				return engine(me, line, Math.max(2, Math.min(20, number(first, 6))));
			}
			// ---- the game master
			case "jump":
			{
				if (_right == Right.HONEST)
				{
					return now(line, "не вышло: обычному боту телепорт ГМа не положен - иди сам (go)");
				}
				final int[] p = AiAgentEyes.place(bot, _asker, me, first);
				return now(line, p == null ? "не вышло: не знаю места «" + first + "»" : bot.jumpTo(new Location(p[0], p[1], AiMove.groundZ(p[0], p[1], p[2])), "агент") ? "перенёсся, сейчас " + AiAgentEyes.where(me) : "не вышло перенестись");
			}
			case "slay":
			{
				return now(line, AiAgentGm.slay(_right, me, first));
			}
			case "gm":
			{
				return now(line, AiAgentGm.gm(bot, _right, _asker, _said, me, first, arg(a, 1)));
			}
			case "actor": // ADR-0097: an actor of the director's scene.
			{
				return now(line, AiPuppet.actor(bot, _right, _asker, _said, me, first, arg(a, 1), arg(a, 2)));
			}
			default:
			{
				return other(me, line, verb, a);
			}
		}
	}

	/** Movements, every action of the goals, the powers. */
	private Doing other(Player me, String line, String verb, String[] a)
	{
		final String first = arg(a, 0);
		final AiGoals.Action action = AiGoals.Action.parse(verb);
		if (AiHands.MOVES.contains(verb) && ((action == AiGoals.Action.NONE) || !first.isEmpty()))
		{
			// "walk left 5", "stand behind Kirin 2", "circle Kirin 6", "target Gremlin".
			String dir = "";
			int steps = 0;
			final List<String> of = new ArrayList<>();
			for (String w : String.join(" ", a).trim().split("\\s+"))
			{
				if (AiHands.SIDES.contains(w.toLowerCase(Locale.ROOT)) && dir.isEmpty())
				{
					dir = w.toLowerCase(Locale.ROOT);
				}
				else if (w.matches("\\d{1,3}") && (steps == 0))
				{
					steps = Integer.parseInt(w);
				}
				else if (!w.isEmpty())
				{
					of.add(w);
				}
			}
			final AiHands.Move m = AiHands.Move.of(verb, dir, steps, String.join(" ", of));
			final AiHandsBody body = AiHandsBody.begin(bot, m.spec(), m.steps(), _asker);
			return goesOn(line, STEP_MS, body::tick);
		}
		final boolean power = verb.equals("power");
		if (!power && ((action == AiGoals.Action.NONE) || (action == AiGoals.Action.HANDS) || (action == AiGoals.Action.BODY)))
		{
			return now(line, "не вышло: команды «" + verb + "» нет. Есть команды из списка, движения " + AiHands.MOVES + " и действия бота (как их звать - how)");
		}
		if (power && (_right != Right.OWNER))
		{
			return now(line, "не вышло: силы - только по слову хозяина в режиме сил");
		}
		final AiPowers.Power asked = power ? AiPowers.power(first.toLowerCase(Locale.ROOT)) : null;
		if ((asked != null) && asked.danger() && AiDirector.on(bot.getName()) && !AiDirector.approved(bot.getName()))
		{
			return now(line, AiDirector.needYes(bot.getName())); // ADR-0097: one "yes" of the owner for the whole scene.
		}
		// power: verb | what | count | whom; an action: item | count | target.
		final Map<String, Object> json = new HashMap<>();
		json.put("action", power ? AiPowers.ACTION_PREFIX + first.toLowerCase(Locale.ROOT) : verb);
		json.put("item", power ? arg(a, 1) : a.length > 1 ? first : "");
		json.put("count", (double) number(power ? arg(a, 2) : arg(a, 1), 0));
		json.put("target", power ? arg(a, 3) : a.length > 1 ? arg(a, 2) : first);
		if (!power && (a.length == 1) && Set.of(AiGoals.Action.BUY, AiGoals.Action.EQUIP, AiGoals.Action.UNEQUIP, AiGoals.Action.USE_ITEM, AiGoals.Action.USE_SKILL).contains(action))
		{
			json.put("item", first);
			json.put("target", "");
		}
		final String no = power ? null : AiHandsBody.refusal(bot, verb, String.valueOf(json.get("item")), String.valueOf(json.get("target")));
		if (no != null)
		{
			return now(line, no);
		}
		final AiTools.Checked c = AiTools.fromPlan(json, _asker, power, (v, who) -> AiCompanion.powerFacts(bot, _asker, v, who));
		if ((c == null) || (c.step() == null))
		{
			return now(line, c == null ? "не вышло: пустое действие" : c.error());
		}
		final String[] outcome = new String[1];
		_mode = MODES.contains(c.step().action());
		_free = _mode;
		bot.getGoals().command(List.of(c.step().withReporter(o -> outcome[0] = o == null ? "сделано" : o)));
		final long since = System.currentTimeMillis();
		return goesOn(line, WALK_MS, () ->
		{
			if (outcome[0] != null)
			{
				return outcome[0];
			}
			if (bot.getGoals().hasStep())
			{
				goals();
				return null;
			}
			return _mode ? "сделано, продолжает само" : power && ((System.currentTimeMillis() - since) > 1000) ? "ещё не сделано: спросил у хозяина «да», исполнится после его слова" : (System.currentTimeMillis() - since) > 6000 ? "сделано" : null;
		});
	}

	/** The goals go on by the agent's hand (the bot's own tick is held), at the pace of a bot. */
	private void goals()
	{
		final long now = System.currentTimeMillis();
		if (((now - _goalTick) >= 1000) && !_free && !bot.getCombat().isFighting() && !bot.getCombat().isFleeing())
		{
			_goalTick = now;
			bot.getGoals().tick();
		}
	}

	// ---------------------------------------------------------------- where to

	private Doing go(Player me, String line, String to)
	{
		final int[] p = AiAgentEyes.place(bot, _asker, me, to);
		if (p == null)
		{
			return other(me, "go_to | | " + to, "go_to", new String[]
			{
				"",
				"",
				to
			});
		}
		if (me.isSitting())
		{
			me.standUp();
		}
		_trail.clear();
		final long[] flown = new long[1];
		return goesOn(line, WALK_MS, () ->
		{
			if (me.isFlying())
			{
				if (me.calculateDistance2D(new Location(p[0], p[1], p[2])) < 250)
				{
					return "долетел, сейчас " + AiAgentEyes.where(me);
				}
				if (!me.isMoving() || ((System.currentTimeMillis() - flown[0]) > 20_000))
				{
					flown[0] = System.currentTimeMillis();
					me.getAI().setIntentionMoveTo(new Location(p[0], p[1], p[2] + 250));
				}
				return null;
			}
			return walk(me, p[0], p[1], p[2], to);
		});
	}

	/** One step of a walk of any length; the outcome or {@code null}. */
	private String walk(Player me, int x, int y, int z, String what)
	{
		if (bot.getCombat().isFighting() || bot.getCombat().isFleeing() || me.isTeleporting() || bot.isEscaping())
		{
			return null;
		}
		if (bot.isUnderAttack() && (me.getCurrentHpPercent() < 90))
		{
			defend(me);
			return null;
		}
		final int r = AiClanDuty.travel(bot, me, x, y, z, NEAR, what);
		return r > 0 ? "дошёл, сейчас " + AiAgentEyes.where(me) : r < 0 ? "не вышло: дороги отсюда нет, сейчас " + AiAgentEyes.where(me) + ", до места " + (int) me.calculateDistance2D(new Location(x, y, z)) : null;
	}

	private Doing talk(String line, String who)
	{
		final Player me = bot.getPlayer();
		final int id = AiAgentEyes.npcId(who);
		final String q = AiKb.norm(who);
		final long[] clicked = new long[2];
		_trail.clear();
		return goesOn(line, WALK_MS, () ->
		{
			final Npc npc = World.getNearestVisibleObjectInRange(me, Npc.class, SEE, n -> !n.isDead() && !(n instanceof Monster) && ((n.getId() == id) || AiKb.norm(n.getName()).equals(q)));
			if (npc == null)
			{
				final int[] at = AiAgentEyes.place(bot, _asker, me, who);
				if ((at == null) || (me.calculateDistance2D(new Location(at[0], at[1], at[2])) < 300))
				{
					return "не вышло: " + (at == null ? "не знаю, где стоит «" + who + "»" : "на его месте «" + who + "» нет - он появляется не всегда");
				}
				final String r = walk(me, at[0], at[1], at[2], who);
				return AiHands.bad(r) ? r : null;
			}
			if (clicked[0] > 0)
			{
				final AiAct.Dialog d = AiAct.dialogSince(bot, clicked[0]);
				if (d != null)
				{
					return d.forPrompt();
				}
				if ((System.currentTimeMillis() - clicked[0]) < 5000)
				{
					return null;
				}
				if (clicked[1]++ > 1)
				{
					return "не вышло: " + npc.getName() + " рядом, но окно не открылось";
				}
			}
			else if (!npc.isInsideRadius3D(me, NEAR + 40))
			{
				if (bot.getCombat().isFighting())
				{
					return null;
				}
				return bot.getMove().goNpc(npc, NEAR, "агент: к " + npc.getName()) == AiMove.Result.BLOCKED ? "не вышло подойти к " + npc.getName() + ": стена или нет прохода, сейчас " + AiAgentEyes.where(me) : null;
			}
			clicked[0] = System.currentTimeMillis();
			final String bad = AiAct.click(bot, npc);
			return bad;
		});
	}

	// ---------------------------------------------------------------- fights

	/** The nearest live monster of this number or name; else whoever is named so (the fight then refuses him). */
	static Creature seen(Player me, String who)
	{
		final int id = number(who, 0);
		final String q = AiKb.norm(who);
		final Creature m = World.getNearestVisibleObjectInRange(me, Monster.class, SEE, x -> !x.isDead() && ((x.getId() == id) || (!q.isEmpty() && AiKb.norm(x.getName()).contains(q))));
		return m != null ? m : AiAct.findCreature(me, who);
	}

	private Doing kill(String line, Creature c)
	{
		return goesOn(line, KILL_MS, () -> fight(c));
	}

	private String fight(Creature c)
	{
		final Player me = bot.getPlayer();
		if (!c.isMonster())
		{
			return "не вышло: бить можно только мобов, " + c.getName() + " - нет";
		}
		if (c.isDead())
		{
			return "убит " + c.getName();
		}
		if (!c.isSpawned() || (me.calculateDistance3D(c) > 3000))
		{
			return "не вышло: " + c.getName() + " пропал из виду";
		}
		if (!bot.getCombat().isFighting() && !bot.getCombat().isFleeing())
		{
			if (me.calculateDistance3D(c) > 900)
			{
				return bot.go(c.getX(), c.getY(), c.getZ(), 500, "агент: к " + c.getName()) == AiMove.Result.BLOCKED ? "не вышло подойти к " + c.getName() : null;
			}
			bot.getCombat().engage(c, "агент: бьёт " + c.getName());
		}
		return null;
	}

	private Doing hunt(Player me, String line, String who, int count)
	{
		final Set<Integer> ids = new LinkedHashSet<>();
		for (String w : who.split(","))
		{
			if (AiAgentEyes.npcId(w.trim()) > 0)
			{
				ids.add(AiAgentEyes.npcId(w.trim()));
			}
		}
		if (ids.isEmpty())
		{
			return now(line, "не вышло: не знаю моба «" + who + "»");
		}
		final List<int[]> spots = new ArrayList<>();
		ids.forEach(id -> spots.addAll(Arrays.asList(AiKb.spawnsOf(id))));
		spots.sort(Comparator.comparingDouble(s -> Math.hypot(s[0] - me.getX(), s[1] - me.getY())));
		final Creature[] now = new Creature[1];
		final int[] n = new int[2];
		return goesOn(line, HUNT_MS, () ->
		{
			if (now[0] != null)
			{
				final String r = fight(now[0]);
				if (r == null)
				{
					return null;
				}
				n[0] += now[0].isDead() ? 1 : 0;
				now[0] = null;
				if (n[0] >= count)
				{
					return "убито " + n[0] + " (" + who + ")";
				}
			}
			now[0] = World.getNearestVisibleObjectInRange(me, Monster.class, SEE, m -> !m.isDead() && ids.contains(m.getId()));
			if (now[0] != null)
			{
				return null;
			}
			if (n[1] >= Math.min(8, spots.size()))
			{
				return "не вышло: " + (spots.isEmpty() ? "у моба нет мест появления в базе - его зовёт скрипт или событие" : "прошёл " + n[1] + " мест, живых «" + who + "» нет") + ", убито " + n[0];
			}
			final int[] s = spots.get(n[1]);
			final String r = me.calculateDistance2D(new Location(s[0], s[1], s[2])) < 600 ? "дошёл" : walk(me, s[0], s[1], s[2], who);
			if (r != null)
			{
				n[1]++;
				return AiHands.bad(r) && (n[1] >= Math.min(8, spots.size())) ? r : null;
			}
			return null;
		});
	}

	// ---------------------------------------------------------------- the quest engine of the bot

	/** The bot does the quest by its own engine (with the corrections of the guide) until it is over or stands at one step. */
	private Doing engine(Player me, String line, int minutes)
	{
		if (_quest <= 0)
		{
			return now(line, "не вышло: это не разбор квеста");
		}
		if (_right == Right.LAB)
		{
			final String no = bot.getQuest().force(_quest, true);
			if (!no.isEmpty())
			{
				return now(line, no.contains("done already") ? "КВЕСТ ПРОЙДЕН" : "не вышло: " + no);
			}
		}
		if (bot.getGoals().getMode() != AiGoals.Mode.HUNT)
		{
			bot.getGoals().setMode(AiGoals.Mode.HUNT, null);
		}
		_free = true;
		final Quest q = AiAgentEyes.script(_quest);
		final int[] cond =
		{
			AiAgentEyes.cond(me, q)
		};
		final int from = cond[0];
		final long[] since =
		{
			System.currentTimeMillis()
		};
		return goesOn(line, 60 * 60_000L, () ->
		{
			final QuestState st = q == null ? null : me.getQuestState(q.getName());
			final int c = AiAgentEyes.cond(me, q);
			if (((st != null) && st.isCompleted()) || ((st == null) && (cond[0] > 0)))
			{
				return "КВЕСТ ПРОЙДЕН (шаги с " + from + ")";
			}
			if (c != cond[0])
			{
				_done.add("движок: шаг " + cond[0] + " -> " + c);
				cond[0] = c;
				since[0] = System.currentTimeMillis();
			}
			if ((System.currentTimeMillis() - since[0]) < (minutes * 60_000L))
			{
				return null;
			}
			return "не вышло: бот стоит на шаге " + c + " уже " + minutes + " мин. " + String.join("; ", bot.getQuest().status()) + ". Сейчас " + AiAgentEyes.where(me);
		});
	}

	// ---------------------------------------------------------------- the roads

	/** The last walk of this character turned round and kept as a road to where it began (the owner's idea: from the monster back to the town). */
	private String wayBack(String name)
	{
		final List<int[]> pts = new ArrayList<>(_trail);
		if ((pts.size() < 4) || name.isEmpty())
		{
			return "не вышло: сначала пройди пешком от нужного места до города (go), потом wayback <название места>";
		}
		final Player me = bot.getPlayer();
		java.util.Collections.reverse(pts);
		for (int i = 1; i < pts.size(); i++)
		{
			final int[] a = pts.get(i - 1);
			final int[] b = pts.get(i);
			if (AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], me.getInstanceId()) == null)
			{
				return "не вышло: обратно этой дорогой не пройти - у " + a[0] + "," + a[1] + "," + a[2] + " спуск в одну сторону";
			}
		}
		final int[] to = pts.get(pts.size() - 1);
		final int id = AiAgentEyes.npcId(name);
		return AiLearned.addRoute(name, id, to[0], to[1], to[2], pts, me.getName(), "bot") == null ? "не вышло: дорога слишком короткая" : "дорога к «" + name + "» записана для всех ботов, точек " + pts.size();
	}

	// ---------------------------------------------------------------- the eyes

	/** One line about the character for every question. */
	String self(Player me)
	{
		return AiGroup.className(me) + ", " + AiAgentEyes.state(me) + ", в руках " + AiAct.weaponText(me) + ", адены " + me.getAdena() + ", место " + AiAgentEyes.where(me) + (me.getTarget() == null ? "" : ", в цели " + me.getTarget().getName()) + (_doing == null ? "" : ", делает: " + _doing.line()) + (_mode ? ", держит режим сам" : "");
	}

	private String say(Player me, String channel, String to, String text)
	{
		final Player who = to == null ? null : bot.findPlayer(to);
		if (text.isEmpty() || ((to != null) && (who == null)))
		{
			return "не сказал: " + (text.isEmpty() ? "пустые слова" : "нет в игре «" + to + "»");
		}
		AiAct.speak(me, channel, who, text);
		bot.noteSaid(text);
		return "сказал";
	}

	private void dbg(String message)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "AGENT", message);
		}
	}

	/** The mission lets the bot go. */
	void leave()
	{
		if (!_free)
		{
			bot.getMove().reset();
		}
		_queue.clear();
		_doing = null;
		_free = true;
	}

	void right(Right right)
	{
		_right = right;
	}
}
