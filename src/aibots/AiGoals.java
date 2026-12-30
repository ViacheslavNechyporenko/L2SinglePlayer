/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * What the bot is doing right now: behaviour mode + a short plan of commanded steps. Uses only AiBot primitives.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Behaviour of one bot.
 * <ul>
 * <li><b>Mode</b> - standing behaviour: HUNT (own hunting + town trips, {@link AiHunt} / {@link AiTrip}), ASSIST (stay near a player
 * and fight only what threatens him / what he attacks), FOLLOW (stay near a player, no fighting), STAY (stand still), SIT.</li>
 * <li><b>Plan</b> - up to {@value #MAX_STEPS} commanded steps executed in order (from chat commands via the LLM), e.g.
 * COME(player). When the plan is empty the bot just keeps its mode.</li>
 * </ul>
 * The LLM chooses actions from {@link Action} with arguments (item, count, target - resolved and checked by AiLlm/AiKb);
 * everything is executed here. Errands with an outcome (buy, warehouse, walk somewhere - {@link AiErrand}) and steps that fail
 * end with a true sentence that goes to the bot's journal and, through the step's {@link Reporter}, back to the player who
 * asked (AiBotManager lets the model phrase it) - the bot never has to guess whether it did something.
 */
public final class AiGoals
{
	public static final int MAX_STEPS = 6;
	/** R5-S: USE_SKILL keeps the skill and its target in one Step.target: "skill" + ARG_SEP + "target". */
	public static final String ARG_SEP = "\u0001";
	/** R5-S: steps done for players (for remember_skill): at most this many, this fresh. */
	private static final int HISTORY_MAX = 8;
	private static final long HISTORY_MS = 20 * 60_000L;
	private static final int ASSIST_LEASH = 500; // Keep within this distance of the assisted/followed player.
	private static final int LEADER_LOST = 6000; // The player teleported / ran away: the bot does not chase him across the world.
	/** Core 17.11: an ASSIST member resting for MP / HP (sits next to the leader; AiHunt.rest makes a bot leader wait for it). */
	private boolean _assistResting;
	/**
	 * Core 18.11 (18.11 run: members of bot parties stood idle 22 % of the time - Wilis 255 s at a time while his leader Silan walked a
	 * quest road or stood stuck): an ASSIST member of a bot leader that has not fought for {@value #IDLE_HUNT_AFTER_MS} ms hits a free
	 * monster near itself and the leader (AiBot.idleTarget) - the party's experience goes on; healers / buffers stay support.
	 */
	private static final long IDLE_HUNT_AFTER_MS = 60_000;
	private static final int IDLE_HUNT_LEASH = 1000;
	/** When the bot leader was last seen not fighting (0 = fighting now). */
	private long _leaderCalmSince;
	/** The monster the member hits while its leader is calm. */
	private Creature _idlePrey;
	private static final int COME_MAX = 8000;
	private static final int ARRIVE_DISTANCE = 250;
	private static final long STEP_TIMEOUT_MS = 180_000;
	private static final long ERRAND_TIMEOUT_MS = 12 * 60_000; // Walking to a town / merchant can take minutes.
	/** Phase 2: a buff deal with a player - 10 min to the meeting, 10 min of waiting, payment and casts. */
	private static final long DEAL_TIMEOUT_MS = 42 * 60_000; // Core 15.11f: AiBuffs.PLAYER_DEAL_MAX_MS (40 min) + 2 - the seller comes from anywhere.
	static final Set<Action> DEALS = EnumSet.of(Action.SELL_BUFFS, Action.BUY_BUFFS);
	private static final Set<Action> MODE_ACTIONS = EnumSet.of(Action.ASSIST, Action.FOLLOW, Action.HUNT_HERE, Action.STAY, Action.SIT);
	/** Actions run by {@link AiErrand} (they take arguments and report their outcome). */
	static final Set<Action> ERRANDS = EnumSet.of(Action.BUY, Action.DEPOSIT, Action.WITHDRAW, Action.GO_TO, Action.GO_TOWN, Action.TELEPORT, Action.TALK_NPC);
	/** Actions that take the bot to town: refused while it is busy with group content (AiCombat.isGroupBusy, R4). */
	static final Set<Action> TOWN_ACTIONS = EnumSet.of(Action.BUY, Action.DEPOSIT, Action.WITHDRAW, Action.GO_TOWN, Action.UNSTUCK, Action.RESTOCK, Action.TELEPORT);
	/** R4-fix U7: with the party agreeing to hunt together, the bot stays this long, then goes back to its own business. */
	private static final long HUNT_TOGETHER_MS = 25 * 60_000L;

	public enum Mode
	{
		HUNT,
		ASSIST,
		FOLLOW,
		STAY,
		SIT,
		/** Core 06.11b: a behaviour skill runs ({@link AiBehavior.Run}); any command of a player ends it. */
		BEHAVIOR
	}

	/** Actions the LLM may put into a plan (names are the JSON enum values). */
	public enum Action
	{
		NONE("ничего не делать"),
		COME("подойти к игроку, который просит (потом помогать ему в бою)"),
		FOLLOW("идти следом за игроком, не драться"),
		ASSIST("держаться рядом с игроком и бить тех, кого бьёт он или кто напал на него/на тебя"),
		HUNT_HERE("охотиться там, где стоишь сейчас (только если прямо просят качаться/охотиться здесь)"),
		STAY("стоять на месте и ничего не делать"),
		SIT("сесть отдохнуть (восстановить HP/MP)"),
		STAND("встать"),
		BUY("купить у NPC-торговца: item = точное название предмета (из kb или shop), count = сколько штук. Сам дойдёт до торговца"),
		RESTOCK("самому закупить всё нужное для охоты (банки, SoE, заряды) на свои деньги - когда просят просто «закупись»"),
		DEPOSIT("положить на склад: item = точное название (пусто = всё лишнее из сумки), count (0 = все)"),
		WITHDRAW("взять со склада: item = точное название, count (0 = все)"),
		GO_TO("дойти пешком: target = ник игрока, имя NPC или название города"),
		GO_TOWN("дойти до ближайшего города"),
		GO_HOME("вернуться на своё место охоты"),
		UNSTUCK("телепорт в ближайший город, если застрял (как /unstuck)"),
		LEAVE_PARTY("выйти из группы"),
		TELEPORT("улететь через телепортиста (ГК) ближайшего города: target = город или место, куда просят («тпшнись в Глудин»). Игра проверит цену; не хватит адены - скажешь, сколько не хватает"),
		LEAD("игрок хочет показать дорогу («иди за мной, покажу»): идти следом и запоминать путь, пока он не скажет, что пришли"),
		FOUND("игрок, который вёл тебя, говорит, что пришли («вот он», «это он», «пришли»): запомнить дорогу к тому, что рядом (NPC, моб, место), и продолжить своё дело оттуда"),
		QUEST_TOGETHER("игрок в твоей группе согласился помочь с твоим квестом - продолжать квест вместе"),
		HUNT_TOGETHER("игрок в группе отказался помогать с квестом, а ты по характеру решил покачаться с ним вместе какое-то время"),
		RESUME("продолжить своё дело (охоту, поход в город, квест) с того места, где остановился - когда отпускают («иди», «можешь идти», «продолжай»)"),
		// R5-S (ARCHITECTURE 18e): the hands of a player - AiAct; the cards with the rules are in kb\actions.json (AiSkills).
		TALK_NPC("подойти к NPC и открыть диалог: target = имя NPC"),
		CHOOSE("нажать кнопку открытого диалога: target = текст кнопки или номер"),
		EQUIP("надеть вещь / взять оружие: item = название"),
		UNEQUIP("снять вещь: item = название"),
		USE_ITEM("использовать предмет из сумки: item = название"),
		USE_SKILL("применить умение: item = умение, target = на кого"),
		ATTACK("атаковать: target = моб или игрок"),
		PICKUP("поднять дроп с земли"),
		EMOTE("показать эмоцию: target = hello/bow/dance..."),
		REMEMBER_SKILL("запомнить последние сделанные по просьбе шаги как навык: target = название"),
		DO_SKILL("выполнить выученный навык: target = название"),
		// Phase 2 (AiBuffs): deals with players - the code keeps the price bounds and the round, the meeting time and fee.
		SELL_BUFFS("продать (кастануть) свои бафы игроку: count = цена, которую он назвал (0 = не назвал - ты назовёшь свою), target = город встречи (пусто = здесь)"),
		BUY_BUFFS("купить бафы у игрока (он бафает тебя): count = цена, которую он просит (0 = не назвал - предложишь свою), target = город встречи (пусто = здесь)"),
		/** ADR-0037: a storyteller power of a companion; the model names it {@code power_<verb>} (never "power"), target = AiPowers.pack. */
		POWER("сила рассказчика по слову хозяина"),
		/** ADR-0093: the plan of a bot with the cloud model only - the request goes to {@link AiHands} (AiBotManager), never to startStep. */
		HANDS("исполнить просьбу самому по шагам"),
		/** ADR-0093: one simple movement: target = {@link AiHands.Move#spec}, count = steps. Given by AiHands only, never by a model's plan. */
		BODY("движение");

		private final String _description;

		Action(String description)
		{
			_description = description;
		}

		public String getDescription()
		{
			return _description;
		}

		public static Action parse(String value)
		{
			if (value == null)
			{
				return NONE;
			}
			try
			{
				return valueOf(value.trim().toUpperCase(Locale.ROOT));
			}
			catch (IllegalArgumentException e)
			{
				return NONE;
			}
		}
	}

	/** Gets the true outcome of a commanded step back to the player who asked (AiBotManager: model phrases it, chat). */
	@FunctionalInterface
	public interface Reporter
	{
		void report(String outcome);
	}

	/**
	 * One commanded step.
	 * @param player name of the player who gave the command
	 * @param itemId item for BUY / DEPOSIT / WITHDRAW (resolved from the model's text by AiKb), 0 = none
	 * @param count how many (0 = default: one to buy, all for the warehouse)
	 * @param target GO_TO destination (player, NPC or town name)
	 * @param reporter who hears the outcome, or {@code null}
	 */
	public record Step(Action action, String player, int itemId, int count, String target, Reporter reporter)
	{
		public Step(Action action, String player)
		{
			this(action, player, 0, 0, "", null);
		}

		public Step withReporter(Reporter r)
		{
			return new Step(action, player, itemId, count, target, r);
		}

		/** Short text for the debug log: "BUY(Lesser Healing Potion x2)". */
		@Override
		public String toString()
		{
			final AiKb.Item item = (itemId > 0) && (action != Action.POWER) ? AiKb.getItem(itemId) : null; // POWER: the id is an item, an NPC or a class.
			final String args = (item != null ? item.name() + (count > 0 ? " x" + count : "") : itemId > 0 ? "item " + itemId : "") + ((target != null) && !target.isEmpty() ? (item != null ? ", " : "") + target : "");
			return action.name() + (args.isEmpty() ? "" : "(" + args + ")") + "<" + player + ">";
		}

		boolean sameAs(Step other)
		{
			return (action == other.action) && (itemId == other.itemId) && String.valueOf(target).equalsIgnoreCase(String.valueOf(other.target));
		}
	}

	private final AiBot _bot;
	private final AiTrip _trip;
	private volatile Mode _mode = Mode.HUNT;
	private volatile AiBehavior.Run _behavior; // Core 06.11b: the behaviour skill being run (mode BEHAVIOR).
	private Mode _behaviorReturn = Mode.HUNT;
	private String _behaviorReturnPlayer;
	private volatile String _modePlayer; // ASSIST / FOLLOW target
	/**
	 * 11.12 (ADR-0050): a concurrent deque - {@link #hasStep()} / {@link #stepPlayer()} read it without the monitor (they are called for
	 * ANOTHER bot while the caller holds its own goals monitor: deadlock 11.12). Every change still goes under this object's monitor.
	 */
	private final Deque<Step> _plan = new ConcurrentLinkedDeque<>();
	/** R5-S: commanded steps done successfully, newest last: [player, time, step] - remember_skill turns them into a skill. */
	private final java.util.List<Object[]> _history = new java.util.ArrayList<>();
	/** 11.12 (ADR-0050): volatile - read without the monitor by {@link #hasStep()} / {@link #stepPlayer()}; written under the monitor. */
	private volatile Step _current;
	private long _currentStarted;
	private AiErrand _errand;
	/** Phase 2: the buff deal of the current step (sell_buffs / buy_buffs). */
	private AiBuffs.PlayerDeal _deal;
	/** ADR-0037: the outcome of the running POWER step (completed on a pool thread; {@code null} value - nothing to report). */
	private volatile java.util.concurrent.CompletableFuture<String> _power;
	private AiHandsBody _body; // ADR-0093: the movement of the step BODY.
	// R4-fix U5: "show me the way" - the leader's trail since this moment becomes a learned route on "вот он".
	private volatile long _leadSince;
	private volatile String _leadBy;
	// R4-fix U7: hunting together with the party until this moment (then back to own business).
	private volatile long _partyHuntUntil;
	// R4-fix3: STAY / SIT asked by a player end by themselves (30.10: Zarard stood 5+ min after "stoi", "idi" was not heard).
	private volatile long _stayAt;
	private volatile long _heardAt;
	private volatile long _awaySince;
	private static final long STAY_MAX_MS = 3 * 60_000L; // No word from the player who asked this long = back to own business.
	private static final int STAY_AWAY = 3000; // The player who asked left this far...
	private static final long STAY_AWAY_MS = 45_000; // ...for this long.
	// R4-fix3: following a player through a teleport (gatekeeper / SoE) instead of "lost him".
	private AiErrand _catchUp;
	private long _catchUpSince;
	private static final long CATCH_UP_MS = 5 * 60_000L;
	private static final int CATCH_UP_WALK = 20_000; // Farther: fly by the gatekeeper hop that lands next to him.
	private static final int CATCH_UP_HOP_NEAR = 5000;
	/** R4-fix3: being led to the place the bot needs help with: this close to it = arrived (no "вот он" needed). */
	private static final int LEAD_ARRIVE = 1200;

	AiGoals(AiBot bot)
	{
		_bot = bot;
		_trip = new AiTrip(bot, this);
	}

	// ---------------------------------------------------------------- debug log (AiDebugLog)

	private boolean dbg()
	{
		return AiDebugLog.on(_bot.getName());
	}

	private void dbg(String category, String message)
	{
		AiDebugLog.log(_bot.getName(), category, message);
	}

	/** ", trip STEP 12s/340s" while a town trip runs, else "" (for the debug STATE / IDLE / STUCK lines). */
	String debugTrip()
	{
		return _trip.debugTrip();
	}

	/** ADR-0129: the hunt's search for the next monster right after the drop (AiHunt.takeNext), not at the next tick. */
	synchronized void seekSoon()
	{
		final Player me = _bot.getPlayer();
		if ((me != null) && !me.isDead() && !me.isTeleporting() && (_mode == Mode.HUNT) && !hasStep() && !isOnTrip())
		{
			_bot.getHunt().seekNow(me);
		}
	}

	public Mode getMode()
	{
		return _mode;
	}

	/**
	 * N1: a plan step asked by a player (errand, teleport, follow...) is running or waiting - the watchdog leaves the bot alone.
	 * <p>
	 * 11.12 (ADR-0050): lock-free read - called for ANOTHER bot while the caller holds its own goals monitor (deadlock 11.12).
	 * The writers keep a step visible while it moves between the queue and {@link #_current} (tick: current first, then poll;
	 * setPlan: the new steps first, then the old current dropped), so a reader never sees "no step" in the middle of a change.
	 */
	boolean hasStep()
	{
		return (_current != null) || !_plan.isEmpty();
	}

	public String getModePlayer()
	{
		return _modePlayer;
	}

	/**
	 * Core 15.11f: whose request (a plan step) the bot runs now or has queued next; null = none (AiBuffs.freeForPlayer).
	 * <p>
	 * 11.12 (ADR-0050): lock-free read - called for ANOTHER bot while the caller holds its own goals monitor (deadlock 11.12).
	 */
	String stepPlayer()
	{
		final Step current = _current; // One read of the volatile: it may be dropped between the check and the use.
		final Step step = current != null ? current : _plan.peek();
		return step == null ? null : step.player();
	}

	// ---------------------------------------------------------------- town trips (AiTrip)

	/** Called after a revive in town: the next tick checks right away whether to shop (the bot is in town anyway). */
	void checkTripSoon()
	{
		_trip.checkTripSoon();
	}

	/** Core 05.12: a party member short of consumables left the party for town - the trip goes now, whatever the hourly limit. */
	void forceTrip()
	{
		_trip.force();
	}

	/** ADR-0107: the last Shadow weapon runs out in the field and a coupon waits ({@link AiTrip#weaponRunsOut}). */
	String weaponRunsOut(org.l2jmobius.gameserver.entity.actor.Player me)
	{
		return _trip.weaponRunsOut(me);
	}

	/** Core 27.11e: drops a running town trip (a siege duty). */
	void dropTrip(String why)
	{
		_trip.drop(why);
	}

	/** R4-fix2: money from a player - spent soon on supplies and gear (AiTrip.giftReceived). */
	void giftReceived()
	{
		_trip.giftReceived();
	}

	public boolean isOnTrip()
	{
		return _trip.isOnTrip();
	}

	/** Craft goal and what is missing for it (for the chat persona and //aibot list). */
	public AiBrain.Wish getWish()
	{
		return _trip.getWish();
	}

	/** Zones where wished items drop / are spoiled (AiHunt prefers them when choosing where to hunt). */
	public Set<Integer> getWishZones()
	{
		return _trip.getWishZones();
	}

	// ---------------------------------------------------------------- plan

	/**
	 * Replaces the current plan with new commanded steps (a new command cancels the old one, like with a human).
	 * Clean-up of what a small model tends to add: only the last behaviour step counts (ASSIST then FOLLOW = FOLLOW),
	 * ASSIST right after COME is implied, a behaviour the bot already has is not repeated.
	 */
	public synchronized void setPlan(List<Step> steps)
	{
		final List<Step> clean = new ArrayList<>();
		Step lastMode = null;
		for (Step step : steps)
		{
			if (step.action() == Action.NONE)
			{
				continue;
			}
			if (MODE_ACTIONS.contains(step.action()))
			{
				lastMode = step;
				continue;
			}
			if (clean.stream().noneMatch(s -> s.sameAs(step)))
			{
				clean.add(step);
			}
		}
		final boolean comes = clean.stream().anyMatch(s -> s.action() == Action.COME);
		if ((lastMode != null) && !(comes && (lastMode.action() == Action.ASSIST)) && !isCurrentMode(lastMode))
		{
			clean.add(lastMode);
		}
		if (dbg())
		{
			dbg("PLAN", "new plan " + steps + " -> cleaned " + clean + ", replaces current " + _current + " + queued " + _plan);
		}
		if (clean.isEmpty())
		{
			return; // Nothing new to do: keep what the bot is doing.
		}
		AiCompanion.onCommand(_bot); // Companion (09.12, owner quiz): a new plan (also the model's) drops her call / buffer trip; nothing new - she goes on.
		if ((_current != null) && (_errand != null))
		{
			_bot.event("plan", "бросил дело «" + _errand.describeStart() + "» - попросили другое");
		}
		final AiBuffs.PlayerDeal deal = _deal;
		if ((_current != null) && (deal != null) && (deal.status == AiErrand.Status.RUNNING) && !(clean.size() == 1 && DEALS.contains(clean.get(0).action()) && clean.get(0).player().equalsIgnoreCase(deal.player)))
		{
			deal.fail("попросили другое");
			_bot.event("plan", "бросил сделку с " + deal.player + " - попросили другое");
		}
		// 11.12 (ADR-0050): the new steps go in before the old queue and the old current go out - the lock-free readers (hasStep /
		// stepPlayer, called for this bot by another bot) never see an empty plan in the middle of a replacement. Same end state as before.
		final int old = _plan.size();
		int added = 0;
		for (Step step : clean)
		{
			if (added < MAX_STEPS)
			{
				_plan.addLast(step);
				added++;
			}
		}
		for (int i = 0; i < old; i++)
		{
			_plan.pollFirst();
		}
		_current = null;
		_errand = null;
		_deal = null;
		_power = null; // A running power still ends (journal, witnesses); its outcome is not reported any more.
	}

	private boolean isCurrentMode(Step step)
	{
		return switch (step.action())
		{
			case ASSIST -> (_mode == Mode.ASSIST) && step.player().equalsIgnoreCase(String.valueOf(_modePlayer));
			case FOLLOW -> (_mode == Mode.FOLLOW) && step.player().equalsIgnoreCase(String.valueOf(_modePlayer));
			case STAY -> _mode == Mode.STAY;
			case SIT -> _mode == Mode.SIT;
			default -> false;
		};
	}

	/** Short text for //aibot list and the debug log. */
	public synchronized String describe()
	{
		final StringBuilder sb = new StringBuilder(_mode.name());
		if (_modePlayer != null)
		{
			sb.append('(').append(_modePlayer).append(')');
		}
		if (_behavior != null)
		{
			sb.append(", skill ").append(_behavior.describe());
		}
		if (_current != null)
		{
			sb.append(", doing ").append(_current);
		}
		if (!_plan.isEmpty())
		{
			sb.append(", then ").append(_plan);
		}
		return sb.toString();
	}

	/** What the bot is really doing now, in Russian, for the chat persona (never "hunting" while it walks to a shop). */
	synchronized String activityForPrompt()
	{
		final Player me = _bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		if (_current != null)
		{
			if (_errand != null)
			{
				return "выполняешь просьбу " + _current.player() + ": " + _errand.describeStart() + " - сейчас " + _errand.activity() + " (ещё не сделано)";
			}
			final AiBuffs.PlayerDeal deal = _deal;
			if (deal != null)
			{
				return "сделка с " + deal.player + ": " + deal.describe() + " (ещё не закончена)";
			}
			return switch (_current.action())
			{
				case COME -> "идёшь к игроку " + _current.player() + ", он позвал";
				case GO_HOME -> "возвращаешься на своё место охоты";
				default -> "выполняешь просьбу " + _current.player() + ": " + _current.action().getDescription();
			};
		}
		final String meeting = _bot.getMeet().activity();
		if ((meeting != null) && (_mode == Mode.HUNT))
		{
			return meeting.replaceFirst("^иду", "идёшь").replaceFirst("^помогаю", "помогаешь").replaceFirst("^жду", "ждёшь") + " (вы договорились встретиться)";
		}
		switch (_mode)
		{
			case ASSIST:
				return "держишься рядом с " + _modePlayer + " и помогаешь ему в бою" + (me.getTarget() instanceof Creature c && c.isMonster() && !c.isAlikeDead() ? ", бьёшь " + c.getName() + " (ур. " + c.getLevel() + ")" : "");
			case FOLLOW:
				return _leadBy != null ? "идёшь за " + _modePlayer + ", он показывает тебе дорогу (запоминаешь путь)" : "идёшь следом за " + _modePlayer;
			case STAY:
				return "стоишь на месте, тебя попросили подождать";
			case SIT:
				return "сидишь, отдыхаешь";
			case BEHAVIOR:
				return _behavior == null ? "делаешь выученный навык" : "делаешь выученный навык " + _behavior.describe();
			case HUNT:
			default:
			{
				final String trip = _trip.activity();
				if (trip != null)
				{
					return trip;
				}
				final String quest = _bot.getQuest().activity();
				if (quest != null)
				{
					return quest;
				}
				final AiData.Zone zone = _bot.getHunt().currentZone();
				if (zone == null)
				{
					return "ищешь, где поохотиться";
				}
				if (!_bot.getHunt().isInZone())
				{
					return "идёшь на охоту: " + zone.name() + ", ещё примерно " + (int) zone.spotDistance(me.getX(), me.getY()) + " шагов по прямой" + (_bot.getMove().roadText().isEmpty() ? "" : " (иду по дороге)");
				}
				return "охотишься: " + zone.name() + (me.getTarget() instanceof Creature c && c.isMonster() && !c.isAlikeDead() ? ", бьёшь " + c.getName() + " (ур. " + c.getLevel() + ")" : ", ищешь мобов");
			}
		}
	}

	// ---------------------------------------------------------------- tick

	/** Called by AiBot every few seconds. */
	synchronized void tick()
	{
		final Player me = _bot.getPlayer();
		if ((me == null) || me.isDead() || me.isTeleporting())
		{
			return;
		}
		if (_mode != Mode.HUNT)
		{
			_trip.pause(); // A trip waits while the bot helps a player / stays.
		}
		if ((_partyHuntUntil > 0) && (!me.isInParty() || (System.currentTimeMillis() > _partyHuntUntil)))
		{
			if (me.isInParty() && !_bot.getQuest().isPartyQuest() && !AiCompanion.serving(_bot)) // Companion (09.12, owner quiz): on service the owner's party stays.
			{
				_bot.event("party", "покачался с группой, пора к своим делам - вышел из группы");
				_bot.leaveParty();
			}
			_partyHuntUntil = 0;
		}

		if ((_current == null) && !_plan.isEmpty())
		{
			final Step next = _plan.peek();
			if (TOWN_ACTIONS.contains(next.action()) && _bot.getCombat().isGroupBusy())
			{
				// R4 rule: during a raid, an event or a siege (or an own fight) the bot does not leave for town.
				_plan.poll();
				finish(next, "plan", "не пошёл в город по просьбе " + next.player() + ": сейчас " + _bot.getCombat().busyText() + " — уйду только после окончания");
				return;
			}
			// 11.12 (ADR-0050): current first, then out of the queue (the same step - all writers hold this monitor): a lock-free
			// reader (hasStep / stepPlayer) sees the step in one place or both, never in neither.
			_current = next;
			_plan.poll();
			_currentStarted = System.currentTimeMillis();
			if (dbg())
			{
				dbg("PLAN", "step START " + _current + " at " + AiBot.pos(me) + ", left " + _plan.size());
			}
			_bot.getMove().reset();
			startStep(_current);
		}
		if (_current != null)
		{
			final Step step = _current;
			final boolean done = stepDone(step);
			final boolean timeout = !done && ((System.currentTimeMillis() - _currentStarted) > (DEALS.contains(step.action()) ? DEAL_TIMEOUT_MS : ERRANDS.contains(step.action()) ? ERRAND_TIMEOUT_MS : STEP_TIMEOUT_MS));
			if (done || timeout)
			{
				if (dbg())
				{
					dbg("PLAN", "step " + (done ? "DONE " : "TIMEOUT ") + step + " after " + ((System.currentTimeMillis() - _currentStarted) / 1000) + " s at " + AiBot.pos(me) + ", mode now " + _mode);
				}
				if (timeout)
				{
					final String what = _errand != null ? _errand.describeStart() : _deal != null ? _deal.describe() : step.action().getDescription();
					if (_deal != null)
					{
						_deal.fail("слишком долго");
					}
					finish(step, "plan", "не успел выполнить просьбу " + step.player() + " (" + what + ") - слишком долго");
				}
				if (_current == step)
				{
					_current = null;
					_errand = null;
					_deal = null;
					_power = null;
					if (_plan.isEmpty())
					{
						AiCompanion.planOver(_bot); // ADR-0037: a plan made on the strong cloud model is over - back to the usual one.
					}
				}
			}
			return;
		}

		if ((_bot.getQuest().forced() > 0) && !AiCompanion.serving(_bot))
		{
			// ADR-0059: a forced quest (GM "take", the quest lab) does not wait for HUNT mode, a town trip or a Seven Signs job.
			if (!_bot.getQuest().tick())
			{
				_bot.huntTick(); // The quest's travel / monsters through AiHunt, as in HUNT mode.
			}
			return;
		}

		switch (_mode)
		{
			case HUNT:
			{
				if (AiCompanion.serving(_bot))
				{
					_bot.huntTick(); // ADR-0037: on service HUNT is only the hunt the owner ordered - no town trip, quest or Seven Signs job takes her away.
					break;
				}
				if (_trip.tick())
				{
					break; // On a town trip.
				}
				if (AiSigns.tick(_bot, me))
				{
					break; // Core 19.11b: a Seven Signs job in town (a priest, a guide, Mammon); a dungeon outing ends there too.
				}
				if (_bot.getQuest().tick())
				{
					break; // Walking to / talking with a quest NPC (R3).
				}
				_bot.huntTick();
				break;
			}
			case ASSIST:
			case FOLLOW:
			{
				leaderTick(me);
				break;
			}
			case STAY:
			case SIT:
			{
				stayTick(me);
				break;
			}
			case BEHAVIOR:
			{
				behaviorTick();
				break;
			}
			default:
			{
				break;
			}
		}
	}

	// ---------------------------------------------------------------- Core 06.11b: behaviour skills

	/**
	 * Starts a behaviour program for {@code leader} (the player who asked / the GM panel). The mode it interrupts comes back when
	 * it ends (unless the program left the bot assisting / following).
	 */
	synchronized void startBehavior(String name, AiBehavior.Program program, String leader)
	{
		if (_mode != Mode.BEHAVIOR)
		{
			_behaviorReturn = _mode;
			_behaviorReturnPlayer = _modePlayer;
		}
		setMode(Mode.BEHAVIOR, leader);
		_behavior = new AiBehavior.Run(_bot, name, program, leader);
		_bot.event("learn", "делаю навык «" + name + "» для " + leader + ": " + program.describe());
		if (dbg())
		{
			dbg("PLAN", "BEHAVIOUR START «" + name + "» for " + leader + ": " + program.describe());
		}
	}

	/** The running behaviour (panel / prompt), or {@code null}. */
	AiBehavior.Run behavior()
	{
		return _behavior;
	}

	/** Stops a running behaviour (panel button). */
	synchronized void stopBehavior(String why)
	{
		if (_behavior != null)
		{
			_behavior.endReason = why;
			finishBehavior();
		}
	}

	/** AiBot pump (0.6 s): the behaviour reacts faster than the 3 s tick (a monster turning to the leader). */
	synchronized void behaviorPump()
	{
		if ((_mode == Mode.BEHAVIOR) && (_behavior != null) && (_current == null))
		{
			behaviorTick();
		}
	}

	private void behaviorTick()
	{
		final AiBehavior.Run run = _behavior;
		if (run == null)
		{
			setMode(_behaviorReturn, _behaviorReturnPlayer);
			return;
		}
		if (!run.tick())
		{
			finishBehavior();
		}
	}

	private void finishBehavior()
	{
		final AiBehavior.Run run = _behavior;
		_behavior = null;
		if (run == null)
		{
			return;
		}
		_bot.event("learn", "навык «" + run.name + "» для " + run.leader + ": " + run.endReason);
		if (_mode == Mode.BEHAVIOR)
		{
			setMode(_behaviorReturn == Mode.BEHAVIOR ? Mode.HUNT : _behaviorReturn, _behaviorReturnPlayer);
		}
		final Player lead = _bot.findPlayer(run.leader);
		if ((lead != null) && !run.endReason.isEmpty() && !run.endReason.startsWith("помогаю") && !run.endReason.startsWith("иду за"))
		{
			AiSocial.whisper(_bot.getPlayer(), lead, "Навык «" + run.name + "»: " + run.endReason + ".");
		}
	}

	/** A behaviour step switches to ASSIST / FOLLOW for the leader (the running program stays). */
	synchronized void runMode(Mode mode, String leader)
	{
		final AiBehavior.Run run = _behavior;
		setMode(mode, leader);
		_behavior = run;
	}

	/** A behaviour step with a time lets the ASSIST / FOLLOW mode work this tick. */
	synchronized void modeTick()
	{
		final Player me = _bot.getPlayer();
		if ((me != null) && ((_mode == Mode.ASSIST) || (_mode == Mode.FOLLOW)))
		{
			leaderTick(me);
		}
	}

	/** R4-fix3: a player said something to the bot (any channel) - a STAY / SIT for him lasts on. */
	void heard(String player)
	{
		if ((player != null) && player.equalsIgnoreCase(String.valueOf(_modePlayer)))
		{
			_heardAt = System.currentTimeMillis();
		}
	}

	/** R4-fix3: STAY / SIT asked by a player ends when he is gone (offline, far away) or silent for {@value #STAY_MAX_MS} ms. */
	private void stayTick(Player me)
	{
		if (AiCompanion.serving(_bot))
		{
			return; // Companion (09.12, owner quiz): "wait" on service lasts until a new order - no timer, no "he went away".
		}
		if (_modePlayer == null)
		{
			return; // The bot sat down by itself (rest): AiHunt/AiBot end it.
		}
		final long now = System.currentTimeMillis();
		final Player who = _bot.findPlayer(_modePlayer);
		String why = null;
		if (who == null)
		{
			why = _modePlayer + " ушёл из игры";
		}
		else if (me.calculateDistance2D(who) > STAY_AWAY)
		{
			if (_awaySince == 0)
			{
				_awaySince = now;
			}
			else if ((now - _awaySince) > STAY_AWAY_MS)
			{
				why = _modePlayer + " ушёл далеко";
			}
		}
		else
		{
			_awaySince = 0;
		}
		if ((why == null) && ((now - Math.max(_stayAt, _heardAt)) > STAY_MAX_MS))
		{
			why = _modePlayer + " давно ничего не говорит";
		}
		if (why != null)
		{
			if (dbg())
			{
				dbg("MODE", _mode + " for " + _modePlayer + " ends: " + why + " - back to own business");
			}
			_bot.event("plan", (_mode == Mode.SIT ? "посидел" : "постоял") + ", как просили, но " + why + " - вернулся к своим делам");
			setMode(Mode.HUNT, null);
		}
	}

	/** R4-fix3: the bot follows a player who shows it the way (LEAD) - it does not know the way itself. */
	boolean isBeingLed()
	{
		return (_mode == Mode.FOLLOW) && (_leadBy != null);
	}

	/** ASSIST / FOLLOW: stay close to the player; ASSIST fights only threats (no random monsters around). */
	private void leaderTick(Player me)
	{
		final Player leader = _bot.findPlayer(_modePlayer);
		if (me.isFlying() && (leader != null) && (me.calculateDistance3D(leader) < LEADER_LOST))
		{
			// ADR-0095 (owner 21.12: "take a wyvern and fly after me"): in the air there is no geodata and no road - straight after him.
			if (!me.isMoving() && (me.calculateDistance3D(leader) > 300))
			{
				me.getAI().setIntentionMoveTo(new Location(leader.getX() - 120, leader.getY() - 120, leader.getZ()));
			}
			return;
		}
		if (AiCompanion.leaderTick(_bot, me, leader))
		{
			return; // Companion (09.12, owner quiz): on service the owner gone / far away is her own business (home, a call).
		}
		if (leader == null)
		{
			if (dbg())
			{
				dbg("MODE", _mode + ": player " + _modePlayer + " not online / not found - back to HUNT");
			}
			_bot.event("lost", "игрок " + _modePlayer + " ушёл из игры, вернулся к своим делам");
			setMode(Mode.HUNT, null);
			return;
		}
		final double d = me.calculateDistance3D(leader);
		if ((d > LEADER_LOST) && (_mode == Mode.FOLLOW) && catchUp(me, leader))
		{
			return; // R4-fix3: flying / walking after him (he took a gatekeeper or read SoE).
		}
		if ((d <= LEADER_LOST) && (_catchUpSince > 0))
		{
			_catchUpSince = 0;
			_catchUp = null;
		}
		if ((d > LEADER_LOST) && (_catchUp == null))
		{
			if (dbg())
			{
				dbg("MODE", _mode + ": " + leader.getName() + " is " + (int) d + " away (teleported?) - back to HUNT");
			}
			_bot.event("lost", "потерял из виду " + leader.getName() + " (он ушёл далеко или телепортировался), вернулся к своим делам");
			setMode(Mode.HUNT, null);
			return;
		}
		if (_mode == Mode.ASSIST)
		{
			if (AiPull.active(_bot) && AiPull.tick(_bot, me))
			{
				return; // Core 18.11e: bringing / killing the monsters it pulled to the sitters.
			}
			if (AiAssist.strike(_bot, me, leader))
			{
				return; // ADR-0089: a player the leader points at - own side refused, a stranger by the verdict; the fight is AiCombat's.
			}
			final Creature found = _bot.findThreat(leader);
			// Phase 2: a buffer / healer of a party the bots made heals and buffs from the spot; it hits only what attacks it.
			Creature threat = (found != null) && _bot.getGroup().supportOnly() && !AiBot.onMe(found, me) ? null : found;
			// Core 07.12b (user quiz 07.12): a resting member, or a mystic out of mana free to sit (AiMana.Step.SIT), keeps sitting while the
			// party's fighters hold the monsters - only one it must fight (AiMana.mustFight: on it, its pet, an unheld mystic, a fighter low
			// and alone) gets it up. The fighters pull to the camp meanwhile (AiPull) and the sitter gets the exp.
			if ((threat != null) && (_assistResting || (_bot.getHunt().manaStep(me) == AiMana.Step.SIT)) && !_bot.getHunt().mustFight(me))
			{
				threat = null;
			}
			if (threat != null)
			{
				if (_assistResting)
				{
					_assistResting = false;
					_bot.stand(); // Core 17.11: a fight ends the rest.
				}
				_bot.setHunting(true); // Autoplay fights the target with skills.
				_bot.attack(threat);
				return;
			}
			if (_bot.getHunt().looting().leads())
			{
				return; // ADR-0129 (user quiz 25.12): collects the drop of the party by its own timer; the monsters on it - above.
			}
			if (idleHunt(me, leader, false))
			{
				return; // Core 18.11: still on the monster picked while the leader is calm.
			}
			if (!_assistResting && AiPull.tick(_bot, me))
			{
				return; // Core 18.11e (user quiz): somebody sits - a fit fighter / mage pulls 1-2 monsters to the camp.
			}
			_bot.setHunting(false);
			if ((me.getTarget() instanceof Creature c) && c.isMonster())
			{
				_bot.clearTarget(); // Do not start fights of its own.
			}
			if (assistRest(me, d))
			{
				return;
			}
			if (idleHunt(me, leader, true))
			{
				return;
			}
		}
		if (_leadBy != null)
		{
			// R4-fix3: being led to the place the bot asked help with - arrived = the way is learned, no "вот он" needed.
			final int[] goal = _bot.getQuest().guideTarget();
			if ((goal != null) && (Math.hypot(goal[0] - me.getX(), goal[1] - me.getY()) <= LEAD_ARRIVE) && (me.calculateDistance2D(leader) <= 1500))
			{
				if (dbg())
				{
					dbg("PLAN", "LEAD arrived at the place it needed (" + _bot.getQuest().guideNeed() + ") - FOUND by itself");
				}
				found(new Step(Action.FOUND, _leadBy));
				return;
			}
		}
		if (d <= ASSIST_LEASH)
		{
			_bot.getMove().reset();
			return;
		}
		if (_bot.go(leader.getX(), leader.getY(), leader.getZ(), ASSIST_LEASH - 200, "идёт за игроком " + leader.getName()) == AiMove.Result.BLOCKED)
		{
			_bot.event("blocked", "не смог пройти к " + leader.getName() + " (не нашёл дорогу), вернулся к своим делам");
			setMode(Mode.HUNT, null);
		}
	}

	/**
	 * Core 17.11 (17.11 12:56, Devil's Isle: Corix's party - three casters at 1-9% MP, no healer - kept following and fighting, all three
	 * died within 15 s; ASSIST never rested, only a hunting bot did): an ASSIST member low on HP, or a caster low on MP, sits down next
	 * to the leader with no fight around and gets up rested (the same thresholds as a hunting bot, AiHunt), attacked, or when the
	 * leader walks off. A bot leader waits for it (AiHunt.rest); a live player sees it sit.
	 * @return {@code true} while resting
	 */
	/**
	 * Core 18.11: see {@link #IDLE_HUNT_AFTER_MS}. Only for a member of a bot leader (a live player's party keeps "no fights of its own"),
	 * not for a healer / buffer of the party, not while tired (AiHunt.partyTired).
	 * @param pick {@code false} - only keep hitting the monster picked before; {@code true} - pick a new one if the leader is calm long enough
	 * @return the member attacks a monster this tick
	 */
	private boolean idleHunt(Player me, Player leader, boolean pick)
	{
		if (AiHunt.pairMob(me, leader) != null)
		{
			// ADR-0108 (owner quiz 24.12, round 3): its pair has a monster - no other one, and the target stays (a mystic with a live pet waits for
			// the autoplay's socket to give it); a tired one still sits down.
			_idlePrey = null;
			if (pick || _assistResting || (_bot.getHunt().manaStep(me) == AiMana.Step.SIT))
			{
				return false;
			}
			_bot.setHunting(true);
			return true;
		}
		if (_bot.getGroup().supportOnly() || !AiBotManager.getInstance().isBot(leader) || AiHunt.partyTired(me))
		{
			_idlePrey = null;
			_leaderCalmSince = 0;
			return false;
		}
		final long now = System.currentTimeMillis();
		if (leader.isInCombat())
		{
			_leaderCalmSince = 0;
			_idlePrey = null;
			return false;
		}
		if (_leaderCalmSince == 0)
		{
			_leaderCalmSince = now;
		}
		final Creature prey = _idlePrey;
		if ((prey != null) && !prey.isAlikeDead() && (prey.calculateDistance3D(leader) <= (IDLE_HUNT_LEASH + 300)))
		{
			_bot.setHunting(true);
			_bot.attack(prey);
			return true;
		}
		_idlePrey = null;
		if (!pick || ((now - _leaderCalmSince) < IDLE_HUNT_AFTER_MS))
		{
			return false;
		}
		final Creature found = _bot.idleTarget(leader, IDLE_HUNT_LEASH);
		if (found == null)
		{
			return false;
		}
		_idlePrey = found;
		if (dbg())
		{
			dbg("MODE", "ASSIST IDLE HUNT: " + leader.getName() + " has not fought for " + ((now - _leaderCalmSince) / 1000) + " s - hits " + found.getName() + " Lv " + found.getLevel() + " nearby");
		}
		_bot.setHunting(true);
		_bot.attack(found);
		return true;
	}

	private boolean assistRest(Player me, double leaderDistance)
	{
		if (_assistResting)
		{
			final boolean rested = AiHunt.partyRested(me);
			if (rested || _bot.isUnderAttack() || _bot.getHunt().mustFight(me) || (leaderDistance > (ASSIST_LEASH * 2)))
			{
				_assistResting = false;
				_bot.stand();
				if (dbg())
				{
					dbg("MODE", "ASSIST rest over" + (rested ? "" : _bot.isUnderAttack() ? " (ATTACKED)" : " (the leader walked off)") + " (HP " + (int) me.getCurrentHp() + "/" + me.getMaxHp() + ", MP " + (int) me.getCurrentMp() + "/" + me.getMaxMp() + ")");
				}
				return false;
			}
			if (!me.isSitting())
			{
				_bot.sit();
			}
			return true;
		}
		// Core 07.12b (user quiz 07.12): a mystic out of mana free to sit (AiMana.Step.SIT) sits right after its fight (the combat stance);
		// nobody sits while a monster it must fight is there (AiMana.mustFight).
		if (!AiHunt.partyTired(me) || (me.isInCombat() && (_bot.getHunt().manaStep(me) != AiMana.Step.SIT)) || _bot.isUnderAttack() || _bot.getHunt().mustFight(me) || (leaderDistance > ASSIST_LEASH))
		{
			return false;
		}
		_bot.getMana().sitDown(); // Core 07.12b: the stand threshold of this rest (AiMana.STAND_MIN-STAND_MAX).
		_assistResting = true;
		_bot.getMove().reset();
		_bot.sit();
		_bot.event("rest", AiHunt.lowOnMana(me) ? "кончилась мана - сел отдохнуть рядом с " + _modePlayer : "мало здоровья - сел отдохнуть рядом с " + _modePlayer);
		if (dbg())
		{
			dbg("MODE", "ASSIST REST next to " + _modePlayer + ": HP " + (int) me.getCurrentHp() + "/" + me.getMaxHp() + ", MP " + (int) me.getCurrentMp() + "/" + me.getMaxMp());
		}
		return true;
	}

	/** Core 17.11: the member sits resting next to its leader (AiHunt: a bot leader waits for it). */
	boolean isAssistResting()
	{
		return _assistResting;
	}

	/**
	 * R4-fix3: the followed player is suddenly far (30.10: Admin flew off, Jorka/Ulion "lost him" and went hunting). Near enough -
	 * walk; far - the gatekeeper hop of the bot's nearest town that lands next to him (SoE to town first if far, AiErrand); while
	 * being led, the learned way starts where the bot lands. Gives up after {@value #CATCH_UP_MS} ms or with no hop there.
	 * @return {@code true} while catching up
	 */
	private boolean catchUp(Player me, Player leader)
	{
		final long now = System.currentTimeMillis();
		if (_catchUpSince == 0)
		{
			_catchUpSince = now;
		}
		if ((now - _catchUpSince) > CATCH_UP_MS)
		{
			_catchUp = null;
			return false;
		}
		if (_catchUp != null)
		{
			final AiErrand.Status status = _catchUp.tick();
			if (status == AiErrand.Status.RUNNING)
			{
				return true;
			}
			final String result = _catchUp.result();
			_catchUp = null;
			if (dbg())
			{
				dbg("MODE", "catch-up flight after " + leader.getName() + ": " + status + " - " + result);
			}
			_bot.event("lead", result);
			if (status != AiErrand.Status.DONE)
			{
				return false;
			}
			if (_leadBy != null)
			{
				_leadSince = now; // The way is learned from where the bot landed (the flight is not a road).
			}
			_catchUpSince = now;
			return true;
		}
		final double far = me.calculateDistance2D(leader);
		if (far <= CATCH_UP_WALK)
		{
			final AiMove.Result r = _bot.go(leader.getX(), leader.getY(), leader.getZ(), ASSIST_LEASH - 200, "догоняет " + leader.getName());
			return r != AiMove.Result.BLOCKED;
		}
		final int town = AiRoutes.nearestTownAnyDistance(me.getX(), me.getY());
		AiData.Hop best = null;
		double bestD = CATCH_UP_HOP_NEAR;
		if (town >= 0)
		{
			for (AiData.Hop hop : AiData.getTowns().get(town).hops())
			{
				final double dh = Math.hypot(hop.x() - leader.getX(), hop.y() - leader.getY());
				if (dh < bestD)
				{
					bestD = dh;
					best = hop;
				}
			}
		}
		if (best == null)
		{
			if (dbg())
			{
				dbg("MODE", "catch-up: " + leader.getName() + " is " + (int) far + " away at " + AiBot.pos(leader) + ", no hop of the nearest town lands near him");
			}
			return false;
		}
		if (dbg())
		{
			dbg("MODE", "catch-up: " + leader.getName() + " is " + (int) far + " away - flies to " + best.name() + " (" + (int) bestD + " from him, fee " + best.fee() + ")");
		}
		_bot.event("lead", leader.getName() + " улетел в " + best.name() + " - лечу следом");
		_catchUp = new AiErrand(_bot, AiErrand.Kind.TELEPORT, 0, 0, best.name());
		return true;
	}

	private void startStep(Step step)
	{
		switch (step.action())
		{
			case ASSIST:
			{
				setMode(Mode.ASSIST, step.player());
				break;
			}
			case FOLLOW:
			{
				setMode(Mode.FOLLOW, step.player());
				break;
			}
			case HUNT_HERE:
			{
				_bot.setHomeHere();
				AiCompanion.huntHere(_bot); // ADR-0037: on service the owner's "hunt here" is a hunt, not the rest of the service (until his next order).
				setMode(Mode.HUNT, null);
				break;
			}
			case STAY:
			{
				setMode(Mode.STAY, step.player());
				AiCompanion.waitHere(_bot); // Companion (09.12, owner quiz): "wait" = stand right here.
				break;
			}
			case SIT:
			{
				setMode(Mode.SIT, step.player());
				AiCompanion.waitHere(_bot); // Companion (09.12, owner quiz): "wait" = stand right here.
				break;
			}
			case RESUME:
			{
				_bot.stand();
				setMode(Mode.HUNT, null);
				_bot.event("plan", step.player() + " отпустил - продолжаю своё дело");
				break;
			}
			case STAND:
			{
				_bot.stand();
				if (_mode == Mode.SIT)
				{
					setMode(Mode.STAY, null);
				}
				break;
			}
			case COME:
			{
				_bot.setHunting(false);
				_bot.stand();
				break;
			}
			case RESTOCK:
			{
				_trip.force();
				setMode(Mode.HUNT, null); // Trips run in HUNT mode.
				break;
			}
			case BUY:
			case DEPOSIT:
			case WITHDRAW:
			case GO_TO:
			case GO_TOWN:
			{
				_bot.setHunting(false);
				_bot.stand();
				_errand = new AiErrand(_bot, AiErrand.Kind.valueOf(step.action().name()), step.itemId(), step.count(), step.target());
				break;
			}
			case SELL_BUFFS:
			case BUY_BUFFS:
			{
				_bot.setHunting(false);
				_bot.stand();
				_deal = _bot.getBuffs().startPlayerDeal(step);
				break;
			}
			case UNSTUCK:
			{
				_bot.setHunting(false);
				// R4-fix3: «тп в город» - a Scroll of Escape like a player; without one - /unstuck. Following the player who asked
				// goes on (he usually flies to town too and leads on from there).
				final boolean leader = (_mode == Mode.FOLLOW) && step.player().equalsIgnoreCase(String.valueOf(_modePlayer));
				if (!_bot.useEscapeScroll("chat command from " + step.player()))
				{
					_bot.teleportToTown("chat command UNSTUCK from " + step.player());
					_bot.event("teleport", "по просьбе " + step.player() + " телепортировался в ближайший город (/unstuck)");
				}
				if (!leader && (_mode != Mode.HUNT))
				{
					setMode(Mode.HUNT, null);
				}
				break;
			}
			case GO_HOME:
			{
				_bot.setHunting(false);
				break;
			}
			case LEAVE_PARTY:
			{
				_bot.leaveParty();
				break;
			}
			case TELEPORT:
			{
				_bot.setHunting(false);
				_bot.stand();
				_errand = new AiErrand(_bot, AiErrand.Kind.TELEPORT, 0, 0, step.target());
				break;
			}
			case TALK_NPC:
			{
				_bot.setHunting(false);
				_bot.stand();
				_errand = new AiErrand(_bot, AiErrand.Kind.TALK, 0, 0, step.target());
				break;
			}
			case CHOOSE:
			{
				finish(step, "npc", AiAct.choose(_bot, step.target()));
				break;
			}
			case EQUIP:
			{
				finish(step, "equip", AiAct.equip(_bot, step.target()));
				break;
			}
			case UNEQUIP:
			{
				finish(step, "equip", AiAct.unequip(_bot, step.target()));
				break;
			}
			case USE_ITEM:
			{
				finish(step, "item", AiAct.useItem(_bot, step.target()));
				break;
			}
			case USE_SKILL:
			{
				final String[] arg = (step.target() + ARG_SEP).split(ARG_SEP, -1);
				finish(step, "skill", AiAct.useSkill(_bot, arg[0], arg[1]));
				break;
			}
			case ATTACK:
			{
				_bot.stand();
				final String outcome = AiAct.attack(_bot, step.target());
				if (!outcome.startsWith("не "))
				{
					setMode(Mode.HUNT, null); // The fight goes on in the hunt (autoplay); the target stays the one he named.
				}
				finish(step, "fight", outcome);
				break;
			}
			case PICKUP:
			{
				finish(step, "loot", AiAct.pickup(_bot));
				break;
			}
			case EMOTE:
			{
				finish(step, "emote", AiAct.emote(_bot, step.target()));
				break;
			}
			case REMEMBER_SKILL:
			{
				finish(step, "learn", AiSkills.learn(step.target(), historyOf(step.player()), step.player()));
				break;
			}
			case DO_SKILL:
			{
				doSkill(step);
				break;
			}
			case POWER:
			{
				_power = AiCompanion.powerStep(_bot, step); // ADR-0037: the right and the check again; a dangerous one asks "yes" (no report).
				break;
			}
			case BODY:
			{
				_bot.setHunting(false);
				_body = AiHandsBody.begin(_bot, step.target(), step.count(), step.player());
				break;
			}
			case LEAD:
			{
				setMode(Mode.FOLLOW, step.player());
				_leadSince = System.currentTimeMillis(); // The leader's trail from now on becomes the route (AiMove.playerTrail).
				_leadBy = step.player();
				_bot.event("lead", step.player() + " ведёт меня - запоминаю дорогу");
				break;
			}
			case FOUND:
			{
				found(step);
				break;
			}
			case QUEST_TOGETHER:
			{
				_bot.getQuest().setPartyQuest(true);
				_partyHuntUntil = 0;
				_bot.event("party", step.player() + " согласился помочь с моим квестом - делаем его вместе");
				setMode(Mode.HUNT, null);
				break;
			}
			case HUNT_TOGETHER:
			{
				_bot.getQuest().setPartyQuest(false);
				_partyHuntUntil = System.currentTimeMillis() + HUNT_TOGETHER_MS;
				_bot.event("party", "качаюсь вместе с " + step.player() + " - квест подождёт");
				setMode(Mode.HUNT, null);
				break;
			}
			case NONE:
			default:
			{
				break;
			}
		}
	}

	private boolean stepDone(Step step)
	{
		switch (step.action())
		{
			case COME:
			{
				final Player player = _bot.findPlayer(step.player());
				if (player == null)
				{
					return true;
				}
				if (AiCompanion.takesCall(_bot, player))
				{
					return true; // Companion (09.12, owner quiz): on service she comes from any distance - her tick leads her now.
				}
				if (!_bot.isNear(player, COME_MAX))
				{
					finish(step, "plan", step.player() + " позвал, но он слишком далеко (" + (int) _bot.getPlayer().calculateDistance2D(player) + " шагов), не пошёл");
					return true;
				}
				final AiMove.Result result = _bot.go(player.getX(), player.getY(), player.getZ(), ARRIVE_DISTANCE - 50, "идёт к игроку " + player.getName());
				if (result == AiMove.Result.ARRIVED)
				{
					setMode(Mode.ASSIST, step.player()); // Came to the player -> help him, like a human would.
					return true;
				}
				if (result == AiMove.Result.BLOCKED)
				{
					finish(step, "blocked", "не смог подойти к " + step.player() + ": не нашёл дорогу");
					return true;
				}
				return false;
			}
			case BUY:
			case DEPOSIT:
			case WITHDRAW:
			case GO_TO:
			case GO_TOWN:
			case TELEPORT:
			case TALK_NPC:
			{
				final AiErrand errand = _errand;
				if (errand == null)
				{
					return true;
				}
				final AiErrand.Status status = errand.tick();
				if (status == AiErrand.Status.RUNNING)
				{
					return false;
				}
				finish(step, step.action() == Action.BUY ? "buy" : step.action().name().toLowerCase(Locale.ROOT), errand.result());
				if ((step.action() == Action.TELEPORT) && (status == AiErrand.Status.DONE))
				{
					_bot.setHomeHere(); // Asked to fly there: the bot hunts there until it outgrows the place.
				}
				_errand = null;
				return true;
			}
			case SELL_BUFFS:
			case BUY_BUFFS:
			{
				final AiBuffs.PlayerDeal deal = _deal;
				if (deal == null)
				{
					return true;
				}
				if (deal.tick() == AiErrand.Status.RUNNING)
				{
					return false;
				}
				finish(step, "buffs", deal.result());
				_deal = null;
				return true;
			}
			case POWER:
			{
				final java.util.concurrent.CompletableFuture<String> power = _power;
				if ((power != null) && !power.isDone())
				{
					return false; // The power runs on a pool thread (AiPowersBody.run).
				}
				final String outcome = power == null ? null : power.getNow(null);
				_power = null;
				if (outcome != null)
				{
					finish(step, "power", outcome);
				}
				return true;
			}
			case BODY:
			{
				final String outcome = _body == null ? "не вышло: движение прервано" : _body.tick();
				if (outcome == null)
				{
					return false;
				}
				_body = null;
				if ((_mode == Mode.STAY) || (_mode == Mode.SIT))
				{
					AiCompanion.waitHere(_bot); // On service the place she was moved to is the place she waits at.
				}
				finish(step, "move", outcome);
				return true;
			}
			case GO_HOME:
			{
				final AiMove.Result result = _bot.walkHome();
				if (result == AiMove.Result.MOVING)
				{
					return false;
				}
				if (result == AiMove.Result.BLOCKED)
				{
					finish(step, "blocked", "не смог дойти до своего места охоты: не нашёл дорогу");
				}
				if (AiCompanion.serving(_bot))
				{
					setMode(Mode.STAY, AiCompanion.owner(_bot)); // Companion (09.12, owner quiz): sent home on service - she waits there, not called straight back.
					return true;
				}
				setMode(Mode.HUNT, null);
				return true;
			}
			default:
			{
				return true; // Instant steps.
			}
		}
	}

	/** R5-S: steps that teach (done for a player, succeeded) go to the history for remember_skill. */
	static final Set<Action> TEACHABLE =EnumSet.of(Action.GO_TO, Action.GO_TOWN, Action.TELEPORT, Action.UNSTUCK, Action.TALK_NPC, Action.CHOOSE, Action.EQUIP, Action.UNEQUIP, Action.USE_ITEM, Action.USE_SKILL, Action.ATTACK, Action.PICKUP, Action.EMOTE, Action.BUY, Action.DEPOSIT, Action.WITHDRAW, Action.DO_SKILL, Action.BODY);

	private synchronized void remember(Step step, String outcome)
	{
		if ((step.player() == null) || !TEACHABLE.contains(step.action()) || (outcome == null) || outcome.startsWith("не ") || outcome.contains(": не "))
		{
			return;
		}
		_history.add(new Object[]
		{
			step.player(),
			System.currentTimeMillis(),
			step
		});
		while (_history.size() > (HISTORY_MAX * 3))
		{
			_history.remove(0);
		}
	}

	/** The last steps done for this player (fresh, at most HISTORY_MAX) as [action, target, itemId, count]. */
	private synchronized List<String[]> historyOf(String player)
	{
		final List<String[]> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		for (Object[] h : _history)
		{
			if (String.valueOf(h[0]).equalsIgnoreCase(player) && ((now - (Long) h[1]) <= HISTORY_MS))
			{
				final Step s = (Step) h[2];
				out.add(new String[]
				{
					s.action().name().toLowerCase(Locale.ROOT),
					s.target() == null ? "" : s.target(),
					String.valueOf(s.itemId()),
					String.valueOf(s.count())
				});
			}
		}
		_history.removeIf(h -> String.valueOf(h[0]).equalsIgnoreCase(player)); // Taught: the next skill starts from here.
		return out.size() > HISTORY_MAX ? new ArrayList<>(out.subList(out.size() - HISTORY_MAX, out.size())) : out;
	}

	/** R5-S: a learned skill - its steps go to the front of the plan (after this one), done for the player who asked. */
	private void doSkill(Step step)
	{
		final AiSkills.Learned l = AiSkills.findLearned(step.target());
		if (l == null)
		{
			finish(step, "learn", "не знаю навыка «" + step.target() + "» - меня ему не учили");
			return;
		}
		if (l.program() != null)
		{
			// Core 06.11b: a behaviour skill (written by the model from the player's words) - it runs until done or a command.
			startBehavior(l.name(), l.program(), step.player());
			finish(step, "learn", "начинаю навык «" + l.name() + "»: " + l.explain());
			return;
		}
		final List<Step> steps = skillSteps(l.steps(), step.player());
		synchronized (this)
		{
			for (int i = steps.size() - 1; i >= 0; i--)
			{
				_plan.addFirst(i == (steps.size() - 1) ? steps.get(i).withReporter(step.reporter()) : steps.get(i));
			}
		}
		_bot.event("learn", "делаю выученный навык «" + l.name() + "»: " + AiSkills.describe(l));
	}

	/** The steps of a learned skill's lines [action, target, itemId, count]: no skill inside a skill, never a power (ADR-0037). */
	static List<Step> skillSteps(List<String[]> lines, String player)
	{
		final List<Step> steps = new ArrayList<>();
		for (String[] s : lines)
		{
			final Action a = Action.parse(s[0]);
			if ((a != Action.NONE) && (a != Action.DO_SKILL) && (a != Action.REMEMBER_SKILL) && (a != Action.POWER))
			{
				steps.add(new Step(a, player, Integer.parseInt(s[2]), Integer.parseInt(s[3]), s[1], null));
			}
		}
		return steps;
	}

	/** The outcome of a commanded step: journal (the model reads it) and the player who asked (through the reporter). */
	private void finish(Step step, String kind, String outcome)
	{
		_bot.event(kind, outcome);
		remember(step, outcome);
		if (dbg())
		{
			dbg("PLAN", "outcome of " + step + ": " + outcome + (step.reporter() != null ? " -> reported to " + step.player() : ""));
		}
		if (step.reporter() != null)
		{
			try
			{
				step.reporter().report(outcome);
			}
			catch (Exception e)
			{
				if (dbg())
				{
					dbg("PLAN", "report failed: " + e);
				}
			}
		}
	}

	// ---------------------------------------------------------------- R4-fix P1: instant commands, U5: "show me the way"

	/**
	 * A player's command recognized by code (no model, &lt;= 1 s): applied now, the model only answers afterwards. In a fight with
	 * a player (PvP, duel, raid) the fight goes first and the plan waits for the next tick (U1).
	 */
	synchronized void command(List<Step> steps)
	{
		AiCompanion.onCommand(_bot); // Companion (09.12, owner quiz): a new order first drops her call / buffer trip (a COME below starts a new call).
		setPlan(steps);
		if (!_bot.getCombat().isFighting() && !_bot.getCombat().isFleeing())
		{
			tick();
		}
	}

	private static final String[] FILLER =
	{
		"пожалуйста",
		"плиз",
		"плз",
		"pls",
		"please",
		"давай",
		"ну",
		"эй",
		"hey",
		"ok",
		"ок",
		"ладно",
		"быстро",
		"bystro",
		"davai",
		"ей",
		"срочно"
	};

	/** Phrase -> action. Checked on the line without the bot's name and filler words; the phrase must start the line. */
	private static final String[][] INSTANT =
	{
		// "show me the way" first: "иди за мной, покажу" is LEAD, not FOLLOW.
		{"LEAD", "иди за мной покажу", "за мной покажу", "пошли покажу", "пойдем покажу", "пойдём покажу", "покажу дорогу", "покажу где", "щас покажу", "сейчас покажу", "покажу", "провожу", "проведу", "отведу", "доведу", "пошли провожу", "пошли отведу", "пошли доведу", "idi za mnoi pokazhu", "za mnoi pokazhu", "poshli pokazhu", "poidem pokazhu", "poydem pokazhu", "pokazhu", "provozhu", "provedu", "otvedu", "dovedu", "poshli provozhu", "poshli otvedu", "follow me i will show", "i will show you", "ill show you", "i will lead you"},
		{"FOUND", "вот он", "вот она", "это он", "это она", "вот тут", "вот здесь", "пришли", "мы пришли", "вот это место", "vot on", "vot ona", "eto on", "prishli", "here it is", "this is it", "we are here"},
		{"STAY", "стой", "стоп", "стоять", "замри", "жди", "подожди", "жди тут", "жди здесь", "stoi", "stoy", "stop", "zhdi", "podozhdi", "wait", "stay"},
		{"FOLLOW", "иди за мной", "за мной", "пошли со мной", "пойдем со мной", "пойдём со мной", "idi za mnoi", "idi za mnoy", "za mnoi", "za mnoy", "follow me", "follow"},
		{"COME", "иди сюда", "иди ко мне", "ко мне", "сюда", "подойди", "ko mne", "idi suda", "idi syuda", "suda", "syuda", "come here", "come"},
		{"SIT", "сядь", "садись", "сиди", "присядь", "отдохни", "sad", "syad", "sit", "sit down"},
		{"STAND", "встань", "вставай", "подъем", "подъём", "vstan", "stand up", "stand"},
		{"UNSTUCK", "тп в город", "тпнись в город", "тпшнись в город", "тпхнись в город", "телепорт в город", "тп домой", "тпшнись домой", "соешся", "соеш", "сое", "соешку", "анстак", "unstuck", "tp v gorod", "tpnis v gorod", "tpshnis v gorod", "tphnis v gorod", "teleport v gorod", "tp domoi", "tp domoy", "soe", "soesh", "soeshsya", "tp to town", "go to town by soe"},
		{"GO_HOME", "иди качайся", "качайся", "иди кач", "иди охоться", "иди фарми", "свободен", "занимайся своими делами", "иди по своим делам", "kachaisya", "kachaysya", "idi kachaisya", "idi kachaysya", "go hunt", "go farm", "dismissed"},
		{"RESUME", "иди дальше", "иди куда шел", "иди куда шла", "иди по делам", "можешь идти", "можешь идти дальше", "продолжай", "свободна", "ступай", "иди", "idi dalshe", "idi kuda shel", "idi kuda shla", "mozhesh idti", "prodolzhai", "prodolzhay", "svobodna", "idi", "go on", "carry on", "continue", "go"}
	};
	/** R4-fix3: these groups allow a longer tail after the phrase («пошли покажу где спавн медведей»). */
	private static final java.util.Set<String> LONG_TAIL = java.util.Set.of("LEAD", "UNSTUCK", "RESUME");
	/** R4-fix3: a short line ending with these lets the bot go («не за что, иди»). */
	private static final java.util.Set<String> RESUME_LAST = java.util.Set.of("иди", "ступай", "idi", "go", "продолжай", "prodolzhai");

	/**
	 * Recognizes a short command in a player's line (Russian, translit, English) - "стой", "за мной", "ко мне", "сядь", "иди
	 * качайся", "иди за мной, покажу", "вот он". Longer lines and questions go to the model.
	 * @param botName the bot's name (removed from the line)
	 * @return the action, or {@code null}
	 */
	static Action instant(String text, String botName)
	{
		return instant(text, botName, false);
	}

	/** @param exact ADR-0094, a bot with the cloud model: the phrase alone is an order («встань»), one with a tail goes to the model («встань и станцуй») */
	static Action instant(String text, String botName, boolean exact)
	{
		if ((text == null) || (text.length() > 60) || text.contains("?"))
		{
			return null;
		}
		String t = (" " + text.toLowerCase(Locale.ROOT) + " ").replace('ё', 'е');
		t = t.replace(" " + botName.toLowerCase(Locale.ROOT) + " ", " ").replaceAll("[^\\p{L}\\p{N} ]", " ");
		for (String f : FILLER)
		{
			t = t.replace(" " + f + " ", " ");
		}
		t = t.replace(botName.toLowerCase(Locale.ROOT), " ").replaceAll("\\s+", " ").trim();
		if (t.isEmpty() || (t.split(" ").length > 6))
		{
			return null;
		}
		for (String[] group : INSTANT)
		{
			for (int i = 1; i < group.length; i++)
			{
				final String phrase = group[i].replace('ё', 'е');
				final int tail = LONG_TAIL.contains(group[0]) ? 5 : 3;
				if (t.equals(phrase) || (!exact && t.startsWith(phrase + " ") && (t.split(" ").length <= (phrase.split(" ").length + tail))))
				{
					return Action.valueOf(group[0]);
				}
			}
		}
		final String[] words = t.split(" ");
		if (!exact && (words.length <= 4) && RESUME_LAST.contains(words[words.length - 1]))
		{
			return Action.RESUME;
		}
		return null;
	}

	/** U5: "вот он" - the trail of the leader becomes a learned route to what stands here; the bot goes on with its own business. */
	private void found(Step step)
	{
		final Player me = _bot.getPlayer();
		final Player leader = _bot.findPlayer(_leadBy != null ? _leadBy : step.player());
		if ((me == null) || (leader == null))
		{
			finish(step, "lead", "не понял, где мы - " + step.player() + " не рядом");
			return;
		}
		// R4-fix2: a route is learned only after "иди за мной, покажу" and only next to the leader (30.10: the model's own
		// FOUND after Belvin had teleported away stored a 17-point "route" to a random spot).
		if ((_leadSince <= 0) || (me.calculateDistance2D(leader) > 1500))
		{
			if (dbg())
			{
				dbg("PLAN", "FOUND ignored: " + (_leadSince <= 0 ? "nobody was leading" : "the leader is " + (int) me.calculateDistance2D(leader) + " away") + " - no route learned");
			}
			finish(step, "lead", _leadSince <= 0 ? "меня никто не вёл - дорогу не запоминал" : "я отстал от " + leader.getName() + " - дорогу не запомнил");
			return;
		}
		final long since = _leadSince;
		final AiBot.Spot target = _bot.spotNear(leader);
		final List<int[]> trail = AiMove.playerTrail(leader, since);
		final AiLearned.Route route = AiLearned.addRoute(target.name(), target.npcId(), target.x(), target.y(), target.z(), trail, leader.getName(), "follow");
		_leadBy = null;
		_leadSince = 0;
		final String outcome = route != null ? leader.getName() + " показал дорогу к " + target.name() + " - запомнил её (" + route.pts().size() + " точек), теперь её знают все" : "дошли до " + target.name() + ", но путь слишком короткий, чтобы его запоминать";
		finish(step, "route", outcome);
		if (route != null)
		{
			_bot.getQuest().helpReceived(); // R4-fix2: the quest given up for want of the way may be taken again.
		}
		setMode(Mode.HUNT, null); // Back to own business from here (a quest NPC, a shop...).
	}

	/** Applies a standing behaviour and the matching body state. */
	void setMode(Mode mode, String player)
	{
		if ((mode == Mode.HUNT) && AiCompanion.serving(_bot) && !AiCompanion.huntOrder(_bot))
		{
			// Companion (09.12, owner quiz): on service "back to own business" is back to the owner (ASSIST) or waiting (STAY); her release sets her free before its setMode(HUNT).
			// ADR-0037: the hunt the owner ordered (HUNT_HERE) stays the hunt until his next order.
			mode = AiCompanion.restMode(_bot);
			final String owner = AiCompanion.owner(_bot);
			player = mode == Mode.ASSIST ? owner : (owner != null) && (_bot.findPlayer(owner) != null) ? owner : null;
		}
		if (dbg())
		{
			dbg("MODE", "mode " + _mode + (_modePlayer != null ? "(" + _modePlayer + ")" : "") + " -> " + mode + (player != null ? "(" + player + ")" : ""));
		}
		if ((mode != Mode.BEHAVIOR) && (_behavior != null))
		{
			_behavior = null; // Core 06.11b: a player's command ends a behaviour skill (runMode keeps it).
		}
		if (_assistResting && ((mode != Mode.ASSIST) || (player == null) || !player.equalsIgnoreCase(String.valueOf(_modePlayer))))
		{
			_assistResting = false;
			_bot.stand(); // Core 17.11: a new order ends the rest next to the old leader.
		}
		_mode = mode;
		_modePlayer = player;
		_stayAt = System.currentTimeMillis();
		_heardAt = 0;
		_awaySince = 0;
		_catchUp = null;
		_catchUpSince = 0;
		_bot.getMove().reset();
		if (mode != Mode.FOLLOW)
		{
			_leadBy = null;
		}
		switch (mode)
		{
			case HUNT:
			{
				_bot.stand();
				_bot.setHunting(true);
				break;
			}
			case ASSIST:
			{
				_bot.stand();
				_bot.setHunting(false); // Autoplay only while there is a threat (leaderTick).
				_bot.clearTarget();
				break;
			}
			case FOLLOW:
			{
				_bot.stand();
				_bot.setHunting(false);
				_bot.clearTarget();
				break;
			}
			case STAY:
			{
				_bot.stand();
				_bot.setHunting(false);
				_bot.clearTarget();
				_bot.halt(); // R4-fix P1: "стой" stops the walk at once.
				break;
			}
			case SIT:
			{
				_bot.setHunting(false);
				_bot.clearTarget();
				_bot.halt();
				_bot.sit();
				break;
			}
			case BEHAVIOR:
			{
				_bot.stand();
				_bot.setHunting(false);
				_bot.clearTarget();
				break;
			}
		}
	}
}
