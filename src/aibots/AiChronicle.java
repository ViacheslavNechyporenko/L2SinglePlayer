/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The world canon (kb\world_lore.json) and the endless world chronicle written by the LLM (data\aibots\chronicle.json). No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * One story for the whole world (R4, ARCHITECTURE 18).
 * <ul>
 * <li><b>Canon</b> - {@code kb\world_lore.json}: gods, races, places, factions, the saga "Хроника Пробуждённых" with its plot threads.
 * Read on start and by {@code //aibot reload}. {@link #canonShort()} goes into every chat prompt.</li>
 * <li><b>Events</b> - bots report notable things ({@link #note}): a death by a player, a PK, a profession, a new friend or enemy, an oath
 * made in chat. They wait in {@code pending} until the next chapter.</li>
 * <li><b>Chapters</b> - {@link AiLife} asks the LLM (low priority) to turn the pending events into the next chapter of the saga in the
 * bard's voice, to move one or two plot threads and to give every hero of the chapter one line for his own biography.</li>
 * <li><b>Brawls</b> (Core 20.11, LLM quiz «склеивать драки»): deaths and fresh attacks at one place gather into one {@link Fight}; it becomes
 * ONE event after 3 min of quiet (or 20 min long): «бой у Rune Town: кланы A и B; пали 7 (...); больше всех сразил X (4)». On 19-20.11 a clan
 * brawl at Rune filled the queue with 56 of 60 «X пала от руки Y» and the chapters ran one after another.</li>
 * </ul>
 * Everything is saved to {@code data\aibots\chronicle.json} after every change (small file, atomic write).
 */
final class AiChronicle
{
	private static final Logger LOGGER = Logger.getLogger(AiChronicle.class.getName());
	private static final Path FILE = Path.of("data", "aibots", "chronicle.json");
	private static final int MAX_PENDING = 60;
	private static final int MAX_CHAPTERS = 400;

	/** One chapter of the chronicle. */
	record Chapter(int number, long time, String title, String text, List<String> heroes)
	{
	}

	/** Something that happened, waiting for the next chapter. Weight 1 (small) .. 5 (legend). */
	record Event(long time, String who, String text, int weight)
	{
	}

	private static volatile Object _lore;
	private static final List<Chapter> CHAPTERS = new ArrayList<>();
	private static final List<Event> PENDING = new ArrayList<>();
	private static final Map<String, String> THREADS = new LinkedHashMap<>(); // thread id -> latest development
	private static volatile long _lastChapterTime;

	/** Core 20.11: a brawl becomes one event after this long without a new death or attack ... */
	private static final long FIGHT_QUIET_MS = 180_000;
	/** ... or when it has gone on this long (a new brawl starts at the same place). */
	private static final long FIGHT_MAX_MS = 20 * 60_000L;
	/** Open brawls by place (not saved: a restart loses the brawl in progress). */
	private static final Map<String, Fight> FIGHTS = new LinkedHashMap<>();

	/** One brawl at one place. */
	private static final class Fight
	{
		final String place;
		final long start;
		long last;
		final Map<String, Integer> kills = new LinkedHashMap<>(); // killer -> kills
		final List<String> fallen = new ArrayList<>(); // victims in order (one may fall twice)
		final Set<String> clans = new LinkedHashSet<>();
		final Set<String> fighters = new LinkedHashSet<>();
		int attacks;
		String firstWho = "";
		String firstText = "";
		int firstWeight = 1;

		Fight(String place, long now)
		{
			this.place = place;
			start = now;
			last = now;
		}
	}

	private AiChronicle()
	{
	}

	// ---------------------------------------------------------------- load / save

	/** Reads the canon and the saved chronicle. Called by AiLife.init and //aibot reload. */
	static synchronized void load()
	{
		_lore = AiData.readKb("world_lore.json");
		if (_lore == null)
		{
			LOGGER.warning("AiChronicle: kb\\world_lore.json missing - bots talk without the world canon (run setup\\09).");
		}
		CHAPTERS.clear();
		PENDING.clear();
		THREADS.clear();
		for (Object t : AiData.getList(AiData.get(_lore, "saga"), "threads"))
		{
			THREADS.put(AiData.getString(t, "id", "?"), AiData.getString(t, "premise", ""));
		}
		try
		{
			if (Files.exists(FILE))
			{
				final Object json = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
				for (Object c : AiData.getList(json, "chapters"))
				{
					final List<String> heroes = new ArrayList<>();
					for (Object h : AiData.getList(c, "heroes"))
					{
						heroes.add(String.valueOf(h));
					}
					CHAPTERS.add(new Chapter(AiData.getInt(c, "n"), (long) AiData.getDouble(c, "time"), AiData.getString(c, "title", ""), AiData.getString(c, "text", ""), heroes));
				}
				for (Object e : AiData.getList(json, "pending"))
				{
					PENDING.add(new Event((long) AiData.getDouble(e, "time"), AiData.getString(e, "who", ""), AiData.getString(e, "text", ""), AiData.getInt(e, "weight")));
				}
				if (AiData.get(json, "threads") instanceof Map<?, ?> map)
				{
					for (Map.Entry<?, ?> e : map.entrySet())
					{
						THREADS.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
					}
				}
				_lastChapterTime = CHAPTERS.isEmpty() ? 0 : CHAPTERS.get(CHAPTERS.size() - 1).time();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiChronicle: cannot read " + FILE.toAbsolutePath() + " - starting a new chronicle: " + e.getMessage());
		}
		LOGGER.info("AiChronicle: canon " + (_lore == null ? "MISSING" : "loaded") + ", " + CHAPTERS.size() + " chapter(s), " + PENDING.size() + " pending event(s), " + THREADS.size() + " plot thread(s).");
	}

	private static synchronized void save()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		final List<Object> chapters = new ArrayList<>();
		for (Chapter c : CHAPTERS)
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("n", (double) c.number());
			m.put("time", (double) c.time());
			m.put("title", c.title());
			m.put("text", c.text());
			m.put("heroes", new ArrayList<Object>(c.heroes()));
			chapters.add(m);
		}
		final List<Object> pending = new ArrayList<>();
		for (Event e : PENDING)
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("time", (double) e.time());
			m.put("who", e.who());
			m.put("text", e.text());
			m.put("weight", (double) e.weight());
			pending.add(m);
		}
		root.put("chapters", chapters);
		root.put("pending", pending);
		root.put("threads", new LinkedHashMap<String, Object>(THREADS));
		writeAtomic(FILE, AiLlm.toJsonText(root));
	}

	/** Writes a file through a temporary copy, so a crash never leaves half a file. */
	static void writeAtomic(Path file, String text)
	{
		try
		{
			Files.createDirectories(file.getParent());
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			try
			{
				Files.writeString(file, text, StandardCharsets.UTF_8);
			}
			catch (Exception e2)
			{
				LOGGER.log(Level.WARNING, "AiChronicle: cannot write " + file.toAbsolutePath() + ": " + e2.getMessage());
			}
		}
	}

	// ---------------------------------------------------------------- canon

	static Object lore()
	{
		return _lore;
	}

	/** Short canon for every chat prompt (gods, era, conflicts), or "" without kb\world_lore.json. */
	static String canonShort()
	{
		return AiData.getString(_lore, "canon_short", "");
	}

	/**
	 * Core 18.11 (18.11 run: the chat model made up "Зал Света", "Лес Света", "дракон в Туманной пустыне"): the names of the real lands of
	 * the canon (world_lore.json "places"), comma-separated, for the rule "name only real places" of every chat prompt.
	 */
	static String placeNames()
	{
		final List<?> places = AiData.getList(_lore, "places");
		if (places == null)
		{
			return "";
		}
		final List<String> names = new ArrayList<>();
		for (Object o : places)
		{
			final String n = AiData.getString(o, "name", "");
			if (!n.isEmpty())
			{
				names.add(n);
			}
		}
		return String.join(", ", names);
	}

	/** Style rules of the chronicler (no game words, images instead of numbers). */
	static String style()
	{
		return AiData.getString(_lore, "style", "Пиши художественно, как летописец фэнтезийного мира.");
	}

	/** Race entry of the canon by Mobius {@code Race} name (HUMAN, ELF, DARK_ELF, ORC, DWARF), or {@code null}. */
	static Object race(String raceKey)
	{
		return AiData.get(AiData.get(_lore, "races"), raceKey);
	}

	/** Nature, values, speech and relations of the race in one paragraph (for persona prompts). */
	static String raceText(String raceKey)
	{
		final Object r = race(raceKey);
		if (r == null)
		{
			return "";
		}
		return AiData.getString(r, "nature", "") + " Ценности: " + AiData.getString(r, "values", "") + ". Речь: " + AiData.getString(r, "speech", "") + ". Отношение к другим: " + AiData.getString(r, "relations", "") + ".";
	}

	/** Core 03.12 (user quiz 03.12): a party refused for the old feud of elves and dark elves this often (else the feud is in words). */
	static final double FEUD_REFUSAL = 1.0 / 6;

	/** Core 03.12: the feud of the races goes into words; a party is refused for it rarely (the chat persona, after the race text). */
	static final String FEUD_RULE = " Вражда народов живёт в словах и подколках: в группу, на охоту и в бой рядом с ними ты идёшь, ворча; отказ из-за народа — редкость (примерно раз из шести).";

	/** Core 03.12: an elf and a dark elf (either way). */
	static boolean feud(Player a, Player b)
	{
		return (a != null) && (b != null) && feud(a.getRace().name(), b.getRace().name());
	}

	static boolean feud(String raceA, String raceB)
	{
		return ("ELF".equals(raceA) && "DARK_ELF".equals(raceB)) || ("DARK_ELF".equals(raceA) && "ELF".equals(raceB));
	}

	/** Core 03.12: why {@code me} would not go with the other race (a note, a whisper). */
	static String feudReason(Player me)
	{
		return "ELF".equals(me.getRace().name()) ? pickOne("с тёмными эльфами мой народ в одной группе не ходит", "тёмному эльфу спину не доверю") : pickOne("светлым эльфам я не служу щитом", "со светлыми - только на разных тропах");
	}

	/** Core 03.12: the refusal said to a live player who invited the bot. */
	static String feudRefusal(Player me)
	{
		return "ELF".equals(me.getRace().name()) ? pickOne("С тёмным эльфом в одной группе? Кровь моего народа против. Ищи своих.", "Нет. Тёмным я спину не подставляю.") : pickOne("Светлый зовёт меня в группу? Шилен бы посмеялась. Нет.", "Со светлыми не хожу. Не сегодня.");
	}

	/** Core 03.12: a line of the old feud when the bot joins a party with the other race in it, or {@code null} (half the time none). */
	static String feudInParty(Player me, java.util.Collection<Player> members)
	{
		boolean foe = false;
		for (Player m : members)
		{
			foe |= (m != me) && feud(me, m);
		}
		if (!foe || (java.util.concurrent.ThreadLocalRandom.current().nextInt(2) == 0))
		{
			return null;
		}
		return "ELF".equals(me.getRace().name()) ? pickOne("Тёмный эльф в группе... Ладно. Но спиной к тебе не встану.", "Иду. Хоть тут и пахнет Шилен.") : pickOne("Светлые здесь? Ладно, пригодятся - пусть лечат и не поют гимнов.", "Хм, светлый эльф. Посмотрим, чего стоит твоя хвалёная доблесть.");
	}

	private static String pickOne(String a, String b)
	{
		return java.util.concurrent.ThreadLocalRandom.current().nextBoolean() ? a : b;
	}

	/** Seeds of origin stories of the race (the bio job picks one per bot). */
	static List<String> originSeeds(String raceKey)
	{
		final List<String> seeds = new ArrayList<>();
		for (Object s : AiData.getList(race(raceKey), "origin_seeds"))
		{
			seeds.add(String.valueOf(s));
		}
		return seeds;
	}

	/** Canon text of a calling (role key in lower case: buffer, healer...), or "". */
	static String callingText(String role)
	{
		return AiData.getString(AiData.get(_lore, "callings"), role, "");
	}

	static String sagaTitle()
	{
		return AiData.getString(AiData.get(_lore, "saga"), "title", "Хроника");
	}

	static String sagaPrologue()
	{
		return AiData.getString(AiData.get(_lore, "saga"), "prologue", "");
	}

	static String chronicler()
	{
		return AiData.getString(AiData.get(_lore, "saga"), "chronicler", "Безымянный Бард");
	}

	/** Plot threads: "id «title»: premise / latest development" per line. */
	static synchronized String threadsText()
	{
		final StringBuilder sb = new StringBuilder();
		for (Object t : AiData.getList(AiData.get(_lore, "saga"), "threads"))
		{
			final String id = AiData.getString(t, "id", "?");
			sb.append("- ").append(id).append(" «").append(AiData.getString(t, "title", "")).append("»: ").append(THREADS.getOrDefault(id, AiData.getString(t, "premise", ""))).append('\n');
		}
		return sb.toString();
	}

	/** Seeds (possible developments) of a thread, for the chapter prompt. */
	static String threadSeeds()
	{
		final StringBuilder sb = new StringBuilder();
		for (Object t : AiData.getList(AiData.get(_lore, "saga"), "threads"))
		{
			final List<String> seeds = new ArrayList<>();
			for (Object s : AiData.getList(t, "seeds"))
			{
				seeds.add(String.valueOf(s));
			}
			sb.append("- ").append(AiData.getString(t, "id", "?")).append(": ").append(String.join("; ", seeds)).append('\n');
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- events and chapters

	/**
	 * Something worth the chronicle happened.
	 * @param who the hero (bot or player name)
	 * @param text what happened, in plain Russian, past tense ("пал от руки Vasya у Пещеры Крума")
	 * @param weight 1 small .. 5 legend; the chapter is written when enough weight gathers (AiLife)
	 */
	static synchronized void note(String who, String text, int weight)
	{
		if ((text == null) || text.isBlank())
		{
			return;
		}
		PENDING.add(new Event(System.currentTimeMillis(), who, text.trim(), Math.max(1, Math.min(5, weight))));
		while (PENDING.size() > MAX_PENDING)
		{
			// Drop the lightest oldest event first.
			int drop = 0;
			for (int i = 1; i < PENDING.size(); i++)
			{
				if (PENDING.get(i).weight() < PENDING.get(drop).weight())
				{
					drop = i;
				}
			}
			PENDING.remove(drop);
		}
		save();
		if (AiDebugLog.on(who))
		{
			AiDebugLog.log(who, "STORY", "chronicle event (weight " + weight + "): " + text + " - pending " + PENDING.size() + ", weight " + pendingWeight());
		}
	}

	// ---------------------------------------------------------------- brawls (Core 20.11)

	/**
	 * A death in a fight (a bot fell to a player or a bot, or a bot killed a player). Report each death once: from the victim if it is a
	 * bot, else from the killer.
	 * @param single the text of the event if this death stays the only one of the brawl ("X пала от руки Y у Rune Town")
	 * @param weight its weight then
	 */
	static synchronized void noteDeath(String victim, String victimClan, String killer, String killerClan, String place, String single, int weight)
	{
		final Fight f = fight(place);
		f.fallen.add(victim);
		f.kills.merge(killer, 1, Integer::sum);
		join(f, victim, victimClan);
		join(f, killer, killerClan);
		if (f.fallen.size() == 1)
		{
			f.firstWho = victim;
			f.firstText = single;
			f.firstWeight = weight;
		}
		if (AiDebugLog.on(victim) || AiDebugLog.on(killer))
		{
			AiDebugLog.log(AiDebugLog.on(victim) ? victim : killer, "STORY", "brawl at " + f.place + ": " + victim + " fell to " + killer + " (" + f.fallen.size() + " fallen so far, the chronicle gets one event when it ends)");
		}
	}

	/** A fresh attack in a fight (nobody fell yet). @param single the text if the brawl stays this one attack */
	static synchronized void noteAttack(String victim, String victimClan, String attacker, String attackerClan, String place, String single)
	{
		final Fight f = fight(place);
		f.attacks++;
		join(f, victim, victimClan);
		join(f, attacker, attackerClan);
		if ((f.attacks == 1) && f.fallen.isEmpty())
		{
			f.firstWho = victim;
			f.firstText = single;
			f.firstWeight = 1;
		}
	}

	/** Replaces a pending event that starts with {@code prefix} (a running war score) instead of adding one more. */
	static synchronized void noteLatest(String who, String prefix, String text, int weight)
	{
		PENDING.removeIf(e -> e.text().startsWith(prefix));
		note(who, text, weight);
	}

	private static Fight fight(String place)
	{
		final long now = System.currentTimeMillis();
		final String key = (place == null) || place.isBlank() ? "?" : place;
		Fight f = FIGHTS.get(key);
		if ((f != null) && ((now - f.last) > FIGHT_QUIET_MS || (now - f.start) > FIGHT_MAX_MS))
		{
			FIGHTS.remove(key);
			close(f);
			f = null;
		}
		if (f == null)
		{
			f = new Fight(key, now);
			FIGHTS.put(key, f);
		}
		f.last = now;
		return f;
	}

	private static void join(Fight f, String name, String clan)
	{
		if ((name != null) && !name.isBlank())
		{
			f.fighters.add(name);
		}
		if ((clan != null) && !clan.isBlank())
		{
			f.clans.add(clan);
		}
	}

	/** Brawls quiet for 3 min (or 20 min long) become events. Called before the pending events are read. */
	private static void closeFights()
	{
		final long now = System.currentTimeMillis();
		final List<String> done = new ArrayList<>();
		for (Map.Entry<String, Fight> e : FIGHTS.entrySet())
		{
			final Fight f = e.getValue();
			if (((now - f.last) > FIGHT_QUIET_MS) || ((now - f.start) > FIGHT_MAX_MS))
			{
				done.add(e.getKey());
			}
		}
		for (String key : done)
		{
			close(FIGHTS.remove(key));
		}
	}

	private static void close(Fight f)
	{
		if (f == null)
		{
			return; // Core 27.11j (error0.log 27.11 19:55, NPE): two threads closed the same fight - the other one already told it.
		}
		final int deaths = f.fallen.size();
		final String where = "?".equals(f.place) ? "" : " у " + f.place;
		if ((deaths <= 1) && (f.fighters.size() <= 2))
		{
			note(f.firstWho, f.firstText, f.firstWeight); // one attack or one death: told as before
			return;
		}
		final StringBuilder sb = new StringBuilder();
		sb.append(deaths == 0 ? "стычка" : "бой").append(where).append(": ");
		if (f.clans.size() >= 2)
		{
			sb.append("кланы ").append(String.join(" и ", new ArrayList<>(f.clans).subList(0, Math.min(3, f.clans.size()))));
		}
		else
		{
			final List<String> names = new ArrayList<>(f.fighters);
			sb.append(String.join(", ", names.subList(0, Math.min(4, names.size())))).append(names.size() > 4 ? " и другие" : "");
		}
		String who = f.firstWho;
		if (deaths == 0)
		{
			sb.append(", без потерь");
		}
		else
		{
			final List<String> fallen = new ArrayList<>(new LinkedHashSet<>(f.fallen));
			sb.append("; пали ").append(deaths).append(" (").append(String.join(", ", fallen.subList(0, Math.min(5, fallen.size())))).append(fallen.size() > 5 ? "…" : "").append(')');
			String top = null;
			int best = 0;
			for (Map.Entry<String, Integer> k : f.kills.entrySet())
			{
				if (k.getValue() > best)
				{
					best = k.getValue();
					top = k.getKey();
				}
			}
			if (top != null)
			{
				sb.append("; больше всех сразил ").append(top).append(" (").append(best).append(')');
				who = top;
			}
		}
		note(who, sb.toString(), deaths == 0 ? 1 : deaths <= 3 ? 3 : deaths <= 7 ? 4 : 5);
	}

	static synchronized int pendingWeight()
	{
		closeFights();
		int sum = 0;
		for (Event e : PENDING)
		{
			sum += e.weight();
		}
		return sum;
	}

	static synchronized List<Event> pending()
	{
		closeFights();
		return new ArrayList<>(PENDING);
	}

	static long lastChapterTime()
	{
		return _lastChapterTime;
	}

	/**
	 * Appends a chapter and removes the events used for it.
	 * @param used the events removed from pending
	 * @param threads thread id -> development (only known ids are kept)
	 */
	static synchronized Chapter addChapter(String title, String text, List<String> heroes, List<Event> used, Map<String, String> threads)
	{
		final Chapter chapter = new Chapter(CHAPTERS.size() + 1, System.currentTimeMillis(), title, text, heroes);
		CHAPTERS.add(chapter);
		while (CHAPTERS.size() > MAX_CHAPTERS)
		{
			CHAPTERS.remove(0);
		}
		PENDING.removeAll(used);
		for (Map.Entry<String, String> e : threads.entrySet())
		{
			if (THREADS.containsKey(e.getKey()) && !e.getValue().isBlank())
			{
				THREADS.put(e.getKey(), e.getValue());
			}
		}
		_lastChapterTime = chapter.time();
		save();
		LOGGER.info("AiChronicle: chapter " + chapter.number() + " «" + title + "» (" + heroes.size() + " hero(es), " + used.size() + " event(s)).");
		return chapter;
	}

	/**
	 * Saves up to three events from the rejected chapter that are still pending. Highest weight wins, with the newest first
	 * for equal weights. The chapter tells those events in chronological order and leaves the rest of the queue intact.
	 */
	static synchronized Chapter addFallbackChapter(List<Event> chosen)
	{
		final List<Event> used = chosen.stream().distinct().filter(PENDING::contains)
			.sorted(Comparator.comparingInt(Event::weight).thenComparingLong(Event::time).reversed()).limit(3)
			.sorted(Comparator.comparingLong(Event::time)).toList();
		if (used.isEmpty())
		{
			return null;
		}
		final String title = sagaTitle() + ", хроника событий " + (CHAPTERS.size() + 1);
		final String text = String.join("\n", used.stream().map(e -> e.who() + ": " + e.text()).toList());
		final List<String> heroes = used.stream().map(Event::who).distinct().toList();
		return addChapter(title, text, heroes, used, Map.of());
	}

	static synchronized List<Chapter> lastChapters(int n)
	{
		return new ArrayList<>(CHAPTERS.subList(Math.max(0, CHAPTERS.size() - n), CHAPTERS.size()));
	}

	/** Chapters where this hero appears (newest last), at most {@code n}. */
	static synchronized List<Chapter> chaptersOf(String hero, int n)
	{
		final List<Chapter> list = new ArrayList<>();
		for (Chapter c : CHAPTERS)
		{
			if (c.heroes().stream().anyMatch(h -> h.equalsIgnoreCase(hero)))
			{
				list.add(c);
			}
		}
		return list.subList(Math.max(0, list.size() - n), list.size());
	}

	/**
	 * The saga now, for chat prompts: title, the last chapter (shortened) and the plot threads in one line each.
	 * @param maxChars upper bound of the text
	 */
	static synchronized String digest(int maxChars)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("Сага «").append(sagaTitle()).append("». ");
		if (CHAPTERS.isEmpty())
		{
			sb.append(cut(sagaPrologue(), 380));
		}
		else
		{
			final Chapter last = CHAPTERS.get(CHAPTERS.size() - 1);
			sb.append("Последняя глава «").append(last.title()).append("»: ").append(cut(last.text(), 380));
		}
		sb.append(" Что тревожит мир: ");
		final List<String> lines = new ArrayList<>();
		for (Object t : AiData.getList(AiData.get(_lore, "saga"), "threads"))
		{
			final String id = AiData.getString(t, "id", "?");
			lines.add(AiData.getString(t, "title", id) + " — " + cut(THREADS.getOrDefault(id, ""), 90));
		}
		sb.append(String.join("; ", lines)).append('.');
		return cut(sb.toString(), maxChars);
	}

	static String cut(String text, int max)
	{
		if (text == null)
		{
			return "";
		}
		final String t = text.replace('\n', ' ').trim();
		if (t.length() <= max)
		{
			return t;
		}
		final int space = t.lastIndexOf(' ', max - 1);
		return t.substring(0, space > (max / 2) ? space : max - 1) + "…";
	}
}
