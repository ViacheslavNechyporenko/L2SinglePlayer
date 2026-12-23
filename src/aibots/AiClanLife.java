/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (clans, user quizzes 18.11): the clan in a bot's own day - its share into the treasury, gear for clanmates (gift or
 * "to wear until you get your own"), loans, the leader's errand (clan warehouse, the bots' GM shop, the village master), titles,
 * clan discounts, and the clan duties of the stages (raid, siege, war hunt, revenge) in its tick. Only getters of the core here;
 * actions through AiClanCore / AiSocial.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillLearn;

/**
 * A member's clan life (ARCHITECTURE 18zc).
 * <ul>
 * <li><b>Share</b> - at the warehouse keeper of every town trip: 5-20 % of the money earned since the last share (honor and the
 * friendship with the leader more, greed less), more while the clan saves for a goal; a loan is paid back from it.</li>
 * <li><b>Gear</b> - spare gear (D and up, not an upgrade for itself) goes into the clan warehouse: a gift to the clan, or (greedy)
 * "lent" - the borrower returns it when he gets a better one. A member takes from the clan warehouse what is better than his own.</li>
 * <li><b>Leader's errand</b> (AiClan.Errand): adena out of the clan warehouse, the eggs / level items / mana potions in the GM shop
 * (bots only, AiClan.ITEM_PRICE / MANA_PRICE), the clan level and the clan skills at a village master.</li>
 * </ul>
 */
final class AiClanLife
{
	/** Bag adena a member keeps for itself before any share: level x this + a base. */
	private static final int RESERVE_PER_LEVEL = 1000;
	private static final int RESERVE_BASE = 30_000;
	private static final int MANA_PER_BISHOP = 15;
	private static final String MARK = "clanMark";
	/** ADR-0058 (owner quiz 13.12): the 2nd profession - the core graduates an academy pupil at it (Player#setPlayerClass). */
	static final int GRADUATION_CLASS_LEVEL = 2;
	/**
	 * ADR-0058: bot name (lower case) -> id of the clan whose academy it is in. Memory only: filled at joining the academy and on every
	 * tick while the bot is a pupil, so after a server restart it is back from the first tick.
	 */
	private static final Map<String, Integer> ACADEMY = new ConcurrentHashMap<>();

	/** ADR-0058: how a pupil left the academy, if he did. */
	enum AcademyExit
	{
		NONE,
		GRADUATED,
		EXPELLED
	}

	private AiClanLife()
	{
	}

	// ---------------------------------------------------------------- tick (AiBot)

	/**
	 * Every tick of the bot before the party logic: a live player's clan invitation, then a clan duty (raid, siege, war hunt,
	 * revenge, pressure) drives the bot. @return {@code true} while a duty drives it
	 */
	static boolean tick(AiBot bot, Player p)
	{
		if ((p == null) || p.isDead())
		{
			return false;
		}
		final Player inviter = AiClanCore.pendingClanInvite(p);
		if (inviter != null)
		{
			AiClanRecruit.answerPlayerInvite(bot, p, inviter);
		}
		final Player allyInviter = AiClanCore.pendingAllyInvite(p);
		if (allyInviter != null)
		{
			AiClanWar.answerAllyInvite(bot, p, allyInviter);
		}
		academyWatch(bot, p);
		if (!AiClanCore.may(p, AiClanCore.ClanPart.DUTY))
		{
			return false; // ADR-0058 (owner quiz 13.12): an academy pupil - no raid, siege, war or clan duty drives him; he levels like any bot.
		}
		return AiSiege.botTick(bot, p) || AiRaid.botTick(bot, p) || AiClanWar.botTick(bot, p) || AiClanRecruit.botTick(bot, p);
	}

	// ---------------------------------------------------------------- ADR-0058 (owner quiz 13.12): the academy

