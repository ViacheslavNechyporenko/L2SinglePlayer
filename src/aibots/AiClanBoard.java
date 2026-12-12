/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (user quiz 18.11): the clan pages of the board - for players (Alt+B: top PvP, top PK, clans, castles) and the GM's
 * "Clans" tab (treasury, goal, officers, merits, discontent, loans, wars, the log; buttons: siege in 30 min, peace, dissolve), and
 * the PvP leader announcement. Body file (board HTML).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.mechanics.siege.Castle;
import org.l2jmobius.gameserver.util.HtmlUtil;

/**
 * Pages (latin labels - the NA client has no Cyrillic; Russian text goes through the transliteration). Players: {@code _bbsclans
 * [pvp|pk|clans|castles]}. GM: {@code admin_aibot panel clans [id | siege id | peace id | dissolve id]}.
 */
final class AiClanBoard
{
	private static final String GRAY = "A0A0A0";
	private static volatile List<String[]> _pvp = List.of();
	private static volatile List<String[]> _pk = List.of();
	private static volatile String _pvpLeader = "";
	private static long _last;

	private AiClanBoard()
	{
	}

	// ---------------------------------------------------------------- tables

	/** Every minute: the PvP / PK tables (players online - bots are always online); a new PvP leader is announced. */
	static void pvpTick(long now)
	{
		if ((now - _last) < 60_000)
		{
			return;
		}
		_last = now;
		final List<Player> all = new ArrayList<>(AiClanCore.players());
		all.sort(Comparator.comparingInt(Player::getPvpKills).reversed());
		final List<String[]> pvp = new ArrayList<>();
		for (Player p : all)
		{
			if ((pvp.size() < 15) && (p.getPvpKills() > 0))
			{
				pvp.add(row(p, p.getPvpKills()));
			}
		}
		all.sort(Comparator.comparingInt(Player::getPkKills).reversed());
		final List<String[]> pk = new ArrayList<>();
		for (Player p : all)
		{
			if ((pk.size() < 15) && (p.getPkKills() > 0))
			{
				pk.add(row(p, p.getPkKills()));
			}
		}
		_pvp = pvp;
		_pk = pk;
		if (!pvp.isEmpty() && !pvp.get(0)[0].equals(_pvpLeader))
		{
			final String was = _pvpLeader;
			_pvpLeader = pvp.get(0)[0];
			if (!was.isEmpty())
			{
				AiClanCore.announce("Новый лидер PvP — " + _pvpLeader + " (" + pvp.get(0)[3] + " побед)" + (pvp.get(0)[1].isEmpty() ? "" : ", клан " + pvp.get(0)[1]) + ".");
				final AiBot b = AiClan.bot(_pvpLeader);
				if (b != null)
				{
					AiSocial.say(b.getPlayer(), org.l2jmobius.gameserver.network.enums.ChatType.SHOUT, "Первый в PvP — я. Кто следующий?");
					AiChronicle.note(b.getName(), b.getName() + " стал" + b.getPersona().g("", "а") + " первым по PvP в Адене", 3);
				}
			}
		}
	}

	private static String[] row(Player p, int value)
	{
		return new String[]
		{
			p.getName(),
			p.getClan() == null ? "" : p.getClan().getName(),
			Integer.toString(p.getLevel()),
			Integer.toString(value),
			p.getPlayerClass().name()
		};
	}

	/** Place in the PvP table (1 = first), 0 = not in it. */
	static int pvpRank(String name)
	{
		final List<String[]> t = _pvp;
		for (int i = 0; i < t.size(); i++)
		{
			if (t.get(i)[0].equalsIgnoreCase(name))
			{
				return i + 1;
			}
		}
		return 0;
	}

	// ---------------------------------------------------------------- players' page

