package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Animated NPCs (ADR-0037, section 9; ADR-0038, section 5) harness:
 * <ul>
 * <li>(a) the pure part {@link AiPuppetTalk}: the commands by word roots (Cyrillic, translit, English, not commands, "не"), the names by
 * consonants, the limit per owner, whom a puppet never hits (the owner's side, a live player) and whose hit it answers, the ready lines
 * by kind, the status JSON; ADR-0038 - the new words (go away, help on / off, guard, all around) and translit, the acts of the model
 * ({@link AiPuppetActs}: the schema, the parse, the refusal of an epic - a third of the rolls, never "home"), the prompt with the temper,
 * the rules of help and of the target, the choice of a skill ({@link AiPuppetSkills#choose}), the map of the epic doubles, the limit with
 * an epic;</li>
 * <li>(b) the guard of the core version by its text: every method the brains of {@link AiPuppetBrain} override is declared in the parent
 * with the same signature; the places where the core goes round the AI are counted - a changed number means the core was updated;</li>
 * <li>(c) the text of the family: {@code @Override} on every override, no {@code disableCoreAI}, the epic boss among the refusals, the
 * release safe from a failed stop (try / finally), the facts of a hit gathered and the foe dropped once it is not a stranger, outside
 * AiPuppet*.java nobody names the inner files of the family, each file of the family within 800 lines; ADR-0038 - the chat reads the
 * commands from the line as said and gives the model the Cyrillic one, the acts through the checks of the sides, the epic double vanishes,
 * the skills only on a stranger, never mass or suicide ones;</li>
 * <li>(d) ADR-0039 - "hit with a skill" and "hit the area" of the owner's word: {@link PuppetStrikeTest}.</li>
 * </ul>
 * No live NPC: the execution is checked only in the game. Run by {@code tools\puppet_test\run.ps1}:
 * {@code PuppetTest <src\aibots> <core java\org\l2jmobius\gameserver>}.
 */
public class PuppetTest
{
	static int ok;
	static int bad;

	static final String CORE_HINT = " - the core was updated, read AiPuppet again (its brains, the watch, the release)";

	// The places where the core moves a mob past its AI (counted 09.12 on the core of the build, commit a4c31517).
	static final int CASTS_IN_ATTACKABLE = 4; // ((AttackableAI) getAI()) in entity\actor\Attackable.java
	static final int RETURN_HOME_IN_AI = 2; // returnHome( in ai\*.java (AttackableAI, SiegeGuardAI)
	static final int RETURN_HOME_IN_BOSS_ZONE = 2; // returnHome( in entity\zone\type\BossZone.java
	static final int SPAWN_TELEPORTS_ATTACKABLE_AI = 3; // teleToLocation(... spawn ...) in ai\AttackableAI.java
	static final int SPAWN_TELEPORTS_WORLD_REGION = 1; // in entity\WorldRegion.java (switchAI(false))
	static final int SPAWN_TELEPORTS_CREATURE = 1; // in entity\actor\Creature.java (a fall by Z in a move)

	static final Pattern DECL = Pattern.compile("(?m)^\\s*(public|protected)\\s+(?:synchronized\\s+)?(?:final\\s+)?(\\w+)\\s+(\\w+)\\s*\\(([^)]*)\\)");
	static final Pattern SPAWN_TELEPORT = Pattern.compile("(?m)^.*teleToLocation\\([^;\\r\\n]*[sS]pawn.*$");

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

	/** A fact of the core the module relies on: the hint to read AiPuppet again only when it is gone. */
	static void coreCheck(boolean c, String what)
	{
		check(c, what + (c ? "" : CORE_HINT));
	}

	public static void main(String[] args) throws Exception
	{
		final Path src = Path.of(args.length > 0 ? args[0] : "src/aibots");
		final Path core = Path.of(args.length > 1 ? args[1] : "L2J_Mobius/L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver");

		commands();
		names();
		limits();
		sides();
		lines();
		model();
		status();
		acts();
		help();
		skills();
		epics(src);
		final String puppet = read(src.resolve("AiPuppet.java"));
		final String brain = read(src.resolve("AiPuppetBrain.java"));
		brains(brain, core);
		coreCounts(core);
		text(puppet, brain, read(src.resolve("AiPuppetTalk.java")));
		text0038(src, core);
		realEpics(src);
		family(src);
		PuppetStrikeTest.run(src, core);

		if (bad == 0)
		{
			System.out.println("ALL OK, " + ok);
			System.exit(0);
		}
		System.out.println("FAILED " + bad + " of " + (ok + bad));
		System.exit(1);
	}

	static String read(Path file) throws Exception
	{
		return Files.readString(file, StandardCharsets.UTF_8).replaceAll("\\r?\\n", "\n");
	}

	// ---------------------------------------------------------------- (a) the pure part

	static void command(String text, AiPuppetTalk.Command expected)
	{
		final AiPuppetTalk.Parsed got = AiPuppetTalk.command(text);
		final AiPuppetTalk.Command c = (got == null) ? null : got.command();
		check(c == expected, "command \"" + text + "\" -> " + expected + ((c == expected) ? "" : " (got " + c + ")"));
	}

	static void say(String text, String rest)
	{
		final AiPuppetTalk.Parsed got = AiPuppetTalk.command(text);
		check((got != null) && (got.command() == AiPuppetTalk.Command.SAY) && got.rest().equals(rest), "say \"" + text + "\" -> \"" + rest + "\"" + ((got == null) ? " (got null)" : " (got " + got.command() + " \"" + got.rest() + "\")"));
	}

	static void commands()
	{
		// Follow.
		command("иди за мной", AiPuppetTalk.Command.FOLLOW);
		command("Гремлин, за мной!", AiPuppetTalk.Command.FOLLOW);
		command("следуй за мной", AiPuppetTalk.Command.FOLLOW);
		command("za mnoy", AiPuppetTalk.Command.FOLLOW);
		command("follow me", AiPuppetTalk.Command.FOLLOW);
		// Stay.
		command("стой", AiPuppetTalk.Command.STAY);
		command("Гремлин, жди тут", AiPuppetTalk.Command.STAY);
		command("stoy", AiPuppetTalk.Command.STAY);
		command("zhdi", AiPuppetTalk.Command.STAY);
		command("stay here", AiPuppetTalk.Command.STAY);
		// Attack.
		command("бей его", AiPuppetTalk.Command.ATTACK);
		command("атакуй!", AiPuppetTalk.Command.ATTACK);
		command("убей паука", AiPuppetTalk.Command.ATTACK);
		command("напади на него", AiPuppetTalk.Command.ATTACK);
		command("bey", AiPuppetTalk.Command.ATTACK);
		command("atakuy", AiPuppetTalk.Command.ATTACK);
		command("attack!", AiPuppetTalk.Command.ATTACK);
		command("kill it", AiPuppetTalk.Command.ATTACK);
		// Come.
		command("ко мне", AiPuppetTalk.Command.COME);
		command("иди сюда", AiPuppetTalk.Command.COME);
		command("подойди ко мне", AiPuppetTalk.Command.COME);
		command("ko mne", AiPuppetTalk.Command.COME);
		command("syuda", AiPuppetTalk.Command.COME);
		command("come here", AiPuppetTalk.Command.COME);
		command("возвращайся ко мне", AiPuppetTalk.Command.COME);
		// Home.
		command("домой", AiPuppetTalk.Command.HOME);
		command("Гремлин, свободен", AiPuppetTalk.Command.HOME);
		command("возвращайся домой", AiPuppetTalk.Command.HOME);
		command("domoy", AiPuppetTalk.Command.HOME);
		command("svoboden", AiPuppetTalk.Command.HOME);
		// Say.
		say("скажи: я здесь", "я здесь");
		say("Гремлин, скажи привет всем", "привет всем");
		say("skazhi privet", "privet");
		say("скажи «Слава Эйнхазад!»", "Слава Эйнхазад!»");
		command("скажи что-нибудь", null);
		command("скажи", null);
		// Not commands.
		command("привет", null);
		command("как дела?", null);
		command("расскажи о себе", null);
		command("ты кто такой", null);
		command("privet kak dela", null);
		command("что ты любишь есть", null);
		command("где ты живёшь", null);
		command("не бей его", null);
		command("don't attack", null);
		command("", null);
		command(null, null);
		// The order of the checks: a negated word does not hide the next command.
		command("не стой, иди за мной", AiPuppetTalk.Command.FOLLOW);
		command("стой и жди", AiPuppetTalk.Command.STAY);
		command("скажи им: стой", AiPuppetTalk.Command.SAY);
		// ADR-0038: go away (the log of 09.12: "uhodi" was not a command).
		command("уходи", AiPuppetTalk.Command.HOME);
		command("Гремлин, проваливай!", AiPuppetTalk.Command.HOME);
		command("прочь!", AiPuppetTalk.Command.HOME);
		command("иди домой", AiPuppetTalk.Command.HOME);
		command("uhodi", AiPuppetTalk.Command.HOME);
		command("provalivai", AiPuppetTalk.Command.HOME);
		command("proch", AiPuppetTalk.Command.HOME);
		command("idi domoi", AiPuppetTalk.Command.HOME);
		command("не уходи", null);
		// Help on / off.
		command("помогай", AiPuppetTalk.Command.ASSIST_ON);
		command("помоги мне", AiPuppetTalk.Command.ASSIST_ON);
		command("защищай меня", AiPuppetTalk.Command.ASSIST_ON);
		command("pomogay", AiPuppetTalk.Command.ASSIST_ON);
		command("zashchishchay", AiPuppetTalk.Command.ASSIST_ON);
		command("не лезь", AiPuppetTalk.Command.ASSIST_OFF);
		command("не помогай", AiPuppetTalk.Command.ASSIST_OFF);
		command("отстань от них", AiPuppetTalk.Command.ASSIST_OFF);
		command("ne lez", AiPuppetTalk.Command.ASSIST_OFF);
		command("ne pomogay", AiPuppetTalk.Command.ASSIST_OFF);
		command("otstan ot nih", AiPuppetTalk.Command.ASSIST_OFF);
		// Guard.
		command("охраняй это место", AiPuppetTalk.Command.GUARD);
		command("сторожи", AiPuppetTalk.Command.GUARD);
		command("ohranyay", AiPuppetTalk.Command.GUARD);
		command("storozhi", AiPuppetTalk.Command.GUARD);
		command("Guard, za mnoy", AiPuppetTalk.Command.FOLLOW);
		// All around (the log of 09.12: "bej mobov" with the puppet itself targeted was refused).
		command("бей мобов", AiPuppetTalk.Command.ATTACK_ALL);
		command("bej mobov", AiPuppetTalk.Command.ATTACK_ALL);
		command("бей всех вокруг", AiPuppetTalk.Command.ATTACK_ALL);
		command("убей всех", AiPuppetTalk.Command.ATTACK_ALL);
		command("kill all", AiPuppetTalk.Command.ATTACK_ALL);
		command("bey vseh", AiPuppetTalk.Command.ATTACK_ALL);
		command("бей", AiPuppetTalk.Command.ATTACK);
		command("не бей всех", null);
		command("Valor Dohaeris", null);
	}

	static void names()
	{
		check(AiPuppetTalk.names("Гремлин, стой", "Gremlin"), "names: Гремлин = Gremlin");
		check(AiPuppetTalk.names("gremlin za mnoy", "Gremlin"), "names: the Latin name itself");
		check(!AiPuppetTalk.names("Гоблин, стой", "Gremlin"), "names: Гоблин is not Gremlin");
		check(AiPuppetTalk.names("Кадун, иди сюда", "Elder Kadun Zu Ketra"), "names: one word of a long name");
		check(!AiPuppetTalk.names("of", "Lord of the Rift"), "names: \"of\" does not name");
		check(!AiPuppetTalk.names("the", "Lord of the Rift"), "names: \"the\" does not name");
		check(!AiPuppetTalk.names("а", "A"), "names: a name of one consonant or less is not compared");
		check(!AiPuppetTalk.names("стой", null) && !AiPuppetTalk.names(null, "Gremlin"), "names: null - no");
		check(AiPuppetTalk.names("Орард", "Orard"), "names: Орард = Orard");
		final List<String> his = List.of("Gremlin", "Elder Kadun Zu Ketra", "Gatekeeper");
		check(AiPuppetTalk.named(his, "кадун, за мной") == 1, "named: the second of his puppets by a word of its name");
		check(AiPuppetTalk.named(his, "gatekeeper") == 2, "named: the same name, any case");
		check(AiPuppetTalk.named(his, "как дела") == -1, "named: nobody");
		check(AiPuppetTalk.named(his, null) == -1, "named: no text");
	}

	static void limits()
	{
		check(AiPuppetTalk.limit(0, 0, false) == null, "limit: the first one");
		check(AiPuppetTalk.limit(2, 0, true) == null, "limit: the third one, the first raid boss");
		check(AiPuppetTalk.limit(2, 1, false) == null, "limit: the third one besides a raid boss");
		check(AiPuppetTalk.limit(1, 0, false, 0, true) == null, "limit: the first epic double");
		check(AiPuppetTalk.limit(2, 1, false, 0, true) == null, "limit: an epic double besides a raid boss, the third one");
		check(AiPuppetTalk.WHY_EPIC_TAKEN.equals(AiPuppetTalk.limit(1, 0, false, 1, true)), "limit: a second epic double - " + AiPuppetTalk.WHY_EPIC_TAKEN);
		check(AiPuppetTalk.WHY_TOO_MANY.equals(AiPuppetTalk.limit(3, 0, false, 0, true)), "limit: an epic double as the fourth - too many");
		check(AiPuppetTalk.limit(1, 0, false, 1, false) == null, "limit: a mob besides an epic double");
		check(AiPuppetTalk.MAX_EPICS == 1, "limit: 1 epic double per owner (ADR-0038 8.2)");
		check(AiPuppetTalk.WHY_TOO_MANY.equals(AiPuppetTalk.limit(3, 0, false)), "limit: the fourth - " + AiPuppetTalk.WHY_TOO_MANY);
		check(AiPuppetTalk.WHY_TOO_MANY.equals(AiPuppetTalk.limit(3, 1, true)), "limit: the fourth raid - too many first");
		check(AiPuppetTalk.WHY_RAID_TAKEN.equals(AiPuppetTalk.limit(1, 1, true)), "limit: a second raid boss - " + AiPuppetTalk.WHY_RAID_TAKEN);
		check((AiPuppetTalk.MAX_PER_OWNER == 3) && (AiPuppetTalk.MAX_RAIDS == 1), "limit: 3 per owner, 1 raid boss (ADR-0037 11.8)");
		// The watch: the numbers of the task.
		final AiPuppetTalk.Order follow = AiPuppetTalk.Order.FOLLOW;
		final AiPuppetTalk.Order stay = AiPuppetTalk.Order.STAY;
		final AiPuppetTalk.Order attack = AiPuppetTalk.Order.ATTACK;
		watch(follow, 1500, false, AiPuppetTalk.Watch.THINK);
		watch(follow, 1501, false, AiPuppetTalk.Watch.TELEPORT);
		watch(follow, 300, true, AiPuppetTalk.Watch.THINK);
		watch(follow, 301, true, AiPuppetTalk.Watch.TELEPORT);
		watch(follow, 0, true, AiPuppetTalk.Watch.THINK);
		watch(stay, 3000, false, AiPuppetTalk.Watch.THINK);
		watch(stay, 3001, false, AiPuppetTalk.Watch.RELEASE);
		watch(stay, 2000, true, AiPuppetTalk.Watch.THINK);
		watch(attack, 2000, false, AiPuppetTalk.Watch.THINK);
		watch(attack, 3001, false, AiPuppetTalk.Watch.FOLLOW_AGAIN);
		watch(AiPuppetTalk.Order.GUARD, 3000, false, AiPuppetTalk.Watch.THINK);
		watch(AiPuppetTalk.Order.GUARD, 3001, false, AiPuppetTalk.Watch.RELEASE);
		watch(AiPuppetTalk.Order.ALL, 3000, false, AiPuppetTalk.Watch.THINK);
		watch(AiPuppetTalk.Order.ALL, 3001, false, AiPuppetTalk.Watch.FOLLOW_AGAIN);
		check((AiPuppetTalk.TICK_MS == 500) && (AiPuppetTalk.LEASH == 1500) && (AiPuppetTalk.IMMOBILE_LEASH == 300) && (AiPuppetTalk.STAY_LEASH == 3000), "watch: 500 ms, 1 500, 300, 3 000 (the task)");
		// Whom the puppet does not hit.
		check(AiPuppetTalk.SAY_NO_TARGET.equals(AiPuppetTalk.attackRefusal(true, false, false, false, false)), "attack: no target");
		check(AiPuppetTalk.SAY_NOT_SELF.equals(AiPuppetTalk.attackRefusal(false, true, false, false, false)), "attack: not itself");
		check("Игроков не трогаю.".equals(AiPuppetTalk.attackRefusal(false, false, true, false, false)), "attack: players and bots - \"Игроков не трогаю.\"");
		check(AiPuppetTalk.SAY_TARGET_DEAD.equals(AiPuppetTalk.attackRefusal(false, false, false, true, false)), "attack: a dead one");
		check(AiPuppetTalk.SAY_OWN_SIDE.equals(AiPuppetTalk.attackRefusal(false, false, false, false, true)), "attack: the owner's side");
		check(AiPuppetTalk.attackRefusal(false, false, false, false, false) == null, "attack: a monster - hit");
		// The talk keeps the last lines.
		final AiPuppetTalk.Talk talk = new AiPuppetTalk.Talk();
		for (int i = 1; i <= 9; i++)
		{
			talk.add("l" + i);
		}
		check(talk.snapshot().equals(List.of("l4", "l5", "l6", "l7", "l8", "l9")), "talk: the last " + AiPuppetTalk.TRANSCRIPT + " lines (" + talk.snapshot() + ")");
		check(talk.asking.compareAndSet(false, true) && !talk.asking.compareAndSet(false, true), "talk: one question to the model at a time");
	}

	static AiPuppetTalk.Striker playable(String person, boolean bot, String serves, boolean inParty)
	{
		return new AiPuppetTalk.Striker(true, person, bot, serves, inParty, null);
	}

	static void side(AiPuppetTalk.Striker s, AiPuppetTalk.Side expected, String what)
	{
		final AiPuppetTalk.Side got = AiPuppetTalk.side("Hero", s);
		check(got == expected, "side: " + what + " -> " + expected + ((got == expected) ? "" : " (got " + got + ")"));
	}

	/** Whom a puppet of "Hero" never hits, whose hit it answers (a summon has the facts of its master). */
	static void sides()
	{
		final AiPuppetTalk.Side own = AiPuppetTalk.Side.OWN;
		final AiPuppetTalk.Side live = AiPuppetTalk.Side.LIVE;
		final AiPuppetTalk.Side stranger = AiPuppetTalk.Side.STRANGER;
		// The owner's side.
		side(playable("Hero", false, null, false), own, "the owner (and his summon)");
		side(playable("hero", false, null, false), own, "the owner, the name in another case");
		side(playable("Claude", true, "Hero", false), own, "a companion serving the owner (and her summon)");
		side(playable("Orard", true, "hero", false), own, "a companion serving the owner, his name in another case");
		side(playable("Orard", true, null, true), own, "a bot in the owner's party (and its summon)");
		side(playable("Petya", false, null, true), own, "a live player in the owner's party (and his summon)");
		side(playable("Claude", true, "Other", true), own, "a companion of another owner, but in the owner's party");
		side(new AiPuppetTalk.Striker(false, null, false, null, false, "Hero"), own, "another puppet of the owner");
		side(new AiPuppetTalk.Striker(false, null, false, null, false, "HERO"), own, "another puppet of the owner, the name in another case");
		// A live player: never.
		side(playable("Vasya", false, null, false), live, "a live player (and his summon, his pet)");
		side(playable("Vasya", false, "Hero", false), live, "a live player with a service record (not a bot) - live, not the owner's");
		side(playable(null, false, null, false), live, "a summon without a master - spared as a live player's");
		side(playable(null, true, "Hero", true), live, "a summon without a master, whatever else is said - spared");
		// Strangers: answered.
		side(playable("Orard", true, null, false), stranger, "a bot not of the owner's side (and its summon)");
		side(playable("Claude", true, "Other", false), stranger, "corruption: a companion serving another owner is not the owner's");
		side(playable("Orard", true, "", false), stranger, "corruption: an empty owner of service is not the owner");
		side(new AiPuppetTalk.Striker(false, null, false, null, false, null), stranger, "a monster / an NPC");
		side(new AiPuppetTalk.Striker(false, null, false, null, false, "Other"), stranger, "corruption: a puppet of another owner is not the owner's");
		side(new AiPuppetTalk.Striker(false, "Hero", false, null, true, null), stranger, "corruption: an NPC is never the owner's by a person's facts");
		// Every combination: a playable that is not a bot is never a stranger; a stranger playable is only a bot outside the owner's side.
		int combos = 0;
		boolean liveSpared = true;
		boolean strangerIsBot = true;
		for (String person : new String[]
		{
			null,
			"Vasya",
			"Hero",
			"Claude"
		})
		{
			for (String serves : new String[]
			{
				null,
				"",
				"Hero",
				"Other"
			})
			{
				for (int flags = 0; flags < 4; flags++)
				{
					final boolean bot = (flags & 1) != 0;
					final boolean inParty = (flags & 2) != 0;
					final AiPuppetTalk.Side got = AiPuppetTalk.side("Hero", playable(person, bot, serves, inParty));
					combos++;
					liveSpared &= bot || (got != stranger);
					strangerIsBot &= (got != stranger) || (bot && (person != null) && !inParty && !"Hero".equalsIgnoreCase(person) && !"Hero".equalsIgnoreCase(serves));
				}
			}
		}
		check(liveSpared, "side: a live player (or his summon) is never a stranger - " + combos + " combinations");
		check(strangerIsBot, "side: a stranger playable is only a bot outside the owner, his party, his service - " + combos + " combinations");
		// The order: a playable live player or his summon - "Игроков не трогаю." (Summon extends Playable, so a pet or a servitor too).
		check(AiPuppetTalk.SAY_NO_PLAYERS.equals(AiPuppetTalk.attackRefusal(false, false, true, false, true)), "attack: a playable of the owner's side is refused as a player first");
	}

	static void watch(AiPuppetTalk.Order order, double distance, boolean immobile, AiPuppetTalk.Watch expected)
	{
		final AiPuppetTalk.Watch got = AiPuppetTalk.watch(order, distance, immobile);
		check(got == expected, "watch: " + order + " at " + (int) distance + (immobile ? " (cannot walk)" : "") + " -> " + expected + ((got == expected) ? "" : " (got " + got + ")"));
	}

	static void lines()
	{
		final Set<String> seen = new HashSet<>();
		boolean distinct = true;
		for (AiPuppetTalk.Kind kind : AiPuppetTalk.Kind.values())
		{
			final List<String> serve = AiPuppetTalk.serveLines(kind);
			check((serve.size() >= 2) && (serve.size() <= 3), "lines: " + kind + " - 2-3 ready lines of service (" + serve.size() + ")");
			check(!AiPuppetTalk.byeLines(kind).isEmpty() && !AiPuppetTalk.idleLines(kind).isEmpty(), "lines: " + kind + " - a farewell and a line for a silent model");
			for (String line : serve)
			{
				distinct &= seen.add(line);
				check(!line.isBlank() && line.codePoints().anyMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC) && (line.length() <= AiPuppetTalk.LINE_MAX), "lines: " + kind + " \"" + line + "\" - Russian, short");
			}
			for (int roll : new int[]
			{
				0,
				1,
				2,
				7,
				-5,
				Integer.MIN_VALUE
			})
			{
				final String got = AiPuppetTalk.pick(serve, roll);
				check(serve.contains(got), "pick: " + kind + " roll " + roll + " -> a line of the kind");
			}
		}
		check(distinct, "lines: the kinds do not share their lines of service");
		check(AiPuppetTalk.serveLines(AiPuppetTalk.Kind.RAID) != AiPuppetTalk.serveLines(AiPuppetTalk.Kind.MOB), "lines: a raid boss speaks not as a mob");
		for (AiPuppetTalk.Command c : List.of(AiPuppetTalk.Command.FOLLOW, AiPuppetTalk.Command.STAY, AiPuppetTalk.Command.ATTACK, AiPuppetTalk.Command.COME, AiPuppetTalk.Command.ATTACK_ALL, AiPuppetTalk.Command.ASSIST_ON, AiPuppetTalk.Command.ASSIST_OFF, AiPuppetTalk.Command.GUARD))
		{
			check(!AiPuppetTalk.ack(c).isEmpty(), "ack: " + c + " - \"" + AiPuppetTalk.ack(c) + "\"");
		}
		final String longLine = "слово ".repeat(80);
		final String cut = AiPuppetTalk.clean(longLine);
		check((cut.length() <= AiPuppetTalk.LINE_MAX) && cut.endsWith("слово"), "clean: a long line cut at a space (" + cut.length() + ")");
		check(AiPuppetTalk.clean("  раз\r\n два\tтри ").equals("раз два три"), "clean: one line");
		check(AiPuppetTalk.clean(null).isEmpty(), "clean: null - empty");
	}

	static void model()
	{
		final String system = AiPuppetActs.system("Gremlin", "Hungry", AiPuppetTalk.Kind.MOB, 12, "Hero", "", false);
		check(system.contains("Gremlin") && system.contains("Hungry") && system.contains("Hero") && system.contains("12") && system.contains(AiPuppetTalk.Kind.MOB.persona), "prompt: name, title, owner, level, kind");
		check(system.contains("по-русски") && system.contains("оживили"), "prompt: one Russian line, woken by the owner's words");
		check(!AiPuppetActs.system("Gremlin", "", AiPuppetTalk.Kind.MOB, 12, "Hero", "", false).contains("()"), "prompt: no empty title");
		final List<String> talk = new ArrayList<>();
		for (int i = 1; i <= 8; i++)
		{
			talk.add("line" + i);
		}
		final String user = AiPuppetActs.user(talk, "Hero", "как дела?", List.of(), List.of());
		check(!user.contains("line1\n") && !user.contains("line2\n") && user.contains("line3") && user.contains("line8"), "prompt: the last " + AiPuppetTalk.TRANSCRIPT + " lines only");
		check(user.contains("Hero") && user.contains("как дела?"), "prompt: the owner's line");
		check(!AiPuppetActs.user(List.of(), "Hero", "привет", List.of(), List.of()).contains("Недавний"), "prompt: no talk - no header");
		check(AiPuppetActs.SCHEMA.contains("\"say\"") && AiPuppetActs.SCHEMA.contains("required"), "schema: say required");
	}

	static void status()
	{
		final String json = AiPuppetTalk.statusJson(List.of(new AiPuppetTalk.Row("Gremlin", 20001, "Hero", "FOLLOW", "MOB"), new AiPuppetTalk.Row("Say \"hi\"", 7, "Hero", "STAY", "MERCHANT")));
		check(json.equals("[{\"name\":\"Gremlin\",\"id\":20001,\"owner\":\"Hero\",\"order\":\"follow\",\"kind\":\"mob\",\"temper\":\"\"},{\"name\":\"Say \\\"hi\\\"\",\"id\":7,\"owner\":\"Hero\",\"order\":\"stay\",\"kind\":\"merchant\",\"temper\":\"\"}]"), "status: the JSON array, escaped, temper \"\" without one (" + json + ")");
		check(AiPuppetTalk.statusJson(List.of()).equals("[]"), "status: empty");
		// ADR-0038: the temper's name of a puppet (the settings page shows it), escaped; null is "".
		final String tempered = AiPuppetTalk.statusJson(List.of(new AiPuppetTalk.Row("Antharas", 50203, "Hero", "FOLLOW", "EPIC", "Древний \"гнев\""), new AiPuppetTalk.Row("Wolf", 20120, "Hero", "STAY", "MOB", null)));
		check(tempered.equals("[{\"name\":\"Antharas\",\"id\":50203,\"owner\":\"Hero\",\"order\":\"follow\",\"kind\":\"epic\",\"temper\":\"Древний \\\"гнев\\\"\"},{\"name\":\"Wolf\",\"id\":20120,\"owner\":\"Hero\",\"order\":\"stay\",\"kind\":\"mob\",\"temper\":\"\"}]"), "status: the temper's name, escaped; none - \"\" (" + tempered + ")");
		check(new AiPuppetTalk.Row("Gremlin", 1, "Hero", "STAY", "MOB").temper().isEmpty(), "status: the row of five keeps temper \"\"");
	}

	// ---------------------------------------------------------------- (a) ADR-0038: the acts, the help, the skills, the doubles

	static void acts()
	{
		// The schema: valid JSON, every act as a word of the enum, all three fields required.
		final Object schema = AiData.parseJson(AiPuppetActs.SCHEMA);
		final List<?> words = AiData.getList(AiData.get(AiData.get(schema, "properties"), "act"), "enum");
		boolean all = words.size() == AiPuppetActs.modelActs().size();
		for (AiPuppetActs.Act a : AiPuppetActs.modelActs())
		{
			all &= words.contains(a.name().toLowerCase(java.util.Locale.ROOT));
		}
		check(all, "schema: act - an enum of the " + AiPuppetActs.modelActs().size() + " acts of the model in lower case (" + words + ")");
		check(AiData.getList(schema, "required").equals(List.of("say", "act", "target")), "schema: say, act, target required");
		check(AiPuppetActs.Act.values().length == 16, "acts: the 14 of ADR-0038 section 5 and SKILL, MASS of ADR-0039");
		// The parse.
		final AiPuppetActs.Choice none = AiPuppetActs.parse(null);
		check((none.act() == AiPuppetActs.Act.NONE) && none.say().isEmpty() && none.target().isEmpty(), "parse: no answer - none, no line");
		final AiPuppetActs.Choice all3 = AiPuppetActs.parse(AiData.parseJson("{\"say\":\" Иду\\n бить! \",\"act\":\"attack_all\",\"target\":\" Road  Scavenger \"}"));
		check((all3.act() == AiPuppetActs.Act.ATTACK_ALL) && all3.say().equals("Иду бить!") && all3.target().equals("Road Scavenger"), "parse: the line cleaned, attack_all, the target trimmed (" + all3 + ")");
		check(AiPuppetActs.parse(AiData.parseJson("{\"say\":\"x\",\"act\":\" GO_TO \",\"target\":\"\"}")).act() == AiPuppetActs.Act.GO_TO, "parse: the act in any case");
		check(AiPuppetActs.parse(AiData.parseJson("{\"say\":\"x\",\"act\":\"dance\",\"target\":\"\"}")).act() == AiPuppetActs.Act.NONE, "parse: a strange act - none");
		check(AiPuppetActs.parse(AiData.parseJson("{\"say\":\"x\",\"act\":7}")).act() == AiPuppetActs.Act.NONE, "parse: a broken act - none");
		check(AiPuppetActs.parse(AiData.parseJson("{\"say\":\"x\",\"act\":\"attack\",\"target\":\"" + "a".repeat(90) + "\"}")).target().length() == AiPuppetActs.TARGET_MAX, "parse: a long target cut to " + AiPuppetActs.TARGET_MAX);
		// A word command and the act: the same names (SAY - no act).
		boolean same = true;
		for (AiPuppetTalk.Command c : AiPuppetTalk.Command.values())
		{
			same &= (c == AiPuppetTalk.Command.SAY) ? (AiPuppetActs.of(c) == AiPuppetActs.Act.NONE) : AiPuppetActs.of(c).name().equals(c.name());
		}
		check(same, "of: every command by word is the act of the same name, SAY - none");
		// The refusal of an epic: exactly a third of 300 rolls, never home or none, never a non-epic.
		boolean third = true;
		boolean neverHome = true;
		boolean neverOthers = true;
		for (AiPuppetActs.Act a : AiPuppetActs.Act.values())
		{
			int epic = 0;
			int plain = 0;
			for (int roll = 0; roll < 300; roll++)
			{
				epic += AiPuppetActs.refuses(true, a, roll) ? 1 : 0;
				plain += AiPuppetActs.refuses(false, a, roll) ? 1 : 0;
			}
			if ((a == AiPuppetActs.Act.HOME) || (a == AiPuppetActs.Act.NONE))
			{
				neverHome &= epic == 0;
			}
			else
			{
				third &= epic == 100;
			}
			neverOthers &= plain == 0;
		}
		check(third, "refuses: an epic double refuses every act but home / none for exactly 100 of 300 rolls");
		check(neverHome, "refuses: home and none - never (ADR-0038 8.1)");
		check(neverOthers, "refuses: a puppet that is not an epic - never");
		int talk = 0;
		for (int roll = 0; roll < 300; roll++)
		{
			talk += AiPuppetActs.refuses(true, roll) ? 1 : 0;
		}
		check((talk == 100) && !AiPuppetActs.refuses(false, 0) && (AiPuppetActs.refuses(true, -3) == AiPuppetActs.refuses(true, 0)), "refuses: a talk of an epic - 100 of 300, a negative roll taken by its remainder");
		// Ready lines: the temper's first, else the kind's.
		final List<String> fallback = List.of("f1", "f2");
		check(fallback.contains(AiPuppetActs.line(null, fallback, 7)) && fallback.contains(AiPuppetActs.line(List.of(), fallback, -1)), "line: no temper lines - the kind's");
		check(AiPuppetActs.line(List.of("t1"), fallback, 5).equals("t1"), "line: the temper's line first");
		// The model said its last line again.
		final List<String> said = List.of("Hero: привет", "Gremlin: Я рядом.", "Hero: ну?");
		check(AiPuppetActs.repeats(said, "Gremlin", " я рядом. "), "repeats: the last own line word for word (any case)");
		check(!AiPuppetActs.repeats(said, "Gremlin", "Слушаю."), "repeats: another line - no");
		check(!AiPuppetActs.repeats(List.of("Hero: привет"), "Gremlin", "привет"), "repeats: no own line - no");
		// The prompt: the temper, the acts with their words, the refusal.
		final String sys = AiPuppetActs.system("Queen Ant", "", AiPuppetTalk.Kind.EPIC, 80, "Hero", "Твой нрав: надменный.", false);
		boolean listed = sys.contains(AiPuppetTalk.Kind.EPIC.persona) && sys.contains("Твой нрав: надменный.");
		for (AiPuppetActs.Act a : AiPuppetActs.modelActs())
		{
			listed &= sys.contains("- " + a.name().toLowerCase(java.util.Locale.ROOT) + ": " + a.help);
		}
		check(listed, "prompt: the epic persona, the temper block, every act of the model with its Russian help");
		check(sys.contains("от первого лица") && sys.contains("Не повторяй") && sys.contains("Живых игроков"), "prompt: first person, no repeat, never live players");
		final String no = AiPuppetActs.system("Queen Ant", "", AiPuppetTalk.Kind.EPIC, 80, "Hero", "", true);
		check(no.contains("отказался") && no.contains("действие none") && !no.contains("attack_all"), "prompt: refused - say it from above, act none, no list of acts");
		final List<String> foes = new ArrayList<>();
		for (int i = 1; i <= 12; i++)
		{
			foes.add("Mob" + i);
		}
		final String user = AiPuppetActs.user(List.of(), "Hero", "бей их", foes, List.of("Claude"));
		check(user.contains("Mob8") && !user.contains("Mob9") && user.contains("Рядом свои: Claude"), "prompt: at most " + AiPuppetActs.AROUND_MAX + " strangers around, the owner's side named");
	}

	static AiPuppetActs.Near near(double distance, boolean stranger, boolean alive, boolean monster, boolean hitsOwn, boolean ownerHits)
	{
		return new AiPuppetActs.Near(distance, stranger, alive, monster, hitsOwn, ownerHits);
	}

	/** The pure rules of help and of the target (ADR-0038, quiz 5). */
	static void help()
	{
		final List<AiPuppetActs.Near> near = List.of( //
			near(100, true, true, true, false, true), // 0: the owner hits it.
			near(300, true, true, true, true, false), // 1: it fights the owner's side.
			near(50, false, true, true, true, false), // 2: the owner's side (his other puppet).
			near(40, true, true, false, true, false), // 3: a playable (a bot) - not a monster.
			near(20, true, false, true, true, false), // 4: dead.
			near(1000, true, true, true, true, false)); // 5: too far.
		check(AiPuppetActs.assist(near, 900) == 1, "assist: one that fights the owner's side first, even farther than one he hits");
		check(AiPuppetActs.assist(near.subList(0, 1), 900) == 0, "assist: else the one the owner hits");
		check(AiPuppetActs.assist(List.of(near.get(2), near.get(3), near.get(4), near.get(5)), 900) == -1, "assist: never the own side, a playable, the dead, beyond the range");
		check(AiPuppetActs.assist(List.of(), 900) == -1, "assist: nobody around");
		check(AiPuppetActs.nearest(near, 900) == 0, "nearest: the nearest live stranger monster");
		check(AiPuppetActs.nearest(List.of(near.get(2), near.get(3), near.get(4)), 900) == -1, "nearest: not the own side, a playable, the dead");
		check(AiPuppetActs.nearest(List.of(near(901, true, true, true, false, false)), 900) == -1 && (AiPuppetActs.nearest(List.of(near(900, true, true, true, false, false)), 900) == 0), "nearest: the range is inclusive");
		check((AiPuppetTalk.ALL_RANGE == 900) && (AiPuppetTalk.GUARD_RADIUS == 400) && (AiPuppetTalk.NAMED_RANGE == 1500), "ranges: all around 900, guard 400, a named one 1 500 (the task)");
		// The old refusal on "bej" with the puppet itself targeted is gone from the chat: itself or nothing - the nearest.
		check(AiPuppetTalk.attackRefusal(false, false, false, false, false) == null, "attack: a monster - hit");
	}

	static AiPuppetSkills.Option option(AiPuppetSkills.Use use, boolean single, boolean self, int range)
	{
		return new AiPuppetSkills.Option(use, single, self, false, false, false, 10, range, true, false);
	}

	/** The choice of a skill of the template: one target or itself, never mass or suicide, the core's checks. */
	static void skills()
	{
		final AiPuppetSkills.Use strike = AiPuppetSkills.Use.STRIKE;
		final AiPuppetSkills.Use heal = AiPuppetSkills.Use.HEAL;
		final AiPuppetSkills.Use buff = AiPuppetSkills.Use.BUFF;
		final AiPuppetSkills.Option hit = option(strike, true, false, 600);
		check(AiPuppetSkills.choose(List.of(hit), 100, 100, 300, 40, true, 0) == 0, "skills: a strike on one target in range");
		check(AiPuppetSkills.choose(List.of(new AiPuppetSkills.Option(strike, false, false, true, false, false, 10, 600, true, false)), 100, 100, 300, 40, true, 0) == -1, "skills: a mass skill - never");
		check(AiPuppetSkills.choose(List.of(new AiPuppetSkills.Option(strike, true, false, false, true, false, 10, 600, true, false)), 100, 100, 300, 40, true, 0) == -1, "skills: a suicide one - never");
		check(AiPuppetSkills.choose(List.of(new AiPuppetSkills.Option(strike, true, false, false, false, true, 10, 600, true, false)), 100, 100, 300, 40, true, 0) == -1, "skills: a toggle - never");
		check(AiPuppetSkills.choose(List.of(new AiPuppetSkills.Option(strike, true, false, false, false, false, 10, 600, false, false)), 100, 100, 300, 40, true, 0) == -1, "skills: not ready (casting, reuse, muted) - no");
		check(AiPuppetSkills.choose(List.of(hit), 10, 100, 300, 40, true, 0) == -1, "skills: MP not more than the cost - no (as the core)");
		check(AiPuppetSkills.choose(List.of(hit), 100, 100, 601, 40, true, 0) == -1, "skills: beyond the cast range - no");
		check(AiPuppetSkills.choose(List.of(hit), 100, 100, 300, 40, false, 0) == -1, "skills: no line of sight - no");
		check(AiPuppetSkills.choose(List.of(option(strike, false, true, 600)), 100, 100, 300, 40, true, 0) == -1, "skills: a strike of the target type SELF - no");
		final AiPuppetSkills.Option melee = option(strike, true, false, -1);
		check((AiPuppetSkills.choose(List.of(melee), 100, 100, 40, 40, true, 0) == 0) && (AiPuppetSkills.choose(List.of(melee), 100, 100, 41, 40, true, 0) == -1), "skills: no cast range - the reach of the hit");
		final AiPuppetSkills.Option cure = option(heal, false, true, -1);
		check(AiPuppetSkills.choose(List.of(hit, cure), 100, 59, 300, 40, true, 0) == 1, "skills: hurt (below " + AiPuppetSkills.HEAL_BELOW + " %) - the heal on itself first");
		check(AiPuppetSkills.choose(List.of(hit, cure), 100, 60, 300, 40, true, 0) == 0, "skills: not hurt - no heal");
		check(AiPuppetSkills.choose(List.of(option(heal, false, false, -1)), 100, 10, 300, 40, true, 0) == -1, "skills: a heal on a party / an area - no");
		final AiPuppetSkills.Option might = option(buff, true, false, -1);
		check(AiPuppetSkills.choose(List.of(hit, might), 100, 100, 300, 40, true, 0) == 1, "skills: a buff not on it - before a strike");
		check(AiPuppetSkills.choose(List.of(hit, new AiPuppetSkills.Option(buff, true, false, false, false, false, 10, -1, true, true)), 100, 100, 300, 40, true, 0) == 0, "skills: a buff already on it - the strike");
		final AiPuppetSkills.Option other = option(strike, true, false, 900);
		check((AiPuppetSkills.choose(List.of(hit, other), 100, 100, 300, 40, true, 0) == 0) && (AiPuppetSkills.choose(List.of(hit, other), 100, 100, 300, 40, true, 1) == 1) && (AiPuppetSkills.choose(List.of(hit, other), 100, 100, 700, 40, true, 0) == 1), "skills: among the fitting ones by the roll; out of range ones left out");
		check(AiPuppetSkills.choose(List.of(), 100, 100, 300, 40, true, 0) == -1, "skills: no skills - the hand");
		check(AiPuppetSkills.GAP_MS >= 2000, "skills: at most one cast in " + AiPuppetSkills.GAP_MS + " ms");
	}

	/** The map of the epic doubles (kb\epic_doubles.json, format 1). */
	static void epics(Path src) throws Exception
	{
		final String json = "{\"format\":1,\"doubles\":[{\"double\":50200,\"epic\":29001,\"also\":[],\"name\":\"Queen Ant\",\"level\":80},{\"double\":50203,\"epic\":29019,\"also\":[29066,29067],\"name\":\"Antharas\",\"level\":79},{\"double\":50299,\"epic\":29001,\"also\":[]},{\"double\":0,\"epic\":29999}]}";
		final java.util.Map<Integer, Integer> map = AiPuppetEpic.parse(AiData.parseJson(json));
		check((map.get(29001) == 50200) && (map.get(29019) == 50203) && (map.get(29066) == 50203) && (map.get(29067) == 50203), "epics: the boss and its namesakes -> the double");
		check(!map.containsKey(29999) && (map.size() == 4), "epics: a record without a double left out, a repeated epic keeps its first double (" + map + ")");
		check(AiPuppetEpic.parse(null).isEmpty() && AiPuppetEpic.parse(AiData.parseJson("{\"format\":2,\"doubles\":[{\"double\":50200,\"epic\":29001}]}")).isEmpty(), "epics: no file, another format - no doubles");
		final Path kb = src.resolve("..").resolve("..").resolve("kb").resolve(AiPuppetEpic.FILE).normalize();
		final java.util.Map<Integer, Integer> real = Files.exists(kb) ? AiPuppetEpic.parse(AiData.parseJson(read(kb))) : java.util.Map.of();
		boolean range = !real.isEmpty();
		for (int twin : real.values())
		{
			range &= (twin >= 50200) && (twin <= 50209);
		}
		check(range && (real.get(29019) != null) && real.containsKey(29001), "epics: kb\\epic_doubles.json - " + real.size() + " epic ids, the doubles 50200-50209 (ADR-0038 section 5)");
		// ADR-0038, part B: the names of the records (the English name, the Russian roots "ru"), the whole word of a short root.
		final String named = "{\"format\":1,\"doubles\":[{\"double\":50201,\"epic\":29006,\"also\":[],\"name\":\"Core\",\"level\":80,\"ru\":[\"ядро\",\"кор\"]},{\"double\":50200,\"epic\":29001,\"also\":[],\"name\":\"Queen Ant\",\"level\":80,\"ru\":[\"королев муравь\",\"квин ант\"]},{\"double\":50203,\"epic\":29019,\"also\":[29066],\"name\":\"Antharas\",\"level\":79}]}";
		final List<AiPuppetEpic.Named> names = AiPuppetEpic.names(AiData.parseJson(named));
		check((names.size() == 3) && names.get(0).name().equals("core") && names.get(0).roots().equals(List.of(List.of("yadro"), List.of("kor"))) && names.get(2).ids().equals(List.of(29019, 29066)) && names.get(2).roots().isEmpty(), "epics: names - the English name and the roots normalised (Cyrillic -> Latin), the boss with its namesakes, no ru - no roots");
		check(names.get(1).roots().get(0).equals(List.of("korolev", "murav")), "epics: a root variant of two words keeps both (" + names.get(1).roots() + ")");
		check(AiPuppetEpic.fits(List.of("kor"), List.of("kor")) && !AiPuppetEpic.fits(List.of("kor"), List.of("korova")) && !AiPuppetEpic.fits(List.of("kor"), List.of("korol")), "epics: a root of " + AiPuppetEpic.WHOLE_WORD_MAX + " letters - the whole word only (not «корова» / «король»)");
		check(AiPuppetEpic.fits(List.of("antaras"), List.of("prizovi", "antarasa")) && AiPuppetEpic.fits(List.of("korolev", "murav"), List.of("korolevu", "muravyov")), "epics: a longer root starts a word; every word of the variant is needed");
		check(!AiPuppetEpic.fits(List.of("korolev", "murav"), List.of("koroleva")) && !AiPuppetEpic.fits(List.of(), List.of("kor")), "corruption: a half of the variant / an empty variant fits nothing");
	}

	// ---------------------------------------------------------------- (c) ADR-0038: the text of the family

	static void text0038(Path src, Path core) throws Exception
	{
		final String chat = read(src.resolve("AiPuppetChat.java"));
		final String puppet = read(src.resolve("AiPuppet.java"));
		final String brain = read(src.resolve("AiPuppetBrain.java"));
		final String skills = read(src.resolve("AiPuppetSkills.java"));
		final String epic = read(src.resolve("AiPuppetEpic.java"));
		final String acts = read(src.resolve("AiPuppetActs.java"));
		final String heard = block(chat, "private static void heard(Npc npc, AiPuppet.Puppet puppet, Player sender, String text)");
		check(heard.contains("AiPuppetTalk.command(text)") && (heard.indexOf("AiPuppetTalk.command(text)") < heard.indexOf("forModel(")), "chat: the command is read from the line as said, before the line is put for the model");
		check(block(chat, "private static String forModel(Player owner, Npc npc, String text)").contains("AiTranslit.read(text,"), "chat: the line for the model through AiTranslit.read");
		final String converse = block(chat, "private static void converse(Npc npc, AiPuppet.Puppet p, Player owner, String text)");
		check(converse.contains("forModel(owner, npc, text)") && converse.contains("AiPuppetActs.SCHEMA") && converse.contains("AiPuppetActs.refuses(p.epic,") && converse.contains("AiTemper.block(temper)"), "chat: the talk - the Cyrillic line, the schema of acts, the epic's roll before the question, the temper");
		final String answered = block(chat, "private static void answered(");
		// Review ADR-0038: the refusal is decided by actDone (every act but HOME); checked by itself in realEpics.
		check(answered.contains("perform(p, owner, choice.act(), choice.target())") && answered.contains("!actDone(refused, choice.act())"), "chat: the act of the model through perform, none when refused (but HOME)");
		final String obey = block(chat, "private static Said obey(AiPuppet.Puppet p, Player owner, AiPuppetTalk.Parsed c)");
		check(obey.contains("AiPuppetActs.refuses(p.epic, act, roll)") && (obey.indexOf("refuses(") < obey.indexOf("perform(")), "chat: an order by word - the epic's roll before the act");
		final String attack = block(chat, "private static String attack(AiPuppet.Puppet p, Player owner, String name)");
		check(attack.contains("AiPuppetTalk.attackRefusal(") && attack.contains("isPlayable()") && attack.contains("AiPuppetBrain.ownerSide(p, target)") && attack.contains("attackNear(p, owner)"), "chat: hit - players and the own side refused, itself or nothing - the nearest");
		check(block(chat, "private static boolean serve(Player sender, WorldObject aim)").contains("AiPuppet.incarnate(sender, npc.getId())"), "chat: \"Valar Morghulis\" at an epic boss - its double");
		final String drop = block(puppet, "private static void drop(Puppet p, boolean home, String why)");
		check(drop.contains("AiPuppetEpic.vanish(npc)") && drop.contains("AiTemper.forget(who(npc), p.owner)") && drop.contains("AiPuppetChat.forget("), "text: drop - the double leaves the world, the temper and the talk forgotten");
		final String incarnate = block(puppet, "static String incarnate(Player owner, int epicNpcId)");
		check(incarnate.contains("AiCompanion.powers()") && incarnate.contains("limit(owner.getName(), false, true)") && incarnate.contains("AiPuppetEpic.vanish(made.npc())") && (incarnate.indexOf("limit(") < incarnate.indexOf("AiPuppetEpic.spawn(")), "text: incarnate - the mode of powers, the limit before the spawn, a failed take removes the double");
		final String think = block(brain, "private static void think(AiPuppet.Puppet p)");
		check(think.contains("AiPuppetSkills.tryCast(p, target)") && think.contains("seek(p, owner)"), "text: the thought - the skills before the hand, the target of the order or the help");
		final String facts = block(brain, "private static AiPuppetActs.Near facts(");
		check(facts.contains("c.isMonster()") && facts.contains("AiPuppet.ownerOf(c.getObjectId()) == null") && facts.contains("side(p, c, owner)") && facts.contains("AiBot.victimOf(c)"), "text: the facts of the help - a monster, not a puppet, by the side, by whom it fights");
		check(block(brain, "static boolean ownerAttacks(Player owner, Creature c)").contains("isInAggroList(owner)"), "text: the owner fights it - his target and in its hate list (or his AI attacks it)");
		final String cast = block(skills, "static boolean tryCast(AiPuppet.Puppet p, Creature target)");
		check(cast.contains("AiPuppetBrain.stranger(p, target)") && cast.contains("canSeeTarget(npc, target)") && cast.contains("hasSkillChance()"), "text: a cast only on a stranger, the line of sight, the core's roll");
		final String add = block(skills, "private static void add(");
		check(add.contains("skill.isAOE()") && add.contains("skill.isSuicideAttack()") && add.contains("usable(npc, skill)") && block(skills, "private static boolean usable(Npc npc, Skill skill)").contains("isSkillDisabled(skill)") && add.contains("getMpConsume()"), "text: the facts of a skill - mass, suicide, reuse (usable), MP");
		check(!cast.contains("AISkillScope.GENERAL") && !cast.contains("AISkillScope.SUICIDE") && !cast.contains("AISkillScope.UNIVERSAL"), "text: the general, suicide, universal lists are not read");
		final String spawn = block(epic, "static Made spawn(Player owner, int epicNpcId)");
		check(spawn.contains("stopRespawn()") && spawn.contains("getValidLocation(") && spawn.contains("getCollisionRadius()") && spawn.contains("WHY_NO_DOUBLES"), "text: the double - one spawn, no respawn, a point by the geodata beyond the collision radii, no template - step 10");
		for (String f : FAMILY)
		{
			check(!read(src.resolve(f)).contains("TODO"), "text: no TODO in " + f);
		}
		check(!acts.contains("import org.l2jmobius.gameserver.entity") && !read(src.resolve("AiPuppetTalk.java")).contains("import org.l2jmobius.gameserver.entity"), "text: AiPuppetActs and AiPuppetTalk do not use the core");
		// The core the new files rely on.
		final String scope = read(core.resolve("entity").resolve("actor").resolve("enums").resolve("npc").resolve("AISkillScope.java"));
		coreCheck(scope.contains("BUFF,") && scope.contains("HEAL,") && scope.contains("SHORT_RANGE,") && scope.contains("LONG_RANGE,"), "core: AISkillScope - BUFF, HEAL, SHORT_RANGE, LONG_RANGE");
		final String npcData = read(core.resolve("data").resolve("xml").resolve("NpcData.java"));
		coreCheck(npcData.contains("if (skill.isSuicideAttack())") && npcData.contains("aiSkillScopes.add(AISkillScope.SUICIDE);"), "core: a suicide skill goes only to SUICIDE (NpcData)");
		coreCheck(read(core.resolve("entity").resolve("actor").resolve("templates").resolve("NpcTemplate.java")).contains("public List<Skill> getAISkills(AISkillScope aiSkillScope)"), "core: NpcTemplate#getAISkills(AISkillScope)");
		coreCheck(read(core.resolve("taskmanagers").resolve("RandomAnimationTaskManager.java")).contains("npc.onRandomAnimation(Rnd.get(2, 3))") && chat.contains("EMOTE_FIRST = 2") && chat.contains("EMOTE_LAST = 3"), "core: the NPC's own gestures are the social actions 2-3 (the emote of a puppet)");
	}

	// ---------------------------------------------------------------- (b) the core: the parents of the brains

	/** The text of a class / interface body starting at {@code header}, braces matched; "" when not found. */
	// ---------------------------------------------------------------- (c) review ADR-0038: the real epic is never a target, reload, HOME

	/** The help: a real epic is not a monster for the facts - the lock before the side is asked. */
	static boolean factsLock(String facts)
	{
		final int lock = facts.indexOf("!realEpic(c)");
		return (lock > 0) && (lock < facts.indexOf("side(p, c, owner)"));
	}

	/** The answer to a hit: a real epic returns before it becomes the foe. */
	static boolean struckLock(String struck)
	{
		final int lock = struck.indexOf("realEpic(c)");
		return (lock > 0) && (lock < struck.indexOf("p.foe = c"));
	}

	/** The last lock of the thought: after the target is chosen, before the mark, the cast and the hit; the target dropped there. */
	static boolean thinkLock(String think)
	{
		final int seek = think.indexOf("seek(p, owner)");
		final int lock = think.indexOf("if (realEpic(target))");
		final int mark = think.indexOf("hands.mark(Intention.ATTACK, target)");
		final int cast = think.indexOf("AiPuppetSkills.tryCast(p, target)");
		final int hit = think.indexOf("npc.doAttack(target)");
		return (seek > 0) && (lock > seek) && (mark > lock) && (cast > mark) && (hit > cast) && think.substring(lock, mark).contains("target = null;");
	}

	/** An order to hit: a real epic refused with its line before the order is set. */
	static boolean attackLock(String attack)
	{
		final int lock = attack.indexOf("AiPuppetBrain.realEpic(target)");
		final int say = attack.indexOf("AiPuppetTalk.SAY_REAL_EPIC");
		final int set = attack.indexOf("p.set(AiPuppetTalk.Order.ATTACK");
		return (lock > 0) && (say > lock) && (set > say);
	}

	/** {@code //aibot reload}: the tempers, the doubles (through the facade), the powers. */
	static boolean reloadWired(String reload)
	{
		return reload.contains("AiTemper.reload();") && reload.contains("AiPuppet.reloadDoubles();") && reload.contains("AiPowers.load();") && !reload.contains("AiPuppetEpic.");
	}

	static void realEpics(Path src) throws Exception
	{
		final String brain = read(src.resolve("AiPuppetBrain.java"));
		final String chat = read(src.resolve("AiPuppetChat.java"));
		final String talk = read(src.resolve("AiPuppetTalk.java"));
		final String puppet = read(src.resolve("AiPuppet.java"));
		final String manager = read(src.resolve("AiBotManager.java"));
		check(!AiPuppetBrain.realEpic(null), "real epic: no creature - not an epic");
		check(block(brain, "static boolean realEpic(Creature c)").replaceAll("\\s+", " ").equals("{ return c instanceof GrandBoss; }") && (count(brain, "instanceof GrandBoss") == 1), "real epic: one named sign AiPuppetBrain.realEpic = instanceof GrandBoss (the doubles are Monsters)");
		check(count(brain + "\nif (c instanceof GrandBoss) {}", "instanceof GrandBoss") == 2, "corruption: a second sign in the brain is counted");
		final String facts = block(brain, "private static AiPuppetActs.Near facts(");
		check(factsLock(facts), "real epic: facts - not a monster for the help / all around / guard");
		check(!factsLock(facts.replace("!realEpic(c) && ", "")), "corruption: facts without the lock is caught");
		final String foe = block(brain, "private static boolean foe(AiPuppet.Puppet p, Creature c, Player owner)");
		check(factsLock(foe), "real epic: foe - not a target to keep for the order (the lock before the side)");
		check(!factsLock(foe.replace("!realEpic(c) && ", "")), "corruption: foe without the lock is caught");
		final String struck = block(brain, "private static void struck(AiPuppet.Puppet p, WorldObject by, boolean hit)");
		check(struckLock(struck), "real epic: struck - its hit is not answered");
		check(!struckLock(struck.replace(" || realEpic(c)", "") + "\nif (realEpic(c)) {}"), "corruption: the lock after the foe is set is caught");
		final String think = block(brain, "private static void think(AiPuppet.Puppet p)");
		check(thinkLock(think), "real epic: the thought - the last lock before the mark, the cast and the hit, the target dropped");
		final int lockAt = think.indexOf("if (realEpic(target))");
		final String moved = (lockAt < 0) ? think : think.substring(0, lockAt) + "if (x)" + think.substring(lockAt + "if (realEpic(target))".length()) + "\nif (realEpic(target)) {}";
		check(!thinkLock(moved), "corruption: the lock after the hit is caught");
		final String attack = block(chat, "private static String attack(AiPuppet.Puppet p, Player owner, String name)");
		check(attackLock(attack), "real epic: the order to hit it - refused with its line, the order not set");
		check(!attackLock(attack.replace("AiPuppetBrain.realEpic(target)", "false")), "corruption: an attack without the lock is caught");
		check(talk.contains("static final String SAY_REAL_EPIC = \"Этого не трону: его судьба записана не мной.\";"), "real epic: the refusal line in AiPuppetTalk");
		// //aibot reload: the three files read again; the map of the doubles through the facade.
		final String reload = block(manager, "case \"reload\":");
		check(reloadWired(reload), "reload: AiTemper.reload, AiPuppet.reloadDoubles, AiPowers.load");
		check(!reloadWired(reload.replace("AiPuppet.reloadDoubles();", "AiPuppetEpic.load();")) && !reloadWired(reload.replace("AiTemper.reload();", "")), "corruption: the doubles past the facade / no tempers are caught");
		check(block(puppet, "static void reloadDoubles()").contains("AiPuppetEpic.load()"), "reload: AiPuppet.reloadDoubles -> AiPuppetEpic.load");
		// The epic's refusal keeps HOME ("leave" is obeyed always), stops the rest.
		for (AiPuppetActs.Act act : AiPuppetActs.Act.values())
		{
			final boolean free = AiPuppetChat.actDone(false, act);
			final boolean refused = AiPuppetChat.actDone(true, act);
			check((free == (act != AiPuppetActs.Act.NONE)) && (refused == (act == AiPuppetActs.Act.HOME)), "act " + act + ": done " + free + ", refused - done " + refused);
		}
		final String answered = block(chat, "private static void answered(");
		check(answerLock(answered), "chat: the answer of the model asks actDone (no bare \"refused ||\")");
		check(!answerLock(answered.replace("(p == null) || !actDone(refused, choice.act())", "refused || (p == null) || (choice.act() == AiPuppetActs.Act.NONE)")), "corruption: the old condition (HOME lost) is caught");
	}

	/** The answer of the model carries its act out by {@link AiPuppetChat#actDone}, not by a bare "refused" that would eat HOME. */
	static boolean answerLock(String answered)
	{
		return answered.contains("!actDone(refused, choice.act())") && !answered.contains("refused ||");
	}

	static String block(String text, String header)
	{
		final int at = text.indexOf(header);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; i < text.length(); i++)
		{
			final char c = text.charAt(i);
			if (c == '{')
			{
				depth++;
			}
			else if ((c == '}') && (--depth == 0))
			{
				return text.substring(open, i + 1);
			}
		}
		return "";
	}

	/** The parameter types of a declared list ("WorldObject attacker, int aggro" -> [WorldObject, int]). */
	static List<String> types(String params)
	{
		final List<String> out = new ArrayList<>();
		for (String p : params.split(","))
		{
			final String s = p.trim().replaceFirst("^final\\s+", "");
			if (!s.isEmpty())
			{
				out.add(s.substring(0, s.lastIndexOf(' ')).replaceAll("\\s+", ""));
			}
		}
		return out;
	}

	/** A declaration "return name(types)" in one of the parents' texts. */
	static boolean declared(List<String> parents, String ret, String name, List<String> params)
	{
		for (String parent : parents)
		{
			final Matcher m = DECL.matcher(parent);
			while (m.find())
			{
				if (m.group(2).equals(ret) && m.group(3).equals(name) && types(m.group(4)).equals(params))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * Every public / protected method of a brain: {@code @Override} on the line before; unless it is one of {@code Hands}, a declaration of
	 * the same return type, name and parameter types in a parent.
	 * @param names gets the names of the methods
	 * @return the problems ("Brain#name - why"), empty - all fine
	 */
	static List<String> overrides(String brainName, String brain, Set<String> hands, List<String> parents, Set<String> names)
	{
		final List<String> problems = new ArrayList<>();
		final Matcher m = DECL.matcher(brain);
		while (m.find())
		{
			final String name = m.group(3);
			names.add(name);
			if (!brain.substring(0, m.start()).stripTrailing().endsWith("@Override"))
			{
				problems.add(brainName + "#" + name + " - no @Override");
			}
			if (!hands.contains(name) && !declared(parents, m.group(2), name, types(m.group(4))))
			{
				problems.add(brainName + "#" + name + "(" + String.join(", ", types(m.group(4))) + ") - not in a parent with the same signature" + CORE_HINT);
			}
		}
		return problems;
	}

	static void brains(String brain, Path core) throws Exception
	{
		final String abstractAi = read(core.resolve("ai").resolve("AbstractAI.java"));
		final String creatureAi = read(core.resolve("ai").resolve("CreatureAI.java"));
		final String attackableAi = read(core.resolve("ai").resolve("AttackableAI.java"));
		final Set<String> hands = new HashSet<>();
		final Matcher h = Pattern.compile("(\\w+)\\s*\\([^)]*\\)\\s*;").matcher(block(brain, "private interface Hands"));
		while (h.find())
		{
			hands.add(h.group(1));
		}
		check(hands.equals(Set.of("reach", "mark")), "Hands (AiPuppetBrain.java): reach, mark (" + hands + ")");
		final String mob = block(brain, "class MobBrain extends AttackableAI");
		final String folk = block(brain, "class FolkBrain extends CreatureAI");
		check(!mob.isEmpty() && !folk.isEmpty(), "brains (AiPuppetBrain.java): MobBrain extends AttackableAI, FolkBrain extends CreatureAI");
		final Set<String> mobNames = new HashSet<>();
		final List<String> mobProblems = overrides("MobBrain", mob, hands, List.of(attackableAi, creatureAi, abstractAi), mobNames);
		check(mobProblems.isEmpty() && (mobNames.size() >= 6), "MobBrain: " + mobNames.size() + " methods, each with @Override, each override declared in AttackableAI / CreatureAI / AbstractAI with the same signature" + (mobProblems.isEmpty() ? "" : " - " + mobProblems));
		final Set<String> folkNames = new HashSet<>();
		final List<String> folkProblems = overrides("FolkBrain", folk, hands, List.of(creatureAi, abstractAi), folkNames);
		check(folkProblems.isEmpty() && (folkNames.size() >= 5), "FolkBrain: " + folkNames.size() + " methods, each with @Override, each override declared in CreatureAI / AbstractAI with the same signature" + (folkProblems.isEmpty() ? "" : " - " + folkProblems));
		check(mobNames.containsAll(Set.of("notifyActionThink", "setIntentionIdle", "notifyActionAttacked", "notifyActionAggression")), "MobBrain overrides the thought, the idle, the hit, the aggression (" + mobNames + ")");
		check(folkNames.containsAll(Set.of("notifyActionThink", "notifyActionAttacked", "notifyActionAggression")), "FolkBrain overrides the thought, the hit, the aggression (" + folkNames + ")");
		// What the brains rely on in the core.
		coreCheck(block(attackableAi, "public synchronized void setIntentionIdle()").contains("detachAI()"), "core: AttackableAI#setIntentionIdle detaches the AI (why MobBrain overrides it)");
		coreCheck(block(attackableAi, "public synchronized void setIntentionActive()").contains("startAITask()"), "core: AttackableAI#setIntentionActive starts the AI task (the mob joins the thought manager)");
		final String creature = read(core.resolve("entity").resolve("actor").resolve("Creature.java"));
		coreCheck(block(creature, "public void setAI(CreatureAI newAI)").contains("oldAI.stopAITask()"), "core: Creature#setAI stops the old AttackableAI task");
		coreCheck(block(creature, "public CreatureAI getAI()").contains("initAI()"), "core: Creature#getAI makes the native AI lazily (setAI(null) gives it back)");
		final String manager = read(core.resolve("taskmanagers").resolve("AttackableThinkTaskManager.java"));
		coreCheck(manager.contains("ai.notifyActionThink()"), "core: AttackableThinkTaskManager calls notifyActionThink of the AI as it is");
		coreCheck(block(creatureAi, "public void notifyActionThink()").replaceAll("//[^\\n]*", "").replaceAll("[\\s{}]", "").isEmpty(), "core: CreatureAI#notifyActionThink is empty (an NPC thinks only by the watch)");
		// Corruption: a wrong parameter type, a missing @Override, a method the parents do not have are caught.
		final String broken = "{\n\t@Override\n\tpublic void notifyActionAttacked(Creature attacker)\n\t{\n\t}\n\n\tpublic void notifyActionThink()\n\t{\n\t}\n\n\t@Override\n\tpublic synchronized boolean setIntentionIdle()\n\t{\n\t}\n}";
		final List<String> caught = overrides("Corrupt", broken, hands, List.of(attackableAi, creatureAi, abstractAi), new HashSet<>());
		check(caught.size() == 3, "corruption: a changed parameter type, a missing @Override, a changed return type are caught (" + caught.size() + ")");
		final String dropped = attackableAi.replace("public void notifyActionAggression(WorldObject targetObj, int aggro)", "public void notifyActionAggression(WorldObject targetObj, long aggro)");
		check(!overrides("MobBrain", mob, hands, List.of(dropped, creatureAi.replace("notifyActionAggression(", "notifyActionAggressionX("), abstractAi.replace("notifyActionAggression(", "notifyActionAggressionX(")), new HashSet<>()).isEmpty(), "corruption: the core changing the signature of a parent method is caught");
	}

	// ---------------------------------------------------------------- (b) the core: where it goes round the AI

	static int count(String text, String what)
	{
		int n = 0;
		for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
		{
			n++;
		}
		return n;
	}

	static int spawnTeleports(String text)
	{
		int n = 0;
		final Matcher m = SPAWN_TELEPORT.matcher(text);
		while (m.find())
		{
			n++;
		}
		return n;
	}

	static void counted(int got, int expected, String what)
	{
		check(got == expected, what + ": " + got + " (" + expected + " on 09.12)" + ((got == expected) ? "" : CORE_HINT));
	}

	static void coreCounts(Path core) throws Exception
	{
		final String attackable = read(core.resolve("entity").resolve("actor").resolve("Attackable.java"));
		counted(count(attackable, "(AttackableAI) getAI()"), CASTS_IN_ATTACKABLE, "core: casts (AttackableAI) getAI() in Attackable.java");
		int inAi = 0;
		try (DirectoryStream<Path> all = Files.newDirectoryStream(core.resolve("ai"), "*.java"))
		{
			for (Path f : all)
			{
				inAi += count(read(f), "returnHome(");
			}
		}
		counted(inAi, RETURN_HOME_IN_AI, "core: returnHome( in ai\\");
		counted(count(read(core.resolve("entity").resolve("zone").resolve("type").resolve("BossZone.java")), "returnHome("), RETURN_HOME_IN_BOSS_ZONE, "core: returnHome( in BossZone.java");
		final String attackableAi = read(core.resolve("ai").resolve("AttackableAI.java"));
		counted(spawnTeleports(attackableAi), SPAWN_TELEPORTS_ATTACKABLE_AI, "core: teleports to the spawn in AttackableAI.java");
		counted(spawnTeleports(read(core.resolve("entity").resolve("WorldRegion.java"))), SPAWN_TELEPORTS_WORLD_REGION, "core: teleports to the spawn in WorldRegion.java");
		counted(spawnTeleports(read(core.resolve("entity").resolve("actor").resolve("Creature.java"))), SPAWN_TELEPORTS_CREATURE, "core: teleports to the spawn in Creature.java");
		// Corruption: one more place is seen.
		check(spawnTeleports(attackableAi + "\n\t\tnpc.teleToLocation(getSpawn(), false);\n") == (SPAWN_TELEPORTS_ATTACKABLE_AI + 1), "corruption: a new teleport to the spawn is counted");
		check(count(attackable + "((AttackableAI) getAI()).x();", "(AttackableAI) getAI()") == (CASTS_IN_ATTACKABLE + 1), "corruption: a new cast is counted");
	}

	// ---------------------------------------------------------------- (c) the text of AiPuppet

	static void text(String puppet, String brain, String talk)
	{
		check(!puppet.contains("disableCoreAI") && !brain.contains("disableCoreAI") && !talk.contains("disableCoreAI"), "text: no disableCoreAI (the brain replaces the AI, the core flag stays as it was)");
		final int tableAt = puppet.indexOf("REFUSED = List.of(");
		final String table = (tableAt < 0) ? "" : puppet.substring(tableAt, puppet.indexOf(");", tableAt));
		for (String c : List.of("Defender", "Tower", "Artefact", "SiegeFlag", "Trap", "EffectPoint", "TamedBeast", "FeedableBeast", "FestivalMonster", "FestivalGuide", "RiftInvader", "QuestGuard", "Chest", "Door", "StaticObject", "Fence", "Decoy"))
		{
			check(table.contains("Map.entry(" + c + ".class, AiPuppetTalk.WHY_"), "text: refused - " + c);
		}
		check(table.contains("Map.entry(GrandBoss.class, AiPuppetTalk.WHY_EPIC)") && talk.contains("WHY_EPIC = \"эпик-босс не пойдёт\""), "text: the epic boss (GrandBoss) refused with \"эпик-босс не пойдёт\"");
		final String refusal = block(puppet, "static String refusal(WorldObject target)");
		check(refusal.contains("REFUSED") && refusal.contains("isWalker()") && refusal.contains("isTargeted(npc)") && refusal.contains("isRaidMinion()") && refusal.contains("isDead()") && refusal.contains("isSpawned()"), "text: refusal - the table, NPC on a route, a raid minion, dead / not spawned");
		final String take = block(puppet, "private static String take(Player owner, Npc npc, boolean epic)");
		check(take.contains("refusal(npc)"), "text: take checks the refusal");
		check(take.contains("AiPuppetBrain.create(p)") && take.contains("AiPuppetBrain.install(p)"), "text: take makes the brain and puts it on by AiPuppetBrain");
		check(block(puppet, "private static void watch(Puppet p)").contains("AiPuppetBrain.install(p)"), "text: the watch puts the brain back when the core set another AI");
		check(block(puppet, "private static void drop(Puppet p, boolean home, String why)").contains("AiPuppetBrain.remove(p, home)"), "text: drop takes the brain off by AiPuppetBrain.remove");
		final String remove = block(brain, "static void remove(AiPuppet.Puppet p, boolean home)");
		check(remove.contains("stopAITask()") && remove.contains("setAI(null)") && remove.contains("setCanReturnToSpawnPoint(p.canReturn)") && remove.contains("setRandomWalking(p.randomWalk)") && remove.contains("clearAggroList()") && remove.contains("setWalking()") && remove.contains("teleToLocation(") && remove.contains("!p.summoned"), "text: the release gives the native AI and the flags back, goes to the spawn (a summoned one stays)");
		check(releaseSafe(remove), "text: the release - the stop of the brain's task in try, the native AI and the flags in finally, the way home after it");
		final String old = "{\n\t\tif (brain != null)\n\t\t{\n\t\t\tbrain.stopAITask();\n\t\t}\n\t\tnpc.setAI(null);\n\t\tnpc.setRandomWalking(p.randomWalk);\n\t\tif (npc instanceof Attackable mob)\n\t\t{\n\t\t\tmob.setCanReturnToSpawnPoint(p.canReturn);\n\t\t}\n\t\tnpc.teleToLocation(x);\n\t}";
		final String homeInside = remove.replace("finally\n\t\t{", "finally\n\t\t{\n\t\t\tnpc.teleToLocation(x);");
		check(!releaseSafe(old) && !releaseSafe(homeInside), "corruption: a release without finally, the way home inside finally are caught");
		final String think = block(brain, "private static void think(AiPuppet.Puppet p)");
		check(think.contains("AiPuppet.ownerOf(npc.getObjectId())"), "text: only a registered puppet thinks (a brain left on a released NPC does nothing)");
		check(think.contains("side(p, foe, owner)") && think.contains("AiPuppetTalk.Side.STRANGER") && think.contains("p.foe = null"), "text: the thought drops a foe that is not a stranger any more");
		final String struck = block(brain, "private static void struck(AiPuppet.Puppet p, WorldObject by, boolean hit)");
		check(struck.contains("side(p, c, ") && struck.contains("AiPuppetTalk.Side.STRANGER") && (struck.indexOf("STRANGER") < struck.indexOf("p.foe = c")), "text: a hit becomes the foe only of a stranger");
		final String striker = block(brain, "private static AiPuppetTalk.Striker striker(Creature c, Player owner)");
		check(striker.contains("isBot(person)") && striker.contains("AiCompanion.serving(name)") && striker.contains("AiCompanion.owner(name)") && striker.contains("getParty()") && striker.contains("getMembers().contains(person)") && striker.contains("asSummon().getOwner()") && striker.contains("AiPuppet.ownerOf(c.getObjectId())"), "text: the facts - bot, service and its owner, the owner's party, a summon's master, the puppet's owner");
		check(block(brain, "class MobBrain extends AttackableAI").contains("struck(_puppet, attacker, true)") && block(brain, "class FolkBrain extends CreatureAI").contains("struck(_puppet, attacker, true)"), "text: both brains answer a hit through struck");
		check(block(brain, "static void install(AiPuppet.Puppet p)").contains("setIntentionActive()"), "text: the brain is put into the thought manager right after setAI (setIntentionActive -> startAITask)");
		check(block(puppet, "static String take(Player owner, Npc npc)").contains("take(owner, npc, false)"), "text: take of an NPC is the take of a non-epic");
		check(!puppet.contains("TODO") && !brain.contains("TODO") && !talk.contains("TODO"), "text: no TODO");
	}

	/**
	 * K2: the stop of the brain's task stands in a try; the finally gives the native AI (setAI(null)) and the flags of before back; the way
	 * home (teleToLocation) comes after the finally, not inside it, not inside the catch.
	 */
	static boolean releaseSafe(String remove)
	{
		final int tryAt = remove.indexOf("try");
		final int stopAt = remove.indexOf("stopAITask()");
		final int finallyAt = remove.indexOf("finally");
		if ((tryAt < 0) || (stopAt < tryAt) || (finallyAt < stopAt))
		{
			return false;
		}
		final String fin = block(remove.substring(finallyAt), "finally");
		final int finEnd = finallyAt + remove.substring(finallyAt).indexOf(fin) + fin.length();
		final int homeAt = remove.indexOf("teleToLocation(");
		return fin.contains("setAI(null)") && fin.contains("setRandomWalking(p.randomWalk)") && fin.contains("setCanReturnToSpawnPoint(p.canReturn)") && (homeAt > finEnd);
	}

	// ---------------------------------------------------------------- (c) the family: AiPuppet, AiPuppetBrain, AiPuppetTalk

	static final int FILE_LIMIT = 800;
	static final Pattern INNER = Pattern.compile("\\b(AiPuppetBrain|AiPuppetTalk|AiPuppetActs|AiPuppetSkills|AiPuppetChat|AiPuppetEpic)\\.");
	static final List<String> FAMILY = List.of("AiPuppet.java", "AiPuppetBrain.java", "AiPuppetTalk.java", "AiPuppetActs.java", "AiPuppetSkills.java", "AiPuppetChat.java", "AiPuppetEpic.java", "AiPuppetScene.java");

	/** The files of the module outside the family that name an inner file of the family ("File.java:line"). */
	static List<String> leaks(List<Path> files) throws Exception
	{
		final List<String> out = new ArrayList<>();
		for (Path f : files)
		{
			final String name = f.getFileName().toString();
			if (name.startsWith("AiPuppet"))
			{
				continue;
			}
			final String[] lines = read(f).split("\n", -1);
			for (int i = 0; i < lines.length; i++)
			{
				if (INNER.matcher(lines[i]).find())
				{
					out.add(name + ":" + (i + 1));
				}
			}
		}
		return out;
	}

	static void family(Path src) throws Exception
	{
		final List<Path> files = new ArrayList<>();
		try (DirectoryStream<Path> all = Files.newDirectoryStream(src, "*.java"))
		{
			for (Path f : all)
			{
				files.add(f);
			}
		}
		check(files.size() > 50, "family: the module read (" + files.size() + " files)");
		final List<String> leaked = leaks(files);
		check(leaked.isEmpty(), "family: outside AiPuppet*.java no AiPuppetBrain. / Talk. / Acts. / Skills. / Chat. / Epic." + (leaked.isEmpty() ? "" : " - " + leaked));
		for (String name : FAMILY)
		{
			final long lines = read(src.resolve(name)).lines().count();
			check(lines <= FILE_LIMIT, "family: " + name + " " + lines + " lines (<= " + FILE_LIMIT + ")");
		}
		// Corruption: a neighbour naming the brain is caught, the family itself is not.
		final Path tmp = Files.createTempDirectory("puppet_family");
		final Path neighbour = Files.writeString(tmp.resolve("AiVoice.java"), "class AiVoice\n{\n\tvoid x()\n\t{\n\t\tAiPuppetTalk.command(\"stoy\");\n\t}\n}\n");
		final Path own = Files.writeString(tmp.resolve("AiPuppetX.java"), "class AiPuppetX\n{\n\tvoid x()\n\t{\n\t\tAiPuppetBrain.kindOf(null);\n\t}\n}\n");
		final List<String> caught = leaks(List.of(neighbour, own));
		check(caught.equals(List.of("AiVoice.java:5")), "corruption: a neighbour calling AiPuppetTalk. is caught, a family file is not (" + caught + ")");
		Files.delete(neighbour);
		Files.delete(own);
		Files.delete(tmp);
	}
}
