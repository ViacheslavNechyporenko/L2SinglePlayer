/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0089 (owner report and quiz 20.12): the gathering of a clan raid - how long it waits and with how many it goes, who is out of
 * the count, the parties at the rally, a live player on a free seat. No core calls: getters of Player / Party / Clan, the bots' own
 * methods; the raid itself (phases, the fight, the loot) stays in AiRaid.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.groups.Party;

/**
 * Owner 20.12: "they wait too long" (the raid of ShieldsOfWillow stood 20 minutes with 7-8 of 9 and broke up; a member that gave up
 * the road was still counted), "nobody sent me a party", "I thought they had long been in a party".
 * <ul>
 * <li><b>The wait</b> (quiz 20.12: "6 minutes, from 7 of 9; they go at once - quick shopping and to the rally"): everybody at the rally
 * - at once; after {@value #GATHER_MS} ms - with {@value #ABSENT_PER_SQUAD} missing a squad at most and a tank and a healer present,
 * else the raid is off ({@link #rule}). The shopping before the road gets the first {@value #PREP_MS} ms only.</li>
 * <li><b>The count</b>: a member that left the raid (no road, offline) is out of it at the next look ({@link #drop}); in the first
 * {@value #REFILL_MS} ms its seat is offered to another free bot of the clan; at the start the absent are dropped - no share of the
 * loot for them.</li>
 * <li><b>The parties</b> are made at the rally from the first look, not at the start: those who stand there are in the party of
 * their squad ({@link #party}).</li>
 * <li><b>A live player</b> (quiz 20.12: "taken on a free seat"): he asks («можно с вами», «дайте пати») or invites a raid bot - the
 * squad's head invites him when there is a seat, or the seat of one who is far away after {@value #REFILL_MS} ms; no seat - told
 * so and remembered until the start ({@link #liveJoin}). A raid bot never joins his party.</li>
 * </ul>
 */
final class AiRaidGather
{
	/** The gathering of a raid waits this long (ms; was 20 min) - then it goes with those who came, or is off. */
	static final long GATHER_MS = 6 * 60_000L;
	/** A minor epic gathers by its own hour; without it - this long at most (ms; as before ADR-0089: 20 + 10 min). */
	static final long EPIC_LATE_MS = 30 * 60_000L;
	/** The purchases before the road (resurrection scrolls, consumables) get this much of the gathering (ms). */
	static final long PREP_MS = 3 * 60_000L;
	/** A seat freed this early is offered to another bot of the clan; after it - a live player may get the seat of one far away (ms). */
	static final long REFILL_MS = 2 * 60_000L;
	/** A squad of 9 goes with 7: this many may be missing a squad when the time is up. */
	static final int ABSENT_PER_SQUAD = 2;
	/** At the rally: this close to its point (game units, 2D - as the gathering always counted). */
	static final int AT_RALLY = 700;
	/** Owner 28.12: every member waits on a place of its own round the rally point - this far from it (well inside {@value #AT_RALLY}). */
	static final int SPOT_MIN = 60;
	static final int SPOT_MAX = 300;
	/** The own place is looked for from this near the rally; farther - the road leads to the point itself. */
	static final int SPOT_FROM = 1500;
	/** A member farther than this from the rally is "far away" (game units). */
	static final int FAR = 3000;
	/** A live player is invited when this close to the squad's head (game units). */
	static final int LIVE_NEAR = 1500;
	/** The invitation window is sent to one live player once in this long (ms). */
	static final long LIVE_INVITE_GAP_MS = 45_000L;

	private static final List<String> JOIN_WORDS = List.of("можно с вами", "можно к вам", "можно мне с вами", "можно мне к вам", "можно я с вами", "можно присоединиться", "хочу с вами", "я с вами", "возьмите меня", "возьмите в пати", "возьмите с собой", "возьмете меня", "возьмешь меня", "примите в пати", "примите меня", "дайте пати", "дай пати", "кинь пати", "киньте пати", "кинь пт", "дайте пт", "пати дайте", "пати дай", "пати кинь", "пати плз", "инвайт", "mozhno s vami", "mozhno k vam", "vozmite menya", "daite pati", "dajte pati", "dai pati", "kin pati", "kinte pati", "can i join", "may i join", "invite me", "invite pls", "inv pls", "party pls", "pt pls", "take me");
	private static final List<String> RAID_WORDS = List.of("рб", "рейд", "рейда", "рейде", "босс", "босса", "владыку", "владыка", "rb", "raid", "boss");

	/** What the gathering does now. */
	enum Go
	{
		WAIT,
		GO,
		FAIL
	}

	private AiRaidGather()
	{
	}

	// ---------------------------------------------------------------- the rules (pure)

	/** With how many of {@code full} the raid still goes when the time is up. */
	static int need(int full, int squads)
	{
		// ADR-1007 (owner quiz 30.12: "6 at least"): never fewer than SMALL_SQUAD at the rally (all of a raid smaller than that).
		return Math.max(1, Math.max(Math.min(full, SMALL_SQUAD), full - (ABSENT_PER_SQUAD * Math.max(1, squads))));
	}

