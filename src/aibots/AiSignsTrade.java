/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz): what the bots do with the Ancient Adena - in this order: 1) the sealed A armor / jewels unsealed at the
 * Blacksmith of Mammon; 2) enchant scrolls (with the Blank Scrolls of the dungeons) and the crystals / gemstones it collects at the
 * Merchant of Mammon; 3) the priest's goods (the winners of the week: Greater Healing Potions); 4) the weapon at the Blacksmith of Mammon
 * (a special ability of the A weapon, an upgrade to a better weapon of its kind). The seal stones it keeps are exchanged for Ancient Adena
 * at its priest when a purchase needs it. The rest goes to the Market: x3 of the Black Marketeer's rate (1 AA = 1 adena), not sold for a
 * day - x1.5. Mammon stands in Giran for good (SevenSignsGuides).
 * ADR-0101 (owner quiz 23.12): the Merchant of Mammon's whole range for the bot's plan and the Black Marketeer when it pays (the idle AA the
 * Market does not take, a useless special ability taken off for a fitting one) - the rules are AiSignsMammon (logic), this file gives it the
 * facts and makes the purchases; every purchase of the merchant writes "MAMMON buy ... because ...".
 * Body file (CLAUDE.md 2.3): core calls allowed - NPC dialogs, multisell (AiMultisell), the Market (AiBazaar).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.mechanics.multisell.Entry;
import org.l2jmobius.gameserver.mechanics.sevensigns.SevenSigns;

/**
 * The plan ({@link #plan}) is made from the datapack multisells (data/multisell, read at start): what the bot can buy with what it carries,
 * the Ancient Adena aside. A purchase is made at the NPC through its real list ({@link AiMultisell}). {@link #pick} gives AiSigns the town
 * job (a road to Giran first when Mammon is needed and the bot is elsewhere); {@link #marketTick} lists the surplus on the Market.
 */
final class AiSignsTrade
{
	private static final Logger LOGGER = Logger.getLogger(AiSignsTrade.class.getName());

	static final int AA = AiSignsRules.ANCIENT_ADENA;
	static final int LIST_UNSEAL_ARMOR = 311262506;
	/** Core 26.11b: the Blacksmith of Mammon unseals the S armor too (datapack multisell 311262504: 14 pieces, 268 500 - 1 072 500 AA). */
	static final int LIST_UNSEAL_ARMOR_S = 311262504;
	static final int LIST_UNSEAL_JEWEL = 311262507;
	/** Core 06.12c: the S jewels too (datapack multisell 311262505: Sealed Tateossian Earring / Ring / Necklace 6724 / 6725 / 6726 -> 858 / 889 / 920, Ancient Adena). */
	static final int LIST_UNSEAL_JEWEL_S = 311262505;
	static final int LIST_MERCHANT = 311132501;
	static final int LIST_PRIEST = 500;
	static final int LIST_SA_A = 311262510;
	static final int LIST_UPGRADE = 311262511;
	/** The gatekeeper of Giran - the road there when Mammon is needed (AiErrand GO_TO). */
	private static final String GIRAN_GK = "Clarissa";
	private static final long GIRAN_TRIP_GAP_MS = 3 * 60 * 60_000L;
	/** The Market: a lot of this many Ancient Adena at most, x3 the first day, x1.5 after it. */
	private static final int LOT_AA = 50_000;
	private static final int MIN_LOT_AA = 10_000;
	private static final long LOT_CHEAPER_MS = 24 * 60 * 60_000L;
	private static final int MAX_AA_LOTS = 2;
	private static final int GHP_KEEP = 40;

	/** One line of a datapack multisell: the ingredients and the products (id -> count). */
	record Line(int listId, Map<Integer, Integer> ingredients, Map<Integer, Integer> products)
	{
		int aa()
		{
			return ingredients.getOrDefault(AA, 0);
		}

		int product()
		{
			return products.isEmpty() ? 0 : products.keySet().iterator().next();
		}
	}

