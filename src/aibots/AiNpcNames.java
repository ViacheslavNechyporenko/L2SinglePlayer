/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The name of a creature as the owner says it (ADR-0039): the exact English name, the Russian name by the hand-written dictionary
 * kb\npc_aliases.json, a name heard by ear (the consonants). Every NPC of kb\npcs.json, spawned or not, except the types the core's
 * Spawn does not create. Logic only: no Mobius core calls (KB, JDK, module data).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Which NPC a name points to ({@link #find}): the powers (summon) take it from the owner's words and from the model's plan.
 * <ol>
 * <li>the exact English name (or "name title"), any case;</li>
 * <li>every word of the line through the dictionary ({@code ru} roots -> {@code en} words of the names), else the word itself when the
 * names have it, else by ear - the same consonants as a word of a name ({@link AiVoice#skeleton}, {@value #EAR_MIN} at least), of
 * those the nearest by letters;</li>
 * <li>a name made only of the words found wins without a question («волк» -> Wolf, «серого волка» -> Gray Wolf); one name with all
 * the words - that one; else up to {@value #OPTIONS} options: fewer words first, the spawned first, by the alphabet.</li>
 * </ol>
 * The types the core's {@code Spawn} does not create are never found: Pet / Decoy / Trap ({@code Spawn#doSpawn}), the summons Servitor /
 * BabyPet (no Npc subclass), EffectPoint and TamedBeast (no constructor of a template alone). Siege pieces and world objects are not found
 * either: Artefact (registers itself with the nearest castle on spawn), ControlTower (its death counts in the nearest castle's siege),
 * FlameTower (switches the castle's zones), Defender (a castle guard: outside a castle or hall it only warns and never fights),
 * BroadcastingTower and FlyTerrainObject (a view point and a terrain piece, not creatures).
 */
final class AiNpcNames
{
	private static final Logger LOGGER = Logger.getLogger(AiNpcNames.class.getName());
	/** The newest dictionary format this code reads. */
	static final int FORMAT = 1;
	static final String FILE = "npc_aliases.json";
	/** Options of a name that is not exact, at most. */
	static final int OPTIONS = 3;
	/** A word is heard by ear only with this many consonants at least. */
	static final int EAR_MIN = 3;
	/** NPC types (kb\npcs.json "type") the core's Spawn does not create, and the siege pieces and world objects nobody summons. */
	static final Set<String> NOT_SPAWNED = Set.of("Pet", "BabyPet", "Servitor", "Decoy", "Trap", "EffectPoint", "TamedBeast", "Artefact", "ControlTower", "FlameTower", "Defender", "BroadcastingTower", "FlyTerrainObject");
	/** Words around a name that name nobody. */
	private static final Set<String> FILLER = Set.of("мне", "меня", "нам", "сюда", "тут", "здесь", "рядом", "со", "мной", "пожалуйста", "плиз", "штук", "штуки", "штуку", "и", "а", "a", "mne", "menya", "nam", "syuda", "tut", "zdes", "ryadom", "so", "mnoy", "mnoi", "pozhaluysta", "pliz", "shtuk", "shtuki", "i", "me", "here", "please", "and");

	/** One entry of the dictionary: the roots (lower case, yo as e) and the English words. */
	record Alias(List<String> ru, List<String> en)
	{
	}

	/** The NPC named exactly (or {@code null}), the options otherwise (up to {@value #OPTIONS}), all the names that fit. */
	record Found(AiKb.Npc exact, List<AiKb.Npc> options, int total)
	{
		static final Found NONE = new Found(null, List.of(), 0);
	}

	/** An NPC with its name words and their consonants. */
	private record Entry(AiKb.Npc npc, String name, String full, String[] words, String[] ears, boolean spawned)
	{
	}

	/** The words one word of the line may be in a name; {@code ear} - heard by ear only. */
	private record Group(Set<String> words, boolean ear)
	{
	}

	private static volatile List<Alias> _aliases = List.of();
	private static volatile boolean _loaded;
	private static volatile Collection<AiKb.Npc> _indexOf;
	private static volatile List<Entry> _index = List.of();

	private AiNpcNames()
	{
	}

	// ---------------------------------------------------------------- the dictionary

	/** Loads (or reloads) {@code data\aibots\kb\npc_aliases.json} (AiPowers.load: {@code //aibot reload}). */
	static synchronized void reload()
	{
		install(AiData.readKb(FILE), AiData.KB_DIR.resolve(FILE).toString());
	}

	/** Loads the dictionary from a file (harness). */
	static synchronized void load(Path file)
	{
		Object root = null;
		try
		{
			root = AiData.parseJson(Files.readString(file, StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiNpcNames: cannot read " + file.toAbsolutePath() + " - English names only.", e);
		}
		install(root, file.toString());
	}

	private static void install(Object root, String from)
	{
		_loaded = true;
		final List<Alias> list = new ArrayList<>();
		if (root == null)
		{
			LOGGER.warning("AiNpcNames: " + from + " is missing or broken - English names only.");
		}
		else if (!(AiData.get(root, "format") instanceof Double) || (AiData.getInt(root, "format") > FORMAT) || (AiData.getInt(root, "format") < 1))
		{
			LOGGER.warning("AiNpcNames: " + from + " has format " + AiData.get(root, "format") + ", this code reads " + FORMAT + " - English names only.");
		}
		else
		{
			for (Object o : AiData.getList(root, "aliases"))
			{
				final List<String> ru = strings(o, "ru");
				final List<String> en = strings(o, "en");
				if (!ru.isEmpty() && !en.isEmpty())
				{
					list.add(new Alias(ru, en));
				}
			}
		}
		_aliases = List.copyOf(list);
		LOGGER.info("AiNpcNames: " + list.size() + " Russian names of creatures.");
	}

	private static List<String> strings(Object o, String key)
	{
		final List<String> out = new ArrayList<>();
		for (Object s : AiData.getList(o, key))
		{
			if ((s instanceof String text) && !text.isBlank())
			{
				out.add(lower(text.trim()));
			}
		}
		return List.copyOf(out);
	}

	static List<Alias> aliases()
	{
		if (!_loaded)
		{
			reload();
		}
		return _aliases;
	}

	// ---------------------------------------------------------------- the search

	/** Which NPC {@code what} names (see the class); nothing - {@link Found#NONE}. */
	static Found find(String what)
	{
		final String q = AiKb.norm(what);
		if (q.isEmpty())
		{
			return Found.NONE;
		}
		final List<Entry> index = index();
		final List<Entry> exact = new ArrayList<>();
		for (Entry e : index)
		{
			if (e.name().equals(q) || e.full().equals(q))
			{
				exact.add(e);
			}
		}
		if (!exact.isEmpty())
		{
			return new Found(best(exact).npc(), List.of(), 1);
		}
		final List<Group> groups = groups(what, index);
		if (groups.isEmpty())
		{
			return Found.NONE;
		}
		final boolean ear = groups.stream().anyMatch(Group::ear);
		final Map<String, List<Entry>> fit = new LinkedHashMap<>();
		final Map<String, List<Entry>> whole = new LinkedHashMap<>();
		for (Entry e : index)
		{
			if (covers(e.words(), groups))
			{
				fit.computeIfAbsent(e.name(), k -> new ArrayList<>()).add(e);
				if (only(e.words(), groups))
				{
					whole.computeIfAbsent(e.name(), k -> new ArrayList<>()).add(e);
				}
			}
		}
		if (whole.size() == 1)
		{
			return new Found(best(whole.values().iterator().next()).npc(), List.of(), 1);
		}
		if (whole.size() > 1)
		{
			return options(whole);
		}
		if ((fit.size() == 1) && !ear)
		{
			return new Found(best(fit.values().iterator().next()).npc(), List.of(), 1);
		}
		return options(fit);
	}

	/** The distinct names of these NPCs, in their order. */
	static List<String> names(List<AiKb.Npc> npcs)
	{
		final Set<String> out = new LinkedHashSet<>();
		for (AiKb.Npc npc : npcs)
		{
			out.add(npc.name());
		}
		return new ArrayList<>(out);
	}

	/**
	 * Which of the {@code names} the owner's answer points to (the question «кого именно»): the indexes of the names that have every word of
	 * the answer (the dictionary, the word itself, by ear).
	 */
	static List<Integer> pointed(List<String> names, String text)
	{
		final List<Integer> out = new ArrayList<>();
		final List<Group> groups = groups(text, index());
		if (groups.isEmpty())
		{
			return out;
		}
		for (int i = 0; i < names.size(); i++)
		{
			if (covers(AiKb.norm(names.get(i)).split(" "), groups))
			{
				out.add(i);
			}
		}
		return out;
	}

	/** Every word of the line as the name words it may be; filler and numbers out, unknown words out. */
	private static List<Group> groups(String text, List<Entry> index)
	{
		final List<Group> out = new ArrayList<>();
		for (String word : lower(text).split("[^\\p{L}\\p{N}]+"))
		{
			if (word.isEmpty() || FILLER.contains(word) || word.chars().allMatch(Character::isDigit))
			{
				continue;
			}
			final Set<String> dict = new LinkedHashSet<>();
			for (Alias a : aliases())
			{
				if (a.ru().stream().anyMatch(root -> rootOf(word, root)))
				{
					dict.addAll(a.en());
				}
			}
			if (!dict.isEmpty())
			{
				out.add(new Group(dict, false));
				continue;
			}
			final String latin = AiKb.norm(word);
			final Set<String> own = new LinkedHashSet<>();
			final Set<String> heard = new LinkedHashSet<>();
			final String sound = AiVoice.skeleton(word);
			int nearest = Integer.MAX_VALUE;
			for (Entry e : index)
			{
				for (int i = 0; i < e.words().length; i++)
				{
					final String w = e.words()[i];
					if (w.equals(latin) || ((latin.length() > 3) && (w.equals(strip(latin, "es")) || w.equals(strip(latin, "s")))))
					{
						own.add(w);
					}
					else if (by(sound, e.ears()[i]))
					{
						// Of the names heard the same, the nearest by letters: «Карика» is Karik, not Karukia.
						final int d = distance(latin, w);
						if (d < nearest)
						{
							heard.clear();
							nearest = d;
						}
						if (d == nearest)
						{
							heard.add(w);
						}
					}
				}
			}
			if (!own.isEmpty())
			{
				out.add(new Group(own, false));
			}
			else if (!heard.isEmpty())
			{
				out.add(new Group(heard, true));
			}
		}
		return out;
	}

	/** A root of 4+ letters starts the word, a shorter one is the whole word (as the keys of the powers). */
	static boolean rootOf(String word, String root)
	{
		return root.length() >= 4 ? word.startsWith(root) : word.equals(root);
	}

	/** The same consonants ({@value #EAR_MIN}+), or one more at the end (a Russian ending: «Кариком»). */
	static boolean by(String sound, String nameSound)
	{
		if ((sound.length() < EAR_MIN) || (nameSound.length() < EAR_MIN))
		{
			return false;
		}
		return sound.equals(nameSound) || ((sound.length() == (nameSound.length() + 1)) && sound.startsWith(nameSound));
	}

	/** The edit distance of two words (insert, delete, replace one letter). */
	static int distance(String a, String b)
	{
		int[] prev = new int[b.length() + 1];
		int[] cur = new int[b.length() + 1];
		for (int j = 0; j <= b.length(); j++)
		{
			prev[j] = j;
		}
		for (int i = 1; i <= a.length(); i++)
		{
			cur[0] = i;
			for (int j = 1; j <= b.length(); j++)
			{
				cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
			}
			final int[] swap = prev;
			prev = cur;
			cur = swap;
		}
		return prev[b.length()];
	}

	private static String strip(String word, String ending)
	{
		return word.endsWith(ending) ? word.substring(0, word.length() - ending.length()) : word;
	}

	/** Every group has a word of the name. */
	private static boolean covers(String[] words, List<Group> groups)
	{
		for (Group g : groups)
		{
			boolean hit = false;
			for (String w : words)
			{
				if (g.words().contains(w))
				{
					hit = true;
					break;
				}
			}
			if (!hit)
			{
				return false;
			}
		}
		return true;
	}

	/** Every word of the name is one of the groups'. */
	private static boolean only(String[] words, List<Group> groups)
	{
		for (String w : words)
		{
			if (groups.stream().noneMatch(g -> g.words().contains(w)))
			{
				return false;
			}
		}
		return true;
	}

	/** Up to {@value #OPTIONS} names: fewer words, the spawned, by the alphabet; one NPC of each name. */
	private static Found options(Map<String, List<Entry>> byName)
	{
		final List<Entry> firsts = new ArrayList<>();
		for (List<Entry> same : byName.values())
		{
			firsts.add(best(same));
		}
		firsts.sort((a, b) -> a.words().length != b.words().length ? Integer.compare(a.words().length, b.words().length) : a.spawned() != b.spawned() ? (a.spawned() ? -1 : 1) : a.npc().name().compareToIgnoreCase(b.npc().name()));
		final List<AiKb.Npc> out = new ArrayList<>();
		for (int i = 0; (i < firsts.size()) && (i < OPTIONS); i++)
		{
			out.add(firsts.get(i).npc());
		}
		return new Found(null, out, firsts.size());
	}

	/** Of the NPCs of one name: the spawned one first, then the lowest id. */
	private static Entry best(List<Entry> same)
	{
		Entry best = null;
		for (Entry e : same)
		{
			if ((best == null) || (e.spawned() && !best.spawned()) || ((e.spawned() == best.spawned()) && (e.npc().id() < best.npc().id())))
			{
				best = e;
			}
		}
		return best;
	}

	/** The NPCs of the KB the core can spawn, with their words; rebuilt when the KB is reloaded. */
	private static List<Entry> index()
	{
		final Collection<AiKb.Npc> npcs = AiKb.npcs();
		if (npcs == _indexOf)
		{
			return _index;
		}
		final List<Entry> out = new ArrayList<>();
		for (AiKb.Npc npc : npcs)
		{
			final String name = AiKb.norm(npc.name());
			if (name.isEmpty() || NOT_SPAWNED.contains(npc.type()))
			{
				continue;
			}
			final String[] words = name.split(" ");
			final String[] ears = new String[words.length];
			for (int i = 0; i < words.length; i++)
			{
				ears[i] = AiVoice.skeleton(words[i]);
			}
			out.add(new Entry(npc, name, AiKb.norm(npc.name() + " " + npc.title()), words, ears, (npc.x() != 0) || (npc.y() != 0)));
		}
		_index = List.copyOf(out);
		_indexOf = npcs;
		return _index;
	}

	private static String lower(String text)
	{
		return text == null ? "" : text.toLowerCase(Locale.ROOT).replace('ё', 'е');
	}
}
