/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0101 (owner 23.12: "the bots of a fitting level gather a pack themselves - from 5, a healer and a tank for sure; everybody buffed
 * before the entrance; inside they pull 1-2 monsters and never walk into the crowd of a room; they leave together"; the word lifts the
 * ADR-0063 rule "the module makes no new party for a dungeon"): a crew for a Seven Signs dungeon.
 * A solo bot in a town with a guide signs up (AiSignsDungeon.pick: an open crew of this town takes it at once, without the roll; after the
 * roll a bot not ready to go alone - AiCoach.dungeonReady - opens one) and stands at the guide. The party is made by AiGroup only (its
 * board of "looking for group": AiGroup.crewTick joins the signed bots to the crew post, {@link #mayJoin} says who fits). The leader of the
 * crew party waits for {@value #MIN_CREW} with a healer and a tank ({@link #readiness}), then the buffs (the party's own support, the
 * missing ones bought - AiBuffs.shopForFight, {@link #buffStep}), then the old party order (AiSignsParty.order: the guide, the members
 * first, the leader last; the leader's end ends the outing of all). Inside, the bot that chooses takes what the textbook lets its group take (AiPull.crewCrowded
 * in AiHunt's target choice, AiSignsTactic.crowded). The Dimensional Rift stays closed; the bots of the labs never sign up.
 * Logic file (CLAUDE.md 2.3): no core calls - Player / Npc getters, the methods of AiSignsParty, AiSignsDungeon, AiGroup, AiBuffs, AiBot.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * One sign per bot (memory only): {@link #takes} / {@link #joins} (AiSignsDungeon.pick) place it, {@link #tick} (every brain tick,
 * AiSignsParty.tick while no order holds the bot) walks it to the guide and leads the crew, {@link #release} ends it before the order.
 */
final class AiSignsCrew
{
	private static final Logger LOGGER = Logger.getLogger(AiSignsCrew.class.getName());

	/** Owner 23.12: "from 5". */
	static final int MIN_CREW = 5;
	/** The reason of the crew post on AiGroup's board (AiGroup.crewTick answers only it, AiGroup.answer never). */
	static final String WHY = "собираю пачку в подземелье Семи Печатей";
	/** A crew not gathered within this long of the sign-up of its leader / its solo bot is over (ms). */
	static final long WAIT_MS = 12 * 60_000L;
	/** Owner quiz 28.12: a crew waits this long for the healer or the tank it lacks, then goes as it is - if its make-up may go ({@link #readiness}). */
	static final long ROLE_WAIT_MS = 3 * 60_000L;
	/** Owner 28.12: a remembered stack (AiCrewMemory: this make-up mostly lived) goes after this wait, with no healer or tank it never needed. */
	static final long STACK_WAIT_MS = 60_000L;
	/** Owner 28.12 ("by three, by two"): the smallest crew that goes as it is. */
	static final int SMALL_CREW = 2;
	/** Owner quiz 28.12: nobody buys a buff - the crew stands for the buffs no longer than this (a running deal plays out, up to BUFF_MS). */
	static final long BUFF_QUIET_MS = 90_000L;
	/** The buffs before the order: at most this long after the crew is complete (ms) - then it goes as it is. */
	static final long BUFF_MS = 5 * 60_000L;
	/** A buff deal running when {@link #BUFF_MS} is over plays out for at most this long more (ms). */
	static final long DEAL_GRACE_MS = 60_000L;
	/** A member short of buffs asks the sellers in town at most this often (ms; AiBuffs.shopForFight). */
	static final long SHOP_GAP_MS = 30_000L;
	/** Buffs of the bot's set (AiBuffs.wanted) that may still be missing at the entrance. */
	static final int BUFF_MISSING = 2;
	/** The signed bots stand within this of their guide (game units): the whole crew within AiSigns.TOWN_RANGE of its leader. */
	static final int GUIDE_NEAR = 300;
	/** Owner 28.12: the own places of the waiting members lie this far from the gathering point and farther (up to GUIDE_NEAR minus this). */
	static final int WAIT_SPOT_MIN = 60;
	/** Owner 28.12: a member within this of its own place stands on it (pushed farther - it walks back). */
	static final int WAIT_SPOT_NEAR = 90;
	/** Owner 23.12: "they pull 1-2" - the monster and at most this many minus one free aggressive neighbours. */
	static final int PULL_MAX = 2;
	/** The neighbours of a monster counted within this (game units; the same reach as AiHunt's "pull one" rule, PULL_ONE_RANGE). */
	static final int CROWD_RANGE = 600;
	private static final long LOG_GAP_MS = 60_000L;

	/** Where a sign is. */
	enum Phase
	{
		/** Waits at the guide for the crew (the crew post on the board). */
		GATHER,
		/** The crew is complete: the buffs before the order. */
		BUFF
	}

	/** The buffs before the order: wait, or the order now. */
	enum BuffStep
	{
		WAIT,
		GO
	}

	/** A sign: since when, the guide it stands at, its phase, the buffs' start, its own shop gate, its log gate. */
	static final class Sign
	{
		final long since;
		final int x;
		final int y;
		final int z;
		volatile Phase phase = Phase.GATHER;
		volatile long buffSince;
		long nextShop;
		long logged;
		/** Owner 28.12: the number of this member's own place around the gathering point (AiMove.ownSpot) - the signs take them in turn. */
		final int place = PLACES.getAndIncrement();

		Sign(long since, int x, int y, int z)
		{
			this.since = since;
			this.x = x;
			this.y = y;
			this.z = z;
		}
	}

	private static final Map<String, Sign> SIGNS = new ConcurrentHashMap<>();
	private static final java.util.concurrent.atomic.AtomicInteger PLACES = new java.util.concurrent.atomic.AtomicInteger();

	private AiSignsCrew()
	{
	}

	static String key(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	private static void dbg(String name, String message)
	{
		if (AiDebugLog.on(name))
		{
			AiDebugLog.log(name, "SIGNS", message);
		}
	}

	// ---------------------------------------------------------------- the rules (pure: the harness runs them on numbers)

	/** Why the crew does not go yet (English, the debug line), or {@code null}: {@value #MIN_CREW} at least, a healer, a tank, all at the guide. */
	static String readiness(int size, int healers, int tanks, int away)
	{
		return readiness(size, healers, tanks, away, 0, true, AiCrewMemory.Verdict.NEW, false);
	}

	/**
	 * Owner quiz 28.12 (the run of 28.12: one sign in nine is a healer or a tank - crews of 6-9 stood 12 minutes and parted; "wait three
	 * minutes and go as it is, but a make-up that lives - not two poor rogues; let them try, remember and sometimes go as a remembered
	 * stack"). The full crew ({@value #MIN_CREW}, a healer, a tank) goes at once. Else, of {@value #SMALL_CREW} and more: a remembered
	 * stack goes past {@value #STACK_WAIT_MS} ms; past {@value #ROLE_WAIT_MS} ms any make-up goes that has somebody but plain fighters
	 * ({@code mixed}) and is not remembered as bad - or is the one crew that tries a bad one again ({@code retry}).
	 * @param waited ms since the leader signed up
	 * @param memory what AiCrewMemory says of this make-up
	 * @return why not yet (English), or {@code null} - ready
	 */
	static String readiness(int size, int healers, int tanks, int away, long waited, boolean mixed, AiCrewMemory.Verdict memory, boolean retry)
	{
		final boolean full = (size >= MIN_CREW) && (healers > 0) && (tanks > 0);
		final boolean stack = (size >= SMALL_CREW) && (memory == AiCrewMemory.Verdict.STACK) && (waited > STACK_WAIT_MS);
		final boolean late = (size >= SMALL_CREW) && (waited > ROLE_WAIT_MS);
		if (!full && !stack)
		{
			if (!late)
			{
				return size < MIN_CREW ? size + " of " + MIN_CREW : healers == 0 ? "no healer" : "no tank";
			}
			if (!mixed)
			{
				return "fighters alone - waits for a tank, a healer or a mage";
			}
			if ((memory == AiCrewMemory.Verdict.BAD) && !retry)
			{
				return "this make-up died before - waits for one more";
			}
		}
		return away > 0 ? away + " not at the guide" : null;
	}

	/** A joiner keeps a seat for the healer and the tank the crew still lacks within {@code cap} (AiGroup.MAX_MEMBERS). */
	static boolean roomFor(int size, int healers, int tanks, boolean healer, boolean tank, int cap)
	{
		final int need = (((healers == 0) && !healer) ? 1 : 0) + (((tanks == 0) && !tank) ? 1 : 0);
		return (size + 1 + need) <= cap;
	}

	/** One dungeon fits every level and working level of the crew (the party rule of AiSignsParty.choose; the right to enter - at the order). */
	static boolean fitsLevels(List<AiSignsParty.Pick> cands, int[] levels, int[] works)
	{
		if ((levels.length == 0) || (levels.length != works.length))
		{
			return false;
		}
		int levelTop = 0;
		int workLow = Integer.MAX_VALUE;
		int workHigh = 0;
		for (int i = 0; i < levels.length; i++)
		{
			levelTop = Math.max(levelTop, levels[i]);
			workLow = Math.min(workLow, works[i]);
			workHigh = Math.max(workHigh, works[i]);
		}
		return AiSignsParty.choose(cands, levelTop, workLow, workHigh, d -> true, () -> 0) != null;
	}

	/** Why the bot does not sign up (English), or {@code null}: solo, no lab, no service, no karma, Lv 20+, a right to enter, a dungeon, a guide. */
	static String signRefusal(boolean party, boolean lab, boolean serving, int karma, int level, boolean mayEnter, boolean fits, boolean guide)
	{
		return party ? "in a party" : lab ? "a lab bot" : serving ? "serves a player" : karma != 0 ? "karma " + karma : level < AiSigns.MIN_LEVEL ? "below Lv " + AiSigns.MIN_LEVEL : !mayEnter ? "may enter no dungeon now" : !fits ? "no dungeon fits its working level" : !guide ? "no guide of its dungeon in this town" : null;
	}

	/** A sign's time is over (English), or {@code null}: the leader / a solo bot gathering longer than {@value #WAIT_MS}; anyone - the whole crew time. */
	static String expired(Phase phase, long since, boolean leads, long now)
	{
		if ((now - since) > (WAIT_MS + BUFF_MS + (2 * DEAL_GRACE_MS)))
		{
			return "the crew took too long";
		}
		if (leads && (phase == Phase.GATHER) && ((now - since) > WAIT_MS))
		{
			return "no crew of " + MIN_CREW + " with a healer and a tank in " + (WAIT_MS / 60_000) + " min";
		}
		return null;
	}

	/** The set of the bot is on it but for {@value #BUFF_MISSING} buffs at most. */
	static boolean buffed(int missing)
	{
		return missing <= BUFF_MISSING;
	}

	/**
	 * The buffs before the order: a deal runs - wait (up to {@value #DEAL_GRACE_MS} ms past the time); the time ({@value #BUFF_MS}) over - go
	 * as it is; every member {@link #buffed} - go; else wait.
	 */
	static BuffStep buffStep(int[] missing, boolean dealing, long elapsed)
	{
		if (dealing)
		{
			return elapsed > (BUFF_MS + DEAL_GRACE_MS) ? BuffStep.GO : BuffStep.WAIT;
		}
		if (elapsed > BUFF_QUIET_MS)
		{
			return BuffStep.GO; // Owner quiz 28.12 (the run of 28.12: crews stood all five minutes, 3-6 buffs short): nobody buys - go.
		}
		for (int m : missing)
		{
			if (!buffed(m))
			{
				return BuffStep.WAIT;
			}
		}
		return BuffStep.GO;
	}

	/** The careful pull applies: the bot leads a party's hunt and is inside a dungeon outing. */
	static boolean careful(boolean leadsParty, boolean inDungeon)
	{
		return leadsParty && inDungeon;
	}

	// ---------------------------------------------------------------- the registry (no core: the harness runs it on its own clock)

	static Sign sign(String name, int x, int y, int z, long now)
	{
		final Sign s = new Sign(now, x, y, z);
		SIGNS.put(key(name), s);
		return s;
	}

	static Sign signOf(String name)
	{
		return SIGNS.isEmpty() ? null : SIGNS.get(key(name));
	}

	static boolean signed(String name)
	{
		return signOf(name) != null;
	}

	/** The bot waits for its crew (AiGroup.wantMore keeps the crew post up meanwhile). */
	static boolean gathering(String name)
	{
		final Sign s = signOf(name);
		return (s != null) && (s.phase == Phase.GATHER);
	}

	static void release(Collection<String> names)
	{
		for (String n : names)
		{
			SIGNS.remove(key(n));
		}
	}

	/** Every sign of the names to {@code phase} (the buffs' start with it). */
	static void phase(Collection<String> names, Phase phase, long now)
	{
		for (String n : names)
		{
			final Sign s = signOf(n);
			if (s != null)
			{
				s.buffSince = now;
				s.phase = phase;
			}
		}
	}

	/** AiGroup.slowTick of a solo bot: the reason of its post while it waits for a crew, or {@code null}. */
	static String wish(AiBot bot, Player p)
	{
		return !p.isInParty() && gathering(bot.getName()) ? WHY : null;
	}

	// ---------------------------------------------------------------- the sign-up (AiSignsDungeon.pick, a solo bot)

	/**
	 * AiSignsDungeon.pick, a solo bot past its pause and the roll: does the crew take it? An open crew of this town - yes; ready to go alone
	 * (owner quiz 21.12: a weapon, shots, potions) - no, its solo outing; else it opens a crew. @return {@code true} - no solo outing now
	 */
	static boolean takes(AiBot bot, Player me, long now)
	{
		if (signed(bot.getName()) || joins(bot, me, now))
		{
			return true;
		}
		if (AiCoach.dungeonReady(bot, me))
		{
			return false;
		}
		// Owner 29.12 (archers and mages died alone inside): a bot not fit to go alone never goes alone - a refused sign-up
		// (the profession quest first, no guide in this town) used to fall through to its solo outing.
		signUp(bot, me, now, "opens a crew");
		return true;
	}

	/** The roll of AiSignsDungeon.pick failed: an open crew of this town still takes a solo bot (no roll to join company). */
	static boolean joins(AiBot bot, Player me, long now)
	{
		if (me.isInParty() || AiGroup.BOARD.isEmpty() || !openNear(me))
		{
			return false;
		}
		return signUp(bot, me, now, "joins an open crew");
	}

	/** A crew post on the board whose crew still gathers within AiSigns.TOWN_RANGE of the bot. */
	private static boolean openNear(Player me)
	{
		for (AiGroup.Post post : AiGroup.BOARD.values())
		{
			if (!WHY.equals(post.why()) || post.owner().equalsIgnoreCase(me.getName()))
			{
				continue;
			}
			final AiBot owner = AiBotManager.getInstance().getBot(post.owner());
			final Player op = owner == null ? null : owner.getPlayer();
			final Player lead = (op == null) || !op.isInParty() ? op : op.getParty().getLeader();
			if ((op != null) && (lead != null) && !op.isDead() && (me.calculateDistance3D(op) <= AiSigns.TOWN_RANGE) && gathering(lead.getName()))
			{
				return true;
			}
		}
		return false;
	}

	/** The sign itself: the dungeon of the bot's working level it may enter, the guide of its kind in this town - it stands there. */
	private static boolean signUp(AiBot bot, Player me, long now, String how)
	{
		if (bot.getQuest().professionFocus())
		{
			dbg(bot.getName(), "CREW no sign-up (" + how + "): the profession quest first"); // User 25.12: its party contract would end within a minute.
			return false;
		}
		if (AiFarmAsk.holdsOrder(bot.getName()) || AiFarm.holds(bot.getName(), now))
		{
			dbg(bot.getName(), "CREW no sign-up (" + how + "): the hunt for an item / another bot's request first"); // ADR-1006 (owner quiz 30.12).
			return false;
		}
		final int work = bot.getHunt().workLevel(me);
		final AiSignsParty.Pick pick = AiSignsParty.choose(AiSignsParty.candidates(), me.getLevel(), work, work, d -> AiSignsRules.canEnter(me, d.necro()), () -> 0);
		final int guideId = pick == null ? 0 : pick.dungeon().necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE;
		final Npc guide = pick == null ? null : AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> n.getId() == guideId);
		final boolean lab = AiCraftLab.isLab(bot.getName()) || AiQuestLab.is(bot.getName());
		final String why = signRefusal(me.isInParty(), lab, AiCompanion.serving(bot), me.getKarma(), me.getLevel(), AiSignsRules.canEnter(me, false) || AiSignsRules.canEnter(me, true), pick != null, guide != null);
		if (why != null)
		{
			dbg(bot.getName(), "CREW no sign-up (" + how + "): " + why);
			return false;
		}
		sign(bot.getName(), guide.getX(), guide.getY(), guide.getZ(), now);
		bot.setHunting(false);
		dbg(bot.getName(), "CREW SIGN-UP (" + how + ") for " + pick.dungeon().name() + ", Lv " + me.getLevel() + ", working " + work + (AiGroup.isHealer(me) ? ", healer" : AiGroup.isTank(me) ? ", tank" : "") + " - waits at the guide up to " + (WAIT_MS / 60_000) + " min");
		bot.event("signs", "собираю пачку в подземелье Семи Печатей - жду у гида, нужно " + MIN_CREW + " с лекарем и танком");
		return true;
	}

	/** AiGroup.crewTick: may the signed joiner take a seat in these members' crew (all signed, the leader still gathering, one dungeon fits, room for the roles). */
	static boolean mayJoin(Player joiner, List<Player> members)
	{
		if (members.isEmpty() || !gathering(joiner.getName()))
		{
			return false;
		}
		final Player first = members.get(0);
		final Player lead = first.isInParty() ? first.getParty().getLeader() : first;
		if ((lead == null) || !gathering(lead.getName()))
		{
			return false;
		}
		final int[] levels = new int[members.size() + 1];
		final int[] works = new int[members.size() + 1];
		int healers = 0;
		int tanks = 0;
		for (int i = 0; i < members.size(); i++)
		{
			final Player m = members.get(i);
			if (!signed(m.getName()))
			{
				return false; // A party not of the crew.
			}
			levels[i] = m.getLevel();
			works[i] = workOf(m);
			healers += AiGroup.isHealer(m) ? 1 : 0;
			tanks += AiGroup.isTank(m) ? 1 : 0;
		}
		levels[members.size()] = joiner.getLevel();
		works[members.size()] = workOf(joiner);
		return roomFor(members.size(), healers, tanks, AiGroup.isHealer(joiner), AiGroup.isTank(joiner), AiGroup.MAX_MEMBERS) && fitsLevels(AiSignsParty.candidates(), levels, works);
	}

	private static int workOf(Player m)
	{
		final AiBot b = AiBotManager.getInstance().getBot(m.getName());
		return b == null ? m.getLevel() : b.getHunt().workLevel(m);
	}

	// ---------------------------------------------------------------- every brain tick (AiSignsParty.tick, no order of the bot)

	/** @return {@code true} - the crew holds the bot this tick (it stands at the guide; nothing else) */
	static boolean tick(AiBot bot, Player me)
	{
		final Sign s = signOf(bot.getName());
		if (s == null)
		{
			return false;
		}
		if (!AiSignsDungeon.on())
		{
			drop(bot, me, AiSignsDungeon.OutingEnd.OFF.key); // Owner 25.12: life.ini SignsDungeons = false - no crew stands at the guide.
			return false;
		}
		final String name = bot.getName();
		if (me.isDead() || AiCompanion.serving(bot) || AiRaid.busy(bot) || AiSiege.busy(bot) || AiClanDuty.busy(bot))
		{
			drop(bot, me, "dead, on service or a clan duty");
			return false;
		}
		if (me.isTeleporting() || bot.isEscaping() || bot.getCombat().isFighting() || bot.getCombat().isFleeing() || bot.getHunt().isFleeing() || bot.getHunt().sweeping() || me.isInCombat() || bot.isUnderAttack() || bot.getBuffs().isDealing())
		{
			return false; // The fight, the flight, the sweep, a buff deal first (AiBot's tick goes on); the crew's clock runs on.
		}
		final Player leader = me.isInParty() ? me.getParty().getLeader() : null;
		final boolean leads = (leader == null) || (leader == me);
		final String gone;
		if (!me.isInsideZone(ZoneId.PEACE) || (Math.hypot(me.getX() - s.x, me.getY() - s.y) > AiSigns.TOWN_RANGE))
		{
			gone = "left the town";
		}
		else if (me.isInParty() && (!bot.getGroup().isManaged() || (AiGroup.humanIn(me.getParty()) != null)))
		{
			gone = "in a party not of the crew";
		}
		else if (!leads && ((leader == null) || !signed(leader.getName())))
		{
			gone = "the crew's leader is out of it";
		}
		else
		{
			gone = expired(s.phase, s.since, leads, System.currentTimeMillis());
		}
		if (gone != null)
		{
			drop(bot, me, gone);
			return false;
		}
		// Owner 28.12 (screenshot: the crews stand one in another at the guide): every member waits on its own place around the
		// gathering point (AiMove.ownSpot - the signs take the places in turn, nobody looks at the others); no free place - the point itself, as before.
		final int[] own = AiMove.ownSpot(s.x, s.y, s.z, s.place, WAIT_SPOT_MIN, GUIDE_NEAR - WAIT_SPOT_MIN, me.getInstanceId());
		if (own != null ? Math.hypot(me.getX() - own[0], me.getY() - own[1]) > WAIT_SPOT_NEAR : Math.hypot(me.getX() - s.x, me.getY() - s.y) > GUIDE_NEAR)
		{
			if (own != null)
			{
				bot.getMove().goAct(own[0], own[1], own[2], AiMove.OWN_ARRIVE, "идёт к гиду Семи Печатей - собирается пачка");
			}
			else
			{
				bot.getMove().goAct(s.x, s.y, s.z, GUIDE_NEAR - 100, "идёт к гиду Семи Печатей - собирается пачка");
			}
			return true;
		}
		bot.setHunting(false);
		final long now = System.currentTimeMillis();
		// Owner 28.12 ("let them do something while they wait - the buffs"): the buffs are bought while the crew still gathers too.
		if ((now >= s.nextShop) && !buffed(AiBuffs.wanted(me).size()))
		{
			s.nextShop = now + SHOP_GAP_MS;
			bot.getBuffs().shopForFight(me); // The party buffer first (AiBuffs.shop skips a party with one), else a seller in town.
		}
		if (leader == null)
		{
			if ((now - s.logged) > LOG_GAP_MS)
			{
				s.logged = now;
				dbg(name, "CREW waits at the guide for a crew (" + ((now - s.since) / 1000) + " s of " + (WAIT_MS / 1000) + ")");
			}
			return true;
		}
		return leads && me.isInParty() ? leadTick(bot, me, s, now) : true; // 01.01.2027 (java0.log: NPE in leadTick): the party may fall apart within the tick.
	}

	/** The crew's leader: complete - the buffs; buffed (or the time over) - the order of AiSignsParty. */
	private static boolean leadTick(AiBot bot, Player me, Sign s, long now)
	{
		final List<Player> party = new ArrayList<>(me.getParty().getMembers());
		final List<String> names = new ArrayList<>();
		int healers = 0;
		int tanks = 0;
		int away = 0;
		for (Player m : party)
		{
			if ((m != me) && !signed(m.getName()))
			{
				AiSocial.leaveParty(m); // Owner 28.12: out of the crew (its sign is gone) but still in the party - it held the crew as "not at the guide".
				return true;
			}
			names.add(m.getName());
			healers += AiGroup.isHealer(m) ? 1 : 0;
			tanks += AiGroup.isTank(m) ? 1 : 0;
			away += m.isInsideZone(ZoneId.PEACE) && (m.calculateDistance3D(me) <= AiSigns.TOWN_RANGE) ? 0 : 1;
		}
		final String mix = AiCrewMemory.key(AiPartyMix.units(party));
		final String notYet = readiness(party.size(), healers, tanks, away, now - s.since, AiCrewMemory.mixed(AiPartyMix.units(party)), AiCrewMemory.verdict(mix), AiCrewMemory.retries(bot.getName(), s.since));
		if (notYet != null)
		{
			if (s.phase == Phase.BUFF)
			{
				phase(names, Phase.GATHER, now); // A member left during the buffs: the crew post goes up again (AiGroup.wantMore).
			}
			if ((now - s.logged) > LOG_GAP_MS)
			{
				s.logged = now;
				dbg(bot.getName(), "CREW GATHER " + names + ": " + notYet + " (" + ((now - s.since) / 1000) + " s of " + (WAIT_MS / 1000) + "; " + mix + ", " + AiCrewMemory.told(mix) + ")");
			}
			return true;
		}
		if (s.phase == Phase.GATHER)
		{
			phase(names, Phase.BUFF, now);
			dbg(bot.getName(), "CREW READY " + names + " (" + healers + " healer(s), " + tanks + " tank(s); " + mix + ", " + AiCrewMemory.told(mix) + ") - the buffs, up to " + (BUFF_MS / 1000) + " s");
			bot.event("signs", "пачка собрана (" + party.size() + ") - бафаемся и идём в подземелье");
			return true;
		}
		final int[] missing = new int[party.size()];
		boolean dealing = false;
		for (int i = 0; i < party.size(); i++)
		{
			missing[i] = AiBuffs.wanted(party.get(i)).size();
			final AiBot b = AiBotManager.getInstance().getBot(party.get(i).getName());
			dealing |= (b != null) && b.getBuffs().isDealing();
		}
		if (buffStep(missing, dealing, now - s.buffSince) == BuffStep.WAIT)
		{
			return true;
		}
		release(names); // Before the order: its facts take a signed bot for a free one (AiSignsDungeon.busy knows nothing of the crew).
		if (!AiSignsParty.mayLead(bot, me))
		{
			dbg(bot.getName(), "CREW over: may not lead the party into a dungeon");
			return false;
		}
		final boolean placed = AiSignsParty.order(bot, me);
		if (placed)
		{
			AiCrewMemory.started(names, mix, now); // ADR-1003: every member's end of this outing is a sample of the make-up.
		}
		LOGGER.info("AiSigns: " + bot.getName() + "'s crew of " + names.size() + (placed ? " goes into a Seven Signs dungeon." : " was refused at the order."));
		dbg(bot.getName(), "CREW " + (placed ? "GO" : "order refused (OUTING PARTY refused above)") + ": " + names + ", buffs missing " + Arrays.toString(missing) + " after " + ((now - s.buffSince) / 1000) + " s");
		return placed;
	}

	/** The bot is out of its crew; a leader takes the whole crew with it (the party stays - a hunting party now). */
	private static void drop(AiBot bot, Player me, String why)
	{
		final boolean leads = me.isInParty() && me.getParty().isLeader(me);
		final List<String> names = new ArrayList<>();
		if (leads)
		{
			for (Player m : me.getParty().getMembers())
			{
				names.add(m.getName());
			}
		}
		else
		{
			names.add(bot.getName());
			// Owner 28.12 (the run of 28.12: "1 not at the guide" held crews of nine for ten minutes): a member out of a crew that still
			// gathers leaves its party too - it stood in it as "not at the guide" and the crew never went.
			final Player lead = me.isInParty() ? me.getParty().getLeader() : null;
			if ((lead != null) && (lead != me) && signed(lead.getName()) && bot.getGroup().isManaged() && (AiGroup.humanIn(me.getParty()) == null))
			{
				AiSocial.leaveParty(me);
			}
		}
		release(names);
		dbg(bot.getName(), "CREW END " + names + ": " + why);
		bot.event("signs", "пачка в подземелье Семи Печатей не собралась - в другой раз");
	}
}
