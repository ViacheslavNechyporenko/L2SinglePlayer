package org.l2jmobius.gameserver.aibots;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;

/**
 * Core 07.12b harness (user quiz 07.12): the mana of the mystics (AiMana) - the hand gate, the rest at 15 % and the random stand
 * threshold 50-70 %, "must fight", the ladder cast / potion / hand / sit, Recharge's target, the mana potion line of AiSupply.catalogue.
 * Run from a folder with data/aibots/kb (server\game); classes of the module and the core in the classpath.
 */
public class ManaRestTest
{
	static int ok;
	static int bad;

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

	static AiMana.Hit hit(AiMana.Victim v, double hp, boolean held)
	{
		return new AiMana.Hit(v, hp, held);
	}

	/** A party member for Recharge: me, dead, mystic, healer, support, has Recharge, MP share, distance. */
	static AiMana.Mate mate(boolean me, boolean mystic, boolean healer, boolean support, boolean hasRecharge, double mp, double distance)
	{
		return new AiMana.Mate(me, false, mystic, healer, support, hasRecharge, mp, distance);
	}

	static AiBrain.Snapshot snap(AiBrain.Profile p)
	{
		final long[] worn = new long[12];
		java.util.Arrays.fill(worn, 9_000_000_000L);
		final Map<Integer, Integer> bag = new HashMap<>();
		return new AiBrain.Snapshot(60, p, 1_000_000, bag, Map.of(), worn, 3, false, 0, 0, 0, false, 0, 0, 0, 0, Map.of());
	}

