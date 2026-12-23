/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (clans): every Mobius call of the clan system in one body file - creation, members, ranks, the clan warehouse,
 * clan levels and clan skills, titles, crests, wars, alliances, announcements, pending invitations.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.sql.CrestTable;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.clan.ClanAccess;
import org.l2jmobius.gameserver.entity.clan.ClanMember;
import org.l2jmobius.gameserver.entity.clan.ClanPrivileges;
import org.l2jmobius.gameserver.entity.clan.Crest;
import org.l2jmobius.gameserver.entity.clan.enums.CrestType;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.holders.ItemHolder;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.clientpackets.RequestJoinAlly;
import org.l2jmobius.gameserver.network.clientpackets.RequestJoinPledge;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.AskJoinPledge;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.serverpackets.JoinPledge;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowInfoUpdate;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAdd;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListAll;
import org.l2jmobius.gameserver.network.serverpackets.PledgeShowMemberListDelete;
import org.l2jmobius.gameserver.network.serverpackets.PledgeSkillList;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * The clan system's hands (ARCHITECTURE 18zc). Only this file (and the siege / raid / hall body files of the clan stages) calls the
 * core for clans; AiClan / AiClanLife / AiClanTalk / AiClanWar decide and call these methods. Every action follows the core's own
 * client packet (RequestAnswerJoinPledge, RequestWithdrawalPledge, RequestOustPledgeMember, RequestAcquireSkill for pledge skills,
 * Clan.levelUpClan, RequestSetPledgeCrest...) so a live player sees exactly what a real clan would show.
 */
final class AiClanCore
{
	private static final Logger LOGGER = Logger.getLogger(AiClanCore.class.getName());

	static final int ADENA = 57;
	/** Clan level items (Clan.levelUpClan): 2-3 Blood Mark, 3-4 Alliance Manifesto, 4-5 Seal of Aspiration. */
	static final int BLOOD_MARK = 1419;
	static final int ALLIANCE_MANIFESTO = 3874;
	static final int SEAL_OF_ASPIRATION = 3870;
	/** Clan skill items (pledgeSkillTree.xml) - the "clan eggs". */
	static final int MEMENTO_MORI = 8160;
	static final int DRAGON_HEART = 8163;
	static final int EARTH_EGG = 8166;
	static final int NONLIVING_NUCLEUS = 8169;
	static final int ANGELIC_ESSENCE = 8172;
	static final int CRADLE_OF_CREATION = 8175;
	static final int DESTRUCTION_TOMBSTONE = 8176;
	static final int[] EGGS =
	{
		MEMENTO_MORI,
		DRAGON_HEART,
		EARTH_EGG,
		NONLIVING_NUCLEUS,
		ANGELIC_ESSENCE,
		CRADLE_OF_CREATION,
		DESTRUCTION_TOMBSTONE
	};
	/** Mana Potion (skill 10001, for_npc) - user 18.11: for the bots' Bishops only, raids and sieges. Core 27.11f: every bot (AiBrain). */
	static final int MANA_POTION = AiBrain.MANA_POTION;
	/** Ranks (power grade): 1 leader (core), 2 officers of the bots, 5 members (RequestAnswerJoinPledge). */
	static final int GRADE_OFFICER = 2;
	static final int GRADE_MEMBER = 5;
	/** ADR-0058 (owner quiz 13.12): rank of an academy pupil (RequestAnswerJoinPledge). */
	static final int GRADE_ACADEMY = 9;
	private static final int WAREHOUSE_FEE = 30;

	private AiClanCore()
	{
	}

	// ---------------------------------------------------------------- lookup

	static Clan clan(int clanId)
	{
		return clanId <= 0 ? null : ClanTable.getInstance().getClan(clanId);
	}

	static Clan clanOf(Player p)
	{
		return p == null ? null : p.getClan();
	}

	/** Core 26.11c: every clan but the craft lab's (closed and peaceful - AiCraftLab.isLabClan): wars, alliances, recruits, the board. */
	static Collection<Clan> clans()
	{
		final Collection<Clan> all = ClanTable.getInstance().getClans();
		return all.stream().noneMatch(c -> AiCraftLab.isLabClan(c.getId())) ? all : all.stream().filter(c -> !AiCraftLab.isLabClan(c.getId())).toList();
	}

	static Clan byName(String name)
	{
		return ClanTable.getInstance().getClanByName(name);
	}

	static boolean exists(String clanName)
	{
		return ClanTable.getInstance().getClanByName(clanName) != null;
	}

	static boolean allyExists(String allyName)
	{
		return ClanTable.getInstance().isAllyExists(allyName);
	}

	/** Names of all members (online or not). */
	static List<String> members(Clan clan)
	{
		return members(clan, true);
	}

	/**
	 * ADR-0058 (owner quiz 13.12): names of the members, the academy pupils with them or without them (AiClan.bots - the full members
	 * who carry the clan's duties; AiClan.everyBot - everybody who talks and gets help).
	 */
	static List<String> members(Clan clan, boolean withAcademy)
	{
		final List<String> names = new ArrayList<>();
		if (clan != null)
		{
			for (ClanMember m : clan.getMembers())
			{
				if (withAcademy || !academyType(m.getPledgeType()))
				{
					names.add(m.getName());
				}
			}
		}
		return names;
	}

	// ---------------------------------------------------------------- ADR-0058 (owner quiz 13.12): the clan academy

	/**
	 * What a clan asks of a member. An academy pupil is a pupil "as on the retail server": no entry share and no regular shares, no
	 * loans, no raids, sieges and wars, no votes, never an officer or the leader, no clan errands and duties; he hears the clan chat and
	 * answers it, gets the clanmates' help and buffs, levels and goes to his 2nd profession like any bot.
	 */
	enum ClanPart
	{
		SHARE,
		LOAN,
		RAID,
		SIEGE,
		WAR,
		VOTE,
		OFFICER,
		ERRAND,
		DUTY,
		CHAT,
		HELP
	}

	/** ADR-0058 (pure, harness): is this sub-unit the academy. */
	static boolean academyType(int pledgeType)
	{
		return pledgeType == Clan.SUBUNIT_ACADEMY;
	}

