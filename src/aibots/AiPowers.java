/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Storyteller powers of a companion (ADR-0037, section 7): the catalog kb\powers.json, the cards for the model, the check of the
 * arguments against the KB, the "yes" wait for the dangerous ones, the "never" list of GM commands and the journal.
 * Logic only: no Mobius core calls (KB, JDK, module data). The execution is AiPowersBody.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The powers of the storyteller: what a serving companion may change in the world on her owner's word (ADR-0037, section 7).
 * <ul>
 * <li>{@code kb\powers.json} ({@code "format": 1}): verb, title, one line for the model, keywords, argument type, count range, who it
 * acts on, "dangerous" (waits for the owner's "yes"), how near the owner must be, how it runs ({@code builtin:<name>} or
 * {@code admin:<command template>}). No file / broken file / newer format - no powers and a warning.</li>
 * <li>The cards that fit the owner's line go into the user prompt as their own block ({@link #promptBlock}); {@code gm} is always the
 * last card.</li>
 * <li>{@link #check} parses and checks the model's arguments against the KB (items, NPCs, places, classes): a miss or several close
 * names come back as an error with the variants, so the model can correct itself.</li>
 * <li>{@link #NEVER}: GM commands no power may run (bans, jail, kicks, disconnects, access levels, server stop / restart, the bots' own
 * command); {@link #denied} is checked here and again right before the execution.</li>
 * </ul>
 */
final class AiPowers
{
	private static final Logger LOGGER = Logger.getLogger(AiPowers.class.getName());
	/** The newest catalog format this code reads. */
	static final int FORMAT = 1;
	static final String FILE = "powers.json";
	/** Cards put into one request at most, the {@code gm} card included. */
	static final int MAX_CARDS = 8;
	static final String GM_VERB = "gm";
	/** The count the model did not give. */
	static final int NO_COUNT = -1;
	/** How long a dangerous power waits for the owner's "yes", ms. */
	static final long WAIT_YES_MS = 60_000L;
	/** Longest text of an announcement / a GM command, characters. */
	static final int TEXT_MAX = 200;
	/** {@link Call#text} of a teleport "to the owner": the point is the owner's place at the execution. */
	static final String TO_OWNER = "@owner";
	/** Name of the class-count range bound replaced by {@link Facts#maxLevel}. */
	static final String MAX_LEVEL = "maxlevel";
	/** The plan grammar lets a count up to this through; no catalog range goes higher. */
	static final int COUNT_MAX = 9_999_999;
	/** The plan action of a power: {@code power_<verb>}. */
	static final String ACTION_PREFIX = "power_";
	/** The journal (relative to the game server folder); a harness points it elsewhere. */
	static volatile Path journalFile = Path.of("log", "aibots", "powers.log");

	/**
	 * GM commands no power ever runs (ADR-0037: bans, jail, kicks, disconnects, access level, server stop / restart, the bots' command;
	 * what writes the server's files or the world's base or runs code). A trailing {@code *} = any command starting so. Found in the
	 * admin handlers of the datapack: AdminShutdown / AdminLogin ({@code admin_server_*}), AdminPunishment, AdminQuest (script load /
	 * unload, quest reload), AdminGeodata (geodata edit and save), AdminZoneBuild, AdminEditChar ({@code admin_changename}: the bots
	 * remember by name), AdminGrandBoss (the epics' state in the base), AdminAdmin (configs, GM status), AdminGm, AdminSpawn (respawn /
	 * unspawn of the whole world); no admin handler deletes characters or accounts.
	 */
	static final List<String> NEVER = List.of("admin_ban*", "admin_unban*", "admin_jail", "admin_unjail", "admin_kick*", "admin_character_disconnect", "admin_changelvl", "admin_server_*", "admin_punishment*", "admin_aibot*", //
		"admin_script_*", "admin_quest_reload", "admin_geo*", "admin_zone_build*", "admin_changename", "admin_grandboss*", "admin_setconfig", "admin_set", "admin_config_server", "admin_gm", "admin_gmon", "admin_respawnall", "admin_unspawnall");
	/**
	 * GM commands the {@code gm} power does not pass through: their own powers guard players and bots (kill), the spawn files (remove)
	 * and write no spawn to the disk (summon: one spawn, never stored). The power to use instead - {@link AiPowersCheck#viaPower}.
	 */
	static final List<String> VIA_POWER = List.of("admin_kill*", "admin_delete*", "admin_spawn*", "admin_circlespawn");

	private static final Set<String> WHAT_TYPES = Set.of("none", "item", "npc", "class", "place", "text", "number");
	private static final Set<String> WHO_TYPES = Set.of("none", "player", "creature", "npc", "bot");
	/** The rule of an empty target: the owner's target (else the owner), the owner, the companion herself. */
	private static final Set<String> WHO_DEFAULTS = Set.of("target", "owner", "self");
	private static final Pattern VERB = Pattern.compile("[a-z][a-z_]*");
	/** A count range of the catalog: {@code min..max[=default]}. */
	static final Pattern RANGE = Pattern.compile("(\\d+)\\.\\.(\\d+|" + MAX_LEVEL + ")(?:=(\\d+))?");

	/** One power of the catalog. */
	record Power(String verb, String title, String help, List<String> keys, String what, String count, String who, String whoDefault, boolean danger, int near, String run)
	{
		/** The plan action: {@code power_<verb>}. */
		String action()
		{
			return ACTION_PREFIX + verb;
		}

		/** none / item / npc / class / place / text / number / enum. */
		String whatType()
		{
			final String w = what.endsWith("?") ? what.substring(0, what.length() - 1) : what;
			return w.startsWith("enum:") ? "enum" : w;
		}

		/** A trailing {@code ?}: the "what" part may be empty. */
		boolean whatOptional()
		{
			return what.endsWith("?");
		}

		List<String> enumValues()
		{
			final String w = what.endsWith("?") ? what.substring(0, what.length() - 1) : what;
			if (!w.startsWith("enum:"))
			{
				return List.of();
			}
			final List<String> out = new ArrayList<>();
			for (String v : w.substring(5).split(","))
			{
				if (!v.isBlank())
				{
					out.add(v.trim());
				}
			}
			return out;
		}

		boolean builtin()
		{
			return run.startsWith("builtin:");
		}

		/** The builtin name or the admin command template. */
		String runBody()
		{
			return run.substring(run.indexOf(':') + 1);
		}
	}

	/** A player class of the core: id, display name, enum name, race, profession tier (0 = base). */
	record ClassInfo(int id, String name, String alias, String race, int level)
	{
	}

	/**
	 * What the check needs from the world (built by {@code AiPowersBody.facts}): the core's top player level, the classes, the owner's
	 * name, the name and the race of the one the power would act on ({@code null} - not known), the owner - companion distance
	 * ({@code -1} - not known), the object id of that one when it is not a player (an NPC's name is not unique; 0 - a player / none).
	 */
	record Facts(int maxLevel, List<ClassInfo> classes, String owner, String targetName, String targetRace, int distance, int targetObjectId)
	{
		Facts(int maxLevel, List<ClassInfo> classes, String owner, String targetName, String targetRace, int distance)
		{
			this(maxLevel, classes, owner, targetName, targetRace, distance, 0);
		}
	}

	enum WhoKind
	{
		/** The power acts on nobody. */
		NONE,
		/** The owner himself. */
		OWNER,
		/** «цель» or not said (rule "target"): the owner's target in the game, else the owner. */
		OWNER_TARGET,
		/** «сама»: the companion herself. */
		SELF,
		/** «пати»: every member of the owner's party (the owner alone without a party). */
		PARTY,
		/** A name. */
		NAMED
	}

	record Who(WhoKind kind, String name)
	{
		static final Who NONE = new Who(WhoKind.NONE, "");
	}

	/** A point of the world with its name (teleport destination). */
	record Point(int x, int y, int z, String name)
	{
	}

	/**
	 * A checked call: the power, the KB id (item, NPC, class), the "what" in the form that checks again to the same call (exact item /
	 * NPC / class / place name, the text, the value), the text for the command (announcement, enum value, GM command,
	 * {@link #TO_OWNER}), the count, who (for a dangerous call - the resolved name), the phrase for the question and the journal,
	 * "needs yes" (the power's flag or a race change), the teleport point, the object id of the NPC shown in the question of a dangerous
	 * call (the execution takes this one or none; 0 - by {@code who}).
	 */
	record Call(Power power, int id, String what, String text, int count, Who who, String shown, boolean danger, Point at, int objectId)
	{
		Call(Power power, int id, String what, String text, int count, Who who, String shown, boolean danger, Point at)
		{
			this(power, id, what, text, count, who, shown, danger, at, 0);
		}
	}

	/** {@code call} or {@code error} (Russian, for the model to correct itself). */
	record Checked(Call call, String error)
	{
		boolean ok()
		{
			return call != null;
		}
	}

	/** A count range: {@code min..max}, the default when the model gave none. */
	record Range(int min, int max, boolean hasDefault, int byDefault)
	{
	}

	/** A class matched by name, or the variants. */
	record ClassMatch(ClassInfo info, List<String> variants)
	{
	}

	private static volatile List<Power> _powers = List.of();
	/** ADR-0039: the roots of the owner's quick order by verb (the optional {@code "quick"} of the catalog; none - no quick form). */
	private static volatile Map<String, List<String>> _quick = Map.of();
	private static volatile boolean _loaded;
	private static volatile int _skipped;

	private AiPowers()
	{
	}

	// ---------------------------------------------------------------- catalog

	/** Loads (or reloads) {@code data\aibots\kb\powers.json}. */
	static synchronized void load()
	{
		install(AiData.readKb(FILE), AiData.KB_DIR.resolve(FILE).toString());
		AiNpcNames.reload(); // ADR-0039: the Russian names of the creatures are reread with the catalog.
	}

	/** Loads the catalog from a file (harness). */
	static synchronized void load(Path file)
	{
		Object root = null;
		try
		{
			root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPowers: cannot read " + file.toAbsolutePath() + " - no powers.", e);
		}
		install(root, file.toString());
	}

	private static void ensureLoaded()
	{
		if (!_loaded)
		{
			load();
		}
	}

	private static void install(Object root, String from)
	{
		_loaded = true;
		final List<Power> list = new ArrayList<>();
		final Map<String, List<String>> quick = new HashMap<>();
		int skipped = 0;
		if (root == null)
		{
			LOGGER.warning("AiPowers: " + from + " is missing or broken - no powers.");
		}
		else if (!(AiData.get(root, "format") instanceof Double) || (AiData.getInt(root, "format") > FORMAT) || (AiData.getInt(root, "format") < 1))
		{
			LOGGER.warning("AiPowers: " + from + " has format " + AiData.get(root, "format") + ", this code reads " + FORMAT + " - no powers.");
		}
		else
		{
			final Set<String> verbs = new HashSet<>();
			for (Object o : AiData.getList(root, "powers"))
			{
				final Power p = parse(o);
				final String why = p == null ? "not an object" : invalid(p);
				if ((why != null) || !verbs.add(p.verb()))
				{
					LOGGER.warning("AiPowers: power " + (p == null ? "?" : p.verb()) + " skipped - " + (why != null ? why : "the verb repeats"));
					skipped++;
					continue;
				}
				list.add(p);
				final List<String> roots = new ArrayList<>();
				for (Object r : AiData.getList(o, "quick"))
				{
					if ((r instanceof String s) && !s.isBlank())
					{
						roots.add(s.trim().toLowerCase(Locale.ROOT).replace('ё', 'е'));
					}
				}
				quick.put(p.verb(), List.copyOf(roots));
			}
		}
		_powers = List.copyOf(list);
		_quick = Map.copyOf(quick);
		_skipped = skipped;
		LOGGER.info("AiPowers: " + list.size() + " powers" + (skipped > 0 ? ", " + skipped + " skipped" : "") + ".");
	}

	private static Power parse(Object o)
	{
		if (!(o instanceof java.util.Map<?, ?>))
		{
			return null;
		}
		final List<String> keys = new ArrayList<>();
		for (Object k : AiData.getList(o, "keys"))
		{
			if (k instanceof String s && !s.isBlank())
			{
				keys.add(s);
			}
		}
		return new Power(AiData.getString(o, "verb", "").trim(), AiData.getString(o, "title", "").trim(), AiData.getString(o, "help", "").trim(), List.copyOf(keys), AiData.getString(o, "what", "none").trim(), AiData.getString(o, "count", "").trim(), AiData.getString(o, "who", "none").trim(), AiData.getString(o, "who_default", "target").trim(), AiData.getBoolean(o, "danger", true), AiData.getInt(o, "near"), AiData.getString(o, "run", "").trim());
	}

	/** @return why the power cannot be used, or {@code null} */
	private static String invalid(Power p)
	{
		if (!VERB.matcher(p.verb()).matches())
		{
			return "the verb must be latin lower case";
		}
		if (p.title().isEmpty() || p.help().isEmpty() || p.keys().isEmpty())
		{
			return "no title / help / keys";
		}
		if (!p.whatType().equals("enum") ? !WHAT_TYPES.contains(p.whatType()) : p.enumValues().isEmpty())
		{
			return "unknown what " + p.what();
		}
		if (!p.count().isEmpty())
		{
			final Matcher m = RANGE.matcher(p.count());
			if (!m.matches())
			{
				return "bad count " + p.count();
			}
			if (!m.group(2).equals(MAX_LEVEL) && (Long.parseLong(m.group(2)) > COUNT_MAX))
			{
				return "count above the plan grammar's " + COUNT_MAX;
			}
		}
		if (!WHO_TYPES.contains(p.who()))
		{
			return "unknown who " + p.who();
		}
		if (!WHO_DEFAULTS.contains(p.whoDefault()))
		{
			return "unknown who_default " + p.whoDefault();
		}
		if (p.near() < 0)
		{
			return "negative near";
		}
		if ((!p.run().startsWith("builtin:") && !p.run().startsWith("admin:")) || p.runBody().isBlank())
		{
			return "run must be builtin:<name> or admin:<command>";
		}
		return null;
	}

	static List<Power> all()
	{
		ensureLoaded();
		return _powers;
	}

	/** Powers the loader dropped (bad structure, repeated verb). */
	static int skipped()
	{
		ensureLoaded();
		return _skipped;
	}

	/** ADR-0039: the roots of the owner's quick order of this power (AiPowersQuick), lower case; empty - no quick form. */
	static List<String> quickRoots(String verb)
	{
		ensureLoaded();
		return verb == null ? List.of() : _quick.getOrDefault(verb.trim().toLowerCase(Locale.ROOT), List.of());
	}

	/** Verbs for the grammar of the answer. */
	static List<String> verbs()
	{
		final List<String> out = new ArrayList<>();
		for (Power p : all())
		{
			out.add(p.verb());
		}
		return out;
	}

	/** The plan actions of all powers, {@code power_<verb>}, for the grammar; empty when the catalog is not loaded. */
	static List<String> actionNames()
	{
		final List<String> out = new ArrayList<>();
		for (Power p : all())
		{
			out.add(p.action());
		}
		return out;
	}

	/** {@code power_<verb>} (any case) -> the catalog's verb; {@code null} without the prefix or for a verb not in the catalog. */
	static String verbOf(String actionName)
	{
		if ((actionName == null) || (actionName.length() <= ACTION_PREFIX.length()) || !actionName.regionMatches(true, 0, ACTION_PREFIX, 0, ACTION_PREFIX.length()))
		{
			return null;
		}
		final Power p = power(actionName.substring(ACTION_PREFIX.length()));
		return p == null ? null : p.verb();
	}

	static Power power(String verb)
	{
		if (verb == null)
		{
			return null;
		}
		final String v = verb.trim().toLowerCase(Locale.ROOT);
		for (Power p : all())
		{
			if (p.verb().equals(v))
			{
				return p;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- cards for the model

	/**
	 * The powers that fit a line, best first: keywords (normalised; a key of 4+ letters starts a word of the line, a shorter one is a
	 * whole word, a key of several words is a phrase). At most {@code max}; {@code gm} is always the last one.
	 */
	static List<Power> cardsFor(String text, int max)
	{
		final List<Power> out = new ArrayList<>();
		if (max <= 0)
		{
			return out;
		}
		final String q = " " + AiKb.norm(text) + " ";
		final String[] words = q.trim().split(" ");
		final List<Object[]> scored = new ArrayList<>();
		Power gm = null;
		for (Power p : all())
		{
			if (p.verb().equals(GM_VERB))
			{
				gm = p;
				continue;
			}
			final int s = score(p, q, words);
			if (s > 0)
			{
				scored.add(new Object[]
				{
					s,
					p
				});
			}
		}
		scored.sort((a, b) -> Integer.compare((Integer) b[0], (Integer) a[0]));
		final int room = gm == null ? max : max - 1;
		for (int i = 0; (i < scored.size()) && (out.size() < room); i++)
		{
			out.add((Power) scored.get(i)[1]);
		}
		if (gm != null)
		{
			out.add(gm);
		}
		return out;
	}

	private static int score(Power p, String paddedNorm, String[] words)
	{
		int s = 0;
		for (String k : p.keys())
		{
			final String nk = AiKb.norm(k);
			if (nk.isEmpty())
			{
				continue;
			}
			boolean hit = false;
			if (nk.indexOf(' ') >= 0)
			{
				hit = paddedNorm.contains(" " + nk);
			}
			else
			{
				for (String w : words)
				{
					if ((nk.length() <= 3) ? w.equals(nk) : w.startsWith(nk))
					{
						hit = true;
						break;
					}
				}
			}
			if (hit)
			{
				s += 10 + nk.length();
			}
		}
		return s;
	}

	/**
	 * The block of the user prompt: the rule (how to call a power), all verbs, the cards that fit the line. Empty without powers.
	 */
	static String promptBlock(String text)
	{
		final List<Power> cards = cardsFor(text, MAX_CARDS);
		if (cards.isEmpty())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder();
		sb.append("Силы рассказчика: шаг плана с action = power_<глагол>; item = что (вещь, место, имя NPC, класс, текст, значение из списка); ");
		sb.append("count = число; target = над кем (ник, «я», «цель», «сама», «пати»; пусто — цель хозяина, иначе он сам).\n");
		sb.append("Имена вещей, NPC, мест и классов — только точные из справки (kb). [да] — исполнится после «да» хозяина.\n");
		sb.append("Все силы: ").append(String.join(", ", actionNames())).append('\n');
		for (Power p : cards)
		{
			sb.append(p.action()).append(": ").append(p.help()).append(p.danger() ? " [да]" : "").append('\n');
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- the check (AiPowersCheck), the plan step

	/** Who the model's target names; an empty one follows the power's {@code who_default} ({@link AiPowersCheck#whoOf}). */
	static Who whoOf(String text, String whoDefault)
	{
		return AiPowersCheck.whoOf(text, whoDefault);
	}

	/**
	 * Parses and checks the model's arguments of a power ({@link AiPowersCheck#check}).
	 * @param verb the power's verb ({@link #verbOf} of the plan action)
	 * @param what the model's {@code item}
	 * @param count the model's count, {@link #NO_COUNT} if none
	 * @param who the model's {@code target}
	 * @param facts the world facts ({@code AiPowersBody.facts})
	 * @return the call, or the error (Russian) with the variants
	 */
	static Checked check(String verb, String what, int count, String who, Facts facts)
	{
		return AiPowersCheck.check(verb, what, count, who, facts);
	}

	/**
	 * A checked call as one string of a plan step: verb, what, who, count joined by {@link AiGoals#ARG_SEP}. The parts are the call's
	 * own (control characters cut out before); a dangerous call carries the resolved name of the one shown in the question and, for an
	 * NPC, its object id as the fifth part.
	 */
	static String pack(Call call)
	{
		if (call == null)
		{
			return "";
		}
		final String who = switch (call.who().kind())
		{
			case NONE, OWNER_TARGET -> "";
			case OWNER -> "я";
			case SELF -> "сама";
			case PARTY -> "пати";
			case NAMED -> call.who().name();
		};
		final String packed = call.power().verb() + AiGoals.ARG_SEP + AiPowersCheck.clean(call.what()) + AiGoals.ARG_SEP + AiPowersCheck.clean(who) + AiGoals.ARG_SEP + call.count();
		return call.objectId() > 0 ? packed + AiGoals.ARG_SEP + call.objectId() : packed;
	}

	/** {@link #pack} back to a call - the check is made again ({@link #recheck}); {@code null} if it does not pass now. */
	static Call unpack(String packed, Facts facts)
	{
		return recheck(packed, facts).call();
	}

	/**
	 * {@link #pack} back to a checked call with the error, if any. A missing count part = {@link #NO_COUNT}. The packed object id (the
	 * NPC shown in the question) wins over the one of {@code facts}: the nearest NPC of that name may be another one now.
	 */
	static Checked recheck(String packed, Facts facts)
	{
		final String[] parts = (packed == null ? "" : packed).split(AiGoals.ARG_SEP, -1);
		if ((parts.length < 3) || parts[0].isBlank())
		{
			return new Checked(null, "пустой шаг силы");
		}
		int count = NO_COUNT;
		int objectId = 0;
		try
		{
			count = parts.length > 3 ? Integer.parseInt(parts[3].trim()) : NO_COUNT;
			objectId = parts.length > 4 ? Integer.parseInt(parts[4].trim()) : 0;
		}
		catch (NumberFormatException e)
		{
			return new Checked(null, "число шага силы испорчено: " + String.join(" / ", parts));
		}
		final Checked c = check(parts[0], parts[1], count, parts[2], facts);
		if (!c.ok() || (objectId <= 0) || !c.call().danger())
		{
			return c;
		}
		final Call k = c.call();
		return new Checked(new Call(k.power(), k.id(), k.what(), k.text(), k.count(), k.who(), k.shown(), k.danger(), k.at(), objectId), null);
	}

	/** The class a text names, or the variants (pure; {@link AiPowersCheck#matchClass}). */
	static ClassMatch matchClass(String text, List<ClassInfo> classes)
	{
		return AiPowersCheck.matchClass(text, classes);
	}

	// ---------------------------------------------------------------- GM commands

	/** "//heal 500" / "Heal" / "admin_HEAL" -> "admin_heal 500": slashes off, the command word in lower case with the prefix. */
	static String normalizeCommand(String command)
	{
		String c = command == null ? "" : command.replaceAll("[\\p{Cntrl}\\s]+", " ").trim();
		while (c.startsWith("/"))
		{
			c = c.substring(1).trim();
		}
		if (c.isEmpty())
		{
			return "";
		}
		final int space = c.indexOf(' ');
		String head = (space < 0 ? c : c.substring(0, space)).toLowerCase(Locale.ROOT);
		if (!head.startsWith("admin_"))
		{
			head = "admin_" + head;
		}
		return space < 0 ? head : head + c.substring(space);
	}

	/** The command word of a normalised command. */
	static String head(String command)
	{
		final String c = normalizeCommand(command);
		final int space = c.indexOf(' ');
		return space < 0 ? c : c.substring(0, space);
	}

	/** {@code true} - no power may run this GM command ({@link #NEVER}); an empty command is denied too. */
	static boolean denied(String adminCommand)
	{
		final String h = head(adminCommand);
		return h.isEmpty() || h.equals("admin_") || listed(h, NEVER);
	}

	static boolean listed(String head, List<String> patterns)
	{
		for (String pattern : patterns)
		{
			if (pattern.endsWith("*") ? head.startsWith(pattern.substring(0, pattern.length() - 1)) : head.equals(pattern))
			{
				return true;
			}
		}
		return false;
	}

	/** The call waits for the owner's "yes". */
	static boolean needsYes(Call call)
	{
		return (call != null) && call.danger();
	}

	// ---------------------------------------------------------------- yes / no

	/** «да», «давай», «точно», «yes», «davai»... ("не уверен" is not a yes, a no-word wins; {@link AiPowersCheck#isYes}). */
	static boolean isYes(String text)
	{
		return AiPowersCheck.isYes(text);
	}

	/** «нет», «не надо», «отмена», «стой», «no», «net», «otmena» ({@link AiPowersCheck#isNo}). */
	static boolean isNo(String text)
	{
		return AiPowersCheck.isNo(text);
	}

	enum Answer
	{
		/** Nothing waits. */
		NONE,
		YES,
		NO,
		/** The wait is over: the call is dropped. */
		LATE,
		/** Something else was said: still waiting. */
		OTHER
	}

	/** What the owner's line did to the wait; {@code call} - the waiting call for YES / NO / LATE. */
	record Heard(Answer answer, Call call)
	{
	}

	/** The wait of one dangerous call for the owner's "yes", {@link #WAIT_YES_MS}; on its own clock (the caller passes the time). */
	static final class Pending
	{
		private Call _call;
		private long _since;

		/** Starts waiting for {@code call} (a new one replaces the old). */
		synchronized void ask(Call call, long now)
		{
			_call = call;
			_since = now;
		}

		/** The call waits and is still in time. */
		synchronized boolean waiting(long now)
		{
			return (_call != null) && ((now - _since) <= WAIT_YES_MS);
		}

		synchronized Call call()
		{
			return _call;
		}

		synchronized void clear()
		{
			_call = null;
		}

		/** The owner said something: yes / no end the wait, too late drops it, anything else keeps waiting. */
		synchronized Heard hear(String text, long now)
		{
			if (_call == null)
			{
				return new Heard(Answer.NONE, null);
			}
			final Call call = _call;
			if ((now - _since) > WAIT_YES_MS)
			{
				_call = null;
				return new Heard(Answer.LATE, call);
			}
			if (isNo(text))
			{
				_call = null;
				return new Heard(Answer.NO, call);
			}
			if (isYes(text))
			{
				_call = null;
				return new Heard(Answer.YES, call);
			}
			return new Heard(Answer.OTHER, call);
		}
	}

	// ---------------------------------------------------------------- journal

	/** One line of {@link #journalFile}: time, owner, companion, the call, the outcome ({@link AiPowersCheck#journal}). Never throws. */
	static void journal(String owner, String companion, String shown, String outcome)
	{
		AiPowersCheck.journal(owner, companion, shown, outcome);
	}

	/** For the debug log. */
	static String describe()
	{
		return all().size() + " powers, " + _skipped + " skipped";
	}
}
