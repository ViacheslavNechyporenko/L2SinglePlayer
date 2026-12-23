/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095: what the cloud agent sees and looks up - places, the bag, monsters, the quest as the server keeps it. A body file: getters only.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.managers.ScriptManager;
import org.l2jmobius.gameserver.mechanics.script.Quest;
import org.l2jmobius.gameserver.mechanics.script.QuestState;

/** The answers of the looking commands of {@link AiAgentRun}. */
final class AiAgentEyes
{
	private AiAgentEyes()
	{
	}

	/** x y z, a player, an NPC (its nearest spawn); {@code null} - unknown. */
	static int[] place(AiBot bot, String asker, Player me, String to)
	{
		final int[] p = AiAgentGuides.point(to);
		if (p != null)
		{
			return p;
		}
		final Creature near = AiAct.findCreature(me, to);
		if (near != null)
		{
			return new int[]
			{
				near.getX(),
				near.getY(),
				near.getZ()
			};
		}
		final Player who = bot.findPlayer(to.equals(AiHands.ASKER) ? asker : to);
		if (who != null)
		{
			return new int[]
			{
				who.getX(),
				who.getY(),
				who.getZ()
			};
		}
		final int id = npcId(to);
		int[] best = null;
		for (int[] s : id > 0 ? AiKb.spawnsOf(id) : new int[0][])
		{
			if ((best == null) || (Math.hypot(s[0] - me.getX(), s[1] - me.getY()) < Math.hypot(best[0] - me.getX(), best[1] - me.getY())))
			{
				best = s;
			}
		}
		return best;
	}

	static int npcId(String text)
	{
		if (AiAgentRun.number(text, 0) > 0)
		{
			return AiAgentRun.number(text, 0);
		}
		final List<AiKb.Npc> found = text.isBlank() ? List.of() : AiKb.findNpcs(text, 1);
		return found.isEmpty() ? 0 : found.get(0).id();
	}

	static Quest script(int questId)
	{
		final AiQuestPlan.Plan plan = AiQuestPlan.get(questId);
		return plan == null ? null : ScriptManager.getInstance().getScript(plan.script());
	}

	static int cond(Player me, Quest q)
	{
		final QuestState st = q == null ? null : me.getQuestState(q.getName());
		return (st == null) || !st.isStarted() ? 0 : st.getCond();
	}

	/** Is there a way between two points on foot, by the geodata. */
	static String way(AiBot bot, String asker, Player me, String from, String to)
	{
		final int[] a = to.isEmpty() ? new int[]
		{
			me.getX(),
			me.getY(),
			me.getZ()
		} : place(bot, asker, me, from);
		final int[] b = place(bot, asker, me, to.isEmpty() ? from : to);
		if ((a == null) || (b == null))
		{
			return "не вышло: не знаю места";
		}
		final AiJourney.Plan plan = AiJourney.toPoint(AiJourney.reach(AiRoutes.field(a[0], a[1], a[2], me.getLevel()), AiJourney.budget(Math.max(0, me.getAdena() - 20_000)), bot.escapeArrival()), b[0], b[1], b[2]);
		final double dist = Math.hypot(a[0] - b[0], a[1] - b[1]);
		return (plan.exists() ? "дорога есть" + (plan.walkOnly() ? ", вся пешком" : ", с телепортом") : "дороги нет") + ", по прямой " + (int) dist + "; геодата по прямой: " + (AiMove.reach(a[0], a[1], a[2], b[0], b[1], b[2], me.getInstanceId()) == null ? "нет прохода" : "проход есть");
	}

	static String where(Player me)
	{
		return me.getX() + "," + me.getY() + "," + me.getZ() + " (" + AiRoutes.areaName(me.getX(), me.getY()) + ")";
	}

	static String state(Player p)
	{
		return "ур. " + p.getLevel() + ", HP " + (int) p.getCurrentHpPercent() + "%, MP " + (int) p.getCurrentMpPercent() + "%" + (p.isDead() ? ", мёртв" : "") + (p.isFlying() ? ", в воздухе" : p.isMounted() ? ", верхом" : "") + (p.isSitting() ? ", сидит" : "");
	}

