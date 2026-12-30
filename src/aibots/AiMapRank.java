/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The page "Rating" (/api/rank, /api/rank/history, /api/rank/items): all the characters with race and role, the clans, the totals of every day,
 * the things of one character or one clan.
 * Part of the bot body: reads the characters and items tables, the online players and the clans. Writes only its own history file.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.AdminData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.clan.ClanMember;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.type.EtcItemType;
import org.l2jmobius.gameserver.entity.itemcontainer.ItemContainer;

/**
 * Every character counts, online or not: the tables give all of them, an online one is read live (the tables lag behind until the next
 * save). GMs, characters waiting for deletion and the labs' bots are left out. Counted at most once in {@link #KEEP_MS}.
 */
final class AiMapRank
{
	/** How long one count is kept. */
	static final long KEEP_MS = 10 * 60_000L;
	/** The totals of the days, one JSON object a line, only appended; a day without the server has no line. */
	static final Path HISTORY = Path.of("data", "aibots", "rank_history.jsonl");
	/** The first check of the history after the start. */
	private static final long HISTORY_FIRST_MS = 60_000L;

	private static final Logger LOGGER = Logger.getLogger(AiMapRank.class.getName());

	/** Adena of the bag and of the warehouse together (57 - Inventory.ADENA_ID). */
	private static final String SQL = "SELECT c.charId, c.char_name, c.account_name, c.level, c.classid, c.clanid, c.pvpkills, c.pkkills, c.accesslevel, COALESCE(a.adena, 0) AS adena FROM characters c LEFT JOIN (SELECT owner_id, SUM(count) AS adena FROM items WHERE item_id = 57 AND loc IN ('INVENTORY', 'WAREHOUSE') GROUP BY owner_id) a ON a.owner_id = c.charId WHERE c.deletetime = 0";

	private static String _json;
	private static long _countedAt;
	private static Thread _historyThread;

	/** One character; post - the place in the clan ({@link #post}). */
	record Row(String name, int level, PlayerClass prof, String clan, String post, int pvp, int pk, long adena, boolean human)
	{
	}

	/** The sums of a group: {number, levels, adena, PvP, PK}. */
	private static final int SUMS = 5;

	/** One clan. */
	record ClanRow(String name, int level, String leader, int members, int reputation, long adena, long pvp, long pk)
	{
	}

	private AiMapRank()
	{
	}

	/** {@code /api/rank}. */
	static synchronized String json() throws SQLException
	{
		final long now = System.currentTimeMillis();
		if ((_json == null) || ((now - _countedAt) >= KEEP_MS))
		{
			final List<Row> rows = characters();
			_json = toJson(now, rows, clans(rows));
			_countedAt = now;
		}
		return _json;
	}