	/**
	 * A purchase of the plan: the line, at which NPC, an "exc" list (the bot's own item goes in), what it is for; ADR-0101 - how many times
	 * (the line is chosen that often while it can pay) and why (the log line "MAMMON buy ... because ...", empty - not logged so).
	 */
	record Buy(Line line, int npcId, boolean exc, String what, int times, String because)
	{
		Buy(Line line, int npcId, boolean exc, String what)
		{
			this(line, npcId, exc, what, 1, "");
		}

		long aa()
		{
			return (long) line.aa() * times;
		}
	}

	private static volatile Map<Integer, List<Line>> _lists = Map.of();
	private static final Pattern ITEM = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL);
	private static final Pattern ING = Pattern.compile("<(ingredient|production)\\s+count=\"(\\d+)\"\\s+id=\"(-?\\d+)\"");
	private static final Map<String, Long> NEXT_GIRAN = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Map<String, Long> NEXT_MARKET = new java.util.concurrent.ConcurrentHashMap<>();
	/**
	 * Review 23.12: bot -> since when its idle AA stand on the Market unsold (memory). A lot lives 48 h (AiBazaar.LOT_HOURS) and marketTick
	 * posts a new one - the age of a lot never reached the rule's 48 h; this time goes on over the new lots until the idle AA go.
	 */
	private static final Map<String, Long> AA_IDLE_SINCE = new java.util.concurrent.ConcurrentHashMap<>();
	private static final long MARKET_GAP_MS = 10 * 60_000L;

	private AiSignsTrade()
	{
	}

	/**
	 * Core 26.11b: the Sealed piece the Blacksmith of Mammon unseals into this item for Ancient Adena (A armor, S armor, A jewels; Core 06.12c - S jewels) -
	 * 0 = none (AiCraft: a crafted Sealed A / S piece is a way to the item).
	 */
	static int sealedOf(int itemId)
	{
		for (int listId : new int[]
		{
			LIST_UNSEAL_ARMOR,
			LIST_UNSEAL_ARMOR_S,
			LIST_UNSEAL_JEWEL,
			LIST_UNSEAL_JEWEL_S
		})
		{
			for (Line l : list(listId))
			{
				if (l.products().containsKey(itemId))
				{
					return l.ingredients().keySet().stream().filter(id -> id != AA).findFirst().orElse(0);
				}
			}
		}
		return 0;
	}

	/** Core 26.11b: what the Blacksmith of Mammon makes of this Sealed piece (gloves / boots: a variant per armor type). */
	static List<Integer> unsealedFrom(int sealedId)
	{
		final List<Integer> out = new ArrayList<>();
		for (int listId : new int[]
		{
			LIST_UNSEAL_ARMOR,
			LIST_UNSEAL_ARMOR_S,
			LIST_UNSEAL_JEWEL,
			LIST_UNSEAL_JEWEL_S
		})
		{
			for (Line l : list(listId))
			{
				if (l.ingredients().containsKey(sealedId))
				{
					out.addAll(l.products().keySet());
				}
			}
		}
		return out;
	}

	/** Reads the Mammon / priest multisells of the datapack (AiData.loadKb, //aibot reload). */
	static void load()
	{
		final Map<Integer, List<Line>> out = new HashMap<>();
		for (int id : new int[]
		{
			LIST_UNSEAL_ARMOR,
			LIST_UNSEAL_ARMOR_S,
			LIST_UNSEAL_JEWEL,
			LIST_UNSEAL_JEWEL_S,
			LIST_MERCHANT,
			LIST_PRIEST,
			LIST_SA_A,
			LIST_UPGRADE,
			AiSignsMammon.LIST_BLACK_SA
		})
		{
			try
			{
				final String xml = Files.readString(Path.of("data", "multisell", id + ".xml"), StandardCharsets.UTF_8).replaceAll("(?s)<!--.*?-->", "");
				final List<Line> lines = new ArrayList<>();
				final Matcher m = ITEM.matcher(xml);
				while (m.find())
				{
					final Map<Integer, Integer> ing = new LinkedHashMap<>();
					final Map<Integer, Integer> prod = new LinkedHashMap<>();
					final Matcher i = ING.matcher(m.group(1));
					while (i.find())
					{
						(i.group(1).equals("ingredient") ? ing : prod).merge(Integer.parseInt(i.group(3)), Integer.parseInt(i.group(2)), Integer::sum);
					}
					lines.add(new Line(id, ing, prod));
				}
				out.put(id, lines);
			}
			catch (Exception e)
			{
				LOGGER.warning("AiSignsTrade: cannot read data/multisell/" + id + ".xml - " + e.getMessage());
			}
		}
		_lists = out;
		LOGGER.info("AiSignsTrade: " + out.values().stream().mapToInt(List::size).sum() + " Mammon / priest multisell line(s) loaded.");
	}

	private static List<Line> list(int id)
	{
		return _lists.getOrDefault(id, List.of());
	}

	private static int count(Player me, int itemId)
	{
		return me.getInventory().getInventoryItemCount(itemId, -1, false);
	}

	private static boolean hasAll(Player me, Line l)
	{
		for (Map.Entry<Integer, Integer> e : l.ingredients().entrySet())
		{
			if ((e.getKey() != AA) && (count(me, e.getKey()) < e.getValue()))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- the plan (the user's order)

	/**
	 * The word of the gloves / boots variant in the product's name: the armor type of the sealed piece's grade - Core 08.12: of the
	 * variant the bot picked for that grade (AiBrain.Profile.armorFor); without a choice - the role's, as before.
	 */
	private static String variant(AiBrain.Profile profile, int sealedId)
	{
		final AiData.Gear g = AiData.getGear(sealedId);
		final String type = (profile.outfit() == null) || (g == null) ? profile.armor() : profile.armorFor(g.grade());
		final boolean robe = profile.outfit() == null ? profile.mage() : "MAGIC".equals(type);
		return robe ? "robe" : "LIGHT".equals(type) ? "light armor" : "heavy armor";
	}

	/** What the bot would buy now with its Ancient Adena, in the user's order; the AA is not checked here. */
	static List<Buy> plan(AiBot bot, Player me)
	{
		final List<Buy> out = new ArrayList<>();
		final AiBrain.Profile profile = AiSocial.profile(me);
		// 1. Sealed A / S armor (Core 26.11b: S too) and A / S jewels (Core 06.12c: S too) in the bag.
		for (int listId : new int[]
		{
			LIST_UNSEAL_ARMOR,
			LIST_UNSEAL_ARMOR_S,
			LIST_UNSEAL_JEWEL,
			LIST_UNSEAL_JEWEL_S
		})
		{
			final Map<Integer, Line> bySealed = new LinkedHashMap<>();
			for (Line l : list(listId))
			{
				if (!hasAll(me, l))
				{
					continue;
				}
				final int sealed = l.ingredients().keySet().stream().filter(id -> id != AA).findFirst().orElse(0);
				final String variant = variant(profile, sealed);
				final Line known = bySealed.get(sealed);
				final boolean fits = AiMultisell.name(l.product()).toLowerCase(Locale.ROOT).contains(variant);
				if ((known == null) || (fits && !AiMultisell.name(known.product()).toLowerCase(Locale.ROOT).contains(variant)))
				{
					bySealed.put(sealed, l); // Gloves / boots: the variant of the bot's armor.
				}
			}
			for (Line l : bySealed.values())
			{
				out.add(new Buy(l, AiSignsRules.MAMMON_BLACKSMITH, true, "распечатать " + AiMultisell.name(l.product())));
			}
		}
		// 2. ADR-0101: the Merchant of Mammon for the bot's plan - enchant scrolls of the worn grades, the crystals / gemstones of the craft goal
		// and of the crafted shots, a resurrection scroll (AiSignsMammon.merchant; the old name test "(D-Grade)" never matched "(Grade D)").
		for (AiSignsMammon.Pick p : AiSignsMammon.merchant(mammonFacts(bot, me, profile), list(LIST_MERCHANT), AiSignsMammon::adenaPrice))
		{
			out.add(new Buy(p.line(), AiSignsRules.MAMMON_MERCHANT, false, p.what(), p.times(), p.because()));
		}
		// 3. The priest's goods - the winners of the week.
		final SevenSigns ss = SevenSigns.getInstance();
		final int cabal = ss.getPlayerCabal(me.getObjectId());
		if (ss.isSealValidationPeriod() && (cabal != SevenSigns.CABAL_NULL) && (ss.getCabalHighestScore() == cabal) && (me.getLevel() >= AiBrain.GHP_LEVEL) && (count(me, AiBrain.GHP) < GHP_KEEP))
		{
			for (Line l : list(LIST_PRIEST))
			{
				if (l.product() == AiBrain.GHP)
				{
					out.add(new Buy(l, cabal == SevenSigns.CABAL_DAWN ? -SevenSigns.CABAL_DAWN : -SevenSigns.CABAL_DUSK, false, "купить у жреца Greater Healing Potion"));
				}
			}
		}
		// 4. The weapon at the Blacksmith: a special ability of the A weapon, an upgrade to a better one of its kind.
		final Item weapon = me.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if (weapon != null)
		{
			final AiData.Gear g = AiData.getGear(weapon.getId());
			if ((g != null) && (AiData.bestowOf(weapon.getId()) == null))
			{
				for (AiData.Bestow b : AiData.bestowFor(weapon.getId()))
				{
					if (b.mammon() && (count(me, b.crystal()) > 0) && (count(me, b.gem()) >= b.gems()) && (AiCraft.saScore(b.sa(), profile.mage(), "BOW".equals(g.kind()), "DAGGER".equals(g.kind())) > 0))
					{
						for (Line l : list(LIST_SA_A))
						{
							if (l.product() == b.product())
							{
								out.add(new Buy(l, AiSignsRules.MAMMON_BLACKSMITH, true, "вставить SA в " + weapon.getName() + ": " + b.sa()));
							}
						}
					}
				}
			}
			// ADR-0101: a useless special ability off at the Black Marketeer when a fitting one is ready (put in on the next visit, above).
			final Line off = g == null ? null : AiSignsMammon.saSwapLine(list(AiSignsMammon.LIST_BLACK_SA), weapon.getId(), profile.mage(), g.kind(), id -> count(me, id));
			if (off != null)
			{
				out.add(new Buy(off, AiSignsRules.MAMMON_MARKETEER, true, "снять бесполезную SA с " + weapon.getName(), 1, "the special ability of " + weapon.getName() + " is useless for the bot and a fitting one of the Blacksmith of Mammon is ready in the bag"));
			}
			if (g != null)
			{
				Line best = null;
				int bestPrice = g.price();
				for (Line l : list(LIST_UPGRADE))
				{
					final AiData.Gear to = AiData.getGear(l.product());
					if (l.ingredients().containsKey(weapon.getId()) && (to != null) && profile.weapons().contains(to.kind()) && (to.grade() <= AiBrain.gradeForLevel(me.getLevel())) && (to.price() > bestPrice))
					{
						bestPrice = to.price();
						best = l;
					}
				}
				if (best != null)
				{
					out.add(new Buy(best, AiSignsRules.MAMMON_BLACKSMITH, true, "обменять " + weapon.getName() + " на " + AiMultisell.name(best.product())));
				}
			}
		}
		return out;
	}

	/** ADR-0101: the facts of the bot AiSignsMammon decides on - the worn grades, the bag for the merchant's lines, the goal, the shots. */
	private static AiSignsMammon.Bot mammonFacts(AiBot bot, Player me, AiBrain.Profile profile)
	{
		final Item weapon = AiSocial.fightWeapon(me); // ADR-0107: its shots, not those of the old weapon the hand holds in town.
		final Item chest = me.getInventory().getPaperdollItem(Inventory.PAPERDOLL_CHEST);
		final AiData.Gear wg = weapon == null ? null : AiData.getGear(weapon.getId());
		final AiData.Gear cg = chest == null ? null : AiData.getGear(chest.getId());
		final int weaponGrade = wg == null ? 0 : wg.grade();
		final Map<Integer, Integer> bag = new HashMap<>();
		for (Line l : list(LIST_MERCHANT))
		{
			for (int id : l.ingredients().keySet())
			{
				bag.put(id, count(me, id));
			}
			bag.put(l.product(), count(me, l.product()));
		}
		final int[] shot = AiSignsMammon.shotCrystal(profile, weaponGrade);
		final AiBrain.Wish wish = bot.getGoals().getWish();
		return new AiSignsMammon.Bot(me.getLevel(), weaponGrade, cg == null ? 0 : cg.grade(), bag, wish == null ? Map.of() : wish.missing(), shot[0], shot[1], count(me, AiRevive.RES_SCROLL) + count(me, AiRevive.BLESSED_RES_SCROLL));
	}

	/** ADR-1010: the Ancient Adena {@code count} of this gem costs at the Merchant of Mammon, 0 - he has none (or none is wanted). */
	static int gemCost(int item, int count)
	{
		for (Line l : count > 0 ? list(LIST_MERCHANT) : List.<Line> of())
		{
			if ((l.product() == item) && (l.aa() > 0) && (l.ingredients().size() == 1))
			{
				final int each = Math.max(1, l.products().getOrDefault(item, 1));
				return (int) Math.min(Integer.MAX_VALUE, (long) l.aa() * (((count + each) - 1) / each));
			}
		}
		return 0;
	}

	/** ADR-1010 (AiCrystalWork, AiTrip CRAFT_BUY at the Merchant of Mammon): the gems of the goal for the Ancient Adena in the bag. @return pieces bought */
	static int buyGems(AiBot bot, Player me, Npc npc, int item, int count)
	{
		for (Line l : list(LIST_MERCHANT))
		{
			if ((l.product() == item) && (l.aa() > 0) && (l.ingredients().size() == 1))
			{
				final int before = count(me, item);
				final int each = Math.max(1, l.products().getOrDefault(item, 1));
				buyAll(bot, me, npc, List.of(new Buy(l, AiSignsRules.MAMMON_MERCHANT, false, "купить " + AiSupply.name(item), ((count + each) - 1) / each, "the craft goal lacks it")));
				return count(me, item) - before;
			}
		}
		return 0;
	}

	/** The Ancient Adena the stones the bot may exchange are worth (the festival fee of its level stays). */
	static int spareStoneValue(Player me)
	{
		return Math.max(0, AiSigns.stoneValue(me) - AiFestival.stoneReserveValue(me));
	}

	// ---------------------------------------------------------------- the town job

	/** The AA job for AiSigns, or {@code null}. */
	static AiSigns.Job pick(AiBot bot, Player me, int cabal)
	{
		final List<Buy> plan = plan(bot, me);
		final int aa = me.getAncientAdena();
		final int spare = spareStoneValue(me);
		final List<Buy> affordable = new ArrayList<>();
		int need = 0;
		for (Buy b : plan)
		{
			// ADR-0101: a line of many pieces takes as many as the AA left pays for (at least one).
			final int times = AiSignsMammon.fitTimes(b.line().aa(), b.times(), (long) aa + spare - need);
			if (times > 0)
			{
				final Buy fit = times == b.times() ? b : new Buy(b.line(), b.npcId(), b.exc(), b.what(), times, b.because());
				affordable.add(fit);
				need += (int) Math.min(Integer.MAX_VALUE, fit.aa());
			}
		}
		// ADR-0101: the Black Marketeer when it pays - the adena urgently short, or the idle AA the Market does not take.
		int listed = 0;
		final long now = System.currentTimeMillis();
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(me.getObjectId()))
		{
			if ((lot.kind == AiBazaar.Kind.SELL) && (lot.lines.size() == 1) && (lot.lines.get(0).itemId == AA))
			{
				listed += lot.lines.get(0).count;
			}
		}
		final long oldest = aaIdleAge(bot.getName(), listed > 0, (long) aa - need - AiSignsMammon.AA_RESERVE, now); // Review 23.12: not the age of one lot.
		final int sellAa = AiSignsMammon.blackMarket(me.getAdena(), aa, need, listed, oldest);
		if (affordable.isEmpty() && (sellAa <= 0))
		{
			return null;
		}
		final boolean mammonNeeded = (sellAa > 0) || affordable.stream().anyMatch(b -> b.npcId() > 0);
		final boolean inGiran = AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> n.getId() == AiSignsRules.MAMMON_BLACKSMITH) != null;
		final AiSigns.Job job = new AiSigns.Job("потратить Ancient Adena");
		if (mammonNeeded && !inGiran)
		{
			if (now < NEXT_GIRAN.getOrDefault(bot.getName(), 0L))
			{
				affordable.removeIf(b -> b.npcId() > 0); // Mammon next time; the priest's goods now.
				if (affordable.isEmpty())
				{
					return null;
				}
			}
			else
			{
				NEXT_GIRAN.put(bot.getName(), now + GIRAN_TRIP_GAP_MS);
				job.road = GIRAN_GK;
			}
		}
		// The stones first, at the bot's priest, when the Ancient Adena is short.
		final int shortBy = need - aa;
		if ((shortBy > 0) && (cabal != SevenSigns.CABAL_NULL))
		{
			final Set<Integer> mine = cabal == SevenSigns.CABAL_DAWN ? AiSigns.DAWN_PRIESTS : AiSigns.DUSK_PRIESTS;
			job.stops.add(new AiSigns.Stop(cabal == SevenSigns.CABAL_DAWN ? "Priest of Dawn" : "Dusk Priestess", n -> mine.contains(n.getId()), (p, npc) -> exchangeStones(p, npc, shortBy)));
		}
		else if (shortBy > 0)
		{
			final Set<Integer> any = new java.util.HashSet<>(AiSigns.DAWN_PRIESTS);
			any.addAll(AiSigns.DUSK_PRIESTS);
			job.stops.add(new AiSigns.Stop("жрец Семи Печатей", n -> any.contains(n.getId()), (p, npc) -> exchangeStones(p, npc, shortBy)));
		}
		// The purchases, one NPC at a time in the user's order (the same NPC's lines together).
		final Map<Integer, List<Buy>> byNpc = new LinkedHashMap<>();
		for (Buy b : affordable)
		{
			byNpc.computeIfAbsent(b.npcId(), k -> new ArrayList<>()).add(b);
		}
		for (Map.Entry<Integer, List<Buy>> e : byNpc.entrySet())
		{
			final int npcId = e.getKey();
			final List<Buy> buys = e.getValue();
			if (npcId > 0)
			{
				job.stops.add(new AiSigns.Stop(npcName(npcId), n -> n.getId() == npcId, (p, npc) -> buyAll(bot, p, npc, buys)));
			}
			else
			{
				final Set<Integer> priests = npcId == -SevenSigns.CABAL_DAWN ? AiSigns.DAWN_PRIESTS : AiSigns.DUSK_PRIESTS;
				job.stops.add(new AiSigns.Stop("жрец своей стороны", n -> priests.contains(n.getId()), (p, npc) -> buyAll(bot, p, npc, buys)));
			}
		}
		if (sellAa > 0)
		{
			final int lotAa = listed;
			final long lotAge = oldest;
			job.stops.add(new AiSigns.Stop("Black Marketeer of Mammon", n -> n.getId() == AiSignsRules.MAMMON_MARKETEER, (p, npc) -> blackMarket(bot, p, npc, sellAa, lotAa, lotAge)));
		}
		return job.stops.isEmpty() ? null : job;
	}

	private static String npcName(int npcId)
	{
		return switch (npcId)
		{
			case AiSignsRules.MAMMON_MERCHANT -> "Merchant of Mammon";
			case AiSignsRules.MAMMON_BLACKSMITH -> "Blacksmith of Mammon";
			case AiSignsRules.MAMMON_MARKETEER -> "Black Marketeer of Mammon";
			default -> "NPC " + npcId;
		};
	}

	/** The priest's own "exchange the seal stones" button ("SevenSigns 18 <stone> <count>"), red first, the festival reserve kept. */
	private static String exchangeStones(Player me, Npc priest, int aaNeeded)
	{
		int left = Math.min(aaNeeded, spareStoneValue(me));
		final int before = me.getAncientAdena();
		for (int i = 2; (i >= 0) && (left > 0); i--)
		{
			final int use = Math.min(AiSigns.stones(me, i), (int) Math.ceil(left / (double) AiSigns.STONE_VALUE[i]));
			if (use > 0)
			{
				priest.onBypassFeedback(me, "SevenSigns 18 " + AiSigns.STONES[i] + " " + use);
				left -= use * AiSigns.STONE_VALUE[i];
			}
		}
		final int got = me.getAncientAdena() - before;
		return got > 0 ? "обменял печатные камни на " + got + " Ancient Adena" : null;
	}

	/** The NPC's real list, the bot's lines of it, each once while it can pay. */
	private static String buyAll(AiBot bot, Player me, Npc npc, List<Buy> buys)
	{
		final List<String> done = new ArrayList<>();
		for (Buy b : buys)
		{
			// The weapon of a special ability / an upgrade goes in: taken off first like a player does (an equipped item is never taken),
			// the new one put on at once; nothing bought - the old one on again.
			final Item worn = me.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
			final boolean weaponIn = (worn != null) && AiSocial.mayChange(me, worn) && b.line().ingredients().containsKey(worn.getId()); // ADR-0055: not a cursed weapon.
			if (weaponIn)
			{
				me.getInventory().unEquipItemInSlot(Inventory.PAPERDOLL_RHAND);
			}
			final List<Entry> entries = AiMultisell.open(me, npc, b.line().listId(), b.exc());
			final Entry e = AiMultisell.first(me, entries, x -> (AiMultisell.product(x) == b.line().product()) && sameIngredients(x, b.line()));
			if (e == null)
			{
				if (weaponIn)
				{
					me.useEquippableItem(worn, true);
				}
				continue;
			}
			int times = Math.max(1, b.times()); // ADR-0101: the merchant's crystals / gemstones as many as planned.
			if (b.line().listId() == LIST_PRIEST)
			{
				times = Math.max(1, GHP_KEEP - count(me, b.line().product())); // The potions up to the stock.
			}
			int made = 0;
			Item last = null;
			for (int n = 0; n < times; n++)
			{
				final Item got = AiMultisell.choose(me, npc, e);
				if (got == null)
				{
					break;
				}
				last = got;
				made++;
			}
			if (weaponIn)
			{
				final Item back = last != null ? last : worn;
				if ((back != null) && back.isEquipable())
				{
					me.useEquippableItem(back, true);
				}
			}
			if (made > 0)
			{
				done.add(b.what() + (made > 1 ? " x" + made : "") + " (" + (b.line().aa() * made) + " AA)");
				LOGGER.info("AiSignsTrade: " + bot.getName() + (b.because().isEmpty() ? " - " + b.what() + (made > 1 ? " x" + made : "") : " MAMMON buy " + AiSupply.name(b.line().product()) + " x" + made + " because " + b.because()) + " at " + npc.getName() + ", AA left " + me.getAncientAdena());
			}
		}
		return done.isEmpty() ? null : String.join(", ", done);
	}

	private static boolean sameIngredients(Entry e, Line l)
	{
		for (int id : l.ingredients().keySet())
		{
			if (AiMultisell.needs(e, id) <= 0)
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * The Black Marketeer's own button ("SevenSigns 7 <amount>"): the Ancient Adena for adena 1:1 - ADR-0101: the amount of the plan
	 * (AiSignsMammon.blackMarket) and not more than the rule gives now, after the purchases of the visit.
	 */
	private static String blackMarket(AiBot bot, Player me, Npc npc, int planned, int listed, long oldestLot)
	{
		final int adena = me.getAdena();
		final int amount = Math.min(planned, AiSignsMammon.blackMarket(adena, me.getAncientAdena(), 0, listed, oldestLot));
		if (amount <= 0)
		{
			return null;
		}
		npc.onBypassFeedback(me, "SevenSigns 7 " + amount);
		final int got = me.getAdena() - adena;
		if (got <= 0)
		{
			return null;
		}
		LOGGER.info("AiSignsTrade: " + bot.getName() + " MAMMON black market " + got + " AA -> adena because " + AiSignsMammon.blackMarketWhy(adena, got));
		return (adena < AiSignsMammon.URGENT_ADENA ? "срочно нужна была адена - обменял у Black Marketeer of Mammon " : "Ancient Adena лежали без дела, Рынок их не брал - обменял у Black Marketeer of Mammon ") + got + " Ancient Adena на адену";
	}

	// ---------------------------------------------------------------- the Market (AiBot slow tick)

	/**
	 * Review 23.12: how long the bot's idle AA ({@code idle} = AA over the plan and the reserve, the lots included) have stood on the Market
	 * unsold (ms), -1 - not counted: the clock starts with an AA lot up and stops when the idle AA fall under AiSignsMammon.MIN_IDLE_AA.
	 */
	static long aaIdleAge(String bot, boolean lotUp, long idle, long now)
	{
		final String k = bot.toLowerCase(Locale.ROOT);
		if (idle < AiSignsMammon.MIN_IDLE_AA)
		{
			AA_IDLE_SINCE.remove(k);
			return -1;
		}
		final Long since = lotUp ? AA_IDLE_SINCE.computeIfAbsent(k, x -> now) : AA_IDLE_SINCE.get(k);
		return since == null ? -1 : now - since;
	}

	/** User 19.11: the surplus Ancient Adena on the Market - x3 of 1 AA = 1 adena, a day unsold - x1.5. */
	static void marketTick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || (me.getAncientAdena() < MIN_LOT_AA))
		{
			return;
		}
		final long gate = NEXT_MARKET.getOrDefault(bot.getName(), 0L);
		if (System.currentTimeMillis() < gate)
		{
			return;
		}
		NEXT_MARKET.put(bot.getName(), System.currentTimeMillis() + MARKET_GAP_MS);
		int listed = 0;
		final long now = System.currentTimeMillis();
		for (AiBazaar.Lot lot : AiBazaar.lotsOf(me.getObjectId()))
		{
			if ((lot.kind != AiBazaar.Kind.SELL) || lot.perUnit || (lot.lines.size() != 1) || (lot.lines.get(0).itemId != AA))
			{
				continue;
			}
			listed += lot.lines.get(0).count;
			final long cheap = Math.round(lot.lines.get(0).count * 1.5);
			if (((now - lot.created) > LOT_CHEAPER_MS) && (lot.adena > cheap))
			{
				final AiBazaar.Result r = AiBazaar.reprice(me, lot.id, cheap);
				if (r.ok())
				{
					bot.event("market", "Ancient Adena на Рынке не купили за сутки - снизил цену до x1.5: " + lot.lines.get(0).count + " AA за " + cheap + " адены");
				}
			}
		}
		long reserve = AiSignsMammon.AA_RESERVE;
		for (Buy b : plan(bot, me))
		{
			reserve += b.aa();
		}
		aaIdleAge(bot.getName(), listed > 0, me.getAncientAdena() - reserve, now); // Review 23.12: the clock of the idle AA, on every look.
		final int surplus = (int) Math.max(Integer.MIN_VALUE, me.getAncientAdena() - listed - reserve);
		if ((surplus < MIN_LOT_AA) || (AiBazaar.lotsOf(me.getObjectId()).stream().filter(l -> (l.lines.size() == 1) && (l.lines.get(0).itemId == AA)).count() >= MAX_AA_LOTS))
		{
			return;
		}
		final int size = (Math.min(surplus, LOT_AA) / 1000) * 1000;
		final AiBazaar.Line line = new AiBazaar.Line(AA, size, 0, 0, 0);
		final AiBazaar.Result r = AiBazaar.post(me, AiBazaar.Kind.SELL, false, List.of(line), size * 3L, List.of(), null);
		if (r.ok())
		{
			bot.event("market", "выставил на Рынок лишние Ancient Adena: " + size + " AA за " + (size * 3L) + " адены (x3)");
		}
		else if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "SIGNS", "AA lot not posted: " + r.text());
		}
	}
}
