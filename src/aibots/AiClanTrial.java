/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 10.12 (owner quiz 10.12): a live player joins any bot clan after a trial - 30 kills of members of the clans at mutual war with
 * it, or a fight with its leader on the Giran arena. The right never expires; a leader or an officer then invites him at his word.
 * Logic only - getters of Player / Clan, World.getPlayer; the road by AiGoals (GO_TO), the arena by AiClanCore.toArena, the invitation
 * by AiClanCore.invite. Kept in the clan's free data of clans.json (no new file format).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;

/**
 * The clan trial of a live player (ARCHITECTURE: clans). War kills: a kill of a member of clan W counts for each bot clan at mutual war
 * with W (the same victim again too). The fight: the leader goes to the Aden teleport point, "Готов?" within {@value #READY_RANGE}, both
 * to the Giran arena, the player strikes first; the leader dies - passed, the player dies - failed; no strike, gone or offline - not
 * counted. Joining: passed and a free place - the invitation, else an honest no. Words and phrases - {@link AiClanTrialWords}.
 * Data of the clan ({@link AiClan.State#data}): {@code trial:<name>} kills, {@code trialat:<name>} the start, {@code trialok:<name>} the
 * pass (its presence is the right), {@code trialhow:<name>} 1 - war kills, 2 - the fight. Names in lower case.
 */
final class AiClanTrial
{
	private static final Logger LOGGER = Logger.getLogger(AiClanTrial.class.getName());

	static final int KILLS = 30;
	static final int HOW_KILLS = 1;
	static final int HOW_FIGHT = 2;
	static final String KEY_KILLS = "trial:";
	static final String KEY_AT = "trialat:";
	static final String KEY_OK = "trialok:";
	static final String KEY_HOW = "trialhow:";

	/** The Aden teleport point (kb\travel.json "Town of Aden"); the Aden gatekeeper 30848 stands 45 from it. */
	static final int ADEN_X = 146705;
	static final int ADEN_Y = 25840;
	static final int ADEN_Z = -2000;
	static final String ADEN_TOWN = "Town of Aden";
	/** The middle of the Giran arena (zones/pvp.xml giran_pvp_battle 72493-73493 x 142263-143261); z seed - "Giran Arena" in kb\npcs.json. */
	static final int ARENA_X = 72993;
	static final int ARENA_Y = 142762;
	static final int ARENA_Z = -3768;
	/** Each side stands this far from the middle (game units): 80 between them. */
	static final int ARENA_SIDE = 40;
	/** The leader has arrived this close to the teleport point (game units, 2D). */
	static final int ARRIVE = 400;
	/** The player this close to the leader gets "Готов?" (game units, 2D). */
	static final int READY_RANGE = 300;
	/** The player this far from the middle of the arena has left it (game units, 2D). */
	static final int ARENA_LEAVE = 2000;
	/** A line said aloud this far from the waiting leader is still heard by him (game units, 3D). */
	static final int HEAR = 1000;
	static final long TRAVEL_MS = 15 * 60_000L;
	static final long WAIT_MS = 10 * 60_000L;
	static final long ASK_MS = 2 * 60_000L;
	static final long STRIKE_MS = 10 * 60_000L;
	static final long FIGHT_MAX_MS = 25 * 60_000L;
	static final long PASSED_MAX_MS = 5 * 60_000L;
	static final int REPLANS = 2;
	static final long TICK_MS = 2000;
	/** The core marks a death before its death event: the tick waits this long (ms) for arenaDeath, then takes it for another's kill. */
	static final long DEATH_GRACE_MS = 5000;

	enum Phase
	{
		TRAVEL,
		WAIT,
		ASKED,
		ARENA,
		PASSED,
		DONE
	}

	/** What the tick (or an answer, a death) asks to do. */
	enum Act
	{
		NONE,
		ARRIVED,
		REPLAN,
		TRAVEL_FAILED,
		ASK_READY,
		WAIT_OVER,
		NOT_READY,
		TELEPORT,
		ARENA_GONE,
		NO_STRIKE,
		FAILED,
		CONGRATULATE,
		LOST
	}

