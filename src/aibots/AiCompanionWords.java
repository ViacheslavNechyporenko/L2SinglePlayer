package org.l2jmobius.gameserver.aibots;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Companions (ADR-0036, ADR-0037): the words - the code phrases with their roots and their match (service, release, the modes of powers
 * and of the cloud, the strong cloud model, the negation), and the lines the companions say by code. Logic only: no core, no state. Only
 * the facade files of the family name this class; the others use {@code AiCompanion.phrase} / {@code AiCompanion.Phrase}.
 */
final class AiCompanionWords
{
	// ---------------------------------------------------------------- what they say (code lines; the guide is written from this block and
	// the lines AiCompanion keeps for the files outside the facade: SAY_SERVING_OTHER, SAY_CANNOT_COME, SAY_NO_WAY, SAY_JUMPS_SPENT, WHY_*)

	static final String SAY_ANSWER_MORGHULIS = "Valar Dohaeris.";
	static final String SAY_ANSWER_DOHAERIS = "Valar Morghulis.";
	static final String SAY_RELEASED = "Мир и долгих лет.";
	static final String SAY_RELEASED_PLAIN = "Хорошо. Позовёшь - приду.";
	static final String SAY_TOO_MANY = "У тебя уже трое спутников.";
	static final String SAY_WAIT_IN_GIRAN = "Жду в Гиране, на площади. Позови - приду.";
	static final String SAY_BACK_ON_SQUARE = "Я в Гиране, на площади. Позови - приду.";
	static final String SAY_BACK_WAITING = "Я на месте, жду.";
	/** ADR-0038: a call failed, she goes home ({@link #failLine}). */
	static final String SAY_FAILED_HOME = "Не дошла. Возвращаюсь на площадь Гирана - позови ещё раз.";
	static final String SAY_HOME_AGAIN = "Возвращаюсь на площадь Гирана - позови ещё раз.";
	static final String SAY_NO_BUFFER = "Баффера рядом нет.";
	static final String SAY_BUFF_FAILED = "Не вышло набафаться.";
	static final String SAY_GEAR_ASK = "Мне бы вещи %s-грейда. Дашь через трейд - надену.";
	static final String SAY_POWERS_ON = "Да будет так. Мир слушает.";
	static final String SAY_POWERS_OFF = "Воля Эйнхазад. Силы спят.";
	static final String SAY_CLOUD_ON = "И правда, красиво. Вижу дальше.";
	static final String SAY_CLOUD_OFF = "Стою на земле.";
	static final String SAY_CLOUD_BLOCKED = "Облака затянуло: %s.";
	static final String SAY_POWER_SURE = "%s. Точно?";
	static final String SAY_AS_YOU_SAY = "Как скажешь.";
	static final String SAY_POWERS_ASLEEP = "Силы сейчас не слушаются.";
	static final String SAY_POWER_CANNOT = "Не выйдет: %s.";
	/** ADR-0039: the owner's quick order names several creatures ({@link AiCompanionOrders}): up to three names, «A, B или C». */
	static final String SAY_WHICH = "Кого именно: %s?";
	/** The same, when more names fit than are shown. */
	static final String SAY_WHICH_MORE = "Кого именно: %s? Похожих всего %d.";
	/** The last two of the names in {@link #SAY_WHICH}. */
	static final String WHICH_OR = " или ";
	/** «бей» without a name, and the owner's target is nobody to fight. */
	static final String SAY_NO_FOE = "Не вижу, кого бить. Выбери цель или назови её.";
	static final String SAY_STRONG_ASK_M = "Сам не справлюсь. Позвать старшую?";
	static final String SAY_STRONG_ASK_F = "Сама не справлюсь. Позвать старшую?";
	static final String SAY_STRONG_CALL = "Зову.";
	static final String SAY_STRONG_NONE = "Старшую не дозваться: %s.";
	static final String SAY_STRONG_OFF_M = "Хорошо, дальше сам.";
	static final String SAY_STRONG_OFF_F = "Хорошо, дальше сама.";
	static final String SAY_BUSY = "Сейчас не могу - %s.";
	/** The outcome of a POWER step without the right (goes to the model's report). */
	static final String OUTCOME_NO_RIGHT = "не вышло: силы сейчас не слушаются (режим сил выключен или говорит не хозяин)";
	static final String WHY_NO_CLOUD = "мы говорим без облаков";
	static final String WHY_NO_STRONG = "старшая модель не задана (CloudStrongModel)";
	static final String BUSY_OLYMPIAD = "я на Олимпиаде";
	static final String BUSY_EVENT = "я на турнире";
	static final String BUSY_DUEL = "у меня дуэль";
	static final String BUSY_STORE = "я торгую в лавке";
	static final String BUSY_SIEGE = "я на осаде";
	static final String BUSY_RAID = "я в походе на владыку";
	static final String BUSY_FESTIVAL = "я на Фестивале Тьмы";
	static final String BUSY_DUNGEON = "я в подземелье Печатей";

