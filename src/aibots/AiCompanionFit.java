/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0090 (owner report and quiz 20.12, round 2): the companion Claude fits every owner - his level (down too) and a class that
 * complements his, or the class he asked for by word. A class or a level down is a rebirth (AiCompanionBody.reborn): the character is
 * made anew, her name, memory and service stay.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Who {@value AiCompanion#NAME} is for her owner. Logic only: getters of Player, the career map of her persona, the module methods.
 * <ul>
 * <li>a new owner - the class that complements his role ({@link #auto}) or the one he chose before ({@link #chosen}), his level;</li>
 * <li>the same owner - the level only up, the class only by his word ({@link #heard}: «стань Spellsinger», «будь хилом», «сама выбери»);</li>
 * <li>another class, or a level above a new owner's - a rebirth.</li>
 * </ul>
 * The words are read by code from the owner's own line; a line without both a verb and a class is not an order (it goes on to the model).
 */
final class AiCompanionFit
{
	/** The career key: the owner she is fitted to now (lower case). */
	static final String FIT_KEY = "companion.fit";
	/** The career key prefix: + the owner's name (lower case) - the 2nd profession he chose by word. */
	static final String CLASS_KEY = "companion.class.";

	/** {@link #wordClass}: no order in the line. */
	static final int NO_WORD = -1;
	/** {@link #wordClass}: «сама выбери» - the choice by word is forgotten. */
	static final int AUTO_WORD = -2;

	static final String SAY_REBORN = "Перерождаюсь под тебя: буду %s твоего уровня. Миг — и я снова рядом.";
	static final String SAY_ALREADY = "Я и так %s.";
	static final String SAY_NOT_NOW = "Сейчас не могу переродиться: %s. Сделаю это сама, как только смогу.";
	static final String SAY_AUTO = "Хорошо, выберу сама — под тебя.";

	/** The verbs of the order (the normalized line holds one of them as the start of a word). */
	private static final List<String> VERBS = List.of("стань", "будь", "перерод", "перерожд", "смени класс", "поменяй класс", "become", "switch to");
	private static final List<String> AUTO_WORDS = List.of("сама выбери", "выбери сама", "сама реши", "реши сама", "как хочешь", "на свой вкус", "кем хочешь");

	/** Names of two words and the players' short names: the phrase in the line -> the 2nd profession (the longer phrases first). */
	private static final Map<String, Integer> PHRASES = new LinkedHashMap<>();
	/** One word: the start of the word -> the 2nd profession (a role - the elven class of it). */
	private static final Map<String, Integer> STEMS = new LinkedHashMap<>();
	static
	{
		PHRASES.put("дарк авенджер", 6);
		PHRASES.put("трежер хантер", 8);
		PHRASES.put("темпл найт", 20);
		PHRASES.put("рыцарь храма", 20);
		PHRASES.put("плейнс волкер", 23);
		PHRASES.put("сильвер рейнджер", 24);
		PHRASES.put("элементал саммонер", 28);
		PHRASES.put("элвен элдер", 30);
		PHRASES.put("шиллен найт", 33);
		PHRASES.put("абисс волкер", 36);
		PHRASES.put("фантом рейнджер", 37);
		PHRASES.put("фантом саммонер", 41);
		PHRASES.put("шиллен элдер", 43);
		PHRASES.put("баунти хантер", 55);
		STEMS.put("гладиатор", 2);
		STEMS.put("варлорд", 3);
		STEMS.put("паладин", 5);
		STEMS.put("авенджер", 6);
		STEMS.put("хавкай", 9);
		STEMS.put("хоукай", 9);
		STEMS.put("сорк", 12);
		STEMS.put("сорсерер", 12);
		STEMS.put("некромант", 13);
		STEMS.put("варлок", 14);
		STEMS.put("бишоп", 16);
		STEMS.put("епископ", 16);
		STEMS.put("профет", 17);
		STEMS.put("пророк", 17);
		STEMS.put("свордсингер", 21);
		STEMS.put("спеллсингер", 27);
		STEMS.put("блейдденсер", 34);
		STEMS.put("спеллхаулер", 40);
		STEMS.put("дестроер", 46);
		STEMS.put("дестр", 46);
		STEMS.put("тиран", 48);
		STEMS.put("оверлорд", 51);
		STEMS.put("варкраер", 52);
		STEMS.put("спойлер", 55);
		STEMS.put("варсмит", 57);
		STEMS.put("кузнец", 57);
		// The roles: her elven class of the role.
		STEMS.put("танк", 20);
		STEMS.put("хил", 30);
		STEMS.put("лекар", 30);
		STEMS.put("целител", 30);
		STEMS.put("бафер", 21);
		STEMS.put("баффер", 21);
		STEMS.put("маг", 27);
		STEMS.put("нюкер", 27);
		STEMS.put("лучни", 24);
		STEMS.put("кинжал", 23);
		STEMS.put("даггер", 23);
		STEMS.put("саммонер", 28);
		STEMS.put("призывател", 28);
	}

	private AiCompanionFit()
	{
	}

	// ---------------------------------------------------------------- the rules (pure)

	/**
	 * The elven 2nd profession that complements the owner's role: a caster, an archer, a dagger or a summoner gets a tank (Temple Knight),
	 * a melee fighter and a dwarf - a healer (Elven Elder), a tank - a nuker (Spellsinger), a healer or a buffer - an archer (Silver
	 * Ranger).
	 */
	static int auto(AiCareer.Role ownerRole)
	{
		if (ownerRole == null)
		{
			return 20;
		}
		return switch (ownerRole)
		{
			case MELEE, SPOILER, CRAFTER -> 30;
			case TANK -> 27;
			case HEALER, BUFFER -> 24;
			default -> 20;
		};
	}

	/** The owner {@code owner} is not the one she is fitted to. */
	static boolean newOwner(String fit, String owner)
	{
		return (owner != null) && ((fit == null) || !fit.equalsIgnoreCase(owner));
	}

	/**
	 * The 2nd profession she should have: the owner's choice by word; else for a new owner the complement of his role; else what she is.
	 * @param chosen the choice by word of this owner, negative - none
	 * @param auto {@link #auto} of this owner
	 * @param now her calling now
	 */
	static int want(String fit, String owner, int chosen, int auto, int now)
	{
		return chosen >= 0 ? chosen : newOwner(fit, owner) ? auto : now;
	}

	/** A rebirth is due: another class, or a new owner below her level (the same owner - her level never goes down). */
	static boolean rebornDue(String fit, String owner, int want, int now, int myLevel, int ownerLevel)
	{
		return (want != now) || (newOwner(fit, owner) && (myLevel > ownerLevel));
	}

	/**
	 * The owner's order in the line: a 2nd profession of {@code AiCareer.ROSTER}, {@link #AUTO_WORD}, or {@link #NO_WORD}. An order is a
	 * verb («стань», «будь», «переродись», «смени класс», become) and a class or a role after it; «будь осторожна», «стань рядом» are not.
	 * @param line the normalized line ({@code AiCompanion.normalize}: lower case, no signs, without her name)
	 */
	static int wordClass(String line)
	{
		if ((line == null) || line.isBlank())
		{
			return NO_WORD;
		}
		final String text = " " + line.trim() + " ";
		int from = -1;
		for (String v : VERBS)
		{
			final int at = text.indexOf(" " + v);
			if ((at >= 0) && ((from < 0) || (at < from)))
			{
				from = at + 1 + v.length();
			}
		}
		if ((from < 0) && !text.contains(" класс"))
		{
			return NO_WORD;
		}
		for (String a : AUTO_WORDS)
		{
			if (text.contains(a))
			{
				return AUTO_WORD;
			}
		}
		if (from < 0)
		{
			return NO_WORD;
		}
		final String rest = text.substring(from);
		for (Map.Entry<String, Integer> e : PHRASES.entrySet())
		{
			if (rest.contains(e.getKey()))
			{
				return e.getValue();
			}
		}
		final String[] words = rest.trim().split("\\s+");
		for (String w : words)
		{
			for (Map.Entry<String, Integer> e : STEMS.entrySet())
			{
				if (w.startsWith(e.getKey()))
				{
					return e.getValue();
				}
			}
		}
		// English: the name of the profession as the core calls it, one or two words ("silver ranger"), three letters or more.
		for (int i = 0; i < words.length; i++)
		{
			if (!words[i].matches("[a-z]{3,}"))
			{
				continue;
			}
			final int two = (i + 1) < words.length ? AiCareer.rosterClass(words[i] + words[i + 1]) : -1;
			final int one = two >= 0 ? two : AiCareer.rosterClass(words[i]);
			if (one >= 0)
			{
				return one;
			}
		}
		return NO_WORD;
	}

	/** "SILVER_RANGER" -> "Silver Ranger". */
	static String className(int classId)
	{
		final StringBuilder sb = new StringBuilder();
		for (String part : AiCareer.rosterName(classId).toLowerCase(Locale.ROOT).split("_"))
		{
			if (!part.isEmpty())
			{
				sb.append(sb.length() == 0 ? "" : " ").append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
			}
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- the career map of her persona

	/** The 2nd profession {@code owner} chose by word, -1 - none. */
	static int chosen(AiPersona p, String owner)
	{
		try
		{
			final String raw = (p == null) || (owner == null) ? "" : p.career(CLASS_KEY + owner.toLowerCase(Locale.ROOT), "");
			return raw.isBlank() ? -1 : Integer.parseInt(raw.trim());
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}

	/** AiCompanionBody.rebirth, before the old character goes: the owner she is fitted to is written, the kit of this character forgotten. */
	static void leaving(AiBot old, String owner)
	{
		mark(old, owner);
		AiCompanionKit.forget(old);
	}

	/** AiCompanionBody.rebirth, the new character is in the world: its first round (the owner's level, the professions, the kit) at once. */
	static void born(AiBot now)
	{
		AiCompanionService.roundNow(now);
	}

	/** She is fitted to {@code owner} from now on (written with her memory). */
	static void mark(AiBot bot, String owner)
	{
		if ((bot != null) && (owner != null))
		{
			bot.getPersona().setCareer(FIT_KEY, owner.toLowerCase(Locale.ROOT));
			bot.getPersona().save();
		}
	}

	// ---------------------------------------------------------------- the round of the service and the owner's word

	/**
	 * AiCompanionService.tick, every round with the owner in the game, before the level and the kit: the class and the level for this
	 * owner. @return {@code true} = a rebirth has begun (this character does nothing more)
	 */
	static boolean round(AiBot bot, Player me, Player boss)
	{
		if (!AiCompanion.gifted(bot) || (me == null) || (boss == null))
		{
			return false;
		}
		final AiPersona p = bot.getPersona();
		final String owner = boss.getName();
		final String fit = p.career(FIT_KEY, "");
		final int now = bot.getCareer().targetClass();
		final int want = want(fit, owner, chosen(p, owner), auto(AiCareer.roleOfClass(boss.getPlayerClass().getId())), now);
		if (!rebornDue(fit, owner, want, now, me.getLevel(), boss.getLevel()))
		{
			if (newOwner(fit, owner))
			{
				mark(bot, owner);
			}
			return false;
		}
		if (AiCompanionBody.reborn(bot, want, owner, "for the owner " + owner + " Lv " + boss.getLevel() + " " + boss.getPlayerClass()) != null)
		{
			return false; // A fight, dead, a clan she leads: the next round tries again.
		}
		AiSocial.whisper(me, boss, String.format(SAY_REBORN, className(want)));
		AiCompanion.dbg(bot, "FIT: reborn for " + owner + " (Lv " + boss.getLevel() + " " + boss.getPlayerClass() + "): Lv " + me.getLevel() + " " + me.getPlayerClass() + " -> " + AiCareer.rosterName(want) + (chosen(p, owner) >= 0 ? " (his word)" : " (the complement of his role)"));
		return true;
	}

	/** AiCompanionOrders.heard, first: the owner's «стань …» / «будь …» / «сама выбери». @return {@code true} = it was the order (answered) */
	static boolean heard(AiBot bot, Player me, Player speaker, String text)
	{
		if (!AiCompanion.gifted(bot) || (me == null) || (speaker == null) || !speaker.getName().equalsIgnoreCase(AiCompanion.owner(bot)))
		{
			return false;
		}
		final int word = wordClass(AiCompanion.normalize(text, bot.getName()));
		if (word == NO_WORD)
		{
			return false;
		}
		final AiPersona p = bot.getPersona();
		final String key = CLASS_KEY + speaker.getName().toLowerCase(Locale.ROOT);
		if (word == AUTO_WORD)
		{
			p.setCareer(key, "");
			p.setCareer(FIT_KEY, ""); // The next round fits her to him anew: the complement of his role.
			p.save();
			AiSocial.whisper(me, speaker, SAY_AUTO);
			AiCompanion.dbg(bot, "FIT: the choice by word of " + speaker.getName() + " forgotten");
			return true;
		}
		if (word == bot.getCareer().targetClass())
		{
			p.setCareer(key, String.valueOf(word));
			p.save();
			AiSocial.whisper(me, speaker, String.format(SAY_ALREADY, className(word)));
			return true;
		}
		p.setCareer(key, String.valueOf(word)); // Before the rebirth: the choice is written with her memory; refused now - the round does it later.
		p.save();
		final String why = AiCompanionBody.reborn(bot, word, speaker.getName(), "by the word of " + speaker.getName() + ": " + text);
		if (why != null)
		{
			AiSocial.whisper(me, speaker, String.format(SAY_NOT_NOW, why));
			return true;
		}
		AiSocial.whisper(me, speaker, String.format(SAY_REBORN, className(word)));
		AiCompanion.dbg(bot, "FIT: reborn by the word of " + speaker.getName() + " -> " + AiCareer.rosterName(word) + " («" + text + "»)");
		return true;
	}
}
