/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 07.12b (user quiz 07.12): the main summon of a summoner is always a fighter; the buffer summons (Feline Queen 1331, Unicorn Seraphim
 * 1332) are called only to put their buffs - on the party, on a buyer, on the summoner himself when the buff helps him - and are sent away
 * again; the summoners sell those buffs like the other buffers (AiBuffs); the pet's shots follow the type of the live summon.
 * Body file (CLAUDE.md 2.3): core calls allowed - dismiss / call the summon, the summon's buff skill (as RequestActionUse#useSkill does for
 * the actions 1007 / 1008 / 1010 / 1011), the auto shot list.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.mechanics.skill.AbnormalType;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillHolder;
import org.l2jmobius.gameserver.util.StatSet;

/**
 * The buffer summon swap of a summoner and the pet's shots by the type of the summon (ARCHITECTURE 18zze).
 * <ul>
 * <li><b>Swap</b>: check (MP and crystals for the buffer and for the fighter's return, no reuse, no fight, nobody pressing, no siege / raid)
 * - dismiss the fighter (the conditions of the action 52) - call the buffer - wait for it - its Buff1 / Buff2 on the owner (a PARTY skill:
 * the owner and his party within 1000) - wait for the effect (at most {@value #MAX_TRIES} casts, reuse 8 s) - dismiss the buffer. The
 * fighter comes back by AiPet#summon in the field (in town nobody is called).</li>
 * <li><b>Own visit</b>: the buff of the pair most of the receivers within 1000 want, when one of them lacks it or has less than 10 min
 * of it, not more often than once in 30 min.</li>
 * <li><b>Sale</b>: AiBuffs offers the buff of the template ({@link #offered}) and its deal steps the swap ({@link #deal}).</li>
 * </ul>
 */
final class AiPetBuffs
{
	/** Summon Feline Queen / Summon Unicorn Seraphim (skills of the datapack, npcs 14251-14260 / 14435-14444). */
	static final int FELINE_QUEEN = 1331;
	static final int UNICORN_SERAPHIM = 1332;
	/** Buff1 / Buff2 of the templates: Blessing / Gift of Queen (critical / P. Atk and accuracy), Blessing / Gift of Seraphim (MP regeneration / magic reuse). */
	static final int BLESSING_OF_QUEEN = 4699;
	static final int GIFT_OF_QUEEN = 4700;
	static final int BLESSING_OF_SERAPHIM = 4702;
	static final int GIFT_OF_SERAPHIM = 4703;
	/** The magic level of Summon Feline Queen / Unicorn Seraphim level 1 - a summoner of this level sells their buffs. */
	static final int SELLER_LEVEL = 56;
	/** The affect range of the four buffs (PARTY, affectRange 1000). */
	static final int RANGE = 1000;
	/** Own visit: a receiver with less than this left (s) or without the buff wants it. */
	static final int LEFT_MIN_S = 10 * 60;
	/** Own visit: not more often than this per bot. */
	static final long VISIT_GAP_MS = 30 * 60_000L;
	/** Own visit: the receivers are looked at this often (not every tick of the pet). */
	static final long LOOK_GAP_MS = 15_000;
	/** Casts of the buff at most (then the buffer goes away). */
	static final int MAX_TRIES = 2;
	/** The buff's reuse (8 s; hitTime 4 s inside it) - the next try or the "did not land". */
	static final long REUSE_MS = 8_000;
	/** The buffer appears after the summon's hitTime of 15 s; longer - the swap is given up. */
	static final long APPEAR_WAIT_MS = 25_000;
	/** The fighter that cannot be dismissed (in combat, rooted) this long - the swap is given up. */
	static final long DISMISS_WAIT_MS = 5_000;
	/** The buffer that cannot be dismissed this long - left to the stray rule of AiPet#tick. */
	static final long RELEASE_WAIT_MS = 30_000;
	/**
	 * Review 07.12b: the oldest a phase may get (DISMISS {@value #DISMISS_WAIT_MS}, CALL {@value #CALL_MAX_MS}, APPEAR
	 * {@value #APPEAR_WAIT_MS}, CAST {@value #CAST_MAX_MS}, LAND {@value #LAND_MAX_MS}, RELEASE {@value #RELEASE_WAIT_MS} ms) - older: the swap
	 * is dropped; and a swap nobody stepped for {@value #STALE_MS} ms (the owner dead or sitting - AiPet#tick returns early) too.
	 */
	static final long CALL_MAX_MS = 5_000;
	static final long CAST_MAX_MS = 10_000;
	static final long LAND_MAX_MS = 15_000;
	static final long STALE_MS = 10_000;
	/** Own visits an hour at most - the small crystal line of the swap in AiPet#stock. */
	static final int VISITS_PER_HOUR = (int) (3_600_000L / VISIT_GAP_MS);
	/**
	 * The pet's shots an hour per shot of one hit: AiPet's 1 000 Beast Soulshots / 400 Blessed Beast Spiritshots an hour were measured with
	 * Kai / Merrow / Soulless (shots soul 3-4, spirit 2 a hit), so a unit is 1 000 / 3.5 and 400 / 2 - Kai of 76 (soul 4) ~1 140, Feline King
	 * (soul 2) ~570, Merrow / Magnus (spirit 2) 400.
	 */
	static final double SOUL_REFERENCE_SHOTS = 3.5;
	static final double SPIRIT_REFERENCE_SHOTS = 2;