	/**
	 * ADR-0058 (pure, harness): how a pupil left the academy. The core graduates him itself at the 2nd profession (Player#setPlayerClass:
	 * the clan's reputation, out of the clan); out of the clan before it - he was expelled.
	 * @param wasPupil the bot was a pupil of an academy at the last look
	 * @param inClan the bot is in a clan now
	 * @param classLevel the level of its class now (0 base, 1 first profession, 2 second)
	 */
	static AcademyExit academyExit(boolean wasPupil, boolean inClan, int classLevel)
	{
		if (!wasPupil || inClan)
		{
			return AcademyExit.NONE;
		}
		return classLevel >= GRADUATION_CLASS_LEVEL ? AcademyExit.GRADUATED : AcademyExit.EXPELLED;
	}

	/**
	 * ADR-0058: remembers a pupil and notices him out of the academy - graduated (the clan's log, the bot's event, no "the clan does
	 * not take back for 2 h", and at once it asks back as a full member) or expelled (the usual leaving).
	 */
	static void academyWatch(AiBot bot, Player p)
	{
		final String key = bot.getName().toLowerCase(Locale.ROOT);
		if (AiClanCore.isAcademy(p))
		{
			ACADEMY.put(key, p.getClanId());
			return;
		}
		final Integer clanId = ACADEMY.remove(key);
		if (clanId == null)
		{
			return;
		}
		final AcademyExit exit = academyExit(true, p.getClan() != null, p.getPlayerClass().level());
		if (exit == AcademyExit.NONE)
		{
			return; // In a clan, not a pupil any more - nothing to notice.
		}
		final AiClan.State s = AiClan.state(clanId);
		final Clan clan = AiClanCore.clan(clanId);
		final String clanName = clan != null ? clan.getName() : (s != null ? s.name : "");
		if (exit == AcademyExit.EXPELLED)
		{
			if ((s != null) && s.joined.containsKey(bot.getName()))
			{
				onLeft(s, bot.getName(), "исключили из академии клана");
			}
			return;
		}
		final String line = "выпустил" + bot.getPersona().g("ся", "ась") + " из академии клана " + clanName;
		if ((p.getTitle() != null) && AiClan.isClanTitle(p.getTitle()))
		{
			AiClanCore.title(p, "");
		}
		if (s != null)
		{
			s.log(bot.getName() + " " + line);
			forget(s, bot.getName());
		}
		bot.getPersona().setCareer(MARK, "");
		bot.event("clan", line);
		if (clan != null)
		{
			bot.getPersona().remember(line, AiClanCore.leaderName(clan));
			if (s != null)
			{
				AiClanRecruit.askBack(bot, s);
			}
		}
	}

	/** While AiCombat drives the body: the raid roles' quick actions (re-aggro, Frenzy), the mana potions in a siege and at a raid. */
	static void inFight(AiBot bot, Player p)
	{
		if ((p == null) || p.isDead())
		{
			return;
		}
		AiRaid.inFight(bot, p);
		AiSiege.inFight(bot, p); // Core 26.11: the seal reader, the threat to our reader, an enemy lifting its dead - first.
		// Core 27.11f (user quiz 27.11, round 7): every class drinks a mana potion below 20 % MP in a siege and at a raid boss (was: Bishops).
		if ((AiSiege.busy(bot) || AiRaid.busy(bot)) && AiRaid.manaLow(p))
		{
			AiRaid.drinkMana(p);
		}
	}

	/** Slow tick (with the bot's PvP / rival ticks): enemies on the location, pressure, helping clanmates. */
	static void slowTick(AiBot bot, Player p)
	{
		if ((p == null) || p.isDead())
		{
			return;
		}
		AiClanWar.scan(bot, p);
		AiClanRecruit.slowTick(bot, p);
	}

	// ---------------------------------------------------------------- titles

