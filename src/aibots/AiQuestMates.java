/*
 * Part of the L2 AI bots module. Logic only: no calls of the core besides getters of Player / Party; deeds go through AiBot / AiGroup.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * ADR-0122 (user 25.12: "let it fight its way through, gather a party, ask a clanmate or a passing stranger; somebody who does the same
 * quest of the 2nd profession - why not go there together"): companions for the quests of the second profession.
 * <ul>
 * <li>3-4 deaths ({@link #limit}) the bot tries alone: no pause, no "deadly place" of other bots (AiCoach);</li>
 * <li>then it stands in town and calls ({@link #holds}, {@link #seek}): the bots at the same step, later clanmates, later strangers near;
 * nobody within {@value #SEEK_MS} ms - alone again;</li>
 * <li>the pack gathers at the caller, goes together, at the place everyone hits his own monsters: the item goes to the one who kills
 * ({@link #handsOff}); it parts when everybody has passed the step.</li>
 * <li>user 25.12 (run 25.12: Clerics and Shillien Oracles of 35-37 alone on Trial of the Pilgrim - 154 deaths; "the healers are to gather
 * their clan, to explain that two or three damage dealers are needed under their heal"): a vulnerable support ({@link AiFrail}) does not go
 * to a hunt of such a quest alone at all ({@link #needsPack}): it goes to town ({@link #townBound}), tells its clan what it needs and waits;
 * fighters of the clan first, the same step next, strangers last; nobody within {@value #SEEK_MS} ms - it hunts its own monsters for
 * {@value #ASK_AGAIN_MS} ms and calls again. The quest is neither closed nor dropped.</li>
 * </ul>
 */
final class AiQuestMates
{
	static final int TRIES_MIN = 3;
	static final int TRIES_MAX = 4;
	/** The call in town, ms; clanmates and strangers are asked later than the bots of the same step. */
	static final long SEEK_MS = 15 * 60_000L; // User 25.12: "make it 15 min - somebody may have been far".
	static final long CLAN_AFTER_MS = 45_000L;
	static final long STRANGER_AFTER_MS = 90_000L;
	static final int STRANGER_RANGE = 4000;
	/** The gathering at the caller, ms: longer than the longest way of a companion (AiGroup.JOIN_ETA_MAX_S). */
	static final long GATHER_MS = 6 * 60_000L;
	static final int GATHERED = 1500;
	/** The leader on the road waits for those farther than this, all in all at most this long, ms. */
	static final int STRAGGLER = 2500;
	static final long WAIT_BUDGET_MS = 4 * 60_000L;
	static final long PACK_MAX_MS = 60 * 60_000L;
	static final int PACK_SIZE = 4;
	static final int HELPERS_MAX = 2;
	/** ADR-0130: a Shillien Elder called out of her levelling party: the pack waits for her so long, ms. */
	static final long EXPECT_MS = 2 * 60_000L;
	/** ... and is asked again this soon, ms: she has left the party by then. */
	static final long CALLED_AGAIN_MS = 30_000L;
	/** User 25.12 ("two or three damage dealers under a heal"): a pack of a vulnerable support goes with so many fighters, takes up to {@link #PACK_SIZE} - 1. */
	static final int FIGHTERS_MIN = 2;
	/** A helper is at most this many levels below the caller. */
	static final int HELPER_BELOW = 3;
	/** Somebody asked for help answers once in this time, ms. */
	static final long ASK_AGAIN_MS = 10 * 60_000L;
	/** Somebody who was too far is asked again this soon, ms. */
	static final long FAR_AGAIN_MS = 2 * 60_000L;
	/** A monster on a mate with less HP than this is everybody's business. */
	static final double MATE_LOW = 0.4;
	/** Zone ids of a pack ({@link #zoneId}), below every other id of the quest engine. */
	static final int ZONE_BASE = -2_000_000;

	enum Phase
	{
		GATHER,
		GO,
		HUNT
	}

	/** What a member of a pack does this tick. */
	enum Role
	{
		/** Not in a pack. */
		NONE,
		/** Its own quest engine and hunt. */
		OWN,
		/** Stands (the leader: the pack gathers, stragglers). */
		WAIT,
		/** Follows and assists the leader. */
		FOLLOW
	}

	/** Who may be asked, by how long the bot has been calling. */
	enum Circle
	{
		SAME_STEP,
		CLAN,
		STRANGER
	}

	private static final class Tries
	{
		int quest;
		int cond;
		int deaths;
		int limit;
		long seekSince;
		/** User 25.12, a vulnerable support: nobody came - it calls again after this time, ms. */
		long pausedUntil;
	}

