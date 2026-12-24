/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Tempers of companions (ADR-0038, section 3): the library kb\tempers.json, the random pick per "who + owner", the memory of the pick
 * (in memory only), the block for the system prompt and the ready lines.
 * Logic only: no Mobius core calls (JDK and AiData's JSON reader).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

/**
 * The tempers of the companions and the "animated" (ADR-0038, sections 3 and 5).
 * <ul>
 * <li>{@code kb\tempers.json} ({@code "format": 1}, written by hand): the tempers (id, name, swear, quarrel, who they fit, prompt and the
 * five lists of ready lines) and the separate temper of an epic incarnation. No file / broken file / newer format - an empty library and
 * one warning: {@link #pick} gives {@code null}, {@link #block} gives an empty string.</li>
 * <li>{@link #pick}: the first call for "who + owner" (any case) chooses a random temper that fits the kind; the next calls give the same;
 * after {@link #forget} a new random one. The choice lives in memory only.</li>
 * <li>{@link #setSwearing} (life.ini {@code CompanionSwearing}): off - the tempers with {@code swear} are never given.</li>
 * </ul>
 */
final class AiTemper
{
	private static final Logger LOGGER = Logger.getLogger(AiTemper.class.getName());
	/** The file in the KB folder. */
	static final String FILE = "tempers.json";
	/** The newest library format this code reads. */
	static final int FORMAT = 1;
	/** The kinds a temper may fit: a bot, an animated NPC, an animated monster, an animated raid boss. */
	static final Set<String> KINDS = Set.of("bot", "npc", "mob", "raid");
	/** The kind used when the caller gives none. */
	static final String DEFAULT_KIND = "bot";
	/** The longest prompt block, characters. */
	static final int BLOCK_MAX = 500;
	/** The quarrel of a temper whose file entry has none (0..1). */
	static final double DEFAULT_QUARREL = 0.5;
	/** The id and the default name of the epic incarnation's temper. */
	static final String EPIC_ID = "epic";
	static final String EPIC_NAME = "Древний";
	/** The only line of the block that allows swearing; present only for the tempers with {@code swear}. */
	static final String SWEAR_LINE = "Мат допустим: ругайся на мобов, мир и обстоятельства; хозяина подкалывай, но не унижай; без оскорблений по народу, полу и вере.";

	/**
	 * A temper (ADR-0038, section 5). {@code kinds} - who it fits ({@link #KINDS}); the ten-argument constructor of the interface makes a
	 * temper that fits every kind.
	 */
	record Temper(String id, String name, boolean swear, double quarrel, String prompt, List<String> serve, List<String> ack, List<String> refuse, List<String> idle, List<String> bye, Set<String> kinds)
	{
		Temper(String id, String name, boolean swear, double quarrel, String prompt, List<String> serve, List<String> ack, List<String> refuse, List<String> idle, List<String> bye)
		{
			this(id, name, swear, quarrel, prompt, serve, ack, refuse, idle, bye, KINDS);
		}

		/** @return {@code true} when the temper fits the kind ({@code bot}, {@code npc}, {@code mob}, {@code raid}) */
		boolean fits(String kind)
		{
			return (kinds != null) && kinds.contains(kind);
		}
	}

	/** ADR-0096: the constant character of Claude ("claude" of the file): the prompt, the words about swearing, short lines after a wonder. */
	private record Own(String prompt, String mat, List<String> ack)
	{
	}

	/** The loaded library: the tempers in file order, the epic temper and the character of Claude ({@code null} when the file has none). */
	private record Library(List<Temper> tempers, Temper epic, Own claude)
	{
	}

	/** The key of a choice: lower-case "who" and "owner". */
	private record Key(String who, String owner)
	{
	}

	private static final Library EMPTY = new Library(List.of(), null, null);
	/** The first words of {@link #claudeBlock} (AiLlm knows by them whose rules of speech to give). */
	static final String CLAUDE_HEAD = "ТВОЙ ХАРАКТЕР (он главнее всего, что дальше сказано о народе и прошлом):";
	private static final Map<Key, Temper> CHOSEN = new ConcurrentHashMap<>();
	private static volatile Library _library;
	private static volatile boolean _swearing = true;

	private AiTemper()
	{
	}

	// ---------------------------------------------------------------- library

	/** Reloads {@code data\aibots\kb\tempers.json} ({@code //aibot reload}). */
	static void reload()
	{
		load(AiData.KB_DIR.resolve(FILE));
	}

	/** Loads the library from a file (also the harness). A missing or broken file - an empty library and one warning. */
	static synchronized void load(Path file)
	{
		Object root = null;
		String problem = null;
		if (!Files.exists(file))
		{
			problem = "not found";
		}
		else
		{
			try
			{
				String text = Files.readString(file, StandardCharsets.UTF_8);
				if (text.startsWith("﻿"))
				{
					text = text.substring(1);
				}
				root = AiData.parseJson(text);
			}
			catch (Exception e)
			{
				problem = "cannot be read (" + e.getMessage() + ")";
			}
		}
		install(root, file.toAbsolutePath().toString(), problem);
	}

	private static Library library()
	{
		Library lib = _library;
		if (lib == null)
		{
			synchronized (AiTemper.class)
			{
				lib = _library;
				if (lib == null)
				{
					reload();
					lib = _library;
				}
			}
		}
		return lib;
	}

	private static void install(Object root, String from, String problem)
	{
		final List<Temper> list = new ArrayList<>();
		Temper epic = null;
		Own claude = null;
		if (problem != null)
		{
			LOGGER.warning("AiTemper: " + from + " " + problem + " - no tempers.");
		}
		else if (!(root instanceof Map<?, ?>))
		{
			LOGGER.warning("AiTemper: " + from + " is not a JSON object - no tempers.");
		}
		else if (!(AiData.get(root, "format") instanceof Double) || (AiData.getInt(root, "format") > FORMAT) || (AiData.getInt(root, "format") < 1))
		{
			LOGGER.warning("AiTemper: " + from + " has format " + AiData.get(root, "format") + ", this code reads " + FORMAT + " - no tempers.");
		}
		else
		{
			final Set<String> ids = new HashSet<>();
			int skipped = 0;
			for (Object o : AiData.getList(root, "tempers"))
			{
				final List<String> why = new ArrayList<>();
				final Temper t = parse(o, why);
				if ((t != null) && !ids.add(t.id()))
				{
					why.add("the id repeats");
				}
				if ((t == null) || !why.isEmpty())
				{
					LOGGER.warning("AiTemper: temper " + ((t == null) ? "?" : t.id()) + " skipped - " + String.join(", ", why));
					skipped++;
					continue;
				}
				list.add(t);
			}
			final Object e = AiData.get(root, "epic");
			if (e != null)
			{
				final List<String> why = new ArrayList<>();
				epic = parseEpic(e, why);
				if (!why.isEmpty())
				{
					LOGGER.warning("AiTemper: the epic temper skipped - " + String.join(", ", why));
					epic = null;
				}
			}
			final Object c = AiData.get(root, "claude");
			if (c != null)
			{
				final List<String> why = new ArrayList<>();
				final String prompt = AiData.getString(c, "prompt", "").trim();
				claude = new Own(prompt, AiData.getString(c, "mat", "").trim(), lines(c, "ack", why));
				if (prompt.isEmpty())
				{
					LOGGER.warning("AiTemper: the character of Claude skipped - no prompt");
					claude = null;
				}
			}
			final String summary = "AiTemper: " + list.size() + " tempers" + ((skipped > 0) ? ", " + skipped + " skipped" : "") + ((epic == null) ? ", no epic temper." : ", epic temper.");
			if (list.isEmpty())
			{
				LOGGER.warning(summary + " " + from + " gives no tempers.");
			}
			else
			{
				LOGGER.info(summary);
			}
		}
		final Library lib = (list.isEmpty() && (epic == null) && (claude == null)) ? EMPTY : new Library(List.copyOf(list), epic, claude);
		_library = lib;
		// The chosen tempers follow the new text by id; a temper gone from the file is forgotten (the next pick chooses anew).
		final Map<String, Temper> byId = new HashMap<>();
		for (Temper t : lib.tempers())
		{
			byId.put(t.id(), t);
		}
		CHOSEN.entrySet().removeIf(en -> !byId.containsKey(en.getValue().id()));
		CHOSEN.replaceAll((k, v) -> byId.getOrDefault(v.id(), v));
	}

	private static Temper parse(Object o, List<String> why)
	{
		if (!(o instanceof Map<?, ?>))
		{
			why.add("not an object");
			return null;
		}
		final String id = AiData.getString(o, "id", "").trim();
		final String name = AiData.getString(o, "name", "").trim();
		final String prompt = AiData.getString(o, "prompt", "").trim();
		if (id.isEmpty())
		{
			why.add("no id");
		}
		if (name.isEmpty())
		{
			why.add("no name");
		}
		if (prompt.isEmpty())
		{
			why.add("no prompt");
		}
		final Set<String> kinds = new LinkedHashSet<>();
		for (Object k : AiData.getList(o, "for"))
		{
			final String kind = (k instanceof String s) ? s.trim().toLowerCase(Locale.ROOT) : String.valueOf(k);
			if (KINDS.contains(kind))
			{
				kinds.add(kind);
			}
			else
			{
				why.add("unknown kind " + kind);
			}
		}
		if (kinds.isEmpty())
		{
			why.add("no kind in \"for\"");
		}
		final double quarrel = (AiData.get(o, "quarrel") instanceof Double d) ? Math.max(0, Math.min(1, d)) : DEFAULT_QUARREL;
		final List<String> serve = lines(o, "serve", why);
		final List<String> ack = lines(o, "ack", why);
		final List<String> refuse = lines(o, "refuse", why);
		final List<String> idle = lines(o, "idle", why);
		final List<String> bye = lines(o, "bye", why);
		return new Temper(id, name, AiData.getBoolean(o, "swear", false), quarrel, prompt, serve, ack, refuse, idle, bye, Set.copyOf(kinds));
	}

	private static Temper parseEpic(Object o, List<String> why)
	{
		if (!(o instanceof Map<?, ?>))
		{
			why.add("not an object");
			return null;
		}
		final String name = AiData.getString(o, "name", "").trim();
		final String prompt = AiData.getString(o, "prompt", "").trim();
		if (prompt.isEmpty())
		{
			why.add("no prompt");
		}
		final List<String> serve = lines(o, "serve", why);
		final List<String> ack = lines(o, "ack", why);
		final List<String> refuse = lines(o, "refuse", why);
		final List<String> idle = lines(o, "idle", why);
		final List<String> bye = lines(o, "bye", why);
		// The epic temper fits no kind: pick never gives it, only epic() does.
		return new Temper(EPIC_ID, name.isEmpty() ? EPIC_NAME : name, false, 1, prompt, serve, ack, refuse, idle, bye, Set.of());
	}

	private static List<String> lines(Object o, String key, List<String> why)
	{
		final List<String> out = new ArrayList<>();
		for (Object l : AiData.getList(o, key))
		{
			if ((l instanceof String s) && !s.isBlank())
			{
				out.add(s.trim());
			}
		}
		if (out.isEmpty())
		{
			why.add("no " + key + " lines");
		}
		return List.copyOf(out);
	}

	/** @return every loaded temper in file order (empty without a library) */
	static List<Temper> all()
	{
		return library().tempers();
	}

	/** @return the constant temper of an epic incarnation, or {@code null} when the library has none */
	static Temper epic()
	{
		return library().epic();
	}

	/** ADR-0096 (owner 21.12): the character of Claude on service, always the same; life.ini {@code CompanionSwearing} off - without swearing; "" - none. */
	static String claudeBlock()
	{
		final Own own = library().claude();
		return own == null ? "" : CLAUDE_HEAD + "\n" + own.prompt() + "\n" + (_swearing && !own.mat().isEmpty() ? own.mat() : "Без мата.");
	}

	/** ADR-0096: Claude on service speaks as her owner's mate - nothing of the language of the world is put into her lines (AiSocial). */
	static boolean plain(String name)
	{
		return AiCompanion.is(name) && AiCompanion.serving(name);
	}

	/** Her line after a power she has done without the model: not a report; "" - none. */
	static String claudeAck(int roll)
	{
		final Own own = library().claude();
		return own == null ? "" : line(own.ack(), roll);
	}

	/** life.ini {@code CompanionSwearing}: off - the tempers with {@code swear} are not given (a swearing choice made before is replaced on the next pick). */
	static void setSwearing(boolean on)
	{
		_swearing = on;
	}

	static boolean swearing()
	{
		return _swearing;
	}

	// ---------------------------------------------------------------- choice

	/**
	 * The temper of "who" serving "owner": chosen at random on the first call, the same afterwards.
	 * @param who the bot / the animated (name, any case)
	 * @param owner the owner (name, any case; {@code null} - none)
	 * @param kind {@code bot}, {@code npc}, {@code mob} or {@code raid} ({@code null} - {@code bot})
	 * @return the temper, or {@code null} when no temper fits (empty library)
	 */
	static Temper pick(String who, String owner, String kind)
	{
		if ((who == null) || who.isBlank())
		{
			return null;
		}
		final List<Temper> tempers = library().tempers();
		final boolean swearing = _swearing;
		return CHOSEN.compute(key(who, owner), (k, old) -> ((old != null) && (swearing || !old.swear())) ? old : choose(tempers, kind, swearing, ThreadLocalRandom.current().nextInt(Integer.MAX_VALUE)));
	}

	/** @return the temper already chosen for "who + owner", or {@code null} (never chooses) */
	static Temper of(String who, String owner)
	{
		if ((who == null) || who.isBlank())
		{
			return null;
		}
		library();
		return CHOSEN.get(key(who, owner));
	}

	/** Forgets the choice for "who + owner": the next {@link #pick} chooses anew. */
	static void forget(String who, String owner)
	{
		if ((who != null) && !who.isBlank())
		{
			CHOSEN.remove(key(who, owner));
		}
	}

	/** Forgets every choice made for this owner (the owner logged out). */
	static void forgetOwner(String owner)
	{
		final String o = norm(owner);
		CHOSEN.keySet().removeIf(k -> k.owner().equals(o));
	}

	/**
	 * The pure part of the choice.
	 * @param all the tempers
	 * @param kind {@code bot}, {@code npc}, {@code mob} or {@code raid} ({@code null} - {@code bot})
	 * @param swearing {@code false} - the tempers with {@code swear} are left out
	 * @param roll any number; the choice is {@code roll} modulo the number of the fitting tempers
	 * @return the temper, or {@code null} when none fits
	 */
	static Temper choose(List<Temper> all, String kind, boolean swearing, int roll)
	{
		if ((all == null) || all.isEmpty())
		{
			return null;
		}
		final String k = ((kind == null) || kind.isBlank()) ? DEFAULT_KIND : kind.trim().toLowerCase(Locale.ROOT);
		final List<Temper> fit = new ArrayList<>();
		for (Temper t : all)
		{
			if ((t != null) && t.fits(k) && (swearing || !t.swear()))
			{
				fit.add(t);
			}
		}
		return fit.isEmpty() ? null : fit.get(Math.floorMod(roll, fit.size()));
	}

	private static Key key(String who, String owner)
	{
		return new Key(norm(who), norm(owner));
	}

	private static String norm(String name)
	{
		return (name == null) ? "" : name.trim().toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- texts

	/**
	 * The block for the system prompt: the temper's name, its prompt and, only for a swearing temper, the one line that allows swearing.
	 * @param t the temper ({@code null} - empty string)
	 * @return at most {@link #BLOCK_MAX} characters
	 */
	static String block(Temper t)
	{
		if (t == null)
		{
			return "";
		}
		final String head = "Твой нрав сейчас — «" + t.name() + "». Говори и веди себя так:";
		final String tail = t.swear() ? "\n" + SWEAR_LINE : "";
		final int room = BLOCK_MAX - head.length() - 1 - tail.length();
		final String text = head + "\n" + cut(t.prompt(), room) + tail;
		return (text.length() > BLOCK_MAX) ? text.substring(0, BLOCK_MAX) : text;
	}

	/** @return the text cut to {@code room} characters at the last sentence end that fits, or hard with an ellipsis */
	private static String cut(String text, int room)
	{
		if ((text == null) || (room <= 0))
		{
			return "";
		}
		if (text.length() <= room)
		{
			return text;
		}
		final int dot = Math.max(text.lastIndexOf(". ", room - 1), Math.max(text.lastIndexOf("! ", room - 1), text.lastIndexOf("? ", room - 1)));
		if (dot > 0)
		{
			return text.substring(0, dot + 1);
		}
		return text.substring(0, room - 1) + "…";
	}

	/**
	 * A ready line.
	 * @param lines one of the temper's lists ({@code serve}, {@code ack}, {@code refuse}, {@code idle}, {@code bye})
	 * @param roll any number; the line is {@code roll} modulo the list size
	 * @return the line, or an empty string for a missing / empty list
	 */
	static String line(List<String> lines, int roll)
	{
		if ((lines == null) || lines.isEmpty())
		{
			return "";
		}
		return lines.get(Math.floorMod(roll, lines.size()));
	}
}
