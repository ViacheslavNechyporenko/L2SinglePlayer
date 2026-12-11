package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Core 07.12b harness (user quiz 07.12): the summoner's main summon is a fighter, the buffer (Feline Queen / Unicorn Seraphim) is called only
 * for its buffs - the type of a servitor, the order of the main summons, the point of no return of the swap, the buff of the pair for the
 * receivers, how often an own visit is due, the steps of the swap, the pet's shots by type and their rate, the sale (AiBuffs slots and
 * profiles). Pure rules of AiPet / AiPetBuffs / AiBuffs on simple inputs - no game, no database; the template numbers are the datapack's
 * (stats/npcs 14200-14299, 14400-14499, 14800-14899; stats/skills 01200-01299, 01300-01399, 01400-01499, 05100-05199).
 * <p>
 * Run: {@code javac -d <out> -cp <module classes>;server\libs\* PetBuffsTest.java}, {@code java -cp <out>;<module classes>;server\libs\*
 * org.l2jmobius.gameserver.aibots.PetBuffsTest}.
 */
public class PetBuffsTest
{
	static int ok;
	static int bad;

	static final long MIN = 60_000L;
	static final long T0 = 1_900_000_000_000L;
	static final int C = 1459;
	static final int A = 1461;

	static void check(boolean c, String what)
	{
		if (c)
		{
			ok++;
			System.out.println("ok   " + what);
		}
		else
		{
			bad++;
			System.out.println("FAIL " + what);
		}
	}

	/** A servitor of the datapack: score by its template and summon skill, type by its parameters / skills. */
	static AiPet.Info servitor(int npcId, double pAtk, double mAtk, double keep, AiPet.Type type)
	{
		// attackSpeed 253 for all of them; the M. Atk. speed is the template default 333 (CreatureTemplate, no castSpeed in the xml).
		return new AiPet.Info(AiPet.Kind.SERVITOR, npcId, AiPet.score(pAtk, 253, mAtk, 333, keep, false), false, keep, 0, type);
	}

	static AiPetBuffs.Gate gate(long cHave, long aHave, int backItem, int backCount, boolean backReuse, boolean fighting, boolean pressed, boolean siege)
	{
		// Summon Feline Queen 10 (4 C, MP 98 + 25), mp 2 000; the fighter's return: Kai the Cat 14 (4 C, MP 110 + 27) or Feline King (2 A, MP 115).
		final long backHave = backItem == C ? cHave : aHave;
		return new AiPetBuffs.Gate(2_000, 123, C, 4, cHave, false, true, true, 137, backItem, backCount, backHave, backReuse, fighting, pressed, siege, false);
	}

	static AiPetBuffs.Move step(AiPetBuffs.Phase phase, boolean out, boolean buffer, boolean dismiss, boolean casting, boolean landed, int tries, long since)
	{
		return AiPetBuffs.next(phase, new AiPetBuffs.Facts(out, buffer, dismiss, casting, landed, tries, since));
	}

	static boolean is(AiPetBuffs.Move m, AiPetBuffs.Phase phase, AiPetBuffs.Act act)
	{
		return (m.phase() == phase) && (m.act() == act);
	}

	/** The summon buff the plan of AiBuffs keeps for a profession: the first slot of each pair in its wants (one per abnormal type). */
	static List<Integer> planPair(AiBuffs.Profile pr)
	{
		final List<Integer> out = new ArrayList<>();
		boolean queen = false;
		boolean seraphim = false;
		for (AiBuffs.Slot slot : pr.wants())
		{
			final int id = slot.ids[0];
			if (!AiPetBuffs.isSummonBuff(id) || !AiBuffs.allowed(pr, slot, null))
			{
				continue;
			}
			final boolean q = (id == AiPetBuffs.BLESSING_OF_QUEEN) || (id == AiPetBuffs.GIFT_OF_QUEEN);
			if (q ? queen : seraphim)
			{
				continue; // The same abnormal type is taken.
			}
			if (q)
			{
				queen = true;
			}
			else
			{
				seraphim = true;
			}
			out.add(id);
		}
		return out;
	}

