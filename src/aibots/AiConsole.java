/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 3, the second note, item 1): the console of the settings page "AI and companions" (ai.html) - the
 * paths /api/ai/* of the map editor's web server. Logic only: no Mobius core API, no state of its own; the cloud through AiCloud, the
 * modes and the companions through AiCompanion, the voice through AiVoice, life.ini through AiLife.
 * 14.12 (owner): the page "server settings" (settings.html, tabs server / bots / phantoms, ai.html as the tab "AI") reads the same state;
 * every life.ini key carries its tab ({@link #TABS}). No new path.
 * T2 (owner 14.12): the tab "Traders" - the block "traders" of the state (AiTraders.state) and POST /api/ai/traders (AiConsoleTraders).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The console of the settings page (ADR-0037): {@link #handle} answers the paths {@code /api/ai/*} with a JSON text, or {@code null} for an
 * unknown path (the web server answers 404).
 * <ul>
 * <li>Only {@value #STATE} answers without POST: everything that changes the state or sends a request out (modes, key, settings, test,
 * models) needs POST - the web server asks the header {@code X-AiMap} of POST only, and a GET switch could be pulled by any foreign page.</li>
 * <li>The key is never read, returned or logged here: the state says only "set" or why there is none.</li>
 * <li>Keys of life.ini - only {@link #SETTINGS} (every key of the life.ini template but {@code MapPort}, the local model addresses and
 * {@code Cloud*} - the cloud has its own block).</li>
 * </ul>
 */
final class AiConsole
{
	private static final Logger LOGGER = Logger.getLogger(AiConsole.class.getName());

	static final String PREFIX = "/api/ai/";
	static final String STATE = "/api/ai/state";
	static final String CLOUD_SETTINGS = "/api/ai/cloud/settings";
	static final String CLOUD_KEY = "/api/ai/cloud/key";
	static final String CLOUD_TEST = "/api/ai/cloud/test";
	static final String CLOUD_MODELS = "/api/ai/cloud/models";
	static final String CLOUD_USAGE_RESET = "/api/ai/cloud/usage/reset";
	static final String MODES = "/api/ai/modes";
	/** ADR-0092: the bots and their models (the search by the name), the model or the full control of one. */
	static final String BOTS = "/api/ai/bots";
	static final String BOTS_SET = "/api/ai/bots/set";
	static final String RELEASE = "/api/ai/companions/release";
	static final String PUPPETS_RELEASE = "/api/ai/puppets/release";
	static final String SETTINGS_PATH = "/api/ai/settings";
	/** T2 (owner 14.12): the goods of the Luxury Shop - the tab "Traders" of settings.html (AiConsoleTraders). */
	static final String TRADERS_PATH = "/api/ai/traders";
	/** ADR-0086 (owner quiz 19.12), ADR-0108 (24.12): the buttons "open the Seven Signs registration" and "next period" of settings.html, the tab "server" (AiConsoleSigns). */
	static final String SIGNS_OPEN_PATH = "/api/ai/signs/open";
	static final String SIGNS_NEXT_PATH = "/api/ai/signs/next";
	/** ADR-0095 (owner quiz 21.12: "after my approval"): what the cloud agent has found out - {@code {"act": "approve" | "reject" | "again", "kind", "id"}}; {@code {"act": "quest", "id"}} - look into this quest first. */
	static final String AGENT_PATH = "/api/ai/agent";
	/** ADR-0101 (owner quiz 23.12): the button "Перечитать" of settings.html, the tab "bots" - data\aibots\crystals.json read again (AiCrystal). */
	static final String CRYSTALS_RELOAD_PATH = "/api/ai/crystals/reload";
	/** ADR-0103 (owner quiz 24.12): the page crystals.html - the rows with the owner's marks (a POST without a body). */
	static final String CRYSTALS_LIST_PATH = "/api/ai/crystals/list";
	/** ADR-0103: the page crystals.html - {@code {"enabled": true / false, "list": [item ids]}} written to data\aibots\crystals.json. */
	static final String CRYSTALS_SAVE_PATH = "/api/ai/crystals/save";
	/** ADR-2003 (owner quiz 26.12): the launcher puts the world to sleep, restarts it, cancels its own countdown (AiConsoleWorld; the body is not read). */
	static final String WORLD_STOP_PATH = "/api/ai/world/stop";
	static final String WORLD_RESTART_PATH = "/api/ai/world/restart";
	static final String WORLD_CANCEL_PATH = "/api/ai/world/cancel";
	/** Every path of the console. */
	static final Set<String> PATHS = Set.of(STATE, CLOUD_SETTINGS, CLOUD_KEY, CLOUD_TEST, CLOUD_MODELS, CLOUD_USAGE_RESET, MODES, BOTS, BOTS_SET, RELEASE, PUPPETS_RELEASE, SETTINGS_PATH, TRADERS_PATH, SIGNS_NEXT_PATH, SIGNS_OPEN_PATH, AGENT_PATH, WORLD_STOP_PATH, WORLD_RESTART_PATH, WORLD_CANCEL_PATH, CRYSTALS_RELOAD_PATH, CRYSTALS_LIST_PATH, CRYSTALS_SAVE_PATH);

