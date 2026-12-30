package org.l2jmobius.gameserver.aibots;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/** ADR-0131: the queue for the only monster of a quest - its order on own clock, whose turn it is, the line on the real geodata, the wiring. */
public class QuestQueueTest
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

	private static final AiQuestQueue.Ground FLAT = new AiQuestQueue.Ground()
	{
		@Override
		public int z(int x, int y, int z)
		{
			return z;
		}

		@Override
		public boolean walks(int x, int y, int z, int tx, int ty, int tz)
		{
			return true;
		}
	};

	public static void main(String[] args) throws Exception
	{
		try
		{
			order();
			turn();
			line("open ground", AiQuestQueue.slots(0, 0, 0, FLAT), 0, 0, 20, true);
			walled();
			AiData.loadKb();
			AiKb.load();
			monsters();
			ground(args[2]);
			wiring(Path.of(args[0]));
		}
		catch (Throwable t)
		{
			t.printStackTrace();
			_bad++;
		}
		System.out.println(_bad == 0 ? "QUEST QUEUE TEST ALL OK (" + _ok + ")" : "QUEST QUEUE TEST FAILED: " + _bad + " of " + (_ok + _bad));
		System.exit(_bad == 0 ? 0 : 1);
	}

	private static void order()
	{
		final AiQuestQueue.Line q = new AiQuestQueue.Line();
		long now = 1_000_000;
		check("the first one is the first", q.touch("A", now) == 0);
		check("the second", q.touch("B", now + 1) == 1);
		check("the third", q.touch("C", now + 2) == 2);
		for (int i = 0; i < 40; i++)
		{
			q.touch("N" + i, now + 3);
		}
		check("everybody waits: 43 in the queue", q.active(now + 3).size() == 43);
		now += 3000;
		check("the order is kept, whoever ticks first", (q.touch("C", now) == 2) && (q.touch("B", now) == 1) && (q.touch("A", now) == 0));
		check("its turn", "A".equals(q.head(now)));
		// A is killed: B is the first while A is away, A is the first again when back in time.
		now += AiQuestQueue.ACTIVE_MS + 1;
		q.touch("B", now);
		q.touch("C", now);
		check("the next one while the first is away", "B".equals(q.head(now)));
		check("back within the time - its place is kept", q.touch("A", now + 1000) == 0);
		now += AiQuestQueue.AWAY_MS + 1;
		q.touch("B", now - 5000);
		q.touch("C", now - 5000);
		now += 2000;
		check("away too long - the last one", q.touch("A", now) == 2);
		q.leave("B");
		check("took the item and left - the next one", "C".equals(q.head(now)));
		q.toEnd("C", now);
		check("cannot get to the monster - to the end", "A".equals(q.head(now)) && q.active(now).equals(List.of("A", "C")));
		check("the monster may respawn", !q.noMob(now));
		q.sawMob(now);
		check("waits as long as the longest respawn, twice", !q.noMob(now + (2 * 900_000L)));
		check("not for ever", q.noMob(now + AiQuestQueue.NO_MOB_MS + 1));
		final AiQuestQueue.Line again = new AiQuestQueue.Line();
		again.touch("A", now);
		check("a new queue starts its clock", !again.noMob(now) && again.noMob(now + AiQuestQueue.NO_MOB_MS + 1));
	}

	private static void turn()
	{
		check("its turn - hits", !AiQuestQueue.leaves(true, true, false, 1));
		check("not its turn - leaves it", AiQuestQueue.leaves(false, true, false, 1));
		check("the monster is on it, healthy - leaves it to the first one", AiQuestQueue.leaves(false, true, true, 0.9));
		check("the monster is on it, weak - strikes back", !AiQuestQueue.leaves(false, true, true, 0.3));
		check("weak, but the monster is not on it - leaves it", AiQuestQueue.leaves(false, true, false, 0.3));
		check("needs nothing, no queue - leaves it", AiQuestQueue.leaves(false, false, false, 1));
		check("needs nothing, attacked - defends itself", !AiQuestQueue.leaves(false, false, true, 1));
		check("one, two - a queue; none, three - not", AiQuestQueue.few(1) && AiQuestQueue.few(2) && !AiQuestQueue.few(0) && !AiQuestQueue.few(3));
	}

	/** Every place: 50 behind the one before, not on another one, not at the monster, not out of the hunting place. */
	private static void line(String what, int[][] s, int x, int y, int least, boolean straight)
	{
		check(what + ": " + s.length + " places, at least " + least, s.length >= least);
		boolean gap = true;
		boolean apart = true;
		boolean inside = true;
		double off = 0;
		for (int i = 0; i < s.length; i++)
		{
			final double d = Math.hypot(s[i][0] - x, s[i][1] - y);
			inside &= (d >= (AiQuestQueue.FIRST - 5)) && (d <= AiQuestQueue.REACH) && (d < AiRoutes.IN_SPOT);
			if (i > 0)
			{
				gap &= Math.abs(Math.hypot(s[i][0] - s[i - 1][0], s[i][1] - s[i - 1][1]) - AiQuestQueue.STEP) <= 2;
				off = Math.max(off, Math.abs(((s[i][0] - x) * (double) (s[0][1] - y)) - ((s[i][1] - y) * (double) (s[0][0] - x))) / Math.hypot(s[0][0] - x, s[0][1] - y));
			}
			for (int j = 0; j < i; j++)
			{
				apart &= Math.hypot(s[i][0] - s[j][0], s[i][1] - s[j][1]) >= (AiQuestQueue.STEP - 3);
			}
		}
		check(what + ": 50 between neighbours", gap);
		check(what + ": nobody on another's place", apart);
		check(what + ": inside the place, off the monster", inside);
		if (straight)
		{
			boolean one = true;
			for (int i = 1; i < least; i++)
			{
				one &= Math.abs(((s[i][0] - x) * (double) (s[0][1] - y)) - ((s[i][1] - y) * (double) (s[0][0] - x))) < (5 * Math.hypot(s[0][0] - x, s[0][1] - y));
			}
			check(what + ": a straight line", one);
		}
	}

	private static void walled()
	{
		// A corridor 120 wide along x that turns to y at x = 500.
		final AiQuestQueue.Ground corridor = new AiQuestQueue.Ground()
		{
			@Override
			public int z(int x, int y, int z)
			{
				return z;
			}

			@Override
			public boolean walks(int x, int y, int z, int tx, int ty, int tz)
			{
				return ((Math.abs(ty) <= 60) && (tx >= -60) && (tx <= 560)) || ((tx >= 440) && (tx <= 560) && (ty >= -60) && (ty <= 900));
			}
		};
		line("a corridor with a turn", AiQuestQueue.slots(0, 0, 0, corridor), 0, 0, 18, false);
		final AiQuestQueue.Ground pit = new AiQuestQueue.Ground()
		{
			@Override
			public int z(int x, int y, int z)
			{
				return z;
			}

			@Override
			public boolean walks(int x, int y, int z, int tx, int ty, int tz)
			{
				return false;
			}
		};
		check("no ground - no places, no exception", (AiQuestQueue.slots(0, 0, 0, pit).length == 0) && (AiQuestQueue.slot(new AiQuestQueue.Line(), new int[] {0, 0, 0}, 5, pit) == null));
		final AiQuestQueue.Line q = new AiQuestQueue.Line();
		final int[] last = AiQuestQueue.slot(q, new int[] {0, 0, 0}, 500, corridor);
		check("more bots than places - the end of the line", (last != null) && (last == AiQuestQueue.slot(q, new int[] {0, 0, 0}, 501, corridor)));
	}

	private static void monsters()
	{
		for (int id : new int[] {27110, 27112, 27113, 27114})
		{
			check("#211: " + id + " has a queue", AiQuestQueue.of(Set.of(id)) != null);
		}
		check("the same monster - the same queue", AiQuestQueue.of(Set.of(27110)) == AiQuestQueue.of(Set.of(27110)));
		check("another monster - another queue", AiQuestQueue.of(Set.of(27110)) != AiQuestQueue.of(Set.of(27112)));
		check("enough monsters - no queue", (AiQuestQueue.of(Set.of(20021)) == null) && (AiQuestQueue.of(Set.of()) == null) && (AiQuestQueue.of(Set.of(20053, 27031)) == null));
		int steps = 0;
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			for (AiQuestPlan.Step s : p.steps())
			{
				if (("hunt".equals(s.kind()) || "kill".equals(s.kind()) || "meet".equals(s.kind())) && (AiQuestQueue.of(s.mobs()) != null))
				{
					steps++;
					System.out.println("  queue: #" + p.id() + " " + p.name() + ", " + s.title() + " " + s.mobs());
				}
			}
		}
		check("steps with a queue: " + steps, steps >= 4);
		// ADR-0137: Raldo appears where Baraham / the Succubus Queen has died - the bot waits in the same queue.
		final AiQuestPlan.Plan challenger = AiQuestPlan.get(211);
		for (int[] m : new int[][] {{7, 27113, 6}, {10, 27114, 9}})
		{
			final AiQuestPlan.Step s = challenger.step(m[0]);
			check("#211 cond " + m[0] + ": meets Raldo", s.kind().equals("meet") && (s.npc() == 30646) && s.mobs().equals(Set.of(m[1])) && s.items().isEmpty());
			check("#211 cond " + m[0] + ": at the place of the kill", (s.spots().length == 1) && java.util.Arrays.equals(s.spots()[0], challenger.step(m[2]).spots()[0]));
			check("#211 cond " + m[0] + ": the queue of cond " + m[2], AiQuestQueue.of(s.mobs()) == AiQuestQueue.of(challenger.step(m[2]).mobs()));
		}
		check("Raldo has no spawn of his own", AiKb.spawnTotal(30646) == 0);
		int meets = 0;
		for (AiQuestPlan.Plan p : AiQuestPlan.all())
		{
			for (AiQuestPlan.Step s : p.steps())
			{
				if (s.kind().equals("meet"))
				{
					meets++;
					check("#" + p.id() + " cond " + s.cond() + ": a meet step has its NPC, monster and place", (s.npc() > 0) && !s.mobs().isEmpty() && (s.spots().length > 0));
				}
			}
		}
		check("meet steps: " + meets, meets == 2);
		// ADR-0138: the quests a bot puts aside when it leaves Devil's Isle.
		final java.util.TreeSet<Integer> isle = new java.util.TreeSet<>();
		AiQuestPlan.all().stream().filter(AiQuest::isleQuest).forEach(p -> isle.add(p.id()));
		check("the quests of Devil's Isle: " + isle, isle.equals(Set.of(365, 366)));
		final java.util.TreeSet<Integer> zones = new java.util.TreeSet<>();
		AiData.getZones().stream().filter(z -> AiConflict.onIsle(z.x(), z.y())).forEach(z -> zones.add(z.id()));
		check("the zones of Devil's Isle: " + zones, zones.equals(Set.of(462, 488, 503, 505, 548, 568, 571)));
	}

	private static void ground(String geodata)
	{
		if (!Files.exists(Path.of(geodata, "19_19.l2j")) || !Files.exists(Path.of(geodata, "20_23.l2j")))
		{
			System.out.println("SKIPPED: no geodata at " + geodata);
			return;
		}
		ServerConfig.DATAPACK_ROOT = new File(".");
		GeoEngineConfig.GEODATA_PATH = Path.of(geodata);
		GeoEngineConfig.PATHFINDING = 0;
		final GeoEngine geo = GeoEngine.getInstance();
		final AiQuestQueue.Ground real = new AiQuestQueue.Ground()
		{
			@Override
			public int z(int x, int y, int z)
			{
				return AiMove.groundZ(x, y, z);
			}

			@Override
			public boolean walks(int x, int y, int z, int tx, int ty, int tz)
			{
				return AiMove.walkStraight(geo, x, y, z, tx, ty, tz, 0);
			}
		};
		final int[][] spots = {{-3336, 53135, -3480}, {6317, 184549, -3161}, {20898, 184689, -3358}};
		final String[] names = {"Shyslassys", "Gorr", "Baraham"};
		for (int i = 0; i < spots.length; i++)
		{
			final long t = System.nanoTime();
			final int[][] s = AiQuestQueue.slots(spots[i][0], spots[i][1], spots[i][2], real);
			System.out.println("  " + names[i] + ": " + s.length + " places in " + ((System.nanoTime() - t) / 1_000_000) + " ms");
			line(names[i], s, spots[i][0], spots[i][1], 18, false);
			boolean way = s.length > 0;
			for (int k = 1; k < s.length; k++)
			{
				way &= real.walks(s[k][0], s[k][1], s[k][2], s[k - 1][0], s[k - 1][1], s[k - 1][2]);
			}
			check(names[i] + ": the next one can step up to the place before", way);
		}
	}

	private static void wired(String file, String src, String part)
	{
		check(file + " has: " + part, src.contains(part));
		check(file + " spoilt copy is caught: " + part, !src.replace(part, "").contains(part));
	}

	private static void wiring(Path src) throws Exception
	{
		final String quest = Files.readString(src.resolve("AiQuest.java"));
		wired("AiQuest", quest, "return meet(player, plan, step);");
		wired("AiQuest", quest, "(_forced != _active.id()) && isleWaits(_active)");
		wired("AiQuest", quest, "|| isleWaits(p) || refusedToAll(");
		wired("AiConflict", Files.readString(src.resolve("AiConflict.java")), "bot.getQuest().leaveIsle(until);");
		final int at = quest.indexOf("private boolean meet(");
		final String meet = at < 0 ? "" : quest.substring(at, quest.indexOf("private boolean ask(", at));
		check("meet: Raldo first, then the monster", (meet.indexOf("findNpc(") > 0) && (meet.indexOf("findNpc(") < meet.indexOf("huntFor(")));
		check("meet: never closes the quest as «not spawned»", !meet.contains("talkTo(player") && !meet.contains("ban("));
		wired("AiQuestMates", Files.readString(src.resolve("AiQuestMates.java")), "if (AiQuestQueue.handsOff(me, c))");
		wired("AiCursed", Files.readString(src.resolve("AiCursed.java")), "if (AiQuestQueue.together(me, foe) && !me.isCursedWeaponEquipped() && !foe.isCursedWeaponEquipped())");
		final String rival = Files.readString(src.resolve("AiRival.java"));
		wired("AiRival", rival, "!AiQuestQueue.together(me, other)");
		wired("AiRival", rival, "|| AiQuestQueue.together(me, killer))");
		final String bot = Files.readString(src.resolve("AiBot.java"));
		wired("AiBot", bot, "!_hunt.inQueue() && !p.isDead()");
		wired("AiBot", bot, "if (!_hunt.inQueue() && AiTacticsPos.huntSpread(this, p))");
		wired("AiQuest", Files.readString(src.resolve("AiQuest.java")), "if ((_active != null) && _bot.getHunt().inQueue())");
		final String hunt = Files.readString(src.resolve("AiHunt.java"));
		final int body = hunt.indexOf("private void hunt(Player player, AiData.Zone zone)");
		final int place = hunt.indexOf("queuePlace(player, zone);", body);
		final int queue = hunt.indexOf("queue(player, zone, place)", body);
		final int empty = hunt.indexOf("emptyZone(player, zone);", queue);
		check("the queue stands before the 90 s of an empty place", (body > 0) && (place > body) && (queue > place) && (empty > queue));
		check("the bot is counted before it sits down to rest", place < hunt.indexOf("rest(player, false)", body));
		wired("AiHunt", hunt, "_lastPrey = now; // Waits for the respawn");
		wired("AiHunt", hunt, "_bot.getMove().goAct(slot[0]");
	}
}
