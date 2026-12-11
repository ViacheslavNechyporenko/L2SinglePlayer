package org.l2jmobius.gameserver.aibots;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * ADR-0039 (the second run in the game, 10.12): "hit with a skill" and "hit the area" of the owner's word, run by {@link PuppetTest#main}:
 * <ul>
 * <li>the words: the lines of the owner ("Ударь скиллом", "въеби скилом", "ёбни масухой", "ударь масухой", translit), MASS and SKILL
 * before the attacks, a plain "ударь его" stays ATTACK;</li>
 * <li>the model: MASS is not in the schema, not in the prompt, and no answer of the model gives it (also by the text, with corruption);</li>
 * <li>the pure choices of {@link AiPuppetSkills}: the ordered strike, its walk, the life of the order on own clocks, the mass skill (never a
 * suicide one or a toggle), its radius, and whom a mass strike hits - a stranger monster or a stranger bot; never the owner, his
 * companion, his puppet, a live player, a real epic (the sides by {@link AiPuppetTalk#side});</li>
 * <li>the text: every new path to a hit stands behind {@code AiPuppetBrain.stranger} and {@code AiPuppetBrain.realEpic} (with corruption),
 * the delayed strike checks the puppet again and gathers the targets again, the reuse guard of {@code Creature#disableSkill}; the facts of
 * the core it relies on.</li>
 * </ul>
 */
final class PuppetStrikeTest
{
	private PuppetStrikeTest()
	{
	}

	static void check(boolean c, String what)
	{
		PuppetTest.check(c, what);
	}

	static void run(Path src, Path core) throws Exception
	{
		words();
		model(src);
		ordered();
		mass();
		text(src);
		coreFacts(core);
	}

	// ---------------------------------------------------------------- the words of the owner

	static void words()
	{
		final AiPuppetTalk.Command skill = AiPuppetTalk.Command.SKILL;
		final AiPuppetTalk.Command mass = AiPuppetTalk.Command.MASS;
		// The lines of the owner (10.12).
		PuppetTest.command("Ударь скиллом", skill);
		PuppetTest.command("въеби скилом", skill);
		PuppetTest.command("ёбни масухой", mass);
		PuppetTest.command("ударь масухой", mass);
		// Other forms, speech recognition, translit (the NA client has no Cyrillic).
		PuppetTest.command("Гремлин, ударь скиллом паука", skill);
		PuppetTest.command("бей умением", skill);
		PuppetTest.command("жахни магией", skill);
		PuppetTest.command("долбани заклинанием", skill);
		PuppetTest.command("вьеби скилом", skill);
		PuppetTest.command("udar skilom", skill);
		PuppetTest.command("vebi skillom", skill);
		PuppetTest.command("v'ebi skilom", skill);
		PuppetTest.command("bey umeniem", skill);
		PuppetTest.command("ebni masuhoy", mass);
		PuppetTest.command("udar' massuhoy", mass);
		PuppetTest.command("бей по площади", mass);
		PuppetTest.command("бей массовым", mass);
		PuppetTest.command("ударь аое", mass);
		PuppetTest.command("bej aoe", mass);
		PuppetTest.command("zhahni masovkoy", mass);
		// MASS before SKILL, both before the attacks.
		PuppetTest.command("ударь массовым скиллом", mass);
		PuppetTest.command("ударь масухой всех", mass);
		PuppetTest.command("бей всех скиллом", skill);
		final List<AiPuppetTalk.Command> order = List.of(AiPuppetTalk.Command.values());
		check((order.indexOf(mass) < order.indexOf(skill)) && (order.indexOf(skill) < order.indexOf(AiPuppetTalk.Command.ATTACK_ALL)) && (order.indexOf(AiPuppetTalk.Command.ATTACK_ALL) < order.indexOf(AiPuppetTalk.Command.ATTACK)), "commands: MASS, SKILL, ATTACK_ALL, ATTACK in this order of the checks");
		// The plain hit stays an attack; the new hit words are attacks too.
		PuppetTest.command("ударь его", AiPuppetTalk.Command.ATTACK);
		PuppetTest.command("въеби его", AiPuppetTalk.Command.ATTACK);
		PuppetTest.command("ёбни этого", AiPuppetTalk.Command.ATTACK);
		PuppetTest.command("udar ego", AiPuppetTalk.Command.ATTACK);
		PuppetTest.command("ударь всех", AiPuppetTalk.Command.ATTACK_ALL);
		PuppetTest.command("бей его", AiPuppetTalk.Command.ATTACK);
		// Not commands: a word of a skill without a hit, a negated hit.
		PuppetTest.command("какое у тебя умение?", null);
		PuppetTest.command("масуха у тебя есть?", null);
		PuppetTest.command("не бей скиллом", null);
		PuppetTest.command("не ударь масухой", null);
		PuppetTest.command("расскажи про магию", null);
		// The acts and the acks.
		check((AiPuppetActs.of(skill) == AiPuppetActs.Act.SKILL) && (AiPuppetActs.of(mass) == AiPuppetActs.Act.MASS), "of: SKILL -> SKILL, MASS -> MASS");
		check(!AiPuppetTalk.ack(skill).isEmpty() && !AiPuppetTalk.ack(mass).isEmpty() && !AiPuppetTalk.ack(skill).equals(AiPuppetTalk.ack(mass)), "ack: SKILL \"" + AiPuppetTalk.ack(skill) + "\", MASS \"" + AiPuppetTalk.ack(mass) + "\"");
		check(AiPuppetTalk.SAY_NO_SKILL.equals("Нет у меня такого умения.") && !AiPuppetTalk.SAY_NO_MASS.isEmpty() && AiPuppetTalk.SAY_NOBODY.equals("Некого бить.") && !AiPuppetTalk.SAY_NOT_READY.isEmpty(), "lines: no skill, no mass, nobody to hit, not ready");
	}

	// ---------------------------------------------------------------- the model never gives MASS

	/** MASS is declared hidden from the model, and the schema, the prompt and the parse take only the acts of the model. */
	static boolean massHidden(String acts)
	{
		return acts.matches("(?s).*\\n\\t\\tMASS\\(\"[^\"]*\", false\\);.*") && PuppetTest.block(acts, "static Act actOf(String word)").contains("for (Act a : modelActs())") && PuppetTest.block(acts, "private static String schema()").contains("for (Act a : modelActs())") && PuppetTest.block(acts, "static String system(").contains("for (Act a : modelActs())");
	}

	static void model(Path src) throws Exception
	{
		final Object schema = AiData.parseJson(AiPuppetActs.SCHEMA);
		final List<?> words = AiData.getList(AiData.get(AiData.get(schema, "properties"), "act"), "enum");
		check(words.contains("skill") && !words.contains("mass") && (words.size() == (AiPuppetActs.Act.values().length - 1)), "schema: skill is an act of the model, mass is not (" + words + ")");
		check(!AiPuppetActs.modelActs().contains(AiPuppetActs.Act.MASS) && AiPuppetActs.modelActs().contains(AiPuppetActs.Act.SKILL), "modelActs: SKILL in, MASS out");
		check((AiPuppetActs.actOf("mass") == AiPuppetActs.Act.NONE) && (AiPuppetActs.actOf("skill") == AiPuppetActs.Act.SKILL), "actOf: \"mass\" - none, \"skill\" - skill");
		check(AiPuppetActs.parse(AiData.parseJson("{\"say\":\"Сгинь!\",\"act\":\" MASS \",\"target\":\"\"}")).act() == AiPuppetActs.Act.NONE, "parse: the model writing \"mass\" - none");
		check(AiPuppetActs.parse(AiData.parseJson("{\"say\":\"x\",\"act\":\"skill\",\"target\":\"Road Scavenger\"}")).act() == AiPuppetActs.Act.SKILL, "parse: \"skill\" with a target - skill");
		final String sys = AiPuppetActs.system("Antharas", "", AiPuppetTalk.Kind.EPIC, 79, "Hero", "", false);
		check(sys.contains("- skill: ") && !sys.contains("- mass:") && !sys.contains(AiPuppetActs.Act.MASS.help), "prompt: skill listed, mass not");
		int skill = 0;
		int mass = 0;
		for (int roll = 0; roll < 300; roll++)
		{
			skill += AiPuppetActs.refuses(true, AiPuppetActs.Act.SKILL, roll) ? 1 : 0;
			mass += AiPuppetActs.refuses(true, AiPuppetActs.Act.MASS, roll) ? 1 : 0;
		}
		check((skill == 100) && (mass == 100) && !AiPuppetActs.refuses(false, AiPuppetActs.Act.MASS, 0), "refuses: an epic double refuses SKILL and MASS for 100 of 300 rolls, others never");
		check(AiPuppetChat.actDone(false, AiPuppetActs.Act.SKILL) && AiPuppetChat.actDone(false, AiPuppetActs.Act.MASS) && !AiPuppetChat.actDone(true, AiPuppetActs.Act.SKILL) && !AiPuppetChat.actDone(true, AiPuppetActs.Act.MASS), "actDone: SKILL and MASS as ATTACK - done, not when refused");
		final String acts = PuppetTest.read(src.resolve("AiPuppetActs.java"));
		check(massHidden(acts), "text: MASS(\"...\", false); schema, prompt and actOf take only modelActs()");
		check(!massHidden(acts.replaceFirst("(\\n\\t\\tMASS\\(\"[^\"]*\"), false\\)", "$1)")), "corruption: MASS without \", false\" is caught");
		final String allActs = acts.replace(PuppetTest.block(acts, "static Act actOf(String word)"), PuppetTest.block(acts, "static Act actOf(String word)").replace("for (Act a : modelActs())", "for (Act a : Act.values())"));
		check(!massHidden(allActs), "corruption: actOf over Act.values() is caught");
	}

	// ---------------------------------------------------------------- the ordered strike

	static AiPuppetSkills.Option strike(boolean single, boolean aoe, boolean suicide, boolean toggle, int range, boolean ready, int mp)
	{
		return new AiPuppetSkills.Option(AiPuppetSkills.Use.STRIKE, single, false, aoe, suicide, toggle, mp, range, ready, false);
	}

	static void ordered()
	{
		final AiPuppetSkills.Option near = strike(true, false, false, false, 40, true, 10);
		final AiPuppetSkills.Option far = strike(true, false, false, false, 600, true, 10);
		final AiPuppetSkills.Option melee = strike(true, false, false, false, -1, true, 10);
		check(AiPuppetSkills.chooseOrdered(List.of(near, far), 100, 40) == 1, "ordered: the longest reach of the fitting strikes");
		check(AiPuppetSkills.chooseOrdered(List.of(melee, near), 100, 80) == 0, "ordered: no cast range - the reach of the hit counts");
		check(AiPuppetSkills.chooseOrdered(List.of(strike(false, true, false, false, 900, true, 10)), 100, 40) == -1, "ordered: a mass skill - never");
		check(AiPuppetSkills.chooseOrdered(List.of(strike(true, false, true, false, 900, true, 10)), 100, 40) == -1, "ordered: a suicide one - never");
		check(AiPuppetSkills.chooseOrdered(List.of(strike(true, false, false, true, 900, true, 10)), 100, 40) == -1, "ordered: a toggle - never");
		check(AiPuppetSkills.chooseOrdered(List.of(strike(false, false, false, false, 900, true, 10)), 100, 40) == -1, "ordered: not ONE - no");
		check(AiPuppetSkills.chooseOrdered(List.of(strike(true, false, false, false, 900, false, 10), near), 100, 40) == 1, "ordered: not ready (reuse, muted) - another one");
		check(AiPuppetSkills.chooseOrdered(List.of(far), 10, 40) == -1, "ordered: MP not more than the cost - no");
		check(AiPuppetSkills.chooseOrdered(List.of(new AiPuppetSkills.Option(AiPuppetSkills.Use.HEAL, true, false, false, false, false, 10, 600, true, false)), 100, 40) == -1, "ordered: a heal is no strike");
		check(AiPuppetSkills.strikeKind(near) && !AiPuppetSkills.strikeKind(strike(true, true, false, false, 40, true, 1)), "strikeKind: one target yes, mass no");
		// The walk: no roll, the distance only.
		check(AiPuppetSkills.orderStep(500, 600, 40, true) == AiPuppetSkills.ORDER_CAST, "step: in range and seen - cast");
		check(AiPuppetSkills.orderStep(600, 600, 40, true) == AiPuppetSkills.ORDER_CAST, "step: the range is inclusive");
		check(AiPuppetSkills.orderStep(900, 600, 40, true) == 600, "step: farther - walk to the cast range");
		check(AiPuppetSkills.orderStep(500, 600, 40, false) == 40, "step: unseen - walk to the reach of the hit");
		check(AiPuppetSkills.orderStep(30, 600, 40, false) == AiPuppetSkills.ORDER_NONE, "step: unseen within the reach of the hit - the hand");
		// The life of the order on own clocks.
		final long t0 = 1_000_000L;
		check(AiPuppetSkills.CAST_ORDER_MS == 10_000, "order: " + AiPuppetSkills.CAST_ORDER_MS + " ms (the task)");
		check(!AiPuppetSkills.orderLive(0, t0) && AiPuppetSkills.orderLive(t0, t0) && AiPuppetSkills.orderLive(t0, t0 + 9_999) && !AiPuppetSkills.orderLive(t0, t0 + 10_000) && !AiPuppetSkills.orderLive(t0, t0 + 60_000), "order: none - dead; alive 0..9 999 ms, dead from 10 000 ms");
		check(!AiPuppetSkills.orderLive(t0, t0 - 1), "order: a time before the order (the clock went back) - dead");
	}

	// ---------------------------------------------------------------- the mass strike

	static AiPuppetSkills.Mass mass(boolean aoe, boolean suicide, boolean toggle, boolean damage, boolean ready, int mp)
	{
		return new AiPuppetSkills.Mass(aoe, suicide, toggle, damage, ready, mp);
	}

	/** One creature near the puppet: its side by {@link AiPuppetTalk#side} for the owner "Hero". */
	static AiPuppetSkills.Hit hit(AiPuppetTalk.Striker s, boolean monster, boolean realEpic, boolean puppet)
	{
		final boolean stranger = AiPuppetTalk.side("Hero", s) == AiPuppetTalk.Side.STRANGER;
		return new AiPuppetSkills.Hit(true, false, realEpic, stranger, s.playable(), monster, puppet, true, 100, false, false);
	}

	/** A creature in the open with these facts (a stranger monster by default). */
	static AiPuppetSkills.Hit at(boolean alive, boolean self, boolean sees, double distance)
	{
		return new AiPuppetSkills.Hit(alive, self, false, true, false, true, false, sees, distance, false, false);
	}

	static void mass()
	{
		final AiPuppetSkills.Mass slash = mass(true, false, false, true, true, 10);
		final AiPuppetSkills.Mass paralysis = mass(true, false, false, false, true, 10);
		check(AiPuppetSkills.chooseMass(List.of(paralysis, slash), 100) == 1, "mass: a damage one first");
		check(AiPuppetSkills.chooseMass(List.of(paralysis), 100) == 0, "mass: else an offensive one without damage");
		check(AiPuppetSkills.chooseMass(List.of(mass(true, true, false, true, true, 10)), 100) == -1, "mass: a suicide one - never");
		check(AiPuppetSkills.chooseMass(List.of(mass(true, false, true, true, true, 10)), 100) == -1, "mass: a toggle - never");
		check(AiPuppetSkills.chooseMass(List.of(mass(false, false, false, true, true, 10)), 100) == -1, "mass: not Skill#isAOE - no");
		check(AiPuppetSkills.chooseMass(List.of(mass(true, false, false, true, false, 10)), 100) == -1, "mass: in its reuse - no");
		check(AiPuppetSkills.chooseMass(List.of(slash), 10) == -1, "mass: MP not more than the cost - no");
		check(!AiPuppetSkills.massKind(mass(true, true, false, true, true, 1)) && !AiPuppetSkills.massKind(mass(true, false, true, true, true, 1)) && AiPuppetSkills.massKind(slash), "massKind: never a suicide one or a toggle");
		check(AiPuppetSkills.massRadius(150, 600, 300) == 450, "radius: the affect range plus the own collision radius (Antharas Meteor: 150 + 300)");
		check((AiPuppetSkills.massRadius(0, 600, 50) == 650) && (AiPuppetSkills.massRadius(0, 0, 40) == (AiPuppetSkills.MASS_RADIUS + 40)) && (AiPuppetSkills.massRadius(200, 0, -5) == 200), "radius: no affect range - the cast range, else " + AiPuppetSkills.MASS_RADIUS + "; a negative radius is 0");
		// Whom it hits: the sides as AiPuppetTalk.side gives them for the owner "Hero".
		final AiPuppetTalk.Striker mob = new AiPuppetTalk.Striker(false, null, false, null, false, null);
		final AiPuppetTalk.Striker owner = new AiPuppetTalk.Striker(true, "Hero", false, null, false, null);
		final AiPuppetTalk.Striker companion = new AiPuppetTalk.Striker(true, "Claude", true, "Hero", false, null);
		final AiPuppetTalk.Striker partyBot = new AiPuppetTalk.Striker(true, "Orard", true, null, true, null);
		final AiPuppetTalk.Striker hisPuppet = new AiPuppetTalk.Striker(false, null, false, null, false, "hero");
		final AiPuppetTalk.Striker otherPuppet = new AiPuppetTalk.Striker(false, null, false, null, false, "Stranger");
		final AiPuppetTalk.Striker live = new AiPuppetTalk.Striker(true, "Player2", false, null, false, null);
		final AiPuppetTalk.Striker liveSummon = new AiPuppetTalk.Striker(true, null, false, null, false, null);
		final AiPuppetTalk.Striker bot = new AiPuppetTalk.Striker(true, "Kerrin", true, null, false, null);
		final AiPuppetTalk.Striker otherCompanion = new AiPuppetTalk.Striker(true, "Lyra", true, "Player2", false, null);
		final double r = 300;
		check(AiPuppetSkills.massHits(hit(mob, true, false, false), r), "hits: a stranger monster - yes");
		check(AiPuppetSkills.massHits(hit(bot, false, false, false), r), "hits: a stranger bot - yes");
		check(AiPuppetSkills.massHits(hit(otherCompanion, false, false, false), r), "hits: a bot serving another player (not of the owner's side) - yes");
		check(!AiPuppetSkills.massHits(hit(owner, false, false, false), r), "hits: the owner - never");
		check(!AiPuppetSkills.massHits(hit(companion, false, false, false), r), "hits: his companion on service - never");
		check(!AiPuppetSkills.massHits(hit(partyBot, false, false, false), r), "hits: a bot of his party - never");
		check(!AiPuppetSkills.massHits(hit(hisPuppet, true, false, true), r), "hits: his other puppet - never");
		check(!AiPuppetSkills.massHits(hit(otherPuppet, true, false, true), r), "hits: a puppet of another player - never");
		check(!AiPuppetSkills.massHits(hit(live, false, false, false), r), "hits: a live player - never");
		check(!AiPuppetSkills.massHits(hit(liveSummon, false, false, false), r), "hits: a summon without a known master (a live player's) - never");
		check(!AiPuppetSkills.massHits(hit(mob, true, true, false), r), "hits: a real epic boss (a stranger monster) - never");
		check(!AiPuppetSkills.massHits(hit(mob, false, false, false), r), "hits: a stranger town NPC or guard (not a monster) - never");
		// Review ADR-0039: the NPCs summoned by a power are monsters of nobody for the side - the registry of the powers decides.
		final AiPuppetSkills.Hit wolf = hit(mob, true, false, false);
		check(wolf.stranger() && AiPuppetSkills.massHits(wolf, r), "hits: a wild wolf (a stranger monster, summoned by nobody) - yes");
		check(!AiPuppetSkills.massHits(new AiPuppetSkills.Hit(true, false, false, true, false, true, false, true, 100, true, false), r), "hits: a wolf the owner's companion summoned for him (a stranger for the side) - never");
		check(!AiPuppetSkills.massHits(new AiPuppetSkills.Hit(true, false, false, true, false, true, false, true, 100, false, true), r), "hits: a wolf summoned by a power for another player - never");
		check(!AiPuppetSkills.massHits(at(false, false, true, 100), r), "hits: a dead one - no");
		check(!AiPuppetSkills.massHits(at(true, true, true, 0), r), "hits: itself - never");
		check(!AiPuppetSkills.massHits(at(true, false, false, 100), r), "hits: unseen - no");
		check(!AiPuppetSkills.massHits(at(true, false, true, 301), r) && AiPuppetSkills.massHits(at(true, false, true, 300), r), "hits: the radius is inclusive");
	}

	// ---------------------------------------------------------------- the text

	/** A lock in the block: both texts before {@code hit}. */
	static boolean locked(String block, String hit, String... locks)
	{
		final int at = block.indexOf(hit);
		if (at < 0)
		{
			return false;
		}
		for (String lock : locks)
		{
			final int l = block.indexOf(lock);
			if ((l < 0) || (l > at))
			{
				return false;
			}
		}
		return true;
	}

	/** The NPCs summoned by a power are gathered in massTargets (the owner's by his companions, anybody's) and massHits spares both. */
	static boolean summonedSpared(String targets, String massHits)
	{
		return targets.contains("AiCompanion.companionsOf(p.owner)") && targets.contains("AiPowersBody.spawned(companion)") && targets.contains("AiPowersBody.spawned()") && massHits.contains("!h.summonedForOwner() && ") && massHits.contains("!h.summonedForOther()");
	}

	/** The lock of the side in the thought: after the real epic lock, before the mark, the casts and the hit; the target forgotten and dropped. */
	static boolean sideLock(String think)
	{
		final int epic = think.indexOf("if (realEpic(target))");
		final int lock = think.indexOf("if ((target != null) && !stranger(p, target))");
		final int mark = think.indexOf("hands.mark(Intention.ATTACK, target)");
		final int hit = think.indexOf("npc.doAttack(target)");
		return (epic > 0) && (lock > epic) && (mark > lock) && (hit > mark) && think.substring(lock, mark).contains("forget(p, target);") && think.substring(lock, mark).contains("target = null;");
	}

	/** The power "order": MASS is refused before the take of a summoned NPC and before obey; the refusal only speaks. */
	static boolean relayLock(String order, String refused)
	{
		final int early = order.indexOf("if ((c != null) && AiPuppetTalk.ownerOnly(c.command()))");
		final int take = order.indexOf("AiPuppet.take(owner, called)");
		final int late = order.indexOf("if (AiPuppetTalk.ownerOnly(c.command()))");
		final int obey = order.indexOf("obey(p, owner, c)");
		return (early > 0) && (take > early) && (late > take) && (obey > late) && refused.contains("AiPuppetTalk.SAY_MASS_OWNER_ONLY") && !refused.contains("castMass") && !refused.contains("perform(") && !refused.contains("obey(");
	}

	static void text(Path src) throws Exception
	{
		final String skills = PuppetTest.read(src.resolve("AiPuppetSkills.java"));
		final String chat = PuppetTest.read(src.resolve("AiPuppetChat.java"));
		final String brain = PuppetTest.read(src.resolve("AiPuppetBrain.java"));
		final String puppet = PuppetTest.read(src.resolve("AiPuppet.java"));
		// Every new path to a hit stands behind the side and the real epic.
		final String ordered = PuppetTest.block(skills, "static int castOrdered(AiPuppet.Puppet p, Creature target)");
		check(locked(ordered, "npc.doCast(skill)", "AiPuppetBrain.stranger(p, target)", "AiPuppetBrain.realEpic(target)", "target != p.target", "orderLive("), "text: the ordered cast - alive order, the ordered target, a stranger, never a real epic - before doCast");
		check(!locked(ordered.replace("AiPuppetBrain.realEpic(target)", "false"), "npc.doCast(skill)", "AiPuppetBrain.stranger(p, target)", "AiPuppetBrain.realEpic(target)"), "corruption: the ordered cast without the real epic lock is caught");
		final String targets = PuppetTest.block(skills, "private static List<WorldObject> massTargets(AiPuppet.Puppet p, Skill skill)");
		check(locked(targets, "out.add(c)", "AiPuppetBrain.stranger(p, c)", "AiPuppetBrain.realEpic(c)", "massHits(hit, radius)"), "text: the targets of a mass strike - the side and the real epic of each, then massHits - before the target is taken");
		check(summonedSpared(targets, PuppetTest.block(skills, "static boolean massHits(Hit h, double radius)")), "text: the NPCs summoned by a power - of the owner's companions and of anybody - known in massTargets and spared by massHits");
		check(!summonedSpared(targets, PuppetTest.block(skills, "static boolean massHits(Hit h, double radius)").replace("!h.summonedForOwner() && ", "")), "corruption: massHits without the owner's summoned is caught");
		check(!summonedSpared(targets.replace("AiCompanion.companionsOf(p.owner)", "List.<String> of()"), PuppetTest.block(skills, "static boolean massHits(Hit h, double radius)")), "corruption: massTargets not asking the owner's companions is caught");
		check(!locked(targets.replace("AiPuppetBrain.stranger(p, c)", "true"), "out.add(c)", "AiPuppetBrain.stranger(p, c)", "AiPuppetBrain.realEpic(c)", "massHits(hit, radius)"), "corruption: the mass targets without the side are caught");
		final String strike = PuppetTest.block(skills, "private static void strike(AiPuppet.Puppet p, Skill skill)");
		check(locked(strike, "skill.activateSkill(npc, targets)", "AiPuppet.puppet(npc.getObjectId()) != p", "npc.isDead()", "massTargets(p, skill)"), "text: the delayed strike - the same service, alive, the targets gathered again - before the core applies the skill");
		check((PuppetTest.count(skills, "activateSkill(") == 1) && (PuppetTest.count(skills, "massTargets(p, skill)") == 2), "text: the core applies a mass skill in one place, its targets only from massTargets (" + PuppetTest.count(skills, "activateSkill(") + ")");
		final String castMass = PuppetTest.block(skills, "static String castMass(AiPuppet.Puppet p)");
		check(castMass.contains("ThreadPool.schedule(() -> strike(p, skill), hitTime)") && castMass.contains("new MagicSkillUse(npc, npc,") && !castMass.contains("doCast(") && !castMass.contains("activateSkill("), "text: the mass strike - the cast shown, the skill later by strike; never the core's cast by area");
		check(locked(castMass, "disableSkill(", "if (reuse > 0)"), "text: the reuse only above 0 (Creature#disableSkill with 0 disables for good)");
		final String masses = PuppetTest.block(skills, "private static List<Mass> masses(Npc npc, List<Skill> skills)");
		check(masses.contains("skill.isAOE()") && masses.contains("skill.isSuicideAttack()") && masses.contains("skill.isToggle()") && masses.contains("strikeLists(npc.getTemplate())"), "text: the mass skills - of the strike lists, their suicide and toggle facts");
		final String tryCast = PuppetTest.block(skills, "static boolean tryCast(AiPuppet.Puppet p, Creature target)");
		check(!tryCast.contains("castMass") && !tryCast.contains("activateSkill") && !tryCast.contains("Mass"), "text: the puppet's own casts never take a mass skill (the double too)");
		check(PuppetTest.count(skills, "npc.doCast(skill)") == 3, "text: doCast only in tryCast (a strike, a self cast) and castOrdered (" + PuppetTest.count(skills, "npc.doCast(skill)") + ")");
		// The chat: the order to hit with a skill, as the hit by hand.
		final String skill = PuppetTest.block(chat, "private static String skill(AiPuppet.Puppet p, Player owner, String name)");
		check(locked(skill, "p.set(AiPuppetTalk.Order.ATTACK", "AiPuppetSkills.hasStrike(npc)", "AiPuppetBrain.realEpic(target)", "AiPuppetTalk.SAY_REAL_EPIC", "AiPuppetTalk.attackRefusal(", "isPlayable()", "AiPuppetBrain.stranger(p, target)") && (skill.indexOf("p.castOrderAt = ") > skill.indexOf("p.set(AiPuppetTalk.Order.ATTACK")), "text: \"hit with a skill\" - a strike skill, never a real epic, a player, the own side; the mark after the order");
		check(!locked(skill.replace("AiPuppetBrain.realEpic(target)", "false"), "p.set(AiPuppetTalk.Order.ATTACK", "AiPuppetBrain.realEpic(target)"), "corruption: the skill order without the real epic lock is caught");
		final String perform = PuppetTest.block(chat, "static String perform(AiPuppet.Puppet p, Player owner, AiPuppetActs.Act act, String name)");
		check(perform.contains("return skill(p, owner, name);") && perform.contains("return AiPuppetSkills.castMass(p);"), "text: perform - SKILL and MASS");
		// The brain: the mass strike on its way stops the thought; the ordered strike after the lock and the mark, before the own casts.
		final String think = PuppetTest.block(brain, "private static void think(AiPuppet.Puppet p)");
		final int waitAt = think.indexOf("p.massUntil");
		final int lockAt = think.indexOf("if (realEpic(target))");
		final int markAt = think.indexOf("hands.mark(Intention.ATTACK, target)");
		final int orderAt = think.indexOf("AiPuppetSkills.castOrdered(p, target)");
		final int castAt = think.indexOf("AiPuppetSkills.tryCast(p, target)");
		check((waitAt > 0) && (waitAt < lockAt) && (lockAt < markAt) && (markAt < orderAt) && (orderAt < castAt), "text: the thought - the wait of a mass strike, the real epic lock, the mark, the ordered strike, then the own casts");
		check(PuppetTest.block(puppet, "void set(AiPuppetTalk.Order newOrder, Creature newTarget, Location spot)").contains("castOrderAt = 0"), "text: a new order drops the mark of the skill order");
		// Review ADR-0039: the side asked again before the hit by hand (a target that became the owner's side is dropped).
		check(sideLock(think), "text: the thought - the lock of the side after the real epic lock, before the mark and the hit; the target forgotten and dropped");
		final int sideAt = think.indexOf("if ((target != null) && !stranger(p, target))");
		check(!sideLock((sideAt < 0) ? think : think.substring(0, sideAt) + "if (false)" + think.substring(sideAt + "if ((target != null) && !stranger(p, target))".length())), "corruption: the thought without the lock of the side is caught");
		final String forget = PuppetTest.block(brain, "private static void forget(AiPuppet.Puppet p, Creature target)");
		check(forget.contains("p.foe = null") && forget.contains("p.set(AiPuppetTalk.Order.FOLLOW, null, null)") && forget.contains("p.target = null"), "text: forget - the foe, the order to hit (following again), the kept target");
		check(PuppetTest.count(PuppetTest.block(puppet, "private static String take(Player owner, Npc npc, boolean epic)"), ".target = null") == 0, "text: AiPuppet.take does not drop the targets of the other puppets itself - the lock of the thought does");
		// Review ADR-0039: the mass strike passed on by the power "order" (its text is a model's) is refused, never carried out.
		check(AiPuppetTalk.ownerOnly(AiPuppetTalk.Command.MASS) && !AiPuppetTalk.ownerOnly(AiPuppetTalk.Command.SKILL) && !AiPuppetTalk.ownerOnly(AiPuppetTalk.Command.ATTACK) && !AiPuppetTalk.ownerOnly(AiPuppetTalk.Command.HOME), "ownerOnly: MASS only");
		check(AiPuppetTalk.SAY_MASS_OWNER_ONLY.equals("Такое мне приказывает только хозяин — сам."), "lines: the mass strike passed on - \"" + AiPuppetTalk.SAY_MASS_OWNER_ONLY + "\"");
		final String order = PuppetTest.block(chat, "static AiPuppet.Done order(Player owner, String npcName, String commandText)");
		check(relayLock(order, PuppetTest.block(chat, "private static AiPuppet.Done relayRefused(")), "text: order - MASS refused before the take of a summoned NPC and before obey; the refusal says its line and carries nothing out");
		check(!relayLock(order.replace("if (AiPuppetTalk.ownerOnly(c.command()))", "if (false)"), PuppetTest.block(chat, "private static AiPuppet.Done relayRefused(")), "corruption: order without the lock before obey is caught");
		check(!relayLock(order.replace("if ((c != null) && AiPuppetTalk.ownerOnly(c.command()))", "if (false)"), PuppetTest.block(chat, "private static AiPuppet.Done relayRefused(")), "corruption: order taking a summoned NPC for a refused MASS is caught");
		check(!relayLock(order, PuppetTest.block(chat, "private static AiPuppet.Done relayRefused(") + "castMass(p);"), "corruption: a refusal that strikes is caught");
		// The family stays within its limit; AiPuppetActs and AiPuppetTalk still without the core.
		check(!PuppetTest.read(src.resolve("AiPuppetActs.java")).contains("import org.l2jmobius.gameserver") && !PuppetTest.read(src.resolve("AiPuppetTalk.java")).contains("import org.l2jmobius.gameserver"), "text: AiPuppetActs and AiPuppetTalk import no core class");
	}

	// ---------------------------------------------------------------- the core

	static void coreFacts(Path core) throws Exception
	{
		final String skill = PuppetTest.read(core.resolve("mechanics").resolve("skill").resolve("Skill.java"));
		PuppetTest.coreCheck(skill.contains("public void activateSkill(Creature caster, Collection<WorldObject> targets)") && PuppetTest.block(skill, "private void activateSkill(Creature caster, Cubic cubic, Collection<WorldObject> targets)").contains("applyEffects(caster, target);"), "core: Skill#activateSkill(Creature, Collection<WorldObject>) applies the effects of the caster on each target");
		final String isAoe = PuppetTest.block(skill, "public boolean isAOE()");
		PuppetTest.coreCheck(isAoe.contains("case AREA:") && isAoe.contains("case AURA:") && isAoe.contains("case FRONT_AURA:") && isAoe.contains("case BEHIND_AREA:"), "core: Skill#isAOE - AREA, AURA, FRONT_*, BEHIND_*");
		PuppetTest.coreCheck(skill.contains("public int getAffectRange()") && skill.contains("public int getAffectLimit()") && skill.contains("public boolean isDamage()") && skill.contains("public int getReuseDelay()") && skill.contains("public int getHitTime()"), "core: Skill - affect range, affect limit, isDamage, reuse, hit time");
		final String creature = PuppetTest.read(core.resolve("entity").resolve("actor").resolve("Creature.java"));
		PuppetTest.coreCheck(PuppetTest.block(creature, "public void disableSkill(Skill skill, long delay)").contains("delay > 0 ? System.currentTimeMillis() + delay : Long.MAX_VALUE"), "core: Creature#disableSkill - 0 or less disables for good (why the reuse guard)");
		PuppetTest.coreCheck(creature.contains("public void reduceCurrentMp(double amount)") && creature.contains("public void broadcastPacket(ServerPacket packet)"), "core: Creature#reduceCurrentMp, Creature#broadcastPacket");
		final Path packets = core.resolve("network").resolve("serverpackets");
		PuppetTest.coreCheck(PuppetTest.read(packets.resolve("MagicSkillUse.java")).contains("public MagicSkillUse(Creature creature, Creature target, int skillId, int skillLevel, int hitTime, int reuseDelay)") && PuppetTest.read(packets.resolve("MagicSkillLaunched.java")).contains("public MagicSkillLaunched(Creature creature, int skillId, int skillLevel, Collection<WorldObject> targets)"), "core: MagicSkillUse and MagicSkillLaunched constructors");
		final String damage = new String(java.nio.file.Files.readAllBytes(core.resolve("..").resolve("..").resolve("..").resolve("..").resolve("dist").resolve("game").resolve("data").resolve("scripts").resolve("handlers").resolve("skill").resolve("effects").resolve("PhysicalDamage.java").normalize()), java.nio.charset.StandardCharsets.UTF_8);
		PuppetTest.coreCheck(damage.contains("effected.reduceCurrentHp(damage, effector, skill);"), "core: PhysicalDamage hurts the effected with the effector as the attacker (an NPC hits a monster)");
		final List<String> lower = new ArrayList<>();
		for (AiPuppetActs.Act a : AiPuppetActs.modelActs())
		{
			lower.add(a.name().toLowerCase(Locale.ROOT));
		}
		check(!lower.contains("mass"), "model: the words of the acts of the model have no \"mass\"");
	}
}
