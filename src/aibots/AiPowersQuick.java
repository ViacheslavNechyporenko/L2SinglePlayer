/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Storyteller powers (ADR-0039): the owner's quick order without the model - «Призови 5 волков», «Сотвори мне Sword of Miracles»,
 * «prizovi volka» - parsed by the roots "quick" of kb\powers.json; and whether a line that names a power must reach the agent (with its
 * tools and the plan) rather than the conversation prompt. Logic only: no Mobius core calls (the catalog, JDK).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The quick order of a power ({@link #parse}): the first meaningful word of the line (after the companion's name and the address)
 * is a root of a power's {@code quick} (a whole word; a root word ending with {@code *} - its start) - the longest root wins («убей всех»
 * before «убей»); a line about the strong model («вызови старшую») is no order; the first number (digits or a word:
 * «пять», «five», «pyat») is the count; the rest is "what", or "who" for a power without "what". It runs only through the companion's
 * power step (the right, the check again, the "yes", the journal) - this class decides nothing about the right.
 */
final class AiPowersQuick
{
	/** The owner's order: the verb, what (may be empty), the count ({@link AiPowers#NO_COUNT} - none), who (may be empty). */
	record Order(String verb, String what, int count, String who)
	{
	}

	/** Words of the address before the order. */
	private static final Set<String> ADDRESS = Set.of("эй", "ну", "слушай", "пожалуйста", "плиз", "плз", "давай", "ка", "ey", "nu", "slushai", "slushay", "pozhaluysta", "pozhaluista", "pliz", "davai", "davay", "hey", "please", "pls", "claude", "клод");
	/** The owner himself: «мне», «меня». */
	private static final Set<String> OWNER = Set.of("мне", "меня", "mne", "menya", "me");
	/** The companion herself: «себе», «себя». */
	private static final Set<String> SELF = Set.of("себе", "себя", "sebe", "sebya", "yourself", "herself");
	/** The owner's target: «ему», «её», «цель». */
	private static final Set<String> TARGET = Set.of("ему", "ей", "его", "ее", "цель", "цели", "emu", "ego", "ee", "tsel", "cel", "him", "her", "target");
	/** Prepositions before "what" or a place («в Гиран», «ко мне»). */
	private static final Set<String> PREP = Set.of("в", "во", "на", "к", "ко", "до", "для", "v", "vo", "na", "k", "ko", "do", "dlya", "to", "into", "for");
	/** Words of a count that name nothing. */
	private static final Set<String> PIECES = Set.of("штук", "штуки", "штуку", "штучек", "shtuk", "shtuki", "shtuku", "pieces", "x");
	/** Starts of the words that name the strong model («вызови старшую» asks for it, not for a creature). */
	private static final List<String> ELDER = List.of("старш", "starsh");
	/** Number words, any case form, Russian, translit and English. */
	private static final Map<String, Integer> NUMBERS = Map.ofEntries(Map.entry("один", 1), Map.entry("одного", 1), Map.entry("одну", 1), Map.entry("одна", 1), Map.entry("два", 2), Map.entry("две", 2), Map.entry("двух", 2), Map.entry("двоих", 2), Map.entry("три", 3), Map.entry("трех", 3), Map.entry("троих", 3), Map.entry("четыре", 4), Map.entry("четырех", 4), Map.entry("пять", 5), Map.entry("пятерых", 5), Map.entry("пятеро", 5), Map.entry("шесть", 6), Map.entry("шестерых", 6), Map.entry("семь", 7), Map.entry("восемь", 8), Map.entry("девять", 9), Map.entry("десять", 10), Map.entry("десяток", 10), //
		Map.entry("odin", 1), Map.entry("odnogo", 1), Map.entry("odnu", 1), Map.entry("dva", 2), Map.entry("dve", 2), Map.entry("dvuh", 2), Map.entry("tri", 3), Map.entry("treh", 3), Map.entry("chetyre", 4), Map.entry("pyat", 5), Map.entry("pyateryh", 5), Map.entry("shest", 6), Map.entry("sem", 7), Map.entry("vosem", 8), Map.entry("devyat", 9), Map.entry("desyat", 10), //
		Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10));

	private AiPowersQuick()
	{
	}

	/**
	 * The owner's quick order in a line, or {@code null}: no power's quick root as the first meaningful word, or that word is reflexive
	 * («телепортируйся», «бафнись» - about the companion herself, not a power).
	 * @param said the line as the owner said it (not translated)
	 * @param botName the companion's name (left out with the address)
	 */
	private static final List<String> BUFF_WORD = List.of("баф", "buff", "baf");

	static Order parse(String said, String botName)
	{
		final List<String> raw = words(said);
		final List<String> low = new ArrayList<>();
		for (String w : raw)
		{
			low.add(lower(w));
		}
		final String bot = botName == null ? "" : lower(botName);
		int at = 0;
		while ((at < low.size()) && (ADDRESS.contains(low.get(at)) || low.get(at).equals(bot)))
		{
			at++;
		}
		if ((at >= low.size()) || reflexive(low.get(at)))
		{
			return null;
		}
		String verb = null;
		int length = 0;
		int parts = 0;
		for (AiPowers.Power p : AiPowers.all())
		{
			for (String root : AiPowers.quickRoots(p.verb()))
			{
				final String[] rootWords = root.split(" ");
				if ((root.length() > length) && startsAt(low, at, rootWords))
				{
					verb = p.verb();
					length = root.length();
					parts = rootWords.length;
				}
			}
		}
		if (verb == null)
		{
			return null;
		}
		if (verb.equals("create") && (AiPowers.power("buff") != null) && low.subList(at + parts, low.size()).stream().anyMatch(w -> BUFF_WORD.stream().anyMatch(w::startsWith)))
		{
			// ADR-0097 (22.12 run: «наколдуй мне Эмпауэр и остальные магические бафы» was looked up as an item): a buff is asked - the whole set, for the one named by a pronoun.
			String whom = "";
			for (int i = at + parts; (i < low.size()) && whom.isEmpty(); i++)
			{
				final String special = special(low.get(i));
				whom = special == null ? "" : special;
			}
			return new Order("buff", "", AiPowers.NO_COUNT, whom);
		}
		final AiPowers.Power power = AiPowers.power(verb);
		int count = AiPowers.NO_COUNT;
		final List<String> rest = new ArrayList<>();
		final List<String> restLow = new ArrayList<>();
		for (int i = at + parts; i < raw.size(); i++)
		{
			final String w = low.get(i);
			if (ELDER.stream().anyMatch(w::startsWith))
			{
				return null; // «вызови старшую»: the strong model, the line goes on to the code phrases and the model.
			}
			final int n = (count == AiPowers.NO_COUNT) ? number(w) : -1;
			if (n >= 0)
			{
				count = n;
			}
			else if (!PIECES.contains(w) && !ADDRESS.contains(w) && !w.equals(bot))
			{
				rest.add(raw.get(i));
				restLow.add(w);
			}
		}
		final String type = power.whatType();
		if (type.equals("none"))
		{
			return new Order(verb, "", count, power.who().equals("none") ? "" : who(rest, restLow));
		}
		if (type.equals("place"))
		{
			return place(verb, count, rest, restLow);
		}
		String who = "";
		final List<String> what = new ArrayList<>();
		for (int i = 0; i < rest.size(); i++)
		{
			final String special = special(restLow.get(i));
			if (special != null)
			{
				who = special;
			}
			else if (!what.isEmpty() || !PREP.contains(restLow.get(i)))
			{
				what.add(rest.get(i));
			}
		}
		return new Order(verb, String.join(" ", what), count, power.who().equals("none") ? "" : who);
	}

	/** A teleport: «меня в Гиран» - who, then the place after the preposition; «ко мне» - the place is the owner. */
	private static Order place(String verb, int count, List<String> rest, List<String> restLow)
	{
		for (int i = 1; i < restLow.size(); i++)
		{
			if (OWNER.contains(restLow.get(i)) && (restLow.get(i - 1).equals("ко") || restLow.get(i - 1).equals("к") || restLow.get(i - 1).equals("ko") || restLow.get(i - 1).equals("k")))
			{
				final List<String> others = new ArrayList<>(rest);
				others.remove(i);
				others.remove(i - 1);
				final List<String> othersLow = new ArrayList<>(restLow);
				othersLow.remove(i);
				othersLow.remove(i - 1);
				return new Order(verb, "ко мне", count, who(others, othersLow));
			}
		}
		int prep = -1;
		for (int i = 0; i < restLow.size(); i++)
		{
			if (PREP.contains(restLow.get(i)))
			{
				prep = i;
				break;
			}
		}
		if (prep < 0)
		{
			return new Order(verb, String.join(" ", rest), count, "");
		}
		return new Order(verb, String.join(" ", rest.subList(prep + 1, rest.size())), count, who(rest.subList(0, prep), restLow.subList(0, prep)));
	}

	/** «мне» -> «я», «себе» -> «сама», «ему» -> «цель», else the words (prepositions out) as a name; "" - nobody named. */
	private static String who(List<String> rest, List<String> restLow)
	{
		final List<String> name = new ArrayList<>();
		for (int i = 0; i < rest.size(); i++)
		{
			final String special = special(restLow.get(i));
			if (special != null)
			{
				return special;
			}
			if (!PREP.contains(restLow.get(i)))
			{
				name.add(rest.get(i));
			}
		}
		return String.join(" ", name);
	}

	private static String special(String low)
	{
		return OWNER.contains(low) ? "я" : SELF.contains(low) ? "сама" : TARGET.contains(low) ? "цель" : null;
	}

	/** The words of the root start the line at {@code at}, word by word ({@link #rootWord}). */
	private static boolean startsAt(List<String> low, int at, String[] rootWords)
	{
		if ((at + rootWords.length) > low.size())
		{
			return false;
		}
		for (int i = 0; i < rootWords.length; i++)
		{
			if (!rootWord(low.get(at + i), rootWords[i]))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * One word of a quick root: the whole word («summon» is not «summoner», «вызови» is not «вызов»); a root word ending with {@code *}
	 * starts the word («уров*» - «уровень», «уровня»). The names of the creatures keep their own rule ({@code AiNpcNames.rootOf}).
	 */
	static boolean rootWord(String word, String root)
	{
		if (root.endsWith("*"))
		{
			final String start = root.substring(0, root.length() - 1);
			return !start.isEmpty() && word.startsWith(start);
		}
		return word.equals(root);
	}

	/** «телепортируйся», «бафнись», «teleportiruisya»: the companion's own action, not a power over somebody. */
	static boolean reflexive(String low)
	{
		return (low.length() > 4) && (low.endsWith("ся") || low.endsWith("сь") || low.endsWith("sya") || low.endsWith("sia"));
	}

	/** A count: digits (up to {@link AiPowers#COUNT_MAX}) or a number word; -1 - not a number. */
	static int number(String low)
	{
		if (!low.isEmpty() && low.chars().allMatch(Character::isDigit))
		{
			return (low.length() <= 7) ? Math.min(Integer.parseInt(low), AiPowers.COUNT_MAX) : AiPowers.COUNT_MAX;
		}
		final Integer n = NUMBERS.get(low);
		return n == null ? -1 : n;
	}

	/** {@code true}: a power other than {@code gm} fits the line by its keywords ({@link AiPowers#cardsFor}). */
	static boolean wanted(String said)
	{
		for (AiPowers.Power p : AiPowers.cardsFor(said, 2))
		{
			if (!p.verb().equals(AiPowers.GM_VERB))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * AiLlm: the line goes to the agent (its tools and the plan), not to the conversation prompt - the owner of a serving companion with the
	 * mode of powers on (the right of the line as said - {@code AiCompanion.powersFor}) names a power.
	 */
	static boolean forAgent(AiBot bot, String speaker, String said)
	{
		return (said != null) && AiCompanion.powersFor(bot, speaker, said) && wanted(said);
	}

	/** The words of a line (letters and digits), as written. */
	static List<String> words(String text)
	{
		final List<String> out = new ArrayList<>();
		if (text == null)
		{
			return out;
		}
		for (String w : text.split("[^\\p{L}\\p{N}]+"))
		{
			if (!w.isEmpty())
			{
				out.add(w);
			}
		}
		return out;
	}

	static String lower(String text)
	{
		return text.toLowerCase(Locale.ROOT).replace('ё', 'е');
	}
}