	/** ADR-0058 (pure, harness): the rank a new member gets by the sub-unit he joins - as RequestAnswerJoinPledge sets it (academy 9, else 5). */
	static int gradeFor(int pledgeType)
	{
		return academyType(pledgeType) ? GRADE_ACADEMY : GRADE_MEMBER;
	}

	/** ADR-0058 (pure, harness): may a member of this sub-unit take this part of the clan's life. */
	static boolean partOpen(int pledgeType, ClanPart part)
	{
		if (!academyType(pledgeType))
		{
			return true;
		}
		return (part == ClanPart.CHAT) || (part == ClanPart.HELP);
	}

	/** ADR-0058: may this member take this part of the clan's life (a clanless player - always). */
	static boolean may(Player p, ClanPart part)
	{
		return !isAcademy(p) || partOpen(Clan.SUBUNIT_ACADEMY, part);
	}

	/** ADR-0058: the player is a pupil of his clan's academy. */
	static boolean isAcademy(Player p)
	{
		return (p != null) && (p.getClan() != null) && academyType(p.getPledgeType());
	}

	/** ADR-0058: the member {@code name} of {@code clan} is a pupil of its academy. */
	static boolean isAcademy(Clan clan, String name)
	{
		final ClanMember m = (clan == null) || (name == null) ? null : clan.getClanMember(name);
		return (m != null) && academyType(m.getPledgeType());
	}

	/**
	 * ADR-0058: a mutual war counts between these two players - as the core decides it (Player#onKillUpdatePvPKarma, Player#getRelation:
	 * an academy member on either side is out of the war, his kill gives karma).
	 */
	static boolean warFoes(Player a, Player b)
	{
		return (a != null) && (b != null) && !isAcademy(a) && !isAcademy(b) && mutualWar(a.getClan(), b.getClan());
	}

	/** ADR-0058: pupils of the clan's academy (for the Clans tab). */
	static int academyCount(Clan clan)
	{
		return clan == null ? 0 : clan.getSubPledgeMembersCount(Clan.SUBUNIT_ACADEMY);
	}

	/** ADR-0058: names of the pupils of the clan's academy (for the Clans tab). */
	static List<String> academyNames(Clan clan)
	{
		final List<String> names = new ArrayList<>();
		if (clan != null)
		{
			for (ClanMember m : clan.getMembers())
			{
				if (academyType(m.getPledgeType()))
				{
					names.add(m.getName());
				}
			}
		}
		return names;
	}

	/**
	 * Members online - live players and the bots. Core 26.11 (user 26.11: "online 0 in the bot clans - must not be"): the core's
	 * {@code ClanMember#isOnline} took a client-less bot for an offline trader, and after a restart the bot was not even linked to its
	 * member row (only EnterWorld links it) - now AiBot links it at spawn (hook H10 makes the core count it too); here a bot of the
	 * clan in the world counts whatever the row says.
	 */
	static List<Player> online(Clan clan)
	{
		final List<Player> list = new ArrayList<>();
		if (clan != null)
		{
			for (ClanMember m : clan.getMembers())
			{
				Player p = m.getPlayer();
				if (p == null)
				{
					final AiBot b = AiClan.bot(m.getName());
					p = (b == null) || !b.isSpawned() ? null : b.getPlayer();
				}
				if ((p != null) && (m.isOnline() || AiBotManager.getInstance().isBot(p)))
				{
					list.add(p);
				}
			}
		}
		return list;
	}

	static String leaderName(Clan clan)
	{
		return clan == null ? "" : clan.getLeaderName();
	}

	static Player leader(Clan clan)
	{
		final ClanMember m = clan == null ? null : clan.getLeader();
		if (m == null)
		{
			return null;
		}
		if (m.getPlayer() != null)
		{
			return m.getPlayer();
		}
		final AiBot b = AiClan.bot(m.getName()); // Core 26.11: a bot leader not linked to its row yet.
		return (b == null) || !b.isSpawned() ? null : b.getPlayer();
	}

	static int grade(Clan clan, String name)
	{
		final ClanMember m = clan == null ? null : clan.getClanMember(name);
		return m == null ? 0 : m.getPowerGrade();
	}

	/** Members allowed in the main clan at its level (core table). */
	static int maxMembers(Clan clan)
	{
		return clan == null ? 0 : clan.getMaxNrOfMembers(0);
	}

	static String itemName(int itemId)
	{
		final org.l2jmobius.gameserver.entity.item.ItemTemplate t = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(itemId);
		return t == null ? "#" + itemId : t.getName();
	}

	// ---------------------------------------------------------------- creation, membership, ranks

	/**
	 * A new clan with {@code leader} at its head (ClanTable.createClan: level 10+, no clan, name 2-16, unique). The create penalty
	 * is cleared first - user 18.11: "join and leave at once, no interval".
	 * @return the clan, or {@code null}
	 */
	static Clan create(Player leader, String name)
	{
		if ((leader == null) || (leader.getClan() != null))
		{
			return null;
		}
		leader.setClanCreateExpiryTime(0);
		final Clan clan = ClanTable.getInstance().createClan(leader, name);
		if (clan != null)
		{
			leader.setPowerGrade(1);
			leader.broadcastUserInfo();
			LOGGER.info("AiClanCore: " + leader.getName() + " founded the clan " + name + " (id " + clan.getId() + ").");
		}
		return clan;
	}

	/**
	 * Adds {@code p} to {@code clan} the way RequestAnswerJoinPledge does (rank 5, privileges, the member lists of everyone online,
	 * the residence skills of a castle). Penalties of the core are cleared (user 18.11).
	 * @return {@code null} on success, or why not
	 */
	static String join(Clan clan, Player p)
	{
		return join(clan, p, 0);
	}

