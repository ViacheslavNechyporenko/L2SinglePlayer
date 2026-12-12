/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11j (user 27.11 20:00 + quiz round 10, "once, every bot 61+ now"): the siege test needs the attackers strong - every bot of the
 * server at level 61-75 gets the A grade of its class's role, 76+ the S grade (kb\class_gear.json: the weapon, the whole set, the jewels
 * without the epic ones, the shield of a shield role), its old gear goes to its warehouse; 5 000 shots of the grade (soulshots, blessed
 * spiritshots for the mages), 2 000 arrows of the grade for a bow, 500 Greater CP Potions. Once per bot ({@code data\aibots\gear_gift.json}).
 * Logic file: items and the warehouse through the core's inventory calls.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.BodyPart;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;

/**
 * The one-time gear gift (ARCHITECTURE 18zt): {@link #init} at the start (AiBotManager, after the bots are restored) - the server's bots go
 * on the list at the first start after the build; {@link #spawned} for a listed bot that comes in later. A bot below 61 when its turn
 * comes is crossed off without a gift (the user's "61+ now").
 */
final class AiGearGift
{
	private static final Logger LOGGER = Logger.getLogger(AiGearGift.class.getName());

	static final int MIN_LEVEL = 61;
	static final int S_LEVEL = 76;
	static final int SHOTS = 5000;
	static final int ARROWS = 2000;
	static final int CP_POTIONS = 500;
	/** Greater CP Potion (Interlude). */
	static final int GREATER_CP = 5592;
	private static final int SOULSHOT_A = 1466;
	private static final int SOULSHOT_S = 1467;
	private static final int BSPS_A = 3951;
	private static final int BSPS_S = 3952;
	private static final int ARROW_A = 1344; // Mithril Arrow
	private static final int ARROW_S = 1345; // Shining Arrow
	/**
	 * The epic jewels in the plans' jewel lists - never given (Antharas, Valakas, Baium, Zaken, Queen Ant, Orfen, Core, Frintezza). Core 06.12c
	 * (owner quiz 06.12): never a craft goal either (AiCraft), worth more than any jewel of their grade (AiBrain.score) - bought on the Market.
	 */
	static final Set<Integer> EPIC = Set.of(6656, 6657, 6658, 6659, 6660, 6661, 6662, 8191);
	/** The slots emptied into the warehouse (the gift dresses them anew); underwear, cloak, hair and face stay. */
	private static final int[] SLOTS =
	{
		Inventory.PAPERDOLL_RHAND,
		Inventory.PAPERDOLL_LHAND,
		Inventory.PAPERDOLL_CHEST,
		Inventory.PAPERDOLL_LEGS,
		Inventory.PAPERDOLL_HEAD,
		Inventory.PAPERDOLL_GLOVES,
		Inventory.PAPERDOLL_FEET,
		Inventory.PAPERDOLL_NECK,
		Inventory.PAPERDOLL_LEAR,
		Inventory.PAPERDOLL_REAR,
		Inventory.PAPERDOLL_LFINGER,
		Inventory.PAPERDOLL_RFINGER
	};

	private static final Path FILE = Path.of("data", "aibots", "gear_gift.json");
	private static final Pattern LIST = Pattern.compile("\"(pending|given)\"\\s*:\\s*\\[([^\\]]*)\\]");
	private static final Pattern NAME = Pattern.compile("\"([^\"]+)\"");
	private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
	private static final Set<String> GIVEN = ConcurrentHashMap.newKeySet();
	private static volatile boolean _loaded;

	private AiGearGift()
	{
	}

	static synchronized void init(Collection<AiBot> bots)
	{
		if (Files.exists(FILE))
		{
			load();
		}
		else
		{
			for (AiBot b : bots)
			{
				if (!AiCompanion.is(b.getName())) // Companion (09.12, owner quiz): she is not on the gift list - she asks her master for gear.
				{
					PENDING.add(b.getName().toLowerCase());
				}
			}
		}
		_loaded = true;
		int n = 0;
		for (AiBot b : bots)
		{
			if (b.isSpawned() && (now(b, b.getPlayer()) != null))
			{
				n++;
			}
		}
		save();
		LOGGER.info("AiGearGift: " + n + " bot(s) got the A / S gear gift now; crossed off or given: " + GIVEN.size() + ", waiting: " + PENDING.size() + ".");
	}

