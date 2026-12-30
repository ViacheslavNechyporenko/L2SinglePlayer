package org.l2jmobius.gameserver.aibots;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** ADR-0122: companions for the quests of the second profession - pure rules, the real quest plan, the wiring by text with its spoilt copies. */
public class QuestMatesTest
{
	private static int _ok;
	private static int _bad;

	private static void check(String what, boolean good)
	{
		if (good)
		{
			_ok++;
			return;
		}
		_bad++;
		System.out.println("FAIL: " + what);
	}

	/** The text is there exactly once per expected count, and a copy without it is caught. */
	private static void wired(String file, String src, String part)
	{
		check(file + " has: " + part, src.contains(part));
		check(file + " spoilt copy is caught: " + part, !src.replace(part, "").contains(part));
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			rules();
			plan();
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			_bad++;
		}
		System.out.println(_bad == 0 ? "QUEST MATES TEST ALL OK (" + _ok + ")" : "QUEST MATES TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	private static void rules()
	{
		boolean three = false;
		boolean four = false;
		for (int i = 0; i < 100; i++)
		{
			final int l = AiQuestMates.limit(i);
			check("3-4 deaths alone, roll " + i, (l == 3) || (l == 4));
			three |= l == 3;
			four |= l == 4;
		}
		check("both 3 and 4 happen", three && four);
		// The order: the same step, the clan, a stranger.
		check("same step at once", AiQuestMates.asks(AiQuestMates.Circle.SAME_STEP, 0));
		check("clan not at once", !AiQuestMates.asks(AiQuestMates.Circle.CLAN, 0));
		check("clan before strangers", AiQuestMates.asks(AiQuestMates.Circle.CLAN, AiQuestMates.CLAN_AFTER_MS) && !AiQuestMates.asks(AiQuestMates.Circle.STRANGER, AiQuestMates.CLAN_AFTER_MS));
		check("strangers within the call", AiQuestMates.asks(AiQuestMates.Circle.STRANGER, AiQuestMates.SEEK_MS));
		check("helper 3 below", AiQuestMates.strongEnough(37, 40));
		check("helper 4 below", !AiQuestMates.strongEnough(36, 40));
		// User 25.12: 15 minutes in town; the watchdog (8 min alone, 10 in a group) lets it wait - see wiring().
		check("the call is 15 min", AiQuestMates.SEEK_MS == 900_000L);
		check("the gathering is longer than the longest way", AiQuestMates.GATHER_MS > (AiGroup.JOIN_ETA_MAX_S * 1000L));
		check("the far ones are asked again within the call", (AiQuestMates.FAR_AGAIN_MS * 3) < AiQuestMates.SEEK_MS);
		// Roles.
		final AiQuestMates.Phase g = AiQuestMates.Phase.GATHER;
		final AiQuestMates.Phase go = AiQuestMates.Phase.GO;
		final AiQuestMates.Phase h = AiQuestMates.Phase.HUNT;
		check("leader waits at the gathering", AiQuestMates.roleOf(g, true, true, true, false) == AiQuestMates.Role.WAIT);
		check("others come to him", AiQuestMates.roleOf(g, false, true, true, false) == AiQuestMates.Role.FOLLOW);
		check("leader leads", AiQuestMates.roleOf(go, true, true, true, false) == AiQuestMates.Role.OWN);
		check("leader waits for stragglers", AiQuestMates.roleOf(go, true, true, true, true) == AiQuestMates.Role.WAIT);
		check("on the road all follow", AiQuestMates.roleOf(go, false, true, true, false) == AiQuestMates.Role.FOLLOW);
		check("at the place everybody his own", AiQuestMates.roleOf(h, false, true, true, false) == AiQuestMates.Role.OWN);
		check("a helper follows", AiQuestMates.roleOf(h, false, false, true, false) == AiQuestMates.Role.FOLLOW);
		check("no stops at the place", AiQuestMates.roleOf(h, true, true, true, true) == AiQuestMates.Role.OWN);
		check("an NPC step - behind the leader", AiQuestMates.roleOf(go, false, true, false, false) == AiQuestMates.Role.FOLLOW);
		// Whose monster.
		check("a free monster - the one who needs it", !AiQuestMates.leaves(false, -1, false, true));
		check("a free monster - not a helper", AiQuestMates.leaves(false, -1, false, false));
		check("on me - mine, also a helper's", !AiQuestMates.leaves(true, -1, true, false));
		check("on a healthy mate - his", AiQuestMates.leaves(false, 0.9, false, true));
		check("on a dying mate - everybody's", !AiQuestMates.leaves(false, 0.2, true, false));
		check("in a mate's target - his", AiQuestMates.leaves(false, -1, true, true));
		support();
		// Zone ids: apart from the quest places AiCoach knows and from each other.
		final int a = AiQuestMates.zoneId(214, new int[] {86092, 76960, -3574});
		final int b = AiQuestMates.zoneId(214, new int[] {88256, 81820, -3448});
		check("another spot - another id", a != b);
		check("not a common quest place", (AiCoach.questOf(a) == 0) && (a < -1_000_000));
	}

	/** User 25.12: a vulnerable support calls at once and goes with two fighters at least; the others keep their 3-4 deaths. */
	private static void support()
	{
		final AiQuestMates.Circle same = AiQuestMates.Circle.SAME_STEP;
		final AiQuestMates.Circle clan = AiQuestMates.Circle.CLAN;
		final AiQuestMates.Circle stranger = AiQuestMates.Circle.STRANGER;
		check("a support: clan, same step, strangers", AiQuestMates.circles(true).equals(List.of(clan, same, stranger)));
		check("the others: same step, clan, strangers", AiQuestMates.circles(false).equals(List.of(same, clan, stranger)));
		check("a support asks its clan at once, the same step later", AiQuestMates.asks(clan, 0, true) && !AiQuestMates.asks(same, 0, true) && !AiQuestMates.asks(stranger, 0, true));
		check("then the same step, then strangers", AiQuestMates.asks(same, AiQuestMates.CLAN_AFTER_MS, true) && !AiQuestMates.asks(stranger, AiQuestMates.CLAN_AFTER_MS, true) && AiQuestMates.asks(stranger, AiQuestMates.STRANGER_AFTER_MS, true));
		for (AiQuestMates.Circle c : AiQuestMates.Circle.values())
		{
			for (long ms = 0; ms <= AiQuestMates.SEEK_MS; ms += 5_000)
			{
				check("the others as before: " + c + " " + ms, AiQuestMates.asks(c, ms, false) == AiQuestMates.asks(c, ms));
			}
		}
		check("fighters, knights and nukers fight", AiQuestMates.fights(AiPartyMix.Kind.FIGHTER) && AiQuestMates.fights(AiPartyMix.Kind.TANK) && AiQuestMates.fights(AiPartyMix.Kind.NUKER));
		check("healers and buffers do not", !AiQuestMates.fights(AiPartyMix.Kind.HEALER) && !AiQuestMates.fights(AiPartyMix.Kind.CHARGER) && !AiQuestMates.fights(AiPartyMix.Kind.BUFFER));
		check("two or three fighters", (AiQuestMates.FIGHTERS_MIN == 2) && AiQuestMates.room(1, 0, true) && AiQuestMates.room(3, 2, true) && !AiQuestMates.room(4, 3, true));
		check("a second support leaves room for two fighters", AiQuestMates.room(1, 0, false) && !AiQuestMates.room(2, 0, false) && AiQuestMates.room(2, 1, false));
		// ADR-0130 (user 26.12): a Shillien Elder levels with mages first and leaves them for a pack that has its fighters.
		check("no Shillien Elder in a pack of supports", !AiQuestMates.worthHer(true, false, 0) && !AiQuestMates.worthHer(true, false, 1));
		check("...with two fighters or for a fighter - yes", AiQuestMates.worthHer(true, false, 2) && AiQuestMates.worthHer(true, true, 0));
		check("...the other supports as before", AiQuestMates.worthHer(false, false, 0));
		check("she is asked again before the pack stops waiting, the pack goes before she looks for another party", (AiQuestMates.CALLED_AGAIN_MS * 2) < AiQuestMates.EXPECT_MS && AiQuestMates.EXPECT_MS < AiGroup.QUEST_CALL_MS && AiQuestMates.EXPECT_MS < AiQuestMates.GATHER_MS);
		final AiQuestMates.Gather wait = AiQuestMates.Gather.WAIT;
		final AiQuestMates.Gather go = AiQuestMates.Gather.GO;
		check("a support with one fighter waits, however long the others would", AiQuestMates.gather(AiQuestMates.GATHER_MS + 1, true, true, 1) == wait);
		check("...and parts after the time of the call", AiQuestMates.gather(AiQuestMates.SEEK_MS + 1, true, true, 1) == AiQuestMates.Gather.PART);
		check("two fighters near - goes", (AiQuestMates.gather(AiQuestMates.CLAN_AFTER_MS + 1, true, true, 2) == go) && (AiQuestMates.gather(AiQuestMates.CLAN_AFTER_MS + 1, false, true, 2) == wait));
		check("the others go with anybody", (AiQuestMates.gather(AiQuestMates.CLAN_AFTER_MS + 1, true, false, 0) == go) && (AiQuestMates.gather(AiQuestMates.GATHER_MS + 1, false, false, 0) == go) && (AiQuestMates.gather(AiQuestMates.GATHER_MS, false, false, 0) == wait));
		check("the pause before the next call is shorter than the call", AiQuestMates.ASK_AGAIN_MS < AiQuestMates.SEEK_MS);
		for (int cls : List.of(15, 29, 42, 16, 17, 30, 43))
		{
			check("a vulnerable support: " + cls, AiFrail.isClass(cls) && !AiQuestMates.fights(new AiPartyMix.Unit(cls, 37, true).kind()));
		}
	}

	private static void plan()
	{
		AiData.loadKb();
		int covered = 0;
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			check("covers #" + p.id(), AiQuestMates.covers(p.id()) == p.kinds().contains("prof2"));
			covered += AiQuestMates.covers(p.id()) ? 1 : 0;
		}
		check("quests of the 2nd profession are in the plan: " + covered, covered >= 10);
		for (int id : List.of(211, 212, 213, 214, 215, 218, 220))
		{
			check("the closed quest of 25.12 is covered: " + id, AiQuestMates.covers(id));
		}
		check("660 is not", !AiQuestMates.covers(660));
		check("no quest", !AiQuestMates.covers(0));
		// 25.12: Blood Queen Lv 60 / Cadeine Lv 50 closed 213 / 214 for everybody; another quest keeps the rule.
		final long now = System.currentTimeMillis();
		for (String bot : List.of("A", "B", "C"))
		{
			AiCoach.noteDeadly(report(now, 213, 60), bot);
			AiCoach.noteDeadly(report(now, 660, 60), bot);
		}
		check("213 stays open to all", AiCoach.deadlyLevel(213) == 0);
		check("660 closes as before", AiCoach.deadlyLevel(660) == 58);
	}

