/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 26.11 (user quiz 26.11 "осады", 4 rounds): the siege as a war of squads - parties of up to 9 with roles (tank, healer, buffer,
 * damage) and a command channel under the clan leader; each squad has a task (attack: the seal, the gates on the route, a wall when
 * the side is strong, the control towers, the flag; defence: the artifact, behind the gate under attack, a sortie on the attackers'
 * flag and their reinforcements); death by the time count (a resurrection by a bishop or a scroll against getting up at the flag and
 * walking back with a group), escorts for a risen leader / healer, interceptions; siege golems and cannons of the dwarves; the
 * defenders' Mass Gatekeeper; the owner opens his gates outside a siege.
 * Body file (CLAUDE.md 2.3): sieges, parties, skills, items, NPC dialogs, doors.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.Tower;
import org.l2jmobius.gameserver.entity.actor.instance.Artefact;
import org.l2jmobius.gameserver.entity.actor.instance.Defender;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.groups.CommandChannel;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.mechanics.siege.Siege;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * The siege war of the bots (ARCHITECTURE 18zj). {@link #tick} every 3 s (AiSiege's fast tick): squads, parties, tasks, the dead and
 * their rescuers, escorts. {@link #act} - one bot's step in a running siege (AiSiege.botTick); {@link #inFight} - a better target while
 * fighting; {@link #getUp} - a dead bot lies or rises (AiBot's resurrection wait); {@link #onRisen} - it rose at the flag / castle.
 */
final class AiSiegeWar
{
	/** A squad's job. */
	enum Task
	{
		SEAL("печать"),
		BREACH("ворота"),
		WALL("стена"),
		TOWERS("башни"),
		FLAG("охрана флага"),
		ARTIFACT("артефакт"),
		GATE("у ворот"),
		SORTIE("вылазка");

		final String ru;

		Task(String ru)
		{
			this.ru = ru;
		}
	}

	static final int SQUAD_MAX = 9;
	private static final long PARTY_GAP_MS = 10_000;
	private static final long REGROUP_MS = 40_000;
	/** Core 27.11j: an attacker risen at the flag waits for a group of 4 up to this. */
	private static final long ATTACK_REGROUP_MS = 30_000;
	private static final long LEADER_REGROUP_MS = 90_000;
	private static final long LEADER_ALONE_MS = 180_000;
	private static final long FLAG_STICKY_MS = 20_000;
	private static final int RESCUE_RANGE = 3000;
	private static final double RES_BIAS = 0.7;
	private static final double PRIORITY_BIAS = 0.85;
	private static final int RUN = 150;
	private static final long GK_WAIT_MS = 9 * 60_000L;
	/** Siege summons (golem, Wild Hog Cannon, Swoop Cannon): skill id, crystal, crystals, gemstone, gemstones for 20 min. */
	/**
	 * {skill, crystal, crystals to call, gemstone, gemstones a minute}. Core 27.11 (user quiz 27.11: "the golem or the hog, Swoop for a
	 * replacement"): Wild Hog Cannon (B, 5 min cast), Siege Golem (C, 5 min cast) first - under the squad's cover; when the big one is
	 * lost or its cast broken, Swoop Cannon (A, 10 s cast) - {@link #BIG_LOST}.
	 */
	private static final int[][] ENGINES =
	{
		{
			299,
			1460,
			120,
			2132,
			30
		},
		{
			13,
			1459,
			300,
			2131,
			70
		},
		{
			448,
			1461,
			46,
			2132,
			21
		}
	};
	/** Core 27.11: after the big machine is lost (or its 5 min cast broken) the dwarf calls Swoop Cannon this long. */
	private static final long BIG_LOST_MS = 10 * 60_000L;
	/** Core 27.11: bot -> when its big machine was lost or its cast broken. */
	private static final Map<String, Long> BIG_LOST = new ConcurrentHashMap<>();
	/** Core 27.11: bot -> the big machine it is calling (the start of the cast) - to see a broken cast. */
	private static final Map<String, Long> BIG_CAST = new ConcurrentHashMap<>();
	/** Core 27.11: bot -> it had a big machine out (to see it lost). */
	private static final Set<String> BIG_OUT = ConcurrentHashMap.newKeySet();

	/** A squad: a party of the bots of one clan. */
	static final class Squad
	{
		final int id;
		final int castleId;
		final int clanId;
		final List<String> names = new CopyOnWriteArrayList<>();
		volatile String head = "";
		volatile Task task;
		volatile boolean attack;
		volatile String doing = "";
		volatile long taskAt;
		volatile long partyAt;
		volatile long flagUntil;
		/** GATE: the index of the route gate it holds. */
		volatile int gate;
		/** Core 27.11c (user quiz 27.11 "reinforcement"): out at the front gate for its defenders (the gate it went to). */
		volatile boolean reinforcing;
		volatile String reinforceGate = "";
		volatile long reinforceAt;
		/** Core 27.11i (user quiz 27.11, round 9): a gate squad called to the artifact hall by its defenders (since when). */
		volatile boolean helping;
		volatile long helpAt;

		Squad(int id, int castleId, int clanId)
		{
			this.id = id;
			this.castleId = castleId;
			this.clanId = clanId;
		}

		String label()
		{
			return (attack ? "A" : "D") + id;
		}
	}

	/** A dead member waiting: who resurrects it. */
	static final class Corpse
	{
		final String name;
		final long at;
		volatile String rezzer;
		volatile long rezzerAt;
		volatile double eta = Double.MAX_VALUE;
		volatile boolean upLogged;

		Corpse(String name, long at)
		{
			this.name = name;
			this.at = at;
		}
	}

	/** A member that rose at the flag / in the castle and waits for its group. */
	record Risen(long at, int x, int y, int z, boolean priority)
	{
	}

	/** The war of one castle. */
	static final class War
	{
		final int castleId;
		final List<Squad> squads = new CopyOnWriteArrayList<>();
		final Map<String, Squad> byBot = new ConcurrentHashMap<>();
		final Map<String, Corpse> corpses = new ConcurrentHashMap<>();
		final Map<String, Risen> risen = new ConcurrentHashMap<>();
		/** Escort name -> the one it guards (a risen leader / healer, or a rescuer). */
		final Map<String, String> escorts = new ConcurrentHashMap<>();
		final Set<String> escortHere = ConcurrentHashMap.newKeySet();
		final Set<Integer> channels = ConcurrentHashMap.newKeySet();
		volatile int nextId = 1;
		volatile long sealSaidAt;
		/** Core 27.11d (user quiz 27.11: "2-3 block the stairs - tanks, then melee"): leader's clan id -> the foot of his stairs and its guards. */
		final Map<Integer, AiSiegePlan.Pt> stairs = new ConcurrentHashMap<>();
		final Map<Integer, List<String>> stairGuards = new ConcurrentHashMap<>();
		/** Core 27.11i: the leaders whose run to the seal was logged. */
		final Set<String> runStarted = ConcurrentHashMap.newKeySet();
		/** Core 27.11i: the artifact hall without attackers since (0 - attackers in it), for the end of the help. */
		volatile long hallCleanSince;
		/**
		 * Core 27.11j (user quiz 27.11, round 10: "a wave of the whole coalition"): the last breach (its gate), the point the attack gathers
		 * at behind it, since when, and whether the wave went in.
		 */
		volatile String waveKey = "";
		volatile String waveLabel = "";
		volatile AiSiegePlan.Pt waveAt;
		volatile long waveSince;
		volatile boolean wavePush = true;
		/** Core 27.11j (round 10: "the leader's squad and one more squad escort him to the seal"): attacking clan id -> its escort squad. */
		final Map<Integer, Integer> escortSquad = new ConcurrentHashMap<>();
		/** Core 27.11 (user quiz 27.11: "the towers after the first gate"): the one attacking squad on the control towers (0 - none). */
		volatile int towerSquad;
		/** Core 27.11: the defenders' pair at the control towers. */
		final Set<String> towerGuards = ConcurrentHashMap.newKeySet();
		/** Core 27.11: a ranged defender -> when it started for its wall post (unreachable after a minute - the courtyard). */
		final Map<String, Long> wallSince = new ConcurrentHashMap<>();
		/** Core 27.11c (user quiz 27.11: "sorties very rare, practically never, only with a great advantage"): the squad out, till when. */
		volatile int sortieSquad;
		volatile long sortieUntil;
		volatile long sortieNext;
		volatile long reinforceNext;

		War(int castleId)
		{
			this.castleId = castleId;
		}

		Squad squadOf(String name)
		{
			return byBot.get(name.toLowerCase());
		}

		List<Squad> of(int clanId)
		{
			final List<Squad> out = new ArrayList<>();
			for (Squad q : squads)
			{
				if (q.clanId == clanId)
				{
					out.add(q);
				}
			}
			out.sort(Comparator.comparingInt(q -> q.id));
			return out;
		}

		/** The rescuer job of a bot: the corpse it goes to. */
		Corpse rescueOf(String rezzer)
		{
			for (Corpse k : corpses.values())
			{
				if (rezzer.equalsIgnoreCase(k.rezzer))
				{
					return k;
				}
			}
			return null;
		}
	}

	private static final Map<Integer, War> WARS = new ConcurrentHashMap<>();
	private static final Map<String, Long> GK_AT = new ConcurrentHashMap<>();
	private static final Map<String, Integer> SEAL_TRY = new ConcurrentHashMap<>();
	private static final Map<String, Long> SAID = new ConcurrentHashMap<>();
	private static final Map<String, Long> ENGINE_AT = new ConcurrentHashMap<>();
	/** The towers of each castle under siege (one scan of the world every 6 s: the visible-range search reaches ~2 regions only). */
	private static final Map<Integer, List<Tower>> TOWERS = new ConcurrentHashMap<>();
	private static long _towersAt;

	private AiSiegeWar()
	{
	}

	static War war(int castleId)
	{
		return WARS.get(castleId);
	}

	static Squad squadOf(AiBot bot)
	{
		for (War w : WARS.values())
		{
			final Squad q = w.squadOf(bot.getName());
			if (q != null)
			{
				return q;
			}
		}
		return null;
	}

	/** The siege is over: the squads go (their parties stay until the bots' own logic breaks them). */
	static void reset(int castleId)
	{
		AiSiegeDefence.reset(castleId); // Core 27.11c: posts, heights, door traffic.
		AiSiegeClimb.reset(); // Core 27.11d: the leaders' paths up to the artifact.
		final War w = WARS.remove(castleId);
		if (w != null)
		{
			for (String n : w.byBot.keySet())
			{
				SEAL_TRY.remove(n);
				GK_AT.remove(n);
			}
		}
	}

	// ---------------------------------------------------------------- the war tick (3 s)

	static void tick(long now)
	{
		AiSiegePlan.tick();
		if ((now - _towersAt) > 6000)
		{
			_towersAt = now;
			scanTowers();
		}
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Siege s = c.getSiege();
			if (s == null)
			{
				continue;
			}
			final List<AiBot> duty = AiSiege.dutyBots(c.getResidenceId());
			if (duty.isEmpty())
			{
				if (!s.isInProgress())
				{
					WARS.remove(c.getResidenceId());
				}
				continue;
			}
			final War w = WARS.computeIfAbsent(c.getResidenceId(), War::new);
			final AiSiegePlan.Plan p = AiSiegePlan.of(c);
			try
			{
				form(w, c, s, duty);
				if (s.isInProgress() || ((s.getSiegeDate().getTimeInMillis() - now) < (20 * 60_000L)))
				{
					parties(w, c, now);
				}
				tasks(w, c, s, p, now);
				artHelp(w, c, s, now); // Core 27.11i (user quiz 27.11, round 9): the artifact's defenders call for help.
				if (s.isInProgress() && (p != null) && p.ready)
				{
					wave(w, c, s, p, now); // Core 27.11j (user quiz 27.11, round 10): the attack goes in as one wave.
				}
				if (s.isInProgress() && (p != null) && p.ready)
				{
					towerJobs(w, c, s, p, now); // Core 27.11
				}
				if (s.isInProgress())
				{
					corpses(w, c, s, now);
					rescues(w, c, s, now);
					if ((p != null) && p.ready)
					{
						AiSiegeDoors.tick(c, s, p, now); // Core 27.11c: the keepers open / shut the doors between the halls.
					}
				}
			}
			catch (Exception e)
			{
				AiSiegeDebug.log(c, "war tick EXCEPTION " + e);
			}
		}
	}

	private static void scanTowers()
	{
		final Map<Integer, Artefact> arts = new LinkedHashMap<>();
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Artefact a = c.getArtefacts().stream().findFirst().orElse(null);
			if ((c.getSiege() != null) && c.getSiege().isInProgress() && (a != null))
			{
				arts.put(c.getResidenceId(), a);
			}
		}
		if (arts.isEmpty())
		{
			TOWERS.clear();
			return;
		}
		final Map<Integer, List<Tower>> found = new LinkedHashMap<>();
		for (org.l2jmobius.gameserver.entity.WorldObject o : World.getVisibleObjects())
		{
			if (o instanceof Tower t)
			{
				for (Map.Entry<Integer, Artefact> e : arts.entrySet())
				{
					if (e.getValue().calculateDistance2D(t) < 9000)
					{
						found.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(t);
						break;
					}
				}
			}
		}
		TOWERS.clear();
		TOWERS.putAll(found);
	}

	/** The squads of every clan on duty: balanced by role on the first gathering, newcomers fill the gaps. */
	private static void form(War w, Castle c, Siege s, List<AiBot> duty)
	{
		final Map<String, AiBot> on = new LinkedHashMap<>();
		for (AiBot b : duty)
		{
			on.put(b.getName().toLowerCase(), b);
		}
		for (Squad q : w.squads)
		{
			for (String n : q.names)
			{
				if (!on.containsKey(n))
				{
					q.names.remove(n);
					w.byBot.remove(n);
				}
			}
			if (q.names.isEmpty())
			{
				w.squads.remove(q);
			}
		}
		final Map<Integer, List<AiBot>> fresh = new LinkedHashMap<>();
		for (AiBot b : on.values())
		{
			final Player p = b.getPlayer();
			if ((p == null) || (p.getClan() == null) || w.byBot.containsKey(b.getName().toLowerCase()))
			{
				continue;
			}
			fresh.computeIfAbsent(p.getClanId(), k -> new ArrayList<>()).add(b);
		}
		for (Map.Entry<Integer, List<AiBot>> e : fresh.entrySet())
		{
			final List<Squad> own = w.of(e.getKey());
			final Clan clan = AiClanCore.clan(e.getKey());
			final String leaderName = clan == null ? "" : AiClanCore.leaderName(clan).toLowerCase();
			final List<AiBot> list = new ArrayList<>(e.getValue());
			// Healers first, then tanks, buffers, the rest: every squad gets its share of each.
			list.sort(Comparator.comparingInt(b -> rank(b.getPlayer())));
			if (own.isEmpty())
			{
				final int n = Math.max(1, (list.size() + SQUAD_MAX - 1) / SQUAD_MAX);
				for (int i = 0; i < n; i++)
				{
					final Squad q = new Squad(w.nextId++, c.getResidenceId(), e.getKey());
					w.squads.add(q);
					own.add(q);
				}
			}
			for (AiBot b : list)
			{
				final String name = b.getName().toLowerCase();
				Squad to = null;
				if (name.equals(leaderName))
				{
					to = own.get(0);
					final Squad first = to;
					if (first.names.size() >= SQUAD_MAX)
					{
						final String out = first.names.stream().filter(x -> !x.equals(first.head)).reduce((a, z) -> z).orElse(null);
						if (out != null)
						{
							first.names.remove(out);
							w.byBot.remove(out);
							final AiBot ob = AiBotManager.getInstance().getBot(out);
							if (ob != null)
							{
								place(w, c, own, ob, out, -1);
							}
						}
					}
				}
				place(w, c, own, b, name, to == null ? -1 : own.indexOf(to));
			}
			for (Squad q : own)
			{
				pickHead(q, leaderName);
			}
			AiSiegeDebug.log(c, "отряды " + (clan == null ? "#" + e.getKey() : clan.getName()) + ": " + describe(own));
		}
	}

	private static void place(War w, Castle c, List<Squad> own, AiBot b, String name, int forced)
	{
		Squad best = forced >= 0 ? own.get(forced) : null;
		if (best == null)
		{
			final int r = rank(b.getPlayer());
			for (Squad q : own)
			{
				if (q.names.size() >= SQUAD_MAX)
				{
					continue;
				}
				if ((best == null) || (count(q, r) < count(best, r)) || ((count(q, r) == count(best, r)) && (q.names.size() < best.names.size())))
				{
					best = q;
				}
			}
		}
		if (best == null)
		{
			best = new Squad(w.nextId++, c.getResidenceId(), own.isEmpty() ? b.getPlayer().getClanId() : own.get(0).clanId);
			w.squads.add(best);
			own.add(best);
		}
		best.names.add(name);
		w.byBot.put(name, best);
	}

	/** 0 healer, 1 tank, 2 buffer, 3 damage. */
	private static int rank(Player p)
	{
		if (p == null)
		{
			return 3;
		}
		final AiTactics.Role r = AiTactics.role(p);
		return r == AiTactics.Role.HEALER ? 0 : r == AiTactics.Role.TANK ? 1 : r == AiTactics.Role.BUFFER ? 2 : 3;
	}

	private static int count(Squad q, int rank)
	{
		int n = 0;
		for (String m : q.names)
		{
			final AiBot b = AiBotManager.getInstance().getBot(m);
			if ((b != null) && (rank(b.getPlayer()) == rank))
			{
				n++;
			}
		}
		return n;
	}

	private static void pickHead(Squad q, String leaderName)
	{
		if (q.names.contains(leaderName))
		{
			q.head = leaderName;
			return;
		}
		if (q.names.contains(q.head))
		{
			return;
		}
		String head = null;
		for (String m : q.names)
		{
			final AiBot b = AiBotManager.getInstance().getBot(m);
			if ((b != null) && (rank(b.getPlayer()) == 1))
			{
				head = m;
				break;
			}
		}
		q.head = head != null ? head : q.names.isEmpty() ? "" : q.names.get(0);
	}

	private static String describe(List<Squad> own)
	{
		final StringBuilder sb = new StringBuilder();
		for (Squad q : own)
		{
			sb.append(sb.length() == 0 ? "" : "; ").append('#').append(q.id).append(" [").append(q.head).append("] ").append(q.names.size()).append(':');
			for (String m : q.names)
			{
				final AiBot b = AiBotManager.getInstance().getBot(m);
				sb.append(' ').append(b == null ? m : b.getName()).append('(').append(b == null || b.getPlayer() == null ? "?" : AiTactics.role(b.getPlayer()).name().toLowerCase()).append(')');
			}
		}
		return sb.toString();
	}

	/** Every squad a party under its head; two squads and more of a clan - a command channel when the head can make one. */
	private static void parties(War w, Castle c, long now)
	{
		for (Squad q : w.squads)
		{
			if ((now - q.partyAt) < PARTY_GAP_MS)
			{
				continue;
			}
			q.partyAt = now;
			final AiBot hb = AiBotManager.getInstance().getBot(q.head);
			final Player h = hb == null ? null : hb.getPlayer();
			if ((h == null) || h.isDead())
			{
				continue;
			}
			if (h.isInParty() && !h.getParty().isLeader(h))
			{
				hb.leaveParty();
			}
			for (String m : q.names)
			{
				if (m.equals(q.head))
				{
					continue;
				}
				final AiBot mb = AiBotManager.getInstance().getBot(m);
				final Player mp = mb == null ? null : mb.getPlayer();
				if ((mp == null) || mp.isDead() || (mp.isInParty() && (mp.getParty() == h.getParty())))
				{
					continue;
				}
				if (mp.isInParty())
				{
					mb.leaveParty();
				}
				AiSocial.invite(h, mp);
			}
		}
		for (Squad first : w.squads)
		{
			final List<Squad> own = w.of(first.clanId);
			if ((own.size() < 2) || (own.get(0) != first) || w.channels.contains(first.clanId))
			{
				continue;
			}
			final AiBot hb = AiBotManager.getInstance().getBot(first.head);
			final Player h = hb == null ? null : hb.getPlayer();
			if ((h == null) || (h.getParty() == null) || !h.getParty().isLeader(h))
			{
				continue;
			}
			if (!h.getParty().isInCommandChannel() && (h.getSkillLevel(AiRaid.CLAN_IMPERIUM) <= 0) && (h.getInventory().getItemByItemId(AiRaid.STRATEGY_GUIDE) == null))
			{
				w.channels.add(first.clanId); // Neither Clan Imperium nor a Strategy Guide: the squads fight side by side.
				continue;
			}
			final CommandChannel cc = h.getParty().isInCommandChannel() ? h.getParty().getCommandChannel() : new CommandChannel(h);
			boolean all = true;
			for (Squad q : own)
			{
				final AiBot qb = AiBotManager.getInstance().getBot(q.head);
				final Party party = qb == null || qb.getPlayer() == null ? null : qb.getPlayer().getParty();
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
			if (all)
			{
				w.channels.add(first.clanId);
				AiSiegeDebug.log(c, "командный канал " + h.getClan().getName() + " у " + h.getName() + ": " + own.size() + " отрядов");
			}
		}
	}

	// ---------------------------------------------------------------- tasks

	private static void tasks(War w, Castle c, Siege s, AiSiegePlan.Plan p, long now)
	{
		final Map<Integer, List<Squad>> byClan = new LinkedHashMap<>();
		for (Squad q : w.squads)
		{
			byClan.computeIfAbsent(q.clanId, k -> new ArrayList<>()).add(q);
		}
		final double attackPower = power(w, s, true);
		final double defencePower = power(w, s, false);
		for (Map.Entry<Integer, List<Squad>> e : byClan.entrySet())
		{
			final Clan clan = AiClanCore.clan(e.getKey());
			if (clan == null)
			{
				continue;
			}
			final List<Squad> own = e.getValue();
			own.sort(Comparator.comparingInt(q -> q.id));
			final boolean attack = s.checkIsAttacker(clan);
			final String leaderName = AiClanCore.leaderName(clan).toLowerCase();
			Squad main = own.get(0);
			for (Squad q : own)
			{
				q.attack = attack;
				if (q.names.contains(leaderName))
				{
					main = q;
				}
			}
			final List<Squad> others = new ArrayList<>(own);
			others.remove(main);
			set(c, main, attack ? Task.SEAL : Task.ARTIFACT, now);
			if (attack)
			{
				// Core 27.11j (user quiz 27.11, round 10): the leader's second squad (the first other one with 2+ alive) escorts him to the seal.
				Squad esc = null;
				for (Squad q : others)
				{
					if ((alive(q) >= 2) && ((esc == null) || (alive(q) > alive(esc))))
					{
						esc = q;
					}
				}
				if (esc != null)
				{
					w.escortSquad.put(e.getKey(), esc.id);
				}
				else
				{
					w.escortSquad.remove(e.getKey());
				}
				final boolean wallUsable = p.ready && (p.wall() != null) && (p.nextWallGate() != null);
				final boolean towers = towersStanding(c);
				for (int i = 0; i < others.size(); i++)
				{
					final Squad q = others.get(i);
					Task t = Task.BREACH;
					if (wallUsable && (others.size() >= 2) && (i == (others.size() - 1)))
					{
						t = Task.WALL;
					}
					else if (towers && (w.towerSquad == q.id))
					{
						t = Task.TOWERS; // Core 27.11: the coalition's one squad on the towers (picked below).
					}
					if (now < q.flagUntil)
					{
						t = Task.FLAG;
					}
					set(c, q, t, now);
				}
				flagDanger(w, c, s, clan, others, now);
			}
			else
			{
				final boolean owner = clan.getId() == c.getOwnerId();
				if (owner)
				{
					sortieWatch(w, c, s, p, others, attackPower, defencePower, now);
				}
				int gateNo = 0;
				for (int i = 0; i < others.size(); i++)
				{
					final Squad q = others.get(i);
					Task t = Task.GATE;
					if (!owner && outside(q, p))
					{
						t = Task.SORTIE; // An ally's defenders are sent out of the zone at the start: they hunt outside (user quiz 26.11).
					}
					else if (owner && (q.id == w.sortieSquad))
					{
						t = Task.SORTIE; // Core 27.11c: the rare sortie (sortieWatch).
					}
					if (t == Task.GATE)
					{
						q.gate = gateNo++;
					}
					set(c, q, t, now);
				}
				if (owner)
				{
					reinforce(w, c, s, p, others, now);
				}
			}
		}
	}

	/** Core 27.11i: the hall of the artifact - attackers / defenders counted within this of it. */
	private static final int HALL_RANGE = 900;
	/** Core 27.11i: the hall clean this long - the called squads go back to their gates. */
	private static final long HELP_CLEAN_MS = 30_000;

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9, "when losing, 1-2 squads"): the artifact squads of the defence never leave the hall; they
	 * call for help when an attacking leader reads the seal, the attackers in the hall are 1.5 times their men there (3 at least), or half
	 * of an artifact squad is dead - the nearest gate squad comes (two when the seal is read or the attackers are 2.5 times more); the called
	 * go back to their gates after {@value #HELP_CLEAN_MS} ms of a hall without attackers.
	 */
	private static void artHelp(War w, Castle c, Siege s, long now)
	{
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		if ((art == null) || !s.isInProgress())
		{
			return;
		}
		final int attackers = countNear(art, s, 1, HALL_RANGE);
		final int ours = countNear(art, s, 2, HALL_RANGE);
		boolean sealing = false;
		for (Player o : World.getVisibleObjectsInRange(art, Player.class, 400))
		{
			if (!o.isDead() && (o.getClan() != null) && (side(s, o.getClan()) == 1) && AiSiege.isLeaderSealing(o))
			{
				sealing = true;
				break;
			}
		}
		boolean halfDead = false;
		for (Squad q : w.squads)
		{
			if (!q.attack && (q.task == Task.ARTIFACT) && (q.names.size() >= 2) && ((alive(q) * 2) <= q.names.size()))
			{
				halfDead = true;
			}
		}
		final List<Squad> helping = new ArrayList<>();
		for (Squad q : w.squads)
		{
			if (!q.attack && q.helping)
			{
				helping.add(q);
			}
		}
		if (attackers == 0)
		{
			if (w.hallCleanSince == 0)
			{
				w.hallCleanSince = now;
			}
			if (!helping.isEmpty() && ((now - w.hallCleanSince) > HELP_CLEAN_MS))
			{
				for (Squad q : helping)
				{
					q.helping = false;
				}
				AiSiegeDebug.log(c, "помощь артефакту окончена: зал чист " + (HELP_CLEAN_MS / 1000) + " с - " + helping.stream().map(Squad::label).reduce((a, b) -> a + ", " + b).orElse("") + " назад к воротам");
			}
			return;
		}
		w.hallCleanSince = 0;
		final boolean losing = (attackers >= 3) && (attackers >= (ours * 1.5));
		if (!sealing && !losing && !halfDead)
		{
			return;
		}
		final int want = sealing || (attackers >= (ours * 2.5)) ? 2 : 1;
		if (helping.size() >= want)
		{
			return;
		}
		final List<Squad> cands = new ArrayList<>();
		for (Squad q : w.squads)
		{
			if (!q.attack && !q.helping && (q.task == Task.GATE) && !q.reinforcing && (alive(q) >= 2))
			{
				cands.add(q);
			}
		}
		cands.sort(Comparator.comparingDouble(q -> squadDist(q, art)));
		final List<String> called = new ArrayList<>();
		for (Squad q : cands)
		{
			if ((helping.size() + called.size()) >= want)
			{
				break;
			}
			q.helping = true;
			q.helpAt = now;
			called.add(q.label());
		}
		if (!called.isEmpty())
		{
			AiSiegeDebug.log(c, "зов на помощь к артефакту (" + (sealing ? "читают печать" : losing ? "атакующих " + attackers + " против " + ours : "пол-отряда артефакта мертвы") + "): идут " + String.join(", ", called));
		}
	}

	/** Core 27.11i: the players of a side alive in the siege's zone within {@code range} of {@code eye}. */
	private static int countNear(org.l2jmobius.gameserver.entity.WorldObject eye, Siege s, int side, int range)
	{
		int n = 0;
		for (Player o : World.getVisibleObjectsInRange(eye, Player.class, range))
		{
			if (!o.isDead() && (o.getClan() != null) && (side(s, o.getClan()) == side) && s.checkIfInZone(o))
			{
				n++;
			}
		}
		return n;
	}

	/** Core 27.11i: the distance of a squad's nearest live member to {@code eye}. */
	private static double squadDist(Squad q, org.l2jmobius.gameserver.entity.WorldObject eye)
	{
		double best = Double.MAX_VALUE;
		for (String n : q.names)
		{
			final Player m = player(n);
			if ((m != null) && !m.isDead())
			{
				best = Math.min(best, m.calculateDistance2D(eye));
			}
		}
		return best;
	}

	private static final long SORTIE_MS = 3 * 60_000L;
	private static final long SORTIE_GAP_MS = 15 * 60_000L;
	private static final long REINFORCE_MS = 5 * 60_000L;
	private static final long REINFORCE_GAP_MS = 3 * 60_000L;

	/**
	 * Core 27.11c (user quiz 27.11: "a sortie and back - very rare, practically never, only with a great advantage"): the owner's last squad
	 * goes out when the defence is at least twice the attack (the sum of the levels alive), not more often than once in 15 min, for 3 min at
	 * most; back when the time is up, the advantage falls below 1.5, half the squad is dead or the gate out would not open for a minute.
	 */
	private static void sortieWatch(War w, Castle c, Siege s, AiSiegePlan.Plan p, List<Squad> own, double attack, double defence, long now)
	{
		if (!s.isInProgress() || !p.ready)
		{
			w.sortieSquad = 0;
			return;
		}
		if (w.sortieSquad != 0)
		{
			Squad sq = null;
			for (Squad q : own)
			{
				if (q.id == w.sortieSquad)
				{
					sq = q;
				}
			}
			String end = null;
			if (sq == null)
			{
				end = "отряда нет";
			}
			else if (now >= w.sortieUntil)
			{
				end = "время вышло";
			}
			else if (defence < (attack * 1.5))
			{
				end = "перевес ушёл (" + (int) defence + " против " + (int) attack + ")";
			}
			else if ((alive(sq) * 2) < sq.names.size())
			{
				end = "потеряли половину";
			}
			else if (sq.names.stream().anyMatch(n -> AiSiegeDoors.waitMs(n) > 60_000) && !outside(sq, p))
			{
				end = "ворота наружу так и не открыли (враги у ворот)";
			}
			if (end != null)
			{
				AiSiegeDebug.log(c, "вылазка " + (sq == null ? "" : sq.label() + " ") + "окончена: " + end + " - назад в замок");
				w.sortieSquad = 0;
			}
			return;
		}
		if ((own.size() >= 2) && (attack > 0) && (defence >= (attack * 2.0)) && (now >= w.sortieNext))
		{
			final Squad sq = own.get(own.size() - 1);
			w.sortieSquad = sq.id;
			w.sortieUntil = now + SORTIE_MS;
			w.sortieNext = now + SORTIE_GAP_MS;
			AiSiegeDebug.log(c, "вылазка: защита " + (int) defence + " против " + (int) attack + " (вдвое больше) - отряд " + sq.label() + " (" + clanName(sq.clanId) + ") выходит на 3 мин");
		}
	}

	private static int alive(Squad q)
	{
		int n = 0;
		for (String m : q.names)
		{
			final Player p = player(m);
			if ((p != null) && !p.isDead())
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * Core 27.11c (user quiz 27.11 "reinforcement"): the front gate at half its HP or less, the attackers at it 1.5 times our men there (3
	 * at least), the hall behind it still clean - the deepest gate squad comes out to the front (its keeper opens the inner gate); back with
	 * the others when the front gate falls (their gate is the next one again), when the attackers leave it, after 5 min.
	 */
	private static void reinforce(War w, Castle c, Siege s, AiSiegePlan.Plan p, List<Squad> own, long now)
	{
		if (!s.isInProgress() || !p.ready)
		{
			return;
		}
		final List<AiSiegePlan.Gate> standing = new ArrayList<>();
		for (AiSiegePlan.Gate g : p.route)
		{
			if (!g.wall && !g.down())
			{
				standing.add(g);
			}
		}
		final AiSiegePlan.Gate front = standing.isEmpty() ? null : standing.get(0);
		for (Squad q : own)
		{
			if (!q.reinforcing)
			{
				continue;
			}
			String end = null;
			if ((front == null) || !front.name.equals(q.reinforceGate))
			{
				end = "ворота пали - отход со всеми";
			}
			else if (countAt(front, s, 1, front.out, 1500) < 3)
			{
				end = "атакующие ушли от ворот";
			}
			else if ((now - q.reinforceAt) > REINFORCE_MS)
			{
				end = "5 мин";
			}
			if (end != null)
			{
				q.reinforcing = false;
				w.reinforceNext = now + REINFORCE_GAP_MS;
				AiSiegeDebug.log(c, "подкрепление " + q.label() + " окончено: " + end);
			}
			else
			{
				q.gate = 0;
				return; // One at a time.
			}
		}
		if ((standing.size() < 2) || (front.hpPct() > 50) || (now < w.reinforceNext) || (q0(own) == null))
		{
			return;
		}
		final int attackers = countAt(front, s, 1, front.out, 1500);
		final int ours = countAt(front, s, 2, front.in, 1200);
		if ((attackers < 3) || (attackers < (ours * 1.5)) || (countAt(front, s, 1, standing.get(1).out, 1200) > 0))
		{
			return;
		}
		Squad best = null;
		for (Squad q : own)
		{
			if ((q.task == Task.GATE) && (q.gate > 0) && (alive(q) >= 2) && ((best == null) || (q.gate > best.gate)))
			{
				best = q;
			}
		}
		if (best == null)
		{
			return;
		}
		best.reinforcing = true;
		best.reinforceGate = front.name;
		best.reinforceAt = now;
		AiSiegeDebug.log(c, "подкрепление: " + front.label() + " " + front.hpPct() + "%, у ворот атакующих " + attackers + " против " + ours + " наших - отряд " + best.label() + " выходит к ним");
		best.gate = 0;
	}

	private static Squad q0(List<Squad> own)
	{
		for (Squad q : own)
		{
			if ((q.task == Task.GATE) && (q.gate == 0))
			{
				return q;
			}
		}
		return null;
	}

	/** The alive players of a siege side (1 attack, 2 defence) within {@code range} of a point near a gate (the gate's leaf is the eye). */
	private static int countAt(AiSiegePlan.Gate g, Siege s, int side, AiSiegePlan.Pt at, int range)
	{
		Door eye = null;
		for (int id : g.doors)
		{
			eye = eye != null ? eye : AiSiegePlan.door(id);
		}
		if ((eye == null) || (at == null))
		{
			return 0;
		}
		int n = 0;
		for (Player o : World.getVisibleObjectsInRange(eye, Player.class, range + 1200))
		{
			if (!o.isDead() && (o.getClan() != null) && (side(s, o.getClan()) == side) && s.checkIfInZone(o) && (Math.hypot(o.getX() - at.x(), o.getY() - at.y()) <= range))
			{
				n++;
			}
		}
		return n;
	}

	/**
	 * Core 27.11 (user quiz 27.11: "the control towers after the first gate; the defence keeps a pair of fighters by them"): one attacking
	 * squad (not a leader's, the biggest of the rest) goes for the towers once the outer gate is down; the defence keeps two fighters of
	 * its biggest gate squad by the towers while they stand.
	 */
	private static void towerJobs(War w, Castle c, Siege s, AiSiegePlan.Plan p, long now)
	{
		final boolean towers = towersStanding(c);
		final boolean gateDown = p.ready && !p.route.isEmpty() && p.route.get(0).down();
		if (!towers)
		{
			w.towerSquad = 0;
			w.towerGuards.clear();
			return;
		}
		if (gateDown && (w.towerSquad == 0))
		{
			Squad best = null;
			for (Squad q : w.squads)
			{
				if (q.attack && ((q.task == Task.BREACH) || (q.task == Task.WALL)) && ((best == null) || (q.names.size() > best.names.size())))
				{
					best = q;
				}
			}
			if (best != null)
			{
				w.towerSquad = best.id;
				set(c, best, Task.TOWERS, now);
				AiSiegeDebug.log(c, "внешние ворота пали - отряд " + best.label() + " (" + clanName(best.clanId) + ") идёт на контрольные башни");
			}
		}
		if (w.towerGuards.size() < 2)
		{
			Squad big = null;
			for (Squad q : w.squads)
			{
				if (!q.attack && (q.task == Task.GATE) && ((big == null) || (q.names.size() > big.names.size())))
				{
					big = q;
				}
			}
			if (big != null)
			{
				for (String n : big.names)
				{
					final Player m = player(n);
					if ((w.towerGuards.size() < 2) && (m != null) && !m.isDead() && (rank(m) != 0) && (rank(m) != 2) && !w.towerGuards.contains(n))
					{
						w.towerGuards.add(n);
					}
				}
			}
		}
	}

	private static void set(Castle c, Squad q, Task t, long now)
	{
		if (q.task != t)
		{
			if (q.task != null)
			{
				AiSiegeDebug.log(c, "отряд " + q.label() + " (" + clanName(q.clanId) + ", " + q.head + "): " + q.task.ru + " → " + t.ru);
			}
			q.task = t;
			q.taskAt = now;
		}
	}

	/** Our flag under attack: the nearest non-seal squad guards it for a while. */
	private static void flagDanger(War w, Castle c, Siege s, Clan clan, List<Squad> others, long now)
	{
		final Set<Npc> flags = s.getFlag(clan);
		if ((flags == null) || flags.isEmpty() || (others.size() < 2))
		{
			return; // Core 27.11b: one squad besides the leader's - it breaks, its cover guards the flag (breach).
		}
		for (Npc f : flags)
		{
			if (f.isDead())
			{
				continue;
			}
			boolean danger = false;
			for (Player o : World.getVisibleObjectsInRange(f, Player.class, 900))
			{
				if (!o.isDead() && (o.getClan() != null) && (o.getClanId() != clan.getId()) && ((o.getAllyId() == 0) || (o.getAllyId() != clan.getAllyId())) && (s.checkIsDefender(o.getClan()) || (o.getClan().getCastleId() == c.getResidenceId())))
				{
					danger = true;
					break;
				}
			}
			if (!danger)
			{
				continue;
			}
			Squad best = null;
			double bd = Double.MAX_VALUE;
			for (Squad q : others)
			{
				final Player h = head(q);
				if (h == null)
				{
					continue;
				}
				final double d = h.calculateDistance2D(f);
				if (now < q.flagUntil)
				{
					best = q;
					break;
				}
				if (d < bd)
				{
					bd = d;
					best = q;
				}
			}
			if (best != null)
			{
				if (now >= best.flagUntil)
				{
					AiSiegeDebug.log(c, "флаг " + clan.getName() + " под ударом - отряд " + best.label() + " на защиту флага");
				}
				best.flagUntil = now + FLAG_STICKY_MS;
			}
		}
	}

	private static double power(War w, Siege s, boolean attack)
	{
		double sum = 0;
		for (Squad q : w.squads)
		{
			if (q.attack != attack)
			{
				continue;
			}
			for (String m : q.names)
			{
				final Player p = player(m);
				if ((p != null) && !p.isDead())
				{
					sum += p.getLevel();
				}
			}
		}
		return sum;
	}

	private static boolean outside(Squad q, AiSiegePlan.Plan p)
	{
		final Player h = head(q);
		if ((h == null) || (p == null) || !p.ready || p.route.isEmpty() || (p.art == null))
		{
			return false;
		}
		final AiSiegePlan.Gate outer = p.route.get(0);
		return p.art.dist(h) > (Math.hypot(outer.x - p.art.x(), outer.y - p.art.y()) + 150);
	}

	/** Farther from the artifact than the outer gate (+150): outside the walls. */
	private static boolean outsideWalls(Player me, AiSiegePlan.Plan p)
	{
		if ((p == null) || !p.ready || p.route.isEmpty() || (p.art == null))
		{
			return false;
		}
		final AiSiegePlan.Gate outer = p.route.get(0);
		return p.art.dist(me) > (Math.hypot(outer.x - p.art.x(), outer.y - p.art.y()) + 150);
	}

	private static boolean towersStanding(Castle c)
	{
		return c.getSiege().getControlTowerCount() > 0;
	}

	// ---------------------------------------------------------------- the dead and their rescuers

	private static void corpses(War w, Castle c, Siege s, long now)
	{
		for (Squad q : w.squads)
		{
			for (String m : q.names)
			{
				final Player p = player(m);
				if ((p != null) && p.isDead())
				{
					w.corpses.computeIfAbsent(m, k -> new Corpse(k, now));
				}
				else
				{
					final Corpse k = w.corpses.remove(m);
					if ((k != null) && (p != null) && (k.rezzer != null) && !w.risen.containsKey(m))
					{
						AiSiegeDebug.log(c, "рес: " + p.getName() + " на ногах (поднял " + k.rezzer + ")");
					}
				}
			}
		}
		w.risen.entrySet().removeIf(e -> (now - e.getValue().at()) > LEADER_ALONE_MS);
		w.escorts.entrySet().removeIf(e ->
		{
			final Player es = player(e.getKey());
			final Player to = player(e.getValue());
			final boolean gone = (es == null) || es.isDead() || (to == null) || to.isDead() || (!w.risen.containsKey(e.getValue()) && (w.rescueOf(e.getValue()) == null));
			if (gone)
			{
				w.escortHere.remove(e.getKey());
			}
			return gone;
		});
	}

	/** Priority of a corpse: the clan leader, the healers, the buffers, then the rest. */
	private static int priority(Player p)
	{
		if (p.isClanLeader())
		{
			return 0;
		}
		final int r = rank(p);
		return r == 0 ? 1 : r == 2 ? 2 : 3;
	}

	private static void rescues(War w, Castle c, Siege s, long now)
	{
		final List<Corpse> list = new ArrayList<>(w.corpses.values());
		list.sort(Comparator.comparingInt(k ->
		{
			final Player p = player(k.name);
			return p == null ? 9 : p.isClanLeader() ? -1 : priority(p); // Core 27.11d: the leaders first.
		}));
		for (Corpse k : list)
		{
			final Player dead = player(k.name);
			if ((dead == null) || !dead.isDead() || w.risen.containsKey(k.name))
			{
				continue;
			}
			if (!raisable(s, dead))
			{
				k.rezzer = null; // Core 27.11e: no flag of his clan / no control tower - nobody can lift him.
				k.eta = Double.MAX_VALUE;
				continue;
			}
			final Player cur = k.rezzer == null ? null : player(k.rezzer);
			if ((cur != null) && !cur.isDead() && (cur.calculateDistance2D(dead) < (RESCUE_RANGE + 500)) && ((now - k.rezzerAt) < 90_000))
			{
				k.eta = eta(cur, dead, s);
				continue;
			}
			k.rezzer = null;
			Player best = null;
			double be = Double.MAX_VALUE;
			for (Squad q : w.squads)
			{
				for (String m : q.names)
				{
					final Player p = player(m);
					if ((p == null) || p.isDead() || (p == dead) || !sameSide(p, dead) || (p.calculateDistance2D(dead) > RESCUE_RANGE) || (w.rescueOf(m) != null) || AiSiege.isLeaderSealing(p))
					{
						continue;
					}
					if (p.isClanLeader() && (rank(p) != 0))
					{
						continue; // The leader does not run to corpses.
					}
					final double e = eta(p, dead, s);
					if (e < be)
					{
						be = e;
						best = p;
					}
				}
			}
			if (best == null)
			{
				k.eta = Double.MAX_VALUE;
				continue;
			}
			k.rezzer = best.getName().toLowerCase();
			k.rezzerAt = now;
			k.eta = be;
			final List<String> esc = escortsFor(w, best, 1 + (priority(dead) <= 1 ? 1 : 0), 2500);
			for (String e : esc)
			{
				w.escorts.put(e, k.rezzer);
			}
			AiSiegeDebug.log(c, "рес: " + best.getName() + " идёт поднять " + dead.getName() + " (~" + (int) be + " с)" + (esc.isEmpty() ? "" : ", прикрывают " + String.join(", ", esc)));
		}
	}

	/** Seconds until {@code p} resurrects {@code dead}: the walk, the cast, the enemies around the corpse; MAX without the means. */
	private static double eta(Player p, Player dead, Siege s)
	{
		final Skill skill = resSkill(p);
		final boolean scroll = (p.getInventory().getItemByItemId(AiRevive.BLESSED_RES_SCROLL) != null) || (p.getInventory().getItemByItemId(AiRevive.RES_SCROLL) != null);
		if ((skill == null) && !scroll)
		{
			return Double.MAX_VALUE;
		}
		final int reach = skill != null ? Math.max(300, skill.getCastRange()) : 380;
		final double walk = Math.max(0, p.calculateDistance2D(dead) - reach) / speed(p);
		final double cast = skill != null ? skill.getHitTime() / 1000.0 : 3;
		int foes = 0;
		for (Player o : World.getVisibleObjectsInRange(dead, Player.class, 600))
		{
			if (!o.isDead() && !sameSide(o, dead) && (o.getClan() != null) && (s.checkIsAttacker(o.getClan()) || s.checkIsDefender(o.getClan())))
			{
				foes++;
			}
		}
		return walk + cast + (foes * 4);
	}

	private static Skill resSkill(Player p)
	{
		Skill best = null;
		for (Skill s : p.getAllSkills())
		{
			if (s.isActive() && !p.isSkillDisabled(s) && s.hasEffectType(EffectType.RESURRECTION) && (s.getTargetType() == TargetType.PC_BODY) && ((s.getMpConsume() + s.getMpInitialConsume()) <= p.getCurrentMp()))
			{
				if ((best == null) || (s.getLevel() > best.getLevel()))
				{
					best = s;
				}
			}
		}
		return best;
	}

	private static double speed(Player p)
	{
		final double v = p.getStat().getMoveSpeed();
		return v > 10 ? v : RUN;
	}

	/**
	 * The ones who lift each other: in a running siege the side decides (Core 27.11e, user 27.11: "the attackers resurrect the attackers,
	 * the defenders the defenders"; the test of 27.11: MerryPact attacking and RavensOfShilen defending are one alliance - Arys of the
	 * defence ran to lift Oros of the attack); elsewhere the same clan or alliance.
	 */
	static boolean sameSide(Player a, Player b)
	{
		if ((a.getClanId() <= 0) || (b.getClanId() <= 0))
		{
			return false;
		}
		if (a.getClanId() == b.getClanId())
		{
			return true;
		}
		final Siege s = org.l2jmobius.gameserver.managers.SiegeManager.getInstance().getSiege(a.getX(), a.getY(), a.getZ());
		if ((s != null) && s.isInProgress() && (a.getClan() != null) && (b.getClan() != null))
		{
			final boolean aAtt = s.checkIsAttacker(a.getClan());
			final boolean aDef = s.checkIsDefender(a.getClan());
			final boolean bAtt = s.checkIsAttacker(b.getClan());
			final boolean bDef = s.checkIsDefender(b.getClan());
			if ((aAtt || aDef) && (bAtt || bDef))
			{
				return (aAtt && bAtt) || (aDef && bDef);
			}
		}
		return (a.getAllyId() > 0) && (a.getAllyId() == b.getAllyId());
	}

	/**
	 * Core 27.11e (user quiz 27.11 12:11: "the Interlude rule", setup hook H14): can the dead be lifted in this siege - a defender while a
	 * control tower stands, an attacker while his clan's flag stands, no clan - never.
	 */
	static boolean raisable(Siege s, Player dead)
	{
		final Clan clan = dead.getClan();
		if (clan == null)
		{
			return false;
		}
		if (!s.isInProgress())
		{
			return true;
		}
		if (s.checkIsDefender(clan))
		{
			return s.getControlTowerCount() > 0;
		}
		if (s.checkIsAttacker(clan))
		{
			final org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc = s.getAttackerClan(clan);
			return (sc != null) && (sc.getNumFlags() > 0);
		}
		return true;
	}

	/** Damage dealers of {@code p}'s squad near it, not rescuers, not the leader. */
	private static List<String> escortsFor(War w, Player p, int n, int range)
	{
		final List<String> out = new ArrayList<>();
		final Squad q = w.squadOf(p.getName());
		if (q == null)
		{
			return out;
		}
		final List<Player> cand = new ArrayList<>();
		for (String m : q.names)
		{
			final Player o = player(m);
			if ((o != null) && (o != p) && !o.isDead() && !o.isClanLeader() && (rank(o) >= 1) && (rank(o) != 2) && !w.escorts.containsKey(m) && (w.rescueOf(m) == null) && (o.calculateDistance2D(p) < range))
			{
				cand.add(o);
			}
		}
		cand.sort(Comparator.comparingDouble(o -> o.calculateDistance2D(p)));
		for (int i = 0; (i < n) && (i < cand.size()); i++)
		{
			out.add(cand.get(i).getName().toLowerCase());
		}
		return out;
	}

	/**
	 * User quiz 26.11 #9: lie or rise - the time to a resurrection (the nearest bishop / scroll of the side, its walk and cast, the
	 * enemies at the corpse) x {@value #RES_BIAS} (a little more weight to the resurrection when the allies can) against rising at the
	 * flag / in the castle and walking back with a group; the leader, healers and buffers lean to the resurrection more.
	 * @return {@code true} to rise now
	 */
	static boolean getUp(AiBot bot, Player me)
	{
		final Integer castleId = AiSiege.dutyCastle(bot);
		final War w = castleId == null ? null : WARS.get(castleId);
		final Castle c = castleId == null ? null : CastleManager.getInstance().getCastleById(castleId);
		if ((w == null) || (c == null) || (me == null) || !me.isDead())
		{
			return true;
		}
		final long now = System.currentTimeMillis();
		final String name = bot.getName().toLowerCase();
		final Corpse k = w.corpses.computeIfAbsent(name, n -> new Corpse(n, now));
		final long waited = now - k.at;
		if (waited < 4000)
		{
			return false;
		}
		if (waited > AiRevive.RES_WAIT_MS)
		{
			logUp(c, k, me, "никто не поднял за 3 мин");
			return true;
		}
		if (!raisable(c.getSiege(), me))
		{
			logUp(c, k, me, c.getSiege().checkIsAttacker(me.getClan()) ? "флага клана нет - рес невозможен" : "контрольных башен нет - рес невозможен");
			return true; // Core 27.11e: the Interlude rule (H14) - no lift coming.
		}
		// Core 27.11d (user 27.11: "the leader killed - let him lie, they resurrect him; try to"): the attacking leader by the artifact waits
		// the whole 3 min for his rescuer (the first in the rescues' order).
		if (me.isClanLeader() && (me.getClan() != null) && c.getSiege().checkIsAttacker(me.getClan()))
		{
			final AiSiegePlan.Plan plan = AiSiegePlan.of(c);
			if ((plan != null) && (plan.art != null) && (plan.art.dist(me) < 1500))
			{
				return false;
			}
		}
		final double res = k.eta;
		if (res == Double.MAX_VALUE)
		{
			if (waited > 8000)
			{
				logUp(c, k, me, "рядом нечем воскресить");
				return true;
			}
			return false;
		}
		final double up = upEta(bot, me, c, w);
		final double bias = RES_BIAS * (priority(me) <= 2 ? PRIORITY_BIAS : 1);
		if ((res * bias) <= up)
		{
			return false;
		}
		logUp(c, k, me, "рес ~" + (int) res + " с, подъём ~" + (int) up + " с");
		return true;
	}

	private static void logUp(Castle c, Corpse k, Player me, String why)
	{
		if (!k.upLogged)
		{
			k.upLogged = true;
			AiSiegeDebug.log(c, "смерть: " + me.getName() + " встаёт (" + why + ")");
		}
	}

	/** Seconds to rise and be back where the squad fights: the respawn, the Mass Gatekeeper, the walk, the wait for a group. */
	private static double upEta(AiBot bot, Player me, Castle c, War w)
	{
		final Siege s = c.getSiege();
		final AiSiegePlan.Plan p = AiSiegePlan.peek(c.getResidenceId());
		final Squad q = w.squadOf(bot.getName());
		final Player h = q == null ? null : head(q);
		final Location front = (h != null) && !h.isDead() && (h != me) ? new Location(h.getX(), h.getY(), h.getZ()) : new Location(me.getX(), me.getY(), me.getZ());
		final boolean attacker = (me.getClan() != null) && s.checkIsAttacker(me.getClan());
		final double v = speed(me);
		if (attacker)
		{
			final Set<Npc> flags = me.getClan() == null ? null : s.getFlag(me.getClan());
			final Npc flag = (flags == null) ? null : flags.stream().filter(f -> !f.isDead()).findFirst().orElse(null);
			if (flag == null)
			{
				return 240; // The town and the long way back.
			}
			return (flag.calculateDistance2D(front) / v) + 20;
		}
		if ((p == null) || (p.courtyard == null))
		{
			return 60;
		}
		final double gk = s.getControlTowerCount() == 0 ? 480 : 30;
		return gk + (Math.hypot(p.courtyard.x() - front.getX(), p.courtyard.y() - front.getY()) / v) + 10;
	}

	/** It rose at the flag / in the castle: it waits for a group; a leader or a healer gets an escort from its squad. */
	static void onRisen(AiBot bot)
	{
		final Integer castleId = AiSiege.dutyCastle(bot);
		final War w = castleId == null ? null : WARS.get(castleId);
		final Player me = bot.getPlayer();
		if ((w == null) || (me == null))
		{
			return;
		}
		final String name = bot.getName().toLowerCase();
		w.corpses.remove(name);
		final boolean prio = priority(me) <= 1;
		w.risen.put(name, new Risen(System.currentTimeMillis(), me.getX(), me.getY(), me.getZ(), prio));
		final Castle c = CastleManager.getInstance().getCastleById(castleId);
		if (prio)
		{
			final List<String> esc = escortsFor(w, me, 2, 9000); // From the front back to the flag: they meet it and walk back together.
			for (String e : esc)
			{
				w.escorts.put(e, name);
			}
			if (c != null)
			{
				AiSiegeDebug.log(c, "поднялся " + me.getName() + (me.isClanLeader() ? " (глава)" : "") + " - ждёт группу" + (esc.isEmpty() ? "" : ", навстречу идут " + String.join(", ", esc)));
			}
		}
	}

	// ---------------------------------------------------------------- one bot

	/**
	 * One step of a bot in a running siege. @return {@code true} (the siege holds the bot), {@code false} when the war has no squad
	 * for it (AiSiege falls back to its simple duty)
	 */
	static boolean act(AiBot bot, Player me, Castle c, Siege s, boolean attacker)
	{
		final War w = WARS.get(c.getResidenceId());
		final Squad q = w == null ? null : w.squadOf(bot.getName());
		final AiSiegePlan.Plan p = AiSiegePlan.of(c);
		if ((q == null) || (p == null) || !p.ready || (p.art == null) || (p.hq == null) || (q.task == null))
		{
			return false; // No squad / the plan in the making (a second or two): AiSiege's simple duty.
		}
		if (me.isDead())
		{
			return true;
		}
		final String name = bot.getName().toLowerCase();
		// 0. A defender in the restart room: the Mass Gatekeeper takes it to the castle.
		if (!attacker && AiSiegePlan.inRestartRoom(c, me))
		{
			massGatekeeper(bot, me, c, p);
			return true;
		}
		// 1. Far away (rose in a town, sent out at the start): back to the castle. Core 27.11e (the test of 27.11 11:38: 13 attackers stood
		// the whole siege at the start - Gludio's camp / HQ is 6510-6620 from the artifact, "far", and already "there"): far means off the
		// battlefield and off the HQ; a town within reach of the geodata search - straight there by its path (the journey took the town's
		// gatekeeper to Ruins of Agony / Gludin and 37 000-108 000 on foot).
		if ((p.art.dist(me) > 6500) && (p.hq.dist(me) > 1200) && !s.checkIfInZone(me))
		{
			q.doing = "идёт к замку";
			if ((p.hq.dist(me) < (AiPath.MAX_SPAN - 500)) && (AiSiegeClimb.walk(bot, me, p.hq, "назад к замку напрямую") != AiSiegeClimb.Result.NO_WAY))
			{
				return true;
			}
			// The gates are shut for everybody in a siege: a defender outside can only hunt outside (the attackers' camp).
			AiClanDuty.travel(bot, me, p.hq.x(), p.hq.y(), p.hq.z(), 400, "осада " + c.getName() + ": назад к замку");
			return true;
		}
		// 1b. Core 27.11d (user quiz 27.11 "errands - hit on the way"): to a corpse with a scroll, by an escort, waiting for a group - a foe
		// within 300 first (not the healers, not the attacking leader on his way to the seal).
		if ((rank(me) != 0) && ((w.rescueOf(name) != null) || w.escorts.containsKey(name) || w.risen.containsKey(name)) && !(attacker && me.isClanLeader() && (q.task == Task.SEAL)))
		{
			final Player close = nearestFoe(me, s, 300);
			if (close != null)
			{
				bot.getCombat().engage(close, "осада " + c.getName() + ": по пути - " + close.getName());
				return true;
			}
		}
		// 2. A rescuer: to the corpse, the resurrection.
		final Corpse job = w.rescueOf(name);
		if ((job != null) && rescue(bot, me, c, w, job))
		{
			return true;
		}
		// 3. An escort: to the one it guards.
		if (escort(bot, me, c, w, name))
		{
			return true;
		}
		// 4. Rose and waits for a group.
		if (regroup(bot, me, c, w, name))
		{
			return true;
		}
		// 4a. Core 27.11c: the owner's leader / officer opening a door between the halls for its men (AiSiegeDoors).
		if (!attacker && AiSiegeDoors.keeperAct(bot, me, c, s, q))
		{
			return true;
		}
		// 4b. A defender outside the walls (sent out at the start, came late): it hunts outside - the owner's man goes back in when its
		// keeper can open the outer gate (Core 27.11c; the task's post, AiSiegeDoors).
		if (!attacker && outsideWalls(me, p) && ((q.task == Task.SORTIE) || (me.getClanId() != c.getOwnerId()) || (AiSiegeDoors.keeper(c, s) == null)))
		{
			sortie(bot, me, c, s, p, q);
			return true;
		}
		// 5. A dwarf's siege summon.
		if (attacker && engine(bot, me, c, s, p, q))
		{
			return true;
		}
		// 5b. Core 27.11d (user 27.11 / quiz: "the mages help to finish the gates - at 10 %"): a gate at 10 % or less near - the attack's
		// mages, archers and summoners hit only it.
		if (attacker && finishGate(bot, me, c, p))
		{
			return true;
		}
		// 6. The squad's task.
		switch (q.task)
		{
			case SEAL -> seal(bot, me, c, s, p, w, q);
			case BREACH, WALL -> breach(bot, me, c, s, p, q, q.task == Task.WALL);
			case TOWERS -> towers(bot, me, c, s, p, q);
			case FLAG -> guardFlag(bot, me, c, s, p, q);
			case ARTIFACT -> artifact(bot, me, c, s, p, q);
			case GATE -> gate(bot, me, c, s, p, q);
			case SORTIE -> sortie(bot, me, c, s, p, q);
		}
		return true;
	}

	/** While fighting: a target that matters more (the one reading the seal, the threat to our reader, an enemy healer lifting). */
	static void inFight(AiBot bot, Player me)
	{
		final Integer castleId = AiSiege.dutyCastle(bot);
		final Castle c = castleId == null ? null : CastleManager.getInstance().getCastleById(castleId);
		if ((c == null) || (me == null) || me.isDead() || !c.getSiege().isInProgress() || (me.getClan() == null))
		{
			return;
		}
		final Siege s = c.getSiege();
		final boolean attacker = s.checkIsAttacker(me.getClan());
		final Creature cur = bot.getCombat().enemy();
		// Core 27.11i (user quiz 27.11, round 9): the leader on his run fights nobody; his escort leaves a fight he ran away from.
		if (attacker && sealRun(bot, me))
		{
			bot.getCombat().dropFight("прорыв к печати - глава не дерётся");
			return;
		}
		if (attacker && escortLost(bot, me, c, s, cur))
		{
			return;
		}
		final Creature pri = urgent(bot, me, s, attacker);
		if ((pri != null) && (pri != cur))
		{
			bot.getCombat().engage(pri, "осада " + c.getName() + ": " + why(pri));
			return;
		}
		// Core 27.11c: the post's line - a ranged one takes the destroyer on it, a melee leaves him to the tank, the tank peels.
		if (AiSiegeDefence.inFight(bot, me, s, cur))
		{
			return;
		}
		// Core 27.11d: a gate at 10 % near - the attack's ranged leave the people for it.
		if (attacker && (cur instanceof Player))
		{
			final AiSiegePlan.Plan p = AiSiegePlan.of(c);
			if ((p != null) && p.ready && finishGate(bot, me, c, p))
			{
				return;
			}
		}
		// A player hitting me while I break a gate: him first (Core 27.11: only the one hitting me - the cover takes the rest).
		if (AiSiege.isStructure(cur) && (rank(me) != 0))
		{
			final Player foe = hitter(me, s, 900);
			if (foe != null)
			{
				bot.getCombat().engage(foe, "осада " + c.getName() + ": " + foe.getName() + " бьёт меня у ворот");
			}
		}
	}

	/** Core 27.11j: the wave goes in when this share of the attack alive in the zone is at the breach, or after {@value #WAVE_MAX_MS} ms. */
	private static final double WAVE_SHARE = 0.7;
	private static final long WAVE_MAX_MS = 40_000;
	private static final int WAVE_NEAR = 700;

	/**
	 * Core 27.11j (user 27.11 20:00 + quiz round 10: "they go in small packs and are blocked at the entrance - a wave of the whole
	 * coalition"): a gate of the route (or the wall route's last) broken anew - the attack gathers behind it (its outer post) until
	 * {@value #WAVE_SHARE} of the attackers alive in the zone stand within {@value #WAVE_NEAR} of it or {@value #WAVE_MAX_MS} ms passed, then
	 * goes in at once.
	 */
	private static void wave(War w, Castle c, Siege s, AiSiegePlan.Plan p, long now)
	{
		AiSiegePlan.Gate last = null;
		for (AiSiegePlan.Gate g : p.route)
		{
			if (!g.broken())
			{
				break;
			}
			last = g;
		}
		if (!p.wallRoute.isEmpty() && (p.nextWallUnbroken() == null) && (p.nextUnbroken() != null))
		{
			last = p.wallRoute.get(p.wallRoute.size() - 1); // The way through the wall is the breach.
		}
		final String key = last == null ? "" : last.name + "#" + (last.doors.isEmpty() ? 0 : last.doors.get(0));
		if (!key.equals(w.waveKey))
		{
			w.waveKey = key;
			if (last == null)
			{
				w.waveAt = null;
				w.wavePush = true;
				return;
			}
			w.waveLabel = last.label();
			w.waveAt = last.out;
			w.waveSince = now;
			w.wavePush = false;
			AiSiegeDebug.log(c, "волна: " + last.label() + " пали - атака собирается у пролома " + last.out + " (до " + (int) (WAVE_SHARE * 100) + "% живых или " + (WAVE_MAX_MS / 1000) + " с)");
			return;
		}
		if (w.wavePush || (w.waveAt == null))
		{
			return;
		}
		int alive = 0;
		int near = 0;
		for (Map.Entry<String, Squad> e : w.byBot.entrySet())
		{
			if (!e.getValue().attack)
			{
				continue;
			}
			final Player m = player(e.getKey());
			if ((m == null) || m.isDead() || !s.checkIfInZone(m) || ((m.getSummon() != null) && dwarves(c.getResidenceId()).contains(e.getKey())))
			{
				continue; // The dead, the far, the dwarves at their machines are not waited for.
			}
			alive++;
			if (w.waveAt.dist(m) < WAVE_NEAR)
			{
				near++;
			}
		}
		final boolean full = (alive > 0) && (near >= (alive * WAVE_SHARE));
		if (full || ((now - w.waveSince) > WAVE_MAX_MS))
		{
			w.wavePush = true;
			AiSiegeDebug.log(c, "волна: у пролома " + w.waveLabel + " " + near + " из " + alive + (full ? "" : " (время вышло)") + " - заходят разом");
		}
	}

	/** Core 27.11j: an attacker of a squad on the breach / the seal while the wave gathers - to the breach, the foes at hand. @return handled */
	private static boolean gathering(AiBot bot, Player me, Castle c, Siege s, War w, Squad q)
	{
		final AiSiegePlan.Pt at = w.waveAt;
		if ((at == null) || w.wavePush || !q.attack)
		{
			return false;
		}
		if ((me.getSummon() != null) && dwarves(c.getResidenceId()).contains(me.getName().toLowerCase()))
		{
			return false; // A dwarf at its machine shoots on.
		}
		final Player foe = nearestFoe(me, s, 500);
		if ((foe != null) && (rank(me) != 0))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": волна у пролома - " + foe.getName());
			return true;
		}
		go(bot, me, ring(at, q, me, rank(me) == 0 ? 330 : 230), 80, "волна: сбор у пролома " + w.waveLabel);
		q.doing = "волна: сбор у пролома " + w.waveLabel;
		return true;
	}

	/**
	 * Core 27.11j (user quiz 27.11, round 10: "the leader's squad and one more escort him so he can cast; the others distract, kite and
	 * fight"): the escort squad of a leader running to the seal - an outer ring round him (260), whoever hits him or stands on his way;
	 * the healers by him. @return handled (this squad escorts a running leader)
	 */
	private static boolean escortStep(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, War w, Squad q)
	{
		final Integer id = w.escortSquad.get(q.clanId);
		if ((id == null) || (id != q.id))
		{
			return false;
		}
		final Clan clan = me.getClan();
		final Player leader = (clan == null) || (clan.getLeader() == null) ? null : clan.getLeader().getPlayer();
		final AiBot lb = leader == null ? null : AiBotManager.getInstance().getBot(leader.getName());
		if ((leader == null) || leader.isDead() || (lb == null) || !sealRun(lb, leader))
		{
			return false;
		}
		if (rank(me) != 0)
		{
			final Player hits = leaderThreat(leader, me, s, 0);
			final Player block = (hits != null) && (hits.getTarget() == leader) ? hits : wayBlocker(leader, p.seal, me, s);
			if ((block != null) && (me.calculateDistance2D(block) < ESCORT_LEASH))
			{
				bot.getCombat().engage(block, "осада " + c.getName() + ": отряд сопровождения - " + block.getName() + (block.getTarget() == leader ? " бьёт главу" : " на пути главы"));
				return true;
			}
		}
		go(bot, me, ring(new AiSiegePlan.Pt(leader.getX(), leader.getY(), leader.getZ()), q, me, rank(me) == 0 ? 200 : 280), 70, "сопровождает " + leader.getName() + " к печати");
		q.doing = "сопровождает " + leader.getName() + " к печати";
		return true;
	}

	/** Core 27.11i: an escort of a leader on his run, the leader {@value #ESCORT_LEASH}+ away and its foe not on him - the fight dropped. */
	private static boolean escortLost(AiBot bot, Player me, Castle c, Siege s, Creature cur)
	{
		final Squad q = squadOf(bot);
		final War w = q == null ? null : WARS.get(q.castleId);
		final boolean escortSq = (w != null) && Integer.valueOf(q.id).equals(w.escortSquad.get(q.clanId));
		if ((q == null) || ((q.task != Task.SEAL) && !escortSq) || me.isClanLeader() || (rank(me) == 0))
		{
			return false;
		}
		final Clan clan = me.getClan();
		final Player leader = (clan == null) || (clan.getLeader() == null) ? null : clan.getLeader().getPlayer();
		final AiBot lb = leader == null ? null : AiBotManager.getInstance().getBot(leader.getName());
		if ((leader == null) || leader.isDead() || (lb == null) || !sealRun(lb, leader) || AiSiege.isLeaderSealing(leader))
		{
			return false;
		}
		if ((me.calculateDistance2D(leader) > ESCORT_LEASH) && !((cur instanceof Player f) && (f.getTarget() == leader)))
		{
			bot.getCombat().dropFight("глава ушёл вперёд к печати - догоняет");
			return true;
		}
		return false;
	}

	private static String why(Creature c)
	{
		return c instanceof Player p ? (AiSiege.isLeaderSealing(p) ? p.getName() + " читает печать!" : p.getName() + (p.isCastingNow() ? " воскрешает" : "")) : c.getName();
	}

	/** The target that cannot wait. */
	private static Creature urgent(AiBot bot, Player me, Siege s, boolean attacker)
	{
		if (rank(me) == 0)
		{
			return null; // Healers heal.
		}
		if (!attacker)
		{
			for (Player o : World.getVisibleObjectsInRange(me, Player.class, 2000))
			{
				if (foe(me, s, o) && s.checkIsAttacker(o.getClan()) && AiSiege.isLeaderSealing(o))
				{
					return o;
				}
			}
		}
		else
		{
			final Player leader = (me.getClan() == null) || (me.getClan().getLeader() == null) ? null : me.getClan().getLeader().getPlayer();
			if ((leader != null) && (leader != me) && AiSiege.isLeaderSealing(leader) && (me.calculateDistance2D(leader) < 2000))
			{
				Player threat = null;
				for (Player o : World.getVisibleObjectsInRange(leader, Player.class, 900))
				{
					if (foe(me, s, o) && ((threat == null) || (o.getTarget() == leader)))
					{
						threat = o;
						if (o.getTarget() == leader)
						{
							break;
						}
					}
				}
				if (threat != null)
				{
					return threat;
				}
			}
		}
		// An enemy lifting its dead near: stop it.
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, 900))
		{
			if (foe(me, s, o) && o.isCastingNow() && (o.getTarget() instanceof Player t) && t.isDead() && sameSide(o, t))
			{
				return o;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- tasks of one bot

	/** Core 27.11d (user quiz 27.11): the HP % at which the attack's ranged finish a gate. */
	static final int FINISH_PCT = 10;

	/** Core 27.11g: a gate leaf at {@value #FINISH_PCT} % or less - the mages' turn (user 27.11 16:50: "not at once, spending the mana"). */
	static boolean finishing(Door d)
	{
		return (d != null) && (d.getCurrentHp() <= ((d.getMaxHp() * FINISH_PCT) / 100.0));
	}

	/** A standing leaf of a gate at {@value #FINISH_PCT} % or less within 1500, the weakest; null - none. */
	private static Door weakGate(Player me, AiSiegePlan.Plan p)
	{
		Door best = null;
		double bp = FINISH_PCT + 0.01;
		for (List<AiSiegePlan.Gate> list : List.of(p.route, p.wallRoute))
		{
			for (AiSiegePlan.Gate g : list)
			{
				for (int id : g.doors)
				{
					final Door d = AiSiegePlan.door(id);
					if ((d == null) || d.isDead() || d.isOpen() || d.isWall() || (me.calculateDistance2D(d) > 1500))
					{
						continue; // Core 27.11h: a wall - only siege machines hurt it (Door.reduceCurrentHp).
					}
					final double pct = (d.getCurrentHp() * 100) / Math.max(1, d.getMaxHp());
					if (pct < bp)
					{
						bp = pct;
						best = d;
					}
				}
			}
		}
		return best;
	}

	/** The attack's mages, archers, summoners: a gate at 10 % near - only it. @return handled */
	private static boolean finishGate(AiBot bot, Player me, Castle c, AiSiegePlan.Plan p)
	{
		if (AiSiegeDefence.line(me) != AiSiegeDefence.Line.RANGED)
		{
			return false;
		}
		final Door d = weakGate(me, p);
		if ((d == null) || (bot.getCombat().enemy() == d))
		{
			return d != null;
		}
		bot.getCombat().engage(d, "осада " + c.getName() + ": добивает ворота (" + (int) ((d.getCurrentHp() * 100) / Math.max(1, d.getMaxHp())) + " %)");
		return true;
	}

	/** Who threatens the leader: the one hitting him within 900 first, else the nearest foe within {@code range} of him. */
	private static Player leaderThreat(Player leader, Player me, Siege s, int range)
	{
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(leader, Player.class, Math.max(900, range)))
		{
			if (!foe(me, s, o))
			{
				continue;
			}
			final double d = leader.calculateDistance2D(o);
			if ((o.getTarget() == leader) && (o.isAttackingNow() || o.isCastingNow()) && (d <= 900))
			{
				return o;
			}
			if ((d <= range) && (killScore(me, o, d) < bd))
			{
				bd = killScore(me, o, d); // Core 27.11i: the kill order first.
				best = o;
			}
		}
		return best;
	}

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9, "the leader does not fight, his squad round him"): the attacking clan leader whose way to
	 * the artifact is open (or who is already by the seal spot) runs to the seal and reads it - no fight, no help call, no resurrection, no
	 * buffs on the way; his squad runs round him and takes whoever hits him or stands on his way; the other squads go into the hall first
	 * and tie its defenders up (AiCombat.engage / protectFriend / helpFriend / support tick, AiSiegeWar.inFight / breach).
	 */
	static boolean sealRun(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || !me.isClanLeader() || (me.getClan() == null))
		{
			return false;
		}
		final Integer castleId = AiSiege.dutyCastle(bot);
		final Castle c = castleId == null ? null : CastleManager.getInstance().getCastleById(castleId);
		if ((c == null) || (c.getSiege() == null) || !c.getSiege().isInProgress() || !c.getSiege().checkIsAttacker(me.getClan()))
		{
			return false;
		}
		final Squad q = squadOf(bot);
		if ((q == null) || (q.task != Task.SEAL))
		{
			return false;
		}
		final AiSiegePlan.Plan p = AiSiegePlan.of(c);
		final War w = WARS.get(c.getResidenceId());
		// Core 27.11j: a breach (broken, not opened by the keeper) and the wave gone in.
		return (p != null) && p.ready && ((p.breached() && ((w == null) || w.wavePush)) || (p.seal.dist(me) < 400));
	}

	/** Core 27.11i: the leader is that far ahead of his escort - it leaves its fight and runs after him. */
	private static final int ESCORT_LEASH = 600;

	/**
	 * Core 27.11i: a foe standing on the leader's way to the seal - within 250 of the line from him to it, at most 700 ahead of him (and
	 * not behind him), the one nearest to him.
	 */
	private static Player wayBlocker(Player leader, AiSiegePlan.Pt to, Player me, Siege s)
	{
		final double lx = leader.getX();
		final double ly = leader.getY();
		final double dx = to.x() - lx;
		final double dy = to.y() - ly;
		final double len = Math.max(1, Math.hypot(dx, dy));
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(leader, Player.class, 900))
		{
			if (!foe(me, s, o) || doorBetween(me, o))
			{
				continue;
			}
			final double ox = o.getX() - lx;
			final double oy = o.getY() - ly;
			final double along = ((ox * dx) + (oy * dy)) / len;
			if ((along < -50) || (along > Math.min(700, len + 150)))
			{
				continue;
			}
			final double aside = Math.abs((ox * dy) - (oy * dx)) / len;
			if ((aside <= 250) && (along < bd))
			{
				bd = along;
				best = o;
			}
		}
		return best;
	}

	/** Core 27.11i: the attacking clan leaders of the side running to the seal now (the coalition's), nearest to {@code me} first. */
	private static Player runner(Player me, Castle c, Siege s)
	{
		final War w = WARS.get(c.getResidenceId());
		if (w == null)
		{
			return null;
		}
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Map.Entry<String, Squad> e : w.byBot.entrySet())
		{
			final Squad q = e.getValue();
			if ((q.task != Task.SEAL) || !q.attack)
			{
				continue;
			}
			final AiBot b = AiBotManager.getInstance().getBot(e.getKey());
			final Player l = b == null ? null : b.getPlayer();
			if ((l == null) || l.isDead() || !l.isClanLeader() || !s.checkIfInZone(l) || !sealRun(b, l))
			{
				continue;
			}
			final double d = me.calculateDistance2D(l) - (l.getClanId() == me.getClanId() ? 2000 : 0); // Our own leader first.
			if (d < bd)
			{
				bd = d;
				best = l;
			}
		}
		return best;
	}

	private static void seal(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, War w, Squad q)
	{
		final Clan clan = me.getClan();
		final Player leader = (clan == null) || (clan.getLeader() == null) ? null : clan.getLeader().getPlayer();
		// Core 27.11j: broken gates only (an open one the keeper shuts again is no way in), and the wave gone in.
		final boolean open = (p.breached() && w.wavePush) || ((leader != null) && (p.seal.dist(leader) < 400));
		if (!open && gathering(bot, me, c, s, w, q))
		{
			return;
		}
		if (me.isClanLeader())
		{
			if (!open)
			{
				// Behind the breach: the squad fights near, the leader keeps out of the gate's crowd.
				final AiSiegePlan.Gate g = p.nextUnbroken() != null ? p.nextUnbroken() : p.nextGate();
				final AiSiegePlan.Pt back = g == null ? p.hq : behind(g.out, p.hq, 350);
				final Player foe = nearestFoe(me, s, 500);
				if ((foe != null) && (foe.getTarget() == me))
				{
					bot.getCombat().engage(foe, "осада " + c.getName() + ": глава отбивается от " + foe.getName());
				}
				else
				{
					go(bot, me, back, 200, "глава ждёт пролома");
				}
				q.doing = "ждёт пролома (" + (g == null ? "-" : g.label() + " " + g.hpPct() + "%") + ")";
				w.runStarted.remove(me.getName().toLowerCase()); // Core 27.11j: the next run is logged again.
				return;
			}
			if (w.runStarted.add(me.getName().toLowerCase()))
			{
				AiSiegeDebug.log(c, "прорыв: " + me.getName() + " бежит к печати (" + (int) p.art.dist(me) + " до артефакта), свита кольцом, остальные отряды - в зал");
			}
			sealCast(bot, me, c, p, w, q);
			return;
		}
		// The squad: with the leader; while he reads - the healer by him, the others on the threats.
		if ((leader == null) || (leader.isDead() && (leader.calculateDistance2D(new Location(p.art.x(), p.art.y(), p.art.z())) > 1500)))
		{
			breach(bot, me, c, s, p, q, false);
			return;
		}
		if (leader.isDead())
		{
			// Core 27.11d (user 27.11: "the leader killed - he lies, they resurrect him"): the rescuer lifts him (rescues), the rest clear his
			// body's place.
			final Player foe = nearestFoeTo(leader.getX(), leader.getY(), me, s, 700);
			if ((foe != null) && (rank(me) != 0))
			{
				bot.getCombat().engage(foe, "осада " + c.getName() + ": глава лежит - бьёт " + foe.getName() + " у тела");
				return;
			}
			go(bot, me, ring(new AiSiegePlan.Pt(leader.getX(), leader.getY(), leader.getZ()), q, me, 180), 45, "у тела главы");
			q.doing = "глава лежит - ждут реса";
			return;
		}
		// Core 27.11d (user 27.11: "the leader's squad does all it can so nobody hits him - kills every enemy round him at once; when he is up
		// the stairs and reads, a few block the stairs, everybody guards him"; quiz: "2-3, tanks then melee"; "the escort - everybody round
		// him at once").
		final boolean up = AiSiege.isLeaderSealing(leader) || ((leader.calculateDistance2D(new Location(p.art.x(), p.art.y(), p.art.z())) < 250) && (Math.abs(leader.getZ() - p.art.z()) < 60));
		if (up && guardsStairs(bot, me, c, s, p, w, q, leader))
		{
			return;
		}
		if (rank(me) == 0)
		{
			// The healer keeps by the leader - up the stairs too.
			final AiSiegePlan.Pt by = new AiSiegePlan.Pt(leader.getX(), leader.getY(), leader.getZ());
			// Core 27.11e: up on the dais - a free cell of its top by the leader (a ring point round him falls off the dais).
			final AiSiegePlan.Pt top = up && (p.art.dist(leader) < 300) ? topSpotNear(p, leader, me) : null;
			final AiSiegePlan.Pt goal = top != null ? top : ring(by, q, me, 90);
			if (!AiSiegeClimb.there(me, goal) && ((top != null) || (me.calculateDistance2D(leader) > 150)))
			{
				AiSiegeClimb.walk(bot, me, goal, "хил главы");
			}
			q.doing = AiSiege.isLeaderSealing(leader) ? "прикрывает печать" : "хил при главе";
			return;
		}
		if (open && !AiSiege.isLeaderSealing(leader))
		{
			// Core 27.11i (user quiz 27.11, round 9: "the leader does not fight, his squad runs round him"): only whoever hits him or stands
			// on his way to the seal - the rest is the other squads' work.
			final Player hits = leaderThreat(leader, me, s, 0);
			final Player block = (hits != null) && (hits.getTarget() == leader) ? hits : wayBlocker(leader, p.seal, me, s);
			if ((block != null) && (me.calculateDistance2D(block) < ESCORT_LEASH))
			{
				bot.getCombat().engage(block, "осада " + c.getName() + ": свита главы - " + block.getName() + (block.getTarget() == leader ? " бьёт главу" : " на пути главы"));
				return;
			}
			go(bot, me, ring(new AiSiegePlan.Pt(leader.getX(), leader.getY(), leader.getZ()), q, me, 180), 60, "бежит кольцом вокруг главы к печати");
			q.doing = "прорыв к печати с главой";
			return;
		}
		final Player threat = leaderThreat(leader, me, s, open ? 700 : 600);
		if (threat != null)
		{
			bot.getCombat().engage(threat, "осада " + c.getName() + ": свита главы бьёт " + threat.getName() + (threat.getTarget() == leader ? " (бьёт главу)" : ""));
			return;
		}
		if (!open)
		{
			// Core 27.11 (user quiz 27.11): while the way is shut the rest of his squad breaks / covers at the gate.
			breach(bot, me, c, s, p, q, false);
			return;
		}
		go(bot, me, ring(new AiSiegePlan.Pt(leader.getX(), leader.getY(), leader.getZ()), q, me, 200), 45, AiSiege.isLeaderSealing(leader) ? "у главы на печати" : "к артефакту со главой");
		q.doing = AiSiege.isLeaderSealing(leader) ? "прикрывает печать" : "ведёт главу к артефакту";
	}

	/**
	 * Core 27.11d: the leader is up by the artifact - 2-3 of his squad (tanks, then melee; short - the nearest melee of his clan in the
	 * siege) stand at the foot of the stairs his path climbed and hit whoever comes there. @return this bot guards the stairs
	 */
	private static boolean guardsStairs(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, War w, Squad q, Player leader)
	{
		final int clanId = leader.getClanId();
		AiSiegePlan.Pt foot = w.stairs.get(clanId);
		if (foot == null)
		{
			foot = p.sealFoot != null ? p.sealFoot : AiSiegeClimb.stairsFoot(leader.getName()); // Core 27.11e: the geodata's foot first.
			if (foot == null)
			{
				return false; // One floor (or no path yet): no stairs to block.
			}
			w.stairs.put(clanId, foot);
		}
		List<String> guards = w.stairGuards.get(clanId);
		if ((guards == null) || guards.stream().map(AiSiegeWar::player).filter(g -> (g != null) && !g.isDead()).count() < 2)
		{
			guards = pickStairGuards(q, leader, foot, s);
			w.stairGuards.put(clanId, guards);
			AiSiegeDebug.log(c, "печать: лестницу к артефакту (" + foot + ") перекрывают " + String.join(", ", guards));
		}
		if (!guards.contains(me.getName().toLowerCase()))
		{
			return false;
		}
		final Player foe = nearestFoeTo(foot.x(), foot.y(), me, s, 350);
		if (foe != null)
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": держит лестницу к главе - " + foe.getName());
			return true;
		}
		go(bot, me, ring(foot, q, me, 50), 40, "держит лестницу к главе");
		q.doing = "держит лестницу к главе";
		return true;
	}

	private static List<String> pickStairGuards(Squad q, Player leader, AiSiegePlan.Pt foot, Siege s)
	{
		final List<Player> cands = new ArrayList<>();
		for (String n : q.names)
		{
			final Player m = player(n);
			if ((m != null) && !m.isDead() && (m != leader) && melee(m))
			{
				cands.add(m);
			}
		}
		if (cands.size() < 2)
		{
			for (Player o : World.getVisibleObjectsInRange(leader, Player.class, 1500))
			{
				if (!o.isDead() && (o.getClanId() == leader.getClanId()) && (o != leader) && melee(o) && !cands.contains(o) && (AiBotManager.getInstance().getBot(o.getName()) != null))
				{
					cands.add(o);
				}
			}
		}
		cands.sort(Comparator.comparingInt((Player m) -> AiTactics.role(m) == AiTactics.Role.TANK ? 0 : 1).thenComparingDouble(m -> Math.hypot(m.getX() - foot.x(), m.getY() - foot.y())));
		final List<String> out = new ArrayList<>();
		for (Player m : cands)
		{
			if (out.size() >= 3)
			{
				break;
			}
			out.add(m.getName().toLowerCase());
		}
		return out;
	}

	/** Tanks and melee fighters (no healer, no buffer-mage, no archer, no mage). */
	private static boolean melee(Player m)
	{
		final AiSiegeDefence.Line l = AiSiegeDefence.line(m);
		return (l == AiSiegeDefence.Line.TANK) || (l == AiSiegeDefence.Line.MELEE);
	}

	private static void sealCast(AiBot bot, Player me, Castle c, AiSiegePlan.Plan p, War w, Squad q)
	{
		final Artefact art = c.getArtefacts().stream().findFirst().orElse(null);
		if (art == null)
		{
			return;
		}
		if (me.isCastingNow())
		{
			q.doing = "читает печать";
			return;
		}
		final String key = me.getName().toLowerCase();
		final int tries = SEAL_TRY.getOrDefault(key, 0);
		// Core 27.11e: the spots the geodata reaches (the round top of Gludio's stair), a leader per spot (several attacking leaders); the
		// ring guess only where the search found none.
		final List<AiSiegePlan.Pt> spots = sealSpots(c, p, me);
		final AiSiegePlan.Pt spot = !spots.isEmpty() ? spots.get(Math.floorMod(leaderSlot(c, me) + tries, spots.size())) : tries == 0 ? p.seal : around(p.art, p.seal, tries);
		// The core's rule (ConditionPlayerCanTakeCastle): within 200 of the artifact, not below it, at most 45 above.
		final boolean fits = (me.getZ() >= art.getZ()) && ((me.getZ() - art.getZ()) <= 45) && (me.calculateDistance3D(art) <= 190);
		if (!fits)
		{
			// Core 27.11j (the test of 27.11 19:34: Wilix stood 3 min 900 from the artifact, "не находит пути" 6 times - the floors' search
			// from the courtyard failed): the ordinary walk (roads, geodata hops) to the foot of the artifact's stairs, the floors' path
			// only from there (and back to the walk when it finds no way).
			final AiSiegePlan.Pt foot = p.sealFoot;
			if ((foot == null) ? (me.calculateDistance2D(art) > 1500) : ((foot.dist(me) > 250) && (me.calculateDistance2D(art) > 260)))
			{
				go(bot, me, foot != null ? foot : spot, 60, "к артефакту - печать");
				q.doing = "идёт к артефакту";
				return;
			}
			// Core 27.11d (user 27.11: "the leaders stand under the place of the cast - teach them to go up the stairs"): the floors' path.
			final AiSiegeClimb.Result climb = AiSiegeClimb.walk(bot, me, spot, "к артефакту - печать");
			if ((climb == AiSiegeClimb.Result.NO_WAY) && (foot != null) && (foot.dist(me) > 80))
			{
				go(bot, me, foot, 40, "к подножию лестницы - печать");
			}
			switch (climb)
			{
				case THERE ->
				{
					SEAL_TRY.put(key, tries + 1); // Here and still not on the artifact's height: the next side of it.
				}
				case NO_WAY ->
				{
					SEAL_TRY.put(key, tries + 1);
					if ((tries % 4) == 3)
					{
						AiSiegeDebug.log(c, "печать: " + me.getName() + " не находит пути к " + spot + " - другая сторона артефакта");
					}
				}
				default ->
				{
				}
			}
			q.doing = "поднимается к артефакту";
			return;
		}
		final Skill seal = me.getKnownSkill(246);
		if (seal == null)
		{
			q.doing = "нет Seal of Ruler (клан ниже 4 ур.?)";
			return;
		}
		if (bot.getCombat().castBuff(me, art, seal))
		{
			q.doing = "читает печать";
			final long now = System.currentTimeMillis();
			if ((now - w.sealSaidAt) > 60_000)
			{
				w.sealSaidAt = now;
				AiSocial.say(me, ChatType.CLAN, "Читаю печать! Три минуты - держите их!");
				AiSiegeDebug.log(c, "ПЕЧАТЬ: " + me.getName() + " начал читать Seal of Ruler");
			}
		}
		else
		{
			SEAL_TRY.put(key, tries + 1);
		}
	}

	private static final Map<Integer, Long> SEAL_SEARCH_AT = new ConcurrentHashMap<>();

	/**
	 * Core 27.11e: the plan's seal spots; none (the plan's line missed the artifact's room) - one search from this leader's place when he
	 * is within 1500 of the artifact (once per 30 s per castle).
	 */
	private static List<AiSiegePlan.Pt> sealSpots(Castle c, AiSiegePlan.Plan p, Player me)
	{
		if (p.sealSpots.isEmpty() && (p.art.dist(me) < 1500))
		{
			final long now = System.currentTimeMillis();
			final Long at = SEAL_SEARCH_AT.get(c.getResidenceId());
			if ((at == null) || ((now - at) > 30_000))
			{
				SEAL_SEARCH_AT.put(c.getResidenceId(), now);
				final String note = AiSiegePlan.searchSeal(p, new AiSiegePlan.Pt(me.getX(), me.getY(), me.getZ()));
				AiSiegeDebug.log(c, "печать: поиск места по геодате от " + me.getName() + " - " + note);
			}
		}
		return p.sealSpots;
	}

	/** The index of this leader among the attacking clans (each leader his own spot on the dais). */
	private static int leaderSlot(Castle c, Player me)
	{
		int i = 0;
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : c.getSiege().getAttackerClans())
		{
			if (sc.getClanId() == me.getClanId())
			{
				return i;
			}
			i++;
		}
		return 0;
	}

	/** Core 27.11e: a free seal spot near the leader for his healer (the top of the dais is small), null - none known. */
	private static AiSiegePlan.Pt topSpotNear(AiSiegePlan.Plan p, Player leader, Player me)
	{
		AiSiegePlan.Pt best = null;
		double bd = Double.MAX_VALUE;
		for (AiSiegePlan.Pt t : p.sealSpots)
		{
			final double d = Math.hypot(t.x() - leader.getX(), t.y() - leader.getY());
			if ((d >= 24) && (d < bd))
			{
				bd = d;
				best = t;
			}
		}
		return best;
	}

	/** A point on the circle round the artifact, turned by 45 degrees per try (another side when the height did not fit). */
	private static AiSiegePlan.Pt around(AiSiegePlan.Pt art, AiSiegePlan.Pt first, int tries)
	{
		final double a0 = Math.atan2(first.y() - art.y(), first.x() - art.x());
		final double a = a0 + ((Math.PI / 4) * ((tries % 2) == 1 ? (tries + 1) / 2 : -(tries / 2)));
		// Core 27.11d: the artifact's floor at 40-140 on that side (a small balcony), else 110 as before.
		for (int r : new int[]
		{
			80,
			60,
			110,
			40,
			140
		})
		{
			final int x = art.x() + (int) (Math.cos(a) * r);
			final int y = art.y() + (int) (Math.sin(a) * r);
			final int h = AiSiegePlan.ground(x, y, art.z() + 40);
			if ((h >= art.z()) && ((h - art.z()) <= 40))
			{
				return new AiSiegePlan.Pt(x, y, h);
			}
		}
		final int x = art.x() + (int) (Math.cos(a) * 110);
		final int y = art.y() + (int) (Math.sin(a) * 110);
		return new AiSiegePlan.Pt(x, y, AiSiegePlan.ground(x, y, art.z() + 20));
	}

	/**
	 * Core 27.11 (user quiz 27.11: "the gates matter more than the people; the attack and its leaders aim at the throne"): the breakers
	 * (warriors, archers, mages, summoners) hit the gate and answer only the one hitting them; the cover (tanks, daggers) fights the
	 * defenders at the gate; healers and buffers stand behind the breakers. The way open: the artifact's hall is cleared for the seal.
	 */
	private static void breach(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q, boolean wall)
	{
		final War w = WARS.get(c.getResidenceId());
		if ((w != null) && gathering(bot, me, c, s, w, q))
		{
			return; // Core 27.11j: the wave gathers behind the breach.
		}
		// Core 27.11j: an open (not broken) gate is still a gate to break - the keeper shuts it in the face of whoever runs in.
		final AiSiegePlan.Gate g = wall ? p.nextWallUnbroken() : p.nextUnbroken();
		final int r = rank(me);
		if ((g == null) && (w != null) && escortStep(bot, me, c, s, p, w, q))
		{
			return; // Core 27.11j: the leader's escort squad.
		}
		if (g == null)
		{
			// The way is open: to the artifact, clear it for the seal. Core 27.11i (user 27.11 18:51 + quiz round 9: "the other squads
			// distract and cover, the leader's squad breaks through"): first whoever hits a leader running to the seal or stands by his
			// way, then the hall's defenders by the kill order - the squad goes into the hall ahead of him.
			if (r != 0)
			{
				final Player run = runner(me, c, s);
				Player foe = null;
				String what = "бой у артефакта";
				if (run != null)
				{
					final Player hits = leaderThreat(run, me, s, 0);
					foe = (hits != null) && (hits.getTarget() == run) ? hits : nearestFoeTo(run, me, s, 700);
					what = "прикрывает прорыв " + run.getName() + " к печати";
				}
				if (foe == null)
				{
					foe = nearestFoeTo(p.seal.x(), p.seal.y(), me, s, 900);
					what = "связывает защитников зала";
				}
				if (foe == null)
				{
					foe = nearestFoe(me, s, 700);
					what = "бой у артефакта";
				}
				if (foe != null)
				{
					bot.getCombat().engage(foe, "осада " + c.getName() + ": " + what + " - " + foe.getName());
					return;
				}
			}
			final Npc guard = guardNear(me, 700);
			if ((guard != null) && (r != 0))
			{
				bot.getCombat().engage(guard, "осада " + c.getName() + ": стража у артефакта");
				return;
			}
			go(bot, me, ring(p.seal, q, me, 350), 45, "держит зал артефакта");
			q.doing = "держит зал артефакта";
			return;
		}
		q.doing = "ломает " + g.label() + " (" + g.hpPct() + "%)";
		if (AiSiegeDefence.attackPost(bot, me, c, s, p, q, g))
		{
			return; // Core 27.11c: a hand-set post of the attack (ranged / supports).
		}
		if ((r == 0) || (r == 2))
		{
			// Healers and buffers stay behind the hitters.
			go(bot, me, ring(behind(g.out, p.hq, 220), q, me, 120), 45, "за спинами у " + g.label());
			return;
		}
		final Player hitter = hitter(me, s, 900);
		if (hitter != null)
		{
			bot.getCombat().engage(hitter, "осада " + c.getName() + ": отвечает " + hitter.getName() + " у " + g.label());
			return;
		}
		if (cover(me))
		{
			// Core 27.11b: the flag (our respawn) under attack - the cover goes there, the breakers keep breaking.
			final Set<Npc> flags = me.getClan() == null ? null : s.getFlag(me.getClan());
			final Npc flag = flags == null ? null : flags.stream().filter(f -> !f.isDead() && (f.calculateDistance2D(me) < 1500)).findFirst().orElse(null);
			final Player raider = flag == null ? null : nearestFoeTo(flag, me, s, 700);
			if (raider != null)
			{
				bot.getCombat().engage(raider, "осада " + c.getName() + ": " + raider.getName() + " у нашего флага");
				return;
			}
			final Player foe = nearestFoeTo(g.out.x(), g.out.y(), me, s, 700);
			if (foe != null)
			{
				bot.getCombat().engage(foe, "осада " + c.getName() + ": прикрывает ломающих от " + foe.getName());
				return;
			}
			final Npc guard = guardNear(me, 500);
			if (guard != null)
			{
				bot.getCombat().engage(guard, "осада " + c.getName() + ": стража у " + g.label());
				return;
			}
		}
		final Door d = g.target();
		if (d == null)
		{
			return;
		}
		if (g.wall)
		{
			// Core 27.11h: only siege machines hurt a wall (Door.reduceCurrentHp) - the squad guards the machines at it.
			guardWorks(bot, me, c, s, p, q, g, "стену ломают только машины");
			return;
		}
		// Core 27.11g (user 27.11 16:50: "the mages must start hitting the gate with casts when it has less than 10 % - they hit it at once,
		// spending the mana"): a mage above that fights the defenders round the gate (the walls' snipers too), else waits 350 out.
		if ((AiTactics.role(me) == AiTactics.Role.NUKER) && !finishing(d))
		{
			final Player foe = nearestFoeTo(g.out.x(), g.out.y(), me, s, 1200);
			if (foe != null)
			{
				bot.getCombat().engage(foe, "осада " + c.getName() + ": маг бьёт " + foe.getName() + " у " + g.label() + " (ворота ещё выше " + FINISH_PCT + " %)");
				return;
			}
			final AiSiegePlan.Pt wait = doorFace(d, g, me);
			if (wait.dist(me) > 150)
			{
				go(bot, me, wait, 30, "ждёт " + FINISH_PCT + " % у " + g.label() + " (бережёт ману)");
			}
			q.doing = "маг ждёт " + FINISH_PCT + " % у " + g.label();
			return;
		}
		if (!ranged(me))
		{
			// Core 27.11h (the test of 27.11 17:59: 35 at the outer gate, not one hit in 3 min): the core reaches a door at its position -
			// the leaf's corner at the wall (the hinge) - so a melee breaker takes one of the spots there; none free - it guards the
			// machines and the breakers (user quiz 27.11, round 8).
			final HitSlot slot = hitSlot(g, me);
			if (slot == null)
			{
				guardWorks(bot, me, c, s, p, q, g, "у петли " + g.label() + " нет места");
				return;
			}
			if (me.calculateDistance2D(slot.door()) > hitReach(me, slot.door()))
			{
				go(bot, me, slot.spot(), 8, "к петле " + g.label() + " (бить)");
				return;
			}
			bot.getCombat().engage(slot.door(), "осада " + c.getName() + ": ломает " + g.label() + " у петли");
			return;
		}
		// Core 27.11b (the test of 27.11 01:34: "ENGAGE door d=1205 ... lost the enemy after 180 s" - the core does not walk a bot up to
		// a door from afar, the gate stood): the ranged 350 out before the leaf, then the hit.
		final AiSiegePlan.Pt face = doorFace(d, g, me);
		if (face.dist(me) > 150)
		{
			go(bot, me, face, 30, "к " + g.label() + " (бить)");
			return;
		}
		bot.getCombat().engage(d, "осада " + c.getName() + ": ломает " + g.label());
	}

	// ---------------------------------------------------------------- Core 27.11h: the hinge, the machines' targets, doors between

	/** The melee hit spots of a leaf (door id -> spots nearest the hinge first; once, by the geodata - AiSiegeSeal.hitSpots). */
	private static final Map<Integer, List<AiSiegePlan.Pt>> HIT_SPOTS = new ConcurrentHashMap<>();
	/** Who holds which spot of a leaf (door id -> names by spot, null - free) and when each was last there. */
	private static final Map<Integer, String[]> HIT_WHO = new ConcurrentHashMap<>();
	private static final Map<Integer, long[]> HIT_SEEN = new ConcurrentHashMap<>();
	/** Melee spots per leaf (user quiz 27.11, round 8: "4-5 per leaf, the rest guard the machines and the breakers"). */
	static final int HIT_SLOTS = 5;
	/** A melee surely reaches the door's position from a spot this near (weapon 40 + collision radii 5-11 + the door's 20 - a margin). */
	static final int HIT_REACH = 56;
	private static final long HIT_STALE_MS = 8_000;

	/** A melee breaker's place at a gate: the leaf and the spot by its hinge. */
	record HitSlot(Door door, AiSiegePlan.Pt spot)
	{
	}

	/** Core 27.11h: how near {@code me} must be to the door's position to hit it (the core's maybeMoveToPawn: range + both radii). */
	static int hitReach(Player me, Door d)
	{
		return (me.getPhysicalAttackRange() + me.getTemplate().getCollisionRadius() + d.getTemplate().getCollisionRadius()) - 3;
	}

	/** The melee spots of the leaf {@code d} of the gate {@code g} (once per leaf). */
	static List<AiSiegePlan.Pt> hitSpots(Door d, AiSiegePlan.Gate g)
	{
		final List<AiSiegePlan.Pt> got = HIT_SPOTS.get(d.getId());
		if (got != null)
		{
			return got;
		}
		final int[] nx = new int[4];
		final int[] ny = new int[4];
		for (int i = 0; i < 4; i++)
		{
			nx[i] = d.getX(i);
			ny[i] = d.getY(i);
		}
		final List<AiSiegePlan.Pt> spots = AiSiegeSeal.hitSpots(AiSiegeSeal.SERVER, new AiSiegeSeal.DoorBox(d.getX(), d.getY(), nx, ny, d.getZMin()), g.out, HIT_REACH, HIT_SLOTS);
		HIT_SPOTS.put(d.getId(), spots);
		final Integer castleId = d.getCastle() == null ? null : d.getCastle().getResidenceId();
		final Castle c = castleId == null ? null : CastleManager.getInstance().getCastleById(castleId);
		if (c != null)
		{
			AiSiegeDebug.log(c, "петля " + g.label() + " #" + d.getId() + " (" + d.getX() + "," + d.getY() + "): мест для ближников " + spots.size() + (spots.isEmpty() ? " - бьют только машины и дальники" : " " + spots));
		}
		return spots;
	}

	/**
	 * Core 27.11h (user quiz 27.11, round 8): a melee breaker's spot at the gate {@code g} - the one it holds, else a free one at the leaf
	 * with the most free spots (the nearer leaf of equals); a spot not seen held for {@value #HIT_STALE_MS} ms is free. None - null.
	 */
	static synchronized HitSlot hitSlot(AiSiegePlan.Gate g, Player me)
	{
		final String name = me.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		for (int id : g.doors)
		{
			final Door d = AiSiegePlan.door(id);
			final String[] who = HIT_WHO.get(id);
			if ((d == null) || d.isDead() || d.isOpen() || (who == null))
			{
				continue;
			}
			final List<AiSiegePlan.Pt> spots = hitSpots(d, g);
			for (int i = 0; i < Math.min(spots.size(), HIT_SLOTS); i++)
			{
				if (name.equals(who[i]))
				{
					HIT_SEEN.get(id)[i] = now;
					return new HitSlot(d, spots.get(i));
				}
			}
		}
		Door best = null;
		int bestFree = 0;
		for (int id : g.doors)
		{
			final Door d = AiSiegePlan.door(id);
			if ((d == null) || d.isDead() || d.isOpen() || d.isWall())
			{
				continue;
			}
			final List<AiSiegePlan.Pt> spots = hitSpots(d, g);
			final String[] who = HIT_WHO.computeIfAbsent(id, k -> new String[HIT_SLOTS]);
			final long[] seen = HIT_SEEN.computeIfAbsent(id, k -> new long[HIT_SLOTS]);
			int free = 0;
			for (int i = 0; i < Math.min(spots.size(), HIT_SLOTS); i++)
			{
				if ((who[i] == null) || ((now - seen[i]) > HIT_STALE_MS))
				{
					free++;
				}
			}
			if ((free > bestFree) || ((free == bestFree) && (free > 0) && (best != null) && (me.calculateDistance2D(d) < me.calculateDistance2D(best))))
			{
				best = d;
				bestFree = free;
			}
		}
		if (best == null)
		{
			return null;
		}
		final List<AiSiegePlan.Pt> spots = hitSpots(best, g);
		final String[] who = HIT_WHO.get(best.getId());
		final long[] seen = HIT_SEEN.get(best.getId());
		for (int i = 0; i < Math.min(spots.size(), HIT_SLOTS); i++)
		{
			if ((who[i] == null) || ((now - seen[i]) > HIT_STALE_MS))
			{
				who[i] = name;
				seen[i] = now;
				return new HitSlot(best, spots.get(i));
			}
		}
		return null;
	}

	/** Core 27.11h: the gate of the plan a door belongs to (the route, the walls), or null. */
	static AiSiegePlan.Gate gateOf(AiSiegePlan.Plan p, Door d)
	{
		for (List<AiSiegePlan.Gate> list : List.of(p.route, p.wallRoute, p.walls))
		{
			for (AiSiegePlan.Gate g : list)
			{
				if (g.doors.contains(d.getId()))
				{
					return g;
				}
			}
		}
		return null;
	}

	/**
	 * Core 27.11h (the test of 27.11 17:59: the dwarves "fought" the defenders 35 off behind the closed outer gate for minutes): a closed
	 * door or wall between the two - nobody reaches anybody through it (the core's own move and sight checks).
	 */
	static boolean doorBetween(org.l2jmobius.gameserver.entity.WorldObject a, org.l2jmobius.gameserver.entity.WorldObject b)
	{
		return (a != null) && (b != null) && org.l2jmobius.gameserver.data.xml.DoorData.getInstance().checkIfDoorsBetween(a.getX(), a.getY(), a.getZ(), b.getX(), b.getY(), b.getZ(), a.getInstanceId(), false);
	}

	/** Core 27.11h: our side's siege machines in the zone (a dwarf's Wild Hog / Golem / Swoop). */
	private static List<Summon> ourMachines(Player me, Siege s)
	{
		final List<Summon> out = new ArrayList<>();
		for (Summon m : World.getVisibleObjectsInRange(me, Summon.class, 5000))
		{
			final Player o = m.getOwner();
			if (!m.isDead() && isEngine(m) && (o != null) && (o.getClan() != null) && (me.getClan() != null) && (side(s, o.getClan()) == side(s, me.getClan())))
			{
				out.add(m);
			}
		}
		out.sort(Comparator.comparingInt(Summon::getObjectId));
		return out;
	}

	/**
	 * Core 27.11h (user quiz 27.11, round 8: "the melee without a spot at the hinge guard the machines and the breakers"): a foe at one of
	 * our machines (by the bot's share - the machines spread among the guards by name; at a wall the machines at it first) or at the
	 * breakers fights; none - the bot stands by its machine, else behind the breakers.
	 */
	private static void guardWorks(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q, AiSiegePlan.Gate g, String why)
	{
		final List<Summon> all = ourMachines(me, s);
		final List<Summon> here = new ArrayList<>();
		for (Summon m : all)
		{
			final Integer ordered = MACHINE_ORDER.get(m.getOwner().getName().toLowerCase());
			if ((ordered != null) && g.doors.contains(ordered))
			{
				here.add(m);
			}
		}
		final List<Summon> pool = here.isEmpty() ? all : here;
		final Summon mine = pool.isEmpty() ? null : pool.get(Math.floorMod(me.getName().hashCode(), pool.size()));
		final Player atMachine = mine == null ? null : nearestFoeTo(mine, me, s, 700);
		if (atMachine != null)
		{
			bot.getCombat().engage(atMachine, "осада " + c.getName() + ": охраняет машину " + mine.getOwner().getName() + " от " + atMachine.getName());
			return;
		}
		for (Summon m : all)
		{
			final Player foe = nearestFoeTo(m, me, s, 500);
			if (foe != null)
			{
				bot.getCombat().engage(foe, "осада " + c.getName() + ": " + foe.getName() + " у нашей машины");
				return;
			}
		}
		final Player atGate = nearestFoeTo(g.out.x(), g.out.y(), me, s, 700);
		if (atGate != null)
		{
			bot.getCombat().engage(atGate, "осада " + c.getName() + ": прикрывает ломающих от " + atGate.getName());
			return;
		}
		final Npc guard = guardNear(me, 500);
		if (guard != null)
		{
			bot.getCombat().engage(guard, "осада " + c.getName() + ": стража у " + g.label());
			return;
		}
		if (mine != null)
		{
			go(bot, me, ring(new AiSiegePlan.Pt(mine.getX(), mine.getY(), mine.getZ()), q, me, 160), 45, why + " - охраняет машину " + mine.getOwner().getName());
			q.doing = "охраняет машины у " + g.label();
			return;
		}
		go(bot, me, ring(behind(g.out, p.hq, 160), q, me, 120), 45, why + " - охраняет ломающих");
	}

	/** Core 27.11h: the attack's dwarves of this castle's war (a siege machine skill known), by name - the machines' order (cached 10 s). */
	private static final Map<Integer, Object[]> DWARVES = new ConcurrentHashMap<>();

	private static List<String> dwarves(int castleId)
	{
		final long now = System.currentTimeMillis();
		final Object[] got = DWARVES.get(castleId);
		if ((got != null) && ((now - (long) got[0]) < 10_000))
		{
			@SuppressWarnings("unchecked")
			final List<String> list = (List<String>) got[1];
			return list;
		}
		final List<String> out = new ArrayList<>();
		final War w = WARS.get(castleId);
		if (w != null)
		{
			for (Squad q : w.squads)
			{
				if (!q.attack)
				{
					continue;
				}
				for (String n : q.names)
				{
					final Player o = player(n);
					if ((o != null) && ((o.getKnownSkill(13) != null) || (o.getKnownSkill(299) != null) || (o.getKnownSkill(448) != null)))
					{
						out.add(n.toLowerCase());
					}
				}
			}
		}
		out.sort(String::compareTo);
		DWARVES.put(castleId, new Object[]
		{
			now,
			out
		});
		return out;
	}

	/**
	 * Core 27.11h (user quiz 27.11, round 8: "one dwarf on the gate, the others on the walls"): the structure of the {@code i}-th dwarf - the
	 * first the gate ({@link #machineTarget}), the second the wall of the shortest way, the third the next wall..., the rest the gate; its
	 * wall down - the next standing wall, then the gate.
	 */
	static AiSiegePlan.Gate machineTargetOf(AiSiegePlan.Plan p, int i)
	{
		final AiSiegePlan.Gate main = machineTarget(p);
		if ((i <= 0) || p.walls.isEmpty() || (i > p.walls.size()))
		{
			return main;
		}
		for (int k = 0; k < p.walls.size(); k++)
		{
			final AiSiegePlan.Gate w = p.walls.get((i - 1 + k) % p.walls.size());
			if (!w.down())
			{
				return w;
			}
		}
		return main;
	}

	private static boolean ranged(Player me)
	{
		final AiTactics.Role r = AiTactics.role(me);
		return (r == AiTactics.Role.ARCHER) || (r == AiTactics.Role.NUKER) || (r == AiTactics.Role.SUMMONER);
	}

	/**
	 * Core 27.11b: where {@code me} hits this gate leaf from - on the outer side (towards the gate's out post), the melee 75 from the leaf,
	 * the ranged 350; spread along the leaf by the name (five lanes, 45 apart); the ground by the geodata.
	 */
	static AiSiegePlan.Pt doorFace(Door d, AiSiegePlan.Gate g, Player me)
	{
		double dx = g.out.x() - d.getX();
		double dy = g.out.y() - d.getY();
		final double len = Math.max(1, Math.hypot(dx, dy));
		dx /= len;
		dy /= len;
		final int lane = Math.floorMod(me.getName().hashCode(), 5) - 2;
		// Core 27.11j (user 27.11 20:00: "the archers and mages stand right at the gate in the crowd"): the ranged at the edge of their reach
		// (400-800), 110 apart; the melee 75, 45 apart.
		final boolean far = ranged(me);
		final int back = far ? Math.max(400, Math.min(800, AiTacticsKite.reach(me, AiTactics.role(me)) - 80)) : 75;
		final int step = far ? 110 : 45;
		final int x = d.getX() + (int) ((dx * back) - (dy * lane * step));
		final int y = d.getY() + (int) ((dy * back) + (dx * lane * step));
		return new AiSiegePlan.Pt(x, y, AiSiegePlan.ground(x, y, g.out.z() + 40));
	}

	/**
	 * Core 27.11b (AiCombat.structureTick): a melee bot too far from the door it fights - to its spot first (the core does not path a bot
	 * to a door). Core 27.11h: the spot by the hinge ({@link #hitSlot}). @return walking (or the fight dropped)
	 */
	static boolean approachDoor(AiBot bot, Player me, Door d)
	{
		if (ranged(me) || (me.calculateDistance2D(d) <= hitReach(me, d)))
		{
			return false;
		}
		final Integer castleId = AiSiege.dutyCastle(bot);
		final Castle c = castleId == null ? null : CastleManager.getInstance().getCastleById(castleId);
		final AiSiegePlan.Plan p = c == null ? null : AiSiegePlan.of(c);
		if ((p == null) || !p.ready)
		{
			return false;
		}
		final AiSiegePlan.Gate g = gateOf(p, d);
		if ((g == null) || g.wall)
		{
			return false;
		}
		// Core 27.11h: a melee to its spot by the hinge (the core reaches a door only there); no spot - the fight ends (breach gives it a job).
		final HitSlot slot = hitSlot(g, me);
		if (slot == null)
		{
			bot.getCombat().dropFight("у петли " + g.label() + " нет места - охрана машин");
			return true;
		}
		go(bot, me, slot.spot(), 8, "к петле " + g.label() + " (бить)");
		return true;
	}

	/**
	 * Core 27.11b (the test of 27.11: the Wild Hog Cannon stood at the gate turning round): a siege machine breaks a gate (a flag) with its
	 * own skill - Wild Hog Cannon 4230, Siege Golem's Siege Hammer 4079, Swoop Cannon's Big Bang 5111 / Cannon Fodder 5110 (as the
	 * owner's pet action) - its plain hit does nothing to stone. @return a skill used
	 */
	static boolean machineHit(Player me, Creature target)
	{
		final Summon pet = me.getSummon();
		if ((pet == null) || pet.isDead() || !isEngine(pet) || pet.isCastingNow() || (target == null))
		{
			return false;
		}
		for (int id : new int[]
		{
			4230,
			4079,
			5111,
			5110
		})
		{
			if ((id == 4079) && !target.isDoor())
			{
				continue;
			}
			final int level = org.l2jmobius.gameserver.data.xml.PetSkillData.getInstance().getAvailableLevel(pet, id);
			final Skill sk = level > 0 ? org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(id, level) : null;
			if ((sk != null) && !pet.isSkillDisabled(sk))
			{
				pet.setTarget(target);
				if (target.isDoor())
				{
					// Core 27.11h (the test of 27.11 17:59: three Wild Hogs, not one shot in 4 min): Summon.useMagic refuses a physical
					// skill when PathFinding finds no way to the target - never to a closed door; the cast itself is fine (the core's
					// sight check lets doors through), so it starts here, past that check (reuse, MP, target - beginCast's own checks).
					if ((pet.calculateDistance3D(target) > (sk.getCastRange() + 100)) || (pet.getCurrentMp() < (pet.getStat().getMpConsume(sk) + pet.getStat().getMpInitialConsume(sk))))
					{
						return false;
					}
					pet.doCast(sk);
					return pet.isCastingNow();
				}
				return pet.useMagic(sk, true, false);
			}
		}
		return false;
	}

	/** Core 27.11: the cover of the breakers - tanks and daggers fight the defence at the gate (the rest hit the gate). */
	static boolean cover(Player me)
	{
		final AiTactics.Role r = AiTactics.role(me);
		return (r == AiTactics.Role.TANK) || (r == AiTactics.Role.DAGGER);
	}

	/** Core 27.11: a siege enemy hitting {@code me} right now (attacking or casting at it). */
	private static Player hitter(Player me, Siege s, int range)
	{
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if ((o.getTarget() == me) && (o.isAttackingNow() || o.isCastingNow()) && foe(me, s, o) && !doorBetween(me, o))
			{
				return o;
			}
		}
		return null;
	}

	/**
	 * Core 27.11 (user quiz 27.11): a breaker on its gate - it answers only the one hitting it, not the help calls of the others (the cover
	 * does that). For AiCombat's help.
	 */
	static boolean holdsGate(AiBot bot)
	{
		final Integer castleId = AiSiege.dutyCastle(bot);
		final War w = castleId == null ? null : WARS.get(castleId);
		final Squad q = w == null ? null : w.squadOf(bot.getName());
		final Player me = bot.getPlayer();
		if ((q == null) || (me == null) || !q.attack || ((q.task != Task.BREACH) && (q.task != Task.WALL) && (q.task != Task.SEAL)) || me.isClanLeader())
		{
			return false;
		}
		final int r = rank(me);
		return (r != 0) && (r != 2) && !cover(me);
	}

	private static void towers(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q)
	{
		Tower best = null;
		double bd = Double.MAX_VALUE;
		for (Tower t : TOWERS.getOrDefault(c.getResidenceId(), List.of()))
		{
			if (!t.isDead() && t.isAutoAttackable(me) && s.checkIfInZone(t) && (me.calculateDistance2D(t) < bd))
			{
				bd = me.calculateDistance2D(t);
				best = t;
			}
		}
		if (best == null)
		{
			breach(bot, me, c, s, p, q, false);
			return;
		}
		q.doing = "ломает башню " + best.getName();
		final int r = rank(me);
		final Player foe = nearestFoe(me, s, 600);
		if ((foe != null) && (r != 0))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": " + foe.getName() + " у башни");
			return;
		}
		if ((r == 0) || (r == 2))
		{
			go(bot, me, ring(new AiSiegePlan.Pt(best.getX(), best.getY(), best.getZ()), q, me, 300), 45, "у башни");
			return;
		}
		bot.getCombat().engage(best, "осада " + c.getName() + ": ломает башню");
	}

	private static void guardFlag(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q)
	{
		final Set<Npc> flags = me.getClan() == null ? null : s.getFlag(me.getClan());
		final Npc flag = flags == null ? null : flags.stream().filter(f -> !f.isDead()).findFirst().orElse(null);
		if (flag == null)
		{
			breach(bot, me, c, s, p, q, false);
			return;
		}
		q.doing = "защищает флаг";
		final Player foe = nearestFoeTo(flag, me, s, 1200);
		if ((foe != null) && (rank(me) != 0))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": " + foe.getName() + " у нашего флага");
			return;
		}
		go(bot, me, ring(new AiSiegePlan.Pt(flag.getX(), flag.getY(), flag.getZ()), q, me, 200), 45, "к флагу");
	}

	private static void artifact(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q)
	{
		q.doing = "держит артефакт";
		final Creature hot = urgent(bot, me, s, false);
		if (hot != null)
		{
			bot.getCombat().engage(hot, "осада " + c.getName() + ": " + why(hot));
			return;
		}
		// Core 27.11c: the hall of the artifact in layers - the melee round the seal, the ranged and the supports at the hall's sides.
		AiSiegeDefence.hold(bot, me, c, s, p, q, null);
	}

	/**
	 * Core 27.11 (user quiz 27.11, "in layers"): the squad's gate - archers and mages on the wall above it, the melee in the courtyard
	 * behind it (they meet the breach), healers and buffers behind the melee; the pair by the control towers. Core 27.11c: the posts and the
	 * targets by AiSiegeDefence.
	 */
	private static void gate(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q)
	{
		if (q.helping)
		{
			artifact(bot, me, c, s, p, q); // Core 27.11i: called by the artifact's defenders (artHelp).
			q.doing = "на помощь к артефакту";
			return;
		}
		if (!p.ready || p.route.isEmpty())
		{
			artifact(bot, me, c, s, p, q);
			return;
		}
		final War war = WARS.get(c.getResidenceId());
		if ((war != null) && war.towerGuards.contains(bot.getName().toLowerCase()) && guardTowers(bot, me, c, s, q))
		{
			return;
		}
		// The gate this squad holds: its own by number, the next standing one when it fell; the wall's way when the wall is down.
		AiSiegePlan.Gate g = null;
		int n = 0;
		for (AiSiegePlan.Gate x : p.route)
		{
			if (x.down())
			{
				continue;
			}
			g = x;
			if (n++ >= q.gate)
			{
				break;
			}
		}
		final AiSiegePlan.Gate w = p.wall();
		if ((w != null) && w.down() && (q.gate > 0))
		{
			final AiSiegePlan.Gate wg = p.nextWallGate();
			g = wg != null ? wg : g;
		}
		if (g == null)
		{
			artifact(bot, me, c, s, p, q);
			return;
		}
		q.doing = (q.reinforcing ? "подкрепление у " : "за ") + g.label() + " (" + g.hpPct() + "%)";
		// Core 27.11c (user 27.11, "in layers"): the tank in the passage, the melee round it, the snipers on a height or in the depth of the
		// hall, the supports behind them; hand-set posts first; shut doors on the way - the keeper (AiSiegeDefence, AiSiegeDoors).
		AiSiegeDefence.hold(bot, me, c, s, p, q, g);
	}

	/**
	 * Core 27.11: the post on the wall above a gate for the defenders' archers and mages - a walkable cell 250-900 above the gate's ground,
	 * on the castle's side, 40-260 in from the gate line (the server's geodata); null if the castle has none there.
	 */
	static AiSiegePlan.Pt wallTop(AiSiegePlan.Plan p, AiSiegePlan.Gate g)
	{
		if (g.wallTried)
		{
			return g.wallTop;
		}
		g.wallTried = true;
		final org.l2jmobius.gameserver.geoengine.GeoEngine geo = org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance();
		final double in = Math.atan2(p.art.y() - g.y, p.art.x() - g.x);
		final double side = in + (Math.PI / 2);
		AiSiegePlan.Pt best = null;
		double bestScore = Double.MAX_VALUE;
		for (int d = 40; d <= 260; d += 40)
		{
			for (int o = -360; o <= 360; o += 60)
			{
				final int x = g.x + (int) ((Math.cos(in) * d) + (Math.cos(side) * o));
				final int y = g.y + (int) ((Math.sin(in) * d) + (Math.sin(side) * o));
				if (!geo.hasGeo(x, y))
				{
					continue;
				}
				final int h = geo.getHeight(x, y, g.z + 1000);
				final int up = h - g.z;
				if ((up >= 250) && (up <= 900))
				{
					final double score = d + (Math.abs(o) * 0.5);
					if (score < bestScore)
					{
						bestScore = score;
						best = new AiSiegePlan.Pt(x, y, h);
					}
				}
			}
		}
		g.wallTop = best;
		return best;
	}

	/** Core 27.11: the defence's pair by the control towers - the nearest standing one; the attackers there first. */
	private static boolean guardTowers(AiBot bot, Player me, Castle c, Siege s, Squad q)
	{
		Tower best = null;
		double bd = Double.MAX_VALUE;
		for (Tower t : TOWERS.getOrDefault(c.getResidenceId(), List.of()))
		{
			if (!t.isDead() && (me.calculateDistance2D(t) < bd))
			{
				bd = me.calculateDistance2D(t);
				best = t;
			}
		}
		if (best == null)
		{
			return false;
		}
		final Player foe = nearestFoeTo(best, me, s, 900);
		if (foe != null)
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": бережёт башню от " + foe.getName());
			return true;
		}
		go(bot, me, ring(new AiSiegePlan.Pt(best.getX(), best.getY(), best.getZ()), q, me, 220), 45, "у контрольной башни");
		q.doing = "часть - у башен";
		return true;
	}

	static void sortie(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q)
	{
		final int r = rank(me);
		AiSiegeDefence.forget(bot);
		// Core 27.11c: the owner's sortie from inside - out through the gates its keeper opens (only into a hall without enemies).
		if ((q.task == Task.SORTIE) && (me.getClanId() == c.getOwnerId()) && !outsideWalls(me, p) && p.ready)
		{
			AiSiegePlan.Gate outer = null;
			for (AiSiegePlan.Gate g : p.route)
			{
				if (!g.wall)
				{
					outer = g;
					break;
				}
			}
			if ((outer != null) && (AiSiegeDoors.blocked(bot, me, c, s, p, outer.out, q) == 1))
			{
				return;
			}
		}
		// Targets by worth: a lifter of the enemy, the risen gathering at their flag, the flag itself, a golem, anybody alone.
		final Creature hot = urgent(bot, me, s, false);
		if (hot != null)
		{
			bot.getCombat().engage(hot, "осада " + c.getName() + ": вылазка - " + why(hot));
			return;
		}
		Npc flag = null;
		double fd = Double.MAX_VALUE;
		for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : s.getAttackerClans())
		{
			final Clan ac = AiClanCore.clan(sc.getClanId());
			final Set<Npc> flags = ac == null ? null : s.getFlag(ac);
			if (flags == null)
			{
				continue;
			}
			for (Npc f : flags)
			{
				if (!f.isDead() && f.isAutoAttackable(me) && (me.calculateDistance2D(f) < fd))
				{
					fd = me.calculateDistance2D(f);
					flag = f;
				}
			}
		}
		if ((flag != null) && (r != 0))
		{
			final Player near = nearestFoeTo(flag, me, s, 1000);
			if (near != null)
			{
				bot.getCombat().engage(near, "осада " + c.getName() + ": перехват у флага - " + near.getName());
				q.doing = "перехват у флага";
				return;
			}
			bot.getCombat().engage(flag, "осада " + c.getName() + ": вылазка - сносит флаг");
			q.doing = "сносит флаг";
			return;
		}
		for (Summon sm : World.getVisibleObjectsInRange(me, Summon.class, 1500))
		{
			final Player owner = sm.getOwner();
			if (!sm.isDead() && (owner != null) && (owner.getClan() != null) && s.checkIsAttacker(owner.getClan()) && (r != 0))
			{
				bot.getCombat().engage(sm, "осада " + c.getName() + ": вылазка - " + sm.getName());
				q.doing = "бьёт осадного голема";
				return;
			}
		}
		final Player foe = nearestFoe(me, s, 1500);
		if ((foe != null) && (r != 0))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": вылазка - " + foe.getName());
			q.doing = "вылазка: бой";
			return;
		}
		q.doing = "вылазка: к лагерю атакующих";
		go(bot, me, ring(p.hq, q, me, 250), 45, "вылазка к лагерю атакующих");
	}

	// ---------------------------------------------------------------- rescue, escort, regroup

	private static boolean rescue(AiBot bot, Player me, Castle c, War w, Corpse k)
	{
		final Player dead = player(k.name);
		if ((dead == null) || !dead.isDead())
		{
			k.rezzer = null;
			return false;
		}
		if (dead.isReviveRequested() || me.isCastingNow())
		{
			return true;
		}
		final Skill skill = resSkill(me);
		final Squad q = w.squadOf(me.getName());
		if (q != null)
		{
			q.doing = "поднимает " + dead.getName();
		}
		if (skill != null)
		{
			if (me.calculateDistance2D(dead) > Math.max(250, skill.getCastRange() - 50))
			{
				bot.go(dead.getX(), dead.getY(), dead.getZ(), Math.max(200, skill.getCastRange() - 100), "осада " + c.getName() + ": к телу " + dead.getName());
				return true;
			}
			me.setTarget(dead);
			if (me.useMagic(skill, true, false))
			{
				bot.event("res", "воскрешает " + dead.getName() + " на осаде (" + skill.getName() + ")");
			}
			return true;
		}
		Item scroll = me.getInventory().getItemByItemId(AiRevive.BLESSED_RES_SCROLL);
		if (scroll == null)
		{
			scroll = me.getInventory().getItemByItemId(AiRevive.RES_SCROLL);
		}
		if (scroll == null)
		{
			k.rezzer = null;
			return false;
		}
		if (me.calculateDistance2D(dead) > 350)
		{
			bot.go(dead.getX(), dead.getY(), dead.getZ(), 250, "осада " + c.getName() + ": к телу " + dead.getName() + " со свитком");
			return true;
		}
		final IItemHandler h = ItemHandler.getInstance().getHandler(scroll.getEtcItem());
		if ((h != null) && AiAct.canUseItems(me))
		{
			me.setTarget(dead);
			h.onItemUse(me, scroll, false);
			bot.event("res", "воскрешает " + dead.getName() + " свитком на осаде");
		}
		return true;
	}

	private static boolean escort(AiBot bot, Player me, Castle c, War w, String name)
	{
		final String to = w.escorts.get(name);
		final Player t = to == null ? null : player(to);
		if ((t == null) || t.isDead())
		{
			return false;
		}
		final Siege s = c.getSiege();
		final Player foe = nearestFoeTo(t, me, s, 800);
		if ((foe != null) && (rank(me) != 0))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": прикрывает " + t.getName() + " от " + foe.getName());
			return true;
		}
		if (me.calculateDistance2D(t) > 280)
		{
			bot.go(t.getX(), t.getY(), t.getZ(), 200, "осада " + c.getName() + ": сопровождает " + t.getName());
			return true;
		}
		if (w.escortHere.add(name) && w.risen.containsKey(to))
		{
			AiSiegeDebug.log(c, "эскорт: " + me.getName() + " встретил " + t.getName());
		}
		// With a rescuer it stays by it; with a risen one it waits until they go together.
		return w.risen.containsKey(to) || (w.rescueOf(to) != null);
	}

	private static boolean regroup(AiBot bot, Player me, Castle c, War w, String name)
	{
		final Risen r = w.risen.get(name);
		if (r == null)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final long waited = now - r.at();
		final List<String> group = new ArrayList<>();
		for (Map.Entry<String, Risen> e : w.risen.entrySet())
		{
			final Player o = player(e.getKey());
			if ((o != null) && !o.isDead() && sameSide(o, me) && (o.calculateDistance2D(me) < 700))
			{
				group.add(e.getKey());
			}
		}
		int escortsHere = 0;
		for (Map.Entry<String, String> e : w.escorts.entrySet())
		{
			if (e.getValue().equals(name) && w.escortHere.contains(e.getKey()))
			{
				escortsHere++;
			}
		}
		final int size = group.size() + escortsHere;
		final boolean leader = me.isClanLeader();
		// Core 27.11j (user quiz 27.11, round 10: "the risen at the flag wait for a group of 4+, up to 30 s - nobody runs alone"): attackers.
		final boolean attack = (w.squadOf(name) != null) && w.squadOf(name).attack;
		final int need = attack ? 4 : 3;
		final long wait = attack && !r.priority() ? ATTACK_REGROUP_MS : (r.priority() ? LEADER_REGROUP_MS : REGROUP_MS);
		final boolean go = leader ? ((size >= 3) || ((waited > LEADER_REGROUP_MS) && (size >= 2)) || (waited > LEADER_ALONE_MS)) : ((size >= need) || (escortsHere > 0) || (waited > wait));
		if (!go)
		{
			final Squad q = w.squadOf(name);
			if (q != null)
			{
				q.doing = "ждёт группу у точки подъёма (" + size + ")";
			}
			if (Math.hypot(me.getX() - r.x(), me.getY() - r.y()) > 350)
			{
				bot.go(r.x(), r.y(), r.z(), 150, "осада " + c.getName() + ": ждёт группу");
			}
			return true;
		}
		for (String g : group)
		{
			w.risen.remove(g);
		}
		w.risen.remove(name);
		w.escorts.entrySet().removeIf(e -> e.getValue().equals(name));
		AiSiegeDebug.log(c, "группа из " + size + " (" + String.join(", ", group) + (escortsHere > 0 ? " + эскорт " + escortsHere : "") + ") идёт от точки подъёма" + (leader ? " - с главой" : ""));
		return false;
	}

	// ---------------------------------------------------------------- the Mass Gatekeeper

	private static void massGatekeeper(AiBot bot, Player me, Castle c, AiSiegePlan.Plan p)
	{
		final Npc gk = AiSiegePlan.massGatekeeper(p);
		final Squad q = squadOf(bot);
		final String key = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		final Long at = GK_AT.get(key);
		if ((at != null) && ((now - at) < GK_WAIT_MS))
		{
			if (q != null)
			{
				q.doing = "ждёт Mass Gatekeeper (" + ((now - at) / 1000) + " с)";
			}
			return; // Asked: the teleport comes in 30 s (8 min with every control tower down).
		}
		if (gk == null)
		{
			if (p.courtyard != null)
			{
				bot.go(p.courtyard.x(), p.courtyard.y(), p.courtyard.z(), 300, "осада " + c.getName() + ": из комнаты защитников");
			}
			return;
		}
		if (me.calculateDistance3D(gk) > 120)
		{
			bot.go(gk.getX(), gk.getY(), gk.getZ(), 80, "осада " + c.getName() + ": к Mass Gatekeeper");
			return;
		}
		final AiAct.Dialog d = AiAct.dialog(bot);
		if ((d == null) || (d.npcObjectId() != gk.getObjectId()))
		{
			AiAct.click(bot, gk);
			return;
		}
		final String r = AiAct.choose(bot, "Teleport");
		GK_AT.put(key, now);
		AiAct.closeDialog(bot);
		AiSiegeDebug.log(c, "Mass Gatekeeper: " + me.getName() + " - " + r);
	}

	// ---------------------------------------------------------------- siege summons of the dwarves

	static boolean isEngine(Summon s)
	{
		final int id = s.getId();
		return ((id >= 14737) && (id <= 14798)) || ((id >= 14839) && (id <= 14869));
	}

	/**
	 * The siege summon the bot calls now: {skill, crystal...} row, or null. Core 27.11: a big one (Wild Hog / Siege Golem) unless one was
	 * lost lately - then Swoop Cannon.
	 */
	private static int[] engineOf(AiBot bot, Player me)
	{
		final Long lost = BIG_LOST.get(bot.getName().toLowerCase());
		final boolean bigOk = (lost == null) || ((System.currentTimeMillis() - lost) > BIG_LOST_MS);
		for (int[] e : ENGINES)
		{
			if (!bigOk && (e[0] != 448))
			{
				continue;
			}
			final Skill sk = me.getKnownSkill(e[0]);
			if ((sk != null) && !me.isSkillDisabled(sk) && (me.getInventory().getInventoryItemCount(e[1], -1) >= e[2]) && (me.getInventory().getInventoryItemCount(e[3], -1) >= (e[4] * 3)) && (me.getCurrentMp() >= (sk.getMpInitialConsume() + sk.getMpConsume())))
			{
				return e;
			}
		}
		return null;
	}

	private static boolean big(int skillId)
	{
		return (skillId == 13) || (skillId == 299);
	}

	/** Core 27.11d (setup 15: 30 s for the siege tests): the longest cast of the bot's big machines, from the skill data. */
	private static long bigCastMs(Player me)
	{
		long ms = 0;
		for (int id : new int[]
		{
			13,
			299
		})
		{
			final Skill sk = me.getKnownSkill(id);
			if (sk != null)
			{
				ms = Math.max(ms, sk.getHitTime());
			}
		}
		return ms == 0 ? 300_000 : ms;
	}

	/** Core 27.11e: dwarf -> the door its machine was sent to (AiTactics.petAttack leaves the machine on it). */
	private static final Map<String, Integer> MACHINE_ORDER = new ConcurrentHashMap<>();
	/** Core 27.11e: dwarf -> the last move order of its walking machine. */
	private static final Map<String, Long> MACHINE_MOVE_AT = new ConcurrentHashMap<>();

	/**
	 * Core 27.11e (user 27.11 12:11 with the map of Gludio: "break the outer gates, then take the machine to one of the walls and break it,
	 * after the wall the main entrance of the castle itself if it still stands"): the structure the machines break now - the outer gate,
	 * then the wall of the wall route (if no wall of it is down), then the rest of the main route (the keep's gate); null - nothing left.
	 */
	static AiSiegePlan.Gate machineTarget(AiSiegePlan.Plan p)
	{
		// Core 27.11i (the test of 27.11 18:33: the outer gate fell, Jorus's cannon went for the wall and did not reach it): the gate's
		// machine goes on along the route - the next standing gate; the walls are the other dwarves' (machineTargetOf).
		for (AiSiegePlan.Gate g : p.route)
		{
			if (!g.broken()) // Core 27.11j: a gate the keeper opened is still the machine's target.
			{
				return g;
			}
		}
		final AiSiegePlan.Gate wall = p.wall();
		if ((wall != null) && wall.wall && !wall.down())
		{
			return wall;
		}
		return null;
	}

	/** Core 27.11e: how far the machine reaches a door - Wild Hog's Wild Cannon 2500, Swoop's Big Bang 2000, the Golem's Siege Hammer 600. */
	private static int machineReach(Summon pet)
	{
		final int id = pet.getId();
		if ((id >= 14768) && (id <= 14798))
		{
			return 2300;
		}
		return id >= 14839 ? 1800 : 450;
	}

	/** Core 27.11e (user quiz 27.11 12:11: "the Golem walks, the Hog is called anew"): the Wild Hog (speed 10) does not walk to a new target. */
	private static boolean walks(Summon pet)
	{
		return (pet.getId() < 14768) || (pet.getId() >= 14839);
	}

	/** Core 27.11e: the dwarf's machine has a structure to break (its pet stays on it - AiTactics.petAttack). */
	static boolean machineOrdered(Player me)
	{
		final Integer id = MACHINE_ORDER.get(me.getName().toLowerCase());
		if (id == null)
		{
			return false;
		}
		final Summon pet = me.getSummon();
		final Door d = AiSiegePlan.door(id);
		if ((pet == null) || pet.isDead() || !isEngine(pet) || (d == null) || d.isDead() || d.isOpen())
		{
			MACHINE_ORDER.remove(me.getName().toLowerCase());
			return false;
		}
		return true;
	}

	/**
	 * Core 27.11e: where a machine of this skill is called for the structure {@code g} - in its reach, on the attackers' side. Core 27.11h
	 * (the test of 27.11 17:59: three Wild Hogs on one point): the {@code lane}-th machine at the same structure stands 220 aside of the
	 * one before (right, left, further right...).
	 */
	static AiSiegePlan.Pt machineSpot(AiSiegePlan.Plan p, AiSiegePlan.Gate g, int skillId, int lane)
	{
		final int back = skillId == 13 ? 120 : skillId == 448 ? 350 : 600; // Golem by the door, Swoop and Hog farther out.
		final AiSiegePlan.Pt b = behind(g.out, p.hq, back);
		if (lane <= 0)
		{
			return b;
		}
		final double dx = p.hq.x() - g.out.x();
		final double dy = p.hq.y() - g.out.y();
		final double len = Math.max(1, Math.hypot(dx, dy));
		final int side = (lane % 2) == 1 ? 1 : -1;
		final int by = ((lane + 1) / 2) * 220 * side;
		final int x = b.x() + (int) ((-dy / len) * by);
		final int y = b.y() + (int) ((dx / len) * by);
		return new AiSiegePlan.Pt(x, y, AiSiegePlan.ground(x, y, b.z() + 40));
	}

	/** Core 27.11h: the dwarf's place among the dwarves at the same structure (0 - the first). */
	static int machineLane(AiSiegePlan.Plan p, List<String> dw, int i, AiSiegePlan.Gate target)
	{
		int lane = 0;
		for (int j = 0; (j < i) && (j < dw.size()); j++)
		{
			if (machineTargetOf(p, j) == target)
			{
				lane++;
			}
		}
		return lane;
	}

	/**
	 * User quiz 26.11 #7 / 27.11 / 27.11e: a Warsmith / Maestro calls the siege machine at the structure the machines break now
	 * ({@link #machineTarget}) under the squad's cover; nothing left to break - no machine (the test of 27.11 11:38: a Wild Hog called after
	 * every gate fell shot its owner's targets "backwards"). Out: it breaks that structure; the next one out of its reach - a Golem / Swoop
	 * walks there (the dwarf by it), a Wild Hog is dismissed and a new one called there. Lost or its cast broken - Swoop Cannon. The dwarf
	 * itself: its squad's work (fights near, hits the gate) - @return {@code true} only while it leads / calls the machine
	 */
	private static boolean engine(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q)
	{
		final String key = bot.getName().toLowerCase();
		final long now = System.currentTimeMillis();
		if (me.isCastingNow())
		{
			final Skill cast = me.getLastSkillCast();
			if ((cast != null) && ((cast.getId() == 13) || (cast.getId() == 299) || (cast.getId() == 448)))
			{
				q.doing = "призывает " + cast.getName();
				return true;
			}
			return false;
		}
		// Core 27.11h (user quiz 27.11, round 8): the first dwarf - the gate, the next ones - the walls, the rest - the gate again.
		final List<String> dw = dwarves(c.getResidenceId());
		final int idx = Math.max(0, dw.indexOf(key));
		final AiSiegePlan.Gate target = machineTargetOf(p, idx);
		final int lane = target == null ? 0 : machineLane(p, dw, idx, target);
		final Summon pet = me.getSummon();
		if ((pet != null) && !pet.isDead() && isEngine(pet))
		{
			final boolean big = pet.getId() < 14839;
			if (big)
			{
				BIG_OUT.add(key);
			}
			BIG_CAST.remove(key);
			final Door d = target == null ? null : target.target();
			if (d == null)
			{
				MACHINE_ORDER.remove(key);
				return false; // Nothing to break: it fights with the squad (the owner's targets, AiTactics.petAttack).
			}
			if (pet.calculateDistance3D(d) > machineReach(pet))
			{
				if (walks(pet))
				{
					final AiSiegePlan.Pt to = machineSpot(p, target, pet.getId() < 14768 ? 13 : 448, lane);
					if ((now - MACHINE_MOVE_AT.getOrDefault(key, 0L)) > 3000)
					{
						MACHINE_MOVE_AT.put(key, now);
						pet.setFollowStatus(false);
						pet.getAI().setIntentionMoveTo(new Location(to.x(), to.y(), to.z()));
					}
					MACHINE_ORDER.put(key, d.getId());
					q.doing = "ведёт " + pet.getName() + " к " + target.label();
					return guardMachine(bot, me, c, s, p, q, pet, null, "ведёт машину к " + target.label());
				}
				// The Wild Hog: dismissed, a new one at the next structure (user quiz 27.11 12:11).
				if (engineOf(bot, me) != null)
				{
					BIG_OUT.remove(key); // Not lost - dismissed: no Swoop for it.
					MACHINE_ORDER.remove(key);
					ENGINE_AT.remove(key);
					AiSiegeDebug.log(c, "осадное орудие: " + me.getName() + " - " + pet.getName() + " не достаёт до " + target.label() + ", отзывает - новое у цели");
					pet.unSummon(me);
					return true;
				}
				return false;
			}
			// In reach: it breaks the structure (Core 27.11h: with its skill only - the core lets no summon attack a closed door, there is
			// never a path to it).
			MACHINE_ORDER.put(key, d.getId());
			if (machineHit(me, d))
			{
				AiSiegeDebug.log(c, "осадное орудие: " + pet.getName() + " (" + me.getName() + ") бьёт " + target.label() + " #" + d.getId() + " (" + target.hpPct() + "%)");
			}
			q.doing = pet.getName() + " бьёт " + target.label() + " (" + target.hpPct() + "%)";
			return guardMachine(bot, me, c, s, p, q, pet, target, "у машины");
		}
		MACHINE_ORDER.remove(key);
		// The big one gone (destroyed by the defence) or its cast broken: Swoop next.
		final Long castAt = BIG_CAST.remove(key);
		if (BIG_OUT.remove(key) || ((castAt != null) && ((now - castAt) < (bigCastMs(me) + 30_000))))
		{
			BIG_LOST.put(key, now);
			AiSiegeDebug.log(c, "осадное орудие: " + me.getName() + " - " + (castAt != null ? "каст сбили" : "машину уничтожили") + ", дальше Swoop Cannon");
		}
		if (target == null)
		{
			return false; // Core 27.11e: nothing left to break - no machine, the dwarf fights.
		}
		final int[] e = engineOf(bot, me);
		if (e == null)
		{
			return false;
		}
		if ((now - ENGINE_AT.getOrDefault(key, 0L)) < 30_000)
		{
			return false;
		}
		if ((pet != null) && !pet.isDead())
		{
			pet.unSummon(me); // The Mechanic Golem goes home: the siege one takes its place.
			return true;
		}
		final AiSiegePlan.Pt spot = machineSpot(p, target, e[0], lane);
		if (spot.dist(me) > 300)
		{
			go(bot, me, spot, 150, "место для " + me.getKnownSkill(e[0]).getName() + " у " + target.label());
			q.doing = "идёт ставить " + me.getKnownSkill(e[0]).getName() + " у " + target.label();
			return true;
		}
		if (nearestFoe(me, s, big(e[0]) ? 900 : 600) != null)
		{
			return false; // The squad clears the spot first.
		}
		ENGINE_AT.put(key, now);
		final Skill sk = me.getKnownSkill(e[0]);
		if (bot.getCombat().castBuff(me, me, sk))
		{
			if (big(e[0]))
			{
				BIG_CAST.put(key, now);
			}
			AiSiegeDebug.log(c, "осадное орудие: " + me.getName() + " призывает " + sk.getName() + " (" + (sk.getHitTime() / 1000) + " с каста) на " + target.label() + " #" + target.doors.get(0) + (lane > 0 ? " (место " + (lane + 1) + ")" : "") + " у " + spot);
			AiSocial.say(me, ChatType.CLAN, big(e[0]) ? "Вызываю " + sk.getName() + " на " + target.label() + " - прикройте, это " + (sk.getHitTime() >= 60_000 ? (sk.getHitTime() / 60_000) + " мин" : (sk.getHitTime() / 1000) + " с") + "!" : "Ставлю " + sk.getName() + "!");
			q.doing = "призывает " + sk.getName();
			return true;
		}
		return false;
	}

	/**
	 * Core 27.11e (user 27.11 12:11: "let the machine pound, the dwarf goes to fight and helps to break the gates too"): the dwarf by his
	 * machine - a foe within 700 of it first, then the structure it breaks ({@code door}), else close to it.
	 */
	private static boolean guardMachine(AiBot bot, Player me, Castle c, Siege s, AiSiegePlan.Plan p, Squad q, Summon pet, AiSiegePlan.Gate g, String why)
	{
		final Player foe = nearestFoeTo(pet, me, s, 700);
		if ((foe != null) && (rank(me) != 0))
		{
			bot.getCombat().engage(foe, "осада " + c.getName() + ": " + foe.getName() + " у нашей машины");
			return true;
		}
		// Core 27.11h: a gate - the dwarf hits it at a free spot by the hinge (a wall: only the machine hurts it, the dwarf stays by it).
		final HitSlot slot = (g == null) || g.wall || (me.calculateDistance2D(pet) > 900) ? null : hitSlot(g, me);
		if (slot != null)
		{
			if (me.calculateDistance2D(slot.door()) > hitReach(me, slot.door()))
			{
				go(bot, me, slot.spot(), 8, "к петле " + g.label() + " (бить вместе с машиной)");
				return true;
			}
			bot.getCombat().engage(slot.door(), "осада " + c.getName() + ": ломает вместе с машиной");
			return true;
		}
		if (me.calculateDistance2D(pet) > 300)
		{
			go(bot, me, ring(new AiSiegePlan.Pt(pet.getX(), pet.getY(), pet.getZ()), q, me, 150), 45, why);
		}
		return true;
	}

	/** Core 27.11: a dwarf calling its big machine now (its squad covers it). */
	static boolean callingBig(Player p)
	{
		return (p != null) && p.isCastingNow() && (p.getLastSkillCast() != null) && big(p.getLastSkillCast().getId());
	}

	/**
	 * Before a siege, in a town: the crystals and gemstones of the dwarf's siege summons. Core 05.12 (user quiz 05.12: "everything paid";
	 * was user quiz 26.11 #11 - free for bots): bought at the reference price - the bag's share first, the clan's treasury the rest.
	 */
	static void prepEngines(AiBot bot, Player me)
	{
		if (me.isInsideZone(ZoneId.PEACE))
		{
			giveEngines(bot, me, "куплено, доля клана из казны", 20, true);
		}
	}

	/**
	 * The GM's test siege (user quiz 27.11: "the crystals and gemstones for the golem when a test siege begins, and for its upkeep through
	 * the siege"): two calls of each machine and the gemstones for {@code minutes}. Core 05.12: a GM test tool like the TP start - free.
	 */
	static void prepEnginesHere(AiBot bot, Player me, int minutes)
	{
		giveEngines(bot, me, "тестовая осада ГМа", minutes, false);
	}

	private static void giveEngines(AiBot bot, Player me, String where, int minutes, boolean paid)
	{
		boolean gave = false;
		for (int[] e : ENGINES)
		{
			final Skill sk = me.getKnownSkill(e[0]);
			if (sk == null)
			{
				continue;
			}
			final long crystals = me.getInventory().getInventoryItemCount(e[1], -1);
			final long gems = me.getInventory().getInventoryItemCount(e[3], -1);
			final long wantCrystals = e[2] * 2L;
			final long wantGems = (long) e[4] * Math.max(10, minutes);
			// Core 01.12c: only into a free bag slot - else the next prep (the town, the test siege) gives them.
			if ((crystals < wantCrystals) && AiBag.roomFor(me, e[1], (int) (wantCrystals - crystals), 0, "siege engine crystals"))
			{
				gave |= paid ? buyForSiege(bot, me, e[1], (int) (wantCrystals - crystals)) > 0 : me.addItem(ItemProcessType.BUY, e[1], (int) (wantCrystals - crystals), null, false) != null;
			}
			if ((gems < wantGems) && AiBag.roomFor(me, e[3], (int) (wantGems - gems), 0, "siege engine gemstones"))
			{
				gave |= paid ? buyForSiege(bot, me, e[3], (int) (wantGems - gems)) > 0 : me.addItem(ItemProcessType.BUY, e[3], (int) (wantGems - gems), null, false) != null;
			}
		}
		if (gave)
		{
			bot.event("prep", "перед осадой взял" + bot.getPersona().g("", "а") + " кристаллы и камни для осадных машин (" + where + ", на " + minutes + " мин)");
		}
	}

	/**
	 * Core 05.12 (user quiz 05.12: "everything paid"): {@code n} pieces of a siege item (engine crystals and gemstones, Gemstone C of the
	 * headquarters) at the reference price - the bag pays up to its SupplySharePercent %, the clan's treasury the rest; the treasury short -
	 * as many as the bag's share pays. @return pieces bought
	 */
	static int buyForSiege(AiBot bot, Player me, int itemId, int n)
	{
		if (n <= 0)
		{
			return 0;
		}
		final int price = AiSupply.price(itemId);
		final long bagShare = ((long) Math.max(0, me.getAdena() - AiBuffs.owedBy(me.getName())) * AiLife.supplySharePercent()) / 100;
		final long cost = (long) price * n;
		if ((cost > bagShare) && (me.getClan() != null) && ((cost - bagShare) <= Integer.MAX_VALUE) && (bagShare <= me.getAdena()))
		{
			final int fromClan = (int) (cost - bagShare);
			// Core 06.12b: all checks (slot, weight, both purses) before any adena moves - the bag pays first, the treasury after it.
			if (AiSocial.buyFromNpc(me, itemId, n, price, null, me.getClan(), fromClan))
			{
				bot.event("prep", "купил" + bot.getPersona().g("", "а") + " " + AiSupply.name(itemId) + " x" + n + " за " + cost + " (из казны клана " + fromClan + ")");
				return n;
			}
		}
		final int k = (int) Math.min(n, bagShare / Math.max(1, price));
		return (k > 0) && AiSocial.buyFromNpc(me, itemId, k, price, null) ? k : 0;
	}

	// ---------------------------------------------------------------- the owner and his gates (outside a siege)

	/**
	 * The owner clan's member walks into his castle outside a siege: the closed gates of the route between him and the goal open
	 * before him (as the owner's click on a castle gate does) and close again after 2 min. @return walking to / opening a gate
	 */
	static boolean ownerWalk(AiBot bot, Player me, Castle c, int x, int y, int z, String why)
	{
		if ((c == null) || c.getSiege().isInProgress() || (me.getClanId() <= 0) || (me.getClanId() != c.getOwnerId()))
		{
			return false;
		}
		final AiSiegePlan.Plan p = AiSiegePlan.of(c);
		if ((p == null) || !p.ready || (p.art == null))
		{
			return false;
		}
		final double mine = p.art.dist(me);
		if (mine > 5000)
		{
			// Core 27.11 (the test of 27.11: WildLegion's men walked to the gate on foot from Aden and Giran, 200 000 away, stood 700 s,
			// one in the moat): far away - the journey (teleports) first; the gates only near the castle.
			return false;
		}
		final double goal = Math.hypot(x - p.art.x(), y - p.art.y());
		for (AiSiegePlan.Gate g : p.route)
		{
			if (g.down())
			{
				continue;
			}
			final double gd = Math.hypot(g.x - p.art.x(), g.y - p.art.y());
			if ((mine < (gd - 60)) || (goal > gd))
			{
				continue; // Already inside this gate, or the goal is not behind it.
			}
			if (me.calculateDistance2D(g.out.loc()) > 160)
			{
				bot.go(g.out.x(), g.out.y(), g.out.z(), 100, why + ": к воротам " + g.label());
				return true;
			}
			for (int id : g.doors)
			{
				final Door d = AiSiegePlan.door(id);
				if ((d != null) && !d.isOpen() && !d.isDead())
				{
					d.openMe();
					ThreadPool.schedule(() ->
					{
						if (!c.getSiege().isInProgress() && d.isOpen() && !d.isDead())
						{
							d.closeMe();
						}
					}, 120_000);
				}
			}
			bot.event("clan", "открыл" + bot.getPersona().g("", "а") + " " + g.label() + " своего замка " + c.getName());
			return true;
		}
		return false;
	}

	// ---------------------------------------------------------------- placing (the GM's teleport start)

	/** Where a bot of a squad stands at the start (the debugger's teleport mode). */
	static AiSiegePlan.Pt startPoint(AiBot bot, Castle c)
	{
		final War w = WARS.get(c.getResidenceId());
		final AiSiegePlan.Plan p = AiSiegePlan.of(c);
		final Squad q = w == null ? null : w.squadOf(bot.getName());
		final Player me = bot.getPlayer();
		if ((q == null) || (p == null) || (p.art == null) || (me == null) || (q.task == null))
		{
			return null;
		}
		if (q.attack)
		{
			return ring(p.hq, q, me, 150 + (60 * (q.id % 4)));
		}
		switch (q.task)
		{
			case GATE ->
			{
				int n = 0;
				AiSiegePlan.Gate last = null;
				for (AiSiegePlan.Gate g : p.route)
				{
					if (g.wall || g.down())
					{
						continue;
					}
					last = g;
					if (n++ >= q.gate)
					{
						break;
					}
				}
				return last != null ? AiSiegeDefence.gatePost(bot, me, c, p, q, last).at() : AiSiegeDefence.artifactPost(bot, me, c, p, q).at();
			}
			case SORTIE ->
			{
				return p.courtyard != null ? ring(p.courtyard, q, me, 200) : ring(p.seal, q, me, 260);
			}
			default ->
			{
				return AiSiegeDefence.artifactPost(bot, me, c, p, q).at();
			}
		}
	}

	// ---------------------------------------------------------------- helpers

	static Player player(String name)
	{
		final AiBot b = AiBotManager.getInstance().getBot(name);
		return b == null ? null : b.getPlayer();
	}

	private static Player head(Squad q)
	{
		return player(q.head);
	}

	private static String clanName(int id)
	{
		final Clan c = AiClanCore.clan(id);
		return c == null ? "#" + id : c.getName();
	}

	/** A spot on a ring round {@code at} for this member (its place in the squad turns it), so a squad does not stand on one cell. */
	/**
	 * A squad member's own point round {@code at} (by its index in the squad). Core 27.11e (user 27.11 12:11: "they stand in heaps"): the
	 * walks to these points arrive within 45 (100-200 before - coming from one side the whole squad stopped short in one heap).
	 */
	static AiSiegePlan.Pt ring(AiSiegePlan.Pt at, Squad q, Player me, int radius)
	{
		final int i = Math.max(0, q.names.indexOf(me.getName().toLowerCase()));
		final double a = ((Math.PI * 2) * i) / Math.max(3, q.names.size()) + (q.id * 0.7);
		return new AiSiegePlan.Pt(at.x() + (int) (Math.cos(a) * radius), at.y() + (int) (Math.sin(a) * radius), at.z());
	}

	/** {@code from} moved {@code by} towards {@code to}. */
	static AiSiegePlan.Pt behind(AiSiegePlan.Pt from, AiSiegePlan.Pt to, int by)
	{
		final double len = Math.max(1, from.dist(to));
		return new AiSiegePlan.Pt(from.x() + (int) (((to.x() - from.x()) / len) * Math.min(by, len)), from.y() + (int) (((to.y() - from.y()) / len) * Math.min(by, len)), from.z());
	}

	static void go(AiBot bot, Player me, AiSiegePlan.Pt to, int arrive, String why)
	{
		if (Math.hypot(me.getX() - to.x(), me.getY() - to.y()) > arrive)
		{
			bot.go(to.x(), to.y(), to.z(), arrive, "осада: " + why);
		}
	}

	/** A player of a side the bot fights in this siege. */
	/**
	 * A siege enemy of {@code me}. Core 27.11 (user quiz 27.11: "as in Interlude" - the test of 27.11: four attacking clans fought each
	 * other, the gates stood at 100 %): the attacking clans are one side, the defenders (the owner, its registered allies) the other; after
	 * the castle changes hands the core makes the new owner the only defender and everybody else an attacker - this follows it live.
	 */
	static boolean foe(Player me, Siege siege, Player o)
	{
		if (o.isDead() || (o.getClanId() == me.getClanId()) || ((o.getAllyId() > 0) && (o.getAllyId() == me.getAllyId())) || (o.getClan() == null) || (me.getClan() == null) || !siege.checkIfInZone(o))
		{
			return false;
		}
		final int side = side(siege, me.getClan());
		final int other = side(siege, o.getClan());
		return (side != 0) && (other != 0) && (side != other);
	}

	/** Core 27.11: the side of a clan in this siege - 1 attack, 2 defence (the owner and the registered defenders), 0 none. */
	static int side(Siege siege, Clan clan)
	{
		if (clan == null)
		{
			return 0;
		}
		if (siege.checkIsAttacker(clan))
		{
			return 1;
		}
		return siege.checkIsDefender(clan) || (clan.getCastleId() == siege.getCastle().getResidenceId()) ? 2 : 0;
	}

	/**
	 * Core 27.11i (user 27.11 18:51 + quiz round 9: "they fight in a heap - nobody focuses the mages"): the weight of one step of the kill
	 * order (AiTactics.killOrder) against the distance - a healer 1000 away goes before a tank 100 away; an archer 600 away before a
	 * warrior in the face.
	 */
	static final int KILL_WEIGHT = 400;

	/** Core 27.11i: the score of a siege target - the kill order, then the distance (lower first); the leader reading the seal first. */
	static double killScore(Player me, Player o, double dist)
	{
		return AiSiege.isLeaderSealing(o) ? -100_000 : (AiTactics.killOrder(me, o) * KILL_WEIGHT) + dist;
	}

	/** The foe within {@code range} of {@code me} to hit first (Core 27.11i: by the kill order, then the distance; was the nearest). */
	private static Player nearestFoe(Player me, Siege s, int range)
	{
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, range))
		{
			if (foe(me, s, o) && !doorBetween(me, o)) // Core 27.11h: not through a closed gate.
			{
				final double d = killScore(me, o, me.calculateDistance2D(o));
				if (d < bd)
				{
					bd = d;
					best = o;
				}
			}
		}
		return best;
	}

	/** The foe nearest to {@code around} (a leader, a flag) that {@code me} fights. */
	private static Player nearestFoeTo(org.l2jmobius.gameserver.entity.WorldObject around, Player me, Siege s, int range)
	{
		return nearestFoeTo(around.getX(), around.getY(), me, s, range);
	}

	/** The foe nearest to the point that {@code me} fights. */
	static Player nearestFoeTo(int ax, int ay, Player me, Siege s, int range)
	{
		Player best = null;
		double bd = Double.MAX_VALUE;
		for (Player o : World.getVisibleObjectsInRange(me, Player.class, range + 600))
		{
			if (foe(me, s, o) && !doorBetween(me, o)) // Core 27.11h: not through a closed gate.
			{
				final double d = Math.hypot(o.getX() - ax, o.getY() - ay);
				final double sc = killScore(me, o, d); // Core 27.11i: the kill order first.
				if ((d < range) && (sc < bd))
				{
					bd = sc;
					best = o;
				}
			}
		}
		return best;
	}

	/** A siege guard (NPC defender) on me or close. */
	private static Npc guardNear(Player me, int range)
	{
		Npc best = null;
		double bd = Double.MAX_VALUE;
		for (Defender d : World.getVisibleObjectsInRange(me, Defender.class, range))
		{
			if (d.isDead() || !d.isAutoAttackable(me))
			{
				continue;
			}
			final double dist = me.calculateDistance2D(d);
			if ((AiBot.victimOf(d) == me) || (dist < 300))
			{
				if (dist < bd)
				{
					bd = dist;
					best = d;
				}
			}
		}
		return best;
	}

	/**
	 * Core 26.11 (user quiz 26.11 #12, "the castle map in the browser"): the sieges for the route map's layer - every castle with a plan,
	 * a running siege or bots on duty ({@code all}: every castle, their plans are made now).
	 */
	static String json(boolean all)
	{
		final StringBuilder sb = new StringBuilder("{\"castles\":[");
		boolean first = true;
		for (Castle c : CastleManager.getInstance().getCastles())
		{
			final Siege s = c.getSiege();
			final War w = WARS.get(c.getResidenceId());
			AiSiegePlan.Plan p = AiSiegePlan.peek(c.getResidenceId());
			if ((p == null) && (all || (w != null) || ((s != null) && s.isInProgress())))
			{
				p = AiSiegePlan.of(c);
			}
			if ((p == null) && (w == null))
			{
				continue;
			}
			sb.append(first ? "" : ",").append("{\"id\":").append(c.getResidenceId()).append(",\"name\":").append(AiLlm.jsonString(c.getName())).append(",\"owner\":").append(AiLlm.jsonString(c.getOwner() == null ? "NPC" : c.getOwner().getName())).append(",\"on\":").append((s != null) && s.isInProgress()).append(",\"start\":").append(AiLlm.jsonString(s == null ? "" : new java.text.SimpleDateFormat("dd.MM HH:mm").format(s.getSiegeDate().getTime())));
			first = false;
			if (p != null)
			{
				sb.append(",\"plan\":{\"ready\":").append(p.ready).append(",\"state\":").append(AiLlm.jsonString(p.describe()));
				pt(sb, "art", p.art);
				pt(sb, "seal", p.seal);
				pt(sb, "sealFoot", p.sealFoot); // Core 27.11e: the geodata's seal spots and the foot of their stairs.
				sb.append(",\"sealSpots\":[");
				for (int i = 0; i < p.sealSpots.size(); i++)
				{
					sb.append(i > 0 ? "," : "").append('[').append(p.sealSpots.get(i).x()).append(',').append(p.sealSpots.get(i).y()).append(']');
				}
				sb.append(']');
				pt(sb, "camp", p.camp);
				pt(sb, "hq", p.hq);
				pt(sb, "rally", p.rally);
				pt(sb, "courtyard", p.courtyard);
				pt(sb, "respawn", p.respawn);
				line(sb, "line", p.line);
				line(sb, "wallLine", p.wallLine);
				gates(sb, "route", p.route);
				gates(sb, "wallRoute", p.wallRoute);
				sb.append('}');
			}
			sb.append(",\"doors\":[");
			boolean f2 = true;
			for (Door d : c.getDoors())
			{
				sb.append(f2 ? "" : ",").append("{\"id\":").append(d.getId()).append(",\"name\":").append(AiLlm.jsonString(d.getTemplate().getName())).append(",\"wall\":").append(d.getTemplate().isWall()).append(",\"dead\":").append(d.isDead()).append(",\"open\":").append(d.isOpen()).append(",\"hp\":").append((int) ((100 * d.getCurrentHp()) / Math.max(1, d.getMaxHp()))).append(",\"pts\":[");
				for (int i = 0; i < 4; i++)
				{
					sb.append(i > 0 ? "," : "").append('[').append(d.getX(i)).append(',').append(d.getY(i)).append(']');
				}
				sb.append("]}");
				f2 = false;
			}
			sb.append("],\"flags\":[");
			f2 = true;
			if ((s != null) && s.isInProgress())
			{
				for (org.l2jmobius.gameserver.mechanics.siege.SiegeClan sc : s.getAttackerClans())
				{
					final Clan cl = AiClanCore.clan(sc.getClanId());
					final Set<Npc> flags = cl == null ? null : s.getFlag(cl);
					if (flags == null)
					{
						continue;
					}
					for (Npc f : flags)
					{
						sb.append(f2 ? "" : ",").append("{\"clan\":").append(AiLlm.jsonString(cl.getName())).append(",\"x\":").append(f.getX()).append(",\"y\":").append(f.getY()).append(",\"hp\":").append((int) f.getCurrentHpPercent()).append(",\"dead\":").append(f.isDead()).append('}');
						f2 = false;
					}
				}
			}
			sb.append("],\"towers\":[");
			f2 = true;
			if ((s != null) && s.isInProgress() && (p != null) && (p.art != null))
			{
				for (Tower t : TOWERS.getOrDefault(c.getResidenceId(), List.of()))
				{
					sb.append(f2 ? "" : ",").append("{\"name\":").append(AiLlm.jsonString(t.getName())).append(",\"x\":").append(t.getX()).append(",\"y\":").append(t.getY()).append(",\"dead\":").append(t.isDead()).append('}');
					f2 = false;
				}
			}
			sb.append("],\"squads\":[");
			f2 = true;
			if (w != null)
			{
				for (Squad q : w.squads)
				{
					sb.append(f2 ? "" : ",").append("{\"label\":").append(AiLlm.jsonString(q.label())).append(",\"clan\":").append(AiLlm.jsonString(clanName(q.clanId))).append(",\"attack\":").append(q.attack).append(",\"task\":").append(AiLlm.jsonString(q.task == null ? "" : q.task.ru)).append(",\"doing\":").append(AiLlm.jsonString(q.doing)).append(",\"head\":").append(AiLlm.jsonString(q.head)).append(",\"members\":[");
					boolean f3 = true;
					for (String n : q.names)
					{
						final Player m = player(n);
						if (m == null)
						{
							continue;
						}
						final String st = m.isDead() ? "dead" : w.risen.containsKey(n) ? "up" : w.rescueOf(n) != null ? "res" : w.escorts.containsKey(n) ? "esc" : "";
						sb.append(f3 ? "" : ",").append("{\"name\":").append(AiLlm.jsonString(m.getName())).append(",\"x\":").append(m.getX()).append(",\"y\":").append(m.getY()).append(",\"hp\":").append((int) m.getCurrentHpPercent()).append(",\"dead\":").append(m.isDead()).append(",\"st\":\"").append(st).append("\",\"role\":\"").append(AiTactics.role(m).name().toLowerCase()).append("\",\"head\":").append(n.equals(q.head)).append('}');
						f3 = false;
					}
					sb.append("]}");
					f2 = false;
				}
			}
			sb.append("],\"defence\":").append(AiSiegeDefence.json(c.getResidenceId())).append('}');
		}
		return sb.append("]}").toString();
	}

	private static void pt(StringBuilder sb, String key, AiSiegePlan.Pt p)
	{
		sb.append(",\"").append(key).append("\":").append(p == null ? "null" : "[" + p.x() + "," + p.y() + "]");
	}

	private static void line(StringBuilder sb, String key, List<int[]> pts)
	{
		sb.append(",\"").append(key).append("\":[");
		for (int i = 0; i < pts.size(); i += 2)
		{
			sb.append(i > 0 ? "," : "").append('[').append(pts.get(i)[0]).append(',').append(pts.get(i)[1]).append(']');
		}
		sb.append(']');
	}

	private static void gates(StringBuilder sb, String key, List<AiSiegePlan.Gate> gates)
	{
		sb.append(",\"").append(key).append("\":[");
		for (int i = 0; i < gates.size(); i++)
		{
			final AiSiegePlan.Gate g = gates.get(i);
			sb.append(i > 0 ? "," : "").append("{\"label\":").append(AiLlm.jsonString(g.label())).append(",\"wall\":").append(g.wall).append(",\"down\":").append(g.down()).append(",\"hp\":").append(g.hpPct()).append(",\"x\":").append(g.x).append(",\"y\":").append(g.y).append('}');
		}
		sb.append(']');
	}

	/** One line per squad for the GM page and the map. */
	static List<String[]> table(int castleId)
	{
		final List<String[]> rows = new ArrayList<>();
		final War w = WARS.get(castleId);
		if (w == null)
		{
			return rows;
		}
		final List<Squad> all = new ArrayList<>(w.squads);
		all.sort(Comparator.comparing((Squad q) -> !q.attack).thenComparingInt(q -> q.id));
		for (Squad q : all)
		{
			final StringBuilder m = new StringBuilder();
			int alive = 0;
			for (String n : q.names)
			{
				final Player p = player(n);
				final String st = p == null ? "?" : p.isDead() ? (w.corpses.containsKey(n) && (w.corpses.get(n).rezzer != null) ? "dead(lifted by " + w.corpses.get(n).rezzer + ")" : "dead") : w.risen.containsKey(n) ? "up" : w.rescueOf(n) != null ? "+res" : w.escorts.containsKey(n) ? "esc" : (int) p.getCurrentHpPercent() + "%";
				if ((p != null) && !p.isDead())
				{
					alive++;
				}
				m.append(m.length() == 0 ? "" : ", ").append(p == null ? n : p.getName()).append(n.equals(q.head) ? "*" : "").append(' ').append(st);
			}
			rows.add(new String[]
			{
				q.label(),
				clanName(q.clanId),
				q.task == null ? "-" : q.task.ru,
				alive + "/" + q.names.size(),
				q.doing,
				m.toString()
			});
		}
		return rows;
	}
}
