/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1008 (owner quiz 30.12: "if it cannot do it alone, from the second try it asks for help and gathers a group ... the bots that need the
 * same pieces or recipes go more willingly ... they may offer to join up not only after a death"): a pack that farms one item together.
 * Logic file: no core calls - Player / Party getters, the methods of AiGroup, AiFarm, AiMarket, AiSpoilRule.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.groups.Party;

/**
 * The pack for an item (ARCHITECTURE 18zzzzl):
 * <ol>
 * <li><b>The call</b> ({@link #call}): the second death of a session, monsters above a lone bot that a party can take, or a sociable bot at the
 * start of its session. The caller goes on hunting meanwhile; nobody within {@value #CALL_MS} ms - the call is over.</li>
 * <li><b>Who comes</b> ({@link #circle}, {@link #seek}): first the bots whose own goal lacks the item, then those that lack anything else of the
 * same monsters, the clanmates, the friends, the strangers - the later, the less willingly ({@link #chance}).</li>
 * <li><b>The size</b> (owner quiz 30.12): from {@value #MIN}; a hard place - from {@value #MIN_HARD} with a front and a healer; an item that is
 * only spoiled - with a spoiler ({@link #ready}). Not gathered in {@value #CALL_MS} ms - they part.</li>
 * <li><b>The hunt</b> ({@link #place}): the leader hunts at the monsters of the item, the members follow him as in any party of the bots;
 * {@value #PACK_MS} ms at most, or until nobody of the pack needs anything of these monsters.</li>
 * </ol>
 */
final class AiFarmPack
{
	static final int MIN = 3;
	/** ADR-1010: at a recipe quest two are a pack already - every kill counts for one of them. */
	static final int MIN_QUEST = 2;
	static final int MIN_HARD = 5;
	static final int MAX = 7;
	/** Milliseconds a call lasts, and a pack gathers (owner quiz 30.12: "not gathered in 15 minutes - they part"). */
	static final long CALL_MS = 15 * 60_000L;
	/** Milliseconds a pack hunts at most. */
	static final long PACK_MS = 90 * 60_000L;
	/** Milliseconds: nobody came or the pack is over - the bot calls again no sooner. */
	static final long AGAIN_MS = 30 * 60_000L;
	/** Milliseconds: a bot asked once is not asked again by the same caller. */
	static final long ASK_AGAIN_MS = 10 * 60_000L;
	/** Monsters up to this many levels above what the bot takes alone are a pack's business. */
	static final int ABOVE = 2;
	/** A member is at most this many levels below the monsters. */
	static final int BELOW_MOBS = 6;
	/** The chance of a fully sociable bot to offer company at the start of its session. */
	static final double TOGETHER = 0.5;
	/** Bots asked in one slow tick (the way of each is counted). */
	private static final int ASK_MAX = 3;
	/** The share of x2+ HP monsters among the item's monsters that makes a place hard. */
	private static final double FAT_SHARE = 0.5;

	/** Who is asked, the most willing first. */
	enum Circle
	{
		SAME_ITEM,
		SAME_PLACE,
		CLAN,
		FRIEND,
		STRANGER
	}

	/** What the pack hunts: the item (or the trophies of a recipe quest - ADR-1010), its place and monsters, their level, a hard place, an item that is only spoiled there. */
	record Aim(int item, String name, AiData.Zone zone, Set<Integer> mobs, int mobLevel, boolean hard, boolean spoilOnly, int quest)
	{
		Aim(int item, String name, AiData.Zone zone, Set<Integer> mobs, int mobLevel, boolean hard, boolean spoilOnly)
		{
			this(item, name, zone, mobs, mobLevel, hard, spoilOnly, 0);
		}
	}

	/** The members as the rule sees them. */
	record Crew(int size, boolean front, boolean healer, boolean spoiler)
	{
	}

	record Place(AiData.Zone zone, Set<Integer> mobs)
	{
	}

	private record Call(Aim aim, long since)
	{
	}

	private static final class Pack
	{
		final Party party;
		final Aim aim;
		final long since;
		volatile long huntSince;
		volatile String over;

		Pack(Party party, Aim aim, long now)
		{
			this.party = party;
			this.aim = aim;
			since = now;
		}
	}

	private static final Map<String, Call> CALLS = new ConcurrentHashMap<>();
	private static final Map<String, Pack> PACKS = new ConcurrentHashMap<>();
	private static final Map<String, Long> REST = new ConcurrentHashMap<>();
	private static final Map<String, Long> ASKED = new ConcurrentHashMap<>();

	private AiFarmPack()
	{
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** The pack may go to the place. */
	static boolean ready(Aim aim, Crew c)
	{
		return (c.size() >= (aim.hard() ? MIN_HARD : aim.quest() > 0 ? MIN_QUEST : MIN)) && (!aim.hard() || (c.front() && c.healer())) && (!aim.spoilOnly() || c.spoiler());
	}

	/** The pack takes this one: there is room, and the last seats are kept for the roles it cannot go without. */
	static boolean takes(Aim aim, Crew c, boolean front, boolean healer, boolean spoiler)
	{
		if (c.size() >= MAX)
		{
			return false;
		}
		final boolean needFront = aim.hard() && !c.front();
		final boolean needHealer = aim.hard() && !c.healer();
		final boolean needSpoiler = aim.spoilOnly() && !c.spoiler();
		final int missing = (needFront ? 1 : 0) + (needHealer ? 1 : 0) + (needSpoiler ? 1 : 0);
		return ((MAX - c.size()) > missing) || (needFront && front) || (needHealer && healer) || (needSpoiler && spoiler);
	}

	static Circle circle(boolean needsItem, boolean needsPlace, boolean clanmate, int affinity)
	{
		return needsItem ? Circle.SAME_ITEM : needsPlace ? Circle.SAME_PLACE : clanmate ? Circle.CLAN : affinity >= AiFarmShare.FRIEND ? Circle.FRIEND : Circle.STRANGER;
	}

	/** How willingly the one asked comes, 0..1 ({@code social} - its character, 0..1). */
	static double chance(Circle circle, double social)
	{
		return switch (circle)
		{
			case SAME_ITEM -> 0.95;
			case SAME_PLACE -> 0.85;
			case CLAN -> 0.7;
			case FRIEND -> 0.6;
			case STRANGER -> 0.1 + (0.3 * social);
		};
	}

	/** The level fits: the monsters give the item to this one, and it is not too weak for them. */
	static boolean levelFits(int mobLevel, int level)
	{
		return AiFarm.fits(mobLevel, level) && (level >= (mobLevel - BELOW_MOBS));
	}

	/** Why the pack parts, or {@code null} - it goes on. */
	static String overWhy(long gatherMs, long huntMs, boolean hunts, boolean needed)
	{
		if (!hunts)
		{
			return gatherMs > CALL_MS ? "группа за вещью так и не собралась" : null;
		}
		return !needed ? "добыли, что хотели - расходимся" : huntMs > PACK_MS ? "полтора часа добывали вместе - хватит" : null;
	}

	/** The aim by the fitting rows of an item (AiFarm.verdict): the best row's place. {@code above} - the bot alone does not take them, or died there. */
	static Aim aim(int item, String name, List<AiData.FarmMob> fit, boolean above)
	{
		final AiData.FarmMob best = fit.get(0);
		final Set<Integer> mobs = new java.util.LinkedHashSet<>();
		boolean spoilOnly = true;
		int fat = 0;
		int level = 0;
		for (AiData.FarmMob m : fit)
		{
			if (m.zoneId() == best.zoneId())
			{
				fat += mobs.add(m.npcId()) && AiFatMobs.fat(m.npcId()) ? 1 : 0;
				spoilOnly &= m.spoil();
				level = Math.max(level, m.level());
			}
		}
		return new Aim(item, name, AiData.getZone(best.zoneId()), Set.copyOf(mobs), level, above || (fat >= (mobs.size() * FAT_SHARE)), spoilOnly);
	}

	// ---------------------------------------------------------------- the reasons to call (AiFarm)

	/** The second death of a session: the same place, with a group (owner quiz 30.12: "from the second try it asks for help"). */
	static void afterDeaths(AiFarm.Facts f, int item, String name, AiData.Zone zone, Set<Integer> mobs)
	{
		final List<AiData.FarmMob> rows = AiData.getFarmMobs(item).stream().filter(m -> (m.zoneId() == zone.id()) && mobs.contains(m.npcId())).toList();
		if (!rows.isEmpty())
		{
			call(f.bot(), aim(item, name, rows, true), "погиб там один", f.now());
		}
	}

	/** Nothing fits the lone bot: monsters up to {@value #ABOVE} levels higher, or a spoiler's item - with a group. */
	static void tooHard(AiFarm.Facts f, int item, String name, int mobCap)
	{
		if (!mayCall(f.bot(), f.now()) || !AiFarmSafe.mayFarm(f.level(), f.canSpoil().getAsBoolean()))
		{
			return; // ADR-1011: below 40 only a spoiler goes for the farm - the others call no group for it either.
		}
		final List<AiData.FarmMob> rows = AiFarm.ranked(AiData.getFarmMobs(item), f.level(), true, mobCap + ABOVE, AiFarm.huntCut(f.workLevel().getAsInt() + ABOVE, f.x(), f.y(), f.z(), f.adena(), f.excluded().get()));
		if (!rows.isEmpty())
		{
			call(f.bot(), aim(item, name, rows, rows.get(0).level() > mobCap), "одному мне этого не добыть", f.now());
		}
	}

	/** A session of its own begins: a sociable bot offers to go together, no death needed. */
	static void together(AiFarm.Facts f, int item, String name, List<AiData.FarmMob> fit)
	{
		if (mayCall(f.bot(), f.now()) && (Rnd.nextDouble() < (AiBuffs.socialOf(f.bot()) * TOGETHER)))
		{
			call(f.bot(), aim(item, name, fit, false), "вместе быстрее", f.now());
		}
	}

	private static boolean mayCall(AiBot bot, long now)
	{
		return !CALLS.containsKey(key(bot.getName())) && (REST.getOrDefault(key(bot.getName()), 0L) <= now);
	}

	// ---------------------------------------------------------------- the call

	/** AiFarm: the bot wants company for this item. A call of its own runs, it rests after the last one, a lab bot - nothing. */
	static void call(AiBot bot, Aim aim, String why, long now)
	{
		final String k = key(bot.getName());
		if ((aim.zone() == null) || !mayCall(bot, now) || outsider(bot))
		{
			return;
		}
		CALLS.put(k, new Call(aim, now));
		bot.event("group", "зову с собой добывать " + aim.name() + " (" + aim.zone().name() + "): " + why);
		log(bot, "CALL " + aim.name() + " (#" + aim.item() + ") zone #" + aim.zone().id() + " " + aim.zone().name() + ", mobs up to Lv " + aim.mobLevel() + (aim.hard() ? ", HARD" : "") + (aim.spoilOnly() ? ", spoil only" : "") + " - " + why);
	}

	static boolean calls(String bot)
	{
		return CALLS.containsKey(key(bot));
	}

	/** AiGroup.slowTick of a lone bot: asks companions. @return {@code true} - it joined up with somebody now */
	static boolean seek(AiBot bot, Player p, long now)
	{
		final String k = key(bot.getName());
		final Call c = CALLS.get(k);
		if (c == null)
		{
			return false;
		}
		if ((now - c.since()) > CALL_MS)
		{
			CALLS.remove(k);
			REST.put(k, now + AGAIN_MS);
			log(bot, "CALL over: nobody came for " + c.aim().name());
			return false;
		}
		if (bot.getGroup().stocksUp(p, now))
		{
			return false; // Consumables first; the call stays.
		}
		recruit(bot, p, c.aim(), now);
		return p.isInParty();
	}

	/** Asks up to {@value #ASK_MAX} bots, the most willing and the nearest first; the first that agrees joins. */
	private static void recruit(AiBot bot, Player p, Aim aim, long now)
	{
		ASKED.values().removeIf(at -> (now - at) >= ASK_AGAIN_MS);
		final Crew crew = crew(p);
		record Found(AiBot bot, Player player, Circle circle)
		{
		}
		final List<Found> found = new ArrayList<>();
		int invited = 0;
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player o = b.getPlayer();
			if ((o == null) || (b == bot) || !b.isSpawned() || ASKED.containsKey(pair(bot, b)) || (o.getKarma() > 0) || !levelFits(aim.mobLevel(), o.getLevel()) || !b.getGroup().freeForQuestPack(o) || o.isInParty() || outsider(b) || b.getQuest().professionFocus() || AiFarmAsk.holdsOrder(b.getName()))
			{
				continue;
			}
			final Map<Integer, Integer> lacks = b.getGoals().getWish().missing();
			final boolean item = aim.quest() > 0 ? AiRecipeQuest.takesPart(o, aim.quest()) : (lacks.getOrDefault(aim.item(), 0) > 0) || AiClanWork.needs(o, aim.item());
			if (!item && AiFarm.inSession(b.getName()))
			{
				continue; // On its own hunt for another item (ADR-1006): not called away.
			}
			if ((aim.quest() > 0) && !item)
			{
				if ((invited < ASK_MAX) && AiRecipeQuest.invite(bot, b, o, aim.quest(), chance(Circle.SAME_ITEM, 0)))
				{
					invited++;
					ASKED.put(pair(bot, b), now); // ADR-1010: takes the quest first, then it is asked again.
					continue;
				}
				if (!aim.hard())
				{
					continue; // The script gives nothing for one without the quest: only a hard place needs helpers.
				}
			}
			if (!takes(aim, crew, front(o), AiGroup.isHealer(o), AiSpoilRule.canSpoil(o)))
			{
				continue;
			}
			found.add(new Found(b, o, circle(item, needsPlace(lacks, aim), sameClan(p, o), b.getPersona().affinity(bot.getName()))));
		}
		found.sort(Comparator.comparing(Found::circle).thenComparingDouble(f -> p.calculateDistance2D(f.player())));
		for (Found f : found.subList(0, Math.min(ASK_MAX, found.size())))
		{
			ASKED.put(pair(bot, f.bot()), now);
			final int eta = AiBuffs.etaSeconds(f.player(), p.getX(), p.getY(), p.getZ(), f.bot().escapeArrival());
			if ((eta < 0) || (eta > AiGroup.JOIN_ETA_MAX_S) || (Rnd.nextDouble() > chance(f.circle(), AiBuffs.socialOf(f.bot()))) || !f.bot().getGroup().packReady(f.player(), now))
			{
				continue;
			}
			if (f.bot().getGroup().joinFarmPack(f.player(), bot, p, now, f.circle(), aim))
			{
				return;
			}
		}
	}

	/** AiGroup, under its lock: the party is made - both are of the pack. */
	static void joined(AiBot caller, Player cp, AiBot mate, long now)
	{
		final Call c = CALLS.remove(key(caller.getName()));
		CALLS.remove(key(mate.getName()));
		final Pack old = pack(cp);
		if ((old == null) && (c == null))
		{
			return;
		}
		final Pack pack = old != null ? old : new Pack(cp.getParty(), c.aim(), now);
		PACKS.put(key(caller.getName()), pack);
		PACKS.put(key(mate.getName()), pack);
		log(caller, "PACK " + pack.aim.name() + ": " + mate.getName() + " came, " + cp.getParty().getMemberCount() + " in the party");
	}

	/** A caller, or the leader of a pack that still gathers: somebody may join it. */
	static boolean open(AiBot caller, Player cp)
	{
		if (!cp.isInParty())
		{
			return CALLS.containsKey(key(caller.getName()));
		}
		final Pack pack = pack(cp);
		return (pack != null) && (pack.party.getLeader() == cp) && (pack.party.getMemberCount() < MAX);
	}

	// ---------------------------------------------------------------- the pack

	private static Pack pack(Player p)
	{
		final Pack pack = p == null ? null : PACKS.get(key(p.getName()));
		return (pack != null) && p.isInParty() && (p.getParty() == pack.party) ? pack : null;
	}

	static boolean inPack(Player p)
	{
		return pack(p) != null;
	}

	/** AiHunt.farmZone: the place the pack's leader hunts at, {@code null} - no pack, a member, the pack still gathers. */
	static Place place(Player p, Set<Integer> excluded)
	{
		final Pack pack = pack(p);
		if ((pack == null) || (pack.huntSince == 0) || (pack.over != null) || (pack.party.getLeader() != p))
		{
			return null;
		}
		if (excluded.contains(pack.aim.zone().id()))
		{
			pack.over = "до места не дойти - расходимся";
			return null;
		}
		return new Place(pack.aim.zone(), pack.aim.mobs());
	}

	/** AiGroup.contract of a member. @return why it leaves, {@code null} - it stays */
	static String packTick(AiBot bot, Player p, long now)
	{
		final Pack pack = pack(p);
		if (pack == null)
		{
			return null;
		}
		if (pack.over != null)
		{
			return pack.over;
		}
		final Crew crew = crew(p);
		final boolean ready = ready(pack.aim, crew);
		if ((pack.party.getLeader() == p) && (pack.huntSince == 0))
		{
			if (ready)
			{
				pack.huntSince = now;
				log(bot, "PACK goes for " + pack.aim.name() + ": " + crew);
			}
		}
		if ((pack.party.getLeader() == p) && (crew.size() < MAX) && (!ready || ((now - pack.since) < CALL_MS)))
		{
			recruit(bot, p, pack.aim, now);
		}
		final String over = overWhy(now - pack.since, pack.huntSince == 0 ? 0 : now - pack.huntSince, pack.huntSince != 0, needed(pack));
		if (over != null)
		{
			pack.over = over;
			log(bot, "PACK over: " + over);
		}
		return over;
	}

	static boolean wasInPack(AiBot bot)
	{
		return PACKS.containsKey(key(bot.getName()));
	}

	static void left(AiBot bot)
	{
		if (PACKS.remove(key(bot.getName())) != null)
		{
			REST.put(key(bot.getName()), System.currentTimeMillis() + AGAIN_MS);
		}
	}

	static void forget(AiBot bot)
	{
		CALLS.remove(key(bot.getName()));
		PACKS.remove(key(bot.getName()));
		REST.remove(key(bot.getName()));
	}

	/** Somebody of the pack still lacks the item or another thing of these monsters - for its own goal or for its clan's task. */
	private static boolean needed(Pack pack)
	{
		for (Player m : new ArrayList<>(pack.party.getMembers()))
		{
			final AiBot b = AiBotManager.getInstance().getBot(m.getName());
			if (b == null)
			{
				continue;
			}
			final Map<Integer, Integer> lacks = b.getGoals().getWish().missing();
			if ((pack.aim.quest() > 0) ? AiRecipeQuest.takesPart(m, pack.aim.quest()) : (lacks.getOrDefault(pack.aim.item(), 0) > 0) || needsPlace(lacks, pack.aim) || AiClanWork.needs(m, pack.aim.item()))
			{
				return true;
			}
		}
		return false;
	}

	/** One of the lacking items comes from the monsters of the aim. */
	static boolean needsPlace(Map<Integer, Integer> lacks, Aim aim)
	{
		for (Map.Entry<Integer, Integer> e : lacks.entrySet())
		{
			if ((e.getValue() > 0) && AiData.getFarmMobs(e.getKey()).stream().anyMatch(m -> (m.zoneId() == aim.zone().id()) && aim.mobs().contains(m.npcId())))
			{
				return true;
			}
		}
		return false;
	}

	private static Crew crew(Player p)
	{
		final List<Player> members = p.isInParty() ? new ArrayList<>(p.getParty().getMembers()) : List.of(p);
		return new Crew(members.size(), members.stream().anyMatch(AiFarmPack::front), members.stream().anyMatch(AiGroup::isHealer), members.stream().anyMatch(AiSpoilRule::canSpoil));
	}

	/** A knight or the Destroyer line (the owner: "with tanks and destroyers and a couple of healers"). */
	private static boolean front(Player p)
	{
		return AiClanNeeds.rankOf(p) == AiClanNeeds.RANK_FRONT;
	}

	static boolean sameClan(Player a, Player b)
	{
		return (a.getClanId() > 0) && (a.getClanId() == b.getClanId());
	}

	private static boolean outsider(AiBot b)
	{
		return AiQuestMates.outsider(b);
	}

	private static String key(String name)
	{
		return name.toLowerCase();
	}

	private static String pair(AiBot caller, AiBot asked)
	{
		return key(caller.getName()) + '>' + key(asked.getName());
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "FARM", "FARM PACK " + text);
		}
	}
}
