/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz: "the Festival of Darkness in this block - the bot parties gather themselves, their own level, the fee in
 * stones, a live player may be called"): in the competition week, before a festival of the cycle, bots of one side and one festival
 * level (31 / 42 / 53 / 64 / no limit) that have nothing better to do gather a team: each goes to a priest of its side (Giran when it is
 * not in a town with priests), the priest's own "Oracle" button takes it to the Oracle; there the leader (the bot with the most stones)
 * makes the party (a live player of the side waiting there is invited too), the members give him stones when the fee needs them, he
 * signs the party up at the Festival Guide of their level (the guide's own buttons: "festival 1", "festival 2 <stone>"). The festival
 * manager takes the party into the arena: the bots fight there (the autoplay picks up the Blood Offerings). Back in the Oracle the members
 * give the offerings to the leader, he hands them in ("festival 3"), the party breaks up, everyone leaves with a Scroll of Escape, else
 * /unstuck.
 * Body file (CLAUDE.md 2.3): core calls allowed - festival, party, NPC dialogs, inventory.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.FestivalGuide;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSignsFestival;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * The coordinator ({@link #coordinate}, every minute) forms the teams; every bot of a team is driven by {@link #tick} (AiGoals, before
 * the hunt) until its team is over. A team that misses its festival (a member lost, the signup closed, no fee) breaks up, the bots go on
 * with their life.
 */
final class AiFestival
{
	private static final Logger LOGGER = Logger.getLogger(AiFestival.class.getName());

	enum Stage
	{
		GATHER, // To a priest of the side, then the Oracle.
		ORACLE, // In the Oracle: the party, the stones, the signup.
		SIGNED, // Signed up: waiting for the start.
		ARENA, // The festival is on.
		SCORE, // Back in the Oracle: the offerings to the leader, the score.
		DONE
	}

	static final class Team
	{
		final int cabal;
		final int type;
		final String leader;
		final List<String> members; // The leader first.
		final long formed = System.currentTimeMillis();
		volatile Stage stage = Stage.GATHER;
		volatile boolean started;
		long scoreSince;
		final Map<String, AiErrand> roads = new ConcurrentHashMap<>();

		Team(int cabal, int type, String leader, List<String> members)
		{
			this.cabal = cabal;
			this.type = type;
			this.leader = leader;
			this.members = members;
		}

		String describe()
		{
			return (cabal == SevenSigns.CABAL_DAWN ? "Рассвет" : "Закат") + ", " + SevenSignsFestival.getFestivalName(type) + ", лидер " + leader + ", " + members.size() + " чел.";
		}
	}

	private static final Map<String, Team> TEAM_OF = new ConcurrentHashMap<>();
	private static final List<Team> TEAMS = new java.util.concurrent.CopyOnWriteArrayList<>();
	private static final int MAX_PARTY = 9;
	/** The teams are formed this many minutes before a festival at most / least (the walk, the Oracle, the signup). */
	private static final int FORM_MAX_MINS = 25;
	private static final int FORM_MIN_MINS = 7;
	/** ADR-0120 (run 25.12: 23 of ~24 teams "no guide of our level" - the guides stand 4 163-5 200 from where a team arrives): the whole hall. */
	static final int ORACLE_RANGE = AiClosedPlace.ORACLE_REACH;
	private static final int TALK_DISTANCE = 180;
	private static final String GIRAN_GK = "Clarissa";
	private static final long TEAM_MAX_MS = 75 * 60_000L;
	private static final long SCORE_MAX_MS = 6 * 60_000L;
	/** Owner 25.12: why a team breaks up when life.ini Festival becomes false (the bot's own words). */
	private static final String OFF = "походы на него выключены";
	private static int _lastCycle = -1;
	private static long _lastFormed;

	private AiFestival()
	{
	}

	/** AiBotManager.init: the coordinator, every minute. */
	static void init()
	{
		ThreadPool.scheduleAtFixedRate(AiFestival::coordinate, 120_000, 60_000);
	}

	/** The festival level of a level (the guide's type): 0 - up to 31, 1 - 42, 2 - 53, 3 - 64, 4 - no limit. */
	static int typeFor(int level)
	{
		for (int t = 0; t < 4; t++)
		{
			if (level <= SevenSignsFestival.getMaxLevelForFestival(t))
			{
				return t;
			}
		}
		return 4;
	}

	/** The fee of a festival level in stone points (the same for every colour: 900 blue = 540 green = 270 red for level 31). */
	static int feeValue(int type)
	{
		return switch (type)
		{
			case 0 -> 2700;
			case 1 -> 4500;
			case 2 -> 9000;
			case 3 -> 13500;
			default -> 18000;
		};
	}

	/** The stones a bot keeps for a festival (AiSignsTrade does not exchange them): half of the fee of its level, at most what it has. */
	static int stoneReserveValue(Player me)
	{
		return Math.min(AiSigns.stoneValue(me), feeValue(typeFor(me.getLevel())) / 2);
	}

	static boolean busy(AiBot bot)
	{
		final Team t = TEAM_OF.get(bot.getName().toLowerCase());
		return (t != null) && (t.stage != Stage.DONE);
	}

	/** Owner 25.12: life.ini Festival - false: no team is gathered, the ones on the way are let go ({@link #released}). */
	static boolean on()
	{
		return AiLife.festival();
	}

	/**
	 * Owner 25.12 (pure): the festival is switched off - is this team let go now? Not one that has played or plays (its score is handed in),
	 * not one signed up for a festival that has begun: the festival manager holds its members and brings them back itself.
	 */
	static boolean released(boolean on, boolean started, boolean signed, boolean initialized)
	{
		return !on && !started && !(signed && initialized);
	}

	// ---------------------------------------------------------------- the coordinator

	static void coordinate()
	{
		try
		{
			final SevenSigns ss = SevenSigns.getInstance();
			final SevenSignsFestival fest = SevenSignsFestival.getInstance();
			for (Team t : TEAMS)
			{
				if ((t.stage == Stage.DONE) || ((System.currentTimeMillis() - t.formed) > TEAM_MAX_MS))
				{
					dissolve(t, t.stage == Stage.DONE ? null : "слишком долго");
				}
				else if (released(on(), t.started, t.stage == Stage.SIGNED, fest.isFestivalInitialized()))
				{
					dissolve(t, OFF);
				}
			}
			if (!on() || !ss.isCompetitionPeriod() || fest.isFestivalInitialized())
			{
				return;
			}
			final int mins = fest.getMinsToNextFestival();
			if ((mins < FORM_MIN_MINS) || (mins > FORM_MAX_MINS) || ((fest.getCurrentFestivalCycle() == _lastCycle) && ((System.currentTimeMillis() - _lastFormed) < 30 * 60_000L)))
			{
				return;
			}
			_lastCycle = fest.getCurrentFestivalCycle();
			_lastFormed = System.currentTimeMillis();
			form(ss);
		}
		catch (Exception e)
		{
			LOGGER.warning("AiFestival: coordinator failed: " + e);
		}
	}

	/** Bots free for a festival, by side and festival level; a team of up to 9 of each group of enough (FeatureConfig min). */
	private static void form(SevenSigns ss)
	{
		final Map<Long, List<AiBot>> groups = new HashMap<>();
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((p == null) || !b.isSpawned() || p.isDead() || p.isInParty() || (p.getKarma() > 0) || (p.getLevel() < AiSigns.MIN_LEVEL) || p.isInOlympiadMode() || p.isOnEvent() || p.isInStoreMode() || busy(b) || AiRaid.busy(b) || AiSiege.busy(b) || AiClanDuty.busy(b) || AiSignsDungeon.busy(b) || b.getCombat().isFighting() || AiCompanion.serving(b))
			{
				continue; // Companion (09.12, owner quiz): on service she goes to no festival.
			}
			final int cabal = ss.getPlayerCabal(p.getObjectId());
			if (cabal == SevenSigns.CABAL_NULL)
			{
				continue;
			}
			final AiPersona.Traits t = b.getPersona().traits();
			if (Rnd.nextDouble() > (0.25 + (0.35 * t.bravery()) + (0.3 * t.sociability())))
			{
				continue; // Not this time (by character).
			}
			groups.computeIfAbsent(((long) cabal << 8) | typeFor(p.getLevel()), k -> new ArrayList<>()).add(b);
		}
		for (Map.Entry<Long, List<AiBot>> e : groups.entrySet())
		{
			final int cabal = (int) (e.getKey() >> 8);
			final int type = (int) (e.getKey() & 0xFF);
			final List<AiBot> pool = e.getValue();
			if (pool.size() < FeatureConfig.ALT_FESTIVAL_MIN_PLAYER)
			{
				continue;
			}
			pool.sort(Comparator.comparingInt((AiBot b) -> AiSigns.stoneValue(b.getPlayer())).reversed());
			final List<AiBot> team = new ArrayList<>(pool.subList(0, Math.min(MAX_PARTY, pool.size())));
			int stones = 0;
			for (AiBot b : team)
			{
				stones += AiSigns.stoneValue(b.getPlayer());
			}
			if (stones < feeValue(type))
			{
				continue; // The team cannot pay the fee.
			}
			final List<String> names = new ArrayList<>();
			for (AiBot b : team)
			{
				names.add(b.getName().toLowerCase());
			}
			final Team t = new Team(cabal, type, names.get(0), names);
			TEAMS.add(t);
			for (String n : names)
			{
				TEAM_OF.put(n, t);
			}
			LOGGER.info("AiFestival: team formed - " + t.describe() + ": " + String.join(", ", names) + ".");
			for (AiBot b : team)
			{
				b.event("festival", "иду на Фестиваль Тьмы (" + t.describe() + ")");
			}
		}
	}

	/** ADR-0120: the festival's own party ends with the team; a party of AiGroup (its contract) or of another leader is not touched. */
	static boolean breaksUp(String teamLeader, String partyLeader, boolean managed)
	{
		return !managed && teamLeader.equalsIgnoreCase(partyLeader);
	}

	private static void dissolve(Team t, String why)
	{
		TEAMS.remove(t);
		for (String n : t.members)
		{
			TEAM_OF.remove(n, t);
			final AiBot b = AiBotManager.getInstance().getBot(n);
			if ((b != null) && (why != null))
			{
				b.event("festival", "Фестиваль Тьмы не вышел: " + why);
			}
			final Player p = b == null ? null : b.getPlayer();
			if ((p != null) && p.isInParty() && (p.getParty().getLeader() != null) && breaksUp(t.leader, p.getParty().getLeader().getName(), b.getGroup().isManaged()))
			{
				b.leaveParty(); // ADR-0120: the party was made for the festival only - left whole it stood in the town for hours.
			}
		}
		if (why != null)
		{
			LOGGER.info("AiFestival: team of " + t.leader + " dissolved: " + why);
		}
	}

	// ---------------------------------------------------------------- the bot (AiGoals, before the hunt)

	/** @return {@code true} while the festival drives the bot */
	static boolean tick(AiBot bot, Player me)
	{
		final Team t = TEAM_OF.get(bot.getName().toLowerCase());
		if ((t == null) || (t.stage == Stage.DONE) || (me == null) || me.isDead() || me.isTeleporting() || bot.isEscaping())
		{
			return false;
		}
		final SevenSignsFestival fest = SevenSignsFestival.getInstance();
		final boolean leader = t.leader.equals(bot.getName().toLowerCase());
		if (fest.isFestivalInProgress() && me.isFestivalParticipant())
		{
			t.stage = Stage.ARENA;
			t.started = true;
			bot.setHunting(true); // The autoplay fights the waves and picks up the Blood Offerings.
			return true;
		}
		if (t.started)
		{
			if (t.stage == Stage.ARENA)
			{
				t.stage = Stage.SCORE;
				t.scoreSince = System.currentTimeMillis();
			}
			return scoreTick(bot, me, t, leader);
		}
		if (released(on(), t.started, t.stage == Stage.SIGNED, fest.isFestivalInitialized()))
		{
			dissolve(t, OFF); // In the Oracle's hall: AiClosedPlace.oracleTick leads out a bot that is no longer busy here.
			return false;
		}
		if (fest.isFestivalInitialized() && (t.stage != Stage.SIGNED))
		{
			dissolve(t, "не успели записаться до начала");
			return false;
		}
		switch (t.stage)
		{
			case GATHER:
				return gatherTick(bot, me, t);
			case ORACLE:
				return leader ? leaderTick(bot, me, t) : waitTick(bot, me, t);
			case SIGNED:
				return waitTick(bot, me, t);
			default:
				return false;
		}
	}

	private static FestivalGuide guide(Player me, Team t)
	{
		final Npc n = AiSocial.findNpc(me, ORACLE_RANGE, x -> (x instanceof FestivalGuide g) && (g.getFestivalType() == t.type) && (g.getFestivalOracle() == t.cabal));
		return n instanceof FestivalGuide g ? g : null;
	}

	private static boolean inOracle(Player me)
	{
		return AiSocial.findNpc(me, ORACLE_RANGE, x -> x instanceof FestivalGuide) != null;
	}

	/**
	 * To a priest of the side (Giran first when the town has none), the priest's "Oracle" button. Core 05.12 (user quiz 05.12, round 2:
	 * "before the festival it stocks up"): first the consumables below 75 % of their stock (AiRevive.prepSupplies - the GM shop / a merchant).
	 */
	private static boolean gatherTick(AiBot bot, Player me, Team t)
	{
		if (!inOracle(me) && AiRevive.prepSupplies(bot, me, "фестивалем"))
		{
			return true;
		}
		if (inOracle(me))
		{
			if (t.leader.equals(bot.getName().toLowerCase()))
			{
				t.stage = Stage.ORACLE;
			}
			return waitTick(bot, me, t);
		}
		final java.util.Set<Integer> priests = t.cabal == SevenSigns.CABAL_DAWN ? AiSigns.DAWN_PRIESTS : AiSigns.DUSK_PRIESTS;
		final Npc priest = AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> priests.contains(n.getId()));
		if (priest == null)
		{
			AiErrand road = t.roads.get(bot.getName());
			if (road == null)
			{
				road = new AiErrand(bot, AiErrand.Kind.GO_TO, 0, 0, GIRAN_GK);
				t.roads.put(bot.getName(), road);
			}
			if (road.tick() == AiErrand.Status.FAILED)
			{
				t.roads.remove(bot.getName());
				leave(bot, t, "не смог добраться до жреца: " + road.result());
			}
			return true;
		}
		t.roads.remove(bot.getName());
		if (me.calculateDistance3D(priest) > TALK_DISTANCE)
		{
			if (bot.getMove().goNpc(priest, TALK_DISTANCE - 60, "идёт к жрецу (Фестиваль Тьмы)") == AiMove.Result.BLOCKED)
			{
				leave(bot, t, "не смог подойти к жрецу");
			}
			return true;
		}
		me.stopMove(null);
		AiAct.click(bot, priest);
		final IBypassHandler h = BypassHandler.getInstance().getHandler("Script OracleTeleport");
		if (h != null)
		{
			h.onCommand("Script OracleTeleport", me, priest); // The priest's "I want to go to the Oracle" button.
		}
		AiAct.closeDialog(bot);
		bot.finishTeleportIfNeeded();
		if (!me.isTeleporting() && !inOracle(me))
		{
			leave(bot, t, "жрец не перенёс меня в Оракул");
		}
		return true;
	}

	/** The leader in the Oracle: the party, the stones, the signup at the guide of the team's level. */
	private static boolean leaderTick(AiBot bot, Player me, Team t)
	{
		final FestivalGuide g = guide(me, t);
		if (g == null)
		{
			dissolve(t, "в Оракуле нет гида фестиваля нашего уровня");
			return false;
		}
		// The party: the members already here (and a live player of the side waiting without a party).
		int here = 1;
		for (String n : t.members)
		{
			final AiBot b = AiBotManager.getInstance().getBot(n);
			final Player p = b == null ? null : b.getPlayer();
			if ((p == null) || (p == me) || !inOracle(p))
			{
				continue;
			}
			here++;
			if (!p.isInParty() || (p.getParty() != me.getParty()))
			{
				AiSocial.invite(me, p);
			}
		}
		final Party party = me.getParty();
		if ((party != null) && (party.getMemberCount() < MAX_PARTY))
		{
			for (Player h : World.getVisibleObjectsInRange(me, Player.class, 1500, x -> !AiBotManager.getInstance().isBot(x) && !x.isInParty() && !x.isDead() && (SevenSigns.getInstance().getPlayerCabal(x.getObjectId()) == t.cabal) && (typeFor(x.getLevel()) <= t.type)))
			{
				if (AiSocial.invite(me, h) == null)
				{
					AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.GENERAL, h.getName() + ", идём с нами на Фестиваль Тьмы - " + SevenSignsFestival.getFestivalName(t.type) + ". Зову в группу.");
				}
				break;
			}
		}
		if ((party == null) || (party.getMemberCount() < FeatureConfig.ALT_FESTIVAL_MIN_PLAYER))
		{
			return waitTick(bot, me, t); // Not all are here yet.
		}
		// The fee: one colour the leader has enough of; the members give theirs when he has not.
		int stone = payable(me, g);
		if (stone == 0)
		{
			for (Player m : party.getMembers())
			{
				if ((m == me) || !AiBotManager.getInstance().isBot(m))
				{
					continue;
				}
				for (int i = 2; i >= 0; i--)
				{
					final int need = g.getStoneCount(AiSigns.STONES[i]) - AiSigns.stones(me, i);
					final int has = AiSigns.stones(m, i);
					if ((need > 0) && (has > 0))
					{
						AiSocial.giveItem(m, me, AiSigns.STONES[i], Math.min(need, has));
					}
				}
			}
			stone = payable(me, g);
		}
		if (stone == 0)
		{
			dissolve(t, "не хватило печатных камней на взнос");
			return false;
		}
		if (me.calculateDistance3D(g) > TALK_DISTANCE)
		{
			bot.getMove().goNpc(g, TALK_DISTANCE - 60, "идёт к гиду Фестиваля Тьмы");
			return true;
		}
		me.stopMove(null);
		AiAct.click(bot, g);
		final IBypassHandler h = BypassHandler.getInstance().getHandler("festival");
		if (h != null)
		{
			h.onCommand("festival 1", me, g); // "Become a participant" - the guide's checks.
			h.onCommand("festival 2 " + stone, me, g); // The fee in stones.
		}
		AiAct.closeDialog(bot);
		if (me.isFestivalParticipant() || SevenSignsFestival.getInstance().isParticipant(me))
		{
			t.stage = Stage.SIGNED;
			LOGGER.info("AiFestival: " + t.describe() + " signed up (" + party.getMemberCount() + " in the party, fee in " + AiMultisell.name(stone) + ").");
			for (Player m : party.getMembers())
			{
				final AiBot b = AiBotManager.getInstance().getBot(m.getName());
				if (b != null)
				{
					b.event("festival", "записались на Фестиваль Тьмы: " + SevenSignsFestival.getFestivalName(t.type) + ", ждём начала");
				}
			}
		}
		else
		{
			dissolve(t, "гид не записал группу");
		}
		return true;
	}

	/** The stone id the leader can pay the guide's fee in (red first), 0 = none. */
	private static int payable(Player me, FestivalGuide g)
	{
		for (int i = 2; i >= 0; i--)
		{
			final int need = g.getStoneCount(AiSigns.STONES[i]);
			if ((need > 0) && (AiSigns.stones(me, i) >= need))
			{
				return AiSigns.STONES[i];
			}
		}
		return 0;
	}

	/** In the Oracle: stand by the guide, sit to rest. */
	private static boolean waitTick(AiBot bot, Player me, Team t)
	{
		if (!inOracle(me))
		{
			return gatherTick(bot, me, t);
		}
		bot.setHunting(false);
		if (!me.isSitting() && !me.isMoving() && (me.getCurrentHpPercent() < 99))
		{
			me.sitDown();
		}
		return true;
	}

	/** After the festival: the offerings to the leader, the score at the guide, the party broken up, out of the Oracle. */
	private static boolean scoreTick(AiBot bot, Player me, Team t, boolean leader)
	{
		final Player lead = AiBotManager.getInstance().getBot(t.leader) == null ? null : AiBotManager.getInstance().getBot(t.leader).getPlayer();
		final int offerings = me.getInventory().getInventoryItemCount(SevenSignsFestival.FESTIVAL_OFFERING_ID, -1);
		if (!leader)
		{
			if ((offerings > 0) && (lead != null) && (me.calculateDistance3D(lead) < 1500))
			{
				AiSocial.giveItem(me, lead, SevenSignsFestival.FESTIVAL_OFFERING_ID, offerings);
			}
			if ((offerings == 0) || ((System.currentTimeMillis() - t.scoreSince) > 120_000))
			{
				finish(bot, me, t, "Фестиваль Тьмы закончился - отдал" + bot.getPersona().g("", "а") + " кровавые подношения лидеру");
			}
			return true;
		}
		if ((System.currentTimeMillis() - t.scoreSince) < 40_000)
		{
			return waitTick(bot, me, t); // The members' offerings come first.
		}
		final FestivalGuide g = guide(me, t);
		if ((g != null) && (offerings > 0) && ((System.currentTimeMillis() - t.scoreSince) < SCORE_MAX_MS))
		{
			if (me.calculateDistance3D(g) > TALK_DISTANCE)
			{
				bot.getMove().goNpc(g, TALK_DISTANCE - 60, "несёт подношения гиду фестиваля");
				return true;
			}
			AiAct.click(bot, g);
			final IBypassHandler h = BypassHandler.getInstance().getHandler("festival");
			if (h != null)
			{
				h.onCommand("festival 3", me, g); // "Register the score".
			}
			AiAct.closeDialog(bot);
			LOGGER.info("AiFestival: " + t.describe() + " handed in " + offerings + " offering(s) (" + (offerings * SevenSignsFestival.FESTIVAL_OFFERING_VALUE) + " points).");
		}
		final Party party = me.getParty();
		if ((party != null) && party.isLeader(me))
		{
			party.disbandParty();
		}
		finish(bot, me, t, "Фестиваль Тьмы закончился: сдал" + bot.getPersona().g("", "а") + " " + offerings + " кровавых подношений (" + (offerings * SevenSignsFestival.FESTIVAL_OFFERING_VALUE) + " очков) за " + (t.cabal == SevenSigns.CABAL_DAWN ? "Рассвет" : "Закат"));
		t.stage = Stage.DONE;
		return true;
	}

	private static void finish(AiBot bot, Player me, Team t, String text)
	{
		TEAM_OF.remove(bot.getName().toLowerCase(), t);
		bot.event("festival", text);
		if (me.isInParty() && !me.getParty().isLeader(me))
		{
			bot.leaveParty();
		}
		// ADR-0091: from the Oracle's hall an escape lands in the same hall - AiSignsDungeon.oracleTick leads out through the Festival Guide.
		if (!me.isInsideZone(ZoneId.PEACE) && !inOracle(me))
		{
			if (!bot.useEscapeScroll("the Festival of Darkness is over"))
			{
				bot.teleportToTown("the Festival of Darkness is over - no Scroll of Escape, /unstuck");
			}
		}
	}

	private static void leave(AiBot bot, Team t, String why)
	{
		TEAM_OF.remove(bot.getName().toLowerCase(), t);
		bot.event("festival", "не попал" + bot.getPersona().g("", "а") + " на Фестиваль Тьмы: " + why);
		if (t.leader.equals(bot.getName().toLowerCase()))
		{
			dissolve(t, "лидер не дошёл (" + why + ")");
		}
	}

	/** For the GM page: the teams in a line. */
	static String describeTeams()
	{
		final List<String> out = new ArrayList<>();
		for (Team t : TEAMS)
		{
			out.add(t.describe() + " - " + t.stage);
		}
		return out.isEmpty() ? "no festival teams" : String.join("; ", out);
	}
}
