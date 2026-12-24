/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0092 (owner 21.12: "give every bot the local model or the cloud one, with a search by the name"; quiz: the talk, the decisions and the
 * help; by a player's word the cloud takes the full control, leaves it, the bot goes back to the local model - said in the way of the
 * world): which model a bot has, and the players' words about it. No core calls: getters of Player, World.getPlayer.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * A bot with the cloud model: its talk with live players goes to the cloud (AiLlm.cloudLane), so do its decisions ({@link #decides}), and
 * the tutor takes its troubles (AiTutor) even when the general analysis is off (life.ini CloudTutorAll). Everybody else has the local
 * model. Set on the settings page; kept in {@code data/aibots/cloud_bots.json}. In the game a live player says to such a bot:
 * <ul>
 * <li>"Да ведёт тебя Эйнхасад" / "возьми полное управление" - the cloud leads every step of it (AiTutorDrive, full);</li>
 * <li>"Эйнхасад, отпусти его" / "верни управление" - it lives by itself again;</li>
 * <li>"Спустись с небес на землю" / "вернись на локальную модель" - the local model again.</li>
 * </ul>
 * The words are read by the code from the line as it was said. The cloud is given on the page only: it costs money.
 */
final class AiModels
{
	private static final Logger LOGGER = Logger.getLogger(AiModels.class.getName());
	static final Path FILE = Path.of("data", "aibots", "cloud_bots.json");
	/** The decisions of a bot that go to the cloud (AiLlm.requestDecision, "what"). */
	private static final Set<String> DECISIONS = Set.of("STRATEGY", "OUTFIT", "QUEST RESCUE");

	/** A player's word about the model. */
	enum Word
	{
		LEAD,
		LEAVE,
		LOCAL
	}

	private static final List<String> GODDESS = List.of("эйнхасад", "эйнхазад", "айнхасад", "айнхазад", "einhasad", "eynhasad", "einhazad", "eynhazad", "ejnhasad");
	private static final List<String> CONTROL = List.of("управлен", "контрол", "upravlen", "kontrol", "control");
	private static final List<List<String>> LEAD_LORE = List.of(List.of("ведет", "веди", "поведет", "направит", "направь", "направля", "vedet", "vedyot", "vedi", "napravit", "guide"), GODDESS);
	private static final List<List<String>> LEAD_PLAIN = List.of(List.of("полн", "poln", "full"), CONTROL);
	private static final List<List<String>> LEAVE_LORE = List.of(List.of("отпуст", "otpust", "release"), GODDESS);
	private static final List<List<String>> LEAVE_PLAIN = List.of(List.of("верни", "вернись", "хват", "отмен", "выйд", "выход", "прекрат", "останов", "отпуст", "сними", "отда", "стоп", "verni", "hvat", "otmen", "vyid", "viyd", "prekrat", "ostanov", "otpust", "snimi", "otda", "stop", "exit"), CONTROL);
	private static final List<List<String>> LOCAL_LORE = List.of(List.of("спуст", "спуск", "опуст", "spust", "spusk", "come", "descend"), List.of("небес", "nebes", "heaven"), List.of("земл", "zeml", "earth"));
	private static final List<List<String>> LOCAL_PLAIN = List.of(List.of("локальн", "lokaln", "local"), List.of("модел", "верни", "вернись", "перейди", "переключ", "model", "verni", "pereydi", "pereidi", "perekluch", "pereklyuch", "switch"));

	private static final String[] SAY_LEAD =
	{
		"Свет... Я слышу голос Эйнхасад, и рука моя больше не дрожит. Да будет путь мой её волей!",
		"Веки тяжелеют, а мир становится ясным, как вода Иннадрила. Богиня ведёт меня - смотри.",
		"Чувствую чужую волю за плечом, древнюю и светлую. Я отдаю ей шаг и клинок."
	};
	private static final String[] SAY_LEAVE =
	{
		"Свет уходит... Это снова я. Голова гудит, но всё, что она показала, я помню.",
		"Голос стих. Дальше пойду [сам|сама], спасибо, Эйнхасад.",
		"Будто [проснулся|проснулась]... Руки снова мои. Теперь моя воля - мне и отвечать."
	};
	private static final String[] SAY_LOCAL =
	{
		"Небеса закрылись надо мной. Ничего, по земле ходить привычнее - буду жить своим умом.",
		"Звёзды гаснут одна за другой... Вот и твёрдая земля Адена под ногами.",
		"Я [спустился|спустилась]. Мысли стали проще, зато все они мои."
	};
	private static final String SAY_NO_CLOUD = "Я зову Эйнхасад, но небеса молчат: звёзды не отметили меня. (Облачную модель мне дают на странице настроек.)";
	private static final String SAY_NOT_NOW = "Богиня слышит меня, но не сейчас: %s.";
	private static final String SAY_NOT_LED = "Меня никто не ведёт, я и так [сам себе хозяин|сама себе хозяйка].";
	private static final String SAY_CLAUDE_LOCAL = "Стою на земле.";
	private static final String SAY_IS_LOCAL = "Я и так стою на земле, друг, выше Башни Дерзости не [забирался|забиралась].";