	/** The name of the changer in the logs and the journal of powers. */
	static final String BY = "browser";
	/** life.ini as AiLife keeps it (the template with the owner's values). */
	static final Path LIFE_INI = Path.of("data", "aibots", "life.ini");
	/** The life.ini template has no section headers: every key goes to one group. */
	static final String GROUP = "Общие";
	/** A value longer than this is refused (one line of life.ini). */
	static final int VALUE_MAX = 200;

	static final String ERR_ONLY_POST = "только POST";
	static final String ERR_NOT_OBJECT = "тело запроса — не JSON-объект";

	/** How a value of a life.ini key is checked before it is written. */
	enum Kind
	{
		/** A number, 0 or more (AiLife keeps it in its own bounds). */
		NUMBER,
		/** true / false. */
		BOOL,
		/** One of {@link #PK_PLAYERS}. */
		CHOICE,
		/** One line of text. */
		TEXT
	}

	/** The choices of {@code PkPlayers} (the comment of the life.ini template). */
	static final List<String> PK_PLAYERS = List.of("never", "grudge", "any");

	/** The tab of the page "server settings" (settings.html) a key is shown on: the server's rules for everybody. */
	static final String TAB_SERVER = "server";
	/** The tab of the bots' life and economy (settings.html). */
	static final String TAB_BOTS = "bots";
	/** The models, the cloud, the translit, the companions' banter - the tab "AI settings" (ai.html). */
	static final String TAB_AI = "ai";
	/** Every tab a key may have. */
	static final List<String> TAB_IDS = List.of(TAB_SERVER, TAB_BOTS, TAB_AI);

