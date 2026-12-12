/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Animated NPCs, the chat (ADR-0037, section 9; ADR-0038, sections 3 and 5): the lines of the owner to his puppets - "Valar Morghulis"
 * (an epic boss targeted - its double), a command by word, a free line to the local model that answers with a line and an act; the acts
 * carried out with every check of the sides; the refusals of an epic double. Body file: core calls allowed (NpcSay, the creatures around,
 * the social action of an NPC). Moved out of AiPuppet by its size; the other files of the module call only AiPuppet.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.Sex;
import org.l2jmobius.gameserver.entity.actor.instance.GrandBoss;
import org.l2jmobius.gameserver.network.enums.ChatType;

/**
 * One act for a word and for the model: {@link #perform} (follow, stand, come, home, hit the owner's target or the named one, the nearest,
 * all around, help on / off, guard the spot, go to the named one, a gesture, a line to another companion). A live player and the owner's
 * side are never hit ({@link AiPuppetTalk#attackRefusal}, the brain's side). An epic double rolls {@link AiPuppetActs#refuses} before an
 * order by word and before the model is asked ("go home" is always obeyed). The line of the owner reaches the model in Cyrillic
 * ({@link AiTranslit#read}); the commands are read from the line as it was said.
 */
final class AiPuppetChat
{
	private static final Logger LOGGER = Logger.getLogger(AiPuppetChat.class.getName());
	/** The social actions of an NPC's own random animation (RandomAnimationTaskManager: {@code Rnd.get(2, 3)}). */
	private static final int EMOTE_FIRST = 2;
	private static final int EMOTE_LAST = 3;
	/** One roll of an epic's refusal: of this many (AiPuppetActs.refuses takes a third). */
	private static final int REFUSE_ROLL = 300;

	/** NPC object id -> the talk (puppets and the NPCs summoned by a power). */
	private static final Map<Integer, AiPuppetTalk.Talk> TALKS = new ConcurrentHashMap<>();

	/** What came of an order: {@code done} - carried out; {@code line} - what the puppet said. */
	record Said(boolean done, String line)
	{
	}

	private AiPuppetChat()
	{
	}

	// ---------------------------------------------------------------- the chat

	/**
	 * AiBotManager chat of live players (before the companions' phrases): the general chat only. "Valar Morghulis" with an NPC targeted in
	 * the mode of powers - it is taken (an epic boss - its double comes); a release phrase - the addressed puppet goes home (none addressed:
	 * all his puppets, and the line goes on to the companions); a line to his puppet (targeted or named) or to an NPC summoned for him - a
	 * command or a talk.
	 * @return {@code true} = handled
	 */
	static boolean onChat(Player sender, ChatType type, Player target, String text)
	{
		if ((sender == null) || (text == null) || text.isBlank() || (type != ChatType.GENERAL) || (target != null) || AiBotManager.getInstance().isBot(sender))
		{
			return false;
		}
		try
		{
			return chat(sender, text);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: the line of " + sender.getName() + " failed: " + text, e);
			return false;
		}
	}

	private static boolean chat(Player sender, String text)
	{
		final WorldObject aim = sender.getTarget();
		final Npc npc = (aim instanceof Npc n) ? n : null;
		final var said = AiCompanion.phrase(text, (npc == null) ? null : npc.getName());
		if (said != null)
		{
			switch (said)
			{
				case SERVE:
				{
					return serve(sender, aim);
				}
				case RELEASE:
				case PLAIN_RELEASE:
				{
					final AiPuppet.Puppet p = addressed(sender, npc, text);
					if (p != null)
					{
						AiPuppet.letGo(p, "released by " + sender.getName());
						return true;
					}
					AiPuppet.releaseAll(sender.getName());
					return false; // The bots serving him hear the phrase too.
				}
				default:
				{
					return false; // The modes and the buff order are the companions' (the mode of powers off lets the puppets go by onPowersOff).
				}
			}
		}
		if (!AiCompanion.powers())
		{
			return false;
		}
		final AiPuppet.Puppet p = addressed(sender, npc, text);
		final Npc called = (p == null) ? summonedFor(sender, npc, text) : p.npc;
		if (called == null)
		{
			return false;
		}
		heard(called, p, sender, text);
		return true;
	}