	/**
	 * ADR-0058 (owner quiz 13.12): adds {@code p} to the sub-unit {@code pledgeType} of {@code clan} (0 the main clan, -1 the academy,
	 * the royal guards, the knights) the way RequestAnswerJoinPledge does: an academy pupil gets rank 9 and the level he joined at
	 * (the core graduates him by it at the 2nd profession), anybody else rank 5; the limit is the sub-unit's.
	 * @return {@code null} on success, or why not
	 */
	static String join(Clan clan, Player p, int pledgeType)
	{
		if ((clan == null) || (p == null))
		{
			return "нет клана";
		}
		if (p.getClan() != null)
		{
			return p.getClan() == clan ? null : "уже в клане " + p.getClan().getName();
		}
		if (AiQuestLab.is(p.getName()))
		{
			return "бот лаборатории квестов - без клана"; // ADR-0059: the test bot joins no clan, the craft lab's one included.
		}
		if (AiCraftLab.isLabClan(clan.getId()) != AiCraftLab.isLab(p.getName()))
		{
			return AiCraftLab.isLab(p.getName()) ? "бот лаборатории крафта - только в " + AiCraftLab.CLAN_NAME : "клан " + clan.getName() + " закрыт (лаборатория крафта)"; // Core 26.11c
		}
		if ((pledgeType != 0) && (clan.getSubPledge(pledgeType) == null))
		{
			return "в клане " + clan.getName() + " нет такого подразделения";
		}
		if (clan.getSubPledgeMembersCount(pledgeType) >= clan.getMaxNrOfMembers(pledgeType))
		{
			return (pledgeType == 0 ? "клан полон (" : academyType(pledgeType) ? "академия полна (" : "подразделение полно (") + clan.getMaxNrOfMembers(pledgeType) + ")";
		}
		p.setClanJoinExpiryTime(0);
		clan.setCharPenaltyExpiryTime(0);
		p.sendPacket(new JoinPledge(clan.getId()));
		p.setPledgeType(pledgeType);
		p.setPowerGrade(gradeFor(pledgeType));
		if (academyType(pledgeType))
		{
			p.setLvlJoinedAcademy(p.getLevel());
		}
		clan.addClanMember(p);
		p.setClanPrivileges(clan.getRankPrivs(p.getPowerGrade()));
		p.sendPacket(SystemMessageId.ENTERED_THE_CLAN);
		final SystemMessage sm = new SystemMessage(SystemMessageId.S1_HAS_JOINED_THE_CLAN);
		sm.addString(p.getName());
		clan.broadcastToOnlineMembers(sm);
		if (clan.getCastleId() > 0)
		{
			final org.l2jmobius.gameserver.mechanics.siege.Castle castle = org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleByOwner(clan);
			if (castle != null)
			{
				castle.giveResidentialSkills(p);
			}
		}
		p.sendSkillList();
		clan.broadcastToOtherOnlineMembers(new PledgeShowMemberListAdd(p), p);
		clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		p.sendPacket(new PledgeShowMemberListAll(clan, p));
		p.setClanJoinExpiryTime(0);
		p.broadcastUserInfo();
		return null;
	}

	/**
	 * The member leaves (RequestWithdrawalPledge) or is expelled (RequestOustPledgeMember). No penalty (user 18.11).
	 * @return {@code null} on success, or why not
	 */
	static String remove(Clan clan, String name, boolean expelled)
	{
		final ClanMember m = clan == null ? null : clan.getClanMember(name);
		if (m == null)
		{
			return "не в клане";
		}
		if (m.getObjectId() == clan.getLeaderId())
		{
			return "глава не может уйти";
		}
		final Player p = m.getPlayer();
		clan.removeClanMember(m.getObjectId(), 0);
		clan.setCharPenaltyExpiryTime(0);
		clan.updateClanInDB();
		final SystemMessage sm = new SystemMessage(expelled ? SystemMessageId.CLAN_MEMBER_S1_HAS_BEEN_EXPELLED : SystemMessageId.S1_HAS_WITHDRAWN_FROM_THE_CLAN);
		sm.addString(name);
		clan.broadcastToOnlineMembers(sm);
		clan.broadcastToOnlineMembers(new PledgeShowMemberListDelete(name));
		if (p != null)
		{
			p.setClanJoinExpiryTime(0);
			p.setClanCreateExpiryTime(0);
			if (expelled)
			{
				p.sendMessage("You have been expelled from the clan " + clan.getName() + ".");
			}
			else
			{
				p.sendPacket(SystemMessageId.YOU_HAVE_WITHDRAWN_FROM_THE_CLAN);
			}
			if (!isEmpty(p.getTitle()) && AiClan.isClanTitle(p.getTitle()))
			{
				title(p, "");
			}
			p.broadcastUserInfo();
		}
		return null;
	}

	private static boolean isEmpty(String s)
	{
		return (s == null) || s.isEmpty();
	}

	/** The clan goes to {@code name} at once (the core's own new-leader path). @return success */
	static boolean setLeader(Clan clan, String name)
	{
		final ClanMember m = clan == null ? null : clan.getClanMember(name);
		if ((m == null) || (m.getObjectId() == clan.getLeaderId()))
		{
			return false;
		}
		clan.setNewLeader(m);
		clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		return true;
	}

	/** The clan is dissolved at once (its members become clanless). */
	static void dissolve(Clan clan)
	{
		if (clan != null)
		{
			LOGGER.info("AiClanCore: the clan " + clan.getName() + " is dissolved.");
			ClanTable.getInstance().destroyClan(clan.getId());
		}
	}

