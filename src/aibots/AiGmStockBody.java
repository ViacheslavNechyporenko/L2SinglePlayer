/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1002 (owner quiz 28.12): the hands of the GM shop's stock - the catalog of the server's items for the page "GM shop" (the
 * knowledge base's items with the icon of the server's template), the answers of the page's paths, and the stock brought into the
 * game: the multisell lists and the NPC windows written as files of the datapack, the core's multisells read again.
 * Body file (CLAUDE.md 2.3): core calls allowed - ItemData, MultisellData, HtmCache, ThreadPool. Part of the family AiGmShop: called
 * by AiMap (the paths) and AiGmShop (the start).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.cache.HtmCache;
import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;

/** The catalog, the page's answers ({@link #stateJson}, {@link #catalogJson}, {@link #save}) and {@link #apply}. */
final class AiGmStockBody
{
	private static final Logger LOGGER = Logger.getLogger(AiGmStockBody.class.getName());

	static final Path MULTISELL_DIR = Path.of("data", "multisell", "custom");
	static final Path HTML_DIR = Path.of("data", "html", "merchant");
	/** A multisell file of the GM shop: this name and the NPC of the shop inside (gen_gmshop.py and this file write such). */
	private static final Pattern LIST_FILE = Pattern.compile("91\\d{5}\\.xml");
	private static final Pattern PAGE_FILE = Pattern.compile(AiGmShop.NPC_ID + "(-\\d+)?\\.htm");
	/** The longest description the catalog carries. */
	private static final int DESC_MAX = 400;

	private static volatile String _catalog;
	private static volatile Map<Integer, String[]> _places;
	private static volatile boolean _started;

	private AiGmStockBody()
	{
	}

	// ---------------------------------------------------------------- the catalog

	/** Item id - {category, part, grade, name} of every item of the catalog. */
	static Map<Integer, String[]> places()
	{
		if (_places == null)
		{
			build();
		}
		return _places;
	}

	/** GET /api/gmshop/catalog: every item of the server the page can put into the shop (built once). */
	static String catalogJson()
	{
		if (_catalog == null)
		{
			build();
		}
		return _catalog;
	}