	static void titles(AiClan.State s, Clan clan)
	{
		final long now = System.currentTimeMillis();
		String treasurer = "";
		long top = 0;
		for (Map.Entry<String, Long> e : s.given.entrySet())
		{
			if (e.getValue() > top)
			{
				top = e.getValue();
				treasurer = e.getKey();
			}
		}
		for (AiBot b : AiClan.bots(clan))
		{
			final Player p = b.getPlayer();
			final String cur = p.getTitle() == null ? "" : p.getTitle();
			if (!cur.isEmpty() && !AiClan.isClanTitle(cur))
			{
				continue; // A store title or the GM's - not ours.
			}
			final String n = b.getName();
			String t;
			if (AiClan.isLeader(s, n))
			{
				t = clan.getCastleId() > 0 ? "Lord" : "Leader";
			}
			else if (s.isOfficer(n))
			{
				t = "Officer";
			}
			else if ((now - s.joined.getOrDefault(n, 0L)) < 6 * 3_600_000L)
			{
				t = "Recruit";
			}
			else if (n.equals(treasurer) && (top >= 500_000))
			{
				t = "Treasurer";
			}
			else if (s.num(AiClanWar.KILLS + n, 0) >= 10)
			{
				t = "War Veteran";
			}
			else if (s.num(AiClanRecruit.REVENGE + n, 0) >= 3)
			{
				t = "Avenger";
			}
			else if (s.num(AiRaid.RAIDS + n, 0) >= 3)
			{
				t = "Raider";
			}
			else if (s.num(AiSiege.SIEGES + n, 0) >= 2)
			{
				t = "Siege Hero";
			}
			else
			{
				t = "Member";
			}
			AiClanCore.title(p, t);
		}
	}

	// ---------------------------------------------------------------- the town trip (AiTrip CLAN_WH / CLAN_SHOP / CLAN_MASTER)

	/** The leader's errand starts a town trip. @return the reason, or {@code null} */
	static String tripNeed(AiBot bot)
	{
		final AiClan.State s = AiClan.stateOf(bot.getName());
		final AiClan.Errand e = s == null ? null : s.errand;
		if ((e == null) || !AiClan.isLeader(s, bot.getName()))
		{
			return null;
		}
		if (gmShopOnly(e) && !AiGmShop.open())
		{
			// T1 (owner 14.12): an errand of GM shop purchases only while the shop is closed - dropped, no trip for it.
			AiClan.errandDone(s, bot, "ГМ-шоп закрыт - не купил: " + e.why);
			return null;
		}
		return "дела клана: " + e.why;
	}

	/** The errand waited 20+ min - the leader goes without the hourly limit of trips. */
	static boolean errandUrgent(AiBot bot)
	{
		final AiClan.State s = AiClan.stateOf(bot.getName());
		final AiClan.Errand e = s == null ? null : s.errand;
		return (e != null) && AiClan.isLeader(s, bot.getName()) && ((System.currentTimeMillis() - e.created) > 20 * 60_000L);
	}

	private static AiClan.Errand myErrand(AiBot bot)
	{
		final AiClan.State s = AiClan.stateOf(bot.getName());
		return (s != null) && AiClan.isLeader(s, bot.getName()) ? s.errand : null;
	}

	/** Something to do at a warehouse keeper for the clan. */
	static boolean whWork(AiBot bot)
	{
		final Player p = bot.getPlayer();
		return (p != null) && (p.getClan() != null) && (AiClan.stateOf(p) != null);
	}

	/**
	 * At a warehouse keeper: the leader's withdrawal, the share, loans, the common stock and the gear by the queue (AiClanStock), mana
	 * potions for the Bishops.
	 * @return lines for the journal
	 */
	static List<String> doWh(AiBot bot, Player me, Npc keeper)
	{
		return doWh(bot, me, keeper, null);
	}