	/**
	 * ADR-0087 (owner quiz 19.12, round 5: "dissolve the empty ones"): a clan with no character left leaves the world. A world wipe
	 * deletes the characters, not their clans (GameClient.deleteCharByObjId) - on 19.12 seven clans of the worlds before stood in the
	 * clan table: the strongest ones to join by AiClan.fit, with nobody in them to answer. The alliance, the castle and the auction hall
	 * are let go first (ClanTable.destroyClan frees neither a castle nor an auction hall). A clan with one character left - a live
	 * player's, the companion's - is never touched, nor the craft lab's.
	 * @param deleted character ids deleted a moment ago (the wipe: the clan objects still list them); empty at a server start
	 * @return the names of the clans dissolved
	 */
	static List<String> dissolveEmpty(java.util.Set<Integer> deleted)
	{
		final List<String> gone = new ArrayList<>();
		for (Clan clan : new ArrayList<>(ClanTable.getInstance().getClans()))
		{
			if (AiCraftLab.isLabClan(clan.getId()) || !emptyOf(clan.getMembers().stream().map(ClanMember::getObjectId).toList(), deleted))
			{
				continue;
			}
			try
			{
				leaveAlly(clan);
				final org.l2jmobius.gameserver.mechanics.siege.Castle castle = clan.getCastleId() > 0 ? org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleById(clan.getCastleId()) : null;
				if (castle != null)
				{
					castle.removeOwner(clan);
					AiSiege.quietOwner(castle);
				}
				final org.l2jmobius.gameserver.entity.residences.AuctionableHall hall = org.l2jmobius.gameserver.data.sql.ClanHallTable.getInstance().getClanHallByOwner(clan);
				if (hall != null)
				{
					// As the core takes a hall back for an unpaid fee (AuctionableHall.FeeTask): on auction again, then free.
					org.l2jmobius.gameserver.managers.ClanHallAuctionManager.getInstance().initNPC(hall.getId());
					org.l2jmobius.gameserver.data.sql.ClanHallTable.getInstance().setFree(hall.getId());
				}
				ClanTable.getInstance().destroyClan(clan.getId());
				gone.add(clan.getName() + (castle != null ? " (castle " + castle.getName() + " freed)" : "") + (hall != null ? " (hall " + hall.getName() + " freed)" : ""));
			}
			catch (RuntimeException e)
			{
				LOGGER.warning("AiClanCore: the empty clan " + clan.getName() + " was not dissolved: " + e);
			}
		}
		if (!gone.isEmpty())
		{
			LOGGER.info("AiClanCore: " + gone.size() + " clan(s) without a single character dissolved (ADR-0087): " + String.join(", ", gone) + ".");
		}
		return gone;
	}

	/** ADR-0087 (pure): a clan is empty - it has no member, or every member is among the characters deleted a moment ago. */
	static boolean emptyOf(List<Integer> members, java.util.Set<Integer> deleted)
	{
		for (Integer id : members)
		{
			if ((deleted == null) || !deleted.contains(id))
			{
				return false;
			}
		}
		return true;
	}

	/** Rank of a member: officers 2 (invite, expel, warehouse, titles), members 5; rank 2 privileges are set once per clan. */
	static void setGrade(Clan clan, String name, int grade)
	{
		final ClanMember m = clan == null ? null : clan.getClanMember(name);
		if ((m == null) || (m.getObjectId() == clan.getLeaderId()) || (m.getPowerGrade() == grade) || academyType(m.getPledgeType()))
		{
			return; // ADR-0058 (owner quiz 13.12): an academy pupil keeps rank 9, like RequestPledgeSetMemberPowerGrade refuses it.
		}
		if ((grade == GRADE_OFFICER) && ((clan.getRankPrivs(GRADE_OFFICER).getMask() & ClanAccess.INVITE_MEMBER.getMask()) == 0))
		{
			final ClanPrivileges privs = new ClanPrivileges();
			privs.setPrivileges(ClanAccess.INVITE_MEMBER, ClanAccess.REMOVE_MEMBER, ClanAccess.ACCESS_WAREHOUSE, ClanAccess.ASSIGN_TITLE, ClanAccess.WAR_DECLARATION);
			clan.setRankPrivs(GRADE_OFFICER, privs.getMask());
		}
		m.setPowerGrade(grade);
		final Player p = m.getPlayer();
		if (p != null)
		{
			p.setPowerGrade(grade);
			p.setClanPrivileges(clan.getRankPrivs(grade));
			p.broadcastUserInfo();
		}
		clan.broadcastToOnlineMembers(new PledgeShowMemberListAll(clan, p == null ? clan.getLeader().getPlayer() : p));
	}

	// ---------------------------------------------------------------- invitations of live players

	/**
	 * A live player invited the bot through the client (RequestJoinPledge): the core keeps the request (the bot has no client to
	 * show it). @return the inviter, or {@code null} if no clan invitation is waiting for the bot
	 */
	static Player pendingClanInvite(Player bot)
	{
		final Player partner = bot == null ? null : bot.getRequest().getPartner();
		if ((partner == null) || (partner == bot) || (partner.getRequest().getPartner() != bot) || !(partner.getRequest().getRequestPacket() instanceof RequestJoinPledge) || (partner.getClan() == null) || (bot.getClan() == partner.getClan()))
		{
			return null;
		}
		return partner;
	}

	/** The bot answers a pending invitation (RequestAnswerJoinPledge). @return {@code null} on success, or why not */
	static String answerClanInvite(Player bot, Player inviter, boolean yes)
	{
		if ((bot == null) || (inviter == null))
		{
			return "нет приглашения";
		}
		final Clan clan = inviter.getClan();
		String why = null;
		if (yes)
		{
			// ADR-0058 (owner quiz 13.12): the bot joins the sub-unit the inviter named in his invitation (academy, guards, knights, main).
			final int type = inviter.getRequest().getRequestPacket() instanceof RequestJoinPledge request ? request.getPledgeType() : 0;
			if (bot.getClan() != null)
			{
				why = "уже в клане";
			}
			else if ((clan == null) || !clan.checkClanJoinCondition(inviter, bot, type))
			{
				why = academyType(type) ? "в академию не подходит" : "клан не может принять";
			}
			else
			{
				why = join(clan, bot, type);
			}
		}
		else
		{
			final SystemMessage sm = new SystemMessage(SystemMessageId.S1_DID_NOT_RESPOND_INVITATION_TO_THE_CLAN_HAS_BEEN_CANCELLED);
			sm.addString(bot.getName());
			inviter.sendPacket(sm);
		}
		inviter.getRequest().onRequestResponse();
		return yes ? why : null;
	}