	/** The keys of life.ini the page may change, in the order of the template. */
	static final Map<String, Kind> SETTINGS;
	static
	{
		final Map<String, Kind> m = new LinkedHashMap<>();
		m.put("LlmTimeoutSeconds", Kind.NUMBER);
		m.put("LifeTimeoutSeconds", Kind.NUMBER);
		m.put("StrategyMinutes", Kind.NUMBER);
		m.put("ChronicleWeight", Kind.NUMBER);
		m.put("ChronicleMinutes", Kind.NUMBER);
		m.put("AmbientTalkMinutes", Kind.NUMBER);
		m.put("PkPerHour", Kind.NUMBER);
		m.put("PkPlayers", Kind.CHOICE);
		m.put("DuelPerHour", Kind.NUMBER);
		m.put("PvpPerHour", Kind.NUMBER);
		m.put("ProfessionFee1", Kind.NUMBER);
		m.put("ProfessionFee2", Kind.NUMBER);
		m.put("ProfessionFee3", Kind.NUMBER);
		m.put("BotProfessionFee1", Kind.NUMBER);
		m.put("BotProfessionFee2", Kind.NUMBER);
		m.put("BotProfessionFee3", Kind.NUMBER);
		m.put("BotCraftFeePercent", Kind.NUMBER);
		m.put("SupplyHoursMin", Kind.NUMBER);
		m.put("SupplyHoursBase", Kind.NUMBER);
		m.put("SupplyHoursMax", Kind.NUMBER);
		List.of("SupplySharePercent", "ThriftSharePercent").forEach(k -> m.put(k, Kind.NUMBER)); // ADR-1011: the thrift of a bot not dressed yet.
		m.put("PanelWidth", Kind.NUMBER);
		m.put("ClanCrests", Kind.BOOL);
		m.put("CursedAura", Kind.BOOL);
		m.put("ClanChatMinutes", Kind.NUMBER);
		m.put("SiegeHour", Kind.NUMBER);
		m.put("ClanAnnounce", Kind.BOOL);
		m.put("OnlyWhenIdle", Kind.BOOL);
		m.put("ChatLaneJobs", Kind.TEXT);
		m.put("ChatJobsPerMinute", Kind.NUMBER);
		m.put("ChatJobQuietSeconds", Kind.NUMBER);
		m.put("ParallelJobs", Kind.BOOL); // owner quiz 14.12 evening: ChatLaneJobs in the second slot of the chat model (AiLlm.parallelJobs)
		// ADR-0038: the players' translit for the model, the swearing tempers, the pause of the companions' banter (minutes; max 0 - off).
		m.put("TranslitToCyrillic", Kind.BOOL);
		m.put("ChatTranslitToLatin", Kind.BOOL); // step 26: the bots' chat to the client in Latin letters (true / false)
		m.put("CompanionSwearing", Kind.BOOL);
		m.put("BanterMinMinutes", Kind.NUMBER);
		m.put("BanterMaxMinutes", Kind.NUMBER);
		m.put("GoalRoads", Kind.BOOL); // E10: the goal roads on / off (AiGoalRoads.on).
		m.put("ClassManager", Kind.BOOL); m.put("GmShop", Kind.BOOL); // 14.12: the GM shop merchant in the world for everybody (false - removed)
		// ADR-0086 (owner quiz 19.12): how fast the karma goes - times the core's own a monster kill, percent a death.
		m.put("KarmaWashRate", Kind.NUMBER);
		m.put("KarmaDeathLossPercent", Kind.NUMBER);
		// ADR-0108 (owner quiz 24.12): the Seven Signs registration kept open, Spoil only for the dwarves, the human choice of a monster and
		// its search range (game units), the human walk, the shares of the classes of the new bots (weights by groups).
		List.of("SignsAlwaysOpen", "SpoilDwarvesOnly", "HumanTargets").forEach(key -> m.put(key, Kind.BOOL));
		List.of("SignsDungeons", "Festival", "EpicsLevel80", "NpcBuffer", "Buffs2Hours").forEach(key -> m.put(key, Kind.BOOL)); // Owner 25.12: the bots' outings into the dungeons, to the festival.
		m.put("HuntSearchRange", Kind.NUMBER);
		m.put("MobChaseRange", Kind.NUMBER); // ADR-0117: game units from its spawn a monster chases (0 - the core's own).
		// Round 3 of the quiz: the pairs of a bots' party, the level and the marks [A] / [G] over a monster, its drop and spoil window.
		List.of("HumanWalk", "FastHunt", "PartyPairs", "ShowMobLevel", "ShowMobAggro", "MobDropInfo", "DebugLabs").forEach(key -> m.put(key, Kind.BOOL)); // DebugLabs - ADR-0144: the debug tools (the dungeon lab and the raid lab) on / off.
		AiLife.MIX_GROUPS.forEach(group -> m.put(AiLife.MIX_KEY + group, Kind.NUMBER));
		SETTINGS = Collections.unmodifiableMap(m);
	}

	/** The tab of every key of {@link #SETTINGS} (one of {@link #TAB_IDS}); a key of SETTINGS is put on exactly one tab here. */
	static final Map<String, String> TABS;
	static
	{
		final Map<String, String> t = new LinkedHashMap<>();
		List.of("GmShop", "KarmaWashRate", "KarmaDeathLossPercent", "ClassManager", "ProfessionFee1", "ProfessionFee2", "ProfessionFee3", "PanelWidth", "ClanCrests", "CursedAura", "SiegeHour", "ClanAnnounce", "SignsAlwaysOpen", "SignsDungeons", "Festival", "EpicsLevel80", "SpoilDwarvesOnly", "ShowMobLevel", "ShowMobAggro", "MobDropInfo", "MobChaseRange", "DebugLabs", "NpcBuffer", "Buffs2Hours").forEach(key -> t.put(key, TAB_SERVER));
		List.of("PkPerHour", "PkPlayers", "DuelPerHour", "PvpPerHour", "BotProfessionFee1", "BotProfessionFee2", "BotProfessionFee3", "BotCraftFeePercent", "SupplyHoursMin", "SupplyHoursBase", "SupplyHoursMax", "SupplySharePercent", "ThriftSharePercent", "ClanChatMinutes", "AmbientTalkMinutes", "StrategyMinutes", "ChronicleWeight", "ChronicleMinutes", "GoalRoads", "HumanTargets", "HuntSearchRange", "HumanWalk", "FastHunt", "PartyPairs").forEach(key -> t.put(key, TAB_BOTS));
		AiLife.MIX_GROUPS.forEach(group -> t.put(AiLife.MIX_KEY + group, TAB_BOTS)); // ADR-0108: the shares of the classes of the new bots.
		List.of("LlmTimeoutSeconds", "LifeTimeoutSeconds", "OnlyWhenIdle", "ChatLaneJobs", "ChatJobsPerMinute", "ChatJobQuietSeconds", "ParallelJobs", "TranslitToCyrillic", "ChatTranslitToLatin", "CompanionSwearing", "BanterMinMinutes", "BanterMaxMinutes").forEach(key -> t.put(key, TAB_AI));
		TABS = Collections.unmodifiableMap(t);
	}

