/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs, the acts (ADR-0038, sections 3 and 5): the closed list of what a puppet can do, the answer of the model (a line and an
 * act), its parse, the refusal of an epic double, the pure rules of help and of the choice of a target, the prompt of the local model.
 * Logic only: no core calls (the bodies are AiPuppetChat and AiPuppetBrain; they gather the facts and carry the act out).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The model picks one act of {@link Act} for a free line of the owner; the act is carried out by the same code as a command by word
 * (AiPuppetChat), with every check of the sides. An epic double refuses a third of the orders (the roll is the code's, before the model is
 * asked); "go home" and "nothing" are never refused. tools\puppet_test checks everything here without a world.
 */
final class AiPuppetActs
{
	/** A refusal of an epic double: one roll of this many (any int, taken by its remainder). */
	static final int REFUSE_OF = 3;
	/** The longest name in the {@code target} of the answer, characters. */
	static final int TARGET_MAX = 60;
	/** Names of the creatures around given to the model. */
	static final int AROUND_MAX = 8;

	/** What a puppet can do (the model writes the name in lower case). */
	enum Act
	{
		NONE("только ответить словами, ничего не делать"),
		FOLLOW("идти следом за хозяином"),
		STAY("стоять на месте"),
		COME("подойти к хозяину"),
		HOME("уйти домой: служба окончена"),
		ATTACK("бить цель хозяина; если в target имя существа рядом - бить его"),
		ATTACK_NEAR("бить ближайшего врага"),
		ATTACK_ALL("бить всех врагов вокруг по очереди"),
		ASSIST_ON("самому вступаться за хозяина в бою"),
		ASSIST_OFF("не вмешиваться в бой хозяина"),
		GUARD("охранять это место: стоять и бить врагов, что подойдут"),
		GO_TO("подойти к тому, кто назван в target"),
		EMOTE("сделать жест"),
		TALK_TO("заговорить с другим спутником хозяина, его имя в target"),
		SKILL("ударить умением цель хозяина; если в target имя существа рядом - его"),
		/** A mass strike (ADR-0039): only by the owner's word read by the code - never in the schema, the prompt or the model's answer. */
		MASS("ударить умением по площади всех чужих вокруг", false);

		final String help;
		/** The model may pick it: in the schema, the prompt and {@link #actOf}. */
		final boolean model;

		Act(String help)
		{
			this(help, true);
		}

		Act(String help, boolean model)
		{
			this.help = help;
			this.model = model;
		}

		/** The name in the schema and the prompt. */
		String word()
		{
			return name().toLowerCase(Locale.ROOT);
		}
	}

	/** The answer of the model: the line, the act, the name it is about ("" - none). */
	record Choice(String say, Act act, String target)
	{
	}

	/** The answer of the model: {@code say}, {@code act} (one of {@link Act}), {@code target}. */
	static final String SCHEMA = schema();

	/**
	 * The facts of one creature near a puppet (the body gathers them; a live player and the owner's side are never "monster + stranger").
	 * @param distance from the puppet (guarding - from the spot), game units
	 * @param stranger {@link AiPuppetTalk.Side#STRANGER} to the owner
	 * @param alive not dead, in the world
	 * @param monster a monster or a guard (an Attackable), not a playable
	 * @param hitsOwnSide it fights the owner, his companion, a member of his party, a summon of them, a puppet of his
	 * @param ownerHits the owner fights it himself (his target, he is in its hate list or his AI attacks it)
	 */
	record Near(double distance, boolean stranger, boolean alive, boolean monster, boolean hitsOwnSide, boolean ownerHits)
	{
		boolean foe()
		{
			return stranger && alive && monster;
		}
	}

	private AiPuppetActs()
	{
	}

	private static String schema()
	{
		final StringBuilder acts = new StringBuilder();
		for (Act a : modelActs())
		{
			acts.append((acts.length() > 0) ? "," : "").append('"').append(a.word()).append('"');
		}
		return "{\"type\":\"object\",\"properties\":{\"say\":{\"type\":\"string\",\"maxLength\":" + AiPuppetTalk.LINE_MAX + "},\"act\":{\"type\":\"string\",\"enum\":[" + acts + "]},\"target\":{\"type\":\"string\",\"maxLength\":" + TARGET_MAX + "}},\"required\":[\"say\",\"act\",\"target\"]}";
	}

