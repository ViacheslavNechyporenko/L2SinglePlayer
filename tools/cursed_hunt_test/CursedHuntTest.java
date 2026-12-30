package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;

/** ADR-0111 harness: the hunters of a cursed weapon do not quarrel over a hunting place (run.ps1). No game, no database, no KB. */
public class CursedHuntTest
{
	private static int bad;

	private static void check(boolean c, String what)
	{
		System.out.println((c ? "  ok   " : "  FAIL ") + what);
		bad += c ? 0 : 1;
	}

	/** The rule holds on the source and is broken by the spoiled copy of it. */
	private static void wired(String src, String from, String to, Predicate<String> rule, String what)
	{
		check(rule.test(src), what);
		check(src.contains(from) && !rule.test(src.replace(from, to)), "spoiled: " + what);
	}

	private static String body(String src, String from, String to)
	{
		final int a = src.indexOf(from);
		final int b = a < 0 ? -1 : src.indexOf(to, a);
		return b < 0 ? "" : src.substring(a, b);
	}

	private static String read(String dir, String file) throws Exception
	{
		return Files.readString(Path.of(dir, file)).replace("\r\n", "\n");
	}

	public static void main(String[] args) throws Exception
	{
		final long min = 60_000L;
		final long now = 1_000 * min;
		check(AiCursed.HUNT_AFTER_MS == (3 * min), "a hunt counts 3 min after its end");
		check(!AiCursed.atHunt(0, 0, now), "never hunted - not a hunter");
		check(AiCursed.atHunt(now + (10 * min), 0, now), "on the hunt - a hunter");
		check(AiCursed.atHunt(now - min, 0, now), "the order ran out a minute ago - still one");
		check(!AiCursed.atHunt(now - (3 * min), 0, now), "the order ran out 3 min ago - no more");
		check(AiCursed.atHunt(0, now - (2 * min), now), "the holder fell 2 min ago - still one");
		check(!AiCursed.atHunt(0, now - (3 * min), now), "the holder fell 3 min ago - no more");
		check(AiCursed.atHunt(now + min, now - (60 * min), now), "an old hunt and a new one - a hunter");

		final String cursed = read(args[0], "AiCursed.java");
		final Predicate<String> both = s -> body(s, "static boolean huntDeath(", "\n\t}\n").contains("if (!atHunt(me, now) || !atHunt(killer, now))");
		wired(cursed, "!atHunt(me, now) || !atHunt(killer, now)", "!atHunt(me, now)", both, "both must be hunters - a stranger who kills a hunter starts a feud as before");
		wired(cursed, "|| AiClanCore.warFoes(me, killer))\n\t\t{\n\t\t\treturn false;", ")\n\t\t{\n\t\t\treturn false;", s -> body(s, "static boolean huntDeath(", "\n\t}\n").contains("AiClanCore.warFoes(me, killer)"), "a clan war's death stays one");
		wired(cursed, "HUNT_ENDED.put(name, System.currentTimeMillis());", "", s -> body(s, "private static void endHunt(", "\n\t}\n").contains("HUNT_ENDED.put("), "the end of a hunt is remembered");
		check((cursed.split("ORDERS\\.remove\\(", -1).length == 2) && !cursed.contains("ORDERS.values().removeIf"), "a hunt ends only by endHunt");
		check(cursed.contains("HUNT_ENDED.values().removeIf("), "the old ends are cleaned");

		final String manager = read(args[0], "AiBotManager.java");
		final Predicate<String> guarded = s ->
		{
			final String b = body(s, "final boolean swordHunt = AiCursed.huntDeath(", "AiClanWar.onWarKill(");
			final int feud = b.indexOf("AiFeud.onBotKilled(");
			final int own = b.indexOf("onKilledByPlayer(killer);");
			final int clan = b.indexOf("AiClanRecruit.onMemberKilled(");
			final int conflict = b.indexOf("AiConflict.onKilled(");
			final int g1 = b.indexOf("if (!swordHunt)");
			final int g2 = b.indexOf("if (!swordHunt)", g1 + 1);
			return (g1 > 0) && (g1 < feud) && (feud < own) && (own < g2) && (g2 < clan) && (clan < conflict);
		};
		wired(manager, "if (!swordHunt)", "if (true)", guarded, "no feud, no revenge of the clan, no giving way; the bot's own fight always ends");
		check(!body(manager, "if (!swordHunt)\n\t\t\t\t\t{\n\t\t\t\t\t\tAiFeud", "}").contains("onKilledByPlayer"), "the end of the victim's fight is outside the guard");
		check(manager.split("AiFeud\\.onBotKilled\\(", -1).length == 2, "a feud by a death starts in one place only");

		// ---- the truce between the hunters (25.12).
		check(!AiCursed.truce(null, null), "nobody - no truce");
		final Predicate<String> truce = s ->
		{
			final String b = body(s, "static boolean truce(", "\n\t}\n");
			return b.contains("me.isCursedWeaponEquipped() || foe.isCursedWeaponEquipped()") && b.contains("atHunt(me, now) && atHunt(foe, now) && !AiClanCore.warFoes(me, foe)");
		};
		wired(cursed, "|| foe.isCursedWeaponEquipped() ||", "||", truce, "the holder is out of the truce - every hunter hits him");
		wired(cursed, "atHunt(me, now) && atHunt(foe, now)", "atHunt(foe, now)", truce, "a stranger is no part of the truce");
		wired(cursed, "&& AiBotManager.getInstance().isBot(friend) && atHunt(enemy", "&& atHunt(enemy", s -> body(s, "static boolean holderAlone(", "\n\t}\n").contains("isBot(friend)"), "a live holder's friends help him as before");
		final String combat = read(args[0], "AiCombat.java");
		final Predicate<String> engage = s ->
		{
			final String b = body(s, "private synchronized void engage(Creature enemy, String reason, boolean pk)", "\n\t}\n");
			final int i = b.indexOf("AiCursed.truce(me, foe)");
			return (i > 0) && (i < b.indexOf("_enemy = enemy;")) && (i < b.indexOf("breakEscape("));
		};
		wired(combat, "(foe != null) && AiCursed.truce(me, foe)", "false", engage, "no fight with another hunter starts, whatever called it");
		final Predicate<String> hit = s ->
		{
			final int i = s.indexOf("a stray hit of another hunter");
			final int t = s.lastIndexOf("if (AiCursed.truce(me, enemy))", i);
			return (i > 0) && (t > 0) && ((i - t) < 80) && (i < s.indexOf(".onAttackedBy("));
		};
		wired(combat, "if (AiCursed.truce(me, enemy))\n\t\t{\n\t\t\treturn; // ADR-0111: a stray hit", "if (false)\n\t\t{\n\t\t\treturn; // ADR-0111: a stray hit", hit, "a stray hit - no answer and no grudge");
		wired(combat, "AiCursed.truce(me, enemy) || AiCursed.holderAlone(friend, enemy)", "false", s -> body(s, "void helpFriend(", "\n\t}\n").contains("AiCursed.truce(me, enemy) || AiCursed.holderAlone(friend, enemy)"), "no help against another hunter; the holder's friends stay out");
		wired(combat, "!_duel && AiCursed.truce(me, enemy.asPlayer())", "false", s -> body(s, "private void fightTick()", "\n\t}\n").contains("!_duel && AiCursed.truce(me, enemy.asPlayer())"), "a fight already going on between two hunters ends");
		wired(combat, "|| AiCursed.truce(me, step.target().asPlayer())", "", s -> body(s, "case SWITCH ->", "case GIVE_UP ->").contains("AiCursed.truce("), "the tactics switch to no other hunter");

		// ---- the gathering (25.12).
		check((AiCursed.WAIT_RANGE > (AiCursed.HOLDER_RANGE + 500)) && (AiCursed.GATHER_RANGE > AiCursed.WAIT_RANGE), "the hunters wait out of the holder's reach and count there");
		check((AiCursed.gatherNeed(90) == 15) && (AiCursed.gatherNeed(25) == 15) && (AiCursed.gatherNeed(13) == 8) && (AiCursed.gatherNeed(1) == 1) && (AiCursed.gatherNeed(0) == 1), "15 together, a small wave - 60 % of it");
		check(!AiCursed.charge(false, 0, 15, 10 * min, true), "nobody there - no attack");
		check(!AiCursed.charge(false, 14, 15, 30_000, false), "14 of 15 - wait");
		check(AiCursed.charge(false, 15, 15, 0, false), "15 - attack");
		check(AiCursed.charge(false, 3, 15, AiCursed.GATHER_MS, false), "waited 90 s - attack with those who are there");
		check(AiCursed.charge(false, 2, 15, 0, true), "he is on one of them - the others help at once");
		check(AiCursed.charge(true, 5, 15, 0, false) && !AiCursed.charge(true, 4, 15, 0, false), "attacking until fewer than a third is left, then gather again");
		check(AiCursed.charge(true, 1, 1, 0, false), "a lone hunter does not stop half way");
		final Predicate<String> waits = s ->
		{
			final String b = body(s, "private static boolean hunterTick(", "\n\t}\n");
			final int i = b.indexOf("!charging(o.weaponId(), holder, now)");
			return (i > b.indexOf("d <= FIGHT_RANGE")) && (i < b.indexOf("holder.getZ(), 600,"));
		};
		wired(cursed, "&& !charging(o.weaponId(), holder, now)", "", waits, "a hunter waits for the others before it comes near; next to him it fights as before");
		// ADR-0142 added the fifth place (goOnWith: a running fight goes on with one who already hits) after this harness was written.
		check(combat.split("[^.\\w]_enemy = ", -1).length == 6, "no new place sets the enemy of a fight");
		System.exit(bad == 0 ? 0 : 1);
	}
}
