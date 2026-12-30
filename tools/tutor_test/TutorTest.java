package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.aibots.AiRaidReview.Cause;
import org.l2jmobius.gameserver.aibots.AiRaidReview.Facts;
import org.l2jmobius.gameserver.aibots.AiRaidReview.Fix;
import org.l2jmobius.gameserver.aibots.AiRaidReview.Plan;

/** ADR-0091: the pure rules of the raid review and of the cloud tutor. */
public final class TutorTest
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
			review();
			lessons();
			tutor();
			money();
			models();
			sources(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			_bad++;
		}
		System.out.println(_bad == 0 ? "TUTOR TEST ALL OK, " + _ok : "TUTOR TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	private static void review()
	{
		// The run of 21.12: Sukar Wererat Chief 21 - 8 of 9 dead in 60 s, the guards on the mages, the healers among the first.
		final Facts sukar = new Facts(9, 8, 60, 85, 2, 2, 90, 80, 1, -1);
		final Set<Cause> c = AiRaidReview.causes(sukar);
		ok(c.equals(EnumSet.of(Cause.GUARDS_LOOSE, Cause.HEALERS_FELL, Cause.CRUSHED, Cause.LATE_RETREAT)), "Sukar: " + c);
		final Set<Fix> f = AiRaidReview.fixes(c);
		ok(f.containsAll(List.of(Fix.SECOND_TANK, Fix.GUARDS_FIRST, Fix.WAIT_TANK, Fix.MORE_HEALERS, Fix.STRONGER_SQUAD, Fix.RETREAT_EARLY)), "its changes: " + f);
		final Plan p = AiRaidReview.change(AiRaidReview.BASE, f, 9);
		ok(p.equals(new Plan(3, 2, 7000, 90, 4, 1, false)), "its plan: " + p);
		ok(AiRaidReview.causes(new Facts(9, 5, 300, 70, 0, 0, 90, -1, 0, 200)).equals(EnumSet.of(Cause.LOW_DAMAGE, Cause.NO_MANA)), "a long fight without mana");
		ok(AiRaidReview.causes(new Facts(9, 3, 100, 40, 0, 0, 30, -1, 0, -1)).equals(EnumSet.of(Cause.BOSS_LOOSE)), "the boss off the tank");
		ok(AiRaidReview.causes(new Facts(9, 2, 90, 40, 0, 0, -1, -1, 0, -1)).isEmpty(), "nothing seen - no cause made up");
		ok(AiRaidReview.fixes(EnumSet.noneOf(Cause.class)).equals(Set.of(Fix.KEEP)), "no cause - the plan stays");
		for (Cause x : Cause.values())
		{
			ok(!AiRaidReview.fixes(EnumSet.of(x)).contains(Fix.KEEP), x + " has a change");
		}
		// Bounds: any changes many times over.
		Plan q = AiRaidReview.BASE;
		Plan down = AiRaidReview.BASE;
		for (int i = 0; i < 20; i++)
		{
			q = AiRaidReview.change(q, EnumSet.of(Fix.SECOND_TANK, Fix.MORE_HEALERS, Fix.WAIT_TANK, Fix.FULL_MANA, Fix.FIGHT_ON, Fix.BOSS_FIRST, Fix.STRONGER_SQUAD), 9);
			down = AiRaidReview.change(down, EnumSet.of(Fix.RETREAT_EARLY), 9);
		}
		ok(q.equals(new Plan(3, 2, 13_000, 90, 7, 4, true)), "the upper bounds: " + q);
		ok(down.retreatDead() == 3, "the retreat is not under 3 dead: " + down);
		ok(AiRaidReview.change(q, EnumSet.of(Fix.KEEP), 9).equals(q), "KEEP keeps");
		// The retreat.
		ok(!AiRaidReview.retreats(AiRaidReview.BASE, 4, 9, 80) && AiRaidReview.retreats(AiRaidReview.BASE, 5, 9, 80), "half of nine is five");
		ok(AiRaidReview.retreats(p, 4, 9, 80) && !AiRaidReview.retreats(p, 3, 9, 80), "the plan's number of dead");
		ok(!AiRaidReview.retreats(p, 8, 9, 25), "the boss is nearly done - it is finished");
		ok(!AiRaidReview.retreats(AiRaidReview.BASE, 1, 2, 80), "two people do not retreat by count");
		// Worse, penalty.
		ok(!AiRaidReview.worse(-1, 100) && !AiRaidReview.worse(60, 75) && AiRaidReview.worse(60, 76), "worse by more than 15 %");
		ok(AiRaidReview.penalty(p, 20, 20.5) == 5, "too strong: the others first");
		ok(AiRaidReview.penalty(p, 20, 21) == 0, "the squad has grown - it is open again (never closed)");
		ok(AiRaidReview.penalty(AiRaidReview.BASE, 20, 1) == 0, "no lesson - no penalty");
		// The model's words.
		ok(AiRaidReview.parse(List.of("boss_first", "fight_on", "FULL_MANA", "nonsense", "keep", "second_tank"), f).equals(Set.of(Fix.FULL_MANA)), "the model does not undo what the code counted and adds only its list");
		ok(AiRaidReview.parse(List.of("boss_first"), Set.of(Fix.FULL_MANA)).equals(Set.of(Fix.BOSS_FIRST)), "a change of its own");
		final List<String[]> talk = AiRaidReview.talk(List.of(Map.of("who", "orard", "say", "Охрана порвала магов"), Map.of("who", "Чужой", "say", "привет"), Map.of("who", "Mira", "say", " ")), List.of("Orard", "Mira"));
		ok((talk.size() == 1) && talk.get(0)[0].equals("Orard"), "only those who were there speak");
	}

	private static void lessons() throws Exception
	{
		ok(AiRaidReview.plan(1, 2).equals(AiRaidReview.BASE), "no lesson - the base plan");
		ok(AiRaidReview.note(1, 2).isEmpty() && (AiRaidReview.penalty(1, 2, 20) == 0), "no lesson - no note");
		AiRaidReview.wipe();
		ok(Files.exists(AiRaidReview.FILE) && Files.readString(AiRaidReview.FILE).contains("\"format\""), "the file has its format");
		Files.writeString(AiRaidReview.FILE, "{\"format\":1,\"lessons\":[{\"clan\":7,\"boss\":9,\"plan\":{\"healers\":9,\"tanks\":2,\"waitMs\":7000,\"manaPct\":85,\"retreatDead\":4,\"margin\":2,\"bossFirst\":true},\"before\":null,\"tries\":2,\"wins\":0,\"lastPct\":70,\"avg\":24.5,\"lesson\":\"держать охрану\",\"at\":1}]}");
		final var loaded = AiRaidReview.class.getDeclaredField("_loaded");
		loaded.setAccessible(true);
		loaded.set(null, false);
		ok(AiRaidReview.plan(7, 9).equals(new Plan(3, 2, 7000, 90, 4, 2, true)), "a lesson of 85 % is lifted to 90; read after a restart, held in the bounds: " + AiRaidReview.plan(7, 9));
		ok(AiRaidReview.note(7, 9).contains("держать охрану") && (AiRaidReview.penalty(7, 9, 25) > 0), "its note and penalty");
		loaded.set(null, false);
		Files.writeString(AiRaidReview.FILE, "{broken");
		AiRaidReview.wipe();
		loaded.set(null, false);
		Files.writeString(AiRaidReview.FILE, "{\"format\":2}");
		ok(AiRaidReview.plan(7, 9).equals(AiRaidReview.BASE) && Files.exists(AiRaidReview.FILE.resolveSibling("raid_lessons.json.bad")), "another format - kept aside, the lessons start anew");
	}

	private static void tutor()
	{
		ok(AiTutor.hide("Vasya позвал бота. vasya, Vasyatka и Вася!", List.of("Vasya", "Вася")).equals("Игрок позвал бота. Игрок, Vasyatka и Игрок!"), "live names hidden: " + AiTutor.hide("Vasya позвал бота. vasya, Vasyatka и Вася!", List.of("Vasya", "Вася")));
		ok(AiTutor.pick(List.of("pull_one", "PULL_ONE", "give_adena", "nothing", "safer_zone", "ask_party"), List.of(), false).equals(List.of(AiTutor.Fix.PULL_ONE, AiTutor.Fix.SAFER_ZONE)), "two measures of the list");
		ok(AiTutor.pick(List.of("pull_one", "safer_zone"), List.of(AiTutor.Fix.PULL_ONE), false).equals(List.of(AiTutor.Fix.SAFER_ZONE)), "one that did not help is not taken again");
		ok(!AiTutor.ask(AiTutor.Topic.DEATH, "Bot", "t", "u", "{}", 10, x -> ok(false, "answered while the cloud is off")), "the cloud is off - not taken");
		ok(AiTutor.pick(List.of("take_control"), List.of(), false).isEmpty() && (AiTutor.pick(List.of("take_control"), List.of(), true).size() == 1), "a bot is led only for a stuck quest");
		ok(!AiTutor.worth(true, 0) && !AiTutor.worth(true, 1) && AiTutor.worth(true, 2) && AiTutor.worth(false, 0), "the obvious - the code twice, then the cloud");
		ok(AiCoach.dungeonReady(30, 1, 300, 20) && !AiCoach.dungeonReady(30, 0, 5000, 50) && !AiCoach.dungeonReady(30, 1, 0, 50) && !AiCoach.dungeonReady(30, 1, 300, 5), "alone into a dungeon with a D weapon, shots, potions");
		ok(AiCoach.dungeonReady(56, 2, 300, 20) && !AiCoach.dungeonReady(45, 1, 300, 20), "C is enough above 52, D is not at 45");
		ok(AiTutorDrive.refusal("give", "", false) != null, "giving away is not on the list");
		ok(AiTutorDrive.refusal("attack", "Vasya", true) != null, "no player is attacked");
		ok(AiTutorDrive.refusal("use_skill", "Vasya", true) != null, "no skill on a player");
		ok(AiTutorDrive.refusal("go_to", "Vasya", true) == null, "walking to a player is allowed");
		for (AiGoals.Action a : List.of(AiGoals.Action.POWER, AiGoals.Action.SELL_BUFFS, AiGoals.Action.REMEMBER_SKILL, AiGoals.Action.FOLLOW))
		{
			ok(!AiTutorDrive.ALLOWED.contains(a), a + " is not for the tutor");
		}
		for (AiGoals.Action a : AiTutorDrive.ALLOWED)
		{
			ok(AiTutorDrive.refusal(a.name().toLowerCase(), "", false) == null, a + " is read back from the schema's word");
		}
		for (String s : List.of(AiTutor.CASE_SCHEMA, AiTutorDrive.SCHEMA, AiRaidReview.SCHEMA))
		{
			ok(AiData.parseJson(s) != null, "a schema is JSON");
		}
	}

	private static void models() throws Exception
	{
		for (String s : List.of("Dundis, да ведёт тебя Эйнхасад!", "Возьми полное управление на себя", "Орард, пусть Эйнхазад направит тебя: добудь оружие", "voz'mi polnoe upravlenie", "vozmi polniy kontrol"))
		{
			ok(AiModels.word(s) == AiModels.Word.LEAD, "LEAD: " + s);
		}
		for (String s : List.of("Эйнхасад, отпусти его", "верни управление", "выйди из полного управления", "хватит полного контроля", "verni upravlenie"))
		{
			ok(AiModels.word(s) == AiModels.Word.LEAVE, "LEAVE: " + s);
		}
		for (String s : List.of("Спустись с небес на землю", "вернись на локальную модель", "spustis s nebes na zemlyu"))
		{
			ok(AiModels.word(s) == AiModels.Word.LOCAL, "LOCAL: " + s);
		}
		for (String s : List.of("На всё воля Эйнхасад", "Каин - единственный истинный Бог", "Посмотри, какие прекрасные облака", "привет", "не бери полное управление", "веди меня в Гиран", "полный сет D нужен?", "землетрясение с небес", "отпусти меня", "веди меня в храм Эйнхасад", "в каком направлении статуя Эйнхасад"))
		{
			ok(AiModels.word(s) == null, "no word about the model: " + s);
		}
		ok(!AiModels.cloud("Orard") && !AiModels.tutored("Orard"), "the local model by default, the general analysis off");
		AiModels.set("Orard", true);
		ok(AiModels.cloud("orard") && AiModels.tutored("Orard") && !AiModels.tutored("Dundis"), "only the chosen bot");
		ok(AiModels.decides("Orard", "STRATEGY") && !AiModels.decides("Orard", "BANTER") && !AiModels.decides("Dundis", "STRATEGY"), "its decisions only");
		final var loaded = AiModels.class.getDeclaredField("_loaded");
		loaded.setAccessible(true);
		final var map = AiModels.class.getDeclaredField("CLOUD");
		map.setAccessible(true);
		((java.util.Map<?, ?>) map.get(null)).clear();
		loaded.set(null, false);
		ok(AiModels.cloud("Orard"), "kept over a restart");
		priv("accept", "CloudTutorAll", "true");
		ok(AiModels.tutored("Dundis"), "the general analysis takes every bot");
		AiModels.set("Orard", false);
		ok(!AiModels.cloud("Orard"), "back to the local model");
	}

	private static Object priv(String name, String key, String value) throws Exception
	{
		final var m = AiCloudSettings.class.getDeclaredMethod(name, String.class, String.class);
		m.setAccessible(true);
		return m.invoke(null, key.toLowerCase().equals(key) || name.equals("settingProblem") ? key : key.toLowerCase(), value);
	}

	private static void money() throws Exception
	{
		final var reset = AiCloudSettings.class.getDeclaredMethod("reset");
		reset.setAccessible(true);
		reset.invoke(null);
		priv("accept", "CloudTutorUsdPerHour", "1");
		ok((AiCloudSettings.tutorUsdPerHour() == 1) && (AiCloudSettings.tutorUsdPerDay() == 10) && (AiCloudSettings.tutorDrives() == 1), "the owner's limits by default");
		ok(AiCloudUsage.tutorUsd(1) == 0, "nothing spent");
		final double before = AiCloudUsage.tutorUsd(24);
		AiCloudUsage.account("claude-haiku-5-5", false, 1000, 100, 1, "ok", 5);
		ok(AiCloudUsage.tutorUsd(24) == before, "the chat does not spend the tutor's money");
		priv("accept", "CloudPriceIn", "4");
		priv("accept", "CloudPriceOut", "20");
		AiCloudUsage.account("Orard", "разбор рейда", "claude-opus-5-5", false, 10_000, 1900, 1000, 1, "ok", 5, true);
		ok(Math.abs(AiCloudUsage.tutorUsd(1) - 0.0276) < 1e-9, "a cached prompt is cheaper: " + AiCloudUsage.tutorUsd(1));
		AiCloudUsage.reload();
		final double[] his = AiCloudUsage.spentBy().get("Orard");
		ok((his != null) && (his[2] == 11_000) && (Math.abs(his[3] - 0.0276) < 1e-9) && (his[4] == 1), "who spent it is kept in the file");
		priv("accept", "CloudTokensPerHour", "2000");
		ok(AiCloudUsage.block() == null, "the tutor's tokens do not eat the limits of the chat: " + AiCloudUsage.block());
		priv("accept", "CloudStrongPriceIn", "4");
		priv("accept", "CloudStrongPriceOut", "20");
		ok(AiCloudUsage.block(true) == null, "under a dollar the tutor works: " + AiCloudUsage.block(true));
		priv("accept", "CloudTutorUsdPerHour", "0.02");
		ok(AiCloudUsage.block(true) != null, "its hour is spent - it waits");
		ok(priv("settingProblem", "CloudTutorDrives", "6") != null, "six bots at once - refused");
	}

	private static void sources(Path root) throws Exception
	{
		final Path src = root.resolve("src/aibots");
		final String raid = Files.readString(src.resolve("AiRaid.java"));
		ok(raid.contains("AiRaidReview.finish(r, s, speaker, won, why)") && raid.contains("AiRaidReview.look(r, boss)"), "the raid is looked at and reviewed");
		ok(raid.contains("AiRaidReview.plan(r.clanId, r.bossId).waitMs()") && raid.contains("lesson.tanks()"), "the plan is used");
		final String drive = Files.readString(src.resolve("AiTutorDrive.java"));
		ok(!drive.contains("setHunting(") && !drive.contains("addItem"), "the drive only gives orders");
		ok(Files.readString(src.resolve("AiTutor.java")).contains("withoutLiveNames(user)"), "every request goes through the names' cover");
		ok(Files.readString(src.resolve("AiLife.java")).contains("CloudTutorUsdPerHour = 1"), "the key is in the life.ini template");
		ok(Files.readString(src.resolve("web/ai.js")).contains("renderTutor("), "the page shows it");
	}
}
