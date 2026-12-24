/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Storyteller powers (ADR-0037, section 7), the body: a checked call (AiPowers.Call) is executed by the companion - a GM command
 * handler called directly with her as the GM, or a direct core call - on a pool thread; the outcome is checked by code.
 * Body file: core calls allowed.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.ClassListData;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.actor.holders.player.ClassInfoHolder;
import org.l2jmobius.gameserver.entity.item.ItemTemplate;
import org.l2jmobius.gameserver.handler.AdminCommandHandler;
import org.l2jmobius.gameserver.handler.IAdminCommandHandler;

/**
 * The execution of a power (the miracle is hers):
 * <ul>
 * <li>{@code admin:} - the handler of the GM command is called directly ({@code AdminCommandHandler#getHandler} +
 * {@code IAdminCommandHandler#onCommand}), synchronously, with the companion as the acting player and without touching her access
 * level; her target is set for the call and given back. {@link AiPowers#denied} is checked again right before.</li>
 * <li>{@code builtin:} - adena, the buffer's set, teleport, summon / unsummon, remove, kill (a death without a killer), kill around,
 * events: direct core calls ({@link AiPowersWorld}).</li>
 * <li>A dangerous call over an NPC acts on the very one shown in the question ({@code Call#objectId}), or on none.</li>
 * <li>The handler's messages go nowhere (the companion has no client): the outcome is checked by code - the level became N, K more
 * items in the bag, the NPC appeared - and said in one honest Russian phrase.</li>
 * <li>Players and bots are never killed or removed by a power: kill / remove / kill around take only non-playable targets.</li>
 * </ul>
 */
final class AiPowersBody
{
	private static final Logger LOGGER = Logger.getLogger(AiPowersBody.class.getName());
	/** How far from the owner an NPC named by the model is looked for, game units. */
	static final int NPC_SEARCH = 2000;
	/** Non-stackable items one GM command may create (AdminCreateItem#createItem refuses more). */
	private static final int MAX_NON_STACKABLE = 10;

	/** The outcome: ok, and the phrase the companion says (Russian, short, true by the code's check). */
	record Result(boolean ok, String say)
	{
	}

	private record Resolved(WorldObject obj, String error)
	{
	}

	/** Players (object ids) whose power is being executed: the caller mutes the handler's HTML windows for them. */
	private static final Set<Integer> MUTED = ConcurrentHashMap.newKeySet();
	private static volatile List<AiPowers.ClassInfo> _classes;

	private AiPowersBody()
	{
	}

	// ---------------------------------------------------------------- entry points