	/**
	 * ADR-0088: {@link #doWh(AiBot, Player, Npc)} with the merchants in reach - the clan's treasury may order a piece for
	 * the first of the dressing queue (AiClanFund; the trip step CLAN_GEAR buys it).
	 * @param town the merchants in reach of this town and what the bot buys itself on this trip; {@code null} - no orders
	 */
	static List<String> doWh(AiBot bot, Player me, Npc keeper, AiClanFund.Town town)
	{
		final List<String> done = new ArrayList<>();
		final Clan clan = me.getClan();
		final AiClan.State s = AiClan.stateOf(me);
		if ((clan == null) || (s == null))
		{
			return done;
		}
		final AiClan.Errand e = myErrand(bot);
		if ((e != null) && !e.withdrawn && e.learn)
		{
			// Eggs dropped by raid bosses and kept in the clan warehouse are used before buying new ones.
			for (Map.Entry<Integer, Integer> b : new ArrayList<>(e.buy.entrySet()))
			{
				final Item stock = AiClanCore.warehouse(clan).getItemByItemId(b.getKey());
				if ((stock != null) && (AiClanCore.takeItem(me, stock.getObjectId(), b.getValue(), keeper) != null))
				{
					final int have = (int) me.getInventory().getInventoryItemCount(b.getKey(), -1);
					final int left = Math.max(0, b.getValue() - have);
					e.withdraw -= (long) (b.getValue() - left) * e.prices.getOrDefault(b.getKey(), AiClan.ITEM_PRICE);
					if (left == 0)
					{
						e.buy.remove(b.getKey());
					}
					else
					{
						e.buy.put(b.getKey(), left);
					}
					done.add("взял" + bot.getPersona().g("", "а") + " из склада клана " + AiClan.itemName(b.getKey()) + " (с владыки)");
				}
			}
		}
		if ((e != null) && !e.withdrawn)
		{
			final int need = (int) Math.max(0, e.withdraw - Math.max(0, me.getAdena() - 50_000));
			final int got = need > 0 ? AiClanCore.takeAdena(me, need, keeper) : 0;
			e.withdrawn = true;
			if (got > 0)
			{
				done.add("взял из казны клана " + AiClan.fmt(got) + " на " + e.why);
				s.log(bot.getName() + " взял из казны " + AiClan.fmt(got) + ": " + e.why);
			}
		}
		AiRaid.depositLoot(bot, me, keeper, done);
		share(bot, me, s, clan, keeper, done);
		AiClanStock.visit(bot, me, s, clan, keeper, town, done); // ADR-0088: the common stock, the gear down the line, the treasury's order.
		mana(bot, me, s, clan, keeper, done);
		loan(bot, me, s, clan, keeper, done);
		return done;
	}

