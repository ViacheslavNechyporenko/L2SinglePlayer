/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 08.12 (owner quiz 08.12): the model chooses the kit of a new grade from the code's list - once a grade, before the first part of
 * the pick is bought or worn; an answer it cannot use (out of the list, not a number, late) leaves the code's choice. Asked from the
 * decision lane of AiLife (AiLlm.requestDecision - the tick never waits); the answer is applied on the LLM thread with a fresh look at the
 * bag. Logged as OUTFIT DECISION.
 * Logic file: no core calls - getters of Player, the bot's profile (AiSocial.profile), the persona and AiOutfit; the question and the
 * answer work on an {@link Asker} (the body's getters behind it) - the harness asks a fake llama-server.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.entity.actor.Player;

final class AiOutfitAsk
{
	/** A bot whose question got no answer is asked again after this (ms). */
	static final long RETRY_MS = 10 * 60_000L;
	/** Levels before the next grade when its kit is asked too (as AiBazaarBot's "grows into it": 3 levels). */
	static final int NEXT_LEVELS = 3;
	/** The model's answer: a short JSON. */
	private static final int MAX_TOKENS = 40;
	private static final double TEMPERATURE = 0.7;

	/** Bot name -> when it was asked last (no answer yet, or none came). */
	private static final Map<String, Long> ASKED = new ConcurrentHashMap<>();

	private AiOutfitAsk()
	{
	}

	/**
	 * What the question needs of a bot - the body behind it (AiBot, Player, AiPersona); a harness gives its own (tools\outfit_test).
	 * @param choice the bot's choice now (AiSocial.profile: built again when the answer comes - the bag looked at again), {@code null} - none
	 * @param persona the persona text of the system line (AiLlm.persona)
	 * @param traits the bot's traits in words (AiOutfit.traitsText)
	 * @param careerSet the persona's career map (the pick is kept there)
	 * @param changed the pick changed - the cached choice is built anew (AiSocial.forgetChoice)
	 * @param log a debug line of the bot
	 */
	record Asker(String name, int level, Supplier<AiOutfitFit.Choice> choice, Supplier<String> persona, String traits, BiConsumer<String, String> careerSet, Runnable changed, Consumer<String> log)
	{
	}

	/** A question due: the bot, its grade, the code's pick and the options. */
	record Due(Asker asker, int classKey, boolean pre, int grade, AiOutfit.Pick code, List<AiOutfit.Option> options)
	{
	}

	/**
	 * AiLife (one decision per tick): the first bot that reached a grade its model was not asked about.
	 * @return {@code true} if a question was sent
	 */
	static boolean ask(AiLlm llm, List<AiBot> bots)
	{
		final List<Asker> askers = new ArrayList<>();
		for (AiBot b : bots)
		{
			final Player player = b.getPlayer();
			final AiPersona persona = b.getPersona();
			if ((player == null) || (persona == null))
			{
				continue;
			}
			final String name = b.getName();
			askers.add(new Asker(name, player.getLevel(), () ->
			{
				final Player p = b.getPlayer();
				return p == null ? null : AiSocial.profile(p).outfit();
			}, () -> AiLlm.persona(b, null), AiOutfit.traitsText(persona.traits()), persona::setCareer, () -> AiSocial.forgetChoice(name), line ->
			{
				if (AiDebugLog.on(name))
				{
					AiDebugLog.log(name, "OUTFIT", line);
				}
			}));
		}
		return ask(llm, askers, System.currentTimeMillis());
	}

	/** {@link #ask(AiLlm, List)} on the askers at the time {@code now} (ms). */
	static boolean ask(AiLlm llm, List<Asker> askers, long now)
	{
		if (!AiOutfit.hasPlan())
		{
			return false;
		}
		for (Asker a : askers)
		{
			final Long last = ASKED.get(a.name());
			if ((last != null) && ((now - last) < RETRY_MS))
			{
				continue;
			}
			final Due d = due(a);
			if ((d != null) && send(llm, d))
			{
				ASKED.put(a.name(), now);
				return true;
			}
		}
		return false;
	}

	/** @return the question the bot is due, or {@code null}: no class table, asked already, fewer than 2 options, a part of the pick owned */
	static Due due(Asker a)
	{
		final AiOutfitFit.Choice c = a.choice().get();
		if ((c == null) || (c.classKey() < 0))
		{
			return null;
		}
		// The grade of the level; the next one too within NEXT_LEVELS of it - the Market sells the next grade's pieces that early (AiBazaarBot.gearGain).
		final int now = AiBrain.gradeForLevel(a.level());
		// ADR-0084: D and C are planned 10 levels ahead (AiCraft.planGrade) - the kit is asked when the plan starts, not when half of it is gathered.
		final int next = Math.max(AiBrain.gradeForLevel(a.level() + NEXT_LEVELS), AiCraft.planGrade(a.level()));
		for (int grade = now; grade <= next; grade++)
		{
			final AiOutfit.Pick code = c.pick(grade);
			if ((code == null) || code.asked() || AiOutfit.committed(c.classKey(), grade, c.pre(), code, c.owned()))
			{
				continue;
			}
			final List<AiOutfit.Option> options = AiOutfit.options(c.classKey(), grade, c.pre(), code, AiOutfitAsk::itemName);
			if (options.size() >= 2)
			{
				return new Due(a, c.classKey(), c.pre(), grade, code, options);
			}
		}
		return null;
	}

	private static String itemName(int itemId)
	{
		final AiData.Gear g = AiData.getGear(itemId);
		return g == null ? null : g.name();
	}

	private static boolean send(AiLlm llm, Due d)
	{
		final Asker a = d.asker();
		final AiOutfit.ClassPlan cp = AiOutfit.classPlan(d.classKey());
		final String system = a.persona().get() + "\n" + AiOutfit.SYSTEM;
		final String user = AiOutfit.question(cp == null ? "?" : cp.name(), a.level(), d.grade(), a.traits(), d.options());
		final boolean ok = llm.requestDecision(a.name(), "OUTFIT", system, user, AiOutfit.schema(d.options().size()), TEMPERATURE, MAX_TOKENS, json -> apply(d, json));
		if (ok)
		{
			a.log().accept("OUTFIT asked the model (" + AiData.GRADES.get(d.grade()) + ", " + d.options().size() + " options, code's " + (AiOutfit.codeIndex(d.options(), d.code()) + 1) + ")");
		}
		return ok;
	}

	/** The answer on the LLM thread: the bag looked at again (a part bought meanwhile - the code's choice stays). */
	static AiOutfit.Pick apply(Due d, Object json)
	{
		final Asker a = d.asker();
		final AiOutfitFit.Choice c = a.choice().get();
		final AiOutfit.Pick current = c == null ? null : c.pick(d.grade());
		if ((current == null) || current.asked())
		{
			return current; // The table changed, or another answer came first.
		}
		final boolean committed = AiOutfit.committed(d.classKey(), d.grade(), d.pre(), current, c.owned());
		final AiOutfit.Pick kept = AiOutfit.applyAnswer(json, d.options(), current, committed, a.careerSet());
		if (json != null)
		{
			ASKED.remove(a.name());
			a.changed().run();
		}
		a.log().accept(decisionLine(d, json, kept, committed));
		return kept;
	}

	/** @return "OUTFIT DECISION C: 1) ... *2) ... (model) - answer {...}" */
	static String decisionLine(Due d, Object json, AiOutfit.Pick kept, boolean committed)
	{
		final int chosen = AiOutfit.codeIndex(d.options(), kept);
		final List<String> opts = new ArrayList<>();
		for (int i = 0; i < d.options().size(); i++)
		{
			opts.add((i == chosen ? "*" : "") + (i + 1) + ") " + d.options().get(i).text());
		}
		final String by = json == null ? "code - no answer, asked again later" : (kept != null) && "model".equals(kept.by()) ? "model" : committed ? "code - a part was bought meanwhile" : "code - the answer is not an option";
		return "OUTFIT DECISION " + AiData.GRADES.get(d.grade()) + ": " + String.join(" ", opts) + " (" + by + ") - answer " + (json == null ? "none" : AiLlm.toJsonText(json));
	}
}
