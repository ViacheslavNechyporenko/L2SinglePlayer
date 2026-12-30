/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (clans): a clan duty of one bot - go to a person (a war enemy, an offender, the victim of pressure, a clanmate who
 * called for help) anywhere in the world and fight him there. Shared by AiClanRecruit (pressure, revenge, help) and AiClanWar
 * (hunters). Only getters of the core; the road by AiJourney, the fight by AiCombat.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * One running duty per bot ({@link #of}). The bot travels (walk, gatekeepers, SoE - the journey planner) to where the target is now,
 * and within {@value #FIGHT_RANGE} attacks it (AiCombat.engage; a live target in a town is waited for outside). The duty ends when
 * the target dies, logs out, hides in a town for long, or the time is up; {@link Kind#PRESSURE} also says its demand first.
 */
final class AiClanDuty
{
	enum Kind
	{
		/** A war enemy hunted by a squad (AiClanWar). */
		HUNT,
		/** The offender of a clanmate (AiClanRecruit). */
		REVENGE,
		/** A clanmate attacked far away asked for help. */
		HELP,
		/** A cruel clan presses someone to leave his clan / join theirs. */
		PRESSURE
	}

	static final int FIGHT_RANGE = 1200;
	private static final int ARRIVE = 600;

	/** A duty: who, whom, why; {@code demand} - the words before a PRESSURE fight. */
	static final class Duty
	{
		final Kind kind;
		final String target;
		final String why;
		final long until;
		final int clanId;
		String demand = "";
		boolean said;
		long lastLook;

		Duty(Kind kind, String target, String why, long until, int clanId)
		{
			this.kind = kind;
			this.target = target;
			this.why = why;
			this.until = until;
			this.clanId = clanId;
		}
	}

	private static final Map<String, Duty> DUTIES = new ConcurrentHashMap<>();

	private AiClanDuty()
	{
	}

	static Duty of(AiBot bot)
	{
		return DUTIES.get(bot.getName().toLowerCase());
	}

	static boolean busy(AiBot bot)
	{
		return of(bot) != null;
	}

	/** Gives the bot a duty (an older one of lower weight is replaced). @return {@code true} if taken */
	static boolean give(AiBot bot, Duty duty)
	{
		final Player p = bot.getPlayer();
		if ((p == null) || p.isDead() || p.isInOlympiadMode() || p.isOnEvent() || AiSiege.busy(bot) || AiRaid.busy(bot) || AiCraftLab.isLab(bot.getName()) || AiCompanion.serving(bot) || !AiClanCore.may(p, AiClanCore.ClanPart.DUTY))
		{
			// ADR-0058 (owner quiz 13.12): an academy pupil takes no clan duty (pressure, revenge, help call, war hunt) - he gets help, gives none.
			return false; // Core 26.11c (user quiz 26.11): a craft lab bot flies to no help call and no revenge - it fights back where it stands. Companion (09.12, owner quiz): on service she takes no clan duty.
		}
		final Duty old = of(bot);
		if ((old != null) && (old.kind.ordinal() <= duty.kind.ordinal()) && (old.until > System.currentTimeMillis()))
		{
			return false;
		}
		DUTIES.put(bot.getName().toLowerCase(), duty);
		bot.setHunting(false);
		bot.event("clan", duty.why);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "DUTY " + duty.kind + " -> " + duty.target + ": " + duty.why);
		}
		return true;
	}

	static void end(AiBot bot, String result)
	{
		final Duty d = DUTIES.remove(bot.getName().toLowerCase());
		if ((d != null) && AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "DUTY " + d.kind + " -> " + d.target + " ENDED: " + result);
		}
	}

	/** The duty drives the bot this tick. @return {@code true} while it does */
	static boolean tick(AiBot bot, Player me)
	{
		final Duty d = of(bot);
		if (d == null)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		if (now > d.until)
		{
			end(bot, "время вышло");
			return false;
		}
		if (bot.getCombat().isFighting())
		{
			return false; // AiCombat drives the fight itself.
		}
		final Player t = World.getPlayer(d.target);
		if ((t == null) || !t.isOnline())
		{
			end(bot, "цель не в игре");
			return false;
		}
		if (t.isDead())
		{
			end(bot, "цель мертва");
			return false;
		}
		if (AiConflict.yields(bot, t))
		{
			end(bot, "уступил этой стороне - первым не трогает"); // Core 30.11 (user quiz 30.11): gave way to that side meanwhile.
			return false;
		}
		final String siege = AiSiege.outsider(me, t);
		if (siege != null)
		{
			end(bot, "цель на осаде: " + siege); // Core 27.11d (user quiz 27.11): the clans not in a siege keep out of it.
			return false;
		}
		final double dist = me.calculateDistance3D(t);
		if (dist <= FIGHT_RANGE)
		{
			if (t.isInsideZone(ZoneId.PEACE) || me.isInsideZone(ZoneId.PEACE))
			{
				if (d.lastLook == 0)
				{
					d.lastLook = now;
				}
				if ((now - d.lastLook) > 600_000)
				{
					end(bot, "цель прячется в городе");
					return false;
				}
				bot.go(t.getX(), t.getY(), t.getZ(), ARRIVE, "ждёт " + t.getName() + " у города");
				return true;
			}
			if (bot.getCombat().leftWhite(t))
			{
				// Core 03.12 (user quiz 03.12 "white"): he did not answer the first hit and has no flag - a kill would give karma.
				end(bot, "цель не ответила на удар и без флага - дальше бить нельзя, будет карма");
				return false;
			}
			if ((d.kind == Kind.PRESSURE) && !d.said && !d.demand.isEmpty())
			{
				d.said = true;
				AiSocial.sayNear(me, t.getName() + ", " + d.demand);
				AiClanRecruit.pressed(bot, t, d);
			}
			bot.getCombat().engage(t, d.why);
			return true;
		}
		final int r = travel(bot, me, t.getX(), t.getY(), t.getZ(), ARRIVE, t.getName());
		if (r < 0)
		{
			end(bot, "не добраться до " + t.getName());
			return false;
		}
		return true;
	}

	/** ADR-0089: a walk chosen for a point is kept this long before the way is planned anew (ms). */
	static final long WALK_HOLD_MS = 90_000L;
	/** ADR-0089: a walk that brought the bot this much closer in its hold is kept on without a new plan (game units). */
	static final int WALK_GAIN = 1500;

	/** ADR-0089: the walk a bot keeps to: the point, when it was chosen, how far the point was then. */
	record Walk(int x, int y, int z, long at, double from)
	{
	}

	private static final Map<String, Walk> WALKS = new ConcurrentHashMap<>();

	/** ADR-0089: what to do with a walk kept from an earlier tick. */
	enum Keep
	{
		/** No walk to this point is kept (or it stopped bringing the bot closer): plan the way. */
		PLAN,
		/** Keep walking, no new plan. */
		WALK,
		/** The hold is over but the walk works: keep walking, the hold starts anew. */
		RENEW
	}

	/**
	 * ADR-0089 (pure; 20.12 log: the caller of a raid stood in Gludin for 20 minutes - the plan for the same point flipped every 15 s
	 * between "walk" and "to the gatekeeper for a free round trip", each undoing the other): a walk once chosen for a point is kept
	 * {@value #WALK_HOLD_MS} ms, and on while every hold brings the bot {@value #WALK_GAIN}+ closer.
	 * @param dist the straight distance to the point now
	 */
	static Keep keep(Walk w, int x, int y, int z, double dist, long now)
	{
		if ((w == null) || (w.x() != x) || (w.y() != y) || (w.z() != z))
		{
			return Keep.PLAN;
		}
		if ((now - w.at()) < WALK_HOLD_MS)
		{
			return Keep.WALK;
		}
		// A hold that ended long ago is another journey's (the same rally a day later): no renewal from it.
		return ((now - w.at()) < (2 * WALK_HOLD_MS)) && ((w.from() - dist) >= WALK_GAIN) ? Keep.RENEW : Keep.PLAN;
	}

	/**
	 * Any distance to a point (walk, gatekeepers, SoE - AiJourney, like AiErrand.journeyTo).
	 * @return 1 arrived, 0 on the way, -1 no way
	 */
	static int travel(AiBot bot, Player me, int x, int y, int z, int arrive, String what)
	{
		final String k = bot.getName().toLowerCase();
		final double dist = me.calculateDistance2D(new org.l2jmobius.gameserver.entity.Location(x, y, z));
		if (dist <= arrive)
		{
			WALKS.remove(k);
			bot.getMove().settle(me, arrive); // Owner 28.12: it stops here - the order given before led every member on to the one point.
			return 1;
		}
		final long now = System.currentTimeMillis();
		final Keep keep = keep(WALKS.get(k), x, y, z, dist, now);
		if (keep != Keep.PLAN)
		{
			if (keep == Keep.RENEW)
			{
				WALKS.put(k, new Walk(x, y, z, now, dist));
			}
			final AiMove.Result r = bot.go(x, y, z, arrive, "идёт к " + what);
			if (r == AiMove.Result.BLOCKED)
			{
				WALKS.remove(k); // The walk does not work: the next tick plans the way anew.
				return 0;
			}
			return r == AiMove.Result.ARRIVED ? 1 : 0;
		}
		final AiRoutes.Field field = AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel(), bot.getName());
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(me.getAdena() - 20_000), bot.escapeArrival()), x, y, z);
		if (!plan.exists())
		{
			WALKS.remove(k);
			return -1;
		}
		if (plan.walkOnly())
		{
			WALKS.put(k, new Walk(x, y, z, now, dist));
			final AiMove.Result r = bot.go(x, y, z, arrive, "идёт к " + what);
			if (r == AiMove.Result.BLOCKED)
			{
				WALKS.remove(k);
			}
			return r == AiMove.Result.ARRIVED ? 1 : (r == AiMove.Result.BLOCKED) && !bot.getMove().anotherWay(x, y) ? -1 : 0; // User quiz 25.12: deadly monsters on this way - another one next tick.
		}
		WALKS.remove(k);
		return (AiJourney.advance(bot, me, plan, "к " + what) == AiJourney.Step.FAILED) && !bot.getMove().anotherWay(x, y) ? -1 : 0;
	}
}