	private static void share(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, List<String> done)
	{
		if (!AiClanCore.may(me, AiClanCore.ClanPart.SHARE))
		{
			return; // ADR-0058 (owner quiz 13.12): an academy pupil pays neither the entry share nor the regular ones.
		}
		final long wealth = me.getAdena() + me.getWarehouse().getAdena();
		final String raw = bot.getPersona().career(MARK, "");
		long mark;
		try
		{
			mark = raw.isEmpty() ? -1 : Long.parseLong(raw);
		}
		catch (NumberFormatException ex)
		{
			mark = -1;
		}
		if (myErrand(bot) != null)
		{
			bot.getPersona().setCareer(MARK, Long.toString(wealth));
			return;
		}
		if (mark < 0)
		{
			// First visit since joining: an entry share of the savings for a young clan (levels 0-4 need adena), then from now on.
			if (clan.getLevel() < 5)
			{
				final int entry = (int) Math.min(500_000, wealth * share(bot, s, clan) * 0.5);
				if (entry >= 10_000)
				{
					if (me.getAdena() < (entry + 50_000))
					{
						AiSocial.withdraw(me, AiClanCore.ADENA, (entry + 50_000) - me.getAdena(), keeper);
					}
					final int put = AiClanCore.putAdena(me, entry, keeper);
					if (put > 0)
					{
						s.given.merge(bot.getName(), (long) put, Long::sum);
						s.dirty = true;
						AiClan.merit(s, bot.getName(), Math.max(2, put / 40_000), "вступительный взнос " + AiClan.fmt(put));
						done.add("внёс" + bot.getPersona().g("", "ла") + " в казну молодого клана " + AiClan.fmt(put) + " из сбережений");
						s.log(bot.getName() + " внёс" + bot.getPersona().g("", "ла") + " в казну " + AiClan.fmt(put) + " из сбережений");
					}
				}
			}
			bot.getPersona().setCareer(MARK, Long.toString(me.getAdena() + me.getWarehouse().getAdena()));
			return;
		}
		final long income = Math.max(0, wealth - mark);
		double part = income * share(bot, s, clan);
		final long treasury = AiClanCore.treasury(clan);
		if (!s.goal.isEmpty() && (treasury < s.goalCost) && (bot.getPersona().traits().honor() > 0.5))
		{
			final int members = Math.max(1, clan.getMembersCount());
			part += Math.min(income * 0.1, (s.goalCost - treasury) / (double) members); // A goal to reach - a bit more.
		}
		final long loanDue = s.loans.getOrDefault(bot.getName(), 0L);
		if (loanDue > 0)
		{
			part += Math.min(loanDue, income * 0.1);
		}
		final int reserve = (me.getLevel() * RESERVE_PER_LEVEL) + RESERVE_BASE;
		final int amount = (int) Math.min(part, Math.max(0, me.getAdena() - reserve));
		if (amount >= 1000)
		{
			final int put = AiClanCore.putAdena(me, amount, keeper);
			if (put > 0)
			{
				synchronized (s)
				{
					s.given.merge(bot.getName(), (long) put, Long::sum);
					if (loanDue > 0)
					{
						final long repaid = Math.min(loanDue, put);
						if ((loanDue - repaid) <= 0)
						{
							s.loans.remove(bot.getName());
						}
						else
						{
							s.loans.put(bot.getName(), loanDue - repaid);
						}
					}
				}
				s.dirty = true;
				AiClan.merit(s, bot.getName(), Math.max(1, put / 50_000), "взнос в казну " + AiClan.fmt(put));
				done.add("скинул" + bot.getPersona().g("", "а") + " в казну клана " + AiClan.fmt(put));
				if (put >= 200_000)
				{
					s.log(bot.getName() + " скинул" + bot.getPersona().g("", "а") + " в казну " + AiClan.fmt(put));
				}
			}
		}
		bot.getPersona().setCareer(MARK, Long.toString(me.getAdena() + me.getWarehouse().getAdena()));
	}

	/** 5-20 % (user 18.11): honor and friendship with the leader more, greed less; leader and officers a bit more. */
	static double share(AiBot bot, AiClan.State s, Clan clan)
	{
		final AiPersona.Traits t = bot.getPersona().traits();
		final double friend = (bot.getPersona().affinity(AiClanCore.leaderName(clan)) + 50) / 150.0;
		double x = (t.honor() * 0.45) + (Math.max(0, Math.min(1, friend)) * 0.25) + ((1 - t.greed()) * 0.3);
		if (AiClan.isChief(s, bot.getName()))
		{
			x += 0.15;
		}
		// ADR-0088 (owner quiz 20.12): while the clan dresses its own on the treasury's money the shares are higher.
		return AiClanFund.share(0.05 + (0.15 * Math.max(0, Math.min(1, x))), AiClanFund.dressing(s));
	}

	/**
	 * Mana potions: a Bishop takes up to {@value #MANA_PER_BISHOP} from the clan's stock. Core 27.11f (user quiz 27.11, round 7: every bot
	 * buys and drinks them): a non-Bishop keeps his own (was: put them into the clan warehouse for the Bishops).
	 */
	private static void mana(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, List<String> done)
	{
		final Item potions = me.getInventory().getItemByItemId(AiClanCore.MANA_POTION);
		final boolean bishop = AiRaid.isBishop(me);
		if (bishop)
		{
			final int have = potions == null ? 0 : potions.getCount();
			final Item stock = AiClanCore.warehouse(clan) == null ? null : AiClanCore.warehouse(clan).getItemByItemId(AiClanCore.MANA_POTION);
			if ((have < MANA_PER_BISHOP) && (stock != null) && (AiClanCore.takeItem(me, stock.getObjectId(), MANA_PER_BISHOP - have, keeper) != null))
			{
				done.add("взял" + bot.getPersona().g("", "а") + " зелья маны из склада клана (для рейдов и осад)");
			}
		}
	}

