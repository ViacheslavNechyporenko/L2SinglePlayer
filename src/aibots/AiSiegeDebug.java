/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11e (user 18.11: "I want to debug a siege, both against the NPC and clan against clan - organize it"; quiz: start now, the
 * owner by choice, the sides by choice, a short siege + a log). Body file: castles, sieges, doors, artifacts, siege guards.
 * Core 26.11 (user quiz 26.11): the start by teleport or by a march (the bots go themselves for 5 / 10 min), the quick test (every bot
 * clan attacks, the leaders level 5), the squads and their tasks, the lord's mercenaries, the castle plan.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Artefact;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.Siege;
import org.l2jmobius.gameserver.mechanics.siege.SiegeClan;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * The siege debugger of the GM panel (Alt+B, tab Siege; ARCHITECTURE 18ze).
 * <ul>
 * <li><b>The castles</b>: owner (the guards = NPC, or a clan), the next siege, in progress, the sides.</li>
 * <li><b>The owner by choice</b>: NPC (the guards; the owner clan loses it) or any clan - a bot clan or the GM's (a clan holding
 * another castle gives that one up first); no reputation and no "castle taken" announcement for a GM change.</li>
 * <li><b>The sides by choice</b>: any clan as an attacker / a defender (the core's register with force: no level / time checks),
 * removed again; "Lv 5" raises a bot clan to level 5 (its leader gets Seal of Ruler and Build Headquarters).</li>
 * <li><b>Start now</b>: the siege in 1 minute for {@value #SHORT_10} / 20 / 30 minutes (ended by the debugger), registration
 * closed at once; the bots of the sides get their siege duty at once (members from level {@value #MIN_LEVEL}) and are put at their
 * places when it starts (the core sends everyone but the owner out of the zone at the start): attackers to the camp before the
 * outer gate, defenders at the artifact. The rotation of AiSiege leaves such a castle alone until the run ends.</li>
 * <li><b>The log</b> (on the page and in log\aibots\siege_&lt;castle&gt;.log): every {@value #SNAP_S} s the sides (in the zone /
 * dead / at the camp / the gates / the artifact), the doors, the guards, the flags, who casts the Seal; events at once - the start,
 * the end, a door broken, a flag raised or lost, the owner changed. Every running siege is logged (normal ones every minute).</li>
 * </ul>
 */
final class AiSiegeDebug
{
	static final int SHORT_10 = 10;
	/** Siege duty in a debug run from this level (AiSiege takes 40+ in the normal sieges). */
	static final int MIN_LEVEL = 20;
	private static final int SNAP_S = 30;
	private static final long START_DELAY_MS = 60_000;
	private static final int LOG_KEEP = 300;
	private static final Path DIR = Path.of("log", "aibots");
	private static final String GRAY = "A0A0A0";

	/** A GM run of a siege. */
	private static final class Run
	{
		final int castleId;
		final int minutes;
		final long startAt;
		/** Core 26.11: the bots walk to their places themselves (no teleport at the start). */
		final boolean march;
		long endAt;
		boolean started;
		boolean done;

		Run(int castleId, int minutes, long startAt, boolean march)
		{
			this.castleId = castleId;
			this.minutes = minutes;
			this.startAt = startAt;
			this.march = march;
		}
	}

	/** What the last snapshot saw, for the events. */
	private static final class Seen
	{
		boolean inProgress;
		int owner = -1;
		final Set<Integer> deadDoors = new HashSet<>();
		final Map<Integer, Integer> flags = new HashMap<>();
		long lastSnap;
	}

	private static final Map<Integer, Run> RUNS = new ConcurrentHashMap<>();
	private static final Map<Integer, Seen> SEEN = new ConcurrentHashMap<>();
	private static final Map<Integer, Deque<String>> LOG = new ConcurrentHashMap<>();
	private static long _lastTick;

	private AiSiegeDebug()
	{
	}

	/** AiSiege's rotation leaves the castle alone while a GM run is pending or going. */
	static boolean holds(int castleId)
	{
		final Run r = RUNS.get(castleId);
		return (r != null) && !r.done;
	}

	/** The lowest level of a member on siege duty at this castle (Core 27.11, user quiz 27.11: "fighters 40+" - the test too). */
	static int minLevel(int castleId)
	{
		return 40;
	}

	/** Core 27.11: the minutes of the GM's test run of this castle (the real siege: 120). */
	static int runMinutes(int castleId)
	{
		final Run r = RUNS.get(castleId);
		return (r == null) || r.done ? 120 : r.minutes;
	}

	// ---------------------------------------------------------------- tick (from AiSiege.tick)

	static void tick(long now)
	{
		if ((now - _lastTick) < 5_000) // AiSiege.tick runs with the clan tick (30 s) - the real pace.
		{
			return;
		}
		_lastTick = now;
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Siege siege = c.getSiege();
			if (siege == null)
			{
				continue;
			}
			final int id = c.getResidenceId();
			final Run run = RUNS.get(id);
			final Seen seen = SEEN.computeIfAbsent(id, k -> new Seen());
			try
			{
				events(c, siege, seen, run, now);
				if ((run != null) && !run.done)
				{
					if (siege.isInProgress() && !run.started)
					{
						run.started = true;
						run.endAt = now + (run.minutes * 60_000L);
						final String placed = run.march ? "" : AiSiege.placeDuty(c); // Core 27.11f: the dead raised, everybody full, skills ready, the live players too.
						AiSiege.supplyEngines(c, run.minutes); // Core 27.11 (user quiz 27.11): the test - the machines' crystals for the whole siege.
						final int hq = AiSiege.resetHqReuse(c); // Core 27.11e: the test before left the flag skill in its reuse (Wilix 27.11).
						if (hq > 0)
						{
							log(c, "debug: откат Build Headquarters у глав атаки сброшен (" + hq + ")");
						}
						log(c, "debug: осада идёт, конец через " + run.minutes + " мин; " + (run.march ? "марш: боты пришли сами" : "телепорт на места: " + placed));
						log(c, "debug: карма снята до 0 у " + AiSiege.clearKarma(c) + " (боты осады и живые игроки сторон)"); // Core 27.11i (user quiz 27.11, round 9)
					}
					if (run.started && siege.isInProgress() && (now >= run.endAt))
					{
						log(c, "debug: время вышло (" + run.minutes + " мин) - конец осады");
						siege.endSiege();
					}
					if (run.started && !siege.isInProgress())
					{
						run.done = true;
						AiSiegeSmith.endTest(id); // Core 03.12: the test's Warsmiths go.
						log(c, "debug: после прогона карма снята до 0 у " + AiSiege.clearKarma(c)); // Core 27.11i: before AiSiege's end (the duty still known).
						log(c, "debug: прогон окончен, замок у " + ownerName(c) + "; обычное расписание вернётся в течение часа");
					}
					if (!run.started && (now > (run.startAt + 600_000)))
					{
						run.done = true;
						AiSiegeSmith.endTest(id); // Core 03.12
						log(c, "debug: осада не началась (нет атакующих? ядро её отменило) - прогон снят");
					}
				}
				final boolean debug = (run != null) && !run.done;
				if (siege.isInProgress() && ((now - seen.lastSnap) >= ((debug ? SNAP_S : 60) * 1000L)))
				{
					seen.lastSnap = now;
					snapshot(c, siege, run, now);
				}
			}
			catch (Exception e)
			{
				log(c, "debug tick EXCEPTION " + e);
			}
		}
	}

	/** The events since the last tick: start / end, the owner, doors broken, flags raised / lost. */
	private static void events(Castle c, Siege siege, Seen seen, Run run, long now)
	{
		final boolean on = siege.isInProgress();
		if (on != seen.inProgress)
		{
			seen.inProgress = on;
			if (on)
			{
				seen.deadDoors.clear();
				seen.flags.clear();
				log(c, "=== ОСАДА НАЧАЛАСЬ. Владелец: " + ownerName(c) + ". Атакуют: " + sideNames(siege.getAttackerClans()) + ". Защищают: " + sideNames(siege.getDefenderClans()) + (run != null && !run.done ? " (debug, " + run.minutes + " мин)" : ""));
			}
			else if (seen.owner >= 0)
			{
				log(c, "=== ОСАДА ОКОНЧЕНА. Замок у " + ownerName(c) + ".");
			}
		}
		if (seen.owner != c.getOwnerId())
		{
			if (seen.owner >= 0)
			{
				log(c, "*** ВЛАДЕЛЕЦ: " + (seen.owner > 0 ? clanName(seen.owner) : "NPC") + " -> " + ownerName(c));
			}
			seen.owner = c.getOwnerId();
		}
		if (!on)
		{
			return;
		}
		for (Door d : c.getDoors())
		{
			if (d.isDead() && seen.deadDoors.add(d.getId()))
			{
				log(c, "*** ворота сломаны: " + doorName(d));
			}
		}
		final Map<Integer, Integer> now2 = new HashMap<>();
		for (SiegeClan sc : siege.getAttackerClans())
		{
			now2.put(sc.getClanId(), sc.getNumFlags());
		}
		for (Map.Entry<Integer, Integer> e : now2.entrySet())
		{
			final int before = seen.flags.getOrDefault(e.getKey(), 0);
			if (e.getValue() != before)
			{
				log(c, "*** флаг " + clanName(e.getKey()) + ": " + before + " -> " + e.getValue() + (e.getValue() > before ? " (поставили штаб)" : " (штаб сломан)"));
			}
		}
		seen.flags.clear();
		seen.flags.putAll(now2);
	}

	/** The state of the fight: the sides by place, the doors, the guards, the Seal. */
	private static void snapshot(Castle c, Siege siege, Run run, long now)
	{
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		final StringBuilder sb = new StringBuilder();
		if ((run != null) && run.started && !run.done)
		{
			sb.append("t-").append(Math.max(0, (run.endAt - now) / 60_000)).append("м ");
		}
		sb.append("| ").append(sideLine("атака", siege.getAttackerClans(), siege, c, art));
		final List<SiegeClan> defenders = new ArrayList<>(siege.getDefenderClans());
		sb.append(" | ").append(sideLine("защита", defenders, siege, c, art));
		final List<String> doors = new ArrayList<>();
		for (Door d : c.getDoors())
		{
			doors.add(doorName(d) + " " + (d.isDead() ? "сломаны" : d.isOpen() ? "открыты" : (int) ((d.getCurrentHp() * 100) / Math.max(1, d.getMaxHp())) + "%"));
		}
		sb.append(" | ворота: ").append(String.join(", ", doors));
		int guards = 0;
		for (Spawn sp : siege.getSiegeGuardManager().getSiegeGuardSpawn())
		{
			final Npc n = sp.getLastSpawn();
			if ((n != null) && !n.isDead())
			{
				guards++;
			}
		}
		sb.append(" | стража ").append(guards).append(", башни ").append(siege.getControlTowerCount());
		if (art != null)
		{
			for (Player p : siege.getAttackersInZone())
			{
				if (p.isCastingNow() && (p.getTarget() == art))
				{
					sb.append(" | ПЕЧАТЬ читает ").append(p.getName());
				}
			}
		}
		log(c, sb.toString());
	}

	/** «атака: ClanA 6 (в зоне 5, мертвы 1, лагерь 2, ворота 2, артефакт 0, в пути 1, флаг 1)». */
	private static String sideLine(String label, Iterable<SiegeClan> side, Siege siege, Castle c, Artefact art)
	{
		final List<String> parts = new ArrayList<>();
		for (SiegeClan sc : side)
		{
			final Clan clan = AiClanCore.clan(sc.getClanId());
			if (clan == null)
			{
				continue;
			}
			int zone = 0;
			int dead = 0;
			int atArt = 0;
			int gate = 0;
			int away = 0;
			int all = 0;
			for (Player p : AiClanCore.online(clan))
			{
				all++;
				if (p.isDead())
				{
					dead++;
					continue;
				}
				if (!siege.checkIfInZone(p))
				{
					away++;
					continue;
				}
				zone++;
				if ((art != null) && (p.calculateDistance3D(art) < 500))
				{
					atArt++;
				}
				else if (c.getDoors().stream().anyMatch(d -> !d.isDead() && (p.calculateDistance3D(d) < 700)))
				{
					gate++;
				}
			}
			parts.add(clan.getName() + " " + all + " (зона " + zone + ", мертвы " + dead + ", ворота " + gate + ", артефакт " + atArt + ", вне зоны " + away + (sc.getNumFlags() > 0 ? ", флаг " + sc.getNumFlags() : "") + ")");
		}
		if (c.getOwnerId() > 0 && label.equals("защита"))
		{
			final Clan owner = c.getOwner();
			if ((owner != null) && parts.stream().noneMatch(s -> s.startsWith(owner.getName() + " ")))
			{
				int zone = 0;
				int dead = 0;
				for (Player p : AiClanCore.online(owner))
				{
					if (p.isDead())
					{
						dead++;
					}
					else if (siege.checkIfInZone(p))
					{
						zone++;
					}
				}
				parts.add(0, owner.getName() + " (владелец: зона " + zone + ", мертвы " + dead + ")");
			}
		}
		return label + ": " + (parts.isEmpty() ? (label.equals("защита") && (c.getOwnerId() <= 0) ? "стража NPC" : "-") : String.join("; ", parts));
	}

	// ---------------------------------------------------------------- the log

	static void log(Castle c, String line)
	{
		final String stamp = new SimpleDateFormat("HH:mm:ss").format(new Date());
		final Deque<String> q = LOG.computeIfAbsent(c.getResidenceId(), k -> new ArrayDeque<>());
		synchronized (q)
		{
			q.addLast(stamp + " " + line);
			while (q.size() > LOG_KEEP)
			{
				q.removeFirst();
			}
		}
		try
		{
			Files.createDirectories(DIR);
			Files.writeString(DIR.resolve("siege_" + c.getName().toLowerCase() + ".log"), new SimpleDateFormat("yyyy-MM-dd ").format(new Date()) + stamp + " " + line + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}
		catch (IOException e)
		{
			// The page still has it.
		}
	}

	private static List<String> lines(int castleId, int max)
	{
		final Deque<String> q = LOG.get(castleId);
		final List<String> out = new ArrayList<>();
		if (q == null)
		{
			return out;
		}
		synchronized (q)
		{
			final List<String> all = new ArrayList<>(q);
			for (int i = all.size() - 1; (i >= 0) && (out.size() < max); i--)
			{
				out.add(all.get(i));
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- GM actions

	private static String start(Castle c, int minutes)
	{
		return start(c, minutes, 0);
	}

	/** Core 26.11: {@code march} &gt; 0 - the siege starts in that many minutes and the bots walk to their places themselves. */
	private static String start(Castle c, int minutes, int march)
	{
		final Siege siege = c.getSiege();
		if (siege.isInProgress())
		{
			return "The siege of " + c.getName() + " is already going.";
		}
		if (siege.getAttackerClans().isEmpty())
		{
			return "No attackers - add at least one clan as an attacker first (Sides).";
		}
		final long now = System.currentTimeMillis();
		final long at = now + (march > 0 ? march * 60_000L : START_DELAY_MS);
		siege.getSiegeDate().setTimeInMillis(at);
		siege.getTimeRegistrationOverDate().setTimeInMillis(now + 2_000);
		siege.saveSiegeDate();
		siege.startAutoTask();
		RUNS.put(c.getResidenceId(), new Run(c.getResidenceId(), minutes, at, march > 0));
		AiSiegePlan.of(c);
		final String smiths = AiSiegeSmith.forTest(c, null); // Core 03.12 (user quiz 03.12): Warsmiths only for the test, deleted after it.
		log(c, "debug: " + smiths);
		log(c, "debug: GM - осада через " + (march > 0 ? march + " мин (марш: боты идут сами)" : "1 минуту (телепорт на места)") + " на " + minutes + " мин. Владелец: " + ownerName(c) + ". Атакуют: " + sideNames(siege.getAttackerClans()) + ". Защищают: " + sideNames(siege.getDefenderClans()));
		AiClanCore.announce("Осада замка " + c.getName() + " начнётся через " + (march > 0 ? march + " мин" : "минуту") + "!");
		return "Siege of " + c.getName() + " starts in " + (march > 0 ? march + " min (march: the bots go themselves)" : "1 minute (teleport to the places)") + " for " + minutes + " min.";
	}

	/**
	 * Core 26.11 / 27.11 (user 27.11: "I registered one clan and several went"): the test siege of the sides the GM registered (Sides) -
	 * nobody is added; every leader of the sides gets level 5 (Seal of Ruler, Build Headquarters); {@code minutes} long (30 / 60 / 120 -
	 * user quiz 27.11), the start by {@code march} (0 - teleport in 1 min: everybody at the places at once; else the march minutes:
	 * the defenders go into the castle at once, the attackers gather in the town and march).
	 */
	private static String quick(Player gm, Castle c, int minutes, int march)
	{
		final Siege siege = c.getSiege();
		if (siege.isInProgress())
		{
			return "The siege of " + c.getName() + " is already going.";
		}
		if (siege.getAttackerClans().isEmpty())
		{
			return "No attackers - register them first (Sides: a clan -> attack). Nobody is added by itself.";
		}
		final List<String> att = new ArrayList<>();
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : siege.getAttackerClans())
		{
			level5(sc.getClanId());
			att.add(clanName(sc.getClanId()));
		}
		final List<String> def = new ArrayList<>();
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : siege.getDefenderClans())
		{
			level5(sc.getClanId());
			def.add(clanName(sc.getClanId()));
		}
		final Clan owner = c.getOwner();
		if (owner != null)
		{
			level5(owner.getId());
		}
		log(c, "debug: тест - стороны, как записал ГМ: атака " + String.join(", ", att) + "; защита " + (def.isEmpty() ? ownerName(c) : String.join(", ", def)));
		return start(c, minutes, march) + " Sides: " + String.join(", ", att) + " vs " + (def.isEmpty() ? ownerName(c) : String.join(", ", def));
	}

	private static String end(Castle c)
	{
		final Siege siege = c.getSiege();
		final Run run = RUNS.get(c.getResidenceId());
		if (!siege.isInProgress())
		{
			if ((run != null) && !run.done)
			{
				run.done = true;
				AiSiegeSmith.endTest(c.getResidenceId()); // Core 03.12
				log(c, "debug: GM отменил прогон до начала");
				return "The run is cancelled (the siege had not started); the normal schedule comes back within an hour.";
			}
			return "No siege going at " + c.getName() + ".";
		}
		log(c, "debug: GM - конец осады сейчас");
		siege.endSiege();
		return "The siege of " + c.getName() + " is ended.";
	}

	private static String owner(Castle c, int clanId)
	{
		final Siege siege = c.getSiege();
		if (siege.isInProgress())
		{
			return "Not during the siege - end it first.";
		}
		if (clanId <= 0)
		{
			final Clan old = c.getOwner();
			if (old == null)
			{
				return c.getName() + " is held by the guards (NPC) already.";
			}
			c.removeOwner(old);
			AiSiege.quietOwner(c);
			log(c, "debug: GM - замок у NPC (был у " + old.getName() + ")");
			return c.getName() + " is held by the guards (NPC) now.";
		}
		final Clan clan = AiClanCore.clan(clanId);
		if (clan == null)
		{
			return "No clan " + clanId + ".";
		}
		if ((clan.getCastleId() > 0) && (clan.getCastleId() != c.getResidenceId()))
		{
			final Castle other = CastleManager.getInstance().getCastleById(clan.getCastleId());
			if (other != null)
			{
				if (other.getSiege().isInProgress())
				{
					return clan.getName() + " holds " + other.getName() + ", which is under siege now.";
				}
				other.removeOwner(clan);
				AiSiege.quietOwner(other);
				log(other, "debug: GM - " + clan.getName() + " отдал замок (получает " + c.getName() + ")");
			}
		}
		if (siege.checkIsAttacker(clan) || siege.checkIsDefender(clan) || siege.checkIsDefenderWaiting(clan))
		{
			siege.removeSiegeClan(clan);
		}
		c.setOwner(clan);
		AiSiege.quietOwner(c);
		log(c, "debug: GM - владелец " + clan.getName());
		return c.getName() + " belongs to " + clan.getName() + " now (no reputation, no announcement).";
	}

	/** Registers the clan on a side with force (no level / time checks) through any online member (the GM for his clan). */
	private static String side(Player gm, Castle c, int clanId, boolean attack)
	{
		final Siege siege = c.getSiege();
		final Clan clan = AiClanCore.clan(clanId);
		if (clan == null)
		{
			return "No clan " + clanId + ".";
		}
		if (siege.isInProgress())
		{
			return "Not during the siege.";
		}
		if (clan.getId() == c.getOwnerId())
		{
			return clan.getName() + " owns " + c.getName() + " - it defends anyway.";
		}
		if (clan.getCastleId() > 0)
		{
			return clan.getName() + " holds another castle - the core does not let it register (make it NPC's first: Owner on that castle).";
		}
		if (!attack && (c.getOwnerId() <= 0))
		{
			return "A castle of the guards (NPC) has no clan defenders - give it an owner first.";
		}
		Player via = (gm.getClanId() == clan.getId()) ? gm : null;
		if (via == null)
		{
			final List<Player> online = AiClanCore.online(clan);
			via = online.isEmpty() ? null : online.get(0);
		}
		if (via == null)
		{
			return "Nobody of " + clan.getName() + " is online.";
		}
		if (siege.checkIsAttacker(clan) || siege.checkIsDefender(clan) || siege.checkIsDefenderWaiting(clan))
		{
			siege.removeSiegeClan(clan);
		}
		if (attack)
		{
			siege.registerAttacker(via, true);
		}
		else
		{
			siege.registerDefender(via, true);
			if (siege.checkIsDefenderWaiting(clan))
			{
				siege.approveSiegeDefenderClan(clan.getId());
			}
		}
		final boolean ok = attack ? siege.checkIsAttacker(clan) : siege.checkIsDefender(clan);
		log(c, "debug: GM - " + clan.getName() + (attack ? " в атаку" : " в защиту") + (ok ? "" : " - НЕ ЗАПИСАН (лимит кланов?)"));
		return ok ? clan.getName() + (attack ? " attacks " : " defends ") + c.getName() + "." : clan.getName() + " was NOT registered (the clan limit of the side?).";
	}

	private static String remove(Castle c, int clanId)
	{
		final Clan clan = AiClanCore.clan(clanId);
		if ((clan == null) || c.getSiege().isInProgress())
		{
			return clan == null ? "No clan " + clanId + "." : "Not during the siege.";
		}
		c.getSiege().removeSiegeClan(clan);
		log(c, "debug: GM - " + clan.getName() + " снят с осады");
		return clan.getName() + " is off the siege of " + c.getName() + ".";
	}

	private static String level5(int clanId)
	{
		final Clan clan = AiClanCore.clan(clanId);
		if (clan == null)
		{
			return "No clan " + clanId + ".";
		}
		if (clan.getLevel() < 5)
		{
			clan.changeLevel(5);
		}
		return clan.getName() + " is level " + clan.getLevel() + " (the leader has Seal of Ruler when online).";
	}

	// ---------------------------------------------------------------- the page

	/**
	 * {@code admin_aibot panel siege [what castle [clan|minutes|page] [page]]}: c - the castle page; sides - the sides page; start N;
	 * end; own clan (0 = NPC); pos; on the sides page a / d / r / o / l - attack, defend, remove, owner, level 5.
	 */
	static void admin(Player gm, String rest)
	{
		final String[] w = (rest == null) || rest.isBlank() ? new String[0] : rest.trim().split("\\s+");
		final String what = w.length > 0 ? w[0].toLowerCase() : "";
		final Castle c = w.length > 1 ? CastleManager.getInstance().getCastleById(parse(w[1])) : null;
		final int arg = w.length > 2 ? parse(w[2]) : 0;
		int page = w.length > 3 ? parse(w[3]) : 0;
		String note = "";
		boolean sides = false;
		boolean squads = false;
		if (what.equals("ssq"))
		{
			note = AiSigns.forcePeriodChange(gm); // Core 19.11b (user: "a GM button to switch the period").
		}
		if (c != null)
		{
			switch (what)
			{
				case "start" -> note = start(c, Math.max(5, Math.min(120, arg == 0 ? SHORT_10 : arg)), Math.max(0, Math.min(30, page)));
				case "quick" -> note = quick(gm, c, Math.max(5, Math.min(120, arg == 0 ? 120 : arg)), Math.max(0, Math.min(30, page)));
				case "mercs" -> note = AiSiege.forceMercs(c);
				case "smiths" -> note = AiSiegeSmith.run(gm, c); // Core 03.12: the test's Warsmiths (deleted after it).
				case "squads" -> squads = true;
				case "end" -> note = end(c);
				case "own" -> note = owner(c, arg);
				case "o" ->
				{
					note = owner(c, arg);
					sides = true;
				}
				case "a" ->
				{
					note = side(gm, c, arg, true);
					sides = true;
				}
				case "d" ->
				{
					note = side(gm, c, arg, false);
					sides = true;
				}
				case "r" ->
				{
					note = remove(c, arg);
					sides = true;
				}
				case "l" ->
				{
					note = level5(arg);
					sides = true;
				}
				case "pos" -> note = c.getSiege().isInProgress() ? "Put at their places: " + AiSiege.placeDuty(c) + "." : "Only during the siege.";
				case "sides" ->
				{
					sides = true;
					page = arg;
				}
				default ->
				{
				}
			}
		}
		final int width = AiPanel.width(gm);
		final StringBuilder sb = AiPanel.head(width, "Siege debug", null, c == null ? "siege" : sides ? "siege sides " + c.getResidenceId() + " " + page : squads ? "siege squads " + c.getResidenceId() : "siege c " + c.getResidenceId());
		if (!note.isEmpty())
		{
			sb.append("<table width=").append(width).append("><tr><td><font color=00FF00>").append(AiSocial.transliterate(note)).append("</font></td></tr></table>");
		}
		if (c == null)
		{
			list(sb, width);
		}
		else if (sides)
		{
			sides(sb, width, gm, c, page);
		}
		else if (squads)
		{
			squads(sb, width, c);
		}
		else
		{
			castle(sb, width, c);
		}
		HtmlUtil.sendCBHtml(gm, AiPanel.finish(sb));
	}

	private static void list(StringBuilder sb, int w)
	{
		// Core 19.11b: the Seven Signs week (the period, the winner, the seals) and the GM's "next period" button; the festival teams.
		sb.append("<table width=").append(w).append("><tr><td width=").append(w - 140).append("><font color=LEVEL>Seven Signs</font> <font color=").append(GRAY).append('>').append(AiSignsRules.periodLine()).append("</font></td><td width=140>").append(btn("Next SS period", "siege ssq", 130)).append("</td></tr></table>");
		sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Festival of Darkness: ").append(AiSocial.transliterate(AiFestival.describeTeams())).append("</font></td></tr></table><br1>");
		sb.append("<table width=").append(w).append("><tr><td width=100>Castle</td><td width=160>Owner</td><td width=220>Siege</td><td width=").append(Math.max(100, w - 580)).append(">Sides</td><td width=100></td></tr></table>");
		final SimpleDateFormat f = new SimpleDateFormat("dd.MM HH:mm");
		int i = 0;
		for (Castle c : AiSiege.castles())
		{
			final Siege s = c.getSiege();
			final Run run = RUNS.get(c.getResidenceId());
			final String when = s == null ? "-" : s.isInProgress() ? "<font color=FF5050>IN PROGRESS</font>" + ((run != null) && run.started && !run.done ? " (debug, " + Math.max(0, (run.endAt - System.currentTimeMillis()) / 60_000) + " min left)" : "") : f.format(s.getSiegeDate().getTime()) + ((run != null) && !run.done ? " <font color=LEVEL>(debug)</font>" : "");
			sb.append("<table width=").append(w).append(i++ % 2 == 1 ? "" : "").append("><tr><td width=100>").append(c.getName()).append("</td><td width=160>").append(ownerName(c)).append("</td><td width=220>").append(when).append("</td><td width=").append(Math.max(100, w - 580)).append("><font color=").append(GRAY).append(">att ").append(s == null ? 0 : s.getAttackerClans().size()).append(", def ").append(s == null ? 0 : s.getDefenderClans().size()).append("</font></td><td width=100>").append(btn("Open", "siege c " + c.getResidenceId(), 95)).append("</td></tr></table>");
		}
		sb.append("<br><table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Open a castle: the owner (NPC or a clan), the sides, Start (in 1 minute for 10 / 20 / 30 min), the log. Every running siege is logged to log\\aibots\\siege_&lt;castle&gt;.log.</font></td></tr></table>");
	}

	private static void castle(StringBuilder sb, int w, Castle c)
	{
		final Siege s = c.getSiege();
		final Run run = RUNS.get(c.getResidenceId());
		final int id = c.getResidenceId();
		final String state = s.isInProgress() ? "<font color=FF5050>IN PROGRESS</font>" + ((run != null) && run.started && !run.done ? ", debug: " + Math.max(0, (run.endAt - System.currentTimeMillis()) / 60_000) + " min left" : "") : "next " + new SimpleDateFormat("dd.MM HH:mm").format(s.getSiegeDate().getTime()) + ((run != null) && !run.done ? " <font color=LEVEL>(debug start)</font>" : "");
		sb.append("<table width=").append(w).append("><tr><td><font color=LEVEL>").append(c.getName()).append("</font> - owner ").append(ownerName(c)).append(", ").append(state).append("</td></tr></table>");
		sb.append("<table width=").append(w).append("><tr><td width=110><font color=").append(GRAY).append(">Attackers</font></td><td width=").append(w - 110).append('>').append(sideNames(s.getAttackerClans())).append("</td></tr></table>");
		sb.append("<table width=").append(w).append("><tr><td width=110><font color=").append(GRAY).append(">Defenders</font></td><td width=").append(w - 110).append('>').append(c.getOwnerId() > 0 ? ownerName(c) + " (owner)" + (s.getDefenderClans().size() > 1 ? ", " : "") : "the guards (NPC)").append(sideNamesExcept(s.getDefenderClans(), c.getOwnerId())).append("</td></tr></table>");
		sb.append("<table width=").append(w).append("><tr>");
		sb.append("<td width=100>").append(btn("Sides/Owner", "siege sides " + id, 96)).append("</td>");
		sb.append("<td width=85>").append(btn("Owner NPC", "siege own " + id + " 0", 80)).append("</td>");
		sb.append("<td width=75>").append(btn("End now", "siege end " + id, 70)).append("</td>");
		sb.append("<td width=105>").append(btn("Bots to places", "siege pos " + id, 100)).append("</td>");
		sb.append("<td width=95>").append(btn("Warsmiths", "siege smiths " + id, 90)).append("</td>");
		sb.append("<td width=75>").append(btn("Castles", "siege", 70)).append("</td>");
		sb.append("<td width=").append(Math.max(10, w - 535)).append(">&nbsp;</td></tr></table>");
		// Core 26.11 (user quiz 26.11): the quick test, the march, the squads, the mercenaries.
		sb.append("<table width=").append(w).append("><tr>");
		// Core 27.11 (user quiz 27.11): the test of the registered sides - teleport (everybody at the places) or march (the defenders in
		// at once, the attackers gather in the town and march for 20 min), 30 min / 1 h / 2 h.
		sb.append("<td width=75>").append(btn("TP 30m", "siege quick " + id + " 30 0", 70)).append("</td>");
		sb.append("<td width=75>").append(btn("TP 1h", "siege quick " + id + " 60 0", 70)).append("</td>");
		sb.append("<td width=75>").append(btn("TP 2h", "siege quick " + id + " 120 0", 70)).append("</td>");
		sb.append("<td width=90>").append(btn("March 30m", "siege quick " + id + " 30 20", 85)).append("</td>");
		sb.append("<td width=90>").append(btn("March 1h", "siege quick " + id + " 60 20", 85)).append("</td>");
		sb.append("<td width=90>").append(btn("March 2h", "siege quick " + id + " 120 20", 85)).append("</td>");
		sb.append("<td width=75>").append(btn("Squads", "siege squads " + id, 70)).append("</td>");
		sb.append("<td width=75>").append(btn("Mercs", "siege mercs " + id, 70)).append("</td>");
		sb.append("<td width=").append(Math.max(10, w - 645)).append(">&nbsp;</td></tr></table>");
		final AiSiegePlan.Plan plan = AiSiegePlan.of(c);
		sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Plan: ").append(AiSocial.transliterate(AiChronicle.cut(plan == null ? "-" : plan.describe(), 300))).append("</font></td></tr></table>");
		final String merc = AiSiege.mercState(c);
		if (!merc.isEmpty())
		{
			sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Mercenaries: ").append(merc).append("</font></td></tr></table>");
		}
		sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Test: the sides you registered (Sides), leaders Lv 5, fighters 40+. TP - everybody at the places at the start (the defenders inside); march - the defenders go in at once, the attackers gather in the town and march (20 min). A clan of the test without a Warsmith gets one for the test only (deleted after it); Warsmiths get the machines' crystals for the whole test. Map layer \"Осада\" at 127.0.0.1:8787.</font></td></tr></table>");
		sb.append("<br><font color=LEVEL>Log</font> <font color=").append(GRAY).append(">(newest first; also log\\aibots\\siege_").append(c.getName().toLowerCase()).append(".log)</font><br>");
		for (String l : lines(id, 20))
		{
			sb.append("<table width=").append(w).append("><tr><td><font color=").append(l.contains("***") || l.contains("===") ? "FFFFFF" : GRAY).append('>').append(AiSocial.transliterate(AiChronicle.cut(l, 240))).append("</font></td></tr></table>");
		}
	}

	/** Core 26.11: the squads of the war - task, alive, what they do, the members (HP, dead, lifting, risen, escort). */
	private static void squads(StringBuilder sb, int w, Castle c)
	{
		final int id = c.getResidenceId();
		sb.append("<table width=").append(w).append("><tr><td><font color=LEVEL>").append(c.getName()).append("</font> - squads</td><td width=80>").append(btn("Refresh", "siege squads " + id, 75)).append("</td><td width=80>").append(btn("Back", "siege c " + id, 75)).append("</td></tr></table>");
		final AiSiegePlan.Plan plan = AiSiegePlan.of(c);
		sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append('>').append(AiSocial.transliterate(AiChronicle.cut(plan == null ? "-" : plan.describe(), 300))).append("</font></td></tr></table>");
		final List<String[]> rows = AiSiegeWar.table(id);
		if (rows.isEmpty())
		{
			sb.append("<table width=").append(w).append("><tr><td>No squads: nobody on siege duty at this castle now (they gather from 30 min before the start).</td></tr></table>");
			return;
		}
		sb.append("<table width=").append(w).append("><tr><td width=40>Sq</td><td width=120>Clan</td><td width=90>Task</td><td width=50>Alive</td><td width=").append(w - 300).append(">Doing</td></tr></table>");
		int i = 0;
		for (String[] r : rows)
		{
			sb.append("<table width=").append(w).append(i++ % 2 == 1 ? "" : "").append("><tr><td width=40><font color=").append(r[0].startsWith("A") ? "FF5050" : "00FF00").append('>').append(r[0]).append("</font></td><td width=120>").append(r[1]).append("</td><td width=90>").append(AiSocial.transliterate(r[2])).append("</td><td width=50>").append(r[3]).append("</td><td width=").append(w - 300).append('>').append(AiSocial.transliterate(AiChronicle.cut(r[4].isEmpty() ? "-" : r[4], 120))).append("</td></tr></table>");
			sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append('>').append(AiSocial.transliterate(AiChronicle.cut(r[5], 260))).append("</font></td></tr></table>");
		}
		sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">* head of the squad (party leader); % HP; + lifts a corpse; esc escort; up risen, waits for a group; dead (lifted / not).</font></td></tr></table>");
	}

	private static final int SIDES_PAGE = 10;

	private static void sides(StringBuilder sb, int w, Player gm, Castle c, int page)
	{
		final Siege s = c.getSiege();
		final int id = c.getResidenceId();
		sb.append("<table width=").append(w).append("><tr><td><font color=LEVEL>").append(c.getName()).append("</font> - owner ").append(ownerName(c)).append(" - the sides</td><td width=80>").append(btn("Back", "siege c " + id, 75)).append("</td></tr></table>");
		sb.append("<table width=").append(w).append("><tr><td width=150>Clan</td><td width=30>Lv</td><td width=70>Online</td><td width=110>Here</td><td width=").append(Math.max(150, w - 360)).append(">Action</td></tr></table>");
		final Map<Integer, Clan> clans = new LinkedHashMap<>();
		if (gm.getClan() != null)
		{
			clans.put(gm.getClanId(), gm.getClan());
		}
		for (AiClan.State st : AiClan.states())
		{
			final Clan cl = st.clan();
			if (cl != null)
			{
				clans.putIfAbsent(cl.getId(), cl);
			}
		}
		final List<Clan> all = new ArrayList<>(clans.values());
		final int pages = Math.max(1, (all.size() + SIDES_PAGE - 1) / SIDES_PAGE);
		final int pg = Math.max(0, Math.min(pages - 1, page));
		final StringBuilder rows = new StringBuilder();
		int i = 0;
		for (Clan cl : all.subList(pg * SIDES_PAGE, Math.min(all.size(), (pg + 1) * SIDES_PAGE)))
		{
			final String here = cl.getId() == c.getOwnerId() ? "<font color=LEVEL>owner</font>" : s.checkIsAttacker(cl) ? "<font color=FF5050>attacker</font>" : s.checkIsDefender(cl) ? "<font color=00FF00>defender</font>" : cl.getCastleId() > 0 ? "<font color=" + GRAY + ">holds #" + cl.getCastleId() + "</font>" : "-";
			// User 19.11: a <tr bgcolor> row in one big table crashed the client (ListParser::CreateElementList) - one table per row,
			// like every other board page.
			rows.append("<table width=").append(w).append(i++ % 2 == 1 ? "" : "").append("><tr><td width=150>").append(cl.getName()).append(gm.getClanId() == cl.getId() ? " (GM)" : "").append("</td><td width=30>").append(cl.getLevel()).append("</td><td width=70>").append(AiClanCore.online(cl).size()).append('/').append(cl.getMembersCount()).append("</td><td width=110>").append(here).append("</td><td width=").append(Math.max(150, w - 360)).append('>');
			final String tail = " " + id + " " + cl.getId() + " " + pg;
			rows.append(link("Attack", "siege a" + tail)).append(" &nbsp; ").append(link("Defend", "siege d" + tail)).append(" &nbsp; ").append(link("Remove", "siege r" + tail)).append(" &nbsp; ").append(link("Owner", "siege o" + tail));
			if (cl.getLevel() < 5)
			{
				rows.append(" &nbsp; ").append(link("Lv 5", "siege l" + tail));
			}
			rows.append("</td></tr></table>");
		}
		sb.append(rows);
		if (pages > 1)
		{
			sb.append("<table width=").append(w).append("><tr><td>");
			for (int p = 0; p < pages; p++)
			{
				sb.append(p == pg ? "<font color=LEVEL>[" + (p + 1) + "]</font>" : link("[" + (p + 1) + "]", "siege sides " + id + " " + p)).append(" &nbsp; ");
			}
			sb.append("</td></tr></table>");
		}
		sb.append("<br><table width=").append(w).append("><tr><td><font color=").append(GRAY).append(">Vs NPC: Owner NPC on the castle page, then clans to Attack. Clan vs clan: Owner = a clan, others Attack (and Defend for its friends). A clan that holds a castle cannot register elsewhere (core rule). Seal of Ruler needs the attacking leader's clan level 4+ (Lv 5). Bots on duty from level ").append(MIN_LEVEL).append(".</font></td></tr></table>");
	}

	// ---------------------------------------------------------------- helpers

	private static String btn(String text, String cmd, int width)
	{
		return "<button value=\"" + text + "\" action=\"bypass admin_aibot panel " + cmd + "\"" + AiPanel.face(text) + ">";
	}

	private static String link(String text, String cmd)
	{
		return "<a action=\"bypass admin_aibot panel " + cmd + "\">" + text + "</a>";
	}

	private static int parse(String s)
	{
		try
		{
			return Integer.parseInt(s);
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	private static String ownerName(Castle c)
	{
		final Clan o = c.getOwner();
		return o == null ? "NPC" : o.getName();
	}

	private static String clanName(int id)
	{
		final Clan c = AiClanCore.clan(id);
		return c == null ? "#" + id : c.getName();
	}

	private static String doorName(Door d)
	{
		final String n = d.getName();
		return (n == null) || n.isBlank() ? "#" + d.getId() : n;
	}

	private static String sideNames(Iterable<SiegeClan> side)
	{
		final List<String> names = new ArrayList<>();
		for (SiegeClan sc : side)
		{
			names.add(clanName(sc.getClanId()));
		}
		return names.isEmpty() ? "-" : String.join(", ", names);
	}

	private static String sideNamesExcept(Iterable<SiegeClan> side, int except)
	{
		final List<String> names = new ArrayList<>();
		for (SiegeClan sc : side)
		{
			if (sc.getClanId() != except)
			{
				names.add(clanName(sc.getClanId()));
			}
		}
		return String.join(", ", names);
	}
}
