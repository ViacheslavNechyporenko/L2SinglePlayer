/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, owner quiz): the body of the player's companion - the character is created / spawned as a usual bot, its level follows
 * its owner's (never down, every due profession at once and free), and it uses the NPC buffer (Scheme Buffer) when one stands near.
 * Body file (CLAUDE.md 2.3): only this file of the companion calls the core; the decisions (when, to whom, why) are the logic's.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;

/**
 * What the companion's body can do:
 * <ul>
 * <li>{@link #ensure} - the bot of the name: the running one, or spawned now (created as a new bot character when the name is free);
 * a name of somebody else's character is never taken over;</li>
 * <li>{@link #levelTo} - the level raised to the owner's, the professions free (no adena; the things of her grade - the kit file,
 * ADR-0089);</li>
 * <li>{@link #buffer} / {@link #buffTick} - "walk to the NPC buffer, open its window, press Auto Buff", one step per tick, like a player.</li>
 * </ul>
 */
final class AiCompanionBody
{
	private static final Logger LOGGER = Logger.getLogger(AiCompanionBody.class.getName());

	/** The Scheme Buffer "Thiago": dist/game/data/stats/npcs/custom/SchemeBuffer.xml (npc id="50008" type="SchemeBuffer"). */
	static final int BUFFER_NPC = 50008;
	/** How far the NPC buffer is searched from the bot (game units). */
	static final int BUFFER_RANGE = 1500;
	/** Closer than this (game units, 3D) the bot clicks the NPC buffer; farther it walks (Npc.INTERACTION_DISTANCE is 250). */
	static final int BUFFER_TALK = 150;
	/** The walk stops this close to the NPC buffer (game units). */
	private static final int BUFFER_ARRIVE = 100;
	/** The button of the window data/html/mods/SchemeBuffer/50008.htm ("bypass npc_%objectId%_autobuff;me"). */
	private static final String AUTO_BUFF = "Auto Buff";
	/** One whole visit to the NPC buffer takes at most this long (ms). */
	static final long BUFF_RUN_MS = 60_000L;
	/** At most this many professions are given in one {@link #levelTo} (base -> 1st -> 2nd -> 3rd). */
	private static final int PROFESSION_ROUNDS = 3;

	private AiCompanionBody()
	{
	}

	// ---------------------------------------------------------------- the character

	/**
	 * The bot of that name: the running one, or spawned now. A free name - a new bot character of {@code baseClassId} and the sex
	 * {@code female}, growing into {@code callingClassId}, put at {@code home}. A bot character of that name in the database - spawned
	 * where it stood. null - the name belongs to somebody else's character (WARNING in the log).
	 */
	static AiBot ensure(String name, boolean female, int baseClassId, int callingClassId, Location home)
	{
		final AiBotManager manager = AiBotManager.getInstance();
		AiCompanion.park(); // ADR-0089: free of an older world - from now on she waits on the square between two services.
		final AiBot running = manager.getBot(name);
		if ((running != null) && running.isSpawned())
		{
			return running;
		}
		// A live player of that name in the world: not a bot character - never taken over (AiBot.spawn refuses it too).
		final Player present = World.getPlayer(name);
		if ((present != null) && ((present.getAccountName() == null) || !present.getAccountName().startsWith(AiBot.ACCOUNT_PREFIX)))
		{
			LOGGER.warning("AiCompanionBody: the name " + name + " belongs to the character of account '" + present.getAccountName() + "', not to a bot - the companion is not spawned.");
			return null;
		}
		if (CharInfoTable.getInstance().getIdByName(name) <= 0)
		{
			AiNames.reserve(name, female); // AiBot.createCharacter takes the sex from AiNames.sexOf.
		}
		// AiBotManager.spawnBot -> AiBot.spawn refuses a character whose account is not a bot's (it reads the account from the database).
		final String result = manager.spawnBot(name, baseClassId, home, callingClassId);
		final AiBot bot = manager.getBot(name);
		if ((bot == null) || !bot.isSpawned())
		{
			LOGGER.warning("AiCompanionBody: " + name + " is not spawned (somebody else's character, or the spawn failed): " + result);
			return null;
		}
		return bot;
	}