	/** A piece of JSON text put into the answer as it is (the state of the cloud and of the voice). */
	private record Raw(String json)
	{
	}

	/** One key of life.ini as the file has it: the value of its last line and the comment above it. */
	record IniKey(String value, String note)
	{
	}

	private AiConsole()
	{
	}

	// ---------------------------------------------------------------- dispatch

	/**
	 * One request of the page.
	 * @param path the path of the request ({@code /api/ai/...})
	 * @param post the request is a POST (it carried the header X-AiMap - the web server checks it)
	 * @param query the query parameters (not used by the console now)
	 * @param body the parsed JSON body of a POST ({@code null} without one)
	 * @return the JSON answer, or {@code null} for a path that is not the console's
	 */
	static String handle(String path, boolean post, Map<String, String> query, Object body)
	{
		if ((path == null) || !PATHS.contains(path))
		{
			return null;
		}
		if (!post && !STATE.equals(path))
		{
			return result(false, ERR_ONLY_POST);
		}
		try
		{
			return switch (path)
			{
				case STATE -> state();
				case CLOUD_SETTINGS -> body instanceof Map<?, ?> ? AiCloud.applySettings(body) : result(false, ERR_NOT_OBJECT);
				case CLOUD_KEY -> key(body);
				case CLOUD_TEST -> test(body);
				case CLOUD_MODELS -> AiCloud.models();
				case CLOUD_USAGE_RESET -> usageReset();
				case MODES -> modes(body);
				case BOTS -> json(AiModels.list());
				case BOTS_SET ->
				{
					final String why = body instanceof Map<?, ?> m ? AiModels.change(m) : ERR_NOT_OBJECT;
					yield result(why == null, why);
				}
				case RELEASE -> release(body);
				case PUPPETS_RELEASE -> releasePuppets(body);
				case SETTINGS_PATH -> setting(body);
				case TRADERS_PATH -> AiConsoleTraders.handle(body);
				case SIGNS_OPEN_PATH -> AiConsoleSigns.open();
				case SIGNS_NEXT_PATH -> AiConsoleSigns.next();
				case AGENT_PATH -> agent(body);
				case CRYSTALS_RELOAD_PATH -> json(AiCrystal.reloadFromPage());
				case CRYSTALS_LIST_PATH -> json(AiCrystal.listForPage());
				case CRYSTALS_SAVE_PATH -> json(AiCrystal.saveFromPage(body));
				case WORLD_STOP_PATH -> AiConsoleWorld.stop();
				case WORLD_RESTART_PATH -> AiConsoleWorld.restart();
				case WORLD_CANCEL_PATH -> AiConsoleWorld.cancel();
				default -> null;
			};
		}
		catch (RuntimeException e)
		{
			// Never the body in the log: it may hold the key.
			LOGGER.log(Level.WARNING, "AiConsole: " + path + " failed", e);
			return result(false, "ошибка сервера (" + e.getClass().getSimpleName() + "), подробности — в логе сервера");
		}
	}

	// ---------------------------------------------------------------- the state

