package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * ADR-0086 harness (owner quiz 19.12, the run of 19.12): the red names and the buff shouts of a new world.
 * <ul>
 * <li>the karma a monster kill takes at life.ini KarmaWashRate - the core's formula on the monsters and the karma table of the real
 * datapack (kb\source\datapack.zip): 2-3 kills of a monster of the player's level wash the first PK off;</li>
 * <li>the karma a death takes at life.ini KarmaDeathLossPercent - the core's quarter and the module's share, death after death;</li>
 * <li>the weapons the core takes off at the first PK: the rule of the KB (AiBrain.pkLimited on the real kb\gear.json) names exactly
 * the items of the datapack with the condition pkCount = 0;</li>
 * <li>the answer to a buff shout nobody can serve (AiBuffsWhy.reason), buyers from level 10;</li>
 * <li>the wiring by the text of the sources.</li>
 * </ul>
 * No game, no database. Run by run.ps1 from a folder with data\aibots\kb (a copy of kb\*.json): args = the project root.
 * The last line: "KARMA BUFFS TEST ALL OK (N)" or "KARMA BUFFS TEST FAILED (...)".
 */
public class KarmaBuffsTest
{
	static int _ok;
	static int _bad;

	static void check(boolean c, String what)
	{
		if (c)
		{
			_ok++;
			System.out.println("  ok   " + what);
		}
		else
		{
			_bad++;
			System.out.println("  FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			final Path root = Path.of(args.length > 0 ? args[0] : ".");
			final Path zip = root.resolve("kb").resolve("source").resolve("datapack.zip");
			final Path src = args.length > 1 ? Path.of(args[1]) : root.resolve("src").resolve("aibots");
			check(Files.isRegularFile(zip), "the datapack archive is there: " + zip);
			deaths();
			rates();
			if (Files.isRegularFile(zip))
			{
				kills(zip);
				weapons(zip);
			}
			buffs();
			wiring(src);
			System.out.println(_bad == 0 ? "KARMA BUFFS TEST ALL OK (" + _ok + ")" : "KARMA BUFFS TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("KARMA BUFFS TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	// ---------------------------------------------------------------- the karma of a death

	/** The core: Player.doDie - below 200 the karma is gone, else a quarter of it. */
	static int coreDeath(int karma)
	{
		return karma < 200 ? 0 : karma - (karma / 4);
	}

	/** Deaths until the karma is 0 at {@code lossPercent} (the core's quarter, then the module's share). */
	static int deathsToWash(int karma, int lossPercent)
	{
		int n = 0;
		while ((karma > 0) && (n < 100))
		{
			karma = AiKarma.afterDeath(coreDeath(karma), lossPercent);
			n++;
		}
		return n;
	}

	static void deaths()
	{
		check(AiKarma.DEATH_LOSS_DEFAULT == 75, "owner quiz 19.12: a death takes 75 % of the karma by default");
		check(AiKarma.CORE_DEATH_LOSS == 25, "the core's own share is a quarter");
		check(AiKarma.afterDeath(540, 75) == 180, "the first PK (720): the core leaves 540, the module 180 - 75 % gone in all");
		check(deathsToWash(720, 75) == 2, "the first PK (720) is gone in two deaths: " + deathsToWash(720, 75));
		check(deathsToWash(2520, 75) == 3, "2 520 of karma (several PKs) - three deaths: " + deathsToWash(2520, 75));
		check(deathsToWash(720, 25) == 6, "as the core (25): six deaths for the first PK: " + deathsToWash(720, 25));
		check(deathsToWash(720, 100) == 1, "100 %: one death");
		check(AiKarma.afterDeath(540, 25) == 540, "25 - the core's result stays");
		check(AiKarma.afterDeath(540, 10) == 540, "below the core's share - the core's result stays (the module never gives karma back)");
		check(AiKarma.afterDeath(0, 75) == 0, "no karma left by the core - nothing to take");
		check(AiKarma.afterDeath(-5, 75) == 0, "never below 0");
		check(AiKarma.afterDeath(9_999_999, 75) == 9_999_999, "the karma of a cursed weapon is not touched");
		check(AiKarma.afterDeath(540, 150) == 0, "above 100 % is 100 %");
		boolean never = true;
		for (int k = 0; k <= 20_000; k += 7)
		{
			for (int loss = 0; loss <= 100; loss += 5)
			{
				final int left = AiKarma.afterDeath(k, loss);
				never &= (left >= 0) && (left <= k);
			}
		}
		check(never, "the module never adds karma at a death (0..20 000, every percent)");
	}

	// ---------------------------------------------------------------- the karma of a monster kill

	/** The core: Formulas.calculateKarmaLost for experience got (finalExp > 0). */
	static int coreKillLoss(double finalExp, float rateKarmaLost, double levelMod)
	{
		return (int) ((Math.abs(finalExp / rateKarmaLost) / levelMod) / 30);
	}

	static void rates()
	{
		check(AiKarma.WASH_RATE_DEFAULT == 60, "owner quiz 19.12: a monster kill washes 60 times the core's karma by default");
		check(AiKarma.washDivisor(5f, 5f, 60) == (5f / 60), "RateXp 5, rate 60 - the core's RateKarmaLost is 5 / 60");
		check(AiKarma.washDivisor(5f, 5f, 1) == 5f, "rate 1 - the core's own value stays");
		check(AiKarma.washDivisor(5f, 2f, 1) == 2f, "rate 1 with the owner's own RateKarmaLost in Rates.ini - it stays");
		check(AiKarma.washDivisor(5f, 5f, 0) == 5f, "rate 0 or less - as the core");
		check(AiKarma.washDivisor(0f, 0f, 60) == 0f, "no rates loaded (a harness) - nothing is written");
		check(AiKarma.washDivisor(1f, 1f, 60) > 0, "never 0: the core divides by it");
	}

	static void kills(Path zip) throws IOException
	{
		final Map<Integer, Double> mods = new HashMap<>();
		final Map<Integer, List<Double>> exp = new TreeMap<>();
		try (ZipFile z = new ZipFile(zip.toFile()))
		{
			final Matcher m = Pattern.compile("level=\"(\\d+)\"\\s+val=\"([\\d.]+)\"").matcher(text(z, "stats/players/karmaLoss.xml"));
			while (m.find())
			{
				mods.put(Integer.parseInt(m.group(1)), Double.parseDouble(m.group(2)));
			}
			final Pattern npc = Pattern.compile("<npc id=\"\\d+\"[^>]*level=\"(\\d+)\"[^>]*type=\"Monster\"[^>]*>(.*?)</npc>", Pattern.DOTALL);
			final Pattern acquire = Pattern.compile("<acquire[^>]*\\bexp=\"([\\d.]+)\"");
			for (ZipEntry e : Collections.list(z.entries()))
			{
				if (!e.getName().matches("stats/npcs/[^/]+\\.xml"))
				{
					continue;
				}
				final Matcher n = npc.matcher(text(z, e.getName()));
				while (n.find())
				{
					final Matcher a = acquire.matcher(n.group(2));
					if (a.find())
					{
						exp.computeIfAbsent(Integer.parseInt(n.group(1)), k -> new ArrayList<>()).add(Double.parseDouble(a.group(1)));
					}
				}
			}
		}
		check(mods.size() >= 80, "the karma table of the datapack is read: " + mods.size() + " levels");
		check(exp.size() >= 60, "the monsters of the datapack are read: " + exp.size() + " levels");
		final StringBuilder line = new StringBuilder();
		boolean few = true;
		boolean many = true;
		boolean rateFree = true;
		for (int level : new int[] {10, 12, 15, 18, 20, 25, 30, 35, 40, 50, 60, 70, 76})
		{
			final List<Double> list = exp.get(level);
			final Double mod = mods.get(level);
			if ((list == null) || (mod == null))
			{
				check(false, "no monsters or no karma modifier of level " + level);
				continue;
			}
			Collections.sort(list);
			final double base = list.get(list.size() / 2);
			final int core = coreKillLoss(base * 5, AiKarma.washDivisor(5f, 5f, 1), mod);
			final int fast = coreKillLoss(base * 5, AiKarma.washDivisor(5f, 5f, AiKarma.WASH_RATE_DEFAULT), mod);
			final int kills = fast <= 0 ? 999 : (int) Math.ceil(720.0 / fast);
			final int coreKills = core <= 0 ? 999 : (int) Math.ceil(720.0 / core);
			line.append(' ').append(level).append(':').append(kills).append('/').append(coreKills);
			few &= (kills >= 1) && (kills <= 3);
			many &= coreKills >= 25;
			// The same at any RateXp: the experience and the divisor grow together.
			rateFree &= (Math.abs(coreKillLoss(base * 1, AiKarma.washDivisor(1f, 1f, 60), mod) - fast) <= 1) && (Math.abs(coreKillLoss(base * 50, AiKarma.washDivisor(50f, 50f, 60), mod) - fast) <= 1);
		}
		System.out.println("  kills of a monster of the player's level for the first PK (720), level:fast/core -" + line);
		check(few, "rate 60: 1-3 kills of a monster of the player's level wash the first PK off at levels 10-76");
		check(many, "as the core (rate 1): 25 kills and more at every level - what the owner saw");
		check(rateFree, "the kills do not depend on RateXp (1, 5, 50)");
	}

	// ---------------------------------------------------------------- the weapons the core takes off at the first PK

	static void weapons(Path zip) throws IOException
	{
		AiData.loadKb();
		final Set<Integer> datapack = new TreeSet<>();
		final Map<Integer, String> names = new HashMap<>();
		try (ZipFile z = new ZipFile(zip.toFile()))
		{
			final Pattern item = Pattern.compile("<item id=\"(\\d+)\"[^>]*name=\"([^\"]*)\"[^>]*>(.*?)</item>", Pattern.DOTALL);
			for (ZipEntry e : Collections.list(z.entries()))
			{
				if (!e.getName().matches("stats/items/[^/]+\\.xml"))
				{
					continue;
				}
				final Matcher m = item.matcher(text(z, e.getName()));
				while (m.find())
				{
					if (m.group(3).contains("pkCount=\"0\""))
					{
						datapack.add(Integer.parseInt(m.group(1)));
						names.put(Integer.parseInt(m.group(1)), m.group(2));
					}
				}
			}
		}
		check(datapack.size() == 16, "the datapack: 16 items with the condition pkCount = 0 (" + datapack.size() + ")");
		final Set<Integer> kb = new TreeSet<>();
		for (AiData.Gear g : AiData.getAllGear())
		{
			if (AiBrain.pkLimited(g))
			{
				kb.add(g.id());
			}
		}
		check(kb.equals(datapack), "AiBrain.pkLimited on kb\\gear.json names exactly the items of the datapack: " + kb + " / " + datapack);
		boolean named = !datapack.isEmpty();
		for (int id : datapack)
		{
			final String n = names.get(id);
			named &= (n != null) && (n.startsWith("Apprentice Adventurer's") || n.startsWith("Traveler's"));
		}
		check(named, "they are the two coupon sets: Apprentice Adventurer's and Traveler's");
		check(!AiBrain.pkLimited(null), "no gear - not limited");
		int shadow = 0;
		int armor = 0;
		for (AiData.Gear g : AiData.getAllGear())
		{
			if ((g.coupon() > 0) && (g.temp() > 0) && AiBrain.pkLimited(g))
			{
				shadow++;
			}
			if ((g.coupon() > 0) && !"weapon".equals(g.slot()) && AiBrain.pkLimited(g))
			{
				armor++;
			}
		}
		check((shadow == 0) && (armor == 0), "a Shadow weapon (it expires) and coupon armour are not PK-limited");
	}

	// ---------------------------------------------------------------- the buff shout nobody can serve

	static void buffs()
	{
		check(AiBuffs.MIN_LEVEL == 20, "the sellers and the deals between bots - from level 20, as before");
		check(AiBuffs.BUYER_MIN_LEVEL == 10, "owner quiz 19.12: a bot buys the buffs of a live player from level 10");
		check(AiBuffsWhy.BUYER_RANGE == 60_000, "a buyer is within 60 000 of the town of the shout (as before)");
		// The player asked for buffs (the bots would sell).
		final String young = AiBuffsWhy.reason(true, 0, 0, 0, 14);
		check(young.contains("14") && young.contains("20"), "no buffer of 20+ yet: the answer names the level of the oldest and the level of selling: " + young);
		check(AiBuffsWhy.reason(true, 0, 0, 0, 0).contains("бафферов в мире пока нет"), "no buffer at all - said so");
		check(AiBuffsWhy.reason(true, 3, 3, 0, 0).contains("заняты"), "every buffer busy - said so");
		check(AiBuffsWhy.reason(true, 3, 4, 0, 0).contains("заняты"), "more busy than able (a count taken in between) - still busy");
		check(!AiBuffsWhy.reason(true, 3, 1, 0, 0).contains("заняты") && AiBuffsWhy.reason(true, 3, 1, 0, 0).contains("набор"), "free buffers that have no set for him or no road - said so");
		// The player offered his buffs (the bots would buy).
		check(AiBuffsWhy.reason(false, 0, 0, 0, 0).contains("с 10 уровня"), "no buyer of 10+ around his town - the answer names the level");
		check(AiBuffsWhy.reason(false, 5, 0, 5, 0).contains("нет адены") && AiBuffsWhy.reason(false, 5, 0, 5, 0).contains("5000"), "nobody has the money - the answer names the 5 000");
		check(AiBuffsWhy.reason(false, 5, 2, 3, 0).contains("заняты"), "the ones with money are all busy - said so");
		check(AiBuffsWhy.reason(false, 5, 0, 3, 0).contains("не нужны"), "free ones with money - they do not need his buffs now");
		for (boolean sell : new boolean[] {true, false})
		{
			for (int able = 0; able < 4; able++)
			{
				for (int busy = 0; busy < 4; busy++)
				{
					for (int poor = 0; poor < 4; poor++)
					{
						final String text = AiBuffsWhy.reason(sell, able, busy, poor, 12);
						if ((text == null) || text.isBlank() || (text.length() > 160) || text.contains("\n"))
						{
							check(false, "the answer is one chat line: " + sell + " " + able + " " + busy + " " + poor + " -> " + text);
						}
					}
				}
			}
		}
		check(true, "every answer is one chat line of at most 160 signs");
		// One answer in a minute and a half.
		check(AiBuffsWhy.REPLY_MS == 90_000, "one answer to a player in 90 s");
		check(AiBuffsWhy.due(0, 1_000_000), "never answered - due");
		check(!AiBuffsWhy.due(1_000_000, 1_000_000 + 89_999), "89 s after an answer - not yet");
		check(AiBuffsWhy.due(1_000_000, 1_000_000 + 90_000), "90 s after an answer - due again");
	}

	// ---------------------------------------------------------------- the wiring by the text of the sources

	static void wiring(Path src) throws IOException
	{
		final String buffs = flat(read(src.resolve("AiBuffs.java")));
		check(buffs.contains("(o.getLevel() < (sell ? MIN_LEVEL : BUYER_MIN_LEVEL))"), "AiBuffs.offerBots: sellers from MIN_LEVEL, buyers from BUYER_MIN_LEVEL");
		check(buffs.contains("AiBuffsWhy.explain(player, townIndex, playerBuys)") && buffs.contains("if (offered.isEmpty())"), "AiBuffs.answerMarket: nobody offered - one bot says why");
		check(buffs.contains("boolean freeToBuy(Player p) { return (_playerDeal == null) && free(p); }"), "AiBuffs.freeToBuy: no deal with another player, free as in a bot-bot deal");
		final String why = read(src.resolve("AiBuffsWhy.java"));
		final Matcher imports = Pattern.compile("(?m)^import org\\.l2jmobius\\.(\\S+);").matcher(why);
		final List<String> core = new ArrayList<>();
		while (imports.find())
		{
			core.add(imports.group(1));
		}
		check(core.equals(List.of("gameserver.entity.actor.Player")), "AiBuffsWhy: logic - the only core class is Player (getters): " + core);
		check(flat(why).contains("AiCraftLab.isLab(o.getName()) || AiQuestLab.is(o.getName())"), "AiBuffsWhy: a laboratory bot neither counts nor answers");
		check(flat(why).contains("SAID.put(key, now);") && flat(why).contains("AiSocial.whisper(me, player, text);"), "AiBuffsWhy: the answer is a private line, remembered for the pause");

		final String social = flat(read(src.resolve("AiSocial.java")));
		check(social.contains("final int pkSpare = pkSpare(player, profile);") && social.contains("better |= item.getObjectId() == pkSpare;"), "AiSocial.sortBag: the spare under a PK-limited weapon is kept (not sold, stored or listed)");
		check(social.contains("if ((worn == null) || !AiBrain.pkLimited(AiData.getGear(worn.getId()))) { return 0; }"), "AiSocial.pkSpare: only under a PK-limited weapon in the hands");
		check(social.contains("(g.coupon() > 0) || !countsAsGear(player, item)"), "AiSocial.pkSpare: the spare is no coupon weapon and can be worn (the one rule countsAsGear)");
		final String bot = flat(read(src.resolve("AiBot.java")));
		check(bot.contains("if (p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND) == null) { equipBestNow(); }"), "AiBot.karmaClock: bare hands at the moment the name turns red - the spare goes on at once");

		final String manager = flat(read(src.resolve("AiBotManager.java")));
		check(manager.contains("AiPkDrop.karmaAtDeath(target.asPlayer());"), "AiBotManager.onCreatureDeath: the karma of a death goes to AiPkDrop.karmaAtDeath");
		final String drop = flat(read(src.resolve("AiPkDrop.java")));
		check(drop.contains("RatesConfig.RATE_KARMA_LOST = value;") && drop.contains("AiKarma.washDivisor(RatesConfig.RATE_XP, _coreKarmaRate, rate)"), "AiPkDrop.plugKarmaWash: the core's RateKarmaLost follows RateXp and life.ini KarmaWashRate");
		check(drop.contains("_coreKarmaRate = RatesConfig.RATE_KARMA_LOST;"), "AiPkDrop.plugKarmaWash: the core's own value is remembered once (rate 1 puts it back)");
		final int at = drop.indexOf("static void karmaAtDeath(Player player)");
		check((at > 0) && (count(drop.substring(at, Math.min(drop.length(), at + 1600)), "player.isCursedWeaponEquipped()") == 2) && drop.substring(at, Math.min(drop.length(), at + 1600)).contains("AiKarma.afterDeath(was, loss)"), "AiPkDrop.karmaAtDeath: never the holder of a cursed weapon (checked at the death and at the delayed step)");
		final String life = flat(read(src.resolve("AiLife.java")));
		check(life.contains("\"KarmaWashRate = 60\"") && life.contains("\"KarmaDeathLossPercent = 75\""), "AiLife.DEFAULT_CONFIG: the two keys with the defaults of the quiz");
		check(life.contains("case \"karmawashrate\" -> _karmaWashRate = Math.max(1, Math.min(1000,") && life.contains("case \"karmadeathlosspercent\" -> _karmaDeathLoss = Math.max(AiKarma.CORE_DEATH_LOSS, Math.min(100,"), "AiLife.readConfig: KarmaWashRate 1..1000, KarmaDeathLossPercent 25..100");
		check(life.contains("AiPkDrop.plugKarmaWash(_karmaWashRate);"), "AiLife: the rate goes to the core after every read of life.ini");
	}

	// ---------------------------------------------------------------- helpers

	static String text(ZipFile z, String name) throws IOException
	{
		final ZipEntry e = z.getEntry(name);
		if (e == null)
		{
			throw new IOException("no " + name + " in the datapack archive");
		}
		try (InputStream in = z.getInputStream(e))
		{
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** A source as text with "\n" line ends whatever the file has. */
	static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** Every run of whitespace as one space. */
	static String flat(String text)
	{
		return text.replaceAll("\\s+", " ");
	}

	static int count(String text, String what)
	{
		int n = 0;
		for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length()))
		{
			n++;
		}
		return n;
	}
}
