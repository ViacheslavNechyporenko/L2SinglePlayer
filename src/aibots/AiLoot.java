/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0129 (user quiz 25.12): the fast hunt - from a dead monster to its drop and to the next monster without waiting for a tick. Body: core
 * calls allowed (World, Item, the AI's move and pick-up orders, GeoEngine, ThreadPool). The rules - AiLootRules; the choice of monsters - AiHunt.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.groups.PartyDistributionType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * ADR-0129 (user 25.12: "killed, stood 1 s, ran to the drop, stood 1 s, picked it up, stood 1 s"): the core's autoplay does one thing every
 * 700 ms and the bot's own tick comes every 3 s, so a bot stood between any two actions. Here every action starts the next one: a kill
 * ({@link #killed}) sets one timer, a run sets one for the moment it ends (way / speed), a click is the core's own pick-up order. No check runs
 * more often than before: a bot without a corpse to collect has no timer at all.<br>
 * While the fast hunt is on the autoplay picks nothing up ({@link #on}): what is taken and by whom is decided here. No lock is held while the
 * core or another object of the bot is called: a step that finds another one running comes again a moment later.
 */
final class AiLoot
{
	/** Game units: how far from the bot the drop is looked for, and how far from a corpse an item still is its drop. */
	private static final int SEE = 1300;
	private static final int OF_CORPSE = 300;
	/** Game units: an item this near the bot is taken along, whoever's corpse it is of. */
	private static final int NEAR_ME = 500;
	/** A corpse is forgotten after this, ms; the collecting never holds the bot longer than {@link #HOLD_MS}. */
	private static final long CORPSE_MS = 45_000;
	private static final long HOLD_MS = 15_000;
	/** With a corpse left and a fight going on the bot looks again after this, ms (the safety net - a kill looks at once). */
	private static final long LATER_MS = 2500;
	/** Game units: a stranger this near takes the drop first - a mage does not leave it lying. */
	private static final int STRANGER = 900;
	/** Game units: members of the party farther than this do not mind the corpse. */
	private static final int PARTY_SEES = 2000;
	/** Game units: a collector of the party goes no farther from its leader than this, and not where a free aggressive monster is this near. */
	private static final int FROM_LEADER = 900;
	private static final int DANGER = 350;
	/** Game units: a sitting support gets up for a mana herb this near. */
	private static final int STAND_FOR_HERB = 300;
	private static final int TRIES = 3;
	/** The drop appears this soon after the death, ms. */
	private static final long DROPS_MS = 250;

	private final AiBot _bot;
	private final List<long[]> _corpses = new CopyOnWriteArrayList<>(); // {x, y, z, time, walked to (0 / 1)}
	private final AtomicInteger _turn = new AtomicInteger();
	private final AtomicBoolean _busy = new AtomicBoolean();
	/** The bot is busy with the drop until then (0 - no): the autoplay gets no new target, the hunt tick and the walks wait. */
	private volatile long _until;
	/** The item it runs to / clicks; only the step running now touches the fields below. */
	private volatile Item _item;
	private volatile boolean _clicked;
	private final Map<Integer, Integer> _tries = new HashMap<>();
	private int _taken;
	private long _since;

	AiLoot(AiBot bot)
	{
		_bot = bot;
	}

	/** life.ini FastHunt; {@code false} - the pick-up and the next target by the core's autoplay and the 3 s tick, as before ADR-0129. */
	static boolean on()
	{
		return AiLife.fastHunt();
	}

	/**
	 * Is the drop this class's business now: hunting its zone or assisting, no trip, no order of a player, no raid / siege / festival. Elsewhere the
	 * autoplay picks up as before (AiHunt.startHunting, AiHunt.loot).
	 */
	boolean minds(Player p)
	{
		if (!on() || (p == null))
		{
			return false;
		}
		final AiGoals goals = _bot.getGoals();
		final AiGoals.Mode mode = goals.getMode();
		return (((mode == AiGoals.Mode.HUNT) && !goals.isOnTrip() && !goals.hasStep()) || (mode == AiGoals.Mode.ASSIST)) && !p.isCursedWeaponEquipped() && !AiRaid.busy(_bot) && !AiSiege.busy(_bot) && !AiFestival.busy(_bot);
	}

	/** The bot collects right now. */
	boolean leads()
	{
		return System.currentTimeMillis() < _until;
	}

	// ---------------------------------------------------------------- the event

	/** A monster died of a player's hand (AiBotManager): its killer or the whole party minds the drop. */
	static void killed(Attackable mob, Player killer)
	{
		if (!on() || (killer == null) || !mob.isMonster() || mob.isRaid() || mob.isRaidMinion())
		{
			return;
		}
		final Party party = killer.getParty();
		for (Player p : party == null ? List.of(killer) : new ArrayList<>(party.getMembers()))
		{
			final AiBot bot = AiBotManager.getInstance().getBot(p.getName());
			if ((bot != null) && (bot.getPlayer() == p) && (p.calculateDistance2D(mob) <= PARTY_SEES))
			{
				bot.getHunt().looting().add(mob, p);
			}
		}
	}

	private void add(Attackable mob, Player p)
	{
		if (!fit(p) || AiBag.lowRoom(p) || !p.isInventoryUnder90(false))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		_corpses.removeIf(c -> (now - c[3]) > CORPSE_MS);
		_corpses.add(new long[]
		{
			mob.getX(),
			mob.getY(),
			mob.getZ(),
			now,
			0
		});
		p.getAutoPlaySettings().setPickup(false); // The autoplay would run straight at the nearest item in its next check.
		if (!leads())
		{
			_until = now + 1000; // The step below decides; the autoplay takes no monster before it.
			_since = now;
			_taken = 0;
		}
		arm(reaction());
	}

	private static long reaction()
	{
		return AiLootRules.reactionMs(Rnd.nextDouble(), Rnd.nextDouble());
	}

	/** One timer a bot: a new one makes the old one void. */
	private void arm(long ms)
	{
		final int turn = _turn.incrementAndGet();
		ThreadPool.schedule(() -> step(turn), Math.max(50, ms));
	}

	private void step(int turn)
	{
		if (turn != _turn.get())
		{
			return;
		}
		if (!_busy.compareAndSet(false, true))
		{
			arm(100);
			return;
		}
		long next = 0;
		try
		{
			next = act();
		}
		catch (Exception e)
		{
			stop();
			dbg("LOOT exception " + e);
		}
		finally
		{
			_busy.set(false);
		}
		if ((next > 0) && (turn == _turn.get()))
		{
			arm(next);
		}
	}

	private void stop()
	{
		_until = 0;
		_item = null;
		_clicked = false;
	}

	/** Neither a player's fight, a flight, a deal nor a sale: the bot may mind the drop. */
	private boolean fit(Player p)
	{
		return minds(p) && !p.isDead() && p.isSpawned() && !p.isTeleporting() && !_bot.isEscaping() && !_bot.inFlight() && !_bot.getHunt().isFleeing() && !_bot.getCombat().isFleeing() && !_bot.getCombat().isFighting() && !_bot.getBuffs().isDealing() && !AiSocial.isSelling(p);
	}

	// ---------------------------------------------------------------- one step

	/** @return ms until the next step, 0 - nothing more to do until the next kill */
	private long act()
	{
		final Player p = _bot.getPlayer();
		if ((p == null) || !fit(p))
		{
			_corpses.clear();
			stop();
			return 0;
		}
		final long now = System.currentTimeMillis();
		_corpses.removeIf(c -> (now - c[3]) > CORPSE_MS);
		if (_bot.getHunt().sweeping())
		{
			_until = 0;
			return 400; // The sweep first (AiReflex); it holds the autoplay itself.
		}
		if (p.isCastingNow())
		{
			return 250; // The end of the last spell, a heal.
		}
		final Party party = p.getParty();
		final boolean support = (party != null) && support(p);
		// Alone and for the collector of a party: the corpses wait, a look later in case the kill comes from another hand. A fighter of a party: the next kill.
		final long later = _corpses.isEmpty() || ((party != null) && !support) ? 0 : LATER_MS;
		if (_bot.isUnderAttack() || (!support && !_bot.getHunt().pressing(p).isEmpty()))
		{
			stop();
			_bot.getHunt().takeNext(p); // The monsters on it first: the socket gives one of them.
			return later;
		}
		if (!support && (p.getTarget() instanceof Monster m) && !m.isAlikeDead())
		{
			stop();
			return later; // Has a monster already.
		}
		if ((_since > 0) && ((now - _since) > HOLD_MS) && leads())
		{
			return finish(p, "too long");
		}
		if (_item != null)
		{
			final long wait = goOn(p, _item);
			if (wait > 0)
			{
				return wait;
			}
		}
		if ((party == null) && !_corpses.isEmpty())
		{
			final int range = castRange(p);
			final boolean mage = range > 0;
			final Monster near = mage ? _bot.getHunt().nearestFree(p, (int) (range * AiLootRules.REACH)) : null;
			if ((near != null) && AiLootRules.killFirst(true, _corpses.size(), p.calculateDistance2D(near), range, stranger(p), tired(p)))
			{
				stop();
				if (_bot.getHunt().give(p, near))
				{
					dbg("LOOT later: " + _corpses.size() + " corpse(s) wait, first " + near.getName() + " at " + (int) p.calculateDistance2D(near));
					return LATER_MS;
				}
				_until = now + 1000;
			}
		}
		askShare(p);
		if ((party != null) && support && !partyWell(p, party))
		{
			stop();
			return _corpses.isEmpty() ? 0 : 1000; // Heals first (AiCombat.support).
		}
		return next(p, party, support, now);
	}

	/** The item it runs to: the click on the way, the wait for the pick-up. @return 0 - done with it, the next one */
	private long goOn(Player p, Item item)
	{
		if (!item.isSpawned())
		{
			if (_clicked)
			{
				_taken++;
			}
			_item = null;
			_clicked = false;
			return 0;
		}
		final int tries = _tries.merge(item.getObjectId(), 1, Integer::sum);
		if ((tries > TRIES) || !AiPkDrop.free(item, p))
		{
			_item = null;
			_clicked = false;
			return 0;
		}
		return click(p, item);
	}

	/** The click on the item: the core runs there and picks it up on arrival (PlayerAI.thinkPickUp). */
	private long click(Player p, Item item)
	{
		_clicked = true;
		p.getAI().setIntentionPickUp(item);
		return AiLootRules.runMs(p.calculateDistance2D(item) - 20, p.getMoveSpeed()) + reaction();
	}

	/** The next item of its own, else a corpse out of sight, else the end. */
	private long next(Player p, Party party, boolean support, long now)
	{
		if (_corpses.isEmpty())
		{
			return finish(p, "");
		}
		final List<Item> items = new ArrayList<>(World.getVisibleObjectsInRange(p, Item.class, SEE, i -> i.isSpawned() && (_tries.getOrDefault(i.getObjectId(), 0) < TRIES) && ofMine(p, i) && (AiPkDrop.of(i) == null) && AiPkDrop.free(i, p) && AiCursed.mayLoot(p, i) && takes(p, i)));
		items.sort(java.util.Comparator.comparingDouble(p::calculateDistance2D));
		if ((items.size() > 1) && (Rnd.get(6) == 0) && (p.calculateDistance2D(items.get(1)) < (p.calculateDistance2D(items.get(0)) * 1.5)))
		{
			items.add(0, items.remove(1)); // Not always the handiest one.
		}
		final GeoEngine geo = GeoEngine.getInstance();
		int looked = 0;
		for (Item item : items)
		{
			if (support && !safe(p, party, item))
			{
				continue;
			}
			if (++looked > 5)
			{
				break;
			}
			if (!geo.canMoveToTarget(p.getX(), p.getY(), p.getZ(), item.getX(), item.getY(), item.getZ(), p.getInstanceId()))
			{
				continue;
			}
			if (p.isSitting())
			{
				if (!support || (AiLootRules.herb(item.getId()) == AiLootRules.Herb.NONE) || (p.calculateDistance2D(item) > STAND_FOR_HERB))
				{
					continue;
				}
				_bot.stand();
				_until = now + 4000;
				return 2700; // Getting up.
			}
			return run(p, item, now);
		}
		if (p.isSitting())
		{
			stop();
			return support ? LATER_MS : 0;
		}
		// Alone and too far to see the drop, or no straight way: one walk up to the corpse, the core finds the way.
		if (party == null)
		{
			for (long[] c : _corpses)
			{
				final double d = p.calculateDistance2D((int) c[0], (int) c[1], (int) c[2]);
				if ((c[4] == 0) && (d > OF_CORPSE))
				{
					c[4] = 1;
					hold(now);
					p.getAI().setIntentionMoveTo(new Location((int) c[0], (int) c[1], (int) c[2]));
					return AiLootRules.runMs(d - (OF_CORPSE / 2.0), p.getMoveSpeed()) + 50;
				}
			}
		}
		else if (!items.isEmpty() || (support && herbsLeft(p)))
		{
			stop();
			_bot.getHunt().takeNext(p);
			return LATER_MS; // Not safe now, or a mana herb it will need later.
		}
		if (items.isEmpty() && _corpses.stream().anyMatch(c -> (now - c[3]) < DROPS_MS))
		{
			return 100; // The core has not thrown it down yet.
		}
		return finish(p, "");
	}

	private void hold(long now)
	{
		if (_until <= now)
		{
			_since = now;
			_taken = 0;
		}
		_until = _since + HOLD_MS;
	}

	/** Runs beside the item and turns to it on the way; a near one is clicked at once. */
	private long run(Player p, Item item, long now)
	{
		hold(now);
		_item = item;
		_clicked = false;
		final boolean miss = Rnd.get(AiLootRules.MISS_ONE_IN) == 0;
		final double r = Rnd.nextDouble();
		final int[] aim = AiLootRules.aim(p.getX(), p.getY(), item.getX(), item.getY(), AiLootRules.sweep(_bot.getName()), r, Rnd.nextBoolean(), miss);
		if ((aim == null) || !GeoEngine.getInstance().canMoveToTarget(p.getX(), p.getY(), p.getZ(), aim[0], aim[1], item.getZ(), p.getInstanceId()))
		{
			_tries.merge(item.getObjectId(), 1, Integer::sum);
			return click(p, item);
		}
		p.getAI().setIntentionMoveTo(new Location(aim[0], aim[1], item.getZ()));
		final double way = Math.hypot(aim[0] - p.getX(), aim[1] - p.getY());
		return AiLootRules.runMs(way - AiLootRules.turnAt(way, r, miss), p.getMoveSpeed());
	}

	/** The drop is collected (or given up): the next monster at once. */
	private long finish(Player p, String why)
	{
		if (_taken > 0)
		{
			dbg("LOOT done: " + _taken + " item(s) in " + (System.currentTimeMillis() - _since) + " ms" + (why.isEmpty() ? "" : " (" + why + ")"));
		}
		_corpses.clear();
		_tries.clear();
		_taken = 0;
		_since = 0;
		stop();
		_bot.getHunt().takeNext(p);
		return 0;
	}

	// ---------------------------------------------------------------- questions

	/** Drop of one of its corpses, or near the bot. */
	private boolean ofMine(Player p, Item i)
	{
		if (p.calculateDistance2D(i) <= NEAR_ME)
		{
			return true;
		}
		for (long[] c : _corpses)
		{
			if (Math.hypot(c[0] - i.getX(), c[1] - i.getY()) <= OF_CORPSE)
			{
				return true;
			}
		}
		return false;
	}

	/** The range of its attack spells (the longest one), 0 - it does not hunt with spells. */
	private static int castRange(Player p)
	{
		if (!AiGroup.isMystic(p))
		{
			return 0;
		}
		int range = 0;
		for (Integer id : p.getAutoUseSettings().getAutoSkills())
		{
			final Skill skill = p.getKnownSkill(id);
			if (skill != null)
			{
				range = Math.max(range, skill.getCastRange());
			}
		}
		return range;
	}

	private static boolean tired(Player p)
	{
		return AiMana.lowOnMana(p) || (p.getCurrentHp() < (p.getMaxHp() * 0.5));
	}

	private static boolean stranger(Player p)
	{
		return World.getFirstVisibleObjectInRange(p, Player.class, STRANGER, o -> (o != p) && !o.isDead() && !AiCombat.own(p, o)) != null;
	}

	/** User 25.12: "a healer or a recharger" - who collects for the party and drinks the mana herbs. */
	static boolean support(Player p)
	{
		return AiGroup.isSupport(p) || (p.getKnownSkill(AiMana.RECHARGE) != null);
	}

	/** ADR-0129: may this bot take the item - alone everything, in a party by {@link AiLootRules#mine}. */
	static boolean takes(Player me, Item item)
	{
		final Party party = me.getParty();
		if (party == null)
		{
			return true;
		}
		final AiLootRules.Herb herb = AiLootRules.herb(item.getId());
		final List<AiLootRules.Mate> mates = new ArrayList<>();
		for (Player m : new ArrayList<>(party.getMembers()))
		{
			final double d = m.calculateDistance2D(item);
			if (!m.isDead() && (d <= PARTY_SEES))
			{
				mates.add(new AiLootRules.Mate(m.getObjectId(), support(m), AiGroup.isMystic(m), AiBotManager.getInstance().isBot(m), (m == me) || free(m), m.getCurrentHp() / Math.max(1, m.getMaxHp()), m.getCurrentMp() / Math.max(1, m.getMaxMp()), d));
			}
		}
		return AiLootRules.mine(herb, me.getObjectId(), mates, party.getDistributionType() != PartyDistributionType.FINDERS_KEEPERS);
	}

	private static boolean free(Player m)
	{
		return !m.isSitting() && !m.isAttackingNow() && (support(m) || !(m.getTarget() instanceof Monster t) || t.isAlikeDead());
	}

	private static boolean partyWell(Player me, Party party)
	{
		for (Player m : new ArrayList<>(party.getMembers()))
		{
			if ((m.calculateDistance2D(me) <= PARTY_SEES) && (m.isDead() || (m.getCurrentHp() < (m.getMaxHp() * AiLootRules.MATE_LOW_HP))))
			{
				return false;
			}
		}
		return true;
	}

	/** Not far from the leader and no free aggressive monster beside the item. */
	private static boolean safe(Player me, Party party, Item item)
	{
		final Player leader = party.getLeader();
		if ((leader != null) && (leader != me) && (leader.calculateDistance2D(item) > FROM_LEADER))
		{
			return false;
		}
		return World.getFirstVisibleObjectInRange(item, Monster.class, DANGER, m -> !m.isAlikeDead() && m.isAggressive() && (AiBot.victimOf(m) == null)) == null;
	}

	/** A mana herb lies there that no support needs yet. */
	private boolean herbsLeft(Player p)
	{
		return World.getFirstVisibleObjectInRange(p, Item.class, AiLootRules.HERB_RANGE, i -> i.isSpawned() && ofMine(p, i) && ((AiLootRules.herb(i.getId()) == AiLootRules.Herb.MP) || (AiLootRules.herb(i.getId()) == AiLootRules.Herb.BOTH)) && AiPkDrop.free(i, p)) != null;
	}

	// ---------------------------------------------------------------- the walk to a chosen monster

	private final AtomicInteger _walk = new AtomicInteger();

	/** AiHunt.engage has just ordered the walk to a far monster: the path is there in a few ms, not at the next tick; then the first sight of it. */
	void approach(Monster m)
	{
		if (on())
		{
			final int walk = _walk.incrementAndGet();
			ThreadPool.schedule(() -> approachStep(walk, m, 0), 150);
		}
	}

	private void approachStep(int walk, Monster m, int n)
	{
		try
		{
			final Player p = _bot.getPlayer();
			if ((walk != _walk.get()) || (n > 25) || (p == null) || !fit(p) || leads() || (p.getTarget() != null) || m.isAlikeDead() || !p.isAutoPlaying() || !_bot.getHunt().walksTo(m))
			{
				return;
			}
			final double d = p.calculateDistance2D(m);
			final int range = castRange(p);
			final double from = range > 0 ? range : 700;
			if ((d <= from) && GeoEngine.getInstance().canSeeTarget(p, m) && _bot.getHunt().give(p, m))
			{
				return;
			}
			_bot.getMove().pump(p);
			ThreadPool.schedule(() -> approachStep(walk, m, n + 1), Math.min(1500, Math.max(300, AiLootRules.runMs(d - from, p.getMoveSpeed()))));
		}
		catch (Exception e)
		{
			dbg("LOOT approach exception " + e);
		}
	}

	// ---------------------------------------------------------------- the share of the party's drop

	/** User 25.12: the support asks a living leader once for "random" when his party keeps what everybody finds: leader -> when asked. */
	private static final Map<String, Long> ASKED = new ConcurrentHashMap<>();
	private static final long ANSWER_MS = 3 * 60_000L;
	private static final long ASK_AGAIN_MS = 6 * 60 * 60_000L;
	private static final Set<String> YES = Set.of("да", "ок", "окей", "ага", "угу", "давай", "хорошо", "ладно", "конечно", "можно", "ставь", "согласен", "согласна", "рандом", "yes", "ok", "okay", "sure", "yep", "random", "da", "davai", "davay");
	private static final Set<String> NO = Set.of("нет", "не", "неа", "no", "nope", "net", "ne");

	/** With a corpse of the party before it: the question. */
	void askShare(Player p)
	{
		final Party party = p.getParty();
		final Player leader = party == null ? null : party.getLeader();
		if (!on() || (leader == null) || (party.getDistributionType() != PartyDistributionType.FINDERS_KEEPERS) || AiBotManager.getInstance().isBot(leader) || !support(p) || (p.calculateDistance2D(leader) > PARTY_SEES) || !fit(p))
		{
			return;
		}
		final String key = leader.getName().toLowerCase(Locale.ROOT);
		final long now = System.currentTimeMillis();
		final Long asked = ASKED.get(key);
		if (((asked != null) && ((now - asked) < ASK_AGAIN_MS)) || !(asked == null ? ASKED.putIfAbsent(key, now) == null : ASKED.replace(key, asked, now)))
		{
			return;
		}
		AiSocial.say(p, ChatType.PARTY, leader.getName() + ", поставим добычу «рандом»? Я буду собирать за всех, а вы бейте.");
		dbg("LOOT asks " + leader.getName() + " for random");
	}

	/** Pure: {@code 1} - agrees, {@code -1} - refuses, {@code 0} - not an answer (a longer line, another talk). */
	static int answer(String text)
	{
		final String[] words = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L} ]", " ").trim().split("\\s+");
		if ((words.length == 0) || (words.length > 4))
		{
			return 0;
		}
		return NO.contains(words[0]) ? -1 : YES.contains(words[0]) ? 1 : 0;
	}

	/** The living leader's line in the party chat after the question. @return {@code true} - it was the answer */
	static boolean onWord(Player sender, ChatType type, String text)
	{
		final Party party = sender.getParty();
		if ((type != ChatType.PARTY) || (party == null) || (party.getLeader() != sender))
		{
			return false;
		}
		final Long asked = ASKED.get(sender.getName().toLowerCase(Locale.ROOT));
		if ((asked == null) || ((System.currentTimeMillis() - asked) > ANSWER_MS) || (party.getDistributionType() != PartyDistributionType.FINDERS_KEEPERS))
		{
			return false;
		}
		final int answer = answer(text);
		if (answer == 0)
		{
			return false;
		}
		Player speaker = null;
		for (Player m : new ArrayList<>(party.getMembers()))
		{
			if (AiBotManager.getInstance().isBot(m) && support(m))
			{
				speaker = m;
				break;
			}
		}
		if (speaker == null)
		{
			return false;
		}
		if ((answer > 0) && AiSocial.setLoot(party, PartyDistributionType.RANDOM))
		{
			AiSocial.say(speaker, ChatType.PARTY, "Добро, теперь добыча по жребию. Собираю.");
		}
		else
		{
			AiSocial.say(speaker, ChatType.PARTY, "Как скажешь, пусть каждый берёт своё.");
		}
		ASKED.put(sender.getName().toLowerCase(Locale.ROOT), System.currentTimeMillis() - ANSWER_MS - 1); // Answered: not asked again for a while.
		return true;
	}

	private void dbg(String message)
	{
		if (AiDebugLog.on(_bot.getName()))
		{
			AiDebugLog.log(_bot.getName(), "HUNT", message);
		}
	}
}
