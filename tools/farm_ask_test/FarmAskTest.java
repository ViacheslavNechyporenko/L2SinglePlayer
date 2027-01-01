package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * F2 harness (owner quiz 14.12: an outgrown item - a paid request to a bot of a fitting level, with a haggle - AiFarmAsk).
 * <ol>
 * <li>The choice of the executor (AiFarmAsk.canServe): the verdict MOBS fits, QUEST does not; busy with a session, holding a request, in a party, a lab
 * bot, a serving companion, not free, its own goal uses the item - not; MOBS before QUEST.</li>
 * <li>The lot (AiFarmAsk.askable): a bot's per-unit WTB lot of the item without barter; a live player's lot, a SELL lot, a whole-lot order, a
 * barter, another item - not; a gone lot - not.</li>
 * <li>The haggle: the price a piece rounded up from the batch price, the floor of AiBazaarBot.fill (value x MIN_SELL) - under it refused.</li>
 * <li>The book on its own clock: one executor a request, one request an executor, the pin, the orders for AiFarm, the term of 6 h (the pin
 * goes, the executor is free and does not take it again), a delivery starts the term anew, a gone lot ends the orders.</li>
 * <li>The example of the task on the real KB: 1941 Brigandine Temper - a fighter of Lv 50 gets ASK, a bot of Lv 40 MOBS.</li>
 * <li>By the text of the sources: the hooks in AiBazaarBot and AiFarm, AiFarmAsk imports no core beyond Player; spoiled copies are caught.</li>
 * </ol>
 */
public class FarmAskTest
{
	static int ok;
	static int bad;

	static void check(boolean cond, String what)
	{
		if (cond)
		{
			ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("  FAIL " + what);
		}
	}

	// ---------------------------------------------------------------- 1. the executor

	static AiFarmAsk.Candidate cand(boolean free, boolean party, boolean lab, boolean serving, boolean session, boolean holds, boolean wants, AiFarm.Verdict v)
	{
		return new AiFarmAsk.Candidate(free, party, lab, serving, session, holds, wants, v);
	}

	static void executor()
	{
		System.out.println("A the choice of the executor");
		check(AiFarmAsk.canServe(cand(true, false, false, false, false, false, false, AiFarm.Verdict.MOBS)), "a free bot with the verdict MOBS takes the request");
		check(!AiFarmAsk.canServe(cand(true, false, false, false, false, false, false, AiFarm.Verdict.QUEST)), "a free bot with the verdict QUEST does not take the request (no session farms a quest)");
		for (AiFarm.Verdict v : new AiFarm.Verdict[]
		{
			AiFarm.Verdict.ASK,
			AiFarm.Verdict.WAIT,
			AiFarm.Verdict.MARKET,
			null
		})
		{
			check(!AiFarmAsk.canServe(cand(true, false, false, false, false, false, false, v)), "the verdict " + v + ": no");
		}
		check(!AiFarmAsk.canServe(cand(false, false, false, false, false, false, false, AiFarm.Verdict.MOBS)), "not free (AiMarket.free: a deal, a trip, a step, a fight): no");
		check(!AiFarmAsk.canServe(cand(true, true, false, false, false, false, false, AiFarm.Verdict.MOBS)), "in a party: no");
		check(!AiFarmAsk.canServe(cand(true, false, true, false, false, false, false, AiFarm.Verdict.MOBS)), "a lab bot: no");
		check(!AiFarmAsk.canServe(cand(true, false, false, true, false, false, false, AiFarm.Verdict.MOBS)), "a serving companion: no");
		check(!AiFarmAsk.canServe(cand(true, false, false, false, true, false, false, AiFarm.Verdict.MOBS)), "its own farm session runs: no");
		check(!AiFarmAsk.canServe(cand(true, false, false, false, false, true, false, AiFarm.Verdict.MOBS)), "it holds a request already: no");
		check(!AiFarmAsk.canServe(cand(true, false, false, false, false, false, true, AiFarm.Verdict.MOBS)), "its own goal uses the item (fill would not sell it): no");
		check(AiFarmAsk.rank(AiFarm.Verdict.MOBS) < AiFarmAsk.rank(AiFarm.Verdict.QUEST), "MOBS before QUEST");
	}

	// ---------------------------------------------------------------- 2. the lot