	private static synchronized void build()
	{
		if ((_catalog != null) && (_places != null))
		{
			return;
		}
		final Map<Integer, String[]> places = new HashMap<>();
		final StringBuilder sb = new StringBuilder("{\"items\":[");
		boolean first = true;
		final Object kb = AiData.readKb("items.json");
		final Object list = kb instanceof Map<?, ?> m ? m.get("items") : null;
		if (list instanceof List<?> items)
		{
			for (Object o : items)
			{
				final String name = AiData.getString(o, "name", null);
				final int id = AiData.getInt(o, "id");
				final ItemTemplate t = id > 0 ? ItemData.getInstance().getTemplate(id) : null;
				if ((name == null) || name.isBlank() || (t == null) || AiData.getBoolean(o, "herb", false))
				{
					continue;
				}
				final List<String> roles = new ArrayList<>();
				if ((o instanceof Map<?, ?> om) && (om.get("roles") instanceof List<?> rl))
				{
					for (Object r : rl)
					{
						roles.add(String.valueOf(r));
					}
				}
				final AiGmStock.Slot slot = AiGmStock.slotOf(new AiGmStock.Kind(AiData.getString(o, "type", ""), AiData.getString(o, "sub", ""), AiData.getString(o, "bodypart", ""), AiData.getString(o, "handler", ""), roles, AiData.getBoolean(o, "quest", false), name));
				String grade = AiData.getString(o, "grade", "NONE");
				if (!AiGmStock.GRADES.contains(grade))
				{
					grade = "NONE";
				}
				// The review of 29.12 (AiGmStock.bounds): the least adena price the core lets a list keep, the greatest price that cannot
				// overflow price x amount.
				final long lo = GeneralConfig.CORRECT_PRICES ? Math.max(0, t.getReferencePrice() / 2) : 0;
				final long hi = t.isStackable() ? Integer.MAX_VALUE / Math.max(1, GeneralConfig.MULTISELL_AMOUNT_LIMIT) : AiGmStock.PRICE_MAX;
				places.put(id, new String[]
				{
					slot.cat(),
					slot.sub(),
					grade,
					name,
					String.valueOf(lo),
					String.valueOf(hi)
				});
				sb.append(first ? "" : ",").append("{\"id\":").append(id).append(",\"n\":").append(AiGmStock.quote(name)).append(",\"i\":").append(AiGmStock.quote(AiMapRank.icon(t.getIcon()))).append(",\"c\":\"").append(slot.cat()).append("\",\"s\":\"").append(slot.sub()).append("\",\"g\":\"").append(grade).append("\",\"p\":").append(Math.max(0, AiData.getInt(o, "price"))).append(lo > 0 ? ",\"lo\":" + lo : "").append(hi < AiGmStock.PRICE_MAX ? ",\"hi\":" + hi : "");
				final String desc = AiData.getString(o, "desc", "");
				if (!desc.isEmpty())
				{
					sb.append(",\"d\":").append(AiGmStock.quote(desc.length() > DESC_MAX ? desc.substring(0, DESC_MAX) + "…" : desc));
				}
				if ((o instanceof Map<?, ?> om) && (om.get("stats") instanceof Map<?, ?> stats) && !stats.isEmpty())
				{
					sb.append(",\"st\":{");
					boolean firstStat = true;
					for (Map.Entry<?, ?> e : stats.entrySet())
					{
						if (e.getValue() instanceof Number n)
						{
							final double v = n.doubleValue();
							sb.append(firstStat ? "" : ",").append(AiGmStock.quote(String.valueOf(e.getKey()))).append(':').append(v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v));
							firstStat = false;
						}
					}
					sb.append('}');
				}
				sb.append('}');
				first = false;
			}
		}
		_places = places;
		_catalog = sb.append("]}").toString();
		LOGGER.info("AiGmStock: the catalog of the page \"GM shop\" - " + places.size() + " items.");
	}

	// ---------------------------------------------------------------- the page's paths

	/** The stock the page shows: the owner's one, or - while he has saved nothing - the shop of the datapack as it sells now. */
	private static AiGmStock.Stock shown()
	{
		final AiGmStock.Stock stock = AiGmStock.stock();
		return stock != null ? stock : AiGmStock.first(AiMultisell.gmListPrices(), places());
	}

	/** GET /api/gmshop: the switch, the categories with their flags, the lines of the stock. */
	static String stateJson()
	{
		return stateJson(shown(), "");
	}

	private static String stateJson(AiGmStock.Stock stock, String extra)
	{
		final StringBuilder sb = new StringBuilder("{\"ok\":true,\"open\":").append(AiGmShop.open()).append(",\"saved\":").append(AiGmStock.custom()).append(extra);
		sb.append(",\"grades\":[");
		for (int i = 0; i < AiGmStock.GRADES.size(); i++)
		{
			sb.append(i == 0 ? "" : ",").append('"').append(AiGmStock.GRADES.get(i)).append('"');
		}
		sb.append("],\"cats\":[");
		boolean first = true;
		for (AiGmStock.Category c : AiGmStock.CATEGORIES)
		{
			final AiGmStock.Flag f = stock.flag(c.id());
			sb.append(first ? "" : ",").append("{\"id\":\"").append(c.id()).append("\",\"ru\":").append(AiGmStock.quote(c.ru())).append(",\"graded\":").append(c.graded()).append(",\"on\":").append(f.on()).append(",\"bots\":").append(f.bots()).append(",\"subs\":[");
			boolean firstSub = true;
			for (AiGmStock.Sub s : c.subs())
			{
				sb.append(firstSub ? "" : ",").append("{\"id\":\"").append(s.id()).append("\",\"ru\":").append(AiGmStock.quote(s.ru())).append('}');
				firstSub = false;
			}
			sb.append("]}");
			first = false;
		}
		sb.append("],\"lines\":[");
		first = true;
		for (AiGmStock.Line l : stock.lines().values())
		{
			sb.append(first ? "" : ",").append("{\"id\":").append(l.id()).append(",\"on\":").append(l.on()).append(",\"bots\":").append(l.bots()).append(",\"cur\":").append(l.currency()).append(",\"price\":").append(l.price()).append('}');
			first = false;
		}
		return sb.append("]}").toString();
	}

	/**
	 * POST /api/gmshop {"cats": {id: {on, bots}}, "items": [{id, on, bots, cur, price}]} - only what the owner changed. The stock is
	 * written to its file and brought into the game at once: the lists and the windows of the NPC, the bots' prices.
	 */
	static synchronized String save(Object body)
	{
		if (!(body instanceof Map<?, ?> m))
		{
			return error("a JSON object is expected");
		}
		final Object items = m.get("items");
		if ((items instanceof List<?> l) && (l.size() > AiGmStock.LINES_MAX))
		{
			return error("too many lines in one save (" + l.size() + ", at most " + AiGmStock.LINES_MAX + ")");
		}
		final List<Integer> refused = new ArrayList<>();
		final AiGmStock.Stock stock = AiGmStock.saved(shown(), m.get("cats") instanceof Map<?, ?> cm ? cm : null, items instanceof List<?> l ? l : null, places(), refused);
		try
		{
			Files.createDirectories(AiGmStock.FILE.getParent());
			final Path tmp = AiGmStock.FILE.resolveSibling(AiGmStock.FILE.getFileName() + ".tmp");
			Files.writeString(tmp, AiGmStock.json(stock), StandardCharsets.UTF_8);
			Files.move(tmp, AiGmStock.FILE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (Exception e)
		{
			return error("cannot write " + AiGmStock.FILE + ": " + e.getMessage());
		}
		AiGmStock.set(stock);
		final int lists;
		try
		{
			lists = apply(stock);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiGmStock: the stock is saved, but the shop in the game was not rebuilt", e);
			return error("the stock is saved, but the shop in the game was not rebuilt: " + e.getMessage());
		}
		final StringBuilder extra = new StringBuilder(",\"lists\":").append(lists).append(",\"refused\":[");
		for (int i = 0; i < refused.size(); i++)
		{
			extra.append(i == 0 ? "" : ",").append(refused.get(i));
		}
		return stateJson(stock, extra.append(']').toString());
	}

	private static String error(String text)
	{
		return "{\"ok\":false,\"error\":" + AiGmStock.quote(text) + "}";
	}

	// ---------------------------------------------------------------- the stock in the game

	/**
	 * AiGmShop.settingRead (every reading of life.ini; the first one is the server start): once, in the thread pool - the owner's
	 * stock is brought into the game again (setup step 10 puts the datapack's own GM shop files back over the made ones).
	 */
	static void startSoon()
	{
		if (_started)
		{
			return;
		}
		_started = true;
		ThreadPool.execute(() ->
		{
			try
			{
				final AiGmStock.Stock read = AiGmStock.stock();
				if (read != null)
				{
					// The review of 29.12: a file saved before the price bounds (or edited by hand) is brought inside them.
					final List<Integer> off = new ArrayList<>();
					final AiGmStock.Stock stock = AiGmStock.bounded(read, places(), off);
					if (!stock.lines().equals(read.lines()))
					{
						AiGmStock.set(stock);
						LOGGER.warning("AiGmStock: " + AiGmStock.FILE + " - prices outside the bounds of the core (below half of the reference price, or a stackable item dear enough to overflow price x amount) are brought inside; switched off: " + off);
					}
					apply(stock);
				}
				else
				{
					shipped();
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiGmStock: the owner's GM shop stock was not brought into the game at the start", e);
			}
		});
	}

	/**
	 * The review of 28.12 ("back to the shipped shop does not bring everything back: the lists of the editor stay on the server and
	 * the bots go on counting prices by them"): no stock file - the owner went back to the shipped shop (the file deleted, setup
	 * step 10 put the datapack's lists back). The lists the page had written that the datapack does not have are still there: they
	 * are deleted, the multisells are read again and the bots' prices of the GM shop are counted anew.
	 * @return how many leftover lists were deleted
	 */
	static synchronized int shipped() throws IOException
	{
		if (!Files.isDirectory(MULTISELL_DIR))
		{
			return 0;
		}
		final List<Path> stale = new ArrayList<>();
		try (Stream<Path> files = Files.list(MULTISELL_DIR))
		{
			files.filter(p -> LIST_FILE.matcher(p.getFileName().toString()).matches()).forEach(stale::add);
		}
		int deleted = 0;
		for (Path p : stale)
		{
			if (AiGmStock.madeByPage(Files.readString(p, StandardCharsets.UTF_8)))
			{
				Files.delete(p);
				deleted++;
			}
		}
		if (deleted > 0)
		{
			final java.util.Set<Integer> before = new java.util.HashSet<>(AiMultisell.gmListPrices().keySet());
			MultisellData.getInstance().load();
			AiMultisell.dropGmPrices();
			AiGmShop.listsChanged();
			news(before);
			LOGGER.info("AiGmStock: no " + AiGmStock.FILE + " - the shipped GM shop; " + deleted + " list(s) left by the page are deleted, the bots' GM shop prices are counted anew.");
		}
		return deleted;
	}

	/**
	 * Writes the lists and the windows of the stock over the GM shop files of the datapack and makes the core read them. Files that
	 * are already the same are left alone; nothing changed - the multisells are not read again.
	 * @return how many multisell lists the shop has
	 */
	static synchronized int apply(AiGmStock.Stock stock) throws IOException
	{
		final List<AiGmStock.Sheet> sheets = AiGmStock.sheets(stock);
		final Map<String, String> lists = new TreeMap<>();
		for (AiGmStock.Sheet s : sheets)
		{
			lists.put(s.listId() + ".xml", AiGmStock.multisellXml(s, AiGmShop.NPC_ID));
		}
		final Map<String, String> pages = new TreeMap<>();
		for (AiGmStock.Page p : AiGmStock.pages(sheets))
		{
			pages.put(p.page() == 0 ? AiGmShop.NPC_ID + ".htm" : AiGmShop.NPC_ID + "-" + p.page() + ".htm", p.html());
		}
		final boolean listsChanged = sync(MULTISELL_DIR, LIST_FILE, lists, true);
		final boolean pagesChanged = sync(HTML_DIR, PAGE_FILE, pages, false);
		if (listsChanged)
		{
			final java.util.Set<Integer> before = new java.util.HashSet<>(AiMultisell.gmListPrices().keySet());
			MultisellData.getInstance().load();
			AiMultisell.dropGmPrices();
			AiGmShop.listsChanged();
			news(before);
		}
		if (pagesChanged)
		{
			for (String name : pages.keySet())
			{
				HtmCache.getInstance().loadFile(HTML_DIR.resolve(name).toFile());
			}
		}
		if (listsChanged || pagesChanged)
		{
			LOGGER.info("AiGmStock: the GM shop is rebuilt from " + AiGmStock.FILE + " - " + sheets.size() + " multisell list(s), " + pages.size() + " window(s).");
		}
		return sheets.size();
	}

	/**
	 * Makes the files of the folder that match the pattern equal to the wanted set: a stale one is deleted, a different or missing
	 * one is written. {@code shopOnly} - a file is touched only when it names the NPC of the GM shop.
	 * @return was anything deleted or written
	 */
	private static boolean sync(Path dir, Pattern pattern, Map<String, String> wanted, boolean shopOnly) throws IOException
	{
		Files.createDirectories(dir);
		boolean changed = false;
		final List<Path> present = new ArrayList<>();
		try (Stream<Path> files = Files.list(dir))
		{
			files.filter(p -> pattern.matcher(p.getFileName().toString()).matches()).forEach(present::add);
		}
		for (Path p : present)
		{
			final String name = p.getFileName().toString();
			final String text = Files.readString(p, StandardCharsets.UTF_8);
			if (shopOnly && !text.contains("<npc>" + AiGmShop.NPC_ID + "</npc>"))
			{
				wanted.remove(name); // Not a GM shop list: never overwritten (its id is not used - the core warns of a duplicate otherwise).
				continue;
			}
			final String want = wanted.get(name);
			if (want == null)
			{
				Files.delete(p);
				changed = true;
			}
			else if (!want.equals(text))
			{
				Files.writeString(p, want, StandardCharsets.UTF_8);
				changed = true;
			}
		}
		for (Map.Entry<String, String> e : wanted.entrySet())
		{
			final Path p = dir.resolve(e.getKey());
			if (!Files.exists(p))
			{
				Files.writeString(p, e.getValue(), StandardCharsets.UTF_8);
				changed = true;
			}
		}
		return changed;
	}

	/** ADR-1005 (owner 28.12): what the GM shop sells for adena now against what it sold before the lists were written again. */
	private static void news(java.util.Set<Integer> before)
	{
		AiShopNews.tell("GM shop", before, AiMultisell.gmListPrices().keySet(), id -> ItemData.getInstance().getTemplate(id) == null ? null : ItemData.getInstance().getTemplate(id).getName());
	}
}
