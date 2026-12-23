/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0089 (owner report and quiz 20.12: "she stands in Giran at level 1; called by a player - then she takes the level, the profession
 * and the equipment of the player's grade by her own class"): the kit of the player's companion on service - the weapon, the armor set,
 * the shield and the jewels of the class table of the grade of the OWNER'S level, not enchanted; a new grade - a new kit, the old one
 * goes; the shots of her weapon and the HP potions topped up. No adena. What is given is hers to wear and to use only: never sold,
 * traded, stored nor left on the ground (the guards of the facade, {@link AiCompanion#keeps}).
 * Body file (CLAUDE.md 2.3): the inventory calls of the core; the rules are pure functions (the harness tools\run1220_test).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;

/**
 * The third exception of "nothing is ever given" (the owner's word 20.12; the first two - her level and professions, ADR-0036, and the
 * powers, ADR-0037): only {@value AiCompanion#NAME}, only on service ({@link AiCompanion#gifted}), only with her owner in the game.
 * <ul>
 * <li>{@link #serve} - every round of the service after the level: the kit of the grade, a lost piece given again, the supplies;</li>
 * <li>{@link #keeps} / {@link #objects} - what of her bag is of the kit (the guards of AiSocial, AiClanCore, AiPkDrop);</li>
 * <li>{@link #forget} - the wipe: the kit of the character before is forgotten.</li>
 * </ul>
 * The state - the career map of her persona (the key {@value #CAREER_KEY}: the grade and "item id@object id" of every piece): no file of
 * its own, it goes and stays with her memory.
 */
final class AiCompanionKit
{
	private static final Logger LOGGER = Logger.getLogger(AiCompanionKit.class.getName());

	/** The career map key of the kit: "<grade>:<item id>@<object id>,..." (no ';' and no '=' - AiPersona's career line). */
	static final String CAREER_KEY = "companion.kit";
	/** The shots of her weapon are topped up to {@value #SHOTS} when fewer than {@value #SHOTS_LOW} are left (pieces). */
	static final int SHOTS = 2000;
	static final int SHOTS_LOW = 500;
	/** The arrows of a bow: up to {@value #ARROWS} when fewer than {@value #ARROWS_LOW} are left (pieces). */
	static final int ARROWS = 2000;
	static final int ARROWS_LOW = 500;
	/** The HP potions of her level: up to {@value #POTIONS} when fewer than {@value #POTIONS_LOW} are left (pieces). */
	static final int POTIONS = 50;
	static final int POTIONS_LOW = 15;
	/**
	 * The armor slots, the body first: one the set of the class table leaves empty (gloves and boots below B), or fills with a piece her
	 * class does not wear (a light body in the list of a heavy role), gets the best piece of the grade by the bot's own score.
	 */
	static final List<String> ARMOR_SLOTS = List.of("chest", "legs", "head", "gloves", "feet");
	/** The jewel slots: one necklace, two earrings, two rings. */
	static final List<String> JEWEL_SLOTS = List.of("neck", "ear", "finger");
	static final String SAY_KIT = "Оделась по твоему уровню: %s-грейд.";
	static final String SAY_KIT_NO_GRADE = "Оделась по твоему уровню.";
	private static final String[] GRADES =
	{
		"No",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	/** One piece of the kit: the item and the object it was given as. */
	record Piece(int itemId, int objectId)
	{
	}

	/** The kit she holds: its grade (AiData: 0 No grade .. 5 S; -1 - none) and its pieces. */
	record State(int grade, List<Piece> pieces)
	{
		static final State NONE = new State(-1, List.of());

		boolean none()
		{
			return grade < 0;
		}
	}

	/** What a round does with the kit. */
	enum Step
	{
		/** No kit yet and she cannot wear the grade yet (the level comes first). */
		WAIT,
		/** The kit of the grade wanted: the old one goes. */
		NEW,
		/** The same grade, a piece is gone: it is given again. */
		REFILL,
		KEEP
	}

	private static volatile String _raw;
	private static volatile State _state = State.NONE;
	private static volatile Set<Integer> _supplies;

	private AiCompanionKit()
	{
	}

	// ---------------------------------------------------------------- the rules (pure)

	/** The text of the career map -> the kit; a broken text - none. */
	static State decode(String raw)
	{
		if ((raw == null) || raw.isBlank())
		{
			return State.NONE;
		}
		try
		{
			final int colon = raw.indexOf(':');
			final int grade = Integer.parseInt((colon < 0 ? raw : raw.substring(0, colon)).trim());
			if ((grade < 0) || (grade > 5))
			{
				return State.NONE;
			}
			final List<Piece> pieces = new ArrayList<>();
			for (String part : (colon < 0 ? "" : raw.substring(colon + 1)).split(","))
			{
				final int at = part.indexOf('@');
				if (at > 0)
				{
					pieces.add(new Piece(Integer.parseInt(part.substring(0, at).trim()), Integer.parseInt(part.substring(at + 1).trim())));
				}
			}
			return new State(grade, List.copyOf(pieces));
		}
		catch (NumberFormatException e)
		{
			return State.NONE;
		}
	}

	static String encode(State s)
	{
		if ((s == null) || s.none())
		{
			return "";
		}
		final StringBuilder sb = new StringBuilder().append(s.grade()).append(':');
		for (int i = 0; i < s.pieces().size(); i++)
		{
			sb.append(i == 0 ? "" : ",").append(s.pieces().get(i).itemId()).append('@').append(s.pieces().get(i).objectId());
		}
		return sb.toString();
	}

	/**
	 * What the round does: the kit follows the grade of the owner's level up, never down (as her level); a grade she cannot wear yet
	 * waits for her level; a piece gone from her bag is given again.
	 * @param held the grade of the kit she holds, -1 without one
	 * @param want the grade of the owner's level
	 * @param lost the pieces of the kit not in her bag any more
	 * @param wearable her own level wears the grade wanted
	 */
	static Step step(int held, int want, int lost, boolean wearable)
	{
		if (held < 0)
		{
			return wearable ? Step.NEW : Step.WAIT;
		}
		if ((want > held) && wearable)
		{
			return Step.NEW;
		}
		return lost > 0 ? Step.REFILL : Step.KEEP;
	}

	/** How many pieces a supply gets now: nothing while {@code low} or more are left, else up to {@code full}. */
	static int topUp(long have, int low, int full)
	{
		return have >= low ? 0 : (int) Math.max(0, full - Math.max(0, have));
	}

	/**
	 * The item ids of the kit of a grade (KB; {@code real} - the item table): the first weapon and set 1 of the class table (the bot's
	 * own variant - AiBrain.Profile), the shield of a shield role, a necklace, two earrings and two rings (never an epic one). Only a
	 * piece that is {@code real} and that she would put on is taken; a slot left empty - a weapon, a shield or a jewel the table names
	 * no real one for, a slot of {@link #ARMOR_SLOTS} the set does not fill - gets the best real piece of the grade by the bot's own
	 * score (the lower id of equal ones; no legs under a full body).
	 * @param level the level the pieces are scored at (hers)
	 * @param real an item an ordinary player can hold: the class table ranks by numbers and names NPC-only copies too (the first
	 *            No grade shield of a tank is "a temporary item for Kamex", the first sword - a quest copy that cannot be destroyed)
	 */
	static List<Integer> items(AiBrain.Profile profile, int grade, int level, IntPredicate real)
	{
		final List<Integer> out = new ArrayList<>();
		final AiData.GearPlan plan = profile == null ? null : profile.plan(grade);
		if (plan == null)
		{
			return out;
		}
		final int weapon = first(plan.weapons(), "weapon", profile, grade, level, real);
		if (weapon > 0)
		{
			out.add(weapon);
		}
		final Set<String> covered = new HashSet<>();
		boolean fullBody = false;
		for (int id : plan.set1())
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && real.test(id) && (AiBrain.score(g, profile, level) > 0)) // A piece she would not put on is not given.
			{
				out.add(id);
				covered.add(g.slot());
				fullBody |= g.slot().equals("chest") && g.full();
			}
		}
		if (profile.shield())
		{
			final int shield = first(plan.shields(), "shield", profile, grade, level, real);
			if (shield > 0)
			{
				out.add(shield);
			}
		}
		for (String slot : JEWEL_SLOTS)
		{
			final List<Integer> named = new ArrayList<>();
			for (int id : plan.jewels())
			{
				final AiData.Gear g = AiGearGift.EPIC.contains(id) ? null : AiData.getGear(id);
				if ((g != null) && g.slot().equals(slot))
				{
					named.add(id);
				}
			}
			final int jewel = first(named, slot, profile, grade, level, real);
			if (jewel > 0)
			{
				out.add(jewel);
				if (!slot.equals("neck"))
				{
					out.add(jewel); // Two earrings, two rings.
				}
			}
		}
		for (String slot : ARMOR_SLOTS)
		{
			if (covered.contains(slot) || (fullBody && slot.equals("legs")))
			{
				continue;
			}
			final AiData.Gear best = best(slot, profile, grade, level, real);
			if (best != null)
			{
				out.add(best.id());
				fullBody |= slot.equals("chest") && best.full();
			}
		}
		return out;
	}

	/** The first real piece of the table's list she would put on; none - the best real one of the grade for the slot; 0 - nothing. */
	private static int first(List<Integer> named, String slot, AiBrain.Profile profile, int grade, int level, IntPredicate real)
	{
		for (int id : named)
		{
			final AiData.Gear g = AiData.getGear(id);
			if ((g != null) && real.test(id) && (AiBrain.score(g, profile, level) > 0))
			{
				return id;
			}
		}
		final AiData.Gear best = best(slot, profile, grade, level, real);
		return best == null ? 0 : best.id();
	}

	/** The best real piece of exactly this grade for a slot by the bot's own score (never sealed, temporary, a coupon's or an epic). */
	private static AiData.Gear best(String slot, AiBrain.Profile profile, int grade, int level, IntPredicate real)
	{
		AiData.Gear best = null;
		long bestScore = 0;
		for (AiData.Gear g : AiData.getAllGear())
		{
			if ((g.grade() != grade) || !g.slot().equals(slot) || g.sealed() || (g.temp() > 0) || (g.coupon() > 0) || AiGearGift.EPIC.contains(g.id()) || !real.test(g.id()))
			{
				continue;
			}
			final long score = AiBrain.score(g, profile, level);
			if ((score > bestScore) || ((score > 0) && (score == bestScore) && (best != null) && (g.id() < best.id())))
			{
				best = g;
				bestScore = score;
			}
		}
		return best;
	}

	/**
	 * An item an ordinary player can hold (the item table of the core): tradeable and destroyable. The gear of the knowledge base has
	 * NPC-only and quest copies with good numbers - they are not a gift.
	 */
	static boolean real(int itemId)
	{
		final ItemTemplate t = ItemData.getInstance().getTemplate(itemId);
		return (t != null) && t.isTradeable() && t.isDestroyable();
	}

	/** The supplies the kit gives, every grade: the shots (soulshots, blessed spiritshots), the arrows, the HP potions (KB of AiBrain / AiSupply). */
	static Set<Integer> supplyIds()
	{
		Set<Integer> ids = _supplies;
		if (ids == null)
		{
			ids = new HashSet<>(AiSupply.HP_POTIONS);
			for (int grade = 0; grade <= 5; grade++)
			{
				ids.add(AiBrain.shotOf(false, grade));
				ids.add(AiBrain.shotOf(true, grade));
				ids.add(AiBrain.arrowFor(grade));
			}
			ids = Set.copyOf(ids);
			_supplies = ids;
		}
		return ids;
	}

	/** The rule of the guards (pure): with a kit - its pieces (by object, or by item when the object is not known) and the supplies. */
	static boolean kept(State s, int itemId, int objectId)
	{
		if ((s == null) || s.none())
		{
			return false;
		}
		if (supplyIds().contains(itemId))
		{
			return true;
		}
		for (Piece p : s.pieces())
		{
			if (objectId > 0 ? p.objectId() == objectId : p.itemId() == itemId)
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- the state (the career map of her persona)

	private static State state(AiBot bot)
	{
		final String raw = bot.getPersona().career(CAREER_KEY, "");
		if (!raw.equals(_raw))
		{
			_state = decode(raw);
			_raw = raw;
		}
		return _state;
	}

	private static void save(AiBot bot, State s)
	{
		final String raw = encode(s);
		bot.getPersona().setCareer(CAREER_KEY, raw);
		bot.getPersona().save(); // At once: a kit given and not written would be given twice after a crash (the first one - an ordinary item then).
		_state = s;
		_raw = raw;
	}

	/** Her bot when {@code p} is its player and she holds a kit, else {@code null}. */
	private static AiBot holder(Player p)
	{
		if ((p == null) || !AiCompanion.is(p.getName()))
		{
			return null;
		}
		final AiBot bot = AiCompanion.bot();
		return (bot != null) && (bot.getPlayer() == p) ? bot : null;
	}

	/** The item of her bag is of the kit: {@code objectId} 0 - asked by the item id alone. */
	static boolean keeps(Player p, int itemId, int objectId)
	{
		final AiBot bot = holder(p);
		return (bot != null) && kept(state(bot), itemId, objectId);
	}

	/** The objects of the kit in her bag (empty for anybody else). */
	static Set<Integer> objects(Player p)
	{
		final AiBot bot = holder(p);
		if (bot == null)
		{
			return Set.of();
		}
		final Set<Integer> out = new HashSet<>();
		for (Piece piece : state(bot).pieces())
		{
			out.add(piece.objectId());
		}
		return out;
	}

	/** The wipe: the kit of the character before is forgotten (her memory file stays - the key is emptied in it). */
	static void forget(AiBot bot)
	{
		if (bot != null)
		{
			save(bot, State.NONE);
		}
	}

	// ---------------------------------------------------------------- the round of the service

	/**
	 * One round on service, after {@link AiCompanionBody#levelTo}, the owner in the game. Nothing while she is dead, in a fight, in the
	 * Olympiad, on a subclass or holds a cursed weapon (ADR-0055: her hands are locked then).
	 * @param me her own player
	 * @param boss her owner's player
	 */
	static void serve(AiBot bot, Player me, Player boss)
	{
		if (!AiCompanion.gifted(bot) || (me == null) || (boss == null) || (me != bot.getPlayer()) || me.isDead() || me.isInCombat() || me.isInOlympiadMode() || me.isSubClassActive() || AiSocial.handsLocked(me))
		{
			return;
		}
		try
		{
			final AiBrain.Profile profile = AiSocial.profile(me);
			State s = state(bot);
			final List<Piece> lost = new ArrayList<>();
			for (Piece p : s.pieces())
			{
				if (me.getInventory().getItemByObjectId(p.objectId()) == null)
				{
					lost.add(p);
				}
			}
			if (!s.none() && !s.pieces().isEmpty() && (lost.size() == s.pieces().size()))
			{
				s = State.NONE; // Not one piece left: the kit of a character before (a wipe) - dressed anew.
				lost.clear();
			}
			final int want = AiBrain.gradeForLevel(boss.getLevel());
			boolean changed = false;
			switch (step(s.grade(), want, lost.size(), AiBrain.gradeForLevel(me.getLevel()) >= want))
			{
				case NEW:
				{
					final State dressed = dress(bot, me, boss, profile, s, want);
					changed = dressed != s;
					s = dressed;
					break;
				}
				case REFILL:
				{
					s = refill(bot, me, s, lost);
					changed = true;
					break;
				}
				default:
				{
					break;
				}
			}
			if (changed)
			{
				bot.equipBestNow(); // AiSocial.equipBest (asks AiSocial.mayChange): the new pieces on first - the shots below are her weapon's.
			}
			if (!s.none() && supplies(bot, me, profile))
			{
				changed = true;
				bot.equipBestNow(); // The auto use of the new shots and potions.
			}
			if (changed)
			{
				me.broadcastUserInfo();
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiCompanionKit: the round of " + bot.getName() + " failed", e);
		}
	}

	/** The kit of the grade: the old pieces and the shots / arrows of the old grade go, the new pieces come. @return the new state, {@code s} - nothing done */
	private static State dress(AiBot bot, Player me, Player boss, AiBrain.Profile profile, State s, int want)
	{
		final List<Integer> items = items(profile, want, me.getLevel(), AiCompanionKit::real);
		if (items.isEmpty())
		{
			dbg(bot, "KIT: no gear plan of grade " + GRADES[want] + " for " + me.getPlayerClass() + " (role '" + profile.role() + "') - nothing given");
			return s;
		}
		final Map<Integer, Integer> all = new LinkedHashMap<>();
		for (int id : items)
		{
			all.merge(id, 1, Integer::sum);
		}
		if (!AiBag.roomForAll(me, all, "companion kit"))
		{
			return s; // No bag slots: the next round.
		}
		int gone = 0;
		for (Piece p : s.pieces())
		{
			final Item old = me.getInventory().getItemByObjectId(p.objectId());
			if ((old != null) && me.destroyItem(ItemProcessType.DESTROY, old, null, false)) // The core takes a worn piece off first (Inventory#removeItem).
			{
				gone++;
			}
		}
		if (!s.none() && (s.grade() != want))
		{
			for (int id : new int[]
			{
				AiBrain.shotOf(profile.mage(), s.grade()),
				AiBrain.arrowFor(s.grade())
			})
			{
				final long have = me.getInventory().getInventoryItemCount(id, -1);
				if (have > 0)
				{
					me.destroyItemByItemId(ItemProcessType.DESTROY, id, (int) have, null, false);
				}
			}
		}
		final List<Piece> pieces = new ArrayList<>();
		final List<String> names = new ArrayList<>();
		for (int id : items)
		{
			final Item it = me.getInventory().addItem(ItemProcessType.REWARD, id, 1, me, null);
			if (it != null)
			{
				pieces.add(new Piece(id, it.getObjectId()));
				names.add(it.getName());
			}
		}
		final State now = new State(want, List.copyOf(pieces));
		save(bot, now);
		AiSocial.whisper(me, boss, want == 0 ? SAY_KIT_NO_GRADE : String.format(SAY_KIT, GRADES[want]));
		bot.event("gift", "оделась по уровню " + boss.getName() + ": " + GRADES[want] + "-грейд (" + pieces.size() + " вещ.)");
		LOGGER.info("AiCompanionKit: " + me.getName() + " (Lv " + me.getLevel() + ", " + me.getPlayerClass() + ") dressed for " + boss.getName() + " (Lv " + boss.getLevel() + "): grade " + GRADES[want] + " - " + names + "; the old kit: " + (s.none() ? "none" : GRADES[s.grade()] + ", " + gone + " piece(s) removed") + ".");
		dbg(bot, "KIT: grade " + GRADES[want] + " for the owner " + boss.getName() + " Lv " + boss.getLevel() + " - " + names + (s.none() ? "" : "; the old kit " + GRADES[s.grade()] + " removed (" + gone + ")"));
		return now;
	}

	/** The pieces gone from her bag given again (the same items, new objects). */
	private static State refill(AiBot bot, Player me, State s, List<Piece> lost)
	{
		final List<Piece> pieces = new ArrayList<>(s.pieces());
		final List<String> names = new ArrayList<>();
		for (Piece p : lost)
		{
			if (!AiBag.roomForAll(me, Map.of(p.itemId(), 1), "companion kit (a lost piece)"))
			{
				break;
			}
			final Item it = me.getInventory().addItem(ItemProcessType.REWARD, p.itemId(), 1, me, null);
			if (it != null)
			{
				pieces.set(pieces.indexOf(p), new Piece(p.itemId(), it.getObjectId()));
				names.add(it.getName());
			}
		}
		final State now = new State(s.grade(), List.copyOf(pieces));
		save(bot, now);
		if (!names.isEmpty())
		{
			LOGGER.info("AiCompanionKit: " + me.getName() + " - pieces of the kit gone, given again: " + names + ".");
			dbg(bot, "KIT: gone from the bag, given again: " + names);
		}
		return now;
	}

	/** The shots of the weapon she wears, the arrows of a bow, the HP potions of her level - topped up. @return something was given */
	private static boolean supplies(AiBot bot, Player me, AiBrain.Profile profile)
	{
		final Map<Integer, Integer> add = new LinkedHashMap<>();
		final int grade = AiSocial.weaponGrade(me);
		final int shot = AiBrain.shotOf(profile.mage(), grade);
		put(add, shot, topUp(me.getInventory().getInventoryItemCount(shot, -1), SHOTS_LOW, SHOTS));
		if (AiSocial.hasBow(me))
		{
			final int arrow = AiBrain.arrowFor(grade);
			put(add, arrow, topUp(me.getInventory().getInventoryItemCount(arrow, -1), ARROWS_LOW, ARROWS));
		}
		final int potion = AiBrain.potionFor(me.getLevel());
		put(add, potion, topUp(me.getInventory().getInventoryItemCount(potion, -1), POTIONS_LOW, POTIONS));
		if (add.isEmpty() || !AiBag.roomForAll(me, add, "companion supplies"))
		{
			return false;
		}
		for (Map.Entry<Integer, Integer> e : add.entrySet())
		{
			me.getInventory().addItem(ItemProcessType.REWARD, e.getKey(), e.getValue(), me, null);
		}
		dbg(bot, "KIT: supplies topped up (item id -> pieces): " + add);
		return true;
	}

	private static void put(Map<Integer, Integer> add, int itemId, int count)
	{
		if ((itemId > 0) && (count > 0))
		{
			add.merge(itemId, count, Integer::sum);
		}
	}

	private static void dbg(AiBot bot, String message)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "GEAR", message);
		}
	}
}
