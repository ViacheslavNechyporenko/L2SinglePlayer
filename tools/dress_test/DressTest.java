package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * ADR-1011 harness (owner quizzes 01.01.2027, "to get dressed at x5"): the Luxury price of crystals and gems (AiTraders), the thrift of a bot
 * not dressed yet (AiThrift, AiSupply, AiBrain.planTrip), the D crystals for sale (AiCrystalWork), the buffs asked for by name (AiBuffAsk),
 * the deal of a D piece (AiGearDeal.decideD), the safe farm (AiFarmSafe), the quests for money (AiQuestWork), the raids (AiRaidGather) - the
 * pure rules on their own numbers and the real KB, and by the text of the sources the hooks.
 */
public class DressTest
{
	static final int SOULSHOT_D = 1463;
	static final int SPIRITSHOT_D = 2510;
	static final int BLESSED_SPIRITSHOT_D = 3948;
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

	/** The worn scores: every slot of the grade, then the slots named - of theirs (a score's billions are the grade, 0 - empty). */
	static long[] worn(int grade, Object... slots)
	{
		final long[] w = new long[12];
		Arrays.fill(w, (grade * 1_000_000_000L) + 5);
		for (int i = 0; i < slots.length; i += 2)
		{
			final int at = AiBrain.worstSlot((String) slots[i], w);
			w[at] = (Integer) slots[i + 1] < 0 ? 0 : ((Integer) slots[i + 1] * 1_000_000_000L) + 5;
		}
		return w;
	}

	static AiBrain.Snapshot bot(int level, boolean mage, long[] worn, int weaponGrade, int adena, Map<Integer, Integer> bag)
	{
		final AiBrain.Profile p = mage ? AiBrain.profile(List.of(12, 11, 10)) : AiBrain.profile(List.of(88, 2, 1, 0));
		return new AiBrain.Snapshot(level, p, adena, new HashMap<>(bag), Map.of(), worn, weaponGrade, false, 0, 0, 0, false, 0, 0, 0, 0);
	}

	static void prices()
	{
		System.out.println("A the Luxury price of crystals and gems");
		check(AiTraders.plain(1458) && AiTraders.plain(1462) && AiTraders.plain(2130) && AiTraders.plain(2134) && !AiTraders.plain(1457) && !AiTraders.plain(2135) && !AiTraders.plain(57), "plain: the crystals D..S and the gemstones D..S only");
		check((AiTraders.auto(1458, 650, 25) == AiTraders.auto(650, 1)) && (AiTraders.auto(1458, 650, 5) == AiTraders.auto(1458, 650, 1)), "a crystal costs the same at any adena rate");
		check(AiTraders.auto(1864, 650, 25) > AiTraders.auto(1864, 650, 1), "another good still takes the rate");
	}

