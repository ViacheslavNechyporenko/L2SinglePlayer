/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0132 (user 26.12): the skills of the hunt - fighters only strike, mages cast the main nuke, the over-hit blow is kept for the end.
 * Body file (CLAUDE.md 2.3): core calls allowed - skills, stats, formulas of the core. ARCHITECTURE 18zzzzc.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import org.l2jmobius.gameserver.aibots.AiTactics.Profile;
import org.l2jmobius.gameserver.aibots.AiTactics.Role;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.item.enums.ShotType;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.effects.EffectType;
import org.l2jmobius.gameserver.mechanics.events.EventType;
import org.l2jmobius.gameserver.mechanics.events.holders.actor.creature.OnCreatureSkillUse;
import org.l2jmobius.gameserver.mechanics.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.mechanics.skill.AbnormalType;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillUseHolder;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;
import org.l2jmobius.gameserver.mechanics.stats.Formulas;

/**
 * The skills of the hunt (user 26.12: "too many needless actions of the damage dealers: tanks poison the monster, mages throw all sorts of
 * things; fighters - Hex at most, then damage; mages - the main nuke, and the over-hit to finish").
 * <ul>
 * <li>The core casts the auto skills <b>in turn</b>, so only what is worth casting again and again stays there ({@link #rotation}): the
 * charges of a fighter, the main nuke(s) of a mage. Everything else is cast from here ({@link #strike}, {@link #fill}).</li>
 * <li><b>Fate</b> of a skill - {@link #fate}: magic, slows, bleeding of a fighter - never; an old blow - only as the finishing one.</li>
 * <li><b>Over-hit</b>: {@link #decide} - strike now when the blow is ready again by the end of the monster, else keep it until the
 * monster has less than {@value #MARGIN} of its damage left. In a party one bot finishes: everybody who keeps a blow bids
 * ({@link Track#bid}), the best bid is the finisher, a bid not renewed for {@value #BID_MS} ms is gone - the next one takes over.</li>
 * </ul>
 * PvP, sieges and raids by AiRaid do not come here; healers and buffers keep their old rotation.
 */
final class AiHuntSkills
{
	/** The finishing blow goes when the monster has at most this share of its damage left (random damage, more over-hit). */
	static final double MARGIN = 0.70;
	static final long BID_MS = 1500;
	/** A pause between two orders of one bot. */
	static final long ORDER_MS = 600;
	static final long REFRESH_MS = 15_000;
	/** A nuke at least this strong against the best one is a main nuke too (Hurricane and Death Spike). */
	static final double MAIN_SHARE = 0.90;
	/** A nuke with a reuse up to this fills the pause of the main one (Aura Bolt, Energy Bolt). */
	static final int FILLER_REUSE = 4000;
	/** An over-hit nuke with a longer reuse is kept for the end (Solar Flare, Shadow Flare). */
	static final int LONG_REUSE = 10_000;
	/** A mage below this share of HP uses its drains (Vampiric Claw, Curse Death Link). */
	static final double DRAIN_HP = 0.50;
	private static final int HEX = 122;
	/** What Hex gives (the datapack: P. Def. x 0.77 for 15 s): damage x 1 / 0.77. */
	static final double HEX_GAIN = (1 / 0.77) - 1;
	static final double HEX_SEC = 15;
	private static final long TRACK_MS = 60_000;

	/** What the hunt does with a skill. */
	enum Fate
	{
		/** The core's rotation. */
		ROTATION,
		/** A blow: cast from here, an over-hit one is kept for the end when it pays. */
		STRIKE,
		/** Only to finish (an over-hit blow too old to be worth its MP otherwise). */
		FINISH_ONLY,
		/** Between two main nukes, when the monster is in its range anyway. */
		FILLER,
		/** A drain - at low HP. */
		DRAIN,
		OUT
	}

