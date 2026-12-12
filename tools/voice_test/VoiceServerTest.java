package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Voice (ADR-0037, section 8): harness of the server side - {@link AiVoice} (names by consonants, whom a recognized line goes to, the
 * cleaning of the text, the queue of lines, the hint, the status, the dispatch) and the delegate of {@link AiMap} on a live map server.
 * The answers are read by the helper's own parser and client ({@code VoiceNet}, {@code VoiceSpeech.Cursor} of src\voice - default
 * package, reached by reflection). No game, no database, no live Player.
 * <p>
 * ADR-0039: the mode of a line (general / whisper), the nicks of a general line, the words of code phrases, the whisper's receiver, the
 * memory of the last whisper and its one writer in AiBotManager.heard (by the source text, with corruptions).
 * <p>
 * Run by {@code tools\voice_test\run.ps1} after VoiceTest; argument - the project root. Prints ok / FAIL lines and ALL OK, N or FAILED: k
 * of N; exit code 0 / 1.
 */
public final class VoiceServerTest
{
	private static int _total;
	private static int _failed;

	private static void check(String name, boolean ok)
	{
		_total++;
		if (!ok)
		{
			_failed++;
		}
		System.out.println((ok ? "ok   " : "FAIL ") + name);
	}

	public static void main(String[] args)
	{
		try
		{
			consonants();
			routes();
			sources(Path.of(args[0]).toAbsolutePath().normalize());
			cleaning();
			rules();
			queue();
			hintAndStatus();
			dispatch();
			mapServer();
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			check("no exception in the harness: " + e, false);
		}
		System.out.println((_failed == 0) ? ("ALL OK, " + _total) : ("FAILED: " + _failed + " of " + _total));
		System.exit((_failed == 0) ? 0 : 1);
	}

	// ---------------------------------------------------------------- the helper's classes (default package)

