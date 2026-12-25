/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 06.12 - the consumables between the bots (Core 05.12, split out of AiSupply on Core 06.12 - the file limit, CLAUDE.md 3.3):
 * a bot short of a consumable asks its party and its clan (sold at the reference price or given), the spare of a donor, the danger of
 * a party (a supply run waits for it), the lots of the Market cheaper than the town.
 * User 25.12 ("may borrow from a clanmate to go and buy the consumables for an hour ahead, and pay the debt back as it farms"): the loan
 * for an hour of consumables - who lends, the record of the debt, the repayment in parts.
 * Logic file: no core calls - getters of Player; the deals go through AiSocial (giveItem, giveAdena, say), AiMeet and AiBazaar (take).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/** Core 05.12 (user quiz 05.12): the consumables of the party, the clan and the Market - see {@link AiSupply}. */
final class AiSupplyShare
{
	private static final Logger LOGGER = Logger.getLogger(AiSupplyShare.class.getName());

	private AiSupplyShare()
	{
	}

	// ---------------------------------------------------------------- party and clan

	/** Core 07.12 (user quiz 07.12: "may share once, 10-30 % of its current stock at random"): the share of the donor's stock, percent. */
	static final int SHARE_MIN_PCT = 10;
	static final int SHARE_MAX_PCT = 30;
	/**
	 * Core 07.12 ("once"): ms a donor of an item does not give it again, a bot that got it by a share does not give it on, and a donor
	 * does not ask its own for it (it goes to a merchant) - the 06-07.12 run: Fenka gave Fenis 3 130 Beast Soulshots and asked them back 4 s later.
	 */
	static final long SHARE_PAUSE_MS = 30 * 60_000L;
	/** Core 07.12: "name|item" -> until (ms): the bot gave the item / got the item by a share. In memory only. */
	private static final Map<String, Long> GAVE = new ConcurrentHashMap<>();
	private static final Map<String, Long> GOT = new ConcurrentHashMap<>();

	/**
	 * How much of a consumable a bot of the party / clan gives: Core 07.12 (user quiz 07.12) - a random {@value #SHARE_MIN_PCT}-
	 * {@value #SHARE_MAX_PCT} % of what it holds now (was: all above 3 h of its own use - an empty meter gave the whole stock away).
	 */
	static int spareOf(Player p, int itemId)
	{
		return share(p.getInventory().getInventoryItemCount(itemId, -1), sharePercent());
	}

	/** Core 07.12: a random share, {@value #SHARE_MIN_PCT}..{@value #SHARE_MAX_PCT} % both included. */
	static int sharePercent()
	{
		return SHARE_MIN_PCT + Rnd.get((SHARE_MAX_PCT - SHARE_MIN_PCT) + 1);
	}