	private static AiCoach.Report report(long now, int quest, int killer)
	{
		return new AiCoach.Report(now, false, "place", -1000 - quest, true, 38, "Killer", killer, 1, 10, 100, false, false, false, 0, 1000, 1000);
	}

	private static void wiring(Path src) throws Exception
	{
		final String quest = Files.readString(src.resolve("AiQuest.java"));
		wired("AiQuest", quest, "if (AiQuestMates.holds(_bot, player))");
		wired("AiQuest", quest, "AiQuestMates.place(player, plan, step)");
		final String group = Files.readString(src.resolve("AiGroup.java"));
		wired("AiGroup", group, "if (!levels && AiQuestMates.seek(_bot, p, now))");
		wired("AiGroup", group, "if (AiQuestMates.inPack(p))");
		wired("AiGroup", group, "AiQuestMates.role(_bot, p)");
		wired("AiGroup", group, "AiQuestMates.left(_bot);");
		check("the call goes before «profession first»", group.indexOf("AiQuestMates.seek(") < group.indexOf("if (professionCalls(p))"));
		check("the pack goes before «time for the profession quest»", group.indexOf("AiQuestMates.packTick(") < group.indexOf("пора делать квест на профессию"));
		// User 25.12: a support does not go to the hunt alone.
		wired("AiGroup", group, "AiQuestMates.townBound(_bot, p)");
		final String mates = Files.readString(src.resolve("AiQuestMates.java"));
		wired("AiQuestMates", mates, "|| !AiFrail.is(p) ||");
		wired("AiQuestMates", mates, "return holdsSupport(bot, p);");
		wired("AiQuestMates", mates, "&& !needsPack(bot, bot.getPlayer())");
		wired("AiQuestMates", mates, "if (t.deaths <= 0)");
		wired("AiQuestMates", mates, "AiSocial.say(p, ChatType.CLAN, ");
		wired("AiQuestMates", mates, "for (Circle circle : circles(support))");
		wired("AiQuestMates", mates, "((circle == Circle.SAME_STEP) || fights(o))");
		wired("AiQuestMates", mates, "gather(ms, !far(pack, p, GATHERED), AiFrail.is(p), fighters)");
		wired("AiQuest: the quest waits while the support walks to town", quest, "if ((player != null) && !strictOn(_active) && _bot.getGroup().waitsForParty(player) && !AiQuestMates.callsInTown(_bot, player))");
		check("AiHunt takes to town whoever waits for a party", Files.readString(src.resolve("AiHunt.java")).contains("if (!_manualByPlayer && _bot.getGroup().waitsForParty(player))"));
		final String hunt = Files.readString(src.resolve("AiHunt.java"));
		wired("AiHunt", hunt, "AiQuestMates.ownTargets(me) ? core");
		wired("AiGroup: she posts and calls at the same time", group, "AiQuestMates.seek(_bot, p, now); // ADR-0130");
		check("...a party first, then the call", group.indexOf("if ((now >= _noJoinUntil) && answer(") < group.indexOf("AiQuestMates.seek(_bot, p, now); // ADR-0130"));
		check("professionFocus is asked in professionCalls only", group.split("professionFocus\\(\\)", -1).length == 3);
		wired("AiQuestMates", mates, "(fighters >= FIGHTERS_MIN) && b.getGroup().levelsMeanwhile(o)");
		wired("AiQuestMates", mates, "b.getGroup().callToQuest(now);");
		check("AiHunt asks «whose monster» in four places (ADR-0131: the queue lets go of a monster not its own)", hunt.split("AiQuestMates\\.handsOff\\(", -1).length == 5);
		final String bot = Files.readString(src.resolve("AiBot.java"));
		wired("AiBot", bot, "!AiQuestMates.waits(this, p)");
		check("AiBot asks «whose monster» in three places", bot.split("AiQuestMates\\.handsOff\\(", -1).length == 4);
		wired("AiCoach", Files.readString(src.resolve("AiCoach.java")), "r.quest() && AiQuestMates.onFailure(_bot, r.escaped())");
	}
}
