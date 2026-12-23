package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-0087 harness (owner quiz 19.12, round 5): groups from level 12 and a clan from the first profession.
 * <ul>
 * <li>groups: "from 12 always, fives below 20" - why a bot looks for a party, the young party (any professions, five at most), the
 * rules from 20 as they were;</li>
 * <li>clans: as many clans as the bots need (seekers, seats, the clans to found in a tick), about 10 % loners, "with the first
 * profession - any clan with a seat", join requests by the size of the world;</li>
 * <li>empty clans: which clan is empty (no member, or every member deleted a moment ago);</li>
 * <li>the level item at the Luxury trader while the GM shop is closed: the rule of the errand, the trip through Giran;</li>
 * <li>the wiring by the text of the sources.</li>
 * </ul>
 * No game, no database: only the pure rules and the texts. Run by run.ps1: args = the project root, the copy of src\aibots.
 * The last line: "GROUP CLAN TEST ALL OK (N)" or "GROUP CLAN TEST FAILED (...)".
 */
public class GroupClanTest
{
	static int _ok;
	static int _bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			_ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			_bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : ".");
			final Path src = args.length > 1 ? Path.of(args[1]) : root.resolve("src").resolve("aibots");
			groups();
			clans();
			empty();
			luxury();
			wiring(src);
			System.out.println(_bad == 0 ? "GROUP CLAN TEST ALL OK (" + _ok + ")" : "GROUP CLAN TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("GROUP CLAN TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	// ---------------------------------------------------------------- groups

	/** {@code n} members: class ids 100, 101, ... (all different), the same level, no mystic. */
	static List<int[]> members(int n, int level)
	{
		final List<int[]> list = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			list.add(new int[]
			{
				100 + i,
				level,
				0
			});
		}
		return list;
	}

	static List<int[]> one(int cls, int level, int mystic)
	{
		final List<int[]> list = new ArrayList<>();
		list.add(new int[]
		{
			cls,
			level,
			mystic
		});
		return list;
	}

	static void groups()
	{
		System.out.println("G groups from level 12 (owner quiz 19.12, round 5)");
		check(AiGroup.MIN_LEVEL == 12, "a bot groups up from level 12 (was 20)");
		check((AiGroup.YOUNG_BELOW == 20) && (AiGroup.YOUNG_MEMBERS == 5), "a young party: below 20, five at most");
		check((AiGroup.MAX_MEMBERS == 9) && (AiGroup.MAX_WITH_SUPPORT == 9), "from 20: up to nine, as before");
		// Why a bot wants a party.
		check(AiGroup.wish(null, 11) == null, "level 11, solo goes fine: no party yet");
		check(AiGroup.TOGETHER.equals(AiGroup.wish(null, 12)), "level 12, solo goes fine: looks for a party at once");
		check(AiGroup.TOGETHER.equals(AiGroup.wish(null, 19)) && AiGroup.TOGETHER.equals(AiGroup.wish(null, 20)) && AiGroup.TOGETHER.equals(AiGroup.wish(null, 78)), "the same at 19, 20 and 78 - at every level");
		check("2 смерти".equals(AiGroup.wish("2 смерти", 40)), "a real trouble stays the reason");
		check(!AiGroup.TOGETHER.isEmpty(), "the reason has words (the post, the panel)");
		// The young party.
		check(AiGroup.young(12, List.of()) && AiGroup.young(19, List.of()), "a joiner below 20 makes the party young");
		check(!AiGroup.young(20, List.of()) && !AiGroup.young(20, members(3, 24)), "everybody 20+: not young");
		check(AiGroup.young(22, one(5, 19, 0)), "a member of 19 makes the party young for a joiner of 22");
		check((AiGroup.capOf(true, 9) == 5) && (AiGroup.capOf(false, 9) == 9) && (AiGroup.capOf(true, 3) == 3), "the room: five in a young party, the given one else");
		check(AiGroup.fitFacts(0, 14, false, one(0, 13, 0)) == null, "below 20 the same profession twice is fine (two Fighters)");
		check(AiGroup.fitFacts(0, 14, false, members(4, 14)) == null, "below 20: the fifth fits");
		check("группа полная".equals(AiGroup.fitFacts(0, 14, false, members(5, 14))), "below 20: the sixth - the party is full");
		check("группа полная".equals(AiGroup.fitFacts(0, 14, false, members(5, 14), AiGroup.MAX_WITH_SUPPORT)), "below 20: no room beyond five for anybody");
		check(AiGroup.fitFacts(0, 22, false, one(0, 19, 0)) == null, "22 joins a party with a 19: young - the same profession is fine");
		check("группа полная".equals(AiGroup.fitFacts(0, 22, false, List.of(new int[]
		{
			1,
			19,
			0
		}, new int[]
		{
			2,
			21,
			0
		}, new int[]
		{
			3,
			21,
			0
		}, new int[]
		{
			4,
			21,
			0
		}, new int[]
		{
			5,
			21,
			0
		}))), "a party with one member of 19 is full at five");
		final String band = AiGroup.fitFacts(0, 12, false, one(1, 18, 0));
		check((band != null) && band.startsWith("разница уровней"), "below 20 the level band still holds (12 and 18 - no)");
		check(AiGroup.fitFacts(0, 12, true, one(1, 19, 0)) == null, "a mystic: the wider band, 12 and 19 fit");
		// From 20 - as before.
		check(AiGroup.fitFacts(3, 40, false, one(3, 41, 0)) != null, "from 20 the same profession twice - no");
		check(AiGroup.fitFacts(50, 40, false, members(8, 40)) == null, "from 20 the ninth fits");
		check("группа полная".equals(AiGroup.fitFacts(50, 40, false, members(9, 40))), "from 20 the tenth - the party is full");
		check(AiGroup.fitFacts(50, 20, false, members(5, 20)) == null, "exactly 20: the sixth fits (not young any more)");
	}

	// ---------------------------------------------------------------- clans by the number of bots

	static void clans() throws Exception
	{
		System.out.println("C clans by the number of bots (owner quiz 19.12, round 5)");
		check((AiClan.ALONE_MIN == 0.10) && (AiClan.ALONE_MAX > AiClan.ALONE_MIN), "about 10 % of the bots stay alone (was 20-30 %)");
		boolean capped = true;
		try
		{
			AiClan.class.getDeclaredField("MAX_CLANS");
		}
		catch (NoSuchFieldException e)
		{
			capped = false;
		}
		check(!capped, "no cap on the number of clans (was 6)");
		check((AiClan.FOUND_LEVEL == 20) && (AiClan.JOIN_LEVEL == 10) && (AiClan.MIN_CLANS == 4), "the first profession is level 20; joining from 10; four clans at least");
		// Seekers.
		check(AiClan.seekers(0, 101, 101) == 0, "a young world (nobody 20+): nobody seeks");
		check(AiClan.seekers(57, 101, 101) == 57, "19.12 22:27 - 57 bots of 20+, all clanless: 57 seek");
		check(AiClan.seekers(30, 35, 300) == 5, "35 clanless of 300: 30 may stay alone - 5 seek");
		check(AiClan.seekers(10, 8, 100) == 0, "8 clanless of 100: within the 10 % - nobody seeks");
		check(AiClan.seekers(500, 500, 500) == 450, "500 grown clanless bots: 450 seek, 50 stay alone");
		// Clans to found.
		check(AiClan.foundNow(0, 0, 0) == 0, "nobody seeks: no clan");
		check(AiClan.foundNow(0, 57, 0) == 3, "57 seekers, no clan: three clans in the tick (1 + 57 / 20)");
		check(AiClan.foundNow(6, 57, 9) == 3, "six clans with 9 seats for 57 seekers: three more (was: never a seventh)");
		check(AiClan.foundNow(6, 10, 10) == 0, "the seats are enough: no clan");
		check(AiClan.foundNow(6, 10, 9) == 1, "one seat short: one clan");
		check(AiClan.foundNow(2, 5, 20) == 1, "fewer than four clans: a seeker founds one even with seats around");
		check(AiClan.foundNow(4, 5, 20) == 0, "four clans and the seats are enough: no clan");
		check(AiClan.foundNow(45, 450, 0) == 23, "a wave of 450 seekers and no seat: 23 clans in the tick");
		int clans = 0;
		int seekers = 450;
		int ticks = 0;
		int seats = 0;
		while ((AiClan.foundNow(clans, seekers, seats) > 0) && (ticks < 100))
		{
			final int n = AiClan.foundNow(clans, seekers, seats);
			clans += n;
			seekers -= n; // The founders.
			seats += n * 9; // A clan of level 0: ten, the founder is one.
			ticks++;
		}
		check((clans >= 40) && (clans <= 50) && (ticks <= 10), "450 seekers get their seats: " + clans + " clans of ten in " + ticks + " tick(s) of 3 minutes");
		// Joining.
		check(AiClan.joinNeed(true, 0.9, 0.5) < -1_000_000, "with the first profession: any clan with a seat");
		check(Math.abs(AiClan.joinNeed(false, 0.5, 0.5) - 0.625) < 1e-9, "younger: by character (0.45 + loner x 0.35)");
		check(Math.abs(AiClan.joinNeed(false, 0.5, 0.12) - 0.775) < 1e-9, "younger, the clanless share near its floor: harder");
		check((AiClan.joinAsks(0) == 3) && (AiClan.joinAsks(101) == 6) && (AiClan.joinAsks(500) == 19) && (AiClan.joinAsks(1000) == 36), "join requests a tick: 3, 6 at 101 bots, 19 at 500, 36 at 1000");
	}

	// ---------------------------------------------------------------- empty clans

	static void empty()
	{
		System.out.println("E the clans without a character (owner quiz 19.12, round 5)");
		check(AiClanCore.emptyOf(List.of(), Set.of()), "no member: empty (a server start)");
		check(AiClanCore.emptyOf(List.of(), null), "no member, no list of the deleted: empty");
		check(!AiClanCore.emptyOf(List.of(7), Set.of()), "one member: not empty");
		check(!AiClanCore.emptyOf(List.of(7), null), "one member, no list of the deleted: not empty");
		check(AiClanCore.emptyOf(List.of(1, 2), Set.of(1, 2, 3)), "the wipe: every member deleted a moment ago - empty");
		check(!AiClanCore.emptyOf(List.of(1, 2), Set.of(1)), "the wipe: one member stays (the companion, a live player) - not empty");
	}

	// ---------------------------------------------------------------- the level item at the Luxury trader

	static void luxury()
	{
		System.out.println("L the clan level item at the Luxury trader (owner quiz 19.12, round 5)");
		check(AiClanCore.isLevelItem(AiClanCore.BLOOD_MARK) && AiClanCore.isLevelItem(AiClanCore.ALLIANCE_MANIFESTO) && AiClanCore.isLevelItem(AiClanCore.SEAL_OF_ASPIRATION), "the three level items are level items");
		check(AiClanCore.isLevelItem(AiClanCore.levelItem(2)) && AiClanCore.isLevelItem(AiClanCore.levelItem(3)) && AiClanCore.isLevelItem(AiClanCore.levelItem(4)), "the items of the levels 3, 4 and 5");
		check((AiClanCore.levelItem(0) == 0) && (AiClanCore.levelItem(1) == 0), "the levels 1 and 2 need no item");
		check(!AiClanCore.isLevelItem(AiClanCore.MANA_POTION) && !AiClanCore.isLevelItem(0) && !AiClanCore.isLevelItem(57), "a mana potion, nothing and adena are not");
		check(AiClanLife.luxuryPart(false, Set.of(AiClanCore.BLOOD_MARK), false), "the GM shop closed, the item not bought: to the Luxury trader");
		check(!AiClanLife.luxuryPart(false, Set.of(AiClanCore.BLOOD_MARK), true), "the GM shop open: the GM shop, as before");
		check(!AiClanLife.luxuryPart(true, Set.of(AiClanCore.BLOOD_MARK), false), "bought already: not again");
		check(!AiClanLife.luxuryPart(false, Set.of(AiClanCore.MANA_POTION), false), "mana potions stay goods of the GM shop only");
		check(!AiClanLife.luxuryPart(false, Set.of(), false), "nothing to buy: no trip");
		check(AiClanLife.luxuryPart(false, Set.of(AiClanCore.MANA_POTION, AiClanCore.SEAL_OF_ASPIRATION), false), "a level item among other things: the trip goes");
		check(AiTraders.LUXURY_NPC == 30098, "the Luxury trader of Giran is NPC 30098");
		final AiBrain.TripPlan clan = new AiBrain.TripPlan(Map.of(), List.of(), List.of(), false, 0, true, false, "дела клана", 0, 0, 0);
		final AiBrain.TripPlan giran = clan.toGiran("за предметом");
		check(!clan.giran() && giran.giran(), "the clan trip goes through Giran");
		check(giran.warehouse() && giran.supplies().isEmpty() && (giran.sellJunk() == 0) && (giran.luxury() == 0) && !giran.smith(), "the rest of the plan is the same");
		check(giran.reason().startsWith("дела клана") && giran.reason().endsWith("за предметом"), "the reason says why");
		check(giran.toGiran("ещё раз") == giran, "a trip through Giran already: the same plan");
	}

	// ---------------------------------------------------------------- the wiring by the text

	static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	static int count(String text, String what)
	{
		int n = 0;
		for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
		{
			n++;
		}
		return n;
	}

	/** The text from {@code from} to the first {@code to} after it; "" - not found. */
	static String block(String text, String from, String to)
	{
		final int a = text.indexOf(from);
		final int b = a < 0 ? -1 : text.indexOf(to, a + from.length());
		return (a < 0) || (b < 0) ? "" : text.substring(a, b);
	}

	static void wiring(Path src) throws IOException
	{
		System.out.println("W the wiring by the text of the sources");
		final String group = read(src.resolve("AiGroup.java"));
		check(group.contains("final String why = wish(struggle(p), p.getLevel());"), "AiGroup.slowTick: the wish, not only the trouble");
		check(count(group, "wish(struggle(p), p.getLevel())") == 2, "AiGroup: the panel shows the same wish");
		check(group.contains("if (p.isInParty() || (p.getLevel() < MIN_LEVEL) || !available(p))"), "AiGroup.slowTick: below MIN_LEVEL nobody looks for a party");
		check(group.contains("if (members.size() >= capOf(young, maxMembers))") && group.contains("if (!young && (m[0] == cls))"), "AiGroup.fitFacts: the room and the professions of a young party");
		check(group.contains("op.getParty().getMemberCount() >= roomOf(op.getParty().getMembers())"), "AiGroup.join: the post goes when the party is full by its own room");
		final String more = block(group, "private void wantMore(", "\n\t}\n");
		check(more.contains("final int room = roomOf(members);") && more.contains("youngParty ? null :") && more.contains("party.size() >= room"), "AiGroup.wantMore: a young party asks for nobody's role and stops at five");
		check(block(group, "String struggle(Player p)", "\n\t}\n").contains("return null;") && !block(group, "String struggle(Player p)", "\n\t}\n").contains("TOGETHER"), "AiGroup.struggle: the real trouble only (the contract and the answers read it)");

		final String clan = read(src.resolve("AiClan.java"));
		check(!clan.contains("MAX_CLANS"), "AiClan: no MAX_CLANS left");
		final String init = block(clan, "static synchronized void init()", "\n\t}\n");
		check(init.contains("AiClanCore.dissolveEmpty(Set.of());") && (init.indexOf("AiClanCore.dissolveEmpty(Set.of());") < init.indexOf("load();")), "AiClan.init: the empty clans go before the states are read");
		final String found = block(clan, "private static void foundTick()", "\n\t}\n");
		check(found.contains("foundNow(clans, seekers, seats)") && found.contains("seekers(candidates.size(), clanless, all.size())"), "AiClan.foundTick: by the seekers and the seats");
		check(found.contains("if (botLed(clan))") && found.contains("AiClanCore.maxMembers(clan) - clan.getSubPledgeMembersCount(0)"), "AiClan.foundTick: the seats of the bot clans");
		check(found.contains("!AiCraftLab.isLab(b.getName()) && !AiQuestLab.is(b.getName())") && found.contains("!AiCompanion.serving(b)"), "AiClan.foundTick: no founder from a lab, nor the companion on service");
		check(found.contains("(leadership(founder) < FOUNDER_LEADERSHIP) && (seats > 0)"), "AiClan.foundTick: a born leader first; anybody only when there is no seat at all");
		final String join = block(clan, "private static void joinTick()", "\n\t}\n");
		check(join.contains("joinNeed(p.getLevel() >= FOUND_LEVEL, loner(b), alone)") && join.contains("double bestScore = Math.min(0, need);"), "AiClan.joinTick: with the first profession - any clan with a seat");
		check(join.contains("!AiClanRecruit.answerable(s, clan)"), "AiClan.joinTick: a clan nobody answers in is skipped");
		check(join.contains("(asked >= asks)") && join.contains("final int asks = joinAsks(all.size());"), "AiClan.joinTick: the requests by the size of the world");
		check(join.contains("AiCraftLab.isLab(b.getName()) || AiQuestLab.is(b.getName())"), "AiClan.joinTick: a bot of a lab joins no clan");
		check(join.contains("if (alone <= ALONE_MIN)"), "AiClan.joinTick: the loners' share stops the joining");

		final String recruit = read(src.resolve("AiClanRecruit.java"));
		final String answerable = block(recruit, "static boolean answerable(AiClan.State s, Clan clan)", "\n\t}\n");
		check(answerable.contains("clan.getMembersCount() == 0") && answerable.contains("AiClan.bot(AiClanCore.leaderName(clan)) != null") && answerable.contains("s.isOfficer(x.getName())") && answerable.contains("live.isOnline()"), "AiClanRecruit.answerable: a bot leader, a bot officer or the live leader online");

		final String core = read(src.resolve("AiClanCore.java"));
		final String dissolve = block(core, "static List<String> dissolveEmpty(java.util.Set<Integer> deleted)", "\n\t}\n");
		check(dissolve.contains("AiCraftLab.isLabClan(clan.getId()) || !emptyOf("), "AiClanCore.dissolveEmpty: only the empty ones, never the lab's");
		final int ally = dissolve.indexOf("leaveAlly(clan);");
		final int castle = dissolve.indexOf("castle.removeOwner(clan);");
		final int hall = dissolve.indexOf("setFree(hall.getId());");
		final int destroy = dissolve.indexOf("ClanTable.getInstance().destroyClan(clan.getId());");
		check((ally >= 0) && (castle > ally) && (hall > castle) && (destroy > hall), "AiClanCore.dissolveEmpty: the alliance, the castle and the hall are let go before the clan");
		check(dissolve.contains("initNPC(hall.getId());") && (dissolve.indexOf("initNPC(hall.getId());") < hall), "AiClanCore.dissolveEmpty: the hall goes back on auction, as the core does it");
		check(dissolve.contains("AiSiege.quietOwner(castle);") && dissolve.contains("catch (RuntimeException e)"), "AiClanCore.dissolveEmpty: no owner event for the castle; one bad clan does not stop the rest");

		final String manager = read(src.resolve("AiBotManager.java"));
		final String wipe = block(manager, "final String summary = \"Wipe: \"", "\n\t}\n");
		check(wipe.contains("AiClanCore.dissolveEmpty(chars.keySet());"), "AiBotManager.wipe: the clans of the deleted bots go with them");

		final String life = read(src.resolve("AiClanLife.java"));
		check(block(life, "static boolean masterWork(AiBot bot)", "\n\t}\n").contains("&& !luxuryPart(e.bought, e.buy.keySet(), AiGmShop.open())"), "AiClanLife.masterWork: the master waits for the level item");
		check(block(life, "static boolean luxuryWork(AiBot bot)", "\n\t}\n").contains("luxuryPart(e.bought, e.buy.keySet(), AiGmShop.open())"), "AiClanLife.luxuryWork: the same rule");
		final String doLuxury = block(life, "static List<String> doLuxury(AiBot bot, Player me, Npc trader)", "\n\t}\n");
		check(doLuxury.contains("if (!AiClanCore.isLevelItem(b.getKey()))") && doLuxury.contains("e.bought = true;") && doLuxury.contains("AiSocial.buyFromNpc(me, b.getKey(), b.getValue(), price, trader)") && doLuxury.contains("AiClan.ITEM_PRICE"), "AiClanLife.doLuxury: the level items only, at the clan's price, through AiSocial");
		check(block(life, "static boolean shopWork(AiBot bot)", "\n\t}\n").contains("&& AiGmShop.open()"), "AiClanLife.shopWork: the GM shop step stays behind the switch");

		final String trip = read(src.resolve("AiTrip.java"));
		final String steps = block(trip, "private enum TripStep", "DONE");
		check((steps.indexOf("\tLUXURY,") >= 0) && (steps.indexOf("\tCLAN_LUXURY,") > steps.indexOf("\tLUXURY,")) && (steps.indexOf("\tCLAN_GIRAN,") > steps.indexOf("\tCLAN_LUXURY,")) && (steps.indexOf("\tMARKET_BUY,") > steps.indexOf("\tCLAN_GIRAN,")) && (steps.indexOf("\tTRAVEL,") < steps.indexOf("\tLUXURY,")), "AiTrip.TripStep: TRAVEL, LUXURY, CLAN_LUXURY, CLAN_GIRAN, then the rest");
		check(trip.contains("case CLAN_LUXURY -> _trip.giran() && AiClanLife.luxuryWork(_bot);") && trip.contains("case CLAN_GIRAN -> _trip.giran() && AiClanLife.masterWork(_bot);"), "AiTrip: both steps only in Giran and only with work");
		final String luxuryStep = block(trip, "case CLAN_LUXURY:", "break;");
		check(luxuryStep.contains("find(me, n -> n.getId() == AiTraders.LUXURY_NPC)") && luxuryStep.contains("AiClanLife.doLuxury(_bot, me, trader)") && luxuryStep.contains("nextStep();"), "AiTrip CLAN_LUXURY: walks to the Luxury trader and buys there");
		check(luxuryStep.contains("AiClanLife.luxuryMissed(_bot);") && block(life, "static void luxuryMissed(AiBot bot)", "\n\t}\n").contains("AiClan.errandDone(s, bot,"), "AiTrip CLAN_LUXURY: no trader in reach - the errand ends, no trip after trip");
		check(trip.contains("case CLAN_MASTER:\n\t\t\tcase CLAN_GIRAN:\n"), "AiTrip CLAN_GIRAN: the same village master step");
		final String start = block(trip, "if (AiClanLife.luxuryWork(_bot))", "_tripStep = TripStep.ESCAPE;");
		check(start.contains("plan = plan.toGiran(") && start.contains("_trip = plan;") && (start.indexOf("plan = plan.toGiran(") < start.indexOf("_trip = plan;")), "AiTrip: the trip of a leader with a level item to buy goes through Giran");
		check(trip.contains("case CLAN_MASTER, CLAN_GIRAN ->") && trip.contains("case CLAN_LUXURY ->"), "AiTrip: both steps have their words");
	}
}
