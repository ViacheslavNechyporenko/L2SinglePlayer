/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Social actions of bots: chat output, party membership and the economy primitives shared by bots and the town NPCs
 * (Giran crafters, crystallization, NPC buy/sell). Second (and last) file allowed to call the Mobius core API.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.groups.PartyDistributionType;
import org.l2jmobius.gameserver.entity.groups.PartyMessageType;
import org.l2jmobius.gameserver.config.custom.OfflineTradeConfig;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.network.serverpackets.AskJoinParty;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.BodyPart;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.skill.CommonSkill;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.JoinParty;

/**
 * Chat and party helpers. Bots have no client, so every "answer" that a client would normally send
 * (party accept, chat line) is performed here directly on the server objects.
 */
public final class AiSocial
{
	private static final int MAX_PARTY_MEMBERS = 9;
	/** Core 15.11: closing a bot's store flips a core option for one call (closeStore). */
	private static final Object STORE_LOCK = new Object();
	/**
	 * Core 18.11 (user 18.11: «учитывай ограничение по количеству символов в одном сообщении и дели ответ на сообщения»): the
	 * client of a player sends at most 105 characters a line (Say2), so a longer line of a bot goes out as several messages of at
	 * most this many characters (after transliteration - what the client shows), cut at a sentence, a comma or a space.
	 */
	static final int CHAT_PART = 105;
	/** Core 18.11: at most this many messages for one line (the rest is cut). */
	private static final int MAX_PARTS = 5;
	/** Core 16.11: the warehouse counts as full with fewer free slots than this (new stacks of cheap parts / recipes go to the merchant then). */
	private static final int WH_FREE_SLOTS = 10;
	/**
	 * Core 10.12 (owner quiz 10.12): the trade distance - a hand-over between two players needs them this close (game units, 3D), x2 of
	 * the core's 150. The core side is hook H19 (TradeRequest / TradeDone read it through the socket {@code AIBOTS_TRADE_RANGE},
	 * plugged in by AiBotManager.plugTradeRange); the module's own checks of a trade / a hand-over use the same number.
	 */
	public static final int TRADE_RANGE = 300;
	/**
	 * The NA Interlude client has no Cyrillic glyphs, so Russian text from bots is shown transliterated (privet, kak dela).
	 * Switch off with //aibot translit off once a client with Russian fonts is used.
	 */
	private static volatile boolean _translit = true;
	private static final String[] CYR = "а б в г д е ё ж з и й к л м н о п р с т у ф х ц ч ш щ ъ ы ь э ю я".split(" ");
	private static final String[] LAT = "a b v g d e yo zh z i y k l m n o p r s t u f h ts ch sh sch ' y ' e yu ya".split(" ");

	private AiSocial()
	{
	}

	private static boolean dbg(Player player)
	{
		return (player != null) && AiDebugLog.on(player.getName());
	}

	private static void dbg(Player player, String category, String message)
	{
		AiDebugLog.log(player.getName(), category, message);
	}

	private static String itemName(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return (t == null ? "?" : t.getName()) + "(" + itemId + ")";
	}

	/** Private message from the bot to a player (Core 17.11d: in the language of the world, now and then in the bot's manner). */
	public static void whisper(Player bot, Player to, String text)
	{
		whisper(bot, to, text, true);
	}

	/** Core 17.11d: a line of the model (it speaks in character by itself) - the language of the world only. */
	static void whisperModel(Player bot, Player to, String text)
	{
		whisper(bot, to, text, false);
	}

	private static void whisper(Player bot, Player to, String rawText, boolean template)
	{
		if ((bot == null) || (to == null) || (rawText == null) || rawText.isBlank())
		{
			return;
		}
		final boolean plain = AiTemper.plain(bot.getName()); // ADR-0096
		final String lore = plain ? rawText : AiSpeech.lore(rawText, bot.getPlayerClass().isMage());
		final String text = template && !plain ? AiSpeech.flavor(bot, lore) : lore;
		AiVoice.said(bot, to, ChatType.WHISPER, text); // ADR-0037: a companion's line to its owner is read aloud (Russian, before the translit).
		final List<String> parts = parts(text);
		long delay = 0;
		for (String part : parts)
		{
			final CreatureSay packet = new CreatureSay(bot, ChatType.WHISPER, bot.getName(), part);
			if (delay == 0)
			{
				to.sendPacket(packet);
			}
			else
			{
				ThreadPool.schedule(() -> to.sendPacket(packet), delay);
			}
			delay += typingMs(part);
		}
		if (dbg(bot))
		{
			dbg(bot, "CHAT", "whisper -> " + to.getName() + ": " + text + (_translit ? "  [client sees: " + String.join(" ⏎ ", parts) + "]" : (parts.size() > 1 ? "  [" + parts.size() + " messages]" : "")));
		}
	}

	/**
	 * Public message from the bot.
	 * GENERAL is heard by players around the bot (like a human "say"); SHOUT and TRADE are sent to every online player
	 * (server has GlobalChat/TradeChat = GLOBAL, see setup\09).
	 */
	public static void say(Player bot, ChatType channel, String text)
	{
		say(bot, channel, text, true);
	}

	/** Core 17.11d: a line of the model - the language of the world only (its manner is its own). */
	static void sayModel(Player bot, ChatType channel, String text)
	{
		say(bot, channel, text, false);
	}

	/**
	 * Core 17.11d (user quiz): every line in the language of the world (AiSpeech.lore) - except the trade channel, where WTS / WTB
	 * stay as they are; a template line now and then in the manner of the bot's people or craft (AiSpeech.flavor).
	 */
	private static void say(Player bot, ChatType channel, String rawText, boolean template)
	{
		if ((bot == null) || (rawText == null) || rawText.isBlank())
		{
			return;
		}
		String text = rawText;
		if ((channel != ChatType.TRADE) && !AiTemper.plain(bot.getName()))
		{
			text = AiSpeech.lore(text, bot.getPlayerClass().isMage());
			if (template)
			{
				text = AiSpeech.flavor(bot, text);
			}
		}
		AiVoice.said(bot, null, channel, text); // ADR-0037: a companion's line near its owner is read aloud (Russian, before the translit).
		final List<String> parts = parts(text);
		if (dbg(bot))
		{
			dbg(bot, "CHAT", "says " + channel + " at " + AiBot.pos(bot) + ": " + text + (_translit ? "  [client sees: " + String.join(" ⏎ ", parts) + "]" : (parts.size() > 1 ? "  [" + parts.size() + " messages]" : "")));
		}
		long delay = 0;
		for (String part : parts)
		{
			final CreatureSay packet = new CreatureSay(bot, channel, bot.getName(), part);
			if (delay == 0)
			{
				broadcast(bot, channel, packet);
			}
			else
			{
				ThreadPool.schedule(() -> broadcast(bot, channel, packet), delay);
			}
			delay += typingMs(part);
		}
	}

	/** Core 18.11: one message of a line to the ones who hear the channel (the old body of say). */
	private static void broadcast(Player bot, ChatType channel, CreatureSay packet)
	{
		if ((channel == ChatType.SHOUT) || (channel == ChatType.TRADE))
		{
			for (Player player : World.getPlayers())
			{
				if (player != bot)
				{
					player.sendPacket(packet);
				}
			}
		}
		else if (channel == ChatType.PARTY)
		{
			final Party party = bot.getParty();
			if (party != null)
			{
				party.broadcastPacket(packet);
			}
		}
		else if (channel == ChatType.PARTYROOM_ALL)
		{
			// Core 18.11d: the command channel chat of a raid (several squads).
			final Party party = bot.getParty();
			if ((party != null) && party.isInCommandChannel())
			{
				party.getCommandChannel().broadcastPacket(packet);
			}
			else if (party != null)
			{
				party.broadcastPacket(packet);
			}
		}
		else if ((channel == ChatType.CLAN) || (channel == ChatType.ALLIANCE))
		{
			// Core 18.11c: the clan / alliance chat of the bots.
			final org.l2jmobius.gameserver.entity.clan.Clan clan = bot.getClan();
			if (clan != null)
			{
				if ((channel == ChatType.ALLIANCE) && (clan.getAllyId() > 0))
				{
					for (org.l2jmobius.gameserver.entity.clan.Clan c : AiClanCore.allies(clan))
					{
						c.broadcastToOnlineMembers(packet);
					}
				}
				else
				{
					clan.broadcastToOnlineMembers(packet);
				}
			}
		}
		else
		{
			bot.broadcastPacket(packet);
		}
	}

	/** Core 06.11 (AiRescue): a shout heard by everybody online (GlobalChat = GLOBAL). */
	static void shout(Player bot, String text)
	{
		say(bot, ChatType.SHOUT, text);
	}

	/** Core 06.11 (AiRescue): a line heard by the players around the bot. */
	static void sayNear(Player bot, String text)
	{
		say(bot, ChatType.GENERAL, text);
	}

