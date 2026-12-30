/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Calling and career of a bot: target profession, long goals with progress, and the strategy the LLM picks from real options.
 * Reads the bot's Player state (getters only), changes nothing in the game itself.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * "Understanding of its own nature" (R4, ARCHITECTURE 18).
 * <ul>
 * <li><b>Calling</b> - a role (buffer, healer, tank, melee, archer, dagger, nuker, summoner, spoiler, crafter) and the 2nd profession
 * it leads to, picked once from the traits among the professions reachable from the base class (an aggressive orc fighter becomes
 * a Destroyer, a sociable elven mystic a Elven Elder or Swordsinger...). {@link AiBrain#chooseNextClass} follows it.</li>
 * <li><b>Goals</b> - profession, the key skill or pet of the calling, the gear grade, savings, noblesse; each with progress.</li>
 * <li><b>Strategy</b> - five axes with real effects in code: route (side quests or grinding, {@link AiQuest}), risk (zone level -2/0/+2,
 * {@link AiHunt}), money (share of free adena saved for crafts, {@link AiBrain#planTrip}), profession (earn by quest or buy,
 * {@link AiQuest#prefersQuest}) and stance (peaceful / defensive / predator, {@link AiCombat}). Defaults come from the traits;
 * every {@code StrategyMinutes} (life.ini) and after big events the LLM sees the state, the class guide, the goals and the options
 * with their price and picks, explaining why in the character's voice ({@link AiLife}). The "why" goes into chat prompts.</li>
 * </ul>
 */
final class AiCareer
{
	enum Role
	{
		BUFFER("баффер — песни, молитвы и благословения для отряда"),
		HEALER("целитель — держит своих живыми"),
		TANK("щит отряда — принимает удары на себя"),
		MELEE("воин ближнего боя — врывается первым"),
		ARCHER("стрелок — бьёт издалека"),
		DAGGER("кинжальщик — удар из тени"),
		NUKER("боевой маг — стихия разрушения"),
		SUMMONER("призыватель — сражается своими созданиями"),
		SPOILER("добытчик — выжимает ценное из каждой твари"),
		CRAFTER("мастер-кузнец — кует оружие для героев");

		final String text;

		Role(String text)
		{
			this.text = text;
		}
	}

	/** Role of every Interlude 2nd profession (3rd professions inherit through their parent). */
	static final Map<Integer, Role> ROLE_BY_CLASS = new HashMap<>();
	static
	{
		put(Role.MELEE, 2, 3, 46, 48);
		put(Role.TANK, 5, 6, 20, 33);
		put(Role.DAGGER, 8, 23, 36);
		put(Role.ARCHER, 9, 24, 37);
		put(Role.NUKER, 12, 13, 27, 40);
		put(Role.SUMMONER, 14, 28, 41);
		put(Role.HEALER, 16, 30, 43);
		put(Role.BUFFER, 17, 21, 34, 51, 52);
		put(Role.SPOILER, 55);
		put(Role.CRAFTER, 57);
	}

	private static void put(Role role, int... ids)
	{
		for (int id : ids)
		{
			ROLE_BY_CLASS.put(id, role);
		}
	}

	/** The key skill / pet of some professions: level and words. */
	private static final Map<Integer, Object[]> KEY_MILESTONE = new HashMap<>();
	static
	{
		KEY_MILESTONE.put(14, new Object[]
		{
			56,
			"призвать Королеву-кошку (Feline Queen) и продавать её благословение крита"
		});
		KEY_MILESTONE.put(28, new Object[]
		{
			56,
			"призвать Серафима-единорога (Unicorn Seraphim) и продавать его благословение"
		});
		KEY_MILESTONE.put(41, new Object[]
		{
			56,
			"подчинить сильнейшего из фантомов-призраков"
		});
	}

	static final List<String> ROUTES = List.of("QUESTS", "GRIND");
	static final List<String> RISKS = List.of("SAFE", "NORMAL", "BOLD");
	static final List<String> MONEY = List.of("SAVE", "BALANCED", "SPEND");
	static final List<String> PROFESSION = List.of("AUTO", "QUEST", "BUY");
	static final List<String> STANCES = List.of("PEACEFUL", "DEFENSIVE", "PREDATOR");
	/** Aggression needed for the predator stance (PK sometimes). */
	static final double PREDATOR_AGGRESSION = 0.55;
	/**
	 * Core 20.11 (LLM quiz «стратегия по событию»): after an event the strategy is asked no sooner than this after the last one (was 2 min:
	 * a clan brawl re-planned a bot every few minutes).
	 */
	static final long EVENT_GAP_MS = 15 * 60_000L;
	/** Core 20.11: a bot that already has a strategy gets its first one after a restart at a random moment of this window (no burst). */
	static final long START_SPREAD_MS = 60 * 60_000L;
	/** Core 20.11: deaths by monsters in the last hour that make the bot reconsider (one random death does not). */
	static final int DEATHS_TO_REPLAN = 2;

	private final AiBot _bot;
	private final Deque<Long> _deaths = new ArrayDeque<>();
	private volatile boolean _due = true;
	private volatile long _lastStrategy;
	/** Core 20.11: the first strategyDue check after the spawn spreads the first strategy of a bot that already has one. */
	private volatile boolean _spread;

	AiCareer(AiBot bot)
	{
		_bot = bot;
	}

	private AiPersona persona()
	{
		return _bot.getPersona();
	}

	// ---------------------------------------------------------------- calling

	/** Picks the calling once (persisted in the persona); call on spawn and after a class change. */
	void ensureCalling(Player player)
	{
		final AiPersona p = persona();
		final int current = player.getPlayerClass().getId();
		final int saved = parseInt(p.career("target", "-1"), -1);
		final PlayerClass savedClass = saved >= 0 ? PlayerClass.getPlayerClass(saved) : null;
		// Keep the saved target while it is still reachable from the current class.
		if ((savedClass != null) && (savedClass.equalsOrChildOf(player.getPlayerClass()) || player.getPlayerClass().equalsOrChildOf(savedClass)))
		{
			return;
		}
		final List<PlayerClass> targets = new ArrayList<>();
		collectSecond(player.getPlayerClass(), targets);
		if (targets.isEmpty())
		{
			// Already on the 2nd (or 3rd) profession: the calling is what it is.
			PlayerClass second = player.getPlayerClass();
			while ((second.level() > 2) && (second.getParent() != null))
			{
				second = second.getParent();
			}
			targets.add(second);
		}
		final AiPersona.Traits t = p.traits();
		final Random r = new Random(_bot.getName().toLowerCase(Locale.ROOT).hashCode() * 31L);
		PlayerClass best = targets.get(0);
		double bestScore = -1;
		for (PlayerClass c : targets)
		{
			final Role role = ROLE_BY_CLASS.getOrDefault(c.getId(), Role.MELEE);
			final double score = roleScore(role, t) + (r.nextDouble() * 0.25);
			if (score > bestScore)
			{
				bestScore = score;
				best = c;
			}
		}
		final Role role = ROLE_BY_CLASS.getOrDefault(best.getId(), Role.MELEE);
		p.setCareer("target", String.valueOf(best.getId()));
		p.setCareer("role", role.name());
		p.save();
		_due = true;
		if (AiDebugLog.on(_bot.getName()))
		{
			AiDebugLog.log(_bot.getName(), "CAREER", "calling: " + role + " -> " + best + " (from " + PlayerClass.getPlayerClass(current) + ", options " + targets + ", traits " + t + ")");
		}
		_bot.event("career", "понял своё призвание: " + role.text + " (путь к " + best + ")");
	}

	/**
	 * N1b roster: every Interlude 2nd profession (31), in the order the bots are created - one race after another, so each
	 * starting village gets its share early. {@code //aibot roster} gives each new bot one of them as its calling.
	 */
	static final int[] ROSTER =
	{
		2, 12, 20, 27, 33, 40, 46, 51, 55, // Gladiator, Sorcerer, Temple Knight, Spellsinger, Shillien Knight, Spellhowler, Destroyer, Overlord, Bounty Hunter
		3, 13, 21, 28, 34, 41, 48, 52, 57, // Warlord, Necromancer, Swordsinger, Elemental Summoner, Bladedancer, Phantom Summoner, Tyrant, Warcryer, Warsmith
		5, 14, 23, 30, 36, 43, // Paladin, Warlock, Plains Walker, Elven Elder, Abyss Walker, Shillien Elder
		6, 16, 24, 37, // Dark Avenger, Bishop, Silver Ranger, Phantom Ranger
		8, 17, // Treasure Hunter, Prophet
		9 // Hawkeye
	};

	/** Owner request 11.12 ({@code //aibot add}): the players' short names of the 2nd professions -> class id. */
	private static final Map<String, Integer> ROSTER_ALIASES = Map.ofEntries(Map.entry("th", 8), Map.entry("he", 9), Map.entry("da", 6), Map.entry("bp", 16), Map.entry("pp", 17), Map.entry("tk", 20), Map.entry("sws", 21), Map.entry("pw", 23), Map.entry("sr", 24), Map.entry("sps", 27), Map.entry("es", 28), Map.entry("ee", 30), Map.entry("elvenelder", 30), Map.entry("sk", 33), Map.entry("bd", 34), Map.entry("aw", 36), Map.entry("pr", 37), Map.entry("sh", 40), Map.entry("ps", 41), Map.entry("se", 43), Map.entry("ol", 51), Map.entry("wc", 52), Map.entry("bh", 55), Map.entry("ws", 57));

	/**
	 * Owner request 11.12 ({@code //aibot add <profession> [count]}): a 2nd profession of {@link #ROSTER} by what the GM typed - its class
	 * id ("9"), its name without regard to case, spaces and underscores ("hawkeye", "Silver Ranger"), a short name ("he", "ee", "bd") or
	 * the start of the name, three letters or more, when only one profession starts so ("glad", "necr").
	 * @return the class id, or -1 (unknown, not a 2nd profession, or the start fits several)
	 */
	static int rosterClass(String word)
	{
		final String w = word == null ? "" : word.toLowerCase().replaceAll("[^a-z0-9]", "");
		if (w.isEmpty())
		{
			return -1;
		}
		if (w.matches("\\d{1,3}"))
		{
			final int id = Integer.parseInt(w);
			for (int c : ROSTER)
			{
				if (c == id)
				{
					return id;
				}
			}
			return -1;
		}
		final Integer alias = ROSTER_ALIASES.get(w);
		if (alias != null)
		{
			return alias;
		}
		int found = -1;
		for (int c : ROSTER)
		{
			final String name = rosterName(c).toLowerCase().replace("_", "");
			if (name.equals(w))
			{
				return c;
			}
			if ((w.length() >= 3) && name.startsWith(w))
			{
				found = found == -1 ? c : -2;
			}
		}
		return Math.max(-1, found);
	}

	/** The name of a profession as the core calls it ("HAWKEYE", "SILVER_RANGER"). */
	static String rosterName(int classId)
	{
		final PlayerClass c = PlayerClass.getPlayerClass(classId);
		return c == null ? String.valueOf(classId) : c.name();
	}

	/** Every 2nd profession of {@link #ROSTER} as "id NAME", by id - the help of {@code //aibot add} and {@code //aibot classes}. */
	static String rosterText()
	{
		final int[] ids = ROSTER.clone();
		java.util.Arrays.sort(ids);
		final StringBuilder sb = new StringBuilder();
		for (int id : ids)
		{
			sb.append(sb.length() == 0 ? "" : ", ").append(id).append(' ').append(rosterName(id));
		}
		return sb.toString();
	}

	/**
	 * ADR-0090: the role of any class: a 2nd profession's own, a 3rd one's - its parent's, a 1st one's - of the first 2nd profession it
	 * grows into (Knight - Paladin - TANK), a base class - a fighter is MELEE, a mystic is NUKER.
	 */
	static Role roleOfClass(int classId)
	{
		PlayerClass c = PlayerClass.getPlayerClass(classId);
		if (c == null)
		{
			return Role.MELEE;
		}
		while ((c.level() > 2) && (c.getParent() != null))
		{
			c = c.getParent();
		}
		if (c.level() == 0)
		{
			return c.isMage() ? Role.NUKER : Role.MELEE; // A base class has every way open: by its kind.
		}
		if (c.level() < 2)
		{
			final List<PlayerClass> grows = new ArrayList<>();
			collectSecond(c, grows);
			if (!grows.isEmpty())
			{
				c = grows.get(0);
			}
		}
		return ROLE_BY_CLASS.getOrDefault(c.getId(), Role.MELEE);
	}

	/** @return the base (0th profession) class a profession grows from, e.g. 0 Human Fighter for 2 Gladiator */
	static int baseOf(int classId)
	{
		PlayerClass c = PlayerClass.getPlayerClass(classId);
		while ((c != null) && (c.level() > 0) && (c.getParent() != null))
		{
			c = c.getParent();
		}
		return c == null ? -1 : c.getId();
	}

	/**
	 * N1b: a calling given at creation ({@code //aibot roster}) - saved before the first spawn, so {@link #ensureCalling} keeps it
	 * (it is reachable from the base class) and the profession choice at 20 and 40 follows it.
	 */
	static void presetCalling(AiPersona p, int target)
	{
		p.setCareer("target", String.valueOf(target));
		p.setCareer("role", ROLE_BY_CLASS.getOrDefault(target, Role.MELEE).name());
		// Saved by AiPersona.init on the first spawn (race and sex are set there).
	}

	private static void collectSecond(PlayerClass from, List<PlayerClass> out)
	{
		if (from.level() >= 2)
		{
			return;
		}
		for (PlayerClass next : from.getNextClasses())
		{
			if (next.level() == 2)
			{
				out.add(next);
			}
			else
			{
				collectSecond(next, out);
			}
		}
	}

	/** How well a role fits the traits; each formula minus its average over average traits, so no role wins by its formula alone. */
	private static double roleScore(Role role, AiPersona.Traits t)
	{
		return switch (role)
		{
			case BUFFER -> ((t.sociability() * 1.0) + (t.honor() * 0.3) + ((1 - t.aggression()) * 0.3)) - 0.8;
			case HEALER -> (((1 - t.aggression()) * 0.6) + (t.sociability() * 0.4) + (t.honor() * 0.3)) - 0.65;
			case TANK -> ((t.bravery() * 0.8) + (t.honor() * 0.5)) - 0.65;
			case MELEE -> ((t.aggression() * 0.6) + (t.bravery() * 0.6)) - 0.6;
			case ARCHER -> ((t.curiosity() * 0.4) + ((1 - t.sociability()) * 0.3) + (t.bravery() * 0.2)) - 0.45;
			case DAGGER -> ((t.aggression() * 0.5) + ((1 - t.honor()) * 0.6)) - 0.55;
			case NUKER -> ((t.aggression() * 0.5) + (t.curiosity() * 0.5)) - 0.5;
			case SUMMONER -> ((t.curiosity() * 0.6) + ((1 - t.sociability()) * 0.3)) - 0.45;
			case SPOILER -> ((t.greed() * 0.8) + (t.curiosity() * 0.3)) - 0.55;
			case CRAFTER -> ((t.greed() * 0.5) + (t.curiosity() * 0.3) + (t.honor() * 0.3) + ((1 - t.aggression()) * 0.2)) - 0.65;
		};
	}

	int targetClass()
	{
		return parseInt(persona().career("target", "-1"), -1);
	}

	Role role()
	{
		try
		{
			return Role.valueOf(persona().career("role", "MELEE"));
		}
		catch (IllegalArgumentException e)
		{
			return Role.MELEE;
		}
	}

	/**
	 * The next class on the way to the calling.
	 * @return one of {@code options} (the one the target class descends from), or -1 if none leads there
	 */
	int preferredNextClass(List<Integer> options)
	{
		final int target = targetClass();
		if (target < 0)
		{
			return -1;
		}
		final PlayerClass t = PlayerClass.getPlayerClass(target);
		for (int id : options)
		{
			final PlayerClass o = PlayerClass.getPlayerClass(id);
			if ((o != null) && (t != null) && (t.equalsOrChildOf(o) || o.equalsOrChildOf(t)))
			{
				return id;
			}
		}
		return -1;
	}

	private volatile int _seenClass = -1;
	private volatile int _seenLevel = -1;
	private volatile int _seenClan = -1;
	private volatile int _seenGrade = -1;

	/**
	 * Every bot tick: a new class (bought or earned) or a round level becomes a story event, the calling is re-checked and the
	 * strategy reconsidered.
	 */
	void watch(Player player)
	{
		final int cls = player.getPlayerClass().getId();
		final int level = player.getLevel();
		final int clan = player.getClanId();
		final int grade = AiSocial.weaponGrade(player);
		if (_seenClass < 0)
		{
			_seenClass = cls;
			_seenLevel = level;
			_seenClan = clan;
			_seenGrade = grade;
			return;
		}
		// Core 20.11 (LLM quiz «по событию»): a new clan (joined, left, kicked) and a new weapon grade (a goal reached) - strategy soon.
		if (clan != _seenClan)
		{
			_seenClan = clan;
			_due = true;
		}
		if (grade > _seenGrade)
		{
			_seenGrade = grade; // the highest grade seen: taking the weapon off for a moment is not a new goal
			_due = true;
		}
		if (cls != _seenClass)
		{
			_seenClass = cls;
			ensureCalling(player);
			_due = true;
			final String where = _bot.placeName();
			AiChronicle.note(_bot.getName(), _bot.getName() + persona().g(" принял", " приняла") + " новое звание — " + player.getPlayerClass() + (where.isEmpty() ? "" : " (" + where + ")"), 2);
			persona().addChapter(persona().g("Принял", "Приняла") + " звание " + player.getPlayerClass() + persona().g(" и сделал", " и сделала") + " ещё шаг к своему призванию.");
			persona().remember("получил профессию " + player.getPlayerClass(), null);
			persona().recallOnEvent(0.35, "profession"); // Core 18.11: a strong moment may bring a part of the past back.
		}
		if (level != _seenLevel)
		{
			final int old = _seenLevel;
			_seenLevel = level;
			if ((level > old) && ((level == 20) || (level == 40) || (level == 52) || (level == 61) || (level == 76) || (level == 56) || ((level % 10) == 0)))
			{
				_due = true;
				AiChronicle.note(_bot.getName(), _bot.getName() + persona().g(" закалился в боях и достиг ", " закалилась в боях и достигла ") + level + "-й ступени силы", (level >= 40) && ((level % 20) == 0) ? 2 : 1);
			}
		}
	}

	// ---------------------------------------------------------------- strategy axes (read by AiQuest, AiHunt, AiTrip, AiCombat)

	private String axis(String key, List<String> allowed, String def)
	{
		final String v = persona().career(key, "");
		return allowed.contains(v) ? v : def;
	}

	String route()
	{
		final AiPersona.Traits t = persona().traits();
		return axis("route", ROUTES, (t.curiosity() >= 0.55) || (t.greed() <= 0.4) ? "QUESTS" : "GRIND");
	}

	String risk()
	{
		final AiPersona.Traits t = persona().traits();
		return axis("risk", RISKS, t.bravery() >= 0.72 ? "BOLD" : t.bravery() <= 0.3 ? "SAFE" : "NORMAL");
	}

	String money()
	{
		final AiPersona.Traits t = persona().traits();
		return axis("money", MONEY, t.greed() >= 0.65 ? "SAVE" : t.greed() <= 0.3 ? "SPEND" : "BALANCED");
	}

	String professionMethod()
	{
		return axis("profession", PROFESSION, "AUTO");
	}

	String stance()
	{
		final AiPersona.Traits t = persona().traits();
		final String def = (t.aggression() >= 0.72) && (t.honor() < 0.5) ? "PREDATOR" : (t.aggression() <= 0.3) && (t.bravery() < 0.45) ? "PEACEFUL" : "DEFENSIVE";
		final String s = axis("stance", STANCES, def);
		return "PREDATOR".equals(s) && (t.aggression() < PREDATOR_AGGRESSION) ? "DEFENSIVE" : s;
	}

	/** Zone level shift for {@link AiHunt}: SAFE -2, BOLD +2. */
	int levelBias()
	{
		return switch (risk())
		{
			case "SAFE" -> -2;
			case "BOLD" -> 2;
			default -> 0;
		};
	}

	/** Share (%) of the free adena saved for crafts on every town trip ({@link AiBrain#planTrip}). */
	int saveShare()
	{
		return switch (money())
		{
			case "SAVE" -> 60;
			case "SPEND" -> 20;
			default -> AiBrain.SAVE_SHARE;
		};
	}

	/** {@code false}: only profession quests, no side quests ({@link AiQuest}). */
	boolean wantsSideQuests()
	{
		return "QUESTS".equals(route());
	}

	// ---------------------------------------------------------------- goals

	/** The bot died (any cause): strategy is reconsidered soon; deaths in the last hour are shown to the model. */
	void onDeath()
	{
		persona().recallOnEvent(0.15, "death"); // Core 18.11: on the edge of death the past comes back sometimes.
		synchronized (_deaths)
		{
			_deaths.addLast(System.currentTimeMillis());
			while (_deaths.size() > 20)
			{
				_deaths.removeFirst();
			}
		}
		// Core 20.11: a death by a player marks the strategy due itself (AiCombat.onKilledByPlayer); a monster - only a repeated one.
		if (deathsLastHour() >= DEATHS_TO_REPLAN)
		{
			_due = true;
		}
	}

	int deathsLastHour()
	{
		final long since = System.currentTimeMillis() - 3_600_000;
		synchronized (_deaths)
		{
			return (int) _deaths.stream().filter(t -> t > since).count();
		}
	}

	/** Something big happened (level of a profession, a class change, killed by a player, a new clan, a new weapon grade): strategy soon. */
	void markDue()
	{
		_due = true;
	}

	boolean strategyDue(long periodMs)
	{
		final long now = System.currentTimeMillis();
		if (!_spread)
		{
			// Core 20.11: the strategy is saved in the persona - after a restart it is not asked for 100 bots at once.
			_spread = true;
			if ((_lastStrategy == 0) && !persona().career("route", "").isEmpty())
			{
				_lastStrategy = now - periodMs + (long) (Math.random() * Math.min(periodMs, START_SPREAD_MS));
				_due = false;
			}
		}
		return (now - _lastStrategy) > (_due ? Math.min(periodMs, EVENT_GAP_MS) : periodMs);
	}

	/** Core 06.11: how long since the last strategy (never asked = the longest). */
	long strategyAge()
	{
		return _lastStrategy == 0 ? Long.MAX_VALUE : System.currentTimeMillis() - _lastStrategy;
	}

	void strategyStarted()
	{
		_lastStrategy = System.currentTimeMillis();
		_due = false;
	}

	/** Long goals with progress, one per line. */
	String goalsText(Player player)
	{
		final List<String> lines = new ArrayList<>();
		final int level = player.getLevel();
		final int tier = player.getPlayerClass().level();
		final int target = targetClass();
		final PlayerClass targetClass = target >= 0 ? PlayerClass.getPlayerClass(target) : null;
		if (tier < 2)
		{
			final int profLevel = tier == 0 ? 20 : 40;
			lines.add((tier + 1) + "-я профессия на пути к " + (targetClass == null ? "своему призванию" : targetClass) + ": уровень " + level + " из " + profLevel + (level >= profLevel ? " — пора!" : ""));
		}
		else if (tier == 2)
		{
			lines.add("3-я профессия с 76 уровня (" + (AiBrain.classManagerOpen() ? "у Менеджера профессий за " + AiBrain.professionFee(2) + " адены" : "за адену не продаётся, только квестами") + "): сейчас " + level + (level >= 76 ? " — пора!" : ""));
		}
		final Object[] key = targetClass == null ? null : KEY_MILESTONE.get(targetClass.getId());
		if (key != null)
		{
			lines.add("главная цель призвания: " + key[1] + " — с " + key[0] + " уровня (сейчас " + level + ")");
		}
		else
		{
			lines.add("стать настоящим мастером призвания (" + role().text + ") к 40 уровню, к 52 — опорой любого отряда");
		}
		final String grade = level < 20 ? "D" : level < 40 ? "C" : level < 52 ? "B" : level < 61 ? "A" : "S";
		final int nextGradeLevel = level < 20 ? 20 : level < 40 ? 40 : level < 52 ? 52 : level < 61 ? 61 : 76;
		lines.add("полный комплект " + grade + "-грейда к " + nextGradeLevel + " уровню (сейчас оружие грейда " + AiSocial.weaponGrade(player) + ")" + wishText());
		final long saved = warehouseAdena(player);
		lines.add("копилка на крафт: " + saved + " адены на складе");
		if (level >= 70)
		{
			lines.add("дворянство (ноблесс): цепочка поручений и рейд-боссы с 75 уровня");
		}
		switch (stance())
		{
			case "PREDATOR" -> lines.add("имя, от которого бледнеют: убийств невинных " + player.getPkKills() + ", побед в схватках " + player.getPvpKills());
			case "PEACEFUL" -> lines.add("пройти свой путь без лишней крови");
			default -> lines.add("защищать своих и карать красные имена: побед в схватках " + player.getPvpKills());
		}
		return "- " + String.join("\n- ", lines);
	}

	private String wishText()
	{
		final AiBrain.Wish wish = _bot.getGoals().getWish();
		return wish.targets().isEmpty() ? "" : "; цель крафта: " + String.join(" + ", wish.targets()) + ", не хватает " + wish.missing().size() + " видов материалов";
	}

	private static long warehouseAdena(Player player)
	{
		long sum = 0;
		for (Item item : player.getWarehouse().getItems())
		{
			if (item.getId() == 57)
			{
				sum += item.getCount();
			}
		}
		return sum;
	}

	/** The path in one paragraph for chat prompts: calling, target, current strategy and why. */
	String pathText(Player player)
	{
		final int target = targetClass();
		final StringBuilder sb = new StringBuilder();
		sb.append("призвание — ").append(role().text);
		if (target >= 0)
		{
			sb.append(", идёшь к профессии ").append(PlayerClass.getPlayerClass(target));
		}
		final String why = persona().career("why", "");
		if (!why.isEmpty())
		{
			sb.append(". Сейчас решил: ").append(why);
		}
		final String mood = persona().career("mood", "");
		if (!mood.isEmpty())
		{
			sb.append(" (настроение: ").append(mood).append(')');
		}
		sb.append(". Нрав в бою: ").append(switch (stance())
		{
			case "PREDATOR" -> "хищник — иногда сам нападаешь на слабых, не стесняясь крови";
			case "PEACEFUL" -> "миролюбив — первым не нападаешь, от сильных уходишь";
			default -> "защитник — за себя и своих встанешь, красных бьёшь";
		}).append('.');
		return sb.toString();
	}

	// ---------------------------------------------------------------- strategy prompt (AiLife sends it)

	/** Options with their price in words, for the strategy prompt. */
	String optionsText(Player player)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("route — QUESTS: кроме выгодных квестов ещё и мелкие поручения NPC (история, знакомства, но дольше) | GRIND: только выгодные квесты и квесты новичка, остальное время охота. Выгодные квесты и квесты на заряды для новичков делают все.\n");
		sb.append("risk — SAFE: места на 2 уровня легче (меньше смертей, меньше опыта) | NORMAL | BOLD: на 2 уровня сильнее (больше опыта и добычи, чаще смерть). Смертей за последний час: ").append(deathsLastHour()).append(".\n");
		sb.append("money — SAVE: 60% свободной адены в копилку на крафт | BALANCED: 40% | SPEND: 20%, остальное на снаряжение и расходники. Адена с собой: ").append(player.getAdena()).append(".\n");
		sb.append("profession — AUTO: решит расчёт | QUEST: заработать профессию поручениями (бесплатно, дольше) | BUY: купить у Менеджера профессий. ").append(_bot.getQuest().professionPlanText(player)).append('\n');
		sb.append("stance — PEACEFUL: первым не нападать, от сильных уходить | DEFENSIVE: защищать себя и своих, бить убийц с красным именем");
		if (persona().traits().aggression() >= PREDATOR_AGGRESSION)
		{
			sb.append(" | PREDATOR: иногда самому нападать на слабых в поле (красное имя, стража бьёт, вещи могут выпасть при смерти)");
		}
		sb.append(".\nСейчас выбрано: route ").append(route()).append(", risk ").append(risk()).append(", money ").append(money()).append(", profession ").append(professionMethod()).append(", stance ").append(stance()).append('.');
		return sb.toString();
	}

	String strategySchema()
	{
		final List<String> stances = persona().traits().aggression() >= PREDATOR_AGGRESSION ? STANCES : STANCES.subList(0, 2);
		return "{\"type\":\"object\",\"properties\":{" //
			+ "\"route\":{\"type\":\"string\",\"enum\":" + enumJson(ROUTES) + "}," //
			+ "\"risk\":{\"type\":\"string\",\"enum\":" + enumJson(RISKS) + "}," //
			+ "\"money\":{\"type\":\"string\",\"enum\":" + enumJson(MONEY) + "}," //
			+ "\"profession\":{\"type\":\"string\",\"enum\":" + enumJson(PROFESSION) + "}," //
			+ "\"stance\":{\"type\":\"string\",\"enum\":" + enumJson(stances) + "}," //
			+ "\"why\":{\"type\":\"string\",\"maxLength\":240}," //
			+ "\"mood\":{\"type\":\"string\",\"maxLength\":40}}," //
			+ "\"required\":[\"route\",\"risk\",\"money\",\"profession\",\"stance\",\"why\",\"mood\"]}";
	}

	private static String enumJson(List<String> values)
	{
		final StringBuilder sb = new StringBuilder("[");
		for (String v : values)
		{
			sb.append(sb.length() > 1 ? "," : "").append('"').append(v).append('"');
		}
		return sb.append(']').toString();
	}

	/** Applies the model's choice (every value checked against the allowed lists). */
	void applyStrategy(Object json)
	{
		final AiPersona p = persona();
		final String before = route() + "/" + risk() + "/" + money() + "/" + professionMethod() + "/" + stance();
		set(p, json, "route", ROUTES);
		set(p, json, "risk", RISKS);
		set(p, json, "money", MONEY);
		set(p, json, "profession", PROFESSION);
		set(p, json, "stance", p.traits().aggression() >= PREDATOR_AGGRESSION ? STANCES : STANCES.subList(0, 2));
		final String why = AiLlm.cleanup(AiData.getString(json, "why", ""));
		if ((why != null) && !why.isBlank())
		{
			p.setCareer("why", AiChronicle.cut(why, 240));
		}
		final String mood = AiLlm.cleanup(AiData.getString(json, "mood", ""));
		if ((mood != null) && !mood.isBlank())
		{
			p.setCareer("mood", AiChronicle.cut(mood, 40));
		}
		final String after = route() + "/" + risk() + "/" + money() + "/" + professionMethod() + "/" + stance();
		if (AiDebugLog.on(_bot.getName()))
		{
			AiDebugLog.log(_bot.getName(), "CAREER", "strategy chosen " + after + (before.equals(after) ? " (unchanged)" : " (was " + before + ")") + ", why: " + p.career("why", "") + ", mood: " + p.career("mood", ""));
		}
		if (!before.equals(after))
		{
			_bot.getQuest().careerChanged();
			_bot.event("career", "решил: " + p.career("why", after));
		}
	}

	private static void set(AiPersona p, Object json, String key, List<String> allowed)
	{
		final String v = AiData.getString(json, key, "").toUpperCase(Locale.ROOT);
		if (allowed.contains(v))
		{
			p.setCareer(key, v);
		}
	}

	private static int parseInt(String s, int def)
	{
		try
		{
			return Integer.parseInt(s.trim());
		}
		catch (Exception e)
		{
			return def;
		}
	}
}
