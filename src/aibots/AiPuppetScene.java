/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0097: the actors of the director's scene - the owner's puppets led by the commands of the cloud agent. A body file of the AiPuppet family (called through AiPuppet.actor): core
 * calls allowed (World, Npc, Creature, Location).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;

import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The command {@code actor <name> | <what> | <target or text>} of AiAgentRun, only with the owner's right in the powers mode. An actor is a
 * puppet of the owner: an NPC or a mob named for the first time is taken (the limits of AiPuppet stand). The one thing a scene adds to a
 * puppet: the target the owner's director named ({@link AiPuppet.Puppet#scene}) is hit whoever it is (owner quiz 22.12: "anybody, me
 * too") - but never a real epic boss, and a live player other than the owner only when the owner's own line named him.
 */
final class AiPuppetScene
{
	/** How far from the actor its named target is looked for. */
	private static final int TARGET_RANGE = 3000;
	private static final int SAY_MAX = 200;

	private AiPuppetScene()
	{
	}

	/**
	 * @param asker the owner (the one who asked)
	 * @param said the owner's line as it was said
	 * @param name the actor: a puppet of the owner, or an NPC / a mob near the companion or the owner
	 * @param what attack, skill, say, go, peace, or an act of a puppet (follow, stay, come, guard, emote, home, ...)
	 * @return the outcome for the agent
	 */
	static String actor(AiBot bot, AiAgentRun.Right right, String asker, String said, Player me, String name, String what, String arg)
	{
		final Player owner = bot.findPlayer(asker);
		if ((right != AiAgentRun.Right.OWNER) || (owner == null) || !AiCompanion.powers())
		{
			return "не вышло: актёры сцены - только по слову хозяина в режиме сил";
		}
		if (name.isBlank() || what.isBlank())
		{
			return "не вышло: actor <имя актёра> | <что> | <цель или текст>";
		}
		AiPuppet.Puppet p = AiPuppet.byName(owner.getName(), name);
		if (p == null)
		{
			Creature c = AiAgentRun.seen(me, name);
			if (!(c instanceof Npc))
			{
				c = AiAgentRun.seen(owner, name);
			}
			if (!(c instanceof Npc npc) || npc.isDead())
			{
				return "не вышло: не вижу рядом NPC или моба «" + name + "» - призови его (power summon) или подойди ближе";
			}
			if (AiPuppet.realEpic(npc))
			{
				return "не вышло: настоящих эпических боссов не трогаем - призови воплощение";
			}
			final String why = AiPuppet.take(owner, npc);
			p = AiPuppet.puppet(npc.getObjectId());
			if ((why != null) || (p == null))
			{
				return "не вышло: " + npc.getName() + " не стал актёром" + (why == null ? "" : ": " + why);
			}
		}
		final Npc npc = p.npc;
		final String act = what.trim().toLowerCase(Locale.ROOT);
		switch (act)
		{
			case "attack":
			case "skill":
			{
				return strike(bot, owner, said, me, p, act.equals("skill"), arg.trim());
			}
			case "say":
			{
				if (arg.isBlank())
				{
					return "не вышло: что сказать?";
				}
				AiPuppetChat.speak(npc, AiChronicle.cut(arg.trim(), SAY_MAX));
				return npc.getName() + " сказал вслух";
			}
			case "go":
			{
				final int[] at = AiAgentEyes.place(bot, asker, me, arg.trim());
				if (at == null)
				{
					return "не вышло: не знаю места «" + arg + "»";
				}
				p.set(AiPuppetTalk.Order.STAY, null, new Location(at[0], at[1], at[2]));
				return npc.getName() + " идёт туда (далеко пешком не дойдёт - лучше ставить сцену рядом)";
			}
			case "peace":
			{
				p.set(AiPuppetTalk.Order.FOLLOW, null, null);
				return npc.getName() + " прекратил бой";
			}
			default:
			{
				final AiPuppetActs.Act a = AiPuppetActs.actOf(act);
				if ((a == AiPuppetActs.Act.NONE) || (a == AiPuppetActs.Act.ATTACK) || (a == AiPuppetActs.Act.SKILL))
				{
					return "не вышло: актёр умеет attack, skill, say, go, come, follow, stay, guard, emote, peace, home";
				}
				final String no = AiPuppetChat.perform(p, owner, a, arg.trim());
				return no == null ? npc.getName() + ": сделано (" + act + ")" : "не вышло: " + npc.getName() + ": " + no;
			}
		}
	}

	/** The actor hits the one the director named, whoever it is; a real epic boss - never. */
	private static String strike(AiBot bot, Player owner, String said, Player me, AiPuppet.Puppet p, boolean skill, String who)
	{
		final Npc npc = p.npc;
		if (who.isEmpty())
		{
			return "не вышло: кого бить? actor " + npc.getName() + " | attack | <имя>";
		}
		Creature target;
		if (who.equals(AiHands.ASKER) || who.equalsIgnoreCase(owner.getName()))
		{
			target = owner;
		}
		else if (who.equalsIgnoreCase(me.getName()))
		{
			target = me;
		}
		else
		{
			final AiPuppet.Puppet other = AiPuppet.byName(owner.getName(), who);
			target = other != null ? other.npc : AiAgentRun.seen(me, who);
			if (target == null)
			{
				target = AiAgentRun.seen(owner, who);
			}
			if (target == null)
			{
				target = World.getPlayer(who);
			}
		}
		if ((target == null) || (target == npc) || target.isDead() || (npc.calculateDistance3D(target) > TARGET_RANGE))
		{
			return "не вышло: рядом с " + npc.getName() + " нет живого «" + who + "»";
		}
		if (AiPuppet.realEpic(target))
		{
			return "не вышло: настоящих эпических боссов не трогаем";
		}
		final Player person = target.isPlayer() ? target.asPlayer() : target.isSummon() ? target.asSummon().getOwner() : null;
		if (person != null)
		{
			final boolean bot2 = AiBotManager.getInstance().isBot(person);
			if (!bot2 && (person != owner) && !said.toLowerCase(Locale.ROOT).contains(person.getName().toLowerCase(Locale.ROOT)))
			{
				return "не вышло: другого живого игрока хозяин не называл";
			}
			if (bot2 && (AiCraftLab.isLab(person.getName()) || AiQuestLab.is(person.getName())))
			{
				return "не вышло: персонажей лабораторий сцена не трогает";
			}
			final String yes = AiDirector.needYes(bot.getName());
			if (yes != null)
			{
				return yes; // An actor against a player or a bot: under the scene's one "yes".
			}
		}
		p.set(AiPuppetTalk.Order.ATTACK, target, null);
		p.scene = target; // After set(): a new order drops the scene's target.
		if (skill && AiPuppetSkills.hasStrike(npc))
		{
			p.castOrderAt = System.currentTimeMillis();
		}
		AiPuppet.dbg(p, "SCENE: hits " + target.getName() + " by the director of " + owner.getName());
		AiPowers.journal(owner.getName(), me.getName(), "сцена: " + npc.getName() + " бьёт " + target.getName(), "выполнено");
		return npc.getName() + " напал на " + target.getName() + (skill && !AiPuppetSkills.hasStrike(npc) ? " (умения удара у него нет - бьёт рукой)" : "");
	}
}
