/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.holders.creature.EffectList;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.type.ArmorType;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.skill.AbnormalType;
import org.l2jmobius.gameserver.mechanics.skill.BuffInfo;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.targets.TargetType;

/**
 * Phase 2 (user 06.11): the buff market. Decision file - getters of the core and body methods of the module only (casts go through
 * {@link AiCombat#castBuff}, money through {@link AiSocial#giveAdena}, chat through {@link AiSocial}).
 * <ul>
 * <li><b>Catalog</b> - the Interlude buffs a player can put on another (generated from the datapack: operateType A2, a positive
 * effect, target ONE / PARTY / PARTY_MEMBER, learned in a class skill tree): fighter buffs, mage buffs, both. Chants and the
 * PARTY_MEMBER buffs need a party: the seller makes a short party for the sale (like players do: «кинь пати, бафну»).</li>
 * <li><b>Bot to bot</b> - a bot of level {@value #MIN_LEVEL}+ whose buffs ran out (or have less than {@value #REFRESH_LEFT_S} s
 * left - buffs last 2 hours on this server) looks for a bot near that can cast what it lacks: fighter buffs to fighters, mage
 * buffs to mages. They haggle (code: at most 3 rounds between the seller's floor and the buyer's limit, both from greed,
 * relation and the buyer's free adena), the buyer walks up, pays through a real trade window, the seller casts. A friend or a
 * party member gets them free. Every step has a timeout; any failure gives a cooldown for the pair - no loops.</li>
 * <li><b>Player deals</b> - the plan actions sell_buffs / buy_buffs: the price is haggled over chat (the model passes the
 * player's number in count, the code keeps the bounds and the round), the meeting is in a named town within
 * {@value #MEET_MAX_S} s: the journey planner gives the time and the fee; when the bot cannot make it (time, money, no road)
 * it says why and offers a closer town, or another bot that can come sooner whispers the player.</li>
 * <li><b>Core 15.11</b> (user 15.11) - 81 buffs from the datapack (chants, Pa'agrio, songs, dances, 3rd class), always the whole set for
 * a fighter / a mage at one price (level + full buff), the party for party buffs made by the bot (players get the game's invitation), the
 * buffs that cut the defence or replace others only after the buyer's «yes», at most 5% of the time on selling (a busy buffer tells
 * where to come - its spot), Spirit Ore checked before a cast.</li>
 * <li><b>Core 15.11c</b> (user 15.11, his sheet «24 бафа по классам») - the set by the buyer's profession ({@link Profile}): for every
 * effect slot (one abnormal type - Might / Chant of Battle / Pa'agrian Gift replace each other) the seller's strongest skill (abnormal level,
 * then duration); a buff on the buyer counts only if it is as strong and, in a sale, nearly full ({@link #FRESH_SHARE}) - else it is
 * renewed; extras only into free buff slots; the offer says what of the set this seller lacks and who has it, the market's second offer
 * is the seller who adds most of that.</li>
 * <li><b>Core 16.11e</b> (user 16.11: Orard took 40 000 from AnnaFrey, gave no buff and no money back) - a live buyer pays after the
 * buffs, only for the ones that landed; «у меня всего N» cuts the set to N; «верни деньги» / «нет больше денег» are answered by code;
 * money a deal leaves unsettled is a {@link Debt} (data/aibots/debts.json): the bot keeps it aside and at the buyer's next login offers
 * «1) верну деньги 2) набафаю на эту сумму»; a buyer who did not pay pays first next time.</li>
 * </ul>
 */
final class AiBuffs
{
	/** Buffs are bought from this level on (the user: from 20 bots interact more). */
	static final int MIN_LEVEL = 20;
	/**
	 * ADR-0086 (owner quiz 19.12): a bot buys the buffs of a live player from this level (the run of 19.12: 2 bots of 101 were 20+ in
	 * the evening of a new world - nobody answered his shouts). The sellers and the deals between bots stay at {@link #MIN_LEVEL}.
	 */
	static final int BUYER_MIN_LEVEL = 10;
	/** A buff with less than this left is "running out" - bought again ("на откате"). */
	static final int REFRESH_LEFT_S = 600;
	/** Player meetings: the bot must be there within 10 minutes. */
	static final int MEET_MAX_S = 600;
	/** A player has this long to come after the bot is at the meeting point. */
	static final long MEET_WAIT_MS = 600_000;
	/** Bot-bot: sellers this close are walked to; farther ones only when both are in the same town. */
	static final int NEAR_SELLER = 3500;
	static final int TOWN_SELLER = 8000;
	/** Bot-bot deal limits. */
	static final long DEAL_MAX_MS = 240_000;
	static final long WALK_MAX_MS = 90_000;
	static final long CAST_WAIT_MS = 9000;
	static final long PAIR_COOLDOWN_FAIL_MS = 1_800_000;
	static final long PAIR_COOLDOWN_DONE_MS = 1_200_000;
	static final long SHOP_GAP_MS = 75_000;
	static final long ADVERT_GAP_MS = 1_800_000;
	/** Core 15.11e (user: "every ~10 minutes, spam is better than a dead trade"): a seller's own advert in the trade chat. */
	static final long AD_GAP_MS = 600_000;
	/** Core 15.11e: an advert is heard by the bots this long; a buyer within {@link #AD_REACH} of the seller comes to him. */
	static final long AD_FRESH_MS = 900_000;
	static final int AD_REACH = 12_000;
	static final long AD_WALK_MAX_MS = 200_000;
	/** Player talks are forgotten after this. */
	static final long TALK_TTL_MS = 600_000;
	/**
	 * Player deals: the whole thing (agree, travel, meet, pay, cast) ends within this. Core 15.11f: 40 min (was 27) - the seller comes to the
	 * player from anywhere now (SoE, gatekeepers); AiGoals.DEAL_TIMEOUT_MS is 2 minutes longer.
	 */
	static final long PLAYER_DEAL_MAX_MS = 2_400_000;
	static final int TRADE_DISTANCE = 120;
	static final int CAST_DISTANCE = 350;
	/** Core 16.11e: after the buffs the buyer has this long to pay (a reminder every minute); a refund walks up to him this long. */
	static final long PAY_WAIT_MS = 300_000;
	static final long REFUND_MAX_MS = 600_000;
	/** Core 16.11e: the «1 / 2» answer to the debt question counts this long after it was asked. */
	static final long DEBT_ASK_TTL_MS = 900_000;

	// ---------------------------------------------------------------- catalog

	enum For
	{
		FIGHTER,
		MAGE,
		BOTH
	}

	/**
	 * Core 15.11: what a buff is - plain buffs (Prophet, Elders, Bishop), chants (Warcryer / Overlord, party), Pa'agrio buffs (Overlord,
	 * party or clan), songs (Swordsinger) and dances (Bladedancer): songs and dances need a party; Core 15.11f (user 15.11 evening) - they last
 * 2 hours like every other buff (setup\10 step 7, SkillDurationList; Dance of Medusa - a debuff - not).
	 */
	enum Kind
	{
		BUFF,
		CHANT,
		SONG,
		DANCE
	}

	/**
	 * One sellable buff.
	 * @param prio 3 = everybody wants it (Haste, Acumen, Wind Walk...), 2 = good, 1 = nice to have
	 * @param party needs a party (chants, Pa'agrio, songs, dances, PARTY_MEMBER buffs) - the target type of the skill decides it too
	 * @param shield only for a player with a shield
	 * @param kind plain buff, chant, song or dance
	 * @param consent Core 15.11 (user): cast only when the buyer agreed - Berserker Spirit / Rage of Pa'agrio cut the defence, the
	 *            prophecies and Chant of Victory / Magnus' Chant / Victories of Pa'agrio replace several buffs already on him
	 */
	record Buff(int id, String name, For who, int prio, boolean party, boolean shield, Kind kind, boolean consent)
	{
		boolean songOrDance()
		{
			return (kind == Kind.SONG) || (kind == Kind.DANCE);
		}
	}

	/** A buff to cast now: the skill and on whom (PARTY skills on the caster). */
	record Cast(Skill skill, Creature target)
	{
	}

	static final Map<Integer, Buff> CATALOG = new LinkedHashMap<>();
	/** Core 15.11d (user 15.11: "make buff prices 10 times higher"): was 150 / 250 / 400. */
	private static final int[] BASE_PRICE =
	{
		0,
		1500,
		2500,
		4000
	};
	/** Core 15.11d: the least a set / a buff costs (was 100). */
	static final int MIN_PRICE = 1000;
	/** Core 15.11 (user: "no price per buff - the level and the price of the full buff"): a full set costs this share of its parts. */
	static final double SET_DISCOUNT = 0.6;
	/**
	 * Core 15.11: songs and dances lasted 2 minutes and cost a quarter of a buff; Core 15.11f (user 15.11 evening: "songs and dances 2 hours
	 * too") - they last 2 hours now and cost as much as a buff.
	 */
	static final double SONG_PRICE = 1.0;
	static
	{
		// Core 15.11 (user: "look at all the fighter and mage buffs - Warcryer, Swordsinger, Bladedancer, Prophet... have plenty, they
		// must cast everything they have"): every buff a class of Interlude can put on another player - the class skill trees of the
		// datapack (stats/players/skillTrees, operateType A2, target ONE / PARTY / PARTY_MEMBER / PARTY_CLAN) and Mobius' own scheme
		// buffer list (SchemeBufferSkills.xml) for fighter / mage. Left out: heals (Chant of Life, Heart of Pa'agrio, Greater Heal), 10-30 s
		// invincibility, the element / poison / holy resistances, Kiss of Eva and Decrease Weight (no weight on this server).
		// Fighters.
		add(1086, "Haste", For.FIGHTER, 3, false, false, Kind.BUFF, false);
		add(1068, "Might", For.FIGHTER, 3, false, false, Kind.BUFF, false);
		add(1240, "Guidance", For.FIGHTER, 2, false, false, Kind.BUFF, false);
		add(1242, "Death Whisper", For.FIGHTER, 2, false, false, Kind.BUFF, false);
		add(1077, "Focus", For.FIGHTER, 2, false, false, Kind.BUFF, false);
		add(1268, "Vampiric Rage", For.FIGHTER, 2, false, false, Kind.BUFF, false);
		add(1388, "Greater Might", For.FIGHTER, 2, false, false, Kind.BUFF, false);
		add(1087, "Agility", For.FIGHTER, 1, false, false, Kind.BUFF, false);
		add(1043, "Holy Weapon", For.FIGHTER, 1, true, false, Kind.BUFF, false);
		add(1243, "Bless Shield", For.FIGHTER, 1, false, true, Kind.BUFF, false);
		add(1304, "Advanced Block", For.FIGHTER, 1, false, true, Kind.BUFF, false);
		// Mages.
		add(1085, "Acumen", For.MAGE, 3, false, false, Kind.BUFF, false);
		add(1059, "Empower", For.MAGE, 3, false, false, Kind.BUFF, false);
		add(1078, "Concentration", For.MAGE, 2, false, false, Kind.BUFF, false);
		add(1303, "Wild Magic", For.MAGE, 2, false, false, Kind.BUFF, false);
		add(1397, "Clarity", For.MAGE, 2, false, false, Kind.BUFF, false);
		add(1389, "Greater Shield", For.MAGE, 2, false, false, Kind.BUFF, false);
		add(1048, "Blessed Soul", For.MAGE, 1, false, false, Kind.BUFF, false);
		// Everybody.
		add(1204, "Wind Walk", For.BOTH, 3, false, false, Kind.BUFF, false);
		add(1040, "Shield", For.BOTH, 3, false, false, Kind.BUFF, false);
		add(1036, "Magic Barrier", For.BOTH, 2, false, false, Kind.BUFF, false);
		add(1045, "Blessed Body", For.BOTH, 2, false, false, Kind.BUFF, false);
		add(1311, "Body of Avatar", For.BOTH, 2, true, false, Kind.BUFF, false);
		add(1010, "Soul Shield", For.BOTH, 2, false, false, Kind.BUFF, false);
		add(1044, "Regeneration", For.BOTH, 1, false, false, Kind.BUFF, false);
		add(1035, "Mental Shield", For.BOTH, 1, false, false, Kind.BUFF, false);
		add(1307, "Prayer", For.BOTH, 1, true, false, Kind.BUFF, false);
		// Only with the buyer's consent (they cut the defence or replace other buffs).
		add(1062, "Berserker Spirit", For.BOTH, 2, true, false, Kind.BUFF, true);
		add(1356, "Prophecy of Fire", For.FIGHTER, 3, true, false, Kind.BUFF, true);
		add(1357, "Prophecy of Wind", For.FIGHTER, 3, true, false, Kind.BUFF, true);
		add(1355, "Prophecy of Water", For.MAGE, 3, true, false, Kind.BUFF, true);
		// Chants of the Warcryer / Overlord (party).
		add(1007, "Chant of Battle", For.FIGHTER, 3, true, false, Kind.CHANT, false);
		add(1251, "Chant of Fury", For.FIGHTER, 3, true, false, Kind.CHANT, false);
		add(1253, "Chant of Rage", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1308, "Chant of Predator", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1309, "Chant of Eagle", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1310, "Chant of Vampire", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1390, "War Chant", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1252, "Chant of Evasion", For.FIGHTER, 1, true, false, Kind.CHANT, false);
		add(1002, "Flame Chant", For.MAGE, 3, true, false, Kind.CHANT, false);
		add(1009, "Chant of Shielding", For.BOTH, 2, true, false, Kind.CHANT, false);
		add(1006, "Chant of Fire", For.BOTH, 2, true, false, Kind.CHANT, false);
		add(1391, "Earth Chant", For.BOTH, 1, true, false, Kind.CHANT, false);
		add(1284, "Chant of Revenge", For.BOTH, 1, true, false, Kind.CHANT, false);
		add(1362, "Chant of Spirit", For.BOTH, 1, true, false, Kind.CHANT, false);
		add(1363, "Chant of Victory", For.FIGHTER, 3, true, false, Kind.CHANT, true);
		add(1413, "Magnus' Chant", For.MAGE, 3, true, false, Kind.CHANT, true);
		// Pa'agrio (Overlord: party or clan).
		add(1003, "Pa'agrian Gift", For.FIGHTER, 3, true, false, Kind.CHANT, false);
		add(1282, "Pa'agrian Haste", For.BOTH, 3, true, false, Kind.CHANT, false);
		add(1004, "The Wisdom of Pa'agrio", For.MAGE, 3, true, false, Kind.CHANT, false);
		add(1365, "The Soul of Pa'agrio", For.MAGE, 3, true, false, Kind.CHANT, false);
		add(1005, "Blessings of Pa'agrio", For.BOTH, 2, true, false, Kind.CHANT, false);
		add(1008, "The Glory of Pa'agrio", For.BOTH, 2, true, false, Kind.CHANT, false);
		add(1249, "The Vision of Pa'agrio", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1364, "The Eye of Pa'agrio", For.FIGHTER, 2, true, false, Kind.CHANT, false);
		add(1260, "The Tact of Pa'agrio", For.FIGHTER, 1, true, false, Kind.CHANT, false);
		add(1250, "Under the Protection of Pa'agrio", For.FIGHTER, 1, true, true, Kind.CHANT, false);
		add(1415, "Pa'agrio's Emblem", For.BOTH, 1, true, false, Kind.CHANT, false);
		add(1416, "Pa'agrio's Fist", For.BOTH, 1, true, false, Kind.CHANT, false);
		add(1261, "The Rage of Pa'agrio", For.FIGHTER, 2, true, false, Kind.CHANT, true);
		add(1414, "Victories of Pa'agrio", For.FIGHTER, 3, true, false, Kind.CHANT, true);
		// Songs of the Swordsinger (party, 2 h since Core 15.11f).
		add(268, "Song of Wind", For.BOTH, 3, true, false, Kind.SONG, false);
		add(264, "Song of Earth", For.BOTH, 2, true, false, Kind.SONG, false);
		add(267, "Song of Warding", For.BOTH, 2, true, false, Kind.SONG, false);
		add(304, "Song of Vitality", For.BOTH, 2, true, false, Kind.SONG, false);
		add(269, "Song of Hunter", For.FIGHTER, 2, true, false, Kind.SONG, false);
		add(363, "Song of Meditation", For.MAGE, 2, true, false, Kind.SONG, false);
		add(265, "Song of Life", For.BOTH, 1, true, false, Kind.SONG, false);
		add(266, "Song of Water", For.FIGHTER, 1, true, false, Kind.SONG, false);
		add(305, "Song of Vengeance", For.BOTH, 1, true, false, Kind.SONG, false);
		add(364, "Song of Champion", For.FIGHTER, 1, true, false, Kind.SONG, false);
		add(349, "Song of Renewal", For.MAGE, 1, true, false, Kind.SONG, false);
		// Dances of the Bladedancer (party, 2 h since Core 15.11f).
		add(271, "Dance of the Warrior", For.FIGHTER, 3, true, false, Kind.DANCE, false);
		add(275, "Dance of Fury", For.FIGHTER, 3, true, false, Kind.DANCE, false);
		add(273, "Dance of the Mystic", For.MAGE, 3, true, false, Kind.DANCE, false);
		add(274, "Dance of Fire", For.FIGHTER, 2, true, false, Kind.DANCE, false);
		add(272, "Dance of Inspiration", For.FIGHTER, 2, true, false, Kind.DANCE, false);
		add(310, "Dance of the Vampire", For.FIGHTER, 2, true, false, Kind.DANCE, false);
		add(276, "Dance of Concentration", For.MAGE, 2, true, false, Kind.DANCE, false);
		add(365, "Siren's Dance", For.MAGE, 2, true, false, Kind.DANCE, false);
		add(277, "Dance of Light", For.FIGHTER, 1, true, false, Kind.DANCE, false);
		// Core 07.12b (user quiz 07.12): the buffs of a summoner's buffer (Feline Queen / Unicorn Seraphim; party, 2 h by setup\10) - cast
		// by the summon, not the seller (AiPetBuffs); Blessing and Gift of one summon replace each other (one abnormal type).
		add(AiPetBuffs.BLESSING_OF_QUEEN, "Blessing of Queen", For.FIGHTER, 2, true, false, Kind.BUFF, false);
		add(AiPetBuffs.GIFT_OF_QUEEN, "Gift of Queen", For.FIGHTER, 2, true, false, Kind.BUFF, false);
		add(AiPetBuffs.BLESSING_OF_SERAPHIM, "Blessing of Seraphim", For.MAGE, 2, true, false, Kind.BUFF, false);
		add(AiPetBuffs.GIFT_OF_SERAPHIM, "Gift of Seraphim", For.MAGE, 2, true, false, Kind.BUFF, false);
	}

	private static void add(int id, String name, For who, int prio, boolean party, boolean shield, Kind kind, boolean consent)
	{
		CATALOG.put(id, new Buff(id, name, who, prio, party, shield, kind, consent));
	}

	// ---------------------------------------------------------------- Core 15.11c: the full buff of a profession

	/**
	 * Core 15.11c (user 15.11: "the buffer gave me 5 buffs - is there no run speed, attack speed, shield? Chants with the same effect - the
	 * Warcryer must give all of them, by the profession of the one he buffs"; his sheet «Lineage 2 Interlude - 24 бафа по классам»): one
	 * effect of the game is one abnormal type - Might, Chant of Battle and Pa'agrian Gift replace each other on the target (the core keeps
	 * the higher abnormal level, EffectList#add), so for every effect the buyer's profession wants the seller casts his strongest skill of
	 * it. A slot lists its catalog skills; with equal abnormal levels the first one is taken (a plain buff before a chant - no party).
	 */
	enum Slot
	{
		P_ATK(1068, 1007, 1003),
		GREATER_MIGHT(1388, 1390),
		GREATER_SHIELD(1389, 1391),
		HASTE(1086, 1251),
		WIND_WALK(1204, 1282),
		FOCUS(1077, 1308),
		DEATH_WHISPER(1242, 1253, 1364),
		GUIDANCE(1240, 1309, 1249),
		BLESSED_BODY(1045, 1311),
		SHIELD(1040, 1010, 1009, 1005),
		MAGIC_BARRIER(1036, 1006, 1008),
		VAMPIRIC(1268, 1310),
		EVASION(1087, 1252, 1260),
		MENTAL_SHIELD(1035),
		ACUMEN(1085, 1002, 1004),
		EMPOWER(1059, 1365),
		WILD_MAGIC(1303),
		CONCENTRATION(1078),
		BLESSED_SOUL(1048),
		CLARITY(1397),
		SHIELD_RATE(1243, 1250),
		BLOCK(1304),
		HOLY_WEAPON(1043),
		REGENERATION(1044),
		PRAYER(1307),
		REVENGE(1284),
		SPIRIT(1362, 1415),
		CP(1416),
		BERSERKER(1062, 1261),
		VICTORY(1363, 1414, 1356),
		PROPHECY_WIND(1357),
		MAGNUS(1413, 1355),
		DANCE_WARRIOR(271),
		DANCE_FURY(275),
		DANCE_FIRE(274),
		DANCE_INSPIRATION(272),
		DANCE_VAMPIRE(310),
		DANCE_LIGHT(277),
		DANCE_MYSTIC(273),
		DANCE_CONCENTRATION(276),
		DANCE_SIREN(365),
		SONG_HUNTER(269),
		SONG_EARTH(264),
		SONG_WARDING(267),
		SONG_WIND(268),
		SONG_VITALITY(304),
		SONG_CHAMPION(364),
		SONG_WATER(266),
		SONG_MEDITATION(363),
		SONG_RENEWAL(349),
		SONG_LIFE(265),
		SONG_VENGEANCE(305),
		// Core 07.12b: the summon buffs - one slot each, so a profession's order picks one of the pair (the plan keeps one per abnormal type).
		QUEEN_CRIT(AiPetBuffs.BLESSING_OF_QUEEN),
		QUEEN_ATK(AiPetBuffs.GIFT_OF_QUEEN),
		SERAPHIM_MP(AiPetBuffs.BLESSING_OF_SERAPHIM),
		SERAPHIM_REUSE(AiPetBuffs.GIFT_OF_SERAPHIM);

		final int[] ids;

		Slot(int... ids)
		{
			this.ids = ids;
		}

		/** The first catalog buff of the slot: its name, kind, priority, consent. */
		Buff buff()
		{
			return CATALOG.get(ids[0]);
		}

		String title()
		{
			final Buff b = buff();
			return b == null ? name() : b.name();
		}
	}

	private static final Map<Integer, Slot> SLOT_OF = new LinkedHashMap<>();
	static
	{
		for (Slot slot : Slot.values())
		{
			for (int id : slot.ids)
			{
				SLOT_OF.put(id, slot);
			}
		}
	}

	/** Core 15.11c: the slot of a catalog buff, or null. */
	static Slot slotOf(int skillId)
	{
		return SLOT_OF.get(skillId);
	}

	/**
	 * Core 15.11c: the set of a profession (the user's sheet, by this server's data): the slots it wants - best first, the order of casting
	 * and of trimming to a budget; the consent ones (Berserker, prophecies, Victory, Magnus) are asked before they are cast - and the slots it
	 * never takes. Anything else of its kind (fighter / mage, a shield buff with a shield) is an extra: cast only into free buff slots.
	 * @param role «фулл баф танка» - the word for the buyer
	 */
	record Profile(String role, boolean mage, List<Slot> wants, Set<Slot> banned)
	{
	}

	private static final Set<Slot> MAGE_SLOTS = EnumSet.of(Slot.ACUMEN, Slot.EMPOWER, Slot.WILD_MAGIC, Slot.CONCENTRATION, Slot.CLARITY, Slot.MAGNUS, Slot.DANCE_MYSTIC, Slot.DANCE_CONCENTRATION, Slot.DANCE_SIREN, Slot.SONG_MEDITATION, Slot.SONG_RENEWAL, Slot.SERAPHIM_MP, Slot.SERAPHIM_REUSE);
	private static final Set<Slot> FIGHTER_SLOTS = EnumSet.of(Slot.P_ATK, Slot.GREATER_MIGHT, Slot.HASTE, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.VAMPIRIC, Slot.EVASION, Slot.SHIELD_RATE, Slot.BLOCK, Slot.HOLY_WEAPON, Slot.VICTORY, Slot.PROPHECY_WIND, Slot.DANCE_WARRIOR, Slot.DANCE_FURY, Slot.DANCE_FIRE, Slot.DANCE_INSPIRATION, Slot.DANCE_VAMPIRE, Slot.DANCE_LIGHT, Slot.SONG_HUNTER, Slot.SONG_CHAMPION, Slot.QUEEN_CRIT, Slot.QUEEN_ATK);
	private static final List<Slot> DANCES_FIGHTER = List.of(Slot.DANCE_WARRIOR, Slot.DANCE_FURY, Slot.DANCE_FIRE, Slot.DANCE_INSPIRATION, Slot.DANCE_VAMPIRE, Slot.DANCE_LIGHT);
	private static final List<Slot> DANCES_ARCHER = List.of(Slot.DANCE_WARRIOR, Slot.DANCE_FURY, Slot.DANCE_FIRE, Slot.DANCE_INSPIRATION, Slot.DANCE_LIGHT);
	private static final List<Slot> SONGS_FIGHTER = List.of(Slot.SONG_HUNTER, Slot.SONG_EARTH, Slot.SONG_WARDING, Slot.SONG_WIND, Slot.SONG_VITALITY, Slot.SONG_CHAMPION);
	// The sheet gives mages Dance of Fire / Warrior / Fury too - physical crit, P.Atk and attack speed do nothing for a mage and take slots.
	private static final List<Slot> DANCES_MAGE = List.of(Slot.DANCE_MYSTIC, Slot.DANCE_CONCENTRATION, Slot.DANCE_SIREN);
	private static final List<Slot> SONGS_MAGE = List.of(Slot.SONG_WARDING, Slot.SONG_WATER, Slot.SONG_MEDITATION, Slot.SONG_RENEWAL, Slot.SONG_VITALITY, Slot.SONG_WIND);

	/** Melee damage dealers (Duelist, Titan, Grand Khavatari, Fortune Seeker and their lines; the base fighters). */
	static final Profile DD = profile("воина", false, banned(MAGE_SLOTS, Slot.GREATER_SHIELD, Slot.BLESSED_SOUL), DANCES_FIGHTER, SONGS_FIGHTER, Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.SHIELD, Slot.GREATER_MIGHT, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.MAGIC_BARRIER, Slot.BLESSED_BODY, Slot.VAMPIRIC, Slot.BERSERKER, Slot.VICTORY, Slot.QUEEN_ATK, Slot.QUEEN_CRIT);
	/** Dreadnought / Warlord (the sheet: no Berserker). */
	static final Profile POLEARM = profile("воина", false, banned(MAGE_SLOTS, Slot.GREATER_SHIELD, Slot.BLESSED_SOUL), DANCES_FIGHTER, SONGS_FIGHTER, Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.SHIELD, Slot.GREATER_MIGHT, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.MAGIC_BARRIER, Slot.BLESSED_BODY, Slot.VAMPIRIC, Slot.VICTORY, Slot.QUEEN_ATK, Slot.QUEEN_CRIT);
	/** Sword Muse / Spectral Dancer and their lines (the sheet: a physical DD with Mental Shield instead of Berserker). */
	static final Profile DANCER = profile("воина", false, banned(MAGE_SLOTS, Slot.GREATER_SHIELD, Slot.BLESSED_SOUL), DANCES_FIGHTER, SONGS_FIGHTER, Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.SHIELD, Slot.GREATER_MIGHT, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.MAGIC_BARRIER, Slot.BLESSED_BODY, Slot.MENTAL_SHIELD, Slot.VAMPIRIC, Slot.VICTORY, Slot.QUEEN_ATK, Slot.QUEEN_CRIT);
	/** Phoenix / Hell Knight, Eva's / Shillien Templar, Maestro and their lines (Greater Shield, Mental Shield; never Berserker). */
	static final Profile TANK = profile("танка", false, banned(MAGE_SLOTS, Slot.GREATER_MIGHT, Slot.BERSERKER, Slot.BLESSED_SOUL), DANCES_FIGHTER, SONGS_FIGHTER, Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.SHIELD, Slot.GREATER_SHIELD, Slot.MAGIC_BARRIER, Slot.BLESSED_BODY, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.MENTAL_SHIELD, Slot.VICTORY, Slot.QUEEN_ATK, Slot.QUEEN_CRIT);
	/** Adventurer, Wind Rider, Ghost Hunter and their lines (accuracy, evasion, crits; Prophecy of Wind). */
	static final Profile DAGGER = profile("даггера", false, banned(MAGE_SLOTS, Slot.GREATER_SHIELD, Slot.BLESSED_SOUL), DANCES_FIGHTER, SONGS_FIGHTER, Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.EVASION, Slot.SHIELD, Slot.GREATER_MIGHT, Slot.MAGIC_BARRIER, Slot.BLESSED_BODY, Slot.BERSERKER, Slot.PROPHECY_WIND, Slot.VICTORY, Slot.QUEEN_CRIT, Slot.QUEEN_ATK);
	/** Sagittarius, Moonlight / Ghost Sentinel and their lines (Guidance first; never vampirism). */
	static final Profile ARCHER = profile("лучника", false, banned(MAGE_SLOTS, Slot.GREATER_SHIELD, Slot.VAMPIRIC, Slot.DANCE_VAMPIRE), DANCES_ARCHER, SONGS_FIGHTER, Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.GUIDANCE, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.SHIELD, Slot.GREATER_MIGHT, Slot.MAGIC_BARRIER, Slot.BLESSED_BODY, Slot.BLESSED_SOUL, Slot.VICTORY, Slot.QUEEN_CRIT, Slot.QUEEN_ATK);
	/** Archmage, Soultaker, Mystic Muse, Storm Screamer and their lines; the base mages. */
	static final Profile MAGE = profile("мага", true, FIGHTER_SLOTS, DANCES_MAGE, SONGS_MAGE, Slot.ACUMEN, Slot.EMPOWER, Slot.WIND_WALK, Slot.SHIELD, Slot.MAGIC_BARRIER, Slot.CONCENTRATION, Slot.WILD_MAGIC, Slot.BLESSED_BODY, Slot.BLESSED_SOUL, Slot.MENTAL_SHIELD, Slot.BERSERKER, Slot.MAGNUS, Slot.SERAPHIM_MP, Slot.SERAPHIM_REUSE);
	/**
	 * Arcana Lord, Elemental / Spectral Master and their lines (the sheet: the mage set for themselves). Core 07.12b (user quiz 07.12): their
	 * servitor gets the set of its type (petSlots: a fighter's, a mage's, none for the buffer); a summoner with Feline Queen / Unicorn
	 * Seraphim sells its buffs (AiPetBuffs: the buffer is called for the sale and sent away).
	 */
	static final Profile SUMMONER = profile("саммонера", true, FIGHTER_SLOTS, DANCES_MAGE, SONGS_MAGE, Slot.ACUMEN, Slot.EMPOWER, Slot.WIND_WALK, Slot.SHIELD, Slot.MAGIC_BARRIER, Slot.CONCENTRATION, Slot.WILD_MAGIC, Slot.BLESSED_BODY, Slot.BLESSED_SOUL, Slot.MENTAL_SHIELD, Slot.BERSERKER, Slot.MAGNUS, Slot.SERAPHIM_MP, Slot.SERAPHIM_REUSE);
	/** Cardinal, Eva's / Shillien Saint and their lines (casting speed, MP, Clarity). */
	static final Profile HEALER = profile("хилера", true, FIGHTER_SLOTS, DANCES_MAGE, SONGS_MAGE, Slot.ACUMEN, Slot.WIND_WALK, Slot.CONCENTRATION, Slot.SHIELD, Slot.MAGIC_BARRIER, Slot.BLESSED_SOUL, Slot.CLARITY, Slot.BLESSED_BODY, Slot.MENTAL_SHIELD, Slot.EMPOWER, Slot.BERSERKER, Slot.MAGNUS, Slot.SERAPHIM_MP, Slot.SERAPHIM_REUSE);
	/** Hierophant, Dominator, Doomcryer and their lines (the mage set). */
	static final Profile SUPPORT = profile("саппорта", true, FIGHTER_SLOTS, DANCES_MAGE, SONGS_MAGE, Slot.ACUMEN, Slot.EMPOWER, Slot.WIND_WALK, Slot.SHIELD, Slot.MAGIC_BARRIER, Slot.CONCENTRATION, Slot.WILD_MAGIC, Slot.BLESSED_BODY, Slot.BLESSED_SOUL, Slot.MENTAL_SHIELD, Slot.BERSERKER, Slot.MAGNUS, Slot.SERAPHIM_MP, Slot.SERAPHIM_REUSE);

