package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Voice (ADR-0037, section 8): the server side of the voice helper (src\voice). Paths in the map editor's web server (127.0.0.1 only;
 * POST with the header X-AiMap - checked by {@link AiMap} before this class is asked).
 * <ul>
 * <li><b>out</b>: the lines of companions on service (a whisper to the owner, a general / party line with the owner online and near) go
 * to a queue of the last {@value #KEEP} lines - Russian text as said, before the transliteration of the client; the helper reads it
 * aloud ({@code GET /api/voice/heard?after=N});</li>
 * <li><b>in</b>: a recognized line of the player ({@code POST /api/voice/say?mode=general|whisper}, plain text) goes to the chat as his
 * own line (ADR-0039). {@value #MODE_GENERAL} (the mouse wheel; no mode too): always the general chat around him, never a whisper - the
 * words naming bots are put as their nicks ({@link #nicked}). {@value #MODE_WHISPER} (numpad "+"): a whisper to the bot named in it,
 * else to the bot he whispered last ({@link #whispered}), else refused ({@link #WHY_NO_NAME}). Names are compared by consonants; a word
 * of a code phrase names nobody ({@link #phraseWord}). The player sees the line in his chat window ({@link AiSocial#echo});</li>
 * <li><b>hint</b>: the words the recognition should know ({@code GET /api/voice/hint}).</li>
 * </ul>
 * Logic only: getters of Player, the module ({@link AiSocial}, {@link AiCompanion}, {@link AiBotManager}). The pure rules ({@link #decide},
 * {@link #nicked}, {@link #routeWhisper}, {@link #skeleton}, {@link #heardText}, {@link #spoken}, {@link #voiced}) take facts and are
 * checked by tools\voice_test\VoiceServerTest.
 */
final class AiVoice
{
	/** Lines kept in the queue (the oldest go first). */
	static final int KEEP = 60;
	/** A queued line is cut to this many characters. */
	static final int TEXT_MAX = 300;
	/** A general / party line of a companion is read aloud only with the owner this close (game units). */
	static final int OWNER_NEAR = 1500;
	/** The hint is at most this many characters. */
	static final int HINT_MAX = 400;
	/** A word or a name with fewer consonants than this is not compared. */
	static final int MIN_CONSONANTS = 2;
	/** A bot that is not the speaker's companion is named only in this many first words of the line. */
	static final int STRANGER_WORDS = 2;
	/** Past the first {@value #STRANGER_WORDS} words of a general line a companion is named only by a name of at least this many consonants. */
	static final int INNER_CONSONANTS = 3;
	/** A bot that is not the speaker's companion is named in a general line only this close to him (game units). */
	static final int STRANGER_NEAR = 1500;
	/** The mode of a line: the general chat around the speaker (the mouse wheel; a request without a mode too). */
	static final String MODE_GENERAL = "general";
	/** The mode of a line: a whisper (numpad "+"). */
	static final String MODE_WHISPER = "whisper";
	/** A whisper with no name in it and nobody whispered before: refused; the helper prints it, the player sees it transliterated. */
	static final String WHY_NO_NAME = "Чтобы шепнуть, укажите имя";
	/** "To whom" of a refused line on the settings page: this and the reason. */
	static final String TO_REFUSED = "не отправлено: ";
	static final String VOICE_CLAUDE = "claude";
	static final String VOICE_FEMALE = "female";
	static final String VOICE_MALE = "male";
	static final String WHY_EMPTY = "пусто";
	static final String WHY_NO_PLAYER = "в игре нет игрока";
	static final String TO_GENERAL = "общий чат";
	/** "To whom" of a line to the speaker's animated NPC (it goes to the general chat, where the NPC hears it). */
	static final String TO_PUPPET = "NPC";
	/** The fixed words of the hint: the code phrases, the names of the world, the towns. */
	static final String HINT_WORDS = "Клод, Валар Моргулис, Каин, Эйнхазад, Живи долго и процветай, Гиран, Аден, Дион, Глудио, Глудин, Орен, Годдард, Руна, Шутгарт, Хейн, Охотничья деревня";
	private static final String QUOTES = "\"'`«»„“”‘’‚";
	private static final String CYR = "абвгдеёжзийклмнопрстуфхцчшщъыьэюя";
	private static final String[] LAT = "a b v g d e yo zh z i y k l m n o p r s t u f h ts ch sh sch - y - e yu ya".split(" ");
	private static final String VOWELS = "aeiouy";

	/** A line of the queue. */
	record Line(long id, String speaker, String voice, String text)
	{
	}

	/** A bot in the game as the speaker sees it: his companion on service or not, {@value AiCompanion#NAME} or not, how far. */
	record Bot(String name, boolean companion, boolean claude, double distance)
	{
	}

	/**
	 * Where a recognized line goes ({@link #decide}): {@code ok} false - refused (nothing sent); {@code to} - the bot whispered, {@code null} -
	 * the general chat; {@code text} - the line as it goes; {@code why} - "to whom" for the helper and the settings page, or the refusal.
	 */
	record Route(boolean ok, String to, String text, String why)
	{
	}

	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{Nd}]+");
	/** Lower-case name of a live player - the nick of the bot he whispered last (memory only: empty after a restart). */
	private static final Map<String, String> WHISPERED = new ConcurrentHashMap<>();
	private static final ArrayDeque<Line> LINES = new ArrayDeque<>();
	/** The id of the last queued line (0: none since the start); guarded by {@link #LINES}. */
	private static long _lastId;
	private static volatile long _helperSeenMs;
	private static volatile String _lastHeard = "";
	private static volatile long _lastHeardMs;
	private static volatile String _lastTo = "";
	private static volatile String _lastSaid = "";

	private AiVoice()
	{
	}

	// ---------------------------------------------------------------- out: lines of companions

	/**
	 * A line of a bot before the transliteration of the client ({@link AiSocial} whisper / say). Queued only for a companion on service:
	 * a whisper to its owner, or a general / party line with the owner online and within {@value #OWNER_NEAR}.
	 * @param to the receiver of a whisper, else {@code null}
	 */
	static void said(Player bot, Player to, ChatType channel, String text)
	{
		if ((bot == null) || (text == null) || text.isBlank() || ((channel != ChatType.WHISPER) && (channel != ChatType.GENERAL) && (channel != ChatType.PARTY)))
		{
			return;
		}
		final String name = bot.getName();
		if (!AiCompanion.serving(name))
		{
			return;
		}
		final String owner = AiCompanion.owner(name);
		final Player boss = (channel == ChatType.WHISPER) ? to : livePlayer(owner);
		final double distance = (boss == null) ? Double.MAX_VALUE : bot.calculateDistance3D(boss);
		if (!voiced(owner, channel, (boss == null) ? null : boss.getName(), (boss != null) && boss.isOnline(), distance))
		{
			return;
		}
		speak(name, voiceOf(AiCompanion.is(name), bot.getAppearance().isFemale()), text);
	}

	/** The rule of {@link #said} on facts: whom the line is for, is the owner online, how far. */
	static boolean voiced(String owner, ChatType channel, String toName, boolean ownerOnline, double ownerDistance)
	{
		if ((owner == null) || owner.isEmpty())
		{
			return false;
		}
		if (channel == ChatType.WHISPER)
		{
			return owner.equalsIgnoreCase(toName);
		}
		if ((channel == ChatType.GENERAL) || (channel == ChatType.PARTY))
		{
			return ownerOnline && owner.equalsIgnoreCase(toName) && (ownerDistance <= OWNER_NEAR);
		}
		return false;
	}

	static String voiceOf(boolean claude, boolean female)
	{
		return claude ? VOICE_CLAUDE : (female ? VOICE_FEMALE : VOICE_MALE);
	}

	/**
	 * Puts a line into the queue straight away (the speakers that are not bots - the revived NPCs of ADR-0037 section 9 - use it).
	 * @param voice "claude", "female" or "male"
	 * @return the id of the line, or 0 when nothing was queued (no speaker, no text)
	 */
	static long speak(String speaker, String voice, String text)
	{
		final String line = spoken(text);
		if ((speaker == null) || speaker.isBlank() || line.isEmpty())
		{
			return 0;
		}
		final String kind = ((voice == null) || voice.isBlank()) ? VOICE_MALE : voice;
		final long id;
		final int size;
		synchronized (LINES)
		{
			id = ++_lastId;
			LINES.addLast(new Line(id, speaker, kind, line));
			while (LINES.size() > KEEP)
			{
				LINES.removeFirst();
			}
			size = LINES.size();
		}
		_lastSaid = speaker + ": " + line;
		if (AiDebugLog.on(speaker))
		{
			AiDebugLog.log(speaker, "VOICE", "queued #" + id + " (" + kind + ", queue " + size + "): " + line);
		}
		return id;
	}

	/** A line to read aloud: one line, whitespace runs as one space, at most {@value #TEXT_MAX} characters (cut at a space if one is near). */
	static String spoken(String text)
	{
		final String line = (text == null) ? "" : text.replaceAll("\\s+", " ").trim();
		if (line.length() <= TEXT_MAX)
		{
			return line;
		}
		final int space = line.lastIndexOf(' ', TEXT_MAX);
		return ((space > (TEXT_MAX / 2)) ? line.substring(0, space) : line.substring(0, TEXT_MAX)).trim();
	}

	/** The lines after {@code after} and the id of the newest line (0: none since the start); the time of the helper's last poll is kept. */
	static String heardJson(long after)
	{
		_helperSeenMs = System.currentTimeMillis();
		final List<Line> fresh = new ArrayList<>();
		final long last;
		synchronized (LINES)
		{
			last = _lastId;
			for (Line line : LINES)
			{
				if (line.id() > after)
				{
					fresh.add(line);
				}
			}
		}
		final StringBuilder sb = new StringBuilder(64 + (fresh.size() * 96)).append("{\"last\":").append(last).append(",\"lines\":[");
		for (int i = 0; i < fresh.size(); i++)
		{
			final Line line = fresh.get(i);
			sb.append((i > 0) ? "," : "").append("{\"id\":").append(line.id()).append(",\"speaker\":").append(AiLlm.jsonString(line.speaker())).append(",\"voice\":").append(AiLlm.jsonString(line.voice())).append(",\"text\":").append(AiLlm.jsonString(line.text())).append('}');
		}
		return sb.append("]}").toString();
	}

	/** Harness: the queue and the state as after a restart of the server. */
	static void forget()
	{
		synchronized (LINES)
		{
			LINES.clear();
			_lastId = 0;
		}
		_helperSeenMs = 0;
		_lastHeard = "";
		_lastHeardMs = 0;
		_lastTo = "";
		_lastSaid = "";
		WHISPERED.clear();
	}

	// ---------------------------------------------------------------- in: a recognized line of the player

	/** The recognized line: one line, no framing quotes, no dots at the end; "" without a single letter. */
	static String heardText(String text)
	{
		String line = (text == null) ? "" : text.replaceAll("\\s+", " ").trim();
		String before;
		do
		{
			before = line;
			while (!line.isEmpty() && ((line.charAt(line.length() - 1) == '.') || (line.charAt(line.length() - 1) == '…') || (QUOTES.indexOf(line.charAt(line.length() - 1)) >= 0)))
			{
				line = line.substring(0, line.length() - 1).trim();
			}
			while (!line.isEmpty() && (QUOTES.indexOf(line.charAt(0)) >= 0))
			{
				line = line.substring(1).trim();
			}
		}
		while (!line.equals(before));
		return line.codePoints().anyMatch(Character::isLetter) ? line : "";
	}

	/** The words of a line (letters and digits). */
	static List<String> words(String text)
	{
		final List<String> out = new ArrayList<>();
		for (String word : text.split("[^\\p{L}\\p{Nd}]+"))
		{
			if (!word.isEmpty())
			{
				out.add(word);
			}
		}
		return out;
	}

	/**
	 * The consonants of a word or a name: Cyrillic to Latin by a table, c / k / q as k, ph as f, w as v, x as ks; vowels (y too), soft and
	 * hard signs out, a run of one consonant as one ("Клод" = "Claude" = kld, "Орард" = "Orard" = rd).
	 */
	static String skeleton(String word)
	{
		final String lower = word.toLowerCase(Locale.ROOT);
		final StringBuilder latin = new StringBuilder(lower.length() + 4);
		for (int i = 0; i < lower.length(); i++)
		{
			final char c = lower.charAt(i);
			final int at = CYR.indexOf(c);
			latin.append((at < 0) ? String.valueOf(c) : LAT[at]);
		}
		final String plain = latin.toString().replace("ph", "f").replace('c', 'k').replace('q', 'k').replace('w', 'v').replace("x", "ks");
		final StringBuilder out = new StringBuilder(plain.length());
		char previous = 0;
		for (int i = 0; i < plain.length(); i++)
		{
			final char c = plain.charAt(i);
			if ((c < 'a') || (c > 'z') || (VOWELS.indexOf(c) >= 0) || (c == previous))
			{
				continue;
			}
			out.append(c);
			previous = c;
		}
		return out.toString();
	}

	/** The word names the bot: both have at least {@value #MIN_CONSONANTS} consonants and the same ones. */
	static boolean names(String word, String botName)
	{
		final String a = skeleton(word);
		return (a.length() >= MIN_CONSONANTS) && a.equals(skeleton(botName));
	}

	/** The mode of {@code POST /api/voice/say?mode=}: {@value #MODE_WHISPER} as asked; anything else, none too - {@value #MODE_GENERAL}. */
	static String mode(String value)
	{
		return (value != null) && MODE_WHISPER.equalsIgnoreCase(value.trim()) ? MODE_WHISPER : MODE_GENERAL;
	}

	/**
	 * The word is a part of a code phrase in the line, not a name: the line holds a code phrase ({@link AiCompanion#phrase}) and without this
	 * word (every time it occurs) it does not ("Валар" of "Валар Моргулис" is not the bot Valor46; "Клод" of "Клод, Валар Моргулис" is a name).
	 */
	static boolean phraseWord(String line, String word)
	{
		if ((line == null) || (word == null) || (AiCompanion.phrase(line) == null))
		{
			return false;
		}
		final StringBuilder rest = new StringBuilder(line.length());
		for (String other : words(line))
		{
			if (!other.equalsIgnoreCase(word))
			{
				rest.append(' ').append(other);
			}
		}
		return AiCompanion.phrase(rest.toString()) == null;
	}

	/** For each word of {@link #words}{@code (line)}: is it a word of a code phrase ({@link #phraseWord}). */
	private static boolean[] codeWords(String line, List<String> words)
	{
		final boolean[] code = new boolean[words.size()];
		if (AiCompanion.phrase(line) == null)
		{
			return code;
		}
		for (int i = 0; i < code.length; i++)
		{
			code[i] = phraseWord(line, words.get(i));
		}
		return code;
	}

	/**
	 * The bot a word names: a companion of the speaker in any word, another bot only in the first {@value #STRANGER_WORDS} words and not
	 * farther than {@code strangerNear}; the nearest of several, a companion before another bot; {@code null} - nobody.
	 * @param at the index of the word in the line
	 * @param strictInner past the first {@value #STRANGER_WORDS} words a companion is named only by a name of at least
	 *            {@value #INNER_CONSONANTS} consonants (a short one matches ordinary words too often)
	 */
	private static Bot namedBy(String word, int at, List<Bot> bots, double strangerNear, boolean strictInner)
	{
		Bot own = null;
		Bot other = null;
		for (Bot bot : bots)
		{
			if (!names(word, bot.name()))
			{
				continue;
			}
			if (bot.companion())
			{
				if (strictInner && (at >= STRANGER_WORDS) && (skeleton(bot.name()).length() < INNER_CONSONANTS))
				{
					continue;
				}
				if ((own == null) || (bot.distance() < own.distance()))
				{
					own = bot;
				}
			}
			else if ((at < STRANGER_WORDS) && (bot.distance() <= strangerNear) && ((other == null) || (bot.distance() < other.distance())))
			{
				other = bot;
			}
		}
		return (own != null) ? own : other;
	}

	/**
	 * A general line with the words naming bots put as their nicks (so the chat finds the bot by its nick: "Орард, Валар Моргулис" -> "Orard,
	 * Валар Моргулис"). In the first {@value #STRANGER_WORDS} words (the address: "Клод, ...", "Эй, Орард, ..."): a companion of the speaker,
	 * another bot not farther than {@value #STRANGER_NEAR}. Further on - only a companion whose name has at least {@value #INNER_CONSONANTS}
	 * consonants, and never a word the dictionary of creatures knows ({@link #creature}: "призови Карика" keeps the creature for the power).
	 * The words of a code phrase and everything else stay as said.
	 * @param bots the bots in the game, seen from the speaker
	 */
	static String nicked(String text, List<Bot> bots)
	{
		return nicked(text, bots, AiVoice::creature);
	}

	/** {@link #nicked(String, List)} with the dictionary of creatures given (harness). */
	static String nicked(String text, List<Bot> bots, Predicate<String> creature)
	{
		final List<String> words = words(text);
		final boolean[] code = codeWords(text, words);
		final Matcher m = WORD.matcher(text);
		final StringBuilder sb = new StringBuilder(text.length() + 16);
		int i = 0;
		while (m.find())
		{
			Bot bot = ((i < code.length) && code[i]) ? null : namedBy(m.group(), i, bots, STRANGER_NEAR, true);
			if ((bot != null) && (i >= STRANGER_WORDS) && creature.test(m.group()))
			{
				bot = null;
			}
			m.appendReplacement(sb, Matcher.quoteReplacement((bot == null) ? m.group() : bot.name()));
			i++;
		}
		m.appendTail(sb);
		return sb.toString();
	}

	/** The word names a creature the dictionary knows ({@link AiNpcNames#find}: an exact NPC or candidates). */
	static boolean creature(String word)
	{
		final AiNpcNames.Found found = AiNpcNames.find(word);
		return (found.exact() != null) || !found.options().isEmpty();
	}

	/**
	 * Whom a whisper goes to: the bot named in the line (a companion of the speaker in any word first, else another bot in the first
	 * {@value #STRANGER_WORDS} words - at any distance, a whisper reaches the whole world; the words of a code phrase name nobody); no name -
	 * {@code last}, the bot he whispered last, when it is in the game; else {@code null} - refused ({@link #WHY_NO_NAME}).
	 * @param bots the bots in the game, seen from the speaker
	 * @param last the nick he whispered last ({@link #lastWhispered}), or {@code null}
	 */
	static String routeWhisper(String text, List<Bot> bots, String last)
	{
		final List<String> words = words(text);
		final boolean[] code = codeWords(text, words);
		Bot other = null;
		for (int i = 0; i < words.size(); i++)
		{
			final Bot bot = code[i] ? null : namedBy(words.get(i), i, bots, Double.MAX_VALUE, false);
			if ((bot != null) && bot.companion())
			{
				return bot.name();
			}
			if ((bot != null) && (other == null))
			{
				other = bot;
			}
		}
		if (other != null)
		{
			return other.name();
		}
		if ((last != null) && !last.isBlank())
		{
			for (Bot bot : bots)
			{
				if (bot.name().equalsIgnoreCase(last))
				{
					return bot.name();
				}
			}
		}
		return null;
	}

	/**
	 * Where a recognized line goes, on facts. {@value #MODE_WHISPER}: {@link #routeWhisper} (the line as said), nobody - refused.
	 * {@value #MODE_GENERAL} (any other mode): the general chat, never a whisper - a line his animated NPC claims as said ({@link #TO_PUPPET}),
	 * else {@link #nicked} ({@link #TO_GENERAL}).
	 * @param last the nick he whispered last, or {@code null}
	 */
	static Route decide(String mode, String line, boolean puppetClaims, List<Bot> bots, String last)
	{
		if (MODE_WHISPER.equals(mode))
		{
			final String to = routeWhisper(line, bots, last);
			return (to == null) ? new Route(false, null, line, WHY_NO_NAME) : new Route(true, to, line, to);
		}
		return puppetClaims ? new Route(true, null, line, TO_PUPPET) : new Route(true, null, nicked(line, bots), TO_GENERAL);
	}

	/**
	 * AiBotManager.heard: a live player whispered this bot (by hand or by voice; not an order a power relayed in his name) - the bot a voice
	 * whisper without a name goes to. Memory only. A {@code null} or blank name - nothing.
	 */
	static void whispered(String player, String bot)
	{
		if ((player == null) || player.isBlank() || (bot == null) || bot.isBlank())
		{
			return;
		}
		WHISPERED.put(player.toLowerCase(Locale.ROOT), bot);
	}

	/** The nick of the bot the player whispered last since the start, or {@code null}. */
	static String lastWhispered(String player)
	{
		return (player == null) ? null : WHISPERED.get(player.toLowerCase(Locale.ROOT));
	}

	/** Who speaks: the only live player; of several - the first with a companion on service, else the first; -1: nobody. */
	static int speakerIndex(List<String> players, Predicate<String> hasCompanion)
	{
		if (players.isEmpty())
		{
			return -1;
		}
		for (int i = 0; i < players.size(); i++)
		{
			if (hasCompanion.test(players.get(i)))
			{
				return i;
			}
		}
		return 0;
	}

	private static Player speaker()
	{
		final List<Player> live = AiSocial.realPlayers();
		final List<String> names = new ArrayList<>(live.size());
		for (Player player : live)
		{
			names.add(player.getName());
		}
		final int at = speakerIndex(names, name -> !companionNames(name).isEmpty());
		return (at < 0) ? null : live.get(at);
	}

	private static Player livePlayer(String name)
	{
		if (name == null)
		{
			return null;
		}
		for (Player player : AiSocial.realPlayers())
		{
			if (name.equalsIgnoreCase(player.getName()))
			{
				return player;
			}
		}
		return null;
	}

	/** The bots serving the owner (by their records, in the game or not). */
	private static List<String> companionNames(String owner)
	{
		final List<String> out = new ArrayList<>();
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			if ((owner != null) && AiCompanion.serving(bot.getName()) && owner.equalsIgnoreCase(AiCompanion.owner(bot.getName())))
			{
				out.add(bot.getName());
			}
		}
		return out;
	}

	/** The facts of {@link #decide}: the bots in the game, seen from the speaker. */
	private static List<Bot> botsAround(Player sender)
	{
		final List<Bot> out = new ArrayList<>();
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player body = bot.getPlayer();
			if ((body == null) || !bot.isSpawned())
			{
				continue;
			}
			final String name = bot.getName();
			final boolean mine = AiCompanion.serving(name) && sender.getName().equalsIgnoreCase(AiCompanion.owner(name));
			out.add(new Bot(name, mine, AiCompanion.is(name), body.calculateDistance3D(sender)));
		}
		return out;
	}

	/** {@code POST /api/voice/say}: the line goes by {@link #decide}; a refused whisper - a system line to the player and "tell" to the helper. */
	private static String sayJson(String body, String mode)
	{
		final String line = heardText(body);
		if (line.isEmpty())
		{
			return answer(false, WHY_EMPTY);
		}
		_lastHeard = line;
		_lastHeardMs = System.currentTimeMillis();
		final Player sender = speaker();
		if (sender == null)
		{
			_lastTo = WHY_NO_PLAYER;
			return answer(false, WHY_NO_PLAYER);
		}
		final boolean whisper = MODE_WHISPER.equals(mode);
		final boolean puppet = !whisper && AiPuppet.claims(sender, line);
		final Route route = decide(mode, line, puppet, puppet ? List.of() : botsAround(sender), lastWhispered(sender.getName()));
		final AiBot bot = (route.to() == null) ? null : AiBotManager.getInstance().getBot(route.to());
		final Player target = (bot == null) ? null : bot.getPlayer();
		if (!route.ok() || (whisper && (target == null)))
		{
			_lastTo = TO_REFUSED + WHY_NO_NAME;
			if (AiDebugLog.on(sender.getName()))
			{
				AiDebugLog.log(sender.getName(), "VOICE", "heard " + mode + " \"" + line + "\" -> refused: " + WHY_NO_NAME);
			}
			AiSocial.note(sender, WHY_NO_NAME);
			return answer(false, WHY_NO_NAME, WHY_NO_NAME);
		}
		final ChatType type = whisper ? ChatType.WHISPER : ChatType.GENERAL;
		final String why = whisper ? target.getName() : route.why();
		_lastTo = why;
		if (AiDebugLog.on(sender.getName()))
		{
			AiDebugLog.log(sender.getName(), "VOICE", "heard " + mode + " \"" + line + "\" -> " + why + (route.text().equals(line) ? "" : " as \"" + route.text() + "\""));
		}
		AiSocial.echo(sender, whisper ? target : null, type, route.text());
		AiBotManager.getInstance().heard(sender, type, whisper ? target : null, route.text());
		return answer(true, why);
	}

	static String answer(boolean ok, String why)
	{
		return answer(ok, why, null);
	}

	/** @param tell a line the helper prints as it is (a refusal for the player), or {@code null} - none */
	static String answer(boolean ok, String why, String tell)
	{
		return "{\"ok\":" + ok + ",\"why\":" + AiLlm.jsonString(why) + ((tell == null) ? "" : (",\"tell\":" + AiLlm.jsonString(tell))) + "}";
	}

	// ---------------------------------------------------------------- hint, status, dispatch

	/** {@link #HINT_WORDS} and the companions' names, at most {@value #HINT_MAX} characters (a name that does not fit is left out). */
	static String hint(List<String> companions)
	{
		final StringBuilder sb = new StringBuilder(HINT_WORDS);
		for (String name : companions)
		{
			if ((name == null) || name.isBlank() || ((sb.length() + 2 + name.length()) > HINT_MAX))
			{
				continue;
			}
			sb.append(", ").append(name);
		}
		return sb.toString();
	}

	private static String hintJson()
	{
		_helperSeenMs = System.currentTimeMillis();
		final Player sender = speaker();
		return "{\"hint\":" + AiLlm.jsonString(hint((sender == null) ? List.of() : companionNames(sender.getName()))) + "}";
	}

	/** For the settings page: when the helper was seen, the queue, the last heard line and where it went, the last queued line. */
	static String statusJson()
	{
		final long now = System.currentTimeMillis();
		final long seen = _helperSeenMs;
		final long heardAt = _lastHeardMs;
		final int queue;
		synchronized (LINES)
		{
			queue = LINES.size();
		}
		return "{\"helperSeenAgoSec\":" + ((seen == 0) ? -1 : ((now - seen) / 1000)) + ",\"queue\":" + queue + ",\"lastHeard\":" + AiLlm.jsonString(_lastHeard) + ",\"lastHeardAgoSec\":" + ((heardAt == 0) ? -1 : ((now - heardAt) / 1000)) + ",\"lastTo\":" + AiLlm.jsonString(_lastTo) + ",\"lastSaid\":" + AiLlm.jsonString(_lastSaid) + "}";
	}

	static long after(String value)
	{
		if ((value == null) || value.isBlank())
		{
			return 0;
		}
		try
		{
			return Long.parseLong(value.trim());
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	/**
	 * The voice paths of the map editor ({@link AiMap}; Host and X-AiMap are checked there).
	 * @return the JSON answer, or {@code null} for an unknown path or method (404)
	 */
	static String http(String method, String path, Map<String, String> query, String body)
	{
		final boolean get = "GET".equalsIgnoreCase(method);
		switch (path)
		{
			case "/api/voice/hint":
				return get ? hintJson() : null;
			case "/api/voice/heard":
				return get ? heardJson(after((query == null) ? null : query.get("after"))) : null;
			case "/api/voice/say":
				if (!"POST".equalsIgnoreCase(method))
				{
					return null;
				}
				_helperSeenMs = System.currentTimeMillis();
				return sayJson(body, mode((query == null) ? null : query.get("mode")));
			default:
				return null;
		}
	}
}
