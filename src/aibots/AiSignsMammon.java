/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0101 (owner quiz 23.12: "the whole range of the Merchant of Mammon for the bot's plan; the Black Marketeer when it pays, not only when
 * the adena is short"): what a bot buys for its Ancient Adena and when it goes to the Black Marketeer of Mammon. The rules only - AiSignsTrade
 * (body) gives the bot's facts ({@link Bot}), the datapack lines (AiSignsTrade.Line) and the Market facts, and makes the purchases.
 * The Merchant of Mammon (multisell 311132501): enchant scrolls of the grade the bot wears (with the Blank Scrolls of the dungeons), the crystals
 * and gemstones A / S its craft goal still lacks or its crafted shots burn, a Blessed Scroll of Resurrection when it carries no resurrection
 * scroll; each only when the AA price (1 AA = 1 adena, as the Market lots of AiSignsTrade) is not above the cheapest adena way (a town
 * merchant, the counter, the Market at the reference price) or there is no adena way. The dyes (no henna in the module) and the Blessed Scroll
 * of Escape (no path of the module reads it) are never bought - nothing of the bot uses them.
 * The Black Marketeer of Mammon: the Ancient Adena for adena 1:1 (its button "SevenSigns 7") when the adena is urgently short or when the AA
 * over the plan lies idle and the Market does not take it ({@value #STALE_LOT_H} h unsold); its list 310922001 (a weapon with a special
 * ability + AA -> the plain weapon, the enchant kept) only when the worn weapon's ability is useless for the bot and a fitting ability of the
 * Blacksmith of Mammon is ready in the bag (AiSignsTrade puts it in on the next visit). Its list 310922002 (400 000 adena -> Ancient Book:
 * Divine Inspiration) is not used: no path of the module learns a skill from a book.
 * Logic (CLAUDE.md 2.3): no Mobius core call - the KB (AiData, AiSupply), AiShotKit / AiMarket prices, AiCraft.saScore.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The plan of the Merchant of Mammon ({@link #merchant}), the special ability taken off at the Black Marketeer ({@link #saSwap}) and the AA
 * changed into adena there ({@link #blackMarket}); every pick carries its reason for the log line "MAMMON buy ... because ...".
 */
final class AiSignsMammon
{
	/** The Black Marketeer's list: a weapon with a special ability + AA -> the plain weapon (datapack multisell 310922001, maintainEnchantment). */
	static final int LIST_BLACK_SA = 310922001;
	/** Kept on the bot besides the planned purchases (AA). */
	static final int AA_RESERVE = 20_000;
	/** The adena is "urgently short" below this (adena) - the Black Marketeer changes the AA up to {@value #URGENT_TOP} adena in the bag. */
	static final int URGENT_ADENA = 20_000;
	static final int URGENT_TOP = 50_000;
	/** At least this much AA lies idle over the plan before it is changed at the Black Marketeer (AA). */
	static final int MIN_IDLE_AA = 10_000;
	/** An AA lot of the bot unsold this long (a day at x3, a day at x1.5 - AiSignsTrade.marketTick): the Market does not take it (hours). */
	static final int STALE_LOT_H = 48;
	static final long STALE_LOT_MS = STALE_LOT_H * 60 * 60_000L;
	/** Enchant scrolls of one kind the bot keeps in the bag (pieces). */
	static final int SCROLL_KEEP = 3;
	/** The crystals of the crafted shots: enough for this many crafts (one tick of the step CRYSTALLIZE - AiShotKit.CRAFTS_PER_TICK). */
	static final int SHOT_CRAFTS = AiShotKit.CRAFTS_PER_TICK;
	/** Blessed Scrolls of Resurrection kept when the bot carries no resurrection scroll at all (pieces). */
	static final int RES_KEEP = 1;
	private static final Pattern SCROLL = Pattern.compile("^Scroll: Enchant (Weapon|Armor) \\(Grade ([DCBAS])\\)$");

	/**
	 * What the rules need of a bot (filled by AiSignsTrade from the live character).
	 * @param weaponGrade the grade of the worn weapon (AiData.GRADES index; 0 - none / No grade)
	 * @param armorGrade the grade of the worn body armor (0 - none / No grade)
	 * @param bag item -> count in the bag (not worn)
	 * @param goal item -> count the craft goal still lacks (AiBrain.Wish.missing)
	 * @param shotCrystal the crystal of the shots the bot crafts (AiShotKit), -1 - none
	 * @param shotCrystalPerCraft that crystal a craft of the shots takes
	 * @param resScrolls the resurrection scrolls of any kind it carries
	 */
	record Bot(int level, int weaponGrade, int armorGrade, Map<Integer, Integer> bag, Map<Integer, Integer> goal, int shotCrystal, int shotCrystalPerCraft, int resScrolls)
	{
		int has(int itemId)
		{
			return bag.getOrDefault(itemId, 0);
		}
	}

	/** One purchase of the plan: the line, how many times, what (for the bot's diary, Russian), why (for the log, English). */
	record Pick(AiSignsTrade.Line line, int times, String what, String because)
	{
	}

	private AiSignsMammon()
	{
	}

	// ---------------------------------------------------------------- the Merchant of Mammon

	/** @return the enchant scroll's kind and grade: {"Weapon" | "Armor", grade index}, or {@code null} - not an enchant scroll of the list */
	static Object[] scroll(int itemId)
	{
		final Matcher m = SCROLL.matcher(AiSupply.name(itemId));
		return m.matches() ? new Object[]
		{
			m.group(1),
			AiData.GRADES.indexOf(m.group(2))
		} : null;
	}

	/**
	 * How many of the line's product the bot wants for its plan, and why (English, for the log); {@code null} - not wanted (and why not is
	 * the line's own business: the dyes, the escape scroll).
	 */
	static Object[] want(Bot b, int product)
	{
		final Object[] sc = scroll(product);
		if (sc != null)
		{
			final boolean weapon = "Weapon".equals(sc[0]);
			final int grade = (Integer) sc[1];
			if ((grade <= 0) || (grade != (weapon ? b.weaponGrade() : b.armorGrade())))
			{
				return null;
			}
			final int n = SCROLL_KEEP - b.has(product);
			return n > 0 ? new Object[]
			{
				n,
				"enchants the worn " + (weapon ? "weapon" : "armor") + " of grade " + AiData.GRADES.get(grade) + ", keeps " + SCROLL_KEEP
			} : null;
		}
		int n = 0;
		String why = null;
		final int goal = b.goal().getOrDefault(product, 0);
		if (goal > 0)
		{
			n = goal;
			why = "the craft goal lacks " + goal;
		}
		if ((product == b.shotCrystal()) && (b.shotCrystalPerCraft() > 0))
		{
			final int shots = (SHOT_CRAFTS * b.shotCrystalPerCraft()) - b.has(product);
			if (shots > n)
			{
				n = shots;
				why = "the crafted shots burn it (" + SHOT_CRAFTS + " crafts)";
			}
		}
		if ((product == AiRevive.BLESSED_RES_SCROLL) && (b.resScrolls() <= 0))
		{
			n = RES_KEEP;
			why = "carries no resurrection scroll";
		}
		return n > 0 ? new Object[]
		{
			n,
			why
		} : null;
	}

	/**
	 * The crystal of the weapon's shots when the bot crafts them (AiShotKit: the GM shop closed, nobody sells the shots of the grade) and how
	 * many of it one craft takes.
	 * @param weaponGrade the grade of the worn weapon (AiData.GRADES index)
	 * @return {crystal id, per craft}; {-1, 0} - the shots are bought, not crafted
	 */
	static int[] shotCrystal(AiBrain.Profile p, int weaponGrade)
	{
		if (p == null)
		{
			return new int[]
			{
				-1,
				0
			};
		}
		final int shot = AiBrain.shotFor(p, weaponGrade);
		final AiData.Recipe r = AiBrain.shotGrade(shot) >= 1 ? AiBrain.shotRecipe(shot) : null;
		final int crystal = AiShotKit.crystalOf(r);
		if ((r == null) || (crystal < 0) || !AiShotKit.gate(AiGmShop.open(), r.grade(), AiShotKit.buyPrice(shot) > 0))
		{
			return new int[]
			{
				-1,
				0
			};
		}
		int per = 0;
		for (int[] ing : r.ingredients())
		{
			per += ing[0] == crystal ? ing[1] : 0;
		}
		return new int[]
		{
			crystal,
			per
		};
	}

	/**
	 * The cheapest adena way to the item for a bot now: a town merchant or the counter (AiShotKit.buyPrice), else the Market at the reference
	 * price while a bot offers it (AiMarket.offered); -1 - no adena way.
	 */
	static int adenaPrice(int itemId)
	{
		final int shop = AiShotKit.buyPrice(itemId);
		if (shop > 0)
		{
			return shop;
		}
		return AiMarket.offered(itemId) > 0 ? AiSupply.price(itemId) : -1;
	}

	/**
	 * The purchases at the Merchant of Mammon for the bot's plan, in the order of the list's kinds: the enchant scrolls (the weapon's first -
	 * they share the Blank Scrolls), then the crystals / gemstones (the goal, the shots), then the resurrection scroll. A line goes in when the
	 * bot wants its product ({@link #want}), holds the other ingredients (the Blank Scrolls) for at least one after the lines before it, and the
	 * AA a piece is not above the adena way ({@code adenaPrice}; below 0 - none).
	 * The AA itself is not checked here (AiSignsTrade.pick spends it in this order).
	 * @param lines the lines of multisell 311132501
	 * @param adenaPrice item -> adena a piece the cheapest other way (see {@link #adenaPrice}), -1 - none
	 */
	static List<Pick> merchant(Bot b, List<AiSignsTrade.Line> lines, IntUnaryOperator adenaPrice)
	{
		final List<Pick> scrolls = new ArrayList<>();
		final List<Pick> goods = new ArrayList<>();
		final List<Pick> last = new ArrayList<>();
		final Map<Integer, Integer> left = new HashMap<>(b.bag());
		final List<AiSignsTrade.Line> ordered = new ArrayList<>();
		for (AiSignsTrade.Line l : lines)
		{
			final Object[] sc = scroll(l.product());
			if ((sc != null) && "Weapon".equals(sc[0]))
			{
				ordered.add(l);
			}
		}
		for (AiSignsTrade.Line l : lines)
		{
			if (!ordered.contains(l))
			{
				ordered.add(l);
			}
		}
		for (AiSignsTrade.Line l : ordered)
		{
			final int product = l.product();
			final int each = Math.max(1, l.products().getOrDefault(product, 1));
			final Object[] w = want(b, product);
			if ((w == null) || (l.aa() <= 0))
			{
				continue;
			}
			int times = ((Integer) w[0] + each - 1) / each;
			for (Map.Entry<Integer, Integer> ing : l.ingredients().entrySet())
			{
				if ((ing.getKey() != AiSignsTrade.AA) && (ing.getValue() > 0))
				{
					times = Math.min(times, left.getOrDefault(ing.getKey(), 0) / ing.getValue());
				}
			}
			if (times <= 0)
			{
				continue;
			}
			final int adena = adenaPrice.applyAsInt(product);
			final long aaEach = l.aa() / (long) each;
			final boolean gem = (product == AiCrystalWork.GEM_A) || (product == AiCrystalWork.GEM_S); // ADR-1010 (owner 30.12): for adena only without AA.
			if (!gem && (adena >= 0) && (aaEach > adena))
			{
				continue; // The adena way is cheaper - the AA waits for a better line or the Market.
			}
			for (Map.Entry<Integer, Integer> ing : l.ingredients().entrySet())
			{
				if (ing.getKey() != AiSignsTrade.AA)
				{
					left.merge(ing.getKey(), -(times * ing.getValue()), Integer::sum);
				}
			}
			final String because = w[1] + ", " + aaEach + " AA a piece " + (adena < 0 ? "(no adena way)" : (aaEach > adena ? "(a gem - AA first) against " : "<= ") + adena + " adena");
			final Pick p = new Pick(l, times, "купить " + AiSupply.name(product) + (times > 1 ? " x" + (times * each) : ""), because);
			(scroll(product) != null ? scrolls : product == AiRevive.BLESSED_RES_SCROLL ? last : goods).add(p);
		}
		final List<Pick> out = new ArrayList<>(scrolls);
		out.addAll(goods);
		out.addAll(last);
		return out;
	}

	/**
	 * How many times a line of the plan is bought with the AA left (AiSignsTrade.pick spends the plan in its order): as many as wanted and paid
	 * for, 0 - none (no AA).
	 * @param aaEach the AA one time of the line costs (below 1 counts as 1)
	 * @param left the AA (with the stones' worth) not yet spent by the lines before it
	 */
	static int fitTimes(int aaEach, int times, long left)
	{
		return (int) Math.max(0, Math.min(times, Math.max(0, left) / Math.max(1, aaEach)));
	}

	// ---------------------------------------------------------------- the Black Marketeer of Mammon

	/**
	 * The special ability taken off the worn weapon at the Black Marketeer: its ability is useless for the bot - AiCraft.saScore gives it no
	 * more than to an ability the bot's kind does not know at all (a mage's ability on a fighter, a fighter's on a mage) - and a Blacksmith of
	 * Mammon ability of the plain weapon that scores above that is ready: its crystal and gems in the bag.
	 * @return the ready ability (its {@code weapon()} - the plain weapon the Black Marketeer gives), {@code null} - keep the weapon as it is
	 */
	static AiData.Bestow saSwap(int weaponId, boolean mage, String kind, IntUnaryOperator bag)
	{
		final AiData.Bestow now = AiData.bestowOf(weaponId);
		final boolean bow = "BOW".equals(kind);
		final boolean dagger = "DAGGER".equals(kind);
		final int useless = AiCraft.saScore("", mage, bow, dagger); // The score of an ability unknown to the bot's kind.
		// ADR-0101 (lead): only an ability of the other kind comes off (a caster's on a fighter, a fighter's on a caster) - one AiCraft.saScore
		// does not know (Wild Blow, Blessed Body, Critical Slow, HP Regeneration, Miser) may be good, 210 000 AA are not spent on a guess.
		final boolean otherKind = (now != null) && (AiCraft.saScore(now.sa(), !mage, false, false) > AiCraft.saScore("", !mage, false, false));
		if ((now == null) || (AiCraft.saScore(now.sa(), mage, bow, dagger) > useless) || !otherKind)
		{
			return null;
		}
		AiData.Bestow best = null;
		int bestScore = useless;
		for (AiData.Bestow b : AiData.bestowFor(now.weapon()))
		{
			final int score = AiCraft.saScore(b.sa(), mage, bow, dagger);
			if (b.mammon() && (score > bestScore) && (bag.applyAsInt(b.crystal()) > 0) && (bag.applyAsInt(b.gem()) >= b.gems()))
			{
				best = b;
				bestScore = score;
			}
		}
		return best;
	}

	/**
	 * The line of the Black Marketeer's list ({@link #LIST_BLACK_SA}) that takes the worn weapon's useless ability off for a ready fitting one
	 * ({@link #saSwap}) - the list has the C, B and A weapons only; {@code null} - none.
	 */
	static AiSignsTrade.Line saSwapLine(List<AiSignsTrade.Line> black, int weaponId, boolean mage, String kind, IntUnaryOperator bag)
	{
		final AiData.Bestow swap = saSwap(weaponId, mage, kind, bag);
		if (swap != null)
		{
			for (AiSignsTrade.Line l : black)
			{
				if (l.ingredients().containsKey(weaponId) && (l.product() == swap.weapon()))
				{
					return l;
				}
			}
		}
		return null;
	}

	/**
	 * The AA the bot changes into adena at the Black Marketeer now (1:1): urgently short of adena (below {@value #URGENT_ADENA}, at least 1 000
	 * AA) - up to {@value #URGENT_TOP} adena in the bag, as before ADR-0101; else the AA over the plan, the Market lots and the reserve
	 * ({@value #AA_RESERVE}), at least {@value #MIN_IDLE_AA}, when an AA lot of the bot has stood unsold {@value #STALE_LOT_H} h - the Market
	 * does not take it; else 0.
	 * @param planned the AA the plan of the visit spends
	 * @param listed the AA of the bot's Market lots (still in its bag)
	 * @param oldestLotMs the age of its oldest AA lot (ms), -1 - none
	 */
	static int blackMarket(int adena, int aa, int planned, int listed, long oldestLotMs)
	{
		if ((adena < URGENT_ADENA) && (aa >= 1000))
		{
			return Math.min(aa, Math.max(0, URGENT_TOP - adena));
		}
		final long idle = (long) aa - planned - listed - AA_RESERVE;
		return (oldestLotMs >= STALE_LOT_MS) && (idle >= MIN_IDLE_AA) ? (int) Math.min(Integer.MAX_VALUE, idle) : 0;
	}

	/** @return why the Black Marketeer changes {@code amount} AA (English, for the log line) */
	static String blackMarketWhy(int adena, int amount)
	{
		return adena < URGENT_ADENA ? "the adena is urgently short (" + adena + " < " + URGENT_ADENA + ")" : String.format(Locale.ROOT, "%d AA lie idle over the plan and the Market has not taken an AA lot in %d h", amount, STALE_LOT_H);
	}
}