	/** One running fight trial: a leader (bot) and a live player. */
	static final class Run
	{
		final String leader;
		final String player;
		final int clanId;
		final long started;
		volatile Phase phase;
		volatile long since;
		volatile boolean struck;
		volatile int replans;
		/** When the tick first saw a side of the arena fight dead (0 - both alive). */
		volatile long downSince;

		Run(String leader, String player, int clanId, Phase phase, long now)
		{
			this.leader = leader;
			this.player = player;
			this.clanId = clanId;
			this.phase = phase;
			started = now;
			since = now;
		}
	}

	/** The world for a run this tick (read from the players by {@link #tick}; built by hand in the harness). */
	record View(boolean leaderOk, boolean leaderDead, boolean playerOnline, boolean playerDead, boolean teleporting, double leaderToPoint, double playerToLeader, double playerToArena, boolean leaderHasStep, boolean leaderFighting)
	{
	}

	/** Running fight trials by the leader's name (lower case). */
	private static final Map<String, Run> RUNS = new ConcurrentHashMap<>();
	private static volatile boolean _started;

	private AiClanTrial()
	{
	}

	static synchronized void init()
	{
		if (_started)
		{
			return;
		}
		_started = true;
		ThreadPool.scheduleAtFixedRate(() ->
		{
			try
			{
				tick(System.currentTimeMillis());
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiClanTrial: tick failed", e);
			}
		}, 10_000, TICK_MS);
	}

	static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- the clan's data

	static int kills(AiClan.State s, String player)
	{
		return (int) Math.max(0, Math.min(KILLS, s.num(KEY_KILLS + key(player), 0)));
	}

	static boolean passed(AiClan.State s, String player)
	{
		return s.data.containsKey(KEY_OK + key(player));
	}

	static int how(AiClan.State s, String player)
	{
		return (int) s.num(KEY_HOW + key(player), 0);
	}

	private static void started(AiClan.State s, String player, long now)
	{
		if (!s.data.containsKey(KEY_AT + key(player)))
		{
			s.set(KEY_AT + key(player), now);
		}
	}

	/** One war kill counted. @return {@code true} if the trial is passed by this one */
	static boolean countKill(AiClan.State s, String player, long now)
	{
		if (passed(s, player))
		{
			return false;
		}
		started(s, player, now);
		final int n = kills(s, player) + 1;
		s.set(KEY_KILLS + key(player), n);
		if (n < KILLS)
		{
			return false;
		}
		pass(s, player, HOW_KILLS, now);
		return true;
	}

	static void pass(AiClan.State s, String player, int how, long now)
	{
		started(s, player, now);
		s.set(KEY_OK + key(player), now);
		s.set(KEY_HOW + key(player), how);
	}

	/** The bot clans a kill counts for: at mutual war with the victim's clan, not the victim's nor the killer's own. */
	static List<Integer> credited(int victimClan, int killerClan, Collection<Integer> botClans, BiPredicate<Integer, Integer> mutualWar)
	{
		return botClans.stream().filter(id -> (victimClan > 0) && (id != victimClan) && (id != killerClan) && mutualWar.test(id, victimClan)).toList();
	}

	/** The line of the board (latin - the NA client): the trial of {@code player} for the clan of {@code s}. */
	static String boardText(AiClan.State s, String player, boolean wars)
	{
		if (passed(s, player))
		{
			return AiClanTrialWords.boardPassed();
		}
		return wars ? AiClanTrialWords.boardKills(kills(s, player), KILLS) : AiClanTrialWords.boardNoWars();
	}

	// ---------------------------------------------------------------- the fight trial: the decisions

	/** The tick's decision for a run (the phase moves here; under the run's lock - the death fan moves it too). */
	static Act decide(Run r, View v, long now)
	{
		synchronized (r)
		{
			return decideLocked(r, v, now);
		}
	}