	/**
	 * The bot (leader or officer) invites {@code target}: another bot joins at once by the caller's own decision; a live player who
	 * agreed in words joins at once too (ADR-0055); one who did not gets the game's clan invitation window (AskJoinPledge) and answers
	 * it himself.
	 * @return {@code null} when joined / asked, or why not
	 */
	static String invite(Player bot, Player target, boolean targetAgreed)
	{
		final Clan clan = bot == null ? null : bot.getClan();
		if ((clan == null) || (target == null) || (target == bot))
		{
			return "некого приглашать";
		}
		if (target.getClan() != null)
		{
			return target.getClan() == clan ? null : "уже в клане " + target.getClan().getName();
		}
		if (AiBotManager.getInstance().isBot(target))
		{
			return targetAgreed ? join(clan, target) : "не согласился";
		}
		if (targetAgreed)
		{
			// ADR-0055 (owner report and quiz 12.12): a live player who agreed in words is in at once. The client's window failed him:
			// the core forgets a join request after 15 s (RequestPartner.REQUEST_TIMEOUT) and then drops his "Yes" without a word, an
			// older request's timer clears a newer one earlier still, and the window needs the inviter in his sight.
			return join(clan, target);
		}
		if (bot.getRequest().isProcessingRequest() || target.getRequest().isProcessingRequest())
		{
			return "занят другим запросом";
		}
		final Player asker = bot.isClanLeader() || ((bot.getClanPrivileges().getMask() & ClanAccess.INVITE_MEMBER.getMask()) != 0) ? bot : leader(clan);
		if ((asker == null) || !asker.isOnline())
		{
			return "некому пригласить";
		}
		target.setClanJoinExpiryTime(0);
		clan.setCharPenaltyExpiryTime(0);
		if (!asker.getRequest().setRequest(target, new RequestJoinPledge()))
		{
			return "занят другим запросом";
		}
		target.sendPacket(new AskJoinPledge(asker.getObjectId(), "", 0, clan.getName()));
		return null;
	}

	/**
	 * Core 10.12 (owner quiz 10.12): the trial fight of a bot clan leader and a live player - both to their points on the arena at once
	 * (AiClanTrial). The bot jumps ({@link AiBot#jumpTo} finishes the teleport of a client-less player, like AiPowersWorld); the live
	 * player is teleported by the core (his client answers it).
	 * @return {@code null} when both were moved, or why not
	 */
	static String toArena(AiBot leader, Location leaderAt, Player player, Location playerAt)
	{
		final Player lp = leader == null ? null : leader.getPlayer();
		if ((lp == null) || lp.isDead() || (player == null) || !player.isOnline() || player.isDead() || player.isTeleporting())
		{
			return "некого переносить";
		}
		if (!leader.jumpTo(leaderAt, "clan trial: to the arena"))
		{
			return "глава сейчас не может перенестись";
		}
		player.teleToLocation(playerAt);
		return null;
	}

	/** A live clan leader asked the bot's clan into his alliance (RequestJoinAlly): the bot's leader answers in AiClanWar. */
	static Player pendingAllyInvite(Player bot)
	{
		final Player partner = bot == null ? null : bot.getRequest().getPartner();
		if ((partner == null) || (partner == bot) || (partner.getRequest().getPartner() != bot) || !(partner.getRequest().getRequestPacket() instanceof RequestJoinAlly))
		{
			return null;
		}
		return partner;
	}

	// ---------------------------------------------------------------- the treasury (clan warehouse)

	static ItemContainer warehouse(Clan clan)
	{
		return clan == null ? null : clan.getWarehouse();
	}

	static long treasury(Clan clan)
	{
		final ItemContainer wh = warehouse(clan);
		return wh == null ? 0 : wh.getAdena();
	}

	static int count(Clan clan, int itemId)
	{
		final ItemContainer wh = warehouse(clan);
		final Item item = wh == null ? null : wh.getItemByItemId(itemId);
		return item == null ? 0 : item.getCount();
	}

	static List<Item> clanItems(Clan clan)
	{
		final ItemContainer wh = warehouse(clan);
		return wh == null ? List.of() : new ArrayList<>(wh.getItems());
	}

	/** Adena from the bag into the clan warehouse at a keeper (fee 30, like the client). @return adena put in */
	static int putAdena(Player p, int amount, Npc keeper)
	{
		final Clan clan = p.getClan();
		final Item adena = p.getInventory().getAdenaInstance();
		final int n = Math.min(amount, p.getAdena() - WAREHOUSE_FEE);
		if ((clan == null) || (adena == null) || (n <= 0) || !p.reduceAdena(ItemProcessType.FEE, WAREHOUSE_FEE, keeper, false))
		{
			return 0;
		}
		return p.getInventory().transferItem(ItemProcessType.TRANSFER, p.getInventory().getAdenaInstance().getObjectId(), n, clan.getWarehouse(), p, keeper) != null ? n : 0;
	}

	/** One stack (or a piece of gear) into the clan warehouse. @return count put in */
	static int putItem(Player p, Item item, int count, Npc keeper)
	{
		if (AiCompanion.keeps(p, item))
		{
			return 0; // ADR-0089 (owner quiz 20.12): a thing of the companion's kit never goes into a clan warehouse.
		}
		final Clan clan = p.getClan();
		if ((clan == null) || (item == null) || item.isEquipped() || !item.isDepositable(false) || (p.getInventory().getItemByObjectId(item.getObjectId()) == null) || (p.getAdena() < WAREHOUSE_FEE))
		{
			return 0;
		}
		final boolean newSlot = !item.isStackable() || (clan.getWarehouse().getItemByItemId(item.getId()) == null);
		if (newSlot && !clan.getWarehouse().validateCapacity(1))
		{
			return 0;
		}
		final int n = Math.min(count, item.getCount());
		if (!p.reduceAdena(ItemProcessType.FEE, WAREHOUSE_FEE, keeper, false))
		{
			return 0;
		}
		return p.getInventory().transferItem(ItemProcessType.TRANSFER, item.getObjectId(), n, clan.getWarehouse(), p, keeper) != null ? n : 0;
	}

	/** Adena out of the clan warehouse into the bag (the clan's decision - leader, officer, an approved loan). @return taken */
	static int takeAdena(Player p, int amount, Npc keeper)
	{
		final Clan clan = p.getClan();
		final Item adena = clan == null ? null : clan.getWarehouse().getItemByItemId(ADENA);
		final int n = adena == null ? 0 : Math.min(amount, adena.getCount());
		if (n <= 0)
		{
			return 0;
		}
		return clan.getWarehouse().transferItem(ItemProcessType.TRANSFER, adena.getObjectId(), n, p.getInventory(), p, keeper) != null ? n : 0;
	}