	static void player(Player p, String rest)
	{
		final String tab = rest == null || rest.isBlank() ? "pvp" : rest.trim().split("\\s+")[0];
		final int w = AiPanel.width(p);
		final StringBuilder sb = new StringBuilder(12000);
		sb.append("<html><body><center><br><br1>");
		sb.append("<table width=").append(w).append("><tr><td height=22><font color=LEVEL>CLANS AND HEROES OF ADEN</font></td></tr></table>");
		sb.append("<table width=").append(w).append("><tr>");
		for (String[] t : new String[][]
		{
			{
				"pvp",
				"Top PvP"
			},
			{
				"pk",
				"Top PK"
			},
			{
				"clans",
				"Clans"
			},
			{
				"castles",
				"Castles"
			}
		})
		{
			sb.append("<td width=110>").append(t[0].equals(tab) ? "<font color=LEVEL>[" + t[1] + "]</font>" : "<button value=\"" + t[1] + "\" action=\"bypass _bbsclans " + t[0] + "\"" + AiPanel.face(t[1]) + ">").append("</td>");
		}
		sb.append("<td width=110><button value=\"Market\" action=\"bypass _bbsmarket\"").append(AiPanel.face("Market")).append("></td><td width=").append(Math.max(10, w - 550)).append(">&nbsp;</td></tr></table><br>");
		switch (tab)
		{
			case "pk" -> table(sb, w, "PK", _pk);
			case "clans" -> clans(sb, w, p);
			case "castles" -> castles(sb, w);
			default -> table(sb, w, "PvP", _pvp);
		}
		HtmlUtil.sendCBHtml(p, AiPanel.finish(sb));
	}

	private static void table(StringBuilder sb, int w, String what, List<String[]> rows)
	{
		sb.append("<table width=").append(w).append("><tr><td width=40>#</td><td width=180>Name</td><td width=160>Clan</td><td width=60>Level</td><td width=170>Class</td><td width=80>").append(what).append("</td></tr></table>");
		int i = 1;
		for (String[] r : rows)
		{
			sb.append("<table width=").append(w).append(i % 2 == 0 ? "" : "").append("><tr><td width=40>").append(i++).append("</td><td width=180>").append(r[0]).append("</td><td width=160><font color=").append(GRAY).append('>').append(r[1]).append("</font></td><td width=60>").append(r[2]).append("</td><td width=170>").append(r[4]).append("</td><td width=80><font color=LEVEL>").append(r[3]).append("</font></td></tr></table>");
		}
		if (rows.isEmpty())
		{
			sb.append("<font color=").append(GRAY).append(">Nobody yet.</font>");
		}
	}

	/** @param viewer the player looking: his trial for each bot clan (Core 10.12, owner quiz 10.12) is a line under its row */
	private static void clans(StringBuilder sb, int w, Player viewer)
	{
		sb.append("<table width=").append(w).append("><tr><td width=150>Clan</td><td width=40>Lv</td><td width=120>Leader</td><td width=60>People</td><td width=70>Rep</td><td width=").append(Math.max(100, w - 440)).append(">Wars / ally / castle / hall</td></tr></table>");
		final List<Clan> list = new ArrayList<>(AiClanCore.clans());
		list.sort(Comparator.comparingInt(Clan::getLevel).thenComparingInt(Clan::getReputationScore).reversed());
		int i = 0;
		for (Clan c : list)
		{
			final List<String> extra = new ArrayList<>();
			for (int id : AiClanCore.wars(c))
			{
				final Clan e = AiClanCore.clan(id);
				if (e != null)
				{
					extra.add("war " + e.getName());
				}
			}
			if (c.getAllyId() > 0)
			{
				extra.add("ally " + c.getAllyName());
			}
			if (c.getCastleId() > 0)
			{
				extra.add("castle");
			}
			final String hall = AiClanHall.hallText(c);
			if (!hall.isEmpty())
			{
				extra.add("hall");
			}
			sb.append("<table width=").append(w).append(i++ % 2 == 1 ? "" : "").append("><tr><td width=150>").append(c.getName()).append("</td><td width=40>").append(c.getLevel()).append("</td><td width=120>").append(c.getLeaderName()).append("</td><td width=60>").append(c.getMembersCount()).append("</td><td width=70>").append(c.getReputationScore()).append("</td><td width=").append(Math.max(100, w - 440)).append("><font color=").append(GRAY).append('>').append(String.join(", ", extra)).append("</font></td></tr></table>");
			final AiClan.State s = AiClan.state(c.getId());
			if ((s != null) && !s.motto.isEmpty())
			{
				sb.append("<table width=").append(w).append("><tr><td width=20>&nbsp;</td><td><font color=808080>").append(AiSocial.transliterate("«" + s.motto + "»")).append("</font></td></tr></table>");
			}
			final String trial = AiClanTrial.boardLine(viewer, c);
			if (!trial.isEmpty())
			{
				sb.append("<table width=").append(w).append("><tr><td width=20>&nbsp;</td><td width=").append(w - 20).append("><font color=LEVEL>").append(trial).append("</font></td></tr></table>");
			}
		}
	}

	private static void castles(StringBuilder sb, int w)
	{
		for (Castle c : AiSiege.castles())
		{
			sb.append("<table width=").append(w).append("><tr><td>").append(AiSocial.transliterate(AiSiege.castleText(c))).append("</td></tr></table>");
		}
	}

