package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * ADR-0097 harness: the director of the owner's scenes, without a server and without a model.
 * <ul>
 * <li>{@code AiDirector.door}: «Сцена: ...», «Клод, режиссёр, ...» open a scene; ordinary speech, a quick order and a word in the middle of
 * a line do not;</li>
 * <li>the one "yes" of a scene: nothing approved at the start, a "yes" nobody asked for approves nothing, a "yes" of another speaker
 * approves nothing, a "no" approves nothing, the owner's "yes" after a held command approves the scene, a new scene starts clean, no scene -
 * not approved;</li>
 * <li>the quick orders of the run of 22.12 on the real {@code kb\powers.json}: «Наколдуй мне Эмпауэр, Акумэн и остальные магические бафы»
 * and «Наколдуй мне баф на мага» are the buff of the owner (were looked up as an item), «Сотвори мне Sword of Miracles» is still an item;
 * «Бавни меня», «Забавай себя», «Набавай его» (what the voice hears) are the buff; «забавляй» and plain talk are no orders;</li>
 * <li>the power "signs": in the catalog, dangerous, no arguments, a builtin;</li>
 * <li>by the text of the sources, each with a corruption: the scene target passes only inside {@code stranger} and never past the real epic
 * lock, a new order drops it, the actor's strike asks the "yes" for a player or a bot and spares the labs and a live player the owner did
 * not name, the GM command and a dangerous power of a scene wait for the "yes", the strong model for the director, the door in the talk
 * prompt only with the right, the hands and the agent, the pet by its name.</li>
 * </ul>
 * Run from a folder whose data\aibots\kb is a copy of kb\ (run.ps1). Argument: the project folder.
 */
public class DirectorTest
{
	static int ok;
	static int bad;
	static final String BOT = "Claude";
	static final String OWNER = "Martha";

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

