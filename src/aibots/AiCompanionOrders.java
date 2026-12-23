package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Companions (ADR-0039): the owner's orders answered by code, before the model - the quick order of a power («Призови 5 волков»,
 * «Сотвори мне Sword of Miracles»: {@link AiPowersQuick}), the question «кого именно» when the name fits several creatures and its
 * answer, «бей &lt;имя&gt;» / «бей» to a serving companion; and the mode phrases (powers, cloud). A power runs only through the power step
 * of the service ({@code AiCompanionService.powerStep}: the right, the check again, the "yes" of a dangerous one, the journal, the
 * witnesses). The question lives in memory only. Logic only: getters of Player, the module methods. Only the facade files of the family
 * name this class.
 */
final class AiCompanionOrders
{
	private static final Logger LOGGER = Logger.getLogger(AiCompanionOrders.class.getName());

	/** How long the question «кого именно» waits for the owner's answer, ms. */
	static final long WHICH_WAIT_MS = 60_000L;
	/** {@link #choice}: the line is no answer. */
	static final int NOT_ANSWER = -1;
	/** {@link #choice}: «нет», «никого». */
	static final int NO = -2;
	/** The first word of «бей &lt;имя&gt;». */
	private static final Set<String> ATTACK = Set.of("бей", "атакуй", "атакуи", "bey", "bei", "bej", "atakuy", "atakui", "attack");
	/** «бей его», «бей цель»: the owner's target. */
	private static final Set<String> HIS_TARGET = Set.of("его", "ее", "её", "их", "цель", "цели", "ego", "ee", "ih", "tsel", "cel", "him", "her", "them", "target");
	/** Words before the order: the address. */
	private static final Set<String> ADDRESS = Set.of("эй", "ну", "давай", "ka", "ка", "nu", "davai", "davay", "hey", "claude", "клод");
	/** The longest «бей ...» line that is still an order, words. */
	private static final int ATTACK_WORDS = 5;
	private static final Set<String> NOBODY = Set.of("никого", "никто", "nikogo", "nikto", "nobody", "none", "neither");

	/** The question «кого именно»: who was asked, the power, its count and who, the names shown, when. */
	record Which(String speaker, String verb, int count, String who, List<String> options, long at)
	{
	}

	enum Kind
	{
		/** Not an order of this class: the line goes on. */
		NONE,
		/** «нет» to the question. */
		DECLINED,
		/** A power: the verb, what, the count, who. */
		POWER,
		/** «бей»: {@link Decision#what} is the name, "" - the owner's target. */
		ATTACK
	}

	/** What the owner's line is; {@code mayAsk} - a missing name may ask «кого именно» (not after an answer to it). */
	record Decision(Kind kind, String verb, String what, int count, String who, boolean mayAsk)
	{
		static final Decision NONE = new Decision(Kind.NONE, "", "", AiPowers.NO_COUNT, "", false);
	}

	private static final Map<String, Which> WHICH = new ConcurrentHashMap<>();

	private AiCompanionOrders()
	{
	}

