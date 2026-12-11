/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 19.11b (user 19.11 quiz): what the bots do with the Ancient Adena - in this order: 1) the sealed A armor / jewels unsealed at the
 * Blacksmith of Mammon; 2) enchant scrolls (with the Blank Scrolls of the dungeons) and the crystals / gemstones it collects at the
 * Merchant of Mammon; 3) the priest's goods (the winners of the week: Greater Healing Potions); 4) the weapon at the Blacksmith of Mammon
 * (a special ability of the A weapon, an upgrade to a better weapon of its kind). The seal stones it keeps are exchanged for Ancient Adena
 * at its priest when a purchase needs it. The rest goes to the Market: x3 of the Black Marketeer's rate (1 AA = 1 adena), not sold for a
 * day - x1.5; the Black Marketeer itself only when the adena is urgently short. Mammon stands in Giran for good (SevenSignsGuides).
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
	/** Kept on the bot besides the planned purchases. */
	private static final int AA_RESERVE = 20_000;
	/** The adena is "urgently short" below this - the Black Marketeer of Mammon (1 AA = 1 adena). */
	private static final int URGENT_ADENA = 20_000;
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

	/** A purchase of the plan: the line, at which NPC, an "exc" list (the bot's own item goes in), what it is for. */
	record Buy(Line line, int npcId, boolean exc, String what)
	{
	}

	private static volatile Map<Integer, List<Line>> _lists = Map.of();
	private static final Pattern ITEM = Pattern.compile("<item>(.*?)</item>", Pattern.DOTALL);
	private static final Pattern ING = Pattern.compile("<(ingredient|production)\\s+count=\"(\\d+)\"\\s+id=\"(-?\\d+)\"");
	private static final Map<String, Long> NEXT_GIRAN = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Map<String, Long> NEXT_MARKET = new java.util.concurrent.ConcurrentHashMap<>();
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
			LIST_UPGRADE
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
		// 2. Enchant scrolls of its grade (Blank Scrolls in the bag), the crystals / gemstones its craft goal collects.
		final int grade = Math.max(1, Math.min(4, AiBrain.gradeForLevel(me.getLevel())));
		final Set<Integer> wish = bot.getGoals().getWish().items();
		for (Line l : list(LIST_MERCHANT))
		{
			final String name = AiMultisell.name(l.product());
			final boolean scroll = name.startsWith("Scroll: Enchant") && name.contains("(" + AiData.GRADES.get(grade) + "-Grade)");
			if ((scroll || wish.contains(l.product())) && hasAll(me, l))
			{
				out.add(new Buy(l, AiSignsRules.MAMMON_MERCHANT, false, "купить " + name));
			}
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
			if ((need + b.line().aa()) <= (aa + spare))
			{
				affordable.add(b);
				need += b.line().aa();
			}
		}
		final boolean urgent = (me.getAdena() < URGENT_ADENA) && (aa >= 1000);
		if (affordable.isEmpty() && !urgent)
		{
			return null;
		}
		final boolean mammonNeeded = urgent || affordable.stream().anyMatch(b -> b.npcId() > 0);
		final boolean inGiran = AiSocial.findNpc(me, AiSigns.TOWN_RANGE, n -> n.getId() == AiSignsRules.MAMMON_BLACKSMITH) != null;
		final long now = System.currentTimeMillis();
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
		if (urgent)
		{
			job.stops.add(new AiSigns.Stop("Black Marketeer of Mammon", n -> n.getId() == AiSignsRules.MAMMON_MARKETEER, (p, npc) -> blackMarket(p, npc)));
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
			final boolean weaponIn = (worn != null) && b.line().ingredients().containsKey(worn.getId());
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
			int times = 1;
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
				LOGGER.info("AiSignsTrade: " + bot.getName() + " - " + b.what() + (made > 1 ? " x" + made : "") + " at " + npc.getName() + ", AA left " + me.getAncientAdena());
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

	/** The Black Marketeer's own button ("SevenSigns 7 <amount>"): the Ancient Adena for adena 1:1, up to 50 000 adena in the bag. */
	private static String blackMarket(Player me, Npc npc)
	{
		final int amount = Math.min(me.getAncientAdena(), Math.max(0, 50_000 - me.getAdena()));
		if (amount <= 0)
		{
			return null;
		}
		final int before = me.getAdena();
		npc.onBypassFeedback(me, "SevenSigns 7 " + amount);
		final int got = me.getAdena() - before;
		return got > 0 ? "срочно нужна была адена - обменял у Black Marketeer of Mammon " + got + " Ancient Adena на адену" : null;
	}

	// ---------------------------------------------------------------- the Market (AiBot slow tick)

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
		int reserve = AA_RESERVE;
		for (Buy b : plan(bot, me))
		{
			reserve += b.line().aa();
		}
		final int surplus = me.getAncientAdena() - listed - reserve;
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