	public static void main(String[] args)
	{
		try
		{
			// The numbers of the quiz.
			check(AiMana.REST_AT == 0.15, "rest at 15 % MP");
			check(AiMana.STAND_MIN == 0.50, "stand at 50 % at least");
			check(AiMana.STAND_MAX == 0.70, "stand at 70 % at most");

			// The hand.
			check(AiMana.hand(false, false, false), "hand: a warrior - yes");
			check(!AiMana.hand(true, false, false), "hand: a mystic - no");
			check(AiMana.hand(true, true, false), "hand: a mystic on the Olympiad - yes");
			check(AiMana.hand(true, false, true), "hand: a mystic in the last resort - yes");
			final boolean shaman = PlayerClass.ORC_MAGE.isMage() && PlayerClass.ORC_SHAMAN.isMage() && PlayerClass.OVERLORD.isMage() && PlayerClass.WARCRYER.isMage();
			check(shaman && !AiMana.hand(PlayerClass.ORC_SHAMAN.isMage(), false, false), "hand: an orc shaman is a mystic (AiGroup.isMystic = PlayerClass.isMage) - no");
			check(!PlayerClass.ORC_FIGHTER.isMage() && AiMana.hand(PlayerClass.DESTROYER.isMage(), false, false), "hand: an orc fighter / Destroyer - yes");
			final AiMana.Step petStep = AiMana.step(true, 0.10, false, true, true, true, 10, 0);
			check((petStep == AiMana.Step.PET) && !AiMana.hand(true, false, petStep == AiMana.Step.HAND), "hand: a summoner with a live pet - no (the pet finishes)");

			// The stand threshold: in [0.50; 0.70], different between rests.
			final AiMana mana = new AiMana();
			final Set<Double> seen = new HashSet<>();
			boolean inRange = true;
			for (int i = 0; i < 200; i++)
			{
				mana.sitDown();
				final double s = mana.standAt();
				inRange &= (s >= 0.50) && (s <= 0.70);
				seen.add(s);
			}
			check(inRange, "stand threshold within [0.50; 0.70] in 200 rests");
			check(seen.size() > 100, "stand threshold differs between rests (" + seen.size() + " different of 200)");
			check((AiMana.standPick(0) == 0.50) && (Math.abs(AiMana.standPick(1) - 0.70) < 1e-12) && (AiMana.standPick(-5) == 0.50), "standPick bounds");

			// 16 % / 15 %.
			check(AiMana.step(true, 0.16, false, false, false, false, 0, 0) == AiMana.Step.HUNT, "16 % - does not sit");
			check(AiMana.step(true, 0.15, true, true, false, false, 0, 0) == AiMana.Step.CAST, "15 % with a live target - finishes it (cast)");
			check(AiMana.step(true, 0.15, false, false, false, false, 5, 0) == AiMana.Step.SIT, "15 % without a target and nothing to fight - sits");
			check(AiMana.step(false, 0.05, false, true, true, false, 5, 0) == AiMana.Step.HUNT, "a fighter at 5 % MP - no mana rest");

			// mustFight.
			check(AiMana.mustFight(List.of(hit(AiMana.Victim.ME, 1, false))), "mustFight: a monster on me");
			check(AiMana.mustFight(List.of(hit(AiMana.Victim.MY_PET, 1, false))), "mustFight: on my pet");
			check(AiMana.mustFight(List.of(hit(AiMana.Victim.SUPPORT, 1, false))), "mustFight: on a healer nobody protects");
			check(!AiMana.mustFight(List.of(hit(AiMana.Victim.SUPPORT, 1, true))), "mustFight: on a healer whose monster a standing fighter holds - no");
			check(!AiMana.mustFight(List.of(hit(AiMana.Victim.FIGHTER, 0.9, false))), "mustFight: on a healthy fighter - no");
			check(AiMana.mustFight(List.of(hit(AiMana.Victim.FIGHTER, 0.3, false))), "mustFight: on a fighter at 30 % HP with no help");
			check(!AiMana.mustFight(List.of(hit(AiMana.Victim.FIGHTER, 0.3, true))), "mustFight: on a fighter at 30 % HP with help - no");
			check(!AiMana.mustFight(List.of(hit(AiMana.Victim.OTHER, 1, false))), "mustFight: on a mate's pet - no");
			check(!AiMana.mustFight(List.of()), "mustFight: nothing - no");

			// The ladder.
			check(AiMana.step(true, 0.10, true, true, true, false, 5, 0) == AiMana.Step.CAST, "ladder: MP for a skill - cast");
			check(AiMana.step(true, 0.10, false, true, true, false, 5, 0) == AiMana.Step.POTION, "ladder: no MP, a potion, the limit not drunk, must fight - potion");
			check(AiMana.step(true, 0.10, false, true, true, false, 5, AiMana.POTIONS_PER_FIGHT) == AiMana.Step.HAND, "ladder: the fight's potions drunk - hand");
			check(AiMana.step(true, 0.10, false, true, true, false, 0, 0) == AiMana.Step.HAND, "ladder: no potions - hand");
			check(AiMana.step(true, 0.10, false, false, false, false, 5, 0) == AiMana.Step.SIT, "ladder: may sit - neither potion nor hand (sits)");
			check(AiMana.step(true, 0.10, false, true, false, false, 5, 0) == AiMana.Step.SIT, "ladder: its monster held by others, no MP - sits");
			final AiMana.Step pet = AiMana.step(true, 0.10, false, true, true, true, 5, 0);
			check((pet != AiMana.Step.POTION) && (pet != AiMana.Step.HAND), "ladder: a live pet - neither potion nor hand");
			check(AiMana.step(true, 0.10, false, false, true, false, 5, 0) == AiMana.Step.POTION, "ladder: no target of its own but a monster on it - potion");

			// The state: last resort only while HAND, a sitting ends the fight's potions.
			final AiMana st = new AiMana();
			st.update(AiMana.Step.POTION);
			st.drank();
			st.drank();
			check(!st.lastResort() && (st.potionsUsed() == 2), "state: potions counted, no last resort");
			st.update(AiMana.Step.HAND);
			check(st.lastResort(), "state: HAND - last resort on");
			st.update(AiMana.Step.CAST);
			check(!st.lastResort() && (st.potionsUsed() == 2), "state: back to CAST - last resort off, potions kept");
			st.update(AiMana.Step.SIT);
			check(st.potionsUsed() == 0, "state: sits - the fight's potions over");
			st.update(AiMana.Step.HAND);
			st.sitDown();
			check(!st.lastResort() && (st.potionsUsed() == 0), "state: sitDown - last resort off, potions over");

			// Review 07.12, 1: out of mana = at 15 % or below, OR no MP for any attack skill (a low level mystic).
			check(AiMana.out(true, 0.30, true, false), "out: a mystic at 30 % whose skill costs more than is left - out of mana");
			check(!AiMana.out(true, 0.30, true, true), "out: at 30 % with MP for a skill - not out");
			check(!AiMana.out(true, 0.30, false, false), "out: at 30 % with no attack skill at all - the MP share only, not out");
			check(!AiMana.out(false, 0.0, true, false), "out: a fighter - never");
			check(AiMana.step(true, 0.30, true, false, false, false, true, false, 0, 0) == AiMana.Step.SIT, "step: 30 %, the skill dearer than the rest, nothing to fight, may sit - sits");
			check(AiMana.step(true, 0.30, true, true, true, true, true, false, 5, 0) == AiMana.Step.HUNT, "step: 30 % with MP for a skill - hunts on");
			check(!AiMana.rested(true, 0.60, 0.55, true, false), "rested: above the stand threshold but the skill dearer than MP - keeps sitting");
			check(AiMana.rested(true, 0.60, 0.55, true, true), "rested: above the threshold and MP for a skill - stands");
			check(!AiMana.rested(true, 0.50, 0.55, true, true), "rested: below the threshold - keeps sitting");
			check(AiMana.rested(true, 0.56, 0.55, false, false), "rested: no attack skill - the threshold only");
			check(AiMana.rested(false, 0.0, 0.55, true, false), "rested: a fighter - always");

			// Review 07.12, 2: must sit but may not (an aggressive monster close, the 3 min pause) - potion, then hand; never idle.
			check(AiMana.step(true, 0.10, true, false, false, false, false, false, 5, 0) == AiMana.Step.POTION, "step: SIT refused + a potion - potion");
			check(AiMana.step(true, 0.10, true, false, false, false, false, false, 0, 0) == AiMana.Step.HAND, "step: SIT refused + no potion - hand");
			check(AiMana.step(true, 0.10, true, false, false, false, false, false, 5, AiMana.POTIONS_PER_FIGHT) == AiMana.Step.HAND, "step: SIT refused + the fight's potions drunk - hand");
			check(AiMana.step(true, 0.10, true, false, true, false, false, false, 5, 0) == AiMana.Step.POTION, "step: its monster held by others, may not sit - potion (not idle)");
			check(AiMana.step(true, 0.10, true, false, false, false, false, true, 5, 0) == AiMana.Step.PET, "step: SIT refused, a live pet - the pet, neither potion nor hand");
			for (boolean target : new boolean[]
			{
				false,
				true
			})
			{
				for (boolean must : new boolean[]
				{
					false,
					true
				})
				{
					for (boolean sit : new boolean[]
					{
						false,
						true
					})
					{
						final AiMana.Step s = AiMana.step(true, 0.10, true, false, target, must, sit, false, 0, 0);
						check((s == AiMana.Step.SIT) == (sit && !must) && (s != AiMana.Step.HUNT), "never idle: target " + target + ", must fight " + must + ", may sit " + sit + " -> " + s);
					}
				}
			}

			// Review 07.12, 3: the fight's potions end with the fight (no sitting between).
			final AiMana fights = new AiMana();
			for (int i = 0; i < AiMana.POTIONS_PER_FIGHT; i++)
			{
				fights.update(AiMana.Step.POTION, false);
				fights.drank();
			}
			check(AiMana.step(true, 0.10, true, false, true, true, true, false, 5, fights.potionsUsed()) == AiMana.Step.HAND, "potions: 3 drunk in a fight - the hand");
			fights.update(AiMana.Step.HUNT, true);
			check(fights.potionsUsed() == 0, "potions: the fight over without a sitting - the count ends");
			check(AiMana.step(true, 0.10, true, false, true, true, true, false, 5, fights.potionsUsed()) == AiMana.Step.POTION, "potions: the 4th potion in a new fight - allowed");
			fights.update(AiMana.Step.POTION, false);
			fights.drank();
			fights.update(AiMana.Step.CAST, false);
			check(fights.potionsUsed() == 1, "potions: the fight goes on - the count kept");

			// Recharge: me, mystic, healer, support, hasRecharge, mp, distance.
			final AiMana.Mate self = mate(true, true, true, true, true, 0.10, 0);
			final AiMana.Mate nuker = mate(false, true, false, false, false, 0.20, 300);
			final AiMana.Mate healer = mate(false, true, true, true, false, 0.30, 300);
			final AiMana.Mate warrior = mate(false, false, false, false, false, 0.0, 100);
			check(AiMana.rechargeTarget(0.9, true, List.of(self, nuker, healer, warrior)) == 2, "Recharge: at a raid boss the healer before the nuker");
			check(AiMana.rechargeTarget(0.9, false, List.of(self, nuker, healer, warrior)) == 1, "Recharge: on a hunt the nuker first");
			check(AiMana.rechargeTarget(0.9, false, List.of(self, warrior)) == -1, "Recharge: not itself, not a warrior");
			check(AiMana.rechargeTarget(0.50, true, List.of(nuker, healer)) == -1, "Recharge: own MP at 50 % - nobody");
			check(AiMana.rechargeTarget(0.9, false, List.of(mate(false, true, false, false, false, 0.40, 100))) == -1, "Recharge: a target at 40 % MP - no");
			check(AiMana.rechargeTarget(0.9, false, List.of(mate(false, true, false, false, false, 0.10, 401))) == -1, "Recharge: out of range on a hunt (401) - no");
			check(AiMana.rechargeTarget(0.9, true, List.of(mate(false, true, false, false, false, 0.10, 550))) == 0, "Recharge: 550 at a raid boss - yes (the core walks into range)");
			check(AiMana.rechargeTarget(0.9, true, List.of(mate(false, true, false, false, false, 0.10, 601))) == -1, "Recharge: 601 at a raid boss - no");
			check(AiMana.rechargeTarget(0.9, false, List.of(mate(false, true, true, true, true, 0.05, 100))) == -1, "Recharge: a class with Recharge (an Elder) - no (the skill's condition)");
			check(AiMana.rechargeTarget(0.9, false, List.of(mate(false, true, false, false, false, 0.30, 100), mate(false, true, false, false, false, 0.10, 100))) == 1, "Recharge: the lowest MP first within a rank");

			// The mana potion line.
			AiData.loadKb();
			AiKb.load();
			final AiBrain.Profile mage = AiBrain.profile(List.of(12, 11, 10)); // Sorcerer
			final AiBrain.Profile fighter = AiBrain.profile(List.of(88, 2, 1, 0)); // Duelist
			final AiBrain.Profile shamanP = AiBrain.profile(List.of(51, 50, 49)); // Overlord
			final Map<Integer, AiSupply.Use> mc = AiSupply.catalogue(snap(mage));
			final AiSupply.Use mu = mc.get(AiBrain.MANA_POTION);
			check((mu != null) && (mu.group() == AiSupply.Group.CP) && !mu.group().trip && !mu.group().bank, "catalogue: a mystic has the 728 line (along the way, no trip, no bank)");
			check((mu != null) && (mu.perHour() == AiSupply.MANA_POTIONS_PER_HOUR), "catalogue: the start use " + AiSupply.MANA_POTIONS_PER_HOUR + " an hour");
			check(!AiSupply.catalogue(snap(fighter)).containsKey(AiBrain.MANA_POTION), "catalogue: a warrior has no 728 line");
			check(AiSupply.catalogue(snap(shamanP)).containsKey(AiBrain.MANA_POTION), "catalogue: an orc mystic (Overlord) has the 728 line");
			check(AiSupply.tracked(snap(mage)).contains(AiBrain.MANA_POTION), "meter: the 728 line is tracked (a potion drunk on a hunt is use)");
		}
		catch (Throwable e)
		{
			e.printStackTrace();
			bad++;
		}
		System.out.println(bad == 0 ? "ALL OK, " + ok + " checks" : "FAILED " + bad + " of " + (ok + bad));
		System.exit(bad == 0 ? 0 : 1);
	}
}