	/** Adena of the clan straight to a person (a bribe paid on joining, a ransom of a peace): clan warehouse -> his bag. */
	static int pay(Clan clan, Player to, int amount)
	{
		final Item adena = clan == null ? null : clan.getWarehouse().getItemByItemId(ADENA);
		final int n = adena == null ? 0 : Math.min(amount, adena.getCount());
		if ((n <= 0) || (to == null))
		{
			return 0;
		}
		return clan.getWarehouse().transferItem(ItemProcessType.TRANSFER, adena.getObjectId(), n, to.getInventory(), to, null) != null ? n : 0;
	}

	/** Adena of a person straight into the clan warehouse (an entry fee, a ransom). @return paid */
	static int payIn(Player from, Clan clan, int amount)
	{
		final Item adena = from == null ? null : from.getInventory().getAdenaInstance();
		final int n = adena == null ? 0 : Math.min(amount, from.getAdena());
		if ((n <= 0) || (clan == null))
		{
			return 0;
		}
		return from.getInventory().transferItem(ItemProcessType.TRANSFER, adena.getObjectId(), n, clan.getWarehouse(), from, null) != null ? n : 0;
	}

	/** A piece of the clan warehouse straight to a person (gear promised to a recruit). */
	static Item give(Clan clan, int objectId, Player to)
	{
		final Item item = clan == null ? null : clan.getWarehouse().getItemByObjectId(objectId);
		if ((item == null) || (to == null) || !to.getInventory().validateCapacityByItemId(item.getId()))
		{
			return null;
		}
		return clan.getWarehouse().transferItem(ItemProcessType.TRANSFER, objectId, item.getCount(), to.getInventory(), to, null);
	}

	/** One item (by object id) out of the clan warehouse. @return the item in the bag, or {@code null} */
	static Item takeItem(Player p, int objectId, int count, Npc keeper)
	{
		final Clan clan = p.getClan();
		final Item item = clan == null ? null : clan.getWarehouse().getItemByObjectId(objectId);
		if ((item == null) || !p.getInventory().validateCapacityByItemId(item.getId()))
		{
			return null;
		}
		return clan.getWarehouse().transferItem(ItemProcessType.TRANSFER, objectId, Math.min(count, item.getCount()), p.getInventory(), p, keeper);
	}

	// ---------------------------------------------------------------- level, reputation, skills

	static int level(Clan clan)
	{
		return clan == null ? 0 : clan.getLevel();
	}

	static int rep(Clan clan)
	{
		return clan == null ? 0 : clan.getReputationScore();
	}

	static void addRep(Clan clan, int points)
	{
		if ((clan != null) && (points != 0))
		{
			if (points > 0)
			{
				clan.addReputationScore(points);
			}
			else
			{
				clan.takeReputationScore(-points);
			}
			clan.updateClanInDB();
			clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		}
	}

	/** SP of the leader the next level needs (Clan.levelUpClan), 0 when the level costs reputation / members instead. */
	static long levelSp(int level)
	{
		return switch (level)
		{
			case 0 -> 20_000;
			case 1 -> 100_000;
			case 2 -> 350_000;
			case 3 -> 1_000_000;
			case 4 -> 2_500_000;
			default -> 0;
		};
	}

	/** Adena of the leader the next level needs. */
	static int levelAdena(int level)
	{
		return level == 0 ? 650_000 : level == 1 ? 2_500_000 : 0;
	}

	/** Item the next level needs (0 = none). */
	static int levelItem(int level)
	{
		return level == 2 ? BLOOD_MARK : level == 3 ? ALLIANCE_MANIFESTO : level == 4 ? SEAL_OF_ASPIRATION : 0;
	}

	/** ADR-0087: an item a clan level needs (Blood Mark, Alliance Manifesto, Seal of Aspiration - the levels 3, 4 and 5). */
	static boolean isLevelItem(int itemId)
	{
		return (itemId == BLOOD_MARK) || (itemId == ALLIANCE_MANIFESTO) || (itemId == SEAL_OF_ASPIRATION);
	}

	/** Reputation the next level needs (Feature.ini ClanLevel6Cost...; levels 5+). */
	static int levelRep(int level)
	{
		return switch (level)
		{
			case 5 -> org.l2jmobius.gameserver.config.FeatureConfig.CLAN_LEVEL_6_COST;
			case 6 -> org.l2jmobius.gameserver.config.FeatureConfig.CLAN_LEVEL_7_COST;
			case 7 -> org.l2jmobius.gameserver.config.FeatureConfig.CLAN_LEVEL_8_COST;
			default -> 0;
		};
	}

	/** Members the next level needs (Feature.ini ClanLevel6Requirement...; user 18.11: 15 / 25 / 35). */
	static int levelMembers(int level)
	{
		return switch (level)
		{
			case 5 -> org.l2jmobius.gameserver.config.FeatureConfig.CLAN_LEVEL_6_REQUIREMENT;
			case 6 -> org.l2jmobius.gameserver.config.FeatureConfig.CLAN_LEVEL_7_REQUIREMENT;
			case 7 -> org.l2jmobius.gameserver.config.FeatureConfig.CLAN_LEVEL_8_REQUIREMENT;
			default -> 0;
		};
	}

	static long sp(Player p)
	{
		return p == null ? 0 : p.getSp();
	}

	/** The leader raises the clan one level (the core's own Clan.levelUpClan: SP, adena, item / reputation, members). */
	static boolean levelUp(Player leader)
	{
		final Clan clan = leader == null ? null : leader.getClan();
		if ((clan == null) || !leader.isClanLeader())
		{
			return false;
		}
		final int before = clan.getLevel();
		final boolean ok = clan.levelUpClan(leader);
		if (ok && (clan.getLevel() > before))
		{
			LOGGER.info("AiClanCore: the clan " + clan.getName() + " is now level " + clan.getLevel() + ".");
		}
		return ok && (clan.getLevel() > before);
	}

	/** Clan skills the clan can learn now by level (SkillTreeData.getAvailablePledgeSkills), cheapest reputation first. */
	static List<SkillLearn> learnable(Clan clan)
	{
		if (clan == null)
		{
			return List.of();
		}
		final List<SkillLearn> list = new ArrayList<>(SkillTreeData.getInstance().getAvailablePledgeSkills(clan));
		list.sort((a, b) -> Integer.compare(a.getLevelUpSp(), b.getLevelUpSp()));
		return list;
	}

