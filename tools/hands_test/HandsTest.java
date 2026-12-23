/*
 * L2_Bot_Build - ADR-0093: checks of AiHands without the game (tools\hands_test\run.ps1). args[0] - the project folder.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

public final class HandsTest
{
	private static int _ok;
	private static int _bad;

	private HandsTest()
	{
	}

	private static void check(boolean ok, String what)
	{
		if (ok)
		{
			_ok++;
			return;
		}
		_bad++;
		System.out.println("FAIL " + what);
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			geometry();
			moves();
			ends();
			grammar();
			words();
			places();
			mind();
			sources(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			_bad++;
			t.printStackTrace(System.out);
		}
		System.out.println(_bad == 0 ? "HANDS TEST ALL OK, " + _ok : "HANDS TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	/** Heading 0 looks east (+x), the y of the world grows to the south: the right hand of the one who looks east is the south. */
	private static void geometry()
	{
		check(Arrays.equals(AiHands.shift(0, 0, 0, "forward", 400), new int[] {400, 0}), "east, forward");
		check(Arrays.equals(AiHands.shift(0, 0, 0, "right", 400), new int[] {0, 400}), "east, right = south");
		check(Arrays.equals(AiHands.shift(0, 0, 0, "left", 400), new int[] {0, -400}), "east, left = north");
		check(Arrays.equals(AiHands.shift(0, 0, 0, "back", 400), new int[] {-400, 0}), "east, back");
		check(Arrays.equals(AiHands.shift(100, 200, 16384, "left", 400), new int[] {500, 200}), "looks south, left = east");
		for (int heading = 0; heading < 65536; heading += 3000)
		{
			for (String dir : AiHands.SIDES)
			{
				final int[] p = AiHands.shift(-80000, 150000, heading, dir, 400);
				check(Math.abs(Math.hypot(p[0] + 80000, p[1] - 150000) - 400) < 2, "the distance, " + dir + " at " + heading);
				check(AiHands.side(-80000, 150000, heading, p[0], p[1]).equals(AiHands.dirWords(dir)), "the side seen = the side walked, " + dir + " at " + heading);
			}
		}
		check(AiHands.side(5, 5, 0, 5, 5).equals("на том же месте"), "the same place");
		check(AiHands.steps(400) == 10, "10 steps = 400 units");
	}

	private static void moves()
	{
		final AiHands.Move m = AiHands.Move.of("walk", "left", 10, AiHands.ASKER);
		final AiHands.Move back = AiHands.Move.parse(m.spec(), m.steps());
		check(back.equals(m), "a movement goes through the text of a step: " + m.spec());
		check(m.words().contains("слева") && m.words().contains("игрока"), "its words: " + m.words());
		check(AiHands.Move.of("walk", "none", 0, "").steps() == 1, "a walk of zero steps is one step");
		check(AiHands.Move.of("walk", "none", 5, "").dir().equals("forward"), "no side - forward");
		check(AiHands.Move.of("walk", "left", 5000, "").steps() == 100, "not more than 100 steps");
		check(AiHands.Move.of("wait", "none", 500, "").steps() == 60, "not longer than 60 s");
		check(AiHands.Move.of("stand", "back", 0, "A|b").of().equals("A b"), "the separator is not let in");
		check(AiHands.Move.parse(null, 0).verb().isEmpty(), "an empty text breaks nothing");
		for (String verb : AiHands.MOVES)
		{
			check(!AiHands.Move.of(verb, "left", 3, "Xx").words().isBlank(), "words of " + verb);
		}
	}

	private static void ends()
	{
		for (String o : List.of("не вышло: не вижу рядом «Vasya»", "не сдвинулся с места, дальше стена или обрыв", "не применил Heal: нет цели", "до Siff далеко (900 шагов) - говорить можно только вплотную", "идёт: не нашёл дорогу"))
		{
			check(AiHands.bad(o), "a failure: " + o);
		}
		for (String o : List.of("прошёл 10 шагов (слева от взгляда игрока). Теперь до Admin 9 шагов, я от него слева", "показал эмоцию (dance)", "повернулся к Admin", "подождал 3 с"))
		{
			check(!AiHands.bad(o), "not a failure: " + o);
		}
		check(AiHands.after(true, true, AiGoals.Mode.FOLLOW) == null, "asked to stand there - stands there");
		check(AiHands.after(true, false, AiGoals.Mode.FOLLOW) == AiGoals.Action.FOLLOW, "danced - follows on");
		check(AiHands.after(false, true, AiGoals.Mode.ASSIST) == AiGoals.Action.ASSIST, "failed - back to what it did");
		check(AiHands.after(true, false, AiGoals.Mode.HUNT) == AiGoals.Action.RESUME, "an ordinary bot - to its own business");
		check(AiHands.after(true, false, AiGoals.Mode.STAY) == null, "stood - stands");
		final List<String[]> done = List.of(new String[] {"body", "walk|left|@", "0", "10"}, new String[] {"say", "", "0", "0"}, new String[] {"power", "x", "0", "0"});
		check(AiHands.skillSteps(done).size() == 1, "a skill repeats neither words nor powers");
		check(AiHands.teaches("отойти", 1, 0, done), "found after a search - kept");
		check(AiHands.teaches("отойти", 0, 1, done), "found after a failure - kept");
		check(!AiHands.teaches("отойти", 0, 0, done), "known at once - not kept");
		check(!AiHands.teaches("", 1, 1, done) && !AiHands.teaches("отойти", 1, 1, List.<String[]> of(done.get(1))), "without a name or without steps - not kept");
		final List<AiGoals.Step> steps = AiGoals.skillSteps(AiHands.skillSteps(done), "Other");
		check((steps.size() == 1) && (steps.get(0).action() == AiGoals.Action.BODY) && (steps.get(0).count() == 10) && steps.get(0).target().endsWith(AiHands.ASKER), "a kept movement is a step for another player");
	}

	private static void grammar()
	{
		final String plain = AiHands.schema(false);
		check(AiData.parseJson(plain) != null, "the grammar is JSON");
		check(!plain.contains("power_"), "no power without the right");
		check(!plain.contains("\"body\"") && !plain.contains("\"hands\"") && !plain.contains("remember_skill") && !plain.contains("\"power\""), "the inner names are not offered");
		for (String m : AiHands.MOVES)
		{
			check(plain.contains("\"" + m + "\""), "offered: " + m);
		}
		check(plain.contains("\"stand_up\"") && (AiGoals.Action.parse("stand_up") == AiGoals.Action.NONE), "to get up is not mixed with to stand near");
		for (AiGoals.Action a : List.of(AiGoals.Action.SELL_BUFFS, AiGoals.Action.LEAVE_PARTY, AiGoals.Action.POWER, AiGoals.Action.HANDS, AiGoals.Action.BODY))
		{
			check(!AiHands.ALLOWED.contains(a), "not allowed: " + a);
		}
		check(!AiLlm.schema(true, false).contains("\"hands\"") && !AiLlm.schema(true, true).contains("\"body\""), "the local model has neither hands nor body");
		check(AiLlm.schema(true, false, true).contains("\"hands\"") && !AiLlm.schema(true, false, true).contains("\"body\""), "the cloud has hands");
		final AiTools.Checked body = AiTools.fromPlan(AiData.parseJson("{\"action\":\"body\",\"item\":\"\",\"count\":5,\"target\":\"walk|left|\"}"), "Admin", false, null);
		check((body != null) && (body.step() == null), "a plan with \"body\" is refused");
	}

	/** The lines of the owner of 21.12 and usual talk. */
	private static void words()
	{
		for (String s : List.of("отойди на 10 шагов левее", "Claude встань у меня за спиной", "повернись ко мне", "обойди меня кругом", "ты можешь перехватить управление? сделай пару шагов влево", "otojdi nazad"))
		{
			check(AiLlm.asksBody(s), "asks to move: " + s);
		}
		for (String s : List.of("как дела", "что думаешь о Гиране?", "расскажи о себе", "привет"))
		{
			check(!AiLlm.asksBody(s), "a talk: " + s);
		}
	}

	private static void places()
	{
		for (String s : List.of("встань слева от меня", "подойди ближе", "встань за спиной", "стой в 5 шагах, лицом ко мне", "иди вперёд", "vstan sleva"))
		{
			check(AiHands.placed(s), "a place in the order: " + s);
		}
		for (String s : List.of("стой", "за мной", "иди сюда", "сядь", "встань", "ко мне"))
		{
			check(!AiHands.placed(s) && (AiGoals.instant(s, "Claude") != null), "a short order stays by code: " + s);
		}
	}

	/** ADR-0094: the owner's lines of 21.12, 13:29-13:35 - every one of them was answered with the price of buffs. */
	private static void mind()
	{
		for (String s : List.of("dance", "танец", "станцуй", "потанцуй", "tanec", "танцевать"))
		{
			check(AiAct.emoteId(s) == 12, "the dance, not a nod: " + s + " -> " + AiAct.emoteId(s));
		}
		final Object[][] words = {{"hello", 2}, {"victory", 3}, {"charge", 4}, {"no", 5}, {"yes", 6}, {"да", 6}, {"bow", 7}, {"поклон", 7}, {"unaware", 8}, {"waiting", 9}, {"laugh", 10}, {"applause", 11}, {"sad", 13}, {"абракадабра", 0}};
		for (Object[] w : words)
		{
			check(AiAct.emoteId((String) w[0]) == (Integer) w[1], "emote " + w[0] + " -> " + AiAct.emoteId((String) w[0]));
		}
		for (String s : List.of("встань за мной и станцуй", "ладно, ну пожалуйста, станцу", "потанцуй со мной", "покажи как танцевать", "/socialdance"))
		{
			check(AiBuffs.buffRequest(s) == null, "a dance is not a deal, at any bot: " + s);
		}
		for (String s : List.of("баф", "куплю танцы и песни", "дай хаст", "почём бафы?", "dance songs plz"))
		{
			check(AiBuffs.buffRequest(s) != null, "a real buff request is heard as before: " + s);
		}
		final AiBuffs buffs = new AiBuffs(null);
		for (String s : List.of("я не имел в виду баф, я хотел чтобы ты станцевала. Есть действие танец.", "мне не надо баф, я прошу тебя станцевать. /socialdance", "почём бафы?"))
		{
			check(buffs.playerBuffLine("Admin", s, true) == null, "with the cloud model the code opens no deal: " + s);
		}
		check((AiGoals.instant("встань и станцуй", "Claude") == AiGoals.Action.STAND) && (AiGoals.instant("встань и станцуй", "Claude", true) == null), "an order with a tail goes to the model");
		for (String s : List.of("стой", "за мной", "Claude, ко мне", "ну давай, сядь"))
		{
			check(AiGoals.instant(s, "Claude", true) != null, "the exact order stays instant: " + s);
		}
		final AiGoals.Step stand = new AiGoals.Step(AiGoals.Action.STAND, "Admin");
		final AiGoals.Step bow = new AiGoals.Step(AiGoals.Action.EMOTE, "Admin");
		check(AiHands.instead("встань слева от меня и поклонись", List.of(stand, bow)), "STAND + bow forgets the place - the hands");
		check(!AiHands.instead("поклонись", List.of(bow)) && !AiHands.instead("встань слева", List.of()) && !AiHands.instead("иди вперёд в город", List.of(new AiGoals.Step(AiGoals.Action.GO_TOWN, "Admin"))), "a plan that fits is not touched");
		check(AiModels.gendered("Дальше пойду [сам|сама], я [проснулся|проснулась].", true).equals("Дальше пойду сама, я проснулась.") && AiModels.gendered("Дальше пойду [сам|сама].", false).equals("Дальше пойду сам."), "her gender");
		int calls = 0;
		for (int i = 0; i < 50; i++)
		{
			calls += AiModels.seniorTurn(1_000_000L + i) ? 1 : 0;
		}
		check((calls == 20) && AiModels.seniorTurn(1_000_000L + 3_700_000L), "the strong model: 20 calls an hour, then again: " + calls);
		final String full = AiLlm.schema(true, false, true, true);
		check(full.contains("\"mind\":{\"type\":\"string\",\"enum\":[\"none\",\"strong\",\"lead\",\"leave\",\"local\"]}") && AiData.parseJson(full) != null, "the grammar with the levers");
		check(!AiLlm.schema(true, false, true, false).contains("\"strong\""), "the strong model does not call itself");
		check(!AiLlm.schema(true, false, false).contains("\"mind\"") && AiLlm.schema(true, false, false).contains("\"say\":{\"type\":\"string\",\"maxLength\":200}"), "the local model has its old grammar");
	}

	private static String read(Path project, String name) throws Exception
	{
		return Files.readString(project.resolve("src/aibots/" + name)).replace("\r\n", "\n");
	}

	private static void sources(Path project) throws Exception
	{
		final String hands = read(project, "AiHands.java");
		final String body = read(project, "AiHandsBody.java");
		final String manager = read(project, "AiBotManager.java");
		final String goals = read(project, "AiGoals.java");
		check(hands.contains("AiCloud.hands(") && !hands.contains("HttpClient") && !hands.contains("AiCloud.ask("), "the money goes through the one door");
		check(read(project, "AiCloud.java").contains("return ask(bot, messages, schema, 0.4, maxTokens, isStrong(bot) || (strong && !AiCloudSettings.strongModel().isEmpty()), true, false, \"просьба игрока\");"), "the door checks the mark of the bot");
		check(hands.contains("AiCompanion.powersFor(bot, s.asker, s.said)"), "the right to powers is asked on the line as it was said, at every step");
		check(hands.contains("AiHandsBody.refusal(bot, name, item, target)"), "no blow at a player");
		check(hands.contains("success && s.done.isEmpty() && !s.refusedEnd"), "\"done\" without a deed is not taken");
		check(body.contains("AiMove.reach(") && body.contains("getValidLocation(") && !body.contains("teleToLocation") && !body.contains("setXYZ"), "a walk by the geodata, no jump");
		check(manager.indexOf("AiCompanion.onOrder(bot, requester, text)") < manager.indexOf("AiHands.hears(bot, speaker, text)"), "«да / нет» and the orders by code come before the remark");
		check(manager.contains("obeyed(bot, speaker, \"hands\") && AiHands.start("), "a companion obeys only its owner");
		check(manager.contains("AiHands.stop(bot.getName(), \"the order \" + instant)"), "a short order ends the request");
		check(manager.contains("(step.action() == AiGoals.Action.HANDS))\n					{\n						continue;"), "HANDS never becomes a step of the goals");
		check(goals.contains("AiCompanion.waitHere(_bot); // On service the place she was moved to"), "she is not pulled back to the old spot");
		final String drive = read(project, "AiTutorDrive.java");
		check(drive.split("AiHands\\.busy\\(s\\.bot\\)", -1).length == 5, "the tutor waits for the hands");
		// ADR-0094
		check(!drive.contains("!bot.isSpawned() || AiCompanion.serving(bot) ||") && drive.contains("s.beside = AiCompanion.serving(bot);"), "a companion on service can be led");
		check(drive.contains("AiHands.step(owner, bot, said, name, target, item, steps, false)"), "led beside the owner - no powers, the same refusals");
		check(drive.contains("s.mine = false;") && drive.contains("if (s.mine)"), "«стой» of the owner is not undone by the driver");
		final String llm = read(project, "AiLlm.java");
		check(llm.contains("if (!(cloudLane(name, prio, speaker) && (AiDossier.topic(heard) == null)) && !looksLikeRequest(text)"), "every line at the cloud model can act");
		check(llm.contains("if (turn.senior && (decision == null))"), "the strong model does not stay on after a failure");
		check(manager.contains("playerBuffLine(speaker, text, mind)") && manager.contains("AiGoals.instant(text, bp.getName(), mind)"), "the code before the model guesses nothing");
		check(manager.contains("if (decision.fight() && !loyal)"), "never a weapon at the owner");
		check(manager.contains("obeyed(bot, speaker, \"mind \" + decision.mind())"), "the levers obey the owner only");
	}
}
