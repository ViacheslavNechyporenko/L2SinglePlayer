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

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.holders.player.Duel;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * Phase 2b (user 06.11): duels and PvP between the bots and with players - "meeting a man or a bot within talk range, a bot may
 * start a PvP by flag, throw a duel, or, if evil, try to PK". Decision file: getters of the core; duels through {@link AiSocial}
 * (the core's own duel: countdown, HP restored at the end), fights through {@link AiCombat}.
 * <ul>
 * <li><b>Duel</b> - a sociable bot offers it now and then to someone of its level (±5) within {@value #TALK_RANGE}; a bot answers
 * by character (sociability, bravery, friendship; busy - no), a real player gets the game's duel window. A player's challenge to a
 * bot comes through hook H6 and is answered the same way. Both stop and wait for the countdown, fight, and say "gg".</li>
 * <li><b>PvP by flag</b> - an aggressive bot offers «пвп?»: a bot accepts by courage and both attack at once (both flagged, no
 * karma), to the death (the user); a real player answers with his first hit (AiCombat.decide fights then for sure). A flagged
 * (purple) passer-by is fair game for an aggressive bot.</li>
 * <li><b>PK</b> - the predator stance (AiCombat.huntRedOrPk, life.ini PkPerHour / PkPlayers = any).</li>
 * </ul>
 * Rare by default (life.ini DuelPerHour 0.5, PvpPerHour 0.25 while someone fitting is near, scaled by character); a pair once per
 * {@value #PAIR_GAP_MS} ms, a bot at most once per {@value #OWN_GAP_MS} ms; never in town, in a party fight, on a player's command.
 */
final class AiPvp
{
	static final int MIN_LEVEL = 20;
	static final int TALK_RANGE = 600;
	static final int LEVEL_BAND = 5;
	static final long CHECK_MS = 30_000;
	static final long PAIR_GAP_MS = 3_600_000;
	static final long OWN_GAP_MS = 1_200_000;
	static final long ANSWER_MS = 30_000;
	static final long DUEL_WAIT_MS = 25_000;
	static final long WALK_MS = 30_000;

	enum Kind
	{
		DUEL,
		PVP
	}

	/** An offer the bot made (or accepted) and waits on. */
	private static final class Offer
	{
		final Kind kind;
		final String other;
		final boolean otherBot;
		final boolean mine;
		final long at = System.currentTimeMillis();
		boolean agreed;

		Offer(Kind kind, String other, boolean otherBot, boolean mine)
		{
			this.kind = kind;
			this.other = other;
			this.otherBot = otherBot;
			this.mine = mine;
		}
	}

	private final AiBot _bot;
	private volatile Offer _offer;
	private volatile String _duelWith;
	private volatile long _duelSince;
	private volatile boolean _duelFought;
	/** 1 won, -1 lost, 0 interrupted (AiCombat at the end of the duel fight). */
	private volatile int _duelResult;
	private final Map<String, Long> _pairGap = new ConcurrentHashMap<>();
	private long _nextCheck = System.currentTimeMillis() + Rnd.get(60_000, 300_000);
	private long _ownUntil;
	private int _duels;
	private int _duelWins;
	private int _pvps;
	private String _last = "";

	AiPvp(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "PVP", text);
	}

	private void note(String text)
	{
		_last = text;
		_bot.event("pvp", text);
		if (dbg())
		{
			dbg(text);
		}
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}

	private static String key(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	private AiPersona.Traits traits()
	{
		final AiPersona.Traits t = _bot.getPersona().traits();
		return t != null ? t : new AiPersona.Traits(0.5, 0.5, 0.5, 0.5, 0.5, 0.5, 0);
	}

	/** A monster is on him (he is busy with a mob, not a time to talk). */
	private static boolean fightingMob(Player o)
	{
		return World.getNearestVisibleObjectInRange(o, org.l2jmobius.gameserver.entity.actor.instance.Monster.class, 500, m -> AiBot.onMe(m, o)) != null;
	}

	/** Free for a duel / PvP: hunting on its own, healthy, nothing else running, not in town or a party. */
	private boolean free(Player p)
	{
		final AiGoals goals = _bot.getGoals();
		return (p != null) && !p.isDead() && !p.isTeleporting() && !_bot.isEscaping() && !goals.hasStep() && (goals.getMode() == AiGoals.Mode.HUNT) && !goals.isOnTrip() && !_bot.getCombat().isFighting() && !_bot.getCombat().isFleeing() && !_bot.isUnderAttack() && !_bot.getBuffs().isDealing() && !p.isInParty() && !p.isInsideZone(ZoneId.PEACE) && !p.isInDuel() && !p.isInOlympiadMode() && !p.isOnEvent() && (p.getCurrentHpPercent() >= 80) && (p.getCurrentMp() >= (p.getMaxMp() * 0.5)) && (p.getLevel() >= MIN_LEVEL) && (p.getKarma() == 0) && !_bot.getMeet().active();
	}

	// ---------------------------------------------------------------- tick (3 s): duel hold and fight

	/** @return true while a duel is being set up (both stand) - the tick is taken */
	boolean tick(Player p)
	{
		if (p == null)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		// 1. In a duel (any: offered by it, by a bot, by a player) - fight it once the countdown is over.
		if (p.isInDuel())
		{
			final Player opp = AiSocial.duelOpponent(p);
			if (opp == null)
			{
				return false;
			}
			if (_duelWith == null)
			{
				_duelWith = opp.getName();
				_duelSince = now;
				_duelFought = false;
			}
			if ((p.getDuelState() == Duel.DUELSTATE_DUELLING) && !_bot.getCombat().isDueling() && (opp.getDuelState() == Duel.DUELSTATE_DUELLING))
			{
				_duelFought = true;
				_bot.getCombat().duel(opp, "дуэль с " + opp.getName());
				return true; // AiCombat drives the body from now on.
			}
			if (!_duelFought)
			{
				_bot.setHunting(false);
				_bot.halt();
				return true; // The countdown.
			}
			return false;
		}
		if (_duelWith != null)
		{
			duelOver(p);
		}
		// 2. An agreed offer: walk up and start the duel / the fight.
		final Offer o = _offer;
		if (o == null)
		{
			return false;
		}
		final Player other = _bot.findPlayer(o.other);
		if ((other == null) || other.isDead() || ((now - o.at) > (o.agreed ? WALK_MS + ANSWER_MS : ANSWER_MS)) || _bot.isUnderAttack() || p.isDead())
		{
			if (o.mine && !o.agreed && (other != null) && !o.otherBot && (o.kind == Kind.PVP) && ((now - o.at) > ANSWER_MS))
			{
				note(o.other + " не ответил на вызов на PvP");
			}
			_offer = null;
			return false;
		}
		if (!o.agreed)
		{
			return false; // Waiting for the answer (bot: scheduled; player: his hit / his duel window).
		}
		if (o.kind == Kind.PVP)
		{
			_offer = null;
			_bot.getCombat().engage(other, "PvP по флагу с " + other.getName());
			return false;
		}
		// Duel: the one who offered walks up to 200 and starts it.
		if (!o.mine)
		{
			_bot.setHunting(false);
			_bot.halt();
			return true;
		}
		if (p.calculateDistance2D(other) > 200)
		{
			_bot.setHunting(false);
			_bot.go(other.getX(), other.getY(), other.getZ(), 150, "идёт на дуэль к " + other.getName());
			return true;
		}
		if (p.isInCombat() || other.isInCombat())
		{
			_bot.setHunting(false);
			_bot.halt();
			return true; // The core allows a duel 15 s after the last hit (combat stance) - wait for both.
		}
		_offer = null;
		if (!AiSocial.startDuel(p, other))
		{
			note("дуэль с " + other.getName() + " не началась (место или состояние не позволяют)");
			return false;
		}
		_duelWith = other.getName();
		_duelSince = now;
		_duelFought = false;
		final AiBot ob = AiBotManager.getInstance().getBot(other.getName());
		if (ob != null)
		{
			ob.getPvp().clearOffer();
		}
		return true;
	}

	void clearOffer()
	{
		_offer = null;
	}

	void duelResult(int result)
	{
		_duelResult = result;
	}

	private void duelOver(Player p)
	{
		final String opp = _duelWith;
		_duelWith = null;
		if (!_duelFought)
		{
			return;
		}
		final int result = _duelResult;
		_duelResult = 0;
		final boolean won = result > 0;
		_duels++;
		if (won)
		{
			_duelWins++;
		}
		if (result == 0)
		{
			note("дуэль с " + opp + " прервалась");
			_bot.getGoals().setMode(_bot.getGoals().getMode(), _bot.getGoals().getModePlayer());
			return;
		}
		_bot.getPersona().adjust(opp, 3, 2, null);
		if (AiSocial.realPlayerNear(p, 1500) || (Rnd.get(3) == 0))
		{
			final String line = won ? pick("gg", "gg, хорошо бился", "неплохо, но я сильнее", "gg wp") : pick("gg, сильный", "gg, в следующий раз отыграюсь", "ну ты зверь, gg");
			ThreadPool.schedule(() -> AiSocial.sayNear(p, line), Rnd.get(1500, 3500));
		}
		note("дуэль с " + opp + ": " + (won ? "победил" : "проиграл"));
		AiChronicle.note(_bot.getName(), _bot.getName() + (won ? _bot.getPersona().g(" победил", " победила") : _bot.getPersona().g(" проиграл", " проиграла")) + " в дуэли " + opp, 1);
		_bot.getGoals().setMode(_bot.getGoals().getMode(), _bot.getGoals().getModePlayer()); // Back to the hunt.
	}

	// ---------------------------------------------------------------- slow: meet someone, offer

	/** Every {@value #CHECK_MS} ms: someone of its level within talk range - a duel / a PvP by flag / a flagged passer-by. */
	void slowTick(Player p)
	{
		final long now = System.currentTimeMillis();
		if ((now < _nextCheck) || (p == null))
		{
			return;
		}
		_nextCheck = now + CHECK_MS + Rnd.get(0, 10_000);
		if ((_offer != null) || (_duelWith != null) || (now < _ownUntil) || !free(p))
		{
			return;
		}
		final AiPersona.Traits t = traits();
		final boolean peaceful = "PEACEFUL".equals(_bot.getCareer().stance());
		Player best = null;
		double bestD = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(p, Player.class, TALK_RANGE))
		{
			if ((o == p) || o.isDead() || o.isInDuel() || o.isInOlympiadMode() || o.isOnEvent() || o.isInsideZone(ZoneId.PEACE) || (o.getLevel() < MIN_LEVEL) || (Math.abs(o.getLevel() - p.getLevel()) > LEVEL_BAND) || (o.getCurrentHpPercent() < 70) || fightingMob(o))
			{
				continue;
			}
			final Long gap = _pairGap.get(key(o.getName()));
			if ((gap != null) && (gap > now))
			{
				continue;
			}
			// 1. Flagged (purple) and not a friend - fair game for an aggressive bot ("по флагу").
			if ((o.getPvpFlag() != 0) && (o.getKarma() == 0) && !peaceful && (t.aggression() >= 0.6) && !_bot.getCombat().isFriendOf(p, o) && !AiCombat.own(p, o) && !AiLimits.isDrainer(o) && (Rnd.get(100) < 15))
			{
				_pairGap.put(key(o.getName()), now + PAIR_GAP_MS);
				_ownUntil = now + OWN_GAP_MS;
				AiSocial.sayNear(p, pick("флаг вижу - получай!", o.getName() + ", флаганулся? зря", "о, фиолетовый. иди сюда"));
				_pvps++;
				note("напал на флагнутого " + o.getName());
				_bot.getCombat().engage(o, "бьёт флагнутого " + o.getName());
				return;
			}
			final double d = p.calculateDistance2D(o);
			if ((d < bestD) && !AiCompanion.serving(o.getName())) // Companion (09.12, owner quiz): on service she is not called to a duel or a PvP.
			{
				best = o;
				bestD = d;
			}
		}
		if (best == null)
		{
			return;
		}
		final boolean friend = _bot.getPersona().affinity(best.getName()) >= 25;
		final boolean foe = _bot.getPersona().affinity(best.getName()) <= -20;
		final double duel = (AiLife.duelPerHour() / (3_600_000.0 / CHECK_MS)) * (0.5 + t.sociability()) * (friend ? 1.5 : 1) * (foe ? 0.5 : 1);
		final double pvp = peaceful || friend ? 0 : (AiLife.pvpPerHour() / (3_600_000.0 / CHECK_MS)) * (0.3 + (t.aggression() * 1.4)) * (foe ? 2 : 1) * AiClan.ambition(_bot); // Core 18.11c: ambition for the PvP table.
		final double roll = Rnd.nextDouble();
		final Kind kind = roll < duel ? Kind.DUEL : roll < (duel + pvp) ? Kind.PVP : null;
		if (kind == null)
		{
			return;
		}
		offer(p, best, kind, now);
	}

	private void offer(Player p, Player o, Kind kind, long now)
	{
		final boolean otherBot = AiBotManager.getInstance().isBot(o);
		final AiBot ob = otherBot ? AiBotManager.getInstance().getBot(o.getName()) : null;
		_pairGap.put(key(o.getName()), now + PAIR_GAP_MS);
		_ownUntil = now + OWN_GAP_MS;
		final Offer offer = new Offer(kind, o.getName(), otherBot, true);
		_offer = offer;
		final String n = o.getName();
		AiSocial.sayNear(p, kind == Kind.DUEL ? pick(n + ", дуэль?", n + ", го дуэль, разомнёмся?", "эй, " + n + ", на дуэль слабо?") : pick(n + ", пвп по флагу?", n + ", подерёмся? кто кого", n + ", го пвп, до конца"));
		note((kind == Kind.DUEL ? "вызвал на дуэль " : "вызвал на PvP ") + n);
		if (ob != null)
		{
			ThreadPool.schedule(() -> ob.getPvp().answer(_bot, kind), Rnd.get(2000, 4500));
			return;
		}
		if (kind == Kind.DUEL)
		{
			// A real player: the game's own duel window; his "yes" starts the duel in the core (tick sees isInDuel).
			ThreadPool.schedule(() ->
			{
				if (!AiSocial.askDuel(p, o))
				{
					_offer = null;
				}
			}, 1200);
		}
		// PvP to a player: his first hit is the answer (challenged / challengeTaken).
	}

	/** A bot challenged this bot: yes or no by character, then both go. */
	void answer(AiBot from, Kind kind)
	{
		final Player p = _bot.getPlayer();
		final Player fp = from.getPlayer();
		if ((p == null) || (fp == null))
		{
			return;
		}
		final AiPersona.Traits t = traits();
		final int diff = fp.getLevel() - p.getLevel();
		final boolean friend = _bot.getPersona().affinity(from.getName()) >= 25;
		double will;
		if (kind == Kind.DUEL)
		{
			will = (t.sociability() * 0.4) + (t.bravery() * 0.3) + (friend ? 0.2 : 0) - (Math.max(0, diff) * 0.04) + ((Rnd.nextDouble() - 0.5) * 0.2);
		}
		else
		{
			will = (t.aggression() * 0.5) + (t.bravery() * 0.4) + (("ORC".equals(_bot.getPersona().race()) ? t.honor() * 0.2 : 0)) - (Math.max(0, diff) * 0.06) + ((Rnd.nextDouble() - 0.5) * 0.2) - ("PEACEFUL".equals(_bot.getCareer().stance()) ? 0.3 : 0);
		}
		final boolean yes = free(p) && (will >= (kind == Kind.DUEL ? 0.45 : 0.6)) && (p.calculateDistance3D(fp) <= TALK_RANGE + 300);
		_pairGap.put(key(from.getName()), System.currentTimeMillis() + PAIR_GAP_MS);
		if (dbg())
		{
			dbg((kind == Kind.DUEL ? "DUEL" : "PVP") + " offer from " + from.getName() + ": will " + String.format(Locale.ROOT, "%.2f", will) + (yes ? " -> YES" : " -> no"));
		}
		if (!yes)
		{
			AiSocial.sayNear(p, kind == Kind.DUEL ? pick("не, некогда", "в другой раз", "не хочу") : pick("не, отстань", "не до тебя", "иди мобов бей"));
			from.getPvp().refused();
			return;
		}
		AiSocial.sayNear(p, kind == Kind.DUEL ? pick("давай!", "го", "ну держись") : pick("го!", "ну давай, сам напросился", "готовься"));
		note((kind == Kind.DUEL ? "принял дуэль от " : "принял PvP от ") + from.getName());
		final Offer mine = new Offer(kind, from.getName(), true, false);
		mine.agreed = true;
		_offer = mine;
		from.getPvp().agreed();
		if (kind == Kind.PVP)
		{
			_pvps++;
			from.getPvp()._pvps++;
		}
	}

	void agreed()
	{
		final Offer o = _offer;
		if (o != null)
		{
			o.agreed = true;
		}
	}

	void refused()
	{
		final Offer o = _offer;
		_offer = null;
		if (o != null)
		{
			note(o.other + " отказался от " + (o.kind == Kind.DUEL ? "дуэли" : "PvP"));
		}
	}

	/** AiCombat.decide: this one hit the bot after a PvP was offered / agreed with him - fight, no running. */
	boolean challenged(String name)
	{
		final Offer o = _offer;
		return (o != null) && (o.kind == Kind.PVP) && o.other.equalsIgnoreCase(name) && ((System.currentTimeMillis() - o.at) <= (ANSWER_MS * 3));
	}

	void challengeTaken(Player enemy)
	{
		final Offer o = _offer;
		_offer = null;
		if ((o == null) || o.otherBot)
		{
			return; // Between bots both engage by themselves.
		}
		_pvps++;
		note(enemy.getName() + " принял вызов на PvP");
		final Player p = _bot.getPlayer();
		if (p != null)
		{
			AiSocial.sayNear(p, pick("наконец-то!", "ну держись!", "вот это разговор"));
		}
	}

	// ---------------------------------------------------------------- hook H6: a player's duel challenge to the bot

	/** A real player challenged the bot (RequestDuelStart, after the core's checks): yes or no by character, after a moment. */
	void onDuelRequest(Player requestor)
	{
		final Player p = _bot.getPlayer();
		if (p == null)
		{
			return;
		}
		final AiPersona.Traits t = traits();
		final int diff = requestor.getLevel() - p.getLevel();
		final boolean friend = _bot.getPersona().affinity(requestor.getName()) >= 25;
		final double will = (t.sociability() * 0.4) + (t.bravery() * 0.35) + (friend ? 0.2 : 0) - (Math.max(0, diff) * 0.04) + 0.05;
		final boolean busy = _bot.getGoals().hasStep() || _bot.getCombat().isFighting() || _bot.isUnderAttack() || _bot.getBuffs().isDealing() || _bot.isEscaping() || p.isInParty() && _bot.getGroup().isManaged() && _bot.isUnderAttack();
		final boolean yes = !busy && (will >= 0.4);
		if (yes)
		{
			_bot.setHunting(false); // No new hit before the answer: the core wants 15 s out of combat.
			_bot.halt();
		}
		if (dbg())
		{
			dbg("DUEL challenge from player " + requestor.getName() + ": will " + String.format(Locale.ROOT, "%.2f", will) + (busy ? " (busy)" : "") + (yes ? " -> YES" : " -> no"));
		}
		ThreadPool.schedule(() ->
		{
			if (yes && AiSocial.startDuel(requestor, p))
			{
				_bot.setHunting(false);
				_bot.halt();
				_duelWith = requestor.getName();
				_duelSince = System.currentTimeMillis();
				_duelFought = false;
				AiSocial.sayNear(p, pick("давай!", "принимаю", "ну держись"));
				note("принял дуэль от " + requestor.getName());
			}
			else
			{
				AiSocial.declineDuel(requestor, p);
				AiSocial.sayNear(p, busy ? pick("занят, потом", "не сейчас") : pick("не, не хочу", "в другой раз", "не до дуэлей"));
				note("отказался от дуэли с " + requestor.getName() + (busy ? " (занят)" : ""));
			}
		}, Rnd.get(1500, 3500));
	}

	// ---------------------------------------------------------------- the model, the panel

	String promptLine()
	{
		final Offer o = _offer;
		if (o != null)
		{
			return o.mine ? "Ты вызвал " + o.other + (o.kind == Kind.DUEL ? " на дуэль" : " на PvP по флагу") + " - ждёшь ответа." : "Ты принял " + (o.kind == Kind.DUEL ? "дуэль" : "PvP") + " от " + o.other + ".";
		}
		final String d = _duelWith;
		return d != null ? "Ты на дуэли с " + d + "." : "";
	}

	String panelLine()
	{
		final Offer o = _offer;
		return "дуэлей " + _duels + " (побед " + _duelWins + "), PvP-вызовов " + _pvps + (o == null ? "" : "; ждёт: " + o.kind + " " + o.other + (o.agreed ? " (согласен)" : "")) + (_duelWith == null ? "" : "; дуэль с " + _duelWith) + (_last.isEmpty() ? "" : "; последнее: " + _last);
	}
}