	// ---------------------------------------------------------------- the answer

	/** The answer of the model; no answer, a strange act - {@link Act#NONE}. */
	static Choice parse(Object json)
	{
		final String say = AiPuppetTalk.clean((json == null) ? "" : AiData.getString(json, "say", ""));
		final String act = (json == null) ? "" : AiData.getString(json, "act", "").trim().toLowerCase(Locale.ROOT);
		final String target = (json == null) ? "" : AiData.getString(json, "target", "").replaceAll("\\s+", " ").trim();
		return new Choice(say, actOf(act), (target.length() > TARGET_MAX) ? target.substring(0, TARGET_MAX).trim() : target);
	}

	/** The acts the model may pick (every act but {@link Act#MASS}), in the order of {@link Act}. */
	static List<Act> modelActs()
	{
		return Arrays.stream(Act.values()).filter(a -> a.model).toList();
	}

	/** The act of the model by its word ("attack_all"), {@link Act#NONE} - unknown or not the model's ("mass"). */
	static Act actOf(String word)
	{
		for (Act a : modelActs())
		{
			if (a.word().equals(word))
			{
				return a;
			}
		}
		return Act.NONE;
	}

	/** The act of a command by word ({@link AiPuppetTalk.Command#SAY} - the words are said, no act). */
	static Act of(AiPuppetTalk.Command command)
	{
		return switch (command)
		{
			case FOLLOW -> Act.FOLLOW;
			case STAY -> Act.STAY;
			case COME -> Act.COME;
			case HOME -> Act.HOME;
			case ATTACK -> Act.ATTACK;
			case ATTACK_ALL -> Act.ATTACK_ALL;
			case ASSIST_ON -> Act.ASSIST_ON;
			case ASSIST_OFF -> Act.ASSIST_OFF;
			case GUARD -> Act.GUARD;
			case SKILL -> Act.SKILL;
			case MASS -> Act.MASS;
			default -> Act.NONE;
		};
	}

	/** An epic double refuses this roll (any int): a third of the rolls; anybody else - never. */
	static boolean refuses(boolean epic, int roll)
	{
		return epic && (Math.floorMod(roll, REFUSE_OF) == 0);
	}

	/** An epic double refuses the act by this roll: a third of the rolls; {@link Act#HOME} and {@link Act#NONE} - never (ADR-0038 8.1). */
	static boolean refuses(boolean epic, Act act, int roll)
	{
		return (act != Act.HOME) && (act != Act.NONE) && refuses(epic, roll);
	}

	/** A line of the temper's list by the roll, else of the ready list of the kind. */
	static String line(List<String> temper, List<String> fallback, int roll)
	{
		final List<String> lines = ((temper == null) || temper.isEmpty()) ? fallback : temper;
		return lines.get(Math.floorMod(roll, lines.size()));
	}