	/** An item by its number or its name (the hands of a player look by the name). */
	static String name(Player me, String what)
	{
		final Item i = AiAgentRun.number(what, 0) > 0 ? me.getInventory().getItemByItemId(AiAgentRun.number(what, 0)) : null;
		return i == null ? what : i.getName();
	}

	static String bag(Player me, String filter)
	{
		final String q = AiKb.norm(filter);
		final List<String> out = new ArrayList<>();
		for (Item i : me.getInventory().getItems())
		{
			if (q.isEmpty() || AiKb.norm(i.getName()).contains(q) || String.valueOf(i.getId()).equals(filter))
			{
				out.add(i.getId() + " " + i.getName() + (i.getEnchantLevel() > 0 ? " +" + i.getEnchantLevel() : "") + (i.getCount() > 1 ? " x" + i.getCount() : "") + (i.isEquipped() ? " [надет]" : ""));
			}
		}
		return out.isEmpty() ? "в сумке такого нет" : String.join(", ", out.subList(0, Math.min(90, out.size())));
	}

	static String npc(Player me, String text)
	{
		final List<AiKb.Npc> found = new ArrayList<>();
		if (AiAgentRun.number(text, 0) > 0)
		{
			final AiKb.Npc n = AiKb.getNpc(AiAgentRun.number(text, 0));
			if (n != null)
			{
				found.add(n);
			}
		}
		else
		{
			// Every NPC of the base, spawned or not: a monster a script calls has no place of its own.
			final String q = AiKb.norm(text);
			AiKb.npcs().stream().filter(n -> !q.isEmpty() && n.norm().contains(q)).limit(6).forEach(found::add);
		}
		if (found.isEmpty())
		{
			return "не нашлось такого NPC или моба";
		}
		final StringBuilder sb = new StringBuilder();
		for (AiKb.Npc n : found)
		{
			final int[][] spawns = AiKb.spawnsOf(n.id());
			sb.append("\n- номер ").append(n.id()).append(' ').append(n.name()).append(n.title().isEmpty() ? "" : " <" + n.title() + ">").append(", ").append(n.type()).append(' ').append(n.level()).append(" ур., стоит в мире ").append(AiKb.spawnTotal(n.id())).append(spawns.length == 0 ? " (сам не появляется: его зовёт скрипт)" : ": ");
			for (int i = 0; i < Math.min(4, spawns.length); i++)
			{
				sb.append(i > 0 ? " / " : "").append(spawns[i][0]).append(',').append(spawns[i][1]).append(',').append(spawns[i][2]);
			}
			final Npc alive = World.getNearestVisibleObjectInRange(me, Npc.class, 5000, x -> (x.getId() == n.id()) && !x.isDead());
			sb.append(alive == null ? "" : "; ближайший живой рядом " + alive.getX() + "," + alive.getY() + "," + alive.getZ());
		}
		return sb.toString();
	}

	/** The quest as the server keeps it: the step, the variables of the script, the kills it listens to. */
	static String quest(Player me, int id)
	{
		final StringBuilder sb = new StringBuilder();
		if (id <= 0)
		{
			for (Quest q : me.getAllActiveQuests())
			{
				sb.append(sb.length() > 0 ? "; " : "").append(q.getId()).append(' ').append(q.getName()).append(" шаг ").append(cond(me, q));
			}
			return sb.length() == 0 ? "взятых квестов нет" : sb.toString();
		}
		final Quest q = script(id);
		if (q == null)
		{
			return "не вышло: квеста " + id + " нет в плане";
		}
		final QuestState st = me.getQuestState(q.getName());
		sb.append(q.getName()).append(": ").append(st == null ? "не взят" : st.isCompleted() ? "пройден" : st.isStarted() ? "шаг " + st.getCond() + ", память " + st.getMemoState() : "не начат");
		final List<String> have = new ArrayList<>();
		for (int item : AiKb.questItems(id))
		{
			final long n = me.getInventory().getInventoryItemCount(item, -1);
			if (n > 0)
			{
				have.add(item + " " + (AiKb.getItem(item) == null ? "" : AiKb.getItem(item).name()) + " x" + n);
			}
		}
		return sb.append("; квестовые предметы в сумке: ").append(have.isEmpty() ? "нет" : String.join(", ", have)).toString();
	}
}
