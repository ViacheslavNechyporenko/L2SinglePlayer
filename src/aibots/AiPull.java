/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11e (user 18.11 quiz): pulls to the camp while part of a bot-led party sits restoring HP / MP.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.Weapon;
import org.l2jmobius.gameserver.entity.item.type.WeaponType;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * Core 18.11e - pulls to the camp (user 18.11: "part of the party sits for MP / HP, the warriors and mages with plenty of mana stand idle -
 * they could run, gather 1-2 monsters each, bring them a bit closer to the sitters and kill them, the leveling would be faster").
 * <ul>
 * <li><b>When</b>: a party led by a bot (a live player's party keeps "no fights of its own"), a member sits restoring HP / MP within
 * {@value #CAMP_RANGE} of the bot - the camp is where the sitters are.</li>
 * <li><b>Who</b> (quiz: "all fit fighters and mages"): not a healer / buffer, HP above {@value #FIT_HP}, MP above {@value #FIT_MP} - the bot
 * leader too (it does not sit waiting while fit).</li>
 * <li><b>How</b>: a monster within {@value #PULL_RADIUS} of the camp that nobody fights, of a fitting level, not taken by another puller;
 * the bot hits it; on it - a second one near (1-2 by aggression), then leads them to {@value #CAMP_NEAR} of the camp and kills them there,
 * then the next pull while somebody still sits.</li>
 * <li><b>A healer (or the only buffer) sits</b> (quiz: "yes, but 1 monster and carefully"): one monster, none with an aggressive one
 * within {@value #PACK_RANGE}, and no new pull below {@value #STOP_HP} of HP.</li>
 * </ul>
 */
final class AiPull
{
	static final double FIT_HP = 0.7;
	static final double FIT_MP = 0.5;
	static final double STOP_HP = 0.5;
	/** The sitters within this of the bot make the camp. */
	static final int CAMP_RANGE = 1200;
	/** The monsters pulled from at most this far from the camp (a leader farther than 1000 breaks the members' rest, AiGoals). */
	static final int PULL_RADIUS = 800;
	/** The monsters are killed within this of the camp. */
	static final int CAMP_NEAR = 300;
	/** The second monster within this of the puller. */
	static final int SECOND_RANGE = 500;
	/** Careful pulls: no aggressive monster within this of the one pulled. */
	static final int PACK_RANGE = 450;
	private static final long GO_MS = 25_000;
	private static final long BRING_MS = 12_000;
	private static final long KILL_MS = 60_000;

	private enum Phase
	{
		GO,
		BRING,
		KILL
	}

	private static final class State
	{
		Phase phase = Phase.GO;
		final List<Monster> mobs = new ArrayList<>();
		int want;
		boolean careful;
		long since = System.currentTimeMillis();
	}

	private static final Map<String, State> STATES = new ConcurrentHashMap<>();
	/** Monster object id -> the puller's name. */
	private static final Map<Integer, String> CLAIMS = new ConcurrentHashMap<>();

	private AiPull()
	{
	}

	/** @return {@code true} while the bot is in a pull (it has monsters to bring or kill) */
	static boolean active(AiBot bot)
	{
		return STATES.containsKey(bot.getName());
	}

	/** Fit to pull: alive, standing or able to, HP above {@value #FIT_HP}, MP above {@value #FIT_MP}, not a healer / buffer. */
	static boolean fit(Player me)
	{
		return (me != null) && !me.isDead() && !AiGroup.isHealer(me) && !AiGroup.isBuffer(me) && (me.getCurrentHp() > (me.getMaxHp() * FIT_HP)) && (me.getCurrentMp() > (me.getMaxMp() * FIT_MP));
	}

	/** The sitting party members near the bot (a bot-led managed party), or an empty list (Core 07.12b: a mystic sits up to its rest's AiMana.standAt). */
	private static List<Player> sitters(AiBot bot, Player me)
	{
		final List<Player> list = new ArrayList<>();
		if (!me.isInParty() || !bot.getGroup().isManaged() || !AiBotManager.getInstance().isBot(me.getParty().getLeader()))
		{
			return list;
		}
		for (Player m : me.getParty().getMembers())
		{
			if ((m != me) && !m.isDead() && m.isSitting() && !AiHunt.partyRested(m) && (me.calculateDistance3D(m) <= CAMP_RANGE))
			{
				list.add(m);
			}
		}
		return list;
	}

	/** A healer sits, or a buffer while no other buffer of the party stands. */
	private static boolean careful(Player me, List<Player> sitters)
	{
		for (Player s : sitters)
		{
			if (AiGroup.isHealer(s))
			{
				return true;
			}
			if (AiGroup.isBuffer(s))
			{
				boolean other = false;
				for (Player m : me.getParty().getMembers())
				{
					if ((m != s) && !m.isDead() && !m.isSitting() && AiGroup.isBuffer(m))
					{
						other = true;
					}
				}
				if (!other)
				{
					return true;
				}
			}
		}
		return false;
	}

	private static int[] center(List<Player> sitters)
	{
		long x = 0;
		long y = 0;
		long z = 0;
		for (Player s : sitters)
		{
			x += s.getX();
			y += s.getY();
			z += s.getZ();
		}
		final int n = Math.max(1, sitters.size());
		return new int[]
		{
			(int) (x / n),
			(int) (y / n),
			(int) (z / n)
		};
	}

	private static double dist(Creature c, int[] p)
	{
		return Math.hypot(c.getX() - p[0], c.getY() - p[1]);
	}

	/** A monster the bot may pull: alive, no raid, level -10..+3, nobody fights it, not claimed, not in a town. */
	private static boolean pullable(Monster m, Player me)
	{
		return !m.isAlikeDead() && !m.isRaid() && (m.getLevel() <= (me.getLevel() + 3)) && (m.getLevel() >= (me.getLevel() - 10)) && (Math.abs(m.getZ() - me.getZ()) < 400) && !m.isInsideZone(ZoneId.PEACE) && m.isAutoAttackable(me) && (AiBot.victimOf(m) == null) && !CLAIMS.containsKey(m.getObjectId());
	}

	private static boolean packNear(Monster m)
	{
		return World.getVisibleObjectsInRange(m, Monster.class, PACK_RANGE, o -> (o != m) && !o.isAlikeDead() && o.isAggressive()).size() > 0;
	}

	/**
	 * ADR-0101 (owner 23.12: "inside they pull 1-2, they never walk into the crowd of a room"), ADR-1005 (the rules of the textbook):
	 * a bot that chooses for itself in a Seven Signs dungeon - alone, the leader of a party's hunt, a member of a group of the live
	 * walk ({@code AiSignsCrew.careful}) - does not take a monster that brings more with it than the group may take
	 * ({@code AiSignsTactic.crowded}: the pack by the size of the group; who would come - {@link #joiners}), one too strong for it,
	 * or any while the group rests; a monster on the bot or on anybody already is never "a crowd" - it is fought anyway. No monster
	 * fits - the lightest one is let through ({@link #lightest}). AiHunt's target choice (findTarget, autoPlayTarget) asks it.
	 */
	static boolean crewCrowded(AiBot bot, Player me, Monster m)
	{
		final int[] look = crewLook(bot, me, m);
		if (look[0] < 0)
		{
			return look[0] == BARRED;
		}
		// Owner 29.12: no monster fits the pack - the lightest one (AiHunt.findTarget asked lightest) is taken, the bot does not stand idle.
		final long[] light = LIGHT.get(bot.getName());
		if ((light != null) && (light[0] == m.getObjectId()) && (System.currentTimeMillis() < light[1]))
		{
			return false;
		}
		return AiSignsTactic.crowded(look[0], look[1]);
	}

	/** {@link #crewLook}: the rule does not ask about this monster (it is fought anyway) / it is not taken for its level or the group's rest. */
	private static final int FREE = -1;
	private static final int BARRED = -2;
	/** The lightest monster a bot was let to take: {its object id, until when}. */
	private static final Map<String, long[]> LIGHT = new ConcurrentHashMap<>();
	private static final long LIGHT_MS = 20_000;
	/** Owner 29.12: the monsters that could come with the one struck are looked for this far around it. */
	static final int JOIN_LOOK = 1500;

	/**
	 * Owner 29.12 ("alone - one monster at a time and carefully, so that its group and the aggressive ones do not come on the
	 * way or at the hit"): how many free monsters would come with {@code m} when {@code me} strikes it - the monsters of its clan
	 * within the clan's help range of it, and the aggressive ones that see the bot on its straight way to the place it strikes from.
	 * @param reach how far from the monster the bot strikes (0 - hand to hand; the range of a bow or a spell)
	 */
	static int joiners(Creature me, Monster m, int reach)
	{
		final double d = Math.max(1, me.calculateDistance2D(m));
		final double k = d <= reach ? 0 : (d - reach) / d;
		final double sx = me.getX() + ((m.getX() - me.getX()) * k);
		final double sy = me.getY() + ((m.getY() - me.getY()) * k);
		final int help = m.getTemplate().getClanHelpRange();
		int n = 0;
		for (Monster o : World.getVisibleObjectsInRange(m, Monster.class, (int) Math.max(JOIN_LOOK, Math.min(3000, d + 600))))
		{
			if ((o == m) || o.isAlikeDead() || (AiBot.victimOf(o) != null) || (Math.abs(o.getZ() - m.getZ()) > 300))
			{
				continue;
			}
			final boolean clan = o.isInMyClan(m) && (o.calculateDistance2D(m) <= Math.max(help, o.getTemplate().getClanHelpRange()));
			if (clan || (o.isAggressive() && (segment(o.getX(), o.getY(), me.getX(), me.getY(), sx, sy) <= o.getAggroRange())))
			{
				n++;
			}
		}
		return n;
	}

	/** The distance from the point to the segment a - b. */
	static double segment(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double len = (dx * dx) + (dy * dy);
		final double t = len <= 0 ? 0 : Math.max(0, Math.min(1, (((px - ax) * dx) + ((py - ay) * dy)) / len));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/**
	 * The review of 29.12 (second look): this very monster is too strong for the bot and those of its party near it, by the
	 * released textbook - above the group's level by more than its number; for a mage alone - by the mage's own, stricter number.
	 * The same rule as the hunt's ({@link #crewLook}); the room walk asks it for the monster it is about to take.
	 */
	static boolean tooStrong(Player me, Monster m)
	{
		final boolean alone = !me.isInParty();
		int near = 0;
		int levels = 0;
		for (Player p : alone ? List.of(me) : me.getParty().getMembers())
		{
			if (!p.isDead() && ((p == me) || (me.calculateDistance3D(p) <= CREW_NEAR)))
			{
				near++;
				levels += p.getLevel();
			}
		}
		final AiSignsTactic.Solo kind = alone ? AiSignsTactic.soloKind(AiData.roleOfClass(me.getPlayerClass().getId())) : AiSignsTactic.Solo.NO;
		return AiSignsTactic.tooStrong(Math.round(levels / (float) Math.max(1, near)), m.getLevel(), near, kind == AiSignsTactic.Solo.STRONG) || ((kind == AiSignsTactic.Solo.MAGE) && AiSignsTactic.tooStrongForMage(me.getLevel(), m.getLevel()));
	}

	/** Where the bot strikes a monster from: a caster and a bow - from their range, the others hand to hand. */
	static int reach(Player me)
	{
		final AiTactics.Role role = AiTactics.role(me);
		return (role == AiTactics.Role.NUKER) || (role == AiTactics.Role.SUMMONER) || (role == AiTactics.Role.HEALER) || (role == AiTactics.Role.BUFFER) ? 600 : Math.max(0, me.getPhysicalAttackRange() - 40);
	}

	/** Owner 29.12: a destroyer, a warlord or a dwarf with a polearm, dressed by the grade and buffed (AiSignsTactic.poleCrowd). */
	static boolean pole(Player me)
	{
		final Weapon w = me.getActiveWeaponItem();
		final int need = Math.min(2, AiBrain.gradeForLevel(Math.max(1, me.getLevel() - AiCoach.STRONG_GRADE_LAG)));
		return AiSignsTactic.poleCrowd(AiData.roleOfClass(me.getPlayerClass().getId()), (w != null) && (w.getItemType() == WeaponType.POLE), AiSocial.weaponGrade(me), AiSocial.armorGrade(me), need, me.getEffectList().getBuffCount());
	}

	/**
	 * Owner 29.12 ("no clean monster - take the lightest"): AiHunt.findTarget asks it before the rule. No free monster of the list
	 * fits the pack - the one with the fewest that would come with it is let through {@link #crewCrowded} for a while.
	 * @param found the candidates of the search
	 */
	static void lightest(AiBot bot, Player me, List<Monster> found)
	{
		final long now = System.currentTimeMillis();
		final long[] kept = LIGHT.get(bot.getName());
		final List<Monster> free = new ArrayList<>();
		final List<Integer> counts = new ArrayList<>();
		int near = 1;
		// The review of 29.12 (third look): the distances are taken once, then sorted by - a comparator over walking monsters breaks
		// its own contract; and what the rule sees of every monster is kept for crewCrowded right after (one walk over the
		// neighbours a monster, not two).
		final Map<Monster, Double> way = new java.util.HashMap<>();
		for (Monster m : found)
		{
			way.put(m, me.calculateDistance2D(m));
		}
		final List<Monster> byWay = new ArrayList<>(found);
		byWay.sort(java.util.Comparator.comparingDouble(way::get));
		final Map<Integer, int[]> looks = new java.util.HashMap<>();
		LOOKS.set(new Object[]
		{
			bot.getName(),
			looks
		});
		for (Monster m : byWay)
		{
			if (!AiBot.onMe(m, me) && (AiBot.victimOf(m) != null))
			{
				continue; // Somebody else's fight: it is neither a choice nor a reason not to choose.
			}
			final int[] look = crewLook(bot, me, m);
			if (look[0] == FREE)
			{
				LIGHT.remove(bot.getName()); // The rule does not ask here, or a monster is on somebody already: that one is fought.
				return;
			}
			if (look[0] == BARRED)
			{
				continue;
			}
			if ((kept != null) && (kept[0] == m.getObjectId()) && (now < kept[1]))
			{
				return; // The one chosen a moment ago is still there: no new choice every tick.
			}
			near = look[1];
			free.add(m);
			counts.add(look[0]);
		}
		final int at = AiSignsTactic.lightest(counts.stream().mapToInt(Integer::intValue).toArray(), near);
		if (at < 0)
		{
			LIGHT.remove(bot.getName());
			return;
		}
		LIGHT.put(bot.getName(), new long[]
		{
			free.get(at).getObjectId(),
			now + LIGHT_MS
		});
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "SIGNS", "CAREFUL no monster here comes alone - the lightest one is taken: " + free.get(at).getName() + "#" + free.get(at).getObjectId() + ", " + counts.get(at) + " would come with it");
		}
	}

	/**
	 * What the crew's rule sees of the monster.
	 * @return {how many would come with it, the members near}; the first below 0 - {@link #FREE} or {@link #BARRED}
	 */
	private static int[] crewLook(AiBot bot, Player me, Monster m)
	{
		final Object[] kept = LOOKS.get();
		if ((kept == null) || !bot.getName().equals(kept[0]))
		{
			return crewLookNow(bot, me, m);
		}
		@SuppressWarnings("unchecked")
		final Map<Integer, int[]> looks = (Map<Integer, int[]>) kept[1];
		return looks.computeIfAbsent(m.getObjectId(), k -> crewLookNow(bot, me, m));
	}

	/** The looks of one choice of a target ({@link #lightest} opens it, {@link #looked} closes it): {the bot's name, object id - look}. */
	private static final ThreadLocal<Object[]> LOOKS = new ThreadLocal<>();

	/** AiHunt.findTarget, after the rule was asked about every candidate: the looks of this choice are dropped. */
	static void looked()
	{
		LOOKS.remove();
	}

	private static int[] crewLookNow(AiBot bot, Player me, Monster m)
	{
		// ADR-1005 (owner 28.12: "teach the usual bots what the lab learned"): a bot alone under the ground chooses for itself -
		// the rules hold for it too; in a party - for the one that leads the hunt, as before.
		final boolean alone = !me.isInParty();
		if (!AiSignsCrew.careful(alone || bot.getGroup().leadsHunt() || AiSignsWalk.walks(me), bot.getHunt().dungeonUntil() > 0) || AiBot.onMe(m, me) || (AiBot.victimOf(m) != null))
		{
			return new int[]
			{
				FREE,
				1
			};
		}
		int near = 0;
		int levels = 0;
		int fighters = 0;
		int healerMp = -1;
		for (Player p : alone ? List.of(me) : me.getParty().getMembers())
		{
			if (p.isDead() || ((p != me) && (me.calculateDistance3D(p) > CREW_NEAR)))
			{
				continue;
			}
			near++;
			levels += p.getLevel();
			fighters += p.isMageClass() ? 0 : 1;
			if ((p != me) && AiGroup.isHealer(p))
			{
				healerMp = (int) ((p.getCurrentMp() * 100) / Math.max(1, p.getMaxMp()));
			}
		}
		final int level = Math.round(levels / (float) Math.max(1, near));
		final AiSignsTactic.Solo kind = alone ? AiSignsTactic.soloKind(AiData.roleOfClass(me.getPlayerClass().getId())) : AiSignsTactic.Solo.NO;
		// The lab's rules by the released textbook: not above the group's level, no new pull while the puller or the healer is low.
		if (AiSignsTactic.tooStrong(level, m.getLevel(), near, kind == AiSignsTactic.Solo.STRONG) || ((kind == AiSignsTactic.Solo.MAGE) && AiSignsTactic.tooStrongForMage(me.getLevel(), m.getLevel())) || AiSignsTactic.rests((int) me.getCurrentHpPercent(), healerMp, fighters, near))
		{
			return new int[]
			{
				BARRED,
				near
			};
		}
		// Owner 29.12: the crowd is who would really come - the monster's clan and the aggressive ones on the way; a bot alone with a
		// polearm, dressed and buffed, takes the crowd.
		return new int[]
		{
			alone && pole(me) ? FREE : joiners(me, m, reach(me)),
			near
		};
	}

	/** A party member farther than this is not in the fight of the one that pulls (the group's size and level are of those near). */
	static final int CREW_NEAR = 2000;

	/**
	 * The pull tick: called by AiGoals (an ASSIST member) and AiHunt (the bot leader waiting for a member) before they would sit or stand
	 * idle. A pull in progress goes on (bring, kill); a new one starts only while somebody sits and the bot is fit.
	 * @return {@code true} if the bot pulls / fights a pulled monster this tick
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || bot.isEscaping())
		{
			stop(bot);
			return false;
		}
		final List<Player> sitters = sitters(bot, me);
		State st = STATES.get(bot.getName());
		if (st != null)
		{
			st.mobs.removeIf(m -> {
				if (m.isAlikeDead() || !m.isSpawned())
				{
					CLAIMS.remove(m.getObjectId());
					return true;
				}
				return false;
			});
			if (st.mobs.isEmpty())
			{
				stop(bot);
				st = null;
			}
		}
		if (sitters.isEmpty())
		{
			if (st != null)
			{
				stop(bot); // Everyone is up - the party's own fight logic takes the rest.
			}
			return false;
		}
		final int[] camp = center(sitters);
		final long now = System.currentTimeMillis();
		if (st == null)
		{
			// Core 07.12b (user quiz 07.12): was "a monster on it or on any party mate" (Core 04.12b pressed) - the second pull never started
			// while the first monster was on a mate. Now: a monster on it, or one it must fight (AiMana.mustFight: its pet, an unheld mystic,
			// a fighter low and alone).
			if (!fit(me) || bot.isUnderAttack() || bot.getHunt().mustFight(me))
			{
				return false; // Tired, or a monster it must fight first (the party's own fight logic).
			}
			final boolean careful = careful(me, sitters);
			Monster best = null;
			double bestD = Double.MAX_VALUE;
			for (Monster m : World.getVisibleObjectsInRange(me, Monster.class, PULL_RADIUS + CAMP_RANGE, m -> pullable(m, me)))
			{
				final double d = dist(m, camp);
				if ((d <= PULL_RADIUS) && (d < bestD) && (!careful || !packNear(m)))
				{
					best = m;
					bestD = d;
				}
			}
			if (best == null)
			{
				return false;
			}
			st = new State();
			st.careful = careful;
			st.want = careful ? 1 : (Rnd.nextDouble() < (0.3 + (bot.getPersona().traits().aggression() * 0.6)) ? 2 : 1);
			st.mobs.add(best);
			CLAIMS.put(best.getObjectId(), bot.getName());
			STATES.put(bot.getName(), st);
			if (me.isSitting())
			{
				bot.stand();
			}
			bot.event("pull", "пока " + sitters.get(0).getName() + (sitters.size() > 1 ? " и ещё " + (sitters.size() - 1) : "") + " сид" + (sitters.size() > 1 ? "ят" : "ит") + ", тяну к лагерю " + best.getName() + (st.want > 1 ? " (и ещё одного)" : "") + (careful ? " - осторожно, по одному" : ""));
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "PULL", "start: " + best.getName() + " Lv" + best.getLevel() + " " + (int) bestD + " from the camp " + camp[0] + "," + camp[1] + " (" + sitters.size() + " sitting), want " + st.want + (careful ? ", careful (healer/buffer sits)" : ""));
			}
		}
		switch (st.phase)
		{
			case GO:
			{
				final Monster last = st.mobs.get(st.mobs.size() - 1);
				if (AiBot.onMe(last, me))
				{
					final boolean low = me.getCurrentHp() < (me.getMaxHp() * STOP_HP);
					if ((st.mobs.size() < st.want) && !low)
					{
						final Monster second = World.getNearestVisibleObjectInRange(me, Monster.class, SECOND_RANGE, m -> pullable(m, me) && (dist(m, camp) <= (PULL_RADIUS + 300)));
						if (second != null)
						{
							st.mobs.add(second);
							CLAIMS.put(second.getObjectId(), bot.getName());
							st.since = now;
							bot.setHunting(true);
							bot.attack(second);
							return true;
						}
					}
					st.phase = Phase.BRING;
					st.since = now;
				}
				else if ((now - st.since) > GO_MS)
				{
					final boolean any = st.mobs.stream().anyMatch(m -> AiBot.onMe(m, me));
					if (!any)
					{
						stop(bot); // Could not reach it.
						return false;
					}
					st.phase = Phase.BRING;
					st.since = now;
				}
				else
				{
					bot.setHunting(true);
					bot.attack(last);
					return true;
				}
			}
			// fall through: the monsters are on the bot - lead them to the camp
			case BRING:
			{
				if (st.phase == Phase.BRING)
				{
					final boolean there = Math.hypot(me.getX() - camp[0], me.getY() - camp[1]) <= CAMP_NEAR;
					final boolean low = me.getCurrentHp() < (me.getMaxHp() * STOP_HP);
					if (!there && !low && ((now - st.since) < BRING_MS))
					{
						bot.setHunting(false);
						if (bot.go(camp[0], camp[1], camp[2], CAMP_NEAR - 80, "ведёт мобов к отдыхающим") != AiMove.Result.BLOCKED)
						{
							return true;
						}
					}
					st.phase = Phase.KILL;
					st.since = now;
				}
			}
			// fall through
			case KILL:
			{
				if ((now - st.since) > KILL_MS)
				{
					stop(bot);
					return false;
				}
				Monster target = null;
				double best = Double.MAX_VALUE;
				for (Monster m : st.mobs)
				{
					final double d = me.calculateDistance3D(m);
					if (d < best)
					{
						best = d;
						target = m;
					}
				}
				if (target == null)
				{
					stop(bot);
					return false;
				}
				bot.setHunting(true);
				bot.attack(target);
				return true;
			}
		}
		return false;
	}

	/** Ends the bot's pull: its monsters are free for others again. */
	static void stop(AiBot bot)
	{
		final State st = STATES.remove(bot.getName());
		if (st != null)
		{
			for (Monster m : st.mobs)
			{
				CLAIMS.remove(m.getObjectId(), bot.getName());
			}
		}
	}

	/** For the panel / STATE line: "" or what the pull is doing. */
	static String text(AiBot bot)
	{
		final State st = STATES.get(bot.getName());
		return st == null ? "" : "тянет мобов к отдыхающим (" + st.phase + ", " + st.mobs.size() + (st.careful ? ", осторожно" : "") + ")";
	}
}