	static synchronized void spawned(AiBot bot, Player me)
	{
		if (_loaded && (now(bot, me) != null))
		{
			save();
		}
	}

	/** @return what was given (for the log), {@code null} - not this bot / nothing to give now */
	private static String now(AiBot bot, Player me)
	{
		final String k = bot.getName().toLowerCase();
		if ((me == null) || !PENDING.contains(k) || GIVEN.contains(k) || AiCompanion.is(bot.getName()))
		{
			return null; // Companion (09.12, owner quiz): she gets no gift, even from an older list.
		}
		if (me.getLevel() < MIN_LEVEL)
		{
			PENDING.remove(k);
			GIVEN.add(k);
			return null; // Below 61 now - no gift (the user's "61+ now").
		}
		final String done = dress(me);
		if (done == null)
		{
			return null; // Core 01.12c: no bag slots for the gift - it stays on the list (next login, the end of a town trip).
		}
		PENDING.remove(k);
		GIVEN.add(k);
		bot.manualGear(); // Its own gear logic leaves the gift alone for a while.
		bot.event("gift", "получил" + bot.getPersona().g("", "а") + " в подарок: " + done);
		LOGGER.info("AiGearGift: " + me.getName() + " (" + me.getLevel() + ", " + me.getPlayerClass() + "): " + done + "; load " + me.getCurrentLoad() + "/" + me.getMaxLoad());
		return done;
	}