	private static String key(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- the decision (pure but for the question in memory)

	/**
	 * What the owner's line is, on the caller's clock: the code phrases are not orders; a quick order of a power (only with the right of
	 * the line) replaces the question; then the answer to the question (only from the one asked, in {@value #WHICH_WAIT_MS} ms); then
	 * «бей» (only from the one the companion obeys, and only at an NPC: {@code foePlayer} - the named foe or the owner's target is a player,
	 * a live one or a bot - leaves the line to the model, the quick path never starts a fight with a player).
	 */
	static Decision decide(String botName, String speaker, String text, boolean right, boolean obeys, boolean foePlayer, long now)
	{
		if ((botName == null) || (speaker == null) || (text == null))
		{
			return Decision.NONE;
		}
		final String key = key(botName);
		Which which = WHICH.get(key);
		if ((which != null) && ((now - which.at()) > WHICH_WAIT_MS))
		{
			WHICH.remove(key, which);
			which = null;
		}
		if (AiCompanionWords.phrase(text, botName) != null)
		{
			return Decision.NONE; // «бафнись», «свободна», the modes: the code phrases of the facade.
		}
		final AiPowersQuick.Order order = right ? AiPowersQuick.parse(text, botName) : null;
		if (order != null)
		{
			WHICH.remove(key);
			return new Decision(Kind.POWER, order.verb(), order.what(), order.count(), order.who(), true);
		}
		if ((which != null) && which.speaker().equalsIgnoreCase(speaker))
		{
			final int c = choice(which.options(), text);
			if (c == NO)
			{
				WHICH.remove(key, which);
				return new Decision(Kind.DECLINED, which.verb(), "", which.count(), which.who(), false);
			}
			if (c >= 0)
			{
				WHICH.remove(key, which);
				return new Decision(Kind.POWER, which.verb(), which.options().get(c), which.count(), which.who(), false);
			}
		}
		final String foe = obeys ? attackTarget(text, botName) : null;
		if ((foe != null) && !foePlayer)
		{
			WHICH.remove(key);
			return new Decision(Kind.ATTACK, "", foe, AiPowers.NO_COUNT, "", false);
		}
		return Decision.NONE;
	}

	/** The question «кого именно» starts (a new one replaces the old). */
	static void ask(String botName, Which which)
	{
		WHICH.put(key(botName), which);
	}

	/** The question waits for the answer of the one asked and is still in time. */
	static boolean asking(String botName, long now)
	{
		final Which which = botName == null ? null : WHICH.get(key(botName));
		return (which != null) && ((now - which.at()) <= WHICH_WAIT_MS);
	}

	/** AiCompanionService.asking: no banter while the question waits. */
	static boolean asking(AiBot bot, long now)
	{
		return (bot != null) && asking(bot.getName(), now);
	}

	/**
	 * The answer to «кого именно» (pure but for the KB of the names): «нет» / «никого» - {@link #NO}; «первый», «второго», «3» - the index;
	 * a name - exact, or the only option with every word of the answer (the dictionary, by ear: «серого» -> Gray Wolf); else
	 * {@link #NOT_ANSWER}.
	 */
	static int choice(List<String> options, String text)
	{
		if ((options == null) || options.isEmpty() || (text == null))
		{
			return NOT_ANSWER;
		}
		final List<String> words = new ArrayList<>();
		for (String w : AiPowersQuick.words(text))
		{
			words.add(AiPowersQuick.lower(w));
		}
		if (words.isEmpty())
		{
			return NOT_ANSWER;
		}
		// An option pointed to wins over «нет» around it («нет, серого» -> Gray Wolf); «нет» alone declines.
		final int pointed = pointedOption(options, words, text);
		if (pointed >= 0)
		{
			return pointed;
		}
		return AiPowers.isNo(text) || words.stream().anyMatch(NOBODY::contains) ? NO : NOT_ANSWER;
	}

	/** The option an answer points to: an ordinal or 1-3 (a short answer), the name exactly, the only name with every word; else -1. */
	private static int pointedOption(List<String> options, List<String> words, String text)
	{
		if (words.size() <= 3)
		{
			for (String w : words)
			{
				final int n = ordinal(w);
				if ((n >= 0) && (n < options.size()))
				{
					return n;
				}
			}
		}
		final String q = AiKb.norm(text);
		for (int i = 0; i < options.size(); i++)
		{
			if (AiKb.norm(options.get(i)).equals(q))
			{
				return i;
			}
		}
		final List<String> named = new ArrayList<>();
		for (String w : words)
		{
			if (!AiPowers.isNo(w) && !NOBODY.contains(w))
			{
				named.add(w);
			}
		}
		final List<Integer> pointed = named.isEmpty() ? List.of() : AiNpcNames.pointed(options, String.join(" ", named));
		return pointed.size() == 1 ? pointed.get(0) : -1;
	}

	private static int ordinal(String low)
	{
		if (low.startsWith("перв") || low.startsWith("perv") || low.equals("first"))
		{
			return 0;
		}
		if (low.startsWith("втор") || low.startsWith("vtor") || low.equals("second"))
		{
			return 1;
		}
		if (low.startsWith("трет") || low.startsWith("tret") || low.equals("third"))
		{
			return 2;
		}
		return low.matches("[1-9]") ? low.charAt(0) - '1' : -1;
	}

	/** «бей Rugar» -> "Rugar", «бей», «бей его» -> "" (the owner's target); not such an order - {@code null}. */
	static String attackTarget(String text, String botName)
	{
		final List<String> raw = AiPowersQuick.words(text);
		final String bot = botName == null ? "" : AiPowersQuick.lower(botName);
		int at = 0;
		while ((at < raw.size()) && (ADDRESS.contains(AiPowersQuick.lower(raw.get(at))) || AiPowersQuick.lower(raw.get(at)).equals(bot)))
		{
			at++;
		}
		if ((at >= raw.size()) || !ATTACK.contains(AiPowersQuick.lower(raw.get(at))) || ((raw.size() - at) > ATTACK_WORDS))
		{
			return null;
		}
		final List<String> name = new ArrayList<>();
		for (int i = at + 1; i < raw.size(); i++)
		{
			final String low = AiPowersQuick.lower(raw.get(i));
			if (HIS_TARGET.contains(low))
			{
				return "";
			}
			if (!low.equals(bot))
			{
				name.add(raw.get(i));
			}
		}
		return String.join(" ", name);
	}

	/** The question line: «Кого именно: A, B или C?» (and how many fit, when more than shown). */
	static String question(List<String> names, int total)
	{
		final String list = names.size() <= 1 ? String.join("", names) : String.join(", ", names.subList(0, names.size() - 1)) + AiCompanionWords.WHICH_OR + names.get(names.size() - 1);
		return total > names.size() ? String.format(AiCompanionWords.SAY_WHICH_MORE, list, total) : String.format(AiCompanionWords.SAY_WHICH, list);
	}

	/** The names to ask about: the power names an NPC and the name fits several ({@code AiNpcNames}); else {@code null}. */
	static AiNpcNames.Found unclear(String verb, String what)
	{
		final AiPowers.Power p = AiPowers.power(verb);
		if ((p == null) || !p.whatType().equals("npc") || (what == null) || what.isBlank())
		{
			return null;
		}
		final AiNpcNames.Found found = AiNpcNames.find(what);
		return (found.exact() == null) && (found.options().size() > 1) ? found : null;
	}

	// ---------------------------------------------------------------- the run

	/**
	 * AiCompanion.onOrder, right after the answers of the service: the answer to «кого именно», the quick order of a power (the right of the
	 * line as said), «бей». @return {@code true} = handled
	 */
	static boolean heard(AiBot bot, Player me, Player speaker, String text)
	{
		final String owner = speaker.getName();
		if (AiCompanionFit.heard(bot, me, speaker, text))
		{
			return true; // ADR-0090: «стань Spellsinger», «будь хилом», «сама выбери класс» - by code, no model.
		}
		final boolean right = AiCompanion.powersFor(bot, owner, text);
		final boolean obeys = AiCompanion.obeys(bot, owner);
		final String foe = obeys ? attackTarget(text, bot.getName()) : null;
		final Decision d = decide(bot.getName(), owner, text, right, obeys, (foe != null) && foePlayer(bot, speaker, foe), System.currentTimeMillis());
		switch (d.kind())
		{
			case DECLINED:
			{
				AiSocial.whisper(me, speaker, AiCompanionWords.SAY_AS_YOU_SAY);
				return true;
			}
			case POWER:
			{
				if (!right)
				{
					AiPowers.journal(owner, bot.getName(), d.verb() + " «" + d.what() + "»", "REFUSED - no right at the answer");
					AiSocial.whisper(me, speaker, AiCompanionWords.SAY_POWERS_ASLEEP);
					return true;
				}
				power(bot, me, speaker, d);
				return true;
			}
			case ATTACK:
			{
				attack(bot, me, speaker, d.what());
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/** «бей» at a player: the owner's target is a player (the owner, the companion, a live one, a bot), or the name is of a player online or of a bot. */
	static boolean foePlayer(AiBot bot, Player owner, String foe)
	{
		if (foe.isEmpty())
		{
			final WorldObject target = owner.getTarget();
			return (target != null) && target.isPlayer();
		}
		return (bot.findPlayer(foe) != null) || (AiBotManager.getInstance().getBot(foe) != null);
	}

	/** The same check as the model's plan step, then the same power step; a name of several creatures asks «кого именно». */
	private static void power(AiBot bot, Player me, Player owner, Decision d)
	{
		final AiPowers.Checked checked = AiPowers.check(d.verb(), d.what(), d.count(), d.who(), AiCompanion.powerFacts(bot, owner.getName(), d.verb(), d.who()));
		if (!checked.ok())
		{
			final AiNpcNames.Found unclear = d.mayAsk() ? unclear(d.verb(), d.what()) : null;
			if (unclear != null)
			{
				final List<String> names = AiNpcNames.names(unclear.options());
				ask(bot.getName(), new Which(owner.getName(), d.verb(), d.count(), d.who(), names, System.currentTimeMillis()));
				AiSocial.whisper(me, owner, question(names, unclear.total()));
				AiCompanion.dbg(bot, "QUICK power " + d.verb() + " «" + d.what() + "» - asks which of " + names + " (" + unclear.total() + " fit)");
				return;
			}
			AiPowers.journal(owner.getName(), bot.getName(), d.verb() + " «" + d.what() + "»", "REFUSED - " + checked.error());
			AiSocial.whisper(me, owner, String.format(AiCompanionWords.SAY_POWER_CANNOT, checked.error()));
			AiCompanion.dbg(bot, "QUICK power " + d.verb() + " «" + d.what() + "» refused by the check: " + checked.error());
			return;
		}
		final AiPowers.Call call = checked.call();
		final AiGoals.Step step = new AiGoals.Step(AiGoals.Action.POWER, owner.getName(), call.id(), call.count(), AiPowers.pack(call), null);
		AiCompanion.dbg(bot, "QUICK power of " + owner.getName() + " (no model): " + call.shown());
		AiCompanionService.powerStep(bot, step).thenAccept(say ->
		{
			if (say != null)
			{
				AiSocial.whisper(me, owner, spoken(bot, say));
			}
		});
	}

	/** «бей»: the step ATTACK of the plan (the same action the model would give); no name - the owner's target. */
	private static void attack(AiBot bot, Player me, Player owner, String name)
	{
		String foe = name;
		if (foe.isEmpty())
		{
			final WorldObject target = owner.getTarget();
			foe = (target == null) || (target == owner) || (target == me) ? "" : target.getName();
		}
		if ((foe == null) || foe.isBlank() || foe.equalsIgnoreCase(owner.getName()) || foe.equalsIgnoreCase(bot.getName()))
		{
			AiSocial.whisper(me, owner, AiCompanionWords.SAY_NO_FOE);
			return;
		}
		AiCompanion.dbg(bot, "QUICK attack by " + owner.getName() + " (no model): " + foe);
		bot.getGoals().command(List.of(new AiGoals.Step(AiGoals.Action.ATTACK, owner.getName(), 0, 0, foe, outcome -> AiSocial.whisper(me, owner, AiCompanionState.capital(outcome)))));
	}

	// ---------------------------------------------------------------- the mode phrases (moved from AiCompanion by the size limit)

	/** A mode phrase of a live player: the mode set, the answer from his nearest companion, else from {@value AiCompanion#NAME} in hearing range. */
	static void mode(Player sender, AiCompanion.Phrase ph)
	{
		final String by = sender.getName();
		final String line;
		switch (ph)
		{
			case POWERS_ON:
			{
				AiCompanion.setPowers(true, by);
				line = AiCompanionWords.SAY_POWERS_ON;
				break;
			}
			case POWERS_OFF:
			{
				AiCompanion.setPowers(false, by);
				line = AiCompanionWords.SAY_POWERS_OFF;
				break;
			}
			case CLOUD_ON:
			{
				final String block = AiCloud.block();
				if (block != null)
				{
					line = String.format(AiCompanionWords.SAY_CLOUD_BLOCKED, block); // ADR-0037: the cloud cannot answer - the flag is not set.
					LOGGER.info("AiCompanion: the cloud NOT switched on by " + by + ": " + block);
					break;
				}
				AiCompanion.setCloud(true, by);
				line = AiCompanionWords.SAY_CLOUD_ON;
				break;
			}
			default:
			{
				AiCompanion.setCloud(false, by);
				line = AiCompanionWords.SAY_CLOUD_OFF;
				break;
			}
		}
		Player speaker = null;
		double best = Double.MAX_VALUE;
		for (String name : AiCompanion.companionsOf(by))
		{
			final AiBot b = AiBotManager.getInstance().getBot(name);
			final Player p = (b == null) || !b.isSpawned() ? null : b.getPlayer();
			if ((p != null) && (p.calculateDistance3D(sender) < best))
			{
				best = p.calculateDistance3D(sender);
				speaker = p;
			}
		}
		final AiBot claude = AiCompanion.bot();
		final Player her = (claude == null) || !claude.isSpawned() ? null : claude.getPlayer();
		if ((speaker == null) && (her != null) && (her.calculateDistance3D(sender) <= AiCompanion.HEAR_RANGE))
		{
			speaker = her;
		}
		if (speaker != null)
		{
			AiSocial.whisper(speaker, sender, line);
		}
	}

	/**
	 * What keeps the bot from the service now, in its own words, or {@code null}: the same flags the neighbours check before taking a bot
	 * (AiFestival, AiFeud: Olympiad, event, duel, private store, siege duty, raid, festival, Seven Signs dungeon).
	 */
	static String busyWhy(AiBot bot, Player me)
	{
		if (me.isInOlympiadMode())
		{
			return AiCompanionWords.BUSY_OLYMPIAD;
		}
		if (me.isOnEvent() || me.isRegisteredOnEvent())
		{
			return AiCompanionWords.BUSY_EVENT;
		}
		if (me.isInDuel())
		{
			return AiCompanionWords.BUSY_DUEL;
		}
		if (me.isInStoreMode())
		{
			return AiCompanionWords.BUSY_STORE;
		}
		if (AiSiege.busy(bot))
		{
			return AiCompanionWords.BUSY_SIEGE;
		}
		if (AiRaid.busy(bot))
		{
			return AiCompanionWords.BUSY_RAID;
		}
		if (AiFestival.busy(bot))
		{
			return AiCompanionWords.BUSY_FESTIVAL;
		}
		return AiSignsDungeon.busy(bot) ? AiCompanionWords.BUSY_DUNGEON : null;
	}

	/** ADR-0096: the outcome of a power done without the model, for the chat: a wonder he sees himself is not reported by Claude, she just says something. */
	static String spoken(AiBot bot, String say)
	{
		final String ack = AiCompanion.gifted(bot) && !AiHands.bad(say) && !say.contains("?") ? AiTemper.claudeAck(java.util.concurrent.ThreadLocalRandom.current().nextInt()) : "";
		return ack.isEmpty() ? AiCompanionState.capital(say) : ack;
	}
}