	/** What a gathering pack does now. */
	enum Gather
	{
		WAIT,
		GO,
		/** The support has not got its fighters: the pack parts. */
		PART
	}

	private static final class Pack
	{
		final Party party;
		final int quest;
		final int cond;
		final int seed = Rnd.get(1000);
		final long since;
		volatile Phase phase = Phase.GATHER;
		volatile Set<Integer> mobs = Set.of();
		/** ADR-0130: a Shillien Elder leaves her levelling party for this pack: it waits for her till then. */
		volatile long expects;
		long waited;
		long waitTick;

		Pack(Party party, int quest, int cond, long now)
		{
			this.party = party;
			this.quest = quest;
			this.cond = cond;
			since = now;
		}
	}

	private static final Map<String, Tries> TRIES = new ConcurrentHashMap<>();
	private static final Map<String, Pack> PACKS = new ConcurrentHashMap<>();
	private static final Map<String, Long> ASKED = new ConcurrentHashMap<>();

	private AiQuestMates()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** How many deaths a bot tries alone: 3 or 4, by the roll. */
	static int limit(int roll)
	{
		return TRIES_MIN + Math.floorMod(roll, (TRIES_MAX - TRIES_MIN) + 1);
	}

	/** Same step at once, clanmates and strangers in their turn. */
	static boolean asks(Circle circle, long seekingMs)
	{
		return switch (circle)
		{
			case SAME_STEP -> true;
			case CLAN -> seekingMs >= CLAN_AFTER_MS;
			case STRANGER -> seekingMs >= STRANGER_AFTER_MS;
		};
	}

	/** User 25.12: the turns of the call - a vulnerable support asks the fighters of its clan first, then those of the same step. */
	static List<Circle> circles(boolean support)
	{
		return support ? List.of(Circle.CLAN, Circle.SAME_STEP, Circle.STRANGER) : List.of(Circle.values());
	}

	/** The turn of the circle has come: for a support the clan at once and the same step in the clan's place. */
	static boolean asks(Circle circle, long seekingMs, boolean support)
	{
		return asks(!support || (circle == Circle.STRANGER) ? circle : circle == Circle.CLAN ? Circle.SAME_STEP : Circle.CLAN, seekingMs);
	}

	/** Deals the damage: a fighter, a knight or a nuker, not a support. */
	static boolean fights(AiPartyMix.Kind kind)
	{
		return (kind == AiPartyMix.Kind.FIGHTER) || (kind == AiPartyMix.Kind.TANK) || (kind == AiPartyMix.Kind.NUKER);
	}

	/** The pack of a support has a place: one who does not fight must leave room for {@value #FIGHTERS_MIN} fighters. */
	static boolean room(int size, int fighters, boolean fights)
	{
		return (size < PACK_SIZE) && (fights || ((size + Math.max(0, FIGHTERS_MIN - fighters)) < PACK_SIZE));
	}

	/**
	 * @param ms how long the pack has been gathering
	 * @param near everybody is at the caller
	 * @param support the caller is a vulnerable support: it does not go without {@value #FIGHTERS_MIN} fighters, waits for them as long as for the call
	 */
	static Gather gather(long ms, boolean near, boolean support, int fighters)
	{
		if (support && (fighters < FIGHTERS_MIN))
		{
			return ms > SEEK_MS ? Gather.PART : Gather.WAIT;
		}
		return (ms > GATHER_MS) || ((ms > CLAN_AFTER_MS) && near) ? Gather.GO : Gather.WAIT;
	}

	static boolean strongEnough(int helperLevel, int callerLevel)
	{
		return helperLevel >= (callerLevel - HELPER_BELOW);
	}

	/**
	 * @param leader this member leads
	 * @param needs it has not passed the step yet
	 * @param hunt the step is a hunt (an NPC's step is done by the leader; the lead goes round)
	 * @param stragglers somebody alive is far and the leader may still wait
	 */
	static Role roleOf(Phase phase, boolean leader, boolean needs, boolean hunt, boolean stragglers)
	{
		if (leader)
		{
			return (phase == Phase.GATHER) || ((phase == Phase.GO) && stragglers) ? Role.WAIT : Role.OWN;
		}
		return (phase == Phase.HUNT) && needs && hunt ? Role.OWN : Role.FOLLOW;
	}