	/** ADR-1007 (owner quiz 30.12: "if 6 did not gather in 15 minutes - called off or another boss"): a raid too few waits this long in all (ms). */
	static final long LONG_GATHER_MS = 15 * 60_000L;

	// ADR-1007 (owner 30.12, by roles): the gear a raid asks of a member.

	/** A tank this many levels above a boss with guards goes in armor one grade lower and opens with Ultimate Defense (owner: "more than 3-5 levels"). */
	static final int TANK_GUARD_MARGIN = 4;
	/** A tank this many levels above a boss that hits with magic wears jewels one grade lower (owner: "5 and more levels"). */
	static final int JEWEL_MARGIN = 5;
	/** "Most of" five pieces (owner: "the greater part of the armor of its grade"). */
	static final int MOST = 3;

	/** How many of {@code grades} (0 - no grade, 1 - D ...; -1 - an empty slot) are of the grade {@code need} or better. */
	static int atGrade(int[] grades, int need)
	{
		int n = 0;
		for (int g : grades)
		{
			if (g >= need)
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * The gear gate of one member (owner 30.12, 01.01.2027): a healer, a buffer, a recharger and a summoner go in what they have; a damage
	 * dealer needs the weapon of the boss's grade (a Shadow one is fine) and the body armor of it; the tank needs the weapon, the body and
	 * most of its armor of that grade - the armor one grade lower against a boss with guards {@value #TANK_GUARD_MARGIN}+ levels below it -
	 * and, against a boss that hits with magic, most of its jewels of that grade (one lower {@value #JEWEL_MARGIN}+ levels above the boss).
	 * @param need the grade the boss asks (AiRaid.neededGrade; 0 - none)
	 * @param free a healer, a buffer or a summoner
	 * @param weapon the grade of the weapon the member fights with (-1 - none)
	 * @param armor the grades of the chest, the legs (the chest's again under a full armor), the helmet, the gloves, the boots
	 * @param jewels the grades of the necklace, the earrings, the rings
	 * @param above the member's level minus the boss's
	 */
	static boolean gearFits(int need, boolean tank, boolean free, int weapon, int[] armor, int[] jewels, boolean guards, boolean magic, int above)
	{
		if ((need <= 0) || free)
		{
			return true;
		}
		// ADR-1011 (owner quiz 01.01.2027: "dressed and above the boss" - the weapon and the body armor of the boss's grade): the chest and
		// the legs (the chest again under a full armor) are asked of a damage dealer too, the weapon - of the tank too.
		if (!tank)
		{
			return (weapon >= need) && bodyAt(armor, need);
		}
		final int armorNeed = udOpening(guards, above) ? need - 1 : need;
		if ((weapon < need) || ((armorNeed > 0) && ((atGrade(armor, armorNeed) < MOST) || !bodyAt(armor, armorNeed))))
		{
			return false;
		}
		final int jewelNeed = above >= JEWEL_MARGIN ? need - 1 : need;
		return !magic || (jewelNeed <= 0) || (atGrade(jewels, jewelNeed) >= MOST);
	}

	/** ADR-1011: the body armor - the chest and the legs, the first two of {@code armor} - is of the grade or better. */
	static boolean bodyAt(int[] armor, int need)
	{
		return (armor.length >= 2) && (armor[0] >= need) && (armor[1] >= need);
	}

	/** Owner 30.12: against a boss with guards well below it the tank starts with Ultimate Defense and its aggression skill. */
	static boolean udOpening(boolean guards, int above)
	{
		return guards && (above >= TANK_GUARD_MARGIN);
	}

	// ADR-1007 (owner quiz 30.12: "from 6 bots"): a squad of a plain raid boss need not be a full party.

	/** The fewest bots of a squad against a plain raid boss (owner quiz 30.12); a minor epic keeps full parties. */
	static final int SMALL_SQUAD = 6;

	/** The fewest bots a squad of {@code seats} seats is made of: all of them on a minor epic, {@value #SMALL_SQUAD} (or the seats, if fewer) else. */
	static int minSeats(int seats, boolean epic)
	{
		return epic ? seats : Math.min(seats, SMALL_SQUAD);
	}

	/** A squad smaller than a full party of {@code full} takes only a boss not above its bots' average level. */
	static boolean smallSquadFits(int size, int full, int bossLevel, double avg)
	{
		return (size >= full) || (bossLevel <= avg);
	}

	/**
	 * The gathering, one look.
	 * @param here the bots of the raid at the rally
	 * @param full the bots of the raid
	 * @param waitedMs how long the gathering lasts
	 * @param epic a minor epic of all the clans: it starts by its own hour ({@code epicStart}), not when everybody came
	 * @param tank a tank is among those at the rally
	 * @param healer a healer is among those at the rally
	 */
	static Go rule(int here, int full, int squads, long waitedMs, boolean epic, boolean epicStart, boolean tank, boolean healer)
	{
		return rule(here, full, full, squads, waitedMs, epic, epicStart, tank, healer);
	}

	/**
	 * ADR-0090 (owner quiz 20.12, round 2): as above, the bar counted from {@code called} - the bots the call took; {@code full} is who is
	 * left in the raid after the drops. Everybody left came and they are enough - at once; too few - the gathering waits its time out (a
	 * freed seat may be taken again) and fails.
	 */
	static Go rule(int here, int full, int called, int squads, long waitedMs, boolean epic, boolean epicStart, boolean tank, boolean healer)
	{
		if (full <= 0)
		{
			return Go.FAIL;
		}
		final boolean enough = here >= need(Math.max(full, called), squads);
		if (epic ? (!epicStart && (waitedMs <= EPIC_LATE_MS)) : (((waitedMs <= GATHER_MS) && !((here >= full) && enough)) || (!enough && (waitedMs <= LONG_GATHER_MS))))
		{
			return Go.WAIT; // ADR-1007: too few after GATHER_MS - the raid waits on (a freed seat may be taken) till LONG_GATHER_MS.
		}
		return enough && tank && healer ? Go.GO : Go.FAIL;
	}

	// ADR-0090: a "young" boss (below YOUNG_BOSS, where the grade gate of the raid does not reach) is taken only by a squad well above it.

	/** A boss below this level is young. */
	static final int YOUNG_BOSS = 40;
	/** A young boss is at least this many levels below the squad's average. */
	static final int YOUNG_AVG_MARGIN = 5;
	/** Every member is at least this many levels above a young boss. */
	static final int YOUNG_MEMBER_MARGIN = 3;

	/** The boss is not too strong for a squad of that average level (a boss of 40+ - as before: up to the average + 1). */
	static boolean bossFits(int bossLevel, double avg)
	{
		return bossLevel < YOUNG_BOSS ? bossLevel <= (avg - YOUNG_AVG_MARGIN) : bossLevel <= (avg - MEMBER_MARGIN); // ADR-1011: was the average + 1.
	}

	/** How far below the squad's average a boss may be. */
	static int bossBelow(int bossLevel)
	{
		return bossLevel < YOUNG_BOSS ? 10 : 7;
	}

	/** The best boss is this many levels below the squad's average. */
	static int bossBest(int bossLevel)
	{
		return bossLevel < YOUNG_BOSS ? YOUNG_AVG_MARGIN + 1 : MEMBER_MARGIN + 1;
	}

	/**
	 * A member's level and weapon for the boss (the raid curse and the grade of the set are asked beside): a young boss - the member is
	 * {@value #YOUNG_MEMBER_MARGIN} levels above it, a tank and a damage dealer hold a weapon of D or better; a boss of 40+ - as before.
	 * @param damage the tank or a damage dealer (not a healer or a buffer)
	 * @param weaponGrade 0 - no grade, 1 - D ...
	 */
	static boolean memberFits(int level, int bossLevel, boolean damage, int weaponGrade)
	{
		return bossLevel >= YOUNG_BOSS ? level >= (bossLevel + MEMBER_MARGIN) : (level >= (bossLevel + YOUNG_MEMBER_MARGIN)) && (!damage || (weaponGrade >= 1));
	}

	// ADR-1011 (owner quiz 01.01.2027): "dressed and above the boss"; "at least one group of 6, but one full group, two or more may go";
	// "a call only with a ready squad"; "a boss that kept over 80 % waits until the squad has grown".
	/** Every member is at least this many levels above the boss (a boss of 40+ took members down to 10 levels below it). */
	static final int MEMBER_MARGIN = 3;
	/** A clan whose call made no squad looks again this much later, without a word in its chat (ms; was 30 min and a line of the chief). */
	static final long RECHECK_MS = 60 * 60_000L;
	/** The squads kill the boss in this many minutes by the estimate (AiAgentRaid.minutes) - no more squads are called. */
	static final double KILL_GOOD_MIN = 12;
	/** Slower than this by the estimate - the boss is not for this raid (the fight lasts 25 minutes at most). */
	static final double KILL_MAX_MIN = 20;
	/** The squads of one raid at most (a command channel). */
	static final int SQUADS_MAX = 4;
	/** A boss that kept more than this share of its HP (%) at the clan's last try waits for a stronger squad. */
	static final int POSTPONE_PCT = 80;
	/** ...until the squad's average level is this much higher, or it has this many members more. */
	static final int GROWN_LEVELS = 2;
	static final int GROWN_MEMBERS = 3;

	/** One more squad is called: the estimate of the kill is over {@link #KILL_GOOD_MIN} minutes and the raid has room. */
	static boolean moreSquads(double minutes, int squads)
	{
		return (minutes > KILL_GOOD_MIN) && (squads < SQUADS_MAX);
	}

	/** The raid is strong enough for the boss: the estimate of the kill is within {@link #KILL_MAX_MIN} minutes. */
	static boolean strongEnough(double minutes)
	{
		return minutes <= KILL_MAX_MIN;
	}

	/**
	 * The boss waits: the clan's last try left it over {@value #POSTPONE_PCT} % of its HP, and the squad of now is neither {@value #GROWN_LEVELS}
	 * levels higher on average nor {@value #GROWN_MEMBERS} members bigger than the one that lost.
	 * @param lastPct the HP the boss kept at the last try (%; below 0 - no try)
	 * @param sizeThen the members of the raid that lost (0 - not known: only the level counts)
	 */
	static boolean postponed(int lastPct, double avgThen, double avgNow, int sizeThen, int sizeNow)
	{
		return (lastPct > POSTPONE_PCT) && (avgNow < (avgThen + GROWN_LEVELS)) && ((sizeThen <= 0) || (sizeNow < (sizeThen + GROWN_MEMBERS)));
	}

	/** ADR-0090: fewer than half of the raid alive at the boss for this long - the raid is beaten (ms). */
	static final long THIN_MS = 3 * 60_000L;

	/** Since when the raid is thin: {@code at} of {@code roster} alive at the boss, fewer than half; 0 - not thin (an epic of all clans is not counted). */
	static long thinSince(long since, long at, int roster, boolean epic, long now)
	{
		return epic || ((at * 2) >= roster) ? 0 : since > 0 ? since : now;
	}

	static boolean beaten(long thinSince, long now)
	{
		return (thinSince > 0) && ((now - thinSince) >= THIN_MS);
	}

	/** Why the gathering failed, for the clan's log and chat. */
	static String failWhy(int here, int full, int squads, boolean tank, boolean healer)
	{
		if (here < need(full, squads))
		{
			return "на сбор пришли " + here + " из " + full + " (идём от " + need(full, squads) + ")";
		}
		return "на сборе нет " + (!tank ? "танка" : "целителя") + " (пришли " + here + " из " + full + ")";
	}

	/** Owner 28.12: the number of a member's own place at the rally - its turn in the raid's list; not in the list - by its name. */
	static int placeOf(java.util.Collection<String> names, String name)
	{
		int i = 0;
		for (String n : names)
		{
			if (n.equalsIgnoreCase(name))
			{
				return i;
			}
			i++;
		}
		return i + Math.floorMod(name.toLowerCase(Locale.ROOT).hashCode(), 16);
	}

	/** The purchases before the road are still allowed: the first {@value #PREP_MS} ms of the gathering. */
	static boolean prepTime(long waitedMs)
	{
		return waitedMs < PREP_MS;
	}

	/** A line of a live player asks to come along («можно с вами», «дайте пати», "invite me"). */
	static boolean joinAsk(String text)
	{
		final String line = plain(text);
		for (String w : JOIN_WORDS)
		{
			if (has(line, w))
			{
				return true;
			}
		}
		return false;
	}

	/** The line speaks of a raid («рб», «рейд», «босс»): such a request needs no name - the squad at the rally hears it. */
	static boolean raidWord(String text)
	{
		final String line = plain(text);
		for (String w : RAID_WORDS)
		{
			if (has(line, w))
			{
				return true;
			}
		}
		return false;
	}

	/** Lower case, «ё» as «е», the words through one space. */
	private static String plain(String text)
	{
		return text == null ? "" : String.join(" ", AiNameMatch.words(text.toLowerCase(Locale.ROOT).replace('ё', 'е')));
	}

	/** The phrase stands in the line by whole words. */
	private static boolean has(String line, String phrase)
	{
		return line.equals(phrase) || line.startsWith(phrase + " ") || line.endsWith(" " + phrase) || line.contains(" " + phrase + " ");
	}

	/**
	 * A live player and the raid's level window (the same as the bots': the boss's curse above, 10 levels below).
	 * @return the refusal in words, {@code null} - he fits
	 */
	static String levelRefusal(int playerLevel, int bossLevel, String bossName, int curseGap)
	{
		if (playerLevel > (bossLevel + curseGap))
		{
			return "На " + bossName + " (" + bossLevel + " ур.) тебе нельзя: выше " + (bossLevel + curseGap) + " уровня владыка проклинает.";
		}
		if (playerLevel < (bossLevel - 10))
		{
			return "На " + bossName + " (" + bossLevel + " ур.) берём с " + (bossLevel - 10) + " уровня — тебе пока рано.";
		}
		return null;
	}

	// ---------------------------------------------------------------- the count

	private static <V> Map<String, V> without(Map<String, V> map, String name)
	{
		final Map<String, V> copy = new LinkedHashMap<>(map);
		copy.remove(name);
		return copy;
	}

	private static <V> Map<String, V> with(Map<String, V> map, String name, V value)
	{
		final Map<String, V> copy = new LinkedHashMap<>(map);
		copy.put(name, value);
		return copy;
	}

	/**
	 * One bot out of the raid before its fight: the maps of the raid (read by other threads - replaced whole, never changed in place),
	 * its mark of a member. Its share of the loot goes with it.
	 */
	static void drop(AiRaid.Raid r, String name, String why)
	{
		if (!r.roles.containsKey(name))
		{
			return;
		}
		r.roles = without(r.roles, name);
		for (AiRaid.Squad q : r.squads)
		{
			if (q.roles.containsKey(name))
			{
				q.roles = without(q.roles, name);
				if (name.equalsIgnoreCase(q.leader))
				{
					q.leader = "";
				}
			}
		}
		r.help.remove(name);
		r.before.remove(name);
		if (name.equalsIgnoreCase(r.partyLeader))
		{
			r.partyLeader = "";
		}
		AiRaid.MEMBER.remove(name.toLowerCase(Locale.ROOT), r.clanId);
		final AiBot b = AiRaid.anyBot(name);
		if (b != null)
		{
			b.event("raid", "не иду на владыку " + r.bossName + ": " + why);
		}
		AiRaid.dbg(name, AiRaid.tag(r) + "OUT of the raid in " + r.phase + ": " + why + "; left " + r.roles.size());
	}

	/** The bots of the raid that stand at the rally. */
	static List<AiBot> present(AiRaid.Raid r, List<AiBot> members)
	{
		final List<AiBot> out = new ArrayList<>();
		for (AiBot b : members)
		{
			final Player p = b.getPlayer();
			if ((p != null) && (Math.hypot(p.getX() - r.x, p.getY() - r.y) < AT_RALLY))
			{
				out.add(b);
			}
		}
		return out;
	}

	static boolean hasRole(AiRaid.Raid r, List<AiBot> bots, AiRaid.Role role)
	{
		for (AiBot b : bots)
		{
			if (r.roles.get(b.getName()) == role)
			{
				return true;
			}
		}
		return false;
	}

	/** The seats of a squad for the bots: a full party, the live caller's own squad one less (he is the 9th). */
	private static int seats(AiRaid.Raid r, AiRaid.Squad q)
	{
		return AiRaid.MAX_PARTY - ((r.playerLed && !r.squads.isEmpty() && (r.squads.get(0) == q)) ? 1 : 0);
	}

	/** The free seats of the whole raid: the bots' seats not taken, less the live helpers already promised one. */
	static int freeSeats(AiRaid.Raid r)
	{
		int free = 0;
		for (AiRaid.Squad q : r.squads)
		{
			free += Math.max(0, seats(r, q) - q.roles.size());
		}
		return free - r.live.size();
	}

	/**
	 * GATHER, every look of the raid: who left it is out of the count; a seat freed early goes to another free bot of the clan; those
	 * at the rally are in the parties of their squads; the live helpers at the rally get the invitation.
	 */
	static void tick(AiRaid.Raid r, Clan clan, long now)
	{
		for (String name : new ArrayList<>(r.roles.keySet()))
		{
			final Integer of = AiRaid.MEMBER.get(name.toLowerCase(Locale.ROOT));
			final AiBot b = AiRaid.anyBot(name);
			if ((of == null) || (of != r.clanId))
			{
				drop(r, name, "вышел из рейда (нет дороги к месту сбора)");
			}
			else if ((b == null) || (b.getPlayer() == null) || !b.isSpawned())
			{
				drop(r, name, "не в игре");
			}
		}
		if (((now - r.phaseAt) < REFILL_MS) && (clan != null))
		{
			refill(r, clan);
		}
		party(r, present(r, AiRaid.members(r)));
	}

	/** A freed seat of a squad is offered to a free bot of the clan that fits the boss (a tank or a healer first when the squad lost its one). */
	private static void refill(AiRaid.Raid r, Clan clan)
	{
		for (AiRaid.Squad q : r.squads)
		{
			int guard = AiRaid.MAX_PARTY;
			while ((q.roles.size() < seats(r, q)) && (freeSeats(r) > 0) && (guard-- > 0))
			{
				final boolean noTank = !q.roles.containsValue(AiRaid.Role.TANK);
				final boolean noHealer = !q.roles.containsValue(AiRaid.Role.HEALER);
				AiBot best = null;
				AiRaid.Role bestRole = null;
				for (AiBot b : AiClan.bots(clan))
				{
					final Player p = b.getPlayer();
					if (!AiRaid.free(b) || r.roles.containsKey(b.getName()))
					{
						continue;
					}
					final AiRaid.Role own = AiRaid.role(p);
					final AiRaid.Role as = (own == AiRaid.Role.TANK) && noTank ? AiRaid.Role.TANK : (own == AiRaid.Role.HEALER) || (own == AiRaid.Role.DESTROYER) ? own : AiRaid.Role.DD;
					if (!AiRaid.fits(p, as, r.bossLevel, r.curseLevel, r.bossId) || (noTank && (as != AiRaid.Role.TANK)) || (!noTank && noHealer && (as != AiRaid.Role.HEALER)))
					{
						continue;
					}
					if ((best == null) || (p.getLevel() > best.getPlayer().getLevel()))
					{
						best = b;
						bestRole = as;
					}
				}
				if (best == null)
				{
					break;
				}
				final String name = best.getName();
				q.roles = with(q.roles, name, bestRole);
				r.roles = with(r.roles, name, bestRole);
				r.help.put(name, AiRaid.Help.CLAN);
				r.before.put(name, AiRaid.bag(best.getPlayer()));
				AiRaid.MEMBER.put(name.toLowerCase(Locale.ROOT), r.clanId);
				best.setHunting(false);
				if (best.getPlayer().isInParty())
				{
					best.getGroup().leave("зовут на рейд", false);
				}
				best.event("raid", "клан зовёт на владыку " + r.bossName + " (" + r.bossLevel + ") на освободившееся место, моя роль: " + bestRole);
				AiRaid.dbg(name, AiRaid.tag(r) + "IN on a freed seat as " + bestRole + ", squad " + (r.squads.indexOf(q) + 1) + ", " + r.roles.size() + " in the raid");
			}
		}
	}

	/** The start: the absent are out of the raid, the live players who waited for a seat get the freed ones, the parties are made. */
	static void go(AiRaid.Raid r, List<AiBot> present)
	{
		for (String name : new ArrayList<>(r.roles.keySet()))
		{
			boolean here = false;
			for (AiBot b : present)
			{
				here |= b.getName().equals(name);
			}
			if (!here)
			{
				drop(r, name, "не успел" + persona(name, "", "а") + " на сбор - отряд ушёл");
			}
		}
		for (String name : new ArrayList<>(r.liveWait))
		{
			final Player p = World.getPlayer(name);
			if ((p == null) || (freeSeats(r) <= 0))
			{
				continue;
			}
			r.liveWait.remove(name);
			r.live.add(name);
			r.help.put(name, AiRaid.Help.LIVE);
			final AiBot speaker = AiRaid.anyBot(r.partyLeader);
			if ((speaker != null) && (speaker.getPlayer() != null))
			{
				AiSocial.whisper(speaker.getPlayer(), p, "Место освободилось — берём тебя на " + r.bossName + ". Кидаю пати.");
			}
		}
		party(r, present);
	}

	private static String persona(String name, String male, String female)
	{
		final AiBot b = AiRaid.anyBot(name);
		return b == null ? male : b.getPersona().g(male, female);
	}

	// ---------------------------------------------------------------- the parties

	/**
	 * One party a squad, made of those at the rally: the head - the squad's head of before, else the caller, else its tank, else the
	 * first; a member in another party leaves it first (the next look invites it). The live caller's own squad is his to invite.
	 */
	static void party(AiRaid.Raid r, List<AiBot> present)
	{
		boolean first = true;
		for (AiRaid.Squad q : r.squads)
		{
			if (first && r.playerLed)
			{
				first = false;
				if (!r.caller.equals(q.leader))
				{
					q.leader = r.caller; // The live caller invites the bots himself (they accept, AiBotManager.onPartyInvite).
					AiRaid.dbg(r.caller, AiRaid.tag(r) + "squad 1: the live caller " + r.caller + " invites its " + q.roles.size() + " bots himself");
				}
				if (r.partyLeader.isEmpty())
				{
					r.partyLeader = r.caller;
				}
				continue;
			}
			first = false;
			final List<AiBot> mine = new ArrayList<>();
			for (AiBot b : present)
			{
				if (q.roles.containsKey(b.getName()))
				{
					mine.add(b);
				}
			}
			if (mine.isEmpty())
			{
				continue;
			}
			final AiBot head = head(r, q, mine);
			if (head == null)
			{
				continue;
			}
			if (!head.getName().equals(q.leader))
			{
				q.leader = head.getName();
				AiRaid.dbg(head.getName(), AiRaid.tag(r) + "heads the party of squad " + (r.squads.indexOf(q) + 1) + " at the rally");
			}
			if (r.partyLeader.isEmpty())
			{
				r.partyLeader = head.getName();
			}
			final Player hp = head.getPlayer();
			for (AiBot b : mine)
			{
				final Player bp = b.getPlayer();
				if ((b == head) || (bp.isInParty() && (bp.getParty() == hp.getParty())))
				{
					continue;
				}
				if (bp.isInParty())
				{
					b.getGroup().leave("зовут на рейд", false); // Another party (a live player's, a hunting group): out of it, invited at the next look.
					continue;
				}
				final String why = AiSocial.invite(hp, bp);
				AiRaid.dbg(b.getName(), AiRaid.tag(r) + (why == null ? "in the party of " + head.getName() + " at the rally (squad " + (r.squads.indexOf(q) + 1) + ")" : "the party invite of " + head.getName() + " failed: " + why));
			}
		}
		inviteLive(r);
	}

	/** The head of a squad's party among those at the rally; a head that sits in somebody else's party leaves it first ({@code null} this look). */
	private static AiBot head(AiRaid.Raid r, AiRaid.Squad q, List<AiBot> mine)
	{
		AiBot head = null;
		for (AiBot b : mine)
		{
			final Player p = b.getPlayer();
			if (p.isInParty() && p.getParty().isLeader(p) && (head == null))
			{
				head = b; // A party of the squad is made already: its leader stays the head.
			}
		}
		if (head == null)
		{
			for (AiBot b : mine)
			{
				if (b.getName().equals(q.leader))
				{
					head = b;
				}
			}
		}
		if (head == null)
		{
			final AiBot callerBot = AiRaid.anyBot(r.caller);
			if ((callerBot != null) && mine.contains(callerBot))
			{
				head = callerBot;
			}
		}
		if (head == null)
		{
			for (AiBot b : mine)
			{
				if ((q.roles.get(b.getName()) == AiRaid.Role.TANK) && (head == null))
				{
					head = b;
				}
			}
		}
		if (head == null)
		{
			head = mine.get(0);
		}
		final Player hp = head.getPlayer();
		if (hp.isInParty() && !hp.getParty().isLeader(hp))
		{
			final Player leader = hp.getParty().getLeader();
			for (AiBot b : mine)
			{
				if (b.getPlayer() == leader)
				{
					return b;
				}
			}
			head.getGroup().leave("зовут на рейд", false);
			return null;
		}
		return head;
	}

	/** The live helpers near a squad's head get the invitation window (once in {@value #LIVE_INVITE_GAP_MS} ms, while the party has room). */
	static void inviteLive(AiRaid.Raid r)
	{
		final long now = System.currentTimeMillis();
		for (String name : r.live)
		{
			final Player p = World.getPlayer(name);
			if ((p == null) || p.isInParty() || ((now - r.liveInvited.getOrDefault(name, 0L)) < LIVE_INVITE_GAP_MS))
			{
				continue;
			}
			for (AiRaid.Squad q : r.squads)
			{
				final AiBot head = AiRaid.anyBot(q.leader);
				final Player hp = head == null ? null : head.getPlayer();
				final Party party = hp == null ? null : hp.getParty();
				if ((hp == null) || (hp.calculateDistance3D(p) > LIVE_NEAR) || ((party != null) && (!party.isLeader(hp) || (party.getMemberCount() >= AiRaid.MAX_PARTY))))
				{
					continue;
				}
				final String why = AiSocial.invite(hp, p);
				r.liveInvited.put(name, now);
				AiRaid.dbg(name, AiRaid.tag(r) + (why == null ? "party invite sent to the live helper by " + head.getName() : "the party invite of " + head.getName() + " to the live helper failed: " + why));
				if (why == null)
				{
					break;
				}
			}
		}
	}

	// ---------------------------------------------------------------- a live player asks to come along

	/**
	 * A live player asks a raid bot to take him, or invites it into his party (then {@code hisInvite}: the invitation is declined -
	 * a raid bot stays in its squad). A seat free - he is in and the head invites him; nobody's seat free but one member is far away
	 * after {@value #REFILL_MS} ms and the player stands at the rally - he gets that seat; else he is told and remembered until the
	 * start. @return {@code true} if this was the raid's business (answered here)
	 */
	static boolean liveJoin(AiBot bot, Player player, boolean hisInvite)
	{
		final AiRaid.Raid r = bot == null ? null : AiRaid.raidOf(bot);
		final Player me = bot == null ? null : bot.getPlayer();
		if ((r == null) || (me == null) || (player == null) || (r.phase.ordinal() > AiRaid.Phase.BUFF.ordinal()) || (r.playerLed && player.getName().equalsIgnoreCase(r.caller)))
		{
			return false;
		}
		if (hisInvite)
		{
			AiSocial.declinePartyInvite(player);
		}
		final String name = player.getName();
		if (r.live.contains(name))
		{
			AiSocial.whisper(me, player, player.isInParty() ? "Ты с нами. Выйди из своей пати — лидер пачки кинет нашу." : "Ты с нами — лидер пачки кидает пати, подойди к нам.");
			r.liveInvited.remove(name);
			inviteLive(r);
			return true;
		}
		final String level = levelRefusal(player.getLevel(), r.bossLevel, r.bossName, (r.curseLevel + AiRaid.CURSE_GAP) - r.bossLevel);
		if (level != null)
		{
			AiSocial.whisper(me, player, level);
			AiRaid.dbg(name, AiRaid.tag(r) + "live player asks to come along - refused by the level " + player.getLevel());
			return true;
		}
		final Clan mine = me.getClan();
		final Clan his = player.getClan();
		if ((mine != null) && (his != null) && (mine.getId() != his.getId()) && AiClanCore.mutualWar(mine, his))
		{
			AiSocial.whisper(me, player, "С твоим кланом у нас война — на владыку вместе не пойдём.");
			return true;
		}
		final long now = System.currentTimeMillis();
		if (freeSeats(r) <= 0)
		{
			final String far = ((now - r.phaseAt) >= REFILL_MS) && (r.phase == AiRaid.Phase.GATHER) && (Math.hypot(player.getX() - r.x, player.getY() - r.y) < LIVE_NEAR) ? farthest(r) : null;
			if (far == null)
			{
				r.liveWait.add(name);
				AiSocial.whisper(me, player, "Пачка полная — нас девять. Не дойдёт кто-то к выходу — место твоё: стой рядом, позову.");
				AiRaid.dbg(name, AiRaid.tag(r) + "live player asks to come along - no free seat, waits for one until the start");
				return true;
			}
			drop(r, far, "место отдано игроку " + name + ", который уже на сборе");
		}
		r.liveWait.remove(name);
		r.live.add(name);
		r.help.put(name, AiRaid.Help.LIVE);
		AiRaid.LIVE_OFFERS.remove(name.toLowerCase(Locale.ROOT));
		AiSocial.whisper(me, player, player.isInParty() ? "Место есть, идём на " + r.bossName + ". Выйди из своей пати — лидер пачки кинет нашу. Доля дропа поровну, по жребию." : "Место есть, идём на " + r.bossName + ". Лидер пачки кидает пати — сбор " + r.x + ", " + r.y + ". Доля дропа поровну, по жребию.");
		AiRaid.dbg(name, AiRaid.tag(r) + "live player taken on a seat (asked " + bot.getName() + (hisInvite ? " by a party invite" : " in the chat") + "), live helpers " + r.live.size() + ", free seats left " + freeSeats(r));
		final AiClan.State s = AiClan.state(r.clanId);
		if (s != null)
		{
			s.log(name + " (живой игрок) идёт с нами на " + r.bossName);
		}
		inviteLive(r);
		return true;
	}

	/** The member farthest from the rally, if it is far away ({@value #FAR}+); {@code null} - everybody is near. */
	private static String farthest(AiRaid.Raid r)
	{
		String far = null;
		double best = FAR;
		for (AiBot b : AiRaid.members(r))
		{
			final Player p = b.getPlayer();
			final double d = Math.hypot(p.getX() - r.x, p.getY() - r.y);
			if (d > best)
			{
				best = d;
				far = b.getName();
			}
		}
		return far;
	}

	/**
	 * A line of a live player near a raid's squad: «можно с вами», «дайте пати». The bot he named (or holds in target) answers when
	 * it is in a raid; a line with no name that speaks of a raid («можно с вами на РБ?») - the nearest raid bot that hears it.
	 * @return {@code true} if the line was such a request (answered here)
	 */
	static boolean liveAsk(List<AiBot> named, List<AiBot> listeners, Player sender, String text)
	{
		if ((sender == null) || !joinAsk(text))
		{
			return false;
		}
		AiBot pick = null;
		for (AiBot b : named)
		{
			if ((pick == null) && gathering(b))
			{
				pick = b;
			}
		}
		if ((pick == null) && named.isEmpty() && raidWord(text))
		{
			double best = Double.MAX_VALUE;
			for (AiBot b : listeners)
			{
				final Player p = b.getPlayer();
				if (gathering(b) && (p != null) && (p.calculateDistance3D(sender) < best))
				{
					best = p.calculateDistance3D(sender);
					pick = b;
				}
			}
		}
		return (pick != null) && liveJoin(pick, sender, false);
	}

	private static boolean gathering(AiBot b)
	{
		final AiRaid.Raid r = AiRaid.raidOf(b);
		return (r != null) && (r.phase.ordinal() <= AiRaid.Phase.BUFF.ordinal());
	}

	// ---------------------------------------------------------------- the prompt

	/** The raid in the state of the bot for the model: where it goes, how the gathering stands, what a live player may be told. */
	static String promptLine(AiBot bot)
	{
		final AiRaid.Raid r = bot == null ? null : AiRaid.raidOf(bot);
		if (r == null)
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder("\nРейд клана: идёшь на владыку ").append(r.bossName).append(" (").append(r.bossLevel).append(" ур.), твоя роль ").append(r.roles.getOrDefault(bot.getName(), AiRaid.Role.DD)).append(". ");
		if (r.phase == AiRaid.Phase.GATHER)
		{
			final int here = present(r, AiRaid.members(r)).size();
			final long left = Math.max(0, (GATHER_MS - (System.currentTimeMillis() - r.phaseAt)) / 60_000L);
			sb.append("Идёт сбор: на месте ").append(here).append(" из ").append(r.roles.size()).append(", ждём ещё до ").append(left + 1).append(" мин и выходим от ").append(need(Math.max(r.roles.size(), r.calledSize), r.squads.size())).append(" человек. ");
		}
		else
		{
			sb.append("Сейчас: ").append(switch (r.phase)
			{
				case BUFF -> "бафы перед боем";
				case FIGHT -> "бой с владыкой";
				case LOOT -> "собираем добычу";
				default -> "делим добычу";
			}).append(". ");
		}
		if (r.phase.ordinal() <= AiRaid.Phase.BUFF.ordinal())
		{
			sb.append("Живого игрока ").append(r.bossLevel - 10).append("–").append(r.curseLevel + AiRaid.CURSE_GAP).append(" уровня берём на свободное место (свободно ").append(Math.max(0, freeSeats(r))).append("): пати ему кидает лидер пачки ").append(r.partyLeader.isEmpty() ? "на месте сбора" : r.partyLeader).append(", когда он попросит («можно с вами», «дайте пати»). В чужую пати из рейда не уходишь.");
		}
		return sb.toString();
	}
}