	/** The line is addressed to a puppet of the sender or to an NPC summoned for him (no action). */
	static boolean claims(Player sender, String text)
	{
		if ((sender == null) || (text == null) || text.isBlank() || AiBotManager.getInstance().isBot(sender) || !AiCompanion.powers())
		{
			return false;
		}
		final Npc npc = (sender.getTarget() instanceof Npc n) ? n : null;
		return (addressed(sender, npc, text) != null) || (summonedFor(sender, npc, text) != null);
	}

	/** "Valar Morghulis": the target taken; an epic boss (a GrandBoss or one with a double in the map) - its double comes instead. */
	private static boolean serve(Player sender, WorldObject aim)
	{
		if (!AiCompanion.powers() || (aim == null))
		{
			return false;
		}
		if (!(aim instanceof Npc npc))
		{
			final String why = AiPuppet.refusal(aim);
			if (why != null)
			{
				tell(sender, why);
			}
			return why != null; // A player or a bot: the companions' phrase.
		}
		if ((npc instanceof GrandBoss) || (AiPuppet.epicDouble(npc.getId()) > 0))
		{
			final String why = AiPuppet.incarnate(sender, npc.getId());
			if (why != null)
			{
				tell(sender, npc.getName() + ": " + why);
			}
			return true;
		}
		final String why = AiPuppet.take(sender, npc);
		if (why != null)
		{
			tell(sender, npc.getName() + ": " + why);
			return true;
		}
		final AiPuppet.Puppet p = AiPuppet.puppet(npc.getObjectId());
		speak(npc, AiPuppetActs.line(((p == null) || (p.temper == null)) ? null : p.temper.serve(), AiPuppetTalk.serveLines(AiPuppetBrain.kindOf(npc)), Rnd.get(16)));
		return true;
	}

	/** A line to the NPC: a command (a summoned NPC is taken by the first one), else a talk. */
	private static void heard(Npc npc, AiPuppet.Puppet puppet, Player sender, String text)
	{
		final AiPuppetTalk.Parsed c = AiPuppetTalk.command(text);
		if (c == null)
		{
			converse(npc, puppet, sender, text);
			return;
		}
		talkOf(npc).add(sender.getName() + ": " + forModel(sender, npc, text));
		if ((puppet == null) && (c.command() == AiPuppetTalk.Command.HOME))
		{
			speak(npc, AiPuppetTalk.SAY_NO_HOME);
			return;
		}
		final String why = (puppet == null) ? AiPuppet.take(sender, npc) : null;
		final AiPuppet.Puppet p = (puppet == null) ? AiPuppet.puppet(npc.getObjectId()) : puppet;
		if (why != null)
		{
			tell(sender, npc.getName() + ": " + why);
		}
		else if (p != null)
		{
			obey(p, sender, c);
		}
	}

	/** Carries out a command of the owner (an epic double may refuse it). @return what the puppet said, and was it done */
	private static Said obey(AiPuppet.Puppet p, Player owner, AiPuppetTalk.Parsed c)
	{
		final Npc npc = p.npc;
		final AiPuppetActs.Act act = AiPuppetActs.of(c.command());
		final int roll = Rnd.get(REFUSE_ROLL);
		if ((c.command() == AiPuppetTalk.Command.SAY) ? AiPuppetActs.refuses(p.epic, roll) : AiPuppetActs.refuses(p.epic, act, roll))
		{
			final String no = refusal(p);
			speak(npc, no);
			AiPuppet.dbg(p, "REFUSED " + c.command() + " of " + owner.getName() + " (the epic's roll)");
			return new Said(false, no);
		}
		if (c.command() == AiPuppetTalk.Command.SAY)
		{
			speak(npc, c.rest());
			return new Said(true, c.rest());
		}
		if (act == AiPuppetActs.Act.HOME)
		{
			return new Said(true, AiPuppet.letGo(p, "sent home by " + owner.getName()));
		}
		final String no = perform(p, owner, act, "");
		if (no != null)
		{
			speak(npc, no);
			return new Said(false, no);
		}
		final String ack = AiPuppetActs.line((p.temper == null) ? null : p.temper.ack(), p.epic ? AiPuppetTalk.epicAcks() : List.of(AiPuppetTalk.ack(c.command())), Rnd.get(16));
		speak(npc, ack);
		AiPuppet.dbg(p, "ORDER " + c.command() + " from " + owner.getName());
		return new Said(true, ack);
	}