	/**
	 * What the fate depends on.
	 * @param drain takes HP (Vampiric Claw, Drain Health) or grows with lost HP (Curse Death Link)
	 * @param rider damage with an effect on top (Sting's bleeding, the slow of Frost Bolt)
	 * @param obsolete its magic level is {@link AiTactics#OBSOLETE_GAP} or more below the bot
	 */
	record Kind(boolean damage, boolean magic, boolean drain, boolean rider, boolean overhit, int reuseMs, double power, boolean obsolete)
	{
	}

	enum Step
	{
		NOW,
		HOLD,
		FINISH
	}

	/** One monster: how fast it loses HP, who finishes it, what was cast at it. */
	static final class Track
	{
		private long _anchorAt;
		private double _anchorHp;
		private double _rate;
		private volatile long _seen;
		volatile boolean hexed;
		private final Map<String, Bid> _bids = new ConcurrentHashMap<>();
		private final Map<String, Integer> _casts = new TreeMap<>();

		/** HP per second it loses, 0 - not known yet. */
		synchronized double rate(double hp, long now)
		{
			_seen = now;
			if (_anchorAt == 0)
			{
				_anchorAt = now;
				_anchorHp = hp;
			}
			else if ((now - _anchorAt) >= 1500)
			{
				final double r = Math.max(0, ((_anchorHp - hp) * 1000) / (now - _anchorAt));
				_rate = _rate <= 0 ? r : (_rate + r) / 2;
				_anchorAt = now;
				_anchorHp = hp;
			}
			return _rate;
		}

		void bid(String bot, int party, double score, double damage, long now)
		{
			_bids.put(bot, new Bid(bot, party, score, damage, now));
		}

		/** The finisher of the party now, or {@code null}. */
		Bid best(int party, long now)
		{
			Bid best = null;
			for (Bid b : _bids.values())
			{
				if ((b.party() == party) && ((now - b.at()) <= BID_MS) && ((best == null) || (b.score() > best.score()) || ((b.score() == best.score()) && (b.bot().compareTo(best.bot()) < 0))))
				{
					best = b;
				}
			}
			return best;
		}

		synchronized void cast(String skill)
		{
			_casts.merge(skill, 1, Integer::sum);
		}

		synchronized String casts()
		{
			return _casts.isEmpty() ? "none" : _casts.toString();
		}
	}

	record Bid(String bot, int party, double score, double damage, long at)
	{
	}

	private static final Map<Integer, Track> TRACKS = new ConcurrentHashMap<>();
	private static final Map<String, Long> ORDERS = new ConcurrentHashMap<>();
	private static final Map<String, Long> REFRESHED = new ConcurrentHashMap<>();
	private static volatile long _purged;

	private AiHuntSkills()
	{
	}

	// ---------------------------------------------------------------- the pure rules

	/** The fate of a skill of the class's "nuke" / "slow" lists. {@code best} - {@link #best}. */
	static Fate fate(boolean fighter, Kind k, double best)
	{
		if (!k.damage() || k.rider())
		{
			return Fate.OUT;
		}
		if (fighter)
		{
			if (k.magic())
			{
				return Fate.OUT;
			}
			if (!k.obsolete())
			{
				return Fate.STRIKE;
			}
			// An old stab stays while there is nothing stronger (a Rogue of 52 without the 2nd profession: Mortal Blow).
			return k.overhit() ? Fate.FINISH_ONLY : (k.power() >= best) ? Fate.STRIKE : Fate.OUT;
		}
		if (k.drain())
		{
			return Fate.DRAIN;
		}
		if (kept(k))
		{
			return Fate.STRIKE;
		}
		if (k.power() >= (best * MAIN_SHARE))
		{
			return Fate.ROTATION;
		}
		return k.reuseMs() <= FILLER_REUSE ? Fate.FILLER : Fate.OUT;
	}

	/** An over-hit nuke with a long reuse - not a main one. */
	private static boolean kept(Kind k)
	{
		return k.overhit() && (k.reuseMs() > LONG_REUSE);
	}