	private static Object call(Object target, Class<?> type, String method, Class<?>[] types, Object... values) throws Exception
	{
		final Method m = type.getDeclaredMethod(method, types);
		m.setAccessible(true);
		return m.invoke(target, values);
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> json(String text) throws Exception
	{
		return (Map<String, Object>) call(null, Class.forName("VoiceNet"), "parseJson", new Class<?>[]
		{
			String.class
		}, text);
	}

	private static Object field(Object record, String name) throws Exception
	{
		return call(record, record.getClass(), name, new Class<?>[0]);
	}

	// ---------------------------------------------------------------- names

	private static void same(String word, String name, boolean expected)
	{
		check((expected ? "names: \"" + word + "\" = " : "names: \"" + word + "\" != ") + name + " (" + AiVoice.skeleton(word) + " / " + AiVoice.skeleton(name) + ")", AiVoice.names(word, name) == expected);
	}

	private static void consonants()
	{
		System.out.println("== names by consonants");
		check("skeleton: Клод = kld", AiVoice.skeleton("Клод").equals("kld"));
		check("skeleton: Claude = kld", AiVoice.skeleton("Claude").equals("kld"));
		check("skeleton: Орард = rd (vowels out, a run of r as one)", AiVoice.skeleton("Орард").equals("rd"));
		check("skeleton: Сильвия - the soft sign out (slv)", AiVoice.skeleton("Сильвия").equals("slv"));
		same("Клод", "Claude", true);
		same("клоду", "Claude", true);
		same("КЛОД", "claude", true);
		same("Орард", "Orard", true);
		same("Кейн", "Kane", true);
		same("Филип", "Philip", true);
		same("Вилл", "Will", true);
		same("Ксан", "Xan", true);
		same("Жанна", "Zhanna", true);
		same("Даррен", "Daren", true);
		same("Сильвия", "Silvia", true);
		same("Эрик", "Eric", true);
		same("Клод", "Orard", false);
		same("Клон", "Claude", false);
		same("Орард", "Orlan", false);
		same("Дарен", "Darek", false);
		same("Сильвия", "Silion", false);
		same("Ал", "Al", false);
		same("Ия", "Ia", false);
		same("", "Claude", false);
		same("Claude", "", false);
	}

	// ---------------------------------------------------------------- whom a line goes to

	private static final AiVoice.Bot CLAUDE = new AiVoice.Bot("Claude", true, true, 500);
	private static final AiVoice.Bot ORARD = new AiVoice.Bot("Orard", true, false, 300);
	private static final AiVoice.Bot BORIN = new AiVoice.Bot("Borin", false, false, 100);
	private static final AiVoice.Bot ISHKA_FAR = new AiVoice.Bot("Ishka", false, false, 5000);
	/** The bot of the log 10.12: "Валар Моргулис" = vlr = Valor46, 187 000 away. */
	private static final AiVoice.Bot VALOR_FAR = new AiVoice.Bot("Valor46", false, false, 187_000);
	private static final AiVoice.Bot VALOR_NEAR = new AiVoice.Bot("Valor46", false, false, 200);

	private static void routes()
	{
		System.out.println("== mode of a line (ADR-0039)");
		check("mode: none (null) - general", AiVoice.MODE_GENERAL.equals(AiVoice.mode(null)));
		check("mode: empty - general", AiVoice.MODE_GENERAL.equals(AiVoice.mode("")) && AiVoice.MODE_GENERAL.equals(AiVoice.mode("  ")));
		check("mode: general - general", AiVoice.MODE_GENERAL.equals(AiVoice.mode("general")));
		check("mode: whisper (any case, spaces) - whisper", AiVoice.MODE_WHISPER.equals(AiVoice.mode("whisper")) && AiVoice.MODE_WHISPER.equals(AiVoice.mode(" WHISPER ")));
		check("mode: unknown - general (never a whisper by mistake)", AiVoice.MODE_GENERAL.equals(AiVoice.mode("pm")) && AiVoice.MODE_GENERAL.equals(AiVoice.mode("whisper2")));
		check("mode: the names the helper sends are the server's", AiVoice.MODE_GENERAL.equals("general") && AiVoice.MODE_WHISPER.equals("whisper"));

		System.out.println("== words of code phrases are not names");
		check("precondition: Валар = Valor46 by consonants (vlr) - the bug of 10.12", AiVoice.names("Валар", "Valor46"));
		check("phraseWord: Валар of \"Валар Моргулис\"", AiVoice.phraseWord("Валар Моргулис", "Валар"));
		check("phraseWord: Моргулис of \"Валар Моргулис\"", AiVoice.phraseWord("Валар Моргулис", "Моргулис"));
		check("phraseWord: Клод of \"Клод, Валар Моргулис\" is a name", !AiVoice.phraseWord("Клод, Валар Моргулис", "Клод"));
		check("phraseWord: Орард of \"Орард, Валар Моргулис\" is a name", !AiVoice.phraseWord("Орард, Валар Моргулис", "Орард"));
		check("phraseWord: Гвардиан of \"Гвардиан Базилиск, Валар Моргулис\" is not a phrase word", !AiVoice.phraseWord("Гвардиан Базилиск, Валар Моргулис", "Гвардиан"));
		check("phraseWord: a line without a code phrase - no word is", !AiVoice.phraseWord("Валар, привет", "Валар"));
		check("phraseWord: \"Живи долго и процветай\" - Живи is, Орард is not", AiVoice.phraseWord("Орард, живи долго и процветай", "живи") && !AiVoice.phraseWord("Орард, живи долго и процветай", "Орард"));

		System.out.println("== general: the words naming bots as nicks (nicked)");
		final List<AiVoice.Bot> all = List.of(CLAUDE, ORARD, BORIN, ISHKA_FAR, VALOR_FAR);
		check("nicked: own companion first - Orard", AiVoice.nicked("Орард, иди сюда", all).equals("Orard, иди сюда"));
		check("nicked: own companion of 3+ consonants in any word (Claude = kld)", AiVoice.nicked("иди сюда скорее Клод", all).equals("иди сюда скорее Claude"));
		check("nicked: Claude on service - Claude", AiVoice.nicked("Клод, стой", all).equals("Claude, стой"));
		check("nicked: signs and the other words kept (Orard = rd: only in the first two words)", AiVoice.nicked("Орард! Стой, Орард?", all).equals("Orard! Стой, Орард?"));

		System.out.println("== general: inner words (review of ADR-0039) - a short name or a creature is not a nick");
		final AiVoice.Bot nira = new AiVoice.Bot("Nira", true, false, 100);
		final List<AiVoice.Bot> withNira = List.of(CLAUDE, nira);
		check("precondition: Nira = nr (2 consonants), Нору = Nira by consonants, " + AiVoice.INNER_CONSONANTS + " consonants needed inside", AiVoice.skeleton("Nira").equals("nr") && AiVoice.names("Нору", "Nira") && (AiVoice.INNER_CONSONANTS == 3));
		check("nicked: \"Клод, призови Нору\" (companions Claude, Nira) - only Клод becomes a nick", AiVoice.nicked("Клод, призови Нору", withNira, w -> false).equals("Claude, призови Нору"));
		check("nicked: \"призови волка, Клод\" - Клод at the end becomes Claude (3 consonants)", AiVoice.nicked("призови волка, Клод", withNira, w -> false).equals("призови волка, Claude"));
		check("nicked: a 2-consonant companion in the middle - kept", AiVoice.nicked("иди сюда Нира, скорее", withNira, w -> false).equals("иди сюда Нира, скорее"));
		check("nicked: a 2-consonant companion first - nick", AiVoice.nicked("Нира, иди сюда", withNira, w -> false).equals("Nira, иди сюда"));
		check("nicked: a 2-consonant companion second - nick (\"Эй, Нира, ...\")", AiVoice.nicked("Эй, Нира, иди сюда", withNira, w -> false).equals("Эй, Nira, иди сюда"));
		final List<AiVoice.Bot> withKarik = List.of(CLAUDE, new AiVoice.Bot("Karik", true, false, 100));
		final java.util.function.Predicate<String> knowsKarik = w -> w.equalsIgnoreCase("Карика");
		check("nicked: \"Клод, призови Карика\", companion Karik (krk), Карика a known creature - only Клод becomes a nick", AiVoice.nicked("Клод, призови Карика", withKarik, knowsKarik).equals("Claude, призови Карика"));
		check("nicked: the same without the creature in the dictionary - Карика becomes Karik (the dictionary is what keeps it)", AiVoice.nicked("Клод, призови Карика", withKarik, w -> false).equals("Claude, призови Karik"));
		check("nicked: a known creature word first - still the address (nick)", AiVoice.nicked("Карика, стой", withKarik, knowsKarik).equals("Karik, стой"));
		check("nicked: the dictionary is asked only past the first words and only for a match", AiVoice.nicked("Клод, иди сюда скорее", withKarik, w -> { throw new IllegalStateException("asked " + w); }).equals("Claude, иди сюда скорее"));
		check("nicked with the real dictionary (no KB in the harness - it knows nothing): \"призови волка, Клод\" - Claude", !AiVoice.creature("волка") && AiVoice.nicked("призови волка, Клод", withNira).equals("призови волка, Claude"));
		check("whisper: inner words keep the old rule (the receiver, the text is not changed)", "Orard".equals(AiVoice.routeWhisper("иди сюда скорее Орард", all, null)));
		check("nicked: another bot near, first word - Borin", AiVoice.nicked("Борин, привет", all).equals("Borin, привет"));
		check("nicked: another bot near, second word - Borin", AiVoice.nicked("эй Борин привет", all).equals("эй Borin привет"));
		check("nicked: another bot in the third word - kept as said", AiVoice.nicked("ну эй Борин привет", all).equals("ну эй Борин привет"));
		check("nicked: another bot at 5000 - kept as said", AiVoice.nicked("Ишка, привет", all).equals("Ишка, привет"));
		check("nicked: another bot at " + AiVoice.STRANGER_NEAR + " (the edge) - nick", AiVoice.nicked("Ишка, привет", List.of(new AiVoice.Bot("Ishka", false, false, AiVoice.STRANGER_NEAR))).equals("Ishka, привет"));
		check("nicked: another bot at " + (AiVoice.STRANGER_NEAR + 1) + " - kept", AiVoice.nicked("Ишка, привет", List.of(new AiVoice.Bot("Ishka", false, false, AiVoice.STRANGER_NEAR + 1))).equals("Ишка, привет"));
		check("nicked: own companion far (9000) - still a nick", AiVoice.nicked("Орард, иди", List.of(new AiVoice.Bot("Orard", true, false, 9000))).equals("Orard, иди"));
		check("nicked: \"Валар Моргулис\" with Valor46 far - kept", AiVoice.nicked("Валар Моргулис", all).equals("Валар Моргулис"));
		check("nicked: \"Валар Моргулис\" with Valor46 near (200) - kept", AiVoice.nicked("Валар Моргулис", List.of(VALOR_NEAR)).equals("Валар Моргулис"));
		check("nicked: \"Гвардиан Базилиск, Валар Моргулис\" with Valor46 near - kept", AiVoice.nicked("Гвардиан Базилиск, Валар Моргулис", List.of(VALOR_NEAR, BORIN)).equals("Гвардиан Базилиск, Валар Моргулис"));
		check("nicked: \"Орард, Валар Моргулис\", Orard another bot near - Orard (the chat finds him by nick, not Claude)", AiVoice.nicked("Орард, Валар Моргулис", List.of(new AiVoice.Bot("Orard", false, false, 400), VALOR_NEAR, CLAUDE)).equals("Orard, Валар Моргулис"));
		check("nicked: \"Валар, привет\" (no code phrase) - Valor46 near is named", AiVoice.nicked("Валар, привет", List.of(VALOR_NEAR)).equals("Valor46, привет"));
		check("nicked: no bots - the line as said", AiVoice.nicked("Клод, иди сюда", List.of()).equals("Клод, иди сюда"));
		check("nicked: a name of one consonant is not compared", AiVoice.nicked("Ал привет", List.of(new AiVoice.Bot("Al", false, false, 20))).equals("Ал привет"));

		System.out.println("== general never whispers (decide)");
		final List<List<AiVoice.Bot>> worlds = List.of(all, List.of(CLAUDE), List.of(ORARD, BORIN), List.of(VALOR_FAR), List.of(VALOR_NEAR, BORIN), List.of());
		final String[] lines =
		{
			"Орард, иди сюда",
			"Клод, стой",
			"Борин, привет",
			"иди сюда",
			"Валар Моргулис",
			"Гвардиан Базилиск, Валар Моргулис",
			"Клод, Валар Моргулис",
			"Живи долго и процветай",
		};
		int general = 0;
		boolean never = true;
		for (List<AiVoice.Bot> world : worlds)
		{
			for (String line : lines)
			{
				for (boolean puppet : new boolean[] { false, true })
				{
					for (String last : new String[] { null, "Orard", "Valor46" })
					{
						for (String mode : new String[] { AiVoice.MODE_GENERAL, AiVoice.mode(null), AiVoice.mode("bogus") })
						{
							final AiVoice.Route route = AiVoice.decide(mode, line, puppet, world, last);
							never &= route.ok() && (route.to() == null) && (puppet ? AiVoice.TO_PUPPET : AiVoice.TO_GENERAL).equals(route.why());
							general++;
						}
					}
				}
			}
		}
		check("decide general: " + general + " cases (bots, lines, puppet, last whispered, no / unknown mode) - always ok, nobody whispered", never && (general == 864));
		final AiVoice.Route valar = AiVoice.decide(AiVoice.MODE_GENERAL, "Валар Моргулис", false, List.of(VALOR_FAR, CLAUDE), "Valor46");
		check("decide general: \"Валар Моргулис\" with Valor46 - the general chat, no receiver, text as said", valar.ok() && (valar.to() == null) && valar.text().equals("Валар Моргулис") && AiVoice.TO_GENERAL.equals(valar.why()));
		final AiVoice.Route guardian = AiVoice.decide(AiVoice.MODE_GENERAL, "Гвардиан Базилиск, Валар Моргулис", false, List.of(VALOR_FAR, VALOR_NEAR), null);
		check("decide general: \"Гвардиан Базилиск, Валар Моргулис\" - the general chat, no receiver, text as said", guardian.ok() && (guardian.to() == null) && guardian.text().equals("Гвардиан Базилиск, Валар Моргулис"));
		check("decide general: the text is nicked", AiVoice.decide(AiVoice.MODE_GENERAL, "Орард, иди сюда", false, all, null).text().equals("Orard, иди сюда"));
		// The animated NPCs (AiPuppet.claims) come first: the line goes to the general chat as said, "to whom: NPC".
		final AiVoice.Route puppet = AiVoice.decide(AiVoice.MODE_GENERAL, "Орард, гремлин стой", true, all, null);
		check("decide general: a line his animated NPC claims - NPC, as said (not nicked)", puppet.ok() && (puppet.to() == null) && AiVoice.TO_PUPPET.equals(puppet.why()) && puppet.text().equals("Орард, гремлин стой"));
		check("\"to whom\" of an NPC line is \"NPC\", not a bot name nor the general chat", "NPC".equals(AiVoice.TO_PUPPET) && !AiVoice.TO_GENERAL.equals(AiVoice.TO_PUPPET));

		System.out.println("== whisper (routeWhisper)");
		check("whisper: own companion named - him", "Orard".equals(AiVoice.routeWhisper("Орард, иди сюда", all, null)));
		check("whisper: Claude named - her", "Claude".equals(AiVoice.routeWhisper("Клод, стой", all, "Borin")));
		check("whisper: another bot named in the first words - it", "Borin".equals(AiVoice.routeWhisper("эй Борин, привет", all, null)));
		check("whisper: another bot at 5000 named - it (a whisper reaches the world)", "Ishka".equals(AiVoice.routeWhisper("Ишка, привет", all, null)));
		check("whisper: own companion beats another bot named before him", "Orard".equals(AiVoice.routeWhisper("Борин и Орард", all, null)));
		check("whisper: a name in the third word of another bot - not a name; last whispered", "Orard".equals(AiVoice.routeWhisper("ну эй Борин", all, "Orard")));
		check("whisper: no name - the bot whispered last", "Borin".equals(AiVoice.routeWhisper("привет", all, "Borin")));
		check("whisper: no name - the last one in any case, given as its nick", "Borin".equals(AiVoice.routeWhisper("привет", all, "borin")));
		check("whisper: a name beats the last one", "Orard".equals(AiVoice.routeWhisper("Орард, привет", all, "Borin")));
		check("whisper: no name, the last one not in the game - nobody", AiVoice.routeWhisper("привет", all, "Ghost") == null);
		check("whisper: no name, nobody whispered - nobody", (AiVoice.routeWhisper("привет", all, null) == null) && (AiVoice.routeWhisper("привет", all, " ") == null));
		check("whisper: \"Валар Моргулис\" with Valor46 - never Valor46 (nobody)", AiVoice.routeWhisper("Валар Моргулис", List.of(VALOR_FAR, VALOR_NEAR), null) == null);
		check("whisper: \"Валар Моргулис\", last Orard - Orard, not Valor46", "Orard".equals(AiVoice.routeWhisper("Валар Моргулис", List.of(VALOR_NEAR, ORARD), "Orard")));
		check("whisper: \"Гвардиан Базилиск, Валар Моргулис\" with Valor46 - nobody", AiVoice.routeWhisper("Гвардиан Базилиск, Валар Моргулис", List.of(VALOR_FAR), null) == null);
		check("whisper: \"Клод, Валар Моргулис\" - Claude", "Claude".equals(AiVoice.routeWhisper("Клод, Валар Моргулис", List.of(VALOR_NEAR, CLAUDE), null)));
		final AiVoice.Route refused = AiVoice.decide(AiVoice.MODE_WHISPER, "привет", false, all, null);
		check("decide whisper: nobody - refused, why \"" + AiVoice.WHY_NO_NAME + "\", no receiver", !refused.ok() && (refused.to() == null) && AiVoice.WHY_NO_NAME.equals(refused.why()) && AiVoice.WHY_NO_NAME.equals("Чтобы шепнуть, укажите имя"));
		final AiVoice.Route named = AiVoice.decide(AiVoice.MODE_WHISPER, "Орард, иди сюда", true, all, null);
		check("decide whisper: named - ok, to him, text as said, why his nick (an NPC claim does not matter)", named.ok() && "Orard".equals(named.to()) && named.text().equals("Орард, иди сюда") && "Orard".equals(named.why()));
		final AiVoice.Route toLast = AiVoice.decide(AiVoice.MODE_WHISPER, "иди сюда", false, all, "Borin");
		check("decide whisper: no name - to the last one", toLast.ok() && "Borin".equals(toLast.to()));
		check("settings page: a refused line - \"" + AiVoice.TO_REFUSED + AiVoice.WHY_NO_NAME + "\"", (AiVoice.TO_REFUSED + AiVoice.WHY_NO_NAME).equals("не отправлено: Чтобы шепнуть, укажите имя"));

		System.out.println("== whom he whispered last (memory)");
		AiVoice.forget();
		check("memory: nothing after a restart", AiVoice.lastWhispered("Hero") == null);
		AiVoice.whispered("Hero", "Orard");
		check("memory: whispered Orard - Orard (player name in any case)", "Orard".equals(AiVoice.lastWhispered("hero")) && "Orard".equals(AiVoice.lastWhispered("HERO")));
		AiVoice.whispered("Hero", null);
		AiVoice.whispered("Hero", " ");
		AiVoice.whispered(null, "Borin");
		check("memory: a null / blank bot or player changes nothing", "Orard".equals(AiVoice.lastWhispered("Hero")));
		AiVoice.whispered("Hero", "Borin");
		AiVoice.whispered("Other", "Claude");
		check("memory: the newest one, per player", "Borin".equals(AiVoice.lastWhispered("Hero")) && "Claude".equals(AiVoice.lastWhispered("Other")));
		check("memory feeds the whisper: no name - Borin", "Borin".equals(AiVoice.decide(AiVoice.MODE_WHISPER, "иди сюда", false, all, AiVoice.lastWhispered("Hero")).to()));
		AiVoice.forget();
		check("memory: forgotten with the restart", (AiVoice.lastWhispered("Hero") == null) && (AiVoice.lastWhispered(null) == null));
	}

	// ---------------------------------------------------------------- the sources: the memory line in AiBotManager.heard, the say path

	/**
	 * The memory line of AiBotManager.heard: one call of AiVoice.whispered in the whole module, inside heard, after the bot-sender return and
	 * before the puppets and the code phrases; only for a whisper to a bot that is not a relayed order.
	 */
	static boolean memoryLineOk(String manager, int callsInModule)
	{
		final int start = manager.indexOf("void heard(Player sender, ChatType type, Player target, String text)");
		if ((start < 0) || (callsInModule != 1))
		{
			return false;
		}
		final int end = manager.indexOf("\n\t}", start);
		final String body = manager.substring(start, (end < 0) ? manager.length() : end);
		final int at = body.indexOf("AiVoice.whispered(");
		if ((at < 0) || (body.indexOf("AiVoice.whispered(", at + 1) >= 0) || (manager.indexOf("AiVoice.whispered(") != (start + at)))
		{
			return false;
		}
		final int lineEnd = body.indexOf('\n', at);
		final String line = body.substring(at, (lineEnd < 0) ? body.length() : lineEnd);
		final int botSender = body.indexOf("isBot(sender)");
		final int puppets = body.indexOf("AiPuppet.onChat(");
		final int phrases = body.indexOf("AiCompanion.onChat(");
		return line.startsWith("AiVoice.whispered(sender.getName(), ((type == ChatType.WHISPER) && isBot(target) && !AiCompanion.relayed(target.getName(), text)) ? target.getName() : null);") && (botSender >= 0) && (botSender < at) && (puppets > at) && (phrases > at);
	}

	private static int count(String text, String part)
	{
		int n = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
		{
			n++;
		}
		return n;
	}

	private static void sources(Path root) throws Exception
	{
		System.out.println("== sources: the memory line in AiBotManager.heard (with corruptions), the say path");
		final Path aibots = root.resolve("src").resolve("aibots");
		int calls = 0;
		try (var files = Files.list(aibots))
		{
			for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList())
			{
				calls += count(Files.readString(file, StandardCharsets.UTF_8), "AiVoice.whispered(");
			}
		}
		final String manager = Files.readString(aibots.resolve("AiBotManager.java"), StandardCharsets.UTF_8);
		check("memory line: one AiVoice.whispered call in the module (" + calls + "), in heard, a live player's whisper to a bot, not a relayed order, before the puppets and the code phrases", memoryLineOk(manager, calls));
		final String relayed = "!AiCompanion.relayed(target.getName(), text)";
		final String full = manager.substring(manager.indexOf("\t\tAiVoice.whispered("), manager.indexOf('\n', manager.indexOf("\t\tAiVoice.whispered(")) + 1);
		check("corruption: the relayed order not excluded - caught", !memoryLineOk(manager.replace(relayed, "true"), calls));
		check("corruption: the negation of relayed lost - caught", !memoryLineOk(manager.replace(relayed, relayed.substring(1)), calls));
		check("corruption: any chat, not a whisper - caught", !memoryLineOk(manager.replace("(type == ChatType.WHISPER) && isBot(target)", "isBot(target)"), calls));
		check("corruption: a whisper to a live player too - caught", !memoryLineOk(manager.replace("(type == ChatType.WHISPER) && isBot(target)", "(type == ChatType.WHISPER) && (target != null)"), calls));
		check("corruption: the line removed - caught", !memoryLineOk(manager.replace(full, ""), calls));
		final String without = manager.replace(full, "");
		final int switchAt = without.indexOf("\t\tswitch (type)", without.indexOf("void heard(Player sender"));
		final String moved = without.substring(0, switchAt) + full + without.substring(switchAt);
		check("corruption: the line moved after the code phrases (still in heard, still one) - caught", (count(moved, "AiVoice.whispered(") == 1) && !memoryLineOk(moved, calls));
		check("corruption: a second writer in the module - caught", !memoryLineOk(manager, calls + 1));
		final String voice = Files.readString(aibots.resolve("AiVoice.java"), StandardCharsets.UTF_8);
		final int say = voice.indexOf("private static String sayJson(String body, String mode)");
		final String sayBody = (say < 0) ? "" : voice.substring(say, voice.indexOf("\n\t}", say));
		check("say path: a whisper only in the whisper mode (type, echo and heard)", sayBody.contains("final boolean whisper = MODE_WHISPER.equals(mode);") && (count(sayBody, "ChatType.WHISPER") == 1) && sayBody.contains("final ChatType type = whisper ? ChatType.WHISPER : ChatType.GENERAL;") && sayBody.contains("AiSocial.echo(sender, whisper ? target : null, type, route.text());") && sayBody.contains("AiBotManager.getInstance().heard(sender, type, whisper ? target : null, route.text());"));
		check("say path: a refusal - the player's system line (AiSocial.note) and \"tell\" to the helper", sayBody.contains("AiSocial.note(sender, WHY_NO_NAME);") && sayBody.contains("return answer(false, WHY_NO_NAME, WHY_NO_NAME);") && sayBody.contains("_lastTo = TO_REFUSED + WHY_NO_NAME;"));
		check("say path: the mode from the query (?mode=)", voice.contains("return sayJson(body, mode((query == null) ? null : query.get(\"mode\")));"));
		final String social = Files.readString(aibots.resolve("AiSocial.java"), StandardCharsets.UTF_8);
		check("AiSocial.note: a system line, transliterated like a bot's line", social.contains("static void note(Player player, String text)") && social.contains("player.sendMessage(_translit ? transliterate(text) : text);"));
	}

