/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (clans, user quizzes 18.11): the clans of the bots - their state (character, officers, merits, discontent, the treasury's
 * goal, loans, the log), the clans growing by themselves, the leaders' decisions, votes, coups and splits. No Mobius core API here -
 * the hands are AiClanCore.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Clans of the living world (ARCHITECTURE 18zc, docs/clans_spec_2026-11-18.md).
 * <ul>
 * <li><b>Growth</b> - 4-6 clans found themselves: a clanless bot with a leader's character (sociable, brave, honest or ambitious) founds
 * one when there are fewer than 4 or many bots are alone; clanless bots join by character (the clan's nature and its leader, friends
 * and kin, enemies, power and wealth), 20-30 % stay alone. A clan without members dissolves; two tiny ones merge.</li>
 * <li><b>Leader</b> - the clan's nature ({@link Style}) is its leader's character. Every saving has a goal: the next clan level, the next
 * clan skill (its egg from the bots' GM shop, 500 000), mana potions for the Bishops, a members' gear fund, a war chest, a hall. When
 * the treasury holds the goal the leader goes to town (AiTrip CLAN steps: clan warehouse, GM shop, village master).</li>
 * <li><b>Officers</b> - at least 2; merits (help, revenge, gifts, raids, sieges) promote, the leader chooses. Votes of the leader and the
 * officers (one vote each, a tie - the leader decides). Discontent with a bad leader grows: a demand to step down, else a split.</li>
 * </ul>
 * Saved to {@code data\aibots\clans.json}.
 */
final class AiClan
{
	private static final Logger LOGGER = Logger.getLogger(AiClan.class.getName());
	private static final Path FILE = Path.of("data", "aibots", "clans.json");

	/** The clan's nature - its leader's character (user 17.11 / 18.11). */
	enum Style
	{
		CRUEL,
		WAR,
		GREED,
		HONOR,
		KIND
	}

	static final int MIN_CLANS = 4;
	/**
	 * Founders and members: clan creation needs level 10 (ClanTable); bots below 20 are too young to lead. ADR-0087 (owner quiz 19.12,
	 * round 5: "a clan from the first profession"): from this level a bot without a clan joins one or founds its own.
	 */
	static final int FOUND_LEVEL = 20;
	static final int JOIN_LEVEL = 10;
	/**
	 * Share of bots that stay without a clan. ADR-0087 (owner quiz 19.12, round 5): about 10 % and as many clans as the bots need
	 * (was: 20-30 % and 6 clans at most - user 17.11; a world of 500 bots had 120 seats).
	 */
	static final double ALONE_MIN = 0.10;
	static final double ALONE_MAX = 0.15;
	/** ADR-0087: a founder is somebody of this leadership; when nobody is and there is no free seat - the best of those who seek. */
	static final double FOUNDER_LEADERSHIP = 0.55;
	/** ADR-0087: so many seekers without a seat make one more clan in the same tick (a wave of bots reaching level 20 together). */
	static final int FOUND_PER_SEEKERS = 20;
	/** ADR-0087: join requests a tick - 3, and one more for every so many bots of the world. */
	static final int JOIN_ASKS = 3;
	static final int JOIN_ASKS_PER_BOTS = 30;
	static final long TICK_MS = 30_000;
	static final long LEADER_GAP_MS = 120_000;
	static final long FOUND_GAP_MS = 180_000;
	static final long JOIN_GAP_MS = 60_000;
	static final long OFFICER_GAP_MS = 300_000;
	static final long COUP_GAP_MS = 600_000;
	/** Bot-only GM shop prices (user 18.11): every clan item 500 000, a Mana Potion for a Bishop 20 000 (Core 27.11f: 3 000, AiBrain). */
	static final int ITEM_PRICE = 500_000;
	static final int MANA_PRICE = AiBrain.MANA_PRICE;
	static final int MANA_STOCK = 30;
	/** Discontent of an officer (0-100) at which the officers demand a new leader. */
	static final int COUP_AT = 60;
	static final int LOG_MAX = 80;
	static final int CHAT_MAX = 14;
	private static final Random RND = new Random();

	/** A running vote of the leader and the officers. */
	static final class Vote
	{
		final String topic;
		final String kind;
		final long deadline;
		final Map<String, Boolean> votes = new LinkedHashMap<>();
		final Function<String, Boolean> botVote;
		final Consumer<Boolean> done;
		final List<String> voters;

		Vote(String topic, String kind, long deadline, List<String> voters, Function<String, Boolean> botVote, Consumer<Boolean> done)
		{
			this.topic = topic;
			this.kind = kind;
			this.deadline = deadline;
			this.voters = voters;
			this.botVote = botVote;
			this.done = done;
		}
	}

	/** What the bot leader does in town for the clan (AiTrip CLAN_WH / CLAN_SHOP / CLAN_MASTER). */
	static final class Errand
	{
		final String why;
		final long created = System.currentTimeMillis();
		/** Adena out of the clan warehouse. */
		long withdraw;
		/** item id -> count bought in the GM shop (bots only), unit price in {@link #prices}. */
		final Map<Integer, Integer> buy = new LinkedHashMap<>();
		final Map<Integer, Integer> prices = new HashMap<>();
		boolean levelUp;
		boolean learn;
		/** Items bought for others (mana potions) go back into the clan warehouse. */
		boolean depositBought;
		boolean withdrawn;
		boolean bought;

		Errand(String why)
		{
			this.why = why;
		}
	}

	/** One clan (bot-led or with bots in it). Guarded by itself. */
	static final class State
	{
		final int id;
		String name = "";
		String motto = "";
		Style style = Style.HONOR;
		String founder = "";
		long founded;
		final Set<String> officers = new LinkedHashSet<>();
		final Map<String, Integer> merit = new HashMap<>();
		final Map<String, Integer> discontent = new HashMap<>();
		final Map<String, Long> given = new HashMap<>();
		final Map<String, Long> joined = new HashMap<>();
		/** Adena a member owes the treasury (a loan for gear). */
		final Map<String, Long> loans = new HashMap<>();
		/** Gear put in the clan warehouse: object id -> {owner ("" = the clan's), borrower ("" = in the warehouse)}. */
		final Map<Integer, String[]> lent = new HashMap<>();
		String goal = "";
		long goalCost;
		long goalSince;
		String goalWhy = "";
		final Deque<String> log = new ArrayDeque<>();
		final Deque<String> chat = new ArrayDeque<>();
		/** Free-form data of the clan stages (wars, alliance, raids, hall, siege): key -> value, saved with the clan. */
		final Map<String, String> data = new ConcurrentHashMap<>();
		transient long lastLeader;
		transient long lastOfficers;
		transient long lastCoup;
		transient long lastChat;
		transient long lastSpend = System.currentTimeMillis();
		transient Vote vote;
		transient Errand errand;
		transient boolean dirty;

		State(int id)
		{
			this.id = id;
		}

		Clan clan()
		{
			return AiClanCore.clan(id);
		}

		synchronized void log(String text)
		{
			log.addLast(AiChronicle.cut(text, 220));
			LOGGER.info("AiClan [" + name + "]: " + text); // Core 18.11c: every clan event also in the java log (check after a run).
			while (log.size() > LOG_MAX)
			{
				log.removeFirst();
			}
			dirty = true;
		}

		synchronized void chat(String who, String text)
		{
			chat.addLast(who + ": " + AiChronicle.cut(text, 200));
			while (chat.size() > CHAT_MAX)
			{
				chat.removeFirst();
			}
		}

		synchronized List<String> chatLines()
		{
			return new ArrayList<>(chat);
		}

		synchronized int merit(String name)
		{
			return merit.getOrDefault(name, 0);
		}

		synchronized boolean isOfficer(String name)
		{
			return officers.contains(name);
		}

		long num(String key, long def)
		{
			try
			{
				final String v = data.get(key);
				return v == null ? def : Long.parseLong(v);
			}
			catch (NumberFormatException e)
			{
				return def;
			}
		}

		void set(String key, long value)
		{
			data.put(key, Long.toString(value));
			dirty = true;
		}
	}

	private static final Map<Integer, State> STATES = new ConcurrentHashMap<>();
	private static volatile boolean _started;
	private static long _lastFound;
	private static long _lastJoin;
	private static long _lastSave;

	private AiClan()
	{
	}

	// ---------------------------------------------------------------- start, tick

	static synchronized void init()
	{
		if (_started)
		{
			return;
		}
		_started = true;
		try
		{
			AiClanCore.dissolveEmpty(Set.of()); // ADR-0087 (owner quiz 19.12, round 5): the clans of the worlds before, left without a character.
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiClan: the empty clans were not dissolved", e);
		}
		load();
		ThreadPool.scheduleAtFixedRate(() ->
		{
			try
			{
				tick();
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiClan: tick failed", e);
			}
		}, 90_000, TICK_MS);
		LOGGER.info("AiClan: " + STATES.size() + " clan(s) known, tick every " + (TICK_MS / 1000) + " s.");
	}

	private static void tick()
	{
		final long now = System.currentTimeMillis();
		sync();
		for (State s : STATES.values())
		{
			final Clan clan = s.clan();
			if (clan == null)
			{
				continue;
			}
			voteTick(s, now);
			if ((now - s.lastLeader) > LEADER_GAP_MS)
			{
				s.lastLeader = now + RND.nextInt(20_000);
				leaderTick(s, clan, now);
			}
			if ((now - s.lastOfficers) > OFFICER_GAP_MS)
			{
				s.lastOfficers = now + RND.nextInt(30_000);
				officersTick(s, clan);
				AiClanLife.titles(s, clan);
				crestTick(s, clan);
			}
			if ((now - s.lastCoup) > COUP_GAP_MS)
			{
				s.lastCoup = now + RND.nextInt(60_000);
				discontentTick(s, clan, now);
			}
			AiClanTalk.idle(s, clan, now);
		}
		if ((now - _lastFound) > FOUND_GAP_MS)
		{
			_lastFound = now;
			foundTick();
			mergeTick();
			crestReferenceTick(); // Core 18.11d: a crest set by a live clan teaches the client's format.
		}
		if ((now - _lastJoin) > JOIN_GAP_MS)
		{
			_lastJoin = now;
			joinTick();
		}
		AiClanRecruit.tick(now);
		AiClanWar.tick(now);
		AiRaid.tick(now);
		AiClanHall.tick(now);
		AiSiege.tick(now);
		AiClanBoard.pvpTick(now);
		if ((now - _lastSave) > 120_000)
		{
			_lastSave = now;
			saveIfDirty();
		}
	}

	/** A state for every clan with a bot in it; gone clans forgotten. */
	private static void sync()
	{
		final Set<Integer> alive = new LinkedHashSet<>();
		for (Clan clan : AiClanCore.clans()) // Core 26.11c: not the craft lab's clan - no state, so none of the clans' life touches it.
		{
			boolean hasBot = false;
			for (String m : AiClanCore.members(clan))
			{
				if (bot(m) != null)
				{
					hasBot = true;
					break;
				}
			}
			if (!hasBot)
			{
				continue;
			}
			alive.add(clan.getId());
			final State s = STATES.computeIfAbsent(clan.getId(), State::new);
			if (!clan.getName().equals(s.name))
			{
				if (s.name.isEmpty())
				{
					adopt(s, clan);
				}
				s.name = clan.getName();
				s.dirty = true;
			}
		}
		STATES.keySet().removeIf(id -> (!alive.contains(id) && (AiClanCore.clan(id) == null)) || AiCraftLab.isLabClan(id));
	}

	/** A clan the bots did not found (the player's, or older): nature from its leader, a motto, officers chosen later. */
	private static void adopt(State s, Clan clan)
	{
		final AiBot lb = bot(AiClanCore.leaderName(clan));
		s.style = lb == null ? Style.HONOR : styleOf(lb.getPersona().traits());
		s.motto = lb == null ? "" : AiClanNames.motto(s.style, RND);
		s.founder = AiClanCore.leaderName(clan);
		s.founded = System.currentTimeMillis();
		s.log("клан " + clan.getName() + " теперь знают боты (глава " + s.founder + ")");
	}

	// ---------------------------------------------------------------- lookup helpers

	static AiBot bot(String name)
	{
		return name == null ? null : AiBotManager.getInstance().getBot(name);
	}

	static State state(int clanId)
	{
		return clanId <= 0 ? null : STATES.get(clanId);
	}

	/** The state of a clan, created at once (a player's clan a bot just joined). */
	static State ensure(Clan clan)
	{
		if ((clan == null) || AiCraftLab.isLabClan(clan.getId()))
		{
			return null; // Core 26.11c: the craft lab's clan stays out of the clans' life.
		}
		final State s = STATES.computeIfAbsent(clan.getId(), State::new);
		if (s.name.isEmpty())
		{
			adopt(s, clan);
			s.name = clan.getName();
		}
		return s;
	}

	static State stateOf(Player p)
	{
		return p == null ? null : state(p.getClanId());
	}

	static State stateOf(String name)
	{
		final AiBot b = bot(name);
		return (b == null) || (b.getPlayer() == null) ? null : stateOf(b.getPlayer());
	}

	static List<State> states()
	{
		return new ArrayList<>(STATES.values());
	}

	static boolean botLed(Clan clan)
	{
		return (clan != null) && (bot(AiClanCore.leaderName(clan)) != null);
	}

	static boolean isLeader(State s, String name)
	{
		final Clan clan = s == null ? null : s.clan();
		return (clan != null) && AiClanCore.leaderName(clan).equalsIgnoreCase(name);
	}

	/** Leader or officer - may invite, expel (members), call raids and hunts. */
	static boolean isChief(State s, String name)
	{
		return isLeader(s, name) || ((s != null) && s.isOfficer(name));
	}

	/** ADR-0058 (owner quiz 13.12): may this member be an officer or the leader (an academy pupil - never). */
	static boolean mayLead(Clan clan, String name)
	{
		return !AiClanCore.isAcademy(clan, name);
	}

	/**
	 * Bots of the clan, spawned - the full members. ADR-0058 (owner quiz 13.12): the academy pupils are not here - they carry none of
	 * the clan's duties (raids, sieges, wars, errands, votes); the chat and the help take {@link #everyBot}.
	 */
	static List<AiBot> bots(Clan clan)
	{
		return bots(clan, false);
	}

	/** ADR-0058 (owner quiz 13.12): bots of the clan, spawned, the academy pupils with them - who talks in the clan chat and gets help. */
	static List<AiBot> everyBot(Clan clan)
	{
		return bots(clan, true);
	}

	private static List<AiBot> bots(Clan clan, boolean withAcademy)
	{
		final List<AiBot> list = new ArrayList<>();
		for (String m : AiClanCore.members(clan, withAcademy))
		{
			final AiBot b = bot(m);
			if ((b != null) && b.isSpawned() && (b.getPlayer() != null))
			{
				list.add(b);
			}
		}
		return list;
	}

	static Style styleOf(AiPersona.Traits t)
	{
		if ((t.aggression() >= 0.62) && (t.honor() < 0.45))
		{
			return Style.CRUEL;
		}
		if ((t.aggression() >= 0.55) && (t.bravery() >= 0.55))
		{
			return Style.WAR;
		}
		if ((t.greed() >= 0.6) && (t.greed() > t.honor()))
		{
			return Style.GREED;
		}
		if (t.honor() >= 0.58)
		{
			return Style.HONOR;
		}
		return t.sociability() >= 0.5 ? Style.KIND : (t.greed() > t.honor() ? Style.GREED : Style.HONOR);
	}

	static String styleWord(Style s)
	{
		return switch (s)
		{
			case CRUEL -> "жестокий";
			case WAR -> "воинственный";
			case GREED -> "торгашеский";
			case HONOR -> "честный";
			case KIND -> "дружный";
		};
	}

	/** Titles the clan code gives (anything else over a bot's head is left alone). */
	static boolean isClanTitle(String title)
	{
		return AiClanNames.TITLES.contains(title);
	}

	// ---------------------------------------------------------------- growth: founding, joining, merging

	private static void foundTick()
	{
		final List<AiBot> all = AiBotManager.getInstance().getBots();
		if (all.size() < 8)
		{
			return;
		}
		int clanless = 0;
		final List<AiBot> candidates = new ArrayList<>();
		for (AiBot b : all)
		{
			final Player p = b.getPlayer();
			if ((p == null) || !b.isSpawned())
			{
				continue;
			}
			if (p.getClan() == null)
			{
				clanless++;
				// Companion (09.12, owner quiz): on service she founds no clan. ADR-0059: a bot of a lab is cut off from the living.
				if ((p.getLevel() >= FOUND_LEVEL) && !p.isDead() && !AiCompanion.serving(b) && !AiCraftLab.isLab(b.getName()) && !AiQuestLab.is(b.getName()))
				{
					candidates.add(b);
				}
			}
		}
		// ADR-0087 (owner quiz 19.12, round 5): as many clans as the bots need - a new one when the clans that are have no seat for
		// those who seek (was: 6 clans at most).
		int clans = 0;
		int seats = 0;
		for (State s : STATES.values())
		{
			final Clan clan = s.clan();
			if (botLed(clan))
			{
				clans++;
				seats += Math.max(0, AiClanCore.maxMembers(clan) - clan.getSubPledgeMembersCount(0));
			}
		}
		final int seekers = seekers(candidates.size(), clanless, all.size());
		int toFound = Math.min(candidates.size(), foundNow(clans, seekers, seats));
		if (toFound <= 0)
		{
			return;
		}
		candidates.sort(Comparator.comparingDouble(AiClan::leadership).reversed());
		for (AiBot founder : candidates)
		{
			// A born leader first; nobody is and no seat anywhere - the best of those who seek founds (somebody has to).
			if ((toFound <= 0) || ((leadership(founder) < FOUNDER_LEADERSHIP) && (seats > 0)))
			{
				break;
			}
			if (found(founder) != null)
			{
				toFound--;
			}
		}
	}

	/**
	 * ADR-0087 (pure): the bots that should be in a clan and are not - those with the first profession ({@code grown}: clanless, level
	 * {@link #FOUND_LEVEL}+), less the {@link #ALONE_MIN} share of the world that stays alone.
	 */
	static int seekers(int grown, int clanless, int bots)
	{
		return Math.max(0, Math.min(grown, clanless - (int) Math.round(bots * ALONE_MIN)));
	}

	/**
	 * ADR-0087 (pure): the clans to found in this tick - none while the seats are enough; else one, and one more for every
	 * {@link #FOUND_PER_SEEKERS} seekers without a seat. Below {@link #MIN_CLANS} clans a seeker is enough.
	 */
	static int foundNow(int clans, int seekers, int seats)
	{
		if ((seekers <= 0) || ((clans >= MIN_CLANS) && (seats >= seekers)))
		{
			return 0;
		}
		return 1 + (Math.max(0, seekers - seats) / FOUND_PER_SEEKERS);
	}

	/**
	 * ADR-0087 (pure): how good a clan must be for the bot to ask (AiClan.fit). With the first profession - any clan with a seat
	 * (owner quiz 19.12, round 5: "every bot joins a clan or founds its own"); younger - by character, as before.
	 */
	static double joinNeed(boolean profession, double loner, double alone)
	{
		return profession ? -Double.MAX_VALUE : 0.45 + (loner * 0.35) + (alone < ALONE_MAX ? 0.15 : 0);
	}

	/** ADR-0087 (pure): join requests in one tick of a world of {@code bots}. */
	static int joinAsks(int bots)
	{
		return JOIN_ASKS + (Math.max(0, bots) / JOIN_ASKS_PER_BOTS);
	}

	/** A leader's character: sociable, brave, honest or ambitious, experienced. */
	static double leadership(AiBot b)
	{
		final AiPersona.Traits t = b.getPersona().traits();
		final Player p = b.getPlayer();
		return (t.sociability() * 0.35) + (t.bravery() * 0.25) + (Math.max(t.honor(), t.aggression()) * 0.25) + (p == null ? 0 : Math.min(0.25, p.getLevel() / 300.0)) + (t.curiosity() * 0.05);
	}

	static Clan found(AiBot founder)
	{
		final Player p = founder.getPlayer();
		if ((p == null) || (p.getClan() != null))
		{
			return null;
		}
		final Style style = styleOf(founder.getPersona().traits());
		String name = "";
		for (int i = 0; i < 20; i++)
		{
			final String n = AiClanNames.name(style, founder.getPersona().race(), RND);
			if (!AiClanCore.exists(n))
			{
				name = n;
				break;
			}
		}
		if (name.isEmpty())
		{
			return null;
		}
		final Clan clan = AiClanCore.create(p, name);
		if (clan == null)
		{
			return null;
		}
		final State s = STATES.computeIfAbsent(clan.getId(), State::new);
		s.name = name;
		s.style = style;
		s.motto = AiClanNames.motto(style, RND);
		s.founder = founder.getName();
		s.founded = System.currentTimeMillis();
		s.joined.put(founder.getName(), s.founded);
		s.log(founder.getName() + " основал" + founder.getPersona().g("", "а") + " клан " + name + " (" + styleWord(style) + "), девиз: «" + s.motto + "»");
		s.dirty = true;
		founder.event("clan", "основал" + founder.getPersona().g("", "а") + " клан " + name);
		founder.getPersona().remember("основал" + founder.getPersona().g("", "а") + " клан " + name + " с девизом «" + s.motto + "»", null);
		AiChronicle.note(founder.getName(), founder.getName() + " основал" + founder.getPersona().g("", "а") + " клан " + name + " под девизом «" + s.motto + "»", 3);
		AiClanCore.title(p, "Leader");
		AiClanTalk.shoutFounding(founder, s);
		AiClanCore.announce("Основан новый клан " + name + ". Глава — " + founder.getName() + ". Девиз: «" + s.motto + "»");
		return clan;
	}

	private static void joinTick()
	{
		final List<AiBot> all = new ArrayList<>(AiBotManager.getInstance().getBots());
		if (all.isEmpty() || STATES.isEmpty())
		{
			return;
		}
		final long clanless = all.stream().filter(b -> (b.getPlayer() != null) && (b.getPlayer().getClan() == null)).count();
		final double alone = clanless / (double) all.size();
		java.util.Collections.shuffle(all, RND);
		int asked = 0;
		final int asks = joinAsks(all.size());
		for (AiBot b : all)
		{
			final Player p = b.getPlayer();
			if ((p == null) || !b.isSpawned() || (p.getClan() != null) || (p.getLevel() < JOIN_LEVEL) || p.isDead() || (asked >= asks) || AiCompanion.serving(b) || AiCraftLab.isLab(b.getName()) || AiQuestLab.is(b.getName()))
			{
				continue; // Companion (09.12, owner quiz): on service she joins no clan. ADR-0059: nor a bot of a lab.
			}
			if (alone <= ALONE_MIN)
			{
				break; // Enough loners already stay alone (ADR-0087: about 10 %; was 20-30 %).
			}
			// ADR-0087: with the first profession - any clan with a seat; younger - by character.
			final double need = joinNeed(p.getLevel() >= FOUND_LEVEL, loner(b), alone);
			State best = null;
			double bestScore = Math.min(0, need);
			for (State s : STATES.values())
			{
				final Clan clan = s.clan();
				// ADR-0087 (19.12: the empty clans of the worlds before took the requests): a clan nobody answers in is no clan to ask.
				if ((clan == null) || (clan.getSubPledgeMembersCount(0) >= AiClanCore.maxMembers(clan)) || !AiClanRecruit.openTo(s, b.getName()) || !AiClanRecruit.answerable(s, clan))
				{
					continue;
				}
				final double score = fit(b, s, clan);
				if (score > bestScore)
				{
					bestScore = score;
					best = s;
				}
			}
			if ((best == null) || (bestScore < need))
			{
				continue;
			}
			asked++;
			AiClanRecruit.askToJoin(b, best, bestScore);
		}
	}

	/** 0..1: how much the bot keeps to itself (sociability low, greed and pride high). */
	static double loner(AiBot b)
	{
		final AiPersona.Traits t = b.getPersona().traits();
		return Math.max(0, Math.min(1, (0.6 - t.sociability()) + (t.greed() * 0.2) + (t.curiosity() * 0.1)));
	}

	/**
	 * How much the bot wants to be in this clan (user 18.11: "a mix, everything by the bot's character"): the clan's nature and its
	 * leader, friends / kin / enemies inside, power and wealth (the greedy look at gifts and the treasury), people of its blood.
	 */
	static double fit(AiBot b, State s, Clan clan)
	{
		final AiPersona me = b.getPersona();
		final AiPersona.Traits t = me.traits();
		double score = switch (s.style)
		{
			case CRUEL -> (t.aggression() * 0.5) + ((1 - t.honor()) * 0.3);
			case WAR -> (t.aggression() * 0.35) + (t.bravery() * 0.35);
			case GREED -> t.greed() * 0.6;
			case HONOR -> t.honor() * 0.6;
			case KIND -> (t.sociability() * 0.4) + ((1 - t.aggression()) * 0.25);
		};
		final String leader = AiClanCore.leaderName(clan);
		score += Math.max(-0.4, Math.min(0.3, me.affinity(leader) / 150.0));
		int same = 0;
		int members = 0;
		for (String m : AiClanCore.members(clan))
		{
			members++;
			final AiBot mb = bot(m);
			if ((mb != null) && mb.getPersona().race().equals(me.race()))
			{
				same++;
			}
			final int a = me.affinity(m);
			if (a >= 25)
			{
				score += 0.08 + (a / 1000.0);
			}
			else if (a <= -40)
			{
				score -= 0.25;
			}
			if (isKin(me, m))
			{
				score += 0.35;
			}
		}
		score += members == 0 ? 0 : (same / (double) members) * 0.15;
		final double power = (clan.getLevel() * 0.04) + (AiClanCore.skillCount(clan) * 0.01) + (clan.getCastleId() > 0 ? 0.2 : 0) + Math.min(0.15, AiClanCore.treasury(clan) / 30_000_000.0);
		score += power * (0.6 + t.greed());
		score -= (members >= 20 ? 0.05 : 0);
		return score;
	}

	static boolean isKin(AiPersona me, String other)
	{
		final AiDossier d = me.dossier();
		return (d != null) && d.kin().stream().anyMatch(k -> k.name().equalsIgnoreCase(other));
	}

	/** Two tiny bot clans (2 members or fewer each) merge into the stronger; a clan of the leader alone for 6 h dissolves. */
	private static void mergeTick()
	{
		final long now = System.currentTimeMillis();
		for (State s : STATES.values())
		{
			final Clan clan = s.clan();
			if ((clan == null) || !botLed(clan))
			{
				continue;
			}
			final int n = clan.getMembersCount();
			if ((n <= 1) && ((now - s.founded) > 6 * 3_600_000L))
			{
				final AiBot lb = bot(AiClanCore.leaderName(clan));
				s.log("клан распущен: за 6 часов никто не вступил");
				if (lb != null)
				{
					lb.event("clan", "распустил" + lb.getPersona().g("", "а") + " клан " + clan.getName() + " - никто не пришёл");
				}
				AiChronicle.note(AiClanCore.leaderName(clan), "клан " + clan.getName() + " распался, так и не собрав людей", 1);
				AiClanCore.dissolve(clan);
				STATES.remove(s.id);
				return;
			}
		}
	}

	// ---------------------------------------------------------------- the leader: goals and errands

	private static void leaderTick(State s, Clan clan, long now)
	{
		final AiBot lb = bot(AiClanCore.leaderName(clan));
		if (lb == null)
		{
			return; // The player leads - his commands set the goals (AiClanTalk).
		}
		if (s.style != styleOf(lb.getPersona().traits()) && !lb.getName().equals(s.founder))
		{
			s.style = styleOf(lb.getPersona().traits());
		}
		final long treasury = AiClanCore.treasury(clan);
		if (s.goal.isEmpty() || goalDone(s, clan))
		{
			chooseGoal(s, clan, lb, treasury);
		}
		else if (siegeAmbition(s, clan, lb))
		{
			s.goal = ""; // Core 26.11 (user quiz 26.11 #4): a clan strong enough for the sieges drops its saving for the level 5.
			s.log("клан достаточно силён для осад - казна копит на уровень клана");
			chooseGoal(s, clan, lb, treasury);
		}
		if (!s.goal.isEmpty() && (s.errand == null) && (treasury >= s.goalCost))
		{
			s.errand = errand(s, clan, lb);
			if (s.errand != null)
			{
				s.log("в казне " + fmt(treasury) + " — глава идёт: " + s.errand.why);
				lb.event("clan", "казна собрала на цель: " + s.errand.why);
			}
		}
		if ((s.errand != null) && ((now - s.errand.created) > 6 * 3_600_000L))
		{
			s.errand = null; // Never done in 6 h - planned again.
		}
		// Rank 5+ without an item: the clan level costs reputation and members - the leader raises it when he can (any trip).
		if ((clan.getLevel() >= 5) && (clan.getLevel() < 8) && (s.errand == null) && (clan.getReputationScore() >= AiClanCore.levelRep(clan.getLevel())) && (clan.getMembersCount() >= AiClanCore.levelMembers(clan.getLevel())))
		{
			s.errand = new Errand("поднять клан до " + (clan.getLevel() + 1) + " уровня (репутация и люди есть)");
			s.errand.levelUp = true;
		}
		// Core 18.11d (user quiz 18.11 #2): the leader's own supplies - 500+ Gemstone C for the siege headquarters (free in the bot
		// shop, never sold), a Strategy Guide for a command channel of several squads (the bot shop at its reference price).
		if (AiGmShop.open() && (s.errand == null) && ((now - s.num("supplyAt", 0)) > 1_800_000L)) // 14.12: no GM shop - no errand to it.
		{
			s.set("supplyAt", now);
			final Player lp = lb.getPlayer();
			final long gems = lp.getInventory().getInventoryItemCount(AiBrain.GEMSTONE_C, -1);
			final boolean wantGems = (clan.getLevel() >= 4) && (gems < 500);
			final boolean wantGuide = (bots(clan).size() >= 14) && (lp.getSkillLevel(AiRaid.CLAN_IMPERIUM) <= 0) && (lp.getInventory().getItemByItemId(AiRaid.STRATEGY_GUIDE) == null);
			if (wantGems || wantGuide)
			{
				final Errand e = new Errand((wantGems ? "камни для штаба осады (" + (500 - gems) + " по " + AiSupply.price(AiBrain.GEMSTONE_C) + ")" : "") + (wantGems && wantGuide ? " и " : "") + (wantGuide ? "Strategy Guide для командного канала" : ""));
				if (wantGems)
				{
					e.buy.put(AiBrain.GEMSTONE_C, (int) (500 - gems));
					e.prices.put(AiBrain.GEMSTONE_C, AiSupply.price(AiBrain.GEMSTONE_C)); // Core 05.12 (user quiz 05.12: everything paid) - was 0.
					e.withdraw = (int) Math.min(AiClanCore.treasury(clan), (long) AiSupply.price(AiBrain.GEMSTONE_C) * (500 - gems)); // The treasury pays.
				}
				if (wantGuide)
				{
					final int price = Math.max(10_000, AiClanCore.refPrice(AiRaid.STRATEGY_GUIDE));
					e.buy.put(AiRaid.STRATEGY_GUIDE, 1);
					e.prices.put(AiRaid.STRATEGY_GUIDE, price);
					e.withdraw = (int) Math.min(AiClanCore.treasury(clan), (long) e.withdraw + price);
				}
				s.errand = e;
				s.log("глава идёт за припасами: " + e.why);
			}
		}
	}

	/**
	 * Core 26.11: the clan is below level 5, has 10+ fighters of level 40+, the leader has the SP for the next level - and the treasury
	 * saves for something else (a hall, gear): once every 6 h it changes to the level (chooseGoal weighs "to the sieges" x3).
	 */
	private static boolean siegeAmbition(State s, Clan clan, AiBot leader)
	{
		if ((clan.getLevel() >= 5) || s.goal.equals("LEVEL") || ((System.currentTimeMillis() - s.num("siegeAmbition", 0)) < (6 * 3_600_000L)))
		{
			return false;
		}
		int fighters = 0;
		for (AiBot b : bots(clan))
		{
			if (b.getPlayer().getLevel() >= 40)
			{
				fighters++;
			}
		}
		if ((fighters < 10) || (AiClanCore.sp(leader.getPlayer()) < AiClanCore.levelSp(clan.getLevel())))
		{
			return false;
		}
		s.set("siegeAmbition", System.currentTimeMillis());
		return true;
	}

	/** Goals by the clan's nature; a greedy leader saves too, but always for something (user 18.11). */
	private static void chooseGoal(State s, Clan clan, AiBot leader, long treasury)
	{
		final int level = clan.getLevel();
		final List<String[]> options = new ArrayList<>(); // {goal, cost, why, weight}
		if (level < 5)
		{
			final long sp = AiClanCore.sp(leader.getPlayer());
			final long cost = AiClanCore.levelAdena(level) + (AiClanCore.levelItem(level) > 0 ? ITEM_PRICE : 0);
			if (sp >= AiClanCore.levelSp(level))
			{
				// Core 26.11 (user quiz 26.11 #4, "the clan's goal: to the sieges"): a clan with 10+ fighters of level 40+ wants level 5 -
				// the sieges take clans of level 4+ (the core's SiegeClanMinLevel), the leader reads the seal from level 4.
				int fighters = 0;
				for (AiBot b : bots(clan))
				{
					if (b.getPlayer().getLevel() >= 40)
					{
						fighters++;
					}
				}
				final boolean siege = fighters >= 10;
				options.add(new String[]
				{
					"LEVEL",
					Long.toString(cost),
					"клан на " + (level + 1) + " уровень" + (siege ? " — к осадам замков" : ""),
					siege ? "30" : "10"
				});
			}
		}
		else
		{
			final SkillLearn next = nextSkill(clan);
			if (next != null)
			{
				options.add(new String[]
				{
					"SKILL:" + next.getSkillId() + ":" + next.getSkillLevel(),
					Integer.toString(ITEM_PRICE),
					"клан-скилл " + next.getName() + " " + next.getSkillLevel() + " (" + itemName(AiClanCore.skillItem(next)) + ")",
					s.style == Style.WAR ? "9" : "8"
				});
			}
		}
		final int bishops = bishops(clan);
		if (AiGmShop.open() && (bishops > 0) && (treasury > 3_000_000) && (manaOf(clan) < (MANA_STOCK * bishops))) // 14.12: the clan buys mana in the GM shop only.
		{
			options.add(new String[]
			{
				"MANA",
				Integer.toString(MANA_PRICE * 10 * bishops),
				"зелья маны Бишопам клана (" + (10 * bishops) + " шт.)",
				s.style == Style.KIND ? "6" : "3"
			});
		}
		final boolean poor = AiClanWork.poorlyDressed(leader.getPlayer()); // ADR-1008 (owner quiz 30.12): "a clan hall helps little if all of them run about in rags".
		options.add(new String[]
		{
			"GEAR",
			Long.toString(Math.max(1_000_000, clan.getMembersCount() * 300_000L)),
			"фонд снаряжения сокланам",
			poor ? "25" : s.style == Style.KIND ? "7" : s.style == Style.HONOR ? "4" : "2"
		});
		if ((s.style == Style.CRUEL) || (s.style == Style.WAR) || (s.style == Style.GREED))
		{
			options.add(new String[]
			{
				"CHEST",
				"2000000",
				s.style == Style.GREED ? "кошель на подкуп новых людей" : "военная казна (подкуп, наёмники, война)",
				s.style == Style.GREED ? "5" : "6"
			});
		}
		if (!poor)
		{
			AiClanHall.goalOption(s, clan, options);
		}
		AiSiege.goalOption(s, clan, options);
		if (options.isEmpty())
		{
			return;
		}
		double total = 0;
		for (String[] o : options)
		{
			total += Double.parseDouble(o[3]);
		}
		double roll = RND.nextDouble() * total;
		String[] pick = options.get(0);
		for (String[] o : options)
		{
			roll -= Double.parseDouble(o[3]);
			if (roll <= 0)
			{
				pick = o;
				break;
			}
		}
		final String old = s.goal;
		s.goal = pick[0];
		s.goalCost = Long.parseLong(pick[1]);
		s.goalWhy = pick[2];
		s.goalSince = System.currentTimeMillis();
		s.dirty = true;
		if (!pick[0].equals(old))
		{
			s.log("новая цель казны: " + s.goalWhy + " — " + fmt(s.goalCost));
			AiClanTalk.event(s, clan, leader, "Объяви клану новую цель казны: " + s.goalWhy + ", нужно " + fmt(s.goalCost) + " адены, сейчас в казне " + fmt(treasury) + ". Призови скинуться по силам.", "Копим на " + s.goalWhy + ": нужно " + fmt(s.goalCost) + ", в казне " + fmt(treasury) + ". Скидываемся!");
		}
	}

	private static boolean goalDone(State s, Clan clan)
	{
		if (s.goal.equals("LEVEL"))
		{
			return clan.getLevel() >= 5;
		}
		if (s.goal.startsWith("SKILL:"))
		{
			final String[] w = s.goal.split(":");
			return clan.getSkills().containsKey(Integer.parseInt(w[1])) && (clan.getSkills().get(Integer.parseInt(w[1])).getLevel() >= Integer.parseInt(w[2]));
		}
		if (s.goal.equals("GEAR") || s.goal.equals("CHEST"))
		{
			return (System.currentTimeMillis() - s.goalSince) > 4 * 3_600_000L; // A fund goal is reconsidered every 4 h.
		}
		if (s.goal.equals("MANA"))
		{
			return !AiGmShop.open() || (manaOf(clan) >= (MANA_STOCK * Math.max(1, bishops(clan)))); // 14.12: the GM shop closed - the goal is dropped, not repeated.
		}
		return AiClanHall.goalDone(s, clan) || AiSiege.goalDone(s, clan);
	}

	/** The next clan skill level by reputation: the cheapest one the reputation pays (or will soon). */
	static SkillLearn nextSkill(Clan clan)
	{
		for (SkillLearn sk : AiClanCore.learnable(clan))
		{
			if ((AiClanCore.skillItem(sk) > 0) && (clan.getReputationScore() >= (sk.getLevelUpSp() * 0.6)))
			{
				return sk;
			}
		}
		return null;
	}

	/** The leader's town trip for the goal. */
	private static Errand errand(State s, Clan clan, AiBot leader)
	{
		final Player lp = leader.getPlayer();
		if (lp == null)
		{
			return null;
		}
		if (s.goal.equals("LEVEL"))
		{
			final int level = clan.getLevel();
			if (AiClanCore.sp(lp) < AiClanCore.levelSp(level))
			{
				return null;
			}
			final Errand e = new Errand("поднять клан до " + (level + 1) + " уровня");
			e.withdraw = AiClanCore.levelAdena(level);
			final int item = AiClanCore.levelItem(level);
			if ((item > 0) && (lp.getInventory().getInventoryItemCount(item, -1) == 0))
			{
				e.buy.put(item, 1);
				e.prices.put(item, ITEM_PRICE);
				e.withdraw += ITEM_PRICE;
			}
			e.levelUp = true;
			return e;
		}
		if (s.goal.startsWith("SKILL:"))
		{
			final List<SkillLearn> list = new ArrayList<>();
			int rep = clan.getReputationScore();
			for (SkillLearn sk : AiClanCore.learnable(clan))
			{
				if ((AiClanCore.skillItem(sk) > 0) && (rep >= sk.getLevelUpSp()) && (list.size() < Math.max(1, (int) (AiClanCore.treasury(clan) / ITEM_PRICE))))
				{
					list.add(sk);
					rep -= sk.getLevelUpSp();
				}
			}
			if (list.isEmpty())
			{
				return null; // Not enough reputation yet - the egg waits.
			}
			final Errand e = new Errand("клан-скиллы: " + String.join(", ", list.stream().map(k -> k.getName() + " " + k.getSkillLevel()).toList()));
			for (SkillLearn sk : list)
			{
				e.buy.merge(AiClanCore.skillItem(sk), 1, Integer::sum);
				e.prices.put(AiClanCore.skillItem(sk), ITEM_PRICE);
				e.withdraw += ITEM_PRICE;
			}
			e.learn = true;
			return e;
		}
		if (s.goal.equals("MANA"))
		{
			final int n = 10 * Math.max(1, bishops(clan));
			final Errand e = new Errand("зелья маны для Бишопов (" + n + ")");
			e.buy.put(AiClanCore.MANA_POTION, n);
			e.prices.put(AiClanCore.MANA_POTION, MANA_PRICE);
			e.withdraw = (long) n * MANA_PRICE;
			e.depositBought = true;
			return e;
		}
		return null; // GEAR / CHEST / HALL / CASTLE - spent by other paths (loans, bribes, bids, mercenaries).
	}

	/** The leader finished the errand (AiClanLife after the CLAN steps). */
	static void errandDone(State s, AiBot leader, String result)
	{
		final Errand e = s.errand;
		s.errand = null;
		s.lastSpend = System.currentTimeMillis();
		s.log(leader.getName() + ": " + result);
		final Clan clan = s.clan();
		if (clan != null)
		{
			for (String m : AiClanCore.members(clan))
			{
				s.discontent.computeIfPresent(m, (k, v) -> Math.max(0, v - 4));
			}
			if ((e != null) && (e.levelUp || e.learn))
			{
				AiChronicle.note(leader.getName(), "клан " + clan.getName() + ": " + result, 2);
			}
		}
		s.goal = "";
		s.dirty = true;
	}

	static int bishops(Clan clan)
	{
		int n = 0;
		for (AiBot b : bots(clan))
		{
			if (AiRaid.isBishop(b.getPlayer()))
			{
				n++;
			}
		}
		return n;
	}

	/** The clan's mana potions for its Bishops: the clan warehouse and the Bishops' bags (Core 27.11f: every bot carries its own now). */
	static int manaOf(Clan clan)
	{
		int n = AiClanCore.count(clan, AiClanCore.MANA_POTION);
		for (AiBot b : bots(clan))
		{
			if (AiRaid.isBishop(b.getPlayer()))
			{
				n += b.getPlayer().getInventory().getInventoryItemCount(AiClanCore.MANA_POTION, -1);
			}
		}
		return n;
	}

	// ---------------------------------------------------------------- merits, officers, discontent, coup

	static void merit(State s, String name, int points, String why)
	{
		if ((s == null) || (name == null) || (points == 0))
		{
			return;
		}
		synchronized (s)
		{
			s.merit.merge(name, points, Integer::sum);
		}
		s.dirty = true;
		if (Math.abs(points) >= 10)
		{
			s.log(name + (points > 0 ? " +" : " ") + points + " одобрения: " + why);
		}
	}

	static void grumble(State s, String name, int points, String why)
	{
		if ((s == null) || (name == null) || (points == 0))
		{
			return;
		}
		synchronized (s)
		{
			s.discontent.merge(name, points, (a, b) -> Math.max(0, Math.min(100, a + b)));
		}
		s.dirty = true;
		if (points >= 10)
		{
			s.log(name + " недоволен главой: " + why);
		}
	}

	/** At least 2 officers (user 18.11), up to one per 7 members; the leader promotes by merits (and character), demotes the worst. */
	private static void officersTick(State s, Clan clan)
	{
		final String leader = AiClanCore.leaderName(clan);
		final List<String> everyone = AiClanCore.members(clan);
		final List<String> members = AiClanCore.members(clan, false); // ADR-0058 (owner quiz 13.12): an academy pupil is never an officer.
		synchronized (s)
		{
			s.officers.removeIf(o -> !members.contains(o) || o.equalsIgnoreCase(leader));
			s.merit.keySet().removeIf(m -> !everyone.contains(m));
			s.discontent.keySet().removeIf(m -> !members.contains(m));
			for (String m : everyone)
			{
				s.joined.putIfAbsent(m, System.currentTimeMillis());
			}
		}
		final int want = Math.min(members.size() - 1, Math.max(2, members.size() / 7));
		final AiBot lb = bot(leader);
		while (s.officers.size() < want)
		{
			String best = null;
			double bestScore = -1;
			for (String m : members)
			{
				if (m.equalsIgnoreCase(leader) || s.isOfficer(m))
				{
					continue;
				}
				final AiBot b = bot(m);
				final double trait = b == null ? 0.5 : (b.getPersona().traits().honor() * 0.5) + (b.getPersona().traits().bravery() * 0.3);
				final double score = s.merit(m) + (trait * 20) + (lb == null ? 0 : lb.getPersona().affinity(m) / 5.0) + (b == null ? 0 : b.getPlayer().getLevel() / 10.0);
				if (score > bestScore)
				{
					bestScore = score;
					best = m;
				}
			}
			if (best == null)
			{
				break;
			}
			promote(s, clan, best, lb == null ? leader : lb.getName());
		}
	}

	static void promote(State s, Clan clan, String name, String by)
	{
		if (!mayLead(clan, name))
		{
			return; // ADR-0058 (owner quiz 13.12): an academy pupil is never an officer - neither by the leader's choice nor by a live leader's word.
		}
		synchronized (s)
		{
			s.officers.add(name);
		}
		s.dirty = true;
		AiClanCore.setGrade(clan, name, AiClanCore.GRADE_OFFICER);
		s.log(by + " сделал " + name + " офицером");
		final AiBot b = bot(name);
		if (b != null)
		{
			b.event("clan", "стал" + b.getPersona().g("", "а") + " офицером клана " + clan.getName());
			b.getPersona().remember("стал" + b.getPersona().g("", "а") + " офицером клана " + clan.getName(), by);
		}
		else
		{
			AiClanCore.tell(AiClanCore.online(clan).stream().filter(p -> p.getName().equalsIgnoreCase(name)).findFirst().orElse(null), "Ты теперь офицер клана " + clan.getName() + ": можешь принимать и выгонять людей и голосуешь в решениях клана.");
		}
		final AiBot lb = bot(by);
		if (lb != null)
		{
			AiClanTalk.event(s, clan, lb, "Объяви в клан-чате, что " + name + " теперь офицер клана, и коротко за что (его заслуги: " + s.merit(name) + " очков одобрения).", name + " теперь офицер клана. Заслужил" + (b == null ? "" : b.getPersona().g("", "а")) + ".");
		}
	}

	static void demote(State s, Clan clan, String name, String why)
	{
		synchronized (s)
		{
			s.officers.remove(name);
		}
		s.dirty = true;
		AiClanCore.setGrade(clan, name, AiClanCore.GRADE_MEMBER);
		s.log(name + " больше не офицер: " + why);
	}

	/**
	 * Discontent with the leader grows by his nature and deeds (a hoarding greedy leader, a cruel one expelling people, wars lost),
	 * goals reached calm it down. Officers at {@value #COUP_AT}+ on average demand a new leader (a vote); refused - a split.
	 */
	private static void discontentTick(State s, Clan clan, long now)
	{
		final AiBot lb = bot(AiClanCore.leaderName(clan));
		if (lb == null)
		{
			return;
		}
		final long treasury = AiClanCore.treasury(clan);
		final boolean hoarding = ((now - s.lastSpend) > 8 * 3_600_000L) && (treasury > Math.max(3_000_000, s.goalCost * 2));
		for (String m : AiClanCore.members(clan, false)) // ADR-0058 (owner quiz 13.12): an academy pupil has no say in the clan's affairs.
		{
			if (m.equalsIgnoreCase(lb.getName()))
			{
				continue;
			}
			final AiBot b = bot(m);
			int d = 0;
			if (hoarding)
			{
				d += 3;
			}
			if (s.style == Style.CRUEL)
			{
				d += (b != null) && (b.getPersona().traits().honor() > 0.6) ? 2 : 0;
			}
			if ((b != null) && (b.getPersona().affinity(lb.getName()) <= -30))
			{
				d += 3;
			}
			d += AiClanWar.lossPressure(s);
			if (d == 0)
			{
				s.discontent.computeIfPresent(m, (k, v) -> Math.max(0, v - 2));
			}
			else
			{
				grumble(s, m, d, hoarding ? "казна лежит без дела" : "глава ведёт клан не туда");
			}
		}
		if (s.officers.isEmpty() || (s.vote != null))
		{
			return;
		}
		double sum = 0;
		for (String o : s.officers)
		{
			sum += s.discontent.getOrDefault(o, 0);
		}
		if ((sum / s.officers.size()) < COUP_AT)
		{
			return;
		}
		final String heir = s.officers.stream().max(Comparator.comparingInt(s::merit)).orElse(null);
		if (heir == null)
		{
			return;
		}
		s.log("офицеры требуют, чтобы " + lb.getName() + " передал клан " + heir);
		AiClanTalk.event(s, clan, bot(heir) != null ? bot(heir) : lb, "Ты офицер и вместе с другими офицерами требуешь, чтобы глава " + lb.getName() + " передал клан " + heir + ": клан недоволен (" + (hoarding ? "казна лежит без дела" : "глава ведёт клан не туда") + "). Скажи это прямо в клан-чат.", lb.getName() + ", клан тобой недоволен. Передай главенство " + heir + ", или мы уйдём.");
		ThreadPool.schedule(() -> coupAnswer(s, clan, lb, heir), 60_000);
	}

	private static void coupAnswer(State s, Clan clan, AiBot leader, String heir)
	{
		final AiPersona.Traits t = leader.getPersona().traits();
		final boolean stepDown = RND.nextDouble() < ((t.honor() * 0.6) + (t.sociability() * 0.2) - (t.aggression() * 0.3));
		if (stepDown && AiClanCore.setLeader(clan, heir))
		{
			s.log(leader.getName() + " передал клан " + heir);
			s.style = bot(heir) == null ? s.style : styleOf(bot(heir).getPersona().traits());
			newCrest(s, "новый глава " + heir);
			s.discontent.clear();
			synchronized (s)
			{
				s.officers.remove(heir);
				s.officers.add(leader.getName());
			}
			AiClanCore.setGrade(clan, leader.getName(), AiClanCore.GRADE_OFFICER);
			AiClanTalk.event(s, clan, leader, "Ты уступаешь главенство в клане " + heir + " после требования офицеров. Скажи это в клан-чат по своему характеру (с достоинством или с обидой).", "Ладно. Клан теперь ведёт " + heir + ". Не подведите.");
			AiChronicle.note(heir, "в клане " + clan.getName() + " сменился глава: " + leader.getName() + " уступил место " + heir, 3);
			AiClanCore.announce("В клане " + clan.getName() + " новый глава — " + heir + ".");
			return;
		}
		AiClanTalk.event(s, clan, leader, "Офицеры требуют, чтобы ты отдал клан " + heir + ". Ты отказываешься — скажи это в клан-чат по своему характеру.", "Клан мой. Кому не нравится — дверь открыта.");
		split(s, clan, heir);
	}

	/** The heir leaves with the discontented (50+) and founds his own clan. */
	static void split(State s, Clan clan, String heir)
	{
		final AiBot hb = bot(heir);
		if (hb == null)
		{
			return;
		}
		final List<String> going = new ArrayList<>();
		for (String m : AiClanCore.members(clan, false)) // ADR-0058 (owner quiz 13.12): an academy pupil stays in his academy.
		{
			if (!m.equalsIgnoreCase(heir) && (s.discontent.getOrDefault(m, 0) >= 50) && (bot(m) != null) && !AiCompanion.serving(m)) // Companion (09.12, owner quiz): on service she is not led away in a split.
			{
				going.add(m);
			}
		}
		if (AiClanCore.remove(clan, heir, false) != null)
		{
			return;
		}
		final Clan fresh = found(hb);
		if (fresh == null)
		{
			return;
		}
		s.log("раскол: " + heir + " увёл " + going.size() + " человек в новый клан " + fresh.getName());
		AiChronicle.note(heir, "раскол в клане " + clan.getName() + ": " + heir + " увёл " + going.size() + " человек и основал " + fresh.getName(), 4);
		for (String m : going)
		{
			final AiBot b = bot(m);
			if ((b != null) && (AiClanCore.remove(clan, m, false) == null))
			{
				AiClanCore.join(fresh, b.getPlayer());
				final State ns = state(fresh.getId());
				if (ns != null)
				{
					ns.joined.put(m, System.currentTimeMillis());
				}
			}
		}
	}

	// ---------------------------------------------------------------- votes

	/**
	 * A vote of the leader and the officers (user 18.11: one vote each, a tie - the leader decides). Bots vote by {@code botVote}
	 * after a few seconds with a line in the clan chat; a live voter writes "за" / "против" (or da / net / yes / no) in the clan chat.
	 * @return {@code false} if another vote is running
	 */
	static boolean vote(State s, Clan clan, String topic, String kind, Function<String, Boolean> botVote, Consumer<Boolean> done)
	{
		if ((s.vote != null) || (clan == null))
		{
			return false;
		}
		final List<String> voters = new ArrayList<>();
		voters.add(AiClanCore.leaderName(clan));
		voters.addAll(s.officers);
		final Vote v = new Vote(topic, kind, System.currentTimeMillis() + 120_000, voters, botVote, done);
		s.vote = v;
		s.log("голосование: " + topic);
		final AiBot caller = bot(AiClanCore.leaderName(clan)) != null ? bot(AiClanCore.leaderName(clan)) : voters.stream().map(AiClan::bot).filter(b -> b != null).findFirst().orElse(null);
		if (caller != null)
		{
			AiClanCore.say(caller.getPlayer(), ChatType.CLAN, "Голосуем: " + topic + ". Офицеры — за или против?", false);
		}
		int delay = 4000;
		for (String voter : voters)
		{
			final AiBot b = bot(voter);
			if (b == null)
			{
				AiClanCore.tell(AiClanCore.online(clan).stream().filter(p -> p.getName().equalsIgnoreCase(voter)).findFirst().orElse(null), "Голосование клана: " + topic + ". Напиши в клан-чат «за» или «против» (2 минуты).");
				continue;
			}
			ThreadPool.schedule(() -> castBot(s, clan, v, b), delay + RND.nextInt(6000));
			delay += 3000;
		}
		return true;
	}

	private static void castBot(State s, Clan clan, Vote v, AiBot b)
	{
		if (s.vote != v)
		{
			return;
		}
		boolean yes;
		try
		{
			yes = Boolean.TRUE.equals(v.botVote.apply(b.getName()));
		}
		catch (Exception e)
		{
			yes = false;
		}
		synchronized (s)
		{
			v.votes.put(b.getName(), yes);
		}
		AiClanTalk.voteLine(s, clan, b, v.topic, yes);
		if (v.votes.size() >= v.voters.size())
		{
			finish(s, clan, v);
		}
	}

	/** A live voter's "за" / "против" in the clan chat. @return {@code true} if it was a vote */
	static boolean liveVote(State s, Player p, String text)
	{
		final Vote v = s == null ? null : s.vote;
		if ((v == null) || !v.voters.stream().anyMatch(n -> n.equalsIgnoreCase(p.getName())))
		{
			return false;
		}
		final String t = text.trim().toLowerCase(Locale.ROOT);
		final Boolean yes = t.matches("(за|za|da|да|yes|y|\\+)[!. ]*.*") ? Boolean.TRUE : t.matches("(против|protiv|net|нет|no|n|-)[!. ]*.*") ? Boolean.FALSE : null;
		if (yes == null)
		{
			return false;
		}
		synchronized (s)
		{
			v.votes.put(p.getName(), yes);
		}
		final Clan clan = s.clan();
		if ((clan != null) && (v.votes.size() >= v.voters.size()))
		{
			finish(s, clan, v);
		}
		return true;
	}

	private static void voteTick(State s, long now)
	{
		final Vote v = s.vote;
		final Clan clan = s.clan();
		if ((v != null) && (clan != null) && (now > v.deadline))
		{
			finish(s, clan, v);
		}
	}

	private static void finish(State s, Clan clan, Vote v)
	{
		synchronized (s)
		{
			if (s.vote != v)
			{
				return;
			}
			s.vote = null;
		}
		int yes = 0;
		int no = 0;
		for (boolean b : v.votes.values())
		{
			if (b)
			{
				yes++;
			}
			else
			{
				no++;
			}
		}
		final String leader = AiClanCore.leaderName(clan);
		final boolean result = yes != no ? yes > no : Boolean.TRUE.equals(v.votes.get(leader));
		s.log("итог голосования «" + v.topic + "»: " + yes + " за, " + no + " против → " + (result ? "принято" : "отклонено"));
		final AiBot speaker = bot(leader) != null ? bot(leader) : bots(clan).stream().filter(b -> s.isOfficer(b.getName())).findFirst().orElse(null);
		if (speaker != null)
		{
			AiClanCore.say(speaker.getPlayer(), ChatType.CLAN, "Итог: " + yes + " за, " + no + " против — " + (result ? "решено." : "отклонено."), false);
		}
		try
		{
			v.done.accept(result);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiClan: vote result failed (" + v.topic + ")", e);
		}
	}

	// ---------------------------------------------------------------- crest, persona line, ambition

	/**
	 * Core 18.11d (user quiz 18.11 #2): the crest by the nature and the leader's race, different from every other bot clan's, in the
	 * client's format; a new one when the format is learned, with a new leader (a new generation) and with a castle (a crown); the head
	 * of an alliance raises the alliance crest too.
	 */
	private static void crestTick(State s, Clan clan)
	{
		if (!AiLife.clanCrests() || !botLed(clan))
		{
			return;
		}
		final String race = raceOf(clan);
		// User 18.11 (quiz): a bot clan raises its crest at the founding, at any clan level (the game asks level 3 of a player).
		{
			final boolean lord = clan.getCastleId() > 0;
			int gen = (int) s.num("crestGen", 0);
			final long stamp = AiCrest.stamp(false);
			final long want = (gen * 2L) + (lord ? 1 : 0);
			if (!AiClanCore.hasCrest(clan) || (s.num("crestMade", -1) != want) || (s.num("crestFmt", 0) != stamp))
			{
				int sig = AiCrest.signature(clan.getName(), s.style, race, gen);
				for (int i = 0; (i < 30) && sigTaken(s, sig); i++)
				{
					gen++;
					sig = AiCrest.signature(clan.getName(), s.style, race, gen);
				}
				final boolean first = !AiClanCore.hasCrest(clan);
				final boolean crownNow = lord && ((s.num("crestMade", -1) % 2) != 1);
				if (AiClanCore.crest(clan, AiCrest.make(clan.getName(), s.style, race, gen, lord)))
				{
					s.set("crestGen", gen);
					s.set("crestMade", (gen * 2L) + (lord ? 1 : 0));
					s.set("crestSig", sig);
					s.set("crestFmt", stamp);
					s.log(first ? "клан поднял свой герб" : crownNow ? "на гербе клана теперь корона лорда" : "новый герб клана");
				}
			}
		}
		if ((clan.getAllyId() > 0) && (clan.getAllyId() == clan.getId()))
		{
			final long stamp = AiCrest.stamp(true);
			if ((clan.getAllyCrestId() == 0) || (s.num("allyCrestFmt", 0) != stamp))
			{
				if (AiClanCore.allyCrest(clan, AiCrest.makeAlly(clan.getAllyName() == null ? clan.getName() : clan.getAllyName(), s.style, race)))
				{
					s.set("allyCrestFmt", stamp);
					s.log("альянс " + clan.getAllyName() + " поднял свой герб");
				}
			}
		}
	}

	private static boolean sigTaken(State me, int sig)
	{
		for (State o : STATES.values())
		{
			if ((o != me) && (o.num("crestSig", -1) == sig))
			{
				return true;
			}
		}
		return false;
	}

	/** A new leader - a new crest generation (user quiz 18.11 #2: "a new crest at events"). */
	static void newCrest(State s, String why)
	{
		s.set("crestGen", s.num("crestGen", 0) + 1);
		s.log("клан сменит герб: " + why);
	}

	private static final Set<Integer> CREST_SEEN = ConcurrentHashMap.newKeySet();

	/**
	 * Core 18.11d: a crest set from the client by a live clan (the GM with tools\crest_test) is read back - the client's header and the
	 * rows of the picture (AiCrest.learn); the bot crests follow on their next crest tick.
	 */
	private static void crestReferenceTick()
	{
		for (Clan c : AiClanCore.clans())
		{
			if (botLed(c))
			{
				continue;
			}
			if ((c.getCrestId() > 0) && CREST_SEEN.add(c.getCrestId()))
			{
				final byte[] data = AiClanCore.crestData(c.getCrestId());
				if (data != null)
				{
					LOGGER.info("AiClan: crest of the live clan " + c.getName() + " - " + AiCrest.learn(data, false));
				}
			}
			if ((c.getAllyCrestId() > 0) && CREST_SEEN.add(-c.getAllyCrestId()))
			{
				final byte[] data = AiClanCore.crestData(c.getAllyCrestId());
				if (data != null)
				{
					LOGGER.info("AiClan: ally crest of the live clan " + c.getName() + " - " + AiCrest.learn(data, true));
				}
			}
		}
	}

	/** //aibot crestref - learn now from the GM's own clan and alliance crests. */
	static String crestReference(Player gm)
	{
		final Clan c = gm.getClan();
		if (c == null)
		{
			return "У тебя нет клана. Создай клан, //aibot clanlevel 3, Alt+N - поставь tools\\crest_test\\crest_test.bmp как герб, потом снова //aibot crestref.";
		}
		final List<String> out = new ArrayList<>();
		final byte[] data = AiClanCore.crestData(c.getCrestId());
		out.add(data == null ? "у клана нет герба" : AiCrest.learn(data, false));
		final byte[] ally = AiClanCore.crestData(c.getAllyCrestId());
		if (ally != null)
		{
			out.add(AiCrest.learn(ally, true));
		}
		return String.join("; ", out) + ". Гербы ботов перерисуются в течение 5 минут.";
	}

	private static String raceOf(Clan clan)
	{
		final AiBot lb = bot(AiClanCore.leaderName(clan));
		return lb == null ? "HUMAN" : lb.getPersona().race();
	}

	/** For the chat persona: the bot's clan, its role, the goal, wars and alliance (empty without a clan). */
	static String personaLine(String botName)
	{
		final State s = stateOf(botName);
		final Clan clan = s == null ? null : s.clan();
		if (clan == null)
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder("Твой клан: ").append(clan.getName()).append(" (").append(clan.getLevel()).append(" уровень, ").append(styleWord(s.style)).append(", глава ").append(AiClanCore.leaderName(clan));
		if (!s.motto.isEmpty())
		{
			sb.append(", девиз «").append(s.motto).append('»');
		}
		sb.append("). Ты в нём ").append(isLeader(s, botName) ? "глава" : s.isOfficer(botName) ? "офицер" : "рядовой").append('.');
		if (!s.goalWhy.isEmpty())
		{
			sb.append(" Клан копит на: ").append(s.goalWhy).append('.');
		}
		final String wars = AiClanWar.warsText(clan);
		if (!wars.isEmpty())
		{
			sb.append(' ').append(wars);
		}
		if (clan.getAllyId() > 0)
		{
			sb.append(" Альянс: ").append(clan.getAllyName()).append('.');
		}
		return sb.toString();
	}

	/**
	 * PvP ambition (user 18.11: "ambitious bots want to top the PvP and kill tables"): 1 = none, up to 2.5 for an aggressive, brave
	 * and proud bot near the top of the table.
	 */
	static double ambition(AiBot b)
	{
		final AiPersona.Traits t = b.getPersona().traits();
		final double base = (t.aggression() * 0.5) + (t.bravery() * 0.4) - (t.honor() * 0.2);
		if (base < 0.45)
		{
			return 1;
		}
		final int rank = AiClanBoard.pvpRank(b.getName());
		return 1 + (base * 1.5) + ((rank > 0) && (rank <= 5) ? 0.3 : 0);
	}

	// ---------------------------------------------------------------- text helpers

	static String fmt(long adena)
	{
		return AiBazaar.fmt(adena);
	}

	static String itemName(int itemId)
	{
		return AiClanCore.itemName(itemId);
	}

	static String goalText(State s)
	{
		return s.goalWhy.isEmpty() ? "нет цели" : s.goalWhy + " (" + fmt(s.goalCost) + ")";
	}

	// ---------------------------------------------------------------- save / load

	static void saveIfDirty()
	{
		boolean dirty = false;
		for (State s : STATES.values())
		{
			dirty |= s.dirty;
		}
		if (dirty)
		{
			save();
		}
	}

	static synchronized void save()
	{
		final StringBuilder sb = new StringBuilder(16384);
		sb.append("{\"clans\":[");
		boolean first = true;
		for (State s : STATES.values())
		{
			synchronized (s)
			{
				sb.append(first ? "" : ",").append("\n{\"id\":").append(s.id).append(",\"name\":").append(q(s.name)).append(",\"motto\":").append(q(s.motto)).append(",\"style\":").append(q(s.style.name())).append(",\"founder\":").append(q(s.founder)).append(",\"founded\":").append(s.founded);
				sb.append(",\"officers\":[").append(String.join(",", s.officers.stream().map(AiClan::q).toList())).append(']');
				sb.append(",\"merit\":").append(mapInt(s.merit)).append(",\"discontent\":").append(mapInt(s.discontent)).append(",\"given\":").append(mapLong(s.given)).append(",\"joined\":").append(mapLong(s.joined)).append(",\"loans\":").append(mapLong(s.loans));
				sb.append(",\"lent\":{");
				boolean f2 = true;
				for (Map.Entry<Integer, String[]> e : s.lent.entrySet())
				{
					sb.append(f2 ? "" : ",").append('"').append(e.getKey()).append("\":[").append(q(e.getValue()[0])).append(',').append(q(e.getValue()[1])).append(']');
					f2 = false;
				}
				sb.append('}');
				sb.append(",\"goal\":").append(q(s.goal)).append(",\"goalCost\":").append(s.goalCost).append(",\"goalSince\":").append(s.goalSince).append(",\"goalWhy\":").append(q(s.goalWhy));
				sb.append(",\"log\":[").append(String.join(",", s.log.stream().map(AiClan::q).toList())).append(']');
				sb.append(",\"data\":{");
				f2 = true;
				for (Map.Entry<String, String> e : new java.util.TreeMap<>(s.data).entrySet())
				{
					sb.append(f2 ? "" : ",").append(q(e.getKey())).append(':').append(q(e.getValue()));
					f2 = false;
				}
				sb.append("}}");
				s.dirty = false;
			}
			first = false;
		}
		sb.append("\n]}");
		try
		{
			Files.createDirectories(FILE.getParent());
			final Path tmp = FILE.resolveSibling("clans.json.tmp");
			Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
			Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiClan: could not save " + FILE, e);
		}
	}

	private static void load()
	{
		try
		{
			if (!Files.exists(FILE))
			{
				return;
			}
			final Object json = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
			for (Object o : AiData.getList(json, "clans"))
			{
				final State s = new State(AiData.getInt(o, "id"));
				s.name = AiData.getString(o, "name", "");
				s.motto = AiData.getString(o, "motto", "");
				try
				{
					s.style = Style.valueOf(AiData.getString(o, "style", "HONOR"));
				}
				catch (IllegalArgumentException e)
				{
					s.style = Style.HONOR;
				}
				s.founder = AiData.getString(o, "founder", "");
				s.founded = (long) AiData.getDouble(o, "founded");
				for (Object n : AiData.getList(o, "officers"))
				{
					s.officers.add(String.valueOf(n));
				}
				readInt(AiData.get(o, "merit"), s.merit);
				readInt(AiData.get(o, "discontent"), s.discontent);
				readLong(AiData.get(o, "given"), s.given);
				readLong(AiData.get(o, "joined"), s.joined);
				readLong(AiData.get(o, "loans"), s.loans);
				if (AiData.get(o, "lent") instanceof Map<?, ?> lent)
				{
					for (Map.Entry<?, ?> e : lent.entrySet())
					{
						if (e.getValue() instanceof List<?> l && (l.size() == 2))
						{
							s.lent.put(Integer.parseInt(String.valueOf(e.getKey())), new String[]
							{
								String.valueOf(l.get(0)),
								String.valueOf(l.get(1))
							});
						}
					}
				}
				s.goal = AiData.getString(o, "goal", "");
				s.goalCost = (long) AiData.getDouble(o, "goalCost");
				s.goalSince = (long) AiData.getDouble(o, "goalSince");
				s.goalWhy = AiData.getString(o, "goalWhy", "");
				for (Object l : AiData.getList(o, "log"))
				{
					s.log.addLast(String.valueOf(l));
				}
				if (AiData.get(o, "data") instanceof Map<?, ?> data)
				{
					for (Map.Entry<?, ?> e : data.entrySet())
					{
						s.data.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
					}
				}
				STATES.put(s.id, s);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiClan: could not read " + FILE + " - the clans start without their memory", e);
		}
	}

	private static void readInt(Object map, Map<String, Integer> into)
	{
		if (map instanceof Map<?, ?> m)
		{
			for (Map.Entry<?, ?> e : m.entrySet())
			{
				if (e.getValue() instanceof Double d)
				{
					into.put(String.valueOf(e.getKey()), d.intValue());
				}
			}
		}
	}

	private static void readLong(Object map, Map<String, Long> into)
	{
		if (map instanceof Map<?, ?> m)
		{
			for (Map.Entry<?, ?> e : m.entrySet())
			{
				if (e.getValue() instanceof Double d)
				{
					into.put(String.valueOf(e.getKey()), d.longValue());
				}
			}
		}
	}

	private static String mapInt(Map<String, Integer> m)
	{
		final StringBuilder sb = new StringBuilder("{");
		boolean first = true;
		for (Map.Entry<String, Integer> e : m.entrySet())
		{
			sb.append(first ? "" : ",").append(q(e.getKey())).append(':').append(e.getValue());
			first = false;
		}
		return sb.append('}').toString();
	}

	private static String mapLong(Map<String, Long> m)
	{
		final StringBuilder sb = new StringBuilder("{");
		boolean first = true;
		for (Map.Entry<String, Long> e : m.entrySet())
		{
			sb.append(first ? "" : ",").append(q(e.getKey())).append(':').append(e.getValue());
			first = false;
		}
		return sb.append('}').toString();
	}

	static String q(String s)
	{
		return AiLlm.jsonString(s == null ? "" : s);
	}
}
