/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095: the GM commands of the cloud agent - by the owner in the powers mode, or by the test character of the lab about itself. A body file.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.List;
import java.util.Locale;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/** The two rights of {@link AiAgentRun.Right} that have GM commands, and what each may do. The list "never" is AiPowers' own (AiPowersBody.invoke). */
final class AiAgentGm
{
	/** What the test character may do by GM commands: about itself only - nothing that touches the others or the world. */
	private static final List<String> LAB_GM = List.of("admin_create_item", "admin_itemcreate", "admin_give_item_target", "admin_set_level", "admin_add_level", "admin_add_exp_sp*", "admin_setclass", "admin_add_skill", "admin_setskill", "admin_give_all_skills*", "admin_get_skills", "admin_heal", "admin_res", "admin_restore", "admin_repair", //
		"admin_buff", "admin_invul", "admin_setinvul", "admin_hide", "admin_invis*", "admin_vis*", "admin_gmspeed", "admin_superhaste*", "admin_unpara", "admin_stopbuff", "admin_stopallbuffs", "admin_areacancel", "admin_removereuse", "admin_reset_skills", "admin_set_hp", "admin_set_mp", "admin_set_cp", "admin_ride*", "admin_unride*", "admin_destroy_items", "admin_delete_item", "admin_nokarma", "admin_setkarma", "admin_effect");

	private AiAgentGm()
	{
	}

	static String slay(AiAgentRun.Right right, Player me, String who)
	{
		if (right != AiAgentRun.Right.LAB)
		{
			return "не вышло: так добивает только пробный персонаж";
		}
		final Creature c = AiAgentRun.seen(me, who);
		if (!(c instanceof Monster m) || m.isDead())
		{
			return "не вышло: не вижу рядом живого моба «" + who + "»";
		}
		if (AiPuppet.realEpic(m) || m.isRaid())
		{
			return "не вышло: рейдовых и эпических боссов так не убивают";
		}
		if (m.calculateDistance3D(me) > 900)
		{
			return "не вышло: до " + m.getName() + " далеко, подойди";
		}
		m.reduceCurrentHp(m.getMaxHp() + 1000.0, me, null); // The blow is the character's own: the quest's script counts the kill.
		return m.isDead() ? "убит " + m.getName() : "не вышло: " + m.getName() + " ещё жив, HP " + (int) m.getCurrentHpPercent() + "%";
	}

	static String gm(AiBot bot, AiAgentRun.Right right, String asker, String said, Player me, String command, String who)
	{
		if (right == AiAgentRun.Right.HONEST)
		{
			return "не вышло: команды ГМа - только хозяину в режиме сил или пробному персонажу";
		}
		if ((right == AiAgentRun.Right.OWNER) && AiDirector.on(bot.getName()) && !AiDirector.approved(bot.getName()))
		{
			return AiDirector.needYes(bot.getName()); // ADR-0097: one "yes" of the owner for the whole scene.
		}
		final String full = AiPowers.normalizeCommand(command);
		final String head = AiPowers.head(full);
		if (AiPowers.listed(head, AiPowers.VIA_POWER))
		{
			return "не вышло: для этого есть " + (right == AiAgentRun.Right.LAB ? "slay" : "power (призыв, смерть, удаление)");
		}
		if ((right == AiAgentRun.Right.LAB) && !AiPowers.listed(head, LAB_GM))
		{
			return "не вышло: пробному персонажу можно только команды о себе самом: " + String.join(", ", LAB_GM).replace("admin_", "");
		}
		WorldObject target = me;
		if (!who.isEmpty() && !who.equalsIgnoreCase("me") && !who.equalsIgnoreCase(me.getName()))
		{
			target = right == AiAgentRun.Right.LAB ? null : who.equals(AiHands.ASKER) || who.equalsIgnoreCase(asker) ? bot.findPlayer(asker) : AiHandsBody.find(me, bot.findPlayer(asker), who);
			if ((target == null) && (right == AiAgentRun.Right.OWNER))
			{
				target = World.getPlayer(who);
			}
			if (target == null)
			{
				return "не вышло: нет рядом «" + who + "»";
			}
		}
		if ((target instanceof Player p) && (p != me) && !p.getName().equalsIgnoreCase(asker) && !AiBotManager.getInstance().isBot(p) && !said.toLowerCase(Locale.ROOT).contains(p.getName().toLowerCase(Locale.ROOT)))
		{
			return "не вышло: другого живого игрока хозяин не называл";
		}
		if ((target instanceof Creature c) && AiPuppet.realEpic(c))
		{
			return "не вышло: настоящих эпических боссов не трогаем";
		}
		final String bad = AiPowersBody.invoke(me, target, full);
		final String shown = "агент: " + full + (target == me ? "" : " над " + target.getName());
		AiPowers.journal(right == AiAgentRun.Right.LAB ? "агент (лаборатория)" : asker, me.getName(), shown, bad == null ? "выполнено" : bad);
		if (bad != null)
		{
			return "не вышло: " + bad;
		}
		bot.finishTeleportIfNeeded();
		return "команда ушла" + (target instanceof Player p ? "; " + p.getName() + ": " + AiAgentEyes.state(p) : "");
	}
}
