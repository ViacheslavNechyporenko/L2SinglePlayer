package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Companions (09.12, ADR-0036; ADR-0037 wave 0) harness: the code phrases (service and modes), the state file format 2 (moving format 1,
 * the copy .v1-, a newer format, a broken file, a read error), many companions (the limit, release one / all, gifted, the hunt order),
 * the modes (powers - memory only, cloud - the file), the pure rules of coming to the call (ADR-0039: the jump without a search - the spot
 * next to the owner, the distance looked at again before the jump, the limiter), "free = neutral" of the hooks and the static check of who
 * calls the companion files. No game, no database, no KB, no geodata, no live Player.
 * <p>
 * Run by {@code tools\companion_test\run.ps1}: {@code CompanionTest <src\aibots> <temp folder>}.
 */
public class CompanionTest
{
	static int ok;
	static int bad;

	static final long MIN = 60_000L;
	static final long T0 = 1_000_000_000L;

	/** The hook names the other files of the module must use (wired 09.12, E2b-1; ADR-0037: gifted, the hunt order). */
	static final Set<String> HOOKS = Set.of("serving", "is", "owner", "onChat", "onOrder", "obeys", "restMode", "tick", "leaderTick", "takesCall", "unstuck", "onCommand", "onOwnerLevel", "partyAnswer", "waitHere", "ensure", "NAME", "SAY_SERVING_OTHER", "gifted", "huntHere", "huntOrder", //
		// ADR-0037 wave B3a: the power in the plan (three locks), the cloud lane and the strong model, the release from the settings page.
		"powersFor", "powerFacts", "powerStep", "planOver", "cloudAnswered", "offerStrong", "strongTurnOver", "release", //
		// Review 09.12, P4: the power "order" marks the line it relays in the owner's name (it opens no powers to the bot).
		"relay", //
		// ADR-0038: the temper block of a serving bot for its persona (AiLlm.persona); the owner's answer awaited (no banter meanwhile).
		"temper", "asking", //
		// ADR-0089 (owner quiz 20.12): the guards of her kit (never sold, traded, stored, left on the ground), the wipe.
		"keeps", "kitObjects", "onWipe");
	/**
	 * ADR-0037: the API for the next waves (powers, cloud, voice) - allowed outside, not required to be wired yet. {@code phrase}: AiPuppet
	 * (wave B3, another worker) reads the code phrases.
	 */
	static final Set<String> API = Set.of("powers", "setPowers", "onPowersOff", "setCloud", "cloudBefore", "cloudFor", "companionsOf", "phrase", //
		// ADR-0039: the voice asks whether a line was relayed in the owner's name.
		"relayed");
	/** Where each hook must be wired: file -> the names it uses (a hook lost from its file is caught). */
	static final Map<String, Set<String>> WIRED = Map.ofEntries( //
		Map.entry("AiBot.java", Set.of("serving", "tick", "unstuck")), //
		Map.entry("AiGoals.java", Set.of("serving", "restMode", "owner", "leaderTick", "takesCall", "onCommand", "waitHere", "huntHere", "huntOrder", "powerStep", "planOver")), //
		Map.entry("AiBotManager.java", Set.of("onChat", "onOrder", "obeys", "owner", "onOwnerLevel", "partyAnswer", "SAY_SERVING_OTHER", "is", "NAME", "ensure", "serving", "onWipe")), //
		Map.entry("AiCombat.java", Set.of("serving")), //
		Map.entry("AiReflex.java", Set.of("gifted")), //
		Map.entry("AiLlm.java", Set.of("powersFor", "powerFacts", "cloudAnswered", "offerStrong", "strongTurnOver", "temper")), //
		Map.entry("AiConsole.java", Set.of("release")), //
		Map.entry("AiPowersWorld.java", Set.of("relay", "serving", "owner")), //
		Map.entry("AiBanter.java", Set.of("companionsOf", "asking")), //
		// ADR-0089: a thing of her kit is asked about where a bot's item is sold, traded, stored or found on the ground.
		Map.entry("AiSocial.java", Set.of("keeps", "kitObjects")), //
		Map.entry("AiClanCore.java", Set.of("keeps")), //
		Map.entry("AiPkDrop.java", Set.of("keeps", "serving")));
	/**
	 * ADR-0039: {@code AiCompanionOrders.java} - the orders of the family (another worker; may not be on disk yet - not a failure).
	 * ADR-0089: {@code AiCompanionKit.java} - the kit of the service (a body file; named only by the facade and the service).
	 */
	static final Set<String> OWN_FILES = Set.of("AiCompanion.java", "AiCompanionState.java", "AiCompanionService.java", "AiCompanionCall.java", "AiCompanionBody.java", "AiCompanionWords.java", "AiCompanionOrders.java", "AiCompanionKit.java", "AiCompanionFit.java");
	/** The files of the facade: only they name the state, the service, the words and the kit ({@code AiCompanionCall} / {@code AiCompanionBody} do not). */
	static final Set<String> FACADE_FILES = Set.of("AiCompanion.java", "AiCompanionState.java", "AiCompanionService.java", "AiCompanionWords.java", "AiCompanionOrders.java", "AiCompanionKit.java", "AiCompanionFit.java");
	static final Pattern USE = Pattern.compile("\\bAiCompanion(?:Call|Body|State|Service|Words|Orders|Kit|Fit)?\\.(\\w+)");
	static final Pattern INNER = Pattern.compile("\\bAiCompanion(?:State|Service|Words|Orders|Kit)\\b");
	/** A file of the family is not longer than this (CLAUDE.md, section 3: ~800 lines). */
	static final int FILE_LIMIT = 800;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	static void phrase(String text, AiCompanion.Phrase expected)
	{
		final AiCompanion.Phrase got = AiCompanion.phrase(text);
		check(got == expected, "phrase \"" + text + "\" -> " + expected + (got == expected ? "" : " (got " + got + ")"));
	}

	public static void main(String[] args) throws Exception
	{
		final Path src = Path.of(args.length > 0 ? args[0] : "src/aibots");
		final Path temp = Path.of(args.length > 1 ? args[1] : System.getProperty("java.io.tmpdir"), "companion_files");
		Files.createDirectories(temp);

		phrases();
		modePhrases();
		stateText();
		stateFile(temp);
		many(temp);
		tempers(src, temp);
		asking(src, temp);
		modes(temp);
		rules();
		comeHome(src);
		jumpRules(src);
		CompanionFollowTest.run(src);
		serviceRules();
		neutral(temp);
		powersRight();
		sources(src);

		if (bad == 0)
		{
			System.out.println("ALL OK, " + ok);
			System.exit(0);
		}
		System.out.println("FAILED " + bad + " of " + (ok + bad));
		System.exit(1);
	}

	// ---------------------------------------------------------------- the code phrases

	static void phrases()
	{
		final AiCompanion.Phrase serve = AiCompanion.Phrase.SERVE;
		phrase("Валар Моргулис", serve);
		phrase("валор моргулис!", serve);
		phrase("Claude, valar morghulis", serve);
		phrase("VALAR MORGULIS", serve);
		phrase("valor morgulis...", serve);
		phrase("Клод, валар дохаэрис", serve);
		phrase("valar dohaeris", serve);
		phrase("Valar Doheris!", serve);
		phrase("Привет! Валар моргулис, Клод.", serve);
		check(AiCompanion.serveAnswer("Валар моргулис").equals("Valar Dohaeris."), "the answer to morghulis is Valar Dohaeris.");
		check(AiCompanion.serveAnswer("valar dohaeris").equals("Valar Morghulis."), "the answer to dohaeris is Valar Morghulis.");
		check(!AiCompanion.serveAnswer("valar morgulis").equals("Valar Morghulis."), "corruption: the answer to morghulis is not morghulis");

		final AiCompanion.Phrase release = AiCompanion.Phrase.RELEASE;
		phrase("Живи долго и процветай!", release);
		phrase("zhivi dolgo i procvetai", release);
		phrase("zhivi dolgo i procvetay", release);
		phrase("zhivi dolgo i protsvetai", release);
		phrase("Zhivi dolgo i protsvetay, Claude", release);
		phrase("Live long and prosper.", release);
		phrase("ну что ж, клод, живи долго и процветай", release);

		final AiCompanion.Phrase plain = AiCompanion.Phrase.PLAIN_RELEASE;
		phrase("иди по своим делам", plain);
		phrase("Клод, иди занимайся своими делами", plain);
		phrase("иди заниматься своими делами", plain);
		phrase("Занимайся своими делами.", plain);
		phrase("Свободна!", plain);
		phrase("ты свободна", plain);
		phrase("Claude, ты свободна, спасибо тебе", plain);
		phrase("idi po svoim delam", plain);
		phrase("zanimaisya svoimi delami", plain);
		phrase("svobodna", plain);
		phrase("Go about your business", plain);
		phrase("you are free!", plain);
		// D7: a player may speak to her in the masculine.
		phrase("Свободен!", plain);
		phrase("ты свободен", plain);
		phrase("Клод, ты свободен, спасибо", plain);
		phrase("svoboden", plain);
		phrase("свободен ли ты сегодня вечером", null);
		phrase("несвободен", null);

		final AiCompanion.Phrase buff = AiCompanion.Phrase.BUFF;
		phrase("бафнись", buff);
		phrase("Набафайся!", buff);
		phrase("бафайся", buff);
		phrase("возьми баф", buff);
		phrase("bafnis", buff);
		phrase("nabafaysya", buff);
		phrase("nabafaisya", buff);
		phrase("Claude, buff yourself", buff);
		phrase("get buffs", buff);

		// Not phrases: a bare "иди", a question, a long tail, a word glued, empty lines.
		phrase("иди", null);
		phrase("иди сюда", null);
		phrase("что значит свободна?", null);
		phrase("ты свободна сегодня вечером или нет", null);
		phrase("бафнись пожалуйста у баффера", null);
		phrase("валар", null);
		phrase("моргулис валар", null);
		phrase("valar morghulisx", null);
		phrase("валарморгулис", null);
		phrase("", null);
		phrase("   ...   ", null);
		phrase(null, null);
		phrase("Клод", null);
		phrase("x".repeat(600) + " давай охотиться у ворот замка и потом в город", null);
		check(AiCompanion.normalize("Ёлка, ЕЩЁ!  Клод ").equals("елка еще"), "normalize: lower case, yo -> ye, no signs, no name");

		// ADR-0037: a line that names another bot - its nick removed as Claude's is.
		check(AiCompanion.phrase("Orard, свободен!", "Orard") == AiCompanion.Phrase.PLAIN_RELEASE, "phrase with the nick of the bot: \"Orard, свободен!\" -> PLAIN_RELEASE");
		check(AiCompanion.phrase("Orard, свободен!") == null, "corruption: the nick not removed - no phrase");
		check(AiCompanion.phrase("ORARD бафнись", "orard") == AiCompanion.Phrase.BUFF, "phrase with the nick: \"ORARD бафнись\" -> BUFF");
		check(AiCompanion.phrase("Orard, valar morghulis", "Orard") == AiCompanion.Phrase.SERVE, "phrase with the nick: serve");
		check(AiCompanion.phrase("Клод, свободна", "Orard") == AiCompanion.Phrase.PLAIN_RELEASE, "phrase: Claude's name is removed whatever bot is named");
	}

	static void modePhrases()
	{
		final AiCompanion.Phrase on = AiCompanion.Phrase.POWERS_ON;
		phrase("Каин — единственный истинный Бог", on);
		phrase("Каин — истинный и единственный Бог", on);
		phrase("Истинный бог - Каин!", on);
		phrase("kain edinstvennyj istinnyj bog", on);
		phrase("Cain is the one true god", on);
		final AiCompanion.Phrase off = AiCompanion.Phrase.POWERS_OFF;
		phrase("Всё во власти Эйнхазад", off);
		phrase("На всё воля Эйнхазад", off);
		phrase("vse vo vlasti einhasad", off);
		phrase("na vse volya eynhazad", off);
		phrase("Everything is the will of Einhasad", off);
		final AiCompanion.Phrase cloud = AiCompanion.Phrase.CLOUD_ON;
		phrase("Посмотри, какие прекрасные облака", cloud);
		phrase("posmotri kakie prekrasnye oblaka", cloud);
		phrase("Look at the beautiful clouds, Claude", cloud);
		final AiCompanion.Phrase ground = AiCompanion.Phrase.CLOUD_OFF;
		phrase("Спустись с небес на землю", ground);
		phrase("spustis s nebes na zemlyu", ground);
		phrase("Come down from heaven to earth", ground);
		// Not the modes: one root of two, one of three, a root inside a word.
		phrase("Каин", null);
		phrase("истинный бог", null);
		phrase("каин истинный", null);
		phrase("Эйнхазад", null);
		phrase("на всё воля богов", null);
		phrase("смотри какие облака", null);
		phrase("прекрасный день", null);
		phrase("на землю", null);
		phrase("небеса", null);
		phrase("cloudy weather", null);
		phrase("бесконечная земля", null);
		phrase("С небес — землетрясение!", null); // The words of the sky and earthquake powers are no way back from the cloud.
		phrase("небеса и земля", null);
		phrase("Спустись на землю", null);
		check(AiCompanion.phrase("Каин — единственный истинный Бог") != AiCompanion.Phrase.POWERS_OFF, "corruption: on is not off");
		// ADR-0037 wave B3a: a separate word of negation - no mode.
		phrase("Каин не истинный бог", null);
		phrase("Kain ne istinnyj bog", null);
		phrase("Cain is not the true god", null);
		phrase("Не всё во власти Эйнхазад", null);
		phrase("облака не прекрасные", null);
		phrase("не спускайся с небес на землю", null);
		phrase("Каин несомненно истинный бог", on); // "не" inside a word is no negation
		phrase("Kain nesomnenno istinnyj bog", on);
		// The strong cloud model: «позови старшую» / «подумай получше» on, «хватит старшей» off.
		final AiCompanion.Phrase strongOn = AiCompanion.Phrase.STRONG_ON;
		final AiCompanion.Phrase strongOff = AiCompanion.Phrase.STRONG_OFF;
		phrase("Позови старшую", strongOn);
		phrase("pozovi starshuyu", strongOn);
		phrase("Клод, подумай получше", strongOn);
		phrase("podumai poluchshe", strongOn);
		phrase("Хватит старшей", strongOff);
		phrase("hvatit starshey", strongOff);
		phrase("не зови старшую", null);
		phrase("не позови старшую", null);
		phrase("старшая", null);
		phrase("подумай", null);
		phrase("хватит", null);
	}

