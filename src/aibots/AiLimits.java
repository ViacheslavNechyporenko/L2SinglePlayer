/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 26.11c (user quiz 26.11 "свои": "if a Destroyer asks to be drained under the limits - that is the exception; bots drain a Destroyer
 * who asks too, a bot or a human; carefully, only when Frenzy / Zealot are ready; Guts when Frenzy is on cooldown"): the Destroyer under
 * the limits.
 * Body file (CLAUDE.md 2.3): the core's skills, a Ctrl+click attack on a party member, the auto potion and the auto shots.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * Under the limits (ARCHITECTURE 18zl): Frenzy (176), Guts (139) and Zealot (420) are cast only at HP 30 % or lower; Frenzy and Guts
 * share one effect slot (PINCH), so Guts is the Destroyer's choice only while Frenzy is on cooldown.
 * <ol>
 * <li><b>Who asks</b>: a Destroyer / Titan with Frenzy or Zealot ready - a live player in the party chat, a whisper to a bot or the
 * general chat naming a bot ("слей меня под лимиты"); a bot Destroyer in a party with a healer: in the pause before a raid boss (the
 * raid's BUFF phase, a boss without reflect) and between pulls of a party hunt, at most every {@value #ASK_GAP_MS} ms.</li>
 * <li><b>Who drains</b>: a bot of the party within {@value #RANGE} (the tank, a warrior, an archer first; a dagger last - its criticals);
 * a bot Destroyer with no bot to drain it waits for the hits of a live party member.</li>
 * <li><b>Carefully</b>: plain hits, no soulshots, down to {@value #STOP_PCT} %; never a hit that may take it below {@value #FLOOR_PCT} %
 * (the biggest hit seen x1.3); {@value #DRAIN_MS} ms at most; the healers wait while it lasts.</li>
 * <li><b>Then</b>: a bot Destroyer casts Frenzy (Guts while Frenzy is on cooldown) and Zealot; its potions wait under the limits (the
 * core's auto potion at {@value #LIMITS_POTION_PCT} %), it does not sit to rest, the party leader does not wait for it.</li>
 * <li><b>Not a fight</b>: the hits of the drain are no attack - no fight back, no grudge, no help call, the drainer is nobody's
 * target ({@link #isDrainer}); the attacker of a bot is otherwise never invited to its party (AiSocial.invite).</li>
 * </ol>
 */
final class AiLimits
{
	static final int FRENZY = 176;
	static final int GUTS = 139;
	static final int ZEALOT = 420;
	/** The skills' own condition: HP 30 % or lower. */
	static final double LIMIT_PCT = 30;
	/** The drainer stops at this (a little below the condition: a few seconds of regeneration). */
	static final double STOP_PCT = 27;
	/** Never below this: the next hit is not taken if it may reach it. */
	static final double FLOOR_PCT = 10;
	/** The biggest hit seen x this is what the next one may do. */
	private static final double HIT_MARGIN = 1.3;
	static final long DRAIN_MS = 45_000;
	/** After the drain the healers wait this long (a live Destroyer presses his skills), unless the skills are on already. */
	static final long HOLD_HEAL_MS = 8_000;
	/** The party's hits after the drain are still the drain's this long. */
	private static final long GRACE_MS = 5_000;
	/** A drainer stays nobody's target this long after the drain (its PvP flag runs out). */
	private static final long DRAINER_SAFE_MS = 40_000;
	/** A bot Destroyer asks at most this often (Frenzy's reuse). */
	static final long ASK_GAP_MS = 10 * 60_000L;
	static final int RANGE = 900;
	private static final long TICK_MS = 300;
	/** The core's auto potion of a Destroyer under the limits / being drained (the usual is AiBot.AUTO_POTION_PCT). */
	static final int LIMITS_POTION_PCT = 15;
	private static final int DRAIN_POTION_PCT = 8;
	private static final int DESTROYER = 46;
	private static final int TITAN = 113;
	private static final Pattern ASK = Pattern.compile("(сле[йи]|слить|сливай|сливани|под\\s*лимит|лимиты|limits?|drain)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern STOP = Pattern.compile("^(стоп|хватит|всё|все|stop|enough)[!. ]*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** One drain: the Destroyer, its drainer (0 = any party member - a live one hits), how it goes. */
	static final class Drain
	{
		final int target;
		final String targetName;
		final boolean targetBot;
		final int drainer;
		final String drainerName;
		final long started = System.currentTimeMillis();
		volatile double maxHit;
		volatile double lastHp = -1;
		volatile boolean done;
		volatile long endedAt;
		volatile String result = "";
		volatile boolean pressed;
		volatile ScheduledFuture<?> task;

		Drain(Player target, Player drainer, boolean targetBot)
		{
			this.target = target.getObjectId();
			this.targetName = target.getName();
			this.targetBot = targetBot;
			this.drainer = drainer == null ? 0 : drainer.getObjectId();
			this.drainerName = drainer == null ? "" : drainer.getName();
		}
	}

	/** Destroyer object id -> its drain (the finished one stays for the grace / heal hold). */
	private static final Map<Integer, Drain> BY_TARGET = new ConcurrentHashMap<>();
	/** Drainer object id -> the end of its safe time. */
	private static final Map<Integer, Long> DRAINERS = new ConcurrentHashMap<>();
	/** Bot Destroyer (lower case) -> its last ask. */
	private static final Map<String, Long> ASKED = new ConcurrentHashMap<>();

	private AiLimits()
	{
	}

	// ---------------------------------------------------------------- questions other files ask

	static boolean isDestroyer(Player p)
	{
		return (p != null) && ((p.getPlayerClass().getId() == DESTROYER) || (p.getPlayerClass().getId() == TITAN));
	}

	/** The skill is known and off cooldown. */
	static boolean ready(Player p, int skillId)
	{
		final Skill s = p == null ? null : p.getKnownSkill(skillId);
		return (s != null) && !p.isSkillDisabled(s);
	}

	/** Frenzy or Guts or Zealot is on the player - under the limits. */
	static boolean underLimits(Player p)
	{
		return (p != null) && (p.isAffectedBySkill(FRENZY) || p.isAffectedBySkill(GUTS) || p.isAffectedBySkill(ZEALOT));
	}

	/** A drain of this player runs. */
	static boolean beingDrained(Player p)
	{
		final Drain d = p == null ? null : BY_TARGET.get(p.getObjectId());
		return (d != null) && !d.done;
	}

	/** Healers wait: the drain runs, or ended a moment ago and the Destroyer's skills are not on yet. */
	static boolean holdHeal(Player p)
	{
		final Drain d = p == null ? null : BY_TARGET.get(p.getObjectId());
		if (d == null)
		{
			return false;
		}
		if (!d.done)
		{
			return true;
		}
		return ((System.currentTimeMillis() - d.endedAt) < HOLD_HEAL_MS) && !underLimits(p);
	}

	/** The hit of {@code attacker} on {@code victim} is the drain's (the drainer, or any party member when a live one drains). */
	static boolean expected(Player victim, Player attacker)
	{
		final Drain d = (victim == null) || (attacker == null) ? null : BY_TARGET.get(victim.getObjectId());
		if ((d == null) || (d.done && ((System.currentTimeMillis() - d.endedAt) > GRACE_MS)))
		{
			return false;
		}
		if (d.drainer != 0)
		{
			return attacker.getObjectId() == d.drainer;
		}
		return victim.isInParty() && (attacker.getParty() == victim.getParty());
	}

	/** It drains a Destroyer on his request (or did a moment ago, its PvP flag still on) - nobody's target for it. */
	static boolean isDrainer(Player p)
	{
		final Long until = p == null ? null : DRAINERS.get(p.getObjectId());
		if (until == null)
		{
			return false;
		}
		if (until < System.currentTimeMillis())
		{
			DRAINERS.remove(p.getObjectId());
			return false;
		}
		return true;
	}

	/** The core's auto potion % of a bot (AiBot.refreshSupplies): lower for a Destroyer being drained or under the limits. */
	static int potionPercent(Player p, int usual)
	{
		if (beingDrained(p))
		{
			return DRAIN_POTION_PCT;
		}
		return isDestroyer(p) && underLimits(p) ? LIMITS_POTION_PCT : usual;
	}

	/** AiBot.refreshSupplies: no auto soulshots while it drains. */
	static boolean draining(Player p)
	{
		if (p == null)
		{
			return false;
		}
		for (Drain d : BY_TARGET.values())
		{
			if (!d.done && (d.drainer == p.getObjectId()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The Destroyer's limit skill now (user: "Guts when Frenzy is on cooldown"): Frenzy when ready, else Guts when ready - only while
	 * neither is on (one effect slot); then Zealot when {@code zealot} and ready. {@code null} = nothing to cast (or HP above 30 %).
	 */
	static Skill limitSkill(Player me, boolean zealot)
	{
		if ((me == null) || (me.getCurrentHpPercent() > LIMIT_PCT))
		{
			return null;
		}
		if (!me.isAffectedBySkill(FRENZY) && !me.isAffectedBySkill(GUTS))
		{
			final Skill f = me.getKnownSkill(FRENZY);
			if ((f != null) && !me.isSkillDisabled(f) && enoughMp(me, f))
			{
				return f;
			}
			final Skill g = me.getKnownSkill(GUTS);
			if ((g != null) && !me.isSkillDisabled(g) && ((f == null) || me.isSkillDisabled(f)) && enoughMp(me, g))
			{
				return g;
			}
		}
		if (zealot && !me.isAffectedBySkill(ZEALOT))
		{
			final Skill z = me.getKnownSkill(ZEALOT);
			if ((z != null) && !me.isSkillDisabled(z) && enoughMp(me, z) && (me.getCurrentHp() > (z.getHpConsume() + 50)))
			{
				return z;
			}
		}
		return null;
	}

	/** AiTacticsPlan.emergency: Guts only while Frenzy is on cooldown and not on. */
	static boolean gutsAllowed(Player me)
	{
		return !me.isAffectedBySkill(FRENZY) && !ready(me, FRENZY);
	}

	private static boolean enoughMp(Player me, Skill s)
	{
		return me.getCurrentMp() >= (s.getMpConsume() + s.getMpInitialConsume());
	}

	/** Why the Destroyer cannot go under the limits now, or {@code null}. */
	static String whyNot(Player d)
	{
		if ((d == null) || d.isDead())
		{
			return "некого сливать";
		}
		if (!isDestroyer(d))
		{
			return "под лимиты сливают дестров";
		}
		if (!ready(d, FRENZY) && !ready(d, ZEALOT))
		{
			return "Френзи и Зилот в откате — сливать смысла нет";
		}
		if (d.isInsideZone(ZoneId.PEACE))
		{
			return "в городе бить нельзя — выйди за ворота";
		}
		if (d.getCurrentHpPercent() <= LIMIT_PCT)
		{
			return "ты уже под лимитами — жми скиллы";
		}
		if (d.isInOlympiadMode() || d.isInDuel() || d.isOnEvent())
		{
			return "не сейчас";
		}
		if (beingDrained(d))
		{
			return "тебя уже сливают";
		}
		return null;
	}

	// ---------------------------------------------------------------- the request

	/**
	 * AiBotManager.onPlayerChat (a live player): "слей меня под лимиты" of a Destroyer in the party chat, a whisper to a bot, the general
	 * chat naming a bot; "стоп" ends his drain.
	 * @return {@code true} if it was such a request (answered here)
	 */
	static boolean onChat(Player sender, ChatType type, Player whisperTo, String text)
	{
		if ((sender == null) || (text == null))
		{
			return false;
		}
		final Drain running = BY_TARGET.get(sender.getObjectId());
		if ((running != null) && !running.done && STOP.matcher(text.trim()).matches())
		{
			end(running, "попросил остановиться", false);
			return true;
		}
		if (!isDestroyer(sender) || !ASK.matcher(text).find())
		{
			return false;
		}
		final List<AiBot> asked = new ArrayList<>();
		switch (type)
		{
			case PARTY ->
			{
				if (!sender.isInParty())
				{
					return false;
				}
				for (Player m : sender.getParty().getMembers())
				{
					final AiBot b = AiBotManager.getInstance().getBot(m.getName());
					if ((b != null) && (m != sender))
					{
						asked.add(b);
					}
				}
			}
			case WHISPER ->
			{
				final AiBot b = whisperTo == null ? null : AiBotManager.getInstance().getBot(whisperTo.getName());
				if (b == null)
				{
					return false;
				}
				asked.add(b);
			}
			case GENERAL ->
			{
				final String lower = text.toLowerCase();
				for (AiBot b : AiBotManager.getInstance().getBots())
				{
					final Player bp = b.getPlayer();
					if ((bp != null) && b.isSpawned() && lower.contains(b.getName().toLowerCase()) && (bp.calculateDistance3D(sender) <= 1500) && !AiCompanion.serving(b)) // Companion (09.12, owner quiz): on service she drains no stranger from the general chat.
					{
						asked.add(b);
					}
				}
				if (asked.isEmpty())
				{
					return false;
				}
			}
			default ->
			{
				return false;
			}
		}
		if (asked.isEmpty())
		{
			return false;
		}
		final ChatType answer = type == ChatType.WHISPER ? ChatType.WHISPER : type;
		final String why = whyNot(sender);
		final AiBot drainer = why == null ? pickDrainer(sender, asked) : null;
		final AiBot speaker = drainer != null ? drainer : asked.get(0);
		if (why != null)
		{
			reply(speaker, sender, answer, why);
			return true;
		}
		if (drainer == null)
		{
			reply(speaker, sender, answer, "сейчас не могу — далеко или занят");
			return true;
		}
		final String started = start(sender, drainer, false);
		reply(drainer, sender, answer, started == null ? pick("Сливаю, не хильте его.", "Ща солью, хилы — погодите.", "Давай, стой на месте — сливаю.") : started);
		return true;
	}

	private static void reply(AiBot bot, Player to, ChatType type, String text)
	{
		final Player me = bot == null ? null : bot.getPlayer();
		if (me == null)
		{
			return;
		}
		if (type == ChatType.WHISPER)
		{
			AiSocial.whisper(me, to, text);
		}
		else
		{
			AiSocial.say(me, type, text);
		}
	}

	/** The party's bot that drains best: near, free, the tank / warrior / archer first, a dagger last (criticals). */
	static AiBot pickDrainer(Player target, List<AiBot> from)
	{
		AiBot best = null;
		int bestRank = Integer.MAX_VALUE;
		for (AiBot b : from)
		{
			final Player bp = b.getPlayer();
			if ((bp == null) || (bp == target) || !b.isSpawned() || bp.isDead() || (bp.calculateDistance3D(target) > RANGE) || b.getCombat().isFighting() || b.isEscaping() || draining(bp) || beingDrained(bp) || bp.isInsideZone(ZoneId.PEACE) || bp.isInOlympiadMode())
			{
				continue;
			}
			final int rank = switch (AiTactics.role(bp))
			{
				case TANK -> 0;
				case WARRIOR -> isDestroyer(bp) ? 3 : 1;
				case ARCHER -> 2;
				case BUFFER -> 4;
				case NUKER -> 5;
				case SUMMONER -> 6;
				case HEALER -> 7;
				case DAGGER -> 8;
			};
			if (rank < bestRank)
			{
				best = b;
				bestRank = rank;
			}
		}
		return best;
	}

	/**
	 * Starts a drain of {@code target} by {@code drainer} (a bot; {@code null} = the hits of a live party member are waited for).
	 * @return {@code null} when it started, else why not
	 */
	static synchronized String start(Player target, AiBot drainer, boolean targetBot)
	{
		final String why = whyNot(target);
		if (why != null)
		{
			return why;
		}
		final Player dp = drainer == null ? null : drainer.getPlayer();
		final Drain d = new Drain(target, dp, targetBot);
		d.lastHp = target.getCurrentHp();
		BY_TARGET.put(d.target, d);
		final AiBot tb = targetBot ? AiBotManager.getInstance().getBot(target.getName()) : null;
		if (tb != null)
		{
			tb.setHunting(false);
			target.abortAttack();
			target.getAI().setIntentionActive();
			target.getAutoPlaySettings().setAutoPotionPercent(DRAIN_POTION_PCT);
			tb.event("limits", "попросил слить себя под лимиты" + (dp == null ? "" : " - сливает " + dp.getName()));
		}
		if (dp != null)
		{
			DRAINERS.put(dp.getObjectId(), Long.MAX_VALUE);
			drainer.setHunting(false);
			for (int shot : new ArrayList<>(dp.getAutoSoulShot()))
			{
				dp.removeAutoSoulShot(shot); // Carefully: plain hits.
			}
			drainer.event("limits", "сливает " + target.getName() + " под лимиты");
		}
		log(target, "DRAIN START of " + target.getName() + " (" + (targetBot ? "bot" : "player") + ", HP " + (int) target.getCurrentHpPercent() + "%, Frenzy " + (ready(target, FRENZY) ? "ready" : "cd") + ", Zealot " + (ready(target, ZEALOT) ? "ready" : target.getKnownSkill(ZEALOT) == null ? "-" : "cd") + ") by " + (dp == null ? "a live party member" : dp.getName()));
		d.task = ThreadPool.scheduleAtFixedRate(() -> tick(d), TICK_MS, TICK_MS);
		return null;
	}

	/** Every {@value #TICK_MS} ms: the drainer hits or stops; a bot Destroyer presses its skills at 30 %. */
	private static void tick(Drain d)
	{
		try
		{
			if (d.done)
			{
				return;
			}
			final Player t = World.getPlayer(d.target);
			final Player dr = d.drainer == 0 ? null : World.getPlayer(d.drainer);
			if ((t == null) || t.isDead() || !t.isOnline())
			{
				end(d, t == null ? "ушёл" : "умер", false);
				return;
			}
			final long now = System.currentTimeMillis();
			final double hp = t.getCurrentHp();
			if ((d.lastHp > 0) && (hp < d.lastHp))
			{
				d.maxHit = Math.max(d.maxHit, d.lastHp - hp);
			}
			d.lastHp = hp;
			final double pct = t.getCurrentHpPercent();
			if (pct <= STOP_PCT)
			{
				stopHitting(dr);
				if (!d.targetBot || press(d, t))
				{
					end(d, "под лимитами (HP " + (int) pct + "%)", true);
				}
				return;
			}
			if ((now - d.started) > DRAIN_MS)
			{
				end(d, "не вышло за " + (DRAIN_MS / 1000) + " с (HP " + (int) pct + "%)", false);
				return;
			}
			if (dr == null)
			{
				if (d.drainer != 0)
				{
					end(d, "сливающий ушёл", false);
				}
				return; // A live party member hits - the Destroyer waits.
			}
			if (dr.isDead() || (dr.calculateDistance3D(t) > (RANGE * 1.5)) || t.isInsideZone(ZoneId.PEACE) || dr.isInsideZone(ZoneId.PEACE))
			{
				end(d, dr.isDead() ? "сливающий умер" : "разошлись", false);
				return;
			}
			if ((d.maxHit > 0) && ((hp - (d.maxHit * HIT_MARGIN)) < (t.getMaxHp() * FLOOR_PCT / 100.0)))
			{
				stopHitting(dr);
				end(d, "дальше бить опасно (HP " + (int) pct + "%, удар до " + (int) d.maxHit + ")", pct <= LIMIT_PCT);
				return;
			}
			final AiBot db = AiBotManager.getInstance().getBot(dr.getName());
			if ((db != null) && ((dr.getTarget() != t) || !dr.isAttackingNow() && (dr.getAI().getIntention() != org.l2jmobius.gameserver.ai.Intention.ATTACK)))
			{
				AiAct.attackCreature(db, t); // Ctrl+click: a party member is attacked only forced.
			}
		}
		catch (Exception e)
		{
			end(d, "ошибка: " + e.getMessage(), false);
		}
	}

	/** A bot Destroyer at the limits: Frenzy / Guts, then Zealot. @return {@code true} when nothing is left to cast */
	private static boolean press(Drain d, Player t)
	{
		final AiBot tb = AiBotManager.getInstance().getBot(t.getName());
		if (tb == null)
		{
			return true;
		}
		if (t.isCastingNow())
		{
			return false;
		}
		final Skill s = limitSkill(t, true);
		if (s == null)
		{
			return true;
		}
		if ((System.currentTimeMillis() - d.started) > (DRAIN_MS + 10_000))
		{
			return true; // The core refuses it again and again - no endless pressing.
		}
		tb.getCombat().castBuff(t, t, s);
		d.pressed = true;
		log(t, "DRAIN " + t.getName() + " presses " + s.getName() + " (HP " + (int) t.getCurrentHpPercent() + "%)");
		return false;
	}

	private static void stopHitting(Player dr)
	{
		if ((dr != null) && (dr.isAttackingNow() || (dr.getTarget() != null)))
		{
			dr.abortAttack();
			dr.getAI().setIntentionActive();
			dr.setTarget(null);
		}
	}

	/** Ends a drain: the drainer stops (its shots back), the bot Destroyer thanks and hunts on. */
	static synchronized void end(Drain d, String why, boolean ok)
	{
		if (d.done)
		{
			return;
		}
		d.done = true;
		d.endedAt = System.currentTimeMillis();
		d.result = why;
		final ScheduledFuture<?> task = d.task;
		if (task != null)
		{
			task.cancel(false);
		}
		final Player t = World.getPlayer(d.target);
		final Player dr = d.drainer == 0 ? null : World.getPlayer(d.drainer);
		if (dr != null)
		{
			stopHitting(dr);
			DRAINERS.put(dr.getObjectId(), System.currentTimeMillis() + DRAINER_SAFE_MS);
			AiBot.refreshSupplies(dr);
			final AiBot db = AiBotManager.getInstance().getBot(dr.getName());
			if (db != null)
			{
				if ((t != null) && !d.targetBot)
				{
					AiSocial.say(dr, dr.isInParty() && (dr.getParty() == t.getParty()) ? ChatType.PARTY : ChatType.GENERAL, ok ? pick("Готово, ты под лимитами — жми.", "Всё, " + t.getName() + ", жми Френзи.") : "Стоп: " + why + ".");
				}
				db.getGoals().setMode(db.getGoals().getMode(), db.getGoals().getModePlayer());
			}
		}
		if ((t != null) && d.targetBot)
		{
			final AiBot tb = AiBotManager.getInstance().getBot(t.getName());
			if (tb != null)
			{
				t.getAutoPlaySettings().setAutoPotionPercent(potionPercent(t, AiBot.AUTO_POTION_PCT));
				if (t.isInParty())
				{
					AiSocial.say(t, ChatType.PARTY, ok ? pick("Спасибо! Я под лимитами.", "Под лимитами, погнали!", "Есть, Френзи на мне.") : pick("Ладно, без лимитов.", "Не вышло — " + why + "."));
				}
				tb.event("limits", ok ? "под лимитами" : "не слили под лимиты: " + why);
				tb.getGoals().setMode(tb.getGoals().getMode(), tb.getGoals().getModePlayer());
			}
		}
		log(t, "DRAIN END of " + d.targetName + ": " + why + (d.maxHit > 0 ? ", biggest hit " + (int) d.maxHit : "") + (d.pressed ? ", skills pressed" : "") + (t == null ? "" : ", HP " + (int) t.getCurrentHpPercent() + "%, on: " + (t.isAffectedBySkill(FRENZY) ? "Frenzy " : "") + (t.isAffectedBySkill(GUTS) ? "Guts " : "") + (t.isAffectedBySkill(ZEALOT) ? "Zealot" : "")));
		ThreadPool.schedule(() -> BY_TARGET.remove(d.target, d), Math.max(GRACE_MS, HOLD_HEAL_MS) + 2_000);
	}

	// ---------------------------------------------------------------- the bot's tick (AiBot.tick, every 3 s)

	/**
	 * A bot in a drain holds still (the rest of its tick waits); a bot Destroyer under the limits keeps its potions low and presses
	 * Frenzy / Guts at 30 % in a hunt (no Zealot - in a fight AiTacticsPlan.emergency, in a raid AiRaid); a bot Destroyer asks to be
	 * drained when it is time (a raid boss about to be pulled, a party hunt with a healer).
	 * @return {@code true} while the bot is in a drain (either side)
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead())
		{
			return false;
		}
		if (beingDrained(me) || draining(me))
		{
			return true;
		}
		if (!isDestroyer(me))
		{
			return false;
		}
		final int potion = potionPercent(me, AiBot.AUTO_POTION_PCT);
		if (me.getAutoPlaySettings().getAutoPotionPercent() != potion)
		{
			me.getAutoPlaySettings().setAutoPotionPercent(potion);
		}
		if (!me.isCastingNow() && !bot.getCombat().isFighting())
		{
			final Skill s = limitSkill(me, AiRaid.busy(bot));
			if (s != null)
			{
				bot.getCombat().castBuff(me, me, s);
				return false;
			}
		}
		final String when = askTime(bot, me);
		if (when != null)
		{
			ask(bot, me, when);
		}
		return false;
	}

	/** When a bot Destroyer asks: before the raid boss is pulled, or in a party hunt with a healer near; {@code null} = not now. */
	private static String askTime(AiBot bot, Player me)
	{
		final Long last = ASKED.get(bot.getName().toLowerCase());
		final long now = System.currentTimeMillis();
		if (((last != null) && ((now - last) < ASK_GAP_MS)) || !me.isInParty() || (me.getCurrentHpPercent() < 80) || underLimits(me) || bot.getCombat().isFighting() || bot.isEscaping() || bot.isUnderAttack() || (whyNot(me) != null) || me.isInsideZone(ZoneId.SIEGE))
		{
			return null;
		}
		boolean healer = false;
		for (Player m : me.getParty().getMembers())
		{
			if ((m != me) && !m.isDead() && AiGroup.isHealer(m) && (m.calculateDistance3D(me) <= 1200))
			{
				healer = true;
				break;
			}
		}
		if (!healer)
		{
			return null;
		}
		if (AiRaid.busy(bot))
		{
			return AiRaid.limitsTime(bot) ? "рейд-босс" : null;
		}
		return bot.getGoals().getMode() == AiGoals.Mode.HUNT ? "охота пати" : null;
	}

	/** A bot Destroyer asks its party to drain it. */
	private static void ask(AiBot bot, Player me, String when)
	{
		ASKED.put(bot.getName().toLowerCase(), System.currentTimeMillis());
		final List<AiBot> mates = new ArrayList<>();
		boolean live = false;
		for (Player m : me.getParty().getMembers())
		{
			if ((m == me) || m.isDead() || (m.calculateDistance3D(me) > RANGE) || AiCompanion.serving(m.getName()))
			{
				continue; // Companion (09.12, owner quiz): on service she drains no bot under the limits.
			}
			final AiBot b = AiBotManager.getInstance().getBot(m.getName());
			if (b != null)
			{
				mates.add(b);
			}
			else
			{
				live = true;
			}
		}
		final AiBot drainer = pickDrainer(me, mates);
		if ((drainer == null) && !live)
		{
			return;
		}
		final boolean zealot = ready(me, ZEALOT);
		AiSocial.say(me, ChatType.PARTY, drainer == null ? "Слейте меня под лимиты кто-нибудь — " + (zealot ? "Френзи и Зилот готовы." : "Френзи готов.") : drainer.getName() + ", слей меня под лимиты — " + (ready(me, FRENZY) ? "Френзи" : "Гатс") + (zealot ? " и Зилот" : "") + " готовы. Хилы, погодите.");
		final String why = start(me, drainer, true);
		if (why != null)
		{
			log(me, "DRAIN ASK of " + me.getName() + " (" + when + ") not started: " + why);
			return;
		}
		if (drainer != null)
		{
			final Player dp = drainer.getPlayer();
			ThreadPool.schedule(() -> AiSocial.say(dp, ChatType.PARTY, pick("Сливаю.", "Ок, стой.", "Давай.")), 1200);
		}
		log(me, "DRAIN ASK of " + me.getName() + " (" + when + ")");
	}

	private static String pick(String... lines)
	{
		return lines[(int) (Math.random() * lines.length)];
	}

	private static void log(Player who, String text)
	{
		final String name = who == null ? "-" : who.getName();
		if (AiDebugLog.on(name))
		{
			AiDebugLog.log(name, "LIMITS", text);
		}
	}
}
