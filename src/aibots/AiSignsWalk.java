/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1005 (owner 28.12: "I asked to transfer the logic, how we walked there - it all worked"): the bots of the world walk a Seven
 * Signs dungeon the way the groups of the dungeon lab do - by the same driver (AiDungeonLabDrive, mode AUTO), not by a copy of it.
 * Body file: core calls are allowed here (the party, the monsters' templates).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * A bot alone, or a party of bots led by a bot, inside a dungeon of the Seven Signs is a group of the lab's driver made on the spot:
 * its rooms are the rooms of the dungeon as the datapack draws them ({@link AiDungeonPlan}), in the order of a walk from where the
 * group stands; its members are the bots of the party that are inside. The driver then does what it does in the lab: up to
 * "corridorMax" members - everybody walks to a point before the room, the puller brings a pack, the group rests; more - the room is
 * cleared where the group stands; only the rooms of the group's level; an empty room - the next one. The numbers are the released
 * ones of the textbook ({@link AiDungeonLabTactic#live}).
 * <p>
 * What is the world's own (owner 28.12): a room where strangers stand is passed by while a free one of the level is ahead
 * ({@link #givesWay}); the party's leader is not changed; a room with no way to it is passed by; no room left - the outing ends
 * "empty" ({@link AiHunt#dungeonCleared}).
 */
final class AiSignsWalk
{
	private static final Logger LOGGER = Logger.getLogger(AiSignsWalk.class.getName());
	/** A member farther than this from its leader is not of the walk now (it walks to the party by itself). */
	static final int FAR = 6_000;
	/** The group's pulse - not more often than this (ms). */
	static final long PULSE_MS = 1_000;
	/** A group nobody ticked for this long is forgotten (ms). */
	static final long GONE_MS = 120_000;

	private static final Map<Integer, AiDungeonLabState.Group> GROUPS = new ConcurrentHashMap<>();
	private static final Map<Integer, long[]> TIMES = new ConcurrentHashMap<>();
	private static volatile long _swept;
	/** Owner 29.12: a bot alone looks for company inside the dungeon this often (ms), this far, of a level this near, up to this many in a party. */
	static final long JOIN_GAP_MS = 10_000;
	static final int JOIN_RANGE = 1_500;
	static final int JOIN_LEVELS = 6;
	static final int JOIN_MAX = 5;
	/** Who joined a party inside a dungeon: it leaves that party when its outing is over. */
	private static final Set<String> JOINED = ConcurrentHashMap.newKeySet();
	private static final Map<String, Long> LOOKED = new ConcurrentHashMap<>();

	private AiSignsWalk()
	{
	}

	/** AiSignsDungeon.tick: the outing's hunt - by the walk; no walk for this bot now - its usual hunt. */
	static void hunt(AiBot bot, Player me)
	{
		if (!tick(bot, me))
		{
			bot.huntTick();
		}
	}

	/**
	 * One step of the bot inside the dungeon.
	 * @return {@code true} - the walk led it this tick; {@code false} - no walk (a party led by a player, no plan of the dungeon,
	 *         the walk is over): the bot's usual behaviour
	 */
	static boolean tick(AiBot bot, Player me)
	{
		if ((me == null) || me.isDead() || (bot.getHunt().dungeonUntil() <= 0))
		{
			return false;
		}
		try
		{
			if (!me.isInParty())
			{
				joins(bot, me);
			}
			else if (!me.getParty().isLeader(me) && !((System.currentTimeMillis() > bot.getHunt().dungeonUntil()) && stays(bot, me, System.currentTimeMillis())))
			{
				// The review of 29.12 (second look): a member's outing ends here (this tick never reaches AiSignsDungeon's own look) -
				// its own time is up and it does not stay; third look: and every other end too (the dungeons switched off, the period
				// changed, it outgrew the place), whatever the leader does. With monsters on it the walk goes on till a quiet moment.
				AiSignsDungeon.outingTick(bot, me);
				if (bot.getHunt().dungeonUntil() <= 0)
				{
					parts(bot, me);
					return true;
				}
			}
			final AiDungeonLabState.Group g = groupOf(me, true);
			if ((g == null) || g.liveRooms.isEmpty())
			{
				return false;
			}
			final long now = System.currentTimeMillis();
			AiDungeonLabDrive.ordersHold(); // The review of 29.12 (third look), the blocker: an order to another bot is given after the group's lock is left.
			try
			{
				synchronized (g)
				{
					g.liveNames = members(me);
					if (g.liveNames.stream().noneMatch(bot.getName()::equalsIgnoreCase))
					{
						return false;
					}
					final long[] t = TIMES.computeIfAbsent(g.id, k -> new long[2]);
					t[1] = now;
					final boolean was = AiDungeonLabTactic.live(true);
					try
					{
						if ((now - t[0]) >= PULSE_MS)
						{
							t[0] = now;
							AiDungeonLabDrive.liveGroup(g, now);
						}
						if ("DONE".equals(g.phase))
						{
							bot.getHunt().dungeonCleared(); // AiSignsDungeon.outingTick ends the outing "empty" in a quiet moment.
							return false;
						}
						AiDungeonLabDrive.liveBot(bot, me, g);
					}
					finally
					{
						AiDungeonLabTactic.live(was); // The review of 29.12 (third look): a nested call does not switch the outer one off.
					}
				}
			}
			finally
			{
				AiDungeonLabDrive.ordersGo();
			}
			sweep(now);
			return true;
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiSignsWalk: tick of " + bot.getName(), e);
			return false;
		}
	}

	/**
	 * AiRival (owner 28.12: "a room is taken - they try another room before they argue for it; every room is taken - then they may
	 * fight"): strangers took a monster of the bot's group inside a dungeon.
	 * @return {@code true} - the group goes to a free room of its level, no quarrel; {@code false} - no free room (or no walk): the usual dispute
	 */
	static boolean givesWay(AiBot bot, Player me, String stranger)
	{
		if ((me == null) || me.isDead() || (bot.getHunt().dungeonUntil() <= 0))
		{
			return false;
		}
		try
		{
			final AiDungeonLabState.Group g = groupOf(me, false);
			if ((g == null) || g.liveRooms.isEmpty() || (g.liveNames == null))
			{
				return false;
			}
			final boolean gone;
			AiDungeonLabDrive.ordersHold(); // The review of 29.12 (third look), the blocker: an order to another bot is given after the group's lock is left.
			try
			{
				synchronized (g)
				{
					final boolean was = AiDungeonLabTactic.live(true);
					try
					{
						gone = AiDungeonLabDrive.liveGivesWay(g, System.currentTimeMillis());
					}
					finally
					{
						AiDungeonLabTactic.live(was); // The review of 29.12 (third look): a nested call does not switch the outer one off.
					}
				}
			}
			finally
			{
				AiDungeonLabDrive.ordersGo();
			}
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SIGNS", "WALK " + stranger + " took our monster: " + (gone ? "a free room is ahead - we go there, no quarrel" : "no free room of our level - the usual dispute for the place"));
			}
			return gone;
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiSignsWalk: givesWay of " + bot.getName(), e);
			return false;
		}
	}

	/**
	 * Owner 29.12 ("two of them hang about in one room and do not join ... inside one catacomb they must join each other
	 * readily"): a bot alone on its outing sees another bot of the outings near - alone, or the leader of the bots' party - and
	 * joins it: they walk the rooms as one group. Of two bots alone the one with the greater id joins the other.
	 */
	private static void joins(AiBot bot, Player me)
	{
		final long now = System.currentTimeMillis();
		final Long last = LOOKED.get(bot.getName());
		if (((last != null) && ((now - last) < JOIN_GAP_MS)) || bot.isUnderAttack() || bot.getQuest().professionFocus() || AiFarmAsk.holdsOrder(bot.getName()) || AiFarm.holds(bot.getName(), now)) // Third look (ADR-0109): a bot on its profession quest joins nobody. ADR-1006: on its hunt for an item / a request - too.
		{
			return;
		}
		LOOKED.put(bot.getName(), now);
		for (Player near : World.getVisibleObjectsInRange(me, Player.class, JOIN_RANGE))
		{
			final Player lead = near.isInParty() ? near.getParty().getLeader() : near;
			if ((lead == null) || (lead == me) || lead.isDead() || near.isDead() || (Math.abs(near.getZ() - me.getZ()) > 300) || (Math.abs(lead.getLevel() - me.getLevel()) > JOIN_LEVELS) || !AiBotManager.getInstance().isBot(lead))
			{
				continue;
			}
			final AiBot other = AiBotManager.getInstance().getBot(lead.getName());
			if ((other == null) || (other.getHunt().dungeonUntil() <= 0) || other.getQuest().professionFocus() || (lead.isInParty() ? lead.getParty().getMemberCount() >= JOIN_MAX : lead.getObjectId() > me.getObjectId()))
			{
				continue;
			}
			final String why = AiSocial.acceptPartyInvite(me, lead);
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "SIGNS", "WALK " + (why == null ? "joins " + lead.getName() + " inside the dungeon - they walk the rooms together" : "does not join " + lead.getName() + ": " + why));
			}
			if (why == null)
			{
				JOINED.add(bot.getName().toLowerCase(Locale.ROOT));
				final int id = AiSignsTactic.walkKey(me.getObjectId());
				GROUPS.remove(id);
				TIMES.remove(id);
				AiDungeonLabDrive.liveCloses(id);
				return;
			}
		}
	}

	/** Who asked for pay to stay: {the moment it gives up waiting, the pay, its adena at the ask, the payer's object id (0 - a live player)}. */
	private static final Map<String, long[]> STAYS = new ConcurrentHashMap<>();
	/** Owner 29.12 ("if the player gives it money within 2 minutes - it stays"): the pay is waited for this long. */
	static final long STAY_PAY_MS = 120_000;
	/** Owner 29.12 ("it stays with the player 20 minutes more; after the 20 minutes it asks again"). */
	static final long STAY_MORE_MS = 20 * 60_000L;
	/** A live player the bot stays for is within this of it (else there is nobody to stay with). */
	private static final int STAY_NEAR = 5000;
	private static final long[] GOES =
	{
		0,
		-1,
		0,
		0
	};

	/**
	 * Owner 29.12: the own time of a party member is up while its party goes on - led by a bot ("it may sit there longer if the
	 * others still need it, but may ask for extra pay; for friends or clan mates it may stay for free, by its character"; third look:
	 * "it leaves by the same principle as with a human, it may stay for extra pay (a good one) from the members of the group") or by
	 * a live player ("it asks to pay it to stay, because it has things to do; if the player gives it money within 2 minutes - it stays
	 * with the player 20 minutes more; if not - it leaves; after the 20 minutes it asks again").
	 * @return {@code true} - it stays ({@link #STAY_MORE_MS} more, or to the leader's own time if that is sooner), or still waits
	 *         for the pay; {@code false} - it leaves
	 */
	private static boolean stays(AiBot bot, Player me, long now)
	{
		final String key = bot.getName().toLowerCase(Locale.ROOT);
		final long[] asked = STAYS.get(key);
		if ((asked != null) && (asked[1] < 0))
		{
			return false; // It has said it leaves.
		}
		final Player human = AiGroup.humanIn(me.getParty());
		final Player lead = me.getParty().getLeader();
		final AiBot leader = (human != null) || (lead == null) ? null : AiBotManager.getInstance().getBot(lead.getName());
		final long until = human != null ? now + STAY_MORE_MS : leader == null ? 0 : leader.getHunt().dungeonUntil();
		if ((human != null ? human.isDead() || (me.calculateDistance3D(human) > STAY_NEAR) : until < (now + 120_000)))
		{
			STAYS.put(key, GOES);
			return false; // Nobody to stay for: the party itself is about to leave, the player is not here.
		}
		final long more = Math.min(until, now + STAY_MORE_MS);
		final int minutes = (int) Math.max(1, (more - now) / 60_000);
		if (asked == null)
		{
			final AiPersona.Traits t = bot.getPersona().traits();
			final Player whom = human != null ? human : lead;
			final boolean kin = ((me.getClanId() > 0) && (me.getClanId() == whom.getClanId())) || (bot.getPersona().affinity(whom.getName()) >= AiSignsTactic.STAY_FRIEND);
			final AiSignsTactic.Stay stay = AiSignsTactic.stay(kin, t == null ? 0.5 : t.greed(), t == null ? 0.5 : t.sociability());
			if (stay == AiSignsTactic.Stay.FREE)
			{
				bot.getHunt().dungeonStay(more);
				say(bot, "its own time is up - stays " + minutes + " min more with " + whom.getName() + " for free (" + (kin ? "a friend or a clan mate" : "generous") + ")");
				AiSocial.say(me, ChatType.PARTY, "Моё время тут вышло, но с вами побуду ещё " + minutes + " мин.");
				bot.event("signs", "моё время вышло, но остаюсь с группой ещё на " + minutes + " мин - бесплатно");
				return true;
			}
			final long price = AiSignsTactic.stayPrice(me.getLevel(), minutes, t == null ? 0.5 : t.greed());
			final Player payer = human != null ? human : payerOf(me, price);
			if (payer == null)
			{
				say(bot, "its own time is up - asks " + price + " adena for " + minutes + " min more, nobody of the group can pay: leaves");
				STAYS.put(key, GOES);
				return false;
			}
			STAYS.put(key, new long[]
			{
				now + STAY_PAY_MS,
				price,
				me.getAdena(),
				human != null ? 0 : payer.getObjectId()
			});
			say(bot, "its own time is up - asks " + payer.getName() + " for " + price + " adena to stay " + minutes + " min more");
			AiSocial.say(me, ChatType.PARTY, "Моё время тут вышло, у меня свои дела. Останусь ещё на " + minutes + " мин за " + price + " аден" + (human != null ? " - передай обменом, жду 2 минуты." : "."));
			return true;
		}
		if (now > asked[0])
		{
			STAYS.put(key, GOES);
			say(bot, "the pay for staying did not come in " + (STAY_PAY_MS / 1000) + " s: leaves");
			return false;
		}
		boolean paid = false;
		if (asked[3] == 0)
		{
			paid = me.getAdena() >= (asked[2] + asked[1]); // A live player gave it by a trade (AiBotManager.onTradeRequest takes gifts).
		}
		else
		{
			// Third look: the pay comes from the one that was asked, and its purse is looked at again at the payment.
			Player payer = null;
			for (Player m : me.getParty().getMembers())
			{
				payer = m.getObjectId() == asked[3] ? m : payer;
			}
			if ((payer == null) || !AiSignsTactic.paysStay(payer.getAdena(), asked[1]))
			{
				STAYS.remove(key); // The one it asked is gone or cannot pay any more: it asks anew.
				return true;
			}
			paid = !bot.isUnderAttack() && !me.isInCombat() && !payer.isInCombat() && (AiSocial.giveAdena(payer, me, (int) Math.min(Integer.MAX_VALUE, asked[1])) > 0);
		}
		if (paid)
		{
			STAYS.remove(key);
			bot.getHunt().dungeonStay(more);
			say(bot, "got " + asked[1] + " adena - stays " + minutes + " min more");
			AiSocial.say(me, ChatType.PARTY, "Договорились, остаюсь ещё на " + minutes + " мин.");
			bot.event("signs", "моё время вышло, остаюсь с группой ещё на " + minutes + " мин - за " + asked[1] + " аден");
		}
		return true;
	}

	/** Third look: the bot asked for pay to stay and still waits for it - its outing does not end by time meanwhile. */
	static boolean asks(AiBot bot)
	{
		final long[] asked = STAYS.get(bot.getName().toLowerCase(Locale.ROOT));
		return (asked != null) && (asked[1] > 0) && (System.currentTimeMillis() <= asked[0]);
	}

	/** The bot of the party (not the asking one) that can pay for the stay: the leader first, then the richest. */
	private static Player payerOf(Player me, long price)
	{
		Player best = null;
		for (Player m : me.getParty().getMembers())
		{
			if ((m == me) || m.isDead() || !AiBotManager.getInstance().isBot(m) || !AiSignsTactic.paysStay(m.getAdena(), price))
			{
				continue;
			}
			if (me.getParty().isLeader(m))
			{
				return m;
			}
			if ((best == null) || (m.getAdena() > best.getAdena()))
			{
				best = m;
			}
		}
		return best;
	}

	/** Third look: its own outing is over while the party goes on - it says so and leaves the party (no chase after it from town). */
	private static void parts(AiBot bot, Player me)
	{
		if (me.isInParty())
		{
			AiSocial.say(me, ChatType.PARTY, "Моё время тут вышло - ухожу в город. Удачи!");
			bot.leaveParty();
		}
	}

	private static void say(AiBot bot, String text)
	{
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "SIGNS", "STAY " + text);
		}
	}

	/** AiHunt.leaveDungeon: the outing of the bot is over - a party made inside the dungeon does not go on outside it. */
	static void left(AiBot bot)
	{
		STAYS.remove(bot.getName().toLowerCase(Locale.ROOT));
		final Player me = bot.getPlayer();
		final boolean joined = JOINED.remove(bot.getName().toLowerCase(Locale.ROOT));
		LOOKED.remove(bot.getName());
		if (me != null)
		{
			// The review of 29.12 ("a new outing gets the walk of the last one"): the walk named after this bot ends with its outing -
			// the next outing begins a new one, in the dungeon it enters then.
			final int id = AiSignsTactic.walkKey(me.getObjectId());
			GROUPS.remove(id);
			TIMES.remove(id);
			AiDungeonLabDrive.liveCloses(id);
		}
		if ((me == null) || !me.isInParty())
		{
			return;
		}
		try
		{
			if (joined)
			{
				AiSocial.leaveParty(me);
			}
			else if (me.getParty().isLeader(me))
			{
				for (Player m : new ArrayList<>(me.getParty().getMembers()))
				{
					if ((m != me) && JOINED.remove(m.getName().toLowerCase(Locale.ROOT)))
					{
						AiSocial.leaveParty(m); // Its leader is gone: it walks the rooms alone again and may join another.
					}
				}
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "AiSignsWalk: left of " + bot.getName(), e);
		}
	}

	/**
	 * Third look: is the bot inside a dungeon in a group the walk leads (alone, or in a party a bot leads) - then the rules of the
	 * textbook hold for its own choice of a monster, whoever "leads the hunt" (a party that met inside is not a managed one).
	 */
	static boolean walks(Player me)
	{
		return (me != null) && (leadOf(me) != null);
	}

	/** The one the group is named after: the bot alone, or the bot that leads its party; {@code null} - a player leads. */
	private static Player leadOf(Player me)
	{
		final Player lead = me.isInParty() ? me.getParty().getLeader() : me;
		if ((lead == null) || !AiBotManager.getInstance().isBot(lead))
		{
			return null;
		}
		final AiBot bot = AiBotManager.getInstance().getBot(lead.getName());
		return (bot != null) && (bot.getHunt().dungeonUntil() > 0) ? lead : null;
	}

	private static AiDungeonLabState.Group groupOf(Player me, boolean make)
	{
		final Player lead = leadOf(me);
		if (lead == null)
		{
			return null;
		}
		final int id = AiSignsTactic.walkKey(lead.getObjectId());
		AiDungeonLabState.Group g = GROUPS.get(id);
		final long[] t = TIMES.get(id);
		if ((g != null) && make && (t != null) && ((System.currentTimeMillis() - t[1]) > GONE_MS))
		{
			// The review of 29.12: a walk nobody stepped for GONE_MS is an old one (its end was missed) - it is not gone on with.
			GROUPS.remove(id);
			TIMES.remove(id);
			AiDungeonLabDrive.liveCloses(id);
			g = null;
		}
		return (g != null) || !make ? g : GROUPS.computeIfAbsent(id, k -> build(k, lead));
	}

	/** The bots of the walk now, in the party's order: inside the dungeon, not far from the leader. */
	private static List<String> members(Player me)
	{
		final List<String> out = new ArrayList<>();
		if (!me.isInParty())
		{
			out.add(me.getName());
			return out;
		}
		final Player lead = me.getParty().getLeader();
		for (Player m : me.getParty().getMembers())
		{
			final AiBot b = AiBotManager.getInstance().isBot(m) ? AiBotManager.getInstance().getBot(m.getName()) : null;
			if ((b != null) && (b.getHunt().dungeonUntil() > 0) && ((lead == null) || (m.calculateDistance2D(lead) <= FAR)))
			{
				out.add(m.getName());
			}
		}
		return out;
	}

	/** The group of the walk: the rooms of the dungeon the leader stands in, nearest first from room to room. */
	private static AiDungeonLabState.Group build(int id, Player lead)
	{
		final AiDungeonLabState.Group g = new AiDungeonLabState.Group(id);
		g.mode = AiDungeonLabState.Mode.AUTO;
		g.liveRooms = new ArrayList<>();
		g.liveNames = new ArrayList<>();
		AiSignsRules.Dungeon in = null;
		double best = Double.MAX_VALUE;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final double far = Math.hypot(lead.getX() - d.x(), lead.getY() - d.y());
			if ((far < best) && !AiDungeonPlan.areas(d.name()).isEmpty())
			{
				best = far;
				in = d;
			}
		}
		if ((in == null) || (best > AiSignsDungeon.OUT_OF_DUNGEON))
		{
			return g; // No plan of this dungeon (no spawn files): the bot hunts as before.
		}
		g.dungeon = in.name();
		final List<AiDungeonPlan.Area> areas = AiDungeonPlan.areas(in.name());
		// Owner 29.12 ("I do not see their pull points, I cannot move one"): a room of the walk carries the lab's room that stands in
		// it - the pull point is written to it, shown on the map, and the owner's fixed one is taken. No lab room yet: made from the plan.
		String[] labIds = labRooms(areas);
		if (java.util.Arrays.asList(labIds).contains(""))
		{
			AiDungeonLabOwner.roomsFromSpawns(in.name(), true); // Third look: in memory only - the lab's file and page are the owner's.
			labIds = labRooms(areas);
		}
		final int[][] points = new int[areas.size()][];
		for (int i = 0; i < points.length; i++)
		{
			points[i] = new int[]
			{
				areas.get(i).x(),
				areas.get(i).y()
			};
		}
		for (int at : AiSignsTactic.walkOrder(points, lead.getX(), lead.getY()))
		{
			final AiDungeonPlan.Area a = areas.get(at);
			final StringBuilder mobs = new StringBuilder();
			for (int[] npc : a.npcs())
			{
				final NpcTemplate t = NpcData.getInstance().getTemplate(npc[0]);
				if (t != null)
				{
					mobs.append(mobs.length() == 0 ? "" : ", ").append(t.getName()).append(" Lv ").append(t.getLevel()).append(" x").append(npc.length > 1 ? npc[1] : 1);
				}
			}
			final String rid = "w" + (at + 1);
			g.rooms.add(rid);
			g.liveRooms.add(new AiDungeonLabState.Room(rid, in.name(), AiDungeonLabTactic.roomName(in.name(), at + 1), a.x(), a.y(), a.z(), AiDungeonLabTactic.roomRadius(a.reach()), labIds[at], mobs.toString()));
		}
		if (AiDebugLog.on(lead.getName()))
		{
			AiDebugLog.log(lead.getName(), "SIGNS", "WALK begins in " + in.name() + ": " + g.liveRooms.size() + " room(s) of its plan, the first " + (g.liveRooms.isEmpty() ? "-" : g.liveRooms.get(0).name()));
		}
		return g;
	}

	/** For every room of the plan: the id of the lab's room that stands inside it, "" - none. */
	private static String[] labRooms(List<AiDungeonPlan.Area> areas)
	{
		final List<AiDungeonLabState.Room> lab = AiDungeonLabState.rooms();
		final String[] out = new String[areas.size()];
		for (int i = 0; i < out.length; i++)
		{
			final AiDungeonPlan.Area a = areas.get(i);
			out[i] = "";
			for (AiDungeonLabState.Room r : lab)
			{
				if ((r.z() >= (a.minZ() - 400)) && (r.z() <= (a.maxZ() + 400)) && AiDungeonPlan.inside(a.outline(), r.x(), r.y()))
				{
					out[i] = r.id();
					break;
				}
			}
		}
		return out;
	}

	private static void sweep(long now)
	{
		if ((now - _swept) < GONE_MS)
		{
			return;
		}
		_swept = now;
		for (Map.Entry<Integer, long[]> e : TIMES.entrySet())
		{
			if ((now - e.getValue()[1]) > GONE_MS)
			{
				TIMES.remove(e.getKey());
				GROUPS.remove(e.getKey());
				AiDungeonLabDrive.liveCloses(e.getKey());
			}
		}
	}

	/** For the debug page: how many groups walk now. */
	static String state()
	{
		return String.format(Locale.ROOT, "%d group(s) of the world walk the dungeons", GROUPS.size());
	}
}
