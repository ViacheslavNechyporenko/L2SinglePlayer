/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0091 (run 21.12: 89 of 701 bots stood in places no walk leads out of and planned that walk every 3 s - a third of the server's
 * CPU): the way out of a closed place - an Oracle's hall (the Festival of Darkness) and a Seven Signs dungeon. A body file: the core's NPC
 * and bypass handler are called here.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.FestivalGuide;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;

/**
 * Out of a closed place. {@link #leaveFor} stands in the one door of the walk (AiMove.go): a new road out of a dungeon needs no rule of its
 * own. {@link #oracleTick} runs with every brain tick (AiSignsDungeon.riftTick). Harness tools\closed_place_test.
 */
final class AiClosedPlace
{
	private static final int TALK_DISTANCE = 180;

	private AiClosedPlace()
	{
	}

	private static boolean dbg(AiBot bot)
	{
		return AiDebugLog.on(bot.getName());
	}

	private static void dbg(AiBot bot, String message)
	{
		AiDebugLog.log(bot.getName(), "SIGNS", message);
	}

	/** The halls of the Oracles (the Festival of Darkness), where OracleTeleport puts a player: Dawn, Dusk {x, y, z}. */
	private static final int[][] ORACLES =
	{
		{
			-80157,
			111344,
			-4901
		},
		{
			-81261,
			86531,
			-5157
		}
	};
	/** A hall with its five arenas lies within this of the spot (the farthest Festival Guide is 5 123 from it), in height within 400. */
	static final int ORACLE_REACH = 7500;
	static final int ORACLE_HEIGHT = 400;
	/** A Festival Guide is looked for this far, talked to from {@value #TALK_DISTANCE}; two tries this far apart (ms). */
	private static final long ORACLE_GAP_MS = 5000;
	/** This many failed tries in a row: /unstuck to the hall's spot, then the nearest guide again. */
	private static final int ORACLE_FAILS = 4;

	/** A bot on its way out of an Oracle's hall (memory only). */
	private static final class OracleStay
	{
		long since;
		long nextAt;
		int fails;
	}

	private static final Map<String, OracleStay> ORACLE_STAYS = new ConcurrentHashMap<>();

	/** Pure: the point lies in the hall of an Oracle. */
	static boolean inOracleHall(int x, int y, int z)
	{
		for (int[] o : ORACLES)
		{
			if ((Math.abs(z - o[2]) <= ORACLE_HEIGHT) && (Math.hypot(x - o[0], y - o[1]) <= ORACLE_REACH))
			{
				return true;
			}
		}
		return false;
	}

