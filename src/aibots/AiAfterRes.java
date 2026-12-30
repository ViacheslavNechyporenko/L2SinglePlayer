/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * User 25.12 (the run of 25.12): what a bot does right after a resurrection.
 * Logic only: no core calls (getters of Player); the actions go through AiBot / AiHunt / AiMove / AiGoals / AiErrand.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * User 25.12 (3 062 deaths of the bots in 2 hours): resurrected on the spot a bot got up with a tenth of its HP, no mana, no buffs, and walked
 * on. Now ({@link #decide}) it steps away from the aggressive monsters near, sits until {@value #REST_UNTIL} of HP (a caster - of MP too), and
 * only then goes on; without consumables, or without its buffs and nobody near to sell them, it goes to town by the usual ways of the module
 * ({@link AiTrip}, {@link AiErrand}). Every wait has an end ({@value #REST_MAX_MS}, {@value #HOLD_MAX_MS}); a bot under attack fights or
 * runs as usual.
 * <p>
 * Left alone: the businesses with rules of their own ({@link AiDeathMemory#exempt}), a support ({@link #support}).
 */
final class AiAfterRes
{
	/** The share of HP (a caster - of MP too) the bot goes on with after a resurrection. */
	static final double REST_UNTIL = 0.8;
	/** The rest after a resurrection is at most this long, ms. */
	static final long REST_MAX_MS = 5 * 60_000L;
	/** Everything after a resurrection in the field is at most this long, ms (fights in between count). */
	static final long HOLD_MAX_MS = 10 * 60_000L;
	/** The bot cannot sit down (a monster near, the combat stance) for this long - it goes on without the rest, ms. */
	static final long NO_SIT_MS = 45_000;
	/** Steps away from the aggressive monsters at most. */
	static final int LEGS = 4;
	/** One step away takes at most this long, ms. */
	static final long LEG_MS = 25_000;
	/** Game units: how far one step away goes (the nearer first). */
	private static final int[] LEG_STEPS =
	{
		800,
		1200
	};
	private static final int DIRECTIONS = 12;
	/** Points of one step away asked from the path finder at most. */
	private static final int LEG_CHECKS = 4;
	/** Minutes of consumables below which the bot goes for them before anything else. */
	static final int STOCK_MIN = AiSupply.URGENT_MINUTES;
	/** From the field to town for the sake of a resurrection not more often than this, ms. */
	static final long TOWN_GAP_MS = 30 * 60_000L;
	/** The way to town, the shopping and the buffs there are watched for this long, ms. */
	static final long TOWN_MAX_MS = 20 * 60_000L;
	/** A town trip asked for has this long to begin, ms. */
	static final long TRIP_START_MS = 60_000;
	/** Tries to buy the buffs in town and the pause between them, ms. */
	static final int BUFF_TRIES = 3;
	static final long BUFF_GAP_MS = 10_000;
	/** Game units: a party member goes on when its leader is farther than this. */
	static final int LEADER_FAR = 3000;

	/** What the bot does after a resurrection now. */
	enum Step
	{
		/** Back to what it did. */
		GO_ON,
		/** Attacked, in a deal, a mate lies dead: the usual behaviour leads. */
		YIELD,
		/** Steps away from the aggressive monsters. */
		LEAVE,
		/** Sits. */
		REST,
		/** Looks for a seller of its buffs near. */
		BUFFS,
		/** Goes to town. */
		TOWN
	}

	/**
	 * What the bot checks after a resurrection.
	 * @param caster its MP is waited for too
	 * @param busy a buff deal runs or a party member near lies dead
	 * @param dry too little of its consumables and something to pay with
	 * @param bare most of its usual buffs are gone; {@code asked} - a seller near was looked for already
	 * @param town it may go to town now
	 */
	record Facts(double hp, double mp, boolean caster, boolean attacked, boolean busy, boolean leaderFar, int aggressive, int legs, boolean dry, boolean bare, boolean asked, boolean town, long sinceMs, long restedMs, long noSitMs)
	{
		boolean rested()
		{
			return (hp >= REST_UNTIL) && (!caster || (mp >= REST_UNTIL));
		}
	}

	/** One recovery after a resurrection (made by the revive, led by the bot's tick only). */
	private static final class Run
	{
		final long since = System.currentTimeMillis();
		final AiGoals.Mode mode;
		final String modePlayer;
		final String asker;
		/** In town / on the way there ({@link #townTick}). */
		boolean inTown;
		long townSince;
		boolean tripAsked;
		boolean tripSeen;
		AiErrand road;
		int legs;
		int[] leg;
		long legSince;
		long restSince;
		long noSitSince;
		boolean asked;
		int tries;
		long nextTry;
		Step step;
		// The consumables are counted once in half a minute.
		long stockAt;
		boolean dry;
		String stockWords = "";

		Run(AiGoals goals)
		{
			mode = goals.getMode();
			modePlayer = goals.getModePlayer();
			asker = goals.stepPlayer();
		}
	}

	private final AiBot _bot;
	private volatile Run _run;
	private volatile long _townAt;

	AiAfterRes(AiBot bot)
	{
		_bot = bot;
	}

	private void log(String message)
	{
		AiDebugLog.log(_bot.getName(), "DEATH", message);
	}

	// ---------------------------------------------------------------- after a resurrection

	/** The rules of a support: alone - AiFrail, in a party - it heals and resurrects before it rests. */
	private static String support(Player me)
	{
		return AiFrail.alone(me) ? "vulnerable support (AiFrail)" : me.isInParty() && AiGroup.isSupport(me) ? "support of a party" : null;
	}

	/**
	 * AiBot, resurrected on the spot: the bot looks at itself before it goes on.
	 * @return {@code true} - this file puts it back to work ({@link #tick}); {@code false} - it goes on at once, as before
	 */
	boolean afterRes(Player me)
	{
		final String skip = AiDeathMemory.exempt(_bot, me) != null ? AiDeathMemory.exempt(_bot, me) : support(me);
		if (skip != null)
		{
			log("AFTER RES at " + AiBot.pos(me) + ": as before - " + skip);
			return false;
		}
		_run = new Run(_bot.getGoals());
		return true;
	}

	/** AiBot, dead again: what it did after the last resurrection is over. */
	void died()
	{
		_run = null;
	}

	/** AiBot, revived in town (its HP and MP are full there): what is missing is bought before it goes back. */
	void afterTown(Player me)
	{
		final String skip = AiDeathMemory.exempt(_bot, me);
		if ((skip != null) || (_bot.getGoals().getMode() != AiGoals.Mode.HUNT) || me.isInParty())
		{
			log("AFTER RES town: as before - " + (skip != null ? skip : me.isInParty() ? "in a party" : "follows a player"));
			return;
		}
		final Run run = new Run(_bot.getGoals());
		final boolean dry = dry(run, me);
		final boolean bare = bare(me);
		log("AFTER RES town: " + (dry ? "for " + run.stockWords : "consumables fine") + ", " + (bare ? "buys buffs" : "buffs fine"));
		if (dry && !_bot.getGoals().isOnTrip())
		{
			_bot.getGoals().forceTrip();
		}
		if (bare)
		{
			run.inTown = true;
			run.tripAsked = dry;
			run.townSince = System.currentTimeMillis();
			_run = run;
		}
	}

	/** Pure: the next step after a resurrection on the spot. */
	static Step decide(Facts f)
	{
		if (f.sinceMs() >= HOLD_MAX_MS)
		{
			return Step.GO_ON;
		}
		if (f.attacked() || f.busy())
		{
			return Step.YIELD;
		}
		if (f.leaderFar())
		{
			return Step.GO_ON;
		}
		if ((f.aggressive() > 0) && (f.legs() < LEGS))
		{
			return Step.LEAVE;
		}
		if (f.dry() && f.town())
		{
			return Step.TOWN;
		}
		if (!f.rested())
		{
			if (f.aggressive() > 0)
			{
				return f.town() ? Step.TOWN : Step.GO_ON;
			}
			if ((f.restedMs() < REST_MAX_MS) && (f.noSitMs() < NO_SIT_MS))
			{
				return Step.REST;
			}
		}
		if (f.bare() && !f.asked())
		{
			return Step.BUFFS;
		}
		return f.bare() && f.town() ? Step.TOWN : Step.GO_ON;
	}

	/** Pure: the buffs of the profession that are gone since the death - more than a Seven Signs crew may lack ({@link AiSignsCrew#buffed}). */
	static boolean bare(int level, int missing, int missingAtDeath)
	{
		return (level >= AiBuffs.MIN_LEVEL) && !AiSignsCrew.buffed(missing - missingAtDeath);
	}

	private boolean bare(Player me)
	{
		return bare(me.getLevel(), AiBuffs.wanted(me).size(), _bot.getDeaths().missingAtDeath());
	}

	/** Less than {@value #STOCK_MIN} minutes of a consumable it depends on, and it can pay for it (the rule of AiGroup's affairs). */
	private boolean dry(Run run, Player me)
	{
		final long now = System.currentTimeMillis();
		if ((now - run.stockAt) >= 30_000)
		{
			run.stockAt = now;
			final AiBrain.Snapshot s = AiSocial.snapshot(me, 0, Set.of());
			final AiSupply.Rates rates = _bot.getSupply().rates();
			final AiSupply.Line low = AiSupply.shortOf(s, rates, STOCK_MIN);
			run.dry = (low != null) && ((AiSupply.lack(s, rates, STOCK_MIN) == 0) || (AiSupply.needed(s, rates, Math.max(0, s.adena() - s.travelReserve()), s.bank()) != null));
			run.stockWords = low == null ? "" : AiSupply.words(low);
		}
		return run.dry;
	}

	/** To town from here: alone, on its own business, not red, not already on a trip, not a few minutes after the last time. */
	private boolean mayTown(Player me, long now)
	{
		return !me.isInParty() && (me.getKarma() <= 0) && (_bot.getGoals().getMode() == AiGoals.Mode.HUNT) && !_bot.getGoals().isOnTrip() && !_bot.getGoals().hasStep() && ((now - _townAt) >= TOWN_GAP_MS);
	}

	/** A player gave an order meanwhile (another mode, a step of a plan): it goes first. */
	private boolean ordered(Run run)
	{
		final AiGoals goals = _bot.getGoals();
		final String asker = goals.stepPlayer();
		return (goals.getMode() != run.mode) || !Objects.equals(goals.getModePlayer(), run.modePlayer) || ((asker != null) && !asker.equals(run.asker));
	}

	private void over(String why, boolean back)
	{
		_run = null;
		log("AFTER RES goes on: " + why);
		if (back)
		{
			_bot.getGoals().setMode(_bot.getGoals().getMode(), _bot.getGoals().getModePlayer());
		}
	}

	/** AiBot's tick. @return {@code true} - the bot is led from here this tick */
	boolean tick(Player me)
	{
		final Run run = _run;
		if (run == null)
		{
			return false;
		}
		if (me.isDead())
		{
			_run = null;
			return false;
		}
		final String skip = AiDeathMemory.exempt(_bot, me);
		if ((skip != null) || ordered(run))
		{
			over(skip != null ? skip : "an order", (skip != null) && !run.inTown);
			return false;
		}
		final long now = System.currentTimeMillis();
		if (run.inTown)
		{
			return townTick(run, me, now);
		}
		final Facts f = look(run, me, now);
		final Step step = decide(f);
		if (step != run.step)
		{
			log("AFTER RES " + step + " at " + AiBot.pos(me) + ": HP " + (int) (f.hp() * 100) + "%, MP " + (int) (f.mp() * 100) + "%, aggressive near " + f.aggressive() + (f.attacked() ? ", attacked" : "") + (f.busy() ? ", busy" : "") + (f.dry() ? ", " + run.stockWords : "") + (f.bare() ? ", no buffs" : "") + (f.town() ? "" : ", no town now") + ", " + (f.sinceMs() / 1000) + " s after");
			run.step = step;
		}
		if ((step != Step.YIELD) && (step != Step.GO_ON) && me.isAutoPlaying())
		{
			_bot.stopHunting(); // The fight of a moment ago started it.
		}
		return switch (step)
		{
			case YIELD ->
			{
				if (me.isSitting())
				{
					_bot.stand(); // The rest of AiHunt ends by itself only in the hunt.
				}
				yield false;
			}
			case GO_ON ->
			{
				over("HP " + (int) (f.hp() * 100) + "%, MP " + (int) (f.mp() * 100) + "%", true);
				yield false;
			}
			case LEAVE -> leave(run, me, now);
			case REST -> rest(run, me, now);
			case BUFFS ->
			{
				run.asked = true;
				yield !_bot.getBuffs().shopForFight(me); // A deal is led by AiBuffs from now on.
			}
			case TOWN ->
			{
				toTown(run, f, now);
				yield false;
			}
		};
	}

	private Facts look(Run run, Player me, long now)
	{
		final AiHunt hunt = _bot.getHunt();
		final org.l2jmobius.gameserver.entity.groups.Party party = me.getParty(); // Once: it may break up meanwhile.
		final Player leader = party == null ? null : party.getLeader();
		final boolean far = (leader != null) && (leader != me) && (me.calculateDistance2D(leader) > LEADER_FAR);
		final boolean mateDead = (party != null) && new ArrayList<>(party.getMembers()).stream().anyMatch(m -> (m != me) && m.isDead() && (me.calculateDistance2D(m) <= LEADER_FAR));
		final boolean caster = AiMana.mysticOnMana(me) || AiSocial.profile(me).mage();
		return new Facts(me.getCurrentHp() / Math.max(1, me.getMaxHp()), me.getCurrentMp() / Math.max(1, me.getMaxMp()), caster, _bot.isUnderAttack() || hunt.pressed(me), mateDead || _bot.getBuffs().isDealing(), far, AiHunt.dangersNear(me, true).length, run.legs, dry(run, me), bare(me), run.asked, mayTown(me, now), now - run.since, run.restSince == 0 ? 0 : now - run.restSince, run.noSitSince == 0 ? 0 : now - run.noSitSince);
	}

	/** One step away from the aggressive monsters: a point as far from them as can be, across as few of their circles as can be. */
	private boolean leave(Run run, Player me, long now)
	{
		if (run.leg == null)
		{
			run.leg = legPoint(me);
			run.legSince = now;
			if (run.leg == null)
			{
				run.legs = LEGS; // Nowhere to step.
				return true;
			}
			_bot.clearTarget();
		}
		final AiMove.Result result = _bot.go(run.leg[0], run.leg[1], run.leg[2], 120, "после воскрешения отхожу от мобов");
		if ((result != AiMove.Result.MOVING) || ((now - run.legSince) >= LEG_MS))
		{
			run.legs++;
			run.leg = null;
		}
		return true;
	}

	private int[] legPoint(Player me)
	{
		final double[][] near = AiHunt.dangersNear(me, false);
		final int x = me.getX();
		final int y = me.getY();
		final List<double[]> points = legPoints(x, y, near);
		int checks = 0;
		for (double[] p : points)
		{
			final int px = (int) p[0];
			final int py = (int) p[1];
			if (!AiMove.edgeSafe(x, y, px, py))
			{
				continue;
			}
			if (++checks > LEG_CHECKS)
			{
				return null;
			}
			final int pz = AiMove.groundZ(px, py, me.getZ());
			if (_bot.getMove().canReach(px, py, pz))
			{
				return new int[]
				{
					px,
					py,
					pz
				};
			}
		}
		return null;
	}

	/**
	 * Pure: the points of one step away {x, y, worth}, the best first - only those that gain distance ({@link AiFrail#score}). The circles the
	 * bot stands in already are not counted as crossed: every way out begins in them.
	 */
	static List<double[]> legPoints(int x, int y, double[][] dangers)
	{
		final double[][] none = new double[0][];
		final double[][] around = java.util.Arrays.stream(dangers).filter(d -> Math.hypot(d[0] - x, d[1] - y) >= d[2]).toArray(double[][]::new);
		final List<double[]> out = new ArrayList<>();
		for (int step : LEG_STEPS)
		{
			for (int i = 0; i < DIRECTIONS; i++)
			{
				final double a = (2 * Math.PI * i) / DIRECTIONS;
				final double[] to =
				{
					x + (Math.cos(a) * step),
					y + (Math.sin(a) * step),
					0
				};
				to[2] = AiFrail.score(x, y, to, none, dangers, around);
				if (to[2] > 0)
				{
					out.add(to);
				}
			}
		}
		out.sort((a, b) -> Double.compare(b[2], a[2]));
		return out;
	}

	private boolean rest(Run run, Player me, long now)
	{
		if (run.restSince == 0)
		{
			run.restSince = now;
			_bot.clearTarget();
		}
		if (_bot.getHunt().restAfterRes(me))
		{
			run.noSitSince = 0;
		}
		else if (run.noSitSince == 0)
		{
			run.noSitSince = now;
		}
		return true;
	}

	private void toTown(Run run, Facts f, long now)
	{
		_townAt = now;
		run.inTown = true;
		run.townSince = now;
		_bot.stand();
		_bot.event("res", "после воскрешения - в город: " + (f.dry() ? run.stockWords : f.bare() ? "остался без бафов" : "негде отдохнуть"));
		_bot.getGoals().setMode(AiGoals.Mode.HUNT, run.modePlayer); // The trips run in this mode; mayTown let nothing else through.
		if (f.dry())
		{
			run.tripAsked = true;
			_bot.getGoals().forceTrip();
		}
		else
		{
			run.road = new AiErrand(_bot, AiErrand.Kind.GO_TOWN, 0, 0, "");
			_bot.setHunting(false);
		}
	}

	/** On the way to town and in it: the trip first, then the buffs; attacked - the usual behaviour. */
	private boolean townTick(Run run, Player me, long now)
	{
		if ((now - run.townSince) >= TOWN_MAX_MS)
		{
			over("time is up in town", false);
			return false;
		}
		if (_bot.isUnderAttack() || _bot.getBuffs().isDealing())
		{
			return false;
		}
		if (_bot.getGoals().isOnTrip())
		{
			run.tripSeen = true;
			return false;
		}
		if (run.tripAsked && !run.tripSeen && ((now - run.townSince) < TRIP_START_MS))
		{
			return false;
		}
		if (run.road != null)
		{
			if (me.isAutoPlaying())
			{
				_bot.stopHunting();
			}
			final AiErrand.Status status = run.road.tick();
			if (status == AiErrand.Status.RUNNING)
			{
				return true;
			}
			run.road = null;
		}
		if (!bare(me) || !me.isInsideZone(ZoneId.PEACE) || (run.tries >= BUFF_TRIES))
		{
			over(!bare(me) ? "buffed" : run.tries >= BUFF_TRIES ? "nobody sells buffs here" : "not in town", true);
			return false;
		}
		if (now >= run.nextTry)
		{
			run.tries++;
			run.nextTry = now + BUFF_GAP_MS;
			if (_bot.getBuffs().shopForFight(me))
			{
				return false;
			}
		}
		return true;
	}
}
