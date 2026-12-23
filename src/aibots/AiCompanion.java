package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Companions (09.12, owner quiz; ADR-0036, ADR-0037): the facade - who serves whom, the code phrases (service and modes), the hooks the
 * other files of the module call. The bot {@value #NAME} serves one live player (the owner) or waits on the square of Giran for a call
 * (ADR-0089: no life of an ordinary bot); besides her up to {@value #MAX_OTHERS} ordinary bots may serve ("&lt;nick&gt;, Valar Morghulis").
 * <ul>
 * <li><b>serving</b>: comes when called ({@link AiCompanionCall}), follows / assists the owner, "wait" = stands until a new order; the
 * business of the other bots does not take a companion away;</li>
 * <li><b>free</b>: an ordinary bot - every hook here answers "neutral" and does nothing.</li>
 * </ul>
 * Only {@value #NAME} gets the free level, professions and kit ({@link #gifted}, {@link AiCompanionKit}) and has a home in Giran; a wipe
 * takes her too - born again at level 1, her memory stays. An ordinary companion is released when its owner leaves the game. The state file - {@link AiCompanionState}, the run
 * and the tick - {@link AiCompanionService}, the code phrases and lines - {@link AiCompanionWords}; the other files of the module name
 * only this class. Logic only: getters of Player / Party, the module methods.
 */
public final class AiCompanion
{
	private static final Logger LOGGER = Logger.getLogger(AiCompanion.class.getName());

	static final String NAME = "Claude";
	/** Ordinary companions besides {@value #NAME} (all owners together: the limit of the state file). */
	static final int MAX_OTHERS = 3;

	// ---------------------------------------------------------------- what they say: the lines the files outside the facade use (the rest - AiCompanionWords)

	static final String SAY_SERVING_OTHER = "Я служу %s.";
	static final String SAY_CANNOT_COME = "Не могу прийти: %s.";
	static final String SAY_NO_WAY = "Не могу к тебе подойти: нет дороги.";
	static final String SAY_JUMPS_SPENT = "Не получается подойти, жду здесь.";
	static final String WHY_OLYMPIAD = "ты на Олимпиаде";
	static final String WHY_JAIL = "ты в тюрьме";
	static final String WHY_BOAT = "ты на корабле";
	static final String WHY_OBSERVER = "ты в режиме наблюдателя";
	static final String WHY_INSTANCE = "ты в отдельной зоне";

	// ---------------------------------------------------------------- the rules (numbers of the task)

	/** The general chat is heard this far (the same as {@code AiBotManager.HEAR_RANGE}). */
	static final int HEAR_RANGE = 1500;
	/** Closer than this to the square of Giran (or to the waiting spot) she is there. */
	static final int HOME_NEAR = 300;
	/** The auto buff waits for the owner this close (when she follows him). */
	static final int BUFF_OWNER_NEAR = 1500;
	/** Waiting, she goes to the NPC buffer by herself only this close (an order "бафнись" - within {@link AiCompanionBody#BUFFER_RANGE}). */
	static final int BUFF_WAIT_NEAR = 600;
	static final long BUFF_EVERY_MS = 55 * 60_000L;
	static final long ROUND_MS = 10_000L;
	static final long GREET_AFTER_MS = 10_000L;

	// ---------------------------------------------------------------- the code phrases (normalized: lower case, no signs, no name)

	enum Phrase
	{
		SERVE,
		RELEASE,
		PLAIN_RELEASE,
		BUFF,
		POWERS_ON,
		POWERS_OFF,
		CLOUD_ON,
		CLOUD_OFF,
		/** «позови старшую», «подумай получше»: the strong cloud model for the next line. */
		STRONG_ON,
		/** «хватит старшей». */
		STRONG_OFF
	}

	private AiCompanion()
	{
	}

	// ---------------------------------------------------------------- who serves whom

	static boolean is(String name)
	{
		return NAME.equalsIgnoreCase(name);
	}

	/** The bot serves somebody (its record says so). */
	static boolean serving(AiBot bot)
	{
		final AiCompanionState.Entry e = bot == null ? null : AiCompanionState.entry(bot.getName());
		return (e != null) && e.serving();
	}

	/** By a player's name: only a bot of the module (a live player's character of the name is not a companion). */
	static boolean serving(String name)
	{
		final AiCompanionState.Entry e = AiCompanionState.entry(name);
		return (e != null) && e.serving() && (AiBotManager.getInstance().getBot(name) != null);
	}

	/** {@value #NAME} on service: the only companion with the free level and professions (ADR-0037, 11.2). */
	static boolean gifted(AiBot bot)
	{
		return (bot != null) && is(bot.getName()) && serving(bot);
	}

	/** @return the owner's name of the bot, or {@code null} without one */
	static String owner(AiBot bot)
	{
		return bot == null ? null : owner(bot.getName());
	}

	/** @return the owner's name of the bot of that name, or {@code null} without one */
	static String owner(String botName)
	{
		final AiCompanionState.Entry e = AiCompanionState.entry(botName);
		return (e == null) || (e.owner() == null) || e.owner().isEmpty() ? null : e.owner();
	}

	/** @return the names of the companions serving {@code ownerName} (any case), {@value #NAME} first */
	static List<String> companionsOf(String ownerName)
	{
		final List<String> out = new ArrayList<>();
		for (AiCompanionState.Entry e : AiCompanionState.entries())
		{
			if (e.serving() && (ownerName != null) && ownerName.equalsIgnoreCase(e.owner()))
			{
				out.add(e.name());
			}
		}
		return out;
	}

	static AiBot bot()
	{
		return AiBotManager.getInstance().getBot(NAME);
	}

	/** Harness: the state read again, the run of every companion and the mode of powers forgotten - as after a restart. */
	static void forgetLoaded()
	{
		AiCompanionState.forgetLoaded();
		AiCompanionService.forget();
		AiCompanionState.forgetRelayed();
	}

	/** The waiting flag (and the spot with {@code wait}); the owner and the service stay. */
	static void setWait(AiBot bot, boolean wait, int x, int y, int z)
	{
		if (bot != null)
		{
			AiCompanionState.change(bot.getName(), s -> wait ? new AiCompanionState.Entry(s.name(), s.serving(), s.owner(), true, x, y, z, 0) : new AiCompanionState.Entry(s.name(), s.serving(), s.owner(), false, s.waitX(), s.waitY(), s.waitZ(), 0));
		}
	}

	/** AiGoals.startStep, STAY / SIT: on service "wait" = stand right here (the old waiting spot would lead her back to it). */
	static void waitHere(AiBot bot)
	{
		final Player me = bot == null ? null : bot.getPlayer();
		if ((me != null) && serving(bot))
		{
			setWait(bot, true, me.getX(), me.getY(), me.getZ());
		}
	}

	// ---------------------------------------------------------------- the modes (ADR-0037, sections 4, 6, 7)

	/** The mode of powers: memory only, off after every start of the server. */
	static boolean powers()
	{
		return AiCompanionService.powers();
	}

	static void setPowers(boolean on, String by)
	{
		AiCompanionService.setPowers(on, by);
	}

	/** A listener called at every {@code setPowers(false, ...)}. */
	static void onPowersOff(Runnable listener)
	{
		AiCompanionService.onPowersOff(listener);
	}

	/** Whom the companions' own flag (state file, before 21.12) gave the cloud: read once, while AiModels - the only switch now - has no list. */
	static List<String> cloudBefore()
	{
		return AiCompanionState.cloud() ? AiCompanionState.entries().stream().filter(AiCompanionState.Entry::serving).map(AiCompanionState.Entry::name).toList() : List.of();
	}

	/** The phrases of the cloud: every companion of this player ({@value #NAME}, when he has none) gets the cloud model or the local one. */
	static void setCloud(boolean on, String by)
	{
		final List<String> his = companionsOf(by).isEmpty() ? List.of(NAME) : companionsOf(by);
		his.forEach(name -> AiModels.set(name, on));
		LOGGER.info("AiCompanion: the cloud " + (on ? "ON" : "OFF") + " (" + by + "): " + String.join(", ", his));
	}

	/** The cloud for this line: the bot has the cloud model, it serves (its record) and {@code speaker} is its owner (any case). */
	static boolean cloudFor(String botName, String speaker)
	{
		final AiCompanionState.Entry e = AiCompanionState.entry(botName);
		return (e != null) && AiModels.cloud(botName) && e.serving() && (speaker != null) && speaker.equalsIgnoreCase(e.owner());
	}

	/** The cloud's answer for a talk of {@code botName} came ({@code true}) or not. @return the misses in a row (twice - the strong model is offered) */
	static int cloudAnswered(String botName, boolean answered)
	{
		return AiCompanionService.cloudAnswered(botName, answered);
	}

	/** AiLlm: the quick cloud model did not cope - "позвать старшую?" instead of the line (the line kept 60 s), or {@code null}. */
	static String offerStrong(AiBot bot, String speaker, String text)
	{
		return AiCompanionService.offerStrong(bot, speaker, text);
	}

	/** AiLlm: a talk on the cloud is over; on the strong model a plan keeps it until the plan ends, an answer without one ends it. */
	static void strongTurnOver(AiBot bot, boolean plan)
	{
		AiCompanionService.strongTurnOver(bot, plan);
	}

	/** AiGoals: the plan is over (a plan of the strong model ends the strong model). */
	static void planOver(AiBot bot)
	{
		AiCompanionService.planOver(bot);
	}

	/** AiBanter (ADR-0038): the bot waits for its owner's "да / нет" - a dangerous power or "позвать старшую?"; no banter meanwhile. */
	static boolean asking(AiBot bot)
	{
		return AiCompanionService.asking(bot, System.currentTimeMillis());
	}

	// ---------------------------------------------------------------- powers in the plan (ADR-0037, section 7: three locks)

	/**
	 * The right to powers of this line: the mode of powers on, the bot serves, {@code speaker} is its owner (any case), the owner is a live
	 * player in the game. The grammar, the prompt and the execution ask it each.
	 */
	static boolean powersFor(AiBot bot, String speaker)
	{
		if (!powers() || !serving(bot) || (speaker == null))
		{
			return false;
		}
		final String owner = owner(bot);
		return powersRule(true, true, owner, speaker, (owner != null) && (bot.findPlayer(owner) != null), AiBotManager.getInstance().getBot(speaker) != null);
	}

	/** The rule of {@link #powersFor} (pure). */
	static boolean powersRule(boolean powersOn, boolean serving, String owner, String speaker, boolean ownerOnline, boolean speakerIsBot)
	{
		return powersOn && serving && (owner != null) && (speaker != null) && owner.equalsIgnoreCase(speaker) && ownerOnline && !speakerIsBot;
	}

	/** AiLlm, lock 1 for this line: {@link #powersFor(AiBot, String)}, and the line is not an order a power relayed in the owner's name. */
	static boolean powersFor(AiBot bot, String speaker, String text)
	{
		return powersFor(bot, speaker) && ((bot == null) || !relayed(bot.getName(), text));
	}

	// ---------------------------------------------------------------- orders relayed by a power (ADR-0037: they open no powers; AiCompanionState)

	static final long RELAY_MS = AiCompanionState.RELAY_MS;

	/** The power {@code order}: {@code text} is whispered to {@code botName} in its owner's name now. */
	static void relay(String botName, String text)
	{
		AiCompanionState.relay(botName, text);
	}

	/** {@code text} heard by {@code botName} is an order a power relayed less than {@value #RELAY_MS} ms ago. */
	static boolean relayed(String botName, String text)
	{
		return AiCompanionState.relayed(botName, text);
	}

	// ---------------------------------------------------------------- the temper of a serving bot (ADR-0038: memory only, not Claude)

	/** AiLlm.persona: the temper block of a serving bot (chosen on the first call; {@value #NAME} - her own, ADR-0096), else "". */
	static String temper(AiBot bot)
	{
		return (bot == null) || !serving(bot) ? "" : is(bot.getName()) ? AiTemper.claudeBlock() : AiTemper.block(AiTemper.pick(bot.getName(), owner(bot), "bot"));
	}

	/** The world facts of a power for the check of the plan (the owner = {@code speaker} in the game, or none). */
	static AiPowers.Facts powerFacts(AiBot bot, String speaker, String verb, String target)
	{
		return AiPowersBody.facts(bot, bot == null ? null : bot.findPlayer(speaker), verb, target);
	}

	/** AiGoals.startStep POWER: the right and the check again; a dangerous one asks "yes". @return the outcome ({@code null} value - no report) */
	static java.util.concurrent.CompletableFuture<String> powerStep(AiBot bot, AiGoals.Step step)
	{
		return AiCompanionService.powerStep(bot, step);
	}

	/**
	 * The settings page: releases a serving companion by name without a player's line - the same as the release phrase (the record changed,
	 * an ordinary bot's deleted, back to its own business). @param by who released it (the log) @return {@code false} - no such bot or it
	 * serves nobody
	 */
	static boolean release(String botName, String by)
	{
		final AiBot bot = botName == null ? null : AiBotManager.getInstance().getBot(botName);
		if ((bot == null) || !serving(bot))
		{
			return false;
		}
		AiCompanionService.free(bot);
		LOGGER.info("AiCompanion: " + bot.getName() + " released by " + by);
		dbg(bot, "RELEASED by " + by);
		return true;
	}

	// ---------------------------------------------------------------- ADR-0089: the kit of the service, the square between two services, the wipe

	/** The guard of every path that sells, trades, stores or drops a bot's item: a piece or a supply of her kit ({@link AiCompanionKit}) stays hers. */
	static boolean keeps(Player p, Item item)
	{
		return (item != null) && AiCompanionKit.keeps(p, item.getId(), item.getObjectId());
	}

	/** As {@link #keeps(Player, Item)}, asked by the item id alone (a trade names the item, not the object). */
	static boolean keeps(Player p, int itemId)
	{
		return AiCompanionKit.keeps(p, itemId, 0);
	}

	/** AiSocial.sortBag: the objects of her kit (they stay in the bag); empty for anybody else. */
	static java.util.Set<Integer> kitObjects(Player p)
	{
		return AiCompanionKit.objects(p);
	}

	/** AiCompanionBody.ensure: {@value #NAME} of a world before lived free as an ordinary bot - from now on she waits on the square. */
	static void park()
	{
		if (AiCompanionState.park())
		{
			LOGGER.info("AiCompanion: " + NAME + " lived free - from now on she waits on the square of Giran for a call (ADR-0089).");
		}
	}

	/** AiBotManager.wipe, before her character goes: the kit, the runs and the records forgotten - she waits on the square again. */
	static void onWipe()
	{
		AiCompanionKit.forget(bot());
		AiCompanionService.wiped();
		AiCompanionState.wiped();
	}

	// ---------------------------------------------------------------- the code phrases (AiCompanionWords: the roots and the match)

	/** Lower case, yo -> ye, no signs, without the name {@value #NAME} (Russian "клод" too). */
	static String normalize(String text)
	{
		return AiCompanionWords.normalize(text, null);
	}

	/** As {@link #normalize(String)}, without the word {@code botName} too (a line "Orard, свободен" addressed to Orard). */
	static String normalize(String text, String botName)
	{
		return AiCompanionWords.normalize(text, botName);
	}

	/** @return the code phrase in the line, or {@code null} */
	static Phrase phrase(String text)
	{
		return AiCompanionWords.phrase(text, null);
	}

	/** @return the code phrase in a line that may name {@code botName}, or {@code null} */
	static Phrase phrase(String text, String botName)
	{
		return AiCompanionWords.phrase(text, botName);
	}

	/** The answer to the serve phrase: the other half of the greeting. */
	static String serveAnswer(String text)
	{
		return AiCompanionWords.serveAnswer(text);
	}

	/** The first word of the line that is the nick of a bot in the world ("claude" / "клод" - {@value #NAME}), or {@code null}. */
	private static AiBot named(String text)
	{
		final AiBotManager manager = AiBotManager.getInstance();
		for (String w : text.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+"))
		{
			final AiBot bot = w.isEmpty() ? null : manager.getBot(w.equals("клод") ? NAME : w);
			if ((bot != null) && bot.isSpawned() && (bot.getPlayer() != null))
			{
				return bot;
			}
		}
		return null;
	}

	// ---------------------------------------------------------------- hooks (all neutral when the bot serves nobody)

	/**
	 * AiBotManager chat of live players, before the switch: the serve / release phrases and the modes. A whisper to a bot or its nick in the
	 * line - that bot; else serving - {@value #NAME}, releasing - every companion of the speaker in hearing range.
	 * @return {@code true} = handled
	 */
	static boolean onChat(Player sender, ChatType type, Player whisperTarget, String text)
	{
		if ((sender == null) || (type == null) || (text == null) || AiBotManager.getInstance().isBot(sender))
		{
			return false;
		}
		final AiBot target = type == ChatType.WHISPER ? whisperTarget == null ? null : AiBotManager.getInstance().getBot(whisperTarget.getName()) : named(text);
		final Phrase ph = phrase(text, target == null ? null : target.getName());
		if (ph == null)
		{
			return false;
		}
		switch (ph)
		{
			case POWERS_ON:
			case POWERS_OFF:
			case CLOUD_ON:
			case CLOUD_OFF:
			{
				AiCompanionOrders.mode(sender, ph); // ADR-0039: moved by the size limit.
				return true;
			}
			case SERVE:
			{
				return serve(sender, type, whisperTarget, target != null ? target : type == ChatType.WHISPER ? null : bot(), text);
			}
			case RELEASE:
			case PLAIN_RELEASE:
			{
				return releaseBy(sender, type, whisperTarget, target, ph);
			}
			default:
			{
				return false; // BUFF: an order to a bot, AiBotManager.ask -> onOrder.
			}
		}
	}

	private static boolean serve(Player sender, ChatType type, Player whisperTarget, AiBot bot, String text)
	{
		final Player me = bot == null ? null : bot.getPlayer();
		if ((me == null) || !bot.isSpawned() || !addressed(bot, me, sender, type, whisperTarget))
		{
			return false;
		}
		final String owner = owner(bot);
		final Player ownerOnline = owner == null ? null : bot.findPlayer(owner);
		if (serving(bot) && (ownerOnline != null) && !owner.equalsIgnoreCase(sender.getName()))
		{
			AiSocial.whisper(me, sender, String.format(SAY_SERVING_OTHER, owner));
			return true;
		}
		final String busy = serving(bot) && sender.getName().equalsIgnoreCase(owner) ? null : AiCompanionOrders.busyWhy(bot, me);
		if (busy != null)
		{
			reply(me, sender, type, String.format(AiCompanionWords.SAY_BUSY, busy)); // ADR-0037: a bot busy with its own business is not taken.
			dbg(bot, "not taken by " + sender.getName() + ": " + busy);
			return true;
		}
		if (!AiCompanionService.takeOwner(bot, me, sender.getName()))
		{
			reply(me, sender, type, AiCompanionWords.SAY_TOO_MANY);
			return true;
		}
		reply(me, sender, type, serveAnswer(text));
		final String hello = temperLine(bot, true);
		if (!hello.isEmpty())
		{
			reply(me, sender, type, hello);
		}
		if (!is(bot.getName()) || (me.calculateDistance3D(sender) <= AiCompanionCall.WALK_MAX))
		{
			AiCompanionService.startCall(bot, sender.getName(), 0, 0, 0, false);
		}
		else
		{
			AiCompanionService.homeLater(bot);
			AiSocial.whisper(me, sender, AiCompanionWords.SAY_WAIT_IN_GIRAN);
		}
		dbg(bot, "SERVE from " + sender.getName() + " (" + type + ", " + (int) me.calculateDistance3D(sender) + " away)");
		return true;
	}

	private static boolean releaseBy(Player sender, ChatType type, Player whisperTarget, AiBot named, Phrase ph)
	{
		final AiBotManager manager = AiBotManager.getInstance();
		final List<String> names = releaseTargets(sender.getName(), named == null ? null : named.getName(), ph == Phrase.PLAIN_RELEASE, type == ChatType.WHISPER, n ->
		{
			final AiBot b = manager.getBot(n);
			return (b != null) && b.isSpawned() && (b.getPlayer() != null) && addressed(b, b.getPlayer(), sender, type, whisperTarget);
		}, n ->
		{
			final AiBot b = manager.getBot(n);
			final String o = owner(n);
			return (b != null) && (o != null) && (b.findPlayer(o) != null);
		});
		for (String n : names)
		{
			final AiBot bot = manager.getBot(n);
			release(bot, bot.getPlayer(), sender, type, ph == Phrase.RELEASE ? AiCompanionWords.SAY_RELEASED : AiCompanionWords.SAY_RELEASED_PLAIN);
		}
		return !names.isEmpty();
	}

	/**
	 * Who a release phrase of {@code speaker} frees: the named bot (a whisper names its receiver), when it serves and obeys him; unnamed and
	 * aloud - every serving companion he is heard by that obeys him ({@link #obeysRule}), a plain "свободен" - only his own ones (it may be
	 * meant for anybody around); an unnamed whisper (to a live player) - nobody.
	 * @param heard bot name -> the bot hears the line
	 * @param ownerOnline bot name -> its owner is in the game
	 */
	static List<String> releaseTargets(String speaker, String namedBot, boolean plain, boolean whisper, Predicate<String> heard, Predicate<String> ownerOnline)
	{
		final List<String> out = new ArrayList<>();
		if ((speaker == null) || ((namedBot == null) && whisper))
		{
			return out;
		}
		for (AiCompanionState.Entry e : AiCompanionState.entries())
		{
			if (!e.serving() || ((namedBot != null) && !e.name().equalsIgnoreCase(namedBot)) || !heard.test(e.name()))
			{
				continue;
			}
			final String owner = owner(e.name());
			if ((namedBot == null) && plain ? speaker.equalsIgnoreCase(owner) : obeysRule(owner, (owner != null) && ownerOnline.test(e.name()), speaker, false))
			{
				out.add(e.name());
			}
		}
		return out;
	}

	private static boolean addressed(AiBot bot, Player me, Player sender, ChatType type, Player whisperTarget)
	{
		return switch (type)
		{
			case WHISPER -> (whisperTarget != null) && bot.getName().equalsIgnoreCase(whisperTarget.getName());
			case GENERAL -> me.calculateDistance3D(sender) <= HEAR_RANGE;
			case PARTY -> sender.isInParty() && (me.getParty() == sender.getParty());
			default -> false;
		};
	}

	private static void reply(Player me, Player to, ChatType type, String line)
	{
		if ((type == ChatType.GENERAL) || (type == ChatType.PARTY))
		{
			AiSocial.say(me, type, line);
		}
		else
		{
			AiSocial.whisper(me, to, line);
		}
	}

	private static void release(AiBot bot, Player me, Player by, ChatType type, String line)
	{
		final String bye = temperLine(bot, false); // Before free(): the release forgets the temper.
		AiCompanionService.free(bot);
		reply(me, by, type, line);
		if (!bye.isEmpty())
		{
			reply(me, by, type, bye);
		}
		dbg(bot, "RELEASED by " + by.getName());
	}

	/** ADR-0038: the ready line of the temper of a serving bot other than {@value #NAME} - after its taking or at its release; "" - none. */
	private static String temperLine(AiBot bot, boolean serve)
	{
		final AiTemper.Temper t = (bot == null) || is(bot.getName()) || !serving(bot) ? null : AiTemper.pick(bot.getName(), owner(bot), "bot");
		return (t == null) ? "" : AiTemper.line(serve ? t.serve() : t.bye(), ThreadLocalRandom.current().nextInt());
	}

	/**
	 * AiBotManager.ask, a line already addressed to this bot, before the model: "да" / "нет" to a waiting power, then to the offer of the
	 * strong cloud model (ADR-0037); the owner's orders by code ({@link AiCompanionOrders}, ADR-0039); the owner's words about the strong
	 * model; a plain release, "buff yourself"; a question to the elders (AiWeb). @return {@code true} = handled
	 */
	static boolean onOrder(AiBot bot, Player speaker, String text)
	{
		if (!serving(bot) || (speaker == null))
		{
			return false;
		}
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return false;
		}
		if (AiCompanionService.answer(bot, me, speaker, text))
		{
			return true;
		}
		if (AiCompanionOrders.heard(bot, me, speaker, text))
		{
			return true; // ADR-0039: «кого именно», the quick order of a power, «бей» - by code, no model.
		}
		final Phrase ph = phrase(text, bot.getName());
		if ((((ph == Phrase.STRONG_ON) && !AiHands.can(bot)) || (ph == Phrase.STRONG_OFF)) && speaker.getName().equalsIgnoreCase(owner(bot)))
		{
			AiSocial.whisper(me, speaker, AiCompanionService.strongWords(bot, speaker.getName(), ph == Phrase.STRONG_ON));
			return true;
		}
		if (((ph != Phrase.PLAIN_RELEASE) && (ph != Phrase.BUFF)) || !mine(bot, speaker.getName()))
		{
			return mine(bot, speaker.getName()) && AiWeb.elders(bot, speaker, text); // ADR-0037: a question to the elders - answered there.
		}
		if (ph == Phrase.PLAIN_RELEASE)
		{
			release(bot, me, speaker, ChatType.WHISPER, AiCompanionWords.SAY_RELEASED_PLAIN);
			return true;
		}
		if (AiCompanionBody.buffer(me) == null)
		{
			AiSocial.whisper(me, speaker, AiCompanionWords.SAY_NO_BUFFER);
			return true;
		}
		AiCompanionService.startBuff(bot, true);
		return true;
	}

	/** The owner, or anybody while there is no owner online. */
	private static boolean mine(AiBot bot, String speaker)
	{
		final String owner = owner(bot);
		return obeysRule(owner, (owner != null) && (bot.findPlayer(owner) != null), speaker, false);
	}

	/** The rule of {@link #mine} and {@link #obeys}: a live player (not a bot) - the owner, or anybody while no owner is online. */
	static boolean obeysRule(String owner, boolean ownerOnline, String speaker, boolean speakerIsBot)
	{
		return (speaker != null) && !speakerIsBot && ((owner == null) || owner.equalsIgnoreCase(speaker) || !ownerOnline);
	}

	/** Orders and plans: on service only the owner's (anybody's live while there is no owner online). */
	static boolean obeys(AiBot bot, String speaker)
	{
		final String owner = owner(bot);
		return !serving(bot) || obeysRule(owner, (owner != null) && (bot.findPlayer(owner) != null), speaker, (speaker != null) && (AiBotManager.getInstance().getBot(speaker) != null));
	}

	/** What "back to own business" means on service: with the owner (online, not told to wait) - ASSIST, else STAY. */
	static AiGoals.Mode restMode(AiBot bot)
	{
		final AiCompanionState.Entry s = bot == null ? null : AiCompanionState.entry(bot.getName());
		final String owner = owner(bot);
		return (s != null) && (owner != null) && !s.waiting() && (bot.findPlayer(owner) != null) ? AiGoals.Mode.ASSIST : AiGoals.Mode.STAY;
	}

	/** AiBot.tick after the fight / flight blocks, on service only. @return {@code true} = this tick was the companion's, no {@code _goals.tick()} */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me != null) && serving(bot) && AiCompanionCall.runsAgain(System.currentTimeMillis() - AiCompanionService.run(bot).follow.lookedAt(), me.isInCombat()))
		{
			bot.pace(true); // Owner 10.12: she walks only while following a walking owner.
		}
		return AiCompanionService.tick(bot, me);
	}

	/**
	 * AiGoals.leaderTick after the leader is looked up (may be null): the service first (gone, far away - home, a call); then, following
	 * the owner, her place of the fan behind him ({@link #follow}). @return {@code true} = handled here
	 */
	static boolean leaderTick(AiBot bot, Player me, Player leader)
	{
		return AiCompanionService.leaderTick(bot, me, leader) || ((leader != null) && (me != null) && serving(bot) && leader.getName().equalsIgnoreCase(owner(bot)) && follow(bot, me, leader));
	}

	/**
	 * Owner 10.12 (quiz: "a train on one line, the textures inside each other"): one look of the follow of the owner. A threat of ASSIST,
	 * a cast, the rest, the autoplay - the usual way of AiGoals ({@code false}: it fights, sits, pulls). Else her place of the fan
	 * ({@link AiCompanionCall#slotOffset}, by her number among his companions), a new point only by {@link AiCompanionCall#repoint} - one
	 * move order per new point, not every tick; she runs or walks like him ({@link AiCompanionCall#runs}). Not walked to straight from him
	 * (a wall, a ledge) - his own spot, stopping that far from him. On the way - {@code true} (AiGoals neither drops the walk nor sends her
	 * to him himself); at her point - {@code false} (AiGoals: the rest, the pull, she stands).
	 */
	private static boolean follow(AiBot bot, Player me, Player boss)
	{
		final AiCompanionCall.Follow f = AiCompanionService.run(bot).follow;
		f.looked(System.currentTimeMillis());
		final boolean fight = me.isInCombat() || boss.isInCombat(); // Between monsters the fan stays; only the pace is the run.
		if (me.isDead() || me.isSitting() || me.isCastingNow() || me.isAutoPlaying() || ((bot.getGoals().getMode() == AiGoals.Mode.ASSIST) && (bot.findThreat(boss) != null)))
		{
			bot.pace(true);
			return false;
		}
		final int ox = boss.getX();
		final int oy = boss.getY();
		final int oz = boss.getZ();
		int[] p = f.point();
		final int[] shift = f.shift(ox, oy);
		final double toPoint = p == null ? Double.MAX_VALUE : Math.hypot(me.getX() - p[0], me.getY() - p[1]);
		final boolean fresh = AiCompanionCall.repoint(p != null, toPoint, p == null ? AiCompanionCall.OFF_POINT : Math.max(AiCompanionCall.OFF_POINT, p[3]), p == null ? 0 : Math.hypot(shift[0], shift[1]), me.isMoving());
		if (fresh)
		{
			final List<String> fan = companionsOf(boss.getName());
			final int index = AiCompanionCall.slotIndex(fan, bot.getName());
			final int heading = AiCompanionCall.followHeading(boss.getHeading(), boss.isMoving(), shift[0], shift[1]);
			final int[] d = AiCompanionCall.slotOffset(index, fan.size(), heading);
			final int z = AiMove.groundZ(ox + d[0], oy + d[1], oz);
			final boolean direct = (Math.abs(z - oz) <= AiCompanionCall.NEAR_DZ) && "direct".equals(AiMove.reach(ox, oy, oz, ox + d[0], oy + d[1], z, boss.getInstanceId()));
			p = direct ? new int[] { ox + d[0], oy + d[1], z, AiCompanionCall.AT_POINT } : new int[] { ox, oy, oz, AiCompanionCall.place(index, fan.size())[1] };
			f.set(p, ox, oy);
			dbg(bot, "follow " + boss.getName() + ": place " + (index + 1) + "/" + fan.size() + (direct ? " at " + p[0] + "," + p[1] : " - not straight from him, his own spot") + ", " + (boss.isRunning() ? "runs" : "walks") + ", " + (int) Math.hypot(me.getX() - p[0], me.getY() - p[1]) + " away");
		}
		bot.pace(AiCompanionCall.runs(boss.isRunning(), fight, Math.hypot(me.getX() - p[0], me.getY() - p[1])));
		if (!fresh)
		{
			return me.isMoving(); // On the way: nothing new. At her point: the usual way.
		}
		final AiMove.Result r = bot.go(p[0], p[1], p[2], p[3], "идёт за игроком " + boss.getName()); // The words of AiGoals: one owner of the walk for AiIntent.
		if (r == AiMove.Result.BLOCKED)
		{
			f.set(null, ox, oy);
			return false; // AiGoals: to him himself, as before.
		}
		return r == AiMove.Result.MOVING;
	}

	/** The COME step, before {@code COME_MAX}. @return {@code true} = the step is over (the tick leads her now) */
	static boolean takesCall(AiBot bot, Player caller)
	{
		return AiCompanionService.takesCall(bot, caller);
	}

	/** AiBot.unstuck / escapeTrap, first line: no SoE on service - a jump to the owner or to the waiting spot (the ordered hunt - the usual way). */
	static boolean unstuck(AiBot bot, String why)
	{
		return AiCompanionService.unstuck(bot, why);
	}

	/** AiGoals.command / setPlan, first line: a new order is more important than coming / the buffer, and ends the ordered hunt. */
	static void onCommand(AiBot bot)
	{
		AiCompanionService.onCommand(bot);
	}

	/** AiGoals.startStep HUNT_HERE: on service the owner's order to hunt here holds until his next order (ADR-0037). */
	static void huntHere(AiBot bot)
	{
		if (serving(bot))
		{
			AiCompanionService.huntHere(bot);
		}
	}

	/** AiGoals.setMode: the hunt ordered by the owner is not turned into the rest of the service. */
	static boolean huntOrder(AiBot bot)
	{
		return AiCompanionService.huntOrder(bot);
	}

	/** AiBotManager.onPlayerLevelChanged (live players): the owner of {@value #NAME} grew - she follows at her next tick (the round starts at once). */
	static void onOwnerLevel(Player player, int newLevel)
	{
		final AiBot claude = player == null ? null : bot();
		if (gifted(claude) && player.getName().equalsIgnoreCase(owner(claude)))
		{
			AiCompanionService.roundNow(claude);
		}
	}

	/** A party invitation: 1 - accept (the owner asks), -1 - refuse (another player while the owner is online), 0 - the usual way. */
	static int partyAnswer(AiBot bot, Player inviter)
	{
		final String owner = owner(bot);
		return !serving(bot) || (inviter == null) ? 0 : partyRule(owner, (owner != null) && (bot.findPlayer(owner) != null), inviter.getName());
	}

	/** As {@link #obeysRule}: no owner - the usual way (0); the owner - 1; another one while the owner is online - -1, offline - 0. */
	static int partyRule(String owner, boolean ownerOnline, String inviter)
	{
		return owner == null ? 0 : owner.equalsIgnoreCase(inviter) ? 1 : ownerOnline ? -1 : 0;
	}

	static void dbg(AiBot bot, String message)
	{
		final String who = bot == null ? NAME : bot.getName();
		if (AiDebugLog.on(who))
		{
			AiDebugLog.log(who, "COMPANION", message);
		}
	}
}