	// ---------------------------------------------------------------- cleaning

	private static void cleaning()
	{
		System.out.println("== cleaning of the text");
		check("heard: spaces squeezed, framing quotes and the end dot out", AiVoice.heardText("  «Клод,   иди\n сюда».  ").equals("Клод, иди сюда"));
		check("heard: \"Привет...\" -> Привет", AiVoice.heardText("\"Привет...\"").equals("Привет"));
		check("heard: an ellipsis sign at the end out", AiVoice.heardText("Стой…").equals("Стой"));
		check("heard: ! and ? stay", AiVoice.heardText("Стой! Куда?").equals("Стой! Куда?"));
		check("heard: only dots - empty", AiVoice.heardText("...").isEmpty());
		check("heard: only spaces - empty", AiVoice.heardText("   ").isEmpty());
		check("heard: no letter - empty", AiVoice.heardText("123 !").isEmpty());
		check("heard: null - empty", AiVoice.heardText(null).isEmpty());
		check("spoken: one line, spaces squeezed", AiVoice.spoken("  Иду,\n  держись   рядом. ").equals("Иду, держись рядом."));
		final String longLine = "слово ".repeat(80);
		final String cut = AiVoice.spoken(longLine);
		check("spoken: a long line is cut to at most " + AiVoice.TEXT_MAX + " (" + cut.length() + ")", (cut.length() <= AiVoice.TEXT_MAX) && (cut.length() > (AiVoice.TEXT_MAX / 2)) && cut.endsWith("слово"));
		check("spoken: one long word is cut hard to " + AiVoice.TEXT_MAX, AiVoice.spoken("а".repeat(500)).length() == AiVoice.TEXT_MAX);
		check("spoken: null - empty", AiVoice.spoken(null).isEmpty());
	}

