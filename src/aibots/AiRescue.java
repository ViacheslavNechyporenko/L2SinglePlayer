/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Core (06.11, user: "the bot must try to finish a quest, not drop it; when it is stuck the model helps"): the rescue ladder of a
 * stuck quest. 06.11 log: 10 quests given up in 32 min, every one "no road / NPC or monsters unreachable", each banned for 3 h.
 * Now AiQuest hands the problem here instead and the quest waits (the bot hunts meanwhile) while the ladder is climbed:
 * <ol>
 * <li><b>scout</b> (no way to the NPC / the monsters): approach points around the target that geodata says lead to it, nearest
 * first, walked to by roads; reached = the trail becomes a learned route for every bot (AiLearned);</li>
 * <li><b>money</b> (the teleport costs more than the bot has): a bot nearby with money is asked (shout), the needy one walks up and
 * gets it through a real trade; nobody - the bot shouts for players and earns it itself, the quest goes on as soon as it can pay;</li>
 * <li><b>analysis</b>: the model gets the facts, what was tried and the l2db.ru walkthrough and picks the next step (and says a
 * line in character);</li>
 * <li><b>guide</b>: waits for a player to lead it (the chat already asks: "иди за мной");</li>
 * <li><b>later</b>: the quest waits a level / 30 min while the bot hunts, then everything again from the start.</li>
 * </ol>
 * {@value #MAX_CYCLES} full climbs without success = the quest is given up (as before). No core calls: body actions go through
 * AiMove, AiSocial, AiBot.
 */
final class AiRescue
{
	enum Kind
	{
		NO_WAY,
		NO_MONEY,
		TOO_STRONG,
		CONFUSED
	}

	enum Rung
	{
		SCOUT,
		ASK_BOTS,
		WAIT_MONEY,
		ANALYSE,
		WAIT_GUIDE,
		LATER
	}

	/** What AiQuest does this tick. */
	enum Outcome
	{
		/** The rescue walks the bot (scouting, to a donor). */
		MOVING,
		/** The quest waits; the bot hunts meanwhile. */
		WAITING,
		/** Try the quest again now. */
		RESUME,
		/** Ladder climbed {@value AiRescue#MAX_CYCLES} times: give the quest up. */
		GIVE_UP
	}

	private static final int MAX_CYCLES = 2;
	private static final long SCOUT_MS = 6 * 60_000;
	private static final int[] SCOUT_RADII =
	{
		1200,
		2500,
		4000
	};
	private static final int SCOUT_ARRIVE = 300;
	/** The money rung tries donors this long (a meeting itself gives up after {@value AiMeet#MEET_MS} ms). */
	private static final long DONOR_MS = 12 * 60_000;
	private static final int DONOR_RANGE = 15_000;
	/** A donor keeps at least this much after giving (its own potions, shots, teleports). */
	private static final int DONOR_KEEP = 3000;
	private static final int MONEY_SPARE = 300;
	private static final long WAIT_MONEY_MS = 20 * 60_000;
	private static final long ANALYSE_MS = 4 * 60_000;
	private static final long GUIDE_MS = 10 * 60_000;
	private static final long LATER_MS = 30 * 60_000;
	private static final long TOO_STRONG_MS = 60 * 60_000;

	private final AiBot _bot;
	private volatile AiQuestPlan.Plan _plan; // volatile: holds() is read by other bots (donor search) without the lock.
	private Kind _kind;
	private String _what = "";
	private int[] _target;
	private String _targetName = "";
	private int _fee;
	private final Deque<Rung> _rungs = new ArrayDeque<>();
	private Rung _rung;
	private long _rungSince;
	private final List<String> _tried = new ArrayList<>();
	private final Map<Integer, Integer> _cycles = new HashMap<>();
	// SCOUT
	private final Deque<int[]> _approach = new ArrayDeque<>();
	private int[] _via;
	private boolean _viaReached;
	private long _scoutSince;
	// ASK_BOTS
	private AiBot _donor;
	/** Donors whose meeting failed in this rung (not asked again). */
	private final java.util.Set<String> _refused = new java.util.HashSet<>();
	private boolean _shouted;
	private static final long SAY_GAP_MS = 10 * 60_000L;
	private long _saidAt;
	/** Core 06.11b: a target farther than this is not scouted on foot (06.11: Kirek in Elven Ruins "scouted" Gludin 160 000 away). */
	private static final int SCOUT_MAX = 15_000;
	// ANALYSE
	private volatile boolean _asked;
	private volatile String _advice;
	// LATER
	private int _laterLevel;

	AiRescue(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String message)
	{
		AiDebugLog.log(_bot.getName(), "RESCUE", message);
	}

	/** @return {@code true} while a quest problem is being worked on (no lock: other bots ask it while holding their own) */
	boolean holds()
	{
		return _plan != null;
	}

	/** For the chat persona and STATE: what the bot does about its quest problem, or {@code null}. */
	synchronized String activity()
	{
		if (_plan == null)
		{
			return null;
		}
		final String q = "квест «" + _plan.name() + "» не бросаю (" + _what + "): ";
		return switch (_rung == null ? Rung.LATER : _rung)
		{
			case SCOUT -> q + "ищу обходной путь к " + _targetName;
			case ASK_BOTS -> q + (_donor == null ? "прошу денег на телепорт" : (_bot.getMeet().activity() != null ? _bot.getMeet().activity() : "иду к " + _donor.getName() + ", он подкинет адены на телепорт"));
			case WAIT_MONEY -> q + "коплю " + _fee + " адены на телепорт, пока охочусь рядом";
			case ANALYSE -> q + "думаю, как быть дальше";
			case WAIT_GUIDE -> q + "жду, кто покажет дорогу, а пока охочусь рядом";
			case LATER -> q + "вернусь к нему чуть позже, подкачаюсь";
		};
	}

	/**
	 * AiQuest: a step cannot be done. Starts the ladder for this problem.
	 * @param target where the bot wants to get (NPC / quest monsters), or {@code null}
	 * @param fee the teleport fee the bot lacks money for (0: not a money problem)
	 * @return {@code false} if this quest already used its {@value #MAX_CYCLES} climbs (give it up)
	 */
	synchronized boolean onProblem(AiQuestPlan.Plan plan, Kind kind, String what, int[] target, String targetName, int fee)
	{
		final int cycles = _cycles.getOrDefault(plan.id(), 0);
		if (cycles >= MAX_CYCLES)
		{
			if (dbg())
			{
				dbg("quest #" + plan.id() + " " + plan.name() + ": " + what + " - the ladder was climbed " + cycles + " times, giving up");
			}
			_cycles.remove(plan.id());
			return false;
		}
		_cycles.put(plan.id(), cycles + 1);
		_plan = plan;
		_kind = kind;
		_what = what;
		_target = target;
		_targetName = (targetName == null) || targetName.isEmpty() ? "цели квеста" : targetName;
		_fee = fee;
		_tried.clear();
		_rungs.clear();
		switch (kind)
		{
			case NO_MONEY ->
			{
				_rungs.add(Rung.ASK_BOTS);
				_rungs.add(Rung.WAIT_MONEY);
				_rungs.add(Rung.ANALYSE);
				_rungs.add(Rung.LATER);
			}
			case NO_WAY ->
			{
				if (target != null)
				{
					_rungs.add(Rung.SCOUT);
				}
				_rungs.add(Rung.ANALYSE);
				_rungs.add(Rung.WAIT_GUIDE);
				_rungs.add(Rung.LATER);
			}
			case TOO_STRONG ->
			{
				_rungs.add(Rung.LATER);
			}
			case CONFUSED ->
			{
				_rungs.add(Rung.ANALYSE);
				_rungs.add(Rung.LATER);
			}
		}
		final Player player = _bot.getPlayer();
		_laterLevel = (player == null ? 1 : player.getLevel()) + (kind == Kind.TOO_STRONG ? 2 : 1);
		if (dbg())
		{
			dbg("START quest #" + plan.id() + " " + plan.name() + " (climb " + (cycles + 1) + "/" + MAX_CYCLES + "): " + kind + " - " + what + (target == null ? "" : ", target " + _targetName + " at " + target[0] + "," + target[1] + "," + target[2]) + (fee > 0 ? ", fee " + fee : "") + ", ladder " + _rungs);
		}
		_bot.event("quest", "квест «" + plan.name() + "» застрял (" + what + "), но не бросаю - пробую по-другому");
		next("start");
		return true;
	}

	/** AiQuest: the quest was finished or ended - its climbs are forgotten. */
	synchronized void questEnded(int questId)
	{
		_cycles.remove(questId);
		if ((_plan != null) && (_plan.id() == questId))
		{
			clear();
		}
	}

	private void clear()
	{
		cancelMeeting("квест больше не ждёт денег");
		_plan = null;
		_rung = null;
		_rungs.clear();
		_approach.clear();
		_via = null;
		_donor = null;
		_asked = false;
		_advice = null;
	}

	private void next(String why)
	{
		cancelMeeting("спасение квеста перешло к другому шагу");
		_refused.clear();
		if (_rung != null)
		{
			_tried.add(_rung + " (" + why + ")");
		}
		_rung = _rungs.pollFirst();
		_rungSince = System.currentTimeMillis();
		_approach.clear();
		_via = null;
		_viaReached = false;
		_donor = null;
		_shouted = false;
		_asked = false;
		_advice = null;
		if (dbg())
		{
			dbg(_rung == null ? "ladder done (" + why + ")" : "-> " + _rung + " (" + why + ")");
		}
	}

	/** The quest engine's turn: climbs the ladder. Called every quest tick while {@link #holds()}. */
	synchronized Outcome tick(Player player)
	{
		if (_plan == null)
		{
			return Outcome.RESUME;
		}
		if (_rung == null)
		{
			clear();
			return Outcome.RESUME; // Ladder done without success: one more try; the next problem counts the next climb.
		}
		final long now = System.currentTimeMillis();
		if ((_kind == Kind.NO_WAY) && (_target != null) && AiLearned.hasRouteTo(_target[0], _target[1]))
		{
			// Core 06.11b (Bezique): somebody showed the way to any bot meanwhile - every bot knows it.
			return done("the way to " + _targetName + " was learned meanwhile (" + AiLearned.taughtBy(_target[0], _target[1]) + ")");
		}
		switch (_rung)
		{
			case SCOUT:
			{
				if ((_target != null) && (Math.hypot(_target[0] - player.getX(), _target[1] - player.getY()) > SCOUT_MAX))
				{
					next("the target is " + (int) Math.hypot(_target[0] - player.getX(), _target[1] - player.getY()) + " away - not a way to scout on foot");
					return Outcome.WAITING;
				}
				return scout(player, now);
			}
			case ASK_BOTS:
			{
				return askBots(player, now);
			}
			case WAIT_MONEY:
			{
				if (player.getAdena() >= (_fee + MONEY_SPARE))
				{
					return done("has " + player.getAdena() + " adena for the " + _fee + " teleport");
				}
				if (!_shouted)
				{
					_shouted = true;
					AiSocial.shout(player, "Народ, не хватает " + Math.max(0, (_fee + MONEY_SPARE) - player.getAdena()) + " адены на телепорт к " + _targetName + " по квесту. Кто подкинет - спасибо, а я пока покачаюсь рядом.");
				}
				if ((now - _rungSince) > WAIT_MONEY_MS)
				{
					next("waited " + (WAIT_MONEY_MS / 60_000) + " min, adena " + player.getAdena() + "/" + _fee);
				}
				return Outcome.WAITING;
			}
			case ANALYSE:
			{
				final String advice = _advice;
				if (advice != null)
				{
					apply(advice);
					return _rung == null ? Outcome.RESUME : Outcome.WAITING;
				}
				if ((now - _rungSince) > ANALYSE_MS)
				{
					next("no answer from the model in " + (ANALYSE_MS / 60_000) + " min");
				}
				return Outcome.WAITING;
			}
			case WAIT_GUIDE:
			{
				if ((now - _rungSince) > GUIDE_MS)
				{
					next("nobody led the way in " + (GUIDE_MS / 60_000) + " min");
				}
				return Outcome.WAITING;
			}
			case LATER:
			default:
			{
				final long wait = _kind == Kind.TOO_STRONG ? TOO_STRONG_MS : LATER_MS;
				if ((player.getLevel() >= _laterLevel) || ((now - _rungSince) > wait))
				{
					return done(player.getLevel() >= _laterLevel ? "level " + player.getLevel() + " now" : "waited " + (wait / 60_000) + " min");
				}
				return Outcome.WAITING;
			}
		}
	}

	private Outcome done(String why)
	{
		if (dbg())
		{
			dbg("RESUME quest #" + _plan.id() + " " + _plan.name() + " after " + _rung + ": " + why);
		}
		clear();
		return Outcome.RESUME;
	}

	// ---------------------------------------------------------------- SCOUT

	private Outcome scout(Player player, long now)
	{
		final int[] t = _target;
		if (_scoutSince == 0)
		{
			_scoutSince = now;
		}
		if ((now - _rungSince) > SCOUT_MS)
		{
			_scoutSince = 0;
			next("no way found in " + (SCOUT_MS / 60_000) + " min");
			return Outcome.WAITING;
		}
		if (_via == null)
		{
			if (_approach.isEmpty() && !approachPoints(player, t))
			{
				_scoutSince = 0;
				next("no approach point leads to the target (geodata)");
				return Outcome.WAITING;
			}
			_via = _approach.pollFirst();
			_viaReached = false;
			if (_via == null)
			{
				_scoutSince = 0;
				next("every approach point tried");
				return Outcome.WAITING;
			}
			if (dbg())
			{
				dbg("SCOUT via " + _via[0] + "," + _via[1] + "," + _via[2] + " (" + (int) Math.hypot(_via[0] - t[0], _via[1] - t[1]) + " from " + _targetName + "), " + _approach.size() + " more");
			}
		}
		if (Math.hypot(t[0] - player.getX(), t[1] - player.getY()) <= SCOUT_ARRIVE)
		{
			final List<int[]> trail = AiMove.playerTrail(player, _scoutSince);
			final AiLearned.Route route = AiLearned.addRoute(_targetName, 0, t[0], t[1], t[2], trail, _bot.getName(), "bot");
			_bot.event("route", "нашёл" + _bot.getPersona().g("", "а") + " дорогу к " + _targetName + " сам" + _bot.getPersona().g("", "а") + (route != null ? " - запомнил" + _bot.getPersona().g("", "а") + " её для всех" : ""));
			_scoutSince = 0;
			return done("scouted the way to " + _targetName + (route != null ? " (learned route, " + route.pts().size() + " points)" : ""));
		}
		final int[] goal = _viaReached ? t : _via;
		_bot.getHunt().setHunting(false); // The autoplay would keep fighting instead of walking.
		final AiMove.Result r = _bot.getMove().go(goal[0], goal[1], goal[2], _viaReached ? SCOUT_ARRIVE - 50 : 250, "help: разведка пути к " + _targetName);
		if (r == AiMove.Result.ARRIVED)
		{
			if (!_viaReached)
			{
				_viaReached = true;
				if (dbg())
				{
					dbg("SCOUT reached the approach point " + _via[0] + "," + _via[1] + " - on to " + _targetName);
				}
			}
		}
		else if (r == AiMove.Result.BLOCKED)
		{
			if (dbg())
			{
				dbg("SCOUT blocked " + (_viaReached ? "after the approach point" : "on the way to the approach point") + " " + _via[0] + "," + _via[1] + " - next one");
			}
			_bot.getMove().reset();
			_via = null;
		}
		return Outcome.MOVING;
	}

	/** Points on rings around the target that geodata says lead to it (walkable height, a path to the target), nearest to the bot first. */
	private boolean approachPoints(Player player, int[] t)
	{
		final List<int[]> found = new ArrayList<>();
		for (int r : SCOUT_RADII)
		{
			for (int i = 0; i < 8; i++)
			{
				final double a = (Math.PI * 2 * i) / 8;
				final int x = t[0] + (int) (Math.cos(a) * r);
				final int y = t[1] + (int) (Math.sin(a) * r);
				final int z = AiMove.groundZ(x, y, t[2]);
				if (AiMove.reach(x, y, z, t[0], t[1], t[2], player.getInstanceId()) != null)
				{
					found.add(new int[]
					{
						x,
						y,
						z
					});
				}
			}
		}
		found.sort((p, q) -> Double.compare(Math.hypot(p[0] - player.getX(), p[1] - player.getY()), Math.hypot(q[0] - player.getX(), q[1] - player.getY())));
		while (found.size() > 6)
		{
			found.remove(found.size() - 1);
		}
		_approach.addAll(found);
		if (dbg())
		{
			dbg("SCOUT: " + found.size() + " approach point(s) around " + _targetName + " lead to it");
		}
		return !found.isEmpty();
	}

	// ---------------------------------------------------------------- ASK_BOTS

	private Outcome askBots(Player player, long now)
	{
		final int need = (_fee + MONEY_SPARE) - (int) Math.min(Integer.MAX_VALUE, player.getAdena());
		if (need <= 0)
		{
			return done("has the money now (" + player.getAdena() + ")");
		}
		final AiMeet.Meeting meeting = AiMeet.of(_bot);
		if ((meeting != null) && (meeting.asker == _bot))
		{
			return Outcome.MOVING; // 06.11: AiMeet drives both bots - walk to each other, fight and help on the way, trade.
		}
		if (_donor != null)
		{
			// The meeting with this donor is over and the money did not come.
			final AiMeet.Meeting last = AiMeet.lastOf(_bot);
			if (dbg())
			{
				dbg("meeting with " + _donor.getName() + " ended without the money: " + (last == null ? "?" : last.why));
			}
			if ((last == null) || !last.askerFault)
			{
				_refused.add(_donor.getName());
			}
			_donor = null;
		}
		if ((now - _rungSince) > DONOR_MS)
		{
			next("no donor reached in " + (DONOR_MS / 60_000) + " min");
			return Outcome.WAITING;
		}
		_donor = findDonor(player, need);
		if (_donor == null)
		{
			next("no free bot with " + (need + DONOR_KEEP) + "+ adena within " + DONOR_RANGE + (_refused.isEmpty() ? "" : " (tried " + _refused + ")"));
			return Outcome.WAITING;
		}
		final Player d = _donor.getPlayer();
		AiSocial.shout(player, _donor.getName() + ", выручишь? Не хватает " + need + " адены на телепорт к " + _targetName + ". Пойдём навстречу?");
		if (d != null)
		{
			AiSocial.shout(d, "Ладно, " + player.getName() + ", иду навстречу - подкину " + need + ".");
		}
		if (dbg())
		{
			dbg("ASK " + _donor.getName() + " for " + need + " adena (has " + (d == null ? "?" : d.getAdena()) + ", " + (d == null ? "?" : (int) d.calculateDistance2D(player)) + " away) - meeting");
		}
		AiMeet.start(_bot, _donor, need, "на телепорт к " + _targetName);
		return Outcome.MOVING;
	}

	/** The rescue moved on: a meeting this bot asked for ends. */
	private void cancelMeeting(String why)
	{
		final AiMeet.Meeting m = AiMeet.of(_bot);
		if ((m != null) && (m.asker == _bot))
		{
			AiMeet.cancel(_bot, why);
		}
	}

	/**
	 * Nearest bot that is not busy (no party, no rescue of its own, no meeting, no player's order, alive) and has the money plus
	 * {@value #DONOR_KEEP} to keep; not one whose meeting already failed in this rung.
	 */
	private AiBot findDonor(Player player, int need)
	{
		AiBot best = null;
		double bestD = DONOR_RANGE;
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((b == _bot) || (p == null) || !b.isSpawned() || p.isDead() || p.isInParty() || b.getRescue().holds() || (p.getAdena() < (need + DONOR_KEEP)) || _refused.contains(b.getName()) || (AiMeet.of(b) != null) || b.getBuffs().isDealing() || b.getGoals().hasStep() || (b.getGoals().getMode() != AiGoals.Mode.HUNT) || b.isEscaping() || AiCompanion.serving(b))
			{
				continue; // Companion (09.12, owner quiz): on service she is no donor, even in a moment of HUNT between her service modes.
			}
			final double d = p.calculateDistance2D(player);
			if (d < bestD)
			{
				bestD = d;
				best = b;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- ANALYSE (the model decides)

	/** AiLife: the model's turn is wanted (the ANALYSE rung, not asked yet). */
	synchronized boolean analysisDue()
	{
		return (_plan != null) && (_rung == Rung.ANALYSE) && !_asked;
	}

	/** AiLife (decision lane): asks the model what to do. @return {@code false} if the request was refused (asked again later) */
	synchronized boolean analyse(AiLlm llm)
	{
		final Player player = _bot.getPlayer();
		if ((player == null) || (_plan == null))
		{
			return false;
		}
		final String system = AiLlm.world() + AiLlm.persona(_bot, null) + "\nТы застрял на квесте и решаешь, что делать дальше. Бросать квест нельзя - выбери следующий шаг из списка по фактам.";
		final StringBuilder user = new StringBuilder();
		user.append("Квест: «").append(_plan.name()).append("» (#").append(_plan.id()).append(").\n");
		user.append("Что не выходит: ").append(_what).append('\n');
		user.append("Куда нужно: ").append(_targetName).append(_target == null ? "" : " (" + _target[0] + "," + _target[1] + ")").append("; я стою: ").append(AiRoutes.areaName(player.getX(), player.getY())).append(".\n");
		user.append("Уровень ").append(player.getLevel()).append(", адены ").append(player.getAdena()).append(_fee > 0 ? ", телепорт стоит " + _fee : "").append(".\n");
		user.append("Уже пробовал: ").append(_tried.isEmpty() ? "ничего" : String.join("; ", _tried)).append('\n');
		final String walk = AiLore.walkthrough(_plan.id());
		if ((walk != null) && !walk.isBlank())
		{
			user.append("Прохождение (l2db.ru): ").append(AiChronicle.cut(walk, 900)).append('\n');
		}
		user.append("Варианты action: scout - поискать обходной путь самому; money - попросить денег на телепорт у ботов и игроков; guide - ждать, кто проведёт; later - вернуться к квесту через уровень; give_up - бросить (только если квест невозможен).\n");
		user.append("Ответь JSON: action (одно из scout, money, guide, later, give_up) и say - одна короткая фраза в чат от первого лица, в своём характере, о том, что делаешь.");
		final String schema = "{\"type\":\"object\",\"properties\":{\"action\":{\"type\":\"string\",\"enum\":[\"scout\",\"money\",\"guide\",\"later\",\"give_up\"]},\"say\":{\"type\":\"string\"}},\"required\":[\"action\",\"say\"]}";
		final AiQuestPlan.Plan asked = _plan;
		final boolean ok = llm.requestDecision(_bot.getName(), "QUEST RESCUE", system, user.toString(), schema, 0.5, 120, json ->
		{
			synchronized (AiRescue.this)
			{
				if (_plan != asked)
				{
					return;
				}
				final String action = json == null ? "" : AiData.getString(json, "action", "");
				final String say = json == null ? "" : AiData.getString(json, "say", "");
				// Core 06.11b (user: "they all keep saying they cannot find the way"): the model's thought goes to the local chat only
				// when a real player stands near enough to read it, and at most every 10 minutes.
				final Player me = _bot.getPlayer();
				if (!say.isBlank() && (me != null) && ((System.currentTimeMillis() - _saidAt) > SAY_GAP_MS) && AiSocial.realPlayerNear(me, 1500))
				{
					_saidAt = System.currentTimeMillis();
					AiSocial.sayNear(me, say);
				}
				_advice = action.isEmpty() ? "none" : action;
			}
		});
		if (ok)
		{
			_asked = true;
			if (dbg())
			{
				dbg("ANALYSE asked the model (tried: " + _tried + ")");
			}
		}
		return ok;
	}

	/** The model's choice becomes the next rung (a rung already tried in this climb is not repeated). */
	private void apply(String advice)
	{
		final Rung pick = switch (advice)
		{
			case "scout" -> _target != null ? Rung.SCOUT : null;
			case "money" -> _fee > 0 ? Rung.ASK_BOTS : Rung.WAIT_MONEY;
			case "guide" -> Rung.WAIT_GUIDE;
			case "later" -> Rung.LATER;
			default -> null;
		};
		if (dbg())
		{
			dbg("ANALYSE: the model says \"" + advice + "\"" + (pick == null ? "" : " -> " + pick));
		}
		if ("give_up".equals(advice))
		{
			_rungs.clear();
			_rungs.add(Rung.LATER); // Not given up at once: it waits a level, then the next climb decides.
		}
		else if ((pick != null) && _tried.stream().noneMatch(s -> s.startsWith(pick.name())))
		{
			_rungs.remove(pick);
			_rungs.addFirst(pick);
		}
		next("model: " + advice);
	}
}