	/** The steps of the swap. */
	enum Phase
	{
		IDLE,
		DISMISS,
		CALL,
		APPEAR,
		CAST,
		LAND,
		RELEASE
	}

	/** What a step of the swap does. */
	enum Act
	{
		NONE,
		UNSUMMON,
		SUMMON_BUFFER,
		CAST,
		DONE,
		ABORT
	}

	/** The swap for a deal of AiBuffs. */
	enum Step
	{
		WORKING,
		LANDED,
		FAILED
	}

	record Move(Phase phase, Act act)
	{
	}

	/**
	 * What a step sees.
	 * @param petOut a live summon
	 * @param petIsBuffer it is the buffer
	 * @param mayDismiss the action 52 would work (not rooted, not attacking, not in combat)
	 * @param casting the summon casts now
	 * @param landed the buff of this swap is fresh on the receiver
	 * @param tries casts of the buff so far
	 * @param sincePhase ms in this phase
	 * @param danger review 07.12b: a fight, a monster on the owner, a flight (AiPet#tick's {@code fighting}, in combat - the owner or the
	 *            summon, AiBot#isUnderAttack, AiHunt / AiCombat isFleeing)
	 * @param ownerDead the owner is dead
	 * @param gateOk the gate of the start holds again (checked before the buffer is called)
	 * @param sinceStep ms since the swap was stepped last
	 */
	record Facts(boolean petOut, boolean petIsBuffer, boolean mayDismiss, boolean casting, boolean landed, int tries, long sincePhase, boolean danger, boolean ownerDead, boolean gateOk, long sinceStep)
	{
		/** A calm step (no fight, the owner alive, the gate holds, stepped just now). */
		Facts(boolean petOut, boolean petIsBuffer, boolean mayDismiss, boolean casting, boolean landed, int tries, long sincePhase)
		{
			this(petOut, petIsBuffer, mayDismiss, casting, landed, tries, sincePhase, false, false, true, 0);
		}
	}

	/**
	 * The point of no return - what must hold before the fighter is dismissed.
	 * @param needBack the fighter comes back after (own visit; a deal - only when a fighter is out now)
	 * @param backMp a deal comes back in the field later - its MP is not counted
	 * @param fighterStuck the fighter out cannot be dismissed now
	 */
	record Gate(int mp, int bufferMp, int bufferItem, int bufferCount, long bufferHave, boolean bufferReuse, boolean needBack, boolean backKnown, int backMp, int backItem, int backCount, long backHave, boolean backReuse, boolean fighting, boolean pressed, boolean siegeOrRaid, boolean fighterStuck)
	{
	}

	/** Auto shots to switch on / off. */
	record Shots(List<Integer> add, List<Integer> remove)
	{
	}

	private final AiPet _pet;
	private final AiBot _bot;
	private Phase _phase = Phase.IDLE;
	private boolean _deal;
	private Player _receiver;
	private Skill _buff;
	private Skill _buffer;
	private int _tries;
	private boolean _landed;
	private long _at;
	/** Review 07.12b: when the swap was stepped last (0 - not yet). */
	private long _lastStep;
	private long _lastVisit;
	private long _nextLook;
	/** The end of the last deal swap, picked up by the deal's next pump. */
	private Step _dealResult;
	private long _dealResultAt;
	/** A deal's result not picked up this long is dropped (the deal is gone). */
	private static final long DEAL_RESULT_KEEP_MS = 60_000;
	private Player _dealFor;
	private int _dealSkill;
	private long _lastLog;

