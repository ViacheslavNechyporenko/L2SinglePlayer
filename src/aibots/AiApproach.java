package org.l2jmobius.gameserver.aibots;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * ADR-0123 (user 25.12: "the first line as before, but once they answer each other - let them come up to 300, so that one sees who talks
 * to whom"; after the first run: "300 is much, make it 100"): a bot walks up to the one it is about to answer; the bot it answers waits for it. Logic only: getters of Player, the walk is
 * {@link AiBot#go}. In memory; a walk takes at most {@value #LIMIT_MS} ms.
 * <p>
 * {@link #tick} (every 3 s) lets the walk have the body only when nothing more important took the tick (a fight, an escape, a clan duty, a
 * duel, a deal); {@link #pump} walks. Monsters on the bot are finished first.
 */
final class AiApproach
{
	static final long LIMIT_MS = 30_000;
	/** The tick lends the body for this long (a tick is 3 s). */
	static final long GRANT_MS = 4500;

	private static final Map<String, Walk> WALKS = new ConcurrentHashMap<>();
	/** Who is waited for: the bot that stands -> until when. */
	private static final Map<String, Wait> WAITS = new ConcurrentHashMap<>();

	private static final class Walk
	{
		final String to;
		final int range;
		final boolean hold;
		final Consumer<Boolean> then;
		final long until = System.currentTimeMillis() + LIMIT_MS;
		volatile long granted;
		volatile boolean hunted;

		Walk(String to, int range, boolean hold, Consumer<Boolean> then)
		{
			this.to = to;
			this.range = range;
			this.hold = hold;
			this.then = then;
		}
	}

	private static final class Wait
	{
		volatile long until;
		volatile boolean hunted;
	}

	enum Step
	{
		THERE,
		GIVE_UP,
		PAUSE,
		WALK
	}

	private AiApproach()
	{
	}

	/** Pure (harness): what the walk does now. */
	static Step step(double distance, int range, boolean late, boolean granted)
	{
		return distance <= range ? Step.THERE : late ? Step.GIVE_UP : granted ? Step.WALK : Step.PAUSE;
	}

	private static String key(String name)
	{
		return name.toLowerCase(java.util.Locale.ROOT);
	}

	/**
	 * The bot comes up to {@code to} and then answers.
	 * @param range how near (game units)
	 * @param hold the other one, if a bot, stands and waits
	 * @param then called once: {@code true} - it is near, {@code false} - it could not come (busy, too far, no way, took too long)
	 */
	static void start(AiBot bot, Player to, int range, boolean hold, Consumer<Boolean> then)
	{
		final Player me = bot.getPlayer();
		if ((me == null) || (to == null))
		{
			then.accept(false);
			return;
		}
		if (me.calculateDistance3D(to) <= range)
		{
			then.accept(true);
			return;
		}
		if (!able(bot, me) || (WALKS.putIfAbsent(key(bot.getName()), new Walk(to.getName(), range, hold, then)) != null))
		{
			then.accept(false);
			return;
		}
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CHAT", "APPROACH to " + to.getName() + " to answer: " + (int) me.calculateDistance3D(to) + " away, up to " + range);
		}
	}

	/** Free to leave its place for a few seconds. */
	private static boolean able(AiBot bot, Player p)
	{
		return bot.isSpawned() && !p.isDead() && !p.isTeleporting() && !p.isInDuel() && !p.isInOlympiadMode() && !AiSocial.isSelling(p) && !bot.isEscaping() && !bot.getCombat().isGroupBusy() && !bot.getCombat().isFighting() && !bot.getCombat().isFleeing() && !AiCompanion.serving(bot) && !AiCraftLab.isLab(bot.getName()) && !AiQuestLab.is(bot.getName());
	}

	/** AiBot.tick, after everything more important. @return {@code true} while the bot walks up to / waits for someone */
	static boolean tick(AiBot bot, Player p)
	{
		final String k = key(bot.getName());
		final long now = System.currentTimeMillis();
		final Walk w = WALKS.get(k);
		if (w != null)
		{
			if (!able(bot, p) || bot.isUnderAttack())
			{
				w.granted = 0;
				resume(bot, w.hunted);
				w.hunted = false;
				return false; // The monsters on it first (the hunt goes on); the pump gives up in time.
			}
			if (p.isAutoPlaying())
			{
				w.hunted = true;
				bot.setHunting(false);
			}
			w.granted = now;
			return true;
		}
		final Wait h = WAITS.get(k);
		if (h == null)
		{
			return false;
		}
		if ((now > h.until) || !able(bot, p) || bot.isUnderAttack())
		{
			WAITS.remove(k, h);
			resume(bot, h.hunted);
			return false;
		}
		if (p.isAutoPlaying())
		{
			h.hunted = true;
			bot.setHunting(false);
		}
		bot.halt();
		return true;
	}

	/** AiBot.pump. @return {@code true} while it walks */
	static boolean pump(AiBot bot, Player p)
	{
		final String k = key(bot.getName());
		final Walk w = WALKS.get(k);
		if (w == null)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final Player to = World.getPlayer(w.to);
		final boolean gone = (to == null) || to.isDead() || (p.calculateDistance3D(to) > (AiBotManager.HEAR_RANGE * 2));
		Step s = step(to == null ? Double.MAX_VALUE : p.calculateDistance3D(to), w.range, gone || (now > w.until), (now - w.granted) < GRANT_MS);
		if (s == Step.WALK)
		{
			if (w.hold && AiBotManager.getInstance().isBot(to))
			{
				WAITS.computeIfAbsent(key(w.to), x -> new Wait()).until = now + GRANT_MS;
			}
			final AiMove.Result r = bot.go(to.getX(), to.getY(), to.getZ(), w.range - 30, "подходит к " + w.to + " поговорить");
			s = r == AiMove.Result.ARRIVED ? Step.THERE : r == AiMove.Result.BLOCKED ? Step.GIVE_UP : Step.WALK; // Arrived by the ground: on a slope the 3D distance may stay a little over.
		}
		if ((s != Step.THERE) && (s != Step.GIVE_UP))
		{
			return s == Step.WALK;
		}
		if (WALKS.remove(k, w))
		{
			if (w.granted > 0)
			{
				bot.halt();
			}
			resume(bot, w.hunted);
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "CHAT", "APPROACH to " + w.to + (s == Step.THERE ? ": there" : ": gave up") + (to == null ? "" : ", " + (int) p.calculateDistance3D(to) + " away"));
			}
			w.then.accept(s == Step.THERE);
		}
		return false;
	}

	private static void resume(AiBot bot, boolean hunted)
	{
		if (hunted && (bot.getGoals().getMode() == AiGoals.Mode.HUNT))
		{
			bot.setHunting(true);
		}
	}
}
