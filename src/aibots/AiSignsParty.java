/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * 14.12 (owner: "open the catacombs and necropolises to them, and let them go there to farm in groups too"; the architect's note E, the
 * minimal variant): a party of bots that came to a town together goes into a Seven Signs dungeon together. The leader of the managed party
 * (AiGroup.leadsHunt) decides at the guide: every member may enter the kind, nobody is red, the dungeon fits its youngest and its oldest
 * member (one rule with the solo outing - choose / dungeonFit). The leader puts an order in memory; every member walks to the guide on its
 * own tick and presses the same button (AiSignsDungeon.guideJob - the guide's window and AiSignsDungeon.enter); the leader enters last.
 * The leader's end (time, empty, outgrown, closed) ends the outing of every member; a member's own end (panic, death, a trip) only its own.
 * ADR-0101 (owner 23.12): the bots also gather such a party themselves - AiSignsCrew (the party by AiGroup, then {@link #order} here).
 * Logic file (CLAUDE.md 2.3): no core calls - Player / Party getters, the methods of AiSignsDungeon, AiSigns, AiBot, AiGroup.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * One order per party leader (memory only): {@link #order} (the leader's AiSignsDungeon.pick) places it, {@link #tick} (every brain tick,
 * AiSignsDungeon.riftTick) leads each seat to the guide, {@link #ended} (AiSignsDungeon.endOuting) ends it for all or for one.
 */
final class AiSignsParty
{
	private static final Logger LOGGER = Logger.getLogger(AiSignsParty.class.getName());

	/** The members press the guide's button within this long of the order (ms) - then the leader goes (AiGroup waits 5 min for him). */
	static final long MEMBERS_MS = AiGroup.WAIT_LEADER_MS / 2;
	/** The whole order (the leader inside too) within this long (ms): the members inside wait less than AiGroup.WAIT_LEADER_MS for him. */
	static final long ORDER_MS = (AiGroup.WAIT_LEADER_MS * 4) / 5;
	/** A seat in GO this long after {@link #MEMBERS_MS} (ms) is dropped by the leader (the member's own tick did not come - logged out). */
	static final long STALE_SEAT_MS = 30_000L;

	/** Where a seat of the order is. */
	enum Phase
	{
		/** The leader: waits in town until every member is inside or dropped. */
		WAIT,
		/** Walks to the guide and presses the dungeon's button (its own guide job). */
		GO,
		/** Inside the dungeon. */
		INSIDE,
		/** The leader's end ended its outing: out by a Scroll of Escape, else /unstuck, in a quiet moment. */
		LEAVE
	}

	/** A seat of an order: its phase; the guide job given on its own tick. */
	static final class Seat
	{
		volatile Phase phase;
		volatile AiSigns.Job job;

		Seat(Phase phase)
		{
			this.phase = phase;
		}
	}

	/** The order of a party leader: the dungeon and its zone, when, the seats by the lower-case name (the leader's too). */
	static final class Order
	{
		final String leader;
		final AiSignsRules.Dungeon dungeon;
		final AiData.Zone zone;
		final long since;
		final Map<String, Seat> seats = new ConcurrentHashMap<>();

		Order(String leader, AiSignsRules.Dungeon dungeon, AiData.Zone zone, long since)
		{
			this.leader = key(leader);
			this.dungeon = dungeon;
			this.zone = zone;
			this.since = since;
		}
	}

	/** A dungeon zone the bots hunt: the dungeon of the guide's list and the KB zone of its monsters. */
	record Pick(AiSignsRules.Dungeon dungeon, AiData.Zone zone)
	{
	}

	/**
	 * The facts of one member for the order: a live player, a lab bot, a companion on service, its karma, in town with the leader (a peace
	 * zone, within AiSigns.TOWN_RANGE), free (alive, Lv 20+, no other business), rested (its own pause after the last outing is over),
	 * its level and working level, may it enter the catacombs / the necropolises now.
	 */
	record Member(String name, boolean human, boolean lab, boolean serving, int karma, boolean near, boolean free, boolean rested, int level, int work, boolean cata, boolean necro)
	{
	}

	/** Every seat by the lower-case name of its bot. */
	private static final Map<String, Order> SEATS = new ConcurrentHashMap<>();

	private AiSignsParty()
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

	// ---------------------------------------------------------------- the choice (pure; the solo outing uses it too)

	/**
	 * The fit of a dungeon zone, pure (Core 01.12b rule, by the working level): {@code -1} if not at all - its monsters start above the
	 * youngest working level + 3, or the oldest member outgrows it at once ({@code levelTop} above {@code maxLevel} + 3); else the distance
	 * of its median from the middle working level + 1 (smaller - better). Solo: {@code workLow == workHigh}, {@code levelTop} - its level.
	 */
	static int dungeonFit(int levelTop, int workLow, int workHigh, int lvlMin, int maxLevel, int median)
	{
		if ((lvlMin > (workLow + 3)) || (levelTop > (maxLevel + 3)))
		{
			return -1;
		}
		return Math.abs(median - (((workLow + workHigh) / 2) + 1));
	}

	/** The dungeon zones of the KB with their dungeon of the guide's list (the Dimensional Rift is not one of them). */
	static List<Pick> candidates()
	{
		final List<Pick> list = new ArrayList<>();
		for (int zid : AiData.dungeonZones())
		{
			final AiData.Zone z = AiData.getZone(zid);
			final AiSignsRules.Dungeon d = AiSignsRules.bySpawnFile(AiData.dungeonOf(zid));
			if ((z != null) && (d != null) && AiSignsRules.hasSeat(d)) // ADR-1001: a full dungeon is not offered - the bot hunts above.
			{
				list.add(new Pick(d, z));
			}
		}
		return list;
	}

	/**
	 * The best zone of {@code cands} (pure but for {@code jitter} - 0-2 a zone): fits ({@link #dungeonFit}, the top of the zone and of its
	 * dungeon), may be entered ({@code mayEnter}), the smallest fit + jitter; {@code null} if none.
	 */
	static Pick choose(List<Pick> cands, int levelTop, int workLow, int workHigh, Predicate<AiSignsRules.Dungeon> mayEnter, IntSupplier jitter)
	{
		Pick best = null;
		int bestDiff = Integer.MAX_VALUE;
		for (Pick c : cands)
		{
			final AiData.Zone z = c.zone();
			final int fit = dungeonFit(levelTop, workLow, workHigh, z.lvlMin(), Math.min(z.lvlMax(), c.dungeon().maxLevel()), z.lvlMedian());
			if ((fit < 0) || !mayEnter.test(c.dungeon()))
			{
				continue;
			}
			final int diff = fit + jitter.getAsInt();
			if (diff < bestDiff)
			{
				bestDiff = diff;
				best = c;
			}
		}
		return best;
	}

	/** The party's zone: by its youngest and oldest member (levels and working levels), a kind every member may enter. */
	static Pick partyPick(List<Pick> cands, List<Member> members, IntSupplier jitter)
	{
		int levelTop = 0;
		int workLow = Integer.MAX_VALUE;
		int workHigh = 0;
		for (Member m : members)
		{
			levelTop = Math.max(levelTop, m.level());
			workLow = Math.min(workLow, m.work());
			workHigh = Math.max(workHigh, m.work());
		}
		return members.isEmpty() ? null : choose(cands, levelTop, workLow, workHigh, d -> mayEnter(members, d.necro()), jitter);
	}

	/** Every member may enter a dungeon of this kind now. */
	static boolean mayEnter(List<Member> members, boolean necro)
	{
		for (Member m : members)
		{
			if (necro ? !m.necro() : !m.cata())
			{
				return false;
			}
		}
		return true;
	}

	/** Why the party does not go (pure, English for the debug line), or {@code null}. */
	static String refusal(List<Member> members)
	{
		if (members.size() < 2)
		{
			return "no party";
		}
		for (Member m : members)
		{
			final String why = m.human() ? "is a live player" : m.lab() ? "is a lab bot" : m.serving() ? "serves a player" : m.karma() != 0 ? "has karma " + m.karma() : !m.near() ? "is not in town with the leader" : !m.free() ? "is busy" : !m.rested() ? "was in a dungeon not long ago or has none of its day's minutes left" : !m.cata() && !m.necro() ? "may enter no dungeon now" : null;
			if (why != null)
			{
				return m.name() + " " + why;
			}
		}
		return null;
	}

	/** The leader's end - it ends the outing of every member; any other end is the bot's own. */
	static boolean endsAll(AiSignsDungeon.OutingEnd end)
	{
		return (end == AiSignsDungeon.OutingEnd.TIME) || (end == AiSignsDungeon.OutingEnd.EMPTY) || (end == AiSignsDungeon.OutingEnd.OUTGREW) || (end == AiSignsDungeon.OutingEnd.CLOSED) || (end == AiSignsDungeon.OutingEnd.OFF);
	}

	/** The guide of the dungeon's kind is near the player (AiSigns' town range): a guide job from there finds it. */
	static boolean guideNear(Player player, AiSignsRules.Dungeon d)
	{
		final int guide = d.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE;
		return AiSocial.findNpc(player, AiSigns.TOWN_RANGE, n -> n.getId() == guide) != null;
	}

	// ---------------------------------------------------------------- the registry (no core: the harness runs it on its own clock)

	/** Places an order: the members GO at once, the leader WAITs; a bot with a seat is never placed again ({@link #engaged} keeps it busy). */
	static Order place(String leader, List<String> members, AiSignsRules.Dungeon dungeon, AiData.Zone zone, long now)
	{
		final Order o = new Order(leader, dungeon, zone, now);
		o.seats.put(o.leader, new Seat(Phase.WAIT));
		for (String m : members)
		{
			if (!key(m).equals(o.leader))
			{
				o.seats.put(key(m), new Seat(Phase.GO));
			}
		}
		for (String name : o.seats.keySet())
		{
			SEATS.put(name, o);
		}
		return o;
	}

	static Order orderOf(String name)
	{
		return SEATS.isEmpty() ? null : SEATS.get(key(name));
	}

	/** Has a seat of an order (AiSignsDungeon.busy: held for the dungeon, no other town job). */
	static boolean engaged(String name)
	{
		return !SEATS.isEmpty() && SEATS.containsKey(key(name));
	}

	/** The seat is out of its order. */
	static void unseat(Order o, String name)
	{
		o.seats.remove(key(name));
		SEATS.remove(key(name), o);
	}

	/** Why the seat's time is over (pure on {@code now}), or {@code null}: a member not in by {@link #MEMBERS_MS}, the leader by {@link #ORDER_MS}. */
	static String overdue(Order o, String name, long now)
	{
		final Seat s = o.seats.get(key(name));
		if (s == null)
		{
			return null;
		}
		final boolean leader = key(name).equals(o.leader);
		if (leader && ((s.phase == Phase.WAIT) || (s.phase == Phase.GO)) && ((now - o.since) > ORDER_MS))
		{
			return "the order is " + (ORDER_MS / 1000) + " s old";
		}
		if (!leader && (s.phase == Phase.GO) && ((now - o.since) > MEMBERS_MS))
		{
			return "not in by " + (MEMBERS_MS / 1000) + " s";
		}
		return null;
	}

	/** The leader's turn: no member walks to the guide any more. */
	static boolean leaderMayGo(Order o)
	{
		for (Map.Entry<String, Seat> e : o.seats.entrySet())
		{
			if (!e.getKey().equals(o.leader) && (e.getValue().phase == Phase.GO))
			{
				return false;
			}
		}
		return true;
	}

	/** Members inside (not the leader). */
	static List<String> inside(Order o)
	{
		final List<String> names = new ArrayList<>();
		for (Map.Entry<String, Seat> e : o.seats.entrySet())
		{
			if (!e.getKey().equals(o.leader) && (e.getValue().phase == Phase.INSIDE))
			{
				names.add(e.getKey());
			}
		}
		return names;
	}

	/**
	 * The outing of {@code who} ended with {@code end}: the order's leader with a leader's end ({@link #endsAll}) - every member inside goes
	 * LEAVE and is returned (its outing ends too); the leader's own end - the members stay inside on their own outings, out of the order;
	 * a member - only its seat goes (a LEAVE seat stays: it still has to walk out).
	 */
	static List<String> endsOf(String who, AiSignsDungeon.OutingEnd end)
	{
		final List<String> ends = new ArrayList<>();
		final Order o = orderOf(who);
		if (o == null)
		{
			return ends;
		}
		final String k = key(who);
		if (!k.equals(o.leader))
		{
			final Seat s = o.seats.get(k);
			if ((s == null) || (s.phase != Phase.LEAVE))
			{
				unseat(o, k);
			}
			return ends;
		}
		for (Map.Entry<String, Seat> e : new ArrayList<>(o.seats.entrySet()))
		{
			final String name = e.getKey();
			if (!name.equals(o.leader) && (e.getValue().phase == Phase.INSIDE) && endsAll(end))
			{
				e.getValue().phase = Phase.LEAVE;
				ends.add(name);
			}
			else if (e.getValue().phase != Phase.LEAVE)
			{
				unseat(o, name);
			}
		}
		return ends;
	}

	// ---------------------------------------------------------------- the leader's decision

	/** The leader may lead its party into a dungeon: it leads the managed party, no live player in it, not a lab bot, not on service. */
	static boolean mayLead(AiBot bot, Player me)
	{
		return me.isInParty() && bot.getGroup().leadsHunt() && (AiGroup.humanIn(me.getParty()) == null) && !AiCraftLab.isLab(bot.getName()) && !AiQuestLab.is(bot.getName()) && !AiCompanion.serving(bot) && !engaged(bot.getName());
	}

	/** The facts of one member (the leader's view at the guide). */
	private static Member facts(Player m, Player leader, long now)
	{
		final AiBot b = AiBotManager.getInstance().getBot(m.getName());
		final boolean near = m.isInsideZone(ZoneId.PEACE) && (m.calculateDistance3D(leader) <= AiSigns.TOWN_RANGE);
		final boolean free = (b != null) && !m.isDead() && (m.getLevel() >= AiSigns.MIN_LEVEL) && !m.isInOlympiadMode() && !m.isOnEvent() && !m.isInCombat() && !AiSignsDungeon.busy(b) && !AiRaid.busy(b) && !AiSiege.busy(b) && !AiClanDuty.busy(b) && !b.getCombat().isFighting();
		final boolean lab = AiCraftLab.isLab(m.getName()) || AiQuestLab.is(m.getName());
		return new Member(m.getName(), b == null, lab, (b != null) && AiCompanion.serving(b), m.getKarma(), near, free, (b != null) && AiSignsDungeon.rested(b, now) && AiSignsTactic.goes(m.getName(), now), m.getLevel(), b == null ? m.getLevel() : b.getHunt().workLevel(m), AiSignsRules.canEnter(m, false), AiSignsRules.canEnter(m, true));
	}

	/**
	 * The leader's AiSignsDungeon.pick (its pause and roll passed): the facts of every member, the zone by the youngest and the oldest, the
	 * guide seen by everyone - the order placed. @return {@code true} if placed
	 */
	static boolean order(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		final List<Player> party = new ArrayList<>(me.getParty().getMembers());
		final List<Member> members = new ArrayList<>();
		for (Player m : party)
		{
			members.add(facts(m, me, now));
		}
		String why = refusal(members);
		final Pick pick = why != null ? null : partyPick(candidates(), members, () -> ThreadLocalRandom.current().nextInt(3));
		if ((why == null) && (pick == null))
		{
			why = "no dungeon fits Lv " + members.stream().mapToInt(Member::level).min().orElse(0) + "-" + members.stream().mapToInt(Member::level).max().orElse(0) + " that all may enter";
		}
		for (int i = 0; (why == null) && (i < party.size()); i++)
		{
			if (!guideNear(party.get(i), pick.dungeon()))
			{
				why = party.get(i).getName() + " does not see the " + (pick.dungeon().necro() ? "Necropolis" : "Catacomb") + " Guide";
			}
		}
		if (why != null)
		{
			dbg(bot.getName(), "OUTING PARTY refused: " + why);
			return false;
		}
		final List<String> names = new ArrayList<>();
		for (Player m : party)
		{
			names.add(m.getName());
		}
		place(bot.getName(), names, pick.dungeon(), pick.zone(), now);
		final AiData.Zone z = pick.zone();
		LOGGER.info("AiSigns: " + bot.getName() + " leads a party of " + names.size() + " into " + pick.dungeon().name() + ".");
		dbg(bot.getName(), "OUTING PARTY ORDER " + pick.dungeon().name() + " zone #" + z.id() + " lvl " + z.lvlMin() + "-" + z.lvlMax() + " (median " + z.lvlMedian() + ") for " + names + ", Lv " + members.stream().mapToInt(Member::level).min().orElse(0) + "-" + members.stream().mapToInt(Member::level).max().orElse(0) + ", working " + members.stream().mapToInt(Member::work).min().orElse(0) + "-" + members.stream().mapToInt(Member::work).max().orElse(0) + " - members in by " + (MEMBERS_MS / 1000) + " s, the leader last");
		bot.event("signs", "веду группу в " + pick.dungeon().name() + " - заходим через гида по одному, я последним");
		return true;
	}

	// ---------------------------------------------------------------- every brain tick (AiSignsDungeon.riftTick, out of the rift)

	/** @return {@code true} - the order drives the bot this tick (nothing else) */
	static boolean tick(AiBot bot, Player me)
	{
		final Order o = orderOf(bot.getName());
		if (o == null)
		{
			return AiSignsCrew.tick(bot, me); // ADR-0101: a crew gathering at the guide (its leader places this order when it is complete and buffed).
		}
		final String k = key(bot.getName());
		final Seat s = o.seats.get(k);
		if (s == null)
		{
			SEATS.remove(k, o);
			return false;
		}
		final boolean leader = k.equals(o.leader);
		if (s.phase == Phase.LEAVE)
		{
			return leaveTick(bot, me, o);
		}
		if (s.phase == Phase.INSIDE)
		{
			if (s.job != null)
			{
				AiSigns.runJob(bot, me); // The guide job closes on its next step (its event line), whatever the mode.
				s.job = AiSigns.state(bot).job == s.job ? s.job : null;
			}
			if (bot.getHunt().dungeonUntil() == 0)
			{
				unseat(o, k); // Its outing is over (AiSignsDungeon.endOuting has told the order) - no seat left behind to hold it (busy).
				return false;
			}
			if (!leader && (Math.hypot(me.getX() - o.dungeon.x(), me.getY() - o.dungeon.y()) > AiSignsDungeon.OUT_OF_DUNGEON))
			{
				AiSignsDungeon.endOuting(bot, me, AiSignsDungeon.OutingEnd.OTHER, "found outside at " + AiBot.pos(me) + " (a party outing)");
			}
			return false;
		}
		if (bot.getHunt().dungeonUntil() > 0)
		{
			s.phase = Phase.INSIDE; // AiSignsDungeon.enter: the guide moved it in (before the clock - monsters may be on it at once).
			dbg(bot.getName(), "OUTING PARTY ENTER " + o.dungeon.name() + " at " + AiBot.pos(me) + (leader ? " - the leader, last of " + o.seats.size() : " - a member of " + o.leader + "'s party"));
			return false;
		}
		final long now = System.currentTimeMillis();
		final boolean partyLeft = !me.isInParty() || (me.getParty().getLeader() == null) || !key(me.getParty().getLeader().getName()).equals(o.leader);
		final boolean off = !AiSignsDungeon.on(); // Owner 25.12: switched off on the way to the guide - the party stays together, no order.
		final String late = off ? null : overdue(o, k, now);
		if (off || me.isDead() || partyLeft || (late != null) || AiCompanion.serving(bot))
		{
			final String why = off ? AiSignsDungeon.OutingEnd.OFF.key : me.isDead() ? "dead" : partyLeft ? "not in the party any more" : late != null ? late : "serves a player";
			if (leader)
			{
				cancel(o, why);
			}
			else
			{
				drop(bot, o, why, !me.isDead() && !partyLeft && (late != null) && !AiCompanion.serving(bot)); // Late: it leaves the party.
			}
			return false;
		}
		if (me.isTeleporting() || bot.isEscaping() || bot.getCombat().isFighting() || bot.getCombat().isFleeing() || bot.getHunt().isFleeing() || bot.getHunt().sweeping() || me.isInCombat() || bot.isUnderAttack())
		{
			return false; // The fight, the flight, the sweep first (AiBot's tick goes on); the order's clock runs on.
		}
		if (s.phase == Phase.WAIT)
		{
			return waitTick(bot, o, s, now);
		}
		final AiSigns.State st = AiSigns.state(bot);
		if (s.job == null)
		{
			s.job = AiSignsDungeon.guideJob(bot, o.dungeon, o.zone);
			st.job = s.job; // Its own guide job: the guide's window as every guide stop (AiSigns.windowStep), then the dungeon's button.
			bot.setHunting(false);
		}
		else if (st.job != s.job)
		{
			// The guide job is over and the guide did not move it in (the window did not come, the button refused).
			if (leader)
			{
				cancel(o, "the guide did not let the leader in");
			}
			else
			{
				drop(bot, o, "the guide did not let me in", true);
			}
			return false;
		}
		AiSigns.runJob(bot, me);
		return true;
	}

	/** The leader in town: the members walk in first; every one inside or dropped - its own turn; nobody inside - the order is off. */
	private static boolean waitTick(AiBot bot, Order o, Seat s, long now)
	{
		for (Map.Entry<String, Seat> e : new ArrayList<>(o.seats.entrySet()))
		{
			if (!e.getKey().equals(o.leader) && (e.getValue().phase == Phase.GO) && ((now - o.since) > (MEMBERS_MS + STALE_SEAT_MS)))
			{
				final AiBot b = AiBotManager.getInstance().getBot(e.getKey());
				clearJob(b, e.getValue());
				unseat(o, e.getKey()); // Its own tick did not drop it in time (logged out, held by something else).
				dbg(bot.getName(), "OUTING PARTY DROP " + e.getKey() + ": no tick of its own by " + ((MEMBERS_MS + STALE_SEAT_MS) / 1000) + " s");
			}
		}
		if (!leaderMayGo(o))
		{
			bot.setHunting(false);
			return true; // Stands in town while the members walk to the guide.
		}
		if (inside(o).isEmpty())
		{
			cancel(o, "no member got in");
			return false;
		}
		s.phase = Phase.GO;
		dbg(bot.getName(), "OUTING PARTY LEADER GOES: " + inside(o) + " inside " + o.dungeon.name());
		return true;
	}

	/** The leader's end reached this member: out in a quiet moment (as the outing's own end); found outside - nothing to do. */
	private static boolean leaveTick(AiBot bot, Player me, Order o)
	{
		if (me.isDead() || (Math.hypot(me.getX() - o.dungeon.x(), me.getY() - o.dungeon.y()) > AiSignsDungeon.OUT_OF_DUNGEON))
		{
			unseat(o, bot.getName());
			return false;
		}
		if (me.isTeleporting() || bot.isEscaping() || !AiSignsDungeon.quiet(bot, me))
		{
			return false; // The fight goes on first (AiBot's tick); out in the next quiet moment.
		}
		unseat(o, bot.getName());
		bot.setHunting(false);
		final boolean scroll = bot.hasEscapeScroll();
		dbg(bot.getName(), "OUTING PARTY LEAVE " + o.dungeon.name() + " after the leader " + o.leader + " - " + (scroll ? "Scroll of Escape" : "/unstuck"));
		if (!bot.useEscapeScroll("Seven Signs party outing over (the leader " + o.leader + ")"))
		{
			bot.teleportToTown("Seven Signs party outing over (the leader " + o.leader + ") - no Scroll of Escape, /unstuck");
		}
		return true;
	}

	/** A member that could not follow: out of the order; still in the party - it leaves it (the party goes under the ground without it). */
	private static void drop(AiBot bot, Order o, String why, boolean leaveParty)
	{
		clearJob(bot, o.seats.get(key(bot.getName())));
		unseat(o, bot.getName());
		dbg(bot.getName(), "OUTING PARTY DROP " + bot.getName() + " from " + o.leader + "'s order: " + why);
		dbg(o.leader, "OUTING PARTY DROP " + bot.getName() + ": " + why);
		if (leaveParty)
		{
			bot.getGroup().leave("не попал в " + o.dungeon.name() + " за группой", false);
		}
	}

	/** The order is off (the leader's side): the members inside walk out, the others stop going to the guide. */
	private static void cancel(Order o, String why)
	{
		final List<String> out = new ArrayList<>();
		for (Map.Entry<String, Seat> e : new ArrayList<>(o.seats.entrySet()))
		{
			final AiBot b = AiBotManager.getInstance().getBot(e.getKey());
			if (!e.getKey().equals(o.leader) && (e.getValue().phase == Phase.INSIDE))
			{
				e.getValue().phase = Phase.LEAVE;
				out.add(e.getKey());
				if (b != null)
				{
					AiSignsDungeon.endOuting(b, b.getPlayer(), AiSignsDungeon.OutingEnd.OTHER, "the party order is off: " + why);
				}
				continue;
			}
			clearJob(b, e.getValue());
			unseat(o, e.getKey());
		}
		LOGGER.info("AiSigns: " + o.leader + "'s party order into " + o.dungeon.name() + " is off (" + why + ").");
		dbg(o.leader, "OUTING PARTY CANCEL " + o.dungeon.name() + ": " + why + (out.isEmpty() ? "" : " - out: " + out));
	}

	/** The seat's guide job is not driven any more (the bot's AiSigns state still holds it - it would walk in alone). */
	private static void clearJob(AiBot bot, Seat s)
	{
		if ((bot == null) || (s == null) || (s.job == null))
		{
			return;
		}
		final AiSigns.State st = AiSigns.state(bot);
		if (st.job == s.job)
		{
			st.job = null;
		}
		s.job = null;
	}

	/** AiSignsDungeon.endOuting (the outing really ended): the leader's end ends the outings of the members inside ({@link #endsOf}). */
	static void ended(AiBot bot, AiSignsDungeon.OutingEnd end)
	{
		AiCrewMemory.ended(bot.getName(), end.key, System.currentTimeMillis()); // ADR-1003: a crew member's end - a sample of its make-up.
		if (SEATS.isEmpty())
		{
			return;
		}
		final List<String> ends = endsOf(bot.getName(), end);
		if (ends.isEmpty())
		{
			return;
		}
		LOGGER.info("AiSigns: " + bot.getName() + "'s party leaves the dungeon (" + end.key + "): " + ends + ".");
		dbg(bot.getName(), "OUTING PARTY END for all " + end.key + ": " + ends + " walk out too");
		for (String name : ends)
		{
			final AiBot b = AiBotManager.getInstance().getBot(name);
			if (b != null)
			{
				AiSignsDungeon.endOuting(b, b.getPlayer(), end, "the party leader " + bot.getName() + ": " + end.key);
			}
		}
	}
}
