package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Companions (ADR-0037, section 3): the run of every companion (memory only - the call, the buffer trip, the jump limiter, the owner's
 * absence, the clocks of the tick, the hunt ordered by the owner), the tick of the service and the mode of powers (memory only: off after
 * every start of the server). Logic only: getters of Player, the module methods. Only {@link AiCompanion} calls this class.
 */
final class AiCompanionService
{
	private static final Logger LOGGER = Logger.getLogger(AiCompanionService.class.getName());

	private static final String[] GRADES = { "No", "D", "C", "B", "A", "S" };

	/** The run of one companion. */
	static final class Run
	{
		volatile AiCompanionCall call;
		volatile AiCompanionBody.BuffRun buffRun;
		volatile boolean buffAsked;
		final AiCompanionCall.Jumps jumps = new AiCompanionCall.Jumps();
		final AiCompanionCall.Absence absence = new AiCompanionCall.Absence();
		final AiCompanionCall.Follow follow = new AiCompanionCall.Follow(); // Owner 10.12: her place of the fan behind the owner.
		volatile boolean homePending;
		volatile long roundAt;
		volatile long lastBuff;
		volatile long lastGearAsk;
		/** HUNT_HERE of the owner: the hunt is not turned into the rest of the service until the next order or the release. */
		volatile boolean huntOrder;
		/** ADR-0037: a dangerous power waits for the "yes" of {@link #powerAsked}. */
		final AiPowers.Pending powerYes = new AiPowers.Pending();
		volatile String powerAsked;
		/** ADR-0037: "позвать старшую?" - the owner's line kept for the strong cloud model. */
		final Offer strong = new Offer();
		/** The plan of the strong cloud model runs: it goes off when the plan is over. */
		volatile boolean strongPlan;
	}

	/** How long the offer of the strong cloud model waits for the owner's "yes", ms. */
	static final long STRONG_WAIT_MS = 60_000L;

	/** What an owner's line answered: a waiting power or the offer of the strong model. */
	enum Answer
	{
		NONE,
		POWER_YES,
		POWER_NO,
		STRONG_YES,
		STRONG_NO
	}

	/** The answer, the power that waited ({@code POWER_*}), the owner's kept line ({@code STRONG_*}). */
	record Reply(Answer answer, AiPowers.Call call, String line)
	{
		static final Reply NOTHING = new Reply(Answer.NONE, null, null);
	}

	/** The offer of the strong cloud model: the owner's line kept {@value #STRONG_WAIT_MS} ms for his "yes"; on its own clock. */
	static final class Offer
	{
		private String _line;
		private String _by;
		private long _at;

		synchronized void make(String line, String by, long now)
		{
			_line = line;
			_by = by;
			_at = now;
		}

		synchronized boolean waiting(long now)
		{
			return (_line != null) && ((now - _at) <= STRONG_WAIT_MS);
		}

		synchronized void clear()
		{
			_line = null;
		}

		/** The owner's line: yes / no end the offer (the kept line comes back), too late drops it, anything else keeps it. */
		synchronized Reply hear(String speaker, String text, long now)
		{
			if ((_line == null) || (speaker == null) || !speaker.equalsIgnoreCase(_by))
			{
				return Reply.NOTHING;
			}
			final String line = _line;
			if ((now - _at) > STRONG_WAIT_MS)
			{
				_line = null;
				return Reply.NOTHING;
			}
			if (AiPowers.isNo(text))
			{
				_line = null;
				return new Reply(Answer.STRONG_NO, null, line);
			}
			if (AiPowers.isYes(text))
			{
				_line = null;
				return new Reply(Answer.STRONG_YES, null, line);
			}
			return Reply.NOTHING;
		}
	}

	/** The cloud gave nothing this many times in a row, by bot (ADR-0037: twice - the strong model is offered). */
	private static final Map<String, Integer> CLOUD_MISSES = new ConcurrentHashMap<>();

	private static final Map<String, Run> RUNS = new ConcurrentHashMap<>();
	private static volatile boolean _powers;
	private static final List<Runnable> POWERS_OFF = new CopyOnWriteArrayList<>();