	private static final Map<Integer, Profile> PROFILES = new java.util.HashMap<>();
	static
	{
		// Class ids of Interlude (PlayerClass): base and 1st / 2nd / 3rd professions of a line share its profile.
		put(DD, 0, 1, 2, 88, 18, 31, 44, 45, 46, 113, 47, 48, 114, 53, 54, 55, 117);
		put(POLEARM, 3, 89);
		put(DANCER, 21, 100, 34, 107);
		put(TANK, 4, 5, 90, 6, 91, 19, 20, 99, 32, 33, 106, 56, 57, 118);
		put(DAGGER, 7, 8, 93, 22, 23, 101, 35, 36, 108);
		put(ARCHER, 9, 92, 24, 102, 37, 109);
		put(MAGE, 10, 11, 12, 94, 13, 95, 25, 26, 27, 103, 38, 39, 40, 110);
		put(SUMMONER, 14, 96, 28, 104, 41, 111);
		put(HEALER, 15, 16, 97, 29, 30, 105, 42, 43, 112);
		put(SUPPORT, 17, 98, 49, 50, 51, 115, 52, 116);
	}

	private static void put(Profile profile, int... classIds)
	{
		for (int id : classIds)
		{
			PROFILES.put(id, profile);
		}
	}

	private static Profile profile(String role, boolean mage, Set<Slot> banned, List<Slot> dances, List<Slot> songs, Slot... buffs)
	{
		final List<Slot> wants = new ArrayList<>(List.of(buffs));
		wants.addAll(dances);
		wants.addAll(songs);
		return new Profile(role, mage, List.copyOf(wants), banned);
	}

	private static Set<Slot> banned(Set<Slot> base, Slot... more)
	{
		final Set<Slot> set = EnumSet.copyOf(base);
		set.addAll(List.of(more));
		return set;
	}

	/** Core 15.11c: the buff set of the player's profession. */
	/** ADR-1011: the two are of one party or one clan - a buff asked for by name is given whatever the profession (AiBuffAsk). */
	static boolean mates(Player a, Player b)
	{
		return (a != null) && (b != null) && (a != b) && ((a.isInParty() && (a.getParty() == b.getParty())) || ((a.getClanId() > 0) && (a.getClanId() == b.getClanId())));
	}

	static Profile profileOf(Player p)
	{
		final Profile pr = PROFILES.get(p.getPlayerClass().getId());
		return pr != null ? pr : isMystic(p) ? MAGE : DD;
	}

	/**
	 * Core 15.11c: the profession takes this slot - one it wants, or an extra of its kind (not banned; a fighter / mage buff for its kind;
	 * the consent buffs only when wanted; a shield buff only with a shield).
	 */
	static boolean allowed(Profile pr, Slot slot, Player p)
	{
		final Buff b = slot.buff();
		if ((b == null) || pr.banned().contains(slot) || (b.shield() && ((p == null) || !hasShield(p))))
		{
			return false;
		}
		if (pr.wants().contains(slot))
		{
			return true;
		}
		if (b.consent())
		{
			return false;
		}
		return switch (b.who())
		{
			case BOTH -> true;
			case MAGE -> pr.mage();
			case FIGHTER -> !pr.mage();
		};
	}