	// ---------------------------------------------------------------- the rebirth (ADR-0090)

	/** One rebirth at a time. */
	private static final java.util.concurrent.atomic.AtomicBoolean REBIRTH = new java.util.concurrent.atomic.AtomicBoolean();

	/**
	 * ADR-0090 (owner report and quiz 20.12, round 2: "she fits a player only once"): {@value AiCompanion#NAME} on service is born again
	 * as the 2nd profession {@code calling} - the character goes as at a wipe (bag, warehouse, lots, clan membership) and is made anew at
	 * level 1 on the same spot; her name, memory file and service stay, the next round gives the owner's level, the professions and the
	 * kit. Done on a pool thread (the caller is her own tick or the chat). Beside the wipe this is the only way her character is deleted.
	 * @param fitOwner the owner she is fitted to from now on
	 * @return {@code null} = begun; else why not now (Russian, for her line)
	 */
	static String reborn(AiBot bot, int calling, String fitOwner, String why)
	{
		final Player me = bot == null ? null : bot.getPlayer();
		final int base = AiCareer.baseOf(calling);
		if (!AiCompanion.gifted(bot) || (me == null) || (base < 0) || (AiCareer.ROLE_BY_CLASS.get(calling) == null))
		{
			return "этого класса я не знаю";
		}
		if (me.isDead())
		{
			return "я мертва";
		}
		if (me.isInCombat() || me.isInOlympiadMode() || me.isSubClassActive() || AiSocial.handsLocked(me))
		{
			return "я в бою";
		}
		if ((me.getClan() != null) && (me.getClan().getLeaderId() == me.getObjectId()))
		{
			return "я глава клана";
		}
		if (!REBIRTH.compareAndSet(false, true))
		{
			return null; // Already on its way.
		}
		final String name = bot.getName();
		final Location where = new Location(me.getX(), me.getY(), me.getZ());
		org.l2jmobius.commons.threads.ThreadPool.execute(() ->
		{
			try
			{
				rebirth(name, base, calling, where, fitOwner, why);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiCompanionBody: the rebirth of " + name + " failed", e);
			}
			finally
			{
				REBIRTH.set(false);
			}
		});
		return null;
	}