	/**
	 * A quest monster is left to somebody else of the pack.
	 * @param onMe it fights this bot
	 * @param mateHp HP share of the member it fights, negative - it fights no member
	 * @param mateTarget a member who needs the item has it in target
	 * @param needs this bot needs the item
	 */
	static boolean leaves(boolean onMe, double mateHp, boolean mateTarget, boolean needs)
	{
		if (onMe || ((mateHp >= 0) && (mateHp < MATE_LOW)))
		{
			return false;
		}
		return !needs || (mateHp >= 0) || mateTarget;
	}

	// ---------------------------------------------------------------- deaths

	/** The quest is one of the second profession. */
	static boolean covers(AiQuestPlan.Plan plan)
	{
		return (plan != null) && plan.kinds().contains("prof2");
	}

	static boolean covers(int questId)
	{
		return (questId > 0) && covers(AiQuestPlan.get(questId));
	}

	/** AiCoach: a failure at the place of the bot's quest or on the way to it. @return {@code true} - no pause and no giving up for it */
	static boolean onFailure(AiBot bot, boolean escaped)
	{
		final AiQuest.StepNow step = bot.getQuest().stepNow();
		if ((step == null) || !covers(step.plan()))
		{
			return false;
		}
		if (!escaped && !inPack(bot.getPlayer()) && !needsPack(bot, bot.getPlayer())) // In a pack it is not alone: those deaths do not count; a support does not try alone.
		{
			final Tries t = TRIES.computeIfAbsent(bot.getName(), k -> new Tries());
			synchronized (t)
			{
				if ((t.quest != step.plan().id()) || (t.cond != step.cond()))
				{
					t.quest = step.plan().id();
					t.cond = step.cond();
					t.deaths = 0;
				}
				if (t.deaths == 0)
				{
					t.limit = limit(Rnd.get(1000));
					t.seekSince = 0;
				}
				t.deaths++;
				log(bot, "death " + t.deaths + " of " + t.limit + " alone at quest #" + t.quest + " cond " + step.cond());
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- the call

	/** User 25.12: a vulnerable support at a hunt of a quest of the 2nd profession, on its own: it does not go there without fighters. */
	static boolean needsPack(AiBot bot, Player p)
	{
		if ((p == null) || p.isInParty() || !AiFrail.is(p) || AiCompanion.is(bot.getName()) || AiCraftLab.isLab(bot.getName()) || AiQuestLab.is(bot.getName()))
		{
			return false;
		}
		return huntStep(bot);
	}

	/** ADR-0130: the bot is at a hunt of a quest of the 2nd profession, in a party or not. */
	static boolean huntStep(AiBot bot)
	{
		final AiQuest.StepNow step = bot.getQuest().stepNow();
		return (step != null) && covers(step.plan()) && step.hunt() && !step.collected();
	}

	/** ADR-0130, AiQuest.tick: a support in town at such a hunt - it calls ({@link #holds}), also a Shillien Elder who waits for a party there. */
	static boolean callsInTown(AiBot bot, Player p)
	{
		return needsPack(bot, p) && p.isInsideZone(ZoneId.PEACE);
	}

	/**
	 * Pure, ADR-0130: a Shillien Elder does not stand in town in a pack without fighters - she levels with mages meanwhile.
	 * @param shillien the caller or the one asked is one; @param fights the one asked deals damage; @param fighters of the pack now
	 */
	static boolean worthHer(boolean shillien, boolean fights, int fighters)
	{
		return !shillien || fights || (fighters >= FIGHTERS_MIN);
	}

	/** AiGroup.waitsForParty: the support ({@link #needsPack}) is out of town and it is time to call - to town (AiHunt), the quest waits (AiQuest). */
	static boolean townBound(AiBot bot, Player p)
	{
		if (!needsPack(bot, p) || p.isInsideZone(ZoneId.PEACE))
		{
			return false;
		}
		final Tries t = TRIES.get(bot.getName());
		if (t == null)
		{
			return true;
		}
		synchronized (t)
		{
			return System.currentTimeMillis() >= t.pausedUntil;
		}
	}

	/** {@link #holds} of a vulnerable support: calls at once, without a death; nobody came - a pause of the quest and the call again. */
	private static boolean holdsSupport(AiBot bot, Player p)
	{
		final AiQuest.StepNow step = bot.getQuest().stepNow();
		if (step == null)
		{
			return false;
		}
		final Tries t = TRIES.computeIfAbsent(bot.getName(), k -> new Tries());
		synchronized (t)
		{
			final long now = System.currentTimeMillis();
			if ((t.quest != step.plan().id()) || (t.cond != step.cond()))
			{
				t.quest = step.plan().id();
				t.cond = step.cond();
				t.seekSince = 0;
				t.pausedUntil = 0;
			}
			t.deaths = 0;
			t.limit = 0;
			if (now < t.pausedUntil)
			{
				bot.getQuest().pause(t.pausedUntil, p.getLevel() + 1); // A new level ended the pause of the quest: the support still does not go alone.
				return true;
			}
			if (!p.isInsideZone(ZoneId.PEACE))
			{
				return false; // On its way to town (townBound).
			}
			if (t.seekSince == 0)
			{
				t.seekSince = now;
				final String where = where(step);
				bot.getQuest().callMates("нужны 2-3 бойца под мой хил на квест «" + step.plan().name() + "» (" + step.title() + ")" + where + " - одному лекарю там не пройти");
				bot.event("quest", "зову бойцов на квест «" + step.plan().name() + "»: лекарем одному не пройти");
				if (p.getClan() != null)
				{
					final int town = AiRoutes.nearestTownAnyDistance(p.getX(), p.getY());
					AiSocial.say(p, ChatType.CLAN, "Соклане, делаю квест на профессию «" + step.plan().name() + "»: " + step.title() + where + ". Лекарем там одному не пройти - нужны 2-3 бойца под мой хил. Жду в городе" + (town < 0 ? "" : " (" + AiKb.townName(town) + ")") + ", кто со мной?");
				}
				log(bot, "CALLS for fighters, a support does not go alone: quest #" + t.quest + " cond " + t.cond + where);
			}
			if ((now - t.seekSince) > SEEK_MS)
			{
				bot.getQuest().callMates(null);
				pause(bot, p, t, now);
			}
			return true;
		}
	}

	/** Nobody came to a support: its own monsters for {@value #ASK_AGAIN_MS} ms (the quest and its timers wait), then the call again. */
	private static void pause(AiBot bot, Player p, Tries t, long now)
	{
		t.seekSince = 0;
		t.pausedUntil = now + ASK_AGAIN_MS;
		bot.getQuest().pause(t.pausedUntil, p.getLevel() + 1);
		log(bot, "no fighters came - hunts its own monsters, calls again in " + (ASK_AGAIN_MS / 60_000) + " min");
	}

	/** ", <the place of the hunt>", or "" - the plan does not tell it. */
	private static String where(AiQuest.StepNow step)
	{
		final AiQuestPlan.Step s = step.plan().step(step.cond());
		final String place = (s == null) || (s.spots() == null) || (s.spots().length == 0) ? "" : AiRoutes.areaName(s.spots()[0][0], s.spots()[0][1]);
		return place.isEmpty() ? "" : ", " + place;
	}

	/**
	 * AiQuest.tick: after its deaths - a vulnerable support without them ({@link #needsPack}) - the bot stands in town and calls for
	 * companions. @return {@code true} - the quest waits
	 */
	static boolean holds(AiBot bot, Player p)
	{
		if (needsPack(bot, p))
		{
			return holdsSupport(bot, p);
		}
		final Tries t = TRIES.get(bot.getName());
		if ((t == null) || p.isInParty())
		{
			return false;
		}
		synchronized (t)
		{
			final AiQuest.StepNow step = bot.getQuest().stepNow();
			if ((step == null) || (step.plan().id() != t.quest) || (step.cond() != t.cond))
			{
				TRIES.remove(bot.getName());
				return false;
			}
			if (t.deaths <= 0)
			{
				TRIES.remove(bot.getName()); // A support that called without a death has got its items meanwhile: the call is over.
				bot.getQuest().callMates(null);
				return false;
			}
			if ((t.deaths < t.limit) || !p.isInsideZone(ZoneId.PEACE))
			{
				return false;
			}
			final long now = System.currentTimeMillis();
			if (t.seekSince == 0)
			{
				t.seekSince = now;
				bot.getQuest().callMates("погиб " + t.deaths + " раза на квесте «" + step.plan().name() + "» (" + step.title() + ") - ищу, с кем пройти вместе");
				bot.event("quest", "погиб " + t.deaths + " раза на квесте «" + step.plan().name() + "» - ищу спутников");
				log(bot, "CALLS for companions: quest #" + t.quest + " cond " + step.cond());
			}
			if ((now - t.seekSince) > SEEK_MS)
			{
				TRIES.remove(bot.getName());
				bot.getQuest().callMates(null);
				log(bot, "nobody came - goes alone again");
				return false;
			}
			return true;
		}
	}

	private static long calling(AiBot bot, long now)
	{
		final Tries t = TRIES.get(bot.getName());
		if (t == null)
		{
			return -1;
		}
		synchronized (t)
		{
			final long ms = now - t.seekSince;
			return (t.seekSince == 0) || (t.deaths < t.limit) || (ms > SEEK_MS) ? -1 : ms; // The bot may have left the quest for a trip: the call ends all the same.
		}
	}

	/** AiBot.progressWatch: the bot stands in town on purpose - it calls for companions or its pack gathers. */
	static boolean waits(AiBot bot, Player p)
	{
		final Pack pack = pack(p);
		return pack != null ? pack.phase == Phase.GATHER : p.isInsideZone(ZoneId.PEACE) && (calling(bot, System.currentTimeMillis()) >= 0);
	}

	/** AiGroup.slowTick of a lone bot: asks one more companion. @return {@code true} - the bot is calling, no other party */
	static boolean seek(AiBot bot, Player p, long now)
	{
		final long ms = p.isInsideZone(ZoneId.PEACE) ? calling(bot, now) : -1;
		final AiQuest.StepNow step = ms < 0 ? null : bot.getQuest().stepNow();
		if (step == null)
		{
			return false;
		}
		if (bot.getGroup().stocksUp(p, now))
		{
			return true; // User 25.12: the consumables for an hour while it calls.
		}
		recruit(bot, p, step.plan().id(), step.cond(), ms, now);
		return true;
	}

	/** Takes the nearest companion of the first circle that has one. */
	private static void recruit(AiBot bot, Player p, int quest, int cond, long ms, long now)
	{
		ASKED.values().removeIf(at -> (now - at) >= ASK_AGAIN_MS);
		final boolean support = AiFrail.is(p); // User 25.12: the caller heals, the fighters are what it needs.
		final List<Player> pack = p.isInParty() ? new ArrayList<>(p.getParty().getMembers()) : List.of(p);
		final int fighters = fighters(pack);
		int helpers = 0;
		if (p.isInParty())
		{
			for (Player m : new ArrayList<>(p.getParty().getMembers()))
			{
				final AiBot b = AiBotManager.getInstance().getBot(m.getName());
				helpers += (b != null) && !needs(b, quest, cond) ? 1 : 0;
			}
		}
		for (Circle circle : circles(support))
		{
			if (!asks(circle, ms, support) || (!support && (circle != Circle.SAME_STEP) && (helpers >= HELPERS_MAX)))
			{
				continue;
			}
			final List<Player> found = new ArrayList<>();
			for (AiBot b : AiBotManager.getInstance().getBots())
			{
				final Player o = b.getPlayer();
				if ((o != null) && (b != bot) && !ASKED.containsKey(pair(bot, b)) && fits(circle, p, b, o, quest, cond, fighters) && (!support || worthHer(shillien(p) || shillien(o), fights(o), fighters)) && (!support || (room(pack.size(), fighters, fights(o)) && ((circle == Circle.SAME_STEP) || fights(o)))))
				{
					found.add(o);
				}
			}
			found.sort(Comparator.comparingDouble(p::calculateDistance2D));
			for (Player o : found.subList(0, Math.min(3, found.size()))) // The way is counted for a few only: it costs.
			{
				final AiBot b = AiBotManager.getInstance().getBot(o.getName());
				if (b == null)
				{
					continue;
				}
				ASKED.put(pair(bot, b), now);
				final int eta = AiBuffs.etaSeconds(o, p.getX(), p.getY(), p.getZ(), b.escapeArrival());
				if ((eta < 0) || (eta > AiGroup.JOIN_ETA_MAX_S))
				{
					ASKED.put(pair(bot, b), (now - ASK_AGAIN_MS) + FAR_AGAIN_MS);
					continue;
				}
				if ((circle != Circle.SAME_STEP) && (Rnd.nextDouble() > (circle == Circle.CLAN ? 0.8 : 0.3 + (AiBuffs.socialOf(b) * 0.4))))
				{
					log(b, "does not help " + bot.getName() + " with quest #" + quest);
					continue;
				}
				if (!b.getGroup().packReady(o, now))
				{
					ASKED.put(pair(bot, b), (now - ASK_AGAIN_MS) + FAR_AGAIN_MS); // User 25.12: an hour of consumables first, then it is asked again.
					log(b, "stocks up before it goes with " + bot.getName());
					continue;
				}
				if (o.isInParty())
				{
					final Pack own = pack(p);
					if (own != null)
					{
						own.expects = now + EXPECT_MS;
					}
					b.getGroup().callToQuest(now); // ADR-0130: she leaves the party on her own tick and is asked again.
					ASKED.put(pair(bot, b), (now - ASK_AGAIN_MS) + CALLED_AGAIN_MS);
					log(b, "is called out of her party to the pack of " + bot.getName() + ", quest #" + quest);
					return;
				}
				if (b.getGroup().joinQuestPack(o, bot, p, now, circle))
				{
					return;
				}
			}
		}
	}

	private static boolean fights(Player p)
	{
		return !AiFrail.is(p) && fights(AiPartyMix.unit(p).kind());
	}

	private static int fighters(List<Player> members)
	{
		return (int) members.stream().filter(AiQuestMates::fights).count();
	}

	private static String pair(AiBot caller, AiBot asked)
	{
		return caller.getName() + '>' + asked.getName();
	}

	private static boolean shillien(Player p)
	{
		return AiPartyMix.shillien(p.getPlayerClass().getId());
	}

	private static boolean fits(Circle circle, Player p, AiBot b, Player o, int quest, int cond, int fighters)
	{
		// ADR-0130 (user 26.12: "she DOES leave the party for the quest"): out of a levelling party - only to a pack that has its fighters.
		final boolean free = o.isInParty() ? (circle == Circle.SAME_STEP) && (fighters >= FIGHTERS_MIN) && b.getGroup().levelsMeanwhile(o) : b.getGroup().freeForQuestPack(o);
		if (!b.isSpawned() || !free || (o.getKarma() > 0) || outsider(b))
		{
			return false;
		}
		if (circle == Circle.SAME_STEP)
		{
			return needs(b, quest, cond) && !b.getHunt().atQuestPlace(o); // One already at work there is not called back.
		}
		if (!strongEnough(o.getLevel(), p.getLevel()) || b.getQuest().professionFocus() || AiFarmAsk.holdsOrder(b.getName()) || AiFarm.holds(b.getName(), System.currentTimeMillis()))
		{
			return false; // Somebody else's own profession quest comes first. ADR-1006: its hunt for an item / another bot's request - too.
		}
		return circle == Circle.CLAN ? (p.getClanId() > 0) && (p.getClanId() == o.getClanId()) : p.calculateDistance2D(o) <= STRANGER_RANGE;
	}

	/** Bots with a business of their own or cut off from the others (the labs). */
	static boolean outsider(AiBot b)
	{
		return AiCompanion.is(b.getName()) || AiCraftLab.isLab(b.getName()) || AiQuestLab.is(b.getName()) || AiRaid.busy(b) || AiSiege.busy(b) || AiFestival.busy(b) || AiClanDuty.busy(b) || AiSignsCrew.signed(b.getName()) || (b.getHunt().dungeonUntil() > 0);
	}

	/** AiGroup, the party is made: both are of the pack now. */
	static void joined(AiBot caller, Player cp, AiBot mate, long now)
	{
		final Pack old = pack(cp);
		final AiQuest.StepNow step = caller.getQuest().stepNow();
		if ((old == null) && (step == null))
		{
			return;
		}
		final Pack pack = old != null ? old : new Pack(cp.getParty(), step.plan().id(), step.cond(), now);
		PACKS.put(caller.getName(), pack);
		PACKS.put(mate.getName(), pack);
		if (TRIES.remove(caller.getName()) != null)
		{
			caller.getQuest().callMates(null); // Somebody has come: no more shouting.
		}
		TRIES.remove(mate.getName());
		log(caller, "PACK quest #" + pack.quest + " cond " + pack.cond + ": " + mate.getName() + (needs(mate, pack.quest, pack.cond) ? " (same step)" : " (helps)"));
	}

	// ---------------------------------------------------------------- the pack

	private static Pack pack(Player p)
	{
		final Pack pack = p == null ? null : PACKS.get(p.getName());
		return (pack != null) && p.isInParty() && (p.getParty() == pack.party) ? pack : null;
	}

	static boolean inPack(Player p)
	{
		return pack(p) != null;
	}

	static boolean wasInPack(AiBot bot)
	{
		return PACKS.containsKey(bot.getName());
	}

	/** The party is a quest pack (asked by somebody who has just left it). */
	static boolean packParty(Party party)
	{
		return PACKS.values().stream().anyMatch(k -> k.party == party);
	}

	/** ADR-0130: the bot has found another party - its call is over. */
	static void callOver(AiBot bot)
	{
		if (TRIES.remove(bot.getName()) != null)
		{
			bot.getQuest().callMates(null);
		}
	}

	static void left(AiBot bot)
	{
		PACKS.remove(bot.getName());
	}

	static void forget(AiBot bot)
	{
		PACKS.remove(bot.getName());
		TRIES.remove(bot.getName());
	}

	private static boolean needs(AiBot b, int quest, int cond)
	{
		final AiQuest.StepNow s = b.getQuest().stepNow();
		return (s != null) && (s.plan().id() == quest) && (s.cond() == cond) && !s.collected();
	}

	/** What the member does this tick (AiGroup.tick). */
	static Role role(AiBot bot, Player p)
	{
		final Pack pack = pack(p);
		if (pack == null)
		{
			return Role.NONE;
		}
		final AiQuest.StepNow step = bot.getQuest().stepNow();
		final boolean needs = needs(bot, pack.quest, pack.cond);
		final boolean leader = pack.party.getLeader() == p;
		final boolean hunt = (step != null) && step.hunt();
		boolean stragglers = false;
		if (leader)
		{
			final long now = System.currentTimeMillis();
			if ((pack.phase == Phase.GO) && hunt && bot.getHunt().atQuestPlace(p))
			{
				pack.phase = Phase.HUNT;
				log(bot, "PACK is at the place - everybody takes his own monsters");
			}
			if ((pack.phase == Phase.GO) && (pack.waited < WAIT_BUDGET_MS) && !bot.isEscaping() && !bot.isUnderAttack() && far(pack, p, STRAGGLER))
			{
				stragglers = true;
				pack.waited += pack.waitTick == 0 ? 0 : Math.min(10_000, now - pack.waitTick);
				pack.waitTick = now;
			}
			else
			{
				pack.waitTick = 0;
			}
		}
		return roleOf(pack.phase, leader, needs, hunt, stragglers);
	}

	private static boolean far(Pack pack, Player leader, int range)
	{
		for (Player m : new ArrayList<>(pack.party.getMembers()))
		{
			if ((m != leader) && !m.isDead() && (m.calculateDistance3D(leader) > range))
			{
				return true;
			}
		}
		return false;
	}

	/** AiGroup.slowTick of a member. @return why the member leaves, {@code null} - it stays */
	static String packTick(AiBot bot, Player p, long now)
	{
		final Pack pack = pack(p);
		if (pack == null)
		{
			return null;
		}
		if ((now - pack.since) > PACK_MAX_MS)
		{
			return "час вместе на квесте - дальше сам";
		}
		final List<Player> members = new ArrayList<>(pack.party.getMembers());
		Player next = null;
		for (Player m : members)
		{
			final AiBot b = AiBotManager.getInstance().getBot(m.getName());
			if ((b != null) && needs(b, pack.quest, pack.cond) && ((next == null) || (m == pack.party.getLeader())))
			{
				next = m;
			}
		}
		if (next == null)
		{
			return "шаг квеста пройден у всех";
		}
		if (next != pack.party.getLeader())
		{
			if (next == p)
			{
				AiSocial.setLeader(pack.party, p); // The one before has passed the step: he stays and helps.
				log(bot, "PACK leads now: still needs the step");
			}
			return null;
		}
		if ((next == p) && (pack.phase != Phase.GATHER) && AiFrail.is(p) && (fighters(members) == 0))
		{
			return "бойцы ушли - лекарем на этот квест дальше нельзя, позову других"; // User 25.12: back to town, the call again (needsPack).
		}
		if ((next == p) && (pack.phase == Phase.GATHER))
		{
			final long ms = now - pack.since;
			if (members.size() < PACK_SIZE)
			{
				recruit(bot, p, pack.quest, pack.cond, ms, now);
			}
			final int fighters = fighters(members);
			final Gather gather = (now < pack.expects) && (ms <= GATHER_MS) ? Gather.WAIT : gather(ms, !far(pack, p, GATHERED), AiFrail.is(p), fighters);
			// ADR-0130: a Shillien Elder waits for the second fighter no longer than others gather - she levels with mages meanwhile.
			if ((gather == Gather.PART) || (shillien(p) && (fighters < FIGHTERS_MIN) && (ms > GATHER_MS)))
			{
				final Tries t = TRIES.computeIfAbsent(bot.getName(), k -> new Tries());
				synchronized (t)
				{
					t.quest = pack.quest;
					t.cond = pack.cond;
					pause(bot, p, t, now);
				}
				return "бойцов на квест так и не набралось - одному лекарю туда нельзя";
			}
			if (gather == Gather.GO)
			{
				pack.phase = Phase.GO;
				log(bot, "PACK goes: " + pack.party.getMemberCount() + " member(s), quest #" + pack.quest + " cond " + pack.cond);
			}
		}
		return null;
	}

	/**
	 * AiQuest.huntFor: one place for the whole pack - at the monsters of the first item somebody still needs (the packs spread over the spots).
	 * @return the zone, or {@code null} - not in a pack or the plan does not tell the place
	 */
	static AiData.Zone place(Player p, AiQuestPlan.Plan plan, AiQuestPlan.Step step)
	{
		final Pack pack = pack(p);
		if ((pack == null) || (pack.quest != plan.id()) || (pack.cond != step.cond()) || !step.picks().isEmpty() || (step.spots().length == 0))
		{
			return null;
		}
		Set<Integer> mobs = step.mobs();
		int[][] spots = step.spots();
		if (step.items().size() > 1)
		{
			// The monsters of the items somebody still needs, as far as the kills of this server run have told (AiQuestWork.useful).
			final Set<Integer> useful = AiQuestWork.useful(step.mobs(), step.items(), id -> least(pack, id));
			final int[][] at = useful.equals(step.mobs()) ? spots : AiQuest.spotsOf(useful, spots[0]);
			if (!useful.isEmpty() && (at.length > 0))
			{
				mobs = useful;
				spots = at;
			}
		}
		pack.mobs = Set.copyOf(mobs);
		final int[] s = spots[pack.seed % spots.length];
		return new AiData.Zone(zoneId(plan.id(), s), "квест «" + plan.name() + "» (" + step.title() + "), вместе", s[0], s[1], s[2], 2000, Math.max(1, p.getLevel() - 5), p.getLevel() + 5, p.getLevel(), 0, 0, "", new int[][]
		{
			s
		});
	}

	/** Another spot - another id: AiHunt starts a new place afresh by its id. */
	static int zoneId(int quest, int[] spot)
	{
		return ZONE_BASE - (quest * 1000) - Math.floorMod((spot[0] * 31) + spot[1], 1000);
	}

	static Set<Integer> mobs(Player p)
	{
		final Pack pack = pack(p);
		return pack == null ? Set.of() : pack.mobs;
	}

	/** How many of the item the member who still needs the step and has the fewest of them has. */
	private static int least(Pack pack, int itemId)
	{
		int least = Integer.MAX_VALUE;
		for (Player m : new ArrayList<>(pack.party.getMembers()))
		{
			final AiBot b = AiBotManager.getInstance().getBot(m.getName());
			if ((b != null) && needs(b, pack.quest, pack.cond))
			{
				least = Math.min(least, m.getInventory().getInventoryItemCount(itemId, -1));
			}
		}
		return least;
	}

	/** This member picks its targets itself, not the leader's (AiHunt.assistPick). */
	static boolean ownTargets(Player p)
	{
		final Pack pack = pack(p);
		final AiBot bot = pack == null ? null : AiBotManager.getInstance().getBot(p.getName());
		return (bot != null) && (pack.phase == Phase.HUNT) && needs(bot, pack.quest, pack.cond);
	}

	/** The item goes to the one who kills: the quest monster is another member's ({@link #leaves}). */
	static boolean handsOff(Player me, Creature c)
	{
		if (AiQuestQueue.handsOff(me, c))
		{
			return true; // ADR-0131: the only monster of a quest is the first one's of its queue.
		}
		final Pack pack = pack(me);
		if ((pack == null) || !(c instanceof Monster m) || !pack.mobs.contains(m.getId()))
		{
			return false;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(me.getName());
		if (bot == null)
		{
			return false;
		}
		final Creature victim = AiBot.victimOf(m);
		final Player fought = victim == null ? null : victim.asPlayer(); // A pet counts as its owner.
		double mateHp = -1;
		boolean mateTarget = false;
		for (Player o : new ArrayList<>(pack.party.getMembers()))
		{
			if (o == me)
			{
				continue;
			}
			if (o == fought)
			{
				mateHp = o.getCurrentHp() / Math.max(1, o.getMaxHp());
			}
			if ((o.getTarget() == m) && (me.getTarget() != m))
			{
				final AiBot b = AiBotManager.getInstance().getBot(o.getName());
				mateTarget |= (b != null) && needs(b, pack.quest, pack.cond);
			}
		}
		return leaves(fought == me, mateHp, mateTarget, needs(bot, pack.quest, pack.cond));
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "GROUP", "QUEST MATES: " + text);
		}
	}
}