	/** Core 06.11b: a real player (not a bot) is within {@code range} - someone who would read the bot's local chat. */
	static boolean realPlayerNear(Player bot, int range)
	{
		for (Player p : World.getVisibleObjectsInRange(bot, Player.class, range))
		{
			if ((p != bot) && p.isOnline() && !AiBotManager.getInstance().isBot(p))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0037 (voice): the live players in the game - online, not bots, with a client attached (an offline trader does not speak). */
	static List<Player> realPlayers()
	{
		final List<Player> out = new ArrayList<>();
		for (Player p : World.getPlayers())
		{
			if ((p != null) && p.isOnline() && !AiBotManager.getInstance().isBot(p) && (p.getClient() != null) && !p.getClient().isDetached())
			{
				out.add(p);
			}
		}
		return out;
	}

	/**
	 * ADR-0037 (voice): a line the voice helper recognized, shown to the speaking player only - as the core shows his own line (ChatWhisper:
	 * a whisper as "->" + the receiver's name; ChatGeneral: his own name), transliterated and cut like a bot's line ({@link #parts}).
	 * @param to the receiver of a whisper, else {@code null}
	 */
	static void echo(Player player, Player to, ChatType type, String text)
	{
		if ((player == null) || (text == null) || text.isBlank())
		{
			return;
		}
		final String shown = ((type == ChatType.WHISPER) && (to != null)) ? "->" + to.getName() : player.getName();
		for (String part : parts(text))
		{
			player.sendPacket(new CreatureSay(player, type, shown, part));
		}
	}

	/** ADR-0143: one of the two is a bot of the dungeon lab and the other is a bot of the world (a live player may join the lab's party to watch). */
	static boolean labApart(Player a, Player b)
	{
		final boolean la = AiDungeonLab.is(a.getName());
		final boolean lb = AiDungeonLab.is(b.getName());
		return (la != lb) && AiBotManager.getInstance().isBot(la ? b : a);
	}

	/**
	 * ADR-0143: a line of the dungeon lab to a live player, shown as a whisper from a name no character bears ("Claude"); cut and
	 * transliterated like a bot's line ({@link #parts}).
	 */
	static void labLine(Player to, String from, String text)
	{
		if ((to == null) || (text == null) || text.isBlank())
		{
			return;
		}
		for (String part : parts(text))
		{
			to.sendPacket(new CreatureSay(to, ChatType.WHISPER, from, part));
		}
	}

	/**
	 * ADR-0039 (voice): a system line to a live player (a refused voice whisper: "Чтобы шепнуть, укажите имя"), transliterated like a bot's
	 * line - the NA client has no Cyrillic glyphs.
	 */
	static void note(Player player, String text)
	{
		if ((player == null) || (text == null) || text.isBlank())
		{
			return;
		}
		player.sendMessage(_translit ? transliterate(text) : text);
	}

	/**
	 * Core 16.11e: the wipe - a bot that owes a live player money of a buff deal pays it straight into his bag before it leaves the world
	 * (wherever both are; the core's own transfer of the adena item, nothing is created).
	 * @return adena moved (0: none)
	 */
	static int payOut(Player from, Player to, int amount)
	{
		if ((from == null) || (to == null) || (amount <= 0) || (from.getAdena() < amount) || from.isProcessingTransaction() || to.isProcessingTransaction())
		{
			return 0;
		}
		final Item adena = from.getInventory().getAdenaInstance();
		if (adena == null)
		{
			return 0;
		}
		final long before = to.getAdena();
		final Item moved = from.transferItem(ItemProcessType.TRANSFER, adena.getObjectId(), amount, to.getInventory(), to);
		final int got = moved == null ? 0 : (int) Math.max(0, to.getAdena() - before);
		if (dbg(from))
		{
			dbg(from, "TRADE", "paid out " + got + " adena to " + to.getName() + " (asked " + amount + ", the wipe)");
		}
		return got;
	}

	/**
	 * Core 06.11 (AiRescue: a bot short of the teleport fee asks; a bot near with money gives): one bot gives another adena through
	 * a real trade window - the same TradeList a player's trade uses (start, add the adena, both confirm, the core exchanges and
	 * checks both sides). The two stand next to each other; nothing is created.
	 * @return adena the receiver got (0: no trade)
	 */
	static int giveAdena(Player donor, Player receiver, int amount)
	{
		if ((donor == null) || (receiver == null) || (amount <= 0) || donor.isDead() || receiver.isDead() || donor.isProcessingTransaction() || receiver.isProcessingTransaction() || (donor.calculateDistance3D(receiver) > TRADE_RANGE) || (donor.getAdena() < amount) || (AiQuestLab.is(donor.getName()) != AiQuestLab.is(receiver.getName()))) // ADR-0059: what the quest lab gave stays with its bots, and nobody pays a test bot.
		{
			return 0;
		}
		final Item adena = donor.getInventory().getAdenaInstance();
		if (adena == null)
		{
			return 0;
		}
		final long before = receiver.getAdena();
		donor.startTrade(receiver);
		final org.l2jmobius.gameserver.network.holders.TradeList mine = donor.getActiveTradeList();
		final org.l2jmobius.gameserver.network.holders.TradeList theirs = receiver.getActiveTradeList();
		if ((mine == null) || (theirs == null) || (mine.addItem(adena.getObjectId(), amount) == null))
		{
			donor.cancelActiveTrade();
			return 0;
		}
		theirs.confirm();
		mine.confirm();
		if (donor.getActiveTradeList() != null)
		{
			donor.cancelActiveTrade();
		}
		final int got = (int) Math.max(0, receiver.getAdena() - before);
		if (dbg(donor))
		{
			dbg(donor, "TRADE", "gave " + got + " adena to " + receiver.getName() + " (asked " + amount + ")");
		}
		if (dbg(receiver))
		{
			dbg(receiver, "TRADE", "got " + got + " adena from " + donor.getName());
		}
		return got;
	}

	/**
	 * R4-fix U6 (hook H4): a player asks a bot to trade - the bot accepts (after a human moment) and takes gifts: when the player
	 * confirms and the bot puts nothing in, the bot confirms too. The bot never gives anything away through this window.
	 * @param onGift receives the gift in words ("1000 Adena, 5 Soulshot") after the exchange, or "" if the trade ended without one
	 */
	static void acceptGiftTrade(Player bot, Player requester, java.util.function.Consumer<String> onGift)
	{
		org.l2jmobius.commons.threads.ThreadPool.schedule(() ->
		{
			if (!bot.isOnline() || !requester.isOnline() || bot.isProcessingTransaction() || requester.isProcessingTransaction() || (bot.calculateDistance3D(requester) > TRADE_RANGE))
			{
				onGift.accept("");
				return;
			}
			bot.startTrade(requester);
			final long started = System.currentTimeMillis();
			final String[] offer = new String[]
			{
				""
			};
			final boolean[] confirmed = new boolean[1];
			final java.util.concurrent.ScheduledFuture<?>[] task = new java.util.concurrent.ScheduledFuture<?>[1];
			task[0] = org.l2jmobius.commons.threads.ThreadPool.scheduleAtFixedRate(() ->
			{
				try
				{
					final org.l2jmobius.gameserver.network.holders.TradeList mine = bot.getActiveTradeList();
					if (mine == null)
					{
						task[0].cancel(false);
						onGift.accept(confirmed[0] ? offer[0] : "");
						return;
					}
					final org.l2jmobius.gameserver.network.holders.TradeList theirs = requester.getActiveTradeList();
					if ((theirs != null) && !confirmed[0])
					{
						final java.util.List<String> items = new java.util.ArrayList<>();
						for (org.l2jmobius.gameserver.network.holders.TradeItem ti : theirs.getItems())
						{
							items.add(ti.getCount() + " " + ti.getItem().getName());
						}
						offer[0] = String.join(", ", items);
						if (theirs.isConfirmed() && (mine.getItemCount() == 0))
						{
							confirmed[0] = true;
							mine.confirm();
						}
					}
					if ((System.currentTimeMillis() - started) > 120_000)
					{
						bot.cancelActiveTrade();
					}
				}
				catch (Exception e)
				{
					task[0].cancel(false);
				}
			}, 1000, 1000);
		}, 1200 + org.l2jmobius.commons.util.Rnd.get(1500));
	}

	/**
	 * Bot accepts a party invitation, doing what RequestAnswerJoinParty does for answer "1" (accept).
	 * @return message for the requestor if the bot could not join, otherwise {@code null}
	 */
	/**
	 * Core 17.11d (user quiz): a live player asks the bot heading his party to change the loot ("давай лут по очереди со спойлом",
	 * "loot random") - Interlude has no packet for it, the party's type is set in place (the core reads it at every drop); the head
	 * of the band answers in its manner. The player's choice is remembered for the next band too.
	 * @return {@code true} when it was such a request (handled)
	 */
	static boolean lootRequest(Player human, String text)
	{
		final Party party = human.getParty();
		if ((party == null) || (party.getLeader() == null) || (party.getLeader() == human) || !AiBotManager.getInstance().isBot(party.getLeader()))
		{
			return false;
		}
		final PartyDistributionType type = parseLoot(text);
		if (type == null)
		{
			return false;
		}
		final Player leader = party.getLeader();
		HUMAN_LOOT.put(human.getName().toLowerCase(), type);
		if (party.getDistributionType() == type)
		{
			say(leader, ChatType.PARTY, "Добычу и так делим " + lootWords(type) + ".");
			return true;
		}
		if (!setLoot(party, type))
		{
			say(leader, ChatType.PARTY, "Не выходит переделить добычу - собери отряд сам, как тебе удобнее.");
			return true;
		}
		say(leader, ChatType.PARTY, "Будь по-твоему, " + human.getName() + ": отныне добычу делим " + lootWords(type) + ".");
		if (dbg(leader))
		{
			dbg(leader, "PARTY", "loot of the party set to " + type + " (asked by " + human.getName() + ": " + text + ")");
		}
		return true;
	}

	/** The type of a standing party in place (Interlude has no packet for it); the core reads it at every drop. @return {@code false} - not set */
	static boolean setLoot(Party party, PartyDistributionType type)
	{
		try
		{
			final java.lang.reflect.Field f = Party.class.getDeclaredField("_distributionType");
			f.setAccessible(true);
			f.set(party, type);
			return true;
		}
		catch (Exception e)
		{
			return false;
		}
	}

	/** Core 17.11d: the loot type asked for in words (it must name loot / drop and a way), or {@code null}. */
	static PartyDistributionType parseLoot(String text)
	{
		final String t = text.toLowerCase();
		if (!(t.contains("лут") || t.contains("дроп") || t.contains("добыч") || t.contains("loot") || t.contains("drop")))
		{
			return null;
		}
		final boolean spoil = t.contains("спойл") || t.contains("споил") || t.contains("spoil") || t.contains("разделк") || t.contains("включая");
		if (t.contains("очеред") || t.contains("by turn") || t.contains("turn"))
		{
			return spoil ? PartyDistributionType.BY_TURN_INCLUDING_SPOIL : PartyDistributionType.BY_TURN;
		}
		if (t.contains("случайн") || t.contains("рандом") || t.contains("жреб") || t.contains("random"))
		{
			return spoil ? PartyDistributionType.RANDOM_INCLUDING_SPOIL : PartyDistributionType.RANDOM;
		}
		if (t.contains("нашёл") || t.contains("нашел") || t.contains("нашедш") || t.contains("поднял") || t.contains("себе") || t.contains("finder"))
		{
			return PartyDistributionType.FINDERS_KEEPERS;
		}
		return null;
	}

	private static String lootWords(PartyDistributionType type)
	{
		return switch (type)
		{
			case FINDERS_KEEPERS -> "по правилу «кто нашёл - того и добыча»";
			case RANDOM -> "по жребию";
			case RANDOM_INCLUDING_SPOIL -> "по жребию, и дары разделки тоже";
			case BY_TURN -> "по очереди";
			case BY_TURN_INCLUDING_SPOIL -> "по очереди, и дары разделки тоже";
		};
	}

	/** Core 17.11 (user quiz): the loot type a live player chose for his last own party - a bot inviting him uses it. */
	private static final Map<String, PartyDistributionType> HUMAN_LOOT = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Core 17.11 (user quiz): the bots share drop and spoil equally - a party a bot makes is "by turn, spoil included"; a live player
	 * decides the loot of a party with him: his own party keeps his choice, a bot inviting him uses the type of his last party.
	 */
	static PartyDistributionType lootFor(Player leader, Player invited)
	{
		if (!AiBotManager.getInstance().isBot(leader))
		{
			return leader.getPartyDistributionType() == null ? PartyDistributionType.FINDERS_KEEPERS : leader.getPartyDistributionType();
		}
		if ((invited != null) && !AiBotManager.getInstance().isBot(invited))
		{
			return HUMAN_LOOT.getOrDefault(invited.getName().toLowerCase(), PartyDistributionType.FINDERS_KEEPERS);
		}
		return PartyDistributionType.BY_TURN_INCLUDING_SPOIL;
	}

	/** Core 26.11c (user quiz 26.11): a party with one who hit the bot is out of the question this long (the drain under the limits is no hit). */
	static final long PARTY_GRUDGE_MS = 30 * 60_000L;

	/** Core 26.11c (user quiz 26.11: "if you hit a bot, it does not invite you to a party"): {@code bot} was hit by {@code other} lately. */
	static boolean hitBy(Player bot, Player other)
	{
		final AiBot b = (bot == null) || (other == null) ? null : AiBotManager.getInstance().getBot(bot.getName());
		return (b != null) && b.getPersona().attackedRecentlyBy(other.getName(), PARTY_GRUDGE_MS);
	}

	public static String acceptPartyInvite(Player bot, Player requestor)
	{
		if (bot.isInParty())
		{
			return bot.getName() + " is already in a party.";
		}
		if (AiQuestLab.is(bot.getName()) || AiQuestLab.is(requestor.getName()))
		{
			return "A quest lab bot plays its quest alone - no party."; // ADR-0059: the test of a quest is not helped and helps nobody.
		}
		if (labApart(bot, requestor))
		{
			return "A dungeon lab bot parties only with the lab's own bots."; // ADR-0143.
		}
		if (hitBy(bot, requestor))
		{
			return bot.getName() + " was attacked by " + requestor.getName() + " lately - no party.";
		}
		if (!AiBotManager.getInstance().isBot(requestor) && (requestor.getPartyDistributionType() != null))
		{
			HUMAN_LOOT.put(requestor.getName().toLowerCase(), requestor.getPartyDistributionType()); // Core 17.11: his choice, remembered.
		}
		final Party party = requestor.getParty();
		if (party != null)
		{
			if (!party.isLeader(requestor))
			{
				return "Only the party leader can invite.";
			}
			if (party.getMemberCount() >= MAX_PARTY_MEMBERS)
			{
				return "The party is full.";
			}
			requestor.sendPacket(new JoinParty(1));
			bot.joinParty(party);
		}
		else
		{
			// RequestJoinParty sets the loot type only in createNewParty(), which is skipped for bots (hook H2) -> default it,
			// otherwise PartySmallWindowAdd fails with NPE and the client shows no party window.
			if ((requestor.getPartyDistributionType() == null) || AiBotManager.getInstance().isBot(requestor))
			{
				requestor.setPartyDistributionType(lootFor(requestor, bot)); // Core 17.11: bots - by turn, spoil included.
			}
			requestor.sendPacket(new JoinParty(1));
			requestor.setParty(new Party(requestor, requestor.getPartyDistributionType()));
			bot.joinParty(requestor.getParty());
		}
		return null;
	}

	/** Bot declines a party invitation (requestor sees the standard "declined" result). */
	public static void declinePartyInvite(Player requestor)
	{
		requestor.sendPacket(new JoinParty(0));
	}

	/**
	 * Core 15.11 (user: "BD and SWS must invite to a party to dance"): the bot invites a player to its party like RequestJoinParty -
	 * the player gets the game's invitation window and his answer goes through the core (RequestAnswerJoinParty); a bot is joined at
	 * once. The bot must be the leader of its party (or have none).
	 * @return {@code null} if the invitation went out (or the bot joined), else the reason in words
	 */
	static String invite(Player bot, Player target)
	{
		if ((bot == null) || (target == null) || (bot == target))
		{
			return "некого приглашать";
		}
		if (target.isInParty())
		{
			return (bot.getParty() == target.getParty()) ? null : "уже в другой пати";
		}
		if (AiQuestLab.is(bot.getName()) || AiQuestLab.is(target.getName()))
		{
			return "бот лаборатории квестов - без пати"; // ADR-0059: the test of a quest is not helped and helps nobody.
		}
		if (labApart(bot, target))
		{
			return "бот лаборатории подземелий - пати только со своими"; // ADR-0143.
		}
		if (hitBy(bot, target) || hitBy(target, bot))
		{
			return "он меня бил - в пати не зову"; // Core 26.11c (user quiz 26.11).
		}
		final Party party = bot.getParty();
		if (party != null)
		{
			if (!party.isLeader(bot))
			{
				return "я не лидер пати";
			}
			if (party.getMemberCount() >= MAX_PARTY_MEMBERS)
			{
				return "пати полная";
			}
		}
		if (AiBotManager.getInstance().isBot(target))
		{
			return acceptPartyInvite(target, bot);
		}
		if (bot.isProcessingRequest() || target.isProcessingRequest())
		{
			return "занят другим запросом";
		}
		if (party != null)
		{
			if (party.getPendingInvitation() && !party.isInvitationRequestExpired())
			{
				return "уже жду ответа на приглашение";
			}
			bot.onTransactionRequest(target);
			target.sendPacket(new AskJoinParty(bot.getName(), party.getDistributionType()));
			party.setPendingInvitation(true);
			return null;
		}
		final PartyDistributionType loot = lootFor(bot, target); // Core 17.11: the live player's own choice of his last party.
		bot.setPartyDistributionType(loot);
		target.sendPacket(new AskJoinParty(bot.getName(), loot));
		bot.onTransactionRequest(target);
		return null;
	}

	/** Core 15.11: the leader bot takes a member out of its party (the buyer of a sale party, after the buffs). */
	static void expel(Player leader, Player member)
	{
		final Party party = leader == null ? null : leader.getParty();
		if ((party != null) && (member != null) && party.isLeader(leader) && party.containsPlayer(member) && (leader != member))
		{
			party.removePartyMember(member, PartyMessageType.EXPELLED);
		}
	}

	/** Core 15.11: town indices (AiData.getTowns) where one of these NPCs stands (its spawn within 6000 of the town's gatekeeper). */
	static java.util.Set<Integer> townsWith(java.util.Collection<Integer> npcIds)
	{
		final java.util.Set<Integer> towns = new java.util.HashSet<>();
		for (int id : npcIds)
		{
			final Spawn spawn = SpawnTable.getInstance().getAnySpawn(id);
			if (spawn != null)
			{
				final int town = AiRoutes.nearestTown(spawn.getX(), spawn.getY());
				if (town >= 0)
				{
					towns.add(town);
				}
			}
		}
		return towns;
	}

	/**
	 * Core 15.11 (user: "the player buys shots from the bots"): a player opened a trade with the bot for an agreed sale - the bot puts
	 * the goods in the window and confirms when the player's side holds at least the price in adena and the player confirmed; the
	 * core exchanges both sides (the same TradeList as a player's trade). Nothing is created.
	 * @param onDone receives the adena the bot got (0 = no exchange)
	 */
	static void sellTrade(Player bot, Player buyer, int itemId, int count, int price, java.util.function.IntConsumer onDone)
	{
		org.l2jmobius.commons.threads.ThreadPool.schedule(() ->
		{
			final Item goods = bot.getInventory().getItemByItemId(itemId);
			if (AiCompanion.keeps(bot, itemId))
			{
				onDone.accept(0); // ADR-0089: a thing of the companion's kit is never sold.
				return;
			}
			if (!bot.isOnline() || !buyer.isOnline() || bot.isProcessingTransaction() || buyer.isProcessingTransaction() || (bot.calculateDistance3D(buyer) > TRADE_RANGE) || (goods == null) || (goods.getCount() < count))
			{
				onDone.accept(0);
				return;
			}
			final long before = bot.getAdena();
			bot.startTrade(buyer);
			final org.l2jmobius.gameserver.network.holders.TradeList mine = bot.getActiveTradeList();
			if ((mine == null) || (mine.addItem(goods.getObjectId(), count) == null))
			{
				bot.cancelActiveTrade();
				onDone.accept(0);
				return;
			}
			final long started = System.currentTimeMillis();
			final java.util.concurrent.ScheduledFuture<?>[] task = new java.util.concurrent.ScheduledFuture<?>[1];
			task[0] = org.l2jmobius.commons.threads.ThreadPool.scheduleAtFixedRate(() ->
			{
				try
				{
					final org.l2jmobius.gameserver.network.holders.TradeList own = bot.getActiveTradeList();
					if (own == null)
					{
						task[0].cancel(false);
						onDone.accept((int) Math.max(0, bot.getAdena() - before));
						return;
					}
					final org.l2jmobius.gameserver.network.holders.TradeList theirs = buyer.getActiveTradeList();
					if ((theirs != null) && theirs.isConfirmed() && !own.isConfirmed())
					{
						long adena = 0;
						for (org.l2jmobius.gameserver.network.holders.TradeItem ti : theirs.getItems())
						{
							if (ti.getItem().getId() == 57)
							{
								adena += ti.getCount();
							}
						}
						if (adena >= price)
						{
							own.confirm();
						}
					}
					if ((System.currentTimeMillis() - started) > 120_000)
					{
						bot.cancelActiveTrade();
					}
				}
				catch (Exception e)
				{
					task[0].cancel(false);
				}
			}, 1000, 1000);
		}, 1200 + org.l2jmobius.commons.util.Rnd.get(1500));
	}

	// ---------------------------------------------------------------- Phase 2b: duels (AiPvp)

	/** Both can duel here (not in town / siege / PvP zone, not busy) and stand within the core's 250. */
	static boolean canDuel(Player a, Player b)
	{
		return (a != null) && (b != null) && a.canDuel() && b.canDuel() && a.isInsideRadius2D(b, 240) && (a.getPvpFlag() == 0) && (b.getPvpFlag() == 0);
	}

	/** A bot challenges a real player: the player gets the game's duel window (his answer starts the duel in the core). */
	static boolean askDuel(Player bot, Player target)
	{
		if (!canDuel(bot, target) || target.isProcessingRequest() || bot.isProcessingRequest())
		{
			return false;
		}
		bot.onTransactionRequest(target);
		target.sendPacket(new org.l2jmobius.gameserver.network.serverpackets.ExDuelAskStart(bot.getName(), 0));
		final org.l2jmobius.gameserver.network.serverpackets.SystemMessage msg = new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(org.l2jmobius.gameserver.network.SystemMessageId.S1_HAS_CHALLENGED_YOU_TO_A_DUEL);
		msg.addString(bot.getName());
		target.sendPacket(msg);
		return true;
	}

	/** Two bots agreed (or a bot accepted a player's challenge, hook H6): the core's duel with its countdown. */
	static boolean startDuel(Player requestor, Player other)
	{
		if (!canDuel(requestor, other) || requestor.isInDuel() || other.isInDuel())
		{
			return false;
		}
		org.l2jmobius.gameserver.managers.DuelManager.getInstance().addDuel(requestor, other, 0);
		return true;
	}

	/** A bot said no to a player's duel challenge (hook H6): the player sees the game's "declined" message. */
	static void declineDuel(Player requestor, Player bot)
	{
		final org.l2jmobius.gameserver.network.serverpackets.SystemMessage msg = new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(org.l2jmobius.gameserver.network.SystemMessageId.S1_HAS_DECLINED_YOUR_CHALLENGE_TO_A_DUEL);
		msg.addPcName(bot);
		requestor.sendPacket(msg);
	}

	/** The opponent of a bot in a 1-vs-1 duel, or null. */
	static Player duelOpponent(Player bot)
	{
		if ((bot == null) || !bot.isInDuel())
		{
			return null;
		}
		final org.l2jmobius.gameserver.entity.actor.holders.player.Duel duel = org.l2jmobius.gameserver.managers.DuelManager.getInstance().getDuel(bot.getDuelId());
		if ((duel == null) || duel.isPartyDuel())
		{
			return null;
		}
		return duel.getPlayerA() == bot ? duel.getPlayerB() : duel.getPlayerA();
	}

	/** Phase 2 (AiGroup): the bot leaves its party like a player (/leave). */
	public static void leaveParty(Player bot)
	{
		if ((bot != null) && bot.isInParty())
		{
			bot.leaveParty();
		}
	}

	/** Phase 2 (AiGroup): the lead goes to another member (the best damage dealer, the quest owner). */
	public static void setLeader(Party party, Player leader)
	{
		if ((party != null) && (leader != null) && party.containsPlayer(leader) && !party.isLeader(leader) && !leader.isInDuel())
		{
			party.changePartyLeader(leader.getName());
		}
	}

	/**
	 * Phase 2 (AiGroup bargain «останусь за банки»): one bot gives another items through a real trade window, like
	 * {@link #giveAdena}. Equipped items are never given.
	 * @return the count the receiver got (0: no trade)
	 */
	static int giveItem(Player donor, Player receiver, int itemId, int count)
	{
		return giveItem(donor, receiver, itemId, count, false);
	}

	/**
	 * ADR-0117 (owner 25.12: "the dead lying on the ground can hand their scrolls to the survivors"): {@link #giveItem} from a dead
	 * donor - the same trade, the same guards. Only AiRevive.handOver asks, only for resurrection scrolls.
	 */
	static int giveFromDead(Player donor, Player receiver, int itemId, int count)
	{
		return giveItem(donor, receiver, itemId, count, true);
	}

	private static int giveItem(Player donor, Player receiver, int itemId, int count, boolean deadDonor)
	{
		if (AiCompanion.keeps(donor, itemId))
		{
			return 0; // ADR-0089 (owner quiz 20.12): a thing of the companion's kit is never traded away.
		}
		if ((donor == null) || (receiver == null) || (count <= 0) || (donor.isDead() != deadDonor) || receiver.isDead() || donor.isProcessingTransaction() || receiver.isProcessingTransaction() || (donor.calculateDistance3D(receiver) > TRADE_RANGE) || (AiQuestLab.is(donor.getName()) != AiQuestLab.is(receiver.getName()))) // ADR-0059: the quest lab's items do not leave its bots, nor come to them.
		{
			return 0;
		}
		final Item item = donor.getInventory().getItemByItemId(itemId);
		if ((item == null) || item.isEquipped() || (item.getCount() < count))
		{
			return 0;
		}
		final long before = receiver.getInventory().getInventoryItemCount(itemId, -1);
		donor.startTrade(receiver);
		final org.l2jmobius.gameserver.network.holders.TradeList mine = donor.getActiveTradeList();
		final org.l2jmobius.gameserver.network.holders.TradeList theirs = receiver.getActiveTradeList();
		if ((mine == null) || (theirs == null) || (mine.addItem(item.getObjectId(), count) == null))
		{
			donor.cancelActiveTrade();
			return 0;
		}
		theirs.confirm();
		mine.confirm();
		if (donor.getActiveTradeList() != null)
		{
			donor.cancelActiveTrade();
		}
		final int got = (int) Math.max(0, receiver.getInventory().getInventoryItemCount(itemId, -1) - before);
		if (dbg(donor))
		{
			dbg(donor, "TRADE", "gave " + got + " x " + item.getName() + " to " + receiver.getName());
		}
		return got;
	}

	public static boolean isTranslit()
	{
		return _translit;
	}
	
	public static void setTranslit(boolean value)
	{
		_translit = value;
	}
	
	/** Russian Cyrillic -> Latin (GOST-like, chat style). Other characters are kept. */
	static String transliterate(String text)
	{
		final StringBuilder sb = new StringBuilder(text.length() + 8);
		for (int i = 0; i < text.length(); i++)
		{
			final char c = text.charAt(i);
			final char lower = Character.toLowerCase(c);
			String mapped = null;
			for (int j = 0; j < CYR.length; j++)
			{
				if (CYR[j].charAt(0) == lower)
				{
					mapped = LAT[j];
					break;
				}
			}
			if (mapped == null)
			{
				sb.append(c);
			}
			else if (Character.isUpperCase(c) && !mapped.isEmpty())
			{
				sb.append(Character.toUpperCase(mapped.charAt(0))).append(mapped, 1, mapped.length());
			}
			else
			{
				sb.append(mapped);
			}
		}
		return sb.toString();
	}
	
	/**
	 * Core 18.11: the line as the client shows it (transliterated, one line), cut into messages of at most {@link #CHAT_PART}
	 * characters - at the end of a sentence if one fits, else at a comma / dash, else at a space; at most {@value #MAX_PARTS}.
	 */
	static List<String> parts(String text)
	{
		String rest = (_translit ? transliterate(text) : text).replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
		final List<String> out = new ArrayList<>();
		while (!rest.isEmpty() && (out.size() < MAX_PARTS))
		{
			if (rest.length() <= CHAT_PART)
			{
				out.add(rest);
				break;
			}
			int cut = -1;
			for (String end : new String[]
			{
				". ",
				"! ",
				"? ",
				"… ",
				"; "
			})
			{
				final int i = rest.lastIndexOf(end, CHAT_PART - 1);
				if (i > (CHAT_PART / 3))
				{
					cut = Math.max(cut, i + 1);
				}
			}
			if (cut < 0)
			{
				for (String soft : new String[]
				{
					", ",
					" — ",
					" - ",
					": "
				})
				{
					final int i = rest.lastIndexOf(soft, CHAT_PART - 1);
					if (i > (CHAT_PART / 3))
					{
						cut = Math.max(cut, i + 1);
					}
				}
			}
			if (cut < 0)
			{
				final int i = rest.lastIndexOf(' ', CHAT_PART);
				cut = i > 0 ? i : CHAT_PART;
			}
			out.add(rest.substring(0, cut).trim());
			rest = rest.substring(cut).trim();
		}
		return out;
	}

	/** Core 18.11: the pause before the next message of a split line - as if the bot typed it (1.5 .. 4 s). */
	private static long typingMs(String part)
	{
		return Math.min(4000, 1500 + (part.length() * 20L));
	}

	// ---------------------------------------------------------------- economy (same rules for players and bots)
	
	/** Result of a craft / crystallization: performed = materials and fee were taken; success = the product was given. */
	public record CraftResult(boolean performed, boolean success, String message)
	{
	}
	
	/** @return what is missing for this recipe (text), or {@code null} if the player has every ingredient and the fee */
	public static String missingForCraft(Player player, AiData.Recipe recipe)
	{
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < recipe.ingredients().length; i++)
		{
			final int[] ing = recipe.ingredients()[i];
			final int have = player.getInventory().getInventoryItemCount(ing[0], -1, false) - AiCrystal.owes(player.getName(), ing[0]); // Review 23.12: the crystals owed to a live player are his.
			if (have < ing[1])
			{
				sb.append(sb.length() > 0 ? ", " : "").append(recipe.ingredientNames().get(i)).append(' ').append(ing[1] - have);
			}
		}
		final int fee = craftFee(player, recipe);
		if (player.getAdena() < fee)
		{
			sb.append(sb.length() > 0 ? ", " : "").append("adena ").append(fee - player.getAdena());
		}
		return sb.length() == 0 ? null : sb.toString();
	}

	/**
	 * Core 14.11: the crafters' fee this character pays - players the recipe's fee, bots life.ini BotCraftFeePercent of it (the B
	 * weapon is 3.9 kk at the crafter, a bot of 55-65 earns 60-250 k an hour).
	 */
	public static int craftFee(Player player, AiData.Recipe recipe)
	{
		if ((recipe == null) || (recipe.fee() <= 0))
		{
			return 0;
		}
		return (player != null) && AiBotManager.getInstance().isBot(player) ? botCraftFee(recipe.fee()) : recipe.fee();
	}

	/** Core 14.11: a bot's share of a crafter's fee. */
	public static int botCraftFee(int fee)
	{
		return (int) ((long) fee * AiLife.botCraftFeePercent() / 100);
	}
	
	/**
	 * Craft by an NPC crafter: takes the ingredients (equipped items are never used) and the fee, then rolls the recipe's
	 * success rate. On failure the materials are lost, like dwarven crafting.
	 */
	public static synchronized CraftResult craft(Player player, AiData.Recipe recipe, WorldObject npc)
	{
		final CraftResult own = AiDwarfWork.ownCraft(player, recipe); // ADR-1009: a bot dwarf makes it with its own skill - no fee, the recipe stays.
		if (own != null)
		{
			return own;
		}
		final String missing = missingForCraft(player, recipe);
		if (missing != null)
		{
			if (dbg(player))
			{
				dbg(player, "CRAFT", "cannot craft " + recipe.name() + " (recipe " + recipe.id() + ") at " + (npc == null ? "-" : npc.getName()) + ": missing " + missing);
			}
			return new CraftResult(false, false, "Not enough: " + missing + ".");
		}
		// Core 01.12c: a real free slot (validateCapacityByItemId let a stack in over the limit - the core then drops it).
		if (!AiBag.roomFor(player, recipe.product(), recipe.count(), 0, "craft " + recipe.name()) || !player.getInventory().validateWeight(0))
		{
			if (dbg(player))
			{
				dbg(player, "CRAFT", "cannot craft " + recipe.name() + ": inventory full / overweight");
			}
			return new CraftResult(false, false, "Your inventory is full.");
		}
		for (int[] ing : recipe.ingredients())
		{
			if (!player.destroyItemByItemId(ItemProcessType.CRAFT, ing[0], ing[1], npc, false))
			{
				return new CraftResult(false, false, "Could not take the materials.");
			}
		}
		final int fee = craftFee(player, recipe);
		if ((fee > 0) && !player.reduceAdena(ItemProcessType.FEE, fee, npc, false))
		{
			return new CraftResult(false, false, "Could not take the fee.");
		}
		final boolean ok = Rnd.get(100) < recipe.rate();
		if (dbg(player))
		{
			final List<String> used = new ArrayList<>();
			for (int i = 0; i < recipe.ingredients().length; i++)
			{
				used.add(recipe.ingredientNames().get(i) + " x" + recipe.ingredients()[i][1]);
			}
			dbg(player, "CRAFT", (ok ? "SUCCESS " : "FAILED ") + recipe.name() + " x" + recipe.count() + " (recipe " + recipe.id() + ", " + recipe.rate() + "%) at " + (npc == null ? "-" : npc.getName()) + ", used " + used + ", fee " + fee + (fee != recipe.fee() ? " (bot share of " + recipe.fee() + ")" : "") + ", adena left " + player.getAdena());
		}
		if (ok)
		{
			player.addItem(ItemProcessType.CRAFT, recipe.product(), recipe.count(), npc, true);
			return new CraftResult(true, true, "Success: " + recipe.name() + (recipe.count() > 1 ? " x" + recipe.count() : "") + ".");
		}
		return new CraftResult(true, false, "The craft of " + recipe.name() + " failed (" + recipe.rate() + "% chance). The materials are lost.");
	}
	
	/** Crystallization fee: 1% of the item's reference price, at least 100 adena. */
	public static int crystallizeFee(Item item)
	{
		return Math.max(100, item.getTemplate().getReferencePrice() / 100);
	}
	
	/** @return {@code true} if the item can be crystallized by the Supply Crafter (D grade or higher, not equipped, not a quest item) */
	public static boolean canCrystallize(Item item)
	{
		if (item == null)
		{
			return false;
		}
		final ItemTemplate t = item.getTemplate();
		return !item.isEquipped() && !item.isQuestItem() && t.isCrystallizable() && (t.getCrystalType().getLevel() > 0) && (item.getCrystalCount() > 0);
	}
	
	/** @return how many crystals of this kind the bot's own junk gives at the Supply Crafter - the count {@link #crystallize} hands out (14.12, shot kit) */
	public static int junkCrystals(Player player, int crystalId, java.util.Set<Integer> wish)
	{
		int sum = 0;
		for (Item item : AiCrystal.candidates(player, wish)) // ADR-0101: what the CRYSTALLIZE step breaks - only the pieces of the owner's list, ADR-0103 (ADR-0078: the same wish).
		{
			if (canCrystallize(item) && (item.getTemplate().getCrystalItemId() == crystalId))
			{
				sum += item.getCrystalCount();
			}
		}
		return sum;
	}

	/** Crystallization service (the dwarf skill as an NPC service): the item is destroyed, its crystals are given. */
	public static synchronized CraftResult crystallize(Player player, int objectId, WorldObject npc)
	{
		final Item item = player.getInventory().getItemByObjectId(objectId);
		if (AiCompanion.keeps(player, item))
		{
			return new CraftResult(false, false, "This item cannot be crystallized."); // ADR-0089: a thing of the companion's kit.
		}
		if ((item == null) || !canCrystallize(item))
		{
			return new CraftResult(false, false, "This item cannot be crystallized.");
		}
		final int fee = crystallizeFee(item);
		if (player.getAdena() < fee)
		{
			return new CraftResult(false, false, "You need " + fee + " adena.");
		}
		final int crystalId = item.getTemplate().getCrystalItemId();
		final int crystals = item.getCrystalCount();
		final String name = item.getTemplate().getName();
		if (!AiBag.roomFor(player, crystalId, crystals, 1, "crystals of " + name))
		{
			return new CraftResult(false, false, "Your inventory is full."); // Core 01.12c: a bag over its limit - the crystals would be dropped.
		}
		if (!player.destroyItem(ItemProcessType.CRAFT, item, npc, false) || !player.reduceAdena(ItemProcessType.FEE, fee, npc, false))
		{
			return new CraftResult(false, false, "Could not crystallize the item.");
		}
		player.addItem(ItemProcessType.CRAFT, crystalId, crystals, npc, true);
		if (dbg(player))
		{
			dbg(player, "CRAFT", "crystallized " + name + " -> " + itemName(crystalId) + " x" + crystals + ", fee " + fee + ", adena left " + player.getAdena());
		}
		return new CraftResult(true, true, name + " -> " + crystals + " crystals.");
	}

	// ---------------------------------------------------------------- ADR-0101: a crystallizer bot (Crystallize 248) - AiCrystalDeal

	/** @return the level of the character's Crystallize (the Artisan line), 0 - none; RequestCrystallizeItem reads the same */
	static int crystallizeLevel(Player player)
	{
		return player == null ? 0 : Math.max(0, player.getSkillLevel(CommonSkill.CRYSTALLIZE.getId()));
	}

	/**
	 * The rules of RequestCrystallizeItem for the crystallizer's own skill: a crystallizable piece with crystals, its grade within the skill
	 * level (C needs 2, B 3, A 4, S 5), not hero / shadow / time-limited / augmented; besides - not worn, not a quest item, not a stack.
	 */
	static boolean mayBreak(Player gnome, Item item)
	{
		if ((item == null) || item.isEquipped() || item.isQuestItem() || item.isStackable() || item.isHeroItem() || item.isShadowItem() || item.isTimeLimitedItem() || item.isAugmented())
		{
			return false;
		}
		final ItemTemplate t = item.getTemplate();
		final int grade = t.getCrystalType().getLevel();
		return t.isCrystallizable() && (grade > 0) && (t.getCrystalCount() > 0) && (item.getCrystalCount() > 0) && (crystallizeLevel(gnome) >= grade);
	}

	/** {@link #mayBreak(Player, Item)} of a piece of the crystallizer's bag by its object id ({@code false} - not there). */
	static boolean mayBreak(Player gnome, int objectId)
	{
		return (gnome != null) && mayBreak(gnome, gnome.getInventory().getItemByObjectId(objectId));
	}

	/**
	 * Review 23.12: a piece of a bot's own bag another rule keeps - the enchant spare (ADR-0066), the spare under a PK-limited weapon
	 * (ADR-0086), the clan's piece and the one carried to a live player (ADR-0088), the companion's kit (ADR-0089), a dear item - is never
	 * crystallized, whoever asks (the path asks itself, not only AiCrystal.candidates).
	 */
	static boolean keptFromBreak(Player player, Item item)
	{
		final int id = item.getObjectId();
		return AiCompanion.keeps(player, item) || AiClanBring.carried(id) || AiBag.expensive(item.getId()) || AiClanStock.heldForClan(player).contains(id) || AiEnchantSpare.spareObjects(player).contains(id) || (pkSpare(player, profile(player)) == id);
	}

	/** The crystallizer breaks a piece of its bag itself (the dwarf's skill as RequestCrystallizeItem: no NPC, no fee). */
	static synchronized CraftResult crystallizeOwn(Player player, int objectId)
	{
		final Item item = player == null ? null : player.getInventory().getItemByObjectId(objectId);
		// A piece of an order (AiCrystal.held) is the client's - his rules were asked when it came; the crystallizer's own rules are not its.
		if ((item == null) || AiCompanion.keeps(player, item) || (!AiCrystal.held(objectId) && keptFromBreak(player, item)) || !mayBreak(player, item))
		{
			return new CraftResult(false, false, "This item cannot be crystallized.");
		}
		if (player.isInStoreMode() || (player.getActiveTradeList() != null))
		{
			return new CraftResult(false, false, "Busy."); // RequestCrystallizeItem: not in a store; a piece of an open trade window is not destroyed.
		}
		final int crystalId = item.getTemplate().getCrystalItemId();
		final int crystals = item.getCrystalCount();
		final String name = item.getTemplate().getName();
		if (!AiBag.roomFor(player, crystalId, crystals, 1, "crystals of " + name))
		{
			return new CraftResult(false, false, "Your inventory is full.");
		}
		if (!player.destroyItem(ItemProcessType.CRAFT, item, player, false))
		{
			return new CraftResult(false, false, "Could not crystallize the item.");
		}
		player.addItem(ItemProcessType.CRAFT, crystalId, crystals, player, true);
		if (dbg(player))
		{
			dbg(player, "CRAFT", "crystallized with its own skill " + name + " -> " + itemName(crystalId) + " x" + crystals);
		}
		return new CraftResult(true, true, name + " -> " + crystals + " crystals.");
	}

	/**
	 * A bot's piece broken by the crystallizer bot next to it, in one call: the piece goes over in a trade, the crystallizer breaks it, the
	 * crystals come back in a trade less {@code feePercent} % (rounded down). The piece that could not be broken comes back as it is.
	 * @return the crystals the client got (0 - nothing broken)
	 */
	static synchronized int crystallizeFor(Player client, Player gnome, int objectId, int feePercent)
	{
		final Item item = client == null ? null : client.getInventory().getItemByObjectId(objectId);
		if ((gnome == null) || (item == null) || keptFromBreak(client, item) || !mayBreak(gnome, item))
		{
			return 0;
		}
		final int crystalId = item.getTemplate().getCrystalItemId();
		final int crystals = item.getCrystalCount();
		if (giveObject(client, gnome, objectId) <= 0)
		{
			return 0;
		}
		if (!crystallizeOwn(gnome, objectId).success())
		{
			if (giveObject(gnome, client, objectId) <= 0)
			{
				handOver(gnome, client, objectId);
			}
			return 0;
		}
		final int back = crystals - Math.max(0, (crystals * feePercent) / 100);
		if (back <= 0)
		{
			return 0;
		}
		int got = giveItem(gnome, client, crystalId, back);
		if (got < back)
		{
			got += handOverStack(gnome, client, crystalId, back - got);
		}
		return got;
	}

	/** One piece (by its object id) from one bot to another through a real trade window, like {@link #giveItem}. @return 1 - it went, 0 - no */
	static int giveObject(Player donor, Player receiver, int objectId)
	{
		final Item item = donor == null ? null : donor.getInventory().getItemByObjectId(objectId);
		if ((item == null) || (receiver == null) || item.isEquipped() || AiCompanion.keeps(donor, item) || donor.isDead() || receiver.isDead() || donor.isProcessingTransaction() || receiver.isProcessingTransaction() || (donor.calculateDistance3D(receiver) > TRADE_RANGE) || (AiQuestLab.is(donor.getName()) != AiQuestLab.is(receiver.getName())))
		{
			return 0;
		}
		donor.startTrade(receiver);
		final org.l2jmobius.gameserver.network.holders.TradeList mine = donor.getActiveTradeList();
		final org.l2jmobius.gameserver.network.holders.TradeList theirs = receiver.getActiveTradeList();
		if ((mine == null) || (theirs == null) || (mine.addItem(objectId, item.getCount()) == null))
		{
			donor.cancelActiveTrade();
			return 0;
		}
		theirs.confirm();
		mine.confirm();
		if (donor.getActiveTradeList() != null)
		{
			donor.cancelActiveTrade();
		}
		final boolean went = receiver.getInventory().getItemByObjectId(objectId) != null;
		if (dbg(donor))
		{
			dbg(donor, "TRADE", (went ? "gave " : "could not give ") + item.getName() + " to " + receiver.getName());
		}
		return went ? 1 : 0;
	}

	/**
	 * The core's transfer of one piece (by object id) straight into another's bag - the wipe and a failed trade of an order (nothing is
	 * created). @return the count moved
	 */
	static int handOver(Player from, Player to, int objectId)
	{
		final Item item = from == null ? null : from.getInventory().getItemByObjectId(objectId);
		if ((item == null) || (to == null) || item.isEquipped() || AiCompanion.keeps(from, item) || from.isProcessingTransaction() || to.isProcessingTransaction())
		{
			return 0;
		}
		final int count = item.getCount();
		final Item moved = from.transferItem(ItemProcessType.TRANSFER, objectId, count, to.getInventory(), to);
		if (dbg(from))
		{
			dbg(from, "TRADE", (moved == null ? "could not hand over " : "handed over ") + item.getName() + " x" + count + " to " + to.getName());
		}
		return moved == null ? 0 : count;
	}

	/** {@link #handOver} of a stack by item id. @return the count moved */
	static int handOverStack(Player from, Player to, int itemId, int count)
	{
		final Item item = from == null ? null : from.getInventory().getItemByItemId(itemId);
		if ((item == null) || (count <= 0) || item.isEquipped() || AiCompanion.keeps(from, itemId))
		{
			return 0;
		}
		final int n = Math.min(count, item.getCount());
		final long before = to == null ? 0 : to.getInventory().getInventoryItemCount(itemId, -1);
		if ((to == null) || from.isProcessingTransaction() || to.isProcessingTransaction() || (from.transferItem(ItemProcessType.TRANSFER, item.getObjectId(), n, to.getInventory(), to) == null))
		{
			return 0;
		}
		final int got = (int) Math.max(0, to.getInventory().getInventoryItemCount(itemId, -1) - before);
		if (dbg(from))
		{
			dbg(from, "TRADE", "handed over " + itemName(itemId) + " x" + got + " to " + to.getName());
		}
		return got;
	}

	/** @return {item id, crystal id, crystals} of a piece in the bag, {@code null} - not there (or not crystallizable) */
	static int[] crystalsOf(Player player, int objectId)
	{
		final Item item = player == null ? null : player.getInventory().getItemByObjectId(objectId);
		if ((item == null) || !item.getTemplate().isCrystallizable() || (item.getCrystalCount() <= 0))
		{
			return null;
		}
		return new int[]
		{
			item.getId(),
			item.getTemplate().getCrystalItemId(),
			item.getCrystalCount()
		};
	}

	/** @return the item's name for the module's words (AiCrystalDeal) */
	static String itemNameOf(int itemId)
	{
		return itemName(itemId);
	}

	/**
	 * A live player's order, the first trade (hook H4): the bot accepts and takes his pieces - it confirms only when every piece he put
	 * {@code fits}, and puts nothing in. {@code onDone} gets the object ids that came, an empty list - the trade ended without an exchange,
	 * {@code null} - he put a piece that does not fit (the trade is cancelled).
	 */
	static void takeItemsTrade(Player bot, Player requester, java.util.function.Predicate<Item> fits, java.util.function.Consumer<List<Integer>> onDone)
	{
		ThreadPool.schedule(() ->
		{
			if (!bot.isOnline() || !requester.isOnline() || bot.isProcessingTransaction() || requester.isProcessingTransaction() || (bot.calculateDistance3D(requester) > TRADE_RANGE))
			{
				onDone.accept(List.of());
				return;
			}
			bot.startTrade(requester);
			final long started = System.currentTimeMillis();
			final List<Integer> offered = new ArrayList<>();
			final boolean[] state = new boolean[3]; // 0 - confirmed by the bot, 1 - refused, 2 - reported (onDone once)
			final java.util.concurrent.ScheduledFuture<?>[] task = new java.util.concurrent.ScheduledFuture<?>[1];
			final Runnable report = () ->
			{
				if (state[2])
				{
					return;
				}
				state[2] = true;
				if (state[1])
				{
					onDone.accept(null);
					return;
				}
				final List<Integer> came = new ArrayList<>();
				for (int id : offered)
				{
					if (state[0] && (bot.getInventory().getItemByObjectId(id) != null))
					{
						came.add(id);
					}
				}
				if (dbg(bot))
				{
					dbg(bot, "TRADE", "order trade with " + requester.getName() + " ended: " + came.size() + " piece(s) came");
				}
				onDone.accept(came);
			};
			task[0] = ThreadPool.scheduleAtFixedRate(() ->
			{
				try
				{
					final org.l2jmobius.gameserver.network.holders.TradeList mine = bot.getActiveTradeList();
					if (mine == null)
					{
						task[0].cancel(false);
						report.run();
						return;
					}
					final org.l2jmobius.gameserver.network.holders.TradeList theirs = requester.getActiveTradeList();
					if ((theirs != null) && !state[0] && theirs.isConfirmed() && (mine.getItemCount() == 0))
					{
						offered.clear();
						boolean all = theirs.getItemCount() > 0;
						for (org.l2jmobius.gameserver.network.holders.TradeItem ti : theirs.getItems())
						{
							final Item item = requester.getInventory().getItemByObjectId(ti.getObjectId());
							all &= (item != null) && fits.test(item);
							offered.add(ti.getObjectId());
						}
						if (all)
						{
							state[0] = true;
							mine.confirm();
						}
						else
						{
							state[1] = true;
							bot.cancelActiveTrade();
						}
					}
					if ((System.currentTimeMillis() - started) > 120_000)
					{
						bot.cancelActiveTrade();
					}
				}
				catch (Exception e)
				{
					// Review 23.12: an error still reports what came - the pieces become an order (held), not the bot's own.
					task[0].cancel(false);
					java.util.logging.Logger.getLogger(AiSocial.class.getName()).warning("AiSocial: the order trade of " + bot.getName() + " with " + requester.getName() + " broke: " + e);
					if (bot.getActiveTradeList() != null)
					{
						bot.cancelActiveTrade();
					}
					report.run();
				}
			}, 1000, 1000);
		}, 1200 + Rnd.get(1500));
	}

	/**
	 * A live player's order, the second trade (hook H4): the bot puts in what it owes - crystal stacks (item id -> count, what it has of
	 * them) and pieces by object id - and confirms when he confirmed and put nothing in. {@code onDone} gets what went (crystal id -> count,
	 * object ids); {@code null}, {@code null} - no exchange.
	 */
	static void giveItemsTrade(Player bot, Player to, Map<Integer, Integer> stacks, List<Integer> objects, java.util.function.BiConsumer<Map<Integer, Integer>, List<Integer>> onDone)
	{
		ThreadPool.schedule(() ->
		{
			if (!bot.isOnline() || !to.isOnline() || bot.isProcessingTransaction() || to.isProcessingTransaction() || (bot.calculateDistance3D(to) > TRADE_RANGE))
			{
				onDone.accept(null, null);
				return;
			}
			final Map<Integer, Long> before = new HashMap<>();
			bot.startTrade(to);
			final org.l2jmobius.gameserver.network.holders.TradeList mine = bot.getActiveTradeList();
			boolean any = false;
			if (mine != null)
			{
				for (Map.Entry<Integer, Integer> e : stacks.entrySet())
				{
					final Item item = bot.getInventory().getItemByItemId(e.getKey());
					final int n = item == null ? 0 : Math.min(e.getValue(), item.getCount());
					before.put(e.getKey(), (long) bot.getInventory().getInventoryItemCount(e.getKey(), -1));
					if ((n > 0) && !item.isEquipped() && !AiCompanion.keeps(bot, e.getKey()) && (mine.addItem(item.getObjectId(), n) != null))
					{
						any = true;
					}
				}
				for (int id : objects)
				{
					final Item item = bot.getInventory().getItemByObjectId(id);
					if ((item != null) && !item.isEquipped() && !AiCompanion.keeps(bot, item) && (mine.addItem(id, item.getCount()) != null))
					{
						any = true;
					}
				}
			}
			if ((mine == null) || !any)
			{
				bot.cancelActiveTrade();
				onDone.accept(null, null);
				return;
			}
			final long started = System.currentTimeMillis();
			final java.util.concurrent.ScheduledFuture<?>[] task = new java.util.concurrent.ScheduledFuture<?>[1];
			final boolean[] reported = new boolean[1];
			final Runnable report = () ->
			{
				if (reported[0])
				{
					return;
				}
				reported[0] = true;
				final Map<Integer, Integer> went = new HashMap<>();
				before.forEach((id, was) -> went.put(id, (int) Math.max(0, was - bot.getInventory().getInventoryItemCount(id, -1))));
				final List<Integer> back = new ArrayList<>();
				for (int id : objects)
				{
					if (bot.getInventory().getItemByObjectId(id) == null)
					{
						back.add(id);
					}
				}
				if (dbg(bot))
				{
					dbg(bot, "TRADE", "order trade with " + to.getName() + " ended: crystals " + went + ", pieces back " + back.size());
				}
				onDone.accept(went, back);
			};
			task[0] = ThreadPool.scheduleAtFixedRate(() ->
			{
				try
				{
					final org.l2jmobius.gameserver.network.holders.TradeList own = bot.getActiveTradeList();
					if (own == null)
					{
						task[0].cancel(false);
						report.run();
						return;
					}
					final org.l2jmobius.gameserver.network.holders.TradeList theirs = to.getActiveTradeList();
					if ((theirs != null) && theirs.isConfirmed() && !own.isConfirmed() && (theirs.getItemCount() == 0))
					{
						own.confirm();
					}
					if ((System.currentTimeMillis() - started) > 120_000)
					{
						bot.cancelActiveTrade();
					}
				}
				catch (Exception e)
				{
					// Review 23.12: an error still reports what went - the debt goes down by what he got, no more, no less.
					task[0].cancel(false);
					java.util.logging.Logger.getLogger(AiSocial.class.getName()).warning("AiSocial: the order trade of " + bot.getName() + " with " + to.getName() + " broke: " + e);
					if (bot.getActiveTradeList() != null)
					{
						bot.cancelActiveTrade();
					}
					report.run();
				}
			}, 1000, 1000);
		}, 1200 + Rnd.get(1500));
	}

	/** Buys from an NPC merchant at the shop price (bots only; players use the normal shop window). */
	/**
	 * Core 14.11: a blacksmith's exchange the way multisell does it (MultiSellChoose: ingredients taken, the product given; with
	 * maintainEnchantment the main item's enchant goes over): {@code fromItemId} (the bag's or the worn one - it is taken off first,
	 * the highest enchant first) + {@code extra} item id -> count + {@code adena} -> {@code product} with the same enchant.
	 * Special abilities (multisell 1005) and Sealed gloves / boots of one armor type (1002). Same rules for bots and players.
	 * @return the new item, or {@code null} if something was missing (nothing is taken then)
	 */
	public static synchronized Item smithExchange(Player player, int fromItemId, Map<Integer, Integer> extra, int adena, int product, WorldObject npc, String what)
	{
		Item main = null;
		for (Item it : player.getInventory().getItems())
		{
			if ((it.getId() == fromItemId) && ((main == null) || (it.getEnchantLevel() > main.getEnchantLevel()) || ((it.getEnchantLevel() == main.getEnchantLevel()) && it.isEquipped())))
			{
				main = it;
			}
		}
		String missing = main == null ? itemName(fromItemId) : null;
		for (Map.Entry<Integer, Integer> e : extra.entrySet())
		{
			if ((missing == null) && (player.getInventory().getInventoryItemCount(e.getKey(), -1, false) < e.getValue()))
			{
				missing = itemName(e.getKey()) + " x" + e.getValue();
			}
		}
		if ((missing == null) && (player.getAdena() < adena))
		{
			missing = "adena " + adena;
		}
		if ((missing == null) && !AiBag.roomFor(player, product, 1, 1, "smith " + what)) // Core 01.12c: the main item goes out first.
		{
			missing = "a free inventory slot";
		}
		if (missing != null)
		{
			if (dbg(player))
			{
				dbg(player, "SMITH", "CANNOT " + what + " -> " + itemName(product) + " at " + (npc == null ? "-" : npc.getName()) + ": missing " + missing);
			}
			return null;
		}
		final int enchant = main.getEnchantLevel();
		if (main.isEquipped())
		{
			player.getInventory().unEquipItemInBodySlot(main.getTemplate().getBodyPart());
		}
		if (!player.destroyItem(ItemProcessType.CRAFT, main, npc, false))
		{
			return null;
		}
		for (Map.Entry<Integer, Integer> e : extra.entrySet())
		{
			player.destroyItemByItemId(ItemProcessType.CRAFT, e.getKey(), e.getValue(), npc, false);
		}
		if (adena > 0)
		{
			player.reduceAdena(ItemProcessType.FEE, adena, npc, false);
		}
		final Item made = player.addItem(ItemProcessType.CRAFT, product, 1, enchant, npc, true);
		if (dbg(player))
		{
			dbg(player, "SMITH", what + ": " + itemName(fromItemId) + (enchant > 0 ? " +" + enchant : "") + " + " + extra.entrySet().stream().map(e -> itemName(e.getKey()) + " x" + e.getValue()).toList() + (adena > 0 ? " + " + adena + " adena" : "") + " -> " + itemName(product) + " at " + (npc == null ? "-" : npc.getName()) + ", adena left " + player.getAdena());
		}
		return made;
	}

	/**
	 * Core 14.11: a sale between two characters standing together through a real trade window (the TradeList of a player's trade):
	 * the seller puts the goods in, the buyer the adena, both confirm, the core exchanges and checks both sides.
	 * @return {@code true} if the buyer got the goods
	 */
	static boolean tradeGoods(Player seller, Player buyer, Map<Integer, Integer> goods, int price)
	{
		if ((seller == null) || (buyer == null) || seller.isDead() || buyer.isDead() || seller.isProcessingTransaction() || buyer.isProcessingTransaction() || (seller.calculateDistance3D(buyer) > TRADE_RANGE) || (buyer.getAdena() < price))
		{
			return false;
		}
		final Map<Integer, Integer> before = new HashMap<>();
		for (int id : goods.keySet())
		{
			before.put(id, buyer.getInventory().getInventoryItemCount(id, -1, false));
		}
		seller.startTrade(buyer);
		final org.l2jmobius.gameserver.network.holders.TradeList mine = seller.getActiveTradeList();
		final org.l2jmobius.gameserver.network.holders.TradeList theirs = buyer.getActiveTradeList();
		boolean ok = (mine != null) && (theirs != null);
		for (Map.Entry<Integer, Integer> e : goods.entrySet())
		{
			int left = e.getValue();
			for (Item it : seller.getInventory().getItems())
			{
				if (!ok || (left <= 0))
				{
					break;
				}
				if ((it.getId() == e.getKey()) && !it.isEquipped())
				{
					final int n = (int) Math.min(left, it.getCount());
					ok = mine.addItem(it.getObjectId(), n) != null;
					left -= n;
				}
			}
			ok &= left <= 0;
		}
		final Item adena = buyer.getInventory().getAdenaInstance();
		if (ok && (price > 0))
		{
			ok = (adena != null) && (theirs.addItem(adena.getObjectId(), price) != null);
		}
		if (!ok)
		{
			seller.cancelActiveTrade();
			return false;
		}
		theirs.confirm();
		mine.confirm();
		if (seller.getActiveTradeList() != null)
		{
			seller.cancelActiveTrade();
		}
		boolean got = true;
		for (Map.Entry<Integer, Integer> e : goods.entrySet())
		{
			got &= (buyer.getInventory().getInventoryItemCount(e.getKey(), -1, false) - before.get(e.getKey())) >= e.getValue();
		}
		if (dbg(seller))
		{
			dbg(seller, "TRADE", (got ? "sold " : "trade FAILED: ") + goods.entrySet().stream().map(e -> itemName(e.getKey()) + " x" + e.getValue()).toList() + " to " + buyer.getName() + " for " + price);
		}
		if (dbg(buyer))
		{
			dbg(buyer, "TRADE", (got ? "bought " : "trade FAILED: ") + goods.entrySet().stream().map(e -> itemName(e.getKey()) + " x" + e.getValue()).toList() + " from " + seller.getName() + " for " + price);
		}
		return got;
	}

	/**
	 * ADR-1010: a thing for a thing between two characters standing together, through one real trade window: both sides change hands or neither.
	 * @return {@code true} - both got what they traded for
	 */
	static boolean swapGoods(Player a, Map<Integer, Integer> fromA, int adenaA, Player b, Map<Integer, Integer> fromB, int adenaB)
	{
		if ((a == null) || (b == null) || a.isDead() || b.isDead() || a.isProcessingTransaction() || b.isProcessingTransaction() || isSelling(a) || isSelling(b) || (a.calculateDistance3D(b) > TRADE_RANGE) || (a.getAdena() < adenaA) || (b.getAdena() < adenaB))
		{
			return false;
		}
		final Map<Integer, Integer> had = new HashMap<>();
		fromA.keySet().forEach(id -> had.put(id, b.getInventory().getInventoryItemCount(id, -1, false)));
		final Map<Integer, Integer> hadA = new HashMap<>();
		fromB.keySet().forEach(id -> hadA.put(id, a.getInventory().getInventoryItemCount(id, -1, false)));
		a.startTrade(b);
		final org.l2jmobius.gameserver.network.holders.TradeList mine = a.getActiveTradeList();
		final org.l2jmobius.gameserver.network.holders.TradeList theirs = b.getActiveTradeList();
		if ((mine == null) || (theirs == null) || !putIn(mine, a, fromA, adenaA) || !putIn(theirs, b, fromB, adenaB))
		{
			a.cancelActiveTrade();
			return false;
		}
		theirs.confirm();
		mine.confirm();
		if (a.getActiveTradeList() != null)
		{
			a.cancelActiveTrade();
		}
		boolean got = true;
		for (Map.Entry<Integer, Integer> e : fromA.entrySet())
		{
			got &= (b.getInventory().getInventoryItemCount(e.getKey(), -1, false) - had.get(e.getKey())) >= e.getValue();
		}
		for (Map.Entry<Integer, Integer> e : fromB.entrySet())
		{
			got &= (a.getInventory().getInventoryItemCount(e.getKey(), -1, false) - hadA.get(e.getKey())) >= e.getValue();
		}
		if (!got && dbg(a))
		{
			dbg(a, "TRADE", "swap FAILED: " + fromA + " to " + b.getName() + " for " + fromB);
		}
		return got;
	}

	/** One side of a trade window: the goods (never worn ones) and the adena. */
	private static boolean putIn(org.l2jmobius.gameserver.network.holders.TradeList list, Player p, Map<Integer, Integer> goods, int adena)
	{
		for (Map.Entry<Integer, Integer> e : goods.entrySet())
		{
			int left = e.getValue();
			for (Item it : p.getInventory().getItems())
			{
				if ((left > 0) && (it.getId() == e.getKey()) && !it.isEquipped())
				{
					final int n = Math.min(left, it.getCount());
					if (list.addItem(it.getObjectId(), n) == null)
					{
						return false;
					}
					left -= n;
				}
			}
			if (left > 0)
			{
				return false;
			}
		}
		final Item purse = adena > 0 ? p.getInventory().getAdenaInstance() : null;
		return (adena <= 0) || ((purse != null) && (list.addItem(purse.getObjectId(), adena) != null));
	}

	public static boolean buyFromNpc(Player player, int itemId, int count, int unitPrice, WorldObject npc)
	{
		final long cost = (long) unitPrice * count;
		// 14.12: a negative price is "this NPC does not sell it" (AiKb.shopPrice -1, a closed shop) - never a free item; 0 stays a price (rule C9).
		if ((count <= 0) || (unitPrice < 0) || (cost > player.getAdena()) || !AiBag.roomFor(player, itemId, count, 0, "buy at " + (npc == null ? "-" : npc.getName()))) // Core 01.12c
		{
			if (dbg(player))
			{
				dbg(player, "SHOP", "CANNOT buy " + itemName(itemId) + " x" + count + " for " + cost + " at " + (npc == null ? "-" : npc.getName()) + ": " + (count <= 0 ? "count 0" : unitPrice < 0 ? "no price here (" + unitPrice + ")" : cost > player.getAdena() ? "adena " + player.getAdena() + " < " + cost : "no inventory slot"));
			}
			return false;
		}
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		if ((t == null) || !player.getInventory().validateWeight((long) t.getWeight() * count))
		{
			if (dbg(player))
			{
				dbg(player, "SHOP", "CANNOT buy " + itemName(itemId) + " x" + count + ": " + (t == null ? "unknown item" : "too heavy"));
			}
			return false;
		}
		if ((cost > 0) && !player.reduceAdena(ItemProcessType.BUY, (int) cost, npc, false))
		{
			return false; // Core 15.11: cost 0 - the bots' free shots of the GM shop (rule C9).
		}
		player.addItem(ItemProcessType.BUY, itemId, count, npc, false);
		if (dbg(player))
		{
			dbg(player, "SHOP", "bought " + itemName(itemId) + " x" + count + " for " + cost + " (" + unitPrice + " each) at " + (npc == null ? "-" : npc.getName()) + ", adena left " + player.getAdena());
		}
		return true;
	}

	/**
	 * Core 06.12b: an NPC purchase the clan's treasury co-pays - {@code fromClan} adena of the clan warehouse, the rest from the bag. Every check
	 * (count, bag slot, weight, the bag's adena, the treasury's adena) comes before any adena moves; the bag pays first, then the treasury - the
	 * treasury refused, the bag's share comes back and nothing is bought. {@code clan == null} or {@code fromClan <= 0} - the plain purchase.
	 * @return bought
	 */
	public static boolean buyFromNpc(Player player, int itemId, int count, int unitPrice, WorldObject npc, Clan clan, int fromClan)
	{
		if ((clan == null) || (fromClan <= 0))
		{
			return buyFromNpc(player, itemId, count, unitPrice, npc);
		}
		final long cost = (long) unitPrice * count;
		final long bagPart = cost - fromClan;
		final String at = npc == null ? "-" : npc.getName();
		final long inTreasury = AiClanCore.treasury(clan); // The clan system is read through AiClanCore only (CLAUDE.md 2.3).
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		final String why;
		if (count <= 0)
		{
			why = "count 0";
		}
		else if (bagPart < 0)
		{
			why = "clan share " + fromClan + " > cost " + cost;
		}
		else if (bagPart > player.getAdena())
		{
			why = "adena " + player.getAdena() + " < bag share " + bagPart;
		}
		else if (inTreasury < fromClan)
		{
			why = "clan adena " + inTreasury + " < clan share " + fromClan;
		}
		else if (!AiBag.roomFor(player, itemId, count, 0, "buy at " + at)) // Core 01.12c
		{
			why = "no inventory slot";
		}
		else if (t == null)
		{
			why = "unknown item";
		}
		else if (!player.getInventory().validateWeight((long) t.getWeight() * count))
		{
			why = "too heavy";
		}
		else
		{
			why = null;
		}
		if (why != null)
		{
			if (dbg(player))
			{
				dbg(player, "SHOP", "CANNOT buy " + itemName(itemId) + " x" + count + " for " + cost + " (clan pays " + fromClan + ") at " + at + ": " + why);
			}
			return false;
		}
		if ((bagPart > 0) && !player.reduceAdena(ItemProcessType.BUY, (int) bagPart, npc, false))
		{
			if (dbg(player))
			{
				dbg(player, "SHOP", "CANNOT buy " + itemName(itemId) + " x" + count + " at " + at + ": bag share " + bagPart + " not taken");
			}
			return false;
		}
		if (AiClanCore.transferOut(clan, fromClan) != fromClan)
		{
			if (bagPart > 0)
			{
				player.addAdena(ItemProcessType.REFUND, (int) bagPart, npc, false);
			}
			if (dbg(player))
			{
				dbg(player, "SHOP", "CANNOT buy " + itemName(itemId) + " x" + count + " at " + at + ": clan share " + fromClan + " not taken, bag share " + bagPart + " refunded");
			}
			return false;
		}
		player.addItem(ItemProcessType.BUY, itemId, count, npc, false);
		if (dbg(player))
		{
			dbg(player, "SHOP", "bought " + itemName(itemId) + " x" + count + " for " + cost + " (" + unitPrice + " each, clan paid " + fromClan + ") at " + at + ", adena left " + player.getAdena());
		}
		return true;
	}

	// ---------------------------------------------------------------- Core 07.11d: exchange coupons

	/**
	 * Takes a coupon from its giver (Miss Queen) like the dialog link a player clicks: the script's own event, which checks the class
	 * tier, the level, PK and whether it was taken before, and gives the coupon.
	 * @return {@code true} if the coupon is in the bag now
	 */
	public static boolean takeCoupon(Player player, AiData.CouponGiver giver, Npc npc)
	{
		final org.l2jmobius.gameserver.mechanics.script.Quest script = org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getScript(giver.script());
		if ((script == null) || (npc == null) || (npc.getId() != giver.npc()))
		{
			return false;
		}
		final long before = player.getInventory().getInventoryItemCount(giver.coupon(), -1);
		String page;
		try
		{
			page = script.onEvent(giver.event(), npc, player);
		}
		catch (Exception e)
		{
			java.util.logging.Logger.getLogger(AiSocial.class.getName()).log(java.util.logging.Level.WARNING, "AiBot: " + player.getName() + " coupon event " + giver.script() + " " + giver.event() + " failed", e);
			return false;
		}
		final boolean got = player.getInventory().getInventoryItemCount(giver.coupon(), -1) > before;
		if (dbg(player))
		{
			dbg(player, "SHOP", "COUPON " + giver.script() + " '" + giver.event() + "' at " + npc.getName() + " -> " + (got ? "got " + itemName(giver.coupon()) : "not given (" + page + ")"));
		}
		return got;
	}

	/** ADR-0107: the item this coupon should buy for the bot now ({@link AiBrain#couponProduct}), 0 - no coupon or of no use. */
	static int couponProduct(Player player, int couponId)
	{
		final AiData.Coupon c = AiData.getCoupon(couponId);
		if (c == null)
		{
			return 0;
		}
		final AiBrain.Profile profile = profile(player);
		return AiBrain.couponProduct(profile, player.getLevel(), player.getPkKills(), c, lastingScores(player, profile, null));
	}

	/** ADR-0107: the coupons of the warehouse the bot needs (stored by the bots of the runs before). */
	static List<Item> couponsInWarehouse(Player player)
	{
		final List<Item> out = new ArrayList<>();
		for (AiData.Coupon c : AiData.getCoupons())
		{
			final Item it = player.getWarehouse().getItemByItemId(c.id());
			if ((it != null) && (couponProduct(player, c.id()) != 0))
			{
				out.add(it);
			}
		}
		return out;
	}

	/** ADR-0107: the items of a coupon the bot holds, worn or in the bag; a Shadow one nearly worn out ({@link AiBrain#SHADOW_FRESH_MIN}) is not counted. */
	static int couponItemsHeld(Player player, AiData.Coupon c)
	{
		int held = 0;
		for (Item item : player.getInventory().getItems())
		{
			if (c.products().contains(item.getId()) && (!item.isShadowItem() || (item.getMana() >= AiBrain.SHADOW_FRESH_MIN)))
			{
				held++;
			}
		}
		return held;
	}

	/** ADR-0107: the Shadow weapons of {@code minGrade} or higher with enough minutes left that beat the lasting weapon (worn or in the bag). */
	static int freshShadows(Player player, int minGrade)
	{
		final AiBrain.Profile profile = profile(player);
		final long lasting = lastingScores(player, profile, null)[0];
		int n = 0;
		for (Item item : player.getInventory().getItems())
		{
			if (shadowWeapon(item) && (item.getMana() >= AiBrain.SHADOW_FRESH_MIN) && (AiData.getGear(item.getId()).grade() >= minGrade) && (AiBrain.score(AiData.getGear(item.getId()), profile, player.getLevel()) > lasting))
			{
				n++;
			}
		}
		return n;
	}

	/** ADR-0107: the grade of the lasting weapon - the worn one, under a Shadow weapon the best of the bag; 0 - No grade or none. */
	static int lastingGrade(Player player)
	{
		final Item worn = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if (!shadowWeapon(worn))
		{
			return gradeOf(worn);
		}
		final AiBrain.Profile profile = profile(player);
		int grade = 0;
		for (Item item : player.getInventory().getItems())
		{
			final AiData.Gear g = item.isEquipped() || item.isShadowItem() ? null : AiData.getGear(item.getId());
			if ((g != null) && "weapon".equals(g.slot()) && countsAsGear(player, item) && (AiBrain.score(g, profile, player.getLevel()) > 0))
			{
				grade = Math.max(grade, g.grade());
			}
		}
		return grade;
	}

	/** @return {@code true} if the bot took this giver's coupon before (the script's own mark, e.g. Miss Queen "reward_1") */
	public static boolean couponTaken(Player player, AiData.CouponGiver giver)
	{
		final org.l2jmobius.gameserver.mechanics.script.QuestState qs = player.getQuestState(giver.script());
		return (qs != null) && !giver.var().isEmpty() && (qs.getInt(giver.var()) == 1);
	}

	/**
	 * Exchanges one coupon for an item at an NPC whose multisell takes it - the same as the core's MultiSellChoose: the coupon is
	 * destroyed (FEE), the item added (BUY). Only an exchange the datapack has (AiData.Coupon: the NPC and the product).
	 */
	public static boolean exchangeCoupon(Player player, int couponId, int productId, Npc npc)
	{
		final AiData.Coupon c = AiData.getCoupon(couponId);
		if ((c == null) || (npc == null) || !c.npcs().contains(npc.getId()) || !c.products().contains(productId) || (player.getInventory().getInventoryItemCount(couponId, -1) < 1))
		{
			return false;
		}
		final ItemTemplate t = ItemData.getInstance().getTemplate(productId);
		// Core 01.12c: a real free slot; the last coupon of the stack frees its slot.
		if ((t == null) || !AiBag.roomFor(player, productId, 1, player.getInventory().getInventoryItemCount(couponId, -1) == 1 ? 1 : 0, "coupon exchange") || !player.getInventory().validateWeight(t.getWeight()))
		{
			if (dbg(player))
			{
				dbg(player, "SHOP", "CANNOT exchange " + itemName(couponId) + " for " + itemName(productId) + ": " + (t == null ? "unknown item" : "no slot / too heavy"));
			}
			return false;
		}
		if (!player.destroyItemByItemId(ItemProcessType.FEE, couponId, 1, npc, false))
		{
			return false;
		}
		player.addItem(ItemProcessType.BUY, productId, 1, npc, false);
		if (dbg(player))
		{
			dbg(player, "SHOP", "exchanged " + itemName(couponId) + " for " + itemName(productId) + " at " + npc.getName() + ", coupons left " + player.getInventory().getInventoryItemCount(couponId, -1));
		}
		return true;
	}

	/** Sells an item to an NPC merchant for half of its reference price (the Interlude shop rule); what the GM shop gives free or below that - for 0 (AiGmShop.sellPrice). */
	public static int sellToNpc(Player player, Item item, WorldObject npc)
	{
		if (AiCompanion.keeps(player, item))
		{
			return 0; // ADR-0089 (owner quiz 20.12): a thing of the companion's kit is never sold.
		}
		if ((item == null) || item.isEquipped() || item.isQuestItem() || !item.getTemplate().isSellable() || (item.getId() == 57))
		{
			return 0;
		}
		final int price = (int) Math.min(Integer.MAX_VALUE / 2, ((long) AiGmShop.sellPrice(item.getId(), item.getTemplate().getReferencePrice() / 2)) * item.getCount());
		final int sellCount = item.getCount();
		if (!player.destroyItem(ItemProcessType.SELL, item, npc, false))
		{
			return 0;
		}
		if (price > 0)
		{
			player.addAdena(ItemProcessType.SELL, price, npc, false);
		}
		if (dbg(player))
		{
			dbg(player, "SHOP", "sold " + item.getTemplate().getName() + "(" + item.getId() + ") x" + sellCount + " for " + price + " to " + (npc == null ? "-" : npc.getName()) + ", adena now " + player.getAdena());
		}
		return price;
	}

	// ---------------------------------------------------------------- bot inventory helpers
	
	/** Paperdoll slot of each entry of {@link AiBrain#SLOTS}. */
	private static final int[] PAPERDOLL =
	{
		Inventory.PAPERDOLL_RHAND,
		Inventory.PAPERDOLL_CHEST,
		Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_HEAD,
		Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET,
		Inventory.PAPERDOLL_LHAND,
		Inventory.PAPERDOLL_NECK,
		Inventory.PAPERDOLL_LEAR,
		Inventory.PAPERDOLL_REAR,
		Inventory.PAPERDOLL_LFINGER,
		Inventory.PAPERDOLL_RFINGER
	};
	
	/** @return the class and its parents, 3rd profession first */
	public static List<Integer> classChain(Player player)
	{
		final List<Integer> chain = new ArrayList<>();
		for (PlayerClass c = player.getPlayerClass(); c != null; c = c.getParent())
		{
			chain.add(c.getId());
		}
		return chain;
	}
	
	public static AiBrain.Profile profile(Player player)
	{
		final List<Integer> chain = gearChain(player);
		final AiBrain.Profile p = AiBrain.profile(chain);
		// Core 08.12 (owner quiz 08.12): a bot's own choice of the class table - picked (and kept in its career map) here, never in a score;
		// a live player keeps the role's plans.
		final AiBot bot = AiOutfit.hasPlan() ? AiBotManager.getInstance().getBot(player.getName()) : null;
		final AiPersona persona = bot == null ? null : bot.getPersona();
		if (persona == null)
		{
			return p;
		}
		// Core 08.12 (review): one choice per bot while nothing it holds, its level or its class changed, at most CHOICE_TTL_MS old.
		long sig = (player.getLevel() * 1_000_003L) + chain.hashCode();
		int count = 0;
		for (Item it : player.getInventory().getItems())
		{
			sig += ((it.getObjectId() * 0x9E3779B97F4A7C15L) + it.getId()) * (it.isEquipped() ? 7 : 3);
			count++;
		}
		sig = (sig * 31) + count;
		final long now = System.currentTimeMillis();
		final CachedChoice cached = CHOICES.get(player.getName());
		if ((cached != null) && (cached.sig() == sig) && ((now - cached.at()) < CHOICE_TTL_MS))
		{
			return p.withOutfit(cached.choice());
		}
		final AiPersona.Traits t = persona.traits();
		final List<Integer> owned = new ArrayList<>();
		final List<Integer> wearable = new ArrayList<>();
		final List<Integer> bag = new ArrayList<>();
		for (Item it : player.getInventory().getItems())
		{
			owned.add(it.getId());
			if (countsAsGear(player, it)) // A2: one rule - worn, or the bot may put it on.
			{
				wearable.add(it.getId());
			}
			if (!it.isEquipped())
			{
				bag.add(it.getId());
			}
		}
		final AiOutfitFit.Choice choice = AiOutfitFit.Choice.of(AiOutfit.classKey(chain), player.getPlayerClass().level() < 2, p.role(), p.armor(), player.getName(), t == null ? 0.5 : t.curiosity(), player.getLevel(), new AiOutfitFit.Have(owned, wearable, bag, wornArmor(player)), k -> persona.career(k, ""), persona::setCareer);
		CHOICES.put(player.getName(), new CachedChoice(now, sig, choice));
		return p.withOutfit(choice);
	}

	/** Core 08.12 (review): how long a bot's choice is reused while its bag, level and class stay the same, ms. */
	private static final long CHOICE_TTL_MS = 5_000;

	private record CachedChoice(long at, long sig, AiOutfitFit.Choice choice)
	{
	}

	/** Bot name -> its last choice (AiOutfitFit.Choice is immutable - any thread reads it). */
	private static final Map<String, CachedChoice> CHOICES = new java.util.concurrent.ConcurrentHashMap<>();

	/** Core 08.12 (review): the bot's choice is built anew on the next profile (after it dressed, after the model's answer). */
	public static void forgetChoice(String botName)
	{
		if (botName != null)
		{
			CHOICES.remove(botName);
		}
	}

	/** Core 08.12: gear.json slot -> the item id worn in the armor slots (a full body armor is the chest only). */
	private static Map<String, Integer> wornArmor(Player player)
	{
		final Map<String, Integer> worn = new HashMap<>();
		final Item chest = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		for (int i = 1; i <= 6; i++)
		{
			final Item item = player.getInventory().getPaperdollItem(PAPERDOLL[i]);
			if ((item != null) && ((i == 1) || (item != chest)))
			{
				worn.put(AiBrain.SLOTS[i], item.getId());
			}
		}
		return worn;
	}

	/**
	 * Core 07.11 (user: "gear by class and profession"): before the 2nd profession the bot dresses for its calling (AiCareer target,
	 * one of the 31 second professions) - a Human Fighter called to be a Hawkeye takes a bow, not a two-handed sword. The target
	 * goes first only when it is a descendant of the current class (the calling cannot be reached otherwise).
	 */
	static List<Integer> gearChain(Player player)
	{
		final List<Integer> chain = classChain(player);
		if (player.getPlayerClass().level() >= 2)
		{
			return chain;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(player.getName());
		final int target = bot == null ? -1 : bot.getCareer().targetClass();
		final org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass tc = target < 0 ? null : org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass.getPlayerClass(target);
		if ((tc != null) && tc.childOf(player.getPlayerClass()))
		{
			chain.add(0, target);
		}
		return chain;
	}
	
	/**
	 * @return item id -> count of the items in the bag that are NOT equipped; an equipped stack counts (owner report 11.12: the core
	 *         puts the arrows of a worn bow into the left hand, the stack was "equipped" and the supplies read "0 arrows left" - an archer
	 *         bought arrows on every trip, 883 000 in a day)
	 */
	public static Map<Integer, Integer> bagCounts(Player player)
	{
		final Map<Integer, Integer> counts = new HashMap<>();
		for (Item item : player.getInventory().getItems())
		{
			if (!item.isEquipped() || item.isStackable())
			{
				counts.merge(item.getId(), item.getCount(), Integer::sum);
			}
		}
		return counts;
	}
	
	/** @return score of the item worn in each slot of {@link AiBrain#SLOTS} (a full armor also counts for the legs) */
	public static long[] equippedScores(Player player, AiBrain.Profile profile)
	{
		final long[] scores = new long[PAPERDOLL.length];
		for (int i = 0; i < PAPERDOLL.length; i++)
		{
			final Item item = player.getInventory().getPaperdollItem(PAPERDOLL[i]);
			scores[i] = item == null ? 0 : Math.max(1, AiBrain.score(AiData.getGear(item.getId()), profile, player.getLevel()));
		}
		final Item chest = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		final AiData.Gear g = chest == null ? null : AiData.getGear(chest.getId());
		if ((g != null) && g.full())
		{
			scores[2] = scores[1];
		}
		return scores;
	}
	
	/**
	 * Core 07.11d: like {@link #equippedScores}, but a worn Shadow item (it disappears after its minutes of wear) counts as the best
	 * lasting item of its slot in the bag - for selling (the own weapon is the spare, not junk) and for planning (the bot still saves
	 * for and buys its real weapon of the grade; user: "until I have the money for a good D weapon I run with No grade").
	 * @param lasting out: {@code true} for the slots worn with a Shadow item (may be {@code null})
	 */
	public static long[] lastingScores(Player player, AiBrain.Profile profile, boolean[] lasting)
	{
		final long[] scores = equippedScores(player, profile);
		for (int i = 0; i < PAPERDOLL.length; i++)
		{
			final Item worn = player.getInventory().getPaperdollItem(PAPERDOLL[i]);
			final AiData.Gear g = worn == null ? null : AiData.getGear(worn.getId());
			if ((g == null) || (g.temp() <= 0))
			{
				continue;
			}
			long best = 0;
			for (Item item : player.getInventory().getItems())
			{
				final AiData.Gear b = item.isEquipped() || !countsAsGear(player, item) ? null : AiData.getGear(item.getId()); // A2
				if ((b != null) && (b.temp() <= 0) && b.slot().equals(g.slot()))
				{
					best = Math.max(best, AiBrain.score(b, profile, player.getLevel()));
				}
			}
			scores[i] = best;
			if (lasting != null)
			{
				lasting[i] = true;
			}
		}
		return scores;
	}

	/** ADR-0107: a Shadow weapon of the KB (its minutes of wear - {@code Item#getMana}). */
	static boolean shadowWeapon(Item item)
	{
		final AiData.Gear g = (item == null) || !item.isShadowItem() ? null : AiData.getGear(item.getId());
		return (g != null) && "weapon".equals(g.slot());
	}

	/** ADR-0107: in a peace zone and out of a fight nobody puts a Shadow weapon on ({@link #equipBest}); AiBot.shadowWatch takes the worn one off. */
	static boolean shadowRests(Player player)
	{
		return player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.PEACE) && !player.isInCombat();
	}

	/** ADR-0107: the Shadow weapon of the bag to wear now - it beats the weapon in the hand; the begun one before a whole one ({@link AiBrain#shadowFirst}). */
	static Item shadowReady(Player player)
	{
		if (player.getInventory().getItems().stream().noneMatch(it -> !it.isEquipped() && shadowWeapon(it)))
		{
			return null; // Most bots, cheap.
		}
		final AiBrain.Profile profile = profile(player);
		final long worn = equippedScores(player, profile)[0];
		Item best = null;
		for (Item item : player.getInventory().getItems())
		{
			if (item.isEquipped() || !shadowWeapon(item) || !countsAsGear(player, item) || !mayChange(player, item))
			{
				continue;
			}
			final AiData.Gear g = AiData.getGear(item.getId());
			final long sc = AiBrain.slotOpen(profile, g) ? AiBrain.score(g, profile, player.getLevel()) : 0;
			if ((sc > worn) && ((best == null) || AiBrain.shadowFirst(g.grade(), item.getMana(), AiData.getGear(best.getId()).grade(), best.getMana())))
			{
				best = item;
			}
		}
		return best;
	}

	/**
	 * ADR-0107: the weapon the bot fights with - the one in the hand, in a town the Shadow weapon it took off to spare its mana: the shots, the
	 * plans and the "weapon behind" go by it, not by the old weapon the hand holds meanwhile.
	 */
	static Item fightWeapon(Player player)
	{
		final Item worn = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if (shadowWeapon(worn) || !shadowRests(player))
		{
			return worn;
		}
		final Item shadow = shadowReady(player);
		return shadow == null ? worn : shadow;
	}

	/** ADR-0107: takes the worn Shadow weapon off (it goes on again outside the town - AiBot.shadowWatch). @return {@code true} if taken off */
	static boolean restShadow(Player player)
	{
		final Item worn = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if (!shadowWeapon(worn) || !mayChange(player, worn))
		{
			return false;
		}
		player.getInventory().unEquipItemInSlot(Inventory.PAPERDOLL_RHAND);
		return !worn.isEquipped();
	}

	/** @return grade (0..5) of the weapon the bot fights with ({@link #fightWeapon}), 0 without a weapon */
	public static int weaponGrade(Player player)
	{
		return gradeOf(fightWeapon(player));
	}

	/** ADR-1005: the lowest grade of the armor worn - chest, legs (not under a full armor), head, gloves, feet; -1 - a piece is missing. */
	static int armorGrade(Player player)
	{
		final Item chest = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		final boolean full = (chest != null) && (chest.getTemplate().getBodyPart() == BodyPart.FULL_ARMOR);
		int min = 9;
		for (int slot : new int[]
		{
			Inventory.PAPERDOLL_CHEST,
			Inventory.PAPERDOLL_LEGS,
			Inventory.PAPERDOLL_HEAD,
			Inventory.PAPERDOLL_GLOVES,
			Inventory.PAPERDOLL_FEET
		})
		{
			if ((slot == Inventory.PAPERDOLL_LEGS) && full)
			{
				continue;
			}
			final Item i = player.getInventory().getPaperdollItem(slot);
			if (i == null)
			{
				return -1;
			}
			min = Math.min(min, gradeOf(i));
		}
		return min;
	}

	/** ADR-0107: the grade of the weapon in the hand now - what the auto shots must fit. */
	static int handGrade(Player player)
	{
		return gradeOf(player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND));
	}

