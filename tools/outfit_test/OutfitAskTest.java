package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Core 08.12 harness (review 4b): the model's question about the kit of a grade, the real path - AiOutfitAsk.ask -> AiLlm.requestDecision
 * -> a fake llama-server (tools\llm_lane_test\fake_llm.py on free ports run.ps1 found; never 8080 / 8081 - the owner's models) -> the
 * answer applied by AiOutfitAsk.apply to the bot's career map. The bot is an AiOutfitAsk.Asker over a map (no Player, no DB). The fake
 * answers {"choice": 2}; the keyword in the bot's traits picks another answer: OUTSIDE - 9, GARBAGE - not a number, SILENT - nothing.
 * Run from a folder whose data\aibots\kb has kb\*.json (run.ps1: the OutfitWireTest folder). Arguments: the chat port, the life port.
 */
public class OutfitAskTest
{
	static int ok;
	static int bad;
	static final List<String> FAILS = new ArrayList<>();

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			FAILS.add(what);
			System.out.println("FAIL " + what);
		}
	}

	static final int SORC = 12;
	static final int C = 2;
	static final int LEVEL = 45;

	/** A bot of the harness: its career map, what it owns, its debug lines. */
	static final class Bot
	{
		final String name;
		final String traits;
		final Map<String, String> career = new ConcurrentHashMap<>();
		volatile List<Integer> owned = List.of();
		final List<String> log = Collections.synchronizedList(new ArrayList<>());
		final AtomicInteger changed = new AtomicInteger();

		Bot(String name, String traits)
		{
			this.name = name;
			this.traits = traits;
		}

		AiOutfitFit.Choice choice()
		{
			return AiOutfitFit.Choice.of(SORC, false, "NUKER", "MAGIC", name, 0.5, LEVEL, AiOutfitFit.Have.of(owned, Map.of()), career::get, career::put);
		}

		AiOutfitAsk.Asker asker()
		{
			return new AiOutfitAsk.Asker(name, LEVEL, this::choice, () -> "Тебя зовут " + name + ".", traits, career::put, changed::incrementAndGet, log::add);
		}

		AiOutfit.Pick kept()
		{
			return AiOutfit.Pick.decode(C, career.get(AiOutfit.careerKey(C)));
		}

		/** @return the OUTFIT DECISION line after {@code from} lines, waited for up to 20 s; {@code null} - none came */
		String decision(int from) throws InterruptedException
		{
			for (int i = 0; i < 200; i++)
			{
				synchronized (log)
				{
					for (int j = from; j < log.size(); j++)
					{
						if (log.get(j).startsWith("OUTFIT DECISION"))
						{
							return log.get(j);
						}
					}
				}
				Thread.sleep(100);
			}
			return null;
		}
	}

	public static void main(String[] args)
	{
		try
		{
			run(Integer.parseInt(args[0]), Integer.parseInt(args[1]));
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
			FAILS.add("exception " + e);
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok : "FAIL " + bad + " of " + (ok + bad) + ": " + String.join("; ", FAILS));
		System.exit(bad == 0 ? 0 : 1);
	}

	static void run(int chatPort, int lifePort) throws Exception
	{
		check((chatPort != 8080) && (chatPort != 8081) && (lifePort != 8080) && (lifePort != 8081), "ports " + chatPort + " / " + lifePort + " - not the owner's models");
		final Path ini = Path.of("data", "aibots", "life.ini");
		Files.createDirectories(ini.getParent());
		Files.writeString(ini, "ChatUrl = http://127.0.0.1:" + chatPort + "\r\nLifeUrl = http://127.0.0.1:" + lifePort + "\r\n", StandardCharsets.UTF_8);
		final var read = AiLife.class.getDeclaredMethod("readConfig");
		read.setAccessible(true);
		read.invoke(null);
		check(AiLife.chatUrl().endsWith(":" + chatPort), "life.ini: the chat lane on the fake (" + AiLife.chatUrl() + ")");
		AiData.loadKb();
		check(AiOutfit.hasPlan(), "the class table loaded");
		final AiLlm llm = new AiLlm();
		final long t0 = System.currentTimeMillis();

		// 1) Answer 2: the model's pick, asked; no second question for the grade, not even after the retry time.
		{
			final Bot b = new Bot("AskModel", "любопытный");
			final AiOutfitAsk.Due due = AiOutfitAsk.due(b.asker());
			check((due != null) && (due.grade() == C) && (due.options().size() >= 2), "1: due - grade C, " + (due == null ? 0 : due.options().size()) + " options");
			check(AiOutfitAsk.ask(llm, List.of(b.asker()), t0), "1: the question sent");
			final String line = b.decision(0);
			System.out.println("     " + line);
			final AiOutfit.Pick p = b.kept();
			final AiOutfit.Option second = due == null ? null : due.options().get(1);
			check((line != null) && line.contains("(model)"), "1: OUTFIT DECISION by the model");
			check((p != null) && p.by().equals("model") && p.asked() && (second != null) && p.armor().equals(second.armor()) && (p.weapon() == second.weapon()), "1: career by=model, asked=1, option 2 (" + b.career.get(AiOutfit.careerKey(C)) + ")");
			check(b.changed.get() == 1, "1: the cached choice dropped once (" + b.changed.get() + ")");
			check(!AiOutfitAsk.ask(llm, List.of(b.asker()), t0 + AiOutfitAsk.RETRY_MS + 1) && (AiOutfitAsk.due(b.asker()) == null), "1: no second question for the same grade");
		}
		// 2) Out of the list / not a number: the code's pick stays, asked.
		for (String kind : new String[]
		{
			"OUTSIDE",
			"GARBAGE"
		})
		{
			final Bot b = new Bot("Ask" + kind, kind);
			final AiOutfit.Pick code = b.choice().pick(C);
			check(AiOutfitAsk.ask(llm, List.of(b.asker()), t0), "2: " + kind + " - the question sent");
			final String line = b.decision(0);
			System.out.println("     " + line);
			final AiOutfit.Pick p = b.kept();
			check((line != null) && line.contains("the answer is not an option"), "2: " + kind + " - OUTFIT DECISION by the code");
			check((p != null) && p.by().equals("code") && p.asked() && p.armor().equals(code.armor()) && (p.weapon() == code.weapon()), "2: " + kind + " - career by=code, asked=1, the code's pick (" + b.career.get(AiOutfit.careerKey(C)) + ")");
		}
		// 3) No answer: asked=0, asked again only after RETRY_MS.
		{
			final Bot b = new Bot("AskSilent", "SILENT");
			check(AiOutfitAsk.ask(llm, List.of(b.asker()), t0), "3: the question sent");
			final String line = b.decision(0);
			System.out.println("     " + line);
			final AiOutfit.Pick p = b.kept();
			check((line != null) && line.contains("no answer"), "3: OUTFIT DECISION - no answer");
			check((p != null) && p.by().equals("code") && !p.asked() && (b.changed.get() == 0), "3: career asked=0, nothing changed (" + b.career.get(AiOutfit.careerKey(C)) + ")");
			check(!AiOutfitAsk.ask(llm, List.of(b.asker()), t0 + 60_000), "3: not asked again within RETRY_MS");
			final int before = b.log.size();
			check(AiOutfitAsk.ask(llm, List.of(b.asker()), t0 + AiOutfitAsk.RETRY_MS + 1), "3: asked again after RETRY_MS");
			check(b.decision(before) != null, "3: the second question answered (silently too)");
		}
		// 4) An answer after a part of the code's pick was bought: not applied, asked.
		{
			final Bot b = new Bot("AskLate", "обычный");
			final AiOutfit.Pick code = b.choice().pick(C);
			AiOutfit.Variant v = null;
			for (AiOutfit.Variant x : AiOutfit.gradePlan(SORC, C, false).allowed())
			{
				v = x.key().equals(code.armor()) ? x : v;
			}
			check(AiOutfitAsk.ask(llm, List.of(b.asker()), t0), "4: the question sent");
			b.owned = List.of(AiOutfit.partsOf(v).get(0)); // Bought while the model thinks (the fake answers in 1.5 s).
			final String line = b.decision(0);
			System.out.println("     " + line);
			final AiOutfit.Pick p = b.kept();
			check((line != null) && line.contains("a part was bought meanwhile"), "4: OUTFIT DECISION - a part was bought meanwhile");
			check((p != null) && p.by().equals("code") && p.asked() && p.armor().equals(code.armor()), "4: career by=code, asked=1 - the answer not applied (" + b.career.get(AiOutfit.careerKey(C)) + ")");
			// A bot that bought a part of its kept pick before it was asked: no question.
			final Bot owner = new Bot("AskOwner", "обычный");
			final AiOutfit.Pick its = owner.choice().pick(C);
			AiOutfit.Variant w = null;
			for (AiOutfit.Variant x : AiOutfit.gradePlan(SORC, C, false).allowed())
			{
				w = x.key().equals(its.armor()) ? x : w;
			}
			owner.owned = List.of(AiOutfit.partsOf(w).get(0));
			check(owner.choice().pick(C).armor().equals(its.armor()) && (AiOutfitAsk.due(owner.asker()) == null) && !AiOutfitAsk.ask(llm, List.of(owner.asker()), t0), "4: a part of the kept pick owned before the question - not asked");
		}
		// 5) ADR-0084: C is planned from Lv 30 (AiCraft.planGrade) - its kit is asked from then on (was: 3 levels before 40), not at 29.
		{
			final Bot early = new Bot("AskEarly", "любопытный");
			final java.util.function.IntFunction<AiOutfitAsk.Due> at = level -> AiOutfitAsk.due(new AiOutfitAsk.Asker(early.name, level, () -> AiOutfitFit.Choice.of(SORC, false, "NUKER", "MAGIC", early.name, 0.5, level, AiOutfitFit.Have.of(List.of(), Map.of()), early.career::get, early.career::put), () -> "", early.traits, early.career::put, early.changed::incrementAndGet, early.log::add));
			// The kit of D first (the grade of the level); once it is asked, the next question is the one of the planned grade.
			final AiOutfitAsk.Due first = at.apply(30);
			final String dKey = AiOutfit.careerKey(C - 1);
			check((first != null) && (first.grade() == (C - 1)) && (early.career.get(dKey) != null) && early.career.get(dKey).contains("asked=0"), "5: Lv 30 - the kit of D comes first while it is not asked (" + early.career.get(dKey) + ")");
			early.career.put(dKey, String.valueOf(early.career.get(dKey)).replace("asked=0", "asked=1"));
			final AiOutfitAsk.Due at29 = at.apply(29);
			final AiOutfitAsk.Due at30 = at.apply(30);
			final AiOutfitAsk.Due at36 = at.apply(36);
			check(at29 == null, "5: Lv 29, the kit of D asked - the kit of C is not asked yet (" + (at29 == null ? "no question" : "grade " + at29.grade()) + ")");
			check((at30 != null) && (at30.grade() == C) && (at36 != null) && (at36.grade() == C), "5: Lv 30 and 36 - the kit of C is asked, the plan starts there (" + (at30 == null ? "no question" : "grade " + at30.grade()) + ")");
		}
	}
}