	static void thrift()
	{
		System.out.println("B the thrift of a bot not dressed yet");
		final Map<Integer, Integer> none = Map.of();
		check(AiThrift.dressed(bot(25, false, worn(1), 1, 0, none)), "25, the weapon and the body armor of D - dressed");
		check(!AiThrift.dressed(bot(25, false, worn(1, "legs", 0), 1, 0, none)) && !AiThrift.dressed(bot(25, false, worn(1, "chest", -1), 1, 0, none)), "25, the legs of No grade or no chest - not dressed");
		check(!AiThrift.dressed(bot(25, false, worn(1, "weapon", 0), 0, 0, none)), "25, a No grade weapon under the D armor - not dressed");
		check(AiThrift.dressed(bot(25, false, worn(1, "head", 0, "gloves", -1, "feet", 0), 1, 0, none)), "25: the helmet, the gloves and the boots are not asked below C");
		check(AiThrift.dressed(bot(15, false, worn(0), 0, 0, none)) && !AiThrift.dressed(bot(15, false, worn(0, "weapon", -1), 0, 0, none)), "15: any weapon and body armor dress a No grade bot, an empty hand does not");
		check(AiThrift.dressed(bot(45, false, worn(2), 2, 0, none)) && !AiThrift.dressed(bot(45, false, worn(2, "head", 1), 2, 0, none)) && !AiThrift.dressed(bot(45, false, worn(1), 1, 0, none)), "45: the weapon and the whole set of C; a D helmet of the set or a D outfit - not dressed");
		check(AiThrift.dressed(bot(45, false, worn(2, "gloves", 1, "feet", 1), 2, 0, none)), "45: the gloves and the boots the set of the Duelist does not name hold nothing up");
		check(AiThrift.on(bot(45, false, worn(1), 1, 0, none)) && !AiThrift.on(bot(45, false, worn(2), 2, 0, none)), "the thrift is on until the bot is dressed");
		check(!AiThrift.capped(AiSupply.Group.HP) && !AiThrift.capped(AiSupply.Group.BUFF) && AiThrift.capped(AiSupply.Group.MAIN) && AiThrift.capped(AiSupply.Group.PET) && AiThrift.capped(AiSupply.Group.FIGHT) && AiThrift.capped(AiSupply.Group.CP), "capped: shots, pet, attack reagents, CP potions; never the HP potions and the ore of the buffs");
		check((AiThrift.allowance(40_000, 1, 50) == 20_000) && (AiThrift.allowance(40_000, 10, 50) == (long) (20_000 * AiThrift.MAX_HOURS)) && (AiThrift.allowance(-1, 3, 50) == AiThrift.FREE) && (AiThrift.allowance(40_000, 3, 0) == AiThrift.FREE), "the allowance: half of the income for the fight hours, 4 hours at most; no income known or the share 0 - nothing counted");
		check(Math.abs(AiThrift.hoursPaid(20_000, 40_000, 50) - 1.0) < 1e-9, "20 000 paid at 40 000 an hour is an hour of the allowance");
		final AiBrain.Snapshot poorMage = bot(25, true, worn(0), 1, 500_000, none);
		final AiBrain.Snapshot richMage = bot(25, true, worn(1), 1, 500_000, none);
		check((AiThrift.shot(poorMage) == SPIRITSHOT_D) && (AiThrift.shot(richMage) == BLESSED_SPIRITSHOT_D) && (AiThrift.shot(poorMage, true) == BLESSED_SPIRITSHOT_D), "a mystic not dressed buys plain spiritshots; dressed, or before a raid - the blessed ones");
		check(AiSupply.catalogue(poorMage).containsKey(SPIRITSHOT_D) && !AiSupply.catalogue(poorMage).containsKey(AiBrain.MANA_POTION) && AiSupply.catalogue(richMage).containsKey(AiBrain.MANA_POTION) && AiSupply.catalogue(poorMage, true).containsKey(AiBrain.MANA_POTION), "no mana potions for a mystic not dressed (before a raid - as ever)");
		check(AiSupply.tracked(poorMage).containsAll(Set.of(SPIRITSHOT_D, BLESSED_SPIRITSHOT_D, AiBrain.MANA_POTION)), "the meter still follows the blessed spiritshots and the mana potions");
		check(AiSupply.have(bot(25, true, worn(0), 1, 0, Map.of(SPIRITSHOT_D, 300, BLESSED_SPIRITSHOT_D, 200)), SPIRITSHOT_D) == 500, "the plain line counts the blessed ones of the bag too");
		check((AiBrain.shotGrade(SPIRITSHOT_D) == 1) && (AiBrain.shotRecipe(SPIRITSHOT_D) != null), "the plain spiritshots of D have a kit of the Supply Crafter");
		// The plan of the consumables.
		final int hp = AiBrain.potionFor(25);
		final AiBrain.Snapshot poor = bot(25, false, worn(0), 1, 500_000, none);
		final AiBrain.Snapshot rich = bot(25, false, worn(1), 1, 500_000, none);
		final AiBrain.Snapshot poorFed = bot(25, false, worn(0), 1, 500_000, Map.of(hp, 1_000));
		final AiBrain.Snapshot richFed = bot(25, false, worn(1), 1, 500_000, Map.of(hp, 1_000));
		final int shotPrice = AiSupply.price(SOULSHOT_D);
		final AiSupply.Rates capped = new AiSupply.Rates(Map.of(), 20_000, Set.of(), 3_000);
		final AiSupply.Rates free = new AiSupply.Rates(Map.of(), 20_000, Set.of());
		final AiSupply.Plan low = AiSupply.plan(poor, capped, 500_000, 0, false);
		final AiSupply.Plan full = AiSupply.plan(poor, free, 500_000, 0, false);
		final AiSupply.Plan dressed = AiSupply.plan(rich, capped, 500_000, 0, false);
		final long lowShots = (long) low.buy().getOrDefault(SOULSHOT_D, 0) * shotPrice;
		check((lowShots > 0) && (lowShots <= 3_000) && (full.buy().getOrDefault(SOULSHOT_D, 0) > low.buy().getOrDefault(SOULSHOT_D, 0)), "not dressed: the soulshots within the allowance of 3 000 (" + lowShots + "), without it - more (" + full.buy().getOrDefault(SOULSHOT_D, 0) + ")");
		check(dressed.buy().getOrDefault(SOULSHOT_D, 0).equals(full.buy().getOrDefault(SOULSHOT_D, 0)), "dressed: the allowance is not looked at");
		check((low.buy().getOrDefault(hp, 0) > 0) && low.buy().getOrDefault(hp, 0).equals(full.buy().getOrDefault(hp, 0)), "the HP potions are never cut");
		check(AiSupply.plan(poor, capped, 500_000, 0, true).buy().getOrDefault(SOULSHOT_D, 0).equals(full.buy().getOrDefault(SOULSHOT_D, 0)), "before a raid / siege / festival - no allowance");
		check(low.why().contains("thrift 3000") && !full.why().contains("thrift"), "the reason names the allowance");
		check(AiSupply.thriftCost(poor, capped, low.buy()) == lowShots, "the trip takes what it planned off the allowance");
		check((AiSupply.thriftCost(rich, capped, low.buy()) == 0) && (AiSupply.thriftCost(poor, free, low.buy()) == 0), "nothing is taken off for a dressed bot or without an allowance");
		final AiSupply.Rates tiny = new AiSupply.Rates(Map.of(), 20_000, Set.of(), 100);
		check((AiSupply.needed(poorFed, free, 500_000, 0) != null) && (AiSupply.needed(poorFed, free, 500_000, 0).itemId() == SOULSHOT_D), "no soulshots, money, no allowance counted - a trip for them");
		check(AiSupply.needed(poorFed, tiny, 500_000, 0) == null, "the allowance does not pay an hour of soulshots - no trip for them");
		check((AiSupply.shortOf(poorFed, tiny, AiSupply.PARTY_STOCK_MIN) == null) && (AiSupply.shortOf(poorFed, free, AiSupply.PARTY_STOCK_MIN) != null), "...and they do not hold the bot out of a party");
		check((AiSupply.needed(richFed, tiny, 500_000, 0) != null) && (AiSupply.needed(richFed, tiny, 500_000, 0).itemId() == SOULSHOT_D), "a dressed bot goes for its soulshots as ever");
		// The meter.
		final AiSupply.Meter m = new AiSupply.Meter();
		long now = 1_000_000_000L;
		check(m.rates(now).allowance() == AiThrift.FREE, "the meter: no income measured - nothing counted");
		final Set<Integer> items = Set.of(SOULSHOT_D);
		m.mark(now, Map.of(SOULSHOT_D, 5_000), items, 100_000);
		for (int i = 0; i < 700; i++)
		{
			now += 3_000;
			m.tick(now, true);
		}
		check(m.observe(now, Map.of(SOULSHOT_D, 4_000), items, 120_000), "the meter: a window of 35 minutes of fighting is measured");
		final AiSupply.Rates r1 = m.rates(now);
		final double hours = AiThrift.START_HOURS + ((699 * 3_000) / 3_600_000.0);
		check((r1.income() > 0) && (Math.abs(r1.allowance() - AiThrift.allowance(r1.income(), hours, 50)) <= 2), "the allowance: half of the income for the 2 hours of the start and the fight since (" + r1.allowance() + " of " + Math.round(r1.income()) + "/h)");
		m.paid(r1.allowance() / 2);
		check(Math.abs(m.rates(now).allowance() - (r1.allowance() - (r1.allowance() / 2))) <= 2, "a payment takes its adena off");
		m.paid(10_000_000);
		check(m.rates(now).allowance() == 0, "...never below nothing");
		m.lavish(true);
		check(m.lavish() && (m.rates(now).allowance() == AiThrift.FREE), "a raid, a siege, PvP, the catacombs - nothing counted");
		m.lavish(false);
		// The trip.
		final Map<Integer, Integer> stocked = Map.of(SOULSHOT_D, 50_000, hp, 1_000, 736, 4);
		final AiBrain.TripPlan thrifty = AiBrain.planTrip(bot(25, false, worn(0), 1, 400_000, stocked), 0, free);
		final AiBrain.TripPlan lavish = AiBrain.planTrip(bot(25, false, worn(1), 1, 400_000, stocked), 0, free);
		check((thrifty.supplies().getOrDefault(AiRevive.RES_SCROLL, 0) == AiThrift.RES_CARRY) && (lavish.supplies().getOrDefault(AiRevive.RES_SCROLL, 0) == AiRevive.RES_CARRY), "resurrection scrolls: " + AiThrift.RES_CARRY + " while not dressed, " + AiRevive.RES_CARRY + " dressed");
		check(!thrifty.supplies().containsKey(AiBrain.HASTE_POTION) && !thrifty.supplies().containsKey(AiBrain.ALACRITY_POTION) && lavish.supplies().containsKey(AiBrain.HASTE_POTION), "speed potions: none while not dressed, bought dressed");
	}

