/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 15.11e - the Market on the Community Board. Core 15.11g - the pages made again after the user's mockup (docs\market_mockup.html,
 * 15.11 late evening: "look how awful it looks in the game - you cannot tell what is where; it can be made beautiful"; "a field where you
 * type the name and all the items of the game come up, with the icon - not the quest ones"; "a price in items instead of adena, several
 * for several"). Screenshots 15.11 23:04: every table with bgcolor is drawn by this client as one light-gray see-through fill (pixels
 * ~141 whatever the colour - 111111, 222222, 333333), the text on it is unreadable; the blue links of the categories are tiny.
 * So: no bgcolor anywhere - the dark board itself is the background, rows are split by a 1 px L2UI.SquareGray line, every choice is a
 * button (pressed texture = the chosen one), item icons everywhere; the search field shows its list after Find (the board gets no
 * key presses - a button sends the field).
 * HTML rules of CLAUDE.md 4b: tables at most 2 levels deep, no empty cell, buttons with a value; the page cut by AiPanel.finish.
 * Body file: core calls allowed (the board packets, the player's containers through AiBazaar).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.Armor;
import org.l2jmobius.gameserver.entity.item.EtcItem;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.Weapon;
import org.l2jmobius.gameserver.entity.item.enums.BodyPart;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.type.ArmorType;
import org.l2jmobius.gameserver.entity.item.type.CrystalType;
import org.l2jmobius.gameserver.entity.item.type.EtcItemType;
import org.l2jmobius.gameserver.entity.item.type.WeaponType;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * The Market pages ({@code bypass _bbsmarket <command>}, ARCHITECTURE 18u / 18w).
 * <ul>
 * <li><b>Home</b>: Buy / Sell / Want to buy, the newest lots and requests.</li>
 * <li><b>The item field</b> ({@link #picker}): a name (several words), Find - the list of the items with icons, the market of each (sellers
 * and the lowest price, buyers, trades); Category / Grade buttons narrow it at once. Buy and WTB: every tradeable item of the game; Sell:
 * the player's own items (bag + warehouse, not worn).</li>
 * <li><b>The item card</b>: sellers (adena and / or items, Buy / Trade a line), trades that want it («They give items for it»), buyers for
 * adena (Sell to him).</li>
 * <li><b>New lot</b>: the player's items, per piece (every item its price in adena and / or items) or all together (adena and / or up to
 * 6 items); buyers waiting for them.</li>
 * <li><b>WTB</b>: any item, count, the minimum enchant, paid in adena (a BUY lot) or in the player's items (a SELL lot that wants it).</li>
 * <li><b>My lots</b> (a new price, remove) and <b>History</b>.</li>
 * </ul>
 */
public final class AiBazaarBoard
{
	private static final int PER = 8;
	/** A new lot of up to this many items shows the fields of all of them; a longer one - of one item at a time. */
	private static final int OPEN_ALL = 3;
	/** The page is kept under this many characters (AiPanel.finish cuts a page over 12 000). */
	private static final int BUDGET = 11_600;
	/** About this many characters a result row of the item field. */
	private static final int ROW_CHARS = 720;
	/** Buttons: {@code back} = pressed, {@code fore} = normal; the chosen one is drawn pressed. */
	private static final String SMALL = " back=\"L2UI_CH3.smallbutton2_down\" fore=\"L2UI_CH3.smallbutton2\"";
	private static final String SMALL_ON = " back=\"L2UI_CH3.smallbutton2_down\" fore=\"L2UI_CH3.smallbutton2_down\"";
	private static final String BIG = " back=\"L2UI_CH3.bigbutton2_down\" fore=\"L2UI_CH3.bigbutton2\"";
	private static final String BIG_ON = " back=\"L2UI_CH3.bigbutton2_down\" fore=\"L2UI_CH3.bigbutton2_down\"";
	private static final String GRAY = "808080";
	private static final String GREEN = "7FDC6A";
	private static final String RED = "FF7A6A";
	private static final String ORANGE = "FFAE4A";
	/** The picker categories: key, label (wide), label (narrow). */
	private static final String[][] CATS =
	{
		{
			"all",
			"All",
			"All"
		},
		{
			"weapon",
			"Weapon",
			"Weapon"
		},
		{
			"armor",
			"Armor",
			"Armor"
		},
		{
			"jewel",
			"Jewelry",
			"Jewel"
		},
		{
			"consumable",
			"Consumables",
			"Consum."
		},
		{
			"material",
			"Materials",
			"Mater."
		},
		{
			"other",
			"Other",
			"Other"
		}
	};
	private static final String[] GRADES =
	{
		"NG",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	/** One tradeable item of the game for the item field. */
	record Entry(int id, String name, String low, String cat, String grade, String kind)
	{
	}

	/** The search of one item field of a player. */
	static final class Pick
	{
		String q = "";
		String cat = "all";
		String grade = "all";
		String src = "all";
		boolean onSale;
		boolean shown;
		int page;
	}

	/** Where a player is on the board. */
	static final class View
	{
		String tab = "home";
		String page = "home";
		int itemId;
		int lotId;
		boolean wtbOthers;
		/** Core 16.11b: the page of My lots (no limit of lots any more). */
		int minePage;
		final Map<String, Pick> picks = new HashMap<>();

		Pick pick(String key)
		{
			return picks.computeIfAbsent(key, k ->
			{
				final Pick p = new Pick();
				// The player's own items and the wanted ones are listed at once; the whole game - after Find or a category.
				p.shown = Set.of("sell", "more", "give", "wtbo").contains(k);
				return p;
			});
		}
	}

	/** A new SELL lot being made. */
	static final class SellDraft
	{
		final List<AiBazaar.Line> lines = new ArrayList<>();
		boolean perUnit = true;
		long adena;
		final List<AiBazaar.Want> wants = new ArrayList<>();
		/** The item field open on the page: -9 none, -2 «add my item», -1 a want of the lot, i - a want of line i. */
		int field = -9;
		/** A lot of more than {@link #OPEN_ALL} items: the one line shown with its fields, the others in a row each (Edit opens one). */
		int open;

		boolean expanded(int i)
		{
			return (lines.size() <= OPEN_ALL) || (i == open);
		}
	}

	/** A new request (WTB) being made. */
	static final class WtbDraft
	{
		int itemId;
		int count = 1;
		int minEnchant;
		long price;
		boolean payItems;
		final List<AiBazaar.Line> give = new ArrayList<>();
		boolean picking;
	}

	private static final Map<Integer, View> VIEWS = new ConcurrentHashMap<>();
	private static final Map<Integer, SellDraft> SELLS = new ConcurrentHashMap<>();
	private static final Map<Integer, WtbDraft> WTBS = new ConcurrentHashMap<>();
	private static volatile List<Entry> _index;

	/** The harness reads the page here instead of the client (null in the game). */
	static final ThreadLocal<String[]> CAPTURE = new ThreadLocal<>();

	private AiBazaarBoard()
	{
	}

	/** The Market NPC: the board opens on the market. */
	public static void open(Player player)
	{
		command(player, "");
	}

	// ================================================================ commands

	/**
	 * {@code _bbsmarket ...} (and the players' Alt+B Home): one command, then the page. A command may end with {@code | k=v k=v} - the
	 * fields of the open form, written into the draft before the command.
	 * @param rest the command after {@code _bbsmarket}
	 */
	public static void command(Player player, String rest)
	{
		if (player == null)
		{
			return;
		}
		String cmd = rest == null ? "" : rest.trim();
		String vars = "";
		final int bar = cmd.indexOf(" | ");
		if (bar >= 0)
		{
			vars = cmd.substring(bar + 3);
			cmd = cmd.substring(0, bar).trim();
		}
		else if (cmd.endsWith(" |"))
		{
			cmd = cmd.substring(0, cmd.length() - 2).trim();
		}
		final String[] w = cmd.isEmpty() ? new String[0] : cmd.split("\\s+");
		final String op = w.length > 0 ? w[0].toLowerCase(Locale.ROOT) : "home";
		final View v = VIEWS.computeIfAbsent(player.getObjectId(), k -> new View());
		String note = "";
		boolean bad = false;
		if (player.isInCombat() && Set.of("buy", "fill", "take", "swap", "sf", "wf", "del", "price", "oacc").contains(op))
		{
			note = "Not in a fight - the market waits until you are out of it.";
			bad = true;
		}
		else
		{
			try
			{
				final String[] r = run(player, v, op, w, cmd, vars);
				note = r[0];
				bad = "1".equals(r[1]);
			}
			catch (Exception e)
			{
				note = "Error: " + e.getMessage();
				bad = true;
			}
		}
		send(player, page(player, v, note, bad));
	}

	/** @return {note, "1" if the note is a refusal} */
	private static String[] run(Player p, View v, String op, String[] w, String cmd, String vars)
	{
		switch (op)
		{
			case "home" -> go(v, "home", "home");
			case "tab" ->
			{
				final String t = arg(w, 1, "home");
				switch (t)
				{
					case "buy", "sell", "wtb", "hist" -> go(v, t, t);
					case "mine" ->
					{
						v.minePage = 0;
						go(v, t, t);
					}
					default -> go(v, "home", "home");
				}
			}
			case "minepg" ->
			{
				v.minePage = Math.max(0, num(w, 1, 0)); // Core 16.11b
				go(v, "mine", "mine");
			}
			case "wmode" ->
			{
				v.wtbOthers = "others".equals(arg(w, 1, ""));
				go(v, "wtb", "wtb");
			}
			case "p" -> pickerCommand(v, w, cmd);
			case "item" ->
			{
				v.itemId = num(w, 1, 0);
				v.page = "item";
			}
			case "lot" ->
			{
				v.lotId = num(w, 1, 0);
				v.page = "lot";
			}
			case "buy", "fill" ->
			{
				// One line of a per-piece lot: buy (SELL lot) / sell to him (BUY lot).
				final int lotId = num(w, 1, 0);
				final AiBazaar.Lot l = AiBazaar.get(lotId);
				if (l == null)
				{
					return new String[]
					{
						"The lot is gone.",
						"1"
					};
				}
				final int line = num(w, 2, 0);
				final int[] q = new int[l.lines.size()];
				if ((line < 0) || (line >= q.length))
				{
					return new String[]
					{
						"No such line.",
						"1"
					};
				}
				q[line] = (int) Math.max(1, Math.min(Integer.MAX_VALUE, amount(rest(w, 3), 1)));
				return result(AiBazaar.take(p, lotId, q));
			}
			case "take" ->
			{
				final int id = num(w, 1, 0);
				final AiBazaar.Lot l = AiBazaar.get(id);
				final int[] q = new int[l == null ? 0 : l.lines.size()];
				for (int i = 0; i < q.length; i++)
				{
					q[i] = l.perUnit ? (int) Math.min(Integer.MAX_VALUE, amount(arg(w, i + 2, "0"), 0)) : l.lines.get(i).count;
				}
				final String[] r = result(AiBazaar.take(p, id, q));
				if (AiBazaar.get(id) == null)
				{
					v.page = v.itemId > 0 ? "item" : v.tab;
				}
				return r;
			}
			case "swap" ->
			{
				return result(AiSwap.swap(p, num(w, 1, 0), num(w, 2, -1)));
			}
			case "del" ->
			{
				go(v, "mine", "mine");
				return result(AiBazaar.remove(p, num(w, 1, 0)));
			}
			case "price" ->
			{
				go(v, "mine", "mine");
				return result(AiBazaar.reprice(p, num(w, 1, 0), amount(rest(w, 2), -1)));
			}
			case "oacc", "odec" ->
			{
				// Core 16.11d: accept / decline an offer on my lot (decline also takes back my own offer).
				final AiBazaar.Offer o = AiBazaar.getOffer(num(w, 1, 0));
				if (o == null)
				{
					return new String[]
					{
						"The offer is gone.",
						"1"
					};
				}
				final String[] r = result("oacc".equals(op) ? AiBazaar.acceptOffer(p, o.id) : AiBazaar.declineOffer(p, o.id, ""));
				if (AiBazaar.get(o.lotId) == null)
				{
					go(v, "mine", "mine");
				}
				else
				{
					v.lotId = o.lotId;
					v.page = "lot";
				}
				return r;
			}
			case "sf" ->
			{
				return sellCommand(p, v, w, vars);
			}
			case "wf" ->
			{
				return wtbCommand(p, v, w, vars);
			}
			default ->
			{
				go(v, "home", "home");
			}
		}
		return new String[]
		{
			"",
			"0"
		};
	}

	private static void go(View v, String tab, String page)
	{
		v.tab = tab;
		v.page = page;
	}

	private static String[] result(AiBazaar.Result r)
	{
		return new String[]
		{
			r.text(),
			r.ok() ? "0" : "1"
		};
	}

	/** {@code p <key> find <text> | cat <c> | gr <g> | src <s> | sale <0/1> | page <n> | clear | all}. */
	private static void pickerCommand(View v, String[] w, String cmd)
	{
		final Pick k = v.pick(arg(w, 1, "buy"));
		final String sub = arg(w, 2, "");
		switch (sub)
		{
			case "find" ->
			{
				final String[] parts = cmd.split("\\s+", 4);
				k.q = parts.length > 3 ? clean(parts[3]) : "";
				k.shown = true;
				k.page = 0;
			}
			case "cat" ->
			{
				k.cat = arg(w, 3, "all");
				k.shown = true;
				k.page = 0;
			}
			case "gr" ->
			{
				k.grade = arg(w, 3, "all");
				k.shown = true;
				k.page = 0;
			}
			case "src" ->
			{
				k.src = arg(w, 3, "all");
				k.shown = true;
				k.page = 0;
			}
			case "sale" ->
			{
				k.onSale = "1".equals(arg(w, 3, "0"));
				k.shown = true;
				k.page = 0;
			}
			case "page" -> k.page = Math.max(0, num(w, 3, 0));
			case "all" ->
			{
				k.cat = "all";
				k.grade = "all";
				k.onSale = false;
				k.shown = true;
				k.page = 0;
			}
			case "clear" ->
			{
				k.q = "";
				k.cat = "all";
				k.grade = "all";
				k.onSale = false;
				k.page = 0;
			}
			default ->
			{
				// Nothing.
			}
		}
	}

	/** The typed text: no field placeholder, no bypass separators. */
	private static String clean(String s)
	{
		final String t = s == null ? "" : s.replace("|", " ").trim();
		return t.startsWith("$") ? "" : t;
	}

	// ---------------------------------------------------------------- the sell form

	private static String[] sellCommand(Player p, View v, String[] w, String vars)
	{
		final String sub = arg(w, 1, "");
		SellDraft d = SELLS.get(p.getObjectId());
		if ("new".equals(sub) || "item".equals(sub))
		{
			if ("item".equals(sub))
			{
				// From the item card: a stack goes straight in, gear - the player picks the exact piece.
				final int itemId = num(w, 2, 0);
				final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
				if ((t == null) || !t.isStackable())
				{
					final Pick k = v.pick("sell");
					k.q = t == null ? "" : t.getName();
					k.cat = "all";
					k.grade = "all";
					k.shown = true;
					go(v, "sell", "sell");
					return new String[]
					{
						"Pick the exact piece you sell.",
						"0"
					};
				}
				final Item it = freeItem(p, itemId);
				if (it == null)
				{
					return new String[]
					{
						"You have none to sell.",
						"1"
					};
				}
				d = new SellDraft();
				d.lines.add(lineOf(p, it));
			}
			else
			{
				final Item it = findItem(p, num(w, 2, 0));
				if (it == null)
				{
					return new String[]
					{
						"No such item in your bag or warehouse.",
						"1"
					};
				}
				d = new SellDraft();
				d.lines.add(lineOf(p, it));
			}
			SELLS.put(p.getObjectId(), d);
			go(v, "sell", "sform");
			return ok();
		}
		if (d == null)
		{
			go(v, "sell", "sell");
			return ok();
		}
		readSell(d, vars);
		go(v, "sell", "sform");
		switch (sub)
		{
			case "add" ->
			{
				final Item it = findItem(p, num(w, 2, 0));
				d.field = -9;
				if (it == null)
				{
					return bad("No such item.");
				}
				if (d.lines.size() >= AiBazaar.MAX_LINES)
				{
					return bad("A lot holds " + AiBazaar.MAX_LINES + " items at most.");
				}
				for (AiBazaar.Line l : d.lines)
				{
					if ((l.objectId == it.getObjectId()) || (it.isStackable() && (l.itemId == it.getId())))
					{
						return bad("It is in the lot already.");
					}
				}
				d.lines.add(lineOf(p, it));
				d.open = d.lines.size() - 1;
				if (!d.perUnit)
				{
					d.adena = suggestAll(d);
				}
			}
			case "rm" ->
			{
				final int i = num(w, 2, -1);
				if ((i >= 0) && (i < d.lines.size()))
				{
					d.lines.remove(i);
				}
				d.open = Math.max(0, Math.min(d.open, d.lines.size() - 1));
				if (d.lines.isEmpty())
				{
					SELLS.remove(p.getObjectId());
					go(v, "sell", "sell");
				}
				d.field = -9;
			}
			case "unit" ->
			{
				d.perUnit = "1".equals(arg(w, 2, "1"));
				if (!d.perUnit && (d.adena <= 0) && d.wants.isEmpty())
				{
					d.adena = suggestAll(d);
				}
				d.field = -9;
			}
			case "qp" ->
			{
				final int i = num(w, 2, -1);
				if ((i >= 0) && (i < d.lines.size()))
				{
					final AiBazaar.Line l = d.lines.get(i);
					final long low = lowestAdena(l.itemId, p.getObjectId());
					switch (arg(w, 3, ""))
					{
						case "npc" -> l.unitAdena = npcBuys(l.itemId);
						case "low" -> l.unitAdena = low > 0 ? Math.max(1, (long) (low * 0.99)) : AiBazaar.fair(l.itemId, l.enchant);
						default -> l.unitAdena = AiBazaar.fair(l.itemId, l.enchant);
					}
				}
			}
			case "more" -> d.field = -2;
			case "open" ->
			{
				d.open = Math.max(0, Math.min(num(w, 2, 0), d.lines.size() - 1));
				d.field = -9;
			}
			case "want" ->
			{
				d.field = num(w, 2, -1);
				if (d.field >= 0)
				{
					d.open = Math.min(d.field, d.lines.size() - 1);
				}
				v.pick("want").shown = false;
			}
			case "close" -> d.field = -9;
			case "wadd" ->
			{
				final int id = num(w, 2, 0);
				if ((ItemData.getInstance().getTemplate(id) != null) && (id != AiBazaar.ADENA))
				{
					final List<AiBazaar.Want> target = d.field >= 0 && d.field < d.lines.size() ? d.lines.get(d.field).unitItems : d.wants;
					if (target.size() >= AiBazaar.MAX_WANTS)
					{
						d.field = -9;
						return bad("At most " + AiBazaar.MAX_WANTS + " items in a price.");
					}
					target.add(new AiBazaar.Want(id, 1, 0));
				}
				d.field = -9;
				return new String[]
				{
					"Added - set how many next to it.",
					"0"
				};
			}
			case "wrm" ->
			{
				final int t = num(w, 2, -1);
				final int j = num(w, 3, -1);
				final List<AiBazaar.Want> target = t >= 0 && t < d.lines.size() ? d.lines.get(t).unitItems : d.wants;
				if ((j >= 0) && (j < target.size()))
				{
					target.remove(j);
				}
			}
			case "cancel" ->
			{
				SELLS.remove(p.getObjectId());
				go(v, "sell", "sell");
			}
			case "post" ->
			{
				if (d.perUnit)
				{
					for (AiBazaar.Line l : d.lines)
					{
						if (!l.hasUnitPrice())
						{
							return bad(AiBazaar.name(l.itemId) + ": set its price - adena and / or items.");
						}
					}
				}
				else if ((d.adena <= 0) && d.wants.isEmpty())
				{
					return bad("Set the price for all: adena and / or items.");
				}
				final AiBazaar.Result r = AiBazaar.post(p, AiBazaar.Kind.SELL, d.perUnit, d.lines, d.perUnit ? 0 : d.adena, d.perUnit ? List.of() : d.wants, null);
				if (r.ok())
				{
					SELLS.remove(p.getObjectId());
					go(v, "mine", "mine");
				}
				return result(r);
			}
			default ->
			{
				// "save": the fields only.
			}
		}
		return ok();
	}

	/** The form fields: c<i> count, p<i> unit adena, w<i><j> / e<i><j> count / min enchant of a want of line i, a, wc<j>, we<j>. */
	private static void readSell(SellDraft d, String vars)
	{
		for (Map.Entry<String, Long> e : fields(vars).entrySet())
		{
			final String k = e.getKey();
			final long val = e.getValue();
			if (k.equals("a"))
			{
				d.adena = val;
				continue;
			}
			if ((k.startsWith("wc") || k.startsWith("we")) && (k.length() == 3))
			{
				final int j = k.charAt(2) - '0';
				if ((j >= 0) && (j < d.wants.size()))
				{
					final AiBazaar.Want x = d.wants.get(j);
					d.wants.set(j, k.charAt(1) == 'c' ? new AiBazaar.Want(x.itemId(), (int) Math.max(1, Math.min(Integer.MAX_VALUE, val)), x.minEnchant()) : new AiBazaar.Want(x.itemId(), x.count(), (int) Math.min(30, val)));
				}
				continue;
			}
			final int i = k.length() > 1 ? k.charAt(1) - '0' : -1;
			if ((i < 0) || (i >= d.lines.size()))
			{
				continue;
			}
			final AiBazaar.Line l = d.lines.get(i);
			switch (k.charAt(0))
			{
				case 'c' ->
				{
					if ((val > 0) && (l.objectId <= 0))
					{
						l.count = (int) Math.min(Integer.MAX_VALUE, val);
					}
				}
				case 'p' -> l.unitAdena = val;
				case 'w', 'e' ->
				{
					final int j = k.length() == 3 ? k.charAt(2) - '0' : -1;
					if ((j >= 0) && (j < l.unitItems.size()))
					{
						final AiBazaar.Want x = l.unitItems.get(j);
						l.unitItems.set(j, k.charAt(0) == 'w' ? new AiBazaar.Want(x.itemId(), (int) Math.max(1, Math.min(Integer.MAX_VALUE, val)), x.minEnchant()) : new AiBazaar.Want(x.itemId(), x.count(), (int) Math.min(30, val)));
					}
				}
				default ->
				{
					// Unknown.
				}
			}
		}
	}

	/** A line of a new lot: the exact piece for gear (with its enchant / augmentation), the whole free stack else; a suggested price. */
	private static AiBazaar.Line lineOf(Player p, Item it)
	{
		final AiBazaar.Line l = it.isStackable() ? new AiBazaar.Line(it.getId(), (int) Math.min(Integer.MAX_VALUE, AiBazaar.countFree(p, it.getId())), 0, 0, 0) : new AiBazaar.Line(it.getId(), 1, it.getEnchantLevel(), it.getObjectId(), it.isAugmented() ? it.getAugmentation().getAugmentationId() : 0);
		final long low = lowestAdena(it.getId(), p.getObjectId());
		l.unitAdena = low > 0 ? Math.max(1, (long) (low * 0.99)) : AiBazaar.fair(it.getId(), l.enchant);
		return l;
	}

	private static long suggestAll(SellDraft d)
	{
		long sum = 0;
		for (AiBazaar.Line l : d.lines)
		{
			sum += Math.max(0, l.unitAdena) * l.count;
		}
		return sum;
	}

	// ---------------------------------------------------------------- the request form

	private static String[] wtbCommand(Player p, View v, String[] w, String vars)
	{
		final String sub = arg(w, 1, "");
		WtbDraft d = WTBS.get(p.getObjectId());
		if ("new".equals(sub))
		{
			final int id = num(w, 2, 0);
			final ItemTemplate t = ItemData.getInstance().getTemplate(id);
			if ((t == null) || (id == AiBazaar.ADENA))
			{
				return bad("No such item.");
			}
			d = new WtbDraft();
			d.itemId = id;
			d.count = t.isStackable() ? 10 : 1;
			final long low = lowestAdena(id, p.getObjectId());
			d.price = low > 0 ? Math.max(1, (long) (low * 0.9)) : Math.max(1, (long) (AiBazaar.fair(id, 0) * 0.85));
			WTBS.put(p.getObjectId(), d);
			go(v, "wtb", "wform");
			return ok();
		}
		if (d == null)
		{
			go(v, "wtb", "wtb");
			return ok();
		}
		for (Map.Entry<String, Long> e : fields(vars).entrySet())
		{
			final String k = e.getKey();
			final long val = e.getValue();
			if (k.equals("n") && (val > 0))
			{
				d.count = (int) Math.min(Integer.MAX_VALUE, val);
			}
			else if (k.equals("pr") && (val > 0))
			{
				d.price = val;
			}
			else if (k.startsWith("g") && (k.length() == 2))
			{
				final int j = k.charAt(1) - '0';
				if ((j >= 0) && (j < d.give.size()) && (val > 0) && (d.give.get(j).objectId <= 0))
				{
					d.give.get(j).count = (int) Math.min(Integer.MAX_VALUE, val);
				}
			}
		}
		go(v, "wtb", "wform");
		switch (sub)
		{
			case "ench" -> d.minEnchant = Math.max(0, Math.min(16, num(w, 2, 0)));
			case "pay" ->
			{
				d.payItems = "1".equals(arg(w, 2, "0"));
				d.picking = d.payItems && d.give.isEmpty();
			}
			case "qp" ->
			{
				final long low = lowestAdena(d.itemId, p.getObjectId());
				switch (arg(w, 2, ""))
				{
					case "low" -> d.price = low > 0 ? low : AiBazaar.fair(d.itemId, d.minEnchant);
					case "m10" -> d.price = Math.max(1, (long) (d.price * 0.9));
					default -> d.price = AiBazaar.fair(d.itemId, d.minEnchant);
				}
			}
			case "give" -> d.picking = true;
			case "close" -> d.picking = false;
			case "gadd" ->
			{
				final Item it = findItem(p, num(w, 2, 0));
				d.picking = false;
				if (it == null)
				{
					return bad("No such item.");
				}
				if (d.give.size() >= AiBazaar.MAX_LINES)
				{
					return bad("At most " + AiBazaar.MAX_LINES + " items.");
				}
				for (AiBazaar.Line l : d.give)
				{
					if ((l.objectId == it.getObjectId()) || (it.isStackable() && (l.itemId == it.getId())))
					{
						return bad("It is there already.");
					}
				}
				d.give.add(lineOf(p, it));
			}
			case "grm" ->
			{
				final int j = num(w, 2, -1);
				if ((j >= 0) && (j < d.give.size()))
				{
					d.give.remove(j);
				}
			}
			case "cancel" ->
			{
				WTBS.remove(p.getObjectId());
				go(v, "wtb", "wtb");
			}
			case "post" ->
			{
				final AiBazaar.Result r;
				if (d.payItems)
				{
					if (d.give.isEmpty())
					{
						return bad("Add what you give for it.");
					}
					r = AiBazaar.post(p, AiBazaar.Kind.SELL, false, d.give, 0, List.of(new AiBazaar.Want(d.itemId, d.count, d.minEnchant)), null);
				}
				else
				{
					final AiBazaar.Line l = new AiBazaar.Line(d.itemId, d.count, d.minEnchant, 0, 0);
					l.unitAdena = d.price;
					r = AiBazaar.post(p, AiBazaar.Kind.BUY, true, List.of(l), 0, List.of(), null);
				}
				if (r.ok())
				{
					WTBS.remove(p.getObjectId());
					go(v, "mine", "mine");
				}
				return result(r);
			}
			default ->
			{
				// "save".
			}
		}
		return ok();
	}

	private static String[] ok()
	{
		return new String[]
		{
			"",
			"0"
		};
	}

	private static String[] bad(String text)
	{
		return new String[]
		{
			text,
			"1"
		};
	}

	// ================================================================ pages

	private static StringBuilder page(Player p, View v, String note, boolean bad)
	{
		final StringBuilder sb = head(p, v, note, bad);
		switch (v.page)
		{
			case "buy" -> buyPage(p, v, sb);
			case "sell" -> sellPage(p, v, sb);
			case "sform" ->
			{
				if (SELLS.get(p.getObjectId()) == null)
				{
					sellPage(p, v, sb);
				}
				else
				{
					sellForm(p, v, sb);
				}
			}
			case "wtb" -> wtbPage(p, v, sb);
			case "wform" ->
			{
				if (WTBS.get(p.getObjectId()) == null)
				{
					wtbPage(p, v, sb);
				}
				else
				{
					wtbForm(p, v, sb);
				}
			}
			case "mine" -> minePage(p, v, sb);
			case "hist" -> histPage(p, sb);
			case "item" -> itemPage(p, v, sb);
			case "lot" -> lotPage(p, v, sb);
			default -> homePage(p, sb);
		}
		return sb;
	}

	private static void send(Player player, StringBuilder sb)
	{
		final String html = AiPanel.finish(sb);
		final String[] capture = CAPTURE.get();
		if (capture != null)
		{
			capture[0] = html;
			return;
		}
		HtmlUtil.sendCBHtml(player, html);
	}

	private static int width(Player p)
	{
		return AiPanel.width(p);
	}

	private static boolean wide(Player p)
	{
		return width(p) >= 800;
	}

	private static StringBuilder head(Player p, View v, String note, boolean bad)
	{
		final int w = width(p);
		final StringBuilder sb = new StringBuilder(13000);
		// Two breaks: the first line of the board hides under the window's top edge.
		sb.append("<html><body><center><br><br1>");
		sb.append("<table width=").append(w).append("><tr><td width=").append(w - 330).append(" height=22><font color=LEVEL>MARKET</font>").append(wide(p) ? "&nbsp;&nbsp;<font color=" + GRAY + ">bots and players - " + AiBazaar.LOT_HOURS + " h - any number of lots - no fee</font>" : "").append("</td>");
		sb.append("<td width=330 align=right><font color=").append(GRAY).append(">adena</font> <font color=LEVEL>").append(AiBazaar.fmt(p.getInventory().getAdena())).append("</font> <font color=").append(GRAY).append(">bag +</font> <font color=LEVEL>").append(AiBazaar.fmt(p.getWarehouse().getAdena())).append("</font> <font color=").append(GRAY).append(">warehouse</font></td></tr></table>");
		final boolean wd = wide(p);
		final int mine = AiBazaar.lotsOf(p.getObjectId()).size();
		final int offers = AiBazaar.offersTo(p.getObjectId()).size(); // Core 16.11d
		final String[][] tabs =
		{
			{
				"home",
				"Home",
				"tab home"
			},
			{
				"buy",
				"Buy",
				"tab buy"
			},
			{
				"sell",
				"Sell",
				"tab sell"
			},
			{
				"wtb",
				wd ? "Want to buy" : "WTB",
				"tab wtb"
			},
			{
				"mine",
				(wd ? "My lots (" : "Mine (") + mine + (offers > 0 ? (wd ? ", offers " : "/") + offers : "") + ")",
				"tab mine"
			},
			{
				"hist",
				"History",
				"tab hist"
			}
		};
		final int tw = wd ? 108 : 76;
		sb.append("<table width=").append(w).append("><tr>");
		int used = 0;
		for (String[] t : tabs)
		{
			sb.append("<td width=").append(tw + 4).append(">").append(button(t[1], t[2], tw, 25, t[0].equals(v.tab) ? BIG_ON : BIG)).append("</td>");
			used += tw + 4;
		}
		final int hw = wd ? 100 : 60;
		final int gw = p.isGM() ? (wd ? 100 : 55) : 0;
		final int cw = wd ? 100 : 60; // Core 18.11c: top PvP / PK, clans, castles.
		pad(sb, w - used - hw - gw - cw);
		sb.append("<td width=").append(cw).append("><button value=\"").append(wd ? "Clans / PvP" : "Clans").append("\" action=\"bypass _bbsclans\" width=").append(cw - 5).append(" height=21").append(SMALL).append("></td>");
		sb.append("<td width=").append(hw).append("><button value=\"").append(wd ? "Server home" : "Server").append("\" action=\"bypass _bbstop\" width=").append(hw - 5).append(" height=21").append(SMALL).append("></td>");
		if (gw > 0)
		{
			sb.append("<td width=").append(gw).append("><button value=\"").append(wd ? "Bots panel" : "Bots").append("\" action=\"bypass _bbsaibot\" width=").append(gw - 5).append(" height=21").append(SMALL).append("></td>");
		}
		sb.append("</tr></table>");
		line(sb, w);
		if ((note != null) && !note.isEmpty())
		{
			sb.append("<table width=").append(w).append("><tr><td height=20><font color=").append(bad ? RED : GREEN).append(">").append(esc(note)).append("</font></td></tr></table>");
			line(sb, w);
		}
		return sb;
	}

	private static void title(StringBuilder sb, int w, String title, String hint)
	{
		sb.append("<table width=").append(w).append("><tr><td height=24><font color=LEVEL>").append(title).append("</font>").append(hint == null || hint.isEmpty() ? "" : "&nbsp;&nbsp;<font color=" + GRAY + ">" + hint + "</font>").append("</td></tr></table>");
	}

	private static void section(StringBuilder sb, int w, String title, String hint)
	{
		sb.append("<br1>");
		title(sb, w, title, hint);
		line(sb, w);
	}

	/** A weapon or an armor piece (it has an enchant). */
	private static boolean gear(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return (t instanceof Weapon) || (t instanceof Armor);
	}

	/** There is room for {@code need} more characters on the page. */
	private static boolean room(StringBuilder sb, int need)
	{
		return (sb.length() + need) < BUDGET;
	}

	/** A filler cell for the rest of a row - only when there is room (a cell wider than the row breaks the layout). */
	private static void pad(StringBuilder sb, int width)
	{
		if (width >= 4)
		{
			sb.append("<td width=").append(width).append(">&nbsp;</td>");
		}
	}

	private static void line(StringBuilder sb, int w)
	{
		sb.append("<img src=\"L2UI.SquareGray\" width=").append(w).append(" height=1>");
	}

	private static void empty(StringBuilder sb, int w, String text)
	{
		sb.append("<table width=").append(w).append("><tr><td height=30 align=center><font color=").append(GRAY).append(">").append(text).append("</font></td></tr></table>");
	}

	// ---------------------------------------------------------------- home

	private static void homePage(Player p, StringBuilder sb)
	{
		final int w = width(p);
		title(sb, w, "What do you want to do?", "the market of bots and players: lots for adena and / or items, requests (WTB)");
		final int offers = AiBazaar.offersTo(p.getObjectId()).size();
		if (offers > 0)
		{
			sb.append("<table width=").append(w).append("><tr><td width=").append(w - 130).append(" height=26><font color=").append(ORANGE).append(">").append(offers).append(" swap offer(s) for your lots</font> <font color=").append(GRAY).append(">- items (+ adena) for them.</font></td><td width=130>").append(button("My lots", "tab mine", 120, 21, SMALL)).append("</td></tr></table>");
		}
		final int bw = wide(p) ? 260 : 180;
		sb.append("<table width=").append(w).append("><tr><td width=").append(w / 3).append(" align=center height=40>").append(button("BUY - what others sell", "tab buy", bw, 30, BIG)).append("</td><td width=").append(w / 3).append(" align=center>").append(button("SELL - my items", "tab sell", bw, 30, BIG)).append("</td><td width=").append(w - (2 * (w / 3))).append(" align=center>").append(button("WANT TO BUY - requests", "tab wtb", bw, 30, BIG)).append("</td></tr></table>");
		final List<AiBazaar.Lot> sells = new ArrayList<>();
		final List<AiBazaar.Lot> buys = new ArrayList<>();
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.ownerId != p.getObjectId()) && l.visibleTo(p.getName()) && AiBazaar.offered(l))
			{
				(l.kind == AiBazaar.Kind.SELL ? sells : buys).add(l);
			}
		}
		sells.sort(Comparator.comparingLong((AiBazaar.Lot l) -> l.created).reversed());
		buys.sort(Comparator.comparingLong((AiBazaar.Lot l) -> l.created).reversed());
		section(sb, w, "Newest lots", sells.size() + " on the market");
		lotRows(p, sb, sells.subList(0, Math.min(6, sells.size())));
		section(sb, w, "Newest requests (WTB)", buys.size() + " on the market");
		lotRows(p, sb, buys.subList(0, Math.min(5, buys.size())));
	}

	/** A short row of a lot: the first item, its count, the price, the owner, Open (the item card). */
	private static void lotRows(Player p, StringBuilder sb, List<AiBazaar.Lot> lots)
	{
		final int w = width(p);
		if (lots.isEmpty())
		{
			empty(sb, w, "Nothing yet.");
			return;
		}
		final int priceW = wide(p) ? 260 : 170;
		final int whoW = wide(p) ? 150 : 100;
		final int nameW = w - 40 - priceW - whoW - 80;
		for (AiBazaar.Lot l : lots)
		{
			if (!room(sb, 1000))
			{
				break;
			}
			final AiBazaar.Line x = l.lines.get(0);
			sb.append("<table width=").append(w).append("><tr><td width=40 height=36>").append(iconButton(x.itemId, "item " + x.itemId)).append("</td><td width=").append(nameW).append(">").append(itemName(x.itemId, x.enchant, l.kind == AiBazaar.Kind.BUY)).append(x.count > 1 ? " <font color=" + GRAY + ">x" + AiBazaar.fmt(x.count) + "</font>" : "").append(l.lines.size() > 1 ? " <font color=" + GRAY + ">+" + (l.lines.size() - 1) + " more</font>" : "");
			sb.append("<br1><font color=").append(GRAY).append(">").append(kindWords(x.itemId)).append(l.kind == AiBazaar.Kind.BUY ? " - wanted" : "").append("</font></td>");
			sb.append("<td width=").append(priceW).append(">").append(priceHtml(l, x)).append("</td><td width=").append(whoW).append(">").append(who(p, l)).append("</td><td width=80>").append(button("Open", "item " + x.itemId, 70, 21, SMALL)).append("</td></tr></table>");
			line(sb, w);
		}
	}

	// ---------------------------------------------------------------- buy / sell / wtb lists

	private static void buyPage(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		title(sb, w, "Buy", "type a part of the name and press Find - or pick a category; any item of the game");
		picker(p, sb, v.pick("buy"), "buy", Scope.ALL, "item ", "");
		if (!v.pick("buy").shown)
		{
			final List<AiBazaar.Lot> sells = new ArrayList<>();
			for (AiBazaar.Lot l : AiBazaar.lots())
			{
				if ((l.kind == AiBazaar.Kind.SELL) && (l.ownerId != p.getObjectId()) && l.visibleTo(p.getName()) && AiBazaar.offered(l))
				{
					sells.add(l);
				}
			}
			sells.sort(Comparator.comparingLong((AiBazaar.Lot l) -> l.created).reversed());
			section(sb, w, "Newest lots", "");
			lotRows(p, sb, sells.subList(0, Math.min(6, sells.size())));
		}
	}

	private static void sellPage(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		title(sb, w, "Sell", "your items in the bag and the warehouse (worn ones are not listed) - click one to make a lot");
		picker(p, sb, v.pick("sell"), "sell", Scope.MINE, "sf new ", "");
		// Buyers waiting for what the player has.
		final List<AiBazaar.Lot> wanted = new ArrayList<>();
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.kind != AiBazaar.Kind.BUY) || (l.ownerId == p.getObjectId()) || !l.visibleTo(p.getName()) || !AiBazaar.offered(l))
			{
				continue;
			}
			for (AiBazaar.Line x : l.lines)
			{
				if (AiBazaar.countFree(p, x.itemId, x.enchant) > 0)
				{
					wanted.add(l);
					break;
				}
			}
		}
		if (!wanted.isEmpty())
		{
			section(sb, w, "Buyers are waiting for what you have", "open the item - Sell to him");
			lotRows(p, sb, wanted.subList(0, Math.min(4, wanted.size())));
		}
	}

	private static void wtbPage(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		title(sb, w, "Want to buy", v.wtbOthers ? "requests of bots and players - sell into them" : "post a request for any item: paid in adena or in your items");
		sb.append("<table width=").append(w).append("><tr><td width=190>").append(button("Post my request", "wmode post", 180, 23, v.wtbOthers ? SMALL : SMALL_ON)).append("</td><td width=250>").append(button("Requests of others", "wmode others", 240, 23, v.wtbOthers ? SMALL_ON : SMALL)).append("</td><td width=").append(w - 440).append(">&nbsp;</td></tr></table>");
		if (v.wtbOthers)
		{
			picker(p, sb, v.pick("wtbo"), "wtbo", Scope.WANTED, "item ", "");
			return;
		}
		picker(p, sb, v.pick("wtb"), "wtb", Scope.ALL, "wf new ", "");
		final List<AiBazaar.Lot> mine = new ArrayList<>();
		for (AiBazaar.Lot l : AiBazaar.lotsOf(p.getObjectId()))
		{
			if ((l.kind == AiBazaar.Kind.BUY) || ((l.kind == AiBazaar.Kind.SELL) && !l.items.isEmpty()))
			{
				mine.add(l);
			}
		}
		if (!mine.isEmpty())
		{
			section(sb, w, "Your requests and trades", "");
			lotRows(p, sb, mine);
		}
	}

	// ---------------------------------------------------------------- the item field

	enum Scope
	{
		/** Every tradeable item of the game. */
		ALL,
		/** The player's items (bag + warehouse, not worn). */
		MINE,
		/** Items somebody else asks for (a BUY lot). */
		WANTED
	}

	/** A result row: the item, and the exact piece for {@link Scope#MINE}. */
	private record Row(Entry e, Item item)
	{
	}

	/**
	 * The item field: the name, Find, Clear, Category / Grade buttons; the list of the items found (10 a page) with icons and the market
	 * of each. A click on an icon or Select runs {@code action + id} ({@code + objectId} for the player's own items).
	 * @param suffix appended to every command of the field (empty here; kept for a field inside a form)
	 */
	private static void picker(Player p, StringBuilder sb, Pick k, String key, Scope scope, String action, String suffix)
	{
		final int w = width(p);
		final boolean wd = wide(p);
		final String pre = "p " + key + " ";
		// The name.
		final int fieldW = wd ? 330 : 220;
		sb.append("<table width=").append(w).append("><tr><td width=90 height=26>Item name:</td><td width=").append(fieldW + 10).append("><edit var=\"q").append(key).append("\" width=").append(fieldW).append(" height=17></td>");
		sb.append("<td width=70>").append(button("Find", pre + "find $q" + key + suffix, 64, 21, SMALL)).append("</td><td width=70>").append(button("Clear", pre + "clear" + suffix, 64, 21, SMALL)).append("</td>");
		final int rest = w - 90 - fieldW - 10 - 140;
		sb.append("<td width=").append(rest).append(">").append(k.q.isEmpty() ? "<font color=" + GRAY + ">a part of the name, or several: zubei glov</font>" : "<font color=" + GRAY + ">searching</font> <font color=LEVEL>\"" + esc(k.q) + "\"</font>").append("</td></tr></table>");
		// Category.
		final int cw = Math.max(60, Math.min(104, (w - 90) / CATS.length));
		sb.append("<table width=").append(w).append("><tr><td width=90><font color=").append(GRAY).append(">Category:</font></td>");
		for (String[] c : CATS)
		{
			sb.append("<td width=").append(cw).append(">").append(button(wd ? c[1] : c[2], pre + "cat " + c[0] + suffix, cw - 4, 21, c[0].equals(k.cat) ? SMALL_ON : SMALL)).append("</td>");
		}
		pad(sb, w - 90 - (cw * CATS.length));
		sb.append("</tr></table>");
		// Grade and the source / on sale switches.
		sb.append("<table width=").append(w).append("><tr><td width=90><font color=").append(GRAY).append(">Grade:</font></td><td width=54>").append(button("Any", pre + "gr all" + suffix, 50, 21, "all".equals(k.grade) ? SMALL_ON : SMALL)).append("</td>");
		for (String g : GRADES)
		{
			sb.append("<td width=46>").append(button(g, pre + "gr " + g + suffix, 42, 21, g.equals(k.grade) ? SMALL_ON : SMALL)).append("</td>");
		}
		int used = 90 + 54 + (46 * GRADES.length);
		if (scope == Scope.MINE)
		{
			for (String[] s : new String[][]
			{
				{
					"all",
					wd ? "Bag + warehouse" : "All",
					wd ? "120" : "46"
				},
				{
					"bag",
					"Bag",
					wd ? "60" : "46"
				},
				{
					"wh",
					wd ? "Warehouse" : "WH",
					wd ? "90" : "46"
				}
			})
			{
				final int bw = Integer.parseInt(s[2]);
				sb.append("<td width=").append(bw + 4).append(">").append(button(s[1], pre + "src " + s[0] + suffix, bw, 21, s[0].equals(k.src) ? SMALL_ON : SMALL)).append("</td>");
				used += bw + 4;
			}
		}
		else if ((scope == Scope.ALL) && "buy".equals(key))
		{
			sb.append("<td width=94>").append(button("All items", pre + "sale 0" + suffix, 90, 21, k.onSale ? SMALL : SMALL_ON)).append("</td><td width=104>").append(button("On sale now", pre + "sale 1" + suffix, 100, 21, k.onSale ? SMALL_ON : SMALL)).append("</td>");
			used += 198;
		}
		pad(sb, w - used);
		sb.append("</tr></table>");
		line(sb, w);
		if (!k.shown)
		{
			empty(sb, w, "Type a part of the name and press Find - or pick a category.");
			return;
		}
		final List<Row> rows = search(p, k, scope);
		if (rows == null)
		{
			empty(sb, w, "Type a part of the name and press Find - or pick a category.");
			return;
		}
		if (rows.isEmpty())
		{
			int wider = 0;
			if (!"all".equals(k.cat) || !"all".equals(k.grade) || k.onSale)
			{
				final Pick all = new Pick();
				all.q = k.q;
				all.src = k.src;
				final List<Row> r = search(p, all, scope);
				wider = r == null ? 0 : r.size();
			}
			sb.append("<table width=").append(w).append("><tr><td width=").append(w - 200).append(" height=30 align=center><font color=").append(GRAY).append(">").append(scope == Scope.MINE ? "You have no such items (worn ones cannot be sold)." : "Nothing found.").append(wider > 0 ? " " + wider + " without the category / grade filter." : "").append("</font></td><td width=200>").append(wider > 0 ? button("Search everywhere", pre + "all" + suffix, 180, 21, SMALL) : "&nbsp;").append("</td></tr></table>");
			return;
		}
		// As many rows as the page has room for (a form above the field leaves less), at most PER.
		final int per = Math.max(1, Math.min(PER, (BUDGET - sb.length() - 1000) / ROW_CHARS));
		final int pages = Math.max(1, (rows.size() + per - 1) / per);
		k.page = Math.min(k.page, pages - 1);
		final List<Row> shown = rows.subList(k.page * per, Math.min(rows.size(), (k.page + 1) * per));
		final Map<Integer, Stat> stats = stats(p, shown);
		final int haveW = scope == Scope.MINE ? 90 : 0;
		final int npcW = wd ? 110 : 0;
		final int statW = wd ? 160 : 120;
		final int nameW = w - 40 - haveW - (2 * statW) - npcW - 80;
		sb.append("<table width=").append(w).append("><tr><td width=40>&nbsp;</td><td width=").append(nameW).append("><font color=").append(GRAY).append(">").append(rows.size()).append(" found - click an icon or Select</font></td>").append(haveW > 0 ? "<td width=" + haveW + "><font color=" + GRAY + ">You have</font></td>" : "").append("<td width=").append(statW).append("><font color=").append(GRAY).append(">Sellers (lowest)</font></td><td width=").append(statW).append("><font color=").append(GRAY).append(">Buyers / trades</font></td>").append(npcW > 0 ? "<td width=" + npcW + "><font color=" + GRAY + ">NPC shop</font></td>" : "").append("<td width=80>&nbsp;</td></tr></table>");
		line(sb, w);
		for (Row r : shown)
		{
			final int id = r.e().id();
			final String act = action + (r.item() != null ? r.item().getObjectId() : id) + suffix;
			final Stat s = stats.getOrDefault(id, new Stat());
			sb.append("<table width=").append(w).append("><tr><td width=40 height=36>").append(iconButton(id, act)).append("</td><td width=").append(nameW).append(">").append(itemName(id, r.item() != null ? r.item().getEnchantLevel() : 0, false));
			if ((r.item() != null) && r.item().isAugmented())
			{
				sb.append(" <font color=00CCFF>(aug)</font>");
			}
			sb.append("<br1><font color=").append(GRAY).append(">").append(r.e().kind()).append(r.item() != null ? " - " + (r.item().getItemLocation() == org.l2jmobius.gameserver.entity.item.enums.ItemLocation.WAREHOUSE ? "warehouse" : "bag") : "").append("</font>");
			sb.append("</td>");
			if (haveW > 0)
			{
				sb.append("<td width=").append(haveW).append(">").append(AiBazaar.fmt(r.item().getCount())).append("</td>");
			}
			sb.append("<td width=").append(statW).append(">").append(s.sellers > 0 ? s.sellers + (s.low > 0 ? " - <font color=LEVEL>" + AiBazaar.fmt(s.low) + "</font>" : " <font color=" + ORANGE + ">for items</font>") : "<font color=" + GRAY + ">-</font>").append("</td>");
			sb.append("<td width=").append(statW).append(">").append(s.buyers + s.trades > 0 ? (s.buyers + s.trades) + (s.best > 0 ? " - <font color=" + GREEN + ">" + AiBazaar.fmt(s.best) + "</font>" : " <font color=" + ORANGE + ">trade</font>") : "<font color=" + GRAY + ">-</font>").append("</td>");
			if (npcW > 0)
			{
				final ItemTemplate t = ItemData.getInstance().getTemplate(id);
				sb.append("<td width=").append(npcW).append("><font color=").append(GRAY).append(">").append(t == null ? "-" : AiBazaar.fmt(t.getReferencePrice())).append("</font></td>");
			}
			sb.append("<td width=80>").append(button("Select", act, 70, 21, SMALL)).append("</td></tr></table>");
			line(sb, w);
		}
		if (pages > 1)
		{
			sb.append("<table width=").append(w).append("><tr><td width=100>").append(k.page > 0 ? button("Prev", pre + "page " + (k.page - 1) + suffix, 80, 21, SMALL) : "&nbsp;").append("</td><td width=").append(w - 200).append(" align=center><font color=").append(GRAY).append(">page ").append(k.page + 1).append(" / ").append(pages).append("</font></td><td width=100 align=right>").append((k.page + 1) < pages ? button("Next", pre + "page " + (k.page + 1) + suffix, 80, 21, SMALL) : "&nbsp;").append("</td></tr></table>");
		}
	}

	/** The rows of the item field: null when nothing is asked yet (no text, no category, not «on sale» - for the game-wide scope). */
	static List<Row> search(Player p, Pick k, Scope scope)
	{
		final String[] words = k.q.trim().toLowerCase(Locale.ROOT).split("\\s+");
		final List<String> ws = new ArrayList<>();
		for (String x : words)
		{
			if (!x.isEmpty())
			{
				ws.add(x);
			}
		}
		final List<Row> out = new ArrayList<>();
		if (scope == Scope.MINE)
		{
			for (Item it : myItems(p, k.src))
			{
				final Entry e = entry(it.getId());
				if ((e != null) && fits(e, k, ws))
				{
					out.add(new Row(e, it));
				}
			}
		}
		else
		{
			if ((scope == Scope.ALL) && ws.isEmpty() && "all".equals(k.cat) && !k.onSale)
			{
				return null;
			}
			final Set<Integer> only = scope == Scope.WANTED ? wantedIds(p) : k.onSale ? onSaleIds(p) : null;
			for (Entry e : index())
			{
				if (((only == null) || only.contains(e.id())) && fits(e, k, ws))
				{
					out.add(new Row(e, null));
				}
			}
		}
		final String q = String.join(" ", ws);
		final String first = ws.isEmpty() ? "" : ws.get(0);
		out.sort(Comparator.comparingInt((Row r) -> rank(r.e(), q, first)).thenComparingInt(r -> gradeOrder(r.e().grade())).thenComparing(r -> r.e().name()).thenComparingInt(r -> r.item() == null ? 0 : -r.item().getEnchantLevel()));
		return out;
	}

	private static boolean fits(Entry e, Pick k, List<String> ws)
	{
		if (!"all".equals(k.cat) && !k.cat.equals(e.cat()))
		{
			return false;
		}
		if (!"all".equals(k.grade) && !k.grade.equals(e.grade()))
		{
			return false;
		}
		for (String x : ws)
		{
			if (!e.low().contains(x))
			{
				return false;
			}
		}
		return true;
	}

	private static final Pattern WORD_START = Pattern.compile("[\\s:'(\\-*]+");

	private static int rank(Entry e, String q, String first)
	{
		if (q.isEmpty() || e.low().startsWith(q))
		{
			return 0;
		}
		for (String part : WORD_START.split(e.low()))
		{
			if (part.startsWith(first))
			{
				return 1;
			}
		}
		return 2;
	}

	private static int gradeOrder(String g)
	{
		for (int i = 0; i < GRADES.length; i++)
		{
			if (GRADES[i].equals(g))
			{
				return i;
			}
		}
		return 0;
	}

	/** The player's free items: bag + warehouse, not worn, tradeable, not adena / quest items. */
	private static List<Item> myItems(Player p, String src)
	{
		final List<Item> out = new ArrayList<>();
		if (!"wh".equals(src))
		{
			for (Item it : p.getInventory().getItems())
			{
				if (sellable(it))
				{
					out.add(it);
				}
			}
		}
		if (!"bag".equals(src))
		{
			for (Item it : p.getWarehouse().getItems())
			{
				if (sellable(it))
				{
					out.add(it);
				}
			}
		}
		return out;
	}

	private static boolean sellable(Item it)
	{
		return (it != null) && !it.isEquipped() && it.isTradeable() && !it.isQuestItem() && (it.getId() != AiBazaar.ADENA);
	}

	private static Item findItem(Player p, int objectId)
	{
		Item it = p.getInventory().getItemByObjectId(objectId);
		if (it == null)
		{
			it = p.getWarehouse().getItemByObjectId(objectId);
		}
		return sellable(it) ? it : null;
	}

	/** The first free piece of an item (the least enchanted). */
	private static Item freeItem(Player p, int itemId)
	{
		Item best = null;
		for (Item it : myItems(p, "all"))
		{
			if ((it.getId() == itemId) && ((best == null) || (it.getEnchantLevel() < best.getEnchantLevel())))
			{
				best = it;
			}
		}
		return best;
	}

	private static Set<Integer> onSaleIds(Player p)
	{
		final Set<Integer> out = new java.util.HashSet<>();
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.kind == AiBazaar.Kind.SELL) && (l.ownerId != p.getObjectId()) && l.visibleTo(p.getName()) && AiBazaar.offered(l))
			{
				for (AiBazaar.Line x : l.lines)
				{
					out.add(x.itemId);
				}
			}
		}
		return out;
	}

	private static Set<Integer> wantedIds(Player p)
	{
		final Set<Integer> out = new java.util.HashSet<>();
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.ownerId == p.getObjectId()) || !l.visibleTo(p.getName()) || !AiBazaar.offered(l))
			{
				continue;
			}
			if (l.kind == AiBazaar.Kind.BUY)
			{
				for (AiBazaar.Line x : l.lines)
				{
					out.add(x.itemId);
				}
			}
			else
			{
				for (AiBazaar.Want x : wantsOf(l))
				{
					out.add(x.itemId());
				}
			}
		}
		return out;
	}

	private static List<AiBazaar.Want> wantsOf(AiBazaar.Lot l)
	{
		final List<AiBazaar.Want> out = new ArrayList<>(l.items);
		for (AiBazaar.Line x : l.lines)
		{
			out.addAll(x.unitItems);
		}
		return out;
	}

	/** The market of an item: sellers and the lowest adena price a piece, buyers for adena and their best price, trades that want it. */
	static final class Stat
	{
		int sellers;
		long low;
		int buyers;
		long best;
		int trades;
	}

	private static Map<Integer, Stat> stats(Player p, List<Row> rows)
	{
		final Map<Integer, Stat> out = new HashMap<>();
		for (Row r : rows)
		{
			out.put(r.e().id(), new Stat());
		}
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.ownerId == p.getObjectId()) || !l.visibleTo(p.getName()))
			{
				continue;
			}
			boolean touches = false;
			for (AiBazaar.Line x : l.lines)
			{
				touches |= out.containsKey(x.itemId);
			}
			for (AiBazaar.Want x : wantsOf(l))
			{
				touches |= out.containsKey(x.itemId());
			}
			if (!touches || !AiBazaar.offered(l))
			{
				continue;
			}
			for (AiBazaar.Line x : l.lines)
			{
				final Stat s = out.get(x.itemId);
				if (s == null)
				{
					continue;
				}
				if (l.kind == AiBazaar.Kind.SELL)
				{
					s.sellers++;
					if (l.perUnit && (x.unitAdena > 0) && x.unitItems.isEmpty() && ((s.low == 0) || (x.unitAdena < s.low)))
					{
						s.low = x.unitAdena;
					}
				}
				else
				{
					s.buyers++;
					final long pays = l.perUnit ? x.unitAdena : l.lines.size() == 1 ? l.adena / Math.max(1, x.count) : 0;
					s.best = Math.max(s.best, pays);
				}
			}
			if (l.kind == AiBazaar.Kind.SELL)
			{
				for (AiBazaar.Want x : wantsOf(l))
				{
					final Stat s = out.get(x.itemId());
					if (s != null)
					{
						s.trades++;
					}
				}
			}
		}
		return out;
	}

	/** The lowest adena price a piece of an item on the market (not the player's own lots); 0 = nobody sells it for adena. */
	static long lowestAdena(int itemId, int exceptOwner)
	{
		long low = 0;
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.kind != AiBazaar.Kind.SELL) || !l.perUnit || (l.ownerId == exceptOwner) || (l.reservedFor != null))
			{
				continue;
			}
			for (AiBazaar.Line x : l.lines)
			{
				if ((x.itemId == itemId) && (x.unitAdena > 0) && x.unitItems.isEmpty() && ((low == 0) || (x.unitAdena < low)) && AiBazaar.offered(l))
				{
					low = x.unitAdena;
				}
			}
		}
		return low;
	}

	// ---------------------------------------------------------------- the item index

	/** Every tradeable item of the game (the item field): not quest items, not castle mercenary tickets / lotto, not monster-only things. */
	static List<Entry> index()
	{
		List<Entry> idx = _index;
		if (idx == null)
		{
			synchronized (AiBazaarBoard.class)
			{
				idx = _index;
				if (idx == null)
				{
					idx = new ArrayList<>();
					for (ItemTemplate t : ItemData.getInstance().getAllItems())
					{
						final Entry e = t == null ? null : makeEntry(t);
						if (e != null)
						{
							idx.add(e);
						}
					}
					_index = idx;
				}
			}
		}
		return idx;
	}

	private static final Map<Integer, Entry> ENTRY_CACHE = new ConcurrentHashMap<>();

	static Entry entry(int itemId)
	{
		final Entry cached = ENTRY_CACHE.get(itemId);
		if (cached != null)
		{
			return cached;
		}
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		if (t == null)
		{
			return null;
		}
		final Entry e = new Entry(t.getId(), t.getName(), t.getName().toLowerCase(Locale.ROOT), cat(t), grade(t), kind(t));
		ENTRY_CACHE.put(itemId, e);
		return e;
	}

	private static Entry makeEntry(ItemTemplate t)
	{
		if ((t.getId() == AiBazaar.ADENA) || !t.isTradeable() || t.isQuestItem())
		{
			return null;
		}
		if (t instanceof EtcItem e)
		{
			final EtcItemType et = e.getItemType();
			if ((et == EtcItemType.CASTLE_GUARD) || (et == EtcItemType.LOTTO) || (et == EtcItemType.RACE_TICKET) || (et == EtcItemType.TICKET_OF_LORD))
			{
				return null;
			}
		}
		final String low = t.getName().toLowerCase(Locale.ROOT);
		if (low.isEmpty() || low.contains("monster only") || low.startsWith("dummy") || low.startsWith("test ") || low.contains("not in use"))
		{
			return null;
		}
		return entry(t.getId());
	}

	private static String cat(ItemTemplate t)
	{
		switch (AiBazaar.category(t.getId()))
		{
			case "Weapon":
				return t instanceof Weapon wp && (wp.getItemType() == WeaponType.FISHINGROD) ? "other" : "weapon";
			case "Armor":
				return "armor";
			case "Jewel":
				return "jewel";
			case "Consumable":
				return "consumable";
			case "Recipe":
			case "Part":
			case "Material":
				return "material";
			default:
				return "other";
		}
	}

	private static final Pattern GRADE_IN_NAME = Pattern.compile("\\(Grade ([DCBAS])\\)|\\b([DCBAS])[- ][Gg]rade\\b|Gemstone ([DCBAS])\\b");

	/** The grade: the crystal type; a part / recipe - its product's; a name like «(Grade C)» / «C-grade»; else NG. */
	static String grade(ItemTemplate t)
	{
		if ((t.getCrystalType() != null) && (t.getCrystalType() != CrystalType.NONE))
		{
			return t.getCrystalType().name();
		}
		final AiData.Good g = AiData.getGood(t.getId());
		if ((g != null) && (g.products() != null))
		{
			for (int product : g.products())
			{
				final ItemTemplate pt = ItemData.getInstance().getTemplate(product);
				if ((pt != null) && (pt.getCrystalType() != null) && (pt.getCrystalType() != CrystalType.NONE))
				{
					return pt.getCrystalType().name();
				}
			}
		}
		final Matcher m = GRADE_IN_NAME.matcher(t.getName());
		if (m.find())
		{
			for (int i = 1; i <= m.groupCount(); i++)
			{
				if (m.group(i) != null)
				{
					return m.group(i);
				}
			}
		}
		return "NG";
	}

	/** What the item is, in a word or two: «Sword», «Heavy armor», «Ring», «Potion», «Recipe», «Part». */
	static String kind(ItemTemplate t)
	{
		if (t instanceof Weapon wp)
		{
			if (wp.isMagicWeapon())
			{
				return "Magic weapon";
			}
			final WeaponType type = wp.getItemType();
			final boolean two = t.getBodyPart() == BodyPart.LR_HAND;
			return switch (type)
			{
				case SWORD -> two ? "Two-handed sword" : "Sword";
				case BLUNT -> two ? "Two-handed blunt" : "Blunt";
				case DAGGER -> "Dagger";
				case BOW -> "Bow";
				case POLE -> "Polearm";
				case DUAL -> "Dual swords";
				case FIST, DUALFIST -> "Fist";
				case FISHINGROD -> "Fishing rod";
				default -> "Weapon";
			};
		}
		if (t instanceof Armor a)
		{
			final BodyPart b = t.getBodyPart();
			final ArmorType at = a.getItemType();
			final String type = at == ArmorType.HEAVY ? "Heavy" : at == ArmorType.LIGHT ? "Light" : at == ArmorType.MAGIC ? "Robe" : "";
			switch (b)
			{
				case NECK:
					return "Necklace";
				case R_EAR:
				case L_EAR:
				case LR_EAR:
					return "Earring";
				case R_FINGER:
				case L_FINGER:
				case LR_FINGER:
					return "Ring";
				case HEAD:
					return "Helmet";
				case GLOVES:
					return "Gloves";
				case FEET:
					return "Boots";
				case L_HAND:
					return "Shield";
				case LEGS:
					return (type.isEmpty() ? "" : type + " ") + "legs";
				case CHEST:
				case FULL_ARMOR:
				case ALLDRESS:
					return (type.isEmpty() ? "Body" : type) + " armor";
				case HAIR:
				case HAIRALL:
					return "Accessory";
				case BACK:
				case UNDERWEAR:
					return "Cloak / shirt";
				default:
					return "Armor";
			}
		}
		final String c = AiBazaar.category(t.getId());
		if ("Part".equals(c))
		{
			return "Part";
		}
		if (t instanceof EtcItem e)
		{
			final String n = t.getName().toLowerCase(Locale.ROOT);
			if (n.contains("soulshot") || n.contains("spiritshot"))
			{
				return "Shot";
			}
			if (n.contains("soul crystal"))
			{
				return "Soul crystal";
			}
			if (n.contains("life stone"))
			{
				return "Life stone";
			}
			return switch (e.getItemType())
			{
				case POTION, ELIXIR -> "Potion";
				case SCROLL -> "Scroll";
				case SCRL_ENCHANT_WP, BLESS_SCRL_ENCHANT_WP -> "Enchant weapon";
				case SCRL_ENCHANT_AM, BLESS_SCRL_ENCHANT_AM -> "Enchant armor";
				case ARROW -> "Arrow";
				case RECIPE -> "Recipe";
				case MATERIAL -> "Material";
				case DYE -> "Dye";
				case SEED, SEED2, CROP, MATURECROP, HARVEST -> "Manor";
				case LURE -> "Lure";
				case PET_COLLAR -> "Pet";
				case SHOT -> "Shot";
				default -> n.startsWith("crystal:") || n.startsWith("gemstone") ? "Crystal / gem" : "Item";
			};
		}
		return "Item";
	}

	static String kindWords(int itemId)
	{
		final Entry e = entry(itemId);
		return e == null ? "" : e.kind();
	}

	private static String gradeColor(String g)
	{
		return switch (g)
		{
			case "D" -> "6FA7E0";
			case "C" -> "7CCF6A";
			case "B" -> "E0C35A";
			case "A" -> "E48F4A";
			case "S" -> "D46AD4";
			default -> "9A9A9A";
		};
	}

	/** «[C] +3 Stormbringer» - the grade in its colour, the enchant in gold ({@code orMore}: «+3 or more» for a wanted item). */
	private static String itemName(int itemId, int enchant, boolean orMore)
	{
		final Entry e = entry(itemId);
		final String g = e == null ? "NG" : e.grade();
		return "<font color=" + gradeColor(g) + ">[" + g + "]</font> " + (enchant > 0 ? "<font color=LEVEL>+" + enchant + (orMore ? " or more" : "") + "</font> " : "") + esc(AiBazaar.name(itemId));
	}

	// ---------------------------------------------------------------- the item card

	private static void itemPage(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		final int id = v.itemId;
		final ItemTemplate t = ItemData.getInstance().getTemplate(id);
		if (t == null)
		{
			v.page = v.tab;
			empty(sb, w, "No such item.");
			return;
		}
		final long low = lowestAdena(id, p.getObjectId());
		final long have = AiBazaar.countFree(p, id);
		final int bw = 330;
		sb.append("<table width=").append(w).append("><tr><td width=44 height=40>").append(img(id)).append("</td><td width=").append(w - 44 - bw).append(">").append(itemName(id, 0, false)).append("&nbsp;&nbsp;<font color=").append(GRAY).append(">").append(kindWords(id)).append("</font><br1><font color=").append(GRAY).append(">NPC shop</font> ").append(AiBazaar.fmt(t.getReferencePrice())).append("&nbsp;&nbsp;<font color=").append(GRAY).append(">NPC buys</font> ").append(AiBazaar.fmt(npcBuys(id))).append("&nbsp;&nbsp;<font color=").append(GRAY).append(">lowest now</font> <font color=LEVEL>").append(low > 0 ? AiBazaar.fmt(low) : "-").append("</font></td>");
		sb.append("<td width=").append(bw).append(" align=right>").append(button("Back to the list", "tab " + v.tab, 150, 23, SMALL)).append("</td></tr></table>");
		sb.append("<table width=").append(w).append("><tr><td width=").append(w - 340).append(">").append(have > 0 ? "<font color=" + GREEN + ">You have " + AiBazaar.fmt(have) + "</font>" : "<font color=" + GRAY + ">You have none</font>").append("</td><td width=170 align=right>").append(button("Post WTB for it", "wf new " + id, 150, 23, SMALL)).append("</td><td width=170 align=right>").append(have > 0 ? button("Sell mine", "sf item " + id, 150, 23, SMALL) : "&nbsp;").append("</td></tr></table>");
		// Sellers.
		final List<Object[]> sellers = new ArrayList<>();
		final List<AiBazaar.Lot> trades = new ArrayList<>();
		final List<Object[]> buyers = new ArrayList<>();
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if (!l.visibleTo(p.getName()))
			{
				continue;
			}
			final boolean mine = l.ownerId == p.getObjectId();
			if (!mine && !AiBazaar.offered(l))
			{
				continue;
			}
			final int[] avail = mine ? null : AiBazaar.available(l);
			for (int i = 0; i < l.lines.size(); i++)
			{
				final AiBazaar.Line x = l.lines.get(i);
				if (x.itemId == id)
				{
					(l.kind == AiBazaar.Kind.SELL ? sellers : buyers).add(new Object[]
					{
						l,
						i,
						avail == null ? x.count : avail[i]
					});
				}
			}
			if ((l.kind == AiBazaar.Kind.SELL) && !mine)
			{
				for (AiBazaar.Want x : wantsOf(l))
				{
					if (x.itemId() == id)
					{
						trades.add(l);
						break;
					}
				}
			}
		}
		sellers.sort(Comparator.comparingLong(o -> sortPrice((AiBazaar.Lot) o[0], (int) o[1])));
		buyers.sort(Comparator.comparingLong(o -> -((AiBazaar.Lot) o[0]).lines.get((int) o[1]).unitAdena));
		final boolean stack = t.isStackable();
		final int whoW = wide(p) ? 140 : 95;
		final int priceW = wide(p) ? 250 : 160;
		final int actW = 170;
		section(sb, w, "Sellers (" + sellers.size() + ")", "price in adena and / or items - the cheapest first");
		if (sellers.isEmpty())
		{
			empty(sb, w, "Nobody sells it now - Post WTB for it: bots that have it will see the request.");
		}
		final int lotW = w - 50 - 70 - priceW - whoW - actW;
		int shownSellers = 0;
		for (int n = 0; (n < Math.min(6, sellers.size())) && room(sb, 3400); n++)
		{
			shownSellers++;
			final AiBazaar.Lot l = (AiBazaar.Lot) sellers.get(n)[0];
			final int i = (int) sellers.get(n)[1];
			final int avail = (int) sellers.get(n)[2];
			final AiBazaar.Line x = l.lines.get(i);
			sb.append("<table width=").append(w).append("><tr><td width=50 height=32>").append(x.enchant > 0 ? "<font color=LEVEL>+" + x.enchant + "</font>" : "<font color=" + GRAY + ">+0</font>").append("</td><td width=").append(lotW).append(">#").append(l.id).append(" <font color=").append(GRAY).append(">").append(lotKind(l)).append("</font>").append(x.augment > 0 ? " <font color=00CCFF>(aug)</font>" : "").append(l.hours() < 6 ? " <font color=" + RED + ">" + l.hours() + " h left</font>" : "").append("</td>");
			sb.append("<td width=70>").append(AiBazaar.fmt(avail)).append("</td><td width=").append(priceW).append(">").append(priceHtml(l, x)).append("</td><td width=").append(whoW).append(">").append(who(p, l)).append("</td>");
			if (l.ownerId == p.getObjectId())
			{
				sb.append("<td width=").append(actW).append("><font color=").append(GRAY).append(">your lot</font></td>");
			}
			else if (l.perUnit)
			{
				final String text = x.unitItems.isEmpty() ? "Buy" : "Trade";
				if (stack && (avail > 1))
				{
					sb.append("<td width=64><edit var=\"b").append(n).append("\" width=56 height=17></td><td width=").append(actW - 64).append(">").append(button(text, "buy " + l.id + " " + i + " $b" + n, 90, 21, SMALL)).append("</td>");
				}
				else
				{
					sb.append("<td width=").append(actW).append(">").append(button(text, "buy " + l.id + " " + i + " 1", 100, 21, SMALL)).append("</td>");
				}
			}
			else
			{
				sb.append("<td width=").append(actW).append(">").append(button("Open lot", "lot " + l.id, 100, 21, SMALL)).append("</td>");
			}
			sb.append("</tr></table>");
			line(sb, w);
		}
		if (sellers.size() > shownSellers)
		{
			empty(sb, w, "+" + (sellers.size() - shownSellers) + " more sellers, dearer.");
		}
		// Trades that want it.
		if (!trades.isEmpty())
		{
			section(sb, w, "They give items for it (" + trades.size() + ")", "trades that want this item - open the lot");
			final int giveW = w - 40 - priceW - whoW - 110;
			for (int n = 0; (n < Math.min(4, trades.size())) && room(sb, 2600); n++)
			{
				final AiBazaar.Lot l = trades.get(n);
				final AiBazaar.Line x = l.lines.get(0);
				sb.append("<table width=").append(w).append("><tr><td width=40 height=36>").append(img(x.itemId)).append("</td><td width=").append(giveW).append(">").append(itemName(x.itemId, x.enchant, false)).append(x.count > 1 ? " x" + AiBazaar.fmt(x.count) : "").append(l.lines.size() > 1 ? " <font color=" + GRAY + ">+" + (l.lines.size() - 1) + " more</font>" : "").append("<br1><font color=").append(GRAY).append(">he gives</font></td><td width=").append(priceW).append(">").append(priceHtml(l, x)).append("<br1><font color=").append(GRAY).append(">he wants</font></td><td width=").append(whoW).append(">").append(who(p, l)).append("</td><td width=110>").append(button("Open lot", "lot " + l.id, 100, 21, SMALL)).append("</td></tr></table>");
				line(sb, w);
			}
		}
		// Buyers for adena.
		section(sb, w, "Buyers for adena (" + buyers.size() + ")", have > 0 ? "sell to them right now" : "");
		if (buyers.isEmpty())
		{
			empty(sb, w, "Nobody asks for it now.");
		}
		for (int n = 0; (n < Math.min(5, buyers.size())) && room(sb, 1000); n++)
		{
			final AiBazaar.Lot l = (AiBazaar.Lot) buyers.get(n)[0];
			final int i = (int) buyers.get(n)[1];
			final AiBazaar.Line x = l.lines.get(i);
			final long can = Math.min(AiBazaar.countFree(p, id, x.enchant), (int) buyers.get(n)[2]);
			sb.append("<table width=").append(w).append("><tr><td width=50 height=32>").append(x.enchant > 0 ? "<font color=LEVEL>+" + x.enchant + "+</font>" : "<font color=" + GRAY + ">any</font>").append("</td><td width=").append(lotW).append(">#").append(l.id).append(" <font color=").append(GRAY).append(">wants ").append(AiBazaar.fmt(x.count)).append("</font></td><td width=70>&nbsp;</td><td width=").append(priceW).append(">").append(l.perUnit ? "<font color=" + GREEN + ">" + AiBazaar.fmt(x.unitAdena) + "</font> <font color=" + GRAY + ">a piece</font>" : "<font color=" + GREEN + ">" + AiBazaar.fmt(l.adena) + "</font> <font color=" + GRAY + ">for all</font>").append("</td><td width=").append(whoW).append(">").append(who(p, l)).append("</td>");
			if (l.ownerId == p.getObjectId())
			{
				sb.append("<td width=").append(actW).append("><font color=").append(GRAY).append(">your request</font></td>");
			}
			else if (can <= 0)
			{
				sb.append("<td width=").append(actW).append("><font color=").append(GRAY).append(">you have none</font></td>");
			}
			else if (!l.perUnit)
			{
				sb.append("<td width=").append(actW).append(">").append(button("Open", "lot " + l.id, 100, 21, SMALL)).append("</td>");
			}
			else if (stack && (can > 1))
			{
				sb.append("<td width=64><edit var=\"f").append(n).append("\" width=56 height=17></td><td width=").append(actW - 64).append(">").append(button("Sell to him", "fill " + l.id + " " + i + " $f" + n, 96, 21, SMALL)).append("</td>");
			}
			else
			{
				sb.append("<td width=").append(actW).append(">").append(button("Sell to him", "fill " + l.id + " " + i + " 1", 110, 21, SMALL)).append("</td>");
			}
			sb.append("</tr></table>");
			line(sb, w);
		}
		sb.append("<br1><table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Bargain with a bot in whispers: \"#12 za 15k?\" - agreed, it makes a private lot for you.</font></td></tr></table>");
	}

	private static long sortPrice(AiBazaar.Lot l, int i)
	{
		final AiBazaar.Line x = l.lines.get(i);
		if (l.perUnit && (x.unitAdena > 0) && x.unitItems.isEmpty())
		{
			return x.unitAdena;
		}
		return Long.MAX_VALUE / 2;
	}

	private static String lotKind(AiBazaar.Lot l)
	{
		if (l.perUnit)
		{
			return "per piece";
		}
		return (l.lines.size() > 1 ? "bundle of " + l.lines.size() : "whole lot") + (l.items.isEmpty() ? "" : " - for items");
	}

	/** The price of a lot line in colours: adena gold, items orange («1 200 000», «Stem x2», «95 000 + Crafted Leather x10 for all»). */
	private static String priceHtml(AiBazaar.Lot l, AiBazaar.Line x)
	{
		if (l.kind == AiBazaar.Kind.BUY)
		{
			return l.perUnit ? "<font color=" + GREEN + ">" + AiBazaar.fmt(x.unitAdena) + "</font> <font color=" + GRAY + ">a piece</font>" : "<font color=" + GREEN + ">" + AiBazaar.fmt(l.adena) + "</font> <font color=" + GRAY + ">for all</font>";
		}
		return l.perUnit ? price(x.unitAdena, x.unitItems) + " <font color=" + GRAY + ">a piece</font>" : price(l.adena, l.items) + " <font color=" + GRAY + ">for all</font>";
	}

	private static String price(long adena, List<AiBazaar.Want> items)
	{
		final List<String> parts = new ArrayList<>();
		if (adena > 0)
		{
			parts.add("<font color=LEVEL>" + AiBazaar.fmt(adena) + "</font>");
		}
		for (AiBazaar.Want x : items)
		{
			parts.add("<font color=" + ORANGE + ">" + esc(AiBazaar.wantWords(x)) + "</font>");
		}
		return parts.isEmpty() ? "<font color=" + GRAY + ">free</font>" : String.join(" + ", parts);
	}

	private static String who(Player p, AiBazaar.Lot l)
	{
		return l.ownerId == p.getObjectId() ? "<font color=LEVEL>you</font>" : esc(l.owner) + " <font color=" + GRAY + ">(" + (l.bot ? "bot" : "player") + ")</font>";
	}

	// ---------------------------------------------------------------- one lot

	private static void lotPage(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		final AiBazaar.Lot l = AiBazaar.get(v.lotId);
		if ((l == null) || !l.visibleTo(p.getName()))
		{
			empty(sb, w, "The lot #" + v.lotId + " is gone.");
			return;
		}
		final boolean mine = l.ownerId == p.getObjectId();
		final int[] avail = AiBazaar.available(l);
		title(sb, w, "Lot #" + l.id + (l.kind == AiBazaar.Kind.SELL ? " - he gives" : " - he wants (WTB)"), esc(l.owner) + (l.bot ? " (bot)" : " (player)") + ", " + lotKind(l) + ", " + l.hours() + " h left" + (l.reservedFor != null ? ", for " + esc(l.reservedFor) + " only" : ""));
		line(sb, w);
		final int priceW = l.perUnit ? (wide(p) ? 260 : 170) : 0;
		final int takeW = l.perUnit && !mine ? 90 : 0;
		final int nameW = w - 44 - 90 - priceW - takeW;
		final StringBuilder vars = new StringBuilder();
		for (int i = 0; i < l.lines.size(); i++)
		{
			final AiBazaar.Line x = l.lines.get(i);
			sb.append("<table width=").append(w).append("><tr><td width=44 height=36>").append(img(x.itemId)).append("</td><td width=").append(nameW).append(">").append(itemName(x.itemId, x.enchant, l.kind == AiBazaar.Kind.BUY)).append(x.count > 1 ? " x" + AiBazaar.fmt(x.count) : "").append("<br1><font color=").append(GRAY).append(">").append(kindWords(x.itemId)).append("</font>");
			if (x.augment > 0)
			{
				sb.append("<br1><font color=00CCFF>Augment: ").append(esc(AiBazaar.augmentWords(x.augment))).append("</font>");
			}
			sb.append("</td><td width=90>").append(i < avail.length ? AiBazaar.fmt(avail[i]) : "0").append(" <font color=").append(GRAY).append(">on hand</font></td>");
			if (l.perUnit)
			{
				sb.append("<td width=").append(priceW).append(">").append(priceHtml(l, x)).append("</td>");
				if (takeW > 0)
				{
					sb.append("<td width=").append(takeW).append("><edit var=\"t").append(i).append("\" width=60 height=17></td>");
					vars.append(" $t").append(i);
				}
			}
			sb.append("</tr></table>");
			line(sb, w);
		}
		if (!l.perUnit)
		{
			section(sb, w, l.kind == AiBazaar.Kind.SELL ? "Price for all" : "He pays for all", "");
			sb.append("<table width=").append(w).append("><tr><td height=24>").append(l.adena > 0 ? "<font color=LEVEL>" + AiBazaar.fmt(l.adena) + "</font> adena" : "<font color=" + GRAY + ">no adena</font>").append("</td></tr></table>");
			for (AiBazaar.Want x : l.items)
			{
				final long yours = AiBazaar.countFree(p, x.itemId(), x.minEnchant());
				sb.append("<table width=").append(w).append("><tr><td width=44 height=36>").append(img(x.itemId())).append("</td><td width=").append(w - 44 - 200).append(">").append(itemName(x.itemId(), x.minEnchant(), true)).append(x.count() > 1 ? " x" + AiBazaar.fmt(x.count()) : "").append("</td><td width=200><font color=").append(yours >= x.count() ? GREEN : RED).append(">you have ").append(AiBazaar.fmt(yours)).append("</font></td></tr></table>");
				line(sb, w);
			}
		}
		offersHtml(p, l, mine, sb, w);
		swapHtml(p, l, sb, w);
		sb.append("<br1><table width=").append(w).append("><tr>");
		if (mine)
		{
			sb.append("<td width=170>").append(button("Remove my lot", "del " + l.id, 160, 25, BIG)).append("</td>");
		}
		else
		{
			sb.append("<td width=170>").append(button(l.kind == AiBazaar.Kind.BUY ? "Sell to him" : l.barter() ? "Trade" : "Buy", "take " + l.id + vars, 160, 25, BIG)).append("</td>");
		}
		sb.append("<td width=130>").append(button("Back", v.itemId > 0 ? "item " + v.itemId : "tab " + v.tab, 120, 25, BIG)).append("</td><td width=").append(w - 300).append("><font color=").append(GRAY).append(">").append(l.perUnit && !mine ? "type how many of each line you take. " : "").append(l.bot ? "Bargain: whisper " + esc(l.owner) + " \"#" + l.id + " za ...\"." : "&nbsp;").append("</font></td></tr></table>");
	}

	/** ADR-1010: what the bot that offered this lot to the player takes instead of adena - a button a thing. */
	private static void swapHtml(Player p, AiBazaar.Lot l, StringBuilder sb, int w)
	{
		final AiSwap.Takes t = AiSwap.takes(l.id, p);
		if ((t == null) || (l.ownerId == p.getObjectId()))
		{
			return;
		}
		section(sb, w, "Or swap", "one " + esc(AiBazaar.name(t.item())) + " for any of these");
		for (int i = 0; i < t.wants().size(); i++)
		{
			final AiBazaar.Want x = t.wants().get(i);
			sb.append("<table width=").append(w).append("><tr><td width=44 height=36>").append(img(x.itemId())).append("</td><td width=").append(w - 44 - 270).append(">").append(itemName(x.itemId(), 0, false)).append(x.count() > 1 ? " x" + AiBazaar.fmt(x.count()) : "").append("</td><td width=170><font color=").append(GRAY).append(">you have ").append(AiBazaar.fmt(AiBazaar.countFree(p, x.itemId()))).append("</font></td><td width=100>").append(button("Swap", "swap " + l.id + " " + i, 90, 21, SMALL)).append("</td></tr></table>");
			line(sb, w);
		}
	}

	/**
	 * Core 16.11d: the swap offers on a lot - the owner sees all of them (what they give, their worth at the market's middle price against
	 * the lot's price, Accept / Decline); another character his own offer (Take back).
	 */
	private static void offersHtml(Player p, AiBazaar.Lot l, boolean mine, StringBuilder sb, int w)
	{
		final List<AiBazaar.Offer> shown = new ArrayList<>();
		for (AiBazaar.Offer o : AiBazaar.offersFor(l.id))
		{
			if (mine || (o.fromId == p.getObjectId()))
			{
				shown.add(o);
			}
		}
		if (shown.isEmpty())
		{
			return;
		}
		section(sb, w, mine ? "Swap offers " + shown.size() : "Your offer", mine ? "what they give for it; worth = the market's middle price" : "the owner decides");
		final int btnW = mine ? 180 : 100;
		for (AiBazaar.Offer o : shown)
		{
			if (!room(sb, 900))
			{
				break;
			}
			final long ask = AiBazaar.askFor(l, o.qty, AiBazaarBot::worth);
			long worth = o.adena;
			for (AiBazaar.Want x : o.items)
			{
				worth += AiBazaarBot.worth(x);
			}
			final long pct = ask > 0 ? Math.round((100.0 * worth) / ask) : 0;
			final StringBuilder takes = new StringBuilder();
			if (l.perUnit)
			{
				for (int i = 0; (i < o.qty.length) && (i < l.lines.size()); i++)
				{
					if (o.qty[i] > 0)
					{
						takes.append(takes.length() > 0 ? ", " : "").append(esc(AiBazaar.name(l.lines.get(i).itemId))).append(" x").append(AiBazaar.fmt(o.qty[i]));
					}
				}
			}
			sb.append("<table width=").append(w).append("><tr><td width=").append(w - btnW).append(">").append(esc(o.from)).append(" <font color=").append(GRAY).append(">(").append(o.bot ? "bot" : "player").append(")").append(takes.length() > 0 ? " for " + takes : "").append(" gives:</font><br1>").append(price(o.adena, o.items)).append("<br1><font color=").append(pct >= 95 ? GREEN : pct >= 85 ? "LEVEL" : RED).append(">worth ~").append(AiBazaar.fmt(worth)).append(" = ").append(pct).append("% of your price</font>").append(o.note.isEmpty() ? "" : " <font color=" + ORANGE + ">" + esc(o.note) + "</font>").append("</td>");
			if (mine)
			{
				sb.append("<td width=90>").append(button("Accept", "oacc " + o.id, 80, 21, SMALL)).append("</td><td width=90>").append(button("Decline", "odec " + o.id, 80, 21, SMALL)).append("</td>");
			}
			else
			{
				sb.append("<td width=100>").append(button("Take back", "odec " + o.id, 90, 21, SMALL)).append("</td>");
			}
			sb.append("</tr></table>");
			line(sb, w);
		}
	}

	// ---------------------------------------------------------------- the sell form

	private static void sellForm(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		final boolean wd = wide(p);
		final SellDraft d = SELLS.get(p.getObjectId());
		final String vars = sellVars(d);
		toolbar(sb, w, "New lot", button("Post the lot", "sf post" + vars, 150, 25, BIG), button("Save fields", "sf save" + vars, 110, 25, BIG), button("Cancel", "sf cancel", 90, 25, BIG));
		sb.append("<table width=").append(w).append("><tr><td height=20><font color=").append(GRAY).append(">What you sell, how and for what - adena, items or both. Type in a field and press any button: an empty field keeps the value shown before it.</font></td></tr></table>");
		line(sb, w);
		// The page must stay under the board's limit: a long lot or an open item field - the quick prices go, «+ item» moves into the line,
		// and while an item field is open the rest of the form waits below it.
		final boolean picking = d.field != -9;
		final boolean roomy = !picking;
		final int countW = wd ? 150 : 110;
		final int priceW = d.perUnit ? (wd ? 300 : 150) : 0;
		final int nameW = w - 44 - countW - priceW - 40;
		if (d.lines.size() > OPEN_ALL)
		{
			sb.append("<table width=").append(w).append("><tr><td height=20><font color=").append(GRAY).append(">").append(d.lines.size()).append(" items in the lot - ").append(picking ? "the others are hidden while you pick an item." : "Edit opens the fields of one of them.").append("</font></td></tr></table>");
		}
		for (int i = 0; i < d.lines.size(); i++)
		{
			final AiBazaar.Line x = d.lines.get(i);
			if (!d.expanded(i) && picking)
			{
				continue;
			}
			if (!d.expanded(i))
			{
				// A closed line: what and for how much, Edit, remove.
				final int pw = wd ? 330 : 200;
				sb.append("<table width=").append(w).append("><tr><td width=44 height=36>").append(img(x.itemId)).append("</td><td width=").append(w - 44 - 100 - pw - 120).append(">").append(itemName(x.itemId, x.enchant, false)).append("</td><td width=100>x").append(AiBazaar.fmt(x.count)).append("</td><td width=").append(pw).append(">").append(d.perUnit ? price(x.unitAdena, x.unitItems) + " <font color=" + GRAY + ">a piece</font>" : "<font color=" + GRAY + ">in the price for all</font>").append("</td><td width=80>").append(button("Edit", "sf open " + i + vars, 64, 21, SMALL)).append("</td><td width=40>").append(button("x", "sf rm " + i + vars, 30, 21, SMALL)).append("</td></tr></table>");
				line(sb, w);
				continue;
			}
			final long low = lowestAdena(x.itemId, p.getObjectId());
			sb.append("<table width=").append(w).append("><tr><td width=44 height=40>").append(img(x.itemId)).append("</td><td width=").append(nameW).append(">").append(itemName(x.itemId, x.enchant, false)).append(x.augment > 0 ? " <font color=00CCFF>(aug)</font>" : "").append("<br1><font color=").append(GRAY).append(">NPC buys ").append(AiBazaar.fmt(npcBuys(x.itemId))).append(" - lowest now ").append(low > 0 ? AiBazaar.fmt(low) : "-").append("</font></td>");
			sb.append("<td width=").append(countW).append(">");
			if (x.objectId > 0)
			{
				sb.append("count 1");
			}
			else
			{
				sb.append("count <font color=LEVEL>").append(AiBazaar.fmt(x.count)).append("</font><br1><edit var=\"c").append(i).append("\" width=80 height=17>");
			}
			sb.append("</td>");
			if (d.perUnit)
			{
				sb.append("<td width=").append(priceW).append(">a piece <font color=LEVEL>").append(AiBazaar.fmt(x.unitAdena)).append("</font>").append(wd ? " adena" : "").append("<br1><edit var=\"p").append(i).append("\" width=90 height=17></td>");
			}
			sb.append("<td width=40>").append(button("x", "sf rm " + i + vars, 30, 21, SMALL)).append("</td></tr></table>");
			if (d.perUnit && roomy)
			{
				// Quick prices and the items wanted for one piece.
				sb.append("<table width=").append(w).append("><tr><td width=44>&nbsp;</td><td width=90>").append(button("= NPC", "sf qp " + i + " npc" + vars, 80, 21, SMALL)).append("</td><td width=110>").append(button("lowest -1%", "sf qp " + i + " low" + vars, 100, 21, SMALL)).append("</td><td width=110>").append(button("fair price", "sf qp " + i + " fair" + vars, 100, 21, SMALL)).append("</td><td width=150>").append(x.unitItems.size() < AiBazaar.MAX_WANTS ? button("+ item for 1 piece", "sf want " + i + vars, 140, 21, SMALL) : "&nbsp;").append("</td>");
				if (wd)
				{
					sb.append("<td width=").append(w - 504).append("><font color=").append(GRAY).append(">price 0 + items = a trade</font></td>");
				}
				else
				{
					pad(sb, w - 504);
				}
				sb.append("</tr></table>");
			}
			for (int j = 0; j < x.unitItems.size(); j++)
			{
				wantRow(sb, w, x.unitItems.get(j), "w" + i + j, "e" + i + j, "sf wrm " + i + " " + j + vars, "for 1 piece");
			}
			line(sb, w);
		}
		if (!picking && (d.lines.size() < AiBazaar.MAX_LINES))
		{
			sb.append("<table width=").append(w).append("><tr><td width=260 height=26>").append(button("+ Add another of my items", "sf more" + vars, 240, 21, SMALL)).append("</td><td width=").append(w - 260).append("><font color=").append(GRAY).append(">").append(d.lines.size()).append(" / ").append(AiBazaar.MAX_LINES).append(" items in the lot</font></td></tr></table>");
		}
		// The item field opened by a button above.
		if (d.field == -2)
		{
			closable(sb, w, "Add one more of your items to this lot", "sf close" + vars);
			picker(p, sb, v.pick("more"), "more", Scope.MINE, "sf add ", "");
			return;
		}
		if (d.field >= -1)
		{
			closable(sb, w, d.field < 0 ? "Which item do you want for the lot?" : "Which item do you want for 1 piece of " + esc(AiBazaar.name(d.lines.get(Math.min(d.field, d.lines.size() - 1)).itemId)) + "?", "sf close" + vars);
			picker(p, sb, v.pick("want"), "want", Scope.ALL, "sf wadd ", "");
			return;
		}
		// How it is sold.
		section(sb, w, "How it is sold", "");
		sb.append("<table width=").append(w).append("><tr><td width=210 height=26>").append(button("Per piece - any amount", "sf unit 1" + vars, 200, 23, d.perUnit ? SMALL_ON : SMALL)).append("</td><td width=190>").append(button("Only all together", "sf unit 0" + vars, 180, 23, d.perUnit ? SMALL : SMALL_ON)).append("</td><td width=").append(w - 400).append("><font color=").append(GRAY).append(">").append(d.perUnit ? "every item its own price for 1 piece - adena and / or items" : "the whole lot for one price - adena and / or up to " + AiBazaar.MAX_WANTS + " items").append("</font></td></tr></table>");
		if (!d.perUnit)
		{
			sb.append("<table width=").append(w).append("><tr><td width=180 height=28>Price for all, adena:</td><td width=200><font color=LEVEL>").append(AiBazaar.fmt(d.adena)).append("</font>&nbsp;<edit var=\"a\" width=100 height=17></td><td width=").append(w - 380).append("><font color=").append(GRAY).append(">0 = no adena, only items</font></td></tr></table>");
			for (int j = 0; j < d.wants.size(); j++)
			{
				wantRow(sb, w, d.wants.get(j), "wc" + j, "we" + j, "sf wrm -1 " + j + vars, "for all");
			}
			if (d.wants.size() < AiBazaar.MAX_WANTS)
			{
				sb.append("<table width=").append(w).append("><tr><td width=200 height=26>").append(button("+ Want an item", "sf want -1" + vars, 180, 21, SMALL)).append("</td><td width=").append(w - 200).append("><font color=").append(GRAY).append(">several items for several items - up to ").append(AiBazaar.MAX_WANTS).append(" in the price</font></td></tr></table>");
			}
		}
		// Buyers waiting.
		final List<String> now = new ArrayList<>();
		for (AiBazaar.Lot l : AiBazaar.lots())
		{
			if ((l.kind != AiBazaar.Kind.BUY) || !l.perUnit || (l.ownerId == p.getObjectId()) || !l.visibleTo(p.getName()))
			{
				continue;
			}
			for (int i = 0; i < l.lines.size(); i++)
			{
				final AiBazaar.Line x = l.lines.get(i);
				for (AiBazaar.Line mineLine : d.lines)
				{
					if ((mineLine.itemId == x.itemId) && (mineLine.enchant >= x.enchant) && (now.size() < 3) && AiBazaar.offered(l))
					{
						now.add(esc(l.owner) + " wants " + esc(AiBazaar.name(x.itemId)) + " x" + AiBazaar.fmt(x.count) + " for <font color=" + GREEN + ">" + AiBazaar.fmt(x.unitAdena) + "</font> a piece|" + l.id + " " + i);
					}
				}
			}
		}
		if (!now.isEmpty() && (sb.length() < (BUDGET - 2500)))
		{
			section(sb, w, "Sell right now - buyers are waiting", "one piece to him at once, without a lot");
			for (String s : now)
			{
				final int bar = s.lastIndexOf('|');
				sb.append("<table width=").append(w).append("><tr><td width=").append(w - 140).append(" height=26>").append(s, 0, bar).append("</td><td width=140>").append(button("Sell to him", "fill " + s.substring(bar + 1) + " 1", 120, 21, SMALL)).append("</td></tr></table>");
			}
		}
		if (sb.length() < (BUDGET - 800))
		{
			sb.append("<br1>");
			line(sb, w);
			sb.append("<table width=").append(w).append("><tr><td width=170 height=34>").append(button("Post the lot", "sf post" + vars, 150, 27, BIG)).append("</td><td width=").append(w - 170).append("><font color=").append(GRAY).append(">48 h - the items stay with you until somebody takes the lot - offline lots are sold too</font></td></tr></table>");
		}
	}

	/** A page title with its buttons on the right (a form's Post / Cancel stay at the top - never cut off by the page limit). */
	private static void toolbar(StringBuilder sb, int w, String title, String... b)
	{
		final int bw = b.length * 130;
		sb.append("<table width=").append(w).append("><tr><td width=").append(w - bw).append(" height=30><font color=LEVEL>").append(title).append("</font></td>");
		for (String x : b)
		{
			sb.append("<td width=130 align=right>").append(x).append("</td>");
		}
		sb.append("</tr></table>");
	}

	/** A section title with a Close button (an item field opened inside a form). */
	private static void closable(StringBuilder sb, int w, String title, String closeCmd)
	{
		sb.append("<br1>");
		sb.append("<table width=").append(w).append("><tr><td width=").append(w - 110).append(" height=24><font color=LEVEL>").append(title).append("</font></td><td width=110 align=right>").append(button("Close", closeCmd, 90, 21, SMALL)).append("</td></tr></table>");
		line(sb, w);
	}

	/** A wanted item of a price: icon, name, count field, the min enchant field (gear), remove. */
	private static void wantRow(StringBuilder sb, int w, AiBazaar.Want x, String countVar, String enchVar, String rm, String hint)
	{
		final boolean gear = gear(x.itemId());
		sb.append("<table width=").append(w).append("><tr><td width=44>&nbsp;</td><td width=40 height=36>").append(img(x.itemId())).append("</td><td width=").append(w - 44 - 40 - 160 - (gear ? 130 : 0) - 40).append("><font color=").append(ORANGE).append(">wants</font> ").append(itemName(x.itemId(), 0, false)).append(" <font color=").append(GRAY).append(">").append(hint).append("</font></td>");
		sb.append("<td width=160>x <font color=LEVEL>").append(AiBazaar.fmt(x.count())).append("</font> <edit var=\"").append(countVar).append("\" width=60 height=17></td>");
		if (gear)
		{
			sb.append("<td width=130>min +<font color=LEVEL>").append(x.minEnchant()).append("</font> <edit var=\"").append(enchVar).append("\" width=30 height=17></td>");
		}
		sb.append("<td width=40>").append(button("x", rm, 30, 21, SMALL)).append("</td></tr></table>");
	}

	/** The fields of the sell form for a button: {@code  | c0=$c0 p0=$p0 w00=$w00 ... a=$a wc0=$wc0 we0=$we0}. */
	private static String sellVars(SellDraft d)
	{
		final StringBuilder s = new StringBuilder(" |");
		for (int i = 0; i < d.lines.size(); i++)
		{
			if (!d.expanded(i))
			{
				continue;
			}
			final AiBazaar.Line x = d.lines.get(i);
			if (x.objectId <= 0)
			{
				s.append(" c").append(i).append("=$c").append(i);
			}
			if (d.perUnit)
			{
				s.append(" p").append(i).append("=$p").append(i);
				for (int j = 0; j < x.unitItems.size(); j++)
				{
					s.append(" w").append(i).append(j).append("=$w").append(i).append(j);
					if (gear(x.unitItems.get(j).itemId()))
					{
						s.append(" e").append(i).append(j).append("=$e").append(i).append(j);
					}
				}
			}
		}
		if (!d.perUnit)
		{
			s.append(" a=$a");
			for (int j = 0; j < d.wants.size(); j++)
			{
				s.append(" wc").append(j).append("=$wc").append(j);
				if (gear(d.wants.get(j).itemId()))
				{
					s.append(" we").append(j).append("=$we").append(j);
				}
			}
		}
		return s.toString();
	}

	// ---------------------------------------------------------------- the request form

	private static void wtbForm(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		final WtbDraft d = WTBS.get(p.getObjectId());
		final ItemTemplate t = ItemData.getInstance().getTemplate(d.itemId);
		final long low = lowestAdena(d.itemId, p.getObjectId());
		final StringBuilder vs = new StringBuilder(" | n=$n");
		if (!d.payItems)
		{
			vs.append(" pr=$pr");
		}
		for (int j = 0; j < d.give.size(); j++)
		{
			if (d.give.get(j).objectId <= 0)
			{
				vs.append(" g").append(j).append("=$g").append(j);
			}
		}
		final String vars = vs.toString();
		toolbar(sb, w, "New request (WTB)", button("Post the request", "wf post" + vars, 150, 25, BIG), button("Cancel", "wf cancel", 90, 25, BIG));
		sb.append("<table width=").append(w).append("><tr><td height=20><font color=").append(GRAY).append(">Type in a field and press any button: an empty field keeps the value shown before it. 48 h - bots that have it come to it.</font></td></tr></table>");
		line(sb, w);
		sb.append("<table width=").append(w).append("><tr><td width=44 height=40>").append(img(d.itemId)).append("</td><td width=").append(w - 44 - 120).append(">").append(itemName(d.itemId, 0, false)).append("&nbsp;&nbsp;<font color=").append(GRAY).append(">").append(kindWords(d.itemId)).append("</font><br1><font color=").append(GRAY).append(">NPC shop ").append(t == null ? "-" : AiBazaar.fmt(t.getReferencePrice())).append(" - lowest on the market ").append(low > 0 ? AiBazaar.fmt(low) : "- nobody sells").append("</font></td><td width=120>").append(button("Change", "tab wtb", 100, 21, SMALL)).append("</td></tr></table>");
		line(sb, w);
		sb.append("<table width=").append(w).append("><tr><td width=170 height=28>How many:</td><td width=").append(w - 170).append("><font color=LEVEL>").append(AiBazaar.fmt(d.count)).append("</font>&nbsp;<edit var=\"n\" width=80 height=17></td></tr></table>");
		if ((t instanceof Weapon) || (t instanceof Armor))
		{
			sb.append("<table width=").append(w).append("><tr><td width=170 height=28>Min. enchant:</td>");
			for (int e = 0; e <= 6; e++)
			{
				sb.append("<td width=50>").append(button(e == 0 ? "any" : "+" + e, "wf ench " + e + vars, 44, 21, d.minEnchant == e ? SMALL_ON : SMALL)).append("</td>");
			}
			sb.append("<td width=").append(w - 170 - 350).append(">&nbsp;</td></tr></table>");
		}
		sb.append("<table width=").append(w).append("><tr><td width=170 height=28>I pay with:</td><td width=110>").append(button("Adena", "wf pay 0" + vars, 100, 21, d.payItems ? SMALL : SMALL_ON)).append("</td><td width=180>").append(button("My items (trade)", "wf pay 1" + vars, 170, 21, d.payItems ? SMALL_ON : SMALL)).append("</td><td width=").append(w - 460).append("><font color=").append(GRAY).append(">items: a trade lot - \"I give these for it\"</font></td></tr></table>");
		if (!d.payItems)
		{
			sb.append("<table width=").append(w).append("><tr><td width=170 height=28>I pay a piece:</td><td width=220><font color=LEVEL>").append(AiBazaar.fmt(d.price)).append("</font> adena&nbsp;<edit var=\"pr\" width=90 height=17></td><td width=130>").append(button("= lowest seller", "wf qp low" + vars, 120, 21, SMALL)).append("</td><td width=90>").append(button("-10%", "wf qp m10" + vars, 80, 21, SMALL)).append("</td>");
			pad(sb, w - 610);
			sb.append("</tr></table><table width=").append(w).append("><tr><td width=170>&nbsp;</td><td width=").append(w - 170).append(" height=20><font color=").append(GRAY).append(">at most ").append(AiBazaar.fmt(d.price * d.count)).append(" adena in all - paid from the bag, then the warehouse, only when a seller comes</font></td></tr></table>");
			if ((low > 0) && (low <= d.price))
			{
				sb.append("<table width=").append(w).append("><tr><td width=").append(w - 180).append(" height=26><font color=").append(GREEN).append(">There is a lot for ").append(AiBazaar.fmt(low)).append(" already - not dearer than your price.</font></td><td width=180>").append(button("Open the sellers", "item " + d.itemId, 160, 21, SMALL)).append("</td></tr></table>");
			}
		}
		else
		{
			section(sb, w, "I give", "your items for it (the warehouse ones too)");
			if (d.give.isEmpty())
			{
				empty(sb, w, "Nothing yet - + My item.");
			}
			for (int j = 0; j < d.give.size(); j++)
			{
				final AiBazaar.Line x = d.give.get(j);
				sb.append("<table width=").append(w).append("><tr><td width=44 height=36>").append(img(x.itemId)).append("</td><td width=").append(w - 44 - 200 - 40).append(">").append(itemName(x.itemId, x.enchant, false)).append("</td><td width=200>").append(x.objectId > 0 ? "1" : "x <font color=LEVEL>" + AiBazaar.fmt(x.count) + "</font> <edit var=\"g" + j + "\" width=70 height=17>").append("</td><td width=40>").append(button("x", "wf grm " + j + vars, 30, 21, SMALL)).append("</td></tr></table>");
				line(sb, w);
			}
			if (d.picking)
			{
				closable(sb, w, "Which of your items do you give?", "wf close" + vars);
				picker(p, sb, v.pick("give"), "give", Scope.MINE, "wf gadd ", "");
			}
			else if (d.give.size() < AiBazaar.MAX_LINES)
			{
				sb.append("<table width=").append(w).append("><tr><td height=26>").append(button("+ My item", "wf give" + vars, 140, 21, SMALL)).append("</td></tr></table>");
			}
		}
	}

	// ---------------------------------------------------------------- my lots, history

	/** Core 16.11b: lots on one page of My lots (~1 100 characters a row, the page budget {@link #BUDGET}). */
	private static final int MINE_PER_PAGE = 7;

	private static void minePage(Player p, View v, StringBuilder sb)
	{
		final int w = width(p);
		final List<AiBazaar.Lot> mine = AiBazaar.lotsOf(p.getObjectId());
		title(sb, w, "My lots " + mine.size(), "offline lots are sold too - you get a message, or a list when you log in");
		line(sb, w);
		if (mine.isEmpty())
		{
			empty(sb, w, "No lots yet - Sell or Want to buy puts one up.");
			return;
		}
		final int actW = wide(p) ? 330 : 300;
		final int stateW = wide(p) ? 150 : 100;
		final int textW = w - 44 - stateW - actW;
		final int pages = ((mine.size() - 1) / MINE_PER_PAGE) + 1;
		v.minePage = Math.min(v.minePage, pages - 1);
		if (pages > 1)
		{
			sb.append("<table width=").append(w).append("><tr><td width=100>").append(v.minePage > 0 ? button("Prev", "minepg " + (v.minePage - 1), 80, 21, SMALL) : "&nbsp;").append("</td><td width=").append(w - 200).append(" align=center><font color=").append(GRAY).append(">page ").append(v.minePage + 1).append(" / ").append(pages).append("</font></td><td width=100 align=right>").append((v.minePage + 1) < pages ? button("Next", "minepg " + (v.minePage + 1), 80, 21, SMALL) : "&nbsp;").append("</td></tr></table>");
		}
		final int end = Math.min(mine.size(), (v.minePage + 1) * MINE_PER_PAGE);
		for (int n = v.minePage * MINE_PER_PAGE; n < end; n++)
		{
			final AiBazaar.Lot l = mine.get(n);
			final AiBazaar.Line x = l.lines.get(0);
			final boolean offered = AiBazaar.offered(l);
			final boolean trade = (l.kind == AiBazaar.Kind.SELL) && l.barter();
			final boolean repriceable = !trade && (!l.perUnit || (l.lines.size() == 1));
			if (!room(sb, 1100))
			{
				empty(sb, w, "+" + (end - n) + " more on this page - the page is full; Next or remove some.");
				break;
			}
			sb.append("<table width=").append(w).append("><tr><td width=44 height=40>").append(iconButton(x.itemId, "lot " + l.id)).append("</td><td width=").append(textW).append(">").append(l.kind == AiBazaar.Kind.BUY ? "<font color=" + ORANGE + ">WTB</font>" : trade ? "<font color=" + ORANGE + ">TRADE</font>" : "<font color=" + GREEN + ">SELL</font>").append(" #").append(l.id).append(" ").append(itemName(x.itemId, x.enchant, l.kind == AiBazaar.Kind.BUY)).append(x.count > 1 ? " x" + AiBazaar.fmt(x.count) : "").append(l.lines.size() > 1 ? " <font color=" + GRAY + ">+" + (l.lines.size() - 1) + " more</font>" : "").append("<br1>").append(priceHtml(l, x)).append("</td>");
			final int nOffers = AiBazaar.offersFor(l.id).size(); // Core 16.11d
			sb.append("<td width=").append(stateW).append(">").append(offered ? "<font color=" + GREEN + ">offered</font>" : "<font color=" + RED + ">not offered</font>").append("<br1>").append(nOffers > 0 ? "<font color=" + ORANGE + ">" + nOffers + " offer" + (nOffers > 1 ? "s" : "") + "</font>" : "<font color=" + GRAY + ">" + l.hours() + " h left</font>").append("</td>");
			if (repriceable)
			{
				sb.append("<td width=84><edit var=\"np").append(n).append("\" width=76 height=17></td><td width=70>").append(button("Price", "price " + l.id + " $np" + n, 64, 21, SMALL)).append("</td>");
			}
			else
			{
				sb.append("<td width=154><font color=").append(GRAY).append(">").append(trade ? "trade - fixed" : "&nbsp;").append("</font></td>");
			}
			sb.append("<td width=").append(actW - 154 - 84).append(">").append(button("Open", "lot " + l.id, 64, 21, SMALL)).append("</td><td width=84>").append(button("Remove", "del " + l.id, 74, 21, SMALL)).append("</td></tr></table>");
			line(sb, w);
		}
		sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">not offered = the goods (or the adena of a request) are not with you now; Price - a new adena price a piece (one item) or for all; offers - Open the lot.</font></td></tr></table>");
	}

	private static void histPage(Player p, StringBuilder sb)
	{
		final int w = width(p);
		title(sb, w, "History", "your deals on the market");
		line(sb, w);
		final List<AiBazaar.Hist> h = AiBazaar.history(p.getObjectId());
		if (h.isEmpty())
		{
			empty(sb, w, "No deals yet.");
			return;
		}
		final java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd.MM HH:mm");
		for (int i = 0; i < Math.min(20, h.size()); i++)
		{
			sb.append("<table width=").append(w).append("><tr><td width=90 height=22><font color=").append(GRAY).append(">").append(f.format(new java.util.Date(h.get(i).time()))).append("</font></td><td width=").append(w - 90).append(">").append(esc(h.get(i).text())).append("</td></tr></table>");
			line(sb, w);
		}
	}

	// ================================================================ small things

	private static String button(String text, String cmd, int width, int height, String style)
	{
		return "<button value=\"" + text + "\" action=\"bypass _bbsmarket " + cmd + "\" width=" + width + " height=" + height + style + ">";
	}

	private static String img(int itemId)
	{
		return "<img src=\"" + AiBazaar.icon(itemId) + "\" width=32 height=32>";
	}

	private static String iconButton(int itemId, String cmd)
	{
		final String icon = AiBazaar.icon(itemId);
		return "<button value=\" \" action=\"bypass _bbsmarket " + cmd + "\" width=32 height=32 back=\"" + icon + "\" fore=\"" + icon + "\">";
	}

	private static String esc(String s)
	{
		return s == null ? "" : s.replace("<", "&lt;").replace(">", "&gt;");
	}

	/** NPC buys at half the reference price. */
	static long npcBuys(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return t == null ? 0 : Math.max(1, t.getReferencePrice() / 2);
	}

	/** The words from {@code i} on, joined without spaces (a number typed as «1 500»). */
	private static String rest(String[] w, int i)
	{
		final StringBuilder s = new StringBuilder();
		for (int j = i; j < w.length; j++)
		{
			s.append(w[j]);
		}
		return s.toString();
	}

	private static String arg(String[] w, int i, String def)
	{
		return i < w.length ? w[i] : def;
	}

	private static int num(String[] w, int i, int def)
	{
		try
		{
			return i < w.length ? Integer.parseInt(w[i].replaceAll("[^0-9-]", "")) : def;
		}
		catch (Exception e)
		{
			return def;
		}
	}

	/** {@code k=v k=v} of a form; an empty value or a field the client did not fill ({@code $x}) is left out. */
	static Map<String, Long> fields(String vars)
	{
		final Map<String, Long> out = new HashMap<>();
		if (vars == null)
		{
			return out;
		}
		// A value typed with spaces ("1 500 000") comes as several words: a word without "=" belongs to the field before it.
		final Map<String, StringBuilder> raw = new java.util.LinkedHashMap<>();
		String last = null;
		for (String kv : vars.trim().split("\\s+"))
		{
			final int eq = kv.indexOf('=');
			if (eq > 0)
			{
				last = kv.substring(0, eq);
				raw.put(last, new StringBuilder(kv.substring(eq + 1)));
			}
			else if ((last != null) && !kv.isEmpty())
			{
				raw.get(last).append(kv);
			}
		}
		for (Map.Entry<String, StringBuilder> e : raw.entrySet())
		{
			final String val = e.getValue().toString();
			if (val.isEmpty() || val.startsWith("$"))
			{
				continue;
			}
			final long v = amount(val, -1);
			if (v >= 0)
			{
				out.put(e.getKey(), v);
			}
		}
		return out;
	}

	/** A count / price as typed: 15000, 15k, 1.5kk, 1 500. */
	static long amount(String s, long def)
	{
		if (s == null)
		{
			return def;
		}
		final String t = s.trim().toLowerCase(Locale.ROOT).replace(" ", "").replace(',', '.');
		if (t.isEmpty() || t.startsWith("$"))
		{
			return def;
		}
		try
		{
			double mult = 1;
			String n = t;
			if (n.endsWith("kk") || n.endsWith("кк"))
			{
				mult = 1_000_000;
				n = n.substring(0, n.length() - 2);
			}
			else if (n.endsWith("k") || n.endsWith("к"))
			{
				mult = 1000;
				n = n.substring(0, n.length() - 1);
			}
			final double v = Double.parseDouble(n) * mult;
			return (v < 0) || (v > 2_000_000_000L) ? def : (long) v;
		}
		catch (Exception e)
		{
			return def;
		}
	}
}
