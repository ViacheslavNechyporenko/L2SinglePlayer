/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0086 (owner quiz 19.12, "I shout and shout and they do not react"): no bot can answer a live player's buff shout - one bot tells
 * him in private why. Logic only: no core calls besides Player getters; the counts come from AiBuffs, the whisper is AiSocial's.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The answer to a buff shout nobody can serve (ARCHITECTURE 18zzzc). The run of 19.12: a new world, 2 bots of 101 were level 20+,
 * the live player shouted "WTS baf" / "WTB baf na maga" for two minutes in two towns and the log wrote "NO bot can come now" each time -
 * for him the bots "stopped buying and selling buffs". Now one bot (the would-be buffer of the highest level, else the nearest one)
 * whispers the reason: no buffer of the level yet, all busy, no money. The words are the code's, not the model's; one answer to a
 * player in {@value #REPLY_MS} ms.
 */
final class AiBuffsWhy
{
	/** One such answer to a player in this long, ms (he shouts every few seconds). */
	static final long REPLY_MS = 90_000;
	/** A bot farther than this from the town of the shout is no buyer (the same range as in AiBuffs.offerBots). */
	static final int BUYER_RANGE = 60_000;

	private static final Map<String, Long> SAID = new ConcurrentHashMap<>();

	private AiBuffsWhy()
	{
	}

	/**
	 * Pure: the reason in a bot's words.
	 * @param sell the player asked for buffs (the bots would sell); false - he offered his (the bots would buy)
	 * @param able the bots of the level: real buff sellers of {@link AiBuffs#MIN_LEVEL}+, or buyers of {@link AiBuffs#BUYER_MIN_LEVEL}+ around his town
	 * @param busy how many of them are not free now
	 * @param poor buyers only: how many have no money for buffs
	 * @param top sellers only: the level of the highest would-be seller below {@link AiBuffs#MIN_LEVEL} (0 - none)
	 */
	static String reason(boolean sell, int able, int busy, int poor, int top)
	{
		if (sell)
		{
			if (able <= 0)
			{
				return top > 0 ? "бафферов для продажи пока нет: старший из нас " + top + " уровня, а бафы продаём с " + AiBuffs.MIN_LEVEL + ". Подрастём - крикни ещё" : "бафферов в мире пока нет - крикни позже";
			}
			return busy >= able ? "все бафферы сейчас заняты (" + able + "): рейд, осада или другая сделка. Крикни через пару минут" : "бафферы есть, но набор для тебя сейчас никто не соберёт или не знает к тебе дороги. Крикни из города";
		}
		if (able <= 0)
		{
			return "покупателей рядом нет: бафы покупаем с " + AiBuffs.BUYER_MIN_LEVEL + " уровня и недалеко от города, где ты кричишь";
		}
		if (poor >= able)
		{
			return "на бафы пока ни у кого рядом нет адены (нужно хотя бы " + (AiBuffs.MIN_PRICE * 5) + " свободных). Крикни позже";
		}
		return busy >= (able - poor) ? "все, кто рядом и при деньгах, сейчас заняты. Крикни через пару минут" : "рядом сейчас никому твои бафы не нужны или никто не успеет дойти за 10 минут";
	}

	/** Pure: an answer to {@code player} is due at {@code now} (the last one was said at {@code last}, 0 - never). */
	static boolean due(long last, long now)
	{
		return (last <= 0) || ((now - last) >= REPLY_MS);
	}

	/**
	 * Nobody answered the shout of {@code player}: one bot whispers him why.
	 * @return the name of the bot that answered, "" - nobody did (said lately, no bot in the world)
	 */
	static String explain(Player player, int townIndex, boolean sell)
	{
		if (player == null)
		{
			return "";
		}
		final long now = System.currentTimeMillis();
		final String key = player.getName().toLowerCase(Locale.ROOT);
		final Long last = SAID.get(key);
		if (!due(last == null ? 0 : last, now))
		{
			return "";
		}
		final AiData.Town town = (townIndex < 0) || (townIndex >= AiData.getTowns().size()) ? null : AiData.getTowns().get(townIndex);
		int able = 0;
		int busy = 0;
		int poor = 0;
		int top = 0;
		AiBot speaker = null;
		int speakerLevel = 0;
		AiBot nearest = null;
		double nearestD = Double.MAX_VALUE;
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player o = other.getPlayer();
			if ((o == null) || !other.isSpawned() || o.isDead() || AiCompanion.serving(other) || AiCraftLab.isLab(o.getName()) || AiQuestLab.is(o.getName()))
			{
				continue;
			}
			final double d = Math.hypot(o.getX() - player.getX(), o.getY() - player.getY());
			if (d < nearestD)
			{
				nearestD = d;
				nearest = other;
			}
			if (sell)
			{
				if (!AiBuffs.sellsBuffs(o))
				{
					continue;
				}
				if (o.getLevel() > speakerLevel)
				{
					speakerLevel = o.getLevel();
					speaker = other; // The one who will sell buffs one day says why not today.
				}
				if (o.getLevel() < AiBuffs.MIN_LEVEL)
				{
					top = Math.max(top, o.getLevel());
					continue;
				}
				able++;
				busy += other.getBuffs().freeForPlayer(o, player.getName()) ? 0 : 1;
				continue;
			}
			if ((o.getLevel() < AiBuffs.BUYER_MIN_LEVEL) || (town == null) || (Math.hypot(town.x() - o.getX(), town.y() - o.getY()) > BUYER_RANGE))
			{
				continue;
			}
			able++;
			if (AiBuffs.budget(o) < (AiBuffs.MIN_PRICE * 5))
			{
				poor++;
			}
			else if (!other.getBuffs().freeToBuy(o))
			{
				busy++;
			}
		}
		final AiBot from = speaker != null ? speaker : nearest;
		final Player me = from == null ? null : from.getPlayer();
		if (me == null)
		{
			return "";
		}
		SAID.put(key, now);
		final String text = reason(sell, able, busy, poor, top);
		AiSocial.whisper(me, player, text);
		from.event("buffs", "ответил " + player.getName() + ", почему никто не пришёл на его крик о бафах: " + text);
		return from.getName();
	}
}