	/** The line of an epic double that refuses (its temper's, else the ready ones). */
	private static String refusal(AiPuppet.Puppet p)
	{
		return AiPuppetActs.line((p.temper == null) ? null : p.temper.refuse(), AiPuppetTalk.epicRefusals(), Rnd.get(16));
	}

	// ---------------------------------------------------------------- the acts

	/**
	 * Carries an act out ({@link AiPuppetActs.Act#HOME} - let go without a farewell: the caller said its line).
	 * @param name the name of the creature the act is about ("" - none: the owner's target)
	 * @return {@code null} - done, else the line said instead (why not)
	 */
	static String perform(AiPuppet.Puppet p, Player owner, AiPuppetActs.Act act, String name)
	{
		final Npc npc = p.npc;
		switch (act)
		{
			case FOLLOW:
			{
				p.set(AiPuppetTalk.Order.FOLLOW, null, null);
				break;
			}
			case STAY:
			{
				p.set(AiPuppetTalk.Order.STAY, null, here(npc));
				break;
			}
			case COME:
			{
				p.set(AiPuppetTalk.Order.STAY, null, here(owner));
				if (npc.isMovementDisabled())
				{
					npc.teleToLocation(owner, AiPuppetTalk.TELEPORT_OFFSET);
				}
				break;
			}
			case HOME:
			{
				AiPuppet.letGo(p, "sent home by " + owner.getName(), false);
				return null;
			}
			case ATTACK:
			{
				return attack(p, owner, name);
			}
			case ATTACK_NEAR:
			{
				return attackNear(p, owner);
			}
			case SKILL:
			{
				return skill(p, owner, name);
			}
			case MASS:
			{
				return AiPuppetSkills.castMass(p); // Only by the owner's word read by the code (AiPuppetActs.actOf never gives MASS).
			}
			case ATTACK_ALL:
			{
				final Creature first = AiPuppetBrain.pick(p, owner, null, AiPuppetTalk.ALL_RANGE, false);
				if (first == null)
				{
					return AiPuppetTalk.SAY_NO_ENEMY;
				}
				p.set(AiPuppetTalk.Order.ALL, first, null);
				break;
			}
			case ASSIST_ON:
			{
				p.assist = true;
				break;
			}
			case ASSIST_OFF:
			{
				p.assist = false;
				break;
			}
			case GUARD:
			{
				p.set(AiPuppetTalk.Order.GUARD, null, here(npc));
				break;
			}
			case GO_TO:
			{
				final Creature to = name.isEmpty() ? creature(owner.getTarget()) : named(npc, name);
				if ((to == null) || (to == npc))
				{
					return name.isEmpty() ? AiPuppetTalk.SAY_NO_PLACE : AiPuppetTalk.SAY_NOT_FOUND;
				}
				p.set(AiPuppetTalk.Order.STAY, null, here(to));
				break;
			}
			case EMOTE:
			{
				npc.onRandomAnimation(Rnd.get(EMOTE_FIRST, EMOTE_LAST));
				break;
			}
			case TALK_TO:
			{
				if (!AiBanter.request(owner.getName(), npc.getName(), name, ""))
				{
					return AiPuppetTalk.SAY_NO_PARTNER;
				}
				break;
			}
			default:
			{
				return null; // NONE.
			}
		}
		AiPuppet.dbg(p, "ACT " + act + (name.isEmpty() ? "" : " " + name) + " for " + owner.getName());
		return null;
	}