	// ---------------------------------------------------------------- which lines are read aloud, who speaks

	private static void rules()
	{
		System.out.println("== which lines are read aloud");
		check("voiced: a whisper to the owner", AiVoice.voiced("Hero", ChatType.WHISPER, "hero", true, 99999));
		check("voiced: a whisper to another player - no", !AiVoice.voiced("Hero", ChatType.WHISPER, "Other", true, 0));
		check("voiced: general, the owner online at 1499", AiVoice.voiced("Hero", ChatType.GENERAL, "Hero", true, 1499));
		check("voiced: general, the owner at 1500 (the edge)", AiVoice.voiced("Hero", ChatType.GENERAL, "Hero", true, AiVoice.OWNER_NEAR));
		check("voiced: general, the owner at 1501 - no", !AiVoice.voiced("Hero", ChatType.GENERAL, "Hero", true, 1501));
		check("voiced: general, the owner offline - no", !AiVoice.voiced("Hero", ChatType.GENERAL, null, false, Double.MAX_VALUE));
		check("voiced: party, the owner near", AiVoice.voiced("Hero", ChatType.PARTY, "Hero", true, 100));
		check("voiced: shout - no", !AiVoice.voiced("Hero", ChatType.SHOUT, "Hero", true, 0));
		check("voiced: trade - no", !AiVoice.voiced("Hero", ChatType.TRADE, "Hero", true, 0));
		check("voiced: no owner (not on service) - no", !AiVoice.voiced(null, ChatType.WHISPER, "Hero", true, 0) && !AiVoice.voiced("", ChatType.GENERAL, "", true, 0));
		check("voiceOf: Claude - claude", AiVoice.voiceOf(true, true).equals("claude") && AiVoice.voiceOf(true, false).equals("claude"));
		check("voiceOf: a woman - female, a man - male", AiVoice.voiceOf(false, true).equals("female") && AiVoice.voiceOf(false, false).equals("male"));
		check("speaker: nobody - -1", AiVoice.speakerIndex(List.of(), n -> true) == -1);
		check("speaker: the only player - him", AiVoice.speakerIndex(List.of("Solo"), n -> false) == 0);
		check("speaker: of several - the one with a companion", AiVoice.speakerIndex(List.of("A", "B", "C"), "B"::equals) == 1);
		check("speaker: of several, none with a companion - the first", AiVoice.speakerIndex(List.of("A", "B"), n -> false) == 0);
	}

