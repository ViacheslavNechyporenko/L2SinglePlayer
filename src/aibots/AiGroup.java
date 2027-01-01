/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Phase 2 (user 06.11): from level {@value #MIN_LEVEL} bots group up by themselves. Decision file - getters of the core and body
 * methods of the module only (party changes go through {@link AiSocial}, travel through {@link AiErrand}).
 * <ul>
 * <li><b>When</b> - solo first. A bot asks for a party when solo goes badly: {@value #FAILS_TO_ASK} deaths and/or escapes within
 * 30 minutes, or kills too slow (median of the last solo kills over {@value #SLOW_KILL_MS} ms), or now and then just because
 * (sociability). Buffers and healers of {@value #SUPPORT_LFG_LEVEL}+ cannot hunt alone any more and always look for one.</li>
 * <li><b>Who</b> - level band ±{@value #BAND} for fighters, ±{@value #BAND_MYSTIC} when a mage / buffer / healer is involved (a
 * nuker hurts mobs 9 levels above him, a buffer buffs and heals from the spot); never two of the same profession; up to
 * {@value #MAX_MEMBERS} in a party. The party XP of this server is full within 9 levels.</li>
 * <li><b>Answer</b> - a free bot (hunting, no player's command, no trip) answers a post by character: sociability, its own
 * troubles, relation with the asker; a quest in progress or a party just left make it less willing. A refusal is remembered for
 * {@value #DECLINE_MS} ms - no asking in circles.</li>
 * <li><b>Hunt</b> - the best damage dealer leads (a buffer who asked hands the lead over) and hunts with his own zone logic, the
 * mob level window widened for the party; the others assist him (AiGoals ASSIST); buffers and healers do not melee, they heal
 * and buff (AiCombat). Far members travel to the leader by the journey planner; a leader in town (restock, revive) is waited for
 * {@value #WAIT_LEADER_MS} ms.</li>
 * <li><b>Contract</b> - a bot stays 60-90 minutes, then weighs its benefit: party XP per hour against its solo XP per hour before
 * the party, deaths in the party, its own affairs (no supplies, a quest waiting). Good -> stays 30-60 minutes more (3 hours at
 * most); so-so -> asks for something to stay: adena (haggled, 3 rounds), supplies, buffs or help with its quest (the party goes
 * to its quest for half an hour); bad -> leaves. Cooldowns after a party keep it from looping.</li>
 * <li><b>Core 17.11 (user quiz)</b> - the party XP counts only the minutes the bot really hunts with the party (alive, a member
 * within {@value #PRESENT_RANGE} fighting): running to the spot or back after a death is not "no exp". A member that gets no exp
 * asks {@value #PAY_KILLS} x the adena of one monster of the zone for every next hour; the bots pay it in equal shares when they
 * need him (the only healer / buffer / tank, or one of 3 damage dealers or fewer - 30%+ slower without him), else they let him go.
 * A live player in the party is asked softly for half (paid by a trade); no payment - the bot stays 30 min more for free, then
 * asks again and goes. Roles: a party lacking a healer / buffer / tank asks for it and gets it first; a healer or a buffer the
 * party lacks is never turned away (room up to {@value #MAX_WITH_SUPPORT}); without a healer the leader avoids aggressive zones.
 * A live player passing a hunting bot of his level is sometimes invited (50%, once in a while).</li>
 * <li><b>ADR-0087 (owner quiz 19.12, round 5: "from 12 always, fives below 20")</b> - from level {@value #MIN_LEVEL} a free bot looks
 * for a party at once and answers the posts of the others, at every level - not only when solo goes badly ({@link #wish}). A party
 * with a member below {@value #YOUNG_BELOW} is a young one: any professions, {@value #YOUNG_MEMBERS} at most, no roles asked for
 * ({@link #young}, {@link #capOf}). From {@value #YOUNG_BELOW} the rules above. The contract, the cooldowns and "the profession quest
 * comes before the party" stay as they were.</li>
 * </ul>
 */
final class AiGroup
{
	/** ADR-0087 (owner quiz 19.12, round 5): was 20 - "the bots must strive to group up as early as possible, from about 12". */
	static final int MIN_LEVEL = 12;
	/** ADR-0087: a party with a member below this level is a young one - any professions, {@link #YOUNG_MEMBERS} at most. */
	static final int YOUNG_BELOW = 20;
	static final int YOUNG_MEMBERS = 5;
	/** ADR-0087: why a bot that does fine alone still looks for a party (the post, the panel). */
	static final String TOGETHER = "вместе быстрее";
	static final int BAND = 5;
	static final int BAND_MYSTIC = 9;
	/** Core 03.12 (user quiz 03.12): parties up to the full 9 (was 5). */
	static final int MAX_MEMBERS = 9;
	static final int SUPPORT_LFG_LEVEL = 45;
	static final long FAIL_WINDOW_MS = 1_800_000;
	static final int FAILS_TO_ASK = 2;
	static final long SLOW_KILL_MS = 35_000;
	static final int KILL_SAMPLES = 6;
	static final long POST_TTL_MS = 600_000;
	static final long POST_GAP_MS = 1_200_000;
	static final long AFTER_PARTY_MS = 900_000;
	static final long DECLINE_MS = 600_000;
	static final long CONTRACT_MIN_MS = 3_600_000;
	static final long CONTRACT_MAX_TOTAL_MS = 10_800_000;
	static final long WAIT_LEADER_MS = 300_000;
	// Core 07.11: 10 min of walking to a party was more than the party lasted. Core 08.11 (run 07.11-08.11: 944 "далеко (~6-11 мин)"
	// refusals, 69 left "too long chasing" after 4 min; a working party gave 3-5x the solo exp): 5 min to join, 7 min to arrive.
	static final long CHASE_MAX_MS = 420_000;
	static final int NEAR_LEADER = 2500;
	/** Core 07.11 (user: "they are in a party but not together"; 109 left "could not reach the group"): only bots within 3 minutes join. */
	static final int JOIN_ETA_MAX_S = 300;
	/** ADR-0114: a Shillien Elder without a party goes farther (below {@link #CHASE_MAX_MS}). */
	static final int JOIN_ETA_LONE_S = 400;
	static final long SLOW_GAP_MS = 15_000;
	static final long QUEST_HELP_MS = 2_100_000;
	/** ADR-0130: longer than a pack waits for the one it called (AiQuestMates.EXPECT_MS). */
	static final long QUEST_CALL_MS = 150_000;
	/** ADR-0114: a leader calls the missing one again this soon. */
	static final long NEED_GAP_MS = 120_000;
	static final long RANDOM_URGE_GAP_MS = 1_200_000;
	/** Core 17.11 (user quiz): "no exp" - below this % of a level per hour over the minutes the bot hunted with the party. */
	static final double NO_EXP_PCT = 0.3;
	/** Core 17.11 (user): one more hour of a member without exp costs this many monsters' adena of the party's zone. */
	static final int PAY_KILLS = 30;
	/** Core 17.11 (user quiz): a live player is asked for half, softly; he pays by a trade within the wait or the bot stays free a while. */
	static final double HUMAN_PAY_SHARE = 0.5;
	static final long HUMAN_PAY_WAIT_MS = 5 * 60_000L;
	static final long HUMAN_FREE_MS = 30 * 60_000L;
	static final long PAID_HOUR_MS = 3_600_000L;
	/** Core 17.11: a member within this range in combat - the minute is a hunting minute of the party. */
	static final int PRESENT_RANGE = 1500;
	/** Core 17.11 (user quiz): a healer / buffer the party lacks still gets in when the party has up to this many. */
	static final int MAX_WITH_SUPPORT = 9;
	/** Core 17.11 (user quiz): a live player passing a hunting bot - the chance of an invitation, the gaps per bot and per player. */
	static final double INVITE_HUMAN_CHANCE = 0.5;
	static final long INVITE_HUMAN_BOT_GAP_MS = 30 * 60_000L;
	static final long INVITE_HUMAN_ANY_GAP_MS = 5 * 60_000L;
	static final int INVITE_HUMAN_RANGE = 600;
	private static final Map<String, Long> HUMAN_INVITED_AT = new ConcurrentHashMap<>();
	private static final java.util.regex.Pattern ADENA_GIFT = java.util.regex.Pattern.compile("(\\d+) Adena");

	// ---------------------------------------------------------------- roles (class ids of Interlude)

	private static final Set<Integer> BUFFERS = Set.of(15, 17, 29, 30, 42, 43, 50, 51, 52, 98, 105, 112, 115, 116);
	private static final Set<Integer> HEALERS = Set.of(15, 16, 29, 30, 42, 43, 97, 105, 112);
	/** Core 17.11: the knights - Knight, Paladin, Dark Avenger, Elven / Temple Knight, Palus / Shillien Knight and their third classes. */
	private static final Set<Integer> TANKS = Set.of(4, 5, 6, 19, 20, 32, 33, 90, 91, 99, 106);

	static boolean isBuffer(Player p)
	{
		return BUFFERS.contains(p.getPlayerClass().getId());
	}

	static boolean isHealer(Player p)
	{
		return HEALERS.contains(p.getPlayerClass().getId());
	}

	static boolean isSupport(Player p)
	{
		return isBuffer(p) || isHealer(p);
	}

	static boolean isTank(Player p)
	{
		return TANKS.contains(p.getPlayerClass().getId());
	}

	/** Core 17.11: members of the role in the party (0 for no party). */
	static int count(Party party, java.util.function.Predicate<Player> role)
	{
		int n = 0;
		if (party != null)
		{
			for (Player m : party.getMembers())
			{
				if (role.test(m))
				{
					n++;
				}
			}
		}
		return n;
	}

	static boolean hasHealer(Party party)
	{
		return count(party, AiGroup::heals) > 0;
	}

	/** ADR-0114 (user 25.12: "a Prophet may count as a healer"): heals a hunting party - the healers and a Prophet; raids and sieges keep {@link #isHealer}. */
	static boolean heals(Player p)
	{
		return isHealer(p) || (p.getPlayerClass().getId() == 17) || (p.getPlayerClass().getId() == 98);
	}

	/** Core 17.11: a live player in the party. */
	static Player humanIn(Party party)
	{
		if (party != null)
		{
			for (Player m : party.getMembers())
			{
				if (!AiBotManager.getInstance().isBot(m))
				{
					return m;
				}
			}
		}
		return null;
	}

	/** Core 17.11 (user quiz): the role the party lacks most - healer, buffer, tank (null: none missing). */
	static String missingRole(List<Player> members)
	{
		boolean healer = false;
		boolean buffer = false;
		boolean tank = false;
		for (Player m : members)
		{
			healer |= isHealer(m);
			buffer |= isBuffer(m);
			tank |= isTank(m);
		}
		return !healer ? "healer" : !buffer ? "buffer" : !tank ? "tank" : null;
	}

	/** Core 17.11: does the joiner fill a role the members lack? */
	static boolean fillsMissing(Player joiner, List<Player> members)
	{
		boolean healer = false;
		boolean buffer = false;
		boolean tank = false;
		for (Player m : members)
		{
			healer |= isHealer(m);
			buffer |= isBuffer(m);
			tank |= isTank(m);
		}
		return (isHealer(joiner) && !healer) || (isBuffer(joiner) && !buffer) || (isTank(joiner) && !tank);
	}

	static boolean isMystic(Player p)
	{
		return p.getPlayerClass().isMage();
	}

	/** The level difference allowed between two members (pure fighters ±5, a mystic involved ±9). */
	static int band(Player a, Player b)
	{
		return isMystic(a) || isMystic(b) ? BAND_MYSTIC : BAND;
	}

	/** A damage dealer leads: fighters and nukers before buffers and healers, then the level. */
	static int leadScore(Player p)
	{
		return (isSupport(p) ? 0 : 100) + p.getLevel();
	}

	static String className(Player p)
	{
		final String n = p.getPlayerClass().name().toLowerCase(Locale.ROOT).replace('_', ' ');
		return n.isEmpty() ? "" : Character.toUpperCase(n.charAt(0)) + n.substring(1);
	}

	/**
	 * Can this player join these members? Level band against each, no duplicate profession, room left.
	 * @return null = yes, else the reason
	 */
	static String fit(Player joiner, List<Player> members)
	{
		final List<int[]> facts = new ArrayList<>();
		for (Player m : members)
		{
			facts.add(new int[]
			{
				m.getPlayerClass().getId(),
				m.getLevel(),
				isMystic(m) ? 1 : 0
			});
		}
		// Core 17.11 (user quiz): a healer / buffer the party lacks is never turned away for room (up to MAX_WITH_SUPPORT).
		final boolean neededSupport = isSupport(joiner) && fillsMissing(joiner, members);
		return fitFacts(joiner.getPlayerClass().getId(), joiner.getLevel(), isMystic(joiner), facts, neededSupport ? MAX_WITH_SUPPORT : MAX_MEMBERS);
	}

	/** {@link #fit} on plain facts: members as {class id, level, mystic 0/1} (the harness tests it). */
	static String fitFacts(int cls, int level, boolean mystic, List<int[]> members)
	{
		return fitFacts(cls, level, mystic, members, MAX_MEMBERS);
	}

	static String fitFacts(int cls, int level, boolean mystic, List<int[]> members, int maxMembers)
	{
		final boolean young = young(level, members);
		if (members.size() >= capOf(young, maxMembers))
		{
			return "группа полная";
		}
		for (int[] m : members)
		{
			if (!young && (m[0] == cls))
			{
				return "в группе уже есть такая же профессия";
			}
			final int band = mystic || (m[2] == 1) ? BAND_MYSTIC : BAND;
			if (Math.abs(m[1] - level) > band)
			{
				return "разница уровней " + Math.abs(m[1] - level) + " больше " + band;
			}
		}
		return null;
	}

	/** ADR-0114: the owner's party (or the owner alone) hunts, or goes to hunt, where the monsters have x2 HP and more. */
	private static boolean fatAt(Player owner)
	{
		final Player leader = owner.isInParty() ? owner.getParty().getLeader() : owner;
		final AiBot bot = leader == null ? null : AiBotManager.getInstance().getBot(leader.getName());
		final AiData.Zone zone = bot == null ? null : bot.getHunt().currentZone();
		return (zone != null) && AiPopular.fat(zone.id());
	}

	/** ADR-0114: the party levels by the table of {@link AiPartyMix}: everybody is 20+, no crew for a Seven Signs dungeon. */
	private static boolean byTable(List<Player> members)
	{
		for (Player m : members)
		{
			if ((m.getLevel() < YOUNG_BELOW) || AiSignsCrew.signed(m.getName()))
			{
				return false;
			}
		}
		return true;
	}

	/** User 25.12 (ADR-0109): the popular place the owner's party gathers for, else the one it hunts in; {@code null} - none. */
	private static AiPopular.Place placeAt(Player owner)
	{
		final Player leader = owner.isInParty() ? owner.getParty().getLeader() : owner;
		final AiBot bot = leader == null ? null : AiBotManager.getInstance().getBot(leader.getName());
		final AiPopular.Place gather = bot == null ? null : bot.getGroup().gathering();
		final AiData.Zone zone = (bot == null) || (gather != null) ? null : bot.getHunt().currentZone();
		return gather != null ? gather : zone == null ? null : AiPopular.placeOf(zone.id());
	}

	/** User 25.12: the most members the place of the owner's party takes (Cruma Tower - 9, Sea of Spores - 3: two mages and mana help). */
	private static int placeMax(Player owner)
	{
		final AiPopular.Place place = placeAt(owner);
		return (place != null) && place.sized() ? place.max() : MAX_WITH_SUPPORT;
	}

	/** User 25.12: the popular place this bot's party (or this lone bot) gathers for, {@code null} - none; read by the other bots too. */
	AiPopular.Place gathering()
	{
		return _gather;
	}

	/** ADR-0114: whom the owner's party lacks by the table, {@code null} - nobody or the place takes no more. */
	private static String lacks(Player owner)
	{
		final List<Player> members = membersOf(owner);
		return members.size() >= placeMax(owner) ? null : AiPartyMix.need(AiPartyMix.units(members), targetOf(owner));
	}

	/** ADR-0114: how many fighters this owner's party gathers; a place that gathers its party (Cruma Tower) - the big one. */
	private static int targetOf(Player owner)
	{
		final Player leader = owner.isInParty() ? owner.getParty().getLeader() : owner;
		final AiBot bot = leader == null ? null : AiBotManager.getInstance().getBot(leader.getName());
		final AiPopular.Place place = placeAt(owner);
		if ((place != null) && place.gathers())
		{
			return AiPartyMix.MAX_FIGHTERS;
		}
		final double roll = bot == null ? 0 : bot.getGroup()._targetRoll;
		return AiPartyMix.buffed(AiPartyMix.units(membersOf(owner))) ? AiPartyMix.buffedTarget(roll) : AiPartyMix.target(roll, fatAt(owner)); // ADR-0135: the buffs of an orc are for many fighters.
	}

	/**
	 * ADR-0114: may this bot join the owner's party and how good it is - by the table, a young party and a Seven Signs crew by their rules.
	 * @param back it comes back to the party it left for supplies: no patience asked
	 */
	private AiPartyMix.Verdict verdictAt(Player p, Player owner, long now, boolean back)
	{
		final List<Player> members = membersOf(owner);
		final List<Player> all = new ArrayList<>(members);
		all.add(p);
		final AiBot ob = AiBotManager.getInstance().getBot(owner.getName());
		final boolean bond = back || bond(p, owner);
		if (byTable(all))
		{
			if (members.size() >= placeMax(owner))
			{
				return new AiPartyMix.Verdict("группа полная", 0, AiPartyMix.Style.BAD);
			}
			final AiGroup theirs = ob == null ? null : ob.getGroup();
			final boolean luck = back || (now < _luckUntil) || ((theirs != null) && (members.size() == 1) && (now < theirs._luckUntil));
			return AiPartyMix.judge(AiPartyMix.unit(p), AiPartyMix.units(members), bond, back ? Long.MAX_VALUE : waited(now), back ? Long.MAX_VALUE : theirs == null ? 0 : theirs.waited(now), luck, targetOf(owner));
		}
		final String refusal = fit(p, members);
		if ((refusal == null) && !bond && (p.getLevel() >= YOUNG_BELOW) && !AiSignsCrew.signed(p.getName()) && AiPartyMix.unit(p).kind() == AiPartyMix.Kind.CHARGER && (waited(now) < AiPartyMix.SECOND_AFTER_MS))
		{
			return new AiPartyMix.Verdict("сначала ищет магов", 0, AiPartyMix.Style.BAD);
		}
		return new AiPartyMix.Verdict(refusal, fillsMissing(p, members) ? 60 : 40, AiPartyMix.Style.SECOND);
	}

	/** ADR-0114: a clanmate or a friend. */
	private boolean bond(Player p, Player other)
	{
		return ((p.getClanId() > 0) && (p.getClanId() == other.getClanId())) || (_bot.getPersona().affinity(other.getName()) >= 30);
	}

	/** ADR-0114: how long the bot has been looking for a party, ms. */
	private long waited(long now)
	{
		return _seekSince == 0 ? 0 : now - _seekSince;
	}

	/** ADR-0114: the bot looks for a party now: the clock of its patience, now and then a window of luck (an unusual party right away). */
	private void seek(long now)
	{
		if ((_seekSince == 0) || ((now - _seekLast) > 300_000))
		{
			_seekSince = now;
		}
		_seekLast = now;
		if (now >= _nextLuck)
		{
			_nextLuck = now + AiPartyMix.LUCK_ROLL_MS;
			_luckUntil = Rnd.nextDouble() < AiPartyMix.LUCK ? _nextLuck : 0;
		}
	}

	/**
	 * ADR-0114 (user 25.12: "a Shillien Elder - never alone"): a Shillien Oracle / Elder of 20+ without a party does not hunt: she waits in
	 * the nearest town, sells buffs and looks for mages. Alone she goes only for her profession and for supplies. User 25.12: any vulnerable
	 * support goes to town the same way to call for fighters to a hunt of its profession quest (AiQuestMates.townBound), not to the hunt.
	 * ADR-0130: alone she goes only where her profession really calls her ({@link #professionCalls}).
	 */
	boolean waitsForParty(Player p)
	{
		return (p != null) && !p.isInParty() && (p.getLevel() >= YOUNG_BELOW) && (AiQuestMates.townBound(_bot, p) || (shillien(p) && !professionCalls(p))) && (p.getKarma() <= 0) && !AiCompanion.serving(_bot) && !AiCraftLab.isLab(_bot.getName()) && !AiQuestLab.is(_bot.getName()) && !AiSignsCrew.signed(_bot.getName()) && (_bot.getHunt().dungeonUntil() <= 0) && !AiRaid.busy(_bot) && !AiSiege.busy(_bot) && !AiFestival.busy(_bot) && !AiClanDuty.busy(_bot);
	}

	private static boolean shillien(Player p)
	{
		return AiPartyMix.shillien(p.getPlayerClass().getId());
	}

	/**
	 * The profession comes before any party now (user quiz 03.12). ADR-0130 (user 26.12: "levelling with mages first ... for the quest she DOES
	 * leave the party"; 23 Shillien Oracles stood in towns at 35-38): for a Shillien Oracle / Elder - only what she does alone: an NPC of the quest,
	 * the master. At a hunt of the quest, and while the quest is paused, she levels with others until a pack calls her ({@link #callToQuest}).
	 */
	private boolean professionCalls(Player p)
	{
		final AiQuest quest = _bot.getQuest();
		if (!shillien(p))
		{
			return quest.professionFocus();
		}
		return quest.classDue() || (!quest.waitsPause(p) && !AiQuestMates.huntStep(_bot) && quest.professionFocus());
	}

	/** ADR-0130: a Shillien Oracle / Elder in a levelling party of the bots, at a hunt of her profession quest: a pack with fighters may call her. */
	boolean levelsMeanwhile(Player p)
	{
		return _managed && shillien(p) && !p.isDead() && !AiQuestMates.inPack(p) && (humanIn(p.getParty()) == null) && AiQuestMates.huntStep(_bot);
	}

	/** ADR-0130, from the thread of the one who calls: she leaves her party on her own next slow tick and takes no other for a while. */
	void callToQuest(long now)
	{
		_questCallUntil = now + QUEST_CALL_MS;
	}

	/**
	 * ADR-0114 (the log of 24.12: 70 % of the parties were left within 2 minutes - for shots, a weapon or the profession quest): the bot's own
	 * business before it looks for a party; checked once a minute, a trip for supplies starts at once. null - none.
	 * User 25.12 ("a party - for an hour of farm without a stop"): less than {@value AiSupply#PARTY_STOCK_MIN} minutes of what the fight
	 * depends on (AiSupply.shortOf) - to town first; no money for the hour - a loan of a clanmate (AiSupplyShare.borrow), nobody lends - it
	 * farms alone and looks again. A Shillien Elder does not hunt alone: broke and without a lender, or back from a trip as short as before,
	 * she goes with what she has.
	 */
	private String affairs(Player p, long now)
	{
		if (now >= _nextAffairs)
		{
			_nextAffairs = now + 60_000;
			_affairs = null;
			_stocking = false;
			final AiBrain.Snapshot s = AiSocial.snapshot(p, 0, Set.of());
			final AiSupply.Rates rates = _bot.getSupply().rates();
			final AiSupply.Line low = AiSupply.shortOf(s, rates, AiSupply.PARTY_STOCK_MIN);
			final long lack = low == null ? 0 : AiSupply.lack(s, rates, AiSupply.PARTY_STOCK_MIN);
			final String weapon = _bot.getGoals().weaponRunsOut(p); // ADR-0107
			final boolean load = p.getCurrentLoad() > (p.getMaxLoad() * 0.85);
			if (low != null)
			{
				AiSupplyShare.log(_bot, "no party yet: enough for " + low.minutesLeft() + " min of " + AiSupply.PARTY_STOCK_MIN + " - " + AiSupply.words(low) + (lack > 0 ? ", " + lack + " adena short of an hour" : ""));
				if ((lack > 0) && AiSupplyShare.borrow(_bot, p, low, lack, now))
				{
					_affairs = "сначала займу у соклана на расходники: " + AiSupply.words(low);
					_stocking = true;
					note("пати потом - " + _affairs);
					return _affairs;
				}
			}
			final boolean pays = (low != null) && ((lack == 0) || (AiSupply.needed(s, rates, Math.max(0, s.adena() - s.travelReserve()), s.bank()) != null));
			final boolean trip = pays || (weapon != null) || load;
			_affairs = low != null ? "сначала в город: " + AiSupply.words(low) : weapon != null ? "сначала в город: " + weapon : trip ? "сначала в город: перегруз" : null;
			if (trip && (now >= _nextOwnTrip))
			{
				_nextOwnTrip = now + 600_000;
				_stocking = true;
				note("пати потом - " + _affairs);
				_bot.getGoals().forceTrip();
			}
			else if ((low != null) && (weapon == null) && !load && waitsForParty(p))
			{
				_affairs = null;
			}
		}
		return _affairs;
	}

	/**
	 * User 25.12: a party this bot has signed up for or is called to (a Seven Signs crew, a quest of the 2nd profession) waits for its trip or
	 * its loan ({@link #affairs}), started just now. One that cannot be helped - broke, nobody lends, or just back from town - goes as it is.
	 */
	boolean stocksUp(Player p, long now)
	{
		return !p.isInParty() && (p.getLevel() >= YOUNG_BELOW) && (affairs(p, now) != null) && _stocking;
	}

	/**
	 * User 25.12, asked by the one who calls for companions, on his thread: has this bot an hour of consumables for his quest. Not - it looks
	 * at its affairs on its own next slow tick (to town, a loan) and is asked again; what it could not help it takes as it is for ten minutes.
	 */
	boolean packReady(Player p, long now)
	{
		if ((now < _asIsUntil) || (p.getLevel() < YOUNG_BELOW) || (AiSupply.shortOf(AiSocial.snapshot(p, 0, Set.of()), _bot.getSupply().rates(), AiSupply.PARTY_STOCK_MIN) == null))
		{
			return true;
		}
		_packCalled = true;
		return false;
	}

	/**
	 * ADR-1006 (owner quiz 30.12: what may interrupt a hunt for an item - "a live player calls into a party, the clan calls to a raid or a
	 * siege, the profession quest, events"; not a party of the bots): the bot's farm session is alive (AiFarm.holds) or it holds another
	 * bot's request (AiFarmAsk.holdsOrder) - why it joins no party of the bots now, {@code null} - nothing holds it.
	 */
	private String farmHold(long now)
	{
		final String name = _bot.getName();
		return AiFarmAsk.holdsOrder(name) ? "сначала выполню заказ на добычу" : AiFarm.holds(name, now) ? "сначала добуду вещь, за которой пошёл" : null;
	}

	/** ADR-1006: a member (not the leader) of a party of the bots took a request - it leaves for it; the leader takes its party along (AiHunt.farmZone). */
	private boolean orderCalls(Player p)
	{
		return p.isInParty() && !leadsHunt() && (humanIn(p.getParty()) == null) && AiFarmAsk.holdsOrder(_bot.getName());
	}

	/** User 25.12: an invitation to a party of the bots - why not now ({@link #affairs}), {@code null} - it may go. */
	String partyLater(Player p, long now)
	{
		final String hold = p.isInParty() ? null : farmHold(now);
		if (hold != null)
		{
			return hold;
		}
		return p.isInParty() || (p.getLevel() < YOUNG_BELOW) || !available(p) ? null : affairs(p, now);
	}

	/** User 25.12: into a live player's party it goes at once, and says there how long its consumables last; {@code null} - an hour or more. */
	String stockWarning(Player p)
	{
		final AiSupply.Line low = p.getLevel() < YOUNG_BELOW ? null : AiSupply.shortOf(AiSocial.snapshot(p, 0, Set.of()), _bot.getSupply().rates(), AiSupply.PARTY_STOCK_MIN);
		return low == null ? null : low.have() <= 0 ? "Учти: " + AiSupply.name(low.itemId()) + " у меня кончились." : "Учти: " + AiSupply.name(low.itemId()) + " у меня минут на " + Math.max(1, low.minutesLeft()) + ".";
	}

	/** User 25.12: the loan is in the bag - the next look at its affairs is now, its trip does not wait for the pause of the last one. */
	void restock()
	{
		_nextOwnTrip = 0;
		_nextAffairs = 0;
	}

	/** ADR-0087 (pure): a young party - the joiner or a member ({class id, level, mystic}) is below {@link #YOUNG_BELOW}. */
	static boolean young(int level, List<int[]> members)
	{
		if (level < YOUNG_BELOW)
		{
			return true;
		}
		for (int[] m : members)
		{
			if (m[1] < YOUNG_BELOW)
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0087 (pure): the room of a party - {@link #YOUNG_MEMBERS} at most in a young one, else {@code maxMembers}. */
	static int capOf(boolean young, int maxMembers)
	{
		return young ? Math.min(maxMembers, YOUNG_MEMBERS) : maxMembers;
	}

	/** ADR-0087: the room of these members' party ({@link #MAX_MEMBERS}, a young one - {@link #YOUNG_MEMBERS}). */
	private static int roomOf(List<Player> members)
	{
		for (Player m : members)
		{
			if (m.getLevel() < YOUNG_BELOW)
			{
				return capOf(true, MAX_MEMBERS);
			}
		}
		return MAX_MEMBERS;
	}

	/**
	 * ADR-0087 (pure; owner quiz 19.12, round 5): why a free bot wants a party - its trouble ({@link #struggle}), else, from level
	 * {@link #MIN_LEVEL}, simply "together"; null - too young.
	 */
	static String wish(String trouble, int level)
	{
		return trouble != null ? trouble : level >= MIN_LEVEL ? TOGETHER : null;
	}

	// ---------------------------------------------------------------- the board of "looking for group"

	/** A bot that looks for a party (or for more members of its party). */
	record Post(String owner, int level, String cls, String place, long at, String why)
	{
	}

	static final Map<String, Post> BOARD = new ConcurrentHashMap<>();
	private static final Object LOCK = new Object();
	private static long _lastShout;

	// ---------------------------------------------------------------- per bot

	private final AiBot _bot;
	private final Deque<Long> _fails = new ArrayDeque<>();
	/** Core 03.12: the next time a bot in a party checks whether its profession quest is due. */
	private long _nextProfCheck;
	private int _deaths;
	private int _flees;
	private final long[] _kills = new long[KILL_SAMPLES];
	private int _killCount;
	private int _fightMob;
	private long _fightSince;
	private long _lastExp = -1;
	private long _lastExpAt;
	private double _soloPct;
	private double _soloMs;
	private double _partyPct;
	private double _partyMs;
	private long _nextSlow;
	private long _nextUrgeRoll = System.currentTimeMillis() + Rnd.get(300_000, 1_200_000);
	private long _urgeUntil;
	private long _postedAt;
	private long _noLfgUntil;
	private long _noJoinUntil;
	private final Map<String, Long> _declined = new ConcurrentHashMap<>();
	// The party.
	private volatile boolean _managed;
	/** User 25.12: {@link #gathering}. */
	private volatile AiPopular.Place _gather;
	private long _joinedAt;
	private long _until;
	private int _extensions;
	private double _soloRateAtJoin = -1;
	private final Deque<Long> _partyDeaths = new ArrayDeque<>();
	private AiErrand _chase;
	private long _chaseSince;
	private long _waitSince;
	private String _rejoin;
	private long _rejoinUntil;
	private long _questHelpUntil;
	private long _buffPromiseUntil;
	private Collect _collect;
	/** Core 17.11: a party member fought within PRESENT_RANGE since the last XP sample. */
	private boolean _fightSeen;
	/** Core 17.11: the next "no exp - pay or I go" check; the live player's deal (asked sum, since, free until, how many asks). */
	private long _nextPayCheck;
	private int _humanAsked;
	private long _humanAskedAt;
	private int _humanAsks;
	private int _humanPartyKey;
	private long _nextHumanInvite;
	private String _status = "";
	private String _last = "";
	private int _parties;
	// ADR-0114: the search by the table (AiPartyMix).
	private volatile long _seekSince;
	private long _seekLast;
	private long _nextLuck;
	private volatile long _luckUntil;
	/** How big a party of fighters this bot gathers as its leader, 0-1 ({@link AiPartyMix#target}); a new one after every party. */
	private volatile double _targetRoll = Rnd.nextDouble();
	private volatile long _nextAffairs; // Volatile: restock() comes from the lender's thread.
	private volatile long _nextOwnTrip;
	private volatile String _affairs;
	/** User 25.12: the last look at the affairs started a trip or a loan. */
	private volatile boolean _stocking;
	/** User 25.12: somebody called this bot to his quest while it was short ({@link #packReady}); until when it may go as it is, ms. */
	private volatile boolean _packCalled;
	/** ADR-0130: a pack of her profession quest waits for this Shillien Elder till then. */
	private volatile long _questCallUntil;
	private volatile long _asIsUntil;
	private long _brokenSince;
	/** ADR-0114: what the bot makes an hour now (AiPartyStats). */
	private final AiPartyStats.Segment _segment = new AiPartyStats.Segment();
	private long _foughtAt;
	private long _statExp = -1;

	/** Something a member gets to stay: walked to the payer, taken by a trade. */
	private record Collect(String from, int itemId, int count, long since)
	{
	}

	AiGroup(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "GROUP", text);
	}

	private void note(String text)
	{
		_last = text;
		_bot.event("party", text);
		if (dbg())
		{
			dbg(text);
		}
	}

	// ---------------------------------------------------------------- facts: fights, kills, XP

	/** Every tick: the mob the bot fights now (for the kill time) and the XP per hour, solo and in the party. */
	void sample(Player p)
	{
		if (p == null)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		measure(p, now);
		final WorldObject t = p.getTarget();
		if ((t instanceof Monster m) && !m.isDead() && (AiBot.onMe(m, p) || p.isAttackingNow() || p.isCastingNow()))
		{
			if (m.getObjectId() != _fightMob)
			{
				_fightMob = m.getObjectId();
				_fightSince = now;
			}
		}
		if (p.isInParty() && !_fightSeen && fightingNear(p))
		{
			_fightSeen = true; // Core 17.11: this minute the party hunts here (not a run to the spot, not a corpse run).
		}
		if ((_lastExpAt > 0) && ((now - _lastExpAt) < 60_000))
		{
			return;
		}
		final boolean present = _fightSeen;
		_fightSeen = false;
		final long exp = p.getExp();
		if ((_lastExp >= 0) && (exp >= _lastExp) && !p.isDead() && !p.isInsideZone(ZoneId.PEACE))
		{
			final int level = p.getLevel();
			final long span = Math.max(1, ExperienceData.getInstance().getExpForLevel(level + 1) - ExperienceData.getInstance().getExpForLevel(level));
			final double pct = ((exp - _lastExp) * 100.0) / span;
			final double dt = now - _lastExpAt;
			if (_managed || (p.isInParty() && (humanIn(p.getParty()) != null)))
			{
				if (present)
				{
					_partyPct += pct; // Core 17.11 (user): only the minutes it hunted with the party count.
					_partyMs += dt;
				}
			}
			else if (!p.isInParty())
			{
				_soloPct += pct;
				_soloMs += dt;
				if (_soloMs > 3_600_000)
				{
					_soloPct *= 0.5; // The last hour or so counts.
					_soloMs *= 0.5;
				}
			}
		}
		_lastExp = exp;
		_lastExpAt = now;
	}

	/** ADR-0114: the hour of this bot for {@link AiPartyStats} - its hunt on a spot only: no town, raid, siege, player fight, live player. */
	private void measure(Player p, long now)
	{
		final long exp = p.getExp();
		final long gained = _statExp < 0 ? 0 : exp - _statExp;
		_statExp = exp;
		if (p.isInParty() ? fightingNear(p) : p.isInCombat())
		{
			_foughtAt = now;
		}
		final boolean hunts = !p.isDead() && (p.getLevel() >= MIN_LEVEL) && (((now - _foughtAt) < 90_000) || p.isSitting()) && !p.isInsideZone(ZoneId.PEACE) && !_bot.getCombat().isFighting() && !_bot.isEscaping() && !_bot.getGoals().isOnTrip() && !AiCompanion.serving(_bot) && !AiCraftLab.isLab(_bot.getName()) && !AiQuestLab.is(_bot.getName()) && !AiRaid.busy(_bot) && !AiSiege.busy(_bot) && !AiFestival.busy(_bot) && !AiClanDuty.busy(_bot) && (_bot.getHunt().dungeonUntil() <= 0) && (humanIn(p.getParty()) == null);
		_segment.step(_bot.getName(), hunts ? terms(p) : null, p.isSitting(), gained, now);
	}

	private static AiPartyStats.Terms terms(Player p)
	{
		final List<Player> members = membersOf(p);
		final org.l2jmobius.gameserver.entity.item.instance.Item weapon = p.getInventory().getPaperdollItem(org.l2jmobius.gameserver.entity.itemcontainer.Inventory.PAPERDOLL_RHAND);
		final org.l2jmobius.gameserver.entity.item.instance.Item chest = p.getInventory().getPaperdollItem(org.l2jmobius.gameserver.entity.itemcontainer.Inventory.PAPERDOLL_CHEST);
		final AiData.Gear armor = chest == null ? null : AiData.getGear(chest.getId());
		return new AiPartyStats.Terms(AiPartyMix.key(AiPartyMix.units(members)), members.size(), p.getPlayerClass().getId(), p.getLevel(), AiSocial.weaponGrade(p), weapon == null ? 0 : weapon.getEnchantLevel(), armor == null ? 0 : armor.grade(), p.getEffectList().getBuffCount(), AiBotManager.xpRate());
	}

	/** Core 17.11: the bot or a member within {@value #PRESENT_RANGE} of it is in combat. */
	private static boolean fightingNear(Player p)
	{
		if (p.isDead())
		{
			return false;
		}
		if (p.isInCombat())
		{
			return true;
		}
		for (Player m : p.getParty().getMembers())
		{
			if ((m != p) && !m.isDead() && m.isInCombat() && (p.calculateDistance3D(m) <= PRESENT_RANGE))
			{
				return true;
			}
		}
		return false;
	}

	/** % of a level per hour solo (recent), or -1 when not known yet. */
	double soloRate()
	{
		return _soloMs < 600_000 ? -1 : _soloPct / (_soloMs / 3_600_000.0);
	}

	/** % of a level per hour in this party, or -1 when not known yet. */
	double partyRate()
	{
		return _partyMs < 600_000 ? -1 : _partyPct / (_partyMs / 3_600_000.0);
	}

	/** AiBot.onKill: the kill time of the mob it fought (solo, a mob of its level or higher). */
	void onKill(Attackable mob)
	{
		if (mob != null)
		{
			_segment.kill(mob.getLevel(), mob.getSkillLevel(4408)); // ADR-0114: "HP Increase" - the fat monsters.
		}
		final Player p = _bot.getPlayer();
		if ((p == null) || (mob == null) || (mob.getObjectId() != _fightMob))
		{
			return;
		}
		final long took = System.currentTimeMillis() - _fightSince;
		_fightMob = 0;
		if (p.isInParty() || (mob.getLevel() < (p.getLevel() - 3)) || (took <= 0) || (took > 300_000))
		{
			return;
		}
		recordKill(took);
	}

	void recordKill(long took)
	{
		synchronized (_kills)
		{
			_kills[_killCount % KILL_SAMPLES] = took;
			_killCount++;
		}
	}

	/** Median of the last solo kills (ms), 0 = too few. */
	long medianKill()
	{
		synchronized (_kills)
		{
			final int n = Math.min(_killCount, KILL_SAMPLES);
			if (n < 4)
			{
				return 0;
			}
			final long[] copy = Arrays.copyOf(_kills, n);
			Arrays.sort(copy);
			return copy[n / 2];
		}
	}

	/** AiHunt.onDeath: a death or an escape (flee / SoE / unstuck from monsters). */
	void onFailure(boolean escaped)
	{
		final long now = System.currentTimeMillis();
		synchronized (_fails)
		{
			_fails.addLast(now);
			while (!_fails.isEmpty() && ((now - _fails.peekFirst()) > FAIL_WINDOW_MS))
			{
				_fails.removeFirst();
			}
		}
		if (escaped)
		{
			_flees++;
		}
		else
		{
			_deaths++;
			_segment.death();
		}
		if (_managed && !escaped)
		{
			synchronized (_partyDeaths)
			{
				_partyDeaths.addLast(now);
				while (!_partyDeaths.isEmpty() && ((now - _partyDeaths.peekFirst()) > 3_600_000))
				{
					_partyDeaths.removeFirst();
				}
			}
		}
	}

	private int recentFails()
	{
		final long now = System.currentTimeMillis();
		synchronized (_fails)
		{
			while (!_fails.isEmpty() && ((now - _fails.peekFirst()) > FAIL_WINDOW_MS))
			{
				_fails.removeFirst();
			}
			return _fails.size();
		}
	}

	/** Why the bot wants a party now, or null (solo goes fine). */
	String struggle(Player p)
	{
		final int fails = recentFails();
		if (fails >= FAILS_TO_ASK)
		{
			return fails + " смерти/побега за полчаса";
		}
		final long median = medianKill();
		if (median > SLOW_KILL_MS)
		{
			return "долго убиваю мобов (~" + (median / 1000) + " с на моба)";
		}
		if (isSupport(p) && (p.getLevel() >= SUPPORT_LFG_LEVEL))
		{
			return "баффер/хил - соло уже не качаюсь";
		}
		if (System.currentTimeMillis() < _urgeUntil)
		{
			return "захотелось покачаться в компании";
		}
		return null;
	}

	// ---------------------------------------------------------------- the party, seen by the others

	/** Core 08.11: this member walks to the leader or waits for him (the N1 group watchdog does not count that time). */
	boolean isGathering()
	{
		return (_chase != null) || (_waitSince != 0);
	}

	boolean isManaged()
	{
		return _managed;
	}

	/** The managed party's leader is this bot: AiHunt keeps its own zone logic in the party. */
	boolean leadsHunt()
	{
		final Player p = _bot.getPlayer();
		return _managed && (p != null) && p.isInParty() && p.getParty().isLeader(p);
	}

	/** A buffer / healer member of a managed party: no melee in ASSIST, heals and buffs only. */
	boolean supportOnly()
	{
		final Player p = _bot.getPlayer();
		return _managed && (p != null) && isSupport(p) && !leadsHunt();
	}

	/** Buffs the party (AiCombat): buffers / healers always; others only when they promised it to keep someone. */
	boolean buffsParty()
	{
		final Player p = _bot.getPlayer();
		return (p != null) && p.isInParty() && (!_managed || isSupport(p) || AiBuffs.isDancer(p) || (System.currentTimeMillis() < _buffPromiseUntil)); // Core 15.11: BD / SWS dance for the party.
	}

	/** In a managed party without a healer the leader may still flee (AiHunt panic). */
	boolean mayFlee()
	{
		final Player p = _bot.getPlayer();
		return _managed && (p != null) && !AiBuffs.Party0.of(p).hasHealer();
	}

	/** Mobs up to this many levels more for the party leader (more people kill harder mobs). */
	int levelBonus()
	{
		final Player p = _bot.getPlayer();
		if (!leadsHunt() || (p == null))
		{
			return 0;
		}
		final AiBuffs.Party0 party = AiBuffs.Party0.of(p);
		return (party.size() >= 3 ? 2 : 1) + (party.hasHealer() ? 1 : 0);
	}

	/** The lowest mob level for the party leader: no 20+ party on level 17 mobs (the user). */
	int minMobLevel(int level, int grey)
	{
		final Player p = _bot.getPlayer();
		if (!leadsHunt() || (p == null))
		{
			return level - grey;
		}
		int top = level;
		for (Player m : p.getParty().getMembers())
		{
			if (!isSupport(m) && !isMystic(m))
			{
				top = Math.max(top, m.getLevel());
			}
		}
		return Math.min(level, Math.max(level - grey, top - 6));
	}

	// ---------------------------------------------------------------- tick: members follow the leader

	/** @return true when the group took the tick (travel to / wait for the leader) */
	boolean tick(Player p)
	{
		if (p == null)
		{
			return false;
		}
		if (!_managed)
		{
			return assistFollow(p); // 11.12 (walk quiz): a bot assisting the leader of a party it is in (a live player's) - the fan too.
		}
		if (!p.isInParty())
		{
			end("группа распалась", true);
			return false;
		}
		final Collect c = _collect;
		if (c != null)
		{
			return collectTick(p, c);
		}
		final Party party = p.getParty();
		final Player leader = party.getLeader();
		final AiGoals goals = _bot.getGoals();
		final AiGoals.Mode mode = goals.getMode();
		final String modePlayer = goals.getModePlayer();
		final boolean ourAssist = (mode == AiGoals.Mode.ASSIST) && (modePlayer != null) && (party.getPlayerByName(modePlayer) != null) && AiBotManager.getInstance().isBot(party.getPlayerByName(modePlayer));
		if (goals.hasStep() || ((mode != AiGoals.Mode.HUNT) && !ourAssist))
		{
			_status = "занят командой игрока";
			return false; // A player's command goes first (ASSIST on a real player too).
		}
		final AiQuestMates.Role role = AiQuestMates.role(_bot, p);
		if (role != AiQuestMates.Role.NONE)
		{
			_bot.getQuest().setPartyQuest(role == AiQuestMates.Role.OWN);
			if ((role != AiQuestMates.Role.FOLLOW) && (mode == AiGoals.Mode.ASSIST))
			{
				goals.setMode(AiGoals.Mode.HUNT, null);
			}
			if (role == AiQuestMates.Role.OWN)
			{
				_chase = null;
				_waitSince = 0;
				_status = "квест вместе с группой";
				return false; // Its own quest engine and hunt, next to the others.
			}
			if (role == AiQuestMates.Role.WAIT)
			{
				_status = "ждёт спутников для квеста";
				if (_bot.isUnderAttack())
				{
					return false;
				}
				_bot.setHunting(false);
				if (p.isMoving())
				{
					_bot.halt();
				}
				return true;
			}
		}
		if (leader == p)
		{
			_status = "лидер, " + party.getMemberCount() + " в группе";
			if (mode == AiGoals.Mode.ASSIST)
			{
				goals.setMode(AiGoals.Mode.HUNT, null);
			}
			return false;
		}
		if ((leader == null) || leader.isDead())
		{
			return waitLeader(p, "лидер погиб - жду");
		}
		final double d = p.calculateDistance3D(leader);
		if (d <= NEAR_LEADER)
		{
			_chase = null;
			_waitSince = 0;
			if ((mode != AiGoals.Mode.ASSIST) || !leader.getName().equalsIgnoreCase(String.valueOf(goals.getModePlayer())))
			{
				goals.setMode(AiGoals.Mode.ASSIST, leader.getName());
			}
			_status = (supportOnly() ? "бафаю/лечу " : "ассист ") + leader.getName();
			return _bot.getHunt().followLeader(p, leader); // 11.12 (walk quiz): out of a fight - its place of the fan behind the leader.
		}
		if ((leader.isInsideZone(ZoneId.PEACE) && (role == AiQuestMates.Role.NONE)) || leader.isTeleporting()) // ADR-0122: a quest pack gathers in town.
		{
			return waitLeader(p, "лидер в городе - жду на споте");
		}
		final long now = System.currentTimeMillis();
		if (_chase == null)
		{
			_chase = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, leader.getName());
			_chaseSince = now;
			_bot.setHunting(false);
			_bot.stand();
		}
		_status = "иду к лидеру " + leader.getName() + " (" + (int) d + ")";
		final AiErrand.Status s = _chase.tick();
		if (s == AiErrand.Status.FAILED)
		{
			leave("не смог добраться до группы: " + _chase.result(), false);
			return false;
		}
		if ((now - _chaseSince) > CHASE_MAX_MS)
		{
			leave("слишком долго догоняю группу", false);
			return false;
		}
		if (s == AiErrand.Status.DONE)
		{
			_chase = null;
		}
		return true;
	}

	/**
	 * 11.12 (walk quiz): a bot outside a managed group that ASSISTs the leader of the party it is in (a live player asked it) - its place of
	 * the fan behind him out of a fight ({@code AiHunt.followLeader}); a player's command step, a behaviour skill, another mode, not the
	 * party's leader - the usual way of AiGoals. @return {@code true} while walking to its place
	 */
	private boolean assistFollow(Player p)
	{
		final Party party = p.getParty();
		if (party == null)
		{
			return false;
		}
		final Player leader = party.getLeader();
		final AiGoals goals = _bot.getGoals();
		if ((leader == null) || (leader == p) || goals.hasStep() || (goals.behavior() != null) || (goals.getMode() != AiGoals.Mode.ASSIST) || !leader.getName().equalsIgnoreCase(String.valueOf(goals.getModePlayer())))
		{
			return false;
		}
		return _bot.getHunt().followLeader(p, leader);
	}

	private boolean waitLeader(Player p, String why)
	{
		final long now = System.currentTimeMillis();
		if (_waitSince == 0)
		{
			_waitSince = now;
			_bot.setHunting(false);
			_bot.halt();
		}
		_status = why;
		if ((now - _waitSince) > WAIT_LEADER_MS)
		{
			leave("лидер долго не возвращается", false);
			return false;
		}
		final org.l2jmobius.gameserver.entity.actor.Creature threat = _bot.isUnderAttack() ? _bot.findThreat(p) : null;
		if (threat != null)
		{
			_bot.setHunting(true); // Fights back where it stands (autoplay with skills).
			_bot.attack(threat);
		}
		else if (p.isAutoPlaying() && !p.isInCombat())
		{
			_bot.setHunting(false);
		}
		return true;
	}

	/** Walks to the one who pays and takes the adena / supplies through a trade. */
	private boolean collectTick(Player p, Collect c)
	{
		final Player from = _bot.findPlayer(c.from());
		if ((from == null) || ((System.currentTimeMillis() - c.since()) > 90_000))
		{
			_collect = null;
			note("не забрал плату за продление у " + c.from() + " (не дошёл)");
			return false;
		}
		if (p.calculateDistance3D(from) > 120)
		{
			_bot.go(from.getX(), from.getY(), from.getZ(), 90, "идёт за платой к " + from.getName());
			return true;
		}
		final int got = c.itemId() == 57 ? AiSocial.giveAdena(from, p, c.count()) : AiSocial.giveItem(from, p, c.itemId(), c.count());
		_collect = null;
		note(got > 0 ? "получил от " + from.getName() + " " + got + (c.itemId() == 57 ? " адены" : " шт.") + " за продление группы" : "плата от " + from.getName() + " не прошла");
		return false;
	}

	// ---------------------------------------------------------------- slow tick: ask, answer, contracts

	/** Every {@value #SLOW_GAP_MS} ms: a managed member weighs its contract; a solo bot answers posts or posts itself. */
	void slowTick(Player p)
	{
		final long now = System.currentTimeMillis();
		if ((p == null) || (now < _nextSlow))
		{
			return;
		}
		_nextSlow = now + SLOW_GAP_MS;
		cleanBoard(now);
		_gather = !p.isInParty() || leadsHunt() ? _bot.getHunt().gatherPlace(p) : null;
		if (AiSupplyShare.repayTick(_bot, p, now))
		{
			return; // User 25.12: goes to the clanmate it owes.
		}
		AiSwap.tick(_bot, p, now); // ADR-1010: an idle recipe for something it lacks - first; what is left over is given or sold.
		AiFarmShare.tick(_bot, p, now); // ADR-1008: a mate next to it lacks what lies here idle.
		if (_managed)
		{
			if (orderCalls(p))
			{
				leave("взял заказ на добычу - иду выполнять", false);
				return;
			}
			contract(p, now);
			if (_managed && leadsHunt() && (humanIn(p.getParty()) == null))
			{
				inviteHuman(p, now);
			}
			return;
		}
		final Post own = BOARD.get(key(_bot.getName()));
		if ((own != null) && p.isInParty())
		{
			BOARD.remove(key(_bot.getName())); // Joined some party (a player's?) - not looking any more.
		}
		final Player human = p.isInParty() ? humanIn(p.getParty()) : null;
		if (human != null)
		{
			askSupplies(p); // Core 05.12: with a live player it never leaves for town - it asks for what runs out.
			humanPartyTick(p, human, now);
			return;
		}
		if ((p.getLevel() >= MIN_LEVEL) && available(p))
		{
			inviteHuman(p, now);
		}
		if (p.isInParty() || (p.getLevel() < MIN_LEVEL) || !available(p))
		{
			return;
		}
		if (_packCalled)
		{
			_packCalled = false;
			if (stocksUp(p, now))
			{
				BOARD.remove(key(_bot.getName())); // User 25.12: called to a quest - an hour of consumables first, then it is asked again.
				return;
			}
			_asIsUntil = now + 600_000;
		}
		if (now < _questCallUntil)
		{
			BOARD.remove(key(_bot.getName())); // ADR-0130: she has left her party for the pack that called her - it asks again now.
			return;
		}
		final boolean levels = shillien(p) && AiQuestMates.huntStep(_bot); // ADR-0130: a party first, her own call below.
		if (!levels && AiQuestMates.seek(_bot, p, now))
		{
			BOARD.remove(key(_bot.getName())); // ADR-0122: calls for companions to its quest of the 2nd profession.
			return;
		}
		if (!professionCalls(p) && AiFarmPack.seek(_bot, p, now))
		{
			BOARD.remove(key(_bot.getName())); // ADR-1008: somebody goes for the item with it.
			return;
		}
		if (professionCalls(p) || (farmHold(now) != null))
		{
			// ADR-1006: the same for a bot on its hunt for an item or on another bot's request (45 sessions of a night ended by a party).
			// User 25.12: the profession quest comes first (user quiz 03.12) - so it neither calls others nor joins, a Seven Signs crew too: 542 of
			// 635 parties in an hour lost such a bot within a minute (contract), and the group never grew.
			BOARD.remove(key(_bot.getName()));
			return;
		}
		final String crew = AiSignsCrew.wish(_bot, p); // ADR-0101: signed up for a Seven Signs crew - the crew post only, no roll of character.
		if (crew != null)
		{
			crewTick(p, now, crew);
			return;
		}
		if ((own != null) && AiSignsCrew.WHY.equals(own.why()))
		{
			BOARD.remove(key(_bot.getName())); // Its crew is over: the crew post goes with it.
		}
		if (p.getLevel() >= YOUNG_BELOW)
		{
			if (affairs(p, now) != null)
			{
				BOARD.remove(key(_bot.getName())); // ADR-0114: its own business first - else it joins and leaves at once.
				return;
			}
			seek(now);
		}
		if (now >= _nextUrgeRoll)
		{
			_nextUrgeRoll = now + RANDOM_URGE_GAP_MS + Rnd.get(0, 600_000);
			if (Rnd.nextDouble() < (0.12 * AiBuffs.socialOf(_bot)))
			{
				_urgeUntil = now + 600_000;
			}
		}
		if ((_rejoin != null) && (now < _rejoinUntil) && rejoin(p, now))
		{
			return;
		}
		final String why = wish(struggle(p), p.getLevel()); // ADR-0087: from 12 at once, not only when solo goes badly.
		if ((now >= _noJoinUntil) && answer(p, now, why != null))
		{
			return;
		}
		if (levels)
		{
			AiQuestMates.seek(_bot, p, now); // ADR-0130: nobody to level with this time - fighters for the quest; the post stays up.
			if (p.isInParty())
			{
				return;
			}
		}
		if ((why != null) && (now >= _noLfgUntil) && ((now - _postedAt) >= (p.getLevel() >= YOUNG_BELOW ? POST_TTL_MS : POST_GAP_MS)))
		{ // ADR-0114: from 20 the post stays up while it looks.
			post(p, now, _gather != null ? "собираю группу в " + _gather.name() : why);
		}
	}

	/** Free to group: hunting on its own, no player's command, no trip, no deal, not escaping, not dead. */
	private boolean available(Player p)
	{
		final AiGoals goals = _bot.getGoals();
		return !p.isDead() && !p.isTeleporting() && !_bot.isEscaping() && !goals.hasStep() && (goals.getMode() == AiGoals.Mode.HUNT) && !goals.isOnTrip() && !_bot.getBuffs().isDealing() && !AiSocial.isSelling(p) && !p.isInOlympiadMode() && !_bot.getCombat().isFleeing() && !_bot.getMeet().active();
	}

	private static String key(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	private static void cleanBoard(long now)
	{
		BOARD.values().removeIf(post -> (now - post.at()) > POST_TTL_MS);
	}

	private String place(Player p)
	{
		final AiData.Zone zone = _bot.getHunt().currentZone();
		return zone != null ? zone.name() : AiRoutes.areaName(p.getX(), p.getY());
	}

	/** Posts "looking for group" (and shouts it when a real player is online - he may join too). */
	private void post(Player p, long now, String why)
	{
		_postedAt = now;
		final Post post = new Post(_bot.getName(), p.getLevel(), className(p), place(p), now, why);
		BOARD.put(key(_bot.getName()), post);
		note("ищу группу (" + why + ") - " + post.place());
		if (realPlayerOnline() && shoutSlot())
		{
			AiSocial.say(p, ChatType.SHOUT, pick("Lv" + p.getLevel() + " " + post.cls() + " ищу пати, " + post.place(), "+ в пати: " + post.cls() + " " + p.getLevel() + " ур, " + post.place(), "кто в пати? " + post.cls() + " " + p.getLevel() + ", " + post.place()));
		}
	}

	/**
	 * ADR-0101 (owner 23.12: the bots gather a pack for a Seven Signs dungeon themselves): a solo bot signed up for a crew (AiSignsCrew)
	 * joins a crew post that takes it ({@link #fit}, {@code AiSignsCrew.mayJoin}) - no roll of character, it signed up already; none -
	 * its own crew post. The party is made here, as every party of the bots ({@link #join}).
	 */
	private void crewTick(Player p, long now, String why)
	{
		if (stocksUp(p, now))
		{
			BOARD.remove(key(_bot.getName())); // User 25.12: an hour of consumables first - it stays signed up and comes back to the crew.
			return;
		}
		for (Post post : BOARD.values())
		{
			if (!why.equals(post.why()) || post.owner().equalsIgnoreCase(_bot.getName()))
			{
				continue;
			}
			final AiBot owner = AiBotManager.getInstance().getBot(post.owner());
			final Player op = owner == null ? null : owner.getPlayer();
			if ((op == null) || !owner.isSpawned() || op.isDead() || (op.isInParty() && !owner.getGroup().isManaged()))
			{
				continue;
			}
			final List<Player> members = membersOf(op);
			if ((fit(p, members) == null) && AiSignsCrew.mayJoin(p, members) && join(p, owner, now))
			{
				return;
			}
		}
		if (!BOARD.containsKey(key(_bot.getName())))
		{
			post(p, now, why);
		}
	}

	private static synchronized boolean shoutSlot()
	{
		final long now = System.currentTimeMillis();
		if ((now - _lastShout) < 120_000)
		{
			return false;
		}
		_lastShout = now;
		return true;
	}

	private static boolean realPlayerOnline()
	{
		for (Player pl : org.l2jmobius.gameserver.entity.World.getPlayers())
		{
			if (pl.isOnline() && !AiBotManager.getInstance().isBot(pl))
			{
				return true;
			}
		}
		return false;
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}

	/** The members a joiner would meet: the poster and its party. */
	private static List<Player> membersOf(Player owner)
	{
		if (owner.isInParty())
		{
			return new ArrayList<>(owner.getParty().getMembers());
		}
		final List<Player> list = new ArrayList<>();
		list.add(owner);
		return list;
	}

	/** Answers the best fitting post by character; joins the party on yes. */
	private boolean answer(Player p, long now, boolean struggling)
	{
		AiBot best = null;
		double bestScore = -Double.MAX_VALUE;
		AiPartyMix.Verdict verdict = null;
		for (Post post : BOARD.values())
		{
			if (post.owner().equalsIgnoreCase(_bot.getName()) || AiSignsCrew.WHY.equals(post.why()))
			{
				continue; // ADR-0101: a crew post is for the bots signed up for it (crewTick).
			}
			final Long until = _declined.get(key(post.owner()));
			if ((until != null) && (until > now))
			{
				continue;
			}
			final AiBot owner = AiBotManager.getInstance().getBot(post.owner());
			final Player op = owner == null ? null : owner.getPlayer();
			if ((op == null) || !owner.isSpawned() || op.isDead())
			{
				continue;
			}
			if (op.isInParty() && !owner.getGroup().isManaged())
			{
				continue; // In someone else's party (a player's) - not ours to fill.
			}
			// ADR-0114: the best make-up first, a thousand of distance costs a point (Core 17.11: the missing role was "20 000 closer").
			final AiPartyMix.Verdict v = verdictAt(p, op, now, false);
			if (v.refusal() != null)
			{
				continue;
			}
			final double score = v.score() - (p.calculateDistance2D(op) / 1000);
			if (score > bestScore)
			{
				best = owner;
				bestScore = score;
				verdict = v;
			}
		}
		if (best == null)
		{
			return false;
		}
		final Player op = best.getPlayer();
		_declined.put(key(best.getName()), now + DECLINE_MS); // Asked once per 10 minutes, whatever the answer.
		final double social = AiBuffs.socialOf(_bot);
		double chance = 0.3 + (social * 0.4);
		if (struggling)
		{
			chance += 0.25;
		}
		if (isSupport(p) && (p.getLevel() >= SUPPORT_LFG_LEVEL))
		{
			chance += 0.35;
		}
		final int affinity = _bot.getPersona().affinity(best.getName());
		if (affinity >= 30)
		{
			chance += 0.15;
		}
		if (affinity <= -20)
		{
			chance -= 0.6;
		}
		final boolean quest = _bot.getQuest().partyRequest() != null;
		if (quest)
		{
			chance -= 0.15; // Core 08.11: was 0.25 - 2 505 refusals "свои дела (квест)" in a night, almost every bot has a quest.
		}
		if (professionCalls(p))
		{
			// Core 03.12 (user quiz 03.12): from the profession level -1 the profession quest comes before everything else.
			note("не пошёл в группу к " + best.getName() + " - иду за профессией");
			return false;
		}
		if (AiChronicle.feud(p, op) && (Rnd.nextDouble() < AiChronicle.FEUD_REFUSAL))
		{
			// Core 03.12 (user quiz 03.12): elves and dark elves - a refusal for the race ~1 time in 6, the rest of the feud is in words.
			note("не пошёл в группу к " + best.getName() + " - " + AiChronicle.feudReason(p));
			return false;
		}
		final List<Player> theirs = membersOf(op);
		if (p.getLevel() < YOUNG_BELOW ? fillsMissing(p, theirs) : verdict.style() == AiPartyMix.Style.NORMAL)
		{
			chance += 0.35; // Core 17.11 (user quiz): the party needs exactly this role. ADR-0114: from 20 - a party by the table.
		}
		if (waitsForParty(p))
		{
			chance += 0.6; // ADR-0114: a Shillien Elder does not hunt alone - she takes what there is.
		}
		chance = Math.max(0.05, Math.min(0.95, chance));
		if (Rnd.nextDouble() > chance)
		{
			note("не пошёл в группу к " + best.getName() + (quest ? " - свои дела (квест)" : " - не захотел"));
			return false;
		}
		final int eta = AiBuffs.etaSeconds(p, op.getX(), op.getY(), op.getZ(), _bot.escapeArrival());
		if ((eta < 0) || (eta > (waitsForParty(p) ? JOIN_ETA_LONE_S : JOIN_ETA_MAX_S)))
		{
			note("не пошёл в группу к " + best.getName() + " - далеко (" + (eta < 0 ? "нет дороги" : "~" + ((eta + 59) / 60) + " мин") + ")");
			return false;
		}
		return join(p, best, now);
	}

	/** Joins the owner's party (makes it if needed): both get a contract, the best damage dealer leads. */
	private boolean join(Player p, AiBot owner, long now)
	{
		final Player op = owner.getPlayer();
		if (AiSignsCrew.wish(_bot, p) == null ? partyLater(p, now) != null : stocksUp(p, now))
		{
			return false; // User 25.12: whatever led here - no party without an hour of consumables.
		}
		synchronized (LOCK)
		{
			if ((op == null) || p.isInParty() || (verdictAt(p, op, now, false).refusal() != null) || !available(p))
			{
				return false;
			}
			final Player inviter = op.isInParty() ? op.getParty().getLeader() : op; // The lead may have gone to a damage dealer.
			if ((inviter == null) || !AiBotManager.getInstance().isBot(inviter))
			{
				return false;
			}
			final String result = AiSocial.acceptPartyInvite(p, inviter);
			if (!p.isInParty() || (p.getParty() != op.getParty()))
			{
				note("не смог вступить в группу к " + owner.getName() + ": " + result);
				return false;
			}
			owner.getGroup().startContract(op, now);
			startContract(p, now);
			final List<Player> joined = op.getParty().getMembers();
			if (byTable(joined) ? lacks(op) == null : joined.size() >= roomOf(joined)) // Core 03.12: the post stays until the party is full (was 4). ADR-0087: a young one - five. ADR-0114: complete by the table.
			{
				BOARD.remove(key(owner.getName()));
			}
			fixLeader(op.getParty());
		}
		note("вступил в группу к " + owner.getName() + " (" + className(op) + " " + op.getLevel() + ")");
		owner.getGroup().note(_bot.getName() + " (" + className(p) + " " + p.getLevel() + ") вступил в группу");
		_bot.getPersona().adjust(owner.getName(), 2, 1, null);
		// 06.11 22:10 (user: Peros said "го вместе" next to me, to nobody): the answer goes to the party it joined, not to the
		// people around (the leader is often in another town).
		final String grumble = AiChronicle.feudInParty(p, op.getParty().getMembers());
		AiSocial.say(p, ChatType.PARTY, grumble != null ? grumble : pick("привет, я к вам", "+ иду", "го вместе"));
		return true;
	}

	/** ADR-0122: free to be called to a quest of the 2nd profession. */
	boolean freeForQuestPack(Player p)
	{
		return !_managed && available(p);
	}

	/** ADR-0122: this bot goes with the caller to his quest of the 2nd profession (AiQuestMates chose it). The caller leads. */
	boolean joinQuestPack(Player p, AiBot caller, Player cp, long now, AiQuestMates.Circle circle)
	{
		synchronized (LOCK)
		{
			if (p.isInParty() || !available(p) || cp.isDead() || (cp.isInParty() && ((cp.getParty().getLeader() != cp) || !AiQuestMates.inPack(cp))))
			{
				return false;
			}
			final String result = AiSocial.acceptPartyInvite(p, cp);
			if (!p.isInParty() || (p.getParty() != cp.getParty()))
			{
				note("не смог пойти на квест с " + caller.getName() + ": " + result);
				return false;
			}
			AiQuestMates.joined(caller, cp, _bot, now);
			caller.getGroup().startContract(cp, now);
			startContract(p, now);
		}
		note("иду с " + caller.getName() + " на его квест" + (circle == AiQuestMates.Circle.SAME_STEP ? " - у меня тот же шаг" : circle == AiQuestMates.Circle.CLAN ? " - помогу соклану" : " - помогу"));
		caller.getGroup().note(_bot.getName() + " (" + className(p) + " " + p.getLevel() + ") идёт со мной на квест");
		_bot.getPersona().adjust(caller.getName(), 2, 1, null);
		AiSocial.say(p, ChatType.PARTY, circle == AiQuestMates.Circle.SAME_STEP ? pick("у меня тот же квест, пойдём вместе", "и я там застрял, давай вдвоём", "мне туда же, жди, иду") : pick("помогу, иду к тебе", "+ помогу с квестом", "жди, сейчас подойду"));
		return true;
	}

	/** ADR-1008: this bot goes with the caller for an item (AiFarmPack chose it). The caller leads. */
	boolean joinFarmPack(Player p, AiBot caller, Player cp, long now, AiFarmPack.Circle circle, AiFarmPack.Aim aim)
	{
		synchronized (LOCK)
		{
			if (p.isInParty() || !available(p) || cp.isDead() || !AiFarmPack.open(caller, cp))
			{
				return false;
			}
			final String result = AiSocial.acceptPartyInvite(p, cp);
			if (!p.isInParty() || (p.getParty() != cp.getParty()))
			{
				note("не смог пойти за вещью с " + caller.getName() + ": " + result);
				return false;
			}
			AiFarmPack.joined(caller, cp, _bot, now);
			caller.getGroup().startContract(cp, now);
			startContract(p, now);
		}
		final boolean own = (circle == AiFarmPack.Circle.SAME_ITEM) || (circle == AiFarmPack.Circle.SAME_PLACE);
		note("иду с " + caller.getName() + " добывать " + aim.name() + (own ? " - мне там тоже нужно" : circle == AiFarmPack.Circle.CLAN ? " - помогу соклану" : " - помогу"));
		caller.getGroup().note(_bot.getName() + " (" + className(p) + " " + p.getLevel() + ") идёт со мной добывать " + aim.name());
		_bot.getPersona().adjust(caller.getName(), 2, 1, null);
		AiSocial.say(p, ChatType.PARTY, own ? pick("мне оттуда тоже нужно, пошли", "как раз туда собирался, давай вместе", "+ я тоже это собираю") : pick("помогу, иду к тебе", "+ пойдём", "жди, сейчас подойду"));
		return true;
	}

	/** This bot is now in a managed party: a contract of 60-90 minutes (longer for the sociable). */
	void startContract(Player p, long now)
	{
		if (_managed)
		{
			return;
		}
		_managed = true;
		_joinedAt = now;
		_until = now + CONTRACT_MIN_MS + (long) (Rnd.get(0, 1_800_000) * AiBuffs.socialOf(_bot));
		_extensions = 0;
		_soloRateAtJoin = soloRate();
		_partyPct = 0;
		_partyMs = 0;
		_partyDeaths.clear();
		_rejoin = null;
		_seekSince = 0;
		_questCallUntil = 0;
		if (shillien(p) && !AiQuestMates.inPack(p))
		{
			AiQuestMates.callOver(_bot); // ADR-0130: she levels now; a new call for the quest starts afresh after the party.
		}
		_brokenSince = 0;
		_parties++;
		BOARD.remove(key(_bot.getName()));
	}

	/** The best damage dealer leads (a buffer who posted hands the lead over). */
	static void fixLeader(Party party)
	{
		if (party == null)
		{
			return;
		}
		Player best = party.getLeader();
		for (Player m : party.getMembers())
		{
			if (!AiBotManager.getInstance().isBot(m))
			{
				return; // A real player in the party: he decides.
			}
			if (leadScore(m) > (leadScore(best) + (m == party.getLeader() ? 0 : 3)))
			{
				best = m;
			}
		}
		if ((best != null) && (best != party.getLeader()))
		{
			AiSocial.setLeader(party, best);
			final AiBot bot = AiBotManager.getInstance().getBot(best.getName());
			if (bot != null)
			{
				bot.getGroup().note("стал лидером группы (лучший дамагер)");
			}
		}
	}

	/** Back to the party it left for supplies (a ticket of 20 minutes). */
	private boolean rejoin(Player p, long now)
	{
		final AiBot leader = AiBotManager.getInstance().getBot(_rejoin);
		final Player lp = leader == null ? null : leader.getPlayer();
		_rejoin = null;
		if ((lp == null) || !lp.isInParty() || !leader.getGroup().leadsHunt() || (verdictAt(p, lp, now, true).refusal() != null))
		{
			return false;
		}
		final int eta = AiBuffs.etaSeconds(p, lp.getX(), lp.getY(), lp.getZ(), _bot.escapeArrival());
		if ((eta < 0) || (eta > JOIN_ETA_MAX_S))
		{
			return false;
		}
		note("возвращаюсь в группу к " + leader.getName());
		return join(p, leader, now);
	}

	// ---------------------------------------------------------------- contract: stay, ask, leave

	/** Core 05.12: the party / clan are asked for a consumable at most this often. */
	private static final long ASK_SUPPLY_MS = 10 * 60_000L;
	private long _supplyAskedAt;
	/** Core 05.12: this leave is for supplies - the trip is forced when the bot is out of the party. */
	private boolean _supplyRun;

	/**
	 * What makes the bot leave now whatever the benefit (null = nothing). Core 05.12 (user quiz 05.12, round 2): short of a consumable
	 * the fight depends on (shots / arrows, HP potions, the pet's supplies, attack reagents - below {@value AiSupply#PARTY_ASK_MIN} minutes, user
	 * 25.12) it asks the party and the clan to sell it at the reference price or give it; nobody, and less than
	 * {@value AiSupply#PARTY_LEAVE_MIN} minutes left (AiSupply.leavesFor; was an eighth of the stock - up to 90 minutes) - it goes to town by
	 * SoE when the party is not in serious danger (a decision point: the code goes; in danger - it stays for now), and comes back (the
	 * ticket of {@link #leave}).
	 */
	private String urgentAffairs(Player p)
	{
		final AiSupply.Rates rates = _bot.getSupply().rates();
		AiBrain.Snapshot s = AiSocial.snapshot(p, 0, Set.of());
		final AiSupply.Line ask = AiSupply.shortOf(s, rates, AiSupply.PARTY_ASK_MIN);
		if (ask != null)
		{
			final long now = System.currentTimeMillis();
			if ((now - _supplyAskedAt) >= ASK_SUPPLY_MS)
			{
				_supplyAskedAt = now;
				AiSupplyShare.log(_bot, "in a party: enough for " + ask.minutesLeft() + " min - asks its own: " + AiSupply.words(ask));
				if (AiSupplyShare.askShare(_bot, p, ask) > 0)
				{
					s = AiSocial.snapshot(p, 0, Set.of());
				}
			}
		}
		final AiSupply.Line low = AiSupply.leavesFor(s, rates, Math.max(0, s.adena() - s.travelReserve()), s.bank());
		if ((low != null) && p.isInParty() && (humanIn(p.getParty()) == null)) // Core 05.12: with a live player (it helps him) - asking only.
		{
			final boolean danger = AiSupplyShare.partyInDanger(_bot, p);
			final int pick = AiSupply.decide(_bot, new AiSupply.Decision(_bot.getName(), "party short", List.of("сбегать в город по SoE и вернуться в группу", "дотянуть с группой без них"), danger ? 1 : 0, AiSupply.words(low) + (danger ? ", the party is in serious danger" : "")));
			if ((pick == 0) && !danger)
			{
				_supplyRun = true;
				return "кончаются " + AiSupply.name(low.itemId()) + " - сбегаю в город и вернусь";
			}
		}
		// ADR-0107 (owner of this copy 24.12): the last Shadow weapon below 20 minutes - to town for the coupon, by the rules of a supply run.
		final String weapon = p.isInParty() && (humanIn(p.getParty()) == null) && !AiSupplyShare.partyInDanger(_bot, p) ? _bot.getGoals().weaponRunsOut(p) : null;
		if (weapon != null)
		{
			_supplyRun = true;
			return "оружие кончается - сбегаю в город за новым и вернусь";
		}
		if (p.getCurrentLoad() > (p.getMaxLoad() * 0.85))
		{
			return "перегруз - надо в город";
		}
		return null;
	}

	/**
	 * Core 05.12: in a party with a live player the bot never leaves for town (it helps the player) - short of a consumable it asks the
	 * party and the clan (at most once in {@value #ASK_SUPPLY_MS} ms).
	 */
	private void askSupplies(Player p)
	{
		final long now = System.currentTimeMillis();
		if ((now - _supplyAskedAt) < ASK_SUPPLY_MS)
		{
			return;
		}
		final AiBrain.Snapshot s = AiSocial.snapshot(p, 0, Set.of());
		final AiSupply.Line low = AiSupply.shortOf(s, _bot.getSupply().rates(), AiSupply.PARTY_ASK_MIN);
		if (low != null)
		{
			_supplyAskedAt = now;
			AiSupplyShare.askShare(_bot, p, low);
		}
	}

	/** Party XP against solo XP before the party (support classes of 45+ count solo as poor). */
	double benefit(Player p)
	{
		final double party = partyRate();
		double solo = _soloRateAtJoin > 0 ? _soloRateAtJoin : soloRate();
		if (party < 0)
		{
			return 1.2; // Not known yet: going well enough.
		}
		if (isSupport(p) && (p.getLevel() >= SUPPORT_LFG_LEVEL))
		{
			solo = solo > 0 ? solo * 0.4 : -1;
		}
		if (solo <= 0)
		{
			return 1.2;
		}
		return party / solo;
	}

	private void contract(Player p, long now)
	{
		final String urgent = urgentAffairs(p);
		if (AiQuestMates.inPack(p))
		{
			// ADR-0122: a pack for a quest of the 2nd profession - no pay, no benefit, no table: it parts when everybody has passed the step.
			final String over = urgent != null ? urgent : AiQuestMates.packTick(_bot, p, now);
			if (over != null)
			{
				leave(over, false);
			}
			return;
		}
		if (urgent != null)
		{
			leave(urgent, true);
			return;
		}
		if (now < _questCallUntil)
		{
			leave("собрался отряд на мой квест профессии - иду туда", false); // ADR-0130.
			return;
		}
		int deaths;
		synchronized (_partyDeaths)
		{
			deaths = _partyDeaths.size();
		}
		if (deaths >= 3)
		{
			leave("в группе погиб " + deaths + " раза за час - опасно, ухожу", false);
			return;
		}
		if (AiFarmPack.inPack(p))
		{
			// ADR-1008: a pack for an item - no pay, no table: it parts when nobody needs the place any more, or by its time.
			final String over = professionCalls(p) ? "пора делать квест на профессию" : AiFarmPack.packTick(_bot, p, now);
			if (over != null)
			{
				leave(over, false);
			}
			return;
		}
		if ((now >= _nextPayCheck) && noExp())
		{
			final Player human = humanIn(p.getParty());
			if (human != null)
			{
				askHuman(p, human, now);
			}
			else
			{
				askParty(p, now);
			}
			return;
		}
		if ((_questHelpUntil > 0) && (now > _questHelpUntil))
		{
			_questHelpUntil = 0;
			_bot.getQuest().setPartyQuest(false);
			note("помощь с квестом закончилась - качаемся дальше");
			if (p.isInParty())
			{
				fixLeader(p.getParty());
			}
		}
		if ((_questHelpUntil == 0) && (now >= _nextProfCheck))
		{
			_nextProfCheck = now + 60_000;
			if (professionCalls(p))
			{
				// Core 03.12 (user quiz 03.12): from the profession level -1 everything else waits - the party too (unless it helps).
				leave("пора делать квест на профессию", false);
				return;
			}
		}
		final List<Player> mates = membersOf(p);
		if (byTable(mates) && !AiRaid.busy(_bot) && (humanIn(p.getParty()) == null) && AiPartyMix.misplaced(AiPartyMix.unit(p), AiPartyMix.units(mates)))
		{
			leave("с одними магами мне делать нечего - поищу бойцов", false); // ADR-0130.
			_noLfgUntil = _noJoinUntil = now + 60_000;
			return;
		}
		final String broken = byTable(mates) && !AiRaid.busy(_bot) ? AiPartyMix.broken(AiPartyMix.units(mates)) : null;
		if (broken == null)
		{
			_brokenSince = 0;
		}
		else if (_brokenSince == 0)
		{
			_brokenSince = now;
		}
		else if ((now - _brokenSince) > AiPartyMix.BROKEN_MS)
		{
			leave(broken, false); // ADR-0114: nobody came for the one who left.
			return;
		}
		if (now < _until)
		{
			wantMore(p, now, deaths);
			return;
		}
		final long total = now - _joinedAt;
		if (total >= CONTRACT_MAX_TOTAL_MS)
		{
			leave("уже " + (total / 3_600_000) + " ч в группе - пора по своим делам", false);
			return;
		}
		double ratio = benefit(p) + ((AiBuffs.socialOf(_bot) - 0.5) * 0.3);
		final boolean quest = _bot.getQuest().partyRequest() != null;
		if (quest)
		{
			ratio -= 0.2;
		}
		switch (stance(ratio))
		{
			case 1 -> extend(now, "выгодно (" + rate() + ")");
			case -1 -> leave("невыгодно (" + rate() + ")", false);
			default -> bargain(p, now, ratio, quest);
		}
	}

	/** Core 17.11: the party gives this bot no exp over at least 10 hunting minutes. */
	private boolean noExp()
	{
		final double rate = partyRate();
		return (rate >= 0) && (rate < NO_EXP_PCT);
	}

	/** Core 17.11 (user: "x30 the adena a monster of the party's zone drops, an hour"): the price of one more hour. */
	int hourPrice(Player p)
	{
		AiData.Zone zone = null;
		final Player leader = p.isInParty() ? p.getParty().getLeader() : null;
		final AiBot lb = leader == null ? null : AiBotManager.getInstance().getBot(leader.getName());
		if (lb != null)
		{
			zone = lb.getHunt().currentZone();
		}
		if (zone == null)
		{
			zone = _bot.getHunt().currentZone();
		}
		double perKill = zone == null ? 0 : AiData.zoneAdenaPerKill(zone.id());
		if (perKill <= 0)
		{
			perKill = p.getLevel() * p.getLevel() * 4.0; // The 17.11 log: a Lv 40-59 monster gave ~12 000 adena (Lv 55: 12 100).
		}
		return AiBuffs.round50((int) Math.min(Integer.MAX_VALUE / 2, perKill * PAY_KILLS));
	}

	/**
	 * Core 17.11 (user quiz "by the role and the speed"): do the others need this bot? The only healer / buffer / tank of the party,
	 * or one of three damage dealers or fewer (without it the party kills 30%+ slower).
	 */
	static boolean needed(Player p, Party party)
	{
		if (heals(p) && (count(party, AiGroup::heals) == 1))
		{
			return true;
		}
		if (isBuffer(p) && (count(party, AiGroup::isBuffer) == 1))
		{
			return true;
		}
		if (isTank(p) && (count(party, AiGroup::isTank) == 1))
		{
			return true;
		}
		return !isSupport(p) && (count(party, m -> !isSupport(m)) <= 3);
	}

	/** Core 17.11: the bots of the party pay the hour in equal shares if they need this bot, else they let it go. */
	private void askParty(Player p, long now)
	{
		final Party party = p.getParty();
		if (party == null)
		{
			return; // Core 26.11b (error0 26.11 20:49-20:50, Elard every ~20 s): the party broke up between the check and the ask.
		}
		final int price = hourPrice(p);
		AiSocial.say(p, ChatType.PARTY, pick("Соратники, в этих землях я не становлюсь сильнее. Останусь с отрядом ещё на час за " + price + " адены - решайте.", "Здесь моя сила не растёт. Час моего меча и магии - " + price + " адены, или я ухожу своей дорогой.", "Не прибавляю я тут в мастерстве. Заплатите " + price + " адены за час - останусь, нет - распрощаемся."));
		final List<Player> payers = new ArrayList<>();
		for (Player m : party.getMembers())
		{
			if ((m != p) && AiBotManager.getInstance().isBot(m) && !m.isDead() && !AiCompanion.serving(m.getName())) // Companion (09.12, owner quiz): on service she pays no bot's hour.
			{
				payers.add(m);
			}
		}
		if (payers.isEmpty() || !needed(p, party))
		{
			final Player answerer = payers.isEmpty() ? null : payers.get(0);
			if (answerer != null)
			{
				ThreadPool.schedule(() -> AiSocial.say(answerer, ChatType.PARTY, pick("Справимся и без тебя. Ступай с миром.", "Наш отряд выстоит и так. Доброй дороги.", "Платить не станем - сила у нас есть. Прощай.")), 2500);
			}
			_nextPayCheck = now + PAID_HOUR_MS;
			ThreadPool.schedule(() -> leave("без опыта в группе, платить за час (" + price + ") отказались - справятся без меня", false), 5000);
			return;
		}
		final int share = (int) Math.ceil(price / (double) payers.size());
		int got = 0;
		final StringBuilder who = new StringBuilder();
		for (Player m : payers)
		{
			final int paid = transfer(m, p, (int) Math.min(share, m.getAdena() / 2));
			if (paid > 0)
			{
				got += paid;
				who.append(who.length() == 0 ? "" : ", ").append(m.getName()).append(' ').append(paid);
				final AiBot mb = AiBotManager.getInstance().getBot(m.getName());
				if (mb != null)
				{
					mb.getGroup().note("скинулся " + paid + " адены, чтобы " + _bot.getName() + " остался в группе (без него не справимся)");
				}
			}
		}
		if (got < (price * 0.8))
		{
			_nextPayCheck = now + PAID_HOUR_MS;
			final int sum = got;
			ThreadPool.schedule(() -> leave("без опыта в группе, собрали только " + sum + " из " + price + " - ухожу", false), 3000);
			return;
		}
		final Player first = payers.get(0);
		ThreadPool.schedule(() -> AiSocial.say(first, ChatType.PARTY, pick("Без тебя нам не выстоять. Держи, отряд скинулся.", "Ты нужен отряду. Вот плата - оставайся.", "Мы собрали, сколько просил. Не уходи.")), 2500);
		_nextPayCheck = now + PAID_HOUR_MS;
		_until = Math.max(_until, now + PAID_HOUR_MS);
		_partyPct = 0;
		_partyMs = 0;
		note("без опыта в группе - отряд заплатил " + got + " за час (" + who + ")");
	}

	/**
	 * Core 17.11 (user quiz): a live player in the party - asked softly for half the hour, paid by a trade (onPaid). No payment within
	 * {@value #HUMAN_PAY_WAIT_MS} ms - the first time the bot stays {@value #HUMAN_FREE_MS} ms for free, the next time it goes.
	 */
	private void askHuman(Player p, Player human, long now)
	{
		if (_humanAsked > 0)
		{
			if ((now - _humanAskedAt) < HUMAN_PAY_WAIT_MS)
			{
				return; // Waiting for the trade.
			}
			_humanAsked = 0;
			if (_humanAsks <= 1)
			{
				AiSocial.whisper(p, human, pick("Ладно, побуду рядом ещё полчаса просто так - ради тебя.", "Не беда. Ещё полчаса мой клинок с тобой, без платы.", "Хорошо, полчаса ещё постою за тебя даром."));
				_nextPayCheck = now + HUMAN_FREE_MS;
				_partyPct = 0;
				_partyMs = 0;
				note("без опыта рядом с " + human.getName() + " - не заплатил, остаюсь ещё 30 мин бесплатно");
				return;
			}
			AiSocial.whisper(p, human, pick("Прости, друг, мне пора искать свою дорогу. Удачи тебе.", "Мне нужно расти в силе, а здесь не выходит. Прощай и береги себя.", "Пойду своей тропой. Позови, если будет нужна помощь."));
			_nextPayCheck = now + PAID_HOUR_MS;
			if (_managed)
			{
				leave("без опыта рядом с " + human.getName() + " - дважды без платы, ухожу", false);
			}
			else
			{
				note("ушёл из группы " + human.getName() + ": без опыта, дважды без платы");
				AiSocial.leaveParty(p);
			}
			return;
		}
		final int price = AiBuffs.round50((int) (hourPrice(p) * HUMAN_PAY_SHARE));
		_humanAsked = price;
		_humanAskedAt = now;
		_humanAsks++;
		AiSocial.whisper(p, human, pick("Друг, в этих землях я совсем не расту в силе. Если поддержишь меня " + price + " аденой (передай обменом), останусь с тобой ещё на час.", "Здесь мне не прибавляется опыта. За " + price + " адены (обменом) пробуду с тобой ещё час - а нет, так полчаса побуду и так.", "Мне тут не растёт мастерство. Поможешь " + price + " аденой через обмен - останусь на час."));
		note("без опыта рядом с " + human.getName() + " - попросил " + price + " за час (половина цены, обменом)");
	}

	/** Core 17.11: a live player's trade - the payment for the hour (at least 80% of the asked sum). */
	boolean onPaid(Player from, String gift)
	{
		if ((from == null) || (gift == null) || (_humanAsked <= 0))
		{
			return false;
		}
		final java.util.regex.Matcher m = ADENA_GIFT.matcher(gift);
		if (!m.find() || (Integer.parseInt(m.group(1)) < (_humanAsked * 0.8)))
		{
			return false;
		}
		final Player p = _bot.getPlayer();
		final long now = System.currentTimeMillis();
		_humanAsked = 0;
		_humanAsks = 0;
		_nextPayCheck = now + PAID_HOUR_MS;
		_partyPct = 0;
		_partyMs = 0;
		if (_managed)
		{
			_until = Math.max(_until, now + PAID_HOUR_MS);
		}
		if (p != null)
		{
			AiSocial.whisper(p, from, pick("Благодарю. Ещё час я с тобой.", "Спасибо, друг. Час мой - твой.", "Принято с благодарностью. Идём дальше вместе."));
		}
		note(from.getName() + " заплатил " + m.group(1) + " адены за час со мной");
		return true;
	}

	/** Core 17.11: adena from a member to the bot, the core's own item transfer (the party stands together). */
	private static int transfer(Player from, Player to, int amount)
	{
		if ((amount <= 0) || (from.getAdena() < amount) || from.isProcessingTransaction() || to.isProcessingTransaction())
		{
			return 0;
		}
		final org.l2jmobius.gameserver.entity.item.instance.Item adena = from.getInventory().getAdenaInstance();
		if (adena == null)
		{
			return 0;
		}
		final long before = to.getAdena();
		from.transferItem(org.l2jmobius.gameserver.entity.item.enums.ItemProcessType.TRANSFER, adena.getObjectId(), amount, to.getInventory(), to);
		return (int) Math.max(0, to.getAdena() - before);
	}

	/**
	 * Core 17.11: the bot in a live player's party (not a party the bots made): the XP minutes are counted from the moment it joined
	 * and the "no exp" check asks the player softly (askHuman).
	 */
	private void humanPartyTick(Player p, Player human, long now)
	{
		final int key = System.identityHashCode(p.getParty());
		if (key != _humanPartyKey)
		{
			_humanPartyKey = key;
			_partyPct = 0;
			_partyMs = 0;
			_humanAsked = 0;
			_humanAsks = 0;
			_nextPayCheck = now;
			return;
		}
		if ((now >= _nextPayCheck) && noExp())
		{
			askHuman(p, human, now);
		}
	}

	/**
	 * Core 17.11 (user quiz): a live player passes a hunting bot of his level - the bot invites him into its party in the open chat
	 * (50%; a bot once per {@value #INVITE_HUMAN_BOT_GAP_MS} ms, the player at most once per {@value #INVITE_HUMAN_ANY_GAP_MS} ms).
	 */
	private void inviteHuman(Player p, long now)
	{
		if ((now < _nextHumanInvite) || p.isInsideZone(ZoneId.PEACE) || (p.isInParty() && (!p.getParty().isLeader(p) || (p.getParty().getMemberCount() >= placeMax(p)))))
		{
			return;
		}
		for (Player h : org.l2jmobius.gameserver.entity.World.getVisibleObjectsInRange(p, Player.class, INVITE_HUMAN_RANGE, h -> !AiBotManager.getInstance().isBot(h) && !h.isDead() && !h.isInParty() && !h.isInsideZone(ZoneId.PEACE) && !AiSocial.hitBy(p, h)))
		{
			if (Math.abs(h.getLevel() - p.getLevel()) > band(h, p))
			{
				continue;
			}
			final Long last = HUMAN_INVITED_AT.get(key(h.getName()));
			if ((last != null) && ((now - last) < INVITE_HUMAN_ANY_GAP_MS))
			{
				return;
			}
			_nextHumanInvite = now + INVITE_HUMAN_BOT_GAP_MS;
			HUMAN_INVITED_AT.put(key(h.getName()), now);
			if (Rnd.nextDouble() >= INVITE_HUMAN_CHANCE)
			{
				return;
			}
			AiSocial.say(p, ChatType.GENERAL, pick(h.getName() + ", вижу, и ты ищешь здесь добычу. Пойдём одним отрядом - вдвоём вернее.", h.getName() + ", путь твой лежит туда же, куда и мой. Присоединишься к отряду?", "Эй, " + h.getName() + "! Чем бродить поодиночке, давай охотиться вместе. Зову в отряд."));
			final String why = AiSocial.invite(p, h);
			note("позвал " + h.getName() + " в группу" + (why == null ? "" : " - не вышло: " + why));
			return;
		}
	}

	/** The leader of a small party posts for one more (a support when the party has none) - not every time. */
	private void wantMore(Player p, long now, int deaths)
	{
		if (AiSignsCrew.gathering(_bot.getName()))
		{
			if (leadsHunt() && !BOARD.containsKey(key(_bot.getName())))
			{
				post(p, now, AiSignsCrew.WHY); // ADR-0101: the crew post stays up while the crew gathers (AiSignsCrew.readiness).
			}
			return;
		}
		if (leadsHunt() && byTable(membersOf(p)))
		{
			// ADR-0114: the table says whom the party lacks; asked again soon - the mana help and the healers are few.
			final String wants = lacks(p);
			if ((wants != null) && ((now - _postedAt) >= NEED_GAP_MS) && !BOARD.containsKey(key(_bot.getName())))
			{
				post(p, now, (_gather != null ? "собираю группу в " + _gather.name() + ", " : "в группу ") + "нужен: " + wants);
			}
			else if (wants == null)
			{
				BOARD.remove(key(_bot.getName()));
			}
			return;
		}
		if (!leadsHunt() || ((now - _postedAt) < POST_GAP_MS) || BOARD.containsKey(key(_bot.getName())))
		{
			return;
		}
		final AiBuffs.Party0 party = AiBuffs.Party0.of(p);
		final List<Player> members = membersOf(p);
		final String missing = missingRole(members);
		// Core 17.11 (user quiz): roles first - a healer, a buffer; a tank only when it does not go well without one (deaths).
		final int room = roomOf(members);
		final boolean youngParty = room < MAX_MEMBERS; // ADR-0087: below 20 nobody is a healer or a buffer yet - no role is asked for.
		final String need = youngParty ? null : "healer".equals(missing) ? "лекарь" : "buffer".equals(missing) ? "баффер" : ("tank".equals(missing) && (deaths > 0)) ? "танк" : null;
		// Core 03.12 (user quiz 03.12): a party looks for more up to the full 9 (was: 4 and no more posts). ADR-0087: a young one - up to
		// five, and it always asks (the owner: "to group up as early as possible").
		if ((need == null) && ((party.size() >= room) || (!youngParty && (deaths == 0) && (Rnd.nextDouble() > (0.5 * AiBuffs.socialOf(_bot))))))
		{
			_postedAt = now; // Asked itself; not again for a while.
			return;
		}
		if (members.size() >= (("лекарь".equals(need) || "баффер".equals(need)) ? MAX_WITH_SUPPORT : room))
		{
			_postedAt = now;
			return;
		}
		post(p, now, need != null ? "в группу нужен " + need : "в группу нужен ещё человек");
	}

	/** The contract decision on the benefit: 1 = stay, 0 = ask something to stay, -1 = leave. */
	static int stance(double ratio)
	{
		return ratio >= 1.1 ? 1 : ratio < 0.8 ? -1 : 0;
	}

	/** Adena asked for one more hour in the party. */
	static int stayPrice(int level, double greed)
	{
		return AiBuffs.round50(level * level * 8 * (0.6 + greed));
	}

	private String rate()
	{
		final double party = partyRate();
		final double solo = _soloRateAtJoin > 0 ? _soloRateAtJoin : soloRate();
		return "в пати " + (party < 0 ? "?" : String.format(Locale.ROOT, "%.1f", party)) + "%/ч, соло " + (solo < 0 ? "?" : String.format(Locale.ROOT, "%.1f", solo)) + "%/ч";
	}

	private void extend(long now, String why)
	{
		final long more = 1_800_000 + Rnd.get(0, 1_800_000);
		_until = Math.min(_joinedAt + CONTRACT_MAX_TOTAL_MS, now + more);
		_extensions++;
		note("остаюсь в группе ещё ~" + (more / 60_000) + " мин: " + why);
	}

	/**
	 * So-so benefit: the bot asks for something to stay - supplies when it runs short, help with its quest when it has one, a
	 * buff from a member who knows some, else adena (haggled). The leader pays (or the member who gains most when the bot leads).
	 */
	private void bargain(Player p, long now, double ratio, boolean quest)
	{
		final Party party = p.getParty();
		if (party == null)
		{
			return; // ADR-1006: the party broke up between the contract's check and here (NullPointerException, 17 times a night for one bot).
		}
		AiBot payer = null;
		double payerGain = -1;
		for (Player m : party.getMembers())
		{
			if (m == p)
			{
				continue;
			}
			final AiBot b = AiBotManager.getInstance().getBot(m.getName());
			if ((b == null) || !b.getGroup().isManaged() || AiCompanion.serving(b))
			{
				continue; // Companion (09.12, owner quiz): on service she pays no bot's bargain.
			}
			final double gain = (party.isLeader(m) ? 10 : 0) + b.getGroup().benefit(m);
			if (gain > payerGain)
			{
				payer = b;
				payerGain = gain;
			}
		}
		if (payer == null)
		{
			leave("некому платить за продление", false);
			return;
		}
		final Player pp = payer.getPlayer();
		final double myValue = (isSupport(p) ? 2.0 : 1.0) * (party.getMemberCount() <= 2 ? 1.5 : 1.0);
		final double payerBenefit = payer.getGroup().benefit(pp);
		final String who = payer.getName();
		// 1. Supplies.
		final int potion = p.getInventory().getInventoryItemCount(1061, -1) + p.getInventory().getInventoryItemCount(1060, -1);
		if ((potion < 10) && (pp.getInventory().getInventoryItemCount(1061, -1) >= 40))
		{
			if (payerBenefit >= 0.9)
			{
				_collect = new Collect(who, 1061, 20, now);
				extend(now, "за 20 банок от " + who);
				payer.getGroup().note("дал банки " + _bot.getName() + ", чтобы остался в группе");
				return;
			}
		}
		// 2. Help with its quest: the party goes to the quest for half an hour, this bot leads.
		if (quest && (payerBenefit >= 1.0) && !isSupport(p))
		{
			_questHelpUntil = now + QUEST_HELP_MS;
			_bot.getQuest().setPartyQuest(true);
			AiSocial.setLeader(party, p);
			extend(now, "за помощь с квестом (" + who + " согласился, полчаса на мой квест)");
			payer.getGroup().note("согласился помочь " + _bot.getName() + " с квестом, чтобы он остался");
			return;
		}
		// 3. A buff the payer knows and does not cast for the party by itself.
		final List<Skill> buffs = AiBuffs.sellable(pp, p, true);
		if (!buffs.isEmpty() && !payer.getGroup().buffsParty() && (payerBenefit >= 0.9))
		{
			payer.getGroup()._buffPromiseUntil = _until = now + 1_800_000 + Rnd.get(0, 1_800_000);
			_extensions++;
			note("остаюсь в группе, если " + who + " будет бафать (" + AiBuffs.names(buffs) + ")");
			payer.getGroup().note("обещал бафать " + _bot.getName() + ", чтобы он остался");
			return;
		}
		// 4. Adena, haggled: the bot sells its time.
		final int ask = stayPrice(p.getLevel(), AiBuffs.greedOf(_bot));
		final int limit = (int) Math.min(AiBuffs.budget(pp) * 0.8, ask * myValue * payerBenefit * (1.2 - (AiBuffs.greedOf(payer) * 0.5)));
		final AiBuffs.Haggle h = AiBuffs.haggleStay(ask, AiBuffs.greedOf(_bot), AiBuffs.greedOf(payer), Math.max(0, limit));
		final StringBuilder talk = new StringBuilder();
		for (String[] l : h.lines())
		{
			talk.append(talk.length() == 0 ? "" : " / ").append("S".equals(l[0]) ? _bot.getName() : who).append(": ").append(l[1]);
		}
		if (AiSocial.realPlayerNear(p, 1500))
		{
			speak(p, pp, h.lines());
		}
		if (h.price() > 0)
		{
			_collect = new Collect(who, 57, h.price(), now);
			extend(now, "за " + h.price() + " адены от " + who + " (" + talk + ")");
			payer.getGroup().note("доплатил " + h.price() + " адены " + _bot.getName() + ", чтобы остался в группе");
			return;
		}
		leave("не договорились о продлении с " + who + " (" + talk + ")", false);
	}

	/** The haggle near a real player: the first line from where they stand, then the asker comes up and they talk on (ADR-0123). */
	private void speak(Player asker, Player payer, List<String[]> lines)
	{
		AiSocial.sayNear("S".equals(lines.get(0)[0]) ? asker : payer, lines.get(0)[1]);
		AiApproach.start(_bot, payer, AiBotManager.TALK_RANGE, true, near -> speakOn(asker, payer, lines.subList(1, lines.size())));
	}

	/** The rest of the haggle, line by line: aloud side by side, in the party chat when they did not come together. */
	private static void speakOn(Player asker, Player payer, List<String[]> lines)
	{
		long delay = 1500;
		for (String[] l : lines)
		{
			final Player who = "S".equals(l[0]) ? asker : payer;
			final String text = l[1];
			ThreadPool.schedule(() ->
			{
				if (asker.calculateDistance3D(payer) <= AiBotManager.TALK_RANGE)
				{
					AiSocial.sayNear(who, text);
				}
				else if (who.isInParty())
				{
					AiSocial.say(who, ChatType.PARTY, text);
				}
			}, delay);
			delay += Rnd.get(2500, 4500);
		}
	}

	/** Leaves the party; {@code supplies} gives a ticket to come back after the town. */
	void leave(String why, boolean supplies)
	{
		final Player p = _bot.getPlayer();
		final String leader = (p != null) && p.isInParty() && (p.getParty().getLeader() != null) ? p.getParty().getLeader().getName() : null;
		final Party party = (p != null) && p.isInParty() ? p.getParty() : null;
		if (p != null)
		{
			if (p.isInParty())
			{
				AiSocial.say(p, ChatType.PARTY, supplies && _supplyRun ? pick("кончаются припасы - сбегаю в город, скоро вернусь", "метнусь в город за припасами и назад", "ща закуплюсь и вернусь, не теряйте") : pick("я пошёл, спасибо за пати", "всё, я ливаю, удачи", "мне пора, спс"));
			}
			if (p.isInParty())
			{
				AiSocial.leaveParty(p);
			}
		}
		end(why, false);
		if (supplies && (leader != null) && !leader.equalsIgnoreCase(_bot.getName()))
		{
			_rejoin = leader;
			_rejoinUntil = System.currentTimeMillis() + 1_800_000; // Core 05.12: 30 min - SoE, the shops and the road back.
		}
		if ((party != null) && (party.getMemberCount() > 1) && !AiQuestMates.packParty(party)) // ADR-0122: a quest pack is led by the one who needs the step.
		{
			fixLeader(party);
		}
		if (_supplyRun)
		{
			_supplyRun = false;
			_bot.getGoals().forceTrip(); // Core 05.12: out of the party for supplies - the trip now (SoE, the shops), then the ticket back.
		}
	}

	/** The managed party is over for this bot: back to its own hunt, cooldowns against looping. */
	private void end(String why, boolean dissolved)
	{
		if (!_managed)
		{
			return;
		}
		_managed = false;
		if (AiQuestMates.wasInPack(_bot))
		{
			AiQuestMates.left(_bot);
			_bot.getQuest().setPartyQuest(false);
		}
		AiFarmPack.left(_bot);
		final long now = System.currentTimeMillis();
		_noLfgUntil = now + AFTER_PARTY_MS;
		_noJoinUntil = now + 600_000;
		final Player me = _bot.getPlayer();
		if ((me != null) && (me.getLevel() >= YOUNG_BELOW) && (dissolved || shillien(me)))
		{
			_noLfgUntil = _noJoinUntil = now + 60_000; // ADR-0114: not its own wish to be alone - it looks again soon.
		}
		_seekSince = 0;
		_targetRoll = Rnd.nextDouble();
		_chase = null;
		_waitSince = 0;
		_collect = null;
		_buffPromiseUntil = 0;
		if (_questHelpUntil > 0)
		{
			_questHelpUntil = 0;
			_bot.getQuest().setPartyQuest(false);
		}
		synchronized (_fails)
		{
			_fails.clear(); // A fresh start solo.
		}
		synchronized (_kills)
		{
			_killCount = 0;
		}
		final AiGoals goals = _bot.getGoals();
		final String modePlayer = goals.getModePlayer();
		if ((goals.getMode() == AiGoals.Mode.ASSIST) && !goals.hasStep() && ((modePlayer == null) || (AiBotManager.getInstance().getBot(modePlayer) != null)))
		{
			goals.setMode(AiGoals.Mode.HUNT, null); // Assisted the party leader (a bot), not a real player.
		}
		note((dissolved ? "группа распалась" : "вышел из группы: " + why) + " (" + ((now - _joinedAt) / 60_000) + " мин, " + rate() + ")");
	}

	void onDespawn()
	{
		AiQuestMates.forget(_bot);
		AiFarmPack.forget(_bot);
		AiSwap.forget(_bot);
		BOARD.remove(key(_bot.getName()));
		_segment.close(_bot.getName(), System.currentTimeMillis());
		if (_managed)
		{
			leave("ушёл из игры", false);
		}
	}

	// ---------------------------------------------------------------- the model, the panel

	String promptLine()
	{
		final Player p = _bot.getPlayer();
		if (p == null)
		{
			return "";
		}
		if (_managed && p.isInParty())
		{
			final long now = System.currentTimeMillis();
			return "Группа (сам собрал/вступил): " + _status + ", в группе " + ((now - _joinedAt) / 60_000) + " мин, договорился ещё на " + Math.max(0, (_until - now) / 60_000) + " мин; " + rate() + ".";
		}
		final Post post = BOARD.get(key(_bot.getName()));
		return post != null ? "Ищешь группу: " + post.why() + "." : "";
	}

	String panelLine()
	{
		final Player p = _bot.getPlayer();
		final StringBuilder sb = new StringBuilder();
		final long now = System.currentTimeMillis();
		if (_managed)
		{
			sb.append(_status).append("; ").append((now - _joinedAt) / 60_000).append(" мин, контракт ещё ").append(Math.max(0, (_until - now) / 60_000)).append(" мин, продлений ").append(_extensions);
		}
		else
		{
			final String why = p == null ? null : wish(struggle(p), p.getLevel());
			sb.append(why == null ? "соло ок" : "хочет пати: " + why);
		}
		sb.append("; ").append(rate()).append("; смертей ").append(_deaths).append(", побегов ").append(_flees).append(", медиана убийства ").append(medianKill() / 1000).append(" с; групп ").append(_parties);
		if (!_last.isEmpty())
		{
			sb.append("; последнее: ").append(_last);
		}
		return sb.toString();
	}

	static List<String> panelBoard()
	{
		final List<String> list = new ArrayList<>();
		for (Post post : BOARD.values())
		{
			list.add("LFG " + post.owner() + " Lv" + post.level() + " " + post.cls() + " @ " + post.place() + " - " + post.why());
		}
		final Set<Party> seen = new java.util.HashSet<>();
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player p = bot.getPlayer();
			if ((p == null) || !bot.getGroup().isManaged() || !p.isInParty() || !seen.add(p.getParty()))
			{
				continue;
			}
			final StringBuilder sb = new StringBuilder("Пати " + p.getParty().getLeader().getName() + ":");
			for (Player m : p.getParty().getMembers())
			{
				sb.append(' ').append(m.getName()).append('(').append(m.getLevel()).append(' ').append(className(m)).append(')');
			}
			list.add(sb.toString());
		}
		return list;
	}
}
