/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 10): the world notices a miracle. Bots within 300 of the companion who used a power remember it, one of
 * them may say a short line, a witness (only a witness) spreads the rumor into the world chronicle. Logic: no Mobius core API here - only
 * Player getters (name, distance) and methods of the module (AiBot, AiPersona, AiLlm, AiSocial, AiChronicle, AiCompanion, AiDebugLog).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Witnesses of a companion's power (ADR-0037, section 10; owner quiz 09.12: "witnesses are bots within 300 of her, only a witness spreads
 * the rumor, not often").
 * <ul>
 * <li>A witness: a bot in the game, not the companion herself, not on service ({@link AiCompanion#serving(AiBot)}), within
 * {@value #RADIUS} of her. No witness - nothing happens at all.</li>
 * <li>Memory: one line in the witness's own memory, at most once per {@value #MEMORY_GAP_MS} ms per witness.</li>
 * <li>A line: one random witness says one short line by the model, at most once per {@value #LINE_WORLD_GAP_MS} ms in the world and once
 * per {@value #LINE_WITNESS_GAP_MS} ms per witness; no answer of the model - silence (no ready-made lines).</li>
 * <li>A rumor: a chronicle event told by a witness, at most once per {@value #RUMOR_GAP_MS} ms in the world.</li>
 * </ul>
 * The decisions are pure package functions on facts (names, distances, times) - the harness checks them without a server; the limits run
 * on {@link #_clock} (the harness puts its own).
 */
final class AiWitness
{
	private static final Logger LOGGER = Logger.getLogger(AiWitness.class.getName());
	/** Witness distance to the companion, game units (ADR-0037 section 2). */
	static final int RADIUS = 300;
	/** One memory of miracles per witness per this time, ms. */
	static final long MEMORY_GAP_MS = 10 * 60_000L;
	/** One witness line in the world per this time, ms. */
	static final long LINE_WORLD_GAP_MS = 5 * 60_000L;
	/** One line of the same witness per this time, ms. */
	static final long LINE_WITNESS_GAP_MS = 30 * 60_000L;
	/** One rumor into the chronicle per this time, ms. */
	static final long RUMOR_GAP_MS = 30 * 60_000L;
	/** Chronicle weight of the rumor (1 small .. 5 legend). */
	static final int RUMOR_WEIGHT = 2;
	private static final String CATEGORY = "WITNESS";

	/** What the code knows about one bot at the moment of the power. */
	record Seen(String name, boolean online, boolean serving, double distance)
	{
	}

	/** The decision for one miracle: who saw it, who remembers, who speaks, who tells the rumor ({@code null} = nobody). */
	record Plan(List<String> witnesses, List<String> remember, String speaker, String teller)
	{
	}

	private static volatile LongSupplier _clock = System::currentTimeMillis;
	private static final Object LOCK = new Object();
	// Guarded by LOCK. Keys - lower-case bot names; no key = never.
	private static final Map<String, Long> REMEMBERED = new HashMap<>();
	private static final Map<String, Long> SPOKE = new HashMap<>();
	private static Long _lastLine;
	private static Long _lastRumor;
	/** ADR-0038 (banter): the last miracle by an owner's word - lower-case owner name -> what was done and when (memory only). */
	private static final Map<String, Miracle> LAST_MIRACLE = new HashMap<>();

	/** A miracle by an owner's word: the short phrase and the time ({@link #_clock}). */
	private record Miracle(String shown, long at)
	{
	}

	private AiWitness()
	{
	}

	/** For the harness: a clock instead of the system one (milliseconds). */
	static void setClock(LongSupplier clock)
	{
		_clock = clock;
	}

	/** For the harness: forgets every limit (as after a restart). */
	static void reset()
	{
		synchronized (LOCK)
		{
			REMEMBERED.clear();
			SPOKE.clear();
			LAST_MIRACLE.clear();
			_lastLine = null;
			_lastRumor = null;
		}
	}

	/**
	 * ADR-0038 (a topic of the banter): the last miracle a companion did by this owner's word, at most {@code withinMs} ago.
	 * @return the phrase without the end punctuation, or {@code null} (none, or older)
	 */
	static String lastMiracle(String owner, long withinMs)
	{
		if (owner == null)
		{
			return null;
		}
		final Miracle m;
		synchronized (LOCK)
		{
			m = LAST_MIRACLE.get(owner.toLowerCase(Locale.ROOT));
		}
		return (m == null) || ((_clock.getAsLong() - m.at()) > withinMs) ? null : bare(m.shown());
	}

	// ---------------------------------------------------------------- the entry

	/**
	 * A power of a companion succeeded: the bots around notice it. Never throws.
	 * @param actor the companion who used the power
	 * @param owner her owner (whose word it was)
	 * @param shown a short Russian phrase of what was done
	 */
	static void onPower(AiBot actor, Player owner, String shown)
	{
		try
		{
			final Player me = actor == null ? null : actor.getPlayer();
			if ((me == null) || (shown == null) || shown.isBlank())
			{
				return;
			}
			final String companion = actor.getName();
			final String master = owner == null ? "хозяина" : owner.getName();
			if (owner != null)
			{
				synchronized (LOCK)
				{
					LAST_MIRACLE.put(owner.getName().toLowerCase(Locale.ROOT), new Miracle(shown, _clock.getAsLong()));
				}
			}
			final Map<String, AiBot> byName = new HashMap<>();
			final List<Seen> around = new ArrayList<>();
			for (AiBot b : AiBotManager.getInstance().getBots())
			{
				final Player p = b.getPlayer();
				if ((b == actor) || (p == null))
				{
					continue;
				}
				byName.put(b.getName().toLowerCase(Locale.ROOT), b);
				around.add(new Seen(b.getName(), b.isSpawned(), AiCompanion.serving(b), p.calculateDistance3D(me)));
			}
			final Plan plan;
			synchronized (LOCK)
			{
				plan = plan(companion, around, _clock.getAsLong(), new Random(ThreadLocalRandom.current().nextLong()));
			}
			if (plan.witnesses().isEmpty())
			{
				return;
			}
			final String memory = memoryLine(companion, master, shown);
			for (String name : plan.remember())
			{
				final AiBot w = byName.get(name.toLowerCase(Locale.ROOT));
				if ((w != null) && (w.getPersona() != null))
				{
					w.getPersona().remember(memory, companion);
				}
			}
			if (plan.teller() != null)
			{
				AiChronicle.note(plan.teller(), rumorLine(plan.teller(), companion, master, shown), RUMOR_WEIGHT);
			}
			if (AiDebugLog.on(companion))
			{
				AiDebugLog.log(companion, CATEGORY, "\"" + shown + "\": witnesses " + plan.witnesses() + ", remember " + plan.remember() + ", speaker " + plan.speaker() + ", rumor " + plan.teller());
			}
			if (plan.speaker() != null)
			{
				speak(byName.get(plan.speaker().toLowerCase(Locale.ROOT)), companion, master, shown);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiWitness: a miracle of " + (actor == null ? "?" : actor.getName()) + " (" + shown + ") failed", e);
		}
	}

	/** One line of the speaker by the model; no answer - silence. */
	private static void speak(AiBot witness, String companion, String master, String shown)
	{
		final AiLlm llm = AiBotManager.getInstance().llm();
		if ((witness == null) || (llm == null))
		{
			return;
		}
		final String name = witness.getName();
		final boolean asked = llm.requestOpener(witness, AiLlm.persona(witness, companion), witness.stateForPrompt(), companion, List.of(), instruction(companion, master, shown), say ->
		{
			final Player p = witness.getPlayer();
			if ((p != null) && (say != null) && !say.isBlank())
			{
				AiSocial.sayModel(p, ChatType.GENERAL, say);
			}
			else if (AiDebugLog.on(name))
			{
				AiDebugLog.log(name, CATEGORY, "no line from the model - silent");
			}
		});
		if (!asked && AiDebugLog.on(name))
		{
			AiDebugLog.log(name, CATEGORY, "the model refused the line (down or busy) - silent");
		}
	}

	// ---------------------------------------------------------------- pure decisions

	/** Witnesses among the bots around: online, not the companion, not on service, within {@value #RADIUS}. */
	static List<String> witnesses(String companion, List<Seen> around)
	{
		final List<String> out = new ArrayList<>();
		for (Seen s : around)
		{
			if (s.online() && !s.serving() && (s.distance() <= RADIUS) && !s.name().equalsIgnoreCase(companion))
			{
				out.add(s.name());
			}
		}
		return out;
	}

	/** {@code true} if {@code gap} passed since {@code last} ({@code null} = never). */
	static boolean due(Long last, long now, long gap)
	{
		return (last == null) || ((now - last) >= gap);
	}

	/**
	 * The whole decision for one miracle; marks the limits it spends (the caller holds {@link #LOCK} in the game, the harness calls it
	 * directly). A line is spent when it is asked for: a refused or silent model does not give the world a second line sooner.
	 */
	static Plan plan(String companion, List<Seen> around, long now, Random rnd)
	{
		final List<String> seen = witnesses(companion, around);
		if (seen.isEmpty())
		{
			return new Plan(seen, List.of(), null, null);
		}
		final List<String> remember = new ArrayList<>();
		final List<String> mayTalk = new ArrayList<>();
		for (String name : seen)
		{
			final String key = name.toLowerCase(Locale.ROOT);
			if (due(REMEMBERED.get(key), now, MEMORY_GAP_MS))
			{
				REMEMBERED.put(key, now);
				remember.add(name);
			}
			if (due(SPOKE.get(key), now, LINE_WITNESS_GAP_MS))
			{
				mayTalk.add(name);
			}
		}
		String speaker = null;
		if (!mayTalk.isEmpty() && due(_lastLine, now, LINE_WORLD_GAP_MS))
		{
			speaker = mayTalk.get(rnd.nextInt(mayTalk.size()));
			SPOKE.put(speaker.toLowerCase(Locale.ROOT), now);
			_lastLine = now;
		}
		String teller = null;
		if (due(_lastRumor, now, RUMOR_GAP_MS))
		{
			teller = speaker != null ? speaker : seen.get(rnd.nextInt(seen.size()));
			_lastRumor = now;
		}
		return new Plan(seen, remember, speaker, teller);
	}

	// ---------------------------------------------------------------- texts

	/** The line in the witness's memory. */
	static String memoryLine(String companion, String master, String shown)
	{
		return "Видел своими глазами: " + companion + " по слову " + master + " — " + bare(shown) + ".";
	}

	/** The rumor of the chronicle (told by the witness). */
	static String rumorLine(String witness, String companion, String master, String shown)
	{
		return witness + " рассказывает: " + companion + " " + bare(shown) + " по слову " + master;
	}

	/** The instruction of the witness's line for the model. */
	static String instruction(String companion, String master, String shown)
	{
		return "Ты только что своими глазами видел чудо: " + companion + " по слову " + master + " — " + bare(shown) + ". Одна короткая реплика по своему характеру — удивление, страх, зависть, шутка; не пересказывай дословно.";
	}

	/** The phrase without the end punctuation (the lines put their own). */
	static String bare(String shown)
	{
		return shown == null ? "" : shown.trim().replaceAll("[.!?…\\s]+$", "");
	}
}
