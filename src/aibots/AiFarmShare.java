/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1008 (owner quiz 30.12: "the party gives the drop at random + they may agree and haggle on the spot or simply help each other, by their
 * relations"): the bots of one party hand each other the pieces, recipes and materials somebody of them needs.
 * Logic file: no core calls - Player getters; the goods and the adena move only through AiSocial.giveItem / tradeGoods.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/** Once in {@value #GAP_MS} ms a member of a party of the bots offers its surplus to the mates next to it: a gift, a sale or nothing. */
final class AiFarmShare
{
	static final long GAP_MS = 60_000L;
	/** The affinity of a friend. */
	static final int FRIEND = 30;
	/** Below this affinity there is no deal at all. */
	static final int FOE = -20;
	/** Deals of one look at most. */
	static final int DEALS = 3;

	enum Deal
	{
		GIFT,
		SELL,
		NONE
	}

	private static final Map<String, Long> NEXT = new ConcurrentHashMap<>();

	private AiFarmShare()
	{
	}

	/** Pure (harness): what the holder does for the one in need. */
	static Deal deal(boolean clanmate, int affinity, double greed)
	{
		if (affinity <= FOE)
		{
			return Deal.NONE;
		}
		return clanmate || (affinity >= FRIEND) || ((affinity > 0) && (greed < 0.25)) ? Deal.GIFT : Deal.SELL;
	}

	/** Pure (harness): how much changes hands: what lies over the holder's plan, in its bag, and what the other lacks. */
	static int count(int surplus, int inBag, int lacks)
	{
		return Math.max(0, Math.min(Math.min(surplus, inBag), lacks));
	}

	/** AiGroup.slowTick of a member of a party of the bots. */
	static void tick(AiBot bot, Player p, long now)
	{
		if (!p.isInParty() || p.isInCombat() || p.isDead() || (NEXT.getOrDefault(bot.getName(), 0L) > now))
		{
			return;
		}
		NEXT.put(bot.getName(), now + GAP_MS);
		Map<Integer, Integer> surplus = null;
		int deals = 0;
		for (Player mate : new ArrayList<>(p.getParty().getMembers()))
		{
			final AiBot other = mate == p ? null : AiBotManager.getInstance().getBot(mate.getName());
			if ((other == null) || mate.isDead() || mate.isInCombat() || (p.calculateDistance3D(mate) > AiSocial.TRADE_RANGE))
			{
				continue;
			}
			final Deal deal = deal(AiFarmPack.sameClan(p, mate), bot.getPersona().affinity(mate.getName()), AiBuffs.greedOf(bot));
			if (deal == Deal.NONE)
			{
				continue;
			}
			for (Map.Entry<Integer, Integer> e : AiMarket.wanted(other.getGoals().getWish()).entrySet())
			{
				if (deals >= DEALS)
				{
					return;
				}
				if (surplus == null)
				{
					surplus = AiMarket.surplusOf(bot); // Counted only when somebody near may take something.
				}
				final int id = e.getKey();
				final int n = count(surplus.getOrDefault(id, 0), p.getInventory().getInventoryItemCount(id, -1, false), e.getValue() - mate.getInventory().getInventoryItemCount(id, -1, false));
				if ((n > 0) && AiBag.roomToTake(mate, id, n, false) && hand(bot, p, other, mate, id, n, deal))
				{
					surplus.merge(id, -n, Integer::sum);
					deals++;
				}
			}
		}
	}

	/** One thing from hand to hand; AiSwap (ADR-1010) asks for it outside a party too. */
	static boolean hand(AiBot bot, Player p, AiBot other, Player mate, int id, int n, Deal deal)
	{
		final String what = AiMarket.describe(Map.of(id, n));
		int price = 0;
		if (deal == Deal.GIFT)
		{
			if (AiSocial.giveItem(p, mate, id, n) <= 0)
			{
				return false;
			}
			if (p.isInParty() && (p.getParty() == mate.getParty()))
			{
				AiSocial.say(p, ChatType.PARTY, mate.getName() + ", держи " + what + ", тебе нужнее");
			}
			else
			{
				AiSocial.whisper(p, mate, "держи " + what + ", тебе нужнее");
			}
			other.getPersona().adjust(bot.getName(), 4, 3, "отдал мне " + what);
		}
		else
		{
			final long value = AiBazaarBot.value(id) * n;
			if ((value <= 0) || (mate.getAdena() < value)) // No haggle a minute with an empty purse.
			{
				return false;
			}
			price = AiMarket.haggle(other, new AiMarket.Offer(bot, Map.of(id, n), value, 0));
			if ((price <= 0) || (mate.getAdena() < price) || !AiSocial.tradeGoods(p, mate, Map.of(id, n), price))
			{
				return false;
			}
			other.getPersona().adjust(bot.getName(), 1, 1, null);
		}
		bot.event("group", (price > 0 ? "продал" : "отдал") + bot.getPersona().g("", "а") + " в группе " + mate.getName() + " " + what + (price > 0 ? " за " + price : ""));
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "FARM", "FARM SHARE " + deal + " " + what + " (#" + id + ") -> " + mate.getName() + (price > 0 ? " for " + price : ""));
		}
		return true;
	}
}
