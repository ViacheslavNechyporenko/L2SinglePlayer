/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Who the bot is: character traits, race, calling, a fantasy biography that grows chapter by chapter, relations with every
 * person it met and memories. Saved to data\aibots\memory\<name>.json. No Mobius core API here.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The character behind a bot (R4, ARCHITECTURE 18).
 * <ul>
 * <li><b>Traits</b> 0..1 - aggression, greed, sociability, bravery, honor, curiosity - and swearing 0..2. Rolled once from the name and the
 * race (orcs braver and more honorable, dark elves more aggressive, dwarves greedier, elves swear less), then kept. They weigh the
 * calling ({@link AiCareer}), fights ({@link AiCombat}) and are told to the LLM in words.</li>
 * <li><b>Biography</b> - written by the LLM in the bard's voice at the first appearance (an origin seed of the race from the canon), then
 * every chronicle chapter adds a line ({@link #addChapter}); old lines are pressed into a legend by the LLM.</li>
 * <li><b>Relations</b> - per person (player or bot): affinity and trust -100..100, meetings, kills both ways, a grudge flag, up to
 * {@value #MAX_NOTES} remembered notes and the last lines of talk (summarized into a note by {@link AiLife}).</li>
 * <li><b>Memories</b> - the last {@value #MAX_MEMORIES} things worth remembering (died, killed someone, got a profession, an oath...).</li>
 * <li><b>Career</b> - the calling and the current strategy of {@link AiCareer} (key/value pairs).</li>
 * </ul>
 */
final class AiPersona
{
	private static final Logger LOGGER = Logger.getLogger(AiPersona.class.getName());
	static final Path DIR = Path.of("data", "aibots", "memory");
	static final int MAX_NOTES = 6;
	static final int MAX_TALK = 14;
	static final int MAX_MEMORIES = 24;
	static final int MAX_CHAPTERS = 10;
	/** ADR-0075 (run 16.12): a failed legend request of a bot is not repeated sooner (milliseconds); the other bots go on meanwhile. */
	static final long LEGEND_RETRY_MS = 1_800_000;
	/** Core 18.11: facts remembered about one person. */
	static final int MAX_FACTS = 12;
	private static final long SAVE_EVERY_MS = 60_000;
	private static final long ATTACK_FEELING_GAP_MS = 60_000;

	/** Character traits (0..1) and swearing (0 never, 1 to the point, 2 a lot). */
	record Traits(double aggression, double greed, double sociability, double bravery, double honor, double curiosity, int swearing)
	{
	}

	/**
	 * N1c: an ancestor of a past generation whose stories this bot heard ({@link AiLegacy}). {@code link} is who it was to the bot
	 * ("мать", "дед", "сослуживец"...) - the bot did not live that life, it retells it.
	 */
	record Heritage(String link, AiLegacy.Ancestor who)
	{
	}

	/** What the bot thinks of one person. Mutable, guarded by the persona. */
	static final class Relation
	{
		final String name;
		boolean bot;
		int affinity;
		int trust;
		int meetings;
		long lastSeen;
		long lastTalk;
		long lastAttackedMe;
		boolean grudge;
		int theyKilledMe;
		int iKilledThem;
		int unsummarized;
		final Deque<String> notes = new ArrayDeque<>();
		final Deque<String> talk = new ArrayDeque<>();
		/** Core 18.11: what this person told about itself (the conversation's "learned"), newest last. */
		final Deque<String> facts = new ArrayDeque<>();
		/** Core 18.11: the parts of the bot's past (AiDossier section keys) already told to this person. */
		final java.util.Set<String> told = new java.util.LinkedHashSet<>();
		/** Core 18.11: where they talk(ed) in this / the last meeting (the activity of the bot) and about what. */
		String lastPlace = "";
		String lastTopic = "";
		/** Core 18.11: the meeting before this one - when, where, about what (rotated by {@link AiPersona#talk} at a new meeting). */
		long prevTalkAt;
		String prevPlace = "";
		String prevTopic = "";
		/** Core 18.11: the gap before the current meeting and whether the bot greeted already (AiLlm.converse). */
		long gapBefore;
		boolean greeted;

		Relation(String name)
		{
			this.name = name;
		}

		/** "друг", "враг"... by affinity and history. */
		String label()
		{
			if (grudge && (affinity < 0))
			{
				return theyKilledMe > 0 ? "кровный враг" : "враг";
			}
			if (affinity >= 60)
			{
				return "близкий друг";
			}
			if (affinity >= 25)
			{
				return "друг";
			}
			if (affinity >= 8)
			{
				return "приятель";
			}
			if (affinity <= -40)
			{
				return "враг";
			}
			if (affinity <= -10)
			{
				return "неприятный тип";
			}
			return meetings > 1 ? "знакомый" : "незнакомец";
		}
	}

	/** One memory line. */
	record Memory(long time, String text, String about)
	{
	}

	private final String _name;
	private final Path _file;
	private volatile String _race = "HUMAN";
	private volatile boolean _female;
	private volatile Traits _traits;
	private volatile String _origin = "";
	private volatile String _bio = "";
	private volatile String _motto = "";
	private volatile String _speech = "";
	private volatile String _legend = "";
	private final Deque<String> _chapters = new ArrayDeque<>();
	private final Map<String, Relation> _relations = new ConcurrentHashMap<>();
	private final Deque<Memory> _memories = new ArrayDeque<>();
	private final Map<String, String> _career = new ConcurrentHashMap<>();
	/** N1c: 1-2 ancestors of a past generation (set once, when the character is created). */
	private final List<Heritage> _heritage = new java.util.concurrent.CopyOnWriteArrayList<>();
	/** Core 18.11: the past of the bot (AiDossier), assembled on the first entry. */
	private volatile AiDossier _dossier;
	private volatile boolean _dirty;
	private volatile long _lastSave;
	private volatile long _bioTriedAt;
	/** ADR-0075 (run 16.12): when the last legend request of this bot failed (0 - it did not). Memory only, not in the file. */
	private volatile long _legendFailedAt;

	private AiPersona(String name)
	{
		_name = name;
		_file = DIR.resolve(name.toLowerCase(Locale.ROOT) + ".json");
	}

	/** Loads the saved persona of {@code name}, or a new empty one (traits come with {@link #init}). */
	static AiPersona load(String name)
	{
		final AiPersona p = new AiPersona(name);
		try
		{
			if (Files.exists(p._file))
			{
				p.read(AiData.parseJson(Files.readString(p._file, StandardCharsets.UTF_8)));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPersona: cannot read " + p._file.toAbsolutePath() + " - new persona for " + name + ": " + e.getMessage());
		}
		return p;
	}

	/**
	 * Sets race and sex (they never change) and rolls traits the first time.
	 * @param raceKey Mobius Race name (HUMAN, ELF, DARK_ELF, ORC, DWARF)
	 */
	synchronized void init(String raceKey, boolean female)
	{
		final boolean changed = !raceKey.equals(_race) || (female != _female) || (_traits == null);
		_race = raceKey;
		_female = female;
		if (_traits == null)
		{
			_traits = roll(_name, raceKey);
			final List<String> seeds = AiChronicle.originSeeds(raceKey);
			_origin = seeds.isEmpty() ? "" : seeds.get(Math.floorMod(_name.toLowerCase(Locale.ROOT).hashCode() * 17, seeds.size()));
			LOGGER.info("AiPersona: " + _name + " (" + raceKey + ") traits " + _traits + ", origin «" + _origin + "»");
		}
		if (changed)
		{
			_dirty = true;
			save();
		}
	}

	/** Traits from the name (stable) shifted by race tendencies. */
	static Traits roll(String name, String race)
	{
		final Random r = new Random(name.toLowerCase(Locale.ROOT).hashCode() * 7919L);
		double aggression = 0.2 + (r.nextDouble() * 0.6);
		double greed = 0.2 + (r.nextDouble() * 0.6);
		double sociability = 0.2 + (r.nextDouble() * 0.6);
		double bravery = 0.2 + (r.nextDouble() * 0.6);
		double honor = 0.2 + (r.nextDouble() * 0.6);
		double curiosity = 0.2 + (r.nextDouble() * 0.6);
		int swearing = r.nextInt(3);
		switch (race)
		{
			case "ORC" ->
			{
				bravery += 0.2;
				honor += 0.2;
				aggression += 0.1;
				swearing = Math.min(2, swearing + 1);
			}
			case "DARK_ELF" ->
			{
				aggression += 0.15;
				honor -= 0.15;
				curiosity += 0.05;
			}
			case "DWARF" ->
			{
				greed += 0.2;
				curiosity += 0.1;
				sociability -= 0.05;
			}
			case "ELF" ->
			{
				aggression -= 0.15;
				honor += 0.1;
				swearing = Math.max(0, swearing - 1);
			}
			default ->
			{
				curiosity += 0.05;
			}
		}
		return new Traits(clamp(aggression), clamp(greed), clamp(sociability), clamp(bravery), clamp(honor), clamp(curiosity), swearing);
	}

	private static double clamp(double v)
	{
		return Math.round(Math.max(0.05, Math.min(0.95, v)) * 100) / 100.0;
	}

	// ---------------------------------------------------------------- getters

	String getName()
	{
		return _name;
	}

	/** Grammatical gender: {@code male} or {@code female} form of a word ("пал" / "пала"). */
	String g(String male, String female)
	{
		return _female ? female : male;
	}

	String race()
	{
		return _race;
	}

	boolean isFemale()
	{
		return _female;
	}

	Traits traits()
	{
		final Traits t0 = _traits;
		final Traits t = t0 != null ? t0 : roll(_name, _race);
		final AiDossier d = _dossier;
		if (d == null)
		{
			return t;
		}
		// Core 18.11 (quiz: «цель — перевес, а не приказ»): the goal of the bot's life leans each trait by at most 0.1.
		return new Traits(clamp(t.aggression() + d.shift("aggression")), clamp(t.greed() + d.shift("greed")), clamp(t.sociability() + d.shift("sociability")), clamp(t.bravery() + d.shift("bravery")), clamp(t.honor() + d.shift("honor")), clamp(t.curiosity() + d.shift("curiosity")), t.swearing());
	}

	// ---------------------------------------------------------------- Core 18.11: the dossier

	AiDossier dossier()
	{
		return _dossier;
	}

	void setDossier(AiDossier d)
	{
		_dossier = d;
		_dirty = true;
	}

	/**
	 * Core 18.11: with {@code chance} the next forgotten part of the past comes back (a death, a profession, meeting kin) - a memory
	 * "вспомнил[а]..." and a line for the chronicle.
	 * @return the section, or {@code null}
	 */
	AiDossier.Section recallOnEvent(double chance, String why)
	{
		final AiDossier d = _dossier;
		if ((d == null) || (Math.random() >= chance))
		{
			return null;
		}
		final AiDossier.Section s = d.recallNext();
		if (s != null)
		{
			onRecalled(s, why);
		}
		return s;
	}

	/** Core 18.11: the parts of the past due at this level come back. */
	List<AiDossier.Section> recallByLevel(int level)
	{
		final AiDossier d = _dossier;
		if (d == null)
		{
			return List.of();
		}
		final List<AiDossier.Section> list = d.recallByLevel(level);
		for (AiDossier.Section s : list)
		{
			onRecalled(s, "level " + level);
		}
		return list;
	}

	private void onRecalled(AiDossier.Section s, String why)
	{
		remember(g("вспомнил", "вспомнила") + " из прошлого (" + s.title().toLowerCase(Locale.ROOT) + "): " + s.text, "");
		AiChronicle.note(_name, _name + g(" вспомнил", " вспомнила") + " обрывок прошлого — " + s.title().toLowerCase(Locale.ROOT) + ".", "secret".equals(s.key) ? 2 : 1);
		LOGGER.info("AiPersona: " + _name + " recalled \"" + s.title() + "\" (" + why + ").");
		if (AiDebugLog.on(_name))
		{
			AiDebugLog.log(_name, "STORY", "RECALLED " + s.key + " (" + why + "): " + s.text);
		}
		_dirty = true;
	}

	/** Core 18.11: a fact the person told about itself (the conversation's "learned"); duplicates and near-duplicates are skipped. */
	void learned(String who, String fact)
	{
		if ((who == null) || (fact == null) || fact.isBlank() || who.equalsIgnoreCase(_name))
		{
			return;
		}
		final String f = AiChronicle.cut(fact.trim(), 160);
		final Relation r = relation(who);
		synchronized (r)
		{
			for (String old : r.facts)
			{
				if (AiLlm.repeats(f, List.of(old)) != null)
				{
					return;
				}
			}
			r.facts.addLast(f);
			while (r.facts.size() > MAX_FACTS)
			{
				r.facts.removeFirst();
			}
		}
		_dirty = true;
	}

	/** Core 18.11: the bot greeted {@code who} at this meeting (AiLlm.converse asks once a meeting). */
	void greeted(String who)
	{
		final Relation r = relation(who);
		synchronized (r)
		{
			r.greeted = true;
		}
	}

	/** Core 18.11: a part of the bot's past was told to {@code who} (not told twice). */
	void told(String who, String sectionKey)
	{
		final Relation r = relation(who);
		synchronized (r)
		{
			r.told.add(sectionKey);
		}
		_dirty = true;
	}

	/** Core 18.11: where and about what they talked last (for "в прошлый раз у Гирана мы говорили о..."). */
	void lastTalk(String who, String place, String topic)
	{
		final Relation r = relation(who);
		synchronized (r)
		{
			if ((place != null) && !place.isBlank())
			{
				r.lastPlace = place;
			}
			if ((topic != null) && !topic.isBlank())
			{
				r.lastTopic = AiChronicle.cut(topic, 120);
			}
		}
		_dirty = true;
	}

	String bio()
	{
		return _bio;
	}

	String motto()
	{
		return _motto;
	}

	String origin()
	{
		return _origin;
	}

	String legend()
	{
		return _legend;
	}

	synchronized List<String> chapters()
	{
		return new ArrayList<>(_chapters);
	}

	String career(String key, String def)
	{
		return _career.getOrDefault(key, def);
	}

	void setCareer(String key, String value)
	{
		if (!value.equals(_career.put(key, value)))
		{
			_dirty = true;
		}
	}

	/** R4-fix P1: a lesson a player gave in words ("не ходи туда") - kept in the career map, shown in every chat prompt (last 5). */
	void addLesson(String from, String lesson)
	{
		final List<String> lessons = new ArrayList<>(lessons());
		if (lessons.stream().anyMatch(l -> l.startsWith(AiChronicle.cut(lesson.replace("|", "/"), 120))))
		{
			return;
		}
		lessons.add(AiChronicle.cut(lesson.replace("|", "/"), 120) + " (" + from + ")");
		while (lessons.size() > (AiModels.cloud(_name) ? 12 : 5)) // ADR-0094: the cloud model learns the words of its player.
		{
			lessons.remove(0);
		}
		setCareer("lessons", String.join("|", lessons));
	}

	List<String> lessons()
	{
		final String raw = career("lessons", "");
		return raw.isEmpty() ? List.of() : List.of(raw.split("\\|"));
	}

	/** Race in words, grammatical gender included: "тёмная эльфийка", "орк". */
	String raceWord()
	{
		return switch (_race)
		{
			case "ELF" -> _female ? "эльфийка" : "эльф";
			case "DARK_ELF" -> _female ? "тёмная эльфийка" : "тёмный эльф";
			case "ORC" -> _female ? "орчиха" : "орк";
			case "DWARF" -> _female ? "гномка" : "гном";
			default -> _female ? "женщина из рода людей" : "человек";
		};
	}

	/** Traits in words for prompts. */
	String traitsText()
	{
		final Traits t = traits();
		final List<String> words = new ArrayList<>();
		words.add(t.aggression() >= 0.7 ? "вспыльчивый и задиристый" : t.aggression() <= 0.3 ? "миролюбивый" : "сдержанный, но в обиду себя не даст");
		words.add(t.greed() >= 0.7 ? "жадный до золота, торгуется за каждую монету" : t.greed() <= 0.3 ? "щедрый, деньги не считает" : "бережливый");
		words.add(t.sociability() >= 0.7 ? "болтливый, любит компанию" : t.sociability() <= 0.3 ? "нелюдимый и немногословный" : "общается, когда есть повод");
		words.add(t.bravery() >= 0.7 ? "отчаянно смелый" : t.bravery() <= 0.3 ? "осторожный, не лезет на рожон" : "смелый в меру");
		words.add(t.honor() >= 0.7 ? "держит слово, презирает подлость" : t.honor() <= 0.3 ? "без особой чести, может ударить в спину" : "честен со своими");
		if (t.curiosity() >= 0.7)
		{
			words.add("любопытный, расспрашивает о мире и тайнах");
		}
		final String w = String.join(", ", words);
		return _female ? w.replace("вспыльчивый", "вспыльчивая").replace("задиристый", "задиристая").replace("миролюбивый", "миролюбивая").replace("сдержанный", "сдержанная").replace("жадный", "жадная").replace("щедрый", "щедрая").replace("бережливый", "бережливая").replace("болтливый", "болтливая").replace("нелюдимый", "нелюдимая").replace("немногословный", "немногословная").replace("смелый", "смелая").replace("осторожный", "осторожная").replace("честен", "честна").replace("любопытный", "любопытная") : w;
	}

	String swearingText()
	{
		return switch (traits().swearing())
		{
			case 0 -> "не матерится (ругается образно, без мата)";
			case 1 -> "может выругаться матом, когда задели или есть повод";
			default -> "матерится легко и часто, но к месту";
		};
	}

	// ---------------------------------------------------------------- biography

	boolean needsBio()
	{
		return _bio.isBlank() && ((System.currentTimeMillis() - _bioTriedAt) > 600_000);
	}

	void bioTried()
	{
		_bioTriedAt = System.currentTimeMillis();
	}

	synchronized void setBio(String bio, String motto, String speech)
	{
		_bio = bio.trim();
		if ((motto != null) && !motto.isBlank())
		{
			_motto = motto.trim();
		}
		if ((speech != null) && !speech.isBlank())
		{
			_speech = speech.trim();
		}
		_dirty = true;
		save();
	}

	/** A new line of the biography (from a chronicle chapter or a big personal event). */
	synchronized void addChapter(String line)
	{
		if ((line == null) || line.isBlank())
		{
			return;
		}
		_chapters.addLast(line.trim());
		_dirty = true;
	}

	/** More than {@value #MAX_CHAPTERS} lines: the oldest half should be pressed into the legend ({@link AiLife}). */
	synchronized boolean needsLegend()
	{
		return legendDue(_chapters.size(), _legendFailedAt, System.currentTimeMillis());
	}

	/** ADR-0075 (run 16.12): the rule of {@link #needsLegend} - enough chapters and no failed request within {@value #LEGEND_RETRY_MS} ms. */
	static boolean legendDue(int chapters, long failedAt, long now)
	{
		return (chapters > MAX_CHAPTERS) && ((failedAt == 0) || ((now - failedAt) >= LEGEND_RETRY_MS));
	}

	/** ADR-0075 (run 16.12): the legend request of this bot gave nothing - it waits {@value #LEGEND_RETRY_MS} ms. */
	void legendFailed()
	{
		_legendFailedAt = System.currentTimeMillis();
	}

	/**
	 * The chapters to be pressed into the legend now: from the oldest half, the oldest first, as many as fit {@code maxChars}.
	 * ADR-0075 (run 16.12): was the whole half - 260 chapters of Ralis made a prompt longer than the model's context.
	 */
	synchronized List<String> oldChapters(int maxChars)
	{
		return legendPortion(new ArrayList<>(_chapters), maxChars);
	}

	/** ADR-0075 (run 16.12): the rule of {@link #oldChapters}. Never empty when there is an oldest half: one chapter goes even if it is longer. */
	static List<String> legendPortion(List<String> chapters, int maxChars)
	{
		final List<String> portion = new ArrayList<>();
		int chars = 0;
		for (String chapter : chapters.subList(0, chapters.size() / 2))
		{
			chars += chapter.length() + 1; // One space between the chapters.
			if (!portion.isEmpty() && (chars > maxChars))
			{
				break;
			}
			portion.add(chapter);
		}
		return portion;
	}

	/**
	 * Replaces the given (oldest) chapters with the new legend; the other ones stay.
	 * @return ADR-0075 (run 16.12): {@code false} if these chapters are not the oldest ones any more (pressed already) - nothing changes
	 */
	synchronized boolean setLegend(String legend, List<String> pressed)
	{
		if (!dropPressed(_chapters, pressed))
		{
			return false;
		}
		_legend = legend.trim();
		_legendFailedAt = 0;
		_dirty = true;
		return true;
	}

	/** ADR-0075 (run 16.12): removes exactly {@code pressed} from the head of {@code chapters}; all of them or nothing. */
	static boolean dropPressed(Deque<String> chapters, List<String> pressed)
	{
		if (pressed.isEmpty() || (chapters.size() < pressed.size()) || !new ArrayList<>(chapters).subList(0, pressed.size()).equals(pressed))
		{
			return false;
		}
		for (int i = 0; i < pressed.size(); i++)
		{
			chapters.pollFirst();
		}
		return true;
	}

	/** Biography for prompts: bio + legend + last lines, cut to {@code max} chars. */
	synchronized String storyText(int max)
	{
		final StringBuilder sb = new StringBuilder();
		if (_dossier != null)
		{
			// Core 18.11: the past is the dossier (chatPersona "Твоё прошлое"); here only what happened after the Awakening.
			sb.append(g("Проснулся", "Проснулась")).append(" Пробуждённым, и память о прошлом возвращается кусками.");
		}
		else if (!_bio.isBlank())
		{
			sb.append(_bio);
		}
		else if (!_origin.isBlank())
		{
			sb.append("Происхождение: ").append(_origin).append(". ").append(g("Проснулся", "Проснулась")).append(" в деревне своего народа, помня лишь имя и сон о песне над тёмной водой.");
		}
		if (!_legend.isBlank())
		{
			sb.append(" Былое: ").append(_legend);
		}
		if (!_chapters.isEmpty())
		{
			final List<String> list = new ArrayList<>(_chapters);
			sb.append(" Недавно: ").append(String.join(" ", list.subList(Math.max(0, list.size() - 3), list.size())));
		}
		return AiChronicle.cut(sb.toString(), max);
	}

	// ---------------------------------------------------------------- relations

	Relation relation(String name)
	{
		return _relations.computeIfAbsent(name.toLowerCase(Locale.ROOT), k -> new Relation(name));
	}

	/** @return the relation or {@code null} if never met */
	Relation known(String name)
	{
		return name == null ? null : _relations.get(name.toLowerCase(Locale.ROOT));
	}

	int affinity(String name)
	{
		final Relation r = known(name);
		return r == null ? 0 : r.affinity;
	}

	/** A line of talk heard from / said to {@code who} (kept for the memory summary). */
	void talk(String who, boolean whoIsBot, String speaker, String text)
	{
		if ((who == null) || who.equalsIgnoreCase(_name) || (text == null) || text.isBlank())
		{
			return;
		}
		final Relation r = relation(who);
		synchronized (r)
		{
			final long now = System.currentTimeMillis();
			r.bot = whoIsBot;
			if ((now - r.lastTalk) > 600_000)
			{
				r.meetings++;
				// Core 18.11: a new meeting - the last one becomes "the meeting before" (for «в прошлый раз у Гирана...»).
				r.gapBefore = r.lastTalk > 0 ? now - r.lastTalk : 0;
				r.greeted = false;
				if (r.lastTalk > 0)
				{
					r.prevTalkAt = r.lastTalk;
					r.prevPlace = r.lastPlace;
					r.prevTopic = r.lastTopic;
				}
				r.lastPlace = "";
				r.lastTopic = "";
			}
			r.lastTalk = now;
			r.lastSeen = now;
			r.talk.addLast(speaker + ": " + AiChronicle.cut(text, 200));
			while (r.talk.size() > MAX_TALK)
			{
				r.talk.removeFirst();
			}
			r.unsummarized++;
		}
		_dirty = true;
	}

	/** Feeling about the last line of {@code who} (from the chat decision): small affinity change. */
	void feel(String who, String feeling)
	{
		if ((who == null) || (feeling == null))
		{
			return;
		}
		final int delta = switch (feeling)
		{
			case "рад" -> 3;
			case "тронут" -> 5;
			case "раздражён" -> -4;
			case "оскорблён" -> -12;
			case "в ярости" -> -20;
			case "напуган" -> -3;
			default -> 0;
		};
		if (delta != 0)
		{
			adjust(who, delta, delta < 0 ? delta / 2 : 1, null);
		}
	}

	/**
	 * Changes affinity / trust (clamped to -100..100) and optionally remembers a note about the person.
	 * @return {@code true} when the note was kept; a note that loops or repeats one already kept is not (ADR-0090, AiEcho)
	 */
	boolean adjust(String who, int affinity, int trust, String note)
	{
		boolean kept = false;
		final Relation r = relation(who);
		synchronized (r)
		{
			r.affinity = Math.max(-100, Math.min(100, r.affinity + affinity));
			r.trust = Math.max(-100, Math.min(100, r.trust + trust));
			if (r.affinity <= -40)
			{
				r.grudge = true;
			}
			else if (r.affinity >= 10)
			{
				r.grudge = false;
			}
			final String cut = (note == null) || note.isBlank() ? null : AiChronicle.cut(note, 180);
			if ((cut != null) && AiEcho.fresh(cut, r.notes))
			{
				r.notes.addLast(cut);
				kept = true;
				while (r.notes.size() > MAX_NOTES)
				{
					r.notes.removeFirst();
				}
			}
		}
		_dirty = true;
		return kept;
	}

	/**
	 * A player (or his pet) hit this bot outside a duel / event. Affinity drops once per minute per attacker.
	 * @return {@code true} if this is a new attack (not the same fight)
	 */
	boolean onAttackedBy(String who, boolean whoIsBot)
	{
		final Relation r = relation(who);
		final long now = System.currentTimeMillis();
		synchronized (r)
		{
			r.bot = whoIsBot;
			r.lastSeen = now;
			if ((now - r.lastAttackedMe) < ATTACK_FEELING_GAP_MS)
			{
				r.lastAttackedMe = now;
				return false;
			}
			r.lastAttackedMe = now;
		}
		adjust(who, -25, -30, "напал на меня без причины");
		return true;
	}

	boolean attackedRecentlyBy(String who, long withinMs)
	{
		final Relation r = known(who);
		return (r != null) && ((System.currentTimeMillis() - r.lastAttackedMe) < withinMs);
	}

	void onKilledBy(String who, String where)
	{
		final Relation r = relation(who);
		synchronized (r)
		{
			r.theyKilledMe++;
			r.grudge = true;
		}
		adjust(who, -35, -40, "убил меня" + (where.isEmpty() ? "" : " у " + where));
		remember(g("пал", "пала") + " от руки " + who + (where.isEmpty() ? "" : " у " + where) + " и " + g("поклялся", "поклялась") + " не забыть этого", who);
	}

	void onKilled(String who, boolean innocent, String where)
	{
		final Relation r = relation(who);
		synchronized (r)
		{
			r.iKilledThem++;
		}
		adjust(who, innocent ? -10 : 5, -10, innocent ? g("я убил", "я убила") + " его, хоть он и не нападал" : g("я убил", "я убила") + " его в бою");
		remember((innocent ? g("пролил невинную кровь: убил ", "пролила невинную кровь: убила ") : g("сразил в бою ", "сразила в бою ")) + who + (where.isEmpty() ? "" : " у " + where), who);
	}

	/** Relation in words for the chat prompt (empty for a stranger). */
	String relationText(String who)
	{
		final Relation r = known(who);
		if (r == null)
		{
			return who + " — незнакомец, вы раньше не встречались.";
		}
		synchronized (r)
		{
			final StringBuilder sb = new StringBuilder();
			sb.append(who).append(" для тебя — ").append(r.label()).append(" (симпатия ").append(r.affinity).append(", доверие ").append(r.trust).append(", встреч ").append(Math.max(1, r.meetings)).append(')');
			if (r.theyKilledMe > 0)
			{
				sb.append(", убивал тебя ").append(r.theyKilledMe).append(" раз");
			}
			if (r.iKilledThem > 0)
			{
				sb.append(", ты убивал его ").append(r.iKilledThem).append(" раз");
			}
			final AiDossier d = _dossier;
			final String kin = d == null ? null : d.kinOf(who);
			if (kin != null)
			{
				sb.append(", это тво").append(kin.contains("сестра") ? "я " : "й ").append(kin).append(" по крови");
			}
			if (!r.notes.isEmpty())
			{
				sb.append(". Помнишь о нём: ").append(String.join("; ", r.notes));
			}
			if (!r.facts.isEmpty())
			{
				sb.append(". Знаешь о нём с его слов: ").append(String.join("; ", r.facts));
			}
			// Core 18.11: the meeting before - before this line was recorded it is the "last" one, after - the "prev" one.
			final boolean ongoing = (System.currentTimeMillis() - r.lastTalk) < 600_000;
			final long at = ongoing ? r.prevTalkAt : r.lastTalk;
			final String place = ongoing ? r.prevPlace : r.lastPlace;
			final String topic = ongoing ? r.prevTopic : r.lastTopic;
			if ((at > 0) && (!place.isEmpty() || !topic.isEmpty()))
			{
				sb.append(". Прошлая встреча (").append(ago(at)).append(place.isEmpty() ? "" : ", ты тогда: " + place).append(')').append(topic.isEmpty() ? "" : " — говорили о: " + topic);
			}
			if (ongoing && !r.lastTopic.isEmpty())
			{
				sb.append(". Сейчас говорите о: ").append(r.lastTopic);
			}
			return sb.append('.').toString();
		}
	}

	/** People the bot knows best and worst (for strategy and bio prompts). */
	String peopleText(int max)
	{
		final List<Relation> list = new ArrayList<>(_relations.values());
		list.sort(Comparator.comparingInt((Relation r) -> -Math.abs(r.affinity)));
		final List<String> lines = new ArrayList<>();
		for (Relation r : list)
		{
			if ((lines.size() >= max) || (Math.abs(r.affinity) < 8))
			{
				break;
			}
			lines.add(r.name + " — " + r.label());
		}
		return String.join(", ", lines);
	}

	/** A relation whose talk should be summarized into a memory now (6+ new lines, or 2+ and 3 min of silence), or {@code null}. */
	Relation talkReady()
	{
		final long now = System.currentTimeMillis();
		for (Relation r : _relations.values())
		{
			synchronized (r)
			{
				if ((r.unsummarized >= 6) || ((r.unsummarized >= 2) && ((now - r.lastTalk) > 180_000)))
				{
					return r;
				}
			}
		}
		return null;
	}

	/** Talk lines of a relation (oldest first) and marks them summarized. */
	List<String> takeTalk(Relation r)
	{
		synchronized (r)
		{
			r.unsummarized = 0;
			return new ArrayList<>(r.talk);
		}
	}

	// ---------------------------------------------------------------- memories

	void remember(String text, String about)
	{
		synchronized (_memories)
		{
			_memories.addLast(new Memory(System.currentTimeMillis(), AiChronicle.cut(text, 200), about == null ? "" : about));
			while (_memories.size() > MAX_MEMORIES)
			{
				_memories.removeFirst();
			}
		}
		_dirty = true;
	}

	/** The last memories as text, newest last; with {@code about} only those about that person first. */
	String memoriesText(int max, String about)
	{
		final List<String> lines = new ArrayList<>();
		synchronized (_memories)
		{
			final List<Memory> list = new ArrayList<>(_memories);
			for (int i = list.size() - 1; (i >= 0) && (lines.size() < max); i--)
			{
				final Memory m = list.get(i);
				if ((about == null) || m.about().equalsIgnoreCase(about))
				{
					lines.add(0, ago(m.time()) + ": " + m.text());
				}
			}
		}
		return String.join("; ", lines);
	}

	private static String ago(long time)
	{
		final long minutes = (System.currentTimeMillis() - time) / 60_000;
		if (minutes < 60)
		{
			return minutes < 2 ? "только что" : minutes + " мин назад";
		}
		final long hours = minutes / 60;
		return hours < 24 ? hours + " ч назад" : (hours / 24) + " дн назад";
	}

	// ---------------------------------------------------------------- prompt

	/**
	 * The persona block of every chat prompt: who the bot is in the world, how it speaks, its story, its path and what it
	 * thinks of the person it talks to. The world canon and the saga come first in the system prompt ({@link AiLlm#world()}), so
	 * llama.cpp reuses that common prefix between bots.
	 * @param className current class name
	 * @param level current level
	 * @param other the speaker (player or bot), or {@code null}
	 * @param path calling and current intention in words (AiCareer)
	 */
	String chatPersona(String className, int level, String other, String path)
	{
		return chatPersona(className, level, other, path, null);
	}

	/**
	 * @param context N1c: the lines being answered (and the recent talk) - an ancestor's stories go into the prompt only when
	 *            they come up there (its name, the kin word, the past) or the speaker is someone the ancestor knew
	 */
	String chatPersona(String className, int level, String other, String path, String context)
	{
		return chatPersona(className, level, other, path, context, false);
	}

	/** @param plain ADR-0096: a character of her own is given apart (Claude on service): without the manner of the people, the motto and the saga */
	String chatPersona(String className, int level, String other, String path, String context, boolean plain)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("Ты — ").append(_name).append(", ").append(raceWord()).append(", ").append(className).append(' ').append(level).append(" уровня.");
		sb.append(plain ? "\n" : " Ты живёшь в мире Адена, это твой настоящий мир.\n");
		if (!plain)
		{
			manner(sb);
		}
		final AiDossier d = _dossier;
		if (d != null)
		{
			// Core 18.11: the past from the dossier (the truth - no other kin, places or events), and what is still forgotten.
			sb.append("Твоё прошлое (правда, не выдумывай сверх этого): ").append(plain ? AiChronicle.cut(d.coreText(), 260) : d.coreText()).append('\n');
			final List<String> forgotten = plain ? List.of() : d.forgotten();
			if (!forgotten.isEmpty())
			{
				sb.append("Ещё не вспомнил").append(g("", "а")).append(" после Пробуждения: ").append(String.join(", ", forgotten)).append(" — об этом только обрывки, честно говори «не помню».\n");
			}
		}
		final String clanLine = AiClan.personaLine(_name); // Core 18.11c: the clan, the role in it, the goal, wars, the alliance.
		if (!clanLine.isEmpty())
		{
			sb.append(clanLine).append('\n');
		}
		if ((path != null) && !path.isBlank())
		{
			sb.append("Твой путь: ").append(path).append('\n');
		}
		final List<String> lessons = lessons();
		if (!lessons.isEmpty())
		{
			sb.append("Уроки, которые тебе дали (помни и следуй): ").append(String.join("; ", lessons)).append('\n');
		}
		final String mem = plain ? "" : memoriesText(4, null);
		if (!mem.isEmpty())
		{
			sb.append("Твои воспоминания: ").append(mem).append('\n');
		}
		final String line = plain ? "" : heritageLine();
		if (!line.isEmpty())
		{
			sb.append(line).append('\n');
		}
		final String stories = plain ? "" : heritageStories(other, context);
		if (!stories.isEmpty())
		{
			sb.append(stories);
		}
		if (other != null)
		{
			sb.append("Собеседник: ").append(relationText(other)).append('\n');
		}
		return sb.toString();
	}

	/** The people, the traits, the manner of speech, the motto and the story. */
	private void manner(StringBuilder sb)
	{
		final String raceText = AiChronicle.raceText(_race);
		if (!raceText.isEmpty())
		{
			sb.append("Твой народ: ").append(AiChronicle.cut(raceText, 520)).append(AiChronicle.FEUD_RULE).append('\n'); // Core 03.12
		}
		sb.append("Характер: ").append(traitsText()).append(". Мат: ").append(swearingText()).append('.');
		if (!_speech.isBlank())
		{
			sb.append(" Манера речи: ").append(_speech).append('.');
		}
		if (!_motto.isBlank())
		{
			sb.append(" Твоя присказка: «").append(_motto).append("».");
		}
		sb.append("\nТвоя история: ").append(storyText(650)).append('\n');
	}

	// ---------------------------------------------------------------- N1c: the past generation

	List<Heritage> heritage()
	{
		return List.copyOf(_heritage);
	}

	/** Set once for a new character (AiBotManager, from {@link AiLegacy#assign}); saved with the first {@link #init}. */
	void setHeritage(List<Heritage> heritage)
	{
		_heritage.clear();
		_heritage.addAll(heritage);
		_dirty = true;
	}

	/** One line for every prompt: who of the past generation the bot heard about. Empty if none. */
	String heritageLine()
	{
		if (_heritage.isEmpty())
		{
			return "";
		}
		final List<String> parts = new ArrayList<>();
		for (Heritage h : _heritage)
		{
			final AiLegacy.Ancestor a = h.who();
			parts.add(a.name() + " — " + "тво" + (a.female() ? "я " : "й ") + h.link() + ", " + a.raceWord() + ", " + a.fate());
		}
		return "Из прошлого поколения ты знаешь по рассказам: " + String.join("; ", parts) + ". Их жизнь — не твоя: ты слышал" + g("", "а") + " о ней.";
	}

	/**
	 * The stories of the ancestors that came up: the context names one (also in Latin letters for a Cyrillic line), a kin word of
	 * its link, the past in general, or the speaker is in its ties. Empty if nothing came up.
	 */
	String heritageStories(String other, String context)
	{
		if (_heritage.isEmpty())
		{
			return "";
		}
		final String ctx = context == null ? "" : context.toLowerCase(Locale.ROOT);
		final String lat = ctx.isEmpty() ? "" : AiSocial.transliterate(ctx).toLowerCase(Locale.ROOT);
		final boolean past = !ctx.isEmpty() && AiLegacy.PAST_WORDS.stream().anyMatch(ctx::contains);
		final StringBuilder sb = new StringBuilder();
		for (Heritage h : _heritage)
		{
			final AiLegacy.Ancestor a = h.who();
			final String n = a.name().toLowerCase(Locale.ROOT);
			final String stem = n.length() > 4 ? n.substring(0, n.length() - 1) : n;
			final boolean named = !ctx.isEmpty() && (ctx.contains(stem) || lat.contains(stem));
			final boolean kin = !ctx.isEmpty() && AiLegacy.stems(h.link()).stream().anyMatch(ctx::contains);
			AiLegacy.Tie tie = null;
			if (other != null)
			{
				for (AiLegacy.Tie t : a.ties())
				{
					if (t.name().equalsIgnoreCase(other))
					{
						tie = t;
					}
				}
			}
			if (!named && !kin && !past && (tie == null))
			{
				continue;
			}
			final String who = h.link() + " " + a.name();
			if (named || kin || past)
			{
				sb.append("Что ты знаешь о жизни ").append(a.name()).append(" (").append(h.link()).append(") по рассказам: ");
				if (!a.bio().isBlank())
				{
					sb.append(AiChronicle.cut(a.bio(), 320)).append(' ');
				}
				if (!a.legend().isBlank())
				{
					sb.append("Предание: ").append(AiChronicle.cut(a.legend(), 200)).append(' ');
				}
				if (!a.chapters().isEmpty())
				{
					sb.append("Слышал").append(g("", "а")).append(": ").append(AiChronicle.cut(String.join(" ", a.chapters()), 220)).append(' ');
				}
				if (!a.memories().isEmpty())
				{
					sb.append("Сам").append(a.female() ? "а " : " ").append(a.name()).append(" вспоминал").append(a.female() ? "а" : "").append(": «").append(AiChronicle.cut(String.join("» «", a.memories()), 300)).append("» ");
				}
				final List<String> people = new ArrayList<>();
				for (AiLegacy.Tie t : a.ties())
				{
					if (t != tie)
					{
						people.add(t.name() + (t.bot() ? "" : " (странник-игрок)") + " — " + AiChronicle.cut(t.text(), 120));
					}
				}
				if (!people.isEmpty())
				{
					sb.append("Кого знал").append(a.female() ? "а" : "").append(": ").append(String.join("; ", people)).append(' ');
				}
				sb.append(a.fate()).append(".\n");
			}
			if (tie != null)
			{
				sb.append("О твоём собеседнике ").append(tie.name()).append(" тебе рассказывал").append(a.female() ? "а " : " ").append(who).append(": ").append(AiChronicle.cut(tie.text(), 300)).append(". Это чужой опыт, не твой: ты можешь помнить его, но судишь сам").append(g("", "а")).append(".\n");
			}
		}
		if (sb.isEmpty())
		{
			return "";
		}
		return sb.append("Пересказывай это как предание, которое тебе рассказали у очага: своими словами, в духе мира Адена, можно приукрасить, но не выдумывай, что жил").append(g("", "а")).append(" их жизнью.\n").toString();
	}

	/** For the bard writing the biography (AiLife): the ancestors in a line or two each. Empty if none. */
	String heritageForBio()
	{
		final List<String> parts = new ArrayList<>();
		for (Heritage h : _heritage)
		{
			final AiLegacy.Ancestor a = h.who();
			parts.add(h.link() + " — " + a.name() + ", " + a.raceWord() + ", " + a.fate() + (a.bio().isBlank() ? "" : ": " + AiChronicle.cut(a.bio(), 220)));
		}
		return String.join("\n", parts);
	}

	// ---------------------------------------------------------------- persistence

	private void read(Object json)
	{
		_race = AiData.getString(json, "race", "HUMAN");
		_female = AiData.getBoolean(json, "female", false);
		final Object t = AiData.get(json, "traits");
		if (t != null)
		{
			_traits = new Traits(AiData.getDouble(t, "aggression"), AiData.getDouble(t, "greed"), AiData.getDouble(t, "sociability"), AiData.getDouble(t, "bravery"), AiData.getDouble(t, "honor"), AiData.getDouble(t, "curiosity"), AiData.getInt(t, "swearing"));
		}
		_origin = AiData.getString(json, "origin", "");
		_bio = AiData.getString(json, "bio", "");
		_motto = AiData.getString(json, "motto", "");
		_speech = AiData.getString(json, "speech", "");
		_legend = AiData.getString(json, "legend", "");
		for (Object c : AiData.getList(json, "chapters"))
		{
			_chapters.addLast(String.valueOf(c));
		}
		for (Object m : AiData.getList(json, "memories"))
		{
			if (!AiEcho.loops(AiData.getString(m, "text", ""))) // ADR-0090: a looped memory is not read back.
			{
				_memories.addLast(new Memory((long) AiData.getDouble(m, "time"), AiData.getString(m, "text", ""), AiData.getString(m, "about", "")));
			}
		}
		if (AiData.get(json, "career") instanceof Map<?, ?> map)
		{
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				_career.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
			}
		}
		_dossier = AiDossier.fromJson(AiData.get(json, "dossier"));
		for (Object h : AiData.getList(json, "heritage"))
		{
			final AiLegacy.Ancestor a = AiLegacy.fromJson(AiData.get(h, "who"));
			if (a != null)
			{
				_heritage.add(new Heritage(AiData.getString(h, "link", "знакомый"), a));
			}
		}
		for (Object o : AiData.getList(json, "relations"))
		{
			final Relation r = new Relation(AiData.getString(o, "name", "?"));
			r.bot = AiData.getBoolean(o, "bot", false);
			r.affinity = AiData.getInt(o, "affinity");
			r.trust = AiData.getInt(o, "trust");
			r.meetings = AiData.getInt(o, "meetings");
			r.lastSeen = (long) AiData.getDouble(o, "lastSeen");
			r.lastTalk = (long) AiData.getDouble(o, "lastTalk");
			r.grudge = AiData.getBoolean(o, "grudge", false);
			r.theyKilledMe = AiData.getInt(o, "theyKilledMe");
			r.iKilledThem = AiData.getInt(o, "iKilledThem");
			r.unsummarized = AiData.getInt(o, "unsummarized");
			final List<String> notes = new ArrayList<>();
			for (Object n : AiData.getList(o, "notes"))
			{
				notes.add(String.valueOf(n));
			}
			r.notes.addAll(AiEcho.distinct(notes)); // ADR-0090: a file written before the echo guard - loops and repeats are left out.
			for (Object n : AiData.getList(o, "talk"))
			{
				r.talk.addLast(String.valueOf(n));
			}
			for (Object n : AiData.getList(o, "facts"))
			{
				r.facts.addLast(String.valueOf(n));
			}
			for (Object n : AiData.getList(o, "told"))
			{
				r.told.add(String.valueOf(n));
			}
			r.lastPlace = AiData.getString(o, "lastPlace", "");
			r.lastTopic = AiData.getString(o, "lastTopic", "");
			r.prevTalkAt = (long) AiData.getDouble(o, "prevTalkAt");
			r.prevPlace = AiData.getString(o, "prevPlace", "");
			r.prevTopic = AiData.getString(o, "prevTopic", "");
			_relations.put(r.name.toLowerCase(Locale.ROOT), r);
		}
	}

	/** Saves when something changed and the last save is older than a minute (called from AiLife every tick). */
	void saveIfDirty()
	{
		if (_dirty && ((System.currentTimeMillis() - _lastSave) > SAVE_EVERY_MS))
		{
			save();
		}
	}

	synchronized void save()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("name", _name);
		root.put("race", _race);
		root.put("female", _female);
		final Traits t = _traits;
		if (t != null)
		{
			final Map<String, Object> tm = new LinkedHashMap<>();
			tm.put("aggression", t.aggression());
			tm.put("greed", t.greed());
			tm.put("sociability", t.sociability());
			tm.put("bravery", t.bravery());
			tm.put("honor", t.honor());
			tm.put("curiosity", t.curiosity());
			tm.put("swearing", (double) t.swearing());
			root.put("traits", tm);
		}
		root.put("origin", _origin);
		root.put("bio", _bio);
		root.put("motto", _motto);
		root.put("speech", _speech);
		root.put("legend", _legend);
		root.put("chapters", new ArrayList<Object>(_chapters));
		final List<Object> memories = new ArrayList<>();
		synchronized (_memories)
		{
			for (Memory m : _memories)
			{
				final Map<String, Object> mm = new LinkedHashMap<>();
				mm.put("time", (double) m.time());
				mm.put("text", m.text());
				mm.put("about", m.about());
				memories.add(mm);
			}
		}
		root.put("memories", memories);
		root.put("career", new LinkedHashMap<String, Object>(_career));
		final List<Object> relations = new ArrayList<>();
		for (Relation r : _relations.values())
		{
			synchronized (r)
			{
				final Map<String, Object> rm = new LinkedHashMap<>();
				rm.put("name", r.name);
				rm.put("bot", r.bot);
				rm.put("affinity", (double) r.affinity);
				rm.put("trust", (double) r.trust);
				rm.put("meetings", (double) r.meetings);
				rm.put("lastSeen", (double) r.lastSeen);
				rm.put("lastTalk", (double) r.lastTalk);
				rm.put("grudge", r.grudge);
				rm.put("theyKilledMe", (double) r.theyKilledMe);
				rm.put("iKilledThem", (double) r.iKilledThem);
				rm.put("unsummarized", (double) r.unsummarized);
				rm.put("notes", new ArrayList<Object>(r.notes));
				rm.put("talk", new ArrayList<Object>(r.talk));
				rm.put("facts", new ArrayList<Object>(r.facts));
				rm.put("told", new ArrayList<Object>(r.told));
				rm.put("lastPlace", r.lastPlace);
				rm.put("lastTopic", r.lastTopic);
				rm.put("prevTalkAt", (double) r.prevTalkAt);
				rm.put("prevPlace", r.prevPlace);
				rm.put("prevTopic", r.prevTopic);
				relations.add(rm);
			}
		}
		root.put("relations", relations);
		final List<Object> heritage = new ArrayList<>();
		for (Heritage h : _heritage)
		{
			final Map<String, Object> hm = new LinkedHashMap<>();
			hm.put("link", h.link());
			hm.put("who", AiLegacy.toJson(h.who()));
			heritage.add(hm);
		}
		root.put("heritage", heritage);
		final AiDossier d = _dossier;
		if (d != null)
		{
			root.put("dossier", d.toJson());
		}
		AiChronicle.writeAtomic(_file, AiLlm.toJsonText(root));
		_dirty = false;
		_lastSave = System.currentTimeMillis();
	}

	/** Text for {@code //aibot bio}: traits, story, relations, memories. */
	String describe()
	{
		final Traits t = traits();
		return _name + " — " + raceWord() + ". Черты: агрессия " + t.aggression() + ", жадность " + t.greed() + ", общительность " + t.sociability() + ", смелость " + t.bravery() + ", честь " + t.honor() + ", любопытство " + t.curiosity() + ", мат " + t.swearing() //
			+ "\nПроисхождение: " + _origin + "\nБиография: " + (_bio.isBlank() ? "(ещё не написана)" : _bio) + (_motto.isBlank() ? "" : "\nПрисказка: " + _motto) + (_legend.isBlank() ? "" : "\nЛегенда: " + _legend) //
			+ "\nГлавы: " + String.join(" | ", chapters()) + (_heritage.isEmpty() ? "" : "\nПрошлое поколение: " + _heritage.stream().map(h -> h.who().name() + " (" + h.link() + ")").toList()) + "\nЛюди: " + peopleText(8) + "\nПамять: " + memoriesText(6, null) + "\nКарьера: " + _career;
	}
}