	// ---------------------------------------------------------------- the code phrases (normalized: lower case, no signs, no name)

	// Speech recognition spells the unstressed vowels as it hears them: "маргулис", "эйнхасад", "кейн".
	private static final List<String> SERVE_MORGHULIS = List.of("валар моргулис", "валор моргулис", "валар маргулис", "valar morghulis", "valar morgulis", "valor morgulis");
	private static final List<String> SERVE_DOHAERIS = List.of("валар дохаэрис", "валор дохаэрис", "valar dohaeris", "valar doheris");
	private static final List<String> RELEASE = List.of("живи долго и процветай", "zhivi dolgo i procvetai", "zhivi dolgo i procvetay", "zhivi dolgo i protsvetai", "zhivi dolgo i protsvetay", "live long and prosper");
	private static final List<String> PLAIN_RELEASE = List.of("иди по своим делам", "иди занимайся своими делами", "иди заниматься своими делами", "занимайся своими делами", "свободна", "ты свободна", "свободен", "ты свободен", "idi po svoim delam", "zanimaisya svoimi delami", "svobodna", "svoboden", "go about your business", "you are free");
	private static final List<String> BUFF = List.of("бафнись", "набафайся", "бафайся", "возьми баф", "bafnis", "nabafaysya", "nabafaisya", "buff yourself", "get buffs");
	/** A plain release may go on by this many words ("свободна, спасибо"). */
	private static final int PLAIN_EXTRA_WORDS = 2;
	// The modes (ADR-0037, section 5): every group has a word starting with one of its roots, in any order (speech and translit spoil the endings).
	private static final List<List<String>> POWERS_ON = List.of(List.of("каин", "кейн", "kain", "cain"), List.of("бог", "bog", "god"), List.of("истинн", "istinn", "true"));
	private static final List<List<String>> POWERS_OFF = List.of(List.of("эйнхазад", "эйнхасад", "айнхазад", "айнхасад", "einhasad", "eynhazad", "einhazad", "ejnhazad"), List.of("власт", "vlast", "воля", "volya", "will"));
	private static final List<List<String>> CLOUD_ON = List.of(List.of("облак", "oblak", "cloud"), List.of("прекрасн", "prekrasn", "beautiful"));
	// Three roots: "с небес - землетрясение" (a line about the sky and earthquake powers) is no mode phrase.
	private static final List<List<String>> CLOUD_OFF = List.of(List.of("спуст", "спуск", "опуст", "spust", "spusk", "come", "descend"), List.of("небес", "nebes", "heaven"), List.of("земл", "zeml", "earth"));
	private static final List<List<String>> STRONG_CALL = List.of(List.of("позов", "позв", "pozov", "pozv"), List.of("старш", "starsh"));
	private static final List<List<String>> STRONG_THINK = List.of(List.of("подума", "podum"), List.of("получш", "poluchsh"));
	private static final List<List<String>> STRONG_OFF = List.of(List.of("хват", "hvat", "khvat"), List.of("старш", "starsh"));
	/** A separate word of negation turns a mode phrase off ("Каин не истинный бог"). */
	private static final List<String> NEGATIONS = List.of("не", "ne", "not");