	/** The model said again, word for word, the last line of this puppet in the talk. */
	static boolean repeats(List<String> transcript, String npcName, String say)
	{
		final String own = npcName + ": ";
		for (int i = transcript.size() - 1; i >= 0; i--)
		{
			final String line = transcript.get(i);
			if (line.startsWith(own))
			{
				return line.substring(own.length()).trim().equalsIgnoreCase(say.trim());
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- the rules of help and of the target

	/** The nearest foe (a stranger monster alive) within {@code range}, or -1. */
	static int nearest(List<Near> near, double range)
	{
		int best = -1;
		for (int i = 0; i < near.size(); i++)
		{
			final Near n = near.get(i);
			if (n.foe() && (n.distance() <= range) && ((best < 0) || (n.distance() < near.get(best).distance())))
			{
				best = i;
			}
		}
		return best;
	}

	/**
	 * Whom a helping puppet hits (ADR-0038, quiz 5): the nearest foe within {@code range} that fights the owner's side, else the nearest foe
	 * the owner fights himself; -1 - nobody. A live player, a bot and the owner's side are never foes.
	 */
	static int assist(List<Near> near, double range)
	{
		int best = -1;
		int owners = -1;
		for (int i = 0; i < near.size(); i++)
		{
			final Near n = near.get(i);
			if (!n.foe() || (n.distance() > range))
			{
				continue;
			}
			if (n.hitsOwnSide() && ((best < 0) || (n.distance() < near.get(best).distance())))
			{
				best = i;
			}
			if (n.ownerHits() && ((owners < 0) || (n.distance() < near.get(owners).distance())))
			{
				owners = i;
			}
		}
		return (best >= 0) ? best : owners;
	}

	// ---------------------------------------------------------------- the model

	/**
	 * The system text of the local model for one puppet.
	 * @param temper the block of its temper (AiTemper.block), "" - none
	 * @param refused the code rolled a refusal (an epic double): the act is none, the line says it from above
	 */
	static String system(String name, String title, AiPuppetTalk.Kind kind, int level, String owner, String temper, boolean refused)
	{
		final StringBuilder sb = new StringBuilder(1536);
		sb.append("Ты - ").append(name);
		if ((title != null) && !title.isBlank())
		{
			sb.append(" (").append(title.trim()).append(')');
		}
		sb.append(", ").append(kind.persona).append(' ').append(level).append("-го уровня в мире Lineage 2 (Аден). ");
		sb.append("Тебя оживили слова твоего хозяина ").append(owner).append(": теперь ты понимаешь его речь, служишь ему и отвечаешь ему.\n");
		if ((temper != null) && !temper.isBlank())
		{
			sb.append(temper.trim()).append('\n');
		}
		sb.append("Отвечай коротко (1-2 предложения), от первого лица, по-русски кириллицей, в своём характере и манере своего рода, без эмодзи. ");
		sb.append("Не повторяй свою прошлую реплику дословно. Не выходи из роли, не называй себя ботом, ИИ или NPC, не описывай свои действия в скобках.\n");
		if (refused)
		{
			sb.append("Ты отказался выполнять то, что просит хозяин: скажи это свысока, действие none.\n");
			return sb.toString();
		}
		sb.append("Кроме слов, ты можешь сделать одно действие (поле act); выбирай его, только если хозяин о нём просит, иначе none. ");
		sb.append("Живых игроков и тех, кто на стороне хозяина, ты не бьёшь никогда. Действия:\n");
		for (Act a : modelActs())
		{
			sb.append("- ").append(a.word()).append(": ").append(a.help).append('\n');
		}
		sb.append("Поле target - имя из списка тех, кто рядом, или пусто.");
		return sb.toString();
	}

	/**
	 * The user text: the last lines of the talk (old first), who is around, the owner's line.
	 * @param foes names of the strangers around (at most {@value #AROUND_MAX} are given)
	 * @param friends names of the owner's companions and his other puppets around
	 */
	static String user(List<String> transcript, String owner, String text, List<String> foes, List<String> friends)
	{
		final StringBuilder sb = new StringBuilder(512);
		final int from = Math.max(0, transcript.size() - AiPuppetTalk.TRANSCRIPT);
		if (from < transcript.size())
		{
			sb.append("Недавний разговор (старые сверху):\n");
			for (int i = from; i < transcript.size(); i++)
			{
				sb.append(transcript.get(i)).append('\n');
			}
		}
		if (!foes.isEmpty())
		{
			sb.append("Рядом чужие: ").append(String.join(", ", foes.subList(0, Math.min(AROUND_MAX, foes.size())))).append('\n');
		}
		if (!friends.isEmpty())
		{
			sb.append("Рядом свои: ").append(String.join(", ", friends.subList(0, Math.min(AROUND_MAX, friends.size())))).append('\n');
		}
		sb.append("Сейчас ").append(owner).append(" говорит тебе: ").append(text).append('\n');
		sb.append("Ответь одной репликой в поле say и выбери act.");
		return sb.toString();
	}
}