	/** A loan for gear from the treasury: the clan's nature decides (kind / honest yes, greedy only with interest - more back). */
	private static void loan(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, List<String> done)
	{
		if ((me.getLevel() < 40) || (me.getAdena() >= 100_000) || (s.loans.getOrDefault(bot.getName(), 0L) > 0) || (AiSocial.weaponGrade(me) >= AiBrain.gradeForLevel(me.getLevel())) || !AiClanCore.may(me, AiClanCore.ClanPart.LOAN))
		{
			return; // ADR-0058 (owner quiz 13.12): no loan to an academy pupil - he pays no shares to pay it back from.
		}
		final long treasury = AiClanCore.treasury(clan);
		final boolean fund = s.goal.equals("GEAR");
		if ((treasury < (fund ? 500_000 : 2_000_000)) || ((s.style == AiClan.Style.CRUEL) && (Math.random() > 0.2)))
		{
			return;
		}
		final int amount = (int) Math.min(fund ? 1_500_000 : 800_000, treasury / (fund ? 4 : 10));
		final int got = AiClanCore.takeAdena(me, amount, keeper);
		if (got <= 0)
		{
			return;
		}
		final long due = s.style == AiClan.Style.GREED ? (long) (got * 1.2) : got;
		s.loans.put(bot.getName(), due);
		s.dirty = true;
		s.log(bot.getName() + " взял в долг у казны " + AiClan.fmt(got) + " на снаряжение (вернуть " + AiClan.fmt(due) + ")");
		done.add("взял" + bot.getPersona().g("", "а") + " в долг у казны клана " + AiClan.fmt(got) + " на снаряжение");
		bot.getPersona().adjust(AiClanCore.leaderName(clan), 6, 4, "клан дал денег в долг");
	}

	/** The leader has GM shop purchases to make (T1, owner 14.12: none while the GM shop is closed - no CLAN_SHOP step). */
	static boolean shopWork(AiBot bot)
	{
		final AiClan.Errand e = myErrand(bot);
		return (e != null) && !e.bought && !e.buy.isEmpty() && AiGmShop.open();
	}

	/** T1: an errand that is GM shop purchases only (no clan level, no clan skills at a village master). */
	private static boolean gmShopOnly(AiClan.Errand e)
	{
		return !e.buy.isEmpty() && !e.levelUp && !e.learn;
	}

	/**
	 * ADR-0087 (owner quiz 19.12, round 5: "the level items at the Luxury trader"): with the GM shop closed a bot clan stopped at level 2
	 * (20 seats) - the items of the levels 3-5 were sold to the leader in the GM shop only. Now, while that shop is closed, the Luxury
	 * trader of Giran (AiTraders.LUXURY_NPC) sells them to the bot leader at the same AiClan.ITEM_PRICE. They are no goods of the Luxury
	 * list (traders.json) - a live player does not see them; the eggs of the clan skills and the mana stay goods of the GM shop only.
	 * @return the leader has such an item to buy in Giran (the trip goes there; the village master waits for the item)
	 */
	static boolean luxuryWork(AiBot bot)
	{
		final AiClan.Errand e = myErrand(bot);
		return (e != null) && luxuryPart(e.bought, e.buy.keySet(), AiGmShop.open());
	}

