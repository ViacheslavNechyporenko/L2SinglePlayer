/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1011 (owner 01.01.2027: "a player of the party or the clan asks for a buff that is not typical of his profession - let the buffer give
 * it. A mystic asks for Might: the words «дай майт» start the buff deal, the buffer reads his profession and gives Empower, the first of the
 * mage's list"): the buffs a mate asked for by name.
 * Logic (CLAUDE.md 2.3): no Mobius core API - the text, AiBuffs.Slot.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The buffs asked for by name (ADR-1011). {@link #named} reads the slots a line names («дай майт», «кинь вв и хаст», "need acumen"): the
 * players' slang, the transliteration, the English names. {@link #ask} keeps them for the player for {@value #KEEP_MS} ms; AiBuffs.plan puts
 * the slots a mate (the seller's party or clan) asked for first in his set, whatever his profession takes, and renews them like the rest.
 */
final class AiBuffAsk
{
	/** Milliseconds a buff asked for by name stays in the player's set. */
	static final long KEEP_MS = 2 * 60 * 60_000L;
	/** The slots a player may hold at once. */
	static final int MAX = 8;

	private static final Map<AiBuffs.Slot, Pattern> WORDS = new LinkedHashMap<>();
	static
	{
		// The Greater ones first: their words are cut out of the line before the plain Might / Shield are looked for.
		word(AiBuffs.Slot.GREATER_MIGHT, "гм", "gm", "greater might", "грейтер майт", "гр майт");
		word(AiBuffs.Slot.GREATER_SHIELD, "гс", "gs", "greater shield", "грейтер шилд", "гр шилд");
		word(AiBuffs.Slot.BLESSED_BODY, "bless the body", "блесс боди", "блес боди", "bless body", "бтб", "btb", "блесс бади");
		word(AiBuffs.Slot.BLESSED_SOUL, "bless the soul", "блесс соул", "блес соул", "bless soul", "бтс", "bts");
		word(AiBuffs.Slot.MAGIC_BARRIER, "magic barrier", "маг барьер", "мэджик барьер", "барьер", "barrier");
		word(AiBuffs.Slot.MENTAL_SHIELD, "mental shield", "ментал шилд", "ментал", "mental");
		word(AiBuffs.Slot.WILD_MAGIC, "wild magic", "вайлд мэджик", "вайлд", "вилд", "wm", "wild");
		word(AiBuffs.Slot.HOLY_WEAPON, "holy weapon", "холи вепон", "холи", "holy");
		word(AiBuffs.Slot.P_ATK, "майт\\p{L}{0,2}", "might", "majt", "mait", "mayt");
		word(AiBuffs.Slot.SHIELD, "шилд\\p{L}{0,2}", "shield", "shild", "щит\\p{L}{0,2}");
		word(AiBuffs.Slot.HASTE, "хаст\\p{L}{0,2}", "haste", "hast[ue]?");
		word(AiBuffs.Slot.WIND_WALK, "wind walk", "винд волк", "ветер", "ветерок", "ветерка", "вв", "ww", "veter", "veterok");
		word(AiBuffs.Slot.FOCUS, "фокус\\p{L}{0,2}", "focus", "fokus");
		word(AiBuffs.Slot.DEATH_WHISPER, "death whisper", "дес виспер", "дв", "dw", "виспер");
		word(AiBuffs.Slot.GUIDANCE, "гайд\\p{L}{0,3}", "guidance", "gaid", "gayd");
		word(AiBuffs.Slot.VAMPIRIC, "vampiric rage", "вампирик\\p{L}{0,2}", "вамп\\p{L}{0,2}", "vampiric", "vamp");
		word(AiBuffs.Slot.EVASION, "agility", "агил\\p{L}{0,3}", "agil", "уворот\\p{L}{0,2}");
		word(AiBuffs.Slot.ACUMEN, "акумен\\p{L}{0,2}", "акум\\p{L}{0,2}", "acumen", "akumen", "akum");
		word(AiBuffs.Slot.EMPOWER, "эмпавер\\p{L}{0,2}", "эмпа", "эмпу", "эмп", "empower", "empa", "emp");
		word(AiBuffs.Slot.CONCENTRATION, "концентрац\\p{L}{0,3}", "концу", "конц", "concentration", "konc");
		word(AiBuffs.Slot.CLARITY, "кларити", "clarity", "klariti");
		word(AiBuffs.Slot.REGENERATION, "регенерац\\p{L}{0,3}", "реген\\p{L}{0,2}", "regeneration", "regen");
		word(AiBuffs.Slot.BERSERKER, "берс\\p{L}{0,4}", "berserker spirit", "berserk", "bers");
	}
	/** A mate's words of asking («дай», «кинь», «надо», "need") - with a named buff they are a request without the word «баф». */
	private static final Pattern GIVE = Pattern.compile("(?<!\\p{L})(дай|дайте|кинь|кини|кинешь|бафни|накинь|повесь|надо|нужен|нужна|нужно|нужны|хочу|можно|плиз|пж|плз|dai|daj|kin|nado|nuzhen|hochu|need|give|cast|pls|plz|please)(?!\\p{L})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	private record Asked(AiBuffs.Slot slot, long until)
	{
	}

	private static final Map<String, List<Asked>> ASKED = new ConcurrentHashMap<>();

	private AiBuffAsk()
	{
	}

	private static void word(AiBuffs.Slot slot, String... words)
	{
		WORDS.put(slot, Pattern.compile("(?<![\\p{L}\\d])(" + String.join("|", words) + ")(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
	}

	/** The slots the line names, in the order of the table; the words of a Greater buff do not count for the plain one too. */
	static List<AiBuffs.Slot> named(String text)
	{
		final List<AiBuffs.Slot> out = new ArrayList<>();
		String low = text == null ? "" : text.toLowerCase(Locale.ROOT);
		for (Map.Entry<AiBuffs.Slot, Pattern> e : WORDS.entrySet())
		{
			final Matcher m = e.getValue().matcher(low);
			if (m.find())
			{
				out.add(e.getKey());
				low = m.replaceAll(" ");
			}
		}
		return out;
	}

	/** The line asks to give something: a word of asking ({@link #GIVE}). */
	static boolean gives(String text)
	{
		return (text != null) && GIVE.matcher(text.toLowerCase(Locale.ROOT)).find();
	}

	/** The player asked for these slots: kept {@value #KEEP_MS} ms from {@code now}, the newest {@value #MAX}. */
	static void ask(String player, Collection<AiBuffs.Slot> slots, long now)
	{
		if ((player == null) || slots.isEmpty())
		{
			return;
		}
		ASKED.compute(player.toLowerCase(Locale.ROOT), (k, old) ->
		{
			final List<Asked> list = new ArrayList<>();
			for (AiBuffs.Slot slot : slots)
			{
				list.add(new Asked(slot, now + KEEP_MS));
			}
			for (Asked a : old == null ? List.<Asked> of() : old)
			{
				if ((a.until() > now) && !slots.contains(a.slot()))
				{
					list.add(a);
				}
			}
			return List.copyOf(list.subList(0, Math.min(MAX, list.size())));
		});
	}

	/** The slots the player asked for by name that are still kept at {@code now}, the newest first. */
	static List<AiBuffs.Slot> asked(String player, long now)
	{
		final List<Asked> list = player == null ? null : ASKED.get(player.toLowerCase(Locale.ROOT));
		if (list == null)
		{
			return List.of();
		}
		final List<AiBuffs.Slot> out = new ArrayList<>();
		for (Asked a : list)
		{
			if (a.until() > now)
			{
				out.add(a.slot());
			}
		}
		if (out.isEmpty())
		{
			ASKED.remove(player.toLowerCase(Locale.ROOT), list);
		}
		return out;
	}

	/** The player's list is dropped (he left the game; the harness). */
	static void forget(String player)
	{
		if (player != null)
		{
			ASKED.remove(player.toLowerCase(Locale.ROOT));
		}
	}
}