	private static int gradeOf(Item w)
	{
		final AiData.Gear g = w == null ? null : AiData.getGear(w.getId());
		return g == null ? 0 : g.grade();
	}
	
	public static boolean hasBow(Player player)
	{
		final Item w = fightWeapon(player); // ADR-0107
		final AiData.Gear g = w == null ? null : AiData.getGear(w.getId());
		return (g != null) && "BOW".equals(g.kind());
	}
	
	/** Sorts the bag (unequipped items) by what the bot does with them ({@link AiBrain#use}). */
	public static Map<AiBrain.Use, List<Item>> sortBag(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish)
	{
		return sortBag(player, profile, wish, null, null);
	}

	/** Core 01.12c: the bag's items nobody takes now - no merchant buys them, no warehouse slot is left for them (AiBag.unloadTo). */
	public static List<Item> stuckInBag(Player player, java.util.Set<Integer> wish)
	{
		final List<Item> stuck = new ArrayList<>();
		sortBag(player, profile(player), wish, null, stuck);
		return stuck;
	}

	/**
	 * Core 15.11g: the outgrown gear of the bag kept for the market (its lot is up, or it waits to be listed) - not the merchant's yet
	 * ({@link AiBazaarBot#holdForMarket}).
	 */
	public static List<Item> marketGear(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish)
	{
		final List<Item> held = new ArrayList<>();
		sortBag(player, profile, wish, held, null);
		return held;
	}