	/** Core 07.12: {@code percent} % of {@code have}, rounded down; nothing held - 0. */
	static int share(long have, int percent)
	{
		return have <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, (have * Math.max(0, percent)) / 100);
	}

	/** Core 07.12: the bot may give the item now - it has not given it and not got it by a share for {@value #SHARE_PAUSE_MS} ms. */
	static boolean mayGive(String name, int itemId, long now)
	{
		return !paused(GAVE, name, itemId, now) && !paused(GOT, name, itemId, now);
	}

	/** Core 07.12: the bot may ask its party / clan for the item now - it has not given it for {@value #SHARE_PAUSE_MS} ms. */
	static boolean mayAsk(String name, int itemId, long now)
	{
		return !paused(GAVE, name, itemId, now);
	}

	/** Core 07.12: {@code donor} gave {@code asker} the item at {@code now} - both are paused for it ({@link #mayGive}, {@link #mayAsk}). */
	static void noteShare(String donor, String asker, int itemId, long now)
	{
		GAVE.values().removeIf(until -> until <= now);
		GOT.values().removeIf(until -> until <= now);
		GAVE.put(donor + "|" + itemId, now + SHARE_PAUSE_MS);
		GOT.put(asker + "|" + itemId, now + SHARE_PAUSE_MS);
	}

	private static boolean paused(Map<String, Long> map, String name, int itemId, long now)
	{
		final Long until = map.get(name + "|" + itemId);
		return (until != null) && (until > now);
	}

	/**
	 * Core 06.12b: the farthest a donor may stand from the asker (3D distance, game units) - {@code AiSocial.giveItem} and
	 * {@code AiSocial.giveAdena} refuse a hand-over farther than 150, so a donor beyond it is never chosen.
	 */
	static final int HAND_OVER_RANGE = 150;

	/** Core 06.12b: a candidate donor as numbers only - its spare of the item and its 3D distance to the asker. */
	record Offer(int spare, double distance)
	{
	}

	/**
	 * Core 06.12b (user quiz 06.12, "only the ones near"): the order to ask the donors in - only those within {@link #HAND_OVER_RANGE} with
	 * at least {@code minSpare}, the most spare first; an equal spare - the nearer first, then the earlier in the list. @return indices into
	 * {@code offers}, empty when nobody near has enough
	 */
	static int[] donorOrder(List<Offer> offers, int minSpare)
	{
		final List<Integer> idx = new ArrayList<>();
		for (int i = 0; i < offers.size(); i++)
		{
			final Offer o = offers.get(i);
			if ((o.distance() <= HAND_OVER_RANGE) && (o.spare() >= minSpare))
			{
				idx.add(i);
			}
		}
		idx.sort((a, b) ->
		{
			final Offer x = offers.get(a);
			final Offer y = offers.get(b);
			if (x.spare() != y.spare())
			{
				return Integer.compare(y.spare(), x.spare());
			}
			if (Double.compare(x.distance(), y.distance()) != 0)
			{
				return Double.compare(x.distance(), y.distance());
			}
			return Integer.compare(a, b);
		});
		final int[] out = new int[idx.size()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = idx.get(i);
		}
		return out;
	}

	/**
	 * User 05.12 round 2: a bot short of a consumable asks its party and its clan first - sold at the reference price when the asker can pay
	 * twice that, else as a gift. Core 06.12b (user quiz 06.12): only a bot standing near ({@link #HAND_OVER_RANGE}) gives, the one with the
	 * most to spare first; a hand-over that fails - the next one; nobody near with enough - the asker asks in the chat. Core 07.12 (user
	 * quiz 07.12): a donor gives {@link #spareOf} once - for {@value #SHARE_PAUSE_MS} ms it does not give the item again nor ask for it, and
	 * the receiver does not give it on. @return how many it got
	 */
	static int askShare(AiBot asker, Player me, AiSupply.Line l)
	{
		final int need = Math.max(0, l.target() - l.have());
		final long now = System.currentTimeMillis();
		if ((need <= 0) || !mayAsk(me.getName(), l.itemId(), now))
		{
			return 0; // Core 07.12: it gave this item away lately - a merchant, not the party.
		}
		final Set<Player> people = new HashSet<>();
		if (me.isInParty())
		{
			people.addAll(me.getParty().getMembers());
		}
		if (me.getClan() != null)
		{
			for (AiBot b : AiClan.bots(me.getClan()))
			{
				if (b.getPlayer() != null)
				{
					people.add(b.getPlayer());
				}
			}
		}
		final List<Player> players = new ArrayList<>();
		final List<Offer> offers = new ArrayList<>();
		for (Player p : people)
		{
			final AiBot b = p == me ? null : AiBotManager.getInstance().getBot(p.getName());
			if ((b == null) || p.isDead() || !b.isSpawned() || AiCompanion.serving(b))
			{
				continue; // A live player is asked in words only. Companion (09.12, owner quiz): on service she is no supply donor.
			}
			if (!mayGive(p.getName(), l.itemId(), now))
			{
				continue; // Core 07.12: gave it or got it by a share lately - once.
			}
			final double distance = p.calculateDistance3D(me);
			if (distance > HAND_OVER_RANGE)
			{
				continue; // Too far to hand over (AiSocial.giveItem) - not counted at all.
			}
			players.add(p);
			offers.add(new Offer(spareOf(p, l.itemId()), distance));
		}
		final ChatType where = me.isInParty() ? ChatType.PARTY : ChatType.CLAN;
		for (int i : donorOrder(offers, Math.max(1, l.urgentBelow())))
		{
			final Player donor = players.get(i);
			final int n = Math.min(need, offers.get(i).spare());
			final long sum = (long) n * l.price();
			final boolean pays = me.getAdena() >= (sum * 2);
			final int got = AiSocial.giveItem(donor, me, l.itemId(), n);
			if (got <= 0)
			{
				continue; // Busy in a deal, moved away - the next one.
			}
			noteShare(donor.getName(), me.getName(), l.itemId(), System.currentTimeMillis());
			if (pays)
			{
				AiSocial.giveAdena(me, donor, (int) Math.min(Integer.MAX_VALUE, (long) got * l.price()));
			}
			AiSocial.say(donor, where, pays ? pick("держи " + got + " " + AiSupply.name(l.itemId()) + ", по " + l.price(), "скинул " + got + ", с тебя " + ((long) got * l.price())) : pick("держи " + got + " " + AiSupply.name(l.itemId()) + ", потом сочтёмся", "бери " + got + ", не надо денег"));
			asker.event("supply", "взял" + asker.getPersona().g("", "а") + " у " + donor.getName() + " " + AiSupply.name(l.itemId()) + " x" + got + (pays ? " за " + ((long) got * l.price()) + " адены" : " в подарок"));
			LOGGER.info("AiBot: " + asker.getName() + " got " + AiSupply.name(l.itemId()) + " x" + got + " from " + donor.getName() + (pays ? " for " + ((long) got * l.price()) + " adena" : " as a gift") + ".");
			return got;
		}
		if (me.isInParty() || (me.getClan() != null))
		{
			AiSocial.say(me, where, pick("у кого есть " + AiSupply.name(l.itemId()) + "? куплю по " + l.price(), "кончаются " + AiSupply.name(l.itemId()) + ", продайте кто может", "нужны " + AiSupply.name(l.itemId()) + " - есть у кого лишние?"));
		}
		return 0;
	}

	/** The party is in serious danger: a member (alive, near) below half HP or the bot itself under attack - nobody leaves now. */
	static boolean partyInDanger(AiBot bot, Player me)
	{
		if (bot.isUnderAttack())
		{
			return true;
		}
		if (!me.isInParty())
		{
			return false;
		}
		for (Player m : me.getParty().getMembers())
		{
			if ((m != me) && !m.isDead() && (m.calculateDistance3D(me) < 3000) && (m.getCurrentHp() < (m.getMaxHp() * 0.5)))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- a loan for an hour of consumables (user 25.12)

	/** Keys of the career map of the persona (data\\aibots\\memory), written by this class only: what the bot owes... */
	static final String DEBT_KEY = "supply.debt";
	/** ...and what its clanmates owe it ("name:adena;name:adena") - the mirror of their {@link #DEBT_KEY}: the memory of the lender tells it too. */
	static final String LENT_KEY = "supply.lent";
	/** Purposes of the meetings of AiMeet: {@link #handed} knows its own by them. */
	static final String LOAN = "в долг на расходники";
	static final String REPAY = "возврат долга за расходники";
	/** The bot asks its clan for a loan at most this often, ms. */
	static final long LOAN_ASK_MS = 10 * 60_000L;
	/** A lender at most this far (2D): they walk to each other within AiMeet.MEET_MS (AiRescue takes its donors from as far). */
	static final int LOAN_RANGE = 15_000;
	/** So many of the nearest clanmates with the money are looked at closely (a snapshot of the bag each). */
	private static final int LENDERS_ASKED = 3;
	/** The lender this near - the debtor goes to pay. */
	static final int REPAY_RANGE = 3_000;
	/** A part paid back is at least this share of the loan (1 / n), or all that is left. */
	static final int REPAY_PARTS = 4;
	private static final long REPAY_CHECK_MS = 60_000L;
	/** The lender is not in the game (deleted): the debt is forgotten this long after the loan, ms. */
	static final long LENDER_GONE_MS = 7 * 24 * 3_600_000L;
	/** Every change of a debt: the two sides are written together. */
	private static final Object BOOK = new Object();
	/** Bot name -> when it may ask for a loan again / looks at its debt again, ms. In memory only. */
	private static final Map<String, Long> ASK_LOAN = new ConcurrentHashMap<>();
	private static final Map<String, Long> CHECK_DEBT = new ConcurrentHashMap<>();

	/** What a bot owes a clanmate: to whom, how much is left of the loan and when it was given (ms). */
	record Debt(String lender, long left, long total, long since)
	{
		String text()
		{
			return lender + "|" + left + "|" + total + "|" + since;
		}

		/** @return the debt written by {@link #text}, or {@code null} - none, or not readable */
		static Debt of(String text)
		{
			final String[] f = text == null ? new String[0] : text.split("\\|");
			if ((f.length != 4) || f[0].isBlank())
			{
				return null;
			}
			try
			{
				final Debt d = new Debt(f[0], Long.parseLong(f[1]), Long.parseLong(f[2]), Long.parseLong(f[3]));
				return d.left() > 0 ? d : null;
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}

		/** The same debt after {@code paid} adena; {@code null} - paid off. */
		Debt after(long paid)
		{
			final long rest = left - Math.max(0, paid);
			return rest > 0 ? new Debt(lender, rest, total, since) : null;
		}
	}

	/** Pure: the mirror of the lender ({@link #LENT_KEY}) with what {@code borrower} owes now; 0 - its entry goes. */
	static String lent(String text, String borrower, long left)
	{
		final Map<String, Long> all = new LinkedHashMap<>(lentOf(text));
		all.remove(borrower);
		if (left > 0)
		{
			all.put(borrower, left);
		}
		final StringBuilder sb = new StringBuilder();
		all.forEach((k, v) -> sb.append(sb.length() == 0 ? "" : ";").append(k).append(':').append(v));
		return sb.toString();
	}

	/** Pure: borrower -> adena of {@link #LENT_KEY}; an unreadable entry is left out. */
	static Map<String, Long> lentOf(String text)
	{
		final Map<String, Long> all = new LinkedHashMap<>();
		for (String e : (text == null ? "" : text).split(";"))
		{
			final int at = e.indexOf(':');
			if ((at > 0) && e.substring(at + 1).matches("\\d{1,18}"))
			{
				all.put(e.substring(0, at), Long.parseLong(e.substring(at + 1)));
			}
		}
		return all;
	}

	/**
	 * Pure: the adena a lender can part with: what is left in its bag after the road, its own consumables to the full stock and the part of
	 * its profession fund the bank does not hold.
	 */
	static long spareAdena(long adena, long travelReserve, long ownStock, long professionFund, long bank)
	{
		return adena - Math.max(0, travelReserve) - Math.max(0, ownStock) - Math.max(0, professionFund - Math.max(0, bank));
	}

	/**
	 * Pure: what the debtor pays now. {@code free} - its adena after the road and an hour of its own consumables: all of the debt when that
	 * is twice as much, else half of it - at least a {@value #REPAY_PARTS}th of the loan a time; 0 - it farms on.
	 */
	static long payment(Debt d, long free)
	{
		if (free >= (d.left() * 2))
		{
			return d.left();
		}
		final long part = Math.min(d.left(), free / 2);
		return part >= Math.max(1, d.total() / REPAY_PARTS) ? part : 0;
	}

	/** What the bot owes, or {@code null}. */
	static Debt debt(AiBot bot)
	{
		return Debt.of(bot.getPersona().career(DEBT_KEY, ""));
	}

	/** A bot that lives on its own money: not the companion, not a bot of a laboratory, not a pupil of the academy. */
	private static boolean ownPurse(AiBot b, Player p)
	{
		return !AiCompanion.is(b.getName()) && !AiCompanion.serving(b) && !AiCraftLab.isLab(b.getName()) && !AiQuestLab.is(b.getName()) && (p.getClan() != null) && AiClanCore.may(p, AiClanCore.ClanPart.LOAN);
	}

	/**
	 * The bot has no money for an hour of consumables: it asks its clan for exactly what is missing; the nearest clanmate that keeps its own
	 * profession fund and stock after giving agrees and they meet ({@link AiMeet}, a real trade). One debt at a time.
	 * @return {@code true} - a lender is on its way
	 */
	static boolean borrow(AiBot bot, Player me, AiSupply.Line low, long lack, long now)
	{
		if ((lack <= 0) || (lack > Integer.MAX_VALUE) || (me.getKarma() > 0) || (now < ASK_LOAN.getOrDefault(bot.getName(), 0L)) || !ownPurse(bot, me) || bot.getRescue().holds())
		{
			return false;
		}
		final Debt old = debt(bot);
		if (old != null)
		{
			return false; // One loan at a time.
		}
		ASK_LOAN.put(bot.getName(), now + LOAN_ASK_MS);
		final int sum = (int) lack;
		AiSocial.say(me, ChatType.CLAN, pick("одолжите кто " + sum + " на расходники? верну, как нафармлю", "не хватает " + sum + " адены на час фарма, займёт кто? отдам частями", "мне бы " + sum + " в долг - " + AiSupply.name(low.itemId()) + " купить, верну"));
		final AiBot lender = lender(bot, me, sum);
		if (lender == null)
		{
			log(bot, "a loan of " + sum + " adena for an hour of consumables: nobody of the clan can lend");
			return false;
		}
		AiSocial.say(lender.getPlayer(), ChatType.CLAN, pick(bot.getName() + ", займу " + sum + ", иду к тебе", "есть у меня " + sum + ", " + bot.getName() + ", давай навстречу", bot.getName() + ", держись, несу " + sum + ". вернёшь, как сможешь"));
		log(bot, "a loan of " + sum + " adena for an hour of consumables: " + lender.getName() + " lends, " + (int) me.calculateDistance2D(lender.getPlayer()) + " away");
		log(lender, "lends " + sum + " adena to " + bot.getName() + " for consumables");
		AiMeet.start(bot, lender, sum, LOAN);
		return true;
	}

	/** The nearest clanmate that is free, near and rich enough ({@link #spareAdena}); not one in debt itself or saving for its weapon. */
	private static AiBot lender(AiBot bot, Player me, int sum)
	{
		final List<AiBot> near = new ArrayList<>();
		for (AiBot b : AiClan.bots(me.getClan()))
		{
			final Player p = b.getPlayer();
			if ((b != bot) && (p != null) && b.isSpawned() && (p.getAdena() >= sum) && (p.getKarma() <= 0) && (p.calculateDistance2D(me) <= LOAN_RANGE) && ownPurse(b, p) && free(b, p) && (debt(b) == null))
			{
				near.add(b);
			}
		}
		near.sort(java.util.Comparator.comparingDouble(b -> distance(b, me)));
		for (AiBot b : near.subList(0, Math.min(LENDERS_ASKED, near.size())))
		{
			final Player p = b.getPlayer();
			if (p == null)
			{
				continue;
			}
			final AiBrain.Snapshot s = AiSocial.snapshot(p, 0, Set.of());
			if (!AiGearDeal.weaponBehind(s) && (spareAdena(s.adena(), s.travelReserve(), AiSupply.cost(s, b.getSupply().rates(), Integer.MAX_VALUE), s.professionFund(), s.bank()) >= sum))
			{
				return b;
			}
		}
		return null;
	}

	private static double distance(AiBot b, Player to)
	{
		final Player p = b.getPlayer();
		return p == null ? Double.MAX_VALUE : p.calculateDistance2D(to);
	}

	/** Free to walk to somebody: on its own, no order, no trip, no deal, no meeting, no quest being rescued. */
	private static boolean free(AiBot b, Player p)
	{
		return !p.isInParty() && !b.getRescue().holds() && b.getGroup().freeForQuestPack(p);
	}

	/**
	 * AiMeet and {@link #repayTick}: {@code got} adena went from {@code donor} to {@code receiver}; a loan or a repayment is written on both
	 * sides and thanked for in words of its own. @return {@code false} - another purpose, nothing done
	 */
	static boolean handed(AiBot donor, AiBot receiver, int got, String purpose)
	{
		final boolean loan = LOAN.equals(purpose);
		if ((!loan && !REPAY.equals(purpose)) || (got <= 0))
		{
			return false;
		}
		final AiBot debtor = loan ? receiver : donor;
		final AiBot lender = loan ? donor : receiver;
		final long left;
		synchronized (BOOK)
		{
			final Debt old = debt(debtor);
			if (!loan && ((old == null) || !old.lender().equals(lender.getName())))
			{
				return false;
			}
			final Debt d = loan ? new Debt(lender.getName(), got, got, System.currentTimeMillis()) : old.after(got);
			left = d == null ? 0 : d.left();
			debtor.getPersona().setCareer(DEBT_KEY, d == null ? "" : d.text());
			lender.getPersona().setCareer(LENT_KEY, lent(lender.getPersona().career(LENT_KEY, ""), debtor.getName(), left));
		}
		final AiPersona d = debtor.getPersona();
		final AiPersona l = lender.getPersona();
		if (loan)
		{
			AiSocial.sayNear(lender.getPlayer(), pick("Держи " + got + ", вернёшь, как нафармишь.", "Вот " + got + " на расходники. Не горит, отдашь частями."));
			AiSocial.sayNear(debtor.getPlayer(), pick("Спасибо, " + lender.getName() + "! Верну с фарма.", "Выручил" + l.g("", "а") + ". Отдам частями, как пойдёт адена."));
			d.remember(lender.getName() + " занял" + l.g("", "а") + " мне " + got + " адены на расходники - надо вернуть", lender.getName());
			d.adjust(lender.getName(), 5, 5, null);
			l.remember("занял" + l.g("", "а") + " " + debtor.getName() + " " + got + " адены на расходники", debtor.getName());
			debtor.getGroup().restock(); // With the money - to town, not in ten minutes.
		}
		else
		{
			AiSocial.sayNear(debtor.getPlayer(), left > 0 ? pick("Возвращаю часть: " + got + ", осталось " + left + ".", "Держи " + got + " в счёт долга, ещё " + left + " за мной.") : pick("Держи " + got + ", мы в расчёте. Спасибо!", "Вот остаток, " + got + ". Больше ничего не " + d.g("должен", "должна") + "."));
			AiSocial.sayNear(lender.getPlayer(), left > 0 ? pick("Принял" + l.g("", "а") + ", спасибо.", "Ок, остальное не горит.") : pick("В расчёте.", "Приятно иметь дело."));
			l.remember(debtor.getName() + " вернул" + d.g("", "а") + " " + got + " адены долга" + (left > 0 ? ", осталось " + left : ", всё отдал" + d.g("", "а")), debtor.getName());
			l.adjust(debtor.getName(), left > 0 ? 1 : 5, left > 0 ? 1 : 5, null);
		}
		debtor.event("supply", loan ? "занял" + d.g("", "а") + " у " + lender.getName() + " " + got + " адены на расходники" : "вернул" + d.g("", "а") + " " + lender.getName() + " " + got + " адены долга" + (left > 0 ? ", осталось " + left : ""));
		lender.event("supply", loan ? "занял" + l.g("", "а") + " " + debtor.getName() + " " + got + " адены" : debtor.getName() + " вернул" + d.g("", "а") + " " + got + " адены долга" + (left > 0 ? ", осталось " + left : ""));
		log(debtor, (loan ? "LOAN: got " + got + " adena from " + lender.getName() : "REPAID " + got + " adena to " + lender.getName()) + ", owes " + left);
		log(lender, (loan ? "LOAN: gave " + got + " adena to " + debtor.getName() : "REPAID: got " + got + " adena from " + debtor.getName()) + ", is owed " + left);
		LOGGER.info("AiBot: " + debtor.getName() + (loan ? " borrowed " : " paid back ") + got + " adena " + (loan ? "from " : "to ") + lender.getName() + " for consumables, owes " + left + ".");
		return true;
	}

	/**
	 * AiGroup.slowTick: the debtor pays a part of its debt ({@link #payment}) when the lender is next to it, or goes to one that is near
	 * and free. @return {@code true} - it goes to the lender now
	 */
	static boolean repayTick(AiBot bot, Player me, long now)
	{
		if (now < CHECK_DEBT.getOrDefault(bot.getName(), 0L))
		{
			return false;
		}
		CHECK_DEBT.put(bot.getName(), now + REPAY_CHECK_MS);
		final Debt d = debt(bot);
		if ((d == null) || me.isDead())
		{
			return false;
		}
		final AiBot lender = AiBotManager.getInstance().getBot(d.lender());
		if (lender == null)
		{
			if ((now - d.since()) > LENDER_GONE_MS)
			{
				synchronized (BOOK)
				{
					bot.getPersona().setCareer(DEBT_KEY, "");
				}
				log(bot, "the lender " + d.lender() + " is no more - the debt of " + d.left() + " adena is forgotten");
			}
			return false;
		}
		final Player lp = lender.getPlayer();
		if ((lp == null) || !lender.isSpawned() || lp.isDead() || (me.calculateDistance3D(lp) > REPAY_RANGE) || bot.isUnderAttack() || lender.isUnderAttack())
		{
			return false;
		}
		final AiBrain.Snapshot s = AiSocial.snapshot(me, 0, Set.of());
		final int pay = (int) Math.min(Integer.MAX_VALUE, payment(d, (long) s.adena() - s.travelReserve() - AiSupply.cost(s, bot.getSupply().rates(), AiSupply.PARTY_STOCK_MIN)));
		if (pay <= 0)
		{
			return false;
		}
		if (me.calculateDistance3D(lp) <= HAND_OVER_RANGE)
		{
			handed(bot, lender, AiSocial.giveAdena(me, lp, pay), REPAY);
			return false;
		}
		if (!free(bot, me) || !free(lender, lp))
		{
			return false; // In a party or busy: at the next chance.
		}
		log(bot, "goes to pay back " + pay + " of " + d.left() + " adena to " + lender.getName());
		AiMeet.start(lender, bot, pay, REPAY);
		return true;
	}

	static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "SUPPLY", text);
		}
	}

	// ---------------------------------------------------------------- the Market

	/**
	 * User 05.12 round 1 ("they buy on the Market"): per-unit adena lots of the item at most {@code maxUnit} each (the GM shop's or the
	 * merchant's price - the Market only when it is cheaper), the cheapest first, from the bag's {@code budget}. @return how many bought
	 */
	static int buyOnMarket(AiBot bot, Player me, int itemId, int count, int maxUnit, long budget)
	{
		if ((count <= 0) || (maxUnit <= 1) || (budget <= 0))
		{
			return 0;
		}
		final List<AiBazaar.Lot> lots = new ArrayList<>();
		for (AiBazaar.Lot lot : AiBazaar.lotsFor(bot.getName()))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || !lot.perUnit || (lot.ownerId == me.getObjectId()) || !lot.visibleTo(me.getName()))
			{
				continue;
			}
			for (AiBazaar.Line line : lot.lines)
			{
				if ((line.itemId == itemId) && (line.unitAdena > 0) && line.unitItems.isEmpty() && (line.unitAdena < maxUnit))
				{
					lots.add(lot);
					break;
				}
			}
		}
		lots.sort((a, b) -> Long.compare(unit(a, itemId), unit(b, itemId)));
		int bought = 0;
		long money = budget;
		for (AiBazaar.Lot lot : lots)
		{
			if (bought >= count)
			{
				break;
			}
			final int[] avail = AiBazaar.available(lot);
			final int[] q = new int[lot.lines.size()];
			int n = 0;
			for (int i = 0; i < q.length; i++)
			{
				final AiBazaar.Line line = lot.lines.get(i);
				if ((line.itemId == itemId) && (line.unitAdena > 0) && line.unitItems.isEmpty() && (n == 0))
				{
					n = (int) Math.min(Math.min(count - bought, avail[i]), money / line.unitAdena);
					q[i] = Math.max(0, n);
				}
			}
			if (n <= 0)
			{
				continue;
			}
			final AiBazaar.Result res = AiBazaar.take(me, lot.id, q);
			if (res.ok())
			{
				bought += n;
				money -= (long) n * unit(lot, itemId);
				bot.event("market", "купил" + bot.getPersona().g("", "а") + " на рынке у " + lot.owner + ": " + AiSupply.name(itemId) + " x" + n + " по " + unit(lot, itemId));
			}
		}
		return bought;
	}

	private static long unit(AiBazaar.Lot lot, int itemId)
	{
		for (AiBazaar.Line line : lot.lines)
		{
			if (line.itemId == itemId)
			{
				return line.unitAdena;
			}
		}
		return Long.MAX_VALUE;
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}
}