	// ---------------------------------------------------------------- GM tab

	/** {@code admin_aibot panel clans ...} */
	static void admin(Player gm, String rest)
	{
		final String[] w = rest == null ? new String[0] : rest.trim().split("\\s+");
		String note = "";
		int show = 0;
		if ((w.length >= 2) && !w[0].isEmpty())
		{
			final int id = parse(w[1]);
			final Clan clan = AiClanCore.clan(id);
			show = id;
			switch (w[0])
			{
				case "siege" -> note = siegeSoon(id);
				case "peace" ->
				{
					if (clan != null)
					{
						for (int e : AiClanCore.wars(clan))
						{
							AiClanCore.endWar(clan, AiClanCore.clan(e));
						}
						note = "All wars of " + clan.getName() + " ended.";
					}
				}
				case "dissolve" ->
				{
					if (clan != null)
					{
						note = "Clan " + clan.getName() + " dissolved.";
						AiClanCore.dissolve(clan);
						show = 0;
					}
				}
				default ->
				{
				}
			}
		}
		else if (w.length == 1)
		{
			show = parse(w[0]);
		}
		final int width = AiPanel.width(gm);
		final StringBuilder sb = new StringBuilder(14000);
		sb.append("<html><body><center><br>");
		sb.append("<table width=").append(width).append("><tr><td height=24>&nbsp;<font color=LEVEL>AI BOTS</font> <font color=A0A0A0>GM panel</font> &nbsp; Clans</td>");
		sb.append("<td width=80>").append(abtn("Bots", "bots", 75)).append("</td><td width=80>").append(abtn("Clans", "clans", 75)).append("</td><td width=80>").append(abtn("Siege", "siege", 75)).append("</td><td width=100><button value=\"Players view\" action=\"bypass _bbsclans\"").append(AiPanel.face("Players view")).append("></td></tr></table>");
		if (!note.isEmpty())
		{
			sb.append("<font color=00FF00>").append(note).append("</font><br>");
		}
		final AiClan.State s = AiClan.state(show);
		if (s == null)
		{
			adminList(sb, width);
		}
		else
		{
			adminClan(sb, width, s);
		}
		HtmlUtil.sendCBHtml(gm, AiPanel.finish(sb));
	}