	/**
	 * Executes a checked call on a pool thread; the outcome goes to {@code done} (on that thread) and into the journal.
	 * @param actor the companion (her player acts as the GM)
	 * @param owner the owner whose word it is
	 * @param call the checked call ({@link AiPowers#check}); its "yes" is the caller's business
	 * @param done receives the outcome, may be {@code null}
	 */
	static void run(AiBot actor, Player owner, AiPowers.Call call, Consumer<Result> done)
	{
		ThreadPool.execute(() ->
		{
			final Player me = actor == null ? null : actor.getPlayer();
			Result result;
			if (me != null)
			{
				MUTED.add(me.getObjectId());
			}
			try
			{
				result = execute(me, owner, call);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiPowersBody: " + (call == null ? "?" : call.shown()) + " failed", e);
				result = new Result(false, "не вышло: ошибка " + e.getClass().getSimpleName());
			}
			finally
			{
				if (me != null)
				{
					MUTED.remove(me.getObjectId());
				}
			}
			AiPowers.journal(owner == null ? null : owner.getName(), actor == null ? null : actor.getName(), call == null ? null : call.shown(), (result.ok() ? "OK " : "FAIL ") + result.say());
			if (done != null)
			{
				try
				{
					done.accept(result);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "AiPowersBody: the outcome consumer failed", e);
				}
			}
		});
	}

	/** {@code true} while a power of this player runs (her GM handlers' HTML windows are to be muted). */
	static boolean muted(Player p)
	{
		return (p != null) && MUTED.contains(p.getObjectId());
	}

	/** Everything the companions summoned that is still in the world ({@link AiPowersWorld#spawned()}). */
	static List<Npc> spawned()
	{
		return AiPowersWorld.spawned();
	}

	/** What the named companion summoned ({@code null} - all companions), alive and in the world. */
	static List<Npc> spawned(String by)
	{
		return AiPowersWorld.spawned(by);
	}

	/** Names of the loaded server events ({@link AiPowersWorld#eventNames()}). */
	static List<String> eventNames()
	{
		return AiPowersWorld.eventNames();
	}

	/** The core's player classes (PlayerClass with the display names of ClassListData), built once. */
	static List<AiPowers.ClassInfo> classes()
	{
		List<AiPowers.ClassInfo> list = _classes;
		if (list == null)
		{
			final List<AiPowers.ClassInfo> built = new ArrayList<>();
			for (PlayerClass pc : PlayerClass.values())
			{
				final ClassInfoHolder holder = ClassListData.getInstance().getClass(pc);
				final String name = (holder != null) && (holder.getClassName() != null) && !holder.getClassName().isBlank() ? holder.getClassName() : pc.name();
				built.add(new AiPowers.ClassInfo(pc.getId(), name, pc.name(), pc.getRace() == null ? "" : pc.getRace().name(), pc.level()));
			}
			list = List.copyOf(built);
			_classes = list;
		}
		return list;
	}

	static List<String> classNames()
	{
		final List<String> out = new ArrayList<>();
		for (AiPowers.ClassInfo c : classes())
		{
			out.add(c.name());
		}
		return out;
	}

	/** @return the class id the name means, or -1 (none or several) */
	static int classId(String name)
	{
		final AiPowers.ClassMatch m = AiPowers.matchClass(name, classes());
		return m.info() == null ? -1 : m.info().id();
	}

	/**
	 * The world facts for {@link AiPowers#check}: the top player level of the core, the classes, the owner, the one the power would act
	 * on (name, race; «пати» - the word itself), the owner - companion distance.
	 * @param verb the power's verb ({@link AiPowers#verbOf} of the plan action)
	 * @param target the model's {@code target} (on whom)
	 */
	static AiPowers.Facts facts(AiBot actor, Player owner, String verb, String target)
	{
		final AiPowers.Power p = AiPowers.power(verb);
		final Player me = actor == null ? null : actor.getPlayer();
		final int distance = (me != null) && (owner != null) ? (int) me.calculateDistance2D(owner) : -1;
		String targetName = null;
		String race = null;
		int objectId = 0;
		if ((p != null) && !p.who().equals("none") && (owner != null))
		{
			final AiPowers.Who who = AiPowers.whoOf(target, p.whoDefault());
			final Resolved r = who.kind() == AiPowers.WhoKind.PARTY ? new Resolved(null, null) : resolve(owner, me, who, p.who());
			if (who.kind() == AiPowers.WhoKind.PARTY)
			{
				targetName = "пати";
			}
			else if (r.obj() != null)
			{
				targetName = r.obj().getName();
				if (r.obj().isPlayer() && (r.obj().asPlayer().getRace() != null))
				{
					race = r.obj().asPlayer().getRace().name();
				}
				objectId = r.obj().isPlayer() ? 0 : r.obj().getObjectId(); // A player's name is unique, an NPC's is not.
			}
		}
		return new AiPowers.Facts(ExperienceData.getInstance().getMaxLevel() - 1, classes(), owner == null ? "" : owner.getName(), targetName, race, distance, objectId);
	}

	// ---------------------------------------------------------------- execution

	private static Result execute(Player me, Player owner, AiPowers.Call call)
	{
		if ((call == null) || (call.power() == null))
		{
			return fail("нечего исполнять");
		}
		if ((me == null) || me.isDead())
		{
			return fail("спутницы нет в игре или она мертва");
		}
		if ((owner == null) || !owner.isOnline())
		{
			return fail("хозяина нет в игре");
		}
		final AiPowers.Power p = call.power();
		if ((p.near() > 0) && (me.calculateDistance2D(owner) > p.near()))
		{
			return fail("хозяин дальше " + p.near() + " от меня — подойди ближе");
		}
		if (!p.who().equals("none") && (call.who() != null) && (call.who().kind() == AiPowers.WhoKind.PARTY))
		{
			return onParty(me, owner, call);
		}
		final Resolved who = p.who().equals("none") ? new Resolved(null, null) : call.objectId() > 0 ? shownOne(call.objectId(), p.who()) : resolve(owner, me, call.who(), p.who());
		if (who.error() != null)
		{
			return fail(who.error());
		}
		return one(me, owner, call, who.obj());
	}

	private static Result one(Player me, Player owner, AiPowers.Call call, WorldObject target)
	{
		return call.power().builtin() ? AiPowersWorld.builtin(me, owner, call, target) : admin(me, call, target);
	}

	/** «пати»: the power on every member of the owner's party that fits it (the owner alone without a party). */
	private static Result onParty(Player me, Player owner, AiPowers.Call call)
	{
		final List<Player> members = owner.isInParty() && (owner.getParty() != null) ? new ArrayList<>(owner.getParty().getMembers()) : List.of(owner);
		int done = 0;
		int tried = 0;
		final StringBuilder say = new StringBuilder();
		for (Player member : members)
		{
			if (!fits(member, call.power().who()))
			{
				continue;
			}
			tried++;
			final Result r = one(me, owner, call, member);
			if (r.ok())
			{
				done++;
			}
			if (say.length() < 300)
			{
				say.append(say.length() == 0 ? "" : "; ").append(r.say());
			}
		}
		if (tried == 0)
		{
			return fail("в пати хозяина некого");
		}
		return new Result(done > 0, "пати: вышло " + done + " из " + tried + " — " + say);
	}

	/** An {@code admin:} power: the template filled, the command run, its outcome checked by the command word. */
	private static Result admin(Player me, AiPowers.Call call, WorldObject target)
	{
		final String full = AiPowers.normalizeCommand(expand(call.power().runBody(), call, target));
		if (AiPowers.denied(full))
		{
			return fail("команда «" + AiPowers.head(full) + "» запрещена навсегда");
		}
		if (call.power().verb().equals(AiPowers.GM_VERB) && (AiPowersCheck.viaPower(full) != null))
		{
			return fail("для «" + AiPowers.head(full) + "» есть своя сила: " + AiPowersCheck.viaPower(full));
		}
		final String[] args = full.split(" ");
		switch (AiPowers.head(full))
		{
			case "admin_give_item_target":
			{
				return giveItem(me, target, number(args, 1, -1), number(args, 2, 1), full);
			}
			case "admin_set_level":
			{
				final Player to = player(target);
				if (to == null)
				{
					return fail("уровень ставится только игроку");
				}
				final int want = number(args, 1, -1);
				final String error = invoke(me, to, full);
				if (error != null)
				{
					return fail(error);
				}
				return to.getLevel() == want ? ok("у " + to.getName() + " теперь " + to.getLevel() + " уровень") : fail("уровень " + to.getName() + " не сменился — " + to.getLevel());
			}
			case "admin_add_exp_sp":
			{
				final Player to = player(target);
				if (to == null)
				{
					return fail("опыт и SP даются только игроку");
				}
				final long exp0 = to.getExp();
				final long sp0 = to.getSp();
				final String error = invoke(me, to, full);
				if (error != null)
				{
					return fail(error);
				}
				final long exp = to.getExp() - exp0;
				final long sp = to.getSp() - sp0;
				final boolean wantExp = number(args, 1, 0) > 0;
				final boolean wantSp = number(args, 2, 0) > 0;
				if ((wantExp && (exp <= 0)) || (wantSp && (sp <= 0)))
				{
					return fail("опыт / SP у " + to.getName() + " не прибавились (предел?)");
				}
				return ok(to.getName() + ": опыта +" + exp + ", SP +" + sp + ", уровень " + to.getLevel());
			}
			case "admin_setclass":
			{
				final Player to = player(target);
				if (to == null)
				{
					return fail("класс меняется только игроку");
				}
				final int want = number(args, 1, -1);
				if (to.getPlayerClass().getId() == want)
				{
					return ok("у " + to.getName() + " уже этот класс");
				}
				final String error = invoke(me, to, full);
				if (error != null)
				{
					return fail(error);
				}
				return to.getPlayerClass().getId() == want ? ok(to.getName() + " теперь " + className(want)) : fail("класс " + to.getName() + " не сменился");
			}
			case "admin_setsex":
			{
				final Player to = player(target);
				if (to == null)
				{
					return fail("пол меняется только игроку");
				}
				final boolean female = to.getAppearance().isFemale();
				final String error = invoke(me, to, full);
				if (error != null)
				{
					return fail(error);
				}
				return to.getAppearance().isFemale() != female ? ok(to.getName() + " теперь " + (to.getAppearance().isFemale() ? "женского" : "мужского") + " пола") : fail("пол " + to.getName() + " не сменился");
			}
			case "admin_setkarma":
			{
				final Player to = player(target);
				if (to == null)
				{
					return fail("карма ставится только игроку");
				}
				final int want = number(args, 1, -1);
				final String error = invoke(me, to, full);
				if (error != null)
				{
					return fail(error);
				}
				return to.getKarma() == want ? ok("у " + to.getName() + " карма " + to.getKarma()) : fail("карма " + to.getName() + " не сменилась — " + to.getKarma());
			}
			case "admin_setnoble":
			case "admin_sethero":
			{
				final Player to = player(target);
				if (to == null)
				{
					return fail("это ставится только игроку");
				}
				final boolean noble = AiPowers.head(full).equals("admin_setnoble");
				final String what = noble ? "дворянство" : "геройство";
				final boolean before = noble ? to.isNoble() : to.isHero();
				final Boolean want = "on".equals(call.text()) ? Boolean.TRUE : ("off".equals(call.text()) ? Boolean.FALSE : null);
				if ((want != null) && (want == before))
				{
					return ok(what + " у " + to.getName() + " уже " + (before ? "есть" : "снято"));
				}
				final String error = invoke(me, to, full); // The command toggles.
				if (error != null)
				{
					return fail(error);
				}
				final boolean after = noble ? to.isNoble() : to.isHero();
				return after != before ? ok(what + " у " + to.getName() + (after ? " есть" : " снято")) : fail(what + " у " + to.getName() + " не сменилось");
			}
			case "admin_heal":
			{
				final Creature c = creature(target);
				if (c == null)
				{
					return fail("исцелить можно только живое существо");
				}
				final String error = invoke(me, c, full);
				if (error != null)
				{
					return fail(error);
				}
				return c.getCurrentHp() >= (c.getMaxHp() - 1) ? ok(c.getName() + " исцелён(а) полностью") : fail(c.getName() + " не исцелился(ась)");
			}
			case "admin_res":
			{
				final Creature c = creature(target);
				if (c == null)
				{
					return fail("воскресить можно только существо");
				}
				if (!c.isDead())
				{
					return fail(c.getName() + " и так жив(а)");
				}
				final String error = invoke(me, c, full);
				if (error != null)
				{
					return fail(error);
				}
				return !c.isDead() ? ok(c.getName() + " воскрес(ла)") : fail(c.getName() + " не воскрес(ла)");
			}
			case "admin_announce":
			case "admin_announce_crit":
			case "admin_announce_screen":
			{
				final String error = invoke(me, null, full);
				return error != null ? fail(error) : ok("объявление отправлено всем в игре");
			}
			case "admin_atmosphere":
			{
				final String error = invoke(me, null, full);
				return error != null ? fail(error) : ok("небо сменилось у всех в игре: " + (args.length > 2 ? args[2] : "?"));
			}
			case "admin_earthquake":
			{
				final String error = invoke(me, null, full);
				return error != null ? fail(error) : ok("земля трясётся вокруг меня");
			}
			default:
			{
				final String error = invoke(me, target, full);
				return error != null ? fail(error) : ok("команда " + AiPowers.head(full) + " выполнена; что вышло, кодом не проверить");
			}
		}
	}

	/** Creates items for a player by the GM command; the bag is counted before and after. */
	static Result giveItem(Player me, WorldObject target, int itemId, int count, String full)
	{
		final Player to = player(target);
		if (to == null)
		{
			return fail("вещи создаются только игроку");
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		if (template == null)
		{
			return fail("вещи " + itemId + " нет на сервере");
		}
		if (count < 1)
		{
			return fail("сколько создать — не меньше 1");
		}
		if (!template.isStackable() && (count > MAX_NON_STACKABLE))
		{
			return fail(template.getName() + " не складывается — не больше " + MAX_NON_STACKABLE + " за раз");
		}
		final int before = to.getInventory().getInventoryItemCount(itemId, -1);
		if (template.isStackable() && (((long) before + count) > Integer.MAX_VALUE))
		{
			return fail("у " + to.getName() + " столько " + template.getName() + " не поместится");
		}
		final String error = invoke(me, to, full);
		if (error != null)
		{
			return fail(error);
		}
		final int got = to.getInventory().getInventoryItemCount(itemId, -1) - before;
		if (got >= count)
		{
			return ok("у " + to.getName() + " стало на " + got + " больше: " + template.getName());
		}
		return got > 0 ? new Result(false, "вышло только " + got + " из " + count + ": " + template.getName()) : fail(template.getName() + " у " + to.getName() + " не появилось");
	}

	// ---------------------------------------------------------------- helpers

	/**
	 * Calls the handler of a GM command synchronously with the companion as the acting player; her target is set for the call and given
	 * back. Her access level is not touched (the dispatcher that checks it is not used).
	 * @return {@code null}, or why it could not run
	 */
	static String invoke(Player me, WorldObject target, String command)
	{
		final String full = AiPowers.normalizeCommand(command);
		if (AiPowers.denied(full))
		{
			return "команда «" + AiPowers.head(full) + "» запрещена навсегда";
		}
		final IAdminCommandHandler handler = AdminCommandHandler.getInstance().getHandler(full);
		if (handler == null)
		{
			return "команды ГМа «" + AiPowers.head(full) + "» нет на сервере";
		}
		final WorldObject before = me.getTarget();
		try
		{
			me.setTarget(target);
			if ((target != null) && (me.getTarget() != target))
			{
				return "не могу навести цель на " + target.getName();
			}
			handler.onCommand(full, me);
			return null;
		}
		finally
		{
			me.setTarget(before);
		}
	}

	/**
	 * The one a power acts on: the owner, the companion herself, a name (a player in the game; an NPC near the owner), or the owner's
	 * target, else the owner. «пати» is not one: {@link #onParty}.
	 */
	private static Resolved resolve(Player owner, Player me, AiPowers.Who who, String kind)
	{
		if (kind.equals("none"))
		{
			return new Resolved(null, null);
		}
		final AiPowers.Who w = (who == null) || (who.kind() == AiPowers.WhoKind.NONE) ? AiPowers.whoOf("", "target") : who;
		WorldObject o;
		switch (w.kind())
		{
			case OWNER:
			{
				o = owner;
				break;
			}
			case SELF:
			{
				if (me == null)
				{
					return new Resolved(null, "спутницы нет в игре");
				}
				o = me;
				break;
			}
			case PARTY:
			{
				return new Resolved(null, "«пати» — не один персонаж");
			}
			case NAMED:
			{
				o = byName(owner, w.name(), kind);
				if (o == null)
				{
					return new Resolved(null, "не нашла «" + w.name() + "» в игре" + (kind.equals("npc") ? " рядом с хозяином" : ""));
				}
				break;
			}
			default:
			{
				final WorldObject t = owner.getTarget();
				if ((t != null) && fits(t, kind))
				{
					o = t;
				}
				else if (kind.equals("player") || kind.equals("creature"))
				{
					o = owner;
				}
				else
				{
					return new Resolved(null, "у хозяина нет подходящей цели — выбери " + (kind.equals("bot") ? "бота" : "NPC или моба"));
				}
				break;
			}
		}
		return fits(o, kind) ? new Resolved(o, null) : new Resolved(null, "«" + o.getName() + "» не подходит: нужен " + kindName(kind));
	}

	/** The NPC shown in the question of a dangerous call, by its object id: gone from the world or dead - refused, never another one. */
	private static Resolved shownOne(int objectId, String kind)
	{
		final WorldObject o = World.findObject(objectId);
		if ((o == null) || !o.isSpawned() || (o.isCreature() && o.asCreature().isDead()))
		{
			return new Resolved(null, "цель исчезла — её больше нет в мире или она мертва");
		}
		return fits(o, kind) ? new Resolved(o, null) : new Resolved(null, "«" + o.getName() + "» не подходит: нужен " + kindName(kind));
	}

	private static WorldObject byName(Player owner, String name, String kind)
	{
		final Player p = World.getPlayer(name);
		if ((p != null) && fits(p, kind))
		{
			return p;
		}
		if (!kind.equals("npc") && !kind.equals("creature"))
		{
			return null;
		}
		final String n = AiKb.norm(name);
		if (kind.equals("creature"))
		{
			// ADR-0097 (22.12 run: «бафни Kat the Cat» - not found): a pet or a servitor is a playable, not an Npc - the owner's own first.
			Summon pet = null;
			for (Summon s : World.getVisibleObjectsInRange(owner, Summon.class, NPC_SEARCH))
			{
				if ((s.getName() != null) && !s.isDead() && (s.getName().equalsIgnoreCase(name) || AiKb.norm(s.getName()).equals(n)) && ((pet == null) || (s.getOwner() == owner)))
				{
					pet = s;
				}
			}
			if (pet != null)
			{
				return pet;
			}
		}
		Npc best = null;
		for (Npc npc : World.getVisibleObjectsInRange(owner, Npc.class, NPC_SEARCH))
		{
			if ((npc.getName() != null) && (npc.getName().equalsIgnoreCase(name) || AiKb.norm(npc.getName()).equals(n)) && ((best == null) || (owner.calculateDistance2D(npc) < owner.calculateDistance2D(best))))
			{
				best = npc;
			}
		}
		return best;
	}

	private static boolean fits(WorldObject o, String kind)
	{
		if (o == null)
		{
			return false;
		}
		return switch (kind)
		{
			case "player" -> o.isPlayer();
			case "creature" -> o.isCreature();
			case "npc" -> o.isNpc() && !o.isPlayable();
			case "bot" -> o.isPlayer() && AiBotManager.getInstance().isBot(o.asPlayer());
			default -> false;
		};
	}

	private static String kindName(String kind)
	{
		return switch (kind)
		{
			case "player" -> "игрок";
			case "npc" -> "NPC или моб";
			case "bot" -> "бот";
			default -> "живое существо";
		};
	}

	static Player player(WorldObject o)
	{
		return (o != null) && o.isPlayer() ? o.asPlayer() : null;
	}

	static Creature creature(WorldObject o)
	{
		return (o != null) && o.isCreature() ? o.asCreature() : null;
	}

	/** The template with {id}, {n}, {text}, {name}. */
	private static String expand(String template, AiPowers.Call call, WorldObject target)
	{
		return template.replace("{id}", String.valueOf(call.id())).replace("{n}", String.valueOf(call.count())).replace("{text}", call.text() == null ? "" : call.text()).replace("{name}", target == null ? "" : target.getName());
	}

	/** The argument {@code index} of a command as a number, or {@code otherwise} when it is not there / not a number. */
	private static int number(String[] args, int index, int otherwise)
	{
		if (index >= args.length)
		{
			return otherwise;
		}
		try
		{
			return Integer.parseInt(args[index]);
		}
		catch (NumberFormatException e)
		{
			return otherwise;
		}
	}

	private static String className(int id)
	{
		for (AiPowers.ClassInfo c : classes())
		{
			if (c.id() == id)
			{
				return c.name();
			}
		}
		return "класс " + id;
	}

	static Result ok(String say)
	{
		return new Result(true, say);
	}

	static Result fail(String say)
	{
		return new Result(false, say);
	}
}
