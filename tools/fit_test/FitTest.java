package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** ADR-0090 harness: the pure rules of the companion's fit, the said name, the raid gathering / end / young boss, the waiting trip. */
public final class FitTest
{
	private static int _ok;
	private static int _bad;

	private static void check(String name, boolean ok)
	{
		if (ok)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAIL: " + name);
		}
	}

	private static String src(String dir, String file) throws Exception
	{
		return Files.readString(Path.of(dir, file), StandardCharsets.UTF_8);
	}

	public static void main(String[] args) throws Exception
	{
		// --- ADR-0090: the echo guard of the memory (the notes of the run 20.12) and the plain line of an outcome
		final String n1 = "Я вспомнил, что с тобой в бойне — не ушёл в тени, как другие. Меня не убивают, но не держу в тени.";
		final String n2 = "Я запомнил, что Admin не ушёл в тени, как другие, и что с ним в бойне — не ушёл в тени, как другие.";
		final String n3 = "Я вспомнил, что с Admin в бойне — не ушёл в тени, как другие. Он не Пробуждённый, но заботится о бойне, и я не убью его, не держу в тени.";
		final String n4 = "Я запомнил, что Admin не Пробуждённый, но заботится о бойне, и что он не ушёл в тени, как другие.";
		check("echo: a looped note", AiEcho.loops(n2) && !AiEcho.loops(n1) && !AiEcho.loops(n4));
		check("echo: an ordinary line does not loop", !AiEcho.loops("Он дал мне адену и ушёл в город, а я остался у ворот ждать его до вечера.") && !AiEcho.loops("") && !AiEcho.loops(null));
		check("echo: two notes with the same phrase", AiEcho.echoes(n1, n3) && AiEcho.echoes(n3, n4) && AiEcho.echoes("напал на меня без причины", "Напал на меня без причины."));
		check("echo: different notes stay", !AiEcho.echoes("напал на моего друга Radard", "напал на моего друга Jarmund") && !AiEcho.echoes("подарил 10000 Adena", "подарил 500000 Adena") && !AiEcho.echoes("дал поносить Elven Ring", "дал поносить Elven Necklace") && !AiEcho.echoes("", "x"));
		check("echo: the owner's six notes become one, the newest", AiEcho.distinct(java.util.List.of(n1, n2, n3, n4, n2, n2)).equals(java.util.List.of(n4)));
		final String v = "Я запомнил, что Valerie не сдается, но не уважает меня. Она просит, что я не могу дать, и это не изменило моего мнения.";
		check("echo: repeats collapse, another note stays, the order kept", AiEcho.distinct(java.util.List.of(v, v, "подарил 10000 Adena", v + " Но теперь я вижу, что она готова к боям.")).equals(java.util.List.of("подарил 10000 Adena", v + " Но теперь я вижу, что она готова к боям.")));
		check("echo: a new note next to the kept", AiEcho.fresh("подарил 500000 Adena", java.util.List.of("подарил 10000 Adena", v)) && !AiEcho.fresh(v, java.util.List.of(v)) && !AiEcho.fresh(n2, java.util.List.of()) && !AiEcho.fresh(" ", java.util.List.of()));
		check("plain: the word for the model is not said", AiEcho.plain("Valerie дал тебе трейдом: 10000 Adena (подарок). Поблагодари его").equals("Valerie дал тебе трейдом: 10000 Adena (подарок)."));
		check("plain: a capital and a full stop", AiEcho.plain("не напал на Orard: это свой (пати, клан или альянс), по своим не бью").equals("Не напал на Orard: это свой (пати, клан или альянс), по своим не бью."));
		check("plain: a finished line as it is, nothing left - empty", AiEcho.plain("Я иду к тебе!").equals("Я иду к тебе!") && AiEcho.plain("Скажи ему спасибо.").isEmpty() && AiEcho.plain(null).isEmpty());
		final String echoDir = args.length > 1 ? args[1] : "src/aibots";
		final String mgr = src(echoDir, "AiBotManager.java");
		check("wiring: the gift is thanked for in the bot's own words", mgr.contains("\"Спасибо за подарок: \" + gift + \".\"") && mgr.contains("report(bot, requester, channel, channelName, room, privateTo, outcome, AiEcho.plain(outcome), false);"));
		check("wiring: the report falls back to the plain line", src(echoDir, "AiLlm.java").contains("onDone.accept((say == null) || say.isBlank() ? fallback : say);") && !src(echoDir, "AiLlm.java").contains("? outcome : say"));
		check("wiring: notes pass the echo guard on the way in and when read", src(echoDir, "AiPersona.java").contains("AiEcho.fresh(cut, r.notes)") && src(echoDir, "AiPersona.java").contains("AiEcho.distinct(notes)"));
		check("wiring: a memory that was not kept is not remembered", src(echoDir, "AiLife.java").contains("final boolean kept = p.adjust(other, aff, trust, mem);") && src(echoDir, "AiLife.java").contains("Прежние записи не повторяй"));
		check("wiring: merchants of an item are found once per KB load", src(echoDir, "AiKb.java").contains("_sellers.computeIfAbsent(itemId, AiKb::findSellers).clone()") && src(echoDir, "AiKb.java").contains("_sellers = new java.util.concurrent.ConcurrentHashMap<>(); // After the data"));

		// --- the complement of the owner's role
		check("mage owner -> Temple Knight", AiCompanionFit.auto(AiCareer.Role.NUKER) == 20);
		check("archer owner -> Temple Knight", AiCompanionFit.auto(AiCareer.Role.ARCHER) == 20);
		check("melee owner -> Elven Elder", AiCompanionFit.auto(AiCareer.Role.MELEE) == 30);
		check("dwarf owner -> Elven Elder", AiCompanionFit.auto(AiCareer.Role.SPOILER) == 30);
		check("tank owner -> Spellsinger", AiCompanionFit.auto(AiCareer.Role.TANK) == 27);
		check("healer owner -> Silver Ranger", AiCompanionFit.auto(AiCareer.Role.HEALER) == 24);
		check("buffer owner -> Silver Ranger", AiCompanionFit.auto(AiCareer.Role.BUFFER) == 24);
		check("role of Sorcerer", AiCareer.roleOfClass(12) == AiCareer.Role.NUKER);
		check("role of Knight (1st) = tank", AiCareer.roleOfClass(4) == AiCareer.Role.TANK);
		check("role of Human Fighter (base) = melee", AiCareer.roleOfClass(0) == AiCareer.Role.MELEE);
		check("role of Cardinal (3rd) = healer", AiCareer.roleOfClass(97) == AiCareer.Role.HEALER);
		for (int c : new int[] { 20, 30, 27, 24 })
		{
			check("the complement " + c + " is an elven 2nd profession", (AiCareer.baseOf(c) == 18) || (AiCareer.baseOf(c) == 25));
		}
		// --- what she should be, when a rebirth is due
		check("new owner, no word: the complement", AiCompanionFit.want("admin", "Valerie", -1, 30, 20) == 30);
		check("same owner, no word: what she is", AiCompanionFit.want("valerie", "Valerie", -1, 30, 20) == 20);
		check("the word wins", AiCompanionFit.want("valerie", "Valerie", 27, 30, 20) == 27);
		check("first owner (no fit): the complement", AiCompanionFit.want("", "Admin", -1, 20, 20) == 20);
		check("new owner below her: rebirth", AiCompanionFit.rebornDue("admin", "Valerie", 20, 20, 64, 35));
		check("new owner above her: no rebirth", !AiCompanionFit.rebornDue("admin", "Valerie", 20, 20, 35, 64));
		check("same owner fell a level: no rebirth", !AiCompanionFit.rebornDue("admin", "Admin", 20, 20, 64, 63));
		check("another class: rebirth", AiCompanionFit.rebornDue("admin", "Admin", 27, 20, 64, 64));
		check("new owner, equal level, same class: none", !AiCompanionFit.rebornDue("admin", "Valerie", 20, 20, 35, 35));
		// --- the owner's word
		check("«стань spellsinger»", AiCompanionFit.wordClass("стань spellsinger") == 27);
		check("«будь хилом»", AiCompanionFit.wordClass("будь хилом") == 30);
		check("«стань танком»", AiCompanionFit.wordClass("стань танком") == 20);
		check("«переродись в некроманта»", AiCompanionFit.wordClass("переродись в некроманта") == 13);
		check("«смени класс на шиллен элдер»", AiCompanionFit.wordClass("смени класс на шиллен элдер") == 43);
		check("«стань дестром»", AiCompanionFit.wordClass("стань дестром") == 46);
		check("«become a silver ranger»", AiCompanionFit.wordClass("become a silver ranger") == 24);
		check("«стань бишопом пожалуйста»", AiCompanionFit.wordClass("стань бишопом пожалуйста") == 16);
		check("«сама выбери класс»", AiCompanionFit.wordClass("сама выбери класс") == AiCompanionFit.AUTO_WORD);
		check("«стань кем хочешь»", AiCompanionFit.wordClass("стань кем хочешь") == AiCompanionFit.AUTO_WORD);
		for (String plain : new String[] { "будь осторожна", "стань рядом", "стань 35 уровнем", "привет", "бей его", "сама выбери", "иди ко мне", "хил меня", "я маг", "как хочешь" })
		{
			check("not an order: «" + plain + "»", AiCompanionFit.wordClass(plain) == AiCompanionFit.NO_WORD);
		}
		check("class name", "Silver Ranger".equals(AiCompanionFit.className(24)));
		// --- the name said aloud
		check("«Привет, Клод» names Claude", AiNameMatch.mentions("Привет, Клод", "Claude", false));
		check("«Клода позови» names Claude", AiNameMatch.mentions("Клода позови", "Claude", false));
		check("«клоун» is not Claude", !AiNameMatch.mentions("клоун пришёл", "Claude", false));
		check("«Claude» exact", AiNameMatch.mentions("Claude, привет", "Claude", false));
		check("«Берира» still Berira", AiNameMatch.mentions("Берира, привет", "Berira", false));
		check("said(klaude) = klod", "klod".equals(AiNameMatch.said("klaude")));
		check("said keeps a name without au / mute e", "berira".equals(AiNameMatch.said("berira")));
		// --- the gathering counted from the call
		final long late = AiRaidGather.GATHER_MS + 1;
		check("called 9, left 5, 3 here, time up: waits on (ADR-1007), FAIL after 15 min", (AiRaidGather.rule(3, 5, 9, 1, late, false, false, true, true) == AiRaidGather.Go.WAIT) && (AiRaidGather.rule(3, 5, 9, 1, AiRaidGather.LONG_GATHER_MS + 1, false, false, true, true) == AiRaidGather.Go.FAIL));
		check("called 9, left 7, all 7 here: GO at once", AiRaidGather.rule(7, 7, 9, 1, 1000, false, false, true, true) == AiRaidGather.Go.GO);
		check("called 9, left 5, all 5 here early: WAIT (a seat may be taken)", AiRaidGather.rule(5, 5, 9, 1, 1000, false, false, true, true) == AiRaidGather.Go.WAIT);
		check("called 9, 7 of 9 here, time up: GO", AiRaidGather.rule(7, 9, 9, 1, late, false, false, true, true) == AiRaidGather.Go.GO);
		check("called 9, 6 of 9 here, time up: waits on (ADR-1007), FAIL after 15 min", (AiRaidGather.rule(6, 9, 9, 1, late, false, false, true, true) == AiRaidGather.Go.WAIT) && (AiRaidGather.rule(6, 9, 9, 1, AiRaidGather.LONG_GATHER_MS + 1, false, false, true, true) == AiRaidGather.Go.FAIL) && (AiRaidGather.rule(7, 9, 9, 1, (10 * 60_000L), false, false, true, true) == AiRaidGather.Go.GO));
		check("the old signature = called is full", AiRaidGather.rule(8, 9, 1, 1000, false, false, true, true) == AiRaidGather.Go.WAIT);
		check("no tank: FAIL", AiRaidGather.rule(9, 9, 9, 1, 1000, false, false, false, true) == AiRaidGather.Go.FAIL);
		// --- a beaten raid
		check("1 of 7 at the boss: thin from now", AiRaidGather.thinSince(0, 1, 7, false, 5000) == 5000);
		check("still thin: the first moment kept", AiRaidGather.thinSince(5000, 2, 7, false, 9000) == 5000);
		check("4 of 8: not thin", AiRaidGather.thinSince(5000, 4, 8, false, 9000) == 0);
		check("an epic is not counted", AiRaidGather.thinSince(0, 1, 18, true, 5000) == 0);
		check("thin 3 minutes: beaten", AiRaidGather.beaten(5000, 5000 + AiRaidGather.THIN_MS));
		check("thin 2 minutes: not yet", !AiRaidGather.beaten(5000, 5000 + 120_000));
		check("not thin: not beaten", !AiRaidGather.beaten(0, 999_999_999L));
		// --- a young boss
		check("boss 23 for the average 25: too strong (run 20.12)", !AiRaidGather.bossFits(23, 25.0));
		check("boss 23 for the average 28: fits", AiRaidGather.bossFits(23, 28.0));
		check("ADR-1011 (owner quiz 01.01.2027; was: 45 for 44 fits): boss 45 for the average 47 - no, for 48 - fits", !AiRaidGather.bossFits(45, 44.0) && !AiRaidGather.bossFits(45, 47.0) && AiRaidGather.bossFits(45, 48.0));
		check("member 25, boss 23: too low", !AiRaidGather.memberFits(25, 23, true, 1));
		check("member 26 with D, boss 23: fits", AiRaidGather.memberFits(26, 23, true, 1));
		check("damage dealer without a grade: no", !AiRaidGather.memberFits(30, 23, true, 0));
		check("healer without a grade: fits", AiRaidGather.memberFits(30, 23, false, 0));
		check("ADR-1011 (was: member 36 fits a boss of 45): every member 3 levels above the boss - 47 no, 48 fits", !AiRaidGather.memberFits(36, 45, true, 0) && !AiRaidGather.memberFits(47, 45, true, 2) && AiRaidGather.memberFits(48, 45, true, 2));
		check("ADR-1007: a plain boss - a squad from 6 bots, an epic - the full 9", (AiRaidGather.SMALL_SQUAD == 6) && (AiRaidGather.minSeats(9, false) == 6) && (AiRaidGather.minSeats(8, false) == 6) && (AiRaidGather.minSeats(9, true) == 9));
		check("ADR-1007: a squad of 6 takes a boss of its average level, not one above", AiRaidGather.smallSquadFits(6, 9, 55, 55.0) && !AiRaidGather.smallSquadFits(6, 9, 56, 55.0) && AiRaidGather.smallSquadFits(9, 9, 56, 55.0));
		check("ADR-1007: 6 at the rally at least - a squad of 6 goes only whole; 9 with 7, 18 with 14 as before", (AiRaidGather.need(6, 1) == 6) && (AiRaidGather.need(9, 1) == 7) && (AiRaidGather.need(18, 2) == 14) && (AiRaidGather.need(4, 1) == 4));
		check("ADR-1007: 6 of 6 - at once; 5 of 6 - waits 15 min (LONG_GATHER_MS), then called off", (AiRaidGather.LONG_GATHER_MS == (15 * 60_000L)) && (AiRaidGather.rule(6, 6, 6, 1, 1000, false, false, true, true) == AiRaidGather.Go.GO) && (AiRaidGather.rule(5, 6, 6, 1, AiRaidGather.GATHER_MS + 1, false, false, true, true) == AiRaidGather.Go.WAIT) && (AiRaidGather.rule(5, 6, 6, 1, AiRaidGather.LONG_GATHER_MS + 1, false, false, true, true) == AiRaidGather.Go.FAIL) && (AiRaidGather.rule(5, 5, 6, 1, AiRaidGather.LONG_GATHER_MS + 1, false, false, true, true) == AiRaidGather.Go.FAIL));
		final int[] none = {0, 0, 0, 0, 0};
		final int[] dSet = {1, 1, 1, 1, 1};
		final int[] cMost = {2, 2, 2, 1, 0};
		final int[] cTwo = {2, 2, 1, 1, 1};
		final int[] empty = {-1, -1, -1, -1, -1};
		check("ADR-1007 gear: a healer, a buffer, a summoner go in anything", AiRaidGather.gearFits(3, false, true, -1, none, empty, true, true, 0));
		check("ADR-1011 gear (was: any armor): a damage dealer - the weapon and the body armor of the boss's grade", AiRaidGather.gearFits(2, false, false, 2, cTwo, empty, false, true, 3) && !AiRaidGather.gearFits(2, false, false, 2, none, empty, false, true, 3) && !AiRaidGather.gearFits(2, false, false, 2, new int[] {2, 1, 2, 2, 2}, empty, false, true, 3) && !AiRaidGather.gearFits(2, false, false, 1, cMost, cMost, false, false, 3));
		check("ADR-1011 gear (was: its weapon is not asked): the tank - the weapon, the body and most of the armor of the grade", AiRaidGather.gearFits(2, true, false, 2, cMost, empty, false, false, 3) && !AiRaidGather.gearFits(2, true, false, 0, cMost, empty, false, false, 3) && !AiRaidGather.gearFits(2, true, false, 2, cTwo, empty, false, false, 3) && !AiRaidGather.gearFits(2, true, false, 2, new int[] {2, 1, 2, 2, 2}, empty, false, false, 3) && !AiRaidGather.gearFits(2, true, false, 2, dSet, empty, false, false, 6));
		check("ADR-1007 gear: the tank 4+ levels above a boss with guards - armor one grade lower (ADR-1011: the weapon of the grade)", AiRaidGather.gearFits(2, true, false, 2, dSet, empty, true, false, 4) && !AiRaidGather.gearFits(2, true, false, 2, dSet, empty, true, false, 3) && !AiRaidGather.gearFits(2, true, false, 2, none, empty, true, false, 6) && !AiRaidGather.gearFits(2, true, false, 1, dSet, empty, true, false, 4) && AiRaidGather.udOpening(true, 4) && !AiRaidGather.udOpening(false, 9) && !AiRaidGather.udOpening(true, 3));
		check("ADR-1007 gear: a boss that hits with magic - the tank's jewels of the grade, one lower 5+ levels above", !AiRaidGather.gearFits(2, true, false, 2, cMost, dSet, false, true, 4) && AiRaidGather.gearFits(2, true, false, 2, cMost, cMost, false, true, 4) && AiRaidGather.gearFits(2, true, false, 2, cMost, dSet, false, true, 5) && !AiRaidGather.gearFits(2, true, false, 2, cMost, empty, false, true, 5));
		check("ADR-1007 gear: a boss below 40 asks no grade", AiRaidGather.gearFits(0, true, false, -1, empty, empty, true, true, 0));
		// --- a trip waiting in a party
		check("not waiting yet", !AiTrip.partyWaitOver(0, 10_000_000L));
		check("waited 1 minute", !AiTrip.partyWaitOver(1000, 61_000));
		check("waited over 2 minutes: dropped", AiTrip.partyWaitOver(1000, 1000 + AiTrip.PARTY_WAIT_MS + 1));
		// --- the wiring by the text of the sources
		final String dir = args.length > 1 ? args[1] : "src/aibots";
		final String service = src(dir, "AiCompanionService.java");
		check("the round asks the fit before the level", service.contains("AiCompanionFit.round(bot, me, boss)") && (service.indexOf("AiCompanionFit.round(bot, me, boss)") < service.indexOf("AiCompanionBody.levelTo(bot, me")));
		check("the owner's word before the model", src(dir, "AiCompanionOrders.java").contains("AiCompanionFit.heard(bot, me, speaker, text)"));
		final String body = src(dir, "AiCompanionBody.java");
		check("the rebirth is Claude's on service only", body.contains("static String reborn(") && body.contains("!AiCompanion.gifted(bot)"));
		check("the rebirth forgets the kit and marks the owner", body.contains("AiCompanionFit.leaving(old, fitOwner)") && src(dir, "AiCompanionFit.java").contains("AiCompanionKit.forget(old)"));
		final String raid = src(dir, "AiRaid.java");
		check("a failed raid leaves its parties", raid.contains("if (cancelled || !won)"));
		check("the bar from the call", raid.contains("r.calledSize = r.roles.size();") && raid.contains("Math.max(full, r.calledSize)"));
		check("the guards first", raid.contains("m.getLeader() == boss"));
		check("the young boss gate in the choice and in the member", raid.contains("AiRaidGather.bossFits(b.getLevel(), avg)") && raid.contains("AiRaidGather.memberFits("));
		final int slots = raid.indexOf("private static final int[] SET_SLOTS =");
		final String set = slots < 0 ? "" : raid.substring(slots, raid.indexOf("};", slots));
		check("ADR-1007: the outfit grade (the clan's strength) - the weapon and the armor, not the jewels; the gate itself by the role", set.contains("PAPERDOLL_RHAND") && set.contains("PAPERDOLL_CHEST") && set.contains("PAPERDOLL_FEET") && !set.contains("PAPERDOLL_NECK") && !set.contains("EAR") && !set.contains("FINGER") && raid.contains("return AiRaidGather.gearFits(need, role == Role.TANK, free,") && raid.contains("(AiTactics.role(p) == AiTactics.Role.SUMMONER)") && raid.contains("AiRaidGather.udOpening(AiRaidGuards.hasGuards(r.bossId), me.getLevel() - r.bossLevel)"));
		check("ADR-1007: the squad from minSeats, a small one only on a boss of its level, the Destroyers before the buffers", raid.contains("(picked.size() >= minSeats)") && raid.contains("AiRaidGather.minSeats(seats(r), epic)") && raid.contains("!AiRaidGather.smallSquadFits(sq.size(), seats(r), boss.getLevel(), avg)") && (raid.indexOf("need.put(Role.DESTROYER, 2);") > 0) && (raid.indexOf("need.put(Role.DESTROYER, 2);") < raid.indexOf("need.put(Role.BUFFER, 2);")));
		check("a live member's word before the leader's target", src(dir, "AiHunt.java").contains("AiAssist.giver(me)"));
		check("the party chat word of any live member", src(dir, "AiAssist.java").contains("(type != ChatType.GENERAL)"));
		check("a trip does not wait in a party for ever", src(dir, "AiTrip.java").contains("partyWaitOver(_partyWaitSince, now)"));
		System.out.println(_bad == 0 ? "FIT TEST ALL OK (" + _ok + ")" : "FIT TEST FAILED " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}
}
