/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11 (user 19.11): a dead bot waits for a resurrection, the allies resurrect it (skill or scroll), resurrection scrolls and
 * free shots before a siege / a raid (clanmates chip in for the poor one).
 * Body file (CLAUDE.md 2.3): core calls allowed - skills, items, resurrection.
 */
package org.l2jmobius.gameserver.aibots;

import static org.l2jmobius.gameserver.aibots.AiTactics.moveTo;
import static org.l2jmobius.gameserver.aibots.AiTactics.role;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * Resurrection and preparation (ARCHITECTURE 18zf): {@link #awaitRes} / {@link #stillWaiting} for AiBot's death, {@link #resTick} for
 * AiCombat.support, {@link #prep} for AiSiege / AiRaid. Core 27.11f (ARCHITECTURE 18zq): the mana potions before a real siege
 * ({@link #siegeMana}) and the one-time gift of {@value AiBrain#MANA_GIFT} to every bot ({@link #manaGiftInit}, {@code data\aibots\mana_gift.json}).
 */
final class AiRevive
{
	private static final Logger LOGGER = Logger.getLogger(AiRevive.class.getName());
	static final long RES_WAIT_MS = 3 * 60_000L;
	static final int RES_SCROLL = 737;
	static final int BLESSED_RES_SCROLL = 3936;
	/** Dead bots that wait for a resurrection: name -> since. */
	private static final Map<String, Long> WAITING = new ConcurrentHashMap<>();

	private AiRevive()
	{
	}

	// ---------------------------------------------------------------- resurrection

	/** Can someone near resurrect this dead bot: a party / clan member alive within 1500 with Resurrection or a scroll. */
	private static boolean reviverNear(Player dead)
	{
		for (Player p : World.getVisibleObjectsInRange(dead, Player.class, 1500))
		{
			if (p.isDead() || !((dead.isInParty() && (p.getParty() == dead.getParty())) || ((dead.getClanId() > 0) && (p.getClanId() == dead.getClanId()))))
			{
				continue;
			}
			if ((p.getInventory().getItemByItemId(RES_SCROLL) != null) || (p.getInventory().getItemByItemId(BLESSED_RES_SCROLL) != null))
			{
				return true;
			}
			for (Skill s : p.getAllSkills())
			{
				if (s.isActive() && s.hasEffectType(EffectType.RESURRECTION))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * User 19.11: "a healer focused and killed lies and waits for the allies' resurrection" - a dead bot with a reviver near waits.
	 * @return {@code true} if it waits (AiBot does not send it to town now)
	 */
	static boolean awaitRes(AiBot bot, Player dead)
	{
		if ((dead == null) || dead.isInsideZone(ZoneId.PEACE) || dead.isInOlympiadMode())
		{
			return false;
		}
		if (AiRaid.busy(bot) || AiSiege.busy(bot) || reviverNear(dead))
		{
			WAITING.put(bot.getName(), System.currentTimeMillis());
			return true;
		}
		return false;
	}

	/** Still waiting: dead, waited less than {@value #RES_WAIT_MS} ms, a reviver still near (or a raid / siege). */
	static boolean stillWaiting(AiBot bot, Player dead)
	{
		final Long since = WAITING.get(bot.getName());
		if ((since == null) || (dead == null) || !dead.isDead())
		{
			WAITING.remove(bot.getName());
			return false;
		}
		if (((System.currentTimeMillis() - since) > RES_WAIT_MS) || !(AiRaid.busy(bot) || AiSiege.busy(bot) || reviverNear(dead)))
		{
			WAITING.remove(bot.getName());
			return false;
		}
		return true;
	}

	static boolean waiting(String name)
	{
		return WAITING.containsKey(name);
	}

	/**
	 * Resurrect a dead party / clan member near (AiCombat.support, every second): no enemy on the bot within 600, the skill (Resurrection,
	 * Mass Resurrection) or a scroll (Blessed first). The healer of a fight resurrects first, the others only out of a fight.
	 * @return {@code true} if it started one
	 */
	static boolean resTick(AiBot bot, Player me, boolean fighting)
	{
		if ((me == null) || me.isDead() || me.isCastingNow() || (fighting && (role(me) != AiTactics.Role.HEALER)))
		{
			return false;
		}
		for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 600))
		{
			if (AiBot.onMe(m, me))
			{
				return false;
			}
		}
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if ((p != me) && AiBot.onMe(p, me))
			{
				return false;
			}
		}
		for (Player dead : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if (!dead.isDead() || dead.isReviveRequested() || !((me.isInParty() && (dead.getParty() == me.getParty())) || ((me.getClanId() > 0) && (dead.getClanId() == me.getClanId()))))
			{
				continue;
			}
			if (AiBotManager.getInstance().isBot(dead) && !waiting(dead.getName()))
			{
				continue; // It went to town already.
			}
			for (Skill s : me.getAllSkills())
			{
				if (s.isActive() && !me.isSkillDisabled(s) && s.hasEffectType(EffectType.RESURRECTION) && (s.getTargetType() == TargetType.PC_BODY) && ((s.getMpConsume() + s.getMpInitialConsume()) <= me.getCurrentMp()))
				{
					me.setTarget(dead);
					me.useMagic(s, true, false);
					bot.event("res", "воскрешает " + dead.getName() + " (" + s.getName() + ")");
					return true;
				}
			}
			Item scroll = me.getInventory().getItemByItemId(BLESSED_RES_SCROLL);
			if (scroll == null)
			{
				scroll = me.getInventory().getItemByItemId(RES_SCROLL);
			}
			if ((scroll != null) && (me.calculateDistance2D(dead) <= 400))
			{
				final IItemHandler h = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
				if (h != null)
				{
					me.setTarget(dead);
					h.onItemUse(me, scroll, false);
					bot.event("res", "воскрешает " + dead.getName() + " свитком");
					return true;
				}
			}
			if ((scroll != null) && (me.calculateDistance2D(dead) > 400))
			{
				return moveTo(me, new Location(dead.getX(), dead.getY(), dead.getZ()));
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- before a siege / a raid

	/** Resurrection scrolls carried before a siege / raid (user 19.11: "at least 20-30 each"); everyday carry is AiBrain's 5. */
	static final int RES_BEFORE = 25;
	static final int RES_MIN = 20;
	private static final Map<String, AiErrand> PREP = new ConcurrentHashMap<>();
	private static final Map<String, Long> PREP_DONE = new ConcurrentHashMap<>();
	private static final long PREP_AGAIN_MS = 30 * 60_000L;

	private static int resScrolls(Player me)
	{
		return me.getInventory().getInventoryItemCount(RES_SCROLL, -1) + me.getInventory().getInventoryItemCount(BLESSED_RES_SCROLL, -1);
	}

	/**
	 * User 19.11: before a siege or a raid every bot has {@value #RES_MIN}-{@value #RES_BEFORE} resurrection scrolls - bought on an
	 * errand; a bot without the money gets scrolls (or the adena for them) from a clanmate who has plenty; the shots are topped up to
	 * {@value AiBrain#SHOT_STOCK} free in the GM shop when the bot is in a town (the errand ends at a town's grocer).
	 * @return {@code true} while busy
	 */
	static boolean prep(AiBot bot, Player me, String why)
	{
		final String k = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final Long done = PREP_DONE.get(k);
		if ((done != null) && ((now - done) < PREP_AGAIN_MS) && !PREP.containsKey(k))
		{
			return false;
		}
		AiErrand e = PREP.get(k);
		if (e == null)
		{
			int have = resScrolls(me);
			if (have < RES_MIN)
			{
				chipIn(bot, me, RES_BEFORE - have);
				have = resScrolls(me);
			}
			if (have < RES_MIN)
			{
				e = new AiErrand(bot, AiErrand.Kind.BUY, RES_SCROLL, RES_BEFORE - have, "");
				PREP.put(k, e);
				bot.event("prep", "перед " + why + " покупает свитки воскрешения: есть " + have + ", нужно " + RES_BEFORE);
			}
		}
		if (e != null)
		{
			if (e.tick() == AiErrand.Status.RUNNING)
			{
				return true;
			}
			PREP.remove(k);
		}
		topUpShots(bot, me, why);
		PREP_DONE.put(k, now);
		return false;
	}

	/** Core 27.11e (user quiz 27.11 12:11: "50 Blessed, free, any siege"). */
	static final int SIEGE_SCROLLS = 50;

	/**
	 * Core 27.11e: a bot on a siege duty (test or real) has {@value #SIEGE_SCROLLS} Blessed Scrolls of Resurrection (3 s, the exp back) -
	 * free, topped up when the duty comes. @return how many it got
	 */
	static int siegeScrolls(AiBot bot, Player me)
	{
		final long have = me.getInventory().getInventoryItemCount(BLESSED_RES_SCROLL, -1);
		if (have >= SIEGE_SCROLLS)
		{
			return 0;
		}
		final int n = (int) (SIEGE_SCROLLS - have);
		if (!AiBag.roomFor(me, BLESSED_RES_SCROLL, n, 0, "siege scrolls"))
		{
			return 0; // Core 01.12c: no bag slot - the next siege duty tops them up.
		}
		me.addItem(org.l2jmobius.gameserver.entity.item.enums.ItemProcessType.BUY, BLESSED_RES_SCROLL, n, null, false);
		bot.event("prep", "на осаду взял" + bot.getPersona().g("", "а") + " благословенные свитки воскрешения: +" + n + " (бесплатно, до " + SIEGE_SCROLLS + ")");
		return n;
	}

	/** A clanmate bot with plenty of scrolls gives some; else a rich one gives the adena for them. */
	private static void chipIn(AiBot bot, Player me, int need)
	{
		if ((me.getClan() == null) || (need <= 0))
		{
			return;
		}
		final int price = Math.max(2400, org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(RES_SCROLL).getReferencePrice());
		if (me.getAdena() >= ((long) price * need * 2))
		{
			return; // It buys them itself.
		}
		for (AiBot b : AiClan.bots(me.getClan()))
		{
			final Player p = b.getPlayer();
			if ((p == null) || (p == me) || p.isDead())
			{
				continue;
			}
			final int spare = resScrolls(p) - RES_BEFORE;
			if (spare >= 5)
			{
				final int n = AiSocial.giveItem(p, me, p.getInventory().getItemByItemId(RES_SCROLL) != null ? RES_SCROLL : BLESSED_RES_SCROLL, Math.min(spare, need));
				if (n > 0)
				{
					bot.event("prep", p.getName() + " из клана дал" + b.getPersona().g("", "а") + " свитки воскрешения: " + n);
					return;
				}
			}
		}
		for (AiBot b : AiClan.bots(me.getClan()))
		{
			final Player p = b.getPlayer();
			final long sum = (long) price * need * 2;
			if ((p != null) && (p != me) && !p.isDead() && (p.getAdena() > (sum * 10)) && (AiSocial.giveItem(p, me, 57, (int) Math.min(Integer.MAX_VALUE, sum)) > 0))
			{
				bot.event("prep", p.getName() + " из клана скинул" + b.getPersona().g("", "а") + " адены на свитки воскрешения: " + sum);
				return;
			}
		}
	}

	/** In a town: the shots up to the full stock, free in the GM shop (Core 15.11 rule C9). */
	private static void topUpShots(AiBot bot, Player me, String why)
	{
		if (!me.isInsideZone(ZoneId.PEACE))
		{
			return;
		}
		final int shot = AiBrain.shotOf(AiSocial.profile(me).mage(), AiSocial.weaponGrade(me));
		final long have = me.getInventory().getInventoryItemCount(shot, -1);
		if ((have < AiBrain.SHOT_STOCK) && AiBag.roomFor(me, shot, (int) (AiBrain.SHOT_STOCK - have), 0, "free shots before " + why)) // Core 01.12c
		{
			me.addItem(org.l2jmobius.gameserver.entity.item.enums.ItemProcessType.BUY, shot, (int) (AiBrain.SHOT_STOCK - have), null, false);
			bot.event("prep", "перед " + why + " пополнил" + bot.getPersona().g("", "а") + " заряды до " + AiBrain.SHOT_STOCK + " (ГМ-шоп, бесплатно)");
		}
	}

	// ---------------------------------------------------------------- Core 27.11f: the mana potions

	/** Adena the bag keeps after the mana potions before a siege (the road back). */
	static final int MANA_KEEP_ADENA = 20_000;
	private static final Map<String, AiErrand> MANA_PREP = new ConcurrentHashMap<>();
	private static final Map<String, Long> MANA_DONE = new ConcurrentHashMap<>();

	/**
	 * Core 27.11f (user quiz 27.11, round 7: "before a siege, not a test one, buy more - mages up to 500, warriors up to 200; if the money
	 * is short, do not spend the bank's reserve - as many as it pays"): a bot on the duty of a real siege tops its mana potions up to
	 * {@link AiBrain#manaSiegeStock} in the GM shop ({@value AiBrain#MANA_PRICE} each), paid from the bag (the warehouse is not touched;
	 * {@value #MANA_KEEP_ADENA} stay for the road); once per siege.
	 * @return {@code true} while it goes for them
	 */
	static boolean siegeMana(AiBot bot, Player me)
	{
		final String k = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final Long done = MANA_DONE.get(k);
		if ((done != null) && ((now - done) < PREP_AGAIN_MS) && !MANA_PREP.containsKey(k))
		{
			return false;
		}
		AiErrand e = MANA_PREP.get(k);
		if (e == null)
		{
			final int target = AiBrain.manaSiegeStock(AiSocial.profile(me));
			final long have = me.getInventory().getInventoryItemCount(AiBrain.MANA_POTION, -1);
			if (have >= target)
			{
				MANA_DONE.put(k, now);
				return false;
			}
			final long cash = Math.max(0, (long) me.getAdena() - AiBuffs.owedBy(me.getName()) - MANA_KEEP_ADENA);
			final int n = (int) Math.min(target - have, cash / AiBrain.MANA_PRICE);
			MANA_DONE.put(k, now);
			if (n <= 0)
			{
				bot.event("prep", "перед осадой банок маны " + have + " из " + target + " - на большее в сумке нет адены (резерв в банке не трогаю)");
				return false;
			}
			e = new AiErrand(bot, AiErrand.Kind.BUY, AiBrain.MANA_POTION, n, "");
			MANA_PREP.put(k, e);
			bot.event("prep", "перед осадой покупает банки маны: есть " + have + ", +" + n + " (до " + target + ", по " + AiBrain.MANA_PRICE + ")" + ((have + n) < target ? " - на остальное адены в сумке нет" : ""));
		}
		if (e.tick() == AiErrand.Status.RUNNING)
		{
			return true;
		}
		MANA_PREP.remove(k);
		MANA_DONE.put(k, now);
		if (e.result() != null)
		{
			bot.event("prep", "банки маны перед осадой: " + e.result());
		}
		return false;
	}

	private static final Path GIFT_FILE = Path.of("data", "aibots", "mana_gift.json");
	private static final Pattern GIFT_LIST = Pattern.compile("\"(pending|given)\"\\s*:\\s*\\[([^\\]]*)\\]");
	private static final Pattern GIFT_NAME = Pattern.compile("\"([^\"]+)\"");
	/** Bots that are to get the gift (the server's bots at the first start after Core 27.11f) and those that got it. */
	private static final Set<String> GIFT_PENDING = ConcurrentHashMap.newKeySet();
	private static final Set<String> GIFT_GIVEN = ConcurrentHashMap.newKeySet();
	private static volatile boolean _giftLoaded;

	/**
	 * Core 27.11f (user 27.11: "give every bot on the server 500 mana potions, once"): at the first start after the build every bot of
	 * the server goes on the list ({@code data\aibots\mana_gift.json}); each gets {@value AiBrain#MANA_GIFT} when it is in the world - at
	 * once, or at its next login. Bots made later are not on the list. Called by AiBotManager.init after the bots are restored.
	 */
	static synchronized void manaGiftInit(Collection<AiBot> bots)
	{
		if (Files.exists(GIFT_FILE))
		{
			loadGift();
		}
		else
		{
			for (AiBot b : bots)
			{
				GIFT_PENDING.add(b.getName().toLowerCase());
			}
		}
		_giftLoaded = true;
		int n = 0;
		for (AiBot b : bots)
		{
			if (b.isSpawned() && manaGiftNow(b, b.getPlayer()))
			{
				n++;
			}
		}
		saveGift();
		if (n > 0)
		{
			LOGGER.info("AiRevive: " + n + " bot(s) got " + AiBrain.MANA_GIFT + " mana potions (one-time gift); waiting for it: " + GIFT_PENDING.size() + ".");
		}
	}

	/** Core 27.11f: a bot of the gift list that comes into the world later (a login after a disconnect, a failed restore). */
	static synchronized void manaGiftSpawned(AiBot bot, Player me)
	{
		if (_giftLoaded && manaGiftNow(bot, me))
		{
			saveGift();
		}
	}

	private static boolean manaGiftNow(AiBot bot, Player me)
	{
		final String k = bot.getName().toLowerCase();
		if ((me == null) || !GIFT_PENDING.contains(k) || GIFT_GIVEN.contains(k))
		{
			return false;
		}
		if (!AiBag.roomFor(me, AiBrain.MANA_POTION, AiBrain.MANA_GIFT, 0, "mana potion gift"))
		{
			return false; // Core 01.12c: no bag slot - the gift stays on the list (next login, the end of a town trip).
		}
		me.addItem(org.l2jmobius.gameserver.entity.item.enums.ItemProcessType.REWARD, AiBrain.MANA_POTION, AiBrain.MANA_GIFT, null, false);
		GIFT_PENDING.remove(k);
		GIFT_GIVEN.add(k);
		bot.event("gift", "получил" + bot.getPersona().g("", "а") + " в подарок " + AiBrain.MANA_GIFT + " банок маны");
		return true;
	}

	private static void loadGift()
	{
		try
		{
			final Matcher m = GIFT_LIST.matcher(Files.readString(GIFT_FILE, StandardCharsets.UTF_8));
			while (m.find())
			{
				final Set<String> into = m.group(1).equals("pending") ? GIFT_PENDING : GIFT_GIVEN;
				final Matcher n = GIFT_NAME.matcher(m.group(2));
				while (n.find())
				{
					into.add(n.group(1).toLowerCase());
				}
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiRevive: cannot read " + GIFT_FILE + ": " + e);
		}
	}

	private static void saveGift()
	{
		try
		{
			Files.createDirectories(GIFT_FILE.getParent());
			Files.writeString(GIFT_FILE, "{\"potions\": " + AiBrain.MANA_GIFT + ", \"pending\": " + quoted(GIFT_PENDING) + ", \"given\": " + quoted(GIFT_GIVEN) + "}", StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiRevive: cannot write " + GIFT_FILE + ": " + e);
		}
	}

	private static String quoted(Set<String> names)
	{
		final List<String> list = new ArrayList<>();
		for (String s : new java.util.TreeSet<>(names))
		{
			list.add("\"" + s + "\"");
		}
		return "[" + String.join(", ", list) + "]";
	}
}