	/** Hit the named one, else the owner's target; nothing or the puppet itself targeted - the nearest stranger monster. */
	private static String attack(AiPuppet.Puppet p, Player owner, String name)
	{
		final Npc npc = p.npc;
		final Creature target = name.isEmpty() ? creature(owner.getTarget()) : named(npc, name);
		if (!name.isEmpty() && (target == null))
		{
			return AiPuppetTalk.SAY_NOT_FOUND;
		}
		if ((target == null) || (target == npc))
		{
			return attackNear(p, owner);
		}
		if (AiPuppetBrain.realEpic(target))
		{
			return AiPuppetTalk.SAY_REAL_EPIC;
		}
		final String refused = AiPuppetTalk.attackRefusal(false, false, target.isPlayable(), target.isDead(), AiPuppetBrain.ownerSide(p, target));
		if (refused != null)
		{
			return refused;
		}
		p.set(AiPuppetTalk.Order.ATTACK, target, null);
		AiPuppet.dbg(p, "the target of " + owner.getName() + ": " + target.getName());
		return null;
	}

	private static String attackNear(AiPuppet.Puppet p, Player owner)
	{
		final Creature near = AiPuppetBrain.pick(p, owner, null, AiPuppetTalk.NEAR_RANGE, false);
		if (near == null)
		{
			return AiPuppetTalk.SAY_NO_ENEMY;
		}
		p.set(AiPuppetTalk.Order.ATTACK, near, null);
		AiPuppet.dbg(p, "the nearest stranger: " + near.getName());
		return null;
	}

	/**
	 * "Hit with a skill" (ADR-0039): the template must have a strike on one target; the target - the named one, else the owner's target (not
	 * the puppet itself), else the one it fights now, else the nearest stranger monster; refused as a hit by hand is (a real epic, a player or
	 * a bot, the dead, the owner's side); then the order to hit it with the mark of the skill ({@link AiPuppetSkills#castOrdered}).
	 */
	private static String skill(AiPuppet.Puppet p, Player owner, String name)
	{
		final Npc npc = p.npc;
		if (!AiPuppetSkills.hasStrike(npc))
		{
			return AiPuppetTalk.SAY_NO_SKILL;
		}
		Creature target = name.isEmpty() ? creature(owner.getTarget()) : named(npc, name);
		if (!name.isEmpty() && (target == null))
		{
			return AiPuppetTalk.SAY_NOT_FOUND;
		}
		if ((target == null) || (target == npc))
		{
			final Creature fight = (p.target != null) ? p.target : p.foe;
			target = ((fight != null) && !fight.isDead() && fight.isSpawned() && (fight != npc)) ? fight : AiPuppetBrain.pick(p, owner, null, AiPuppetTalk.NEAR_RANGE, false);
		}
		if (target == null)
		{
			return AiPuppetTalk.SAY_NO_ENEMY;
		}
		if (AiPuppetBrain.realEpic(target))
		{
			return AiPuppetTalk.SAY_REAL_EPIC;
		}
		final String refused = AiPuppetTalk.attackRefusal(false, false, target.isPlayable(), target.isDead(), AiPuppetBrain.ownerSide(p, target) || !AiPuppetBrain.stranger(p, target));
		if (refused != null)
		{
			return refused;
		}
		p.set(AiPuppetTalk.Order.ATTACK, target, null);
		p.castOrderAt = System.currentTimeMillis();
		AiPuppet.dbg(p, "SKILL ordered by " + owner.getName() + " on " + target.getName());
		return null;
	}

	private static Creature creature(WorldObject o)
	{
		return (o == null) ? null : o.asCreature();
	}

	private static Location here(WorldObject o)
	{
		return new Location(o.getX(), o.getY(), o.getZ());
	}

	/** The creature named in an order within {@value AiPuppetTalk#NAMED_RANGE} of the puppet, the nearest first; not the puppet itself. */
	private static Creature named(Npc npc, String name)
	{
		final List<Creature> around = new ArrayList<>(World.getVisibleObjectsInRange(npc, Creature.class, AiPuppetTalk.NAMED_RANGE));
		around.removeIf(c -> (c == npc) || c.isDead());
		around.sort(Comparator.comparingDouble(npc::calculateDistance3D));
		final int at = AiPuppetTalk.named(around.stream().map(Creature::getName).toList(), name);
		return (at < 0) ? null : around.get(at);
	}

