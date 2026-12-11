/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c (user quiz 18.11 "a live clan chat"): the clan and alliance chat of the bots - lines on events (a new member, a goal,
 * a skill, a vote, a war), idle talk of the clan, answers to a live clan member, the commands of a live leader or officer. No core
 * calls: lines go through AiClanCore.say, the words through AiLlm (fallback - templates).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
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

	private static final Pattern RAID = Pattern.compile("(?iu)\\b(все|vse|идём|идем|idem|go|го)\\s+(на|na)\\s+(рб|rb|босса|bossa|boss|рейд|reid|raid)\\b(.*)");
	private static final Pattern COLLECT = Pattern.compile("(?iu)\\b(скидываемся|skidyvaemsya|skidivaemsya|собираем|sobiraem|сбор|sbor)\\b\\s*(на|na)?\\s*(.*?)\\s*(\\d+(?:[.,]\\d+)?)?\\s*(кк|kk|к|k|млн|mln)?\\s*$");
	private static final Pattern WAR = Pattern.compile("(?iu)\\b(объявляем|obyavlyaem|объявить|obyavit|вар|var|war|война|voina|vojna)\\b\\s*(вар|var|war|войну|voinu)?\\s*([A-Za-z0-9_]{2,16})");
	private static final Pattern PEACE = Pattern.compile("(?iu)\\b(мир|mir|peace|перемирие|peremirie)\\b\\s*(с|s|with)?\\s*([A-Za-z0-9_]{2,16})");
	private static final Pattern SIEGE = Pattern.compile("(?iu)\\b(на\\s+осаду|na\\s+osadu|осада|osada|siege)\\b\\s*([A-Za-z]{3,12})?");
	private static final Pattern OFFICER = Pattern.compile("(?iu)\\b([A-Za-z][A-Za-z0-9]{2,15})\\s+(офицер|oficer|officer)\\b");
	private static final Pattern KICK = Pattern.compile("(?iu)\\b(кик|kick|выгнать|vygnat|выгоняю|vygonyau)\\s+([A-Za-z][A-Za-z0-9]{2,15})");
	private static final Pattern REPORT = Pattern.compile("(?iu)\\b(отч[её]т|otchet|казна|kazna|report|сколько\\s+в\\s+казне|skolko\\s+v\\s+kazne)\\b");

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
		final List<AiBot> bots = new ArrayList<>(AiClan.bots(clan));
		bots.removeIf(b -> b.getPlayer().isDead() || b.getCombat().isFighting());
		if (bots.isEmpty())
		{
			return;
		}
		bots.sort(Comparator.comparingDouble((AiBot b) -> b.getPersona().traits().sociability() + (RND.nextDouble() * 0.6)).reversed());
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
		final List<AiBot> bots = AiClan.bots(clan);
		final List<AiBot> named = bots.stream().filter(b -> lower.contains(b.getName().toLowerCase(Locale.ROOT))).toList();
		final List<AiBot> answer = new ArrayList<>(named);
		if (answer.isEmpty() && !bots.isEmpty() && (text.contains("?") || (RND.nextDouble() < 0.6)))
		{
			final List<AiBot> pool = new ArrayList<>(bots);
			pool.sort(Comparator.comparingDouble((AiBot b) -> (b.getPersona().affinity(sender.getName()) / 100.0) + b.getPersona().traits().sociability() + (RND.nextDouble() * 0.5)).reversed());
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
			AiClan.promote(s, clan, clan.getClanMember(m.group(1)).getName(), sender.getName());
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
