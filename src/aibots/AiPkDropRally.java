/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * User 25.12 ("a weapon, a ready piece of gear - ask the clanmates, ten of them if need be"): the call for help to take back a dear thing
 * that lies under monsters too strong for its owner, and the way there - together or alone. The family of AiPkDrop - outside of it only AiPkDrop is
 * named. Logic, no core calls: getters of Player / Party / Clan; the gathering by the rules of AiFeudMuster, the road by AiClanDuty.travel,
 * the buffs by AiBuffs.shopForFight, the words by AiSocial.say, the monsters by AiPkDrop.clear (the body).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Goods;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Pick;
import org.l2jmobius.gameserver.aibots.AiPkDropWeigh.Step;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * The gathering for a dear thing (ARCHITECTURE 18zx): the party's bots and the free clanmates of a fitting level come to where the owner
 * stands ({@link #call}), {@value #HELPERS_MIN} at least ({@link #gather}); buffs and rest; all together to the place, its monsters one by one,
 * then the owner picks its things up ({@link #rallyStep}). It is over when the things are gone, the owner fell or too few are left. The
 * way of the owner alone is here too ({@link #travelOwn}).
 */
final class AiPkDropRally
{
	/** The call: this many helpers at least; each at least the killer's level minus {@link #HELPER_BELOW}. */
	static final int HELPERS_MIN = 2;
	static final int HELPER_BELOW = 2;
	/** Enough helpers have come: the ones still on the way are waited for until this long after the call. */
	static final long GATHER_LATE_MS = 2 * 60_000L;

	/**
	 * Core 04.12 (user quiz 04.12: "always checks the place"): the owner goes back from any distance; farther than this it travels the
	 * journey way (teleports when white, walking with a red name - AiJourney without a budget / SoE), nearer it walks.
	 */
	static final int OWN_JOURNEY_RANGE = 6000;

	/** The gathering of the called ones. */
	enum Gather
	{
		WAIT,
		GO,
		FAIL
	}

	/** The called ones of a bot whose dear thing lies under monsters too strong for it (the gathering - the rules of {@link AiFeudMuster}). */
	static final class Rally
	{
		final AiFeudMuster.Muster muster;
		final Pick pick;
		/** Enough of them stand at the place: they fight. */
		volatile boolean fight;

		Rally(AiFeudMuster.Muster muster, Pick pick)
		{
			this.muster = muster;
			this.pick = pick;
		}
	}

	/** Lower-case name of the caller and of each called one -> their gathering (user 25.12). */
	private static final Map<String, Rally> RALLIES = new ConcurrentHashMap<>();

	private AiPkDropRally()
	{
	}

	/** The gathering this bot called or was called to, or {@code null}. */
	static Rally of(Player me)
	{
		return RALLIES.get(AiPkDrop.key(me.getName()));
	}

	/** This bot was called by another one. */
	static boolean called(Rally r, Player me)
	{
		return !AiPkDrop.key(r.muster.caller).equals(AiPkDrop.key(me.getName()));
	}

	/** AiPkDrop.sweep: a gathering whose caller left the game ends here too. */
	static void sweep()
	{
		for (Rally r : new LinkedHashSet<>(RALLIES.values()))
		{
			advance(r);
		}
	}

	// ---------------------------------------------------------------- pure rules (harness)

	/** User 25.12 (pure): the lowest level of a helper - the killer's minus {@value #HELPER_BELOW} (no killer - of the strongest monster near). */
	static int helperLevel(int killerLevel, int[] near)
	{
		final int strongest = Arrays.stream(near).max().orElse(0);
		return ((strongest >= AiPkDropWeigh.RAID_LEVEL) || (killerLevel <= 0) ? strongest : killerLevel) - HELPER_BELOW;
	}

	/**
	 * User 25.12 (pure): the gathering - {@value #HELPERS_MIN} helpers and all the others are here, or the late ones had {@value #GATHER_LATE_MS}
	 * ms: off they go; fewer after AiFeudMuster.GATHER_MS (5 min), or nobody to wait for - it fell through.
	 */
	static Gather gather(int near, int coming, long since)
	{
		if ((near + coming) < HELPERS_MIN)
		{
			return Gather.FAIL;
		}
		if ((near >= HELPERS_MIN) && ((coming == 0) || (since >= GATHER_LATE_MS)))
		{
			return Gather.GO;
		}
		return since >= AiFeudMuster.GATHER_MS ? Gather.FAIL : Gather.WAIT;
	}

	// ---------------------------------------------------------------- the owner's own way

	/**
	 * Core 04.12 (user quiz 04.12: "a red one on foot, a white one with the gatekeepers"): the owner's way to its death place - walking when
	 * near or with a red name (no gatekeeper, no SoE; a red name waits outside a town until the karma is gone, AiMove does not take it in),
	 * the journey way (AiJourney: walking, teleports, SoE) when white and far.
	 * @return {@code true} while it drives the bot
	 */
	static boolean travelOwn(AiBot bot, Player me, Pick pick, int x, int y, int z, String why)
	{
		final double dist = Math.hypot(x - me.getX(), y - me.getY());
		final boolean red = me.getKarma() > 0;
		if (red && AiKarma.inTown(x, y) && !AiKarma.inTown(me.getX(), me.getY()) && !bot.getHunt().guardRun())
		{
			return false; // A red name does not walk into a town (the guards); it goes once the karma is gone (the pick lasts KEEP_MS).
		}
		bot.setHunting(false);
		if (red || (dist <= OWN_JOURNEY_RANGE))
		{
			final AiMove.Result r = bot.go(x, y, z, AiPkDrop.ARRIVE, why);
			if (r == AiMove.Result.BLOCKED)
			{
				AiPkDropWeigh.PICKS.remove(AiPkDrop.key(me.getName()));
				AiPkDrop.dbg(bot.getName(), "PK DROP: no way to my death place at " + x + "," + y + " (" + (int) dist + " away" + (red ? ", red name - on foot" : "") + ") - left");
				return false;
			}
			return true;
		}
		final AiRoutes.Field field = AiRoutes.field(me.getX(), me.getY(), me.getZ(), me.getLevel(), bot.getName());
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(field, AiJourney.budget(me.getAdena()), bot.escapeArrival()), x, y, z);
		if (!plan.exists())
		{
			AiPkDropWeigh.PICKS.remove(AiPkDrop.key(me.getName()));
			AiPkDrop.dbg(bot.getName(), "PK DROP: no way to my death place at " + x + "," + y + " (" + (int) dist + " away) by walking or teleports - left");
			return false;
		}
		if (plan.walkOnly())
		{
			final AiMove.Result r = bot.go(x, y, z, AiPkDrop.ARRIVE, why);
			if (r == AiMove.Result.BLOCKED)
			{
				AiPkDropWeigh.PICKS.remove(AiPkDrop.key(me.getName()));
				AiPkDrop.dbg(bot.getName(), "PK DROP: no way to my death place at " + x + "," + y + " - left");
				return false;
			}
			return true;
		}
		if (AiJourney.advance(bot, me, plan, why) == AiJourney.Step.FAILED)
		{
			AiPkDropWeigh.PICKS.remove(AiPkDrop.key(me.getName()));
			AiPkDrop.dbg(bot.getName(), "PK DROP: the way back to my death place failed: " + AiJourney.lastFailure(bot) + " - left");
			return false;
		}
		return true;
	}

	// ---------------------------------------------------------------- the call and the way together

	/** The bot of this name if it is in the game. */
	private static AiBot botOf(String name)
	{
		final AiBot b = AiBotManager.getInstance().getBot(name);
		return (b != null) && (b.getPlayer() != null) && b.isSpawned() ? b : null;
	}

	/** Free to help: nobody's order, no raid / siege / clan duty / trip / dungeon / profession quest, not a lab bot nor an academy pupil. */
	private static boolean helps(AiBot b, int minLevel)
	{
		final Player p = b.getPlayer();
		if (!AiRaid.free(b) || (p.getLevel() < minLevel) || p.isTeleporting() || b.isEscaping() || p.isCursedWeaponEquipped() || p.isInOlympiadMode() || p.isOnEvent() || AiFestival.busy(b) || AiCursed.hunting(b) || AiCraftLab.isLab(b.getName()) || AiSignsCrew.signed(b.getName()))
		{
			return false;
		}
		final Pick own = AiPkDropWeigh.PICKS.get(AiPkDrop.key(b.getName()));
		if ((AiMeet.of(b) != null) || (AiRival.feudOf(p) != null) || (b.getHunt().dungeonUntil() > 0) || b.getGoals().isOnTrip() || b.getQuest().professionFocus() || RALLIES.containsKey(AiPkDrop.key(b.getName())) || ((own != null) && own.own))
		{
			return false;
		}
		final AiGoals.Mode mode = b.getGoals().getMode();
		return (mode == AiGoals.Mode.HUNT) || ((mode == AiGoals.Mode.ASSIST) && (AiBotManager.getInstance().getBot(b.getGoals().getModePlayer()) != null));
	}

	/**
	 * User 25.12 ("a weapon, a ready piece of gear - ask the clanmates, ten of them if need be"): the party's bots (no living player in it)
	 * and the free clanmates of a fitting level are called to where the owner stands; as many as will come.
	 * @return {@code false} if there are fewer than {@value #HELPERS_MIN} to call
	 */
	static boolean call(AiBot bot, Player me, Pick pick, Goods goods, int[] near, int x, int y)
	{
		pick.called = true;
		if (AiCraftLab.isLab(bot.getName()))
		{
			return false;
		}
		final int minLevel = helperLevel(pick.killerLevel, near);
		final Set<AiBot> mates = new LinkedHashSet<>();
		final Party party = me.getParty(); // Once: it may break up meanwhile.
		final List<Player> members = party == null ? List.of() : new ArrayList<>(party.getMembers());
		if (members.stream().allMatch(m -> AiBotManager.getInstance().isBot(m)))
		{
			for (Player m : members)
			{
				final AiBot b = m == me ? null : botOf(m.getName());
				if ((b != null) && helps(b, minLevel))
				{
					mates.add(b);
				}
			}
		}
		final int ofParty = mates.size();
		if (me.getClan() != null)
		{
			for (AiBot b : AiClan.bots(me.getClan()))
			{
				if ((b != bot) && !mates.contains(b) && helps(b, minLevel) && !b.getPlayer().isInParty() && AiClanCore.may(b.getPlayer(), AiClanCore.ClanPart.DUTY))
				{
					mates.add(b);
				}
			}
		}
		if (mates.size() < HELPERS_MIN)
		{
			return false;
		}
		final String here = AiRoutes.areaName(me.getX(), me.getY());
		final String there = AiRoutes.areaName(x, y);
		final String place = there.isEmpty() ? "там, где меня убили" : there;
		final Rally rally = new Rally(new AiFeudMuster.Muster(me.getX(), me.getY(), me.getZ(), me.getName(), here.isEmpty() ? "здесь" : here), pick);
		rally.muster.members.add(AiPkDrop.key(me.getName()));
		for (AiBot b : mates)
		{
			rally.muster.members.add(AiPkDrop.key(b.getName()));
		}
		RALLIES.put(AiPkDrop.key(me.getName()), rally);
		for (AiBot b : mates)
		{
			if (RALLIES.putIfAbsent(AiPkDrop.key(b.getName()), rally) != null)
			{
				rally.muster.members.remove(AiPkDrop.key(b.getName())); // Another one called it a moment ago.
				continue;
			}
			b.event("clan", me.getName() + " просит помочь забрать выпавшее при смерти: " + goods.names() + " (" + place + ") - иду");
		}
		bot.setHunting(false);
		final String line = AiPkDrop.pick("У меня выпало: " + goods.names() + " (" + place + "). Один" + bot.getPersona().g("", "а") + " не пройду, мобы там злые. Кто поможет забрать? Сбор: " + rally.muster.where + ".", "Помогите вернуть вещи: " + goods.names() + ", лежат тут: " + place + ". Сбор: " + rally.muster.where + ", идём вместе.");
		if (ofParty > 0)
		{
			AiSocial.say(me, ChatType.PARTY, line);
		}
		if (mates.size() > ofParty)
		{
			AiSocial.say(me, ChatType.CLAN, line);
		}
		bot.event("loot", "зову своих забрать выпавшее при смерти: " + goods.names());
		AiPkDrop.dbg(bot.getName(), "PK DROP: CALL - " + mates.size() + " helpers Lv " + minLevel + "+ (" + ofParty + " of the party) to " + rally.muster.where + " for " + goods.names() + ": " + rally.muster.members);
		return true;
	}

	/** One tick of a member of a gathering: to the caller, buffs, all together to the place, the monsters there; the caller then picks up. */
	static Step rallyStep(AiBot bot, Player me, Rally r)
	{
		final String k = AiPkDrop.key(me.getName());
		if (!advance(r) || (RALLIES.get(k) != r))
		{
			return Step.YIELD;
		}
		final AiFeudMuster.Muster m = r.muster;
		final boolean caller = k.equals(AiPkDrop.key(m.caller));
		if (m.phase != AiFeudMuster.Phase.GO)
		{
			bot.setHunting(false);
			final int way = AiClanDuty.travel(bot, me, m.x, m.y, m.z, AiFeudMuster.GATHER_NEAR - 200, "месту сбора (" + m.where + ")");
			if (way < 0)
			{
				leave(r, k, "no way to the gathering");
				return Step.YIELD;
			}
			if ((way > 0) && !bot.getBuffs().isDealing())
			{
				if ((m.phase == AiFeudMuster.Phase.BUFF) && m.shopped.add(k) && bot.getBuffs().shopForFight(me))
				{
					return Step.HOLD;
				}
				bot.getHunt().prepareRoad(me); // Rested when they set out.
			}
			return Step.HOLD;
		}
		if (Math.hypot(me.getX() - r.pick.x, me.getY() - r.pick.y) > AiPkDropWeigh.APPROACH)
		{
			bot.setHunting(false);
			if (AiClanDuty.travel(bot, me, r.pick.x, r.pick.y, r.pick.z, AiPkDropWeigh.APPROACH - 300, "выпавшим вещам " + m.caller) < 0)
			{
				leave(r, k, "no way to the things");
				return Step.YIELD;
			}
			return Step.HOLD;
		}
		if (!r.fight)
		{
			bot.setHunting(false);
			return Step.HOLD; // Waits for the others in front of the place.
		}
		if (AiPkDrop.clear(bot, me, r.pick, r.pick.x, r.pick.y, r.pick.z, caller))
		{
			return Step.HOLD;
		}
		if (caller)
		{
			return Step.OPEN;
		}
		bot.setHunting(false);
		return Step.HOLD; // Stands by while the owner picks its things up.
	}

	/** The gathering moves on (any member's tick). @return {@code false} if it is over */
	private static boolean advance(Rally r)
	{
		synchronized (r)
		{
			final long now = System.currentTimeMillis();
			final AiFeudMuster.Muster m = r.muster;
			final String caller = AiPkDrop.key(m.caller);
			if (RALLIES.get(caller) != r)
			{
				return false;
			}
			if (AiPkDropWeigh.PICKS.get(caller) != r.pick)
			{
				end(r, "the things are picked up or gone");
				return false;
			}
			int near = 0;
			int there = 0;
			boolean busy = false;
			final List<String> late = new ArrayList<>();
			for (String n : m.members)
			{
				final AiBot b = botOf(n);
				final Player p = b == null ? null : b.getPlayer();
				if ((p == null) || p.isDead() || (p.getKarma() > 0) || AiRaid.busy(b) || AiSiege.busy(b) || AiFestival.busy(b))
				{
					leave(r, n, p == null ? "not in the game" : p.isDead() ? "dead" : "busy");
					if (n.equals(caller))
					{
						return false;
					}
					continue;
				}
				there += Math.hypot(p.getX() - r.pick.x, p.getY() - r.pick.y) <= (AiPkDropWeigh.APPROACH + 300) ? 1 : 0;
				if (Math.hypot(p.getX() - m.x, p.getY() - m.y) <= AiFeudMuster.GATHER_NEAR)
				{
					near += n.equals(caller) ? 0 : 1;
					busy |= b.getBuffs().isDealing() || !AiPkDropWeigh.fit(p.getCurrentHp() / Math.max(1, p.getMaxHp()), p.getCurrentMp() / Math.max(1, p.getMaxMp()));
				}
				else if (!n.equals(caller))
				{
					late.add(n);
				}
			}
			switch (m.phase)
			{
				case GATHER:
				{
					final Gather g = gather(near, late.size(), now - m.since);
					if (g == Gather.FAIL)
					{
						end(r, near + " helper(s) came in " + ((now - m.since) / 1000) + " s, " + HELPERS_MIN + " needed");
						return false;
					}
					if (g == Gather.GO)
					{
						m.phase = AiFeudMuster.Phase.BUFF;
						m.buffSince = now;
						AiPkDrop.dbg(m.caller, "PK DROP: " + near + " helpers are here (" + late.size() + " on the way) - buffs and rest");
					}
					return true;
				}
				case BUFF:
				{
					if (AiFeudMuster.nextPhase(m.phase, true, 0, busy, now - m.buffSince) != AiFeudMuster.Phase.GO)
					{
						return true;
					}
					late.forEach(n -> leave(r, n, "late"));
					if (near < HELPERS_MIN)
					{
						end(r, "only " + near + " helper(s) left");
						return false;
					}
					m.phase = AiFeudMuster.Phase.GO;
					r.pick.out = true;
					AiPkDrop.dbg(m.caller, "PK DROP: sets out with the helpers - attempt " + (r.pick.attempts + 1) + ": " + m.members);
					return true;
				}
				default:
				{
					if (m.members.size() <= HELPERS_MIN)
					{
						end(r, "only " + (m.members.size() - 1) + " helper(s) left");
						return false;
					}
					r.fight |= there > HELPERS_MIN;
					return true;
				}
			}
		}
	}

	/** A member is out of the gathering (the caller - it is over). */
	private static void leave(Rally r, String name, String why)
	{
		if (name.equals(AiPkDrop.key(r.muster.caller)))
		{
			end(r, "the caller: " + why);
			return;
		}
		r.muster.members.remove(name);
		RALLIES.remove(name, r);
		AiPkDrop.dbg(r.muster.caller, "PK DROP: " + name + " is out of the gathering - " + why);
	}

	/** The gathering is over: everybody goes back to its business; the owner weighs the place again (it has called already). */
	private static void end(Rally r, String why)
	{
		AiPkDrop.dbg(r.muster.caller, "PK DROP: the gathering is over - " + why);
		for (String n : r.muster.members)
		{
			if (RALLIES.remove(n, r))
			{
				final AiBot b = botOf(n);
				if (b != null)
				{
					b.setHunting(false); // The next start of the hunt sets the pick-up of the autoplay again.
				}
			}
		}
	}
}
