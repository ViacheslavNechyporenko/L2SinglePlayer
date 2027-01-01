package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * ADR-0089 (owner report and quizzes 20.12) harness, no game: the assist mode (the words of the switch, the rule about a player in the
 * leader's target, the verdict), the names of a chat line (Cyrillic, case endings, one wrong letter), the gathering of a clan raid
 * (6 minutes, from 7 of 9, the preparation window, the request of a live player), the walk kept by AiClanDuty.travel, the situational
 * emergency skills, the kit of the companion on the real knowledge base (the grade of the owner's level, the state, the guards), her
 * record at a release and a wipe, and the wiring by the text of the sources with spoils.
 * <p>
 * Run by {@code tools\run1220_test\run.ps1}: {@code Run1220Test <project> <copy of src\aibots>}; the working folder holds
 * {@code data\aibots\kb} (a copy of kb\*.json).
 */
public class Run1220Test
{
	static int ok;
	static int bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	static String read(Path file) throws Exception
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The text of a method: from its signature to the first line "\t}" after it. */
	static String block(String source, String signature)
	{
		final int a = source.indexOf(signature);
		if (a < 0)
		{
			return "";
		}
		final int b = source.indexOf("\n\t}\n", a);
		return b < 0 ? source.substring(a) : source.substring(a, b);
	}

	public static void main(String[] args) throws Exception
	{
		final Path project = Path.of(args.length > 0 ? args[0] : ".");
		final Path src = Path.of(args.length > 1 ? args[1] : project.resolve("src").resolve("aibots").toString());
		try
		{
			assistWords();
			assistRules();
			names();
			raidGather();
			travelKeep();
			AiData.loadKb();
			situational();
			kitRules();
			kitItems(Path.of(args.length > 2 ? args[2] : project.resolve("server").resolve("game").resolve("data").resolve("stats").resolve("items").toString()));
			companionRecord(Path.of("companion_files"));
			wiring(src);
			spoils(src);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			bad++;
		}
		System.out.println(bad == 0 ? "RUN 1220 TEST ALL OK (" + ok + ")" : "RUN 1220 TEST FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	// ---------------------------------------------------------------- the assist mode: the words

	static void word(String text, AiAssist.Word expected, String... names)
	{
		final AiAssist.Word got = AiAssist.word(text, List.of(names));
		check(got == expected, "assist word \"" + text + "\" -> " + expected + (got == expected ? "" : " (got " + got + ")"));
	}

	static void assistWords()
	{
		final AiAssist.Word on = AiAssist.Word.ON;
		final AiAssist.Word off = AiAssist.Word.OFF;
		final AiAssist.Word soft = AiAssist.Word.OFF_SOFT;
		final AiAssist.Word none = AiAssist.Word.NONE;
		// The owner's four words (quiz 20.12): «ассист», «по цели», «по моему указанию», «бей».
		word("ассист", on);
		word("Ассист!", on);
		word("по цели", on);
		word("По моему указанию.", on);
		word("бей", on);
		word("бейте", on);
		word("бей его", on);
		word("бей мою цель", on);
		word("ассист по моей цели", on);
		word("Все ассист", on);
		word("ребята, по цели", on);
		word("assist", on);
		word("assist me", on);
		word("bey", on);
		word("po celi", on);
		word("Haldir, ассист", on, "Haldir", "Talara");
		word("Халдир бей", on, "Haldir", "Talara");
		word("бей, Haldir", on, "Haldir");
		word("Клод, по цели", on, "Claude");
		// Not the switch: a named target, the speaker himself, a question, plain talk.
		word("бей Гоблина", none);
		word("бей меня", none);
		word("бей Talara", none, "Haldir");
		word("ассист нужен?", none);
		word("бей?", none);
		word("привет всем", none);
		word("я видел как он бьет по цели очень быстро сегодня утром", none);
		word("", none);
		word(null, none);
		// Off in full and the plain stop.
		word("не бей", off);
		word("Не бейте!", off);
		word("ассист офф", off);
		word("стоп ассист", off);
		word("без ассиста", off);
		word("не трогай его", off);
		word("no assist", off);
		word("assist off", off);
		word("ne bei", off);
		word("Haldir, не бей", off, "Haldir");
		word("стоп", soft);
		word("Хватит.", soft);
		word("отбой", soft);
		word("stop", soft);
		word("все стоп", soft);
		word("стоп, я сказал, хватит уже бегать туда", none);
	}

	static void assistRules()
	{
		final AiAssist.Act strike = AiAssist.Act.STRIKE;
		check(AiAssist.playerAct(true, true, null, false) == strike, "assist: one event (TvT) - the own side is struck too");
		check(AiAssist.playerAct(false, true, Boolean.TRUE, false) == AiAssist.Act.REFUSE_OWN, "assist: the own side is refused even with a 'yes' verdict");
		check(AiAssist.playerAct(false, true, null, false) == AiAssist.Act.REFUSE_OWN, "assist: the own side (party, clan, alliance) - refused");
		check(AiAssist.playerAct(false, false, null, false) == AiAssist.Act.ASK, "assist: a stranger, no verdict - the model is asked");
		check(AiAssist.playerAct(false, false, null, true) == AiAssist.Act.WAIT, "assist: a stranger, the model is asked now - wait, no strike");
		check(AiAssist.playerAct(false, false, Boolean.TRUE, false) == strike, "assist: a stranger, the verdict 'yes' - strike");
		check(AiAssist.playerAct(false, false, Boolean.FALSE, true) == AiAssist.Act.REFUSE, "assist: a stranger, the verdict 'no' - refused");
		check(AiAssist.fallback(true, false, false, false), "assist by the code: a war foe - yes");
		check(AiAssist.fallback(false, true, false, false), "assist by the code: a red one - yes");
		check(AiAssist.fallback(false, false, true, false), "assist by the code: he hits the leader or the bot - yes");
		check(!AiAssist.fallback(false, false, false, false), "assist by the code: a peaceful stranger - no");
		check(!AiAssist.fallback(true, true, true, true), "assist by the code: a friend - no, whatever else");
		check(AiAssist.verdict(null, true) && !AiAssist.verdict(null, false), "assist verdict: no answer of the model - the code's");
		check(AiAssist.verdict(Map.of("attack", Boolean.TRUE, "say", "бью"), false), "assist verdict: the model's 'attack: true' over the code's 'no'");
		check(!AiAssist.verdict(Map.of("attack", Boolean.FALSE, "say", "не стану"), true), "assist verdict: the model's 'attack: false' over the code's 'yes'");
		check(!AiAssist.verdict(Map.of("say", "хм"), false) && AiAssist.verdict(Map.of("say", "хм"), true), "assist verdict: an answer without 'attack' - the code's");
		final String facts = AiAssist.facts("Admin", "К нему ты относишься хорошо.", "Liaril", 21, "Elven Knight", "ShieldsOfWillow", "белый", "Она тебе друг.", false, false, 20, 100);
		check(facts.contains("Admin") && facts.contains("Liaril") && facts.contains("ShieldsOfWillow") && facts.contains("attack") && facts.contains("Война твоего клана с её кланом: нет"), "assist: the facts of the question name the leader, the target, its clan and the war");
		// The mode in memory: on for one leader, off by null.
		check(AiAssist.set("Haldir", "Admin") && AiAssist.on("haldir", "ADMIN") && !AiAssist.on("Haldir", "Other"), "assist mode: on for the leader who said it, any case; not for another");
		check(!AiAssist.set("Haldir", "admin"), "assist mode: said twice - no change");
		check(AiAssist.set("Haldir", null) && !AiAssist.on("Haldir", "Admin") && !AiAssist.set("Haldir", null), "assist mode: off, and off twice - no change");
		check((AiAssist.MAX_WORDS == 6) && (AiAssist.VERDICT_MS == 120_000L) && "ASSIST".equals(AiAssist.WHAT), "assist: the numbers (6 words, a verdict holds 2 min, the question ASSIST)");
	}

	// ---------------------------------------------------------------- the names of a chat line

	static void names()
	{
		final List<String> squad = List.of("Maranne", "Liaril", "Trerik", "Berira", "Talara", "Haldir", "Wilrik");
		final Function<String, String> id = n -> n;
		// The owner's lines of 20.12 nobody answered.
		check(AiNameMatch.named("Haldr можно с вами на РБ? Дайте пати", squad, id, true).equals(List.of("Haldir")), "names: \"Haldr\" (a letter missing) names Haldir");
		check(AiNameMatch.named("Берира, привет", squad, id, true).equals(List.of("Berira")), "names: «Берира» names Berira");
		check(AiNameMatch.named("Талара, можно с вами?", squad, id, true).equals(List.of("Talara")), "names: «Талара» names Talara");
		check(AiNameMatch.named("скажи Таларе, что я тут", squad, id, true).equals(List.of("Talara")), "names: «Таларе» (a case ending) names Talara");
		check(AiNameMatch.named("иду за Халдиром", squad, id, true).equals(List.of("Haldir")), "names: «Халдиром» names Haldir");
		check(AiNameMatch.named("Haldir and Talara, hi", squad, id, true).equals(List.of("Talara", "Haldir")), "names: two exact names - both, in the order of the list");
		check(AiNameMatch.named("Haldir, Талара тут?", squad, id, true).equals(List.of("Haldir")), "names: an exact name wins over one by sound");
		check(AiNameMatch.named("привет всем, как дела", squad, id, true).isEmpty(), "names: plain words name nobody");
		check(AiNameMatch.named("можно с вами на рб, дайте пати", squad, id, true).isEmpty(), "names: the request itself names nobody");
		check(AiNameMatch.named("", squad, id, true).isEmpty() && AiNameMatch.named("Haldir", List.<String> of(), id, true).isEmpty(), "names: an empty line, nobody to hear");
		check(AiNameMatch.mentions("Халдир, ты где", "Haldir", false) && !AiNameMatch.mentions("Haldr ты где", "Haldir", false), "names: without 'typo' a sound matches, a wrong letter does not");
		check(AiNameMatch.mentions("Haldr ты где", "Haldir", true), "names: with 'typo' one letter off matches");
		check(!AiNameMatch.close("Hald", "Haldir", true) && !AiNameMatch.close("Baldir", "Haldir", true), "names: two letters off or another first letter - not the name");
		check(!AiNameMatch.close("Alex", "Alexa", true) || AiNameMatch.TYPO_MIN == 5, "names: the limit of a typo is a name of 5+ letters");
		check(!AiNameMatch.close("да", "Daa", true) && !AiNameMatch.close("ok", "Oka", true), "names: a short word names nobody by its sound");
		check(AiNameMatch.exact("alexander went", "Alexander") && !AiNameMatch.exact("alexander went", "Alex"), "names: exact - a whole word only");
		check(AiNameMatch.sound("Берира").equals(AiNameMatch.sound("Berira")) && AiNameMatch.sound("Wilrik").equals(AiNameMatch.sound("Вилрик")), "names: the sound of Cyrillic and Latin is one");
		check(AiNameMatch.oneOff("haldr", "haldir") && AiNameMatch.oneOff("haldir", "haldri") && AiNameMatch.oneOff("haldir", "haldar") && !AiNameMatch.oneOff("haldir", "haldir") && !AiNameMatch.oneOff("hadr", "haldir"), "names: one off - a letter missing, swapped, wrong; not the same word, not two");
		check(AiNameMatch.words("Haldr, можно с вами на РБ?").equals(List.of("Haldr", "можно", "с", "вами", "на", "РБ")), "names: the words of a line");
	}

	// ---------------------------------------------------------------- the gathering of a clan raid

	static void raidGather()
	{
		final long min = 60_000L;
		final AiRaidGather.Go wait = AiRaidGather.Go.WAIT;
		final AiRaidGather.Go go = AiRaidGather.Go.GO;
		final AiRaidGather.Go fail = AiRaidGather.Go.FAIL;
		check((AiRaidGather.GATHER_MS == (6 * min)) && (AiRaidGather.ABSENT_PER_SQUAD == 2) && (AiRaidGather.PREP_MS == (3 * min)) && (AiRaidGather.REFILL_MS == (2 * min)), "raid: the numbers of the quiz (6 min, 2 absent a squad, 3 min of purchases, 2 min of refill)");
		check((AiRaidGather.need(9, 1) == 7) && (AiRaidGather.need(18, 2) == 14) && (AiRaidGather.need(2, 1) == 2) && (AiRaidGather.need(5, 0) == 5) && (AiRaidGather.need(6, 1) == 6), "raid: from 7 of 9, 14 of 18; ADR-1007 (owner quiz 30.12): 6 at least, a smaller raid - all of it");
		check(AiRaidGather.rule(9, 9, 1, 30_000L, false, false, true, true) == go, "raid: everybody at the rally - goes at once");
		check(AiRaidGather.rule(8, 9, 1, 5 * min, false, false, true, true) == wait, "raid: 8 of 9 at 5 min - waits");
		check(AiRaidGather.rule(8, 9, 1, 6 * min, false, false, true, true) == wait, "raid: 8 of 9 at exactly 6 min - the last look of the wait");
		check(AiRaidGather.rule(8, 9, 1, (6 * min) + 1, false, false, true, true) == go, "raid: 8 of 9 after 6 min - goes without the absent");
		check(AiRaidGather.rule(7, 9, 1, (6 * min) + 1, false, false, true, true) == go, "raid: 7 of 9 after 6 min - goes");
		check((AiRaidGather.rule(6, 9, 1, (6 * min) + 1, false, false, true, true) == wait) && (AiRaidGather.rule(6, 9, 1, (15 * min) + 1, false, false, true, true) == fail), "raid: 6 of 9 after 6 min - waits on (ADR-1007, owner quiz 30.12), called off after 15 min");
		check(AiRaidGather.rule(8, 9, 1, (6 * min) + 1, false, false, false, true) == fail, "raid: no tank at the rally - called off");
		check(AiRaidGather.rule(8, 9, 1, (6 * min) + 1, false, false, true, false) == fail, "raid: no healer at the rally - called off");
		check(AiRaidGather.rule(0, 0, 1, 0, false, false, true, true) == fail, "raid: nobody in it - called off");
		check(AiRaidGather.rule(9, 9, 1, 2 * min, true, false, true, true) == wait, "raid: an epic waits for its hour even when everybody came");
		check(AiRaidGather.rule(8, 9, 1, 2 * min, true, true, true, true) == go, "raid: an epic at its hour - goes from 7 of 9");
		check(AiRaidGather.rule(8, 9, 1, (30 * min) + 1, true, false, true, true) == go, "raid: an epic 30 min late - goes");
		check(AiRaidGather.rule(8, 9, 1, 19 * min, false, false, true, true) != wait, "spoil guard: the old 20 minutes of waiting are gone");
		check(AiRaidGather.failWhy(6, 9, 1, true, true).contains("6 из 9") && AiRaidGather.failWhy(8, 9, 1, false, true).contains("танка") && AiRaidGather.failWhy(8, 9, 1, true, false).contains("целителя"), "raid: why it was called off, in words");
		check(AiRaidGather.prepTime(0) && AiRaidGather.prepTime((3 * min) - 1) && !AiRaidGather.prepTime(3 * min), "raid: purchases only in the first 3 minutes, then straight to the rally");
		for (String line : List.of("Haldr можно с вами на РБ? Дайте пати", "можно с вами?", "дайте пати", "Кинь пати плз", "возьмите меня", "invite me", "can i join?", "mozhno s vami", "pt pls"))
		{
			check(AiRaidGather.joinAsk(line), "raid: \"" + line + "\" asks to come along");
		}
		for (String line : List.of("привет", "где тут пати ищут", "я с вамильоном", "как дела у вас", "нужна пати на катакомбы?"))
		{
			check(!AiRaidGather.joinAsk(line), "raid: \"" + line + "\" is not a request");
		}
		check(AiRaidGather.raidWord("можно с вами на РБ?") && AiRaidGather.raidWord("идёте на босса") && AiRaidGather.raidWord("raid?") && !AiRaidGather.raidWord("можно с вами?") && !AiRaidGather.raidWord("рбк"), "raid: the line speaks of a raid («рб», «босс», raid) by a whole word");
		check(AiRaidGather.levelRefusal(20, 21, "Tiger Hornet", 4) == null, "raid: a player of the boss's level fits");
		check((AiRaidGather.levelRefusal(26, 21, "Tiger Hornet", 4) != null) && AiRaidGather.levelRefusal(26, 21, "Tiger Hornet", 4).contains("проклинает"), "raid: above the curse gap - refused in words");
		check((AiRaidGather.levelRefusal(10, 21, "Tiger Hornet", 4) != null) && (AiRaidGather.levelRefusal(11, 21, "Tiger Hornet", 4) == null), "raid: more than 10 levels below - refused");
	}

	// ---------------------------------------------------------------- the walk kept by AiClanDuty.travel

	static void travelKeep()
	{
		final long t0 = 1_000_000_000L;
		final long hold = AiClanDuty.WALK_HOLD_MS;
		final AiClanDuty.Walk w = new AiClanDuty.Walk(100, 200, -300, t0, 20_000);
		check((hold == 90_000L) && (AiClanDuty.WALK_GAIN == 1500), "travel: the numbers (a walk is held 90 s, renewed when 1 500 closer)");
		check(AiClanDuty.keep(null, 100, 200, -300, 20_000, t0) == AiClanDuty.Keep.PLAN, "travel: no walk kept - plan");
		check(AiClanDuty.keep(w, 100, 200, -300, 19_900, t0 + 15_000L) == AiClanDuty.Keep.WALK, "travel: the same point 15 s later - keeps walking (no flip to the gatekeeper)");
		check(AiClanDuty.keep(w, 100, 200, -300, 19_900, t0 + hold - 1) == AiClanDuty.Keep.WALK, "travel: the last moment of the hold - keeps walking");
		check(AiClanDuty.keep(w, 101, 200, -300, 19_900, t0 + 15_000L) == AiClanDuty.Keep.PLAN, "travel: another point - plan");
		check(AiClanDuty.keep(w, 100, 200, -300, 18_400, t0 + hold) == AiClanDuty.Keep.RENEW, "travel: the hold is over, 1 600 closer - the walk goes on");
		check(AiClanDuty.keep(w, 100, 200, -300, 18_600, t0 + hold) == AiClanDuty.Keep.PLAN, "travel: the hold is over, only 1 400 closer - plan anew");
		check(AiClanDuty.keep(w, 100, 200, -300, 10_000, t0 + (2 * hold)) == AiClanDuty.Keep.PLAN, "travel: a hold that ended long ago is another journey's - plan");
	}

	// ---------------------------------------------------------------- the situational emergency skills

	static void situational()
	{
		AiTacticsPlan.load();
		check(AiTacticsPlan.situational(110), "tactics: Ultimate Defense (110) is situational - no autoplay auto buff");
		check(AiTacticsPlan.situational(111), "tactics: Ultimate Evasion (111) is situational");
		check(!AiTacticsPlan.situational(1204) && !AiTacticsPlan.situational(0), "tactics: Wind Walk and no skill are not");
	}

	// ---------------------------------------------------------------- the kit of the companion

	static void kitRules()
	{
		final AiCompanionKit.Step wait = AiCompanionKit.Step.WAIT;
		final AiCompanionKit.Step fresh = AiCompanionKit.Step.NEW;
		check(AiCompanionKit.step(-1, 1, 0, true) == fresh, "kit: none yet, the grade wearable - dressed");
		check(AiCompanionKit.step(-1, 1, 0, false) == wait, "kit: none yet, her level below the grade - waits for the level");
		check(AiCompanionKit.step(1, 2, 0, true) == fresh, "kit: the owner grew into the next grade - a new kit");
		check(AiCompanionKit.step(1, 2, 0, false) == AiCompanionKit.Step.KEEP, "kit: the next grade not wearable yet - the old kit stays");
		check(AiCompanionKit.step(1, 2, 1, false) == AiCompanionKit.Step.REFILL, "kit: the next grade not wearable, a piece gone - given again");
		check(AiCompanionKit.step(3, 1, 0, true) == AiCompanionKit.Step.KEEP, "kit: an owner of a lower grade - never down");
		check(AiCompanionKit.step(2, 2, 0, true) == AiCompanionKit.Step.KEEP, "kit: the same grade, all pieces - nothing");
		check(AiCompanionKit.step(2, 2, 2, true) == AiCompanionKit.Step.REFILL, "kit: the same grade, pieces gone - given again");
		check((AiCompanionKit.topUp(0, 500, 2000) == 2000) && (AiCompanionKit.topUp(499, 500, 2000) == 1501) && (AiCompanionKit.topUp(500, 500, 2000) == 0) && (AiCompanionKit.topUp(5000, 500, 2000) == 0), "kit: a supply is topped up to the full below the low mark only");
		check((AiCompanionKit.SHOTS == 2000) && (AiCompanionKit.SHOTS_LOW == 500) && (AiCompanionKit.POTIONS == 50) && (AiCompanionKit.POTIONS_LOW == 15), "kit: the numbers of the supplies");
		// The grade of the owner's level (quiz 20.12: 20+ D, 40+ C, 52+ B, 61+ A, 76+ S).
		check((AiBrain.gradeForLevel(1) == 0) && (AiBrain.gradeForLevel(19) == 0) && (AiBrain.gradeForLevel(20) == 1) && (AiBrain.gradeForLevel(40) == 2) && (AiBrain.gradeForLevel(52) == 3) && (AiBrain.gradeForLevel(61) == 4) && (AiBrain.gradeForLevel(76) == 5), "kit: the grade of a level - D from 20, C 40, B 52, A 61, S 76");
		// The state text.
		final AiCompanionKit.State s = new AiCompanionKit.State(2, List.of(new AiCompanionKit.Piece(356, 268500001), new AiCompanionKit.Piece(2414, 268500002)));
		final String raw = AiCompanionKit.encode(s);
		check(raw.equals("2:356@268500001,2414@268500002") && !raw.contains(";") && !raw.contains("="), "kit: the state text (no ';' and no '=' - the career map)");
		check(AiCompanionKit.decode(raw).equals(s), "kit: the state read back");
		check(AiCompanionKit.encode(AiCompanionKit.State.NONE).isEmpty() && AiCompanionKit.decode("").none() && AiCompanionKit.decode(null).none(), "kit: no kit - an empty text");
		check(AiCompanionKit.decode("x:1@2").none() && AiCompanionKit.decode("9:1@2").none() && AiCompanionKit.decode("2:1@x").none(), "kit: a broken text - no kit");
		check(AiCompanionKit.decode("3:").equals(new AiCompanionKit.State(3, List.of())), "kit: a grade without pieces is read");
		// The guards.
		final int shotD = AiBrain.shotOf(false, 1);
		check(AiCompanionKit.kept(s, 356, 268500001) && !AiCompanionKit.kept(s, 356, 268500099), "kit guard: a piece by its object; another copy of the item is not of the kit");
		check(AiCompanionKit.kept(s, 2414, 0) && !AiCompanionKit.kept(s, 57, 0), "kit guard: asked by the item id alone - a piece's item; adena is not");
		check(AiCompanionKit.kept(s, shotD, 0) && AiCompanionKit.kept(s, AiBrain.potionFor(45), 77) && AiCompanionKit.kept(s, AiBrain.arrowFor(2), 0), "kit guard: the shots, the HP potions and the arrows are kept");
		check(!AiCompanionKit.kept(AiCompanionKit.State.NONE, 356, 268500001) && !AiCompanionKit.kept(AiCompanionKit.State.NONE, shotD, 0) && !AiCompanionKit.kept(null, shotD, 0), "kit guard: without a kit nothing is kept");
		check(AiCompanionKit.supplyIds().containsAll(AiSupply.HP_POTIONS) && AiCompanionKit.supplyIds().contains(AiBrain.shotOf(true, 5)) && !AiCompanionKit.supplyIds().contains(57), "kit: the supplies - every HP potion and every grade of shots; no adena");
		check(AiCompanionKit.keeps(null, 356, 0) == false && AiCompanionKit.objects(null).isEmpty(), "kit guard: nobody's player - nothing (no bot, no game)");
	}

	/** The items of the datapack an ordinary player cannot hold: not tradable or not destroyable (as AiCompanionKit.real reads the core's table). */
	static Set<Integer> unreal(Path itemsDir) throws Exception
	{
		final Set<Integer> out = new HashSet<>();
		final java.util.regex.Pattern item = java.util.regex.Pattern.compile("<item id=\"(\\d+)\"[^>]*>(.*?)</item>", java.util.regex.Pattern.DOTALL);
		final java.util.regex.Pattern no = java.util.regex.Pattern.compile("name=\"is_(?:tradable|destroyable)\" val=\"false\"");
		int files = 0;
		int items = 0;
		if (Files.isDirectory(itemsDir))
		{
			try (java.util.stream.Stream<Path> all = Files.list(itemsDir))
			{
				for (Path f : all.filter(x -> x.toString().endsWith(".xml")).toList())
				{
					files++;
					final java.util.regex.Matcher m = item.matcher(read(f));
					while (m.find())
					{
						items++;
						if (no.matcher(m.group(2)).find())
						{
							out.add(Integer.parseInt(m.group(1)));
						}
					}
				}
			}
		}
		check((files > 50) && (items > 5000) && !out.isEmpty(), "kit: the item table of the datapack is read (" + files + " files, " + items + " items, " + out.size() + " not for a player's hands) - " + itemsDir);
		return out;
	}

	static void kitItems(Path itemsDir) throws Exception
	{
		final Set<Integer> unreal = unreal(itemsDir);
		final java.util.function.IntPredicate real = id -> !unreal.contains(id);
		// Temple Knight on the Elven Fighter branch (AiBotManager.ensureCompanion): the chain as AiSocial.gearChain gives it.
		final AiBrain.Profile tank = AiBrain.profile(List.of(20, 19, 18));
		check((tank != null) && "TANK".equals(tank.role()) && tank.shield(), "kit: Temple Knight is a TANK with a shield (the class table)");
		final int[] levels =
		{
			10,
			20,
			40,
			52,
			61,
			76
		};
		final String[] grades =
		{
			"No",
			"D",
			"C",
			"B",
			"A",
			"S"
		};
		Set<Integer> before = Set.of();
		for (int grade = 0; grade <= 5; grade++)
		{
			final List<Integer> items = AiCompanionKit.items(tank, grade, levels[grade], real);
			final Map<String, Integer> slots = new java.util.HashMap<>();
			boolean known = true;
			boolean ofGrade = true;
			for (int id : items)
			{
				final AiData.Gear g = AiData.getGear(id);
				known &= g != null;
				if (g != null)
				{
					slots.merge(g.slot(), 1, Integer::sum);
					ofGrade &= g.grade() == grade;
				}
			}
			check(!items.isEmpty() && known, "kit " + grades[grade] + ": " + items.size() + " pieces, every one a gear item of the knowledge base");
			check(ofGrade, "kit " + grades[grade] + ": every piece is of the grade");
			check((slots.getOrDefault("weapon", 0) == 1) && (slots.getOrDefault("shield", 0) == 1) && (slots.getOrDefault("chest", 0) == 1), "kit " + grades[grade] + ": one weapon, one shield, one body");
			check((slots.getOrDefault("neck", 0) == 1) && (slots.getOrDefault("ear", 0) == 2) && (slots.getOrDefault("finger", 0) == 2), "kit " + grades[grade] + ": a necklace, two earrings, two rings");
			check((slots.getOrDefault("head", 0) == 1) && (slots.getOrDefault("gloves", 0) == 1) && (slots.getOrDefault("feet", 0) == 1), "kit " + grades[grade] + ": a helmet, gloves and boots (the set's, else the best of the grade)");
			boolean fullBody = false;
			for (int id : items)
			{
				final AiData.Gear g = AiData.getGear(id);
				fullBody |= g.slot().equals("chest") && g.full();
			}
			check(slots.getOrDefault("legs", 0) == (fullBody ? 0 : 1), "kit " + grades[grade] + ": legs under a body that is not a full one, none under a full body");
			boolean epic = false;
			long score = 0;
			for (int id : items)
			{
				epic |= AiGearGift.EPIC.contains(id);
				score += AiBrain.score(AiData.getGear(id), tank, levels[grade]) > 0 ? 1 : 0;
			}
			check(!epic, "kit " + grades[grade] + ": no epic jewel");
			check(score == items.size(), "kit " + grades[grade] + ": every piece is wearable by her class at the level " + levels[grade]);
			final Set<Integer> now = new HashSet<>(items);
			check(java.util.Collections.disjoint(now, before), "kit " + grades[grade] + ": nothing of the grade before");
			before = now;
			check(AiCompanionKit.items(tank, grade, levels[grade], real).equals(items), "kit " + grades[grade] + ": the same list twice (no chance in it)");
			boolean held = true;
			for (int id : items)
			{
				held &= real.test(id);
			}
			check(held, "kit " + grades[grade] + ": every piece is an item a player can hold (tradable, destroyable in the datapack)");
		}
		// The class table ranks by numbers: its first No grade sword and shield of a tank are copies no player holds (owner's kit 20.12).
		final List<Integer> noGrade = AiCompanionKit.items(tank, 0, 10, real);
		check(!noGrade.contains(4219) && !noGrade.contains(1330) && noGrade.contains(68), "kit No: Falchion, not the quest copy 4219 nor the NPC shield 1330 the table names first");
		final List<Integer> blind = AiCompanionKit.items(tank, 0, 10, id -> true);
		check(blind.contains(4219) && blind.contains(1330), "spoil: without the item table the kit takes the copies (4219, 1330)");
		check(unreal.contains(4219) && unreal.contains(1330) && !unreal.contains(68) && !unreal.contains(356), "kit: the datapack marks the copies, not the real pieces");
		// Every role of the class table, every grade: a kit of real pieces its class wears.
		final Map<String, AiBrain.Profile> roles = new java.util.TreeMap<>();
		for (int classId = 0; classId <= 118; classId++)
		{
			final AiBrain.Profile p = AiBrain.profile(List.of(classId));
			if ((p != null) && (p.role() != null) && !p.role().isEmpty()) // A class the table gives no role has no plan - and no kit.
			{
				roles.putIfAbsent(p.role(), p);
			}
		}
		check(roles.size() >= 10, "kit: the roles of the class table (" + roles.keySet() + ")");
		for (Map.Entry<String, AiBrain.Profile> e : roles.entrySet())
		{
			final StringBuilder wrong = new StringBuilder();
			for (int grade = 0; grade <= 5; grade++)
			{
				final List<Integer> items = AiCompanionKit.items(e.getValue(), grade, levels[grade], real);
				int weapons = 0;
				for (int id : items)
				{
					final AiData.Gear g = AiData.getGear(id);
					weapons += (g != null) && g.slot().equals("weapon") ? 1 : 0;
					if ((g == null) || !real.test(id) || (AiBrain.score(g, e.getValue(), levels[grade]) <= 0))
					{
						wrong.append(' ').append(grades[grade]).append(':').append(id);
					}
				}
				if ((weapons != 1) || (items.size() < 8))
				{
					wrong.append(' ').append(grades[grade]).append(": ").append(weapons).append(" weapon(s), ").append(items.size()).append(" piece(s)");
				}
			}
			check(wrong.length() == 0, "kit of the role " + e.getKey() + ", six grades: one weapon, real pieces its class wears" + wrong);
		}
		check(AiCompanionKit.items(null, 2, 40, real).isEmpty() && AiCompanionKit.items(new AiBrain.Profile(List.of("SWORD1H"), "HEAVY", true, false), 2, 40, real).isEmpty(), "kit: no profile or no role - no kit");
		final AiBrain.Profile mage = AiBrain.profile(List.of(12, 11, 10));
		final List<Integer> robe = AiCompanionKit.items(mage, 2, 40, real);
		boolean shield = false;
		for (int id : robe)
		{
			shield |= "shield".equals(AiData.getGear(id).slot());
		}
		check(!robe.isEmpty() && !shield, "kit: a role without a shield gets none (Sorcerer, C)");
	}

	// ---------------------------------------------------------------- her record: a release, an older file, a wipe

	static void companionRecord(Path temp) throws Exception
	{
		Files.createDirectories(temp);
		AiCompanionState.dir = temp;
		final Path file = temp.resolve(AiCompanionState.FILE_NAME);
		Files.deleteIfExists(file);
		AiCompanion.forgetLoaded();
		final AiCompanionState.Entry d = AiCompanionState.claudeDefault();
		check(d.serving() && d.owner().isEmpty() && d.waiting() && (d.waitX() == AiTrip.SQUARE_X) && (d.waitY() == AiTrip.SQUARE_Y), "record: by default she waits on the square of Giran, serving, without an owner");
		check(AiCompanionState.take("Claude", "Hero", n -> true) == AiCompanionState.Take.OK, "record: taken by Hero");
		AiCompanionState.change("Claude", e -> new AiCompanionState.Entry(e.name(), true, e.owner(), false, 1, 2, 3, 0));
		check("Hero".equals(AiCompanion.owner("Claude")) && !AiCompanionState.entry("Claude").waiting(), "record: on service with Hero, following");
		AiCompanionState.release("Claude");
		AiCompanionState.Entry e = AiCompanionState.entry("Claude");
		check(e.serving() && e.owner().isEmpty() && e.waiting() && (e.waitX() == AiTrip.SQUARE_X) && (e.waitY() == AiTrip.SQUARE_Y) && (e.waitZ() == AiTrip.SQUARE_Z), "record: released - no owner, waiting on the square again (not an ordinary bot)");
		check(AiCompanion.owner("Claude") == null, "record: released - nobody's");
		AiCompanion.forgetLoaded();
		e = AiCompanionState.entry("Claude");
		check(e.serving() && e.owner().isEmpty() && e.waiting(), "record: the release is in the file");
		// An older file: she lived free.
		Files.writeString(file, "{\"format\": 2, \"cloud\": true, \"companions\": [{\"name\": \"Claude\", \"serving\": false, \"owner\": \"\", \"wait\": false, \"waitX\": 5, \"waitY\": 6, \"waitZ\": 7, \"changed\": 9}]}", StandardCharsets.UTF_8);
		AiCompanion.forgetLoaded();
		check(!AiCompanionState.entry("Claude").serving(), "record: an older file - she lived free");
		check(AiCompanionState.park(), "record: parked at the start");
		e = AiCompanionState.entry("Claude");
		check(e.serving() && e.waiting() && (e.waitX() == AiTrip.SQUARE_X) && AiCompanionState.cloud(), "record: parked - serving, on the square; the cloud flag is kept");
		check(!AiCompanionState.park(), "record: parked once - the second call changes nothing");
		// The wipe: her record as at the first start, the others gone.
		check(AiCompanionState.take("Claude", "Hero", n -> true) == AiCompanionState.Take.OK, "record: taken again");
		check(AiCompanionState.take("Orard", "Hero", n -> true) == AiCompanionState.Take.OK, "record: an ordinary bot serves too");
		AiCompanionState.wiped();
		check((AiCompanionState.entries().size() == 1) && (AiCompanion.owner("Claude") == null) && AiCompanionState.entry("Claude").waiting() && (AiCompanionState.entry("Orard") == null) && AiCompanionState.cloud(), "record: the wipe - only she, no owner, on the square; the cloud flag is kept");
		AiCompanion.forgetLoaded();
		check((AiCompanionState.entries().size() == 1) && (AiCompanion.owner("Claude") == null), "record: the wipe is in the file");
		Files.deleteIfExists(file);
		AiCompanion.forgetLoaded();
	}

	// ---------------------------------------------------------------- the wiring, by the text of the sources

	static final List<String[]> WIRES = new ArrayList<>();

	static void wire(String file, String needle, String what)
	{
		WIRES.add(new String[]
		{
			file,
			needle,
			what
		});
	}

	static
	{
		// The assist mode.
		wire("AiHunt.java", "final Creature led = AiAssist.monster(me, leader);", "AiHunt.assistPick: the leader's target only through AiAssist.monster");
		wire("AiBot.java", "AiAssist.monster(player, leader) instanceof Creature target", "AiBot.findThreat: the leader's monster only through AiAssist.monster");
		wire("AiGoals.java", "if (AiAssist.strike(_bot, me, leader))", "AiGoals: the ASSIST tick asks AiAssist.strike");
		wire("AiAct.java", "final String refusal = AiAssist.refusal(me, other);", "AiAct.attack: an order against a player asks AiAssist.refusal");
		wire("AiBotManager.java", "if (AiAssist.heard(sender, type, target, text))", "AiBotManager.heard: the words of the switch are heard by AiAssist");
		wire("AiBot.java", "final String assist = AiAssist.promptLine(this);", "AiBot.stateForPrompt: the mode is in the bot's state");
		// The names.
		wire("AiBotManager.java", "final List<AiBot> byName = AiNameMatch.named(text, listeners, AiBot::getName, true);", "AiBotManager.heard: names by sound and with one wrong letter");
		// The raid.
		wire("AiRaid.java", "switch (AiRaidGather.rule(here, full, called, r.squads.size(), now - r.phaseAt, e != null, (e != null) && (now >= e.startAt), tank, healer))", "AiRaid: the gathering goes by AiRaidGather.rule");
		wire("AiRaid.java", "AiRaidGather.tick(r, clan, now);", "AiRaid: the gathering prunes, refills and parties every look");
		wire("AiRaid.java", "final boolean prepTime = AiRaidGather.prepTime(System.currentTimeMillis() - r.phaseAt);", "AiRaid.botTick: purchases only in the preparation window");
		wire("AiRaid.java", "AiRevive.prepStop(bot);", "AiRaid.botTick: after the window the errand is dropped");
		wire("AiRaid.java", "AiRaidGather.drop(r, bot.getName(), \"нет дороги к месту сбора\");", "AiRaid.botTick: no road - out of the count");
		wire("AiBotManager.java", "if ((bot != null) && !isBot(requestor) && AiRaid.liveInvite(bot, requestor))", "AiBotManager.onPartyInvite: a raid bot joins no party of a live player");
		wire("AiBotManager.java", "if (!party && AiRaid.liveAsk(named, listeners, sender, text))", "AiBotManager.heard: «дайте пати» near a raid squad");
		wire("AiBotManager.java", "AiRaid.liveAsk(List.of(_bots.get(target.getName().toLowerCase())), List.of(), sender, text)", "AiBotManager.heard: the same request by a whisper");
		wire("AiBot.java", "final String raid = AiRaid.promptLine(this);", "AiBot.stateForPrompt: the raid is in the bot's state");
		// Ultimate Defense.
		wire("AiReflex.java", "!AiTacticsPlan.situational(skill.getId())", "AiReflex.lastingSelfBuff: a situational skill is no auto buff");
		wire("AiTacticsPlan.java", "case \"pvp\" -> (enemy instanceof Player) || ((enemy != null) && enemy.isRaid() && AiBot.onMe(enemy, me));", "AiTacticsPlan: Ultimate Defense under a player or a raid boss that hits the bot");
		// The companion.
		wire("AiCompanionService.java", "AiCompanionKit.serve(bot, me, boss);", "AiCompanionService.tick: the kit after the level");
		wire("AiCompanionService.java", "run.homePending = claude;", "AiCompanionService.free: released, she goes home");
		wire("AiCompanionService.java", "bot.getGoals().setMode(claude ? AiGoals.Mode.STAY : AiGoals.Mode.HUNT, null);", "AiCompanionService.free: she waits, an ordinary bot hunts");
		wire("AiCompanionState.java", "change(name, e -> claudeDefault());", "AiCompanionState.release: her record back to the default");
		wire("AiCompanionBody.java", "AiCompanion.park();", "AiCompanionBody.ensure: free of an older world - parked");
		wire("AiBotManager.java", "AiCompanion.onWipe();", "AiBotManager.wipe: her kit, run and record forgotten");
		wire("AiBotManager.java", "_bots.clear();", "AiBotManager.wipe: every bot leaves, she too");
		wire("AiBotManager.java", "if (!AiCompanion.is(n) && retired.add(n.toLowerCase()))", "AiBotManager.wipe: her name is not retired");
		wire("AiBotManager.java", "!f.getFileName().toString().equalsIgnoreCase(AiCompanion.NAME + \".json\")", "AiBotManager.wipe: her memory file is not archived");
		wire("AiSocial.java", "if (AiCompanion.keeps(donor, itemId))", "AiSocial.giveItem: a thing of the kit is not traded away");
		wire("AiSocial.java", "if (AiCompanion.keeps(bot, itemId))", "AiSocial.sellTrade: a thing of the kit is not sold to a player");
		wire("AiSocial.java", "final java.util.Set<Integer> kit = AiCompanion.kitObjects(player);", "AiSocial.sortBag: the pieces of the kit are known");
		wire("AiSocial.java", "if (kit.contains(item.getObjectId()))", "AiSocial.sortBag: a piece of the kit is kept");
		wire("AiClanCore.java", "if (AiCompanion.keeps(p, item))", "AiClanCore.putItem: a thing of the kit never goes into a clan warehouse");
		wire("AiPkDrop.java", "if (AiCompanion.keeps(victim, i))", "AiPkDrop.scan: a thing of the kit does not stay on the ground");
	}

	static void wiring(Path src) throws Exception
	{
		final Map<String, String> text = new java.util.HashMap<>();
		for (String[] w : WIRES)
		{
			if (!text.containsKey(w[0]))
			{
				text.put(w[0], read(src.resolve(w[0])));
			}
			check(text.get(w[0]).contains(w[1]), "wiring: " + w[2]);
		}
		final String social = read(src.resolve("AiSocial.java"));
		int guards = 0;
		for (int i = social.indexOf("AiCompanion.keeps(player, item)"); i >= 0; i = social.indexOf("AiCompanion.keeps(player, item)", i + 1))
		{
			guards++;
		}
		// ADR-0101: the fifth - crystallizeOwn (a gnome bot breaks its own piece without the Supply Crafter); the sixth - keptFromBreak
		// (review 23.12: every crystallizing path asks it - crystallizeOwn for its own pieces, crystallizeFor for the client's).
		check(guards == 6, "wiring: AiSocial asks the kit guard in crystallize, crystallizeOwn, keptFromBreak, sellToNpc, deposit and depositCount (" + guards + " of 6)");
		check(block(social, "static synchronized CraftResult crystallizeOwn(Player player, int objectId)").contains("AiCompanion.keeps(player, item)"), "wiring: crystallizeOwn has the kit guard (ADR-0101)");
		check(block(social, "static boolean keptFromBreak(Player player, Item item)").contains("AiCompanion.keeps(player, item)") && block(social, "static synchronized int crystallizeFor(").contains("keptFromBreak(client, item)"), "wiring: keptFromBreak has the kit guard, crystallizeFor asks it for the client's piece (review 23.12)");
		check(block(social, "public static int sellToNpc(Player player, Item item, WorldObject npc)").contains("AiCompanion.keeps(player, item)") && block(social, "public static int depositCount(Player player, Item item, int count, Npc keeper)").contains("AiCompanion.keeps(player, item)") && block(social, "public static int deposit(Player player, List<Item> items, Npc keeper)").contains("AiCompanion.keeps(player, item)") && block(social, "public static synchronized CraftResult crystallize(Player player, int objectId, WorldObject npc)").contains("AiCompanion.keeps(player, item)"), "wiring: each of the four methods has its guard");
		// The order of the hooks.
		final String manager = read(src.resolve("AiBotManager.java"));
		final String heard = manager.substring(Math.max(0, manager.indexOf("if (AiAssist.heard(sender, type, target, text))") - 400));
		check((manager.indexOf("if (AiAssist.heard(sender, type, target, text))") > 0) && (heard.indexOf("AiAssist.heard(") < heard.indexOf("AiCompanion.onChat(")), "wiring: the assist words are heard before the companion's phrases («бей» is the switch)");
		final String invite = manager.substring(manager.indexOf("AiRaid.liveInvite(bot, requestor)"));
		check(invite.indexOf("AiCompanion.partyAnswer(bot, requestor)") > 0, "wiring: the raid answers a live player's invitation before the usual answer");
		final String wipe = manager.substring(manager.indexOf("public synchronized List<String> wipe()"));
		check((wipe.indexOf("AiCompanion.onWipe();") > 0) && (wipe.indexOf("AiCompanion.onWipe();") < wipe.indexOf("bot.despawn();")), "wiring: the wipe forgets her kit before she leaves the world (the memory file is saved after)");
		check(wipe.indexOf("ensureCompanion()") > wipe.indexOf("AiClanCore.dissolveEmpty(chars.keySet())"), "wiring: the wipe brings her back after the empty clans are dissolved");
		check(!wipe.substring(0, wipe.indexOf("ensureCompanion()")).contains("companionKept") && !wipe.contains("// Companion: she stays"), "wiring: the wipe keeps her no more");
		final String act = read(src.resolve("AiAct.java"));
		final String attack = act.substring(act.indexOf("final String refusal = AiAssist.refusal(me, other);"));
		check(attack.indexOf("onForcedAttack") > 0, "wiring: AiAct.attack asks the refusal before the forced attack");
		final String goals = read(src.resolve("AiGoals.java"));
		final String assist = goals.substring(goals.indexOf("if (AiAssist.strike(_bot, me, leader))"));
		check(assist.indexOf("_bot.findThreat(leader)") > 0, "wiring: AiGoals asks AiAssist.strike before the threat of the leader");
		final String service = read(src.resolve("AiCompanionService.java"));
		check(service.indexOf("AiCompanionBody.levelTo(bot, me, Math.max(boss.getLevel(), me.getLevel()));") < service.indexOf("AiCompanionKit.serve(bot, me, boss);"), "wiring: the level first, then the kit");
		check(!service.contains("SAY_GEAR_ASK") && !read(src.resolve("AiCompanionWords.java")).contains("SAY_GEAR_ASK") && !read(src.resolve("AiCompanionState.java")).contains("gearAskDue"), "wiring: she asks her owner for gear no more");
		final String kit = read(src.resolve("AiCompanionKit.java"));
		check(kit.contains("if (!AiCompanion.gifted(bot) ||") && kit.contains("AiSocial.handsLocked(me)") && kit.contains("me.isInCombat()"), "wiring: the kit is hers on service only, not in a fight, not with a cursed weapon");
		check(!kit.contains("addAdena") && !kit.contains("ADENA") && !kit.contains("equipItem(") && !kit.contains("unEquipItem") && !kit.contains("useEquippableItem"), "wiring: the kit gives no adena and wears nothing itself (AiSocial.equipBest does)");
		check(kit.contains("bot.equipBestNow();"), "wiring: the kit is put on by the bot's own rule");
		// Only the facade is named outside the family.
		int outside = 0;
		final StringBuilder who = new StringBuilder();
		try (java.util.stream.Stream<Path> files = Files.list(src))
		{
			for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList())
			{
				final String name = f.getFileName().toString();
				if (!name.startsWith("AiCompanion") && read(f).contains("AiCompanionKit."))
				{
					outside++;
					who.append(' ').append(name);
				}
			}
		}
		check(outside == 0, "wiring: outside the companion's family the kit is asked only through AiCompanion" + who);
	}

	// ---------------------------------------------------------------- spoils: a damaged copy of a source must be caught

	static void spoils(Path src) throws Exception
	{
		final String[][] spoils =
		{
			{"AiHunt.java", "final Creature led = AiAssist.monster(me, leader);", "final Creature led = leader.getTarget() instanceof Creature c ? c : null;"},
			{"AiGoals.java", "if (AiAssist.strike(_bot, me, leader))", "if (false)"},
			{"AiAct.java", "final String refusal = AiAssist.refusal(me, other);", "final String refusal = null;"},
			{"AiReflex.java", " && !AiTacticsPlan.situational(skill.getId())", ""},
			{"AiCompanionState.java", "change(name, e -> claudeDefault());", "change(name, e -> new Entry(e.name(), false, \"\", e.waiting(), e.waitX(), e.waitY(), e.waitZ(), 0));"},
			{"AiSocial.java", "if (AiCompanion.keeps(donor, itemId))", "if (false)"},
			{"AiPkDrop.java", "if (AiCompanion.keeps(victim, i))", "if (false)"},
			{"AiClanCore.java", "if (AiCompanion.keeps(p, item))", "if (false)"},
			{"AiBotManager.java", "if ((bot != null) && !isBot(requestor) && AiRaid.liveInvite(bot, requestor))", "if (false)"},
			{"AiBotManager.java", "AiCompanion.onWipe();", ""},
			{"AiCompanionService.java", "AiCompanionKit.serve(bot, me, boss);", ""},
		};
		for (String[] s : spoils)
		{
			final String text = read(src.resolve(s[0]));
			final String spoiled = text.replace(s[1], s[2]);
			boolean caught = false;
			for (String[] w : WIRES)
			{
				caught |= w[0].equals(s[0]) && text.contains(w[1]) && !spoiled.contains(w[1]);
			}
			check(!spoiled.equals(text) && caught, "spoil: " + s[0] + " without \"" + (s[1].length() > 60 ? s[1].substring(0, 60) + "..." : s[1].trim()) + "\" is caught");
		}
	}
}