	private AiCompanionService()
	{
	}

	private static String key(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	static Run run(AiBot bot)
	{
		return RUNS.computeIfAbsent(key(bot.getName()), k -> new Run());
	}

	/** Harness: the run of every companion and the mode of powers forgotten (as after a restart; the listeners stay). */
	static void forget()
	{
		RUNS.clear();
		CLOUD_MISSES.clear();
		_powers = false;
	}

	// ---------------------------------------------------------------- the mode of powers (memory only)

	static boolean powers()
	{
		return _powers;
	}

	static void setPowers(boolean on, String by)
	{
		_powers = on;
		LOGGER.info("AiCompanion: the mode of powers " + (on ? "ON" : "OFF") + " (" + by + ")");
		if (on)
		{
			return;
		}
		for (Runnable r : POWERS_OFF)
		{
			try
			{
				r.run();
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "AiCompanion: a listener of the powers going off failed", e);
			}
		}
	}

	static void onPowersOff(Runnable r)
	{
		if (r != null)
		{
			POWERS_OFF.add(r);
		}
	}

	// ---------------------------------------------------------------- owner, release, orders

	/** The owner taken (the serve phrase, a call, a leader): out of a party somebody else leads. @return {@code false} = no room for one more */
	static boolean takeOwner(AiBot bot, Player me, String name)
	{
		if (AiCompanionState.take(bot.getName(), name, n -> AiBotManager.getInstance().getBot(n) != null) == AiCompanionState.Take.FULL)
		{
			AiCompanion.dbg(bot, "not taken by " + name + ": " + AiCompanion.MAX_OTHERS + " companions besides " + AiCompanion.NAME + " serve already");
			return false;
		}
		run(bot).absence.called();
		final Player leader = me.isInParty() ? me.getParty().getLeader() : null;
		if ((leader != null) && !name.equalsIgnoreCase(leader.getName()))
		{
			AiCompanion.dbg(bot, "the owner " + name + " - leaves the party of " + leader.getName());
			bot.leaveParty();
		}
		return true;
	}

	/** Released: the record changed / deleted, the run dropped, back to the own business of an ordinary bot. */
	static void free(AiBot bot)
	{
		AiCompanionState.release(bot.getName());
		final boolean claude = AiCompanion.is(bot.getName());
		final Run run = claude ? run(bot) : RUNS.remove(key(bot.getName()));
		if (run != null)
		{
			cancel(run);
			run.huntOrder = false;
			run.homePending = false;
			run.absence.called(); // Her run stays (the jump limiter of the next service): the next absence goes home again.
			run.powerYes.clear();
			run.strong.clear();
			run.strongPlan = false;
		}
		bot.pace(true); // Owner 10.12: an ordinary bot runs (she may have walked after a walking owner).
		bot.getGoals().setMode(AiGoals.Mode.HUNT, null);
	}

	/** A new order or plan: the call / buffer trip dropped, the hunt ordered before ends. */
	static void onCommand(AiBot bot)
	{
		final Run run = bot == null ? null : RUNS.get(key(bot.getName()));
		if (run != null)
		{
			cancel(run);
			run.huntOrder = false;
		}
	}

	/** HUNT_HERE of the owner on service: the hunt stays the hunt (no waiting spot) until the next order. */
	static void huntHere(AiBot bot)
	{
		run(bot).huntOrder = true;
		AiCompanion.setWait(bot, false, 0, 0, 0);
		AiCompanion.dbg(bot, "hunt here by the owner's order - until the next order");
	}

	static boolean huntOrder(AiBot bot)
	{
		final Run run = bot == null ? null : RUNS.get(key(bot.getName()));
		return (run != null) && run.huntOrder;
	}

	// ---------------------------------------------------------------- ADR-0037: a power in the plan, "yes" / "no", the strong cloud model

