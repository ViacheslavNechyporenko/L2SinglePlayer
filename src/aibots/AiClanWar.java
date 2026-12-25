/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c, stages 3-4 (user quizzes 18.11): clan wars (grievances, votes, the fight on sight, help, hunters in exceptional cases,
 * the count and boasting), peace talks face to face on the square of Giran with conditions and votes, and alliances of two clans
 * (agreement of the leaders, a common enemy, the war of the ally, betrayal and poaching of an ally). No core calls: AiClanCore.
 */
package org.l2jmobius.gameserver.aibots;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Wars and alliances (ARCHITECTURE 18zc, stages 3-4).
 * <ul>
 * <li><b>Grievances</b> - per clan pair, decaying: members killed, people poached or pressed out, a raid boss taken from under their
 * nose, a castle / hall / boss wanted by both, race and faith (elves and dark elves) and a cruel or warlike leader. Over the clan's
 * threshold (war-like low, kind high) the leader and officers vote; a declared war is answered by the other clan's vote.</li>
 * <li><b>Fighting</b> - members of a mutual war fight on sight within {@value #SEE} (not outnumbered), and join a fight of their people
 * with a war enemy at once (ADR-0108, {@link #choose}); the attacked call the clan; hunters (3-5, by the leader or an officer) only after heavy losses or a chief killed. Kills count (titles, boasts, the chronicle).</li>
 * <li><b>Peace</b> - at least once a week, at most twice a day: the leaders meet on the square of Giran and say their conditions in the
 * general chat (a ransom, a poached member back, stop the pressure, an apology, an alliance against a stronger enemy); each side's
 * leader and officers vote on the other's conditions; both yes - the conditions are carried out, the war ends.</li>
 * <li><b>Alliances</b> (2 clans at most) - leaders who like each other or share a stronger enemy agree (votes of both clans); the war of
 * the ally becomes ours by the leader's character; an ally can be lured away by a richer clan or break off over grievances.</li>
 * </ul>
 */
final class AiClanWar
{
	static final String KILLS = "wkill:";
	private static final int SEE = 2500;
	private static final long WAR_GAP_MS = 10 * 60_000L;
	private static final long ALLY_GAP_MS = 30 * 60_000L;
	private static final long TALK_MIN_GAP_MS = 4 * 3_600_000L;
	private static final long TALK_WEEK_MS = 7 * 24 * 3_600_000L;
	private static final long MEET_WAIT_MS = 15 * 60_000L;
	private static final int SQUARE_X = 82480;
	private static final int SQUARE_Y = 148600;
	private static final int SQUARE_Z = -3470;
	private static final Random RND = new Random();

	/** Peace talks of two bot clans on the square of Giran. */
	static final class Meeting
	{
		final int a;
		final int b;
		final String envoyA;
		final String envoyB;
		final long started = System.currentTimeMillis();
		boolean talking;

		Meeting(int a, int b, String envoyA, String envoyB)
		{
			this.a = a;
			this.b = b;
			this.envoyA = envoyA;
			this.envoyB = envoyB;
		}
	}

	/** A peace offer of a bot clan to a live leader: accepted by "мир с ..." in the clan chat. */
	record PeaceOffer(int botClan, int ransom, long until)
	{
	}

	private static final Map<String, Meeting> MEETINGS = new ConcurrentHashMap<>();
	private static final Map<Integer, PeaceOffer> PEACE_OFFERS = new ConcurrentHashMap<>();
	private static final Map<String, Long> HANDLED = new ConcurrentHashMap<>();
	private static long _lastWar;
	private static long _lastAlly;

	private AiClanWar()
	{
	}

	// ---------------------------------------------------------------- grievances

	static void grievance(AiClan.State s, int otherClanId, int points, String why)
	{
		if ((s == null) || (otherClanId <= 0) || (otherClanId == s.id) || (points == 0))
		{
			return;
		}
		decay(s, otherClanId);
		s.set("grief:" + otherClanId, s.num("grief:" + otherClanId, 0) + points);
		if (points >= 8)
		{
			s.log("обида на клан " + name(otherClanId) + " (+" + points + "): " + why);
		}
	}

	private static long grief(AiClan.State s, int otherClanId)
	{
		decay(s, otherClanId);
		return s.num("grief:" + otherClanId, 0);
	}

	/** -1 a point per 2 hours. */
	private static void decay(AiClan.State s, int otherClanId)
	{
		final long now = System.currentTimeMillis();
		final long at = s.num("griefAt:" + otherClanId, now);
		final long steps = (now - at) / 7_200_000L;
		if (steps > 0)
		{
			s.set("grief:" + otherClanId, Math.max(0, s.num("grief:" + otherClanId, 0) - steps));
			s.set("griefAt:" + otherClanId, at + (steps * 7_200_000L));
		}
		else if (!s.data.containsKey("griefAt:" + otherClanId))
		{
			s.set("griefAt:" + otherClanId, now);
		}
	}

	private static String name(int clanId)
	{
		final Clan c = AiClanCore.clan(clanId);
		return c == null ? "#" + clanId : c.getName();
	}

	private static int threshold(AiClan.Style style)
	{
		return switch (style)
		{
			case WAR -> 18;
			case CRUEL -> 16;
			case GREED -> 40;
			case HONOR -> 30;
			case KIND -> 50;
		};
	}

	/** Strength of a clan: people, their levels, the clan level and skills. */
	static double power(Clan clan)
	{
		if (clan == null)
		{
			return 0;
		}
		double sum = 0;
		for (Player p : AiClanCore.online(clan))
		{
			sum += p.getLevel();
		}
		final Clan c = clan;
		for (Clan a : AiClanCore.allies(c))
		{
			if (a != c)
			{
				for (Player p : AiClanCore.online(a))
				{
					sum += p.getLevel() * 0.5;
				}
			}
		}
		return sum + (clan.getLevel() * 20) + (AiClanCore.skillCount(clan) * 5);
	}

	// ---------------------------------------------------------------- tick

	static void tick(long now)
	{
		if ((now - _lastWar) > WAR_GAP_MS)
		{
			_lastWar = now;
			for (AiClan.State s : AiClan.states())
			{
				final Clan clan = s.clan();
				if ((clan != null) && AiClan.botLed(clan))
				{
					declareTick(s, clan);
					answerTick(s, clan);
					talksTick(s, clan, now);
					huntTick(s, clan);
				}
			}
		}
		if ((now - _lastAlly) > ALLY_GAP_MS)
		{
			_lastAlly = now;
			allyTick();
		}
		meetingsTick(now);
		PEACE_OFFERS.values().removeIf(o -> now > o.until());
	}

	/** Grievance over the threshold - a vote to declare war (clan level 3+, AltClanMembersForWar). */
	private static void declareTick(AiClan.State s, Clan clan)
	{
		if ((clan.getLevel() < 3) || (clan.getMembersCount() < org.l2jmobius.gameserver.config.PlayerConfig.ALT_CLAN_MEMBERS_FOR_WAR) || (AiClanCore.wars(clan).size() >= 2) || (s.vote != null))
		{
			return;
		}
		raceEnmity(s, clan);
		for (Clan other : AiClanCore.clans())
		{
			if ((other == clan) || clan.isAtWarWith(other.getId()) || ((clan.getAllyId() > 0) && (clan.getAllyId() == other.getAllyId())) || (other.getLevel() < 3))
			{
				continue;
			}
			final long g = grief(s, other.getId());
			if (g < threshold(s.style))
			{
				continue;
			}
			final double ratio = power(other) / Math.max(1, power(clan));
			if ((ratio > 1.8) && (s.style != AiClan.Style.CRUEL))
			{
				continue; // Too strong to fight - the grievance waits.
			}
			final String topic = "объявить вар клану " + other.getName() + " (обида " + g + ")";
			AiClan.vote(s, clan, topic, "WAR", voter -> warVote(voter, s, other, g, ratio), yes ->
			{
				if (yes)
				{
					declare(s, clan, other, "обида: " + g);
				}
				else
				{
					s.set("grief:" + other.getId(), g / 2);
				}
			});
			return;
		}
	}

	private static Boolean warVote(String voter, AiClan.State s, Clan other, long g, double ratio)
	{
		final AiBot b = AiClan.bot(voter);
		if (b == null)
		{
			return Boolean.TRUE;
		}
		final AiPersona.Traits t = b.getPersona().traits();
		final double will = (t.aggression() * 0.4) + (t.bravery() * 0.3) + (g / 100.0) - (ratio * 0.25) - (t.honor() * 0.1) + ((RND.nextDouble() - 0.5) * 0.2) + (b.getPersona().affinity(AiClanCore.leaderName(other)) < -30 ? 0.2 : 0);
		return will >= 0.4;
	}

	/** Elves and dark elves; a cruel or warlike leader finds fault with a clan of another blood now and then. */
	private static void raceEnmity(AiClan.State s, Clan clan)
	{
		if (((s.style != AiClan.Style.CRUEL) && (s.style != AiClan.Style.WAR)) || (RND.nextDouble() > 0.05))
		{
			return;
		}
		final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
		if (lb == null)
		{
			return;
		}
		for (Clan other : AiClanCore.clans())
		{
			final AiBot ol = AiClan.bot(AiClanCore.leaderName(other));
			if ((other == clan) || (ol == null))
			{
				continue;
			}
			final String a = lb.getPersona().race();
			final String b = ol.getPersona().race();
			if ((a.equals("ELF") && b.equals("DARK_ELF")) || (a.equals("DARK_ELF") && b.equals("ELF")) || (!a.equals(b) && (RND.nextDouble() < 0.3)))
			{
				grievance(s, other.getId(), 4, "вражда народов: " + lb.getPersona().raceWord() + " против " + ol.getPersona().raceWord());
				return;
			}
		}
	}

	static void declare(AiClan.State s, Clan clan, Clan other, String why)
	{
		if (AiCraftLab.isLabClan(clan.getId()) || AiCraftLab.isLabClan(other.getId()))
		{
			return; // Core 26.11c (user quiz 26.11): the craft lab's clan is peaceful - no war with it.
		}
		AiClanCore.declareWar(clan, other);
		final long now = System.currentTimeMillis();
		s.set("war:" + other.getId(), now);
		s.set("talk:" + other.getId(), now);
		s.log("объявили вар клану " + other.getName() + " (" + why + ")");
		final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
		if (lb != null)
		{
			AiClanTalk.event(s, clan, lb, "Твой клан только что объявил войну клану " + other.getName() + " (" + why + "). Скажи это клану: за что и что теперь делать.", "Мы объявили вар " + other.getName() + ". Бейте их везде, где встретите.");
			AiSocial.say(lb.getPlayer(), ChatType.SHOUT, other.getName() + ", вы получили своё. Клан " + clan.getName() + " объявляет вам войну!");
		}
		AiClanCore.announce("Клан " + clan.getName() + " объявил войну клану " + other.getName() + ".");
		AiChronicle.note(AiClanCore.leaderName(clan), "клан " + clan.getName() + " объявил войну клану " + other.getName() + " (" + why + ")", 4);
		final AiClan.State os = AiClan.state(other.getId());
		if (os != null)
		{
			os.log("клан " + clan.getName() + " объявил нам вар");
		}
	}

	/** A clan that declared war on us: the leader and officers vote to answer (pride against fear). */
	private static void answerTick(AiClan.State s, Clan clan)
	{
		if (s.vote != null)
		{
			return;
		}
		for (int id : AiClanCore.attackers(clan))
		{
			final Clan other = AiClanCore.clan(id);
			if ((other == null) || clan.isAtWarWith(id) || (s.num("answered:" + id, 0) > (System.currentTimeMillis() - 6 * 3_600_000L)))
			{
				continue;
			}
			s.set("answered:" + id, System.currentTimeMillis());
			final double ratio = power(other) / Math.max(1, power(clan));
			AiClan.vote(s, clan, "ответить на вар клана " + other.getName(), "ANSWER", voter ->
			{
				final AiBot b = AiClan.bot(voter);
				if (b == null)
				{
					return Boolean.TRUE;
				}
				final AiPersona.Traits t = b.getPersona().traits();
				return ((t.bravery() * 0.4) + (t.aggression() * 0.3) + (t.honor() * 0.2) - (ratio * 0.2) + ((RND.nextDouble() - 0.5) * 0.2)) >= 0.35;
			}, yes ->
			{
				if (yes)
				{
					declare(s, clan, other, "ответ на объявление");
				}
				else
				{
					s.log("не стали отвечать на вар " + other.getName());
					AiClan.merit(s, AiClanCore.leaderName(clan), -5, "струсил ответить на вар");
				}
			});
			return;
		}
	}

	// ---------------------------------------------------------------- fighting

	/**
	 * ADR-0108: a war enemy around, for {@link #choose}.
	 * @param distance to the bot
	 * @param gap his level minus the bot's
	 * @param fighting a fight is on: he is hitting one of ours, or one of ours is hitting him
	 * @param yielded the bot gave way to his side (AiConflict.yields)
	 * @param ready not attacked on sight by this bot lately (AiConflict.warReady)
	 */
	record Foe(double distance, int gap, boolean fighting, boolean yielded, boolean ready)
	{
	}

	/**
	 * ADR-0108: the answer of {@link #choose}.
	 * @param index of the foe in the list, -1 - nobody
	 * @param call {@code true} - he is not attacked, the clan is called against him
	 */
	record Choice(int index, boolean call)
	{
	}

	static final Choice NOBODY = new Choice(-1, false);

	/**
	 * ADR-0108 (owner quiz 24.12, round 3: "a living player as an enemy - like any bot enemy"; pure, harness): which war enemy the bot goes
	 * for. First the nearest one already fighting our people - without the upper hand, without the pause per enemy and over the bot's own
	 * truce; else the nearest one that passes the limits of Core 30.11 (was: only the nearest of all was looked at). Too many enemies or
	 * one too strong - never; the clan is called when the first in line is refused so and they outnumber us.
	 * While a fight is on, every enemy around counts; otherwise those of a side the bot gave way to do not (as before).
	 * @param foes the war enemies around, in any order
	 * @param friends clan / alliance mates around (without the bot)
	 * @param free the bot is free of the limits (AiConflict.free)
	 * @param bravery of the bot, 0..1
	 */
	static Choice choose(List<Foe> foes, int friends, boolean free, double bravery)
	{
		boolean running = false;
		int open = 0;
		for (Foe f : foes)
		{
			running |= f.fighting();
			open += f.yielded() ? 0 : 1;
		}
		final int enemies = running ? foes.size() : open;
		if (enemies == 0)
		{
			return NOBODY;
		}
		final boolean tooMany = enemies > (friends + 2);
		final int maxGap = 6 + (int) (bravery * 6) + (friends * 2);
		int first = -1;
		int best = -1;
		for (int i = 0; i < foes.size(); i++)
		{
			final Foe f = foes.get(i);
			if (!f.fighting() && f.yielded())
			{
				continue;
			}
			if ((first < 0) || before(f, foes.get(first)))
			{
				first = i;
			}
			if (tooMany || (f.gap() > maxGap))
			{
				continue;
			}
			// Core 30.11 (user quiz 30.11; bug report 29.11 item 5): below Lv 70 / A-grade a war enemy is attacked on sight only with the
			// upper hand and at most once in 15 minutes per enemy - the war stays, the levelling goes on.
			final boolean allowed = f.fighting() || free || (AiConflict.superior(friends + 1, enemies, f.gap()) && f.ready());
			if (allowed && ((best < 0) || before(f, foes.get(best))))
			{
				best = i;
			}
		}
		if (best >= 0)
		{
			return new Choice(best, false);
		}
		return (tooMany || (foes.get(first).gap() > maxGap)) && (enemies > friends) ? new Choice(first, true) : NOBODY;
	}

	/** The order of {@link #choose}: those already fighting our people first, then by the distance. */
	private static boolean before(Foe a, Foe b)
	{
		return a.fighting() == b.fighting() ? a.distance() < b.distance() : a.fighting();
	}

	/** {@code a} is hitting {@code b} right now (AiCombat.engage reads it the same way). */
	private static boolean hits(Player a, Player b)
	{
		return (a.getTarget() == b) && (a.isAttackingNow() || a.isCastingNow());
	}

	/** One clan or one alliance. */
	private static boolean mates(Player a, Player b)
	{
		return ((a.getClanId() > 0) && (a.getClanId() == b.getClanId())) || ((a.getAllyId() > 0) && (a.getAllyId() == b.getAllyId()));
	}

	/** ADR-0108: a fight with the war enemy {@code o} is on - he is hitting a clan / alliance mate (or the bot), or one of {@code ours} is hitting him. */
	private static boolean fightOn(Player p, Player o, List<Player> ours)
	{
		if (o.isInDuel() || o.isOnEvent() || o.isInOlympiadMode())
		{
			return false; // A duel, an event, the Olympiad: he fights by other rules - no war fight to join.
		}
		if ((o.getTarget() instanceof Player t) && mates(p, t) && hits(o, t))
		{
			return true;
		}
		for (Player f : ours)
		{
			if (hits(f, o))
			{
				return true;
			}
		}
		return false;
	}

	/** Slow tick of a bot: a war enemy on the same location - fight (not outnumbered, not much stronger); who - {@link #choose}. */
	static void scan(AiBot bot, Player p)
	{
		final Clan clan = p.getClan();
		if ((clan == null) || AiClanCore.wars(clan).isEmpty() || bot.getCombat().isFighting() || bot.getCombat().isFleeing() || p.isInsideZone(ZoneId.PEACE) || (p.getCurrentHpPercent() < 50) || AiRaid.busy(bot) || AiSiege.busy(bot) || !AiClanCore.may(p, AiClanCore.ClanPart.WAR))
		{
			return; // ADR-0058 (owner quiz 13.12): an academy pupil goes for no war enemy.
		}
		final List<Player> ours = new ArrayList<>();
		final List<Player> enemies = new ArrayList<>();
		for (Player o : World.getVisibleObjectsInRange(p, Player.class, SEE))
		{
			if (o.isDead() || o.isInsideZone(ZoneId.PEACE))
			{
				continue;
			}
			if (mates(p, o))
			{
				ours.add(o);
				continue;
			}
			if ((o.getClan() != null) && AiClanCore.warFoes(p, o) && !AiRaid.truce(p, o) && (AiSiege.outsider(p, o) == null))
			{
				// ADR-0058 (owner quiz 13.12): a pupil of the enemy's academy is no war target - the core counts no war on him, his kill gives karma.
				enemies.add(o);
			}
		}
		if (enemies.isEmpty())
		{
			return;
		}
		final List<Foe> foes = new ArrayList<>(enemies.size());
		for (Player o : enemies)
		{
			foes.add(new Foe(p.calculateDistance3D(o), o.getLevel() - p.getLevel(), fightOn(p, o, ours), AiConflict.yields(bot, o), AiConflict.warReady(bot, o)));
		}
		final Choice choice = choose(foes, ours.size(), AiConflict.free(p), bot.getPersona().traits().bravery());
		if (choice.index() < 0)
		{
			return;
		}
		final Player target = enemies.get(choice.index());
		final Clan foeClan = target.getClan();
		if (foeClan == null)
		{
			return; // He left his clan this very moment - no war any more.
		}
		if (choice.call())
		{
			AiClanRecruit.callClan(bot, target, "враги по вару, их много");
			return;
		}
		AiConflict.warEngaged(bot, target);
		if (RND.nextDouble() < 0.4)
		{
			AiSocial.sayNear(p, AiClanTalk.pick(new String[]
			{
				target.getName() + ", вар есть вар!",
				"О, " + target.getName() + " из " + foeClan.getName() + ". Иди сюда.",
				"За " + clan.getName() + "!"
			}));
		}
		bot.getCombat().engage(target, "бьёт врага по вару " + target.getName() + " (" + foeClan.getName() + ")");
	}

	/** A player of a mutual war killed another (AiBotManager.onCreatureDeath): the count, merits, boasts, the chronicle. */
	static void onWarKill(Player killer, Player victim)
	{
		final Clan kc = killer.getClan();
		final Clan vc = victim.getClan();
		if ((kc == null) || (vc == null) || !AiClanCore.warFoes(killer, victim))
		{
			return; // ADR-0058 (owner quiz 13.12): a kill with an academy pupil on either side is no war kill (the core does not count it).
		}
		final AiClan.State ks = AiClan.state(kc.getId());
		final AiClan.State vs = AiClan.state(vc.getId());
		if (ks != null)
		{
			final long k = ks.num("wk:" + vc.getId(), 0) + 1;
			ks.set("wk:" + vc.getId(), k);
			ks.set(KILLS + killer.getName(), ks.num(KILLS + killer.getName(), 0) + 1);
			AiClan.merit(ks, killer.getName(), 4, "убил врага по вару " + victim.getName());
			final AiBot kb = AiClan.bot(killer.getName());
			if ((kb != null) && (RND.nextDouble() < (0.2 + (kb.getPersona().traits().aggression() * 0.4))))
			{
				AiSocial.say(killer, ChatType.SHOUT, AiClanTalk.pick(new String[]
				{
					victim.getName() + " из " + vc.getName() + " — лежит. " + kc.getName() + " помнит обиды.",
					"Ещё один из " + vc.getName() + ". Счёт " + k + ":" + ks.num("wd:" + vc.getId(), 0) + ".",
					vc.getName() + ", вы ещё держитесь? " + victim.getName() + " уже нет."
				}));
			}
			if ((k % 5) == 0)
			{
				// Core 20.11: one running score per war in the queue, not one more event every 5 kills.
				AiChronicle.noteLatest(killer.getName(), "в войне " + kc.getName() + " и " + vc.getName() + " счёт ", "в войне " + kc.getName() + " и " + vc.getName() + " счёт " + k + ":" + ks.num("wd:" + vc.getId(), 0), 2);
			}
		}
		if (vs != null)
		{
			vs.set("wd:" + kc.getId(), vs.num("wd:" + kc.getId(), 0) + 1);
			vs.set("recentDeaths:" + kc.getId(), vs.num("recentDeaths:" + kc.getId(), 0) + 1);
			if (AiClan.isChief(vs, victim.getName()))
			{
				vs.set("chiefKilled:" + kc.getId(), System.currentTimeMillis());
			}
		}
	}

	/** Hunters only in exceptional cases (user 18.11): 4+ deaths since the last look, or a chief killed - a squad of 3-5. */
	private static void huntTick(AiClan.State s, Clan clan)
	{
		for (int id : AiClanCore.wars(clan))
		{
			final Clan enemy = AiClanCore.clan(id);
			if ((enemy == null) || !AiClanCore.mutualWar(clan, enemy))
			{
				continue;
			}
			final long deaths = s.num("recentDeaths:" + id, 0);
			final boolean chief = (System.currentTimeMillis() - s.num("chiefKilled:" + id, 0)) < 1_800_000L;
			if ((deaths < 4) && !chief)
			{
				continue;
			}
			s.set("recentDeaths:" + id, 0);
			s.set("chiefKilled:" + id, 0);
			final List<Player> targets = AiClanCore.online(enemy);
			targets.removeIf(Player::isDead);
			targets.removeIf(AiClanCore::isAcademy); // ADR-0058 (owner quiz 13.12): the enemy's academy pupils are no war targets.
			// Core 27.11d (user quiz 27.11): not into a siege this clan is not in.
			targets.removeIf(t -> (AiSiege.siegeAt(t) != null) && (AiSiegeWar.side(AiSiege.siegeAt(t), clan) == 0));
			if (targets.isEmpty())
			{
				continue;
			}
			final List<AiBot> squad = new ArrayList<>();
			for (AiBot b : AiClan.bots(clan))
			{
				if ((squad.size() < 5) && !AiClanDuty.busy(b) && !b.getCombat().isFighting() && ((b.getPersona().traits().bravery() + b.getPersona().traits().aggression()) >= 0.9))
				{
					squad.add(b);
				}
			}
			if (squad.size() < 3)
			{
				continue;
			}
			final Player first = squad.get(0).getPlayer();
			targets.sort(Comparator.comparingDouble(t -> t.calculateDistance3D(first)));
			final Player target = targets.get(0);
			for (AiBot b : squad)
			{
				AiClanDuty.give(b, new AiClanDuty.Duty(AiClanDuty.Kind.HUNT, target.getName(), "отряд охотников клана идёт за " + target.getName() + " (" + enemy.getName() + ")", System.currentTimeMillis() + 3_600_000L, clan.getId()));
			}
			final AiBot leader = AiClan.isChief(s, squad.get(0).getName()) ? squad.get(0) : AiClanTalk.officerBot(s, clan);
			if (leader != null)
			{
				AiClanTalk.event(s, clan, leader, "Клан несёт потери в войне с " + enemy.getName() + (chief ? " (убит офицер или глава)" : "") + ". Ты собираешь отряд охотников (" + squad.size() + ") — идёте за " + target.getName() + " (он у " + AiChronicle.cut(squad.get(0).placeName(), 40) + "?). Скажи это клану.", "Хватит терпеть. Отряд — за мной, идём за " + target.getName() + ".");
			}
			s.log("отряд охотников (" + squad.size() + ") за " + target.getName() + " из " + enemy.getName());
		}
	}

	/** Discontent with the leader from wars lost (AiClan.discontentTick). */
	static int lossPressure(AiClan.State s)
	{
		int d = 0;
		final Clan clan = s.clan();
		for (int id : AiClanCore.wars(clan))
		{
			if ((s.num("wd:" + id, 0) - s.num("wk:" + id, 0)) >= 5)
			{
				d += 2;
			}
		}
		return d;
	}

	/** For prompts: "Клан воюет с X (их убито N, наших M)". */
	static String warsText(Clan clan)
	{
		final AiClan.State s = clan == null ? null : AiClan.state(clan.getId());
		final List<String> parts = new ArrayList<>();
		for (int id : AiClanCore.wars(clan))
		{
			final Clan e = AiClanCore.clan(id);
			if (e != null)
			{
				parts.add(e.getName() + (s == null ? "" : " (врагов убито " + s.num("wk:" + id, 0) + ", наших погибло " + s.num("wd:" + id, 0) + ")"));
			}
		}
		return parts.isEmpty() ? "" : "Клан воюет с: " + String.join(", ", parts) + ".";
	}

	// ---------------------------------------------------------------- peace talks

	/** At least once a week, at most twice a day, 4 h apart: the tired, the losing and the honest want peace more. */
	private static void talksTick(AiClan.State s, Clan clan, long now)
	{
		for (int id : AiClanCore.wars(clan))
		{
			final Clan enemy = AiClanCore.clan(id);
			if ((enemy == null) || MEETINGS.containsKey(key(clan.getId(), id)) || ((now - s.num("talk:" + id, 0)) < TALK_MIN_GAP_MS))
			{
				continue;
			}
			final String day = "talkday:" + id + ":" + LocalDate.now();
			if (s.num(day, 0) >= 2)
			{
				continue;
			}
			final long fought = s.num("wk:" + id, 0) + s.num("wd:" + id, 0);
			final boolean week = (now - s.num("talk:" + id, now)) >= TALK_WEEK_MS;
			final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
			final double honor = lb == null ? 0.5 : lb.getPersona().traits().honor();
			final double want = (fought / 60.0) + (honor * 0.15) + (commonEnemy(clan, enemy) != null ? 0.4 : 0) + ((s.num("wd:" + id, 0) - s.num("wk:" + id, 0)) / 20.0);
			if (!week && (RND.nextDouble() > Math.min(0.6, want)))
			{
				continue;
			}
			final AiBot el = AiClan.bot(AiClanCore.leaderName(enemy));
			if (((lb != null) && AiSiege.busy(lb)) || ((el != null) && AiSiege.busy(el)))
			{
				continue; // Core 27.11d (the test 27.11: Rusys "went to Giran for the talks" in the middle of his siege): after the siege.
			}
			s.set("talk:" + id, now);
			s.set(day, s.num(day, 0) + 1);
			if ((lb != null) && (el != null))
			{
				final Meeting m = new Meeting(clan.getId(), id, lb.getName(), el.getName());
				MEETINGS.put(key(clan.getId(), id), m);
				s.log("переговоры с " + enemy.getName() + ": главы идут на площадь Гирана");
				AiClanTalk.event(s, clan, lb, "Ты идёшь на переговоры о мире с кланом " + enemy.getName() + " на площадь Гирана. Скажи это клану.", "Иду в Гиран говорить с " + enemy.getName() + ". Посмотрим, чего они стоят.");
				final AiClan.State es = AiClan.state(id);
				if (es != null)
				{
					AiClanTalk.event(es, enemy, el, "Клан " + clan.getName() + " зовёт на переговоры о мире на площадь Гирана, ты идёшь. Скажи это клану.", clan.getName() + " просят переговоров. Схожу в Гиран, послушаю.");
				}
			}
			else if (lb != null)
			{
				offerPeaceToPlayer(s, clan, enemy, lb);
			}
			return;
		}
	}

	private static String key(int a, int b)
	{
		return Math.min(a, b) + "-" + Math.max(a, b);
	}

	/** A bot envoy walks to the square of Giran and waits there for the talk. @return {@code true} while it drives the bot */
	static boolean botTick(AiBot bot, Player p)
	{
		for (Meeting m : MEETINGS.values())
		{
			if (m.talking || (!m.envoyA.equalsIgnoreCase(bot.getName()) && !m.envoyB.equalsIgnoreCase(bot.getName())))
			{
				continue;
			}
			if (bot.getCombat().isFighting())
			{
				return false;
			}
			if (AiClanHall.prepare(bot, p, SQUARE_X, SQUARE_Y, SQUARE_Z))
			{
				return true; // Core 18.11d: the hall first - the manager's buffs, its teleport.
			}
			final int r = AiClanDuty.travel(bot, p, SQUARE_X + RND.nextInt(200) - 100, SQUARE_Y + RND.nextInt(200) - 100, SQUARE_Z, 250, "площадь Гирана на переговоры");
			return r == 0;
		}
		return false;
	}

	private static void meetingsTick(long now)
	{
		for (Meeting m : MEETINGS.values())
		{
			if (m.talking)
			{
				continue;
			}
			final Player a = World.getPlayer(m.envoyA);
			final Player b = World.getPlayer(m.envoyB);
			final boolean aHere = (a != null) && (a.calculateDistance2D(new org.l2jmobius.gameserver.entity.Location(SQUARE_X, SQUARE_Y, SQUARE_Z)) < 700);
			final boolean bHere = (b != null) && (b.calculateDistance2D(new org.l2jmobius.gameserver.entity.Location(SQUARE_X, SQUARE_Y, SQUARE_Z)) < 700);
			if ((aHere && bHere) || ((now - m.started) > MEET_WAIT_MS))
			{
				m.talking = true;
				talk(m, aHere && bHere);
			}
		}
	}

	/** Conditions of one side: a ransom (the winner), a poached member back, stop pressing, an apology, an alliance. */
	private static List<String[]> conditions(AiClan.State s, Clan clan, Clan enemy)
	{
		final List<String[]> list = new ArrayList<>();
		final long kills = s.num("wk:" + enemy.getId(), 0);
		final long deaths = s.num("wd:" + enemy.getId(), 0);
		if (kills > (deaths + 2))
		{
			final long ransom = Math.min(3_000_000, Math.max(200_000, (kills - deaths) * 100_000L * (s.style == AiClan.Style.CRUEL ? 2 : 1)));
			list.add(new String[]
			{
				"RANSOM",
				Long.toString(ransom),
				"выкуп " + AiClan.fmt(ransom) + " в нашу казну"
			});
		}
		for (String m : AiClanCore.members(enemy, false)) // ADR-0058: not an academy pupil - a peace never moves him.
		{
			if ((System.currentTimeMillis() - s.num("left:" + m, 0)) < 7 * 24 * 3_600_000L)
			{
				list.add(new String[]
				{
					"RETURN",
					m,
					"вернуть нам " + m
				});
				break;
			}
		}
		if ((s.style == AiClan.Style.HONOR) || (RND.nextDouble() < 0.3))
		{
			list.add(new String[]
			{
				"APOLOGY",
				"",
				"публичное извинение главы"
			});
		}
		final Clan common = commonEnemy(clan, enemy);
		if ((common != null) && (clan.getAllyId() <= 0) && (enemy.getAllyId() <= 0))
		{
			list.add(new String[]
			{
				"ALLY",
				Integer.toString(common.getId()),
				"союз против " + common.getName()
			});
		}
		if (list.isEmpty())
		{
			list.add(new String[]
			{
				"NONE",
				"",
				"просто разойтись миром"
			});
		}
		return list;
	}

	/** A clan stronger than both that is at war with (or hated by) both. */
	static Clan commonEnemy(Clan a, Clan b)
	{
		final AiClan.State sa = AiClan.state(a.getId());
		final AiClan.State sb = AiClan.state(b.getId());
		for (Clan c : AiClanCore.clans())
		{
			if ((c == a) || (c == b))
			{
				continue;
			}
			final boolean hatedA = a.isAtWarWith(c.getId()) || ((sa != null) && (grief(sa, c.getId()) >= 15));
			final boolean hatedB = b.isAtWarWith(c.getId()) || ((sb != null) && (grief(sb, c.getId()) >= 15));
			if (hatedA && hatedB && (power(c) >= Math.max(power(a), power(b))))
			{
				return c;
			}
		}
		return null;
	}

	/** The talk on the square: conditions said in the general chat, both sides vote on the other's, peace or not. */
	private static void talk(Meeting m, boolean face)
	{
		final Clan a = AiClanCore.clan(m.a);
		final Clan b = AiClanCore.clan(m.b);
		final AiClan.State sa = AiClan.state(m.a);
		final AiClan.State sb = AiClan.state(m.b);
		final AiBot ea = AiClan.bot(m.envoyA);
		final AiBot eb = AiClan.bot(m.envoyB);
		if ((a == null) || (b == null) || (sa == null) || (sb == null) || (ea == null) || (eb == null))
		{
			MEETINGS.remove(key(m.a, m.b));
			return;
		}
		final List<String[]> ca = conditions(sa, a, b);
		final List<String[]> cb = conditions(sb, b, a);
		final String ta = String.join("; ", ca.stream().map(c -> c[2]).toList());
		final String tb = String.join("; ", cb.stream().map(c -> c[2]).toList());
		final ChatType ch = face ? ChatType.GENERAL : ChatType.SHOUT;
		speak(ea, ch, "Ты на переговорах о мире с главой клана " + b.getName() + " " + eb.getName() + ". Скажи ему свои условия мира: " + ta + ". Коротко, по характеру.", "Мир на наших условиях: " + ta + ".", 1000);
		speak(eb, ch, "Ты на переговорах о мире с главой клана " + a.getName() + " " + ea.getName() + ". Он требует: " + ta + ". Ответь и скажи свои условия: " + tb + ".", "Наши условия: " + tb + ".", 9000);
		ThreadPool.schedule(() -> AiClan.vote(sb, b, "принять условия " + a.getName() + ": " + ta, "PEACE", voter -> peaceVote(voter, sb, b, a, ca), yesB -> AiClan.vote(sa, a, "принять условия " + b.getName() + ": " + tb, "PEACE", voter -> peaceVote(voter, sa, a, b, cb), yesA -> conclude(m, a, b, sa, sb, ea, eb, ca, cb, yesA && yesB))), 20_000);
	}

	private static void speak(AiBot bot, ChatType ch, String instruction, String fallback, long delay)
	{
		ThreadPool.schedule(() ->
		{
			final Player p = bot.getPlayer();
			final AiLlm llm = AiBotManager.getInstance().llm();
			if ((p == null) || (llm == null) || !llm.requestOpener(bot, AiLlm.persona(bot, "переговоры"), bot.stateForPrompt(), "переговоры", List.of(), instruction, say -> AiSocial.sayModel(p, ch, (say == null) || say.isBlank() ? fallback : say)))
			{
				if (p != null)
				{
					AiSocial.say(p, ch, fallback);
				}
			}
		}, delay);
	}

	/** One voter weighs the other side's conditions: tiredness, losses, honor, a common enemy against pride and the price. */
	private static Boolean peaceVote(String voter, AiClan.State s, Clan clan, Clan enemy, List<String[]> theirs)
	{
		final AiBot b = AiClan.bot(voter);
		if (b == null)
		{
			return Boolean.FALSE;
		}
		final AiPersona.Traits t = b.getPersona().traits();
		final long kills = s.num("wk:" + enemy.getId(), 0);
		final long deaths = s.num("wd:" + enemy.getId(), 0);
		double will = ((kills + deaths) / 60.0) + ((deaths - kills) / 15.0) + (t.honor() * 0.2) + (commonEnemy(clan, enemy) != null ? 0.3 : 0) - (t.aggression() * 0.3) + ((RND.nextDouble() - 0.5) * 0.2);
		for (String[] c : theirs)
		{
			switch (c[0])
			{
				case "RANSOM" -> will -= Math.min(0.5, Long.parseLong(c[1]) / 4_000_000.0) + (t.greed() * 0.2);
				case "RETURN" -> will -= 0.1;
				case "APOLOGY" -> will -= t.aggression() * 0.15;
				case "ALLY" -> will += 0.2;
				default ->
				{
				}
			}
		}
		return will >= 0.25;
	}

	private static void conclude(Meeting m, Clan a, Clan b, AiClan.State sa, AiClan.State sb, AiBot ea, AiBot eb, List<String[]> ca, List<String[]> cb, boolean peace)
	{
		MEETINGS.remove(key(m.a, m.b));
		if (!peace)
		{
			sa.log("переговоры с " + b.getName() + " сорвались");
			sb.log("переговоры с " + a.getName() + " сорвались");
			speak(ea, ChatType.SHOUT, "Переговоры о мире с кланом " + b.getName() + " сорвались — условия не приняты. Скажи это громко, по характеру.", "Мира не будет. " + b.getName() + ", до встречи на поле.", 1000);
			AiChronicle.note(ea.getName(), "переговоры кланов " + a.getName() + " и " + b.getName() + " на площади Гирана сорвались", 2);
			return;
		}
		final List<String> done = new ArrayList<>();
		if (!fulfil(b, sb, a, sa, ca, eb, done) || !fulfil(a, sa, b, sb, cb, ea, done))
		{
			sa.log("мир с " + b.getName() + " не состоялся: условия не выполнены");
			speak(ea, ChatType.SHOUT, "Мир с " + b.getName() + " сорвался: условия не выполнены. Скажи это.", "Договорились, а слово не сдержали. Война продолжается.", 1000);
			return;
		}
		AiClanCore.endWar(a, b);
		sa.set("grief:" + b.getId(), 0);
		sb.set("grief:" + a.getId(), 0);
		sa.log("мир с " + b.getName() + ": " + String.join("; ", done));
		sb.log("мир с " + a.getName() + ": " + String.join("; ", done));
		AiClanCore.announce("Кланы " + a.getName() + " и " + b.getName() + " заключили мир.");
		AiChronicle.note(ea.getName(), "кланы " + a.getName() + " и " + b.getName() + " заключили мир на площади Гирана: " + String.join("; ", done), 4);
		speak(ea, ChatType.CLAN, "Ты только что заключил мир с кланом " + b.getName() + " (" + String.join("; ", done) + "). Скажи это своему клану.", "Мир с " + b.getName() + ". Не трогать их, пока не скажу.", 2000);
		speak(eb, ChatType.CLAN, "Ты только что заключил мир с кланом " + a.getName() + " (" + String.join("; ", done) + "). Скажи это своему клану.", "Мир с " + a.getName() + ". Отбой.", 6000);
	}

	/** {@code payer} carries out the conditions {@code to} asked. @return {@code false} if one could not be done */
	private static boolean fulfil(Clan payer, AiClan.State ps, Clan to, AiClan.State ts, List<String[]> conditions, AiBot payerEnvoy, List<String> done)
	{
		for (String[] c : conditions)
		{
			switch (c[0])
			{
				case "RANSOM" ->
				{
					final int want = (int) Long.parseLong(c[1]);
					final int paid = AiClanCore.transfer(payer, to, want);
					if (paid < (want / 2))
					{
						return false;
					}
					done.add(payer.getName() + " заплатил " + AiClan.fmt(paid));
				}
				case "RETURN" ->
				{
					final AiBot back = AiClan.bot(c[1]);
					if ((back != null) && (back.getPlayer() != null) && (back.getPlayer().getClan() == payer) && !back.getPlayer().isClanLeader() && !AiClanCore.isAcademy(back.getPlayer()))
					{
						// ADR-0058 (owner quiz 13.12): an academy pupil is no part of a war's peace terms - he stays in his academy.
						if ((AiClanCore.remove(payer, c[1], false) == null) && (AiClanCore.join(to, back.getPlayer()) == null))
						{
							AiClanLife.onLeft(ps, c[1], "возвращён по условиям мира");
							AiClanLife.onJoined(ts, to, c[1], "возвращён по условиям мира");
							done.add(c[1] + " вернулся в " + to.getName());
						}
					}
				}
				case "APOLOGY" ->
				{
					if (payerEnvoy.getPlayer() != null)
					{
						AiSocial.say(payerEnvoy.getPlayer(), ChatType.SHOUT, to.getName() + ", приношу извинения от клана " + payer.getName() + ". Пусть будет мир.");
					}
					done.add("глава " + payer.getName() + " извинился");
				}
				case "ALLY" ->
				{
					if (formAlly(to, payer))
					{
						done.add("союз " + to.getName() + " и " + payer.getName());
					}
				}
				default ->
				{
				}
			}
		}
		return true;
	}

	/** A bot clan offers peace to a clan led by a live player: the conditions in a whisper, "мир с ..." in his clan chat accepts. */
	private static void offerPeaceToPlayer(AiClan.State s, Clan clan, Clan enemy, AiBot lb)
	{
		final Player live = AiClanCore.leader(enemy);
		if ((live == null) || !live.isOnline())
		{
			return;
		}
		final long kills = s.num("wk:" + enemy.getId(), 0);
		final long deaths = s.num("wd:" + enemy.getId(), 0);
		final int ransom = kills > (deaths + 2) ? (int) Math.min(3_000_000, (kills - deaths) * 100_000L) : 0;
		PEACE_OFFERS.put(enemy.getId(), new PeaceOffer(clan.getId(), ransom, System.currentTimeMillis() + 3_600_000L));
		AiSocial.whisper(lb.getPlayer(), live, "Клан " + clan.getName() + " предлагает мир" + (ransom > 0 ? " за " + AiClan.fmt(ransom) + " из вашей казны" : "") + ". Согласен — напиши в клан-чат «мир с " + clan.getName() + "».");
	}

	/** "мир с X" of a live leader / officer in his clan chat. */
	static void playerPeace(AiClan.State s, Clan clan, Player sender, String enemyName)
	{
		final Clan enemy = AiClanCore.byName(enemyName);
		if ((enemy == null) || !clan.isAtWarWith(enemy.getId()) && !enemy.isAtWarWith(clan.getId()))
		{
			AiClanCore.tell(sender, "С кланом " + enemyName + " войны нет.");
			return;
		}
		final PeaceOffer o = PEACE_OFFERS.get(clan.getId());
		if ((o != null) && (o.botClan() == enemy.getId()))
		{
			if ((o.ransom() > 0) && (AiClanCore.transfer(clan, enemy, o.ransom()) < (o.ransom() / 2)))
			{
				AiClanCore.tell(sender, "В казне не хватает на выкуп " + AiClan.fmt(o.ransom()) + ".");
				return;
			}
			PEACE_OFFERS.remove(clan.getId());
			AiClanCore.endWar(clan, enemy);
			AiClanCore.announce("Кланы " + clan.getName() + " и " + enemy.getName() + " заключили мир.");
			AiChronicle.note(sender.getName(), "кланы " + clan.getName() + " и " + enemy.getName() + " заключили мир", 3);
			return;
		}
		final AiClan.State es = AiClan.state(enemy.getId());
		if ((es == null) || !AiClan.botLed(enemy))
		{
			AiClanCore.endWar(clan, enemy);
			return;
		}
		AiClan.vote(es, enemy, "мир с " + clan.getName() + " без условий", "PEACE", voter -> peaceVote(voter, es, enemy, clan, List.of()), yes ->
		{
			if (yes)
			{
				AiClanCore.endWar(clan, enemy);
				AiClanCore.announce("Кланы " + clan.getName() + " и " + enemy.getName() + " заключили мир.");
			}
			else
			{
				final AiBot lb = AiClan.bot(AiClanCore.leaderName(enemy));
				if (lb != null)
				{
					offerPeaceToPlayer(es, enemy, clan, lb);
				}
			}
		});
	}

	/** "объявляем вар X" of a live leader / officer: his clan declares (the core's own checks), the bots of his clan react. */
	static void playerWar(AiClan.State s, Clan clan, Player sender, String enemyName)
	{
		final Clan enemy = AiClanCore.byName(enemyName);
		if ((enemy == null) || (enemy == clan))
		{
			return;
		}
		if ((clan.getLevel() < 3) || (clan.getMembersCount() < org.l2jmobius.gameserver.config.PlayerConfig.ALT_CLAN_MEMBERS_FOR_WAR) || ((clan.getAllyId() > 0) && (clan.getAllyId() == enemy.getAllyId())))
		{
			AiClanCore.tell(sender, "Вар можно объявить с 3 уровня клана и " + org.l2jmobius.gameserver.config.PlayerConfig.ALT_CLAN_MEMBERS_FOR_WAR + " человек, не союзнику.");
			return;
		}
		declare(s, clan, enemy, "приказ " + sender.getName());
		AiClanTalk.react(s, clan, sender, "вар " + enemy.getName(), b -> (b.getPersona().traits().aggression() * 0.5) + (b.getPersona().traits().bravery() * 0.4), "Глава объявил войну клану " + enemy.getName() + ". Ответь по характеру: рвёшься в бой или боишься.");
	}

	// ---------------------------------------------------------------- alliances

	private static void allyTick()
	{
		final List<AiClan.State> states = AiClan.states();
		for (AiClan.State s : states)
		{
			final Clan clan = s.clan();
			if ((clan == null) || !AiClan.botLed(clan))
			{
				continue;
			}
			if (clan.getAllyId() <= 0)
			{
				seekAlly(s, clan);
			}
			else
			{
				allyLife(s, clan);
			}
		}
	}

	/** A clan without an alliance looks for a partner: friendly leaders or a common stronger enemy. */
	private static void seekAlly(AiClan.State s, Clan clan)
	{
		if ((s.vote != null) || (RND.nextDouble() > 0.4))
		{
			return;
		}
		final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
		if (lb == null)
		{
			return;
		}
		Clan best = null;
		double bestScore = 0;
		for (Clan other : AiClanCore.clans())
		{
			if ((other == clan) || (other.getAllyId() > 0) || clan.isAtWarWith(other.getId()) || other.isAtWarWith(clan.getId()) || !AiClan.botLed(other) || ((clan.getLevel() < 5) && (other.getLevel() < 5)))
			{
				continue;
			}
			final AiBot ol = AiClan.bot(AiClanCore.leaderName(other));
			double score = (lb.getPersona().affinity(ol.getName()) / 100.0) + (commonEnemy(clan, other) != null ? 0.6 : 0) + (lb.getPersona().race().equals(ol.getPersona().race()) ? 0.15 : 0) - (grief(s, other.getId()) / 30.0);
			score += (RND.nextDouble() - 0.5) * 0.2;
			if (score > bestScore)
			{
				bestScore = score;
				best = other;
			}
		}
		if ((best == null) || (bestScore < 0.6))
		{
			return;
		}
		final Clan partner = best;
		final AiClan.State ps = AiClan.state(partner.getId());
		if (ps == null)
		{
			return;
		}
		AiClan.vote(s, clan, "союз с кланом " + partner.getName(), "ALLY", voter -> allyVote(voter, partner), yes ->
		{
			if (yes)
			{
				AiClan.vote(ps, partner, "союз с кланом " + clan.getName(), "ALLY", voter -> allyVote(voter, clan), yes2 ->
				{
					if (yes2)
					{
						formAlly(clan, partner);
					}
					else
					{
						s.log("клан " + partner.getName() + " отказался от союза");
					}
				});
			}
		});
	}

	private static Boolean allyVote(String voter, Clan other)
	{
		final AiBot b = AiClan.bot(voter);
		if (b == null)
		{
			return Boolean.TRUE;
		}
		final AiPersona.Traits t = b.getPersona().traits();
		return ((t.sociability() * 0.4) + (t.honor() * 0.2) + (b.getPersona().affinity(AiClanCore.leaderName(other)) / 150.0) + 0.2 + ((RND.nextDouble() - 0.5) * 0.2)) >= 0.4;
	}

	/** An alliance of two clans: the clan of level 5+ (the stronger if both) heads it. @return success */
	static boolean formAlly(Clan x, Clan y)
	{
		if ((x == null) || (y == null))
		{
			return false;
		}
		Clan head = (x.getLevel() >= 5) && ((y.getLevel() < 5) || (power(x) >= power(y))) ? x : y;
		final Clan guest = head == x ? y : x;
		if (head.getLevel() < 5)
		{
			return false;
		}
		if ((head.getAllyId() > 0) && (head.getAllyId() != head.getId()))
		{
			return false;
		}
		if (head.getAllyId() <= 0)
		{
			final Player leader = AiClanCore.leader(head);
			String name = "";
			for (int i = 0; i < 10; i++)
			{
				final String n = AiClanNames.name(AiClan.Style.HONOR, "HUMAN", RND) + (RND.nextBoolean() ? "" : "");
				final String allyName = n.length() > 12 ? n.substring(0, 12) + "Pact" : n + "Pact";
				if (!AiClanCore.allyExists(allyName) && (allyName.length() <= 16))
				{
					name = allyName;
					break;
				}
			}
			if (name.isEmpty() || !AiClanCore.createAlly(leader, name))
			{
				return false;
			}
		}
		if (!AiClanCore.joinAlly(head, guest))
		{
			return false;
		}
		final AiClan.State hs = AiClan.state(head.getId());
		final AiClan.State gs = AiClan.state(guest.getId());
		if (hs != null)
		{
			hs.log("союз с " + guest.getName() + " (альянс " + head.getAllyName() + ")");
		}
		if (gs != null)
		{
			gs.log("вступили в альянс " + head.getAllyName() + " с " + head.getName());
		}
		AiClanCore.announce("Кланы " + head.getName() + " и " + guest.getName() + " заключили союз — альянс " + head.getAllyName() + ".");
		AiChronicle.note(AiClanCore.leaderName(head), "кланы " + head.getName() + " и " + guest.getName() + " заключили союз " + head.getAllyName(), 4);
		final AiBot hl = AiClan.bot(AiClanCore.leaderName(head));
		if ((hl != null) && (hs != null))
		{
			AiClanTalk.ally(hs, head, hl, "Ваш клан только что заключил союз с кланом " + guest.getName() + ". Поприветствуй союзников в чате альянса.", "Приветствую союзников из " + guest.getName() + ". Вместе мы сила.");
		}
		return true;
	}

	/** The life of an alliance: the war of the ally, the ally chat, betrayal, being lured away. */
	private static void allyLife(AiClan.State s, Clan clan)
	{
		final List<Clan> allies = AiClanCore.allies(clan);
		final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
		if (lb == null)
		{
			return;
		}
		for (Clan ally : allies)
		{
			if (ally == clan)
			{
				continue;
			}
			// The war of the ally becomes ours by the leader's character.
			for (int id : AiClanCore.wars(ally))
			{
				final Clan enemy = AiClanCore.clan(id);
				if ((enemy != null) && !clan.isAtWarWith(id) && (enemy.getAllyId() != clan.getAllyId()) && (clan.getLevel() >= 3) && (s.vote == null) && (RND.nextDouble() < ((lb.getPersona().traits().honor() * 0.5) + (lb.getPersona().traits().aggression() * 0.4))))
				{
					AiClan.vote(s, clan, "вступить в вар союзника " + ally.getName() + " против " + enemy.getName(), "WAR", voter -> warVote(voter, s, enemy, 20, power(enemy) / Math.max(1, power(clan))), yes ->
					{
						if (yes)
						{
							declare(s, clan, enemy, "за союзника " + ally.getName());
						}
					});
					return;
				}
			}
			// Betrayal over grievances.
			if (grief(s, ally.getId()) >= 25)
			{
				AiClanCore.leaveAlly(clan);
				s.log("вышли из альянса с " + ally.getName() + ": обиды");
				AiClanCore.announce("Клан " + clan.getName() + " разорвал союз с " + ally.getName() + ".");
				AiChronicle.note(lb.getName(), "клан " + clan.getName() + " разорвал союз с " + ally.getName(), 3);
				return;
			}
		}
		// Lured away (user 18.11: "can be poached by an enemy or another clan for tasty bonuses"): a richer clan without an alliance.
		if ((clan.getAllyId() != clan.getId()) && (RND.nextDouble() < 0.15))
		{
			for (Clan other : AiClanCore.clans())
			{
				if ((other == clan) || (other.getAllyId() > 0) || (other.getLevel() < 5) || !AiClan.botLed(other) || clan.isAtWarWith(other.getId()))
				{
					continue;
				}
				final long treasury = AiClanCore.treasury(other);
				if (treasury < 3_000_000)
				{
					continue;
				}
				final int bribe = (int) Math.min(2_000_000, treasury / 4);
				final Clan head = AiClanCore.clan(clan.getAllyId());
				final double loyalty = (lb.getPersona().traits().honor() * 0.5) + ((head == null ? 0 : lb.getPersona().affinity(AiClanCore.leaderName(head))) / 150.0);
				final double lure = (lb.getPersona().traits().greed() * (bribe / 2_000_000.0)) + (power(other) > power(head) ? 0.2 : 0);
				if (lure > loyalty)
				{
					AiClanCore.leaveAlly(clan);
					if (formAlly(other, clan))
					{
						AiClanCore.transfer(other, clan, bribe);
						s.log("перешли в союз к " + other.getName() + " за " + AiClan.fmt(bribe));
						if (head != null)
						{
							final AiClan.State hs = AiClan.state(head.getId());
							grievance(hs, clan.getId(), 20, clan.getName() + " предали союз ради " + other.getName());
							grievance(hs, other.getId(), 10, other.getName() + " переманили союзника");
						}
						AiChronicle.note(lb.getName(), "клан " + clan.getName() + " предал союзника и ушёл к " + other.getName() + " за " + AiClan.fmt(bribe), 4);
					}
					return;
				}
			}
		}
		// The alliance chat now and then.
		if (RND.nextDouble() < 0.12)
		{
			AiClanTalk.ally(s, clan, lb, "Напиши союзникам в чат альянса: общие враги, планы на рейд или осаду, новости клана.", "Союзники, как дела? Если нужна помощь — зовите.");
		}
	}

	/** A live clan leader's alliance invitation (polled by AiClanLife.tick): the bot leader answers by character. */
	static void answerAllyInvite(AiBot bot, Player me, Player inviter)
	{
		final String k = bot.getName().toLowerCase(Locale.ROOT) + "|" + inviter.getName().toLowerCase(Locale.ROOT);
		final Long at = HANDLED.get(k);
		if ((at != null) && ((System.currentTimeMillis() - at) < 20_000))
		{
			return;
		}
		HANDLED.put(k, System.currentTimeMillis());
		final AiPersona.Traits t = bot.getPersona().traits();
		final Clan theirs = inviter.getClan();
		final double will = (bot.getPersona().affinity(inviter.getName()) / 100.0) + (t.sociability() * 0.3) + (t.honor() * 0.2) + ((theirs != null) && (me.getClan() != null) && (commonEnemy(me.getClan(), theirs) != null) ? 0.4 : 0) - (t.greed() * 0.1);
		final boolean yes = will >= 0.45;
		final boolean ok = AiClanCore.answerAllyInvite(me, inviter, yes);
		AiSocial.whisper(me, inviter, ok ? "Союз так союз. Не подведи." : yes ? "Хотел бы, но не выходит." : "Нет, союз нам не нужен.");
		if (ok && (me.getClan() != null))
		{
			final AiClan.State s = AiClan.stateOf(me);
			if (s != null)
			{
				s.log("вступили в альянс с " + theirs.getName() + " (" + inviter.getName() + ")");
			}
		}
	}
}
