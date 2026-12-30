/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz "Seven Signs"): the rules shared by the datapack NPCs (scripts/custom/SevenSignsGuides) and the bots -
 * the 14 dungeons of the Seven Signs (where the Ziggurat gatekeeper of the entrance puts a player inside), the access to them by the
 * rules of the game, the Mammon NPCs.
 * Logic only, read-only core calls (SevenSigns getters).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Locale;

import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSigns;

/**
 * Who may enter a necropolis / a catacomb - the same check as the datapack's Ziggurat gatekeeper (DungeonGatekeeper "necro" / "cata"):
 * the competition week (and the 15-minute recruiting / results periods) - every registered participant; the seal validation week - when
 * a side won, only that side and only if it also holds the seal of the place (Avarice - necropolises, Gnosis - catacombs); a draw - every
 * participant. The server options "open necropolis / catacombs" (Feature.ini) open them for everyone.
 */
public final class AiSignsRules
{
	/** Core 19.11b NPCs next to the priests of every big town (data/stats/npcs/custom/LiveServer.xml). */
	public static final int NECRO_GUIDE = 50130;
	public static final int CATA_GUIDE = 50131;
	/** User 19.11: the Mammon NPCs stand in Giran for good (scripts/custom/SevenSignsGuides), besides their own wandering spawns. */
	public static final int MAMMON_MERCHANT = SevenSigns.MAMMON_MERCHANT_ID;
	public static final int MAMMON_BLACKSMITH = SevenSigns.MAMMON_BLACKSMITH_ID;
	public static final int MAMMON_MARKETEER = SevenSigns.MAMMON_MARKETEER_ID;
	public static final int ANCIENT_ADENA = 5575;
	public static final int BLANK_SCROLL = 5965;

	/**
	 * One dungeon: the name on the guide's list, necropolis or catacomb, the spot inside where the entrance gatekeeper puts a player
	 * (data/teleporters/dungeon/311xx.xml), the level of its monsters (kb hunting_zones.json) and the datapack spawn file of its
	 * monsters (the hunting zones of the bots are matched by it).
	 */
	public record Dungeon(String name, boolean necro, int x, int y, int z, int minLevel, int maxLevel, String spawnFile)
	{
	}

	// @formatter:off
	public static final List<Dungeon> DUNGEONS = List.of(
		new Dungeon("Necropolis of Sacrifice", true, -41570, 209785, -5089, 20, 30, "NecropolisOfSacrifice"),
		new Dungeon("The Pilgrim's Necropolis", true, 45251, 123890, -5415, 32, 40, "NecropolisOfThePilgrims"),
		new Dungeon("Necropolis of Worship", true, 111273, 174015, -5417, 42, 51, "NecropolisOfWorship"),
		new Dungeon("The Patriot's Necropolis", true, -21726, 77385, -5177, 52, 60, "NecropolisOfThePatriots"),
		new Dungeon("Necropolis of Devotion", true, -52254, 79103, -4743, 60, 67, "NecropolisOfDevotion"),
		new Dungeon("Necropolis of Martyrdom", true, 118308, 132800, -4833, 65, 72, "NecropolisOfMartyrdom"),
		new Dungeon("The Saint's Necropolis", true, 83000, 209213, -5443, 70, 78, "NecropolisOfTheSaints"),
		new Dungeon("Disciple's Necropolis", true, 172251, -17605, -4903, 70, 80, "NecropolisOfTheDisciples"),
		new Dungeon("Catacomb of the Heretic", false, -53174, -250275, -7911, 30, 40, "CatacombOfTheHeretic"),
		new Dungeon("Catacomb of the Branded", false, 46217, 170290, -4983, 40, 51, "CatacombOfTheBranded"),
		new Dungeon("Catacomb of the Apostate", false, -20230, -250780, -8168, 50, 60, "CatacombOfTheApostate"),
		new Dungeon("Catacomb of the Witch", false, 140404, 79678, -5431, 60, 72, "CatacombOfTheWitch"),
		new Dungeon("Catacomb of Dark Omens", false, -19500, 13508, -4905, 72, 80, "CatacombOfDarkOmens"),
		new Dungeon("Catacomb of the Forbidden Path", false, 12521, -248481, -9585, 75, 80, "CatacombOfTheForbiddenPath"));
	// @formatter:on

	/**
	 * {@link #inDungeon} (09.12, ADR-0038): a dungeon reaches this far from its spot inside - the monster spawns of every dungeon
	 * (data/spawns/Catacombs) lie at most 15 332 from it.
	 */
	public static final int DUNGEON_RADIUS = 16000;
	/** {@link #inDungeon}: the height band around the spot inside - the spawns lie 63 below to 191 above it, the ground above is 887 higher at the least. */
	public static final int DUNGEON_BELOW = 300;
	public static final int DUNGEON_ABOVE = 500;

	// TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented.
	// The Dimensional Rift (db_installer/sql/game/dimensional_rift.sql): type 0 room 1 - the box of the whole rift (the waiting hall and
	// every room), type 0 room 0 - the waiting hall (a peace zone) and its spot. Bots do not enter it; one found inside walks out.
	public static final int RIFT_MIN_X = -120576;
	public static final int RIFT_MAX_X = -109024;
	public static final int RIFT_MIN_Y = -187328;
	public static final int RIFT_MAX_Y = -172880;
	public static final int RIFT_MIN_Z = -6816;
	public static final int RIFT_MAX_Z = -6240;
	public static final int RIFT_HALL_MIN_X = -115440;
	public static final int RIFT_HALL_MAX_X = -114160;
	public static final int RIFT_HALL_MIN_Y = -182160;
	public static final int RIFT_HALL_MAX_Y = -178048;
	public static final int RIFT_HALL_X = -114790;
	public static final int RIFT_HALL_Y = -180576;
	public static final int RIFT_HALL_Z = -6752;
	/** Rift Post 31488-31493 (in the waiting hall), Dimensional Gate Keeper 31494-31507 (kb/npcs.json). */
	public static final int RIFT_POST_FIRST = 31488;
	public static final int RIFT_POST_LAST = 31493;
	public static final int RIFT_NPC_LAST = 31507;
	/** The Rift Post's way out (data/html/default/31488.htm: {@code bypass -h Script OracleTeleport Return}). */
	public static final String RIFT_RETURN_LABEL = "I want to go back to my world.";

	private AiSignsRules()
	{
	}

	/** TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented. Inside the box of the Dimensional Rift (hall or room). */
	public static boolean inRift(int x, int y, int z)
	{
		return (x >= RIFT_MIN_X) && (x <= RIFT_MAX_X) && (y >= RIFT_MIN_Y) && (y <= RIFT_MAX_Y) && (z >= RIFT_MIN_Z) && (z <= RIFT_MAX_Z);
	}

	/** TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented. Inside the rift's waiting hall (the Rift Posts stand there). */
	public static boolean inRiftHall(int x, int y, int z)
	{
		return (x >= RIFT_HALL_MIN_X) && (x <= RIFT_HALL_MAX_X) && (y >= RIFT_HALL_MIN_Y) && (y <= RIFT_HALL_MAX_Y) && (z >= RIFT_MIN_Z) && (z <= RIFT_MAX_Z);
	}

	/** TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented. A Rift Post (31488-31493). */
	public static boolean riftPost(int npcId)
	{
		return (npcId >= RIFT_POST_FIRST) && (npcId <= RIFT_POST_LAST);
	}

	/** TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented. A Rift Post or a Dimensional Gate Keeper (31488-31507). */
	public static boolean riftNpc(int npcId)
	{
		return (npcId >= RIFT_POST_FIRST) && (npcId <= RIFT_NPC_LAST);
	}

	/**
	 * TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented. A dialog command that puts a player into the
	 * Dimensional Rift - the bots do not press it: {@code npc_<objectId>_EnterRift ...} (Rift Post), {@code Script OracleTeleport
	 * Dimensional / 5.htm / zigurratDimensional} (scripts/ai/others/OracleTeleport), {@code Script Q00635_IntoTheDimensionalRift TELEPORT}.
	 * Case and the spaces around do not matter; a leading {@code bypass} / {@code bypass -h} is skipped. The way out ({@code Script
	 * OracleTeleport Return}) and the Blood Offering ({@code Festival}) are not entries.
	 */
	public static boolean riftEntry(String command)
	{
		if (command == null)
		{
			return false;
		}
		final String c = command.trim().toLowerCase(Locale.ROOT).replaceFirst("^bypass\\s+(-h\\s+)?", "").trim();
		if (c.startsWith("npc_"))
		{
			final int end = c.indexOf('_', 5); // As AiAct.choose cuts it: any object id (an unreplaced %objectId% too) - the NPC gets the tail.
			return (end >= 0) && c.substring(end + 1).trim().startsWith("enterrift");
		}
		final String[] words = c.split("\\s+");
		if ((words.length < 3) || !words[0].equals("script"))
		{
			return false;
		}
		if (words[1].equals("oracleteleport"))
		{
			return words[2].equals("dimensional") || words[2].equals("5.htm") || words[2].equals("zigurratdimensional");
		}
		return words[1].equals("q00635_intothedimensionalrift") && words[2].equals("teleport");
	}