	// ---------------------------------------------------------------- the queue

	private static List<?> lines(Map<String, Object> answer)
	{
		return (List<?>) answer.get("lines");
	}

	private static long id(Object line)
	{
		return ((Number) ((Map<?, ?>) line).get("id")).longValue();
	}

	private static void queue() throws Exception
	{
		System.out.println("== the queue of lines");
		AiVoice.forget();
		Map<String, Object> answer = json(AiVoice.heardJson(0));
		check("heard: nothing said yet - last 0, no lines", (((Number) answer.get("last")).longValue() == 0) && lines(answer).isEmpty());
		check("speak: an empty text is not queued", AiVoice.speak("Claude", "claude", "  \n ") == 0);
		check("speak: no speaker - not queued", (AiVoice.speak(null, "male", "привет") == 0) && (AiVoice.speak(" ", "male", "привет") == 0));
		check("speak: the ids start with 1", AiVoice.speak("Claude", "claude", "Иду. \"Держись\" рядом\\") == 1);
		answer = json(AiVoice.heardJson(0));
		final Map<?, ?> first = (Map<?, ?>) lines(answer).get(0);
		check("heard: the line comes back as said (Russian, quotes and a backslash kept)", "Иду. \"Держись\" рядом\\".equals(first.get("text")) && "Claude".equals(first.get("speaker")) && "claude".equals(first.get("voice")));
		check("speak: no voice kind - male", AiVoice.speak("Npc", null, "Стой") == 2);
		answer = json(AiVoice.heardJson(1));
		check("heard: after=1 - only line 2, voice male", (lines(answer).size() == 1) && (id(lines(answer).get(0)) == 2) && "male".equals(((Map<?, ?>) lines(answer).get(0)).get("voice")));
		for (int i = 3; i <= 70; i++)
		{
			AiVoice.speak("Orard", "male", "строка " + i);
		}
		answer = json(AiVoice.heardJson(0));
		check("queue: at most " + AiVoice.KEEP + " lines kept (" + lines(answer).size() + ")", lines(answer).size() == AiVoice.KEEP);
		check("queue: the oldest went first (first id 11, last 70)", (id(lines(answer).get(0)) == 11) && (id(lines(answer).get(lines(answer).size() - 1)) == 70) && (((Number) answer.get("last")).longValue() == 70));
		answer = json(AiVoice.heardJson(65));
		check("heard: after=65 - lines 66..70 in order", (lines(answer).size() == 5) && (id(lines(answer).get(0)) == 66) && (id(lines(answer).get(4)) == 70));
		answer = json(AiVoice.heardJson(70));
		check("heard: after=last - no lines, last stays", lines(answer).isEmpty() && (((Number) answer.get("last")).longValue() == 70));
		answer = json(AiVoice.heardJson(500));
		check("heard: after beyond last (the server restarted) - no lines, the smaller last tells the helper", lines(answer).isEmpty() && (((Number) answer.get("last")).longValue() == 70));
		check("after: a bad number - 0, a good one - it", (AiVoice.after("abc") == 0) && (AiVoice.after(null) == 0) && (AiVoice.after(" 5 ") == 5));

		// The helper's own cursor on these answers: its first poll only takes the position (old lines are not read aloud again).
		final Class<?> cursorType = Class.forName("VoiceSpeech$Cursor");
		final Constructor<?> make = cursorType.getDeclaredConstructor();
		make.setAccessible(true);
		final Object cursor = make.newInstance();
		final Class<?>[] acceptTypes =
		{
			long.class,
			List.class
		};
		final List<?> firstPoll = (List<?>) call(cursor, cursorType, "accept", acceptTypes, 70L, helperLines(AiVoice.heardJson((Long) call(cursor, cursorType, "after", new Class<?>[0]))));
		check("helper cursor: the first poll reads nothing old", firstPoll.isEmpty() && ((Long) call(cursor, cursorType, "after", new Class<?>[0]) == 70));
		AiVoice.speak("Claude", "claude", "Новая строка");
		final long after = (Long) call(cursor, cursorType, "after", new Class<?>[0]);
		final String fresh = AiVoice.heardJson(after);
		final List<?> next = (List<?>) call(cursor, cursorType, "accept", acceptTypes, ((Number) json(fresh).get("last")).longValue(), helperLines(fresh));
		check("helper cursor: the next poll reads exactly the new line", (next.size() == 1) && "Новая строка".equals(field(next.get(0), "text")) && ((Long) field(next.get(0), "id") == 71));
	}