	private static Act decideLocked(Run r, View v, long now)
	{
		if (r.phase == Phase.DONE)
		{
			return Act.NONE;
		}
		if (!v.leaderOk())
		{
			r.phase = Phase.DONE;
			return Act.LOST;
		}
		if (v.teleporting())
		{
			return Act.NONE;
		}
		switch (r.phase)
		{
			case TRAVEL:
			{
				if (!v.playerOnline())
				{
					r.phase = Phase.DONE;
					return Act.LOST;
				}
				if (v.leaderDead())
				{
					return Act.NONE;
				}
				if (v.leaderToPoint() <= ARRIVE)
				{
					r.phase = Phase.WAIT;
					r.since = now;
					return Act.ARRIVED;
				}
				if ((now - r.since) > TRAVEL_MS)
				{
					r.phase = Phase.DONE;
					return Act.TRAVEL_FAILED;
				}
				if (!v.leaderHasStep())
				{
					if (r.replans >= REPLANS)
					{
						r.phase = Phase.DONE;
						return Act.TRAVEL_FAILED;
					}
					r.replans++;
					return Act.REPLAN;
				}
				return Act.NONE;
			}
			case WAIT:
			{
				if (v.playerOnline() && !v.playerDead() && !v.leaderDead() && (v.playerToLeader() <= READY_RANGE))
				{
					r.phase = Phase.ASKED;
					r.since = now;
					return Act.ASK_READY;
				}
				if ((now - r.since) > WAIT_MS)
				{
					r.phase = Phase.DONE;
					return Act.WAIT_OVER;
				}
				return Act.NONE;
			}
			case ASKED:
			{
				if (!v.playerOnline() || ((now - r.since) > ASK_MS))
				{
					r.phase = Phase.DONE;
					return Act.NOT_READY;
				}
				return Act.NONE;
			}
			case ARENA:
			{
				if (v.leaderFighting())
				{
					r.struck = true;
				}
				if (!v.playerOnline() || (v.playerToArena() > ARENA_LEAVE))
				{
					r.phase = Phase.DONE;
					return Act.ARENA_GONE;
				}
				if (v.playerDead() || v.leaderDead())
				{
					// Dead before the death event came: the trial's own outcome comes through arenaDeath - wait for it; after the grace it
					// was somebody else's kill (not counted).
					if (r.downSince == 0)
					{
						r.downSince = now;
					}
					if ((now - r.downSince) <= DEATH_GRACE_MS)
					{
						return Act.NONE;
					}
					r.phase = Phase.DONE;
					return Act.ARENA_GONE;
				}
				r.downSince = 0;
				if ((!r.struck && ((now - r.since) > STRIKE_MS)) || ((now - r.since) > FIGHT_MAX_MS))
				{
					r.phase = Phase.DONE;
					return Act.NO_STRIKE;
				}
				return Act.NONE;
			}
			case PASSED:
			default: // DONE has returned above.
			{
				if (!v.leaderDead() || ((now - r.since) > PASSED_MAX_MS))
				{
					r.phase = Phase.DONE;
					return Act.CONGRATULATE;
				}
				return Act.NONE;
			}
		}
	}

	/** The player answered "Готов?". */
	static Act answer(Run r, String text, long now)
	{
		synchronized (r)
		{
			if (r.phase != Phase.ASKED)
			{
				return Act.NONE;
			}
			if (AiClanTrialWords.readyAnswer(text) > 0)
			{
				r.phase = Phase.ARENA;
				r.since = now;
				r.struck = false;
				r.downSince = 0;
				return Act.TELEPORT;
			}
			r.phase = Phase.DONE;
			return Act.NOT_READY;
		}
	}

