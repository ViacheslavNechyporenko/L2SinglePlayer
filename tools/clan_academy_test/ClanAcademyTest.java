package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.entity.clan.Clan;

/**
 * ADR-0058 (owner quiz 13.12): the clan academy. The pure rules - the sub-unit of an invitation, the rank by the sub-unit, which parts
 * of the clan's life a pupil takes, how a pupil left the academy (graduated at the 2nd profession / expelled / nothing) - and the
 * wiring by the text of src\aibots: the invitation reads the sub-unit of the packet, the join mirrors RequestAnswerJoinPledge, the
 * shares, loans, duties, wars, officers are closed to a pupil, a graduate asks back at once without the 2-hour ban (the project root
 * is found upwards from the harness classes or the working folder; line endings do not matter).
 * No game, no database, no KB. The last line: "CLAN ACADEMY TEST ALL OK (N)" or "CLAN ACADEMY TEST FAILED (...)".
 */
public final class ClanAcademyTest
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
			units();
			parts();
			exits();
			wiring();
			System.out.println(_bad == 0 ? "CLAN ACADEMY TEST ALL OK (" + _ok + ")" : "CLAN ACADEMY TEST FAILED (" + _bad + " of " + (_ok + _bad) + ")");
			code = _bad == 0 ? 0 : 1;
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("CLAN ACADEMY TEST FAILED: " + e);
		}
		System.out.flush();
		System.exit(code);
	}

	/** The sub-units of the core and the rank a new member gets in each (RequestAnswerJoinPledge: academy 9, else 5). */
	private static void units()
	{
		check(Clan.SUBUNIT_ACADEMY == -1, "the core's academy is the sub-unit -1");
		check(AiClanCore.academyType(Clan.SUBUNIT_ACADEMY), "-1 is the academy");
		for (int type : new int[] {0, Clan.SUBUNIT_ROYAL1, Clan.SUBUNIT_ROYAL2, Clan.SUBUNIT_KNIGHT1, Clan.SUBUNIT_KNIGHT2, Clan.SUBUNIT_KNIGHT3, Clan.SUBUNIT_KNIGHT4})
		{
			check(!AiClanCore.academyType(type), "sub-unit " + type + " is not the academy");
			check(AiClanCore.gradeFor(type) == 5, "sub-unit " + type + ": rank 5 (" + AiClanCore.gradeFor(type) + ")");
		}
		check(AiClanCore.GRADE_ACADEMY == 9, "a pupil's rank is 9");
		check(AiClanCore.GRADE_MEMBER == 5, "a member's rank is 5");
		check(AiClanCore.gradeFor(Clan.SUBUNIT_ACADEMY) == 9, "academy: rank 9 (" + AiClanCore.gradeFor(Clan.SUBUNIT_ACADEMY) + ")");
		check(!AiClanCore.isAcademy(null), "no player - no pupil");
		check(!AiClanCore.isAcademy(null, "Somebody"), "no clan - no pupil");
		check(!AiClanCore.warFoes(null, null), "no players - no war");
		check(AiClanCore.academyCount(null) == 0, "no clan - no pupils to count");
		check(AiClanCore.academyNames(null).isEmpty(), "no clan - no pupil names");
	}

	/** Owner quiz 13.12: a pupil pays nothing and goes nowhere for the clan; he talks and gets help. */
	private static void parts()
	{
		final AiClanCore.ClanPart[] closed =
		{
			AiClanCore.ClanPart.SHARE,
			AiClanCore.ClanPart.LOAN,
			AiClanCore.ClanPart.RAID,
			AiClanCore.ClanPart.SIEGE,
			AiClanCore.ClanPart.WAR,
			AiClanCore.ClanPart.VOTE,
			AiClanCore.ClanPart.OFFICER,
			AiClanCore.ClanPart.ERRAND,
			AiClanCore.ClanPart.DUTY
		};
		for (AiClanCore.ClanPart part : closed)
		{
			check(!AiClanCore.partOpen(Clan.SUBUNIT_ACADEMY, part), "a pupil: " + part + " closed");
		}
		check(AiClanCore.partOpen(Clan.SUBUNIT_ACADEMY, AiClanCore.ClanPart.CHAT), "a pupil hears and answers the clan chat");
		check(AiClanCore.partOpen(Clan.SUBUNIT_ACADEMY, AiClanCore.ClanPart.HELP), "a pupil gets the clanmates' help and buffs");
		check(closed.length + 2 == AiClanCore.ClanPart.values().length, "every part is decided for a pupil: " + AiClanCore.ClanPart.values().length);
		for (int type : new int[] {0, Clan.SUBUNIT_ROYAL1, Clan.SUBUNIT_KNIGHT1})
		{
			for (AiClanCore.ClanPart part : AiClanCore.ClanPart.values())
			{
				check(AiClanCore.partOpen(type, part), "sub-unit " + type + ": " + part + " open");
			}
		}
		for (AiClanCore.ClanPart part : AiClanCore.ClanPart.values())
		{
			check(AiClanCore.may(null, part), "a clanless (or no) player: " + part + " not closed by the academy");
		}
	}

	/** How a pupil left: the core graduates him at the 2nd profession; out of the clan before it - expelled. */
	private static void exits()
	{
		check(AiClanLife.GRADUATION_CLASS_LEVEL == 2, "the graduation is the 2nd profession");
		for (int level = 0; level <= 3; level++)
		{
			check(AiClanLife.academyExit(false, false, level) == AiClanLife.AcademyExit.NONE, "not a pupil, clanless, class " + level + " - nothing");
			check(AiClanLife.academyExit(false, true, level) == AiClanLife.AcademyExit.NONE, "not a pupil, in a clan, class " + level + " - nothing");
			check(AiClanLife.academyExit(true, true, level) == AiClanLife.AcademyExit.NONE, "a pupil still in a clan, class " + level + " - nothing");
		}
		check(AiClanLife.academyExit(true, false, 2) == AiClanLife.AcademyExit.GRADUATED, "a pupil out of the clan at the 2nd profession - graduated");
		check(AiClanLife.academyExit(true, false, 3) == AiClanLife.AcademyExit.GRADUATED, "a pupil out of the clan at the 3rd profession - graduated");
		check(AiClanLife.academyExit(true, false, 1) == AiClanLife.AcademyExit.EXPELLED, "a pupil out of the clan at the 1st profession - expelled");
		check(AiClanLife.academyExit(true, false, 0) == AiClanLife.AcademyExit.EXPELLED, "a pupil out of the clan with the base class - expelled");
	}

	/** The wiring by the text of the sources. */
	private static void wiring() throws IOException
	{
		final Path root = projectRoot();
		check(root != null, "the project root (src\\aibots\\AiClanCore.java) is found from the harness classes or the working folder");
		if (root == null)
		{
			return;
		}
		final Path src = root.resolve("src").resolve("aibots");
		final String core = read(src.resolve("AiClanCore.java"));
		final String answer = flat(body(core, "static String answerClanInvite(Player bot, Player inviter, boolean yes)"));
		check(answer.contains("getRequestPacket() instanceof RequestJoinPledge request ? request.getPledgeType() : 0"), "the invitation: the sub-unit is read from the inviter's packet");
		check(answer.contains("checkClanJoinCondition(inviter, bot, type)"), "the invitation: the core's join condition for that sub-unit");
		check(answer.contains("join(clan, bot, type)"), "the invitation: the bot joins that sub-unit");
		check(!answer.contains("checkClanJoinCondition(inviter, bot, 0)"), "the invitation: no fixed main clan any more");
		final String join2 = flat(body(core, "static String join(Clan clan, Player p)"));
		check(join2.contains("return join(clan, p, 0);"), "the old join is the main clan");
		final String join3 = flat(body(core, "static String join(Clan clan, Player p, int pledgeType)"));
		check(!join3.isEmpty(), "join with a sub-unit is found");
		check(join3.contains("p.setPledgeType(pledgeType);"), "join: the sub-unit is set");
		check(join3.contains("p.setPowerGrade(gradeFor(pledgeType));"), "join: the rank by the sub-unit");
		check(join3.contains("if (academyType(pledgeType)) { p.setLvlJoinedAcademy(p.getLevel()); }"), "join: a pupil keeps the level he joined at (the core graduates him by it)");
		check(join3.indexOf("setLvlJoinedAcademy") < join3.indexOf("clan.addClanMember(p);"), "join: as the core - the academy level before addClanMember");
		check(join3.contains("getSubPledgeMembersCount(pledgeType) >= clan.getMaxNrOfMembers(pledgeType)"), "join: the limit of the sub-unit");
		check(join3.contains("clan.getSubPledge(pledgeType) == null"), "join: no such sub-unit - refused");
		final String grade = flat(body(core, "static void setGrade(Clan clan, String name, int grade)"));
		check(grade.contains("academyType(m.getPledgeType())"), "setGrade: a pupil keeps rank 9");
		final String foes = flat(body(core, "static boolean warFoes(Player a, Player b)"));
		check(foes.contains("!isAcademy(a) && !isAcademy(b) && mutualWar(a.getClan(), b.getClan())"), "warFoes: as the core - no war with a pupil on either side");
		check(flat(body(core, "static int academyCount(Clan clan)")).contains("getSubPledgeMembersCount(Clan.SUBUNIT_ACADEMY)"), "academyCount counts the academy sub-unit");

		final String clan = read(src.resolve("AiClan.java"));
		check(flat(body(clan, "static List<AiBot> bots(Clan clan)")).contains("return bots(clan, false);"), "AiClan.bots: the full members only (the safe default for duties)");
		check(flat(body(clan, "static List<AiBot> everyBot(Clan clan)")).contains("return bots(clan, true);"), "AiClan.everyBot: with the pupils");
		check(flat(body(clan, "static void promote(State s, Clan clan, String name, String by)")).contains("if (!mayLead(clan, name))"), "promote: a pupil is never an officer");
		check(flat(body(clan, "private static void officersTick(State s, Clan clan)")).contains("AiClanCore.members(clan, false)"), "officersTick: officers only from the full members");

		final String life = read(src.resolve("AiClanLife.java"));
		final String tick = flat(body(life, "static boolean tick(AiBot bot, Player p)"));
		check(tick.contains("academyWatch(bot, p);"), "the tick watches the academy");
		check(tick.contains("ClanPart.DUTY") && (tick.indexOf("ClanPart.DUTY") < tick.indexOf("AiSiege.botTick")), "the tick: no raid / siege / war / duty for a pupil");
		check(flat(body(life, "private static void share(AiBot bot, Player me")).contains("AiClanCore.may(me, AiClanCore.ClanPart.SHARE)"), "the share (entry and regular) is closed to a pupil");
		check(flat(body(life, "private static void loan(AiBot bot")).contains("AiClanCore.may(me, AiClanCore.ClanPart.LOAN)"), "the loan is closed to a pupil");
		final String watch = body(life, "static void academyWatch(AiBot bot, Player p)");
		check(watch.contains("AiClanRecruit.askBack(bot, s);"), "a graduate asks back at once");
		check(watch.contains("AcademyExit.EXPELLED") && watch.contains("onLeft("), "an expelled pupil leaves the usual way");
		check(!watch.contains("LEFT") && !watch.contains("left:"), "no 2-hour 'the clan does not take back' for a graduate");
		check(watch.contains("из академии клана"), "the clan's log and the bot's event name the academy");

		final String recruit = read(src.resolve("AiClanRecruit.java"));
		final String back = body(recruit, "static void askBack(AiBot b, AiClan.State s)");
		check(back.contains("Я выпустил") && back.contains("Возьмёте обратно в клан") && back.contains("Киньте приглашение — вступлю."), "askBack: the whisper to a live chief");
		check(back.contains("ASKED.put(key(b.getName()), clan.getId());"), "askBack: the next invitation is taken (ASKED)");
		check(back.contains("askToJoin(b, s, 1);"), "askBack: a bot chief decides by the usual rules");
		check(!back.contains("LEFT"), "askBack: no 2-hour ban");
		check(body(recruit, "private static void poach(AiClan.State s, Clan clan)").contains("AiClanCore.isAcademy(t)"), "no poaching of a pupil");
		check(body(recruit, "private static void press(AiClan.State s, Clan clan)").contains("AiClanCore.isAcademy(t)"), "no pressure on a pupil");
		check(flat(body(recruit, "static void answerPlayerInvite(AiBot bot, Player me, Player inviter)")).contains("AiClanLife.academyWatch(bot, me);"), "the pupil is remembered at joining");

		final String duty = read(src.resolve("AiClanDuty.java"));
		check(body(duty, "static boolean give(AiBot bot, Duty duty)").contains("AiClanCore.ClanPart.DUTY"), "no clan duty for a pupil");

		final String war = read(src.resolve("AiClanWar.java"));
		final String scan = body(war, "static void scan(AiBot bot, Player p)");
		check(scan.contains("AiClanCore.ClanPart.WAR"), "a pupil goes for no war enemy");
		check(scan.contains("AiClanCore.warFoes(p, o)") && !scan.contains("AiClanCore.mutualWar(clan, oc)"), "a pupil of the enemy is no war target");
		check(body(war, "static void onWarKill(Player killer, Player victim)").contains("AiClanCore.warFoes(killer, victim)"), "a kill with a pupil is no war kill");
		check(body(war, "private static void huntTick(AiClan.State s, Clan clan)").contains("targets.removeIf(AiClanCore::isAcademy);"), "the war hunters go for no pupil");

		check(body(read(src.resolve("AiCombat.java")), "static boolean white(Player me, Player foe)").contains("AiClanCore.warFoes(me, foe)"), "the karma rule: no war with a pupil (as Player#onKillUpdatePvPKarma)");
		check(body(read(src.resolve("AiClanTrial.java")), "static void onKill(Player killer, Player victim)").contains("AiClanCore.isAcademy(victim)"), "the clan trial counts no kill of a pupil");
		check(read(src.resolve("AiFeud.java")).contains("AiClanCore.warFoes(me, killer)"), "a feud: a war death only as the core counts it");
		// The review of 13.12: a pupil of another clan is no raid helper, no return of a peace; the clan's gear helps him; the Clans tab shows the academy.
		check(body(read(src.resolve("AiRaid.java")), "static boolean free(AiBot b)").contains("!AiClanCore.isAcademy(p)"), "a raid helper: never a pupil of an academy (his own clan's bots are AiClan.bots already)");
		check(body(war, "private static List<String[]> conditions(AiClan.State s, Clan clan, Clan enemy)").contains("AiClanCore.members(enemy, false)"), "a peace: the member to return is never a pupil");
		// ADR-0088: the rule moved into AiClanStock - the members of the dressing queue are every bot of the clan, the pupils too.
		check(body(read(src.resolve("AiClanStock.java")), "static Roll roll(Clan clan)").contains("AiClan.everyBot(clan)"), "the clan's gear: useful for a pupil too (the help he gets)");
		final String board = read(src.resolve("AiClanBoard.java"));
		check(flat(body(board, "static String people(Clan c)")).contains("AiClanCore.academyCount(c)") && flat(body(board, "static String people(Clan c)")).contains("(c.getMembersCount() - pupils) + \"+\" + pupils"), "the Clans tab: full members + pupils");
		check(body(board, "private static void adminList(StringBuilder sb, int w)").contains(".append(people(c))"), "the Clans list shows the people through people()");
		check(body(board, "private static void adminClan(StringBuilder sb, int w, AiClan.State s)").contains("line(sb, w, \"Academy\", String.join(\", \", AiClanCore.academyNames(c)))"), "the clan's page names the pupils");
	}

	/** The project root: upwards from the harness classes, then from the working folder; {@code null} = not found. */
	private static Path projectRoot()
	{
		final List<Path> starts = new ArrayList<>();
		try
		{
			starts.add(Paths.get(ClanAcademyTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()));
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
				if (Files.isRegularFile(p.resolve("src").resolve("aibots").resolve("AiClanCore.java")))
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