	static AiBazaar.Lot lot(int id, AiBazaar.Kind kind, boolean bot, boolean perUnit, int... itemCount)
	{
		final AiBazaar.Lot l = new AiBazaar.Lot(id, kind, 100 + id, "Owner" + id, bot, perUnit, 1L, Long.MAX_VALUE);
		for (int i = 0; (i + 1) < itemCount.length; i += 2)
		{
			final AiBazaar.Line line = new AiBazaar.Line(itemCount[i], itemCount[i + 1], 0, 0, 0);
			line.unitAdena = 1000;
			l.lines.add(line);
		}
		return l;
	}

	static void lots()
	{
		System.out.println("B the lot of a request");
		check(AiFarmAsk.askable(lot(1, AiBazaar.Kind.BUY, true, true, 1941, 7), 1941), "a bot's per-unit WTB lot of 1941: a request may sit on it");
		check(AiFarmAsk.askable(lot(2, AiBazaar.Kind.BUY, true, true, 1941, 7, 1458, 90), 1941), "a lot of two lines with 1941: askable (the customer splits it)");
		check(!AiFarmAsk.askable(lot(3, AiBazaar.Kind.BUY, false, true, 1941, 7), 1941), "a live player's lot: never a request");
		check(!AiFarmAsk.askable(lot(4, AiBazaar.Kind.SELL, true, true, 1941, 7), 1941), "a SELL lot: no");
		check(!AiFarmAsk.askable(lot(5, AiBazaar.Kind.BUY, true, false, 1941, 7), 1941), "a whole-lot order (not per unit): no");
		check(!AiFarmAsk.askable(lot(6, AiBazaar.Kind.BUY, true, true, 1458, 90), 1941), "a lot of another item: no");
		final AiBazaar.Lot barter = lot(7, AiBazaar.Kind.BUY, true, true, 1941, 7);
		barter.lines.get(0).unitItems.add(new AiBazaar.Want(1458, 1, 0));
		check(!AiFarmAsk.askable(barter, 1941), "a barter line: no");
		check(!AiFarmAsk.askable(null, 1941), "a gone lot: no");
		check((AiFarmAsk.lineOf(lot(8, AiBazaar.Kind.BUY, true, true, 1458, 90, 1941, 7), 1941) != null) && (AiFarmAsk.lineOf(lot(8, AiBazaar.Kind.BUY, true, true, 1458, 90, 1941, 7), 1941).count == 7), "the line of the item: 7 asked");
	}

	// ---------------------------------------------------------------- 3. the haggle

	static void haggle()
	{
		System.out.println("C the haggle");
		check(AiBazaarBot.MIN_SELL == 0.8, "the floor of fill: value x 0.8");
		check(AiFarmAsk.dealUnit(7000, 7) == 1000, "7 000 for 7: 1 000 a piece");
		check(AiFarmAsk.dealUnit(7001, 7) == 1001, "7 001 for 7: rounded up - 1 001 (the executor never gets less than the batch)");
		check(AiFarmAsk.dealUnit(100, 0) == 0, "no count: 0");
		final long value = 1000;
		final int count = 7;
		final long bid = Math.round(value * 0.8) * count;
		final long ask = Math.round(value * 1.4) * count;
		final long mid = AiFarmAsk.dealUnit((bid + ask) / 2, count);
		check((mid >= (bid / count)) && (mid <= (ask / count)), "the middle of the sides (bid 800, ask 1 400) is between them: " + mid);
		check(AiFarmAsk.takes(800, value), "800 a piece of a 1 000 item: taken (the floor itself)");
		check(!AiFarmAsk.takes(799, value), "799 a piece of a 1 000 item: refused (fill would never sell under the floor)");
		check(AiFarmAsk.takes(1600, value), "1 600 a piece (the buyer's limit 1.6): taken");
		check(!AiFarmAsk.takes(500, 0), "an item without value: refused");
		check(!AiFarmAsk.takes(0, value), "no price: refused");
	}

	// ---------------------------------------------------------------- 4. the book on its own clock

