package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;

/**
 * ADR-0037 wave A3 harness: the storyteller powers without a server - the catalog kb\powers.json (loads, verbs unique, help and keys,
 * no file / broken / newer format), the static check of the admin templates against the ADMIN_COMMANDS lists of the datapack's admin
 * handlers and the NEVER list, builtins present in AiPowersWorld, event names against the datapack's Event scripts, denied(), check()
 * on the real KB (item found / missing / several, level bounds, count out of range, who, class by name, race change, places, NPCs,
 * bosses, texts, GM commands, enums, near), cardsFor() on Russian and translit lines, promptBlock() length, isYes / isNo, Pending,
 * the journal. Run from a folder whose data\aibots\kb is a copy of kb\ (run.ps1). Argument: the project folder.
 */
public class PowersTest
{
	static int ok;
	static int bad;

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
			System.out.println("FAIL " + what);
		}
	}

	static final String[] EXPECTED = {"create", "adena", "level", "exp", "sp", "class", "sex", "karma", "noble", "hero", "heal", "res", "buff", "teleport", "summon", "unsummon", "remove", "kill", "killnear", "announce", "screen", "sky", "earthquake", "event_start", "event_stop", "signs", "recruit", "dismiss", "order", "say_as", "gm"};

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			run(Path.of(args[0]));
			System.out.println(bad == 0 ? "ALL OK, " + ok : "FAILED: " + bad + " of " + (ok + bad));
			code = bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("FAILED: exception after " + ok + " ok, " + bad + " failed");
		}
		System.exit(code);
	}

	static void run(Path project) throws Exception
	{
		final Path catalog = project.resolve("kb").resolve("powers.json");
		final Path mobius = project.resolve("L2J_Mobius").resolve("L2J_Mobius_CT_0_Interlude");
		final Path adminDir = mobius.resolve("dist/game/data/scripts/handlers/chat/commands/admin");
		final Path scriptsDir = mobius.resolve("dist/game/data/scripts");
		final Path classList = mobius.resolve("dist/game/data/stats/players/classList.xml");
		final Path bodySrc = project.resolve("src").resolve("aibots").resolve("AiPowersWorld.java");
		final Path work = Path.of("powers_work").toAbsolutePath();
		Files.createDirectories(work);

		// ------------------------------------------------ loading: missing / broken / newer format, then the real file
		AiPowers.load(work.resolve("no_such_file.json"));
		check(AiPowers.all().isEmpty(), "no catalog file -> no powers");
		Files.writeString(work.resolve("broken.json"), "{\"format\": 1, \"powers\": [", StandardCharsets.UTF_8);
		AiPowers.load(work.resolve("broken.json"));
		check(AiPowers.all().isEmpty(), "broken catalog -> no powers");
		Files.writeString(work.resolve("newer.json"), "{\"format\": 2, \"powers\": [{\"verb\": \"heal\", \"title\": \"t\", \"help\": \"h\", \"keys\": [\"k\"], \"what\": \"none\", \"count\": \"\", \"who\": \"creature\", \"danger\": false, \"near\": 0, \"run\": \"admin:admin_heal\"}]}", StandardCharsets.UTF_8);		AiPowers.load(work.resolve("newer.json"));
		check(AiPowers.all().isEmpty(), "newer format -> no powers");
		check(AiPowers.promptBlock("вылечи меня").isEmpty(), "no powers -> empty prompt block");
		check(AiPowers.actionNames().isEmpty(), "no powers -> no plan actions");
		// ADR-0039: the optional "quick" of a power (the owner's quick order) - format 1 still; strings only, lower case; no field = none.
		Files.writeString(work.resolve("quick.json"), "{\"format\": 1, \"powers\": [{\"verb\": \"heal\", \"title\": \"t\", \"help\": \"h\", \"keys\": [\"k\"], \"quick\": [\"Вылечи\", \" \", 5, \"Ёжь\", \"Подними Уров*\"], \"what\": \"none\", \"count\": \"\", \"who\": \"creature\", \"danger\": false, \"near\": 0, \"run\": \"admin:admin_heal\"}, {\"verb\": \"res\", \"title\": \"t\", \"help\": \"h\", \"keys\": [\"k\"], \"what\": \"none\", \"count\": \"\", \"who\": \"creature\", \"danger\": false, \"near\": 0, \"run\": \"admin:admin_res\"}]}", StandardCharsets.UTF_8);
		AiPowers.load(work.resolve("quick.json"));
		check((AiPowers.all().size() == 2) && (AiPowers.skipped() == 0), "quick: a catalog with the field loads (format 1)");
		check(AiPowers.quickRoots("heal").equals(List.of("вылечи", "ежь", "подними уров*")) && AiPowers.quickRoots("HEAL").equals(AiPowers.quickRoots("heal")), "quick: strings only, blank out, lower case, yo as e, the * of a start kept " + AiPowers.quickRoots("heal"));
		check(AiPowers.quickRoots("res").isEmpty() && AiPowers.quickRoots("gm").isEmpty(), "quick: no field / no power - no quick form");
		AiPowers.load(catalog);
		check(!AiPowers.quickRoots("summon").isEmpty() && !AiPowers.quickRoots("create").isEmpty() && AiPowers.quickRoots("gm").isEmpty() && AiPowers.quickRoots("adena").isEmpty(), "quick: the real catalog - summon / create have it, gm / adena never");
		final List<String> badStars = new ArrayList<>();
		for (AiPowers.Power p : AiPowers.all())
		{
			for (String root : AiPowers.quickRoots(p.verb()))
			{
				if (!quickStarOk(root))
				{
					badStars.add(root);
				}
			}
		}
		check(badStars.isEmpty(), "quick: the real catalog - a * only at the end of the last word, after 4+ letters " + badStars);
		check(quickStarOk("призов*") && quickStarOk("убери призв*") && !quickStarOk("при*") && !quickStarOk("убери* призванных") && !quickStarOk("*") && !quickStarOk("при*зови"), "corruption: a short start, a * inside, a * before the last word are caught");
		final List<AiPowers.Power> powers = AiPowers.all();
		check(powers.size() == EXPECTED.length, "catalog loads " + powers.size() + " powers (expected " + EXPECTED.length + ")");
		check(AiPowers.skipped() == 0, "no power skipped by the loader (" + AiPowers.skipped() + ")");
		final Set<String> verbs = new HashSet<>(AiPowers.verbs());
		check(verbs.size() == powers.size(), "verbs are unique");
		for (String v : EXPECTED)
		{
			check(verbs.contains(v), "verb " + v + " is in the catalog");
		}
		for (AiPowers.Power p : powers)
		{
			check(!p.help().isBlank() && !p.keys().isEmpty() && !p.title().isBlank(), p.verb() + ": has title, help and keys");
		}
		check(AiPowers.power("gm").danger(), "gm is always dangerous");
		check(AiPowers.power("sex").danger() && AiPowers.power("remove").danger() && AiPowers.power("killnear").danger(), "sex / remove / killnear are dangerous");
		check(AiPowers.power("summon").run().equals("builtin:summon") && AiPowers.power("unsummon").run().equals("builtin:unsummon"), "summon is builtin (one-time spawn, no spawn files)");
		check(AiPowers.power("kill").run().equals("builtin:kill") && AiPowers.power("killnear").run().equals("builtin:killnear"), "kill / killnear are builtin (a death without a killer, not the GM kill command)");

		// ------------------------------------------------ static: admin templates against the handlers, NEVER, builtins, events
		final Map<String, String> commands = adminCommands(adminDir);
		check(commands.size() > 300, "admin command lists parsed: " + commands.size() + " commands");
		int templates = 0;
		for (AiPowers.Power p : powers)
		{
			if (p.builtin())
			{
				continue;
			}
			final String head = p.runBody().split(" ")[0];
			if (head.startsWith("{"))
			{
				check(p.verb().equals("gm"), p.verb() + ": a free command template only for gm");
				continue;
			}
			templates++;
			check(commands.containsKey(head), p.verb() + ": " + head + " is in ADMIN_COMMANDS of " + commands.get(head));
			check(!AiPowers.denied(p.runBody()), p.verb() + ": " + head + " is not in NEVER");
		}
		// create, level, exp, sp, class, sex, karma, noble, hero, heal, res, announce, screen, sky, earthquake (kill is builtin since P3)
		check(templates == 15, "admin templates checked: " + templates);
		for (AiPowers.Power p : powers)
		{
			check(p.builtin() || p.verb().equals("gm") || (AiPowersCheck.viaPower(p.runBody()) == null), p.verb() + ": its admin template is not one the gm power routes elsewhere");
		}
		final String body = Files.readString(bodySrc, StandardCharsets.UTF_8);
		for (AiPowers.Power p : powers)
		{
			if (p.builtin())
			{
				check(body.contains("case \"" + p.runBody() + "\":"), p.verb() + ": builtin " + p.runBody() + " is handled in AiPowersWorld");
			}
		}
		final Set<String> events = eventScripts(scriptsDir);
		check(events.size() >= 5, "Event scripts of the datapack: " + events);
		for (String e : AiPowers.power("event_start").enumValues())
		{
			check(events.contains(e), "event " + e + " is a script extending Event");
		}
		check(AiPowers.power("event_stop").enumValues().equals(AiPowers.power("event_start").enumValues()), "event_stop names = event_start names");
		for (String n : AiPowers.NEVER)
		{
			final String prefix = n.endsWith("*") ? n.substring(0, n.length() - 1) : n;
			boolean seen = n.startsWith("admin_aibot"); // The module's own command (AiBotManager), not a datapack handler.
			for (String c : commands.keySet())
			{
				seen |= n.endsWith("*") ? c.startsWith(prefix) : c.equals(n);
			}
			check(seen, "NEVER " + n + " matches a real command");
		}
		for (String n : AiPowers.VIA_POWER)
		{
			final String prefix = n.endsWith("*") ? n.substring(0, n.length() - 1) : n;
			boolean seen = false;
			for (String c : commands.keySet())
			{
				seen |= n.endsWith("*") ? c.startsWith(prefix) : c.equals(n);
			}
			check(seen, "VIA_POWER " + n + " matches a real command");
		}

		// ------------------------------------------------ denied (12 + forms)
		check(AiPowers.denied("admin_ban_char Vasya"), "denied: admin_ban_char");
		check(AiPowers.denied("ADMIN_BAN_ACC x"), "denied: upper case ban");
		check(AiPowers.denied("   admin_jail  Vasya 10"), "denied: leading spaces jail");
		check(AiPowers.denied("admin_unjail Vasya"), "denied: unjail");
		check(AiPowers.denied("//kick Vasya"), "denied: //kick");
		check(AiPowers.denied("admin_kick_non_gm"), "denied: kick_non_gm");
		check(AiPowers.denied("admin_character_disconnect"), "denied: character_disconnect");
		check(AiPowers.denied("Admin_ChangeLvl Vasya 0"), "denied: mixed case changelvl");
		check(AiPowers.denied("admin_server_shutdown 10"), "denied: server_shutdown");
		check(AiPowers.denied("server_restart 5"), "denied: server_restart without prefix");
		check(AiPowers.denied("//aibot reload"), "denied: //aibot");
		check(AiPowers.denied("admin_punishment_add Vasya CHAR BAN"), "denied: punishment_add");
		check(AiPowers.denied("\tadmin_ban\t x"), "denied: tabs");
		check(AiPowers.denied(""), "denied: empty");
		check(!AiPowers.denied("admin_heal"), "allowed: heal");
		check(!AiPowers.denied("admin_serverinfo"), "allowed: serverinfo (not server_*)");
		check(!AiPowers.denied("admin_give_item_target 57 10"), "allowed: give_item_target");
		check(!AiPowers.denied("//announce hello"), "allowed: //announce");
		check(AiPowers.normalizeCommand("//Heal  500").equals("admin_heal 500"), "normalize: //Heal 500");
		// P1 (review 09.12): what writes the server's files / the world's base or runs code - never.
		for (String cmd : new String[] {"admin_script_load data/scripts/x.java", "//script_unload x", "admin_quest_reload 255", "admin_geosave 22 22", "admin_geoedit", "admin_geo_pos", "admin_geosaveall", "admin_zone_build_save", "admin_zone_build", "admin_changename Bob", "admin_grandboss_skip 29001", "admin_grandboss", "admin_setconfig RateXp 10", "admin_set RateXp 10", "admin_config_server", "admin_gm", "//GM", "admin_gmon", "admin_respawnall", "admin_unspawnall"})
		{
			check(AiPowers.denied(cmd), "P1 denied: " + cmd);
			check(!AiPowers.check("gm", cmd, 0, "", null).ok(), "P1 gm refuses: " + cmd);
		}
		// Corruption: the neighbours of the new entries stay allowed (exact names and prefixes do not reach them).
		for (String cmd : new String[] {"admin_setkarma 0", "admin_set_level 40", "admin_sethero", "admin_setnoble", "admin_announce hi", "admin_gmliston", "admin_heal", "admin_res", "admin_teleportto Vasya", "admin_quest_info"})
		{
			check(!AiPowers.denied(cmd), "P1 still allowed: " + cmd);
		}
		// VIA_POWER: spawn -> summon, kill / delete -> their own powers.
		for (String cmd : new String[] {"admin_spawn 20006", "admin_spawn_monster 20006", "admin_spawnat 20006 1 2 3", "admin_spawn_once 20006", "admin_circlespawn 20006 5", "//spawn orc"})
		{
			final AiPowers.Checked v = AiPowers.check("gm", cmd, 0, "", null);
			check(!v.ok() && v.error().contains("summon") && !v.error().contains("kill"), "P1 gm " + cmd + " -> the summon power " + err(v));
		}
		for (String cmd : new String[] {"admin_kill", "admin_kill 500", "admin_delete"})
		{
			final AiPowers.Checked v = AiPowers.check("gm", cmd, 0, "", null);
			check(!v.ok() && v.error().contains("kill, killnear, remove"), "P1 gm " + cmd + " -> kill / killnear / remove " + err(v));
		}
		check(AiPowersCheck.viaPower("admin_spawnday") != null && (AiPowersCheck.viaPower("admin_summon 57") == null) && (AiPowersCheck.viaPower("admin_heal") == null), "P1 viaPower: spawnday routed, summon (an item command) and heal not");

		// ------------------------------------------------ the KB
		AiData.loadKb();
		AiKb.load();
		check(AiKb.isReady(), "KB loaded");
		final List<AiPowers.ClassInfo> classes = classes(classList);
		check(classes.size() > 80, "classes: " + classes.size());
		final AiPowers.Facts facts = new AiPowers.Facts(80, classes, "Hozyain", "Vasya", "HUMAN", 100);

		// create
		AiPowers.Checked c = AiPowers.check("create", "Sword of Miracles", 1, "Vasya", facts);
		check(c.ok() && (c.call().id() == 151) && (c.call().count() == 1), "create: Sword of Miracles -> 151 x1 " + err(c));
		check(c.ok() && c.call().shown().equals("сотворить Sword of Miracles × 1 для Vasya"), "create: shown " + (c.ok() ? c.call().shown() : ""));
		check(c.ok() && !AiPowers.needsYes(c.call()), "create: no yes needed");
		c = AiPowers.check("create", "Qwzxv Plorbnik", 1, "", facts);
		check(!c.ok() && c.error().contains("нет в справке"), "create: unknown item -> error " + err(c));
		c = AiPowers.check("create", "Soulshot", 100, "", facts);
		check(!c.ok() && c.error().contains("несколько похожих"), "create: Soulshot -> several, with variants " + err(c));
		c = AiPowers.check("create", "Sword of Miracles", 10_000_000, "", facts);
		check(!c.ok() && c.error().contains("вне границ"), "create: count out of range " + err(c));
		c = AiPowers.check("create", "Sword of Miracles", 0, "", facts);
		check(c.ok() && (c.call().count() == 1), "create: no count -> default 1");
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER_TARGET), "create: empty who -> the owner's target");
		check(c.ok() && c.call().shown().endsWith("для Vasya"), "create: shown with the facts' target name");
		c = AiPowers.check("create", "Sword of Miracles", 1, "мне", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER), "create: who «мне» -> the owner");
		c = AiPowers.check("adena", "", 1000, "", facts);
		check(c.ok() && (c.call().count() == 1000), "adena: 1000");
		c = AiPowers.check("adena", "", AiPowers.NO_COUNT, "", facts);
		check(!c.ok(), "adena: no count -> error " + err(c));

		// level
		c = AiPowers.check("level", "", 40, "", facts);
		check(c.ok() && (c.call().count() == 40), "level 40 ok");
		c = AiPowers.check("level", "", 80, "", facts);
		check(c.ok(), "level 80 (the core's top) ok");
		c = AiPowers.check("level", "", 81, "", facts);
		check(!c.ok() && c.error().contains("1..80"), "level 81 -> out of range " + err(c));
		c = AiPowers.check("level", "", 0, "", facts);
		check(!c.ok() && c.error().contains("назови"), "level 0 (none) -> ask the number " + err(c));
		c = AiPowers.check("level", "", 40, "Vasya", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.NAMED) && c.call().who().name().equals("Vasya"), "level: target Vasya -> named");
		c = AiPowers.check("level", "", 40, "цель", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER_TARGET), "who «цель» -> the owner's target");
		c = AiPowers.check("heal", "", 0, "сама", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.SELF), "who «сама» -> the companion");
		c = AiPowers.check("buff", "", 0, "пати", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.PARTY), "who «пати» -> the party");
		c = AiPowers.check("heal", "", 0, "я", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER), "who «я» -> the owner");
		c = AiPowers.check("level", "", 40, "", new AiPowers.Facts(0, classes, "Hozyain", null, null, -1));
		check(!c.ok(), "level: the core's top unknown -> error");
		c = AiPowers.check("karma", "", 0, "", facts);
		check(c.ok() && (c.call().count() == 0), "karma 0 is a value, not 'none'");
		c = AiPowers.check("karma", "", AiPowers.NO_COUNT, "", facts);
		check(!c.ok(), "karma: no count -> error");

		// class
		c = AiPowers.check("class", "Treasure Hunter", 0, "", facts);
		check(c.ok() && (c.call().id() == 8) && !c.call().danger(), "class: Treasure Hunter -> 8, same race, no yes " + err(c));
		c = AiPowers.check("class", "treasure_hunter", 0, "", facts);
		check(c.ok() && (c.call().id() == 8), "class: enum name treasure_hunter -> 8");
		c = AiPowers.check("class", "Adventurer", 0, "", facts);
		check(c.ok() && (c.call().id() == 93), "class: Adventurer -> 93");
		c = AiPowers.check("class", "Spellhowler", 0, "", facts);
		check(c.ok() && c.call().danger() && AiPowers.needsYes(c.call()), "class: Spellhowler for a human -> another race -> yes " + err(c));
		c = AiPowers.check("class", "dark", 0, "", facts);
		check(!c.ok() && c.error().contains("несколько классов"), "class: 'dark' -> several " + err(c));
		c = AiPowers.check("class", "Pizzamaker", 0, "", facts);
		check(!c.ok(), "class: unknown -> error");
		check(AiPowers.matchClass("Bishop", classes).info() != null, "matchClass: Bishop (pure)");
		check(AiPowers.matchClass("", classes).info() == null, "matchClass: empty -> none");

		// teleport
		c = AiPowers.check("teleport", "Giran", 0, "Vasya", facts);
		check(c.ok() && (c.call().at() != null) && (c.call().at().x() != 0), "teleport: Giran -> a point " + (c.ok() && (c.call().at() != null) ? c.call().at() : err(c)));
		c = AiPowers.check("teleport", "ко мне", 0, "Vasya", facts);
		check(c.ok() && AiPowers.TO_OWNER.equals(c.call().text()), "teleport: «ко мне» -> the owner's place");
		c = AiPowers.check("teleport", "Qwzxv Plorbnik", 0, "", facts);
		check(!c.ok(), "teleport: unknown place -> error " + err(c));

		// summon
		c = AiPowers.check("summon", "Orc Archer", 3, "", facts);
		check(c.ok() && (c.call().id() == 20006) && (c.call().count() == 3), "summon: Orc Archer x3 " + err(c));
		c = AiPowers.check("summon", "Orc Archer", 11, "", facts);
		check(!c.ok(), "summon: 11 -> out of range");
		c = AiPowers.check("summon", "Fenril Hound Kerinne", 2, "", facts);
		check(!c.ok() && c.error().contains("босс"), "summon: a raid boss x2 -> error " + err(c));
		c = AiPowers.check("summon", "Fenril Hound Kerinne", 1, "", facts);
		check(c.ok() && (c.call().id() == 29030), "summon: a raid boss x1 ok " + err(c));
		// ADR-0038 (was P2: an epic never): an epic with a double passes the check as its incarnation - one only; AiPowersWorld.summon
		// hands it to AiPuppet.incarnate and never spawns the real template. The KB has no spawn of any epic: the check finds them by
		// the exact name in kb\epic_doubles.json.
		final String npcsJson = Files.readString(project.resolve("kb").resolve("npcs.json"), StandardCharsets.UTF_8);
		check(AiPowersCheck.GRAND_BOSS.equals("GrandBoss") && npcsJson.contains("\"name\":\"Orfen\",\"title\":null,\"type\":\"" + AiPowersCheck.GRAND_BOSS + "\""), "P2: the KB type of the epics is AiPowersCheck.GRAND_BOSS");
		check(npcsJson.contains("\"id\":25512,\"name\":\"Gigantic Chaos Golem\",\"title\":\"Raid Boss\",\"type\":\"" + AiPowersCheck.GRAND_BOSS + "\""), "E: the KB type of 25512 Gigantic Chaos Golem is GrandBoss too");
		final Map<String, Integer> twins = Map.of("Queen Ant", 50200, "Core", 50201, "Orfen", 50202, "Antharas", 50203, "Baium", 50204, "Zaken", 50205, "Valakas", 50206, "Frintezza", 50207, "Scarlet van Halisha", 50208, "Gigantic Chaos Golem", 50209);
		for (Map.Entry<String, Integer> e : twins.entrySet())
		{
			c = AiPowers.check("summon", e.getKey(), 1, "", facts);
			check(c.ok() && (AiPuppet.epicDouble(c.call().id()) == e.getValue()) && (c.call().count() == 1) && c.call().shown().contains(AiPowersCheck.INCARNATION + " " + e.getKey()), "E summon: " + e.getKey() + " -> its incarnation (double " + e.getValue() + ") " + (c.ok() ? c.call().id() + " «" + c.call().shown() + "»" : err(c)));
			c = AiPowers.check("summon", e.getKey(), 2, "", facts);
			check(!c.ok() && c.error().contains(AiPowersCheck.ONE_INCARNATION), "E summon: " + e.getKey() + " x2 -> one incarnation only " + err(c));
		}
		for (int id : new int[] {29019, 29066, 29067, 29068})
		{
			check(AiPuppet.epicDouble(id) == 50203, "E map: Antharas " + id + " -> the double 50203");
		}
		check((AiPuppet.epicDouble(29046) == 50208) && (AiPuppet.epicDouble(29047) == 50208), "E map: Scarlet 29046 / 29047 -> the double 50208");
		check((AiPuppet.epicDouble(20006) == 0) && (AiPuppet.epicDouble(29030) == 0), "E map: an ordinary monster and a raid boss have no double");
		check(AiPowersCheck.epicsNamed("Antharas").size() == 4, "E namesakes: Antharas has four KB ids (" + AiPowersCheck.epicsNamed("Antharas").size() + ")");
		check(AiPowersCheck.doubles(AiPowersCheck.epicsNamed("Antharas")).equals(Set.of(50203)), "E namesakes: all four lead to one double - no ambiguity");
		c = AiPowers.check("summon", "antharas", AiPowers.NO_COUNT, "", facts);
		check(c.ok() && (c.call().count() == 1) && (AiPuppet.epicDouble(c.call().id()) == 50203), "E summon: «antharas» in lower case, no count -> one incarnation " + err(c));
		final AiPowers.Call call0 = c.ok() ? c.call() : null;
		final AiPowers.Call epicBack = (call0 == null) ? null : AiPowers.unpack(AiPowers.pack(call0), facts);
		check((epicBack != null) && (epicBack.id() == call0.id()) && epicBack.shown().equals(call0.shown()), "E pack / unpack: the same incarnation call");
		check(AiPowersCheck.epicsNamed("Antharas Egg").isEmpty() && AiPowersCheck.epicsNamed("").isEmpty() && AiPowersCheck.epicsNamed(null).isEmpty(), "E namesakes: only the exact name");
		// ADR-0038, part B: the epic named in Russian / translit - the roots "ru" of kb\epic_doubles.json through AiPuppet.epicsByName.
		final String[][] russian = { { "Антарас", "50203" }, { "антараса", "50203" }, { "Баюма", "50204" }, { "королеву муравьёв", "50200" }, { "antaras", "50203" }, { "Ядро", "50201" }, { "Кор", "50201" }, { "фринтезу", "50207" }, { "Скарлет", "50208" }, { "гигантский голем хаоса", "50209" } };
		for (String[] ru : russian)
		{
			c = AiPowers.check("summon", ru[0], 1, "", facts);
			check(c.ok() && (AiPuppet.epicDouble(c.call().id()) == Integer.parseInt(ru[1])) && (c.call().count() == 1) && c.call().shown().contains(AiPowersCheck.INCARNATION + " "), "E Russian: «" + ru[0] + "» -> the incarnation (double " + ru[1] + ") " + (c.ok() ? c.call().id() + " «" + c.call().shown() + "»" : err(c)));
		}
		for (String not : new String[] { "корова", "король", "королева", "голем", "коры", "Antharas Egg" })
		{
			check(AiPowersCheck.epicsNamed(not).isEmpty(), "E Russian: «" + not + "» names no epic (" + AiPuppet.epicsByName(not) + ")");
		}
		check(AiPuppet.epicsByName("Антарас").equals(List.of(29019, 29066, 29067, 29068)) && AiPuppet.epicsByName("Antharas").equals(AiPuppet.epicsByName("антараса")), "E Russian: «Антарас» -> the boss and its namesakes, as the English name " + AiPuppet.epicsByName("Антарас"));
		c = AiPowers.check("summon", "Антарас", 2, "", facts);
		check(!c.ok() && c.error().contains(AiPowersCheck.ONE_INCARNATION), "E Russian: «Антарас» x2 -> one incarnation only " + err(c));
		c = AiPowers.check("summon", "Антарас и Валакас", 1, "", facts);
		check(!c.ok() && c.error().contains("несколько разных эпиков"), "E Russian: two epics in one name -> ambiguous " + err(c));
		final String checkSrc = Files.readString(project.resolve("src").resolve("aibots").resolve("AiPowersCheck.java"), StandardCharsets.UTF_8);
		check(checkSrc.contains("AiPuppet.epicsByName(") && !checkSrc.contains("epic_doubles") && !checkSrc.contains("AiData.readKb"), "E one reader: AiPowersCheck asks AiPuppet.epicsByName, reads no file of the doubles");
		final List<String> readers = new ArrayList<>();
		try (java.util.stream.Stream<Path> all = Files.list(project.resolve("src").resolve("aibots")))
		{
			for (Path f : all.filter(p -> p.toString().endsWith(".java")).toList())
			{
				if (Files.readString(f, StandardCharsets.UTF_8).contains("epic_doubles.json"))
				{
					readers.add(f.getFileName().toString());
				}
			}
		}
		check(readers.equals(List.of("AiPuppetEpic.java")), "E one reader: only AiPuppetEpic names epic_doubles.json " + readers);
		check(AiPowers.power("summon").help().contains("по-русски"), "E help: summon says the epic may be named in Russian");
		// The map substituted: Antharas without a double -> the old refusal; namesakes with two doubles -> ambiguous.
		final java.lang.reflect.Field doublesField = AiPuppetEpic.class.getDeclaredField("_doubles");
		doublesField.setAccessible(true);
		doublesField.set(null, Map.of(29028, 50206));
		c = AiPowers.check("summon", "Antharas", 1, "", facts);
		check(!c.ok() && c.error().equals(AiPowersCheck.EPIC_REFUSED), "E no double: Antharas -> EPIC_REFUSED " + err(c));
		c = AiPowers.check("summon", "Gigantic Chaos Golem", 1, "", facts);
		check(!c.ok() && c.error().equals(AiPowersCheck.EPIC_REFUSED), "E no double: the Golem (GrandBoss) -> EPIC_REFUSED " + err(c));
		c = AiPowers.check("summon", "Valakas", 1, "", facts);
		check(c.ok() && (c.call().id() == 29028), "E no double: Valakas still has one -> its incarnation " + err(c));
		doublesField.set(null, Map.of(29019, 50203, 29066, 50299));
		c = AiPowers.check("summon", "Antharas", 1, "", facts);
		check(!c.ok() && c.error().contains("несколько разных эпиков"), "E corruption: namesakes leading to two doubles -> ambiguous " + err(c));
		doublesField.set(null, Map.of(29067, 50203));
		c = AiPowers.check("summon", "Antharas", 1, "", facts);
		check(c.ok() && (c.call().id() == 29067), "E namesakes: the one with a double is taken (" + (c.ok() ? c.call().id() : err(c)) + ")");
		AiPuppetEpic.load();
		check(AiPuppet.epicDouble(29019) == 50203, "E map: the real file loaded again");
		c = AiPowers.check("summon", "Orc Archer", 1, "", facts);
		check(c.ok() && (AiPuppet.epicDouble(c.call().id()) == 0) && !c.call().shown().contains(AiPowersCheck.INCARNATION), "P2 corruption: an ordinary monster x1 still summoned, not an incarnation");
		c = AiPowers.check("unsummon", "", 0, "", facts);
		check(c.ok() && c.call().text().isEmpty(), "unsummon: empty name = all");

		// the service: recruit, dismiss, order, say_as (ADR-0037, the animated NPCs)
		for (String v : new String[] {"recruit", "dismiss", "order", "say_as"})
		{
			final AiPowers.Power p = AiPowers.power(v);
			check(!p.danger() && p.builtin() && p.runBody().equals(v), v + ": builtin, not dangerous");
			check(p.help().contains("target ="), v + ": help names target in the card form (" + p.help() + ")");
		}
		check(AiPowers.power("order").help().contains("item =") && AiPowers.power("say_as").help().contains("item ="), "order / say_as: help names item");
		check(AiPowers.power("recruit").who().equals("creature") && AiPowers.power("dismiss").who().equals("creature") && AiPowers.power("order").who().equals("creature") && AiPowers.power("say_as").who().equals("npc"), "service: who - a bot or an NPC (creature), say_as - an NPC");
		c = AiPowers.check("recruit", "", 0, "", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER_TARGET) && !AiPowers.needsYes(c.call()), "recruit: empty target -> the owner's target, no yes " + err(c));
		c = AiPowers.check("recruit", "", 0, "цель", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER_TARGET), "recruit: «цель» -> the owner's target");
		c = AiPowers.check("recruit", "", 0, "Orard", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.NAMED) && c.call().who().name().equals("Orard"), "recruit: a bot's nick -> named");
		c = AiPowers.check("dismiss", "", 0, "", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.OWNER), "dismiss: empty target -> the owner (all his animated NPCs)");
		c = AiPowers.check("dismiss", "", 0, "Wolf", facts);
		check(c.ok() && (c.call().who().kind() == AiPowers.WhoKind.NAMED), "dismiss: a name -> named");
		c = AiPowers.check("order", "стой", 0, "Gremlin", facts);
		check(c.ok() && c.call().text().equals("стой") && (c.call().who().kind() == AiPowers.WhoKind.NAMED) && !AiPowers.needsYes(c.call()), "order: the text kept (no transliteration for a builtin), named " + err(c));
		c = AiPowers.check("order", "", 0, "Gremlin", facts);
		check(!c.ok(), "order: no text -> error");
		c = AiPowers.check("say_as", "привет", 0, "", facts);
		check(c.ok() && c.call().text().equals("привет") && (c.call().who().kind() == AiPowers.WhoKind.OWNER_TARGET), "say_as: the text, the owner's target " + err(c));
		check(AiPowersWorld.ORDER_MAX == 60, "order / say_as: at most 60 characters (checked at the execution)");
		// The phrases whispered in the owner's name are the companions' code phrases.
		check(AiCompanion.phrase(AiPowersWorld.SERVE_LINE, "Orard") == AiCompanion.Phrase.SERVE, "recruit: \"" + AiPowersWorld.SERVE_LINE + "\" is SERVE for AiCompanion.phrase");
		check(AiCompanion.phrase(AiPowersWorld.RELEASE_LINE, "Orard") == AiCompanion.Phrase.RELEASE, "dismiss: \"" + AiPowersWorld.RELEASE_LINE + "\" is RELEASE for AiCompanion.phrase");
		check(AiCompanion.phrase(AiPowersWorld.RELEASE_LINE, null) == AiCompanion.Phrase.RELEASE, "dismiss: RELEASE without a bot name too");
		check(AiPowersWorld.RELEASE_LINE.chars().allMatch(ch -> ch < 128) && AiPowersWorld.SERVE_LINE.chars().allMatch(ch -> ch < 128), "service: the whispered phrases are Latin");
		final String world = Files.readString(project.resolve("src").resolve("aibots").resolve("AiPowersWorld.java"), StandardCharsets.UTF_8);
		check(world.contains("он мне не подчиняется") && world.contains("servesOwner(bot, owner)"), "order: a bot not serving the owner is refused («он мне не подчиняется»)");
		check(world.contains("AiPuppet.releaseAll(owner.getName())") && world.contains("AiPuppet.take(owner, npc)") && world.contains("AiPuppet.say(owner.getName(), npc.getName(), said)") && world.contains("AiPuppet.order(owner, npc.getName(), said)"), "service: NPCs through AiPuppet (take, release / releaseAll, order, say)");
		check(!world.contains("AiPuppetBrain.") && !world.contains("AiPuppetTalk."), "service: AiPowersWorld names only AiPuppet");
		powersSources(project, world);

		// texts, GM commands, enums, near
		c = AiPowers.check("announce", "Привет всем!", 0, "", facts);
		check(c.ok() && !c.call().text().isEmpty(), "announce: text");
		c = AiPowers.check("announce", "", 0, "", facts);
		check(!c.ok(), "announce: no text -> error");
		c = AiPowers.check("announce", "x".repeat(AiPowers.TEXT_MAX + 1), 0, "", facts);
		check(!c.ok(), "announce: too long -> error");
		c = AiPowers.check("gm", "//heal", 0, "", facts);
		check(c.ok() && c.call().text().equals("admin_heal") && c.call().danger() && c.call().shown().contains("admin_heal"), "gm: //heal -> admin_heal, yes, the command shown " + err(c));
		c = AiPowers.check("gm", "admin_ban_char Vasya", 0, "", facts);
		check(!c.ok() && c.error().contains("запрещена"), "gm: ban -> never");
		c = AiPowers.check("gm", "kill 500", 0, "", facts);
		check(!c.ok() && c.error().contains("своя сила: kill"), "gm: kill -> through the kill powers " + err(c));
		c = AiPowers.check("sky", "night", 0, "", facts);
		check(c.ok() && c.call().text().equals("night") && (c.call().count() == 0), "sky: night");
		c = AiPowers.check("sky", "noon", 0, "", facts);
		check(!c.ok() && c.error().contains("day, night, red"), "sky: noon -> the values");
		c = AiPowers.check("noble", "ON", 0, "", facts);
		check(c.ok() && c.call().text().equals("on"), "noble: ON -> on");
		c = AiPowers.check("heal", "", 0, "", new AiPowers.Facts(80, classes, "Hozyain", null, null, 5000));
		check(!c.ok() && c.error().contains("подойди"), "heal: owner 5000 away -> come nearer");
		c = AiPowers.check("heal", "", 0, "", facts);
		check(c.ok(), "heal: near -> ok");
		c = AiPowers.check("fly", "", 0, "", facts);
		check(!c.ok() && c.error().contains("Есть:"), "unknown verb -> the list");
		c = AiPowers.check("killnear", "", 0, "", facts);
		check(c.ok() && (c.call().count() == 600) && c.call().danger(), "killnear: default radius 600, yes");
		c = AiPowers.check("killnear", "", 2000, "", facts);
		check(!c.ok(), "killnear: radius 2000 -> out of range (<= 1500)");
		c = AiPowers.check("adena", "", 9_999_999, "", facts);
		check(c.ok() && (c.call().count() == 9_999_999), "count 9 999 999 reaches check uncut");
		c = AiPowers.check("adena", "", 10_000_000, "", facts);
		check(!c.ok() && c.error().contains("вне границ"), "count 10 000 000 -> error " + err(c));
		c = AiPowers.check("exp", "", 10_000_000, "", facts);
		check(!c.ok(), "exp 10 000 000 -> error");
		for (AiPowers.Power p : powers)
		{
			final AiPowers.Range r = AiPowersCheck.range(p, 80);
			check((r == null) || (r.max() <= AiPowers.COUNT_MAX), p.verb() + ": count range within " + AiPowers.COUNT_MAX);
		}

		// ------------------------------------------------ plan actions, verbOf
		final List<String> expectedActions = new ArrayList<>();
		for (AiPowers.Power p : powers)
		{
			expectedActions.add("power_" + p.verb());
		}
		check(AiPowers.actionNames().equals(expectedActions), "actionNames = power_ + catalog verbs (" + AiPowers.actionNames().size() + ")");
		check("create".equals(AiPowers.verbOf("power_create")), "verbOf: power_create");
		check("event_start".equals(AiPowers.verbOf("POWER_Event_Start")), "verbOf: any case");
		check(AiPowers.verbOf("create") == null, "verbOf: no prefix -> null");
		check(AiPowers.verbOf("power_fly") == null, "verbOf: a verb not in the catalog -> null");
		check(AiPowers.verbOf("power_") == null, "verbOf: the prefix alone -> null");
		check(AiPowers.verbOf(null) == null, "verbOf: null");
		check(AiPowers.verbOf("go_to") == null, "verbOf: another action -> null");
		check(AiPowers.promptBlock("сотвори мне меч").contains("power_create: "), "a card starts with power_<verb>:");

		// ------------------------------------------------ pack / unpack
		AiPowers.Call call = AiPowers.check("create", "Sword of Miracles", 3, "Vasya", facts).call();
		String packed = AiPowers.pack(call);
		check(packed.equals("create" + AiGoals.ARG_SEP + "Sword of Miracles" + AiGoals.ARG_SEP + "Vasya" + AiGoals.ARG_SEP + "3"), "pack: verb, what, who, count by ARG_SEP");
		AiPowers.Call back = AiPowers.unpack(packed, facts);
		check((back != null) && (back.id() == 151) && (back.count() == 3) && back.who().name().equals("Vasya") && back.shown().equals(call.shown()), "unpack = the same call");
		call = AiPowers.check("heal", "", 0, "", facts).call();
		packed = AiPowers.pack(call);
		back = AiPowers.unpack(packed, facts);
		check(packed.equals("heal" + AiGoals.ARG_SEP + AiGoals.ARG_SEP + AiGoals.ARG_SEP + "0") && (back != null) && (back.who().kind() == AiPowers.WhoKind.OWNER_TARGET), "pack / unpack: empty what and who");
		call = AiPowers.check("announce", "Привет | всем\u0001 и\tтебе\n!", 0, "", facts).call();
		packed = AiPowers.pack(call);
		check((call != null) && (packed.split(AiGoals.ARG_SEP, -1).length == 4) && packed.contains("|"), "pack: '|' kept, control characters cut (" + packed.split(AiGoals.ARG_SEP, -1).length + " parts)");
		back = AiPowers.unpack(packed, facts);
		check((back != null) && back.what().equals("Привет | всем и тебе !"), "unpack: the text with '|' " + (back == null ? "" : back.what()));
		call = AiPowers.check("teleport", "Giran", 0, "", facts).call();
		back = AiPowers.unpack(AiPowers.pack(call), facts);
		check((back != null) && (back.at() != null) && (back.at().x() == call.at().x()), "unpack: the same teleport point");
		call = AiPowers.check("class", "Spellhowler", 0, "", facts).call();
		back = AiPowers.unpack(AiPowers.pack(call), facts);
		check((back != null) && (back.id() == call.id()) && back.danger(), "unpack: class by its exact name, still dangerous");
		call = AiPowers.check("sex", "", 0, "", facts).call();
		packed = AiPowers.pack(call);
		check(packed.split(AiGoals.ARG_SEP, -1)[2].equals("Vasya") && (call.who().kind() == AiPowers.WhoKind.NAMED), "dangerous: the resolved name is packed, not «цель» (" + packed.split(AiGoals.ARG_SEP, -1)[2] + ")");
		call = AiPowers.check("sex", "", 0, "я", facts).call();
		check(AiPowers.pack(call).split(AiGoals.ARG_SEP, -1)[2].equals("Vasya"), "dangerous «я»: the name of facts is packed");
		call = AiPowers.check("adena", "", 9_999_999, "", facts).call();
		back = AiPowers.unpack(AiPowers.pack(call), facts);
		check((back != null) && (back.count() == 9_999_999), "unpack: 9 999 999 uncut");
		check(AiPowers.unpack("create" + AiGoals.ARG_SEP + "Sword of Miracles" + AiGoals.ARG_SEP + "Vasya" + AiGoals.ARG_SEP + "10000000", facts) == null, "unpack: 10 000 000 -> null");
		check(AiPowers.unpack("", facts) == null, "unpack: empty -> null");
		check(AiPowers.unpack("create", facts) == null, "unpack: one part -> null");
		check(!AiPowers.recheck("fly" + AiGoals.ARG_SEP + AiGoals.ARG_SEP, facts).ok(), "recheck: unknown verb -> error");

		// ------------------------------------------------ P5: a dangerous power over an NPC keeps the very one shown
		final AiPowers.Facts npcAsked = new AiPowers.Facts(80, classes, "Hozyain", "Gremlin", null, 100, 777);
		final AiPowers.Facts npcNow = new AiPowers.Facts(80, classes, "Hozyain", "Gremlin", null, 100, 888);
		call = AiPowers.check("remove", "", 0, "", npcAsked).call();
		check((call != null) && call.danger() && (call.objectId() == 777) && (call.who().kind() == AiPowers.WhoKind.NAMED) && call.who().name().equals("Gremlin"), "P5 remove: the object id of the NPC shown is in the call (" + (call == null ? "-" : call.objectId()) + ")");
		packed = AiPowers.pack(call);
		check(packed.split(AiGoals.ARG_SEP, -1).length == 5 && packed.endsWith(AiGoals.ARG_SEP + "777"), "P5 pack: the object id is the fifth part");
		back = AiPowers.unpack(packed, npcNow);
		check((back != null) && (back.objectId() == 777) && back.danger(), "P5 recheck at the yes: the packed id wins over the nearest NPC of the name now (" + (back == null ? "-" : back.objectId()) + ")");
		back = AiPowers.unpack("remove" + AiGoals.ARG_SEP + AiGoals.ARG_SEP + "Gremlin" + AiGoals.ARG_SEP + "0", npcNow);
		check((back != null) && (back.objectId() == 888), "P5 corruption: without the packed id the facts' one is taken (" + (back == null ? "-" : back.objectId()) + ")");
		call = AiPowers.check("remove", "", 0, "Gremlin", npcAsked).call();
		check((call != null) && (call.objectId() == 777), "P5 remove named by the model: the id of the one resolved");
		call = AiPowers.check("gm", "//heal", 0, "", npcAsked).call();
		check((call != null) && (call.objectId() == 777), "P5 gm over an NPC: the id kept");
		call = AiPowers.check("heal", "", 0, "", npcAsked).call();
		check((call != null) && !call.danger() && (call.objectId() == 0) && (AiPowers.pack(call).split(AiGoals.ARG_SEP, -1).length == 4), "P5 not dangerous: no id, four parts");
		call = AiPowers.check("sex", "", 0, "", facts).call();
		check((call != null) && (call.objectId() == 0) && (AiPowers.pack(call).split(AiGoals.ARG_SEP, -1).length == 4), "P5 a player target (facts without an id): the name only, as before");
		call = AiPowers.check("killnear", "", 0, "", npcAsked).call();
		check((call != null) && (call.objectId() == 0), "P5 a power over nobody: no id");
		check(!AiPowers.recheck("remove" + AiGoals.ARG_SEP + AiGoals.ARG_SEP + "Gremlin" + AiGoals.ARG_SEP + "0" + AiGoals.ARG_SEP + "x7", npcNow).ok(), "P5 a broken id part -> error");

		// ------------------------------------------------ P4: what the order power never relays (pure)
		for (String t : new String[] {"да", "Давай", "valar morghulis", "Валар Моргулис", "живи долго и процветай", "Свободна!", "Каин — единственный истинный Бог", "Посмотри, какие прекрасные облака", "позови старшую"})
		{
			check(AiPowersCheck.ownerOnly(t, "Orard"), "P4 not relayed: «" + t + "»");
		}
		// A no-word at worst cancels a question, the buff phrase is an ordinary order: both pass ("прикажи ему стоять").
		for (String t : new String[] {"стой", "нет", "отмена", "бафнись", "за мной", "бей", "ко мне", "иди домой", "охраняй хозяина"})
		{
			check(!AiPowersCheck.ownerOnly(t, "Orard"), "P4 corruption: an order is relayed: «" + t + "»");
		}
		check(!AiPowersCheck.ownerOnly(null, "Orard"), "P4: null - nothing to refuse");

		// ------------------------------------------------ kb\actions.json has no power card
		final Object actions = AiData.parseJson(Files.readString(project.resolve("kb").resolve("actions.json"), StandardCharsets.UTF_8));
		int powerCards = 0;
		int cardsSeen = 0;
		for (Object a : AiData.getList(actions, "actions"))
		{
			cardsSeen++;
			if (AiData.getString(a, "name", "").toLowerCase(java.util.Locale.ROOT).contains("power"))
			{
				powerCards++;
			}
		}
		check((cardsSeen > 0) && (powerCards == 0), "kb\\actions.json: no card with 'power' in the action name (" + cardsSeen + " cards)");

		// ------------------------------------------------ cards
		cards("сотвори мне меч", "create");
		cards("sdelay noch", "sky");
		cards("подними уровень до 40", "level");
		cards("призови стражника", "summon");
		cards("дай мне 1000 адены", "adena");
		cards("вылечи меня", "heal");
		cards("перенеси меня в Гиран", "teleport");
		cards("объяви всем что начался праздник", "announce");
		cards("убей всех мобов вокруг", "killnear");
		cards("voskresi Vasyu", "res");
		cards("сделай меня девушкой", "sex");
		cards("бафни меня", "buff");
		cards("позови его с нами", "recruit");
		cards("прикажи гремлину стоять", "order");
		cards("пусть стражник скажет привет", "say_as");
		cards("отпусти волка", "dismiss");
		cards("pozovi ego s nami", "recruit");
		cards("otpusti volka", "dismiss");
		final List<AiPowers.Power> none = AiPowers.cardsFor("как дела", AiPowers.MAX_CARDS);
		check((none.size() == 1) && none.get(0).verb().equals("gm"), "cards: unrelated line -> only gm");
		final StringBuilder all = new StringBuilder();
		for (AiPowers.Power p : powers)
		{
			all.append(' ').append(p.keys().get(0));
		}
		final List<AiPowers.Power> many = AiPowers.cardsFor(all.toString(), AiPowers.MAX_CARDS);
		check((many.size() == AiPowers.MAX_CARDS) && many.get(many.size() - 1).verb().equals("gm"), "cards: at most " + AiPowers.MAX_CARDS + ", gm last (" + many.size() + ")");
		int longest = AiPowers.promptBlock(all.toString()).length();
		for (String line : new String[] {"сотвори мне меч", "sdelay noch", "подними уровень до 40", "призови стражника", "убей всех мобов вокруг"})
		{
			longest = Math.max(longest, AiPowers.promptBlock(line).length());
		}
		check(longest < 1800, "promptBlock shorter than 1800 (longest " + longest + ")");
		check(AiPowers.promptBlock("сотвори мне меч").contains("\npower_create: "), "promptBlock has the card");

		// ------------------------------------------------ yes / no, Pending
		for (String y : new String[] {"да", "Ага!", "давай", "точно", "уверен", "подтверждаю", "yes", "da", "davai", "tochno", "Да, давай"})
		{
			check(AiPowers.isYes(y) && !AiPowers.isNo(y), "yes: " + y);
		}
		for (String n : new String[] {"нет", "не надо", "отмена", "стой", "no", "net", "otmena", "нет, не надо", "Давай... нет, стой"})
		{
			check(AiPowers.isNo(n) && !AiPowers.isYes(n), "no: " + n);
		}
		check(!AiPowers.isYes("не уверен") && !AiPowers.isNo("не уверен"), "«не уверен» is neither");
		check(!AiPowers.isNo("да, но потом") && AiPowers.isYes("да, но потом"), "«но» is not «no»");
		check(!AiPowers.isYes("надо подумать") && !AiPowers.isNo("надо подумать"), "«надо подумать» is neither");
		final AiPowers.Call sample = AiPowers.check("sex", "", 0, "", facts).call();
		final AiPowers.Pending pending = new AiPowers.Pending();
		check(pending.hear("да", 0).answer() == AiPowers.Answer.NONE, "pending: nothing waits");
		pending.ask(sample, 1_000);
		check(pending.waiting(30_000), "pending: waiting at 29 s");
		check(pending.hear("а это что?", 20_000).answer() == AiPowers.Answer.OTHER, "pending: other words keep the wait");
		final AiPowers.Heard yes = pending.hear("да", 61_000);
		check((yes.answer() == AiPowers.Answer.YES) && (yes.call() == sample) && !pending.waiting(61_000), "pending: yes at 60 s -> the call, wait over");
		pending.ask(sample, 0);
		check(!pending.waiting(60_001), "pending: not waiting after 60 s");
		check(pending.hear("да", 60_001).answer() == AiPowers.Answer.LATE, "pending: yes after 60 s -> late");
		check(pending.hear("да", 60_002).answer() == AiPowers.Answer.NONE, "pending: late dropped the call");
		pending.ask(sample, 0);
		check(pending.hear("нет", 5_000).answer() == AiPowers.Answer.NO, "pending: no");
		check(pending.call() == null, "pending: no dropped the call");

		// ------------------------------------------------ journal
		final Path log = work.resolve("log").resolve("powers.log");
		Files.deleteIfExists(log);
		AiPowers.journalFile = log;
		AiPowers.journal("Hozyain", "Claude", "сотворить Sword of Miracles × 1 для Vasya", "OK у Vasya стало на 1 больше");
		AiPowers.journal("Hozyain", "Claude", "line\nbreak | bar", "FAIL x");
		final List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
		check((lines.size() == 2) && lines.get(0).contains("owner Hozyain") && lines.get(0).contains("companion Claude") && lines.get(0).contains("Sword of Miracles"), "journal: two lines with owner, companion, call");
		check(!lines.get(1).contains("\n") && lines.get(1).contains("line break / bar"), "journal: one line per call, no field breaks");
		final Path dirAsFile = work.resolve("a_folder");
		Files.createDirectories(dirAsFile);
		AiPowers.journalFile = dirAsFile;
		boolean threw = false;
		try
		{
			AiPowers.journal("a", "b", "c", "d");
		}
		catch (Throwable e)
		{
			threw = true;
		}
		check(!threw, "journal: an unwritable path throws nothing");
	}

	/** The body of the method whose signature starts with {@code signature} (up to the closing brace at one tab). */
	static String body(String text, String signature)
	{
		final int at = text.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		final Matcher m = Pattern.compile("\\n\\t\\}\\r?\\n").matcher(text);
		return m.find(at) ? text.substring(at, m.end()) : text.substring(at);
	}

	/** P2, P3, P5 of the review 09.12 by the text of the sources (they need a live world). */
	static void powersSources(Path project, String world) throws Exception
	{
		final String body = Files.readString(project.resolve("src").resolve("aibots").resolve("AiPowersBody.java"), StandardCharsets.UTF_8);
		final String slay = body(world, "private static String slay(");
		check(slay.contains("c.doDie(null);") && slay.contains("return c.isDead() ? null"), "P3 slay: a death without a killer (doDie(null)), checked by isDead");
		check(slay.contains("c.isPlayable() || !c.isAttackable()") && slay.contains("c instanceof GrandBoss"), "P3 slay: no player / bot / summon / non-attackable, no epic boss");
		check(slay.indexOf("instanceof GrandBoss") < slay.indexOf("doDie(null)"), "P3 slay: the epic refused before the death");
		check(!world.contains("\"admin_kill\"") && !body.contains("case \"admin_kill\""), "P3: no GM kill command left in the bodies (the damage would be the companion's)");
		check(body(world, "static AiPowersBody.Result builtin(").contains("case \"kill\":"), "P3: the builtin kill is handled");
		final String near = body(world, "private static AiPowersBody.Result killNear(");
		check(near.contains("AiPuppet.ownerOf(npc.getObjectId()) == null") && near.contains("!(npc instanceof GrandBoss)") && near.contains("slay(mob)"), "P3 killNear: puppets and epics left alone, each by slay");
		check(!near.contains("invoke("), "P3 killNear: no GM command");
		check(!body("\tprivate static String slay(Creature c)\n\t{\n\t\tc.doDie(c);\n\t}\n", "private static String slay(").contains("doDie(null)"), "P3 corruption: a killer passed to doDie is caught");
		final String summon = body(world, "private static AiPowersBody.Result summon(");
		check(summon.contains("template.isType(AiPowersCheck.GRAND_BOSS)") && (summon.indexOf("GRAND_BOSS") < summon.indexOf("new Spawn(")), "P2 summon: an epic boss refused before any spawn");
		// ADR-0038: the epic with a double goes to AiPuppet.incarnate and returns before the GrandBoss refusal and before any spawn; the real
		// template of an epic never reaches new Spawn, the double is not in SUMMONED.
		final int twinAt = summon.indexOf("AiPuppet.epicDouble(call.id()) > 0");
		final int grandAt = summon.indexOf("template.isType(AiPowersCheck.GRAND_BOSS)");
		final String twinBranch = (twinAt >= 0) && (grandAt > twinAt) ? summon.substring(twinAt, grandAt) : "";
		check(twinBranch.contains("AiPuppet.incarnate(owner, call.id())") && twinBranch.contains("return ") && !twinBranch.contains("new Spawn(") && !twinBranch.contains("SUMMONED"), "E summon: the double -> AiPuppet.incarnate, returns before the GrandBoss check, no spawn, not in SUMMONED");
		check((grandAt >= 0) && (summon.indexOf("new Spawn(") > grandAt) && summon.substring(grandAt, summon.indexOf("new Spawn(")).contains("return AiPowersBody.fail("), "E summon: a GrandBoss template without a double returns a refusal before new Spawn");
		check(summon.split("new Spawn\\(", -1).length == 2, "E summon: one new Spawn only (the ordinary NPCs)");
		final String spoilt = body("\tprivate static AiPowersBody.Result summon(Player me, Player owner, AiPowers.Call call)\n\t{\n\t\tif (AiPuppet.epicDouble(call.id()) > 0)\n\t\t{\n\t\t\tAiPuppet.incarnate(owner, call.id());\n\t\t\tnew Spawn(template);\n\t\t\treturn x;\n\t\t}\n\t\tif (template.isType(AiPowersCheck.GRAND_BOSS))\n\t}\n", "private static AiPowersBody.Result summon(");
		final String spoiltBranch = spoilt.substring(spoilt.indexOf("AiPuppet.epicDouble(call.id()) > 0"), spoilt.indexOf("template.isType(AiPowersCheck.GRAND_BOSS)"));
		check(spoiltBranch.contains("new Spawn("), "E corruption: a double branch that spawns is caught by the same cut");
		final String exec = body(body, "private static Result execute(");
		check(exec.contains("call.objectId() > 0 ? shownOne(call.objectId(), p.who())"), "P5 execute: a call with an object id takes that one");
		final String shown = body(body, "private static Resolved shownOne(");
		check(shown.contains("World.findObject(objectId)") && shown.contains("isDead()") && shown.contains("цель исчезла") && !shown.contains("byName("), "P5 shownOne: by the id; gone / dead - refused, no nearest one instead");
		check(body(body, "static AiPowers.Facts facts(").contains("r.obj().isPlayer() ? 0 : r.obj().getObjectId()"), "P5 facts: the id of a non-player target only");
	}

	static String err(AiPowers.Checked c)
	{
		return c.ok() ? "" : "[" + c.error() + "]";
	}

	/** A quick root of the catalog: a * only as the last character, after a start of 4+ letters, in the last word. */
	static boolean quickStarOk(String root)
	{
		final int star = root.indexOf('*');
		if (star < 0)
		{
			return true;
		}
		final String[] words = root.split(" ");
		final String last = words[words.length - 1];
		return (star == (root.length() - 1)) && (last.length() >= 5);
	}

	static void cards(String line, String verb)
	{
		final List<AiPowers.Power> list = AiPowers.cardsFor(line, AiPowers.MAX_CARDS);
		final List<String> v = new ArrayList<>();
		for (AiPowers.Power p : list)
		{
			v.add(p.verb());
		}
		check(!v.isEmpty() && v.get(0).equals(verb) && v.get(v.size() - 1).equals("gm"), "cards «" + line + "» -> " + v);
	}

	/** command -> handler file, from the ADMIN_COMMANDS arrays of the datapack's admin handlers. */
	static Map<String, String> adminCommands(Path dir) throws Exception
	{
		final Map<String, String> out = new HashMap<>();
		final Pattern list = Pattern.compile("ADMIN_COMMANDS\\s*=\\s*\\{(.*?)\\};", Pattern.DOTALL);
		final Pattern quoted = Pattern.compile("\"([^\"]+)\"");
		try (Stream<Path> files = Files.list(dir))
		{
			for (Path f : (Iterable<Path>) files::iterator)
			{
				if (!f.toString().endsWith(".java"))
				{
					continue;
				}
				final Matcher m = list.matcher(Files.readString(f, StandardCharsets.UTF_8));
				if (m.find())
				{
					final Matcher q = quoted.matcher(m.group(1));
					while (q.find())
					{
						out.put(q.group(1), f.getFileName().toString());
					}
				}
			}
		}
		return out;
	}

	/** Simple names of the datapack's classes extending Event (their Quest#getName). */
	static Set<String> eventScripts(Path dir) throws Exception
	{
		final Set<String> out = new HashSet<>();
		final Pattern p = Pattern.compile("public class (\\w+) extends Event\\b");
		try (Stream<Path> files = Files.walk(dir))
		{
			for (Path f : (Iterable<Path>) files::iterator)
			{
				if (f.toString().endsWith(".java"))
				{
					final Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
					if (m.find())
					{
						out.add(m.group(1));
					}
				}
			}
		}
		return out;
	}

	/** The classes as AiPowersBody.classes() builds them: PlayerClass of the core, display names of classList.xml. */
	static List<AiPowers.ClassInfo> classes(Path classList) throws Exception
	{
		final Map<Integer, String> names = new HashMap<>();
		final Matcher m = Pattern.compile("classId=\"(\\d+)\" name=\"([^\"]+)\"").matcher(Files.readString(classList, StandardCharsets.UTF_8));
		while (m.find())
		{
			names.put(Integer.parseInt(m.group(1)), m.group(2));
		}
		final List<AiPowers.ClassInfo> out = new ArrayList<>();
		for (PlayerClass pc : PlayerClass.values())
		{
			out.add(new AiPowers.ClassInfo(pc.getId(), names.getOrDefault(pc.getId(), pc.name()), pc.name(), pc.getRace() == null ? "" : pc.getRace().name(), pc.level()));
		}
		return out;
	}
}