	static void crystals()
	{
		System.out.println("C the D crystals for sale");
		final AiCrystalWork.Piece cheap = new AiCrystalWork.Piece(1, 100, 50_000, 100); // 500 a crystal
		final AiCrystalWork.Piece dear = new AiCrystalWork.Piece(2, 100, 70_000, 100); // 700 a crystal
		final AiCrystalWork.Piece small = new AiCrystalWork.Piece(3, 101, 11_000, 20); // 550 a crystal
		check(AiCrystalWork.sale(975) == 731, "the Market price: a quarter under the Luxury Shop (975 -> 731)");
		check(AiCrystalWork.sale(0) == 0, "no Luxury price - no sale price");
		final AiCrystalWork.Break b = AiCrystalWork.forSale(List.of(dear, small, cheap), 1_000_000, 0, 731);
		check((b != null) && (b.piece() == cheap) && (b.count() == 4), "the cheapest a crystal, up to the stock of " + AiCrystalWork.SALE_STOCK + " (4 pieces of 100)");
		check(AiCrystalWork.forSale(List.of(dear), 1_000_000, 0, 731) == null, "700 a crystal against 731 on the Market pays nothing (over " + AiDwarfWork.BREAK_SHARE + " of it)");
		check(AiCrystalWork.forSale(List.of(cheap), 120_000, 0, 731).count() == 2, "as many as the money pays");
		check(AiCrystalWork.forSale(List.of(small), 1_000_000, 0, 731).count() == AiCrystalWork.PIECES, "never more than " + AiCrystalWork.PIECES + " pieces at a time");
		check((AiCrystalWork.forSale(List.of(cheap), 1_000_000, 400, 731) == null) && (AiCrystalWork.forSale(List.of(cheap), 1_000_000, 350, 731).count() == 1), "a full stock buys nothing, a nearly full one - the last piece");
		check(AiCrystalWork.forSale(List.of(cheap), 40_000, 0, 731) == null, "no money for one piece - nothing");
		final long luxury = AiTraders.price(AiCrystalWork.CRYSTAL_D);
		check((luxury <= 0) || ((AiCrystalWork.asking(AiCrystalWork.CRYSTAL_D, 10_000) == AiCrystalWork.sale(luxury)) && (AiCrystalWork.asking(AiCrystalWork.CRYSTAL_D, 10) == 10)), "a lot of D crystals asks at most a quarter under the Luxury Shop (" + luxury + ")");
		check(AiCrystalWork.asking(1864, 777) == 777, "another good asks its own price");
	}

