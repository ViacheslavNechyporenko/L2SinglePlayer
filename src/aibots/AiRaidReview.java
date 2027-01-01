/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0091 (owner 21.12: "let them analyse the fight with the raid boss itself, discuss what went wrong and what to improve, not just die
 * and come back"): the record of a raid fight, its causes, the clan's plan for the next try and the talk about it. No core calls: getters
 * of Player / Npc and World.getVisibleObjectsInRange (reading only); the raid itself is AiRaid.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * A raid fight is looked at every {@value #LOOK_MS} ms ({@link #look}): who the boss and its guards hit, who died when and by whom, the
 * healers' mana, how far the boss came down. After it ({@link #finish}):
 * <ol>
 * <li>the code finds the causes by the numbers ({@link #causes}) and the changes for them ({@link #fixes});</li>
 * <li>the model (the cloud tutor when it is on, else the local one) reads the same record, names the main cause, writes the talk of those
 * who were there and may add changes of the closed list ({@link Fix}); no model - the talk is made by the code;</li>
 * <li>the clan's plan against THIS boss ({@link Plan}) is kept in {@code data/aibots/raid_lessons.json} and used at the next try: the squad
 * (AiRaid.compose), the start (mana), the wait for the tank, guards or boss first, the retreat, how much stronger the squad should be;</li>
 * <li>a change that made the next try clearly worse is taken back ({@link #worse}).</li>
 * </ol>
 * No boss is ever closed for a clan (owner 13.12): "too strong" only puts the other bosses first until the squad has grown.
 */
final class AiRaidReview
{
	private static final Logger LOGGER = Logger.getLogger(AiRaidReview.class.getName());
	static final Path FILE = Path.of("data", "aibots", "raid_lessons.json");
	static final long LOOK_MS = 1500;
	/** The guards are looked for this far from the boss (as AiRaid.firstTarget). */
	private static final int RANGE = 1500;
	/** With this much of the boss left (percent) the raid does not retreat - it is nearly done. */
	static final int FINISH_PCT = 25;
	/** A try is worse than the one before when the boss kept this much more of its HP (percent). */
	static final int WORSE_PCT = 15;
	/** The mana of the healers is waited for at the start at most this long over the buffs (ms). */
	static final long MANA_WAIT_MS = 90_000;
	/** ADR-0118 (user 25.12: "90 %"; run 25.12: 6 healers of 12 began below half): every raid starts with this much mana of its healers (percent). */
	static final int START_MANA = 90;
	/** The first line of the talk, and the gap between the lines (ms). */
	private static final int TALK_FIRST_MS = 9000;
	private static final int TALK_GAP_MS = 7000;
	/** The local model is asked again while it is busy: this often, this many times; then the code's own words. */
	private static final int MODEL_RETRY_MS = 20_000;
	private static final int MODEL_TRIES = 15;

	/**
	 * The clan's plan against one boss.
	 * @param healers healers wanted in a squad (1..3)
	 * @param tanks tanks wanted (1..2): the second one holds the guards
	 * @param waitMs the damage waits this long after the tank's first hit (ms)
	 * @param manaPct the healers' mana the start waits for (percent, {@value #START_MANA} at least)
	 * @param retreatDead this many dead - the raid retreats (0 - half of the raid)
	 * @param margin the squad should be this many levels stronger than at the failure (0..4)
	 * @param bossFirst the damage takes the boss first, not its guards
	 */
	record Plan(int healers, int tanks, int waitMs, int manaPct, int retreatDead, int margin, boolean bossFirst)
	{
	}

	/** Without a lesson: as the raids went before (2 healers wanted, a tank, 4 seconds, the guards first). */
	static final Plan BASE = new Plan(2, 1, 4000, START_MANA, 0, 0, false);

	/** What the record shows; the words - for the talk and the models. */
	enum Cause
	{
		GUARDS_LOOSE("охрану никто не держал, она била магов и хилов"),
		BOSS_LOOSE("босс срывался с танка"),
		HEALERS_FELL("хилы погибли одними из первых"),
		NO_MANA("у хилов кончилась мана"),
		LOW_DAMAGE("не хватило урона"),
		CRUSHED("босс с охраной сильно выше нас по силам"),
		LATE_RETREAT("поздно отступили, легли почти все");

		final String words;

		Cause(String words)
		{
			this.words = words;
		}
	}

	/** The closed list of changes - the models choose from it too. */
	enum Fix
	{
		SECOND_TANK("второй танк держит охрану"),
		MORE_HEALERS("берём больше хилов"),
		WAIT_TANK("бьём позже, когда танк уже держит"),
		FULL_MANA("начинаем с полной маной у хилов"),
		RETREAT_EARLY("отступаем раньше"),
		FIGHT_ON("не отступаем так рано"),
		GUARDS_FIRST("сначала все бьём охрану"),
		BOSS_FIRST("бьём сразу босса, охрану держит танк"),
		STRONGER_SQUAD("идём, когда подрастём и оденемся"),
		KEEP("план прежний");

		final String words;

		Fix(String words)
		{
			this.words = words;
		}
	}

	/** One member in the record. */
	private static final class Mark
	{
		final AiRaid.Role role;
		final int level;
		boolean dead;
		/** Seconds of the fight at its first death, -1 - alive. */
		int diedAt = -1;
		String killers = "";
		String around = "";

		Mark(AiRaid.Role role, int level)
		{
			this.role = role;
			this.level = level;
		}
	}

	/** The record of one fight (a field of AiRaid.Raid); guarded by itself. */
	static final class Fight
	{
		long since;
		long lookedAt;
		double bossPct = 100;
		int guards;
		int guardsLeft;
		int bossLooks;
		int bossOnTank;
		int guardLooks;
		int guardsOnSoft;
		int manaOutAt = -1;
		final Map<String, Mark> marks = new LinkedHashMap<>();
	}

	/**
	 * The numbers of a fight (pure).
	 * @param bossPct the lowest HP of the boss, percent
	 * @param tankPct how often the boss hit the tank, percent (-1 - not seen)
	 * @param softPct how often a guard hit a healer, a buffer or a mage, percent (-1 - no guards seen on anybody)
	 * @param healersEarly healers among the first three dead
	 * @param manaOutAt seconds of the fight when a healer had under 10 % MP, -1 - never
	 */
	record Facts(int size, int dead, int seconds, int bossPct, int guards, int guardsLeft, int tankPct, int softPct, int healersEarly, int manaOutAt)
	{
	}

	/** What the clan knows about one boss. */
	private static final class Entry
	{
		Plan plan = BASE;
		/** The plan before the last changes ({@code null} - nothing to take back). */
		Plan before;
		int tries;
		int wins;
		int lastPct = -1;
		double avg;
		/** ADR-1011: the members of the raid at the last try. */
		int size;
		String lesson = "";
		long at;
	}

	/** "clanId:bossId" -> what the clan knows. Guarded by itself. */
	private static final Map<String, Entry> LESSONS = new TreeMap<>();
	private static boolean _loaded;

	private AiRaidReview()
	{
	}

	// ---------------------------------------------------------------- the rules (pure)

	static Set<Cause> causes(Facts f)
	{
		final Set<Cause> out = EnumSet.noneOf(Cause.class);
		if ((f.softPct() >= 40) && (f.guards() > 0))
		{
			out.add(Cause.GUARDS_LOOSE);
		}
		if ((f.tankPct() >= 0) && (f.tankPct() < 60))
		{
			out.add(Cause.BOSS_LOOSE);
		}
		if (f.healersEarly() > 0)
		{
			out.add(Cause.HEALERS_FELL);
		}
		if (f.manaOutAt() >= 0)
		{
			out.add(Cause.NO_MANA);
		}
		if (((f.dead() * 2) >= f.size()) && (f.seconds() <= 75) && (f.bossPct() > 60))
		{
			out.add(Cause.CRUSHED);
		}
		else if ((f.seconds() > 120) && (f.bossPct() > 50))
		{
			out.add(Cause.LOW_DAMAGE);
		}
		if ((f.dead() * 4) >= (f.size() * 3))
		{
			out.add(Cause.LATE_RETREAT);
		}
		return out;
	}

	static Set<Fix> fixes(Set<Cause> causes)
	{
		final Set<Fix> out = new LinkedHashSet<>();
		for (Cause c : causes)
		{
			switch (c)
			{
				case GUARDS_LOOSE -> out.addAll(List.of(Fix.SECOND_TANK, Fix.GUARDS_FIRST, Fix.WAIT_TANK));
				case BOSS_LOOSE -> out.add(Fix.WAIT_TANK);
				case HEALERS_FELL -> out.add(Fix.MORE_HEALERS);
				case NO_MANA -> out.add(Fix.FULL_MANA);
				case LOW_DAMAGE, CRUSHED -> out.add(Fix.STRONGER_SQUAD);
				case LATE_RETREAT -> out.add(Fix.RETREAT_EARLY);
			}
		}
		if (out.isEmpty())
		{
			out.add(Fix.KEEP);
		}
		return out;
	}

	/** The plan with the changes, every number held in its bounds. */
	static Plan change(Plan p, Set<Fix> fixes, int size)
	{
		int healers = p.healers();
		int tanks = p.tanks();
		int wait = p.waitMs();
		int mana = p.manaPct();
		int retreat = p.retreatDead();
		int margin = p.margin();
		boolean bossFirst = p.bossFirst();
		for (Fix f : fixes)
		{
			switch (f)
			{
				case SECOND_TANK -> tanks++;
				case MORE_HEALERS -> healers++;
				case WAIT_TANK -> wait += 3000;
				case FULL_MANA -> mana = START_MANA;
				case RETREAT_EARLY -> retreat = retreat == 0 ? 4 : retreat - 1;
				case FIGHT_ON -> retreat = retreat == 0 ? 6 : retreat + 1;
				case GUARDS_FIRST -> bossFirst = false;
				case BOSS_FIRST -> bossFirst = true;
				case STRONGER_SQUAD -> margin++;
				case KEEP ->
				{
					// The same plan.
				}
			}
		}
		return new Plan(clamp(healers, 1, 3), clamp(tanks, 1, 2), clamp(wait, 4000, 13_000), clamp(mana, START_MANA, 100), retreat == 0 ? 0 : clamp(retreat, 3, Math.max(4, size - 2)), clamp(margin, 0, 4), bossFirst);
	}

	private static int clamp(int v, int min, int max)
	{
		return Math.max(min, Math.min(max, v));
	}

	/** The last changes made it worse: the boss kept clearly more of its HP than at the try before them. */
	static boolean worse(int lastPct, int pct)
	{
		return (lastPct >= 0) && (pct > (lastPct + WORSE_PCT));
	}

	/** Enough dead to leave: the plan's number, else half of the raid; not when the boss is nearly done. */
	static boolean retreats(Plan p, int dead, int size, double bossPct)
	{
		return (bossPct > FINISH_PCT) && (size > 2) && (dead >= (p.retreatDead() > 0 ? p.retreatDead() : (size + 1) / 2));
	}

	/** What a boss gets on top of its score at the choice (AiRaid.candidates, the lower the better) until the squad has grown by the margin. */
	static double penalty(Plan p, double avgThen, double avgNow)
	{
		return (p.margin() > 0) && (avgNow < (avgThen + p.margin())) ? 4 + p.margin() : 0;
	}

	// ---------------------------------------------------------------- what the raid asks

	static Plan plan(int clanId, int bossId)
	{
		synchronized (LESSONS)
		{
			load();
			final Entry e = LESSONS.get(key(clanId, bossId));
			return e == null ? start(bossId) : e.plan;
		}
	}

	/**
	 * ADR-1005 (owner's quiz 28.12: "a plan that worked becomes the starting one for every clan against this boss; then the clan
	 * corrects it by its own lessons"): what a clan with no lesson of its own starts from - the plan of the released textbook
	 * for the boss, else {@link #BASE}.
	 */
	static Plan start(int bossId)
	{
		final AiTextbook.Raid r = AiTextbook.raid(bossId);
		return r == null ? BASE : new Plan(r.healers(), r.tanks(), r.waitMs(), r.manaPct(), r.retreatDead(), r.margin(), r.bossFirst());
	}

	/** ADR-1005: the plan a clan won with goes into the draft of the textbook - the owner's button releases it to all the clans. */
	static void learned(int bossId, Plan won, String from)
	{
		AiTextbook.setRaid(bossId, new AiTextbook.Raid(won.healers(), won.tanks(), won.waitMs(), won.manaPct(), won.retreatDead(), won.margin(), won.bossFirst(), from));
	}

	/** ADR-1011 (owner quiz 01.01.2027): the boss kept over 80 % at the clan's last try and the squad has not grown since - AiRaidGather.postponed. */
	static boolean postponed(int clanId, int bossId, double avg, int size)
	{
		synchronized (LESSONS)
		{
			load();
			final Entry e = LESSONS.get(key(clanId, bossId));
			return (e != null) && (e.wins == 0) && AiRaidGather.postponed(e.lastPct, e.avg, avg, e.size, size);
		}
	}

	static double penalty(int clanId, int bossId, double avg)
	{
		synchronized (LESSONS)
		{
			load();
			final Entry e = LESSONS.get(key(clanId, bossId));
			return e == null ? 0 : penalty(e.plan, e.avg, avg);
		}
	}

	/** What the last try taught, for the start of the fight; "" - nothing. */
	static String note(int clanId, int bossId)
	{
		synchronized (LESSONS)
		{
			load();
			final Entry e = LESSONS.get(key(clanId, bossId));
			return (e == null) || e.lesson.isEmpty() ? "" : " Урок прошлого боя: " + e.lesson;
		}
	}

	private static String key(int clanId, int bossId)
	{
		return clanId + ":" + bossId;
	}

	/** The start waits for the mana of the healers (the plan's percent), {@value #MANA_WAIT_MS} ms at most over the buffs. */
	static boolean waitsForMana(AiRaid.Raid r, List<AiBot> members, long overMs)
	{
		final int pct = plan(r.clanId, r.bossId).manaPct();
		if ((pct <= 0) || (overMs > MANA_WAIT_MS))
		{
			return false;
		}
		for (AiBot b : members)
		{
			final Player p = b.getPlayer();
			if ((r.roles.get(b.getName()) == AiRaid.Role.HEALER) && !p.isDead() && ((p.getCurrentMp() * 100) < (p.getMaxMp() * (double) pct)))
			{
				return true;
			}
		}
		return false;
	}

	/** ADR-0118: a healer sits before the fight - not full enough and nobody fights it. */
	static boolean rests(double mp, double maxMp, boolean inCombat)
	{
		return !inCombat && ((mp * 100) < (maxMp * START_MANA));
	}

	static boolean guard(Monster m, Npc boss)
	{
		return !m.isDead() && (m != boss) && (m.getLeader() == boss);
	}

	// ---------------------------------------------------------------- the record

	/**
	 * A look at the fight (from the tick of any member, at most once in {@value #LOOK_MS} ms).
	 * @return why the raid retreats now, {@code null} - it fights on
	 */
	static String look(AiRaid.Raid r, Npc boss)
	{
		final long now = System.currentTimeMillis();
		final Fight f = r.fight;
		synchronized (f)
		{
			if ((now - f.lookedAt) < LOOK_MS)
			{
				return null;
			}
			f.lookedAt = now;
			if (f.since == 0)
			{
				f.since = now;
			}
			final int second = (int) ((now - f.since) / 1000);
			f.bossPct = Math.min(f.bossPct, boss.getCurrentHpPercent());
			final Map<String, List<String>> on = new LinkedHashMap<>();
			final Creature hit = AiBot.victimOf(boss);
			if ((hit != null) && hit.isPlayer())
			{
				f.bossLooks++;
				f.bossOnTank += r.roles.get(hit.getName()) == AiRaid.Role.TANK ? 1 : 0;
				on.computeIfAbsent(hit.getName(), k -> new ArrayList<>()).add(boss.getName());
			}
			int guards = 0;
			for (Monster m : World.getVisibleObjectsInRange(boss, Monster.class, RANGE))
			{
				if (!guard(m, boss))
				{
					continue;
				}
				guards++;
				final Creature v = AiBot.victimOf(m);
				if ((v == null) || !v.isPlayer())
				{
					continue;
				}
				f.guardLooks++;
				final AiRaid.Role role = r.roles.get(v.getName());
				f.guardsOnSoft += (role == AiRaid.Role.HEALER) || (role == AiRaid.Role.BUFFER) || AiGroup.isMystic(v.asPlayer()) ? 1 : 0;
				on.computeIfAbsent(v.getName(), k -> new ArrayList<>()).add(m.getName());
			}
			f.guards = Math.max(f.guards, guards);
			f.guardsLeft = guards;
			int dead = 0;
			for (AiBot b : AiRaid.members(r))
			{
				final Player p = b.getPlayer();
				final Mark m = f.marks.computeIfAbsent(b.getName(), k -> new Mark(r.roles.getOrDefault(k, AiRaid.Role.DD), p.getLevel()));
				if (p.isDead())
				{
					dead++;
					if (!m.dead && (m.diedAt < 0))
					{
						m.diedAt = second;
						m.killers = m.around;
					}
					m.dead = true;
					continue;
				}
				m.dead = false;
				final List<String> hitters = on.get(b.getName());
				if (hitters != null)
				{
					m.around = brief(hitters);
				}
				if ((m.role == AiRaid.Role.HEALER) && (f.manaOutAt < 0) && ((p.getCurrentMp() * 10) < p.getMaxMp()))
				{
					f.manaOutAt = second;
				}
			}
			final int size = r.roles.size();
			return (r.epicId == 0) && retreats(plan(r.clanId, r.bossId), dead, size, boss.getCurrentHpPercent()) ? "отступили: погибли " + dead + " из " + size + ", у владыки осталось " + (int) boss.getCurrentHpPercent() + "% HP" : null;
		}
	}

	private static String brief(List<String> names)
	{
		final Map<String, Integer> n = new LinkedHashMap<>();
		names.forEach(x -> n.merge(x, 1, Integer::sum));
		final StringBuilder sb = new StringBuilder();
		n.forEach((k, v) -> sb.append(sb.length() > 0 ? ", " : "").append(k).append(v > 1 ? " x" + v : ""));
		return sb.toString();
	}

	private static Facts facts(Fight f, int size)
	{
		synchronized (f)
		{
			final List<Mark> dead = new ArrayList<>(f.marks.values());
			dead.removeIf(m -> m.diedAt < 0);
			dead.sort((a, b) -> Integer.compare(a.diedAt, b.diedAt));
			int early = 0;
			for (int i = 0; i < Math.min(3, dead.size()); i++)
			{
				early += dead.get(i).role == AiRaid.Role.HEALER ? 1 : 0;
			}
			return new Facts(size, dead.size(), (int) ((f.lookedAt - f.since) / 1000), (int) f.bossPct, f.guards, f.guardsLeft, f.bossLooks < 3 ? -1 : (f.bossOnTank * 100) / f.bossLooks, f.guardLooks < 3 ? -1 : (f.guardsOnSoft * 100) / f.guardLooks, early, f.manaOutAt);
		}
	}

	/** The record as text (Russian, for the models). */
	private static String text(AiRaid.Raid r, Facts f, Plan plan, String why)
	{
		final StringBuilder sb = new StringBuilder("Владыка ").append(r.bossName).append(", ").append(r.bossLevel).append(" ур., охраны ").append(f.guards()).append(" (в конце живы ").append(f.guardsLeft()).append(").\nОтряд ").append(f.size()).append(", бой ").append(f.seconds()).append(" с, погибли ").append(f.dead()).append(", у владыки осталось ").append(f.bossPct()).append("% HP. Итог: ").append(why).append(".\n");
		sb.append("Владыка бил танка: ").append(f.tankPct() < 0 ? "не видно" : f.tankPct() + "% времени").append(". Охрана била хилов, бафферов и магов: ").append(f.softPct() < 0 ? "не видно" : f.softPct() + "% времени").append(". Мана хилов кончилась: ").append(f.manaOutAt() < 0 ? "нет" : "на " + f.manaOutAt() + " с").append(".\nСостав:");
		synchronized (r.fight)
		{
			for (Map.Entry<String, Mark> e : r.fight.marks.entrySet())
			{
				final Mark m = e.getValue();
				sb.append("\n- ").append(e.getKey()).append(", ").append(m.role).append(", ").append(m.level).append(" ур., ").append(m.diedAt < 0 ? "выжил" : "погиб на " + m.diedAt + " с" + (m.killers.isEmpty() ? "" : ", били: " + m.killers));
			}
		}
		return sb.append("\nПлан был: хилов ").append(plan.healers()).append(", танков ").append(plan.tanks()).append(", урон ждёт танка ").append(plan.waitMs() / 1000).append(" с, первыми бьём ").append(plan.bossFirst() ? "владыку" : "охрану").append(", отступаем при ").append(plan.retreatDead() == 0 ? "половине отряда" : String.valueOf(plan.retreatDead())).append(" погибших.").toString();
	}

	// ---------------------------------------------------------------- after the fight

	/** The raid is over (AiRaid.end, not cancelled): the lesson, the talk. Nothing without a fight. */
	static void finish(AiRaid.Raid r, AiClan.State s, AiBot speaker, boolean won, String why)
	{
		if ((r.fight.since == 0) || (s == null) || (r.epicId > 0))
		{
			return;
		}
		final Facts f = facts(r.fight, r.roles.size());
		final Set<Cause> causes = won ? EnumSet.noneOf(Cause.class) : causes(f);
		final Set<Fix> own = won ? Set.of(Fix.KEEP) : fixes(causes);
		final Plan was;
		final Plan now;
		final boolean back;
		final boolean toHand;
		synchronized (LESSONS)
		{
			load();
			final Entry e = LESSONS.computeIfAbsent(key(r.clanId, r.bossId), k ->
			{
				final Entry fresh = new Entry();
				fresh.plan = start(r.bossId); // ADR-1005: the first try was fought by the textbook's plan - the lesson corrects that one.
				return fresh;
			});
			was = e.plan;
			back = !won && (e.before != null) && worse(e.lastPct, f.bossPct());
			final Plan from = back ? e.before : e.plan;
			// Owner 29.12 (third look): the first try went by the plan a clan won with and it failed this crew - it takes the plan
			// the owner wrote by hand (when there is one, and another one); after that - its own lessons, as before.
			final AiTextbook.Raid hand = !won && (e.tries == 0) && (AiTextbook.won(r.bossId) != null) ? AiTextbook.hand(r.bossId) : null;
			final Plan byHand = hand == null ? null : new Plan(hand.healers(), hand.tanks(), hand.waitMs(), hand.manaPct(), hand.retreatDead(), hand.margin(), hand.bossFirst());
			toHand = (byHand != null) && !byHand.equals(e.plan);
			e.before = won ? null : from;
			e.plan = won ? e.plan : toHand ? byHand : change(from, own, r.roles.size());
			e.tries++;
			e.wins += won ? 1 : 0;
			e.lastPct = f.bossPct();
			e.avg = AiRaid.members(r).stream().mapToInt(b -> b.getPlayer().getLevel()).average().orElse(0);
			e.size = r.roles.size();
			e.lesson = won ? "" : AiChronicle.cut(words(causes) + ". Теперь: " + say(own), 200);
			e.at = System.currentTimeMillis();
			now = e.plan;
			save();
		}
		if (won)
		{
			learned(r.bossId, was, "the win of a clan, " + r.roles.size() + " in the raid"); // ADR-1005: into the draft; nothing reaches the other clans before the owner's button.
		}
		dbg(r, (won ? "WON " : "LOST ") + f + ", causes " + causes + ", changes " + own + (back ? ", the last changes made it worse - taken back" : "") + (toHand ? ", the plan a clan won with failed - the owner's plan of the textbook is taken" : "") + ", plan " + was + " -> " + now);
		final List<AiBot> talkers = won ? List.of() : talkers(r, speaker);
		if (talkers.isEmpty())
		{
			return;
		}
		final String user = text(r, f, was, why) + (back ? "\nПрошлая правка плана сделала хуже - код её отменил." : "") + "\nКод уже решил: " + say(own) + ".\nГоворят после боя: " + String.join(", ", talkers.stream().map(b -> b.getName() + " (" + r.roles.get(b.getName()) + ")").toList()) + ".";
		ask(r, s, talkers, causes, own, user, 0);
	}

	private static String words(Set<Cause> causes)
	{
		return causes.isEmpty() ? "просто не хватило сил" : String.join("; ", causes.stream().map(c -> c.words).toList());
	}

	private static String say(Set<Fix> fixes)
	{
		return String.join(", ", fixes.stream().map(x -> x.words).toList());
	}

	/** Up to four of the clan who were there: the speaker, then one of a role. */
	private static List<AiBot> talkers(AiRaid.Raid r, AiBot speaker)
	{
		final List<AiBot> out = new ArrayList<>();
		final Set<AiRaid.Role> roles = EnumSet.noneOf(AiRaid.Role.class);
		if ((speaker != null) && r.roles.containsKey(speaker.getName()))
		{
			out.add(speaker);
			roles.add(r.roles.get(speaker.getName()));
		}
		for (AiBot b : AiRaid.members(r))
		{
			if ((out.size() < 4) && !out.contains(b) && (b.getPlayer().getClanId() == r.clanId) && roles.add(r.roles.getOrDefault(b.getName(), AiRaid.Role.DD)))
			{
				out.add(b);
			}
		}
		return out;
	}

	static final String SCHEMA = "{\"type\":\"object\",\"properties\":{\"cause\":{\"type\":\"string\",\"maxLength\":160},\"changes\":{\"type\":\"array\",\"maxItems\":3,\"items\":{\"type\":\"string\",\"enum\":[\"" + String.join("\",\"", Arrays.stream(Fix.values()).map(x -> x.name().toLowerCase(Locale.ROOT)).toList()) + "\"]}},\"lesson\":{\"type\":\"string\",\"maxLength\":160},\"talk\":{\"type\":\"array\",\"maxItems\":4,\"items\":{\"type\":\"object\",\"properties\":{\"who\":{\"type\":\"string\",\"maxLength\":20},\"say\":{\"type\":\"string\",\"maxLength\":160}},\"required\":[\"who\",\"say\"]}}},\"required\":[\"cause\",\"changes\",\"lesson\",\"talk\"]}";
	private static final String TASK = "Разбери неудачный бой клана с рейдовым боссом Lineage 2 Interlude по записи. Запись - правда из игры, ничего не добавляй от себя. " //
		+ "cause - главная причина одной фразой. changes - до трёх правок плана на следующую попытку: second_tank (второй танк держит охрану), more_healers, wait_tank (урон ждёт танка дольше), full_mana (начинать с полной маной хилов), retreat_early, fight_on (не отступать так рано), guards_first, boss_first, stronger_squad (сначала подрасти и одеться), keep. " //
		+ "lesson - урок отряду одной фразой по-русски. talk - 3-4 живые реплики в клан-чате от тех, кто назван (who - точное имя): спорят, что пошло не так именно в этом бою, и договариваются, что сделать иначе. По-русски, коротко, как игроки, без процентов.";

	/** The cloud tutor, else the local model (it may be busy - asked again), else the code's own words. */
	private static void ask(AiRaid.Raid r, AiClan.State s, List<AiBot> talkers, Set<Cause> causes, Set<Fix> own, String user, int tries)
	{
		final Consumer<Object> done = json -> learn(r, s, talkers, causes, own, json);
		final String name = talkers.get(0).getName();
		// The money goes on a bot of the raid that has the cloud (the general analysis on - on anybody of it).
		final String payer = r.roles.keySet().stream().filter(AiModels::tutored).min(Comparator.comparing((String n) -> !AiModels.cloud(n)).thenComparing(n -> n)).orElse(null);
		if ((payer != null) && AiTutor.ask(AiTutor.Topic.RAID, payer, TASK, user, SCHEMA, 700, done))
		{
			return;
		}
		final AiLlm llm = AiBotManager.getInstance().llm();
		if ((llm != null) && llm.requestJson(name, "RAID REVIEW", TASK, user, SCHEMA, 0.6, 420, done))
		{
			return;
		}
		if ((llm == null) || (tries >= MODEL_TRIES))
		{
			done.accept(null);
			return;
		}
		ThreadPool.schedule(() -> ask(r, s, talkers, causes, own, user, tries + 1), MODEL_RETRY_MS);
	}

	/** The model's answer ({@code null} - none): its changes over the code's, the lesson for those who fought, the talk. */
	private static void learn(AiRaid.Raid r, AiClan.State s, List<AiBot> talkers, Set<Cause> causes, Set<Fix> own, Object json)
	{
		final Set<Fix> more = json == null ? Set.of() : parse(AiData.getList(json, "changes"), own);
		final String said = json == null ? null : AiLlm.cleanup(AiData.getString(json, "lesson", ""));
		final String lesson = (said == null) || said.isBlank() ? words(causes) + ". Теперь: " + say(own) : said;
		synchronized (LESSONS)
		{
			final Entry e = LESSONS.get(key(r.clanId, r.bossId));
			if (e != null)
			{
				e.plan = change(e.plan, more, r.roles.size());
				e.lesson = AiChronicle.cut(lesson, 200);
				dbg(r, "LESSON " + (json == null ? "(no model)" : "\"" + AiData.getString(json, "cause", "") + "\", changes added " + more) + " -> plan " + e.plan + ": " + e.lesson);
				save();
			}
		}
		s.log("разбор боя с " + r.bossName + ": " + AiChronicle.cut(lesson, 200));
		for (String n : r.roles.keySet())
		{
			final AiBot b = AiBotManager.getInstance().getBot(n);
			if (b != null)
			{
				b.getPersona().addLesson("рейд " + r.bossName, lesson);
			}
		}
		List<String[]> lines = json == null ? List.of() : talk(AiData.getList(json, "talk"), talkers.stream().map(AiBot::getName).toList());
		if (lines.isEmpty())
		{
			lines = template(talkers.stream().map(AiBot::getName).toList(), causes, own);
		}
		int delay = TALK_FIRST_MS;
		for (String[] line : lines)
		{
			final AiBot b = AiBotManager.getInstance().getBot(line[0]);
			ThreadPool.schedule(() ->
			{
				if ((b != null) && (b.getPlayer() != null))
				{
					AiClanTalk.say(s, b, line[1]);
				}
			}, delay);
			delay += TALK_GAP_MS;
		}
	}

	/** The model's changes that are not the code's already (pure); a word off the list is nothing. */
	static Set<Fix> parse(List<?> names, Set<Fix> own)
	{
		final Set<Fix> out = new LinkedHashSet<>();
		for (Object o : names)
		{
			for (Fix x : Fix.values())
			{
				if (x.name().equalsIgnoreCase(String.valueOf(o).trim()) && (x != Fix.KEEP) && !own.contains(x))
				{
					out.add(x);
				}
			}
		}
		// The code has counted who died and who was hit - the model does not undo these two.
		if (own.contains(Fix.RETREAT_EARLY))
		{
			out.remove(Fix.FIGHT_ON);
		}
		if (own.contains(Fix.GUARDS_FIRST))
		{
			out.remove(Fix.BOSS_FIRST);
		}
		return out;
	}

	/** The lines of the talk whose speaker was there, {name, text} (pure). */
	static List<String[]> talk(List<?> lines, List<String> names)
	{
		final List<String[]> out = new ArrayList<>();
		for (Object o : lines)
		{
			final String who = AiData.getString(o, "who", "").trim();
			final String text = AiLlm.cleanup(AiData.getString(o, "say", ""));
			for (String n : names)
			{
				if (n.equalsIgnoreCase(who) && (text != null) && !text.isBlank() && (out.size() < 4))
				{
					out.add(new String[]
					{
						n,
						text
					});
				}
			}
		}
		return out;
	}

	private static List<String[]> template(List<String> names, Set<Cause> causes, Set<Fix> own)
	{
		final List<String[]> out = new ArrayList<>();
		out.add(new String[]
		{
			names.get(0),
			"Разберём бой: " + words(causes) + "."
		});
		if (names.size() > 1)
		{
			out.add(new String[]
			{
				names.get(1),
				"Да, так и было. В следующий раз: " + say(own) + "."
			});
		}
		return out;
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
			return;
		}
		try
		{
			final Object root = AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8));
			if (AiData.getInt(root, "format") != 1)
			{
				throw new IllegalArgumentException("not format 1");
			}
			for (Object o : AiData.getList(root, "lessons"))
			{
				final Entry e = new Entry();
				e.plan = readPlan(AiData.get(o, "plan"));
				e.before = AiData.get(o, "before") == null ? null : readPlan(AiData.get(o, "before"));
				e.tries = AiData.getInt(o, "tries");
				e.wins = AiData.getInt(o, "wins");
				e.lastPct = AiData.getInt(o, "lastPct");
				e.avg = AiData.getDouble(o, "avg");
				e.size = AiData.getInt(o, "size");
				e.lesson = AiData.getString(o, "lesson", "");
				e.at = (long) AiData.getDouble(o, "at");
				LESSONS.put(key(AiData.getInt(o, "clan"), AiData.getInt(o, "boss")), e);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("AiRaidReview: " + FILE + " is not read (" + e.getMessage() + ") - the lessons start anew, the old file is kept as .bad.");
			LESSONS.clear();
			try
			{
				Files.move(FILE, FILE.resolveSibling(FILE.getFileName() + ".bad"), StandardCopyOption.REPLACE_EXISTING);
			}
			catch (IOException x)
			{
				LOGGER.warning("AiRaidReview: cannot move it: " + x.getMessage());
			}
		}
	}

	private static Plan readPlan(Object o)
	{
		return change(new Plan(AiData.getInt(o, "healers"), AiData.getInt(o, "tanks"), AiData.getInt(o, "waitMs"), AiData.getInt(o, "manaPct"), AiData.getInt(o, "retreatDead"), AiData.getInt(o, "margin"), Boolean.TRUE.equals(AiData.get(o, "bossFirst"))), Set.of(), 9);
	}

	private static Map<String, Object> planMap(Plan p)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("healers", p.healers());
		m.put("tanks", p.tanks());
		m.put("waitMs", p.waitMs());
		m.put("manaPct", p.manaPct());
		m.put("retreatDead", p.retreatDead());
		m.put("margin", p.margin());
		m.put("bossFirst", p.bossFirst());
		return m;
	}

	/** Written only after a raid (a few times an hour), through .tmp (LESSONS held). */
	private static void save()
	{
		final List<Object> list = new ArrayList<>();
		for (Map.Entry<String, Entry> x : LESSONS.entrySet())
		{
			final Entry e = x.getValue();
			final String[] key = x.getKey().split(":");
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("clan", Integer.parseInt(key[0]));
			m.put("boss", Integer.parseInt(key[1]));
			m.put("plan", planMap(e.plan));
			m.put("before", e.before == null ? null : planMap(e.before));
			m.put("tries", e.tries);
			m.put("wins", e.wins);
			m.put("lastPct", e.lastPct);
			m.put("avg", e.avg);
			m.put("size", e.size);
			m.put("lesson", e.lesson);
			m.put("at", e.at);
			list.add(m);
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("format", 1);
		root.put("lessons", list);
		final Path tmp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
		try
		{
			Files.createDirectories(FILE.getParent());
			Files.writeString(tmp, AiConsole.json(root), StandardCharsets.UTF_8);
			Files.move(tmp, FILE, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiRaidReview: cannot write " + FILE + ": " + e.getMessage());
		}
	}

	/** {@code //aibot wipe}: the clans are gone, their lessons too. */
	static void wipe()
	{
		synchronized (LESSONS)
		{
			LESSONS.clear();
			_loaded = true;
			save();
		}
	}

	private static void dbg(AiRaid.Raid r, String message)
	{
		AiDebugLog.log(r.caller, "RAID", "[clan " + r.clanId + "] " + r.bossName + " REVIEW: " + message);
	}
}