	static void book()
	{
		System.out.println("D the book on its own clock");
		final long h = 3_600_000L;
		final long t0 = 1_000_000_000L;
		check(AiFarmAsk.ASK_TERM_MS == (6 * h), "the term: 6 h");
		final AiFarmAsk.Book b = new AiFarmAsk.Book();
		final AiFarmAsk.Ask a = b.mark("Warrior", 1941, 11, 1100, t0);
		check(a != null, "the customer marks its request");
		check(b.mark("warrior", 1941, 12, 1100, t0) == null, "one request an item and customer (any case of the name)");
		final AiFarmAsk.Ask a2 = b.mark("Warrior", 2186, 13, 5000, t0 + 1);
		check(a2 != null, "a second item: a second request");
		check(b.mark("Warrior", 1458, 14, 50, t0 + 2) == null, "at most " + AiFarmAsk.ASKS_PER_BOT + " requests a customer");
		check(b.open("Warrior").isEmpty(), "the customer does not see its own requests as open");
		check(b.open("Spoiler").size() == 2, "another bot sees both open requests");
		check(b.open("Spoiler").get(0) == a, "the oldest first");
		check(!b.claim(a, "Warrior"), "the customer is not its own executor");
		check(b.claim(a, "Spoiler"), "Spoiler takes the request for the haggle");
		check(!b.claim(a, "Dwarf"), "one executor a request: Dwarf cannot take it too");
		check(!b.claim(a2, "Spoiler"), "one request an executor: Spoiler cannot take the second");
		check(!b.pinnedAway(11, "Dwarf"), "during the haggle the lot is not pinned yet");
		check(b.ordersOf("Spoiler", id -> 7).isEmpty(), "no orders for AiFarm before the deal");
		b.deal(a, 1300, 7, t0 + h);
		check(b.pinnedAway(11, "Dwarf"), "after the deal another bot's fill skips the lot");
		check(!b.pinnedAway(11, "spoiler"), "the executor sees its lot");
		check(!b.pinnedAway(13, "Dwarf"), "the other request (no executor) is common");
		check(b.ordersOf("Spoiler", id -> id == 11 ? 7 : 0).equals(Map.of(1941, 7)), "AiFarm gets the order: 1941 x7 (what the lot asks)");
		check(b.ordersOf("Spoiler", id -> 0).isEmpty(), "the lot gone (asks 0): no order");
		check(b.ordersOf("Dwarf", id -> 7).isEmpty(), "a bot without a request: no order");
		check(b.due(t0 + h + (6 * h) - 1).isEmpty(), "5 h 59 min after the deal: still the executor's");
		b.delivered(a, 4, t0 + h + (5 * h));
		check(a.left == 4, "a delivery of 3: the lot asks 4");
		check(b.due(t0 + h + (6 * h)).isEmpty(), "a delivery starts the term anew: 6 h after the deal it holds");
		check(b.due(t0 + h + (5 * h) + (6 * h)).equals(List.of(a)), "6 h after the last delivery: the term ran out");
		b.release(a, true);
		check(b.held("Spoiler") == null, "the executor is free");
		check(!b.pinnedAway(11, "Dwarf"), "the pin goes: the lot is common again");
		check(!b.open("Spoiler").contains(a) && b.open("Dwarf").contains(a), "the late executor does not take it again, another bot may");
		check(b.claim(a2, "Spoiler"), "the free executor may take another request");
		b.release(a2, false);
		check(b.open("Spoiler").contains(a2), "a release without a bar (the executor left the world): it may take it later");
		check(b.claim(a, "Dwarf"), "Dwarf takes the first request");
		b.release(a, true);
		check(!b.open("Dwarf").contains(a), "the price refused: Dwarf does not haggle for it again");
		b.remove(a);
		check((b.byLot(11) == null) && !b.pinnedAway(11, "Anyone"), "the request removed (the lot closed, the customer gone, not needed)");
		check(b.asksOf("Warrior").size() == 1, "the customer keeps the other request");
		check(b.mark("Warrior", 1458, 14, 50, t0 + 3) != null, "a free place: a new request");
	}

	// ---------------------------------------------------------------- 5. the example on the real KB

	static Predicate<AiData.Zone> model(int level)
	{
		return z -> (z.lvlMin() <= (level + 4)) && (AiData.dungeonOf(z.id()) == null);
	}

