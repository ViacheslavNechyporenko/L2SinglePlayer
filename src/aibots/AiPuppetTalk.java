/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs (ADR-0037, section 9; the second note of the architect, item 2; ADR-0038, section 5): the words and the rules of a
 * puppet - the commands of the owner by word roots (Cyrillic and translit), the names by consonants, the limit per owner (an epic double
 * among them), the ready lines by kind, the status JSON. Logic only: no core calls (the bodies are AiPuppet, AiPuppetChat,
 * AiPuppetBrain). The prompt of the model is AiPuppetActs.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The pure part of {@link AiPuppet}: everything here takes plain facts (strings, numbers) and is checked by tools\puppet_test without a
 * world. The lines are Russian (the owner hears them by voice; the chat gets them transliterated by the body).
 */
final class AiPuppetTalk
{
	/** The watch period, ms. */
	static final long TICK_MS = 500;
	/** Following, a puppet farther than this from its owner is teleported to him, game units. */
	static final int LEASH = 1500;
	/** The same for a puppet that cannot walk (canMove = false of its template, rooted), game units. */
	static final int IMMOBILE_LEASH = 300;
	/** Standing (or hitting), a puppet whose owner went farther than this is let go (stops hitting), game units. */
	static final int STAY_LEASH = 3000;
	/** Following, a puppet nearer than this to its owner does not move, game units. */
	static final int FOLLOW_NEAR = 150;
	/** It walks up to the owner this near, game units. */
	static final int FOLLOW_OFFSET = 80;
	/** The random offset of a teleport to the owner, game units. */
	static final int TELEPORT_OFFSET = 100;
	/** Standing, a puppet pushed farther than this from its spot walks back, game units. */
	static final int STAY_SLACK = 60;
	/** An attacker it answers is forgotten this far, game units. */
	static final int FOE_RANGE = 1200;
	/** Talks kept (NPC object ids); beyond this the talks of NPCs gone from the world are dropped. */
	static final int TALKS_KEPT = 32;
	/** Puppets of one owner at once. */
	static final int MAX_PER_OWNER = 3;
	/** Raid bosses among them (an assumption of the agent, ADR-0037 11.8). */
	static final int MAX_RAIDS = 1;
	/** Epic doubles among them (an assumption of the agent, ADR-0038 8.2). */
	static final int MAX_EPICS = 1;
	/** Hitting all around, a puppet takes the next stranger monster this near to itself, game units. */
	static final int ALL_RANGE = 900;
	/** "Hit" without a target: the nearest stranger monster this near, game units. */
	static final int NEAR_RANGE = 900;
	/** Helping, a puppet answers a monster this near to itself, game units. */
	static final int ASSIST_RANGE = 900;
	/** Guarding, a stranger monster this near to the spot is hit, game units. */
	static final int GUARD_RADIUS = 400;
	/** Guarding, a monster that ran this far from the spot is let go, game units. */
	static final int GUARD_CHASE = 800;
	/** A creature named in an order ("hit X", "go to X") is looked for this near, game units. */
	static final int NAMED_RANGE = 1500;
	/** Lines of the talk with one NPC given to the model. */
	static final int TRANSCRIPT = 6;
	/** A line said by a puppet is cut to this many characters. */
	static final int LINE_MAX = 200;
	static final String WHY_TOO_MANY = "у тебя уже трое оживлённых";
	static final String WHY_RAID_TAKEN = "рейд-босс у тебя уже есть";
	static final String WHY_EPIC_TAKEN = "воплощение эпика у тебя уже есть";
	static final String WHY_NO_DOUBLES = "воплощения не установлены — нужен шаг 10";
	static final String WHY_NO_DOUBLE = "этот эпик не воплощается";
	static final String WHY_POWERS = "режим сил выключен";
	static final String WHY_NO_TARGET = "нет цели";
	static final String WHY_LIVE_ONLY = "оживлять может только живой игрок";
	static final String WHY_DEAD = "он мёртв или исчез";
	static final String WHY_EPIC = "эпик-босс не пойдёт";
	static final String WHY_SIEGE = "осадная стража не покидает замок";
	static final String WHY_SIEGE_THING = "это часть осады";
	static final String WHY_NOT_ALIVE = "это не живое существо";
	static final String WHY_DOOR = "дверь не оживить";
	static final String WHY_DECOY = "это лишь обманка";
	static final String WHY_BEAST = "этот зверь уже чей-то";
	static final String WHY_FESTIVAL = "он принадлежит Фестивалю Тьмы";
	static final String WHY_RIFT = "он принадлежит Разлому";
	static final String WHY_QUEST = "он нужен квесту";
	static final String WHY_CHEST = "сундук не оживить";
	static final String WHY_WALKER = "он ходит своим маршрутом";
	static final String WHY_MINION = "свита рейд-босса не уйдёт от него";
	static final String WHY_YOURS = "он уже служит тебе";
	static final String WHY_TAKEN = "он уже служит %s";
	static final String WHY_FAILED = "не вышло оживить";
	static final String WHY_UNKNOWN = "нет такого оживлённого: %s";
	static final String WHY_NOT_UNDERSTOOD = "приказ не понят";
	static final String SAY_NO_TARGET = "Кого бить? Выбери цель.";
	static final String SAY_NO_PLAYERS = "Игроков не трогаю.";
	static final String SAY_NOT_SELF = "Себя бить не стану.";
	static final String SAY_TARGET_DEAD = "Он уже мёртв.";
	static final String SAY_OWN_SIDE = "Своих не трогаю.";
	static final String SAY_NO_HOME = "Мне некуда возвращаться: я здесь по твоей воле.";
	static final String SAY_NO_ENEMY = "Врагов рядом не вижу.";
	static final String SAY_NOT_FOUND = "Не вижу, о ком ты.";
	static final String SAY_NO_PLACE = "Не вижу, куда идти.";
	/** An order to hit a real epic boss (GrandBoss; its doubles may be hit). */
	static final String SAY_REAL_EPIC = "Этого не трону: его судьба записана не мной.";
	/** TALK_TO refused by the banter (nobody of that name near, or the partner in a fight / dead / gone). */
	static final String SAY_NO_PARTNER = "Не с кем говорить.";
	/** "Hit with a skill": the template has no skill on one target (AiPuppetSkills#hasStrike). */
	static final String SAY_NO_SKILL = "Нет у меня такого умения.";
	/** "Hit the area": the template has no mass strike (AiPuppetSkills#hasMass). */
	static final String SAY_NO_MASS = "Нет у меня удара по площади.";
	/** "Hit the area": the skill is in its reuse, the MP is short, or a cast goes on. */
	static final String SAY_NOT_READY = "Умение ещё не готово.";
	/** "Hit the area": no stranger in its reach - no cast. */
	static final String SAY_NOBODY = "Некого бить.";
	/** "Hit the area" passed on by the power "order" (a line of the model's plan): only the owner's own word to the puppet carries it. */
	static final String SAY_MASS_OWNER_ONLY = "Такое мне приказывает только хозяин — сам.";

