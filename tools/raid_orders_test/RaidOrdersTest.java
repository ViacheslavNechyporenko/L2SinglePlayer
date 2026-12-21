package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ADR-0058 (owner quiz 13.12): the orders to a clan raid - cancel and another boss. The pure rules - the words of a live chief
 * (AiClanTalk.raidOrder: cancel, the soft "отбой", another boss with its name, the lines that are no order), when a raid may be
 * cancelled or switched (AiRaid.mayCancel / maySwitch), the next boss (AiRaid.nextBoss), the answers to the chief (AiClanTalk.raidAnswer),
 * the GM's raid row on the board (AiClanBoard.raidRowHtml, the client's HTML rules) - and the wiring by the text of src\aibots (the
 * project root is found upwards from the harness classes or the working folder; line endings do not matter).
 * No game, no database, no KB. The last line: "RAID ORDERS TEST ALL OK (N)" or "RAID ORDERS TEST FAILED (K of N)".
 */
public final class RaidOrdersTest
{
	private static int _ok;
	private static int _bad;

	private static void check(boolean cond, String what)
	{
		if (cond)
		{
			_ok++;
		}
		else
		{
			_bad++;
			System.out.println("FAILED: " + what);
		}
	}

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			orders();
			chiefWords();
			phases();
			next();
			answers();
			html();
			wiring();
			System.out.println(_bad == 0 ? "RAID ORDERS TEST ALL OK (" + _ok + ")" : "RAID ORDERS TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("RAID ORDERS TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	// ---------------------------------------------------------------- the words of a live chief

	private static void order(String text, AiClanTalk.RaidOrderKind kind, String wish)
	{
		final AiClanTalk.RaidOrder o = AiClanTalk.raidOrder(text);
		check(o != null, "raidOrder never returns null: '" + text + "'");
		if (o == null)
		{
			return;
		}
		check(o.kind() == kind, "'" + text + "' is " + kind + " (got " + o.kind() + ")");
		if ((kind == AiClanTalk.RaidOrderKind.OTHER) || (kind == AiClanTalk.RaidOrderKind.OTHER_SOFT))
		{
			check(o.wish().equals(wish), "'" + text + "': the boss word is '" + wish + "' (got '" + o.wish() + "')");
		}
		else
		{
			check(o.wish().isEmpty(), "'" + text + "': no boss word (got '" + o.wish() + "')");
		}
	}

	private static AiClanTalk.RaidOrderKind none0()
	{
		return AiClanTalk.RaidOrderKind.NONE;
	}

	private static void orders()
	{
		final AiClanTalk.RaidOrderKind cancel = AiClanTalk.RaidOrderKind.CANCEL;
		for (String s : new String[]
		{
			"отмена рейда",
			"Отмена рейда!",
			"ОТМЕНА РЕЙДА",
			"отмени рейд",
			"отменяем рейд",
			"отменить рейд",
			"рейд отменяется",
			"рейд отменён",
			"Рейд отменен.",
			"cancel raid",
			"Raid cancel",
			"CANCEL RAID!!!",
			"отбой рейда",
			"всё, отмена рейда",
			"народ, рейд отменяется, расходимся"
		})
		{
			order(s, cancel, "");
		}
		final AiClanTalk.RaidOrderKind soft = AiClanTalk.RaidOrderKind.CANCEL_SOFT;
		for (String s : new String[]
		{
			"отбой",
			"Отбой!",
			"ОТБОЙ",
			"ладно, отбой",
			"отбой всем",
			"  отбой.  "
		})
		{
			order(s, soft, "");
		}
		final AiClanTalk.RaidOrderKind other = AiClanTalk.RaidOrderKind.OTHER;
		for (String s : new String[]
		{
			"другой рб",
			"Другого РБ!",
			"другой босс",
			"другого босса",
			"другой владыка",
			"другого владыку",
			"смени рб",
			"сменим босса",
			"меняем владыку",
			"other rb",
			"Other boss"
		})
		{
			order(s, other, "");
		}
		order("другой рб Core", other, "core");
		order("другой рб: Queen Ant!", other, "queen ant");
		order("давай другого босса, пошли на Core", other, "core");
		order("other rb - go to Zaken", other, "zaken");
		// "Смени цель" is ordinary speech too (about a mob): the soft kind, an order only while the clan has a raid.
		final AiClanTalk.RaidOrderKind otherSoft = AiClanTalk.RaidOrderKind.OTHER_SOFT;
		for (String s : new String[]
		{
			"смени цель",
			"меняем цель",
			"другая цель нужна, смени цель",
			"change target",
			"switch target",
			"menyaem cel",
			"smeni tsel"
		})
		{
			order(s, otherSoft, "");
		}
		order("смени цель на Orfen", otherSoft, "orfen");
		order("smeni cel na Orfen", otherSoft, "orfen");
		order("change target to Core", otherSoft, "core");
		order("не меняй цель", none0(), "");
		order("смени цель?", none0(), "");
		final AiClanTalk.RaidOrderKind none = AiClanTalk.RaidOrderKind.NONE;
		for (String s : new String[]
		{
			"не отменяй рейд",
			"не отбой",
			"не надо другой рб",
			"don't cancel raid",
			"отмена рейда?",
			"другой рб?",
			"отбой?",
			"в другой раз",
			"отбойный молоток",
			"рейд на Core",
			"когда рейд?",
			"другой раз сходим",
			"отбой тревоги",
			"отмена",
			"все на рб",
			"идём на рб Core",
			"все на рб другой раз",
			"рейд",
			"",
			"   ",
			null
		})
		{
			order(s, none, "");
		}
		// The owner types in Latin letters (the NA client has no Cyrillic input): the same orders in translit.
		for (String s : new String[]
		{
			"otmena reida",
			"Otmena reida!",
			"otmeni reid",
			"otmenyaem reid",
			"reid otmenyaetsya",
			"otboi reida",
			"otboy reyda",
			"vse, otmena reida"
		})
		{
			order(s, cancel, "");
		}
		for (String s : new String[]
		{
			"otboi",
			"Otboy!",
			"ladno, otboi",
			"otboi vsem"
		})
		{
			order(s, soft, "");
		}
		for (String s : new String[]
		{
			"drugoi rb",
			"drugoy rb",
			"drugogo bossa",
			"smeni bossa",
			"smenim rb"
		})
		{
			order(s, other, "");
		}
		order("drugoi rb Core", other, "core");
		order("davai drugogo bossa, poshli na Malex", other, "malex");
		for (String s : new String[]
		{
			"ne otmenyai reid",
			"ne otboi",
			"otmena reida?",
			"vse na rb",
			"idem na rb Core",
			"v drugoi raz",
			"otmena"
		})
		{
			order(s, none, "");
		}
	}

	// ---------------------------------------------------------------- the old commands of a live chief: Cyrillic and Latin both

	private static boolean finds(String field, String line) throws ReflectiveOperationException
	{
		final java.lang.reflect.Field f = AiClanTalk.class.getDeclaredField(field);
		f.setAccessible(true);
		return ((Pattern) f.get(null)).matcher(line).find();
	}

	/**
	 * The commands of a live chief are regular expressions with word boundaries. Since JDK 19 a boundary next to a Cyrillic letter is
	 * found only with the flag UNICODE_CHARACTER_CLASS - without it "все на рб" never matched while "vse na rb" did.
	 */
	private static void chiefWords() throws ReflectiveOperationException
	{
		final String[][] lines =
		{
			{"RAID", "все на рб", "vse na rb"},
			{"RAID", "ребята, идём на босса Malex", "idem na bossa Malex"},
			{"REPORT", "казна", "kazna"},
			{"REPORT", "отчёт", "otchet"},
			{"KICK", "кик Tester", "kick Tester"},
			{"OFFICER", "Tester офицер", "Tester oficer"},
			{"SIEGE", "на осаду Giran", "na osadu Giran"},
			{"SIEGE", "осада", "osada"},
			{"WAR", "вар StormSpider", "var StormSpider"},
			{"WAR", "объявляем войну StormSpider", "obyavlyaem voinu StormSpider"},
			{"PEACE", "мир StormSpider", "mir StormSpider"},
			{"COLLECT", "скидываемся на герб 500к", "skidyvaemsya na gerb 500k"}
		};
		for (String[] l : lines)
		{
			check(finds(l[0], l[1]), l[0] + " hears the Cyrillic line '" + l[1] + "'");
			check(finds(l[0], l[2]), l[0] + " hears the Latin line '" + l[2] + "'");
		}
		for (String f : new String[]
		{
			"RAID",
			"REPORT",
			"KICK",
			"OFFICER",
			"SIEGE",
			"WAR",
			"PEACE"
		})
		{
			check(!finds(f, "привет, как дела у клана"), f + " does not hear an ordinary Cyrillic line");
			check(!finds(f, "отмена рейда"), f + " does not hear the cancel order");
			check(!finds(f, "другой рб"), f + " does not hear the other-boss order");
		}
		check(!finds("RAID", "навсегда на рбшку"), "RAID: no match inside longer Cyrillic words");
		check(!finds("REPORT", "казначей"), "REPORT: 'казначей' is not 'казна'");
	}

	// ---------------------------------------------------------------- phases and the next boss

	private static void phases()
	{
		check(AiRaid.mayCancel(AiRaid.Phase.GATHER), "cancel: GATHER yes");
		check(AiRaid.mayCancel(AiRaid.Phase.BUFF), "cancel: BUFF yes");
		check(AiRaid.mayCancel(AiRaid.Phase.FIGHT), "cancel: FIGHT yes");
		check(!AiRaid.mayCancel(AiRaid.Phase.LOOT), "cancel: LOOT no (the boss is dead, the share would be lost)");
		check(!AiRaid.mayCancel(AiRaid.Phase.SHARE), "cancel: SHARE no");
		check(!AiRaid.mayCancel(null), "cancel: no phase - no");
		for (boolean epic : new boolean[]
		{
			false,
			true
		})
		{
			check(AiRaid.maySwitch(AiRaid.Phase.GATHER, epic) == !epic, "switch: GATHER " + (epic ? "epic no" : "yes"));
			check(AiRaid.maySwitch(AiRaid.Phase.BUFF, epic) == !epic, "switch: BUFF " + (epic ? "epic no" : "yes"));
			check(!AiRaid.maySwitch(AiRaid.Phase.FIGHT, epic), "switch: FIGHT no" + (epic ? " (epic)" : ""));
			check(!AiRaid.maySwitch(AiRaid.Phase.LOOT, epic), "switch: LOOT no" + (epic ? " (epic)" : ""));
			check(!AiRaid.maySwitch(AiRaid.Phase.SHARE, epic), "switch: SHARE no" + (epic ? " (epic)" : ""));
		}
		check(AiRaid.Phase.values().length == 5, "five phases are decided (" + AiRaid.Phase.values().length + ")");
	}

	private static void next()
	{
		check(AiRaid.nextBoss(List.of(), 7, Set.of()) == -1, "next: no candidates - none");
		check(AiRaid.nextBoss(null, 7, Set.of()) == -1, "next: null list - none");
		check(AiRaid.nextBoss(List.of(7), 7, Set.of()) == -1, "next: only the current one - none");
		check(AiRaid.nextBoss(List.of(1, 2, 3), 9, Set.of(1, 2, 3)) == -1, "next: every candidate refused - none");
		check(AiRaid.nextBoss(List.of(7, 1, 2, 3), 7, Set.of(1, 2, 3)) == -1, "next: the current and the refused - none");
		check(AiRaid.nextBoss(List.of(1, 2, 3), 1, Set.of()) == 2, "next: the one after the current");
		check(AiRaid.nextBoss(List.of(3, 1, 2), 9, Set.of(3)) == 1, "next: the order of the candidates (best first), refused skipped");
		check(AiRaid.nextBoss(List.of(5, 4), 9, null) == 5, "next: no refused set - the best one");
		check(AiRaid.nextBoss(List.of(5, 4), 5, null) == 4, "next: no refused set, not the current");
		final List<Integer> ids = List.of(10, 20, 30, 40);
		final Set<Integer> tried = new LinkedHashSet<>(Set.of(20));
		final List<Integer> order = new ArrayList<>();
		for (int id = AiRaid.nextBoss(ids, 10, tried); id >= 0; id = AiRaid.nextBoss(ids, 10, tried))
		{
			order.add(id);
			tried.add(id);
		}
		check(order.equals(List.of(30, 40)), "next: walking the list as switchBoss does gives 30, 40 (got " + order + ")");
	}

	// ---------------------------------------------------------------- the answers to a live chief

	private static void answers()
	{
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.OK, "Boss", 40, AiRaid.Phase.GATHER), "").isEmpty(), "answer OK: nothing (the clan chat says it)");
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.NO_RAID, "", 0, null), "").equals("Рейда сейчас нет."), "answer NO_RAID");
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.TOO_LATE, "Boss", 40, AiRaid.Phase.LOOT), "").equals("Поздно: владыка уже убит, идёт делёж."), "answer TOO_LATE at the loot");
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.TOO_LATE, "Boss", 40, AiRaid.Phase.SHARE), "").equals("Поздно: владыка уже убит, идёт делёж."), "answer TOO_LATE at the share");
		final String fight = AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.TOO_LATE, "Boss", 40, AiRaid.Phase.FIGHT), "");
		check(fight.contains("бой") && fight.contains("Boss") && !fight.contains("убит"), "answer TOO_LATE in the fight: the fight is on, the boss alive (" + fight + ")");
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.EPIC, "Boss", 80, AiRaid.Phase.GATHER), "").equals("Эпика не меняем."), "answer EPIC");
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.NO_OTHER, "Boss", 40, AiRaid.Phase.GATHER), "").equals("Другого подходящего владыки нет — остаёмся на Boss."), "answer NO_OTHER names the kept boss");
		check(AiClanTalk.raidAnswer(new AiRaid.OrderResult(AiRaid.OrderCode.NO_SUCH_BOSS, "Boss", 40, AiRaid.Phase.GATHER), "corx").contains("corx"), "answer NO_SUCH_BOSS names the word");
		for (AiRaid.OrderCode c : AiRaid.OrderCode.values())
		{
			final String a = AiClanTalk.raidAnswer(new AiRaid.OrderResult(c, "Boss", 40, AiRaid.Phase.GATHER), "x");
			check((c == AiRaid.OrderCode.OK) == a.isEmpty(), "answer " + c + ": " + (c == AiRaid.OrderCode.OK ? "empty" : "a line"));
		}
	}

	// ---------------------------------------------------------------- the GM's raid row (CLAUDE.md 4b)

	private static int count(String text, String part)
	{
		int n = 0;
		for (int i = text.indexOf(part); i >= 0; i = text.indexOf(part, i + part.length()))
		{
			n++;
		}
		return n;
	}

	private static void html()
	{
		for (int w : new int[]
		{
			620,
			950
		})
		{
			for (boolean cancel : new boolean[]
			{
				false,
				true
			})
			{
				for (boolean other : new boolean[]
				{
					false,
					true
				})
				{
					final String h = AiClanBoard.raidRowHtml(w, "Ironclaw: Some Boss (40) - GATHER, squads 1, people 9", 268436001, cancel, other);
					final String tag = "row " + w + (cancel ? " +Cancel" : "") + (other ? " +Other RB" : "");
					check((count(h, "<table") == 1) && (count(h, "</table>") == 1), tag + ": one table (no nesting)");
					check((count(h, "<tr>") == 1) && (count(h, "</tr>") == 1), tag + ": one row");
					check(!Pattern.compile("<td[^>]*>\\s*</td>").matcher(h).find(), tag + ": no empty cell");
					check(!h.toLowerCase().contains("bgcolor"), tag + ": no bgcolor");
					check(!h.contains("<a "), tag + ": no links");
					int sum = 0;
					int cells = 0;
					final Matcher td = Pattern.compile("<td width=(\\d+)>").matcher(h);
					while (td.find())
					{
						sum += Integer.parseInt(td.group(1));
						cells++;
					}
					check(cells == 3, tag + ": three cells with a width (" + cells + ")");
					check(sum <= w, tag + ": the cells " + sum + " fit the page " + w);
					final Matcher b = Pattern.compile("<button value=\"([^\"]*)\"[^>]*? width=(\\d+) height=(\\d+)").matcher(h);
					int buttons = 0;
					while (b.find())
					{
						buttons++;
						check(!b.group(1).isBlank(), tag + ": a button has a value");
						check(b.group(2).equals("66") && b.group(3).equals("21"), tag + ": '" + b.group(1) + "' in the native size of smallbutton2 (66 x 21)");
					}
					check(buttons == ((cancel ? 1 : 0) + (other ? 1 : 0)), tag + ": " + buttons + " buttons");
					check(count(h, "<td width=80><button") == buttons, tag + ": every button in an 80 px cell (not narrower than the button)");
					check(h.contains("value=\"Cancel\"") == cancel, tag + ": Cancel " + (cancel ? "shown" : "absent"));
					check(h.contains("bypass admin_aibot panel clans raidcancel 268436001") == cancel, tag + ": Cancel bypass");
					check(h.contains("value=\"Other RB\"") == other, tag + ": Other RB " + (other ? "shown" : "absent"));
					check(h.contains("bypass admin_aibot panel clans raidother 268436001") == other, tag + ": Other RB bypass");
					check(count(h, "<td width=80>&nbsp;</td>") == (2 - buttons), tag + ": a cell without its button holds a space");
					check(h.chars().allMatch(c -> c < 128), tag + ": ASCII only (the board has no Cyrillic)");
				}
			}
		}
		final String longRow = AiClanBoard.raidRowHtml(620, "x".repeat(300), 1, true, true);
		check(longRow.contains("...") && !longRow.contains("x".repeat(121)), "a long text is cut to 120");
		final String noText = AiClanBoard.raidRowHtml(620, null, 1, false, false);
		check(!Pattern.compile("<td[^>]*>\\s*</td>").matcher(noText).find() && noText.contains(">-</font>"), "no text - a dash, no empty cell");
	}

	// ---------------------------------------------------------------- the wiring by the text of the sources

	private static void wiring() throws IOException
	{
		final Path root = projectRoot();
		check(root != null, "the project root (src\\aibots\\AiRaid.java) is found from the harness classes or the working folder");
		if (root == null)
		{
			return;
		}
		final Path src = root.resolve("src").resolve("aibots");

		final String talk = read(src.resolve("AiClanTalk.java"));
		final String command = body(talk, "private static boolean command(AiClan.State s, Clan clan, Player sender, String text)");
		check(!command.isEmpty(), "AiClanTalk.command is found");
		final int orderAt = command.indexOf("raidOrder(text)");
		final int raidAt = command.indexOf("RAID.matcher(text)");
		check((orderAt >= 0) && (raidAt >= 0) && (orderAt < raidAt), "command: the raid orders are read before the raid call (RAID.matcher)");
		check(command.contains("AiRaid.cancel(clan.getId(), sender.getName())"), "command: cancel by the clan's id, the chief's name for the log");
		check(command.contains("AiRaid.switchBoss(clan.getId(), order.wish(), sender.getName())"), "command: another boss with the word of the chief");
		check(flat(command).contains("(order.kind() == RaidOrderKind.CANCEL_SOFT) && AiRaid.hasRaid(clan.getId())"), "command: a lone 'отбой' only while the clan has a raid");
		check(flat(command).contains("(order.kind() == RaidOrderKind.OTHER_SOFT) && AiRaid.hasRaid(clan.getId())"), "command: 'смени цель' only while the clan has a raid");
		check(command.contains("AiClanCore.tell(sender, raidAnswer("), "command: a failed order is answered to the chief");
		check(talk.contains("AiClan.everyBot(clan)") && talk.contains("в академии — офицером быть не может"), "AiClanTalk keeps the academy lines of ADR-0058");

		final String raid = read(src.resolve("AiRaid.java"));
		final String lower = raid.toLowerCase();
		check(!lower.contains("blacklist") && !lower.contains("black list") && !lower.contains("black-list"), "AiRaid: no blacklist of bosses (owner quiz 13.12)");
		check(!lower.contains("чёрный список") && !lower.contains("черный список"), "AiRaid: no 'чёрный список' of bosses");
		final String cancel = body(raid, "static OrderResult cancel(int clanId, String who)");
		check(!cancel.isEmpty(), "AiRaid.cancel is found");
		check(!cancel.contains("teleportToTown"), "cancel: nobody is sent to town");
		check(flat(cancel).contains("if (!mayCancel(phase))") && flat(cancel).contains("end(r, false, \"отменён\","), "cancel: the phase gate, then the end with who cancelled");
		check(cancel.contains("synchronized (ORDERS)"), "cancel: one order at a time");
		final String end = body(raid, "private static boolean end(Raid r, boolean won, String why, String cancelledBy)");
		check(!end.isEmpty(), "AiRaid.end with cancelledBy is found");
		check(flat(end).startsWith("private static boolean end(Raid r, boolean won, String why, String cancelledBy) { if (!RAIDS_OF.remove(r.clanId, r))"), "end: only the raid still in the map is ended (no double end, no end of a replaced raid)");
		check(flat(end).contains("if (!won && !cancelled) { for (AiBot b : members(r)) { if (!b.getPlayer().isDead()) { b.teleportToTown("), "end: town only for a failed raid that was not cancelled");
		check(count(raid, "teleportToTown(") == 1, "AiRaid: one teleportToTown in the file (the failed raid)");
		check(flat(end).contains("if (cancelled || !won) {") && flat(end).contains("for (AiBot b : members(r)) { disperse(r, b,"), "end: a cancel and a failed raid (ADR-0090) let the members go where they stand");
		final String disperse = body(raid, "private static void disperse(Raid r, AiBot b, String why)");
		check(!disperse.isEmpty() && !disperse.contains("teleportToTown") && disperse.contains("dropFight(why)") && disperse.contains("getGroup().leave(why, false)"), "disperse: the boss dropped the usual way, out of the raid party, no town");
		final String sw = body(raid, "static OrderResult switchBoss(int clanId, String wish, String who)");
		check(!sw.isEmpty(), "AiRaid.switchBoss is found");
		check(sw.contains("synchronized (ORDERS)"), "switchBoss: one order at a time");
		check(sw.contains("old.epicId > 0") && sw.contains("maySwitch(phase, false)"), "switchBoss: no epic, only GATHER / BUFF");
		check(sw.contains("plan(nu, boss, new ArrayList<>(people), clan, false)"), "switchBoss: the same people, no new call for helpers");
		check(sw.contains("RAIDS_OF.replace(clanId, old, nu)"), "switchBoss: the raid is replaced atomically");
		check(sw.contains("nextBoss(ids, old.bossId, skip)") && sw.contains("new LinkedHashSet<>(old.refused)"), "switchBoss: the next candidate, none refused in this raid");
		final String carry = body(raid, "private static void carry(Raid old, Raid nu, Npc boss)");
		check(carry.contains("nu.refused.add(old.bossId)") && carry.contains("nu.live.addAll(old.live)") && carry.contains("old.help.getOrDefault(n, Help.CLAN)") && carry.contains("old.before.get(n)"), "carry: refused, live helpers, help marks, bags before");
		final String adopt = body(raid, "private static void adopt(Raid old, Raid nu, AiClan.State s, Clan clan, Npc boss, String who)");
		check(!adopt.isEmpty() && !adopt.contains("teleportToTown"), "adopt: nobody is sent to town");
		final String orders = sw + carry + adopt;
		check(!orders.contains("raidCount") && !orders.contains("raidAt"), "another boss leaves the clan's raid count and time alone");
		check(adopt.contains("MEMBER.put(n.toLowerCase(), clan.getId())") && adopt.contains("release(old, n, s, clan, gaveAway, false,"), "adopt: the members follow the new raid, the ones not taken are let go");
		check(flat(body(raid, "private static void phaseTick(Raid r, long now)")).contains("{ if (RAIDS_OF.get(r.clanId) != r) { return;"), "phaseTick: a raid cancelled or replaced since the tick's list is left alone");
		check(raid.contains("final Set<Integer> refused = new LinkedHashSet<>();"), "the refused bosses live in the raid object (one raid only)");
		check(!raid.contains("static final Set<Integer> REFUSED") && !raid.contains("Map<Integer, Set<Integer>> REFUSED"), "no refused bosses kept beyond one raid");

		// P5 (ADR-0059): the RAID lines of the debug log - one helper, the category "RAID", lines at the call, the phases, the end and the orders.
		// ADR-0089: the helper is package-private - AiRaidGather (the gathering, taken out of AiRaid) writes its RAID lines through it.
		final String dbg = body(raid, "static void dbg(String who, String message)");
		check(!dbg.isEmpty(), "AiRaid.dbg (the RAID line helper) is found");
		check(dbg.contains("if (AiDebugLog.on())") && dbg.contains("AiDebugLog.log(") && dbg.contains("\"RAID\""), "dbg: checks AiDebugLog.on() and writes the category RAID");
		check(!raid.replace(dbg, "").contains("\"RAID\""), "AiRaid: the category RAID is written only by dbg (no on() spread over the file)");
		check(count(raid, "AiDebugLog.log(") == 2, "AiRaid: two AiDebugLog.log calls - dbg and the old COMBAT line (" + count(raid, "AiDebugLog.log(") + ")");
		final String call = body(raid, "private static boolean call(AiClan.State s, Clan clan, AiBot chief, Player liveCaller, String wish, Epic epic)");
		check(!call.isEmpty() && call.contains("dbg(by, \"raid call in clan ") && (count(call, "dbg(by, ") == 3), "call: a RAID line for the call (willing) and for each failure (" + count(call, "dbg(by, ") + ")");
		final String startBody = body(raid, "private static void start(Raid r, AiClan.State s, Clan clan, AiBot chief, Npc boss)");
		check(startBody.contains("\"raid called by \"") && startBody.contains("dbgSquads(r)"), "start: the RAID line of the call (boss, people, rally) and the squads with the roads");
		final String phase = body(raid, "private static void phaseTick(Raid r, long now)");
		check(phase.contains("\"phase GATHER -> BUFF: \"") && phase.contains("\"phase BUFF -> FIGHT after \"") && phase.contains("dbgParties(r)"), "phaseTick: a RAID line at each change of phase, the parties before the pull");
		check(count(phase, "dbgStatus(r, boss, now)") == 2, "phaseTick: the status line in GATHER and in FIGHT");
		final String status = body(raid, "private static void dbgStatus(Raid r, Npc boss, long now)");
		check(status.contains("((now - r.dbgStatusAt) < 60_000)") && status.contains("r.dbgStatusAt = now;") && status.contains("\"waiting \""), "dbgStatus: at most once a minute a raid, 'waiting' in GATHER");
		final String endAt = flat(end);
		check(endAt.contains("dbgEnd(r, s, won, why, cancelledBy);") && (endAt.indexOf("dbgEnd(") > endAt.indexOf("if (!RAIDS_OF.remove(r.clanId, r))")), "end: the RAID end line only for the raid really ended");
		check(body(raid, "private static void dbgEnd(Raid r, AiClan.State s, boolean won, String why, String cancelledBy)").contains("\"END \""), "dbgEnd: the END line");
		check(cancel.contains("dbg(r.caller, tag(r) + \"cancel ordered by \""), "cancel: a RAID line with who and the phase");
		check(sw.contains("\"boss switched by \"") && sw.contains("dbgSquads(nu)") && sw.contains("\"another boss ordered by \""), "switchBoss: RAID lines of the order and of the new boss");
		check(body(raid, "static boolean botTick(AiBot bot, Player me)").contains("dbg(bot.getName(), tag(r) + \"gave up the road to the rally"), "botTick: a bot who gives up the road - a RAID line under its name");
		final String debugLog = read(src.resolve("AiDebugLog.java"));
		final int classAt = debugLog.indexOf("public final class AiDebugLog");
		final int catsAt = debugLog.indexOf(" * Categories:");
		check((catsAt >= 0) && (classAt > catsAt) && debugLog.substring(catsAt, classAt).contains(" RAID"), "AiDebugLog: RAID in the categories of the class comment");

		final String manager = read(src.resolve("AiBotManager.java"));
		check(manager.contains("case \"raid\":"), "AiBotManager: //aibot raid");
		check(manager.contains("AiRaid.cancel(clanId, \"ГМ\")") && manager.contains("AiRaid.switchBoss(clanId, bossWord, \"ГМ\")"), "AiBotManager: raid cancel / other");
		check(manager.contains("raid | raid cancel <clan> | raid other <clan> [boss name]"), "AiBotManager: the help line");

		final String board = read(src.resolve("AiClanBoard.java"));
		check(board.contains("abtn(\"Cancel\", \"clans raidcancel \" + clanId, 75)"), "AiClanBoard: the Cancel button");
		check(board.contains("abtn(\"Other RB\", \"clans raidother \" + clanId, 75)"), "AiClanBoard: the Other RB button");
		check(board.contains("case \"raidcancel\" ->") && board.contains("case \"raidother\" ->"), "AiClanBoard: the buttons are handled");
		check(flat(board).contains("AiRaid.mayCancel(r.phase()), AiRaid.maySwitch(r.phase(), r.epic())"), "AiClanBoard: the buttons by the phase rules");
	}

	/** The project root: upwards from the harness classes, then from the working folder; {@code null} = not found. */
	private static Path projectRoot()
	{
		final List<Path> starts = new ArrayList<>();
		try
		{
			starts.add(Paths.get(RaidOrdersTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
		}
		catch (Exception e)
		{
			System.out.println("note: the harness classes have no file location (" + e + "), the working folder is tried");
		}
		starts.add(Paths.get(System.getProperty("user.dir")));
		for (Path start : starts)
		{
			for (Path p = start.toAbsolutePath(); p != null; p = p.getParent())
			{
				if (Files.isRegularFile(p.resolve("src").resolve("aibots").resolve("AiRaid.java")))
				{
					return p;
				}
			}
		}
		return null;
	}

	/** A source as text with "\n" line ends whatever the file has. */
	private static String read(Path file) throws IOException
	{
		return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n');
	}

	/** The text of a method: from its signature to the first closing brace at one tab; "" when the signature is not found. */
	private static String body(String text, String signature)
	{
		final int from = text.indexOf(signature);
		if (from < 0)
		{
			return "";
		}
		final int to = text.indexOf("\n\t}\n", from);
		return to < 0 ? text.substring(from) : text.substring(from, to);
	}

	/** Every run of whitespace as one space. */
	private static String flat(String text)
	{
		return text.replaceAll("\\s+", " ");
	}
}
