package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ADR-0039 harness: the owner's quick orders without the model, without a server.
 * <ul>
 * <li>{@code AiPowersQuick.parse} on the lines of the game of 10.12 («Призови Волка», «Призови 5 Валков», «Prizovi Wolf», «Сотвори мне
 * Sword of Miracles», «bej Rugar») and around them: the longest root, the count, what / who, the address, the reflexive word, the code
 * phrases and the plain talk are no orders; {@code wanted} - a line naming a power goes to the agent;</li>
 * <li>{@code AiNpcNames} on the real {@code kb\npc_aliases.json} and {@code kb\npcs.json}: every English word of the dictionary is in a name,
 * 100-200 entries; «волк», «волка», «5 волков», «5 Валков», «Wolf» -> Wolf (the monster, never the pet), «кролик» -> Rabbit (no spawn),
 * «глазик» -> three options, «Карик» / «Карика» -> Karik by ear, «серого волка» -> Gray Wolf; no type the core cannot spawn, no siege
 * piece or world object for any dictionary word (review);</li>
 * <li>review: a quick root is a whole word (a * - a start), ordinary speech («summoner», «вызов принят», «вызови старшую») is no order;
 * the quick «бей» never at a player; «нет, серого» picks Gray Wolf;</li>
 * <li>{@code AiPowers.check} with the Russian names (the model's path too), the epics still incarnations;</li>
 * <li>{@code AiCompanionOrders}: the question «кого именно» and its answers (name, Russian, «второго», 1-3, «нет»), only from the one asked,
 * 60 s on a fake clock, a new order or «бей» replaces it; «бей» / «бей его» / «bej Rugar»;</li>
 * <li>by the text of the sources, each with a corruption: the order in AiCompanion.onOrder, the power step of the service only, the right by
 * the line as said, «asking» in the same line, the old NPC picker gone, the file sizes.</li>
 * </ul>
 * Run from a folder whose data\aibots\kb is a copy of kb\ (run.ps1). Argument: the project folder.
 */
public class QuickTest
{
	static int ok;
	static int bad;
	static final long T0 = 1_000_000_000L;
	static final String BOT = "Claude";
	static final String OWNER = "Hero";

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

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			run(Path.of(args[0]));
			System.out.println(bad == 0 ? "ALL OK, " + ok : "FAILED: " + bad + " of " + (ok + bad));
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("FAILED: exception after " + ok + " ok, " + bad + " failed");
		}
		System.exit(code);
	}

	static void run(Path project) throws Exception
	{
		AiPowers.load(project.resolve("kb").resolve("powers.json"));
		AiNpcNames.load(project.resolve("kb").resolve("npc_aliases.json"));
		catalog();
		parse();
		AiKb.load();
		check(AiKb.isReady(), "KB loaded");
		names(project);
		checks();
		orders();
		sources(project.resolve("src").resolve("aibots"));
	}

	static String err(AiPowers.Checked c)
	{
		return c.ok() ? "" : "(" + c.error() + ")";
	}

	// ---------------------------------------------------------------- the catalog

	static void catalog()
	{
		check(AiPowers.all().size() >= 26 && (AiPowers.skipped() == 0), "catalog loads with the quick roots (" + AiPowers.all().size() + " powers, " + AiPowers.skipped() + " skipped)");
		for (String verb : new String[] {"summon", "create", "kill", "killnear", "unsummon", "teleport", "level", "heal", "res", "buff"})
		{
			check(!AiPowers.quickRoots(verb).isEmpty(), "quick roots of " + verb + ": " + AiPowers.quickRoots(verb));
		}
		check(AiPowers.quickRoots("summon").containsAll(List.of("призови", "призвать", "призовите", "вызови", "prizovi", "summon")) && !AiPowers.quickRoots("summon").contains("вызов") && !AiPowers.quickRoots("summon").contains("призов"), "summon: призови / призвать / призовите / вызови / prizovi / summon, no «вызов» / «призов»");
		check(AiPowers.quickRoots("create").containsAll(List.of("сотвори", "создай", "sotvori", "create")), "create: сотвори / создай / sotvori / create");
		// ADR-0039 review: a root is a whole word, a * at its end - a start.
		check(AiPowersQuick.rootWord("summon", "summon") && !AiPowersQuick.rootWord("summoner", "summon") && !AiPowersQuick.rootWord("вызов", "вызови") && !AiPowersQuick.rootWord("health", "heal"), "rootWord: a whole word («summoner», «health» are not the roots)");
		check(AiPowersQuick.rootWord("уровень", "уров*") && AiPowersQuick.rootWord("призванных", "призв*") && !AiPowersQuick.rootWord("уро", "уров*") && !AiPowersQuick.rootWord("x", "*"), "rootWord: a root with * starts the word; a bare * fits nothing");
		for (String verb : new String[] {"gm", "adena", "sex", "remove", "class", "announce", "order", "say_as", "recruit", "dismiss"})
		{
			check(AiPowers.quickRoots(verb).isEmpty(), "no quick form: " + verb);
		}
		check(AiPowers.quickRoots(null).isEmpty() && AiPowers.quickRoots("nosuchverb").isEmpty(), "quickRoots: null / unknown verb -> empty");
		final List<String> all = new ArrayList<>();
		for (AiPowers.Power p : AiPowers.all())
		{
			all.addAll(AiPowers.quickRoots(p.verb()));
		}
		check(!all.contains("дай") && !all.contains("dai") && !all.contains("day") && !all.contains("give"), "no quick root «дай» (ordinary requests to the bot)");
	}

	// ---------------------------------------------------------------- the parse

	static boolean order(String line, String verb, String what, int count, String who)
	{
		final AiPowersQuick.Order o = AiPowersQuick.parse(line, BOT);
		final boolean good = (o != null) && o.verb().equals(verb) && o.what().equals(what) && (o.count() == count) && o.who().equals(who);
		check(good, "parse «" + line + "» -> " + verb + " / «" + what + "» / " + count + " / «" + who + "» (got " + o + ")");
		return good;
	}

	static void parse()
	{
		final int none = AiPowers.NO_COUNT;
		// The lines of the game of 10.12 (the model talked instead of the power).
		order("Призови Волка", "summon", "Волка", none, "");
		order("Призови 5 Валков", "summon", "Валков", 5, "");
		order("Prizovi Wolf", "summon", "Wolf", none, "");
		order("Сотвори мне Sword of Miracles", "create", "Sword of Miracles", none, "я");
		// Around them.
		order("Claude, призови пять волков", "summon", "волков", 5, "");
		order("эй, Claude, призови пожалуйста 3 штуки кролика", "summon", "кролика", 3, "");
		order("prizovi volka", "summon", "volka", none, "");
		order("вызови Карика", "summon", "Карика", none, "");
		order("Сотвори 100 Soulshot: No Grade", "create", "Soulshot No Grade", 100, "");
		order("sotvori mne 2 Healing Potion", "create", "Healing Potion", 2, "я");
		order("убей всех вокруг", "killnear", "", none, "");
		order("убей", "kill", "", none, "");
		order("убей его", "kill", "", none, "цель");
		order("ubej Gremlin", "kill", "", none, "Gremlin");
		order("вылечи меня", "heal", "", none, "я");
		order("исцели себя", "heal", "", none, "сама");
		order("телепортируй меня в Гиран", "teleport", "Гиран", none, "я");
		order("телепортни ко мне", "teleport", "ко мне", none, "");
		order("телепортни Vasya ко мне", "teleport", "ко мне", none, "Vasya");
		order("перенеси в Дион", "teleport", "Дион", none, "");
		order("bafni menya", "buff", "", none, "я");
		order("убери призванных", "unsummon", "", none, "");
		order("апни 40", "level", "", 40, "");
		order("подними уровень мне до 52", "level", "", 52, "я");
		order("воскреси его", "res", "", none, "цель");
		check(AiPowersQuick.parse("Claude", BOT) == null && AiPowersQuick.parse("", BOT) == null && AiPowersQuick.parse(null, BOT) == null, "parse: only the name / empty / null -> no order");
		// Not orders: the code phrases, reflexive words, plain talk, the ordinary requests and the instant commands of the bots.
		for (String line : new String[] {"бафнись", "набафайся", "телепортируйся в город", "апнись", "свободна", "Valar Morghulis", "позови старшую", "привет", "как дела?", "пойдём на охоту", "дай банку", "дай денег", "тп в город", "телепорт в город", "стой", "за мной", "ко мне", "сядь", "иди качайся", "мне бы волка", "а ты можешь призвать волка?", "не убивай его", "bej Rugar"})
		{
			check(AiPowersQuick.parse(line, BOT) == null, "parse «" + line + "» -> no quick order");
		}
		// ADR-0039 review: ordinary speech that started with a quick root before (the 4+ letters prefix rule).
		for (String line : new String[] {"health potion here", "healthy as a horse", "buffs are over", "buffer is in town", "killer of orcs", "killers everywhere", "summoner is weak", "summoners rule", "вызов принят", "вызовы приняты", "призовой фонд", "призвание у меня такое", "вызови старшую", "призови старшую", "vyzovi starshuyu", "убийца рядом", "уровень у меня 40", "развеялся туман", "оживился"})
		{
			check(AiPowersQuick.parse(line, BOT) == null, "ordinary speech «" + line + "» -> no quick order");
		}
		check(AiCompanionOrders.decide(BOT, OWNER, "вызови старшую", true, true, false, T0).kind() != AiCompanionOrders.Kind.POWER, "decide «вызови старшую» -> not the power summon");
		order("вызови волка", "summon", "волка", none, "");
		order("призовите 2 волков", "summon", "волков", 2, "");
		order("призвать волка", "summon", "волка", none, "");
		order("summon Wolf", "summon", "Wolf", none, "");
		order("heal me", "heal", "", none, "я");
		order("buff me", "buff", "", none, "я");
		order("kill all", "killnear", "", none, "");
		order("убейте его", "kill", "", none, "цель");
		order("поставь уровня 30", "level", "", 30, "");
		order("отпусти призванных", "unsummon", "", none, "");
		check(AiPowersQuick.number("5") == 5 && AiPowersQuick.number("пять") == 5 && AiPowersQuick.number("pyat") == 5 && AiPowersQuick.number("five") == 5 && AiPowersQuick.number("волков") == -1, "number: digits and words");
		check(AiPowersQuick.number("99999999999") == AiPowers.COUNT_MAX, "number: a huge one is cut to the plan grammar's limit (the check refuses it by the range)");
		check(AiPowersQuick.reflexive("бафнись") && AiPowersQuick.reflexive("телепортируйся") && !AiPowersQuick.reflexive("бафни") && !AiPowersQuick.reflexive("вызови"), "reflexive: the companion's own action");
		// To the agent, not to the talk: a line that names a power.
		check(AiPowersQuick.wanted("а можешь призвать волка?") && AiPowersQuick.wanted("сотвори мне меч") && AiPowersQuick.wanted("Призови 5 Валков"), "wanted: a line naming a power");
		check(!AiPowersQuick.wanted("привет, как дела") && !AiPowersQuick.wanted("пошли гулять"), "wanted: plain talk names no power");
		check(!AiPowersQuick.wanted("команда админ"), "wanted: the gm card alone is not a power line");
		check(!AiPowersQuick.forAgent(null, OWNER, "призови волка"), "forAgent: no bot - no (the right asked inside)");
		AiCompanion.setPowers(true, "quick test");
		check(!AiPowersQuick.forAgent(null, OWNER, "призови волка"), "forAgent: the mode on, no bot - still no");
		AiCompanion.setPowers(false, "quick test");
	}

	// ---------------------------------------------------------------- the names

	/** The en words of the dictionary that are no word of a name, and the roots not in lower case or with yo. */
	static List<String> missing(List<AiNpcNames.Alias> aliases, Set<String> nameWords)
	{
		final List<String> out = new ArrayList<>();
		for (AiNpcNames.Alias a : aliases)
		{
			for (String en : a.en())
			{
				if (!nameWords.contains(en))
				{
					out.add(en);
				}
			}
			for (String r : a.ru())
			{
				if (!r.equals(r.toLowerCase()) || r.contains("ё") || r.isBlank())
				{
					out.add("root " + r);
				}
			}
		}
		return out;
	}

	/** A found NPC (exact or an option) of a type never summoned. */
	static boolean excluded(AiNpcNames.Found f)
	{
		return ((f.exact() != null) && AiNpcNames.NOT_SPAWNED.contains(f.exact().type())) || f.options().stream().anyMatch(o -> AiNpcNames.NOT_SPAWNED.contains(o.type()));
	}

	static AiKb.Npc exact(String what)
	{
		return AiNpcNames.find(what).exact();
	}

	static void names(Path project) throws Exception
	{
		final List<AiNpcNames.Alias> aliases = AiNpcNames.aliases();
		check((aliases.size() >= 100) && (aliases.size() <= 200), "dictionary: " + aliases.size() + " entries (100-200)");
		final Set<String> nameWords = new HashSet<>();
		int kbNpcs = 0;
		for (AiKb.Npc npc : AiKb.npcs())
		{
			kbNpcs++;
			if (!AiNpcNames.NOT_SPAWNED.contains(npc.type()))
			{
				nameWords.addAll(List.of(AiKb.norm(npc.name()).split(" ")));
			}
		}
		check(kbNpcs > 6000, "AiKb.npcs(): every NPC of the KB, spawned or not (" + kbNpcs + ")");
		final List<String> missing = missing(aliases, nameWords);
		int roots = 0;
		for (AiNpcNames.Alias a : aliases)
		{
			roots += a.ru().size();
		}
		check(missing.isEmpty(), "dictionary: every en word is a word of a name of kb\\npcs.json, roots lower case without yo (" + roots + " roots)" + (missing.isEmpty() ? "" : " - " + missing));
		check(missing(List.of(new AiNpcNames.Alias(List.of("волк"), List.of("wolf", "zzqx")), new AiNpcNames.Alias(List.of("Ёж"), List.of("wolf"))), nameWords).equals(List.of("zzqx", "root Ёж")), "corruption: an en word not in the names and a root in upper case / with yo are listed");
		// The owner's examples.
		for (String w : new String[] {"волк", "волка", "5 волков", "5 Валков", "Валков", "Wolf", "wolf", "Волк", "volka", "мне волка"})
		{
			final AiKb.Npc npc = exact(w);
			check((npc != null) && (npc.id() == 20120) && npc.name().equals("Wolf") && npc.type().equals("Monster"), "«" + w + "» -> Wolf 20120 (the monster, not the pet 12077) " + npc);
		}
		for (String w : new String[] {"кролик", "кролика", "Rabbit", "krolika"})
		{
			final AiKb.Npc npc = exact(w);
			check((npc != null) && npc.name().equals("Rabbit") && (npc.id() == 20002) && (npc.x() == 0), "«" + w + "» -> Rabbit 20002 (no spawn in the KB) " + npc);
		}
		for (String w : new String[] {"Карик", "Карика", "кариком", "Karik"})
		{
			final AiKb.Npc npc = exact(w);
			check((npc != null) && npc.name().equals("Karik") && (npc.id() == 20629), "«" + w + "» -> Karik 20629 (the spawned of two, by ear) " + npc);
		}
		for (String w : new String[] {"серого волка", "серый волк", "Gray Wolf", "seryi volk"})
		{
			final AiKb.Npc npc = exact(w);
			check((npc != null) && npc.name().equals("Gray Wolf"), "«" + w + "» -> Gray Wolf " + npc);
		}
		final AiNpcNames.Found eye = AiNpcNames.find("глазик");
		check((eye.exact() == null) && (eye.options().size() == AiNpcNames.OPTIONS) && (eye.total() > AiNpcNames.OPTIONS), "«глазик» -> no exact, " + AiNpcNames.OPTIONS + " options of " + eye.total() + ": " + AiNpcNames.names(eye.options()));
		boolean twoWords = true;
		for (AiKb.Npc npc : eye.options())
		{
			twoWords &= AiKb.norm(npc.name()).split(" ").length == 2 && AiKb.norm(npc.name()).contains("eye");
		}
		check(twoWords && AiNpcNames.names(eye.options()).equals(List.of("Evil Eye", "Hungry Eye", "Magical Eye")), "«глазик»: the options - the fewest words, the spawned, by the alphabet " + AiNpcNames.names(eye.options()));
		check(AiNpcNames.find("Orc Archer").exact().id() == 20006, "«Orc Archer» -> 20006 (the exact English name)");
		check(AiNpcNames.find("Qwzxv Plorbnik").exact() == null && AiNpcNames.find("Qwzxv Plorbnik").options().isEmpty() && (AiNpcNames.find("").total() == 0) && (AiNpcNames.find(null).total() == 0), "unknown / empty / null -> nothing");
		check(AiNpcNames.find("рядом мне").total() == 0, "filler only -> nothing");
		// The types the core cannot spawn are never found.
		int petsSeen = 0;
		int petsFound = 0;
		for (AiKb.Npc npc : AiKb.npcs())
		{
			if (AiNpcNames.NOT_SPAWNED.contains(npc.type()) && (petsSeen < 40))
			{
				petsSeen++;
				final AiNpcNames.Found f = AiNpcNames.find(npc.name());
				if (((f.exact() != null) && AiNpcNames.NOT_SPAWNED.contains(f.exact().type())) || f.options().stream().anyMatch(o -> AiNpcNames.NOT_SPAWNED.contains(o.type())))
				{
					petsFound++;
				}
			}
		}
		check((petsSeen == 40) && (petsFound == 0), "40 names of pets / servitors / effect points: none found as such (" + petsFound + ")");
		check(AiNpcNames.NOT_SPAWNED.containsAll(List.of("Pet", "BabyPet", "Servitor", "Decoy", "Trap", "EffectPoint", "TamedBeast")), "NOT_SPAWNED: the types of Spawn.java (Pet, Decoy, Trap; summons; no template constructor)");
		// ADR-0039 review: the siege pieces and world objects are never candidates; the town folk stay.
		check(AiNpcNames.NOT_SPAWNED.containsAll(List.of("Artefact", "ControlTower", "FlameTower", "BroadcastingTower", "FlyTerrainObject", "Defender")), "NOT_SPAWNED: the siege pieces and world objects (Artefact, ControlTower, FlameTower, BroadcastingTower, FlyTerrainObject, Defender)");
		final List<String> kept = List.of("Monster", "Folk", "Merchant", "Guard", "Doorman", "CastleDoorman", "ClanHallDoorman", "Teleporter", "Warehouse", "Trainer", "RaidBoss", "GrandBoss", "Chest");
		check(kept.stream().noneMatch(AiNpcNames.NOT_SPAWNED::contains), "NOT_SPAWNED: the monsters, the town folk, guards, doormen, teleporters stay " + kept);
		final List<String> heardWords = new ArrayList<>();
		for (AiNpcNames.Alias a : aliases)
		{
			heardWords.addAll(a.ru());
			heardWords.addAll(a.en());
		}
		for (AiKb.Npc npc : AiKb.npcs())
		{
			if (AiNpcNames.NOT_SPAWNED.contains(npc.type()))
			{
				heardWords.add(npc.name());
				heardWords.addAll(List.of(AiKb.norm(npc.name()).split(" ")));
			}
		}
		final List<String> leaks = new ArrayList<>();
		for (String w : heardWords)
		{
			final AiNpcNames.Found f = AiNpcNames.find(w);
			if (excluded(f))
			{
				leaks.add(w);
			}
		}
		check((heardWords.size() > 1000) && leaks.isEmpty(), "every dictionary word (ru and en) and every name / word of an excluded type (" + heardWords.size() + "): no candidate of an excluded type " + leaks);
		AiKb.Npc artefact = null;
		for (AiKb.Npc npc : AiKb.npcs())
		{
			if ("Artefact".equals(npc.type()))
			{
				artefact = npc;
				break;
			}
		}
		check((artefact != null) && excluded(new AiNpcNames.Found(artefact, List.of(), 1)) && excluded(new AiNpcNames.Found(null, List.of(exact("Wolf"), artefact), 2)), "corruption: an Artefact found exactly or among the options is caught " + artefact);
		// The rules of a root and of the ear.
		check(AiNpcNames.rootOf("волков", "волк") && !AiNpcNames.rootOf("волков", "вол") && AiNpcNames.rootOf("лис", "лис") && !AiNpcNames.rootOf("лист", "лис"), "rootOf: 4+ letters start a word, shorter - the whole word");
		check(AiNpcNames.by("krk", "krk") && AiNpcNames.by("krkm", "krk") && !AiNpcNames.by("kr", "kr") && !AiNpcNames.by("krkmn", "krk"), "by ear: the same consonants (3+) or one ending more");
		// The answer to «кого именно».
		check(AiNpcNames.pointed(List.of("Gray Wolf", "Kasha Wolf", "Wolf"), "серого").equals(List.of(0)), "pointed: «серого» -> Gray Wolf");
		check(AiNpcNames.pointed(List.of("Gray Wolf", "Kasha Wolf", "Wolf"), "волка").size() == 3, "pointed: «волка» fits all three - no answer by itself");
	}

	// ---------------------------------------------------------------- the check of a power with the Russian names

	static void checks()
	{
		final AiPowers.Facts facts = new AiPowers.Facts(80, List.of(), OWNER, "Vasya", "HUMAN", 100);
		AiPowers.Checked c = AiPowers.check("summon", "Валков", 5, "", facts);
		check(c.ok() && (c.call().id() == 20120) && (c.call().count() == 5) && c.call().what().equals("Wolf"), "check summon «Валков» x5 -> Wolf 20120, canonical «Wolf» " + err(c));
		final AiPowers.Call back = c.ok() ? AiPowers.unpack(AiPowers.pack(c.call()), facts) : null;
		check((back != null) && (back.id() == 20120) && (back.count() == 5), "pack / unpack of the Russian name: the same call");
		c = AiPowers.check("summon", "кролика", AiPowers.NO_COUNT, "", facts);
		check(c.ok() && (c.call().id() == 20002) && (c.call().count() == 1), "check summon «кролика» -> Rabbit without a spawn, one " + err(c));
		c = AiPowers.check("summon", "Карика", 1, "", facts);
		check(c.ok() && (c.call().id() == 20629), "check summon «Карика» -> Karik by ear " + err(c));
		c = AiPowers.check("summon", "глазик", 1, "", facts);
		check(!c.ok() && c.error().contains("несколько похожих") && c.error().contains("Evil Eye") && c.error().contains("всего"), "check summon «глазик» -> several, with the options and the total " + err(c));
		c = AiPowers.check("summon", "Qwzxv Plorbnik", 1, "", facts);
		check(!c.ok() && c.error().contains("нет в справке"), "check summon: an unknown name -> error " + err(c));
		c = AiPowers.check("summon", "Антарас", 1, "", facts);
		check(c.ok() && (AiPuppet.epicDouble(c.call().id()) == 50203) && c.call().shown().contains(AiPowersCheck.INCARNATION), "check summon «Антарас» -> still the incarnation " + err(c));
		c = AiPowers.check("summon", "Антарас", 2, "", facts);
		check(!c.ok() && c.error().contains(AiPowersCheck.ONE_INCARNATION), "check summon «Антарас» x2 -> one incarnation only " + err(c));
		c = AiPowers.check("summon", "Wolf", 11, "", facts);
		check(!c.ok(), "check summon Wolf x11 -> out of range " + err(c));
		c = AiPowers.check("teleport", "Giran", 0, "", facts);
		check(c.ok() && (c.call().at() != null), "check teleport Giran still works (the NPC names of a place through AiNpcNames.names) " + err(c));
	}

	// ---------------------------------------------------------------- the orders: the question and its answer on a fake clock

	static void orders()
	{
		AiCompanionOrders.Decision d = AiCompanionOrders.decide(BOT, OWNER, "Призови Волка", true, true, false, T0);
		check((d.kind() == AiCompanionOrders.Kind.POWER) && d.verb().equals("summon") && d.what().equals("Волка") && d.mayAsk(), "decide «Призови Волка» with the right -> POWER summon, may ask " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "Призови Волка", false, true, false, T0);
		check(d.kind() == AiCompanionOrders.Kind.NONE, "decide «Призови Волка» without the right -> nothing (the line goes on) " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "бафнись", true, true, false, T0);
		check(d.kind() == AiCompanionOrders.Kind.NONE, "decide «бафнись» -> the code phrase, not the power buff " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "свободна", true, true, false, T0);
		check(d.kind() == AiCompanionOrders.Kind.NONE, "decide «свободна» -> the code phrase " + d);
		// The question.
		final AiNpcNames.Found unclear = AiCompanionOrders.unclear("summon", "глазик");
		check((unclear != null) && (unclear.options().size() == 3), "unclear summon «глазик» -> three names to ask about");
		check(AiCompanionOrders.unclear("summon", "волка") == null && AiCompanionOrders.unclear("create", "глазик") == null && AiCompanionOrders.unclear("heal", "") == null, "unclear: an exact name, not an NPC power, no name -> no question");
		final List<String> names = AiNpcNames.names(unclear == null ? List.of() : unclear.options());
		final String q = AiCompanionOrders.question(names, unclear == null ? 0 : unclear.total());
		check(q.equals("Кого именно: Evil Eye, Hungry Eye или Magical Eye? Похожих всего " + (unclear == null ? 0 : unclear.total()) + "."), "question: " + q);
		check(AiCompanionOrders.question(List.of("Gray Wolf", "Kasha Wolf"), 2).equals("Кого именно: Gray Wolf или Kasha Wolf?"), "question of two, all shown");
		ask(names, T0);
		check(AiCompanionOrders.asking(BOT, T0 + 1000) && AiCompanionOrders.asking("claude", T0 + 60_000), "asking: within 60 s (any case of the name)");
		check(!AiCompanionOrders.asking(BOT, T0 + 60_001) && !AiCompanionOrders.asking("Orard", T0 + 1000), "asking: not after 60 s, not another bot");
		d = AiCompanionOrders.decide(BOT, "Stranger", "второго", true, true, false, T0 + 2000);
		check((d.kind() == AiCompanionOrders.Kind.NONE) && AiCompanionOrders.asking(BOT, T0 + 2000), "an answer of another player -> nothing, the question waits " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "а что это за место?", true, true, false, T0 + 3000);
		check((d.kind() == AiCompanionOrders.Kind.NONE) && AiCompanionOrders.asking(BOT, T0 + 3000), "another line of the owner -> nothing, the question waits " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "второго", false, true, false, T0 + 5000);
		check((d.kind() == AiCompanionOrders.Kind.POWER) && d.verb().equals("summon") && d.what().equals(names.get(1)) && !d.mayAsk() && (d.count() == 1), "«второго» -> the second name, the count kept, no new question " + d);
		check(!AiCompanionOrders.asking(BOT, T0 + 5000), "answered -> no question");
		ask(names, T0);
		d = AiCompanionOrders.decide(BOT, OWNER, "второго", true, true, false, T0 + 60_001);
		check((d.kind() == AiCompanionOrders.Kind.NONE) && !AiCompanionOrders.asking(BOT, T0 + 60_001), "an answer after 60 s -> nothing, the question gone " + d);
		ask(names, T0);
		d = AiCompanionOrders.decide(BOT, OWNER, "нет", true, true, false, T0 + 1000);
		check((d.kind() == AiCompanionOrders.Kind.DECLINED) && !AiCompanionOrders.asking(BOT, T0 + 1000), "«нет» -> declined, the question gone " + d);
		ask(names, T0);
		d = AiCompanionOrders.decide(BOT, OWNER, "Призови кролика", true, true, false, T0 + 1000);
		check((d.kind() == AiCompanionOrders.Kind.POWER) && d.what().equals("кролика") && d.mayAsk() && !AiCompanionOrders.asking(BOT, T0 + 1000), "a new order replaces the question " + d);
		ask(names, T0);
		d = AiCompanionOrders.decide(BOT, OWNER, "бей Rugar", true, true, false, T0 + 1000);
		check((d.kind() == AiCompanionOrders.Kind.ATTACK) && d.what().equals("Rugar") && !AiCompanionOrders.asking(BOT, T0 + 1000), "«бей Rugar» replaces the question " + d);
		// choice.
		final List<String> three = List.of("Evil Eye", "Hungry Eye", "Magical Eye");
		check(AiCompanionOrders.choice(three, "первый") == 0 && AiCompanionOrders.choice(three, "второго") == 1 && AiCompanionOrders.choice(three, "третьего") == 2, "choice: первый / второго / третьего");
		check(AiCompanionOrders.choice(three, "1") == 0 && AiCompanionOrders.choice(three, "3") == 2 && AiCompanionOrders.choice(three, "4") == AiCompanionOrders.NOT_ANSWER, "choice: 1-3, a number past the options is no answer");
		check(AiCompanionOrders.choice(three, "vtorogo") == 1 && AiCompanionOrders.choice(three, "second") == 1, "choice: translit and English ordinals");
		check(AiCompanionOrders.choice(three, "Hungry Eye") == 1 && AiCompanionOrders.choice(three, "magical eye") == 2 && AiCompanionOrders.choice(three, "hungry") == 1, "choice: a name, any case, a word of it");
		check(AiCompanionOrders.choice(List.of("Gray Wolf", "Kasha Wolf", "Wolf"), "серого") == 0, "choice: a Russian word through the dictionary");
		check(AiCompanionOrders.choice(three, "нет") == AiCompanionOrders.NO && AiCompanionOrders.choice(three, "никого") == AiCompanionOrders.NO && AiCompanionOrders.choice(three, "no") == AiCompanionOrders.NO, "choice: «нет», «никого», «no»");
		// ADR-0039 review: an option pointed to wins over «нет» around it.
		final List<String> wolves = List.of("Gray Wolf", "Kasha Wolf", "Wolf");
		check(AiCompanionOrders.choice(wolves, "нет, серого") == 0 && AiCompanionOrders.choice(wolves, "Нет. Серого!") == 0, "choice: «нет, серого» -> Gray Wolf (the pointer, not a refusal)");
		check(AiCompanionOrders.choice(three, "нет, второго") == 1 && AiCompanionOrders.choice(three, "нет, 3") == 2 && AiCompanionOrders.choice(three, "no, hungry eye") == 1, "choice: «нет, второго», «нет, 3», «no, hungry eye» -> the option");
		check(AiCompanionOrders.choice(wolves, "нет") == AiCompanionOrders.NO && AiCompanionOrders.choice(wolves, "никого") == AiCompanionOrders.NO && AiCompanionOrders.choice(wolves, "нет, никого") == AiCompanionOrders.NO, "choice: «нет», «никого», «нет, никого» -> NO");
		check(AiCompanionOrders.choice(wolves, "нет, волка") == AiCompanionOrders.NO, "choice: «нет, волка» (all three fit) -> NO, nothing pointed");
		AiCompanionOrders.ask(BOT, new AiCompanionOrders.Which(OWNER, "summon", 2, "", wolves, T0));
		d = AiCompanionOrders.decide(BOT, OWNER, "нет, серого", true, true, false, T0 + 1000);
		check((d.kind() == AiCompanionOrders.Kind.POWER) && d.what().equals("Gray Wolf") && (d.count() == 2), "decide «нет, серого» to the question -> POWER summon Gray Wolf x2 " + d);
		check(AiCompanionOrders.choice(three, "глаз") == AiCompanionOrders.NOT_ANSWER && AiCompanionOrders.choice(three, "как дела") == AiCompanionOrders.NOT_ANSWER && AiCompanionOrders.choice(List.of(), "1") == AiCompanionOrders.NOT_ANSWER && AiCompanionOrders.choice(three, null) == AiCompanionOrders.NOT_ANSWER, "choice: all fit / talk / no options / null -> no answer");
		// «бей».
		check("".equals(AiCompanionOrders.attackTarget("бей", BOT)) && "".equals(AiCompanionOrders.attackTarget("бей его", BOT)) && "".equals(AiCompanionOrders.attackTarget("Claude, бей цель", BOT)), "attack: «бей», «бей его», «Claude, бей цель» -> the owner's target");
		check("Rugar".equals(AiCompanionOrders.attackTarget("bej Rugar", BOT)) && "Rugar".equals(AiCompanionOrders.attackTarget("бей Rugar", BOT)) && "Gray Wolf".equals(AiCompanionOrders.attackTarget("attack Gray Wolf", BOT)), "attack: «bej Rugar» (the line of 10.12), «бей Rugar», «attack Gray Wolf»");
		check(AiCompanionOrders.attackTarget("не бей", BOT) == null && AiCompanionOrders.attackTarget("убей Rugar", BOT) == null && AiCompanionOrders.attackTarget("бей его когда он подойдёт ко мне", BOT) == null && AiCompanionOrders.attackTarget("бейся", BOT) == null, "attack: «не бей», «убей» (a power), a long line, «бейся» -> not an attack order");
		d = AiCompanionOrders.decide(BOT, OWNER, "бей Rugar", false, false, false, T0);
		check(d.kind() == AiCompanionOrders.Kind.NONE, "«бей Rugar» from one the companion does not obey -> nothing " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "bej Rugar", false, true, false, T0);
		check((d.kind() == AiCompanionOrders.Kind.ATTACK) && d.what().equals("Rugar"), "«bej Rugar» without the mode of powers -> ATTACK (an order, no power) " + d);
		// ADR-0039 review: the quick «бей» never at a player (a live one or a bot) - the line goes on to the model.
		d = AiCompanionOrders.decide(BOT, OWNER, "bej Rugar", false, true, true, T0);
		check(d.kind() == AiCompanionOrders.Kind.NONE, "«bej Rugar», Rugar a player / bot -> nothing (the model decides) " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "бей его", true, true, true, T0);
		check(d.kind() == AiCompanionOrders.Kind.NONE, "«бей его», the owner's target a player -> nothing " + d);
		d = AiCompanionOrders.decide(BOT, OWNER, "бей", true, true, false, T0);
		check((d.kind() == AiCompanionOrders.Kind.ATTACK) && d.what().isEmpty(), "«бей», the owner's target an NPC -> ATTACK at his target " + d);
		ask(names, T0);
		d = AiCompanionOrders.decide(BOT, OWNER, "бей Vasya", true, true, true, T0 + 1000);
		check((d.kind() == AiCompanionOrders.Kind.NONE) && AiCompanionOrders.asking(BOT, T0 + 1000), "«бей Vasya» (a player) while asking -> nothing, the question waits " + d);
		AiCompanionOrders.decide(BOT, OWNER, "нет", true, true, false, T0 + 1000);
		check(AiCompanionOrders.decide(null, OWNER, "бей", true, true, false, T0).kind() == AiCompanionOrders.Kind.NONE && AiCompanionOrders.decide(BOT, OWNER, null, true, true, false, T0).kind() == AiCompanionOrders.Kind.NONE, "decide: null bot / line -> nothing");
	}

	static void ask(List<String> names, long at)
	{
		AiCompanionOrders.ask(BOT, new AiCompanionOrders.Which(OWNER, "summon", 1, "", names, at));
	}

	// ---------------------------------------------------------------- the sources

	/** The body of the method whose signature starts with {@code signature} (up to the closing brace at one tab). */
	static String body(String text, String signature)
	{
		final int at = text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final Matcher m = Pattern.compile("\\n\\t\\}\\r?\\n").matcher(text);
		return m.find(at) ? text.substring(at, m.end()) : text.substring(at);
	}

	/** In onOrder: the answers of the service, then at once the orders (nothing between but the return). */
	static boolean ordersAfterAnswer(String onOrder)
	{
		final int answer = onOrder.indexOf("if (AiCompanionService.answer(bot, me, speaker, text))");
		final int orders = onOrder.indexOf("if (AiCompanionOrders.heard(bot, me, speaker, text))");
		if ((answer < 0) || (orders < answer))
		{
			return false;
		}
		final String between = onOrder.substring(answer, orders).replaceAll("if \\(AiCompanionService\\.answer\\(bot, me, speaker, text\\)\\)", "").replaceAll("[\\s{}]", "").replace("returntrue;", "");
		return between.isEmpty() && (onOrder.indexOf("phrase(text, bot.getName())") > orders);
	}

	/** The quick power runs only through the power step of the service, after the same check as the model's step. */
	static boolean onlyPowerStep(String power)
	{
		return power.contains("AiPowers.check(") && power.contains("AiCompanionService.powerStep(bot, step)") && power.contains("AiPowers.pack(call)") && !power.contains("AiPowersBody.") && !power.contains("AiPowersWorld.") && !power.contains("AiCompanionService.execute") && (power.indexOf("AiPowers.check(") < power.indexOf("AiCompanionService.powerStep("));
	}

	/** The quick «бей» is never at a player: the flag computed in heard from the target and the name, and honored by decide. */
	static boolean noPvp(String decide, String heard, String foePlayer)
	{
		return decide.contains("if ((foe != null) && !foePlayer)") && heard.contains("decide(bot.getName(), owner, text, right, obeys, (foe != null) && foePlayer(bot, speaker, foe), System.currentTimeMillis())") && foePlayer.contains("final WorldObject target = owner.getTarget();") && foePlayer.contains("return (target != null) && target.isPlayer();") && foePlayer.contains("return (bot.findPlayer(foe) != null) || (AiBotManager.getInstance().getBot(foe) != null);");
	}

	static void sources(Path src) throws Exception
	{
		final String facade = Files.readString(src.resolve("AiCompanion.java"), StandardCharsets.UTF_8);
		final String onOrder = body(facade, "static boolean onOrder(");
		check(ordersAfterAnswer(onOrder), "AiCompanion.onOrder: AiCompanionOrders.heard right after AiCompanionService.answer, before the code phrases");
		check(!ordersAfterAnswer(onOrder.replace("if (AiCompanionOrders.heard(bot, me, speaker, text))", "if (AiWeb.x())\n\t\t{\n\t\t}\n\t\tif (AiCompanionOrders.heard(bot, me, speaker, text))")), "corruption: something between the answers and the orders is caught");
		check(!ordersAfterAnswer(onOrder.replace("AiCompanionOrders.heard(bot, me, speaker, text)", "AiCompanionOrders.heard(bot, me, speaker, heard)")), "corruption: the orders on another line is caught");
		check(!facade.contains("private static void mode(") && facade.contains("AiCompanionOrders.mode(sender, ph);"), "AiCompanion: the mode phrases moved to AiCompanionOrders.mode");
		final String orders = Files.readString(src.resolve("AiCompanionOrders.java"), StandardCharsets.UTF_8);
		final String power = body(orders, "private static void power(");
		check(onlyPowerStep(power), "AiCompanionOrders.power: AiPowers.check, then AiCompanionService.powerStep only (no direct execution)");
		check(!onlyPowerStep(power.replace("AiCompanionService.powerStep(bot, step)", "AiPowersBody.run(bot, owner, call, r -> {})")), "corruption: a direct AiPowersBody.run is caught");
		check(!onlyPowerStep(power.replace("AiPowers.check(", "AiPowers.trust(")), "corruption: no check is caught");
		final String heard = body(orders, "static boolean heard(");
		check(heard.contains("AiCompanion.powersFor(bot, owner, text)") && (count(orders, "AiCompanion\\.powersFor\\(") == 1), "AiCompanionOrders.heard: the right by the line as said, once");
		check(!"AiCompanion.powersFor(bot, owner, AiTranslit.read(text))".contains("AiCompanion.powersFor(bot, owner, text)"), "corruption: the right by a translated line is caught");
		check(!orders.contains("AiPowers.NEVER") && !orders.contains("admin_"), "AiCompanionOrders: no GM command, the NEVER list untouched");
		final String decide = body(orders, "static Decision decide(");
		final String foePlayer = body(orders, "static boolean foePlayer(");
		check(noPvp(decide, heard, foePlayer), "AiCompanionOrders: the quick «бей» only at an NPC - heard asks foePlayer (the owner's target isPlayer, a player online, a bot), decide leaves such a line");
		check(!noPvp(decide, heard.replace("(foe != null) && foePlayer(bot, speaker, foe)", "false"), foePlayer), "corruption: heard without the player check is caught");
		check(!noPvp(decide.replace("(foe != null) && !foePlayer", "foe != null"), heard, foePlayer), "corruption: decide ignoring the flag is caught");
		check(!noPvp(decide, heard, foePlayer.replace("target.isPlayer()", "target.isMonster()")), "corruption: the target check by another type is caught");
		check(!noPvp(decide, heard, foePlayer.replace("|| (AiBotManager.getInstance().getBot(foe) != null)", "")), "corruption: a bot by name not checked is caught");
		final String service = Files.readString(src.resolve("AiCompanionService.java"), StandardCharsets.UTF_8);
		final String asking = body(service, "static boolean asking(AiBot bot, long now)");
		final Matcher ret = Pattern.compile("return [^\\r\\n]*;").matcher(asking);
		check(ret.find() && ret.group().contains("run.powerYes.waiting(now)") && ret.group().contains("|| AiCompanionOrders.asking(bot, now)"), "AiCompanionService.asking: «кого именно» in the same return line");
		check(!"return (run != null) && (run.powerYes.waiting(now) || run.strong.waiting(now));".contains("AiCompanionOrders.asking"), "corruption: the line without the question is caught");
		final String check = Files.readString(src.resolve("AiPowersCheck.java"), StandardCharsets.UTF_8);
		final String npcBranch = check.substring(Math.max(0, check.indexOf("case \"npc\":")), Math.max(0, check.indexOf("case \"class\":")));
		check(npcBranch.contains("AiNpcNames.find(whatText)") && !npcBranch.contains("AiKb.findNpcs(") && npcBranch.contains("epicsNamed(whatText)") && !check.contains("pickNpc(") && !check.contains("npcNames("), "AiPowersCheck: the NPC of a power through AiNpcNames, the epics first, the old picker gone");
		check(!"final List<AiKb.Npc> found = AiKb.findNpcs(whatText, 6);".contains("AiNpcNames.find("), "corruption: the old spawned-only search is caught");
		final String powers = Files.readString(src.resolve("AiPowers.java"), StandardCharsets.UTF_8);
		check(body(powers, "static synchronized void load()").contains("AiNpcNames.reload()"), "AiPowers.load: the dictionary reread with the catalog (//aibot reload)");
		check(powers.contains("record Power(String verb, String title, String help, List<String> keys, String what, String count, String who, String whoDefault, boolean danger, int near, String run)"), "AiPowers.Power: the record unchanged");
		for (String file : new String[] {"AiCompanion.java", "AiCompanionService.java", "AiCompanionOrders.java", "AiCompanionWords.java", "AiPowers.java", "AiPowersCheck.java", "AiPowersQuick.java", "AiNpcNames.java"})
		{
			final int lines = Files.readAllLines(src.resolve(file), StandardCharsets.UTF_8).size();
			check(lines <= 800, "size: " + file + " has " + lines + " lines (limit 800)");
		}
		check(Files.readAllLines(src.resolve("AiPowersCheck.java"), StandardCharsets.UTF_8).size() <= 766, "size: AiPowersCheck did not grow (766 before)");
	}

	static int count(String text, String regex)
	{
		final Matcher m = Pattern.compile(regex).matcher(text);
		int n = 0;
		while (m.find())
		{
			n++;
		}
		return n;
	}
}