	/** The power of the best blow of a fighter / the best main nuke of a mage. */
	static double best(boolean fighter, List<Kind> kinds)
	{
		if (fighter)
		{
			return kinds.stream().filter(k -> k.damage() && !k.magic() && !k.rider()).mapToDouble(Kind::power).max().orElse(0);
		}
		double best = 0;
		for (Kind k : kinds)
		{
			if (k.damage() && !k.rider() && !k.drain() && !kept(k))
			{
				best = Math.max(best, k.power());
			}
		}
		return best;
	}

	/**
	 * Strike now, keep the over-hit blow, or finish.
	 * @param hp HP of the monster now
	 * @param rate HP a second it loses (0 - not known yet)
	 * @param others the part of it that goes on while the bot casts (the party; 0 alone)
	 * @param damage the expected damage of the blow
	 * @param castSec until it hits
	 * @param reuseSec until it is ready again
	 * @param finishOnly an old blow: never before the end
	 */
	static Step decide(double hp, double rate, double others, double damage, double castSec, double reuseSec, boolean finishOnly)
	{
		final double atHit = hp - (others * castSec);
		if (atHit <= 0)
		{
			return Step.HOLD; // It dies before the blow lands.
		}
		if (atHit <= (damage * MARGIN))
		{
			return Step.FINISH;
		}
		if (finishOnly)
		{
			return Step.HOLD;
		}
		if (rate <= 0)
		{
			return atHit > (damage * 3) ? Step.NOW : Step.HOLD;
		}
		return (((atHit - damage) - (damage * MARGIN)) / rate) >= reuseSec ? Step.NOW : Step.HOLD;
	}

	/** May a bot that is not the finisher strike: the finisher's end is not taken away. */
	static boolean leavesEnd(double atHit, double damage, double finisherDamage)
	{
		return (atHit - damage) > (finisherDamage * MARGIN);
	}

	/** The worth of a finisher: the over-hit bonus it can bring (the core: up to 25 % of the monster's HP), a slow cast is worth less. */
	static double score(double damage, double maxHp, double castSec)
	{
		return Math.min(0.25, ((1 - MARGIN) * damage) / Math.max(1, maxHp)) - (0.02 * castSec);
	}

	/** Hex pays when what the fighters win by it is more than the time of the cast. {@code land} - the chance in %. */
	static boolean hexPays(double land, double lifeSec, int fighters, double castSec)
	{
		return ((land / 100) * HEX_GAIN * Math.min(HEX_SEC, Math.max(0, lifeSec - castSec)) * fighters) > castSec;
	}

	/** The filler fits in the pause of the main nuke. */
	static boolean fits(double mainReadySec, double fillerSec)
	{
		return mainReadySec >= (fillerSec * 0.4);
	}

	// ---------------------------------------------------------------- the skills of a bot

	static boolean fighter(Role role)
	{
		return (role == Role.WARRIOR) || (role == Role.TANK) || (role == Role.DAGGER) || (role == Role.ARCHER);
	}

	/** A bot this file decides for: a fighter or a damage mage with a class profile. */
	private static boolean mine(Player me, Profile pr, Role role)
	{
		return AiTactics.hasProfile(me) && (fighter(role) || (role == Role.NUKER) || ((role == Role.SUMMONER) && pr.ownNukes));
	}

	private static boolean drain(Skill s)
	{
		return s.hasEffectType(EffectType.HP_DRAIN, EffectType.DEATH_LINK);
	}

	private static Kind kind(Player me, Skill s)
	{
		return kind(me.getLevel(), s);
	}