	/** What a puppet is in the world: the ready lines and the persona go by it. */
	enum Kind
	{
		MOB("тварь из диких земель"),
		GUARD("городской стражник"),
		MERCHANT("житель города - торговец или мастер"),
		RAID("могучий владыка, рейд-босс"),
		EPIC("воплощение древнего эпического владыки, призванное силой Каина");

		final String persona;

		Kind(String persona)
		{
			this.persona = persona;
		}
	}

	/** The standing order of a puppet. */
	enum Order
	{
		FOLLOW,
		STAY,
		ATTACK,
		/** Stands on the spot and hits the stranger monsters that come near it. */
		GUARD,
		/** Hits the stranger monsters around, the nearest first, while there are any. */
		ALL
	}

	/** A command of the owner, in the order of the checks. */
	enum Command
	{
		SAY,
		ASSIST_OFF,
		/** A hit word with a word of an area ("ударь масухой"): before {@link #SKILL} and the attacks. */
		MASS,
		/** A hit word with a word of a skill ("въеби скилом"): before the attacks. */
		SKILL,
		ATTACK_ALL,
		ATTACK,
		ASSIST_ON,
		GUARD,
		FOLLOW,
		COME,
		STAY,
		HOME
	}

	/** A parsed command; {@code rest} - the words to say (only {@link Command#SAY}, else ""). */
	record Parsed(Command command, String rest)
	{
	}