	static void buffs()
	{
		System.out.println("D the buffs asked for by name");
		check(AiBuffAsk.named("дай майт").equals(List.of(AiBuffs.Slot.P_ATK)), "«дай майт» - Might (the owner's example)");
		check(AiBuffAsk.named("Кинь вв и акумен плиз").equals(List.of(AiBuffs.Slot.WIND_WALK, AiBuffs.Slot.ACUMEN)), "«кинь вв и акумен» - Wind Walk and Acumen");
		check(AiBuffAsk.named("дай гм").equals(List.of(AiBuffs.Slot.GREATER_MIGHT)) && AiBuffAsk.named("need greater might").equals(List.of(AiBuffs.Slot.GREATER_MIGHT)), "«гм», \"greater might\" - the Greater one, not the plain Might too");
		check(AiBuffAsk.named("dai might i shield").equals(List.of(AiBuffs.Slot.P_ATK, AiBuffs.Slot.SHIELD)) && AiBuffAsk.named("хаста нужна").equals(List.of(AiBuffs.Slot.HASTE)), "the transliteration and the endings («хаста»)");
		check(AiBuffAsk.named("привет, как дела").isEmpty() && AiBuffAsk.named("я могу помочь").isEmpty() && AiBuffAsk.named(null).isEmpty(), "a line without a buff names nothing");
		check(AiBuffAsk.gives("дай майт") && AiBuffAsk.gives("need haste") && !AiBuffAsk.gives("майт хороший баф"), "the words of asking");
		AiBuffAsk.forget("Tester");
		AiBuffAsk.ask("Tester", List.of(AiBuffs.Slot.P_ATK), 1_000);
		AiBuffAsk.ask("tester", List.of(AiBuffs.Slot.HASTE), 2_000);
		check(AiBuffAsk.asked("TESTER", 3_000).equals(List.of(AiBuffs.Slot.HASTE, AiBuffs.Slot.P_ATK)), "kept for the player, the newest first, whatever the case of the name");
		check(AiBuffAsk.asked("Tester", 1_000 + AiBuffAsk.KEEP_MS).equals(List.of(AiBuffs.Slot.HASTE)) && AiBuffAsk.asked("Tester", 2_000 + AiBuffAsk.KEEP_MS).isEmpty(), "for two hours each");
		check((AiBuffs.FLOOR_BASE == 0.35) && (AiBuffs.FLOOR_GREED == 0.30) && (AiBuffs.SELL_SHARE == 0.15), "the seller's lowest price 35-65 % of the asking one, 15 % of the time for selling");
		final AiBuffs.Haggle h = AiBuffs.haggle("Might", 1_000, 0.0, 0.5, 500, false);
		check((h.price() > 0) && (h.price() <= 500), "a buyer with half of the price gets a deal from a seller that is not greedy (" + h.price() + ")");
		check(AiBuffs.haggle("Might", 1_000, 0.0, 0.5, 500, true).price() == 0, "free for a friend, a party mate, a clanmate");
	}