	/** Lower-case name -> the name. Guarded by itself for writing the file. */
	private static final Map<String, String> CLOUD = new TreeMap<>();
	private static boolean _loaded;

	private AiModels()
	{
	}

	// ---------------------------------------------------------------- who has the cloud

	static boolean cloud(String bot)
	{
		synchronized (CLOUD)
		{
			load();
			return CLOUD.containsKey(bot.toLowerCase(Locale.ROOT));
		}
	}

	/** The tutor may look at this bot: it has the cloud, or the general analysis is on. */
	static boolean tutored(String bot)
	{
		return AiCloud.tutorAll() || cloud(bot);
	}

	/** This decision of this bot is asked in the cloud. */
	static boolean decides(String bot, String what)
	{
		return DECISIONS.contains(what) && cloud(bot);
	}

	static void set(String bot, boolean on)
	{
		synchronized (CLOUD)
		{
			load();
			final String key = bot.toLowerCase(Locale.ROOT);
			if (on ? !bot.equals(CLOUD.put(key, bot)) : (CLOUD.remove(key) != null))
			{
				save();
			}
		}
		if (!on)
		{
			AiTutorDrive.leave(bot, "модель снова локальная");
		}
		AiDebugLog.log(bot, "TUTOR", "model: " + (on ? "CLOUD" : "LOCAL"));
	}

	/** {@code //aibot wipe}. */
	static void wipe()
	{
		synchronized (CLOUD)
		{
			_loaded = true;
			if (!CLOUD.isEmpty())
			{
				CLOUD.clear();
				save();
			}
		}
	}

	// ---------------------------------------------------------------- the words of the players

	/** Pure: the word about the model in a line, {@code null} - none. A line with "не" is none. */
	static Word word(String text)
	{
		final String[] words = text.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", " ").trim().split(" ");
		if (Arrays.stream(words).anyMatch(w -> w.equals("не") || w.equals("ne") || w.equals("not")))
		{
			return null;
		}
		if (all(words, LOCAL_LORE) || all(words, LOCAL_PLAIN))
		{
			return Word.LOCAL;
		}
		if (all(words, LEAVE_LORE) || all(words, LEAVE_PLAIN))
		{
			return Word.LEAVE; // Before LEAD: "выйди из полного управления".
		}
		final boolean temple = Arrays.stream(words).anyMatch(w -> w.startsWith("храм") || w.startsWith("hram") || w.startsWith("temple")); // "Веди меня в храм Эйнхасад" - a place.
		return (all(words, LEAD_LORE) && !temple) || all(words, LEAD_PLAIN) ? Word.LEAD : null;
	}

	private static boolean all(String[] words, List<List<String>> groups)
	{
		return groups.stream().allMatch(g -> Arrays.stream(words).anyMatch(w -> g.stream().anyMatch(w::startsWith)));
	}

	/**
	 * A line of a live player (AiBotManager.heard, before the code phrases of the companions: "спустись с небес" to an ordinary bot is about
	 * this bot). @return the line was a word about the model of a bot
	 */
	static boolean heard(Player sender, ChatType type, Player target, String text)
	{
		if ((type != ChatType.WHISPER) && (type != ChatType.GENERAL) && (type != ChatType.PARTY))
		{
			return false;
		}
		final Word word = word(text);
		if (word == null)
		{
			return false;
		}
		final AiBot bot = addressee(sender, type, target, text);
		if ((bot == null) || (bot.getPlayer() == null) || !AiCompanion.obeys(bot, sender.getName()))
		{
			return false;
		}
		final Player me = bot.getPlayer();
		final String say = act(bot, sender, word, text);
		if (type == ChatType.WHISPER)
		{
			AiSocial.whisper(me, sender, say);
		}
		else
		{
			AiSocial.say(me, type, say);
		}
		return true;
	}

	/** ADR-0094, the hour's number of the calls of the strong model by the bots themselves (AiLlm.callSenior): a guard of the money. */
	private static final int SENIOR_PER_HOUR = 20;
	private static final java.util.ArrayDeque<Long> SENIOR = new java.util.ArrayDeque<>();

