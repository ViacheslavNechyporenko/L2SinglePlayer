/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Translit of a live player into Cyrillic (09.12, ADR-0038 sections 3, 5, 7): the client shows no Cyrillic, a Russian player writes in
 * Latin letters, the local model reads such a line badly. The line goes to the model in Cyrillic when it looks like Russian translit.
 * Logic, JDK only: no Mobius core API and no other class of the module.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Russian translit -> Cyrillic (ADR-0038, section 5).
 * <ul>
 * <li>Kept as is: a line with any Cyrillic letter, a line without Latin words; a word with a digit ({@code Zarek52}, {@code x5}), a word
 * for which {@code isName} is true, a word with a capital letter that is not the first word of the line, game shorthand ({@link #NEUTRAL}:
 * {@code tp}, {@code pvp}, ...).</li>
 * <li>The other words are the candidates. Each is Russian (a firm word of {@link #RU}, or more Russian features than English ones),
 * English (a firm word of {@link #EN}, or more English features) or nothing (a word in both lists, a word without features).</li>
 * <li>One or two candidates: Russian only when every one is in {@link #RU} and at least one of them is not in {@link #EN} as well.</li>
 * <li>Three and more: Russian when at least two are Russian and none English; with English words - when the Russian ones are at least
 * twice as many as the English ones and at least half of all candidates. Anything else is a doubt: the line is not touched.</li>
 * <li>Conversion: the exact spelling from {@link #RU} first (it gives the right "ы / и / й", "э" of {@code eto}), else the letter table -
 * the reverse of {@code AiSocial.transliterate} plus the way people write. English words of a Russian line stay Latin.</li>
 * </ul>
 */
final class AiTranslit
{
	/** {@code life.ini} TranslitToCyrillic (yes / no, default yes). */
	private static volatile boolean _enabled = true;

	/** Frequent Russian words in translit, every spelling people use: "spelling|spelling:кириллица". */
	private static final String[] RU_WORDS = String.join(" ", //
		// Small words.
		"a:а i:и u:у o:о v:в vo:во k:к ko:ко s:с so:со na:на za:за iz:из ot:от do:до po:по pod:под nad:над pro:про bez:без",
		"dlya|dlja|dlia:для cherez:через posle:после ne:не ni:ни net:нет da:да no:но ili:или to:то zhe:же li:ли by:бы uzhe|uje:уже",
		"eshche|eshe|esche|eshchyo|eshyo|eschyo|ischo|esho:ещё tozhe|toje:тоже tak:так kak:как tut:тут tam:там zdes|zdes':здесь",
		"syuda|sjuda|suda|siuda:сюда tuda:туда kuda:куда gde:где otkuda:откуда otsyuda|otsjuda|otsuda:отсюда kogda:когда togda:тогда",
		"seichas|seychas|sejchas|sichas|sechas:сейчас potom:потом poka:пока skoro:скоро bystro|bistro:быстро bystree|bistree:быстрее",
		"srazu:сразу opyat|opyat'|opiat|opjat:опять snova:снова vsegda:всегда nikogda:никогда segodnya|segodnja:сегодня zavtra:завтра",
		"pochemu:почему zachem:зачем skolko|skol'ko:сколько mnogo:много malo:мало nemnogo:немного ochen|ochen':очень",
		"tolko|tol'ko:только prosto:просто vot:вот nu:ну ladno:ладно horosho|khorosho|harasho|xorosho:хорошо ploho|plokho:плохо",
		"normalno|normal'no:нормально norm:норм spasibo|spasib|pasib|spsb:спасибо",
		"pozhaluysta|pozhalujsta|pozhaluista|pojaluista|pojaluysta:пожалуйста privet:привет privetik:приветик",
		"zdravstvui|zdravstvuy|zdravstvuj:здравствуй davai|davay|davaj:давай vmeste:вместе pora:пора aga:ага ugu:угу ura:ура blin:блин",
		"oi|oj:ой",
		// Pronouns.
		"ya|ja:я ty:ты vy:вы my:мы on:он ona:она ono:оно oni:они menya|menja|menia:меня mne:мне mnoi|mnoy|mnoj:мной",
		"tebya|tebja|tebia:тебя tebe:тебе toboi|toboy|toboj:тобой nas:нас nam:нам vas:вас vam:вам ego|evo|yego:его eyo|ejo|yeyo:её",
		"emu:ему ei|ej:ей ih|ikh:их sebya|sebja:себя sebe:себе svoi|svoy|svoj:свой moi|moy|moj:мой moya|moja:моя moe|moyo|mojo:моё",
		"tvoi|tvoy|tvoj:твой tvoya|tvoja:твоя nash:наш vash:ваш kto:кто chto|shto:что cho|chyo|chio:чё chego|chevo:чего kogo|kovo:кого",
		"komu:кому kakoi|kakoy|kakoj:какой kakaya|kakaja:какая etot|etat:этот eta:эта eto:это etu:эту etogo:этого tot:тот vse:все",
		"vsyo|vsio|vsjo:всё vsem:всем vseh|vsekh:всех",
		// Verbs.
		"idi:иди idu:иду idem|idyom|idjom:идём idti:идти idesh|idesh'|idyosh|idyosh':идёшь",
		"poidem|poydem|pojdem|poidyom|poydyom|pojdyom:пойдём poshli:пошли poshel|poshyol:пошёл hodi|khodi:ходи uhodi|ukhodi:уходи",
		"uhozhu|ukhozhu:ухожу stoi|stoy|stoj:стой stoish|stoish':стоишь stoyu|stoju:стою zhdi|jdi:жди zhdu:жду",
		"podozhdi|podojdi:подожди pogodi:погоди begi:беги bezhim:бежим bei|bej|bey:бей ubei|ubej|ubey:убей atakui|atakuy|atakuj:атакуй",
		"dai|day|daj:дай daite|dayte|dajte:дайте dat|dat':дать sdelai|sdelay|sdelaj:сделай delai|delay|delaj:делай delat|delat':делать",
		"delaesh|delaesh':делаешь pomogi:помоги pomoch|pomoch':помочь pomogu:помогу pomosch|pomosch'|pomoshch|pomoshch'|pomosh:помощь",
		"bafni:бафни bafai|bafay|bafaj:бафай baf:баф bafy|bafi:бафы hil|khil:хил hilni|khilni:хильни lechi:лечи",
		"sledui|sleduy|sleduj:следуй smotri:смотри slushai|slushay|slushaj:слушай skazhi|skaji:скажи govori:говори",
		"znayu|znaju|znau:знаю ponyal|ponial|ponjal:понял ponyala|ponjala:поняла hochu|khochu:хочу",
		"hochesh|hochesh'|khochesh|khochesh':хочешь mogu:могу mozhesh|mozhesh'|mojesh:можешь mozhno|mojno:можно nado:надо",
		"nuzhno|nujno:нужно nuzhen|nujen:нужен nuzhna|nujna:нужна nuzhny|nujny:нужны budu:буду budesh|budesh':будешь est|est':есть",
		"byl:был byla:была bylo:было vozmi|voz'mi:возьми beri:бери kupi:купи prodai|proday|prodaj:продай otdai|otday|otdaj:отдай",
		"verni:верни sidi:сиди sadis|sadis':садись vstavai|vstavay|vstavaj:вставай otdyhai|otdykhai|otdyhay:отдыхай umer:умер",
		"voskresi:воскреси resni:ресни dumayu|dumaju:думаю ubivai|ubivay|ubivaj:убивай napadai|napaday|napadaj:нападай",
		"derzhis|derzhis':держись otstan|otstan':отстань molchi:молчи ustal:устал ustala:устала gotov:готов gotova:готова",
		// Nouns and numbers.
		"adena:адена adeny|adeni:адены aden:аден adenu:адену dengi|den'gi:деньги deneg:денег mob:моб moby|mobi:мобы mobov:мобов",
		"moba:моба bot:бот boty|boti:боты gorod:город gorode:городе domoi|domoy|domoj:домой dom:дом mesto:место meste:месте",
		"mesta:места drug:друг brat:брат bratan:братан bog:бог kain:каин istinny|istinnyj|istinnyi|istinnyy|istinnij|istinniy:истинный",
		"hozyain|khozyain|hozain|hozjain:хозяин igrok:игрок igra:игра pati:пати klan:клан kvest:квест shmot:шмот bronya|bronja:броня",
		"banki:банки banka:банка soski:соски uroven|uroven':уровень opyt:опыт vremya|vremja:время chas:час raz:раз delo:дело dela:дела",
		"boss:босс voin:воин mag:маг odin:один dva:два tri:три sto:сто").split(" ");

	/** Frequent English words and game slang. A word of both lists ("no", "to", "my", "day") is a doubt and counts for nobody. */
	private static final String EN_WORDS = String.join(" ", //
		"the a an and or but if of in on at to for from with by about as is are was were be been being am do does did done have has had will",
		"would can could should shall may might must not no yes yeah yep yup nope i you he she it we they me him her us them my your yours his",
		"its our their this that these those what who whom whose where when why how which there here now then just only also too very so more",
		"most some any all many much few one two three up down out off over again back go goes going gone went come comes coming came get gets",
		"got give gave take took make made see saw seen look looking know think want wanna need like love help wait stop stay follow move run",
		"walk sit stand kill attack heal buff buffs rebuff rez party pt clan guild quest item items drop loot trade sell buy price shop town city",
		"home way place boss mob mobs monster monsters level exp skill skills weapon armor gear set ring earring necklace scroll potion potions",
		"shot shots soulshot soulshots spiritshot spiritshots arrow arrows hello hi hey bye thanks thank thx tnx please pls plz sorry sry okay",
		"lol lmao rofl gg wp gl hf brb afk omg wtf idk np wtb wts wtt lf lfg lfp lfm inv invite pm guys dude bro mate friend good bad nice cool",
		"great best new old big small fast slow full empty free dead alive ready sure fine right left wrong well still yet ever never always",
		"already maybe really today tomorrow time day night people player players man men woman world game play playing server bot bots let",
		"lets let's don't dont can't cant i'm im it's you're youre i'll won't wont didn't didnt isn't isnt that's thats what's whats doesn't",
		"doesnt u ur tell say said talk speak ask call find found use try work keep turn start end open close leave join show gonna gotta sup",
		"yo nothing something anything everything everyone someone thing things because cause than into under near far first last next other",
		"another each every own same such enough while until before after since through without guy lady sir master owner protect guard fight",
		"war siege castle raid epic dungeon cave forest gate gatekeeper teleport warehouse grocer blacksmith reward die died ya ty delay drug ego",
		"pro o'clock hour hours minute sec");

	/** Game shorthand of both languages: never converted, never counted. */
	private static final String NEUTRAL_WORDS = "tp pk pvp hp mp cp ss bss sps bsps soe gk rb xp sp lvl ok npc aoe gm cc";

	/** Translit spelling -> Cyrillic word (lower case). */
	private static final Map<String, String> RU = new HashMap<>();
	private static final Set<String> EN = new HashSet<>();
	private static final Set<String> NEUTRAL = new HashSet<>();
	static
	{
		for (String entry : RU_WORDS)
		{
			final int colon = entry.lastIndexOf(':');
			final String cyrillic = entry.substring(colon + 1);
			for (String spelling : entry.substring(0, colon).split("\\|"))
			{
				RU.put(spelling, cyrillic);
			}
		}
		for (String word : EN_WORDS.split(" "))
		{
			EN.add(word);
		}
		for (String word : NEUTRAL_WORDS.split(" "))
		{
			NEUTRAL.add(word);
		}
	}

	/** Two and more Latin letters -> one Cyrillic letter, the longest first ({@code AiSocial.transliterate} writes "щ" as "sch"). */
	private static final String[] MULTI = "shch:щ sch:щ zh:ж kh:х ch:ч sh:ш ts:ц yu:ю ju:ю ya:я ja:я yo:ё jo:ё '':ъ".split(" ");

	/** One Latin letter a..z -> Cyrillic; '?' - decided by the position (i, j, y). */
	private static final String SINGLE = "абцдефгх??клмнопкрстуввх?з";
	private static final String VOWELS = "аеёиоуыэюя";
	/** Russian word endings (adjectives, genitive, infinitive, "-ешь", "-ся"). */
	private static final String[] RU_ENDINGS = "yj ij iy yy oj ej aj uj ogo ego aya yaya oye yye iye ami ov tsya t'sya at' it' et' ut' esh' ish'".split(" ");
	/** English word endings and contractions. */
	private static final String[] EN_ENDINGS = "ing tion n't 's 're 'll 've 'm 'd".split(" ");
	/** English letter groups. */
	private static final String[] EN_PARTS = "th w q x ee oo ea ou ck gh".split(" ");

	private AiTranslit()
	{
	}

	/** {@code life.ini} TranslitToCyrillic. */
	static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	/** The line of a live player for the model: Cyrillic when enabled and it looks like Russian translit, else the same string. */
	static String read(String text, Predicate<String> isName)
	{
		if (!_enabled || !looksRussian(text, isName))
		{
			return text;
		}
		return toCyrillic(text, isName);
	}

	/** Pure: does the line look like Russian written in Latin letters (doubt = no). */
	static boolean looksRussian(String text, Predicate<String> isName)
	{
		if ((text == null) || text.isBlank() || hasCyrillic(text))
		{
			return false;
		}
		int candidates = 0;
		int russian = 0;
		int english = 0;
		boolean allListed = true;
		boolean anyFirm = false;
		int pos = 0;
		boolean first = true;
		while ((pos = nextWord(text, pos)) >= 0)
		{
			final int end = wordEnd(text, pos);
			final String word = text.substring(pos, end);
			final boolean candidate = candidate(word, first || afterStop(text, pos), isName);
			first = false;
			pos = end;
			if (!candidate)
			{
				continue;
			}
			candidates++;
			final String key = word.toLowerCase(Locale.ROOT);
			final boolean inRu = RU.containsKey(key);
			final boolean inEn = EN.contains(stripApostrophes(key));
			if (!inRu)
			{
				allListed = false;
			}
			else if (!inEn)
			{
				anyFirm = true;
			}
			if (inRu && inEn)
			{
				continue;
			}
			if (inRu)
			{
				russian++;
			}
			else if (inEn)
			{
				english++;
			}
			else
			{
				final int score = ruFeatures(key) - enFeatures(key);
				if (score > 0)
				{
					russian++;
				}
				else if (score < 0)
				{
					english++;
				}
			}
		}
		if (candidates == 0)
		{
			return false;
		}
		if (candidates <= 2)
		{
			return allListed && anyFirm;
		}
		if (english == 0)
		{
			return russian >= 2;
		}
		return (russian >= (2 * english)) && ((russian * 2) >= candidates);
	}

	/**
	 * Pure: the candidate words in Cyrillic. Names, capitalized words past the first one, words with digits, shorthand, words of {@link #EN}
	 * only and words with more English features than Russian ones stay as they are.
	 */
	static String toCyrillic(String text, Predicate<String> isName)
	{
		if ((text == null) || text.isEmpty())
		{
			return text;
		}
		final StringBuilder sb = new StringBuilder(text.length() + 8);
		int done = 0;
		int pos = 0;
		boolean first = true;
		while ((pos = nextWord(text, pos)) >= 0)
		{
			final int end = wordEnd(text, pos);
			final String word = text.substring(pos, end);
			sb.append(text, done, pos);
			done = end;
			final boolean candidate = candidate(word, first || afterStop(text, pos), isName);
			first = false;
			pos = end;
			final String key = word.toLowerCase(Locale.ROOT);
			if (!candidate || (!RU.containsKey(key) && (EN.contains(stripApostrophes(key)) || (enFeatures(key) > ruFeatures(key)))))
			{
				sb.append(word);
				continue;
			}
			final String cyrillic = RU.containsKey(key) ? RU.get(key) : convert(key);
			sb.append(withCase(word, cyrillic));
		}
		sb.append(text, done, text.length());
		return sb.toString();
	}

	/** The word at {@code pos} starts a sentence: the nearest character before it that is not a space is '.', '!' or '?'. */
	private static boolean afterStop(String text, int pos)
	{
		int i = pos - 1;
		while ((i >= 0) && Character.isWhitespace(text.charAt(i)))
		{
			i--;
		}
		return (i >= 0) && (".!?".indexOf(text.charAt(i)) >= 0);
	}

	/** A word that may be translated: no digit, not a name, not capitalized past the first word of a sentence, not shorthand. */
	private static boolean candidate(String word, boolean first, Predicate<String> isName)
	{
		for (int i = 0; i < word.length(); i++)
		{
			if (Character.isDigit(word.charAt(i)))
			{
				return false;
			}
		}
		final String bare = stripApostrophes(word);
		if (bare.isEmpty() || ((isName != null) && isName.test(bare)))
		{
			return false;
		}
		if (!first && Character.isUpperCase(word.charAt(0)))
		{
			return false;
		}
		return !NEUTRAL.contains(bare.toLowerCase(Locale.ROOT));
	}

	/** Start of the next word (an ASCII letter or digit) at or after {@code from}, or -1. */
	private static int nextWord(String text, int from)
	{
		for (int i = from; i < text.length(); i++)
		{
			if (latin(text.charAt(i)) || digit(text.charAt(i)))
			{
				return i;
			}
		}
		return -1;
	}

	/** End of the word at {@code start}: letters and digits, apostrophes / quotes between letters, soft-sign apostrophes at the end. */
	private static int wordEnd(String text, int start)
	{
		final int len = text.length();
		final boolean quoted = (start > 0) && (text.charAt(start - 1) == '\'');
		int i = start;
		while (i < len)
		{
			final char c = text.charAt(i);
			if (latin(c) || digit(c))
			{
				i++;
				continue;
			}
			if ((c != '\'') && (c != '"'))
			{
				break;
			}
			int j = i;
			while ((j < len) && ((text.charAt(j) == '\'') || (text.charAt(j) == '"')))
			{
				j++;
			}
			if ((j < len) && latin(text.charAt(j)))
			{
				i = j;
				continue;
			}
			if (!quoted)
			{
				while ((i < len) && (text.charAt(i) == '\''))
				{
					i++;
				}
			}
			break;
		}
		return i;
	}

	/** Letter table for a word that is not in {@link #RU} (lower case in, lower case out). */
	static String convert(String key)
	{
		final StringBuilder sb = new StringBuilder(key.length());
		final int len = key.length();
		int i = 0;
		while (i < len)
		{
			final char c = key.charAt(i);
			if (key.startsWith("tsya", i) && ((i + 4) == len))
			{
				sb.append("тся");
				i += 4;
				continue;
			}
			if ((i == 0) && (key.startsWith("ye") || key.startsWith("je")))
			{
				sb.append('е');
				i += 2;
				continue;
			}
			int taken = 0;
			for (String pair : MULTI)
			{
				final int colon = pair.lastIndexOf(':');
				if (key.startsWith(pair.substring(0, colon), i))
				{
					taken = colon;
					sb.append(pair, colon + 1, pair.length());
					break;
				}
			}
			if (taken > 0)
			{
				i += taken;
				continue;
			}
			final char prev = sb.isEmpty() ? 0 : sb.charAt(sb.length() - 1);
			final boolean afterVowel = (prev != 0) && (VOWELS.indexOf(prev) >= 0);
			if (c == '\'')
			{
				sb.append('ь');
			}
			else if (c == '"')
			{
				sb.append('ъ');
			}
			else if (c == 'y')
			{
				sb.append(afterVowel ? 'й' : 'ы');
			}
			else if (c == 'j')
			{
				sb.append('й');
			}
			else if (c == 'i')
			{
				sb.append((afterVowel && (prev != 'и') && (i == (len - 1))) ? 'й' : 'и');
			}
			else if ((c >= 'a') && (c <= 'z'))
			{
				sb.append(SINGLE.charAt(c - 'a'));
			}
			else
			{
				sb.append(c);
			}
			i++;
		}
		return sb.toString();
	}

	/** The case of the source word on the Cyrillic one: all capitals (two letters and more) or the first capital. */
	private static String withCase(String word, String cyrillic)
	{
		if (cyrillic.isEmpty())
		{
			return cyrillic;
		}
		int letters = 0;
		boolean allUpper = true;
		for (int i = 0; i < word.length(); i++)
		{
			final char c = word.charAt(i);
			if (latin(c))
			{
				letters++;
				if (!Character.isUpperCase(c))
				{
					allUpper = false;
				}
			}
		}
		if (allUpper && (letters >= 2))
		{
			return cyrillic.toUpperCase(Locale.ROOT);
		}
		if (Character.isUpperCase(word.charAt(0)))
		{
			return Character.toUpperCase(cyrillic.charAt(0)) + cyrillic.substring(1);
		}
		return cyrillic;
	}

	/** Russian features of a lower-case word: zh, kh, sch, ts at the start, a soft-sign apostrophe, "ya / yu / yo" after a consonant, endings. */
	static int ruFeatures(String key)
	{
		int score = 0;
		if (key.contains("zh") || key.contains("kh") || key.contains("sch"))
		{
			score++;
		}
		if (key.startsWith("ts"))
		{
			score++;
		}
		if (((key.indexOf('\'') >= 0) || (key.indexOf('"') >= 0)) && !endsWithAny(key, EN_ENDINGS))
		{
			score++;
		}
		for (int i = 1; (i + 1) < key.length(); i++)
		{
			final char c = key.charAt(i);
			final char next = key.charAt(i + 1);
			if ((c == 'y') && ((next == 'a') || (next == 'u') || (next == 'o')) && consonant(key.charAt(i - 1)))
			{
				score++;
				break;
			}
		}
		for (int i = 0; i < key.length(); i++)
		{
			if ((key.charAt(i) == 'j') && (((i + 1) == key.length()) || consonant(key.charAt(i + 1))))
			{
				score++;
				break;
			}
		}
		if (endsWithAny(key, RU_ENDINGS))
		{
			score++;
		}
		return score;
	}

	/** English features of a lower-case word: th, w, q, x, ee, oo, ea, ou, ck, gh, endings -ing, -tion, contractions. */
	static int enFeatures(String key)
	{
		int score = 0;
		for (String part : EN_PARTS)
		{
			if (key.contains(part))
			{
				score++;
			}
		}
		if (endsWithAny(key, EN_ENDINGS))
		{
			score++;
		}
		return score;
	}

	private static boolean endsWithAny(String key, String[] endings)
	{
		for (String ending : endings)
		{
			if (key.endsWith(ending) && (key.length() > ending.length()))
			{
				return true;
			}
		}
		return false;
	}

	private static String stripApostrophes(String word)
	{
		int end = word.length();
		while ((end > 0) && (word.charAt(end - 1) == '\''))
		{
			end--;
		}
		return word.substring(0, end);
	}

	private static boolean hasCyrillic(String text)
	{
		for (int i = 0; i < text.length(); i++)
		{
			if (Character.UnicodeBlock.of(text.charAt(i)) == Character.UnicodeBlock.CYRILLIC)
			{
				return true;
			}
		}
		return false;
	}

	private static boolean latin(char c)
	{
		return ((c >= 'a') && (c <= 'z')) || ((c >= 'A') && (c <= 'Z'));
	}

	private static boolean digit(char c)
	{
		return (c >= '0') && (c <= '9');
	}

	private static boolean consonant(char c)
	{
		return (c >= 'a') && (c <= 'z') && ("aeiouy".indexOf(c) < 0);
	}
}