	/** The rebirth itself, under the manager's lock (as a wipe and deleteBot): out of the clan, the kit forgotten, the character deleted and created. */
	private static void rebirth(String name, int base, int calling, Location where, String fitOwner, String why)
	{
		final AiBotManager manager = AiBotManager.getInstance();
		synchronized (manager)
		{
			final AiBot old = manager.getBot(name);
			final Player p = old == null ? null : old.getPlayer();
			if ((old == null) || !AiCompanion.gifted(old))
			{
				return; // Released or wiped meanwhile.
			}
			final String before = p == null ? "?" : "Lv " + p.getLevel() + " " + p.getPlayerClass();
			final int objectId = p != null ? p.getObjectId() : CharInfoTable.getInstance().getIdByName(name);
			if ((p != null) && (p.getClan() != null))
			{
				AiClanCore.remove(p.getClan(), name, false);
			}
			AiCompanionFit.leaving(old, fitOwner); // Whom she is fitted to; the kit of the character before is forgotten - the next round dresses the new one.
			manager.despawnBot(name);
			if (objectId > 0)
			{
				final Player still = World.getPlayer(objectId);
				if (still != null)
				{
					org.l2jmobius.gameserver.network.Disconnection.of(still).storeAndDelete();
				}
				org.l2jmobius.gameserver.network.GameClient.deleteCharByObjId(objectId);
				AiBazaar.forget(java.util.Set.of(objectId), java.util.List.of(name));
			}
			AiNames.reserve(name, true);
			final String result = manager.spawnBot(name, base, where, calling);
			final AiBot now = manager.getBot(name);
			if ((now == null) || !now.isSpawned())
			{
				LOGGER.warning("AiCompanionBody: " + name + " was not born again (" + why + "): " + result);
				return;
			}
			AiCompanionFit.born(now);
			LOGGER.info("AiCompanionBody: " + name + " born again (" + why + "): " + before + " -> " + now.describe() + ", calling " + AiCareer.rosterName(calling) + ".");
			if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, "LEVEL", "companion reborn (" + why + "): " + before + " -> level 1 " + PlayerClass.getPlayerClass(base) + ", calling " + AiCareer.rosterName(calling));
			}
		}
	}

	// ---------------------------------------------------------------- the level

	/**
	 * Raises the bot to the level (never lowers), every due profession at once and free. Nothing while the bot is dead, in combat, on a
	 * subclass or in the Olympiad. No item and no adena is given here (the kit of the grade is the service's).
	 * @param me the bot's own player
	 * @param target the level wanted (capped at the server's maximum player level)
	 * @return true if the level or the class changed
	 */
	static boolean levelTo(AiBot bot, Player me, int target)
	{
		if (!AiCompanion.gifted(bot))
		{
			return false; // The owner quiz exception is Claude's on service only (ADR-0037: not another companion): never a free level for another bot.
		}
		if ((bot == null) || (me == null) || (me != bot.getPlayer()) || me.isDead() || me.isInCombat() || me.isSubClassActive() || me.isInOlympiadMode())
		{
			return false;
		}
		// The core's cap (PlayerStat#addLevel / #setLevel): the max player level is ExperienceData#getMaxLevel() - 1.
		final int goal = Math.min(target, ExperienceData.getInstance().getMaxLevel() - 1);
		final int levelBefore = me.getLevel();
		final PlayerClass classBefore = me.getPlayerClass();
		if ((goal <= levelBefore) && !professionDue(me))
		{
			return false; // Nothing to do (the call of every round): no object, no log.
		}
		final AiReflex reflex = new AiReflex(bot); // Stateless for grantProfession: only the bot and its player.
		try
		{
			for (int round = 0; round < PROFESSION_ROUNDS; round++)
			{
				final PlayerClass current = me.getPlayerClass();
				final int due = AiBrain.professionLevel(current.level());
				final boolean next = !current.getNextClasses().isEmpty() && (due <= Math.max(goal, me.getLevel()));
				if (!next)
				{
					break;
				}
				raise(me, due); // Up to the profession's level first (nothing when it is above it already).
				if ((me.getLevel() < due) || !reflex.grantProfession())
				{
					break;
				}
			}
			raise(me, goal);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiCompanionBody: level up failed for " + bot.getName(), e);
		}
		final boolean changed = (me.getLevel() != levelBefore) || (me.getPlayerClass() != classBefore);
		if (!changed)
		{
			return false;
		}
		me.rewardSkills();
		me.giveAvailableSkills(false, true, true);
		AiReflex.refreshAutoSkills(me);
		AiReflex.refreshAutoBuffs(me);
		bot.equipBestNow();
		me.storeMe();
		me.broadcastUserInfo();
		LOGGER.info("AiCompanionBody: " + bot.getName() + " Lv " + levelBefore + " " + classBefore + " -> Lv " + me.getLevel() + " " + me.getPlayerClass() + " (wanted " + target + ").");
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "LEVEL", "companion level: Lv " + levelBefore + " " + classBefore + " -> Lv " + me.getLevel() + " " + me.getPlayerClass() + " (wanted " + target + ", cap " + goal + ")");
		}
		return true;
	}

	/** A profession is due: the level of the next one reached and there is a next class. */
	private static boolean professionDue(Player me)
	{
		final PlayerClass current = me.getPlayerClass();
		return !current.getNextClasses().isEmpty() && (me.getLevel() >= AiBrain.professionLevel(current.level()));
	}

	/** The exp of {@code level} added (never down). @return true if the level went up */
	private static boolean raise(Player me, int level)
	{
		final int before = me.getLevel();
		if (level <= before)
		{
			return false;
		}
		final long need = ExperienceData.getInstance().getExpForLevel(level) - me.getExp();
		if (need <= 0)
		{
			return false;
		}
		me.addExpAndSp(need, 0);
		return me.getLevel() > before;
	}

	// ---------------------------------------------------------------- the NPC buffer

	/** What one tick of the visit to the NPC buffer did. */
	enum BuffStep
	{
		/** Walking to the NPC buffer. */
		WALK,
		/** Clicked it, its window has not come yet. */
		WAIT,
		/** Auto Buff pressed. */
		DONE,
		/** No NPC buffer near, no way to it, no window, the button refused, or the visit took too long. */
		FAILED
	}

	/** One visit to the NPC buffer: when it began, when the NPC was clicked, how many clicks. */
	static final class BuffRun
	{
		long started;
		long clickedAt;
		int clicks;
	}

	/** The NPC buffer (id 50008) within reach of the bot, or null. */
	static Npc buffer(Player me)
	{
		return me == null ? null : AiSocial.findNpc(me, BUFFER_RANGE, n -> (n.getId() == BUFFER_NPC) && !n.isAlikeDead());
	}

	/**
	 * One step of "walk to the NPC buffer, open its window, press Auto Buff". The window comes back through the hook H5 from another
	 * thread - the button is pressed on a later tick, never in the tick of the click ({@link AiSigns#windowStep}: wait up to
	 * {@value AiSigns#WINDOW_WAIT_MS} ms, one more click, then give up).
	 * @param me the bot's own player
	 */
	static BuffStep buffTick(AiBot bot, Player me, BuffRun run)
	{
		if ((bot == null) || (me == null) || (run == null) || me.isDead())
		{
			return BuffStep.FAILED;
		}
		final long now = System.currentTimeMillis();
		if (run.started == 0)
		{
			run.started = now;
		}
		if ((now - run.started) > BUFF_RUN_MS)
		{
			AiAct.closeDialog(bot);
			dbg(bot, "the visit to the NPC buffer took over " + (BUFF_RUN_MS / 1000) + " s - given up");
			return BuffStep.FAILED;
		}
		final Npc npc = buffer(me);
		if (npc == null)
		{
			dbg(bot, "no NPC buffer " + BUFFER_NPC + " within " + BUFFER_RANGE + " of " + AiBot.pos(me));
			return BuffStep.FAILED;
		}
		if (me.calculateDistance3D(npc) > BUFFER_TALK)
		{
			if (bot.getMove().goAct(npc.getX(), npc.getY(), npc.getZ(), BUFFER_ARRIVE, "идёт к баферу " + npc.getName()) == AiMove.Result.BLOCKED)
			{
				dbg(bot, "no way to the NPC buffer " + npc.getName() + " at " + npc.getX() + "," + npc.getY() + "," + npc.getZ());
				return BuffStep.FAILED;
			}
			return BuffStep.WALK;
		}
		final AiAct.Dialog dialog = run.clickedAt > 0 ? AiAct.dialogSince(bot, run.clickedAt) : null;
		final boolean windowHere = (dialog != null) && (dialog.npcObjectId() == npc.getObjectId());
		switch (AiSigns.windowStep(now, run.clickedAt, run.clicks, windowHere))
		{
			case CLICK:
			{
				AiAct.closeDialog(bot); // An old window is not the answer to this click.
				run.clickedAt = System.currentTimeMillis(); // Before the click: the window may come in the same millisecond.
				run.clicks++;
				final String why = AiAct.click(bot, npc);
				if (why != null)
				{
					dbg(bot, "click on the NPC buffer refused: " + why);
					return BuffStep.FAILED;
				}
				dbg(bot, "clicked the NPC buffer " + npc.getName() + " (click " + run.clicks + "), waiting for the window");
				return BuffStep.WAIT;
			}
			case WAIT:
			{
				return BuffStep.WAIT;
			}
			case ACT:
			{
				final String out = AiAct.choose(bot, AUTO_BUFF);
				AiAct.closeDialog(bot);
				// AiAct.choose: "выбрал «...»" when the button was pressed, "не выбрал ..." / "не в игре" when not.
				final boolean pressed = (out != null) && out.startsWith("выбрал");
				dbg(bot, "NPC buffer " + npc.getName() + ": " + AUTO_BUFF + (pressed ? " pressed" : " NOT pressed") + " - " + out);
				return pressed ? BuffStep.DONE : BuffStep.FAILED;
			}
			default: // FAIL
			{
				dbg(bot, "the NPC buffer " + npc.getName() + " did not answer (" + run.clicks + " clicks, no window)");
				return BuffStep.FAILED;
			}
		}
	}

	private static void dbg(AiBot bot, String message)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "NPC", message);
		}
	}
}