	/** A death in the fight of this run: the leader killed by the player - passed; the player killed by the leader - failed. */
	static Act death(Run r, boolean leaderDied, long now)
	{
		synchronized (r)
		{
			if (r.phase != Phase.ARENA)
			{
				return Act.NONE;
			}
			if (leaderDied)
			{
				r.phase = Phase.PASSED;
				r.since = now;
				return Act.NONE;
			}
			r.phase = Phase.DONE;
			return Act.FAILED;
		}
	}

	/**
	 * Takes the leader for this run (atomic: two players asking one leader at once - one gets him).
	 * @return {@code run}, or the run that already holds the leader
	 */
	static Run claim(Run run)
	{
		return RUNS.compute(key(run.leader), (k, old) -> (old == null) || (old.phase == Phase.DONE) ? run : old);
	}

	/** Lets the leader go (the harness; a finished run is dropped by the tick). */
	static void forget(Run run)
	{
		RUNS.remove(key(run.leader), run);
	}

	static Run runOfPlayer(String player)
	{
		for (Run r : RUNS.values())
		{
			if (r.player.equalsIgnoreCase(player) && (r.phase != Phase.DONE))
			{
				return r;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- the death fan (AiBotManager.onCreatureDeath)

	/** A kill by a live player: his trial for every bot clan at mutual war with the victim's clan. */
	static void onKill(Player killer, Player victim)
	{
		if ((killer == null) || (victim == null) || (victim.getClan() == null) || AiBotManager.getInstance().isBot(killer))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final List<Integer> botClans = AiClan.states().stream().filter(s -> (s.clan() != null) && AiClan.botLed(s.clan())).map(s -> s.id).toList();
		for (int id : credited(victim.getClanId(), killer.getClanId(), botClans, (a, b) -> AiClanCore.mutualWar(AiClanCore.clan(a), AiClanCore.clan(b))))
		{
			final AiClan.State s = AiClan.state(id);
			if ((s == null) || !countKill(s, killer.getName(), now))
			{
				continue;
			}
			s.log(killer.getName() + " прошёл испытание клана: " + KILLS + " убийств врагов по вару");
			final AiBot lb = AiClan.bot(AiClanCore.leaderName(s.clan()));
			if ((lb != null) && lb.isSpawned() && (lb.getPlayer() != null))
			{
				AiSocial.whisper(lb.getPlayer(), killer, AiClanTrialWords.killsPassed(KILLS));
			}
		}
	}

	/**
	 * A death in a running trial fight on the arena (the leader by the player, or the player by the leader): the outcome is recorded
	 * here, and the caller skips every other consequence of a death by a player.
	 * @return {@code true} if it was the trial's fight
	 */
	static boolean arenaDeath(Player killer, Player victim)
	{
		final Run r = (killer == null) || (victim == null) ? null : RUNS.get(key(victim.getName()));
		final Run other = (killer == null) || (victim == null) ? null : RUNS.get(key(killer.getName()));
		final long now = System.currentTimeMillis();
		if ((r != null) && (r.phase == Phase.ARENA) && r.player.equalsIgnoreCase(killer.getName()))
		{
			death(r, true, now);
			final AiClan.State s = AiClan.state(r.clanId);
			if ((s != null) && (r.phase == Phase.PASSED))
			{
				pass(s, r.player, HOW_FIGHT, now);
				s.log(r.player + " прошёл испытание клана: победил главу " + r.leader + " на арене");
			}
			return true;
		}
		if ((other != null) && (other.phase == Phase.ARENA) && other.player.equalsIgnoreCase(victim.getName()))
		{
			perform(other, death(other, false, now), null);
			return true;
		}
		return false;
	}

	// ---------------------------------------------------------------- the player's words

	/**
	 * A line of a live player to a bot (a whisper, or aloud with its name): the answer to its "Готов?", a trial request to the leader,
	 * a join request to the leader or an officer. @return {@code true} if handled (the model does not answer it)
	 */
	static boolean onWord(AiBot bot, Player player, String text, boolean whisper)
	{
		final Player me = bot == null ? null : bot.getPlayer();
		if ((me == null) || (player == null) || (text == null) || AiBotManager.getInstance().isBot(player))
		{
			return false;
		}
		final Run run = RUNS.get(key(bot.getName()));
		if ((run != null) && (run.phase == Phase.ASKED) && run.player.equalsIgnoreCase(player.getName()))
		{
			perform(run, answer(run, text, System.currentTimeMillis()), null);
			return true;
		}
		final AiClan.State s = AiClan.stateOf(me);
		final Clan clan = s == null ? null : s.clan();
		if ((clan == null) || !AiClan.botLed(clan) || !AiClan.isChief(s, bot.getName()))
		{
			return false;
		}
		final boolean join = AiClanTrialWords.asksJoin(text);
		if (AiClanTrialWords.asksTrial(text) && !(join && passed(s, player.getName())))
		{
			reply(me, player, whisper, request(bot, me, s, clan, player)); // "прими в клан на испытание" before the pass is a trial request.
			return true;
		}
		if (join)
		{
			reply(me, player, whisper, join(me, s, clan, player));
			return true;
		}
		return false;
	}

	/** A line aloud: the answer to "Готов?" of the leader waiting near, else a request to a named leader / officer. */
	static boolean onNear(Player player, String text, List<AiBot> named)
	{
		final Run run = player == null ? null : runOfPlayer(player.getName());
		if ((run != null) && (run.phase == Phase.ASKED))
		{
			final AiBot lb = AiClan.bot(run.leader);
			if ((lb != null) && (lb.getPlayer() != null) && (lb.getPlayer().calculateDistance3D(player) <= HEAR))
			{
				return onWord(lb, player, text, false);
			}
		}
		for (AiBot b : named)
		{
			if (onWord(b, player, text, false))
			{
				return true;
			}
		}
		return false;
	}

	private static void reply(Player me, Player to, boolean whisper, String text)
	{
		tell(me, to, !whisper && (me.calculateDistance3D(to) <= HEAR), text);
	}

	/** The player asks the leader for the fight trial. @return the answer */
	private static String request(AiBot bot, Player me, AiClan.State s, Clan clan, Player player)
	{
		if (!AiClan.isLeader(s, bot.getName()))
		{
			return AiClanTrialWords.officerHint(AiClanCore.leaderName(clan));
		}
		if (player.getClanId() == clan.getId())
		{
			return AiClanTrialWords.alreadyOurs();
		}
		if (passed(s, player.getName()))
		{
			return AiClanTrialWords.alreadyPassed();
		}
		final String busy = AiClanTrialWords.busyRefusal(AiSiege.busy(bot), AiRaid.busy(bot), AiFestival.busy(bot));
		if (busy != null)
		{
			return busy; // Owner quiz 10.12: a siege, a raid or the festival is not dropped - the trial does not start.
		}
		if (bot.getBuffs().isDealing())
		{
			return AiClanTrialWords.busyDeal(bot.getPersona().g("", "а"));
		}
		if (me.isDead())
		{
			return AiClanTrialWords.notUp();
		}
		final Run his = runOfPlayer(player.getName());
		if ((his != null) && !his.leader.equalsIgnoreCase(bot.getName()))
		{
			return AiClanTrialWords.yourOther(his.leader);
		}
		final long now = System.currentTimeMillis();
		final boolean there = Math.hypot(me.getX() - ADEN_X, me.getY() - ADEN_Y) <= ARRIVE;
		final Run run = new Run(bot.getName(), player.getName(), clan.getId(), there ? Phase.WAIT : Phase.TRAVEL, now);
		final Run holder = claim(run);
		if (holder != run)
		{
			return holder.player.equalsIgnoreCase(player.getName()) ? AiClanTrialWords.agreedAlready() : AiClanTrialWords.otherTaken(holder.player);
		}
		started(s, player.getName(), now);
		// The leader drops his business: a clan duty, a party, a plan - and stands where the road ends.
		AiClanDuty.end(bot, "испытание игрока " + player.getName());
		if (me.isInParty())
		{
			bot.getGroup().leave("испытание игрока " + player.getName(), false);
		}
		bot.getGoals().setMode(AiGoals.Mode.STAY, null);
		if (!there)
		{
			go(bot, run);
		}
		bot.event("clan", "испытание " + player.getName() + ": иду в Аден к телепорту");
		log(bot, "TRIAL start: " + player.getName() + " asked for the fight, " + (there ? "already at" : "going to") + " the Aden teleport point");
		return AiClanTrialWords.accepted(WAIT_MS / 60_000);
	}

	/** "прими в клан" to the leader or an officer. @return the answer */
	private static String join(Player me, AiClan.State s, Clan clan, Player player)
	{
		if (player.getClanId() == clan.getId())
		{
			return AiClanTrialWords.alreadyOurs();
		}
		if (!passed(s, player.getName()))
		{
			return AiClanTrialWords.needTrial(hasWars(clan), kills(s, player.getName()), KILLS, AiClanCore.leaderName(clan));
		}
		return invite(me, clan, player);
	}

	private static String invite(Player me, Clan clan, Player player)
	{
		if (player.getClan() != null)
		{
			return AiClanTrialWords.leaveYourClan();
		}
		if (clan.getSubPledgeMembersCount(0) >= AiClanCore.maxMembers(clan))
		{
			return AiClanTrialWords.noPlace();
		}
		return AiClanTrialWords.invited(AiClanCore.invite(me, player, false));
	}

	private static boolean hasWars(Clan clan)
	{
		for (int id : AiClanCore.wars(clan))
		{
			if (AiClanCore.mutualWar(clan, AiClanCore.clan(id)))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- the tick and the acts

	private static void go(AiBot bot, Run run)
	{
		bot.getGoals().setPlan(List.of(new AiGoals.Step(AiGoals.Action.GO_TO, run.player, 0, 0, ADEN_TOWN, null)));
	}

	private static void tick(long now)
	{
		for (Run r : RUNS.values())
		{
			if (r.phase == Phase.DONE)
			{
				RUNS.remove(key(r.leader), r);
				continue;
			}
			final AiBot lb = AiClan.bot(r.leader);
			final Player me = (lb == null) || !lb.isSpawned() ? null : lb.getPlayer();
			final Player pl = World.getPlayer(r.player);
			final boolean online = (pl != null) && pl.isOnline();
			final View v = new View(me != null, (me != null) && me.isDead(), online, online && pl.isDead(), ((me != null) && me.isTeleporting()) || (online && pl.isTeleporting()), me == null ? Double.MAX_VALUE : Math.hypot(me.getX() - ADEN_X, me.getY() - ADEN_Y), (me == null) || !online ? Double.MAX_VALUE : Math.hypot(me.getX() - pl.getX(), me.getY() - pl.getY()), online ? Math.hypot(pl.getX() - ARENA_X, pl.getY() - ARENA_Y) : Double.MAX_VALUE, (lb != null) && lb.getGoals().hasStep(), (lb != null) && lb.getCombat().isFighting());
			perform(r, decide(r, v, now), pl);
		}
	}

	/** Says and does what {@code act} means (the run's phase is already set). */
	private static void perform(Run r, Act act, Player pl)
	{
		if (act == Act.NONE)
		{
			return;
		}
		final AiBot lb = AiClan.bot(r.leader);
		final Player me = lb == null ? null : lb.getPlayer();
		final Player p = pl != null ? pl : World.getPlayer(r.player);
		log(lb, "TRIAL " + act + " (" + r.player + ", phase " + r.phase + ")");
		if ((lb == null) || (me == null))
		{
			return;
		}
		final boolean near = (p != null) && p.isOnline() && (me.calculateDistance3D(p) <= HEAR);
		final String fit = lb.getPersona().g("", "а");
		switch (act)
		{
			case ARRIVED -> tell(me, p, near, AiClanTrialWords.arrived(WAIT_MS / 60_000));
			case REPLAN -> go(lb, r);
			case TRAVEL_FAILED -> finish(lb, me, p, near, AiClanTrialWords.travelFailed(fit));
			case ASK_READY -> AiSocial.sayNear(me, AiClanTrialWords.askReady(p == null ? null : p.getName()));
			case WAIT_OVER -> finish(lb, me, p, near, AiClanTrialWords.waitOver(lb.getPersona().g("ся", "ась")));
			case NOT_READY, NO_STRIKE, ARENA_GONE -> finish(lb, me, p, near, act == Act.NOT_READY ? AiClanTrialWords.SAY_WHERE : act == Act.NO_STRIKE ? AiClanTrialWords.noStrike() : AiClanTrialWords.arenaGone());
			case TELEPORT -> toArena(r, lb, me, p);
			case FAILED ->
			{
				AiSocial.sayNear(me, AiClanTrialWords.failed());
				ThreadPool.schedule(() ->
				{
					lb.teleportToTown("clan trial won by the leader");
					back(lb);
				}, 3000);
			}
			case CONGRATULATE -> congratulate(r, lb, me, p);
			default -> back(lb);
		}
	}

	private static void toArena(Run r, AiBot lb, Player me, Player p)
	{
		final int pz = AiMove.groundZ(ARENA_X - ARENA_SIDE, ARENA_Y, ARENA_Z);
		final int lz = AiMove.groundZ(ARENA_X + ARENA_SIDE, ARENA_Y, ARENA_Z);
		final String why = AiClanCore.toArena(lb, new Location(ARENA_X + ARENA_SIDE, ARENA_Y, lz), p, new Location(ARENA_X - ARENA_SIDE, ARENA_Y, pz));
		if (why != null)
		{
			r.phase = Phase.DONE;
			finish(lb, me, p, true, AiClanTrialWords.arenaFailed(why));
			return;
		}
		lb.event("clan", "испытание " + r.player + ": на арене Гирана, жду удара");
		ThreadPool.schedule(() -> AiSocial.sayNear(me, AiClanTrialWords.strike()), 2500);
	}

	private static void congratulate(Run r, AiBot lb, Player me, Player p)
	{
		final Clan clan = AiClanCore.clan(r.clanId);
		back(lb);
		if ((p == null) || !p.isOnline() || (clan == null))
		{
			return;
		}
		AiSocial.whisper(me, p, AiClanTrialWords.congratulate(clan.getName()));
		final String inv = invite(me, clan, p);
		ThreadPool.schedule(() -> AiSocial.whisper(me, p, inv), 1500);
	}

	private static void tell(Player me, Player p, boolean near, String text)
	{
		if ((text == null) || text.isEmpty())
		{
			return;
		}
		if (near)
		{
			AiSocial.sayNear(me, text);
		}
		else if ((p != null) && p.isOnline())
		{
			AiSocial.whisper(me, p, text);
		}
	}

	private static void finish(AiBot lb, Player me, Player p, boolean near, String text)
	{
		tell(me, p, near, text);
		back(lb);
	}

	/** The leader goes back to his business (unless somebody gave him another order meanwhile). */
	private static void back(AiBot lb)
	{
		if (lb.getGoals().getMode() == AiGoals.Mode.STAY)
		{
			lb.getGoals().setMode(AiGoals.Mode.HUNT, null);
		}
	}

	private static void log(AiBot bot, String text)
	{
		if ((bot != null) && AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", text);
		}
	}

	/** The board line for {@code viewer} at the clan's row ("" - none: a bot, his own clan, a clan not led by a bot). */
	static String boardLine(Player viewer, Clan clan)
	{
		if ((viewer == null) || (clan == null) || AiBotManager.getInstance().isBot(viewer) || (viewer.getClanId() == clan.getId()) || !AiClan.botLed(clan))
		{
			return "";
		}
		final AiClan.State s = AiClan.state(clan.getId());
		return s == null ? "" : boardText(s, viewer.getName(), hasWars(clan));
	}
}