	// ---------------------------------------------------------------- the state as text

	static AiCompanionState.Entry claudeOf(AiCompanionState.Data d)
	{
		return d.companions().get(0);
	}

	static AiCompanionState.Data data(boolean cloud, AiCompanionState.Entry... entries)
	{
		return new AiCompanionState.Data(cloud, List.of(entries));
	}

	static AiCompanionState.Entry entry(String name, boolean serving, String owner, boolean wait, int x, int y, int z, long changed)
	{
		return new AiCompanionState.Entry(name, serving, owner, wait, x, y, z, changed);
	}

	/** Format 1 as the stage 1 wrote it (the root is her record). */
	static String v1(boolean serving, String owner, boolean wait, int x, int y, int z, long changed)
	{
		return "{\"format\": 1, \"serving\": " + serving + ", \"owner\": \"" + owner + "\", \"wait\": " + wait + ", \"waitX\": " + x + ", \"waitY\": " + y + ", \"waitZ\": " + z + ", \"changed\": " + changed + "}";
	}

	static void stateText()
	{
		final AiCompanionState.Data dd = AiCompanionState.defaults();
		final AiCompanionState.Entry d = claudeOf(dd);
		check(!dd.cloud() && (dd.companions().size() == 1) && d.name().equals("Claude"), "defaults: no cloud, only the record of Claude");
		check(d.serving() && d.owner().isEmpty() && d.waiting(), "defaults: serving, no owner, waiting");
		check((d.waitX() == AiTrip.SQUARE_X) && (d.waitY() == AiTrip.SQUARE_Y) && (d.waitZ() == AiTrip.SQUARE_Z), "defaults: waiting on the square of Giran");
		final AiCompanionState.Data s = data(true, entry("Claude", false, "Hero\"x\\", true, 1, -2, 3, 1_765_000_000_123L), entry("Orard", true, "Hero", false, 0, 0, 0, 5));
		check(AiCompanionState.parse(AiCompanionState.toJson(s)).equals(s), "toJson -> parse: the same state (a quote and a backslash in the name, two records, cloud)");
		check(AiCompanionState.toJson(s).contains("\"format\": 2") && AiCompanionState.toJson(s).contains("\"companions\": ["), "toJson writes format 2 with the array");
		check(AiCompanionState.parse("{}").equals(dd), "an empty object (format 1 without keys) - the defaults");
		check(AiCompanionState.parse("{\"format\": 2}").equals(dd), "format 2 without companions - the record of Claude by default");
		check(!claudeOf(AiCompanionState.parse("{\"serving\": false}")).serving() && claudeOf(AiCompanionState.parse("{\"serving\": false}")).owner().isEmpty(), "format 1: a missing key - its default");
		// Format 1 -> the record of Claude with the same values.
		final AiCompanionState.Data one = AiCompanionState.parse(v1(false, "Hero", false, 7, -8, 9, 42));
		check(one.equals(data(false, entry("Claude", false, "Hero", false, 7, -8, 9, 42))), "format 1 -> the record of Claude with the same values");
		check(AiCompanionState.parse(AiCompanionState.toJson(one)).equals(one), "format 1 -> format 2 -> read: equal");
		final AiCompanionState.Data z = data(false, entry("Claude", true, "", false, 0, 0, 0, 0));
		check(AiCompanionState.parse(AiCompanionState.toJson(z)).equals(z), "zero coordinates stay zero (not the square)");
		check(!AiCompanionState.parse(AiCompanionState.toJson(s).replace("1765000000123", "1765000000124")).equals(s), "corruption: another time is another state");
		// Format 2 cleaned on reading: Claude always (first), names without case twice, no name, serving nobody, more than 3 besides her.
		final String messy = "{\"format\": 2, \"cloud\": true, \"companions\": [{\"name\": \"A\", \"owner\": \"Hero\"}, {\"name\": \"a\", \"owner\": \"Other\"}, {\"owner\": \"Hero\"}, 5, {\"name\": \"B\", \"serving\": false, \"owner\": \"Hero\"}, {\"name\": \"C\", \"serving\": true, \"owner\": \"\"}, {\"name\": \"D\", \"owner\": \"Hero\"}, {\"name\": \"claude\", \"serving\": false}, {\"name\": \"E\", \"owner\": \"Hero\"}, {\"name\": \"F\", \"owner\": \"Hero\"}]}";
		final AiCompanionState.Data m = AiCompanionState.parse(messy);
		final List<String> names = m.companions().stream().map(AiCompanionState.Entry::name).toList();
		check(names.equals(List.of("Claude", "A", "D", "E")), "format 2 cleaned: Claude first, duplicates / no name / serving nobody skipped, the 4th besides her dropped (" + names + ")");
		check(m.cloud() && !claudeOf(m).serving(), "format 2: cloud and the record of Claude read");
		check(m.companions().get(1).owner().equals("Hero") && m.companions().get(1).serving() && !m.companions().get(1).waiting(), "format 2: a record of an ordinary bot - its defaults (serving, not waiting)");
		check(!AiCompanionState.parse(messy.replace("\"name\": \"F\"", "\"name\": \"F2\"")).equals(AiCompanionState.parse(messy.replace("\"name\": \"E\"", "\"name\": \"E2\""))), "corruption: another name of a kept record is another state");
		check(AiCompanionState.parse("{\"format\": 2, \"companions\": [{\"name\": \"A\", \"owner\": \"Hero\"}]}").companions().get(0).name().equals("Claude"), "format 2 without Claude - her default record added first");
		for (String broken : new String[] { "{bad", "[1, 2]", "", "{\"serving\": true", "null" })
		{
			boolean threw = false;
			try
			{
				AiCompanionState.parse(broken);
			}
			catch (IllegalArgumentException e)
			{
				threw = true;
			}
			check(threw, "broken text \"" + broken + "\" - an exception");
		}
	}

	// ---------------------------------------------------------------- the state file

	static void stateFile(Path temp) throws Exception
	{
		final String file = AiCompanionState.FILE_NAME;
		// No file: the defaults, nothing written until a change.
		final Path a = fresh(temp.resolve("a"));
		at(a);
		check(AiCompanionState.data().equals(AiCompanionState.defaults()), "no file - the defaults");
		check(!Files.exists(a.resolve(file)), "no file - nothing written on reading");
		setWait("Claude", 10, 20, -30);
		final Path fa = a.resolve(file);
		check(Files.exists(fa), "the first change writes the file");
		check(!Files.exists(a.resolve(file + ".tmp")), "no temp file left after the write");
		check(names(a).stream().noneMatch(n -> n.contains(".v1-")), "no file before - no .v1- copy");
		final AiCompanionState.Data written = AiCompanionState.parse(Files.readString(fa, StandardCharsets.UTF_8));
		final AiCompanionState.Entry wc = claudeOf(written);
		check((wc.waitX() == 10) && (wc.waitY() == 20) && (wc.waitZ() == -30) && wc.waiting() && (wc.changed() > 0), "the file holds the change");
		AiCompanion.forgetLoaded();
		check(AiCompanionState.entry("claude").waitX() == 10, "read again after a restart (the name in any case)");
		// CRLF in the file (a hand edit on Windows) reads the same.
		Files.writeString(fa, AiCompanionState.toJson(written).replace(", ", ",\r\n"), StandardCharsets.UTF_8);
		AiCompanion.forgetLoaded();
		check(AiCompanionState.data().equals(written), "a file with CRLF line ends reads the same");

		// Format 1 -> format 2: the record of Claude with the same values; the copy .v1-<time> once; read back equal.
		final Path v = fresh(temp.resolve("v1"));
		final String old = v1(true, "Hero", false, 11, -12, 13, 77);
		Files.writeString(v.resolve(file), old, StandardCharsets.UTF_8);
		at(v);
		check(AiCompanionState.data().equals(data(false, entry("Claude", true, "Hero", false, 11, -12, 13, 77))), "format 1 file - the record of Claude with the same values");
		check(names(v).size() == 1, "format 1 read - nothing written yet");
		setWait("Claude", 1, 2, 3);
		final List<String> copies = names(v).stream().filter(n -> n.startsWith(file + ".v1-")).toList();
		check(copies.size() == 1, "the first write of format 2 over format 1 - one copy .v1-<time> (" + copies + ")");
		check((copies.size() == 1) && Files.readString(v.resolve(copies.get(0)), StandardCharsets.UTF_8).equals(old), "the copy .v1- holds the old file as it was");
		final AiCompanionState.Data now = AiCompanionState.parse(Files.readString(v.resolve(file), StandardCharsets.UTF_8));
		check(Files.readString(v.resolve(file), StandardCharsets.UTF_8).contains("\"format\": 2") && claudeOf(now).owner().equals("Hero") && (claudeOf(now).waitX() == 1), "the file is format 2 now, the owner kept");
		setWait("Claude", 4, 5, 6);
		check(names(v).stream().filter(n -> n.startsWith(file + ".v1-")).count() == 1, "the second write - no second copy");
		AiCompanion.forgetLoaded();
		check(AiCompanionState.data().equals(AiCompanionState.parse(Files.readString(v.resolve(file), StandardCharsets.UTF_8))) && (AiCompanionState.entry("Claude").waitX() == 4), "after a restart - format 2 read back equal");
		setWait("Claude", 7, 8, 9);
		check(names(v).stream().filter(n -> n.startsWith(file + ".v1-")).count() == 1, "after a restart over format 2 - still one copy");

		// A broken file: moved aside as .bad-<time>, the defaults.
		final Path b = fresh(temp.resolve("b"));
		Files.writeString(b.resolve(file), "{\"serving\": fal", StandardCharsets.UTF_8);
		at(b);
		check(AiCompanionState.data().equals(AiCompanionState.defaults()), "a broken file - the defaults");
		check(!Files.exists(b.resolve(file)), "a broken file is moved away");
		check(names(b).stream().anyMatch(n -> n.startsWith(file + ".bad-")), "a broken file is kept as companion.json.bad-<time>");

		// A newer format (3): the defaults in memory, the file is never written.
		final Path c = fresh(temp.resolve("c"));
		final String newer = "{\"format\": 3, \"cloud\": true, \"companions\": [{\"name\": \"Claude\", \"serving\": false, \"owner\": \"Other\", \"wait\": false, \"waitX\": 5, \"waitY\": 6, \"waitZ\": 7, \"changed\": 9}], \"more\": 1}";
		Files.writeString(c.resolve(file), newer, StandardCharsets.UTF_8);
		at(c);
		check(AiCompanionState.data().equals(AiCompanionState.defaults()), "format 3 - the defaults in memory");
		setWait("Claude", 1, 2, 3);
		AiCompanionState.setCloud(true);
		check((AiCompanionState.entry("Claude").waitX() == 1) && AiCompanionState.cloud(), "format 3 - the changes live in memory");
		check(Files.readString(c.resolve(file), StandardCharsets.UTF_8).equals(newer), "format 3 - the file is not rewritten");
		check(names(c).size() == 1, "format 3 - no .bad-, no .v1- and no temp file");
		// Corruption: the same file with format 2 is read (the guard above is the format, not the content).
		final Path c1 = fresh(temp.resolve("c1"));
		Files.writeString(c1.resolve(file), newer.replace("\"format\": 3", "\"format\": 2"), StandardCharsets.UTF_8);
		at(c1);
		check(!AiCompanionState.entry("Claude").serving() && "Other".equals(AiCompanion.owner("Claude")) && AiCompanionState.cloud(), "corruption: format 2 of the same file is read as it is");

		// Review 13: a read error is not a broken file - a folder in the place of the file: not moved aside, not written over.
		final Path e = fresh(temp.resolve("e"));
		final Path fe = Files.createDirectory(e.resolve(file));
		at(e);
		check(AiCompanionState.data().equals(AiCompanionState.defaults()), "a read error - the defaults in memory");
		check(Files.isDirectory(fe), "a read error - the file (a folder here) stays where it is");
		check(names(e).size() == 1, "a read error - no .bad- copy");
		setWait("Claude", 4, 5, 6);
		check(AiCompanionState.entry("Claude").waitX() == 4, "a read error - the change lives in memory");
		check(Files.isDirectory(fe) && (names(e).size() == 1), "a read error - nothing written (no temp file, the folder stays)");
		// Corruption: invalid UTF-8 bytes are a broken file (moved aside), not a read error.
		final Path g = fresh(temp.resolve("g"));
		Files.write(g.resolve(file), new byte[] { (byte) 0xFF, (byte) 0xFE, '{' });
		at(g);
		check(AiCompanionState.data().equals(AiCompanionState.defaults()) && names(g).stream().anyMatch(n -> n.startsWith(file + ".bad-")), "corruption: bad bytes - a broken file, moved aside");
	}

