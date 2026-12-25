/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * User 25.12 (the run of 25.12): what a bot remembers about the monsters that killed it and where.
 * Logic only: no core calls (getters of Player); what it does after a resurrection is AiAfterRes.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * User 25.12 (3 062 deaths of the bots in 2 hours, 372 bots of 730 died 4+ times, many at the same place from the same monster): the memory of
 * deaths ({@link Rec}) - the {@value #CELL} x {@value #CELL} cell, the monster, how many times, the cause. It is personal and lives in the
 * bot's own file ({@code career} of its persona, {@value #CAREER_KEY}). A monster that killed the bot {@value #REFUSE_AT} times in a cell is
 * not taken there again until something changes ({@link #blocks}): a level, a better weapon or armor set, a party of {@value #PARTY_FREE}, or
 * the record is {@value #LIFE_MS} ms of the bot's game time old.
 * <p>
 * Not remembered: a death by a player (AiConflict decides about the place), a red bot's (it dies at the guards on purpose), a raid, a
 * siege and the other businesses with rules of their own ({@link #exempt}). A quest of the second profession is never put off
 * ({@link AiQuestMates#covers(int)}) - its monsters are never refused.
 */
final class AiDeathMemory
{
	/** Game units: the side of a cell of the memory. */
	static final int CELL = 2000;
	/** Records of one bot; one more pushes the oldest out. */
	static final int MAX_RECORDS = 20;
	/** How long a record lives: 6 hours of the bot's own time in the game (a stopped server does not count). */
	static final long LIFE_MS = 6 * 60 * 60_000L;
	/** Deaths from a monster in a cell after which the bot does not take it there. */
	static final int REFUSE_AT = 2;
	/** A party of this many takes the monster anyway. */
	static final int PARTY_FREE = 3;
	/** A quest whose monster is refused waits this long (AiQuest caps its pauses by the same), ms. */
	static final long QUEST_PAUSE_MS = 30 * 60_000L;
	/** The key of the memory in the persona's {@code career} (written by this file only). */
	static final String CAREER_KEY = "death.memory";
	/** The bot's clock is written into the persona this often, ms. */
	private static final long SAVE_MS = 10 * 60_000L;
	/** One tick adds at most this much to the bot's clock, ms (a pause of the server does not count). */
	static final long CLOCK_STEP_MS = 10_000;
	/** The gear is compared with the remembered one this often, ms. */
	private static final long GEAR_MS = 60_000;
	/** A refusal is written once per monster and cell in this time; {@link #refusedLately} looks as far back, ms. */
	static final long REFUSAL_LOG_MS = 10 * 60_000L;
	/** The death the coach is told about is not older than this, ms (a waiting analysis lives {@link AiCoach#ANALYSIS_WAIT_MS}). */
	private static final long LAST_MS = 15 * 60_000L;

	/**
	 * Deaths from one monster in one cell.
	 * @param mob the NPC id, 0 - not known (counts for the place, refuses nothing)
	 * @param last the bot's own clock at the last death
	 * @param level the bot's level then; {@code weapon} / {@code armor} - the worth of its weapon and the grade of its set then
	 * @param cause the causes of AiCoach joined by "+", empty - not analysed
	 */
	record Rec(int cx, int cy, int mob, int count, long last, int level, long weapon, int armor, String cause)
	{
		boolean at(int x, int y)
		{
			return (cx == cell(x)) && (cy == cell(y));
		}
	}

	private final AiBot _bot;
	/** The records, the oldest first (replaced as a whole: the autoplay's thread reads it). */
	private volatile List<Rec> _records;
	/** The records that refuse a monster (same rule). */
	private volatile List<Rec> _hot = List.of();
	/** The bot's own time in the game, ms. */
	private volatile long _clock;
	private long _clockAt;
	private long _savedAt;
	/** The gear now, -1 - not looked at yet. */
	private volatile long _weapon = -1;
	private volatile int _armor = -1;
	private volatile long _gearAt;
	/** Monster + cell -> when it was refused last. */
	private final Map<String, Long> _refused = new ConcurrentHashMap<>();
	// The last death (for AiCoach and, the buffs it had, for AiAfterRes).
	private volatile Rec _last;
	private volatile long _lastAt;
	private volatile int _lastMissing;
	private volatile int _lastMp;

	AiDeathMemory(AiBot bot)
	{
		_bot = bot;
	}

	private void log(String message)
	{
		AiDebugLog.log(_bot.getName(), "DEATH", message);
	}

	// ---------------------------------------------------------------- the records (pure)

	static int cell(int c)
	{
		return Math.floorDiv(c, CELL);
	}

	/** Pure: one more death; the same monster in the same cell is counted up, the expired go out, then the oldest beyond {@value #MAX_RECORDS}. */
	static List<Rec> add(List<Rec> records, Rec death)
	{
		final List<Rec> out = new ArrayList<>();
		int count = death.count();
		for (Rec r : records)
		{
			if (expired(r, death.last()))
			{
				continue;
			}
			if ((r.cx() == death.cx()) && (r.cy() == death.cy()) && (r.mob() == death.mob()))
			{
				count += r.count();
				continue;
			}
			out.add(r);
		}
		out.add(new Rec(death.cx(), death.cy(), death.mob(), count, death.last(), death.level(), death.weapon(), death.armor(), death.cause()));
		return List.copyOf(out.size() > MAX_RECORDS ? out.subList(out.size() - MAX_RECORDS, out.size()) : out);
	}

	/** Pure: the record is over at this time of the bot's clock. */
	static boolean expired(Rec r, long clock)
	{
		return (clock - r.last()) >= LIFE_MS;
	}

	/** Pure: deaths of any kind in the cell of the point. */
	static int deathsAt(List<Rec> records, int x, int y, long clock)
	{
		int n = 0;
		for (Rec r : records)
		{
			n += r.at(x, y) && !expired(r, clock) ? r.count() : 0;
		}
		return n;
	}

	/**
	 * Pure: the monster is not taken because of this record.
	 * @param weapon / armor the gear now, below 0 - not known (no better than it was)
	 * @param party members of the bot's party, 0 - alone
	 */
	static boolean blocks(Rec r, int mob, int x, int y, int level, long weapon, int armor, int party, long clock)
	{
		return (r.mob() > 0) && (r.mob() == mob) && (r.count() >= REFUSE_AT) && r.at(x, y) && !expired(r, clock) && (level <= r.level()) && (weapon <= r.weapon()) && (armor <= r.armor()) && (party < PARTY_FREE);
	}

	/** Pure: "clock;cx,cy,mob,count,last,level,weapon,armor,cause;...". */
	static String write(List<Rec> records, long clock)
	{
		if (records.isEmpty())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder().append(clock);
		for (Rec r : records)
		{
			sb.append(';').append(r.cx()).append(',').append(r.cy()).append(',').append(r.mob()).append(',').append(r.count()).append(',').append(r.last()).append(',').append(r.level()).append(',').append(r.weapon()).append(',').append(r.armor()).append(',').append(r.cause());
		}
		return sb.toString();
	}

	/** Pure: the clock of {@link #write}, 0 - none. */
	static long readClock(String text)
	{
		final int end = text.indexOf(';');
		return end < 0 ? 0 : number(text.substring(0, end), 0);
	}

	/** Pure: the records of {@link #write}; a broken one is skipped. */
	static List<Rec> read(String text)
	{
		final List<Rec> out = new ArrayList<>();
		final String[] parts = text.split(";");
		for (int i = 1; i < parts.length; i++)
		{
			final String[] f = parts[i].split(",", -1);
			if (f.length != 9)
			{
				continue;
			}
			final long[] n = new long[8];
			boolean fine = true;
			for (int k = 0; k < n.length; k++)
			{
				n[k] = number(f[k], Long.MIN_VALUE);
				fine &= n[k] != Long.MIN_VALUE;
			}
			if (fine && (n[3] > 0))
			{
				out.add(new Rec((int) n[0], (int) n[1], (int) n[2], (int) n[3], n[4], (int) n[5], n[6], (int) n[7], f[8]));
			}
		}
		return List.copyOf(out.size() > MAX_RECORDS ? out.subList(out.size() - MAX_RECORDS, out.size()) : out);
	}

	private static long number(String text, long def)
	{
		try
		{
			return Long.parseLong(text.trim());
		}
		catch (NumberFormatException e)
		{
			return def;
		}
	}

	/** The records; the first call reads them from the persona. */
	private List<Rec> records()
	{
		List<Rec> list = _records;
		if (list == null)
		{
			synchronized (this)
			{
				list = _records;
				if (list == null)
				{
					final String text = _bot.getPersona().career(CAREER_KEY, "");
					_clock += readClock(text);
					list = read(text);
					put(list);
				}
			}
		}
		return list;
	}

	/** Under this object's monitor. */
	private void put(List<Rec> list)
	{
		_hot = list.stream().filter(r -> (r.mob() > 0) && (r.count() >= REFUSE_AT)).toList();
		_records = list;
	}

	private void save()
	{
		_bot.getPersona().setCareer(CAREER_KEY, write(records(), _clock));
	}

	// ---------------------------------------------------------------- a death

	/** AiBot.onDeath, before AiHunt tells AiCoach: the death is written down (the buffs and the MP are still those of the fight). */
	void note(Player me, String killer, int mob)
	{
		if (me == null)
		{
			return;
		}
		_last = null;
		_lastMissing = AiBuffs.wanted(me).size();
		_lastMp = (int) ((me.getCurrentMp() * 100) / Math.max(1, me.getMaxMp()));
		if (((killer != null) && (World.getPlayer(killer) != null)) || (me.getKarma() > 0) || (exempt(_bot, me) != null))
		{
			return;
		}
		records(); // The clock goes on from the written one.
		lookAtGear(me);
		final Rec death = new Rec(cell(me.getX()), cell(me.getY()), Math.max(0, mob), 1, _clock, me.getLevel(), Math.max(0, _weapon), Math.max(0, _armor), "");
		final Rec now;
		synchronized (this)
		{
			final List<Rec> list = add(records(), death);
			put(list);
			now = list.get(list.size() - 1);
		}
		save();
		_last = now;
		_lastAt = System.currentTimeMillis();
		if (AiDebugLog.on(_bot.getName()))
		{
			log("DEATH MEMORY cell " + now.cx() + ":" + now.cy() + " " + killer + " (" + now.mob() + ") x" + now.count() + ", " + deathsAt(records(), me.getX(), me.getY(), _clock) + " death(s) here, Lv " + me.getLevel() + ", MP " + _lastMp + "%, buffs missing " + _lastMissing);
		}
		if (refusesNow(now, me))
		{
			deferQuest(me, now.mob());
		}
	}

	private boolean refusesNow(Rec r, Player me)
	{
		return blocks(r, r.mob(), me.getX(), me.getY(), me.getLevel(), _weapon, _armor, partySize(me), _clock);
	}

	/** The bot's quest hunts this monster: the quest waits (a quest of the 2nd profession - never). */
	private void deferQuest(Player me, int mob)
	{
		final AiQuest.StepNow step = _bot.getQuest().stepNow();
		if ((step == null) || AiQuestMates.covers(step.plan()) || !_bot.getHunt().huntsForQuest(mob))
		{
			return;
		}
		_bot.getQuest().pause(System.currentTimeMillis() + QUEST_PAUSE_MS, me.getLevel() + 1);
		if (AiDebugLog.on(_bot.getName()))
		{
			log("DEATH MEMORY the quest «" + step.plan().name() + "» waits: its monster " + name(mob) + " killed the bot " + REFUSE_AT + "+ times here");
		}
	}

	/** AiCoach: the causes it found for the last death. */
	void cause(String words)
	{
		final Rec last = _last;
		if ((last == null) || ((System.currentTimeMillis() - _lastAt) > 5000))
		{
			return;
		}
		synchronized (this)
		{
			final List<Rec> list = new ArrayList<>(records());
			final int i = list.lastIndexOf(last);
			if (i < 0)
			{
				return;
			}
			final Rec named = new Rec(last.cx(), last.cy(), last.mob(), last.count(), last.last(), last.level(), last.weapon(), last.armor(), words.replace(',', '+').replace(';', '+'));
			list.set(i, named);
			put(List.copyOf(list));
			_last = named;
		}
		save();
	}

	/** AiCoach: how many times the bot has died at the place of the death just now (1 - for the first time, or not remembered). */
	int deathsHere()
	{
		final Rec last = _last;
		return (last == null) || ((System.currentTimeMillis() - _lastAt) > 5000) ? 1 : Math.max(1, deathsAt(records(), last.cx() * CELL, last.cy() * CELL, _clock));
	}

	/** AiAfterRes: the buffs of its profession the bot fought without when it died. */
	int missingAtDeath()
	{
		return _lastMissing;
	}

	/** AiCoach: the line about the last death for the model, empty - nothing to say. */
	String facts()
	{
		final Rec last = _last;
		if ((last == null) || ((System.currentTimeMillis() - _lastAt) > LAST_MS))
		{
			return "";
		}
		final Set<String> causes = new LinkedHashSet<>();
		for (Rec r : records())
		{
			if ((r.cx() == last.cx()) && (r.cy() == last.cy()) && !r.cause().isEmpty())
			{
				causes.add(AiCoach.words(r.cause()));
			}
		}
		return facts(deathsAt(records(), last.cx() * CELL, last.cy() * CELL, _clock), last.count(), last.mob() == 0 ? "" : name(last.mob()), List.copyOf(causes), _lastMp, _lastMissing);
	}

	/** Pure: {@link #facts()}. */
	static String facts(int here, int same, String mob, List<String> causes, int mp, int missing)
	{
		return "Память: здесь уже умирал " + here + " раз" + (mob.isEmpty() ? "" : ", от того же моба (" + mob + ") - " + same) + (causes.isEmpty() ? "" : "; причины здесь: " + String.join(" / ", causes)) + "; на момент смерти MP " + mp + "%, не хватало бафов: " + missing + "." + (here >= 2 ? " Прежний совет не помог - не повторяй его, найди другое." : "");
	}

	private static String name(int mob)
	{
		final AiKb.Npc npc = AiKb.getNpc(mob);
		return npc == null ? "NPC " + mob : npc.name();
	}

	// ---------------------------------------------------------------- the refusal of a monster

	/** Something is refused at all (asked before the rest: the autoplay asks every 700 ms). */
	boolean refusesAny()
	{
		return !_hot.isEmpty();
	}

	/**
	 * AiHunt, the choice of a monster: it killed this bot here {@value #REFUSE_AT} times and nothing has changed since.
	 * @param professionQuest the bot hunts it for a quest of the 2nd profession - never refused
	 */
	boolean refuses(Player me, int mob, int x, int y, boolean professionQuest)
	{
		final List<Rec> hot = _hot;
		if (hot.isEmpty() || professionQuest || me.isCursedWeaponEquipped())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		for (Rec r : hot)
		{
			if (!blocks(r, mob, x, y, me.getLevel(), _weapon, _armor, partySize(me), _clock) || (exempt(_bot, me) != null))
			{
				continue;
			}
			final String key = mob + "@" + r.cx() + ":" + r.cy();
			final Long before = _refused.get(key);
			if ((before == null) || ((now - before) >= REFUSAL_LOG_MS))
			{
				_refused.values().removeIf(t -> (now - t) >= REFUSAL_LOG_MS);
				_refused.put(key, now);
				if (AiDebugLog.on(_bot.getName()))
				{
					log("DEATH MEMORY refuses " + name(mob) + " (" + mob + ") in cell " + r.cx() + ":" + r.cy() + ": killed " + r.count() + " times at Lv " + r.level());
				}
			}
			return true;
		}
		return false;
	}

	/** AiHunt: one of these monsters was refused in the last {@value #REFUSAL_LOG_MS} ms (the quest place is not empty - the bot avoids it). */
	boolean refusedLately(Set<Integer> mobs)
	{
		final long now = System.currentTimeMillis();
		return _refused.entrySet().stream().anyMatch(e -> ((now - e.getValue()) < REFUSAL_LOG_MS) && mobs.contains(Integer.parseInt(e.getKey().substring(0, e.getKey().indexOf('@')))));
	}

	private static int partySize(Player me)
	{
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty(); // Once: it may break up meanwhile.
		return party == null ? 0 : party.getMemberCount();
	}

	/** The worth of the weapon and the grade of the set now. */
	private void lookAtGear(Player me)
	{
		final Item weapon = AiSocial.fightWeapon(me);
		_weapon = weapon == null ? 0 : AiBrain.score(AiData.getGear(weapon.getId()), AiSocial.profile(me), me.getLevel());
		_armor = AiCraftGrade.armorGrade(AiEconomy.light(me));
		_gearAt = System.currentTimeMillis();
	}

	/** AiBot's tick, every one: the bot's own clock, the gear, the file. */
	void watch(Player me)
	{
		final long now = System.currentTimeMillis();
		final List<Rec> list = records();
		if (_clockAt > 0)
		{
			_clock += Math.max(0, Math.min(CLOCK_STEP_MS, now - _clockAt));
		}
		_clockAt = now;
		if (!_hot.isEmpty() && !me.isDead() && ((now - _gearAt) >= GEAR_MS))
		{
			lookAtGear(me);
		}
		if (!list.isEmpty() && ((now - _savedAt) >= SAVE_MS))
		{
			_savedAt = now;
			synchronized (this)
			{
				final List<Rec> left = records().stream().filter(r -> !expired(r, _clock)).toList();
				if (left.size() < records().size())
				{
					put(left);
				}
			}
			save();
		}
	}

	/** Who has rules of his own after a resurrection and for his fights, and why; {@code null} - an ordinary bot. */
	static String exempt(AiBot bot, Player me)
	{
		final String name = bot.getName();
		return AiCompanion.serving(bot) ? "companion on service" : AiCraftLab.isLab(name) || AiQuestLab.is(name) ? "laboratory" : me.isCursedWeaponEquipped() || AiCursed.hunting(bot) ? "cursed weapon" : AiRaid.busy(bot) ? "raid" : AiSiege.busy(bot) || me.isInsideZone(ZoneId.SIEGE) ? "siege" : AiFestival.busy(bot) ? "festival" : me.isIn7sDungeon() || (bot.getHunt().dungeonUntil() > 0) ? "Seven Signs dungeon" : me.isInOlympiadMode() ? "Olympiad" : me.isInDuel() ? "duel" : me.isOnEvent() ? "event" : null;
	}
}
