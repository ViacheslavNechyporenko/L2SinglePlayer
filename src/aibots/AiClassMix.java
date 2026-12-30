/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0108 (owner quiz 24.12): which profession a new bot of //aibot roster and //aibot dynamic grows into - by the shares of the role
 * groups in life.ini Mix* (the defaults: dwarves 15 % - Bounty Hunter 10, Warsmith 5; the rest by roles, equally inside a group).
 * Logic (CLAUDE.md 2.3): no Mobius core API - numbers only. The bots of the world are counted by AiBotManager.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The shares of the 31 callings and the choice by the deficit (ADR-0108, owner quiz 24.12): the next bot gets the calling that is furthest
 * below its share of the bots of the world, so the mix corrects itself between {@code roster}, {@code dynamic}, {@code add} and restarts.
 * All arrays "by class" are in the order of {@link AiCareer#ROSTER}.
 */
final class AiClassMix
{
	/** The 2nd professions of the groups, in the order of {@link AiLife#MIX_GROUPS}; every id of {@link AiCareer#ROSTER} is in one group. */
	private static final int[][] GROUPS =
	{
		{
			55 // Spoilers: Bounty Hunter
		},
		{
			57 // Crafters: Warsmith
		},
		{
			12, // Nukers: Sorcerer
			13, // Necromancer
			27, // Spellsinger
			40 // Spellhowler
		},
		{
			9, // Archers: Hawkeye
			24, // Silver Ranger
			37 // Phantom Ranger
		},
		{
			2, // Fighters: Gladiator
			3, // Warlord
			46, // Destroyer
			48 // Tyrant
		},
		{
			17, // Buffers: Prophet
			21, // Swordsinger
			34, // Bladedancer
			51, // Overlord
			52 // Warcryer
		},
		{
			16, // Healers: Bishop
			30, // Elven Elder
			43 // Shillien Elder
		},
		{
			8, // Daggers: Treasure Hunter
			23, // Plains Walker
			36 // Abyss Walker
		},
		{
			5, // Tanks: Paladin
			6, // Dark Avenger
			20, // Temple Knight
			33 // Shillien Knight
		},
		{
			14, // Summoners: Warlock
			28, // Elemental Summoner
			41 // Phantom Summoner
		}
	};
	/** Two deficits closer than this are equal (the noise of the fractions): the round of the roster decides. */
	private static final double EQUAL = 1e-9;

	private AiClassMix()
	{
	}

	/** @return a copy of the professions of a group (the index of {@link AiLife#MIX_GROUPS}) */
	static int[] classes(int group)
	{
		return GROUPS[group].clone();
	}

	/** @return the group of a 2nd profession (the index of {@link AiLife#MIX_GROUPS}), -1 - none */
	static int groupOf(int classId)
	{
		for (int g = 0; g < GROUPS.length; g++)
		{
			for (int id : GROUPS[g])
			{
				if (id == classId)
				{
					return g;
				}
			}
		}
		return -1;
	}

	/** @return the index of a 2nd profession in {@link AiCareer#ROSTER}, -1 - not one of the 31 */
	static int indexOf(int classId)
	{
		for (int i = 0; i < AiCareer.ROSTER.length; i++)
		{
			if (AiCareer.ROSTER[i] == classId)
			{
				return i;
			}
		}
		return -1;
	}

	/**
	 * The share of every profession: its group's weight / the sum of the weights, equally inside the group. A weight of 0 is a value: the group
	 * gets no new bot. Every weight 0 - all professions equally, as before ADR-0108.
	 * @param weights life.ini Mix* ({@link AiLife#classMix}), in the order of {@link AiLife#MIX_GROUPS}
	 * @return the shares by class, 1 in all
	 */
	static double[] shares(int[] weights)
	{
		final double[] shares = new double[AiCareer.ROSTER.length];
		long sum = 0;
		for (int g = 0; g < GROUPS.length; g++)
		{
			sum += Math.max(0, weights[g]);
		}
		for (int i = 0; i < shares.length; i++)
		{
			if (sum == 0)
			{
				shares[i] = 1.0 / shares.length;
				continue;
			}
			final int group = groupOf(AiCareer.ROSTER[i]);
			shares[i] = group < 0 ? 0 : Math.max(0, weights[group]) / (double) (sum * GROUPS[group].length);
		}
		return shares;
	}

	/**
	 * The callings of the next {@code n} bots: each one is the profession with the largest "share x (bots + 1) - bots of it", equal ones go
	 * round the roster from {@code tieStart}. Deterministic. The bots that exist and the ones on their way are in {@code counts}.
	 * @param counts the bots by class; not changed
	 * @param shares {@link #shares}
	 * @param tieStart the index of {@link AiCareer#ROSTER} the equal ones are looked at from
	 * @return {@code n} class ids
	 */
	static int[] plan(int[] counts, double[] shares, int n, int tieStart)
	{
		final int size = AiCareer.ROSTER.length;
		final int[] have = counts.clone();
		long all = 0;
		for (int c : have)
		{
			all += c;
		}
		final int[] out = new int[Math.max(0, n)];
		for (int k = 0; k < out.length; k++)
		{
			int best = -1;
			double most = 0;
			for (int step = 0; step < size; step++)
			{
				final int i = Math.floorMod(tieStart + step, size);
				if (shares[i] <= 0)
				{
					continue; // Weight 0: never, however many the others have.
				}
				final double deficit = (shares[i] * (all + 1)) - have[i];
				if ((best < 0) || (deficit > (most + EQUAL)))
				{
					best = i;
					most = deficit;
				}
			}
			have[best]++;
			all++;
			out[k] = AiCareer.ROSTER[best];
		}
		return out;
	}

	/** {@link #plan} for one bot ({@code //aibot dynamic}: {@code tieStart} is the round of its plan). @return the class id */
	static int next(int[] counts, double[] shares, int tieStart)
	{
		return plan(counts, shares, 1, tieStart)[0];
	}

	/**
	 * {@code //aibot mix}: the setting and the world by groups (English: no Cyrillic in the NA client's GM chat).
	 * @param counts the bots by class, the ones on their way too
	 * @param coming how many of them are on their way
	 * @param others the bots left out of the counts (no calling yet)
	 */
	static List<String> lines(int[] weights, int[] counts, int coming, int others)
	{
		final double[] shares = shares(weights);
		long all = 0;
		long sum = 0;
		for (int c : counts)
		{
			all += c;
		}
		for (int w : weights)
		{
			sum += Math.max(0, w);
		}
		final List<String> out = new ArrayList<>();
		out.add("Class mix of the new bots (life.ini Mix*, //aibot roster and dynamic): " + all + " bot(s) counted" + (coming > 0 ? ", " + coming + " of them on the way" : "") + (others > 0 ? "; " + others + " without a calling left out" : "") + (sum == 0 ? "; every weight is 0 - all professions equally" : "") + ".");
		for (int g = 0; g < GROUPS.length; g++)
		{
			double share = 0;
			long bots = 0;
			for (int id : GROUPS[g])
			{
				final int i = indexOf(id);
				share += shares[i];
				bots += counts[i];
			}
			out.add(AiLife.MIX_GROUPS.get(g) + ": " + percent(share) + " by the setting, now " + bots + " bot(s)" + (all > 0 ? " = " + percent((double) bots / all) : ""));
		}
		return out;
	}

	private static String percent(double share)
	{
		return String.format(Locale.ROOT, "%.1f %%", share * 100);
	}
}