	/** What the watch does with a puppet. */
	enum Watch
	{
		THINK,
		TELEPORT,
		RELEASE,
		FOLLOW_AGAIN
	}

	/** One row of {@link #statusJson}; {@code temper} - the name of its temper ("" - none, ADR-0038). */
	record Row(String name, int id, String owner, String order, String kind, String temper)
	{
		Row(String name, int id, String owner, String order, String kind)
		{
			this(name, id, owner, order, kind, "");
		}
	}

	/** The talk with one NPC: the last {@value #TRANSCRIPT} lines and one question to the model at a time. */
	static final class Talk
	{
		private final Deque<String> _lines = new ArrayDeque<>();
		final AtomicBoolean asking = new AtomicBoolean();

		synchronized void add(String line)
		{
			_lines.addLast(line);
			while (_lines.size() > TRANSCRIPT)
			{
				_lines.removeFirst();
			}
		}

		synchronized List<String> snapshot()
		{
			return new ArrayList<>(_lines);
		}
	}

	private record Token(String word, int end)
	{
	}

	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{Nd}]+");
	/** A word before a command that turns it off ("не бей"). */
	private static final Set<String> NEGATION = Set.of("не", "ne", "nie", "dont");
	/** Words of an NPC name that do not name it. */
	private static final Set<String> NAME_STOP = Set.of("of", "the", "and");
	/** "скажи что-нибудь" is a talk, not words to repeat. */
	private static final Set<String> SAY_ANYTHING = Set.of("что нибудь", "что то", "chto nibud", "chto to", "something");
	/** Signs between "скажи" and the words to say. */
	private static final String SAY_REST_LEAD = "^[\\s,:;.!?\\-\"'«»]+";

	// Patterns: words separated by a space; a word ending with '*' matches by its start. Checked in the order of Command.
	private static final List<String> SAY = List.of("скажи*", "skazhi*", "say");
	/** The hit words of the owner (10.12, ADR-0039): attacks by themselves, a skill or a mass strike with a word of {@link #SKILL_WORDS} / {@link #MASS_WORDS} ("ё" is read as "е"; "v'ebi" is two words). */
	private static final List<String> HIT = List.of("удар*", "въеби*", "вьеби*", "уеби", "ебни*", "ебани", "жахни*", "долбани*", "udar*", "vebi*", "vyebi*", "v ebi", "uebi", "ebni*", "ebani", "zhahni*", "zhakhni*", "dolbani*");
	private static final List<String> ATTACK = attackWords(List.of("бей*", "атаку*", "атака", "убей*", "убить", "напади*", "нападай*", "фас", "bey", "bej", "beyte", "ataku*", "attack*", "kill", "ubey", "ubej", "napadi", "napaday", "fas"));
	/** A word of a skill after (or before) a hit word: "ударь скиллом", "въеби скилом", "бей умением", "udar skilom". */
	private static final List<String> SKILL_WORDS = List.of("скил*", "умени*", "магие*", "магией", "заклинани*", "skil*", "umeni*", "magie*", "magiei", "zaklinani*", "spell*");
	/** A word of a mass strike: "ёбни масухой", "ударь массовым", "бей по площади", "aoe". */
	private static final List<String> MASS_WORDS = List.of("масух*", "массух*", "масов*", "массов*", "масс", "площад*", "аое", "masuh*", "massuh*", "masukh*", "massukh*", "masov*", "massov*", "mass", "ploshchad*", "ploshad*", "aoe");
	/** The words after an attack word that make it "all around" ("бей всех", "бей мобов"). */
	private static final List<String> ALL_WORDS = List.of("всех", "мобов", "монстров", "vseh", "vsekh", "vsex", "mobov", "monstrov", "all", "everyone", "everybody", "mobs");
	private static final List<String> ATTACK_ALL = allAround();
	private static final List<String> ASSIST_OFF = List.of("не лезь", "не лезьте", "не помогай", "не помогайте", "не вмешивайся", "отстань от них", "оставь их", "ne lez", "ne pomogay", "ne pomogaj", "ne pomogai", "ne vmeshivaysya", "otstan ot nih", "otstan ot nikh", "ostav ih", "stay out", "dont help");
	private static final List<String> ASSIST_ON = List.of("помогай", "помогайте", "помоги", "защищай*", "защити*", "pomogay", "pomogaj", "pomogai", "pomogi", "zashchishchay*", "zashishay*", "zashchishchaj*", "zashishaj*", "zashiti", "help", "protect*", "defend*");
	private static final List<String> GUARD = List.of("охраняй*", "сторожи*", "охрани*", "ohranyay*", "ohranyaj*", "ohranyai*", "okhranyay*", "storozhi*"); // No English "guard": it is a word of NPC names (a town Guard addressed by name).
	private static final List<String> FOLLOW = List.of("за мной", "иди за", "следуй*", "следом", "za mnoy", "za mnoj", "idi za", "sleduy*", "sleduj*", "follow*");
	private static final List<String> COME = List.of("ко мне", "сюда", "подойди*", "ko mne", "syuda", "sjuda", "suda", "podoydi*", "podojdi*", "come");
	private static final List<String> STAY = List.of("стой", "стойте", "стоять", "стоп", "жди", "ждите", "замри", "stoy", "stoj", "zhdi", "stay", "wait", "stop");
	private static final List<String> HOME = List.of("домой", "domoy", "domoj", "domoi", "свободен", "свободна", "свободны", "svoboden", "svobodna", "возвращайся", "vozvrashchaysya", "vozvraschaysya", "vozvrashaysya", "go home", "dismissed", "уходи", "уходите", "проваливай*", "прочь", "uhodi", "ukhodi", "provalivay*", "provalivaj*", "provalivai*", "proch", "go away", "begone");

	private static final List<String> SERVE_MOB = List.of("Ррр... Я твой. Веди.", "Слушаю, хозяин.", "Чую твою волю. Иду.");
	private static final List<String> SERVE_GUARD = List.of("Слушаюсь. Веди.", "Мой пост теперь рядом с тобой.", "Страж к твоим услугам.");
	private static final List<String> SERVE_MERCHANT = List.of("Лавка подождёт. Веди.", "Ох... Что ж, я с тобой.", "Торговля потом. Куда идём?");
	private static final List<String> SERVE_RAID = List.of("Ты разбудил меня, смертный. Веди.", "Моя сила - твоя. Пока.", "Говори. Я иду за тобой.");
	private static final List<String> SERVE_EPIC = List.of("Каин велел мне терпеть тебя, червь. Веди, пока я не передумал.", "Склонись: тебе служит древняя сила. Временно.");
	private static final List<String> BYE_EPIC = List.of("Наконец-то. Не зови меня по пустякам.", "Я ухожу. Помни, чьей милостью ты жив.");
	private static final List<String> IDLE_EPIC = List.of("Ты утомляешь меня, смертный.", "Говори, раз уж Каин велел мне слушать.");
	private static final List<String> REFUSE_EPIC = List.of("Нет. Я не пёс, чтобы бегать по твоему слову.", "Сделай это сам, ничтожество.", "Не сейчас. И не тебе мне приказывать.");
	private static final List<String> ACK_EPIC = List.of("Ладно, жалкий смертный. Только ради Каина.", "Сделаю. Не привыкай.");
	private static final List<String> BYE_MOB = List.of("Ухожу к своим.", "Ррр... Прощай.");
	private static final List<String> BYE_GUARD = List.of("Возвращаюсь на пост.", "Служба зовёт. Прощай.");
	private static final List<String> BYE_MERCHANT = List.of("Пора к прилавку.", "Пойду, товар заждался.");
	private static final List<String> BYE_RAID = List.of("Я возвращаюсь в своё логово.", "Мы ещё встретимся, смертный.");
	private static final List<String> IDLE_MOB = List.of("Ррр... Слова путаются. Я слушаю.", "Я рядом, хозяин.");
	private static final List<String> IDLE_GUARD = List.of("Говори по делу, я на службе.", "Слушаю.");
	private static final List<String> IDLE_MERCHANT = List.of("Хм... Дай подумать.", "Я слушаю, слушаю.");
	private static final List<String> IDLE_RAID = List.of("Говори яснее, смертный.", "Я слушаю. Пока.");

	private AiPuppetTalk()
	{
	}

	// ---------------------------------------------------------------- commands

	/**
	 * The command in a line of the owner, or {@code null} (a talk). Checked in the order of {@link Command}: "скажи" takes the rest of the
	 * line as the words to say; a word after "не" does not count ("не бей").
	 */
	static Parsed command(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final List<Token> tokens = tokens(text);
		final int say = find(tokens, SAY);
		if (say >= 0)
		{
			final String rest = text.substring(tokens.get(say).end()).replaceFirst(SAY_REST_LEAD, "").trim();
			final String plain = String.join(" ", words(rest));
			if (!rest.isEmpty() && !SAY_ANYTHING.contains(plain))
			{
				return new Parsed(Command.SAY, rest);
			}
		}
		if (find(tokens, ASSIST_OFF) >= 0)
		{
			return new Parsed(Command.ASSIST_OFF, "");
		}
		final boolean hit = find(tokens, ATTACK) >= 0;
		if (hit && (find(tokens, MASS_WORDS) >= 0))
		{
			return new Parsed(Command.MASS, "");
		}
		if (hit && (find(tokens, SKILL_WORDS) >= 0))
		{
			return new Parsed(Command.SKILL, "");
		}
		if (find(tokens, ATTACK_ALL) >= 0)
		{
			return new Parsed(Command.ATTACK_ALL, "");
		}
		if (find(tokens, ATTACK) >= 0)
		{
			return new Parsed(Command.ATTACK, "");
		}
		if (find(tokens, ASSIST_ON) >= 0)
		{
			return new Parsed(Command.ASSIST_ON, "");
		}
		if (find(tokens, GUARD) >= 0)
		{
			return new Parsed(Command.GUARD, "");
		}
		if (find(tokens, FOLLOW) >= 0)
		{
			return new Parsed(Command.FOLLOW, "");
		}
		if (find(tokens, COME) >= 0)
		{
			return new Parsed(Command.COME, "");
		}
		if (find(tokens, STAY) >= 0)
		{
			return new Parsed(Command.STAY, "");
		}
		if (find(tokens, HOME) >= 0)
		{
			return new Parsed(Command.HOME, "");
		}
		return null;
	}

	/** The attack words and the hit words of {@link #HIT} (one list: "ударь его" is an attack, "ударь всех" - all around). */
	private static List<String> attackWords(List<String> attack)
	{
		final List<String> out = new ArrayList<>(attack);
		out.addAll(HIT);
		return List.copyOf(out);
	}

	/**
	 * A command only the owner's own word to the puppet carries out (ADR-0039): {@link Command#MASS}; passed on by the power "order" (its text
	 * is written by a model) it is refused.
	 */
	static boolean ownerOnly(Command command)
	{
		return command == Command.MASS;
	}

	/** Every attack word followed by a word of "all" ("бей всех", "bej mobov", "kill all"). */
	private static List<String> allAround()
	{
		final List<String> out = new ArrayList<>();
		for (String verb : ATTACK)
		{
			for (String all : ALL_WORDS)
			{
				out.add(verb + " " + all);
			}
		}
		return List.copyOf(out);
	}

	private static List<Token> tokens(String text)
	{
		final List<Token> out = new ArrayList<>();
		final Matcher m = WORD.matcher(text);
		while (m.find())
		{
			out.add(new Token(m.group().toLowerCase(Locale.ROOT).replace('ё', 'е'), m.end()));
		}
		return out;
	}

	/** Lower case words of a text (yo as ye). */
	private static List<String> words(String text)
	{
		final List<String> out = new ArrayList<>();
		for (Token t : tokens(text))
		{
			out.add(t.word());
		}
		return out;
	}

	/** @return the index of the last token of the first match not negated, or -1 */
	private static int find(List<Token> tokens, List<String> patterns)
	{
		for (int i = 0; i < tokens.size(); i++)
		{
			if (negated(tokens, i))
			{
				continue;
			}
			for (String pattern : patterns)
			{
				final String[] parts = pattern.split(" ");
				if ((i + parts.length) > tokens.size())
				{
					continue;
				}
				boolean all = true;
				for (int k = 0; k < parts.length; k++)
				{
					final String part = parts[k];
					final String word = tokens.get(i + k).word();
					if (part.endsWith("*") ? !word.startsWith(part.substring(0, part.length() - 1)) : !word.equals(part))
					{
						all = false;
						break;
					}
				}
				if (all)
				{
					return i + parts.length - 1;
				}
			}
		}
		return -1;
	}

	private static boolean negated(List<Token> tokens, int i)
	{
		if (i == 0)
		{
			return false;
		}
		final String before = tokens.get(i - 1).word();
		return NEGATION.contains(before) || (before.equals("t") && (i > 1) && tokens.get(i - 2).word().equals("don"));
	}

	// ---------------------------------------------------------------- names

	/** A word of the line names the NPC: the same consonants as a word of its name ("Гремлин" = Gremlin), see {@link AiVoice#names}. */
	static boolean names(String text, String npcName)
	{
		if ((text == null) || (npcName == null))
		{
			return false;
		}
		final List<String> said = AiVoice.words(text);
		for (String part : AiVoice.words(npcName))
		{
			if (NAME_STOP.contains(part.toLowerCase(Locale.ROOT)))
			{
				continue;
			}
			for (String word : said)
			{
				if (AiVoice.names(word, part))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** The first of the names the line names: the same name (any case), else by consonants; -1 - none. */
	static int named(List<String> names, String text)
	{
		if (text == null)
		{
			return -1;
		}
		for (int i = 0; i < names.size(); i++)
		{
			if (text.trim().equalsIgnoreCase(names.get(i)))
			{
				return i;
			}
		}
		for (int i = 0; i < names.size(); i++)
		{
			if (names(text, names.get(i)))
			{
				return i;
			}
		}
		return -1;
	}

	// ---------------------------------------------------------------- rules

	/**
	 * The watch of one puppet by its order and the distance to the owner: standing or guarding - let go beyond {@value #STAY_LEASH};
	 * hitting (one or all around) - back to following beyond it; following - a teleport to the owner beyond {@value #LEASH} ({@value #IMMOBILE_LEASH} for one that cannot walk).
	 */
	static Watch watch(Order order, double distance, boolean immobile)
	{
		if ((order == Order.STAY) || (order == Order.GUARD))
		{
			return (distance > STAY_LEASH) ? Watch.RELEASE : Watch.THINK;
		}
		if ((order == Order.ATTACK) || (order == Order.ALL))
		{
			return (distance > STAY_LEASH) ? Watch.FOLLOW_AGAIN : Watch.THINK;
		}
		return ((distance > LEASH) || (immobile && (distance > IMMOBILE_LEASH))) ? Watch.TELEPORT : Watch.THINK;
	}

	/**
	 * Why the owner's target is not hit, or {@code null}.
	 * @param none no target (or not a creature)
	 * @param self the puppet itself
	 * @param playable a player, a bot, a summon
	 * @param dead already dead
	 * @param ownSide the owner's summon or another puppet of his
	 */
	static String attackRefusal(boolean none, boolean self, boolean playable, boolean dead, boolean ownSide)
	{
		if (none)
		{
			return SAY_NO_TARGET;
		}
		if (self)
		{
			return SAY_NOT_SELF;
		}
		if (playable)
		{
			return SAY_NO_PLAYERS;
		}
		if (dead)
		{
			return SAY_TARGET_DEAD;
		}
		return ownSide ? SAY_OWN_SIDE : null;
	}

	/** Where a creature (one that hit a puppet, or its foe) stands to the puppet's owner: see {@link #side}. */
	enum Side
	{
		/** The owner, his companion on service, a member of his party, the summon of one of them, another puppet of his: never hit. */
		OWN,
		/** A live player (not a bot of the module) or his summon: never hit. */
		LIVE,
		/** Anybody else - a monster, an NPC, a bot not of the owner's side, its summon: its hit is answered. */
		STRANGER
	}

	/**
	 * The facts of a creature for {@link #side}; for a summon - the facts of its master (the "person").
	 * @param playable a player or a summon (a pet, a servitor)
	 * @param person the player's name, the master's name of a summon; {@code null} - not a playable, or a summon without a master
	 * @param bot the person is a bot of the module
	 * @param servesOwner the bot is a companion on service and this is its owner; {@code null} - not on service (or not a bot)
	 * @param inParty the person is a member of the party of the puppet's owner
	 * @param puppetOwner not a playable: the owner of the puppet it is; {@code null} - not a puppet
	 */
	record Striker(boolean playable, String person, boolean bot, String servesOwner, boolean inParty, String puppetOwner)
	{
	}

	/**
	 * Whom a puppet of {@code owner} never hits: the owner's side (him, his companions on service, the members of his party, the summons
	 * of them all, his other puppets) and any live player with his summon; anybody else is a stranger whose hit is answered. A summon
	 * without a master is not known to be a bot's - it is spared as a live player's.
	 */
	static Side side(String owner, Striker s)
	{
		if (!s.playable())
		{
			return (s.puppetOwner() != null) && s.puppetOwner().equalsIgnoreCase(owner) ? Side.OWN : Side.STRANGER;
		}
		final String person = s.person();
		if ((person != null) && (person.equalsIgnoreCase(owner) || s.inParty() || (s.bot() && (s.servesOwner() != null) && s.servesOwner().equalsIgnoreCase(owner))))
		{
			return Side.OWN;
		}
		return ((person != null) && s.bot()) ? Side.STRANGER : Side.LIVE;
	}

	/**
	 * The limit of an owner.
	 * @param have his puppets now
	 * @param raidsHave the raid bosses among them
	 * @param raid the new one is a raid boss
	 * @return {@code null} - may take, else the reason
	 */
	static String limit(int have, int raidsHave, boolean raid)
	{
		return limit(have, raidsHave, raid, 0, false);
	}

	/**
	 * The limit of an owner with the epic doubles: one epic within the common {@value #MAX_PER_OWNER}.
	 * @param epicsHave the epic doubles among his puppets
	 * @param epic the new one is an epic double
	 */
	static String limit(int have, int raidsHave, boolean raid, int epicsHave, boolean epic)
	{
		if (have >= MAX_PER_OWNER)
		{
			return WHY_TOO_MANY;
		}
		if (epic && (epicsHave >= MAX_EPICS))
		{
			return WHY_EPIC_TAKEN;
		}
		return raid && (raidsHave >= MAX_RAIDS) ? WHY_RAID_TAKEN : null;
	}

	// ---------------------------------------------------------------- ready lines

	static List<String> serveLines(Kind kind)
	{
		return switch (kind)
		{
			case GUARD -> SERVE_GUARD;
			case MERCHANT -> SERVE_MERCHANT;
			case RAID -> SERVE_RAID;
			case EPIC -> SERVE_EPIC;
			default -> SERVE_MOB;
		};
	}

	static List<String> byeLines(Kind kind)
	{
		return switch (kind)
		{
			case GUARD -> BYE_GUARD;
			case MERCHANT -> BYE_MERCHANT;
			case RAID -> BYE_RAID;
			case EPIC -> BYE_EPIC;
			default -> BYE_MOB;
		};
	}

	/** The line when the model is silent. */
	static List<String> idleLines(Kind kind)
	{
		return switch (kind)
		{
			case GUARD -> IDLE_GUARD;
			case MERCHANT -> IDLE_MERCHANT;
			case RAID -> IDLE_RAID;
			case EPIC -> IDLE_EPIC;
			default -> IDLE_MOB;
		};
	}

	/** The epic's refusal when its temper has no lines of its own. */
	static List<String> epicRefusals()
	{
		return REFUSE_EPIC;
	}

	/** The epic's consent when its temper has no lines of its own. */
	static List<String> epicAcks()
	{
		return ACK_EPIC;
	}

	/** A line of the list by a roll (any int). */
	static String pick(List<String> lines, int roll)
	{
		return lines.get(Math.floorMod(roll, lines.size()));
	}

	/** What a puppet says when it takes an order. */
	static String ack(Command command)
	{
		return switch (command)
		{
			case FOLLOW -> "Иду за тобой.";
			case STAY -> "Стою здесь.";
			case ATTACK -> "Нападаю!";
			case COME -> "Иду к тебе.";
			case ATTACK_ALL -> "Бью всех вокруг!";
			case ASSIST_ON -> "Буду защищать тебя.";
			case ASSIST_OFF -> "Не вмешиваюсь.";
			case GUARD -> "Охраняю это место.";
			case SKILL -> "Бью умением!";
			case MASS -> "Бью по площади!";
			default -> "";
		};
	}

	/** One line: no line breaks, runs of spaces as one, at most {@value #LINE_MAX} characters (cut at a space when one is near). */
	static String clean(String text)
	{
		final String line = (text == null) ? "" : text.replaceAll("\\s+", " ").trim();
		if (line.length() <= LINE_MAX)
		{
			return line;
		}
		final int space = line.lastIndexOf(' ', LINE_MAX);
		return ((space > (LINE_MAX / 2)) ? line.substring(0, space) : line.substring(0, LINE_MAX)).trim();
	}

	// ---------------------------------------------------------------- status

	/** {@code [{"name","id","owner","order","kind","temper"}]}, order and kind in lower case, temper "" - none. */
	static String statusJson(List<Row> rows)
	{
		final StringBuilder sb = new StringBuilder(32 + (rows.size() * 112)).append('[');
		for (int i = 0; i < rows.size(); i++)
		{
			final Row r = rows.get(i);
			sb.append((i > 0) ? "," : "").append("{\"name\":").append(AiLlm.jsonString(r.name())).append(",\"id\":").append(r.id()).append(",\"owner\":").append(AiLlm.jsonString(r.owner())).append(",\"order\":").append(AiLlm.jsonString(r.order().toLowerCase(Locale.ROOT))).append(",\"kind\":").append(AiLlm.jsonString(r.kind().toLowerCase(Locale.ROOT))).append(",\"temper\":").append(AiLlm.jsonString((r.temper() == null) ? "" : r.temper())).append('}');
		}
		return sb.append(']').toString();
	}
}