	/**
	 * Core 16.11b: the bag's gear for the market at a premium ({@code Use.TRADE} as sortBag decides it - not the spare under a Shadow weapon,
	 * not the next grade the bot is growing into: those are KEEP there; AiBazaarBot.list asked AiBrain.use without that and could list them).
	 */
	public static List<Item> tradeGear(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish)
	{
		final List<Item> out = new ArrayList<>();
		for (Item it : sortBag(player, profile, wish, null, null).get(AiBrain.Use.TRADE))
		{
			if (!it.isStackable() && it.isTradeable() && (AiData.getGear(it.getId()) != null) && !AiCrystal.low(player, it)) // ADR-0101, ADR-0103: a piece of the owner's list is broken, not listed.
			{
				out.add(it);
			}
		}
		return out;
	}

	private static Map<AiBrain.Use, List<Item>> sortBag(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish, List<Item> heldOut, List<Item> stuckOut)
	{
		final java.util.Set<Integer> listed = AiBazaar.listedObjects(player.getObjectId());
		long heldWeight = 0;
		final boolean[] shadowWorn = new boolean[PAPERDOLL.length];
		final long[] worn = lastingScores(player, profile, shadowWorn); // Core 07.11d: under a Shadow weapon the own one is the spare.
		final java.util.Set<Integer> spareKept = new java.util.HashSet<>();
		final Map<AiBrain.Use, List<Item>> result = new java.util.EnumMap<>(AiBrain.Use.class);
		for (AiBrain.Use u : AiBrain.Use.values())
		{
			result.put(u, new ArrayList<>());
		}
		final java.util.Set<Integer> petKeep = reagents(player).keySet(); // Core 15.11e: the summoner's crystals / pet shots stay in the bag; Core 05.12: every reagent of its skills too.
		final boolean whFull = player.getWarehouse().getSize() >= (player.getWareHouseLimit() - WH_FREE_SLOTS); // Core 16.11
		final AiBag.Context bagCtx = AiBag.context(player, profile, whFull); // Core 28.11b: what of the unknown items the bot keeps.
		final java.util.Set<Integer> spares = AiEnchantSpare.spareObjects(player); // A3 (owner quiz 14.12 evening): the enchant spare is kept.
		final int pkSpare = pkSpare(player, profile); // ADR-0086 (owner quiz 19.12): the weapon for the day the core takes the coupon one off.
		final java.util.Set<Integer> firstSet = firstSetKept(player, profile); // ADR-0112: the parts of a mage's first set it does not wear yet.
		final java.util.Set<Integer> clanHeld = AiClanStock.heldForClan(player); // ADR-0088: a piece borrowed from the clan, one carried to a live player.
		final java.util.Set<Integer> kit = AiCompanion.kitObjects(player); // ADR-0089: the pieces of the companion's kit (empty for anybody else).
		final java.util.Set<Integer> owedCrystals = AiCrystal.owedBy(player.getName()).keySet(); // Review 23.12: a crystallizer's crystals owed to a live player.
		final boolean roomy = AiBag.freeSlots(player) >= AiBag.ROOM_HOLD;
		// Core 01.12c (bug report 01.12 #1): a bag at 80 %+ of its slots holds no gear for the Market; the warehouse's free slots are used up
		// by the new stacks this pass sends there (AiBag.unloadTo).
		final boolean unloading = AiBag.mustUnload(AiBag.stacks(player), player.getInventoryLimit());
		int whLeft = player.getWareHouseLimit() - player.getWarehouse().getSize();
		for (Item item : player.getInventory().getItems())
		{
			if (item.isEquipped() || (item.getId() == 57))
			{
				continue;
			}
			if (kit.contains(item.getObjectId()))
			{
				result.get(AiBrain.Use.KEEP).add(item); // ADR-0089: not hers to sell, list or store.
				continue;
			}
			if (AiCrystal.held(item.getObjectId()) || owedCrystals.contains(item.getId()))
			{
				// ADR-0101: a live player's piece of a crystal order - his, waiting to be broken or given back; review 23.12: the crystal stack
				// a live player is owed stays in the bag (not the warehouse, not the merchant) until the second trade.
				result.get(AiBrain.Use.KEEP).add(item);
				continue;
			}
			if (AiRecipeQuest.keeps(player, item.getId()))
			{
				// ADR-1010: the scrolls, chapters, keys and takes of a recipe quest wait in the bag for the quest and the exchange.
				result.get(AiBrain.Use.KEEP).add(item);
				continue;
			}
			if (petKeep.contains(item.getId()) || clanHeld.contains(item.getObjectId()))
			{
				// ADR-0088: the clan's piece is not the bot's to sell, list or store - it waits in the bag for the clan warehouse / its wearer.
				result.get(AiBrain.Use.KEEP).add(item);
				continue;
			}
			final AiData.Gear g = AiData.getGear(item.getId());
			boolean better = false;
			if (g != null)
			{
				final long sc = AiBrain.score(g, profile, player.getLevel());
				final int slot = AiBrain.worstSlot(g.slot(), worn);
				better = (sc > 0) && (slot >= 0) && (sc > worn[slot]);
				if ((sc > 0) && (slot >= 0) && (sc == worn[slot]) && shadowWorn[slot] && spareKept.add(slot))
				{
					better = true; // The lasting item of the slot itself (one of them): the spare for when the Shadow one is gone.
				}
				// Still growing into it: gear of the next grade for the class is kept for later, not sold.
				better |= (sc == 0) && (AiBrain.score(g, profile, 99) > 0) && (g.grade() == (AiBrain.gradeForLevel(player.getLevel()) + 1));
				better |= spares.contains(item.getObjectId()); // A3: the copy of a worn piece kept for the enchant ladder - not sold, listed or stored.
				better |= item.getObjectId() == pkSpare; // ADR-0086: the spare under a PK-limited weapon - not sold, listed or stored either.
				better |= firstSet.contains(item.getObjectId()); // ADR-0112: a part under a loose D piece waits for the rest of the set - it was sold and bought again.
			}
			// A2 (owner quiz 14.12 evening): a piece the bot would keep but cannot put on (a datapack condition - the PK count of the Traveler's
			// weapons) lies in the warehouse, not in the bag (it is not counted - countsAsGear).
			AiBrain.Use use = better && !countsAsGear(player, item) ? AiBrain.Use.STORE : AiBrain.use(item.getId(), better, wish);
			// ADR-0078 (owner quiz 17.12): a shot recipe that stood its term on the Market unsold and nobody needs goes to the merchant (with
			// the owner - AiMarket.toMerchant); a recipe of a live SELL lot of the bot waits for its lot - the warehouse, never the merchant.
			use = (use == AiBrain.Use.STORE) && AiMarket.toMerchant(player.getObjectId(), item.getId(), wish) ? AiBrain.Use.SELL : use;
			final boolean lotHeld = (use == AiBrain.Use.SELL) && AiMarket.inOwnLot(player.getObjectId(), item.getId());
			use = lotHeld ? AiBrain.Use.STORE : use;
			// ADR-0078 (review 17.12): a recipe of a live own lot that stays STORE (somebody needs it) - never the merchant for a full warehouse either.
			final boolean inLot = lotHeld || ((AiMarket.recipeFate(item.getId()) != null) && AiMarket.inOwnLot(player.getObjectId(), item.getId()));
			// Core 28.11b (user quiz 28.11: "unload the bag, keep only the useful"): an item the KB does not know and the bag supplies -
			// life stones, enchant scrolls, spellbooks, clan eggs, old shots / arrows, dyes, keys... - AiBag decides (before: KEEP forever,
			// the bags reached the 250 slots and no recipe, crystal or material could come in).
			if ((use == AiBrain.Use.KEEP) && (g == null) && !wish.contains(item.getId()))
			{
				use = AiBag.refine(bagCtx, item, AiBrain.isBagSupply(item.getId()));
			}
			// Core 15.11g (user 15.11: "I don't see the bots selling the weapons, armor and jewelry they no longer use"): outgrown gear goes
			// to the market first - kept in the bag while its lot is up (48 h) or it waits to be listed; then the merchant, as before.
			// Core 28.11b: a piece not listed yet waits only while the bag has room (AiBag.ROOM_HOLD free slots).
			// ADR-0101 (owner quiz 23.12): a piece of the owner's list (ADR-0103) is not held for the Market - it is broken into crystals (AiCrystal).
			if ((use == AiBrain.Use.SELL) && (g != null) && AiBag.mayHold(roomy, listed.contains(item.getObjectId()), unloading) && !AiCrystal.low(player, item) && AiBazaarBot.holdForMarket(player, item, listed, heldWeight))
			{
				use = AiBrain.Use.KEEP;
				heldWeight += (long) item.getTemplate().getWeight() * item.getCount();
				if (heldOut != null)
				{
					heldOut.add(item);
				}
			}
			// Core 16.11 (user: parts / recipes / resources never to a merchant): only when the warehouse has no free slot for a new stack,
			// the cheapest parts / recipes (below B, not top - AiBrain.cheapGood) go to the merchant instead of filling the bag.
			// Core 08.11: what an NPC will not buy is not junk (08.11: Halys carried "junk 4" to the shop on every trip, sold 0) -
			// it goes to the warehouse when the warehouse takes it, else it stays (and is reported when the bag is too heavy).
			// Core 01.12c: both rules in AiBag.unloadTo, on the warehouse's slots left after this pass's other new stacks.
			// Core 03.12 (user quiz 03.12): a dear item (the map's tab «Дорогие») never goes to a merchant - gear to the Market, the rest to the
			// warehouse; a resource with no warehouse slot and not of the bot's goals goes to the merchant (not the parts / recipes of B+).
			if ((use == AiBrain.Use.SELL) && AiBag.expensive(item.getId()))
			{
				use = g != null ? AiBrain.Use.TRADE : AiBrain.Use.STORE;
			}
			final boolean newWh = !item.isStackable() || (player.getWarehouse().getItemByItemId(item.getId()) == null);
			final AiBrain.Use wanted = use;
			use = AiBag.unloadTo(use, !item.isQuestItem() && item.isSellable(), item.isDepositable(true), !newWh || (whLeft > 0), newWh && (whLeft <= WH_FREE_SLOTS), !inLot && AiBag.npcWhenFull(item.getId(), wish));
			if (newWh && item.isDepositable(true) && (whLeft > 0) && ((use == AiBrain.Use.STORE) || (use == AiBrain.Use.TRADE)))
			{
				whLeft--;
			}
			if ((stuckOut != null) && (use == AiBrain.Use.KEEP) && ((wanted == AiBrain.Use.SELL) || (wanted == AiBrain.Use.STORE)))
			{
				stuckOut.add(item);
			}
			result.get(use).add(item);
		}
		return result;
	}