	private static List<Row> characters() throws SQLException
	{
		final Map<Integer, Player> online = new HashMap<>();
		for (Player p : World.getPlayers())
		{
			if (p != null)
			{
				online.put(p.getObjectId(), p);
			}
		}
		final List<Row> rows = new ArrayList<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement(SQL);
			ResultSet rs = ps.executeQuery())
		{
			while (rs.next())
			{
				final String name = rs.getString("char_name");
				if (AiCraftLab.labSide(name) || AiQuestLab.is(name))
				{
					continue;
				}
				final String account = rs.getString("account_name");
				final boolean human = (account == null) || !account.startsWith(AiBot.ACCOUNT_PREFIX);
				final Player p = online.get(rs.getInt("charId"));
				if (p != null)
				{
					if (!p.isGM())
					{
						final long stored = p.getWarehouse() == null ? 0 : p.getWarehouse().getAdena();
						rows.add(new Row(name, p.getLevel(), p.getPlayerClass(), clanName(p.getClanId()), post(p.getClanId(), p.getObjectId()), p.getPvpKills(), p.getPkKills(), p.getAdena() + stored, human));
					}
					continue;
				}
				final int access = rs.getInt("accesslevel");
				if ((access > 0) && AdminData.getInstance().getAccessLevel(access).isGm())
				{
					continue;
				}
				if (unfinished(human, rs.getInt("level"), rs.getLong("adena")) && !AiCompanion.is(name)) // Claude waits for a call at level 1 too.
				{
					continue;
				}
				rows.add(new Row(name, rs.getInt("level"), PlayerClass.getPlayerClass(rs.getInt("classid")), clanName(rs.getInt("clanid")), post(rs.getInt("clanid"), rs.getInt("charId")), rs.getInt("pvpkills"), rs.getInt("pkkills"), rs.getLong("adena"), human));
			}
		}
		return rows;
	}

	/** A bot whose creation was cut short (the server ran out of memory): offline, level 1, no adena; it never enters the world. */
	static boolean unfinished(boolean human, int level, long adena)
	{
		return !human && (level <= 1) && (adena <= 0);
	}

	private static String clanName(int clanId)
	{
		final Clan clan = clanId <= 0 ? null : ClanTable.getInstance().getClan(clanId);
		return clan == null ? "" : clan.getName();
	}

	/** The place of a character in the clan; "" - no clan. */
	private static String post(int clanId, int charId)
	{
		final Clan clan = clanId <= 0 ? null : ClanTable.getInstance().getClan(clanId);
		final ClanMember m = clan == null ? null : clan.getClanMember(charId);
		if (m == null)
		{
			return "";
		}
		final AiClan.State s = AiClan.state(clanId);
		final boolean officer = (m.getPowerGrade() == AiClanCore.GRADE_OFFICER) || ((s != null) && s.isOfficer(m.getName()));
		return post(clan.getLeaderId() == charId, officer, clan.getAllSubPledges().stream().anyMatch(sub -> sub.getLeaderId() == charId), m.getPledgeType());
	}

	/** The highest place wins: leader, officer (rank 2), captain (heads a royal guard or an order of knights), academy pupil, member. */
	static String post(boolean leader, boolean officer, boolean captain, int pledgeType)
	{
		if (leader)
		{
			return "leader";
		}
		if (AiClanCore.academyType(pledgeType))
		{
			return "academy";
		}
		return officer ? "officer" : captain ? "captain" : "member";
	}

	/** All the clans; PvP and PK - the sums of the members (of the rows given). */
	private static List<ClanRow> clans(List<Row> people)
	{
		final Map<String, long[]> kills = kills(people);
		final List<ClanRow> rows = new ArrayList<>();
		for (Clan clan : ClanTable.getInstance().getClans())
		{
			if (!AiCraftLab.isLabClan(clan.getId()))
			{
				final long[] sum = kills.getOrDefault(clan.getName(), new long[2]);
				rows.add(new ClanRow(clan.getName(), clan.getLevel(), clan.getLeaderName(), clan.getMembersCount(), clan.getReputationScore(), AiClanCore.treasury(clan), sum[0], sum[1]));
			}
		}
		return rows;
	}

	/** A clan's name - {PvP, PK} of its members together. */
	static Map<String, long[]> kills(List<Row> people)
	{
		final Map<String, long[]> sums = new HashMap<>();
		for (Row r : people)
		{
			if (!r.clan().isEmpty())
			{
				final long[] sum = sums.computeIfAbsent(r.clan(), _ -> new long[2]);
				sum[0] += r.pvp();
				sum[1] += r.pk();
			}
		}
		return sums;
	}

	/** The race of a class; "" - an unknown class. */
	static String race(PlayerClass c)
	{
		return c == null ? "" : c.getRace().name();
	}

	/**
	 * What a character does in a party. A Rogue, Elven Scout and Assassin have not chosen between daggers and bows yet - {@code rogue}; the
	 * other 1st professions go by their main way (Knight - tank, Cleric - healer, Wizard - mage); no profession at all - {@code none}.
	 */
	static String role(PlayerClass c)
	{
		if ((c == null) || (c.level() == 0))
		{
			return "none";
		}
		return switch (c)
		{
			case KNIGHT, PALADIN, PHOENIX_KNIGHT, DARK_AVENGER, HELL_KNIGHT, ELVEN_KNIGHT, TEMPLE_KNIGHT, EVA_TEMPLAR, PALUS_KNIGHT, SHILLIEN_KNIGHT, SHILLIEN_TEMPLAR -> "tank";
			case WARRIOR, GLADIATOR, DUELIST, WARLORD, DREADNOUGHT, ORC_RAIDER, DESTROYER, TITAN, ORC_MONK, TYRANT, GRAND_KHAVATARI -> "melee";
			case ROGUE, ELVEN_SCOUT, ASSASSIN -> "rogue";
			case TREASURE_HUNTER, ADVENTURER, PLAINS_WALKER, WIND_RIDER, ABYSS_WALKER, GHOST_HUNTER -> "dagger";
			case HAWKEYE, SAGITTARIUS, SILVER_RANGER, MOONLIGHT_SENTINEL, PHANTOM_RANGER, GHOST_SENTINEL -> "archer";
			case WIZARD, SORCERER, ARCHMAGE, NECROMANCER, SOULTAKER, ELVEN_WIZARD, SPELLSINGER, MYSTIC_MUSE, DARK_WIZARD, SPELLHOWLER, STORM_SCREAMER -> "mage";
			case WARLOCK, ARCANA_LORD, ELEMENTAL_SUMMONER, ELEMENTAL_MASTER, PHANTOM_SUMMONER, SPECTRAL_MASTER -> "summoner";
			case CLERIC, BISHOP, CARDINAL, ORACLE, ELDER, EVA_SAINT, SHILLIEN_ORACLE, SHILLIEN_ELDER, SHILLIEN_SAINT -> "healer";
			case PROPHET, HIEROPHANT, SWORDSINGER, SWORD_MUSE, BLADEDANCER, SPECTRAL_DANCER, ORC_SHAMAN, OVERLORD, DOMINATOR, WARCRYER, DOOMCRYER -> "support";
			case SCAVENGER, BOUNTY_HUNTER, FORTUNE_SEEKER -> "spoiler";
			case ARTISAN, WARSMITH, MAESTRO -> "crafter";
			default -> "none";
		};
	}

	/** All the clans (the page sorts them by any column and shows the first hundred): level, then reputation, then members, then the adena of the clan warehouse, then name. */
	static List<ClanRow> topClans(List<ClanRow> rows)
	{
		return rows.stream().sorted(Comparator.comparingInt(ClanRow::level).reversed().thenComparing(Comparator.comparingInt(ClanRow::reputation).reversed()).thenComparing(Comparator.comparingInt(ClanRow::members).reversed()).thenComparing(Comparator.comparingLong(ClanRow::adena).reversed()).thenComparing(ClanRow::name)).toList();
	}

	static String toJson(long now, List<Row> rows, List<ClanRow> clans)
	{
		final StringBuilder sb = new StringBuilder(200_000).append("{\"updated\":").append(now).append(",\"keep\":").append(KEEP_MS);
		add(sb, "people", rows);
		sb.append(",\"clans\":[");
		String comma = "";
		for (ClanRow c : topClans(clans))
		{
			sb.append(comma).append("{\"name\":").append(AiLlm.jsonString(c.name())).append(",\"lvl\":").append(c.level()).append(",\"leader\":").append(AiLlm.jsonString(c.leader() == null ? "" : c.leader())).append(",\"members\":").append(c.members()).append(",\"rep\":").append(c.reputation()).append(",\"adena\":").append(c.adena()).append(",\"pvp\":").append(c.pvp()).append(",\"pk\":").append(c.pk()).append('}');
			comma = ",";
		}
		return sb.append("]}").toString();
	}

	private static void add(StringBuilder sb, String key, List<Row> rows)
	{
		sb.append(",\"").append(key).append("\":[");
		String comma = "";
		for (Row r : rows)
		{
			sb.append(comma).append("{\"name\":").append(AiLlm.jsonString(r.name())).append(",\"lvl\":").append(r.level()).append(",\"cls\":").append(AiLlm.jsonString(String.valueOf(r.prof()))).append(",\"race\":\"").append(race(r.prof())).append("\",\"role\":\"").append(role(r.prof())).append('"').append(",\"clan\":").append(AiLlm.jsonString(r.clan())).append(",\"post\":\"").append(r.post()).append("\",\"pvp\":").append(r.pvp()).append(",\"pk\":").append(r.pk()).append(",\"adena\":").append(r.adena()).append(",\"human\":").append(r.human()).append('}');
			comma = ",";
		}
		sb.append(']');
	}

	// ---------------------------------------------------------------- the things (ADR-0110)

	/** An item of a bag or a warehouse; mana - the minutes left of a Shadow item, -1 - not a Shadow one. */
	record Thing(int id, int enchant, long count, int mana, boolean worn)
	{
	}

	/** {@code /api/rank/items?who=<character>} or {@code ?clan=<clan>}: asked by a click, read at once, nothing is kept. */
	static String itemsJson(String who, String clanName) throws SQLException
	{
		if (clanName != null)
		{
			final Clan clan = ClanTable.getInstance().getClanByName(clanName);
			return (clan == null) || AiCraftLab.isLabClan(clan.getId()) ? notFound() : "{\"clan\":" + thingsJson(things(AiClanCore.warehouse(clan))) + "}";
		}
		if ((who == null) || AiCraftLab.labSide(who) || AiQuestLab.is(who))
		{
			return notFound();
		}
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId, accesslevel FROM characters WHERE char_name = ? AND deletetime = 0"))
		{
			ps.setString(1, who);
			try (ResultSet rs = ps.executeQuery())
			{
				if (!rs.next())
				{
					return notFound();
				}
				final int access = rs.getInt("accesslevel");
				if ((access > 0) && AdminData.getInstance().getAccessLevel(access).isGm()) // The rating has no GMs either.
				{
					return notFound();
				}
				final int id = rs.getInt("charId");
				final Player p = World.getPlayer(id);
				final List<Thing> bag = p != null ? things(p.getInventory()) : new ArrayList<>();
				final List<Thing> stored = p != null ? things(p.getWarehouse()) : new ArrayList<>();
				if (p == null)
				{
					stored(con, id, bag, stored);
				}
				return "{\"online\":" + (p != null) + ",\"bag\":" + thingsJson(bag) + ",\"wh\":" + thingsJson(stored) + "}";
			}
		}
	}

	private static String notFound()
	{
		return "{\"error\":\"не найдено, обновите страницу\"}";
	}

	private static List<Thing> things(ItemContainer from)
	{
		final List<Thing> things = new ArrayList<>();
		if (from != null)
		{
			for (Item item : from.getItems())
			{
				things.add(new Thing(item.getId(), item.getEnchantLevel(), item.getCount(), item.isShadowItem() ? item.getMana() : -1, item.isEquipped()));
			}
		}
		return things;
	}

	/** The things of a character out of the world. */
	private static void stored(Connection con, int owner, List<Thing> bag, List<Thing> warehouse) throws SQLException
	{
		try (PreparedStatement ps = con.prepareStatement("SELECT item_id, count, enchant_level, loc, mana_left FROM items WHERE owner_id = ? AND loc IN ('INVENTORY', 'PAPERDOLL', 'WAREHOUSE')"))
		{
			ps.setInt(1, owner);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					final String loc = rs.getString("loc");
					("WAREHOUSE".equals(loc) ? warehouse : bag).add(new Thing(rs.getInt("item_id"), rs.getInt("enchant_level"), rs.getLong("count"), rs.getInt("mana_left"), "PAPERDOLL".equals(loc)));
				}
			}
		}
	}

	/** The same things lie together: one line with the number. The worn ones stay apart from the spare ones. */
	static List<Thing> merged(List<Thing> things)
	{
		final Map<Thing, Long> counts = new LinkedHashMap<>();
		for (Thing t : things)
		{
			counts.merge(new Thing(t.id(), t.enchant(), 0, Math.max(-1, t.mana()), t.worn()), t.count(), Long::sum);
		}
		final List<Thing> lines = new ArrayList<>();
		counts.forEach((t, count) -> lines.add(new Thing(t.id(), t.enchant(), count, t.mana(), t.worn())));
		return lines;
	}

	private static String thingsJson(List<Thing> things)
	{
		final List<String> lines = new ArrayList<>();
		for (Thing t : merged(things))
		{
			lines.add(thingJson(t, ItemData.getInstance().getTemplate(t.id())));
		}
		return "[" + String.join(",", lines) + "]";
	}

	private static String thingJson(Thing t, ItemTemplate item)
	{
		final StringBuilder sb = new StringBuilder("{\"id\":").append(t.id()).append(",\"n\":").append(t.count()).append(",\"ench\":").append(t.enchant()).append(",\"mana\":").append(t.mana()).append(",\"worn\":").append(t.worn());
		if (item != null)
		{
			sb.append(",\"name\":").append(AiLlm.jsonString(item.getName())).append(",\"icon\":").append(AiLlm.jsonString(icon(item.getIcon()))).append(",\"grade\":\"").append(item.getCrystalType()).append("\",\"kind\":\"").append(kind(item)).append("\",\"part\":\"").append(item.getBodyPart()).append('"');
		}
		return sb.append('}').toString();
	}

	/** The file of the page's folder icons: "icon.Weapon_x_i00" - "weapon_x_i00". */
	static String icon(String link)
	{
		return link == null ? "" : link.substring(link.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
	}

	private static String kind(ItemTemplate item)
	{
		if (item.isWeapon() || item.isArmor())
		{
			return "gear";
		}
		return item.isQuestItem() ? "quest" : kind(item.getItemType() instanceof EtcItemType type ? type : EtcItemType.NONE, String.valueOf(item.getDefaultAction()));
	}

	/** Shots have no type of their own in the datapack, only the action. */
	static String kind(EtcItemType type, String action)
	{
		if (action.endsWith("SHOT"))
		{
			return "supply";
		}
		return switch (type)
		{
			case ARROW, POTION, ELIXIR, SCROLL, SCRL_ENCHANT_WP, SCRL_ENCHANT_AM, BLESS_SCRL_ENCHANT_WP, BLESS_SCRL_ENCHANT_AM, SHOT -> "supply";
			case RECIPE -> "recipe";
			case MATERIAL -> "res";
			default -> "other";
		};
	}

	// ---------------------------------------------------------------- the history

	/** Starts the daily record (once a server run; called from {@link AiMap#start}). */
	static synchronized void startHistory()
	{
		if (_historyThread != null)
		{
			return;
		}
		_historyThread = new Thread(() ->
		{
			try
			{
				Thread.sleep(HISTORY_FIRST_MS);
				while (true)
				{
					try
					{
						if (!recorded(HISTORY, LocalDate.now()))
						{
							record(HISTORY, LocalDate.now(), characters());
						}
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "AiMapRank: the totals of the day are not written: " + e.getMessage(), e);
					}
					Thread.sleep(KEEP_MS);
				}
			}
			catch (InterruptedException e)
			{
				// The server stops.
			}
		}, "AiMapRankHistory");
		_historyThread.setDaemon(true);
		_historyThread.start();
	}

	/** {@code /api/rank/history}: the days of the file, a broken line is left out. */
	static String historyJson() throws IOException
	{
		return "{\"days\":[" + String.join(",", days(HISTORY)) + "]}";
	}

	static List<String> days(Path file) throws IOException
	{
		final List<String> days = new ArrayList<>();
		if (Files.exists(file))
		{
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				try
				{
					if (!line.isBlank() && (AiData.parseJson(line) instanceof Map<?, ?> day) && (day.get("day") != null))
					{
						days.add(line);
					}
				}
				catch (RuntimeException e)
				{
					// A line cut by a crash.
				}
			}
		}
		return days;
	}

	static boolean recorded(Path file, LocalDate day) throws IOException
	{
		final String start = "{\"day\":\"" + day + "\"";
		return days(file).stream().anyMatch(line -> line.startsWith(start));
	}

	/** Adds the totals of a day. The line break goes first: a line cut by a crash spoils only itself. */
	static void record(Path file, LocalDate day, List<Row> rows) throws IOException
	{
		if (rows.isEmpty())
		{
			return;
		}
		Files.createDirectories(file.getParent());
		Files.writeString(file, "\n" + dayJson(day, rows), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	static String dayJson(LocalDate day, List<Row> rows)
	{
		return "{\"day\":\"" + day + "\",\"all\":" + groupJson(rows) + ",\"bots\":" + groupJson(rows.stream().filter(r -> !r.human()).toList()) + ",\"live\":" + groupJson(rows.stream().filter(Row::human).toList()) + "}";
	}

	private static String groupJson(List<Row> rows)
	{
		return "{\"sum\":" + sums(rows, _ -> "sum").getOrDefault("sum", "[0,0,0,0,0]") + ",\"race\":" + byJson(sums(rows, r -> race(r.prof()))) + ",\"role\":" + byJson(sums(rows, r -> role(r.prof()))) + "}";
	}

	private static String byJson(Map<String, String> sums)
	{
		final List<String> parts = new ArrayList<>();
		sums.forEach((key, value) -> parts.add("\"" + key + "\":" + value));
		return "{" + String.join(",", parts) + "}";
	}

	private static Map<String, String> sums(List<Row> rows, Function<Row, String> by)
	{
		final Map<String, long[]> sums = new TreeMap<>();
		for (Row r : rows)
		{
			final long[] sum = sums.computeIfAbsent(by.apply(r), _ -> new long[SUMS]);
			sum[0]++;
			sum[1] += r.level();
			sum[2] += r.adena();
			sum[3] += r.pvp();
			sum[4] += r.pk();
		}
		final Map<String, String> texts = new TreeMap<>();
		sums.forEach((key, sum) -> texts.put(key, Arrays.toString(sum).replace(" ", "")));
		return texts;
	}
}
