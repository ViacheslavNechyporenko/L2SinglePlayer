/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11 (user quiz 27.11: "a Warsmith of 76 to every clan, now, fully geared by the guide - and set the LLM to write his biography
 * like the others"; the test siege of 27.11 had no Warsmith among the attackers - no golem, no cannon): the clans' siege smiths.
 * Body file (CLAUDE.md 2.3): a character created, its class, level, skills, gear, adena, the clan.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.clan.ClanMember;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;

/**
 * A Warsmith for the clans of a GM's test siege (ARCHITECTURE 18zm; Core 03.12 - 18zy):
 * <ol>
 * <li><b>Who</b>: Core 03.12 (user quiz 03.12: "only on the TEST sieges, they came to the planned ones too; remove the old ones"): every
 * bot clan of the test (attackers, defenders, the owner; not the craft lab's) without a Warsmith / Maestro among its members (online or
 * not) gets one when the GM starts the test ({@link #forTest}); when the test run is over he is deleted ({@link #endTest}). Nobody is
 * created at the server start any more; the permanent ones of before (their names from {@code data\aibots\siege_smiths.json} and from the
 * server's {@code log\java*.log} lines "AiSiegeSmith: X Lv N Warsmith -> Clan") are deleted once ({@link #cleanup}). A clan still looks
 * for a dwarf in its recruiting ({@link #wanted}).</li>
 * <li><b>What</b>: a dwarf Warsmith of Lv {@value #LEVEL} with his calling, the skills of his level (Siege Golem 49, Wild Hog Cannon 58,
 * Swoop Cannon 68), the A gear of his plan by the guides (AiCraftLab.kitItems: weapon, set 1, jewels) and {@value #ADENA} adena (the 3rd
 * profession is his own business), by the clan leader (or on Giran's square), in the clan. His biography comes as everybody's: the LLM
 * writes it at his first appearance (AiLife, AiPersona.needsBio).</li>
 * <li><b>When</b>: 3 min after the server start (the clans are loaded), one every {@value #GAP_MS} ms; {@code //aibot smiths} and the
 * siege page run it at once.</li>
 * </ol>
 */
final class AiSiegeSmith
{
	private static final Logger LOGGER = Logger.getLogger(AiSiegeSmith.class.getName());
	static final int WARSMITH = 57;
	static final int MAESTRO = 118;
	static final int DWARVEN_FIGHTER = 53;
	static final int LEVEL = 76;
	static final int ADENA = 15_000_000;
	private static final long GAP_MS = 5_000;
	private static final Path FILE = Path.of("data", "aibots", "siege_smiths.json");
	/** Core 03.12: castle id -> the names of the Warsmiths made for its test run (deleted after it). */
	private static final java.util.Map<Integer, Set<String>> TEST = new ConcurrentHashMap<>();
	/** Core 03.12: the permanent Warsmiths of before were looked for and deleted (once). */
	private static volatile boolean _cleaned;
	private static volatile boolean _running;
	/** Core 03.12: a line of the server log of an old permanent Warsmith (AiSiegeSmith before 03.12). */
	private static final java.util.regex.Pattern OLD_LINE = java.util.regex.Pattern.compile("AiSiegeSmith: (\\w+) Lv \\d+ Warsmith -> ");

	private AiSiegeSmith()
	{
	}

	static void init()
	{
		load();
		ThreadPool.schedule(AiSiegeSmith::cleanup, 180_000); // Core 03.12: no Warsmith at the start - the old ones and a test's leftovers go.
	}

	/**
	 * Core 03.12: deletes the permanent Warsmiths made before 03.12 (once: the names of the server log lines of their creation) and the
	 * Warsmiths of a test run the server did not see the end of (a restart during the test).
	 */
	static synchronized String cleanup()
	{
		final Set<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		TEST.values().forEach(names::addAll);
		TEST.clear();
		if (!_cleaned)
		{
			names.addAll(oldFromLogs());
		}
		final List<String> done = new ArrayList<>();
		for (String n : names)
		{
			final AiBot bot = AiBotManager.getInstance().getBot(n);
			final Player p = bot == null ? null : bot.getPlayer();
			if ((bot != null) && ((p == null) || isSmith(p.getPlayerClass().getId()) || isSmith(p.getBaseClass())))
			{
				done.add(AiBotManager.getInstance().deleteBot(n, "the siege Warsmith of before 03.12 / of a test run - only test sieges have them now"));
			}
		}
		_cleaned = true;
		save();
		final String text = "Warsmiths: " + (done.isEmpty() ? "none of the old ones / of a test left" : done.size() + " deleted: " + String.join("; ", done));
		LOGGER.info("AiSiegeSmith: " + text);
		return text;
	}

	/** Core 03.12: the names of the old permanent Warsmiths - the lines of their creation in the server logs ({@code log\java*.log}). */
	private static Set<String> oldFromLogs()
	{
		final Set<String> out = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		final Path dir = Path.of("log");
		if (!Files.isDirectory(dir))
		{
			return out;
		}
		try (java.util.stream.Stream<Path> files = Files.list(dir))
		{
			for (Path f : files.filter(f -> f.getFileName().toString().matches("java\\d*\\.log(\\.\\d+)?")).toList())
			{
				try (java.util.stream.Stream<String> lines = Files.lines(f, StandardCharsets.UTF_8))
				{
					lines.filter(l -> l.contains("AiSiegeSmith: ")).forEach(l ->
					{
						final java.util.regex.Matcher m = OLD_LINE.matcher(l);
						if (m.find())
						{
							out.add(m.group(1));
						}
					});
				}
				catch (Exception e)
				{
					LOGGER.warning("AiSiegeSmith: cannot read " + f + ": " + e.getMessage());
				}
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiSiegeSmith: cannot list " + dir + ": " + e.getMessage());
		}
		return out;
	}

	/**
	 * Core 03.12 (user quiz 03.12): a Warsmith for every bot clan of the GM's test siege of {@code castle} (attackers, defenders, the owner)
	 * without one - deleted when the test run is over ({@link #endTest}).
	 */
	static synchronized String forTest(org.l2jmobius.gameserver.mechanics.siege.Castle castle, Player gm)
	{
		final java.util.LinkedHashSet<Integer> ids = new java.util.LinkedHashSet<>();
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : castle.getSiege().getAttackerClans())
		{
			ids.add(sc.getClanId());
		}
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : castle.getSiege().getDefenderClans())
		{
			ids.add(sc.getClanId());
		}
		if (castle.getOwnerId() > 0)
		{
			ids.add(castle.getOwnerId());
		}
		final List<Clan> need = new ArrayList<>();
		for (int id : ids)
		{
			final Clan clan = AiClanCore.clan(id);
			if ((clan != null) && AiClan.botLed(clan) && !AiCraftLab.isLabClan(clan.getId()) && !hasSmith(clan))
			{
				need.add(clan);
			}
		}
		return create(need, gm, castle.getResidenceId());
	}

	/** Core 03.12: the test run of {@code castleId} is over - its Warsmiths are deleted. */
	static synchronized void endTest(int castleId)
	{
		final Set<String> names = TEST.remove(castleId);
		if ((names == null) || names.isEmpty())
		{
			return;
		}
		for (String n : names)
		{
			LOGGER.info("AiSiegeSmith: " + AiBotManager.getInstance().deleteBot(n, "the test siege is over"));
		}
		save();
	}

	/** A Warsmith or a Maestro (the dwarf of the siege machines). */
	static boolean isSmith(int classId)
	{
		return (classId == WARSMITH) || (classId == MAESTRO);
	}

	static boolean hasSmith(Clan clan)
	{
		for (ClanMember m : clan.getMembers())
		{
			if (isSmith(m.getClassId()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Core 27.11 (user quiz 27.11: "a clan without a Warsmith looks for one in its recruiting first"): the recruit's bonus - a Warsmith /
	 * Maestro for a clan without one.
	 */
	static double wanted(Clan clan, Player recruit)
	{
		return (clan != null) && (recruit != null) && isSmith(recruit.getPlayerClass().getId()) && !hasSmith(clan) ? 0.6 : 0;
	}

	/** Core 03.12: the GM's button on the siege page - the Warsmiths of the test of this castle (as at its start). */
	static String run(Player gm, org.l2jmobius.gameserver.mechanics.siege.Castle castle)
	{
		return castle == null ? "Warsmiths: only for a castle's test siege." : forTest(castle, gm);
	}

	/** Creates a Warsmith for each clan, one every {@value #GAP_MS} ms, for the test of {@code castleId}. @return what it does */
	private static String create(List<Clan> need, Player gm, int castleId)
	{
		if (_running)
		{
			return "Warsmiths: already being created.";
		}
		if (need.isEmpty())
		{
			return "Warsmiths: every clan of the test has one.";
		}
		_running = true;
		for (int i = 0; i < need.size(); i++)
		{
			final Clan clan = need.get(i);
			final boolean last = i == (need.size() - 1);
			ThreadPool.schedule(() ->
			{
				try
				{
					create(clan, gm, castleId);
				}
				finally
				{
					if (last)
					{
						_running = false;
					}
				}
			}, GAP_MS * i);
		}
		final List<String> names = new ArrayList<>();
		need.forEach(c -> names.add(c.getName()));
		LOGGER.info("AiSiegeSmith: a test Warsmith for " + need.size() + " clan(s): " + String.join(", ", names));
		return "Warsmiths for the test: creating one for " + need.size() + " clan(s), one every " + (GAP_MS / 1000) + " s (deleted after the test): " + String.join(", ", names);
	}

	private static void create(Clan clan, Player gm, int castleId)
	{
		if (hasSmith(clan))
		{
			return;
		}
		try
		{
			final String name = AiBotManager.randomName(DWARVEN_FIGHTER);
			if (name == null)
			{
				LOGGER.warning("AiSiegeSmith: no Warsmith for " + clan.getName() + ": no free name.");
				return;
			}
			final String result = AiBotManager.getInstance().spawnBot(name, DWARVEN_FIGHTER, null, WARSMITH);
			final AiBot bot = AiBotManager.getInstance().getBot(name);
			final Player p = bot == null ? null : bot.getPlayer();
			if (p == null)
			{
				LOGGER.warning("AiSiegeSmith: no Warsmith for " + clan.getName() + ": " + result);
				tell(gm, "Warsmith for " + clan.getName() + " NOT created: " + result);
				return;
			}
			p.setPlayerClass(WARSMITH);
			p.setBaseClass(WARSMITH);
			final long need = ExperienceData.getInstance().getExpForLevel(LEVEL) - p.getExp();
			if (need > 0)
			{
				p.addExpAndSp(need, 0);
			}
			p.giveAvailableSkills(false, true, true);
			p.rewardSkills();
			for (int id : AiCraftLab.kitItems(AiSocial.profile(p), 75, false))
			{
				p.addItem(ItemProcessType.REWARD, id, 1, p, false);
			}
			p.addAdena(ItemProcessType.REWARD, ADENA, p, false);
			final Player leader = AiClanCore.leader(clan);
			final Location at = (leader != null) && !leader.isDead() && !leader.isInsideZone(org.l2jmobius.gameserver.entity.zone.ZoneId.SIEGE) ? new Location(leader.getX() + (int) ((Math.random() - 0.5) * 300), leader.getY() + (int) ((Math.random() - 0.5) * 300), leader.getZ()) : new Location(AiTrip.SQUARE_X + (int) ((Math.random() - 0.5) * 400), AiTrip.SQUARE_Y + (int) ((Math.random() - 0.5) * 400), AiTrip.SQUARE_Z);
			bot.placeAt(at);
			p.storeMe();
			p.broadcastUserInfo();
			bot.equipBestNow();
			final String joined = AiClanCore.join(clan, p);
			TEST.computeIfAbsent(castleId, k -> ConcurrentHashMap.newKeySet()).add(p.getName());
			save();
			bot.event("clan", "пришёл в клан " + clan.getName() + " Варсмитом на тестовую осаду");
			final AiClan.State s = AiClan.state(clan.getId());
			if (s != null)
			{
				s.log("в клан пришёл Варсмит " + p.getName() + " (" + LEVEL + " ур.) - големы и пушки для осад");
			}
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "CLAN", "SIEGE SMITH created for " + clan.getName() + ": Lv " + p.getLevel() + " " + p.getPlayerClass() + ", skills Siege Golem " + (p.getKnownSkill(13) != null) + ", Wild Hog " + (p.getKnownSkill(299) != null) + ", Swoop " + (p.getKnownSkill(448) != null) + (joined == null ? ", joined" : ", NOT joined: " + joined));
			}
			LOGGER.info("AiSiegeSmith: test Warsmith " + p.getName() + " Lv " + p.getLevel() + " for " + clan.getName() + " (castle " + castleId + ")" + (joined == null ? "" : " (not joined: " + joined + ")"));
			tell(gm, "Warsmith " + p.getName() + " Lv " + p.getLevel() + " -> " + clan.getName() + (joined == null ? "" : " (not joined: " + joined + ")"));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiSiegeSmith: cannot create a Warsmith for " + clan.getName(), e);
		}
	}

	private static void tell(Player gm, String text)
	{
		if ((gm != null) && gm.isOnline())
		{
			gm.sendMessage(AiSocial.transliterate(text));
		}
	}

	/** {@code {"cleaned": true, "test": ["castleId:name", ...]}} (Core 03.12; the old {@code "served"} list is ignored). */
	private static void load()
	{
		try
		{
			if (Files.exists(FILE))
			{
				final String text = Files.readString(FILE, StandardCharsets.UTF_8);
				_cleaned = text.contains("\"cleaned\": true");
				final java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"(\\d+):(\\w+)\"").matcher(text);
				while (m.find())
				{
					TEST.computeIfAbsent(Integer.parseInt(m.group(1)), k -> ConcurrentHashMap.newKeySet()).add(m.group(2));
				}
			}
		}
		catch (IOException | NumberFormatException e)
		{
			LOGGER.warning("AiSiegeSmith: cannot read " + FILE + ": " + e);
		}
	}

	private static void save()
	{
		try
		{
			Files.createDirectories(FILE.getParent());
			final List<String> names = new ArrayList<>();
			TEST.forEach((castle, set) -> set.forEach(n -> names.add("\"" + castle + ":" + n + "\"")));
			Files.writeString(FILE, "{\"cleaned\": " + _cleaned + ", \"test\": [" + String.join(", ", names) + "]}", StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiSiegeSmith: cannot write " + FILE + ": " + e);
		}
	}
}
