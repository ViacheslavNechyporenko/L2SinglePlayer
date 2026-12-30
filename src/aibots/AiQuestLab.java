/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12: "a quick honest bot - the race / class / level the quest needs, the gear and
 * consumables of the level, a teleport to the town of the start NPC, then on its own; the quest items drop as on the server"): the quest
 * lab's body - creates, dresses, places and deletes the test characters, the GM command {@code questlab}, the tick, the start.
 * Body (test only): core calls allowed - the characters, their level, class, skills, gear, consumables and adena. Only the lab's own bots
 * (the names {@value #PREFIX}... it made, {@link #is}) get anything; the matrix and the verdicts are AiQuestLabRun's.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.managers.ScriptManager;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.script.QuestState;
import org.l2jmobius.gameserver.mechanics.script.State;

/**
 * The quest lab ({@code //aibot questlab <id> | all | status | stop | end | clear}, the map editor's "Quests" page; ARCHITECTURE 18zzt):
 * <ol>
 * <li><b>Bot</b>: {@value #PREFIX} + quest id + class word (16 letters and digits at most - the bots' own names never have a digit, AiNames),
 * of the race / class / level of {@link AiQuestLabRun#casting}.</li>
 * <li><b>Start</b>: the class, the experience up to the level, the skills (as AiCraftLab.create), the gear of the class's plan for the level's
 * grade ({@link AiBrain#gradeForLevel}, {@code profile.plan(grade)}: weapon, set, shield, jewels; no plan - only the starting gear), the
 * consumables of the level ({@link #kitFor}) and the adena of the grade ({@link #adenaFor}), the best worn, a teleport to the gatekeeper of the
 * town nearest to the start NPC, the quest forced strictly ({@code AiQuest.force(id, true)}).</li>
 * <li><b>Rates</b>: none - the quest items drop as on the server (hook H12 and the craft lab's speed are 1 for these bots).</li>
 * <li><b>Isolation</b>: AiCraftLab.isLab knows these bots (no clan, no clan duty, no feud, the lab's own Market); the players' party invites and
 * duels are refused (AiBotManager).</li>
 * <li><b>End</b>: a bot whose quest has its verdict is deleted (AiBotManager.deleteBot - only a name {@link #is} passes, checked in
 * {@link #removeNow}) with its memory; {@code questlab.log} is the text journal.</li>
 * </ol>
 */
final class AiQuestLab
{
	private static final Logger LOGGER = Logger.getLogger(AiQuestLab.class.getName());
	static final String PREFIX = "Ql";
	/** "Ql" + quest id + the class word ("Ql101Gladiator"); the bots' own names have no digit (AiNames). */
	private static final Pattern LAB_NAME = Pattern.compile("Ql[0-9]{1,3}[A-Z][A-Za-z]{0,12}");
	private static final long TICK_MS = 30_000L;
	/** One bot every this many ms (the database, the world). */
	private static final long CREATE_GAP_MS = 3_000L;
	/**
	 * The adena of a test bot by the grade of its level (No grade .. S). Assumption 13.12 (no measurement): B, A, S as the craft lab's 51 / 60 / 75
	 * (AiCraftLab.ADENA), the lower grades a tenth step by step - enough for the teleports, the quest's own fees and a refill of potions.
	 */
	static final int[] ADENA_BY_GRADE =
	{
		10_000,
		100_000,
		500_000,
		1_500_000,
		4_000_000,
		15_000_000
	};
	/** Consumables of a test bot (pieces): HP potions of the level, Scrolls of Escape, shots of the weapon's grade, arrows of a bow. */
	static final int KIT_POTIONS = 50;
	static final int KIT_SOE = 2;
	static final int KIT_SHOTS = 1_000;
	static final int KIT_ARROWS = 2_000;
	private static final DateTimeFormatter ARCHIVE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm");

	private static volatile ScheduledFuture<?> _task;

	private AiQuestLab()
	{
	}

	// ---------------------------------------------------------------- the questions other files ask

	/** The lab's name pattern (a pure check - not yet "made by the lab"). */
	static boolean labName(String name)
	{
		return (name != null) && name.startsWith(PREFIX) && LAB_NAME.matcher(name).matches();
	}

	/** A bot of the quest lab: its name pattern and made by the lab (active, in a result, or still to remove). */
	static boolean is(String name)
	{
		return labName(name) && AiQuestLabRun.knows(name);
	}

	/** {@code /api/questlab}. */
	static String json()
	{
		return AiQuestLabRun.json();
	}

	// ---------------------------------------------------------------- the class data (read from the core's PlayerClass)

	/** The profession tier of a class (0 base .. 3), -1 if unknown. */
	static int classTier(int classId)
	{
		final PlayerClass pc = PlayerClass.getPlayerClass(classId);
		return pc == null ? -1 : pc.level();
	}

	/** The race of a class as the core names it ("HUMAN", "DARK_ELF"), or "". */
	static String classRace(int classId)
	{
		final PlayerClass pc = PlayerClass.getPlayerClass(classId);
		return pc == null ? "" : pc.getRace().name();
	}

	/** The base fighter class of a race (the lowest id of tier 0, not a mage), -1 if none. */
	static int baseFighter(String race)
	{
		int best = -1;
		for (PlayerClass pc : PlayerClass.values())
		{
			if ((pc.level() == 0) && !pc.isMage() && pc.getRace().name().equals(race) && ((best < 0) || (pc.getId() < best)))
			{
				best = pc.getId();
			}
		}
		return best;
	}

	/**
	 * The class of a tier that grows from a base class: the first 2nd profession of {@link AiCareer#ROSTER} from this base, its parent for
	 * tier 1, its 3rd profession (the lowest id) for tier 3. -1 if none.
	 */
	static int grow(int baseClassId, int tier)
	{
		if (tier <= 0)
		{
			return baseClassId;
		}
		int second = -1;
		for (int c : AiCareer.ROSTER)
		{
			if (AiCareer.baseOf(c) == baseClassId)
			{
				second = c;
				break;
			}
		}
		final PlayerClass pc = second < 0 ? null : PlayerClass.getPlayerClass(second);
		if (pc == null)
		{
			return -1;
		}
		if (tier == 1)
		{
			return pc.getParent() == null ? -1 : pc.getParent().getId();
		}
		if (tier == 2)
		{
			return second;
		}
		int third = -1;
		for (PlayerClass next : pc.getNextClasses())
		{
			if ((third < 0) || (next.getId() < third))
			{
				third = next.getId();
			}
		}
		return third < 0 ? second : third;
	}

	/** {@code GLADIATOR} -> "Gladiator", {@code ELEMENTAL_SUMMONER} -> "ElementalSummoner". */
	static String classWord(int classId)
	{
		final PlayerClass pc = PlayerClass.getPlayerClass(classId);
		final StringBuilder sb = new StringBuilder();
		for (String part : (pc == null ? "CLASS" : pc.name()).split("_"))
		{
			if (!part.isEmpty())
			{
				sb.append(part.charAt(0)).append(part.substring(1).toLowerCase());
			}
		}
		return sb.toString();
	}

	// ---------------------------------------------------------------- the kit (pure: the harness reads it)

	/**
	 * The gear and consumables of a test bot ([item id, count]): the plan of the class for the grade of the level (weapon, set 1, shield unless a
	 * bow, jewels - two earrings, two rings), HP potions of the level ({@link AiBrain#potionFor}), Scrolls of Escape ({@link AiBrain#SOE}), shots
	 * of the weapon's grade ({@link AiBrain#shotFor}: blessed spiritshots for a mage), arrows of the grade for a bow ({@link AiBrain#arrowFor}).
	 */
	static List<int[]> kitFor(AiBrain.Profile profile, int level)
	{
		return kitFor(profile, level, AiBrain.gradeForLevel(level));
	}

	/** ADR-0143: the same kit with the gear of a grade the caller names (the dungeon lab: the owner chooses the grade). */
	static List<int[]> kitFor(AiBrain.Profile profile, int level, int grade)
	{
		final List<int[]> out = new ArrayList<>();
		final AiData.GearPlan plan = profile == null ? null : profile.plan(grade);
		int weaponGrade = 0;
		boolean bow = false;
		if (plan != null)
		{
			if (!plan.weapons().isEmpty())
			{
				final int w = plan.weapons().get(0);
				out.add(new int[]
				{
					w,
					1
				});
				final AiData.Gear g = AiData.getGear(w);
				if (g != null)
				{
					weaponGrade = g.grade();
					bow = "BOW".equals(g.kind());
				}
			}
			for (int id : plan.set1())
			{
				out.add(new int[]
				{
					id,
					1
				});
			}
			if (profile.shield() && !bow && !plan.shields().isEmpty())
			{
				out.add(new int[]
				{
					plan.shields().get(0),
					1
				});
			}
			final Map<String, Integer> jewelSlots = new HashMap<>();
			for (int id : plan.jewels())
			{
				final AiData.Gear g = AiData.getGear(id);
				if ((g != null) && !jewelSlots.containsKey(g.slot()))
				{
					jewelSlots.put(g.slot(), id);
					out.add(new int[]
					{
						id,
						g.slot().equals("neck") ? 1 : 2 // Two earrings, two rings.
					});
				}
			}
		}
		out.add(new int[]
		{
			AiBrain.potionFor(level),
			KIT_POTIONS
		});
		out.add(new int[]
		{
			AiBrain.SOE,
			KIT_SOE
		});
		out.add(new int[]
		{
			profile == null ? AiBrain.shotOf(false, weaponGrade) : AiBrain.shotFor(profile, weaponGrade),
			KIT_SHOTS
		});
		if (bow)
		{
			out.add(new int[]
			{
				AiBrain.arrowFor(weaponGrade),
				KIT_ARROWS
			});
		}
		return out;
	}

	/** The adena of a test bot of the level ({@link #ADENA_BY_GRADE} by {@link AiBrain#gradeForLevel}). */
	static int adenaFor(int level)
	{
		return ADENA_BY_GRADE[AiBrain.gradeForLevel(level)];
	}

	// ---------------------------------------------------------------- the GM

	/**
	 * {@code //aibot questlab <id> | all | status | stop | end | clear}; {@code gm} may be {@code null} (the map editor's page) - the answer is
	 * the lines (English: the client has no Cyrillic).
	 */
	static List<String> command(Player gm, String sub, String rest)
	{
		final List<String> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		final String what = sub == null ? "status" : sub.trim().toLowerCase();
		switch (what)
		{
			case "all" -> out.add(AiQuestLabRun.start(AiQuestLabRun.allQuests(AiQuestPlan.all()), true, now));
			case "stop" -> out.add(AiQuestLabRun.stop());
			case "end" ->
			{
				int removed = 0;
				final List<String> bots = AiQuestLabRun.endAll(now);
				for (String bot : bots)
				{
					if (removeNow(bot))
					{
						AiQuestLabRun.removed(bot);
						removed++;
					}
					else
					{
						AiQuestLabRun.removeFailed(bot, now);
					}
				}
				out.add("Quest lab: ended - " + removed + " of " + bots.size() + " lab bot(s) deleted" + (removed < bots.size() ? ", the rest tried again every " + (AiQuestLabRun.REMOVE_RETRY_MS / 60_000L) + " min" : "") + ".");
			}
			case "clear" -> out.add(AiQuestLabRun.clear());
			case "report" -> out.addAll(AiQuestLabRun.report(now));
			case "status" -> out.addAll(AiQuestLabRun.status(now));
			default ->
			{
				final int id = parse(what);
				if (id <= 0)
				{
					out.add("Usage: //aibot questlab <quest id> | all | status | report | stop | end | clear");
				}
				else
				{
					out.add(AiQuestLabRun.start(List.of(id), false, now));
				}
			}
		}
		schedule(); // A run started before init (or after a failed one) still gets its tick.
		AiQuestLabRun.flushLog();
		return out;
	}

	// ---------------------------------------------------------------- start, tick

	/** Server start: the state from questlab.json (the active quests back in the queue), the leftover bots deleted, the sink, the tick. */
	static void init()
	{
		try
		{
			AiQuestLabRun.load();
			for (String bot : AiQuestLabRun.resultBots())
			{
				if (CharInfoTable.getInstance().getIdByName(bot) > 0)
				{
					AiQuestLabRun.toRemove(bot); // A character left by a removal that failed before the restart.
				}
			}
			AiQuestLog.labSink(new AiQuestLog.Sink()
			{
				@Override
				public boolean owns(String bot)
				{
					return is(bot);
				}

				@Override
				public void on(AiQuestLog.Event e)
				{
					AiQuestLabRun.on(e);
				}
			});
			schedule();
			if (AiQuestLabRun.running())
			{
				LOGGER.info("AiQuestLab: the quest lab goes on after the restart.");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiQuestLab: init", e);
		}
		AiQuestLabRun.flushLog();
	}

	private static synchronized void schedule()
	{
		if (_task == null)
		{
			_task = ThreadPool.scheduleAtFixedRate(AiQuestLab::tick, TICK_MS, TICK_MS);
		}
	}

	/** Every {@value #TICK_MS} ms: the place and deaths of the active bots, then the matrix's actions (timeouts, new bots, removals). */
	private static void tick()
	{
		try
		{
			final long now = System.currentTimeMillis();
			for (String name : AiQuestLabRun.activeBots())
			{
				final AiBot bot = AiBotManager.getInstance().getBot(name);
				final Player p = bot == null ? null : bot.getPlayer();
				if ((p != null) && bot.isSpawned())
				{
					AiQuestLabRun.observe(name, p.getX(), p.getY(), p.getZ(), p.isDead(), now);
					AiQuestLabRun.doing(name, bot.getQuest().labNote(p)); // ADR-0146: the last action for the line of the verdict.
				}
			}
			int created = 0;
			for (AiQuestLabRun.Action a : AiQuestLabRun.due(now))
			{
				if (a.create())
				{
					ThreadPool.schedule(() -> create(a), CREATE_GAP_MS * created);
					created++;
				}
				else if (removeNow(a.bot()))
				{
					AiQuestLabRun.removed(a.bot());
				}
				else
				{
					AiQuestLabRun.removeFailed(a.bot(), now); // Tried again in AiQuestLabRun.REMOVE_RETRY_MS, the name stays a lab bot.
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiQuestLab: tick", e);
		}
		AiQuestLabRun.flushLog();
	}

	// ---------------------------------------------------------------- one bot

	private static final int ADENA_ID = 57;

	/** One test bot: created, its class, level, skills, kit and adena, the best worn, placed in the town of the start NPC, the quest forced. */
	private static void create(AiQuestLabRun.Action a)
	{
		final String name = a.bot();
		final AiQuestLabRun.Cast cast = a.cast();
		try
		{
			if (!AiQuestLabRun.awaits(a.quest(), name))
			{
				AiQuestLabRun.line(name + " #" + a.quest() + ": not created - the quest is no longer waiting for it");
				return;
			}
			if ((CharInfoTable.getInstance().getIdByName(name) > 0) && !removeNow(name))
			{
				AiQuestLabRun.created(a.quest(), name, "the name is taken by a character the lab cannot delete", System.currentTimeMillis());
				return;
			}
			final String result = AiBotManager.getInstance().spawnBot(name, cast.baseClassId(), null, cast.classId());
			final AiBot bot = AiBotManager.getInstance().getBot(name);
			final Player p = bot == null ? null : bot.getPlayer();
			if (p == null)
			{
				AiQuestLabRun.created(a.quest(), name, "not created: " + result, System.currentTimeMillis());
				return;
			}
			p.setPlayerClass(cast.classId());
			p.setBaseClass(cast.classId());
			final long need = ExperienceData.getInstance().getExpForLevel(cast.level()) - p.getExp();
			if (need > 0)
			{
				p.addExpAndSp(need, 0);
			}
			p.giveAvailableSkills(false, true, true);
			p.rewardSkills();
			final List<int[]> kit = kitFor(AiSocial.profile(p), p.getLevel());
			for (int[] item : kit)
			{
				p.addItem(ItemProcessType.REWARD, item[0], item[1], p, false);
			}
			p.addAdena(ItemProcessType.REWARD, adenaFor(p.getLevel()), p, false);
			// ADR-0147 (owner 28.12: "the lab's bots get at creation as many resources as the whole quest takes - not quest items"): what
			// the quest's stages would buy of a merchant or on the Market or get by a quest inside it, the adena its talks take.
			final AiQuestPlan.Extra extra = AiQuestPlan.extra(a.quest());
			for (int[] item : extra.resources())
			{
				if (item[0] == ADENA_ID)
				{
					p.addAdena(ItemProcessType.REWARD, item[1], p, false);
				}
				else
				{
					p.addItem(ItemProcessType.REWARD, item[0], item[1], p, false);
				}
			}
			// ADR-0147: a quest its NPC gives only inside another one (Q33 - Q36 inside Q37) - that one stands at its cond for the lab's bot.
			final AiQuestPlan.Plan around = extra.inside() == null ? null : AiQuestPlan.get(extra.inside()[0]);
			final Quest script = around == null ? null : ScriptManager.getInstance().getScript(around.script());
			if (script != null)
			{
				final QuestState qs = script.getQuestState(p, true);
				qs.setState(State.STARTED);
				qs.setCond(extra.inside()[1]);
			}
			bot.placeAt(placeFor(AiQuestPlan.get(a.quest())));
			p.storeMe();
			p.broadcastUserInfo();
			bot.equipBestNow();
			final String forced = bot.getQuest().force(a.quest(), true);
			if (!forced.isEmpty())
			{
				AiQuestLabRun.created(a.quest(), name, "the quest was not forced: " + forced, System.currentTimeMillis());
				return;
			}
			AiQuestLabRun.line(name + " #" + a.quest() + ": " + p.getPlayerClass() + " Lv " + p.getLevel() + ", " + kit.size() + " kit line(s), " + extra.resources().size() + " quest resource(s), adena " + adenaFor(p.getLevel()) + ", at " + p.getX() + "," + p.getY() + "," + p.getZ());
			AiQuestLabRun.created(a.quest(), name, null, System.currentTimeMillis()); // Ended by the GM meanwhile: ignored, the bot is in the removals already.
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiQuestLab: cannot create " + name, e);
			AiQuestLabRun.created(a.quest(), name, "exception: " + e, System.currentTimeMillis());
		}
		AiQuestLabRun.flushLog();
	}

	/** Near the gatekeeper of the town nearest to the start NPC (the first step when the plan has no start point; Giran when no town is known). */
	private static Location placeFor(AiQuestPlan.Plan plan)
	{
		int[] at = plan == null ? null : plan.startXyz();
		if (((at == null) || (at.length < 2)) && (plan != null) && !plan.steps().isEmpty())
		{
			at = plan.steps().get(0).xyz();
		}
		final int town = (at == null) || (at.length < 2) ? -1 : AiRoutes.nearestTownAnyDistance(at[0], at[1]);
		if (town < 0)
		{
			return new Location(AiTrip.SQUARE_X + (int) ((Math.random() - 0.5) * 400), AiTrip.SQUARE_Y + (int) ((Math.random() - 0.5) * 400), AiTrip.SQUARE_Z);
		}
		final AiData.Town t = AiData.getTowns().get(town);
		return new Location(t.x() + (int) ((Math.random() - 0.5) * 200), t.y() + (int) ((Math.random() - 0.5) * 200), t.z());
	}

	/**
	 * Deletes a lab bot for good (the character, its lots, its memory). Only a name {@link #is} passes - checked here, the deletion is
	 * irreversible. A character that exists but is not in the world is brought in first (AiBotManager.deleteBot deletes only its own bots).
	 * @return the character is gone
	 */
	static boolean removeNow(String name)
	{
		if (!is(name))
		{
			AiQuestLabRun.line("REFUSED to delete " + name + ": not a bot of the quest lab");
			return false;
		}
		final long since = System.currentTimeMillis();
		try
		{
			final AiBotManager manager = AiBotManager.getInstance();
			if ((manager.getBot(name) == null) && (CharInfoTable.getInstance().getIdByName(name) > 0))
			{
				manager.spawnBot(name, -1, null);
			}
			if (manager.getBot(name) != null)
			{
				AiQuestLabRun.line(manager.deleteBot(name, "quest lab"));
			}
			final boolean gone = CharInfoTable.getInstance().getIdByName(name) <= 0;
			forgetMemory(name, since);
			return gone;
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiQuestLab: cannot delete " + name, e);
			return false;
		}
	}

	/** The memory of a lab bot is not kept: its file and the copy AiBotManager.deleteBot archived (data\aibots\archive\<minute>\memory). */
	static void forgetMemory(String name, long since)
	{
		final String file = name.toLowerCase() + ".json";
		try
		{
			Files.deleteIfExists(AiPersona.DIR.resolve(file));
			for (long t = since - 60_000L; t <= (System.currentTimeMillis() + 60_000L); t += 60_000L)
			{
				Files.deleteIfExists(Path.of("data", "aibots", "archive", LocalDateTime.ofInstant(Instant.ofEpochMilli(t), ZoneId.systemDefault()).format(ARCHIVE_STAMP), "memory", file));
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("AiQuestLab: the memory of " + name + " stays: " + e.getMessage());
		}
	}

	private static int parse(String s)
	{
		try
		{
			return Integer.parseInt(s.trim());
		}
		catch (Exception e)
		{
			return 0;
		}
	}
}
