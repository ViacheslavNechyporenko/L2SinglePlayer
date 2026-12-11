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
import java.util.Map;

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
		return AiSiege.botTick(bot, p) || AiRaid.botTick(bot, p) || AiClanWar.botTick(bot, p) || AiClanRecruit.botTick(bot, p);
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
	 * At a warehouse keeper: the leader's withdrawal, the share, loans, gear given and taken, mana potions for the Bishops.
	 * @return lines for the journal
	 */
	static List<String> doWh(AiBot bot, Player me, Npc keeper)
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
		gear(bot, me, s, clan, keeper, done);
		mana(bot, me, s, clan, keeper, done);
		loan(bot, me, s, clan, keeper, done);
		return done;
	}

	private static void share(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, List<String> done)
	{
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
		return 0.05 + (0.15 * Math.max(0, Math.min(1, x)));
	}

	private static void gear(AiBot bot, Player me, AiClan.State s, Clan clan, Npc keeper, List<String> done)
	{
		AiBrain.Profile profile = AiSocial.profile(me);
		final long[] worn = AiSocial.lastingScores(me, profile, null);
		final AiPersona.Traits t = bot.getPersona().traits();
		final Map<String, AiBrain.Profile> clanmates = new HashMap<>(); // Core 08.12 (review): one profile per clanmate a visit.
		// 1. Lent gear the bot no longer wears goes back.
		for (Item item : new ArrayList<>(me.getInventory().getItems()))
		{
			final String[] l = s.lent.get(item.getObjectId());
			if ((l != null) && l[1].equalsIgnoreCase(bot.getName()) && !item.isEquipped() && (AiClanCore.putItem(me, item, 1, keeper) > 0))
			{
				l[1] = "";
				s.dirty = true;
				done.add("вернул" + bot.getPersona().g("", "а") + " в склад клана " + item.getName() + (l[0].isEmpty() ? "" : " (вещь " + l[0] + ")"));
			}
		}
		// 2. Spare gear of the bot - a gift to the clan or lent (user 18.11: "give it to wear until they buy their own, or gift it").
		final double generous = 0.3 + (0.5 * t.honor()) - (0.4 * t.greed()) + (s.style == AiClan.Style.KIND ? 0.2 : 0);
		int given = 0;
		for (Item item : new ArrayList<>(me.getInventory().getItems()))
		{
			final AiData.Gear g = item.isEquipped() ? null : AiData.getGear(item.getId());
			// Core 26.11b (user 26.11: crafted grades go to a clanmate with a discount, else the market - AiBazaarBot.clanFirst): gifts and
			// loans to the clan warehouse are D - C gear only.
			if ((g == null) || (g.grade() < 1) || (g.grade() >= AiCraft.MIN_GRADE) || g.sealed() || (g.temp() > 0) || (given >= 3) || s.lent.containsKey(item.getObjectId()))
			{
				continue;
			}
			final long mine = AiBrain.score(g, profile, me.getLevel());
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if ((slot >= 0) && (mine > worn[slot]))
			{
				continue; // An upgrade for itself - it wears it.
			}
			if (!usefulForClan(s, clan, g, clanmates) || (Math.random() > generous))
			{
				continue;
			}
			final boolean lend = t.greed() > 0.55;
			final int objectId = item.getObjectId();
			if (AiClanCore.putItem(me, item, 1, keeper) > 0)
			{
				s.lent.put(objectId, new String[]
				{
					lend ? bot.getName() : "",
					""
				});
				s.dirty = true;
				given++;
				AiClan.merit(s, bot.getName(), lend ? 2 : 4, (lend ? "дал поносить " : "подарил клану ") + g.name());
				done.add((lend ? "положил" + bot.getPersona().g("", "а") + " в склад клана поносить " : "подарил" + bot.getPersona().g("", "а") + " клану ") + g.name());
			}
		}
		// 3. Better gear from the clan warehouse (up to 2 a visit).
		int taken = 0;
		for (Item item : AiClanCore.clanItems(clan))
		{
			if (taken >= 2)
			{
				break;
			}
			final AiData.Gear g = AiData.getGear(item.getId());
			if ((g == null) || g.sealed())
			{
				continue;
			}
			final String[] l = s.lent.get(item.getObjectId());
			if ((l != null) && l[0].equalsIgnoreCase(bot.getName()))
			{
				continue; // Its own lent piece waits for a clanmate.
			}
			final long score = AiBrain.score(g, profile, me.getLevel());
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if ((score <= 0) || (slot < 0) || (score <= (worn[slot] + (worn[slot] / 20))) || !AiBrain.slotOpen(profile, g))
			{
				continue;
			}
			final Item got = AiClanCore.takeItem(me, item.getObjectId(), 1, keeper);
			if (got == null)
			{
				continue;
			}
			taken++;
			worn[slot] = score;
			profile = AiSocial.profile(me); // Core 08.12 (review): the piece is in the bag now - slotOpen sees it.
			final String owner = l == null ? "" : l[0];
			if (l != null)
			{
				if (owner.isEmpty())
				{
					s.lent.remove(item.getObjectId());
				}
				else
				{
					l[1] = bot.getName();
				}
			}
			s.dirty = true;
			if (!owner.isEmpty())
			{
				AiClan.merit(s, owner, 5, "его вещь пригодилась " + bot.getName());
				bot.getPersona().adjust(owner, 8, 6, "дал поносить " + g.name());
			}
			done.add("взял" + bot.getPersona().g("", "а") + " из склада клана " + g.name() + (owner.isEmpty() ? " (подарок клана)" : " (поносить, вещь " + owner + ")"));
			s.log(bot.getName() + " взял из склада клана " + g.name() + (owner.isEmpty() ? "" : " (вещь " + owner + ")"));
		}
	}

	/** A piece of D+ gear some clanmate of a fitting level could wear. @param profiles clanmate name -> profile, filled on the way */
	private static boolean usefulForClan(AiClan.State s, Clan clan, AiData.Gear g, Map<String, AiBrain.Profile> profiles)
	{
		for (AiBot b : AiClan.bots(clan))
		{
			final Player p = b.getPlayer();
			if ((p != null) && (AiBrain.score(g, profiles.computeIfAbsent(p.getName(), k -> AiSocial.profile(p)), p.getLevel()) > 0))
			{
				return true;
			}
		}
		return false;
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
		if ((me.getLevel() < 40) || (me.getAdena() >= 100_000) || (s.loans.getOrDefault(bot.getName(), 0L) > 0) || (AiSocial.weaponGrade(me) >= AiBrain.gradeForLevel(me.getLevel())))
		{
			return;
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

	/** The leader has GM shop purchases to make. */
	static boolean shopWork(AiBot bot)
	{
		final AiClan.Errand e = myErrand(bot);
		return (e != null) && !e.bought && !e.buy.isEmpty();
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

	/** The leader has a level or skills to get at a village master. */
	static boolean masterWork(AiBot bot)
	{
		final AiClan.Errand e = myErrand(bot);
		return (e != null) && (e.levelUp || e.learn);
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
		synchronized (s)
		{
			s.officers.remove(name);
			s.merit.remove(name);
			s.discontent.remove(name);
			s.joined.remove(name);
		}
		s.dirty = true;
		final AiBot b = AiClan.bot(name);
		if (b != null)
		{
			b.getPersona().setCareer(MARK, "");
			b.event("clan", why + " (" + s.name + ")");
		}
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