	// ---------------------------------------------------------------- the talk

	/**
	 * A free line: the local model in the NPC's persona and temper answers with a line and an act (a puppet only; an NPC summoned for him -
	 * the line only); one question per NPC at a time; no answer - a ready line. An epic double rolls its refusal before the question.
	 */
	private static void converse(Npc npc, AiPuppet.Puppet p, Player owner, String text)
	{
		final AiPuppetTalk.Talk talk = talkOf(npc);
		if (!talk.asking.compareAndSet(false, true))
		{
			return;
		}
		final List<String> before = talk.snapshot();
		final String heard = forModel(owner, npc, text);
		talk.add(owner.getName() + ": " + heard);
		final AiPuppetTalk.Kind kind = (p == null) ? AiPuppetBrain.kindOf(npc) : p.kind;
		final AiTemper.Temper temper = (p == null) ? null : p.temper;
		final boolean refused = (p != null) && AiPuppetActs.refuses(p.epic, Rnd.get(REFUSE_ROLL));
		final String fallback = refused ? refusal(p) : AiPuppetActs.line((temper == null) ? null : temper.idle(), AiPuppetTalk.idleLines(kind), Rnd.get(16));
		final String system = AiPuppetActs.system(npc.getName(), npc.getTemplate().getTitle(), kind, npc.getLevel(), owner.getName(), AiTemper.block(temper), refused);
		final String user = AiPuppetActs.user(before, owner.getName(), heard, foes(npc), friends(npc, owner));
		final AiLlm llm = AiBotManager.getInstance().llm();
		if (refused)
		{
			AiPuppet.dbg(p, "REFUSED a talk of " + owner.getName() + " (the epic's roll)");
		}
		boolean queued = false;
		try
		{
			queued = (llm != null) && llm.requestPlayerJson(npc.getName(), "PUPPET TALK", system, user, AiPuppetActs.SCHEMA, 0.8, 200, json ->
			{
				try
				{
					answered(npc, p, owner.getName(), AiPuppetActs.parse(json), refused, fallback, talk);
				}
				finally
				{
					talk.asking.set(false);
				}
			});
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPuppet: the talk of " + npc.getName() + " failed", e);
		}
		if (!queued)
		{
			talk.asking.set(false);
			speak(npc, fallback);
		}
	}

	/** The act of the model is carried out: not NONE; the epic's refusal stops every act but HOME (ADR-0038 8.1: "leave" is obeyed always). */
	static boolean actDone(boolean refused, AiPuppetActs.Act act)
	{
		return (act != AiPuppetActs.Act.NONE) && (!refused || (act == AiPuppetActs.Act.HOME));
	}

	/** The answer of the model: its line (empty or the last one again - the ready line), then its act on the game's threads. */
	private static void answered(Npc npc, AiPuppet.Puppet p, String ownerName, AiPuppetActs.Choice choice, boolean refused, String fallback, AiPuppetTalk.Talk talk)
	{
		if (npc.isDead() || !npc.isSpawned())
		{
			return;
		}
		String say = choice.say();
		if (say.isEmpty() || AiPuppetActs.repeats(talk.snapshot(), npc.getName(), say))
		{
			say = fallback;
		}
		if ((choice.act() == AiPuppetActs.Act.TALK_TO) && !choice.target().isEmpty() && !say.contains(choice.target()))
		{
			say = choice.target() + ", " + say;
		}
		speak(npc, say);
		if ((p == null) || !actDone(refused, choice.act()))
		{
			return;
		}
		ThreadPool.execute(() ->
		{
			try
			{
				final Player owner = World.getPlayer(ownerName);
				if ((owner == null) || (AiPuppet.puppet(npc.getObjectId()) != p))
				{
					return;
				}
				final String no = perform(p, owner, choice.act(), choice.target());
				AiPuppet.dbg(p, "MODEL ACT " + choice.act() + (choice.target().isEmpty() ? "" : " " + choice.target()) + ((no == null) ? "" : " - not done: " + no));
				if (no != null)
				{
					speak(npc, no);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "AiPuppet: the act of " + npc.getName() + " failed", e);
			}
		});
	}