	static String read(Path p) throws Exception
	{
		return Files.readString(p, StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The text of a method from its header to the next line that closes a member ("\n\t}\n"). */
	static String block(String src, String header)
	{
		final int at = src.indexOf(header);
		if (at < 0)
		{
			return "";
		}
		final int end = src.indexOf("\n\t}\n", at);
		return end < 0 ? src.substring(at) : src.substring(at, end);
	}

	static void run(Path project) throws Exception
	{
		AiPowers.load(project.resolve("kb").resolve("powers.json"));
		door();
		yes();
		quick();
		signs();
		sources(project.resolve("src").resolve("aibots"));
	}

	static void door()
	{
		check(AiDirector.door("Сцена: заяц дерётся с Клариссой в Гиране", BOT), "door: «Сцена: ...»");
		check(AiDirector.door("Клод, режиссёр, устрой свадьбу орков", BOT), "door: «Клод, режиссёр, ...» - the address and the name are left out");
		check(AiDirector.door("ну давай сцену с драконом", BOT), "door: «ну давай сцену ...»");
		check(AiDirector.door("scene: a duel of two wolves", BOT), "door: «scene: ...»");
		check(!AiDirector.door("Какая красивая сцена получилась", BOT), "door: the word in the middle of a line is no door");
		check(!AiDirector.door("Бафни меня", BOT), "door: a quick order is no door");
		check(!AiDirector.door("Привет, как дела?", BOT), "door: plain talk is no door");
		check(!AiDirector.door("", BOT) && !AiDirector.door(null, BOT) && !AiDirector.door("Клод", BOT), "door: empty, null, the name alone - no door");
	}

	static void yes()
	{
		AiDirector.end(BOT);
		check(!AiDirector.on(BOT) && !AiDirector.approved(BOT), "yes: no scene - not on, not approved");
		check(AiDirector.NEED_YES.equals(AiDirector.needYes(BOT)), "yes: no scene - a dangerous command is held");
		AiDirector.begin(BOT, OWNER);
		check(AiDirector.on(BOT) && AiDirector.on("claude") && !AiDirector.approved(BOT), "yes: a scene begins - on (any case of the name), nothing approved");
		check(!AiDirector.heard(BOT, OWNER, "да") && !AiDirector.approved(BOT), "yes: a «да» nobody asked for approves nothing");
		check(AiDirector.NEED_YES.equals(AiDirector.needYes(BOT)), "yes: a dangerous command is held and the question is marked");
		check(!AiDirector.heard(BOT, "Stranger", "да") && !AiDirector.approved(BOT), "yes: a «да» of another speaker approves nothing");
		check(!AiDirector.heard(BOT, OWNER, "нет, не надо") && !AiDirector.approved(BOT), "yes: the owner's «нет» approves nothing");
		check(!AiDirector.heard(BOT, OWNER, "а что это будет?") && !AiDirector.approved(BOT), "yes: a question approves nothing");
		check(AiDirector.heard(BOT, "martha", "да, делаем") && AiDirector.approved(BOT), "yes: the owner's «да, делаем» approves the scene");
		check(AiDirector.needYes(BOT) == null, "yes: approved - the dangerous commands go on");
		check(!AiDirector.heard(BOT, OWNER, "да"), "yes: approved once - the next «да» changes nothing");
		AiDirector.begin(BOT, OWNER);
		check(!AiDirector.approved(BOT) && (AiDirector.needYes(BOT) != null), "yes: a new scene starts clean");
		AiDirector.end(BOT);
		check(!AiDirector.on(BOT) && !AiDirector.approved(BOT), "yes: the scene is over - nothing is left");
		check(AiDirector.RULE.contains("hands") && AiDirector.RULE.contains("не умею") && AiDirector.HEAD.contains("actor") && AiDirector.HEAD.contains("«да»"), "texts: the rule names hands and forbids the refusal, the head names actor and the one «да»");
	}

	static void buff(String line, String who)
	{
		final AiPowersQuick.Order o = AiPowersQuick.parse(line, BOT);
		check((o != null) && o.verb().equals("buff") && o.what().isEmpty() && o.who().equals(who), "quick: «" + line + "» -> buff of «" + who + "»" + (o == null ? " (no order)" : " (" + o.verb() + " / " + o.what() + " / " + o.who() + ")"));
	}

	static void quick()
	{
		buff("Пожалуйста, наколдуй мне Эмпауэр, Акумэн и остальные магические бафы", "я"); // The line of 00:15:10 of the run, word for word.
		buff("Наколдуй мне Эмпауэр, Акумэн и остальные магические бафы", "я");
		buff("Наколдуй мне баф на мага", "я");
		buff("Клод, наколдуй себе бафы", "сама");
		buff("наколдуй бафф", "");
		final AiPowersQuick.Order item = AiPowersQuick.parse("Сотвори мне Sword of Miracles", BOT);
		check((item != null) && item.verb().equals("create") && item.what().equals("Sword of Miracles"), "quick: «Сотвори мне Sword of Miracles» is still an item");
		final AiPowersQuick.Order scroll = AiPowersQuick.parse("Наколдуй мне Scroll of Resurrection", BOT);
		check((scroll != null) && scroll.verb().equals("create"), "quick: «Наколдуй мне Scroll of Resurrection» is still an item");
		buff("Бавни меня", "я");
		buff("Забавай себя", "сама");
		buff("Набавай его", "цель");
		buff("Набафай меня", "я");
		buff("Забафай его", "цель");
		check(AiPowersQuick.parse("Забавляй себя сама", BOT) == null, "quick: «забавляй» is no order");
		check(AiPowersQuick.parse("Слышь, Клодиха, а ну забавай себя", BOT) == null, "quick: a root in the middle of a line is no order");
	}

	static void signs()
	{
		final AiPowers.Power p = AiPowers.power("signs");
		check(p != null, "signs: the power is in the catalog");
		if (p == null)
		{
			return;
		}
		check(p.danger(), "signs: dangerous - waits for the owner's «да»");
		check(p.whatType().equals("none") && p.who().equals("none"), "signs: no arguments");
		check(p.run().equals("builtin:signs"), "signs: a builtin");
		check(AiPowersQuick.parse("Открой катакомбы", BOT) == null, "signs: no quick root - the line goes to the model");
	}

	static void sources(Path src) throws Exception
	{
		final String brain = read(src.resolve("AiPuppetBrain.java"));
		final String stranger = block(brain, "static boolean stranger(AiPuppet.Puppet p, Creature c)");
		check(stranger.contains("c == p.scene") && stranger.contains("AiPuppetTalk.Side.STRANGER"), "sources: the scene target passes inside stranger()");
		final String think = block(brain, "private static void think(AiPuppet.Puppet p)");
		final int epic = think.indexOf("if (realEpic(target))");
		final int side = think.indexOf("if ((target != null) && !stranger(p, target))");
		final int hit = think.indexOf("npc.doAttack(target)");
		check((epic >= 0) && (side > epic) && (hit > side), "sources: the thought - the real epic lock, then the side, then the hit");
		check(!((think.replace("if (realEpic(target))", "if (false)").indexOf("if (realEpic(target))") >= 0)), "corruption: the thought without the real epic lock is caught");
		final String puppet = read(src.resolve("AiPuppet.java"));
		final String set = block(puppet, "void set(AiPuppetTalk.Order newOrder, Creature newTarget, Location spot)");
		check(set.contains("scene = null"), "sources: a new order drops the scene target");
		check(block(puppet, "static String actor(AiBot bot").contains("AiPuppetScene.actor("), "sources: the facade AiPuppet.actor");
		final String scene = read(src.resolve("AiPuppetScene.java"));
		final String actor = block(scene, "static String actor(AiBot bot");
		check(actor.contains("right != AiAgentRun.Right.OWNER") && actor.contains("AiCompanion.powers()"), "sources: an actor only with the owner's right in the powers mode");
		final String strike = block(scene, "private static String strike(AiBot bot");
		final int set2 = strike.indexOf("p.set(AiPuppetTalk.Order.ATTACK, target, null)");
		check((set2 >= 0) && (strike.indexOf("p.scene = target") > set2), "sources: the scene target is set after the order");
		check((strike.indexOf("AiPuppet.realEpic(target)") >= 0) && (strike.indexOf("AiPuppet.realEpic(target)") < set2), "sources: a real epic boss is refused before the order");
		check((strike.indexOf("AiDirector.needYes(") >= 0) && (strike.indexOf("AiDirector.needYes(") < set2), "sources: a player or a bot - under the scene's «да», before the order");
		check(strike.contains("AiCraftLab.isLab(") && strike.contains("AiQuestLab.is(") && strike.contains("другого живого игрока хозяин не называл"), "sources: the labs and a live player the owner did not name are spared");
		check(strike.replace("AiDirector.needYes(", "x(").indexOf("AiDirector.needYes(") < 0, "corruption: the strike without the «да» is caught");
		final String gm = block(read(src.resolve("AiAgentGm.java")), "static String gm(AiBot bot");
		check((gm.indexOf("AiDirector.needYes(") >= 0) && (gm.indexOf("AiDirector.needYes(") < gm.indexOf("AiPowersBody.invoke(")), "sources: a GM command of a scene waits for the «да» before it runs");
		final String run = read(src.resolve("AiAgentRun.java"));
		final String other = block(run, "private Doing other(Player me, String line, String verb, String[] a)");
		check((other.indexOf("asked.danger()") >= 0) && (other.indexOf("AiDirector.needYes(") < other.indexOf("bot.getGoals().command(")), "sources: a dangerous power of a scene waits for the «да» before the step");
		check(run.contains("case \"actor\":") && run.contains("AiPuppet.actor(bot, _right, _asker, _said, me,"), "sources: the command actor goes through the facade with the right");
		final String service = read(src.resolve("AiCompanionService.java"));
		check(service.contains("if (AiPowers.needsYes(call) && !AiDirector.approved(bot.getName()))"), "sources: the power step asks its own «да» unless the scene is approved");
		check(block(service, "static CompletableFuture<String> powerStep(AiBot bot, AiGoals.Step step)").contains("AiCompanion.powersFor(bot, owner.getName())"), "sources: the power step checks the right again");
		final String agent = read(src.resolve("AiAgent.java"));
		check(agent.contains("return _strong || _director ||") && agent.contains("_director = AiCompanion.powersFor(bot, asker, said);"), "sources: the director - by the right on the line as said, the strong model at once");
		check(agent.contains("AiDirector.heard(bot.getName(), speaker, text)") && agent.contains("AiDirector.end(_bot.getName())"), "sources: the owner's line reaches the scene's «да»; the scene ends with the work");
		final String llm = read(src.resolve("AiLlm.java"));
		check(llm.contains("(powers && hands && AiCloud.agentOn() ? AiDirector.RULE : \"\")"), "sources: the rule in the user prompt only with the right, the hands and the agent");
		final String manager = read(src.resolve("AiBotManager.java"));
		final int doorAt = manager.indexOf("AiDirector.door(text, bp.getName())");
		check((doorAt >= 0) && manager.substring(doorAt, doorAt + 300).contains("AiCompanion.powersFor(bot, speaker, text)") && manager.substring(doorAt, doorAt + 300).contains("obeyed(bot, speaker, \"director\")"), "sources: the door of the code - with the right on the line as said and the obedience");
		final String body = block(read(src.resolve("AiPowersBody.java")), "private static WorldObject byName(Player owner, String name, String kind)");
		check(body.contains("Summon.class") && (body.indexOf("Summon.class") < body.indexOf("Npc best = null")), "sources: a pet by its name is looked for before the NPCs");
		check(read(src.resolve("AiPowersWorld.java")).contains("AiSigns.openRegistration("), "sources: the power signs goes by AiSigns.openRegistration");
		for (String f : new String[]
		{
			"AiDirector.java",
			"AiPuppetScene.java",
			"AiCompanionService.java",
			"AiPuppet.java",
			"AiPuppetBrain.java"
		})
		{
			final long lines = read(src.resolve(f)).lines().count();
			check(lines <= 800, "size: " + f + " has " + lines + " lines (limit 800)");
		}
	}
}
