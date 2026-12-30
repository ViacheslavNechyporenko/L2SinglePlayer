/*
 * Raid lab harness (owner quiz 27.12): the pure rules of AiRaidLab, the record of plans and rules with its file and a restart, the
 * paths of the page ("POST only", bodies), and the places of the source that must hold. No game, no database: nothing here touches
 * the world (the paths that do are checked by their refusals only).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class RaidLabTest
{
	private static int _checks;
	private static final List<String> FAILED = new ArrayList<>();

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			FAILED.add(what);
			System.out.println("  FAIL: " + what);
		}
	}

	private static String text(Path p) throws Exception
	{
		return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	private static List<AiRaidLabState.Step> steps(int n)
	{
		final List<AiRaidLabState.Step> out = new ArrayList<>();
		for (int i = 0; i < n; i++)
		{
			out.add(new AiRaidLabState.Step("Destroyer", "step " + i, "HP below 30%", "heal and repeat"));
		}
		return out;
	}

	public static void main(String[] args) throws Exception
	{
		final Path project = Path.of(args[0]);
		try
		{
			run(project);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			FAILED.add("exception " + t);
		}
		System.out.println(FAILED.isEmpty() ? "RAID LAB TEST ALL OK (" + _checks + ")" : "RAID LAB TEST FAILED (" + FAILED.size() + " of " + _checks + ")");
		System.exit(FAILED.isEmpty() ? 0 : 1);
	}

	private static void run(Path project) throws Exception
	{
		// ---- pure rules of the body
		int[] at = AiRaidLab.ahead(1000, 2000, 0, 400);
		check((at[0] == 1400) && (at[1] == 2000), "ahead: heading 0 is east");
		at = AiRaidLab.ahead(1000, 2000, 16384, 400);
		check((at[0] == 1000) && (at[1] == 2400), "ahead: heading 16384 is a quarter turn");
		at = AiRaidLab.ahead(1000, 2000, 32768, 400);
		check((at[0] == 600) && (at[1] == 2000), "ahead: heading 32768 is west");
		at = AiRaidLab.ahead(0, 0, 65536 + 16384, 100);
		check((at[0] == 0) && (at[1] == 100), "ahead: the heading wraps");
		check(AiRaidLab.factDue(-1, "", false, 100, "", false), "fact: the first line");
		check(!AiRaidLab.factDue(100, "", false, 98, "", false), "fact: 2% is not a line");
		check(AiRaidLab.factDue(100, "", false, 95, "", false), "fact: 5% is a line");
		check(AiRaidLab.factDue(90, "A", false, 90, "B", false), "fact: another target is a line");
		check(AiRaidLab.factDue(3, "A", false, 0, "", true), "fact: the death is a line");
		check(!AiRaidLab.factDue(0, "", true, 0, "", true), "fact: a dead boss is told once");
		check(AiRaidLab.copyRefusal(false, false, false) != null, "copy: no such NPC");
		check(AiRaidLab.copyRefusal(true, false, false) != null, "copy: a common monster is refused");
		check(AiRaidLab.copyRefusal(true, true, true) != null, "copy: an epic is refused even if it says RaidBoss");
		check(AiRaidLab.copyRefusal(true, false, true) != null, "copy: an epic is refused");
		check(AiRaidLab.copyRefusal(true, true, false) == null, "copy: a raid boss passes");

		// ---- scopes
		check("all".equals(AiRaidLabState.scope(" ALL ")), "scope: all");
		check("boss:25001".equals(AiRaidLabState.scope("boss: 25001")), "scope: a boss");
		check(AiRaidLabState.scope("boss:0") == null, "scope: boss 0 is none");
		check(AiRaidLabState.scope("boss:x") == null, "scope: a wrong id");
		check(AiRaidLabState.scope("everything") == null, "scope: an unknown word");
		check(AiRaidLabState.scope(null) == null, "scope: null");
		for (String s : new String[]
		{
			"fighters",
			"mages",
			"healers",
			"mana"
		})
		{
			check(s.equals(AiRaidLabState.scope(s)), "scope: " + s);
		}

		// ---- the record: plans
		final Path file = Path.of("raid_lab.json").toAbsolutePath();
		Files.deleteIfExists(file);
		AiRaidLabState.file = file;
		AiRaidLabState.load();
		check(AiRaidLabState.plans().isEmpty() && AiRaidLabState.rules().isEmpty(), "record: empty without a file");
		StringBuilder why = new StringBuilder();
		check(AiRaidLabState.putPlan(0, 25001, "Boss", "t", "", List.of(), why) < 0, "plan: no steps is refused");
		why = new StringBuilder();
		check(AiRaidLabState.putPlan(0, 25001, "Boss", "t", "", steps(AiRaidLabState.MAX_STEPS + 1), why) < 0, "plan: too many steps");
		why = new StringBuilder();
		check(AiRaidLabState.putPlan(0, 0, "", "", "", List.of(new AiRaidLabState.Step("a", " ", "", "")), why) < 0, "plan: a step without an action");
		why = new StringBuilder();
		check(AiRaidLabState.putPlan(7, 0, "", "", "", steps(1), why) < 0, "plan: an edit of a plan that is not there");
		why = new StringBuilder();
		final int id = AiRaidLabState.putPlan(0, 25001, "Boss", "Limits first", "note", steps(3), why);
		check(id == 1, "plan: the first id is 1");
		check(!AiRaidLabState.plan(id).confirmed(), "plan: a new plan is a draft");
		check(AiRaidLabState.settlePlan(id, true) && AiRaidLabState.plan(id).confirmed(), "plan: confirmed by the owner");
		check(AiRaidLabState.putPlan(id, 25001, "Boss", "Limits first", "note 2", steps(4), new StringBuilder()) == id, "plan: an edit keeps the id");
		check(!AiRaidLabState.plan(id).confirmed(), "plan: an edit takes the confirmation off");
		check(AiRaidLabState.plan(id).steps().size() == 4, "plan: the edit is kept");
		check(!AiRaidLabState.settlePlan(99, true), "plan: no such plan to settle");
		check(AiRaidLabState.settlePlan(id, true), "plan: confirmed again");
		final int id2 = AiRaidLabState.putPlan(0, 0, "", "", "", steps(1), new StringBuilder());
		check((id2 == 2) && "plan 2".equals(AiRaidLabState.plan(id2).title()), "plan: a plan without a title gets one");
		final String longText = "x".repeat(AiRaidLabState.TEXT_MAX + 50);
		final int id3 = AiRaidLabState.putPlan(0, 0, "", longText, longText, List.of(new AiRaidLabState.Step(longText, longText, longText, longText)), new StringBuilder());
		check(AiRaidLabState.plan(id3).title().length() == AiRaidLabState.TEXT_MAX, "plan: a long text is cut");
		check(AiRaidLabState.dropPlan(id3) && (AiRaidLabState.plan(id3) == null), "plan: deleted");
		check(!AiRaidLabState.dropPlan(id3), "plan: deleted once");

		// ---- the record: rules
		check(AiRaidLabState.putRule(0, "nobody", "text", new StringBuilder()) < 0, "rule: an unknown scope");
		check(AiRaidLabState.putRule(0, "all", "  ", new StringBuilder()) < 0, "rule: an empty rule");
		final int r1 = AiRaidLabState.putRule(0, "mana", "burn the mana first", new StringBuilder());
		check(r1 == 1, "rule: the first id is 1");
		check(AiRaidLabState.settleRule(r1, true), "rule: confirmed");
		check(AiRaidLabState.putRule(r1, "boss:25001", "burn the mana first, then stun", new StringBuilder()) == r1, "rule: an edit keeps the id");
		check(!AiRaidLabState.rules().get(0).confirmed(), "rule: an edit takes the confirmation off");
		check(AiRaidLabState.settleRule(r1, true), "rule: confirmed again");
		final int r2 = AiRaidLabState.putRule(0, "healers", "kill the healers first", new StringBuilder());
		check(AiRaidLabState.dropRule(r2) && !AiRaidLabState.dropRule(r2), "rule: deleted once");

		// ---- the file and a restart
		check(Files.exists(file) && !Files.exists(file.resolveSibling("raid_lab.json.tmp")), "file: written, no .tmp left");
		final String json = text(file);
		check(json.contains("\"format\":1"), "file: the format number");
		check(AiData.parseJson(json) instanceof Map<?, ?>, "file: valid JSON");
		AiRaidLabState.load();
		check(AiRaidLabState.plans().size() == 2, "restart: both plans are back");
		check(AiRaidLabState.plan(id).confirmed() && (AiRaidLabState.plan(id).steps().size() == 4) && (AiRaidLabState.plan(id).bossId() == 25001), "restart: the confirmed plan as it was");
		check(!AiRaidLabState.plan(id2).confirmed(), "restart: the draft is a draft");
		check((AiRaidLabState.rules().size() == 1) && AiRaidLabState.rules().get(0).confirmed() && "boss:25001".equals(AiRaidLabState.rules().get(0).scope()), "restart: the rule as it was");
		check(AiRaidLabState.putPlan(0, 0, "", "", "", steps(1), new StringBuilder()) == 4, "restart: a deleted id is not given again");
		check(AiRaidLabState.putRule(0, "all", "x", new StringBuilder()) == 3, "restart: a deleted rule id is not given again");
		Files.writeString(file, "{ broken", StandardCharsets.UTF_8);
		AiRaidLabState.load();
		check(AiRaidLabState.plans().isEmpty() && !AiRaidLabState.writeError.isEmpty(), "file: a broken file is an empty record and a told reason");
		Files.deleteIfExists(file);
		AiRaidLabState.load();

		// ---- the paths
		check(AiRaidLabApi.handle("/api/dlab/state", false, null, null) == null, "path: the dungeon lab's path is not the raid lab's");
		check(AiRaidLabApi.handle("/api/rlab/nothing", true, null, Map.of()) == null, "path: an unknown path");
		check(AiRaidLabApi.handle(null, true, null, Map.of()) == null, "path: null");
		for (String w : AiRaidLabApi.WRITES)
		{
			final String get = AiRaidLabApi.handle(w, false, null, Map.of());
			check((get != null) && get.contains("POST only"), "path: " + w + " is POST only");
			final String noBody = AiRaidLabApi.handle(w, true, null, null);
			check((noBody != null) && noBody.contains("\"ok\":false"), "path: " + w + " needs a JSON object");
			check(!AiRaidLabApi.READS.contains(w), "path: " + w + " is not a read");
		}
		check(AiRaidLabApi.READS.equals(java.util.Set.of(AiRaidLabApi.STATE, AiRaidLabApi.META)), "path: two reads only");
		check(AiRaidLabApi.steps(null) != null && AiRaidLabApi.steps(null).isEmpty(), "steps: none");
		check(AiRaidLabApi.steps("x") == null, "steps: not a list");
		check(AiRaidLabApi.steps(List.of("x")) == null, "steps: a step that is not an object");
		final List<AiRaidLabState.Step> parsed = AiRaidLabApi.steps(List.of(Map.of("who", "Tank", "act", " aggro ", "check", "boss on the tank")));
		check((parsed != null) && (parsed.size() == 1) && "aggro".equals(parsed.get(0).act()) && parsed.get(0).fail().isEmpty(), "steps: parsed");
		String a = AiRaidLabApi.handle(AiRaidLabApi.PLAN, true, null, Map.of("title", "p", "steps", List.of(Map.of("who", "Tank", "act", "aggro"))));
		check(a.contains("\"ok\":true") && a.contains("\"id\":"), "path: a plan is written");
		a = AiRaidLabApi.handle(AiRaidLabApi.PLAN, true, null, Map.of("title", "p", "steps", "x"));
		check(a.contains("\"ok\":false"), "path: a plan with wrong steps is refused");
		a = AiRaidLabApi.handle(AiRaidLabApi.PLAN, true, null, Map.of("title", "p"));
		check(a.contains("\"ok\":false"), "path: a plan without steps is refused");
		check(AiRaidLabApi.handle(AiRaidLabApi.PLAN_SETTLE, true, null, Map.of("id", 1, "confirm", true)).contains("\"ok\":true"), "path: a plan is confirmed");
		check(AiRaidLabState.plan(1).confirmed(), "path: the confirmation is kept");
		check(AiRaidLabApi.handle(AiRaidLabApi.PLAN_SETTLE, true, null, Map.of("id", 1)).contains("\"ok\":true") && !AiRaidLabState.plan(1).confirmed(), "path: without confirm - back to a draft");
		check(AiRaidLabApi.handle(AiRaidLabApi.PLAN_DELETE, true, null, Map.of("id", 55)).contains("\"ok\":false"), "path: no such plan to delete");
		check(!AiRaidLabState.stale(0, 5) && !AiRaidLabState.stale(5, 5) && AiRaidLabState.stale(4, 5), "stale: only a told and different version");
		final long seen = AiRaidLabState.planAt(1);
		check(AiRaidLabApi.handle(AiRaidLabApi.PLAN_SETTLE, true, null, Map.of("id", 1, "confirm", true, "at", seen + 1)).contains("\"ok\":false") && !AiRaidLabState.plan(1).confirmed(), "path: a plan changed since it was seen is not confirmed");
		check(AiRaidLabApi.handle(AiRaidLabApi.PLAN_SETTLE, true, null, Map.of("id", 1, "confirm", true, "at", seen)).contains("\"ok\":true") && AiRaidLabState.plan(1).confirmed(), "path: the seen version is confirmed");
		check(AiRaidLabApi.handle(AiRaidLabApi.PLAN_SETTLE, true, null, Map.of("id", 1, "confirm", false, "at", 1L)).contains("\"ok\":true"), "path: back to a draft needs no version");
		check(AiRaidLabApi.handle(AiRaidLabApi.RULE, true, null, Map.of("scope", "fighters", "text", "sleep the guards")).contains("\"ok\":true"), "path: a rule is written");
		check(AiRaidLabApi.handle(AiRaidLabApi.RULE, true, null, Map.of("scope", "?", "text", "x")).contains("\"ok\":false"), "path: a rule with a wrong scope");
		check(AiRaidLabApi.handle(AiRaidLabApi.RULE_SETTLE, true, null, Map.of("id", 1, "confirm", true)).contains("\"ok\":true"), "path: a rule is confirmed");
		check(AiRaidLabApi.handle(AiRaidLabApi.RULE_DELETE, true, null, Map.of("id", 1)).contains("\"ok\":true"), "path: a rule is deleted");
		check(AiRaidLabApi.handle(AiRaidLabApi.BOSS_REMOVE, true, null, Map.of()).contains("\"ok\":false"), "path: remove needs a key or all");
		Files.deleteIfExists(file);

		// ---- the switch of the debug tools (life.ini DebugLabs)
		check(AiLife.debugLabs(), "switch: the labs are on by default");
		final java.lang.reflect.Field labs = AiLife.class.getDeclaredField("_debugLabs");
		labs.setAccessible(true);
		final int plansBefore = AiRaidLabState.plans().size();
		final int rulesBefore = AiRaidLabState.rules().size();
		labs.setBoolean(null, false);
		try
		{
			for (String w : AiRaidLabApi.WRITES)
			{
				final String off = AiRaidLabApi.handle(w, true, null, Map.of("id", 1, "title", "p", "steps", List.of(Map.of("act", "x"))));
				check((off != null) && off.contains("DebugLabs") && off.contains("\"ok\":false"), "switch: " + w + " is refused while the labs are off");
			}
			check((AiRaidLabState.plans().size() == plansBefore) && (AiRaidLabState.rules().size() == rulesBefore), "switch: nothing was written while the labs are off");
			for (String w : AiDungeonLabApi.WRITES)
			{
				final String off = AiDungeonLabApi.handle(w, true, null, Map.of("group", 1));
				check((off != null) && off.contains("DebugLabs"), "switch: " + w + " of the dungeon lab is refused while the labs are off");
			}
			check(!AiDungeonLabApi.heard(true, "Admin", "-hello", 0, 0, 0, () ->
			{
			}), "switch: the chat sign is plain chat while the labs are off");
			check(AiRaidLabApi.handle(AiRaidLabApi.PLAN, false, null, Map.of()).contains("POST only"), "switch: a write by GET is still POST only");
		}
		finally
		{
			labs.setBoolean(null, true);
		}
		check(AiRaidLabApi.handle(AiRaidLabApi.RULE, true, null, Map.of("scope", "all", "text", "back on")).contains("\"ok\":true"), "switch: on again - the paths work");
		Files.deleteIfExists(file);
		final String life = text(project.resolve("src").resolve("aibots").resolve("AiLife.java"));
		check(life.contains("\"DebugLabs = true\"") && life.contains("case \"debuglabs\" -> debugLabs = !value.equalsIgnoreCase(\"false\");") && life.contains("_debugLabs = debugLabs;"), "switch: the key is read once, after the file");
		check(text(project.resolve("src").resolve("aibots").resolve("AiDungeonLab.java")).contains("return AiLife.debugLabs() && STARTED.contains(group);"), "switch: no group acts while the labs are off");

		// ---- the squad's own raid fight (the owner's "В бой", first run 27.12)
		final String drive = text(project.resolve("src").resolve("aibots").resolve("AiDungeonLabDrive.java"));
		final String labSrc = text(project.resolve("src").resolve("aibots").resolve("AiDungeonLab.java"));
		final String raidSrc = text(project.resolve("src").resolve("aibots").resolve("AiRaid.java"));
		check(drive.contains("final Npc raid = (g != null) && AiDungeonLab.started(g.id) ? AiDungeonLab.raidFight(g.id) : null;"), "fight: only a started group fights a boss by itself");
		check(drive.contains("final Creature target = AiDungeonLab.front(me) && !(AiBot.victimOf(boss) instanceof Player) ? boss : AiRaid.labTarget(me, boss);") && drive.contains("combat.engage(target,"), "fight: the target is the raid's, the fight is AiCombat's");
		check(drive.contains("!AiGroup.isSupport(me) && (me.getTarget() != target)"), "fight: a healer keeps its own targets");
		check(raidSrc.contains("static Creature labTarget(Player me, Npc boss)") && raidSrc.contains("AiRaidGuards.pick(me, onBack.isEmpty() ? guards : onBack)") && raidSrc.contains("if (AiGroup.isTank(me) || AiGroup.isSupport(me))"), "fight: the tank and the support at the boss, the damage on the guards by the raid's order, a guard on a mystic first");
		check(labSrc.replace("\r\n", "\n").contains("RAID_FIGHT.remove(group);\n\t\tRAID_BUFF.remove(group);\n\t\tfor (AiDungeonLabState.Spec s"), "fight: the stop ends it");
		check(labSrc.split("RAID_FIGHT\\.remove\\(group\\);", -1).length == 3, "fight: the stop and the reset end it");
		check(labSrc.contains("final String why = start(group);") && labSrc.contains("RAID_FIGHT.put(group, boss);"), "fight: it goes through the lab's one start");
		check(labSrc.contains("items.merge(AiRevive.RES_SCROLL, AiRevive.RES_CARRY, Math::max);") && labSrc.contains("items.merge(AiBrain.MANA_POTION, KIT_MANA, Math::max);"), "kit: resurrection scrolls and mana potions for every lab bot");
		check(raidSrc.contains("if (AiDungeonLab.noMana(me.getName()))") && labSrc.contains("if (NO_MANA.isEmpty() || !is(name))"), "mana: the switch stops only the lab's bots");
		check(!AiDungeonLab.noMana("Dl1Bishop") && !AiDungeonLab.noMana("Somebody"), "mana: allowed by default");
		check(drive.contains("AiDungeonLab.raidOver(group, boss);") && labSrc.contains("if (RAID_FIGHT.remove(group, boss))"), "fight: a dead boss ends it once");
		check(AiRaidLabApi.WRITES.contains(AiRaidLabApi.SQUAD_MANA), "mana: the path is a write");
		check(drive.contains("if (AiDungeonLab.raidBuffing(group))") && (drive.indexOf("if (AiDungeonLab.raidBuffing(group))") < drive.indexOf("AiRaid.labTarget(me, boss)")), "buffs: the squad buffs before it picks a target");
		check(drive.contains("if ((owed != null) && !AiDungeonLab.raidBuffLate(group))") && drive.contains("AiBuffs.owedPartyBuff(p)"), "buffs: the fight waits while a buff is owed, reuse or not");
		check(labSrc.contains("RAID_BUFF.put(group, System.currentTimeMillis() + RAID_BUFF_MS);") && (AiDungeonLab.RAID_BUFF_MS == 180_000), "buffs: at most three minutes");
		check(!AiDungeonLab.raidBuffing(2) && !AiDungeonLab.raidBuffLate(2), "buffs: no fight - no buffing");
		check(drive.contains("if (!AiDungeonLab.front(me) && !combat.isFighting() && !bot.isUnderAttack() && frontWaited(group, boss))") && (AiDungeonLabDrive.RAID_FRONT_MS == 20_000), "front: the others wait for the tank or the warrior, 20 s at most");
		check(drive.contains("AiDungeonLab.front(me) && !(AiBot.victimOf(boss) instanceof Player) ? boss : AiRaid.labTarget(me, boss)"), "front: the front line opens on the boss");
		final String revive = text(project.resolve("src").resolve("aibots").resolve("AiRevive.java"));
		check(revive.contains("!waiting(dead.getName()) && !AiDungeonLab.is(dead.getName())"), "res: a dead lab bot is a body to raise");
		check(revive.contains("|| AiDungeonLab.raidReviver(me);") && labSrc.contains("return !front(me) && (AiTactics.role(me) != AiTactics.Role.DAGGER);"), "res: the back line raises in the fight, the melee does not");
		check(!AiDungeonLab.raidReviver(null), "res: nobody - no");
		check(AiRaidLabApi.WRITES.contains(AiRaidLabApi.SQUAD_FIGHT) && AiRaidLabApi.WRITES.contains(AiRaidLabApi.SQUAD_STOP), "fight: the two paths are writes");
		check(text(project.resolve("src").resolve("aibots").resolve("AiRaidLab.java")).contains("(m instanceof RaidBoss) && !m.isDead()"), "fight: only a raid boss, never an epic");

		// ---- the source
		final Path src = project.resolve("src").resolve("aibots");
		final String lab = text(src.resolve("AiRaidLab.java"));
		final String api = text(src.resolve("AiRaidLabApi.java"));
		final String state = text(src.resolve("AiRaidLabState.java"));
		check(text(src.resolve("AiMap.java")).contains("AiRaidLabApi.handle(path, post, q, body)"), "source: AiMap asks the raid lab");
		check(text(src.resolve("AiBotManager.java")).contains("AiRaidLab.init();"), "source: the server starts the raid lab");
		check(text(src.resolve("AiDungeonLabLog.java")).contains("\"RAID\""), "source: the timeline knows the kind RAID");
		for (String family : new String[]
		{
			"AiDungeonLabState",
			"AiDungeonLabOwner",
			"AiDungeonLabLog",
			"AiDungeonLabDrive",
			"AiDungeonLabApi"
		})
		{
			check(!lab.contains(family + ".") && !api.contains(family + ".") && !state.contains(family + "."), "source: the raid lab calls only the facade AiDungeonLab, not " + family);
		}
		check(!state.contains("org.l2jmobius.gameserver.entity") && !api.contains("org.l2jmobius.gameserver.entity"), "source: the record and the paths do not call the core");
		check(lab.contains("AiPowersCheck.GRAND_BOSS"), "source: an epic is never copied");
		check(lab.contains("spawn.stopRespawn();"), "source: a test boss has no respawn");
		check(lab.contains("repair(t);") && lab.contains("info.set(\"respawnTime\", t.realRespawn);"), "source: the real boss's record is put back after the test one dies");
		check(lab.indexOf("TESTS.put(npc.getObjectId(), t);") > lab.indexOf("spawn.stopRespawn();"), "source: the test boss is remembered after its respawn is stopped");
		check(!lab.contains("addItem(") && !lab.contains("addAdena(") && !lab.contains("addExpAndSp("), "source: the raid lab gives nothing out");
		check(!lab.contains("AiCloud") && !api.contains("AiCloud"), "source: the raid lab does not call the cloud");
		check(api.contains("return error(\"POST only\");"), "source: a write by GET is refused");
		check(state.contains("Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);"), "source: the file is written through a .tmp");
	}
}
