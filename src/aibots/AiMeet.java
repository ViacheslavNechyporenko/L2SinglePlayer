/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Two bots meet to hand something over (06.11, user: "Peros agreed to help Iska with adena and just stood waiting; Iska ran to him
 * through aggressive monsters, did not fight back and died right in front of him; Peros saw it and did not help - and no trade
 * happens in a fight anyway").
 * No core calls: positions and states through Player getters; walking AiMove, fights AiBot / AiCombat, the trade AiSocial.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * A meeting of two bots for a hand-over (now: adena for a stuck quest's teleport, AiRescue). Both bots are driven by it from their
 * own ticks ({@link AiBot}, after escapes and flights, before duels, buff deals, groups and the goals), like two players who agreed
 * to meet:
 * <ol>
 * <li><b>Both walk</b>: the asker to the donor, the donor towards the asker until they are {@value #DONOR_WAIT} apart (then it waits
 * for the last steps). The walk keeps out of aggressive monsters' range where there is a way round (AiMove / AiPath).</li>
 * <li><b>Attacked on the way</b>: the bot fights back first ({@link AiBot#fightBack}: the attacker with the least HP, a Scroll of
 * Escape when about to die) - the meeting waits.</li>
 * <li><b>The partner is attacked</b> within {@value #HELP_RANGE}: the bot helps - fights that monster (AiCombat, its skills).</li>
 * <li><b>Together</b> (within {@value #TRADE_RANGE}): the trade window opens only when nothing attacks either of them and the
 * combat stance is over (or after {@value #CALM_WAIT_MS} ms of quiet).</li>
 * </ol>
 * The meeting ends after the trade, when one of them dies or leaves, the donor has no money left, there is no way to each other,
 * or after {@value #MEET_MS} ms. A bot in a meeting is busy: no buff deals, groups, duels; a player's order comes first.
 */
final class AiMeet
{
	/** One meeting, shared by both bots. */
	static final class Meeting
	{
		final AiBot asker;
		final AiBot donor;
		final int amount;
		final String purpose;
		final long created = System.currentTimeMillis();
		volatile boolean over;
		volatile boolean success;
		volatile String why = "";
		/** The meeting failed through the asker (it died, left): the donor may be asked again. */
		volatile boolean askerFault;
		int tradeFails;
		int blocked;
		long togetherSince;
		/**
		 * Core 14.11 (AiMarket): goods the donor (seller) hands over for {@code amount} adena paid by the asker (buyer), or
		 * {@code null} for an adena hand-over. The seller first goes to the town {@code town} (its gatekeeper) and takes what is in
		 * its warehouse there; the buyer waits in town.
		 */
		final Map<Integer, Integer> goods;
		final int town;
		volatile boolean prepared;
		final java.util.List<AiErrand> errands = new java.util.ArrayList<>();
		int errand;
		/**
		 * Core 03.12 (user quiz 03.12): {@link Bring#RETURN} - the donor brings back what fell out of the asker at its death (no money);
		 * {@link Bring#SUPPLY} - the donor brings a red name its potions / shots from its own bag for {@code amount}. {@code null} - an
		 * adena hand-over or a sale. The asker lives on (hunts) while the donor is far.
		 */
		final Bring bring;

		Meeting(AiBot asker, AiBot donor, int amount, String purpose)
		{
			this(asker, donor, amount, purpose, null, -1, null);
		}

		Meeting(AiBot asker, AiBot donor, int amount, String purpose, Map<Integer, Integer> goods, int town)
		{
			this(asker, donor, amount, purpose, goods, town, null);
		}

		Meeting(AiBot asker, AiBot donor, int amount, String purpose, Map<Integer, Integer> goods, int town, Bring bring)
		{
			this.asker = asker;
			this.donor = donor;
			this.amount = amount;
			this.purpose = purpose;
			this.goods = goods;
			this.town = town;
			this.bring = bring;
			prepared = goods == null;
		}

		boolean sale()
		{
			return goods != null;
		}

		AiBot other(AiBot bot)
		{
			return bot == asker ? donor : asker;
		}

		String describe()
		{
			if (sale())
			{
				return donor.getName() + " -> " + asker.getName() + " " + AiMarket.describe(goods) + " for " + amount + " adena" + (prepared ? "" : " (seller on the way)") + ", " + ((System.currentTimeMillis() - created) / 1000) + " s";
			}
			return donor.getName() + " -> " + asker.getName() + " " + amount + " adena (" + purpose + "), " + ((System.currentTimeMillis() - created) / 1000) + " s";
		}
	}

	/** Core 03.12: what a bringing meeting carries (see {@link Meeting#bring}). */
	enum Bring
	{
		RETURN,
		SUPPLY
	}

	/** The meeting gives up after this long. */
	static final long MEET_MS = 6 * 60_000;
	/** Core 03.12: a bringing meeting gives up after this long (the donor may walk across a region). */
	static final long BRING_MS = 20 * 60_000;
	/** Core 03.12: the asker of a bringing meeting goes on with its life until the donor is this close, then waits for it. */
	static final int BRING_HOLD = 1500;
	/** Core 14.11: a sale gives up after this long (the seller flies to the town and goes to its warehouse first). */
	static final long SALE_MS = 15 * 60_000;
	/** The trade window opens within this distance (AiSocial.giveAdena: 150). */
	static final int TRADE_RANGE = 140;
	/** The donor stops this close to the asker and lets it come up (both do not run round each other). */
	private static final int DONOR_WAIT = 600;
	/** A monster on the partner this close to the bot is fought. */
	static final int HELP_RANGE = 1800;
	/** The partner moved this far from the point the bot walks to: a new point. */
	private static final int REGOAL_MOVE = 600;
	/** Together but still in combat stance: the trade waits this long at most (nothing attacks them any more). */
	private static final long CALM_WAIT_MS = 20_000;
	private static final int MAX_TRADE_FAILS = 3;
	private static final int MAX_BLOCKED = 3;

	/** Bot name (lower case) -> its meeting. */
	private static final Map<String, Meeting> ACTIVE = new ConcurrentHashMap<>();
	/** Asker name -> its last finished meeting (AiRescue reads how it went). */
	private static final Map<String, Meeting> LAST = new ConcurrentHashMap<>();

	private final AiBot _bot;
	private int[] _goal;
	private long _goalAt;
	private long _cheerAt;
	private volatile String _status = "";

	AiMeet(AiBot bot)
	{
		_bot = bot;
	}

	private static String key(AiBot bot)
	{
		return bot.getName().toLowerCase(Locale.ROOT);
	}

	private static void log(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "MEET", text);
		}
	}

	// ---------------------------------------------------------------- registry

	/** Starts a meeting (AiRescue: a donor agreed). Any older meeting of either bot ends. */
	static Meeting start(AiBot asker, AiBot donor, int amount, String purpose)
	{
		cancel(asker, "новая встреча");
		cancel(donor, "новая встреча");
		final Meeting m = new Meeting(asker, donor, amount, purpose);
		ACTIVE.put(key(asker), m);
		ACTIVE.put(key(donor), m);
		LAST.remove(key(asker));
		final Player a = asker.getPlayer();
		final Player d = donor.getPlayer();
		final int dist = (a == null) || (d == null) ? -1 : (int) a.calculateDistance2D(d);
		log(asker, "START with donor " + donor.getName() + ": " + amount + " adena (" + purpose + "), " + dist + " apart - both walk to each other");
		log(donor, "START with asker " + asker.getName() + ": gives " + amount + " adena (" + purpose + "), " + dist + " apart - walks towards it");
		donor.event("help", "обещал" + donor.getPersona().g("", "а") + " " + asker.getName() + " " + amount + " адены (" + purpose + ") - иду навстречу");
		return m;
	}

	/**
	 * Core 14.11: a sale agreed by two bots (AiMarket): the seller ({@code donor}) brings {@code goods} to the buyer ({@code asker}) in
	 * the town {@code town} and gets {@code price} adena through the trade window.
	 */
	static Meeting startSale(AiBot buyer, AiBot seller, Map<Integer, Integer> goods, int price, int town)
	{
		cancel(buyer, "новая встреча");
		cancel(seller, "новая встреча");
		final Meeting m = new Meeting(buyer, seller, price, "покупка: " + AiMarket.describe(goods), new java.util.LinkedHashMap<>(goods), town);
		ACTIVE.put(key(buyer), m);
		ACTIVE.put(key(seller), m);
		LAST.remove(key(buyer));
		final String where = town >= 0 ? AiKb.townName(town) : "город";
		log(buyer, "SALE START: buys " + AiMarket.describe(goods) + " from " + seller.getName() + " for " + price + " - waits in " + where);
		log(seller, "SALE START: sells " + AiMarket.describe(goods) + " to " + buyer.getName() + " for " + price + " - goes to " + where);
		seller.event("trade", "договорил" + seller.getPersona().g("ся", "ась") + " продать " + buyer.getName() + " " + AiMarket.describe(goods) + " за " + price + " - иду в " + where);
		buyer.event("trade", "договорил" + buyer.getPersona().g("ся", "ась") + " купить у " + seller.getName() + " " + AiMarket.describe(goods) + " за " + price + " - жду в " + where);
		return m;
	}

	/**
	 * Core 03.12 (user quiz 03.12): {@code donor} brings {@code goods} (already in its bag) to {@code asker} wherever it is, for
	 * {@code price} adena (0 - a gift / a return). Nothing else of either bot is cancelled - the caller checks that both are free.
	 */
	static Meeting startBring(AiBot asker, AiBot donor, Map<Integer, Integer> goods, int price, Bring bring, String purpose)
	{
		final Meeting m = new Meeting(asker, donor, price, purpose, new java.util.LinkedHashMap<>(goods), -1, bring);
		ACTIVE.put(key(asker), m);
		ACTIVE.put(key(donor), m);
		LAST.remove(key(asker));
		log(asker, "BRING START (" + bring + "): " + donor.getName() + " brings " + AiMarket.describe(goods) + (price > 0 ? " for " + price : "") + " - " + purpose);
		log(donor, "BRING START (" + bring + "): brings " + AiMarket.describe(goods) + " to " + asker.getName() + (price > 0 ? " for " + price : "") + " - " + purpose);
		donor.event(bring == Bring.RETURN ? "help" : "trade", purpose + ": несу " + asker.getName() + " " + AiMarket.describe(goods));
		asker.event(bring == Bring.RETURN ? "help" : "trade", donor.getName() + " несёт мне " + AiMarket.describe(goods) + " (" + purpose + ")");
		return m;
	}

	/** The running meeting of this bot, or {@code null}. */
	static Meeting of(AiBot bot)
	{
		return bot == null ? null : ACTIVE.get(key(bot));
	}

	/** The asker's last finished meeting, or {@code null}. */
	static Meeting lastOf(AiBot asker)
	{
		return LAST.get(key(asker));
	}

	/** Ends the bot's meeting, if any (the rescue moved on, the bot left the world). */
	static void cancel(AiBot bot, String why)
	{
		final Meeting m = of(bot);
		if (m != null)
		{
			end(m, false, why, m.asker == bot);
		}
	}

	private static void end(Meeting m, boolean success, String why, boolean askerFault)
	{
		synchronized (m)
		{
			if (m.over)
			{
				return;
			}
			m.over = true;
			m.success = success;
			m.why = why;
			m.askerFault = askerFault;
		}
		ACTIVE.remove(key(m.asker), m);
		ACTIVE.remove(key(m.donor), m);
		LAST.put(key(m.asker), m);
		for (AiBot b : new AiBot[]
		{
			m.asker,
			m.donor
		})
		{
			log(b, "END " + (success ? "OK" : "FAILED") + " (" + m.describe() + "): " + why);
			b.getMeet().after();
		}
		if (!success)
		{
			m.donor.event(m.sale() ? "trade" : "help", m.sale() ? "сделка с " + m.asker.getName() + " сорвалась: " + why : "не получилось передать " + m.asker.getName() + " адену: " + why);
		}
		if (m.bring == Bring.RETURN)
		{
			AiPkDrop.onReturnEnd(m.donor, m.asker, success); // Core 04.12: the finder's debt goes only when the things were handed over.
		}
	}

	/** This bot's meeting ended: forget the walk, let the hunt take the body back. */
	private void after()
	{
		_goal = null;
		_status = "";
		_bot.getMove().reset();
	}

	/** {@code true} while the bot is in a meeting (busy for deals, groups, duels). */
	boolean active()
	{
		return ACTIVE.containsKey(key(_bot));
	}

	/** For the chat persona, the panel and the rescue: what the bot does in its meeting, or {@code null}. */
	String activity()
	{
		final Meeting m = of(_bot);
		if (m == null)
		{
			return null;
		}
		final String s = _status;
		if (s.isEmpty() && m.sale())
		{
			return m.asker == _bot ? "жду " + m.donor.getName() + ": покупаю " + AiMarket.describe(m.goods) + " за " + m.amount : "несу " + m.asker.getName() + " " + AiMarket.describe(m.goods) + " (продаю за " + m.amount + ")";
		}
		return s.isEmpty() ? (m.asker == _bot ? "иду к " + m.donor.getName() + " за " + m.amount + " адены" : "иду навстречу " + m.asker.getName() + ", передам " + m.amount + " адены") : s;
	}

	/** Panel: every running meeting. */
	static java.util.List<String> panelLines()
	{
		final java.util.Set<Meeting> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
		final java.util.List<String> lines = new java.util.ArrayList<>();
		for (Meeting m : ACTIVE.values())
		{
			if (seen.add(m))
			{
				lines.add(m.describe());
			}
		}
		return lines;
	}

	// ---------------------------------------------------------------- the bot's turn

	/**
	 * The bot's tick (AiBot): walks, fights, helps, trades.
	 * @return {@code true} if the meeting drives the bot this tick
	 */
	boolean tick(Player me)
	{
		final Meeting m = of(_bot);
		if ((m == null) || (me == null))
		{
			return false;
		}
		final boolean asker = m.asker == _bot;
		final AiBot otherBot = m.other(_bot);
		final Player other = otherBot.getPlayer();
		final Player donor = m.donor.getPlayer();
		final long now = System.currentTimeMillis();
		// 1. Still on?
		if ((other == null) || !otherBot.isSpawned())
		{
			end(m, false, otherBot.getName() + " ушёл из игры", !asker);
			return false;
		}
		if (me.isDead() || other.isDead())
		{
			final boolean askerDied = asker ? me.isDead() : other.isDead();
			end(m, false, (askerDied ? m.asker : m.donor).getName() + " погиб по дороге", askerDied);
			return false;
		}
		if (!m.sale() && ((donor == null) || (donor.getAdena() < m.amount)))
		{
			end(m, false, "у " + m.donor.getName() + " больше нет " + m.amount + " адены", false);
			return false;
		}
		if (m.sale() && (m.asker.getPlayer() != null) && (m.asker.getPlayer().getAdena() < m.amount))
		{
			end(m, false, "у " + m.asker.getName() + " больше нет " + m.amount + " адены", true);
			return false;
		}
		final long limit = m.bring != null ? BRING_MS : m.sale() ? SALE_MS : MEET_MS;
		if ((now - m.created) > limit)
		{
			end(m, false, "не встретились за " + (limit / 60_000) + " мин", false);
			return false;
		}
		// 2. A player's order comes first: the meeting waits (its clock runs).
		final AiGoals goals = _bot.getGoals();
		if (goals.hasStep() || (goals.getMode() != AiGoals.Mode.HUNT))
		{
			_status = "встреча с " + other.getName() + " ждёт: сначала просьба игрока";
			return false;
		}
		// 2b. Core 03.12: a bringing meeting - the asker lives on (hunts, washes its karma) until the donor is near.
		if ((m.bring != null) && asker && (me.calculateDistance3D(other) > BRING_HOLD))
		{
			_status = other.getName() + " несёт мне " + AiMarket.describe(m.goods) + ", ещё " + (int) me.calculateDistance3D(other);
			return false;
		}
		// 3. Attacked: fight back first - no trade in a fight, and running on only collects more monsters.
		if (_bot.isUnderAttack())
		{
			_status = "по дороге к " + other.getName() + " отбиваюсь от мобов";
			_bot.fightBack();
			return true;
		}
		// 3b. Core 14.11: a sale - the seller first gets to the town and its warehouse; the buyer waits in town.
		if (m.sale() && !m.prepared)
		{
			if (asker)
			{
				hold(me);
				_status = "жду " + other.getName() + " в городе: несёт " + AiMarket.describe(m.goods);
				return true;
			}
			prepare(me, m);
			return true;
		}
		// 4. The partner is attacked near: help it.
		final Monster threat = _bot.attackerOf(other, HELP_RANGE);
		if (threat != null)
		{
			_status = "помогаю " + other.getName() + " отбиться от " + threat.getName();
			if (me.isInsideZone(ZoneId.PEACE))
			{
				walk(me, other, m, asker, now); // No fight from a town: out to it first.
				return true;
			}
			if (!_bot.getCombat().isFighting())
			{
				log(_bot, "HELP " + other.getName() + ": fights " + AiBot.describeObject(me, threat) + " that attacks it");
				if (((now - _cheerAt) > 60_000) && AiSocial.realPlayerNear(me, 1500))
				{
					_cheerAt = now;
					AiSocial.sayNear(me, pick("Держись, " + other.getName() + ", помогу!", other.getName() + ", я тут, щас снимем!", "Иду, " + other.getName() + "!"));
				}
				_bot.getCombat().engage(threat, "помогаю " + other.getName() + ": на " + (otherBot.getPersona().g("него", "неё")) + " напал " + threat.getName());
			}
			return true;
		}
		if (me.isAutoPlaying())
		{
			_bot.setHunting(false); // After a fight the autoplay would pick the next monster.
		}
		// 5. Walk to each other (a sale: the seller comes to the buyer, who waits where it is).
		final double dist = me.calculateDistance3D(other);
		if (dist > TRADE_RANGE)
		{
			m.togetherSince = 0;
			if (m.sale() && asker)
			{
				hold(me);
				_status = other.getName() + " идёт ко мне с товаром, ещё " + (int) dist;
				return true;
			}
			if (!asker && !m.sale() && (dist <= DONOR_WAIT))
			{
				_bot.getMove().reset();
				if (me.isMoving())
				{
					_bot.halt();
				}
				_status = other.getName() + " уже рядом - жду, передам " + m.amount + " адены";
				return true;
			}
			walk(me, other, m, asker, now);
			return true;
		}
		// 6. Together: the trade, once nothing attacks either of them and the combat stance is over.
		_bot.getMove().reset();
		if (me.isMoving())
		{
			_bot.halt();
		}
		if (m.togetherSince == 0)
		{
			m.togetherSince = now;
		}
		if (otherBot.isUnderAttack())
		{
			_status = "жду, пока " + other.getName() + " отобьётся";
			return true;
		}
		final boolean stance = me.isInCombat() || other.isInCombat();
		if (stance && ((now - m.togetherSince) < CALM_WAIT_MS))
		{
			_status = "мы рядом, ждём, пока остынем после боя - потом трейд";
			return true;
		}
		trade(m, now);
		return true;
	}

	private void walk(Player me, Player other, Meeting m, boolean asker, long now)
	{
		_bot.setHunting(false);
		_bot.stand();
		final int[] g = _goal;
		if ((g == null) || (Math.hypot(other.getX() - g[0], other.getY() - g[1]) > REGOAL_MOVE) || (((now - _goalAt) > 15_000) && (me.calculateDistance2D(other) < 2500)))
		{
			_goal = new int[]
			{
				other.getX(),
				other.getY(),
				other.getZ()
			};
			_goalAt = now;
		}
		final int[] goal = _goal;
		final String why = m.sale() ? "trade: несёт " + other.getName() + " " + AiMarket.describe(m.goods) : asker ? "help: идёт к " + other.getName() + " за деньгами (" + m.purpose + ")" : "help: идёт навстречу " + other.getName() + " (передать " + m.amount + " адены)";
		final AiMove.Result r = _bot.getMove().go(goal[0], goal[1], goal[2], asker || m.sale() ? TRADE_RANGE - 40 : DONOR_WAIT - 150, why);
		if (r == AiMove.Result.ARRIVED)
		{
			_goal = null; // Next tick: where the partner is now.
		}
		else if (r == AiMove.Result.BLOCKED)
		{
			_bot.getMove().reset();
			_goal = null;
			if (++m.blocked >= MAX_BLOCKED)
			{
				end(m, false, "нет дороги друг к другу", false);
				return;
			}
		}
		final int left = (int) me.calculateDistance2D(other);
		_status = m.sale() ? "несу " + other.getName() + " " + AiMarket.describe(m.goods) + ", ещё " + left : asker ? "иду к " + other.getName() + " за " + m.amount + " адены (" + m.purpose + "), ещё " + left : "иду навстречу " + other.getName() + ", передам " + m.amount + " адены, ещё " + left;
	}

	/** Core 14.11: the buyer of a sale stands still in town while the seller comes. */
	private void hold(Player me)
	{
		_bot.setHunting(false);
		_bot.getMove().reset();
		if (me.isMoving())
		{
			_bot.halt();
		}
	}

	/**
	 * Core 14.11: the seller's way to the sale - to the gatekeeper of the meeting town (walking, teleports, SoE: AiErrand GO_TO),
	 * then the goods it keeps in the warehouse out of the warehouse of that town (AiErrand WITHDRAW, item by item).
	 */
	private void prepare(Player me, Meeting m)
	{
		if (m.bring != null)
		{
			// Core 03.12: a bringing meeting carries what is in the bag - no warehouse, no town; what was used up meanwhile is not brought.
			m.goods.replaceAll((id, n) -> (int) Math.min(n, me.getInventory().getInventoryItemCount(id, -1, false)));
			m.goods.values().removeIf(n -> n <= 0);
			if (m.goods.isEmpty())
			{
				end(m, false, "у " + m.donor.getName() + " не осталось того, что нёс", false);
				return;
			}
			m.prepared = true;
			log(_bot, "BRING: " + AiMarket.describe(m.goods) + " in the bag - goes to " + m.asker.getName());
			return;
		}
		if (m.errands.isEmpty() && (m.errand == 0))
		{
			if (m.town >= 0)
			{
				final AiData.Town t = AiData.getTowns().get(m.town);
				final AiKb.Npc gk = AiKb.getNpc(t.gk());
				if (Math.hypot(me.getX() - t.x(), me.getY() - t.y()) > 3000)
				{
					m.errands.add(new AiErrand(_bot, AiErrand.Kind.GO_TO, 0, 0, gk == null ? AiKb.townName(m.town) : gk.name()));
				}
			}
			for (Map.Entry<Integer, Integer> e : m.goods.entrySet())
			{
				final int lack = e.getValue() - me.getInventory().getInventoryItemCount(e.getKey(), -1, false);
				if (lack > 0)
				{
					m.errands.add(new AiErrand(_bot, AiErrand.Kind.WITHDRAW, e.getKey(), lack, ""));
				}
			}
			log(_bot, "SALE: " + m.errands.size() + " errand(s) before the hand-over: " + m.errands.stream().map(AiErrand::describeStart).toList());
			_bot.setHunting(false);
			_bot.stand();
		}
		while (m.errand < m.errands.size())
		{
			final AiErrand e = m.errands.get(m.errand);
			final AiErrand.Status st = e.tick();
			if (st == AiErrand.Status.RUNNING)
			{
				_status = "несу " + m.asker.getName() + " " + AiMarket.describe(m.goods) + ": " + e.describeStart();
				return;
			}
			if (st == AiErrand.Status.FAILED)
			{
				end(m, false, m.donor.getName() + ": " + e.result(), false);
				return;
			}
			m.errand++;
		}
		for (Map.Entry<Integer, Integer> e : m.goods.entrySet())
		{
			if (me.getInventory().getInventoryItemCount(e.getKey(), -1, false) < e.getValue())
			{
				end(m, false, "у " + m.donor.getName() + " не оказалось " + AiMarket.describe(Map.of(e.getKey(), e.getValue())), false);
				return;
			}
		}
		m.prepared = true;
		log(_bot, "SALE: goods in the bag - goes to " + m.asker.getName());
	}

	private void trade(Meeting m, long now)
	{
		final Player donor = m.donor.getPlayer();
		final Player asker = m.asker.getPlayer();
		if ((donor == null) || (asker == null))
		{
			return;
		}
		if (m.sale())
		{
			final boolean sold;
			synchronized (m)
			{
				if (m.over)
				{
					return;
				}
				sold = AiSocial.tradeGoods(donor, asker, m.goods, m.amount);
			}
			if (!sold)
			{
				log(_bot, "sale " + m.donor.getName() + " -> " + m.asker.getName() + " did not go through (" + (m.tradeFails + 1) + "/" + MAX_TRADE_FAILS + ")");
				if (++m.tradeFails >= MAX_TRADE_FAILS)
				{
					end(m, false, "трейд не прошёл", false);
				}
				return;
			}
			final String list = AiMarket.describe(m.goods);
			if (m.bring != null)
			{
				afterBring(m, list, now);
				return;
			}
			AiSocial.sayNear(donor, pick("Держи, " + list + ".", "Вот, всё как договаривались.", "Забирай. Будет ещё - пиши."));
			AiSocial.sayNear(asker, pick("Спасибо, " + m.donor.getName() + "!", "Отлично, то что надо.", "Спасибо, деньги перевёл" + m.asker.getPersona().g("", "а") + "."));
			m.asker.getPersona().remember("купил" + m.asker.getPersona().g("", "а") + " у " + m.donor.getName() + " " + list + " за " + m.amount + " адены - принёс" + m.donor.getPersona().g("", "ла") + " сам" + m.donor.getPersona().g("", "а"), m.donor.getName());
			m.donor.getPersona().remember("продал" + m.donor.getPersona().g("", "а") + " " + m.asker.getName() + " " + list + " за " + m.amount + " адены", m.asker.getName());
			m.asker.event("trade", "купил" + m.asker.getPersona().g("", "а") + " у " + m.donor.getName() + " " + list + " за " + m.amount);
			m.donor.event("trade", "продал" + m.donor.getPersona().g("", "а") + " " + m.asker.getName() + " " + list + " за " + m.amount);
			LOGGER_INFO(m.asker.getName() + " bought " + list + " from " + m.donor.getName() + " for " + m.amount + " adena.");
			end(m, true, "продал " + list + " за " + m.amount + " за " + ((now - m.created) / 1000) + " с", false);
			return;
		}
		final int got;
		synchronized (m)
		{
			if (m.over)
			{
				return;
			}
			got = AiSocial.giveAdena(donor, asker, m.amount);
		}
		if (got <= 0)
		{
			log(_bot, "trade " + m.donor.getName() + " -> " + m.asker.getName() + " did not go through (" + (m.tradeFails + 1) + "/" + MAX_TRADE_FAILS + ")");
			if (++m.tradeFails >= MAX_TRADE_FAILS)
			{
				end(m, false, "трейд не прошёл", false);
			}
			return;
		}
		if (AiSupplyShare.handed(m.donor, m.asker, got, m.purpose))
		{
			end(m, true, "передал " + got + " адены за " + ((now - m.created) / 1000) + " с", false); // User 25.12: a loan for consumables or its repayment.
			return;
		}
		AiSocial.sayNear(donor, pick("Держи " + got + ", удачи с квестом.", "Вот, " + got + ". Не трать на ерунду.", "Лови " + got + ", потом сочтёмся."));
		AiSocial.sayNear(asker, pick("Спасибо, " + m.donor.getName() + "! Должок за мной.", "Выручил" + m.donor.getPersona().g("", "а") + ", " + m.donor.getName() + ", спасибо!", "Спасибо! Верну, как разбогатею."));
		m.asker.getPersona().remember(m.donor.getName() + " выручил" + m.donor.getPersona().g("", "а") + " меня деньгами (" + m.purpose + ", " + got + " адены) - вышел" + m.donor.getPersona().g("", "ла") + " навстречу", m.donor.getName());
		m.donor.getPersona().remember("вышл" + m.donor.getPersona().g("", "а") + " навстречу " + m.asker.getName() + " и подкинул" + m.donor.getPersona().g("", "а") + " " + got + " адены (" + m.purpose + ")", m.asker.getName());
		m.asker.event("help", "получил" + m.asker.getPersona().g("", "а") + " " + got + " адены от " + m.donor.getName() + " (" + m.purpose + ")");
		m.donor.event("help", "передал" + m.donor.getPersona().g("", "а") + " " + got + " адены " + m.asker.getName() + " (" + m.purpose + ")");
		end(m, true, "передал " + got + " адены за " + ((now - m.created) / 1000) + " с", false);
	}

	/** Core 03.12: words, memories and the end of a bringing meeting that went through. */
	private static void afterBring(Meeting m, String list, long now)
	{
		final Player donor = m.donor.getPlayer();
		final Player asker = m.asker.getPlayer();
		final AiPersona d = m.donor.getPersona();
		final AiPersona a = m.asker.getPersona();
		if (m.bring == Bring.RETURN)
		{
			AiSocial.sayNear(donor, pick("Держи, " + m.asker.getName() + ", это твоё - подобрал" + d.g("", "а") + " после того боя.", "Вот, " + list + ". Не разбрасывайся так больше.", "Твоё, забирай. Своих не бросаем."));
			AiSocial.sayNear(asker, pick("Спасибо, " + m.donor.getName() + "! Думал" + a.g("", "а") + ", с концами.", "Ох, выручил" + d.g("", "а") + "! Должок за мной.", "Вот это по-нашему. Спасибо!"));
			a.remember(m.donor.getName() + " подобрал" + d.g("", "а") + " и вернул" + d.g("", "а") + " мне то, что выпало при смерти: " + list, m.donor.getName());
			a.adjust(m.donor.getName(), 15, 10, null);
			d.remember("вернул" + d.g("", "а") + " " + m.asker.getName() + " выпавшее при смерти: " + list, m.asker.getName());
			m.asker.event("help", m.donor.getName() + " вернул" + d.g("", "а") + " мне выпавшее: " + list);
			m.donor.event("help", "вернул" + d.g("", "а") + " " + m.asker.getName() + " выпавшее: " + list);
			LOGGER_INFO(m.donor.getName() + " returned " + list + " to " + m.asker.getName() + " (dropped at a death).");
			end(m, true, "вернул " + list + " за " + ((now - m.created) / 1000) + " с", false);
			return;
		}
		AiSocial.sayNear(donor, pick("Держи, " + list + ". Отмывайся давай.", "Вот банки, " + m.asker.getName() + ". Не помри.", "Принес" + d.g("", "ла") + ", как просил" + a.g("", "а") + "."));
		AiSocial.sayNear(asker, pick("Спасибо, " + m.donor.getName() + "! В город мне сейчас никак.", "Выручил" + d.g("", "а") + ", спасибо!", "Вовремя, спасибо."));
		a.remember(m.donor.getName() + " принес" + d.g("", "ла") + " мне " + list + (m.amount > 0 ? " за " + m.amount + " адены" : "") + ", пока я был" + a.g("", "а") + " с красным именем", m.donor.getName());
		d.remember("принес" + d.g("", "ла") + " " + m.asker.getName() + " " + list + " - " + a.g("ему", "ей") + " с красным именем в город нельзя", m.asker.getName());
		m.asker.event("trade", m.donor.getName() + " принес" + d.g("", "ла") + " " + list + (m.amount > 0 ? " за " + m.amount : ""));
		m.donor.event("trade", "принес" + d.g("", "ла") + " " + m.asker.getName() + " " + list + (m.amount > 0 ? " за " + m.amount : ""));
		LOGGER_INFO(m.donor.getName() + " brought " + list + " to the red name " + m.asker.getName() + " for " + m.amount + " adena.");
		end(m, true, "принёс " + list + " за " + ((now - m.created) / 1000) + " с", false);
	}

	private static String pick(String... options)
	{
		return options[Rnd.get(options.length)];
	}

	private static void LOGGER_INFO(String text)
	{
		java.util.logging.Logger.getLogger(AiMeet.class.getName()).info("AiBot: " + text);
	}
}
