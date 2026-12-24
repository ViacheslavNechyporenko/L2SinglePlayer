/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0093 (owner 21.12: "I want the neural net itself to do whatever I ask"): the body of AiHands - what a bot sees around it and the simple
 * movements of a player's character: steps to a side, a place next to somebody, a circle, a turn, run / walk, a target, a wait.
 * A "body" file: core calls are allowed here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.network.serverpackets.StopRotation;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * One simple movement (the step BODY of AiGoals): {@link #begin} orders it, {@link #tick} says what it came to - only what the game shows:
 * where the character really stands now. A way is taken by the geodata (AiMove), nothing goes through a wall.
 */
final class AiHandsBody
{
	private static final int EYES = 1500;
	private static final int EYES_ROWS = 14;
	/** A place is reached this near (game units). */
	private static final int NEAR = 30;
	private static final int ORDERS = 4;
	private static final int CIRCLE_POINTS = 10;

	private final AiBot _bot;
	private final AiHands.Move _move;
	private final Player _of;
	private final Creature _about;
	private final long _since = System.currentTimeMillis();
	private final List<int[]> _way = new ArrayList<>();
	private final int _fromX;
	private final int _fromY;
	private int _orders;
	private boolean _road;
	private String _outcome;
	private String _clipped = "";

	private AiHandsBody(AiBot bot, AiHands.Move move, Player asker)
	{
		final Player me = bot.getPlayer();
		_bot = bot;
		_move = move;
		_of = asker;
		_fromX = me.getX();
		_fromY = me.getY();
		_about = move.of().isEmpty() ? null : find(me, asker, move.of());
	}

	/** Orders the movement. @param asker name of the player who asked ({@link AiHands#ASKER} in the step means him) */
	static AiHandsBody begin(AiBot bot, String spec, int steps, String asker)
	{
		final AiHandsBody b = new AiHandsBody(bot, AiHands.Move.parse(spec, steps), bot.findPlayer(asker));
		b._outcome = b.order(bot.getPlayer());
		return b;
	}

	/** Somebody near by name; the asker by his name or {@link AiHands#ASKER}. */
	static Creature find(Player me, Player asker, String name)
	{
		if ((asker != null) && (name.equals(AiHands.ASKER) || name.equalsIgnoreCase(asker.getName())))
		{
			return asker;
		}
		final Creature c = AiAct.findCreature(me, name);
		return c == me ? null : c;
	}

	// ---------------------------------------------------------------- the movement

	private String order(Player me)
	{
		final String verb = _move.verb();
		if (!_move.of().isEmpty() && (_about == null))
		{
			return "не вышло: не вижу рядом «" + _move.of() + "»";
		}
		if (me.isSitting() && !verb.equals("wait") && !verb.equals("target"))
		{
			me.standUp();
		}
		final int dist = _move.steps() * AiHands.STEP;
		switch (verb)
		{
			case "wait":
			{
				return null;
			}
			case "run":
			case "slow":
			{
				_bot.pace(verb.equals("run"));
				return me.isRunning() == verb.equals("run") ? (verb.equals("run") ? "теперь бегом" : "теперь шагом") : "не вышло сменить шаг";
			}
			case "target":
			{
				me.setTarget(_about);
				return (_about != null) && (me.getTarget() == _about) ? "в цели: " + _about.getName() : "не взял цель";
			}
			case "turn":
			{
				final int base = _about != null ? LocationUtil.calculateHeadingFrom(me, _about) : AiHands.turned(me.getHeading(), _move.dir());
				face(me, base);
				return "повернулся" + (_about != null ? " к " + _about.getName() : " " + AiHands.dirWords(_move.dir()));
			}
			case "circle":
			{
				if (_about == null)
				{
					return "не вышло: вокруг кого идти?";
				}
				final int radius = Math.max(80, Math.min(600, dist));
				final double start = Math.atan2(me.getY() - _about.getY(), me.getX() - _about.getX());
				for (int i = 1; i <= CIRCLE_POINTS; i++)
				{
					final double a = start + (((_move.dir().startsWith("left") ? -1 : 1) * 2 * Math.PI * i) / CIRCLE_POINTS);
					_way.add(new int[]
					{
						_about.getX() + (int) (Math.cos(a) * radius),
						_about.getY() + (int) (Math.sin(a) * radius)
					});
				}
				break;
			}
			case "walk":
			{
				// From where it stands to a side - its own, or as the named one looks («левее» in the mouth of the player).
				_way.add(AiHands.shift(me.getX(), me.getY(), _about != null ? _about.getHeading() : me.getHeading(), _move.dir(), dist));
				break;
			}
			case "stand":
			{
				if (_about == null)
				{
					return "не вышло: рядом с кем встать?";
				}
				_way.add(AiHands.shift(_about.getX(), _about.getY(), _about.getHeading(), _move.dir(), Math.max(NEAR, dist)));
				break;
			}
			case "near":
			case "away":
			{
				if (_about == null)
				{
					return "не вышло: к кому или от кого?";
				}
				final double d = Math.max(1, me.calculateDistance2D(_about));
				final double want = verb.equals("near") ? Math.min(d, Math.max(40, dist)) : d + dist;
				_way.add(new int[]
				{
					_about.getX() + (int) (((me.getX() - _about.getX()) / d) * want),
					_about.getY() + (int) (((me.getY() - _about.getY()) / d) * want)
				});
				break;
			}
			default:
			{
				return "не вышло: нет такого движения «" + verb + "»";
			}
		}
		return me.isMovementDisabled() && !me.isSitting() ? "не вышло: не могу двигаться (обездвижен)" : null;
	}

	private static void face(Player me, int heading)
	{
		me.stopMove(null);
		me.setHeading(heading);
		me.broadcastPacket(new StopRotation(me.getObjectId(), heading, 0));
	}

	/** @return what it came to, {@code null} - it goes on */
	String tick()
	{
		final Player me = _bot.getPlayer();
		if ((_outcome != null) || (me == null))
		{
			return _outcome == null ? "не вышло: я не в игре" : _outcome;
		}
		if (_move.verb().equals("wait"))
		{
			return (System.currentTimeMillis() - _since) >= (_move.steps() * 1000L) ? "подождал " + _move.steps() + " с" : null;
		}
		if (_way.isEmpty())
		{
			return done(me);
		}
		final int[] p = _way.get(0);
		if (Math.hypot(me.getX() - p[0], me.getY() - p[1]) <= (_way.size() > 1 ? 70 : NEAR))
		{
			_way.remove(0);
			_orders = 0;
			_road = false;
			return _way.isEmpty() ? done(me) : tick();
		}
		if (_road)
		{
			final AiMove.Result r = _bot.go(p[0], p[1], AiMove.groundZ(p[0], p[1], me.getZ()), NEAR, "просьба: " + _move.words());
			return r == AiMove.Result.MOVING ? null : skip(me, r == AiMove.Result.ARRIVED);
		}
		if (me.isMoving() || me.isCastingNow() || me.isSitting())
		{
			return null; // On its way, or still getting up.
		}
		if (++_orders > ORDERS)
		{
			return skip(me, false);
		}
		final int z = AiMove.groundZ(p[0], p[1], me.getZ());
		final String way = AiMove.reach(me.getX(), me.getY(), me.getZ(), p[0], p[1], z, me.getInstanceId());
		if ("direct".equals(way) || "no geodata".equals(way))
		{
			me.getAI().setIntentionMoveTo(new Location(p[0], p[1], z));
		}
		else if (way != null)
		{
			_road = true;
			_bot.getMove().reset();
			_bot.go(p[0], p[1], z, NEAR, "просьба: " + _move.words());
		}
		else
		{
			// A wall or a cliff: as far as one can walk straight.
			final Location to = GeoEngine.getInstance().getValidLocation(me.getX(), me.getY(), me.getZ(), p[0], p[1], z, me.getInstanceId());
			if (Math.hypot(to.getX() - me.getX(), to.getY() - me.getY()) < NEAR)
			{
				return skip(me, false);
			}
			_clipped = ", дальше стена или обрыв";
			p[0] = to.getX();
			p[1] = to.getY();
			me.getAI().setIntentionMoveTo(to);
		}
		return null;
	}

	/** The point is over; a circle goes on past a point it cannot reach. */
	private String skip(Player me, boolean reached)
	{
		_way.remove(0);
		_orders = 0;
		_road = false;
		if (!reached)
		{
			_clipped = ", дальше не пройти";
		}
		return _way.isEmpty() ? done(me) : null;
	}

	/** The truth of the walk: how far it really came and where it stands. */
	private String done(Player me)
	{
		final int went = AiHands.steps(Math.hypot(me.getX() - _fromX, me.getY() - _fromY));
		final boolean circle = _move.verb().equals("circle");
		if ((went == 0) && !circle && !_move.verb().equals("near") && !_move.verb().equals("stand"))
		{
			return "не сдвинулся с места" + (_clipped.isEmpty() ? "" : _clipped);
		}
		if ((_about != null) && (_move.verb().equals("near") || _move.verb().equals("stand")))
		{
			face(me, LocationUtil.calculateHeadingFrom(me, _about));
		}
		final Creature seen = _about != null ? _about : _of;
		return (circle ? "обошёл круг вокруг " + _about.getName() : "прошёл " + went + " шагов (" + _move.words() + ")") + _clipped + (seen == null ? "" : ". Теперь до " + seen.getName() + " " + AiHands.steps(me.calculateDistance2D(seen)) + " шагов, я от него " + AiHands.side(seen.getX(), seen.getY(), seen.getHeading(), me.getX(), me.getY()));
	}

	// ---------------------------------------------------------------- the eyes

	/** What the bot sees: itself, who is around (where from it, where from the asker), how far one can walk to every side. */
	static String eyes(AiBot bot, Player asker, String goal)
	{
		final Player me = bot.getPlayer();
		final StringBuilder sb = new StringBuilder(1200);
		final WorldObject target = me.getTarget();
		sb.append("Ты: HP ").append((int) me.getCurrentHpPercent()).append("%, MP ").append((int) me.getCurrentMpPercent()).append("%, ").append(me.isSitting() ? "сидишь" : me.isMoving() ? "идёшь" : "стоишь").append(me.isRunning() ? ", ходишь бегом" : ", ходишь шагом").append(me.isInCombat() ? ", в бою" : "").append(", в цели ").append(target == null ? "никого" : target.getName()).append(", адены ").append(me.getAdena()).append(", у города ").append(AiKb.townName(AiRoutes.nearestTownAnyDistance(me.getX(), me.getY()))).append('\n');
		if (asker == null)
		{
			sb.append("Игрока, который просит, рядом нет.\n");
		}
		sb.append("Вокруг (шаг = ").append(AiHands.STEP).append(" единиц; стороны - куда повёрнут персонаж):\n");
		final Predicate<Creature> seen = c -> (c != me) && !(c instanceof Door) && (!c.isInvisible() || (c == asker)); // A GM who asks may be hidden.
		final List<Creature> near = new ArrayList<>(World.getVisibleObjectsInRange(me, Creature.class, EYES, seen));
		near.sort(Comparator.comparingDouble(c -> c == asker ? -1 : me.calculateDistance2D(c)));
		int rows = 0;
		for (Creature c : near)
		{
			if (rows++ >= EYES_ROWS)
			{
				sb.append("- и ещё ").append(near.size() - EYES_ROWS).append('\n');
				break;
			}
			sb.append("- ").append(who(c, me, asker, goal)).append(": ").append(AiHands.steps(me.calculateDistance2D(c))).append(" шагов, ").append(AiHands.side(me.getX(), me.getY(), me.getHeading(), c.getX(), c.getY())).append(" от тебя");
			if (c == asker)
			{
				sb.append("; ты от него ").append(AiHands.side(c.getX(), c.getY(), c.getHeading(), me.getX(), me.getY()));
			}
			else if (asker != null)
			{
				sb.append(", ").append(AiHands.side(asker.getX(), asker.getY(), asker.getHeading(), c.getX(), c.getY())).append(" от игрока");
			}
			sb.append(c.isDead() ? ", мёртв" : c.getTarget() == me ? ", смотрит на тебя" : "").append(c.isMoving() ? ", идёт" : "").append('\n');
		}
		if (near.isEmpty())
		{
			sb.append("- никого\n");
		}
		final List<String> loot = new ArrayList<>();
		for (Item i : World.getVisibleObjectsInRange(me, Item.class, 600, Item::isSpawned))
		{
			if (loot.size() < 6)
			{
				loot.add(i.getName() + " " + AiHands.steps(me.calculateDistance2D(i)) + " шагов");
			}
		}
		if (!loot.isEmpty())
		{
			sb.append("На земле: ").append(String.join(", ", loot)).append('\n');
		}
		final List<String> free = new ArrayList<>();
		for (String dir : AiHands.SIDES)
		{
			final int[] p = AiHands.shift(me.getX(), me.getY(), me.getHeading(), dir, 20 * AiHands.STEP);
			final Location to = GeoEngine.getInstance().getValidLocation(me.getX(), me.getY(), me.getZ(), p[0], p[1], AiMove.groundZ(p[0], p[1], me.getZ()), me.getInstanceId());
			final int n = AiHands.steps(Math.hypot(to.getX() - me.getX(), to.getY() - me.getY()));
			if (n < 20)
			{
				free.add(AiHands.dirWords(dir) + " " + n);
			}
		}
		sb.append(free.isEmpty() ? "Свободно на 20 шагов во все стороны.\n" : "Прямо пройти можно (шагов): " + String.join(", ", free) + "; в остальные стороны 20 и больше.\n");
		final AiAct.Dialog dialog = AiAct.dialog(bot);
		if (dialog != null)
		{
			sb.append(dialog.forPrompt()).append('\n');
		}
		return sb.toString();
	}

	private static String who(Creature c, Player me, Player asker, String goal)
	{
		if (c instanceof Player p)
		{
			if (p == asker)
			{
				return p.getName() + " (игрок, который просит)";
			}
			// Another live player is named only when the request itself names him.
			final boolean live = !AiBotManager.getInstance().isBot(p);
			return live && !goal.toLowerCase(Locale.ROOT).contains(p.getName().toLowerCase(Locale.ROOT)) ? "другой живой игрок" : p.getName() + " (" + AiGroup.className(p) + " " + p.getLevel() + (me.isInParty() && (me.getParty() == p.getParty()) ? ", из твоей пати" : "") + ")";
		}
		if (c instanceof Summon)
		{
			return c.getName() + " (питомец)";
		}
		return c.getName() + (c.isMonster() ? " (моб " + c.getLevel() + ", HP " + (int) c.getCurrentHpPercent() + "%)" : c instanceof Npc ? " (NPC)" : "");
	}

	/** Active skills of the bot by name (the list for "how"). */
	static List<String> skills(Player me)
	{
		final List<String> out = new ArrayList<>();
		for (Skill s : me.getAllSkills())
		{
			if (!s.isPassive() && !s.isGMSkill())
			{
				out.add(s.getName());
			}
		}
		return out;
	}

	/** Why this may not be done to that one, {@code null} - it may: no blow and no curse at a player (that is an order of the fight). */
	static String refusal(AiBot bot, String action, String skillName, String targetName)
	{
		final Player me = bot.getPlayer();
		if ((me == null) || !(action.equals("attack") || action.equals("use_skill")))
		{
			return null;
		}
		final Creature at = targetName.isBlank() ? me.getTarget() instanceof Creature c ? c : null : AiAct.findCreature(me, targetName);
		if (!(at instanceof Player) && !(at instanceof Summon))
		{
			return null;
		}
		if (action.equals("attack"))
		{
			return "не нападаю на игроков этим способом - только по прямому приказу «напади на …»";
		}
		final String q = AiKb.norm(skillName);
		for (Skill s : me.getAllSkills())
		{
			final String n = AiKb.norm(s.getName());
			if (!q.isEmpty() && (n.equals(q) || n.contains(q) || q.contains(n)) && (at != me) && (s.isDebuff() || s.isDamage() || (s.getEffectPoint() < 0)))
			{
				return "не бью игроков умением " + s.getName() + " - только по прямому приказу «напади на …»";
			}
		}
		return null;
	}

	/** The fight it was told to start is over: nobody alive in the target. */
	static String fight(AiBot bot)
	{
		final Player me = bot.getPlayer();
		return (me != null) && (me.getTarget() instanceof Creature c) && !c.isDead() && (c != me) && c.isMonster() ? "ещё бью " + c.getName() + ", у него HP " + (int) c.getCurrentHpPercent() + "%" : null;
	}
}
