/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c, stage 7 (user quiz 18.11): castle sieges every day, one castle in turn (each every 9 days) at life.ini SiegeHour,
 * 2 hours; bot clans register by vote (attack) or defend what they hold, several attacker clans fight each other too; the full fight
 * (the camp before the gate, doors, guards and defenders, the leader's Seal of Ruler on the artifact, defenders at the artifact),
 * NPC guards fitted to the attackers' number and levels, mercenaries of the owner, taxes, reputation 5 000 (Aden / Goddard 25 000).
 * Body file: castles, sieges, doors, artifacts, siege guards.
 * Core 26.11 (user quiz 26.11 "осады"): the fight itself is AiSiegeWar's (squads, tasks, rescues) on AiSiegePlan's castle plan; here -
 * the schedule, the votes (a day before), the duty, the march, the fast tick (3 s), the headquarters in an HQ zone, the seal from 200.
 */
package org.l2jmobius.gameserver.aibots;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.BuyListData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.Tower;
import org.l2jmobius.gameserver.entity.actor.instance.SiegeFlag;
import org.l2jmobius.gameserver.entity.actor.instance.Artefact;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.MercTicketManager;
import org.l2jmobius.gameserver.mechanics.buylist.BuyListHolder;
import org.l2jmobius.gameserver.mechanics.buylist.Product;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.mechanics.siege.Siege;
import org.l2jmobius.gameserver.mechanics.skill.Skill;

/**
 * Sieges of the living world (ARCHITECTURE 18zc, stage 7). Schedule: castle k besieged on the days with epochDay % 9 == k - 1 at
 * SiegeHour (the core's Sunday schedule is replaced on every start and every day); registration closes 10 minutes before.
 * Bot clans of level 4+ vote 2 hours before; the owner's clan defends (and its ally). Siege duty of a member: to the camp (attackers)
 * or the artifact (defenders) from 30 minutes before; in the fight - enemies near, the nearest closed door, then the artifact
 * (the leader seals it, the rest guard him); Bishops drink mana potions when low.
 */
final class AiSiege
{
	static final String SIEGES = "sieges:";
	private static final int SEAL_OF_RULER = 246;
	/** Core 18.11d: Build Headquarters (300 Gemstone C) - the attackers rise at the flag (user quiz 18.11 #2). */
	private static final int BUILD_HQ = 247;
	/** The castles' Mercenary Managers (ai/others/CastleMercenaryManager): residence id - 1 -> npc id. */
	private static final int[] MERC_MANAGERS =
	{
		35102,
		35144,
		35186,
		35228,
		35276,
		35318,
		35365,
		35511,
		35557
	};
	/** Core 18.11d (user quiz 18.11 #2 "as in the game"): the lord's purchase of mercenary posting tickets and their placing. */
	static final class MercJob
	{
		final int castleId;
		final Map<Integer, Integer> tickets = new java.util.LinkedHashMap<>();
		final Map<Integer, Integer> prices = new java.util.LinkedHashMap<>();
		final List<int[]> spots = new ArrayList<>();
		boolean bought;
		/** Core 26.11: a GM's debug order - no Seven Signs period check (user quiz 26.11 #7: mercenaries in the test). */
		boolean force;
		long waitUntil;
		final long created = System.currentTimeMillis();

		MercJob(int castleId)
		{
			this.castleId = castleId;
		}
	}

	private static final Map<String, MercJob> MERC_JOBS = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> HQ_TRIED = new ConcurrentHashMap<>();
	/** The attackers' duty begins this long before the start (they gather in the town, then march). */
	private static final long PREP_MS = 30 * 60_000L;
	/**
	 * Core 27.11 (user quiz 27.11: "the defenders get inside the castle before the attackers gather under it"): the defenders' duty
	 * begins this long before the start.
	 */
	private static final long DEF_PREP_MS = 45 * 60_000L;
	/** Core 27.11 (user quiz 27.11, "gather and march"): the attackers leave the town for the castle this long before the start. */
	private static final long MARCH_MS = 6 * 60_000L;
	/** Core 26.11 (user quiz 26.11 #4): the clans decide a day before (the core closes the registration 10 min before the start). */
	private static final long VOTE_BEFORE_MS = 24 * 3_600_000L;
	private static final int MERC_BUDGET = 1_000_000;
	private static final Random RND = new Random();

	private static final Map<String, Integer> DUTY = new ConcurrentHashMap<>();
	private static final Set<Integer> GUARDS_FITTED = ConcurrentHashMap.newKeySet();
	private static final Map<Integer, Integer> LAST_OWNER = new ConcurrentHashMap<>();
	private static long _lastSchedule;
	private static long _lastTick;
	/** Core 26.11: castles whose siege was running at the last fast tick (its end resets the war). */
	private static final Set<Integer> RUNNING = ConcurrentHashMap.newKeySet();
	private static volatile java.util.concurrent.ScheduledFuture<?> _fast;

	private AiSiege()
	{
	}

	static boolean busy(AiBot bot)
	{
		return DUTY.containsKey(bot.getName().toLowerCase());
	}

	/**
	 * Core 27.11 (user quiz 27.11; the test of 27.11: of ~755 fights in 10 minutes 91 were the siege's - the rest wars, revenge, help
	 * calls, the attackers against each other): a bot on siege duty fights only the siege's enemy - the other side in the zone - and anybody
	 * not of its side who hits it; before the start nobody (the sides wait, the defenders are inside). {@code null} = it may fight.
	 */
	static String fightBlock(AiBot bot, Player me, Player foe)
	{
		final Integer id = DUTY.get(bot.getName().toLowerCase());
		final Castle c = id == null ? null : CastleManager.getInstance().getCastleById(id);
		if ((c == null) || (c.getSiege() == null) || (me.getClan() == null))
		{
			return null;
		}
		final Siege siege = c.getSiege();
		final int mine = AiSiegeWar.side(siege, me.getClan());
		final int theirs = AiSiegeWar.side(siege, foe.getClan());
		final boolean hitsMe = (foe.getTarget() == me) && (foe.isAttackingNow() || foe.isCastingNow());
		if ((mine != 0) && (mine == theirs))
		{
			return "одна сторона осады"; // The attacking clans are one side (Interlude); so are the defenders.
		}
		if (siege.isInProgress())
		{
			if (AiSiegeWar.doorBetween(me, foe))
			{
				return "за закрытыми воротами"; // Core 27.11h: nobody reaches anybody through a closed gate or wall.
			}
			return AiSiegeWar.foe(me, siege, foe) || hitsMe ? null : "не враг по осаде";
		}
		return hitsMe ? null : "перед осадой - без драк";
	}

	/** Core 27.11d: the siege going on where the player stands (its castle's zone), or {@code null}. */
	static Siege siegeAt(Player p)
	{
		if (p == null)
		{
			return null;
		}
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Siege s = c.getSiege();
			if ((s != null) && s.isInProgress() && s.checkIfInZone(p))
			{
				return s;
			}
		}
		return null;
	}

	/**
	 * Core 27.11d (user quiz 27.11: "the clans not registered keep out of a siege - for now simply do not go in"; the test 27.11 10:16:
	 * HostOfEmber's hunters came to the attackers' headquarters for Kiris): {@code foe} (or {@code me}) is in a running siege that the clan
	 * of {@code me} is not in - the reason, else {@code null}.
	 */
	static String outsider(Player me, Player foe)
	{
		Siege s = siegeAt(foe);
		if (s == null)
		{
			s = siegeAt(me);
		}
		if ((s == null) || ((me.getClan() != null) && (AiSiegeWar.side(s, me.getClan()) != 0)))
		{
			return null;
		}
		return "чужая осада " + s.getCastle().getName() + " - не лезет";
	}

	/** Core 26.11: the castle a bot is on duty at, or {@code null}. */
	static Integer dutyCastle(AiBot bot)
	{
		return DUTY.get(bot.getName().toLowerCase());
	}

	/** Core 26.11: the bots on duty at a castle (alive or dead, spawned). */
	static List<AiBot> dutyBots(int castleId)
	{
		final List<AiBot> out = new ArrayList<>();
		for (Map.Entry<String, Integer> e : DUTY.entrySet())
		{
			if (e.getValue() == castleId)
			{
				final AiBot b = AiBotManager.getInstance().getBot(e.getKey());
				if ((b != null) && b.isSpawned() && (b.getPlayer() != null))
				{
					out.add(b);
				}
			}
		}
		return out;
	}

	/** Core 26.11: a gate, a wall, a control / flame tower or a headquarters flag - hit like stone, not like a player. */
	static boolean isStructure(Creature c)
	{
		return (c instanceof Door) || (c instanceof Tower) || (c instanceof SiegeFlag);
	}

	// ---------------------------------------------------------------- schedule

	/** The siege time of castle {@code id} on or after {@code from}. */
	static long nextSiege(int castleId, long from)
	{
		LocalDate d = LocalDate.now();
		for (int i = 0; i < 20; i++)
		{
			if ((Math.floorMod(d.toEpochDay(), 9) + 1) == castleId)
			{
				final long t = LocalDateTime.of(d, java.time.LocalTime.of(AiLife.siegeHour(), 0)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
				if (t > from)
				{
					return t;
				}
			}
			d = d.plusDays(1);
		}
		return from + (9 * 24 * 3_600_000L);
	}

	/** Every castle's siege date set to its day of the rotation (once at start, then hourly). */
	private static void schedule(long now)
	{
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Siege siege = c.getSiege();
			if ((siege == null) || siege.isInProgress() || AiSiegeDebug.holds(c.getResidenceId()))
			{
				continue; // Core 18.11e: a GM debug run keeps its own time.
			}
			final long when = nextSiege(c.getResidenceId(), now + 60_000);
			final Calendar cal = siege.getSiegeDate();
			if (Math.abs(cal.getTimeInMillis() - when) < 60_000)
			{
				continue;
			}
			cal.setTimeInMillis(when);
			siege.getTimeRegistrationOverDate().setTimeInMillis(when - 600_000);
			siege.saveSiegeDate();
			siege.startAutoTask();
		}
	}

	// ---------------------------------------------------------------- tick

	static void tick(long now)
	{
		if (_fast == null)
		{
			_fast = org.l2jmobius.commons.threads.ThreadPool.scheduleAtFixedRate(AiSiege::fastTick, 5000, 3000); // Core 26.11.
		}
		if ((now - _lastSchedule) > 3_600_000L)
		{
			_lastSchedule = now;
			try
			{
				schedule(now);
			}
			catch (Exception e)
			{
				java.util.logging.Logger.getLogger(AiSiege.class.getName()).warning("AiSiege: schedule failed: " + e.getMessage());
			}
		}
		if ((now - _lastTick) < 30_000)
		{
			return;
		}
		_lastTick = now;
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Siege siege = c.getSiege();
			if (siege == null)
			{
				continue;
			}
			ownerChange(c);
			final long start = siege.getSiegeDate().getTimeInMillis();
			if (!siege.isInProgress() && (start > now) && ((start - now) < VOTE_BEFORE_MS) && !AiSiegeDebug.holds(c.getResidenceId()))
			{
				registerVotes(c, siege, now); // Core 18.11e: in a GM debug run the GM picks the sides.
			}
			if (siege.isInProgress() || ((start > now) && ((start - now) < DEF_PREP_MS)))
			{
				// Core 27.11: the defenders from 45 min, the attackers from 30 min - the castle is manned before they come.
				assign(c, siege, !siege.isInProgress() && ((start - now) >= PREP_MS));
				AiSiegePlan.of(c); // Core 26.11: the plan is ready before the bots need it.
			}
			if (siege.isInProgress() && GUARDS_FITTED.add(c.getResidenceId()))
			{
				fitGuards(c, siege);
			}
			if (!siege.isInProgress() && (start > now))
			{
				GUARDS_FITTED.remove(c.getResidenceId());
			}
		}
		DUTY.entrySet().removeIf(e ->
		{
			final Castle c = CastleManager.getInstance().getCastleById(e.getValue());
			return (c == null) || (c.getSiege() == null) || (!c.getSiege().isInProgress() && ((c.getSiege().getSiegeDate().getTimeInMillis() - now) > DEF_PREP_MS));
		});
		taxes();
	}

	/** Core 26.11: every 3 s - the debugger (runs, log), the plans in the making, the war of the squads, a siege's end. */
	private static void fastTick()
	{
		final long now = System.currentTimeMillis();
		try
		{
			AiSiegeDebug.tick(now);
			AiSiegeWar.tick(now);
			for (Castle c : CastleManager.getInstance().getCastles())
			{
				final Siege s = c.getSiege();
				if (s == null)
				{
					continue;
				}
				if (s.isInProgress())
				{
					RUNNING.add(c.getResidenceId());
				}
				else if (RUNNING.remove(c.getResidenceId()))
				{
					AiSiegeWar.reset(c.getResidenceId());
					final int id = c.getResidenceId();
					// Core 27.11i (user quiz 27.11, round 9: "after any siege - SoE and on with their business"): the duty's bots go to town.
					final List<AiBot> home = new ArrayList<>();
					for (Map.Entry<String, Integer> e : DUTY.entrySet())
					{
						final AiBot b = e.getValue() == id ? AiBotManager.getInstance().getBot(e.getKey()) : null;
						if (b != null)
						{
							home.add(b);
						}
					}
					DUTY.entrySet().removeIf(e -> e.getValue() == id);
					for (AiBot b : home)
					{
						ThreadPool.schedule(() -> b.afterSiege("конец осады " + c.getName()), 500 + RND.nextInt(4000));
					}
					AiSiegeDebug.log(c, "осада окончена: " + home.size() + " бот(ов) осады - SoE в город и дальше по своим делам");
				}
			}
		}
		catch (Exception e)
		{
			java.util.logging.Logger.getLogger(AiSiege.class.getName()).warning("AiSiege: fast tick failed: " + e);
		}
	}

	/** Bot clans vote to attack a day before (level 4+, not the owner, not its ally); allies of an owner register as defenders. */
	private static void registerVotes(Castle c, Siege siege, long now)
	{
		final Clan owner = AiClanCore.clan(c.getOwnerId());
		for (AiClan.State s : AiClan.states())
		{
			final Clan clan = s.clan();
			if ((clan == null) || !AiClan.botLed(clan) || (clan.getLevel() < 4) || (clan == owner) || siege.checkIsAttacker(clan) || siege.checkIsDefender(clan) || siege.checkIsDefenderWaiting(clan) || (s.num("siegeVote:" + c.getResidenceId(), 0) > (now - VOTE_BEFORE_MS)) || (s.vote != null))
			{
				continue;
			}
			if ((clan.getCastleId() > 0) && (clan.getCastleId() != c.getResidenceId()))
			{
				continue; // One castle is enough to hold.
			}
			s.set("siegeVote:" + c.getResidenceId(), now);
			final Player leader = AiClanCore.leader(clan);
			if (leader == null)
			{
				continue; // Core 26.11: the leader is not in the world now - the next tick votes.
			}
			if ((owner != null) && (owner.getAllyId() > 0) && (owner.getAllyId() == clan.getAllyId()))
			{
				siege.registerDefender(leader, true);
				approveAlly(siege, clan, owner);
				s.log("встаём на защиту замка " + c.getName() + " союзника " + owner.getName());
				continue;
			}
			// Core 27.11e (user quiz 27.11 12:11: "an alliance never registers against its alliance - it helps it and registers on its side"):
			// an ally already on a side - the same side, no vote.
			final Clan ally = allyOnSide(siege, clan);
			if (ally != null)
			{
				final boolean attack = siege.checkIsAttacker(ally);
				if (attack)
				{
					siege.registerAttacker(leader, true);
				}
				else
				{
					siege.registerDefender(leader, true);
					approveAlly(siege, clan, owner);
				}
				s.log((attack ? "идём на осаду замка " : "встаём на защиту замка ") + c.getName() + " вместе с союзником " + ally.getName());
				continue;
			}
			final double ratio = guardsEstimate(c) / Math.max(1, AiClanWar.power(clan));
			AiClan.vote(s, clan, "идти на осаду замка " + c.getName() + (owner == null ? " (у стражи)" : " (владеет " + owner.getName() + ")"), "SIEGE", voter ->
			{
				final AiBot b = AiClan.bot(voter);
				if (b == null)
				{
					return Boolean.TRUE;
				}
				final AiPersona.Traits t = b.getPersona().traits();
				return ((t.bravery() * 0.4) + (t.aggression() * 0.3) + (t.greed() * 0.1) + 0.2 - (ratio * 0.2) + (owner != null && clan.isAtWarWith(owner.getId()) ? 0.3 : 0) + ((RND.nextDouble() - 0.5) * 0.2)) >= 0.45;
			}, yes ->
			{
				if (yes && (leader != null) && !siege.isTimeRegistrationOver() && !siege.checkIsAttacker(clan) && !siege.checkIsDefender(clan) && !siege.checkIsDefenderWaiting(clan))
				{
					final Clan allyNow = allyOnSide(siege, clan);
					if ((allyNow != null) && !siege.checkIsAttacker(allyNow))
					{
						siege.registerDefender(leader, true); // Core 27.11e: an ally took the defence meanwhile - with it, never against it.
						approveAlly(siege, clan, owner);
						s.log("встаём на защиту замка " + c.getName() + " вместе с союзником " + allyNow.getName());
						return;
					}
					siege.registerAttacker(leader, true);
					s.log("записались на осаду замка " + c.getName());
					AiClanTalk.event(s, clan, AiClan.bot(leader.getName()), "Клан записался на осаду замка " + c.getName() + " " + new java.text.SimpleDateFormat("dd.MM 'в' HH:mm").format(siege.getSiegeDate().getTime()) + ". Скажи клану: сбор за полчаса у замка, свитки воскрешения, зелья, бафы.", "Идём на осаду " + c.getName() + " " + new java.text.SimpleDateFormat("dd.MM 'в' HH:mm").format(siege.getSiegeDate().getTime()) + "! Сбор у замка за полчаса.");
					if (owner != null)
					{
						AiClanWar.grievance(AiClan.state(owner.getId()), clan.getId(), 8, clan.getName() + " пришли за нашим замком");
					}
				}
			});
		}
	}

	/** Core 27.11e: a clan of the same alliance registered on a side of this siege (an attacker first, then a defender), null - none. */
	static Clan allyOnSide(Siege siege, Clan clan)
	{
		if ((clan == null) || (clan.getAllyId() <= 0))
		{
			return null;
		}
		for (java.util.Collection<org.l2jmobius.gameserver.mechanics.siege.SiegeClan> side : List.of(siege.getAttackerClans(), siege.getDefenderClans(), siege.getDefenderWaitingClans()))
		{
			for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : side)
			{
				final Clan o = AiClanCore.clan(sc.getClanId());
				if ((o != null) && (o != clan) && (o.getAllyId() == clan.getAllyId()))
				{
					return o;
				}
			}
		}
		return null;
	}

	/** Core 27.11e: a bot owner approves the defence request of its ally / its defenders' ally at once (a live owner approves himself). */
	private static void approveAlly(Siege siege, Clan clan, Clan owner)
	{
		if ((owner != null) && AiClan.botLed(owner) && siege.checkIsDefenderWaiting(clan))
		{
			siege.approveSiegeDefenderClan(clan.getId());
		}
	}

	private static double guardsEstimate(Castle c)
	{
		return c.getOwnerId() > 0 ? AiClanWar.power(AiClanCore.clan(c.getOwnerId())) * 0.8 : 900;
	}

	/** Members of registered clans (and the owner) get the siege duty from 30 min before. */
	/** The duty of the sides' bots (40+); {@code defendersOnly} - the castle is manned first (Core 27.11). */
	private static void assign(Castle c, Siege siege, boolean defendersOnly)
	{
		for (AiClan.State s : AiClan.states())
		{
			final Clan clan = s.clan();
			if ((clan == null) || !(siege.checkIsAttacker(clan) || siege.checkIsDefender(clan) || (clan.getId() == c.getOwnerId())) || (defendersOnly && siege.checkIsAttacker(clan)))
			{
				continue;
			}
			for (AiBot b : AiClan.bots(clan))
			{
				if ((b.getPlayer().getLevel() >= AiSiegeDebug.minLevel(c.getResidenceId())) && !AiRaid.busy(b) && DUTY.putIfAbsent(b.getName().toLowerCase(), c.getResidenceId()) == null)
				{
					AiClanDuty.end(b, "осада");
					b.setHunting(false);
					// Core 06.12 (user quiz 06.12): no Blessed Scrolls of Resurrection for a siege (were 50 - free, then bought); the plain ones of the preparation.
					b.dropTrip("осада"); // Core 27.11e: no shop / warehouse trip hangs over a siege duty.
					b.event("siege", "осада замка " + c.getName() + ": " + (siege.checkIsAttacker(clan) ? "штурм" : "защита"));
				}
			}
		}
	}

	/**
	 * User 18.11: the NPC guards of a castle held by the guards fit the attackers - as many as the attackers, fewer if they are much
	 * higher in level; a clan's castle keeps its guards (and its mercenaries) - the defence is the clan's own job.
	 */
	private static void fitGuards(Castle c, Siege siege)
	{
		if (c.getOwnerId() > 0)
		{
			return;
		}
		int attackers = 0;
		double levels = 0;
		for (Player p : siege.getAttackersInZone())
		{
			attackers++;
			levels += p.getLevel();
		}
		if (attackers == 0)
		{
			for (AiClan.State s : AiClan.states())
			{
				final Clan clan = s.clan();
				if ((clan != null) && siege.checkIsAttacker(clan))
				{
					for (Player p : AiClanCore.online(clan))
					{
						attackers++;
						levels += p.getLevel();
					}
				}
			}
		}
		final double avg = attackers == 0 ? 60 : levels / attackers;
		final List<Npc> guards = new ArrayList<>();
		for (Spawn sp : siege.getSiegeGuardManager().getSiegeGuardSpawn())
		{
			final Npc n = sp.getLastSpawn();
			if ((n != null) && !n.isDead())
			{
				guards.add(n);
			}
		}
		if (guards.isEmpty())
		{
			return;
		}
		final double gl = guards.stream().mapToInt(Npc::getLevel).average().orElse(avg);
		final double factor = Math.max(0.3, Math.min(1, 1 - ((gl - avg) / 20.0)));
		final int keep = Math.max(4, (int) Math.round(attackers * factor * 0.8)); // User 18.11: the guards a bit weaker.
		java.util.Collections.shuffle(guards, RND);
		for (int i = keep; i < guards.size(); i++)
		{
			guards.get(i).deleteMe();
		}
		java.util.logging.Logger.getLogger(AiSiege.class.getName()).info("AiSiege: " + c.getName() + " - " + attackers + " attackers (avg level " + (int) avg + "), siege guards " + guards.size() + " -> " + Math.min(keep, guards.size()) + ".");
	}

	// ---------------------------------------------------------------- the bot at a siege

	/** The siege drives the member. @return {@code true} while it does */
	static boolean botTick(AiBot bot, Player me)
	{
		final MercJob job = MERC_JOBS.get(bot.getName().toLowerCase());
		if ((job != null) && !DUTY.containsKey(bot.getName().toLowerCase()) && mercTick(bot, me, job))
		{
			return true;
		}
		final Integer castleId = DUTY.get(bot.getName().toLowerCase());
		if (castleId == null)
		{
			return false;
		}
		final Castle c = CastleManager.getInstance().getCastleById(castleId);
		final Siege siege = c == null ? null : c.getSiege();
		final Clan clan = me.getClan();
		if ((siege == null) || (clan == null) || me.isDead())
		{
			return me.isDead() && (siege != null);
		}
		// Core 27.11e (the test of 27.11 11:38: Wilix, the attacking leader, rested sitting when the duty came and sat 6.5 min at the camp,
		// "MOVEMENT DISABLED"): a duty stands the bot up - nobody on a siege duty sits.
		if (me.isSitting() && !me.isCastingNow())
		{
			bot.stand();
		}
		final boolean attacker = siege.checkIsAttacker(clan);
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		final Npc anchor = art;
		if (siege.isInProgress() && AiRaid.manaLow(me))
		{
			AiRaid.drinkMana(me); // User 18.11: mana potions in raids and sieges. Core 27.11f: every class, below 20 % MP (was: Bishops, 25 %).
		}
		if (!siege.isInProgress())
		{
			if (((siege.getSiegeDate().getTimeInMillis() - System.currentTimeMillis()) > 10 * 60_000L) && AiRevive.prep(bot, me, "осадой"))
			{
				return true; // Core 19.11 (user 19.11): 20-30 resurrection scrolls, shots up to 10 000 before the siege.
			}
			// Core 27.11f (user quiz 27.11, round 7): before a real siege (not the GM's test) the mana potions up to 500 (casters) / 200
			// (fighters) - from the bag's money only, as many as it pays.
			if (!AiSiegeDebug.holds(castleId) && ((siege.getSiegeDate().getTimeInMillis() - System.currentTimeMillis()) > 10 * 60_000L) && AiRevive.siegeMana(bot, me))
			{
				return true;
			}
			AiSiegeWar.prepEngines(bot, me); // Core 26.11: a dwarf's golem / cannon crystals in a town - Core 05.12: bought (the clan's treasury helps).
			// Core 26.11 (user quiz 26.11 #2, "march"): the core sends everyone but the owner out of the battlefield at the start - the
			// attackers (and an owner's allies) wait at the rally point outside it; the owner's men take their posts inside.
			final AiSiegePlan.Plan plan = AiSiegePlan.of(c);
			final boolean owner = clan.getId() == c.getOwnerId();
			int[] p = null;
			if (owner)
			{
				final AiSiegePlan.Pt post = AiSiegeWar.startPoint(bot, c);
				p = post != null ? new int[]
				{
					post.x(),
					post.y(),
					post.z()
				} : point(anchor);
			}
			else if (attacker && (anchor != null) && ((siege.getSiegeDate().getTimeInMillis() - System.currentTimeMillis()) > MARCH_MS))
			{
				// Core 27.11 (user quiz 27.11, "gather and march"): the attackers gather in the castle's town (supplies, buffs) and march
				// to the castle a few minutes before the start - the defenders are inside by then.
				org.l2jmobius.gameserver.entity.Location town = null;
				try
				{
					town = org.l2jmobius.gameserver.data.xml.MapRegionData.getInstance().getTeleToLocation(anchor, org.l2jmobius.gameserver.entity.actor.enums.player.TeleportWhereType.TOWN);
				}
				catch (Exception e)
				{
					// The rally point below.
				}
				if ((town == null) || (Math.hypot(town.getX() - anchor.getX(), town.getY() - anchor.getY()) > 30_000))
				{
					town = (plan != null) && plan.ready && (plan.rally != null) ? plan.rally.loc() : null;
				}
				p = town == null ? null : new int[]
				{
					town.getX() + RND.nextInt(400) - 200,
					town.getY() + RND.nextInt(400) - 200,
					town.getZ()
				};
			}
			else if ((plan != null) && plan.ready && (plan.rally != null))
			{
				p = new int[]
				{
					plan.rally.x() + RND.nextInt(400) - 200,
					plan.rally.y() + RND.nextInt(400) - 200,
					plan.rally.z()
				};
			}
			else
			{
				p = attacker ? camp(c, anchor) : point(anchor);
			}
			if ((p != null) && AiClanHall.prepare(bot, me, p[0], p[1], p[2]))
			{
				return true; // Core 18.11d: the clan gathers in its hall - the manager's buffs and teleport.
			}
			if ((p != null) && owner && AiSiegeWar.ownerWalk(bot, me, c, p[0], p[1], p[2], "осада " + c.getName()))
			{
				return true; // Core 26.11: the owner opens his gates outside a siege.
			}
			if (p != null)
			{
				final boolean inTown = attacker && ((siege.getSiegeDate().getTimeInMillis() - System.currentTimeMillis()) > MARCH_MS);
				AiClanDuty.travel(bot, me, p[0], p[1], p[2], 300, (owner ? "защита " : inTown ? "сбор в городе перед осадой " : "марш к осаде ") + c.getName());
			}
			return true;
		}
		// Core 18.11d: the attacking leader raises the headquarters near the camp (Build Headquarters, 300 Gemstone C).
		if (attacker && me.isClanLeader() && headquarters(bot, me, c, clan))
		{
			return true;
		}
		if (bot.getCombat().isFighting())
		{
			return true;
		}
		// Core 26.11 (user quiz 26.11): the war of squads - tasks, rescues, regroups, escorts, golems, the Mass Gatekeeper.
		if (AiSiegeWar.act(bot, me, c, siege, attacker))
		{
			return true;
		}
		// 0. Core 19.11c (user 19.11 quiz, siege roles by the guides): guard the leader on the seal / kill the one sealing, the control
		// towers, the headquarters flags and the siege summons.
		if (duty(bot, me, siege, c, clan, attacker))
		{
			return true;
		}
		// 1. Enemies near: defenders / attackers of other clans (several attacker clans fight each other too).
		final Player enemy = nearestEnemy(me, siege, attacker ? 1200 : 1500);
		if (enemy != null)
		{
			bot.getCombat().engage(enemy, "осада " + c.getName() + ": бьёт " + enemy.getName());
			return true;
		}
		if (!attacker)
		{
			final int[] p = point(anchor);
			if ((p != null) && (me.calculateDistance2D(new org.l2jmobius.gameserver.entity.Location(p[0], p[1], p[2])) > 600))
			{
				AiClanDuty.travel(bot, me, p[0], p[1], p[2], 300, "к артефакту " + c.getName());
			}
			return true;
		}
		// 2. The leader at the artifact: the Seal of Ruler.
		if ((art != null) && me.isClanLeader() && (me.calculateDistance3D(art) < 150)) // Core 26.11: the core reads it from 200.
		{
			final Skill seal = me.getKnownSkill(SEAL_OF_RULER);
			if ((seal != null) && !me.isCastingNow())
			{
				bot.getCombat().castBuff(me, art, seal);
				AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.CLAN, "Ставлю печать! Прикройте!");
			}
			return true;
		}
		// 3. The nearest closed door between the bot and the artifact.
		final Door door = nearestDoor(me, c);
		if ((door != null) && (me.calculateDistance3D(door) < 2500))
		{
			if (!bot.getCombat().isFighting())
			{
				bot.getCombat().engage(door, "осада " + c.getName() + ": ломает ворота");
			}
			return true;
		}
		// 4. To the artifact (the leader to seal it, the rest to guard him).
		if (art != null)
		{
			bot.go(art.getX(), art.getY(), art.getZ(), me.isClanLeader() ? 80 : 500, "осада " + c.getName() + ": к артефакту");
		}
		return true;
	}

	/** Core 26.11: while a bot on duty fights - a target that matters more (AiSiegeWar). */
	static void inFight(AiBot bot, Player me)
	{
		if (busy(bot))
		{
			AiSiegeWar.inFight(bot, me);
		}
	}

	/** A clan leader reading the Seal of Ruler at an artifact (Core 19.11c: guarded by his side, killed first by the defenders). */
	static boolean isLeaderSealing(Player p)
	{
		return (p != null) && p.isClanLeader() && p.isCastingNow() && (p.getLastSkillCast() != null) && (p.getLastSkillCast().getId() == SEAL_OF_RULER);
	}

	/** A player of a side the bot fights in this siege (the same test as {@link #nearestEnemy}). */
	private static boolean foe(Player me, Siege siege, Player o)
	{
		if (o.isDead() || (o.getClanId() == me.getClanId()) || ((o.getAllyId() > 0) && (o.getAllyId() == me.getAllyId())) || (o.getClan() == null) || !siege.checkIfInZone(o))
		{
			return false;
		}
		final Clan oc = o.getClan();
		return siege.checkIsDefender(oc) || siege.checkIsAttacker(oc) || (oc.getCastleId() == siege.getCastle().getResidenceId());
	}

	/**
	 * Core 19.11c (user 19.11 quiz: "осады: роли"; l2base.su / linedia sieges). Attack: while the own leader reads the seal - a healer
	 * stands by him (the heal reflex heals him first), the others kill the enemy nearest to him; daggers, archers and warriors break the
	 * control towers (else the guards rise again). Defense: the attacker reading the seal first, then the headquarters flags, the siege
	 * summons (golems, cannons) and the attacking clan leaders.
	 * @return it acted
	 */
	private static boolean duty(AiBot bot, Player me, Siege siege, Castle c, Clan clan, boolean attacker)
	{
		final AiTactics.Role role = AiTactics.role(me);
		if (attacker)
		{
			final Player leader = (clan.getLeader() == null) ? null : clan.getLeader().getPlayer();
			if ((leader != null) && (leader != me) && isLeaderSealing(leader) && (me.calculateDistance2D(leader) < 2500))
			{
				if (AiGroup.isHealer(me))
				{
					if (me.calculateDistance2D(leader) > 450)
					{
						bot.go(leader.getX(), leader.getY(), leader.getZ(), 300, "осада " + c.getName() + ": к лидеру на печати");
					}
					return true;
				}
				Player threat = null;
				for (Player o : World.getVisibleObjectsInRange(leader, Player.class, 900))
				{
					if (foe(me, siege, o) && ((threat == null) || (o.getTarget() == leader) || (leader.calculateDistance2D(o) < leader.calculateDistance2D(threat))))
					{
						threat = o;
						if (o.getTarget() == leader)
						{
							break;
						}
					}
				}
				if (threat != null)
				{
					bot.getCombat().engage(threat, "осада " + c.getName() + ": прикрывает лидера на печати от " + threat.getName());
					return true;
				}
			}
			if ((role == AiTactics.Role.DAGGER) || (role == AiTactics.Role.ARCHER) || (role == AiTactics.Role.WARRIOR))
			{
				for (Tower t : World.getVisibleObjectsInRange(me, Tower.class, 1800))
				{
					if (!t.isDead() && t.isAutoAttackable(me) && siege.checkIfInZone(t))
					{
						bot.getCombat().engage(t, "осада " + c.getName() + ": ломает башню " + t.getName());
						return true;
					}
				}
			}
			return false;
		}
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, 2000))
		{
			if (foe(me, siege, o) && siege.checkIsAttacker(o.getClan()) && isLeaderSealing(o))
			{
				bot.getCombat().engage(o, "осада " + c.getName() + ": убить " + o.getName() + " - читает печать!");
				return true;
			}
		}
		for (SiegeFlag f : World.getVisibleObjectsInRange(me, SiegeFlag.class, 1500))
		{
			if (!f.isDead() && f.isAutoAttackable(me))
			{
				bot.getCombat().engage(f, "осада " + c.getName() + ": сносит флаг атакующих");
				return true;
			}
		}
		for (Summon s : World.getVisibleObjectsInRange(me, Summon.class, 1200))
		{
			final Player owner = s.getOwner();
			if (!s.isDead() && (owner != null) && (owner.getClan() != null) && siege.checkIsAttacker(owner.getClan()) && siege.checkIfInZone(s))
			{
				bot.getCombat().engage(s, "осада " + c.getName() + ": осадный саммон " + s.getName());
				return true;
			}
		}
		if (role != AiTactics.Role.HEALER)
		{
			for (Player o : World.getVisibleObjectsInRange(me, Player.class, 1200))
			{
				if (foe(me, siege, o) && o.isClanLeader() && siege.checkIsAttacker(o.getClan()))
				{
					bot.getCombat().engage(o, "осада " + c.getName() + ": лидер атакующих " + o.getName());
					return true;
				}
			}
		}
		return false;
	}

	private static Player nearestEnemy(Player me, Siege siege, int range)
	{
		Player best = null;
		double d = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if (o.isDead() || (o.getClanId() == me.getClanId()) || ((o.getAllyId() > 0) && (o.getAllyId() == me.getAllyId())) || (o.getClan() == null) || !siege.checkIfInZone(o))
			{
				continue;
			}
			final boolean foe = AiSiegeWar.foe(me, siege, o) && !AiSiegeWar.doorBetween(me, o); // Core 27.11: the attacking clans are one side.
			final double sc = foe ? AiSiegeWar.killScore(me, o, me.calculateDistance3D(o)) : Double.MAX_VALUE; // Core 27.11i: the kill order.
			if (sc < d)
			{
				d = sc;
				best = o;
			}
		}
		return best;
	}

	/** The closed door nearest to the bot that is nearer to the artifact than the bot (on its way in). */
	private static Door nearestDoor(Player me, Castle c)
	{
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		Door best = null;
		double bd = Double.MAX_VALUE;
		for (Door d : c.getDoors())
		{
			if (d.isOpen() || d.isDead())
			{
				continue;
			}
			if ((art != null) && (d.calculateDistance3D(art) > me.calculateDistance3D(art)))
			{
				continue;
			}
			final double dist = me.calculateDistance3D(d);
			if (dist < bd)
			{
				bd = dist;
				best = d;
			}
		}
		return best;
	}

	/** The attackers' camp: 700 outside the door farthest from the artifact. */
	private static int[] camp(Castle c, Npc art)
	{
		Door outer = null;
		double far = -1;
		for (Door d : c.getDoors())
		{
			final double dist = art == null ? 0 : d.calculateDistance3D(art);
			if (dist > far)
			{
				far = dist;
				outer = d;
			}
		}
		if ((outer == null) || (art == null))
		{
			return null;
		}
		final double a = Math.atan2(outer.getY() - art.getY(), outer.getX() - art.getX());
		return new int[]
		{
			outer.getX() + (int) (Math.cos(a) * 700),
			outer.getY() + (int) (Math.sin(a) * 700),
			outer.getZ()
		};
	}

	private static int[] point(Npc n)
	{
		return n == null ? null : new int[]
		{
			n.getX() + RND.nextInt(300) - 150,
			n.getY() + RND.nextInt(300) - 150,
			n.getZ()
		};
	}

	/**
	 * Core 18.11e (the siege debugger): the bots on duty at this castle are put at their places - the attackers at the camp before the
	 * outer gate, the defenders at the artifact (the core sends everyone but the owner out of the zone when a siege starts).
	 * Core 27.11f (user quiz 27.11, round 7: "everybody teleported by TP 30m / 1h / 2h must be full"): the dead of the duty are raised
	 * and put there too, everybody placed gets full HP / MP / CP and the skills' reuse reset; the live players of the sides (the
	 * registered clans and the owner, online, not bots) are teleported the same way - the attackers to their HQ zone, the defenders to
	 * the artifact.
	 * @return what was done, for the siege log
	 */
	static String placeDuty(Castle c)
	{
		final Npc art = c.getArtefacts().stream().findFirst().orElse(null);
		final int[] camp = camp(c, art);
		final Siege siege = c.getSiege();
		int n = 0;
		int raised = 0;
		for (Map.Entry<String, Integer> e : DUTY.entrySet())
		{
			if (e.getValue() != c.getResidenceId())
			{
				continue;
			}
			final AiBot b = AiBotManager.getInstance().getBot(e.getKey());
			final Player p = b == null ? null : b.getPlayer();
			if ((p == null) || (p.getClan() == null))
			{
				continue;
			}
			if (p.isDead())
			{
				p.doRevive(); // Core 27.11f: the dead of the duty stand up at their places (AiBot.resWait sees it alive).
				raised++;
			}
			// Core 26.11: the squads' places - the attackers in the HQ zone before the front, the defenders by their task (the artifact,
			// behind their gate, the courtyard for a sortie).
			final AiSiegePlan.Pt pt = AiSiegeWar.startPoint(b, c);
			final boolean attacker = siege.checkIsAttacker(p.getClan());
			final int[] at = pt != null ? new int[]
			{
				pt.x(),
				pt.y(),
				pt.z()
			} : attacker ? camp : point(art);
			if (at == null)
			{
				fresh(p);
				continue;
			}
			b.getMove().reset();
			p.teleToLocation(at[0] + RND.nextInt(80) - 40, at[1] + RND.nextInt(80) - 40, at[2]);
			b.finishTeleportIfNeeded();
			fresh(p);
			b.getCombat().freshBuffs(); // Core 27.11j: the buffers buff their parties at once.
			b.event("siege", "тестовая осада: на месте, полные HP / MP / CP, откаты сброшены");
			n++;
		}
		// The live players of the sides (user quiz 27.11, round 7: "the live players too").
		final AiSiegePlan.Plan plan = AiSiegePlan.of(c);
		final List<Clan> sides = new ArrayList<>();
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : siege.getAttackerClans())
		{
			sides.add(AiClanCore.clan(sc.getClanId()));
		}
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : siege.getDefenderClans())
		{
			sides.add(AiClanCore.clan(sc.getClanId()));
		}
		sides.add(c.getOwner());
		final List<String> humans = new ArrayList<>();
		for (Clan clan : sides)
		{
			if (clan == null)
			{
				continue;
			}
			for (Player p : clan.getOnlineMembers(0))
			{
				if ((p == null) || AiBotManager.getInstance().isBot(p) || humans.contains(p.getName()) || p.isInOlympiadMode() || p.inObserverMode() || p.isJailed())
				{
					continue;
				}
				if (p.isDead())
				{
					p.doRevive();
					raised++;
				}
				final boolean attacker = siege.checkIsAttacker(clan);
				final AiSiegePlan.Pt hq = (plan != null) && plan.ready ? plan.hq : null;
				final int[] at = attacker ? (hq != null ? new int[]
				{
					hq.x(),
					hq.y(),
					hq.z()
				} : camp) : point(art);
				if (at != null)
				{
					p.teleToLocation(at[0] + RND.nextInt(120) - 60, at[1] + RND.nextInt(120) - 60, at[2]);
				}
				fresh(p);
				p.sendMessage("Test siege of " + c.getName() + ": you are at your place - full HP / MP / CP, skills ready.");
				humans.add(p.getName());
			}
		}
		return n + " bot(s) at their places" + (raised > 0 ? ", raised " + raised : "") + (humans.isEmpty() ? "" : ", players " + String.join(", ", humans)) + " - full HP / MP / CP, skills' reuse reset";
	}

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9: "karma to 0 before and after the test siege - the bots and the live players of the
	 * sides"): the bots on duty at {@code c} and the online players of its sides (attackers, defenders, the owner) lose their karma.
	 * @return how many had karma
	 */
	static int clearKarma(Castle c)
	{
		final Siege siege = c.getSiege();
		final Set<Player> who = new java.util.HashSet<>();
		for (Map.Entry<String, Integer> e : DUTY.entrySet())
		{
			final AiBot b = e.getValue() == c.getResidenceId() ? AiBotManager.getInstance().getBot(e.getKey()) : null;
			if ((b != null) && (b.getPlayer() != null))
			{
				who.add(b.getPlayer());
			}
		}
		final List<Clan> sides = new ArrayList<>();
		if (siege != null)
		{
			for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : siege.getAttackerClans())
			{
				sides.add(AiClanCore.clan(sc.getClanId()));
			}
			for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : siege.getDefenderClans())
			{
				sides.add(AiClanCore.clan(sc.getClanId()));
			}
		}
		sides.add(c.getOwner());
		for (Clan clan : sides)
		{
			if (clan != null)
			{
				for (Player p : clan.getOnlineMembers(0))
				{
					if (p != null)
					{
						who.add(p);
					}
				}
			}
		}
		int n = 0;
		for (Player p : who)
		{
			if (p.getKarma() > 0)
			{
				p.setKarma(0);
				p.broadcastUserInfo();
				n++;
			}
		}
		return n;
	}

	/** Core 27.11f: full HP / MP / CP and every skill ready (as the GM's //reset_skill_reuse and //heal do). */
	private static void fresh(Player p)
	{
		p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
		p.setCurrentCp(p.getMaxCp());
		p.resetTimeStamps();
		p.resetDisabledSkills();
		p.sendPacket(new org.l2jmobius.gameserver.network.serverpackets.SkillCoolTime(p));
	}

	/** Core 27.11 (user quiz 27.11): the test siege began - the attackers' dwarves get the machines' crystals for {@code minutes}. */
	static void supplyEngines(Castle c, int minutes)
	{
		for (Map.Entry<String, Integer> e : DUTY.entrySet())
		{
			if (e.getValue() != c.getResidenceId())
			{
				continue;
			}
			final AiBot b = AiBotManager.getInstance().getBot(e.getKey());
			final Player p = b == null ? null : b.getPlayer();
			if ((p != null) && (p.getClan() != null) && c.getSiege().checkIsAttacker(p.getClan()))
			{
				AiSiegeWar.prepEnginesHere(b, p, minutes);
			}
		}
	}

	/** Core 19.11: where a dead bot on siege duty revives - the attackers at their flag, the defenders in the castle. */
	static org.l2jmobius.gameserver.entity.actor.enums.player.TeleportWhereType reviveWhere(AiBot bot)
	{
		final Integer id = DUTY.get(bot.getName().toLowerCase());
		final Castle c = id == null ? null : CastleManager.getInstance().getCastleById(id);
		final Player p = bot.getPlayer();
		if ((c != null) && (p != null) && (p.getClan() != null) && c.getSiege().checkIsAttacker(p.getClan()))
		{
			return org.l2jmobius.gameserver.entity.actor.enums.player.TeleportWhereType.SIEGEFLAG;
		}
		return c == null ? org.l2jmobius.gameserver.entity.actor.enums.player.TeleportWhereType.TOWN : org.l2jmobius.gameserver.entity.actor.enums.player.TeleportWhereType.CASTLE;
	}

	/** Core 18.11e: the GM changed the owner - no reputation, no announcement (ownerChange sees nothing new). */
	static void quietOwner(Castle c)
	{
		LAST_OWNER.put(c.getResidenceId(), c.getOwnerId());
	}

	// ---------------------------------------------------------------- ownership

	/** A castle changed hands: reputation (5 000, Aden and Goddard 25 000 - user 18.11), the lord's tax, the chronicle. */
	private static void ownerChange(Castle c)
	{
		final int owner = c.getOwnerId();
		final Integer before = LAST_OWNER.put(c.getResidenceId(), owner);
		if ((before == null) || (before == owner) || (owner <= 0))
		{
			return;
		}
		final Clan clan = AiClanCore.clan(owner);
		if (clan == null)
		{
			return;
		}
		final boolean big = (c.getResidenceId() == 5) || (c.getResidenceId() == 7);
		final int core = org.l2jmobius.gameserver.config.FeatureConfig.TAKE_CASTLE_POINTS;
		AiClanCore.addRep(clan, (big ? 25_000 : 5_000) - core); // The core gave TakeCastlePoints already.
		final AiClan.State s = AiClan.ensure(clan);
		final AiBot lord = AiClan.bot(AiClanCore.leaderName(clan));
		if (lord != null)
		{
			final AiPersona.Traits t = lord.getPersona().traits();
			c.setTaxPercent((int) Math.round(5 + (t.greed() * 15) - (t.honor() * 5)));
		}
		for (AiBot b : AiClan.bots(clan))
		{
			if (DUTY.containsKey(b.getName().toLowerCase()))
			{
				s.set(SIEGES + b.getName(), s.num(SIEGES + b.getName(), 0) + 1);
				AiClan.merit(s, b.getName(), 20, "взяли замок " + c.getName());
			}
		}
		s.log("клан взял замок " + c.getName() + " (+" + (big ? 25_000 : 5_000) + " репутации)");
		AiClanCore.announce("Клан " + clan.getName() + " захватил замок " + c.getName() + "! Новый лорд — " + AiClanCore.leaderName(clan) + ".");
		AiChronicle.note(AiClanCore.leaderName(clan), "клан " + clan.getName() + " взял замок " + c.getName() + "; " + AiClanCore.leaderName(clan) + " стал лордом", 5);
		final Clan old = AiClanCore.clan(before);
		if (old != null)
		{
			AiClanWar.grievance(AiClan.state(before), owner, 25, clan.getName() + " отняли наш замок " + c.getName());
		}
	}

	/** The lord moves the castle's tax income into the clan treasury now and then. */
	private static void taxes()
	{
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Clan clan = AiClanCore.clan(c.getOwnerId());
			if ((clan == null) || !AiClan.botLed(clan) || (c.getTreasury() < 200_000) || (RND.nextDouble() > 0.1))
			{
				continue;
			}
			final int amount = c.getTreasury() - 100_000;
			if (c.addToTreasuryNoTax(-amount))
			{
				clan.getWarehouse().addItem(org.l2jmobius.gameserver.entity.item.enums.ItemProcessType.TRANSFER, AiClanCore.ADENA, amount, null, null);
				final AiClan.State s = AiClan.state(clan.getId());
				if (s != null)
				{
					s.log("налоги замка " + c.getName() + " в казну: " + AiClan.fmt(amount));
				}
			}
		}
	}

	// ---------------------------------------------------------------- goals: mercenaries for the owner

	/** The owner of a castle saves for mercenaries (user 18.11: clans may buy NPC defenders at a standard price). */
	static void goalOption(AiClan.State s, Clan clan, List<String[]> options)
	{
		if (clan.getCastleId() <= 0)
		{
			return;
		}
		options.add(new String[]
		{
			"MERC",
			Integer.toString(MERC_BUDGET),
			"наёмники для защиты замка (билеты у Mercenary Manager)",
			"6"
		});
	}

	/** The treasury has the sum: the lord gets the job - to the castle's Mercenary Manager, the tickets, their places (Core 18.11d). */
	static boolean goalDone(AiClan.State s, Clan clan)
	{
		if (!s.goal.equals("MERC"))
		{
			return false;
		}
		final Castle c = CastleManager.getInstance().getCastleById(clan.getCastleId());
		if ((c == null) || (AiClanCore.treasury(clan) < s.goalCost))
		{
			return c == null;
		}
		final AiBot lord = AiClan.bot(AiClanCore.leaderName(clan));
		if ((lord == null) || MERC_JOBS.containsKey(lord.getName().toLowerCase()))
		{
			return false;
		}
		final MercJob job = planMercs(c, clan, (int) Math.min(AiClanCore.treasury(clan) - 200_000, MERC_BUDGET * 2L));
		if (job == null)
		{
			return false;
		}
		MERC_JOBS.put(lord.getName().toLowerCase(), job);
		s.log("лорд идёт к Mercenary Manager замка " + c.getName() + ": " + job.tickets.values().stream().mapToInt(Integer::intValue).sum() + " билетов наёмников");
		return true;
	}

	/**
	 * The tickets by the budget (user 18.11 #2: types and number by the attackers' strength and the treasury): Greater Recruits for a rich
	 * lord, Mercenaries for a middle one, Recruits else; swordsmen and spearmen on the move by the gates, archers, a cleric and a wizard
	 * standing by the artifact.
	 */
	private static MercJob planMercs(Castle c, Clan clan, int budget)
	{
		final int npcId = MERC_MANAGERS[Math.max(0, Math.min(MERC_MANAGERS.length - 1, c.getResidenceId() - 1))];
		final Map<String, Product> byName = new java.util.HashMap<>();
		for (int n = 1; n <= 6; n++)
		{
			final BuyListHolder list = BuyListData.getInstance().getBuyList((npcId * 10) + n);
			if (list == null)
			{
				continue;
			}
			for (Product p : list.getProducts())
			{
				byName.putIfAbsent(p.getItem().getName(), p);
			}
		}
		if (byName.isEmpty())
		{
			return null;
		}
		final String tier = budget >= 2_500_000 ? "Greater Recruit" : budget >= 1_200_000 ? "Mercenary" : "Recruit";
		final String[][] mix =
		{
			{
				"Sword/Mobile",
				"3"
			},
			{
				"Spear/Mobile",
				"2"
			},
			{
				"Bow/Stationary",
				"3"
			},
			{
				"Cleric/Stationary",
				"1"
			},
			{
				"Wizard/Stationary",
				"1"
			}
		};
		final MercJob job = new MercJob(c.getResidenceId());
		int spent = 0;
		for (int round = 0; round < 3; round++)
		{
			for (String[] m : mix)
			{
				Product p = null;
				for (Map.Entry<String, Product> e : byName.entrySet())
				{
					if (e.getKey().startsWith(tier + " Posting Ticket") && e.getKey().contains(m[0]))
					{
						p = e.getValue();
					}
				}
				if (p == null)
				{
					continue;
				}
				for (int i = 0; i < Integer.parseInt(m[1]); i++)
				{
					if ((spent + p.getPrice()) > budget)
					{
						break;
					}
					spent += p.getPrice();
					job.tickets.merge(p.getItemId(), 1, Integer::sum);
					job.prices.put(p.getItemId(), p.getPrice());
				}
			}
			if ((spent * 2) > budget)
			{
				break;
			}
		}
		return job.tickets.isEmpty() ? null : job;
	}

	private static Npc mercManager(Castle c)
	{
		final int npcId = MERC_MANAGERS[Math.max(0, Math.min(MERC_MANAGERS.length - 1, c.getResidenceId() - 1))];
		for (org.l2jmobius.gameserver.entity.WorldObject o : World.getVisibleObjects())
		{
			if ((o instanceof Npc n) && (n.getId() == npcId))
			{
				return n;
			}
		}
		return null;
	}

	/** The lord's merc job: walk to the manager, pay from the treasury at the buylist price, place every ticket. @return busy */
	private static boolean mercTick(AiBot bot, Player me, MercJob job)
	{
		final long now = System.currentTimeMillis();
		final Castle c = CastleManager.getInstance().getCastleById(job.castleId);
		final Clan clan = me.getClan();
		if ((c == null) || (clan == null) || (c.getOwnerId() != clan.getId()) || ((now - job.created) > (7 * 24 * 3_600_000L)) || (c.getSiege() == null))
		{
			MERC_JOBS.remove(bot.getName().toLowerCase());
			return false;
		}
		if ((now < job.waitUntil) || c.getSiege().isInProgress() || bot.getCombat().isFighting() || me.isDead())
		{
			return false;
		}
		final AiClan.State s = AiClan.state(clan.getId());
		if (!job.bought)
		{
			if (!job.force && !SevenSigns.getInstance().isSealValidationPeriod())
			{
				job.waitUntil = now + 3_600_000L; // As in the game: the tickets are sold only in the seal validation period.
				if (s != null)
				{
					s.log("наёмников продают только в период печатей Семи Печатей - лорд ждёт");
				}
				return false;
			}
			final Npc mgr = mercManager(c);
			if (mgr == null)
			{
				MERC_JOBS.remove(bot.getName().toLowerCase());
				return false;
			}
			if (me.calculateDistance3D(mgr) > 150)
			{
				if ((c.getSiege() != null) && AiSiegeWar.ownerWalk(bot, me, c, mgr.getX(), mgr.getY(), mgr.getZ(), "к Mercenary Manager"))
				{
					return true; // Core 26.11: the manager is inside - the lord opens his gates.
				}
				if (AiClanDuty.travel(bot, me, mgr.getX(), mgr.getY(), mgr.getZ(), 120, "к Mercenary Manager замка " + c.getName()) < 0)
				{
					job.waitUntil = now + 1_800_000L;
				}
				return true;
			}
			int total = 0;
			for (Map.Entry<Integer, Integer> e : job.tickets.entrySet())
			{
				total += job.prices.get(e.getKey()) * e.getValue();
			}
			if (!AiBag.roomForAll(me, job.tickets, "mercenary tickets"))
			{
				job.waitUntil = now + 600_000L; // Core 01.12c: no bag slots - the treasury pays when the tickets fit (10 min).
				return false;
			}
			if (AiClanCore.transferOut(clan, total) < total)
			{
				MERC_JOBS.remove(bot.getName().toLowerCase());
				return false;
			}
			for (Map.Entry<Integer, Integer> e : job.tickets.entrySet())
			{
				me.addItem(ItemProcessType.BUY, e.getKey(), e.getValue(), mgr, false);
			}
			job.bought = true;
			planSpots(c, job);
			if (s != null)
			{
				s.log("куплены билеты наёмников у " + mgr.getName() + " за " + AiClan.fmt(total) + " из казны");
			}
			bot.event("clan", "купил" + bot.getPersona().g("", "а") + " билеты наёмников замка " + c.getName() + " за " + AiClan.fmt(total));
			return true;
		}
		// Placing: each ticket on its spot (the core spawns the mercenary at the next siege).
		for (Map.Entry<Integer, Integer> e : new ArrayList<>(job.tickets.entrySet()))
		{
			if ((e.getValue() <= 0) || (me.getInventory().getInventoryItemCount(e.getKey(), -1) <= 0))
			{
				job.tickets.remove(e.getKey());
				continue;
			}
			if (job.spots.isEmpty() || MercTicketManager.getInstance().isAtCasleLimit(e.getKey()) || MercTicketManager.getInstance().isAtTypeLimit(e.getKey()))
			{
				job.tickets.remove(e.getKey());
				continue;
			}
			final boolean mobile = AiClanCore.itemName(e.getKey()).contains("Mobile");
			int[] spot = null;
			for (int[] sp : job.spots)
			{
				if ((sp[3] == (mobile ? 1 : 0)) || (spot == null))
				{
					spot = sp;
					if (sp[3] == (mobile ? 1 : 0))
					{
						break;
					}
				}
			}
			if (me.calculateDistance2D(new org.l2jmobius.gameserver.entity.Location(spot[0], spot[1], spot[2])) > 60)
			{
				if (AiSiegeWar.ownerWalk(bot, me, c, spot[0], spot[1], spot[2], "ставит наёмника"))
				{
					return true;
				}
				bot.go(spot[0], spot[1], spot[2], 40, "ставит наёмника замка " + c.getName());
				return true;
			}
			job.spots.remove(spot);
			if (!MercTicketManager.getInstance().isTooCloseToAnotherTicket(me.getX(), me.getY(), me.getZ()) && (MercTicketManager.getInstance().addTicket(e.getKey(), me) > 0))
			{
				me.destroyItemByItemId(ItemProcessType.NONE, e.getKey(), 1, null, false);
				job.tickets.put(e.getKey(), e.getValue() - 1);
			}
			return true;
		}
		MERC_JOBS.remove(bot.getName().toLowerCase());
		if (s != null)
		{
			s.log("наёмники расставлены в замке " + c.getName() + " - выйдут на осаду");
			final Clan cl = s.clan();
			if (cl != null)
			{
				AiClanTalk.event(s, cl, bot, "Ты расставил" + bot.getPersona().g("", "а") + " наёмников в замке " + c.getName() + " к следующей осаде. Скажи клану.", "Наёмники в замке " + c.getName() + " расставлены. Пусть приходят.");
			}
		}
		return false;
	}

	/** Spots for the tickets: around the artifact (standing) and inside each door on the way to it (moving). {x, y, z, mobile} */
	private static void planSpots(Castle c, MercJob job)
	{
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		if (art == null)
		{
			return;
		}
		for (int i = 0; i < 8; i++)
		{
			final double a = (Math.PI * 2 * i) / 8;
			job.spots.add(new int[]
			{
				art.getX() + (int) (Math.cos(a) * 350),
				art.getY() + (int) (Math.sin(a) * 350),
				art.getZ(),
				0
			});
		}
		for (Door d : c.getDoors())
		{
			final double a = Math.atan2(art.getY() - d.getY(), art.getX() - d.getX());
			job.spots.add(new int[]
			{
				d.getX() + (int) (Math.cos(a) * 300),
				d.getY() + (int) (Math.sin(a) * 300),
				d.getZ(),
				1
			});
		}
	}

	/**
	 * Core 26.11 (user quiz 26.11 #7, "mercenaries in the test"): the GM asks the lord bot to buy and place mercenaries now - as in the
	 * game but without the Seven Signs period; no money in the treasury - no mercenaries (they are welcome, not required).
	 * @return the answer for the page
	 */
	static String forceMercs(Castle c)
	{
		final Clan clan = AiClanCore.clan(c.getOwnerId());
		if (clan == null)
		{
			return "The guards hold " + c.getName() + " - no lord to buy mercenaries.";
		}
		final AiBot lord = AiClan.bot(AiClanCore.leaderName(clan));
		if (lord == null)
		{
			return "The lord of " + c.getName() + " is not a bot.";
		}
		if (MERC_JOBS.containsKey(lord.getName().toLowerCase()))
		{
			return lord.getName() + " is already on the mercenaries job.";
		}
		final long left = c.getSiege().getSiegeDate().getTimeInMillis() - System.currentTimeMillis();
		if (c.getSiege().isInProgress() || ((left > 0) && (left < DEF_PREP_MS)))
		{
			// Core 27.11 (user 27.11: "the defenders' leader ran about the town"): the mercenaries are placed before; the lord stays in.
			return "Too late: the siege of " + c.getName() + " is near - the lord stays in the castle. Mercenaries are placed before (Mercs earlier than 45 min).";
		}
		final long budget = Math.min(AiClanCore.treasury(clan) - 100_000, MERC_BUDGET * 2L);
		if (budget < 100_000)
		{
			AiSiegeDebug.log(c, "наёмники: в казне " + clan.getName() + " нет денег - без наёмников");
			return "No money in the treasury of " + clan.getName() + " (" + AiClan.fmt(AiClanCore.treasury(clan)) + ") - no mercenaries.";
		}
		final MercJob job = planMercs(c, clan, (int) budget);
		if (job == null)
		{
			return "No mercenary tickets for this budget.";
		}
		job.force = true;
		MERC_JOBS.put(lord.getName().toLowerCase(), job);
		AiSiegeDebug.log(c, "наёмники: лорд " + lord.getName() + " идёт за " + job.tickets.values().stream().mapToInt(Integer::intValue).sum() + " билетами (бюджет " + AiClan.fmt(budget) + ")");
		return lord.getName() + " goes to the Mercenary Manager: " + job.tickets.values().stream().mapToInt(Integer::intValue).sum() + " tickets. Placed tickets come out at the start.";
	}

	/** The lord's mercenary job for the debugger page: "bought, 5 to place", or "". */
	static String mercState(Castle c)
	{
		for (Map.Entry<String, MercJob> e : MERC_JOBS.entrySet())
		{
			if (e.getValue().castleId == c.getResidenceId())
			{
				final int left = e.getValue().tickets.values().stream().mapToInt(Integer::intValue).sum();
				return e.getKey() + ": " + (e.getValue().bought ? "placing, " + left + " left" : "to the manager, " + left + " tickets");
			}
		}
		return "";
	}

	/** Core 27.11e: Build Advanced Headquarters (a second flag skill, its own reuse of 60 min). */
	private static final int BUILD_ADV_HQ = 326;
	/** Core 27.11e: clan id -> the siege (its start) the flag tries below belong to. */
	private static final Map<Integer, Long> HQ_SIEGE = new ConcurrentHashMap<>();
	/** Core 27.11e: clans whose flag stood (a flag gone -> "the flag was taken down" once). */
	private static final Set<Integer> HQ_HAD = ConcurrentHashMap.newKeySet();

	/**
	 * Build Headquarters by the attacking leader in the HQ zone near the camp. Core 27.11e (the test of 27.11 11:38: no flag all the
	 * siege - a cast that did not start, the leader busy with a buff, locked the next try for 30 min; Wilix's skill was in reuse from the
	 * test before; user quiz 27.11 12:11: "they watch the flag and set a new one when it is taken down"): HQ_TRIED holds the time of the next
	 * try - 5 s after a cast that did not start, 15 s after one that did (the flag stands then), the end of the reuse when both flag skills
	 * (Build Headquarters 30 min, Build Advanced Headquarters 60 min) are in it; a flag taken down - the leader sets a new one, not while he
	 * reads the seal or the way to the artifact is open near him.
	 * @return busy with it (walking to the HQ zone, casting)
	 */
	private static boolean headquarters(AiBot bot, Player me, Castle c, Clan clan)
	{
		final long now = System.currentTimeMillis();
		final Siege siege = c.getSiege();
		final long siegeAt = siege.getSiegeDate().getTimeInMillis();
		if (!Long.valueOf(siegeAt).equals(HQ_SIEGE.put(clan.getId(), siegeAt)))
		{
			HQ_TRIED.remove(clan.getId());
			HQ_TRIED.remove(-clan.getId());
			HQ_HAD.remove(clan.getId());
		}
		final java.util.Set<Npc> flags = siege.getFlag(clan);
		if ((flags != null) && flags.stream().anyMatch(f -> !f.isDead()))
		{
			HQ_HAD.add(clan.getId());
			return false;
		}
		if (HQ_HAD.remove(clan.getId()))
		{
			AiSiegeDebug.log(c, "штаб: флаг " + clan.getName() + " снесли - " + me.getName() + " ставит новый");
			AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.CLAN, "Наш флаг снесли! Ставлю новый - прикройте.");
		}
		if (now < HQ_TRIED.getOrDefault(clan.getId(), 0L))
		{
			return false;
		}
		// Not while he reads the seal / the way to the artifact is open near him: the seal first.
		final AiSiegePlan.Plan plan = AiSiegePlan.of(c);
		if (isLeaderSealing(me) || ((plan != null) && plan.ready && (plan.art != null) && (plan.art.dist(me) < 3000) && plan.open()))
		{
			return false;
		}
		Skill hq = null;
		boolean known = false;
		for (int id : new int[]
		{
			BUILD_HQ,
			BUILD_ADV_HQ
		})
		{
			final Skill sk = me.getKnownSkill(id);
			known |= sk != null;
			if ((sk != null) && !me.isSkillDisabled(sk))
			{
				hq = sk;
				break;
			}
		}
		if (hq == null)
		{
			HQ_TRIED.put(clan.getId(), now + (known ? 60_000L : 1_800_000L));
			AiSiegeDebug.log(c, "штаб: у " + me.getName() + (known ? " флаг в откате - проверит через минуту" : " нет Build Headquarters (клан ниже 4 ур.?)") + " - пока без флага");
			return false;
		}
		final long gems = me.getInventory().getInventoryItemCount(AiBrain.GEMSTONE_C, -1);
		if ((gems < 300) && !AiBag.roomFor(me, AiBrain.GEMSTONE_C, (int) (300 - gems), 0, "Gemstone C for the headquarters"))
		{
			HQ_TRIED.put(clan.getId(), now + 60_000L); // Core 01.12c: no bag slot - the flag waits a minute.
			AiSiegeDebug.log(c, "штаб: у " + me.getName() + " сумка полна (" + AiBag.stacks(me) + "/" + me.getInventoryLimit() + ") - Gemstone C не взять, флаг через минуту");
			return false;
		}
		if (gems < 300)
		{
			// Core 27.11 (the test of 27.11: no leader had the 300 Gemstone C - no flag, the dead went to the town): the leader has them for the
			// flag - Core 05.12 (user quiz 05.12: "everything paid"): bought at the reference price, the clan's treasury pays what the bag does not.
			final int got = AiSiegeWar.buyForSiege(bot, me, AiBrain.GEMSTONE_C, (int) (300 - gems));
			AiSiegeDebug.log(c, "штаб: " + me.getName() + (got >= (300 - gems) ? " купил " + got + " Gemstone C для флага" : " не потянул Gemstone C для флага (" + got + " из " + (300 - gems) + ") - пока без флага"));
			if (got < (300 - gems))
			{
				HQ_TRIED.put(clan.getId(), now + 1_800_000L);
				return false;
			}
		}
		// Core 26.11: the core lets Build Headquarters only inside an HQ zone - the plan's HQ spot is the first such point before the front.
		final int[] p = (plan != null) && plan.ready && (plan.hq != null) ? new int[]
		{
			plan.hq.x(),
			plan.hq.y(),
			plan.hq.z()
		} : camp(c, c.getArtefacts().stream().findFirst().orElse(null));
		if ((p != null) && (!me.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.HQ) || (me.calculateDistance2D(new org.l2jmobius.gameserver.entity.Location(p[0], p[1], p[2])) > 600)))
		{
			final long walk = HQ_TRIED.computeIfAbsent(-clan.getId(), k -> now);
			if ((now - walk) > 180_000L)
			{
				HQ_TRIED.remove(-clan.getId());
				HQ_TRIED.put(clan.getId(), now + 120_000L); // Did not get there in 3 min: the squad's work for 2 min, then again.
				AiSiegeDebug.log(c, "штаб: " + me.getName() + " не дошёл до зоны HQ за 3 мин - попробует через 2 мин");
				return false;
			}
			if (walk == now)
			{
				AiSiegeDebug.log(c, "штаб: " + me.getName() + " идёт в зону HQ " + p[0] + "," + p[1]);
			}
			bot.go(p[0], p[1], p[2], 150, "ставит штаб осады у " + c.getName());
			return true;
		}
		HQ_TRIED.remove(-clan.getId());
		if (me.isCastingNow() || !bot.getCombat().castBuff(me, me, hq))
		{
			HQ_TRIED.put(clan.getId(), now + 5_000L); // Busy (a buff, a heal): a few seconds and again.
			return true;
		}
		HQ_TRIED.put(clan.getId(), now + 15_000L);
		AiSiegeDebug.log(c, "штаб: " + me.getName() + " ставит флаг (" + hq.getName() + ")");
		AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.CLAN, "Ставлю штаб! Кто падёт - встаёт у флага.");
		final AiClan.State s = AiClan.state(clan.getId());
		if (s != null)
		{
			s.log("поставили штаб на осаде " + c.getName());
		}
		return true;
	}

	/** Core 27.11e (the GM's test siege): the attacking leaders' flag skills out of their reuse (the test before left it running). */
	static int resetHqReuse(Castle c)
	{
		int n = 0;
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : c.getSiege().getAttackerClans())
		{
			final Clan clan = AiClanCore.clan(sc.getClanId());
			final Player leader = (clan == null) || (clan.getLeader() == null) ? null : clan.getLeader().getPlayer();
			if (leader == null)
			{
				continue;
			}
			HQ_TRIED.remove(clan.getId());
			HQ_TRIED.remove(-clan.getId());
			for (int id : new int[]
			{
				BUILD_HQ,
				BUILD_ADV_HQ
			})
			{
				final Skill sk = leader.getKnownSkill(id);
				if ((sk != null) && leader.isSkillDisabled(sk))
				{
					leader.removeTimeStamp(sk);
					leader.enableSkill(sk);
					n++;
				}
			}
		}
		return n;
	}

	/** "на осаду [замок]" of a live leader: his clan registers (attacker; defender if it is his ally's castle). */
	static void playerCall(AiClan.State s, Clan clan, Player caller, String castleName)
	{
		Castle target = null;
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			if (castleName.isEmpty() ? (c.getSiege() != null) && ((target == null) || (c.getSiege().getSiegeDate().getTimeInMillis() < target.getSiege().getSiegeDate().getTimeInMillis())) : c.getName().toLowerCase().startsWith(castleName.toLowerCase()))
			{
				target = c;
			}
		}
		if ((target == null) || (target.getSiege() == null))
		{
			AiClanCore.tell(caller, "Нет такого замка.");
			return;
		}
		if (clan.getLevel() < 4)
		{
			AiClanCore.tell(caller, "На осаду — с 4 уровня клана.");
			return;
		}
		if (!caller.isClanLeader())
		{
			AiClanCore.tell(caller, "Записать клан на осаду может только глава.");
			return;
		}
		target.getSiege().registerAttacker(caller, true);
		AiClanTalk.react(s, clan, caller, "осада " + target.getName(), b -> (b.getPersona().traits().bravery() * 0.6) + (b.getPersona().traits().aggression() * 0.3), "Глава записал клан на осаду замка " + target.getName() + " (" + AiLife.siegeHour() + ":00). Ответь по характеру.");
	}

	/** A castle by id for prompts and the board: "Гиран (лорд X из Y, осада 20:00 ...)". */
	static String castleText(Castle c)
	{
		final Clan owner = AiClanCore.clan(c.getOwnerId());
		final Siege siege = c.getSiege();
		return c.getName() + " — " + (owner == null ? "у стражи" : owner.getName()) + (siege == null ? "" : siege.isInProgress() ? ", ИДЁТ ОСАДА" : ", осада " + new java.text.SimpleDateFormat("dd.MM HH:mm").format(siege.getSiegeDate().getTime()));
	}

	static List<Castle> castles()
	{
		return CastleManager.getInstance().getCastles();
	}

	/** The nearest enemy creature (a door or a defender) is not needed by others - kept for AiCombat targets. */
	static boolean isSiegeTarget(Creature c)
	{
		return (c instanceof Door) || (c instanceof Artefact);
	}
}