	static void gear()
	{
		System.out.println("E the deal of a D piece");
		final long no = AiGearDeal.NO_PRICE;
		check(AiGearDeal.decideD(new AiGearDeal.Prices(no, 100_000, no, 40_000), 10_000, false).way() == AiGearDeal.Way.BUY_MERCHANT, "a merchant sells it - bought, also when the money is short and the craft is cheaper (the bot saves)");
		check(AiGearDeal.decide(new AiGearDeal.Prices(no, 100_000, no, 40_000), 10_000).way() == AiGearDeal.Way.CRAFT, "(C and the old rule: the craft)");
		check(AiGearDeal.decideD(new AiGearDeal.Prices(no, 100_000, no, 40_000), 10_000, true).way() == AiGearDeal.Way.CRAFT, "the recipe and a key part in hand - crafted");
		check(AiGearDeal.decideD(new AiGearDeal.Prices(no, no, no, 40_000), 10_000, false).way() == AiGearDeal.Way.CRAFT, "nobody sells it - crafted (the rest of the set)");
		check(AiGearDeal.decideD(new AiGearDeal.Prices(no, no, 60_000, 40_000), 10_000, false).way() == AiGearDeal.Way.BUY_MARKET, "a lot of the Market is a purchase too");
		check(AiGearDeal.decideD(new AiGearDeal.Prices(no, no, no, no), 10_000, true).way() == AiGearDeal.Way.NONE, "no way at all - none");
		check(AiGearDeal.body("chest") && AiGearDeal.body("legs") && !AiGearDeal.body("head") && !AiGearDeal.body("weapon"), "the body - the chest and the legs");
		check(AiGearDeal.waitsForBody("head", 112_000, 299_000) && !AiGearDeal.waitsForBody("head", 14_950, 299_000) && AiGearDeal.waitsForBody("finger", 14_951, 299_000), "the body first: saving 299 000 for the body, a helmet or a jewel only up to 1/20 of it (the helmet for 112 000 waits)");
		check(!AiGearDeal.waitsForBody("chest", 250_000, 299_000) && !AiGearDeal.waitsForBody("legs", 187_000, 299_000) && !AiGearDeal.waitsForBody("weapon", 500_000, 299_000) && !AiGearDeal.waitsForBody("head", 112_000, 0), "the body itself and the weapon do not wait; nothing saved for - nothing waits");
	}