	/** The lines of an answer as the helper's records (VoiceNet.Line). */
	private static List<Object> helperLines(String answer) throws Exception
	{
		final Class<?> lineType = Class.forName("VoiceNet$Line");
		final Constructor<?> make = lineType.getDeclaredConstructor(long.class, String.class, String.class, String.class);
		make.setAccessible(true);
		final List<Object> out = new ArrayList<>();
		for (Object item : lines(json(answer)))
		{
			final Map<?, ?> row = (Map<?, ?>) item;
			out.add(make.newInstance(((Number) row.get("id")).longValue(), row.get("speaker"), row.get("voice"), row.get("text")));
		}
		return out;
	}

	// ---------------------------------------------------------------- hint, status

	private static void hintAndStatus() throws Exception
	{
		System.out.println("== hint and status");
		final String base = AiVoice.hint(List.of());
		check("hint: the fixed words fit in " + AiVoice.HINT_MAX + " (" + base.length() + ")", base.length() <= AiVoice.HINT_MAX);
		check("hint: the code words and the towns", base.contains("Клод") && base.contains("Валар Моргулис") && base.contains("Каин") && base.contains("Эйнхазад") && base.contains("Живи долго и процветай") && base.contains("Гиран") && base.contains("Шутгарт") && base.contains("Охотничья деревня"));
		check("hint: the companions' names added", AiVoice.hint(List.of("Claude", "Orard")).endsWith(", Claude, Orard"));
		final String crowded = AiVoice.hint(List.of("x".repeat(300), "Orard"));
		check("hint: a name that does not fit is left out, the next one stays (" + crowded.length() + ")", (crowded.length() <= AiVoice.HINT_MAX) && crowded.endsWith(", Orard") && !crowded.contains("xxx"));
		AiVoice.forget();
		Map<String, Object> status = json(AiVoice.statusJson());
		check("status: after a restart - helper never seen (-1), queue 0, nothing heard (-1)", (((Number) status.get("helperSeenAgoSec")).longValue() == -1) && (((Number) status.get("queue")).longValue() == 0) && (((Number) status.get("lastHeardAgoSec")).longValue() == -1) && "".equals(status.get("lastHeard")) && "".equals(status.get("lastTo")) && "".equals(status.get("lastSaid")));
		AiVoice.heardJson(0);
		AiVoice.speak("Claude", "claude", "Иду");
		status = json(AiVoice.statusJson());
		check("status: a poll is seen (0 s ago), the queue and the last line said", (((Number) status.get("helperSeenAgoSec")).longValue() == 0) && (((Number) status.get("queue")).longValue() == 1) && "Claude: Иду".equals(status.get("lastSaid")));
		check("status: all six keys", status.keySet().containsAll(List.of("helperSeenAgoSec", "queue", "lastHeard", "lastHeardAgoSec", "lastTo", "lastSaid")));
	}