	private AiCompanionWords()
	{
	}

	/** Lower case, yo -> ye, no signs, without the name {@value AiCompanion#NAME} (Russian "клод" too) and without {@code botName}. */
	static String normalize(String text, String botName)
	{
		if (text == null)
		{
			return "";
		}
		final String plain = text.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ");
		final String bot = botName == null ? "" : botName.toLowerCase(Locale.ROOT);
		return Arrays.stream(plain.split(" ")).filter(w -> !w.isEmpty() && !w.equals("claude") && !w.equals("клод") && !w.equals(bot)).collect(Collectors.joining(" "));
	}

	/** @return the code phrase in a line that may name {@code botName}, or {@code null} */
	static AiCompanion.Phrase phrase(String text, String botName)
	{
		final String n = normalize(text, botName);
		if (n.isEmpty())
		{
			return null;
		}
		if (containsAny(n, SERVE_MORGHULIS) || containsAny(n, SERVE_DOHAERIS))
		{
			return AiCompanion.Phrase.SERVE;
		}
		if (containsAny(n, RELEASE))
		{
			return AiCompanion.Phrase.RELEASE;
		}
		final String[] words = n.split(" ");
		if (Arrays.stream(words).noneMatch(NEGATIONS::contains)) // ADR-0037: "Каин не истинный бог" is no mode phrase.
		{
			final AiCompanion.Phrase mode = mode(words);
			if (mode != null)
			{
				return mode;
			}
		}
		final boolean plain = PLAIN_RELEASE.stream().anyMatch(p -> n.equals(p) || (n.startsWith(p + " ") && (n.substring(p.length() + 1).split(" ").length <= PLAIN_EXTRA_WORDS)));
		return plain ? AiCompanion.Phrase.PLAIN_RELEASE : BUFF.contains(n) ? AiCompanion.Phrase.BUFF : null;
	}

	/** The mode phrases (powers, cloud, the strong model) of a line without negation, or {@code null}. */
	private static AiCompanion.Phrase mode(String[] words)
	{
		if (roots(words, POWERS_ON))
		{
			return AiCompanion.Phrase.POWERS_ON;
		}
		if (roots(words, POWERS_OFF))
		{
			return AiCompanion.Phrase.POWERS_OFF;
		}
		if (roots(words, CLOUD_ON))
		{
			return AiCompanion.Phrase.CLOUD_ON;
		}
		if (roots(words, CLOUD_OFF))
		{
			return AiCompanion.Phrase.CLOUD_OFF;
		}
		if (roots(words, STRONG_OFF))
		{
			return AiCompanion.Phrase.STRONG_OFF;
		}
		return roots(words, STRONG_CALL) || roots(words, STRONG_THINK) ? AiCompanion.Phrase.STRONG_ON : null;
	}

	/** Every group has a word starting with one of its roots. */
	private static boolean roots(String[] words, List<List<String>> groups)
	{
		return groups.stream().allMatch(g -> Arrays.stream(words).anyMatch(w -> g.stream().anyMatch(w::startsWith)));
	}

	/**
	 * The line to the owner after a failed call (ADR-0038). @param home she goes home to the square ({@value AiCompanion#NAME}): "не дошла"
	 * and the way home, a refusal ({@code cannotCome}: she may not come at all) keeps its reason; without a home - the call's own line
	 */
	static String failLine(boolean home, String line, boolean cannotCome)
	{
		if (!home)
		{
			return line;
		}
		return cannotCome && (line != null) ? line + " " + SAY_HOME_AGAIN : SAY_FAILED_HOME;
	}

	/** The answer to the serve phrase: the other half of the greeting. */
	static String serveAnswer(String text)
	{
		return containsAny(normalize(text, null), SERVE_DOHAERIS) ? SAY_ANSWER_DOHAERIS : SAY_ANSWER_MORGHULIS;
	}

	private static boolean containsAny(String normalized, List<String> phrases)
	{
		final String padded = " " + normalized + " ";
		return phrases.stream().anyMatch(p -> padded.contains(" " + p + " "));
	}
}