	static void example()
	{
		System.out.println("E the example: 1941 Brigandine Temper");
		final AiFarm.Verdict customer = AiFarm.verdict(1941, 50, false, 52, model(50), id -> false, id -> false).verdict();
		check(customer == AiFarm.Verdict.ASK, "a fighter of Lv 50 without Spoil: ASK (" + customer + ")");
		final AiFarm.Verdict spoiler = AiFarm.verdict(1941, 40, true, 42, model(40), id -> false, id -> false).verdict();
		check(spoiler == AiFarm.Verdict.MOBS, "a spoiler of Lv 40: MOBS (" + spoiler + ")");
		check(AiFarmAsk.canServe(cand(true, false, false, false, false, false, false, spoiler)), "the spoiler of Lv 40 may take the request");
		final AiFarm.Verdict old = AiFarm.verdict(1941, 55, true, 57, model(55), id -> false, id -> false).verdict();
		check(!AiFarmAsk.canServe(cand(true, false, false, false, false, false, false, old)), "a spoiler of Lv 55 (outgrown too, " + old + "): no");
		check(AiFarm.judge("nobody-ever", 1941) == null, "AiFarm.judge without a hunt tick: null (no executor)");
		check(!AiFarm.inSession("nobody-ever"), "AiFarm.inSession of an unknown bot: false");
	}

	// ---------------------------------------------------------------- 6. the text of the sources

	static Map<String, String> sources(Path root) throws Exception
	{
		final Map<String, String> out = new LinkedHashMap<>();
		for (String f : List.of("AiFarmAsk.java", "AiFarm.java", "AiBazaarBot.java"))
		{
			out.put(f, Files.readString(root.resolve("src").resolve("aibots").resolve(f), StandardCharsets.UTF_8).replace("\r\n", "\n"));
		}
		return out;
	}