	/** {@code {"cloud", "modes", "companions", "puppets", "banter", "voice", "local", "settings", "traders", "signs", "crystals", "world"}}. */
	static String state()
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("cloud", section("cloud", AiConsole::cloud));
		m.put("tutor", section("tutor", AiTutor::state)); // ADR-0091: the cloud tutor - money, bots under control, the journal.
		m.put("agent", section("agent", AiAgent::state)); // ADR-0095: the cloud agent - its work now, the guides to approve, the queue, the journal.
		m.put("modes", section("modes", () ->
		{
			final Map<String, Object> modes = new LinkedHashMap<>();
			modes.put("powers", AiCompanion.powers());
			return modes;
		}));
		m.put("companions", section("companions", AiConsole::companions));
		m.put("puppets", section("puppets", AiConsole::puppets));
		m.put("banter", section("banter", () -> new Raw(AiBanter.statusJson()))); // ADR-0038: the banter of the companions.
		m.put("voice", section("voice", AiConsole::voice));
		m.put("local", section("local", () ->
		{
			final Map<String, Object> local = new LinkedHashMap<>();
			local.put("chatUrl", AiLife.chatUrl());
			local.put("lifeUrl", AiLife.lifeUrl());
			return local;
		}));
		m.put("settings", section("settings", AiConsole::settings));
		m.put("traders", section("traders", AiTraders::state)); // T2: the goods of the Luxury Shop (settings.html, the tab "Traders")
		m.put("signs", section("signs", AiConsoleSigns::state)); // ADR-0086: the Seven Signs week (settings.html, the tab "server")
		m.put("crystals", section("crystals", AiCrystal::state)); // ADR-0101: the owner's crystallization list (settings.html, crystals.html, the tab "bots")
		m.put("world", section("world", AiConsoleWorld::state)); // ADR-2003: the countdown of the core, the live players (the launcher)
		return json(m);
	}

	/** One part of the state; a part that fails is {@code null} (the page shows it as not known) - the rest still comes. */
	private static Object section(String name, Supplier<Object> part)
	{
		try
		{
			return part.get();
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiConsole: the part \"" + name + "\" of the state failed", e);
			return null;
		}
	}

	/**
	 * The cloud of {@link AiCloud#statusJson()} with the key held to "set" / the reason there is none (whatever the status ever puts there,
	 * the page gets nothing of the key itself), and the raw {@code Cloud*} values of life.ini (the form edits them: the status shows the
	 * prices in effect, not the 0 of life.ini).
	 */
	private static Object cloud()
	{
		final Object parsed = AiData.parseJson(AiCloud.statusJson());
		if (!(parsed instanceof Map<?, ?> status))
		{
			return null;
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		for (Map.Entry<?, ?> e : status.entrySet())
		{
			m.put(String.valueOf(e.getKey()), e.getValue());
		}
		final String hint = m.get("key") instanceof String s ? s : "";
		final boolean set = hint.startsWith("задан");
		m.put("key", set ? "задан" : hint.isEmpty() ? "ключ не задан" : hint);
		m.put("keySet", set);
		final Map<String, Object> ini = new LinkedHashMap<>();
		for (Map.Entry<String, IniKey> e : readIni().entrySet())
		{
			if (e.getKey().toLowerCase(Locale.ROOT).startsWith("cloud"))
			{
				ini.put(e.getKey(), e.getValue().value());
			}
		}
		m.put("ini", ini);
		return m;
	}

	/** Every companion: {@value AiCompanion#NAME} always, then every bot of the manager that serves. */
	private static List<Object> companions()
	{
		final List<Object> out = new ArrayList<>();
		final AiBotManager manager = AiBotManager.getInstance();
		out.add(companion(AiCompanion.NAME, manager.getBot(AiCompanion.NAME)));
		for (AiBot bot : manager.getBots())
		{
			if (!AiCompanion.is(bot.getName()) && AiCompanion.serving(bot.getName()))
			{
				out.add(companion(bot.getName(), bot));
			}
		}
		return out;
	}

	/**
	 * One companion for the page. {@code wait} - the rest of the service is to stay (told to wait, or no owner, or the owner is out of the
	 * game: {@link AiCompanion#restMode}); {@code online} - the bot is in the world.
	 */
	private static Map<String, Object> companion(String name, AiBot bot)
	{
		final boolean serving = (bot != null) && AiCompanion.serving(bot);
		final String owner = bot == null ? null : AiCompanion.owner(bot);
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", bot == null ? name : bot.getName());
		m.put("owner", owner);
		m.put("serving", serving);
		m.put("wait", serving && (AiCompanion.restMode(bot) == AiGoals.Mode.STAY));
		m.put("online", (bot != null) && bot.isSpawned());
		m.put("main", AiCompanion.is(name));
		m.put("temper", temperName(bot)); // ADR-0038: the name of its temper; "" - Claude, a free bot, none chosen yet
		return m;
	}

	/** The name of the temper chosen for a serving bot other than {@value AiCompanion#NAME} (never chooses one), else "". */
	static String temperName(AiBot bot)
	{
		if ((bot == null) || AiCompanion.is(bot.getName()) || !AiCompanion.serving(bot))
		{
			return "";
		}
		final AiTemper.Temper t = AiTemper.of(bot.getName(), AiCompanion.owner(bot));
		return (t == null) ? "" : t.name();
	}

	/** The NPCs, monsters and raid bosses that serve live players: {@code [{"name","id","owner","order","kind","temper"}]} of {@code AiPuppet}. */
	private static Object puppets()
	{
		return new Raw(AiPuppet.statusJson());
	}

	private static Object voice()
	{
		return new Raw(AiVoice.statusJson());
	}

	/**
	 * {@code [{"key", "value", "note", "group", "tab", "kind", "choices"}]} - the keys of {@link #SETTINGS} with the values of life.ini;
	 * {@code tab} - the tab of {@link #TABS} the key is shown on (settings.html: server, bots; ai.html: ai).
	 */
	private static List<Object> settings()
	{
		final Map<String, IniKey> ini = readIni();
		final Map<String, IniKey> byLower = new HashMap<>();
		for (Map.Entry<String, IniKey> e : ini.entrySet())
		{
			byLower.put(e.getKey().toLowerCase(Locale.ROOT), e.getValue());
		}
		final List<Object> out = new ArrayList<>();
		for (Map.Entry<String, Kind> e : SETTINGS.entrySet())
		{
			final IniKey k = byLower.get(e.getKey().toLowerCase(Locale.ROOT));
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("key", e.getKey());
			m.put("value", k == null ? "" : k.value());
			m.put("note", k == null ? "" : k.note());
			m.put("group", GROUP);
			m.put("tab", TABS.get(e.getKey()));
			m.put("kind", e.getValue().name().toLowerCase(Locale.ROOT));
			m.put("choices", e.getValue() == Kind.CHOICE ? new ArrayList<Object>(PK_PLAYERS) : null);
			out.add(m);
		}
		return out;
	}

	/** The life.ini text on the disk (empty when there is none yet - AiLife writes it at the start of the server). */
	private static Map<String, IniKey> readIni()
	{
		if (!Files.isRegularFile(LIFE_INI))
		{
			return new LinkedHashMap<>();
		}
		try
		{
			return parseIni(Files.readString(LIFE_INI, StandardCharsets.UTF_8));
		}
		catch (IOException e)
		{
			LOGGER.warning("AiConsole: cannot read " + LIFE_INI.toAbsolutePath() + ": " + e.getMessage());
			return new LinkedHashMap<>();
		}
	}

	/**
	 * life.ini read as AiLife reads it: {@code key = value}, {@code #} - a comment, the last line of a key wins. The note of a key - the
	 * comment lines right above it; a key right under another key without a comment of its own shares the note of that key.
	 * @return key (as written in the file, first spelling) -> value and note
	 */
	static Map<String, IniKey> parseIni(String text)
	{
		final Map<String, IniKey> out = new LinkedHashMap<>();
		final Map<String, String> spelling = new HashMap<>();
		final List<String> comment = new ArrayList<>();
		String lastNote = null;
		for (String raw : text.split("\r?\n"))
		{
			final String line = raw.trim();
			if (line.startsWith("#"))
			{
				comment.add(line.substring(1).trim());
				lastNote = null;
				continue;
			}
			final int eq = line.indexOf('=');
			if (line.isEmpty() || (eq <= 0))
			{
				comment.clear();
				lastNote = null;
				continue;
			}
			final String key = line.substring(0, eq).trim();
			final String note = !comment.isEmpty() ? String.join(" ", comment) : lastNote != null ? lastNote : "";
			comment.clear();
			lastNote = note;
			final String name = spelling.computeIfAbsent(key.toLowerCase(Locale.ROOT), k -> key);
			final IniKey before = out.get(name);
			out.put(name, new IniKey(line.substring(eq + 1).trim(), note.isEmpty() && (before != null) ? before.note() : note));
		}
		return out;
	}

	// ---------------------------------------------------------------- the cloud

	/** {@code {"key": "..."}} - save (never logged, never returned); {@code {"clear": true}} - remove. */
	private static String key(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return result(false, ERR_NOT_OBJECT);
		}
		if (Boolean.TRUE.equals(map.get("clear")))
		{
			final boolean cleared = AiCloud.clearKey();
			LOGGER.info("AiConsole: the cloud key " + (cleared ? "removed" : "NOT removed") + " from the settings page.");
			return result(cleared, cleared ? null : "файл ключа не удалось удалить — подробности в логе сервера");
		}
		if (!(map.get("key") instanceof String key) || key.isBlank())
		{
			return result(false, "нужен ключ: {\"key\": \"...\"} или {\"clear\": true}");
		}
		final String why;
		try
		{
			why = AiCloud.saveKey(key);
		}
		catch (RuntimeException e)
		{
			// The exception text is not shown or logged: it might quote the key.
			LOGGER.warning("AiConsole: saving the cloud key failed (" + e.getClass().getSimpleName() + ").");
			return result(false, "ключ не сохранён: ошибка сервера (" + e.getClass().getSimpleName() + ")");
		}
		LOGGER.info("AiConsole: the cloud key " + (why == null ? "saved" : "NOT saved") + " from the settings page.");
		return result(why == null, why);
	}

	/** {@code {"strong": false|true}} - one short request; the answer line for the owner. */
	private static String test(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return result(false, ERR_NOT_OBJECT);
		}
		final Object strong = map.get("strong");
		if ((strong != null) && !(strong instanceof Boolean))
		{
			return result(false, "strong — true или false");
		}
		final String line = AiCloud.test(Boolean.TRUE.equals(strong));
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", (line != null) && line.startsWith("OK"));
		m.put("error", null);
		m.put("line", line);
		return json(m);
	}

	private static String usageReset()
	{
		AiCloud.resetUsage();
		return result(true, null);
	}

	// ---------------------------------------------------------------- modes and companions

	/** {@code {"powers": bool}}; every change - a line of the journal of powers. */
	private static String modes(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return result(false, ERR_NOT_OBJECT);
		}
		final Object powers = map.get("powers");
		if (!(powers instanceof Boolean on))
		{
			return result(false, "нужно {\"powers\": true|false}");
		}
		AiCompanion.setPowers(on, BY);
		AiPowers.journal(BY, "-", "the mode of powers " + (on ? "ON" : "OFF"), "set from the settings page");
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("error", null);
		m.put("powers", AiCompanion.powers());
		return json(m);
	}

	/** {@code {"name": "..."}} - the companion of that name goes back to its own business. */
	private static String agent(Object body)
	{
		if (!(body instanceof Map<?, ?> map) || !(map.get("act") instanceof String act) || !(map.get("id") instanceof Number id))
		{
			return result(false, "нужно {\"act\": \"approve | reject | again | quest\", \"kind\": \"quest | raid\", \"id\": номер}");
		}
		final String kind = map.get("kind") instanceof String k ? k : "quest";
		String why = act.equals("quest") ? AiAgentQuests.want(id.intValue()) : AiAgentGuides.decide(kind, id.intValue(), act);
		if ((why == null) && act.equals("approve") && kind.equals("quest"))
		{
			AiAgentQuests.invite(id.intValue(), Integer.MAX_VALUE); // Whoever had given the quest up may take it again.
		}
		if (why == null)
		{
			LOGGER.info("AiConsole: the agent's " + kind + " " + id.intValue() + " - " + act + " by the " + BY);
		}
		return result(why == null, why);
	}

	private static String release(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return result(false, ERR_NOT_OBJECT);
		}
		if (!(map.get("name") instanceof String name) || name.isBlank())
		{
			return result(false, "нужно имя спутника: {\"name\": \"...\"}");
		}
		final AiBot bot = AiBotManager.getInstance().getBot(name.trim());
		if ((bot == null) || !AiCompanion.serving(bot))
		{
			return result(false, "«" + name.trim() + "» сейчас не служит");
		}
		return AiCompanion.release(bot.getName(), BY) ? result(true, null) : result(false, "«" + bot.getName() + "» сейчас не служит");
	}

	/** {@code {"owner": "...", "name": "..."}} - that animated NPC of the owner goes home; an empty or missing {@code name} - all of his. */
	private static String releasePuppets(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return result(false, ERR_NOT_OBJECT);
		}
		if (!(map.get("owner") instanceof String owner) || owner.isBlank())
		{
			return result(false, "нужен хозяин: {\"owner\": \"...\", \"name\": \"...\"}");
		}
		final Object name = map.get("name");
		if ((name != null) && !(name instanceof String))
		{
			return result(false, "имя — строка (пусто — все оживлённые хозяина)");
		}
		final String npcName = name == null ? "" : ((String) name).trim();
		if (npcName.isEmpty())
		{
			return AiPuppet.releaseAll(owner.trim()) > 0 ? result(true, null) : result(false, "у «" + owner.trim() + "» нет оживлённых");
		}
		return AiPuppet.release(owner.trim(), npcName) ? result(true, null) : result(false, "«" + npcName + "» не служит «" + owner.trim() + "»");
	}

	// ---------------------------------------------------------------- life.ini

	/** {@code {"key": "...", "value": "..."}} - one key of {@link #SETTINGS} into life.ini. */
	private static String setting(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return result(false, ERR_NOT_OBJECT);
		}
		final String key = map.get("key") instanceof String s ? canonical(s) : null;
		if (key == null)
		{
			return result(false, "этот параметр со страницы менять нельзя");
		}
		final Object raw = map.get("value");
		final String value = raw instanceof String s ? s.trim() : raw instanceof Boolean b ? b.toString() : raw instanceof Double d ? number(d) : null;
		if (value == null)
		{
			return result(false, key + ": нужно значение");
		}
		final String problem = problem(SETTINGS.get(key), value);
		if (problem != null)
		{
			return result(false, key + ": " + problem);
		}
		final String written = SETTINGS.get(key) == Kind.NUMBER ? value.replace(',', '.') : SETTINGS.get(key) == Kind.TEXT ? value : value.toLowerCase(Locale.ROOT);
		if (!AiLife.setValue(key, written))
		{
			return result(false, "не удалось записать " + key + " в life.ini — подробности в логе сервера");
		}
		LOGGER.info("AiConsole: life.ini " + key + " = " + written + " (from the settings page).");
		return result(true, null);
	}

	/** @return the key of {@link #SETTINGS} spelled as there, or {@code null} - not a key the page may change */
	static String canonical(String key)
	{
		if (key == null)
		{
			return null;
		}
		for (String k : SETTINGS.keySet())
		{
			if (k.equalsIgnoreCase(key.trim()))
			{
				return k;
			}
		}
		return null;
	}

	/** @return why the value does not fit the kind (Russian), or {@code null} */
	static String problem(Kind kind, String value)
	{
		if ((value.length() > VALUE_MAX) || (value.indexOf('\n') >= 0) || (value.indexOf('\r') >= 0))
		{
			return "одна строка до " + VALUE_MAX + " знаков";
		}
		switch (kind)
		{
			case NUMBER:
			{
				final double n;
				try
				{
					n = Double.parseDouble(value.replace(',', '.'));
				}
				catch (NumberFormatException e)
				{
					return "нужно число";
				}
				return Double.isNaN(n) || Double.isInfinite(n) || (n < 0) ? "нужно число не меньше 0" : null;
			}
			case BOOL:
			{
				return value.equalsIgnoreCase("true") || value.equalsIgnoreCase("false") ? null : "нужно true или false";
			}
			case CHOICE:
			{
				return PK_PLAYERS.contains(value.toLowerCase(Locale.ROOT)) ? null : "нужно " + String.join(", ", PK_PLAYERS);
			}
			default:
			{
				return null;
			}
		}
	}

	private static String number(Double d)
	{
		return (d == Math.rint(d)) && !d.isInfinite() && (Math.abs(d) < 1e15) ? String.valueOf(d.longValue()) : String.valueOf(d);
	}

	// ---------------------------------------------------------------- JSON

	private static String result(boolean ok, String error)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", ok);
		m.put("error", error);
		return json(m);
	}

	/** Plain JSON writer: maps, lists, strings, numbers, booleans, null and {@link Raw} pieces. */
	static String json(Object v)
	{
		if (v == null)
		{
			return "null";
		}
		if (v instanceof Raw raw)
		{
			return (raw.json() == null) || raw.json().isBlank() ? "null" : raw.json();
		}
		if (v instanceof String s)
		{
			return quote(s);
		}
		if (v instanceof Double d)
		{
			return d.isNaN() || d.isInfinite() ? "0" : number(d);
		}
		if ((v instanceof Number) || (v instanceof Boolean))
		{
			return String.valueOf(v);
		}
		final StringBuilder sb = new StringBuilder();
		if (v instanceof Map<?, ?> map)
		{
			sb.append('{');
			boolean first = true;
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				sb.append(first ? "" : ",").append(quote(String.valueOf(e.getKey()))).append(':').append(json(e.getValue()));
				first = false;
			}
			return sb.append('}').toString();
		}
		if (v instanceof List<?> list)
		{
			sb.append('[');
			for (int i = 0; i < list.size(); i++)
			{
				sb.append(i > 0 ? "," : "").append(json(list.get(i)));
			}
			return sb.append(']').toString();
		}
		return quote(String.valueOf(v));
	}

	private static String quote(String s)
	{
		final StringBuilder sb = new StringBuilder(s.length() + 16).append('"');
		for (int i = 0; i < s.length(); i++)
		{
			final char c = s.charAt(i);
			switch (c)
			{
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default -> sb.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
			}
		}
		return sb.append('"').toString();
	}
}