	// ---------------------------------------------------------------- dispatch

	private static void dispatch() throws Exception
	{
		System.out.println("== dispatch");
		check("http: an unknown path - null (404)", AiVoice.http("GET", "/api/voice/nope", Map.of(), "") == null);
		check("http: say by GET - null (only POST, which needs X-AiMap)", AiVoice.http("GET", "/api/voice/say", Map.of(), "Клод") == null);
		check("http: heard / hint by POST - null", (AiVoice.http("POST", "/api/voice/heard", Map.of(), "") == null) && (AiVoice.http("POST", "/api/voice/hint", Map.of(), "") == null));
		final Map<String, Object> empty = json(AiVoice.http("POST", "/api/voice/say", Map.of(), "  «...»  "));
		check("http: say of nothing - ok false, why \"пусто\"", Boolean.FALSE.equals(empty.get("ok")) && "пусто".equals(empty.get("why")));
		final Map<String, Object> heard = json(AiVoice.http("GET", "/api/voice/heard", null, ""));
		check("http: heard without a query - after 0", heard.get("last") instanceof Number);
		check("answer: the helper's parser reads ok / why", Boolean.TRUE.equals(json(AiVoice.answer(true, "Claude")).get("ok")) && "общий чат".equals(json(AiVoice.answer(true, AiVoice.TO_GENERAL)).get("why")));
		final Map<String, Object> refusal = json(AiVoice.answer(false, AiVoice.WHY_NO_NAME, AiVoice.WHY_NO_NAME));
		check("answer: a refusal with \"tell\" for the helper to print", Boolean.FALSE.equals(refusal.get("ok")) && AiVoice.WHY_NO_NAME.equals(refusal.get("why")) && AiVoice.WHY_NO_NAME.equals(refusal.get("tell")));
		check("answer: no \"tell\" unless given", !json(AiVoice.answer(true, "Orard")).containsKey("tell") && !json(AiVoice.answer(false, AiVoice.WHY_EMPTY)).containsKey("tell"));
		final Map<String, Object> whisperEmpty = json(AiVoice.http("POST", "/api/voice/say", Map.of("mode", "whisper"), " ... "));
		check("http: say?mode=whisper of nothing - ok false, пусто (the mode is read, the empty check first)", Boolean.FALSE.equals(whisperEmpty.get("ok")) && "пусто".equals(whisperEmpty.get("why")));
	}

