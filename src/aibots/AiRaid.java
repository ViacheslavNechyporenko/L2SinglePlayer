/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c, stage 5 (user quiz 18.11): clan raids on raid bosses - choosing a boss by the squad's levels (the raid curse at +8),
 * a full party (tank, Destroyers, mages, Bishops), resurrection scrolls bought before, full buffs, the fight by roles (the tank holds
 * and takes the boss back at once, healers heal, the Destroyer below his thresholds, the boss's healers and nurses first), quick
 * resurrections, mana potions of the Bishops, the loot into the clan warehouse, reputation.
 * Core 18.11d (user quiz 18.11 #2): the grade gate (RB 40+ C, 52+ B, 62+ A - full set and jewels, healers one grade lower), several
 * squads in a real command channel, help (clanless bots, allies, friends of other clans, live players) for an equal share of the drop
 * by lot, the minor epics with all clans together (truce in the fight, the drop without protection, a brawl for it), war enemies who
 * come to spoil a raid (healers, aggro, a theft at the end, an attack after the kill), tactics of the bosses (the datapack scripts of
 * the minor epics, the skills of every boss). Body file: raid bosses, skills, items, parties, command channels.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.entity.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.entity.actor.enums.npc.RaidBossStatus;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.actor.instance.RaidBoss;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.groups.CommandChannel;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.item.enums.BodyPart;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.GrandBossManager;
import org.l2jmobius.gameserver.managers.RaidBossSpawnManager;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager;

/**
 * A clan raid (ARCHITECTURE 18zc / 18zd): CALL (the chief, members answer by character; helpers asked when roles are missing) - GATHER
 * (out of their parties, 2 resurrection scrolls, the clan hall's buffs and teleport, to the rally point) - BUFF (one party per squad,
 * the command channel of the squads) - FIGHT (roles every tick, tactics of the boss) - LOOT (the drop picked up, 1 min) - SHARE (the
 * lot of an equal share when helpers came) - END (reputation, merits, the loot into the clan warehouse). A wipe (60 % dead), war
 * enemies twice as many, or 25 min - retreat.
 */
final class AiRaid
{
	static final String RAIDS = "raids:";
	static final int RES_SCROLL = 737;
	static final int STRATEGY_GUIDE = 8871;
	static final int CLAN_IMPERIUM = 391;
	static final int[] MINOR_EPICS =
	{
		29001,
		29006,
		29014,
		29022
	};
	private static final int QUEEN_ANT = 29001;
	private static final int CORE = 29006;
	private static final int ORFEN = 29014;
	private static final int ZAKEN = 29022;
	/** Healers / nurses of a boss - killed first (the datapack scripts: Nurse Ant, Riba Iren, Susceptor). */
	private static final Set<Integer> KILL_FIRST = Set.of(29003, 29018, 29011);
	/** Orfen's nest - she flees there below 50 % HP and comes back at 95 % (ai/bosses/Orfen). */
	private static final Location ORFEN_NEST = new Location(43728, 17220, -4342);
	/** Clan quests 508 / 509 emulated for a bot clan: boss -> {min rep, max rep, clan level}; x5 (user 18.11). */
	private static final Map<Integer, int[]> QUEST_BOSSES = Map.ofEntries(Map.entry(25252, new int[]
	{
		65,
		100,
		5
	}), Map.entry(25140, new int[]
	{
		40,
		75,
		5
	}), Map.entry(25255, new int[]
	{
		30,
		65,
		5
	}), Map.entry(25245, new int[]
	{
		105,
		140,
		5
	}), Map.entry(25051, new int[]
	{
		40,
		75,
		5
	}), Map.entry(25524, new int[]
	{
		60,
		95,
		5
	}), Map.entry(25290, new int[]
	{
		180,
		215,
		6
	}), Map.entry(25293, new int[]
	{
		430,
		465,
		6
	}), Map.entry(25523, new int[]
	{
		380,
		415,
		6
	}), Map.entry(25322, new int[]
	{
		220,
		255,
		6
	}), Map.entry(25514, new int[]
	{
		130,
		165,
		6
	}));
	/**
	 * User 18.11 #2 "the minor epics and 10-15 special bosses by the guides": what the chief tells the squad before the fight. The four
	 * minor epics by their datapack scripts (this server's real mechanics), the quest bosses by their skills (datapack npcs).
	 */
	private static final Map<Integer, String> TACTICS = Map.ofEntries( //
		Map.entry(QUEEN_ANT, "Королева: няньки лечат её каждую секунду и встают через 10 с - двое ДД всё время режут нянь, остальные на Королеву; танк держит её в гнезде."), //
		Map.entry(CORE, "Кор: каждую минуту лезут Рыцари Смерти, Призраки и Суцепторы - Суцепторов сразу, рыцарей с хилов снимаем, Кор не ходит."), //
		Map.entry(ORFEN, "Орфен: кто бьёт её с 300-1000, того тянет и парализует - маги и лучники стоят вплотную; ниже половины она бежит в гнездо и лечится - сразу за ней; Рибу Ирен первой."), //
		Map.entry(ZAKEN, "Закен: только днём - ночью он лечится и прыгает; на 75/50/25 % телепортируется - все к нему; кого раскидает по кораблю - бегом назад."), //
		Map.entry(25252, "Фемида: паралич и слабость - хилы снимают паралич с танка, магия ветром издалека."), //
		Map.entry(25140, "Гекатон: Твистер по площади - маги и хилы врозь, паралич снимать."), //
		Map.entry(25255, "Тифон: снимает бафы - бафферы сразу перебафывают; Смертельный удар по танку - хилить заранее."), //
		Map.entry(25245, "Глаки: яд, кровь и Аура огня - лечим яд и кровь, дальние стоят дальше."), //
		Map.entry(25051, "Рахха: огненный удар и тьма - хилы держат дальних."), //
		Map.entry(25524, "Огненный Гигант: огненный удар по площади - не толпиться."), //
		Map.entry(25290, "Даймон: сон, сжигание маны, высасывает HP - Бишопам зелья раньше, бить без остановки."), //
		Map.entry(25293, "Хестия: сон, замедление, Аура огня - будить спящих хилом, дальние врозь."), //
		Map.entry(25523, "Чумной Голем: снимает бафы и бьёт Смертельным ударом - перебафывать, танку хил с запасом."), //
		Map.entry(25322, "Фальстон: держит на месте и бьёт тьмой - снимать захват с танка."), //
		Map.entry(25514, "Королева Шиид: захват - снимать захват, танк на месте."));
	private static final int REP_MULT = 5;
	private static final long RAID_GAP_MS = 150 * 60_000L;
	private static final long WINDOW_MS = 6 * 3_600_000L;
	/** A minor epic of all the clans is raised this long before its hour (ms). The gathering of a clan raid - AiRaidGather.GATHER_MS (ADR-0089). */
	private static final long EPIC_GATHER_MS = 20 * 60_000L;
	private static final long BUFF_MS = 150_000;
	private static final long FIGHT_MS = 25 * 60_000L;
	/** A bot this close to the boss is in the fight (the same as the status line "at the boss"). */
	private static final int FIGHT_NEAR = 1500;
	private static final long LOOT_MS = 60_000;
	private static final long SHARE_MS = 120_000;
	private static final long BRAWL_MS = 180_000;
	private static final long LIVE_ANSWER_MS = 4 * 60_000L;
	private static final long EPIC_GAP_MS = 3 * 3_600_000L;
	/** Core 03.12 (user quiz 03.12: "a raid boss only with a full party"): a squad is 9 (was 7-9); a live caller is one of his squad's 9. */
	private static final int MIN_PARTY = 9;
	/** Skill id of Ultimate Defense (the tank's opening against a boss with guards, ADR-1007). */
	private static final int ULTIMATE_DEFENSE = 110;
	static final int MAX_PARTY = 9;
	static final int CURSE_GAP = 8;
	private static final int SEE_STRIKE = 3000;
	private static final Random RND = new Random();

	enum Phase
	{
		GATHER,
		BUFF,
		FIGHT,
		LOOT,
		SHARE
	}

	enum Role
	{
		TANK,
		HEALER,
		DESTROYER,
		DD,
		BUFFER
	}

	/** Why someone is in the raid (user 18.11 #2: helpers get an equal share of the drop by lot). */
	enum Help
	{
		CLAN,
		ALLY,
		FRIEND,
		CLANLESS,
		LIVE
	}

	/** What war enemies do at a raid (user 18.11 #2: "every time differently"). */
	enum Tactic
	{
		HEALERS("бьём их хилов и бафферов"),
		AGGRO("сбиваем им агро владыки"),
		STEAL("ждём конца и забираем владыку себе"),
		AFTER("ждём, пока убьют, и бьём ослабших за дроп");

		final String words;

		Tactic(String words)
		{
			this.words = words;
		}
	}

	static final class Squad
	{
		/** ADR-0089: after the raid is called this map is never changed in place - AiRaidGather replaces it whole (other threads read it). */
		volatile Map<String, Role> roles = new LinkedHashMap<>();
		volatile String leader = "";
	}

	record Transfer(String from, String to, int objectId, String item)
	{
	}

	static final class Raid
	{
		final int clanId;
		final int bossId;
		final String bossName;
		final int bossLevel;
		/** ADR-0118: the lowest level of the boss and its guards - nobody more than {@link #CURSE_GAP} above it goes (an epic - the boss's own). */
		final int curseLevel;
		final int x;
		final int y;
		final int z;
		final String caller;
		final boolean playerLed;
		final int epicId;
		final List<Squad> squads = new ArrayList<>();
		/** Every bot in the raid (clan and helpers) -> its role. ADR-0089: replaced whole by AiRaidGather when a member is out / in, never changed in place. */
		volatile Map<String, Role> roles = new LinkedHashMap<>();
		final Map<String, Help> help = new ConcurrentHashMap<>();
		/** Live helpers who said "иду" (user 18.11 #2) or asked to come along and got a seat (ADR-0089). */
		final Set<String> live = ConcurrentHashMap.newKeySet();
		/** ADR-0089: live players who asked to come along when every seat was taken - seated at the start if somebody did not come. */
		final Set<String> liveWait = ConcurrentHashMap.newKeySet();
		/** ADR-0089: when the invitation window was sent to a live helper last. */
		final Map<String, Long> liveInvited = new ConcurrentHashMap<>();
		final Map<String, Map<Integer, Integer>> before = new HashMap<>();
		final Set<String> grieved = new LinkedHashSet<>();
		final Set<Integer> strikeRolled = new LinkedHashSet<>();
		final List<Transfer> transfers = new ArrayList<>();
		/** ADR-0058 (owner quiz 13.12): the bosses this raid turned away from ("другой РБ") - in memory of this one raid only, never for all or for good. */
		final Set<Integer> refused = new LinkedHashSet<>();
		Phase phase = Phase.GATHER;
		long phaseAt = System.currentTimeMillis();
		String partyLeader = "";
		long tankEngaged;
		/** ADR-1007: the tank's opening with Ultimate Defense was tried (once a raid). */
		boolean udOpened;
		boolean ccDone;
		boolean brawl;
		boolean called;
		/** ADR-0090: the bots taken at the call - the gathering counts "7 of 9" from it, not from who is left after the drops. */
		int calledSize;
		/** ADR-0090: since when fewer than half of the raid is alive at the boss (0 - not so now). */
		long thinSince;
		String note = "";
		/** ADR-0091: the record of the fight - who was hit and who died when (AiRaidReview). */
		final AiRaidReview.Fight fight = new AiRaidReview.Fight();
		/** P5 (ADR-0059): when the last RAID status line of this raid was written (debug log only, at most one a minute). */
		long dbgStatusAt;

		Raid(int clanId, Npc boss, int x, int y, int z, String caller, boolean playerLed, int epicId)
		{
			this.clanId = clanId;
			this.bossId = boss.getId();
			this.bossName = boss.getName();
			this.bossLevel = boss.getLevel();
			this.curseLevel = epicId > 0 ? boss.getLevel() : AiRaidGuards.curseLevel(boss);
			this.x = x;
			this.y = y;
			this.z = z;
			this.caller = caller;
			this.playerLed = playerLed;
			this.epicId = epicId;
		}

		boolean helped()
		{
			return !live.isEmpty() || help.values().stream().anyMatch(h -> h != Help.CLAN);
		}

		Squad squadOf(String name)
		{
			for (Squad q : squads)
			{
				if (q.roles.containsKey(name))
				{
					return q;
				}
			}
			return squads.isEmpty() ? null : squads.get(0);
		}
	}

	/** War enemies on their way to spoil a raid (user 18.11 #2). */
	static final class Strike
	{
		final int clanId;
		final int targetClanId;
		final int bossId;
		final Tactic tactic;
		final Set<String> members = new LinkedHashSet<>();
		final long created = System.currentTimeMillis();
		final int sx;
		final int sy;
		final int sz;
		boolean struck;
		long aggroUntil;

		Strike(int clanId, int targetClanId, int bossId, Tactic tactic, int sx, int sy, int sz)
		{
			this.clanId = clanId;
			this.targetClanId = targetClanId;
			this.bossId = bossId;
			this.tactic = tactic;
			this.sx = sx;
			this.sy = sy;
			this.sz = sz;
		}
	}

	/** A minor epic for all clans (user 18.11 #2): the strongest calls, the others decide; truce in the fight, then a brawl for the drop. */
	static final class Epic
	{
		final int bossId;
		final String bossName;
		final int callerClanId;
		final long startAt;
		final int x;
		final int y;
		final int z;
		final Set<Integer> clans = new LinkedHashSet<>();
		boolean raised;
		boolean fighting;
		long brawlUntil;
		CommandChannel cc;

		Epic(Npc boss, int callerClanId, long startAt, int[] point)
		{
			this.bossId = boss.getId();
			this.bossName = boss.getName();
			this.callerClanId = callerClanId;
			this.startAt = startAt;
			this.x = point[0];
			this.y = point[1];
			this.z = point[2];
		}
	}

	/** Traits of a boss from its skills (user 18.11 #2 "by the datapack"): what the healers, buffers and casters do about it. */
	record BossInfo(boolean cancel, boolean reflect, boolean shield, boolean drain, boolean mpDrain, boolean disable, boolean poison, boolean aoe, boolean burst)
	{
	}

	/** ADR-0058 (owner quiz 13.12): what an order to a raid (cancel, another boss) came to; the words are the caller's (Russian in the clan chat, English for the GM). */
	enum OrderCode
	{
		OK,
		NO_RAID,
		TOO_LATE,
		EPIC,
		NO_OTHER,
		NO_SUCH_BOSS
	}

	/**
	 * ADR-0058: the result of an order.
	 * @param boss the raid's boss after the order (the cancelled one, the new one or the kept one); "" without a raid
	 * @param phase the phase the order met; {@code null} without a raid
	 */
	record OrderResult(OrderCode code, String boss, int level, Phase phase)
	{
	}

	/** ADR-0058: a raid going now, for the GM's command and the board. */
	record RaidRow(int clanId, String clan, String boss, int level, Phase phase, int squads, int members, int live, boolean helped, boolean epic)
	{
	}

	private static final Map<Integer, Raid> RAIDS_OF = new ConcurrentHashMap<>();
	static final Map<String, Integer> MEMBER = new ConcurrentHashMap<>();
	private static final Map<String, List<Integer>> LOOT = new ConcurrentHashMap<>();
	private static final Map<String, AiErrand> PREP = new ConcurrentHashMap<>();
	private static final Map<Integer, Strike> STRIKES = new ConcurrentHashMap<>();
	private static final Map<String, Integer> STRIKER = new ConcurrentHashMap<>();
	private static final Map<Integer, Epic> EPICS = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> EPIC_LAST = new ConcurrentHashMap<>();
	static final Map<String, Integer> LIVE_OFFERS = new ConcurrentHashMap<>();
	private static final Map<String, Long> LIVE_ASKED = new ConcurrentHashMap<>();
	private static final Map<Integer, BossInfo> INFO = new ConcurrentHashMap<>();
	private static final Map<String, Long> NURSE_DUTY = new ConcurrentHashMap<>();
	/** ADR-0058: one order (cancel / another boss) at a time - the clan chat and the GM come from different threads. */
	private static final Object ORDERS = new Object();
	private static long _last;

	private AiRaid()
	{
	}

	static boolean isBishop(Player p)
	{
		return (p != null) && ((p.getPlayerClass() == PlayerClass.BISHOP) || (p.getPlayerClass() == PlayerClass.CARDINAL));
	}

	private static boolean isDestroyer(Player p)
	{
		return (p.getPlayerClass() == PlayerClass.DESTROYER) || (p.getPlayerClass() == PlayerClass.TITAN);
	}

	private static boolean isEpic(int npcId)
	{
		for (int id : MINOR_EPICS)
		{
			if (id == npcId)
			{
				return true;
			}
		}
		return false;
	}

	/** In a raid or in a strike on someone's raid. */
	static boolean busy(AiBot bot)
	{
		final String k = bot.getName().toLowerCase();
		return MEMBER.containsKey(k) || STRIKER.containsKey(k);
	}

	/**
	 * Core 26.11c (user quiz 26.11 "свои"): the pause before the boss is pulled (BUFF) and the boss does not reflect damage - a Destroyer
	 * of the raid asks to be drained under the limits now (AiLimits).
	 */
	static boolean limitsTime(AiBot bot)
	{
		final Raid r = raidOf(bot);
		if ((r == null) || (r.phase != Phase.BUFF))
		{
			return false;
		}
		final Npc boss = boss(r.bossId);
		return (boss != null) && !boss.isDead() && !info(boss).reflect();
	}

	static Raid raidOf(AiBot bot)
	{
		final Integer id = MEMBER.get(bot.getName().toLowerCase());
		return id == null ? null : RAIDS_OF.get(id);
	}

	private static Raid raidOfPlayer(Player p)
	{
		if (p == null)
		{
			return null;
		}
		final Integer id = MEMBER.get(p.getName().toLowerCase());
		if (id != null)
		{
			return RAIDS_OF.get(id);
		}
		for (Raid r : RAIDS_OF.values())
		{
			if (r.live.contains(p.getName()))
			{
				return r;
			}
		}
		return null;
	}

	/**
	 * User 18.11 #2: no fighting between the clans of one minor epic until it dies (the truce); the brawl for the drop after it.
	 * @return {@code true} if {@code a} must not attack {@code b} now
	 */
	static boolean truce(Player a, Player b)
	{
		final Raid ra = raidOfPlayer(a);
		final Raid rb = raidOfPlayer(b);
		if ((ra == null) || (rb == null) || (ra.epicId == 0) || (ra.epicId != rb.epicId))
		{
			return false;
		}
		final Epic e = EPICS.get(ra.epicId);
		return (e != null) && (e.brawlUntil == 0);
	}

	// ---------------------------------------------------------------- the grade gate (user 18.11 #2)

	private static final int[] SET_SLOTS =
	{
		Inventory.PAPERDOLL_RHAND,
		Inventory.PAPERDOLL_CHEST,
		Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_HEAD,
		Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET
	};

	/**
	 * The grade of the outfit - the lowest of the weapon and every armor piece (user 18.11 #2: "full set + jewels"; ADR-1007, owner quiz
	 * 30.12: "the jewels need not be checked" - a night of 502 raid calls made no squad, nobody wore the whole outfit of the grade).
	 * @return 0 (no grade) .. 5 (S), -1 if a slot is empty
	 */
	static int outfitGrade(Player p)
	{
		int min = 9;
		final Item chest = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		final boolean full = (chest != null) && (chest.getTemplate().getBodyPart() == BodyPart.FULL_ARMOR);
		for (int slot : SET_SLOTS)
		{
			if ((slot == Inventory.PAPERDOLL_LEGS) && full)
			{
				continue;
			}
			final Item i = slot == Inventory.PAPERDOLL_RHAND ? AiSocial.fightWeapon(p) : p.getInventory().getPaperdollItem(slot); // ADR-0107: the Shadow weapon rests in town.
			if (i == null)
			{
				return -1;
			}
			min = Math.min(min, i.getTemplate().getCrystalType().ordinal());
		}
		return min == 9 ? -1 : min;
	}

	/** RB 40+ wants C, 52+ B, 62+ A (user 18.11 #2). */
	static int neededGrade(int bossLevel)
	{
		return bossLevel >= 62 ? 4 : bossLevel >= 52 ? 3 : bossLevel >= 40 ? 2 : bossLevel >= 20 ? 1 : 0; // ADR-1011: D from a boss of 20 (was none below 40).
	}

	private static final int[] ARMOR_SLOTS =
	{
		Inventory.PAPERDOLL_CHEST,
		Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_HEAD,
		Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET
	};
	private static final int[] JEWEL_SLOTS =
	{
		Inventory.PAPERDOLL_NECK,
		Inventory.PAPERDOLL_LEAR,
		Inventory.PAPERDOLL_REAR,
		Inventory.PAPERDOLL_LFINGER,
		Inventory.PAPERDOLL_RFINGER
	};

	/** The grades of the items in these slots (0 - no grade ... 5 - S, -1 - empty); the legs under a full armor count as the chest. */
	private static int[] grades(Player p, int[] slots)
	{
		final Item chest = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		final boolean full = (chest != null) && (chest.getTemplate().getBodyPart() == BodyPart.FULL_ARMOR);
		final int[] out = new int[slots.length];
		for (int i = 0; i < slots.length; i++)
		{
			final Item it = (slots[i] == Inventory.PAPERDOLL_LEGS) && full ? chest : p.getInventory().getPaperdollItem(slots[i]);
			out[i] = it == null ? -1 : it.getTemplate().getCrystalType().ordinal();
		}
		return out;
	}

	/**
	 * ADR-1007 (owner 30.12, replaces "the whole outfit of the grade" of 18.11): the gear by the role - AiRaidGather.gearFits. A summoner is
	 * a damage dealer that goes in what it has (owner: "summoners - the gear does not matter at all").
	 * @param bossId the boss (its guards and its magic decide the tank's armor and jewels); 0 - not known: no guards, no magic
	 */
	private static boolean gradeOk(Player p, Role role, int bossLevel, int bossId)
	{
		final int need = neededGrade(bossLevel);
		if (need <= 0)
		{
			return true;
		}
		final boolean free = (role == Role.HEALER) || (role == Role.BUFFER) || (AiTactics.role(p) == AiTactics.Role.SUMMONER);
		final Item weapon = AiSocial.fightWeapon(p); // ADR-0107: the Shadow weapon rests in town.
		return AiRaidGather.gearFits(need, role == Role.TANK, free, weapon == null ? -1 : weapon.getTemplate().getCrystalType().ordinal(), grades(p, ARMOR_SLOTS), grades(p, JEWEL_SLOTS), AiRaidGuards.hasGuards(bossId), AiRaidGuards.casts(bossId), p.getLevel() - bossLevel);
	}

	private static String gradeName(int g)
	{
		return switch (g)
		{
			case 1 -> "D";
			case 2 -> "C";
			case 3 -> "B";
			case 4 -> "A";
			case 5 -> "S";
			default -> "без грейда";
		};
	}

	// ---------------------------------------------------------------- bosses

	/** Living raid bosses and the minor epics (Queen Ant, Core, Orfen, Zaken - level 80 by setup 10). */
	private static List<Npc> bosses(boolean epics)
	{
		final List<Npc> list = new ArrayList<>();
		for (Map.Entry<Integer, RaidBoss> e : RaidBossSpawnManager.getInstance().getBosses().entrySet())
		{
			final RaidBoss b = e.getValue();
			if ((b != null) && !b.isDead() && (b.getRaidStatus() == RaidBossStatus.ALIVE))
			{
				list.add(b);
			}
		}
		if (epics)
		{
			for (int id : MINOR_EPICS)
			{
				final GrandBoss g = GrandBossManager.getInstance().getBoss(id);
				if ((g != null) && !g.isDead() && g.isSpawned())
				{
					list.add(g);
				}
			}
		}
		return list;
	}

	/** Zaken by day only (ai/bosses/Zaken: at night he regenerates and teleports after his targets). @param inMinutes the fight starts in */
	private static boolean zakenDay(int inMinutes)
	{
		final int hour = (GameTimeTaskManager.getInstance().getGameHour() + (inMinutes / 10)) % 24; // A game hour is 10 real minutes.
		return (hour >= 6) && (hour <= 18);
	}

	/** The level groups of the willing (user 18.11): every window of 8 levels down from a member's level, no window inside another. */
	static List<List<AiBot>> levelGroups(List<AiBot> willing)
	{
		final List<AiBot> sorted = new ArrayList<>(willing);
		sorted.sort(Comparator.comparingInt((AiBot b) -> b.getPlayer().getLevel()).reversed());
		final List<List<AiBot>> groups = new ArrayList<>();
		for (AiBot anchor : sorted)
		{
			final int topLevel = anchor.getPlayer().getLevel();
			final List<AiBot> g = new ArrayList<>();
			for (AiBot b : sorted)
			{
				final int l = b.getPlayer().getLevel();
				if ((l <= topLevel) && (l >= (topLevel - CURSE_GAP)))
				{
					g.add(b);
				}
			}
			if ((g.size() >= 3) && groups.stream().noneMatch(o -> o.containsAll(g)))
			{
				groups.add(g);
			}
		}
		return groups;
	}

	private static int top(List<AiBot> g)
	{
		return g.stream().mapToInt(b -> b.getPlayer().getLevel()).max().orElse(0);
	}

	/** Candidate bosses for the squad by level (user 18.11: not above the average, the strongest within the raid curse), best first. */
	private static List<Npc> candidates(List<Player> squad, int clanLevel, int clanId)
	{
		int max = 0;
		double sum = 0;
		for (Player p : squad)
		{
			max = Math.max(max, p.getLevel());
			sum += p.getLevel();
		}
		final double avg = sum / Math.max(1, squad.size());
		final Map<Npc, Double> scored = new HashMap<>();
		for (Npc b : bosses(false))
		{
			// ADR-0090 (owner quiz 20.12, round 2; run 20.12: 0 wins of 9 - squads of level 25 without a grade against bosses of 20-30, whose
			// guards hit four times as hard as a monster of their level): a boss below 40 is taken only well below the squad.
			if (!AiRaidGather.bossFits(b.getLevel(), avg) || (b.getLevel() < (max - CURSE_GAP)) || (b.getLevel() < (avg - AiRaidGather.bossBelow(b.getLevel()))) || targeted(b.getId()))
			{
				continue;
			}
			if (AiRaidReview.postponed(clanId, b.getId(), avg, squad.size()))
			{
				continue; // ADR-1011 (owner quiz 01.01.2027): it kept over 80 % last time - not until the squad has grown; a weaker one now.
			}
			double score = Math.abs(b.getLevel() - (avg - AiRaidGather.bossBest(b.getLevel())));
			final int[] q = QUEST_BOSSES.get(b.getId());
			if ((q != null) && (clanLevel >= q[2]))
			{
				score -= 5;
			}
			score -= squad.isEmpty() ? 0 : AiClanWork.dropBonus(squad.get(0), dropOf(b)); // ADR-1008: its drop is what the clan's goals lack.
			if (b.isInCombat())
			{
				score += 6; // Someone is on it already.
			}
			score += AiAgentRaid.penalty(squad, b); // ADR-0095: so much HP that the squad would hit it for half an hour.
			score += AiRaidReview.penalty(clanId, b.getId(), avg); // ADR-0091: lost to it as too weak - the others first until the squad has grown.
			scored.put(b, score);
		}
		final List<Npc> list = new ArrayList<>(scored.keySet());
		list.sort(Comparator.comparingDouble(scored::get));
		return list;
	}

	/** ADR-1008: the items the boss may drop. */
	private static Set<Integer> dropOf(Npc boss)
	{
		final Set<Integer> out = new HashSet<>();
		final List<DropGroupHolder> groups = boss.getTemplate().getDropGroups();
		if (groups != null)
		{
			groups.forEach(g -> g.getDropList().forEach(d -> out.add(d.getItemId())));
		}
		final List<DropHolder> single = boss.getTemplate().getDropList();
		if (single != null)
		{
			single.forEach(d -> out.add(d.getItemId()));
		}
		return out;
	}

	private static boolean targeted(int bossId)
	{
		return RAIDS_OF.values().stream().anyMatch(r -> r.bossId == bossId);
	}

	static Role role(Player p)
	{
		if (AiGroup.isTank(p))
		{
			return Role.TANK;
		}
		if (AiGroup.isHealer(p))
		{
			return Role.HEALER;
		}
		if (isDestroyer(p))
		{
			return Role.DESTROYER;
		}
		if (AiGroup.isBuffer(p))
		{
			return Role.BUFFER;
		}
		return Role.DD;
	}

	/** @param curseLevel the lowest level of the boss and its guards (ADR-0118, {@link Raid#curseLevel}) */
	static boolean fits(Player p, Role role, int bossLevel, int curseLevel)
	{
		return fits(p, role, bossLevel, curseLevel, 0);
	}

	/** ADR-1007: the same with the boss known - its guards and its magic decide what the tank wears ({@link #gradeOk}). */
	static boolean fits(Player p, Role role, int bossLevel, int curseLevel, int bossId)
	{
		return !AiRaidGuards.curses(p.getLevel(), curseLevel) && AiRaidGather.memberFits(p.getLevel(), bossLevel, (role != Role.HEALER) && (role != Role.BUFFER), AiSocial.weaponGrade(p)) && gradeOk(p, role, bossLevel, bossId);
	}

	/**
	 * A full party (user 18.11): a tank, a healer (2 Bishops better), a buffer, damage; every member through the grade gate.
	 * ADR-1007 (owner quiz 30.12: "from 6 bots ... a Destroyer is extremely important at any raid boss"): at least {@code minSeats} bots
	 * make a squad; the Destroyers are seated right after the tank and the healers, before the buffers.
	 * @param seats the bots of the squad at most (Core 03.12: 9, 8 beside a live caller)
	 * @param minSeats the bots of the squad at least (AiRaidGather.minSeats)
	 */
	private static Map<String, Role> compose(List<AiBot> pool, int bossId, int bossLevel, int curseLevel, int seats, int minSeats, AiRaidReview.Plan lesson)
	{
		final Map<String, Role> picked = new LinkedHashMap<>();
		final Map<Role, Integer> need = new LinkedHashMap<>();
		need.put(Role.TANK, lesson.tanks()); // ADR-0091: the clan's lesson of the last try at this boss; without one - 1 and 2, as before.
		need.put(Role.HEALER, lesson.healers());
		need.put(Role.DESTROYER, 2);
		need.put(Role.BUFFER, 2);
		need.put(Role.DD, 4);
		pool.sort(Comparator.comparingInt((AiBot b) -> b.getPlayer().getLevel()).reversed());
		for (Map.Entry<Role, Integer> n : need.entrySet())
		{
			for (AiBot b : pool)
			{
				if ((picked.size() >= seats) || (picked.values().stream().filter(r -> r == n.getKey()).count() >= n.getValue()))
				{
					break;
				}
				final Player p = b.getPlayer();
				if (!picked.containsKey(b.getName()) && (role(p) == n.getKey()) && fits(p, n.getKey(), bossLevel, curseLevel, bossId))
				{
					picked.put(b.getName(), n.getKey());
				}
			}
		}
		for (AiBot b : pool)
		{
			final Player p = b.getPlayer();
			final Role r = role(p) == Role.DESTROYER ? Role.DESTROYER : role(p) == Role.HEALER ? Role.HEALER : Role.DD;
			if ((picked.size() < seats) && !picked.containsKey(b.getName()) && fits(p, r, bossLevel, curseLevel, bossId))
			{
				picked.put(b.getName(), r);
			}
		}
		final boolean ok = picked.containsValue(Role.TANK) && picked.containsValue(Role.HEALER) && (picked.size() >= minSeats);
		return ok ? picked : Map.of();
	}

	/** User 18.11 #2 "by the boss's strength": 1 squad, 2 above the squad's average, 3-4 on a minor epic. */
	private static int packs(Npc boss, double avg)
	{
		if (isEpic(boss.getId()))
		{
			return 4;
		}
		return boss.getLevel() > avg ? 2 : 1;
	}

	static boolean free(AiBot b)
	{
		final Player p = b.getPlayer();
		return (p != null) && b.isSpawned() && !p.isDead() && !busy(b) && !AiSiege.busy(b) && !AiClanDuty.busy(b) && !b.getCombat().isFighting() && (p.getKarma() == 0) && !AiClanCore.isAcademy(p) && !AiQuestLab.is(b.getName()) && !AiCompanion.serving(b); // Companion (09.12, owner quiz): on service she goes to no raid. ADR-0059: nor a quest lab bot.
	}

	// ---------------------------------------------------------------- tick

	static void tick(long now)
	{
		if ((now - _last) < 30_000)
		{
			return;
		}
		_last = now;
		for (Raid r : new ArrayList<>(RAIDS_OF.values()))
		{
			try
			{
				phaseTick(r, now);
			}
			catch (Exception e)
			{
				java.util.logging.Logger.getLogger(AiRaid.class.getName()).warning("AiRaid: phase of " + r.bossName + " failed: " + e);
			}
		}
		strikeTick(now);
		epicTick(now);
		LIVE_OFFERS.entrySet().removeIf(e -> !RAIDS_OF.containsKey(e.getValue()));
		LIVE_ASKED.entrySet().removeIf(e -> (now - e.getValue()) > 3_600_000L);
		for (AiClan.State s : AiClan.states())
		{
			final Clan clan = s.clan();
			if ((clan == null) || RAIDS_OF.containsKey(s.id) || !AiClan.botLed(clan) || inEpic(s.id))
			{
				continue;
			}
			final long last = s.num("raidAt", 0);
			if ((now - last) < RAID_GAP_MS)
			{
				continue;
			}
			final long windowStart = s.num("raidWindow", 0);
			if ((now - windowStart) > WINDOW_MS)
			{
				s.set("raidWindow", now);
				s.set("raidCount", 0);
			}
			if (s.num("raidCount", 0) >= 2)
			{
				continue; // User 18.11: 1-2 raids an evening.
			}
			final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
			final double urge = lb == null ? 0.3 : 0.2 + (lb.getPersona().traits().aggression() * 0.3) + (clan.getLevel() >= 5 ? 0.2 : 0);
			if (RND.nextDouble() > urge)
			{
				s.set("raidAt", now - RAID_GAP_MS + 1_800_000L); // Not now - look again in 30 min.
				continue;
			}
			if (!call(s, clan, lb, null, "", null))
			{
				s.set("raidAt", (now - RAID_GAP_MS) + AiRaidGather.RECHECK_MS); // No boss / no squad now - ADR-1011: looks again in an hour (was 30 min).
			}
		}
	}

	private static boolean inEpic(int clanId)
	{
		return EPICS.values().stream().anyMatch(e -> e.clans.contains(clanId));
	}

	// ---------------------------------------------------------------- the call

	/** Free clan members who answer the chief by character. */
	private static List<AiBot> willing(AiClan.State s, Clan clan, Player liveCaller)
	{
		final List<AiBot> list = new ArrayList<>();
		for (AiBot b : AiClan.bots(clan))
		{
			if (!free(b))
			{
				continue;
			}
			final AiPersona.Traits t = b.getPersona().traits();
			final double will = 0.25 + (t.sociability() * 0.35) + (t.bravery() * 0.3) + (s.merit(b.getName()) / 300.0) + (liveCaller != null ? b.getPersona().affinity(liveCaller.getName()) / 300.0 : 0);
			if (will >= 0.45)
			{
				list.add(b);
			}
		}
		return list;
	}

	/**
	 * Helpers (user 18.11 #2): allies, friends and kin of the clan's members in clans not at war with it, clanless bots - each answers by
	 * character (the share of the drop, friendship, the ally's duty).
	 */
	private static Map<AiBot, Help> helpers(Clan clan, List<AiBot> clanBots)
	{
		final Map<AiBot, Help> map = new LinkedHashMap<>();
		final Set<Integer> allies = new LinkedHashSet<>();
		if (clan.getAllyId() > 0)
		{
			for (Clan c : AiClanCore.allies(clan))
			{
				if (c.getId() != clan.getId())
				{
					allies.add(c.getId());
				}
			}
		}
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			if (!free(b))
			{
				continue;
			}
			final Player p = b.getPlayer();
			final AiPersona.Traits t = b.getPersona().traits();
			if (p.getClanId() == clan.getId())
			{
				continue;
			}
			if (allies.contains(p.getClanId()))
			{
				if ((0.5 + (t.sociability() * 0.2) + (t.honor() * 0.2)) >= 0.55)
				{
					map.put(b, Help.ALLY);
				}
				continue;
			}
			final Clan other = p.getClan();
			if (other == null)
			{
				if ((0.2 + (t.sociability() * 0.25) + (t.greed() * 0.3) + (t.bravery() * 0.2)) >= 0.5)
				{
					map.put(b, Help.CLANLESS);
				}
				continue;
			}
			if (AiClanCore.mutualWar(clan, other) || clan.isAtWarWith(other.getId()))
			{
				continue;
			}
			int bond = 0;
			for (AiBot m : clanBots)
			{
				bond = Math.max(bond, Math.max(b.getPersona().affinity(m.getName()), AiClan.isKin(b.getPersona(), m.getName()) ? 80 : 0));
			}
			if ((bond >= 40) && ((0.25 + (bond / 200.0) + (t.sociability() * 0.25) + (t.greed() * 0.15)) >= 0.55))
			{
				map.put(b, Help.FRIEND);
			}
		}
		return map;
	}

	/** The squads of a raid for this boss, helpers added only when the clan alone lacks roles. */
	private static boolean plan(Raid r, Npc boss, List<AiBot> willing, Clan clan, boolean allowHelp)
	{
		double sum = 0;
		for (AiBot b : willing)
		{
			sum += b.getPlayer().getLevel();
		}
		final double avg = willing.isEmpty() ? boss.getLevel() : sum / willing.size();
		final int wanted = packs(boss, avg);
		final boolean epic = isEpic(boss.getId());
		final List<AiBot> rest = new ArrayList<>(willing);
		while (r.squads.size() < wanted)
		{
			final Map<String, Role> sq = compose(rest, boss.getId(), boss.getLevel(), r.curseLevel, seats(r), AiRaidGather.minSeats(seats(r), epic), AiRaidReview.plan(r.clanId, r.bossId));
			if (sq.isEmpty() || !AiRaidGather.smallSquadFits(sq.size(), seats(r), boss.getLevel(), avg))
			{
				break; // ADR-1007: a squad smaller than a full party takes only a boss not above its average level.
			}
			addSquad(r, sq, Map.of());
			rest.removeIf(b -> sq.containsKey(b.getName()));
		}
		// ADR-1011 (owner quiz 01.01.2027: "one full group, two or more"): while the squads would hit the boss too long by the estimate
		// (AiAgentRaid.perSecond against its HP), one more squad of the clan is called - a command channel at most.
		while (!epic && !r.squads.isEmpty() && AiRaidGather.moreSquads(killMinutes(r, boss), r.squads.size()))
		{
			final Map<String, Role> sq = compose(rest, boss.getId(), boss.getLevel(), r.curseLevel, seats(r), AiRaidGather.minSeats(seats(r), false), AiRaidReview.plan(r.clanId, r.bossId));
			if (sq.isEmpty())
			{
				break;
			}
			addSquad(r, sq, Map.of());
			rest.removeIf(b -> sq.containsKey(b.getName()));
		}
		if (allowHelp && (r.squads.size() < Math.min(wanted, 2)))
		{
			final Map<AiBot, Help> helpers = helpers(clan, willing);
			dbg(r.caller, tag(r) + "squads short (" + r.squads.size() + " of " + wanted + "), helpers answered: " + helpers.size() + (helpers.isEmpty() ? "" : " " + helpers.values()));
			if (!helpers.isEmpty())
			{
				final List<AiBot> mixed = new ArrayList<>(rest);
				mixed.addAll(helpers.keySet());
				final Map<String, Role> sq = compose(mixed, boss.getId(), boss.getLevel(), r.curseLevel, seats(r), AiRaidGather.minSeats(seats(r), epic), AiRaidReview.plan(r.clanId, r.bossId));
				dbg(r.caller, tag(r) + "helpers taken: " + helpers.keySet().stream().filter(h -> sq.containsKey(h.getName())).count() + " of " + helpers.size() + ", squad of " + sq.size());
				if (!sq.isEmpty() && AiRaidGather.smallSquadFits(sq.size(), seats(r), boss.getLevel(), avg))
				{
					final Map<String, Help> kinds = new HashMap<>();
					for (Map.Entry<AiBot, Help> h : helpers.entrySet())
					{
						kinds.put(h.getKey().getName(), h.getValue());
					}
					addSquad(r, sq, kinds);
				}
			}
		}
		if (!epic && !r.squads.isEmpty() && !AiRaidGather.strongEnough(killMinutes(r, boss)))
		{
			dbg(r.caller, tag(r) + "too weak for " + boss.getName() + ": " + r.roles.size() + " member(s) in " + r.squads.size() + " squad(s) would hit it ~" + Math.round(killMinutes(r, boss)) + " min (over " + (int) AiRaidGather.KILL_MAX_MIN + ") - no raid on it");
			return false; // ADR-1011: the next boss of the list - a weaker one.
		}
		return !r.squads.isEmpty();
	}

	/** ADR-1011: minutes the raid's members need for the boss by the estimate of AiAgentRaid (its HP against their damage a second). */
	private static double killMinutes(Raid r, Npc boss)
	{
		final List<Player> squad = new ArrayList<>();
		for (String n : r.roles.keySet())
		{
			final AiBot b = anyBot(n);
			if ((b != null) && (b.getPlayer() != null))
			{
				squad.add(b.getPlayer());
			}
		}
		return AiAgentRaid.minutes(boss.getMaxHp(), AiAgentRaid.perSecond(squad, boss));
	}

	/** Core 03.12: the bots of the next squad - a full party, the live caller's own squad one less (he is the 9th). */
	private static int seats(Raid r)
	{
		return MIN_PARTY - ((r.playerLed && r.squads.isEmpty()) ? 1 : 0);
	}

	private static void addSquad(Raid r, Map<String, Role> sq, Map<String, Help> kinds)
	{
		final Squad q = new Squad();
		q.roles.putAll(sq);
		r.squads.add(q);
		r.roles.putAll(sq);
		for (String n : sq.keySet())
		{
			r.help.put(n, kinds.getOrDefault(n, Help.CLAN));
		}
	}

	/** The chief calls a raid: free members, a boss, the squads (and helpers); members answer by character. */
	private static boolean call(AiClan.State s, Clan clan, AiBot chief, Player liveCaller, String wish, Epic epic)
	{
		final List<AiBot> willing = willing(s, clan, liveCaller);
		final String by = chief != null ? chief.getName() : liveCaller != null ? liveCaller.getName() : "-";
		dbg(by, "raid call in clan " + clan.getName() + " (" + clan.getId() + "): " + willing.size() + " willing" + (willing.size() < 3 ? " - fewer than 3, no raid" : "") + (wish.isEmpty() ? "" : ", wish '" + wish + "'") + (epic != null ? ", minor epic " + epic.bossId : ""));
		if (willing.size() < 3)
		{
			return false;
		}
		if ((epic == null) && wish.isEmpty())
		{
			// User 18.11: a clan with a wide spread of levels raids by level groups (spread <= 8), one group a raid, taking turns.
			final List<List<AiBot>> groups = levelGroups(willing);
			final int last = (int) s.num("raidGroupTop", 0);
			groups.sort(Comparator.comparingInt((List<AiBot> g) -> Math.abs(top(g) - last) <= 2 ? 1 : 0).thenComparing(Comparator.comparingInt((List<AiBot> g) -> g.size()).reversed()));
			for (List<AiBot> g : groups)
			{
				final List<Player> squad = new ArrayList<>();
				for (AiBot b : g)
				{
					squad.add(b.getPlayer());
				}
				for (Npc boss : candidates(squad, clan.getLevel(), clan.getId()))
				{
					final int[] point = rally(boss);
					final Raid r = new Raid(clan.getId(), boss, point[0], point[1], point[2], chief == null ? (liveCaller == null ? "" : liveCaller.getName()) : chief.getName(), liveCaller != null, 0);
					if (plan(r, boss, new ArrayList<>(g), clan, true))
					{
						s.set("raidGroupTop", top(g));
						start(r, s, clan, chief, boss);
						return true;
					}
				}
			}
			dbg(by, "raid call in clan " + clan.getName() + " failed: no level group (" + groups.size() + ") makes a squad of roles and grade for any boss");
			if ((chief != null) && (liveCaller != null)) // ADR-1011 (owner quiz 01.01.2027: "a call only with a ready squad"): the chief's own look is silent.
			{
				final List<Npc> any = new ArrayList<>();
				for (List<AiBot> g : groups)
				{
					final List<Player> squad = new ArrayList<>();
					g.forEach(b -> squad.add(b.getPlayer()));
					any.addAll(candidates(squad, clan.getLevel(), clan.getId()));
				}
				final int need = any.isEmpty() ? 0 : neededGrade(any.get(0).getLevel());
				AiClanTalk.event(s, clan, chief, "Ты хотел собрать клан на владыку, но ни в одной группе по уровню не хватает людей нужных ролей (танк, целитель, урон) или грейда" + (need > 0 ? " (нужен полный " + gradeName(need) + " с бижутерией)" : "") + ", и помощи не нашлось. Пожалуйся клану.", "Хотел вести вас на владыку, но нет танка, хила или грейда" + (need > 0 ? " (" + gradeName(need) + ")" : "") + ". В другой раз.");
			}
			return false;
		}
		final List<Npc> options = new ArrayList<>();
		if (epic != null)
		{
			final GrandBoss g = GrandBossManager.getInstance().getBoss(epic.bossId);
			if ((g != null) && !g.isDead())
			{
				options.add(g);
			}
		}
		else if (!wish.isEmpty())
		{
			for (Npc b : bosses(false))
			{
				if (b.getName().toLowerCase().contains(wish.toLowerCase()))
				{
					options.add(b);
					break;
				}
			}
		}
		for (Npc boss : options)
		{
			final int[] point = epic != null ? new int[]
			{
				epic.x,
				epic.y,
				epic.z
			} : rally(boss);
			final Raid r = new Raid(clan.getId(), boss, point[0], point[1], point[2], chief == null ? (liveCaller == null ? "" : liveCaller.getName()) : chief.getName(), liveCaller != null, epic == null ? 0 : epic.bossId);
			if (!plan(r, boss, new ArrayList<>(willing), clan, true))
			{
				continue;
			}
			start(r, s, clan, chief, boss);
			return true;
		}
		dbg(by, "raid call in clan " + clan.getName() + " failed: " + (options.isEmpty() ? "no living boss for the wish / epic" : "no squad of roles and grade for " + options.get(0).getName()));
		if ((chief != null) && (epic == null) && ((liveCaller != null) || !wish.isEmpty())) // ADR-1011: as above - only when somebody asked for it.
		{
			final int need = options.isEmpty() ? 0 : neededGrade(options.get(0).getLevel());
			AiClanTalk.event(s, clan, chief, "Ты хотел собрать клан на владыку, но не хватает людей нужных ролей (танк, целитель, урон) или грейда" + (need > 0 ? " (нужен полный " + gradeName(need) + " с бижутерией)" : "") + ", и помощи не нашлось. Пожалуйся клану.", "Хотел вести вас на владыку, но нет танка, хила или грейда" + (need > 0 ? " (" + gradeName(need) + ")" : "") + ". В другой раз.");
		}
		return false;
	}

	private static void start(Raid r, AiClan.State s, Clan clan, AiBot chief, Npc boss)
	{
		RAIDS_OF.put(clan.getId(), r);
		r.calledSize = r.roles.size();
		s.set("raidAt", System.currentTimeMillis());
		s.set("raidCount", s.num("raidCount", 0) + 1);
		r.note = tacticNote(boss) + AiRaidReview.note(r.clanId, r.bossId);
		for (String n : r.roles.keySet())
		{
			MEMBER.put(n.toLowerCase(), clan.getId());
			final AiBot b = AiClan.bot(n) != null ? AiClan.bot(n) : AiBotManager.getInstance().getBot(n);
			if (b != null)
			{
				r.before.put(n, bag(b.getPlayer()));
				b.setHunting(false);
				final Help h = r.help.get(n);
				b.event("raid", (h == Help.CLAN ? "клан идёт" : "помогаю клану " + clan.getName() + " (" + helpWord(h) + ")") + " на владыку " + boss.getName() + " (" + boss.getLevel() + "), моя роль: " + r.roles.get(n) + (r.squads.size() > 1 ? ", пачка " + (r.squads.indexOf(r.squadOf(n)) + 1) : ""));
				if (b.getPlayer().isInParty())
				{
					b.getGroup().leave("зовут на рейд", false);
				}
			}
		}
		final List<String> helpers = new ArrayList<>();
		for (Map.Entry<String, Help> e : r.help.entrySet())
		{
			if (e.getValue() != Help.CLAN)
			{
				helpers.add(e.getKey() + " (" + helpWord(e.getValue()) + ")");
			}
		}
		s.log("рейд на " + boss.getName() + " (" + boss.getLevel() + "): " + r.squads.size() + " пачк" + (r.squads.size() == 1 ? "а" : "и") + ", " + r.roles.size() + " человек" + (helpers.isEmpty() ? "" : ", помогают: " + String.join(", ", helpers)) + (r.epicId > 0 ? " - эпик всеми кланами" : ""));
		dbg(r.caller, tag(r) + "raid called by " + (r.caller.isEmpty() ? "-" : r.caller) + (r.playerLed ? " (live player)" : "") + ", clan " + clan.getName() + ", boss " + boss.getName() + " lvl " + boss.getLevel() + " id " + boss.getId() + (r.epicId > 0 ? " (minor epic, all clans)" : "") + ": " + r.roles.size() + " bots taken in " + r.squads.size() + " squad(s), helpers " + helpers.size() + ", rally " + r.x + ", " + r.y + ", " + r.z);
		dbgSquads(r);
		final AiBot speaker = chief != null ? chief : AiClanTalk.officerBot(s, clan);
		if (speaker != null)
		{
			final String who = String.join(", ", r.roles.keySet());
			AiClanTalk.event(s, clan, speaker, "Ты собираешь клан на владыку " + boss.getName() + " (" + boss.getLevel() + " ур.)" + (r.squads.size() > 1 ? ", " + r.squads.size() + " пачками" : "") + ". Идут: " + who + ". Скажи сбор: свитки воскрешения с собой, полные благословения. Тактика: " + r.note, "Сбор на " + boss.getName() + "! Идут: " + who + ". Свитки воскрешения с собой. " + r.note);
			askHelpLines(r, speaker, clan, boss);
		}
		askLive(r, speaker, clan, boss);
		AiChronicle.note(r.caller.isEmpty() ? clan.getName() : r.caller, "клан " + clan.getName() + " собрался на владыку " + boss.getName(), 1);
	}

	private static String helpWord(Help h)
	{
		return switch (h)
		{
			case ALLY -> "союзник";
			case FRIEND -> "друг";
			case CLANLESS -> "без клана";
			case LIVE -> "живой игрок";
			default -> "клан";
		};
	}

	/** Lines of the helpers' call (user 18.11 #2): the shout for the clanless, the alliance chat, a whisper to friends. */
	private static void askHelpLines(Raid r, AiBot chief, Clan clan, Npc boss)
	{
		final Set<Help> kinds = new LinkedHashSet<>(r.help.values());
		final String what = boss.getName() + " (" + boss.getLevel() + ")";
		if (kinds.contains(Help.CLANLESS))
		{
			AiSocial.shout(chief.getPlayer(), "Клан " + clan.getName() + " идёт на " + what + ", берём помощь без клана - доля дропа поровну, по жребию.");
		}
		if (kinds.contains(Help.ALLY))
		{
			AiSocial.say(chief.getPlayer(), ChatType.ALLIANCE, "Союзники, нужна помощь на " + what + ". Дроп делим поровну.");
		}
		for (Map.Entry<String, Help> e : r.help.entrySet())
		{
			if (e.getValue() == Help.FRIEND)
			{
				final AiBot f = AiBotManager.getInstance().getBot(e.getKey());
				if (f != null)
				{
					AiSocial.whisper(chief.getPlayer(), f.getPlayer(), "Поможешь нам с " + what + "? Доля дропа твоя, как у всех.");
					AiSocial.whisper(f.getPlayer(), chief.getPlayer(), AiClanTalk.pick(new String[]
					{
						"иду, жди",
						"для друзей - всегда",
						"давай, буду"
					}));
				}
			}
		}
	}

	/** User 18.11 #2: live players of a fitting level are asked too - a whisper, "иду" back within 4 minutes. */
	private static void askLive(Raid r, AiBot chief, Clan clan, Npc boss)
	{
		if (chief == null)
		{
			return;
		}
		int free = 0;
		for (Squad q : r.squads)
		{
			free += MAX_PARTY - q.roles.size();
		}
		if (free <= 0)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		int asked = 0;
		for (Player p : World.getPlayers())
		{
			if ((asked >= 3) || AiBotManager.getInstance().isBot(p) || p.isGM() || AiRaidGuards.curses(p.getLevel(), r.curseLevel) || (p.getLevel() < (boss.getLevel() - 10)) || LIVE_OFFERS.containsKey(p.getName().toLowerCase()) || ((now - LIVE_ASKED.getOrDefault(p.getName().toLowerCase(), 0L)) < 3_600_000L))
			{
				continue;
			}
			final Clan pc = p.getClan();
			if ((pc != null) && (pc.getId() != clan.getId()) && AiClanCore.mutualWar(clan, pc))
			{
				continue;
			}
			if ((RND.nextDouble() > (0.4 + (chief.getPersona().traits().sociability() * 0.5))) && ((pc == null) || (pc.getId() != clan.getId())))
			{
				continue;
			}
			LIVE_OFFERS.put(p.getName().toLowerCase(), clan.getId());
			LIVE_ASKED.put(p.getName().toLowerCase(), now);
			asked++;
			final boolean mate = (pc != null) && (pc.getId() == clan.getId());
			AiSocial.whisper(chief.getPlayer(), p, (mate ? "Клан идёт" : "Клан " + clan.getName() + " идёт") + " на " + boss.getName() + " (" + boss.getLevel() + " ур.), есть место в пачке. Доля дропа поровну, по жребию. Напиши «иду», если с нами.");
		}
		dbg(r.caller, tag(r) + "live players asked to come: " + asked + ", free seats " + free);
	}

	/** A live player's whisper to the bot who asked him (AiBotManager): "иду" - he is in. @return {@code true} if handled */
	static boolean onWhisper(AiBot bot, Player sender, String text)
	{
		final Integer clanId = LIVE_OFFERS.get(sender.getName().toLowerCase());
		if (clanId == null)
		{
			return false;
		}
		final String t = text.toLowerCase().trim();
		final boolean yes = t.matches("^(иду|иду!|го|да|давай|согласен|согласна|я с вами|с вами|ок|ok|yes|ид[уём]+.*|беру|в деле).*");
		final boolean no = t.matches("^(нет|не могу|не пойду|no|занят|позже).*");
		if (!yes && !no)
		{
			return false;
		}
		LIVE_OFFERS.remove(sender.getName().toLowerCase());
		final Raid r = RAIDS_OF.get(clanId);
		dbg(sender.getName(), "live helper answers " + (yes ? "yes" : "no") + " to the raid of clan " + clanId + ((r == null) || (r.phase.ordinal() > Phase.BUFF.ordinal()) ? " - too late, the squad is gone" : " on " + r.bossName + " in phase " + r.phase));
		if ((r == null) || (r.phase.ordinal() > Phase.BUFF.ordinal()))
		{
			AiSocial.whisper(bot.getPlayer(), sender, "уже поздно - отряд ушёл");
			return true;
		}
		if (no)
		{
			AiSocial.whisper(bot.getPlayer(), sender, "понял, в другой раз");
			return true;
		}
		r.live.add(sender.getName());
		r.help.put(sender.getName(), Help.LIVE);
		AiSocial.whisper(bot.getPlayer(), sender, "отлично! Сбор у " + r.bossName + " - место " + r.x + ", " + r.y + ". Приглашу в пати там. Доля дропа поровну.");
		final AiClan.State s = AiClan.state(clanId);
		if (s != null)
		{
			s.log(sender.getName() + " (живой игрок) идёт с нами на " + r.bossName);
		}
		return true;
	}

	/** "все на рб [имя]" of a live leader / officer: the bots of his clan come with him (he leads the party). */
	static void playerCall(AiClan.State s, Clan clan, Player caller, String wish)
	{
		if (RAIDS_OF.containsKey(clan.getId()))
		{
			AiClanCore.tell(caller, "Клан уже в рейде.");
			return;
		}
		if (!call(s, clan, null, caller, wish, null))
		{
			AiClanCore.tell(caller, "Не собрать отряд: нужен танк, целитель и 7+ человек нужного уровня и грейда (РБ 40+ - полный C с бижутерией, 52+ - B, 62+ - A), или подходящего владыки нет.");
		}
	}

	// ---------------------------------------------------------------- orders: cancel, another boss (ADR-0058, owner quiz 13.12)

	/** ADR-0058 (owner quiz 13.12): a raid is cancelled before the boss dies - not at the loot or the share (the people would lose their share). */
	static boolean mayCancel(Phase phase)
	{
		return (phase == Phase.GATHER) || (phase == Phase.BUFF) || (phase == Phase.FIGHT);
	}

	/** ADR-0058: another boss only before the fight and never on a minor epic (all clans gathered for that one). */
	static boolean maySwitch(Phase phase, boolean epic)
	{
		return !epic && ((phase == Phase.GATHER) || (phase == Phase.BUFF));
	}

	/**
	 * ADR-0058: the next boss of the candidates (best first) - not the current one and none this raid turned away from already.
	 * @return the boss id, -1 if there is none
	 */
	static int nextBoss(List<Integer> candidateIds, int currentId, Set<Integer> skipped)
	{
		if (candidateIds == null)
		{
			return -1;
		}
		for (Integer id : candidateIds)
		{
			if ((id != null) && (id != currentId) && ((skipped == null) || !skipped.contains(id)))
			{
				return id;
			}
		}
		return -1;
	}

	/** ADR-0058: the clan has a raid now (the soft "отбой" of a live chief works only then). */
	static boolean hasRaid(int clanId)
	{
		return RAIDS_OF.containsKey(clanId);
	}

	/** ADR-0058: a clan by its name (any case) or its id; 0 if there is no such clan. */
	static int clanIdOf(String word)
	{
		if ((word == null) || word.isBlank())
		{
			return 0;
		}
		final String w = word.trim();
		for (Clan c : AiClanCore.clans())
		{
			if (c.getName().equalsIgnoreCase(w))
			{
				return c.getId();
			}
		}
		try
		{
			final int id = Integer.parseInt(w);
			return AiClanCore.clan(id) != null ? id : 0;
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	/**
	 * ADR-0058 (owner quiz 13.12): a live chief / officer ("отмена рейда", "отбой") or the GM cancels the clan's raid. The members go
	 * their own way where they stand - nobody is sent to town (end with {@code cancelledBy}).
	 * @param who who cancels, for the clan's log (a name, "ГМ")
	 */
	static OrderResult cancel(int clanId, String who)
	{
		synchronized (ORDERS)
		{
			final Raid r = RAIDS_OF.get(clanId);
			if (r == null)
			{
				return new OrderResult(OrderCode.NO_RAID, "", 0, null);
			}
			final Phase phase = r.phase;
			dbg(r.caller, tag(r) + "cancel ordered by " + who + " in phase " + phase + " (" + ((System.currentTimeMillis() - r.phaseAt) / 1000) + " s in it)" + (mayCancel(phase) ? "" : " - refused, too late"));
			if (!mayCancel(phase))
			{
				return new OrderResult(OrderCode.TOO_LATE, r.bossName, r.bossLevel, phase);
			}
			if (!end(r, false, "отменён", (who == null) || who.isBlank() ? "?" : who))
			{
				return new OrderResult(OrderCode.NO_RAID, "", 0, null); // Ended by itself a moment ago.
			}
			return new OrderResult(OrderCode.OK, r.bossName, r.bossLevel, phase);
		}
	}

	/**
	 * ADR-0058 (owner quiz 13.12): "другой РБ" of a live chief / officer or the GM - the raid goes to another boss with the same people
	 * (the clan and the helpers who came; no new call for helpers). {@code wish} empty - the next fitting candidate for the members'
	 * levels, none this raid turned away from; else the first living raid boss whose name has the word. No plan for any boss - the raid
	 * stays as it was (NO_OTHER).
	 * @param who who orders, for the clan's log
	 */
	static OrderResult switchBoss(int clanId, String wish, String who)
	{
		synchronized (ORDERS)
		{
			final Raid old = RAIDS_OF.get(clanId);
			if (old == null)
			{
				return new OrderResult(OrderCode.NO_RAID, "", 0, null);
			}
			if (old.epicId > 0)
			{
				return new OrderResult(OrderCode.EPIC, old.bossName, old.bossLevel, old.phase);
			}
			final Phase phase = old.phase;
			dbg(old.caller, tag(old) + "another boss ordered by " + who + " in phase " + phase + ((wish == null) || wish.isBlank() ? "" : ", wish '" + wish.trim() + "'") + (maySwitch(phase, false) ? "" : " - refused, too late"));
			if (!maySwitch(phase, false))
			{
				return new OrderResult(OrderCode.TOO_LATE, old.bossName, old.bossLevel, phase);
			}
			final AiClan.State s = AiClan.state(clanId);
			final Clan clan = AiClanCore.clan(clanId);
			if ((s == null) || (clan == null))
			{
				return new OrderResult(OrderCode.NO_RAID, "", 0, null);
			}
			// The same people: every bot still in this raid (a member who gave up the road is out of MEMBER already).
			final List<AiBot> people = new ArrayList<>();
			for (String n : old.roles.keySet())
			{
				final AiBot b = anyBot(n);
				final Integer in = MEMBER.get(n.toLowerCase());
				if ((b != null) && (b.getPlayer() != null) && b.isSpawned() && (in != null) && (in == clanId))
				{
					people.add(b);
				}
			}
			final String w = wish == null ? "" : wish.trim().toLowerCase();
			final List<Npc> options = new ArrayList<>();
			if (!w.isEmpty())
			{
				for (Npc b : bosses(false))
				{
					if ((b.getId() != old.bossId) && b.getName().toLowerCase().contains(w))
					{
						options.add(b);
						break;
					}
				}
				if (options.isEmpty())
				{
					dbg(old.caller, tag(old) + "another boss: no living raid boss named '" + w + "', the raid stays");
					return new OrderResult(OrderCode.NO_SUCH_BOSS, old.bossName, old.bossLevel, phase);
				}
			}
			else
			{
				final List<Player> squad = new ArrayList<>();
				for (AiBot b : people)
				{
					squad.add(b.getPlayer());
				}
				final Map<Integer, Npc> byId = new LinkedHashMap<>();
				for (Npc b : candidates(squad, clan.getLevel(), clan.getId()))
				{
					byId.putIfAbsent(b.getId(), b);
				}
				final List<Integer> ids = new ArrayList<>(byId.keySet());
				final Set<Integer> skip = new LinkedHashSet<>(old.refused);
				for (int id = nextBoss(ids, old.bossId, skip); id >= 0; id = nextBoss(ids, old.bossId, skip))
				{
					options.add(byId.get(id));
					skip.add(id);
				}
			}
			for (Npc boss : options)
			{
				final int[] point = rally(boss);
				final Raid nu = new Raid(clanId, boss, point[0], point[1], point[2], old.caller, old.playerLed, 0);
				if (!plan(nu, boss, new ArrayList<>(people), clan, false))
				{
					continue;
				}
				carry(old, nu, boss);
				// The raid's own tick does not wait for this lock: the phase may have gone on to the pull while the new raid was planned.
				final Phase now = old.phase;
				if (!maySwitch(now, false))
				{
					dbg(old.caller, tag(old) + "another boss: too late, the raid went on to " + now + " while the new one was planned");
					return new OrderResult(OrderCode.TOO_LATE, old.bossName, old.bossLevel, now);
				}
				if (!RAIDS_OF.replace(clanId, old, nu))
				{
					return new OrderResult(OrderCode.NO_RAID, "", 0, null); // The old raid ended by itself a moment ago.
				}
				adopt(old, nu, s, clan, boss, (who == null) || who.isBlank() ? "?" : who);
				dbg(nu.caller, tag(nu) + "boss switched by " + who + " in phase " + phase + ": " + old.bossName + " (" + old.bossLevel + ") -> " + nu.bossName + " lvl " + nu.bossLevel + " id " + nu.bossId + ", " + nu.roles.size() + " of " + people.size() + " kept in " + nu.squads.size() + " squad(s), rally " + nu.x + ", " + nu.y + ", " + nu.z);
				dbgSquads(nu);
				return new OrderResult(OrderCode.OK, nu.bossName, nu.bossLevel, phase);
			}
			dbg(old.caller, tag(old) + "another boss: none of " + options.size() + " option(s) makes a squad of these " + people.size() + ", the raid stays");
			return new OrderResult(OrderCode.NO_OTHER, old.bossName, old.bossLevel, phase);
		}
	}

	/** ADR-0058: what the new raid takes over from the old one before it replaces it - the helpers' marks, the live helpers, the bags before, the bosses turned away from. */
	private static void carry(Raid old, Raid nu, Npc boss)
	{
		nu.refused.addAll(old.refused);
		nu.refused.add(old.bossId);
		for (String n : nu.roles.keySet())
		{
			nu.help.put(n, old.help.getOrDefault(n, Help.CLAN));
			final Map<Integer, Integer> bag = old.before.get(n);
			if (bag != null)
			{
				nu.before.put(n, bag);
			}
		}
		nu.live.addAll(old.live);
		nu.liveWait.addAll(old.liveWait);
		for (String n : old.live)
		{
			nu.help.put(n, Help.LIVE);
		}
		nu.note = tacticNote(boss) + AiRaidReview.note(nu.clanId, nu.bossId);
		nu.phase = Phase.GATHER;
		nu.phaseAt = System.currentTimeMillis();
		if (sameSquads(old, nu))
		{
			// The parties already made stay whole - the command channel and its leader with them (BUFF of the new boss sees them done).
			nu.partyLeader = old.partyLeader;
			nu.ccDone = old.ccDone;
		}
	}

	private static boolean sameSquads(Raid a, Raid b)
	{
		if (a.squads.size() != b.squads.size())
		{
			return false;
		}
		final Set<Set<String>> sa = new LinkedHashSet<>();
		for (Squad q : a.squads)
		{
			sa.add(new LinkedHashSet<>(q.roles.keySet()));
		}
		final Set<Set<String>> sb = new LinkedHashSet<>();
		for (Squad q : b.squads)
		{
			sb.add(new LinkedHashSet<>(q.roles.keySet()));
		}
		return sa.equals(sb);
	}

	/**
	 * ADR-0058: the new raid is in the map - the members follow it: the ones the new plan did not take are let go as at a cancel (no town),
	 * a party that no longer matches the new squads is left (the GATHER of the new boss makes the parties again, AiRaid.party), the clan
	 * hears the new target, the live helpers get a whisper. The clan's raid count and time stay as they were.
	 */
	private static void adopt(Raid old, Raid nu, AiClan.State s, Clan clan, Npc boss, String who)
	{
		final Set<String> gaveAway = new LinkedHashSet<>();
		final List<AiBot> leaveParty = new ArrayList<>();
		for (String n : old.roles.keySet())
		{
			NURSE_DUTY.remove(n.toLowerCase());
			if (nu.roles.containsKey(n))
			{
				continue;
			}
			release(old, n, s, clan, gaveAway, false, "клан меняет владыку " + old.bossName + " на " + boss.getName() + " (" + boss.getLevel() + ") - мне не по уровню или я не нужен в новом составе, иду по своим делам");
			final AiBot b = anyBot(n);
			if (b != null)
			{
				disperse(old, b, "клан меняет владыку на " + boss.getName());
			}
		}
		for (String n : nu.roles.keySet())
		{
			MEMBER.put(n.toLowerCase(), clan.getId());
			final AiBot b = anyBot(n);
			if ((b == null) || (b.getPlayer() == null))
			{
				continue;
			}
			if (!nu.before.containsKey(n))
			{
				nu.before.put(n, bag(b.getPlayer()));
			}
			b.setHunting(false);
			b.event("raid", "клан меняет цель: не " + old.bossName + ", а владыка " + boss.getName() + " (" + boss.getLevel() + "), моя роль: " + nu.roles.get(n) + (nu.squads.size() > 1 ? ", пачка " + (nu.squads.indexOf(nu.squadOf(n)) + 1) : ""));
			// The party stays only if every raid bot in it is in this bot's new squad; else out of it - the new GATHER invites again.
			final Player p = b.getPlayer();
			if (p.isInParty() && raidParty(old, p))
			{
				final Squad q = nu.squadOf(n);
				for (Player m : p.getParty().getMembers())
				{
					if ((m != p) && old.roles.containsKey(m.getName()) && ((q == null) || !q.roles.containsKey(m.getName())))
					{
						leaveParty.add(b);
						break;
					}
				}
			}
		}
		for (AiBot b : leaveParty)
		{
			if ((b.getPlayer() != null) && b.getPlayer().isInParty())
			{
				b.getGroup().leave("клан меняет владыку на " + boss.getName() + " - пачки заново", false);
			}
		}
		s.log("рейд: меняем цель " + old.bossName + " -> " + boss.getName() + " (" + boss.getLevel() + "), " + who + "; " + nu.squads.size() + " пачк" + (nu.squads.size() == 1 ? "а" : "и") + ", " + nu.roles.size() + " человек");
		final AiBot callerBot = anyBot(nu.caller);
		final AiBot speaker = callerBot != null ? callerBot : AiClanTalk.officerBot(s, clan);
		if (speaker != null)
		{
			final String people = String.join(", ", nu.roles.keySet());
			AiClanTalk.event(s, clan, speaker, "Клан меняет цель рейда: не " + old.bossName + ", а владыка " + boss.getName() + " (" + boss.getLevel() + " ур.). Идут: " + people + ". Скажи клану новый сбор коротко. Тактика: " + nu.note, "Меняем цель: идём на " + boss.getName() + " (" + boss.getLevel() + " ур.)! Идут: " + people + ". Сбор у нового владыки. " + nu.note);
			for (String n : nu.live)
			{
				final Player p = World.getPlayer(n);
				if (p != null)
				{
					AiSocial.whisper(speaker.getPlayer(), p, "меняем цель: идём на " + boss.getName() + " (" + boss.getLevel() + " ур.), сбор - место " + nu.x + ", " + nu.y + ". Приглашу в пати там.");
				}
			}
		}
	}

	/** ADR-0058: the GM's and the board's words for the result of an order (English - the board has no Cyrillic). */
	static String orderText(OrderResult res, boolean cancel, int clanId, String wish)
	{
		final Clan c = AiClanCore.clan(clanId);
		final String clan = c == null ? "clan #" + clanId : c.getName();
		return switch (res.code())
		{
			case OK -> cancel ? "Raid of " + clan + " on " + res.boss() + " cancelled: the members go their own way where they stand." : "Raid of " + clan + " now goes to " + res.boss() + " (" + res.level() + ").";
			case NO_RAID -> clan + " has no raid now.";
			case TOO_LATE -> res.phase() == Phase.FIGHT ? "Too late: the fight with " + res.boss() + " is on - the boss is not switched." : "Too late: " + res.boss() + " is dead, the loot is being shared.";
			case EPIC -> "A minor epic (" + res.boss() + ") is not switched.";
			case NO_OTHER -> "No other fitting raid boss - " + clan + " stays on " + res.boss() + ".";
			case NO_SUCH_BOSS -> "No living raid boss named '" + (wish == null ? "" : wish.trim()) + "'.";
		};
	}

	/** ADR-0058: the raids going now (the GM's command, the board's buttons). */
	static List<RaidRow> raids()
	{
		final List<RaidRow> list = new ArrayList<>();
		for (Raid r : RAIDS_OF.values())
		{
			final Clan c = AiClanCore.clan(r.clanId);
			list.add(new RaidRow(r.clanId, c == null ? "?" : c.getName(), r.bossName, r.bossLevel, r.phase, r.squads.size(), r.roles.size(), r.live.size(), r.helped(), r.epicId > 0));
		}
		list.sort(Comparator.comparing(RaidRow::clan));
		return list;
	}

	/** ADR-0058: one raid in English (the GM's command, the board). */
	static String rowText(RaidRow row)
	{
		return row.clan() + ": " + row.boss() + " (" + row.level() + ") - " + row.phase() + ", squads " + row.squads() + ", people " + row.members() + (row.live() > 0 ? " + live " + row.live() : "") + (row.helped() ? ", with helpers" : "") + (row.epic() ? ", epic" : "");
	}

	/**
	 * A rally point 1200 before the boss. E10: on the boss's goal road, 1200 of road length before its end - the same point for every
	 * raid (AiGoalRoads.rally), put on the ground; no goal road - a random point of the circle as before.
	 */
	private static int[] rally(Npc boss)
	{
		final int[] road = AiGoalRoads.rally(boss.getId());
		if (road != null)
		{
			road[2] = AiMove.groundZ(road[0], road[1], road[2]);
			return road;
		}
		final double a = RND.nextDouble() * Math.PI * 2;
		return new int[]
		{
			boss.getX() + (int) (Math.cos(a) * 1200),
			boss.getY() + (int) (Math.sin(a) * 1200),
			boss.getZ()
		};
	}

	static Map<Integer, Integer> bag(Player p)
	{
		final Map<Integer, Integer> m = new HashMap<>();
		for (Item i : p.getInventory().getItems())
		{
			m.merge(i.getObjectId(), i.getCount(), Integer::sum);
		}
		return m;
	}

	/** ADR-0095: the commander takes the raid away from a lost fight. */
	static void retreatNow(Raid r, String why)
	{
		end(r, false, why);
	}

	static Npc boss(int bossId)
	{
		final GrandBoss g = GrandBossManager.getInstance().getBoss(bossId);
		if (g != null)
		{
			return g;
		}
		return RaidBossSpawnManager.getInstance().getBosses().get(bossId);
	}

	static AiBot anyBot(String name)
	{
		final AiBot b = AiClan.bot(name);
		return b != null ? b : AiBotManager.getInstance().getBot(name);
	}

	// ---------------------------------------------------------------- the RAID lines of the debug log (P5, ADR-0059)

	/** One line of the category RAID. {@code who}: the bot the event is about; an event of the whole raid - its caller ("-" when none). */
	static void dbg(String who, String message)
	{
		if (AiDebugLog.on())
		{
			AiDebugLog.log((who == null) || who.isEmpty() ? "-" : who, "RAID", message);
		}
	}

	/** The raid's mark at the head of its lines: boss, level, clan id. */
	static String tag(Raid r)
	{
		return "[" + r.bossName + " " + r.bossLevel + ", clan " + r.clanId + "] ";
	}

	/** One line per bot - the start of its road (the straight distance to the rally), then the squad with roles and helper marks. */
	private static void dbgSquads(Raid r)
	{
		if (!AiDebugLog.on())
		{
			return;
		}
		final Location rally = new Location(r.x, r.y, r.z);
		for (int i = 0; i < r.squads.size(); i++)
		{
			final List<String> seats = new ArrayList<>();
			for (Map.Entry<String, Role> e : r.squads.get(i).roles.entrySet())
			{
				final Help h = r.help.getOrDefault(e.getKey(), Help.CLAN);
				seats.add(e.getKey() + " " + e.getValue() + (h == Help.CLAN ? "" : " " + h));
				final AiBot b = anyBot(e.getKey());
				dbg(e.getKey(), tag(r) + "to the rally: " + ((b == null) || (b.getPlayer() == null) ? "not in the world" : (int) b.getPlayer().calculateDistance2D(rally) + " in a straight line") + ", role " + e.getValue() + ", squad " + (i + 1));
			}
			dbg(r.caller, tag(r) + "squad " + (i + 1) + " of " + r.squads.size() + ": " + String.join(", ", seats));
		}
	}

	/** At most once a minute (Raid.dbgStatusAt): GATHER - at the rally / on the way / dead / gone; FIGHT - the same against the boss. */
	private static void dbgStatus(Raid r, Npc boss, long now)
	{
		if (!AiDebugLog.on() || ((now - r.dbgStatusAt) < 60_000))
		{
			return;
		}
		r.dbgStatusAt = now;
		final boolean fight = r.phase == Phase.FIGHT;
		final Location rally = new Location(r.x, r.y, r.z);
		final List<String> here = new ArrayList<>();
		final List<String> road = new ArrayList<>();
		final List<String> dead = new ArrayList<>();
		final List<String> gone = new ArrayList<>();
		for (String n : r.roles.keySet())
		{
			final AiBot b = anyBot(n);
			final Integer in = MEMBER.get(n.toLowerCase());
			if ((b == null) || (b.getPlayer() == null) || !b.isSpawned())
			{
				gone.add(n + " (offline)");
				continue;
			}
			if ((in == null) || (in != r.clanId))
			{
				gone.add(n + " (out of the raid)");
				continue;
			}
			final Player p = b.getPlayer();
			final int d = (int) (fight && (boss != null) ? p.calculateDistance3D(boss) : p.calculateDistance2D(rally));
			if (p.isDead())
			{
				dead.add(n);
			}
			else if (d < (fight ? 1500 : 700))
			{
				here.add(n);
			}
			else
			{
				road.add(n + " " + d);
			}
		}
		dbg(r.caller, tag(r) + (fight ? "fighting " : "waiting ") + ((now - r.phaseAt) / 1000) + " s: " + here.size() + " of " + r.roles.size() + (fight ? " at the boss, " : " at the rally, ") + road.size() + (fight ? " away" : " on the way") + (road.isEmpty() ? "" : " (" + String.join(", ", road) + ")") + ", dead " + dead.size() + (dead.isEmpty() ? "" : " (" + String.join(", ", dead) + ")") + ", missing: " + (gone.isEmpty() ? "none" : String.join(", ", gone)) + (r.live.isEmpty() ? "" : ", live helpers " + r.live.size()));
	}

	/** Before the pull: who of each squad is in its leader's party (an invite not accepted shows here). */
	private static void dbgParties(Raid r)
	{
		if (!AiDebugLog.on())
		{
			return;
		}
		for (int i = 0; i < r.squads.size(); i++)
		{
			final Squad q = r.squads.get(i);
			final List<String> out = new ArrayList<>();
			for (String n : q.roles.keySet())
			{
				final AiBot b = anyBot(n);
				final Party party = (b == null) || (b.getPlayer() == null) ? null : b.getPlayer().getParty();
				if ((party == null) || (party.getLeader() == null) || !party.getLeader().getName().equalsIgnoreCase(q.leader))
				{
					out.add(n);
				}
			}
			dbg(r.caller, tag(r) + "squad " + (i + 1) + " party of " + (q.leader.isEmpty() ? "-" : q.leader) + ": " + (q.roles.size() - out.size()) + " of " + q.roles.size() + " in" + (out.isEmpty() ? "" : ", not in: " + String.join(", ", out)));
		}
	}

	/** The last line of a raid: won / cancelled / failed and why, how long, who came, who died. */
	private static void dbgEnd(Raid r, AiClan.State s, boolean won, String why, String cancelledBy)
	{
		if (!AiDebugLog.on())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final long started = s == null ? 0 : s.num("raidAt", 0);
		final Location rally = new Location(r.x, r.y, r.z);
		final List<AiBot> members = members(r);
		final List<String> dead = new ArrayList<>();
		final List<String> away = new ArrayList<>();
		for (AiBot b : members)
		{
			final Player p = b.getPlayer();
			if (p.isDead())
			{
				dead.add(b.getName());
			}
			if (p.calculateDistance2D(rally) >= 1500)
			{
				away.add(b.getName() + " " + (int) p.calculateDistance2D(rally));
			}
		}
		dbg(r.caller, tag(r) + "END " + (won ? "WON" : (cancelledBy != null) ? "CANCELLED by " + cancelledBy : "FAILED") + ", reason (clan log) '" + why + "'; " + r.phase + " for " + ((now - r.phaseAt) / 1000) + " s, raid " + (started > 0 ? ((now - started) / 60_000) + " min" : "? min") + "; within 1500 of the rally " + (members.size() - away.size()) + " of " + r.roles.size() + (away.isEmpty() ? "" : ", away: " + String.join(", ", away)) + (members.size() < r.roles.size() ? ", offline " + (r.roles.size() - members.size()) : "") + ", dead " + dead.size() + (dead.isEmpty() ? "" : " (" + String.join(", ", dead) + ")") + ", live helpers " + r.live.size());
	}

	// ---------------------------------------------------------------- phases

	private static void phaseTick(Raid r, long now)
	{
		if (RAIDS_OF.get(r.clanId) != r)
		{
			return; // ADR-0058: cancelled or replaced by another boss (switchBoss) since the tick took its list.
		}
		final AiClan.State s = AiClan.state(r.clanId);
		final Clan clan = AiClanCore.clan(r.clanId);
		if ((s == null) || (clan == null))
		{
			end(r, false, "клан исчез");
			return;
		}
		final Npc boss = boss(r.bossId);
		final List<AiBot> members = members(r);
		switch (r.phase)
		{
			case GATHER ->
			{
				if ((boss == null) || boss.isDead())
				{
					end(r, false, boss == null ? "владыки нет" : "владыку убили до нас");
					return;
				}
				dbgStatus(r, boss, now);
				// ADR-0089 (owner quiz 20.12: "6 minutes, from 7 of 9"; was Core 03.12 "full or not at all", 20 min): who left the raid is out
				// of the count, a seat freed early is offered again, those at the rally are in their parties from the first look.
				AiRaidGather.tick(r, clan, now);
				final List<AiBot> present = AiRaidGather.present(r, members(r));
				final Epic e = r.epicId > 0 ? EPICS.get(r.epicId) : null;
				final int full = r.roles.size();
				final int here = present.size();
				final boolean tank = AiRaidGather.hasRole(r, present, Role.TANK);
				final boolean healer = AiRaidGather.hasRole(r, present, Role.HEALER);
				// ADR-0090 (owner quiz 20.12, round 2: "7 of 9 - from the call"): the bar is counted from the bots the call took (a raid of 5 left
				// after the drops went with 3).
				final int called = Math.max(full, r.calledSize);
				switch (AiRaidGather.rule(here, full, called, r.squads.size(), now - r.phaseAt, e != null, (e != null) && (now >= e.startAt), tank, healer))
				{
					case FAIL ->
					{
						end(r, false, AiRaidGather.failWhy(here, called, r.squads.size(), tank, healer));
						return;
					}
					case GO ->
					{
						dbg(r.caller, tag(r) + "phase GATHER -> BUFF: " + here + " of " + full + " at the rally after " + ((now - r.phaseAt) / 1000) + " s" + (here < full ? " - goes without the absent" : "") + ", buffs start");
						AiRaidGather.go(r, present);
						r.phase = Phase.BUFF;
						r.phaseAt = now;
						AiAgentRaid.begins(r); // ADR-0095: the cloud commander plans the fight while the raid buffs.
					}
					default ->
					{
						// Still gathering.
					}
				}
			}
			case BUFF ->
			{
				if ((boss == null) || boss.isDead())
				{
					end(r, false, "владыку убили до нас");
					return;
				}
				commandChannel(r);
				final Epic e = r.epicId > 0 ? EPICS.get(r.epicId) : null;
				if (((now - r.phaseAt) > BUFF_MS) && ((e != null) || !AiRaidReview.waitsForMana(r, members, now - r.phaseAt - BUFF_MS)) && ((e == null) || (e.callerClanId == r.clanId) || e.fighting || !RAIDS_OF.containsKey(e.callerClanId)))
				{
					dbg(r.caller, tag(r) + "phase BUFF -> FIGHT after " + ((now - r.phaseAt) / 1000) + " s, buffs done: alive " + members.stream().filter(b -> !b.getPlayer().isDead()).count() + " of " + r.roles.size() + ", average level " + (int) members.stream().mapToInt(b -> b.getPlayer().getLevel()).average().orElse(0) + ", party leader " + r.partyLeader + ", command channel " + ((r.squads.size() < 2) && (e == null) ? "not needed" : r.ccDone ? "settled (see the command channel line)" : "NOT complete"));
					dbgParties(r);
					r.phase = Phase.FIGHT;
					r.phaseAt = now;
					if (e != null)
					{
						e.fighting = true;
					}
					final AiBot leader = anyBot(r.partyLeader);
					if (leader != null)
					{
						AiSocial.say(leader.getPlayer(), r.ccDone ? ChatType.PARTYROOM_ALL : ChatType.PARTY, "Танк, тяни " + r.bossName + ". Остальные - после танка. " + r.note);
					}
				}
			}
			case FIGHT ->
			{
				if ((boss == null) || boss.isDead())
				{
					if (r.phase == Phase.FIGHT)
					{
						end(r, false, "владыку убил кто-то другой");
					}
					return;
				}
				dbgStatus(r, boss, now);
				final long dead = members.stream().filter(b -> b.getPlayer().isDead()).count();
				if ((dead >= Math.ceil(members.size() * 0.6)) || ((now - r.phaseAt) > FIGHT_MS))
				{
					end(r, false, dead > 0 ? "отряд разбит (" + dead + " погибли)" : "не одолели за 25 минут");
					return;
				}
				// ADR-0090 (owner quiz 20.12, round 2; run 20.12: a raid "fought" 22 minutes with 1 of 7 at the boss - the fallen had risen in
				// town and were not dead any more): fewer than half of the raid alive at the boss for THIN_MS - the raid is beaten.
				final long at = members.stream().filter(b -> !b.getPlayer().isDead() && (b.getPlayer().calculateDistance3D(boss) < FIGHT_NEAR)).count();
				r.thinSince = AiRaidGather.thinSince(r.thinSince, at, r.roles.size(), r.epicId > 0, now);
				if (AiRaidGather.beaten(r.thinSince, now))
				{
					end(r, false, "у владыки осталось " + at + " из " + r.roles.size() + " - отряд разбит");
					return;
				}
				if (r.epicId == 0)
				{
					interference(r, s, boss);
					if (defend(r, s, clan, members))
					{
						return;
					}
				}
			}
			case LOOT ->
			{
				if ((now - r.phaseAt) > (r.brawl ? BRAWL_MS : LOOT_MS))
				{
					share(r, clan);
				}
			}
			case SHARE ->
			{
				r.transfers.removeIf(t -> anyBot(t.from()) == null);
				if (r.transfers.isEmpty() || ((now - r.phaseAt) > SHARE_MS))
				{
					end(r, true, "владыка мёртв");
				}
			}
		}
	}

	/** Every bot of the raid (clan and helpers). */
	static List<AiBot> members(Raid r)
	{
		final List<AiBot> list = new ArrayList<>();
		for (String n : r.roles.keySet())
		{
			final AiBot b = anyBot(n);
			if ((b != null) && (b.getPlayer() != null) && b.isSpawned())
			{
				list.add(b);
			}
		}
		return list;
	}

	/**
	 * ADR-0089 (owner quiz 20.12; was "one party per squad" made at the start of BUFF): the parties are made at the rally from the first
	 * look of the gathering, the count and the start are AiRaidGather's - these are the doors of the other files into it.
	 * A live player invites a raid bot into his party: declined, and he is taken on a free seat of the raid instead.
	 * @return {@code true} if the invitation was the raid's business (answered)
	 */
	static boolean liveInvite(AiBot bot, Player player)
	{
		return AiRaidGather.liveJoin(bot, player, true);
	}

	/** ADR-0089: «можно с вами», «дайте пати» of a live player near a raid's squad (AiBotManager.heard). @return {@code true} if answered */
	static boolean liveAsk(List<AiBot> named, List<AiBot> listeners, Player sender, String text)
	{
		return AiRaidGather.liveAsk(named, listeners, sender, text);
	}

	/** ADR-0089: the raid in the bot's state for the model ("" outside a raid). */
	static String promptLine(AiBot bot)
	{
		return AiRaidGather.promptLine(bot);
	}

	/**
	 * User 18.11 #2 "a real command channel": the squad head with Clan Imperium or a Strategy Guide (the bot shop) creates it, the other
	 * squads' parties join; on an epic the caller's channel takes every clan's squads.
	 */
	private static void commandChannel(Raid r)
	{
		final Epic e = r.epicId > 0 ? EPICS.get(r.epicId) : null;
		if (r.ccDone || ((r.squads.size() < 2) && (e == null)))
		{
			return;
		}
		CommandChannel cc = (e != null) && (e.callerClanId != r.clanId) ? e.cc : null;
		if ((cc == null) && ((e == null) || (e.callerClanId == r.clanId)))
		{
			for (Squad q : r.squads)
			{
				final AiBot head = anyBot(q.leader);
				final Player p = head == null ? null : head.getPlayer();
				if ((p != null) && (p.getParty() != null) && (p.getParty().getLeader() == p) && !p.getParty().isInCommandChannel() && ((p.getSkillLevel(CLAN_IMPERIUM) > 0) || (p.getInventory().getItemByItemId(STRATEGY_GUIDE) != null)))
				{
					cc = new CommandChannel(p);
					r.partyLeader = p.getName();
					dbg(r.caller, tag(r) + "command channel made by " + p.getName() + " (" + (p.getSkillLevel(CLAN_IMPERIUM) > 0 ? "Clan Imperium" : "Strategy Guide") + ")");
					if (e != null)
					{
						e.cc = cc;
					}
					break;
				}
			}
		}
		if (cc == null)
		{
			if ((System.currentTimeMillis() - r.phaseAt) > 60_000)
			{
				r.ccDone = true; // No Clan Imperium and no Strategy Guide - the squads fight side by side.
				dbg(r.caller, tag(r) + "no command channel: no squad head with Clan Imperium or a Strategy Guide leads a party, " + r.squads.size() + " squads fight side by side");
				final AiClan.State s = AiClan.state(r.clanId);
				if (s != null)
				{
					s.log("без командного канала на " + r.bossName + ": ни Clan Imperium, ни Strategy Guide");
				}
			}
			return;
		}
		boolean all = true;
		for (Squad q : r.squads)
		{
			final AiBot head = anyBot(q.leader);
			final Party party = head == null ? null : head.getPlayer().getParty();
			if (party == null)
			{
				all = false;
				continue;
			}
			if (!party.isInCommandChannel())
			{
				cc.addParty(party);
			}
		}
		r.ccDone = all;
		if (all)
		{
			dbg(r.caller, tag(r) + "command channel complete: " + r.squads.size() + " squad parties in it");
		}
	}

	// ---------------------------------------------------------------- war enemies at a raid (user 18.11 #2)

	/** Another clan on our boss (user 18.11: a reason for war). */
	private static void interference(Raid r, AiClan.State s, Npc boss)
	{
		if (!(boss instanceof Attackable a))
		{
			return;
		}
		for (Creature c : a.getAggroList().keySet())
		{
			final Player p = c == null ? null : c.asPlayer();
			if ((p != null) && (p.getClanId() > 0) && (p.getClanId() != r.clanId) && !r.help.containsKey(p.getName()) && ((p.getAllyId() <= 0) || (p.getAllyId() != AiClanCore.clan(r.clanId).getAllyId())) && r.grieved.add(Integer.toString(p.getClanId())))
			{
				AiClanWar.grievance(s, p.getClanId(), 12, "клан " + p.getClan().getName() + " полез на нашего владыку " + r.bossName);
			}
		}
	}

	/** War enemies near the raid (bots or live): the call for help once; twice as many - retreat (user 18.11 #2). @return ended */
	private static boolean defend(Raid r, AiClan.State s, Clan clan, List<AiBot> members)
	{
		final Npc boss = boss(r.bossId);
		if (boss == null)
		{
			return false;
		}
		int enemies = 0;
		Player one = null;
		for (Player o : World.getVisibleObjectsInRange(boss, Player.class, 1800))
		{
			final Clan oc = o.getClan();
			if (!o.isDead() && (oc != null) && AiClanCore.mutualWar(clan, oc) && !AiClanCore.isAcademy(o)) // ADR-0058: a pupil is no war enemy.
			{
				enemies++;
				one = o;
			}
		}
		if (one == null)
		{
			return false;
		}
		final long alive = members.stream().filter(b -> !b.getPlayer().isDead()).count();
		if (!r.called)
		{
			r.called = true;
			final AiBot chief = anyBot(r.partyLeader);
			if (chief != null)
			{
				AiClanRecruit.callClan(chief, one, "варовцы мешают нам бить " + r.bossName);
				if (clan.getAllyId() > 0)
				{
					AiSocial.say(chief.getPlayer(), ChatType.ALLIANCE, "Союзники, на нас у " + r.bossName + " напали " + one.getClan().getName() + "! Нужна помощь!");
				}
				AiClanTalk.event(s, clan, chief, "Во время боя с владыкой " + r.bossName + " на отряд напал клан " + one.getClan().getName() + " (вар). Позови своих, коротко и зло.", one.getClan().getName() + " лезут к нам на " + r.bossName + "! Кто рядом - сюда!");
			}
			s.log("на рейд " + r.bossName + " напали варовцы " + one.getClan().getName() + " (" + enemies + ")");
			dbg(r.caller, tag(r) + "war enemies of " + one.getClan().getName() + " at the boss: " + enemies + " against " + alive + " alive (retreat at twice as many)");
		}
		if (enemies >= (alive * 2))
		{
			end(r, false, "варовцы " + one.getClan().getName() + " задавили числом (" + enemies + " против " + alive + ")");
			return true;
		}
		return false;
	}

	/**
	 * Enemies of a mutual war learn of a raid (user 18.11 #2: they saw it themselves, or the town talked of the gathering) and come in
	 * about one raid of four (more often with a cruel or warlike chief) - each time with another plan.
	 */
	private static void strikeTick(long now)
	{
		for (Strike st : new ArrayList<>(STRIKES.values()))
		{
			final Raid r = RAIDS_OF.get(st.targetClanId);
			st.members.removeIf(n ->
			{
				final AiBot b = AiClan.bot(n);
				return (b == null) || !b.isSpawned();
			});
			if ((st.members.size() < 2) || ((now - st.created) > (35 * 60_000L)) || ((r == null) && ((now - st.created) > 90_000)) || ((r != null) && (r.bossId != st.bossId)))
			{
				endStrike(st, r == null ? "рейд врага кончился" : "отряд разошёлся");
			}
		}
		for (Raid r : RAIDS_OF.values())
		{
			if ((r.epicId > 0) || (r.phase.ordinal() > Phase.FIGHT.ordinal()))
			{
				continue;
			}
			final Clan clan = AiClanCore.clan(r.clanId);
			final Npc boss = boss(r.bossId);
			if ((clan == null) || (boss == null))
			{
				continue;
			}
			for (int enemyId : AiClanCore.wars(clan))
			{
				final Clan enemy = AiClanCore.clan(enemyId);
				if ((enemy == null) || !AiClanCore.mutualWar(clan, enemy) || !AiClan.botLed(enemy) || STRIKES.containsKey(enemyId) || RAIDS_OF.containsKey(enemyId) || r.strikeRolled.contains(enemyId))
				{
					continue;
				}
				boolean seen = false;
				for (AiBot b : AiClan.bots(enemy))
				{
					if (b.isSpawned() && ((b.getPlayer().calculateDistance2D(boss) < SEE_STRIKE) || (b.getPlayer().calculateDistance2D(new Location(r.x, r.y, r.z)) < SEE_STRIKE)))
					{
						seen = true;
						break;
					}
				}
				final boolean rumor = (r.phase == Phase.GATHER) && (RND.nextDouble() < 0.35);
				if (!seen && !rumor)
				{
					if (r.phase != Phase.GATHER)
					{
						r.strikeRolled.add(enemyId);
					}
					continue;
				}
				r.strikeRolled.add(enemyId);
				final AiClan.State es = AiClan.state(enemyId);
				final double base = 0.25 * (es == null ? 1 : es.style == AiClan.Style.CRUEL || es.style == AiClan.Style.WAR ? 1.4 : es.style == AiClan.Style.KIND || es.style == AiClan.Style.HONOR ? 0.7 : 1);
				if (RND.nextDouble() > base)
				{
					continue;
				}
				strike(r, clan, enemy, es, boss, seen);
			}
		}
	}

	private static void strike(Raid r, Clan victim, Clan enemy, AiClan.State es, Npc boss, boolean seen)
	{
		final List<AiBot> pool = new ArrayList<>();
		for (AiBot b : AiClan.bots(enemy))
		{
			final Player p = b.getPlayer();
			if (free(b) && (p.getLevel() >= (boss.getLevel() - 10)) && (p.getLevel() <= (boss.getLevel() + CURSE_GAP)))
			{
				pool.add(b);
			}
		}
		if (pool.size() < 3)
		{
			return;
		}
		pool.sort(Comparator.comparingDouble((AiBot b) -> b.getPersona().traits().bravery() + (b.getPersona().traits().aggression() * 0.5)).reversed());
		final int n = Math.min(pool.size(), Math.max(3, (r.roles.size() / 2) + RND.nextInt(4)));
		final boolean cruel = (es != null) && ((es.style == AiClan.Style.CRUEL) || (es.style == AiClan.Style.WAR));
		final double roll = RND.nextDouble();
		final Tactic tactic = roll < (cruel ? 0.25 : 0.3) ? Tactic.HEALERS : roll < (cruel ? 0.45 : 0.5) ? Tactic.AGGRO : roll < (cruel ? 0.65 : 0.62) ? Tactic.STEAL : Tactic.AFTER;
		final double a = RND.nextDouble() * Math.PI * 2;
		final Strike st = new Strike(enemy.getId(), victim.getId(), r.bossId, tactic, boss.getX() + (int) (Math.cos(a) * 1500), boss.getY() + (int) (Math.sin(a) * 1500), boss.getZ());
		for (int i = 0; i < n; i++)
		{
			final AiBot b = pool.get(i);
			st.members.add(b.getName());
			STRIKER.put(b.getName().toLowerCase(), enemy.getId());
			b.setHunting(false);
			AiClanDuty.end(b, "вылазка на рейд врага");
			if (b.getPlayer().isInParty())
			{
				b.getGroup().leave("вылазка клана", false);
			}
			b.event("clan", "вылазка на рейд " + victim.getName() + " у " + r.bossName + ": " + tactic.words);
		}
		STRIKES.put(enemy.getId(), st);
		if (es != null)
		{
			es.log("вылазка на рейд " + victim.getName() + " у " + r.bossName + " (" + n + "): " + tactic.words + (seen ? " - заметили их" : " - слухи из города"));
			final AiBot chief = AiClan.bot(AiClanCore.leaderName(enemy)) != null ? AiClan.bot(AiClanCore.leaderName(enemy)) : AiClanTalk.officerBot(es, enemy);
			if (chief != null)
			{
				AiClanTalk.event(es, enemy, chief, "Ваши враги по вару, клан " + victim.getName() + ", пошли на владыку " + r.bossName + (seen ? " - ваши их видели" : " - в городе болтают о их сборе") + ". Ты ведёшь вылазку (" + String.join(", ", st.members) + "): " + tactic.words + ". Скажи клану.", victim.getName() + " пошли на " + r.bossName + ". Идём: " + String.join(", ", st.members) + " - " + tactic.words + ".");
			}
		}
	}

	private static void endStrike(Strike st, String why)
	{
		STRIKES.remove(st.clanId);
		for (String n : st.members)
		{
			STRIKER.remove(n.toLowerCase());
			final AiBot b = AiClan.bot(n);
			if (b != null)
			{
				b.event("clan", "вылазка окончена: " + why);
			}
		}
	}

	/** A striker's tick (user 18.11 #2 "every time differently"). @return {@code true} while the strike drives it */
	private static boolean strikeTick(AiBot bot, Player me)
	{
		final Integer cid = STRIKER.get(bot.getName().toLowerCase());
		final Strike st = cid == null ? null : STRIKES.get(cid);
		if (st == null)
		{
			STRIKER.remove(bot.getName().toLowerCase());
			return false;
		}
		if (me.isDead())
		{
			return true;
		}
		final Raid r = RAIDS_OF.get(st.targetClanId);
		final Npc boss = boss(st.bossId);
		if (bot.getCombat().isFighting())
		{
			return true;
		}
		final int t = AiClanDuty.travel(bot, me, st.sx, st.sy, st.sz, 400, "вылазка к " + (r == null ? "владыке" : r.bossName));
		if (t < 0)
		{
			STRIKER.remove(bot.getName().toLowerCase());
			return false;
		}
		if ((t == 0) && (me.calculateDistance2D(new Location(st.sx, st.sy, st.sz)) > 2500))
		{
			return true;
		}
		final boolean bossAlive = (boss != null) && !boss.isDead();
		final double hp = bossAlive ? boss.getCurrentHpPercent() : 0;
		final boolean fight = (r != null) && (r.phase == Phase.FIGHT);
		boolean go = false;
		switch (st.tactic)
		{
			case HEALERS, AGGRO -> go = fight;
			case STEAL -> go = fight && (hp < 25);
			case AFTER -> go = (r != null) && (r.phase.ordinal() >= Phase.LOOT.ordinal());
		}
		if (!go)
		{
			return true;
		}
		if (!st.struck)
		{
			st.struck = true;
			st.aggroUntil = System.currentTimeMillis() + 60_000;
			AiSocial.sayNear(me, AiClanTalk.pick(new String[]
			{
				"Вар есть вар! Ваш владыка - наш!",
				"Сюрприз, " + AiClanCore.clan(st.targetClanId).getName() + "!",
				"Бей их хилов!"
			}));
		}
		// STEAL: the boss itself once the raid is broken (its damage counts only within range - those gone to town lose the drop).
		if ((st.tactic == Tactic.STEAL) && bossAlive && ((r == null) || raidBroken(r)))
		{
			bot.getCombat().engage(boss, "вылазка: добивает владыку " + boss.getName() + " врагов");
			return true;
		}
		if ((st.tactic == Tactic.AGGRO) && bossAlive && (System.currentTimeMillis() < st.aggroUntil))
		{
			bot.getCombat().engage(boss, "вылазка: сбивает агро владыки врагов");
			return true;
		}
		if ((r != null) && (r.phase.ordinal() >= Phase.LOOT.ordinal()) && pickLoot(bot, me, 900))
		{
			return true;
		}
		final Player target = raidTarget(me, r, st.tactic != Tactic.AFTER);
		if (target != null)
		{
			bot.getCombat().engage(target, "вылазка на рейд врага: бьёт " + target.getName());
		}
		return true;
	}

	private static boolean raidBroken(Raid r)
	{
		final List<AiBot> m = members(r);
		final long alive = m.stream().filter(b -> !b.getPlayer().isDead() && (b.getPlayer().calculateDistance3D(boss(r.bossId)) < 1500)).count();
		return alive < Math.max(2, m.size() * 0.3);
	}

	/** A raid member to strike: healers and buffers first. */
	private static Player raidTarget(Player me, Raid r, boolean healersFirst)
	{
		if (r == null)
		{
			return null;
		}
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Map.Entry<String, Role> e : r.roles.entrySet())
		{
			final AiBot b = anyBot(e.getKey());
			final Player p = b == null ? null : b.getPlayer();
			if ((p == null) || p.isDead() || (p.calculateDistance3D(me) > 2000))
			{
				continue;
			}
			final double d = p.calculateDistance3D(me) - (healersFirst && ((e.getValue() == Role.HEALER) || (e.getValue() == Role.BUFFER)) ? 1500 : 0);
			if (d < bd)
			{
				bd = d;
				best = p;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- the minor epics for all clans (user 18.11 #2)

	/** Power of a clan for the call (members, levels, reputation). */
	private static double epicPower(Clan clan, int bossLevel)
	{
		double p = 0;
		for (AiBot b : AiClan.bots(clan))
		{
			final Player pl = b.getPlayer();
			if ((pl != null) && (pl.getLevel() >= (bossLevel - 10)) && (pl.getLevel() <= (bossLevel + CURSE_GAP)))
			{
				p += pl.getLevel() + (outfitGrade(pl) * 5);
			}
		}
		return p + (clan.getReputationScore() / 100.0);
	}

	private static void epicTick(long now)
	{
		for (Epic e : new ArrayList<>(EPICS.values()))
		{
			final Npc boss = boss(e.bossId);
			if ((e.brawlUntil > 0) && (now > e.brawlUntil))
			{
				EPICS.remove(e.bossId);
				continue;
			}
			if ((e.brawlUntil == 0) && ((boss == null) || boss.isDead() || ((now - e.startAt) > (90 * 60_000L))))
			{
				EPICS.remove(e.bossId);
				continue;
			}
			if (!e.raised && (now >= (e.startAt - EPIC_GATHER_MS)))
			{
				e.raised = true;
				for (int cid : new ArrayList<>(e.clans))
				{
					final AiClan.State s = AiClan.state(cid);
					final Clan clan = AiClanCore.clan(cid);
					if ((s == null) || (clan == null) || RAIDS_OF.containsKey(cid))
					{
						e.clans.remove(cid);
						continue;
					}
					if (!call(s, clan, AiClan.bot(AiClanCore.leaderName(clan)), null, "", e))
					{
						e.clans.remove(cid);
						s.log("не собрали отряд на " + e.bossName + " (грейд или роли)");
					}
				}
				if (e.clans.isEmpty())
				{
					EPICS.remove(e.bossId);
				}
			}
		}
		for (int id : MINOR_EPICS)
		{
			if (EPICS.containsKey(id) || ((now - EPIC_LAST.getOrDefault(id, 0L)) < EPIC_GAP_MS))
			{
				continue;
			}
			final GrandBoss g = GrandBossManager.getInstance().getBoss(id);
			if ((g == null) || g.isDead() || !g.isSpawned() || g.isInCombat())
			{
				continue;
			}
			final int delay = 30 + RND.nextInt(31);
			if ((id == ZAKEN) && !zakenDay(delay))
			{
				continue;
			}
			// The strongest bot clan with enough fit members calls (user 18.11 #2).
			Clan caller = null;
			double best = 0;
			for (AiClan.State s : AiClan.states())
			{
				final Clan c = s.clan();
				if ((c == null) || !AiClan.botLed(c) || RAIDS_OF.containsKey(c.getId()) || (fitCount(c, g.getLevel()) < MIN_PARTY))
				{
					continue;
				}
				final double p = epicPower(c, g.getLevel());
				if (p > best)
				{
					best = p;
					caller = c;
				}
			}
			EPIC_LAST.put(id, now - EPIC_GAP_MS + 1_800_000L); // Look again in 30 min if nobody calls.
			if (caller == null)
			{
				continue;
			}
			final AiBot chief = AiClan.bot(AiClanCore.leaderName(caller));
			if ((chief == null) || (RND.nextDouble() > (0.35 + (chief.getPersona().traits().bravery() * 0.4) + (chief.getPersona().traits().aggression() * 0.2))))
			{
				continue;
			}
			EPIC_LAST.put(id, now);
			final Epic e = new Epic(g, caller.getId(), now + (delay * 60_000L), rally(g));
			e.clans.add(caller.getId());
			EPICS.put(id, e);
			final String when = new java.text.SimpleDateFormat("HH:mm").format(new java.util.Date(e.startAt));
			AiSocial.shout(chief.getPlayer(), "Клан " + caller.getName() + " зовёт все кланы на " + g.getName() + " в " + when + "! На бою перемирие, после - кто успел, тот и взял.");
			AiClanCore.announce("Клан " + caller.getName() + " собирает все кланы на " + g.getName() + " в " + when + ". Перемирие до смерти владыки, дальше - драка за дроп.");
			final AiClan.State cs = AiClan.state(caller.getId());
			if (cs != null)
			{
				cs.log("зовём все кланы на " + g.getName() + " в " + when);
			}
			answerEpic(e, caller, g);
		}
	}

	private static int fitCount(Clan clan, int bossLevel)
	{
		int n = 0;
		for (AiBot b : AiClan.bots(clan))
		{
			final Player p = b.getPlayer();
			if ((p != null) && free(b) && fits(p, role(p), bossLevel, bossLevel))
			{
				n++;
			}
		}
		return n;
	}

	/** Leaders of the other bot clans answer the call by character (user 18.11 #2). */
	private static void answerEpic(Epic e, Clan caller, Npc boss)
	{
		for (AiClan.State s : AiClan.states())
		{
			final Clan c = s.clan();
			if ((c == null) || (c.getId() == caller.getId()) || !AiClan.botLed(c) || RAIDS_OF.containsKey(c.getId()) || (fitCount(c, boss.getLevel()) < MIN_PARTY))
			{
				continue;
			}
			final AiBot lb = AiClan.bot(AiClanCore.leaderName(c));
			if (lb == null)
			{
				continue;
			}
			final AiPersona.Traits t = lb.getPersona().traits();
			final double want = 0.1 + (t.bravery() * 0.35) + (t.greed() * 0.35) + (t.sociability() * 0.2) + (AiClanCore.mutualWar(c, caller) ? -0.05 : 0.05) + ((RND.nextDouble() - 0.5) * 0.2);
			final String line;
			if (want >= 0.45)
			{
				e.clans.add(c.getId());
				line = AiClanTalk.pick(new String[]
				{
					c.getName() + " идёт на " + boss.getName() + "!",
					"Будем. " + c.getName() + " в деле.",
					"Идём. Но дроп - кто успел."
				});
				s.log("идём на " + boss.getName() + " вместе со всеми (зовёт " + caller.getName() + ")");
				AiClanTalk.event(s, c, lb, "Клан " + caller.getName() + " зовёт все кланы на " + boss.getName() + ", на бою перемирие, после - драка за дроп. Ты решил идти. Скажи клану сбор.", "Идём на " + boss.getName() + " со всеми. На бою - перемирие, после - хватайте дроп!");
			}
			else
			{
				line = AiClanTalk.pick(new String[]
				{
					c.getName() + " пас.",
					"Без нас.",
					"Не в этот раз."
				});
			}
			if (RND.nextDouble() < 0.6)
			{
				AiSocial.shout(lb.getPlayer(), line);
			}
		}
	}

	// ---------------------------------------------------------------- the end of a raid

	private static boolean end(Raid r, boolean won, String why)
	{
		return end(r, won, why, null);
	}

	/**
	 * The end of a raid: the members out of it, the loot into the clan warehouse later, merits, the clan's log and chat; a failure sends the
	 * living to town. ADR-0058 (owner quiz 13.12): a cancel ({@code cancelledBy} - who said it) sends nobody to town - the members leave the
	 * raid parties and go their own way where they stand.
	 * @return {@code false} if this raid had ended already or was replaced by another boss (switchBoss) - then nothing is done
	 */
	private static boolean end(Raid r, boolean won, String why, String cancelledBy)
	{
		if (!RAIDS_OF.remove(r.clanId, r))
		{
			return false; // ADR-0058: ended already (another thread) or replaced by switchBoss - the members belong to the raid in the map.
		}
		final boolean cancelled = cancelledBy != null;
		final AiClan.State s = AiClan.state(r.clanId);
		final Clan clan = AiClanCore.clan(r.clanId);
		dbgEnd(r, s, won, why, cancelledBy);
		final Set<String> gaveAway = new LinkedHashSet<>();
		for (Transfer t : r.transfers)
		{
			gaveAway.add(t.from() + "#" + t.objectId());
		}
		for (String n : r.roles.keySet())
		{
			release(r, n, s, clan, gaveAway, won, (won ? "убили владыку " : "рейд на владыку ") + r.bossName + (won ? "" : cancelled ? " отменён" : " не удался: " + why));
		}
		for (String n : r.live)
		{
			LIVE_OFFERS.remove(n.toLowerCase());
		}
		if (cancelled || !won)
		{
			// ADR-0090 (run 20.12): a failed raid leaves its parties too - a bot kept in the raid's party stood with its own business waiting.
			for (AiBot b : members(r))
			{
				disperse(r, b, cancelled ? "рейд на " + r.bossName + " отменён" : "рейд на " + r.bossName + " не удался");
			}
		}
		if ((s == null) || (clan == null))
		{
			return true;
		}
		s.log("рейд на " + r.bossName + ": " + (won ? "победа" : cancelled ? "отменён — " + cancelledBy : "неудача — " + why));
		final AiBot speaker = anyBot(r.partyLeader) != null ? anyBot(r.partyLeader) : AiClanTalk.officerBot(s, clan);
		if (cancelled)
		{
			if (speaker != null)
			{
				AiClanTalk.event(s, clan, speaker, "Рейд на владыку " + r.bossName + " отменён (" + cancelledBy + "). Скажи клану коротко, по характеру: сбор отменён, расходимся по своим делам.", "Сбор на " + r.bossName + " отменён. Расходимся.");
				for (String n : r.live)
				{
					final Player p = World.getPlayer(n);
					if (p != null)
					{
						AiSocial.whisper(speaker.getPlayer(), p, "рейд на " + r.bossName + " отменён - расходимся. Спасибо, что откликнулся.");
					}
				}
			}
			return true;
		}
		AiAgentRaid.ended(r, won, why); // ADR-0095
		AiRaidReview.finish(r, s, speaker, won, why); // ADR-0091: what went wrong, the talk about it, the plan for the next try.
		if (speaker != null)
		{
			AiClanTalk.event(s, clan, speaker, won ? "Ваш отряд только что одолел владыку " + r.bossName + "! Порадуйся с кланом, добычу — в склад клана." : "Рейд на владыку " + r.bossName + " не удался: " + why + ". Скажи клану по характеру.", won ? r.bossName + " повержен! Добычу — в склад клана." : "Не вышло с " + r.bossName + ": " + why + ". Отходим.");
		}
		if (!won && !cancelled)
		{
			for (AiBot b : members(r))
			{
				if (!b.getPlayer().isDead())
				{
					b.teleportToTown("рейд не удался - в город");
				}
			}
		}
		return true;
	}

	/** One member out of a raid (its end, or ADR-0058: the new boss's plan did not take him): the maps, the loot for the clan warehouse, merits, the event. */
	private static void release(Raid r, String n, AiClan.State s, Clan clan, Set<String> gaveAway, boolean won, String event)
	{
		MEMBER.remove(n.toLowerCase());
		PREP.remove(n.toLowerCase());
		NURSE_DUTY.remove(n.toLowerCase());
		final AiBot b = anyBot(n);
		if ((b == null) || (b.getPlayer() == null))
		{
			return;
		}
		final boolean mine = (b.getPlayer().getClanId() == r.clanId);
		// Loot of the raid goes to the clan warehouse (user 18.11: by need, the leader and officers decide); helpers keep their lot.
		final Map<Integer, Integer> before = r.before.getOrDefault(n, Map.of());
		final List<Integer> loot = new ArrayList<>();
		for (Item i : b.getPlayer().getInventory().getItems())
		{
			if (mine && !before.containsKey(i.getObjectId()) && !gaveAway.contains(n + "#" + i.getObjectId()) && (i.getId() != AiClanCore.ADENA) && !i.isEquipped() && !AiBrain.isShot(i.getId()) && (i.getId() != RES_SCROLL) && ((AiData.getGear(i.getId()) != null) || isEgg(i.getId()) || (i.getTemplate().getReferencePrice() >= 10_000)))
			{
				loot.add(i.getObjectId());
			}
		}
		if (!loot.isEmpty())
		{
			LOOT.put(n.toLowerCase(), loot);
		}
		if ((s != null) && won && mine)
		{
			AiClan.merit(s, n, 10, "рейд на " + r.bossName);
			s.set(RAIDS + n, s.num(RAIDS + n, 0) + 1);
		}
		if (won && !mine)
		{
			b.getPersona().adjust(AiClanCore.leaderName(clan), 8, 6, "вместе убили владыку " + r.bossName);
		}
		b.event("raid", event);
	}

	/**
	 * ADR-0058 (owner quiz 13.12): a member let go by an order goes his own way where he stands - no town, no escape: the fight with
	 * the raid's boss dropped the usual way (AiCombat.dropFight), out of the raid's party; his own life (the hunt, the groups) takes him
	 * again at his next tick, as after a won raid.
	 */
	private static void disperse(Raid r, AiBot b, String why)
	{
		final Player p = b.getPlayer();
		if (p == null)
		{
			return;
		}
		final Npc boss = boss(r.bossId);
		if (!p.isDead() && (boss != null) && (b.getCombat().enemy() == boss))
		{
			b.getCombat().dropFight(why);
		}
		if (p.isInParty() && raidParty(r, p))
		{
			b.getGroup().leave(why, false);
		}
	}

	/** ADR-0058: the party of {@code p} is one of this raid's (its leader is a member, a live helper or the caller). */
	private static boolean raidParty(Raid r, Player p)
	{
		final Party party = p.getParty();
		final Player leader = party == null ? null : party.getLeader();
		if (leader == null)
		{
			return false;
		}
		final String name = leader.getName();
		return r.roles.containsKey(name) || r.live.contains(name) || name.equalsIgnoreCase(r.caller);
	}

	private static boolean isEgg(int itemId)
	{
		for (int e : AiClanCore.EGGS)
		{
			if (e == itemId)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * User 18.11 #2 "the share by lot": every new item of a raid with helpers goes to a participant drawn by lot (bots and live helpers
	 * alike); the holder gives it over - "they always give by the agreement". The winner keeps it, gives it to a clanmate who needs it
	 * more or sells it (his own character - AiClanLife / AiBazaarBot later).
	 */
	private static void share(Raid r, Clan clan)
	{
		r.phase = Phase.SHARE;
		r.phaseAt = System.currentTimeMillis();
		if (!r.helped())
		{
			dbg(r.caller, tag(r) + "phase LOOT -> SHARE: no helpers, no lot - the loot goes to the clan warehouse");
			return; // The clan alone - the clan warehouse (end).
		}
		final List<String> people = new ArrayList<>(r.roles.keySet());
		people.addAll(r.live);
		final List<String> lines = new ArrayList<>();
		for (String n : r.roles.keySet())
		{
			final AiBot b = anyBot(n);
			if ((b == null) || (b.getPlayer() == null))
			{
				continue;
			}
			final Map<Integer, Integer> before = r.before.getOrDefault(n, Map.of());
			for (Item i : b.getPlayer().getInventory().getItems())
			{
				if (before.containsKey(i.getObjectId()) || (i.getId() == AiClanCore.ADENA) || i.isEquipped() || AiBrain.isShot(i.getId()) || (i.getId() == RES_SCROLL) || ((AiData.getGear(i.getId()) == null) && !isEgg(i.getId()) && (i.getTemplate().getReferencePrice() < 10_000)))
				{
					continue;
				}
				final String winner = people.get(RND.nextInt(people.size()));
				lines.add(i.getName() + " - " + winner);
				if (!winner.equalsIgnoreCase(n))
				{
					r.transfers.add(new Transfer(n, winner, i.getObjectId(), i.getName()));
				}
			}
		}
		final AiBot speaker = anyBot(r.partyLeader);
		if ((speaker != null) && !lines.isEmpty())
		{
			final ChatType ch = r.ccDone && (r.squads.size() > 1) ? ChatType.PARTYROOM_ALL : ChatType.PARTY;
			AiSocial.say(speaker.getPlayer(), ch, "Жребий по дропу: " + String.join(", ", lines.subList(0, Math.min(6, lines.size()))) + (lines.size() > 6 ? " и ещё " + (lines.size() - 6) : "") + ".");
			for (String n : r.live)
			{
				final Player p = World.getPlayer(n);
				if (p != null)
				{
					AiSocial.whisper(speaker.getPlayer(), p, "по жребию тебе: " + String.join(", ", r.transfers.stream().filter(t -> t.to().equalsIgnoreCase(n)).map(Transfer::item).toList()) + ". Стой рядом - отдадим.");
				}
			}
		}
		final AiClan.State s = AiClan.state(r.clanId);
		if ((s != null) && !lines.isEmpty())
		{
			s.log("жребий по дропу " + r.bossName + ": " + String.join(", ", lines));
		}
		dbg(r.caller, tag(r) + "phase LOOT -> SHARE: lot among " + people.size() + " for " + lines.size() + " item(s), " + r.transfers.size() + " to hand over" + (lines.isEmpty() ? "" : ": " + String.join(", ", lines)));
	}

	/** A holder of a lot that is not his walks to the winner and gives it (a trade window, AiSocial.giveItem). */
	private static boolean shareTick(AiBot bot, Player me, Raid r)
	{
		for (Transfer t : new ArrayList<>(r.transfers))
		{
			if (!t.from().equalsIgnoreCase(bot.getName()))
			{
				continue;
			}
			final Item item = me.getInventory().getItemByObjectId(t.objectId());
			final AiBot wb = anyBot(t.to());
			final Player winner = wb != null ? wb.getPlayer() : World.getPlayer(t.to());
			if ((item == null) || (winner == null))
			{
				r.transfers.remove(t);
				continue;
			}
			if (me.calculateDistance3D(winner) > 120)
			{
				bot.go(winner.getX(), winner.getY(), winner.getZ(), 80, "отдать " + t.item() + " " + t.to() + " по жребию");
				return true;
			}
			final int got = AiSocial.giveItem(me, winner, item.getId(), item.getCount());
			r.transfers.remove(t);
			if (got > 0)
			{
				bot.event("raid", "отдал" + bot.getPersona().g("", "а") + " " + t.item() + " " + t.to() + " по жребию");
				if ((wb != null) && (winner.getClanId() == r.clanId))
				{
					LOOT.computeIfAbsent(wb.getName().toLowerCase(), k -> new ArrayList<>());
					final Item got2 = winner.getInventory().getItemByItemId(item.getId());
					if (got2 != null)
					{
						LOOT.get(wb.getName().toLowerCase()).add(got2.getObjectId());
					}
				}
			}
			return true;
		}
		return false;
	}

	/**
	 * A raid boss died (AiBotManager.onCreatureDeath): reputation to the killer's clan (user 18.11: any boss - level x 5, x5); the raids
	 * on it go to the loot; a minor epic's drop loses its protection (user 18.11 #2) and the brawl begins.
	 */
	static void onBossDeath(Npc boss, Player killer)
	{
		final Raid killers = raidOfPlayer(killer);
		// The raid's clan gets the reputation even when a helper struck last (user 18.11 #2); on an epic every clan for itself.
		final Clan clan = (killers != null) && (killers.epicId == 0) ? AiClanCore.clan(killers.clanId) : killer == null ? null : killer.getClan();
		final Epic epic = EPICS.get(boss.getId());
		if (epic != null)
		{
			epic.brawlUntil = System.currentTimeMillis() + BRAWL_MS;
			ThreadPool.schedule(() -> unprotect(boss), 400);
			ThreadPool.schedule(() -> unprotect(boss), 3000);
			AiClanCore.announce(boss.getName() + " повержен! Перемирие кончилось - дроп ничей.");
		}
		if (clan != null)
		{
			int rep = boss.getLevel() * 5 * REP_MULT;
			final int[] q = QUEST_BOSSES.get(boss.getId());
			final boolean botClan = AiClan.botLed(clan);
			if ((q != null) && botClan && (clan.getLevel() >= q[2]))
			{
				rep += (q[0] + RND.nextInt((q[1] - q[0]) + 1)) * REP_MULT; // The leader hands in the trophy (quests 508 / 509).
			}
			AiClanCore.addRep(clan, rep);
			final AiClan.State s = AiClan.ensure(clan);
			if (s != null)
			{
				s.log("владыка " + boss.getName() + " (" + boss.getLevel() + ") убит — клану +" + rep + " репутации");
			}
			AiChronicle.note(killer.getName(), "клан " + clan.getName() + " одолел владыку " + boss.getName(), boss instanceof GrandBoss ? 4 : 2);
		}
		for (Raid r : new ArrayList<>(RAIDS_OF.values()))
		{
			if (r.bossId != boss.getId())
			{
				continue;
			}
			if ((r == killers) || (r.epicId > 0) || ((clan != null) && (clan.getId() == r.clanId)))
			{
				dbg(r.caller, tag(r) + "boss dead, last hit " + (killer == null ? "?" : killer.getName()) + " after " + ((System.currentTimeMillis() - r.phaseAt) / 1000) + " s of " + r.phase + ", dead members " + members(r).stream().filter(b -> b.getPlayer().isDead()).count() + " of " + r.roles.size() + "; phase -> LOOT" + (r.epicId > 0 ? " (brawl for the drop)" : ""));
				r.phase = Phase.LOOT;
				r.phaseAt = System.currentTimeMillis();
				r.brawl = r.epicId > 0;
				continue;
			}
			final Strike st = clan == null ? null : STRIKES.get(clan.getId());
			if ((st != null) && (st.targetClanId == r.clanId))
			{
				// User 18.11 #2: the war enemies stole the boss.
				AiClanWar.grievance(AiClan.state(r.clanId), clan.getId(), 15, "клан " + clan.getName() + " украл у нас владыку " + boss.getName());
				AiSocial.shout(killer, AiClanTalk.pick(new String[]
				{
					boss.getName() + " наш! Спасибо, " + AiClanCore.clan(r.clanId).getName() + ", что размяли.",
					"Владыка " + boss.getName() + " - трофей " + clan.getName() + "!"
				}));
				AiChronicle.note(killer.getName(), "клан " + clan.getName() + " украл владыку " + boss.getName() + " у врагов " + AiClanCore.clan(r.clanId).getName(), 3);
				end(r, false, "варовцы " + clan.getName() + " украли владыку");
				continue;
			}
			if (clan != null)
			{
				AiClanWar.grievance(AiClan.state(r.clanId), clan.getId(), 8, "клан " + clan.getName() + " увёл у нас владыку " + boss.getName());
			}
			end(r, false, "владыку убил " + (clan == null ? "кто-то другой" : "клан " + clan.getName()));
		}
	}

	/** The drop of a minor epic without protection (user 18.11 #2): anyone may pick it up at once. */
	private static void unprotect(Npc boss)
	{
		for (Item i : World.getVisibleObjectsInRange(boss, Item.class, 2500))
		{
			if (i.isSpawned() && (i.getDropProtection() != null))
			{
				i.getDropProtection().unprotect();
			}
		}
	}

	/** Raid loot into the clan warehouse at the next warehouse visit (AiClanLife.doWh). */
	static void depositLoot(AiBot bot, Player me, Npc keeper, List<String> done)
	{
		final List<Integer> loot = LOOT.remove(bot.getName().toLowerCase());
		if ((loot == null) || (me.getClan() == null))
		{
			return;
		}
		for (int objectId : loot)
		{
			final Item i = me.getInventory().getItemByObjectId(objectId);
			if ((i != null) && !i.isEquipped() && (AiClanCore.putItem(me, i, i.getCount(), keeper) > 0))
			{
				done.add("сдал" + bot.getPersona().g("", "а") + " добычу рейда в склад клана: " + i.getName());
			}
		}
	}

	// ---------------------------------------------------------------- the bot in a raid

	/** The raid (or a strike) drives the member: preparation, the road, the fight by role, the loot. @return {@code true} while it does */
	static boolean botTick(AiBot bot, Player me)
	{
		if (STRIKER.containsKey(bot.getName().toLowerCase()))
		{
			return strikeTick(bot, me);
		}
		final Raid r = raidOf(bot);
		if (r == null)
		{
			return false;
		}
		if (me.isDead())
		{
			return true; // Waits for a resurrection.
		}
		final Role role = r.roles.getOrDefault(bot.getName(), Role.DD);
		switch (r.phase)
		{
			case GATHER ->
			{
				// ADR-0089 (owner quiz 20.12: "they go at once - quick shopping and to the rally"): the purchases get the first minutes of
				// the gathering only; what is not bought by then is left, the errand dropped.
				final boolean prepTime = AiRaidGather.prepTime(System.currentTimeMillis() - r.phaseAt);
				if (!prepTime)
				{
					AiRevive.prepStop(bot);
				}
				if ((prepTime && prep(bot, me)) || AiClanHall.prepare(bot, me, r.x, r.y, r.z))
				{
					return true;
				}
				// Owner 28.12 (seven members of a raid stood on the one point of the rally): near the rally every member walks to a place of
				// its own round the point; no such place (a wall, no geodata) or no way there - to the point, as before.
				final int[] own = Math.hypot(me.getX() - r.x, me.getY() - r.y) > AiRaidGather.SPOT_FROM ? null : AiMove.ownSpot(r.x, r.y, r.z, AiRaidGather.placeOf(r.roles.keySet(), bot.getName()), AiRaidGather.SPOT_MIN, AiRaidGather.SPOT_MAX, me.getInstanceId());
				int t = own == null ? -1 : AiClanDuty.travel(bot, me, own[0], own[1], own[2], AiMove.OWN_ARRIVE, "место сбора рейда на " + r.bossName);
				if (t < 0)
				{
					t = AiClanDuty.travel(bot, me, r.x, r.y, r.z, 300, "место сбора рейда на " + r.bossName);
				}
				if (t < 0)
				{
					dbg(bot.getName(), tag(r) + "gave up the road to the rally: no way (" + (int) me.calculateDistance2D(new Location(r.x, r.y, r.z)) + " in a straight line, " + ((System.currentTimeMillis() - r.phaseAt) / 1000) + " s into GATHER) - out of the raid");
					AiRaidGather.drop(r, bot.getName(), "нет дороги к месту сбора"); // ADR-0089: out of the count too (it stayed "8 of 9" for 20 min).
					return false;
				}
				return true;
			}
			case BUFF ->
			{
				if (r.playerLed)
				{
					final Player caller = World.getPlayer(r.caller);
					if ((caller != null) && (me.calculateDistance3D(caller) > 400))
					{
						bot.go(caller.getX(), caller.getY(), caller.getZ(), 200, "к " + caller.getName() + " на рейд");
					}
				}
				if (role == Role.BUFFER)
				{
					rebuff(bot, me, r);
				}
				// ADR-0118: the start waits for the healers' mana - they sit meanwhile (standing they never got to it), up at the first blow.
				else if (role == Role.HEALER)
				{
					if (AiRaidReview.rests(me.getCurrentMp(), me.getMaxMp(), me.isInCombat()))
					{
						if (!me.isCastingNow() && !me.isMoving())
						{
							bot.sit();
						}
					}
					else
					{
						bot.stand();
					}
				}
				return true;
			}
			case FIGHT ->
			{
				fight(bot, me, r, role);
				return true;
			}
			case LOOT ->
			{
				if (r.brawl && brawl(bot, me, r))
				{
					return true;
				}
				pickLoot(bot, me, 1200);
				return true;
			}
			case SHARE ->
			{
				shareTick(bot, me, r);
				return true;
			}
		}
		return false;
	}

	/** The drop nearby this bot may take (owner, party or no protection). */
	private static boolean pickLoot(AiBot bot, Player me, int range)
	{
		if (bot.getCombat().isFighting() || me.isProcessingTransaction())
		{
			return false;
		}
		final Item item = World.getFirstVisibleObjectInRange(me, Item.class, range, i -> i.isSpawned() && mayTake(me, i));
		if (item == null)
		{
			return false;
		}
		if (me.calculateDistance2D(item) > 60)
		{
			me.getAI().setIntentionPickUp(item);
		}
		else
		{
			me.doPickupItem(item);
		}
		return true;
	}

	private static boolean mayTake(Player me, Item i)
	{
		if ((i.getDropProtection() == null) || !i.getDropProtection().isProtected())
		{
			return true;
		}
		final Creature owner = i.getDropProtection().getOwner();
		return (owner == me) || ((owner != null) && (owner.getParty() != null) && (owner.getParty() == me.getParty()));
	}

	/**
	 * The brawl for an epic's drop (user 18.11 #2): pick up what lies near; the members of another clan near the drop are fought by the
	 * clans at war with them, by cruel and warlike clans and by the greedy.
	 */
	private static boolean brawl(AiBot bot, Player me, Raid r)
	{
		if (pickLoot(bot, me, 1000))
		{
			return true;
		}
		if (bot.getCombat().isFighting())
		{
			return true;
		}
		final AiClan.State s = AiClan.state(r.clanId);
		final boolean hot = (s != null) && ((s.style == AiClan.Style.CRUEL) || (s.style == AiClan.Style.WAR) || (bot.getPersona().traits().greed() >= 0.6));
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, 800))
		{
			final Raid or = raidOfPlayer(o);
			if (o.isDead() || (or == null) || (or == r) || (or.epicId != r.epicId) || ((o.getAllyId() > 0) && (o.getAllyId() == me.getAllyId())))
			{
				continue;
			}
			final boolean war = AiClanCore.warFoes(me, o); // ADR-0058: an academy pupil on either side is out of the war.
			if (war || hot)
			{
				bot.getCombat().engage(o, "драка за дроп " + r.bossName + ": бьёт " + o.getName());
				return true;
			}
		}
		return false;
	}

	/** While AiCombat fights: the tank takes the boss back at once, the Destroyer's Frenzy / Guts below 30 %. */
	static void inFight(AiBot bot, Player me)
	{
		final Raid r = raidOf(bot);
		if ((r == null) || (r.phase != Phase.FIGHT))
		{
			return;
		}
		final Npc boss = boss(r.bossId);
		if ((boss == null) || boss.isDead())
		{
			return;
		}
		if (retreat(r, boss))
		{
			return;
		}
		final Role role = r.roles.getOrDefault(bot.getName(), Role.DD);
		if (role == Role.TANK)
		{
			tank(bot, me, r, boss);
		}
		else if (AiAgentRaid.stepOut(bot, me, r, boss, role))
		{
			return; // ADR-0095: out of the boss's stun / cancel around him - the shot or the spell goes on from there.
		}
		else if (role == Role.DESTROYER)
		{
			destroyer(bot, me, info(boss));
		}
		if (((role == Role.DD) || (role == Role.DESTROYER)) && !isBishop(me))
		{
			keepTarget(bot, me, r, boss, role); // ADR-0101: the order of the guards and "target held, no hit" while AiCombat fights.
		}
	}

	/**
	 * User 18.11: resurrection scrolls bought before the raid; Core 19.11 (user 19.11): 20-30 of them (the clan chips in for a poor one)
	 * and the shots topped up to 10 000 - AiRevive.prep. @return {@code true} while buying
	 */
	private static boolean prep(AiBot bot, Player me)
	{
		return AiRevive.prep(bot, me, "рейдом");
	}

	private static void fight(AiBot bot, Player me, Raid r, Role role)
	{
		final Npc boss = boss(r.bossId);
		if ((boss == null) || boss.isDead())
		{
			return;
		}
		if (retreat(r, boss))
		{
			return;
		}
		if (me.isSitting())
		{
			bot.stand(); // ADR-0118: a healer rested before the fight.
			return;
		}
		final BossInfo bi = info(boss);
		// Core 27.11f (user quiz 27.11, round 7): every class drinks a mana potion below 20 % MP at a raid boss (the Bishops earlier, heal()).
		if (!isBishop(me) && manaLow(me))
		{
			drinkMana(me);
		}
		if (AiAgentRaid.stepOut(bot, me, r, boss, role))
		{
			return; // ADR-0095 (run 21.12: the healer stood in the stun and the cancel of the boss, 200 round him).
		}
		// Anyone free: resurrect a dead party member (a Bishop by skill, the others by scroll).
		if (resurrect(bot, me, r, role))
		{
			return;
		}
		if ((role == Role.HEALER) || isBishop(me))
		{
			heal(bot, me, r, boss, bi);
			return;
		}
		if ((role == Role.BUFFER) && rebuff(bot, me, r))
		{
			return;
		}
		if (role == Role.DESTROYER)
		{
			destroyer(bot, me, bi);
		}
		if (role == Role.TANK)
		{
			tank(bot, me, r, boss);
			return;
		}
		// User 18.11 #2: war enemies at the raid - the damage dealers fight them off, the tank and the healers keep the boss.
		if (r.epicId == 0)
		{
			final Player enemy = warEnemyNear(me, 900);
			if (enemy != null)
			{
				if (!bot.getCombat().isFighting() || (me.getTarget() != enemy))
				{
					bot.getCombat().engage(enemy, "рейд: отбивается от варовца " + enemy.getName());
				}
				return;
			}
		}
		// Damage after the tank holds it; the boss's healers / nurses first.
		if ((r.tankEngaged == 0) || ((System.currentTimeMillis() - r.tankEngaged) < AiRaidReview.plan(r.clanId, r.bossId).waitMs()))
		{
			if (me.calculateDistance3D(boss) > 900)
			{
				bot.go(boss.getX(), boss.getY(), boss.getZ(), 700, "подходит к " + r.bossName);
			}
			return;
		}
		// Orfen pulls and paralyses whoever hits her from 300-1000 (ai/bosses/Orfen) - the casters stand close.
		if ((boss.getId() == ORFEN) && (me.calculateDistance3D(boss) > 280) && !AiGroup.isTank(me))
		{
			bot.go(boss.getX(), boss.getY(), boss.getZ(), 220, "к Орфен вплотную - издалека она тянет и парализует");
			return;
		}
		final Creature target = raidTarget(bot, me, boss, r, role);
		if (!bot.getCombat().isFighting() || (me.getTarget() != target))
		{
			bot.getCombat().engage(target, "рейд: бьёт " + target.getName());
		}
	}

	/**
	 * ADR-0101: whom this member hits - the commander's named focus (ADR-0095) unless it would petrify him (the raid curse), else the order
	 * of firstTarget.
	 */
	private static Creature raidTarget(AiBot bot, Player me, Npc boss, Raid r, Role role)
	{
		final Creature named = AiAgentRaid.focus(r, boss);
		return (named != null) && !AiRaidGuards.curses(me, named) ? named : firstTarget(bot, me, boss, r, role);
	}

	/**
	 * ADR-0101 (owner quiz 23.12; run 22.12: ~1 600 looks "AI IDLE target Pastu's Shadow" - the raid re-chose a target only when AiCombat
	 * was not fighting): while AiCombat fights the boss or a guard, a damage dealer turns to the target of the order (a guard back alive, a
	 * guard that would petrify him) and, standing with the right target and no hit, starts the fight afresh. A war enemy, an add - left as is.
	 */
	private static void keepTarget(AiBot bot, Player me, Raid r, Npc boss, Role role)
	{
		final Creature enemy = bot.getCombat().enemy();
		if ((enemy == null) || ((enemy != boss) && !((enemy instanceof Monster m) && (m.getLeader() == boss))))
		{
			return;
		}
		final Creature target = r.epicId == 0 ? raidTarget(bot, me, boss, r, role) : enemy; // An epic keeps its own targets (firstTarget between fights).
		final long now = System.currentTimeMillis();
		if (target != enemy)
		{
			final boolean cursed = AiRaidGuards.curses(me, enemy);
			if (AiRaidGuards.turn(bot.getName(), enemy == boss, cursed, now))
			{
				dbg(bot.getName(), tag(r) + "turns from " + enemy.getName() + " to " + target.getName() + (cursed ? " (the raid curse: 9+ levels below)" : ""));
				bot.getCombat().engage(target, "рейд: бьёт " + target.getName());
			}
			return;
		}
		if (AiRaidGuards.stuck(bot.getName(), me, now))
		{
			dbg(bot.getName(), tag(r) + "stood with " + target.getName() + " and no hit for " + (AiRaidGuards.STUCK_MS / 1000) + " s - the fight afresh");
			bot.getCombat().abandon("рейд: стоит с целью без удара");
			bot.getCombat().engage(target, "рейд: снова бьёт " + target.getName());
		}
	}

	/**
	 * ADR-0101 (owner quiz 23.12: "when the guards respawn, turn from the boss to them at once"): the respawn pulse of AiRaidGuards saw a
	 * guard of the boss back alive - every damage dealer hitting the boss itself turns to the order now (not at the end of its fight).
	 */
	static void guardsUp(Raid r, Npc boss)
	{
		if ((r.phase != Phase.FIGHT) || (r.epicId != 0) || AiRaidReview.plan(r.clanId, r.bossId).bossFirst())
		{
			return;
		}
		for (Map.Entry<String, Role> e : r.roles.entrySet())
		{
			if ((e.getValue() != Role.DD) && (e.getValue() != Role.DESTROYER))
			{
				continue;
			}
			final AiBot b = anyBot(e.getKey());
			final Player p = b == null ? null : b.getPlayer();
			if ((p == null) || p.isDead() || isBishop(p) || (b.getCombat().enemy() != boss))
			{
				continue;
			}
			final Creature t = raidTarget(b, p, boss, r, e.getValue());
			if ((t != boss) && AiRaidGuards.turn(b.getName(), true, false, System.currentTimeMillis()))
			{
				dbg(b.getName(), tag(r) + "a guard is back: turns from " + r.bossName + " to " + t.getName());
				b.getCombat().engage(t, "рейд: свита вернулась - бьёт " + t.getName());
			}
		}
	}

	private static Player warEnemyNear(Player me, int range)
	{
		final Clan mine = me.getClan();
		if (mine == null)
		{
			return null;
		}
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if (!o.isDead() && AiClanCore.warFoes(me, o) && !truce(me, o) && (me.calculateDistance3D(o) < bd)) // ADR-0058: an academy pupil is out of the war.
			{
				bd = me.calculateDistance3D(o);
				best = o;
			}
		}
		return best;
	}

	/**
	 * Nurses / healers of the boss first (Queen Ant's Nurse Ants - two DDs on them all the time, Orfen's Riba Iren, Core's Susceptors),
	 * minions on the healers next, the boss.
	 */
	/**
	 * ADR-0144 (the raid lab, first run 27.12: "they spread over the guards, nobody heals, nobody resurrects"): whom a member of a lab
	 * squad fights - the order of firstTarget without a clan's raid. The tank holds the boss; a healer or a buffer fights "at" the boss
	 * (the fight decision of AiCombat then heals, buffs and resurrects); the damage takes the boss's guards first - one that is on a
	 * mystic of its party before the rest (the owner 27.12), then the order of AiRaidGuards.pick - and the boss after them. No epic's
	 * rules: the lab copies no epic.
	 */
	static Creature labTarget(Player me, Npc boss)
	{
		if (AiGroup.isTank(me) || AiGroup.isSupport(me))
		{
			return boss;
		}
		final Set<Monster> guards = new LinkedHashSet<>(AiRaidGuards.minions(boss));
		for (Monster m : World.getVisibleObjectsInRange(boss, Monster.class, 1500))
		{
			if (!m.isDead() && (m != boss) && (m.getLeader() == boss))
			{
				guards.add(m);
			}
		}
		final Set<Monster> onBack = new LinkedHashSet<>();
		for (Monster m : guards)
		{
			if ((AiBot.victimOf(m) instanceof Player v) && AiGroup.isMystic(v) && me.isInParty() && (v.getParty() == me.getParty()))
			{
				onBack.add(m);
			}
		}
		final Monster guard = AiRaidGuards.pick(me, onBack.isEmpty() ? guards : onBack);
		return guard != null ? guard : boss;
	}

	private static Creature firstTarget(AiBot bot, Player me, Npc boss, Raid r, Role role)
	{
		if (boss.getId() == QUEEN_ANT)
		{
			final long duty = r.roles.entrySet().stream().filter(e -> (e.getValue() == Role.DD) && NURSE_DUTY.containsKey(e.getKey().toLowerCase())).count();
			if ((role == Role.DD) && !NURSE_DUTY.containsKey(bot.getName().toLowerCase()) && (duty < 2))
			{
				NURSE_DUTY.put(bot.getName().toLowerCase(), System.currentTimeMillis());
			}
			if (!NURSE_DUTY.containsKey(bot.getName().toLowerCase()))
			{
				return boss; // The nurses are the duty of two.
			}
		}
		for (Monster m : World.getVisibleObjectsInRange(boss, Monster.class, 1500))
		{
			if (!m.isDead() && KILL_FIRST.contains(m.getId()))
			{
				return m;
			}
		}
		// ADR-0090 (run 20.12: every squad hit the boss while its guards killed the mages and the healers in 40 seconds): the damage dealers
		// take the boss's own guards first; the tank holds the boss. Not on an epic (its own rules above).
		// ADR-0101 (owner quiz 23.12): the guards' healers first, then the most dangerous by damage (a mage or a guard), lower HP among equals;
		// a guard 9+ levels below this member is not his (the raid curse) - AiRaidGuards. The boss's minion list and the guards round it.
		if ((r.epicId == 0) && (role != Role.TANK) && (role != Role.HEALER) && (role != Role.BUFFER) && !AiRaidReview.plan(r.clanId, r.bossId).bossFirst())
		{
			AiRaidGuards.watch(r, boss);
			final Set<Monster> guards = new LinkedHashSet<>(AiRaidGuards.minions(boss));
			for (Monster m : World.getVisibleObjectsInRange(boss, Monster.class, 1500))
			{
				if (!m.isDead() && (m != boss) && (m.getLeader() == boss))
				{
					guards.add(m);
				}
			}
			final Monster guard = AiRaidGuards.pick(me, guards);
			if (guard != null)
			{
				return guard;
			}
		}
		if (boss.getId() == CORE)
		{
			for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, 900))
			{
				final Creature t = AiBot.victimOf(m); // ADR-0118: getTarget() of a melee monster is empty.
				if (!m.isDead() && (m != boss) && (t != null) && (r.roles.get(t.getName()) == Role.HEALER))
				{
					return m; // A Death Knight on our healer.
				}
			}
		}
		return boss;
	}

	/** ADR-0091: a look at the fight for the review; enough dead - the raid leaves instead of dying to the last. @return the raid has ended */
	private static boolean retreat(Raid r, Npc boss)
	{
		final String why = AiRaidReview.look(r, boss);
		return (why != null) && end(r, false, why);
	}

	/**
	 * ADR-0091 (run 21.12: a tank hit the boss only, two guards killed 8 of 9 in a minute): a guard of the boss on a healer, a buffer or a
	 * damage dealer - an aggression skill on it. The second tank of a squad does it first, the first one when the boss is on him.
	 * @return {@code true} if a skill was used
	 */
	private static boolean holdGuards(AiBot bot, Player me, Raid r, Npc boss)
	{
		if (r.epicId > 0)
		{
			return false;
		}
		for (Monster m : World.getVisibleObjectsInRange(boss, Monster.class, 1500))
		{
			final Creature victim = AiRaidReview.guard(m, boss) ? AiBot.victimOf(m) : null;
			if ((victim != null) && victim.isPlayer() && (r.roles.get(victim.getName()) != Role.TANK) && (m.calculateDistance3D(me) < 900) && taunt(bot, me, m))
			{
				return true;
			}
		}
		return false;
	}

	/** The first aggression skill that is ready, on this target. */
	private static boolean taunt(AiBot bot, Player me, Creature target)
	{
		for (Skill s : me.getAllSkills())
		{
			if (s.isActive() && !me.isSkillDisabled(s) && (s.hasEffectType(EffectType.AGGRESSION) || s.hasEffectType(EffectType.HATE)) && (s.getMpConsume() <= me.getCurrentMp()))
			{
				bot.getCombat().castBuff(me, target, s);
				return true;
			}
		}
		return false;
	}

	/** ADR-0091: another tank of this squad stands before this one - the guards are its duty. */
	private static boolean secondTank(AiBot bot, Raid r)
	{
		for (Map.Entry<String, Role> e : r.roles.entrySet())
		{
			if (e.getValue() == Role.TANK)
			{
				final AiBot b = anyBot(e.getKey());
				if ((b != null) && (b.getPlayer() != null) && !b.getPlayer().isDead())
				{
					return b != bot;
				}
			}
		}
		return false;
	}

	/** The tank pulls and holds; the moment the boss turns to someone else - an aggression skill on it (user 18.11). */
	private static void tank(AiBot bot, Player me, Raid r, Npc boss)
	{
		if ((r.tankEngaged != 0) && secondTank(bot, r) && holdGuards(bot, me, r, boss))
		{
			return;
		}
		if (r.tankEngaged == 0)
		{
			r.tankEngaged = System.currentTimeMillis();
		}
		if ((boss.getId() == ORFEN) && (boss.calculateDistance2D(ORFEN_NEST) < 600) && (me.calculateDistance3D(boss) > 1500))
		{
			AiClanDuty.travel(bot, me, boss.getX(), boss.getY(), boss.getZ(), 200, "за Орфен в её гнездо");
			return;
		}
		if (!bot.getCombat().isFighting())
		{
			bot.getCombat().engage(boss, "танкует владыку " + r.bossName);
		}
		if (!r.udOpened && (me.calculateDistance3D(boss) <= 250) && AiRaidGather.udOpening(AiRaidGuards.hasGuards(r.bossId), me.getLevel() - r.bossLevel))
		{
			// ADR-1007 (owner 30.12: "a boss with guards well below the tank - start through Ultimate Defense + the aggression skill"): once,
			// at the boss (the skill holds the tank in place), then the taunt.
			r.udOpened = true;
			final Skill ud = me.getKnownSkill(ULTIMATE_DEFENSE);
			if ((ud != null) && !me.isSkillDisabled(ud) && !me.isAffectedBySkill(ULTIMATE_DEFENSE))
			{
				bot.getCombat().castBuff(me, me, ud);
				dbg(r.caller, tag(r) + "the tank " + me.getName() + " opens with Ultimate Defense (guards, " + (me.getLevel() - r.bossLevel) + " levels above the boss)");
				return;
			}
		}
		final Creature bossTarget = AiBot.victimOf(boss); // ADR-0118 (run 25.12: the boss off the tank in 7 fights of 9): getTarget() of a melee boss is empty.
		if ((bossTarget != null) && (bossTarget != me) && bossTarget.isPlayer() && (r.roles.get(bossTarget.getName()) != Role.TANK) && taunt(bot, me, boss))
		{
			return;
		}
		holdGuards(bot, me, r, boss);
	}

	/** Frenzy / Guts / Zealot below the thresholds (user 18.11: the Destroyer works low) - not on a boss that reflects damage. */
	private static void destroyer(AiBot bot, Player me, BossInfo bi)
	{
		if ((me.getCurrentHpPercent() > 30) || bi.reflect())
		{
			return;
		}
		// Core 26.11c (user quiz 26.11): Frenzy first, Guts only while Frenzy is on cooldown (one effect slot), then Zealot.
		final Skill s = AiLimits.limitSkill(me, true);
		if (s != null)
		{
			bot.getCombat().castBuff(me, me, s);
		}
	}

	/** User 18.11 "rebuff": a buffer renews what a member lost (the boss's Cancel, a resurrection) - one buff a tick, the tank first. */
	private static boolean rebuff(AiBot bot, Player me, Raid r)
	{
		if (me.isCastingNow() || (me.getCurrentMp() < (me.getMaxMp() * 0.2)))
		{
			return false;
		}
		final Squad q = r.squadOf(bot.getName());
		if (q == null)
		{
			return false;
		}
		final List<Map.Entry<String, Role>> order = new ArrayList<>(q.roles.entrySet());
		order.sort(Comparator.comparingInt(e -> e.getValue() == Role.TANK ? 0 : e.getValue() == Role.HEALER ? 1 : 2));
		for (Map.Entry<String, Role> e : order)
		{
			final AiBot m = anyBot(e.getKey());
			final Player p = m == null ? null : m.getPlayer();
			if ((p == null) || p.isDead() || (p.calculateDistance3D(me) > 700) || ((r.phase == Phase.FIGHT) && !AiAgentRaid.mayRebuff(r, boss(r.bossId), e.getValue())))
			{
				continue;
			}
			final AiBuffs.SetPlan plan = AiBuffs.plan(me, p, true, true, false, false, false);
			for (Skill s : plan.skills())
			{
				if (!me.isSkillDisabled(s) && (s.getMpConsume() <= me.getCurrentMp()) && AiBuffs.hasReagents(me, s))
				{
					bot.getCombat().castBuff(me, AiBuffs.castOnSelf(s) ? me : p, s);
					return true;
				}
			}
		}
		return false;
	}

	/** Healers: debuffs off the tank and the others first when the boss casts them, then the lowest member; mana potions. */
	private static void heal(AiBot bot, Player me, Raid r, Npc boss, BossInfo bi)
	{
		if ((me.getCurrentMp() < (me.getMaxMp() * (bi.mpDrain() ? 0.45 : 0.3))) && isBishop(me))
		{
			drinkMana(me);
		}
		final boolean onMe = AiBot.victimOf(boss) == me; // ADR-0118: getTarget() of a melee boss is empty.
		final boolean meFirst = onMe && (me.getCurrentHpPercent() < 85); // Whole, though hit - the mana goes to the others.
		Player worst = meFirst ? me : null;
		double worstPct = meFirst ? me.getCurrentHpPercent() : 101;
		final List<Player> party = new ArrayList<>();
		for (AiBot m : members(r))
		{
			party.add(m.getPlayer());
		}
		for (String n : r.live)
		{
			final Player p = World.getPlayer(n);
			if (p != null)
			{
				party.add(p);
			}
		}
		if (!meFirst)
		{
			for (Player p : party)
			{
				if (p.isDead() || (p.calculateDistance3D(me) > 900))
				{
					continue;
				}
				final double pct = p.getCurrentHpPercent();
				final Role pr = r.roles.get(p.getName());
				// ADR-0095: the tank earlier (he holds the boss off the others), the line of the tactic for the rest.
				final double line = (pr == Role.DESTROYER) && !bi.reflect() ? 25 : pr == Role.TANK ? 85 : AiAgentRaid.healLine(r, boss, 75);
				if ((pct < line) && (pct < worstPct))
				{
					worstPct = pct;
					worst = p;
				}
			}
		}
		final int keep = bi.aoe() ? 700 : 500;
		if (onMe && (me.calculateDistance3D(boss) < 400))
		{
			final double a = Math.atan2(me.getY() - boss.getY(), me.getX() - boss.getX());
			bot.go(me.getX() + (int) (Math.cos(a) * 350), me.getY() + (int) (Math.sin(a) * 350), me.getZ(), 50, "отходит от владыки");
		}
		if ((worst == null) || (worstPct > 50))
		{
			if (cleanse(bot, me, r, party, bi))
			{
				return;
			}
		}
		if (worst == null)
		{
			// Core 07.12b (user quiz 07.12): nobody to heal - an Elder / Oracle fills the MP of the raid's healer, then the nukers (Recharge,
			// AiMana.rechargeTarget; the core walks into the cast range).
			if (bot.getCombat().recharge(me, party, true))
			{
				return;
			}
			if (me.calculateDistance3D(boss) < keep)
			{
				if (bi.aoe())
				{
					final double a = Math.atan2(me.getY() - boss.getY(), me.getX() - boss.getX());
					bot.go(me.getX() + (int) (Math.cos(a) * 250), me.getY() + (int) (Math.sin(a) * 250), me.getZ(), 50, "отходит от ауры владыки");
				}
				return;
			}
			if (me.calculateDistance3D(boss) > 850)
			{
				bot.go(boss.getX(), boss.getY(), boss.getZ(), keep + 150, "держится за отрядом");
			}
			return;
		}
		Skill best = null;
		for (Skill s : me.getAllSkills())
		{
			if (s.isActive() && !me.isSkillDisabled(s) && s.hasEffectType(EffectType.HEAL) && ((s.getTargetType() == TargetType.ONE) || (s.getTargetType() == TargetType.SELF && (worst == me)) || (s.getTargetType() == TargetType.PARTY)) && (s.getMpConsume() <= me.getCurrentMp()) && ((best == null) || (s.getMpConsume() > best.getMpConsume())))
			{
				best = s;
			}
		}
		if (best != null)
		{
			bot.getCombat().castBuff(me, best.getTargetType() == TargetType.SELF ? me : worst, best);
		}
	}

	/** Purify / Cleanse / Cure on a member under the boss's sleep, hold, paralysis, stun, poison or bleed (the tank first). */
	private static boolean cleanse(AiBot bot, Player me, Raid r, List<Player> party, BossInfo bi)
	{
		if (!bi.disable() && !bi.poison())
		{
			return false;
		}
		party.sort(Comparator.comparingInt(p -> r.roles.get(p.getName()) == Role.TANK ? 0 : 1));
		for (Player p : party)
		{
			if (p.isDead() || (p.calculateDistance3D(me) > 800))
			{
				continue;
			}
			for (BuffInfo d : p.getEffectList().getDebuffs())
			{
				final String what = d.getSkill().getAbnormalType().name();
				final boolean poison = what.contains("POISON") || what.contains("BLEED");
				for (Skill s : me.getAllSkills())
				{
					final String n = s.getName();
					if (!s.isActive() || me.isSkillDisabled(s) || (s.getMpConsume() > me.getCurrentMp()))
					{
						continue;
					}
					final boolean fits = poison ? (n.startsWith("Cure Poison") && what.contains("POISON")) || (n.startsWith("Cure Bleeding") && what.contains("BLEED")) || n.equals("Cleanse") : n.equals("Purify") || n.equals("Cleanse");
					if (fits)
					{
						bot.getCombat().castBuff(me, p, s);
						return true;
					}
				}
			}
		}
		return false;
	}

	/** A dead member: a healer's Resurrection, else anyone's Scroll of Resurrection. @return {@code true} if acted */
	private static boolean resurrect(AiBot bot, Player me, Raid r, Role role)
	{
		if ((role == Role.TANK) || me.isCastingNow())
		{
			return false;
		}
		final List<Player> dead = new ArrayList<>();
		for (AiBot m : members(r))
		{
			dead.add(m.getPlayer());
		}
		for (String n : r.live)
		{
			final Player p = World.getPlayer(n);
			if (p != null)
			{
				dead.add(p);
			}
		}
		for (Player p : dead)
		{
			if (!p.isDead() || (p == me) || (p.calculateDistance3D(me) > 800) || p.isReviveRequested())
			{
				continue;
			}
			for (Skill s : me.getAllSkills())
			{
				if (s.isActive() && !me.isSkillDisabled(s) && s.hasEffectType(EffectType.RESURRECTION) && (s.getMpConsume() <= me.getCurrentMp()))
				{
					bot.getCombat().castBuff(me, p, s);
					return true;
				}
			}
			if (role == Role.HEALER)
			{
				continue; // A healer without the skill keeps healing.
			}
			final Item scroll = me.getInventory().getItemByItemId(RES_SCROLL);
			if ((scroll != null) && AiAct.canUseItems(me))
			{
				final IItemHandler h = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
				if (h != null)
				{
					me.setTarget(p);
					h.onItemUse(me, scroll, false);
					return true;
				}
			}
		}
		return false;
	}

	/** Core 27.11f: the last mana potion of a player (object id -> time) - one per {@value #MANA_GAP_MS} ms (the potion's reuse is 0.5 s). */
	private static final Map<Integer, Long> MANA_AT = new ConcurrentHashMap<>();
	private static final long MANA_GAP_MS = 600;

	/**
	 * A mana potion (user 18.11: only on raids and in sieges, never on hunts). Core 27.11f (user quiz 27.11, round 7: "two mages fighting
	 * with their fists for half an hour"): any class, also in a fight with players (AiCombat); one potion at a time, at most every
	 * {@value #MANA_GAP_MS} ms - the callers drink while MP is below their mark ({@link #manaLow}), so the bot keeps just above it.
	 */
	static boolean drinkMana(Player me)
	{
		if ((me == null) || me.isDead() || !AiAct.canUseItems(me))
		{
			return false; // Owner report 11.12: no potion while stunned / asleep / paralyzed - like a player.
		}
		if (AiDungeonLab.noMana(me.getName()))
		{
			return false; // ADR-0144 (owner 27.12): the lab's switch "no mana potions" for a squad - only its test bots.
		}
		final Item potion = me.getInventory().getItemByItemId(AiBrain.MANA_POTION);
		if ((potion == null) || (potion.getCount() <= 0) || (potion.getEtcItem() == null))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Long last = MANA_AT.get(me.getObjectId());
		if ((last != null) && ((now - last) < MANA_GAP_MS))
		{
			return false;
		}
		final IItemHandler h = ItemHandler.getInstance().getHandler(potion.getEtcItem());
		if (h == null)
		{
			return false;
		}
		MANA_AT.put(me.getObjectId(), now);
		final boolean ok = h.onItemUse(me, potion, false);
		final AiBot bot = AiBotManager.getInstance().getBot(me.getName());
		if (ok && (bot != null) && AiDebugLog.on())
		{
			AiDebugLog.log(bot.getName(), "COMBAT", "mana potion (MP " + (int) me.getCurrentMp() + "/" + me.getMaxMp() + ", left " + Math.max(0, potion.getCount() - 1) + ")");
		}
		return ok;
	}

	/** Core 27.11f (user quiz 27.11, round 7): MP below {@value AiBrain#MANA_DRINK_PCT} % - the mark of a mana potion in PvP, sieges and raids. */
	static boolean manaLow(Player me)
	{
		return (me != null) && (me.getMaxMp() > 0) && ((me.getCurrentMp() * 100) < (me.getMaxMp() * (double) AiBrain.MANA_DRINK_PCT));
	}

	// ---------------------------------------------------------------- the boss's traits (user 18.11 #2: tactics by the datapack)

	/** The boss's skills read once (names of the Interlude raid skills: Cancel, Reflect, Shield, HP Drain, Sleep, Hold, Aura Burn...). */
	static BossInfo info(Npc boss)
	{
		return INFO.computeIfAbsent(boss.getId(), id ->
		{
			boolean cancel = false;
			boolean reflect = false;
			boolean shield = false;
			boolean drain = false;
			boolean mp = false;
			boolean disable = false;
			boolean poison = false;
			boolean aoe = false;
			boolean burst = false;
			for (Skill s : boss.getTemplate().getSkills().values())
			{
				final String n = s.getName() == null ? "" : s.getName();
				cancel |= n.contains("Cancel");
				reflect |= n.contains("Reflect");
				shield |= n.equals("BOSS Shield");
				drain |= n.contains("HP Drain") || n.contains("Vampiric");
				mp |= n.contains("Decrease MP") || n.contains("Mana Burn");
				disable |= n.equals("Sleep") || n.equals("Hold") || n.equals("Paralysis") || n.equals("Shock") || n.contains("Silence");
				poison |= n.equals("Poison") || n.equals("Bleed");
				aoe |= n.contains("Aura Burn") || n.contains("Twister") || n.contains("Spinning Slash");
				burst |= n.contains("Mortal Blow") || n.contains("BOSS Strike");
			}
			if ((id == ORFEN) || (id == ZAKEN))
			{
				disable = true;
			}
			return new BossInfo(cancel, reflect, shield, drain, mp, disable, poison, aoe, burst);
		});
	}

	/** The chief's words before the fight: the boss's own tactic, else what its skills ask for. */
	private static String tacticNote(Npc boss)
	{
		final String fixed = TACTICS.get(boss.getId());
		if (fixed != null)
		{
			return fixed;
		}
		final BossInfo bi = info(boss);
		final List<String> parts = new ArrayList<>();
		if (bi.cancel())
		{
			parts.add("снимает бафы - перебафываем");
		}
		if (bi.reflect())
		{
			parts.add("отражает урон - Дестрам без Френзи");
		}
		if (bi.shield())
		{
			parts.add("крепкая защита - вся надежда на магов");
		}
		if (bi.disable())
		{
			parts.add("контроль - хилы снимают");
		}
		if (bi.poison())
		{
			parts.add("яд и кровь - лечим");
		}
		if (bi.aoe())
		{
			parts.add("бьёт по площади - дальние врозь");
		}
		if (bi.drain() || bi.mpDrain())
		{
			parts.add("сосёт HP / ману - бьём без пауз, зелья раньше");
		}
		return parts.isEmpty() ? "Держимся за танком." : "Тактика: " + String.join(", ", parts) + ".";
	}

	/** For the board: raids now (the admin page). */
	static List<String> raidsText()
	{
		final List<String> list = new ArrayList<>();
		for (Raid r : RAIDS_OF.values())
		{
			final Clan c = AiClanCore.clan(r.clanId);
			list.add((c == null ? "?" : c.getName()) + ": " + r.bossName + " (" + r.bossLevel + ") - " + r.phase + ", пачек " + r.squads.size() + ", людей " + r.roles.size() + (r.live.isEmpty() ? "" : " + живых " + r.live.size()) + (r.helped() ? ", с помощниками" : "") + (r.epicId > 0 ? ", эпик" : ""));
		}
		list.addAll(sideText());
		return list;
	}

	/** For the board: the strikes of war enemies and the epics of all clans now (ADR-0058: the raids themselves are rows with buttons, raids()). */
	static List<String> sideText()
	{
		final List<String> list = new ArrayList<>();
		for (Strike st : STRIKES.values())
		{
			final Clan c = AiClanCore.clan(st.clanId);
			final Clan t = AiClanCore.clan(st.targetClanId);
			list.add("вылазка " + (c == null ? "?" : c.getName()) + " на рейд " + (t == null ? "?" : t.getName()) + ": " + st.tactic.words + " (" + st.members.size() + ")");
		}
		for (Epic e : EPICS.values())
		{
			list.add("эпик " + e.bossName + ": кланов " + e.clans.size() + (e.brawlUntil > 0 ? ", драка за дроп" : e.fighting ? ", бой" : ", сбор в " + new java.text.SimpleDateFormat("HH:mm").format(new java.util.Date(e.startAt))));
		}
		return list;
	}
}