	public static void main(String[] args)
	{
		try
		{
			run();
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			bad++;
		}
		System.out.println((bad == 0 ? "ALL OK, " : "FAILED " + bad + " of ") + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}

	static void run()
	{
		System.out.println("P1 the type of a servitor by its template");
		check(AiPet.typeOf(true, false) == AiPet.Type.BUFFER, "14251 Feline Queen (parameter Buff1 = 4699) - BUFFER");
		check(AiPet.typeOf(true, false) == AiPet.Type.BUFFER, "14435 Unicorn Seraphim (parameter Buff1 = 4702) - BUFFER");
		check(AiPet.typeOf(true, true) == AiPet.Type.BUFFER, "Buff1 wins over a magic damage skill (Cure of Queen is no damage, but anyway)");
		check(AiPet.typeOf(false, false) == AiPet.Type.FIGHTER, "14836 Feline King (Slash / Spin Slash physical, Hold of King magic but no damage) - FIGHTER");
		check(AiPet.typeOf(false, true) == AiPet.Type.MAGE, "14837 Magnus the Unicorn (Tidal Wave 5139: isMagic 1, MagicalDamage) - MAGE by the rule of magicPet");
		check(AiPet.typeOf(false, true) == AiPet.Type.MAGE, "14838 Spectral Lord (Corpse Kaboom 5142: isMagic 1, MagicalDamage) - MAGE by the rule of magicPet");
		check(AiPet.typeOf(false, true) == AiPet.Type.MAGE, "Merrow the Unicorn (water) - MAGE");

		System.out.println("P2 the main summon: never the buffer, the best score first");
		final AiPet.Info kai = servitor(14220, 896.908595, 556.793, 0.9, AiPet.Type.FIGHTER);
		final AiPet.Info queen = servitor(14260, 291.56, 556.79, 0.95, AiPet.Type.BUFFER);
		final AiPet.Info king = servitor(14836, 894.75854, 611.00409, 1, AiPet.Type.FIGHTER);
		System.out.println("     scores: Kai 76 " + (int) kai.score() + ", Feline King " + (int) king.score() + ", Feline Queen 76 " + (int) queen.score());
		check(king.score() > kai.score(), "with 79 Feline King (keeps all the exp) outscores Kai the Cat 76 (expMultiplier 0.9)");
		final List<AiPet.Info> warlock79 = List.of(kai, queen, king);
		final List<Integer> order = AiPet.mainOrder(warlock79);
		check(order.equals(List.of(2, 0)), "Warlock 79: King, then Kai; the Queen not in the list (" + order + ")");
		final List<Integer> early = AiPet.mainOrder(List.of(queen, kai));
		check(early.equals(List.of(1)), "Warlock 76: only Kai - the Queen is never the main summon");
		check(AiPet.mainOrder(List.of(queen)).isEmpty(), "a buffer alone gives no main summon");
		// AiPet#summon takes the first of the order with its crystals (enough): no A crystal - the next one.
		final boolean[] enough =
		{
			true, // Kai: C in the bag
			false,
			false // King: no A
		};
		int first = -1;
		for (int k : order)
		{
			if (enough[k])
			{
				first = k;
				break;
			}
		}
		check(first == 0, "Warlock 79 without A crystals - Kai the Cat");

		System.out.println("P3 the point of no return (before the fighter goes away)");
		check(AiPetBuffs.refusal(gate(8, 0, C, 4, false, false, false, false)) == null, "8 C: 4 for the Queen + 4 for Kai's return - yes");
		check(AiPetBuffs.refusal(gate(7, 0, C, 4, false, false, false, false)) != null, "7 C: no crystals for Kai's return - no");
		check(AiPetBuffs.refusal(gate(4, 2, A, 2, false, false, false, false)) == null, "4 C and 2 A (King's return) - yes");
		check(AiPetBuffs.refusal(gate(4, 1, A, 2, false, false, false, false)) != null, "4 C and 1 A - no crystals for King's return - no");
		check(AiPetBuffs.refusal(gate(8, 0, C, 4, true, false, false, false)) != null, "the fighter's summon on reuse (King: 5 min) - no");
		check(AiPetBuffs.refusal(gate(8, 0, C, 4, false, true, false, false)) != null, "in a fight - no");
		check(AiPetBuffs.refusal(gate(8, 0, C, 4, false, false, true, false)) != null, "a monster on the summoner - no");
		check(AiPetBuffs.refusal(gate(8, 0, C, 4, false, false, false, true)) != null, "siege / raid - no");
		check(AiPetBuffs.refusal(new AiPetBuffs.Gate(200, 123, C, 4, 8, false, true, true, 137, C, 4, 8, false, false, false, false, false)) != null, "MP 200 < 123 + 137 - no");
		check(AiPetBuffs.refusal(new AiPetBuffs.Gate(200, 123, C, 4, 4, false, false, true, 137, C, 4, 4, false, false, false, false, false)) == null, "a sale in town without a fighter out: only the buffer's 4 C and MP - yes");
		check(AiPetBuffs.refusal(new AiPetBuffs.Gate(2_000, 123, C, 4, 8, true, true, true, 137, C, 4, 8, false, false, false, false, false)) != null, "the buffer summon on reuse - no");
		check(AiPetBuffs.refusal(new AiPetBuffs.Gate(2_000, 123, C, 4, 8, false, true, true, 137, C, 4, 8, false, false, false, false, true)) != null, "the fighter in combat / rooted (no action 52) - no");

		System.out.println("P4 the buff of the pair for the receivers within 1000");
		final int fq = AiPetBuffs.FELINE_QUEEN;
		final int us = AiPetBuffs.UNICORN_SERAPHIM;
		check(AiPetBuffs.choose(fq, List.of(AiBuffs.SUMMONER, AiBuffs.ARCHER, AiBuffs.ARCHER, AiBuffs.DD), false) == 4699, "Warlock + 2 archers + 1 warrior - Blessing of Queen 4699");
		check(AiPetBuffs.choose(fq, List.of(AiBuffs.SUMMONER, AiBuffs.DAGGER, AiBuffs.TANK, AiBuffs.DD), false) == 4700, "Warlock + dagger + tank + warrior - Gift of Queen 4700");
		check(AiPetBuffs.choose(fq, List.of(AiBuffs.SUMMONER, AiBuffs.DAGGER), false) == 4699, "Warlock + dagger - 4699");
		check(AiPetBuffs.choose(fq, List.of(AiBuffs.SUMMONER), false) == 0, "Warlock alone - no visit (both buffs physical)");
		check(AiPetBuffs.choose(fq, List.of(AiBuffs.SUMMONER, AiBuffs.MAGE, AiBuffs.HEALER), false) == 0, "Warlock with mystics only - no visit");
		check(AiPetBuffs.choose(us, List.of(AiBuffs.SUMMONER), false) == 4702, "Elemental Summoner alone - Blessing of Seraphim 4702 for himself");
		check(AiPetBuffs.choose(us, List.of(AiBuffs.SUMMONER, AiBuffs.MAGE, AiBuffs.HEALER, AiBuffs.DD), false) == 4702, "Elemental Summoner with mystics out of a raid - 4702");
		check(AiPetBuffs.choose(us, List.of(AiBuffs.SUMMONER, AiBuffs.MAGE, AiBuffs.MAGE), true) == 4703, "on a raid / siege with nukers - Gift of Seraphim 4703");
		check(AiPetBuffs.choose(us, List.of(AiBuffs.SUMMONER, AiBuffs.MAGE, AiBuffs.MAGE), false) == 4702, "the same party out of a raid / siege - 4702");
		check(AiPetBuffs.choose(us, List.of(AiBuffs.SUMMONER, AiBuffs.HEALER, AiBuffs.SUPPORT), true) == 4702, "raid without nukers - 4702");
		check(AiPetBuffs.useful(fq, AiBuffs.DD) && !AiPetBuffs.useful(fq, AiBuffs.SUMMONER), "the Queen's buff helps a fighter, not the Warlock");
		check(AiPetBuffs.useful(us, AiBuffs.SUMMONER) && !AiPetBuffs.useful(us, AiBuffs.DD), "the Seraphim's buff helps a mystic, not a warrior");

		System.out.println("P5 how often an own visit is due");
		check(!AiPetBuffs.due(new int[]
		{
			3_000,
			6_000
		}, 0, T0), "the buff on all, more than 10 min left - no visit");
		check(AiPetBuffs.due(new int[]
		{
			3_000,
			599
		}, 0, T0), "one has less than 10 min - a visit");
		check(AiPetBuffs.due(new int[]
		{
			0
		}, 0, T0), "the summoner alone without the buff - a visit");
		check(!AiPetBuffs.due(new int[]
		{
			0
		}, T0 - (29 * MIN), T0), "the last visit 29 min ago - no");
		check(AiPetBuffs.due(new int[]
		{
			0
		}, T0 - (30 * MIN), T0), "the last visit 30 min ago - yes");
		check(!AiPetBuffs.due(new int[0], 0, T0), "nobody the buff helps - no");

		System.out.println("P6 the swap on faked phases");
		final AiPetBuffs.Phase IDLE = AiPetBuffs.Phase.IDLE;
		final AiPetBuffs.Phase DISMISS = AiPetBuffs.Phase.DISMISS;
		final AiPetBuffs.Phase CALL = AiPetBuffs.Phase.CALL;
		final AiPetBuffs.Phase APPEAR = AiPetBuffs.Phase.APPEAR;
		final AiPetBuffs.Phase CAST = AiPetBuffs.Phase.CAST;
		final AiPetBuffs.Phase LAND = AiPetBuffs.Phase.LAND;
		final AiPetBuffs.Phase RELEASE = AiPetBuffs.Phase.RELEASE;
		check(is(step(DISMISS, true, false, true, false, false, 0, 0), CALL, AiPetBuffs.Act.UNSUMMON), "1. the fighter goes away (action 52 conditions hold)");
		check(is(step(DISMISS, true, false, false, false, false, 0, 1_000), DISMISS, AiPetBuffs.Act.NONE), "   in combat - waits");
		check(is(step(DISMISS, true, false, false, false, false, 0, 6_000), IDLE, AiPetBuffs.Act.ABORT), "   in combat over 5 s - the swap is given up, the fighter stays");
		check(is(step(CALL, false, false, false, false, false, 0, 500), APPEAR, AiPetBuffs.Act.SUMMON_BUFFER), "2. no summon - the buffer is called");
		check(is(step(APPEAR, false, false, false, false, false, 0, 10_000), APPEAR, AiPetBuffs.Act.NONE), "3. waits for the buffer (hitTime 15 s)");
		check(is(step(APPEAR, false, false, false, false, false, 0, 26_000), IDLE, AiPetBuffs.Act.ABORT), "   not there after 25 s - given up");
		check(is(step(APPEAR, true, true, false, false, false, 0, 16_000), CAST, AiPetBuffs.Act.NONE), "   the buffer is there");
		check(is(step(CAST, true, true, false, false, false, 0, 0), LAND, AiPetBuffs.Act.CAST), "4. the first cast of the buff");
		check(is(step(LAND, true, true, false, true, false, 1, 3_000), LAND, AiPetBuffs.Act.NONE), "5. waits for the effect");
		check(is(step(LAND, true, true, false, false, true, 1, 4_500), RELEASE, AiPetBuffs.Act.NONE), "   landed - the buffer goes");
		check(is(step(LAND, true, true, false, false, false, 1, 8_500), CAST, AiPetBuffs.Act.NONE), "   not landed after the reuse 8 s - the second try");
		check(is(step(CAST, true, true, false, false, false, 1, 0), LAND, AiPetBuffs.Act.CAST), "   the second cast");
		check(is(step(LAND, true, true, false, false, false, 2, 8_500), RELEASE, AiPetBuffs.Act.NONE), "   2 tries and not landed - no third cast, the buffer goes");
		check(is(step(CAST, true, true, false, false, false, 2, 0), RELEASE, AiPetBuffs.Act.NONE), "   CAST with 2 tries spent - no third cast");
		check(is(step(RELEASE, true, true, true, false, true, 1, 0), IDLE, AiPetBuffs.Act.UNSUMMON), "6. the buffer is dismissed, the swap is over");
		check(is(step(RELEASE, true, true, false, false, true, 1, 31_000), IDLE, AiPetBuffs.Act.DONE), "   cannot be dismissed for 30 s - left to the stray rule of AiPet#tick");
		// A sale in town, no fighter out: the run from CALL; the acts never call a fighter (AiPet#summon does it in the field only).
		final List<AiPetBuffs.Act> acts = new ArrayList<>();
		AiPetBuffs.Phase ph = CALL;
		final boolean[][] world =
		{
			// out, buffer, dismiss, casting, landed
			{
				false,
				false,
				false,
				false,
				false
			},
			{
				true,
				true,
				true,
				false,
				false
			},
			{
				true,
				true,
				true,
				false,
				false
			},
			{
				true,
				true,
				true,
				false,
				true
			},
			{
				true,
				true,
				true,
				false,
				true
			}
		};
		// Review 07.12b: each phase has its age limit now - the run uses the ages of a real one (was 30 s for every step).
		final long[] ages =
		{
			500,
			16_000,
			0,
			4_500,
			0
		};
		int tries = 0;
		for (int i = 0; i < world.length; i++)
		{
			final boolean[] w = world[i];
			final AiPetBuffs.Move m = step(ph, w[0], w[1], w[2], w[3], w[4], tries, ages[i]);
			if (m.act() == AiPetBuffs.Act.CAST)
			{
				tries++;
			}
			acts.add(m.act());
			ph = m.phase();
		}
		check(acts.equals(List.of(AiPetBuffs.Act.SUMMON_BUFFER, AiPetBuffs.Act.NONE, AiPetBuffs.Act.CAST, AiPetBuffs.Act.NONE, AiPetBuffs.Act.UNSUMMON)) && (ph == IDLE), "a sale in town: call the buffer, cast once, landed, dismiss - no fighter called (" + acts + ")");
		check(tries <= AiPetBuffs.MAX_TRIES, "at most 2 casts");
		check(AiPetBuffs.fresh(7_100, 7_200) && !AiPetBuffs.fresh(500, 7_200) && !AiPetBuffs.fresh(0, 7_200), "landed = a fresh buff (>= 90 % of 2 h), not an old one with 8 min left");

		System.out.println("P10 review 07.12b: a fight, the age of a phase, the owner's death, the gate before the call");
		for (AiPetBuffs.Phase p : List.of(DISMISS, CALL, APPEAR, CAST, LAND, RELEASE))
		{
			final AiPetBuffs.Move m = AiPetBuffs.next(p, new AiPetBuffs.Facts(true, p != DISMISS, true, false, false, 1, 1_000, true, false, true, 1_000));
			check(is(m, IDLE, AiPetBuffs.Act.ABORT), "a fight in " + p + " - ABORT, no order (the buffer out is not dismissed)");
		}
		check(is(AiPetBuffs.next(CALL, new AiPetBuffs.Facts(false, false, false, false, false, 0, 500, true, false, true, 1_000)), IDLE, AiPetBuffs.Act.ABORT), "a fight in CALL before the buffer is called - no call");
		check(is(AiPetBuffs.next(RELEASE, new AiPetBuffs.Facts(true, true, true, false, true, 1, 1_000, true, false, true, 1_000)), IDLE, AiPetBuffs.Act.ABORT), "a fight in RELEASE - the buffer stays the summon (no UNSUMMON)");
		final AiPetBuffs.Move aborted = AiPetBuffs.next(APPEAR, new AiPetBuffs.Facts(false, false, false, false, false, 0, 3_000, true, false, true, 1_000));
		check(!AiPetBuffs.holdsPet(aborted.phase()), "after an ABORT without a summon the pet is free - AiPet#summon works this tick (no visit pause on it)");
		for (AiPetBuffs.Phase p : List.of(DISMISS, CALL, APPEAR, CAST, LAND))
		{
			final AiPetBuffs.Move m = AiPetBuffs.next(p, new AiPetBuffs.Facts(true, p != DISMISS, false, true, false, 1, AiPetBuffs.maxAge(p) + 1, false, false, true, 1_000));
			check(is(m, IDLE, AiPetBuffs.Act.ABORT), p + " older than " + AiPetBuffs.maxAge(p) + " ms - IDLE");
		}
		check(is(AiPetBuffs.next(CALL, new AiPetBuffs.Facts(false, false, false, false, false, 0, 500, false, true, true, 1_000)), IDLE, AiPetBuffs.Act.ABORT), "the owner dead - IDLE");
		check(is(AiPetBuffs.next(CALL, new AiPetBuffs.Facts(false, false, false, false, false, 0, 500, false, false, true, AiPetBuffs.STALE_MS + 1)), IDLE, AiPetBuffs.Act.ABORT), "not stepped for 10 s (dead / sitting, then risen) - IDLE, no call after the res");
		check(is(AiPetBuffs.next(CALL, new AiPetBuffs.Facts(false, false, false, false, false, 0, 500, false, false, false, 1_000)), IDLE, AiPetBuffs.Act.ABORT), "the gate fails before the call (siege / raid, crystals) - IDLE");
		check(is(AiPetBuffs.next(CALL, new AiPetBuffs.Facts(false, false, false, false, false, 0, 500, false, false, true, 1_000)), APPEAR, AiPetBuffs.Act.SUMMON_BUFFER), "the gate holds - the buffer is called");
		check(is(AiPetBuffs.next(IDLE, new AiPetBuffs.Facts(false, false, false, false, false, 0, 99_000, true, true, false, 99_000)), IDLE, AiPetBuffs.Act.NONE), "IDLE stays IDLE");

		System.out.println("P7 the pet's shots by the type of the live summon");
		final Set<Integer> bagAll = Set.of(AiPet.BEAST_SOULSHOT, AiPet.BLESSED_BEAST_SPIRITSHOT, AiPet.BEAST_SPIRITSHOT);
		AiPetBuffs.Shots o = AiPetBuffs.shotOrders(AiPet.Type.FIGHTER, bagAll, Set.of());
		check(o.add().equals(List.of(AiPet.BEAST_SOULSHOT)) && o.remove().isEmpty(), "FIGHTER - only Beast Soulshot 6645");
		o = AiPetBuffs.shotOrders(AiPet.Type.FIGHTER, bagAll, Set.of(AiPet.BLESSED_BEAST_SPIRITSHOT, AiPet.BEAST_SOULSHOT));
		check(o.add().isEmpty() && o.remove().equals(List.of(AiPet.BLESSED_BEAST_SPIRITSHOT)), "FIGHTER - a spiritshot left on goes off");
		o = AiPetBuffs.shotOrders(AiPet.Type.MAGE, bagAll, Set.of());
		check(o.add().equals(List.of(AiPet.BLESSED_BEAST_SPIRITSHOT)), "MAGE - Blessed Beast Spiritshot 6647");
		o = AiPetBuffs.shotOrders(AiPet.Type.MAGE, Set.of(AiPet.BEAST_SPIRITSHOT, AiPet.BEAST_SOULSHOT), Set.of(AiPet.BEAST_SOULSHOT));
		check(o.add().equals(List.of(AiPet.BEAST_SPIRITSHOT)) && o.remove().equals(List.of(AiPet.BEAST_SOULSHOT)), "MAGE without 6647 - Beast Spiritshot 6646, the soulshot off");
		o = AiPetBuffs.shotOrders(AiPet.Type.BUFFER, bagAll, Set.of(AiPet.BEAST_SOULSHOT, AiPet.BLESSED_BEAST_SPIRITSHOT));
		check(o.add().isEmpty() && (o.remove().size() == 2), "BUFFER - nothing, the ones on go off");
		o = AiPetBuffs.shotOrders(AiPet.Type.FIGHTER, Set.of(), Set.of());
		check(o.add().isEmpty() && o.remove().isEmpty(), "nothing in the bag - nothing switched on");

		System.out.println("P8 the shot line of the main fighter (AiPet#stock)");
		System.out.println("     soul / h: Kai 76 (4) " + (int) AiPetBuffs.soulPerHour(4) + ", Kai 64 (3) " + (int) AiPetBuffs.soulPerHour(3) + ", Feline King (2) " + (int) AiPetBuffs.soulPerHour(2) + "; spirit / h (2) " + (int) AiPetBuffs.spiritPerHour(2));
		check(Math.abs(AiPetBuffs.soulPerHour(4) - 1_143) < 1 && Math.abs(AiPetBuffs.soulPerHour(3) - 857) < 1, "Kai stays near the old 1 000 an hour (3-4 a hit: 857-1 143)");
		check(Math.abs(AiPetBuffs.soulPerHour(2) - 571) < 1, "Feline King (soul 2) - 571 an hour");
		check(AiPetBuffs.spiritPerHour(2) == 400, "Merrow / Magnus (spirit 2) - the old 400 an hour");
		check(AiPetBuffs.VISITS_PER_HOUR == 2, "the swap's crystal line - 2 visits an hour at most (1 in 30 min)");

		System.out.println("P9 the sale (AiBuffs)");
		check(AiPetBuffs.summonSeller(56, true) && AiPetBuffs.summonSeller(78, true), "a summoner 56+ with the buffer summon sells (sellsBuffs)");
		check(!AiPetBuffs.summonSeller(55, true) && !AiPetBuffs.summonSeller(78, false), "below 56 or without the buffer - not by this rule");
		for (int id : new int[]
		{
			4699,
			4700,
			4702,
			4703
		})
		{
			final AiBuffs.Buff b = AiBuffs.CATALOG.get(id);
			check((b != null) && b.party() && !b.consent() && (AiBuffs.slotOf(id) != null), "catalog " + id + " " + (b == null ? "-" : b.name()) + ": party, no consent, a slot");
		}
		check(planPair(AiBuffs.ARCHER).equals(List.of(4699)) && planPair(AiBuffs.DAGGER).equals(List.of(4699)), "archer / dagger buyers - Blessing of Queen only (one of the pair)");
		for (AiBuffs.Profile pr : List.of(AiBuffs.DD, AiBuffs.POLEARM, AiBuffs.DANCER, AiBuffs.TANK))
		{
			check(planPair(pr).equals(List.of(4700)), "a fighter buyer (" + pr.role() + ") - Gift of Queen only");
		}
		for (AiBuffs.Profile pr : List.of(AiBuffs.MAGE, AiBuffs.SUMMONER, AiBuffs.HEALER, AiBuffs.SUPPORT))
		{
			check(planPair(pr).equals(List.of(4702)), "a mystic buyer (" + pr.role() + ") - Blessing of Seraphim only");
		}
		check(!AiBuffs.allowed(AiBuffs.DD, AiBuffs.slotOf(4702), null) && !AiBuffs.allowed(AiBuffs.MAGE, AiBuffs.slotOf(4699), null), "a warrior takes no Seraphim buff, a mage no Queen buff");
	}
}