	static Kind kind(int level, Skill s)
	{
		final boolean obsolete = (s.getMagicLevel() > 0) && ((level - s.getMagicLevel()) >= AiTactics.OBSOLETE_GAP);
		final boolean rider = s.hasEffectType(EffectType.DMG_OVER_TIME, EffectType.DMG_OVER_TIME_PERCENT, EffectType.DEBUFF);
		return new Kind(s.isDamage() || drain(s), s.isMagic() || s.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.HP_DRAIN), drain(s), rider, s.isOverhit(), s.getReuseDelay(), s.getPower(), obsolete);
	}

	/** The known skills of the class's lists the bot can use with its weapon and reagents, with their kinds. */
	private static List<Skill> known(Player me, Profile pr, boolean fighter)
	{
		final List<Skill> out = new ArrayList<>();
		for (int id : pr.list("nuke"))
		{
			final Skill s = me.getKnownSkill(id);
			if ((s != null) && s.isActive() && !s.isToggle() && (s.getTargetType() == TargetType.ONE) && ((s.getMpConsume() + s.getMpInitialConsume()) <= me.getMaxMp()) && AiTactics.fitsWeapon(me, s) && AiBuffs.hasReagents(me, s) && (fighter || !AiTactics.weak(me, pr, s)))
			{
				out.add(s);
			}
		}
		out.sort(Comparator.comparingDouble((Skill s) -> s.getPower()).reversed());
		return out;
	}

	private static List<Skill> byFate(Player me, Profile pr, Role role, Fate... fates)
	{
		final boolean fighter = fighter(role);
		final List<Skill> all = known(me, pr, fighter);
		final List<Kind> kinds = new ArrayList<>(all.size());
		for (Skill s : all)
		{
			kinds.add(kind(me, s));
		}
		final double best = best(fighter, kinds);
		final List<Skill> out = new ArrayList<>();
		for (int i = 0; i < all.size(); i++)
		{
			final Fate f = fate(fighter, kinds.get(i), best);
			for (Fate want : fates)
			{
				if (f == want)
				{
					out.add(all.get(i));
				}
			}
		}
		return out;
	}

	/**
	 * The attack skills of the core's rotation, or {@code null} - not a bot of this file (healers, buffers, no profile: the old rule). A
	 * mage always keeps something to cast: without a main nuke (a Necromancer without bones, an Orc Mystic) - its strongest skill.
	 */
	static List<Integer> rotation(Player me, Profile pr, Role role)
	{
		if (!mine(me, pr, role))
		{
			return null;
		}
		final List<Integer> out = new ArrayList<>();
		if (fighter(role))
		{
			return out; // The blows are cast from here (strike).
		}
		for (Skill s : byFate(me, pr, role, Fate.ROTATION))
		{
			out.add(s.getId());
		}
		if (out.isEmpty())
		{
			final List<Skill> rest = known(me, pr, false);
			if (!rest.isEmpty())
			{
				out.add(rest.get(0).getId());
			}
		}
		return out;
	}

	// ---------------------------------------------------------------- the tick of the hunt (AiTacticsFight.pveTick, every 300 ms)

	/** The rotation again every {@value #REFRESH_MS} ms: the bones ran out, another weapon in the hands. */
	static void refresh(AiBot bot, Player me, long now)
	{
		final Long last = REFRESHED.get(bot.getName());
		if ((last == null) || ((now - last) >= REFRESH_MS))
		{
			REFRESHED.put(bot.getName(), now);
			AiReflex.refreshAutoSkills(me);
		}
	}

	private static Monster target(Player me)
	{
		return (me.getTarget() instanceof Monster mob) && !mob.isAlikeDead() && !mob.isInsideZone(ZoneId.PEACE) && mob.isAutoAttackable(me) ? mob : null;
	}

	private static Track track(Creature mob, long now)
	{
		if ((now - _purged) > TRACK_MS)
		{
			_purged = now;
			TRACKS.values().removeIf(t -> (now - t._seen) > TRACK_MS);
		}
		return TRACKS.computeIfAbsent(mob.getObjectId(), k ->
		{
			final Track t = new Track();
			t._seen = now;
			return t;
		});
	}

	private static boolean usable(Player me, Monster mob, Skill s)
	{
		return !me.isSkillDisabled(s) && ((s.getMpConsume() + s.getMpInitialConsume()) <= me.getCurrentMp()) && ((s.getChargeConsumeCount() <= 0) || (me.getCharges() >= s.getChargeConsumeCount())) && s.checkCondition(me, mob, false);
	}

	/** The expected damage of the skill without a critical hit, by the formulas of the core (the soulshot / spiritshot on auto use counts). */
	static double damage(Player me, Creature mob, Skill s)
	{
		if (s.isMagic() || s.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.HP_DRAIN))
		{
			// Formulas.calcMagicDam rolls the resist and writes to both sides - only its main line here.
			final double shot = me.isChargedShot(ShotType.BLESSED_SPIRITSHOTS) ? 4 : me.isChargedShot(ShotType.SPIRITSHOTS) || !me.getAutoSoulShot().isEmpty() ? 2 : 1;
			return ((91 * Math.sqrt(me.getMAtk(mob, s) * shot)) / Math.max(1, mob.getMDef(me, s))) * s.getPower(me, mob, false, true);
		}
		final boolean soulshot = me.isChargedShot(ShotType.SOULSHOTS) || !me.getAutoSoulShot().isEmpty();
		if (s.getChargeConsumeCount() > 0)
		{
			// The datapack's EnergyDamage: the charges raise the whole blow.
			return ((me.getPAtk(mob) + s.getPower(me, mob, false, true)) * (soulshot ? 2 : 1) * (1 + ((me.getCharges() - 1) * 0.2)) * 77) / Math.max(1, mob.getPDef(me));
		}
		return Formulas.calcPhysDam(me, mob, s, Formulas.SHIELD_DEFENSE_FAILED, false, soulshot);
	}

	private static double castSec(Player me, Creature mob, Skill s)
	{
		final double way = Math.max(0, me.calculateDistance2D(mob) - s.getCastRange() - mob.getTemplate().getCollisionRadius() - me.getTemplate().getCollisionRadius());
		return (Formulas.calcAtkSpd(me, s, s.getHitTime()) / 1000.0) + (way / Math.max(50, me.getMoveSpeed()));
	}

	private static double reuseSec(Player me, Skill s)
	{
		return (s.getReuseDelay() * (333.0 / Math.max(1, s.isMagic() ? me.getMAtkSpd() : me.getPAtkSpd()))) / 1000;
	}

	/** The fighters of the party (the bot too) that hit this monster now. */
	private static int fighters(Player me, Monster mob)
	{
		int n = 1;
		if (me.isInParty())
		{
			for (Player p : me.getParty().getMembers())
			{
				if ((p != me) && !p.isDead() && (p.getTarget() == mob) && !AiGroup.isMystic(p) && (p.calculateDistance2D(mob) < 1000))
				{
					n++;
				}
			}
		}
		return n;
	}

	private static boolean order(AiBot bot, Player me, Monster mob, Skill s, String why, long now)
	{
		final Long last = ORDERS.get(bot.getName());
		if ((last != null) && ((now - last) < ORDER_MS))
		{
			return false;
		}
		ORDERS.put(bot.getName(), now);
		final boolean started = me.useMagic(s, false, false);
		if (started && AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "COMBAT", "SKILL " + why + ": " + s.getName() + " on " + mob.getName() + "#" + mob.getObjectId() + " hp " + (int) ((100 * mob.getCurrentHp()) / Math.max(1, mob.getMaxHp())) + "%");
		}
		return started;
	}

	/** The blow, the finishing over-hit, Hex, a drain. {@code true} - a cast started. */
	static boolean strike(AiBot bot, Player me)
	{
		final Profile pr = AiTactics.profile(me);
		final Role role = AiTactics.role(me);
		if (!mine(me, pr, role))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		refresh(bot, me, now);
		final Monster mob = target(me);
		if (mob == null)
		{
			return false;
		}
		final Track t = track(mob, now);
		final double hp = mob.getCurrentHp();
		final double rate = t.rate(hp, now);
		final boolean fighter = fighter(role);
		if (!fighter && (me.getCurrentHp() < (me.getMaxHp() * DRAIN_HP)))
		{
			for (Skill s : byFate(me, pr, role, Fate.DRAIN))
			{
				if (usable(me, mob, s))
				{
					return order(bot, me, mob, s, "drain", now);
				}
			}
		}
		final int hitters = fighters(me, mob);
		final double others = me.isInParty() ? (rate * (hitters - 1)) / hitters : 0;
		if (fighter && hex(bot, me, mob, t, hp, rate, hitters, now))
		{
			return true;
		}
		final List<Skill> blows = new ArrayList<>();
		for (Skill s : byFate(me, pr, role, Fate.STRIKE, Fate.FINISH_ONLY))
		{
			if (usable(me, mob, s))
			{
				blows.add(s);
			}
		}
		if (blows.isEmpty())
		{
			return false;
		}
		// The strongest over-hit blow that is ready is the one to finish with.
		Skill end = null;
		double endDamage = 0;
		for (Skill s : blows)
		{
			final double d = s.isOverhit() ? damage(me, mob, s) : 0;
			if (d > endDamage)
			{
				end = s;
				endDamage = d;
			}
		}
		Step step = Step.HOLD;
		final int party = me.isInParty() ? me.getParty().getLeaderObjectId() : 0;
		if (end != null)
		{
			final double cast = castSec(me, mob, end);
			step = mob.isRaid() ? Step.NOW : decide(hp, rate, others, endDamage, cast, reuseSec(me, end), kind(me, end).obsolete());
			if ((party != 0) && (step != Step.NOW))
			{
				t.bid(bot.getName(), party, score(endDamage, mob.getMaxHp(), cast), endDamage, now);
			}
		}
		final Bid finisher = party == 0 ? null : t.best(party, now);
		final boolean mineToEnd = (finisher == null) || finisher.bot().equals(bot.getName());
		if ((end != null) && (step == Step.FINISH) && mineToEnd)
		{
			return order(bot, me, mob, end, "finish", now);
		}
		final double keep = finisher != null ? finisher.damage() : (step != Step.NOW) ? endDamage : 0;
		for (Skill s : blows)
		{
			final boolean held = (s == end) && (step != Step.NOW) && mineToEnd;
			if (held || (kind(me, s).obsolete() && s.isOverhit()) || (!fighter && (step != Step.NOW)))
			{
				continue;
			}
			if ((keep <= 0) || leavesEnd(hp - (others * castSec(me, mob, s)), damage(me, mob, s), keep))
			{
				return order(bot, me, mob, s, "blow", now);
			}
		}
		return false;
	}

	/** Hex once a monster, when the party's fighters win more by it than the cast takes. */
	private static boolean hex(AiBot bot, Player me, Monster mob, Track t, double hp, double rate, int hitters, long now)
	{
		final Skill hex = me.getKnownSkill(HEX);
		if (t.hexed || (hex == null) || (rate <= 0) || !usable(me, mob, hex) || (mob.getEffectList().getBuffInfoByAbnormalType(AbnormalType.PD_DOWN) != null) || !hexPays(AiTacticsOdds.landChance(me, mob, hex), hp / rate, hitters, castSec(me, mob, hex)))
		{
			return false;
		}
		if (order(bot, me, mob, hex, "hex", now))
		{
			t.hexed = true;
			return true;
		}
		return false;
	}

	/**
	 * While a mage casts its nuke: the over-hit one goes right after it (the core's queue) when the nuke leaves the monster just enough -
	 * else the rotation starts the next nuke in the same moment and takes the end.
	 */
	static void whileCasting(AiBot bot, Player me)
	{
		final Profile pr = AiTactics.profile(me);
		final Role role = AiTactics.role(me);
		if (fighter(role) || !mine(me, pr, role) || (me.getQueuedSkill() != null))
		{
			return;
		}
		final Monster mob = target(me);
		final SkillUseHolder cast = me.getCurrentSkill();
		if ((mob == null) || (cast == null) || !cast.getSkill().isDamage())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final double after = mob.getCurrentHp() - damage(me, mob, cast.getSkill());
		if (after <= 0)
		{
			return;
		}
		for (Skill s : byFate(me, pr, role, Fate.STRIKE))
		{
			if ((s.getId() == cast.getSkillId()) || !s.isOverhit() || !usable(me, mob, s))
			{
				continue;
			}
			final double d = damage(me, mob, s);
			if (after > (d * MARGIN))
			{
				continue;
			}
			if (me.isInParty())
			{
				final Track t = track(mob, now);
				final int party = me.getParty().getLeaderObjectId();
				t.bid(bot.getName(), party, score(d, mob.getMaxHp(), castSec(me, mob, s)), d, now);
				final Bid best = t.best(party, now);
				if ((best != null) && !best.bot().equals(bot.getName()))
				{
					return;
				}
			}
			me.useMagic(s, false, false); // The cast is on: the core puts it into the queue.
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "COMBAT", "SKILL finish queued: " + s.getName() + " on " + mob.getName() + "#" + mob.getObjectId());
			}
			return;
		}
	}

	/** The pause of the main nuke: a short nuke, only at a monster in its range already. */
	static boolean fill(AiBot bot, Player me)
	{
		final Profile pr = AiTactics.profile(me);
		final Role role = AiTactics.role(me);
		if (fighter(role) || !mine(me, pr, role) || me.isCastingNow() || (me.getQueuedSkill() != null))
		{
			return false;
		}
		final Monster mob = target(me);
		if (mob == null)
		{
			return false;
		}
		double wait = Double.MAX_VALUE;
		for (Skill s : byFate(me, pr, role, Fate.ROTATION))
		{
			wait = Math.min(wait, me.isSkillDisabled(s) ? Math.max(0, me.getSkillRemainingReuseTime(s.getReuseHashCode())) / 1000.0 : 0);
		}
		if ((wait <= 0) || (wait == Double.MAX_VALUE))
		{
			return false;
		}
		for (Skill s : byFate(me, pr, role, Fate.FILLER))
		{
			if (usable(me, mob, s) && (me.calculateDistance2D(mob) <= s.getCastRange()) && fits(wait, Formulas.calcAtkSpd(me, s, s.getHitTime()) / 1000.0))
			{
				return order(bot, me, mob, s, "filler", System.currentTimeMillis());
			}
		}
		return false;
	}

	/** Is a slow worth its cast on a monster that runs at the bot: a mage - only when it lives through two more main nukes. */
	static boolean worthSlow(Player me, Creature mob)
	{
		final Profile pr = AiTactics.profile(me);
		final Role role = AiTactics.role(me);
		if (fighter(role) || !mine(me, pr, role))
		{
			return true;
		}
		final List<Skill> main = byFate(me, pr, role, Fate.ROTATION);
		return main.isEmpty() || (mob.getCurrentHp() > (2 * damage(me, mob, main.get(0))));
	}

	// ---------------------------------------------------------------- the journal

	/** The casts of a bot at monsters, for the KILL line (AiCombat.start). */
	static ConsumerEventListener listener(Player player, Object owner)
	{
		final Consumer<OnCreatureSkillUse> used = event ->
		{
			final Skill s = event.getSkill();
			if (AiDebugLog.on() && (s != null) && (event.getTarget() instanceof Monster mob))
			{
				track(mob, System.currentTimeMillis()).cast(s.getName());
			}
		};
		return new ConsumerEventListener(player, EventType.ON_CREATURE_SKILL_USE, used, owner);
	}

	/** The end of a KILL line: what everybody cast at the monster and the over-hit. The monster is forgotten. */
	static String killed(Attackable mob)
	{
		final Track t = TRACKS.remove(mob.getObjectId());
		final Creature by = mob.isOverhit() ? mob.getOverhitAttacker() : null;
		return ", casts " + (t == null ? "none" : t.casts()) + ", overhit " + (by == null ? "none" : Math.min(25, Math.round((100 * mob.getOverhitDamage()) / Math.max(1, mob.getMaxHp()))) + "% by " + by.getName());
	}

	/** The bot left the world. */
	static void forget(String bot)
	{
		ORDERS.remove(bot);
		REFRESHED.remove(bot);
	}
}