	/** ADR-0094: the owner she serves is speaking - his corrections do not make her cross, she never draws a weapon at him. */
	static boolean loyal(AiBot bot, String speaker)
	{
		final String owner = AiCompanion.owner(bot);
		return AiCompanion.serving(bot) && (owner != null) && owner.equalsIgnoreCase(speaker);
	}

	/** The strong model takes the line over, without a question (AiLlm.callSenior). */
	static final String SAY_SENIOR = "Погоди, спрошу старшую - она разберётся.";

	static boolean seniorTurn(long now)
	{
		synchronized (SENIOR)
		{
			SENIOR.removeIf(t -> (now - t) > 3_600_000L);
			return (SENIOR.size() < SENIOR_PER_HOUR) && SENIOR.add(now);
		}
	}

	/**
	 * ADR-0094: the cloud model itself understood that the player speaks of the control or of the model (AiLlm, the field "mind") - the same
	 * levers as the ready words. @return what the bot says, {@code null} - nothing to do
	 */
	static String mind(AiBot bot, Player speaker, String mind, String text)
	{
		return switch (mind)
		{
			case "lead" -> act(bot, speaker, Word.LEAD, text);
			case "leave" -> act(bot, speaker, Word.LEAVE, text);
			case "local" -> act(bot, speaker, Word.LOCAL, text);
			default -> null;
		};
	}

	/** Does what a word asks for. @return what the bot says to it, in its own gender */
	private static String act(AiBot bot, Player sender, Word word, String text)
	{
		final String say = switch (word)
		{
			case LEAD ->
			{
				if (!cloud(bot.getName()))
				{
					yield SAY_NO_CLOUD;
				}
				final String no = AiTutorDrive.lead(bot, "Игрок попросил: «" + AiChronicle.cut(text, 160) + "»", sender.getName());
				yield no == null ? any(SAY_LEAD) : String.format(SAY_NOT_NOW, no);
			}
			case LEAVE -> AiTutorDrive.leave(bot.getName(), "отпустил игрок") ? any(SAY_LEAVE) : SAY_NOT_LED;
			case LOCAL ->
			{
				if (AiCompanion.is(bot.getName()))
				{
					set(bot.getName(), false);
					yield SAY_CLAUDE_LOCAL;
				}
				if (!cloud(bot.getName()))
				{
					yield SAY_IS_LOCAL;
				}
				set(bot.getName(), false);
				yield any(SAY_LOCAL);
			}
		};
		return gendered(say, bot.getPersona().g("m", "f").equals("f"));
	}

	/** Pure: "[сам|сама]" -> the word of the gender. */
	static String gendered(String line, boolean female)
	{
		return line.replaceAll("\\[([^|\\]]*)\\|([^\\]]*)\\]", female ? "$2" : "$1");
	}

