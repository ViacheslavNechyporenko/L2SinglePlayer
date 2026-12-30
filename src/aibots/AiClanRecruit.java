/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 18.11c, stage 2 (user 17.11 / 18.11): who joins whom - a clanless bot asking a clan, a live player inviting a bot (weight +
 * talk + a 10 % trial), recruiters poaching with adena / gear / help / a rank, cruel clans pressing people to leave or join them,
 * the resistance of the pressed and revenge squads. No core calls besides getters: actions via AiClanCore, AiClanDuty, AiCombat.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.clan.Clan;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Recruiting and pressure (ARCHITECTURE 18zc, stage 2).
 * <ul>
 * <li><b>Asking</b> - a clanless bot (AiClan.joinTick) asks the clan it likes; a chief (leader / officer) takes it by the clan's
 * nature (a greedy clan asks an entry fee into the treasury). A live leader gets a whisper and invites himself.</li>
 * <li><b>A live player invites a bot</b> - the bot weighs (friendship, the clan, its own character); in between it bargains ("give me
 * N adena - then I join") or (10 %) sets a trial (hunt with it in one party for 10 minutes); a refusal is said in a whisper.</li>
 * <li><b>Poaching</b> - the leader and 1-2 sociable recruiters, about once an hour per clan: strong people and missing roles; the offer
 * is adena of the treasury, gear of the clan warehouse, help and protection, or a rank. Loyalty (honor, the leader, kin, merits)
 * against the offer. A poached member is a grievance of his old clan (AiClanWar).</li>
 * <li><b>Pressure</b> - only a clan with a cruel leader: its members talk it over in the clan chat, 1-3 of them hunt the victim
 * (AiClanDuty PRESSURE) with a demand; the victim gives in (leaves and joins them - they stop) or resists by character, calls its
 * clanmates; a stubborn one is left alone after 5-8 failures and respected. Revenge squads go after the offenders of a clanmate.</li>
 * </ul>
 */
final class AiClanRecruit
{
	static final String REVENGE = "revenge:";
	private static final String OFFERED = "offered:";
	private static final String LEFT = "left:";
	/** Core 30.11: when the clan sent its last revenge squad (ms since the epoch). */
	private static final String SQUAD_AT = "squadAt";
	private static final long RECRUIT_GAP_MS = 50 * 60_000L;
	private static final long PRESS_GAP_MS = 40 * 60_000L;
	private static final long TRIAL_MS = 10 * 60_000L;
	private static final Random RND = new Random();
	private static final Pattern AGREE = Pattern.compile("(?iuU)\\b(согласен|согласна|soglasen|soglasna|давай|davai|davaj|ок|ok|ладно|ladno|вступлю|vstuplu|вступаю|vstupayu|vstupaju|принимаю|prinimayu|хочу|ho4u|hochu|го|go|da|да|yes|beru|беру)\\b|^\\s*\\+\\s*$"); // 10.12: UNICODE_CHARACTER_CLASS - since JDK 19 a bare \b is ASCII-only and missed the Cyrillic words.
	/** ADR-0055: said aloud, only the words that cannot be about anything else ("да", "ок", "го" are said for a hundred reasons). */
	private static final Pattern AGREE_ALOUD = Pattern.compile("(?iuU)\\b(согласен|согласна|soglasen|soglasna|вступлю|vstuplu|вступаю|vstupayu|vstupaju)\\b");
	/** ADR-0055: game units - a consent said aloud counts with the recruiter this near (the hearing of the general chat). */
	static final int ALOUD_RANGE = 1250;

	/** A recruiter's offer to a live player, waiting for his "согласен". */
	record Offer(int clanId, String recruiter, String bribe, int amount, int itemObjectId, long until)
	{
	}

	/** What a bot wants from a live player who invited it: a price, or a trial (one party for 10 min). */
	static final class Condition
	{
		final String player;
		final int clanId;
		final long price;
		final long adenaAt;
		final boolean trial;
		long partySince;
		boolean passed;
		final long until = System.currentTimeMillis() + (2 * 3_600_000L);

		Condition(String player, int clanId, long price, long adenaAt, boolean trial)
		{
			this.player = player;
			this.clanId = clanId;
			this.price = price;
			this.adenaAt = adenaAt;
			this.trial = trial;
		}
	}

	/** Pressure of a cruel clan on one person. */
	static final class Press
	{
		final String target;
		final int clanId;
		final long until;
		final boolean toJoin;
		int attempts;
		int refusals;

		Press(String target, int clanId, long until, boolean toJoin)
		{
			this.target = target;
			this.clanId = clanId;
			this.until = until;
			this.toJoin = toJoin;
		}
	}

	private static final Map<String, Offer> OFFERS = new ConcurrentHashMap<>();
	private static final Map<String, Integer> ASKED = new ConcurrentHashMap<>();
	private static final Map<String, Condition> CONDITIONS = new ConcurrentHashMap<>();
	private static final Map<String, Long> HANDLED = new ConcurrentHashMap<>();
	private static final Map<String, Press> PRESS = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> LAST_RECRUIT = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> LAST_PRESS = new ConcurrentHashMap<>();
	private static final Map<String, Long> LAST_CALL = new ConcurrentHashMap<>();
	/** ADR-0108: "clan id>war killer" (lower-case name) -> when the clan was last called against him for a death. */
	private static final Map<String, Long> WAR_CALLS = new ConcurrentHashMap<>();

	private AiClanRecruit()
	{
	}

	private static String key(String name)
	{
		return name.toLowerCase(Locale.ROOT);
	}

	// ---------------------------------------------------------------- asking to join

	/** A clan does not take back for 2 h one who left / was expelled, nor anybody it presses. */
	static boolean openTo(AiClan.State s, String name)
	{
		return ((System.currentTimeMillis() - s.num(LEFT + name, 0)) > 2 * 3_600_000L);
	}

	/**
	 * ADR-0087 (19.12: seven clans of the worlds before, without a character, took the join requests - {@link #askToJoin} returned in
	 * silence): somebody in the clan answers a request - its bot leader, a bot officer, or its live leader who is online. The same
	 * three as in {@link #askToJoin}.
	 */
	static boolean answerable(AiClan.State s, Clan clan)
	{
		if ((s == null) || (clan == null) || (clan.getMembersCount() == 0))
		{
			return false;
		}
		if ((AiClan.bot(AiClanCore.leaderName(clan)) != null) || AiClan.bots(clan).stream().anyMatch(x -> s.isOfficer(x.getName())))
		{
			return true;
		}
		final Player live = AiClanCore.leader(clan);
		return (live != null) && live.isOnline();
	}

	static void askToJoin(AiBot b, AiClan.State s, double score)
	{
		final Clan clan = s.clan();
		final Player p = b.getPlayer();
		if ((clan == null) || (p == null))
		{
			return;
		}
		AiBot chief = AiClan.bot(AiClanCore.leaderName(clan));
		if (chief == null)
		{
			chief = AiClan.bots(clan).stream().filter(x -> s.isOfficer(x.getName())).findFirst().orElse(null);
		}
		if (chief == null)
		{
			final Player live = AiClanCore.leader(clan);
			if ((live != null) && live.isOnline() && (ASKED.get(key(b.getName())) == null))
			{
				ASKED.put(key(b.getName()), clan.getId());
				AiSocial.whisper(p, live, "Возьмёшь меня в клан " + clan.getName() + "? Кинь приглашение — вступлю.");
				b.event("clan", "попросился в клан " + clan.getName() + " у " + live.getName());
			}
			return;
		}
		final double chance = acceptChance(s, clan, chief, b);
		final boolean yes = RND.nextDouble() < chance;
		if (AiDebugLog.on(b.getName()))
		{
			AiDebugLog.log(b.getName(), "CLAN", "asks " + clan.getName() + " (fit " + String.format(Locale.ROOT, "%.2f", score) + "), chief " + chief.getName() + " accepts with " + String.format(Locale.ROOT, "%.2f", chance) + " -> " + (yes ? "YES" : "no"));
		}
		if (!yes)
		{
			b.getPersona().adjust(chief.getName(), -3, -2, "не взял в клан " + clan.getName());
			b.event("clan", chief.getName() + " не взял" + chief.getPersona().g("", "а") + " в клан " + clan.getName());
			return;
		}
		int fee = 0;
		if (s.style == AiClan.Style.GREED)
		{
			fee = AiClanCore.payIn(p, clan, (int) Math.min(200_000, p.getAdena() / 5));
		}
		if (AiClanCore.join(clan, p) == null)
		{
			AiClanLife.onJoined(s, clan, b.getName(), "попросил" + b.getPersona().g("ся", "ась") + ", " + chief.getName() + " принял" + (fee > 0 ? ", взнос " + AiClan.fmt(fee) : ""));
		}
	}

	/**
	 * ADR-0058 (owner quiz 13.12): a pupil who graduated from the academy of {@code s} (the core put him out of the clan) asks back at
	 * once as a full member: a bot leader / officer decides by the usual rules ({@link #askToJoin}); a live leader / officer online
	 * gets a whisper and the bot takes his next invitation (ASKED). No room, a refusal, nobody to ask - the bot is free, the usual
	 * rules of choosing a clan go on. No "the clan does not take back for 2 h" for him.
	 */
	static void askBack(AiBot b, AiClan.State s)
	{
		final Clan clan = s == null ? null : s.clan();
		final Player p = b.getPlayer();
		if ((clan == null) || (p == null) || (p.getClan() != null))
		{
			return;
		}
		if (clan.getSubPledgeMembersCount(0) >= AiClanCore.maxMembers(clan))
		{
			b.event("clan", "в клане " + clan.getName() + " нет мест - вернуться рядовым некуда");
			return;
		}
		final AiBot chief = AiClan.bot(AiClanCore.leaderName(clan)) != null ? AiClan.bot(AiClanCore.leaderName(clan)) : AiClan.bots(clan).stream().filter(x -> s.isOfficer(x.getName())).findFirst().orElse(null);
		if (chief != null)
		{
			askToJoin(b, s, 1);
			return;
		}
		final Player live = liveChief(s, clan);
		if (live == null)
		{
			b.event("clan", "некого попросить вернуться в клан " + clan.getName());
			return;
		}
		ASKED.put(key(b.getName()), clan.getId());
		AiSocial.whisper(p, live, "Я выпустил" + b.getPersona().g("ся", "ась") + " из академии. Возьмёте обратно в клан " + clan.getName() + "? Киньте приглашение — вступлю.");
		b.event("clan", "попросил" + b.getPersona().g("ся", "ась") + " обратно в клан " + clan.getName() + " у " + live.getName());
	}

	/** ADR-0058: a live leader of the clan online, else a live officer online, else {@code null}. */
	private static Player liveChief(AiClan.State s, Clan clan)
	{
		final Player leader = AiClanCore.leader(clan);
		if ((leader != null) && leader.isOnline() && !AiBotManager.getInstance().isBot(leader))
		{
			return leader;
		}
		for (Player o : AiClanCore.online(clan))
		{
			if (s.isOfficer(o.getName()) && o.isOnline() && !AiBotManager.getInstance().isBot(o))
			{
				return o;
			}
		}
		return null;
	}

	/** A chief's yes by the clan's nature, its needs and his feelings. */
	private static double acceptChance(AiClan.State s, Clan clan, AiBot chief, AiBot b)
	{
		final Player p = b.getPlayer();
		final AiPersona.Traits t = b.getPersona().traits();
		double c = switch (s.style)
		{
			case KIND -> 0.85;
			case HONOR -> 0.65 - Math.min(0.4, p.getPkKills() * 0.05);
			case WAR -> 0.5 + (AiGroup.isMystic(p) ? 0 : 0.15) + (t.bravery() * 0.2);
			case CRUEL -> 0.35 + (t.aggression() * 0.4);
			case GREED -> 0.6;
		};
		c += chief.getPersona().affinity(b.getName()) / 200.0;
		if (chief.getPersona().affinity(b.getName()) <= -40)
		{
			c -= 0.5;
		}
		if (needs(clan, p))
		{
			c += 0.2;
		}
		return Math.max(0.02, Math.min(0.97, c));
	}

	/** The clan lacks this one's role (a healer, a buffer, a tank) or it is strong for the clan. */
	private static boolean needs(Clan clan, Player p)
	{
		int healers = 0;
		int buffers = 0;
		int tanks = 0;
		int levels = 0;
		final List<AiBot> bots = AiClan.bots(clan);
		for (AiBot m : bots)
		{
			final Player mp = m.getPlayer();
			healers += AiGroup.isHealer(mp) ? 1 : 0;
			buffers += AiGroup.isBuffer(mp) ? 1 : 0;
			tanks += AiGroup.isTank(mp) ? 1 : 0;
			levels += mp.getLevel();
		}
		final double avg = bots.isEmpty() ? 0 : levels / (double) bots.size();
		return (AiGroup.isHealer(p) && (healers < 2)) || (AiGroup.isBuffer(p) && (buffers < 2)) || (AiGroup.isTank(p) && (tanks < 1)) || (p.getLevel() >= (avg + 3));
	}

	// ---------------------------------------------------------------- a live player invites a bot

	/** The invitation window of a live player came to the bot (polled by AiClanLife.tick). */
	static void answerPlayerInvite(AiBot bot, Player me, Player inviter)
	{
		final String k = key(bot.getName()) + "|" + key(inviter.getName());
		final Long handled = HANDLED.get(k);
		final long now = System.currentTimeMillis();
		if ((handled != null) && ((now - handled) < 20_000))
		{
			return;
		}
		HANDLED.put(k, now);
		final Clan clan = inviter.getClan();
		final AiPersona.Traits t = bot.getPersona().traits();
		final Condition cond = CONDITIONS.get(key(bot.getName()));
		boolean passed = false;
		if ((cond != null) && cond.player.equalsIgnoreCase(inviter.getName()) && (now < cond.until))
		{
			passed = cond.passed || ((cond.price > 0) && (me.getAdena() >= (cond.adenaAt + (cond.price * 0.9))));
		}
		final Integer asked = ASKED.get(key(bot.getName()));
		double will = (bot.getPersona().affinity(inviter.getName()) / 100.0) + (clan.getLevel() * 0.03) + (t.sociability() * 0.3) + (clan.getCastleId() > 0 ? 0.15 : 0) - (AiClan.loner(bot) * 0.3) - (t.greed() * 0.1);
		if (((asked != null) && (asked == clan.getId())) || passed)
		{
			will += 1;
		}
		final boolean trial = (cond == null) && !passed && (RND.nextDouble() < 0.10);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "CLAN", "invitation of " + inviter.getName() + " to " + clan.getName() + ": will " + String.format(Locale.ROOT, "%.2f", will) + (passed ? " (condition met)" : "") + (trial ? " -> TRIAL" : will >= 0.6 ? " -> YES" : will >= 0.3 ? " -> BARGAIN" : " -> no"));
		}
		if (!trial && (will >= 0.6))
		{
			final String why = AiClanCore.answerClanInvite(me, inviter, true);
			if (why == null)
			{
				CONDITIONS.remove(key(bot.getName()));
				ASKED.remove(key(bot.getName()));
				final AiClan.State s = AiClan.ensure(clan);
				final boolean pupil = AiClanCore.isAcademy(me); // ADR-0058 (owner quiz 13.12): the sub-unit of the invitation - maybe the academy.
				if (pupil)
				{
					AiClanLife.academyWatch(bot, me);
				}
				AiClanLife.onJoined(s, clan, bot.getName(), (pupil ? "в академию, " : "") + "позвал " + inviter.getName());
				talk(bot, inviter, "Ты принял" + bot.getPersona().g("", "а") + " приглашение " + inviter.getName() + " в клан " + clan.getName() + ". Скажи ему пару слов по характеру.", "Ладно, я с вами.");
			}
			return;
		}
		AiClanCore.answerClanInvite(me, inviter, false);
		if (trial)
		{
			CONDITIONS.put(key(bot.getName()), new Condition(inviter.getName(), clan.getId(), 0, me.getAdena(), true));
			talk(bot, inviter, inviter.getName() + " зовёт тебя в клан " + clan.getName() + ". Ты не против, но сначала испытание: поохотиться с тобой в одном отряде 10 минут. Скажи это ему.", "Сначала поохоться со мной в одной пати минут десять — посмотрю, какой ты в деле. Потом зови.");
			return;
		}
		if (will >= 0.3)
		{
			final long price = Math.round((me.getLevel() * 5000L * (1 + t.greed())) / 10_000.0) * 10_000;
			CONDITIONS.put(key(bot.getName()), new Condition(inviter.getName(), clan.getId(), price, me.getAdena(), false));
			talk(bot, inviter, inviter.getName() + " зовёт тебя в клан " + clan.getName() + ". Ты сомневаешься и торгуешься: вступишь за " + AiClan.fmt(price) + " адены (пусть передаст обменом и позовёт снова). Скажи это по характеру.", "Вступлю за " + AiClan.fmt(price) + ". Передай обменом — и зови снова.");
			return;
		}
		talk(bot, inviter, inviter.getName() + " зовёт тебя в клан " + clan.getName() + ", но ты не хочешь (по характеру и отношению к нему). Откажи ему коротко, можно с причиной.", "Нет, мне это не нужно.");
	}

	private static void talk(AiBot bot, Player to, String instruction, String fallback)
	{
		final AiLlm llm = AiBotManager.getInstance().llm();
		final Player me = bot.getPlayer();
		if ((llm == null) || (me == null) || !llm.requestOpener(bot, AiLlm.persona(bot, to.getName()), bot.stateForPrompt(), to.getName(), List.of(), instruction + " Это личное сообщение, коротко.", say -> AiSocial.whisper(me, to, (say == null) || say.isBlank() ? fallback : say)))
		{
			if (me != null)
			{
				AiSocial.whisper(me, to, fallback);
			}
		}
	}

	/**
	 * ADR-0055 (pure, harness): is the line a consent to a clan's offer. In a whisper to a bot of that clan - any word of consent
	 * ("да", "ок", "го", "+"); said aloud - only the words that mean nothing else ("согласен", "вступаю").
	 */
	static boolean consent(String text, boolean whisperToClan)
	{
		// The word joins the player at once now - so a refusal that holds a word of consent ("не хочу", "да нет", "давай потом") and a
		// question ("да, а что дадите?") are not a consent: the model answers them as any other line.
		return (text != null) && (text.indexOf('?') < 0) && !NOT_NOW.matcher(text).find() && (whisperToClan ? AGREE : AGREE_ALOUD).matcher(text).find();
	}

	private static final Pattern NOT_NOW = Pattern.compile("(?iuU)\\b(не|нет|неа|ни|никогда|потом|позже|подумаю|отказ\\w*|ne|net|nea|no|not|nope|later|potom|pozhe)\\b");

	/**
	 * ADR-0055 (pure, harness): does a line of the player reach the offer - a whisper to a bot of the offering clan (the recruiter or
	 * any other member), or a line said aloud with the recruiter within {@value #ALOUD_RANGE}.
	 * @param whisperClanId the clan of the bot whispered to, or -1 for a line said aloud
	 * @param recruiterDistance how far the recruiter is from the player, or a negative number if he is not in the world
	 */
	static boolean reaches(int offerClanId, int whisperClanId, double recruiterDistance)
	{
		return whisperClanId >= 0 ? (whisperClanId == offerClanId) : ((recruiterDistance >= 0) && (recruiterDistance <= ALOUD_RANGE));
	}

	/**
	 * A live player's line that may be his "согласен" to a recruiter's offer. ADR-0055 (owner report and quiz 12.12: "the invitation is
	 * not sent, or the confirmation does not work, or it says the offer expired at once; from another location it never works"): his
	 * word is the consent - he is in the clan at once by the code ({@link AiClanCore#invite} with the agreed target), without the
	 * client's invitation window: the core keeps a join request for 15 s only and drops the answer after that without a word, and the
	 * window needs the inviter in the player's sight. The offer lives 2 hours.
	 * @param heardBy the bot whispered to, or {@code null} for a line said aloud
	 * @return {@code true} if handled
	 */
	static boolean onWord(AiBot heardBy, Player sender, String text)
	{
		final Offer o = OFFERS.get(key(sender.getName()));
		if ((o == null) || (System.currentTimeMillis() > o.until()))
		{
			return false;
		}
		final AiBot recruiter = AiClan.bot(o.recruiter());
		final Player rp = recruiter == null ? null : recruiter.getPlayer();
		final Player hp = heardBy == null ? null : heardBy.getPlayer();
		if ((heardBy != null) && (hp == null))
		{
			return false;
		}
		if (!reaches(o.clanId(), hp == null ? -1 : hp.getClanId(), rp == null ? -1 : rp.calculateDistance3D(sender)) || !consent(text, hp != null))
		{
			return false;
		}
		final Player me = hp != null ? hp : rp;
		final Clan clan = AiClanCore.clan(o.clanId());
		if ((clan == null) || (me.getClan() != clan))
		{
			return false; // The clan is gone, or the bot left it meanwhile - the model answers.
		}
		if (sender.getClan() != null)
		{
			AiSocial.whisper(me, sender, sender.getClan() == clan ? "Ты уже с нами." : "Сначала выйди из своего клана, потом пиши.");
			return true;
		}
		final String why = AiClanCore.invite(me, sender, true);
		AiSocial.whisper(me, sender, why == null ? "Добро пожаловать в " + clan.getName() + "." : "Не выходит: " + why);
		if (AiDebugLog.on(me.getName()))
		{
			AiDebugLog.log(me.getName(), "CLAN", "CONSENT of " + sender.getName() + " (" + (hp != null ? "whisper" : "aloud") + ") to the offer of " + o.recruiter() + ": " + (why == null ? "JOINED " + clan.getName() : "refused - " + why));
		}
		return true;
	}

	// ---------------------------------------------------------------- tick: poaching, pressure, paying promised bribes

	static void tick(long now)
	{
		for (AiClan.State s : AiClan.states())
		{
			final Clan clan = s.clan();
			if ((clan == null) || !AiClan.botLed(clan))
			{
				continue;
			}
			LAST_RECRUIT.putIfAbsent(s.id, now - RND.nextInt((int) RECRUIT_GAP_MS)); // Staggered: not every clan at once.
			LAST_PRESS.putIfAbsent(s.id, now - RND.nextInt((int) PRESS_GAP_MS));
			if ((now - LAST_RECRUIT.get(s.id)) > (RECRUIT_GAP_MS + RND.nextInt(1_800_000)))
			{
				LAST_RECRUIT.put(s.id, now);
				poach(s, clan);
			}
			if ((s.style == AiClan.Style.CRUEL) && ((now - LAST_PRESS.getOrDefault(s.id, 0L)) > (PRESS_GAP_MS + RND.nextInt(2_400_000))))
			{
				LAST_PRESS.put(s.id, now);
				press(s, clan);
			}
		}
		// Live players who accepted an offer: the promised bribe.
		for (Map.Entry<String, Offer> e : OFFERS.entrySet())
		{
			final Offer o = e.getValue();
			final Player p = World.getPlayer(e.getKey());
			if ((p != null) && (p.getClanId() == o.clanId()))
			{
				OFFERS.remove(e.getKey());
				payBribe(AiClan.state(o.clanId()), AiClanCore.clan(o.clanId()), p, o.bribe(), o.amount(), o.itemObjectId());
				final AiClan.State s = AiClan.state(o.clanId());
				if (s != null)
				{
					AiClanLife.onJoined(s, AiClanCore.clan(o.clanId()), p.getName(), "переманил " + o.recruiter());
				}
			}
			else if (now > o.until())
			{
				OFFERS.remove(e.getKey());
			}
		}
		PRESS.values().removeIf(pr -> now > pr.until);
	}

	/** One poaching attempt of a clan (user 18.11: leaders and recruiters, ~once an hour). */
	private static void poach(AiClan.State s, Clan clan)
	{
		final List<AiBot> mine = AiClan.bots(clan);
		if (mine.isEmpty() || (clan.getSubPledgeMembersCount(0) >= AiClanCore.maxMembers(clan)))
		{
			return;
		}
		mine.sort(Comparator.comparingDouble((AiBot b) -> (AiClan.isLeader(s, b.getName()) ? 0.3 : 0) + b.getPersona().traits().sociability()).reversed());
		final AiBot recruiter = mine.get(RND.nextInt(Math.min(3, mine.size())));
		Player best = null;
		double bestScore = 0;
		for (Player t : AiClanCore.players())
		{
			if ((t.getClanId() == clan.getId()) || (t.getLevel() < 30) || t.isDead() || ((t.getAllyId() > 0) && (t.getAllyId() == clan.getAllyId())) || (clan.isAtWarWith(t.getClanId())) || ((System.currentTimeMillis() - s.num(OFFERED + t.getName(), 0)) < 6 * 3_600_000L) || AiCraftLab.isLab(t.getName()) || AiCompanion.serving(t.getName()))
			{
				continue; // Companion (09.12, owner quiz): on service she is not recruited.
			}
			if (t.isClanLeader() || AiClanCore.isAcademy(t))
			{
				continue; // ADR-0058 (owner quiz 13.12): a pupil of another clan's academy is not poached.
			}
			final double score = (t.getLevel() / 80.0) + (needs(clan, t) ? 0.3 : 0) + (recruiter.getPersona().affinity(t.getName()) / 100.0) + (t.getClan() == null ? 0.2 : 0) + (RND.nextDouble() * 0.2) + AiSiegeSmith.wanted(clan, t);
			if (score > bestScore)
			{
				bestScore = score;
				best = t;
			}
		}
		if (best == null)
		{
			return;
		}
		s.set(OFFERED + best.getName(), System.currentTimeMillis());
		final String[] offer = offer(s, clan, best);
		final AiBot target = AiClan.bot(best.getName());
		s.log(recruiter.getName() + " зовёт " + best.getName() + " в клан (" + offer[0] + ")");
		if (target == null)
		{
			OFFERS.put(key(best.getName()), new Offer(clan.getId(), recruiter.getName(), offer[1], Integer.parseInt(offer[2]), Integer.parseInt(offer[3]), System.currentTimeMillis() + (2 * 3_600_000L)));
			talk(recruiter, best, "Ты вербуешь " + best.getName() + " (живой человек) в свой клан " + clan.getName() + ". Предложи: " + offer[0] + ". Скажи: если согласен — пусть" + (best.getClan() == null ? "" : " выйдет из клана " + best.getClan().getName() + " и") + " напишет тебе «согласен».", "Иди к нам в " + clan.getName() + ": " + offer[0] + ". Надумаешь — напиши «согласен».");
			return;
		}
		final Clan old = best.getClan();
		final AiClan.State os = old == null ? null : AiClan.state(old.getId());
		final AiPersona.Traits t = target.getPersona().traits();
		final double loyalty = old == null ? 0 : (t.honor() * 0.4) + (target.getPersona().affinity(AiClanCore.leaderName(old)) / 150.0) + (os == null ? 0 : os.merit(target.getName()) / 200.0) + (kinIn(target, old) ? 0.3 : 0) + (os != null && os.isOfficer(target.getName()) ? 0.2 : 0);
		final double value = Double.parseDouble(offer[4]);
		final double will = (AiClan.fit(target, s, clan) - (old == null || os == null ? 0.3 : AiClan.fit(target, os, old))) - loyalty + (value * (0.3 + t.greed())) + ((RND.nextDouble() - 0.5) * 0.3);
		if (AiDebugLog.on(target.getName()))
		{
			AiDebugLog.log(target.getName(), "CLAN", recruiter.getName() + " poaches me to " + clan.getName() + " (" + offer[0] + "): loyalty " + String.format(Locale.ROOT, "%.2f", loyalty) + ", will " + String.format(Locale.ROOT, "%.2f", will) + (will > 0.25 ? " -> GOES" : " -> stays"));
		}
		if (will <= 0.25)
		{
			target.getPersona().remember(recruiter.getName() + " звал" + recruiter.getPersona().g("", "а") + " в клан " + clan.getName() + " (" + offer[0] + "), я отказал" + target.getPersona().g("", "а"), recruiter.getName());
			if ((os != null) && (old != null))
			{
				AiClan.merit(os, target.getName(), 3, "не поддался на переманивание " + clan.getName());
				if (RND.nextBoolean())
				{
					AiClanTalk.event(os, old, target, "Тебя только что пытался переманить " + recruiter.getName() + " в клан " + clan.getName() + " (" + offer[0] + "), а ты отказал" + target.getPersona().g("", "а") + ". Расскажи об этом своему клану.", "Меня звали в " + clan.getName() + " за " + offer[0] + ". Я своих не бросаю.");
				}
			}
			return;
		}
		if ((old != null) && (AiClanCore.remove(old, target.getName(), false) != null))
		{
			return;
		}
		if (os != null)
		{
			os.set(LEFT + target.getName(), System.currentTimeMillis());
			AiClanLife.onLeft(os, target.getName(), "ушёл в клан " + clan.getName());
			AiClanWar.grievance(os, clan.getId(), 10, recruiter.getName() + " переманил " + target.getName());
			final AiBot speaker = AiClanTalk.officerBot(os, old);
			if (speaker != null)
			{
				AiClanTalk.event(os, old, speaker, target.getName() + " только что ушёл из вашего клана в " + clan.getName() + " — его переманили (" + offer[0] + "). Скажи об этом клану по характеру.", target.getName() + " продался " + clan.getName() + ". Запомним.");
			}
		}
		if (AiClanCore.join(clan, target.getPlayer()) == null)
		{
			payBribe(s, clan, target.getPlayer(), offer[1], Integer.parseInt(offer[2]), Integer.parseInt(offer[3]));
			AiClanLife.onJoined(s, clan, target.getName(), "переманил " + recruiter.getName() + ": " + offer[0]);
			AiClan.merit(s, recruiter.getName(), 8, "переманил " + target.getName());
			AiChronicle.note(target.getName(), target.getName() + " перешёл" + target.getPersona().g("", "а") + " в клан " + clan.getName() + (old == null ? "" : " из " + old.getName()) + " (" + offer[0] + ")", 2);
		}
	}

	private static boolean kinIn(AiBot b, Clan clan)
	{
		for (String m : AiClanCore.members(clan))
		{
			if (AiClan.isKin(b.getPersona(), m))
			{
				return true;
			}
		}
		return false;
	}

	/** {words, kind, adena, item object id, value 0..1} of an offer the clan can pay. */
	private static String[] offer(AiClan.State s, Clan clan, Player t)
	{
		final long treasury = AiClanCore.treasury(clan);
		// Gear of the clan warehouse better than his.
		final AiBrain.Profile profile = AiSocial.profile(t);
		final long[] worn = AiSocial.lastingScores(t, profile, null);
		for (Item item : AiClanCore.clanItems(clan))
		{
			final AiData.Gear g = AiData.getGear(item.getId());
			if ((g == null) || g.sealed())
			{
				continue;
			}
			final long score = AiBrain.score(g, profile, t.getLevel());
			final int slot = AiBrain.worstSlot(g.slot(), worn);
			if ((score > 0) && (slot >= 0) && (score > (worn[slot] * 1.1)) && AiBrain.slotOpen(profile, g))
			{
				return new String[]
				{
					"дадим " + g.name(),
					"GEAR",
					"0",
					Integer.toString(item.getObjectId()),
					"0.5"
				};
			}
		}
		if ((treasury >= 300_000) && (s.style != AiClan.Style.HONOR))
		{
			final int amount = (int) Math.min(treasury / 12, t.getLevel() * 8000L);
			return new String[]
			{
				AiClan.fmt(amount) + " адены за переход",
				"ADENA",
				Integer.toString(amount),
				"0",
				Double.toString(Math.min(0.6, amount / 1_000_000.0))
			};
		}
		if (s.officers.size() < Math.max(2, clan.getMembersCount() / 7))
		{
			return new String[]
			{
				"место офицера",
				"RANK",
				"0",
				"0",
				"0.35"
			};
		}
		return new String[]
		{
			"защиту клана и помощь в охоте",
			"HELP",
			"0",
			"0",
			"0.2"
		};
	}

	private static void payBribe(AiClan.State s, Clan clan, Player to, String kind, int amount, int objectId)
	{
		if ((s == null) || (clan == null) || (to == null))
		{
			return;
		}
		switch (kind)
		{
			case "ADENA" ->
			{
				final int paid = AiClanCore.pay(clan, to, amount);
				if (paid > 0)
				{
					s.log("заплатили " + to.getName() + " " + AiClan.fmt(paid) + " за переход");
				}
			}
			case "GEAR" ->
			{
				final Item it = AiClanCore.give(clan, objectId, to);
				if (it != null)
				{
					s.lent.remove(objectId);
					s.log("отдали " + to.getName() + " " + it.getName() + " за переход");
				}
			}
			case "RANK" -> AiClan.promote(s, clan, to.getName(), AiClanCore.leaderName(clan));
			default ->
			{
			}
		}
	}

	// ---------------------------------------------------------------- pressure of a cruel clan

	/** The cruel clan picks a victim in its chat and sends 1-3 hunters (user 18.11: they discuss it themselves). */
	private static void press(AiClan.State s, Clan clan)
	{
		if (PRESS.values().stream().anyMatch(p -> p.clanId == clan.getId()))
		{
			return;
		}
		final List<AiBot> mine = AiClan.bots(clan);
		final List<AiBot> brutes = new ArrayList<>(mine.stream().filter(b -> b.getPersona().traits().aggression() >= 0.5).toList());
		if (brutes.isEmpty())
		{
			return;
		}
		Player victim = null;
		double best = 0;
		final int avg = (int) mine.stream().mapToInt(b -> b.getPlayer().getLevel()).average().orElse(40);
		for (Player t : AiClanCore.players())
		{
			if ((t.getClanId() == clan.getId()) || t.isClanLeader() || (t.getLevel() > (avg + 3)) || (t.getLevel() < (avg - 10)) || ((t.getClanId() > 0) && (clan.isAtWarWith(t.getClanId()) || ((t.getAllyId() > 0) && (t.getAllyId() == clan.getAllyId())))) || PRESS.containsKey(key(t.getName())) || AiCraftLab.isLab(t.getName()) || AiCompanion.serving(t.getName()) || AiClanCore.isAcademy(t))
			{
				continue; // Companion (09.12, owner quiz): on service she is not pressed into a clan. ADR-0058 (owner quiz 13.12): nor a pupil of an academy.
			}
			boolean kin = false;
			for (AiBot b : mine)
			{
				kin |= AiClan.isKin(b.getPersona(), t.getName());
			}
			if (kin)
			{
				continue;
			}
			final double score = ((avg + 3) - t.getLevel()) * 0.05 + (t.getClan() == null ? 0.2 : 0) + (RND.nextDouble() * 0.3) - (AiClan.bot(t.getName()) == null ? 0.3 : 0) + AiSiegeSmith.wanted(clan, t);
			if (score > best)
			{
				best = score;
				victim = t;
			}
		}
		if (victim == null)
		{
			return;
		}
		final AiBot lb = AiClan.bot(AiClanCore.leaderName(clan));
		final double cruelty = lb == null ? 0.6 : lb.getPersona().traits().aggression();
		final long hours = 1 + Math.round(cruelty * 4) + RND.nextInt(2);
		final boolean toJoin = victim.getClan() == null;
		final Press pr = new Press(victim.getName(), clan.getId(), System.currentTimeMillis() + (hours * 3_600_000L), toJoin);
		PRESS.put(key(victim.getName()), pr);
		final String vName = victim.getName();
		final String demand = toJoin ? "вступай к нам в " + clan.getName() + " — и мы отстанем" : "выходи из " + victim.getClan().getName() + " и переходи к нам в " + clan.getName() + " — тогда отстанем";
		s.log("клан решил прижать " + vName + " (" + hours + " ч): " + demand);
		if (lb != null)
		{
			AiClanTalk.event(s, clan, lb, "Ты жестокий глава. Предложи клану прижать " + vName + " (" + (toJoin ? "без клана" : "из клана " + victim.getClan().getName()) + "): гонять его " + hours + " ч., пока не " + (toJoin ? "вступит к вам" : "уйдёт к вам") + ". Скажи это в клан-чат.", "Прижмём " + vName + ". " + hours + " часов не давать ему жизни, пока не " + (toJoin ? "вступит к нам." : "перейдёт к нам."));
		}
		brutes.sort(Comparator.comparingDouble((AiBot b) -> b.getPersona().traits().aggression()).reversed());
		int sent = 0;
		for (AiBot b : brutes)
		{
			if ((sent >= (1 + RND.nextInt(3))) || (b.getPlayer().getLevel() < (victim.getLevel() - 3)))
			{
				continue;
			}
			final AiClanDuty.Duty d = new AiClanDuty.Duty(AiClanDuty.Kind.PRESSURE, vName, "прижимает " + vName + " по решению клана", pr.until, clan.getId());
			d.demand = demand;
			if (AiClanDuty.give(b, d))
			{
				sent++;
				if (sent == 1)
				{
					ThreadPool.schedule(() -> AiClanTalk.event(s, clan, b, "Глава предложил прижать " + vName + ". Ты согласен и берёшься за это сам — скажи в клан-чат по характеру.", "Я займусь. " + vName + " пожалеет."), 9000);
				}
			}
		}
	}

	/** A hunter of a cruel clan said the demand to the victim face to face: the victim gives in or not. */
	static void pressed(AiBot hunter, Player victim, AiClanDuty.Duty d)
	{
		final Press pr = PRESS.get(key(victim.getName()));
		final AiBot vb = AiClan.bot(victim.getName());
		if ((pr == null) || (vb == null))
		{
			return;
		}
		pr.attempts++;
		final AiPersona.Traits t = vb.getPersona().traits();
		final Clan own = victim.getClan();
		final int friends = own == null ? 0 : (int) AiClan.bots(own).stream().filter(b -> b.getPlayer().calculateDistance3D(victim) < 2500).count() - 1;
		// User 18.11: bots a bit sturdier - most hold out and fight back.
		final double give = 0.12 + (pr.attempts * 0.06) - (t.bravery() * 0.25) - (t.honor() * 0.2) - (friends * 0.08) - ((own != null) && kinIn(vb, own) ? 0.2 : 0) - 0.1;
		final Clan theirs = AiClanCore.clan(pr.clanId);
		final AiClan.State ts = AiClan.state(pr.clanId);
		if ((theirs != null) && (ts != null) && (RND.nextDouble() < give))
		{
			final AiClan.State os = own == null ? null : AiClan.state(own.getId());
			if ((own == null) || (AiClanCore.remove(own, victim.getName(), false) == null))
			{
				if (os != null)
				{
					AiClanLife.onLeft(os, victim.getName(), "сломался под давлением " + theirs.getName());
					AiClanWar.grievance(os, theirs.getId(), 15, theirs.getName() + " выдавили " + victim.getName());
				}
				if (AiClanCore.join(theirs, victim) == null)
				{
					AiClanLife.onJoined(ts, theirs, victim.getName(), "сдался под давлением");
					PRESS.remove(key(victim.getName()));
					AiSocial.sayNear(victim, "Ладно, ладно! Ухожу к вам, только отстаньте.");
					AiChronicle.note(victim.getName(), victim.getName() + " не выдержал" + vb.getPersona().g("", "а") + " травли и ушёл" + vb.getPersona().g("", "а") + " в клан " + theirs.getName(), 2);
					for (AiBot b : AiClan.bots(theirs))
					{
						final AiClanDuty.Duty bd = AiClanDuty.of(b);
						if ((bd != null) && bd.target.equalsIgnoreCase(victim.getName()))
						{
							AiClanDuty.end(b, "жертва сдалась");
						}
					}
				}
			}
			return;
		}
		pr.refusals++;
		AiSocial.sayNear(victim, t.bravery() > 0.5 ? "Не дождёшься. Своих не предаю." : "Отстань от меня!");
		if (own != null)
		{
			callClan(vb, hunter.getPlayer(), "на меня давит клан " + (theirs == null ? "" : theirs.getName()));
		}
		final int limit = 5 + (int) Math.round(t.honor() * 3);
		if ((pr.refusals >= limit) && (theirs != null) && (ts != null))
		{
			PRESS.remove(key(victim.getName()));
			ts.log("отстали от " + victim.getName() + " — не сломался после " + pr.refusals + " попыток");
			for (AiBot b : AiClan.bots(theirs))
			{
				final AiClanDuty.Duty bd = AiClanDuty.of(b);
				if ((bd != null) && bd.target.equalsIgnoreCase(victim.getName()))
				{
					AiClanDuty.end(b, "жертва не сдалась - отстали");
				}
				b.getPersona().adjust(victim.getName(), 10, 5, "не сломался, уважаю");
			}
			final AiBot lb = AiClan.bot(AiClanCore.leaderName(theirs));
			if (lb != null)
			{
				AiClanTalk.event(ts, theirs, lb, victim.getName() + " так и не сломался после " + pr.refusals + " попыток. Скажи клану, что отстаёте от него, и что упрямство заслуживает уважения.", "Отстаём от " + victim.getName() + ". Крепкий орешек, уважаю.");
			}
			AiChronicle.note(victim.getName(), victim.getName() + " выстоял" + vb.getPersona().g("", "а") + " против травли клана " + theirs.getName(), 2);
		}
	}

	/**
	 * A pressed or attacked member calls its clanmates (and friends) - those who are willing come (AiClanDuty HELP).
	 * @return {@code true} if the call went out ({@code false} - the member called a moment ago, or has nobody to call)
	 */
	static boolean callClan(AiBot victim, Player enemy, String why)
	{
		final long now = System.currentTimeMillis();
		final Long last = LAST_CALL.get(key(victim.getName()));
		if ((last != null) && ((now - last) < 180_000))
		{
			return false;
		}
		LAST_CALL.put(key(victim.getName()), now);
		final Player vp = victim.getPlayer();
		if ((vp == null) || (enemy == null) || (vp.getClan() == null) || AiCraftLab.isLabClan(vp.getClanId()) || AiCombat.own(vp, enemy))
		{
			return false; // Core 26.11c: the craft lab calls nobody; nobody is called against his own side.
		}
		final AiClan.State s = AiClan.stateOf(vp);
		AiSocial.say(vp, ChatType.CLAN, "Помогите! " + enemy.getName() + " — " + why + ". Я у " + victim.placeName() + ".");
		int coming = 0;
		for (AiBot b : AiClan.bots(vp.getClan()))
		{
			if ((b == victim) || (coming >= 3) || AiClanDuty.busy(b) || b.getCombat().isFighting())
			{
				continue;
			}
			final AiPersona.Traits t = b.getPersona().traits();
			final double will = (t.honor() * 0.4) + (t.bravery() * 0.35) + (b.getPersona().affinity(victim.getName()) / 200.0) + (AiClan.isKin(b.getPersona(), victim.getName()) ? 0.3 : 0) - (Math.max(0, enemy.getLevel() - b.getPlayer().getLevel()) * 0.04);
			if ((will >= 0.5) && AiClanDuty.give(b, new AiClanDuty.Duty(AiClanDuty.Kind.HELP, enemy.getName(), "идёт на помощь " + victim.getName() + " против " + enemy.getName(), System.currentTimeMillis() + 900_000, vp.getClanId())))
			{
				coming++;
				if (s != null)
				{
					AiClan.merit(s, b.getName(), 3, "пошёл на помощь " + victim.getName());
				}
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- revenge

	/**
	 * ADR-0108 (owner quiz 24.12, round 3; pure, harness): the clan answers this war killer now - at most once in
	 * AiConflict.WAR_ENGAGE_GAP_MS per pair "clan - killer". Marks the pair when it does.
	 * @param calls the pair -> the last answer
	 */
	static synchronized boolean takeWarCall(Map<String, Long> calls, String pair, long now)
	{
		final Long at = calls.get(pair);
		if ((at != null) && ((now - at) < AiConflict.WAR_ENGAGE_GAP_MS))
		{
			return false;
		}
		if (calls.size() > 1000)
		{
			calls.values().removeIf(t -> (now - t) >= AiConflict.WAR_ENGAGE_GAP_MS);
		}
		calls.put(pair, now);
		return true;
	}

	/** ADR-0108 (owner quiz 24.12, round 3): a member killed by a war enemy, a bot or a living player alike - its free clanmates are called against him. */
	private static void answerWarDeath(AiBot victim, Player killer, Clan clan)
	{
		final long now = System.currentTimeMillis();
		final String pair = clan.getId() + ">" + key(killer.getName());
		if (takeWarCall(WAR_CALLS, pair, now) && !callClan(victim, killer, "враг по вару, я уже лежу"))
		{
			WAR_CALLS.remove(pair, now); // The fallen called a moment ago (in the fight itself) - the next death may call.
		}
	}

	/** A bot of a clan was killed by a player (AiBotManager.onCreatureDeath): a grievance; maybe a revenge squad. */
	static void onMemberKilled(AiBot victim, Player killer)
	{
		final Player vp = victim.getPlayer();
		if ((vp == null) || (killer == null) || (vp.getClan() == null) || (killer.getClanId() == vp.getClanId()) || ((killer.getAllyId() > 0) && (killer.getAllyId() == vp.getAllyId())) || vp.isInDuel() || AiCraftLab.isLabClan(vp.getClanId()) || AiCraftLab.isLabClan(killer.getClanId()))
		{
			return; // Core 26.11c: no revenge of the craft lab, and none on it (it is out of the clans' life).
		}
		final Clan clan = vp.getClan();
		final AiClan.State s = AiClan.stateOf(vp);
		if (s == null)
		{
			return;
		}
		// ADR-0058 (owner quiz 13.12): a death with an academy pupil on either side is no war death - the core does not count it.
		final boolean war = clan.isAtWarWith(killer.getClanId()) && !AiClanCore.isAcademy(vp) && !AiClanCore.isAcademy(killer);
		if (killer.getClanId() > 0)
		{
			// Core 30.11 (user quiz 30.11): a death in a fight over a hunting place weighs half - three of them are not a war yet.
			AiClanWar.grievance(s, killer.getClanId(), war ? 0 : AiRival.enemies(vp, killer) ? 3 : 6, killer.getName() + " убил " + victim.getName());
		}
		if (war || AiSiege.busy(victim))
		{
			if (!AiSiege.busy(victim) && AiClanCore.warFoes(vp, killer))
			{
				// ADR-0108 (owner quiz 24.12, round 3): the clan answers a war killer (was: not at all). A mutual war only - in a one-sided
				// one the killer is "white" for the clanmates (AiCombat.white) and AiConflict.onKilled signs the truce.
				answerWarDeath(victim, killer, clan);
			}
			return; // A war death - the war's own count; a siege - the siege.
		}
		if (AiRival.enemies(vp, killer))
		{
			return; // Core 04.12 (user quiz 04.12): a fight over a place - the fallen calls its free clanmates itself (AiFeud).
		}
		// Core 30.11 (user quiz 30.11): a clan mostly below Lv 70 / A-grade sends a revenge squad at most once an hour.
		final long squadNow = System.currentTimeMillis();
		if (AiConflict.weakClan(clan) && ((squadNow - s.num(SQUAD_AT, 0)) < AiConflict.SQUAD_GAP_MS))
		{
			return;
		}
		double chance = 0.35 + ((s.style == AiClan.Style.WAR) || (s.style == AiClan.Style.CRUEL) ? 0.2 : 0) + (s.isOfficer(victim.getName()) ? 0.2 : 0);
		if (PRESS.containsKey(key(victim.getName())))
		{
			chance += 0.25;
		}
		if (RND.nextDouble() > chance)
		{
			return;
		}
		final List<AiBot> squad = new ArrayList<>();
		for (AiBot b : AiClan.bots(clan))
		{
			if ((b != victim) && (squad.size() < 4) && !AiClanDuty.busy(b) && !AiConflict.yields(b, killer) && (b.getPlayer().getLevel() >= (killer.getLevel() - 5)) && (((b.getPersona().traits().aggression() + b.getPersona().traits().bravery()) / 2) + (AiClan.isKin(b.getPersona(), victim.getName()) ? 0.3 : 0) >= 0.5))
			{
				squad.add(b);
			}
		}
		// User 18.11: sometimes clanless friends of the victim join the squad.
		for (AiBot b : AiBotManager.getInstance().getBots())
		{
			if ((squad.size() < 5) && (b.getPlayer() != null) && (b.getPlayer().getClan() == null) && (b.getPersona().affinity(victim.getName()) >= 40) && (b.getPlayer().getLevel() >= (killer.getLevel() - 5)) && !AiClanDuty.busy(b) && !AiCompanion.serving(b)) // Companion (09.12, owner quiz): on service she joins no revenge squad.
			{
				squad.add(b);
			}
		}
		if (squad.size() < 2)
		{
			return;
		}
		final long until = System.currentTimeMillis() + 3_600_000L;
		int sent = 0;
		for (AiBot b : squad)
		{
			if (AiClanDuty.give(b, new AiClanDuty.Duty(AiClanDuty.Kind.REVENGE, killer.getName(), "мстит " + killer.getName() + " за " + victim.getName(), until, clan.getId())))
			{
				sent++;
			}
		}
		if (sent > 0)
		{
			s.set(SQUAD_AT, squadNow);
			s.log("отряд мести (" + sent + ") идёт за " + killer.getName() + " — он убил " + victim.getName());
			AiClanTalk.event(s, clan, squad.get(0), killer.getName() + " убил твоего соклана " + victim.getName() + ". Ты собираешь отряд мести (" + sent + " человек) — скажи это клану, по характеру.", killer.getName() + " убил " + victim.getName() + ". Идём мстить, кто со мной — за мной.");
		}
	}

	/** A bot killed a player: the end of a revenge / help duty, merits. */
	static void onKill(AiBot killer, Player victim)
	{
		final AiClanDuty.Duty d = AiClanDuty.of(killer);
		if ((d == null) || !d.target.equalsIgnoreCase(victim.getName()))
		{
			return;
		}
		final AiClan.State s = AiClan.state(d.clanId);
		if (s != null)
		{
			if (d.kind == AiClanDuty.Kind.REVENGE)
			{
				AiClan.merit(s, killer.getName(), 15, "отомстил " + victim.getName());
				s.set(REVENGE + killer.getName(), s.num(REVENGE + killer.getName(), 0) + 1);
				AiChronicle.note(killer.getName(), killer.getName() + " отомстил" + killer.getPersona().g("", "а") + " " + victim.getName() + " за соклана", 2);
			}
			else if (d.kind == AiClanDuty.Kind.HELP)
			{
				AiClan.merit(s, killer.getName(), 8, "отбил соклана у " + victim.getName());
			}
		}
		if (d.kind != AiClanDuty.Kind.PRESSURE)
		{
			AiClanDuty.end(killer, "цель убита");
		}
	}

	/** User 18.11: a pressed bot or one with clanmates near is braver (AiCombat.decide). */
	static double courageBonus(Player me, Player enemy)
	{
		double bonus = 0;
		if (PRESS.containsKey(key(me.getName())))
		{
			bonus += 0.12;
		}
		if ((me.getClanId() > 0) && (enemy.getClanId() > 0) && (me.getClan() != null) && me.getClan().isAtWarWith(enemy.getClanId()) && !AiClanCore.isAcademy(me) && !AiClanCore.isAcademy(enemy))
		{
			// ADR-0058 (owner quiz 13.12): an academy pupil on either side is out of the war (Player#onKillUpdatePvPKarma).
			bonus += 0.15;
		}
		if (me.getClan() != null)
		{
			int near = 0;
			for (Player p : AiClanCore.online(me.getClan()))
			{
				if ((p != me) && !p.isDead() && (p.calculateDistance3D(me) < 1500))
				{
					near++;
				}
			}
			bonus += Math.min(0.3, near * 0.1);
		}
		return bonus;
	}

	// ---------------------------------------------------------------- the bot's own ticks

	/** Duties (pressure, revenge, help, war hunters) drive the bot. */
	static boolean botTick(AiBot bot, Player p)
	{
		return AiClanDuty.tick(bot, p);
	}

	/** A trial of a live player: one party for 10 minutes. */
	static void slowTick(AiBot bot, Player p)
	{
		final Condition c = CONDITIONS.get(key(bot.getName()));
		if ((c == null) || !c.trial || c.passed)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		if (now > c.until)
		{
			CONDITIONS.remove(key(bot.getName()));
			return;
		}
		final boolean together = p.isInParty() && p.getParty().getMembers().stream().anyMatch(m -> m.getName().equalsIgnoreCase(c.player));
		if (!together)
		{
			c.partySince = 0;
			return;
		}
		if (c.partySince == 0)
		{
			c.partySince = now;
		}
		else if ((now - c.partySince) >= TRIAL_MS)
		{
			c.passed = true;
			final Player pl = World.getPlayer(c.player);
			if (pl != null)
			{
				talk(bot, pl, pl.getName() + " прошёл твоё испытание (10 минут охоты в одном отряде). Скажи ему, что он достоин и пусть снова кинет приглашение в клан.", "Ладно, ты в деле не подвёл. Кидай приглашение снова.");
			}
		}
	}
}
