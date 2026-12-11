/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 10.12 (owner quiz 10.12): the words of the clan trial (AiClanTrial) - what a live player's line asks (a trial of the clan, to be
 * taken into the clan, the answer to "Готов?") and what the leader / an officer says by code, the lines of the board. Logic only: no
 * core, no state. Only AiClanTrial names this class.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Random;
import java.util.regex.Pattern;

/**
 * The player's own line is read here, never the model's (the translated line goes only to the prompt). Narrow on purpose: a bare
 * "испытание" (a quest "Trial of ...") or "вступай в пати" / "join my party" is not the clan trial - the model answers those.
 */
final class AiClanTrialWords
{
	private static final Random RND = new Random();

	/** A trial ... */
	private static final Pattern TRIAL = Pattern.compile("(?iuU)(испыт|испит|ispyt|ispit|trial)");
	/** ... of the clan (both roots in one line). */
	private static final Pattern TRIAL_CLAN = Pattern.compile("(?iuU)(клан|clan|klan|вступ|vstup|\\bjoin)");
	/** Take me ... */
	private static final Pattern JOIN_VERB = Pattern.compile("(?iuU)(\\bприм[иу]\\w*|\\bвозьм\\w*|вступ|\\bprimi\\w*|\\bvozmi\\w*|\\bvoz'mi\\w*|vstup|\\bjoin|\\btake\\s+me)");
	/** ... into the clan. */
	private static final Pattern JOIN_CLAN = Pattern.compile("(?iuU)(клан|clan|klan)");
	private static final Pattern NO = Pattern.compile("(?iuU)(\\bне\\s*гот|\\bнет\\b|\\bнеа\\b|не\\s+сейчас|не\\s+щас|\\bпозже\\b|\\bпотом\\b|\\bпод[оа]жди|\\bпогоди|ещ[её]\\s+нет|\\bрано\\b|\\bno\\b|\\bnope\\b|\\bnet\\b|\\bnea\\b|not\\s+(yet|ready|now)|ne\\s*gotov|\\bpozzhe\\b|\\bpotom\\b|\\bwait\\b)");
	private static final Pattern YES = Pattern.compile("(?iuU)\\b(да+|ага|угу|ок|окей|конечн\\w*|канешн\\w*|кнч\\w*|готов\\w*|го+у?|давай\\w*|погнали|поехали|вперёд|вперед|естественно|разумеется|ещ[её]\\s+бы|ok|okay|okey|yes|yep|yeah|ready|go+|da+|aga|gotov\\w*|davai\\w*|davaj\\w*|pognali|poehali|konechno|sure)\\b");

	static final String SAY_FAIL = "Хорошая попытка, но ты ещё слишком слаб";
	static final String SAY_WHERE = "Когда будешь готов — ты знаешь, где меня искать.";

	private AiClanTrialWords()
	{
	}

	static String pick(String... options)
	{
		return options[RND.nextInt(options.length)];
	}

	// ---------------------------------------------------------------- the player's line

	/** "хочу испытание клана", "clan trial", "испытание на вступление" - both roots; a bare "испытание" is not. */
	static boolean asksTrial(String text)
	{
		return (text != null) && TRIAL.matcher(text).find() && TRIAL_CLAN.matcher(text).find();
	}

	/** "прими в клан", "хочу вступить в клан", "join your clan" - a verb and the clan; "вступай в пати" is not. */
	static boolean asksJoin(String text)
	{
		return (text != null) && JOIN_VERB.matcher(text).find() && JOIN_CLAN.matcher(text).find();
	}

