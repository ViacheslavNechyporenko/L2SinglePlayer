/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1002 (owner quiz 28.12): what the GM shop sells is set by the owner on a page - categories, grades, items, the price and the
 * currency of each, "for the bots too". This file is the rules: the categories, where an item belongs, the owner's stock (the file
 * data\aibots\gmshop.json), what is sold and to whom, the multisell lists and the NPC windows made of it (as texts).
 * Logic (CLAUDE.md 2.3): no Mobius core API. Family AiGmShop: AiGmShop (the switch and the facade for the bots), AiGmStock (this
 * file), AiGmStockBody (the catalog of the server's items, the files of the datapack, the reload of the multisells).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The owner's stock of the GM shop. While the file is not there the shop is the one of the datapack (kb\tools\gen_gmshop.py) and
 * the bots read it as before; the first save of the page writes the file, and from then on it is the only truth: {@link #sold},
 * {@link #botPrice}, {@link #price}. The stock is an immutable snapshot, replaced as a whole.
 */
public final class AiGmStock
{
	private static final Logger LOGGER = Logger.getLogger(AiGmStock.class.getName());

	static final Path FILE = Path.of("data", "aibots", "gmshop.json");
	static final int FORMAT = 1;
	static final int ADENA = 57;
	/** The grades in the order of the tabs (kb\items.json "grade"). */
	static final List<String> GRADES = List.of("NONE", "D", "C", "B", "A", "S");
	/** The first multisell list id of the shop and the most lists it makes (the ids of gen_gmshop.py lie in the same range). */
	static final int LIST_BASE = 9100001;
	static final int LIST_MAX = 899;
	/** The highest price of a line (the multisell takes a long, the client shows 2 147 483 647 at most). */
	static final long PRICE_MAX = Integer.MAX_VALUE;
	/** The most lines one save may carry and the stock may hold. */
	static final int LINES_MAX = 12_000;

	/** A part of a category: its id, the word of the page, the word of the NPC button. */
	record Sub(String id, String ru, String en)
	{
	}

	/** A category: {@code graded} - the tabs No grade .. S. */
	record Category(String id, String ru, String en, boolean graded, List<Sub> subs)
	{
	}

	private static Sub sub(String id, String ru, String en)
	{
		return new Sub(id, ru, en);
	}

	/** The categories in the order of the page and of the NPC window. */
	static final List<Category> CATEGORIES = List.of( //
		new Category("weapon", "Оружие", "Weapons", true, List.of(sub("sword1", "Мечи одноручные", "Swords 1H"), sub("sword2", "Мечи двуручные", "Swords 2H"), sub("blunt1", "Дубины одноручные", "Blunts 1H"), sub("blunt2", "Дубины двуручные", "Blunts 2H"), sub("dagger", "Кинжалы", "Daggers"), sub("bow", "Луки", "Bows"), sub("pole", "Копья", "Polearms"), sub("fist", "Кастеты", "Fists"), sub("dual", "Парные мечи", "Duals"), sub("magic", "Книги и магическое", "Magic books"), sub("other", "Прочее оружие", "Other"))), //
		new Category("armor", "Броня", "Armor", true, List.of(sub("heavy", "Тяжёлая", "Heavy armor"), sub("light", "Лёгкая", "Light armor"), sub("robe", "Мантии", "Robes"), sub("head", "Шлемы", "Helmets"), sub("gloves", "Перчатки", "Gloves"), sub("feet", "Обувь", "Boots"), sub("shield", "Щиты", "Shields"), sub("other", "Прочая броня", "Other"))), //
		new Category("jewel", "Бижутерия", "Jewels", true, List.of(sub("neck", "Ожерелья", "Necklaces"), sub("ear", "Серьги", "Earrings"), sub("ring", "Кольца", "Rings"))), //
		new Category("shots", "Заряды и стрелы", "Shots/Arrows", false, List.of(sub("soulshot", "Заряды души", "Soulshots"), sub("spiritshot", "Заряды духа", "Spiritshots"), sub("blessed", "Благословенные заряды духа", "Blessed SpS"), sub("arrow", "Стрелы", "Arrows"), sub("pet", "Заряды питомцев", "Pet shots"))), //
		new Category("consumable", "Расходники", "Consumables", false, List.of(sub("potion", "Зелья", "Potions"), sub("scroll", "Свитки", "Scrolls"), sub("elixir", "Эликсиры", "Elixirs"))), //
		new Category("enchant", "Заточки", "Enchants", false, List.of(sub("weapon", "Заточка оружия", "Weapon"), sub("armor", "Заточка брони", "Armor"))), //
		new Category("crystal", "Кристаллы и камни", "Crystals", false, List.of(sub("grade", "Кристаллы D–S", "Crystals D-S"), sub("gem", "Самоцветы", "Gemstones"), sub("soul", "Кристаллы души", "Soul crystals"))), //
		new Category("material", "Ресурсы", "Materials", false, List.of(sub("all", "Ресурсы", "Materials"))), //
		new Category("recipe", "Рецепты", "Recipes", false, List.of(sub("all", "Рецепты", "Recipes"))), //
		new Category("book", "Книги умений", "Spellbooks", false, List.of(sub("all", "Книги умений", "Spellbooks"))), //
		new Category("dye", "Краски", "Dyes", false, List.of(sub("all", "Краски", "Dyes"))), //
		new Category("accessory", "Аксессуары", "Accessories", false, List.of(sub("all", "Аксессуары", "Accessories"))), //
		new Category("pet", "Питомцы", "Pets", false, List.of(sub("all", "Питомцы", "Pets"))), //
		new Category("fishing", "Рыбалка", "Fishing", false, List.of(sub("all", "Рыбалка", "Fishing"))), //
		new Category("manor", "Манор", "Manor", false, List.of(sub("all", "Манор", "Manor"))), //
		new Category("quest", "Квестовые предметы", "Quest items", false, List.of(sub("all", "Квестовые предметы", "Quest items"))), //
		new Category("other", "Прочее", "Other", false, List.of(sub("all", "Прочее", "Other"))));

	static Category category(String id)
	{
		for (Category c : CATEGORIES)
		{
			if (c.id().equals(id))
			{
				return c;
			}
		}
		return null;
	}

	static Sub subOf(Category c, String id)
	{
		if (c != null)
		{
			for (Sub s : c.subs())
			{
				if (s.id().equals(id))
				{
					return s;
				}
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- where an item belongs

	/** What the rules need of an item (kb\items.json: type, sub, bodypart, handler, roles, quest, name). */
	record Kind(String type, String sub, String part, String handler, List<String> roles, boolean quest, String name)
	{
	}

	/** The place of an item on the page: the category and its part. */
	record Slot(String cat, String sub)
	{
	}

	private static Slot slot(String cat, String sub)
	{
		return new Slot(cat, sub);
	}

	/** The category and the part of an item; never {@code null} - what fits nowhere is "other". */
	static Slot slotOf(Kind k)
	{
		final String type = text(k.type());
		final String sub = text(k.sub()).toUpperCase(Locale.ROOT);
		final String part = text(k.part());
		final String handler = text(k.handler());
		final List<String> roles = k.roles() == null ? List.of() : k.roles();
		final String name = text(k.name());
		if (k.quest() || roles.contains("quest_item"))
		{
			return slot("quest", "all");
		}
		if (part.equals("hair") || part.equals("hairall") || part.equals("face"))
		{
			return slot("accessory", "all");
		}
		if (part.equals("neck"))
		{
			return slot("jewel", "neck");
		}
		if (part.equals("rear;lear"))
		{
			return slot("jewel", "ear");
		}
		if (part.equals("rfinger;lfinger"))
		{
			return slot("jewel", "ring");
		}
		if (type.equals("Weapon"))
		{
			return sub.equals("FISHINGROD") ? slot("fishing", "all") : slot("weapon", weaponSub(sub, part.equals("lrhand")));
		}
		if (type.equals("Armor"))
		{
			if (part.equals("lhand"))
			{
				return slot("armor", "shield");
			}
			if (part.equals("head") || part.equals("gloves") || part.equals("feet"))
			{
				return slot("armor", part);
			}
			return slot("armor", switch (sub)
			{
				case "HEAVY" -> "heavy";
				case "LIGHT" -> "light";
				case "MAGIC" -> "robe";
				default -> "other";
			});
		}
		if (roles.contains("soulshot"))
		{
			return slot("shots", "soulshot");
		}
		if (roles.contains("spiritshot"))
		{
			return slot("shots", "spiritshot");
		}
		if (roles.contains("blessed_spiritshot"))
		{
			return slot("shots", "blessed");
		}
		if (roles.contains("arrow") || sub.equals("ARROW"))
		{
			return slot("shots", "arrow");
		}
		if (roles.contains("pet_shot") || handler.startsWith("Beast"))
		{
			return slot("shots", "pet");
		}
		if (roles.contains("fishing_shot") || roles.contains("lure") || sub.equals("LURE"))
		{
			return slot("fishing", "all");
		}
		if (roles.contains("enchant_scroll") || sub.contains("SCRL_ENCHANT"))
		{
			return slot("enchant", sub.endsWith("_AM") ? "armor" : "weapon");
		}
		if (roles.contains("crystal"))
		{
			return slot("crystal", "grade");
		}
		if (roles.contains("gemstone"))
		{
			return slot("crystal", "gem");
		}
		if (name.contains("Soul Crystal"))
		{
			return slot("crystal", "soul");
		}
		if (roles.contains("recipe") || sub.equals("RECIPE"))
		{
			return slot("recipe", "all");
		}
		if (roles.contains("material") || sub.equals("MATERIAL"))
		{
			return slot("material", "all");
		}
		if (roles.contains("skill_book") || handler.equals("Book"))
		{
			return slot("book", "all");
		}
		if (roles.contains("dye") || sub.equals("DYE"))
		{
			return slot("dye", "all");
		}
		if (sub.equals("PET_COLLAR") || handler.equals("PetFood") || handler.equals("SummonItems"))
		{
			return slot("pet", "all");
		}
		if (roles.contains("seed") || roles.contains("crop") || sub.contains("SEED") || sub.contains("CROP") || sub.equals("HARVEST"))
		{
			return slot("manor", "all");
		}
		if (sub.equals("ELIXIR"))
		{
			return slot("consumable", "elixir");
		}
		if (roles.contains("potion") || sub.equals("POTION"))
		{
			return slot("consumable", "potion");
		}
		if (roles.contains("scroll") || sub.equals("SCROLL"))
		{
			return slot("consumable", "scroll");
		}
		return slot("other", "all");
	}

	private static String weaponSub(String sub, boolean two)
	{
		return switch (sub)
		{
			case "SWORD" -> two ? "sword2" : "sword1";
			case "BLUNT" -> two ? "blunt2" : "blunt1";
			case "DAGGER" -> "dagger";
			case "BOW" -> "bow";
			case "POLE" -> "pole";
			case "DUALFIST", "FIST" -> "fist";
			case "DUAL" -> "dual";
			case "ETC" -> "magic";
			default -> "other";
		};
	}

	private static String text(String s)
	{
		return s == null ? "" : s;
	}

	// ---------------------------------------------------------------- the stock

	/** A category's switches. */
	record Flag(boolean on, boolean bots)
	{
	}

	/**
	 * One item of the stock: sold or not, to the bots too or not, the currency (an item id) and the price of a piece; the category,
	 * the part, the grade and the name are written down at the save, so the rules need no catalog.
	 */
	record Line(int id, boolean on, boolean bots, int currency, long price, String cat, String sub, String grade, String name)
	{
	}

	/** The whole stock: the switches of the categories and the lines by item id. */
	record Stock(Map<String, Flag> cats, Map<Integer, Line> lines)
	{
		Flag flag(String cat)
		{
			final Flag f = cats.get(cat);
			return f == null ? new Flag(true, true) : f;
		}
	}

	private static final Object LOCK = new Object();
	private static volatile boolean _read;
	private static volatile Stock _stock;

	private AiGmStock()
	{
	}

	/** @return the owner's stock, or {@code null} while the page has saved nothing (the shop of the datapack) */
	static Stock stock()
	{
		if (!_read)
		{
			synchronized (LOCK)
			{
				if (!_read)
				{
					_stock = readFile(FILE);
					_read = true;
				}
			}
		}
		return _stock;
	}

	/** @return has the owner saved a stock (then it is the truth for the players and the bots) */
	static boolean custom()
	{
		return stock() != null;
	}

	/** The harness and the save: this stock from now on ({@code null} - the shop of the datapack). */
	static void set(Stock stock)
	{
		synchronized (LOCK)
		{
			_stock = stock;
			_read = true;
		}
	}

	/** @return is the line sold now: itself on, its category on, a real price */
	static boolean sold(Stock stock, Line line)
	{
		return (stock != null) && (line != null) && line.on() && (line.price() >= 0) && (line.currency() > 0) && (category(line.cat()) != null) && stock.flag(line.cat()).on();
	}

	/** @return adena a piece the shop sells the item for to anybody, -1 - not sold for adena */
	static long price(Stock stock, int itemId)
	{
		final Line line = stock == null ? null : stock.lines().get(itemId);
		return sold(stock, line) && (line.currency() == ADENA) ? line.price() : -1;
	}

	/**
	 * Owner 29.12 (third look: "what is free in the GM shop is sold to the GM shop or an NPC for 0 too, by a human and by a bot; a
	 * price below what the core counts - for 0 too, a price of 1 - for 0 too, a higher one - by the usual rules; so that nobody
	 * turns free or cheap goods of the GM shop into adena"): what an NPC pays for a piece of the item.
	 * @param core what the core pays (half of the reference price)
	 * @return {@code core} - the item is not sold by the shop for adena, or its price is above 1 and not below {@code core}; else 0
	 */
	static long sellPrice(Stock stock, int itemId, long core)
	{
		final long p = price(stock, itemId);
		return (p < 0) || ((p > 1) && (p >= core)) ? core : 0;
	}

	/** @return adena a piece the shop sells the item for to a bot, -1 - not sold to the bots (off, "players only", another currency) */
	static long botPrice(Stock stock, int itemId)
	{
		final Line line = stock == null ? null : stock.lines().get(itemId);
		return sold(stock, line) && line.bots() && stock.flag(line.cat()).bots() && (line.currency() == ADENA) ? line.price() : -1;
	}

	// ---------------------------------------------------------------- the file

	static Stock readFile(Path file)
	{
		try
		{
			if (!Files.exists(file))
			{
				return null;
			}
			final Stock read = parse(Files.readString(file, StandardCharsets.UTF_8));
			if (read == null)
			{
				LOGGER.warning("AiGmStock: " + file + " is not a GM shop's stock - the GM shop of the datapack is used.");
				AiLateWrite.aside(file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
			}
			return read;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiGmStock: cannot read " + file + " - the GM shop of the datapack is used", e);
			AiLateWrite.aside(file); // The review of 29.12 (third look): the unread file goes aside as .bad - the next write does not wipe what a hand may still mend.
			return null;
		}
	}

	/** The stock of a JSON text of the file; a broken line is left out, a text that is no stock gives {@code null}. */
	static Stock parse(String json)
	{
		final Object root = AiData.parseJson(json);
		if (!(root instanceof Map<?, ?> m))
		{
			return null;
		}
		final Map<String, Flag> cats = new LinkedHashMap<>();
		if (m.get("cats") instanceof Map<?, ?> cm)
		{
			for (Map.Entry<?, ?> e : cm.entrySet())
			{
				if ((category(String.valueOf(e.getKey())) != null) && (e.getValue() instanceof Map<?, ?> f))
				{
					cats.put(String.valueOf(e.getKey()), new Flag(!Boolean.FALSE.equals(f.get("on")), !Boolean.FALSE.equals(f.get("bots"))));
				}
			}
		}
		final Map<Integer, Line> lines = new TreeMap<>();
		if (m.get("items") instanceof List<?> list)
		{
			for (Object o : list)
			{
				final Line line = o instanceof Map<?, ?> lm ? line(lm, null) : null;
				if ((line != null) && (lines.size() < LINES_MAX))
				{
					lines.put(line.id(), line);
				}
			}
		}
		return new Stock(Map.copyOf(cats), java.util.Collections.unmodifiableMap(lines));
	}

	/**
	 * A line of a JSON object {id, on, bots, cur, price, cat, sub, grade, name}; {@code base} gives what the object does not name
	 * (a change of the page names only what changed). {@code null} - no id, no category.
	 */
	static Line line(Map<?, ?> m, Line base)
	{
		final long id = num(m.get("id"), base == null ? 0 : base.id());
		if ((id <= 0) || (id > Integer.MAX_VALUE))
		{
			return null;
		}
		final boolean on = m.get("on") instanceof Boolean b ? b : (base != null) && base.on();
		final boolean bots = m.get("bots") instanceof Boolean b ? b : (base != null) && base.bots();
		final long cur = num(m.get("cur"), base == null ? ADENA : base.currency());
		final long price = Math.max(0, Math.min(PRICE_MAX, num(m.get("price"), base == null ? 0 : base.price())));
		final String cat = m.get("cat") instanceof String s ? s : base == null ? null : base.cat();
		final String sub = m.get("sub") instanceof String s ? s : base == null ? "all" : base.sub();
		final String grade = m.get("grade") instanceof String s ? s : base == null ? "NONE" : base.grade();
		final String name = m.get("name") instanceof String s ? s : base == null ? "Item " + id : base.name();
		if ((category(cat) == null) || (cur <= 0) || (cur > Integer.MAX_VALUE))
		{
			return null;
		}
		return new Line((int) id, on, bots, (int) cur, price, cat, sub, GRADES.contains(grade) ? grade : "NONE", name);
	}

	private static long num(Object o, long def)
	{
		return o instanceof Number n ? n.longValue() : def;
	}

	/** The text of the file. */
	static String json(Stock stock)
	{
		final StringBuilder sb = new StringBuilder("{\n\"format\": ").append(FORMAT).append(",\n\"cats\": {");
		boolean first = true;
		for (Category c : CATEGORIES)
		{
			final Flag f = stock.flag(c.id());
			sb.append(first ? "\n" : ",\n").append("\t\"").append(c.id()).append("\": {\"on\": ").append(f.on()).append(", \"bots\": ").append(f.bots()).append('}');
			first = false;
		}
		sb.append("\n},\n\"items\": [");
		first = true;
		for (Line l : stock.lines().values())
		{
			sb.append(first ? "\n" : ",\n").append('\t').append(lineJson(l));
			first = false;
		}
		return sb.append("\n]\n}\n").toString();
	}

	static String lineJson(Line l)
	{
		return "{\"id\": " + l.id() + ", \"on\": " + l.on() + ", \"bots\": " + l.bots() + ", \"cur\": " + l.currency() + ", \"price\": " + l.price() + ", \"cat\": " + quote(l.cat()) + ", \"sub\": " + quote(l.sub()) + ", \"grade\": " + quote(l.grade()) + ", \"name\": " + quote(l.name()) + "}";
	}

	static String quote(String s)
	{
		final StringBuilder sb = new StringBuilder("\"");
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
				default ->
				{
					if (c < 0x20)
					{
						sb.append(String.format("\\u%04x", (int) c));
					}
					else
					{
						sb.append(c);
					}
				}
			}
		}
		return sb.append('"').toString();
	}

	// ---------------------------------------------------------------- the shop of the datapack as the first stock

	/**
	 * The stock the page starts from (owner quiz 28.12: "the shop of today stays on at its prices, everything else is off"): every
	 * item the GM shop sells for adena now, on, for the bots too; every category on.
	 * @param prices item id - adena a piece (the live multisells of the GM shop)
	 * @param places item id - {category, part, grade, name} of the catalog; an item the catalog does not know is left out
	 */
	static Stock first(Map<Integer, Long> prices, Map<Integer, String[]> places)
	{
		final Map<Integer, Line> lines = new TreeMap<>();
		for (Map.Entry<Integer, Long> e : prices.entrySet())
		{
			final String[] p = places.get(e.getKey());
			if ((p != null) && (e.getValue() != null) && (e.getValue() >= 0))
			{
				lines.put(e.getKey(), new Line(e.getKey(), true, true, ADENA, Math.min(PRICE_MAX, e.getValue()), p[0], p[1], p[2], p[3]));
			}
		}
		return new Stock(Map.of(), java.util.Collections.unmodifiableMap(lines));
	}

	/**
	 * The stock after a save of the page.
	 * @param old the stock before
	 * @param cats the categories the page names: id - {on, bots}
	 * @param changes the lines the page names (each {id, ...} - only what changed)
	 * @param places item id - {category, part, grade, name} of the catalog: a line of an item the catalog does not know is refused
	 * @param refused gets the ids left out
	 */
	static Stock saved(Stock old, Map<?, ?> cats, List<?> changes, Map<Integer, String[]> places, List<Integer> refused)
	{
		final Map<String, Flag> flags = new LinkedHashMap<>(old.cats());
		if (cats != null)
		{
			for (Map.Entry<?, ?> e : cats.entrySet())
			{
				final String id = String.valueOf(e.getKey());
				if ((category(id) != null) && (e.getValue() instanceof Map<?, ?> f))
				{
					final Flag was = old.flag(id);
					flags.put(id, new Flag(f.get("on") instanceof Boolean b ? b : was.on(), f.get("bots") instanceof Boolean b ? b : was.bots()));
				}
			}
		}
		final Map<Integer, Line> lines = new TreeMap<>(old.lines());
		if (changes != null)
		{
			for (Object o : changes)
			{
				if (!(o instanceof Map<?, ?> m))
				{
					continue;
				}
				final long id = num(m.get("id"), 0);
				final String[] p = places.get((int) id);
				if ((id <= 0) || (id > Integer.MAX_VALUE) || (p == null) || ((lines.size() >= LINES_MAX) && !lines.containsKey((int) id)))
				{
					refused.add((int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, id)));
					continue;
				}
				final Line was = lines.get((int) id);
				final Line base = was == null ? new Line((int) id, false, false, ADENA, 0, p[0], p[1], p[2], p[3]) : new Line(was.id(), was.on(), was.bots(), was.currency(), was.price(), p[0], p[1], p[2], p[3]);
				final Map<String, Object> clean = new LinkedHashMap<>();
				for (String key : List.of("id", "on", "bots", "cur", "price")) // The place and the name are the catalog's, never the page's.
				{
					if (m.get(key) != null)
					{
						clean.put(key, m.get(key));
					}
				}
				final Line line = line(clean, base);
				if ((line == null) || !places.containsKey(line.currency()))
				{
					refused.add((int) id);
					continue;
				}
				lines.put(line.id(), line);
			}
		}
		return bounded(new Stock(Map.copyOf(flags), java.util.Collections.unmodifiableMap(lines)), places, refused);
	}

	// ---------------------------------------------------------------- the multisell lists and the NPC windows

	/** One multisell list of the shop: its id, the title for the comment and the button, the lines. */
	record Sheet(int listId, String cat, String grade, String sub, String title, List<Line> lines)
	{
	}

	/**
	 * The lists of the stock: one per category - grade - part that has a sold line, in the order of the page; the lines by the
	 * price, then the id. The ids go from {@value #LIST_BASE}; at most {@value #LIST_MAX} lists.
	 */
	static List<Sheet> sheets(Stock stock)
	{
		final List<Sheet> out = new ArrayList<>();
		if (stock == null)
		{
			return out;
		}
		for (Category c : CATEGORIES)
		{
			if (!stock.flag(c.id()).on())
			{
				continue;
			}
			for (String grade : c.graded() ? GRADES : List.of(""))
			{
				for (Sub s : c.subs())
				{
					final List<Line> lines = new ArrayList<>();
					for (Line l : stock.lines().values())
					{
						if (sold(stock, l) && l.cat().equals(c.id()) && l.sub().equals(s.id()) && (!c.graded() || l.grade().equals(grade)))
						{
							lines.add(l);
						}
					}
					if (lines.isEmpty() || (out.size() >= LIST_MAX))
					{
						continue;
					}
					lines.sort(Comparator.comparingLong(Line::price).thenComparingInt(Line::id));
					out.add(new Sheet(LIST_BASE + out.size(), c.id(), grade, s.id(), (c.graded() ? gradeWord(grade) + " - " : "") + s.en(), lines));
				}
			}
		}
		return out;
	}

	static String gradeWord(String grade)
	{
		return "NONE".equals(grade) ? "No grade" : grade + " grade";
	}

	/** Every multisell list the page writes carries these words: a list with them and no stock file is a leftover of the editor. */
	static final String MADE_MARK = "made by the page \"GM shop\"";

	/**
	 * The review of 29.12: the bounds of an item's price - {the least adena price, the greatest price in any currency}. The catalog
	 * gives them as the 5th and 6th word of the item's place (AiGmStockBody.build); a place without them - no bounds.
	 * <ul>
	 * <li>The least: the core raises an adena price to half of the reference price when it loads the list (CorrectPrices), so a
	 * lower number of the file was paid by the bots only - the player paid the core's one.</li>
	 * <li>The greatest: the core multiplies the price by the amount in an int, a stackable item is bought up to MultisellAmountLimit
	 * at once - a price above Integer.MAX_VALUE / the limit overflows, the player gets the items and adena on top.</li>
	 * </ul>
	 */
	static long[] bounds(String[] place)
	{
		long min = 0;
		long max = PRICE_MAX;
		if ((place != null) && (place.length >= 6))
		{
			try
			{
				min = Math.max(0, Long.parseLong(place[4]));
				max = Math.max(0, Math.min(PRICE_MAX, Long.parseLong(place[5])));
			}
			catch (NumberFormatException e)
			{
				min = 0;
				max = PRICE_MAX;
			}
		}
		return new long[]
		{
			min,
			max
		};
	}

	/**
	 * The review of 29.12: the stock with every price inside {@link #bounds}. A sold line that cannot be (the least adena price is
	 * above the greatest one) is switched off and its id goes to {@code refused}.
	 */
	static Stock bounded(Stock stock, Map<Integer, String[]> places, List<Integer> refused)
	{
		final Map<Integer, Line> lines = new TreeMap<>();
		for (Line l : stock.lines().values())
		{
			final long[] b = bounds(places.get(l.id()));
			final long min = l.currency() == ADENA ? b[0] : 1; // The review of 29.12 (second look): another currency - one piece at least (the core asks for one in the bag anyway); free is adena 0 only.
			final boolean on = l.on() && (min <= b[1]);
			if (l.on() && !on && (refused != null))
			{
				refused.add(l.id());
			}
			final long price = Math.min(b[1], Math.max(min, l.price()));
			lines.put(l.id(), (on == l.on()) && (price == l.price()) ? l : new Line(l.id(), on, on && l.bots(), l.currency(), price, l.cat(), l.sub(), l.grade(), l.name()));
		}
		return new Stock(stock.cats(), java.util.Collections.unmodifiableMap(lines));
	}

	/** The review of 28.12: is this multisell list one the page wrote (not a list of the datapack)? */
	static boolean madeByPage(String listXml)
	{
		return (listXml != null) && listXml.contains(MADE_MARK);
	}

	/**
	 * The multisell file of a list (the core's data\multisell\custom\&lt;id&gt;.xml). Third look (owner 29.12): a price of 0 is
	 * written as 1 - the core's schema takes no "count 0", the window of the player shows 1 adena; a bot takes the item for 0.
	 */
	static String multisellXml(Sheet sheet, int npcId)
	{
		final StringBuilder sb = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n");
		sb.append("<!-- L2_Bot_Build GM shop: ").append(xml(sheet.title())).append(" (").append(MADE_MARK).append(" from data\\aibots\\gmshop.json, do not edit by hand) -->\r\n");
		sb.append("<list xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"../../xsd/multisell.xsd\">\r\n\t<npcs>\r\n\t\t<npc>").append(npcId).append("</npc>\r\n\t</npcs>\r\n");
		for (Line l : sheet.lines())
		{
			sb.append("\t<item>\r\n\t\t<ingredient id=\"").append(l.currency()).append("\" count=\"").append(Math.max(1, l.price())).append("\" />\r\n\t\t<production id=\"").append(l.id()).append("\" count=\"1\" /> <!-- ").append(xml(l.name()).replace("--", "- -")).append(" -->\r\n\t</item>\r\n");
		}
		return sb.append("</list>\r\n").toString();
	}

	private static String xml(String s)
	{
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** One NPC window: {@code page} 0 - the main one (&lt;npc&gt;.htm), else &lt;npc&gt;-&lt;page&gt;.htm. */
	record Page(int page, String html)
	{
	}

	private record Button(String word, String action)
	{
	}

	/**
	 * The windows of the NPC: the main one names the categories that sell something; a graded category opens its grades, a grade
	 * (or a category without grades) opens its parts, a part opens its multisell list. A level with one button is skipped.
	 */
	static List<Page> pages(List<Sheet> sheets)
	{
		final List<Page> out = new ArrayList<>();
		final int[] next =
		{
			1
		};
		final List<Button> main = new ArrayList<>();
		for (Category c : CATEGORIES)
		{
			final List<Sheet> mine = new ArrayList<>();
			for (Sheet s : sheets)
			{
				if (s.cat().equals(c.id()))
				{
					mine.add(s);
				}
			}
			if (mine.isEmpty())
			{
				continue;
			}
			if (!c.graded())
			{
				main.add(new Button(c.en(), partsAction(c, c.en(), mine, out, next)));
				continue;
			}
			final List<Button> grades = new ArrayList<>();
			for (String grade : GRADES)
			{
				final List<Sheet> ofGrade = new ArrayList<>();
				for (Sheet s : mine)
				{
					if (s.grade().equals(grade))
					{
						ofGrade.add(s);
					}
				}
				if (!ofGrade.isEmpty())
				{
					grades.add(new Button(gradeWord(grade), partsAction(c, c.en() + " - " + gradeWord(grade), ofGrade, out, next)));
				}
			}
			main.add(new Button(c.en(), grades.size() == 1 ? grades.get(0).action() : chat(c.en(), grades, out, next)));
		}
		out.add(0, new Page(0, html("", main, main.isEmpty() ? "The shop sells nothing now." : "Choose what you need.")));
		return out;
	}

	/** The action of a button that leads to these lists: the list itself when it is one, else a window of the parts. */
	private static String partsAction(Category c, String title, List<Sheet> sheets, List<Page> out, int[] next)
	{
		if (sheets.size() == 1)
		{
			return "multisell " + sheets.get(0).listId();
		}
		final List<Button> parts = new ArrayList<>();
		for (Sheet s : sheets)
		{
			final Sub sub = subOf(c, s.sub());
			parts.add(new Button(sub == null ? s.sub() : sub.en(), "multisell " + s.listId()));
		}
		return chat(title, parts, out, next);
	}

	private static String chat(String title, List<Button> buttons, List<Page> out, int[] next)
	{
		final int page = next[0]++;
		out.add(new Page(page, html(title, buttons, "")));
		return "Chat " + page;
	}

	private static String html(String title, List<Button> buttons, String note)
	{
		final StringBuilder sb = new StringBuilder("<html><title>GM Shop</title><body><center>\r\n");
		sb.append("<table width=270><tr><td align=center height=24><font color=LEVEL>GM Shop</font>").append(title.isEmpty() ? "" : " &nbsp;<font color=FFFFFF>" + xml(title) + "</font>").append("</td></tr></table>\r\n");
		sb.append("<img src=\"L2UI.SquareGray\" width=270 height=1>\r\n");
		if (!note.isEmpty())
		{
			sb.append("<font color=808080>").append(xml(note)).append("</font><br>\r\n");
		}
		if (buttons.isEmpty())
		{
			return sb.append("</center></body></html>\r\n").toString(); // CLAUDE.md 4b: no table without rows.
		}
		sb.append("<table width=270>\r\n");
		for (int i = 0; i < buttons.size(); i += 2)
		{
			sb.append("<tr>");
			for (int j = i; j < (i + 2); j++)
			{
				sb.append("<td width=135 align=center>");
				if (j < buttons.size())
				{
					final Button b = buttons.get(j);
					sb.append("<button value=\"").append(xml(b.word())).append("\" action=\"bypass -h npc_%objectId%_").append(b.action()).append("\" width=96 height=23 back=\"L2UI_ch3.bigbutton_over\" fore=\"L2UI_ch3.bigbutton\">");
				}
				else
				{
					sb.append("&nbsp;"); // The review of 28.12: an odd number of buttons - an empty cell crashes the client (CLAUDE.md 4b).
				}
				sb.append("</td>");
			}
			sb.append("</tr>\r\n");
		}
		sb.append("</table>\r\n");
		if (!title.isEmpty())
		{
			sb.append("<br><button value=\"Back\" action=\"bypass -h npc_%objectId%_Chat 0\" width=66 height=21 back=\"L2UI_ch3.smallbutton2_over\" fore=\"L2UI_ch3.smallbutton2\">\r\n");
		}
		return sb.append("</center></body></html>\r\n").toString();
	}
}