	/** Core 15.11c: the seller knows a skill of the slot (whether or not he can cast it now). */
	static boolean knowsSlot(Player seller, Slot slot)
	{
		for (int id : slot.ids)
		{
			if (seller.getKnownSkill(id) != null)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Core 15.11c: the seller's strongest skill of the slot he can put on the buyer now - the highest abnormal level (the one the core keeps),
	 * a target he can reach (ONE, or a party one with a party), its Spirit Ore, a shield buff only on a shield.
	 * @param buyer null = no one in particular (the advert): no shield buffs
	 */
	static Skill bestOf(Player seller, Slot slot, boolean partyOk, Player buyer)
	{
		return bestOfIds(seller, slot.ids, partyOk, buyer);
	}

	/** Core 15.11d: {@link #bestOf} over any skills of one effect (a slot, an option of a choice). */
	static Skill bestOfIds(Player seller, int[] ids, boolean partyOk, Player buyer)
	{
		Skill best = null;
		for (int id : ids)
		{
			Skill s = seller.getKnownSkill(id);
			if (s == null)
			{
				s = AiPetBuffs.offered(seller, id); // Core 07.12b: a buff of the summoner's buffer (its template's level), if the swap may run now.
			}
			if ((s == null) || (needsParty(s) && !partyOk))
			{
				continue;
			}
			if ((s.getTargetType() != TargetType.ONE) && !needsParty(s))
			{
				continue; // SELF / AURA... - not for another player.
			}
			final Buff b = CATALOG.get(id);
			if ((b != null) && b.shield() && ((buyer == null) || !hasShield(buyer)))
			{
				continue;
			}
			if (!hasReagents(seller, s))
			{
				continue;
			}
			if ((best == null) || (s.getAbnormalLevel() > best.getAbnormalLevel()) || ((s.getAbnormalLevel() == best.getAbnormalLevel()) && (s.getAbnormalTime() > best.getAbnormalTime())))
			{
				best = s; // The strongest; of equal ones - the longest.
			}
		}
		return best;
	}

	/**
	 * Core 15.11c: the effect on the player that makes this skill needless or keeps it from landing - the same skill or the same abnormal
	 * type of a higher level (the core refuses a lesser one: EffectList#add), or of the same or higher level with at least
	 * {@link #refreshLeft} left. null = it lands and helps. 15.11: a knight's own Defense Aura (PD_UP, level 2) was taken for "has Shield" -
	 * Soul Shield / Chant of Shielding (level 3) were never cast, though the core puts them over the aura.
	 */
	static Skill coverOf(Player p, Skill s, boolean fresh)
	{
		final AbnormalType type = s.getAbnormalType();
		final int keep = fresh ? freshLeft(s) : refreshLeft(s);
		for (BuffInfo info : p.getEffectList().getEffects())
		{
			final Skill k = info.getSkill();
			if ((k == null) || k.isDebuff())
			{
				continue;
			}
			if ((k.getId() != s.getId()) && (type.isNone() || (k.getAbnormalType() != type)))
			{
				continue;
			}
			if (!type.isNone() && (k.getAbnormalLevel() > s.getAbnormalLevel()))
			{
				return k; // Stronger than ours: ours would be refused.
			}
			if ((k.getAbnormalLevel() >= s.getAbnormalLevel()) && (info.getTime() >= keep))
			{
				return k;
			}
		}
		return null;
	}

	/** Core 15.11c: the skill is on the player (or something it cannot beat) - nothing to cast; after a cast - it landed. */
	static boolean covered(Player p, Skill s)
	{
		return coverOf(p, s, false) != null;
	}

	/** Core 15.11c: {@link #covered}; {@code fresh} - a sale: only a nearly full buff counts ({@link #FRESH_SHARE}). */
	static boolean covered(Player p, Skill s, boolean fresh)
	{
		return coverOf(p, s, fresh) != null;
	}

	/**
	 * Core 15.11c (user 15.11: "not only the strength - the time too: the buffs must be renewed, else what for?"): a sale gives a full
	 * set - a buff on the buyer counts only with at least this share of its time left (2 h: 102 min - one cast 18+ minutes ago is renewed).
	 * The party rebuff keeps {@link #refreshLeft} (no MP burnt on fresh buffs).
	 */
	static final double FRESH_SHARE = 0.85;

	static int freshLeft(Skill s)
	{
		return Math.max(refreshLeft(s), (int) (s.getAbnormalTime() * FRESH_SHARE));
	}

	/** Core 15.11c: the player has an effect of this abnormal type (a new one replaces it - no new buff slot is taken). */
	private static boolean hasType(Player p, Skill s)
	{
		final AbnormalType type = s.getAbnormalType();
		for (BuffInfo info : p.getEffectList().getEffects())
		{
			final Skill k = info.getSkill();
			if ((k != null) && !k.isDebuff() && ((k.getId() == s.getId()) || (!type.isNone() && (k.getAbnormalType() == type))))
			{
				return true;
			}
		}
		return false;
	}

	/** Core 15.11c: the player has a buff of the slot from someone (not his own aura / Sprint) with time left. */
	static boolean hasSlot(Player p, Slot slot)
	{
		return slotOn(p, slot, true);
	}

	/**
	 * The review of 29.12 ("with 20 buffs the bot does not renew the ones that run out"): a buff of the slot is on the player,
	 * however little time it has left - its renewal takes no new buff place, the core puts the new one in the place of the old.
	 */
	static boolean wornSlot(Player p, Slot slot)
	{
		return slotOn(p, slot, false);
	}

	private static boolean slotOn(Player p, Slot slot, boolean timeLeft)
	{
		final AbnormalType type = abnormalOf(slot.ids[0]);
		for (BuffInfo info : p.getEffectList().getEffects())
		{
			final Skill k = info.getSkill();
			if ((k == null) || k.isDebuff() || (k.getTargetType() == TargetType.SELF))
			{
				continue;
			}
			if (((k.getId() == slot.ids[0]) || (!type.isNone() && (k.getAbnormalType() == type))) && (!timeLeft || (info.getTime() >= refreshLeft(k))))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Core 15.11e (user: "buy buffs for the pet too"): what a servitor wants. Core 19.11 (user 19.11: "the horse hits with water - it needs
	 * the mage buffs, the cat hits with its paws - a warrior's"): a pet that hits with magic gets the mage set, the others the fighter set.
	 */
	private static final List<Slot> PET_SLOTS = List.of(Slot.P_ATK, Slot.HASTE, Slot.WIND_WALK, Slot.FOCUS, Slot.DEATH_WHISPER, Slot.GUIDANCE, Slot.VAMPIRIC, Slot.BLESSED_BODY, Slot.SHIELD, Slot.MAGIC_BARRIER, Slot.MENTAL_SHIELD);
	private static final List<Slot> PET_MAGIC_SLOTS = List.of(Slot.ACUMEN, Slot.EMPOWER, Slot.WIND_WALK, Slot.BLESSED_SOUL, Slot.CONCENTRATION, Slot.CLARITY, Slot.BLESSED_BODY, Slot.SHIELD, Slot.MAGIC_BARRIER, Slot.MENTAL_SHIELD);

	/**
	 * Core 15.11e: the buffs a seller can put on a pet (a servitor of a summoner) that it lacks - one skill per effect, the strongest; no
	 * party buffs (chants cover the pet of a party member by themselves), no consent buffs.
	 */
	static List<Skill> petSet(Player seller, org.l2jmobius.gameserver.entity.actor.Summon pet, boolean fresh)
	{
		final List<Skill> out = new ArrayList<>();
		if ((seller == null) || (pet == null) || pet.isDead())
		{
			return out;
		}
		final Set<AbnormalType> taken = new HashSet<>();
		for (Slot slot : petSlots(pet))
		{
			final Skill s = bestOf(seller, slot, false, null);
			if ((s == null) || (!s.getAbnormalType().isNone() && !taken.add(s.getAbnormalType())) || petCovered(pet, s, fresh) || ((seller.getCurrentMp() < (s.getMpConsume() + s.getMpInitialConsume())) && !fresh))
			{
				continue;
			}
			out.add(s);
		}
		return out;
	}

	/** Core 19.11: a servitor that hits with magic (Unicorn Merrow's water, the mage cats) - Core 07.12b: its type by AiPet (a magic damage skill). */
	static boolean magicPet(org.l2jmobius.gameserver.entity.actor.Summon pet)
	{
		return AiPet.typeOf(pet) == AiPet.Type.MAGE;
	}

	/** Core 07.12b: the buffs a servitor wants by its type - a fighter's, a mage's; none for the buffer (it is out only for its own buffs). */
	static List<Slot> petSlots(org.l2jmobius.gameserver.entity.actor.Summon pet)
	{
		final AiPet.Type type = AiPet.typeOf(pet);
		return type == AiPet.Type.BUFFER ? List.of() : type == AiPet.Type.MAGE ? PET_MAGIC_SLOTS : PET_SLOTS;
	}

	/** Core 15.11e: the pet has this buff (or a stronger one of its effect) with most of its time left ({@code fresh}: a sale). */
	static boolean petCovered(org.l2jmobius.gameserver.entity.actor.Summon pet, Skill s, boolean fresh)
	{
		final AbnormalType type = s.getAbnormalType();
		final int keep = fresh ? freshLeft(s) : refreshLeft(s);
		for (BuffInfo info : pet.getEffectList().getEffects())
		{
			final Skill k = info.getSkill();
			if ((k == null) || k.isDebuff() || ((k.getId() != s.getId()) && (type.isNone() || (k.getAbnormalType() != type))))
			{
				continue;
			}
			if (!type.isNone() && (k.getAbnormalLevel() > s.getAbnormalLevel()))
			{
				return true;
			}
			if ((k.getAbnormalLevel() >= s.getAbnormalLevel()) && (info.getTime() >= keep))
			{
				return true;
			}
		}
		return false;
	}

	/** Core 15.11e: the pet has a buff of the slot (any strength, some time left). */
	static boolean hasPetSlot(org.l2jmobius.gameserver.entity.actor.Summon pet, Slot slot)
	{
		final AbnormalType type = abnormalOf(slot.ids[0]);
		for (BuffInfo info : pet.getEffectList().getEffects())
		{
			final Skill k = info.getSkill();
			if ((k != null) && !k.isDebuff() && ((k.getId() == slot.ids[0]) || (!type.isNone() && (k.getAbnormalType() == type))) && (info.getTime() >= refreshLeft(k)))
			{
				return true;
			}
		}
		return false;
	}

	/** Core 15.11e: the buyer's pet next to him (within 900), alive - or null. */
	static org.l2jmobius.gameserver.entity.actor.Summon petOf(Player p)
	{
		final org.l2jmobius.gameserver.entity.actor.Summon pet = p == null ? null : p.getSummon();
		return (pet == null) || pet.isDead() || (p.calculateDistance3D(pet) > 900) ? null : pet;
	}

	/**
	 * Core 15.11c: a seller's set for a buyer - what he casts (best first), what the buyer already has (and what covers it), what the
	 * buyer's profession wants and this seller cannot give at all.
	 * @param blocked slots of his profession the seller knows but cannot cast now (no Spirit Ore, no party)
	 * @param room free buff slots of the buyer before the sale
	 * @param asks Core 15.11d: the choices put to a player buyer (not in {@code skills})
	 */
	record SetPlan(Profile profile, List<Skill> skills, List<Slot> missing, List<String> has, List<String> blocked, int room, List<Ask> asks)
	{
	}

	/**
	 * Core 15.11c: the set by the buyer's profession. Pass 0 - the slots it wants (the strongest skill of each the seller has); pass 1 - the
	 * extras that fit him, only into free buff slots (MaxBuffAmount 20 counts songs and dances too - the core drops the oldest buff when full,
	 * an extra never pushes his other buffs out); pass 2 - the consent buffs his profession wants.
	 * @param fresh a sale: his buffs are renewed unless nearly full ({@link #FRESH_SHARE}); false - the party rebuff ({@link #refreshLeft})
	 * @param choose Core 15.11d: a player buyer - the effects that exclude each other ({@link Choice}) become {@link SetPlan#asks}
	 */
	static SetPlan plan(Player seller, Player buyer, boolean partyOk, boolean consent, boolean songs, boolean fresh, boolean choose)
	{
		final Profile pr = profileOf(buyer);
		final List<Skill> list = new ArrayList<>();
		final List<Slot> missing = new ArrayList<>();
		final List<String> has = new ArrayList<>();
		final List<String> blocked = new ArrayList<>();
		final boolean dancer = isDancer(seller); // A song / dance seller: his "missing" buffs are no news.
		final Set<AbnormalType> taken = new HashSet<>();
		final EffectList effects = buyer.getEffectList();
		final int room0 = buyer.getStat().getMaxBuffCount() - effects.getBuffCount() - effects.getDanceCount();
		int room = room0;
		int danceRoom = PlayerConfig.DANCES_MAX_AMOUNT - effects.getDanceCount();
		// ADR-1011 (owner 01.01.2027: a mystic of the party asks for Might and gets Empower): what a mate asked for by name comes first,
		// whatever his profession takes (AiBuffAsk) - a buff of the other kind, a banned one, a consent one (he named it himself).
		final List<Slot> asked = mates(seller, buyer) ? AiBuffAsk.asked(buyer.getName(), System.currentTimeMillis()) : List.of();
		final List<Slot> wants = new ArrayList<>(asked);
		pr.wants().stream().filter(slot -> !asked.contains(slot)).forEach(wants::add);
		for (int pass = 0; pass < 3; pass++)
		{
			for (Slot slot : pass == 1 ? List.of(Slot.values()) : wants)
			{
				final Buff b = slot.buff();
				final boolean byName = asked.contains(slot);
				if ((b == null) || (b.consent() != (pass == 2)) || ((pass == 1) && wants.contains(slot)) || !(byName ? !(b.shield() && !hasShield(buyer)) : allowed(pr, slot, buyer)) || (b.songOrDance() && !songs) || (b.consent() && !consent && !byName) || (choose && !byName && (choiceOf(slot) != null)))
				{
					continue;
				}
				final Skill s = bestOf(seller, slot, partyOk, buyer);
				if (s == null)
				{
					if ((pass != 1) && knowsSlot(seller, slot))
					{
						blocked.add(slot.title());
					}
					else if ((pass == 0) && !dancer && !b.songOrDance() && !AiPetBuffs.isSummonBuff(b.id()) && !hasSlot(buyer, slot) && !missing.contains(slot)) // Core 07.12b: a summon buff only a summoner has - no news.
					{
						missing.add(slot);
					}
					continue;
				}
				final AbnormalType type = s.getAbnormalType();
				if (!type.isNone() && taken.contains(type))
				{
					continue;
				}
				final Skill cover = coverOf(buyer, s, fresh);
				if (cover != null)
				{
					if (pass != 1)
					{
						has.add((cover.getId() == s.getId() ? s.getName() : slot.title() + ": " + cover.getName()) + " " + cover.getLevel());
					}
					if (!type.isNone())
					{
						taken.add(type);
					}
					continue;
				}
				if (!hasType(buyer, s))
				{
					if ((pass == 1) && ((room <= 0) || (s.isDance() && (danceRoom <= 0))))
					{
						continue; // An extra: only into a free slot.
					}
					room--;
					if (s.isDance())
					{
						danceRoom--;
					}
				}
				if (!type.isNone())
				{
					taken.add(type);
				}
				list.add(s);
			}
		}
		final List<Ask> asks = new ArrayList<>();
		if (choose)
		{
			for (Choice c : Choice.values())
			{
				if (c.consent && !consent)
				{
					continue;
				}
				final List<Skill> opts = new ArrayList<>();
				Skill usual = null;
				Skill cover = null;
				int known = 0;
				for (Option o : Option.values())
				{
					if ((o.choice != c) || !(pr.mage() ? o.mage : o.fighter))
					{
						continue;
					}
					final Skill s = bestOfIds(seller, o.ids, partyOk, buyer);
					if (s == null)
					{
						for (int id : o.ids)
						{
							if (seller.getKnownSkill(id) != null)
							{
								blocked.add(CATALOG.get(id).name());
								break;
							}
						}
						continue;
					}
					known++;
					final Skill k = coverOf(buyer, s, fresh);
					if (k != null)
					{
						cover = k;
						continue;
					}
					final Slot slot = slotOf(s.getId());
					if ((usual == null) && (slot != null) && pr.wants().contains(slot) && allowed(pr, slot, buyer))
					{
						usual = s;
						opts.add(0, s);
					}
					else
					{
						opts.add(s);
					}
				}
				if (!opts.isEmpty())
				{
					asks.add(new Ask(c, List.copyOf(opts), usual));
				}
				else if (cover != null)
				{
					has.add(cover.getName() + " " + cover.getLevel());
				}
				else if ((known == 0) && !c.consent && !dancer)
				{
					for (Slot slot : pr.wants())
					{
						if ((choiceOf(slot) == c) && !hasSlot(buyer, slot) && !missing.contains(slot))
						{
							missing.add(slot);
						}
					}
				}
			}
		}
		return new SetPlan(pr, list, missing, has, blocked, room0, asks);
	}

	/** Core 15.11c: the plan in a log line. */
	static String describe(SetPlan plan)
	{
		final List<String> missing = new ArrayList<>();
		for (Slot slot : plan.missing())
		{
			missing.add(slot.title());
		}
		final List<String> asks = new ArrayList<>();
		for (Ask a : plan.asks())
		{
			asks.add(a.choice() + ": " + names(a.options()) + (a.usual() == null ? "" : " (usual " + a.usual().getName() + ")"));
		}
		return "cast [" + names(plan.skills()) + "]; ask [" + String.join("; ", asks) + "]; has [" + String.join(", ", plan.has()) + "]; seller lacks [" + String.join(", ", missing) + "]; cannot now (ore / party) [" + String.join(", ", plan.blocked()) + "]; free slots " + plan.room();
	}

	/** Core 15.11c: the bots selling buffs that know a skill of one of these slots - their classes («Prophet», «Elder»), at most 3. */
	static List<String> whoHas(List<Slot> slots, Player exclude)
	{
		final Set<String> classes = new java.util.LinkedHashSet<>();
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player o = other.getPlayer();
			if ((o == null) || (o == exclude) || !other.isSpawned() || (o.getLevel() < MIN_LEVEL) || !sellsBuffs(o))
			{
				continue;
			}
			for (Slot slot : slots)
			{
				if (knowsSlot(o, slot))
				{
					classes.add(className(o));
					break;
				}
			}
			if (classes.size() >= 3)
			{
				break;
			}
		}
		return new ArrayList<>(classes);
	}

	/** Core 15.11c: «нет у меня: Haste, Wind Walk - есть у Prophet, Elder» (empty when nothing of his profession is missing). */
	static String missingWords(List<Slot> missing, Player seller, String partner)
	{
		if (missing.isEmpty())
		{
			return "";
		}
		final List<String> n = new ArrayList<>();
		for (Slot slot : missing)
		{
			if (n.size() >= 4)
			{
				n.add("...");
				break;
			}
			n.add(slot.title());
		}
		final StringBuilder sb = new StringBuilder("нет у меня: ").append(String.join(", ", n));
		if ((partner != null) && !partner.isEmpty())
		{
			sb.append(" - добавит ").append(partner).append(", он тоже написал");
		}
		else
		{
			final List<String> who = whoHas(missing, seller);
			if (!who.isEmpty())
			{
				sb.append(" - есть у ").append(String.join(", ", who));
			}
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- Core 15.11d: the buyer chooses

	/**
	 * Core 15.11d (user 15.11: "Greater Might and Greater Shield - as with Victory, Magnus and the prophecies - always ask what exactly to
	 * buff"): effects of one abnormal type that exclude each other. A player buyer chooses; a bot buyer and the party rebuff take the one of
	 * the profession (Core 15.11c). GREATER is part of the paid set (asked at once, silence = the usual one of his profession); SPIRIT
	 * replaces several buffs - asked at the end together with Berserker (silence = none).
	 */
	enum Choice
	{
		GREATER(false),
		SPIRIT(true);

		final boolean consent;

		Choice(boolean consent)
		{
			this.consent = consent;
		}
	}

	/**
	 * Core 15.11d: an option of a choice (or Berserker, asked with SPIRIT): its skills (the seller's strongest is offered), for whom it is
	 * offered, a hint, the words a player names it with - strict ones (they count in the request: «фулл баф + гс»; «щит» there is plain
	 * Shield) and loose ones (only in the answer to the question).
	 */
	enum Option
	{
		GREATER_MIGHT(Choice.GREATER, true, false, "+P.Atk", new String[] {"гм", "gm", "greater might", "грейтер майт", "war chant", "вар чант"}, new String[] {"might", "майт", "majt", "атак", "atk", "war", "вар"}, 1388, 1390),
		GREATER_SHIELD(Choice.GREATER, true, true, "+P.Def", new String[] {"гс", "gs", "greater shield", "грейтер шилд", "earth chant", "ерс чант", "ёрс чант"}, new String[] {"shield", "шилд", "shild", "щит", "shchit", "schit", "защ", "деф", "def", "earth", "ерс", "ёрс", "земл"}, 1389, 1391),
		VICTORY(Choice.SPIRIT, true, false, "заменит часть твоих бафов", new String[] {"victory", "виктори", "cov"}, new String[] {"виктор", "vic", "вик"}, 1363),
		VICTORIES(Choice.SPIRIT, true, false, "заменит часть твоих бафов", new String[] {"victories", "paagrio", "pa'agrio", "паагрио"}, new String[] {"паагр"}, 1414),
		PROPHECY_FIRE(Choice.SPIRIT, true, false, "заменит часть твоих бафов", new String[] {"prophecy of fire", "pof", "профа огня", "профу огня", "пророчество огня"}, new String[] {"fire", "фаер", "фаир", "огн"}, 1356),
		PROPHECY_WIND(Choice.SPIRIT, true, false, "заменит часть твоих бафов", new String[] {"prophecy of wind", "pow", "профа ветра", "профу ветра", "пророчество ветра"}, new String[] {"wind", "винд", "ветр"}, 1357),
		PROPHECY_WATER(Choice.SPIRIT, false, true, "заменит часть твоих бафов", new String[] {"prophecy of water", "powtr", "powater", "профа воды", "профу воды", "пророчество воды"}, new String[] {"water", "вод", "ватер", "вотер"}, 1355),
		MAGNUS(Choice.SPIRIT, false, true, "заменит часть твоих бафов", new String[] {"magnus", "магнус"}, new String[] {"magn", "магн"}, 1413),
		BERSERKER(null, true, true, "+атака и скорость, но режет P.Def/M.Def", new String[] {"берс", "bers", "berserk", "rage of", "рейдж"}, new String[] {"rage", "ярост"}, 1062, 1261);

		final Choice choice;
		final boolean fighter;
		final boolean mage;
		final String hint;
		final String[] strict;
		final String[] loose;
		final int[] ids;

		Option(Choice choice, boolean fighter, boolean mage, String hint, String[] strict, String[] loose, int... ids)
		{
			this.choice = choice;
			this.fighter = fighter;
			this.mage = mage;
			this.hint = hint;
			this.strict = strict;
			this.loose = loose;
			this.ids = ids;
		}

		/** The longest of its words the text names (at a word start), 0 = none. */
		int named(String low, boolean answer)
		{
			int best = 0;
			for (String[] words : answer ? new String[][] {strict, loose} : new String[][] {strict})
			{
				for (String w : words)
				{
					if ((w.length() > best) && Pattern.compile("(?<![\\p{L}\\d])" + Pattern.quote(w), Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE).matcher(low).find())
					{
						best = w.length();
					}
				}
			}
			return best;
		}
	}

	/** Core 15.11d: the option a skill belongs to, or null. */
	static Option optionOf(int skillId)
	{
		for (Option o : Option.values())
		{
			for (int id : o.ids)
			{
				if (id == skillId)
				{
					return o;
				}
			}
		}
		return null;
	}

	/** Core 15.11d: the choice a slot of the catalog belongs to, or null. */
	static Choice choiceOf(Slot slot)
	{
		return switch (slot)
		{
			case GREATER_MIGHT, GREATER_SHIELD -> Choice.GREATER;
			case VICTORY, PROPHECY_WIND, MAGNUS -> Choice.SPIRIT;
			default -> null;
		};
	}

	/**
	 * Core 15.11d: a choice to put to the buyer - the seller's options for his kind (fighter / mage; the one his profession takes first) and
	 * that usual one (null - his profession takes none of them).
	 */
	record Ask(Choice choice, List<Skill> options, Skill usual)
	{
	}

	/** Core 15.11d: a question to the buyer - the options by number, what «да» and silence mean, his answer (null = none yet). */
	static final class Question
	{
		final List<Skill> options;
		final List<Skill> onYes;
		final List<Skill> onSilence;
		final String text;
		final long at = System.currentTimeMillis();
		volatile List<Skill> answer;

		Question(List<Skill> options, List<Skill> onYes, List<Skill> onSilence, String text)
		{
			this.options = options;
			this.onYes = onYes;
			this.onSilence = onSilence;
			this.text = text;
		}
	}

	private static final Pattern DIGIT = Pattern.compile("(?<![\\p{L}\\d])([1-9])(?![\\p{L}\\d])");

	/**
	 * Core 15.11d: the buyer's answer - the options he named (numbers, names, slang), «да» = {@code onYes}, «нет» = none; null - the line is
	 * no answer. Of one choice only one option (the first named; two names of the same length - neither).
	 */
	static List<Skill> parseAnswer(String text, List<Skill> options, List<Skill> onYes)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final String low = text.toLowerCase(Locale.ROOT).trim();
		if (NO_WORD.matcher(low).find())
		{
			return List.of();
		}
		final List<Skill> picked = new ArrayList<>();
		final Matcher m = DIGIT.matcher(low);
		while (m.find())
		{
			final int i = Integer.parseInt(m.group(1)) - 1;
			if ((i < options.size()) && !picked.contains(options.get(i)))
			{
				picked.add(options.get(i));
			}
		}
		picked.addAll(named(low, options, true));
		if (picked.isEmpty())
		{
			return agrees(text) ? onYes : null;
		}
		return onePerChoice(picked);
	}

	/** Core 15.11d: the options a text names by words ({@code answer} - loose words too); of one choice - the longest name, a tie - none. */
	static List<Skill> named(String low, List<Skill> options, boolean answer)
	{
		final List<Skill> out = new ArrayList<>();
		final Map<Object, Skill> best = new LinkedHashMap<>();
		final Map<Object, Integer> bestLen = new java.util.HashMap<>();
		final Set<Object> tie = new HashSet<>();
		for (Skill s : options)
		{
			final Option o = optionOf(s.getId());
			final int len = o == null ? 0 : o.named(low, answer);
			if (len <= 0)
			{
				continue;
			}
			final Object key = o.choice != null ? o.choice : o;
			final Integer was = bestLen.get(key);
			if ((was == null) || (len > was))
			{
				best.put(key, s);
				bestLen.put(key, len);
				tie.remove(key);
			}
			else if (len == was)
			{
				tie.add(key);
			}
		}
		for (Map.Entry<Object, Skill> e : best.entrySet())
		{
			if (!tie.contains(e.getKey()))
			{
				out.add(e.getValue());
			}
		}
		return out;
	}

	/** Core 15.11d: of one choice only the first option. */
	private static List<Skill> onePerChoice(List<Skill> picked)
	{
		final List<Skill> out = new ArrayList<>();
		final Set<Choice> seen = EnumSet.noneOf(Choice.class);
		for (Skill s : picked)
		{
			final Option o = optionOf(s.getId());
			if ((o != null) && (o.choice != null) && !seen.add(o.choice))
			{
				continue;
			}
			if (!out.contains(s))
			{
				out.add(s);
			}
		}
		return out;
	}

	/** Core 15.11d: «Greater Might (+P.Atk) или Greater Shield (+P.Def)? 1 / 2 (для танка обычно Greater Shield)». */
	static Question greaterQuestion(Ask ask, Profile profile)
	{
		final List<Skill> opts = ask.options();
		final List<Skill> usual = ask.usual() == null ? List.of() : List.of(ask.usual());
		final String text;
		if (opts.size() == 1)
		{
			text = "могу ещё " + opts.get(0).getName() + " (" + optionOf(opts.get(0).getId()).hint + ") - кинуть? да / нет";
			return new Question(opts, opts, usual, text);
		}
		final List<String> parts = new ArrayList<>();
		for (int i = 0; i < opts.size(); i++)
		{
			parts.add((i + 1) + ") " + opts.get(i).getName() + " (" + optionOf(opts.get(i).getId()).hint + ")");
		}
		text = "что кинуть: " + String.join(" или ", parts) + "? напиши номер" + (ask.usual() == null ? "" : " (для " + profile.role() + " обычно " + ask.usual().getName() + ")");
		return new Question(opts, usual.isEmpty() ? List.of(opts.get(0)) : usual, usual, text);
	}

	/** Core 15.11d: «ещё могу: 1) Chant of Victory (...), 2) Magnus' Chant (...), 3) Berserker Spirit (...) - что кинуть? номера / нет». */
	static Question finalQuestion(List<Skill> opts, Skill usualSpirit)
	{
		final List<Skill> yes = new ArrayList<>();
		boolean spirit = false;
		for (Skill s : opts)
		{
			final Option o = optionOf(s.getId());
			if ((o != null) && (o.choice == Choice.SPIRIT))
			{
				if (!spirit && ((usualSpirit == null) || (s == usualSpirit)))
				{
					yes.add(usualSpirit == null ? s : usualSpirit);
					spirit = true;
				}
			}
			else
			{
				yes.add(s);
			}
		}
		if (opts.size() == 1)
		{
			return new Question(opts, opts, List.of(), consentQuestion(opts));
		}
		final List<String> parts = new ArrayList<>();
		int spirits = 0;
		for (int i = 0; i < opts.size(); i++)
		{
			final Option o = optionOf(opts.get(i).getId());
			parts.add((i + 1) + ") " + opts.get(i).getName() + (o == null ? "" : " (" + o.hint + ")"));
			if ((o != null) && (o.choice == Choice.SPIRIT))
			{
				spirits++;
			}
		}
		return new Question(opts, yes, List.of(), "ещё могу: " + String.join(", ", parts) + " - что кинуть? номера / нет" + (spirits > 1 ? " (из " + spirits + " пророчеств/чантов встанет только одно)" : ""));
	}

	/** Core 15.11d: the price list of a plan - the set plus one option of each choice of the set (Greater Might / Shield). */
	static List<Skill> priceSkills(SetPlan plan)
	{
		final List<Skill> list = new ArrayList<>(withoutConsent(plan.skills()));
		for (Ask a : plan.asks())
		{
			if (!a.choice().consent)
			{
				list.add(a.usual() != null ? a.usual() : a.options().get(0));
			}
		}
		return list;
	}

	/** Core 15.11d: «фулл баф воина (11 бафов на 2 ч; на выбор Greater Might / Greater Shield)». */
	static String setWords(SetPlan plan)
	{
		final String words = setWords(priceSkills(plan), plan.profile());
		final List<String> choices = new ArrayList<>();
		for (Ask a : plan.asks())
		{
			if (!a.choice().consent && (a.options().size() > 1))
			{
				choices.add(names(a.options()).replace(", ", " / "));
			}
		}
		return choices.isEmpty() ? words : words.substring(0, words.length() - 1) + "; на выбор " + String.join("; ", choices) + ")";
	}

	private static final Map<Integer, AbnormalType> ABNORMAL = new ConcurrentHashMap<>();

	/** The abnormal type of a catalog buff (Might and Chant of Battle share one: either covers the other). */
	static AbnormalType abnormalOf(int skillId)
	{
		return ABNORMAL.computeIfAbsent(skillId, id ->
		{
			final Skill s = SkillData.getInstance().getSkill(id, 1);
			return s == null ? AbnormalType.NONE : s.getAbnormalType();
		});
	}

	static boolean isMystic(Player p)
	{
		return p.getPlayerClass().isMage();
	}

	static boolean hasShield(Player p)
	{
		final Item left = p.getInventory().getPaperdollItem(Inventory.PAPERDOLL_LHAND);
		return (left != null) && (left.getItemType() == ArmorType.SHIELD);
	}

	/** Core 15.11: the skill needs the target in the caster's party (chants, Pa'agrio, songs, dances, PARTY_MEMBER buffs). */
	static boolean needsParty(Skill s)
	{
		final TargetType t = s.getTargetType();
		return (t == TargetType.PARTY) || (t == TargetType.PARTY_MEMBER) || (t == TargetType.PARTY_CLAN);
	}

	/** Core 15.11: the skill is cast with the caster as the target (it covers the party around him). */
	static boolean castOnSelf(Skill s)
	{
		return (s.getTargetType() == TargetType.PARTY) || (s.getTargetType() == TargetType.PARTY_CLAN);
	}

	/**
	 * Core 15.11: a buff with less than this left is bought / cast again - a quarter of its time, at most {@value #REFRESH_LEFT_S} s.
	 * The 2-minute songs and dances refresh at 30 s (with 600 s they were "running out" from the start).
	 */
	static int refreshLeft(Skill s)
	{
		return Math.max(15, Math.min(REFRESH_LEFT_S, s.getAbnormalTime() / 4));
	}

	/**
	 * Core 15.11 (15.11 night: Orar cast Clarity on himself 3 025 times, Seran War Chant 2 814 and Earth Chant 1 980 - they consume
	 * Spirit Ore, the bots had none, the core dropped every cast and the party buff loop tried again 3 s later): the caster has what
	 * the skill burns.
	 */
	static boolean hasReagents(Player caster, Skill s)
	{
		return (s.getItemConsumeId() <= 0) || (s.getItemConsumeCount() <= 0) || (caster.getInventory().getInventoryItemCount(s.getItemConsumeId(), -1) >= s.getItemConsumeCount());
	}

	/** Core 15.11 (user: "BD and SWS do not understand they are buffers too"): Swordsinger, Bladedancer, Sword Muse, Spectral Dancer. */
	static boolean isDancer(Player p)
	{
		return DANCERS.contains(p.getPlayerClass().getId());
	}

	private static final Set<Integer> DANCERS = Set.of(21, 34, 100, 107);

	/**
	 * Core 15.11: a real seller of buffs - a buffer class, a dancer, or anybody who knows 5+ plain buffs of the catalog. A mage with Might
	 * and Shield is not one (15.11: "Might, Shield за 3300" was all a Spellsinger had for a warrior).
	 */
	static boolean sellsBuffs(Player p)
	{
		if (AiGroup.isBuffer(p) || isDancer(p) || AiPetBuffs.sellsSummonBuffs(p))
		{
			return true; // Core 07.12b: a summoner with a buffer summon sells its buffs.
		}
		int n = 0;
		for (Buff b : CATALOG.values())
		{
			if (!b.songOrDance() && (p.getKnownSkill(b.id()) != null))
			{
				n++;
			}
		}
		return n >= 5;
	}

	/** Core 15.11: a bot takes the consent buffs (Berserker, prophecies...) unless it is a tank (they cut the defence). */
	static boolean botConsents(Player p)
	{
		return !"tank".equalsIgnoreCase(AiData.roleOfClass(p.getPlayerClass().getId()));
	}

	/**
	 * The slots of his profession (Core 15.11c) that the player lacks or that run out - one catalog buff each (no songs / dances, no
	 * consent buffs - they come in a deal). His own auras / Sprint do not count as a buff from someone.
	 */
	static List<Buff> wanted(Player p)
	{
		final Profile pr = profileOf(p);
		final List<Buff> list = new ArrayList<>();
		// The review of 28.12: a profession wants 22-26 buffs and a character holds 20 with the songs and dances - the buff over
		// the limit pushed the oldest out and the bot bought that one again, in a circle. It wants only what still fits.
		// The review of 29.12: that limit is for the new buffs only - one that is on the bot and runs out is renewed in its own place.
		final int room = AiBufferStock.room(Integer.MAX_VALUE, p.getStat().getMaxBuffCount(), p.getEffectList().getBuffCount() + p.getEffectList().getDanceCount());
		int fresh = 0;
		for (Slot slot : pr.wants())
		{
			final Buff b = slot.buff();
			if ((b == null) || b.songOrDance() || b.consent() || AiPetBuffs.isSummonBuff(b.id()) || !allowed(pr, slot, p))
			{
				continue; // Core 07.12b: a summon buff comes with a deal, it does not make the bot look for a seller.
			}
			if (!hasSlot(p, slot) && (wornSlot(p, slot) || (fresh++ < room)))
			{
				list.add(b);
			}
		}
		return list;
	}

	/** What the seller can cast on the buyer now (old callers: no consent buffs, no songs / dances). */
	static List<Skill> sellable(Player seller, Player buyer, boolean partyOk)
	{
		return sellable(seller, buyer, partyOk, false, false);
	}

	/**
	 * What the seller can cast on the buyer now - the whole set (Core 15.11, user: "they buy and sell the whole set at once"), Core 15.11c:
	 * by the buyer's profession, the strongest skill of every slot, see {@link #plan}.
	 * @param partyOk party-only buffs allowed (same party or a sale party will be made)
	 * @param consent the consent buffs (Berserker Spirit, prophecies...) allowed
	 * @param songs songs and dances allowed (asked for, or a party)
	 */
	static List<Skill> sellable(Player seller, Player buyer, boolean partyOk, boolean consent, boolean songs)
	{
		return plan(seller, buyer, partyOk, consent, songs, false, false).skills();
	}

	/** Core 15.11: the consent buffs of a list (asked before they are cast). */
	static List<Skill> consentOnes(List<Skill> skills)
	{
		final List<Skill> out = new ArrayList<>();
		for (Skill s : skills)
		{
			final Buff b = CATALOG.get(s.getId());
			if ((b != null) && b.consent())
			{
				out.add(s);
			}
		}
		return out;
	}

	/** Core 15.11: the skills without the consent ones. */
	static List<Skill> withoutConsent(List<Skill> skills)
	{
		final List<Skill> out = new ArrayList<>(skills);
		out.removeAll(consentOnes(skills));
		return out;
	}

	/** Core 15.11: the list needs a party (one of its skills does). */
	static boolean needsParty(List<Skill> skills)
	{
		for (Skill s : skills)
		{
			if (needsParty(s))
			{
				return true;
			}
		}
		return false;
	}

	/** Does the player know any catalog buff (a seller at all)? */
	static boolean isSeller(Player p)
	{
		for (Buff b : CATALOG.values())
		{
			if (p.getKnownSkill(b.id()) != null)
			{
				return true;
			}
		}
		return false;
	}

	static String names(List<Skill> skills)
	{
		final List<String> n = new ArrayList<>();
		for (Skill s : skills)
		{
			n.add(s.getName());
		}
		return String.join(", ", n);
	}

	static String buffNames(List<Buff> buffs, int max)
	{
		final List<String> n = new ArrayList<>();
		for (Buff b : buffs)
		{
			if (n.size() >= max)
			{
				n.add("...");
				break;
			}
			n.add(b.name());
		}
		return String.join(", ", n);
	}

	static int round50(double v)
	{
		return (int) Math.max(0, Math.round(v / 50.0) * 50);
	}

	/** The price of the set from a seller of this level and greed (adena): the full set with its discount plus the Spirit Ore it burns. */
	static int listPrice(List<Skill> skills, int sellerLevel, double greed)
	{
		final int[] prios = new int[skills.size()];
		final boolean[] short2min = new boolean[skills.size()];
		int ore = 0;
		for (int i = 0; i < prios.length; i++)
		{
			final Skill s = skills.get(i);
			final Buff b = CATALOG.get(s.getId());
			prios[i] = b == null ? 1 : b.prio();
			short2min[i] = (b != null) && b.songOrDance();
			if (s.getItemConsumeId() == AiBrain.SPIRIT_ORE)
			{
				ore += s.getItemConsumeCount();
			}
		}
		// Core 05.12 (user quiz 05.12: no discounts): the ore of the set at its price (Core 15.11b - 1 adena for the bots).
		return setPrice(prios, short2min, sellerLevel, greed) + (ore * AiSupply.price(AiBrain.SPIRIT_ORE));
	}

	/** The list price on plain facts (the harness tests it): base by priority, x(1 + level/20), x greed 0.7..1.5. */
	static int priceOf(int[] prios, int sellerLevel, double greed)
	{
		double sum = 0;
		for (int prio : prios)
		{
			sum += BASE_PRICE[Math.max(1, Math.min(3, prio))];
		}
		return Math.max(MIN_PRICE, round50(sum * (1 + (sellerLevel / 20.0)) * (0.7 + (greed * 0.8))));
	}

	/** Core 15.11: a whole set - the parts at {@link #SET_DISCOUNT}, songs / dances at {@link #SONG_PRICE} of a buff. */
	static int setPrice(int[] prios, boolean[] songs, int sellerLevel, double greed)
	{
		double sum = 0;
		for (int i = 0; i < prios.length; i++)
		{
			sum += BASE_PRICE[Math.max(1, Math.min(3, prios[i]))] * (songs[i] ? SONG_PRICE : 1.0);
		}
		return Math.max(MIN_PRICE, round50(sum * (1 + (sellerLevel / 20.0)) * (0.7 + (greed * 0.8)) * SET_DISCOUNT));
	}

	/** The fair price of wanted buffs for a buyer of this level (what a typical seller asks for the set). */
	static int fairPrice(List<Buff> buffs, int level)
	{
		double sum = 0;
		for (Buff b : buffs)
		{
			sum += BASE_PRICE[b.prio()] * (b.songOrDance() ? SONG_PRICE : 1.0);
		}
		return Math.max(MIN_PRICE, round50(sum * (1 + (Math.max(level, 30) / 20.0)) * SET_DISCOUNT * 1.1));
	}

	/** Adena the bot keeps for potions, shots and teleports. */
	static int reserve(int level)
	{
		return level * 400;
	}

	/**
	 * Core 08.11: adena the trip planner leaves in the bag (not saved to the warehouse) so the bot can pay for buffs on the spot:
	 * {@link #budget} of it is ~ the price of a full set from a seller of this level (08.11: median bag adena at 50+ was 17 000
	 * under a reserve of 20 000+ - no buff was ever affordable; 168 bot deals in 17 hours for 50 bots).
	 */
	static int walletFor(int level)
	{
		return level < MIN_LEVEL ? 0 : level * 10_000; // Core 15.11d: buffs cost 10 times more - so does the money for them (was level x 1000).
	}

	/** What the bot may spend on buffs now (Core 15.11: 40% - a full set, not one buff). */
	static int budget(Player p)
	{
		return Math.max(0, (int) ((p.getAdena() - owedBy(p.getName()) - reserve(p.getLevel())) * 0.4)); // Core 16.11e: owed money aside.
	}

	static double greedOf(AiBot bot)
	{
		final AiPersona.Traits t = bot.getPersona().traits();
		return t == null ? 0.5 : t.greed();
	}

	static double socialOf(AiBot bot)
	{
		final AiPersona.Traits t = bot.getPersona().traits();
		return t == null ? 0.5 : t.sociability();
	}

	// ---------------------------------------------------------------- haggling (pure: tested by the harness)

	/** The talk of a haggle: lines {"B"|"S", text} and the price agreed (-1 = no deal). */
	record Haggle(List<String[]> lines, int price)
	{
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}

	/**
	 * A bot-bot haggle. The seller starts at the list price and never goes under his floor; the buyer starts low and never goes over
	 * his limit (free adena, how much he values the buffs). At most 3 rounds of counter offers.
	 * @param ask0 the seller's list price (after friend / party discounts)
	 * @param sGreed seller's greed 0..1
	 * @param bGreed buyer's greed 0..1
	 * @param budget the buyer's free adena for buffs
	 * @param free the seller gives them free (friend, party)
	 */
	/**
	 * ADR-1011 (owner quiz 01.01.2027: "to strangers they may give way in the haggling more than now"): the seller's lowest price is this
	 * share of its asking one plus {@link #FLOOR_GREED} x its greed - 35-65 % (was 55-90 %).
	 */
	static final double FLOOR_BASE = 0.35;
	static final double FLOOR_GREED = 0.30;

	static Haggle haggle(String list, int ask0, double sGreed, double bGreed, int budget, boolean free)
	{
		return haggle(new String[]
		{
			"бафнешь? нужно " + list,
			"продашь бафы? " + list,
			"кинь бафов: " + list + ", сколько?",
			"почём " + list + "?"
		}, new String[]
		{
			"%d адены за всё",
			"за всё %d",
			"давай %d и бафну",
			"%d, дешевле не найдёшь"
		}, ask0, sGreed, bGreed, budget, free);
	}

	/** AiGroup: a member asks to be paid for one more hour in the party (S = the member, B = the one who pays). */
	static Haggle haggleStay(int ask0, double sGreed, double bGreed, int budget)
	{
		return haggle(new String[]
		{
			"останешься ещё на час?",
			"побудь с нами ещё",
			"не уходи, качаемся дальше?"
		}, new String[]
		{
			"останусь за %d",
			"%d адены - и ещё час с вами",
			"за %d останусь"
		}, ask0, sGreed, bGreed, budget, false);
	}

	private static Haggle haggle(String[] openB, String[] askS, int ask0, double sGreed, double bGreed, int budget, boolean free)
	{
		final List<String[]> lines = new ArrayList<>();
		lines.add(new String[]
		{
			"B",
			pick(openB)
		});
		if (free || (ask0 <= 0))
		{
			lines.add(new String[]
			{
				"S",
				pick("для тебя бесплатно, стой", "да без проблем, бесплатно", "давай так, бесплатно")
			});
			return new Haggle(lines, 0);
		}
		int ask = Math.max(100, ask0);
		final int floor = Math.max(100, round50(ask0 * (FLOOR_BASE + (sGreed * FLOOR_GREED))));
		final int max = Math.min(budget, round50(ask0 * (0.75 + ((1 - bGreed) * 0.6))));
		lines.add(new String[]
		{
			"S",
			String.format(Locale.ROOT, pick(askS), ask)
		});
		if (max < 100)
		{
			lines.add(new String[]
			{
				"B",
				pick("не, у меня столько нет", "денег нет, сорян", "дорого, обойдусь")
			});
			return new Haggle(lines, -1);
		}
		if ((ask <= max) && (bGreed < 0.35))
		{
			lines.add(new String[]
			{
				"B",
				pick("ок, " + ask, "лады, " + ask, "договорились")
			});
			return new Haggle(lines, ask);
		}
		int offer = Math.min(max, Math.max(100, round50(ask0 * (0.45 + ((1 - bGreed) * 0.35)))));
		for (int round = 1; round <= 3; round++)
		{
			lines.add(new String[]
			{
				"B",
				round == 1 ? pick(offer + " дам", "дорого, " + offer + "?", "может " + offer + "?") : pick("ну " + offer, offer + "?", "давай " + offer)
			});
			if (offer >= ask)
			{
				lines.add(new String[]
				{
					"S",
					pick("ок", "идёт", "по рукам")
				});
				return new Haggle(lines, offer);
			}
			if ((offer >= floor) && ((round >= 2) || (offer >= (ask * 0.88))))
			{
				lines.add(new String[]
				{
					"S",
					pick("ладно, давай " + offer, "ок, " + offer, "идёт, " + offer)
				});
				return new Haggle(lines, offer);
			}
			final int next = Math.max(floor, round50(ask - ((ask - offer) * (0.3 + ((1 - sGreed) * 0.3)))));
			if (round == 3)
			{
				lines.add(new String[]
				{
					"S",
					pick("последняя цена " + next, next + ", меньше никак", "минимум " + next)
				});
				if (next <= max)
				{
					lines.add(new String[]
					{
						"B",
						pick("ладно, " + next, "эх, давай " + next)
					});
					return new Haggle(lines, next);
				}
				lines.add(new String[]
				{
					"B",
					pick("не, дорого, обойдусь", "не, спасибо", "тогда не надо")
				});
				return new Haggle(lines, -1);
			}
			ask = next;
			lines.add(new String[]
			{
				"S",
				pick("ну " + ask + ", меньше никак", ask + " и по рукам", "давай " + ask)
			});
			if ((ask <= max) && ((round >= 2) || ((ask - offer) <= (ask * 0.15))))
			{
				lines.add(new String[]
				{
					"B",
					pick("ок, " + ask, "лады", "договорились, " + ask)
				});
				return new Haggle(lines, ask);
			}
			final int raised = Math.min(max, round50(offer + ((ask - offer) * (0.35 + ((1 - bGreed) * 0.3)))));
			if ((raised <= offer) && (ask > max))
			{
				// The buyer is at his limit: one last word each, no circles.
				lines.add(new String[]
				{
					"B",
					pick("больше " + offer + " не могу", offer + " - это всё, что есть")
				});
				if (offer >= floor)
				{
					lines.add(new String[]
					{
						"S",
						pick("ладно, давай " + offer, "эх, ок, " + offer)
					});
					return new Haggle(lines, offer);
				}
				lines.add(new String[]
				{
					"S",
					pick("тогда нет", "не, за столько не буду", "мало")
				});
				return new Haggle(lines, -1);
			}
			offer = raised;
		}
		return new Haggle(lines, -1);
	}

	// ---------------------------------------------------------------- per bot

	private final AiBot _bot;
	private volatile Deal _deal;
	private volatile PlayerDeal _playerDeal;
	private final Map<String, Long> _pairCooldown = new ConcurrentHashMap<>();
	private final Map<String, Talk> _talks = new ConcurrentHashMap<>();
	private long _nextShop = System.currentTimeMillis() + Rnd.get(60_000, 180_000);
	private long _nextAdvert = System.currentTimeMillis() + Rnd.get(600_000, 1_800_000);
	private long _nextAsk;
	private int _bought;
	private int _sold;
	private int _earned;
	private int _spent;
	private String _last = "";

	AiBuffs(AiBot bot)
	{
		_bot = bot;
	}

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String text)
	{
		AiDebugLog.log(_bot.getName(), "BUFFS", text);
	}

	// ---------------------------------------------------------------- effect watch (debug only)

	/** Core 02.12 (quiz 02.12): buffs lost in one check at least this many at once (count) - a monster's Cancel. */
	static final int STRIP_MIN = 2;
	/** Seconds: a buff that had less left than this (minus the time since the last check) may have run out by itself. */
	static final int STRIP_MIN_LEFT_S = 30;
	/** Game units: who around the bot casts something when its buffs are stripped. */
	static final int STRIP_NEAR_RANGE = 900;
	/** Count: the nearest casters written in the line. */
	static final int STRIP_NEAR_MAX = 3;
	/** Count: names of stripped buffs written in the line, the rest is "+K more". */
	private static final int STRIP_NAMES_MAX = 12;

	/**
	 * Core 02.12 (quiz 02.12): one effect of the bot in a snapshot.
	 * @param abnormal the abnormal type name, "" for none
	 * @param from the effector's name, "" when unknown
	 */
	record Fx(int id, String name, int level, int secondsLeft, boolean toggle, boolean negative, String abnormal, String from, boolean fromMonster)
	{
	}

	private Map<Integer, Fx> _fx = Map.of();
	private long _fxAt;

	/**
	 * Core 02.12 (quiz 02.12): good effects of the last snapshot that are gone now and did not run out by themselves (a toggle, or more than
	 * {@link #STRIP_MIN_LEFT_S} seconds were left after the elapsed time) and were not replaced by a good effect of the same abnormal slot with
	 * another id (a stronger buff of the same slot is not a Cancel). The order is the one of {@code before}.
	 */
	static List<Fx> stripped(Map<Integer, Fx> before, Map<Integer, Fx> now, int elapsedS)
	{
		final List<Fx> result = new ArrayList<>();
		for (Fx f : before.values())
		{
			if (f.negative() || now.containsKey(f.id()))
			{
				continue;
			}
			if (!f.toggle() && ((f.secondsLeft() - elapsedS) <= STRIP_MIN_LEFT_S))
			{
				continue; // Ran out by itself.
			}
			boolean replaced = false;
			if (!f.abnormal().isEmpty())
			{
				for (Fx n : now.values())
				{
					if (!n.negative() && (n.id() != f.id()) && f.abnormal().equals(n.abnormal()))
					{
						replaced = true;
						break;
					}
				}
			}
			if (!replaced)
			{
				result.add(f);
			}
		}
		return result;
	}

	/** Core 02.12 (quiz 02.12): bad effects from monsters in the new snapshot that were not in the last one (by skill id). */
	static List<Fx> newMobDebuffs(Map<Integer, Fx> before, Map<Integer, Fx> now)
	{
		final List<Fx> result = new ArrayList<>();
		for (Fx f : now.values())
		{
			if (f.negative() && f.fromMonster() && !before.containsKey(f.id()))
			{
				result.add(f);
			}
		}
		return result;
	}

	/**
	 * Core 02.12 (quiz 02.12): called from the bot tick every ~3 s, only with the bot's debug on. Writes an EFFECT line when
	 * {@link #STRIP_MIN} or more buffs are gone at once (a monster's Cancel, with the nearest casters) and a line for every new debuff from a
	 * monster.
	 * <p>
	 * A debuff is told by {@code Skill#hasNegativeEffect()}, not {@code isDebuff()}: the latter is an XML flag and is often not set on NPC skills.
	 * Snapshots are compared by skill id, not by the number of effects: auto-use gives self-buffs back within 3 s, so the count may stay the same.
	 */
	void watchEffects(Player me)
	{
		if (!dbg())
		{
			_fxAt = 0; // Debug off: no snapshot - when it is on again, the first one only starts the count (no false STRIPPED).
			return;
		}
		try
		{
			if (me.isDead())
			{
				_fx = Map.of(); // Death removes everything - not a Cancel; after a res the snapshot starts anew.
				_fxAt = 0;
				return;
			}
			final Map<Integer, Fx> now = new LinkedHashMap<>();
			for (BuffInfo info : me.getEffectList().getEffects())
			{
				final Skill s = info.getSkill();
				if ((s == null) || s.isPassive())
				{
					continue;
				}
				final AbnormalType type = s.getAbnormalType();
				final Creature from = info.getEffector();
				now.put(s.getId(), new Fx(s.getId(), s.getName(), s.getLevel(), info.getTime(), s.isToggle(), s.hasNegativeEffect(), (type == null) || type.isNone() ? "" : type.toString(), from == null ? "" : from.getName(), (from != null) && from.isMonster()));
			}
			if (_fxAt > 0)
			{
				final int elapsedS = (int) ((System.currentTimeMillis() - _fxAt) / 1000);
				final List<Fx> lost = stripped(_fx, now, elapsedS);
				if (lost.size() >= STRIP_MIN)
				{
					int left = 0;
					for (Fx f : now.values())
					{
						if (!f.negative())
						{
							left++;
						}
					}
					final StringBuilder sb = new StringBuilder();
					sb.append("STRIPPED ").append(lost.size()).append(" buff(s) at once");
					sb.append(left == 0 ? " - ALL, nothing left" : ", " + left + " left").append(": ");
					for (int i = 0; (i < lost.size()) && (i < STRIP_NAMES_MAX); i++)
					{
						sb.append(i > 0 ? ", " : "").append(lost.get(i).name());
					}
					if (lost.size() > STRIP_NAMES_MAX)
					{
						sb.append(" +").append(lost.size() - STRIP_NAMES_MAX).append(" more");
					}
					sb.append(" | near: ");
					final List<Creature> near = new ArrayList<>(World.getVisibleObjectsInRange(me, Creature.class, STRIP_NEAR_RANGE, c -> (c != me) && !c.isDead() && (c.getLastSkillCast() != null)));
					if (near.isEmpty())
					{
						sb.append("nobody casting");
					}
					else
					{
						near.sort((a, b) -> Double.compare(me.calculateDistance2D(a), me.calculateDistance2D(b)));
						for (int i = 0; (i < near.size()) && (i < STRIP_NEAR_MAX); i++)
						{
							final Creature c = near.get(i);
							final Skill cast = c.getLastSkillCast();
							sb.append(i > 0 ? "; " : "").append(c.getName()).append(" Lv").append(c.getLevel()).append(" (").append(c.isMonster() ? "monster" : c.isPlayer() ? "player" : "npc").append(") last ").append(cast == null ? "?" : cast.getName() + "(" + cast.getId() + ")");
						}
					}
					AiDebugLog.log(_bot.getName(), "EFFECT", sb.toString());
				}
				for (Fx f : newMobDebuffs(_fx, now))
				{
					AiDebugLog.log(_bot.getName(), "EFFECT", "DEBUFF " + f.name() + "(" + f.id() + ") Lv" + f.level() + " from " + f.from() + " for " + f.secondsLeft() + " s");
				}
			}
			_fx = now;
			_fxAt = System.currentTimeMillis();
		}
		catch (Exception e)
		{
			_fx = Map.of(); // The watch never breaks the bot tick.
			_fxAt = 0;
		}
	}

	/** The bot can take part in a bot-bot deal now (seller or buyer). */
	private boolean free(Player p)
	{
		return (p != null) && !_bot.getGroup().isManaged() && freeToSell(p);
	}

	/** ADR-0086: free to buy the buffs of a live player now - no deal with another player, free as in a bot-bot deal, no managed group. */
	boolean freeToBuy(Player p)
	{
		return (_playerDeal == null) && free(p);
	}

	/** Core 15.11: free to sell - in a hunting party too (the buyer comes to its spot): no fight, no trip or step, no other deal. */
	private boolean freeToSell(Player p)
	{
		return (p != null) && !p.isDead() && !p.isTeleporting() && !_bot.isEscaping() && (_deal == null) && (_playerDeal == null) && !_bot.getCombat().isFighting() && !_bot.getCombat().isFleeing() && !_bot.isUnderAttack() && !_bot.getGoals().hasStep() && (_bot.getGoals().getMode() == AiGoals.Mode.HUNT) && !_bot.getGoals().isOnTrip() && !p.isProcessingTransaction() && !AiSocial.isSelling(p) && !p.isInOlympiadMode() && !_bot.getMeet().active();
	}

	/** ADR-0114: free for one quick buff aside - as {@link #freeToSell}, a member of a party of bots too (it assists its leader). */
	private boolean freeAside(Player p)
	{
		return (p != null) && (freeToSell(p) || (_bot.getGroup().isManaged() && !p.isDead() && !p.isTeleporting() && !_bot.isEscaping() && (_deal == null) && (_playerDeal == null) && !_bot.getCombat().isFighting() && !_bot.getCombat().isFleeing() && !_bot.isUnderAttack() && !_bot.getGoals().hasStep() && (_bot.getGoals().getMode() == AiGoals.Mode.ASSIST) && !_bot.getGoals().isOnTrip() && !p.isProcessingTransaction() && !AiSocial.isSelling(p) && !p.isInOlympiadMode() && !_bot.getMeet().active()));
	}

	/**
	 * ADR-0114 (user 25.12: "a Shillien Elder runs by - ask her for Empower and go on with the Elven Elder, a mage or alone"): a nuker without
	 * Empower whose party has nobody to cast it buys this one buff from the nearest bot that has it; clanmates and friends give it free.
	 */
	private void shopEmpower(Player p)
	{
		if ((AiPartyMix.unit(p).kind() != AiPartyMix.Kind.NUKER) || hasSlot(p, Slot.EMPOWER) || !freeAside(p))
		{
			return;
		}
		if (p.isInParty())
		{
			for (Player m : p.getParty().getMembers())
			{
				if ((m != p) && knowsSlot(m, Slot.EMPOWER))
				{
					return; // The party has it (AiCombat.partyBuff).
				}
			}
		}
		final long now = System.currentTimeMillis();
		AiBot best = null;
		Skill skill = null;
		double bestD = NEAR_SELLER;
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player s = other == _bot ? null : other.getPlayer();
			final Long cd = _pairCooldown.get(other.getName());
			if ((s == null) || !other.isSpawned() || AiCompanion.serving(other) || ((cd != null) && (cd > now)) || (p.calculateDistance3D(s) > bestD) || (other.getBuffs().sellLeftMs() < 90_000) || (s.getCurrentMp() < (s.getMaxMp() * 0.3)) || !other.getBuffs().freeAside(s))
			{
				continue;
			}
			final Skill k = bestOf(s, Slot.EMPOWER, false, p);
			if ((k != null) && !needsParty(k))
			{
				best = other;
				skill = k;
				bestD = p.calculateDistance3D(s);
			}
		}
		if (best == null)
		{
			return;
		}
		final Player s = best.getPlayer();
		final int affinity = best.getPersona().affinity(_bot.getName());
		final boolean free = (affinity >= 60) || AiClanLife.freeBuffs(s, p);
		final int budget = budget(p);
		int ask = listPrice(List.of(skill), s.getLevel(), greedOf(best));
		ask = affinity >= 30 ? round50(ask * 0.7) : ask;
		if (!free && ((ask * FLOOR_BASE) > budget))
		{
			return;
		}
		final Deal deal;
		synchronized (AiBuffs.class)
		{
			if (!best.getBuffs().freeAside(s) || !freeAside(p))
			{
				return;
			}
			deal = new Deal(best, _bot, List.of(skill), haggle(names(List.of(skill)), ask, greedOf(best), greedOf(_bot), budget, free), best.getGoals().getMode() == AiGoals.Mode.HUNT, true);
			_deal = deal;
			best.getBuffs()._deal = deal;
			best.getBuffs().sellStart();
			DEALS.put(_bot.getName(), deal);
		}
		best.setHunting(false);
		best.halt();
		_bot.setHunting(false);
		_bot.halt();
		if (dbg())
		{
			dbg("deal start (Empower): " + deal.describe() + ", ask " + ask + ", budget " + budget + ", d=" + (int) bestD);
		}
	}

	/**
	 * Core 15.11f (user 15.11 evening: "buffers should give live players priority and come to them themselves, always"): free to sell to a
	 * live player - in a hunting party / ASSIST, on a town trip, in a deal with a bot (dropped for him), in a fight with a mob (the road
	 * starts after it), without the 5% limit; not dead, not in a raid / siege / event / PvP ({@link AiCombat#isGroupBusy}), the olympiad,
	 * a deal or a request of another live player.
	 */
	boolean freeForPlayer(Player p, String buyer)
	{
		if ((p == null) || p.isDead() || p.isInOlympiadMode() || _bot.getCombat().isGroupBusy() || AiSocial.isSelling(p))
		{
			return false;
		}
		final PlayerDeal pd = _playerDeal;
		if ((pd != null) && !pd.player.equalsIgnoreCase(buyer))
		{
			return false;
		}
		final String asker = _bot.getGoals().stepPlayer();
		if ((asker == null) || asker.equalsIgnoreCase(buyer) || asker.equalsIgnoreCase(_bot.getName()))
		{
			return true;
		}
		final Player other = _bot.findPlayer(asker);
		return (other == null) || AiBotManager.getInstance().isBot(other); // A request of another bot gives way to a live player.
	}

	boolean isDealing()
	{
		return (_deal != null) || (_playerDeal != null) || (_npcVisit != null);
	}

	/** ADR-1004: the bot's visit to the NPC buffer of the server (AiBufferBody), or {@code null}. */
	private volatile AiBufferBody.Visit _npcVisit;

	// ---------------------------------------------------------------- bot-bot deal

	enum State
	{
		TALK,
		APPROACH,
		WALK,
		PAY,
		CAST,
		DONE,
		FAILED
	}

	/** A bot-bot sale; the buyer's pump drives it, the seller only holds still. */
	static final class Deal
	{
		final AiBot seller;
		final AiBot buyer;
		final List<Skill> skills;
		final List<String[]> lines;
		final int price;
		final long created = System.currentTimeMillis();
		final boolean sellerHunted;
		final boolean buyerHunted;
		State state = State.TALK;
		long stateAt = System.currentTimeMillis();
		long nextLine = System.currentTimeMillis();
		int line;
		/** ADR-0123: the buyer came up to the seller - the rest of the talk. */
		boolean near;
		int paid;
		int cast;
		int failed;
		int tries;
		long castAt;
		boolean tempParty;
		String why = "";
		/** Core 15.11e: buffs for the buyer's pet, cast after his own. */
		final List<Skill> petSkills = new ArrayList<>();
		int petCast;
		/** Core 15.11e: the buyer heard the seller's advert and walks up to {@link #AD_REACH} to him. */
		boolean ad;

		Deal(AiBot seller, AiBot buyer, List<Skill> skills, Haggle haggle, boolean sellerHunted, boolean buyerHunted)
		{
			this.seller = seller;
			this.buyer = buyer;
			this.skills = skills;
			lines = haggle.lines();
			price = haggle.price();
			this.sellerHunted = sellerHunted;
			this.buyerHunted = buyerHunted;
		}

		String describe()
		{
			return buyer.getName() + " <- " + seller.getName() + ": " + names(skills) + (petSkills.isEmpty() ? "" : " + пету " + names(petSkills)) + (price >= 0 ? " за " + price : " (торг)") + ", " + state + (why.isEmpty() ? "" : " (" + why + ")");
		}
	}

	private static final Map<String, Deal> DEALS = new ConcurrentHashMap<>();

	/** Every few minutes: missing buffs -> a seller bot near, or (a real player online) an ask in the trade chat. */
	void slowTick(Player p)
	{
		final long now = System.currentTimeMillis();
		if (p == null)
		{
			return;
		}
		advertise(p, now);
		if (now < _nextShop)
		{
			return;
		}
		_nextShop = now + SHOP_GAP_MS + Rnd.get(0, 30_000);
		if ((p.getLevel() < MIN_LEVEL) || _bot.getGoals().isOnTrip())
		{
			return;
		}
		if (free(p))
		{
			shop(p, now, false);
		}
		if (_deal == null)
		{
			shopEmpower(p);
		}
	}

	/**
	 * Core 01.12b (user quiz 01.12, round 3: the profession set before a Seven Signs dungeon outing): buys now what a bot near adds - the
	 * outing's buy: any missing value, one skill is enough, songs / dances of a Swordsinger / Bladedancer, no ask in the trade chat. The
	 * market of {@link #slowTick} is not changed.
	 * @return {@code true} while a bot-bot deal of this bot runs (started now or before)
	 */
	boolean shopNow(Player p)
	{
		if (_deal != null)
		{
			return true;
		}
		if ((p == null) || (p.getLevel() < MIN_LEVEL) || !free(p))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		_nextShop = now + SHOP_GAP_MS + Rnd.get(0, 30_000);
		shop(p, now, true);
		return (_deal != null) || (_npcVisit != null); // ADR-1004: a walk to the NPC buffer is shopping too - the outing waits for it.
	}

	/**
	 * Core 04.12 (user quiz 04.12: "the own buffers buff, the missing ones are bought from the buffers"): before coming back to a fight over
	 * a place - the outing's buy ({@link #shopNow}), a member of a managed party too (its party buffer comes first: {@code shop} skips a
	 * party with one).
	 * @return {@code true} while a bot-bot deal of this bot runs
	 */
	boolean shopForFight(Player p)
	{
		if (_deal != null)
		{
			return true;
		}
		if ((p == null) || (p.getLevel() < MIN_LEVEL) || !freeToSell(p))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		_nextShop = now + SHOP_GAP_MS + Rnd.get(0, 30_000);
		shop(p, now, true);
		return _deal != null;
	}

	/** Core 01.12b: deals this bot finished as the buyer (bots and players) - AiSignsDungeon: did it buy anything before the outing. */
	int boughtCount()
	{
		return _bought;
	}

	/** The review of 29.12: buffs taken from the NPC buffer are a purchase too (AiSignsDungeon: "anything bought - to the guide"). */
	void boughtAtNpc()
	{
		_bought++;
	}

	/** The seller bot near that adds most of what this bot lacks, the haggle, the deal; {@code outing} - see {@link #shopNow}. */
	private void shop(Player p, long now, boolean outing)
	{
		final Party0 party = Party0.of(p);
		if (party.hasBuffer && _bot.getGroup().isManaged())
		{
			return; // The party buffer buffs us (AiCombat.partyBuff).
		}
		if (_npcVisit == null)
		{
			_npcVisit = AiBufferBody.visitFor(_bot, p); // ADR-1004 (owner 28.12): the NPC buffer of the town first - as far as its money and greed go, a seller for the rest.
		}
		if (_npcVisit != null)
		{
			return;
		}
		final List<Buff> wanted = wanted(p);
		int value = 0;
		for (Buff b : wanted)
		{
			value += b.prio();
		}
		final org.l2jmobius.gameserver.entity.actor.Summon myPet = petOf(p);
		if (myPet != null)
		{
			value += 2 * petSlots(myPet).stream().filter(sl -> !hasPetSlot(myPet, sl)).count(); // Core 15.11e: the pet's buffs count too.
		}
		if (!outing && (value < 4))
		{
			return; // One minor buff missing - not worth a walk.
		}
		final int budget = budget(p);
		AiBot best = null;
		List<Skill> bestSkills = null;
		double bestScore = 0;
		boolean bestByAd = false;
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			if (other == _bot)
			{
				continue;
			}
			final Player s = other.getPlayer();
			if ((s == null) || !other.isSpawned() || (s.getLevel() < 10) || AiCompanion.serving(other))
			{
				continue; // Companion (09.12, owner quiz): on service she sells no buffs to bots.
			}
			final Long cd = _pairCooldown.get(other.getName());
			if ((cd != null) && (cd > now))
			{
				continue;
			}
			final double d = p.calculateDistance3D(s);
			final boolean town = p.isInsideZone(ZoneId.PEACE) && s.isInsideZone(ZoneId.PEACE) && (d <= TOWN_SELLER);
			// Core 15.11e: an advert heard (the class and the level tell what he has) brings a buyer from up to AD_REACH.
			final Ad ad = ADS.get(other.getName());
			final boolean heard = (ad != null) && ((now - ad.time()) < AD_FRESH_MS) && (d <= AD_REACH) && (classGives(ad, wanted) >= 2);
			if ((d > NEAR_SELLER) && !town && !heard)
			{
				continue;
			}
			if (!other.getBuffs().free(s) || (other.getBuffs().sellLeftMs() < 90_000))
			{
				continue; // Core 15.11: a seller spends at most 5% of its time selling.
			}
			// Core 15.11: a sale party - both alone, the same party, or the seller leads a party with room (the buyer joins it a minute).
			final boolean partyOk = (!p.isInParty() && !s.isInParty()) || (p.isInParty() && (p.getParty() == s.getParty())) || (!p.isInParty() && s.isInParty() && s.getParty().isLeader(s) && (s.getParty().getMemberCount() < 9));
			final List<Skill> skills = plan(s, p, partyOk, botConsents(p), outing, true, false).skills(); // The whole set at once (user 15.11), renewed (15.11c); Core 01.12b: songs / dances before an outing.
			if (skills.size() < (outing ? 1 : 2))
			{
				continue;
			}
			int mp = 0;
			int score = 0;
			for (Skill k : skills)
			{
				mp += k.getMpConsume() + k.getMpInitialConsume();
				final Buff b = CATALOG.get(k.getId());
				score += b == null ? 1 : b.prio();
			}
			if (s.getCurrentMp() < (mp * 0.6))
			{
				continue;
			}
			final double sc = score - (d / (heard ? 4000.0 : 1500.0));
			if (sc > bestScore)
			{
				best = other;
				bestSkills = skills;
				bestScore = sc;
				bestByAd = (d > NEAR_SELLER) && !town;
			}
		}
		if (best == null)
		{
			if (!outing)
			{
				askPlayers(p, wanted, budget, now);
			}
			return;
		}
		final Player s = best.getPlayer();
		final boolean sameParty = p.isInParty() && (p.getParty() == s.getParty());
		final int affinity = best.getPersona().affinity(_bot.getName());
		final boolean freeBuffs = sameParty || (affinity >= 60) || AiClanLife.freeBuffs(s, p); // Core 18.11c: clanmates buff for free.
		final List<Skill> petSkills = petSet(s, myPet, true); // Core 15.11e: the pet too - half the list price of its buffs on top.
		int ask = listPrice(bestSkills, s.getLevel(), greedOf(best)) + (petSkills.isEmpty() ? 0 : round50(listPrice(petSkills, s.getLevel(), greedOf(best)) * 0.5));
		if (affinity >= 30)
		{
			ask = round50(ask * 0.7);
		}
		// Trim the list to what the buyer can pay at all (best buffs first).
		while (!freeBuffs && (bestSkills.size() > 1) && ((ask * 0.55) > budget))
		{
			bestSkills = new ArrayList<>(bestSkills.subList(0, bestSkills.size() - 1));
			ask = listPrice(bestSkills, s.getLevel(), greedOf(best));
		}
		if (!freeBuffs && ((ask * 0.55) > budget))
		{
			// Core 07.11 (07.11 night: 683 deals, 566 ended "не сторговались" - "ask 1350, budget 0"; each stopped both bots' hunt):
			// a buyer who cannot pay even the cheapest buff does not start the talk.
			_nextShop = now + 600_000;
			return;
		}
		final Haggle h = haggle(names(bestSkills), ask, greedOf(best), greedOf(_bot), budget, freeBuffs);
		final Deal deal; // Core 07.12: the debug line below reads this, not _deal - halt() may end the deal and null the field (NPE 04.12, 07.12).
		synchronized (AiBuffs.class)
		{
			if (!best.getBuffs().free(s) || !free(p))
			{
				return;
			}
			deal = new Deal(best, _bot, bestSkills, h, best.getGoals().getMode() == AiGoals.Mode.HUNT, true);
			deal.petSkills.addAll(petSkills);
			deal.ad = bestByAd;
			_deal = deal;
			best.getBuffs()._deal = deal;
			best.getBuffs().sellStart();
			DEALS.put(_bot.getName(), deal);
		}
		best.setHunting(false);
		best.halt();
		_bot.setHunting(false);
		_bot.halt();
		if (dbg())
		{
			dbg("deal start: " + deal.describe() + ", ask " + ask + ", budget " + budget + ", d=" + (int) p.calculateDistance3D(s));
		}
	}

	/** The seller side holds while a deal runs; the buyer drives it from {@link #pump}. Ends a stale deal. */
	boolean tick(Player p)
	{
		final PlayerDeal pd = _playerDeal;
		if ((pd != null) && (pd.status != AiErrand.Status.RUNNING))
		{
			pd.close(); // Ended (failed by a new plan, a timeout): the sale party goes, the selling time is counted.
		}
		debtTick(p); // Core 16.11e: a debt settlement the player chose starts when the bot is free.
		final Deal d = _deal;
		if (d != null)
		{
			if ((System.currentTimeMillis() - d.created) > ((d.ad ? DEAL_MAX_MS + AD_WALK_MAX_MS : DEAL_MAX_MS) + 30_000))
			{
				end(d, State.FAILED, "сделка зависла");
			}
			else if ((d.seller == _bot) && (!d.buyer.isSpawned() || d.buyer.getCombat().isFighting() || d.buyer.isEscaping()))
			{
				end(d, State.FAILED, d.buyer.getName() + " занят другим"); // The buyer's pump drives the deal; it stopped.
			}
			return _deal != null;
		}
		return false;
	}

	/** Drives the deal (buyer side) and the player deal casting. */
	boolean pump(Player p)
	{
		final AiBufferBody.Visit visit = _npcVisit;
		if (visit != null)
		{
			if ((_deal == null) && AiBufferBody.visitTick(_bot, p, visit))
			{
				return true; // ADR-1004: on the way to the NPC buffer.
			}
			_npcVisit = null;
		}
		final Deal d = _deal;
		if ((d != null) && (d.buyer == _bot))
		{
			try
			{
				drive(d);
			}
			catch (Exception e)
			{
				end(d, State.FAILED, "ошибка " + e);
			}
			return true;
		}
		return d != null;
	}

	private void drive(Deal d)
	{
		synchronized (d)
		{
			final Player b = d.buyer.getPlayer();
			final Player s = d.seller.getPlayer();
			final long now = System.currentTimeMillis();
			if ((b == null) || (s == null) || b.isDead() || s.isDead() || !d.seller.isSpawned() || !d.buyer.isSpawned())
			{
				end(d, State.FAILED, "кто-то пропал");
				return;
			}
			if ((now - d.created) > (d.ad ? DEAL_MAX_MS + AD_WALK_MAX_MS : DEAL_MAX_MS))
			{
				end(d, State.FAILED, "слишком долго");
				return;
			}
			if ((d.state != State.CAST) && (d.buyer.isUnderAttack() || d.seller.isUnderAttack()))
			{
				end(d, State.FAILED, "напали мобы");
				return;
			}
			if (b.calculateDistance3D(s) > ((d.ad ? AD_REACH : NEAR_SELLER) + 1500))
			{
				end(d, State.FAILED, "разошлись");
				return;
			}
			switch (d.state)
			{
				case APPROACH:
				{
					// ADR-0123 (user 25.12): the first line from where he stands, the haggle itself - side by side.
					if ((b.calculateDistance3D(s) <= AiBotManager.TALK_RANGE) || walkToSeller(d, b, s, now, AiBotManager.TALK_RANGE - 30))
					{
						d.buyer.halt();
						d.near = true;
						d.state = State.TALK;
						d.stateAt = now;
						d.nextLine = now + Rnd.get(800, 1800);
					}
					return;
				}
				case TALK:
				{
					if (now < d.nextLine)
					{
						return;
					}
					if ((d.line == 1) && !d.near)
					{
						d.state = State.APPROACH;
						d.stateAt = now;
						return;
					}
					if (d.line < d.lines.size())
					{
						final String[] l = d.lines.get(d.line++);
						final boolean buyer = "B".equals(l[0]);
						say(buyer ? b : s, buyer ? s : b, (d.line == 1) && buyer ? s.getName() + (d.ad ? ", по объявлению: " : ", ") + l[1] : l[1]);
						d.nextLine = now + Rnd.get(2500, 5000);
						return;
					}
					if (d.price < 0)
					{
						end(d, State.FAILED, "не сторговались");
						return;
					}
					d.state = State.WALK;
					d.stateAt = now;
					return;
				}
				case WALK:
				{
					if (b.calculateDistance3D(s) <= TRADE_DISTANCE)
					{
						d.buyer.halt();
						d.state = State.PAY;
						d.stateAt = now;
						return;
					}
					walkToSeller(d, b, s, now, TRADE_DISTANCE - 30);
					return;
				}
				case PAY:
				{
					if (d.price > 0)
					{
						final int got = AiSocial.giveAdena(b, s, d.price);
						if (got < d.price)
						{
							end(d, State.FAILED, "оплата не прошла");
							return;
						}
						d.paid = got;
					}
					if (needsParty(d.skills) && !b.isInParty())
					{
						// Core 15.11: chants, Pa'agrio, songs, dances - the buyer joins the seller's party for the sale (made now, or
						// the one the seller leads).
						d.tempParty = AiSocial.invite(s, b) == null;
					}
					say(s, b, pick("стой, бафаю", "щас", "не двигайся"));
					d.state = State.CAST;
					d.stateAt = now;
					return;
				}
				case CAST:
				{
					if (s.isCastingNow())
					{
						return;
					}
					if (d.cast >= d.skills.size())
					{
						// Core 15.11e: then the pet (if it is still next to the buyer).
						final org.l2jmobius.gameserver.entity.actor.Summon pet = petOf(b);
						if ((pet == null) || (d.petCast >= d.petSkills.size()))
						{
							end(d, State.DONE, "");
							return;
						}
						if ((d.castAt > 0) && ((now - d.castAt) < 600))
						{
							return;
						}
						final Skill pk = d.petSkills.get(d.petCast);
						if (((d.tries > 0) && petCovered(pet, pk, true)) || (d.tries >= 2) || !hasReagents(s, pk))
						{
							d.petCast++;
							d.tries = 0;
							d.castAt = 0;
							return;
						}
						d.tries++;
						d.castAt = now;
						if (!d.seller.getCombat().castBuff(s, pet, pk))
						{
							d.castAt = now - 300;
						}
						return;
					}
					if ((d.castAt > 0) && ((now - d.castAt) < 600))
					{
						return; // The cast just started.
					}
					final Skill k = d.skills.get(d.cast);
					if (AiPetBuffs.isSummonBuff(k.getId()))
					{
						// Core 07.12b: a summon buff - the swap of the seller's pet casts it; no tries are spent while it runs.
						final AiPetBuffs.Step st = needsParty(k) && (!b.isInParty() || (b.getParty() != s.getParty())) ? AiPetBuffs.Step.FAILED : d.seller.getPet().buffs().deal(s, k, b, now);
						if (st != AiPetBuffs.Step.WORKING)
						{
							d.failed += st == AiPetBuffs.Step.LANDED ? 0 : 1;
							d.cast++;
							d.tries = 0;
							d.castAt = 0;
						}
						return;
					}
					if ((d.tries > 0) && covered(b, k, true))
					{
						d.cast++; // Landed.
						d.tries = 0;
						d.castAt = 0;
						return;
					}
					if ((d.tries >= 2) || (needsParty(k) && (!b.isInParty() || (b.getParty() != s.getParty()))) || !hasReagents(s, k))
					{
						d.failed++;
						d.cast++;
						d.tries = 0;
						d.castAt = 0;
						return;
					}
					final Creature target = castOnSelf(k) ? s : b;
					d.tries++;
					d.castAt = now;
					if (!d.seller.getCombat().castBuff(s, target, k))
					{
						d.castAt = now - 300; // Refused: the next pump tries once more, then gives up.
					}
					return;
				}
				default:
				{
					return;
				}
			}
		}
	}

	/** One step of the buyer's walk to the seller; ends the deal when it takes too long or there is no way. @return {@code true} when he is there */
	private boolean walkToSeller(Deal d, Player b, Player s, long now, int arrive)
	{
		if ((now - d.stateAt) > (d.ad ? AD_WALK_MAX_MS : WALK_MAX_MS))
		{
			end(d, State.FAILED, "не дошёл до продавца");
			return false;
		}
		final AiMove.Result r = d.buyer.go(s.getX(), s.getY(), s.getZ(), arrive, "идёт за бафами к " + s.getName());
		if (r == AiMove.Result.BLOCKED)
		{
			end(d, State.FAILED, "не нашёл дорогу к продавцу");
		}
		return r == AiMove.Result.ARRIVED; // By the ground: on a slope the 3D distance may stay a little over the range.
	}

	private static void say(Player who, Player to, String text)
	{
		if (who.calculateDistance3D(to) <= 1500)
		{
			AiSocial.sayNear(who, text);
		}
		else
		{
			AiSocial.whisper(who, to, text);
		}
	}

	private static void end(Deal d, State state, String why)
	{
		synchronized (d)
		{
			if ((d.state == State.DONE) || (d.state == State.FAILED))
			{
				return;
			}
			d.state = state;
			d.why = why;
		}
		final Player b = d.buyer.getPlayer();
		final Player s = d.seller.getPlayer();
		final long now = System.currentTimeMillis();
		final int done = d.cast - d.failed;
		// Paid for buffs that did not land: the seller pays the share back (honest bots).
		if ((d.paid > 0) && (b != null) && (s != null) && (done < d.skills.size()))
		{
			final int refund = round50((d.paid * (d.skills.size() - Math.max(0, done))) / (double) d.skills.size());
			if ((refund > 0) && (b.calculateDistance3D(s) <= AiSocial.TRADE_RANGE))
			{
				AiSocial.giveAdena(s, b, refund);
				d.paid -= refund;
			}
		}
		if (d.tempParty && (b != null))
		{
			AiSocial.leaveParty(b); // The sale party of the chants.
		}
		if ((state == State.DONE) && (b != null) && (s != null))
		{
			say(b, s, pick("спс", "благодарю", "спасибо!", "о, спасибо"));
			d.buyer.getPersona().adjust(d.seller.getName(), 3, 2, null);
			d.seller.getPersona().adjust(d.buyer.getName(), 2, 1, null);
		}
		final String text = (state == State.DONE ? "купил бафы у " + d.seller.getName() + ": " + names(d.skills) + (d.paid > 0 ? " за " + d.paid + " адены" : " бесплатно") : "не купил бафы у " + d.seller.getName() + ": " + why);
		d.buyer.event("buffs", text);
		d.seller.event("buffs", state == State.DONE ? "продал бафы " + d.buyer.getName() + ": " + names(d.skills) + (d.paid > 0 ? " за " + d.paid + " адены" : " бесплатно") : "сделка с " + d.buyer.getName() + " сорвалась: " + why);
		final AiBuffs bb = d.buyer.getBuffs();
		final AiBuffs sb = d.seller.getBuffs();
		bb._pairCooldown.put(d.seller.getName(), now + (state == State.DONE ? PAIR_COOLDOWN_DONE_MS : PAIR_COOLDOWN_FAIL_MS));
		sb._pairCooldown.put(d.buyer.getName(), now + (state == State.DONE ? PAIR_COOLDOWN_DONE_MS : PAIR_COOLDOWN_FAIL_MS));
		bb._nextShop = now + (state == State.DONE ? 300_000 : 120_000);
		if (state == State.DONE)
		{
			bb._bought++;
			bb._spent += d.paid;
			sb._sold++;
			sb._earned += d.paid;
		}
		bb._last = text;
		sb._last = text;
		bb._deal = null;
		sb._deal = null;
		sb.sellEnd(); // Core 15.11: the seller's selling time.
		DEALS.remove(d.buyer.getName());
		if (d.buyerHunted && (d.buyer.getGoals().getMode() == AiGoals.Mode.HUNT))
		{
			d.buyer.setHunting(true);
		}
		if (d.sellerHunted && (d.seller.getGoals().getMode() == AiGoals.Mode.HUNT))
		{
			d.seller.setHunting(true);
		}
		if (AiDebugLog.on(d.buyer.getName()))
		{
			AiDebugLog.log(d.buyer.getName(), "BUFFS", "deal end " + state + ": " + d.describe());
		}
		if (AiDebugLog.on(d.seller.getName()))
		{
			AiDebugLog.log(d.seller.getName(), "BUFFS", "deal end " + state + ": " + d.describe());
		}
	}

	/** Ends whatever deal runs (despawn, a player's command). */
	void cancel(String why)
	{
		final Deal d = _deal;
		if (d != null)
		{
			end(d, State.FAILED, why);
		}
		final PlayerDeal pd = _playerDeal;
		if (pd != null)
		{
			pd.fail(why);
			pd.close();
			_playerDeal = null;
		}
	}

	// ---------------------------------------------------------------- the trade chat (only with a real player online)

	private static long _lastTradeChat;

	static boolean realPlayerOnline()
	{
		for (Player p : org.l2jmobius.gameserver.entity.World.getPlayers())
		{
			if (p.isOnline() && !AiBotManager.getInstance().isBot(p))
			{
				return true;
			}
		}
		return false;
	}

	static synchronized boolean tradeChatSlot()
	{
		final long now = System.currentTimeMillis();
		if ((now - _lastTradeChat) < 15_000) // Core 15.11e (user: spam is fine): was 120 s for the whole server.
		{
			return false;
		}
		_lastTradeChat = now;
		return true;
	}

	/** Core 15.11: the price of this bot's full set for a fighter / a mage (no one in particular: nothing on him yet), 0 = none. */
	private int setPriceFor(Player me, boolean mage)
	{
		// Core 15.11c: the set of a melee fighter / a nuker (the wanted slots, the strongest skill of each; no consent, no shield buffs).
		final List<Skill> set = new ArrayList<>();
		final Set<AbnormalType> taken = new HashSet<>();
		for (Slot slot : (mage ? MAGE : DD).wants())
		{
			final Buff b = slot.buff();
			if ((b == null) || b.consent())
			{
				continue;
			}
			final Skill s = bestOf(me, slot, true, null);
			if ((s == null) || (!s.getAbnormalType().isNone() && !taken.add(s.getAbnormalType())))
			{
				continue;
			}
			set.add(s);
		}
		return set.size() < 3 ? 0 : listPrice(set, me.getLevel(), greedOf(_bot));
	}

	/** Core 15.11e: a buff seller's advert as the bots heard it - the class and level (not his skill list), where, when. */
	record Ad(org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass cls, int level, String where, long time)
	{
	}

	/** Core 15.11e: seller name -> his last advert. */
	static final Map<String, Ad> ADS = new ConcurrentHashMap<>();
	/** Core 15.11e: class id * 100 + level -> the catalog buff ids the class knows by that level (its skill tree). */
	private static final Map<Integer, Set<Integer>> CLASS_BUFFS = new ConcurrentHashMap<>();

	/**
	 * Core 15.11e (user: "the buffers just write: selling buffs, my profession and level - the other bots must understand which buffs such
	 * a buffer has and buy what they need"): the catalog buffs a class learns by a level, from its skill tree (the class and its parents).
	 */
	static Set<Integer> classBuffs(org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass cls, int level)
	{
		return CLASS_BUFFS.computeIfAbsent((cls.getId() * 100) + level, k ->
		{
			final Set<Integer> out = new HashSet<>();
			for (org.l2jmobius.gameserver.mechanics.skill.holders.SkillLearn sl : org.l2jmobius.gameserver.data.xml.SkillTreeData.getInstance().getCompleteClassSkillTree(cls).values())
			{
				if ((sl.getGetLevel() <= level) && CATALOG.containsKey(sl.getSkillId()))
				{
					out.add(sl.getSkillId());
				}
			}
			return out;
		});
	}

	/** Core 15.11e: how many of the wanted buffs a class of that level gives - from the advert alone (the class, the level). */
	static int classGives(Ad ad, List<Buff> wanted)
	{
		final Set<Integer> known = classBuffs(ad.cls(), ad.level());
		int n = 0;
		for (Buff b : wanted)
		{
			final Slot slot = slotOf(b.id());
			boolean has = known.contains(b.id());
			if (!has && (slot != null))
			{
				for (int id : slot.ids)
				{
					has |= known.contains(id);
				}
			}
			n += has ? 1 : 0;
		}
		return n;
	}

	/**
	 * A seller tells the server what he casts (players and bots can buy). Core 15.11e (user: "the profession, the level and the full buff
	 * price; every ~10 minutes"): in town or out in the field (then the place to come to), every {@value #AD_GAP_MS} ms or a bit more;
	 * the bots hear it on the board ({@link #ADS}) even when no player is online.
	 */
	private void advertise(Player p, long now)
	{
		if ((now < _nextAdvert) || (p.getLevel() < MIN_LEVEL) || !free(p) || !sellsBuffs(p) || (sellLeftMs() < 180_000))
		{
			return;
		}
		_nextAdvert = now + AD_GAP_MS + Rnd.get(0, 300_000);
		final int fighter = setPriceFor(p, false);
		final int mage = setPriceFor(p, true);
		final Skill summonBuff = AiPetBuffs.advertised(p); // Core 07.12b: a summoner sells the buff of his buffer.
		if ((fighter <= 0) && (mage <= 0) && (summonBuff == null))
		{
			return;
		}
		final boolean inTown = p.isInsideZone(ZoneId.PEACE);
		final String where = inTown ? townNear(p) : meetPlace(p, _bot);
		ADS.put(_bot.getName(), new Ad(p.getPlayerClass(), p.getLevel(), where, now));
		if (!realPlayerOnline() || !tradeChatSlot())
		{
			return;
		}
		if ((fighter <= 0) && (mage <= 0))
		{
			AiSocial.say(p, org.l2jmobius.gameserver.network.enums.ChatType.TRADE, "WTS баф: " + whoAmI(p) + ", " + AiPetBuffs.advertWords(summonBuff) + " (2 ч, через пати) " + listPrice(List.of(summonBuff), p.getLevel(), greedOf(_bot)) + " адены" + (where.isEmpty() ? "" : (inTown ? " - я в " : " - я у ") + where) + pick(", прилечу к тебе сам, пм", ", приду сам - пишите в пм", ", сам прилечу, пм"));
			_bot.event("buffs", "дал" + _bot.getPersona().g("", "а") + " объявление о бафе саммона в торговый чат");
			return;
		}
		final String what = (isDancer(p) ? (p.getPlayerClass().getId() == 21 || p.getPlayerClass().getId() == 100 ? "сонги" : "денсы") + " (2 ч, через пати)" : "фулл баф") + (summonBuff == null ? "" : " + " + AiPetBuffs.advertWords(summonBuff));
		AiSocial.say(p, org.l2jmobius.gameserver.network.enums.ChatType.TRADE, "WTS баф: " + whoAmI(p) + ", " + what + (fighter > 0 ? " воину " + fighter : "") + (mage > 0 ? (fighter > 0 ? ", " : " ") + "магу " + mage : "") + " адены" + (where.isEmpty() ? "" : (inTown ? " - я в " : " - я у ") + where) + pick(", прилечу к тебе сам, пм", ", приду сам - пишите в пм", ", сам прилечу, пм")); // Core 15.11f: he comes.
		_bot.event("buffs", "дал" + _bot.getPersona().g("", "а") + " объявление о бафах в торговый чат");
	}

	/** No bot can sell: a real player online may (the user: players sell buffs to bots too). */
	private void askPlayers(Player p, List<Buff> wanted, int budget, long now)
	{
		if ((now < _nextAsk) || (budget < (MIN_PRICE * 5)))
		{
			return;
		}
		_nextAsk = now + ADVERT_GAP_MS + Rnd.get(0, 1_200_000);
		if ((Rnd.get(100) >= 25) || !realPlayerOnline() || !tradeChatSlot())
		{
			return;
		}
		final String where = townNear(p);
		AiSocial.say(p, org.l2jmobius.gameserver.network.enums.ChatType.TRADE, pick("Куплю бафы: ", "Кто бафнет? Нужно: ", "Куплю баф ") + buffNames(wanted, 4) + (where.isEmpty() ? "" : ", я у " + where) + pick(", плачу", ", заплачу", ""));
		_bot.event("buffs", "попросил бафы в торговом чате (ботов-бафферов рядом нет)");
	}

	/** The nearest town name if the bot is within 6000 of its gatekeeper, else "". */
	static String townNear(Player p)
	{
		final int i = nearestTown(p.getX(), p.getY());
		if (i < 0)
		{
			return "";
		}
		final AiData.Town t = AiData.getTowns().get(i);
		return Math.hypot(t.x() - p.getX(), t.y() - p.getY()) <= 6000 ? AiKb.townName(i) : "";
	}

	static int nearestTown(int x, int y)
	{
		final List<AiData.Town> towns = AiData.getTowns();
		int best = -1;
		double bd = Double.MAX_VALUE;
		for (int i = 0; i < towns.size(); i++)
		{
			final double d = Math.hypot(towns.get(i).x() - x, towns.get(i).y() - y);
			if (d < bd)
			{
				bd = d;
				best = i;
			}
		}
		return best;
	}


	// ---------------------------------------------------------------- Core 08.11: a player's buff request, recognized by code

	/**
	 * Core 08.11 (08.11 00:33-00:37: AnnaFrey asked Aran five times in private and once in the shout chat - "kuplyu bafy Might
	 * Shield", "pochem baf?", "dam 10000 Adena za Might i Shield", "Kuplyu bafy na voina": the private lines went to the model,
	 * which never chose sell_buffs and never named a price; the shout reached no bot at all). A line about buffs is now a deal step
	 * at once (price, list, meeting) without the model; a shout / trade line gets offers from the bots that can come.
	 */
	static final AiGoals.Reporter DIRECT = outcome ->
	{
		// Marker: the step came from code - startPlayerDeal whispers the player itself.
	};
	/** Core 16.11e: markers of a step that settles a debt of the bot - «1) верну деньги» / «2) набафаю на эту сумму». */
	static final AiGoals.Reporter DEBT_REFUND = outcome ->
	{
		// Marker: give the player's money back (startPlayerDeal -> startDebtDeal).
	};
	static final AiGoals.Reporter DEBT_BUFF = outcome ->
	{
		// Marker: buffs for the player's money (startPlayerDeal -> startDebtDeal).
	};
	private static final Pattern BUFF_TALK = Pattern.compile("(баф|buff|baf|денс|данс|dens|dans|(?<!social)dance|сонг|song|песн|танц(?!у|ев)|чант|chant|благослов|напев)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern PLAYER_SELLS = Pattern.compile("(прода[мю](?!\\p{L})|бафну|забафаю|бафаю за|бафф? за|prodam(?!\\p{L})|prodayu|bafnu|zabafayu|bafayu za|baf za|wts|selling buff|sell buff)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern MONEY = Pattern.compile("(\\d{1,9})\\s*(кк|kk|к|k)?(?![\\p{L}\\d])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 16.11e: a thousands separator inside a number ("40 000", "1.250.000") - removed before {@link #MONEY}. */
	private static final Pattern THOUSANDS = Pattern.compile("(?<=\\d)[ . ](?=\\d{3}(?!\\d))");
	/** Players' names of buffs (and the English catalog names count only together with a deal word or a price - "I might..."). */
	private static final Pattern BUFF_SLANG = Pattern.compile("(хаст|майт|шилд|ветер|ветерок|акумен|акум|фокус|гайд|берс|эмпа|концу|концентрац|блесс|hast[ue]?(?!\\p{L})|majt|shild|veter)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern DEAL_WORD = Pattern.compile("(куп|kup|прода|proda|почем|почём|pochem|скольк|skolk|цен|cen|дам |dam |надо|nado|нужн|nuzhn|хочу|hochu|кинь|kin'|kin |дай|dai|need|buy|price|wtb)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 15.11: songs and dances asked for (a Swordsinger / Bladedancer answers then). */
	private static final Pattern SONG_TALK = Pattern.compile("(денс|данс|dens|dans|dance|танц|сонг|song|песн|pesn|(?<!\\p{L})бд(?!\\p{L})|(?<!\\p{L})свс(?!\\p{L})|(?<!\\p{L})bd(?!\\p{L})|(?<!\\p{L})sws(?!\\p{L})|bladedancer|swordsinger)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 15.11: the consent buffs named in the request ("с берсом", "and bers", "профу") - the buyer agrees to them in advance. */
	// Core 15.11d: Berserker only - the prophecies, Victory and Magnus are choices now (Option): named in the request they are picked, not "yes to all".
	private static final Pattern CONSENT_WORD = Pattern.compile("(берс|bers|berserk|рейдж|rage of)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern NO_WORD = Pattern.compile("^\\s*(нет|не надо|не нужно|без|не|no|net|ne nado|bez|nope)(?!\\p{L})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** The words of a «да / ок» answer (Core 15.11: "ok go", "ок давай", "да го" - every word must be one of these or the town). */
	private static final Set<String> AGREE_WORDS = Set.of("да", "давай", "ок", "окей", "ok", "okay", "согласен", "согласна", "идет", "идёт", "го", "пойдет", "пойдёт", "da", "davai", "dawai", "soglasen", "soglasna", "go", "deal", "yes", "+", "ага", "aga", "угу", "лады", "ладно", "ladno", "конечно", "давай-давай", "летим", "лечу", "иду", "idu", "le4u", "lechu", "ща", "sha", "щас");
	/** Core 16.11e (15.11 23:23 «verni den'gi» went to the model, which said nothing): the buyer wants his money back. */
	private static final Pattern REFUND_WORD = Pattern.compile("(верни|вернуть|верните|вертай|возврат|отдай\\s*(мои\\s*)?(деньги|денежки|адену|бабки|бабло)|деньги\\s*назад|(?<!\\p{L})verni|vernut|vernite|vozvrat|otdai\\s*(moi\\s*)?(den|aden|babk|babl)|den'?gi\\s*nazad|refund|money\\s*back|give\\s*(me\\s*)?(my\\s*)?money)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 16.11e (15.11 23:22-23:24 «U menya bolshe netu(», «U menya netu bolshe Adeny!»): the buyer has no more money. */
	private static final Pattern NO_MONEY = Pattern.compile("((?<!\\p{L})(нет|нету|net|netu)\\s+(больше\\s+|bolshe\\s+)?(денег|деньжат|адены|адена|бабок|бабла|deneg|adeny|adena|babok|babla)|(больше|bolshe)\\s+(нет|нету|net|netu)(?!\\p{L})|(?<!\\p{L})(нет|нету|net|netu)\\s+(больше|bolshe)|не\\s*хватает|ne\\s*hvataet|ne\\s*xvataet|это\\s*вс[её]|eto\\s*vs[eyo]|вс[её],?\\s*что\\s*есть|vs[eyo],?\\s*chto\\s*est|no\\s*more\\s*money|(?<!\\p{L})broke(?!\\p{L}))", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 16.11e (15.11 23:20 «u menya vsego 40000 smozhesh skidku sdelat'?»): a sum named as all he has / a discount asked. */
	private static final Pattern BUDGET_WORD = Pattern.compile("(всего|только|лишь|есть|имею|хватит|осталось|скидк|дешевле|у\\s*меня|(?<!\\p{L})(дам|могу|могу дать)(?!\\p{L})|на\\s+\\d|u\\s*menya|(?<!\\p{L})(dam|mogu)(?!\\p{L})|vsego|tol'?ko|lish|(?<!\\p{L})est(?!\\p{L})|imeyu|hvatit|xvatit|ostalos|skidk|deshevle|(?<!\\p{L})na\\s+\\d|only|(?<!\\p{L})have|discount|cheaper)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 16.11e: «кидай / бафай» - go on with what is paid (15.11 23:22 «vyshel kidai»). */
	private static final Pattern GO_WORD = Pattern.compile("(кидай|бафай|бафни|набафай|давай\\s*баф|благословляй|благослови|накладывай|наложи|kidai|kidaj|bafai|bafaj|bafni|nabafai|buff\\s*me|cast)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** Core 16.11e: «1» / «2» alone - the answer to the debt question. */
	private static final Pattern DEBT_ONE = Pattern.compile("^\\s*(1|1\\)|один|первое|первый|odin|pervoe)\\s*[.!]*\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern DEBT_TWO = Pattern.compile("^\\s*(2|2\\)|два|второе|второй|dva|vtoroe)\\s*[.!]*\\s*$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/**
	 * @return {@code null} if the line is not about buffs; else [1 = the player buys (the bot sells) / 0 = the player sells, the
	 *         price he named or 0]
	 */
	static int[] buffRequest(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final String low = text.toLowerCase(Locale.ROOT);
		boolean buffs = BUFF_TALK.matcher(low).find() || BUFF_SLANG.matcher(low).find();
		if (!buffs && ((money(low) > 0) || DEAL_WORD.matcher(low + " ").find()))
		{
			for (Buff b : CATALOG.values())
			{
				if (low.matches("(?s).*(?<!\\p{L})" + Pattern.quote(b.name().toLowerCase(Locale.ROOT)) + "(?!\\p{L}).*"))
				{
					buffs = true;
					break;
				}
			}
		}
		if (!buffs)
		{
			return null;
		}
		return new int[]
		{
			PLAYER_SELLS.matcher(low).find() ? 0 : 1,
			money(low)
		};
	}

	/** Core 15.11: the line asks for songs / dances. */
	static boolean asksSongs(String text)
	{
		return (text != null) && SONG_TALK.matcher(text.toLowerCase(Locale.ROOT)).find();
	}

	private static final Pattern SONGS_WORD = Pattern.compile("(сонг|song|песн|pesn|(?<!\\p{L})свс(?!\\p{L})|(?<!\\p{L})sws(?!\\p{L})|swordsinger|sword singer)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern DANCES_WORD = Pattern.compile("(денс|данс|dens|dans|dance|танц|tanc|(?<!\\p{L})бд(?!\\p{L})|(?<!\\p{L})bd(?!\\p{L})|bladedancer|blade dancer)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/**
	 * Core 15.11f (15.11 20:25: «WTB Songi» - Bladedancer Silen offered his dances, no Swordsinger was asked): songs named - a Swordsinger,
	 * dances - a Bladedancer; both or neither named - both.
	 */
	static boolean singsAsked(Player o, String text)
	{
		return singsAsked(o.getPlayerClass().getId(), text);
	}

	/** @param classId 21 Swordsinger, 100 Sword Muse (songs); 34 Bladedancer, 107 Spectral Dancer (dances) */
	static boolean singsAsked(int classId, String text)
	{
		final String low = text == null ? "" : text.toLowerCase(Locale.ROOT);
		final boolean songs = SONGS_WORD.matcher(low).find();
		final boolean dances = DANCES_WORD.matcher(low).find();
		if (songs == dances)
		{
			return true;
		}
		return songs == ((classId == 21) || (classId == 100));
	}

	/** Core 15.11: the line names a consent buff (the buyer wants it). */
	static boolean namesConsent(String text)
	{
		return (text != null) && CONSENT_WORD.matcher(text.toLowerCase(Locale.ROOT)).find();
	}

	/** The price named in a line ("10000", "10к", "2kk"; Core 16.11e: "40 000", "40.000"), 0 = none. */
	static int money(String low)
	{
		int price = 0;
		final Matcher m = MONEY.matcher(THOUSANDS.matcher(low).replaceAll(""));
		while (m.find())
		{
			long v = Long.parseLong(m.group(1));
			final String suffix = m.group(2);
			if (suffix != null)
			{
				v *= suffix.length() == 2 ? 1_000_000L : 1000L;
			}
			if ((v >= 100) && (v <= 100_000_000L))
			{
				price = (int) v;
			}
		}
		return price;
	}

	/**
	 * Core 15.11 (15.11 02:48: "ok go" to Vlaar and "ok go hunter village" to Zarek after their offers became RESUME commands - the
	 * agreement pattern took one word only): a «yes» line - every word is an agreement word or part of the town / place named.
	 */
	static boolean agrees(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return false;
		}
		final String low = text.toLowerCase(Locale.ROOT).replaceAll("[!.,?)(]+", " ").trim();
		final Set<String> placeWords = new HashSet<>(Set.of("village", "town", "v", "в", "to", "tuda", "туда", "na", "на"));
		final int town = AiKb.findTown(low);
		if (town >= 0)
		{
			placeWords.addAll(List.of(AiKb.townName(town).toLowerCase(Locale.ROOT).split("[\\s']+")));
		}
		final AiJourney.Place place = AiJourney.findPlace(low);
		if (place != null)
		{
			placeWords.addAll(List.of(place.name().toLowerCase(Locale.ROOT).split("[\\s']+")));
		}
		boolean any = false;
		for (String w : low.split("\\s+"))
		{
			if (w.isEmpty() || isPlaceWord(w, placeWords))
			{
				continue;
			}
			if (!AGREE_WORDS.contains(w))
			{
				return false;
			}
			any = true;
		}
		return any;
	}

	/** «hunter» of "Hunters Village", «гиран» of «Гиране»: a word of the named place (a common start of 4+ letters). */
	private static boolean isPlaceWord(String w, Set<String> placeWords)
	{
		for (String p : placeWords)
		{
			if (w.equals(p) || ((w.length() >= 4) && (p.length() >= 4) && (p.startsWith(w.substring(0, 4)))))
			{
				return true;
			}
		}
		return false;
	}

	private static final Pattern WHERE_WORD = Pattern.compile("((?<!\\p{L})(я|ya) (в|v|у|u|возле|vozle|около|okolo|на|na|тут|tut|здесь|zdes|уже|uzhe)(?!\\p{L})|где ты|ты где|gde ty|ty gde|где\\s*же|gde zhe|ну где|nu gde|скоро|skoro|долго|dolgo|скольк\\p{L}* ждать|skolko\\p{L}* zhdat|жду|zhdu|ждать|zhdat|идешь|идёшь|idesh|придешь|придёшь|pridesh|летишь|letish|ну что|nu chto|ты тут|ty tut|найти|najti|найду|naydu|idi k|иди к|иди сюда|idi syuda|подойди|podoydi|приходи|prihodi|\\?\\?)", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** Core 15.11f: a line about the running deal - buffs, «где ты», «я у ГК», «жду», «ок». */
	static boolean aboutDeal(String text)
	{
		return (text != null) && ((buffRequest(text) != null) || WHERE_WORD.matcher(text.toLowerCase(Locale.ROOT)).find() || agrees(text));
	}

	/**
	 * Core 15.11f (15.11 20:13-20:22: AnnaFrey wrote Orard «ya v Hunter's Village», «ty idesh baf prodavat'?», «Gde ty???», «skolko mozhno
	 * tebya zhdat'» - each line restarted the deal with a new «прилетай ко мне» or went to the model, which answered nonsense): while a
	 * deal with this player runs, his question about it is answered by code - the road left and the minutes, or what he should do now.
	 * @return {@code true} if answered (no model, no new step)
	 */
	boolean dealStatusLine(String player, String text)
	{
		final PlayerDeal pd = _playerDeal;
		final Player me = _bot.getPlayer();
		if ((pd == null) || (me == null) || (text == null) || !pd.player.equalsIgnoreCase(player) || (pd.status != AiErrand.Status.RUNNING) || (pd.state == null))
		{
			return false;
		}
		final Player p = _bot.findPlayer(player);
		if (p == null)
		{
			return false;
		}
		// Core 16.11e (15.11 23:20-23:24: «u menya vsego 40000», «U menya bolshe netu(», «verni den'gi» went to the model, which answered
		// nothing four times): the buyer's money words in a sale - by code.
		final String money = pd.sell ? moneyLine(pd, me, p, text) : null;
		if (money != null)
		{
			AiSocial.whisper(me, p, money);
			if (dbg())
			{
				dbg("deal money line of " + player + ": \"" + text + "\" -> " + money + " (" + pd.describe() + ")");
			}
			return true;
		}
		if (!aboutDeal(text) && (!pd.sell || (moneyWord(text) == null)))
		{
			return false; // Core 16.11e: «кидай» / «нет денег» left without a money answer get the status answer below.
		}
		final String answer;
		switch (pd.state)
		{
			case TRAVEL:
			{
				final boolean fighting = _bot.getCombat().isFighting() || _bot.isUnderAttack();
				if (pd.toPlayer)
				{
					final Way w = wayTo(me, p.getX(), p.getY(), p.getZ());
					answer = (fighting ? "добиваю моба - потом сразу к тебе" : "иду к тебе") + (w == null ? "" : ": " + (w.words().isEmpty() ? "пешком" : w.words()) + ", ещё ~" + w.minutes() + " мин");
				}
				else
				{
					final AiData.Town t = AiData.getTowns().get(pd.town);
					final Way w = wayTo(me, t.x(), t.y(), t.z());
					answer = "лечу в " + AiKb.townName(pd.town) + " к телепортисту" + (w == null ? "" : ", ещё ~" + w.minutes() + " мин") + " - жди там";
				}
				break;
			}
			case WAIT:
				answer = "я в " + AiKb.townName(pd.town) + " у телепортиста, жду тебя";
				break;
			case MEET:
				answer = !pd.sell ? "я рядом, бафай" : pd.refundOnly ? "я рядом - отдаю деньги" : pd.prepay && (pd.paid < pd.price) ? "я рядом - кидай трейд, " + (pd.price - pd.paid) + " адены (в прошлый раз ты не заплатил)" : "подхожу, бафаю - заплатишь после";
				break;
			case PARTY:
				answer = "кинул" + _bot.getPersona().g("", "а") + " пати - прими, бафну";
				break;
			case PAY:
				answer = "с тебя " + Math.max(0, (pd.payCap > 0 ? Math.min(pd.payCap, pd.earnedNow()) : pd.earnedNow()) - pd.paid) + " адены за бафы - кидай трейд";
				break;
			case REFUND:
				answer = "иду отдать " + Math.max(0, pd.paid - pd.earnedNow()) + " адены - стой на месте";
				break;
			default:
				answer = "бафаю, секунду";
				break;
		}
		AiSocial.whisper(me, p, answer);
		if (dbg())
		{
			dbg("deal status for " + player + ": \"" + text + "\" -> " + answer);
		}
		return true;
	}

	/**
	 * ADR-1011: a player of this bot's party or clan names the buffs he wants («дай майт», «кинь вв и акумен») - they are kept for him
	 * (AiBuffAsk) and come first in his set. In the party and near - the line is answered here and the party's buffs go on (no deal);
	 * else the usual deal follows (free for a clanmate) with the named buffs in the set.
	 * @return {@code true} - answered, nothing else to do with the line
	 */
	boolean mateAsk(Player player, String text)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || !mates(me, player) || (text == null) || PLAYER_SELLS.matcher(text.toLowerCase(Locale.ROOT)).find() || !(AiBuffAsk.gives(text) || (buffRequest(text) != null)))
		{
			return false;
		}
		final List<Slot> named = new ArrayList<>(AiBuffAsk.named(text));
		named.removeIf(slot -> !knowsSlot(me, slot));
		if (named.isEmpty())
		{
			return false;
		}
		AiBuffAsk.ask(player.getName(), named, System.currentTimeMillis());
		final boolean near = me.isInParty() && (me.getParty() == player.getParty()) && (me.calculateDistance3D(player) <= 900);
		if (dbg())
		{
			dbg("mate " + player.getName() + " asks by name: \"" + text + "\" -> " + named + (near ? " - in the party and near, cast with the party's buffs" : " - a deal follows"));
		}
		if (!near)
		{
			return false;
		}
		final List<String> titles = new ArrayList<>();
		named.forEach(slot -> titles.add(slot.title()));
		AiSocial.whisper(me, player, "ок, кину " + String.join(", ", titles));
		return true;
	}

	/**
	 * A player's line to this bot: a buff request, the answer to the consent question, or the next line of a buff talk it has with him
	 * ("ок", a price, a town).
	 * @return the deal step to run now, or {@code null} (the line goes to the model)
	 */
	/**
	 * ADR-0094: at a bot with the cloud model the model decides what a line is about; the code only hears the short answers to a price already
	 * named ("ок", "20к") - never a new deal out of a word ("станцуй", "мне не надо баф").
	 */
	AiGoals.Step playerBuffLine(String player, String text, boolean mind)
	{
		return mind && (buffRequest(text) != null) ? null : playerBuffLine(player, text);
	}

	AiGoals.Step playerBuffLine(String player, String text)
	{
		final int[] ask = buffRequest(text);
		final int townIndex = AiKb.findTown(text);
		final String town = townIndex >= 0 ? AiKb.townName(townIndex) : "";
		if (ask != null)
		{
			final Talk t = talk(player, ask[0] == 1);
			t.wish(text);
			final Player me = _bot.getPlayer();
			t.songs |= asksSongs(text) || ((me != null) && isDancer(me) && t.direct);
			if (namesConsent(text))
			{
				t.consent = Boolean.TRUE;
			}
			return new AiGoals.Step(ask[0] == 1 ? AiGoals.Action.SELL_BUFFS : AiGoals.Action.BUY_BUFFS, player, 0, ask[1], town, DIRECT);
		}
		final Talk t = _talks.get(player.toLowerCase(Locale.ROOT));
		if ((t == null) || ((System.currentTimeMillis() - t.at) > TALK_TTL_MS) || (t.agreed >= 0))
		{
			return null;
		}
		t.wish(text);
		final String low = text.toLowerCase(Locale.ROOT).trim();
		final int named = money(low);
		final boolean agree = agrees(text);
		if (namesConsent(text))
		{
			t.consent = Boolean.TRUE;
		}
		if (!agree && (named == 0) && (townIndex < 0))
		{
			return null;
		}
		// "ок" = his price; a number = haggling; a town alone = the same talk, the meeting there.
		final int count = named > 0 ? named : agree ? (t.sell ? t.ask : t.offer) : 0;
		return new AiGoals.Step(t.sell ? AiGoals.Action.SELL_BUFFS : AiGoals.Action.BUY_BUFFS, player, 0, count, town.isEmpty() ? t.town : town, DIRECT);
	}

	/**
	 * Core 15.11: the player's «да / нет» to "Berserker Spirit too?" of the sale in progress.
	 * @return {@code true} if the line was that answer (nothing else to do with it)
	 */
	boolean consentAnswer(String player, String text)
	{
		// Core 15.11d: the answer to the question open now (Greater Might / Shield while casting; the prophecy / Victory / Magnus and
		// Berserker at the end) - numbers, names, «да» (the usual one), «нет».
		final PlayerDeal running = _playerDeal;
		final Question pending = running == null ? null : running.q;
		if ((pending == null) || !running.player.equalsIgnoreCase(player) || (pending.answer != null) || (text == null))
		{
			return false;
		}
		final List<Skill> picked = parseAnswer(text, pending.options, pending.onYes);
		if (picked == null)
		{
			return false;
		}
		pending.answer = picked;
		if (dbg())
		{
			dbg("answer of " + player + ": \"" + text + "\" -> " + (picked.isEmpty() ? "NONE" : names(picked)));
		}
		return true;
	}

	/**
	 * A player asks for buffs (or offers his) in the shout / trade chat: up to {@value #MARKET_OFFERS} bots that can come to the town
	 * nearest to him within {@value #MEET_MAX_S} s whisper him their level and full-set price; busy buffers say where to come.
	 * @return the bots that offered (empty = nobody can)
	 */
	static List<String> answerMarket(Player player, boolean playerBuys)
	{
		return answerMarket(player, playerBuys, "");
	}

	static List<String> answerMarket(Player player, boolean playerBuys, String text)
	{
		final int townIndex = nearestTown(player.getX(), player.getY());
		final List<String> offered = townIndex < 0 ? List.of() : offerBots(player, townIndex, playerBuys, null, MARKET_OFFERS, asksSongs(text), namesConsent(text), text);
		if (offered.isEmpty())
		{
			// ADR-0086 (owner quiz 19.12: "I shout and shout and they do not react"): nobody can - one bot says why, in private.
			final String told = AiBuffsWhy.explain(player, townIndex, playerBuys);
			if (!told.isEmpty() && AiDebugLog.on())
			{
				AiDebugLog.log("-", "BUFFS", "  nobody can " + (playerBuys ? "sell buffs to " : "buy the buffs of ") + player.getName() + " now - " + told + " told him why in private");
			}
		}
		return offered;
	}

	static final int MARKET_OFFERS = 2;

	// ---------------------------------------------------------------- Core 15.11: the buffer's time (user: at most 5% for selling)

	/** Core 15.11 (user: "buffers spend no more than 5% of their time selling buffs"): the window and the share. */
	static final long SELL_WINDOW_MS = 2 * 3_600_000L;
	static final double SELL_SHARE = 0.15; // ADR-1011 (owner quiz 01.01.2027: "the buffers buff more actively and agree more readily"); was 0.05.
	/** Selling time of the last {@link #SELL_WINDOW_MS}: [start, end] of every sale. */
	private final java.util.ArrayDeque<long[]> _sellLog = new java.util.ArrayDeque<>();
	private long _sellingSince;

	private synchronized void sellStart()
	{
		if (_sellingSince == 0)
		{
			_sellingSince = System.currentTimeMillis();
		}
	}

	private synchronized void sellEnd()
	{
		if (_sellingSince > 0)
		{
			_sellLog.add(new long[]
			{
				_sellingSince,
				System.currentTimeMillis()
			});
			_sellingSince = 0;
		}
	}

	/** Selling time left in the window (ms; may be negative). */
	synchronized long sellLeftMs()
	{
		final long now = System.currentTimeMillis();
		final long from = now - SELL_WINDOW_MS;
		while (!_sellLog.isEmpty() && (_sellLog.peekFirst()[1] < from))
		{
			_sellLog.pollFirst();
		}
		long used = _sellingSince > 0 ? now - _sellingSince : 0;
		for (long[] r : _sellLog)
		{
			used += r[1] - Math.max(r[0], from);
		}
		return (long) (SELL_WINDOW_MS * SELL_SHARE) - used;
	}

	/**
	 * Core 15.11 (user: "if it is not convenient for him to fly to town now - he says where to come; a buffer hunting in a party does
	 * not want to lose exp - he offers to buff the buyer at his spot"): where a gatekeeper takes the buyer to the bot - the nearest
	 * teleport destination (or town) and the hunting zone.
	 */
	static String meetPlace(Player me, AiBot bot)
	{
		String hop = "";
		String gkTown = "";
		double best = 9000;
		final List<AiData.Town> towns = AiData.getTowns();
		for (int i = 0; i < towns.size(); i++)
		{
			final AiData.Town t = towns.get(i);
			final double dt = Math.hypot(t.x() - me.getX(), t.y() - me.getY());
			if (dt < best)
			{
				best = dt;
				hop = AiKb.townName(i);
				gkTown = "";
			}
			for (AiData.Hop h : t.hops())
			{
				final double d = Math.hypot(h.x() - me.getX(), h.y() - me.getY());
				if (d < best)
				{
					best = d;
					hop = h.name();
					gkTown = AiKb.townName(i);
				}
			}
		}
		final AiData.Zone zone = bot.getHunt().currentZone();
		final String zoneName = (zone != null) && (zone.id() > 0) ? zone.name() : "";
		final StringBuilder sb = new StringBuilder();
		if (!hop.isEmpty())
		{
			sb.append(hop);
			if (!gkTown.isEmpty())
			{
				sb.append(" (телепорт из ").append(gkTown).append(')');
			}
		}
		if (!zoneName.isEmpty() && !zoneName.equalsIgnoreCase(hop))
		{
			sb.append(sb.length() > 0 ? ", " : "").append("споте ").append(zoneName);
		}
		if (sb.length() == 0)
		{
			sb.append(me.getX()).append(", ").append(me.getY());
		}
		return sb.toString();
	}

	/** Core 15.11: «Prophet 58 ур.» - who sells. */
	static String whoAmI(Player me)
	{
		return className(me) + " " + me.getLevel() + " ур.";
	}

	/** Core 15.11c: «Shillien Elder» - the class in words. */
	static String className(Player p)
	{
		final StringBuilder sb = new StringBuilder();
		for (String w : p.getPlayerClass().name().toLowerCase(Locale.ROOT).split("_"))
		{
			if (!w.isEmpty())
			{
				sb.append(sb.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
			}
		}
		return sb.toString();
	}

	/** Core 15.11: «фулл баф воина (14 бафов + 4 сонга, 2 ч)»; Core 15.11c: the word of his profession. */
	static String setWords(List<Skill> skills, Profile profile)
	{
		int buffs = 0;
		int songs = 0;
		for (Skill s : withoutConsent(skills))
		{
			final Buff b = CATALOG.get(s.getId());
			if ((b != null) && b.songOrDance())
			{
				songs++;
			}
			else
			{
				buffs++;
			}
		}
		final StringBuilder sb = new StringBuilder("фулл баф ").append(profile.role()).append(" (");
		if (buffs > 0)
		{
			sb.append(buffs).append(' ').append(plural(buffs, "баф", "бафа", "бафов"));
		}
		if (songs > 0)
		{
			// Core 15.11f: songs and dances last 2 hours too (were 2 minutes).
			sb.append(buffs > 0 ? " + " : "").append(songs).append(' ').append(plural(songs, "сонг/денс", "сонга/денса", "сонгов/денсов"));
		}
		return sb.append(" на 2 ч)").toString();
	}

	private static String plural(int n, String one, String few, String many)
	{
		final int m10 = n % 10;
		final int m100 = n % 100;
		return (m10 == 1) && (m100 != 11) ? one : (m10 >= 2) && (m10 <= 4) && ((m100 < 12) || (m100 > 14)) ? few : many;
	}

	/** Core 15.11: «Ещё есть Berserker Spirit (режет защиту) - кинуть? да/нет». */
	static String consentQuestion(List<Skill> consent)
	{
		final List<String> parts = new ArrayList<>();
		for (Skill s : consent)
		{
			final AbnormalType t = s.getAbnormalType();
			parts.add(s.getName() + ((t == AbnormalType.BERSERKER) ? " (+атака и скорость, но режет P.Def/M.Def)" : " (заменит часть твоих бафов)"));
		}
		return "ещё могу " + String.join(", ", parts) + " - кинуть? да / нет";
	}

	// ---------------------------------------------------------------- player deals (plan actions sell_buffs / buy_buffs)

	/** A haggle with a player, kept between his lines (the model passes his price, the code keeps the round and the bounds). */
	static final class Talk
	{
		final String player;
		final boolean sell;
		int ask;
		int floor;
		int offer;
		int max;
		int round;
		int agreed = -1;
		String town = "";
		long at = System.currentTimeMillis();
		String list = "";
		/** Core 15.11: the consent buffs - asked (null), wanted or not. */
		Boolean consent;
		/** Core 15.11: songs / dances are part of the deal (asked for, or a dancer named by the player). */
		boolean songs;
		/** Core 15.11: the player wrote to this bot by name / in private. */
		boolean direct;
		/** Core 15.11d: what the player wrote about this deal («фулл баф + гс», «с виктори») - his choices named in advance. */
		String wish = "";

		void wish(String text)
		{
			if ((text != null) && !text.isBlank() && (wish.length() < 400))
			{
				wish = (wish + " " + text.trim()).trim();
			}
		}

		Talk(String player, boolean sell)
		{
			this.player = player;
			this.sell = sell;
		}

		String describe()
		{
			if (agreed >= 0)
			{
				return "договорились с " + player + (sell ? " продать ему бафы (" + list + ")" : " купить у него бафы (" + list + ")") + " за " + agreed + " адены" + (!town.isEmpty() ? ", встреча " + town : sell ? ", ты идёшь к нему сам" : "");
			}
			return sell ? "торг с " + player + ": продаёшь " + list + ", просишь " + ask + (offer > 0 ? ", он предлагал " + offer : "") + " (раунд " + round + " из 3)" : "торг с " + player + ": покупаешь " + list + ", даёшь " + offer + (ask > 0 ? ", он просит " + ask : "") + " (раунд " + round + " из 3)";
		}
	}

	private Talk talk(String player, boolean sell)
	{
		final String key = player.toLowerCase(Locale.ROOT);
		Talk t = _talks.get(key);
		if ((t == null) || (t.sell != sell) || ((System.currentTimeMillis() - t.at) > TALK_TTL_MS))
		{
			t = new Talk(player, sell);
			_talks.put(key, t);
		}
		t.at = System.currentTimeMillis();
		return t;
	}

	/** Core 15.11: hook H2 - a party invitation from a player this bot is dealing buffs with is accepted (any level difference). */
	boolean dealsWith(String player)
	{
		final PlayerDeal pd = _playerDeal;
		if ((pd != null) && pd.player.equalsIgnoreCase(player))
		{
			return true;
		}
		final Talk t = _talks.get(player.toLowerCase(Locale.ROOT));
		return (t != null) && t.sell && ((System.currentTimeMillis() - t.at) <= TALK_TTL_MS);
	}

	/** Seconds the bot needs to get to (x, y, z): walking at its speed, teleports, SoE; -1 = no road. */
	static int etaSeconds(Player me, int tx, int ty, int tz, int[] soe)
	{
		return etaOf(me, AiJourney.plan(me.getX(), me.getY(), me.getZ(), me.getLevel(), me.getAdena(), soe, tx, ty, tz));
	}

	/** Seconds of a journey plan for this bot; -1 = no road. */
	static int etaOf(Player me, AiJourney.Plan plan)
	{
		if ((plan == null) || !plan.exists())
		{
			return -1;
		}
		double walk = plan.cost();
		int teleports = 0;
		int soes = 0;
		int unstucks = 0;
		for (AiJourney.Leg leg : plan.legs())
		{
			if (leg.kind() == AiJourney.Kind.SOE)
			{
				walk -= AiJourney.SOE_COST;
				soes++;
			}
			else if (leg.kind() == AiJourney.Kind.UNSTUCK)
			{
				walk -= AiJourney.UNSTUCK_COST;
				unstucks++;
			}
			else
			{
				walk -= AiJourney.HOP_COST + (leg.fee() * AiJourney.FEE_WEIGHT);
				teleports++;
			}
		}
		final double speed = Math.max(80, me.getRunSpeed());
		return (int) (((Math.max(0, walk) * 1.2) / speed) + (teleports * 20) + (soes * 14) + (unstucks * 24) + 5); // +20%: roads are not straight.
	}

	/**
	 * Core 15.11f: the road of a seller to a live buyer - the time and the legs in short words («SoE в Town of Oren -> ГК: Hunters Village»).
	 * @param words "" when the bot just walks
	 */
	record Way(int sec, String words)
	{
		int minutes()
		{
			return Math.max(1, (sec + 59) / 60);
		}

		/** «приду к тебе сам: SoE в Town of Oren -> ГК: Hunters Village, ~4 мин». */
		String come()
		{
			return "приду к тебе сам" + (words.isEmpty() ? "" : ": " + words) + ", ~" + minutes() + " мин";
		}
	}

	/** Core 15.11f: the way of this bot to (x, y, z) with its adena and SoE; null = no road. */
	Way wayTo(Player me, int x, int y, int z)
	{
		final int[] soe = _bot.escapeArrival();
		final AiJourney.Plan plan = AiJourney.plan(me.getX(), me.getY(), me.getZ(), me.getLevel(), me.getAdena(), soe, x, y, z);
		final int sec = etaOf(me, plan);
		return sec < 0 ? null : new Way(sec, wayWords(plan, soe));
	}

	/** Core 15.11f: the legs of a journey for the chat - «SoE в Town of Oren -> ГК: Hunters Village» ("" on foot). */
	static String wayWords(AiJourney.Plan plan, int[] soe)
	{
		final StringBuilder sb = new StringBuilder();
		for (AiJourney.Leg leg : plan.legs())
		{
			sb.append(sb.length() > 0 ? " -> " : "");
			if (leg.kind() == AiJourney.Kind.SOE)
			{
				final int t = soe == null ? -1 : nearestTown(soe[0], soe[1]);
				sb.append("SoE в ").append(t >= 0 ? AiKb.townName(t) : "город");
			}
			else if (leg.kind() == AiJourney.Kind.UNSTUCK)
			{
				sb.append("/unstuck в город");
			}
			else if (leg.kind() == AiJourney.Kind.ENTER)
			{
				sb.append("вход у NPC: ").append(leg.dest().label()); // 11.12 (ADR-0049): a dungeon guide, not a gatekeeper.
			}
			else
			{
				sb.append("ГК: ").append(leg.dest().label());
			}
		}
		return sb.toString();
	}

	/** Fee of the road there (0 on foot), -1 = no road. */
	static int feeTo(Player me, int tx, int ty, int tz, int[] soe)
	{
		final AiJourney.Plan plan = AiJourney.plan(me.getX(), me.getY(), me.getZ(), me.getLevel(), Integer.MAX_VALUE, soe, tx, ty, tz);
		return (plan == null) || !plan.exists() ? -1 : plan.fee();
	}

	/** Where to meet: a town index the player named, or -1 (here). */
	static int townOf(String target)
	{
		if ((target == null) || target.isBlank())
		{
			return -1;
		}
		final int i = AiKb.findTown(target);
		if (i >= 0)
		{
			return i;
		}
		final AiJourney.Place place = AiJourney.findPlace(target);
		if (place == null)
		{
			return -1;
		}
		final int n = nearestTown(place.x(), place.y());
		final AiData.Town t = n < 0 ? null : AiData.getTowns().get(n);
		return (t != null) && (Math.hypot(t.x() - place.x(), t.y() - place.y()) <= 6000) ? n : -1;
	}

	/** Can the bot be at the town within {@value #MEET_MAX_S} s with its money? null = yes, else the honest reason. */
	private String cannotMeet(Player me, AiData.Town town, int[] eta)
	{
		final int[] soe = _bot.escapeArrival();
		final int fee = feeTo(me, town.x(), town.y(), town.z(), soe);
		if (fee < 0)
		{
			return "не знаю дороги туда";
		}
		final int sec = etaSeconds(me, town.x(), town.y(), town.z(), soe);
		eta[0] = sec;
		if ((sec < 0) || (fee > me.getAdena()))
		{
			// The planner limits fees to the adena: with what the bot has there is no fast road.
			return fee > me.getAdena() ? "не хватает адены на телепорт (нужно ~" + fee + ", у меня " + me.getAdena() + ")" : "не знаю дороги туда";
		}
		if (sec > MEET_MAX_S)
		{
			return "не успею за 10 минут (дорога ~" + ((sec + 59) / 60) + " мин)";
		}
		return null;
	}

	/** The town the bot reaches fastest (its own nearest one, usually), with the time; null if none within 10 minutes. */
	private int[] closerTown(Player me, int avoid)
	{
		final List<AiData.Town> towns = AiData.getTowns();
		final int[] soe = _bot.escapeArrival();
		int best = -1;
		int bestSec = Integer.MAX_VALUE;
		for (int i = 0; i < towns.size(); i++)
		{
			final AiData.Town t = towns.get(i);
			if ((i == avoid) || (Math.hypot(t.x() - me.getX(), t.y() - me.getY()) > 60000))
			{
				continue;
			}
			final int fee = feeTo(me, t.x(), t.y(), t.z(), soe);
			if ((fee < 0) || (fee > me.getAdena()))
			{
				continue;
			}
			final int sec = etaSeconds(me, t.x(), t.y(), t.z(), soe);
			if ((sec >= 0) && (sec < bestSec))
			{
				best = i;
				bestSec = sec;
			}
		}
		return (best < 0) || (bestSec > MEET_MAX_S) ? null : new int[]
		{
			best,
			bestSec
		};
	}

	/**
	 * Another bot that can come to the town within 10 minutes instead (sells buffs that suit the player / wants buffs and has
	 * money): it whispers the player and keeps the offer as its own talk, so the player's «давай» goes to its model.
	 * @return the bot's name or null
	 */
	private String offerAnotherBot(Player player, int townIndex, boolean sell, boolean songs, boolean consent, String wish)
	{
		final List<String> offered = offerBots(player, townIndex, sell, _bot, 1, songs, consent, wish);
		return offered.isEmpty() ? null : offered.get(0);
	}

	/**
	 * Core 15.11c: a bot that may answer a market line - the eta, the slots of the buyer's profession it gives and their worth (the catalog
	 * priority of a wanted slot, 0.25 for an extra). Core 15.11f: a seller's way to the player (null for a buyer bot - it meets in the town).
	 */
	private record Offer(AiBot bot, int eta, Way way, Set<Slot> gives, double score)
	{
	}

	/**
	 * Core 08.11: {@link #offerAnotherBot} for up to {@code max} bots (the market answer to a player's shout). Core 15.11: only real
	 * sellers (buffers, dancers - dancers only when songs / dances are asked).
	 * Core 15.11c (15.11 15:17: «WTB Warrior buff» - only Overlord Kaleth 52 answered: no Haste, no Wind Walk at his level; Warcryer Kalis
	 * was 64 000 away and not asked): the seller who covers most of the buyer's profession first, the second one - who adds most of what the
	 * first lacks.
	 * Core 15.11f (15.11 20:11-20:26: Prophet Orard said «прилетай ко мне: Hunters Village», went off with his party to Oren and never came;
	 * «WTB Baf na voina» at the Oren gatekeeper - «NO bot can come now» five times: buffers in a party / ASSIST / on a trip / over 120 000
	 * away did not count; user: "buffers should give live players priority and come to them themselves, always - SoE to town, then the
	 * gatekeepers to where he waits"): a seller of any distance comes to the player - in a hunting party, on a trip, in a deal with a bot
	 * (dropped), without the 5% limit; not in a raid / siege / PvP / event or a deal with another player. A nearer one wins a tie (each
	 * 4 minutes of the road cost one point of the set).
	 */
	static List<String> offerBots(Player player, int townIndex, boolean sell, AiBot exclude, int max, boolean songs, boolean consent, String wish)
	{
		final AiData.Town town = AiData.getTowns().get(townIndex);
		final Profile pr = profileOf(player);
		final List<Offer> found = new ArrayList<>();
		for (AiBot other : AiBotManager.getInstance().getBots())
		{
			final Player o = other.getPlayer();
			if ((other == exclude) || (o == null) || !other.isSpawned() || (o.getLevel() < (sell ? MIN_LEVEL : BUYER_MIN_LEVEL)) || AiCompanion.serving(other))
			{
				continue; // Companion (09.12, owner quiz): on service she is no buff seller or buyer of the market. ADR-0086: buyers from 10.
			}
			final AiBuffs ob = other.getBuffs();
			if (sell)
			{
				// Core 15.11: real sellers only - a dancer / singer only when songs / dances are asked (Core 15.11f: «WTB songi» - only
				// Swordsingers, «денсы» - only Bladedancers). Core 15.11f: free for a live player - see freeForPlayer.
				if (!sellsBuffs(o) || (isDancer(o) && !(songs && singsAsked(o, wish))) || !ob.freeForPlayer(o, player.getName()))
				{
					continue;
				}
				final List<Skill> main = priceSkills(plan(o, player, true, consent, songs, true, true));
				if (main.size() < (isDancer(o) ? 2 : 3))
				{
					continue;
				}
				final Set<Slot> gives = EnumSet.noneOf(Slot.class);
				double score = 0;
				for (Skill s : main)
				{
					final Slot slot = slotOf(s.getId());
					if (slot != null)
					{
						gives.add(slot);
						score += pr.wants().contains(slot) ? slot.buff().prio() : 0.25;
					}
				}
				final Way way = o.calculateDistance3D(player) <= 1500 ? new Way(0, "") : ob.wayTo(o, player.getX(), player.getY(), player.getZ());
				if (way == null)
				{
					continue; // No road to him at all (the planner knows teleports, SoE, /unstuck).
				}
				found.add(new Offer(other, way.sec(), way, gives, score));
				continue;
			}
			if (Math.hypot(town.x() - o.getX(), town.y() - o.getY()) > AiBuffsWhy.BUYER_RANGE)
			{
				continue;
			}
			if ((wanted(o).size() < 2) || (budget(o) < (MIN_PRICE * 5)) || !ob.freeToBuy(o))
			{
				continue;
			}
			final int[] eta = new int[1];
			if (ob.cannotMeet(o, town, eta) != null)
			{
				continue;
			}
			found.add(new Offer(other, eta[0], null, Set.of(), 0));
		}
		found.sort((a, b) -> a.score() != b.score() ? Double.compare(b.score(), a.score()) : Integer.compare(a.eta(), b.eta()));
		final List<Offer> chosen = new ArrayList<>();
		final Set<Slot> covered = EnumSet.noneOf(Slot.class);
		while ((chosen.size() < max) && (chosen.size() < found.size()))
		{
			// The first: the best set; the next: who adds most to what the chosen ones give (then the best set, then the nearest).
			// Core 15.11f: a seller's road counts - 4 minutes of it cost one point (a full set an hour away loses to a near one).
			Offer next = null;
			double nextAdds = -Double.MAX_VALUE;
			for (Offer f : found)
			{
				if (chosen.contains(f))
				{
					continue;
				}
				double adds = 0;
				for (Slot slot : f.gives())
				{
					if (!covered.contains(slot) && pr.wants().contains(slot))
					{
						adds += slot.buff().prio();
					}
				}
				adds -= sell ? f.eta() / 240.0 : 0;
				if (adds > nextAdds)
				{
					next = f;
					nextAdds = adds;
				}
			}
			chosen.add(next);
			covered.addAll(next.gives());
		}
		final List<String> names = new ArrayList<>();
		for (int i = 0; i < chosen.size(); i++)
		{
			// The first seller names the second one as the one who adds what he lacks (they whisper the player both).
			final Offer c = chosen.get(i);
			final Offer partner = (i == 0) && (chosen.size() > 1) ? chosen.get(1) : null;
			names.add(offerFrom(c.bot(), c.eta(), c.way(), player, townIndex, sell, songs, consent, wish, partner == null ? null : partner.bot().getName() + " (" + className(partner.bot().getPlayer()) + ")", partner == null ? Set.of() : partner.gives()));
		}
		return names;
	}

	/**
	 * One bot whispers the player its offer (level, full-set price, meeting) and keeps it as its own talk. Core 15.11c: the set of his
	 * profession and what of it this bot lacks («нет у меня: Haste, Wind Walk - добавит Orard (Prophet)»). Core 15.11f: a seller comes to
	 * the player («приду к тебе сам: SoE в Town of Oren -> ГК: Hunters Village, ~4 мин»).
	 * @param way a seller's road to the player (null for a buyer bot)
	 * @param partner the second seller of the same answer, or null
	 * @param partnerGives the slots the partner gives
	 */
	private static String offerFrom(AiBot best, int bestSec, Way way, Player player, int townIndex, boolean sell, boolean songs, boolean consent, String wish, String partner, Set<Slot> partnerGives)
	{
		final Player o = best.getPlayer();
		final boolean here = o.calculateDistance3D(player) <= 1500;
		final String townName = AiKb.townName(townIndex);
		final Talk t = best.getBuffs().talk(player.getName(), sell);
		t.wish(wish);
		t.songs |= songs;
		if (consent)
		{
			t.consent = Boolean.TRUE;
		}
		t.town = here || sell ? "" : townName; // Core 15.11f: a seller comes to the player himself (no town, no spot).
		final String text;
		String lack = "";
		if (sell)
		{
			final SetPlan plan = plan(o, player, true, true, t.songs, true, true);
			final List<Skill> main = priceSkills(plan);
			t.list = names(main);
			final boolean clanmate = AiClanLife.freeBuffs(o, player); // Core 18.11d (user quiz 18.11 #2): a live clanmate - free, like a bot.
			t.ask = clanmate ? 0 : Math.max(MIN_PRICE, round50(listPrice(main, o.getLevel(), greedOf(best)) * AiClanLife.discount(o, player))); // Core 18.11c
			t.floor = clanmate ? 0 : round50(t.ask * (0.55 + (greedOf(best) * 0.35)));
			boolean partnerHelps = false;
			for (Slot slot : plan.missing())
			{
				partnerHelps |= partnerGives.contains(slot);
			}
			final String where = here || (way == null) ? "бафну прямо тут" : way.come();
			text = whoAmI(o) + ": " + setWords(plan) + " - " + (clanmate ? "бесплатно, ты из клана" : t.ask + " адены") + ", " + where + ". Ок?" + (needsParty(main) ? " (кину пати)" : "");
			lack = missingWords(plan.missing(), o, partnerHelps ? partner : null);
			if (AiDebugLog.on(best.getName()))
			{
				AiDebugLog.log(best.getName(), "BUFFS", "offer to " + player.getName() + " (" + className(player) + ", set of " + plan.profile().role() + "): " + describe(plan));
			}
		}
		else
		{
			final List<Buff> w = wanted(o);
			t.list = buffNames(w, 6);
			t.max = Math.min(budget(o), round50(fairPrice(w, o.getLevel()) * (0.6 + ((1 - greedOf(best)) * 0.5))));
			t.offer = round50(t.max * 0.7);
			text = (here ? "куплю твои бафы прямо тут" : "могу я купить твои бафы: буду в " + townName + " через ~" + ((bestSec + 59) / 60) + " мин") + ", дам " + t.offer + " адены за " + t.list + ". Ок?";
		}
		AiSocial.whisper(o, player, text);
		if (!lack.isEmpty())
		{
			AiSocial.whisper(o, player, lack); // Core 15.11c: what of his set this seller lacks - a line of its own.
		}
		best.event("buffs", "предложил " + player.getName() + (sell ? " бафы - приду к нему сам" : " встречу в " + townName) + ": " + text + (lack.isEmpty() ? "" : " " + lack));
		return best.getName();
	}

	/** The model chose sell_buffs / buy_buffs for a player's line: haggle a round, or agree and start the meeting. */
	PlayerDeal startPlayerDeal(AiGoals.Step step)
	{
		final boolean sell = step.action() == AiGoals.Action.SELL_BUFFS;
		final PlayerDeal pd = new PlayerDeal(step, sell);
		final Player me = _bot.getPlayer();
		final Player player = _bot.findPlayer(step.player());
		if ((me == null) || (player == null))
		{
			return pd.finish(false, step.player() + " не в игре");
		}
		// Core 08.11: a step recognized by code (AiBuffs.DIRECT) - the bot answers the player itself, in plain words with the price.
		final boolean direct = step.reporter() == DIRECT;
		final PlayerDeal running = _playerDeal;
		if ((running != null) && !running.player.equalsIgnoreCase(step.player()))
		{
			final int min = (int) Math.max(1, (PLAYER_DEAL_MAX_MS - (System.currentTimeMillis() - running.created)) / 60000);
			if (direct)
			{
				AiSocial.whisper(me, player, "сейчас занят - бафаю " + running.player + ", освобожусь минут через " + min);
			}
			return pd.finish(false, "уже занят сделкой с " + running.player + " - освобожусь минут через " + min);
		}
		if (running != null)
		{
			// Core 16.11e: his money of the old deal is not lost - the ledger keeps it quietly and the new agreement counts it.
			running.quietDebt = true;
			running.fail("договорились заново");
			running.close();
			_playerDeal = null;
		}
		if (sell && _bot.getCombat().isGroupBusy())
		{
			// Core 15.11f: the only things a live buyer waits for - a raid, a siege, an event, a PvP fight (the user's rule since 30.10).
			final String busy = "сейчас " + _bot.getCombat().busyText() + " - освобожусь и напишу";
			if (direct)
			{
				AiSocial.whisper(me, player, busy);
			}
			return pd.finish(false, busy);
		}
		if ((step.reporter() == DEBT_REFUND) || (step.reporter() == DEBT_BUFF))
		{
			return startDebtDeal(step, pd, me, player); // Core 16.11e: «1) верну деньги» / «2) набафаю на N».
		}
		final Talk t = talk(player.getName(), sell);
		t.direct |= direct;
		if (sell && isDancer(me) && direct)
		{
			t.songs = true; // Core 15.11: a Bladedancer / Swordsinger the player wrote to sells its dances / songs.
		}
		final int townIndex = townOf(step.target());
		if (townIndex >= 0)
		{
			t.town = AiKb.townName(townIndex);
		}
		final double greed = greedOf(_bot);
		final int named = Math.max(0, step.count());
		if (t.agreed < 0)
		{
			if (sell)
			{
				final boolean sameParty = me.isInParty() && (me.getParty() == player.getParty());
				final SetPlan plan = plan(me, player, true, true, t.songs, true, true);
				final List<Skill> main = priceSkills(plan);
				if (dbg())
				{
					dbg("set for " + player.getName() + " (" + className(player) + ", set of " + plan.profile().role() + "): " + describe(plan));
				}
				if (main.isEmpty())
				{
					// Core 08.11: honest answer and the bots that can (08.11: Aran was a Dark Mage of level 20 without Might / Shield).
					final String why = !isSeller(me) ? "я не баффер - бафов для других у меня нет" : "у тебя уже есть всё, что я умею для " + plan.profile().role() + (plan.missing().isEmpty() ? "" : "; " + missingWords(plan.missing(), me, null));
					final int near = nearestTown(player.getX(), player.getY());
					final List<String> others = near < 0 ? List.of() : offerBots(player, near, true, _bot, MARKET_OFFERS, t.songs, Boolean.TRUE.equals(t.consent), t.wish);
					final String tail = others.isEmpty() ? ". Других бафферов поблизости сейчас нет" : ". Но " + String.join(" и ", others) + (others.size() > 1 ? " могут" : " может") + " - тебе написали";
					if (direct)
					{
						AiSocial.whisper(me, player, why + tail);
					}
					return pd.finish(false, why + tail);
				}
				t.list = names(main);
				final int affinity = _bot.getPersona().affinity(player.getName());
				if (sameParty || (affinity >= 60) || AiClanLife.freeBuffs(me, player)) // Core 18.11d: a live clanmate - free.
				{
					t.agreed = 0;
				}
				else
				{
					if (t.ask <= 0)
					{
						t.ask = listPrice(main, me.getLevel(), greed);
						if (affinity >= 30)
						{
							t.ask = round50(t.ask * 0.7);
						}
						t.floor = Math.max(MIN_PRICE, round50(t.ask * (FLOOR_BASE + (greed * FLOOR_GREED))));
					}
					if (named == 0)
					{
						if (direct)
						{
							// Core 16.11e: the order of payment in the price line - after the buffs, or first for a buyer who did not pay last time.
							final Debt his = debt(_bot.getName(), player.getName(), false);
							AiSocial.whisper(me, player, whoAmI(me) + ": " + setWords(plan) + " - " + t.ask + " адены, " + whereWords(me, player, t) + (his != null ? ". деньги вперёд - с прошлого раза ты долж" + (player.getAppearance().isFemale() ? "на " : "ен ") + his.amount() : ", плата после бафа") + ". Ок? (или назови свою цену)" + (needsParty(main) ? " Для чантов/сонгов кину пати." : ""));
							if (!plan.missing().isEmpty())
							{
								AiSocial.whisper(me, player, missingWords(plan.missing(), me, null)); // Core 15.11c: a line of its own.
							}
						}
						return pd.finish(true, "назвал цену " + player.getName() + ": " + setWords(plan) + (plan.missing().isEmpty() ? "" : " (" + missingWords(plan.missing(), me, null) + ")") + " за " + t.ask + " адены (можно поторговаться), " + whereWords(me, player, t));
					}
					t.offer = named;
					if (named >= t.ask)
					{
						t.agreed = named;
					}
					else
					{
						t.round++;
						if ((named >= t.floor) && ((t.round >= 2) || (named >= (t.ask * 0.85))))
						{
							t.agreed = named;
						}
						else if (t.round >= 3)
						{
							if (direct)
							{
								AiSocial.whisper(me, player, "последняя цена " + t.ask + " за фулл баф, дешевле не могу");
							}
							return pd.finish(true, "торг с " + player.getName() + ": последняя цена " + t.ask + " адены за фулл баф (он предлагал " + named + "), дешевле не продам");
						}
						else
						{
							t.ask = Math.max(t.floor, round50(t.ask - ((t.ask - named) * (0.35 + ((1 - greed) * 0.3)))));
							if (direct)
							{
								AiSocial.whisper(me, player, named + " мало. давай " + t.ask + " за фулл баф");
							}
							return pd.finish(true, "торг с " + player.getName() + ": он предложил " + named + ", ты уступаешь до " + t.ask + " адены за фулл баф");
						}
					}
				}
			}
			else
			{
				final List<Buff> w = wanted(me);
				if (w.isEmpty())
				{
					if (direct)
					{
						AiSocial.whisper(me, player, "спасибо, мне сейчас бафы не нужны - всё есть");
					}
					return pd.finish(false, "мне бафы сейчас не нужны - всё есть");
				}
				t.list = buffNames(w, 6);
				if (t.max <= 0)
				{
					t.max = Math.min(budget(me), round50(fairPrice(w, me.getLevel()) * (0.6 + ((1 - greed) * 0.5))));
					t.offer = round50(t.max * (0.55 + ((1 - greed) * 0.2)));
				}
				if (t.max < MIN_PRICE)
				{
					if (direct)
					{
						AiSocial.whisper(me, player, "денег на бафы сейчас нет, извини");
					}
					return pd.finish(false, "денег на бафы нет (у меня " + me.getAdena() + " адены, это на банки и телепорты)");
				}
				if (named == 0)
				{
					if (direct)
					{
						AiSocial.whisper(me, player, "дам " + t.offer + " адены за " + t.list + ". Ок?");
					}
					return pd.finish(true, "предложил " + player.getName() + " " + t.offer + " адены за бафы (" + t.list + ")" + (t.town.isEmpty() ? "" : ", встреча в " + t.town));
				}
				t.ask = named;
				if (named <= t.offer)
				{
					t.agreed = named;
				}
				else
				{
					t.round++;
					if ((named <= t.max) && ((t.round >= 2) || (named <= (t.offer * 1.15))))
					{
						t.agreed = named;
					}
					else if (t.round >= 3)
					{
						if (direct)
						{
							AiSocial.whisper(me, player, "больше " + t.offer + " не дам, извини");
						}
						return pd.finish(true, "торг с " + player.getName() + ": больше " + t.offer + " адены за бафы не дам (он просит " + named + ")");
					}
					else
					{
						t.offer = Math.min(t.max, round50(t.offer + ((named - t.offer) * 0.4)));
						if (direct)
						{
							AiSocial.whisper(me, player, "дорого. могу " + t.offer);
						}
						return pd.finish(true, "торг с " + player.getName() + ": он просит " + named + ", ты поднимаешь до " + t.offer + " адены за бафы");
					}
				}
			}
		}
		// Agreed: where and when.
		pd.price = t.agreed;
		pd.list = t.list;
		pd.songs = t.songs;
		pd.consent = t.consent;
		pd.wish = t.wish;
		if (sell)
		{
			// Core 16.11e (user: "first the buffs, then the money"): a buyer who did not pay last time pays first.
			pd.prepay = (pd.price > 0) && (debt(_bot.getName(), player.getName(), false) != null);
		}
		if (sell && (_deal != null))
		{
			// Core 15.11f (user: "live players first"): a sale to a bot is dropped for a live buyer.
			end(_deal, State.FAILED, "позвал живой игрок " + player.getName());
		}
		if ((townIndex < 0) && t.town.isEmpty() && (me.calculateDistance3D(player) <= 1500))
		{
			pd.meetHere();
			_playerDeal = pd;
			final String held = takeHeld(pd, player);
			if (sell)
			{
				sellStart();
			}
			AiSocial.whisper(me, player, (pd.price > 0 ? "договорились, " + pd.price + "." + held + " " : "ок, бесплатно. ") + (sell ? (pd.prepay && (pd.paid < pd.price) ? "в прошлый раз ты не заплатил - кидай трейд, потом бафну" : pd.price > pd.paid ? "стой рядом, бафаю - заплатишь после" : "стой рядом, бафаю") : "бафай, я рядом"));
			return pd;
		}
		if (sell && (townIndex < 0) && t.town.isEmpty())
		{
			// Core 15.11f (user 15.11 evening: "buffers come to the live player themselves, always - SoE to town and then the chain of
			// gatekeepers to where he waits"): the seller goes to the player (where he is now - he may move, the road follows him).
			final Way way = wayTo(me, player.getX(), player.getY(), player.getZ());
			if (way == null)
			{
				final String why = "не нашёл дороги к тебе - ни пешком, ни телепортами. назови город - прилечу туда";
				if (direct)
				{
					AiSocial.whisper(me, player, why);
				}
				return pd.finish(false, why);
			}
			pd.comeTo(way);
			_playerDeal = pd;
			sellStart();
			final String held = takeHeld(pd, player);
			AiSocial.whisper(me, player, "договорились" + (pd.price > 0 ? ", " + pd.price + " адены" + (pd.prepay ? " вперёд" : " после бафа") : "") + "." + held + " " + way.come() + ". " + (_bot.getCombat().isFighting() || _bot.isUnderAttack() ? "добью моба и выдвигаюсь. " : "") + "жди, где стоишь - если улетишь, найду");
			_bot.event("buffs", "договорился с " + player.getName() + " продать бафы за " + pd.price + " - иду к нему (" + way.come() + ")");
			return pd;
		}
		int index = townIndex >= 0 ? townIndex : AiKb.findTown(t.town);
		if (index < 0)
		{
			index = nearestTown(player.getX(), player.getY()); // No town named: the one nearest to the player.
		}
		if (index < 0)
		{
			if (direct)
			{
				AiSocial.whisper(me, player, "где встретимся? назови город");
			}
			return pd.finish(false, "не понял, где встретиться - назови город");
		}
		final AiData.Town town = AiData.getTowns().get(index);
		final int[] eta = new int[1];
		String reason = cannotMeet(me, town, eta);
		if (sell && (reason != null) && reason.startsWith("не успею"))
		{
			reason = null; // Core 15.11f: a seller flies to the town the player named however long it takes (he was told the time).
		}
		if (reason != null)
		{
			final StringBuilder sb = new StringBuilder("договорились о цене (" + pd.price + "), но в " + AiKb.townName(index) + " " + reason);
			final int[] closer = closerTown(me, index);
			if (closer != null)
			{
				sb.append(". Могу в ").append(AiKb.townName(closer[0])).append(" через ~").append((closer[1] + 59) / 60).append(" мин");
			}
			else if (sell)
			{
				sb.append(". Могу прийти к тебе сам - напиши «ок»");
			}
			else
			{
				sb.append(". Могу встретиться там, где я сейчас");
				final String here = townNear(me);
				if (!here.isEmpty())
				{
					sb.append(" (").append(here).append(")");
				}
			}
			final String other = offerAnotherBot(player, index, sell, t.songs, Boolean.TRUE.equals(t.consent), t.wish);
			if (other != null)
			{
				sb.append(". Но ").append(other).append(sell ? " тоже может - он тебе написал" : " успеет в " + AiKb.townName(index) + " - он тебе написал");
			}
			t.town = "";
			if (direct)
			{
				AiSocial.whisper(me, player, sb.toString().replace("договорились о цене", "по цене ок"));
			}
			return pd.finish(false, sb.toString());
		}
		t.town = AiKb.townName(index);
		pd.meetAt(index, eta[0]);
		_playerDeal = pd;
		if (sell)
		{
			sellStart();
		}
		final String held = takeHeld(pd, player);
		AiSocial.whisper(me, player, "договорились" + (pd.price > 0 ? ", " + pd.price + " адены" + (!sell ? "" : pd.prepay ? " вперёд" : " после бафа") : "") + "." + held + " буду в " + t.town + " у телепортиста через ~" + Math.max(1, (eta[0] + 59) / 60) + " мин");
		_bot.event("buffs", "договорился с " + player.getName() + (sell ? " продать бафы" : " купить бафы") + " за " + pd.price + ", встреча в " + t.town + " через ~" + Math.max(1, (eta[0] + 59) / 60) + " мин");
		return pd;
	}

	/** Core 16.11e: the bot's debt to the buyer moves into the sale that starts now (counted as paid); the words for him ("" - none). */
	private String takeHeld(PlayerDeal pd, Player player)
	{
		final Debt mine = pd.sell ? debt(_bot.getName(), player.getName(), true) : null;
		if (mine == null)
		{
			return "";
		}
		settle(_bot.getName(), player.getName(), true, mine.amount());
		pd.paid += mine.amount();
		_debtJob = null;
		return " твои " + mine.amount() + " у меня - засчитаю" + (mine.amount() > pd.price ? ", лишнее верну" : "") + ".";
	}

	/**
	 * Core 15.11: the meeting in words for the price line («бафну прямо тут» / «встреча в Гиране»); Core 15.11f: else the seller comes -
	 * «приду к тебе сам: SoE в Town of Oren -> ГК: Hunters Village, ~4 мин».
	 */
	private String whereWords(Player me, Player player, Talk t)
	{
		if (t.town.isEmpty() && (me.calculateDistance3D(player) <= 1500))
		{
			return "бафну прямо тут";
		}
		if (!t.town.isEmpty())
		{
			return "встреча в " + t.town;
		}
		final Way way = wayTo(me, player.getX(), player.getY(), player.getZ());
		return way == null ? "дороги к тебе не вижу - назови город, прилечу" : way.come();
	}

	/**
	 * Hook H4: a player's trade gave the bot adena - payment for the deal? Core 16.11e: without a deal with him - the debt he has with
	 * this bot (buffed, did not pay) is paid off first.
	 */
	boolean onPaid(Player from, String gift)
	{
		if ((from == null) || (gift == null))
		{
			return false;
		}
		final Matcher m = ADENA.matcher(gift);
		if (!m.find())
		{
			return false;
		}
		final int sum = Integer.parseInt(m.group(1));
		final PlayerDeal pd = _playerDeal;
		if ((pd != null) && pd.sell && pd.player.equalsIgnoreCase(from.getName()) && (pd.status == AiErrand.Status.RUNNING))
		{
			pd.paid += sum;
			if (dbg())
			{
				dbg("PAID by " + from.getName() + ": " + sum + " (paid " + pd.paid + " of " + pd.price + ", state " + pd.state + ")");
			}
			return true;
		}
		final Debt d = debt(_bot.getName(), from.getName(), false);
		if (d == null)
		{
			return false;
		}
		final int left = settle(_bot.getName(), from.getName(), false, sum);
		final Player me = _bot.getPlayer();
		if (me != null)
		{
			AiSocial.whisper(me, from, left > 0 ? "спасибо, по долгу за бафы осталось " + left : "долг за бафы закрыт, спасибо" + (sum > d.amount() ? " (лишние " + (sum - d.amount()) + " - считаю подарком)" : ""));
		}
		_bot.event("buffs", from.getName() + " отдал долг за бафы: " + Math.min(sum, d.amount()) + (left > 0 ? ", ещё должен " + left : ", рассчитались"));
		_bot.getPersona().adjust(from.getName(), 3, 8, left > 0 ? null : "вернул долг за бафы");
		return true;
	}

	private static final Pattern ADENA = Pattern.compile("(\\d+) Adena");

	enum PState
	{
		TRAVEL,
		WAIT,
		MEET,
		/** Core 15.11: the buyer is invited to the seller's party (chants, Pa'agrio, songs, dances). */
		PARTY,
		CAST,
		/** Core 15.11: "Berserker Spirit too? yes / no". */
		ASK,
		BUFFED,
		/** Core 16.11e: the buffs are cast - the buyer pays for the ones that landed (the overpaid part goes back). */
		PAY,
		/** Core 16.11e: the buyer's money goes back - the bot walks up to him and trades it (a debt refund, «верни деньги», a failed sale). */
		REFUND
	}

	/** Core 15.11: a sale party invitation is answered within this; then the buffs without a party are cast. */
	static final long PARTY_WAIT_MS = 45_000;
	/** Core 15.11: the consent question waits this long. */
	static final long ASK_WAIT_MS = 60_000;

	/** A deal with a player: travel to the town, wait, take the money and cast - or get buffed and pay. */
	final class PlayerDeal
	{
		final AiGoals.Step step;
		final boolean sell;
		final String player;
		final long created = System.currentTimeMillis();
		int price;
		int paid;
		String list = "";
		PState state;
		AiErrand.Status status = AiErrand.Status.RUNNING;
		String result = "";
		AiErrand errand;
		int town = -1;
		long stateAt = System.currentTimeMillis();
		long told;
		List<Skill> skills;
		int cast;
		int tries;
		long castAt;
		final Set<Integer> got = new HashSet<>();
		final Set<Integer> before = new HashSet<>();
		boolean primed;
		long lastGot;
		/** Core 15.11: songs / dances in the deal, the consent answer (null = not asked yet), the sale party, the invite sent. */
		boolean songs;
		Boolean consent;
		boolean tempParty;
		long invitedAt;
		int invites;
		boolean consentDone;
		/** Core 15.11d: what he wrote about the deal (choices named in advance) and the question put to him now (null = none). */
		String wish = "";
		volatile Question q;
		/** Core 15.11f: the seller goes to the player himself (wherever he is); the road told last and when the bot waits for a fight. */
		boolean toPlayer;
		Way way;
		long fightTold;
		int roadTries;
		/**
		 * Core 16.11e (user: "first the buffs, then the money"): the priced buffs of the cast (the set and the Greater choice - not the consent
		 * extras) and how many of them landed; the buyer pays the price share of the landed ones ({@link #earnedNow}).
		 */
		int pricedCount;
		int landed;
		final Set<Integer> extra = new HashSet<>();
		/** Core 16.11e: «у меня всего N» - the set is cut to N (0 = the agreed set); in PAY - he pays this much and owes the rest. */
		int budget;
		/** Core 16.11e: the weight of the Greater Might / Shield asked about and not cast yet (part of the agreed price). */
		double greaterW;
		int payCap;
		/** Core 16.11e: the buyer did not pay last time - the money first (the old order); a debt settled by this deal; only the refund. */
		boolean prepay;
		boolean fromDebt;
		boolean refundOnly;
		/** Core 16.11e: why the money goes back (REFUND); the buyer said he has no more; the ledger is written (once, in close). */
		String refundWhy;
		boolean refundOk;
		boolean admitted;
		boolean settled;
		/** Core 16.11e: the deal is replaced by a new one with him - his money waits in the ledger without the «1 / 2» question. */
		boolean quietDebt;
		/** Core 16.11e: paid when PAY began (a thank-you only for money that came after the buffs), given back, the road to him for it. */
		int paidAtPay;
		int refunded;
		AiErrand refundRoad;

		PlayerDeal(AiGoals.Step step, boolean sell)
		{
			this.step = step;
			this.sell = sell;
			player = step.player();
		}

		/** Core 16.11e: the buyer's money that bought the landed buffs (0 before the cast and for a refund). */
		int earnedNow()
		{
			if (refundOnly || (pricedCount <= 0) || (landed <= 0))
			{
				return 0;
			}
			return landed >= pricedCount ? price : Math.min(price, round50((price * landed) / (double) pricedCount));
		}

		/** Core 16.11e: the money goes back now (REFUND walks up to him), or the deal just ends - nothing of his to return. */
		void refundOrFinish(String why)
		{
			if (paid > earnedNow())
			{
				refundWhy = why;
				state = PState.REFUND;
				stateAt = System.currentTimeMillis();
				told = 0;
				return;
			}
			finish(false, why);
		}

		/** Core 16.11e: the buffs not cast yet are cut so the whole sale fits the sum (the cast ones stay). */
		String cutTo(int sum)
		{
			if ((skills == null) || skills.isEmpty())
			{
				budget = sum;
				return null;
			}
			final List<Skill> priced = new ArrayList<>();
			for (Skill s : skills)
			{
				if (!extra.contains(s.getId()))
				{
					priced.add(s);
				}
			}
			final int forced = Math.min(cast, priced.size());
			double pw = 0;
			for (Skill s : priced)
			{
				pw += weight(s);
			}
			// The agreed price covers the Greater choice still asked about - the part for these buffs is their share of it.
			final int agreedHere = (greaterW > 0) && (pw > 0) ? round50((price * pw) / (pw + greaterW)) : price;
			final Fit fit = fit(priced, forced, agreedHere, sum);
			if (fit.skills().size() >= priced.size())
			{
				return "на " + sum + " и так влезает всё, что кидаю";
			}
			final List<Skill> keep = new ArrayList<>(fit.skills());
			for (Skill s : skills)
			{
				if (extra.contains(s.getId()))
				{
					keep.add(s);
				}
			}
			skills = keep;
			if (!consentDone && (q != null))
			{
				q = null; // The Greater Might / Shield question is dropped - it does not fit the sum.
				greaterW = 0;
			}
			pricedCount = fit.skills().size();
			price = fit.price();
			budget = sum;
			return "ок, на " + sum + ": " + names(fit.skills()) + " - " + price + " адены";
		}

		/** Core 16.11e: «верни деньги» - what is not worked off goes back now; the landed buffs stay paid. */
		String askRefund(Player me)
		{
			final int value = earnedNow();
			if (paid <= 0)
			{
				if ((state == PState.PAY) || (landed > 0))
				{
					return "ты ещё ничего не платил - за то, что легло, с тебя " + (value - paid);
				}
				finish(false, player + " передумал - сделка отменена, денег он не платил");
				return "ок, отменяю - ты ничего не платил";
			}
			if (paid <= value)
			{
				return "за то, что уже легло, деньги мои (" + value + ") - возвращать нечего";
			}
			if (state == PState.REFUND)
			{
				return "уже несу " + (paid - value);
			}
			refundOrFinish(player + " попросил деньги назад");
			return "ок, верну " + (paid - value) + (value > 0 ? " (за то, что уже легло, " + value + " оставляю)" : "") + " - не уходи";
		}

		/** Core 16.11e: «нет больше денег» - after the buffs he owes the rest; prepaid in part - buffs for what he paid; before - asks the sum. */
		String noMoney()
		{
			if (state == PState.PAY)
			{
				admitted = true;
				final int due = earnedNow() - paid;
				finish(true, "бафнул " + player + " - заплатил " + paid + ", остальное (" + Math.max(0, due) + ") за ним");
				return paid > 0 ? "ладно, " + paid + " взял" + _bot.getPersona().g("", "а") + ", " + due + " за тобой - отдашь, когда будут" : "ладно, " + due + " за тобой - отдашь, когда будут";
			}
			if (prepay && (paid > 0) && (paid < price) && (skills == null))
			{
				budget = paid;
				return "ок, бафну на " + paid + " - что влезет";
			}
			if (prepay && (paid <= 0))
			{
				return "в прошлый раз ты не заплатил - теперь только вперёд. сколько есть? напиши сумму - бафну на неё";
			}
			return "сколько есть? напиши сумму - бафну на неё";
		}

		PlayerDeal finish(boolean ok, String text)
		{
			status = ok ? AiErrand.Status.DONE : AiErrand.Status.FAILED;
			result = text;
			return this;
		}

		void fail(String why)
		{
			if (status == AiErrand.Status.RUNNING)
			{
				finish(false, "сделка с " + player + " отменена: " + why);
			}
		}

		void meetHere()
		{
			state = PState.MEET;
			stateAt = System.currentTimeMillis();
		}

		/** Core 15.11f: to the player himself - the errand follows him (a new road every tick: he may fly elsewhere). */
		void comeTo(Way road)
		{
			toPlayer = true;
			way = road;
			errand = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, player);
			state = PState.TRAVEL;
			stateAt = System.currentTimeMillis();
			_bot.setHunting(false);
			_bot.stand();
		}

		void meetAt(int index, int eta)
		{
			town = index;
			final AiKb.Npc gk = AiKb.getNpc(AiData.getTowns().get(index).gk());
			errand = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, gk == null ? AiKb.townName(index) : gk.name());
			state = PState.TRAVEL;
			stateAt = System.currentTimeMillis();
			_bot.setHunting(false);
			_bot.stand();
		}

		/** Core 15.11d: puts a question to the buyer (his answer comes through {@link AiBuffs#consentAnswer}). */
		void ask(Player me, Player p, Question question)
		{
			q = question;
			AiSocial.whisper(me, p, question.text);
			if (AiDebugLog.on(_bot.getName()))
			{
				AiDebugLog.log(_bot.getName(), "BUFFS", "asked " + player + ": " + question.text);
			}
		}

		String result()
		{
			return result;
		}

		String describe()
		{
			return (refundOnly ? "возвращаю деньги " + player : (sell ? "продаю бафы " : "покупаю бафы у ") + player + " за " + price) + (town >= 0 ? " в " + AiKb.townName(town) : toPlayer ? ", иду к нему сам" : "") + ", " + state + (paid > 0 ? ", оплачено " + paid : "") + (sell && (pricedCount > 0) ? ", легло " + landed + " из " + pricedCount : "") + (budget > 0 ? ", на сумму " + budget : "");
		}

		/** Ticked by AiGoals (3 s); casting goes on here too (a cast takes 1-4 s). */
		AiErrand.Status tick()
		{
			if (status != AiErrand.Status.RUNNING)
			{
				close();
				return status;
			}
			try
			{
				step();
			}
			catch (Exception e)
			{
				finish(false, "сделка с " + player + " сорвалась: ошибка " + e);
			}
			if (status != AiErrand.Status.RUNNING)
			{
				close();
			}
			return status;
		}

		/**
		 * Core 16.11e (15.11 23:24: AnnaFrey logged out with 40 000 paid to Orard, the deal ended «вышел из игры» and the money was spent at
		 * once): what a sale leaves unsettled goes to the ledger - his money not worked off is a debt of the bot (kept aside, offered back at
		 * his next login), the landed buffs he did not pay for are his debt (he pays first next time).
		 */
		private void settle()
		{
			if (!sell || settled)
			{
				return;
			}
			settled = true;
			final int value = earnedNow();
			if (paid > value)
			{
				final int sum = paid - value;
				owe(_bot.getName(), player, sum, true, (fromDebt ? "долг не вернул" : "заплатил " + paid + ", бафов легло на " + value) + " (" + result + ")");
				_bot.event("buffs", "должен вернуть " + player + " " + sum + " адены: " + (fromDebt ? "не смог отдать" : "заплатил за бафы, а бафнуть не вышло") + " - верну или набафаю, как он скажет");
				if (AiDebugLog.on(_bot.getName()))
				{
					AiDebugLog.log(_bot.getName(), "BUFFS", "DEBT bot owes " + player + " " + sum + " (paid " + paid + ", worked " + value + "): " + result);
				}
				final Player p = _bot.findPlayer(player);
				final Debt d = debt(_bot.getName(), player, true);
				if ((p != null) && (d != null) && !fromDebt && !quietDebt)
				{
					askDebt(p, d); // He is still in the game: the choice now, not at his next login (a failed debt deal waits for his word).
				}
			}
			else if (value > paid)
			{
				final int sum = value - paid;
				owe(_bot.getName(), player, sum, false, "бафнул на " + value + ", заплатил " + paid);
				_bot.event("buffs", player + " должен мне " + sum + " адены за бафы" + (admitted ? " - сказал, что денег больше нет" : " - не заплатил"));
				_bot.getPersona().adjust(player, admitted ? -2 : -8, admitted ? -4 : -15, admitted ? null : "не заплатил за бафы " + sum + " адены");
				if (AiDebugLog.on(_bot.getName()))
				{
					AiDebugLog.log(_bot.getName(), "BUFFS", "DEBT " + player + " owes " + sum + " (worked " + value + ", paid " + paid + "): " + result);
				}
			}
		}

		/** The end of the deal: the sale party is let go, the selling time is counted, the talk is forgotten. */
		void close()
		{
			settle();
			if (tempParty)
			{
				tempParty = false;
				final Player me = _bot.getPlayer();
				final Player p = _bot.findPlayer(player);
				if ((me != null) && (p != null) && me.isInParty() && (me.getParty() == p.getParty()))
				{
					final Player leader = me.getParty().getLeader();
					if (leader == me)
					{
						AiSocial.expel(me, p);
					}
					else if (AiBotManager.getInstance().isBot(leader))
					{
						AiSocial.expel(leader, p);
					}
				}
			}
			if (_playerDeal == this)
			{
				_playerDeal = null;
				_talks.remove(player.toLowerCase(Locale.ROOT)); // AiGoals.finish journals and reports the result.
				if (sell)
				{
					sellEnd();
				}
			}
		}

		private void step()
		{
			final Player me = _bot.getPlayer();
			final Player p = _bot.findPlayer(player);
			final long now = System.currentTimeMillis();
			if (me == null)
			{
				finish(false, "сделка сорвалась");
				return;
			}
			if (p == null)
			{
				// Core 16.11e: what is not settled goes to the ledger in close() - his money is offered back at his next login.
				final int value = earnedNow();
				finish(false, player + " вышел из игры" + (paid > value ? " - его " + (paid - value) + " адены за мной (верну или набафаю, когда зайдёт)" : value > paid ? ", не заплатив " + (value - paid) + " за бафы" : " - сделка отменена"));
				return;
			}
			if (((now - created) > PLAYER_DEAL_MAX_MS) && (state != PState.REFUND) && (state != PState.PAY))
			{
				refundOrFinish(player + " так и не появился - сделка отменена");
				return;
			}
			switch (state)
			{
				case TRAVEL:
				{
					if (toPlayer)
					{
						// Core 15.11f: to the player himself - after the fight (not run away from a mob on him), near = the meeting.
						if (_bot.getCombat().isFighting() || _bot.isUnderAttack())
						{
							if ((now - fightTold) > 120_000)
							{
								fightTold = now;
								AiSocial.whisper(me, p, "добиваю моба - и сразу к тебе");
							}
							return;
						}
						if (me.calculateDistance3D(p) <= 1500)
						{
							state = PState.MEET;
							stateAt = now;
							return;
						}
					}
					final AiErrand.Status s = errand.tick();
					if (s == AiErrand.Status.RUNNING)
					{
						return;
					}
					if (s == AiErrand.Status.FAILED)
					{
						if (toPlayer && (roadTries++ < 3))
						{
							errand = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, player); // He moved / a gatekeeper was busy: a new road.
							return;
						}
						AiSocial.whisper(me, p, toPlayer ? "не смог до тебя добраться (" + errand.result() + "), сорян - назови город, прилечу туда" : "не смог добраться до " + AiKb.townName(town) + ", сорян");
						finish(false, "не добрался до " + (toPlayer ? player : AiKb.townName(town)) + ": " + errand.result());
						return;
					}
					if (toPlayer)
					{
						state = PState.MEET; // Next to him (the errand ends within 200).
						stateAt = now;
						return;
					}
					state = PState.WAIT;
					stateAt = now;
					AiSocial.whisper(me, p, "я в " + AiKb.townName(town) + " у телепортиста, жду 10 минут");
					return;
				}
				case WAIT:
				{
					final double d = me.calculateDistance3D(p);
					if (d <= 1500)
					{
						state = PState.MEET;
						stateAt = now;
						return;
					}
					if ((now - stateAt) > MEET_WAIT_MS)
					{
						AiSocial.whisper(me, p, "не дождался, ухожу");
						finish(false, "ждал " + player + " в " + AiKb.townName(town) + " 10 минут - не пришёл");
					}
					return;
				}
				case MEET:
				{
					if (!sell && !primed)
					{
						primed = true; // His buffs from before the meeting are not the deal.
						for (BuffInfo info : me.getEffectList().getEffects())
						{
							if ((info.getEffector() == p) && (info.getSkill() != null))
							{
								before.add(info.getSkill().getId());
							}
						}
					}
					final double d = me.calculateDistance3D(p);
					if (d > 2500)
					{
						if (toPlayer)
						{
							// Core 15.11f: he flew off before the trade - the seller follows him.
							errand = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, player);
							state = PState.TRAVEL;
							stateAt = now;
							return;
						}
						state = town >= 0 ? PState.WAIT : PState.MEET;
						if (town < 0)
						{
							finish(false, player + " ушёл далеко - сделка отменена");
						}
						return;
					}
					if (d > TRADE_DISTANCE)
					{
						final AiMove.Result r = _bot.getMove().goBeside(p, TRADE_DISTANCE - 10, "подходит к " + player + " (сделка)"); // Owner 28.12: its own place beside him, not into him.
						if (r == AiMove.Result.BLOCKED)
						{
							finish(false, "не смог подойти к " + player);
						}
						return;
					}
					_bot.halt();
					if (sell)
					{
						if (refundOnly || (refundWhy != null))
						{
							state = PState.REFUND; // Core 16.11e: a debt refund - next to him now, the trade.
							stateAt = now;
							told = 0;
							return;
						}
						// Core 16.11e (user: "first the buffs, then the money"): the cast starts at once; only a buyer who did not pay last
						// time pays first (the old order) - the agreed price, or the sum he named («у меня всего N»).
						final int need = budget > 0 ? Math.min(budget, price) : price;
						if (prepay && (paid < need))
						{
							if ((now - told) > 60_000)
							{
								told = now;
								AiSocial.whisper(me, p, paid > 0 ? "не хватает " + (need - paid) + " адены, докинь трейдом (или скажи «кидай» - бафну на " + paid + ")" : "в прошлый раз ты не заплатил - теперь деньги вперёд: кидай трейд, " + need + " адены");
							}
							if ((now - stateAt) > 300_000)
							{
								refundOrFinish(player + " так и не заплатил вперёд - ушёл");
							}
							return;
						}
						final SetPlan plan = plan(me, p, true, false, songs, true, true);
						skills = new ArrayList<>(plan.skills());
						if (AiDebugLog.on(_bot.getName()))
						{
							AiDebugLog.log(_bot.getName(), "BUFFS", "cast plan for " + player + " (" + className(p) + ", set of " + plan.profile().role() + "): " + AiBuffs.describe(plan) + (budget > 0 ? ", budget " + budget : "") + ", price " + price + ", paid " + paid);
						}
						// Core 15.11d: Greater Might or Greater Shield - named in his request, or asked now (he answers while the rest is cast).
						Ask greater = null;
						for (Ask a : plan.asks())
						{
							if (!a.choice().consent)
							{
								greater = a;
							}
						}
						if (skills.isEmpty() && (greater == null))
						{
							AiSocial.whisper(me, p, "у тебя уже есть всё, что я умею" + (paid > 0 ? " - деньги верну" : ""));
							refundOrFinish("у " + player + " уже есть все мои бафы - нечего кастовать");
							return;
						}
						if (budget > 0)
						{
							// Core 16.11e (15.11 23:20 «u menya vsego 40000»): the set cut to his sum, in the set's order; the price - the share.
							final List<Skill> priced = new ArrayList<>(skills);
							final Skill greaterOne = greater == null ? null : greater.usual() != null ? greater.usual() : greater.options().get(0);
							if (greaterOne != null)
							{
								priced.add(greaterOne);
							}
							final Fit fit = fit(priced, 0, price, budget);
							if (fit.skills().isEmpty())
							{
								AiSocial.whisper(me, p, "на " + budget + " ни один мой баф не выйдет" + (paid > 0 ? " - деньги верну" : ""));
								refundOrFinish("на " + budget + " адены у " + player + " не вышло ни одного бафа");
								return;
							}
							if (fit.skills().size() < priced.size())
							{
								if ((greaterOne != null) && !fit.skills().contains(greaterOne))
								{
									greater = null;
								}
								skills = new ArrayList<>(fit.skills());
								skills.remove(greaterOne);
								price = fit.price();
								AiSocial.whisper(me, p, "на " + budget + ": " + names(fit.skills()) + " - " + price + " адены");
							}
						}
						pricedCount = skills.size() + (greater != null ? 1 : 0);
						boolean partyFor = needsParty(skills);
						if (greater != null)
						{
							final List<Skill> wished = named(wish.toLowerCase(Locale.ROOT), greater.options(), false);
							if (!wished.isEmpty())
							{
								skills.add(wished.get(0));
							}
							else
							{
								ask(me, p, greaterQuestion(greater, plan.profile()));
								greaterW = weight(greater.usual() != null ? greater.usual() : greater.options().get(0));
							}
							partyFor |= needsParty(greater.options());
						}
						final boolean inMine = me.isInParty() && (me.getParty() == p.getParty());
						state = partyFor && !inMine ? PState.PARTY : PState.CAST;
						stateAt = now;
						return;
					}
					// Buying: watch the buffs he puts on the bot (not the ones it had from him before the meeting).
					for (BuffInfo info : me.getEffectList().getEffects())
					{
						if ((info.getEffector() != p) || (info.getSkill() == null) || info.getSkill().isDebuff())
						{
							continue;
						}
						if (!before.contains(info.getSkill().getId()) && got.add(info.getSkill().getId()))
						{
							lastGot = now;
						}
					}
					if ((now - told) > 90_000)
					{
						told = now;
						AiSocial.whisper(me, p, got.isEmpty() ? "я тут, бафай" : "ещё что-то будет?");
					}
					if (!got.isEmpty() && ((now - lastGot) > 20_000))
					{
						state = PState.BUFFED;
						return;
					}
					if (got.isEmpty() && ((now - stateAt) > 300_000))
					{
						finish(false, player + " так и не бафнул - ушёл");
					}
					return;
				}
				case PARTY:
				{
					// Core 15.11 (user: "BD and SWS must invite to a party to dance"; 15.11: Kalus answered "I am not a buffer"): chants,
					// Pa'agrio, songs and dances reach only party members - the buyer is invited (by the bot, or by the bot leading its party).
					if (me.isInParty() && (me.getParty() == p.getParty()))
					{
						state = PState.CAST;
						stateAt = now;
						return;
					}
					if ((now - stateAt) > PARTY_WAIT_MS)
					{
						skills = new ArrayList<>(skills);
						skills.removeIf(AiBuffs::needsParty);
						AiSocial.whisper(me, p, skills.isEmpty() && (q == null) ? "без пати не выйдет - мои бафы только на пати" : "пати так и не принял - кину то, что без пати");
						if (skills.isEmpty() && (q == null))
						{
							refundOrFinish(player + " не вступил в пати - без неё мои бафы не кинуть");
							return;
						}
						state = PState.CAST;
						stateAt = now;
						return;
					}
					if ((invites < 2) && ((now - invitedAt) > 20_000))
					{
						invites++;
						invitedAt = now;
						final Player inviter = !me.isInParty() || me.getParty().isLeader(me) ? me : me.getParty().getLeader();
						final String why = (inviter != me) && !AiBotManager.getInstance().isBot(inviter) ? "лидер моей пати - не бот" : AiSocial.invite(inviter, p);
						if (why == null)
						{
							tempParty = true;
							AiSocial.whisper(me, p, "кинул" + _bot.getPersona().g("", "а") + " пати - прими, бафну и выкину");
						}
						else if (p.isInParty() && p.getParty().isLeader(p) && !me.isInParty())
						{
							AiSocial.whisper(me, p, "ты в пати - кинь мне приглашение, бафну и выйду");
						}
						else
						{
							AiSocial.whisper(me, p, "не могу кинуть пати (" + why + ") - " + (p.isInParty() ? "выйди из своей пати на минуту" : "подожди"));
						}
					}
					return;
				}
				case CAST:
				{
					if (me.isCastingNow())
					{
						return;
					}
					if (me.calculateDistance3D(p) > CAST_DISTANCE)
					{
						_bot.go(p.getX(), p.getY(), p.getZ(), CAST_DISTANCE - 100, "подходит бафнуть " + player);
						return;
					}
					if (cast >= skills.size())
					{
						// Core 15.11d: a question open - wait for the answer (ASK, up to a minute from the question), then cast what he chose
						// (silence: Greater Might / Shield - the usual one of his profession; the end question - nothing).
						final Question pending = q;
						if (pending != null)
						{
							if ((pending.answer == null) && ((now - pending.at) < ASK_WAIT_MS))
							{
								state = PState.ASK;
								stateAt = now;
								return;
							}
							q = null;
							final List<Skill> chosen = pending.answer != null ? pending.answer : pending.onSilence;
							if (AiDebugLog.on(_bot.getName()))
							{
								AiDebugLog.log(_bot.getName(), "BUFFS", player + " chose " + (chosen.isEmpty() ? "nothing" : names(chosen)) + (pending.answer == null ? " (silence)" : ""));
							}
							if (!chosen.isEmpty())
							{
								skills = new ArrayList<>(skills);
								skills.addAll(chosen);
								if (consentDone)
								{
									for (Skill s : chosen)
									{
										extra.add(s.getId()); // Core 16.11e: the end question's choice - not in the price.
									}
								}
								else
								{
									greaterW = 0; // The Greater choice is in the list now.
								}
								return; // The next ticks cast them.
							}
						}
						// Core 15.11 (user: "before Berserker, the prophecies, Magnus / Victory - ask the buyer, they replace or cut") and Core
						// 15.11d ("always ask what exactly"): the prophecy / Victory / Magnus he chooses and Berserker come last - named in his
						// request, or one question with numbers; silence or «нет» - none.
						if (!consentDone)
						{
							consentDone = true;
							final boolean inParty = me.isInParty() && (me.getParty() == p.getParty());
							final SetPlan more = plan(me, p, inParty, true, songs, true, true);
							final List<Skill> opts = new ArrayList<>();
							Skill usualSpirit = null;
							for (Ask a : more.asks())
							{
								if (a.choice().consent)
								{
									opts.addAll(a.options());
									usualSpirit = a.usual();
								}
							}
							opts.addAll(consentOnes(more.skills()));
							final List<Skill> wished = new ArrayList<>(named(wish.toLowerCase(Locale.ROOT), opts, false));
							if (Boolean.TRUE.equals(consent))
							{
								for (Skill s : consentOnes(more.skills()))
								{
									if (!wished.contains(s))
									{
										wished.add(s);
									}
								}
							}
							if (!wished.isEmpty())
							{
								skills = new ArrayList<>(skills);
								skills.addAll(wished);
								for (Skill s : wished)
								{
									extra.add(s.getId()); // Core 16.11e: consent buffs - not in the price.
								}
								return;
							}
							if (!opts.isEmpty())
							{
								ask(me, p, finalQuestion(opts, usualSpirit));
								state = PState.ASK;
								stateAt = now;
								return;
							}
						}
						// Core 16.11e (user: "first the buffs, then the money"): he pays now - for the buffs that landed; overpaid - back.
						final int value = earnedNow();
						if ((price > 0) && (value <= 0))
						{
							AiSocial.whisper(me, p, "ни один баф не лёг" + (paid > 0 ? " - деньги верну" : " - денег не надо"));
							refundOrFinish("бафы на " + player + " не легли");
							return;
						}
						state = PState.PAY;
						stateAt = now;
						told = now;
						paidAtPay = paid;
						final String what = landed < pricedCount ? " (легло " + landed + " из " + pricedCount + ")" : "";
						if (value > paid)
						{
							AiSocial.whisper(me, p, "готово" + what + ". с тебя " + (value - paid) + " адены - кидай трейд");
						}
						else
						{
							AiSocial.whisper(me, p, pick("готово", "всё, удачи", "держи, готово") + what + (paid > value ? " - лишние " + (paid - value) + " верну, не уходи" : ""));
						}
						return;
					}
					if ((castAt > 0) && ((now - castAt) < 600))
					{
						return;
					}
					final Skill k = skills.get(cast);
					if (AiPetBuffs.isSummonBuff(k.getId()))
					{
						// Core 07.12b: a summon buff - the swap of the bot's pet casts it; no tries are spent while it runs.
						final AiPetBuffs.Step st = needsParty(k) && (!me.isInParty() || (me.getParty() != p.getParty())) ? AiPetBuffs.Step.FAILED : _bot.getPet().buffs().deal(me, k, p, now);
						if (st != AiPetBuffs.Step.WORKING)
						{
							if ((st == AiPetBuffs.Step.LANDED) && !extra.contains(k.getId()))
							{
								landed++;
							}
							cast++;
							tries = 0;
							castAt = 0;
						}
						return;
					}
					if ((tries > 0) && covered(p, k, true))
					{
						if (!extra.contains(k.getId()))
						{
							landed++; // Core 16.11e: a priced buff on him - he pays for it.
						}
						cast++;
						tries = 0;
						castAt = 0;
						return;
					}
					if ((tries >= 2) || (needsParty(k) && (!me.isInParty() || (me.getParty() != p.getParty()))) || !hasReagents(me, k))
					{
						cast++;
						tries = 0;
						castAt = 0;
						return;
					}
					tries++;
					castAt = now;
					_bot.getCombat().castBuff(me, castOnSelf(k) ? me : p, k);
					return;
				}
				case ASK:
				{
					// Core 15.11d: an answer, or a minute of silence - CAST takes what he chose (or the silence choice) and goes on.
					final Question pending = q;
					if ((pending == null) || (pending.answer != null) || ((now - pending.at) > ASK_WAIT_MS))
					{
						state = PState.CAST;
						stateAt = now;
					}
					return;
				}
				case BUFFED:
				{
					final int share = got.size() >= Math.max(1, wantedCount() / 2) ? price : round50((price * got.size()) / (double) Math.max(1, wantedCount()));
					if (share <= 0)
					{
						finish(true, player + " бафнул (" + got.size() + " бафов) - бесплатно, как договорились");
						return;
					}
					if (me.calculateDistance3D(p) > TRADE_DISTANCE)
					{
						_bot.getMove().goBeside(p, TRADE_DISTANCE - 10, "подходит заплатить " + player);
						if ((now - stateAt) > 600_000)
						{
							finish(false, "не смог подойти заплатить " + player);
						}
						return;
					}
					final int given = AiSocial.giveAdena(me, p, Math.min(share, me.getAdena()));
					if (given <= 0)
					{
						if ((now - told) > 30_000)
						{
							told = now;
							AiSocial.whisper(me, p, "трейд не открывается, закрой окна и не двигайся");
						}
						return;
					}
					_bought++;
					_spent += given;
					_bot.getPersona().adjust(player, 3, 2, null);
					AiSocial.whisper(me, p, pick("спасибо!", "спс, держи", "благодарю"));
					finish(true, "купил у " + player + " " + got.size() + " бафов за " + given + " адены");
					return;
				}
				case PAY:
				{
					// Core 16.11e (user: "first the buffs, then the money"): he pays for the buffs that landed (trade -> onPaid); overpaid
					// (fewer landed, a debt bigger than the set) - the rest goes back (REFUND); «нет больше» - noMoney(); silence - his debt.
					final int value = earnedNow();
					final int cap = payCap > 0 ? Math.min(payCap, value) : value;
					if (paid >= cap)
					{
						if (paid > value)
						{
							refundOk = true;
							refundWhy = "бафнул " + player + ": " + names(skills) + ", получил " + value;
							state = PState.REFUND;
							stateAt = now;
							told = 0;
							return;
						}
						if (paid > paidAtPay)
						{
							AiSocial.whisper(me, p, pick("спасибо!", "спс, удачи", "благодарю, удачной охоты"));
						}
						finish(true, "бафнул " + player + ": " + names(skills) + (paid > 0 ? ", получил " + paid + " адены" : " бесплатно") + (value > paid ? ", " + (value - paid) + " за ним" : ""));
						_sold++;
						_earned += paid;
						if (value <= paid)
						{
							_bot.getPersona().adjust(player, 3, 2, null);
						}
						return;
					}
					if ((now - told) > 60_000)
					{
						told = now;
						AiSocial.whisper(me, p, "с тебя " + (cap - paid) + " адены за бафы - кидай трейд" + (me.calculateDistance3D(p) > TRADE_DISTANCE ? " (подойди)" : ""));
					}
					if ((now - stateAt) > PAY_WAIT_MS)
					{
						AiSocial.whisper(me, p, "так и не заплатил - " + (value - paid) + " запишу" + _bot.getPersona().g("", "а") + " на тебя");
						finish(false, player + " не заплатил за бафы (" + (value - paid) + " адены)");
					}
					return;
				}
				case REFUND:
				{
					// Core 16.11e: his money back - the bot walks up to him (a road if he is far) and trades it; what it cannot give stays a debt.
					final int back = paid - earnedNow();
					if (back <= 0)
					{
						finish(refundOk || refundOnly, (refundWhy == null ? "вернул " + player + " деньги" : refundWhy) + (refunded > 0 ? ", вернул " + refunded + " адены" : ""));
						return;
					}
					if ((now - stateAt) > REFUND_MAX_MS)
					{
						AiSocial.whisper(me, p, "не получается до тебя добраться - " + back + " за мной: напиши «верни», когда будешь в городе");
						finish(false, (refundWhy == null ? "" : refundWhy + ": ") + "не смог вернуть " + back + " " + player);
						return;
					}
					final int have = me.getAdena();
					if (have <= 0)
					{
						AiSocial.whisper(me, p, "сейчас у меня ни адены - " + back + " за мной, отдам позже");
						finish(false, (refundWhy == null ? "" : refundWhy + ": ") + "вернуть " + back + " " + player + " нечем");
						return;
					}
					final double d = me.calculateDistance3D(p);
					if (d > 1500)
					{
						if (refundRoad == null)
						{
							refundRoad = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, player);
							AiSocial.whisper(me, p, "иду отдать " + back + " адены - стой, где стоишь");
						}
						final AiErrand.Status s = refundRoad.tick();
						if (s == AiErrand.Status.FAILED)
						{
							refundRoad = null;
							if (roadTries++ >= 3)
							{
								AiSocial.whisper(me, p, "не нашёл дороги к тебе - " + back + " за мной: напиши «верни», когда будешь в городе");
								finish(false, (refundWhy == null ? "" : refundWhy + ": ") + "не нашёл дороги вернуть " + back + " " + player);
							}
						}
						else if (s == AiErrand.Status.DONE)
						{
							refundRoad = null;
						}
						return;
					}
					if (d > TRADE_DISTANCE)
					{
						final AiMove.Result r = _bot.getMove().goBeside(p, TRADE_DISTANCE - 10, "подходит вернуть деньги " + player);
						if (r == AiMove.Result.BLOCKED)
						{
							refundRoad = new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, player); // A wall between them: the road planner.
						}
						return;
					}
					_bot.halt();
					final int given = AiSocial.giveAdena(me, p, Math.min(back, have));
					if (given <= 0)
					{
						if ((now - told) > 30_000)
						{
							told = now;
							AiSocial.whisper(me, p, "отдаю " + back + " трейдом - закрой окна и не двигайся");
						}
						return;
					}
					paid -= given;
					refunded += given;
					final int rest = paid - earnedNow();
					AiSocial.whisper(me, p, "вернул" + _bot.getPersona().g("", "а") + " " + given + (rest > 0 ? ", остальные " + rest + " отдам позже" : ""));
					_bot.event("buffs", "вернул" + _bot.getPersona().g("", "а") + " " + player + " " + given + " адены" + (rest > 0 ? ", ещё должен " + rest : ""));
					if (rest > 0)
					{
						finish(false, (refundWhy == null ? "" : refundWhy + ": ") + "вернул " + given + ", " + rest + " за мной");
					}
					return;
				}
			}
		}

		private int wantedCount()
		{
			return Math.max(1, list.isEmpty() ? 1 : list.split(", ").length);
		}
	}

	// ---------------------------------------------------------------- Core 16.11e: the price share, the buyer's money words

	/** Core 16.11e: the buffs that fit a sum and their price. */
	record Fit(List<Skill> skills, int price)
	{
	}

	/** Core 16.11e: a buff's weight in a set's price - its base price by priority (songs / dances at {@link #SONG_PRICE}). */
	static double weight(Skill s)
	{
		final Buff b = s == null ? null : CATALOG.get(s.getId());
		return b == null ? BASE_PRICE[1] : BASE_PRICE[Math.max(1, Math.min(3, b.prio()))] * (b.songOrDance() ? SONG_PRICE : 1.0);
	}

	/**
	 * Core 16.11e (user: "he could have given buffs for that sum"): the buffs of a set that fit {@code sum} - in the set's order, the
	 * first {@code forced} always (already cast); the price of a part is its weight's share of {@code agreed} (the whole set = agreed).
	 */
	static Fit fit(List<Skill> set, int forced, int agreed, int sum)
	{
		final double[] w = new double[set.size()];
		for (int i = 0; i < w.length; i++)
		{
			w[i] = weight(set.get(i));
		}
		final int[] idx = fitIndices(w, forced, agreed, sum);
		final List<Skill> chosen = new ArrayList<>();
		double part = 0;
		double total = 0;
		for (double x : w)
		{
			total += x;
		}
		for (int i : idx)
		{
			chosen.add(set.get(i));
			part += w[i];
		}
		return new Fit(chosen, chosen.size() >= set.size() ? agreed : sharePrice(part, total, agreed));
	}

	/** Core 16.11e: the indexes chosen by {@link #fit} on plain weights (the harness tests it). */
	static int[] fitIndices(double[] w, int forced, int agreed, int sum)
	{
		double total = 0;
		for (double x : w)
		{
			total += x;
		}
		final List<Integer> chosen = new ArrayList<>();
		double part = 0;
		for (int i = 0; i < w.length; i++)
		{
			if (i < forced)
			{
				chosen.add(i);
				part += w[i];
				continue;
			}
			final double next = part + w[i];
			final int price = (chosen.size() + 1) >= w.length ? agreed : sharePrice(next, total, agreed); // The whole set - the agreed price.
			if (price <= sum)
			{
				chosen.add(i);
				part = next;
			}
		}
		final int[] out = new int[chosen.size()];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = chosen.get(i);
		}
		return out;
	}

	/** Core 16.11e: the price of a part of a set - its share of the agreed price, rounded to 50, at least 50. */
	static int sharePrice(double part, double total, int agreed)
	{
		if ((total <= 0) || (part <= 0))
		{
			return 0;
		}
		return Math.min(agreed, Math.max(50, round50((agreed * part) / total)));
	}

	/**
	 * Core 16.11e (15.11 23:20-23:24: «u menya vsego 40000 smozhesh skidku sdelat'?», «U menya bolshe netu(», «vyshel kidai», «verni den'gi»
	 * - the model answered the first with the full price and the rest with nothing): a money line of the buyer in a running sale.
	 * @return the answer, or {@code null} (not a money line)
	 */
	private String moneyLine(PlayerDeal pd, Player me, Player p, String text)
	{
		final MoneyWord w = moneyWord(text);
		if (w == null)
		{
			return null;
		}
		if (w == MoneyWord.REFUND)
		{
			return pd.askRefund(me);
		}
		if (pd.refundOnly || (pd.state == PState.REFUND))
		{
			return null;
		}
		final int n = money(text.toLowerCase(Locale.ROOT));
		if ((w == MoneyWord.BUDGET) && (pd.price > 0))
		{
			return budgetLine(pd, me, p, n);
		}
		if ((w == MoneyWord.NO_MONEY) || (w == MoneyWord.BUDGET))
		{
			return pd.noMoney();
		}
		if (pd.prepay && (pd.paid > 0) && (pd.paid < pd.price) && (pd.skills == null))
		{
			pd.budget = pd.paid; // GO: «кидай» after a part paid first.
			return "ок, бафну на " + pd.paid + " - что влезет";
		}
		return null;
	}

	/** Core 16.11e: what a buyer's line says about money in a sale. */
	enum MoneyWord
	{
		/** «верни деньги». */
		REFUND,
		/** «у меня всего N», «скидку на N?», «есть только N» - a sum named as all he has. */
		BUDGET,
		/** «больше нету», «нет денег». */
		NO_MONEY,
		/** «кидай», «бафай». */
		GO
	}

	/** Core 16.11e: the money word of a line ({@code null} - none); a sum with «нет больше» is a BUDGET too («больше нет, только 30к»). */
	static MoneyWord moneyWord(String text)
	{
		if (text == null)
		{
			return null;
		}
		final String low = text.toLowerCase(Locale.ROOT);
		if (REFUND_WORD.matcher(low).find())
		{
			return MoneyWord.REFUND;
		}
		final boolean noMoney = NO_MONEY.matcher(low).find();
		if ((money(low) >= MIN_PRICE) && (BUDGET_WORD.matcher(low).find() || noMoney)) // «у меня 300 хп» is not a sum.
		{
			return MoneyWord.BUDGET;
		}
		if (noMoney)
		{
			return MoneyWord.NO_MONEY;
		}
		return GO_WORD.matcher(low).find() ? MoneyWord.GO : null;
	}

	/** Core 16.11e: the answer to «1) верну деньги 2) набафаю» - TRUE refund, FALSE buffs, null not an answer (numbers / «бафай» only fresh). */
	static Boolean debtChoice(String text, boolean fresh)
	{
		if (text == null)
		{
			return null;
		}
		final String low = text.toLowerCase(Locale.ROOT);
		if (REFUND_WORD.matcher(low).find() || (fresh && DEBT_ONE.matcher(low).find()))
		{
			return Boolean.TRUE;
		}
		return fresh && (DEBT_TWO.matcher(low).find() || GO_WORD.matcher(low).find() || BUFF_TALK.matcher(low).find()) ? Boolean.FALSE : null;
	}

	/** Core 16.11e: «у меня всего N» - before the cast the set is cut to N, while casting the rest is cut, after it he pays N and owes the rest. */
	private String budgetLine(PlayerDeal pd, Player me, Player p, int n)
	{
		if (pd.state == PState.PAY)
		{
			final int value = pd.earnedNow();
			if ((pd.paid + n) >= value)
			{
				return "с тебя " + Math.max(0, value - pd.paid) + " - хватает, кидай трейд";
			}
			pd.payCap = pd.paid + n;
			pd.admitted = true;
			return "ладно, кидай " + n + " - остальные " + (value - pd.paid - n) + " за тобой, отдашь потом";
		}
		if (n >= pd.price)
		{
			return "хватает: " + pd.price + " за всё - " + (pd.prepay && (pd.paid < pd.price) ? "кидай трейд" : "бафну, заплатишь после");
		}
		if (pd.skills != null)
		{
			final String words = pd.cutTo(n);
			return words == null ? "ок, на " + n : words;
		}
		// Before the cast: the set he would get for N now (the meeting cuts it again on his buffs of that moment).
		pd.budget = n;
		final SetPlan plan = plan(me, p, true, false, pd.songs, true, true);
		final Fit f = fit(priceSkills(plan), 0, pd.price, n);
		if (f.skills().isEmpty())
		{
			return "скидки нет, а на " + n + " ни один мой баф не выйдет";
		}
		return "скидки нет, но на " + n + " бафну: " + names(f.skills()) + " - " + f.price() + " адены" + (pd.prepay && (pd.paid < f.price()) ? ". деньги вперёд" : ", заплатишь после");
	}

	// ---------------------------------------------------------------- Core 16.11e: debts of a sale (the ledger)

	/**
	 * Core 16.11e: money a sale left unsettled between a bot and a live player. {@code botOwes}: he paid and the buffs were not given (the bot
	 * keeps the sum aside - {@link #owedBy}); else he was buffed and did not pay. {@code gone}: the bot was wiped - he hears it at his login.
	 */
	record Debt(String bot, String player, int amount, boolean botOwes, long since, String why, boolean gone)
	{
	}

	static final Path DEBTS_FILE = Path.of("data", "aibots", "debts.json");
	private static final Map<String, Debt> DEBTS = new ConcurrentHashMap<>();
	private static volatile boolean _debtsLoaded;
	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(AiBuffs.class.getName());

	private static String debtKey(String bot, String player, boolean botOwes)
	{
		return bot.toLowerCase(Locale.ROOT) + "|" + player.toLowerCase(Locale.ROOT) + "|" + (botOwes ? "bot" : "player");
	}

	private static void loadDebts()
	{
		if (_debtsLoaded)
		{
			return;
		}
		synchronized (DEBTS)
		{
			if (_debtsLoaded)
			{
				return;
			}
			_debtsLoaded = true;
			if (!Files.exists(DEBTS_FILE))
			{
				return;
			}
			try
			{
				final Object root = AiData.parseJson(Files.readString(DEBTS_FILE, StandardCharsets.UTF_8));
				for (Object o : AiData.getList(root, "debts"))
				{
					final Debt d = new Debt(AiData.getString(o, "bot", ""), AiData.getString(o, "player", ""), AiData.getInt(o, "amount"), AiData.getBoolean(o, "botOwes", true), (long) AiData.getDouble(o, "since"), AiData.getString(o, "why", ""), AiData.getBoolean(o, "gone", false));
					if (!d.bot().isEmpty() && !d.player().isEmpty() && (d.amount() > 0))
					{
						DEBTS.put(debtKey(d.bot(), d.player(), d.botOwes()), d);
					}
				}
				LOGGER.info("AiBuffs: " + DEBTS.size() + " unsettled buff deal(s) with players (" + DEBTS_FILE + ").");
			}
			catch (Exception e)
			{
				LOGGER.warning("AiBuffs: cannot read " + DEBTS_FILE.toAbsolutePath() + ": " + e);
			}
		}
	}

	private static void saveDebts()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		final List<Object> list = new ArrayList<>();
		for (Debt d : DEBTS.values())
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("bot", d.bot());
			m.put("player", d.player());
			m.put("amount", (double) d.amount());
			m.put("botOwes", d.botOwes());
			m.put("since", (double) d.since());
			m.put("why", d.why() == null ? "" : d.why());
			m.put("gone", d.gone());
			list.add(m);
		}
		root.put("debts", list);
		AiChronicle.writeAtomic(DEBTS_FILE, AiLlm.toJsonText(root));
	}

	/** Core 16.11e: a sum one side owes the other - netted against the other way round first; returns the debt now ({@code null}: none). */
	static Debt owe(String bot, String player, int amount, boolean botOwes, String why)
	{
		if ((bot == null) || (player == null) || (amount <= 0))
		{
			return null;
		}
		loadDebts();
		synchronized (DEBTS)
		{
			int sum = amount;
			final String otherKey = debtKey(bot, player, !botOwes);
			final Debt other = DEBTS.get(otherKey);
			if (other != null)
			{
				if (other.amount() > sum)
				{
					DEBTS.put(otherKey, new Debt(other.bot(), other.player(), other.amount() - sum, other.botOwes(), other.since(), other.why(), other.gone()));
					saveDebts();
					return null;
				}
				DEBTS.remove(otherKey);
				sum -= other.amount();
				if (sum <= 0)
				{
					saveDebts();
					return null;
				}
			}
			final String key = debtKey(bot, player, botOwes);
			final Debt was = DEBTS.get(key);
			final Debt d = new Debt(bot, player, (was == null ? 0 : was.amount()) + sum, botOwes, was == null ? System.currentTimeMillis() : was.since(), why, false);
			DEBTS.put(key, d);
			saveDebts();
			return d;
		}
	}

	/** Core 16.11e: pays off a debt; returns what is left of it (0 - it is gone). */
	static int settle(String bot, String player, boolean botOwes, int amount)
	{
		loadDebts();
		synchronized (DEBTS)
		{
			final String key = debtKey(bot, player, botOwes);
			final Debt d = DEBTS.get(key);
			if (d == null)
			{
				return 0;
			}
			final int left = Math.max(0, d.amount() - Math.max(0, amount));
			if (left <= 0)
			{
				DEBTS.remove(key);
			}
			else
			{
				DEBTS.put(key, new Debt(d.bot(), d.player(), left, d.botOwes(), d.since(), d.why(), d.gone()));
			}
			saveDebts();
			return left;
		}
	}

	static Debt debt(String bot, String player, boolean botOwes)
	{
		if ((bot == null) || (player == null))
		{
			return null;
		}
		loadDebts();
		final Debt d = DEBTS.get(debtKey(bot, player, botOwes));
		return (d == null) || d.gone() ? null : d;
	}

	/** Core 16.11e: adena this bot keeps aside for players it owes (the trips do not spend it - AiTrip / AiSocial snapshot). */
	static int owedBy(String bot)
	{
		if (bot == null)
		{
			return 0;
		}
		loadDebts();
		int sum = 0;
		for (Debt d : DEBTS.values())
		{
			if (d.botOwes() && !d.gone() && d.bot().equalsIgnoreCase(bot))
			{
				sum += d.amount();
			}
		}
		return sum;
	}

	static List<Debt> debtsOf(String player)
	{
		loadDebts();
		final List<Debt> out = new ArrayList<>();
		for (Debt d : DEBTS.values())
		{
			if (d.player().equalsIgnoreCase(player))
			{
				out.add(d);
			}
		}
		return out;
	}

	static List<Debt> debtsOfBot(String bot)
	{
		loadDebts();
		final List<Debt> out = new ArrayList<>();
		for (Debt d : DEBTS.values())
		{
			if (d.bot().equalsIgnoreCase(bot) && !d.gone())
			{
				out.add(d);
			}
		}
		return out;
	}

	/** Core 16.11e: the wipe - the debts of these bots to players stay as "gone" (told at the player's login), the players' debts to them go. */
	static void botsGone(Collection<String> bots)
	{
		loadDebts();
		synchronized (DEBTS)
		{
			boolean changed = false;
			for (Map.Entry<String, Debt> e : new ArrayList<>(DEBTS.entrySet()))
			{
				final Debt d = e.getValue();
				boolean wiped = false;
				for (String b : bots)
				{
					wiped |= d.bot().equalsIgnoreCase(b);
				}
				if (!wiped)
				{
					continue;
				}
				changed = true;
				if (d.botOwes())
				{
					DEBTS.put(e.getKey(), new Debt(d.bot(), d.player(), d.amount(), true, d.since(), d.why(), true));
				}
				else
				{
					DEBTS.remove(e.getKey());
				}
			}
			if (changed)
			{
				saveDebts();
			}
		}
	}

	private static void dropDebt(Debt d)
	{
		synchronized (DEBTS)
		{
			DEBTS.remove(debtKey(d.bot(), d.player(), d.botOwes()));
			saveDebts();
		}
	}

	/**
	 * Core 16.11e (user: "if I left before I got the buffs - at my next login the bot offers to give the money back or to buff for the
	 * sum"): a live player entered the world (AiBazaar's login listener, a few seconds later). A bot that owes him asks «1) верну деньги
	 * 2) набафаю на N»; a bot he owes reminds him; a wiped bot's debt is told once and dropped.
	 * @return lines for his system chat (English - the client's system messages)
	 */
	static List<String> onPlayerLogin(Player p)
	{
		final List<String> lines = new ArrayList<>();
		if (p == null)
		{
			return lines;
		}
		for (Debt d : debtsOf(p.getName()))
		{
			if (d.gone())
			{
				if (d.botOwes())
				{
					lines.add(d.bot() + " left the world owing you " + d.amount() + " adena (a buff deal) - it cannot be returned.");
				}
				dropDebt(d);
				continue;
			}
			final AiBot bot = AiBotManager.getInstance().getBot(d.bot());
			final Player bp = bot == null ? null : bot.getPlayer();
			if (bp == null)
			{
				continue; // Not in the world now - it stays in the ledger.
			}
			if (d.botOwes())
			{
				bot.getBuffs().askDebt(p, d);
			}
			else
			{
				AiSocial.whisper(bp, p, "привет. с прошлого раза за бафы ты мне долж" + (p.getAppearance().isFemale() ? "на " : "ен ") + d.amount() + " адены - кинь трейд, когда будем рядом");
			}
		}
		return lines;
	}

	/** Core 16.11e: «1) верну деньги 2) набафаю на N» - the bot owes this player; his answer comes through {@link #debtLine}. */
	void askDebt(Player p, Debt d)
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || (p == null) || (d == null))
		{
			return;
		}
		_debtAsked.put(p.getName().toLowerCase(Locale.ROOT), System.currentTimeMillis());
		AiSocial.whisper(me, p, "у меня твои " + d.amount() + " адены - бафнуть тогда не вышло. как лучше: 1) верну деньги 2) набафаю на " + d.amount() + " - ответь 1 или 2");
		if (dbg())
		{
			dbg("DEBT asked " + p.getName() + ": " + d.amount() + " (" + d.why() + ")");
		}
	}

	/** Core 16.11e: the player chose how the bot settles its debt - it comes to him when free ({@link #debtTick}). */
	private static final class DebtJob
	{
		final String player;
		final boolean refund;
		final long at = System.currentTimeMillis();
		boolean told;

		DebtJob(String player, boolean refund)
		{
			this.player = player;
			this.refund = refund;
		}
	}

	private final Map<String, Long> _debtAsked = new ConcurrentHashMap<>();
	private volatile DebtJob _debtJob;

	/**
	 * Core 16.11e: the player's answer about the bot's debt to him - «1» / «верни» = the money back, «2» / «бафай» = buffs for the sum (the
	 * numbers and «бафай» only within {@value #DEBT_ASK_TTL_MS} ms of the question; «верни деньги» always).
	 * @return {@code true} if answered (no model)
	 */
	boolean debtLine(Player p, String text)
	{
		if ((p == null) || (text == null))
		{
			return false;
		}
		final PlayerDeal pd = _playerDeal;
		if ((pd != null) && pd.player.equalsIgnoreCase(p.getName()) && (pd.status == AiErrand.Status.RUNNING))
		{
			return false; // The running deal answers his lines itself (moneyLine).
		}
		final Debt d = debt(_bot.getName(), p.getName(), true);
		final Player me = _bot.getPlayer();
		if ((d == null) || (me == null))
		{
			return false;
		}
		final String key = p.getName().toLowerCase(Locale.ROOT);
		final Long asked = _debtAsked.get(key);
		final boolean fresh = (asked != null) && ((System.currentTimeMillis() - asked) < DEBT_ASK_TTL_MS);
		final Boolean refund = debtChoice(text, fresh);
		if (refund == null)
		{
			return false;
		}
		_debtAsked.remove(key);
		_debtJob = new DebtJob(p.getName(), refund);
		AiSocial.whisper(me, p, refund ? "ок, верну " + d.amount() + " - иду к тебе" : "ок, бафну на " + d.amount() + " - иду к тебе");
		if (dbg())
		{
			dbg("DEBT answer of " + p.getName() + ": \"" + text + "\" -> " + (refund ? "REFUND " : "BUFFS ") + d.amount());
		}
		return true;
	}

	/** Core 16.11e: the chosen settlement starts when the bot is free for him (not in a raid / siege / another deal) - a deal step. */
	private void debtTick(Player me)
	{
		final DebtJob job = _debtJob;
		if (job == null)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		final Player p = _bot.findPlayer(job.player);
		if ((p == null) || (debt(_bot.getName(), job.player, true) == null) || ((now - job.at) > 1_800_000))
		{
			_debtJob = null; // He left / it is settled / too long: the ledger keeps it, he is asked again at his next login.
			return;
		}
		if ((_playerDeal != null) || !freeForPlayer(me, job.player) || me.isDead() || _bot.isEscaping())
		{
			if (!job.told && ((now - job.at) > 20_000))
			{
				job.told = true;
				AiSocial.whisper(me, p, _bot.getCombat().isGroupBusy() ? "сейчас " + _bot.getCombat().busyText() + " - освобожусь и сразу к тебе" : "закончу дело - и сразу к тебе");
			}
			return;
		}
		_debtJob = null;
		_bot.getGoals().command(List.of(new AiGoals.Step(AiGoals.Action.SELL_BUFFS, job.player, 0, 0, "", job.refund ? DEBT_REFUND : DEBT_BUFF)));
	}

	/** Core 16.11e: «1) верну деньги» / «2) набафаю на N» - the deal that settles the bot's debt to him (it comes to him). */
	private PlayerDeal startDebtDeal(AiGoals.Step step, PlayerDeal pd, Player me, Player player)
	{
		final Debt d = debt(_bot.getName(), player.getName(), true);
		if (d == null)
		{
			return pd.finish(false, "долга перед " + player.getName() + " нет");
		}
		boolean refund = step.reporter() == DEBT_REFUND;
		if (!refund)
		{
			final SetPlan plan = plan(me, player, true, true, false, true, true);
			final List<Skill> main = priceSkills(plan);
			if (main.isEmpty())
			{
				AiSocial.whisper(me, player, "бафать нечего - всё, что я умею, на тебе уже есть. верну деньги");
				refund = true;
			}
			else
			{
				pd.price = listPrice(main, me.getLevel(), greedOf(_bot));
				pd.budget = d.amount() < pd.price ? d.amount() : 0;
				pd.list = names(main);
			}
		}
		pd.refundOnly = refund;
		pd.fromDebt = true;
		// The debt moves into the deal; what the deal does not settle goes back to the ledger (close -> settle).
		settle(_bot.getName(), player.getName(), true, d.amount());
		pd.paid = d.amount();
		if (_deal != null)
		{
			end(_deal, State.FAILED, "долг живому игроку " + player.getName()); // Core 15.11f: a live player first.
		}
		String road = "я рядом";
		if (me.calculateDistance3D(player) <= 1500)
		{
			pd.meetHere();
		}
		else
		{
			final Way way = wayTo(me, player.getX(), player.getY(), player.getZ());
			if (way == null)
			{
				AiSocial.whisper(me, player, "не вижу дороги к тебе - напиши «верни» или «бафай», когда будешь в городе, приду");
				return pd.finish(false, "долг " + player.getName() + ": не нашёл дороги к нему");
			}
			pd.comeTo(way);
			road = way.come();
		}
		_playerDeal = pd;
		if (!refund)
		{
			sellStart();
		}
		AiSocial.whisper(me, player, (refund ? "несу " + d.amount() + " адены" : "иду бафать на " + d.amount() + (pd.budget > 0 ? "" : " (фулл баф " + pd.price + ", лишнее верну)")) + ". " + road);
		_bot.event("buffs", (refund ? "иду вернуть " + player.getName() + " " + d.amount() + " адены" : "иду бафнуть " + player.getName() + " на " + d.amount() + " адены (долг)") + " - " + road);
		return pd;
	}

	// ---------------------------------------------------------------- party buffs (AiCombat)

	/** A party of the player in a few facts. */
	record Party0(boolean in, boolean hasBuffer, boolean hasHealer, int size)
	{
		static Party0 of(Player p)
		{
			if ((p == null) || !p.isInParty())
			{
				return new Party0(false, false, false, 1);
			}
			boolean buffer = false;
			boolean healer = false;
			for (Player m : p.getParty().getMembers())
			{
				if (m != p)
				{
					buffer |= AiGroup.isBuffer(m);
					healer |= AiGroup.heals(m); // ADR-0114: a Prophet too.
				}
			}
			return new Party0(true, buffer, healer, p.getParty().getMemberCount());
		}
	}

	/**
	 * The next buff the caster should put on a party member (within 900, missing or running out), PARTY skills on himself.
	 * MP: keeps 35% for heals when he has a heal.
	 */
	static Cast nextPartyBuff(Player me, boolean hasHeal)
	{
		return nextPartyBuff(me, hasHeal, Set.of());
	}

	/** @param blocked Core 15.11: skills that did not land lately (AiCombat) - not tried now */
	static Cast nextPartyBuff(Player me, boolean hasHeal, Set<Integer> blocked)
	{
		return nextPartyBuff(me, hasHeal, blocked, List.of());
	}

	/**
	 * @param allies Core 27.11e (user 27.11 12:11: "after a death the buffs are renewed quickly to the group members and the allies of the
	 *            siege, no shopping"): players of the same siege side near, buffed after the party
	 */
	static Cast nextPartyBuff(Player me, boolean hasHeal, Set<Integer> blocked, List<Player> allies)
	{
		if ((me == null) || (!me.isInParty() && allies.isEmpty()))
		{
			return null;
		}
		final double mpKeep = hasHeal ? me.getMaxMp() * 0.35 : 0;
		// Core 15.11f (user: "live players first"): a live member of the party is buffed before the bots.
		final List<Player> members = new ArrayList<>(me.isInParty() ? me.getParty().getMembers() : List.of(me));
		// Core 27.11j (user 27.11 20:00 + quiz round 10, "the damage dealers and the healers first, no loops"): the party by need - one who
		// stands nearly naked (risen after a resurrection) first, then the healers, the damage dealers, the tanks, the buffers; a live
		// player before a bot of the same rank; the siege allies after the party, by the same order.
		members.sort(java.util.Comparator.comparingInt(AiBuffs::buffRank).thenComparing(m -> AiBotManager.getInstance().isBot(m)));
		final List<Player> others = new ArrayList<>();
		for (Player a : allies)
		{
			if (!members.contains(a))
			{
				others.add(a);
			}
		}
		others.sort(java.util.Comparator.comparingInt(AiBuffs::buffRank));
		members.addAll(others);
		for (Player m : members)
		{
			if (m.isDead() || (me.calculateDistance3D(m) > 900))
			{
				continue;
			}
			// Core 15.11: songs / dances too (a Bladedancer / Swordsinger in the party dances), the consent buffs only for a bot that takes
			// them (not a tank) - a player in the party gets no Berserker unasked; buffs without their Spirit Ore are skipped (sellable).
			final boolean consent = AiBotManager.getInstance().isBot(m) && botConsents(m);
			// Core 27.11i (the test of 27.11 18:33: Arys cast Dance of the Mystic 37 times, Rusys drank 122 mana potions): a song, dance or
			// chant reaches only the caster's party (PARTY) or its clan (PARTY_CLAN) - a siege ally of another party never gets it, so it is
			// never chosen for him (it was cast "on him" on itself again and again).
			final boolean mate = (m == me) || (me.isInParty() && (m.getParty() == me.getParty()));
			final boolean clanMate = (me.getClanId() > 0) && (m.getClanId() == me.getClanId());
			for (Skill s : sellable(me, m, true, consent, true))
			{
				if (blocked.contains(s.getId()) || me.isSkillDisabled(s) || ((me.getCurrentMp() - s.getMpConsume() - s.getMpInitialConsume()) < mpKeep))
				{
					continue;
				}
				if (!mate && castOnSelf(s) && !((s.getTargetType() == TargetType.PARTY_CLAN) && clanMate))
				{
					continue;
				}
				return new Cast(s, castOnSelf(s) ? me : m);
			}
		}
		// Core 15.11e (user: "buffs for the pet"): then the members' servitors (chants already cover them - only the ONE buffs).
		for (Player m : me.isInParty() ? me.getParty().getMembers() : List.of(me))
		{
			final org.l2jmobius.gameserver.entity.actor.Summon pet = petOf(m);
			if ((pet == null) || (me.calculateDistance3D(pet) > 900))
			{
				continue;
			}
			for (Skill s : petSet(me, pet, false))
			{
				if (blocked.contains(s.getId()) || me.isSkillDisabled(s) || ((me.getCurrentMp() - s.getMpConsume() - s.getMpInitialConsume()) < mpKeep) || !hasReagents(me, s))
				{
					continue;
				}
				return new Cast(s, pet);
			}
		}
		return null;
	}

	/**
	 * ADR-0144 (owner 27.12: "everybody must have every buff, a buff on reuse is waited for, not skipped"): the first buff of mine a
	 * party member near me still lacks - whatever my reuse and MP say now ({@link #nextPartyBuff} skips those: fine in a fight, wrong
	 * for "is the party buffed"). Only a question: nothing is cast.
	 * @return the buff and the member, {@code null} - nobody near lacks a buff of mine
	 */
	static Cast owedPartyBuff(Player me)
	{
		if ((me == null) || me.isDead() || !me.isInParty())
		{
			return null;
		}
		for (Player m : me.getParty().getMembers())
		{
			if (m.isDead() || (me.calculateDistance3D(m) > 900))
			{
				continue;
			}
			final boolean consent = AiBotManager.getInstance().isBot(m) && botConsents(m);
			for (Skill s : sellable(me, m, true, consent, true))
			{
				return new Cast(s, castOnSelf(s) ? me : m);
			}
		}
		return null;
	}

	/** Core 27.11j: a member with fewer buffs than this is "naked" (just risen) - buffed first. */
	private static final int NAKED_BUFFS = 4;

	/** Core 27.11j: the party rebuff's order - 0 nearly naked, 1 healer, 2 damage dealer, 3 tank, 4 buffer. */
	static int buffRank(Player m)
	{
		if (m.getEffectList().getBuffCount() < NAKED_BUFFS)
		{
			return 0;
		}
		return switch (AiTactics.role(m))
		{
			case HEALER -> 1;
			case TANK -> 3;
			case BUFFER -> 4;
			default -> 2;
		};
	}

	// ---------------------------------------------------------------- the model, the panel

	/** For the chat persona: deals and haggles in progress (the model must keep the price the code holds). */
	String promptLine()
	{
		final StringBuilder sb = new StringBuilder();
		final PlayerDeal pd = _playerDeal;
		if (pd != null)
		{
			sb.append("Сделка: ").append(pd.describe()).append(". ");
		}
		final long now = System.currentTimeMillis();
		for (Talk t : _talks.values())
		{
			if ((now - t.at) <= TALK_TTL_MS)
			{
				sb.append("Бафы: ").append(t.describe()).append(t.agreed >= 0 ? "" : t.sell ? " - согласен на твою цену -> sell_buffs count=" + t.ask : " - согласен на твою цену -> buy_buffs count=" + t.offer).append(". ");
			}
		}
		final Deal d = _deal;
		if (d != null)
		{
			sb.append("Сейчас: ").append(d.describe()).append(". ");
		}
		// Core 16.11e: the model knows the money a sale left unsettled (it never promises or denies it on its own - code settles it).
		for (Debt x : debtsOfBot(_bot.getName()))
		{
			sb.append(x.botOwes() ? "Ты долж" + _bot.getPersona().g("ен", "на") + " " + x.player() + " " + x.amount() + " адены (заплатил за бафы, бафнуть не вышло) - вернёшь или набафаешь, как он выберет. " : x.player() + " должен тебе " + x.amount() + " адены за бафы. ");
		}
		return sb.toString().trim();
	}

	String panelLine()
	{
		final StringBuilder sb = new StringBuilder();
		final Player p = _bot.getPlayer();
		if (p != null)
		{
			sb.append("нужно: ").append(buffNames(wanted(p), 5)).append("; бюджет ").append(budget(p)).append(isSeller(p) ? "; продаёт" : "");
		}
		sb.append("; куплено ").append(_bought).append(" (").append(_spent).append("), продано ").append(_sold).append(" (").append(_earned).append(")");
		final Deal d = _deal;
		if (d != null)
		{
			sb.append("; сделка: ").append(d.describe());
		}
		final PlayerDeal pd = _playerDeal;
		if (pd != null)
		{
			sb.append("; с игроком: ").append(pd.describe());
		}
		for (Debt x : debtsOfBot(_bot.getName()))
		{
			sb.append(x.botOwes() ? "; должен " + x.player() + " " + x.amount() : "; " + x.player() + " должен " + x.amount());
		}
		if (!_last.isEmpty())
		{
			sb.append("; последнее: ").append(_last);
		}
		return sb.toString();
	}

	static List<String> panelDeals()
	{
		final List<String> list = new ArrayList<>();
		for (Deal d : DEALS.values())
		{
			list.add(d.describe());
		}
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final PlayerDeal pd = bot.getBuffs()._playerDeal;
			if (pd != null)
			{
				list.add(bot.getName() + ": " + pd.describe());
			}
		}
		return list;
	}
}