	static String body(String text, String signature)
	{
		final int at = text == null ? -1 : text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final int open = text.indexOf('{', at);
		int depth = 0;
		for (int i = open; (open >= 0) && (i < text.length()); i++)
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

	static String code(String text)
	{
		return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
	}

	static String calls(String text, String cls, Set<String> allowed)
	{
		final Matcher m = Pattern.compile("\\b" + cls + "\\.([A-Za-z_]+)").matcher(code(text));
		int used = 0;
		while (m.find())
		{
			used++;
			if (!allowed.contains(m.group(1)))
			{
				return "calls " + m.group();
			}
		}
		return used == 0 ? "no call" : "";
	}

	/** Rule -> "" (kept) or what is wrong. */
	static Map<String, String> textRules(Map<String, String> src)
	{
		final Map<String, String> r = new LinkedHashMap<>();
		final String ask = src.getOrDefault("AiFarmAsk.java", "");
		final String farm = src.getOrDefault("AiFarm.java", "");
		final String bazaar = src.getOrDefault("AiBazaarBot.java", "");
		final Matcher imp = Pattern.compile("(?m)^import\\s+(?!java\\.)(\\S+);").matcher(ask);
		String foreign = "";
		while (imp.find())
		{
			if (!imp.group(1).equals("org.l2jmobius.gameserver.entity.actor.Player"))
			{
				foreign = imp.group(1);
			}
		}
		r.put("AiFarmAsk imports no core beyond Player", ask.isEmpty() ? "no file" : foreign);
		final Matcher core = Pattern.compile("\\b(World|ThreadPool|Npc|Monster|Creature|Spawn|NpcData|ItemData|Rnd|GeoEngine|ItemContainer|Inventory|PcInventory|ChatType)\\b").matcher(code(ask));
		r.put("AiFarmAsk names no other core class", core.find() ? "names " + core.group() : "");
		final Matcher playerCall = Pattern.compile("(?<![.\\w])(p|cp|customer)\\.([A-Za-z]+)\\(").matcher(code(ask));
		String badCall = "";
		while (playerCall.find())
		{
			if (!Set.of("getObjectId", "getName", "isInParty", "getParty").contains(playerCall.group(2)))
			{
				badCall = playerCall.group();
			}
		}
		r.put("AiFarmAsk calls only Player getters (object id, name, party)", badCall);
		r.put("AiFarmAsk moves nothing itself: no AiSocial, no transfer", !code(ask).contains("AiSocial.") && !code(ask).contains("transferItem") && !code(ask).contains("AiBazaar.take") ? "" : "a way of its own");
		r.put("AiFarmAsk has no TODO and stays under 800 lines", !ask.contains("TODO") && (ask.split("\n").length < 800) ? "" : "TODO or too long");
		r.put("AiFarmAsk: ASK_TERM_MS 6 h", ask.contains("static final long ASK_TERM_MS = 6 * 60 * 60_000L;") ? "" : "not 6 h");
		r.put("AiFarmAsk: no file (memory only)", !code(ask).matches("(?s).*\\b(Files|FileWriter|FileOutputStream|Path)\\b.*") ? "" : "a file");
		final String tick = body(ask, "static void marketTick(AiBot bot, Player p, AiBrain.Wish wish, long budget, IntToLongFunction orderUnit)");
		r.put("marketTick: a lab bot and a serving companion take no part", tick.contains("AiCraftLab.isLab(name) || AiQuestLab.is(name) || AiCompanion.serving(bot)") ? "" : "a check is missing");
		final String exec = body(ask, "private static void executor(AiBot bot, Player p, AiBrain.Wish wish, long now)");
		r.put("executor: a lab / companion customer is skipped", exec.contains("AiCraftLab.isLab(a.customer) || AiQuestLab.is(a.customer) || AiCompanion.serving(a.customer)") ? "" : "a check is missing");
		r.put("executor: AiMarket.free, the party, the session, its own goal, the verdict by AiFarm.judge", exec.contains("AiMarket.free(bot, true)") && exec.contains("final boolean party = p.isInParty() && (AiGroup.humanIn(p.getParty()) != null);") && exec.contains("if (holds || !free || party || inSession)") && exec.contains("AiFarm.inSession(name)") && exec.contains("wish.items().contains(a.item)") && exec.contains("AiFarm.judge(name, a.item)") && exec.contains("canServe(") ? "" : "a condition is missing");
		final String deal = body(ask, "private static void deal(AiBot bot, Ask a, long now)");
		r.put("deal: AiMarket.haggle, the floor, AiBazaar.reprice", deal.contains("AiMarket.haggle(customer, new AiMarket.Offer(bot, goods, value * count, 0))") && deal.contains("takes(unit, value)") && deal.contains("AiBazaar.reprice(cp, a.lotId, unit)") ? "" : "not so");
		r.put("askable: only a bot's lot", body(ask, "static boolean askable(AiBazaar.Lot lot, int itemId)").contains("lot.bot") ? "" : "a player's lot passes");
		final String fill = body(bazaar, "private void fill(Player p, AiBrain.Wish wish)");
		r.put("fill: a lot pinned to another bot is skipped", fill.contains("|| AiFarmAsk.pinnedAway(lot.id, p.getName()))") ? "" : "no skip");
		final int okAt = fill.indexOf("if (r.ok())");
		final int filled = fill.indexOf("AiFarmAsk.onFilled(lot.id, p.getName(), q);");
		r.put("fill: a delivery is told to AiFarmAsk after a done deal", (okAt >= 0) && (filled > okAt) ? "" : "not so");
		r.put("fill: the executor's surplus is sold (only its own goal's items are held back)", fill.contains("wish.items().contains(l.itemId) ? 0 : surplus.getOrDefault(l.itemId, 0)") ? "" : "changed");
		final String btick = body(bazaar, "void tick(Player p)");
		final int ord = btick.indexOf("order(p, wish);");
		final int hook = btick.indexOf("AiFarmAsk.marketTick(_bot, p, wish, budget(p), this::orderUnit);");
		r.put("AiBazaarBot.tick: AiFarmAsk after the orders", (ord >= 0) && (hook > ord) ? "" : "not so");
		r.put("order: the price a piece by orderUnit (one rule with the requests)", body(bazaar, "private void order(Player p, AiBrain.Wish wish)").contains("l.unitAdena = orderUnit(e.getKey());") ? "" : "two rules");
		r.put("AiBazaarBot only calls AiFarmAsk (marketTick, pinnedAway, onFilled)", calls(bazaar, "AiFarmAsk", Set.of("marketTick", "pinnedAway", "onFilled")));
		final String look = body(farm, "private static Target look(Facts f, State st, String name, boolean ordersOnly)");
		r.put("AiFarm.look: the request's item among the candidates", look.contains("final Map<Integer, Integer> orders = AiFarmAsk.ordersOf(name);") ? "" : "no orders");
		r.put("AiFarm.look: the request's item collected by what the lot asks", look.contains("new Session(item, itemName, zone, fixed, f.now(), f.bag().applyAsInt(item), asked)") ? "" : "not so");
		r.put("AiFarm.tick keeps the facts for judge", body(farm, "static Target tick(Facts f, boolean ordersOnly)").contains("st.facts = f;") ? "" : "no facts");
		r.put("AiFarm only calls AiFarmAsk.ordersOf and giveBack (ADR-1006)", calls(farm, "AiFarmAsk", Set.of("ordersOf", "giveBack")));
		return r;
	}

	static void spoil(Map<String, String> src, String file, String from, String to, String rule)
	{
		final String text = src.getOrDefault(file, "");
		if (!text.contains(from))
		{
			check(false, "spoil " + file + ": the text to spoil is in the file (" + from + ")");
			return;
		}
		final Map<String, String> copy = new HashMap<>(src);
		copy.put(file, text.replace(from, to));
		final String caught = textRules(copy).entrySet().stream().filter(e -> e.getKey().startsWith(rule) && !e.getValue().isEmpty()).map(Map.Entry::getKey).findFirst().orElse(null);
		check(caught != null, "spoil " + file + " (" + to.trim() + ") is caught by: " + rule);
	}

	static void text(Path root) throws Exception
	{
		System.out.println("W the text of the sources");
		final Map<String, String> src = sources(root);
		for (Map.Entry<String, String> e : textRules(src).entrySet())
		{
			check(e.getValue().isEmpty(), "text: " + e.getKey() + (e.getValue().isEmpty() ? "" : " - " + e.getValue()));
		}
		System.out.println("X spoiled copies");
		spoil(src, "AiFarmAsk.java", "import java.util.ArrayList;", "import java.util.ArrayList;\nimport org.l2jmobius.gameserver.entity.World;", "AiFarmAsk imports no core");
		spoil(src, "AiFarmAsk.java", "final boolean holds = BOOK.held(name) != null;", "final boolean holds = BOOK.held(name) != null; p.getInventory();", "AiFarmAsk calls only Player getters");
		spoil(src, "AiFarmAsk.java", "AiCraftLab.isLab(name) || AiQuestLab.is(name) || AiCompanion.serving(bot)", "AiCraftLab.isLab(name) || AiCompanion.serving(bot)", "marketTick: a lab bot");
		spoil(src, "AiFarmAsk.java", "static final long ASK_TERM_MS = 6 * 60 * 60_000L;", "static final long ASK_TERM_MS = 2 * 60 * 60_000L;", "AiFarmAsk: ASK_TERM_MS 6 h");
		spoil(src, "AiFarmAsk.java", "(lot.kind == AiBazaar.Kind.BUY) && lot.perUnit && lot.bot &&", "(lot.kind == AiBazaar.Kind.BUY) && lot.perUnit &&", "askable: only a bot's lot");
		spoil(src, "AiFarmAsk.java", "if (!takes(unit, value))", "if (unit < 0)", "deal: AiMarket.haggle");
		spoil(src, "AiBazaarBot.java", " || AiFarmAsk.pinnedAway(lot.id, p.getName()))", ")", "fill: a lot pinned");
		spoil(src, "AiBazaarBot.java", "AiFarmAsk.onFilled(lot.id, p.getName(), q);", "", "fill: a delivery is told");
		spoil(src, "AiBazaarBot.java", "AiFarmAsk.marketTick(_bot, p, wish, budget(p), this::orderUnit);", "", "AiBazaarBot.tick: AiFarmAsk after the orders");
		spoil(src, "AiFarm.java", "f.bag().applyAsInt(item), asked)", "f.bag().applyAsInt(item), asked * 2)", "AiFarm.look: the request's item collected");
		spoil(src, "AiFarm.java", "st.facts = f;", "", "AiFarm.tick keeps the facts");
	}

	public static void main(String[] args) throws Exception
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : "..\\..\\..\\..");
			executor();
			lots();
			haggle();
			book();
			example();
			text(root);
			System.out.println(bad == 0 ? "FARM ASK TEST ALL OK (" + ok + ")" : "FARM ASK TEST FAILED (" + bad + " of " + (ok + bad) + ")");
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.out.println("FARM ASK TEST FAILED: " + t);
		}
		System.exit(code);
	}
}
