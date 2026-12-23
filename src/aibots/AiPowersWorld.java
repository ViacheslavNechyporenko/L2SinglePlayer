/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Storyteller powers (ADR-0037, section 7), the builtin powers: adena, the buffer's set, teleport, summon / unsummon, remove, kill and
 * kill around (a death without a killer), server events - direct core calls; the service (recruit, dismiss, order, say_as - a bot by its code phrases whispered in the
 * owner's name, an NPC through AiPuppet); and the register of what the companions summoned. Split from AiPowersBody by size.
 * Body file: core calls allowed.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.SchemeBufferTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.holders.npc.BuffSkillHolder;
import org.l2jmobius.gameserver.entity.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.entity.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.entity.itemcontainer.Inventory;
import org.l2jmobius.gameserver.entity.spawns.Spawn;
import org.l2jmobius.gameserver.managers.ScriptManager;
import org.l2jmobius.gameserver.mechanics.script.Event;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * The {@code builtin:} powers (AiPowersBody#execute sends them here with the resolved target). The summoned are one spawn each, never
 * respawned and never written to the spawn files; players and bots are never removed or killed here.
 */
final class AiPowersWorld
{
	private static final Logger LOGGER = Logger.getLogger(AiPowersWorld.class.getName());
	/** The summoned appear on rings around the owner: the first radius and the step between rings, game units; 6 per ring. */
	private static final int RING_MIN = 80;
	private static final int RING_STEP = 50;
	private static final int PER_RING = 6;
	/** A teleported player is "there" this near the point, game units. */
	private static final int ARRIVED = 500;
	/** The longest order or line said for the owner ("order", "say_as"), characters. */
	static final int ORDER_MAX = 60;
	/** The code phrases whispered to a bot in the owner's name: AiCompanion.phrase reads them as SERVE and RELEASE (tools\powers_test). */
	static final String SERVE_LINE = "valar morghulis";
	static final String RELEASE_LINE = "live long and prosper";
	/** The buffer's sets: the category types of dist/game/data/SchemeBufferSkills.xml used by the Scheme Buffer 50008 "autobuff". */
	private static final String MAGE_SET = "MAGE_GROUP";
	private static final String FIGHTER_SET = "FIGHTER_GROUP";

	private record Summoned(Npc npc, String by)
	{
	}

	/** What the companions summoned: NPC object id -> the NPC and the companion's name. */
	private static final Map<Integer, Summoned> SUMMONED = new ConcurrentHashMap<>();

	private AiPowersWorld()
	{
	}

	/** Everything the companions summoned that is still in the world (the dead and the gone are dropped from the register). */
	static List<Npc> spawned()
	{
		return spawned(null);
	}

	/** What the named companion summoned ({@code null} - all companions), alive and in the world. */
	static List<Npc> spawned(String by)
	{
		final List<Npc> out = new ArrayList<>();
		final Iterator<Summoned> it = SUMMONED.values().iterator();
		while (it.hasNext())
		{
			final Summoned s = it.next();
			if (s.npc().isDead() || !s.npc().isSpawned())
			{
				it.remove();
			}
			else if ((by == null) || s.by().equalsIgnoreCase(by))
			{
				out.add(s.npc());
			}
		}
		return out;
	}

	/** Names of the loaded server events (scripts extending Event; the name is the class's simple name). */
	static List<String> eventNames()
	{
		final List<String> out = new ArrayList<>();
		for (Quest q : ScriptManager.getInstance().getScripts().values())
		{
			if (q instanceof Event)
			{
				out.add(q.getName());
			}
		}
		return out;
	}

	/** A {@code builtin:} power. */
	static AiPowersBody.Result builtin(Player me, Player owner, AiPowers.Call call, WorldObject target)
	{
		final String name = call.power().runBody();
		switch (name)
		{
			case "adena":
			{
				return AiPowersBody.giveItem(me, target, Inventory.ADENA_ID, call.count(), "admin_give_item_target " + Inventory.ADENA_ID + " " + call.count());
			}
			case "buff":
			{
				return buff(me, AiPowersBody.creature(target));
			}
			case "teleport":
			{
				return teleport(owner, AiPowersBody.player(target), call);
			}
			case "summon":
			{
				return summon(me, owner, call);
			}
			case "unsummon":
			{
				return unsummon(me, call.text());
			}
			case "remove":
			{
				return remove(target);
			}
			case "kill":
			{
				final Creature c = AiPowersBody.creature(target);
				final String why = slay(c);
				return why == null ? AiPowersBody.ok(c.getName() + " убит") : AiPowersBody.fail(why);
			}
			case "killnear":
			{
				return killNear(owner, call.count());
			}
			case "recruit":
			{
				return recruit(owner, target);
			}
			case "dismiss":
			{
				return dismiss(owner, target);
			}
			case "order":
			{
				return order(owner, target, call.text());
			}
			case "say_as":
			{
				return sayAs(owner, target, call.text());
			}
			case "signs":
			{
				// ADR-0097: the same path as the button of the settings page (ADR-0086) - the core's own period changes, hook H9.
				final String why = AiSigns.openRegistration("power of " + owner.getName());
				return why == null ? AiPowersBody.ok("запись Семи Печатей открыта: идёт неделя состязания, жрецы записывают, катакомбы и некрополи пускают записавшихся") : AiPowersBody.fail(why);
			}
			case "event_start":
			case "event_stop":
			{
				final Quest q = ScriptManager.getInstance().getScript(call.text());
				if (!(q instanceof Event event))
				{
					return AiPowersBody.fail("события " + call.text() + " нет на сервере");
				}
				if (name.equals("event_start"))
				{
					return event.eventStart(me) ? AiPowersBody.ok("событие " + call.text() + " запущено") : AiPowersBody.fail("событие " + call.text() + " не запустилось (уже идёт?)");
				}
				return event.eventStop() ? AiPowersBody.ok("событие " + call.text() + " остановлено") : AiPowersBody.fail("событие " + call.text() + " не остановилось (не идёт?)");
			}
			default:
			{
				return AiPowersBody.fail("неизвестная встроенная сила " + name);
			}
		}
	}

	/** The Scheme Buffer's own set by the target's type (mage / fighter), cast by the companion. */
	private static AiPowersBody.Result buff(Player me, Creature c)
	{
		if (c == null)
		{
			return AiPowersBody.fail("бафать можно только существо");
		}
		if (c.isDead())
		{
			return AiPowersBody.fail(c.getName() + " мёртв(а)");
		}
		final boolean mage = c.isPlayer() && c.asPlayer().isMageClass();
		final String set = mage ? MAGE_SET : FIGHTER_SET;
		final SchemeBufferTable table = SchemeBufferTable.getInstance();
		final List<Integer> ids = table.getSkillsIdsByType(set);
		if (ids.isEmpty())
		{
			return AiPowersBody.fail("у баффера нет набора " + set);
		}
		int total = 0;
		int on = 0;
		for (int id : ids)
		{
			final BuffSkillHolder holder = table.getAvailableBuff(set, id);
			final Skill skill = holder == null ? null : SkillData.getInstance().getSkill(id, holder.getLevel());
			if (skill == null)
			{
				continue;
			}
			total++;
			skill.applyEffects(me, c);
			if (c.isAffectedBySkill(id))
			{
				on++;
			}
		}
		return on > 0 ? AiPowersBody.ok(c.getName() + ": наложено " + on + " из " + total + " бафов (набор " + (mage ? "мага" : "бойца") + ")") : AiPowersBody.fail("бафы на " + c.getName() + " не легли");
	}

	/** A bot jumps (AiBot.jumpTo), a live player is teleported; the height is the ground of the geodata. */
	private static AiPowersBody.Result teleport(Player owner, Player to, AiPowers.Call call)
	{
		if (to == null)
		{
			return AiPowersBody.fail("телепортировать можно только игрока или бота");
		}
		final int x;
		final int y;
		final int z;
		final String where;
		if (AiPowers.TO_OWNER.equals(call.text()))
		{
			x = owner.getX();
			y = owner.getY();
			z = owner.getZ();
			where = owner.getName();
		}
		else if (call.at() != null)
		{
			x = call.at().x();
			y = call.at().y();
			z = call.at().z();
			where = call.at().name();
		}
		else
		{
			return AiPowersBody.fail("не знаю, куда");
		}
		final Location loc = new Location(x, y, AiMove.groundZ(x, y, z));
		if (AiBotManager.getInstance().isBot(to))
		{
			final AiBot bot = AiBotManager.getInstance().getBot(to.getName());
			if ((bot == null) || !bot.jumpTo(loc, "power teleport"))
			{
				return AiPowersBody.fail(to.getName() + " сейчас не может прыгнуть (мёртв, уже в телепорте или бежит)");
			}
		}
		else
		{
			to.teleToLocation(loc);
		}
		if (to.calculateDistance2D(loc) <= ARRIVED)
		{
			return AiPowersBody.ok(to.getName() + " теперь у " + where);
		}
		return to.isTeleporting() ? AiPowersBody.ok(to.getName() + " в пути к " + where + " — телепорт начат") : AiPowersBody.fail(to.getName() + " не переместился");
	}

	/**
	 * NPCs from the template around the owner, one spawn each, never respawned, never written to the spawn files. An epic with a double
	 * comes as its incarnation (AiPuppet); the template of a real epic is never spawned.
	 */
	private static AiPowersBody.Result summon(Player me, Player owner, AiPowers.Call call)
	{
		final NpcTemplate template = NpcData.getInstance().getTemplate(call.id());
		if (template == null)
		{
			return AiPowersBody.fail("NPC " + call.id() + " нет на сервере");
		}
		if (AiPuppet.epicDouble(call.id()) > 0)
		{
			// ADR-0038: the epic comes as its double, a puppet in the owner's service (not in the register of the summoned: it goes with the service).
			final String why = AiPuppet.incarnate(owner, call.id());
			return (why == null) ? AiPowersBody.ok("Воплощение " + template.getName() + " явилось к " + owner.getName() + " и служит ему") : AiPowersBody.fail(template.getName() + ": " + why);
		}
		if (template.isType(AiPowersCheck.GRAND_BOSS))
		{
			return AiPowersBody.fail(template.getName() + ": " + AiPowersCheck.EPIC_REFUSED); // ADR-0037: the epic's script keeps its state in the base.
		}
		if (template.isType("RaidBoss") && (call.count() > 1))
		{
			return AiPowersBody.fail(template.getName() + " — босс, призвать можно только одного");
		}
		final int want = Math.max(1, call.count());
		int made = 0;
		for (int i = 0; i < want; i++)
		{
			final int ring = i / PER_RING;
			final double angle = ((2 * Math.PI * (i % PER_RING)) / PER_RING) + (ring * 0.5);
			final int radius = RING_MIN + (ring * RING_STEP);
			final int x = owner.getX() + (int) (Math.cos(angle) * radius);
			final int y = owner.getY() + (int) (Math.sin(angle) * radius);
			try
			{
				final Spawn spawn = new Spawn(template);
				spawn.setXYZ(x, y, AiMove.groundZ(x, y, owner.getZ()));
				spawn.setAmount(1);
				spawn.setHeading(owner.getHeading());
				spawn.setInstanceId(owner.getInstanceId());
				spawn.init();
				spawn.stopRespawn();
				final Npc npc = spawn.getLastSpawn();
				if ((npc != null) && npc.isSpawned())
				{
					SUMMONED.put(npc.getObjectId(), new Summoned(npc, me.getName()));
					made++;
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiPowersWorld: cannot summon " + template.getName() + " (" + template.getType() + ")", e);
				return made > 0 ? new AiPowersBody.Result(false, "появилось только " + made + " из " + want + ": " + template.getName()) : AiPowersBody.fail(template.getName() + " призвать нельзя (" + template.getType() + ")");
			}
		}
		if (made == want)
		{
			return AiPowersBody.ok("рядом с " + owner.getName() + " появилось: " + template.getName() + (want > 1 ? " × " + made : ""));
		}
		return made > 0 ? new AiPowersBody.Result(false, "появилось только " + made + " из " + want + ": " + template.getName()) : AiPowersBody.fail(template.getName() + " не появился");
	}

	/** Takes away what this companion summoned: all, or those whose name has the text. */
	private static AiPowersBody.Result unsummon(Player me, String filter)
	{
		final String f = filter == null ? "" : AiKb.norm(filter);
		int removed = 0;
		for (Npc npc : spawned(me.getName()))
		{
			if (!f.isEmpty() && !AiKb.norm(npc.getName()).contains(f))
			{
				continue;
			}
			final Spawn spawn = npc.getSpawn();
			if (spawn != null)
			{
				spawn.stopRespawn();
			}
			npc.deleteMe();
			SUMMONED.remove(npc.getObjectId());
			removed++;
		}
		if (removed == 0)
		{
			return AiPowersBody.fail("призванных мной" + (f.isEmpty() ? "" : " по имени «" + filter + "»") + " нет");
		}
		return AiPowersBody.ok("убрала призванных: " + removed);
	}

	/** Removes a non-playable NPC from the world until the server restarts: no respawn, the spawn files untouched. */
	private static AiPowersBody.Result remove(WorldObject target)
	{
		if ((target == null) || !target.isNpc() || target.isPlayable())
		{
			return AiPowersBody.fail("убрать можно только NPC или моба — не игроков и не ботов");
		}
		final Npc npc = target.asNpc();
		final Spawn spawn = npc.getSpawn();
		if (spawn != null)
		{
			spawn.stopRespawn();
		}
		npc.deleteMe();
		SUMMONED.remove(npc.getObjectId());
		return !npc.isSpawned() ? AiPowersBody.ok(npc.getName() + " убран(а) из мира до перезапуска сервера") : AiPowersBody.fail(npc.getName() + " остался в мире");
	}

	// ---------------------------------------------------------------- the service: a bot by its code phrases, an NPC by AiPuppet

	/** A bot of the world (not a live player), or {@code null}. */
	private static Player bot(WorldObject target)
	{
		final Player p = AiPowersBody.player(target);
		return (p != null) && AiBotManager.getInstance().isBot(p) ? p : null;
	}

	/** An NPC or a monster (not a player, a bot or a summon), or {@code null}. */
	private static Npc npc(WorldObject target)
	{
		return (target != null) && target.isNpc() && !target.isPlayable() ? target.asNpc() : null;
	}

	private static boolean servesOwner(Player bot, Player owner)
	{
		return AiCompanion.serving(bot.getName()) && owner.getName().equalsIgnoreCase(AiCompanion.owner(bot.getName()));
	}

	/** The text of an order or of a line said for the owner: 1 to {@value #ORDER_MAX} characters, else {@code null}. */
	private static String shortText(String text)
	{
		final String t = text == null ? "" : text.trim();
		return t.isEmpty() || (t.length() > ORDER_MAX) ? null : t;
	}

	/** «Позови его с нами»: a bot hears the serve phrase whispered by the owner; an NPC or a monster becomes his puppet. */
	private static AiPowersBody.Result recruit(Player owner, WorldObject target)
	{
		final Player bot = bot(target);
		if (bot != null)
		{
			if (servesOwner(bot, owner))
			{
				return AiPowersBody.ok(bot.getName() + " уже служит " + owner.getName());
			}
			AiBotManager.getInstance().heard(owner, ChatType.WHISPER, bot, SERVE_LINE);
			return servesOwner(bot, owner) ? AiPowersBody.ok(bot.getName() + " теперь служит " + owner.getName()) : AiPowersBody.fail(bot.getName() + " не пошёл на службу — его ответ у " + owner.getName() + " в личке");
		}
		final Npc npc = npc(target);
		if (npc == null)
		{
			return AiPowersBody.fail("позвать можно бота, NPC или моба — пусть хозяин выберет его целью или назовёт ник бота");
		}
		final String why = AiPuppet.take(owner, npc);
		return why == null ? AiPowersBody.ok(npc.getName() + " теперь служит " + owner.getName()) : AiPowersBody.fail(npc.getName() + ": " + why);
	}

	/** «Отпусти»: a bot hears the release phrase whispered by the owner; a puppet goes home; the owner himself (an empty target) - all his puppets. */
	private static AiPowersBody.Result dismiss(Player owner, WorldObject target)
	{
		if (target == owner)
		{
			final int gone = AiPuppet.releaseAll(owner.getName());
			return gone > 0 ? AiPowersBody.ok("ушли домой оживлённые " + owner.getName() + ": " + gone) : AiPowersBody.fail("у " + owner.getName() + " нет оживлённых");
		}
		final Player bot = bot(target);
		if (bot != null)
		{
			if (!servesOwner(bot, owner))
			{
				return AiPowersBody.fail(bot.getName() + " не служит " + owner.getName());
			}
			AiBotManager.getInstance().heard(owner, ChatType.WHISPER, bot, RELEASE_LINE);
			return !servesOwner(bot, owner) ? AiPowersBody.ok(bot.getName() + " свободен от службы") : AiPowersBody.fail(bot.getName() + " остался на службе");
		}
		final Npc npc = npc(target);
		if (npc == null)
		{
			return AiPowersBody.fail("отпустить можно бота на службе или оживлённого NPC; пусто — всех оживлённых хозяина");
		}
		return AiPuppet.release(owner.getName(), npc.getName()) ? AiPowersBody.ok(npc.getName() + " отпущен домой") : AiPowersBody.fail(npc.getName() + " не служит " + owner.getName());
	}

	/** «Прикажи»: a bot serving the owner hears the order whispered by him; his puppet (or an NPC summoned for him) carries it out. */
	private static AiPowersBody.Result order(Player owner, WorldObject target, String text)
	{
		final String said = shortText(text);
		if (said == null)
		{
			return AiPowersBody.fail("приказ — от 1 до " + ORDER_MAX + " знаков, сократи");
		}
		final Player bot = bot(target);
		if (bot != null)
		{
			if (!servesOwner(bot, owner))
			{
				return AiPowersBody.fail(bot.getName() + " не служит " + owner.getName() + " — он мне не подчиняется");
			}
			if (AiPowersCheck.ownerOnly(said, bot.getName()))
			{
				return AiPowersBody.fail("кодовые слова и согласие " + owner.getName() + " говорит сам — я их не передаю");
			}
			AiCompanion.relay(bot.getName(), said); // ADR-0037: a relayed order opens no powers to the bot that hears it.
			AiBotManager.getInstance().heard(owner, ChatType.WHISPER, bot, said);
			return AiPowersBody.ok(bot.getName() + " получил приказ: «" + said + "»");
		}
		final Npc npc = npc(target);
		if (npc == null)
		{
			return AiPowersBody.fail("приказать можно боту на службе у хозяина или его оживлённому NPC");
		}
		final AiPuppet.Done done = AiPuppet.order(owner, npc.getName(), said);
		return done.done() ? AiPowersBody.ok(done.say()) : AiPowersBody.fail(done.say());
	}

	/** «Пусть скажет»: the owner's puppet says the line aloud. */
	private static AiPowersBody.Result sayAs(Player owner, WorldObject target, String text)
	{
		final String said = shortText(text);
		if (said == null)
		{
			return AiPowersBody.fail("сказать можно от 1 до " + ORDER_MAX + " знаков, сократи");
		}
		final Npc npc = npc(target);
		if (npc == null)
		{
			return AiPowersBody.fail("сказать за другого может только оживлённый NPC хозяина");
		}
		return AiPuppet.say(owner.getName(), npc.getName(), said) ? AiPowersBody.ok(npc.getName() + " сказал: «" + said + "»") : AiPowersBody.fail(npc.getName() + " не служит " + owner.getName() + " — сначала позови его с нами");
	}

	/**
	 * Every monster alive within the radius of the owner, each by {@link #slay} (players and bots are never touched); the animated ones
	 * of anybody (AiPuppet) and the epic bosses are left alone.
	 */
	private static AiPowersBody.Result killNear(Player owner, int radius)
	{
		final List<Npc> mobs = new ArrayList<>();
		for (Npc npc : World.getVisibleObjectsInRange(owner, Npc.class, radius))
		{
			if (npc.isMonster() && !npc.isPlayable() && !npc.isDead() && !(npc instanceof GrandBoss) && (AiPuppet.ownerOf(npc.getObjectId()) == null))
			{
				mobs.add(npc);
			}
		}
		if (mobs.isEmpty())
		{
			return AiPowersBody.fail("вокруг " + owner.getName() + " нет живых мобов в радиусе " + radius);
		}
		int killed = 0;
		for (Npc mob : mobs)
		{
			if (slay(mob) == null)
			{
				killed++;
			}
		}
		return killed > 0 ? AiPowersBody.ok("убито мобов: " + killed + " из " + mobs.size() + " в радиусе " + radius) : AiPowersBody.fail("ни один из " + mobs.size() + " мобов не убит");
	}

	/**
	 * A death without a killer (ADR-0037): {@code Creature#doDie(null)} - the companion gets no experience, SP, drop or raid points for
	 * the blow (the GM kill command dealt the damage as hers); the reward goes only to who hurt the monster before
	 * ({@code Attackable#calculateRewards}: the main damage dealer). {@code doDie} does not look at invulnerability. A player, a bot, a
	 * summon, an NPC that is not attackable and an epic boss (its script writes its death into the base only for a killer) - refused.
	 * @return {@code null} - dead now (checked: {@code isDead}), or why not
	 */
	private static String slay(Creature c)
	{
		if ((c == null) || c.isPlayable() || !c.isAttackable())
		{
			return "убивать силой можно только мобов — не игроков и не ботов";
		}
		if (c instanceof GrandBoss)
		{
			return c.getName() + ": " + AiPowersCheck.EPIC_REFUSED;
		}
		if (c.isDead())
		{
			return c.getName() + " уже мёртв";
		}
		c.doDie(null);
		return c.isDead() ? null : c.getName() + " выжил";
	}
}