	/**
	 * The POWER step (AiGoals): the right again ({@link AiCompanion#powersFor}), the check again ({@link AiPowers#recheck}); a dangerous
	 * call waits for the owner's "yes" (asked by a whisper, the step ends without a report); else it runs ({@link AiPowersBody#run}).
	 * @return the outcome for the report; completed with {@code null} - nothing to report
	 */
	static CompletableFuture<String> powerStep(AiBot bot, AiGoals.Step step)
	{
		final CompletableFuture<String> out = new CompletableFuture<>();
		final Player me = bot == null ? null : bot.getPlayer();
		final Player owner = (bot == null) || (step == null) ? null : bot.findPlayer(step.player());
		if ((me == null) || (owner == null) || !AiCompanion.powersFor(bot, owner.getName()))
		{
			out.complete(AiCompanionWords.OUTCOME_NO_RIGHT);
			return out;
		}
		final AiPowers.Checked checked = AiPowers.recheck(step.target(), AiPowersBody.facts(bot, owner, packedPart(step.target(), 0), packedPart(step.target(), 2)));
		if (!checked.ok())
		{
			out.complete("не вышло: " + checked.error());
			return out;
		}
		final AiPowers.Call call = checked.call();
		if (AiPowers.needsYes(call))
		{
			final Run run = run(bot);
			run.powerYes.ask(call, System.currentTimeMillis());
			run.powerAsked = owner.getName();
			AiSocial.whisper(me, owner, String.format(AiCompanionWords.SAY_POWER_SURE, AiCompanionState.capital(call.shown())));
			bot.event("power", bot.getPersona().g("спросил ", "спросила ") + owner.getName() + ": " + call.shown() + " - точно?");
			AiCompanion.dbg(bot, "POWER waits for yes: " + call.shown());
			out.complete(null);
			return out;
		}
		execute(bot, owner, call, say -> out.complete(say));
		return out;
	}

	/** The power runs; a success - the witnesses around ({@link AiWitness#onPower}); the outcome to {@code done}. */
	private static void execute(AiBot bot, Player owner, AiPowers.Call call, java.util.function.Consumer<String> done)
	{
		AiCompanion.dbg(bot, "POWER runs: " + call.shown());
		AiPowersBody.run(bot, owner, call, result ->
		{
			if (result.ok())
			{
				AiWitness.onPower(bot, owner, call.shown());
			}
			done.accept(result.say());
		});
	}

	/** Part {@code i} of an {@link AiPowers#pack} string (0 - the verb, 2 - who), or "". */
	static String packedPart(String packed, int i)
	{
		final String[] parts = (packed == null ? "" : packed).split(AiGoals.ARG_SEP, -1);
		return i < parts.length ? parts[i] : "";
	}

	/**
	 * What the owner's line answers (pure, on the caller's clock): the waiting power first ("да" / "нет"; too late - dropped), then the
	 * offer of the strong model. Anything else - {@link Answer#NONE}, the line goes on.
	 */
	static Reply reply(AiPowers.Pending power, String powerAsked, Offer strong, String speaker, String text, long now)
	{
		if ((speaker != null) && speaker.equalsIgnoreCase(powerAsked))
		{
			final AiPowers.Heard heard = power.hear(text, now);
			if (heard.answer() == AiPowers.Answer.YES)
			{
				return new Reply(Answer.POWER_YES, heard.call(), null);
			}
			if (heard.answer() == AiPowers.Answer.NO)
			{
				return new Reply(Answer.POWER_NO, heard.call(), null);
			}
		}
		return strong.hear(speaker, text, now);
	}

