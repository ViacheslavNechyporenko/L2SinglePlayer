package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

/**
 * ADR-0107 harness (the run of 24.12: 483 bots got the 15 coupons of their class change, 44 traded one, 502 stored them, nobody took them
 * back). On the real kb\*.json: which coupon a bot needs (AiBrain.couponProduct) for every class, level, PK count and lasting weapon; when a
 * coupon is a reason for a trip (couponDue); when the Shadow weapon goes off and on (shadowStep). By the text of the sources: the wiring in
 * AiBag, AiSocial, AiTrip, AiBot, "a Shadow weapon is never enchanted, augmented or broken", and spoiled copies of every one of them.
 * No game, no database. Run by run.ps1 from a folder with data\aibots\kb: args = the folder of the module's sources.
 */
public class CouponTest
{
	static int _bad;

	static final int D_COUPON = 8869;
	static final int C_COUPON = 8870;
	static final int QUEEN_NG = 7832;
	static final int QUEEN_D = 7833;

	static void check(boolean c, String what)
	{
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
		_bad += c ? 0 : 1;
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			AiData.loadKb();
			needed();
			due();
			shadow();
			wiring(Path.of(args[0]));
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
		}
		System.out.flush();
		System.exit(code);
	}

	// ---------------------------------------------------------------- the one rule of a needed coupon

	static AiBrain.Profile warrior()
	{
		return new AiBrain.Profile(List.of("SWORD2H", "BLUNT2H", "POLE"), "HEAVY", false, false, "WARRIOR");
	}

	static AiBrain.Profile mage()
	{
		return new AiBrain.Profile(List.of("MAGIC"), "MAGIC", false, true, "NUKER");
	}

	static AiBrain.Profile archer()
	{
		return new AiBrain.Profile(List.of("BOW"), "LIGHT", false, false, "ARCHER");
	}

	static int product(AiBrain.Profile p, int level, int pk, int coupon, long lastingWeapon)
	{
		final long[] lasting = new long[64];
		lasting[0] = lastingWeapon;
		return AiBrain.couponProduct(p, level, pk, AiData.getCoupon(coupon), lasting);
	}

	/** The best lasting weapon of the grade for the role. */
	static long best(AiBrain.Profile p, int level, int grade)
	{
		long out = 0;
		for (AiData.Gear g : AiData.getAllGear())
		{
			if ("weapon".equals(g.slot()) && (g.grade() == grade) && (g.temp() <= 0) && (g.coupon() <= 0) && AiBrain.slotOpen(p, g))
			{
				out = Math.max(out, AiBrain.score(g, p, level));
			}
		}
		return out;
	}

	static void needed()
	{
		System.out.println("N the needed coupon (AiBrain.couponProduct)");
		check(AiData.getCoupons().size() == 4, "the KB knows 4 weapon coupons");
		for (AiBrain.Profile p : List.of(warrior(), mage(), archer()))
		{
			final String who = p.role();
			final int d = product(p, 20, 0, D_COUPON, best(p, 20, 0));
			final AiData.Gear g = AiData.getGear(d);
			check((g != null) && (g.grade() == 1) && (g.temp() > 0) && "weapon".equals(g.slot()) && p.weapons().contains(g.kind()), who + " 20 with the best No grade weapon: the D coupon is needed - " + (g == null ? "none" : g.name() + " " + g.kind()));
			check(product(p, 20, 0, D_COUPON, 0) == d, who + " 20 with bare hands: the same weapon");
			check(product(p, 19, 0, D_COUPON, 0) == 0, who + " 19: a D weapon is above the level - of no use");
			check(product(p, 24, 0, D_COUPON, best(p, 24, 1)) == 0, who + " 24 with the best D weapon: the D coupon is of no use");
			check(product(p, 24, 0, D_COUPON, Long.MAX_VALUE) == 0, who + ": nothing beats a better lasting weapon");
			check(product(p, 20, 3, D_COUPON, 0) == d, who + " 20 with 3 PK: a Shadow weapon has no PK limit, still needed");
			final AiData.Gear c = AiData.getGear(product(p, 40, 0, C_COUPON, best(p, 40, 1)));
			check((c != null) && (c.grade() == 2) && (c.temp() > 0), who + " 40 with the best D weapon: the C coupon is needed - " + (c == null ? "none" : c.name()));
			check(product(p, 39, 0, C_COUPON, 0) == 0, who + " 39: a C weapon is above the level");
			check(product(p, 40, 0, C_COUPON, best(p, 40, 2)) == 0, who + " 40 with the best C weapon: the C coupon is of no use");
			final AiData.Gear q = AiData.getGear(product(p, 20, 0, QUEEN_D, best(p, 20, 0)));
			check((q != null) && (q.temp() <= 0) && (q.grade() == 1), who + " 20: Miss Queen's D coupon gives a lasting D weapon - " + (q == null ? "none" : q.name()));
			check(product(p, 20, 1, QUEEN_D, 0) == 0, who + " 20 with a PK: the core takes Miss Queen's weapon off - of no use");
			check(product(p, 10, 1, QUEEN_NG, 0) == 0, who + " 10 with a PK: the same for the No grade one");
		}
		check(AiBrain.couponProduct(warrior(), 20, 0, null, new long[64]) == 0, "no coupon: 0");
		check(AiBrain.couponProduct(null, 20, 0, AiData.getCoupon(D_COUPON), new long[64]) == 0, "no profile: 0");
		// Every class of the class table after the first profession finds a weapon for its coupon.
		int classes = 0;
		int none = 0;
		for (int id = 0; id < 120; id++)
		{
			final AiBrain.Profile p = AiBrain.profile(List.of(id));
			if ((p == null) || (p.role() == null) || p.role().isEmpty())
			{
				continue;
			}
			classes++;
			if (product(p, 22, 0, D_COUPON, best(p, 22, 0)) == 0)
			{
				none++;
				System.out.println("  note class " + id + " " + p.role() + " " + p.weapons() + ": no weapon of the D coupon fits");
			}
		}
		check((classes >= 30) && (none == 0), "every class with a role finds a weapon of the D coupon: " + classes + " classes, " + none + " without");
	}

	// ---------------------------------------------------------------- the trip of its own, the Shadow weapon in town

	static void due()
	{
		System.out.println("T a trip for the coupon (AiBrain.couponDue)");
		check((AiBrain.SHADOW_SPARES == 2) && (AiBrain.SHADOW_FRESH_MIN == 20), "the weapon worn out and one whole spare; 20 minutes");
		// Outside: no running for a spare.
		check(!AiBrain.couponDue(false, 1, 1, 0), "outside, one weapon with minutes, no spare: goes on hunting");
		check(!AiBrain.couponDue(false, 2, 1, 0), "outside with the spare: goes on hunting");
		check(AiBrain.couponDue(false, 0, 1, 0), "outside, the last weapon below 20 minutes (or none): to town");
		check(!AiBrain.couponDue(false, 0, 1, 1), "the lasting weapon is D already: no trip of its own");
		check(!AiBrain.couponDue(false, 0, 0, 0), "a No grade coupon: along the way only");
		check(AiBrain.couponDue(false, 0, 2, 1), "a C coupon over a D weapon: to town");
		// In a town: always a whole spare.
		check(AiBrain.couponDue(true, 1, 1, 0), "in a town with one weapon: trades a coupon for the spare");
		check(AiBrain.couponDue(true, 0, 1, 0), "in a town with none: trades");
		check(!AiBrain.couponDue(true, 2, 1, 0), "in a town with the begun one and the whole spare: nothing to do");
		check(!AiBrain.couponDue(true, 1, 1, 1), "in a town, the lasting weapon is as good: no");
		// How many coupons a visit takes: up to two weapons with minutes.
		for (int fresh = 0; fresh <= 2; fresh++)
		{
			int have = fresh;
			int coupons = 0;
			while (AiBrain.couponDue(true, have, 1, 0))
			{
				have++;
				coupons++;
			}
			check(coupons == 2 - fresh, "a visit with " + fresh + " weapon(s) of 20+ minutes trades " + coupons + " coupon(s)" + (fresh == 0 ? " - the worn one runs out: two new ones" : ""));
		}
		// The begun one first, the spare stays whole.
		check(AiBrain.shadowFirst(1, 34, 1, 90) && !AiBrain.shadowFirst(1, 90, 1, 34), "the begun weapon (34 min) before the whole one (90)");
		check(AiBrain.shadowFirst(2, 90, 1, 34) && !AiBrain.shadowFirst(1, 34, 2, 90), "a C one before a D one, whatever the minutes");
		// The hours of Shadow weapons that let the armor go first.
		check((AiBrain.shadowCoverFor(25) == 6) && (AiBrain.shadowCoverFor(10) == 6), "x25 and x10: 6 hours");
		check((AiBrain.shadowCoverFor(9.9) == 12) && (AiBrain.shadowCoverFor(5) == 12), "below x10 to x5: 12 hours");
		check((AiBrain.shadowCoverFor(4.9) == 24) && (AiBrain.shadowCoverFor(1) == 24), "below x5: 24 hours");
		check(AiBrain.shadowHours(java.util.Map.of(D_COUPON, 4), 1) == 6, "4 D coupons are 6 hours");
		AiBrain.setXpRate(1);
		final int slow = AiBrain.shadowCoverHours();
		AiBrain.setXpRate(25);
		check((slow == 24) && (AiBrain.shadowCoverHours() == 6), "the rate of the server is taken");
	}

	static void shadow()
	{
		System.out.println("S the Shadow weapon in town (AiBrain.shadowStep)");
		check((AiBrain.SHADOW_REST_MS == 20_000L) && (AiBrain.SHADOW_FRESH_MIN == 20), "20 s in town, a spare has 20 minutes or more");
		check(AiBrain.shadowStep(true, true, 0, false) == 0, "just came into the town: stays on");
		check(AiBrain.shadowStep(true, true, 19_999, false) == 0, "a run through the town: stays on");
		check(AiBrain.shadowStep(true, true, 20_000, false) == -1, "stands in the town 20 s: off");
		check(AiBrain.shadowStep(false, true, 600_000, false) == 0, "in the town without it: nothing to do");
		check(AiBrain.shadowStep(false, true, 600_000, true) == 1, "attacked in the town: on at once");
		check(AiBrain.shadowStep(true, true, 600_000, true) == 0, "fights in the town: stays on");
		check(AiBrain.shadowStep(false, false, 0, false) == 1, "left the town: on");
		check(AiBrain.shadowStep(true, false, 0, false) == 0, "outside: stays on");
		// An hour on the Market, one tick a second: the minutes of wear it costs.
		boolean worn = true;
		int wornSeconds = 0;
		for (int s = 0; s < 3600; s++)
		{
			final int step = AiBrain.shadowStep(worn, true, s * 1000L, false);
			worn = step < 0 ? false : (step > 0) || worn;
			wornSeconds += worn ? 1 : 0;
		}
		check(wornSeconds == 20, "an hour on the Market costs " + wornSeconds + " s of wear, not 60 minutes");
	}

	// ---------------------------------------------------------------- the text of the sources

	static String method(String src, String head)
	{
		final int a = src.indexOf(head);
		if (a < 0)
		{
			return "";
		}
		final int b = src.indexOf("\n\t}\n", a);
		return b < 0 ? src.substring(a) : src.substring(a, b);
	}

	static String read(Path dir, String file) throws Exception
	{
		return Files.readString(dir.resolve(file), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The wire holds on the source and is lost on a copy without {@code needle}. */
	static void wire(String src, String needle, Predicate<String> rule, String what)
	{
		check(rule.test(src), what);
		check(src.contains(needle) && !rule.test(src.replace(needle, "/* gone */")), "   spoiled: without \"" + needle + "\" it is caught");
	}

	static void has(String src, String head, String needle, String what)
	{
		wire(src, needle, s -> method(s, head).contains(needle), what);
	}

	static void wiring(Path dir) throws Exception
	{
		System.out.println("W the wiring");
		final String bag = read(dir, "AiBag.java");
		final String social = read(dir, "AiSocial.java");
		final String trip = read(dir, "AiTrip.java");
		final String bot = read(dir, "AiBot.java");
		final String enchant = read(dir, "AiEnchant.java");
		final String refine = method(bag, "static AiBrain.Use refine(");
		check(refine.indexOf("AiSocial.couponProduct(c.player(), id) != 0") > 0, "AiBag.refine asks the one rule");
		has(bag, "static AiBrain.Use refine(", "AiSocial.couponProduct(c.player(), id) != 0", "a needed coupon stays in the bag");
		check(refine.indexOf("AiSocial.couponProduct") < refine.indexOf("isLifeStone"), "before the 'unknown - to the warehouse' part");
		has(social, "takeUseful(", "couponsInWarehouse(player)", "a visit to the warehouse takes the needed coupons");
		has(social, "static List<Item> couponsInWarehouse(", "couponProduct(player, c.id()) != 0", "only the needed ones");
		has(social, "static int couponProduct(", "AiBrain.couponProduct(", "one rule for the bag, the warehouse and the trip");
		has(trip, "private static int couponProduct(", "AiSocial.couponProduct(", "the trip asks the same rule");
		has(trip, "private static int couponProduct(", "< AiBrain.SHADOW_SPARES", "not more than the begun one and the spare are held");
		has(social, "static int freshShadows(", "AiBrain.SHADOW_FRESH_MIN", "a weapon below 20 minutes is no spare");
		has(social, "takeUseful(", "final int count = it.getCount();", "the coupons leave the warehouse all at once");
		has(trip, "private static int couponProduct(", "AiSocial.freshShadows(me, AiData.getGear(best).grade())", "the trip counts them by the grade: D spares do not hold a C coupon back");
		wire(trip, "withWarehouse(\"купоны на оружие со склада\")", s -> s.contains("couponsInWarehouse(me).isEmpty()") && s.contains("withWarehouse(\"купоны на оружие со склада\")"), "any trip visits the warehouse for the stored coupons");
		wire(trip, "need = couponNeed;", s -> s.contains("(need == null) && couponDue") && s.contains("need = couponNeed;"), "a coupon starts a trip of its own");
		wire(trip, "bagUrgent || couponDue ||", s -> s.contains("bagUrgent || couponDue ||"), "it does not wait for the hourly trip");
		wire(trip, "now < _couponRetryAt ? null : couponNeed(me, me.isInsideZone(ZoneId.PEACE))", s -> s.contains("now < _couponRetryAt ? null : couponNeed(me, me.isInsideZone(ZoneId.PEACE))"), "a town or the field decides; the pause after a failure");
		wire(trip, "_couponRetryAt = couponDue ? now + TRIP_MIN_INTERVAL_MS", s -> s.contains("_couponRetryAt = couponDue ? now + TRIP_MIN_INTERVAL_MS"), "the pause is set at the start of the trip");
		has(trip, "private void couponStep(", "_couponRetryAt = 0;", "an exchange clears it: the next spare does not wait an hour");
		has(trip, "private CouponTask couponTask(", "couponRank(product) <= couponRank(task.product())", "the coupon of the higher grade first");
		has(read(dir, "AiGroup.java"), "private String urgentAffairs(", "weaponRunsOut(p)", "a bot of a party leaves for the weapon too");
		has(read(dir, "AiBotManager.java"), "init()", "AiBrain.setXpRate(", "the experience rate is given at the start");
		has(trip, "private int couponTown(", "_couponTravelled", "one flight a trip");
		has(trip, "private int couponTown(", "AiRoutes.travelReserve(", "the flight is paid above the reserve");
		has(trip, "private boolean travelForCoupon(", "_couponTravelled = true;", "the flight is marked before it starts");
		final String steps = trip.substring(trip.indexOf("enum TripStep"));
		final int in = steps.indexOf("\n\t\tWAREHOUSE_IN,");
		check((in > 0) && (steps.indexOf("\n\t\tCOUPON,") > in) && (steps.indexOf("\n\t\tEQUIP,") > steps.indexOf("\n\t\tCOUPON,")), "the warehouse, the exchange, then the new weapon goes on");
		has(social, "equipBest(Player player", "((item == shadow) || !shadowWeapon(item))", "equipBest puts on only the begun Shadow weapon, none in a town");
		has(social, "static boolean shadowRests(", "ZoneId.PEACE", "a town is a peace zone");
		has(social, "static boolean restShadow(", "!mayChange(player, worn)", "taking off asks mayChange (the hands of a cursed weapon's holder are locked)");
		has(social, "static Item shadowReady(", "AiBrain.shadowFirst(", "the begun weapon is taken first");
		has(social, "static Item shadowReady(", "!mayChange(player, item)", "putting on asks mayChange");
		has(bot, "private void shadowWatch(", "AiSocial.restShadow(p)", "the watch takes it off");
		has(bot, "private void shadowWatch(", "now < _manualGearUntil", "gear a player told the bot to wear is not touched");
		wire(bot, "shadowWatch(p, System.currentTimeMillis());", s -> s.contains("shadowWatch(p, System.currentTimeMillis());") && (s.indexOf("shadowWatch(p, System") < s.indexOf("gearWatch(p, System")), "the watch runs every tick, before gearWatch");
		has(social, "public static int weaponGrade(", "fightWeapon(player)", "the shots and plans go by the weapon the bot fights with");
		wire(bot, "AiSocial.handGrade(player)", s -> s.contains("grade = AiSocial.handGrade(player)"), "the auto shots go by the weapon in the hand");
		has(bot, "private void shadowWatch(", "before.getMana() <= 0", "a Shadow weapon worn out in the hand is noticed");
		final String watch = method(bot, "private void shadowWatch(");
		check((watch.indexOf("gearAgain();") > 0) && (watch.indexOf("gearAgain();") < watch.indexOf("if (step == 0)")), "the next weapon goes on at once, in a fight and in a party too: no bare hands");
		has(bot, "private void shadowWatch(", "getItemByObjectId(_shadowRested)", "a player's word about a ring in town does not leave the bot with the old weapon outside");
		has(bot, "private void shadowWatch(", "== _restedHand", "but another weapon he put into the hand stays");
		has(read(dir, "AiRaid.java"), "static int outfitGrade(", "AiSocial.fightWeapon(p)", "a bot waiting in town is picked for a raid by the weapon it fights with");
		has(read(dir, "AiSignsTrade.java"), "AiSignsMammon.Bot mammonFacts(", "AiSocial.fightWeapon(me)", "the crystals for shots go by it");
		has(read(dir, "AiAct.java"), "static String weaponText(", "AiSocial.fightWeapon(me)", "the chat model knows why the weapon is in the bag");
		// Never enchanted, augmented, broken.
		wire(enchant, "!it.isShadowItem()", s -> s.contains("!it.isStackable() && !it.isShadowItem()"), "a Shadow weapon is never enchanted");
		wire(enchant, "w.isHeroItem() || w.isShadowItem()", s -> s.contains("w.isHeroItem() || w.isShadowItem()"), "nor augmented");
		has(social, "static boolean mayBreak(", "item.isShadowItem()", "nor broken into crystals");
	}
}
