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
 * A Warsmith for every bot clan (ARCHITECTURE 18zm):
 * <ol>
 * <li><b>Who</b>: every clan of the bots' clan life (not the craft lab's) without a Warsmith / Maestro among its members (online or not).
 * Once per clan ({@code data\aibots\siege_smiths.json}): a clan that loses him later recruits one ({@link #wanted}).</li>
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
	/** Clan ids that got (or had) their Warsmith. */
	private static final Set<Integer> SERVED = ConcurrentHashMap.newKeySet();
	private static volatile boolean _running;

	private AiSiegeSmith()
	{
	}

	static void init()
	{
		load();
		ThreadPool.schedule(() -> run(null), 180_000);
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

	/** Gives a Warsmith to every bot clan without one. @return what it does */
	static synchronized String run(Player gm)
	{
		if (_running)
		{
			return "Warsmiths: already being created.";
		}
		final List<Clan> need = new ArrayList<>();
		for (AiClan.State s : AiClan.states())
		{
			final Clan clan = s.clan();
			if ((clan == null) || !AiClan.botLed(clan) || AiCraftLab.isLabClan(clan.getId()))
			{
				continue;
			}
			if (hasSmith(clan))
			{
				SERVED.add(clan.getId());
				continue;
			}
			if (!SERVED.contains(clan.getId()))
			{
				need.add(clan);
			}
		}
		save();
		if (need.isEmpty())
		{
			return "Warsmiths: every bot clan has one (" + SERVED.size() + " clan(s)).";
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
					create(clan, gm);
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
		LOGGER.info("AiSiegeSmith: a Warsmith for " + need.size() + " clan(s): " + String.join(", ", names));
		return "Warsmiths: creating one for " + need.size() + " clan(s), one every " + (GAP_MS / 1000) + " s: " + String.join(", ", names);
	}

	private static void create(Clan clan, Player gm)
	{
		if (hasSmith(clan) || SERVED.contains(clan.getId()))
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
			SERVED.add(clan.getId());
			save();
			bot.event("clan", "пришёл в клан " + clan.getName() + " Варсмитом для осад");
			final AiClan.State s = AiClan.state(clan.getId());
			if (s != null)
			{
				s.log("в клан пришёл Варсмит " + p.getName() + " (" + LEVEL + " ур.) - големы и пушки для осад");
			}
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "CLAN", "SIEGE SMITH created for " + clan.getName() + ": Lv " + p.getLevel() + " " + p.getPlayerClass() + ", skills Siege Golem " + (p.getKnownSkill(13) != null) + ", Wild Hog " + (p.getKnownSkill(299) != null) + ", Swoop " + (p.getKnownSkill(448) != null) + (joined == null ? ", joined" : ", NOT joined: " + joined));
			}
			LOGGER.info("AiSiegeSmith: " + p.getName() + " Lv " + p.getLevel() + " Warsmith -> " + clan.getName() + (joined == null ? "" : " (not joined: " + joined + ")"));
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

	private static void load()
	{
		try
		{
			if (Files.exists(FILE))
			{
				for (String part : Files.readString(FILE, StandardCharsets.UTF_8).replaceAll("[^0-9,]", "").split(","))
				{
					if (!part.isEmpty())
					{
						SERVED.add(Integer.parseInt(part));
					}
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
			final List<String> ids = new ArrayList<>();
			SERVED.forEach(id -> ids.add(String.valueOf(id)));
			Files.writeString(FILE, "{\"served\": [" + String.join(", ", ids) + "]}", StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiSiegeSmith: cannot write " + FILE + ": " + e);
		}
	}
}