	/** Core 08.11: the heaviest unequipped stacks of the bag, for the log of a bag too heavy to fix in town. */
	public static String heaviest(Player player, int max)
	{
		final List<Item> items = new ArrayList<>();
		for (Item item : player.getInventory().getItems())
		{
			if (!item.isEquipped() && (item.getId() != 57))
			{
				items.add(item);
			}
		}
		items.sort((a, b) -> Long.compare((long) b.getTemplate().getWeight() * b.getCount(), (long) a.getTemplate().getWeight() * a.getCount()));
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; (i < max) && (i < items.size()); i++)
		{
			final Item it = items.get(i);
			sb.append(i == 0 ? "" : ", ").append(it.getTemplate().getName()).append('(').append(it.getId()).append(") x").append(it.getCount()).append(" = ").append((long) it.getTemplate().getWeight() * it.getCount()).append(it.isQuestItem() ? " quest" : "").append(it.isSellable() ? "" : " unsellable").append(it.isDepositable(true) ? "" : " no-wh");
		}
		return sb.append(" | load ").append(player.getCurrentLoad()).append('/').append(player.getMaxLoad()).toString();
	}
	
	/**
	 * ADR-0086 (owner report 19.12: "the red ones take their weapon off"; quiz: "let it at least put the starting one on"): under a weapon
	 * the core takes off at the first PK ({@link AiBrain#pkLimited}: the coupon weapons, forever) the best other weapon of the bag stays
	 * there as the spare - the starting one, as a rule. The run of 19.12: every red bot had sold it and fought with its fists (Aldanne
	 * 23 minutes, Loddin 33) - a red name does not go to town for a new one.
	 * @return the object id of the spare, 0 - no PK-limited weapon in the hands or nothing to keep
	 */
	static int pkSpare(Player player, AiBrain.Profile profile)
	{
		final Item worn = player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if ((worn == null) || !AiBrain.pkLimited(AiData.getGear(worn.getId())))
		{
			return 0;
		}
		Item best = null;
		long bestScore = 0;
		for (Item item : player.getInventory().getItems())
		{
			final AiData.Gear g = AiData.getGear(item.getId());
			if (item.isEquipped() || (g == null) || !"weapon".equals(g.slot()) || (g.coupon() > 0) || !countsAsGear(player, item))
			{
				continue; // A coupon weapon (PK-limited or a Shadow one that expires) is no spare; nor one the bot cannot wear (ADR-0066: one rule).
			}
			final long score = AiBrain.score(g, profile, player.getLevel());
			if ((score > bestScore) || ((score == bestScore) && (score > 0) && (best != null) && (item.getEnchantLevel() > best.getEnchantLevel())))
			{
				best = item;
				bestScore = score;
			}
		}
		return best == null ? 0 : best.getObjectId();
	}

	/**
	 * ADR-0112 (run of 25.12: Ludgar sold the Stockings of Devotion 4 times in 47 minutes and bought them again): the unworn parts of the first
	 * set of a mage it is owed to (AiFirstSet.keeps) - one copy of each part the bot does not wear, the bag before the warehouse, the highest
	 * enchant first. Not sold, listed, swapped or stored ({@link #sortBag}, AiBazaarBot); one in the warehouse is taken out ({@link #warehouseGear}).
	 * @return the object ids
	 */
	static java.util.Set<Integer> firstSetKept(Player player, AiBrain.Profile profile)
	{
		final long[] worn = lastingScores(player, profile, null);
		final java.util.Set<Integer> owed = AiFirstSet.owed(profile, player.getLevel(), worn);
		if (owed.isEmpty())
		{
			return java.util.Set.of(); // Most bots, cheap.
		}
		final java.util.Set<Integer> held = new java.util.HashSet<>(wornArmor(player).values());
		final java.util.Set<Integer> out = new java.util.HashSet<>();
		for (Iterable<Item> place : List.<Iterable<Item>> of(player.getInventory().getItems(), player.getWarehouse().getItems()))
		{
			final List<Item> pieces = new ArrayList<>();
			for (Item item : place)
			{
				if (owed.contains(item.getId()) && !item.isEquipped() && countsAsGear(player, item))
				{
					pieces.add(item);
				}
			}
			pieces.sort((a, b) -> Integer.compare(b.getEnchantLevel(), a.getEnchantLevel()));
			for (Item item : pieces)
			{
				if (AiFirstSet.keeps(profile, player.getLevel(), worn, item.getId(), held::contains))
				{
					held.add(item.getId());
					out.add(item.getObjectId());
				}
			}
		}
		return out;
	}

	/**
	 * Unequipped items to sell to NPCs (or crystallize in Giran). ADR-0078 (owner quiz 17.12): with the bot's {@code wish} - a recipe of its own
	 * goal is no junk (an empty wish would sell it).
	 */
	public static List<Item> junk(Player player, AiBrain.Profile profile, java.util.Set<Integer> wish)
	{
		return sortBag(player, profile, wish).get(AiBrain.Use.SELL);
	}
	
	/** @return item id -> count in the private warehouse */
	public static Map<Integer, Integer> warehouseCounts(Player player)
	{
		final Map<Integer, Integer> counts = new HashMap<>();
		for (Item item : player.getWarehouse().getItems())
		{
			counts.merge(item.getId(), item.getCount(), Integer::sum);
		}
		return counts;
	}
	
	/**
	 * Core 05.12 (user quiz 05.12; was oreStock of Core 15.11b - Soul / Spirit Ore only): what the bot's own skills and its pet burn -> the
	 * group and the use per hour before the meter knows the bot (AiSupply.skillUse): a buff (continuous) - BUFF, an attack / a heal - FIGHT
	 * (Cursed Bone of Death Spike / Mass Gloom, Energy Stone of Sonic / Force, the ore of Aura Flash, Major Heal, Banish Undead, the Holy
	 * Water of Cleanse...); the pet's crystals and shots - PET (AiPet.stock). Not counted - what the bots never cast: item makers on
	 * itself (Summon Cursed Bones, Summon CP Potion, Quiver of Arrow, Summon Treasure Key), Erase / Betray / Mass Surrender on enemy
	 * summons, Unlock, the ground skills of 80 (the symbols); the summons themselves are the pet's (AiPet).
	 */
	static Map<Integer, AiSupply.Use> reagents(Player player)
	{
		final Map<Integer, AiSupply.Use> out = new HashMap<>();
		for (org.l2jmobius.gameserver.mechanics.skill.Skill s : player.getAllSkills())
		{
			final int item = s.getItemConsumeId();
			if ((item <= 0) || (item == 57) || (s.getItemConsumeCount() <= 0) || !s.isActive() || s.isToggle() || AiPet.isPetSkill(s))
			{
				continue;
			}
			final org.l2jmobius.gameserver.mechanics.skill.targets.TargetType t = s.getTargetType();
			if ((t == org.l2jmobius.gameserver.mechanics.skill.targets.TargetType.ENEMY_SUMMON) || (t == org.l2jmobius.gameserver.mechanics.skill.targets.TargetType.AREA_SUMMON) || (t == org.l2jmobius.gameserver.mechanics.skill.targets.TargetType.UNLOCKABLE) || (t == org.l2jmobius.gameserver.mechanics.skill.targets.TargetType.GROUND) || (!s.isContinuous() && (t == org.l2jmobius.gameserver.mechanics.skill.targets.TargetType.SELF)))
			{
				continue;
			}
			// Core 06.12: a summon (a necromancer's corpse servant, a mass cubic) is cast when its servant dies, not every minute of a fight.
			final boolean summon = summons(s);
			final boolean buff = !summon && s.isContinuous();
			out.merge(item, new AiSupply.Use(buff ? AiSupply.Group.BUFF : AiSupply.Group.FIGHT, summon ? AiSupply.summonUse(s.getItemConsumeCount()) : AiSupply.skillUse(s.getItemConsumeCount(), buff, s.getReuseDelay())), AiSupply::stronger);
		}
		AiPet.stock(player).forEach((k, v) -> out.merge(k, v, AiSupply::stronger));
		return out;
	}

	/** Core 06.12: a skill that summons (servitor, NPC, pet, cubic) - its reagent goes once per summon. */
	static boolean summons(org.l2jmobius.gameserver.mechanics.skill.Skill s)
	{
		if (s.hasEffectType(org.l2jmobius.gameserver.mechanics.effects.EffectType.SUMMON, org.l2jmobius.gameserver.mechanics.effects.EffectType.SUMMON_NPC, org.l2jmobius.gameserver.mechanics.effects.EffectType.SUMMON_PET))
		{
			return true;
		}
		final List<org.l2jmobius.gameserver.mechanics.effects.AbstractEffect> effects = s.getEffects(org.l2jmobius.gameserver.mechanics.skill.EffectScope.GENERAL);
		if (effects != null)
		{
			for (org.l2jmobius.gameserver.mechanics.effects.AbstractEffect e : effects)
			{
				if (e.getClass().getSimpleName().startsWith("Summon")) // SummonCubic has no effect type of its own.
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Everything the planner needs, read from the live character. */
	public static AiBrain.Snapshot snapshot(Player player, long minutesSinceMarket, java.util.Set<Integer> wish)
	{
		final AiBrain.Profile profile = profile(player);
		final Map<AiBrain.Use, List<Item>> bag = sortBag(player, profile, wish);
		final Map<Integer, Integer> wh = plannerCounts(player, player.getWarehouse().getItems()); // A2: no gear the bot cannot put on.
		int tradeables = bag.get(AiBrain.Use.TRADE).size();
		for (Item item : player.getWarehouse().getItems())
		{
			if (AiBrain.use(item.getId(), false, wish) == AiBrain.Use.TRADE)
			{
				tradeables++;
			}
		}
		// Core 01.12c: the slots by AiBag.mustUnload (80 % and more - before: more than 80 %, Player#isInventoryUnder80).
		final boolean full = AiBag.mustUnload(AiBag.stacks(player), player.getInventoryLimit()) || (player.getCurrentLoad() > (player.getMaxLoad() * 0.7));
		// Core 16.11e: the money the bot owes live players (paid for buffs it could not give) is not for its shopping.
		// ADR-0074 (owner quiz 16.12): the 3rd profession only once the set is C or better.
		final long[] worn = lastingScores(player, profile, null);
		final int fund = player.isSubClassActive() ? 0 : AiBrain.professionFund(player.getPlayerClass().level(), player.getLevel(), weaponGrade(player), AiCraftGrade.setGrade(profile, worn));
		// A2 (owner quiz 14.12 evening): the profession earned by the class quests - asked only near it (AiQuest decides from the same level).
		final AiBot bot = AiBotManager.getInstance().getBot(player.getName());
		final boolean byQuest = (fund > 0) && (bot != null) && (player.getLevel() >= bot.getQuest().proofStart(player)) && bot.getQuest().profByQuestNow();
		return new AiBrain.Snapshot(player.getLevel(), profile, Math.max(0, player.getAdena() - AiBuffs.owedBy(player.getName())), AiDwarfWork.withBook(player, plannerCounts(player, player.getInventory().getItems())), wh, worn, weaponGrade(player), hasBow(player), bag.get(AiBrain.Use.SELL).size(), bag.get(AiBrain.Use.STORE).size() + bag.get(AiBrain.Use.TRADE).size(), tradeables, full, minutesSinceMarket, AiRoutes.travelReserve(player.getLevel(), player.getX(), player.getY(), player.getAdena()), player.getDeathPenaltyBuffLevel(), fund, reagents(player), byQuest, AiEnchantSpare.sparesToGet(player), AiGearDeal.luxuryOff(player.getName()), bot == null ? Map.of() : AiMultisell.craftCrystals(bot.getGoals().getWish().plan())); // ADR-0076: luxuryOff, craftCrystals.
	}
	
	// ---------------------------------------------------------------- warehouse (same rules as the client packets)
	
	private static final int WAREHOUSE_FEE_PER_ITEM = 30;
	
	/** Deposits items at a warehouse keeper (fee 30 adena per item, like SendWareHouseDepositList). @return items deposited */
	public static int deposit(Player player, List<Item> items, Npc keeper)
	{
		int done = 0;
		int noSlot = 0;
		for (Item item : items)
		{
			if ((item == null) || !item.isDepositable(true) || (player.getInventory().getItemByObjectId(item.getObjectId()) == null))
			{
				continue;
			}
			if (AiCompanion.keeps(player, item))
			{
				continue; // ADR-0089: a thing of the companion's kit stays in her bag (a piece gone from it is given again).
			}
			final boolean newSlot = !item.isStackable() || (player.getWarehouse().getItemByItemId(item.getId()) == null);
			if (newSlot && !player.getWarehouse().validateCapacity(1))
			{
				noSlot++; // Core 01.12c: the warehouse is full - the next stacks may still add to its stacks (before: the deposit stopped here).
				continue;
			}
			final String reason = player.getAdena() < WAREHOUSE_FEE_PER_ITEM ? "adena " + player.getAdena() + " < fee " + WAREHOUSE_FEE_PER_ITEM : null;
			if ((reason != null) || !player.reduceAdena(ItemProcessType.FEE, WAREHOUSE_FEE_PER_ITEM, keeper, false))
			{
				if (dbg(player))
				{
					dbg(player, "WH", "deposit STOPPED at " + item.getTemplate().getName() + "(" + item.getId() + "): " + (reason != null ? reason : "fee not paid"));
				}
				break;
			}
			final int count = item.getCount();
			if (player.getInventory().transferItem(ItemProcessType.TRANSFER, item.getObjectId(), count, player.getWarehouse(), player, keeper) != null)
			{
				done++;
				if (dbg(player))
				{
					dbg(player, "WH", "deposit " + item.getTemplate().getName() + "(" + item.getId() + ") x" + count + " (fee " + WAREHOUSE_FEE_PER_ITEM + ")");
				}
			}
			else if (dbg(player))
			{
				dbg(player, "WH", "deposit FAILED " + item.getTemplate().getName() + "(" + item.getId() + ")");
			}
		}
		if (dbg(player) && (done < items.size()))
		{
			dbg(player, "WH", "deposited " + done + "/" + items.size() + " (warehouse " + player.getWarehouse().getSize() + " stacks" + (noSlot > 0 ? ", full for " + noSlot + " new stack(s)" : "") + ", adena " + player.getAdena() + ")");
		}
		return done;
	}
	
	/**
	 * Core 28.11b (the 28.11 run: CRAFT_BUY took 0 of the goal's parts out of the warehouse and bought no crystals - "no inventory slot"):
	 * at a warehouse keeper, the bag's STORE / TRADE stacks go into the warehouse until {@code slots} are free (not the {@code protect}
	 * items - the craft's own). @return the free slots after it
	 */
	public static int makeRoom(Player player, Npc keeper, int slots, java.util.Set<Integer> wish, java.util.Set<Integer> protect)
	{
		int free = AiBag.freeSlots(player);
		if (free >= slots)
		{
			return free;
		}
		final Map<AiBrain.Use, List<Item>> bag = sortBag(player, profile(player), wish);
		final List<Item> out = new ArrayList<>();
		for (AiBrain.Use u : new AiBrain.Use[]
		{
			AiBrain.Use.TRADE,
			AiBrain.Use.STORE
		})
		{
			for (Item it : bag.get(u))
			{
				if (!protect.contains(it.getId()) && (out.size() < ((slots - free) + 5)))
				{
					out.add(it);
				}
			}
		}
		final int n = deposit(player, out, keeper);
		free = AiBag.freeSlots(player);
		if (dbg(player))
		{
			dbg(player, "WH", "ROOM: deposited " + n + " stack(s) for the craft, free slots now " + free + " (wanted " + slots + ")");
		}
		return free;
	}

	/**
	 * Core 28.11b (user quiz 28.11: "a burnt weapon - put on another one from the warehouse or the bag; the same for a piece of the set"):
	 * the warehouse's gear better than the piece worn in its slot (an empty slot after a burn, the old set under a gift) - the best one per
	 * slot. ADR-0112: and the parts of a mage's first set the bag has not ({@link #firstSetKept}), whatever loose piece holds their slot.
	 */
	public static List<Item> warehouseGear(Player player, AiBrain.Profile profile)
	{
		final long[] worn = lastingScores(player, profile, null);
		final Map<Integer, Item> best = new HashMap<>();
		final Map<Integer, Long> bestScore = new HashMap<>();
		final java.util.Set<Integer> firstSet = firstSetKept(player, profile);
		final List<Item> parts = new ArrayList<>();
		for (Item it : player.getWarehouse().getItems())
		{
			final AiData.Gear g = AiData.getGear(it.getId());
			if ((g == null) || it.isStackable() || (g.temp() > 0) || !countsAsGear(player, it)) // A2: what the bot cannot put on stays there.
			{
				continue;
			}
			if (firstSet.contains(it.getObjectId()))
			{
				parts.add(it); // ADR-0112: worn on the spot (AiFirstSet.gain), or it waits in the bag for the rest of the set.
				continue;
			}
			final long sc = AiBrain.score(g, profile, player.getLevel());
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if ((sc > 0) && (slot >= 0) && (sc > worn[slot]) && (sc > bestScore.getOrDefault(slot, 0L)) && AiBrain.slotOpen(profile, g))
			{
				best.put(slot, it);
				bestScore.put(slot, sc);
			}
		}
		final List<Item> out = new ArrayList<>(best.values());
		out.addAll(parts);
		return out;
	}

	/** Core 28.11b: a slot of the weapon or the body armor is empty (a burnt piece) - its replacement does not wait for the hourly trip. */
	public static boolean bareSlot(Player player)
	{
		return (fightWeapon(player) == null) || (player.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST) == null);
	}

	/**
	 * Core 28.11b: at a warehouse keeper, takes out what the bot uses now - the better gear ({@link #warehouseGear}; the trip's EQUIP step
	 * puts it on) and the enchant scrolls a worn piece takes (AiEnchant reads them). @return what was taken, in words
	 */
	public static List<String> takeUseful(Player player, Npc keeper)
	{
		final List<String> out = new ArrayList<>();
		for (Item it : warehouseGear(player, profile(player)))
		{
			if (!player.getInventory().validateCapacity(1))
			{
				break;
			}
			if (player.getWarehouse().transferItem(ItemProcessType.TRANSFER, it.getObjectId(), 1, player.getInventory(), player, keeper) != null)
			{
				out.add(it.getTemplate().getName() + (it.getEnchantLevel() > 0 ? " +" + it.getEnchantLevel() : ""));
			}
		}
		for (Item it : couponsInWarehouse(player)) // ADR-0107: the COUPON step ahead trades them.
		{
			final int count = it.getCount();
			if (player.getInventory().validateCapacity(1) && (player.getWarehouse().transferItem(ItemProcessType.TRANSFER, it.getObjectId(), count, player.getInventory(), player, keeper) != null))
			{
				out.add(it.getTemplate().getName() + " x" + count);
			}
		}
		int scrolls = 0;
		for (Item it : new ArrayList<>(player.getWarehouse().getItems()))
		{
			if ((scrolls >= 6) || !AiBazaarBot.isEnchantScroll(it.getTemplate()) || !AiEnchant.usableScroll(player, it) || !player.getInventory().validateCapacity(1))
			{
				continue;
			}
			if (player.getWarehouse().transferItem(ItemProcessType.TRANSFER, it.getObjectId(), it.getCount(), player.getInventory(), player, keeper) != null)
			{
				scrolls++;
				out.add(it.getTemplate().getName());
			}
		}
		// A3 (owner quiz 14.12 evening): the enchant spare of a worn piece lying here goes to the bag (after the scrolls - they make it wanted).
		for (Item it : AiEnchantSpare.sparesInWarehouse(player))
		{
			if (player.getInventory().validateCapacity(1) && (player.getWarehouse().transferItem(ItemProcessType.TRANSFER, it.getObjectId(), 1, player.getInventory(), player, keeper) != null))
			{
				out.add(it.getTemplate().getName() + " +" + it.getEnchantLevel() + " (запасная для заточки)");
			}
		}
		if (dbg(player) && !out.isEmpty())
		{
			dbg(player, "WH", "TAKE useful from the warehouse: " + out);
		}
		return out;
	}

	/**
	 * Core 28.11b: destroys the obsolete consumables nobody takes (AiBag.trash - the beginner shots once the weapon is graded: not sellable,
	 * not depositable). @return stacks destroyed
	 */
	public static int trash(Player player)
	{
		final AiBag.Context c = AiBag.context(player, profile(player), false);
		int n = 0;
		for (Item it : new ArrayList<>(player.getInventory().getItems()))
		{
			if (AiBag.trash(c, it) && player.destroyItem(ItemProcessType.DESTROY, it, null, false))
			{
				n++;
				if (dbg(player))
				{
					dbg(player, "WH", "TRASH " + it.getTemplate().getName() + "(" + it.getId() + ") x" + it.getCount() + " - obsolete, no merchant or warehouse takes it");
				}
			}
		}
		return n;
	}

	/** Deposits {@code count} of one stack (the rest stays in the bag), fee as in {@link #deposit}. @return count deposited, 0 on failure */
	public static int depositCount(Player player, Item item, int count, Npc keeper)
	{
		if (AiCompanion.keeps(player, item))
		{
			return 0; // ADR-0089: a thing of the companion's kit stays in her bag.
		}
		if ((item == null) || !item.isDepositable(true) || (count <= 0) || (player.getInventory().getItemByObjectId(item.getObjectId()) == null))
		{
			return 0;
		}
		final int n = Math.min(count, item.getCount());
		final boolean newSlot = !item.isStackable() || (player.getWarehouse().getItemByItemId(item.getId()) == null);
		if ((newSlot && !player.getWarehouse().validateCapacity(1)) || (player.getAdena() < WAREHOUSE_FEE_PER_ITEM) || !player.reduceAdena(ItemProcessType.FEE, WAREHOUSE_FEE_PER_ITEM, keeper, false))
		{
			if (dbg(player))
			{
				dbg(player, "WH", "deposit " + item.getTemplate().getName() + " x" + n + " REFUSED: " + (player.getAdena() < WAREHOUSE_FEE_PER_ITEM ? "adena " + player.getAdena() : "warehouse full"));
			}
			return 0;
		}
		final String name = item.getTemplate().getName();
		if (player.getInventory().transferItem(ItemProcessType.TRANSFER, item.getObjectId(), n, player.getWarehouse(), player, keeper) == null)
		{
			return 0;
		}
		if (dbg(player))
		{
			dbg(player, "WH", "deposit " + name + "(" + item.getId() + ") x" + n + " (fee " + WAREHOUSE_FEE_PER_ITEM + ")");
		}
		return n;
	}
	
	/** Takes up to {@code count} of an item out of the warehouse. @return how many were taken */
	public static int withdraw(Player player, int itemId, int count, Npc keeper)
	{
		return withdraw(player, itemId, count, keeper, itemId == 57); // Core 01.12c: the adena is spent at once.
	}

	/**
	 * Core 01.12c (bug report 01.12 #1): {@code spendNow} - the items are spent on this trip (the craft's materials): a real free slot is
	 * enough; anything else stays in the warehouse when the bag would reach 80 % of its slots (AiBag.roomToTake).
	 */
	public static int withdraw(Player player, int itemId, int count, Npc keeper, boolean spendNow)
	{
		int taken = 0;
		for (Item item : new ArrayList<>(player.getWarehouse().getItems()))
		{
			if ((item.getId() != itemId) || (taken >= count))
			{
				continue;
			}
			final int n = Math.min(item.getCount(), count - taken);
			if (!AiBag.roomToTake(player, itemId, n, spendNow))
			{
				break;
			}
			if (player.getWarehouse().transferItem(ItemProcessType.TRANSFER, item.getObjectId(), n, player.getInventory(), player, keeper) != null)
			{
				taken += n;
			}
		}
		if (dbg(player))
		{
			dbg(player, "WH", "withdraw " + itemName(itemId) + ": took " + taken + "/" + count);
		}
		return taken;
	}
	
	// ---------------------------------------------------------------- private stores (bots sell to players and to each other)
	
	/** Opens a sell store like SetPrivateStoreListSell: sits down, title, items at {@link AiBrain#askPrice}. @return items listed */
	public static int openSellStore(Player player, List<Item> goods, String title)
	{
		if (player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.NO_STORE) || !player.canOpenPrivateStore() || goods.isEmpty())
		{
			if (dbg(player))
			{
				dbg(player, "MARKET", "CANNOT open a store at " + AiBot.pos(player) + ": " + (goods.isEmpty() ? "nothing to sell" : player.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.NO_STORE) ? "NO_STORE zone" : "canOpenPrivateStore() = false"));
			}
			return 0;
		}
		final org.l2jmobius.gameserver.network.holders.TradeList list = player.getSellList();
		list.clear();
		list.setPackaged(false);
		int listed = 0;
		// Owner report 11.12 (quiz 11.12): the store asks under the GM shop's price by the bot's greed (AiBrain.askPrice).
		final AiBot owner = AiBotManager.getInstance().getBot(player.getName());
		final double greed = owner == null ? 0.5 : AiBuffs.greedOf(owner);
		for (Item item : goods)
		{
			if ((listed >= player.getPrivateSellStoreLimit()) || !item.isTradeable() || item.isEquipped())
			{
				continue;
			}
			final int price = AiBrain.askPrice(item.getId(), greed);
			if (list.addItem(item.getObjectId(), item.getCount(), price) != null)
			{
				listed++;
				if (dbg(player))
				{
					dbg(player, "MARKET", "  store item " + item.getTemplate().getName() + "(" + item.getId() + ") x" + item.getCount() + " at " + price + " each" + AiBazaar.gmNote(item.getId(), AiBrain.storePrice(item.getId()), price));
				}
			}
		}
		if (listed == 0)
		{
			return 0;
		}
		list.setTitle(title.length() > 29 ? title.substring(0, 29) : title);
		player.sitDown();
		player.setPrivateStoreType(org.l2jmobius.gameserver.entity.actor.enums.player.PrivateStoreType.SELL);
		player.broadcastUserInfo();
		player.broadcastPacket(new org.l2jmobius.gameserver.network.serverpackets.PrivateStoreMsgSell(player));
		if (dbg(player))
		{
			dbg(player, "MARKET", "store OPEN at " + AiBot.pos(player) + " \"" + list.getTitle() + "\", " + listed + " item(s) of " + goods.size() + " offered (limit " + player.getPrivateSellStoreLimit() + ")");
		}
		return listed;
	}
	
	/** Closes the store and clears the offline-trade record the core may have written for a client-less seller. */
	public static void closeStore(Player player)
	{
		if (player.getPrivateStoreType() == org.l2jmobius.gameserver.entity.actor.enums.player.PrivateStoreType.NONE)
		{
			return;
		}
		if (dbg(player))
		{
			dbg(player, "MARKET", "store CLOSED, " + player.getSellList().getItemCount() + " item(s) unsold, adena " + player.getAdena());
		}
		// Core 15.11 (15.11 night: every one of the 10 bots that closed a store - Wiliel, Marion, Silvin, Ralna, Ulix, Valeth, Ralan,
		// Orka, Darix, Serok - was frozen for the rest of the night, 0 kills): Player#setPrivateStoreType(NONE) deletes a player
		// without a client from the world when OfflineDisconnectFinished is on (an offline trader whose store closed logs out). A
		// bot has no client - so the store is closed with that option off for this one call.
		synchronized (STORE_LOCK)
		{
			final boolean disconnect = OfflineTradeConfig.OFFLINE_DISCONNECT_FINISHED;
			OfflineTradeConfig.OFFLINE_DISCONNECT_FINISHED = false;
			try
			{
				player.setPrivateStoreType(org.l2jmobius.gameserver.entity.actor.enums.player.PrivateStoreType.NONE);
			}
			finally
			{
				OfflineTradeConfig.OFFLINE_DISCONNECT_FINISHED = disconnect;
			}
		}
		player.getSellList().clear();
		player.standUp();
		player.broadcastUserInfo();
		org.l2jmobius.gameserver.data.sql.OfflineTraderTable.getInstance().onTransaction(player, true, false);
	}
	
	public static boolean isSelling(Player player)
	{
		return (player.getPrivateStoreType() == org.l2jmobius.gameserver.entity.actor.enums.player.PrivateStoreType.SELL) && (player.getSellList().getItemCount() > 0);
	}
	
	/** Players (bots or humans) with a sell store near the bot that offer one of the wished items at an acceptable price. */
	public static Player findSellerOf(Player buyer, java.util.Set<Integer> wish, int range)
	{
		return World.getNearestVisibleObjectInRange(buyer, Player.class, range, p -> (p != buyer) && isSelling(p) && p.getSellList().getItems().stream().anyMatch(t -> wish.contains(t.getItem().getId()) && (t.getPrice() <= AiBrain.maxBuyPrice(t.getItem().getId()))));
	}
	
	/**
	 * Buys wished items from a seller's private store (the same TradeList.privateStoreBuy a client purchase uses).
	 * @return number of different items bought
	 */
	public static int buyFromStore(Player buyer, Player seller, Map<Integer, Integer> wish)
	{
		final java.util.Set<org.l2jmobius.gameserver.network.holders.RequestTrade> request = new java.util.HashSet<>();
		long cost = 0;
		for (org.l2jmobius.gameserver.network.holders.TradeItem t : seller.getSellList().getItems())
		{
			final int need = wish.getOrDefault(t.getItem().getId(), 0);
			if ((need <= 0) || (t.getPrice() > AiBrain.maxBuyPrice(t.getItem().getId())))
			{
				continue;
			}
			final int n = Math.min(need, t.getCount());
			if ((cost + ((long) n * t.getPrice())) > (buyer.getAdena() * 0.8))
			{
				continue; // Keep money for supplies.
			}
			cost += (long) n * t.getPrice();
			request.add(new org.l2jmobius.gameserver.network.holders.RequestTrade(t.getObjectId(), n, t.getPrice()));
		}
		if (request.isEmpty())
		{
			if (dbg(buyer))
			{
				dbg(buyer, "MARKET", "store of " + seller.getName() + ": nothing affordable/wanted (wish " + wish + ", adena " + buyer.getAdena() + ")");
			}
			return 0;
		}
		final int result = seller.getSellList().privateStoreBuy(buyer, request);
		if (dbg(buyer))
		{
			dbg(buyer, "MARKET", "buy from " + seller.getName() + "'s store: " + request.size() + " line(s) for " + cost + " adena -> result " + result + (result == 0 ? " OK" : " FAILED") + ", adena now " + buyer.getAdena());
		}
		if (result != 0)
		{
			return 0;
		}
		if (seller.getSellList().getItemCount() == 0)
		{
			closeStore(seller); // Sold out (a human seller's client closes it the same way).
		}
		return request.size();
	}
	
	/**
	 * ADR-0055 (owner quiz 12.12: "the holder hits with the sword, the hands are locked"): a bot that holds a cursed weapon. The core
	 * refuses a weapon / shield change only in the client packet (UseItem: "Don't allow weapon/shield equipment if a cursed weapon is
	 * equipped"); the module puts things on by Player#useEquippableItem / the inventory, past that check - bots took their own
	 * weapon back while they held the sword. Every path of the module that changes a hand asks {@link #mayChange} first.
	 */
	public static boolean handsLocked(Player player)
	{
		return (player != null) && player.isCursedWeaponEquipped();
	}
	
	/** A weapon or a shield: the body parts the core check of UseItem names (R_HAND, L_HAND, LR_HAND). */
	public static boolean handPiece(Item item)
	{
		if (item == null)
		{
			return false;
		}
		final BodyPart part = item.getTemplate().getBodyPart();
		return (part == BodyPart.R_HAND) || (part == BodyPart.L_HAND) || (part == BodyPart.LR_HAND);
	}
	
	/** The rule itself (pure, tools\hunt_fixes_test): with locked hands nothing goes into a hand or out of it; armor and jewels change as usual. */
	static boolean mayChange(boolean handsLocked, boolean handPiece)
	{
		return !(handsLocked && handPiece);
	}
	
	/** The bot may put this item on / take it off now (ADR-0055: not a weapon or a shield while it holds a cursed weapon). */
	public static boolean mayChange(Player player, Item item)
	{
		return mayChange(handsLocked(player), handPiece(item));
	}
	
	/**
	 * A2 (owner quiz 14.12 evening): the one rule "gear the bot cannot put on does not count" - an item counts as the bot's gear when it is
	 * worn, is not gear (the KB does not know it as gear) or passes its equip conditions ({@link #wearable}: the PK count of the Traveler's /
	 * Apprentice Adventurer's pieces...). What does not count is not in the planner's bag / warehouse ({@link #snapshot}), is not taken out
	 * of the warehouse ({@link #warehouseGear}) and lies there ({@link #sortBag}).
	 */
	public static boolean countsAsGear(Player player, Item item)
	{
		if (!item.isEquipped() && AiCrystal.held(item.getObjectId()))
		{
			return false; // ADR-0101: a live player's piece of a crystal order is not the crystallizer's gear.
		}
		// ADR-0088: a piece the bot carries to a live player of its clan (AiClanBring) is not its gear either.
		return item.isEquipped() || (AiData.getGear(item.getId()) == null) || (!AiClanBring.carried(item.getObjectId()) && wearable(player, item));
	}

	/** A2: item id -> count the planner sees ({@link #bagCounts} / {@link #warehouseCounts} without what {@link #countsAsGear} leaves out). */
	private static Map<Integer, Integer> plannerCounts(Player player, Iterable<Item> items)
	{
		final Map<Integer, Integer> counts = new HashMap<>();
		for (Item item : items)
		{
			if ((!item.isEquipped() || item.isStackable()) && countsAsGear(player, item))
			{
				counts.merge(item.getId(), item.getCount(), Integer::sum);
			}
		}
		return counts;
	}

	/** Core 07.11: an item a player may wear - not a pet's / NPC's item, its equip conditions (class category, level...) pass. */
	public static boolean wearable(Player player, Item item)
	{
		if ((item == null) || item.getTemplate().isForNpc())
		{
			return false;
		}
		try
		{
			return item.getTemplate().checkCondition(player, player, false);
		}
		catch (Exception e)
		{
			return true; // A condition that cannot be checked here: the core decides when it is put on.
		}
	}

	/** Puts on every item in the bag that is better than what is worn. @return number of items equipped */
	public static int equipBest(Player player, AiBrain.Profile profile)
	{
		int equipped = 0;
		// N1 (31.10 log: 143 000 EQUIP lines - Belvin put on the same Ring of Knowledge 15 times every 30 s, Ralard swapped Ring of
		// Devotion and Blue Coral Ring back and forth): the core puts a ring / earring into the slot it picks, not the worst one, and
		// may refuse an item. Each item is tried once per call; for a two-slot item the worst slot is emptied first.
		final java.util.Set<Integer> tried = new java.util.HashSet<>();
		// Core 07.11 (07.11 night: Serar put on Iron Canine 281 times, Kalen Wolf's Leather Armor 211 times, Orna bought Wolf's Wooden
		// Armor): pet weapons / armor ("for_npc", a WOLF / HATCHLING / STRIDER condition) are never worn by a bot - taken off if worn.
		for (int slot = 0; slot < Inventory.PAPERDOLL_TOTALSLOTS; slot++)
		{
			final Item worn = player.getInventory().getPaperdollItem(slot);
			if ((worn != null) && worn.getTemplate().isForNpc() && mayChange(player, worn))
			{
				player.getInventory().unEquipItemInSlot(slot);
				if (dbg(player))
				{
					dbg(player, "EQUIP", "takes off " + worn.getTemplate().getName() + "(" + worn.getId() + ") - pet / NPC item, not for a player");
				}
			}
		}
		// Core 08.12 (owner quiz 08.12: whole sets, no armor type soup): the target set goes on whole, a piece of another type comes off;
		// then the free slots one by one as before, only with what the set allows (AiOutfitFit computes, the body applies).
		// The target comes with the profile (AiOutfitFit.Choice: of the bag and worn the bot may put on now).
		final AiOutfitFit.Target t = profile.outfit() == null ? null : profile.outfit().target();
		if (t != null)
		{
			equipped += dressSet(player, t);
		}
		Item blocked = null;
		final Item shadow = shadowRests(player) ? null : shadowReady(player); // ADR-0107: none goes on in a town; outside the begun one, the spare stays whole.
		final int[] keptOut = new int[1];
		while (equipped < 15) // One item per round: each change (e.g. a full armor) changes what the other slots are worth.
		{
			final long[] worn = equippedScores(player, profile);
			final List<Item> items = new ArrayList<>();
			for (Item item : player.getInventory().getItems())
			{
				// ADR-0055: a holder of a cursed weapon gets no weapon and no shield as a candidate - its hands are locked.
				if (!item.isEquipped() && !tried.contains(item.getObjectId()) && ((item == shadow) || !shadowWeapon(item)) && !AiCrystal.held(item.getObjectId()) && wearable(player, item) && mayChange(player, item) && (AiData.getGear(item.getId()) != null) && !AiClanBring.carried(item.getObjectId()))
				{
					items.add(item);
				}
			}
			final int[] ids = new int[items.size()];
			final String[] slots = new String[items.size()];
			final long[] scores = new long[items.size()];
			for (int i = 0; i < ids.length; i++)
			{
				final AiData.Gear g = AiData.getGear(items.get(i).getId());
				ids[i] = g.id();
				slots[i] = g.slot();
				scores[i] = AiBrain.score(g, profile, player.getLevel());
			}
			// Core 08.12: the pure round (tools\outfit_test); ADR-0112: a mage's first set holds its slots (tools\first_set_test).
			final java.util.Set<Integer> firstSet = AiFirstSet.owed(profile, player.getLevel(), worn);
			final int at = AiOutfitFit.upgrade(worn, ids, slots, scores, t, keptOut, firstSet, wornArmor(player));
			blocked = (blocked == null) && (keptOut[0] >= 0) ? items.get(keptOut[0]) : blocked;
			if (at < 0)
			{
				break;
			}
			final Item best = items.get(at);
			final int bestSlot = AiBrain.worstSlot(slots[at], worn);
			final long bestGain = scores[at] - worn[bestSlot];
			tried.add(best.getObjectId());
			if (dbg(player))
			{
				dbg(player, "EQUIP", "equips " + best.getTemplate().getName() + "(" + best.getId() + ") score gain " + bestGain + (firstSet.contains(best.getId()) ? " (the first set of a mage)" : ""));
			}
			final int pdoll = PAPERDOLL[bestSlot];
			if (((pdoll == Inventory.PAPERDOLL_LEAR) || (pdoll == Inventory.PAPERDOLL_REAR) || (pdoll == Inventory.PAPERDOLL_LFINGER) || (pdoll == Inventory.PAPERDOLL_RFINGER)) && (player.getInventory().getPaperdollItem(pdoll) != null))
			{
				player.getInventory().unEquipItemInSlot(pdoll); // The new one goes into the emptied (worst) slot.
			}
			player.useEquippableItem(best, true);
			if (!best.isEquipped())
			{
				if (dbg(player))
				{
					dbg(player, "EQUIP", "the core did not put on " + best.getTemplate().getName() + "(" + best.getId() + ") - skipped");
				}
				continue;
			}
			equipped++;
		}
		jewelWatch(player, profile, tried, equipped >= 15);
		// Core 08.12 (review): "keeps" once per set and piece until that changes (it was written on every call - every 30 s).
		final String keptNow = blocked == null ? null : t.setId() + ":" + blocked.getId();
		final String keptBefore = keptNow == null ? KEPT_LOGGED.remove(player.getName()) : KEPT_LOGGED.put(player.getName(), keptNow);
		if ((keptNow != null) && !keptNow.equals(keptBefore) && dbg(player))
		{
			final AiOutfitFit.SetDef set = AiOutfit.sets().get(t.setId());
			dbg(player, "EQUIP", "keeps " + (set == null ? "set " + t.setId() : set.name()) + " - " + blocked.getTemplate().getName() + "(" + blocked.getId() + ") would break it");
		}
		if (equipped > 0)
		{
			forgetChoice(player.getName()); // The next profile sees what it wears now.
			player.broadcastUserInfo();
		}
		return equipped;
	}

	/** Bot name -> the "set:item" of its last "keeps" line (one entry per bot). */
	private static final Map<String, String> KEPT_LOGGED = new java.util.concurrent.ConcurrentHashMap<>();
	/** ADR-0101: bot name -> the jewels of its last {@link #jewelWatch} lines (one entry per bot). */
	private static final Map<String, String> JEWEL_LOGGED = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * ADR-0101 (owner report 23.12: the bots of 20-39 carry D jewels in the bag and wear No grade; no log): after {@link #equipBest} - a jewel
	 * of the bag of a higher grade than the worn one of its slot (or above it by score) that stayed in the bag, with the reason; an EQUIP line
	 * once per bot per change of that state. Diagnostics only: nothing is put on here.
	 */
	private static void jewelWatch(Player player, AiBrain.Profile profile, java.util.Set<Integer> tried, boolean roundLimit)
	{
		if (!dbg(player))
		{
			return;
		}
		final long[] worn = equippedScores(player, profile);
		final List<String> lines = new ArrayList<>();
		for (Item item : player.getInventory().getItems())
		{
			final AiData.Gear g = item.isEquipped() ? null : AiData.getGear(item.getId());
			if ((g == null) || !("neck".equals(g.slot()) || "ear".equals(g.slot()) || "finger".equals(g.slot())))
			{
				continue;
			}
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if (slot < 0)
			{
				continue;
			}
			final Item on = player.getInventory().getPaperdollItem(PAPERDOLL[slot]);
			final AiData.Gear onGear = on == null ? null : AiData.getGear(on.getId());
			final long sc = AiBrain.score(g, profile, player.getLevel());
			if ((g.grade() <= (onGear == null ? (on == null ? -1 : 0) : onGear.grade())) && (sc <= worn[slot]))
			{
				continue; // Not better than what is worn there.
			}
			final String why;
			if (sc <= 0)
			{
				why = "score 0 (AiBrain.score)";
			}
			else if (AiClanBring.carried(item.getObjectId()))
			{
				why = "carried to a live clan member";
			}
			else if (AiCrystal.held(item.getObjectId()))
			{
				why = "a piece of a crystal order";
			}
			else if (!countsAsGear(player, item))
			{
				why = "not wearable (an equip condition)";
			}
			else if (!mayChange(player, item))
			{
				why = "mayChange refused";
			}
			else if (tried.contains(item.getObjectId()))
			{
				why = "the core refused it";
			}
			else if (roundLimit)
			{
				why = "round limit 15";
			}
			else if (sc <= worn[slot])
			{
				why = "score " + sc + " not above the worn " + worn[slot];
			}
			else
			{
				why = "not chosen by the round (AiOutfitFit.upgrade)";
			}
			lines.add("jewel " + item.getTemplate().getName() + "(" + item.getId() + ") in the bag better than worn " + (on == null ? "nothing" : on.getTemplate().getName() + "(" + on.getId() + ")") + " not put on: " + why);
		}
		final String now = lines.isEmpty() ? null : String.join("|", lines);
		final String before = now == null ? JEWEL_LOGGED.remove(player.getName()) : JEWEL_LOGGED.put(player.getName(), now);
		if ((now != null) && !now.equals(before))
		{
			for (String line : lines)
			{
				dbg(player, "EQUIP", line);
			}
		}
	}

	/** Core 08.12: puts on every missing part of the target set (one call) and takes off the pieces no rule allows. @return items changed */
	private static int dressSet(Player player, AiOutfitFit.Target t)
	{
		int put = 0;
		int off = 0;
		final List<String> slots = List.of(AiBrain.SLOTS);
		for (Map.Entry<String, Integer> e : AiOutfitFit.changes(t, wornArmor(player)).entrySet())
		{
			final int index = slots.indexOf(e.getKey());
			if (index < 1)
			{
				continue;
			}
			if (e.getValue() == 0)
			{
				final Item worn = player.getInventory().getPaperdollItem(PAPERDOLL[index]);
				if (!mayChange(player, worn))
				{
					continue; // ADR-0055: the hands of a cursed weapon holder stay as they are.
				}
				player.getInventory().unEquipItemInSlot(PAPERDOLL[index]);
				off++;
				if ((worn != null) && dbg(player))
				{
					dbg(player, "EQUIP", "takes off " + worn.getTemplate().getName() + "(" + worn.getId() + ") - another armor type than " + t.type());
				}
				continue;
			}
			Item part = null;
			for (Item item : player.getInventory().getItems())
			{
				if (!item.isEquipped() && (item.getId() == e.getValue()) && ((part == null) || (item.getEnchantLevel() > part.getEnchantLevel())))
				{
					part = item;
				}
			}
			if ((part != null) && mayChange(player, part)) // ADR-0055: a set's shield waits while the bot holds a cursed weapon.
			{
				player.useEquippableItem(part, true);
				put += part.isEquipped() ? 1 : 0;
			}
		}
		if ((put > 0) && dbg(player))
		{
			final AiOutfitFit.SetDef set = AiOutfit.sets().get(t.setId());
			dbg(player, "EQUIP", "set " + (set == null ? Integer.toString(t.setId()) : set.name()) + " complete - puts on " + put + " parts");
		}
		return put + off;
	}
	
	/**
	 * Core 06.11b: NPCs of a clan hall (its manager, doormen, anything inside a ClanHallZone) are for the hall's clan only, behind
	 * closed doors. 06.11: the warehouse search found "Black" (35384) and "Horner" (35400), clan hall managers in Gludio / Gludin -
	 * 7 bots walked into the closed doors and stood there up to 85 minutes.
	 */
	static boolean isPrivateNpc(Npc npc)
	{
		return (npc instanceof org.l2jmobius.gameserver.entity.actor.instance.ClanHallManager) || (npc instanceof org.l2jmobius.gameserver.entity.actor.instance.ClanHallDoorman) || (org.l2jmobius.gameserver.managers.ZoneManager.getInstance().getZone(npc, org.l2jmobius.gameserver.entity.zone.type.ClanHallZone.class) != null);
	}

	/** NPCs within range matching the filter, nearest first, at most {@code limit} (same world scan as {@link #findNpc}). */
	public static List<Npc> findNpcs(Player player, int range, Predicate<Npc> filter, int limit)
	{
		final List<Npc> found = new ArrayList<>();
		for (WorldObject o : World.getVisibleObjects())
		{
			if ((o instanceof Npc npc) && (npc.getInstanceId() == player.getInstanceId()) && npc.isSpawned() && (player.calculateDistance2D(npc) <= range) && !isPrivateNpc(npc) && filter.test(npc))
			{
				found.add(npc);
			}
		}
		found.sort((a, b) -> Double.compare(player.calculateDistance2D(a), player.calculateDistance2D(b)));
		return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
	}
	
	/**
	 * Nearest NPC within range matching the filter (merchants, GM shop, crafters, gatekeepers). The core's visible-object search
	 * covers only the 3x3 world regions around the bot (~2000-4000 units), so a miss falls back to a scan of all world objects.
	 */
	public static Npc findNpc(Player player, int range, Predicate<Npc> filter)
	{
		final Npc near = World.getNearestVisibleObjectInRange(player, Npc.class, range, n -> !isPrivateNpc(n) && filter.test(n));
		if (near != null)
		{
			return near;
		}
		// ADR-0054: the miss is looked up in the cells around the bot (npcIndex) - the scan of every object of the world for every
		// search was 14-23 % of the game server's CPU (AiTrip.cheapestMerchant asks once per seller of an item, most of them in other
		// towns). The checks are the same and live (instance, spawned, distance); the cheap filter goes before the zone lookup of
		// isPrivateNpc - both are pure, the answer is the same.
		Npc best = null;
		double bestDistance = range;
		NPC_SEARCHES.increment();
		final Map<Long, Npc[]> cells = npcIndex().cells();
		final int reach = Math.max(0, range) + NPC_DRIFT;
		final int x = player.getX();
		final int y = player.getY();
		final int toX = npcCellOf(x + reach);
		final int toY = npcCellOf(y + reach);
		for (int cx = npcCellOf(x - reach); cx <= toX; cx++)
		{
			for (int cy = npcCellOf(y - reach); cy <= toY; cy++)
			{
				final Npc[] cell = cells.get(npcCell(cx, cy));
				if (cell == null)
				{
					continue;
				}
				for (Npc npc : cell)
				{
					if ((npc.getInstanceId() == player.getInstanceId()) && npc.isSpawned())
					{
						final double d = player.calculateDistance2D(npc);
						if ((d <= bestDistance) && filter.test(npc) && !isPrivateNpc(npc))
						{
							bestDistance = d;
							best = npc;
						}
					}
				}
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- ADR-0054: the NPCs of the world by place

	/** The NPCs are kept in square cells of 4096 units (the side of a cell = 1 shl this). */
	static final int NPC_CELL_SHIFT = 12;
	/** The index is rebuilt at most this often: an NPC that appeared far from the bot is found this much later at most. */
	static final long NPC_INDEX_MS = 3000;
	/** A monster may have walked this far from the cell it was counted in (two rebuilds apart) - the search looks this much wider. */
	static final int NPC_DRIFT = 2048;

	private record NpcIndex(long at, Map<Long, Npc[]> cells)
	{
	}

	private static volatile NpcIndex _npcIndex = new NpcIndex(0, Map.of());
	private static final java.util.concurrent.locks.ReentrantLock NPC_INDEX_LOCK = new java.util.concurrent.locks.ReentrantLock();

	/** ADR-0054: searches answered by the index / rebuilds of the index, since the start (the PERF line of the debug log). */
	private static final java.util.concurrent.atomic.LongAdder NPC_SEARCHES = new java.util.concurrent.atomic.LongAdder();
	private static final java.util.concurrent.atomic.LongAdder NPC_REBUILDS = new java.util.concurrent.atomic.LongAdder();

	/** ADR-0054: "NPC index: N searches, M rebuilds (K cells)" for the PERF line of the debug log. */
	static String npcIndexStats()
	{
		return "NPC index: " + NPC_SEARCHES.sum() + " searches, " + NPC_REBUILDS.sum() + " rebuilds (" + _npcIndex.cells().size() + " cells)";
	}

	/** The number of the cell a coordinate falls in (floor: the negative ones too). */
	static int npcCellOf(int coordinate)
	{
		return coordinate >> NPC_CELL_SHIFT;
	}

	/** Key of the cell (cx, cy) - cell numbers, not coordinates. */
	static long npcCell(int cx, int cy)
	{
		return (((long) cx) << 32) | (cy & 0xffffffffL);
	}

	/**
	 * The spawned NPCs of the world by cell, one pass over the world at most every {@value #NPC_INDEX_MS} ms (it was one pass per
	 * search). While one thread rebuilds it the others use the previous one; only the very first one is waited for.
	 */
	private static NpcIndex npcIndex()
	{
		NpcIndex index = _npcIndex;
		final long now = System.currentTimeMillis();
		if ((index.at() != 0) && (((now - index.at()) < NPC_INDEX_MS) || !NPC_INDEX_LOCK.tryLock()))
		{
			return index;
		}
		if (index.at() == 0)
		{
			NPC_INDEX_LOCK.lock();
		}
		try
		{
			index = _npcIndex;
			if ((index.at() != 0) && ((System.currentTimeMillis() - index.at()) < NPC_INDEX_MS))
			{
				return index; // Another thread has just rebuilt it.
			}
			final Map<Long, List<Npc>> lists = new HashMap<>();
			for (WorldObject o : World.getVisibleObjects())
			{
				if ((o instanceof Npc npc) && npc.isSpawned())
				{
					lists.computeIfAbsent(npcCell(npcCellOf(npc.getX()), npcCellOf(npc.getY())), k -> new ArrayList<>()).add(npc);
				}
			}
			final Map<Long, Npc[]> cells = new HashMap<>(lists.size() * 2);
			for (Map.Entry<Long, List<Npc>> e : lists.entrySet())
			{
				cells.put(e.getKey(), e.getValue().toArray(new Npc[0]));
			}
			NPC_REBUILDS.increment();
			index = new NpcIndex(Math.max(1, System.currentTimeMillis()), cells);
			_npcIndex = index;
			return index;
		}
		finally
		{
			NPC_INDEX_LOCK.unlock();
		}
	}
}
