/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Core 15.11 (user 15.11: "soulshots and blessed spiritshots of every grade are free for the bots in the GM shop; the player cannot buy
 * them there - let him buy them from the bots or craft them himself in Giran"): a player's «куплю соски C 5000» - in private to a bot,
 * by name, or aloud / in the trade chat. Bots with shots to spare (more than {@value #KEEP} of their own stock) whisper a price per shot
 * (the reference price x greed); the bot does not travel for it - it says where it is. The player walks up and opens a trade: the bot
 * puts the shots in the window and confirms when his adena is there (AiSocial.sellTrade - the core exchanges, nothing is created).
 * Decision file: getters of the core and body methods only.
 */
final class AiShots
{
	/**
	 * A bot keeps at least this many of its own shots. Core 05.12 (user quiz 05.12): the shots are paid - it keeps the base stock of its
	 * use too (AiSupply.reserve: 4 h of ~1 350 soulshots / ~800 spiritshots an hour), whichever is more.
	 */
	static final int KEEP = 2000;
	static final long TALK_TTL_MS = 900_000;
	static final int MARKET_OFFERS = 2;
	/** A player's own price per shot is taken if it is at least this share of the bot's. */
	static final double ACCEPT_SHARE = 0.85;

	private static final Pattern SHOT_WORD = Pattern.compile("(сос[киоуы]|сосок|(?<!\\p{L})ss(?!\\p{L})|(?<!\\p{L})сс(?!\\p{L})|(?<!\\p{L})bss(?!\\p{L})|(?<!\\p{L})бсс(?!\\p{L})|bsps|бспс|бсп|спиритш|spiritshot|soulshot|соулш|заряд|шоты|(?<!\\p{L})shots?(?!\\p{L})|sosk|sosok|(?<!\\p{L})sosy(?!\\p{L})|zaryad)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern BLESSED_WORD = Pattern.compile("((?<!\\p{L})bss(?!\\p{L})|(?<!\\p{L})бсс(?!\\p{L})|bsps|бспс|бсп|спирит|spirit|благосл|blessed|духа)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern SOUL_WORD = Pattern.compile("(сос[киоуы]|сосок|(?<!\\p{L})ss(?!\\p{L})|(?<!\\p{L})сс(?!\\p{L})|соул|soul|души|sosk|sosok)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern BUY_WORD = Pattern.compile("(куп|kup|wtb|buy|нужн|nuzhn|надо|nado|прода[йт]|proda[iy]|почем|почём|pochem|скольк|skolk|есть|est'|est |дай|dai|need)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern SELL_WORD = Pattern.compile("(прода[мю](?!\\p{L})|prodam|prodayu|wts)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern GRADE = Pattern.compile("(?<![\\p{L}\\d])(ng|нг|no ?grade|без ?грейда|d|д|c|с|b|б|a|а|s)(?:[- ]?(?:грейд|grade|гр))?(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern COUNT = Pattern.compile("(?<![\\d.,])(\\d{1,6})\\s*(к|k|шт|pcs|штук)?(?![\\d\\p{L}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern UNIT = Pattern.compile("(?:по|po|за|za|@)\\s*(\\d{1,4})(?![\\d\\p{L}])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** A player's request: the shot item, how many (0 = not said) and his price per shot (0 = not said). */
	record Ask(int itemId, int count, int unit)
	{
	}

	/** One talk with a player about shots (bot side). */
	static final class Talk
	{
		final String player;
		int itemId;
		int count;
		int unit;
		boolean agreed;
		long at = System.currentTimeMillis();

		Talk(String player)
		{
			this.player = player;
		}

		int total()
		{
			return count * unit;
		}
	}

	private final AiBot _bot;
	private final Map<String, Talk> _talks = new ConcurrentHashMap<>();
	private int _sold;
	private int _earned;

	AiShots(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "SHOTS", text);
	}

	/** The grade of the weapon the player holds (0 = No grade .. 5 = S). */
	private static int weaponGrade(Player p)
	{
		return AiSocial.weaponGrade(p);
	}

	/**
	 * A line about buying shots, or {@code null}: the grade from the words («C», «д-грейд») or the player's weapon, soulshots or
	 * blessed spiritshots from the words or his class.
	 */
	static Ask request(String text, Player player)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final String low = text.toLowerCase(Locale.ROOT);
		if (!SHOT_WORD.matcher(low).find() || SELL_WORD.matcher(low).find() || !BUY_WORD.matcher(low).find())
		{
			return null;
		}
		final boolean blessed = BLESSED_WORD.matcher(low).find() || (!SOUL_WORD.matcher(low).find() && (player != null) && AiBuffs.isMystic(player));
		int grade = -1;
		final Matcher g = GRADE.matcher(low);
		while (g.find())
		{
			grade = gradeOf(g.group(1));
		}
		if (grade < 0)
		{
			grade = player == null ? 0 : weaponGrade(player);
		}
		int unit = 0;
		final Matcher u = UNIT.matcher(low);
		if (u.find())
		{
			unit = Integer.parseInt(u.group(1));
		}
		int count = 0;
		final Matcher c = COUNT.matcher(low.replaceAll("(?:по|po|за|za|@)\\s*\\d{1,4}", " "));
		while (c.find())
		{
			int v = Integer.parseInt(c.group(1));
			if ((c.group(2) != null) && (c.group(2).equalsIgnoreCase("к") || c.group(2).equalsIgnoreCase("k")))
			{
				v *= 1000;
			}
			if ((v >= 50) && (v <= 100_000))
			{
				count = v;
			}
		}
		return new Ask(AiBrain.shotOf(blessed, grade), count, unit);
	}

	private static int gradeOf(String g)
	{
		return switch (g.toLowerCase(Locale.ROOT).replace(" ", ""))
		{
			case "d", "д" -> 1;
			case "c", "с" -> 2;
			case "b", "б" -> 3;
			case "a", "а" -> 4;
			case "s" -> 5;
			default -> 0;
		};
	}

	/** Shots of this item the bot can sell now (its stock minus what it keeps - Core 05.12: at least the base stock of its use). */
	static int spare(Player bot, int itemId)
	{
		final boolean spirit = (itemId >= 3947) && (itemId <= 3952);
		final int keep = Math.max(KEEP, AiSupply.reserve(itemId, spirit ? AiSupply.SPIRITSHOTS_PER_HOUR : AiSupply.SOULSHOTS_PER_HOUR));
		return (int) Math.max(0, bot.getInventory().getInventoryItemCount(itemId, -1, false) - keep);
	}

	/**
	 * The bot's price per shot. Core 19.11 (user 19.11: "they sell soulshots and spiritshots to a player, but very expensive"): the reference
	 * price (supplies.json) x {@value #PRICE_X}-{@value #PRICE_X}+1.5 by greed (was x1.0-1.3).
	 */
	private int unitPrice(int itemId)
	{
		final AiData.Supply s = AiData.getSupply(itemId);
		final int ref = s == null ? 30 : Math.max(1, s.price());
		return (int) Math.max(1, Math.round(ref * (PRICE_X + (1.5 * AiBuffs.greedOf(_bot)))));
	}

	static final double PRICE_X = 3.0;

	/**
	 * Shots asked aloud / in the trade chat: up to {@value #MARKET_OFFERS} bots with shots to spare whisper their price and where they
	 * are (nearest first).
	 * @return the bots that offered
	 */
	static List<String> answerMarket(Player player, String text)
	{
		final Ask ask = request(text, player);
		if (ask == null)
		{
			return List.of();
		}
		final List<AiBot> found = new ArrayList<>();
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player o = bot.getPlayer();
			if ((o == null) || !bot.isSpawned() || o.isDead() || (spare(o, ask.itemId()) < Math.max(500, ask.count())) || AiCompanion.serving(bot))
			{
				continue; // Companion (09.12, owner quiz): on service she answers no shot request of the market.
			}
			found.add(bot);
		}
		found.sort((a, b) -> Double.compare(a.getPlayer().calculateDistance3D(player), b.getPlayer().calculateDistance3D(player)));
		final List<String> names = new ArrayList<>();
		for (int i = 0; (i < MARKET_OFFERS) && (i < found.size()); i++)
		{
			found.get(i).getShots().offer(player, ask);
			names.add(found.get(i).getName());
		}
		return names;
	}

	/** Whispers the player the bot's offer and keeps it as its talk. */
	private void offer(Player player, Ask ask)
	{
		final Player me = _bot.getPlayer();
		if (me == null)
		{
			return;
		}
		final Talk t = new Talk(player.getName());
		t.itemId = ask.itemId();
		t.count = Math.min(spare(me, ask.itemId()), ask.count() > 0 ? ask.count() : 5000);
		t.unit = (int) Math.max(1, Math.round(unitPrice(ask.itemId()) * AiClanLife.discount(_bot.getPlayer(), player))); // Core 18.11c: clanmates cheaper
		if ((ask.unit() > 0) && (ask.unit() >= (t.unit * ACCEPT_SHARE)))
		{
			t.unit = ask.unit();
			t.agreed = true;
		}
		_talks.put(player.getName().toLowerCase(Locale.ROOT), t);
		AiSocial.whisper(me, player, "продам " + AiBrain.itemName(t.itemId) + " x" + t.count + " по " + t.unit + " = " + t.total() + " адены. " + where(me, player) + "подойди и кинь мне трейд" + (t.agreed ? "" : " (ок?)"));
		_bot.event("shots", "предложил " + player.getName() + " " + AiBrain.itemName(t.itemId) + " x" + t.count + " по " + t.unit);
		if (dbg())
		{
			dbg("offer to " + player.getName() + ": " + AiBrain.itemName(t.itemId) + " x" + t.count + " at " + t.unit + " (asked x" + ask.count() + (ask.unit() > 0 ? " at " + ask.unit() : "") + ")");
		}
	}

	private String where(Player me, Player player)
	{
		return me.calculateDistance3D(player) <= 1500 ? "я рядом - " : "я тут: " + AiBuffs.meetPlace(me, _bot) + " - ";
	}

	/**
	 * A player's line to this bot (private / by name): a shots request, or the next line of the talk («ок», a number = his price per
	 * shot or a count).
	 * @return {@code true} if the line was about shots (answered here, no model)
	 */
	boolean playerLine(Player player, String text)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (player == null))
		{
			return false;
		}
		final Ask ask = request(text, player);
		if (ask != null)
		{
			if (spare(me, ask.itemId()) < 100)
			{
				AiSocial.whisper(me, player, "лишних " + AiBrain.itemName(ask.itemId()) + " у меня нет, сорян");
				final List<String> others = answerMarket(player, text);
				if (!others.isEmpty())
				{
					AiSocial.whisper(me, player, "спроси у " + String.join(" или ", others) + " - тебе написали");
				}
				return true;
			}
			offer(player, ask);
			return true;
		}
		final Talk t = _talks.get(player.getName().toLowerCase(Locale.ROOT));
		if ((t == null) || ((System.currentTimeMillis() - t.at) > TALK_TTL_MS))
		{
			return false;
		}
		if (AiBuffs.agrees(text))
		{
			t.agreed = true;
			t.at = System.currentTimeMillis();
			AiSocial.whisper(me, player, "ок, " + t.total() + " адены за " + AiBrain.itemName(t.itemId) + " x" + t.count + ". " + where(me, player) + "кинь трейд");
			return true;
		}
		final Matcher m = Pattern.compile("(\\d{1,6})").matcher(text);
		if (m.find())
		{
			final int n = Integer.parseInt(m.group(1));
			if ((n >= 50) && (n <= spare(me, t.itemId)))
			{
				t.count = n; // A count.
			}
			else if ((n > 0) && (n < 1000))
			{
				if (n >= (unitPrice(t.itemId) * ACCEPT_SHARE))
				{
					t.unit = n; // His price per shot - fair enough.
				}
				else
				{
					AiSocial.whisper(me, player, "по " + n + " мало, " + unitPrice(t.itemId) + " за штуку");
					return true;
				}
			}
			else
			{
				return false;
			}
			t.agreed = true;
			t.at = System.currentTimeMillis();
			AiSocial.whisper(me, player, "ок: " + AiBrain.itemName(t.itemId) + " x" + t.count + " по " + t.unit + " = " + t.total() + ". " + where(me, player) + "кинь трейд");
			return true;
		}
		return false;
	}

	/**
	 * Hook H4: the player opened a trade with the bot - the sale of the talk (opening the window is his «yes»): the bot puts the shots in,
	 * he puts the adena, both confirm.
	 * @return {@code true} if the trade is this sale
	 */
	boolean onTradeRequest(Player player)
	{
		final Player me = _bot.getPlayer();
		final Talk t = player == null ? null : _talks.get(player.getName().toLowerCase(Locale.ROOT));
		if ((me == null) || (t == null) || ((System.currentTimeMillis() - t.at) > TALK_TTL_MS))
		{
			return false;
		}
		final int count = Math.min(t.count, spare(me, t.itemId));
		if (count <= 0)
		{
			_talks.remove(player.getName().toLowerCase(Locale.ROOT));
			AiSocial.whisper(me, player, "уже нечего продать, сорян");
			return false;
		}
		final int price = count * t.unit;
		AiSocial.whisper(me, player, "кладу " + AiBrain.itemName(t.itemId) + " x" + count + " - положи " + price + " адены и жми ок");
		AiSocial.sellTrade(me, player, t.itemId, count, price, got ->
		{
			if (got >= price)
			{
				_talks.remove(player.getName().toLowerCase(Locale.ROOT));
				_sold += count;
				_earned += got;
				_bot.event("shots", "продал " + player.getName() + " " + AiBrain.itemName(t.itemId) + " x" + count + " за " + got + " адены");
				_bot.getPersona().adjust(player.getName(), 2, 1, null);
				AiSocial.whisper(me, player, "спасибо, удачной охоты");
			}
			if (dbg())
			{
				dbg("trade with " + player.getName() + ": " + AiBrain.itemName(t.itemId) + " x" + count + " for " + price + " -> got " + got);
			}
		});
		return true;
	}

	/** For the GM panel. */
	String panelLine()
	{
		return "соски продано " + _sold + " (" + _earned + " адены)" + (_talks.isEmpty() ? "" : ", торг: " + String.join(", ", _talks.keySet()));
	}
}
