/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095 (owner quiz 21.12: "a test character first, then a live one"; "for the others - after my approval"): the quests no bot passes - the
 * agent takes a test character of the quest lab, finds the way to the end, writes the corrections of the plan (AiAgentGuides); a stuck live bot
 * proves them. No core calls (getters only).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * One quest at a time. The choice: the counters of the quest journal (AiQuestLog) - many have dropped it, hardly anyone has done it; the
 * profession quests first. While the agent works, the lab neither ends the quest by its time nor deletes the character ({@link #holds}).
 */
final class AiAgentQuests
{
	private static final Logger LOGGER = Logger.getLogger(AiAgentQuests.class.getName());
	private static final long LOOK_MS = 60_000;
	/** The server starts, the bots come in: no work of its own before that. */
	private static final long FIRST_MS = 10 * 60_000L;
	/** The lab makes a character within a minute; so long is waited for it. */
	private static final long BORN_MS = 5 * 60_000L;
	private static final int DROPS_MIN = 5;
	private static final int TRIES_MAX = 3;
	/** Between two tries at one quest. */
	private static final long AGAIN_MS = 3 * 3_600_000L;
	private static final int QUEUE_ROWS = 8;

	/** A quest the bots do not pass: the counters of the journal. */
	record Trouble(int quest, String name, long taken, long done, long dropped, boolean profession)
	{
	}

	private static volatile int _case;
	private static long _since;
	private static volatile boolean _done;
	private static volatile boolean _working;
	/** The owner's own order ("take this quest"), 0 - none. */
	private static volatile int _wanted;

	private AiAgentQuests()
	{
	}

	static void init()
	{
		ThreadPool.scheduleAtFixedRate(AiAgentQuests::look, FIRST_MS, LOOK_MS);
	}

	// ---------------------------------------------------------------- the choice

	/** Pure: do the bots fail at this quest as a rule. */
	static boolean hopeless(long done, long dropped)
	{
		return (dropped >= DROPS_MIN) && ((done * 10) < dropped);
	}

	/** Pure: the order - professions first, then the most dropped. */
	static List<Trouble> order(List<Trouble> all)
	{
		final List<Trouble> out = new ArrayList<>(all.stream().filter(t -> hopeless(t.done(), t.dropped())).toList());
		out.sort(Comparator.comparing(Trouble::profession).reversed().thenComparing(Comparator.comparingLong(Trouble::dropped).reversed()));
		return out;
	}

	/** Pure: may the agent take a quest with this guide now. */
	static boolean open(AiAgentGuides.State state, int tries, long at, long now)
	{
		return (state == null) || ((state == AiAgentGuides.State.DRAFT) && (tries < TRIES_MAX) && ((tries == 0) || ((now - at) >= AGAIN_MS)));
	}

	private static boolean profession(int quest)
	{
		return AiQuestPlan.changes().stream().anyMatch(c -> c.quests().containsKey(quest) || c.quests().values().stream().anyMatch(q -> q.contains(quest)));
	}

	private static List<Trouble> troubles()
	{
		final List<Trouble> all = new ArrayList<>();
		AiQuestLog.counts().forEach((id, c) ->
		{
			final AiQuestPlan.Plan plan = AiQuestPlan.get(id);
			if (plan != null)
			{
				all.add(new Trouble(id, plan.name(), c[0], c[1], c[2], profession(id)));
			}
		});
		return order(all);
	}

	/** Rows of the settings page: what is worked on and what comes next. */
	static List<Map<String, Object>> queue()
	{
		final List<Map<String, Object>> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		for (Trouble t : troubles())
		{
			final AiAgentGuides.Guide g = AiAgentGuides.guide(t.quest());
			if (out.size() >= QUEUE_ROWS)
			{
				break;
			}
			if ((t.quest() != _case) && (g != null) && !open(g.state, g.tries, g.at, now))
			{
				continue;
			}
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("id", t.quest());
			m.put("name", t.name());
			m.put("taken", t.taken());
			m.put("done", t.done());
			m.put("dropped", t.dropped());
			m.put("now", t.quest() == _case);
			out.add(m);
		}
		return out;
	}

	/** The owner's order from the page. @return why not (Russian), {@code null} - taken */
	static String want(int quest)
	{
		if (AiQuestPlan.get(quest) == null)
		{
			return "квеста " + quest + " нет в плане ботов";
		}
		final String why = AiAgent.block();
		if (why != null)
		{
			return why;
		}
		if (_case > 0)
		{
			return "сейчас разбирается квест " + _case + " - дождись конца";
		}
		_wanted = quest;
		ThreadPool.execute(AiAgentQuests::look);
		return null;
	}

	// ---------------------------------------------------------------- the lab

	/** The agent works on this quest: the lab does not end it (AiQuestLabRun). */
	static boolean holds(int quest)
	{
		return (quest > 0) && (quest == _case);
	}

	/** The test character has handed the quest in (AiQuestLabRun.on). */
	static void done(int quest)
	{
		if (holds(quest))
		{
			_done = true;
		}
	}

	private static synchronized void look()
	{
		try
		{
			final long now = System.currentTimeMillis();
			if (_case > 0)
			{
				born(now);
				return;
			}
			if ((AiAgent.block() != null) || AiQuestLabRun.running())
			{
				return; // The owner's own run of the lab comes first.
			}
			int quest = _wanted;
			_wanted = 0;
			if ((quest == 0) && (AiCloud.tutorDrives() > 0) && AiCloud.tutorAll())
			{
				for (Trouble t : troubles())
				{
					final AiAgentGuides.Guide g = AiAgentGuides.guide(t.quest());
					if (open(g == null ? null : g.state, g == null ? 0 : g.tries, g == null ? 0 : g.at, now))
					{
						quest = t.quest();
						break;
					}
				}
			}
			if (quest == 0)
			{
				return;
			}
			_done = false;
			_working = false;
			_since = now;
			_case = quest;
			AiQuestLab.command(null, String.valueOf(quest), "");
			AiAgent.journal("беру квест «" + AiQuestPlan.get(quest).name() + "» (#" + quest + "): боты его не проходят, делаю пробного персонажа");
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiAgentQuests: the look failed", e);
			free("ошибка");
		}
	}

	/** The test character is in the world: the agent begins. */
	private static void born(long now)
	{
		if (_working)
		{
			return;
		}
		final String name = AiQuestLabRun.botOf(_case);
		final AiBot bot = name == null ? null : AiBotManager.getInstance().getBot(name);
		if ((bot != null) && (bot.getPlayer() != null) && bot.isSpawned())
		{
			_working = AiAgent.work(bot, new QuestWork(bot, _case));
			if (_working)
			{
				return;
			}
		}
		if ((now - _since) > BORN_MS)
		{
			AiAgent.journal("квест #" + _case + ": пробный персонаж не появился - отложил");
			AiAgentGuides.tried(_case, AiQuestPlan.get(_case).name(), "");
			free("нет персонажа");
		}
	}

	private static void free(String why)
	{
		final int quest = _case;
		final boolean ok = _done;
		_case = 0;
		_working = false;
		if (quest > 0)
		{
			AiQuestLabRun.verdict(quest, ok, why); // The lab writes its verdict and deletes the character.
		}
	}

	/** The live bots the quest had stopped may take it again: a few for the trial, everybody after the approval. */
	static int invite(int quest, int most)
	{
		final AiQuestPlan.Plan plan = AiQuestPlan.get(quest);
		int n = 0;
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player me = bot.getPlayer();
			if ((plan != null) && (me != null) && (n < most) && !AiQuestLab.is(bot.getName()) && !AiCraftLab.isLab(bot.getName()) && (me.getLevel() >= plan.min()) && bot.getQuest().allow(quest))
			{
				n++;
			}
		}
		return n;
	}

	// ---------------------------------------------------------------- the work

	private static final class QuestWork implements AiAgent.Work
	{
		private static final String HOW = "Это разбор квеста, который боты не проходят. Тебе дан пробный персонаж лаборатории подходящего класса и уровня: сначала найди им способ пройти квест целиком, любыми средствами, потом по твоему гайду его пройдут обычные боты - уже без помощи ГМа.\n" //
			+ "Боты проходят квесты сами: у них есть движок, который идёт по плану шагов (kb/quest_plan.json). Он запускается командой engine <минут> - персонаж делает квест сам, пока не пройдёт его или не простоит на одном шаге столько минут. Начинай с engine; ломается обычно один-два шага.\n" //
			+ "Когда движок встал: прочти скрипт квеста (условия onKill, onTalk: что в руке, какая переменная, какой шанс, кто кого зовёт), сверь с шагом плана и найди, чего боту не хватает. Проверь руками: go, talk, press, hunt, wear, use. Моба не найти - jump к месту из npc или из скрипта; не убить - slay <имя> (удар засчитан скрипту). Нужен предмет для пробы - gm create_item <номер> <сколько>. Это только разведка: обычному боту придётся дойти самому. Если пешей дороги к месту нет - дойди от него до города пешком (go город) и запиши wayback <название места>: эта дорога останется всем ботам.\n" //
			+ "Найденное записывай правкой шага плана: fix <шаг> ключ=значение; ключ=значение. Ключи: do=talk|hunt|kill|ask (что делать на шаге), npc=номер (с кем говорить), at=x,y,z (где он), mobs=номера через запятую, items=номер:сколько,... (что собрать), spots=x,y,z/x,y,z (где охотиться), equip=номер предмета (держать в руке на охоте), buttons=события или куски подписей кнопок через запятую (что нажимать в диалогах шага), run=команда > команда > команда (если движку такого шага не сделать: обычные команды игрока, без gm, jump и slay), text=понятное пояснение. Шаг 0 - взять квест. Правка действует сразу; после неё проверь её движком: engine.\n" //
			+ "Другие команды этой работы: plan - шаги плана с твоими правками; fails - где и как застревали боты.\n" //
			+ "done - когда в итогах было «КВЕСТ ПРОЙДЕН». В report напиши гайд для ботов этого класса: шаги по порядку, где ловушка и как её пройти.";
		private final AiBot _bot;
		private final int _quest;
		private final AiQuestPlan.Plan _plan;

		QuestWork(AiBot bot, int quest)
		{
			_bot = bot;
			_quest = quest;
			_plan = AiQuestPlan.get(quest);
		}

		@Override
		public String title()
		{
			return "квест «" + _plan.name() + "»";
		}

		@Override
		public String head()
		{
			final AiAgentGuides.Guide g = AiAgentGuides.guide(_quest);
			return "ЗАДАЧА: квест #" + _quest + " «" + _plan.name() + "», с " + _plan.min() + " уровня, берут у " + _plan.startName() + " (" + _plan.startNpc() + ").\n" + HOW + "\nСкрипт: scripts/quests/" + _plan.script() + "/" + _plan.script() + ".java (если путь не тот - find " + _plan.script() + " | scripts/quests).\nПлан движка:\n" + plan() + "\nКак застревали боты:\n" + AiQuestLog.failures(_quest, 12) + (g == null || g.text.isBlank() ? "" : "\nПрошлая попытка: " + g.text + (g.lastFail.isEmpty() ? "" : "\nУ живых ботов не вышло: " + g.lastFail));
		}

		private String plan()
		{
			final StringBuilder sb = new StringBuilder();
			for (AiQuestPlan.Step base : _plan.steps())
			{
				final AiAgentGuides.Fix f = AiAgentGuides.fix(_bot.getName(), _quest, base.cond());
				final AiQuestPlan.Step s = f == null ? base : AiAgentGuides.merge(base, f);
				sb.append("- шаг ").append(s.cond()).append(": ").append(s.kind()).append(s.npc() > 0 ? " npc " + s.npc() : "").append(s.items().isEmpty() ? "" : " предметы " + s.items().stream().map(n -> n.id() + " " + n.name() + " x" + n.count()).toList()).append(s.mobs().isEmpty() ? "" : " мобы " + s.mobs()).append(s.spots().length == 0 ? "" : " мест " + s.spots().length).append(" - ").append(AiChronicle.cut(s.title(), 160)).append(f == null ? "" : " [ПРАВКА: " + AiAgentGuides.words(f) + "]").append('\n');
			}
			return sb.toString();
		}

		@Override
		public String status()
		{
			return _done ? "КВЕСТ ПРОЙДЕН: допиши правки, если нужны, и закончи - done с гайдом." : "";
		}

		@Override
		public String command(String who, String cmd)
		{
			if (cmd.equals("plan"))
			{
				return "\n" + plan();
			}
			if (cmd.equals("fails"))
			{
				return "\n" + AiQuestLog.failures(_quest, 30);
			}
			if (!cmd.startsWith("fix "))
			{
				return null;
			}
			final AiAgentGuides.Parsed p = AiAgentGuides.parse(cmd.substring(4));
			if (p.fix() == null)
			{
				return "не вышло: " + p.error();
			}
			for (String line : p.fix().run())
			{
				if (line.matches("(?i)(gm|jump|slay|power|engine)\\b.*"))
				{
					return "не вышло: в run только команды обычного игрока, а не «" + line + "»";
				}
			}
			AiAgentGuides.put(_quest, _plan.name(), p.fix());
			return "записано: " + AiAgentGuides.words(p.fix());
		}

		@Override
		public boolean may(AiBot bot)
		{
			return bot == _bot;
		}

		@Override
		public AiAgentRun.Right right(AiBot bot)
		{
			return AiAgentRun.Right.LAB;
		}

		@Override
		public int quest()
		{
			return _quest;
		}

		@Override
		public long everyMs()
		{
			return 0;
		}

		@Override
		public int maxSteps()
		{
			return AiCloud.agentSteps();
		}

		@Override
		public boolean strong(int steps, int failed)
		{
			return true;
		}

		@Override
		public String gone()
		{
			return (_bot.getPlayer() == null) || !_bot.isSpawned() ? "пробного персонажа нет в игре" : null;
		}

		@Override
		public void over(boolean ok, String report, String lesson, String why)
		{
			AiAgentGuides.tried(_quest, _plan.name(), report);
			if (_done && AiAgentGuides.trial(_quest, report)) // The game's own word, not the model's.
			{
				AiAgent.journal("прошёл квест «" + _plan.name() + "» пробным персонажем, гайд записан - проверяют живые боты (" + invite(_quest, AiAgentGuides.TRIAL_BOTS) + " позваны)");
			}
			else
			{
				AiAgent.journal("квест «" + _plan.name() + "»: " + (_done ? "движок проходит его и без правок. " : "пока не пройден (" + why + "). ") + report);
			}
			free(why);
		}
	}
}
