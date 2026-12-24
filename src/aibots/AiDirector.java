/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0097 (owner quiz 22.12: "a live creator, a director - whatever I ask, she can do"): the director - the owner's request to his companion in
 * the powers mode goes to the cloud agent at once, on the strong model, with the actors of the scene and one "yes" for the whole scene.
 * Logic only: no core calls. The actors' hands are AiPuppetScene (through AiPuppet.actor), the loop is AiAgent, the money goes through AiCloud.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Three things over the cloud agent (ADR-0095): the door (the rule for the talking model and the words the code reads), the head of the
 * agent's task for a scene, and the scene's "yes" - one for all the dangerous commands of one request (in memory only).
 */
final class AiDirector
{
	/** The first meaningful word of the owner's line that opens a scene without the talking model. */
	private static final Set<String> DOOR = Set.of("сцена", "сцену", "режиссер", "режиссёр", "срежиссируй", "scena", "scenu", "rezhisser", "scene", "director");
	/** Left out before the door word, as before a quick order. */
	private static final Set<String> ADDRESS = Set.of("эй", "ну", "давай", "ка", "nu", "davai", "davay", "hey", "claude", "клод");

	/** For the talking model, in the user prompt, only with the owner's right and the agent on. */
	static final String RULE = "\nРЕЖИССЁР (режим сил включён, это важнее твоего характера и умений класса): сейчас ты можешь устроить в мире почти что угодно - не умениями своего класса, а силами. " //
		+ "Хозяин просит что-то СДЕЛАТЬ, устроить, показать, изменить в мире, включить, перезапустить, поставить сцену, и для этого нет ОДНОЙ точной силы power_* из списка выше - бери plan = [hands], target - его просьба целиком, say пустая: дело по шагам сделает твой режиссёрский разум. " //
		+ "Никогда не отвечай «не умею», «не могу», «я не админ», «спроси ГМа», «это не ко мне» - вместо отказа бери hands. Простую просьбу с точной силой (бафни, воскреси, призови, телепортируй) исполняй этой силой, как раньше. Вопрос или болтовня - просто ответь.\n";

	/** For the agent, in the head of a request that has the owner's right. */
	static final String HEAD = "ТЫ - РЕЖИССЁР. Хозяин хочет увидеть сцену или событие в мире - поставь её целиком и до конца: реши, кто в ней играет, где, что делает и говорит, и собери из команд. Отказ - последнее дело: сначала найди способ (find admin_ | scripts/handlers - какие есть команды ГМа; kb, npc, read - что есть в игре). " //
		+ "Чего клиент игры не умеет (посадить NPC верхом, проиграть чужую музыку, новая анимация) - замени ближайшим возможным и скажи об этом одной фразой, а не бросай сцену.\n" //
		+ "Актёры сцены. Призвать: power summon | <точное имя NPC или моба> | <сколько>. Взять уже стоящего в мире NPC или моба в актёры - просто дай ему команду actor. " //
		+ "actor <имя актёра> | <что> | <цель или текст>: attack - бить названного (любого: моба, NPC, другого актёра, бота, а если хозяин сам так сказал - и его самого, @); skill - ударить умением; say - сказать вслух; go - прийти (имя, место или x,y,z); come - к хозяину; follow; stay; guard; emote; peace - прекратить бой; home - отпустить. " //
		+ "Двое актёров дерутся друг с другом - дай attack обоим. У хозяина одновременно не больше " + AiPuppet.maxPerOwner() + " актёров (рейд-босс - один): лишних отпускай (home). Настоящих эпических боссов нет - приходит воплощение. " //
		+ "Массовка, которой не нужно управлять, - просто power summon: стоят сами.\n" //
		+ "Одно «да» на сцену. Опасное (команды gm, силы с пометкой [да], удар актёра по игроку или боту) до слова хозяина не исполняется: команда вернёт «нужно да». Тогда в say одной фразой скажи, что собираешься устроить, и спроси «делаем?», state go, и жди (wait 20). После его «да» всё опасное этой сцены идёт без вопросов. Безопасное (призыв, речь, движение, небо, бафы) делай сразу, не спрашивая.\n" //
		+ "В конце убери за собой, если хозяин не просил оставить: power unsummon, actor ... | home.\n";

	static final String NEED_YES = "нужно да: опасное без слова хозяина не исполняется. Скажи ему (say) одной фразой, что собираешься устроить, спроси «делаем?» и жди (wait 20); после его «да» повтори команду";

	private static final class Scene
	{
		final String owner;
		volatile boolean asked;
		volatile boolean approved;

		Scene(String owner)
		{
			this.owner = owner;
		}
	}

	/** The companion (lower case) -> the scene it stages now. */
	private static final Map<String, Scene> SCENES = new ConcurrentHashMap<>();

	private AiDirector()
	{
	}

	private static String key(String bot)
	{
		return bot == null ? "" : bot.toLowerCase(Locale.ROOT);
	}

	/**
	 * Pure: the owner's line opens a scene by its first meaningful word («Сцена: ...», «Клод, режиссёр, ...») - after the address and the
	 * companion's name, as a quick order is read. The right is not checked here.
	 * @param said the line as it was said
	 */
	static boolean door(String said, String botName)
	{
		if (said == null)
		{
			return false;
		}
		final String bot = key(botName);
		for (String w : said.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
		{
			if (w.isEmpty() || ADDRESS.contains(w) || w.equals(bot))
			{
				continue;
			}
			return DOOR.contains(w);
		}
		return false;
	}

	/** A request with the owner's right begins: a new scene, nothing approved. */
	static void begin(String bot, String owner)
	{
		SCENES.put(key(bot), new Scene(owner == null ? "" : owner));
	}

	static void end(String bot)
	{
		SCENES.remove(key(bot));
	}

	/** The companion stages a scene now. */
	static boolean on(String bot)
	{
		return SCENES.containsKey(key(bot));
	}

	/** The owner has said his "yes" to this scene. */
	static boolean approved(String bot)
	{
		final Scene s = SCENES.get(key(bot));
		return (s != null) && s.approved;
	}

	/**
	 * A dangerous command of the scene.
	 * @return {@code null} - goes on (approved); else the outcome for the agent: ask the owner first
	 */
	static String needYes(String bot)
	{
		final Scene s = SCENES.get(key(bot));
		if ((s != null) && s.approved)
		{
			return null;
		}
		if (s != null)
		{
			s.asked = true;
		}
		return NEED_YES;
	}

	/**
	 * The owner's line while the scene goes on: his "yes" after a dangerous command was held back approves the scene. A "yes" nobody asked
	 * for approves nothing.
	 * @param text the line as it was said
	 * @return the scene has just been approved
	 */
	static boolean heard(String bot, String speaker, String text)
	{
		final Scene s = SCENES.get(key(bot));
		if ((s == null) || s.approved || !s.asked || (speaker == null) || !speaker.equalsIgnoreCase(s.owner) || !AiPowers.isYes(text))
		{
			return false;
		}
		s.approved = true;
		return true;
	}
}