	private static String abtn(String text, String cmd, int width)
	{
		return "<button value=\"" + text + "\" action=\"bypass admin_aibot panel " + cmd + "\"" + AiPanel.face(text) + ">";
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

	private static void adminList(StringBuilder sb, int w)
	{
		sb.append("<table width=").append(w).append("><tr><td width=140>Clan</td><td width=70>Nature</td><td width=30>Lv</td><td width=110>Leader</td><td width=50>Ppl</td><td width=90>Treasury</td><td width=60>Rep</td><td width=").append(Math.max(80, w - 630)).append(">Goal</td><td width=80></td></tr></table>");
		for (AiClan.State s : AiClan.states())
		{
			final Clan c = s.clan();
			if (c == null)
			{
				continue;
			}
			sb.append("<table width=").append(w).append("><tr><td width=140>").append(c.getName()).append("</td><td width=70>").append(s.style).append("</td><td width=30>").append(c.getLevel()).append("</td><td width=110>").append(c.getLeaderName()).append("</td><td width=50>").append(c.getMembersCount()).append("</td><td width=90>").append(AiClan.fmt(AiClanCore.treasury(c))).append("</td><td width=60>").append(c.getReputationScore()).append("</td><td width=").append(Math.max(80, w - 630)).append("><font color=").append(GRAY).append('>').append(AiSocial.transliterate(AiChronicle.cut(AiClan.goalText(s), 60))).append("</font></td><td width=80>").append(abtn("Open", "clans " + s.id, 75)).append("</td></tr></table>");
		}
		// Core 18.11d: raids now - squads, helpers, strikes of war enemies, the epics of all clans.
		final List<String> raids = AiRaid.raidsText();
		if (!raids.isEmpty())
		{
			sb.append("<br><table width=").append(w).append("><tr><td><font color=LEVEL>Raids now</font></td></tr></table>");
			for (String line : raids)
			{
				sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append('>').append(AiSocial.transliterate(AiChronicle.cut(line, 140))).append("</font></td></tr></table>");
			}
		}
	}

	private static void adminClan(StringBuilder sb, int w, AiClan.State s)
	{
		final Clan c = s.clan();
		if (c == null)
		{
			return;
		}
		sb.append("<table width=").append(w).append("><tr><td><font color=LEVEL>").append(c.getName()).append("</font> - ").append(s.style).append(", level ").append(c.getLevel()).append(", rep ").append(c.getReputationScore()).append(", treasury ").append(AiClan.fmt(AiClanCore.treasury(c))).append(", skills ").append(AiClanCore.skillCount(c)).append("</td>");
		sb.append("<td width=100>").append(abtn("Siege in 30m", "clans siege " + s.id, 95)).append("</td><td width=70>").append(abtn("Peace", "clans peace " + s.id, 65)).append("</td><td width=80>").append(abtn("Dissolve", "clans dissolve " + s.id, 75)).append("</td></tr></table>");
		line(sb, w, "Motto", s.motto);
		line(sb, w, "Leader / founder", c.getLeaderName() + " / " + s.founder);
		line(sb, w, "Officers", String.join(", ", s.officers));
		line(sb, w, "Goal", AiClan.goalText(s) + (s.errand == null ? "" : " - errand: " + s.errand.why));
		line(sb, w, "Wars", AiClanWar.warsText(c));
		line(sb, w, "Ally", c.getAllyId() > 0 ? c.getAllyName() : "-");
		line(sb, w, "Hall / castle", AiClanHall.hallText(c) + (c.getCastleId() > 0 ? " castle #" + c.getCastleId() : ""));
		line(sb, w, "Merits", top(s.merit));
		line(sb, w, "Discontent", top(s.discontent));
		line(sb, w, "Given", topLong(s.given));
		line(sb, w, "Loans", topLong(s.loans));
		line(sb, w, "Vote", s.vote == null ? "-" : s.vote.topic + " " + s.vote.votes);
		sb.append("<br><font color=LEVEL>Log</font><br>");
		final List<String> log;
		synchronized (s)
		{
			log = new ArrayList<>(s.log);
		}
		for (int i = log.size() - 1; (i >= 0) && (i >= (log.size() - 25)); i--)
		{
			sb.append("<table width=").append(w).append("><tr><td><font color=").append(GRAY).append('>').append(AiSocial.transliterate(log.get(i))).append("</font></td></tr></table>");
		}
		sb.append("<br><font color=LEVEL>Clan chat</font><br>");
		for (String l : s.chatLines())
		{
			sb.append("<table width=").append(w).append("><tr><td>").append(AiSocial.transliterate(l)).append("</td></tr></table>");
		}
	}

	private static void line(StringBuilder sb, int w, String label, String value)
	{
		sb.append("<table width=").append(w).append("><tr><td width=140><font color=").append(GRAY).append('>').append(label).append("</font></td><td width=").append(w - 140).append('>').append(AiSocial.transliterate(value == null || value.isEmpty() ? "-" : value)).append("</td></tr></table>");
	}

	private static String top(Map<String, Integer> m)
	{
		return String.join(", ", m.entrySet().stream().sorted(Map.Entry.<String, Integer> comparingByValue().reversed()).limit(8).map(e -> e.getKey() + " " + e.getValue()).toList());
	}

	private static String topLong(Map<String, Long> m)
	{
		return String.join(", ", m.entrySet().stream().sorted(Map.Entry.<String, Long> comparingByValue().reversed()).limit(8).map(e -> e.getKey() + " " + AiClan.fmt(e.getValue())).toList());
	}

	/** GM test button: the next siege of the castle this clan would go for (or the soonest) starts in 30 minutes. */
	private static String siegeSoon(int clanId)
	{
		final Clan clan = AiClanCore.clan(clanId);
		Castle target = null;
		for (Castle c : AiSiege.castles())
		{
			if ((clan != null) && (c.getResidenceId() == clan.getCastleId()))
			{
				target = c;
				break;
			}
			if ((c.getSiege() != null) && !c.getSiege().isInProgress() && ((target == null) || (c.getSiege().getSiegeDate().getTimeInMillis() < target.getSiege().getSiegeDate().getTimeInMillis())))
			{
				target = c;
			}
		}
		if ((target == null) || (target.getSiege() == null) || target.getSiege().isInProgress())
		{
			return "No castle to besiege now.";
		}
		final long when = System.currentTimeMillis() + (30 * 60_000L);
		target.getSiege().getSiegeDate().setTimeInMillis(when);
		target.getSiege().getTimeRegistrationOverDate().setTimeInMillis(when - 300_000);
		target.getSiege().saveSiegeDate();
		target.getSiege().startAutoTask();
		AiClanCore.announce("Осада замка " + target.getName() + " через 30 минут!");
		return "Siege of " + target.getName() + " in 30 minutes (registration closes 5 minutes before).";
	}
}