	static void farm()
	{
		System.out.println("F the safe farm");
		check(AiFarmSafe.mayFarm(40, false) && AiFarmSafe.mayFarm(25, true) && !AiFarmSafe.mayFarm(39, false), "below 40 only a spoiler goes for the farm");
		check(!AiFarmSafe.safeAlone(29, 28) && !AiFarmSafe.safeAlone(29, 31) && AiFarmSafe.safeAlone(29, 32) && AiFarmSafe.safeAlone(0, 20), "alone only 3 levels above the aggressive monsters of the place (Singing Wind 29: from 32)");
		check((AiFarmSafe.room(22) == 5) && (AiFarmSafe.room(4) == AiFarmSafe.CROWD_MIN), "a place feeds a farmer per 4 monsters, 3 at least");
		final AiData.FarmMob windy = new AiData.FarmMob(307, 21025, 28, true, 10, 22);
		final AiData.FarmMob quiet = new AiData.FarmMob(400, 20001, 27, true, 5, 12);
		final List<AiData.FarmMob> fit = List.of(windy, quiet);
		check(AiFarmSafe.open(fit, 28, z -> z == 307 ? 29 : 0, z -> 0).equals(List.of(quiet)), "28: the place with the aggressive 29 is left out, the other row stays");
		check(AiFarmSafe.open(fit, 33, z -> z == 307 ? 29 : 0, z -> 0).equals(fit), "33: both places");
		check(AiFarmSafe.open(fit, 33, z -> 0, z -> z == 307 ? 5 : 2).equals(List.of(quiet)) && AiFarmSafe.open(fit, 33, z -> 0, z -> 3).equals(List.of(windy)), "a full place is left for another one");
		final AiFarm.Judgement mobs = new AiFarm.Judgement(AiFarm.Verdict.MOBS, fit, "two rows");
		check(AiFarmSafe.judged(mobs, 30, false, z -> 0, z -> 0).verdict() == AiFarm.Verdict.ASK, "30 without Spoil: the verdict is ASK - a request to the spoilers");
		check(AiFarmSafe.judged(mobs, 33, true, z -> 40, z -> 0).verdict() == AiFarm.Verdict.WAIT, "every place too dangerous for one: WAIT - a group may take it");
		final AiFarm.Judgement part = AiFarmSafe.judged(mobs, 28, true, z -> z == 307 ? 29 : 0, z -> 0);
		check((part.verdict() == AiFarm.Verdict.MOBS) && part.fit().equals(List.of(quiet)) && (AiFarmSafe.judged(mobs, 45, false, z -> 0, z -> 0) == mobs), "the open rows stay in their order; nothing left out - the same verdict");
		final AiFarm.Judgement wait = new AiFarm.Judgement(AiFarm.Verdict.MARKET, List.of(), "a bot sells it");
		check(AiFarmSafe.judged(wait, 20, false, z -> 0, z -> 0) == wait, "another verdict passes as it is");
		check(AiFarm.DEATHS_MAX == 1, "one death ends the session of a lone bot");
		final AiFarm.Session s = new AiFarm.Session(1, "x", null, Set.of(), 0, 0, 1);
		check((AiFarm.restOf(s, AiFarm.End.DANGER) == AiFarm.FARM_PAUSE_MS) && (AiFarm.restOf(s, AiFarm.End.AWAY) == AiFarm.FARM_RETRY_MS), "after a death the item rests two hours (an interruption - 15 minutes as before)");
		check(AiData.zoneAggro(307) == 29, "the KB: the aggressive monsters of the Windy Hill place are of 29 (" + AiData.zoneAggro(307) + ")");
	}

	static void quests()
	{
		System.out.println("G the quests for money");
		check(AiQuestWork.moneyOnly(16, false, false) && AiQuestWork.moneyOnly(60, false, false), "from 16 a quest for money and experience alone is not taken");
		check(!AiQuestWork.moneyOnly(15, false, false), "below 16 - as before");
		check(!AiQuestWork.moneyOnly(40, true, false) && !AiQuestWork.moneyOnly(40, false, true), "a useful one (shots, a lacking reward, recipes / parts / materials, a player's word) and one begun are done");
	}

