/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Searchable knowledge base for the LLM tools (kb lookup, item names, who sells what). Pure data: no Mobius core calls.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * What the bots "know" about the game, built from the server's own datapack (kb\*.json, see ARCHITECTURE 10), plus
 * the web search cache (AiWeb) and the slang of {@code data/aibots/synonyms.txt} + {@code kb\glossary.json} (AiLore).
 * <ul>
 * <li>Loaded once in the background at start ({@link #loadAsync}); until then lookups answer "the base is loading".</li>
 * <li>Search is by words: Russian and translit are normalised to Latin ("баночек хп" = "banochek hp"), slang is expanded by
 * the synonyms file ("хп" -> "Healing Potion", so Lesser / Healing / Greater all match and the model chooses by level and shop).</li>
 * <li>{@link #resolveItem} turns the model's item text into an item id (exact name first) - the code never guesses ids.</li>
 * </ul>
 */
final class AiKb
{
	private static final Logger LOGGER = Logger.getLogger(AiKb.class.getName());
	private static final Path SYNONYMS = Path.of("data", "aibots", "synonyms.txt");
	private static final int SOURCES_PER_ITEM = 6;
	private static final String DEFAULT_SYNONYMS = String.join("\r\n", //
		"# Slang -> what to search in the knowledge base (items, quests, NPCs, zones). One line: words, separated, by, commas => search text", //
		"# Russian, translit and English are the same here (\"банка\" = \"banka\"). Edit freely; //aibot reload re-reads the file.", //
		"хп, hp, хилка, хилки, лечилка, банка хп, банки хп, баночка, баночки, баночек, банка, банки, бутылка хп, хил => Healing Potion", //
		"мп, мана, банка маны, манка => Mana Potion", //
		"соски, сски, сс, ss, сосок, соулшоты => Soulshot", //
		"спириты, спс, sps, спиритшоты => Spiritshot", //
		"блессы, бсс, bss, блесс => Blessed Spiritshot", //
		"сое, соэ, soe, свиток телепорта, свиток в город, свиток возврата, скролл в город => Scroll of Escape", //
		"стрелы, стрел, стрелки => Arrow", //
		"хаст, банка скорости, квик => Haste Potion", //
		"заточка, заточки, точка на оружие => Enchant Weapon", //
		"заточка на броню, точка на броню => Enchant Armor", //
		"кристаллы, кри => Crystal", //
		"кузнец => Blacksmith", //
		"склад, кладовщик, вх, wh => Warehouse", //
		"гк, телепортист, gk => Gatekeeper", //
		"торговец, магазин, шоп, лавка нпц => Trader", //
		"кач, качаться, фарм, фармить, где качать => hunting zone");

	/** Item of items.json (only the fields the bots talk about). */
	record Item(int id, String name, String sub, String grade, int price, int shopPrice, String desc, String norm)
	{
	}

	/** ADR-0076: Galladucci, the weapons of the Giran Luxury Shop for crystals (kb\shops.json, multisell 300974001). */
	static final int LUXURY_WEAPONS_NPC = 30097;
	/** ADR-0076: Alexandria, the armor, the shields and the jewels of the Giran Luxury Shop for crystals (kb\shops.json, multisell 300984001). */
	static final int LUXURY_ARMOR_NPC = 30098;

	/** ADR-0076: one line of the Luxury Shop's multisells - the piece {@code itemId} for {@code pay} (crystal id -> count). */
	record LuxuryGood(int listId, int npcId, int itemId, Map<Integer, Integer> pay)
	{
	}

	/** NPC of npcs.json with its first spawn. */
	record Npc(int id, String name, String title, String type, int level, String region, int x, int y, int z, boolean aggro, String norm)
	{
	}

	/** Quest of quests.json, compact. */
	record Quest(int id, String name, int minLevel, int maxLevel, String start, String rewards, String desc, String norm)
	{
	}

	/** Where an item comes from (item_sources.json): shop / drop / spoil / craft / quest / multisell / manor. */
	record Source(String how, List<Integer> npcs, int price, double chance)
	{
	}

	/** One search hit, already formatted for the prompt. */
	record Hit(int score, String category, String text)
	{
	}

	private static volatile boolean _ready;
	private static volatile boolean _loading;
	private static volatile Map<Integer, Item> _items = Map.of();
	private static volatile Map<Integer, Npc> _npcs = Map.of();
	private static volatile List<Quest> _quests = List.of();
	/** ADR-0056: spawn points {x, y, z, count} of an NPC (at most {@value #SPAWNS_KEPT}) and how many of it stand in the world. */
	private static final int SPAWNS_KEPT = 24;
	private static volatile Map<Integer, int[][]> _spawns = Map.of();
	private static volatile Map<Integer, Integer> _spawnTotals = Map.of();
	/** ADR-0056: monsters the quest script listens to (quests.json kill_npcs) and the quest's items (quest_items). */
	private static volatile Map<Integer, List<Integer>> _questKills = Map.of();
	private static volatile Map<Integer, List<Integer>> _questItems = Map.of();
	private static volatile Map<Integer, List<int[]>> _buylists = Map.of(); // npcId -> [itemId, price]
	private static volatile Map<Integer, LuxuryGood> _luxury = Map.of(); // ADR-0076: item id -> its exchange for crystals.
	private static volatile Map<Integer, List<Source>> _sources = Map.of();
	private static volatile Map<Integer, String> _townNames = Map.of(); // AiData town index -> name
	private static volatile List<String[]> _synonyms = List.of(); // [normalised key, expansion]

	private AiKb()
	{
	}

	// ---------------------------------------------------------------- loading

	/** Starts loading on a daemon thread (the datapack JSON is ~20 MB, the server start does not wait for it). */
	static void loadAsync()
	{
		if (_loading)
		{
			return;
		}
		_loading = true;
		final Thread t = new Thread(() ->
		{
			try
			{
				load();
			}
			catch (Throwable e)
			{
				LOGGER.log(Level.WARNING, "AiKb: loading failed", e);
			}
			finally
			{
				_loading = false;
			}
		}, "AiKb-load");
		t.setDaemon(true);
		t.start();
	}

	static boolean isReady()
	{
		return _ready;
	}

	/** Loads (or reloads) everything; safe to call again (//aibot reload). */
	static synchronized void load()
	{
		final long started = System.currentTimeMillis();
		AiLore.load(); // Glossary first: its slang extends the synonyms.
		loadSynonyms();
		final Map<Integer, Item> items = new HashMap<>();
		for (Object o : list(read("items.json"), "items"))
		{
			final String name = AiData.getString(o, "name", null);
			if ((name == null) || AiData.getBoolean(o, "quest", false))
			{
				continue;
			}
			final int id = AiData.getInt(o, "id");
			final String desc = clip(AiData.getString(o, "desc", ""), 140);
			items.put(id, new Item(id, name, AiData.getString(o, "sub", ""), AiData.getString(o, "grade", "NONE"), AiData.getInt(o, "price"), AiData.getInt(o, "shop_price"), desc, norm(name)));
		}
		final Map<Integer, Npc> npcs = new HashMap<>();
		final Map<Integer, int[][]> spawnPoints = new HashMap<>();
		final Map<Integer, Integer> spawnTotals = new HashMap<>();
		final List<int[]> packs = new ArrayList<>(); // User quiz 25.12: where the aggressive monsters stand (AiRoutes.setPacks).
		for (Object o : list(read("npcs.json"), "npcs"))
		{
			final String name = AiData.getString(o, "name", null);
			if (name == null)
			{
				continue;
			}
			final List<?> spawns = AiData.getList(o, "spawns");
			final Object first = spawns.isEmpty() ? null : spawns.get(0);
			final int aggro = "Monster".equals(AiData.getString(o, "type", "")) && AiData.getBoolean(o, "aggro", false) ? AiData.getInt(o, "aggro_range") : 0;
			if (!spawns.isEmpty())
			{
				final int[][] kept = new int[Math.min(SPAWNS_KEPT, spawns.size())][];
				int total = 0;
				for (int i = 0; i < spawns.size(); i++)
				{
					final Object sp = spawns.get(i);
					final int count = Math.max(1, AiData.getInt(sp, "count"));
					total += count;
					if (aggro > 0)
					{
						packs.add(new int[]
						{
							AiData.getInt(sp, "x"),
							AiData.getInt(sp, "y"),
							AiData.getInt(sp, "z"),
							AiData.getInt(sp, "r"),
							AiData.getInt(o, "level"),
							count,
							aggro
						});
					}
					if (i < kept.length)
					{
						kept[i] = new int[]
						{
							AiData.getInt(sp, "x"),
							AiData.getInt(sp, "y"),
							AiData.getInt(sp, "z"),
							count
						};
					}
				}
				spawnPoints.put(AiData.getInt(o, "id"), kept);
				spawnTotals.put(AiData.getInt(o, "id"), total);
			}
			final String title = AiData.getString(o, "title", "");
			final int id = AiData.getInt(o, "id");
			npcs.put(id, new Npc(id, name, title == null ? "" : title, AiData.getString(o, "type", ""), AiData.getInt(o, "level"), AiData.getString(o, "region", ""), AiData.getInt(first, "x"), AiData.getInt(first, "y"), AiData.getInt(first, "z"), AiData.getBoolean(o, "aggro", false), norm(name + " " + (title == null ? "" : title))));
		}
		final Map<Integer, List<int[]>> buylists = new HashMap<>();
		final Object shops = read("shops.json");
		final Map<Integer, LuxuryGood> luxury = luxuryOf(list(shops, "lists"));
		for (Object o : list(shops, "lists"))
		{
			if (!"buylist".equals(AiData.getString(o, "kind", "")) || !AiData.getBoolean(o, "usable", false))
			{
				continue;
			}
			final List<int[]> goods = new ArrayList<>();
			for (Object it : AiData.getList(o, "items"))
			{
				goods.add(new int[]
				{
					AiData.getInt(it, "id"),
					AiData.getInt(it, "price")
				});
			}
			for (Object npc : AiData.getList(o, "npcs"))
			{
				buylists.computeIfAbsent(((Double) npc).intValue(), k -> new ArrayList<>()).addAll(goods);
			}
		}
		final Map<Integer, List<Source>> sources = new HashMap<>();
		for (Object o : list(read("item_sources.json"), "items"))
		{
			final List<Source> found = new ArrayList<>();
			for (Object s : AiData.getList(o, "sources"))
			{
				final String how = AiData.getString(s, "how", "?");
				if (!AiData.getBoolean(s, "spawned", true) || how.startsWith("manor") || how.equals("harvest"))
				{
					continue; // A monster that never spawns / castle manor: useless to the bots.
				}
				final List<Integer> ids = new ArrayList<>();
				for (Object n : AiData.getList(s, "npcs"))
				{
					if (n instanceof Double d)
					{
						ids.add(d.intValue());
					}
				}
				if (AiData.get(s, "npc") instanceof Double d)
				{
					ids.add(d.intValue());
				}
				found.add(new Source(how, ids, AiData.getInt(s, "price"), AiData.getDouble(s, "eff")));
			}
			// Shops first (cheapest), then the best drop / spoil chances.
			found.sort(Comparator.comparingInt((Source s) -> s.how().equals("shop") ? 0 : 1).thenComparing(Comparator.comparingDouble(Source::chance).reversed()).thenComparingInt(Source::price));
			sources.put(AiData.getInt(o, "id"), found.size() > SOURCES_PER_ITEM ? new ArrayList<>(found.subList(0, SOURCES_PER_ITEM)) : found);
		}
		final List<Quest> quests = new ArrayList<>();
		final Map<Integer, List<Integer>> questKills = new HashMap<>();
		final Map<Integer, List<Integer>> questItems = new HashMap<>();
		for (Object o : list(read("quests.json"), "quests"))
		{
			final String name = AiData.getString(o, "name", null);
			if ((name == null) || (AiData.getInt(o, "id") <= 0))
			{
				continue;
			}
			final List<Integer> kills = new ArrayList<>();
			for (Object k : AiData.getList(o, "kill_npcs"))
			{
				kills.add(AiData.getInt(k, "id"));
			}
			questKills.put(AiData.getInt(o, "id"), List.copyOf(kills));
			final List<Integer> qItems = new ArrayList<>();
			for (Object it : AiData.getList(o, "quest_items"))
			{
				qItems.add(AiData.getInt(it, "id"));
			}
			questItems.put(AiData.getInt(o, "id"), List.copyOf(qItems));
			final List<?> starts = AiData.getList(o, "start_npcs");
			final String start = starts.isEmpty() ? "" : AiData.getString(starts.get(0), "name", "?") + " (" + AiData.getString(starts.get(0), "region", "?") + ")";
			final Object rewards = AiData.get(o, "rewards");
			final List<String> reward = new ArrayList<>();
			if (AiData.getInt(rewards, "adena") > 0)
			{
				reward.add(AiData.getInt(rewards, "adena") + " адены");
			}
			if (AiData.getInt(rewards, "exp") > 0)
			{
				reward.add(AiData.getInt(rewards, "exp") + " опыта");
			}
			for (Object it : AiData.getList(rewards, "items"))
			{
				if (reward.size() < 5)
				{
					reward.add(AiData.getString(it, "name", "?") + " x" + AiData.getInt(it, "count"));
				}
			}
			final Object max = AiData.get(o, "max_level");
			quests.add(new Quest(AiData.getInt(o, "id"), name, AiData.getInt(o, "min_level"), max instanceof Double d ? d.intValue() : 0, start, String.join(", ", reward), clip(AiData.getString(o, "description", "").replace('\n', ' '), 160), norm(name)));
		}
		final Map<Integer, String> towns = new HashMap<>();
		for (Object t : list(read("travel.json"), "towns"))
		{
			for (Object e : AiData.getList(t, "edges"))
			{
				final int to = AiData.getInt(e, "to");
				if ((AiData.get(e, "to") instanceof Double) && (to >= 0))
				{
					towns.putIfAbsent(to, AiData.getString(e, "name", "?"));
				}
			}
		}
		_items = Collections.unmodifiableMap(items);
		_npcs = Collections.unmodifiableMap(npcs);
		_quests = List.copyOf(quests);
		_spawns = Collections.unmodifiableMap(spawnPoints);
		_spawnTotals = Collections.unmodifiableMap(spawnTotals);
		_questKills = Collections.unmodifiableMap(questKills);
		_questItems = Collections.unmodifiableMap(questItems);
		_buylists = Collections.unmodifiableMap(buylists);
		_luxury = Collections.unmodifiableMap(luxury);
		_sources = Collections.unmodifiableMap(sources);
		_sellers = new java.util.concurrent.ConcurrentHashMap<>(); // After the data it is built from.
		_townNames = Collections.unmodifiableMap(towns);
		AiRoutes.setPacks(packs);
		_ready = !items.isEmpty();
		LOGGER.info("AiKb: loaded " + items.size() + " items, " + npcs.size() + " NPCs, " + buylists.size() + " shops, " + quests.size() + " quests, " + towns.size() + " towns, " + _synonyms.size() + " synonym lines in " + (System.currentTimeMillis() - started) + " ms.");
		if (AiDebugLog.on())
		{
			AiDebugLog.log("-", "SYS", "AiKb loaded: " + items.size() + " items, " + npcs.size() + " NPCs, " + buylists.size() + " shops, " + quests.size() + " quests, " + towns.size() + " towns, " + _synonyms.size() + " synonyms, " + (System.currentTimeMillis() - started) + " ms");
		}
	}

	/** ADR-0076 (owner quiz 16.12): the exchanges of the Giran Luxury Shop paid with D / C crystals alone, one piece a line ({@code lists} of shops.json). */
	private static Map<Integer, LuxuryGood> luxuryOf(List<?> lists)
	{
		final Map<Integer, LuxuryGood> out = new LinkedHashMap<>();
		for (Object o : lists)
		{
			if (!"multisell".equals(AiData.getString(o, "kind", "")) || !AiData.getBoolean(o, "usable", false))
			{
				continue;
			}
			int npcId = 0;
			for (Object npc : AiData.getList(o, "npcs"))
			{
				if ((npc instanceof Double d) && ((d.intValue() == LUXURY_WEAPONS_NPC) || (d.intValue() == LUXURY_ARMOR_NPC)))
				{
					npcId = d.intValue();
				}
			}
			for (Object e : npcId == 0 ? List.of() : AiData.getList(o, "entries"))
			{
				final List<?> goods = AiData.getList(e, "out");
				final Map<Integer, Integer> pay = new LinkedHashMap<>();
				for (Object i : AiData.getList(e, "in"))
				{
					pay.merge(AiData.getInt(i, "id"), AiData.getInt(i, "count"), Integer::sum);
				}
				if ((goods.size() == 1) && (AiData.getInt(goods.get(0), "count") == 1) && !pay.isEmpty() && pay.keySet().stream().allMatch(id -> (id == AiPet.CRYSTAL_D) || (id == AiPet.CRYSTAL_C)))
				{
					final int itemId = AiData.getInt(goods.get(0), "id");
					out.putIfAbsent(itemId, new LuxuryGood(AiData.getInt(o, "list"), npcId, itemId, Collections.unmodifiableMap(pay)));
				}
			}
		}
		return out;
	}

	private static Object read(String file)
	{
		final Path path = AiData.KB_DIR.resolve(file);
		try
		{
			return Files.exists(path) ? AiData.parseJson(Files.readString(path, StandardCharsets.UTF_8)) : null;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiKb: cannot read " + path.toAbsolutePath(), e);
			return null;
		}
	}

	private static List<?> list(Object root, String key)
	{
		return root == null ? List.of() : AiData.getList(root, key);
	}

	/** Reads data/aibots/synonyms.txt (creates it with the default slang on the first start). */
	static void loadSynonyms()
	{
		final List<String[]> result = new ArrayList<>();
		try
		{
			if (!Files.exists(SYNONYMS))
			{
				Files.createDirectories(SYNONYMS.getParent());
				Files.writeString(SYNONYMS, DEFAULT_SYNONYMS, StandardCharsets.UTF_8);
			}
			for (String raw : Files.readAllLines(SYNONYMS, StandardCharsets.UTF_8))
			{
				final String line = raw.trim();
				final int arrow = line.indexOf("=>");
				if (line.isEmpty() || line.startsWith("#") || (arrow <= 0))
				{
					continue;
				}
				final String expansion = line.substring(arrow + 2).trim();
				for (String key : line.substring(0, arrow).split(","))
				{
					final String k = norm(key);
					if (!k.isEmpty() && !expansion.isEmpty())
					{
						result.add(new String[]
						{
							k,
							expansion
						});
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiKb: cannot read " + SYNONYMS.toAbsolutePath() + ": " + e.getMessage());
		}
		// Slang of kb\glossary.json (AiLore) that names one kind of item; the user's synonyms.txt wins on the same key.
		final Set<String> own = new HashSet<>();
		for (String[] pair : result)
		{
			own.add(pair[0]);
		}
		for (String[] pair : AiLore.synonymPairs())
		{
			if (own.add(pair[0]))
			{
				result.add(pair);
			}
		}
		// Longer keys first: "банка маны" must win over "банка".
		result.sort((a, b) -> Integer.compare(b[0].length(), a[0].length()));
		_synonyms = List.copyOf(result);
	}

	// ---------------------------------------------------------------- normalisation

	/** Lower case, Cyrillic -> Latin, punctuation -> spaces. "Баночек ХП!" -> "banochek hp". */
	static String norm(String text)
	{
		if (text == null)
		{
			return "";
		}
		return AiSocial.transliterate(text.toLowerCase(Locale.ROOT)).replace("'", "").replaceAll("[^a-z0-9]+", " ").trim();
	}

	private static String clip(String text, int max)
	{
		if (text == null)
		{
			return "";
		}
		return text.length() <= max ? text : text.substring(0, max - 1) + "…";
	}

	private static boolean hasWord(String normText, String word)
	{
		return (" " + normText + " ").contains(" " + word + " ");
	}

	private static boolean hasPhrase(String normText, String phrase)
	{
		return (" " + normText + " ").contains(" " + phrase + " ");
	}

	/** The query with slang replaced by its meaning ("пару баночек хп" -> "paru healing potion healing potion"). */
	static String expand(String query)
	{
		String rest = " " + norm(query) + " ";
		for (String[] syn : _synonyms)
		{
			if (rest.contains(" " + syn[0] + " "))
			{
				rest = rest.replace(" " + syn[0] + " ", " " + norm(syn[1]) + " "); // Longer keys first: "банки хп" is not also "банки" + "хп".
			}
		}
		return rest.replaceAll("\\s+", " ").trim();
	}

	/** Expansions only (the synonym targets for the query), e.g. "хп банки" -> ["Healing Potion"]. */
	static List<String> expansions(String query)
	{
		final Set<String> out = new LinkedHashSet<>();
		String rest = " " + norm(query) + " ";
		for (String[] syn : _synonyms)
		{
			if (rest.contains(" " + syn[0] + " "))
			{
				out.add(syn[1]);
				rest = rest.replace(" " + syn[0] + " ", " ");
			}
		}
		return new ArrayList<>(out);
	}

	private static final Set<String> STOP = Set.of("a", "the", "of", "i", "v", "na", "s", "za", "do", "po", "dlya", "kak", "gde", "chto", "kto", "mne", "ya", "ty", "eto", "kupi", "kupit", "kuplyu", "prodaet", "prodayut", "nado", "nuzhno", "paru", "para", "dve", "dva", "tri", "est", "li", "skolko", "stoit", "cena", "price", "for", "in", "to", "and", "ili", "u", "ne", "lineage", "interlude", "l2");

	private static List<String> words(String normText)
	{
		final List<String> out = new ArrayList<>();
		for (String w : normText.split(" "))
		{
			if ((w.length() >= 2) && !STOP.contains(w) && !out.contains(w))
			{
				out.add(w);
			}
		}
		return out;
	}

	/** Score of a name against the query words: whole-word matches, exact name, prefix. */
	private static int score(String normName, String normQuery, List<String> qWords)
	{
		if (normName.isEmpty() || qWords.isEmpty())
		{
			return 0;
		}
		int s = 0;
		int matched = 0;
		for (String w : qWords)
		{
			if (hasWord(normName, w))
			{
				matched++;
				s += 10;
			}
			else if ((w.length() >= 4) && normName.contains(w))
			{
				matched++;
				s += 4;
			}
		}
		if (matched == 0)
		{
			return 0;
		}
		if (normName.equals(normQuery))
		{
			s += 200;
		}
		else if (hasPhrase(normQuery, normName))
		{
			s += 60; // The whole name is in the query ("buy Lesser Healing Potion x2").
		}
		final int nameWords = normName.split(" ").length;
		s -= Math.max(0, nameWords - matched) * 2; // Prefer names without extra words.
		return s;
	}

	/**
	 * R5-W: places matching the question (AiJourney.findPlaces: teleport destinations, hunting zones, towns, glossary slang like
	 * «крума»), each with who flies there and - for an asking bot - the whole way from it (walks, teleports, fees).
	 * Only a whole place name counts when the question is not about a place.
	 */
	private static void placeHits(String query, boolean wantsPlace, int x, int y, int z, long adena, int[] soe, List<Hit> hits)
	{
		int shown = 0;
		for (AiJourney.Scored sp : AiJourney.findPlaces(query, 3))
		{
			if (!wantsPlace && (sp.score() < 100))
			{
				continue;
			}
			final AiJourney.Place p = sp.place();
			final StringBuilder text = new StringBuilder(p.name()).append(" (").append(p.kind()).append(")");
			final List<AiJourney.Offer> offers = AiJourney.offers(p.name());
			if (!offers.isEmpty())
			{
				final List<String> who = new ArrayList<>();
				for (AiJourney.Offer o : offers)
				{
					if (who.size() < 3)
					{
						who.add(o.tp().name() + " в " + o.tp().where() + (o.dest().fee() > 0 ? " за " + o.dest().fee() : " бесплатно"));
					}
				}
				text.append("; телепорт туда: ").append(String.join(", ", who));
			}
			// Teleporters standing at the place itself (Siff at the entrance of the Elven Ruins flies inside).
			final List<String> here = new ArrayList<>();
			for (AiJourney.Teleporter t : AiJourney.teleporters())
			{
				if ((t.town() < 0) && (Math.hypot(t.x() - p.x(), t.y() - p.y()) <= 3000) && (Math.abs(t.z() - p.z()) < 1500) && (here.size() < 2))
				{
					final List<String> to = new ArrayList<>();
					for (AiJourney.Dest d : t.dests())
					{
						if (to.size() < 3)
						{
							to.add(d.label());
						}
					}
					here.add(t.name() + " -> " + String.join(" / ", to));
				}
			}
			if (!here.isEmpty())
			{
				text.append("; там стоит телепортист ").append(String.join("; ", here));
			}
			if ((z != Integer.MIN_VALUE) && (shown++ < 2))
			{
				text.append("; как добраться от тебя: ").append(wayText(x, y, z, adena, soe, p.x(), p.y(), p.z()));
			}
			hits.add(new Hit(sp.score() + (wantsPlace ? 40 : 0), "место", text.toString()));
		}
	}

	/** The way from the bot to a point, honest: affordable now, or what it would cost. */
	static String wayText(int x, int y, int z, long adena, int[] soe, int tx, int ty, int tz)
	{
		final AiRoutes.Field field = AiRoutes.field(x, y, z);
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(adena), soe), tx, ty, tz);
		if (plan.exists())
		{
			return plan.describe();
		}
		final AiJourney.Plan rich = AiJourney.toPoint(AiJourney.reach(field, Long.MAX_VALUE, soe), tx, ty, tz);
		return rich.exists() ? "сейчас не по карману - нужно " + rich.fee() + " адены, а у тебя " + adena + ": " + rich.describe() : "дороги туда не знаю ни пешком, ни телепортами (попроси, чтобы показали)";
	}

	/** Words that do not tell one place from another ("Town of Giran", "Cruma Tower 1st floor"). */
	private static final Set<String> PLACE_GENERIC = Set.of("town", "village", "castle", "tower", "floor", "dungeon", "inside", "outside", "entrance", "level", "area", "region", "territory", "northern", "southern", "eastern", "western", "1st", "2nd", "3rd", "4th", "3th", "the", "of", "to", "near", "center", "front", "square", "gorod", "derevnya", "selo", "bashnya", "vhod", "vnutri", "ryadom");

	/**
	 * R5-W: how well a place name matches a question about a place ("как добраться до elven ruins" vs "Elven Ruins" / "Elven Village").
	 * The whole name in the question wins (100+); otherwise the matched words, but at least one of them must tell places apart
	 * ("elven" alone is a word of many places and items - 30.10: "путь к Elven Ruins" found the Elven Sword).
	 */
	static int placeScore(String normName, String normQuery)
	{
		if (normName.isBlank() || normQuery.isBlank())
		{
			return 0;
		}
		if (hasPhrase(normQuery, normName))
		{
			return 100 + normName.length();
		}
		final String[] nameWords = normName.split(" ");
		int matched = 0;
		int distinct = 0;
		int distinctInName = 0;
		int unmatchedDistinct = 0;
		int exactHits = 0;
		for (String w : nameWords)
		{
			if (w.length() < 2)
			{
				continue;
			}
			final boolean generic = PLACE_GENERIC.contains(w);
			if (!generic)
			{
				distinctInName++;
			}
			final boolean exact = hasWord(normQuery, w);
			if (exact || ((w.length() >= 5) && normQuery.contains(w.substring(0, w.length() - 1))))
			{
				matched++;
				exactHits += exact ? 1 : 0;
				if (!generic)
				{
					distinct++;
				}
			}
			else if (!generic)
			{
				unmatchedDistinct++;
			}
		}
		if ((distinct == 0) || (matched < 1))
		{
			return 0;
		}
		// "Elven Fortress" for "Elven Sword": one of two telling words is not a match.
		final int base = distinct >= 2 ? 60 : (distinctInName >= 2 ? 25 : 45);
		return base + (matched * 5) + (exactHits * 4) - (unmatchedDistinct * 8); // "gludin": Gludin over Gludio (a word ending match).
	}

	// ---------------------------------------------------------------- items, shops, sources

	static Item getItem(int id)
	{
		return _items.get(id);
	}

	/** ADR-0056: spawn points {x, y, z, count} of the NPC (the first {@value #SPAWNS_KEPT}); empty when it never spawns by itself. */
	static int[][] spawnsOf(int npcId)
	{
		final int[][] spawns = _spawns.get(npcId);
		return spawns == null ? new int[0][] : spawns;
	}

	/** ADR-0056: how many of the NPC stand in the world (0 = spawned by a script only). */
	static int spawnTotal(int npcId)
	{
		return _spawnTotals.getOrDefault(npcId, 0);
	}

	/** ADR-0056: monsters the quest's script listens to (addKillId), in the script's order. */
	static List<Integer> questKills(int questId)
	{
		return _questKills.getOrDefault(questId, List.of());
	}

	/** ADR-0056: the quest's own items (registerQuestItems). */
	static List<Integer> questItems(int questId)
	{
		return _questItems.getOrDefault(questId, List.of());
	}

	static Npc getNpc(int id)
	{
		return _npcs.get(id);
	}

	static java.util.Collection<Npc> npcs() // Every NPC of npcs.json, spawned or not (AiNpcNames); the same view until a reload.
	{
		return _npcs.values();
	}

	static String townName(int index)
	{
		return _townNames.getOrDefault(index, "город #" + index);
	}

	static Map<Integer, String> townNames()
	{
		return _townNames;
	}

	/** ADR-0076: the Luxury Shop's exchange for this piece of gear, {@code null} - none (or the KB is not loaded yet). */
	static LuxuryGood luxury(int itemId)
	{
		final LuxuryGood g = _luxury.get(itemId);
		return (g == null) || (AiData.getGear(itemId) == null) ? null : g;
	}

	/** ADR-0076: the gear the Luxury Shop exchanges for crystals, in the order of the KB (the crystals of souls are no gear; AiData may load after this KB - asked here). */
	static List<LuxuryGood> luxuryGoods()
	{
		final List<LuxuryGood> out = new ArrayList<>(_luxury.size());
		for (LuxuryGood g : _luxury.values())
		{
			if (AiData.getGear(g.itemId()) != null)
			{
				out.add(g);
			}
		}
		return out;
	}

	/** Goods of an NPC merchant: [itemId, price]; empty if it sells nothing. */
	static List<int[]> buylist(int npcId)
	{
		return _buylists.getOrDefault(npcId, List.of());
	}

	/** @return the NPC's price of the item, or -1 if it does not sell it */
	static int shopPrice(int npcId, int itemId)
	{
		for (int[] g : buylist(npcId))
		{
			if (g[0] == itemId)
			{
				return g[1];
			}
		}
		return -1;
	}

	/** ADR-0090: merchants of an item, found once per KB load (JFR 20.12, 701 bots: the scan of every buylist was 5 % of the server's CPU). */
	private static volatile Map<Integer, HashSet<Integer>> _sellers = new java.util.concurrent.ConcurrentHashMap<>();

	/** NPC ids of merchants that sell the item (the caller's own copy, in the order of the first search: callers remove from it). */
	@SuppressWarnings("unchecked")
	static Set<Integer> sellersOf(int itemId)
	{
		return (Set<Integer>) _sellers.computeIfAbsent(itemId, AiKb::findSellers).clone();
	}

	private static HashSet<Integer> findSellers(int itemId)
	{
		final HashSet<Integer> out = new HashSet<>();
		for (Source s : _sources.getOrDefault(itemId, List.of()))
		{
			if (s.how().equals("shop"))
			{
				out.addAll(s.npcs());
			}
		}
		for (Map.Entry<Integer, List<int[]>> e : _buylists.entrySet())
		{
			for (int[] g : e.getValue())
			{
				if (g[0] == itemId)
				{
					out.add(e.getKey());
					break;
				}
			}
		}
		return out;
	}

	/**
	 * The item the text names, or {@code null} when nothing or more than one item fits (the model then gets the candidates
	 * and must pick an exact name - the code never guesses between "Soulshot: No Grade" and "Beast Soulshot").
	 * Exact name (any case) wins; several items with the same name (datapack duplicates) - the one NPCs sell, lowest id.
	 */
	static Item resolveItem(String text)
	{
		if ((text == null) || text.isBlank() || !_ready)
		{
			return null;
		}
		final String q = norm(text);
		final String expanded = expand(text);
		Item exact = null;
		for (Item item : _items.values())
		{
			if (item.norm().equals(q) && ((exact == null) || better(item, exact)))
			{
				exact = item;
			}
		}
		if (exact != null)
		{
			return exact;
		}
		if (!expanded.equals(q))
		{
			// Slang ("хп", "соски") names a kind of item, not one item: the model picks the exact one (by level, shop, adena).
			final List<Item> kinds = findItems(text, 2);
			return (kinds.size() == 1) ? kinds.get(0) : null;
		}
		final List<String> qw = words(expanded);
		Item best = null;
		int bestScore = 0;
		int second = 0;
		for (Item item : _items.values())
		{
			int s = score(item.norm(), expanded, qw);
			if (s <= 0)
			{
				continue;
			}
			if (item.shopPrice() > 0)
			{
				s += 3;
			}
			if ((best != null) && best.norm().equals(item.norm()))
			{
				if (better(item, best))
				{
					best = item; // Same name, another id: not a second candidate.
				}
				continue;
			}
			if (s > bestScore)
			{
				second = bestScore;
				best = item;
				bestScore = s;
			}
			else if (s > second)
			{
				second = s;
			}
		}
		// Must match most of the meaningful words, and clearly better than the next candidate.
		return (best != null) && (bestScore >= Math.max(10, qw.size() * 6)) && ((bestScore - second) >= 6) ? best : null;
	}

	/** Same-name duplicates: the one NPC merchants sell, then the lower id. */
	private static boolean better(Item a, Item b)
	{
		final boolean sa = !sellersOf(a.id()).isEmpty();
		final boolean sb = !sellersOf(b.id()).isEmpty();
		return sa != sb ? sa : a.id() < b.id();
	}

	/** Several candidate items for a text (for "did you mean" answers to the model); one per name. */
	static List<Item> findItems(String text, int limit)
	{
		final String expanded = expand(text);
		final List<String> qw = words(expanded);
		final Map<String, Item> byName = new HashMap<>();
		final Map<Integer, Integer> scores = new HashMap<>();
		for (Item item : _items.values())
		{
			final int s = score(item.norm(), expanded, qw) + (item.shopPrice() > 0 ? 3 : 0);
			final Item same = byName.get(item.norm());
			if ((s > 3) && ((same == null) || better(item, same)))
			{
				byName.put(item.norm(), item);
				scores.put(item.id(), s);
			}
		}
		final List<Item> found = new ArrayList<>(byName.values());
		found.sort((a, b) -> scores.get(b.id()) != scores.get(a.id()).intValue() ? Integer.compare(scores.get(b.id()), scores.get(a.id())) : Integer.compare(a.id(), b.id()));
		return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
	}

	/** NPCs whose name (or "name title") matches the text best; spawned ones only. */
	static List<Npc> findNpcs(String text, int limit)
	{
		final String q = norm(text);
		final String expanded = expand(text);
		final List<String> qw = words(expanded);
		final List<Npc> found = new ArrayList<>();
		final Map<Integer, Integer> scores = new HashMap<>();
		for (Npc npc : _npcs.values())
		{
			if ((npc.x() == 0) && (npc.y() == 0))
			{
				continue;
			}
			int s = score(npc.norm(), expanded, qw);
			if (norm(npc.name()).equals(q))
			{
				s += 200;
			}
			if (s > 0)
			{
				found.add(npc);
				scores.put(npc.id(), s);
			}
		}
		found.sort((a, b) -> Integer.compare(scores.get(b.id()), scores.get(a.id())));
		return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
	}

	/** Town index (AiData towns) whose name matches the text, or -1. */
	static int findTown(String text)
	{
		final String q = norm(text);
		if (q.isEmpty())
		{
			return -1;
		}
		int best = -1;
		int bestScore = 0;
		for (Map.Entry<Integer, String> e : _townNames.entrySet())
		{
			final String n = norm(e.getValue());
			int s = 0;
			for (String w : words(q))
			{
				if (hasWord(n, w) && !w.equals("town") && !w.equals("village"))
				{
					s += 10;
				}
			}
			if (s > bestScore)
			{
				best = e.getKey();
				bestScore = s;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- formatting for the model

	private static String npcPlace(int npcId)
	{
		final Npc n = _npcs.get(npcId);
		return n == null ? "NPC " + npcId : n.name() + (n.region().isEmpty() ? "" : " (" + n.region() + ")");
	}

	/** "Healing Potion: зелье, ... цена 330; продают: Katerina (Talking Island Town), ..." */
	static String describeItem(Item item, boolean withSources)
	{
		final StringBuilder sb = new StringBuilder(item.name());
		sb.append(" [").append(item.sub().isEmpty() ? "предмет" : item.sub().toLowerCase(Locale.ROOT));
		if (!"NONE".equals(item.grade()) && !item.grade().isEmpty())
		{
			sb.append(", грейд ").append(item.grade());
		}
		sb.append(']');
		if (item.shopPrice() > 0)
		{
			sb.append(", в магазине ").append(item.shopPrice()).append(" адены");
		}
		else if (item.price() > 0)
		{
			sb.append(", цена ~").append(item.price());
		}
		if (!item.desc().isEmpty())
		{
			sb.append(". ").append(item.desc());
		}
		if (withSources)
		{
			final List<Source> src = _sources.getOrDefault(item.id(), List.of());
			final List<String> shops = new ArrayList<>();
			final List<String> other = new ArrayList<>();
			for (Source s : src)
			{
				if (s.how().equals("shop"))
				{
					for (int npc : s.npcs())
					{
						if (shops.size() < 3)
						{
							shops.add(npcPlace(npc));
						}
					}
				}
				else if (other.size() < 3)
				{
					final String who = s.npcs().isEmpty() ? "" : " с " + npcPlace(s.npcs().get(0));
					other.add(switch (s.how())
					{
						case "drop" -> "дроп" + who + (s.chance() > 0 ? String.format(Locale.ROOT, " %.1f%%", s.chance()) : "");
						case "spoil" -> "спойл" + who + (s.chance() > 0 ? String.format(Locale.ROOT, " %.1f%%", s.chance()) : "");
						case "craft" -> "крафт";
						case "quest" -> "награда квеста";
						default -> s.how() + who;
					});
				}
			}
			final int sellerCount = sellersOf(item.id()).size();
			if (!shops.isEmpty())
			{
				sb.append(". Продают NPC: ").append(String.join(", ", shops)).append(sellerCount > shops.size() ? " и ещё " + (sellerCount - shops.size()) : "");
			}
			else
			{
				sb.append(". NPC не продают");
			}
			if (!other.isEmpty())
			{
				sb.append(". Ещё: ").append(String.join("; ", other));
			}
		}
		return sb.toString();
	}

	/**
	 * Knowledge-base lookup for the model: items (price, sellers, drops), quests, NPCs, hunting zones, plus cached web answers.
	 * @param query the model's text, any language / slang
	 * @param level the bot's level (zones and quests near it rank higher)
	 * @param x the bot's position (closer hunting zones rank higher; 0,0 = unknown)
	 * @param y the bot's position
	 * @param maxChars size limit of the answer
	 */
	static String lookup(String query, int level, int x, int y, int maxChars)
	{
		return lookup(query, level, x, y, Integer.MIN_VALUE, 0, null, maxChars);
	}

	/** Words of a question about a place / a way ("как добраться", "путь к", "где находится", "how to get"), normalised. */
	private static final String[] PLACE_INTENT =
	{
		"dobrat",
		"doyti",
		"doiti",
		"dojti",
		"popast",
		"proyti",
		"proiti",
		"zayti",
		"zaiti",
		"put",
		"puti",
		"doroga",
		"dorogu",
		"marshrut",
		"gde nahod",
		"gde eto",
		"kuda idti",
		"kak idti",
		"kak doletet",
		"teleport v",
		"tp v",
		"vhod",
		"lokac",
		"how to get",
		"how do i get",
		"where is",
		"way to",
		"route"
	};

	/** R5-W: the question is about a place or a way to it. */
	static boolean wantsPlace(String normQuery)
	{
		final String q = " " + normQuery + " ";
		for (String w : PLACE_INTENT)
		{
			if (q.contains(" " + w))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @param z the asking bot's z ({@code Integer.MIN_VALUE}: unknown - places are listed without the way from the bot)
	 * @param adena the bot's adena (teleport fees of the way), @param soe where its Scroll of Escape would take it, or {@code null}
	 */
	static String lookup(String query, int level, int x, int y, int z, long adena, int[] soe, int maxChars)
	{
		if (!_ready)
		{
			return "база знаний ещё загружается, попробуй позже";
		}
		final String q = norm(query);
		final String expanded = expand(query);
		final List<String> qw = words(expanded);
		if (qw.isEmpty())
		{
			return "пустой запрос";
		}
		final boolean wantsQuest = hasWord(q, "kvest") || hasWord(q, "kvesty") || hasWord(q, "quest") || hasWord(q, "kvestov");
		final boolean wantsZone = hasPhrase(expanded, "hunting zone") || hasWord(q, "mob") || hasWord(q, "moby") || hasWord(q, "mobov") || hasWord(q, "zona") || hasWord(q, "lokaciya");
		final boolean wantsPlace = wantsPlace(q);
		final List<Hit> hits = new ArrayList<>();
		// R5-W: places - teleport destinations, hunting zones, towns - with the way from the asking bot (AiJourney).
		placeHits(query, wantsPlace, x, y, z, adena, soe, hits);
		// Items (a question about places / quests lists items only on a strong match; about a way - only the whole name)
		for (Item item : findItems(query, 4))
		{
			final int s = score(item.norm(), expanded, qw) + (item.shopPrice() > 0 ? 3 : 0);
			if (((wantsZone || wantsQuest) && (s < 20)) || (wantsPlace && !hasPhrase(expanded, item.norm())))
			{
				continue; // 30.10: "путь к Elven Ruins" answered with the Elven Sword six times.
			}
			hits.add(new Hit(s, "предмет", describeItem(item, hits.stream().filter(h -> h.category().equals("предмет")).count() < 2)));
		}
		// Quests
		final List<Quest> qs = new ArrayList<>();
		for (Quest quest : _quests)
		{
			int s = score(quest.norm(), expanded, qw);
			if (wantsZone && !wantsQuest && (s < 20))
			{
				continue;
			}
			if (wantsQuest && (s == 0) && (level > 0) && (quest.minLevel() <= level) && ((quest.maxLevel() == 0) || (quest.maxLevel() >= level)) && (quest.minLevel() >= (level - 8)))
			{
				s = 8; // "квест на мой уровень".
			}
			if (s > 0)
			{
				qs.add(quest);
				hits.add(new Hit(s + (wantsQuest ? 15 : 0), "квест", quest.name() + " (с " + quest.minLevel() + " ур." + (quest.maxLevel() > 0 ? " до " + quest.maxLevel() : "") + "): начать у " + (quest.start().isEmpty() ? "?" : quest.start()) + (quest.rewards().isEmpty() ? "" : "; награда: " + quest.rewards()) + (quest.desc().isEmpty() ? "" : ". " + quest.desc())));
			}
		}
		// NPCs (asked about the way: how to get to the first one)
		boolean wayShown = false;
		for (Npc npc : findNpcs(query, 3))
		{
			final int s = score(npc.norm(), expanded, qw);
			String way = "";
			if (wantsPlace && !wayShown && (z != Integer.MIN_VALUE) && ((npc.x() != 0) || (npc.y() != 0)))
			{
				wayShown = true;
				way = "; как дойти от тебя: " + wayText(x, y, z, adena, soe, npc.x(), npc.y(), npc.z());
			}
			hits.add(new Hit(s + (way.isEmpty() ? 0 : 20), "NPC", npc.name() + (npc.title().isEmpty() ? "" : " (" + npc.title() + ")") + ", " + (npc.type().equals("Monster") || npc.aggro() || npc.type().equals("RaidBoss") ? "моб " + npc.level() + " ур." + (npc.aggro() ? ", агрессивный" : "") : npc.type()) + (npc.region().isEmpty() ? "" : ", где: " + npc.region()) + way));
		}
		// Hunting zones (one per name; for "где качаться" the fitting ones near the bot first)
		final Set<String> zoneNames = new HashSet<>();
		final boolean known = (x != 0) || (y != 0);
		// R5-W: "где качаться" - fitting zones ranked by the real way from the bot (walks + teleports it can pay), not the straight line.
		final AiJourney.Reach reach = wantsZone && known && (z != Integer.MIN_VALUE) ? AiJourney.reach(AiRoutes.field(x, y, z), AiJourney.budget(adena), soe) : null;
		for (AiData.Zone zone : AiData.getZones())
		{
			int s = score(norm(zone.name()), expanded, qw);
			int d = known ? (int) Math.hypot(zone.x() - x, zone.y() - y) : -1;
			String way = "";
			if (wantsZone && (level > 0) && AiRoutes.fits(zone, level))
			{
				if (reach != null)
				{
					final AiJourney.Plan plan = AiJourney.toZone(reach, zone);
					d = plan.exists() ? (int) plan.cost() : Integer.MAX_VALUE / 2;
					way = plan.exists() && !plan.walkOnly() ? " (" + plan.describe() + ")" : "";
				}
				s += 8 + (known ? Math.max(0, 12 - (d / 5000)) : 0);
			}
			if ((s > 0) && zoneNames.add(zone.name()))
			{
				hits.add(new Hit(s + (wantsZone ? 10 : 0), "место охоты", zone.name() + ", мобы " + zone.lvlMin() + "-" + zone.lvlMax() + " ур." + (zone.aggroShare() > 0.3 ? ", много агрессивных" : "") + ((d >= 0) && (d < (Integer.MAX_VALUE / 2)) ? ", от тебя ~" + d + " шагов" + way : "")));
			}
		}
		// Web answers found earlier (AiWeb cache).
		for (String cached : AiWeb.searchCache(qw, 2))
		{
			hits.add(new Hit(12, "из интернета", cached));
		}
		if (hits.isEmpty())
		{
			return "в базе ничего не нашлось по «" + query + "»" + (AiWeb.enabled() ? " (можно поискать в интернете: tool web)" : "");
		}
		hits.sort((a, b) -> Integer.compare(b.score(), a.score()));
		final StringBuilder sb = new StringBuilder();
		final Map<String, Integer> perCategory = new HashMap<>();
		final List<String> exp = expansions(query);
		if (!exp.isEmpty())
		{
			sb.append("(сленг понят как: ").append(String.join(", ", exp)).append(")\n");
		}
		for (Hit h : hits)
		{
			final int n = perCategory.merge(h.category(), 1, Integer::sum);
			if (n > 3)
			{
				continue;
			}
			final String line = "- " + h.category() + ": " + h.text() + "\n";
			if ((sb.length() + line.length()) > maxChars)
			{
				break;
			}
			sb.append(line);
		}
		return sb.toString().trim();
	}
}
