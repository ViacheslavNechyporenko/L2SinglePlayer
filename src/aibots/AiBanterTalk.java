/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Banter of the companions (ADR-0038, section 3): the pure part of the family AiBanter - the numbers of the rules, who may speak, the
 * topics, the quarrel by the tempers, the prompt and the schema, the strict reading of the answer, the owner's request in words.
 * Logic only: no Mobius core calls (JDK, AiData's JSON getters, AiLlm.jsonString); called only by AiBanter and the harness.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * The rules of the banter on facts and on a clock passed in (ADR-0038, sections 3 and 5); the game side is {@link AiBanter}.
 */
final class AiBanterTalk
{
	/** {@link AiBanter#tick} is called this often (the 5-second task of AiBotManager), ms. */
	static final long TICK_MS = 5_000L;
	/** The owner silent at least this long before a banter of its own accord, ms (owner quiz). */
	static final long QUIET_MS = 60_000L;
	/** The speakers are this close to each other and to the owner, game units. */
	static final int GROUP_RANGE = 900;
	/** An ordinary bot this close to the owner may join as the third speaker, game units. */
	static final int THIRD_RANGE = 600;
	/** An ordinary bot joins at most in every this-th banter. */
	static final int THIRD_EVERY = 3;
	/** A speaker farther than this from the owner during the lines has gone: the rest is dropped, game units (as the hearing range of the companions). */
	static final int LEAVE_RANGE = 1500;
	/** The lines of one banter. */
	static final int LINES_MIN = 2;
	static final int LINES_MAX = 4;
	/** The longest line, characters. */
	static final int LINE_MAX = 120;
	/** The pause between two lines, ms. */
	static final long PAUSE_MIN_MS = 5_000L;
	static final long PAUSE_MAX_MS = 10_000L;
	/** An answer of the model waited at most this long, then it is dropped, ms. */
	static final long ANSWER_WAIT_MS = 120_000L;
	/** The owner's request waits this long for a free model, ms. */
	static final long REQUEST_RETRY_MS = 30_000L;
	/** The owner's line heard this soon after his own request does not drop it (the wiring may call heard after request), ms. */
	static final long REQUEST_GRACE_MS = 2_000L;
	/** One memory of a banter per ordinary bot per this time, ms (ADR-0038, 8.5). */
	static final long MEMORY_GAP_MS = 30 * 60_000L;
	/** A miracle is a topic this long, ms. */
	static final long MIRACLE_FRESH_MS = 15 * 60_000L;
	/** The chance of a quarrel = this share of the mean {@code quarrel} of the speakers' tempers. */
	static final double QUARREL_SHARE = 0.6;
	/** The chance of a quarrel when no speaker has a temper. */
	static final double QUARREL_NO_TEMPER = 0.1;
	/** life.ini defaults: {@code BanterMinMinutes}, {@code BanterMaxMinutes} (minutes). */
	static final int DEFAULT_MIN_MINUTES = 3;
	static final int DEFAULT_MAX_MINUTES = 6;
	/** No time ("never"). */
	static final long NONE = Long.MIN_VALUE;
	static final String WHAT = "BANTER";
	static final String SAY_NOBODY = "Не с кем.";

	/** A quarrel or a talk. */
	enum Tone
	{
		TALK,
		QUARREL
	}

	/** The topic (its word for the page). */
	enum Topic
	{
		PLACE("место"),
		FIGHT("бой"),
		OWNER("хозяин"),
		MIRACLE("чудо"),
		LORE("предания"),
		EACH_OTHER("друг о друге"),
		ASKED("тема хозяина");

		final String word;

		Topic(String word)
		{
			this.word = word;
		}
	}

	/** Who a speaker is. */
	enum Role
	{
		COMPANION,
		PUPPET,
		BOT
	}

	/**
	 * One speaker as the code sees it now.
	 * @param about who it is (Russian, for the card)
	 * @param card its temper block and / or its traits (Russian)
	 * @param swear the card allows swearing
	 * @param quarrel the {@code quarrel} of its temper, negative - no temper
	 * @param located the position is known ({@code false} - an animated one: the watch of AiPuppet keeps it by the owner)
	 */
	record Member(String name, Role role, String about, String card, boolean swear, double quarrel, boolean alive, boolean fighting, boolean located, int x, int y, int z, double toOwner)
	{
		boolean fit()
		{
			return alive && !fighting && (!located || (toOwner <= GROUP_RANGE));
		}
	}

	/** One line of the answer. */
	record Line(String who, String say)
	{
	}

	/** The facts the topics are made of ({@code null} / empty - the topic is not available now). */
	record Facts(String place, String fight, String owner, String miracle, String lore)
	{
	}

	/** The owner's request: the tone, his topic ({@code null} - a random one), the name he said ({@code null} - none). */
	record Ask(Tone tone, String topic, String named)
	{
	}

	private AiBanterTalk()
	{
	}

	/** The key of a name: trimmed, lower case. */
	static String key(String name)
	{
		return name.trim().toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- pure decisions

	/** The next banter: a random time in [min, max] minutes after {@code from}; {@code max} &lt;= 0 - never ({@link Long#MAX_VALUE}). */
	static long nextAt(long from, int minMinutes, int maxMinutes, Random rnd)
	{
		if (maxMinutes <= 0)
		{
			return Long.MAX_VALUE;
		}
		final int lo = Math.max(0, Math.min(minMinutes, maxMinutes));
		final long span = (maxMinutes - lo) * 60_000L;
		return from + (lo * 60_000L) + ((span > 0) ? rnd.nextLong(span + 1) : 0);
	}

	/** The owner silent for {@value #QUIET_MS} ms ({@link #NONE} - never spoke). */
	static boolean quiet(long heardAt, long now)
	{
		return (heardAt == NONE) || ((now - heardAt) >= QUIET_MS);
	}

	/** An answer asked at {@code askedAt} is still good: the owner did not speak after it (his own request has a grace). */
	static boolean fresh(long askedAt, long heardAt, boolean byRequest)
	{
		return (heardAt == NONE) || (heardAt <= askedAt) || (byRequest && ((heardAt - askedAt) <= REQUEST_GRACE_MS));
	}

	/** The pause after a line, ms in [{@value #PAUSE_MIN_MS}, {@value #PAUSE_MAX_MS}]. */
	static long pause(Random rnd)
	{
		return PAUSE_MIN_MS + rnd.nextLong(PAUSE_MAX_MS - PAUSE_MIN_MS + 1);
	}

	/** An ordinary bot may join: {@code sinceThird} banters without one since the last, at least {@value #THIRD_EVERY} - 1, and a coin. */
	static boolean thirdDue(int sinceThird, Random rnd)
	{
		return (sinceThird >= (THIRD_EVERY - 1)) && rnd.nextBoolean();
	}

	/** The speakers: the fit ones of the group, each within {@value #GROUP_RANGE} of the ones before; then the third, if fit and near all. */
	static List<Member> speakers(List<Member> group, Member third)
	{
		final List<Member> out = new ArrayList<>();
		for (Member m : group)
		{
			if (m.fit() && nearAll(m, out))
			{
				out.add(m);
			}
		}
		if ((third != null) && (out.size() >= 1) && third.fit() && nearAll(third, out))
		{
			out.add(third);
		}
		return out;
	}

	private static boolean nearAll(Member m, List<Member> others)
	{
		for (Member o : others)
		{
			if (m.located() && o.located() && (Math.sqrt(sq(m.x() - o.x()) + sq(m.y() - o.y()) + sq(m.z() - o.z())) > GROUP_RANGE))
			{
				return false;
			}
		}
		return true;
	}

	private static double sq(double v)
	{
		return v * v;
	}

	/**
	 * Who broke the banter: a speaker not among the current ones (left the world, the service - a companion not in {@code serving}), dead,
	 * in a fight, or farther than {@code range} from the owner. @return the name, or {@code null} - all are there
	 */
	static String broken(List<Member> was, List<Member> current, double range, List<String> serving)
	{
		for (Member w : was)
		{
			Member now = null;
			for (Member c : current)
			{
				if (c.name().equalsIgnoreCase(w.name()) && (c.role() == w.role()))
				{
					now = c;
				}
			}
			final boolean released = (w.role() == Role.COMPANION) && serving.stream().noneMatch(s -> s.equalsIgnoreCase(w.name()));
			if ((now == null) || released || !now.alive() || now.fighting() || (now.located() && (now.toOwner() > range)))
			{
				return w.name();
			}
		}
		return null;
	}

	/** The chance of a quarrel: {@value #QUARREL_SHARE} of the mean {@code quarrel} of the tempers among them, {@value #QUARREL_NO_TEMPER} without. */
	static double quarrelChance(List<Member> who)
	{
		double sum = 0;
		int n = 0;
		for (Member m : who)
		{
			if (m.quarrel() >= 0)
			{
				sum += m.quarrel();
				n++;
			}
		}
		return (n == 0) ? QUARREL_NO_TEMPER : (QUARREL_SHARE * sum) / n;
	}

	static boolean quarrels(List<Member> who, Random rnd)
	{
		return rnd.nextDouble() < quarrelChance(who);
	}

	/** The topics the facts allow now (the owner and each other - always). */
	static List<Topic> topics(Facts f)
	{
		final List<Topic> out = new ArrayList<>();
		if ((f.place() != null) && !f.place().isBlank())
		{
			out.add(Topic.PLACE);
		}
		if (f.fight() != null)
		{
			out.add(Topic.FIGHT);
		}
		out.add(Topic.OWNER);
		if (f.miracle() != null)
		{
			out.add(Topic.MIRACLE);
		}
		if ((f.lore() != null) && !f.lore().isBlank())
		{
			out.add(Topic.LORE);
		}
		out.add(Topic.EACH_OTHER);
		return out;
	}

	static Topic pickTopic(List<Topic> topics, Random rnd)
	{
		return topics.get(rnd.nextInt(topics.size()));
	}

	/** The topic for the prompt (Russian). */
	static String topicText(Topic t, Facts f, String asked)
	{
		return switch (t)
		{
			case PLACE -> "место, где вы сейчас: " + f.place() + " — что о нём думаете, что тут водится, хорошо ли здесь";
			case FIGHT -> "недавний бой: " + f.fight();
			case OWNER -> "ваш хозяин " + f.owner();
			case MIRACLE -> "чудо, которое вы недавно видели: " + f.miracle();
			case LORE -> "предание мира: " + f.lore();
			case EACH_OTHER -> "друг о друге: ваши нравы, привычки и странности";
			case ASKED -> "тема, которую дал хозяин: " + asked;
		};
	}

	/** A short fact of the canon (kb\world_lore.json): a random land or god, "name — note", or "" without one. */
	static String loreFact(Object lore, Random rnd)
	{
		final List<String> facts = new ArrayList<>();
		for (Object o : AiData.getList(lore, "places"))
		{
			final String name = AiData.getString(o, "name", "");
			if (!name.isEmpty())
			{
				facts.add(name + " — " + AiData.getString(o, "note", ""));
			}
		}
		for (Object o : AiData.getList(lore, "gods"))
		{
			final String name = AiData.getString(o, "name", "");
			if (!name.isEmpty())
			{
				facts.add(name + " — " + AiData.getString(o, "sphere", ""));
			}
		}
		return facts.isEmpty() ? "" : clip(facts.get(rnd.nextInt(facts.size())), 200);
	}

	/** An ordinary bot's memory is due: at most once per {@value #MEMORY_GAP_MS} ms per bot; marks it. */
	static boolean memoryDue(Map<String, Long> marks, String name, long now)
	{
		final String k = key(name);
		final Long last = marks.get(k);
		if ((last != null) && ((now - last) < MEMORY_GAP_MS))
		{
			return false;
		}
		marks.put(k, now);
		return true;
	}

	static String memoryLine(String verb, String owner, List<Member> who, String me, String topic)
	{
		final List<String> others = new ArrayList<>();
		for (Member m : who)
		{
			if (!m.name().equalsIgnoreCase(me))
			{
				others.add(m.name());
			}
		}
		return verb + " со спутниками " + owner + " (" + String.join(", ", others) + ")" + (((topic == null) || topic.isEmpty()) ? "" : " — про " + topic) + ".";
	}

	// ---------------------------------------------------------------- the model

	/** The system text: the cards of the speakers and the rules. */
	static String system(String owner, List<Member> who)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("Ты пишешь короткую сценку в мире Адена: разговор спутников игрока ").append(owner).append(" между собой. Участники:\n");
		for (Member m : who)
		{
			sb.append("— ").append(m.name()).append(": ").append(m.about()).append(". ").append(m.card()).append(" Мат: ").append(m.swear() ? "можно" : "нельзя").append(".\n");
		}
		final List<String> names = new ArrayList<>();
		who.forEach(m -> names.add(m.name()));
		sb.append("Правила: ").append(LINES_MIN).append('–').append(LINES_MAX).append(" реплики по очереди; каждый говорит от первого лица в своём нраве, коротко (до ").append(LINE_MAX);
		sb.append(" знаков), живо, как в игровом чате, без эмодзи; не пересказывай приказы хозяина; к ").append(owner).append(" по имени — не больше одного раза за всю сценку; ");
		sb.append("мат — только у тех, у кого в карточке «Мат: можно»; не выдумывай событий сверх темы и карточек; пиши по-русски кириллицей. ");
		sb.append("В поле who — только имя из списка: ").append(String.join(", ", names)).append('.');
		return sb.toString();
	}

	static String user(String topicText, Tone tone)
	{
		return "Тема: " + topicText + ".\nТон: " + (tone == Tone.QUARREL ? "ссора — спорят и ругаются, каждый стоит на своём (без угроз хозяину)" : "болтовня — беседа или спор по-доброму") + ".\nНапиши сценку.";
	}

	/** {@code {"lines": [{"who": one of the names, "say": ≤ 120}]}}, 2-4 lines. */
	static String schema(List<String> names)
	{
		final StringBuilder e = new StringBuilder();
		for (String n : names)
		{
			e.append(e.length() > 0 ? "," : "").append(AiLlm.jsonString(n));
		}
		return "{\"type\":\"object\",\"properties\":{\"lines\":{\"type\":\"array\",\"minItems\":" + LINES_MIN + ",\"maxItems\":" + LINES_MAX + ",\"items\":{\"type\":\"object\",\"properties\":{\"who\":{\"type\":\"string\",\"enum\":[" + e + "]},\"say\":{\"type\":\"string\",\"maxLength\":" + LINE_MAX + "}},\"required\":[\"who\",\"say\"]}}},\"required\":[\"lines\"]}";
	}

	/**
	 * The answer, strictly: a line of a stranger's name or an empty line is dropped, a long line is cut to {@value #LINE_MAX}, at most
	 * {@value #LINES_MAX} lines. @return the lines (the speakers' names as given), empty - fewer than {@value #LINES_MIN} good ones
	 */
	static List<Line> parse(Object json, List<String> names)
	{
		final List<Line> out = new ArrayList<>();
		for (Object o : AiData.getList(json, "lines"))
		{
			final String who = AiData.getString(o, "who", "").trim();
			String name = null;
			for (String n : names)
			{
				if (n.equalsIgnoreCase(who))
				{
					name = n;
				}
			}
			final String say = cleanLine(AiData.getString(o, "say", ""), name);
			if ((name != null) && !say.isEmpty() && (out.size() < LINES_MAX))
			{
				out.add(new Line(name, say));
			}
		}
		return (out.size() < LINES_MIN) ? List.of() : out;
	}

	/** One line: one row, no quotes around, no "Name:" before it, at most {@value #LINE_MAX} characters. */
	static String cleanLine(String text, String name)
	{
		String s = (text == null) ? "" : text.replaceAll("\\s+", " ").trim();
		if ((name != null) && s.toLowerCase(Locale.ROOT).startsWith(name.toLowerCase(Locale.ROOT) + ":"))
		{
			s = s.substring(name.length() + 1).trim();
		}
		s = s.replaceAll("^[\"«“']+|[\"»”']+$", "").trim();
		return clip(s, LINE_MAX);
	}

	/** At most {@code max} characters: cut at the last space past the middle with an ellipsis. */
	static String clip(String s, int max)
	{
		if (s.length() <= max)
		{
			return s;
		}
		final int space = s.lastIndexOf(' ', max - 1);
		return ((space > (max / 2)) ? s.substring(0, space) : s.substring(0, max - 1)).trim() + "…";
	}

	static String oneLine(String block)
	{
		return block.replace('\n', ' ').trim();
	}

	// ---------------------------------------------------------------- the owner's request

	/** The roots of a request (lower case, ё as е): to talk, to discuss, to quarrel / argue; Cyrillic and Latin transliteration. */
	static final List<String> TALK_ROOTS = List.of("поговор", "побеседу", "поболта", "обсуд", "обсужд", "pogovor", "pobesed", "pobolta", "obsud", "obsuzhd", "obsujd");
	static final List<String> QUARREL_ROOTS = List.of("поруга", "поспор", "porug", "pospor");
	/** The endings of the plural imperative ("обсудите", "поругайтесь", "поспорьте"; "obsudite", "porugajtes"). */
	private static final List<String> PLURAL = List.of("те", "тесь", "тес", "te", "tes", "tes'");
	/** The endings of the singular imperative ("поговори", "обсуди", "поругайся", "поспорь"; "pogovori", "porugajsya", "pospor'") - only with a name in the line. */
	private static final List<String> SINGLE = List.of("и", "йся", "ь", "i", "jsya", "ysya", "'");
	/** The infinitive is never a request ("хочу поговорить с Orard": he talks himself). */
	private static final List<String> INFINITIVE = List.of("ть", "ться", "ти", "t", "t'", "tsya", "t'sya", "ti");
	private static final Set<String> WITH = Set.of("с", "со", "s", "so");
	private static final Set<String> SKIP = Set.of("с", "со", "s", "so", "о", "об", "обо", "про", "o", "ob", "pro", "между", "собой", "друг", "другом", "mezhdu", "soboj", "soboy", "drug", "drugom");

	/**
	 * The owner's line as a request: a root in the plural imperative, or in the singular one with a name of {@code names} in the line;
	 * "не" / "ne" right before the word cancels it. "поговорим позже?" is not a request (the first person: he talks with them himself).
	 * @return the request, or {@code null}
	 */
	static Ask ask(String text, List<String> names)
	{
		if (text == null)
		{
			return null;
		}
		final String[] raw = text.trim().split("[^\\p{L}\\p{N}']+");
		final List<String> words = new ArrayList<>();
		final List<String> orig = new ArrayList<>();
		for (String w : raw)
		{
			if (!w.isEmpty())
			{
				orig.add(w);
				words.add(w.toLowerCase(Locale.ROOT).replace('ё', 'е'));
			}
		}
		final String addressed = named(text, names);
		for (int i = 0; i < words.size(); i++)
		{
			final String w = words.get(i);
			final boolean quarrel = rooted(w, QUARREL_ROOTS);
			if (!quarrel && !rooted(w, TALK_ROOTS))
			{
				continue;
			}
			if ((i > 0) && (words.get(i - 1).equals("не") || words.get(i - 1).equals("ne")))
			{
				continue;
			}
			final String bare = w.replace("'", "");
			final boolean plural = ends(bare, PLURAL) || ends(w, PLURAL);
			final boolean single = !ends(w, INFINITIVE) && !ends(bare, INFINITIVE) && ends(w, SINGLE);
			// The partner: "с <name>" right after the word; else a name anywhere in the line (an address).
			int j = i + 1;
			while ((j < words.size()) && WITH.contains(words.get(j)))
			{
				j++;
			}
			final String partner = nameAt(words, j, names);
			if (partner != null)
			{
				j += nameWords(partner).size();
			}
			final String named = (partner != null) ? partner : addressed;
			if (!plural && !(single && (named != null)))
			{
				continue;
			}
			final List<String> rest = new ArrayList<>();
			for (; j < orig.size(); j++)
			{
				if (!rest.isEmpty() || !SKIP.contains(words.get(j)))
				{
					rest.add(orig.get(j));
				}
			}
			final String topic = rest.isEmpty() ? null : clip(String.join(" ", rest), LINE_MAX);
			return new Ask(quarrel ? Tone.QUARREL : Tone.TALK, topic, named);
		}
		return null;
	}

	/** The name of {@code names} whose words stand in {@code words} from {@code at} (lower case, ё as е), or {@code null}. */
	private static String nameAt(List<String> words, int at, List<String> names)
	{
		for (String n : names)
		{
			final List<String> parts = nameWords(n);
			if (!parts.isEmpty() && ((at + parts.size()) <= words.size()) && words.subList(at, at + parts.size()).equals(parts))
			{
				return n;
			}
		}
		return null;
	}

	private static List<String> nameWords(String name)
	{
		final List<String> out = new ArrayList<>();
		for (String w : name.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}']+"))
		{
			if (!w.isEmpty())
			{
				out.add(w);
			}
		}
		return out;
	}

	/** The tone of a topic given by an act: the quarrel roots in it - a quarrel. */
	static Tone toneOf(String topic)
	{
		if (topic != null)
		{
			for (String w : topic.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}']+"))
			{
				if (rooted(w, QUARREL_ROOTS))
				{
					return Tone.QUARREL;
				}
			}
		}
		return Tone.TALK;
	}

	/** The first of {@code names} said in the line as a whole word (any case), or {@code null}. */
	static String named(String text, List<String> names)
	{
		final String low = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
		for (String n : names)
		{
			final String nl = n.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
			if (!nl.isEmpty() && low.contains(" " + nl + " "))
			{
				return n;
			}
		}
		return null;
	}

	private static boolean rooted(String word, List<String> roots)
	{
		for (String r : roots)
		{
			if (word.startsWith(r))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean ends(String word, List<String> endings)
	{
		for (String e : endings)
		{
			if (word.endsWith(e))
			{
				return true;
			}
		}
		return false;
	}
}