	/** ADR-0087 (pure): the errand has a clan level item to buy and the GM shop is closed. */
	static boolean luxuryPart(boolean bought, Set<Integer> buy, boolean shopOpen)
	{
		if (shopOpen || bought)
		{
			return false;
		}
		for (int id : buy)
		{
			if (AiClanCore.isLevelItem(id))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0087: the Luxury trader is not in reach - the errand ends for this time (the goal is chosen again; no trip after trip). */
	static void luxuryMissed(AiBot bot)
	{
		final AiClan.State s = AiClan.stateOf(bot.getName());
		final AiClan.Errand e = myErrand(bot);
		if ((s != null) && (e != null))
		{
			AiClan.errandDone(s, bot, "торговец Luxury не найден - не купил: " + e.why);
		}
	}

	/** ADR-0087: at the Luxury trader of Giran - the clan level items of the errand, nothing else. @return lines for the journal */
	static List<String> doLuxury(AiBot bot, Player me, Npc trader)
	{
		final List<String> done = new ArrayList<>();
		final AiClan.Errand e = myErrand(bot);
		if (e == null)
		{
			return done;
		}
		e.bought = true;
		for (Map.Entry<Integer, Integer> b : e.buy.entrySet())
		{
			if (!AiClanCore.isLevelItem(b.getKey()))
			{
				continue;
			}
			final int price = e.prices.getOrDefault(b.getKey(), AiClan.ITEM_PRICE);
			if (AiSocial.buyFromNpc(me, b.getKey(), b.getValue(), price, trader))
			{
				done.add("купил" + bot.getPersona().g("", "а") + " для клана у торговца Luxury " + AiClan.itemName(b.getKey()) + " x" + b.getValue() + " за " + AiClan.fmt((long) price * b.getValue()));
			}
		}
		return done;
	}

	/** At the GM shop: the errand's items (bots only - AiClan prices). @return lines for the journal */
	static List<String> doShop(AiBot bot, Player me, Npc shop)
	{
		final List<String> done = new ArrayList<>();
		final AiClan.Errand e = myErrand(bot);
		if (e == null)
		{
			return done;
		}
		e.bought = true;
		for (Map.Entry<Integer, Integer> b : e.buy.entrySet())
		{
			final int price = e.prices.getOrDefault(b.getKey(), AiClan.ITEM_PRICE);
			if (AiSocial.buyFromNpc(me, b.getKey(), b.getValue(), price, shop))
			{
				done.add("купил" + bot.getPersona().g("", "а") + " для клана " + AiClan.itemName(b.getKey()) + " x" + b.getValue() + " за " + AiClan.fmt((long) price * b.getValue()));
			}
		}
		if (!e.levelUp && !e.learn)
		{
			final AiClan.State s = AiClan.stateOf(me);
			if (s != null)
			{
				AiClan.errandDone(s, bot, String.join("; ", done));
			}
		}
		return done;
	}

	/** The leader has a level or skills to get at a village master. ADR-0087: not before the level item is bought in Giran. */
	static boolean masterWork(AiBot bot)
	{
		final AiClan.Errand e = myErrand(bot);
		return (e != null) && (e.levelUp || e.learn) && !luxuryPart(e.bought, e.buy.keySet(), AiGmShop.open());
	}

	/** At a village master: the clan level and the clan skills (the eggs bought in the GM shop). @return lines for the journal */
	static List<String> doMaster(AiBot bot, Player me, Npc master)
	{
		final List<String> done = new ArrayList<>();
		final AiClan.Errand e = myErrand(bot);
		final Clan clan = me.getClan();
		final AiClan.State s = AiClan.stateOf(me);
		if ((e == null) || (clan == null) || (s == null))
		{
			return done;
		}
		if (e.levelUp)
		{
			final int before = clan.getLevel();
			if (AiClanCore.levelUp(me))
			{
				done.add("поднял" + bot.getPersona().g("", "а") + " клан " + clan.getName() + " до " + clan.getLevel() + " уровня");
				AiClanTalk.event(s, clan, bot, "Ты только что поднял" + bot.getPersona().g("", "а") + " клан до " + clan.getLevel() + " уровня! Объяви это клану и поблагодари тех, кто скидывался.", "Клан теперь " + clan.getLevel() + " уровня! Спасибо всем, кто скидывался.");
				AiClanCore.announce("Клан " + clan.getName() + " достиг " + clan.getLevel() + " уровня.");
			}
			else
			{
				done.add("не смог" + bot.getPersona().g("", "ла") + " поднять клан с " + before + " уровня (не хватило SP, адены или людей)");
			}
		}
		if (e.learn)
		{
			final List<String> learned = new ArrayList<>();
			for (SkillLearn sk : AiClanCore.learnable(clan))
			{
				final int item = AiClanCore.skillItem(sk);
				if ((item > 0) && (me.getInventory().getInventoryItemCount(item, -1) > 0) && (clan.getReputationScore() >= sk.getLevelUpSp()))
				{
					final String why = AiClanCore.learn(me, sk, master);
					if (why == null)
					{
						learned.add(sk.getName() + " " + sk.getSkillLevel());
					}
				}
			}
			if (!learned.isEmpty())
			{
				done.add("клан выучил " + String.join(", ", learned));
				AiClanTalk.event(s, clan, bot, "Клан только что получил новые клановые благословения: " + String.join(", ", learned) + ". Объяви это клану, по характеру.", "Клан выучил " + String.join(", ", learned) + ". Скидывались не зря!");
			}
		}
		AiClan.errandDone(s, bot, done.isEmpty() ? "ничего не вышло" : String.join("; ", done));
		return done;
	}

	// ---------------------------------------------------------------- discounts (user 18.11: clanmates cheaper, buffs free)

	/** Price factor a bot seller gives a buyer: clanmates 0.7-0.9 (honor more), allies 0.9-0.95, others 1. */
	static double discount(Player seller, Player buyer)
	{
		if ((seller == null) || (buyer == null) || (seller.getClanId() <= 0))
		{
			return 1;
		}
		final AiBot b = AiClan.bot(seller.getName());
		final double honor = b == null ? 0.5 : b.getPersona().traits().honor();
		if (seller.getClanId() == buyer.getClanId())
		{
			return 0.9 - (0.2 * honor);
		}
		if ((seller.getAllyId() > 0) && (seller.getAllyId() == buyer.getAllyId()))
		{
			return 0.95 - (0.05 * honor);
		}
		return 1;
	}

	/** Buffs of a clanmate are free (user 18.11). */
	static boolean freeBuffs(Player seller, Player buyer)
	{
		return (seller != null) && (buyer != null) && (seller.getClanId() > 0) && (seller.getClanId() == buyer.getClanId());
	}

	// ---------------------------------------------------------------- membership changes

	/** A member left / was expelled: lent gear stays in the clan warehouse, the share mark resets. */
	static void onLeft(AiClan.State s, String name, String why)
	{
		forget(s, name);
		final AiBot b = AiClan.bot(name);
		if (b != null)
		{
			b.getPersona().setCareer(MARK, "");
			b.event("clan", why + " (" + s.name + ")");
		}
	}

	/** The clan forgets a member who is gone: officer, merits, discontent, the joining time. */
	private static void forget(AiClan.State s, String name)
	{
		synchronized (s)
		{
			s.officers.remove(name);
			s.merit.remove(name);
			s.discontent.remove(name);
			s.joined.remove(name);
		}
		s.dirty = true;
	}

	/** A member joined: the share starts from now, a welcome in the clan chat. */
	static void onJoined(AiClan.State s, Clan clan, String name, String how)
	{
		s.joined.put(name, System.currentTimeMillis());
		s.dirty = true;
		s.log(name + " вступил в клан (" + how + ")");
		final AiBot b = AiClan.bot(name);
		if (b != null)
		{
			b.getPersona().setCareer(MARK, "");
			b.event("clan", "вступил" + b.getPersona().g("", "а") + " в клан " + clan.getName() + " (" + how + ")");
			b.getPersona().remember("вступил" + b.getPersona().g("", "а") + " в клан " + clan.getName(), AiClanCore.leaderName(clan));
			if (b.getPlayer() != null)
			{
				AiClanCore.title(b.getPlayer(), "Recruit");
			}
		}
		final AiBot greeter = AiClanTalk.officerBot(s, clan);
		if ((greeter != null) && !greeter.getName().equalsIgnoreCase(name))
		{
			AiClanTalk.event(s, clan, greeter, "В клан только что вступил " + name + " (" + how + "). Поприветствуй новичка по своему характеру и скажи, чем клан живёт (девиз «" + s.motto + "»).", "Добро пожаловать, " + name + "! " + s.motto);
		}
	}
}
