/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0089 (owner report and quiz 20.12): the assist of a live leader is a mode that his words switch on and off; a player in his
 * target is never struck through the autoplay. No core calls: getters of Player, the bots' own methods.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Owner 20.12: "I only selected a character and Haldir fell on him at once; I gave no assist order. And even with one they must not
 * attack their own - a bot weighs the order and may refuse, let the model decide by the situation and the relations".
 * <ul>
 * <li><b>The mode</b> (quiz 20.12): a bot strikes the target of a LIVE leader (the leader of its party, the owner of a companion) only
 * after his words - «ассист», «по цели», «по моему указанию», «бей» - and until «не бей», «стоп», «хватит», «отбой», the end of the
 * party or of the service. Off (the default) the bot only defends: the monsters that hit it and its party. In memory only.</li>
 * <li><b>A monster</b> in his target with the mode on - at once ({@link #monster}, read by {@code AiHunt.assistPick} and
 * {@code AiBot.findThreat}).</li>
 * <li><b>A player</b> in his target with the mode on - never through the autoplay ({@link #strike}): one of its own side (party, clan,
 * alliance) is refused by the code - the only strike at one's own is the drain of a Destroyer on his own request ({@code AiLimits});
 * a stranger is the model's verdict ({@value #WHAT}: the relation to the target, the war, the karma), by the code when the model is
 * silent ({@link #fallback}); a "yes" goes through {@code AiCombat.engage} with all its rules.</li>
 * <li><b>A bot leader</b> has no mode: its party strikes the player it fights itself ({@code AiCombat.enemy}), never one of its own.</li>
 * </ul>
 * One event (TvT and the like) for both - the old way, the target at once.
 */
final class AiAssist
{
	/** What a line of the leader is. */
	enum Word
	{
		/** Not about the assist: the line goes on. */
		NONE,
		/** The mode on. */
		ON,
		/** The mode off, said in full («не бей», «ассист офф»). */
		OFF,
		/** A plain «стоп» / «хватит» / «отбой»: the mode off only when it is on (else the line goes on). */
		OFF_SOFT
	}

	/** What to do about a player in the leader's target. */
	enum Act
	{
		NONE,
		STRIKE,
		REFUSE_OWN,
		ASK,
		WAIT,
		REFUSE
	}

	/** The name of the model's question in the logs. */
	static final String WHAT = "ASSIST";
	/** A verdict about one target holds this long (ms): no second question while the leader keeps him in target. */
	static final long VERDICT_MS = 120_000L;
	/** One refusal line about one target in this long (ms). */
	static final long SAY_GAP_MS = 60_000L;
	/** A line of more words than this (after the address) is talk, not the switch. */
	static final int MAX_WORDS = 6;
	/** The general chat is heard this far (game units; the same as AiBotManager.HEAR_RANGE). */
	static final int HEAR = 1500;
	/** A player target farther than this is not struck (game units). */
	static final int REACH = 2000;
	private static final double TEMPERATURE = 0.5;
	private static final int MAX_TOKENS = 120;
	static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"attack\":{\"type\":\"boolean\"},\"say\":{\"type\":\"string\"}},\"required\":[\"attack\",\"say\"]}";

	private static final List<String> ON_WORDS = List.of("в ассист", "на ассист", "ассистируйте", "ассистируй", "ассистите", "ассистим", "ассисти", "ассист", "по моему указанию", "по указанию", "по моей цели", "по моему таргету", "по таргету", "по цели", "бить по цели", "бейте", "бей", "бьем", "assist me", "assist", "attack my target", "hit my target", "po moemu ukazaniyu", "po moemu ukazaniu", "po ukazaniyu", "po moei celi", "po moej celi", "po targetu", "po celi", "beite", "bejte", "beyte", "bei", "bej", "bey");
	private static final List<String> OFF_WORDS = List.of("не бейте", "не бей", "не бить", "не ассистите", "не ассисти", "не ассист", "без ассиста", "ассист офф", "ассист оф", "ассист выключи", "ассист выкл", "ассист стоп", "ассист отбой", "стоп ассист", "отбой ассиста", "отбой ассист", "хватит бить", "хватит ассиста", "не по цели", "не атакуйте", "не атакуй", "не трогайте", "не трогай", "не нападайте", "не нападай", "no assist", "assist off", "assist of", "stop assist", "stop attacking", "stop attack", "don t attack", "dont attack", "do not attack", "ne beite", "ne bejte", "ne bei", "ne bej", "ne bey", "bez assista", "ne atakui", "ne atakuj", "ne trogai", "ne trogaj");
	private static final Set<String> SOFT_WORDS = Set.of("стоп", "хватит", "отбой", "отставить", "stop", "enough", "hvatit", "otboi", "otboj");
	/** Words before the switch that address the party, not a name. */
	private static final Set<String> ADDRESS = Set.of("все", "всем", "ребята", "народ", "парни", "пати", "группа", "отряд", "так", "ну", "эй", "ок", "ка", "давай", "давайте", "теперь", "клод", "all", "guys", "party", "vse", "rebyata", "davai", "davaj", "davay", "nu", "ka", "ok", "hey", "ey");
	/** Words after the switch that only point at his target: anything else («бей Гоблина», «бей меня») is not the switch. */
	private static final Set<String> POINTERS = Set.of("его", "ее", "их", "цель", "цели", "мою", "моей", "мой", "моему", "таргет", "таргету", "по", "эту", "этого", "этих", "того", "сейчас", "теперь", "пожалуйста", "плиз", "указанию", "команде", "кого", "скажу", "покажу", "на", "в", "я", "pls", "please", "him", "her", "it", "them", "my", "target", "the", "now", "on", "ego", "ee", "ih", "cel", "celi", "moyu", "moei", "moej", "targetu");

	/** The bot (lower case) -> the live leader it assists. */
	private static final Map<String, String> MODE = new ConcurrentHashMap<>();

	/** The verdict about one target: strike or not, until when it holds. */
	private record Answer(boolean strike, long until)
	{
	}

	/** "bot|target" (lower case) -> the verdict. */
	private static final Map<String, Answer> ANSWERS = new ConcurrentHashMap<>();
	/** "bot|target": the model is asked now. */
	private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();
	/** "bot|target" -> when the bot said its refusal last. */
	private static final Map<String, Long> SAID = new ConcurrentHashMap<>();

	private AiAssist()
	{
	}

	private static String key(String name)
	{
		return name == null ? "" : name.toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- the words (pure)

	/**
	 * What the line is, after the address at its start (the bots' names, «все», «ребята»): the switch on - one of the owner's words and
	 * after it only words that point at his target; the switch off; a plain «стоп». A question («ассист нужен?») is never the switch.
	 * @param names the names of the bots that hear the line
	 */
	static Word word(String text, Collection<String> names)
	{
		if ((text == null) || text.isBlank() || text.trim().endsWith("?"))
		{
			return Word.NONE;
		}
		final List<String> words = new ArrayList<>();
		for (String w : AiNameMatch.words(text))
		{
			words.add(w.toLowerCase(Locale.ROOT).replace('ё', 'е'));
		}
		int at = 0;
		while ((at < words.size()) && (ADDRESS.contains(words.get(at)) || isName(words.get(at), names)))
		{
			at++;
		}
		int end = words.size();
		while ((end > at) && isName(words.get(end - 1), names))
		{
			end--; // «бей, Haldir» - the name after the word is the address too.
		}
		final List<String> rest = words.subList(at, end);
		if (rest.isEmpty() || (rest.size() > MAX_WORDS))
		{
			return Word.NONE;
		}
		final String line = String.join(" ", rest);
		if (SOFT_WORDS.contains(line))
		{
			return Word.OFF_SOFT;
		}
		if (after(line, OFF_WORDS) != null)
		{
			return Word.OFF;
		}
		final String tail = after(line, ON_WORDS);
		if (tail == null)
		{
			return Word.NONE;
		}
		for (String w : tail.isEmpty() ? new String[0] : tail.split(" "))
		{
			if (!POINTERS.contains(w))
			{
				return Word.NONE;
			}
		}
		return Word.ON;
	}

	private static boolean isName(String word, Collection<String> names)
	{
		if (names == null)
		{
			return false;
		}
		for (String n : names)
		{
			if (word.equalsIgnoreCase(n) || AiNameMatch.close(word, n, true))
			{
				return true;
			}
		}
		return false;
	}

	/** The rest of the line after the first phrase it starts with (whole words), {@code null} - it starts with none. */
	private static String after(String line, List<String> phrases)
	{
		for (String p : phrases)
		{
			if (line.equals(p))
			{
				return "";
			}
			if (line.startsWith(p + " "))
			{
				return line.substring(p.length() + 1);
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- the rules (pure)

	/**
	 * A player in the leader's target, the mode on.
	 * @param event both stand in one event (TvT and the like): the old way
	 * @param own the target is of the bot's own side (party, clan, alliance)
	 * @param verdict the verdict that still holds, {@code null} - none
	 * @param asked the model is asked now
	 */
	static Act playerAct(boolean event, boolean own, Boolean verdict, boolean asked)
	{
		if (event)
		{
			return Act.STRIKE;
		}
		if (own)
		{
			return Act.REFUSE_OWN;
		}
		if (verdict != null)
		{
			return verdict ? Act.STRIKE : Act.REFUSE;
		}
		return asked ? Act.WAIT : Act.ASK;
	}

	/** The verdict by the code when the model is silent: a war foe, a red one, one who hits the leader or the bot - and not a friend. */
	static boolean fallback(boolean warFoe, boolean red, boolean hitsUs, boolean friend)
	{
		return !friend && (warFoe || red || hitsUs);
	}

	/** The facts of the question to the model (pure: words in, the text out). */
	static String facts(String leader, String leaderRelation, String foe, int foeLevel, String foeClass, String foeClan, String foeState, String foeRelation, boolean warFoe, boolean hitsUs, int myLevel, int myHpPercent)
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("Лидер ").append(leader).append(" сказал бить по его цели. ").append(leaderRelation).append('\n');
		sb.append("Цель: ").append(foe).append(", ").append(foeLevel).append(" ур., ").append(foeClass).append(", клан: ").append((foeClan == null) || foeClan.isEmpty() ? "нет" : foeClan).append("; ").append(foeState).append(".\n");
		sb.append(foeRelation).append('\n');
		sb.append("Война твоего клана с её кланом: ").append(warFoe ? "да" : "нет").append(". Цель сейчас бьёт тебя или лидера: ").append(hitsUs ? "да" : "нет").append(".\n");
		sb.append("Ты: ").append(myLevel).append(" ур., здоровье ").append(myHpPercent).append(" %.\n");
		sb.append("Ответь JSON: attack - true (бью) или false (отказываюсь), say - одна короткая фраза лидеру от первого лица, в своём характере.");
		return sb.toString();
	}

	// ---------------------------------------------------------------- the mode

	/** The mode of {@code botName} for the leader {@code leaderName} (any case). */
	static boolean on(String botName, String leaderName)
	{
		final String l = MODE.get(key(botName));
		return (l != null) && l.equalsIgnoreCase(leaderName);
	}

	/** The mode is on and still has its ground: the bot is in the leader's party, or his companion on service. Else it is dropped. */
	static boolean on(Player me, Player leader)
	{
		if ((me == null) || (leader == null) || !on(me.getName(), leader.getName()))
		{
			return false;
		}
		if (me.isInParty() && (me.getParty() == leader.getParty()))
		{
			return true;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(me.getName());
		if ((bot != null) && AiCompanion.serving(bot) && leader.getName().equalsIgnoreCase(AiCompanion.owner(bot)))
		{
			return true;
		}
		set(me.getName(), null);
		return false;
	}

	/** Switches the mode: {@code leaderName} - on for him, {@code null} - off. @return {@code true} if it changed */
	static boolean set(String botName, String leaderName)
	{
		final String k = key(botName);
		if (leaderName == null)
		{
			final boolean was = MODE.remove(k) != null;
			ANSWERS.keySet().removeIf(a -> a.startsWith(k + "|"));
			SAID.keySet().removeIf(a -> a.startsWith(k + "|"));
			return was;
		}
		final String before = MODE.put(k, leaderName);
		return (before == null) || !before.equalsIgnoreCase(leaderName);
	}

	/**
	 * ADR-0090: the live player of the bot's party whose word turned its assist on, or {@code null} (no mode, not in one party any more).
	 * {@code AiHunt.assistPick} takes his target before the party leader's - also for the bot that leads the party.
	 */
	static Player giver(Player me)
	{
		final String name = me == null ? null : MODE.get(key(me.getName()));
		final org.l2jmobius.gameserver.entity.groups.Party party = (name == null) ? null : me.getParty();
		if (party == null)
		{
			return null;
		}
		for (Player m : party.getMembers())
		{
			if ((m != me) && m.getName().equalsIgnoreCase(name))
			{
				return m;
			}
		}
		return null;
	}

	/**
	 * The monster of the leader's target for the bot ({@code AiHunt.assistPick}, {@code AiBot.findThreat}): a bot leader's - as before;
	 * a live leader's - only with the mode on. A player in his target is never returned here ({@link #strike}), but in one event.
	 * @return the target to hit, {@code null} - none
	 */
	static Creature monster(Player me, Player leader)
	{
		if ((me == null) || (leader == null) || !(leader.getTarget() instanceof Creature c) || c.isAlikeDead())
		{
			return null;
		}
		if (c.isPlayable())
		{
			final Player foe = c.asPlayer();
			final boolean event = (foe != null) && (foe != me) && me.isOnEvent() && foe.isOnEvent() && !(me.isInParty() && me.getParty().containsPlayer(foe));
			return event ? c : null;
		}
		if (!c.isAttackable())
		{
			return null;
		}
		return AiBotManager.getInstance().isBot(leader) || on(me, leader) ? c : null;
	}

	// ---------------------------------------------------------------- the chat (AiBotManager.heard)

	/**
	 * A line of a live player: the switch of the mode for the bots that are his to order - the bots of the party he leads and his
	 * companions on service (the general chat - in hearing range, the party chat - his party, a whisper - that bot); a name in the
	 * line - only the named. @return {@code true} if the line was the switch (answered here, the model is not asked)
	 */
	static boolean heard(Player sender, ChatType type, Player whisperTo, String text)
	{
		if ((sender == null) || (text == null) || ((type != ChatType.GENERAL) && (type != ChatType.PARTY) && (type != ChatType.WHISPER)))
		{
			return false;
		}
		final List<AiBot> mine = hearers(sender, type, whisperTo);
		if (mine.isEmpty())
		{
			return false;
		}
		final List<String> names = new ArrayList<>();
		for (AiBot b : mine)
		{
			names.add(b.getName());
		}
		final Word word = word(text, names);
		if (word == Word.NONE)
		{
			return false;
		}
		final List<AiBot> named = AiNameMatch.named(text, mine, AiBot::getName, true);
		final List<AiBot> to = named.isEmpty() ? mine : named;
		final String leader = sender.getName();
		if ((word == Word.OFF_SOFT) && to.stream().noneMatch(b -> on(b.getName(), leader)))
		{
			return false; // A plain «стоп» with no assist running: another handler's or the model's line.
		}
		final boolean turnOn = word == Word.ON;
		AiBot speaker = null;
		for (AiBot b : to)
		{
			set(b.getName(), turnOn ? leader : null);
			final Player bp = b.getPlayer();
			if (turnOn && AiCompanion.serving(b) && (b.getGoals().getMode() != AiGoals.Mode.ASSIST))
			{
				b.getGoals().setMode(AiGoals.Mode.ASSIST, leader); // «бей» to a companion told to wait or only to follow: by his side again.
			}
			if (!turnOn && (bp != null) && (b.getCombat().enemy() != null) && b.getCombat().enemy().isPlayable() && (b.getCombat().enemy() == sender.getTarget()))
			{
				b.getCombat().abandon("лидер " + leader + " сказал не бить"); // The fight its assist started ends with the word.
			}
			if ((speaker == null) || ((bp != null) && (bp.calculateDistance3D(sender) < speaker.getPlayer().calculateDistance3D(sender))))
			{
				speaker = b;
			}
			if (AiDebugLog.on(b.getName()))
			{
				AiDebugLog.log(b.getName(), "MODE", "ASSIST MODE " + (turnOn ? "ON" : "OFF") + " by " + leader + " (" + type + ": " + text + ")");
			}
		}
		if (speaker != null)
		{
			final String line = turnOn ? (to.size() > 1 ? "Есть, бьём по твоей цели. Скажешь «стоп» — перестанем." : "Есть, бью по твоей цели. Скажешь «стоп» — перестану.") : (to.size() > 1 ? "Понял" + speaker.getPersona().g("", "а") + ", без твоего слова не бьём." : "Понял" + speaker.getPersona().g("", "а") + ", без твоего слова не бью.");
			tell(speaker.getPlayer(), sender, type, line, false);
		}
		return true;
	}

	/** The bots this live player may order to assist and that hear this line. */
	private static List<AiBot> hearers(Player sender, ChatType type, Player whisperTo)
	{
		final List<AiBot> out = new ArrayList<>();
		final AiBotManager manager = AiBotManager.getInstance();
		// ADR-0090 (owner quiz 20.12, round 2; run 20.12: the owner was a member of a party a bot led - his «бей» went to the model, which
		// read it as "attack the speaker"): in the party chat or by a whisper the word of any live member counts, whoever leads.
		final boolean leads = sender.isInParty() && ((sender.getParty().getLeader() == sender) || (type != ChatType.GENERAL));
		if (leads)
		{
			for (Player m : sender.getParty().getMembers())
			{
				final AiBot b = m == sender ? null : manager.getBot(m.getName());
				if ((b != null) && hears(b, sender, type, whisperTo, true))
				{
					out.add(b);
				}
			}
		}
		for (String name : AiCompanion.companionsOf(sender.getName()))
		{
			final AiBot b = manager.getBot(name);
			if ((b != null) && !out.contains(b) && hears(b, sender, type, whisperTo, sender.isInParty() && (b.getPlayer() != null) && (b.getPlayer().getParty() == sender.getParty())))
			{
				out.add(b);
			}
		}
		return out;
	}

	private static boolean hears(AiBot b, Player sender, ChatType type, Player whisperTo, boolean sameParty)
	{
		final Player bp = b.getPlayer();
		if ((bp == null) || !b.isSpawned() || bp.isDead() || AiQuestLab.is(b.getName()))
		{
			return false;
		}
		return switch (type)
		{
			case WHISPER -> bp == whisperTo;
			case PARTY -> sameParty;
			default -> bp.calculateDistance3D(sender) <= HEAR;
		};
	}

	/** The bot's line to the leader: the channel he spoke in (a party line only inside one party, else a whisper). */
	private static void tell(Player me, Player leader, ChatType type, String line, boolean model)
	{
		if ((me == null) || (leader == null) || (line == null) || line.isBlank())
		{
			return;
		}
		final boolean party = me.isInParty() && (me.getParty() == leader.getParty());
		if ((type == ChatType.PARTY) && party)
		{
			if (model)
			{
				AiSocial.sayModel(me, ChatType.PARTY, line);
			}
			else
			{
				AiSocial.say(me, ChatType.PARTY, line);
			}
		}
		else if ((type == ChatType.GENERAL) && (me.calculateDistance3D(leader) <= HEAR))
		{
			if (model)
			{
				AiSocial.sayModel(me, ChatType.GENERAL, line);
			}
			else
			{
				AiSocial.say(me, ChatType.GENERAL, line);
			}
		}
		else if (model)
		{
			AiSocial.whisperModel(me, leader, line);
		}
		else
		{
			AiSocial.whisper(me, leader, line);
		}
	}

	// ---------------------------------------------------------------- a player in the leader's target (the bot's tick)

	/**
	 * The tick of a bot that assists {@code leader} (AiGoals, the ASSIST mode): a player the leader points at. A bot leader - the player
	 * it fights itself; a live leader - his target with the mode on: own side refused, a stranger by the verdict.
	 * @return {@code true} if the bot fights that player now (AiCombat drives it)
	 */
	static boolean strike(AiBot bot, Player me, Player leader)
	{
		if ((bot == null) || (me == null) || (leader == null) || (me == leader) || me.isDead() || leader.isDead() || AiQuestLab.is(bot.getName()))
		{
			return false;
		}
		final boolean botLeader = AiBotManager.getInstance().isBot(leader);
		final Creature c;
		if (botLeader)
		{
			final AiBot lb = AiBotManager.getInstance().getBot(leader.getName());
			c = lb == null ? null : lb.getCombat().enemy();
		}
		else
		{
			c = on(me, leader) && (leader.getTarget() instanceof Creature t) ? t : null;
		}
		if ((c == null) || !c.isPlayable() || c.isDead() || (me.calculateDistance3D(c) > REACH))
		{
			return false;
		}
		final Player foe = c.asPlayer();
		if ((foe == null) || (foe == me) || (foe == leader))
		{
			return false;
		}
		final boolean own = AiCombat.own(me, foe);
		if (botLeader)
		{
			if (own || bot.getGroup().supportOnly())
			{
				return false; // One of its own; a healer / buffer of the party keeps to its work (AiTacticsSupport).
			}
			bot.getCombat().engage(c, "бьёт того, с кем бьётся лидер " + leader.getName());
			return bot.getCombat().enemy() == c;
		}
		final String k = key(me.getName()) + "|" + key(foe.getName());
		final long now = System.currentTimeMillis();
		Answer answer = ANSWERS.get(k);
		if ((answer != null) && (answer.until() < now))
		{
			ANSWERS.remove(k, answer);
			answer = null;
		}
		switch (playerAct(me.isOnEvent() && foe.isOnEvent(), own, answer == null ? null : answer.strike(), ASKED.contains(k)))
		{
			case STRIKE:
			{
				bot.getCombat().engage(c, "по цели лидера " + leader.getName());
				return bot.getCombat().enemy() == c;
			}
			case REFUSE_OWN:
			{
				final Long said = SAID.get(k);
				if ((said == null) || ((now - said) > SAY_GAP_MS))
				{
					SAID.put(k, now);
					tell(me, leader, ChatType.PARTY, foe.getName() + " — свой, по своим не бью.", false);
					if (AiDebugLog.on(bot.getName()))
					{
						AiDebugLog.log(bot.getName(), "COMBAT", "ASSIST REFUSED " + foe.getName() + " - own side (the target of " + leader.getName() + ")");
					}
				}
				return false;
			}
			case ASK:
			{
				ask(bot, me, leader, foe, k);
				return false;
			}
			default:
			{
				return false;
			}
		}
	}

	private static void ask(AiBot bot, Player me, Player leader, Player foe, String k)
	{
		final boolean war = AiClanCore.warFoes(me, foe);
		final boolean red = foe.getKarma() > 0;
		final boolean hits = (((foe.getTarget() == me) || (foe.getTarget() == leader)) && (foe.isAttackingNow() || foe.isCastingNow())) || bot.getPersona().attackedRecentlyBy(foe.getName(), SAY_GAP_MS);
		final boolean byCode = fallback(war, red, hits, bot.getCombat().isFriendOf(me, foe));
		final String leaderName = leader.getName();
		final String foeName = foe.getName();
		ASKED.add(k);
		boolean queued = false;
		try
		{
			final AiLlm llm = AiBotManager.getInstance().llm();
			final String state = red ? "красный (убийца, карма " + foe.getKarma() + ")" : foe.getPvpFlag() > 0 ? "с флагом (в бою с игроками)" : "белый: первый удар по нему повесит флаг на тебя, а убийство даст карму";
			final String system = AiLlm.world() + AiLlm.persona(bot, leaderName) + "\nТвой лидер просит ударить по игроку. Ты не обязан: взвесь, кто тебе цель, война ли у вас, чем это кончится для тебя. Можешь отказаться.";
			final String user = facts(leaderName, bot.getPersona().relationText(leaderName), foeName, foe.getLevel(), String.valueOf(foe.getPlayerClass()), foe.getClan() == null ? "" : foe.getClan().getName(), state, bot.getPersona().relationText(foeName), war, hits, me.getLevel(), (int) me.getCurrentHpPercent());
			queued = (llm != null) && llm.requestPlayerJson(bot.getName(), WHAT, system, user, SCHEMA, TEMPERATURE, MAX_TOKENS, json -> answered(bot, leaderName, foeName, k, json, byCode));
		}
		catch (Exception e)
		{
			queued = false;
		}
		if (!queued)
		{
			answered(bot, leaderName, foeName, k, null, byCode);
		}
	}

	/** The model's answer (or none - the code's): the verdict is kept, the bot says its line; the strike itself is the next tick's. */
	private static void answered(AiBot bot, String leaderName, String foeName, String k, Object json, boolean byCode)
	{
		final boolean strike = verdict(json, byCode);
		ANSWERS.put(k, new Answer(strike, System.currentTimeMillis() + VERDICT_MS));
		ASKED.remove(k);
		String say = json == null ? "" : AiData.getString(json, "say", "");
		if (say.isBlank())
		{
			say = strike ? "Бью " + foeName + "." : foeName + " бить не стану.";
		}
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "COMBAT", "ASSIST VERDICT on " + foeName + " (the target of " + leaderName + "): " + (strike ? "STRIKE" : "REFUSED") + (json == null ? " by the code (no answer of the model)" : " by the model") + " - " + say);
		}
		tell(bot.getPlayer(), bot.findPlayer(leaderName), ChatType.PARTY, say, json != null);
	}

	/** The verdict of an answer: the model's "attack", the code's when there is no answer. */
	static boolean verdict(Object json, boolean byCode)
	{
		return json == null ? byCode : AiData.getBoolean(json, "attack", byCode);
	}

	// ---------------------------------------------------------------- the prompt

	/** The mode in the bot's state for the model: only for a bot in a live leader's party or a companion with an owner ("" else). */
	static String promptLine(AiBot bot)
	{
		final Player me = bot == null ? null : bot.getPlayer();
		if (me == null)
		{
			return "";
		}
		String leader = null;
		if (AiCompanion.serving(bot))
		{
			leader = AiCompanion.owner(bot);
		}
		else if (me.isInParty() && (me.getParty().getLeader() != null) && (me.getParty().getLeader() != me) && !AiBotManager.getInstance().isBot(me.getParty().getLeader()))
		{
			leader = me.getParty().getLeader().getName();
		}
		if (leader == null)
		{
			return "";
		}
		return on(bot.getName(), leader) ? "\nАссист включён: бьёшь по цели " + leader + " (монстров — сразу; игрока — только если это не свой и ты сам решил бить), пока он не скажет «стоп» или «не бей»." : "\nАссист выключен: по цели " + leader + " не бьёшь, только защищаешь себя и пати. Начнёшь бить по его цели, когда он скажет «ассист», «по цели» или «бей».";
	}

	// ---------------------------------------------------------------- an order by name (AiAct.attack)

	/**
	 * A plan step "attack this player" (the model's ATTACK, a companion's «бей <имя>»): one of the bot's own side is never attacked by
	 * an order - but in one event. @return the refusal in words, {@code null} - may attack
	 */
	static String refusal(Player me, Player foe)
	{
		if ((me == null) || (foe == null) || (me.isOnEvent() && foe.isOnEvent()))
		{
			return null;
		}
		return AiCombat.own(me, foe) ? "не напал на " + foe.getName() + ": это свой (пати, клан или альянс), по своим не бью" : null;
	}
}