	static void raids()
	{
		System.out.println("H the raids");
		check((AiRaid.neededGrade(19) == 0) && (AiRaid.neededGrade(20) == 1) && (AiRaid.neededGrade(39) == 1) && (AiRaid.neededGrade(40) == 2) && (AiRaid.neededGrade(52) == 3) && (AiRaid.neededGrade(62) == 4), "the grade of a boss: D from 20, C from 40, B from 52, A from 62");
		final int[] bodyD = {1, 1, 0, 0, 0};
		final int[] bodyHalf = {1, 0, 0, 0, 0};
		final int[] allD = {1, 1, 1, 0, 0};
		final int[] jewels = {0, 0, 0, 0, 0};
		check(AiRaidGather.gearFits(1, false, false, 1, bodyD, jewels, false, false, 3) && !AiRaidGather.gearFits(1, false, false, 1, bodyHalf, jewels, false, false, 3) && !AiRaidGather.gearFits(1, false, false, 0, bodyD, jewels, false, false, 3), "a damage dealer: the weapon and the body armor of the boss's grade");
		check(AiRaidGather.gearFits(1, false, true, 0, jewels, jewels, false, false, 3), "a healer, a buffer, a summoner - as they are");
		check(AiRaidGather.gearFits(1, true, false, 1, allD, jewels, false, false, 3) && !AiRaidGather.gearFits(1, true, false, 0, allD, jewels, false, false, 3) && !AiRaidGather.gearFits(1, true, false, 1, bodyD, jewels, false, false, 3), "the tank: the weapon, the body and most of the armor of the grade");
		check(AiRaidGather.memberFits(43, 40, true, 2) && !AiRaidGather.memberFits(42, 40, true, 2) && AiRaidGather.memberFits(28, 25, false, 0) && !AiRaidGather.memberFits(27, 25, false, 0), "every member 3 levels above the boss");
		check(AiRaidGather.bossFits(40, 43) && !AiRaidGather.bossFits(41, 43) && AiRaidGather.bossFits(25, 30) && !AiRaidGather.bossFits(26, 30), "the boss: 3 levels below the squad's average from 40, 5 below it");
		check(AiRaidGather.moreSquads(13, 1) && !AiRaidGather.moreSquads(12, 1) && !AiRaidGather.moreSquads(30, AiRaidGather.SQUADS_MAX), "one more squad while the kill takes over 12 minutes by the estimate, four squads at most");
		check(AiRaidGather.strongEnough(20) && !AiRaidGather.strongEnough(20.5), "over 20 minutes by the estimate - not this boss");
		check(AiRaidGather.postponed(95, 30, 31, 7, 8) && !AiRaidGather.postponed(95, 30, 32, 7, 7) && !AiRaidGather.postponed(95, 30, 30, 7, 10) && !AiRaidGather.postponed(80, 30, 30, 7, 7) && !AiRaidGather.postponed(-1, 0, 30, 0, 7), "a boss that kept over 80 % waits for 2 levels or 3 members more");
		check(AiRaidGather.postponed(95, 30, 31, 0, 20), "an old lesson without the size: only the level counts");
		check(AiRaidGather.RECHECK_MS == 3_600_000L, "a call that made no squad looks again in an hour");
		check(AiRaidGather.minSeats(9, false) == 6, "a squad of 6 at least (as before)");
	}