	AiPetBuffs(AiPet pet, AiBot bot)
	{
		_pet = pet;
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "PET", text);
	}

	// ---------------------------------------------------------------- pure rules (PetBuffsTest)

	static boolean isSummonBuff(int skillId)
	{
		return (skillId == BLESSING_OF_QUEEN) || (skillId == GIFT_OF_QUEEN) || (skillId == BLESSING_OF_SERAPHIM) || (skillId == GIFT_OF_SERAPHIM);
	}

	/** A summoner sells the buffs of his buffer: Lv {@value #SELLER_LEVEL}+ with Summon Feline Queen or Summon Unicorn Seraphim learned. */
	static boolean summonSeller(int level, boolean knowsBuffer)
	{
		return knowsBuffer && (level >= SELLER_LEVEL);
	}

	/**
	 * The buff of the pair for these receivers (the summoner and his party within {@value #RANGE}): Feline Queen - archers and daggers
	 * most - Blessing of Queen (critical), other fighters - Gift of Queen (P. Atk, accuracy), no fighter at all - nothing (both are physical);
	 * Unicorn Seraphim - Blessing of Seraphim (MP regeneration), on a raid / siege with the nukers at least as many as the other mystics -
	 * Gift of Seraphim (magic reuse).
	 * @return the skill id or 0
	 */
	static int choose(int bufferSkillId, List<AiBuffs.Profile> receivers, boolean raidOrSiege)
	{
		if (bufferSkillId == FELINE_QUEEN)
		{
			int sharp = 0;
			int other = 0;
			for (AiBuffs.Profile pr : receivers)
			{
				if ((pr == AiBuffs.ARCHER) || (pr == AiBuffs.DAGGER))
				{
					sharp++;
				}
				else if (!pr.mage())
				{
					other++;
				}
			}
			if ((sharp + other) == 0)
			{
				return 0;
			}
			return sharp > other ? BLESSING_OF_QUEEN : GIFT_OF_QUEEN;
		}
		if (bufferSkillId == UNICORN_SERAPHIM)
		{
			int mystics = 0;
			int nukers = 0;
			for (AiBuffs.Profile pr : receivers)
			{
				if (pr.mage())
				{
					mystics++;
					if (pr == AiBuffs.MAGE)
					{
						nukers++;
					}
				}
			}
			if (mystics == 0)
			{
				return 0;
			}
			return raidOrSiege && (nukers > 0) && (nukers >= (mystics - nukers)) ? GIFT_OF_SERAPHIM : BLESSING_OF_SERAPHIM;
		}
		return 0;
	}

	/** The buff of this buffer helps this receiver: the Queen's - a fighter, the Seraphim's - a mystic. */
	static boolean useful(int bufferSkillId, AiBuffs.Profile pr)
	{
		return bufferSkillId == FELINE_QUEEN ? !pr.mage() : (bufferSkillId == UNICORN_SERAPHIM) && pr.mage();
	}

	/**
	 * An own visit is due: one of the receivers the buff helps lacks it or has less than {@value #LEFT_MIN_S} s of it, and the last visit was
	 * {@value #VISIT_GAP_MS} ms ago or never.
	 * @param leftS seconds of the buff left on each useful receiver (0 - none)
	 */
	static boolean due(int[] leftS, long lastVisit, long now)
	{
		if ((lastVisit > 0) && ((now - lastVisit) < VISIT_GAP_MS))
		{
			return false;
		}
		for (int left : leftS)
		{
			if (left < LEFT_MIN_S)
			{
				return true;
			}
		}
		return false;
	}

	/** @return null - the swap may start; else why not */
	static String refusal(Gate g)
	{
		if (g.siegeOrRaid())
		{
			return "siege / raid";
		}
		if (g.fighting())
		{
			return "in a fight";
		}
		if (g.pressed())
		{
			return "a monster on the summoner";
		}
		if (g.fighterStuck())
		{
			return "the fighter cannot be dismissed";
		}
		if (g.bufferReuse())
		{
			return "the buffer summon on reuse";
		}
		if (g.needBack() && !g.backKnown())
		{
			return "no fighter to call back";
		}
		if (g.needBack() && g.backReuse())
		{
			return "the fighter's summon on reuse";
		}
		if ((g.bufferMp() + (g.needBack() ? g.backMp() : 0)) > g.mp())
		{
			return "MP";
		}
		final Map<Integer, Long> need = new HashMap<>();
		if ((g.bufferItem() > 0) && (g.bufferCount() > 0))
		{
			need.merge(g.bufferItem(), (long) g.bufferCount(), Long::sum);
		}
		if (g.needBack() && (g.backItem() > 0) && (g.backCount() > 0))
		{
			need.merge(g.backItem(), (long) g.backCount(), Long::sum);
		}
		for (Map.Entry<Integer, Long> e : need.entrySet())
		{
			final long have = e.getKey() == g.bufferItem() ? g.bufferHave() : g.backHave();
			if (have < e.getValue())
			{
				return e.getKey() == g.bufferItem() && (g.backItem() == g.bufferItem()) && g.needBack() ? "crystals for the buffer and the fighter's return" : e.getKey() == g.bufferItem() ? "crystals for the buffer" : "crystals for the fighter's return";
			}
		}
		return null;
	}

	/** One step of the swap (the order: dismiss the fighter, call the buffer, wait, cast - at most {@value #MAX_TRIES} - wait the effect, dismiss the buffer). */
	static Move next(Phase phase, Facts f)
	{
		if (phase == Phase.IDLE)
		{
			return new Move(Phase.IDLE, Act.NONE);
		}
		// Review 07.12b: a fight / a flight, the owner's death, a swap nobody stepped - dropped at once; a buffer already out stays the
		// summon till the fight is over (a weak summon beats none) - the stray rule of AiPet#tick sends it away out of a fight.
		if (f.danger() || f.ownerDead() || (f.sinceStep() > STALE_MS))
		{
			return new Move(Phase.IDLE, Act.ABORT);
		}
		if (f.sincePhase() > maxAge(phase))
		{
			return new Move(Phase.IDLE, phase == Phase.RELEASE ? Act.DONE : Act.ABORT);
		}
		switch (phase)
		{
			case DISMISS:
			{
				if (!f.petOut())
				{
					return new Move(Phase.CALL, Act.NONE);
				}
				if (f.petIsBuffer())
				{
					return new Move(Phase.APPEAR, Act.NONE);
				}
				if (f.mayDismiss())
				{
					return new Move(Phase.CALL, Act.UNSUMMON);
				}
				return f.sincePhase() > DISMISS_WAIT_MS ? new Move(Phase.IDLE, Act.ABORT) : new Move(Phase.DISMISS, Act.NONE);
			}
			case CALL:
			{
				if (f.petOut())
				{
					if (f.petIsBuffer())
					{
						return new Move(Phase.APPEAR, Act.NONE);
					}
					return f.sincePhase() > DISMISS_WAIT_MS ? new Move(Phase.IDLE, Act.ABORT) : new Move(Phase.CALL, Act.NONE); // The dismissed fighter is still going.
				}
				// Review 07.12b: the gate once more before the buffer is called (siege / raid, crystals for the return, MP).
				return f.gateOk() ? new Move(Phase.APPEAR, Act.SUMMON_BUFFER) : new Move(Phase.IDLE, Act.ABORT);
			}
			case APPEAR:
			{
				if (f.petOut() && f.petIsBuffer() && !f.casting())
				{
					return new Move(Phase.CAST, Act.NONE);
				}
				return f.sincePhase() > APPEAR_WAIT_MS ? new Move(Phase.IDLE, Act.ABORT) : new Move(Phase.APPEAR, Act.NONE);
			}
			case CAST:
			{
				if (!f.petOut() || !f.petIsBuffer())
				{
					return new Move(Phase.IDLE, Act.DONE); // The buffer is gone (killed, dismissed).
				}
				if (f.casting())
				{
					return new Move(Phase.CAST, Act.NONE);
				}
				if (f.tries() >= MAX_TRIES)
				{
					return new Move(Phase.RELEASE, Act.NONE);
				}
				return new Move(Phase.LAND, Act.CAST);
			}
			case LAND:
			{
				if (f.landed())
				{
					return new Move(Phase.RELEASE, Act.NONE);
				}
				if (!f.petOut() || !f.petIsBuffer())
				{
					return new Move(Phase.IDLE, Act.DONE);
				}
				if (f.casting() || (f.sincePhase() < REUSE_MS))
				{
					return new Move(Phase.LAND, Act.NONE);
				}
				return f.tries() < MAX_TRIES ? new Move(Phase.CAST, Act.NONE) : new Move(Phase.RELEASE, Act.NONE);
			}
			case RELEASE:
			{
				if (!f.petOut() || !f.petIsBuffer())
				{
					return new Move(Phase.IDLE, Act.DONE);
				}
				if (f.mayDismiss())
				{
					return new Move(Phase.IDLE, Act.UNSUMMON);
				}
				return f.sincePhase() > RELEASE_WAIT_MS ? new Move(Phase.IDLE, Act.DONE) : new Move(Phase.RELEASE, Act.NONE);
			}
			default:
			{
				return new Move(Phase.IDLE, Act.NONE);
			}
		}
	}

	/** Review 07.12b: the oldest a phase may get. */
	static long maxAge(Phase phase)
	{
		return switch (phase)
		{
			case DISMISS -> DISMISS_WAIT_MS;
			case CALL -> CALL_MAX_MS;
			case APPEAR -> APPEAR_WAIT_MS;
			case CAST -> CAST_MAX_MS;
			case LAND -> LAND_MAX_MS;
			case RELEASE -> RELEASE_WAIT_MS;
			default -> Long.MAX_VALUE;
		};
	}

	/** Review 07.12b: a swap holds the pet (AiPet#tick only steps it); IDLE - the main summon works at once (no visit pause on it). */
	static boolean holdsPet(Phase phase)
	{
		return phase != Phase.IDLE;
	}

	/** The buff is fresh on the receiver: at least 90 % of its time left (a cast just landed, not an old one of the same skill). */
	static boolean fresh(int leftS, int abnormalS)
	{
		return (leftS > 0) && (leftS >= (abnormalS * 0.9));
	}

	/**
	 * The pet's shots by the type of the live summon: a fighter - Beast Soulshot; a mage - Blessed Beast Spiritshot (without it Beast
	 * Spiritshot); the buffer - none. The other pet shots on the auto list go off.
	 */
	static Shots shotOrders(AiPet.Type type, Set<Integer> inBag, Set<Integer> active)
	{
		final Set<Integer> want = new HashSet<>();
		if (type == AiPet.Type.FIGHTER)
		{
			want.add(AiPet.BEAST_SOULSHOT);
		}
		else if (type == AiPet.Type.MAGE)
		{
			want.add(inBag.contains(AiPet.BLESSED_BEAST_SPIRITSHOT) || !inBag.contains(AiPet.BEAST_SPIRITSHOT) ? AiPet.BLESSED_BEAST_SPIRITSHOT : AiPet.BEAST_SPIRITSHOT);
		}
		final List<Integer> add = new ArrayList<>();
		final List<Integer> remove = new ArrayList<>();
		for (int id : new int[]
		{
			AiPet.BEAST_SOULSHOT,
			AiPet.BLESSED_BEAST_SPIRITSHOT,
			AiPet.BEAST_SPIRITSHOT
		})
		{
			if (want.contains(id))
			{
				if (inBag.contains(id) && !active.contains(id))
				{
					add.add(id);
				}
			}
			else if (active.contains(id))
			{
				remove.add(id);
			}
		}
		return new Shots(add, remove);
	}

	/** Beast Soulshots an hour of a fighter with {@code soulShots} a hit (the template's &lt;shots soul&gt;). */
	static double soulPerHour(int soulShots)
	{
		return (AiPet.PET_SOULSHOTS_PER_HOUR * soulShots) / SOUL_REFERENCE_SHOTS;
	}

	/** Blessed Beast Spiritshots an hour of a mage summon with {@code spiritShots} a cast (the template's &lt;shots spirit&gt;). */
	static double spiritPerHour(int spiritShots)
	{
		return (AiPet.PET_SPIRITSHOTS_PER_HOUR * spiritShots) / SPIRIT_REFERENCE_SHOTS;
	}

	// ---------------------------------------------------------------- the skills of the bot

	/** The buffer summon the bot knows (Feline Queen / Unicorn Seraphim), or null. */
	static Skill bufferSkill(Player p)
	{
		for (int id : new int[]
		{
			FELINE_QUEEN,
			UNICORN_SERAPHIM
		})
		{
			final Skill s = p.getKnownSkill(id);
			final AiPet.Info i = AiPet.info(s);
			if ((i != null) && (i.type() == AiPet.Type.BUFFER))
			{
				return s;
			}
		}
		return null;
	}

	/** The Buff1 / Buff2 skill (its level) of the template this summon skill calls that has this id, or null. */
	static Skill templateBuff(Skill summonSkill, int buffId)
	{
		final AiPet.Info i = AiPet.info(summonSkill);
		final NpcTemplate t = i == null ? null : NpcData.getInstance().getTemplate(i.id());
		final StatSet params = t == null ? null : t.getParameters();
		if (params == null)
		{
			return null;
		}
		for (String key : new String[]
		{
			"Buff1",
			"Buff2"
		})
		{
			final SkillHolder h = params.getSkillHolder(key);
			if ((h != null) && (h.getSkillId() == buffId))
			{
				return h.getSkill();
			}
		}
		return null;
	}

	/** A summoner who sells the buffs of his buffer (AiBuffs.sellsBuffs). */
	static boolean sellsSummonBuffs(Player p)
	{
		return summonSeller(p.getLevel(), bufferSkill(p) != null);
	}

	/** The skill the fighter comes back with - the one AiPet#summon would take (the best with its crystals in the bag; else the best). */
	private static Skill backSkill(Player me)
	{
		final List<Skill> all = AiPet.servitorSkills(me);
		for (Skill s : all)
		{
			if (!AiPet.info(s).corpse() && ((s.getItemConsumeId() <= 0) || (s.getItemConsumeCount() <= 0) || (have(me, s.getItemConsumeId()) >= s.getItemConsumeCount())))
			{
				return s;
			}
		}
		return all.isEmpty() ? null : all.get(0);
	}

	private static long have(Player me, int itemId)
	{
		return itemId <= 0 ? 0 : me.getInventory().getInventoryItemCount(itemId, -1);
	}

	private static int mpOf(Skill s)
	{
		return s.getMpConsume() + s.getMpInitialConsume();
	}

	/** The action 52 would dismiss it (RequestActionUse: not rooted, not attacking, not in combat). */
	static boolean mayDismiss(Summon pet)
	{
		return !pet.isMovementDisabled() && !pet.isAttackingNow() && !pet.isInCombat();
	}

	/** @return null - the swap may start now; else why not */
	String gateFor(Player me, boolean deal)
	{
		final Skill buffer = bufferSkill(me);
		if (buffer == null)
		{
			return "no buffer summon";
		}
		final Summon pet = me.getSummon();
		final boolean out = (pet != null) && !pet.isDead();
		final boolean fighterOut = out && (AiPet.typeOf(pet) != AiPet.Type.BUFFER);
		final boolean needBack = !deal || fighterOut;
		final Skill back = backSkill(me);
		return refusal(new Gate((int) me.getCurrentMp(), mpOf(buffer), buffer.getItemConsumeId(), buffer.getItemConsumeCount(), have(me, buffer.getItemConsumeId()), me.isSkillDisabled(buffer), needBack, back != null, (back == null) || deal ? 0 : mpOf(back), back == null ? 0 : back.getItemConsumeId(), back == null ? 0 : back.getItemConsumeCount(), back == null ? 0 : have(me, back.getItemConsumeId()), (back != null) && !deal && me.isSkillDisabled(back), me.isInCombat() || (out && pet.isInCombat()), _bot.isUnderAttack(), AiSiege.busy(_bot) || AiRaid.busy(_bot), fighterOut && !mayDismiss(pet)));
	}

	/**
	 * AiBuffs#bestOfIds: the buff of the summoner's buffer template with this id (its level), when the swap may start now (or runs); null -
	 * not a summon buff, not this summoner's buffer, not a bot, or the swap cannot be done now.
	 */
	static Skill offered(Player seller, int skillId)
	{
		if ((seller == null) || !isSummonBuff(skillId) || (seller.getLevel() < SELLER_LEVEL))
		{
			return null;
		}
		final Skill buffer = bufferSkill(seller);
		final Skill k = buffer == null ? null : templateBuff(buffer, skillId);
		if (k == null)
		{
			return null;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(seller.getName());
		if ((bot == null) || (bot.getPlayer() != seller))
		{
			return null;
		}
		final AiPetBuffs swap = bot.getPet().buffs();
		return swap.busy() || (swap.gateFor(seller, true) == null) ? k : null;
	}

	/** The advert of a summoner (AiBuffs#advertise): the Buff1 of his buffer if he can sell it now, else null. */
	static Skill advertised(Player p)
	{
		final Skill buffer = bufferSkill(p);
		if (buffer == null)
		{
			return null;
		}
		return offered(p, buffer.getId() == FELINE_QUEEN ? BLESSING_OF_QUEEN : BLESSING_OF_SERAPHIM);
	}

	/** The words of the advert. */
	static String advertWords(Skill buff)
	{
		final int id = buff.getId();
		return (id == BLESSING_OF_QUEEN) || (id == GIFT_OF_QUEEN) ? "баф Королевы кошек (крит / атака)" : "баф Серафима (реген MP / откат)";
	}

	// ---------------------------------------------------------------- the swap

	synchronized boolean busy()
	{
		return holdsPet(_phase);
	}

	/**
	 * AiPet#tick in the field: an own visit for the summoner and his party when it is due and the swap may start.
	 * @return the swap started
	 */
	synchronized boolean startSelf(Player me, long now)
	{
		if ((_dealResult != null) && ((now - _dealResultAt) > DEAL_RESULT_KEEP_MS))
		{
			_dealResult = null; // The deal is gone (the buyer left) - its result is nobody's.
		}
		if ((_phase != Phase.IDLE) || (_dealResult != null) || (now < _nextLook) || ((_lastVisit > 0) && ((now - _lastVisit) < VISIT_GAP_MS)))
		{
			return false;
		}
		_nextLook = now + LOOK_GAP_MS;
		final Skill buffer = bufferSkill(me);
		if (buffer == null)
		{
			return false;
		}
		final List<Player> group = new ArrayList<>();
		group.add(me);
		if (me.isInParty())
		{
			for (Player m : me.getParty().getMembers())
			{
				if ((m != null) && (m != me) && !m.isDead() && (me.calculateDistance3D(m) <= RANGE))
				{
					group.add(m);
				}
			}
		}
		final List<AiBuffs.Profile> profiles = new ArrayList<>();
		for (Player m : group)
		{
			profiles.add(AiBuffs.profileOf(m));
		}
		final int id = choose(buffer.getId(), profiles, AiSiege.busy(_bot) || AiRaid.busy(_bot));
		final Skill k = id == 0 ? null : templateBuff(buffer, id);
		if (k == null)
		{
			return false;
		}
		final AbnormalType type = k.getAbnormalType();
		final List<Integer> lefts = new ArrayList<>();
		for (int i = 0; i < group.size(); i++)
		{
			if (useful(buffer.getId(), profiles.get(i)))
			{
				final BuffInfo on = group.get(i).getEffectList().getBuffInfoByAbnormalType(type);
				lefts.add(on == null ? 0 : on.getTime());
			}
		}
		if (!due(lefts.stream().mapToInt(Integer::intValue).toArray(), _lastVisit, now))
		{
			return false;
		}
		final String why = gateFor(me, false);
		if (why != null)
		{
			if (dbg() && ((now - _lastLog) > 300_000))
			{
				_lastLog = now;
				dbg("buffer " + buffer.getName() + " for " + k.getName() + " not now: " + why);
			}
			return false;
		}
		_lastVisit = now;
		start(me, buffer, k, me, false, now);
		_bot.event("pet", "позвал" + _bot.getPersona().g("", "а") + " " + buffer.getName().replace("Summon ", "") + " - баф " + k.getName() + (group.size() > 1 ? " на пати" : ""));
		return true;
	}

	/**
	 * A deal of AiBuffs casts a summon buff: the swap starts (its gate failed - FAILED), runs (WORKING - no tries spent), ends (LANDED /
	 * FAILED). In town the buffer goes away and no fighter is called - AiPet#summon brings it back in the field.
	 */
	synchronized Step deal(Player me, Skill k, Player receiver, long now)
	{
		if (_phase != Phase.IDLE)
		{
			step(me, now, false);
			if ((_phase != Phase.IDLE) || !_deal || (_receiver != receiver) || (_buff.getId() != k.getId()))
			{
				return Step.WORKING; // Another swap (an own visit, another deal) runs first, or this one goes on - no tries spent.
			}
		}
		if ((_dealResult != null) && ((now - _dealResultAt) > DEAL_RESULT_KEEP_MS))
		{
			_dealResult = null; // Its deal is gone.
		}
		if (_dealResult != null)
		{
			// Review 07.12b: the result belongs to its deal (the receiver and the buff); another deal waits for it to be picked up.
			if ((_dealFor != receiver) || (_dealSkill != k.getId()))
			{
				return Step.WORKING;
			}
			final Step result = _dealResult;
			_dealResult = null;
			return result;
		}
		final Skill buffer = bufferSkill(me);
		final String why = buffer == null ? "no buffer summon" : gateFor(me, true);
		if (why != null)
		{
			if (dbg())
			{
				dbg("sale of " + k.getName() + " to " + receiver.getName() + " impossible now: " + why);
			}
			return Step.FAILED;
		}
		start(me, buffer, k, receiver, true, now);
		step(me, now, false);
		return Step.WORKING;
	}

	private void start(Player me, Skill buffer, Skill k, Player receiver, boolean deal, long now)
	{
		_buffer = buffer;
		_buff = k;
		_receiver = receiver;
		_deal = deal;
		_tries = 0;
		_landed = false;
		final Summon pet = me.getSummon();
		_phase = (pet != null) && !pet.isDead() ? Phase.DISMISS : Phase.CALL;
		_at = now;
		_lastStep = 0;
		if (dbg())
		{
			dbg("swap: " + buffer.getName() + " for " + k.getName() + " on " + receiver.getName() + (deal ? " (sale)" : " (own visit)") + (_phase == Phase.DISMISS ? ", " + pet.getName() + " goes away" : ""));
		}
	}

	/**
	 * One step of a running swap (AiPet#tick every second, the deal's pump).
	 * @param fighting AiPet#tick's: the bot fights a player or flees (AiCombat)
	 * @return an order was given
	 */
	synchronized boolean step(Player me, long now, boolean fighting)
	{
		if (_phase == Phase.IDLE)
		{
			return false;
		}
		final Summon pet = me.getSummon();
		final boolean out = (pet != null) && !pet.isDead();
		final boolean isBuffer = out && (AiPet.typeOf(pet) == AiPet.Type.BUFFER);
		if ((_phase == Phase.LAND) && !_landed && (_receiver != null))
		{
			final BuffInfo on = _receiver.getEffectList().getBuffInfoByAbnormalType(_buff.getAbnormalType());
			_landed = (on != null) && (on.getSkill() != null) && (on.getSkill().getId() == _buff.getId()) && fresh(on.getTime(), _buff.getAbnormalTime());
		}
		// Review 07.12b: the same danger the gate looks at on the start, plus a flight; the gate again before the buffer is called.
		final boolean danger = fighting || me.isInCombat() || (out && pet.isInCombat()) || _bot.isUnderAttack() || _bot.getHunt().isFleeing() || _bot.getCombat().isFleeing();
		final boolean gateOk = (_phase != Phase.CALL) || out || (gateFor(me, _deal) == null);
		final long sinceStep = _lastStep == 0 ? 0 : now - _lastStep;
		_lastStep = now;
		final Move m = next(_phase, new Facts(out, isBuffer, out && mayDismiss(pet), out && pet.isCastingNow(), _landed, _tries, now - _at, danger, me.isDead(), gateOk, sinceStep));
		boolean acted = false;
		switch (m.act())
		{
			case UNSUMMON:
			{
				pet.unSummon(me);
				acted = true;
				break;
			}
			case SUMMON_BUFFER:
			{
				if (!_pet.cast(me, me, _buffer, "buffer"))
				{
					finish(false, "the core refused " + _buffer.getName());
					return false;
				}
				acted = true;
				break;
			}
			case CAST:
			{
				// As RequestActionUse#useSkill (actions 1007 / 1008 / 1010 / 1011): the owner is the target, the PARTY skill covers his party.
				pet.setTarget(me);
				final boolean ok = pet.useMagic(_buff, false, false);
				_tries++;
				acted = true;
				if (dbg())
				{
					dbg("swap: " + pet.getName() + " casts " + _buff.getName() + " (" + _buff.getLevel() + "), try " + _tries + (ok ? "" : " - REFUSED by the core"));
				}
				break;
			}
			case ABORT:
			{
				finish(false, "given up in " + _phase);
				return false;
			}
			default:
			{
				break;
			}
		}
		if (m.phase() != _phase)
		{
			_phase = m.phase();
			_at = now;
		}
		if ((_phase == Phase.IDLE) && (m.act() != Act.ABORT))
		{
			finish(_landed, _landed ? "" : "did not land after " + _tries + " tries");
		}
		return acted;
	}

	private void finish(boolean landed, String why)
	{
		_phase = Phase.IDLE;
		if (_deal)
		{
			_dealResult = landed ? Step.LANDED : Step.FAILED;
			_dealResultAt = System.currentTimeMillis();
			_dealFor = _receiver;
			_dealSkill = _buff == null ? 0 : _buff.getId();
		}
		if (dbg())
		{
			dbg("swap over: " + (_buff == null ? "-" : _buff.getName()) + (landed ? " landed" : " - " + why) + (_deal ? "" : "; the fighter comes back by the summon of the field"));
		}
		_receiver = null;
	}

	// ---------------------------------------------------------------- the pet's shots and supplies

	/** AiPet#tick: the auto shots of the live summon by its type. */
	static void shots(Player me)
	{
		final Summon pet = me.getSummon();
		if ((pet == null) || pet.isDead())
		{
			return;
		}
		final Set<Integer> inBag = new HashSet<>();
		for (int id : new int[]
		{
			AiPet.BEAST_SOULSHOT,
			AiPet.BLESSED_BEAST_SPIRITSHOT,
			AiPet.BEAST_SPIRITSHOT
		})
		{
			if (me.getInventory().getItemByItemId(id) != null)
			{
				inBag.add(id);
			}
		}
		final Shots o = shotOrders(AiPet.typeOf(pet), inBag, me.getAutoSoulShot());
		for (int id : o.add())
		{
			me.addAutoSoulShot(id);
		}
		for (int id : o.remove())
		{
			me.removeAutoSoulShot(id);
		}
	}

	/**
	 * AiPet#stock: the shot line of the main fighter (its type and its template's shots a hit) and the small crystal line of the swap
	 * (the buffer's crystals and the fighter's return {@value #VISITS_PER_HOUR} times an hour).
	 */
	static void supplies(Player p, Map<Integer, AiSupply.Use> out)
	{
		final List<Skill> fighters = AiPet.servitorSkills(p);
		if (fighters.isEmpty())
		{
			return;
		}
		final Skill main = fighters.get(0);
		final AiPet.Info i = AiPet.info(main);
		final NpcTemplate t = NpcData.getInstance().getTemplate(i.id());
		if (t != null)
		{
			if (i.type() == AiPet.Type.MAGE)
			{
				if (t.getSpiritShot() > 0)
				{
					out.put(AiPet.BLESSED_BEAST_SPIRITSHOT, new AiSupply.Use(AiSupply.Group.PET, spiritPerHour(t.getSpiritShot())));
				}
			}
			else if (t.getSoulShot() > 0)
			{
				out.put(AiPet.BEAST_SOULSHOT, new AiSupply.Use(AiSupply.Group.PET, soulPerHour(t.getSoulShot())));
			}
		}
		final Skill buffer = bufferSkill(p);
		if (buffer == null)
		{
			return;
		}
		for (Skill s : new Skill[]
		{
			buffer,
			main
		})
		{
			if (AiPet.isPetCrystal(s.getItemConsumeId()) && (s.getItemConsumeCount() > 0))
			{
				out.merge(s.getItemConsumeId(), new AiSupply.Use(AiSupply.Group.PET, VISITS_PER_HOUR * s.getItemConsumeCount()), AiSupply::stronger);
			}
		}
	}
}
