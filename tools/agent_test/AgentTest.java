package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.aibots.AiAgentGuides.Fix;
import org.l2jmobius.gameserver.aibots.AiAgentGuides.Parsed;
import org.l2jmobius.gameserver.aibots.AiAgentGuides.State;
import org.l2jmobius.gameserver.aibots.AiAgentGuides.Tactic;

/** ADR-0095: the cloud agent - guides, tactics, the reading of the sources, the choice of quests, the rights, the wiring. */
public final class AgentTest
{
	private static int _ok;
	private static int _bad;

	private static void ok(boolean c, String what)
	{
		if (c)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			AiData.loadKb();
			AiKb.load();
			parse();
			merge();
			guides();
			tactics();
			raid();
			quests();
			files();
			gm();
			words();
			outcomes();
			sources(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			_bad++;
		}
		System.out.println(_bad == 0 ? "AGENT TEST ALL OK, " + _ok : "AGENT TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	private static Fix fix(String line)
	{
		final Parsed p = AiAgentGuides.parse(line);
		ok(p.fix() != null, "parsed: " + line + " - " + p.error());
		return p.fix();
	}

	private static void parse()
	{
		// The cause of Trial of Duty, step 2 (21.12): the kill of 27119 counts only with the Old Knight's Sword in the hand.
		final Fix f = fix("2 do=hunt; equip=3027; mobs=20190,20191,27119; items=2635:1; spots=-19854,195297,-4036/-13060,182597,-4019; text=меч рыцаря в руке");
		ok((f.cond() == 2) && f.kind().equals("hunt") && (f.equip() == 3027) && f.mobs().equals(Set.of(20190, 20191, 27119)) && (f.items().get(0)[1] == 1) && (f.spots().length == 2), "the fields of the fix");
		final Fix r = fix("5 run=go 1,2,3 > talk Dustin > press Quest; buttons=30116-05.htm,Далее");
		ok(r.run().equals(List.of("go 1,2,3", "talk Dustin", "press Quest")) && (r.buttons().size() == 2), "run and buttons: " + r.run() + r.buttons());
		ok(fix("0 npc=30109").cond() == 0, "step 0 - taking the quest");
		for (String bad : List.of("", "2", "x do=hunt", "2 do=fly", "2 colour=red", "2 mobs=abc", "2 at=1,2"))
		{
			ok((AiAgentGuides.parse(bad).fix() == null) && !AiAgentGuides.parse(bad).error().isBlank(), "refused with a reason: \"" + bad + "\"");
		}
		ok((AiAgentGuides.point("1, 2, -3")[2] == -3) && (AiAgentGuides.point("Giran") == null), "a point");
	}

	private static void merge()
	{
		final AiQuestPlan.Plan plan = AiQuestPlan.get(212);
		ok(plan != null, "quest 212 is in the plan");
		final AiQuestPlan.Step base = plan.step(2);
		final AiQuestPlan.Step same = AiAgentGuides.merge(base, fix("2 equip=3027"));
		ok(same.kind().equals(base.kind()) && same.mobs().equals(base.mobs()) && (same.spots().length == base.spots().length) && same.items().equals(base.items()) && same.title().equals(base.title()), "a weapon alone changes nothing else of the step");
		final AiQuestPlan.Step talk = AiAgentGuides.merge(plan.step(8), fix("8 do=talk; npc=30654"));
		ok(talk.kind().equals("talk") && (talk.npc() == 30654) && (talk.xyz() != null), "an unknown step becomes a talk, the place - from the base of spawns");
		final AiQuestPlan.Step born = AiAgentGuides.merge(null, fix("40 do=kill; mobs=20144"));
		ok((born.cond() == 40) && (born.spots().length > 0), "a step the plan does not have; the spots of the monster");
		final Fix b = fix("3 buttons=next,30653-02");
		final List<String[]> links = List.of(new String[]
		{
			"30653-01.htm",
			"Refuse"
		}, new String[]
		{
			"30653-02.htm",
			"I will"
		}, new String[]
		{
			"go.htm",
			"Next page"
		});
		ok("go.htm".equals(AiAgentGuides.button(b, links, Set.of())), "a button by a part of its label, in the order of the guide");
		ok("30653-02.htm".equals(AiAgentGuides.button(fix("3 buttons=next,30653-02.htm"), links, Set.of("go.htm"))), "one already pressed is passed by");
		ok(AiAgentGuides.button(fix("3 equip=1"), links, Set.of()) == null, "no buttons named - the engine's own choice");
	}

	private static void guides() throws Exception
	{
		AiAgentGuides.file = Path.of("data", "aibots", "agent_guides.json");
		Files.deleteIfExists(AiAgentGuides.file);
		AiAgentGuides.forgetLoaded();
		AiAgentGuides.put(212, "Trial of Duty", fix("2 equip=3027"));
		AiAgentGuides.put(212, "Trial of Duty", fix("8 do=talk; npc=30654"));
		ok(AiAgentGuides.fix("Kiran", 212, 2) == null, "a draft is not for the live bots");
		ok(AiAgentGuides.decide("quest", 999, "approve") != null, "no such guide");
		ok(AiAgentGuides.trial(212, "меч в руку"), "the trial begins");
		ok(!AiAgentGuides.trial(213, ""), "nothing to try without a guide");
		int let = 0;
		for (String b : List.of("A", "B", "C", "D", "E", "a"))
		{
			let += AiAgentGuides.fix(b, 212, 2) != null ? 1 : 0;
		}
		ok(let == (AiAgentGuides.TRIAL_BOTS + 1), "three live bots try it (and the first of them again): " + let);
		AiAgentGuides.passed("D", 212, 2);
		ok(AiAgentGuides.guide(212).passed == 0, "a bot that does not walk by the guide proves nothing");
		AiAgentGuides.passed("A", 212, 2);
		ok(AiAgentGuides.guide(212).state == State.TRIAL, "one step of two is proven");
		AiAgentGuides.passed("B", 212, 8);
		ok(AiAgentGuides.guide(212).state == State.READY, "both are proven - waits for the owner");
		ok(AiAgentGuides.fix("A", 212, 2) == null, "ready is not approved: nobody walks by it");
		AiAgentGuides.forgetLoaded();
		ok((AiAgentGuides.guide(212) != null) && (AiAgentGuides.guide(212).state == State.READY) && (AiAgentGuides.guide(212).fixes.size() == 2) && (AiAgentGuides.guide(212).fixes.get(2).equip() == 3027), "the file is read back after a restart");
		ok(AiAgentGuides.decide("quest", 212, "burn") != null, "an unknown word of the page");
		ok(AiAgentGuides.decide("quest", 212, "approve") == null, "approved");
		ok((AiAgentGuides.fix("Z", 212, 2) != null) && (AiAgentGuides.step("Z", AiQuestPlan.get(212), 8).npc() == 30654), "approved - for everybody");
		AiAgentGuides.put(212, "Trial of Duty", fix("3 npc=30653"));
		ok(AiAgentGuides.fix("Z", 212, 2) == null, "a change after the approval asks for it again");
		ok(AiAgentGuides.trial(212, "x"), "the trial again");
		for (int i = 0; i < AiAgentGuides.TRIAL_FAILS; i++)
		{
			ok(AiAgentGuides.fix("F" + i, 212, 2) != null, "tries");
			AiAgentGuides.failed("F" + i, 212, 2, "стоял");
		}
		ok((AiAgentGuides.guide(212).state == State.DRAFT) && AiAgentGuides.guide(212).lastFail.contains("стоял"), "three failures - back to the agent with the reason");
		ok((AiAgentGuides.decide("quest", 212, "reject") == null) && (AiAgentGuides.fix("Z", 212, 2) == null), "rejected");
		ok(AiAgentGuides.rows().size() == 1, "a row of the page");
	}

	private static Tactic tactic(int far, String focus)
	{
		return new Tactic(25272, "Partisan Leader Talakin", State.DRAFT, far, "", focus, "calm", 0, "держать " + far, 0, 0, 0);
	}

	private static void tactics()
	{
		AiAgentGuides.keep(tactic(320, ""), false);
		ok((AiAgentGuides.tactic(25272) == null) && (AiAgentGuides.known(25272).tries() == 1), "a lost fight - remembered by the commander, not used by the others");
		AiAgentGuides.keep(tactic(350, "boss"), true);
		ok((AiAgentGuides.known(25272).state() == State.READY) && (AiAgentGuides.tactic(25272) == null), "won - waits for the owner");
		AiAgentGuides.keep(tactic(100, ""), false);
		ok((AiAgentGuides.known(25272).far() == 350) && (AiAgentGuides.known(25272).tries() == 3), "what has won is not written over by a lost try");
		ok((AiAgentGuides.decide("raid", 25272, "approve") == null) && (AiAgentGuides.tactic(25272).far() == 350), "approved - for every raid on him");
		AiAgentGuides.keep(tactic(90, ""), true);
		ok((AiAgentGuides.tactic(25272).far() == 350) && (AiAgentGuides.tactic(25272).wins() == 2), "the approved one stays as the owner saw it");
		AiAgentGuides.forgetLoaded();
		ok((AiAgentGuides.tactic(25272) != null) && AiAgentGuides.tactic(25272).focus().equals("boss"), "read back after a restart");
	}

	private static void raid()
	{
		final Tactic t = tactic(320, "");
		final Tactic c = AiAgentRaid.change(t, "far=400; melee=out; focus=Partisan Healer; rebuff=tank; heal=60");
		ok((c != null) && (c.far() == 400) && c.melee().equals("out") && c.focus().equals("Partisan Healer") && c.rebuff().equals("tank") && (c.heal() == 60), "a whole tactic");
		ok((AiAgentRaid.change(t, "heal=85").far() == 320) && (AiAgentRaid.change(t, "heal=85").heal() == 85), "one field - the rest stays");
		for (String bad : List.of("melee=sideways", "rebuff=often", "dance", "speed=3"))
		{
			ok(AiAgentRaid.change(t, bad) == null, "not understood: " + bad);
		}
		ok(AiAgentRaid.change(t, "far=99999").far() < 1000, "nobody is sent out of the fight");
		// Run 21.12: Might was cast while the tank had 49 % HP.
		ok(!AiAgentRaid.rebuffs("calm", 49, 49, false) && !AiAgentRaid.rebuffs("calm", 90, 30, false) && AiAgentRaid.rebuffs("calm", 90, 80, false), "buffs again only while nobody is low");
		ok(AiAgentRaid.rebuffs("tank", 20, 20, true) && !AiAgentRaid.rebuffs("tank", 100, 100, false) && !AiAgentRaid.rebuffs("never", 100, 100, true) && AiAgentRaid.rebuffs("always", 1, 1, false), "the other rules of buffing");
		ok((AiAgentRaid.tooLong(9) == 0) && (AiAgentRaid.tooLong(30) > AiAgentRaid.tooLong(15)) && (AiAgentRaid.tooLong(9999) <= 60), "a boss for half an hour is worse, but not closed");
		ok((AiAgentRaid.minutes(100_000, 0) > 100) && (Math.abs(AiAgentRaid.minutes(39_000, 100) - 10) < 0.01), "minutes of the fight");
		ok((AiAgentRaid.warrior(200, 500, 200) > AiAgentRaid.warrior(100, 500, 200)) && (AiAgentRaid.mage(400, 333, 40, 200) > 0), "the damage grows with the attack");
	}

	private static void quests()
	{
		ok(AiAgentQuests.hopeless(0, 419) && !AiAgentQuests.hopeless(50, 60) && !AiAgentQuests.hopeless(0, 1), "a hopeless quest");
		final List<AiAgentQuests.Trouble> all = new ArrayList<>();
		all.add(new AiAgentQuests.Trouble(1, "common", 900, 0, 900, false));
		all.add(new AiAgentQuests.Trouble(211, "Challenger", 419, 0, 419, true));
		all.add(new AiAgentQuests.Trouble(212, "Duty", 300, 0, 300, true));
		all.add(new AiAgentQuests.Trouble(3, "fine", 100, 95, 5, false));
		ok(AiAgentQuests.order(all).stream().map(AiAgentQuests.Trouble::quest).toList().equals(List.of(211, 212, 1)), "professions first, then the most dropped; a passed one is not taken");
		final long day = 86_400_000L;
		ok(AiAgentQuests.open(null, 0, 0, day) && AiAgentQuests.open(State.DRAFT, 0, day, day), "a new one is open");
		ok(!AiAgentQuests.open(State.TRIAL, 1, 0, day * 9) && !AiAgentQuests.open(State.READY, 1, 0, day * 9) && !AiAgentQuests.open(State.APPROVED, 1, 0, day * 9) && !AiAgentQuests.open(State.REJECTED, 1, 0, day * 9), "what is tried, ready, approved or rejected is left alone");
		ok(!AiAgentQuests.open(State.DRAFT, 1, day, day + 1000) && !AiAgentQuests.open(State.DRAFT, 99, 0, day * 99), "a failed one - later, and not for ever");
	}

	private static void files() throws Exception
	{
		Files.writeString(Path.of("data", "scripts", "quests", "Q00212_Test.java"), "class A\n{\n\tif (!hasEquipped(OLD_KNIGHT_SWORD))\n\t{\n\t}\n}\n");
		Files.writeString(Path.of("outside.txt"), "hidden-word");
		Files.writeString(Path.of("data", "scripts", "a.ini"), "hidden-word");
		ok(AiAgentFiles.read("scripts/quests/Q00212_Test.java", 1).contains("OLD_KNIGHT_SWORD"), "reads a script");
		ok(AiAgentFiles.find("old_knight", "scripts/quests").contains("Q00212_Test.java"), "finds in the scripts: " + AiAgentFiles.find("old_knight", "scripts/quests"));
		ok(AiAgentFiles.list("scripts/quests").contains("Q00212_Test.java"), "lists a folder");
		for (String out : List.of("scripts/../../outside.txt", "../outside.txt", "outside.txt", "C:/Windows/win.ini", "config/Server.ini", "/etc/passwd", "scripts/../../../../../../server/game/config/Player.ini"))
		{
			ok((AiAgentFiles.resolve(out) == null) && !AiAgentFiles.read(out, 1).contains("hidden-word"), "outside of its folders: " + out);
		}
		ok(!AiAgentFiles.read("scripts/a.ini", 1).contains("hidden-word") && !AiAgentFiles.find("hidden-word", "scripts").contains("a.ini"), "settings files are not read even inside");
	}

	private static void gm()
	{
		for (String no : List.of("ban Kiran", "kick Kiran", "changelvl 100", "server_shutdown 1", "aibot wipe", "script_load x", "jail Kiran", "setconfig a b"))
		{
			ok(AiPowers.denied(AiPowers.normalizeCommand(no)), "never: " + no);
		}
		ok(!AiPowers.denied(AiPowers.normalizeCommand("ride_wyvern")) && !AiPowers.denied(AiPowers.normalizeCommand("//ride_wyvern")), "the owner's wyvern is not forbidden");
		final String no = AiAgentGm.gm(null, AiAgentRun.Right.HONEST, "", "", null, "ride_wyvern", "");
		ok(no.startsWith("не вышло"), "an ordinary bot has no GM commands");
		ok(AiAgentGm.gm(null, AiAgentRun.Right.LAB, "", "", null, "announce hello", "").startsWith("не вышло"), "the test character - only about itself");
		ok(AiAgentGm.gm(null, AiAgentRun.Right.LAB, "", "", null, "kill", "").contains("slay") && AiAgentGm.slay(AiAgentRun.Right.HONEST, null, "x").startsWith("не вышло"), "the kill by hand - the test character's own");
		ok(AiAgentGm.slay(AiAgentRun.Right.OWNER, null, "x").startsWith("не вышло"), "the owner's kills go by the powers");
	}

	private static void words()
	{
		final Object s = AiData.parseJson(AiAgent.SCHEMA);
		ok((s != null) && (AiData.getList(s, "required").size() == 7), "the schema of the answer is whole");
		for (String verb : List.of("look", "bag", "quest", "dialog", "npc", "item", "web", "read", "find", "go", "talk", "press", "wear", "use", "attack", "hunt", "skill", "say", "whisper", "wait", "wayback"))
		{
			ok(AiAgent.COMMANDS.contains(verb), "the model is told of " + verb);
		}
	}

	private static void outcomes()
	{
		ok(AiAgentRun.failed("не вышло: дороги нет") && AiAgentRun.failed("нет такой кнопки"), "a failure");
		ok(!AiAgentRun.failed("дошёл, сейчас 1,2,3") && !AiAgentRun.failed("\n12: // here: не трогать") && !AiAgentRun.failed("Dustin говорит\nурок: не спеши"), "a page read is not a failure, whatever its words");
	}

	private static String read(Path root, String file) throws Exception
	{
		return Files.readString(root.resolve("src/aibots/" + file)).replace("\r\n", "\n");
	}

	private static void sources(Path root) throws Exception
	{
		final String quest = read(root, "AiQuest.java");
		ok(quest.contains("AiAgentGuides.step(_bot.getName(), plan, cond)") && !quest.contains("= plan.step(cond);"), "the engine walks by the guide");
		ok(quest.contains("AiAgentGuides.passed(") && quest.contains("AiAgentGuides.failed("), "the engine tells what came of it");
		ok(quest.contains("new AiAgentRun(_bot, \"\", \"\", plan.id(), AiAgentRun.Right.HONEST)"), "a guide's commands in a live bot - only a player's");
		final String bot = read(root, "AiBot.java");
		final int agent = bot.indexOf("AiAgent.tick(this, p)");
		ok((agent > 0) && (agent < bot.indexOf("// Companion (09.12, owner quiz): on service the business")), "the agent holds the body before the bot's own business");
		final String raid = read(root, "AiRaid.java");
		for (String w : List.of("AiAgentRaid.begins(r)", "AiAgentRaid.ended(r, won, why)", "AiAgentRaid.mayRebuff(", "AiAgentRaid.healLine(", "AiAgentRaid.focus(r, boss)", "AiAgentRaid.penalty(squad, b)"))
		{
			ok(raid.contains(w), "the raid asks: " + w);
		}
		ok(raid.split("AiAgentRaid\\.stepOut\\(", -1).length == 3, "healers and damage step out of the aura");
		final String hands = read(root, "AiHands.java");
		ok(hands.contains("if (AiCloud.agentOn())") && hands.contains("AiAgent.stop(bot, why)"), "a request goes to the agent, an order stops it");
		final String run = read(root, "AiAgentRun.java") + read(root, "AiAgentGm.java") + read(root, "AiAgentQuests.java");
		ok(run.contains("обычному боту телепорт ГМа не положен") && run.contains("в run только команды обычного игрока"), "no teleport and no GM command in a guide");
		ok(!run.contains("ProcessBuilder") && !run.contains("Runtime.getRuntime") && !run.contains("javax.tools"), "no code is run");
		final String console = read(root, "AiConsole.java");
		ok(console.contains("case AGENT_PATH -> agent(body)") && console.contains("SIGNS_OPEN_PATH, AGENT_PATH"), "the page's path");
		final String html = read(root, "web/ai.html");
		final String js = read(root, "web/ai.js");
		for (String id : List.of("agentState", "agentNow", "agentQuest", "agentWant", "agentOut", "agentGuides", "agentQueue", "agentRows"))
		{
			ok(html.contains("id=\"" + id + "\"") && js.contains("$('" + id + "')"), "the page has " + id);
		}
		ok(html.contains("data-ini=\"CloudAgent\"") && html.contains("data-ini=\"CloudAgentSteps\""), "the settings of the agent");
		ok(read(root, "AiLife.java").contains("\"CloudAgent = true\"") && read(root, "AiCloudSettings.java").toLowerCase().contains("cloudagentsteps"), "the keys of life.ini");
		ok(read(root, "AiAgent.java").contains("AiTutor.withoutLiveNames(user.toString())"), "names of live players do not leave");
	}
}