	/** Pure: the Seven Signs dungeon the point lies in, {@code null} - none. */
	static AiSignsRules.Dungeon insideOf(int x, int y, int z)
	{
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			if ((z >= (d.z() - AiSignsRules.DUNGEON_BELOW)) && (z <= (d.z() + AiSignsRules.DUNGEON_ABOVE)) && (Math.hypot(x - d.x(), y - d.y()) <= AiSignsRules.DUNGEON_RADIUS))
			{
				return d;
			}
		}
		return null;
	}

	/**
	 * ADR-0091 (run 21.12: 45 of 701 bots stood in the dungeons after a restart - the outing is kept in memory only - and planned the walk to
	 * a hunting zone outside every 3 s; no walk leads out of a dungeon): pure - the goal lies outside the dungeon the bot is in.
	 * @return the dungeon to leave first, {@code null} - the goal may be walked to
	 */
	static AiSignsRules.Dungeon closedOff(int x, int y, int z, int goalX, int goalY, int goalZ)
	{
		final AiSignsRules.Dungeon d = insideOf(x, y, z);
		return (d == null) || (insideOf(goalX, goalY, goalZ) == d) ? null : d;
	}

	/** ADR-0120: pure - the bot stands on a floor of the Ivory Tower without a walk out, the goal is elsewhere (a planned journey uses its lift). */
	static boolean offFloor(int x, int y, int z, int goalX, int goalY, int goalZ)
	{
		final int floor = AiRoutes.closedFloor(x, y, z);
		return (floor != 0) && (floor != AiRoutes.closedFloor(goalX, goalY, goalZ));
	}

	/**
	 * ADR-0120 (run 25.12: Faldor stood 41 minutes, Loranne 14 on the two decks by the water of Heine): a swimming bot steps up on such a
	 * deck, no step leads down again (a flood fill of the geodata 23_24: 1 460 and 1 457 cells, closed). {x from, x to, y from, y to, z from,
	 * z to}; the water under a deck (z -3786) is not in the box.
	 */
	private static final int[][] DECKS =
	{
		{
			113800,
			114280,
			222456,
			223400,
			-3650,
			-3520
		},
		{
			113272,
			114216,
			216984,
			217464,
			-3650,
			-3520
		}
	};

	/** Pure: the closed deck the point lies on, -1 - none. */
	static int deckOf(int x, int y, int z)
	{
		for (int i = 0; i < DECKS.length; i++)
		{
			final int[] d = DECKS[i];
			if ((x >= d[0]) && (x <= d[1]) && (y >= d[2]) && (y <= d[3]) && (z >= d[4]) && (z <= d[5]))
			{
				return i;
			}
		}
		return -1;
	}

	/** Pure: the bot stands on a closed deck, the goal is elsewhere. */
	static boolean offDeck(int x, int y, int z, int goalX, int goalY, int goalZ)
	{
		final int deck = deckOf(x, y, z);
		return (deck >= 0) && (deck != deckOf(goalX, goalY, goalZ));
	}

	/**
	 * AiMove.go: the goal is outside the dungeon the bot is in - a Scroll of Escape, else /unstuck, as an outing ends; the caller plans its
	 * way again from town.
	 * @return {@code true} - the bot leaves (nothing to walk now)
	 */
	static boolean leaveFor(AiBot bot, Player me, int goalX, int goalY, int goalZ, String why)
	{
		final AiSignsRules.Dungeon d = closedOff(me.getX(), me.getY(), me.getZ(), goalX, goalY, goalZ);
		final boolean deck = offDeck(me.getX(), me.getY(), me.getZ(), goalX, goalY, goalZ);
		if ((d == null) && !deck && !offFloor(me.getX(), me.getY(), me.getZ(), goalX, goalY, goalZ))
		{
			return false;
		}
		final String place = d != null ? d.name() : deck ? "a closed deck near Heine" : "a closed floor of the Ivory Tower";
		if (!bot.isEscaping() && !me.isTeleporting())
		{
			if (dbg(bot))
			{
				dbg(bot, "LEAVES " + place + " at " + AiBot.pos(me) + ": no walk leads out to " + goalX + "," + goalY + "," + goalZ + " (" + why + ")");
			}
			bot.escapeTrap("inside " + place + ", the goal is outside: " + why);
		}
		return true;
	}

	/**
	 * ADR-0091 (run 21.12: "the Festival of Darkness is over, Scroll of Escape used: -81261,86531 -> -80141,86559" - an escape from an
	 * Oracle's hall lands in the same hall; 44 bots stood there and searched a walk out for ever, more after every festival): a bot in the
	 * hall without a festival team goes to the nearest Festival Guide and presses his "leave" ({@code Script OracleTeleport Return}) - back
	 * to the town of the priest it came from. Every brain tick ({@code AiSignsDungeon.riftTick}).
	 * @return {@code true} - it walks out: nothing else this tick
	 */
	static boolean oracleTick(AiBot bot, Player me)
	{
		final String key = bot.getName().toLowerCase();
		if (!inOracleHall(me.getX(), me.getY(), me.getZ()))
		{
			final OracleStay gone = ORACLE_STAYS.isEmpty() ? null : ORACLE_STAYS.remove(key);
			if ((gone != null) && dbg(bot))
			{
				dbg(bot, "ORACLE left after " + ((System.currentTimeMillis() - gone.since) / 1000) + " s, now at " + AiBot.pos(me));
			}
			return false;
		}
		if (AiFestival.busy(bot) || AiCompanion.serving(bot) || me.isDead())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final OracleStay st = ORACLE_STAYS.computeIfAbsent(key, k -> new OracleStay());
		if (st.since == 0)
		{
			st.since = now;
			bot.setHunting(false);
			if (dbg(bot))
			{
				dbg(bot, "ORACLE: no festival team at " + AiBot.pos(me) + " - to the Festival Guide, out");
			}
		}
		if (me.isTeleporting() || bot.isEscaping())
		{
			return true;
		}
		if (me.isSitting())
		{
			me.standUp();
			return true;
		}
		final Npc guide = AiSocial.findNpc(me, ORACLE_REACH, n -> n instanceof FestivalGuide);
		if (guide == null)
		{
			oracleFail(bot, st, now, "no Festival Guide near");
			return true;
		}
		if (me.calculateDistance3D(guide) > TALK_DISTANCE)
		{
			if (bot.getMove().goNpc(guide, TALK_DISTANCE - 60, "идёт к гиду фестиваля - выйти из Оракула") == AiMove.Result.BLOCKED)
			{
				oracleFail(bot, st, now, "cannot walk up to the guide at " + AiBot.pos(guide));
			}
			return true;
		}
		if (now < st.nextAt)
		{
			return true;
		}
		st.nextAt = now + ORACLE_GAP_MS;
		me.stopMove(null);
		AiAct.click(bot, guide);
		final IBypassHandler h = BypassHandler.getInstance().getHandler("Script OracleTeleport Return");
		if (h != null)
		{
			h.onCommand("Script OracleTeleport Return", me, guide);
		}
		AiAct.closeDialog(bot);
		bot.finishTeleportIfNeeded();
		if (!me.isTeleporting() && inOracleHall(me.getX(), me.getY(), me.getZ()))
		{
			oracleFail(bot, st, now, "the guide did not take me out");
		}
		return true;
	}

	/** One failure on the way out of an Oracle; {@value #ORACLE_FAILS} in a row - /unstuck (it lands at the hall's spot), then again. */
	private static void oracleFail(AiBot bot, OracleStay st, long now, String why)
	{
		st.nextAt = now + ORACLE_GAP_MS;
		if (dbg(bot))
		{
			dbg(bot, "ORACLE fail " + (st.fails + 1) + "/" + ORACLE_FAILS + ": " + why);
		}
		if (++st.fails >= ORACLE_FAILS)
		{
			st.fails = 0;
			bot.unstuck("no way to the Festival Guide in the Oracle: " + why);
		}
	}
}