	/**
	 * The spot lies inside one of the Seven Signs dungeons: within {@value #DUNGEON_RADIUS} of its spot inside and from
	 * {@value #DUNGEON_BELOW} below to {@value #DUNGEON_ABOVE} above it. The core's {@code Player#isIn7sDungeon} alone is not enough: only
	 * the gatekeeper and a few other places clear it, a GM's teleport out of a dungeon leaves it on.
	 */
	public static boolean inDungeon(int x, int y, int z)
	{
		for (Dungeon d : DUNGEONS)
		{
			if ((z >= (d.z() - DUNGEON_BELOW)) && (z <= (d.z() + DUNGEON_ABOVE)) && (Math.hypot(x - d.x(), y - d.y()) <= DUNGEON_RADIUS))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-1001: how many bots are on an outing inside the dungeon now (their hunt holds a dungeon zone and they stand in it). */
	public static int inside(Dungeon d)
	{
		int n = 0;
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player p = bot.getPlayer();
			if ((p != null) && (bot.getHunt().dungeonUntil() > 0) && (p.getZ() >= (d.z() - DUNGEON_BELOW)) && (p.getZ() <= (d.z() + DUNGEON_ABOVE)) && (Math.hypot(p.getX() - d.x(), p.getY() - d.y()) <= DUNGEON_RADIUS))
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * ADR-1001 (owner 28.12: "everybody of the level may go there, but not all of them at once - nobody would hunt above"): the
	 * dungeon still has a seat - {@link AiDungeonPlan#SEATS_PER_ROOM} bots per room of its plan. A full one is not offered
	 * (AiSignsParty.candidates), the bot hunts above.
	 */
	public static boolean hasSeat(Dungeon d)
	{
		return !AiDungeonPlan.full(inside(d), AiDungeonPlan.areas(d.name()).size());
	}

	/** The dungeon of a datapack spawn file name ("NecropolisOfWorship"), or {@code null}. */
	public static Dungeon bySpawnFile(String file)
	{
		for (Dungeon d : DUNGEONS)
		{
			if (d.spawnFile().equalsIgnoreCase(file))
			{
				return d;
			}
		}
		return null;
	}

	/** @return {@code null} if the player may enter a dungeon of this kind now, else the reason (English, for the NPC window). */
	public static String whyNot(Player player, boolean necro)
	{
		if (player == null)
		{
			return "Nobody to send.";
		}
		if (necro ? FeatureConfig.ALT_SEVENSIGNS_OPEN_NECROPOLIS : FeatureConfig.ALT_SEVENSIGNS_OPEN_CATACUMBS)
		{
			return null;
		}
		final SevenSigns ss = SevenSigns.getInstance();
		final int cabal = ss.getPlayerCabal(player.getObjectId());
		if (cabal == SevenSigns.CABAL_NULL)
		{
			return "Only the participants of the Seven Signs may enter. Register with a Priest of Dawn or a Dusk Priestess first.";
		}
		if (!ss.isSealValidationPeriod())
		{
			return null; // The competition week: every participant.
		}
		final int winner = ss.getCabalHighestScore();
		if (winner == SevenSigns.CABAL_NULL)
		{
			return null; // A draw: every participant.
		}
		final int seal = necro ? SevenSigns.SEAL_AVARICE : SevenSigns.SEAL_GNOSIS;
		if ((cabal != winner) || (ss.getSealOwner(seal) != winner))
		{
			return "This week only the " + SevenSigns.getCabalName(winner) + " holding the " + SevenSigns.getSealName(seal, false) + " may enter the " + (necro ? "necropolises." : "catacombs.");
		}
		return null;
	}

	/** {@code true} if the player may enter a dungeon of this kind now. */
	public static boolean canEnter(Player player, boolean necro)
	{
		return whyNot(player, necro) == null;
	}

	/** The week's state in a short English line (the guides' windows, the GM page). */
	public static String periodLine()
	{
		final SevenSigns ss = SevenSigns.getInstance();
		final long mins = Math.max(0, ss.getMilliToPeriodChange() / 60_000);
		final String left = mins >= 1440 ? (mins / 1440) + " d " + ((mins % 1440) / 60) + " h" : mins >= 60 ? (mins / 60) + " h " + (mins % 60) + " min" : mins + " min";
		final StringBuilder sb = new StringBuilder(ss.getCurrentPeriodName()).append(" (cycle ").append(ss.getCurrentCycle()).append("), changes in ").append(left);
		if (ss.isSealValidationPeriod())
		{
			final int winner = ss.getCabalHighestScore();
			sb.append(". Winner: ").append(winner == SevenSigns.CABAL_NULL ? "draw" : SevenSigns.getCabalName(winner));
			sb.append(", Avarice: ").append(SevenSigns.getCabalShortName(ss.getSealOwner(SevenSigns.SEAL_AVARICE)));
			sb.append(", Gnosis: ").append(SevenSigns.getCabalShortName(ss.getSealOwner(SevenSigns.SEAL_GNOSIS)));
			sb.append(", Strife: ").append(SevenSigns.getCabalShortName(ss.getSealOwner(SevenSigns.SEAL_STRIFE)));
		}
		else
		{
			sb.append(". Score dawn ").append(ss.getCurrentScore(SevenSigns.CABAL_DAWN)).append(" / dusk ").append(ss.getCurrentScore(SevenSigns.CABAL_DUSK));
			sb.append(", members ").append(ss.getTotalMembers(SevenSigns.CABAL_DAWN)).append(" / ").append(ss.getTotalMembers(SevenSigns.CABAL_DUSK));
		}
		return sb.toString();
	}
}