	/** The item (egg) a clan skill level needs, 0 if none. */
	static int skillItem(SkillLearn s)
	{
		for (ItemHolder h : s.getRequiredItems())
		{
			return h.getId();
		}
		return 0;
	}

	/**
	 * The leader learns a clan skill the way RequestAcquireSkill (pledge) does: reputation, the item from the bag, the skill to the
	 * clan, the new skill list to everyone. @return {@code null} on success, or why not
	 */
	static String learn(Player leader, SkillLearn s, Npc master)
	{
		final Clan clan = leader == null ? null : leader.getClan();
		if ((clan == null) || !leader.isClanLeader())
		{
			return "не глава";
		}
		if (clan.getReputationScore() < s.getLevelUpSp())
		{
			return "мало репутации (" + clan.getReputationScore() + " из " + s.getLevelUpSp() + ")";
		}
		for (ItemHolder h : s.getRequiredItems())
		{
			if (leader.getInventory().getInventoryItemCount(h.getId(), -1) < h.getCount())
			{
				return "нет " + h.getId();
			}
		}
		for (ItemHolder h : s.getRequiredItems())
		{
			if (!leader.destroyItemByItemId(ItemProcessType.FEE, h.getId(), h.getCount(), master, true))
			{
				return "предмет не взят";
			}
		}
		if (s.getLevelUpSp() > 0)
		{
			clan.takeReputationScore(s.getLevelUpSp());
			final SystemMessage cr = new SystemMessage(SystemMessageId.S1_POINTS_HAVE_BEEN_DEDUCTED_FROM_THE_CLAN_S_REPUTATION_SCORE);
			cr.addInt(s.getLevelUpSp());
			leader.sendPacket(cr);
		}
		final Skill skill = SkillData.getInstance().getSkill(s.getSkillId(), s.getSkillLevel());
		if (skill == null)
		{
			return "нет такого скилла";
		}
		clan.addNewSkill(skill);
		clan.broadcastToOnlineMembers(new PledgeSkillList(clan));
		clan.broadcastToOnlineMembers(new PledgeShowInfoUpdate(clan));
		clan.updateClanInDB();
		LOGGER.info("AiClanCore: the clan " + clan.getName() + " learned " + s.getName() + " " + s.getSkillLevel() + ".");
		return null;
	}

	/** Names of the clan's skills with levels: "Clan Vitality 2". */
	static List<String> skillNames(Clan clan)
	{
		final List<String> list = new ArrayList<>();
		if (clan != null)
		{
			for (Skill s : clan.getAllSkills())
			{
				list.add(s.getName() + " " + s.getLevel());
			}
		}
		return list;
	}

	static int skillCount(Clan clan)
	{
		return clan == null ? 0 : clan.getAllSkills().size();
	}


	// ---------------------------------------------------------------- wars and alliances

	/** {@code a} declares war on {@code b} (RequestStartPledgeWar: ClanTable.storeClanWars). */
	static void declareWar(Clan a, Clan b)
	{
		if ((a == null) || (b == null) || a.isAtWarWith(b.getId()) || AiCraftLab.isLabClan(a.getId()) || AiCraftLab.isLabClan(b.getId()))
		{
			return; // Core 26.11c: the craft lab's clan has no wars.
		}
		ClanTable.getInstance().storeClanWars(a.getId(), b.getId());
		refresh(a);
		refresh(b);
	}

	/** The war of {@code a} on {@code b} (and back) ends (RequestStopPledgeWar). */
	static void endWar(Clan a, Clan b)
	{
		if ((a == null) || (b == null))
		{
			return;
		}
		if (a.isAtWarWith(b.getId()))
		{
			ClanTable.getInstance().deleteClanWars(a.getId(), b.getId());
		}
		if (b.isAtWarWith(a.getId()))
		{
			ClanTable.getInstance().deleteClanWars(b.getId(), a.getId());
		}
		refresh(a);
		refresh(b);
	}

	static boolean mutualWar(Clan a, Clan b)
	{
		return (a != null) && (b != null) && a.isAtWarWith(b.getId()) && b.isAtWarWith(a.getId());
	}

	/** Clans that declared war on {@code clan} (it may answer). */
	static List<Integer> attackers(Clan clan)
	{
		return clan == null ? List.of() : new ArrayList<>(clan.getAttackerList());
	}

	static List<Integer> wars(Clan clan)
	{
		return clan == null ? List.of() : new ArrayList<>(clan.getWarList());
	}

	private static void refresh(Clan clan)
	{
		for (Player p : clan.getOnlineMembers(0))
		{
			p.broadcastUserInfo();
		}
	}

	/** The leader of {@code clan} (level 5+) creates an alliance (Clan.createAlly). @return success */
	static boolean createAlly(Player leader, String name)
	{
		final Clan clan = leader == null ? null : leader.getClan();
		if ((clan == null) || (clan.getAllyId() > 0))
		{
			return clan != null;
		}
		clan.setAllyPenaltyExpiryTime(0, 0);
		clan.createAlly(leader, name);
		return clan.getAllyId() > 0;
	}

	/** {@code guest} joins the alliance of {@code host} (RequestAnswerJoinAlly). */
	static boolean joinAlly(Clan host, Clan guest)
	{
		if ((host == null) || (guest == null) || (host.getAllyId() <= 0) || (guest.getAllyId() > 0) || AiCraftLab.isLabClan(host.getId()) || AiCraftLab.isLabClan(guest.getId()))
		{
			return false; // Core 26.11c: nor alliances.
		}
		guest.setAllyId(host.getAllyId());
		guest.setAllyName(host.getAllyName());
		guest.setAllyPenaltyExpiryTime(0, 0);
		guest.changeAllyCrest(host.getAllyCrestId(), true);
		guest.updateClanInDB();
		refresh(guest);
		refresh(host);
		return true;
	}

	/** {@code clan} leaves its alliance; its head dissolves it. */
	static void leaveAlly(Clan clan)
	{
		if ((clan == null) || (clan.getAllyId() <= 0))
		{
			return;
		}
		if (clan.getAllyId() == clan.getId())
		{
			final Player leader = leader(clan);
			for (Clan c : allies(clan))
			{
				if (c != clan)
				{
					leaveAlly(c);
				}
			}
			if (leader != null)
			{
				clan.dissolveAlly(leader);
			}
			return;
		}
		clan.setAllyId(0);
		clan.setAllyName(null);
		clan.changeAllyCrest(0, true);
		clan.setAllyPenaltyExpiryTime(0, 0);
		clan.updateClanInDB();
		refresh(clan);
	}