	/** The line of the owner for the model: Cyrillic if it is Russian in translit (names of the owner's side are left as they are). */
	private static String forModel(Player owner, Npc npc, String text)
	{
		final Set<String> names = new HashSet<>();
		words(names, npc.getName());
		words(names, owner.getName());
		for (AiPuppet.Puppet q : AiPuppet.mine(owner.getName()))
		{
			words(names, q.npc.getName());
		}
		for (String companion : AiCompanion.companionsOf(owner.getName()))
		{
			words(names, companion);
		}
		return AiTranslit.read(text, w -> (w != null) && names.contains(w.toLowerCase(Locale.ROOT)));
	}

	private static void words(Set<String> into, String name)
	{
		for (String w : name.split("[^\\p{L}\\p{Nd}]+"))
		{
			if (!w.isEmpty())
			{
				into.add(w.toLowerCase(Locale.ROOT));
			}
		}
	}

	/** Names of the stranger monsters around the puppet (not puppets of anybody), the nearest first, each once. */
	private static List<String> foes(Npc npc)
	{
		final List<Creature> around = new ArrayList<>(World.getVisibleObjectsInRange(npc, Creature.class, AiPuppetTalk.NEAR_RANGE));
		around.removeIf(c -> !c.isMonster() || c.isDead() || (AiPuppet.ownerOf(c.getObjectId()) != null));
		around.sort(Comparator.comparingDouble(npc::calculateDistance3D));
		return around.stream().map(Creature::getName).distinct().toList();
	}

	/** Names of the owner's companions and of his other puppets. */
	private static List<String> friends(Npc npc, Player owner)
	{
		final List<String> out = new ArrayList<>(AiCompanion.companionsOf(owner.getName()));
		for (AiPuppet.Puppet q : AiPuppet.mine(owner.getName()))
		{
			if (q.npc != npc)
			{
				out.add(q.npc.getName());
			}
		}
		return out;
	}

	/** The NPC says a line: NpcSay transliterated (the client has no Cyrillic), the Russian text to the voice queue, the line to its talk. */
	static void speak(Npc npc, String text)
	{
		final String line = AiPuppetTalk.clean(text);
		if (line.isEmpty())
		{
			return;
		}
		npc.broadcastSay(ChatType.NPC_GENERAL, AiSocial.transliterate(line));
		AiVoice.speak(npc.getName(), (npc.getTemplate().getSex() == Sex.FEMALE) ? AiVoice.VOICE_FEMALE : AiVoice.VOICE_MALE, line);
		talkOf(npc).add(npc.getName() + ": " + line);
	}

	private static void tell(Player player, String text)
	{
		player.sendMessage(AiSocial.transliterate(text));
	}

	private static AiPuppetTalk.Talk talkOf(Npc npc)
	{
		if (TALKS.size() > AiPuppetTalk.TALKS_KEPT)
		{
			TALKS.keySet().removeIf(id -> (AiPuppet.puppet(id) == null) && (World.findObject(id) == null));
		}
		return TALKS.computeIfAbsent(npc.getObjectId(), id -> new AiPuppetTalk.Talk());
	}

	/** The talk of an NPC that left the register is forgotten. */
	static void forget(int objectId)
	{
		TALKS.remove(objectId);
	}

	// ---------------------------------------------------------------- who is addressed

	/** His puppet: the targeted one, else the first named in the line. */
	private static AiPuppet.Puppet addressed(Player sender, Npc npc, String text)
	{
		final AiPuppet.Puppet aimed = (npc == null) ? null : AiPuppet.puppet(npc.getObjectId());
		if ((aimed != null) && aimed.owner.equalsIgnoreCase(sender.getName()))
		{
			return aimed;
		}
		final List<AiPuppet.Puppet> his = AiPuppet.mine(sender.getName());
		final int at = AiPuppetTalk.named(his.stream().map(q -> q.npc.getName()).toList(), text);
		return (at < 0) ? null : his.get(at);
	}