	/** AiCompanion.onOrder, first: "да" / "нет" to a waiting power or to the offer of the strong model. @return {@code true} = answered */
	static boolean answer(AiBot bot, Player me, Player speaker, String text)
	{
		final Run run = RUNS.get(key(bot.getName()));
		if (run == null)
		{
			return false;
		}
		final Reply r = reply(run.powerYes, run.powerAsked, run.strong, speaker.getName(), text, System.currentTimeMillis());
		switch (r.answer())
		{
			case POWER_YES:
			{
				powerYes(bot, me, speaker, r.call());
				return true;
			}
			case POWER_NO:
			{
				AiPowers.journal(speaker.getName(), bot.getName(), r.call().shown(), "NO - the owner said no");
				AiSocial.whisper(me, speaker, AiCompanionWords.SAY_AS_YOU_SAY);
				return true;
			}
			case STRONG_YES:
			{
				strongYes(bot, me, speaker, r.line());
				return true;
			}
			case STRONG_NO:
			{
				AiSocial.whisper(me, speaker, AiCompanionWords.SAY_AS_YOU_SAY);
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/** "Да" to a dangerous power: the right and the check again, over the one shown in the question; the outcome by a whisper. */
	private static void powerYes(AiBot bot, Player me, Player owner, AiPowers.Call call)
	{
		if (!AiCompanion.powersFor(bot, owner.getName()))
		{
			AiPowers.journal(owner.getName(), bot.getName(), call.shown(), "REFUSED - no right at the yes");
			AiSocial.whisper(me, owner, AiCompanionWords.SAY_POWERS_ASLEEP);
			return;
		}
		final String packed = AiPowers.pack(call);
		final AiPowers.Checked checked = AiPowers.recheck(packed, AiPowersBody.facts(bot, owner, call.power().verb(), packedPart(packed, 2)));
		if (!checked.ok())
		{
			AiSocial.whisper(me, owner, String.format(AiCompanionWords.SAY_POWER_CANNOT, checked.error()));
			return;
		}
		execute(bot, owner, checked.call(), say -> AiSocial.whisper(me, owner, AiCompanionState.capital(say)));
	}

	/** "Да" to "позвать старшую?": the strong model on, the kept line again as the owner's whisper to this bot. */
	private static void strongYes(AiBot bot, Player me, Player owner, String line)
	{
		final String why = strongBlock(bot, owner.getName());
		if (why != null)
		{
			AiSocial.whisper(me, owner, String.format(AiCompanionWords.SAY_STRONG_NONE, why));
			return;
		}
		AiCloud.setStrong(bot.getName(), true);
		AiSocial.whisper(me, owner, AiCompanionWords.SAY_STRONG_CALL);
		AiCompanion.dbg(bot, "strong model called by " + owner.getName() + " - the line again: " + line);
		AiBotManager.getInstance().heard(owner, ChatType.WHISPER, me, line);
	}

	/** «позови старшую» / «подумай получше» (on), «хватит старшей» (off) of the owner. @return the answer */
	static String strongWords(AiBot bot, String owner, boolean on)
	{
		final Run run = run(bot);
		run.strong.clear();
		if (!on)
		{
			run.strongPlan = false;
			AiCloud.setStrong(bot.getName(), false);
			return bot.getPersona().g(AiCompanionWords.SAY_STRONG_OFF_M, AiCompanionWords.SAY_STRONG_OFF_F);
		}
		final String why = strongBlock(bot, owner);
		if (why != null)
		{
			return String.format(AiCompanionWords.SAY_STRONG_NONE, why);
		}
		AiCloud.setStrong(bot.getName(), true);
		return AiCompanionWords.SAY_STRONG_CALL;
	}

	/** Why the strong model cannot answer this owner now, or {@code null}. */
	private static String strongBlock(AiBot bot, String owner)
	{
		if (!AiCompanion.cloudFor(bot.getName(), owner))
		{
			return AiCompanionWords.WHY_NO_CLOUD;
		}
		final String block = AiCloud.block();
		return block != null ? block : AiCloud.strongReady() ? null : AiCompanionWords.WHY_NO_STRONG;
	}

	/** The quick cloud model did not cope (AiLlm): the line kept, the question instead of the answer; {@code null} - no offer now. */
	static String offerStrong(AiBot bot, String speaker, String text)
	{
		if ((bot == null) || (speaker == null) || !AiCompanion.cloudFor(bot.getName(), speaker) || AiCloud.isStrong(bot.getName()) || !AiCloud.strongReady())
		{
			return null;
		}
		run(bot).strong.make(text, speaker, System.currentTimeMillis());
		CLOUD_MISSES.remove(key(bot.getName()));
		AiCompanion.dbg(bot, "the quick cloud model did not cope - offers the strong one to " + speaker);
		return bot.getPersona().g(AiCompanionWords.SAY_STRONG_ASK_M, AiCompanionWords.SAY_STRONG_ASK_F);
	}

	/** A talk on the cloud is over: on the strong model a plan keeps it until the plan ends, an answer without a plan ends it. */
	static void strongTurnOver(AiBot bot, boolean plan)
	{
		if ((bot == null) || !AiCloud.isStrong(bot.getName()))
		{
			return;
		}
		if (plan)
		{
			run(bot).strongPlan = true;
			return;
		}
		AiCloud.setStrong(bot.getName(), false);
	}

	/** AiGoals: the plan is over - a plan of the strong model ends it. */
	static void planOver(AiBot bot)
	{
		final Run run = bot == null ? null : RUNS.get(key(bot.getName()));
		if ((run != null) && run.strongPlan)
		{
			run.strongPlan = false;
			AiCloud.setStrong(bot.getName(), false);
		}
	}

	/** @return how many times in a row the cloud gave this bot nothing (0 after an answer) */
	static int cloudAnswered(String botName, boolean answered)
	{
		if (botName == null)
		{
			return 0;
		}
		if (answered)
		{
			CLOUD_MISSES.remove(key(botName));
			return 0;
		}
		return CLOUD_MISSES.merge(key(botName), 1, Integer::sum);
	}

	/** ADR-0038: the owner's answer is awaited - "да / нет" of a dangerous power, of "позвать старшую?", «кого именно» (no banter meanwhile). */
	static boolean asking(AiBot bot, long now)
	{
		final Run run = bot == null ? null : RUNS.get(key(bot.getName()));
		return ((run != null) && (run.powerYes.waiting(now) || run.strong.waiting(now))) || AiCompanionOrders.asking(bot, now);
	}

	// ---------------------------------------------------------------- the tick

	/** AiBot.tick after the fight / flight blocks, on service only. @return {@code true} = this tick was the companion's, no {@code _goals.tick()} */
	static boolean tick(AiBot bot, Player me)
	{
		if (!AiCompanion.serving(bot) || (me == null))
		{
			return false;
		}
		final Run run = run(bot);
		final boolean claude = AiCompanion.is(bot.getName());
		final long now = System.currentTimeMillis();
		final AiGoals goals = bot.getGoals();
		final String owner = AiCompanion.owner(bot);
		final Player boss = owner == null ? null : bot.findPlayer(owner);
		if (!claude && (boss == null))
		{
			// An ordinary bot serves only while its owner is in the game: he left - free again (ADR-0037, 11.3).
			AiCompanion.dbg(bot, "RELEASED: the owner " + owner + " is not in the game - an ordinary bot now");
			free(bot);
			return false;
		}
		// a, b. The owner left the game: home to the square of Giran (once per absence); back - one whisper after a while, she stays.
		final AiCompanionCall.Absence.Act absence = claude ? run.absence.step(owner != null, boss != null, now) : AiCompanionCall.Absence.Act.NONE;
		if (absence == AiCompanionCall.Absence.Act.HOME)
		{
			cancel(run);
			if (goHome(bot, me, owner, "the owner " + owner + " left the game"))
			{
				run.absence.homed();
				run.homePending = false;
			}
		}
		else if (run.homePending && ((owner == null) || (boss != null)))
		{
			run.homePending = !goHome(bot, me, owner, "served from afar");
		}
		if (absence == AiCompanionCall.Absence.Act.GREET)
		{
			AiSocial.whisper(me, boss, Math.hypot(me.getX() - AiTrip.SQUARE_X, me.getY() - AiTrip.SQUARE_Y) <= AiCompanion.HOME_NEAR ? AiCompanionWords.SAY_BACK_ON_SQUARE : AiCompanionWords.SAY_BACK_WAITING);
		}
		// c. Every round: the owner's level (hers only - AiCompanionBody.levelTo checks it), the gear she lacks; whether to see the buffer.
		boolean buffRound = false;
		if ((now - run.roundAt) >= AiCompanion.ROUND_MS)
		{
			run.roundAt = now;
			buffRound = true;
			if (boss != null)
			{
				// Never down, every due profession at once and free; refused (a fight) - the next round tries again.
				AiCompanionBody.levelTo(bot, me, Math.max(boss.getLevel(), me.getLevel()));
				// i. Ask the owner for the gear of the grade (never given: he trades it or not).
				final boolean near = me.calculateDistance3D(boss) <= AiCompanion.GEAR_OWNER_NEAR;
				final int lag = (run.call == null) && (run.buffRun == null) && near ? AiHunt.gearLag(me) : 0;
				if (AiCompanionState.gearAskDue(now, run.lastGearAsk, lag, near, me.isInCombat()))
				{
					run.lastGearAsk = now;
					AiSocial.whisper(me, boss, String.format(AiCompanionWords.SAY_GEAR_ASK, GRADES[Math.min(GRADES.length - 1, Math.max(0, AiBrain.gradeForLevel(me.getLevel())))]));
				}
			}
		}
		// d. The waiting flag follows the mode.
		AiCompanionState.Entry s = AiCompanionState.entry(bot.getName());
		final AiGoals.Mode mode = goals.getMode();
		if (((mode == AiGoals.Mode.STAY) || (mode == AiGoals.Mode.SIT)) && !s.waiting())
		{
			AiCompanion.setWait(bot, true, me.getX(), me.getY(), me.getZ());
		}
		else if (((mode == AiGoals.Mode.ASSIST) || (mode == AiGoals.Mode.FOLLOW)) && (owner != null) && owner.equalsIgnoreCase(goals.getModePlayer()) && s.waiting())
		{
			AiCompanion.setWait(bot, false, 0, 0, 0);
		}
		else if ((mode == AiGoals.Mode.HUNT) && !run.huntOrder && !goals.hasStep() && (run.call == null) && (run.buffRun == null))
		{
			// Serving, she has no business of her own: the hunt of an ordinary bot becomes the rest of the service (not the hunt the owner ordered).
			final AiGoals.Mode rest = AiCompanion.restMode(bot);
			goals.setMode(rest, (rest == AiGoals.Mode.ASSIST) || (boss != null) ? owner : null);
			AiCompanion.dbg(bot, "HUNT on service -> " + rest);
		}
		s = AiCompanionState.entry(bot.getName());
		if (s == null)
		{
			return false; // Released by another thread meanwhile.
		}
		// d2. ADR-0038: carried next to the owner by somebody else (a GM, a power) - she stays with him, not back to the waiting spot.
		if (AiCompanionCall.stayWithOwner(run.jumps, bot, me, boss, s.waiting(), s.waiting() && (run.call == null) && (run.buffRun == null) && !goals.hasStep() && ((mode == AiGoals.Mode.STAY) || (mode == AiGoals.Mode.SIT)), now))
		{
			cancel(run);
			return true;
		}
		// e. Coming to the call.
		final AiCompanionCall call = run.call;
		if (call != null)
		{
			final AiCompanionCall.Phase phase = call.tick(bot, me);
			if (((phase == AiCompanionCall.Phase.DONE) || (phase == AiCompanionCall.Phase.FAILED)) && (run.call == call))
			{
				run.call = null;
				if (phase == AiCompanionCall.Phase.FAILED)
				{
					// ADR-0038: she says why; only she has a home (back to the square of Giran), an ordinary companion waits where it stands, the place not kept.
					AiSocial.whisper(me, boss, AiCompanionWords.failLine(claude, call.failLine(), call.cannotCome()));
					run.homePending = run.jumps.failed(claude) && !goHome(bot, me, owner, "the call failed");
				}
			}
			return true;
		}
		// f. The buffer trip.
		final AiCompanionBody.BuffRun buffRun = run.buffRun;
		if (buffRun != null)
		{
			final AiCompanionBody.BuffStep step = AiCompanionBody.buffTick(bot, me, buffRun);
			if (((step == AiCompanionBody.BuffStep.DONE) || (step == AiCompanionBody.BuffStep.FAILED)) && (run.buffRun == buffRun))
			{
				AiCompanion.dbg(bot, "buffer trip " + step + (run.buffAsked ? " (asked by the owner)" : " (by itself)"));
				if ((step == AiCompanionBody.BuffStep.FAILED) && run.buffAsked && (boss != null))
				{
					AiSocial.whisper(me, boss, AiCompanionWords.SAY_BUFF_FAILED);
				}
				run.buffRun = null;
				run.buffAsked = false;
				run.lastBuff = now;
				final AiGoals.Mode rest = AiCompanion.restMode(bot);
				if (!run.huntOrder && (goals.getMode() != rest))
				{
					goals.setMode(rest, (rest == AiGoals.Mode.ASSIST) || (boss != null) ? owner : null);
				}
			}
			return true;
		}
		final boolean idleWait = s.waiting() && !goals.hasStep();
		// g. Waiting, but carried away from the spot: back to the spot (ADR-0038: after a failed call without a home the spot moves to her).
		if (idleWait && (Math.hypot(me.getX() - s.waitX(), me.getY() - s.waitY()) > AiCompanion.HOME_NEAR) && !AiCompanionCall.keepsNoPlace(run.jumps, bot, me))
		{
			startCall(bot, null, s.waitX(), s.waitY(), s.waitZ(), false);
			return true;
		}
		// h. The auto buff at the buffer close by.
		if (buffRound && !me.isInCombat() && !goals.hasStep() && ((now - run.lastBuff) >= AiCompanion.BUFF_EVERY_MS))
		{
			final boolean follows = (mode == AiGoals.Mode.ASSIST) || (mode == AiGoals.Mode.FOLLOW);
			final Npc buffer = AiCompanionBody.buffer(me);
			if ((buffer != null) && (follows ? (boss != null) && (me.calculateDistance3D(boss) <= AiCompanion.BUFF_OWNER_NEAR) : me.calculateDistance3D(buffer) <= AiCompanion.BUFF_WAIT_NEAR))
			{
				startBuff(bot, false);
				return true;
			}
		}
		// Waiting with nothing to do: she stands (the STAY of an ordinary bot would end in 3 minutes).
		return idleWait && ((mode == AiGoals.Mode.STAY) || (mode == AiGoals.Mode.SIT));
	}

	/** To the square of Giran and wait there for the owner ({@value AiCompanion#NAME} only). @return {@code false} = could not jump now, try again */
	static boolean goHome(AiBot bot, Player me, String owner, String why)
	{
		final boolean home = AiCompanionCall.home(bot, me, owner, why, run(bot).jumps);
		run(bot).huntOrder &= !home; // Home: the ordered hunt is over.
		return home;
	}

	/** AiGoals.leaderTick after the leader is looked up (may be null). @return {@code true} = handled here */
	static boolean leaderTick(AiBot bot, Player me, Player leader)
	{
		if (!AiCompanion.serving(bot) || (me == null))
		{
			return false;
		}
		if ((AiCompanion.owner(bot) == null) && (leader != null) && !AiBotManager.getInstance().isBot(leader))
		{
			takeOwner(bot, me, leader.getName()); // No owner: the live player she goes with is the owner now (as a call makes him).
		}
		final String owner = AiCompanion.owner(bot);
		final Run run = run(bot);
		if (leader == null)
		{
			cancel(run);
			if ((owner != null) && (bot.findPlayer(owner) != null))
			{
				// Another leader is gone, the owner is in the game: the rest of the service (as the HUNT branch of the tick), not home.
				final AiGoals.Mode rest = AiCompanion.restMode(bot);
				bot.getGoals().setMode(rest, owner);
				AiCompanion.dbg(bot, "the leader is gone, the owner " + owner + " is in the game -> " + rest);
				return true;
			}
			if (!AiCompanion.is(bot.getName()))
			{
				AiCompanion.dbg(bot, "RELEASED: the leader is gone, the owner " + owner + " is not in the game - an ordinary bot now");
				free(bot);
				return true;
			}
			if (goHome(bot, me, owner, "the leader is gone") && (owner != null))
			{
				run.absence.homed(); // The owner is not in the game: this is the home of his absence.
			}
			return true;
		}
		if ((owner != null) && owner.equalsIgnoreCase(leader.getName()) && (me.calculateDistance3D(leader) > AiCompanionCall.WALK_MAX))
		{
			startCall(bot, owner, 0, 0, 0, false);
			return true;
		}
		return false;
	}

	/** The COME step, before {@code COME_MAX}. @return {@code true} = the step is over (the tick leads her now) */
	static boolean takesCall(AiBot bot, Player caller)
	{
		if (!AiCompanion.serving(bot) || (caller == null))
		{
			return false;
		}
		final Player me = bot.getPlayer();
		if ((me == null) || AiBotManager.getInstance().isBot(caller))
		{
			return true; // On service she does not walk to other bots.
		}
		final String owner = AiCompanion.owner(bot);
		if ((owner != null) && !owner.equalsIgnoreCase(caller.getName()) && (bot.findPlayer(owner) != null))
		{
			AiSocial.whisper(me, caller, String.format(AiCompanion.SAY_SERVING_OTHER, owner));
			return true;
		}
		if (!takeOwner(bot, me, caller.getName()))
		{
			AiSocial.whisper(me, caller, AiCompanionWords.SAY_TOO_MANY);
			return true;
		}
		startCall(bot, caller.getName(), 0, 0, 0, false);
		return true;
	}

	/** AiBot.unstuck / escapeTrap, first line: no SoE on service - a jump to the owner or to the waiting spot; the ordered hunt - the usual way. */
	static boolean unstuck(AiBot bot, String why)
	{
		if (!AiCompanion.serving(bot) || huntOrder(bot))
		{
			return false;
		}
		AiCompanion.dbg(bot, "stuck (" + why + ") - a jump instead of SoE / unstuck");
		final Run run = run(bot);
		final AiCompanionCall call = run.call;
		if (call != null)
		{
			call.forceJump();
			return true;
		}
		final AiCompanionState.Entry s = AiCompanionState.entry(bot.getName());
		final String owner = AiCompanion.owner(bot);
		final AiGoals.Mode mode = bot.getGoals().getMode();
		if ((s != null) && !s.waiting() && (owner != null) && (bot.findPlayer(owner) != null) && ((mode == AiGoals.Mode.ASSIST) || (mode == AiGoals.Mode.FOLLOW)))
		{
			startCall(bot, owner, 0, 0, 0, true);
		}
		else
		{
			final boolean spot = (s != null) && s.waiting();
			startCall(bot, null, spot ? s.waitX() : AiTrip.SQUARE_X, spot ? s.waitY() : AiTrip.SQUARE_Y, spot ? s.waitZ() : AiTrip.SQUARE_Z, true);
		}
		return true;
	}

	/** The owner grew: the round of {@code bot} starts at its next tick. */
	static void roundNow(AiBot bot)
	{
		run(bot).roundAt = 0;
	}

	// ---------------------------------------------------------------- the run

	/** Coming to {@code player}, or with {@code null} to the spot {@code x, y, z}; the buffer trip is dropped. */
	static void startCall(AiBot bot, String player, int x, int y, int z, boolean forceJump)
	{
		final Run run = run(bot);
		run.buffRun = null;
		run.buffAsked = false;
		run.call = new AiCompanionCall(player, x, y, z, forceJump, bot.getGoals().getMode(), run.jumps);
		AiCompanion.dbg(bot, "call START to " + (player != null ? player : "the spot " + x + "," + y + "," + z) + (forceJump ? " (jump forced)" : ""));
	}

	static void startBuff(AiBot bot, boolean asked)
	{
		final Run run = run(bot);
		run.call = null;
		run.buffAsked = asked;
		run.buffRun = new AiCompanionBody.BuffRun();
		AiCompanion.dbg(bot, "buffer trip START (" + (asked ? "asked by the owner" : "by itself") + ")");
	}

	/** Served from afar ({@value AiCompanion#NAME}): the call dropped, home to the square at the next tick. */
	static void homeLater(AiBot bot)
	{
		final Run run = run(bot);
		cancel(run);
		run.homePending = true;
	}

	private static void cancel(Run run)
	{
		run.jumps.kept();
		run.call = null;
		run.buffRun = null;
		run.buffAsked = false;
	}
}