	static List<Clan> allies(Clan clan)
	{
		return (clan == null) || (clan.getAllyId() <= 0) ? List.of() : new ArrayList<>(ClanTable.getInstance().getClanAllies(clan.getAllyId()));
	}

	/** A live clan leader's alliance invitation answered by the bot leader (RequestAnswerJoinAlly). */
	static boolean answerAllyInvite(Player bot, Player inviter, boolean yes)
	{
		boolean ok = false;
		if (yes && (inviter.getClan() != null) && (bot.getClan() != null) && inviter.getClan().checkAllyJoinCondition(inviter, bot))
		{
			ok = joinAlly(inviter.getClan(), bot.getClan());
		}
		inviter.getRequest().onRequestResponse();
		return ok;
	}

	/** Adena of the clan spent outside (mercenaries, fees). @return spent */
	static int transferOut(Clan clan, int amount)
	{
		final Item adena = clan == null ? null : clan.getWarehouse().getItemByItemId(ADENA);
		if ((adena == null) || (adena.getCount() < amount))
		{
			return 0;
		}
		return clan.getWarehouse().destroyItemByItemId(ItemProcessType.FEE, ADENA, amount, null, null) != null ? amount : 0;
	}

	/** Adena from one clan warehouse to another (a ransom of a peace, a payment between allies). @return moved */
	static int transfer(Clan from, Clan to, int amount)
	{
		final Item adena = from == null ? null : from.getWarehouse().getItemByItemId(ADENA);
		final int n = adena == null ? 0 : Math.min(amount, adena.getCount());
		if ((n <= 0) || (to == null))
		{
			return 0;
		}
		return from.getWarehouse().transferItem(ItemProcessType.TRANSFER, adena.getObjectId(), n, to.getWarehouse(), null, null) != null ? n : 0;
	}

	// ---------------------------------------------------------------- looks

	/** Title over the head (16 characters, latin - the client has no Cyrillic). */
	static void title(Player p, String title)
	{
		if (p == null)
		{
			return;
		}
		final String t = title == null ? "" : (title.length() > 16 ? title.substring(0, 16) : title);
		if (!t.equals(p.getTitle()))
		{
			p.setTitle(t);
			p.broadcastTitleInfo();
		}
	}

	/** The small crest (at most 256 bytes as RequestSetPledgeCrest; user 18.11: a bot clan at any level, a player's needs 3). @return success */
	static boolean crest(Clan clan, byte[] data)
	{
		if ((clan == null) || (data == null) || (data.length > 256))
		{
			return false;
		}
		final Crest crest = CrestTable.getInstance().createCrest(data, CrestType.PLEDGE);
		if (crest == null)
		{
			return false;
		}
		clan.changeClanCrest(crest.getId());
		return true;
	}

	static boolean hasCrest(Clan clan)
	{
		return (clan != null) && (clan.getCrestId() > 0);
	}

	/** Core 18.11d: the alliance crest of the alliance this clan heads (8 x 12 in the client's format, at most 192 bytes). */
	static boolean allyCrest(Clan head, byte[] data)
	{
		if ((head == null) || (data == null) || (data.length > 192) || (head.getAllyId() <= 0) || (head.getAllyId() != head.getId()))
		{
			return false;
		}
		final Crest crest = CrestTable.getInstance().createCrest(data, CrestType.ALLY);
		if (crest == null)
		{
			return false;
		}
		head.changeAllyCrest(crest.getId(), false);
		return true;
	}

	/** Core 18.11d: the bytes of a crest as the client uploaded it (the reference of the format), or null. */
	static byte[] crestData(int crestId)
	{
		if (crestId <= 0)
		{
			return null;
		}
		final Crest c = CrestTable.getInstance().getCrest(crestId);
		return c == null ? null : c.getData();
	}

	/** Core 18.11d: the datapack's reference price of an item (the bot shop sells bot-only things at it). */
	static int refPrice(int itemId)
	{
		final org.l2jmobius.gameserver.entity.item.ItemTemplate t = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(itemId);
		return t == null ? 0 : (int) Math.min(Integer.MAX_VALUE, t.getReferencePrice());
	}

	/** Core 18.11d, for the crest reference: //aibot clanlevel N - the GM's own clan to level N (a crest needs 3). */
	static String setClanLevel(Player gm, int level)
	{
		final Clan clan = gm.getClan();
		if (clan == null)
		{
			return "Сначала создай клан (Village Master, 10+ ур.).";
		}
		clan.changeLevel(Math.max(0, Math.min(8, level)));
		return "Клан " + clan.getName() + " теперь " + clan.getLevel() + " уровня.";
	}

	// ---------------------------------------------------------------- chat

	/** A line in the clan / alliance chat (AiSocial.say routes CLAN / ALLIANCE). */
	static void say(Player bot, ChatType channel, String text, boolean model)
	{
		if (model)
		{
			AiSocial.sayModel(bot, channel, text);
		}
		else
		{
			AiSocial.say(bot, channel, text);
		}
	}

	/** An announcement to everybody online (user 18.11: war declared, castle taken, new PvP leader). */
	static void announce(String text)
	{
		if ((text == null) || text.isBlank() || !AiLife.clanAnnounce())
		{
			return;
		}
		final String line = AiSocial.transliterate(text);
		final CreatureSay cs = new CreatureSay(null, ChatType.ANNOUNCEMENT, "", line);
		for (Player p : World.getPlayers())
		{
			if (!AiBotManager.getInstance().isBot(p))
			{
				p.sendPacket(cs);
			}
		}
		LOGGER.info("AiClanCore: announcement: " + text);
	}

	/** Players (bots and live) online - for the PvP / PK tables. */
	static Collection<Player> players()
	{
		return World.getPlayers();
	}

	/** A clan message to one live player (system line). */
	static void tell(Player p, String text)
	{
		if ((p != null) && !AiBotManager.getInstance().isBot(p))
		{
			p.sendMessage(AiSocial.transliterate(text));
		}
	}
}
