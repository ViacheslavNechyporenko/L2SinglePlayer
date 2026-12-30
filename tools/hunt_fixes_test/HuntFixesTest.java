/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0055 (owner report and quiz 12.12): the pure rules of the five fixes, checked without the game -
 * the hands of a cursed weapon holder, the escape to town (no autoplay while reading, the reading repeated, the landing of
 * SoE / unstuck on the real datapack and kb\travel.json), no quarrel over a place below level 12 and in a peace zone,
 * the hunt not in a heap (the geometry of the places round a monster), the consent to a clan's offer.
 * The wiring is checked by the text of the module's sources (the project root is the only argument).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class HuntFixesTest
{
	private static int _checks;
	private static final List<String> FAILED = new ArrayList<>();

	private HuntFixesTest()
	{
	}

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			FAILED.add(what);
			System.out.println("  FAIL: " + what);
		}
	}

	private static String src(Path root, String file) throws Exception
	{
		return new String(Files.readAllBytes(root.resolve("src").resolve("aibots").resolve(file)), StandardCharsets.UTF_8).replace("\r\n", "\n");
	}

	/** The text of a method: from its header to the next method header of the same indent ("\n\t}\n"). */
	private static String method(String text, String header)
	{
		final int at = text.indexOf(header);
		if (at < 0)
		{
			return "";
		}
		final int end = text.indexOf("\n\t}\n", at);
		return end < 0 ? text.substring(at) : text.substring(at, end);
	}

	private static int count(String text, String what)
	{
		int n = 0;
		for (int at = text.indexOf(what); at >= 0; at = text.indexOf(what, at + what.length()))
		{
			n++;
		}
		return n;
	}

	public static void main(String[] args)
	{
		try
		{
			final Path root = Paths.get(args[0]);
			hands(root);
			reading(root);
			landing(root);
			quarrels(root);
			heap(root);
			consent(root);
			lastHeal(root);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			FAILED.add("exception " + t);
		}
		System.out.println(FAILED.isEmpty() ? "HUNT FIXES TEST ALL OK (" + _checks + ")" : "HUNT FIXES TEST FAILED (" + FAILED.size() + " of " + _checks + "): " + FAILED);
		System.exit(FAILED.isEmpty() ? 0 : 1);
	}

	// ---------------------------------------------------------------- 1. a cursed weapon: hits by hand, the hands are locked

	private static void hands(Path root) throws Exception
	{
		System.out.println("--- 1. cursed weapon: the hand and the locked hands");
		// The rule of the hands.
		check(AiSocial.mayChange(false, true), "free hands: a weapon may change");
		check(AiSocial.mayChange(false, false), "free hands: an armor may change");
		check(!AiSocial.mayChange(true, true), "locked hands: a weapon / shield may NOT change");
		check(AiSocial.mayChange(true, false), "locked hands: armor and jewels change as usual");
		// The hand of a mystic.
		check(!AiMana.hand(true, false, false), "a mystic with mana: no hand (the rule of 07.12b stays)");
		check(AiMana.hand(true, false, false, true), "a mystic with a cursed weapon hits by hand");
		check(AiMana.hand(true, true, false, true), "a mystic with a cursed weapon hits by hand (any place)");
		check(!AiMana.hand(true, false, false, false), "a mystic without a cursed weapon: as before - no hand");
		check(AiMana.hand(true, false, true, false), "a mystic in the last resort: as before - the hand");
		check(AiMana.hand(false, false, false, false), "a fighter: the hand as before");
		check(AiMana.hand(false, false, false, true), "a fighter with a cursed weapon: the hand");
		check(!AiMana.manaMatters(true, true), "a mystic with a cursed weapon does not rest for mana");
		check(AiMana.manaMatters(true, false), "a mystic without one rests for mana as before");
		check(!AiMana.manaMatters(false, false) && !AiMana.manaMatters(false, true), "a fighter never rests for mana");
		// The wiring: every file of the module that puts things on / takes them off is known, and asks the rule.
		final Pattern call = Pattern.compile("useEquippableItem\\(|unEquipItemInSlot\\(|unEquipItemInSlotAndRecord\\(|unEquipItemInBodySlot\\(|\\.equipItem\\(");
		final Set<String> files = new TreeSet<>();
		try (var list = Files.list(root.resolve("src").resolve("aibots")))
		{
			for (Path p : (Iterable<Path>) list::iterator)
			{
				final String name = p.getFileName().toString();
				if (!name.endsWith(".java"))
				{
					continue;
				}
				final String text = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
				// A comment line that only names the method is not a call.
				for (String line : text.split("\\r?\\n"))
				{
					final String code = line.trim();
					if (!code.startsWith("*") && !code.startsWith("//") && call.matcher(code).find())
					{
						files.add(name);
						break;
					}
				}
			}
		}
		// AiBot - the gear of a new character; AiPanel - the GM's own clicks. A new file here must take the rule (or a reason) first.
		// A3 (owner quiz 14.12 evening): AiEnchantSpare.wearHigher puts the higher enchanted copy on - it asks mayChange of both copies first.
		final Set<String> known = new TreeSet<>(Set.of("AiAct.java", "AiBot.java", "AiEnchant.java", "AiEnchantSpare.java", "AiGearGift.java", "AiPanel.java", "AiPkDrop.java", "AiSignsTrade.java", "AiSocial.java"));
		check(files.equals(known), "the files of the module that change worn gear are the known ones: " + files + " vs " + known);
		final String social = src(root, "AiSocial.java");
		check(social.contains("static boolean handsLocked(Player player)") && social.contains("player.isCursedWeaponEquipped()"), "AiSocial.handsLocked asks the core's flag");
		check(social.contains("(part == BodyPart.R_HAND) || (part == BodyPart.L_HAND) || (part == BodyPart.LR_HAND)"), "AiSocial.handPiece: the three body parts of the core's UseItem check");
		final String best = method(social, "public static int equipBest(Player player, AiBrain.Profile profile)");
		check(best.contains("wearable(player, item) && mayChange(player, item)"), "equipBest: no weapon / shield candidate for a holder");
		check(best.contains("isForNpc() && mayChange(player, worn)"), "equipBest: the pet item removal keeps the hands");
		final String dress = method(social, "private static int dressSet(Player player, AiOutfitFit.Target t)");
		check(count(dress, "mayChange(player, ") == 2, "dressSet: taking off and putting on ask the rule");
		final String act = src(root, "AiAct.java");
		check(count(method(act, "static String equip(AiBot bot, String what)"), "AiSocial.mayChange(me, item)") == 1, "AiAct.equip asks the rule");
		check(count(method(act, "static String unequip(AiBot bot, String what)"), "AiSocial.mayChange(me, item)") == 1, "AiAct.unequip asks the rule");
		final String enchant = src(root, "AiEnchant.java");
		check(method(enchant, "static Item target(Player p, EnchantScroll t)").contains("!AiSocial.mayChange(p, it)"), "AiEnchant.target: no hand piece of a holder");
		final String wear = method(src(root, "AiEnchantSpare.java"), "static boolean wearHigher(Player p, AiEnchant enchant)");
		check(wear.contains("!AiSocial.mayChange(p, w) || !AiSocial.mayChange(p, best)") && (wear.indexOf("!AiSocial.mayChange(p, w)") < wear.indexOf("equipItem(best)")), "AiEnchantSpare.wearHigher: both copies ask the rule before the swap");
		check(method(enchant, "static boolean wantsStone(Player p)").contains("!AiSocial.handsLocked(p)"), "AiEnchant.wantsStone: not for a holder");
		check(method(enchant, "static String augment(Player p, Npc smith, AiBot bot)").contains("AiSocial.handsLocked(p) || !augmentable(w)"), "AiEnchant.augment: not for a holder");
		check(src(root, "AiGearGift.java").contains("if (AiSocial.handsLocked(me))"), "AiGearGift: the gift waits while the hands are locked");
		check(src(root, "AiSignsTrade.java").contains("AiSocial.mayChange(me, worn) && b.line().ingredients()"), "AiSignsTrade.buyAll: the weapon in the hand of a holder stays");
		check(src(root, "AiPkDrop.java").contains("goods.containsKey(it.getId()) && AiSocial.mayChange(me, it)"), "AiPkDrop.unequip: never out of a holder's hands");
		// The holder fights by hand: no kite in the hunt, the hand in a fight.
		check(method(src(root, "AiTacticsFight.java"), "static boolean pveTick(AiBot bot, Player me)").contains("if (AiSocial.handsLocked(me))"), "AiTacticsFight.pveTick: a holder does not kite monsters");
		final String combat = src(root, "AiCombat.java");
		final int locked = combat.indexOf("if (AiSocial.handsLocked(me))\n\t\t\t{\n\t\t\t\tenemy.onForcedAttack(me);");
		check((locked > 0) && (locked < combat.indexOf("AiTacticsFight.fight(_bot, me, enemy")), "AiCombat fight tick: a holder hits by hand before any skill plan");
		final String hunt = src(root, "AiHunt.java");
		check(method(hunt, "AiMana.Step manaStep(Player player)").contains("AiMana.mysticOnMana(player)"), "AiHunt.manaStep: the mana ladder is not for a holder");
		check(src(root, "AiMana.java").contains("return hand(AiGroup.isMystic(p), p.isInOlympiadMode(), _lastResort || !armed, p.isCursedWeaponEquipped());"), "AiMana.hand(Player): the cursed weapon opens the hand");
	}

	// ---------------------------------------------------------------- 2. reading SoE / unstuck

	private static void reading(Path root) throws Exception
	{
		System.out.println("--- 2. reading SoE / unstuck: no autoplay start, the reading repeated");
		check(!AiHunt.mayStart(true, true), "the autoplay is not started while the bot reads");
		check(AiHunt.mayStart(true, false), "the autoplay starts when nothing is read");
		check(AiHunt.mayStart(false, true), "stopping the autoplay while reading is allowed");
		check(AiHunt.mayStart(false, false), "stopping the autoplay is allowed");
		check(AiTrip.ESCAPE_READS == 3, "three readings of one ESCAPE step (quiz 12.12)");
		check(AiTrip.readAgain(false, false, 0), "the first reading");
		check(AiTrip.readAgain(false, true, 0), "the first reading (a stale 'broken' of an older escape does not matter)");
		check(!AiTrip.readAgain(true, false, 1), "read to the end and still not in town - the next step, as before");
		check(AiTrip.readAgain(true, true, 1), "the first reading was broken by a fight - reads again");
		check(AiTrip.readAgain(true, true, 2), "the second reading was broken - reads again");
		check(!AiTrip.readAgain(true, true, 3), "three readings broken - the next step");
		final String hunt = src(root, "AiHunt.java");
		final String set = method(hunt, "void setHunting(boolean hunting)");
		final int gate = set.indexOf("if (!mayStart(hunting, _bot.isReadingEscape()))");
		check((gate > 0) && (gate < set.indexOf("startHunting();")), "AiHunt.setHunting: the gate stands before startHunting");
		check(count(hunt, "startHunting();") == 1, "startHunting is called only from setHunting (behind the gate)");
		final String bot = src(root, "AiBot.java");
		check(method(bot, "void breakEscape(String why)").contains("_escapeBroken = true;"), "AiBot.breakEscape marks the reading broken");
		check(method(bot, "private boolean beginReading(boolean scroll, String why)").contains("_escapeBroken = false;"), "AiBot.beginReading clears the mark");
		final String trip = src(root, "AiTrip.java");
		final String step = method(trip, "private void escapeStep(Player me)");
		check(step.contains("if (!readAgain(_escapeTried, _bot.escapeBroken(), _escapeReads))"), "AiTrip.escapeStep asks readAgain");
		check(step.contains("_escapeReads++;"), "AiTrip.escapeStep counts the readings");
		check(trip.contains("_escapeReads = 0;") && trip.contains("_escapeWalkBlocked = false;"), "a new trip starts the count anew");
	}

	// ---------------------------------------------------------------- 3. where the escape lands (the real datapack and kb\travel.json)

	private static final String[] STARTERS =
	{
		"Cedric's_Training_Hall",
		"Einhovant's_School_of_Magic",
		"Mothertree_Glade",
		"Temple_of_Shilen",
		"Temple_of_Paagrio",
		"Quarry"
	};

	private static void landing(Path root) throws Exception
	{
		System.out.println("--- 3. where SoE / unstuck lands (datapack restart points against the module's towns)");
		check(AiBot.LANDING_TOWN == 6400, "LANDING_TOWN is 6400");
		check(AiBot.landsInTown(0) && AiBot.landsInTown(5180) && AiBot.landsInTown(6400), "within the radius - a town");
		check(!AiBot.landsInTown(6401) && !AiBot.landsInTown(7596) && !AiBot.landsInTown(18_649), "beyond the radius - not a town");
		// The module's towns.
		final String travel = new String(Files.readAllBytes(root.resolve("kb").resolve("travel.json")), StandardCharsets.UTF_8);
		final List<int[]> towns = new ArrayList<>();
		final Matcher tm = Pattern.compile("\"gk\"\\s*:\\s*\\d+\\s*,\\s*\"name\"\\s*:\\s*\"[^\"]*\"\\s*,\\s*\"x\"\\s*:\\s*(-?\\d+)\\s*,\\s*\"y\"\\s*:\\s*(-?\\d+)").matcher(travel);
		while (tm.find())
		{
			towns.add(new int[]
			{
				Integer.parseInt(tm.group(1)),
				Integer.parseInt(tm.group(2))
			});
		}
		check(towns.size() >= 17, "towns of kb\\travel.json parsed: " + towns.size());
		// The restart regions of the datapack (white players' points) and the respawn zones.
		final Map<String, List<int[]>> regions = new LinkedHashMap<>();
		String respawn = "";
		try (ZipFile zip = new ZipFile(root.resolve("kb").resolve("source").resolve("datapack.zip").toFile()))
		{
			final Pattern region = Pattern.compile("<region name=\"([^\"]+)\"[^>]*>(.*?)</region>", Pattern.DOTALL);
			final Pattern point = Pattern.compile("<respawnPoint X=\"(-?\\d+)\" Y=\"(-?\\d+)\" Z=\"-?\\d+\"\\s*/>");
			for (Enumeration<? extends ZipEntry> e = zip.entries(); e.hasMoreElements();)
			{
				final ZipEntry entry = e.nextElement();
				final String name = entry.getName().replace('\\', '/');
				if (name.equals("zones/respawn.xml"))
				{
					respawn = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
				}
				if (!name.startsWith("mapregion/") || !name.endsWith(".xml"))
				{
					continue;
				}
				final Matcher rm = region.matcher(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
				while (rm.find())
				{
					final List<int[]> points = new ArrayList<>();
					final Matcher pm = point.matcher(rm.group(2));
					while (pm.find())
					{
						points.add(new int[]
						{
							Integer.parseInt(pm.group(1)),
							Integer.parseInt(pm.group(2))
						});
					}
					if (!points.isEmpty())
					{
						regions.put(rm.group(1), points);
					}
				}
			}
		}
		check(regions.size() >= 35, "restart regions of the datapack parsed: " + regions.size());
		// The radius stands in a wide gap: no region has a point between 5 600 and 7 200 from the nearest town.
		final int gapLow = 5600;
		final int gapHigh = 7200;
		check((gapLow < AiBot.LANDING_TOWN) && (AiBot.LANDING_TOWN < gapHigh), "the radius lies inside the measured gap");
		final Set<Integer> served = new TreeSet<>();
		int townRegions = 0;
		int otherRegions = 0;
		double worstTown = 0;
		double nearestOther = Double.MAX_VALUE;
		for (Map.Entry<String, List<int[]>> e : regions.entrySet())
		{
			double worst = 0;
			double bestD = Double.MAX_VALUE;
			final Set<Integer> near = new TreeSet<>();
			for (int[] p : e.getValue())
			{
				double d = Double.MAX_VALUE;
				int at = -1;
				for (int i = 0; i < towns.size(); i++)
				{
					final double di = Math.hypot(towns.get(i)[0] - p[0], towns.get(i)[1] - p[1]);
					if (di < d)
					{
						d = di;
						at = i;
					}
				}
				worst = Math.max(worst, d);
				bestD = Math.min(bestD, d);
				near.add(at);
			}
			final boolean inGap = !((worst <= gapLow) || (bestD >= gapHigh));
			check(!inGap, "region " + e.getKey() + ": every point within " + gapLow + " of a town or every point " + gapHigh + "+ away (worst " + (int) worst + ", best " + (int) bestD + ")");
			if (AiBot.landsInTown(worst))
			{
				townRegions++;
				worstTown = Math.max(worstTown, worst);
				served.addAll(near);
			}
			else
			{
				otherRegions++;
				nearestOther = Math.min(nearestOther, bestD);
			}
		}
		System.out.println("  regions: " + townRegions + " land in a town (the farthest point " + (int) worstTown + "), " + otherRegions + " do not (the nearest point " + (int) nearestOther + "); towns with a region of their own: " + served.size() + " of " + towns.size());
		check(townRegions >= 20, "restart regions that land in a town: " + townRegions);
		check(served.size() >= (towns.size() - 1), "every town of the module but one (Hardin's Academy - a gatekeeper only) has a restart region within the radius: " + served.size() + " of " + towns.size());
		// The starter grounds restart in themselves - not a town.
		for (String s : STARTERS)
		{
			final List<int[]> points = regions.get(s);
			check(points != null, "the datapack has the restart region " + s);
			if (points == null)
			{
				continue;
			}
			boolean town = false;
			for (int[] p : points)
			{
				double d = Double.MAX_VALUE;
				for (int[] t : towns)
				{
					d = Math.min(d, Math.hypot(t[0] - p[0], t[1] - p[1]));
				}
				town |= AiBot.landsInTown(d);
			}
			check(!town, s + ": no restart point of it counts as a town");
			final Matcher zm = Pattern.compile("<zone name=\"[^\"]+\" type=\"RespawnZone\"[^>]*>(?:(?!</zone>).)*point=\"" + Pattern.quote(s) + "\"", Pattern.DOTALL).matcher(respawn);
			check(zm.find(), s + ": a RespawnZone of the datapack sends there (the escape inside it returns to it)");
		}
		// The wiring: the three "to a town" paths ask the landing.
		final String bot = src(root, "AiBot.java");
		final String lands = method(bot, "boolean escapeLandsInTown()");
		check(lands.contains("MapRegionData.getInstance().getTeleToLocation(p, TeleportWhereType.TOWN)"), "escapeLandsInTown asks the core where it would land");
		check(lands.contains("p.getKarma() > 0"), "escapeLandsInTown: a red name is not judged");
		check(method(bot, "void teleportToTownNow(String why)").contains("player.teleToLocation(TeleportWhereType.TOWN);"), "the escape itself still lands by the same core rule");
		final String step = method(src(root, "AiTrip.java"), "private void escapeStep(Player me)");
		final int walk = step.indexOf("!_bot.escapeLandsInTown()");
		check((walk > 0) && (walk < step.indexOf("_bot.useEscapeScroll(")), "AiTrip.escapeStep: walks out before it reads where the escape returns to the same ground");
		final String hunt = src(root, "AiHunt.java");
		check(method(hunt, "private void townReplan(Player player)").contains("if ((d > 2500) && !_townReplanEscaped && _bot.escapeLandsInTown())"), "AiHunt.townReplan reads only where it lands in a town");
		check(hunt.contains("if ((d > 8000) && _bot.hasEscapeScroll() && _bot.escapeLandsInTown())"), "AiHunt: the second try at a quest place - the same");
		check(src(root, "AiErrand.java").contains("if (!_escapeTried && (d > SOE_DISTANCE) && _bot.escapeLandsInTown())"), "AiErrand.toTown reads only where it lands in a town");
	}

	// ---------------------------------------------------------------- 4. no quarrel over a place below 12 and in a peace zone

	private static void quarrels(Path root) throws Exception
	{
		System.out.println("--- 4. quarrels over a place: level 12, peace zones");
		check(AiRival.PLACE_MIN_LEVEL == 12, "the level is 12 (quiz 12.12)");
		check(!AiRival.dividesPlace(3, 5), "two newcomers share the ground");
		check(!AiRival.dividesPlace(11, 40), "a newcomer warns nobody");
		check(!AiRival.dividesPlace(40, 11), "nobody warns a newcomer");
		check(AiRival.dividesPlace(12, 12), "from 12 on - as before");
		check(AiRival.dividesPlace(60, 20), "the high levels - as before");
		check(AiRival.quarrelHere(false, false), "in the field - a quarrel as before");
		check(!AiRival.quarrelHere(true, false) && !AiRival.quarrelHere(false, true) && !AiRival.quarrelHere(true, true), "one of them in a peace zone - no quarrel");
		check(AiCombat.peaceBars(true, true), "the bot in a peace zone - a fight with a player ends");
		check(!AiCombat.peaceBars(false, true), "the bot in a peace zone - a monster is still fought");
		check(!AiCombat.peaceBars(true, false), "in the field - the fight goes on");
		final String rival = src(root, "AiRival.java");
		check(method(rival, "private void onSteal(Player killer, Attackable mob)").contains("if (!dividesPlace(me.getLevel(), killer.getLevel())"), "AiRival.onSteal: no count of taken monsters with a newcomer");
		check(method(rival, "private void onWarned(Player warner, Player taker)").contains("if (!quarrel(me, warner))"), "AiRival.onWarned: no answer from / into a peace zone");
		check(method(rival, "private void refused(Player taker)").contains("!quarrel(me, taker)"), "AiRival.refused: no threat from / into a peace zone");
		check(method(rival, "void attack(Player me, Player target, String why)").contains("if (!quarrel(me, target))"), "AiRival.attack: no fight from / into a peace zone");
		check(method(rival, "private static boolean quarrel(Player me, Player other)").contains("quarrelHere(me.isInsideZone(ZoneId.PEACE), other.isInsideZone(ZoneId.PEACE)) && dividesPlace(me.getLevel(), other.getLevel())"), "AiRival.quarrel: both rules");
		check(method(src(root, "AiFeud.java"), "static void onBotKilled(AiBot victim, Player killer)").contains("if (!AiRival.dividesPlace(me.getLevel(), killer.getLevel()))"), "AiFeud.onBotKilled: no feud of rounds with a newcomer");
		check(src(root, "AiCombat.java").contains("peaceBars(enemy.isPlayable() && !_duel, me.isInsideZone(ZoneId.PEACE))"), "AiCombat fight tick: the bot's own peace zone ends a fight with a player");
	}

	// ---------------------------------------------------------------- 5. the hunt - not in a heap

	private static double dist(int[] a, int[] b)
	{
		return Math.hypot(a[0] - b[0], a[1] - b[1]);
	}

	private static void heap(Path root) throws Exception
	{
		System.out.println("--- 5. the hunt - not in a heap: who steps, the places round a monster, the own way");
		// Who gives way.
		check(AiTacticsPos.heapRank(10, new int[0], new boolean[0]) == 0, "alone - stays");
		check(AiTacticsPos.heapRank(10, new int[]
		{
			20,
			30
		}, new boolean[2]) == 0, "the smallest id of the heap stays");
		check(AiTacticsPos.heapRank(20, new int[]
		{
			10,
			30
		}, new boolean[2]) == 1, "the second id is rank 1");
		check(AiTacticsPos.heapRank(30, new int[]
		{
			10,
			20
		}, new boolean[2]) == 2, "the third id is rank 2");
		check(AiTacticsPos.heapRank(10, new int[]
		{
			99
		}, new boolean[]
		{
			true
		}) == 1, "a live player is always senior - the bot steps");
		// The order of the places.
		check((AiTacticsPos.arcSlot(0) == 0) && (AiTacticsPos.arcSlot(1) == 1) && (AiTacticsPos.arcSlot(2) == -1) && (AiTacticsPos.arcSlot(3) == 2) && (AiTacticsPos.arcSlot(4) == -2) && (AiTacticsPos.arcSlot(5) == 3), "the places by rank: +1, -1, +2, -2, +3");
		// The geometry, melee (radius 50) and ranged (radius 600): on the circle, the neighbours a chord apart.
		for (int radius : new int[]
		{
			50,
			90,
			600
		})
		{
			final int tx = 1000;
			final int ty = -2000;
			final int px = tx + radius;
			final int py = ty;
			final int[] own = AiTacticsPos.arcSpot(tx, ty, px, py, radius, 0);
			check(dist(own, new int[]
			{
				px,
				py
			}) <= 1.5, "radius " + radius + ": slot 0 is the bot's own place");
			final List<int[]> spots = new ArrayList<>();
			spots.add(own);
			for (int rank = 1; rank <= 4; rank++)
			{
				final int[] spot = AiTacticsPos.arcSpot(tx, ty, px, py, radius, AiTacticsPos.arcSlot(rank));
				// A small circle holds four places (its own and three more): the fifth bot has none and stays.
				final boolean fits = (radius > 50) || (rank < 4);
				check((spot != null) == fits, "radius " + radius + ": " + (fits ? "a place" : "no place") + " for rank " + rank);
				if (spot == null)
				{
					continue;
				}
				check(Math.abs(dist(spot, new int[]
				{
					tx,
					ty
				}) - radius) <= 1.5, "radius " + radius + ", rank " + rank + ": the place is at the same distance from the monster");
				for (int[] other : spots)
				{
					check(dist(spot, other) >= AiTacticsPos.HEAP_ROOM, "radius " + radius + ", rank " + rank + ": " + (int) dist(spot, other) + " from another place (room " + AiTacticsPos.HEAP_ROOM + ")");
				}
				spots.add(spot);
			}
			final int[] first = AiTacticsPos.arcSpot(tx, ty, px, py, radius, 1);
			check(Math.abs(dist(first, own) - AiTacticsPos.HEAP_CHORD) <= 2.5, "radius " + radius + ": the neighbour place is " + AiTacticsPos.HEAP_CHORD + " away (" + String.format("%.1f", dist(first, own)) + ")");
		}
		check(AiTacticsPos.arcSpot(0, 0, 50, 0, 50, 3) == null, "radius 50: the third step is beyond the far side - no such place");
		check(AiTacticsPos.arcSpot(0, 0, 10, 0, 10, 1) != null, "a bot 'inside' the monster: the smallest radius is used");
		check(Math.abs(Math.hypot(AiTacticsPos.arcSpot(0, 0, 10, 0, 10, 1)[0], AiTacticsPos.arcSpot(0, 0, 10, 0, 10, 1)[1]) - AiTacticsPos.HEAP_MIN_RADIUS) <= 1.5, "... and the place is " + AiTacticsPos.HEAP_MIN_RADIUS + " from it");
		// A free place.
		final List<int[]> others = new ArrayList<>();
		others.add(new int[]
		{
			100,
			100
		});
		check(!AiTacticsPos.roomAt(100, 100, others) && !AiTacticsPos.roomAt(140, 100, others), "a place with a player within the room is taken");
		check(AiTacticsPos.roomAt(160, 100, others) && AiTacticsPos.roomAt(100, 100, new ArrayList<>()), "a place with nobody within the room is free");
		// The own way.
		check(AiTacticsPos.approachRadius(false, 1000) == AiTacticsPos.APPROACH_MELEE, "a melee bot's own way ends " + AiTacticsPos.APPROACH_MELEE + " from the monster");
		check(AiTacticsPos.approachRadius(true, 1000) == AiTacticsPos.APPROACH_RANGED, "a ranged bot's - " + AiTacticsPos.APPROACH_RANGED);
		check(AiTacticsPos.approachRadius(true, 300) == 240, "a ranged bot close to the monster: 60 nearer than it is");
		check(AiTacticsPos.approachRadius(false, 80) == AiTacticsPos.HEAP_MIN_RADIUS, "never under the smallest radius");
		// Four bots run from one point to one monster 600 away: four different ends, a room apart.
		final int[] ids =
		{
			10,
			20,
			30,
			40
		};
		final List<int[]> ends = new ArrayList<>();
		for (int me : ids)
		{
			final List<Integer> rest = new ArrayList<>();
			for (int id : ids)
			{
				if (id != me)
				{
					rest.add(id);
				}
			}
			final int rank = AiTacticsPos.heapRank(me, rest.stream().mapToInt(Integer::intValue).toArray(), new boolean[rest.size()]);
			final int[] end = AiTacticsPos.arcSpot(600, 0, 0, 0, AiTacticsPos.approachRadius(false, 600), AiTacticsPos.arcSlot(rank));
			check(end != null, "four to one monster: bot " + me + " (rank " + rank + ") has an end of its way");
			if (end == null)
			{
				continue;
			}
			for (int[] other : ends)
			{
				check(dist(end, other) >= AiTacticsPos.HEAP_ROOM, "four to one monster: the ends are " + (int) dist(end, other) + " apart");
			}
			ends.add(end);
		}
		check(ends.size() == 4, "four to one monster: four ends");
		// The wiring.
		final String pump = method(src(root, "AiBot.java"), "private void pump()");
		final int sweep = pump.indexOf("if (_hunt.sweeping())");
		final int deal = pump.indexOf("if (_buffs.pump(p))");
		final int spread = pump.indexOf("AiTacticsPos.huntSpread(this, p))") /* ADR-0131: after "!_hunt.inQueue() &&" */;
		check((sweep > 0) && (deal > sweep) && (spread > deal) && (spread < pump.indexOf("_move.pump(p);", spread)), "AiBot.pump: the spread after the sweep and a buff deal, before the walk");
		final String body = method(src(root, "AiTacticsPos.java"), "static boolean huntSpread(AiBot bot, Player me)");
		check(body.contains("!me.isAutoPlaying() || me.isInParty()") && body.contains("me.isCastingNow() || me.isSitting()") && body.contains("AiSiege.busy(bot)"), "huntSpread: only a hunting bot outside a party, not casting, not sitting, not in a siege");
		check(body.contains("AiMove.sideStep(me.getX(), me.getY(), me.getZ(), others, me.getObjectId(), me.getInstanceId())"), "huntSpread: not at a monster - the step aside of the walk");
		check(body.contains("geo.canMoveToTarget(me.getX(), me.getY(), me.getZ(), spot[0], spot[1], z, me.getInstanceId())"), "huntSpread: a place is taken only by a straight walk");
		check(!body.contains("setTarget("), "huntSpread never changes the target (the choice stays the core's)");
	}

	// ---------------------------------------------------------------- 6. the consent to a clan's offer

	private static void consent(Path root) throws Exception
	{
		System.out.println("--- 6. the consent to a clan's offer");
		for (String s : new String[]
		{
			"согласен",
			"Согласна!",
			"да",
			"ок",
			"ok",
			"давай",
			"го",
			"+",
			"ладно, вступлю",
			"soglasen",
			"yes"
		})
		{
			check(AiClanRecruit.consent(s, true), "a whisper to the clan's bot, '" + s + "' is a consent");
		}
		for (String s : new String[]
		{
			"согласен",
			"я согласна",
			"вступаю",
			"вступлю к вам",
			"soglasen"
		})
		{
			check(AiClanRecruit.consent(s, false), "said aloud, '" + s + "' is a consent");
		}
		for (String s : new String[]
		{
			"да",
			"ок",
			"давай",
			"го на рб",
			"+",
			"хочу банку",
			"привет"
		})
		{
			check(!AiClanRecruit.consent(s, false), "said aloud, '" + s + "' is NOT a consent (an everyday word)");
		}
		// The word joins at once - a refusal that holds a word of consent and a question are not a consent.
		for (String s : new String[]
		{
			"нет",
			"не хочу",
			"да нет",
			"давай потом",
			"ок, позже",
			"да, а что дадите?",
			"согласен?",
			"не согласен",
			"ne ho4u",
			"no",
			"привет, как дела",
			"",
			"подумаю"
		})
		{
			check(!AiClanRecruit.consent(s, true), "a whisper '" + s + "' is not a consent");
			check(!AiClanRecruit.consent(s, false), "said aloud, '" + s + "' is not a consent");
		}
		check(!AiClanRecruit.consent(null, true) && !AiClanRecruit.consent(null, false), "no text - no consent");
		check(AiClanRecruit.ALOUD_RANGE == 1250, "aloud - the range of the general chat");
		check(AiClanRecruit.reaches(7, 7, -1), "a whisper to a bot of the offering clan reaches the offer - the recruiter may be anywhere");
		check(AiClanRecruit.reaches(7, 7, 90_000), "... even in another location");
		check(!AiClanRecruit.reaches(7, 8, 10), "a whisper to a bot of another clan does not");
		check(!AiClanRecruit.reaches(7, 0, 10), "a whisper to a bot without a clan does not");
		check(AiClanRecruit.reaches(7, -1, 0) && AiClanRecruit.reaches(7, -1, 1250), "aloud with the recruiter within the range reaches the offer");
		check(!AiClanRecruit.reaches(7, -1, 1251), "aloud with the recruiter out of the range does not");
		check(!AiClanRecruit.reaches(7, -1, -1), "aloud with the recruiter out of the world does not");
		final String core = src(root, "AiClanCore.java");
		final String invite = method(core, "static String invite(Player bot, Player target, boolean targetAgreed)");
		final int agreed = invite.indexOf("if (targetAgreed)");
		final int window = invite.indexOf("AskJoinPledge");
		final int joins = invite.indexOf("return join(clan, target);", Math.max(0, agreed));
		final int request = invite.indexOf("isProcessingRequest()");
		check((agreed > 0) && (joins > agreed) && (request > joins), "AiClanCore.invite: an agreed target joins at once - before the core's request is touched");
		check((window > 0) && (joins < window), "AiClanCore.invite: ... and before the invitation window");
		final String word = method(src(root, "AiClanRecruit.java"), "static boolean onWord(AiBot heardBy, Player sender, String text)");
		check(word.contains("AiClanCore.invite(me, sender, true)"), "AiClanRecruit.onWord joins by the consent");
		check(word.contains("System.currentTimeMillis() > o.until()"), "AiClanRecruit.onWord: the offer's own time (2 h), no 15 s request");
		check(src(root, "AiClanRecruit.java").contains("System.currentTimeMillis() + (2 * 3_600_000L)"), "the offer lives 2 hours");
		final String manager = src(root, "AiBotManager.java");
		check(manager.contains("AiClanRecruit.onWord(_bots.get(target.getName().toLowerCase()), sender, text)"), "AiBotManager.heard: a whisper goes to onWord");
		check(manager.contains("if (!party && AiClanRecruit.onWord(null, sender, text))"), "AiBotManager.heard: a line said aloud goes to onWord");
		check(src(root, "AiClanTrial.java").contains("AiClanCore.invite(me, player, true)"), "AiClanTrial: 'take me into the clan' after a passed trial joins at once too");
	}

	// ---------------------------------------------------------------- the last heal of a mage (owner 28.12, ADR-1003)

	private static AiLastHeal.Mate mate(int hp, boolean healer, int mp, int dist)
	{
		return new AiLastHeal.Mate(hp, false, healer, mp, dist);
	}

	private static void lastHeal(Path root) throws Exception
	{
		final AiLastHeal.Mate me = mate(80, false, 40, 0);
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 300)), 800) == 1, "last heal: no healer in the party - the mage saves the fighter at 9 %");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(40, false, 0, 300)), 800) == -1, "last heal: a fighter at 40 % is not dying - the mage goes on with its own");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 300), mate(100, true, 60, 400)), 800) == -1, "last heal: a healer with mana is near - its work");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 300), mate(100, true, 5, 400)), 800) == 1, "last heal: the healer is out of mana - the mage heals");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 300), mate(100, true, 60, 3000)), 800) == 1, "last heal: the healer is far away - the mage heals");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 300), new AiLastHeal.Mate(0, true, true, 60, 100)), 800) == 1, "last heal: the healer is dead - the mage heals");
		check(AiLastHeal.pick(false, true, true, List.of(me, mate(9, false, 0, 300)), 800) == -1, "last heal: not in a fight with players (owner 28.12)");
		check(AiLastHeal.pick(false, false, false, List.of(me, mate(9, false, 0, 300)), 800) == -1, "last heal: no heal ready or no mana for it - nothing");
		check(AiLastHeal.pick(true, true, false, List.of(me, mate(9, false, 0, 300)), 800) == -1, "last heal: a healer has its own reflex");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 1500)), 800) == -1, "last heal: the dying one is out of the heal's reach");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(12, false, 0, 300), mate(6, false, 0, 500)), 800) == 2, "last heal: of two dying ones - the lower");
		check(AiLastHeal.pick(false, true, false, List.of(mate(8, false, 40, 0)), 800) == 0, "last heal: the mage alone at 8 % heals itself");
		check(AiLastHeal.pick(false, true, false, List.of(me, new AiLastHeal.Mate(0, true, false, 0, 100)), 800) == -1, "last heal: a dead one is not healed");
		check(AiLastHeal.low(AiLastHeal.HP_PCT, false) && !AiLastHeal.low(AiLastHeal.HP_PCT + 1, false) && !AiLastHeal.low(0, true) && (AiLastHeal.HP_PCT >= 10) && (AiLastHeal.HP_PCT <= 20), "last heal: about 10 % (owner 28.12), a margin for the cast");
		// The review of 28.12: a wall, a refused cast, the clan mates.
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, AiLastHeal.UNSEEN)), 800) == -1, "last heal: the dying one behind a wall is not tried");
		check(AiLastHeal.pick(false, true, false, List.of(me, mate(9, false, 0, 300), mate(100, true, 60, AiLastHeal.UNSEEN)), 800) == 1, "last heal: a healer behind a wall is as good as none");
		check((AiLastHeal.fails(1, false, false, 1000) == 1) && !AiLastHeal.backsOff(1) && AiLastHeal.backsOff(AiLastHeal.TRIES), "last heal: " + AiLastHeal.TRIES + " tries in a row that started nothing - it gives up");
		check(AiLastHeal.fails(1, true, false, 1000) == 0, "last heal: a heal being cast clears the count of failed tries");
		check(AiLastHeal.fails(1, false, true, 1000) == 0, "last heal: the HP of the dying one went up - the heal works, the count is cleared");
		check(AiLastHeal.fails(1, false, false, AiLastHeal.TRY_GAP_MS + 1) == 0, "last heal: an old try is forgotten");
		check((AiLastHeal.BACK_OFF_MS >= 5_000) && (AiLastHeal.BACK_OFF_MS <= 30_000), "last heal: the pause after the refused tries is seconds, not minutes");
		final String rule = new String(Files.readAllBytes(root.resolve("src/aibots/AiLastHeal.java")), StandardCharsets.UTF_8);
		check(!rule.contains("import org.l2jmobius"), "AiLastHeal is a logic file: no import of the core");
		final String combat = new String(Files.readAllBytes(root.resolve("src/aibots/AiCombat.java")), StandardCharsets.UTF_8).replace("\r\n", "\n");
		check(combat.indexOf("if (lastHeal(me))") < combat.indexOf("if (me.isCastingNow())\n\t\t\t{\n\t\t\t\treturn;\n\t\t\t}\n\t\t\tif (_bot.getHunt().isFleeing())") && (combat.indexOf("if (lastHeal(me))") > 0), "the last heal is looked at before the wait for the end of a cast");
		check(combat.contains("if ((_enemy != null) || isFleeing() || AiGroup.isHealer(me) || AiSiege.busy(_bot) || (now < _lastHealMute))\n\t\t{\n\t\t\treturn false;"), "no last heal in a fight with players, on a run, in a siege, by a healer");
		check(combat.contains("if (healRuns)\n\t\t{\n\t\t\treturn true;") && combat.contains("me.abortCast();") && combat.contains("if (AiLastHeal.backsOff(_lastHealFails))") && combat.contains("canSeeTarget(me, m) ? (int) me.calculateDistance3D(m) : AiLastHeal.UNSEEN") && combat.contains("(c.getClanId() == me.getClanId()) && AiLastHeal.low("), "a heal being cast goes on; another cast is stopped for the heal");
		check(combat.contains("return false; // The usual tick: nobody is dying, nothing more is looked at."), "nobody dying - the tick costs one look at the party's HP");
	}
}
