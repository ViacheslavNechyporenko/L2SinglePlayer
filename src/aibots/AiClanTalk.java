/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (user quiz 18.11 "a live clan chat"): the clan and alliance chat of the bots - lines on events (a new member, a goal,
 * a skill, a vote, a war), idle talk of the clan, answers to a live clan member, the commands of a live leader or officer. No core
 * calls: lines go through AiClanCore.say, the words through AiLlm (fallback - templates).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToDoubleFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Words of the clans (ARCHITECTURE 18zc). A line with an instruction goes to the chat model (the conversation rules, the bot's persona
 * with its clan) with the clan chat as the transcript; no model (busy, down, too soon after the last clan line - {@value #MODEL_GAP_MS}
 * ms) - the template. The clan talks by itself every life.ini ClanChatMinutes (a seed: the goal, a boast, a complaint, a plan, an
 * enemy), another member may answer.
 */
final class AiClanTalk
{
	private static final long MODEL_GAP_MS = 15_000;
	private static final AtomicLong LAST_MODEL = new AtomicLong();
	private static final Random RND = new Random();

	// ADR-0058: the flag U (UNICODE_CHARACTER_CLASS) - since JDK 19 a word boundary next to a Cyrillic letter is found only with it;
	// without it the Cyrillic commands of a live chief never matched (the Latin ones did).
	private static final Pattern RAID = Pattern.compile("(?iuU)\\b(все|vse|идём|идем|idem|go|го)\\s+(на|na)\\s+(рб|rb|босса|bossa|boss|рейд|reid|raid)\\b(.*)");
	private static final Pattern COLLECT = Pattern.compile("(?iuU)\\b(скидываемся|skidyvaemsya|skidivaemsya|собираем|sobiraem|сбор|sbor)\\b\\s*(на|na)?\\s*(.*?)\\s*(\\d+(?:[.,]\\d+)?)?\\s*(кк|kk|к|k|млн|mln)?\\s*$");
	private static final Pattern WAR = Pattern.compile("(?iuU)\\b(объявляем|obyavlyaem|объявить|obyavit|вар|var|war|война|voina|vojna)\\b\\s*(вар|var|war|войну|voinu)?\\s*([A-Za-z0-9_]{2,16})");
	private static final Pattern PEACE = Pattern.compile("(?iuU)\\b(мир|mir|peace|перемирие|peremirie)\\b\\s*(с|s|with)?\\s*([A-Za-z0-9_]{2,16})");
	private static final Pattern SIEGE = Pattern.compile("(?iuU)\\b(на\\s+осаду|na\\s+osadu|осада|osada|siege)\\b\\s*([A-Za-z]{3,12})?");
	private static final Pattern OFFICER = Pattern.compile("(?iuU)\\b([A-Za-z][A-Za-z0-9]{2,15})\\s+(офицер|oficer|officer)\\b");
	private static final Pattern KICK = Pattern.compile("(?iuU)\\b(кик|kick|выгнать|vygnat|выгоняю|vygonyau)\\s+([A-Za-z][A-Za-z0-9]{2,15})");
	private static final Pattern REPORT = Pattern.compile("(?iuU)\\b(отч[её]т|otchet|казна|kazna|report|сколько\\s+в\\s+казне|skolko\\s+v\\s+kazne)\\b");

	/** ADR-0058 (owner quiz 13.12): the orders of a live chief / officer to the clan's raid, read by the code from his own line (no model). */
	enum RaidOrderKind
	{
		NONE,
		/** "отмена рейда", "отбой рейда", "cancel raid"... */
		CANCEL,
		/** A lone "отбой" - only while the clan has a raid, else the line goes on as usual. */
		CANCEL_SOFT,
		/** "другой рб [имя]", "смени босса", "other rb"... */
		OTHER,
		/** "смени цель", "change target" - the words of ordinary speech too: an order only while the clan has a raid. */
		OTHER_SOFT
	}

	/** @param wish the boss's name word(s) after "другой рб" (lower case), "" for the next fitting one */
	record RaidOrder(RaidOrderKind kind, String wish)
	{
	}

	private static final RaidOrder NO_ORDER = new RaidOrder(RaidOrderKind.NONE, "");
	// The owner types in Latin letters (the NA client has no Cyrillic input) - every Russian word has its translit next to it.
	private static final Set<String> RAID_WORDS = Set.of("рейд", "рейда", "рб", "raid", "rb", "reid", "reida", "reyd", "reyda");
	private static final Set<String> CANCEL_WORDS = Set.of("отмена", "отмени", "отменяем", "отменить", "отменяй", "отменяю", "отменяется", "отменен", "отбой", "cancel", "otmena", "otmeni", "otmenyaem", "otmenit", "otmenyai", "otmenyay", "otmenyayu", "otmenyaetsya", "otmenen", "otboi", "otboy");
	private static final Set<String> SOFT_CANCEL = Set.of("отбой", "otboi", "otboy");
	private static final Set<String> OTHER_WORDS = Set.of("другой", "другого", "другую", "other", "another", "drugoi", "drugoy", "drugogo", "druguyu");
	private static final Set<String> CHANGE_WORDS = Set.of("смени", "сменим", "меняем", "сменить", "меняй", "change", "switch", "smeni", "smenim", "menyaem", "smenit", "menyai", "menyay");
	private static final Set<String> BOSS_WORDS = Set.of("рб", "босс", "босса", "владыка", "владыку", "rb", "boss", "bossa", "vladyka", "vladyku");
	// "Смени цель" is said about a mob as well - with these words the order needs a raid in progress (OTHER_SOFT).
	private static final Set<String> WEAK_BOSS_WORDS = Set.of("цель", "target", "cel", "tsel");
	private static final Set<String> NEGATIONS = Set.of("не", "not", "dont", "don't", "don’t", "нельзя", "ne", "nelzya");
	private static final Set<String> SOFT_FILLER = Set.of("ладно", "все", "всем", "народ", "ребята", "парни", "так", "ок", "ok", "короче", "итак", "ladno", "vse", "vsem", "narod", "rebyata", "parni", "tak", "koroche", "itak");
	private static final Set<String> WISH_FILLER = Set.of("на", "давай", "давайте", "пошли", "идем", "го", "лучше", "тогда", "na", "on", "to", "go", "lets", "let's", "the", "davai", "davay", "davaite", "poshli", "idem", "luchshe", "togda");

	private AiClanTalk()
	{
	}

	// ---------------------------------------------------------------- lines

	/** A line of {@code speaker} in the clan chat: the model with {@code instruction}, else {@code fallback}. */
	static void event(AiClan.State s, Clan clan, AiBot speaker, String instruction, String fallback)
	{
		line(s, clan, speaker, ChatType.CLAN, instruction, fallback);
	}

	/** The same in the alliance chat (AiClanWar alliances). */
	static void ally(AiClan.State s, Clan clan, AiBot speaker, String instruction, String fallback)
	{
		line(s, clan, speaker, clan.getAllyId() > 0 ? ChatType.ALLIANCE : ChatType.CLAN, instruction, fallback);
	}

	static void line(AiClan.State s, Clan clan, AiBot speaker, ChatType channel, String instruction, String fallback)
	{
		final Player p = speaker == null ? null : speaker.getPlayer();
		if ((p == null) || (s == null) || (clan == null))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final long last = LAST_MODEL.get();
		final AiLlm llm = AiBotManager.getInstance().llm();
		if ((instruction == null) || (llm == null) || ((now - last) < MODEL_GAP_MS) || !LAST_MODEL.compareAndSet(last, now))
		{
			post(s, speaker, channel, fallback, false);
			return;
		}
		final List<String> transcript = s.chatLines();
		final String ctx = String.join(" ", transcript);
		final boolean asked = llm.requestOpener(speaker, AiLlm.persona(speaker, "клан " + clan.getName(), ctx), speaker.stateForPrompt(), "клан " + clan.getName(), transcript, instruction + " Пиши в " + (channel == ChatType.ALLIANCE ? "чат альянса" : "клан-чат") + ": одна-две живые реплики своим, по характеру, без приветствий каждый раз.", say ->
		{
			final boolean model = (say != null) && !say.isBlank();
			post(s, speaker, channel, model ? say : fallback, model);
		});
		if (!asked)
		{
			post(s, speaker, channel, fallback, false);
		}
	}

	/** A line without the model (votes, quick answers). */
	static void say(AiClan.State s, AiBot speaker, String text)
	{
		post(s, speaker, ChatType.CLAN, text, false);
	}

	private static void post(AiClan.State s, AiBot speaker, ChatType channel, String text, boolean model)
	{
		final Player p = speaker.getPlayer();
		if ((p == null) || (text == null) || text.isBlank())
		{
			return;
		}
		AiClanCore.say(p, channel, text, model);
		s.chat(speaker.getName(), text);
		speaker.noteSaid(text);
		s.lastChat = System.currentTimeMillis();
	}

	/** A vote by a bot officer / leader (template, quick). */
	static void voteLine(AiClan.State s, Clan clan, AiBot b, String topic, boolean yes)
	{
		final AiPersona.Traits t = b.getPersona().traits();
		final String line;
		if (yes)
		{
			line = pick(t.aggression() > 0.6 ? new String[]
			{
				"За. Давно пора.",
				"За, и без разговоров.",
				"Я за — сделаем это."
			} : new String[]
			{
				"Я за.",
				"За, если все согласны.",
				"Поддерживаю."
			});
		}
		else
		{
			line = pick(t.honor() > 0.6 ? new String[]
			{
				"Против. Это не по чести.",
				"Против, не время.",
				"Я против — подумайте ещё."
			} : new String[]
			{
				"Против.",
				"Нет, мне это не нравится.",
				"Против, рискованно."
			});
		}
		say(s, b, line);
	}

	/** The founder calls for people in the shout channel. */
	static void shoutFounding(AiBot founder, AiClan.State s)
	{
		final Player p = founder.getPlayer();
		if (p != null)
		{
			AiSocial.say(p, ChatType.SHOUT, "Основал" + founder.getPersona().g("", "а") + " клан " + s.name + ". «" + s.motto + "» Кто с нами — пишите мне.");
		}
	}

	// ---------------------------------------------------------------- idle talk

	/** Every life.ini ClanChatMinutes (+/- 40 %) a member says something to the clan; another may answer. */
	static void idle(AiClan.State s, Clan clan, long now)
	{
		final long gap = AiLife.clanChatMs();
		if ((gap <= 0) || ((now - s.lastChat) < gap) || (RND.nextDouble() > 0.35))
		{
			return;
		}
		final List<AiBot> bots = new ArrayList<>(AiClan.everyBot(clan)); // ADR-0058: the academy pupils talk in the clan chat too.
		bots.removeIf(b -> b.getPlayer().isDead() || b.getCombat().isFighting());
		if (bots.isEmpty())
		{
			return;
		}
		sortByWeight(bots, b -> b.getPersona().traits().sociability() + (RND.nextDouble() * 0.6));
		final AiBot speaker = bots.get(0);
		s.lastChat = now;
		final String seed = seed(s, clan, speaker);
		event(s, clan, speaker, "Заговори со своим кланом по своему характеру. Повод: " + seed + ".", fallbackFor(s, clan, speaker));
		if ((bots.size() > 1) && (RND.nextDouble() < 0.55))
		{
			final AiBot other = bots.get(1 + RND.nextInt(bots.size() - 1));
			ThreadPool.schedule(() -> event(s, clan, other, "Ответь в клан-чате на последнюю реплику соклана " + speaker.getName() + ": согласись, поспорь, подколи или предложи своё.", null), 9000 + RND.nextInt(12000));
		}
	}

	/**
	 * ADR-0075 (run 16.12): sorts by a weight with chance in it, the heaviest first. The weight is asked once for every item, before the
	 * sorting: drawn inside the comparator it differed from one comparison to the next - "Comparison method violates its general contract!",
	 * the tick of AiClan failed twice and skipped the rest of the clans' work.
	 */
	static <T> void sortByWeight(List<T> list, ToDoubleFunction<T> weight)
	{
		final Map<T, Double> weights = new IdentityHashMap<>();
		for (T item : list)
		{
			weights.put(item, weight.applyAsDouble(item));
		}
		list.sort(Comparator.comparingDouble((T item) -> weights.get(item)).reversed());
	}

	private static String seed(AiClan.State s, Clan clan, AiBot speaker)
	{
		final long treasury = AiClanCore.treasury(clan);
		final List<String> seeds = new ArrayList<>();
		if (!s.goalWhy.isEmpty())
		{
			seeds.add("клан копит на " + s.goalWhy + ": в казне " + AiClan.fmt(treasury) + " из " + AiClan.fmt(s.goalCost));
		}
		seeds.add("чем ты сейчас занят" + speaker.getPersona().g("", "а") + " (" + speaker.stateForPrompt() + ")");
		final String mem = speaker.getPersona().memoriesText(1, null);
		if (!mem.isEmpty())
		{
			seeds.add("случай из твоей памяти: " + mem);
		}
		final String wars = AiClanWar.warsText(clan);
		if (!wars.isEmpty())
		{
			seeds.add(wars);
		}
		seeds.add("позови кого-нибудь из клана вместе поохотиться или помочь");
		seeds.add("похвастайся или пожалуйся на свою охоту");
		if (clan.getLevel() >= 5)
		{
			seeds.add("клану нужна репутация — предложи сходить на владыку (рейд-босса)");
		}
		return seeds.get(RND.nextInt(seeds.size()));
	}

	private static String fallbackFor(AiClan.State s, Clan clan, AiBot speaker)
	{
		if (!s.goalWhy.isEmpty() && RND.nextBoolean())
		{
			return "В казне " + AiClan.fmt(AiClanCore.treasury(clan)) + " из " + AiClan.fmt(s.goalCost) + " на " + s.goalWhy + ". Не забываем скидываться.";
		}
		return pick(new String[]
		{
			"Кто свободен — пошли вместе на охоту.",
			"Как охота, народ?",
			"Если кому нужна помощь — пишите.",
			"Сегодня твари злые, держитесь вместе."
		});
	}

	// ---------------------------------------------------------------- a live member speaks in the clan / alliance chat

	/** AiBotManager.onPlayerChat CLAN / ALLIANCE: votes, commands of a leader / officer, then the bots answer. */
	static void onPlayerChat(Player sender, String text, boolean ally)
	{
		final Clan clan = sender.getClan();
		final AiClan.State s = AiClan.stateOf(sender);
		if ((clan == null) || (s == null))
		{
			return;
		}
		s.chat(sender.getName(), text);
		if (!ally && AiClan.liveVote(s, sender, text))
		{
			return;
		}
		if (!ally && AiClan.isChief(s, sender.getName()) && command(s, clan, sender, text))
		{
			return;
		}
		final String lower = text.toLowerCase(Locale.ROOT);
		final List<AiBot> bots = AiClan.everyBot(clan); // ADR-0058: the academy pupils hear the clan chat and answer it.
		final List<AiBot> named = bots.stream().filter(b -> lower.contains(b.getName().toLowerCase(Locale.ROOT))).toList();
		final List<AiBot> answer = new ArrayList<>(named);
		if (answer.isEmpty() && !bots.isEmpty() && (text.contains("?") || (RND.nextDouble() < 0.6)))
		{
			final List<AiBot> pool = new ArrayList<>(bots);
			sortByWeight(pool, b -> (b.getPersona().affinity(sender.getName()) / 100.0) + b.getPersona().traits().sociability() + (RND.nextDouble() * 0.5));
			answer.add(pool.get(0));
		}
		int delay = 2500;
		// ADR-0038: the model reads the live member's translit in Cyrillic (names - his and the bots' - stay); votes, commands and the clan's
		// log above took the line as it was said.
		final String heard = answer.isEmpty() ? text : AiTranslit.read(text, AiLlm.names(sender.getName(), null, null));
		for (AiBot b : answer)
		{
			b.getPersona().talk(sender.getName(), false, sender.getName(), text);
			ThreadPool.schedule(() -> line(s, clan, b, ally ? ChatType.ALLIANCE : ChatType.CLAN, sender.getName() + " (твой соклан, живой человек) написал" + " в " + (ally ? "чат альянса" : "клан-чат") + ": «" + heard + "». Ответь ему по-живому, по своему характеру и вашим отношениям.", null), delay + RND.nextInt(3000));
			delay += 4000;
		}
	}

	/** Commands of a live leader / officer (user 18.11: the bots obey by character). @return {@code true} if it was a command */
	private static boolean command(AiClan.State s, Clan clan, Player sender, String text)
	{
		final boolean leader = AiClan.isLeader(s, sender.getName());
		Matcher m = REPORT.matcher(text);
		if (m.find())
		{
			final AiBot b = officerBot(s, clan);
			if (b != null)
			{
				say(s, b, "Казна " + AiClan.fmt(AiClanCore.treasury(clan)) + ", репутация " + AiClanCore.rep(clan) + ", клан " + clan.getLevel() + " ур., цель: " + AiClan.goalText(s) + ".");
			}
			return true;
		}
		// ADR-0058 (owner quiz 13.12): the orders to the raid before the raid call - "отмена рейда" and "другой рб" would call a raid there.
		final RaidOrder order = raidOrder(text);
		if ((order.kind() == RaidOrderKind.CANCEL) || ((order.kind() == RaidOrderKind.CANCEL_SOFT) && AiRaid.hasRaid(clan.getId())))
		{
			final AiRaid.OrderResult res = AiRaid.cancel(clan.getId(), sender.getName());
			if (res.code() != AiRaid.OrderCode.OK)
			{
				AiClanCore.tell(sender, raidAnswer(res, ""));
			}
			return true;
		}
		if ((order.kind() == RaidOrderKind.OTHER) || ((order.kind() == RaidOrderKind.OTHER_SOFT) && AiRaid.hasRaid(clan.getId())))
		{
			final AiRaid.OrderResult res = AiRaid.switchBoss(clan.getId(), order.wish(), sender.getName());
			if (res.code() != AiRaid.OrderCode.OK)
			{
				AiClanCore.tell(sender, raidAnswer(res, order.wish()));
			}
			return true;
		}
		m = RAID.matcher(text);
		if (m.find())
		{
			AiRaid.playerCall(s, clan, sender, m.group(4).trim());
			return true;
		}
		m = COLLECT.matcher(text);
		if (m.find() && leader)
		{
			long cost = 1_000_000;
			if (m.group(4) != null)
			{
				double v = Double.parseDouble(m.group(4).replace(',', '.'));
				final String unit = m.group(5) == null ? "" : m.group(5).toLowerCase(Locale.ROOT);
				v *= unit.equals("кк") || unit.equals("kk") || unit.startsWith("млн") || unit.startsWith("mln") ? 1_000_000 : unit.equals("к") || unit.equals("k") ? 1000 : 1;
				cost = Math.max(10_000, (long) v);
			}
			s.goal = "PLAYER";
			s.goalCost = cost;
			s.goalWhy = m.group(3).isBlank() ? "цель главы" : m.group(3).trim();
			s.goalSince = System.currentTimeMillis();
			s.dirty = true;
			s.log(sender.getName() + " объявил сбор: " + s.goalWhy + " — " + AiClan.fmt(cost));
			react(s, clan, sender, "сбор на " + s.goalWhy, b -> (b.getPersona().traits().honor() * 0.6) + ((1 - b.getPersona().traits().greed()) * 0.4), "Глава объявил сбор в казну на «" + s.goalWhy + "» (" + AiClan.fmt(cost) + "). Ответь: скинешься ли и сколько примерно, по характеру.");
			return true;
		}
		m = PEACE.matcher(text);
		if (m.find())
		{
			AiClanWar.playerPeace(s, clan, sender, m.group(3));
			return true;
		}
		m = WAR.matcher(text);
		if (m.find() && (AiClanCore.byName(m.group(3)) != null))
		{
			AiClanWar.playerWar(s, clan, sender, m.group(3));
			return true;
		}
		m = SIEGE.matcher(text);
		if (m.find())
		{
			AiSiege.playerCall(s, clan, sender, m.group(2) == null ? "" : m.group(2));
			return true;
		}
		m = OFFICER.matcher(text);
		if (m.find() && leader && (clan.getClanMember(m.group(1)) != null))
		{
			final String who = clan.getClanMember(m.group(1)).getName();
			if (!AiClan.mayLead(clan, who))
			{
				AiClanCore.tell(sender, who + " в академии — офицером быть не может."); // ADR-0058 (owner quiz 13.12)
				return true;
			}
			AiClan.promote(s, clan, who, sender.getName());
			return true;
		}
		m = KICK.matcher(text);
		if (m.find() && (clan.getClanMember(m.group(2)) != null))
		{
			final String who = clan.getClanMember(m.group(2)).getName();
			if (!leader && (s.isOfficer(who) || AiClan.isLeader(s, who)))
			{
				AiClanCore.tell(sender, "Офицера может выгнать только глава.");
				return true;
			}
			if (AiClanCore.remove(clan, who, true) == null)
			{
				s.log(sender.getName() + " выгнал " + who);
				AiClanLife.onLeft(s, who, "выгнали из клана");
			}
			return true;
		}
		return false;
	}

	/**
	 * ADR-0058 (owner quiz 13.12): an order to the clan's raid in a live chief's / officer's line, by whole words (an "отбой" inside
	 * another word is none); a question ("?") or a negation before the order is no order. The words after "другой рб" (without
	 * "на", "давай", "пошли"...) are the boss's name. A lone "отбой" and "смени цель" are the SOFT kinds: the caller takes them
	 * for an order only while the clan has a raid.
	 */
	static RaidOrder raidOrder(String text)
	{
		if ((text == null) || text.isBlank() || (text.indexOf('?') >= 0))
		{
			return NO_ORDER;
		}
		final List<String> words = words(text);
		for (int i = 0; (i + 1) < words.size(); i++)
		{
			final boolean weak = WEAK_BOSS_WORDS.contains(words.get(i + 1));
			if ((OTHER_WORDS.contains(words.get(i)) || CHANGE_WORDS.contains(words.get(i))) && (weak || BOSS_WORDS.contains(words.get(i + 1))))
			{
				if (negated(words, i))
				{
					return NO_ORDER;
				}
				final List<String> name = new ArrayList<>();
				for (String w : words.subList(i + 2, words.size()))
				{
					if (!WISH_FILLER.contains(w))
					{
						name.add(w);
					}
				}
				return new RaidOrder(weak ? RaidOrderKind.OTHER_SOFT : RaidOrderKind.OTHER, String.join(" ", name));
			}
		}
		for (int i = 0; (i + 1) < words.size(); i++)
		{
			final String a = words.get(i);
			final String b = words.get(i + 1);
			if ((CANCEL_WORDS.contains(a) && RAID_WORDS.contains(b)) || (RAID_WORDS.contains(a) && CANCEL_WORDS.contains(b)))
			{
				return negated(words, i) ? NO_ORDER : new RaidOrder(RaidOrderKind.CANCEL, "");
			}
		}
		final List<String> rest = new ArrayList<>(words);
		rest.removeIf(SOFT_FILLER::contains);
		return (rest.size() == 1) && SOFT_CANCEL.contains(rest.get(0)) ? new RaidOrder(RaidOrderKind.CANCEL_SOFT, "") : NO_ORDER;
	}

	/** The words of a line: lower case, "ё" as "е", split on everything but letters, digits, apostrophes and hyphens inside a word. */
	private static List<String> words(String text)
	{
		final List<String> list = new ArrayList<>();
		for (String w : text.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}'’\\-]+"))
		{
			final String t = w.replaceAll("^['’\\-]+|['’\\-]+$", "");
			if (!t.isEmpty())
			{
				list.add(t);
			}
		}
		return list;
	}

	/** A negation anywhere before the order ("не отменяй рейд"). */
	private static boolean negated(List<String> words, int at)
	{
		for (int i = 0; i < at; i++)
		{
			if (NEGATIONS.contains(words.get(i)))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0058: the answer to a live chief when his order to the raid did not go through (OK - the clan chat says it, ""). */
	static String raidAnswer(AiRaid.OrderResult res, String wish)
	{
		return switch (res.code())
		{
			case OK -> "";
			case NO_RAID -> "Рейда сейчас нет.";
			case TOO_LATE -> res.phase() == AiRaid.Phase.FIGHT ? "Поздно: бой с владыкой " + res.boss() + " уже идёт — владыку не меняем." : "Поздно: владыка уже убит, идёт делёж.";
			case EPIC -> "Эпика не меняем.";
			case NO_OTHER -> "Другого подходящего владыки нет — остаёмся на " + res.boss() + ".";
			case NO_SUCH_BOSS -> "Не знаю владыку с именем «" + (wish == null ? "" : wish.trim()) + "».";
		};
	}

	/** A few bots answer a command; the ones whose character says no say so (and grumble). */
	static void react(AiClan.State s, Clan clan, Player sender, String what, java.util.function.ToDoubleFunction<AiBot> will, String instruction)
	{
		final List<AiBot> bots = new ArrayList<>(AiClan.bots(clan));
		java.util.Collections.shuffle(bots, RND);
		int delay = 3000;
		int n = 0;
		for (AiBot b : bots)
		{
			if (n++ >= 3)
			{
				break;
			}
			final boolean yes = will.applyAsDouble(b) + ((RND.nextDouble() - 0.5) * 0.3) >= 0.45;
			if (!yes)
			{
				AiClan.grumble(s, b.getName(), 2, "не согласен: " + what);
			}
			ThreadPool.schedule(() -> event(s, clan, b, instruction + (yes ? " Ты согласен." : " Ты не в восторге — скажи почему, по характеру."), yes ? "Понял, сделаю." : "Не уверен, что это хорошая идея."), delay);
			delay += 3500 + RND.nextInt(3000);
		}
	}

	/** An officer bot (or the leader bot) to speak for the clan. */
	static AiBot officerBot(AiClan.State s, Clan clan)
	{
		final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
		if (lb != null)
		{
			return lb;
		}
		for (AiBot b : AiClan.bots(clan))
		{
			if (s.isOfficer(b.getName()))
			{
				return b;
			}
		}
		final List<AiBot> all = AiClan.bots(clan);
		return all.isEmpty() ? null : all.get(0);
	}

	static String pick(String[] options)
	{
		return options[RND.nextInt(options.length)];
	}
}
