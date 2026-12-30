/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 26.11b (user quiz 26.11: "how do we debug the craft quickly - B, A, S by level, trading the surplus; a server hour and every check is
 * ready"): the craft lab - one test bot of every 2nd profession just below a grade threshold, faster drops for them only (the core's Premium
 * status, setup\14_craftlab_rates), a checklist that ticks itself, the priority journal of every bot, a report.
 * Body (test only): core calls allowed - the characters, their level, class, starting gear and adena, the Premium status, the lab clan.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.custom.PremiumSystemConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.mechanics.script.QuestState;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * The craft lab ({@code //aibot craftlab start | status | report | level <bot> <lv> | end confirm}, Alt+B -> Lab; ARCHITECTURE 18zk):
 * <ol>
 * <li><b>Bots</b>: one of each of the 31 2nd professions ({@link AiCareer#ROSTER}), round robin over Lv 51 / 60 / 69 / 75 - one level
 * below the thresholds B (52), A (61), the S stock (70) and S (76): in 1-2 hours each crosses its own. Names {@code Lb<level><class>}.</li>
 * <li><b>Start</b> (user: "no hand-outs - they get and buy it themselves"): the level, the class, the gear of the plan one grade below
 * (C at 51, B at 60 / 69, A at 75 - every second 75 has only the A weapon and body: it must finish its A set first; the B legs too
 * unless the A body is a full one - 26.11c) and the adena of a living bot of that level. Nothing of a recipe, a part or a material.</li>
 * <li><b>Rates</b> (user: "compressed time"): the Premium status of the core - only these bots (setup\14_craftlab_rates: drop / spoil
 * chance x100, amount x200, adena x50, exp x1); quest items x{@value #QUEST_ITEM_BONUS} (core hook H12); their Market look, bot market
 * retry and clan offers x{@value #SPEED} as often.</li>
 * <li><b>Clan</b>: all in the clan {@value #CLAN_NAME} (level 4, 40 places) - the old gear goes to a clanmate with a discount first.
 * Core 26.11c (user quiz 26.11 "closed and peaceful"): nobody else joins it and its bots join no other ({@link #isLabClan},
 * AiClanCore.join); out of the clans' life - no war, no alliance, no help call, no revenge, no recruiting; they fight back where they
 * stand.</li>
 * <li><b>Checks</b> (tick 60 s): GOAL (the live goal has the grade of the rule), FARM (a recipe / part of the goal got without buying),
 * BUY, CRAFT, WEAR (a crafted piece worn), SELL, CLAN, STEP (a threshold crossed, the goal right after it), STOCK (S stock from 70),
 * QUEST (a recipe / resource quest taken). The journal of every priority change (AiCraft), {@code log\aibots\craftlab.log}, the report
 * {@code log\aibots\craftlab_report.txt} (by the GM, and by itself at 60 and 120 min).</li>
 * <li><b>End</b>: the report, the clan disbanded, the characters deleted with their lots and memory.</li>
 * </ol>
 */
final class AiCraftLab
{
	private static final Logger LOGGER = Logger.getLogger(AiCraftLab.class.getName());
	/** One level below the thresholds: B 52, A 61, the S stock 70 (AiCraft.STOCK_LEVEL), S 76. */
	static final int[] LEVELS =
	{
		51,
		60,
		69,
		75
	};
	private static final int[] THRESHOLDS =
	{
		52,
		61,
		70,
		76
	};
	/** Timers of the lab's bots (Market look, bot market retry, clan offers) run this many times as often. */
	static final int SPEED = 4;
	/** Quest items of the lab's bots (hook H12): x this on top of the server's QuestItemDropAmountMultiplier. */
	static final float QUEST_ITEM_BONUS = 20f;
	static final String CLAN_NAME = "CraftLab";
	private static final int CLAN_LEVEL = 4;
	/** Adena of a living bot of the level (assumption 26.11b, no measurement yet): 51 / 60 / 69 / 75. */
	private static final int[] ADENA =
	{
		1_500_000,
		4_000_000,
		8_000_000,
		15_000_000
	};
	private static final long TICK_MS = 60_000L;
	/** A goal against the rule this many ticks in a row is a FAIL (the trip check renews the goal every 90 s). */
	private static final int GOAL_MISSES = 3;
	/** After a threshold the goal is judged this late (a trip check and a level-up reaction). */
	private static final long STEP_DELAY_MS = 4 * 60_000L;
	private static final int[] CRAFT_QUESTS =
	{
		358,
		617,
		619,
		623,
		627,
		631,
		640,
		647
	};
	private static final String[] CHECKS =
	{
		"GOAL",
		"FARM",
		"BUY",
		"CRAFT",
		"WEAR",
		"SELL",
		"CLAN",
		"STEP",
		"STOCK",
		"QUEST"
	};
	private static final Path FILE = Path.of("data", "aibots", "craftlab.json");
	private static final Path LOG = Path.of("log", "aibots", "craftlab.log");
	private static final Path REPORT = Path.of("log", "aibots", "craftlab_report.txt");
	private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

	/** One lab bot and its checklist. */
	static final class Member
	{
		final String name;
		final int classId;
		final int startLevel;
		final boolean mixed;
		int lastLevel;
		int setGrade = -1;
		int misses;
		int crafted;
		int craftFails;
		int bought;
		int sold;
		int farmed;
		long lastBuyAt;
		long adenaStart = -1;
		final Map<String, String> checks = new LinkedHashMap<>();
		final List<String> timeline = new ArrayList<>();
		final Map<Integer, Long> crossed = new LinkedHashMap<>();
		final Set<Integer> products = new HashSet<>();
		final Map<Integer, Long> counts = new HashMap<>();

		Member(String name, int classId, int startLevel, boolean mixed)
		{
			this.name = name;
			this.classId = classId;
			this.startLevel = startLevel;
			this.mixed = mixed;
			lastLevel = startLevel;
			for (String c : CHECKS)
			{
				checks.put(c, "");
			}
		}
	}

	private static final Map<String, Member> MEMBERS = new ConcurrentHashMap<>();
	private static final ConcurrentLinkedQueue<String> PENDING = new ConcurrentLinkedQueue<>();
	private static volatile long _started;
	private static volatile int _clanId;
	private static volatile ScheduledFuture<?> _task;
	private static volatile boolean _report60;
	private static volatile boolean _report120;

	private AiCraftLab()
	{
	}

	// ---------------------------------------------------------------- the questions other files ask

	/** Core 28.11 (user): the lab's name pattern "Lb<level><Class>" - a lab bot even before the lab's file is loaded after a restart. */
	private static final java.util.regex.Pattern LAB_NAME = java.util.regex.Pattern.compile("Lb[0-9]{1,2}[A-Z][A-Za-z]*");

	/** Core 28.11 (user): a lab bot - by the running lab or by its name. */
	static boolean labSide(String name)
	{
		// ADR-0091 (profile 21.12: 3.5 % of the server's CPU): the pattern only for a name that begins like a lab bot's.
		return (name != null) && (isLab(name) || (name.startsWith("Lb") && LAB_NAME.matcher(name).matches()));
	}

	/**
	 * Core 28.11 (user: "the lab must not break the economy"): the lab has its own Market - its bots trade (lots, barter, clan sales)
	 * only with each other, the main bots and the players never with them.
	 */
	static boolean sameMarket(String a, String b)
	{
		return labSide(a) == labSide(b);
	}

	/**
	 * A bot of the running lab - or of the quest lab (ADR-0059: the same isolation - no clan, no clan duty, no feud, the lab's own Market;
	 * its rates are not the craft lab's: {@link #speed} and {@link #questItemBonus} ask {@link #isCraftLab}).
	 */
	static boolean isLab(String name)
	{
		return isCraftLab(name) || AiQuestLab.is(name) || AiDungeonLab.is(name); // ADR-0143: the dungeon lab's bots are cut off the same way.
	}

	/** A bot of the running craft lab only. */
	static boolean isCraftLab(String name)
	{
		return (name != null) && !MEMBERS.isEmpty() && MEMBERS.containsKey(name.toLowerCase());
	}

	/**
	 * Core 26.11c (user quiz 26.11: "closed and peaceful" - the lab 26.11: the main bot Norus joined CraftLab on a free place, called it
	 * to his fight at Rune, 8 lab bots died and lost a level): the lab's clan. Out of the clans' life (AiClanCore.clans, AiClan.sync):
	 * nobody else joins, no war, no alliance, no help call or revenge; its bots fight back where they stand.
	 */
	static boolean isLabClan(int clanId)
	{
		if (clanId <= 0)
		{
			return false;
		}
		if (_clanId > 0)
		{
			return clanId == _clanId;
		}
		final Clan c = ClanTable.getInstance().getClan(clanId);
		return (c != null) && CLAN_NAME.equalsIgnoreCase(c.getName());
	}

	/** How many times as often the bot's market timers run ({@value #SPEED} in the lab, 1 elsewhere). */
	static int speed(String name)
	{
		return isCraftLab(name) ? SPEED : 1;
	}

	/** Hook H12: the quest item multiplier of this player on top of the server's ({@value #QUEST_ITEM_BONUS} for a lab bot, 1 for all others). */
	static float questItemBonus(Player p)
	{
		return p == null ? 1f : questItemBonus(p.getName());
	}

	/** Hook H12 by name: {@value #QUEST_ITEM_BONUS} only for a craft lab bot - the quest lab's bots get 1 (ADR-0059: quest items as on the server). */
	static float questItemBonus(String name)
	{
		return isCraftLab(name) ? QUEST_ITEM_BONUS : 1f;
	}

	// ---------------------------------------------------------------- the events other files report

	/** AiCraft: the goal of a bot changed (the journal line). */
	static void onPriority(String bot, int level, String line)
	{
		final Member m = member(bot);
		if (m != null)
		{
			event(m, line);
		}
	}

	/** AiTrip: a craft of a piece of gear at a Giran crafter. */
	static void onCraft(String bot, AiData.Recipe r, boolean ok, String message)
	{
		final Member m = member(bot);
		if ((m == null) || (r == null))
		{
			return;
		}
		if (ok)
		{
			m.crafted++;
			m.products.add(r.product());
			for (AiData.Unseal u : AiData.unsealFrom(r.product()))
			{
				m.products.add(u.to());
			}
			m.products.addAll(AiSignsTrade.unsealedFrom(r.product())); // A / S: the Blacksmith of Mammon.
			pass(m, "CRAFT", r.name());
		}
		else
		{
			m.craftFails++;
		}
		event(m, "CRAFT " + r.name() + (ok ? " - success" : " - failed: " + message));
	}

	/** AiBazaar: a Market deal (a lot taken); {@code goods} - what changed hands besides the adena. */
	static void onTrade(String seller, String buyer, String goods, boolean reserved)
	{
		final Member s = member(seller);
		if (s != null)
		{
			s.sold++;
			pass(s, "SELL", goods + " to " + buyer + (reserved ? " (clan lot)" : ""));
			event(s, "SOLD on the Market to " + buyer + ": " + goods);
		}
		final Member b = member(buyer);
		if (b != null)
		{
			b.bought++;
			b.lastBuyAt = System.currentTimeMillis();
			pass(b, "BUY", goods + " from " + seller);
			event(b, "BOUGHT on the Market from " + seller + ": " + goods);
		}
	}

	/** AiTrip: a bot-to-bot sale of goal items (the bot market) is over. */
	static void onBotSale(String seller, String buyer, boolean ok, String why)
	{
		final Member s = member(seller);
		if ((s != null) && ok)
		{
			s.sold++;
			pass(s, "SELL", "bot market to " + buyer);
		}
		final Member b = member(buyer);
		if (b != null)
		{
			if (ok)
			{
				b.bought++;
				b.lastBuyAt = System.currentTimeMillis();
				pass(b, "BUY", "bot market from " + seller);
			}
			event(b, "BOT_MARKET with " + seller + ": " + (ok ? "done" : "failed - " + why));
		}
	}

	/** AiTrip CRAFT_BUY: crystals / gems of the goal from the merchants (the materials come out of the warehouse). */
	static void onCraftBuy(String bot, String what, long cost)
	{
		final Member m = member(bot);
		if (m != null)
		{
			m.lastBuyAt = System.currentTimeMillis();
			pass(m, "BUY", "merchants: " + what);
			event(m, "CRAFT_BUY " + what + " (with the fee " + cost + ")");
		}
	}

	/** AiBazaarBot: an old piece offered to a clanmate with a discount. */
	static void onClanSale(String seller, String buyer, String item, long price, boolean done)
	{
		final Member s = member(seller);
		if (s != null)
		{
			pass(s, "CLAN", item + " -> " + buyer + " for " + price + (done ? " (taken)" : " (reserved 15 min)"));
			event(s, "CLAN offer " + item + " to " + buyer + " for " + price + (done ? " - taken" : " - reserved"));
		}
	}

	// ---------------------------------------------------------------- GM

	/** {@code //aibot craftlab ...} */
	static List<String> command(Player gm, String sub, String rest)
	{
		final List<String> out = new ArrayList<>();
		switch (sub == null ? "status" : sub.toLowerCase())
		{
			case "start" -> out.add(start(gm));
			case "report" -> out.add(report("by the GM"));
			case "end" -> out.addAll(end(rest != null && rest.trim().equalsIgnoreCase("confirm")));
			case "level" ->
			{
				final String[] w = rest == null ? new String[0] : rest.trim().split("\\s+");
				out.add(w.length < 2 ? "Usage: //aibot craftlab level <bot> <level>" : setLevel(w[0], parse(w[1])));
			}
			default -> out.addAll(status());
		}
		return out;
	}

	private static String start(Player gm)
	{
		if (_started > 0)
		{
			return "The craft lab runs since " + time(_started) + " (" + MEMBERS.size() + " bots). //aibot craftlab report | end confirm";
		}
		if (!PremiumSystemConfig.PREMIUM_SYSTEM_ENABLED)
		{
			return "Premium is off: stop the server, run setup\\14_craftlab_rates.bat, start the server, then //aibot craftlab start again.";
		}
		final int[] roster = AiCareer.ROSTER;
		MEMBERS.clear();
		PENDING.clear();
		_started = System.currentTimeMillis();
		_clanId = 0;
		_report60 = false;
		_report120 = false;
		int i = 0;
		for (int cls : roster)
		{
			final int level = LEVELS[i % LEVELS.length];
			final boolean mixed = (level == LEVELS[LEVELS.length - 1]) && (((i / LEVELS.length) % 2) == 1);
			final Member m = new Member(nameFor(level, cls), cls, level, mixed);
			MEMBERS.put(m.name.toLowerCase(), m);
			final long delay = 3_000L * i;
			ThreadPool.schedule(() -> create(m, gm), delay);
			i++;
		}
		save();
		log("START " + MEMBERS.size() + " bots; premium x" + PremiumSystemConfig.PREMIUM_RATE_DROP_CHANCE + " drop chance, x" + PremiumSystemConfig.PREMIUM_RATE_DROP_AMOUNT + " amount, spoil x" + PremiumSystemConfig.PREMIUM_RATE_SPOIL_CHANCE + " / x" + PremiumSystemConfig.PREMIUM_RATE_SPOIL_AMOUNT + ", exp x" + PremiumSystemConfig.PREMIUM_RATE_XP + ", quest items x" + QUEST_ITEM_BONUS);
		schedule();
		return "Craft lab: " + MEMBERS.size() + " bots in Giran, one every 3 s (~" + ((MEMBERS.size() * 3) / 60 + 1) + " min). Premium: drop x" + PremiumSystemConfig.PREMIUM_RATE_DROP_CHANCE + "/" + PremiumSystemConfig.PREMIUM_RATE_DROP_AMOUNT + ", spoil x" + PremiumSystemConfig.PREMIUM_RATE_SPOIL_CHANCE + "/" + PremiumSystemConfig.PREMIUM_RATE_SPOIL_AMOUNT + ", exp x" + PremiumSystemConfig.PREMIUM_RATE_XP + ". Reports at 60 and 120 min; Alt+B -> Lab.";
	}

	/** {@code Lb<level><class>} - at most 16 letters and digits. */
	private static String nameFor(int level, int classId)
	{
		final PlayerClass pc = PlayerClass.getPlayerClass(classId);
		final StringBuilder sb = new StringBuilder();
		for (String part : (pc == null ? "CLASS" : pc.name()).split("_"))
		{
			if (!part.isEmpty())
			{
				sb.append(part.charAt(0)).append(part.substring(1).toLowerCase()); // ELEMENTAL_SUMMONER -> ElementalSummoner
			}
		}
		final String n = "Lb" + level + sb;
		return n.length() > 16 ? n.substring(0, 16) : n;
	}

	/** One lab bot: created, its class, level, skills, the starting gear and adena, Premium, Giran, the lab clan. */
	private static void create(Member m, Player gm)
	{
		try
		{
			final boolean existed = org.l2jmobius.gameserver.data.sql.CharInfoTable.getInstance().getIdByName(m.name) > 0;
			final String result = AiBotManager.getInstance().spawnBot(m.name, AiCareer.baseOf(m.classId), null, m.classId);
			final AiBot bot = AiBotManager.getInstance().getBot(m.name);
			final Player p = bot == null ? null : bot.getPlayer();
			if (p == null)
			{
				event(m, "NOT CREATED: " + result);
				tell(gm, m.name + ": " + result);
				return;
			}
			if (!existed)
			{
				p.setPlayerClass(m.classId);
				p.setBaseClass(m.classId);
				final long need = ExperienceData.getInstance().getExpForLevel(m.startLevel) - p.getExp();
				if (need > 0)
				{
					p.addExpAndSp(need, 0);
				}
				p.giveAvailableSkills(false, true, true);
				p.rewardSkills();
				kit(m, p);
			}
			p.setPremiumStatus(true);
			bot.placeAt(new Location(AiTrip.SQUARE_X + (int) ((Math.random() - 0.5) * 400), AiTrip.SQUARE_Y + (int) ((Math.random() - 0.5) * 400), AiTrip.SQUARE_Z));
			p.storeMe();
			p.broadcastUserInfo();
			bot.equipBestNow();
			joinClan(m, p);
			m.lastLevel = p.getLevel();
			m.adenaStart = AiBazaar.adenaOf(p);
			event(m, (existed ? "EXISTED (kept as is): " : "CREATED ") + p.getPlayerClass() + " Lv " + p.getLevel() + ", kit " + kitWords(m) + ", adena " + m.adenaStart);
			tell(gm, m.name + " Lv " + p.getLevel() + " " + p.getPlayerClass() + (existed ? " (existed)" : ""));
			save();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiCraftLab: cannot create " + m.name, e);
			event(m, "NOT CREATED: " + e.getMessage());
		}
	}

	private static String kitWords(Member m)
	{
		final int g = kitGrade(m.startLevel);
		return m.mixed ? AiCraft.gradeName(g) + " weapon and body, " + AiCraft.gradeName(g - 1) + " the rest" : "the " + AiCraft.gradeName(g) + " set";
	}

	/** The grade of the starting gear: one below the grade the threshold opens (C at 51, B at 60 / 69, A at 75). */
	private static int kitGrade(int level)
	{
		return level < 52 ? 2 : level < 70 ? 3 : 4;
	}

	/** The plan's gear of the kit grade (weapon, set 1, shield, jewels) and the adena of the level. */
	private static void kit(Member m, Player p)
	{
		for (int id : kitItems(AiSocial.profile(p), m.startLevel, m.mixed))
		{
			p.addItem(ItemProcessType.REWARD, id, 1, p, false);
		}
		p.addAdena(ItemProcessType.REWARD, ADENA[Math.max(0, java.util.Arrays.binarySearch(LEVELS, m.startLevel))], p, false);
	}

	/** The starting gear of a lab bot (the harness checks it): the plan of the kit grade; a mixed 75 - the A weapon and body, the rest B. */
	static List<Integer> kitItems(AiBrain.Profile profile, int startLevel, boolean mixed)
	{
		final Member m = new Member("-", 0, startLevel, mixed);
		final int grade = kitGrade(m.startLevel);
		final AiData.GearPlan plan = (profile == null) || profile.role().isEmpty() ? null : AiData.gearPlan(profile.role(), grade);
		final AiData.GearPlan lower = (profile == null) || profile.role().isEmpty() ? null : AiData.gearPlan(profile.role(), grade - 1);
		final List<Integer> items = new ArrayList<>();
		if (plan != null)
		{
			if (!plan.weapons().isEmpty())
			{
				items.add(plan.weapons().get(0));
			}
			for (int id : plan.set1())
			{
				final AiData.Gear g = AiData.getGear(id);
				if ((g != null) && (!m.mixed || g.slot().equals("chest")))
				{
					items.add(id);
				}
			}
			if (m.mixed && (lower != null))
			{
				// Core 26.11c (the lab 26.11: Lb75ShillienElde and Lb75Tyrant got an A Tallum / leather top and no legs at all, bought C legs
				// - the set grade fell to C and the goal to B legs): the lower set's legs too unless the A body is a full one.
				boolean fullBody = false;
				for (int id : plan.set1())
				{
					final AiData.Gear g = AiData.getGear(id);
					fullBody |= (g != null) && g.slot().equals("chest") && g.full();
				}
				for (int id : lower.set1())
				{
					final AiData.Gear g = AiData.getGear(id);
					if ((g != null) && !g.slot().equals("chest") && (!g.slot().equals("legs") || !fullBody))
					{
						items.add(id);
					}
				}
			}
			final AiData.GearPlan shieldPlan = m.mixed ? lower : plan;
			if (profile.shield() && (shieldPlan != null) && !shieldPlan.shields().isEmpty())
			{
				items.add(shieldPlan.shields().get(0));
			}
			final Map<String, Integer> jewelSlots = new HashMap<>();
			for (int id : (m.mixed && (lower != null) ? lower : plan).jewels())
			{
				final AiData.Gear g = AiData.getGear(id);
				if ((g != null) && !jewelSlots.containsKey(g.slot()))
				{
					jewelSlots.put(g.slot(), id);
					items.add(id);
					if (!g.slot().equals("neck"))
					{
						items.add(id); // Two earrings, two rings.
					}
				}
			}
		}
		return items;
	}

	private static void joinClan(Member m, Player p)
	{
		Clan clan = _clanId > 0 ? ClanTable.getInstance().getClan(_clanId) : ClanTable.getInstance().getClanByName(CLAN_NAME);
		if (clan == null)
		{
			clan = AiClanCore.create(p, CLAN_NAME);
			if (clan == null)
			{
				event(m, "CLAN " + CLAN_NAME + " could not be founded");
				return;
			}
			clan.changeLevel(CLAN_LEVEL);
			event(m, "CLAN founded " + CLAN_NAME + " (level " + CLAN_LEVEL + ")");
		}
		_clanId = clan.getId();
		if (p.getClan() == null)
		{
			final String why = AiClanCore.join(clan, p);
			if (why != null)
			{
				event(m, "CLAN join: " + why);
			}
		}
	}

	private static String setLevel(String name, int level)
	{
		final Member m = member(name);
		final AiBot bot = AiBotManager.getInstance().getBot(name);
		final Player p = bot == null ? null : bot.getPlayer();
		if ((m == null) || (p == null) || (level < 1) || (level > 80))
		{
			return "Not a lab bot in the world, or a wrong level: " + name + " " + level;
		}
		final long need = ExperienceData.getInstance().getExpForLevel(level) - p.getExp();
		if (need <= 0)
		{
			return p.getName() + " is Lv " + p.getLevel() + " already (no level down).";
		}
		p.addExpAndSp(need, 0);
		p.giveAvailableSkills(false, true, true);
		event(m, "LEVEL set by the GM: Lv " + p.getLevel());
		return p.getName() + " is Lv " + p.getLevel() + " now.";
	}

	// ---------------------------------------------------------------- the tick

	private static void schedule()
	{
		if (_task != null)
		{
			_task.cancel(false);
		}
		_task = ThreadPool.scheduleAtFixedRate(AiCraftLab::tick, TICK_MS, TICK_MS);
	}

	/** Server start: a lab in craftlab.json goes on (its bots spawn with the active list; the Premium status is set again here). */
	static void init()
	{
		if (!Files.exists(FILE))
		{
			return;
		}
		try
		{
			load(Files.readString(FILE, StandardCharsets.UTF_8));
			if (_started > 0)
			{
				schedule();
				LOGGER.info("AiCraftLab: the craft lab goes on (" + MEMBERS.size() + " bots, since " + time(_started) + ").");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiCraftLab: cannot read " + FILE, e);
		}
	}

	private static void tick()
	{
		try
		{
			final long now = System.currentTimeMillis();
			for (Member m : MEMBERS.values())
			{
				final AiBot bot = AiBotManager.getInstance().getBot(m.name);
				final Player p = bot == null ? null : bot.getPlayer();
				if ((p == null) || !bot.isSpawned())
				{
					continue;
				}
				if (!p.hasPremiumStatus())
				{
					p.setPremiumStatus(true); // A relog or a restart clears it (the core's login listener reads account_premium).
				}
				check(m, bot, p, now);
			}
			final long minutes = (now - _started) / 60_000L;
			if ((minutes >= 60) && !_report60)
			{
				_report60 = true;
				report("60 min");
			}
			if ((minutes >= 120) && !_report120)
			{
				_report120 = true;
				report("120 min");
			}
			save();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiCraftLab: tick", e);
		}
		flush();
	}

	private static void check(Member m, AiBot bot, Player p, long now)
	{
		final AiBrain.Snapshot s = AiSocial.snapshot(p, 0, Set.of());
		final AiBrain.Wish wish = bot.getGoals().getWish();
		final int level = p.getLevel();
		// Thresholds.
		for (int t : THRESHOLDS)
		{
			if ((m.lastLevel < t) && (level >= t))
			{
				m.crossed.put(t, now);
				event(m, "LEVEL " + m.lastLevel + " -> " + level + " (threshold " + t + ")");
			}
		}
		m.lastLevel = level;
		final int setGrade = AiCraft.setGrade(s);
		if (setGrade != m.setGrade)
		{
			if (m.setGrade >= 0)
			{
				event(m, "SET grade " + AiCraft.gradeName(m.setGrade) + " -> " + AiCraft.gradeName(setGrade));
			}
			m.setGrade = setGrade;
		}
		// GOAL: the live goal has the grade of the rule (the set is finished first; never above the level's grade). Core 26.11c: the armor
		// by AiCraft.armorTarget, the weapon by AiCraft.weaponTarget (a bot behind its level skips; the B path goes grade by grade).
		final int armorRule = AiCraft.armorTarget(s, m.name);
		final int weaponRule = AiCraft.weaponTarget(s, m.name);
		final String ruleWords = AiCraft.gradeWords(armorRule, weaponRule) + (AiCraft.throughB(m.name) ? " (B path)" : "");
		final AiData.Gear goal = wish.item() > 0 ? AiData.getGear(wish.item()) : null;
		final int rule = (goal != null) && goal.slot().equals("weapon") ? weaponRule : armorRule;
		if (goal != null)
		{
			if (goal.grade() == rule)
			{
				m.misses = 0;
				if (m.checks.get("GOAL").isEmpty() || m.checks.get("GOAL").startsWith("FAIL"))
				{
					pass(m, "GOAL", goal.name() + " (" + AiCraft.gradeName(rule) + ") at Lv " + level);
				}
			}
			else if (++m.misses >= GOAL_MISSES)
			{
				m.checks.put("GOAL", "FAIL " + time(now) + " goal " + goal.name() + " (" + AiCraft.gradeName(goal.grade()) + "), the rule says " + ruleWords + " at Lv " + level + ", set " + AiCraft.gradeName(setGrade));
			}
		}
		// STEP: some minutes after a threshold the goal follows the rule (70: the S stock begins).
		for (Map.Entry<Integer, Long> e : m.crossed.entrySet())
		{
			if ((e.getValue() > 0) && ((now - e.getValue()) >= STEP_DELAY_MS))
			{
				final int t = e.getKey();
				final boolean ok = t == AiCraft.STOCK_LEVEL ? (!wish.stock().isEmpty() || ((armorRule >= AiCraft.GRADE_S) && (weaponRule >= AiCraft.GRADE_S))) : ((goal == null) || (goal.grade() == rule));
				final String text = "Lv " + t + ": goal " + (goal == null ? "none" : goal.name() + " (" + AiCraft.gradeName(goal.grade()) + ")") + ", rule " + ruleWords + ", set " + AiCraft.gradeName(setGrade) + (t == AiCraft.STOCK_LEVEL ? ", S stock " + wish.stock().size() + " item(s)" : "");
				if (ok)
				{
					pass(m, "STEP", text);
				}
				else
				{
					m.checks.put("STEP", "FAIL " + time(now) + " " + text);
				}
				event(m, "STEP " + (ok ? "ok " : "WRONG ") + text);
				e.setValue(0L);
			}
		}
		// FARM / STOCK: recipes and parts of the goal and of the stock that grew without a purchase this minute.
		final Set<Integer> watched = new HashSet<>(wish.items());
		watched.addAll(wish.stock().keySet());
		final boolean boughtNow = (now - m.lastBuyAt) < (TICK_MS + 10_000L);
		for (int id : watched)
		{
			final AiData.Good good = AiData.getGood(id);
			if ((good == null) || !("part".equals(good.cls()) || "recipe".equals(good.cls())))
			{
				continue;
			}
			final long have = s.have(id);
			final Long before = m.counts.put(id, have);
			if ((before != null) && (have > before))
			{
				final boolean stock = wish.stock().containsKey(id);
				if (!boughtNow)
				{
					m.farmed += (int) (have - before);
					pass(m, "FARM", good.name() + " +" + (have - before));
				}
				if (stock)
				{
					pass(m, "STOCK", good.name() + " +" + (have - before) + (boughtNow ? " (bought)" : " (farmed)"));
				}
				event(m, (boughtNow ? "GOT (bought) " : "GOT (farmed / quest) ") + good.name() + " +" + (have - before) + (stock ? " [S stock]" : ""));
			}
		}
		// QUEST: a recipe / resource quest taken.
		for (int qid : CRAFT_QUESTS)
		{
			final AiQuestPlan.Plan plan = AiQuestPlan.get(qid);
			final QuestState qs = plan == null ? null : p.getQuestState(plan.script());
			if ((qs != null) && (qs.isStarted() || qs.isCompleted()))
			{
				final AiData.CraftQuest cq = AiData.getCraftQuest(qid);
				final long items = cq == null ? 0 : p.getInventory().getInventoryItemCount(cq.collect(), -1);
				final String text = "#" + qid + " " + plan.name() + (qs.isCompleted() ? " done" : " cond " + qs.getCond() + ", items " + items);
				if (!m.checks.get("QUEST").contains("#" + qid) || !m.checks.get("QUEST").contains(text))
				{
					pass(m, "QUEST", text);
				}
				if ((qid == 617) || (qid == 619) || (qid == 623))
				{
					pass(m, "STOCK", "S recipe quest " + text);
				}
			}
		}
		// WEAR: a crafted piece (or its unsealed form) is worn.
		if (m.checks.get("WEAR").isEmpty() && !m.products.isEmpty())
		{
			for (Item it : p.getInventory().getItems())
			{
				if (it.isEquipped() && m.products.contains(it.getId()))
				{
					pass(m, "WEAR", it.getName());
					event(m, "WEARS the crafted " + it.getName());
					break;
				}
			}
		}
	}

	// ---------------------------------------------------------------- the report

	private static List<String> status()
	{
		final List<String> out = new ArrayList<>();
		if (_started == 0)
		{
			out.add("The craft lab is not running. //aibot craftlab start (after setup\\14_craftlab_rates). Alt+B -> Lab.");
			return out;
		}
		out.add("Craft lab since " + time(_started) + " (" + ((System.currentTimeMillis() - _started) / 60_000L) + " min), " + MEMBERS.size() + " bots.");
		for (String c : CHECKS)
		{
			int pass = 0;
			int fail = 0;
			for (Member m : MEMBERS.values())
			{
				final String v = m.checks.get(c);
				pass += v.startsWith("PASS") ? 1 : 0;
				fail += v.startsWith("FAIL") ? 1 : 0;
			}
			out.add(c + ": PASS " + pass + ", FAIL " + fail + ", open " + (MEMBERS.size() - pass - fail));
		}
		out.add("//aibot craftlab report - the whole report in log\\aibots\\craftlab_report.txt");
		return out;
	}

	/** Writes {@code log\aibots\craftlab_report.txt}: the summary, the table of the bots, every bot's checks and journal. */
	static synchronized String report(String why)
	{
		final StringBuilder sb = new StringBuilder();
		final long now = System.currentTimeMillis();
		sb.append("CRAFT LAB REPORT (").append(why).append(") ").append(LocalDateTime.now().format(STAMP)).append("\r\n");
		sb.append("Started ").append(time(_started)).append(", ").append(_started == 0 ? 0 : (now - _started) / 60_000L).append(" min, ").append(MEMBERS.size()).append(" bots. Premium: drop x").append(PremiumSystemConfig.PREMIUM_RATE_DROP_CHANCE).append(" / ").append(PremiumSystemConfig.PREMIUM_RATE_DROP_AMOUNT).append(", spoil x").append(PremiumSystemConfig.PREMIUM_RATE_SPOIL_CHANCE).append(" / ").append(PremiumSystemConfig.PREMIUM_RATE_SPOIL_AMOUNT).append(", exp x").append(PremiumSystemConfig.PREMIUM_RATE_XP).append(", quest items x").append(QUEST_ITEM_BONUS).append("\r\n\r\n");
		sb.append("== Summary (PASS / FAIL / open of ").append(MEMBERS.size()).append(")\r\n");
		for (String line : status().subList(Math.min(1, status().size()), Math.max(1, status().size() - 1)))
		{
			sb.append(line).append("\r\n");
		}
		sb.append("\r\n== Bots\r\n");
		sb.append(String.format("%-16s %-22s %7s %4s %6s %5s %4s %4s %4s %5s %12s  %s%n", "bot", "class", "Lv", "set", "craft", "fails", "buy", "sold", "farm", "pass", "adena", "goal now"));
		final List<Member> list = new ArrayList<>(MEMBERS.values());
		list.sort((a, b) -> (a.startLevel != b.startLevel) ? Integer.compare(a.startLevel, b.startLevel) : a.name.compareTo(b.name));
		for (Member m : list)
		{
			final AiBot bot = AiBotManager.getInstance().getBot(m.name);
			final Player p = bot == null ? null : bot.getPlayer();
			final AiBrain.Wish w = bot == null ? null : bot.getGoals().getWish();
			int pass = 0;
			for (String v : m.checks.values())
			{
				pass += v.startsWith("PASS") ? 1 : 0;
			}
			sb.append(String.format("%-16s %-22s %3d->%-3d %4s %6d %5d %4d %4d %4d %5s %12d  %s%n", m.name, p == null ? "-" : String.valueOf(p.getPlayerClass()), m.startLevel, p == null ? m.lastLevel : p.getLevel(), m.setGrade < 0 ? "-" : AiCraft.gradeName(m.setGrade), m.crafted, m.craftFails, m.bought, m.sold, m.farmed, pass + "/" + CHECKS.length, p == null ? 0 : AiBazaar.adenaOf(p), ((w == null) || w.targets().isEmpty() ? "-" : String.join(", ", w.targets())) + ((w == null) || w.stock().isEmpty() ? "" : " | S stock " + w.stock().size()) + (AiCraft.throughB(m.name) ? " | B path" : "")));
		}
		for (Member m : list)
		{
			sb.append("\r\n== ").append(m.name).append(" (start Lv ").append(m.startLevel).append(", kit ").append(kitWords(m)).append(")\r\n");
			for (Map.Entry<String, String> c : m.checks.entrySet())
			{
				sb.append(String.format("  %-6s %s%n", c.getKey(), c.getValue().isEmpty() ? "-" : c.getValue()));
			}
			for (String t : m.timeline)
			{
				sb.append("    ").append(t).append("\r\n");
			}
		}
		try
		{
			Files.createDirectories(REPORT.getParent());
			Files.writeString(REPORT, sb.toString(), StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiCraftLab: cannot write " + REPORT, e);
			return "Cannot write the report: " + e.getMessage();
		}
		log("REPORT (" + why + ") written");
		flush();
		return "Report (" + why + "): " + REPORT.toAbsolutePath();
	}

	/** {@code end confirm}: the report, the clan disbanded, the lab's characters deleted with their Market lots and memory. */
	private static synchronized List<String> end(boolean confirm)
	{
		final List<String> out = new ArrayList<>();
		if (!confirm)
		{
			out.add("//aibot craftlab end confirm - writes the report, then DELETES the " + MEMBERS.size() + " lab bots (characters, items, lots, memory) and the clan " + CLAN_NAME + ".");
			return out;
		}
		out.add(report("end"));
		if (_task != null)
		{
			_task.cancel(false);
			_task = null;
		}
		if (_clanId > 0)
		{
			ClanTable.getInstance().destroyClan(_clanId);
			out.add("Clan " + CLAN_NAME + " disbanded.");
		}
		final Map<Integer, String> chars = new LinkedHashMap<>();
		for (Member m : MEMBERS.values())
		{
			final int id = org.l2jmobius.gameserver.data.sql.CharInfoTable.getInstance().getIdByName(m.name);
			AiBotManager.getInstance().despawnBot(m.name);
			if (id > 0)
			{
				chars.put(id, m.name);
			}
		}
		int deleted = 0;
		for (Map.Entry<Integer, String> c : chars.entrySet())
		{
			final Player still = World.getPlayer(c.getKey());
			if (still != null)
			{
				org.l2jmobius.gameserver.network.Disconnection.of(still).storeAndDelete();
			}
			try
			{
				org.l2jmobius.gameserver.network.GameClient.deleteCharByObjId(c.getKey());
				deleted++;
			}
			catch (Exception e)
			{
				out.add("Could not delete " + c.getValue() + ": " + e.getMessage());
			}
			try
			{
				Files.deleteIfExists(AiPersona.DIR.resolve(c.getValue().toLowerCase() + ".json"));
			}
			catch (IOException e)
			{
				// The memory file stays - harmless.
			}
		}
		final int lots = AiBazaar.forget(chars.keySet(), chars.values()) + AiBazaar.forgetLab(); // Core 28.11: the lab's Market - all of it.
		out.add("Deleted " + deleted + " of " + chars.size() + " lab bots, " + lots + " Market lot(s) removed.");
		log("END: deleted " + deleted + " bots, " + lots + " lots");
		flush();
		MEMBERS.clear();
		_started = 0;
		_clanId = 0;
		try
		{
			Files.deleteIfExists(FILE);
		}
		catch (IOException e)
		{
			out.add("Cannot delete " + FILE + ": " + e.getMessage());
		}
		return out;
	}

	// ---------------------------------------------------------------- Alt+B -> Lab

	/** The Lab page of the GM panel: the buttons, the checks summary and one row a bot. */
	static void page(Player gm, String rest)
	{
		final String what = rest == null ? "" : rest.trim().toLowerCase();
		String note = "";
		if (what.equals("start"))
		{
			note = start(gm);
		}
		else if (what.equals("report"))
		{
			note = report("by the GM");
		}
		final int w = AiPanel.width(gm);
		final StringBuilder sb = AiPanel.head(w, "Craft lab", null, "craftlab");
		if (!note.isEmpty())
		{
			sb.append("<table width=").append(w).append("><tr><td><font color=00FF00>").append(AiSocial.transliterate(note)).append("</font></td></tr></table>");
		}
		sb.append("<table width=").append(w).append("><tr>");
		sb.append("<td width=110>").append(btn(_started == 0 ? "Start lab" : "Refresh", _started == 0 ? "craftlab start" : "craftlab", 100)).append("</td>");
		sb.append("<td width=110>").append(btn("Report", "craftlab report", 100)).append("</td>");
		sb.append("<td width=").append(w - 220).append("><font color=A0A0A0>").append(_started == 0 ? "Not running. Before: setup 14_craftlab_rates (server stopped)." : "Since " + time(_started) + ", " + ((System.currentTimeMillis() - _started) / 60_000L) + " min. End: //aibot craftlab end confirm").append("</font></td>");
		sb.append("</tr></table>");
		if (_started > 0)
		{
			sb.append("<table width=").append(w).append(">");
			final List<String> st = status();
			for (int i = 1; i < (st.size() - 1); i++)
			{
				sb.append("<tr><td>").append(st.get(i)).append("</td></tr>");
			}
			sb.append("</table><br1>");
			final int cw = (w - 280) / CHECKS.length;
			sb.append("<table width=").append(w).append("><tr><td width=130><font color=LEVEL>bot</font></td><td width=60><font color=LEVEL>Lv</font></td><td width=40><font color=LEVEL>set</font></td><td width=50><font color=LEVEL>craft</font></td>");
			for (String c : CHECKS)
			{
				sb.append("<td width=").append(cw).append("><font color=LEVEL>").append(c).append("</font></td>");
			}
			sb.append("</tr>");
			final List<Member> list = new ArrayList<>(MEMBERS.values());
			list.sort((a, b) -> (a.startLevel != b.startLevel) ? Integer.compare(a.startLevel, b.startLevel) : a.name.compareTo(b.name));
			for (Member m : list)
			{
				sb.append("<tr><td>").append(m.name).append("</td><td>").append(m.startLevel).append("-").append(m.lastLevel).append("</td><td>").append(m.setGrade < 0 ? "-" : AiCraft.gradeName(m.setGrade)).append("</td><td>").append(m.crafted).append("/").append(m.crafted + m.craftFails).append("</td>");
				for (String c : CHECKS)
				{
					final String v = m.checks.get(c);
					sb.append("<td>").append(v.startsWith("PASS") ? "+" : v.startsWith("FAIL") ? "<font color=FF5050>x</font>" : ".").append("</td>"); // Short: 31 rows fit the page.
				}
				sb.append("</tr>");
			}
			sb.append("</table><br1><font color=808080>+ passed, x failed, . not yet. The details: the Report button, file log\\aibots\\craftlab_report.txt</font>");
		}
		HtmlUtil.sendCBHtml(gm, AiPanel.finish(sb));
	}

	private static String btn(String text, String cmd, int width)
	{
		return "<button value=\"" + text + "\" action=\"bypass admin_aibot panel " + cmd + "\"" + AiPanel.face(text) + ">";
	}

	// ---------------------------------------------------------------- helpers

	private static Member member(String name)
	{
		return (name == null) || MEMBERS.isEmpty() ? null : MEMBERS.get(name.toLowerCase());
	}

	private static void pass(Member m, String check, String detail)
	{
		final String old = m.checks.get(check);
		if ((old != null) && old.startsWith("PASS") && !check.equals("QUEST") && !check.equals("STOCK"))
		{
			return; // The first pass stays (the time it was first seen).
		}
		if ((old != null) && old.startsWith("FAIL") && !check.equals("GOAL"))
		{
			return; // A FAIL of a step stays visible.
		}
		m.checks.put(check, "PASS " + time(System.currentTimeMillis()) + " " + detail);
	}

	private static void event(Member m, String text)
	{
		final String line = time(System.currentTimeMillis()) + " Lv " + m.lastLevel + " " + text;
		synchronized (m.timeline)
		{
			m.timeline.add(line);
			if (m.timeline.size() > 300)
			{
				m.timeline.remove(0);
			}
		}
		PENDING.add(m.name + " " + line);
	}

	private static void log(String text)
	{
		PENDING.add("LAB " + time(System.currentTimeMillis()) + " " + text);
	}

	/** The pending lines into craftlab.log (outside every lock of the callers). */
	private static void flush()
	{
		if (PENDING.isEmpty())
		{
			return;
		}
		final StringBuilder sb = new StringBuilder();
		String l;
		while ((l = PENDING.poll()) != null)
		{
			sb.append(LocalDateTime.now().format(STAMP)).append(' ').append(l).append("\r\n");
		}
		try
		{
			Files.createDirectories(LOG.getParent());
			Files.writeString(LOG, sb.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiCraftLab: cannot write " + LOG, e);
		}
	}

	private static void tell(Player gm, String text)
	{
		if ((gm != null) && gm.isOnline())
		{
			gm.sendMessage(AiSocial.transliterate(text));
		}
	}

	private static String time(long ms)
	{
		return ms <= 0 ? "-" : LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(ms), java.time.ZoneId.systemDefault()).format(HM);
	}

	private static int parse(String s)
	{
		try
		{
			return Integer.parseInt(s.trim());
		}
		catch (Exception e)
		{
			return 0;
		}
	}

	// ---------------------------------------------------------------- craftlab.json

	private static synchronized void save()
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("{\"started\":").append(_started).append(",\"clan\":").append(_clanId).append(",\"r60\":").append(_report60).append(",\"r120\":").append(_report120).append(",\"members\":[");
		boolean first = true;
		for (Member m : MEMBERS.values())
		{
			sb.append(first ? "" : ",").append("{\"name\":\"").append(m.name).append("\",\"class\":").append(m.classId).append(",\"level\":").append(m.startLevel).append(",\"mixed\":").append(m.mixed).append(",\"last\":").append(m.lastLevel).append(",\"crafted\":").append(m.crafted).append(",\"fails\":").append(m.craftFails).append(",\"bought\":").append(m.bought).append(",\"sold\":").append(m.sold).append(",\"farmed\":").append(m.farmed).append(",\"checks\":{");
			boolean f2 = true;
			for (Map.Entry<String, String> c : m.checks.entrySet())
			{
				sb.append(f2 ? "" : ",").append('"').append(c.getKey()).append("\":\"").append(json(c.getValue())).append('"');
				f2 = false;
			}
			sb.append("},\"products\":").append(m.products).append('}');
			first = false;
		}
		sb.append("]}");
		try
		{
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, sb.toString(), StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiCraftLab: cannot write " + FILE, e);
		}
	}

	private static String json(String s)
	{
		return s.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	/** craftlab.json written by {@link #save} (a flat format - no JSON library needed). */
	private static void load(String text)
	{
		MEMBERS.clear();
		_started = longAfter(text, "\"started\":");
		_clanId = (int) longAfter(text, "\"clan\":");
		_report60 = text.contains("\"r60\":true");
		_report120 = text.contains("\"r120\":true");
		int at = text.indexOf("{\"name\":\"");
		while (at >= 0)
		{
			final int next = text.indexOf("{\"name\":\"", at + 1);
			final String part = text.substring(at, next < 0 ? text.length() : next);
			final String name = part.substring(9, part.indexOf('"', 9));
			final Member m = new Member(name, (int) longAfter(part, "\"class\":"), (int) longAfter(part, "\"level\":"), part.contains("\"mixed\":true"));
			m.lastLevel = (int) longAfter(part, "\"last\":");
			m.crafted = (int) longAfter(part, "\"crafted\":");
			m.craftFails = (int) longAfter(part, "\"fails\":");
			m.bought = (int) longAfter(part, "\"bought\":");
			m.sold = (int) longAfter(part, "\"sold\":");
			m.farmed = (int) longAfter(part, "\"farmed\":");
			for (String c : CHECKS)
			{
				final String key = "\"" + c + "\":\"";
				final int i = part.indexOf(key);
				if (i >= 0)
				{
					final StringBuilder v = new StringBuilder();
					for (int j = i + key.length(); j < part.length(); j++)
					{
						final char ch = part.charAt(j);
						if (ch == '\\')
						{
							j++;
							v.append(part.charAt(j));
						}
						else if (ch == '"')
						{
							break;
						}
						else
						{
							v.append(ch);
						}
					}
					m.checks.put(c, v.toString());
				}
			}
			final int pi = part.indexOf("\"products\":[");
			if (pi >= 0)
			{
				for (String id : part.substring(pi + 12, part.indexOf(']', pi)).split(","))
				{
					if (!id.isBlank())
					{
						m.products.add(Integer.parseInt(id.trim()));
					}
				}
			}
			MEMBERS.put(name.toLowerCase(), m);
			at = next;
		}
	}

	private static long longAfter(String text, String key)
	{
		final int i = text.indexOf(key);
		if (i < 0)
		{
			return 0;
		}
		int j = i + key.length();
		final int start = j;
		while ((j < text.length()) && (Character.isDigit(text.charAt(j)) || (text.charAt(j) == '-')))
		{
			j++;
		}
		return j == start ? 0 : Long.parseLong(text.substring(start, j));
	}

	/** For the harness: the names a lab would create (one per 2nd profession, levels round robin). */
	static List<String> plannedNames()
	{
		final List<String> out = new ArrayList<>();
		int i = 0;
		for (int cls : AiCareer.ROSTER)
		{
			out.add(nameFor(LEVELS[i % LEVELS.length], cls));
			i++;
		}
		return out;
	}

	/** For the harness: the lab's members as they are now. */
	static Collection<Member> members()
	{
		return MEMBERS.values();
	}
}