	/** The gift itself: the plan's gear of the grade dressed, the old gear in the warehouse, the supplies; {@code null} - no bag slots for it (Core 01.12c). */
	static String dress(Player me)
	{
		final boolean s = me.getLevel() >= S_LEVEL;
		final int grade = s ? 5 : 4; // AiData.grade: 4 A, 5 S.
		String role = null;
		for (int id : AiSocial.gearChain(me))
		{
			role = AiData.roleOfClass(id);
			if (role != null)
			{
				break;
			}
		}
		// Core 08.12 (owner quiz 08.12): the bot's own choice of the class table - set 1 and the weapon of its variant; no choice - the role's.
		final AiBrain.Profile profile = AiSocial.profile(me);
		final AiData.GearPlan plan = profile.outfit() != null ? profile.plan(grade) : AiData.gearPlan(role, grade);
		final AiData.RoleSpec spec = AiData.roleSpec(role);
		final List<String> got = new ArrayList<>();
		final List<Integer> wear = new ArrayList<>();
		if (plan != null)
		{
			if (!plan.weapons().isEmpty())
			{
				wear.add(plan.weapons().get(0));
			}
			wear.addAll(plan.set1());
			if ((spec != null) && spec.shield() && !plan.shields().isEmpty())
			{
				wear.add(plan.shields().get(0));
			}
			int neck = 0;
			int ear = 0;
			int finger = 0;
			for (int id : plan.jewels())
			{
				final ItemTemplate t = EPIC.contains(id) ? null : ItemData.getInstance().getTemplate(id);
				if (t == null)
				{
					continue;
				}
				final BodyPart bp = t.getBodyPart();
				if ((bp == BodyPart.NECK) && (neck == 0))
				{
					neck = id;
				}
				else if (((bp == BodyPart.LR_EAR) || (bp == BodyPart.L_EAR) || (bp == BodyPart.R_EAR)) && (ear == 0))
				{
					ear = id;
				}
				else if (((bp == BodyPart.LR_FINGER) || (bp == BodyPart.L_FINGER) || (bp == BodyPart.R_FINGER)) && (finger == 0))
				{
					finger = id;
				}
			}
			for (int id : new int[]
			{
				neck,
				ear,
				ear,
				finger,
				finger
			})
			{
				if (id != 0)
				{
					wear.add(id);
				}
			}
		}
		final boolean mage = (spec != null) ? spec.mage() : me.isMageClass();
		final int shot = mage ? (s ? BSPS_S : BSPS_A) : (s ? SOULSHOT_S : SOULSHOT_A);
		final int arrow = s ? ARROW_S : ARROW_A;
		// Core 01.12c (bug report 01.12 #1): the whole gift into free bag slots (the old gear may stay in the bag when the warehouse is full,
		// the arrows counted for any role) - else it waits on the list (AiGearGift.spawned: the next login, the end of a town trip).
		final Map<Integer, Integer> all = new LinkedHashMap<>();
		for (int id : wear)
		{
			all.merge(id, 1, Integer::sum);
		}
		all.merge(shot, SHOTS, Integer::sum);
		all.merge(arrow, ARROWS, Integer::sum);
		all.merge(GREATER_CP, CP_POTIONS, Integer::sum);
		if (!AiBag.roomForAll(me, all, "A / S gear gift"))
		{
			return null;
		}
		if (plan != null)
		{
			// The old gear to the warehouse (the bag when the warehouse is full).
			int stored = 0;
			for (int slot : SLOTS)
			{
				final Item old = me.getInventory().getPaperdollItem(slot);
				if (old == null)
				{
					continue;
				}
				me.getInventory().unEquipItemInSlot(slot);
				if (me.getWarehouse().getSize() < me.getWareHouseLimit())
				{
					final Item moved = me.getInventory().transferItem(ItemProcessType.TRANSFER, old.getObjectId(), old.getCount(), me.getWarehouse(), me, null);
					if (moved != null)
					{
						stored++;
					}
				}
			}
			int worn = 0;
			for (int id : wear)
			{
				final Item it = me.getInventory().addItem(ItemProcessType.REWARD, id, 1, me, null);
				if ((it != null) && it.isEquipable())
				{
					me.getInventory().equipItem(it);
					if (it.isEquipped())
					{
						worn++;
					}
				}
			}
			got.add((s ? "S" : "A") + "-грейд " + role + " (" + worn + " вещ., сет " + plan.set1Name() + ", оружие " + itemName(wear.isEmpty() ? 0 : wear.get(0)) + "; старое на склад: " + stored + ")");
		}
		else
		{
			got.add("нет плана снаряжения для роли " + role);
		}
		me.getInventory().addItem(ItemProcessType.REWARD, shot, SHOTS, me, null);
		got.add(SHOTS + " " + itemName(shot));
		final Item weapon = me.getInventory().getPaperdollItem(Inventory.PAPERDOLL_RHAND);
		if ("ARCHER".equals(role) || ((weapon != null) && weapon.getTemplate().getName().contains("Bow")))
		{
			me.getInventory().addItem(ItemProcessType.REWARD, arrow, ARROWS, me, null);
			got.add(ARROWS + " " + itemName(arrow));
		}
		me.getInventory().addItem(ItemProcessType.REWARD, GREATER_CP, CP_POTIONS, me, null);
		got.add(CP_POTIONS + " " + itemName(GREATER_CP));
		me.broadcastUserInfo();
		return String.join(", ", got);
	}

	private static String itemName(int id)
	{
		final ItemTemplate t = id == 0 ? null : ItemData.getInstance().getTemplate(id);
		return t == null ? "#" + id : t.getName();
	}

	private static void load()
	{
		try
		{
			final Matcher m = LIST.matcher(Files.readString(FILE, StandardCharsets.UTF_8));
			while (m.find())
			{
				final Set<String> into = m.group(1).equals("pending") ? PENDING : GIVEN;
				final Matcher n = NAME.matcher(m.group(2));
				while (n.find())
				{
					into.add(n.group(1).toLowerCase());
				}
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiGearGift: cannot read " + FILE + ": " + e);
		}
	}

	private static void save()
	{
		try
		{
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, "{\"minLevel\": " + MIN_LEVEL + ", \"pending\": " + quoted(PENDING) + ", \"given\": " + quoted(GIVEN) + "}", StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiGearGift: cannot write " + FILE + ": " + e);
		}
	}

	private static String quoted(Set<String> names)
	{
		final List<String> list = new ArrayList<>();
		for (String n : new java.util.TreeSet<>(names))
		{
			list.add("\"" + n + "\"");
		}
		return "[" + String.join(", ", list) + "]";
	}
}