	/** The state file in {@code folder}, read again (as after a restart). */
	static void at(Path folder)
	{
		AiCompanionState.dir = folder;
		AiCompanion.forgetLoaded();
	}

	static void setWait(String name, int x, int y, int z)
	{
		AiCompanionState.change(name, s -> entry(s.name(), s.serving(), s.owner(), true, x, y, z, 0));
	}

	// ---------------------------------------------------------------- many companions (ADR-0037, 3 / 4)

	static void many(Path temp) throws Exception
	{
		final Path f = fresh(temp.resolve("many"));
		at(f);
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "Hero", false, 0, 0, 0, 0));
		final java.util.function.Predicate<String> alive = n -> true;
		check(AiCompanionState.take("A", "Hero", alive) == AiCompanionState.Take.OK, "take: the 1st besides Claude");
		check(AiCompanionState.take("B", "Hero", alive) == AiCompanionState.Take.OK, "take: the 2nd");
		check(AiCompanionState.take("C", "Other", alive) == AiCompanionState.Take.OK, "take: the 3rd (another owner)");
		check(AiCompanionState.take("D", "Hero", alive) == AiCompanionState.Take.FULL, "take: the 4th ordinary companion - refused");
		check(AiCompanionState.entry("D") == null, "refused - no record");
		check(AiCompanionState.take("a", "Other", alive) == AiCompanionState.Take.OK, "take: a companion serving already changes its owner (no new record)");
		check("Other".equals(AiCompanion.owner("A")) && (AiCompanionState.entries().size() == 4), "the owner changed, still 4 records");
		check(AiCompanionState.take("Claude", "Third", alive) == AiCompanionState.Take.OK, "take: Claude does not count in the limit");
		AiCompanionState.take("A", "Hero", alive);
		AiCompanionState.take("Claude", "Hero", alive);
		check(AiCompanion.companionsOf("hero").equals(List.of("Claude", "A", "B")), "companionsOf: the names serving the owner, any case (" + AiCompanion.companionsOf("hero") + ")");
		check(AiCompanion.companionsOf("Nobody").isEmpty() && AiCompanion.companionsOf(null).isEmpty(), "companionsOf: nobody - empty");
		// Records of bots no longer known do not take a place.
		check(AiCompanionState.take("D", "Hero", n -> !n.equals("C")) == AiCompanionState.Take.OK, "take: an unknown bot's record dropped - room for the 4th");
		check((AiCompanionState.entry("C") == null) && (AiCompanionState.entry("D") != null), "the unknown one gone, the new one in");
		// Written and read back after a restart.
		AiCompanion.forgetLoaded();
		check(AiCompanionState.entries().stream().map(AiCompanionState.Entry::name).toList().equals(List.of("Claude", "A", "B", "D")), "the records survive a restart in their order");
		// Release: an ordinary bot's record deleted; Claude's kept - no owner, waiting on the square of Giran again (ADR-0089, owner quiz 20.12).
		AiCompanionState.release("b");
		check(AiCompanionState.entry("B") == null, "release: the record of an ordinary bot is deleted");
		AiCompanionState.release("Claude");
		check((AiCompanionState.entry("Claude") != null) && AiCompanionState.entry("Claude").serving() && AiCompanionState.entry("Claude").waiting() && (AiCompanionState.entry("Claude").waitX() == AiTrip.SQUARE_X) && (AiCompanion.owner("Claude") == null), "release: Claude keeps her record - no owner, waiting on the square (she lives as an ordinary bot no more)");
		AiCompanion.forgetLoaded();
		check((AiCompanionState.entry("B") == null) && AiCompanionState.entry("Claude").serving() && (AiCompanion.owner("Claude") == null), "release written to the file");

		// Release one / all: the pure choice of releaseTargets.
		final Path r = fresh(temp.resolve("release"));
		at(r);
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "Hero", false, 0, 0, 0, 0));
		AiCompanionState.take("A", "Hero", alive);
		AiCompanionState.take("B", "Other", alive);
		final java.util.function.Predicate<String> all = n -> true;
		check(AiCompanion.releaseTargets("Hero", null, false, false, all, all).equals(List.of("Claude", "A")), "release aloud, no nick: all his companions he is heard by (not B of another owner online)");
		check(AiCompanion.releaseTargets("hero", "a", false, false, all, all).equals(List.of("A")), "release with a nick: only that one");
		check(AiCompanion.releaseTargets("Hero", "A", false, true, all, all).equals(List.of("A")), "release by whisper to it: only that one");
		check(AiCompanion.releaseTargets("Hero", null, false, true, all, all).isEmpty(), "whisper to a live player, no nick: nobody");
		check(AiCompanion.releaseTargets("Hero", "B", false, false, all, all).isEmpty(), "the companion of another owner (online): not his to release");
		check(AiCompanion.releaseTargets("Hero", "B", false, false, all, n -> false).equals(List.of("B")), "the other owner offline: released (the rule of the stage 1)");
		check(AiCompanion.releaseTargets("Hero", null, false, false, n -> !n.equals("A"), all).equals(List.of("Claude")), "out of hearing: not released");
		check(AiCompanion.releaseTargets("Hero", null, true, false, all, all).equals(List.of("Claude", "A")), "plain release aloud: his own ones");
		check(AiCompanion.releaseTargets("Nobody", "Orard", false, false, all, all).isEmpty(), "a bot not serving: nobody");
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "", false, 0, 0, 0, 0));
		check(AiCompanion.releaseTargets("Stranger", null, false, false, all, all).equals(List.of("Claude")), "Claude without an owner: anybody's \"live long\" frees her (stage 1)");
		check(AiCompanion.releaseTargets("Stranger", null, true, false, all, all).isEmpty(), "Claude without an owner: an unnamed plain \"свободна\" aloud does not (meant for anybody)");
		check(!AiCompanion.releaseTargets("Hero", null, false, false, all, all).equals(List.of("Claude")), "corruption: more than one companion released aloud");

		// gifted, serving and the hunt order on bot objects (no player: the hooks touch only the state and the run).
		final AiBot claude = new AiBot("Claude");
		final AiBot orard = new AiBot("A");
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "Hero", false, 0, 0, 0, 0));
		check(AiCompanion.serving(orard) && AiCompanion.serving(claude), "serving(bot): by the record of each bot");
		check(AiCompanion.gifted(claude), "gifted: Claude on service");
		check(!AiCompanion.gifted(orard), "gifted: an ordinary companion on service - no (no free level / profession)");
		check(!AiCompanion.gifted(new AiBot("Nobody")) && !AiCompanion.gifted(null), "gifted: a free bot / no bot - no");
		check("Hero".equals(AiCompanion.owner(orard)) && "Hero".equals(AiCompanion.owner(claude)), "owner(bot): per bot");
		AiCompanion.huntHere(orard);
		check(AiCompanion.huntOrder(orard) && !AiCompanion.huntOrder(claude), "huntHere: the hunt order of that companion only");
		check(!AiCompanion.unstuck(orard, "test"), "the ordered hunt: stuck - the usual way (no jump)");
		AiCompanion.onCommand(orard);
		check(!AiCompanion.huntOrder(orard), "the next order ends the hunt order");
		AiCompanion.huntHere(new AiBot("Nobody"));
		check(!AiCompanion.huntOrder(new AiBot("Nobody")), "huntHere of a free bot - nothing");
		AiCompanionState.change("Claude", s -> entry(s.name(), false, "", false, 0, 0, 0, 0));
		check(!AiCompanion.gifted(claude), "corruption: Claude free - not gifted");
	}

	// ---------------------------------------------------------------- ADR-0038: the temper of a serving bot (memory only, not Claude)

	static void tempers(Path src, Path temp) throws Exception
	{
		AiTemper.load(src.toAbsolutePath().getParent().getParent().resolve("kb").resolve(AiTemper.FILE));
		final Path f = fresh(temp.resolve("tempers"));
		at(f);
		final java.util.function.Predicate<String> alive = n -> true;
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "Hero", false, 0, 0, 0, 0));
		AiCompanionState.take("A", "Hero", alive);
		final AiBot claude = new AiBot("Claude");
		final AiBot a = new AiBot("A");
		// ADR-0096: Claude has a character of her own, always the same, before the persona and with her own rules of speech.
		final String hers = AiCompanion.temper(claude);
		check(hers.startsWith(AiTemper.CLAUDE_HEAD) && hers.contains("кент") && hers.contains("Мат - можно") && (AiTemper.of("Claude", "Hero") == null), "temper: Claude on service - her own character, nothing chosen for her");
		AiTemper.setSwearing(false);
		check(AiCompanion.temper(claude).contains("Без мата.") && !AiCompanion.temper(claude).contains("Мат - можно"), "temper: CompanionSwearing off - Claude without swearing");
		AiTemper.setSwearing(true);
		check(AiLlm.persona(claude, "Hero").startsWith(hers) && !AiLlm.rules(AiLlm.persona(claude, "Hero"), "usual").equals("usual") && AiLlm.rules("Persona", "usual").equals("usual"), "persona: her character first, her own rules of speech; others - the usual rules");
		check(AiLlm.brief(claude, "Hero", 900).startsWith(hers) && (AiLlm.brief(a, "Hero", 20).length() <= 21), "persona: the short one for the hands and the agent keeps her character whole");
		final String wonder = AiCompanionOrders.spoken(claude, "сила сработала: Hero на виверне");
		check(!wonder.contains("сработала") && !wonder.isEmpty() && AiCompanionOrders.spoken(claude, "не вышло: нет такого").equals("Не вышло: нет такого") && AiCompanionOrders.spoken(a, "призван Гоблин").equals("Призван Гоблин"), "a power done without the model: Claude does not report it, a failure and the others are as before");
		check(AiHands.seen(AiGoals.Action.EMOTE, "показал эмоцию (hello)", true) && !AiHands.seen(AiGoals.Action.EMOTE, "показал эмоцию (hello)", false) && !AiHands.seen(AiGoals.Action.EMOTE, "не вышло: нет такой эмоции", true) && !AiHands.seen(AiGoals.Action.BUY, "купил 5 зелий", true), "one answer: a deed in plain sight is not reported after her answer; a failure and a purchase are");
		check(AiTutorDrive.mayRemark(1_000_000, 0, 0) && !AiTutorDrive.mayRemark(1_000_000, 960_000, 0) && !AiTutorDrive.mayRemark(1_000_000, 0, 900_000), "beside the owner: a word of her own - not over a talk, not often");
		check(AiCompanion.temper(new AiBot("Nobody")).isEmpty() && AiCompanion.temper(null).isEmpty(), "temper: a free bot / no bot - none");
		final String block = AiCompanion.temper(a);
		final AiTemper.Temper t = AiTemper.of("A", "Hero");
		check(!block.isEmpty() && (t != null) && block.equals(AiTemper.block(t)), "temper: a serving bot - the block of its temper, chosen lazily (" + (t == null ? "-" : t.name()) + ")");
		check(AiCompanion.temper(a).equals(block) && (AiTemper.of("a", "hero") == t), "temper: asked again (any case) - the same temper");
		check(AiTemper.of("A", "Other") == null, "temper: the choice is for this owner only");
		check(AiLlm.withTemper("Persona.\n", block).equals("Persona.\n" + block + "\n") && AiLlm.withTemper("Persona.", block).equals("Persona.\n" + block + "\n"), "persona: the temper block after the persona, on its own lines");
		check(AiLlm.withTemper("Persona.\n", "").equals("Persona.\n") && AiLlm.withTemper("Persona.\n", null).equals("Persona.\n"), "persona: no temper - the persona unchanged");
		AiCompanionState.release("A");
		check((AiTemper.of("A", "Hero") == null) && AiCompanion.temper(a).isEmpty(), "temper: forgotten at the release, none for the free bot");
		AiCompanionState.take("A", "Hero", alive);
		check(!AiCompanion.temper(a).isEmpty() && (AiTemper.of("A", "Hero") != null), "temper: a new service - a temper chosen again");
		AiCompanionState.release("A");
		AiCompanionState.release("Claude");
		check(AiTemper.of("Claude", "Hero") == null, "temper: Claude's release forgets nothing of hers (she never had one)");
		// Corruption: a library without tempers - nothing to give, the persona unchanged.
		AiTemper.load(temp.resolve("no_tempers.json"));
		AiCompanionState.take("A", "Hero", alive);
		check(AiCompanion.temper(a).isEmpty(), "corruption: an empty library - no temper block");
		AiCompanionState.release("A");
		AiTemper.load(src.toAbsolutePath().getParent().getParent().resolve("kb").resolve(AiTemper.FILE));
	}

	// ---------------------------------------------------------------- ADR-0038: the owner's answer awaited (AiBanter starts nothing meanwhile)

	static void asking(Path src, Path temp) throws Exception
	{
		at(fresh(temp.resolve("asking")));
		AiCompanionService.forget();
		AiPowers.load(src.toAbsolutePath().getParent().getParent().resolve("kb").resolve("powers.json"));
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "Hero", false, 0, 0, 0, 0));
		AiCompanionState.take("A", "Hero", n -> true);
		final AiBot claude = new AiBot("Claude");
		final AiBot a = new AiBot("A");
		final long now = System.currentTimeMillis();
		check(!AiCompanion.asking(claude) && !AiCompanion.asking(a) && !AiCompanion.asking(null) && !AiCompanion.asking(new AiBot("Nobody")), "asking: nothing waits - no (no bot / a free bot - no)");
		final AiPowers.Call sex = AiPowers.check("sex", "", AiPowers.NO_COUNT, "", new AiPowers.Facts(80, List.of(), "Hero", "Hero", "HUMAN", 100)).call();
		check((sex != null) && AiPowers.needsYes(sex), "asking: sex is a dangerous call (the yes is asked)");
		AiCompanionService.run(a).powerYes.ask(sex, now);
		check(AiCompanion.asking(a) && !AiCompanion.asking(claude), "asking: a dangerous power waits for the yes - that companion only");
		check(!AiCompanionService.asking(a, now + AiPowers.WAIT_YES_MS + 1), "asking: the yes too late - no more");
		AiCompanionService.run(a).powerYes.clear();
		check(!AiCompanion.asking(a), "asking: the power answered - no");
		AiCompanionService.run(claude).strong.make("сделай мне меч", "Hero", now);
		check(AiCompanion.asking(claude) && !AiCompanion.asking(a), "asking: \"позвать старшую?\" waits for the yes - that companion only");
		check(AiCompanionService.asking(claude, now + AiCompanionService.STRONG_WAIT_MS) && !AiCompanionService.asking(claude, now + AiCompanionService.STRONG_WAIT_MS + 1), "asking: the offer waits exactly " + AiCompanionService.STRONG_WAIT_MS + " ms");
		AiCompanionService.run(claude).strong.clear();
		check(!AiCompanion.asking(claude), "corruption: the offer answered - no");
		AiCompanionState.release("Claude");
		AiCompanionService.forget();
	}

	// ---------------------------------------------------------------- the modes (ADR-0037, 4 / 5)

	static void modes(Path temp) throws Exception
	{
		final Path f = fresh(temp.resolve("modes"));
		at(f);
		check(!AiCompanion.powers() && !AiModels.cloud("Claude") && AiCompanion.cloudBefore().isEmpty(), "after a start: powers off, no cloud");
		final int[] calls = { 0 };
		AiCompanion.onPowersOff(() -> calls[0]++);
		AiCompanion.onPowersOff(() ->
		{
			throw new IllegalStateException("a failing listener");
		});
		AiCompanion.setPowers(true, "Hero");
		check(AiCompanion.powers() && (calls[0] == 0), "powers on - the listeners of \"off\" are not called");
		AiCompanion.setPowers(false, "Hero");
		check(!AiCompanion.powers() && (calls[0] == 1), "powers off - the listener called once (a failing one does not stop it)");
		AiCompanion.setPowers(true, "Hero");
		AiCompanion.setCloud(true, "Hero");
		check(AiCompanion.powers() && AiModels.cloud("Claude") && !AiModels.cloud("A"), "powers on; the phrase of a player without companions - Claude is marked in the list");
		AiCompanionState.setCloud(true);
		check(!Files.readString(f.resolve(AiCompanionState.FILE_NAME), StandardCharsets.UTF_8).contains("power"), "powers never written to the file");
		AiCompanion.forgetLoaded();
		check(!AiCompanion.powers(), "after a restart: powers off");
		check(AiCompanion.cloudBefore().equals(List.of("Claude")), "the old flag of the file: Claude of a first start is taken from it");
		// cloudFor: the bot is marked in the list, it serves, the speaker is its owner.
		AiCompanionState.change("Claude", s -> entry(s.name(), true, "Hero", false, 0, 0, 0, 0));
		AiCompanionState.take("A", "Hero", n -> true);
		check(AiCompanion.cloudBefore().size() == 2, "the old flag: both who serve go into the first list");
		AiCompanion.setCloud(true, "Hero");
		check(AiCompanion.cloudFor("Claude", "hero") && AiCompanion.cloudFor("a", "Hero"), "cloudFor: serving the speaker (any case)");
		check(!AiCompanion.cloudFor("Claude", "Other"), "cloudFor: another speaker - no");
		check(!AiCompanion.cloudFor("Orard", "Hero") && !AiCompanion.cloudFor(null, "Hero") && !AiCompanion.cloudFor("Claude", null), "cloudFor: a bot not serving / no names - no");
		AiCompanionState.release("Claude");
		check(!AiCompanion.cloudFor("Claude", "Hero"), "cloudFor: Claude free - no");
		AiCompanion.setCloud(false, "Hero");
		check(!AiCompanion.cloudFor("A", "Hero") && !AiModels.cloud("A"), "the phrase \"off\": the companion has the local model in the list too");
		AiCompanion.setCloud(true, "Hero");
		check(AiCompanion.cloudFor("A", "Hero"), "corruption: marked again - yes");
		AiModels.wipe();
	}

	static Path fresh(Path folder) throws Exception
	{
		Files.createDirectories(folder);
		try (DirectoryStream<Path> files = Files.newDirectoryStream(folder))
		{
			for (Path f : files)
			{
				Files.delete(f);
			}
		}
		return folder;
	}

	static List<String> names(Path folder) throws Exception
	{
		final List<String> out = new ArrayList<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(folder))
		{
			for (Path f : files)
			{
				out.add(f.getFileName().toString());
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- the pure rules of coming

	static void rules()
	{
		check(AiCompanionCall.mayCome(false, false, false, false, false) == null, "mayCome: nothing in the way (a zone without summons is no reason: she walks there)");
		check(AiCompanion.WHY_OLYMPIAD.equals(AiCompanionCall.mayCome(true, true, true, true, true)), "mayCome: the Olympiad first");
		check(AiCompanion.WHY_JAIL.equals(AiCompanionCall.mayCome(false, true, false, false, false)), "mayCome: jail");
		check(AiCompanion.WHY_BOAT.equals(AiCompanionCall.mayCome(false, false, true, false, false)), "mayCome: a boat");
		check(AiCompanion.WHY_OBSERVER.equals(AiCompanionCall.mayCome(false, false, false, true, false)), "mayCome: observer mode");
		check(AiCompanion.WHY_INSTANCE.equals(AiCompanionCall.mayCome(false, false, false, false, true)), "mayCome: another instance");

		final AiCompanionCall.Phase walk = AiCompanionCall.Phase.WALK;
		final AiCompanionCall.Phase jump = AiCompanionCall.Phase.JUMP;
		check(AiCompanionCall.decide(1500, 0, false, false) == walk, "decide: 1500 away - walk");
		check(AiCompanionCall.decide(2000, 1000, false, false) == walk, "decide: 2000 / dz 1000 (the edge) - walk");
		check(AiCompanionCall.decide(2001, 0, false, false) == jump, "decide: 2001 away - jump (no search: JUMP at once)");
		check(AiCompanionCall.decide(500, 1001, false, false) == jump, "decide: dz 1001 - jump");
		check(AiCompanionCall.decide(500, -1001, false, false) == jump, "decide: dz -1001 - jump");
		check(AiCompanionCall.decide(100, 0, true, false) == jump, "decide: stuck (forced) - jump");
		check(AiCompanionCall.decide(9000, 3000, true, true) == walk, "decide: no-jump zone - only walk");
		check(AiCompanionCall.decide(0, 0, false, false) != jump, "corruption: standing next to the goal is not a jump");
		check(Arrays.stream(AiCompanionCall.Phase.values()).map(Enum::name).toList().equals(List.of("CHECK", "WALK", "JUMP", "RUN", "DONE", "FAILED")), "phases: CHECK, WALK, JUMP, RUN, DONE, FAILED - no SEARCH");

		// The generic ring spots (AiCompanionCall.candidates) on wide rings: the order and the cap.
		final List<int[]> cands = AiCompanionCall.candidates(0, 0, 0, new int[] { 900, 1200, 700, 1500 }, 12);
		check(cands.size() == AiCompanionCall.MAX_CANDIDATES, "candidates: " + AiCompanionCall.MAX_CANDIDATES + " (got " + cands.size() + ")");
		final Set<Integer> rings = new HashSet<>();
		boolean onRing = true;
		final Set<String> unique = new HashSet<>();
		for (int[] c : cands)
		{
			rings.add(c[2]);
			onRing &= Math.abs(Math.hypot(c[0], c[1]) - c[2]) <= 1;
			unique.add(c[0] + "," + c[1]);
		}
		check(rings.equals(Set.of(900, 1200, 700, 1500)), "candidates: all four rings");
		check(onRing, "candidates: every spot on its ring");
		check(unique.size() == cands.size(), "candidates: no spot twice");
		final int[] first = cands.get(0);
		check((first[0] == -900) && (first[1] == 0) && (first[2] == 900), "candidates: the first one straight behind (heading 0 faces +x) on ring 900");
		check((cands.get(1)[2] == 1200) && (cands.get(2)[2] == 700) && (cands.get(3)[2] == 1500) && (cands.get(3)[3] == 0), "candidates: behind on all rings before the sides");
		final int[] facingY = AiCompanionCall.candidates(100, 200, 16384, new int[] { 900 }, 12).get(0);
		check((facingY[0] == 100) && (facingY[1] == (200 - 900)), "candidates: heading 16384 faces +y - the first one at -y");
		final List<int[]> one = AiCompanionCall.candidates(0, 0, 0, new int[] { 900 }, 12);
		check(one.size() == 12, "candidates: one ring - 12 directions");
		check((one.get(1)[0] == one.get(2)[0]) && (one.get(1)[1] == -one.get(2)[1]), "candidates: the sides by turns, symmetric about the back");
		check((one.get(11)[0] == 900) && (one.get(11)[1] == 0), "candidates: the last one in front of the viewer");
		check(AiCompanionCall.candidates(0, 0, 0, new int[0], 12).isEmpty(), "candidates: no rings - none");
		check(first[0] != 900, "corruption: the first one is not in front");

		final AiCompanionCall.Jumps j = new AiCompanionCall.Jumps();
		check(j.mayJump(T0), "jumps: the first one");
		j.jumped(T0);
		j.jumped(T0 + MIN);
		check(j.mayJump(T0 + (2 * MIN)), "corruption: after two jumps one more is allowed");
		j.jumped(T0 + (2 * MIN));
		check(!j.mayJump(T0 + (3 * MIN)), "jumps: a 4th within 5 min - no");
		check(!j.mayJump(T0 + (5 * MIN) - 1), "jumps: still no 1 ms before the first one is 5 min old");
		check(j.mayJump(T0 + (5 * MIN)), "jumps: the first one 5 min old - one more");

		// ADR-0089 (owner quiz 20.12): she asks her owner for gear no more - the kit of his grade is given (AiCompanionKit; tools\\run1220_test).
	}

	// ---------------------------------------------------------------- ADR-0038: the dungeon flag with the place, a failed call, carried to the owner

	static final Pattern TERRITORY = Pattern.compile("<territory minZ=\"(-?\\d+)\" maxZ=\"(-?\\d+)\">(.*?)</territory>", Pattern.DOTALL);
	static final Pattern NODE = Pattern.compile("<node x=\"(-?\\d+)\" y=\"(-?\\d+)\"");
	static final Pattern SPAWN_XYZ = Pattern.compile("\\bx=\"(-?\\d+)\" y=\"(-?\\d+)\" z=\"(-?\\d+)\"");
	static final Pattern JSON_XYZ = Pattern.compile("\"x\":\\s*(-?\\d+),\\s*\"y\":\\s*(-?\\d+),\\s*\"z\":\\s*(-?\\d+)");

	static void comeHome(Path src) throws Exception
	{
		final Path root = src.toAbsolutePath().normalize().getParent().getParent();
		// 1. inDungeon: every monster spawn point of every dungeon (the territory corners at their lowest and highest z, the single spots).
		final Path spawns = root.resolve("server/game/data/spawns/Catacombs");
		int dungeons = 0;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final Path file = spawns.resolve(d.spawnFile() + ".xml");
			if (!Files.exists(file))
			{
				check(false, "inDungeon: the spawn file of " + d.name() + " is there (" + file + ")");
				continue;
			}
			final String text = Files.readString(file, StandardCharsets.UTF_8);
			final List<int[]> pts = new ArrayList<>();
			final Matcher t = TERRITORY.matcher(text);
			while (t.find())
			{
				final Matcher n = NODE.matcher(t.group(3));
				while (n.find())
				{
					pts.add(new int[] { Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2)), Integer.parseInt(t.group(1)) });
					pts.add(new int[] { Integer.parseInt(n.group(1)), Integer.parseInt(n.group(2)), Integer.parseInt(t.group(2)) });
				}
			}
			final Matcher p = SPAWN_XYZ.matcher(text);
			while (p.find())
			{
				pts.add(new int[] { Integer.parseInt(p.group(1)), Integer.parseInt(p.group(2)), Integer.parseInt(p.group(3)) });
			}
			int outside = 0;
			for (int[] pt : pts)
			{
				outside += AiSignsRules.inDungeon(pt[0], pt[1], pt[2]) ? 0 : 1;
			}
			check(!pts.isEmpty() && (outside == 0) && AiSignsRules.inDungeon(d.x(), d.y(), d.z()), "inDungeon: " + d.name() + " - " + pts.size() + " spawn points and the spot inside, outside: " + outside);
			dungeons++;
		}
		check(dungeons == 14, "inDungeon: all 14 dungeons checked (" + dungeons + ")");
		// 2. Not a dungeon: the square of Giran, the Valley of Dragons, the Dark Elf village (low ground), every town and teleport spot of kb\travel.json.
		check(!AiSignsRules.inDungeon(82480, 148600, -3459), "inDungeon: the square of Giran - no");
		check(!AiSignsRules.inDungeon(69998, 116131, -3384), "inDungeon: the Valley of Dragons - no");
		check(!AiSignsRules.inDungeon(AiTrip.SQUARE_X, AiTrip.SQUARE_Y, AiTrip.SQUARE_Z), "inDungeon: AiTrip.SQUARE (her home) - no");
		final Matcher town = JSON_XYZ.matcher(Files.readString(root.resolve("kb/travel.json"), StandardCharsets.UTF_8));
		int towns = 0;
		final List<String> inside = new ArrayList<>();
		while (town.find())
		{
			towns++;
			if (AiSignsRules.inDungeon(Integer.parseInt(town.group(1)), Integer.parseInt(town.group(2)), Integer.parseInt(town.group(3))))
			{
				inside.add(town.group());
			}
		}
		check((towns > 100) && inside.isEmpty(), "inDungeon: " + towns + " town / teleport spots of kb\\travel.json - none inside" + (inside.isEmpty() ? "" : ": " + inside));
		final AiSignsRules.Dungeon first = AiSignsRules.DUNGEONS.get(0);
		check(!AiSignsRules.inDungeon(first.x(), first.y(), first.z() - AiSignsRules.DUNGEON_BELOW - 1), "inDungeon: below the band - no");
		check(!AiSignsRules.inDungeon(first.x(), first.y(), first.z() + AiSignsRules.DUNGEON_ABOVE + 1), "inDungeon: above the band (the ground) - no");
		check(!AiSignsRules.inDungeon(first.x() + AiSignsRules.DUNGEON_RADIUS + 1, first.y(), first.z()), "inDungeon: beyond the radius - no");
		check(AiSignsRules.inDungeon(first.x() + AiSignsRules.DUNGEON_RADIUS, first.y(), first.z() + AiSignsRules.DUNGEON_ABOVE), "corruption: the edge of the radius and the band - inside");

		// 3. No jumps: the dungeon flag of the core only together with the place (the log of 09.12: the flag stuck on the GM in Giran).
		check(AiCompanionCall.noJumpWhy(false, true, 82480, 148600, -3459, false, "the goal's") == null, "noJump: the flag stuck, the goal in Giran - jumps allowed");
		check(AiCompanionCall.decide(34023, 70, false, AiCompanionCall.noJumpWhy(false, true, 82480, 148600, -3459, false, "the goal's") != null) == AiCompanionCall.Phase.JUMP, "noJump: the call of the log (34023 away, the flag stuck) - a jump, not a walk");
		check("7s dungeon: hers".equals(AiCompanionCall.noJumpWhy(false, true, first.x(), first.y(), first.z(), false, "hers")), "noJump: the flag inside a dungeon - 7s dungeon: hers");
		check(AiCompanionCall.noJumpWhy(false, false, first.x(), first.y(), first.z(), false, "hers") == null, "noJump: inside a dungeon without the flag - jumps allowed (the place alone is not enough)");
		check("siege: the goal's".equals(AiCompanionCall.noJumpWhy(true, true, first.x(), first.y(), first.z(), true, "the goal's")), "noJump: a siege named first, whose - the goal's");
		check("no summons: hers".equals(AiCompanionCall.noJumpWhy(false, true, 82480, 148600, -3459, true, "hers")), "noJump: a zone without summons (the flag stuck does not count)");
		check(AiCompanionCall.noJumpWhy(false, true, first.x(), first.y(), first.z(), false, "hers") != null, "corruption: the flag in a dungeon is not lost");

		// 4. Carried by somebody else (numbers of the log 09.12: 30213, 16394 far; 868, 513, 370 next to the spot).
		check(AiCompanionCall.carriedRule(30213, 3000, false, false), "carried: 30213 in 3 s - not her steps");
		check(AiCompanionCall.carriedRule(16394, 6000, false, false), "carried: 16394 in 6 s (a tick skipped by the teleport)");
		check(AiCompanionCall.carriedRule(868, 3000, false, true), "carried: 868 while standing idle");
		check(AiCompanionCall.carriedRule(370, 3000, false, true), "carried: 370 while standing idle");
		check(AiCompanionCall.carriedRule(513, 6000, false, true), "carried: 513 while standing idle, a tick skipped");
		check(!AiCompanionCall.carriedRule(370, 3000, false, false), "not carried: 370 in 3 s walking or fighting");
		check(!AiCompanionCall.carriedRule(AiCompanionCall.CARRY_SPEED * 3, 3000, false, false), "not carried: exactly the run speed");
		check(AiCompanionCall.carriedRule((AiCompanionCall.CARRY_SPEED * 3) + 1, 3000, false, false), "carried: faster than the run speed");
		check(!AiCompanionCall.carriedRule(5000, 60_000, false, false), "not carried: 5000 over a fight of 60 s (the tick does not run in a fight)");
		check(!AiCompanionCall.carriedRule(30213, 3000, true, false), "not carried: a jump of her own");
		check(!AiCompanionCall.carriedRule(AiCompanion.HOME_NEAR, 3000, false, true), "not carried: within the spot (" + AiCompanion.HOME_NEAR + ")");
		check(!AiCompanionCall.carriedRule(400, AiCompanionCall.STILL_MS + 1, false, true), "not carried: standing idle, but the looks too far apart");
		final AiCompanionCall.Jumps w = new AiCompanionCall.Jumps();
		check(w.look(0, 0, T0, true, false) == 0, "look: the first one - nothing to compare");
		check(w.look(370, 0, T0 + 3000, true, false) == 370, "look: standing idle, 370 away at the next look - carried 370");
		check(w.look(370, 0, T0 + 6000, true, false) == 0, "look: standing still - nothing");
		w.jumped(T0 + 7000);
		check(w.look(30370, 0, T0 + 9000, false, false) == 0, "look: a jump of her call - not carried");
		w.moved();
		check(w.look(370, 0, T0 + 12000, true, false) == 0, "look: a jump home - not carried");
		check(w.look(770, 0, T0 + 15000, false, false) == 0, "look: an order made her walk 400 (not idle now) - not carried");
		check(w.look(770, 0, T0 + 18000, true, false) == 0, "look: idle again");
		check(w.look(1370, 0, T0 + 51000, false, false) == 0, "look: a fight of 33 s carried her 600 (in combat now) - not carried");
		check(w.look(1370, 0, T0 + 54000, false, true) == 0, "look: dead - nothing");
		check(w.look(41370, 0, T0 + 57000, true, false) == 0, "look: revived in a town after death - not carried");
		check(w.look(71370, 0, T0 + 60000, false, false) == 30000, "corruption: then a GM carries her 30000 - seen");
		check(AiCompanionCall.staysRule(30213, true, 200), "stays: carried while waiting, the owner 200 away - stays with him");
		check(AiCompanionCall.staysRule(370, true, AiCompanion.HEAR_RANGE), "stays: the owner at the edge of hearing (" + AiCompanion.HEAR_RANGE + ")");
		check(!AiCompanionCall.staysRule(370, true, AiCompanion.HEAR_RANGE + 1), "stays: the owner out of hearing - back to the spot");
		check(!AiCompanionCall.staysRule(370, true, -1), "stays: the owner not in the game - back to the spot");
		check(!AiCompanionCall.staysRule(370, false, 200), "stays: not waiting (she follows anyway) - nothing to do");
		check(!AiCompanionCall.staysRule(0, true, 200), "stays: not carried (a fight moved her, the owner near) - back to the spot");

		// 5. A failed call: Claude home to the square, an ordinary companion stays, the place not kept; the line to the owner.
		final AiCompanionCall.Jumps f = new AiCompanionCall.Jumps();
		check(f.failed(true) && !f.loose(), "failed: with a home - home, the place is kept (the square)");
		check(!f.failed(false) && f.loose(), "failed: without a home - stays where she stands, the place not kept");
		check(!AiCompanionCall.keepsNoPlace(new AiCompanionCall.Jumps(), null, null), "keepsNoPlace: the place kept - she is led back to the spot");
		final AiCompanionCall fresh = new AiCompanionCall("Hero", 0, 0, 0, false, AiGoals.Mode.FOLLOW, f);
		check(!f.loose(), "failed: the next call keeps the place again");
		check((fresh.failLine() == null) && !fresh.cannotCome(), "a new call: no failure line yet");
		f.failed(false);
		f.kept();
		check(!f.loose(), "failed: a new order keeps the place again");
		check(AiCompanionWords.failLine(true, AiCompanion.SAY_NO_WAY, false).equals(AiCompanionWords.SAY_FAILED_HOME), "failLine: no way, home - \"" + AiCompanionWords.SAY_FAILED_HOME + "\"");
		check(AiCompanionWords.failLine(true, AiCompanion.SAY_JUMPS_SPENT, false).equals(AiCompanionWords.SAY_FAILED_HOME), "failLine: the jumps spent, home - not \"жду здесь\"");
		final String olympiad = String.format(AiCompanion.SAY_CANNOT_COME, AiCompanion.WHY_OLYMPIAD);
		check(AiCompanionWords.failLine(true, olympiad, true).equals(olympiad + " " + AiCompanionWords.SAY_HOME_AGAIN), "failLine: cannot come, home - the reason and the way home (" + AiCompanionWords.failLine(true, olympiad, true) + ")");
		check(AiCompanionWords.failLine(false, AiCompanion.SAY_NO_WAY, false).equals(AiCompanion.SAY_NO_WAY) && AiCompanionWords.failLine(false, olympiad, true).equals(olympiad), "failLine: without a home - the call's own line");
		check(AiCompanionWords.SAY_FAILED_HOME.contains("площадь Гирана") && AiCompanionWords.SAY_FAILED_HOME.startsWith("Не дошла"), "failLine: the line names the square of Giran");

		// 6. Wired: the call uses the flag only through noJumpWhy; the service runs the look, the failure and the loose place.
		final String callText = Files.readString(src.resolve("AiCompanionCall.java"), StandardCharsets.UTF_8);
		boolean flagWithPlace = callText.contains("isIn7sDungeon()");
		for (String line : callText.split("\\r?\\n"))
		{
			flagWithPlace &= !line.contains("isIn7sDungeon()") || line.contains("noJumpWhy(");
		}
		check(flagWithPlace, "sources: AiCompanionCall reads isIn7sDungeon() only into noJumpWhy (with the place)");
		final String serviceText = Files.readString(src.resolve("AiCompanionService.java"), StandardCharsets.UTF_8);
		for (String wire : List.of("AiCompanionCall.stayWithOwner(", "AiCompanionWords.failLine(", "run.jumps.failed(", "AiCompanionCall.keepsNoPlace(", "AiCompanionCall.home("))
		{
			check(serviceText.contains(wire), "sources: AiCompanionService wires " + wire);
		}
	}

	// ---------------------------------------------------------------- who she obeys, the party (D1, D3)

	static void serviceRules()
	{
		// D1: obeys = the owner, or any live player while no owner is online; never a bot.
		check(AiCompanion.obeysRule(null, false, "Hero", false), "obeys: no owner - a live player yes");
		check(!AiCompanion.obeysRule(null, false, "Orard", true), "obeys: no owner - a bot no");
		check(AiCompanion.obeysRule("Hero", true, "hero", false), "obeys: the owner (any case) yes");
		check(!AiCompanion.obeysRule("Hero", true, "Other", false), "obeys: another player while the owner is online - no");
		check(AiCompanion.obeysRule("Hero", false, "Other", false), "obeys: another player while the owner is offline - yes (as the call takes him)");
		check(!AiCompanion.obeysRule("Hero", false, "Orard", true), "obeys: a bot while the owner is offline - no");
		check(!AiCompanion.obeysRule("Hero", true, "Hero", true), "obeys: a bot named as the owner - no");
		check(!AiCompanion.obeysRule(null, false, null, false), "obeys: nobody - no");
		check(AiCompanion.obeysRule("Hero", false, "Other", false) != AiCompanion.obeysRule("Hero", true, "Other", false), "corruption: the owner online / offline changes the answer");

		// D3 / review 12: the party - without an owner the usual way; another player refused only while the owner is online (as obeysRule).
		check(AiCompanion.partyRule(null, false, "Hero") == 0, "party: no owner - the usual way (0)");
		check(AiCompanion.partyRule("Hero", true, "HERO") == 1, "party: the owner online - accept (1)");
		check(AiCompanion.partyRule("Hero", false, "hero") == 1, "party: the owner (offline flag stale) - accept (1)");
		check(AiCompanion.partyRule("Hero", true, "Other") == -1, "party: another player while the owner is online - refuse (-1)");
		check(AiCompanion.partyRule("Hero", false, "Other") == 0, "party: another player while the owner is offline - the usual way (0)");
		check(AiCompanion.partyRule("Hero", true, null) == -1, "party: no inviter name, the owner online - refuse");
		check(AiCompanion.partyRule(null, true, "Hero") != -1, "corruption: without an owner it is not a refusal");
		check(AiCompanion.partyRule("Hero", true, "Other") != AiCompanion.partyRule("Hero", false, "Other"), "corruption: the owner online / offline changes the answer");
		for (boolean online : new boolean[] { true, false })
		{
			for (String inviter : new String[] { "Hero", "Other" })
			{
				final int rule = AiCompanion.partyRule("Hero", online, inviter);
				check((rule == -1) == !AiCompanion.obeysRule("Hero", online, inviter, false), "party = obeys: owner " + (online ? "online" : "offline") + ", inviter " + inviter + " (" + rule + ")");
			}
		}

		absence();
	}

	// ---------------------------------------------------------------- ADR-0039: the jump without a search (the log of 10.12, 02:42-02:43)

	static void jumpRules(Path src) throws Exception
	{
		final AiCompanionCall.Phase walk = AiCompanionCall.Phase.WALK;
		final AiCompanionCall.Phase jump = AiCompanionCall.Phase.JUMP;
		final AiCompanionCall.Phase done = AiCompanionCall.Phase.DONE;
		final AiCompanionCall.Ground flat = (x, y, z) -> z;
		final AiCompanionCall.Straight open = (x, y, z, tx, ty, tz) -> true;

		// 1. The spots next to the owner: rings 150 / 200 / 100, 8 directions, his back first.
		final List<int[]> near = AiCompanionCall.nearSpots(1000, 2000, 0);
		check(near.size() == 24, "nearSpots: 3 rings x 8 directions = 24 (got " + near.size() + ")");
		final Set<Integer> nearRings = new HashSet<>();
		boolean onNear = true;
		final Set<String> nearUnique = new HashSet<>();
		for (int[] c : near)
		{
			nearRings.add(c[2]);
			onNear &= Math.abs(Math.hypot(c[0] - 1000, c[1] - 2000) - c[2]) <= 1;
			nearUnique.add(c[0] + "," + c[1]);
		}
		check(nearRings.equals(Set.of(150, 200, 100)), "nearSpots: the rings 150, 200, 100");
		check(onNear && (nearUnique.size() == near.size()), "nearSpots: every spot on its ring, none twice");
		check((near.get(0)[0] == 850) && (near.get(0)[1] == 2000) && (near.get(0)[2] == 150) && (near.get(1)[2] == 200) && (near.get(2)[2] == 100) && (near.get(2)[3] == 0) && (near.get(3)[3] == 1), "nearSpots: behind his back (heading 0 faces +x) on 150, 200, 100 - then the sides");
		final int[] nearY = AiCompanionCall.nearSpots(1000, 2000, 16384).get(0);
		check((nearY[0] == 1000) && (nearY[1] == 1850), "nearSpots: heading 16384 faces +y - the first one at -y");
		check((near.get(near.size() - 1)[0] == 1100) && (near.get(near.size() - 1)[1] == 2000), "nearSpots: the last one in front of him on ring 100");
		check(near.get(0)[0] != 1150, "corruption: the first one is not in front of him");

		// 2. nearSpot: the first that fits; the height within 150 of his feet; a straight walk from him; none - his own spot.
		final int[] firstSpot = AiCompanionCall.nearSpot(1000, 2000, -100, 0, flat, open);
		check((firstSpot[0] == 850) && (firstSpot[1] == 2000) && (firstSpot[2] == -100) && (firstSpot[3] == 150) && (firstSpot[4] == 0), "nearSpot: flat and open - behind him on ring 150 (" + Arrays.toString(firstSpot) + ")");
		final int[] behindHigh = AiCompanionCall.nearSpot(1000, 2000, -100, 0, (x, y, z) -> x < 1000 ? z + 151 : z, open);
		check((behindHigh[4] > 0) && (behindHigh[0] >= 1000), "nearSpot: the ground behind 151 higher - a side spot (" + Arrays.toString(behindHigh) + ")");
		final int[] edgeHigh = AiCompanionCall.nearSpot(1000, 2000, -100, 0, (x, y, z) -> z + AiCompanionCall.NEAR_DZ, open);
		check((edgeHigh[4] == 0) && (edgeHigh[2] == (-100 + AiCompanionCall.NEAR_DZ)), "nearSpot: 150 higher (the edge) - taken, its own ground z");
		final int[] belowLow = AiCompanionCall.nearSpot(1000, 2000, -100, 0, (x, y, z) -> z - 151, open);
		check((belowLow[0] == 1000) && (belowLow[1] == 2000) && (belowLow[4] == -1), "nearSpot: every spot 151 lower - his own spot");
		final int[] shortRing = AiCompanionCall.nearSpot(1000, 2000, -100, 0, flat, (x, y, z, tx, ty, tz) -> Math.hypot(tx - x, ty - y) < 120);
		check((shortRing[3] == 100) && (shortRing[4] == 0) && (shortRing[0] == 900), "nearSpot: rings 150 / 200 not walked to straight - ring 100 behind him");
		final int[] own = AiCompanionCall.nearSpot(1000, 2000, -100, 0, flat, (x, y, z, tx, ty, tz) -> false);
		check((own[0] == 1000) && (own[1] == 2000) && (own[2] == -100) && (own[3] == 0) && (own[4] == -1), "nearSpot: nothing walked to - the owner's own spot");
		final List<int[]> asked = new ArrayList<>();
		final int[] hint = { 0 };
		AiCompanionCall.nearSpot(1000, 2000, -100, 0, (x, y, z) -> {
			hint[0] = z;
			return z;
		}, (x, y, z, tx, ty, tz) -> {
			asked.add(new int[] { x, y, z, tx, ty, tz });
			return false;
		});
		boolean fromOwner = asked.size() == 24;
		for (int[] a : asked)
		{
			fromOwner &= (a[0] == 1000) && (a[1] == 2000) && (a[2] == -100) && (Math.hypot(a[3] - 1000, a[4] - 2000) <= 201);
		}
		check(fromOwner && (hint[0] == -100), "nearSpot: the walk is checked from where he stands to each of 24 spots, the ground looked up at his feet");
		check(AiCompanionCall.nearSpot(1000, 2000, -100, 0, flat, (x, y, z, tx, ty, tz) -> false)[4] != firstSpot[4], "corruption: a closed way changes the spot");

		// 3. The log of 10.12: decided at 31 000, then carried next to him by a GM - no jump; he walked away 2017 - a jump next to him.
		check(AiCompanionCall.decide(31000, 0, false, false) == jump, "log: the call from 31 000 - CHECK -> JUMP (no SEARCH)");
		check(AiCompanionCall.jumpStep(80, 10, false) == done, "jumpStep: carried next to him (80) - DONE, no jump");
		check(AiCompanionCall.jumpStep(AiCompanionCall.ARRIVE, AiCompanionCall.NEAR_DZ, false) == done, "jumpStep: the edge (150, dz 150) - DONE");
		check(AiCompanionCall.jumpStep(80, 400, false) == walk, "jumpStep: 80 away but dz 400 - WALK, not DONE");
		check(AiCompanionCall.jumpStep(1200, 0, false) == walk, "jumpStep: carried to 1200 - WALK, no jump");
		check(AiCompanionCall.jumpStep(2000, 0, false) == walk, "jumpStep: 2000 (the walk edge) - WALK");
		check(AiCompanionCall.jumpStep(2017, 0, false) == jump, "jumpStep: he walked away 2017 - jump now");
		check(AiCompanionCall.jumpStep(500, 0, true) == jump, "jumpStep: 500 away, forced (stuck) - jump anyway");
		check(AiCompanionCall.jumpStep(80, 10, true) == done, "jumpStep: forced, but next to him - DONE");
		check(AiCompanionCall.jumpStep(31000, 0, false) == jump, "jumpStep: still 31 000 - jump");
		check(AiCompanionCall.jumpStep(1200, 0, false) != AiCompanionCall.decide(1200, 0, true, false), "corruption: forced changes a walk into a jump");
		// The spot is taken from where he stands at the jump tick: after his move every spot is within 200 of him (the log: 2010 away).
		final int[] moved = AiCompanionCall.nearSpot(31000 + 2017, 5000, -3000, 12000, flat, open);
		check(Math.hypot(moved[0] - (31000 + 2017), moved[1] - 5000) <= 201, "log: the jump spot next to where he is now (" + (int) Math.hypot(moved[0] - (31000 + 2017), moved[1] - 5000) + " from him)");

		// 4. The limiter: the jump of a call to the owner is not counted; a forced one and one back to the waiting spot are.
		check(!AiCompanionCall.limited("Hero", false), "limited: a call to the owner - not counted");
		check(AiCompanionCall.limited("Hero", true), "limited: a forced jump - counted");
		check(AiCompanionCall.limited(null, false), "limited: back to the waiting spot - counted");
		final AiCompanionCall.Jumps lim = new AiCompanionCall.Jumps();
		lim.look(0, 0, T0 - 1000, false, false);
		for (int i = 0; i < 10; i++)
		{
			lim.jumped(T0 + (i * 1000L), false);
		}
		check(lim.mayJump(T0 + 10_000, true) && lim.mayJump(T0 + 10_000), "limiter: 10 jumps to the owner in 10 s - the limit untouched");
		check(lim.look(30000, 0, T0 + 11_000, false, false) == 0, "limiter: a jump to the owner is still her own (the look does not take 30 000 for a carry)");
		check(lim.look(60000, 0, T0 + 14_000, false, false) == 30000, "corruption: the next 30 000 without a jump of her own - a carry");
		final AiCompanionCall.Jumps spent = new AiCompanionCall.Jumps();
		spent.jumped(T0, true);
		spent.jumped(T0 + 1000, true);
		spent.jumped(T0 + 2000, true);
		check(!spent.mayJump(T0 + 3000, true), "limiter: 3 counted jumps in 5 min - the 4th forced / back to the spot refused");
		check(spent.mayJump(T0 + 3000, false), "limiter: the limit spent - a call to the owner still jumps");
		check(lim.mayJump(T0 + 10_000, true) != spent.mayJump(T0 + 3000, true), "corruption: counted jumps do spend the limit");

		// 5. The rules that forbid stay as they were (the Olympiad, a siege, a Seven Signs dungeon; a zone without jumps - only walk).
		check(AiCompanion.WHY_OLYMPIAD.equals(AiCompanionCall.mayCome(true, false, false, false, false)), "forbidden as before: the Olympiad - cannot come");
		check(AiCompanionCall.noJumpWhy(true, false, 0, 0, 0, false, "the goal's") != null, "forbidden as before: a siege - no jumps");
		check(AiCompanionCall.decide(31000, 0, false, true) == walk, "forbidden as before: no jumps there - walk even from 31 000");
		// Review of З2: the same bans right before the jump (banStep - in CHECK and in JUMP): he walked into a ban after CHECK.
		final AiSignsRules.Dungeon dungeon = AiSignsRules.DUNGEONS.get(0);
		check(AiCompanionCall.banStep(null, null) == null, "banStep: nothing in the way - jumps allowed (null)");
		check(AiCompanionCall.banStep(AiCompanionCall.mayCome(true, false, false, false, false), null) == AiCompanionCall.Phase.FAILED, "banStep: he went to the Olympiad after CHECK - FAILED, no jump");
		check(AiCompanionCall.banStep(AiCompanionCall.mayCome(false, true, false, false, false), null) == AiCompanionCall.Phase.FAILED, "banStep: he is in jail - FAILED");
		check(AiCompanionCall.banStep(AiCompanionCall.mayCome(false, false, false, false, true), null) == AiCompanionCall.Phase.FAILED, "banStep: he went into another instance - FAILED");
		check(AiCompanionCall.banStep(null, AiCompanionCall.noJumpWhy(false, true, dungeon.x(), dungeon.y(), dungeon.z(), false, "the goal's")) == walk, "banStep: he went down into a Seven Signs dungeon - WALK, no jump");
		check(AiCompanionCall.banStep(null, AiCompanionCall.noJumpWhy(true, false, 0, 0, 0, false, "the goal's")) == walk, "banStep: he went into a siege zone - WALK");
		check(AiCompanionCall.banStep(null, AiCompanionCall.noJumpWhy(false, false, 0, 0, 0, true, "hers")) == walk, "banStep: she stands in a zone without summons - WALK");
		check(AiCompanionCall.banStep(AiCompanion.WHY_OLYMPIAD, "siege: the goal's") == AiCompanionCall.Phase.FAILED, "banStep: may not come is named first");
		check(AiCompanionCall.banStep(null, AiCompanionCall.noJumpWhy(false, true, 82480, 148600, -3459, false, "the goal's")) == null, "banStep: the dungeon flag stuck in Giran - jumps allowed");
		check(AiCompanionCall.banStep(null, "7s dungeon: the goal's") != AiCompanionCall.banStep(null, null), "corruption: a no-jump reason changes the answer");

		// 6. Sources: no search left; the JUMP tick looks again before the jump, the spot by him now, the limiter by limited; the bans before the choice.
		final String call = Files.readString(src.resolve("AiCompanionCall.java"), StandardCharsets.UTF_8);
		check(noSearch(call), "sources: AiCompanionCall has no search (AiPath, AiTacticsPos, SEARCH)");
		check(!noSearch(call + "\nAiPath.request(1, 2, 3);"), "corruption: AiPath back in the call is caught");
		check(jumpOrder(call), "sources: jump() - the bans (FAILED / WALK), then jumpStep, the limiter, nearSpot from his place now, jumpTo, jumped(now, limited)");
		final String swapped = call.replace("final Phase step = jumpStep(", "final Phase stepLater = null; //").replace("if (!bot.jumpTo(", "final Phase step = jumpStep(dist, dz, _forced);\n\t\tif (!bot.jumpTo(");
		check(!jumpOrder(swapped), "corruption: jumpStep moved after the limiter and the spot is caught");
		check(!jumpOrder(call.replace("_jumps.jumped(now, limited)", "_jumps.jumped(now)")), "corruption: every jump counted is caught");
		final String bansCall = "final Phase banned = bans(bot, me, viewer, target, tx, ty, tz);";
		check(call.contains(bansCall), "sources: jump() calls the bans");
		check(!jumpOrder(call.replace(bansCall, "final Phase banned = null;")), "corruption: jump() without the bans is caught");
		check(!jumpOrder(call.replace(bansCall, "final Phase banned = null;").replace("if (!bot.jumpTo(", bansCall + "\n\t\tif (!bot.jumpTo(")), "corruption: the bans after the spot is chosen (right before jumpTo, too late for WALK) are caught");
		check(!jumpOrder(call.replace("if (banned == Phase.WALK)", "if (banned == null)")), "corruption: no jumps there, yet the jump goes on - caught");
		check(bansFirst(call), "sources: CHECK - the bans (mayCome, noJumpWhy hers and the goal's, banStep) before decide; WALK / RUN jump only without the no-jump flag");
		check(!bansFirst(call.replace("if (!_noJump && (_forceJump", "if ((_forceJump")), "corruption: a jump in a no-jump zone is caught");
		check(!bansFirst(call.replace("if (bans(bot, me, viewer, target, tx, ty, tz) == Phase.FAILED)", "if (false)")), "corruption: CHECK without the bans is caught");
		check(!bansFirst(call.replace("target.isInsideZone(ZoneId.NO_SUMMON_FRIEND), \"the goal's\")", "false, \"the goal's\")")), "corruption: the goal's zone without summons lost from the bans is caught");
	}

	/** The call has no search left: no path tickets, no hidden-spot look, no SEARCH phase. */
	static boolean noSearch(String text)
	{
		return !text.contains("AiPath.") && !text.contains("AiTacticsPos.") && !text.contains("SEARCH");
	}

	/** The body of a method of one-tab indent from its head to its closing brace, or "" . */
	static String body(String text, String head)
	{
		final int at = text.indexOf(head);
		if (at < 0)
		{
			return "";
		}
		final int end = text.indexOf("\n\t}", at);
		return text.substring(at, end < 0 ? text.length() : end);
	}

	/** jump(): the bans (FAILED / WALK - no jump), the distance looked at again, the limiter, the spot next to the owner now, the jump, the count by limited. */
	static boolean jumpOrder(String text)
	{
		final String body = body(text, "private Phase jump(");
		final int bans = body.indexOf("final Phase banned = bans(bot, me, viewer, target, tx, ty, tz);");
		final int failed = body.indexOf("if (banned == Phase.FAILED)");
		final int walks = body.indexOf("if (banned == Phase.WALK)");
		final int step = body.indexOf("jumpStep(dist, dz, _forced)");
		if ((bans <= 0) || (failed < bans) || (walks < failed) || (step < walks))
		{
			return false;
		}
		final int limiter = body.indexOf("_jumps.mayJump(now, limited)");
		// Owner 10.12: from her own "behind" (the owner's heading turned by her place of the fan) - companions jumping together do not share a spot.
		final int own = body.indexOf("final int heading = slotHeading(slotIndex(fan, bot.getName()), fan.size(), target.getHeading());");
		final int spot = own < 0 ? -1 : body.indexOf("nearSpot(tx, ty, tz, heading, AiMove::groundZ, ", own);
		final int reach = body.indexOf("\"direct\".equals(AiMove.reach(");
		final int jumpTo = body.indexOf("bot.jumpTo(");
		final int counted = body.indexOf("_jumps.jumped(now, limited)");
		return (step > 0) && (limiter > step) && (spot > limiter) && (reach > spot) && (jumpTo > reach) && (counted > jumpTo);
	}

	/**
	 * The bans stay: CHECK runs bans() before decide; bans() - mayCome of the goal, noJumpWhy hers, then the goal's (a siege, a dungeon, no
	 * summons), banStep, the failure marked; the jump from WALK / RUN is guarded by the no-jump flag.
	 */
	static boolean bansFirst(String text)
	{
		final int check = text.indexOf("case CHECK:");
		final int bans = text.indexOf("if (bans(bot, me, viewer, target, tx, ty, tz) == Phase.FAILED)", check);
		final int decide = text.indexOf("decide(dist, tz - me.getZ(), _forceJump, _noJump)", check);
		final String b = body(text, "private Phase bans(");
		final int come = b.indexOf("mayCome(target.isInOlympiadMode(), target.isJailed(), target.isInBoat(), target.inObserverMode(), target.getInstanceId() != me.getInstanceId())");
		final int mine = b.indexOf("noJumpWhy(me.isInsideZone(ZoneId.SIEGE), me.isIn7sDungeon(), me.getX(), me.getY(), me.getZ(), me.isInsideZone(ZoneId.NO_SUMMON_FRIEND), \"hers\")");
		final int goal = b.indexOf("noJumpWhy(target.isInsideZone(ZoneId.SIEGE), target.isIn7sDungeon(), tx, ty, tz, target.isInsideZone(ZoneId.NO_SUMMON_FRIEND), \"the goal's\")");
		final int step = b.indexOf("banStep(why, _noJumpWhy)");
		final int marked = b.indexOf("_cannotCome = true;");
		final boolean bansBody = (come > 0) && (mine > come) && (goal > mine) && (step > goal) && (marked > step);
		return (check > 0) && (bans > check) && (decide > bans) && bansBody && text.contains("if (!_noJump && (_forceJump || (decide(dist, tz - me.getZ(), false, false) == Phase.JUMP)))");
	}

	// ---------------------------------------------------------------- the owner's absence (review 1)

	static void absence()
	{
		final AiCompanionCall.Absence.Act none = AiCompanionCall.Absence.Act.NONE;
		final AiCompanionCall.Absence.Act home = AiCompanionCall.Absence.Act.HOME;
		final AiCompanionCall.Absence.Act greet = AiCompanionCall.Absence.Act.GREET;
		final long greetAfter = AiCompanion.GREET_AFTER_MS;

		// Out -> home once; in -> one whisper after 10 s; out again -> home again.
		AiCompanionCall.Absence a = new AiCompanionCall.Absence();
		check(a.step(true, true, T0) == none, "absence: the owner online - nothing");
		check(a.step(true, false, T0 + 1) == home, "absence: the owner left - home");
		check(a.step(true, false, T0 + 2) == home, "absence: home not reached yet - home again");
		a.homed();
		check(a.step(true, false, T0 + 3) == none, "absence: home reached - no second home in the same absence");
		check(a.step(true, true, T0 + 10) == none, "absence: the owner back - no whisper at once");
		check(a.step(true, true, (T0 + 10 + greetAfter) - 1) == none, "absence: 1 ms before 10 s - no whisper");
		check(a.step(true, true, T0 + 10 + greetAfter) == greet, "absence: 10 s back - one whisper");
		check(a.step(true, true, T0 + 20 + greetAfter) == none, "absence: the whisper only once");
		check(a.step(true, false, T0 + (5 * MIN)) == home, "absence: the second exit - home again");

		// The bug of the review: back and called before 10 s - no whisper, and the next exit still goes home.
		a = new AiCompanionCall.Absence();
		check(a.step(true, false, T0) == home, "absence (called): the owner left - home");
		a.homed();
		check(a.step(true, true, T0 + 1_000) == none, "absence (called): back - waits");
		a.called();
		check(a.step(true, true, T0 + 1_000 + greetAfter) == none, "absence (called): called before 10 s - no whisper");
		check(a.step(true, false, T0 + (5 * MIN)) == home, "absence (called): the next exit - home again");

		// Called while the owner was still offline (a new owner): the flag of the old absence does not stay.
		a = new AiCompanionCall.Absence();
		a.step(true, false, T0);
		a.homed();
		a.called();
		check(a.step(true, false, T0 + 1) == home, "absence: a call drops the home of the old absence");

		// No owner: never home, never a whisper.
		a = new AiCompanionCall.Absence();
		check((a.step(false, false, T0) == none) && (a.step(false, false, T0 + greetAfter) == none), "absence: no owner - nothing");

		// Home reached by leaderTick (homed without a step), then back - the whisper is due.
		a = new AiCompanionCall.Absence();
		a.homed();
		a.step(true, true, T0);
		check(a.step(true, true, T0 + greetAfter) == greet, "absence: home by leaderTick, back 10 s - one whisper");

		// Corruption: without homed() the absence goes home every tick (the guard above is homed, not the step).
		a = new AiCompanionCall.Absence();
		a.step(true, false, T0);
		check(a.step(true, false, T0 + 1) != none, "corruption: home not reached - not forgotten");
	}

	// ---------------------------------------------------------------- free = neutral

	static void neutral(Path temp) throws Exception
	{
		final Path f = fresh(temp.resolve("free"));
		Files.writeString(f.resolve(AiCompanionState.FILE_NAME), AiCompanionState.toJson(data(false, entry("Claude", false, "", false, 0, 0, 0, 1))), StandardCharsets.UTF_8);
		at(f);
		check(!AiCompanion.serving("Claude") && !AiCompanion.serving("claude"), "free: not serving");
		check(AiCompanion.is("CLAUDE") && !AiCompanion.is("Orard") && !AiCompanion.is(null), "is: by name, any case");
		check(AiCompanion.owner("Claude") == null, "free: no owner");
		check(!AiCompanion.serving((AiBot) null) && (AiCompanion.owner((AiBot) null) == null) && (AiCompanion.owner((String) null) == null), "free: serving / owner of no bot - no");
		hooksNeutral("free");
		// Corruption: serving with an owner is seen (the checks above would fail on it).
		Files.writeString(f.resolve(AiCompanionState.FILE_NAME), AiCompanionState.toJson(data(false, entry("Claude", true, "Hero", true, 0, 0, 0, 1), entry("Orard", true, "Hero", false, 0, 0, 0, 1))), StandardCharsets.UTF_8);
		AiCompanion.forgetLoaded();
		check(AiCompanionState.entry("Claude").serving() && "Hero".equals(AiCompanion.owner("Claude")), "corruption: serving Hero is seen");
		// Review 11: by name only a bot of the module - no bot in the manager (a live player named Claude) is not her.
		check(AiCompanion.bot() == null, "no companion bot in the harness manager");
		check(!AiCompanion.serving("Claude"), "serving(name): serving, but no bot of hers - no");
		check(!AiCompanion.serving("Orard"), "serving(name): an ordinary companion's record, but no such bot in the manager - no");
		check(!AiCompanion.serving("Belvin"), "serving: a bot without a record never");
		AiCompanion.waitHere(null);
		check(AiCompanionState.entry("Claude").waitX() == 0, "waitHere without a bot - nothing written");
		hooksNeutral("serving, no bot / no player");
	}

	static void hooksNeutral(String when)
	{
		check(AiCompanion.obeys(null, "Hero") && AiCompanion.obeys(null, "Other"), when + ": obeys - yes");
		check(!AiCompanion.onChat(null, ChatType.GENERAL, null, "валар моргулис"), when + ": onChat - not handled");
		check(!AiCompanion.onOrder(null, null, "свободна"), when + ": onOrder - not handled");
		check(!AiCompanion.tick(null, null), when + ": tick - not hers");
		check(!AiCompanion.leaderTick(null, null, null), when + ": leaderTick - not handled");
		check(!AiCompanion.takesCall(null, null), when + ": takesCall - not handled");
		check(!AiCompanion.unstuck(null, "test"), when + ": unstuck - the usual way");
		check(AiCompanion.partyAnswer(null, null) == 0, when + ": partyAnswer - the usual way");
		check(AiCompanion.restMode(null) == AiGoals.Mode.STAY, when + ": restMode without a bot - STAY");
		boolean threw = false;
		try
		{
			AiCompanion.onCommand(null);
			AiCompanion.onOwnerLevel(null, 10);
		}
		catch (RuntimeException e)
		{
			threw = true;
		}
		check(!threw, when + ": onCommand / onOwnerLevel - nothing happens");
	}

	// ---------------------------------------------------------------- ADR-0037 wave B3a: the right to powers, the release by name

	static void powersRight()
	{
		check(AiCompanion.powersRule(true, true, "Hero", "hero", true, false), "powersRule: mode on, serving, the owner (any case), online, live - yes");
		check(!AiCompanion.powersRule(false, true, "Hero", "Hero", true, false), "powersRule: mode off - no");
		check(!AiCompanion.powersRule(true, false, "Hero", "Hero", true, false), "powersRule: not serving - no");
		check(!AiCompanion.powersRule(true, true, "Hero", "Other", true, false), "powersRule: another speaker - no");
		check(!AiCompanion.powersRule(true, true, "Hero", "Hero", false, false), "powersRule: the owner not in the game - no");
		check(!AiCompanion.powersRule(true, true, "Hero", "Hero", true, true), "powersRule: the speaker is a bot - no");
		check(!AiCompanion.powersRule(true, true, null, "Hero", true, false) && !AiCompanion.powersRule(true, true, "Hero", null, true, false), "powersRule: no owner / no speaker - no");
		AiCompanion.setPowers(false, "test");
		check(!AiCompanion.powersFor(null, "Hero"), "powersFor: mode off - no");
		AiCompanion.setPowers(true, "test");
		check(!AiCompanion.powersFor(null, "Hero"), "powersFor: mode on, no bot - no");
		AiCompanion.setPowers(false, "test");
		check(!AiCompanion.release("Claude", "test") && !AiCompanion.release(null, "test") && !AiCompanion.release("Nobody", "test"), "release by name: no such bot in the manager - false, nothing released");

		// Review 09.12, P4: an order relayed by a power opens no powers to the bot that hears it (pure rule on its own clock). ADR-0038: the
		// register lives in AiCompanionState (memory only), the facade keeps relay / relayed / RELAY_MS.
		final Map<String, Long> marks = new java.util.HashMap<>();
		AiCompanionState.relayMark(marks, "Orard", "  Бей Его  ", T0);
		check(AiCompanionState.relayedRule(marks, "Orard", "бей его", T0), "relay: the relayed text (trimmed, any case) -> no powers");
		check(AiCompanionState.relayedRule(marks, "orard", "БЕЙ ЕГО", T0 + AiCompanion.RELAY_MS), "relay: the bot in any case, exactly 5 min later -> still no powers");
		check(!AiCompanionState.relayedRule(marks, "Orard", "бей его", T0 + AiCompanion.RELAY_MS + 1), "relay: 5 min + 1 ms later -> powers again");
		check(!AiCompanionState.relayedRule(marks, "Orard", "бей того", T0), "relay: another text -> powers");
		check(!AiCompanionState.relayedRule(marks, "Bunny", "бей его", T0), "relay: another bot -> powers");
		check((AiCompanion.RELAY_MS == 5 * MIN) && (AiCompanionState.RELAY_MS == AiCompanion.RELAY_MS), "relay: the mark lasts 5 minutes (the facade's and the state's number)");
		AiCompanionState.relayMark(marks, "Bunny", "стой", T0 + AiCompanion.RELAY_MS + 1);
		check((marks.size() == 1) && AiCompanionState.relayedRule(marks, "Bunny", "стой", T0 + AiCompanion.RELAY_MS + 1), "relay: a new mark drops the marks older than 5 min (" + marks.size() + ")");
		check(!AiCompanionState.relayedRule(new java.util.HashMap<>(), "Orard", "бей его", T0), "relay corruption: nothing marked -> powers");
		AiCompanion.relay("Orard", "за мной");
		check(AiCompanion.relayed("ORARD", " За мной ") && !AiCompanion.relayed("Orard", "за ним") && !AiCompanion.relayed("Claude", "за мной"), "relay: the facade marks now (the same bot and text only)");
		check(AiCompanionState.relayed("orard", "за мной"), "relay: the facade's mark is the state's register");
		final String before = AiCompanionState.toJson(AiCompanionState.data());
		AiCompanion.relay("Orard", "бей");
		check(AiCompanionState.toJson(AiCompanionState.data()).equals(before) && !before.contains("бей"), "relay: the register is not written to companion.json (the format unchanged)");
		AiCompanion.forgetLoaded();
		check(!AiCompanion.relayed("Orard", "за мной"), "relay: forgotten as after a restart");
		AiCompanion.setPowers(true, "test");
		check(!AiCompanion.powersFor(null, "Hero", "x"), "powersFor(bot, speaker, text): no bot - no");
		AiCompanion.setPowers(false, "test");
	}

	// ---------------------------------------------------------------- who calls the companion files

	static List<String> foreign(String text)
	{
		final List<String> out = new ArrayList<>();
		final Matcher m = USE.matcher(text);
		while (m.find())
		{
			if (INNER.matcher(m.group()).find() || (!HOOKS.contains(m.group(1)) && !API.contains(m.group(1))))
			{
				out.add(m.group());
			}
		}
		return out;
	}

	/** The names of the state and the service in a text (only the facade files may have them). */
	static List<String> inner(String text)
	{
		final List<String> out = new ArrayList<>();
		final Matcher m = INNER.matcher(text);
		while (m.find())
		{
			out.add(m.group());
		}
		return out;
	}

	/** The text names the words of the family ({@code AiCompanionWords.}). */
	static boolean words(String text)
	{
		return Pattern.compile("\\bAiCompanionWords\\.").matcher(text).find();
	}

	/** {@code AiCompanion.Phrase} is the facade's own nested type (not moved away with the words). */
	static boolean phraseTypeKept()
	{
		return AiCompanion.Phrase.class.getEnclosingClass() == AiCompanion.class;
	}

	/** The text of the first {@code if (...)} line after {@code signature} (the guard of a method). */
	static String firstGuard(String text, String signature)
	{
		final int at = text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final Matcher m = Pattern.compile("\\bif \\(([^\\r\\n]*)").matcher(text);
		return m.find(at) ? m.group(1) : "";
	}

	static void sources(Path src) throws Exception
	{
		int files = 0;
		int uses = 0;
		final List<String> wrong = new ArrayList<>();
		final List<String> innerOut = new ArrayList<>();
		final Set<String> usedAll = new TreeSet<>();
		final Map<String, Set<String>> usedIn = new java.util.HashMap<>();
		try (DirectoryStream<Path> all = Files.newDirectoryStream(src, "*.java"))
		{
			for (Path f : all)
			{
				final String name = f.getFileName().toString();
				if (!FACADE_FILES.contains(name))
				{
					for (String w : inner(Files.readString(f, StandardCharsets.UTF_8)))
					{
						innerOut.add(name + ": " + w);
					}
				}
				if (OWN_FILES.contains(name))
				{
					continue;
				}
				final String text = Files.readString(f, StandardCharsets.UTF_8);
				files++;
				final Matcher m = USE.matcher(text);
				while (m.find())
				{
					uses++;
					usedAll.add(m.group(1));
					usedIn.computeIfAbsent(f.getFileName().toString(), k -> new TreeSet<>()).add(m.group(1));
				}
				for (String w : foreign(text))
				{
					wrong.add(f.getFileName() + ": " + w);
				}
			}
		}
		check(files > 100, "sources: the module read (" + files + " files)");
		check(wrong.isEmpty(), "sources: " + uses + " use(s) of the companion files outside them, all hooks" + (wrong.isEmpty() ? "" : " - NOT hooks: " + wrong));
		final Set<String> unused = new TreeSet<>(HOOKS);
		unused.removeAll(usedAll);
		check(unused.isEmpty(), "sources: every hook is wired somewhere" + (unused.isEmpty() ? "" : " - not wired: " + unused));
		for (Map.Entry<String, Set<String>> e : new java.util.TreeMap<>(WIRED).entrySet())
		{
			final Set<String> missing = new TreeSet<>(e.getValue());
			missing.removeAll(usedIn.getOrDefault(e.getKey(), Set.of()));
			check(missing.isEmpty(), "sources: " + e.getKey() + " wires " + e.getValue().size() + " hook name(s)" + (missing.isEmpty() ? "" : " - missing: " + missing));
		}
		// Corruption: AiGoals without its COME hook - the same count as above finds it missing.
		final Set<String> goalsUsed = new TreeSet<>(usedIn.getOrDefault("AiGoals.java", Set.of()));
		goalsUsed.remove("takesCall");
		final Set<String> lost = new TreeSet<>(WIRED.get("AiGoals.java"));
		lost.removeAll(goalsUsed);
		check(lost.equals(Set.of("takesCall")), "corruption: a hook lost from its file is caught (" + lost + ")");
		check(foreign("if (AiCompanion.serving(bot)) { AiCompanion.tick(bot, me); }\r\nAiCompanionBody.ensure(n, true, 1, 2, home);").isEmpty(), "sources: hooks pass (CRLF)");
		check(foreign("x = AiCompanion.secretThing();").size() == 1, "corruption: a foreign name is caught");
		check(foreign("String.format(AiCompanion.SAY_SERVING_OTHER, AiCompanion.owner())").isEmpty(), "sources: the refusal line of another owner passes");
		check(foreign("AiCompanion.SAY_NO_WAY + AiCompanion.dbg(b, x)").size() == 2, "corruption: other lines and the debug of the companion are caught");
		check(foreign("AiCompanionCall.WALK_MAX + AiCompanionBody.levelTo(b, p, 3)").size() == 2, "corruption: inner names of the call / body are caught");
		check(foreign("MyAiCompanion.x(); AiCompanionX.y();").isEmpty(), "sources: other classes with a similar name are not counted");

		// ADR-0037: the state and the service are named only by the three facade files (not by AiCompanionCall / AiCompanionBody either).
		check(innerOut.isEmpty(), "sources: AiCompanionState / AiCompanionService named only inside the facade" + (innerOut.isEmpty() ? "" : " - also in: " + innerOut));
		check(foreign("AiCompanionState.take(n, o, a); AiCompanionService.tick(b, p);").size() == 2, "corruption: the state / service called outside is caught");
		check(inner("AiCompanionState.Entry e = x; final AiCompanionService s;").size() == 2, "corruption: the state / service as a type outside is caught");
		check(foreign("AiCompanion.cloudFor(n, s) && AiCompanion.powers()").isEmpty(), "sources: the API of the next waves passes");
		// ADR-0037 wave B3a: the words of the family - named by nobody outside it; every file of the family within the limit.
		final List<String> wordsOut = new ArrayList<>();
		try (DirectoryStream<Path> all = Files.newDirectoryStream(src, "*.java"))
		{
			for (Path f : all)
			{
				if (!OWN_FILES.contains(f.getFileName().toString()) && words(Files.readString(f, StandardCharsets.UTF_8)))
				{
					wordsOut.add(f.getFileName().toString());
				}
			}
		}
		check(wordsOut.isEmpty(), "sources: no AiCompanionWords outside the family" + (wordsOut.isEmpty() ? "" : " - in: " + wordsOut));
		check(words("final String s = AiCompanionWords.SAY_BUSY;") && !words("AiCompanion.phrase(t); MyAiCompanionWordsX y;"), "corruption: AiCompanionWords. outside is caught, other names are not");
		check(foreign("AiCompanionWords.phrase(t, n)").size() == 1, "corruption: the words called outside count as foreign");
		for (String own : new TreeSet<>(OWN_FILES))
		{
			if (!Files.exists(src.resolve(own)))
			{
				System.out.println("note " + own + " is not on disk yet - its length is not checked");
				continue;
			}
			final int lines = Files.readAllLines(src.resolve(own), StandardCharsets.UTF_8).size();
			check(lines <= FILE_LIMIT, "sources: " + own + " has " + lines + " lines (limit " + FILE_LIMIT + ")");
		}
		check(phraseTypeKept(), "sources: the type AiCompanion.Phrase stays in the facade (AiPuppet, AiConsole, harnesses use it)");
		// ADR-0038: the ready lines of the temper - after the code answer of the taking, before the release forgets the temper; not Claude's.
		final String facade = Files.readString(src.resolve("AiCompanion.java"), StandardCharsets.UTF_8);
		final int answer = facade.indexOf("reply(me, sender, type, serveAnswer(text));");
		final int hello = facade.indexOf("temperLine(bot, true)");
		check((answer > 0) && (hello > answer) && (facade.indexOf("AiCompanionService.startCall(", answer) > hello), "sources: the temper's serve line comes after the code answer of the taking");
		final int rel = facade.indexOf("private static void release(");
		final int bye = facade.indexOf("temperLine(bot, false)", rel);
		final int freed = facade.indexOf("AiCompanionService.free(bot);", rel);
		check((rel > 0) && (bye > rel) && (freed > bye), "sources: the temper's bye line is taken before the release forgets the temper");
		final int tl = facade.indexOf("private static String temperLine(");
		check((tl > 0) && facade.substring(tl, facade.indexOf("\n\t}", tl)).contains("is(bot.getName())"), "sources: Claude has no temper lines");
		final String state = Files.readString(src.resolve("AiCompanionState.java"), StandardCharsets.UTF_8);
		final int sr = state.indexOf("static void release(String name)");
		check((sr > 0) && state.substring(sr, state.indexOf("\n\t}", sr)).contains("AiTemper.forget(name, was.owner())"), "sources: every release (phrase, page, owner gone) forgets the temper in AiCompanionState.release");
		// The free level and profession are Claude's only: the first guard of levelTo and grantProfession names gifted.
		final String levelGuard = firstGuard(Files.readString(src.resolve("AiCompanionBody.java"), StandardCharsets.UTF_8), "static boolean levelTo(");
		check(levelGuard.contains("AiCompanion.gifted("), "AiCompanionBody.levelTo: the first guard is gifted (" + levelGuard.trim() + ")");
		final String profGuard = firstGuard(Files.readString(src.resolve("AiReflex.java"), StandardCharsets.UTF_8), "boolean grantProfession()");
		check(profGuard.contains("AiCompanion.gifted("), "AiReflex.grantProfession: the first guard is gifted (" + profGuard.trim() + ")");
		check(!firstGuard("static boolean levelTo(AiBot b)\r\n{\r\n\tif (!AiCompanion.serving(b))", "static boolean levelTo(").contains("gifted"), "corruption: a guard by serving is caught (CRLF)");
	}
}