	/** The answer to "Готов?": 1 yes, -1 no, 0 something else (the flow takes it as "not now"). */
	static int readyAnswer(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return 0;
		}
		if (NO.matcher(text).find())
		{
			return -1;
		}
		return YES.matcher(text).find() ? 1 : 0;
	}

	// ---------------------------------------------------------------- the board (latin - the NA client has no Cyrillic)

	static String boardPassed()
	{
		return "Trial passed - ask the leader or an officer to join";
	}

	static String boardKills(int kills, int of)
	{
		return "Trial: " + kills + "/" + of + " war kills";
	}

	static String boardNoWars()
	{
		return "Trial: beat the clan leader in an arena fight (no clan wars)";
	}

	// ---------------------------------------------------------------- what the leader / an officer says

	/** The leader on a siege, a raid or the festival: "write after" ({@code null} - free). */
	static String busyRefusal(boolean siege, boolean raid, boolean festival)
	{
		if (siege)
		{
			return pick("Сейчас осада - напиши после.", "Я на осаде. Напиши, когда закончится.");
		}
		if (raid)
		{
			return pick("Сейчас рейд - напиши после.", "Идём на рейд. Напиши потом.");
		}
		if (festival)
		{
			return pick("Сейчас фестиваль - напиши после.", "Я на фестивале. Напиши, как закончу.");
		}
		return null;
	}

	static String killsPassed(int kills)
	{
		return pick("Ты положил " + kills + " наших врагов по вару. Испытание пройдено - скажи «прими в клан», и примем.", "Видели твою работу по нашим врагам: " + kills + " из " + kills + ". Ты достоин. Попроси - примем в клан.");
	}

	static String officerHint(String leader)
	{
		return "Испытание даёт глава клана - " + leader + ". К нему.";
	}

	static String alreadyOurs()
	{
		return pick("Ты и так в нашем клане.", "Ты и так наш.");
	}

	static String alreadyPassed()
	{
		return "Испытание ты уже прошёл. Скажи «прими в клан» - примем, если есть место.";
	}

	static String busyDeal(String suffix)
	{
		return "Сейчас занят" + suffix + " сделкой - напиши чуть позже.";
	}

	static String notUp()
	{
		return "Дай подняться - напиши чуть позже.";
	}

	static String agreedAlready()
	{
		return "Мы уже договорились: жду тебя в Адене у телепорта.";
	}

	static String otherTaken(String player)
	{
		return pick("Я уже назначил испытание " + player + ", подожди.", "Испытание уже назначено - " + player + ". Подожди, потом напиши.");
	}

	static String yourOther(String leader)
	{
		return "У тебя уже идёт испытание у " + leader + ".";
	}

	static String accepted(long waitMin)
	{
		return pick("Испытание? Хорошо. Жду тебя в Адене у телепорта, " + waitMin + " минут с того, как приду.", "Принято. Иду в Аден, к телепорту. Приходи - жду " + waitMin + " минут.", "Хочешь испытания - будет. Аден, у телепорта. Жду " + waitMin + " минут.");
	}

	static String needTrial(boolean wars, int kills, int of, String leader)
	{
		return wars ? "Сначала испытание: " + of + " убийств наших врагов по вару (у тебя " + kills + "/" + of + ") или бой с главой - " + leader + ", попроси его об испытании клана." : "Сначала испытание: бой с главой клана - " + leader + ". Попроси его об испытании клана.";
	}

	static String leaveYourClan()
	{
		return "Сначала выйди из своего клана, потом пиши.";
	}

	static String noPlace()
	{
		return "Мест в клане сейчас нет, прости. Освободится - примем.";
	}

	static String invited(String why)
	{
		return why == null ? pick("Лови приглашение.", "Кидаю приглашение - принимай.") : "Не выходит: " + why + ".";
	}

	static String arrived(long waitMin)
	{
		return "Я в Адене, у телепорта. Жду " + waitMin + " минут.";
	}

	static String travelFailed(String suffix)
	{
		return "Не смог" + suffix + " добраться до Адена. Попроси ещё раз позже.";
	}

	static String askReady(String player)
	{
		return player == null ? "Готов?" : pick("Готов?", player + ", готов?");
	}

	static String waitOver(String suffix)
	{
		return "Не дождал" + suffix + ". Вернусь к своим делам - когда будешь готов, ты знаешь, где меня искать.";
	}

	static String noStrike()
	{
		return "Ты так и не ударил. " + SAY_WHERE;
	}

	static String arenaGone()
	{
		return "Не сегодня, значит. " + SAY_WHERE;
	}

	static String arenaFailed(String why)
	{
		return "Не выходит перенестись на арену (" + why + "). Попробуем позже - ты знаешь, где меня искать.";
	}

	static String strike()
	{
		return pick("Бей, как будешь готов.", "Арена наша. Бей, как будешь готов.", "Начинай - бей первым, как будешь готов.");
	}

	static String failed()
	{
		return pick(SAY_FAIL + ".", SAY_FAIL);
	}

	static String congratulate(String clan)
	{
		return pick("Поздравляю - испытание пройдено! Добро пожаловать в клан " + clan + ".", "Честная победа. Испытание пройдено, добро пожаловать в " + clan + "!");
	}
}