	/** An NPC summoned by a power of one of his companions, not a puppet of another owner: targeted, else named in the line. */
	private static Npc summonedFor(Player sender, Npc npc, String text)
	{
		final List<Npc> his = new ArrayList<>();
		final List<String> names = new ArrayList<>();
		for (String companion : AiCompanion.companionsOf(sender.getName()))
		{
			for (Npc s : AiPowersBody.spawned(companion))
			{
				final AiPuppet.Puppet p = AiPuppet.puppet(s.getObjectId());
				if ((p == null) || p.owner.equalsIgnoreCase(sender.getName()))
				{
					his.add(s);
					names.add(s.getName());
				}
			}
		}
		if ((npc != null) && his.contains(npc))
		{
			return npc;
		}
		final int at = AiPuppetTalk.named(names, text);
		return (at < 0) ? null : his.get(at);
	}

	// ---------------------------------------------------------------- for the neighbours (through AiPuppet)

	/** An order in the owner's name (the power "order"): his puppet by the name, or an NPC summoned for him (taken by it). */
	static AiPuppet.Done order(Player owner, String npcName, String commandText)
	{
		if ((owner == null) || !AiCompanion.powers())
		{
			return new AiPuppet.Done(false, (owner == null) ? AiPuppetTalk.WHY_NO_TARGET : AiPuppetTalk.WHY_POWERS);
		}
		final AiPuppetTalk.Parsed c = AiPuppetTalk.command(commandText);
		AiPuppet.Puppet p = AiPuppet.byName(owner.getName(), npcName);
		if (p == null)
		{
			final Npc called = summonedFor(owner, null, (npcName == null) ? "" : npcName);
			if (called == null)
			{
				return new AiPuppet.Done(false, String.format(AiPuppetTalk.WHY_UNKNOWN, npcName));
			}
			if ((c != null) && AiPuppetTalk.ownerOnly(c.command()))
			{
				return relayRefused(called, null, owner, c); // Not taken by a refused order.
			}
			final String why = AiPuppet.take(owner, called);
			p = AiPuppet.puppet(called.getObjectId());
			if ((why != null) || (p == null))
			{
				return new AiPuppet.Done(false, called.getName() + ": " + ((why != null) ? why : AiPuppetTalk.WHY_FAILED));
			}
		}
		if (c == null)
		{
			return new AiPuppet.Done(false, p.npc.getName() + ": " + AiPuppetTalk.WHY_NOT_UNDERSTOOD);
		}
		if (AiPuppetTalk.ownerOnly(c.command()))
		{
			return relayRefused(p.npc, p, owner, c);
		}
		final Said said = obey(p, owner, c);
		return new AiPuppet.Done(said.done(), p.npc.getName() + ": " + said.line());
	}

	/**
	 * A command only the owner's own word carries (ADR-0039: the mass strike) came by the power "order" - its text is a model's: refused with
	 * a line, never carried out.
	 * @param p the puppet, {@code null} - an NPC summoned for him, not taken
	 */
	private static AiPuppet.Done relayRefused(Npc npc, AiPuppet.Puppet p, Player owner, AiPuppetTalk.Parsed c)
	{
		speak(npc, AiPuppetTalk.SAY_MASS_OWNER_ONLY);
		if (p != null)
		{
			AiPuppet.dbg(p, "REFUSED " + c.command() + " passed on by the power order for " + owner.getName() + " - only the owner's own word");
		}
		else if (AiDebugLog.on(owner.getName()))
		{
			AiDebugLog.log(owner.getName(), "PUPPET", "REFUSED " + c.command() + " passed on by the power order to " + npc.getName() + " - only the owner's own word");
		}
		return new AiPuppet.Done(false, npc.getName() + ": " + AiPuppetTalk.SAY_MASS_OWNER_ONLY);
	}

	/** The named puppet of the owner says the words. @return {@code false} - no such puppet or no words */
	static boolean say(String ownerName, String npcName, String text)
	{
		final AiPuppet.Puppet p = AiPuppet.byName(ownerName, npcName);
		if ((p == null) || AiPuppetTalk.clean(text).isEmpty())
		{
			return false;
		}
		speak(p.npc, text);
		return true;
	}
}