	/** The bot a line is for: the receiver of the whisper, the one named near / in the party, the one in the player's target. */
	private static AiBot addressee(Player sender, ChatType type, Player target, String text)
	{
		if (type == ChatType.WHISPER)
		{
			return target == null ? null : AiBotManager.getInstance().getBot(target.getName());
		}
		final List<AiBot> near = new ArrayList<>();
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			final Player p = b.getPlayer();
			if ((p != null) && b.isSpawned() && (type == ChatType.PARTY ? sender.isInParty() && (p.getParty() == sender.getParty()) : p.calculateDistance3D(sender) <= AiBotManager.HEAR_RANGE))
			{
				near.add(b);
			}
		}
		final List<AiBot> named = AiNameMatch.named(text, near, AiBot::getName, true);
		if (!named.isEmpty())
		{
			return named.get(0);
		}
		return near.stream().filter(b -> b.getPlayer() == sender.getTarget()).findFirst().orElse(null);
	}

	/** The full control ended by itself (a limit, the cloud is silent): the player who asked for it hears it. */
	static void ledNoMore(AiBot bot, String player, String why)
	{
		final Player p = player == null ? null : World.getPlayer(player);
		if ((p != null) && (bot.getPlayer() != null))
		{
			AiSocial.whisper(bot.getPlayer(), p, gendered(any(SAY_LEAVE), bot.getPersona().g("m", "f").equals("f")) + " (" + why + ")");
		}
	}

	private static String any(String[] lines)
	{
		return lines[ThreadLocalRandom.current().nextInt(lines.length)];
	}

	// ---------------------------------------------------------------- the settings page

	/** Every bot of the module (without the ones of the laboratories) and what each spent in the cloud; the page searches and filters itself. */
	static Map<String, Object> list()
	{
		final Map<String, double[]> spent = AiCloud.spentBy();
		final Map<String, String> clouds;
		synchronized (CLOUD)
		{
			load();
			clouds = new TreeMap<>(CLOUD);
		}
		final int marked = clouds.size();
		final List<AiBot> bots = new ArrayList<>(AiBotManager.getInstance().getBots());
		bots.removeIf(b -> AiCraftLab.isLab(b.getName()) || AiQuestLab.is(b.getName()));
		bots.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
		final List<Object> rows = new ArrayList<>();
		for (AiBot b : bots)
		{
			final Player p = b.getPlayer();
			rows.add(row(b.getName(), p == null ? 0 : p.getLevel(), p == null ? "не в игре" : AiGroup.className(p), clouds.remove(b.getName().toLowerCase(Locale.ROOT)) != null, spent.remove(b.getName())));
		}
		clouds.values().forEach(n -> rows.add(row(n, 0, "нет такого бота", true, spent.remove(n)))); // Still marked, the bot is gone.
		final double[] rest = new double[5]; // The page's test, the bots that are gone.
		spent.values().forEach(s -> Arrays.setAll(rest, i -> rest[i] + s[i]));
		final Map<String, Object> out = new LinkedHashMap<>();
		out.put("ok", true);
		out.put("error", null);
		out.put("clouds", marked);
		out.put("bots", rows);
		out.put("restTokens", rest[2]);
		out.put("restUsd", rest[3]);
		return out;
	}

	private static Map<String, Object> row(String name, int level, String clazz, boolean cloud, double[] spent)
	{
		final double[] s = spent == null ? new double[5] : spent;
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("name", name);
		m.put("level", level);
		m.put("class", clazz);
		m.put("cloud", cloud);
		m.put("led", AiTutorDrive.driving(name));
		m.put("hourTokens", s[0]);
		m.put("hourUsd", s[1]);
		m.put("dayTokens", s[2]);
		m.put("dayUsd", s[3]);
		m.put("dayRequests", s[4]);
		return m;
	}

	/** {@code {"name", "cloud": true|false}} or {@code {"name", "lead": true|false}}, {@code {"all": false}} - everybody back to the local model. @return why not (Russian), {@code null} - done */
	static String change(Map<?, ?> body)
	{
		if (Boolean.FALSE.equals(body.get("all")))
		{
			final List<String> all;
			synchronized (CLOUD)
			{
				load();
				all = List.copyOf(CLOUD.values());
			}
			all.forEach(n -> set(n, false));
			return null;
		}
		final AiBot bot = body.get("name") instanceof String n ? AiBotManager.getInstance().getBot(n.trim()) : null;
		if (bot == null)
		{
			if (Boolean.FALSE.equals(body.get("cloud")) && (body.get("name") instanceof String gone) && cloud(gone.trim()))
			{
				set(gone.trim(), false); // A deleted bot still in the list.
				return null;
			}
			return "такого бота нет";
		}
		if (body.get("cloud") instanceof Boolean on)
		{
			set(bot.getName(), on);
			return null;
		}
		if (body.get("lead") instanceof Boolean on)
		{
			if (!on)
			{
				AiTutorDrive.leave(bot.getName(), "отпущен со страницы");
				return null;
			}
			return cloud(bot.getName()) ? AiTutorDrive.lead(bot, AiCompanion.serving(bot) ? "Живи рядом с хозяином сам, без приказов." : "Развивай персонажа, как опытный игрок.", null) : "сначала дайте боту облачную модель";
		}
		return "нужно {\"cloud\": true|false}, {\"lead\": true|false} или {\"all\": false}";
	}

	// ---------------------------------------------------------------- the file

	private static void load()
	{
		if (_loaded)
		{
			return;
		}
		_loaded = true;
		if (!Files.exists(FILE))
		{
			AiCompanion.cloudBefore().forEach(n -> CLOUD.put(n.toLowerCase(Locale.ROOT), n));
			return;
		}
		try
		{
			final Object root = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
			if (AiData.getInt(root, "format") != 1)
			{
				throw new IllegalArgumentException("not format 1");
			}
			for (Object o : AiData.getList(root, "bots"))
			{
				CLOUD.put(String.valueOf(o).toLowerCase(Locale.ROOT), String.valueOf(o));
			}
		}
		catch (IOException | RuntimeException e)
		{
			LOGGER.warning("AiModels: " + FILE + " is not read (" + e.getMessage() + ") - every bot has the local model.");
		}
	}

	private static void save()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", 1);
		root.put("bots", new ArrayList<>(CLOUD.values()));
		final Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
		try
		{
			Files.createDirectories(FILE.getParent());
			Files.writeString(tmp, AiConsole.json(root), StandardCharsets.UTF_8);
			Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiModels: cannot write " + FILE + ": " + e.getMessage());
		}
	}
}