	static void hooks(String project) throws Exception
	{
		System.out.println("I the hooks, by the text of the sources");
		final Path src = Path.of(project, "src", "aibots");
		final String trip = Files.readString(src.resolve("AiTrip.java"), StandardCharsets.UTF_8);
		final String bot = Files.readString(src.resolve("AiBot.java"), StandardCharsets.UTF_8);
		final String manager = Files.readString(src.resolve("AiBotManager.java"), StandardCharsets.UTF_8);
		final String buffs = Files.readString(src.resolve("AiBuffs.java"), StandardCharsets.UTF_8);
		final String quest = Files.readString(src.resolve("AiQuest.java"), StandardCharsets.UTF_8);
		final String raid = Files.readString(src.resolve("AiRaid.java"), StandardCharsets.UTF_8);
		final String farm = Files.readString(src.resolve("AiFarm.java"), StandardCharsets.UTF_8);
		final String deal = Files.readString(src.resolve("AiGearDeal.java"), StandardCharsets.UTF_8);
		final String brain = Files.readString(src.resolve("AiBrain.java"), StandardCharsets.UTF_8);
		final String pack = Files.readString(src.resolve("AiFarmPack.java"), StandardCharsets.UTF_8);
		check(pack.contains("if (!mayCall(f.bot(), f.now()) || !AiFarmSafe.mayFarm(f.level(), f.canSpoil().getAsBoolean()))"), "AiFarmPack.tooHard: a young bot without Spoil calls no group for the farm");
		check(trip.contains("_bot.getSupply().paid(AiSupply.thriftCost(snap, rates, plan.supplies()));"), "AiTrip: the trip's list is taken off the allowance");
		check(trip.contains("_crystalSale = AiCrystalWork.plansSale(this, _bot, me);") && trip.contains("if (!AiCrystalWork.sells(this, _bot, me))"), "AiTrip SHOP: the pieces to break for sale after the shopping");
		check(bot.contains("_supply.lavish((p.getPvpFlag() > 0) || AiRaid.busy(this) || AiSiege.busy(this) || AiSignsDungeon.busy(this));"), "AiBot: no thrift in PvP, at a raid, a siege, in the catacombs");
		check(bot.contains("|| savesBlessed(player)))"), "AiBot: a thrifty mystic fires the plain spiritshots first");
		check(brain.contains("(AiThrift.on(s) ? AiThrift.RES_CARRY : AiRevive.RES_CARRY)") && brain.contains("(budget >= BUFF_POTION_BUDGET) && !AiThrift.on(s)"), "AiBrain.planTrip: the scrolls and the speed potions of a thrifty bot");
		check(manager.indexOf("bot.getBuffs().mateAsk(requester, text)") < manager.indexOf("bot.getBuffs().playerBuffLine(speaker, text, mind)"), "AiBotManager: a mate's buff by name is heard before the buff deal");
		check(buffs.contains("final List<Slot> asked = mates(seller, buyer) ? AiBuffAsk.asked(buyer.getName(), System.currentTimeMillis()) : List.of();"), "AiBuffs.plan: what a mate asked for by name comes first");
		check(quest.contains("AiQuestWork.moneyOnly(level, milestone || wanted || (cq != null) || (p.id() == _suggested), (qs != null) && qs.isStarted())"), "AiQuest.choose: the quests for money alone are left out");
		check(raid.contains("if (AiRaidReview.postponed(clanId, b.getId(), avg, squad.size()))") && raid.contains("AiRaidGather.moreSquads(killMinutes(r, boss), r.squads.size())") && raid.contains("!AiRaidGather.strongEnough(killMinutes(r, boss))"), "AiRaid: the postponed boss, the squads by the estimate of the kill");
		check(raid.contains("s.set(\"raidAt\", (now - RAID_GAP_MS) + AiRaidGather.RECHECK_MS);") && raid.contains("if ((chief != null) && (liveCaller != null))"), "AiRaid: a call without a squad is silent and looks again in an hour");
		check(farm.contains("return AiFarmSafe.judged(verdict(itemId, level, canSpoil, mobCap, zoneOk, id -> questSource(id, level), id -> AiMarket.offered(id) > 0), level, canSpoil, AiData::zoneAggro, AiFarmSafe::farmersIn);"), "AiFarm: every live verdict goes through the safe farm");
		check(deal.contains("return decideD(p.luxury() > slotMoney(g, s) ? new Prices(p.gm(), p.merchant(), p.market(), p.craft()) : p, means(s), occasion(g, s));"), "AiGearDeal.deal: a D piece by its own rule");
		check(deal.contains("if (waitsForBody(slot, price, bodySaving))") && deal.contains("final boolean meanwhile = body(slot) && (wanted != null) && AiCraftGrade.armorMeanwhile(s.level(), wanted.grade(), slot, planned[slotIndex]);") && deal.contains("bodySaving = Math.max(bodySaving, deals.get(wanted.id()).price());"), "AiGearDeal.pickBuys: the body first and a piece meanwhile");
	}

	public static void main(String[] args) throws Exception
	{
		prices();
		thrift();
		crystals();
		buffs();
		gear();
		farm();
		quests();
		raids();
		hooks(args[0]);
		System.out.println(bad == 0 ? "ALL OK, " + ok + " checks" : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