	// ---------------------------------------------------------------- the map server and the helper's client

	private static void mapServer() throws Exception
	{
		System.out.println("== the map server (AiMap delegate) and the helper's client");
		final int port;
		try (ServerSocket socket = new ServerSocket(0))
		{
			port = socket.getLocalPort();
		}
		AiMap.start(port);
		try
		{
			check("map server: started on a free port", !AiMap.url().isEmpty());
			AiVoice.forget();
			AiVoice.speak("Claude", "claude", "Здесь.");
			final Class<?> linkType = Class.forName("VoiceNet$ServerLink");
			final Constructor<?> make = linkType.getDeclaredConstructor(String.class);
			make.setAccessible(true);
			final Object link = make.newInstance(AiMap.url());
			final Object heard = call(link, linkType, "heard", new Class<?>[]
			{
				long.class
			}, 0L);
			final List<?> got = (List<?>) field(heard, "lines");
			check("helper client: heard(0) - last 1 and the line", ((Long) field(heard, "last") == 1) && (got.size() == 1) && "Здесь.".equals(field(got.get(0), "text")) && "claude".equals(field(got.get(0), "voice")));
			final Object hint = call(link, linkType, "hint", new Class<?>[0]);
			check("helper client: hint - the fixed words (no player in the game)", (hint instanceof String) && ((String) hint).startsWith("Клод, Валар Моргулис"));
			final Class<?>[] sayTypes =
			{
				String.class,
				String.class
			};
			final Object said = call(link, linkType, "say", sayTypes, " ... ", "general");
			check("helper client: say of nothing - ok false, пусто, no tell", Boolean.FALSE.equals(field(said, "ok")) && "пусто".equals(field(said, "why")) && "".equals(field(said, "tell")));
			final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
			final HttpResponse<String> unknown = http.send(HttpRequest.newBuilder(URI.create(AiMap.url() + "api/voice/nope")).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			check("map server: an unknown voice path - 404", unknown.statusCode() == 404);
			final HttpResponse<String> noHeader = http.send(HttpRequest.newBuilder(URI.create(AiMap.url() + "api/voice/say")).POST(HttpRequest.BodyPublishers.ofString("Клод, иди сюда", StandardCharsets.UTF_8)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			check("map server: say without X-AiMap - 403 (nothing heard)", (noHeader.statusCode() == 403) && "".equals(json(AiVoice.statusJson()).get("lastHeard")));
			final HttpResponse<String> byGet = http.send(HttpRequest.newBuilder(URI.create(AiMap.url() + "api/voice/say")).header("X-AiMap", "1").GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			check("map server: say by GET - 404", byGet.statusCode() == 404);
			final Object whispered = call(link, linkType, "say", sayTypes, "Орард, привет", "whisper");
			check("helper client: say?mode=whisper through the map server - no player in the game, nothing sent", Boolean.FALSE.equals(field(whispered, "ok")) && AiVoice.WHY_NO_PLAYER.equals(field(whispered, "why")) && AiVoice.WHY_NO_PLAYER.equals(json(AiVoice.statusJson()).get("lastTo")));
		}
		finally
		{
			AiMap.stop();
		}
	}
}
