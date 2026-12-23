/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Information tools the LLM may call before answering (kb / shop / status / web) and the check of its plan arguments.
 * Read-only: runs on the LLM worker thread, changes nothing in the game.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;

import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * The model's "eyes" (ARCHITECTURE 16):
 * <ul>
 * <li><b>kb</b> - {@link AiLore#lookup}: slang meaning, then {@link AiKb#lookup} (items with shop price, sellers, drops; quests,
 * NPCs, hunting zones, cached web answers), then the client encyclopedia (help pages, quest journal, skill descriptions);</li>
 * <li><b>guide</b> - {@link AiLore#guide}: the bot's class guide for its level (or the level named in the query);</li>
 * <li><b>shop</b> - merchants near the bot and their goods with prices (real NPCs in the world + KB buylists);</li>
 * <li><b>status</b> - the bot's bag, equipment and warehouse;</li>
 * <li><b>web</b> - {@link AiWeb#search} (internet, "Lineage 2 Interlude ..."), cached.</li>
 * </ul>
 * {@link #toStep} turns one plan entry of the model into a {@link AiGoals.Step} with resolved arguments, or explains to the
 * model what is wrong (unknown item, not sold by NPCs, no target), so it can fix the plan in the next round.
 */
final class AiTools
{
	static final int MAX_RESULT = 1000;
	private static final int SHOP_RANGE = 9000;
	private static final int MAX_COUNT = 9999;

	enum Tool
	{
		NONE,
		KB,
		GUIDE,
		SHOP,
		STATUS,
		WEB,
		ROUTE,
		SKILL;

		static Tool parse(String value)
		{
			if (value == null)
			{
				return NONE;
			}
			try
			{
				return valueOf(value.trim().toUpperCase(Locale.ROOT));
			}
			catch (IllegalArgumentException e)
			{
				return NONE;
			}
		}
	}

	private AiTools()
	{
	}

	/**
	 * Runs one tool for the model.
	 * @return the answer text (never {@code null}), at most about {@value #MAX_RESULT} characters
	 */
	static String run(AiBot bot, Tool tool, String query)
	{
		final Player me = bot.getPlayer();
		try
		{
			return switch (tool)
			{
				case KB -> me == null ? AiLore.lookup(query, 0, 0, 0, MAX_RESULT) : AiLore.lookup(query, me.getLevel(), me.getX(), me.getY(), me.getZ(), me.getAdena(), bot.escapeArrival(), MAX_RESULT);
				case ROUTE -> me == null ? "не в игре" : route(bot, me, query);
				case SKILL -> AiSkills.card(query);
				case GUIDE -> me == null ? "не в игре" : AiLore.guide(AiSocial.classChain(me), me.getLevel(), query);
				case SHOP -> me == null ? "не в игре" : shop(me, query);
				case STATUS -> bot.getMemory().inventoryForPrompt();
				case WEB -> AiWeb.search(bot.getName(), query);
				case NONE -> "";
			};
		}
		catch (Exception e)
		{
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "LLM", "tool " + tool + " FAILED: " + e);
			}
			return "не получилось (" + e.getClass().getSimpleName() + ")";
		}
	}

	/**
	 * R5-W tool "route": how to get from the bot to a player online, an NPC or a named place - the whole way of the journey
	 * planner (walks, teleports of every teleporter, SoE, fees), honest about money.
	 */
	static String route(AiBot bot, Player me, String query)
	{
		final String q = query == null ? "" : query.trim();
		if (q.isEmpty())
		{
			return "куда? (игрок, NPC или место)";
		}
		final int[] soe = bot.escapeArrival();
		final Player player = bot.findPlayer(q);
		if (player != null)
		{
			return "до игрока " + player.getName() + " (~" + (int) me.calculateDistance2D(player) + " по прямой): " + AiKb.wayText(me.getX(), me.getY(), me.getZ(), me.getAdena(), soe, player.getX(), player.getY(), player.getZ()) + ". У тебя " + me.getAdena() + " адены";
		}
		final AiJourney.Place place = AiJourney.findPlace(q);
		for (AiKb.Npc n : AiKb.findNpcs(q, 3))
		{
			if (((n.x() != 0) || (n.y() != 0)) && ((place == null) || AiKb.norm(q).contains(n.norm())))
			{
				return "до " + n.name() + (n.region().isEmpty() ? "" : " (" + n.region() + ")") + ": " + AiKb.wayText(me.getX(), me.getY(), me.getZ(), me.getAdena(), soe, n.x(), n.y(), n.z()) + ". У тебя " + me.getAdena() + " адены";
			}
		}
		if (place != null)
		{
			return "до " + place.name() + " (" + place.kind() + "): " + AiKb.wayText(me.getX(), me.getY(), me.getZ(), me.getAdena(), soe, place.x(), place.y(), place.z()) + ". У тебя " + me.getAdena() + " адены";
		}
		return "не знаю такого места, NPC или игрока онлайн: «" + q + "»";
	}

	/** Merchants within {@value #SHOP_RANGE} and what they sell (filtered by the query words, if any). */
	private static String shop(Player me, String query)
	{
		final List<Npc> merchants = AiSocial.findNpcs(me, SHOP_RANGE, n -> !AiKb.buylist(n.getId()).isEmpty(), 4);
		if (merchants.isEmpty())
		{
			final int town = AiRoutes.nearestTownAnyDistance(me.getX(), me.getY());
			if (town < 0)
			{
				return "рядом нет торговцев";
			}
			final AiData.Town t = AiData.getTowns().get(town);
			return "рядом нет торговцев. Ближайший город: " + AiKb.townName(town) + " (~" + (int) Math.hypot(me.getX() - t.x(), me.getY() - t.y()) + " шагов). У тебя " + me.getAdena() + " адены";
		}
		final String q = query == null ? "" : query.trim();
		final String expanded = AiKb.expand(q);
		final List<String> words = new ArrayList<>();
		for (String w : expanded.split(" "))
		{
			if (w.length() >= 2)
			{
				words.add(w);
			}
		}
		final StringBuilder sb = new StringBuilder("У тебя " + me.getAdena() + " адены.\n");
		boolean any = false;
		for (Npc npc : merchants)
		{
			final List<String> goods = new ArrayList<>();
			int total = 0;
			for (int[] g : AiKb.buylist(npc.getId()))
			{
				final AiKb.Item item = AiKb.getItem(g[0]);
				if (item == null)
				{
					continue;
				}
				total++;
				boolean match = words.isEmpty();
				for (String w : words)
				{
					if ((" " + item.norm() + " ").contains(" " + w + " "))
					{
						match = true;
						break;
					}
				}
				if (match && (goods.size() < 10))
				{
					goods.add(item.name() + " " + g[1]);
				}
			}
			if (goods.isEmpty())
			{
				continue;
			}
			any = true;
			final String line = npc.getName() + (npc.getTitle() == null || npc.getTitle().isBlank() ? "" : " (" + npc.getTitle() + ")") + ", " + (int) me.calculateDistance2D(npc) + " шагов: " + String.join(", ", goods) + (words.isEmpty() && (total > goods.size()) ? " ... (всего " + total + ")" : "") + "\n";
			if ((sb.length() + line.length()) > MAX_RESULT)
			{
				break;
			}
			sb.append(line);
		}
		if (!any)
		{
			sb.append("торговцы рядом (").append(merchants.stream().map(Npc::getName).toList()).append(") не продают «").append(q).append("»");
		}
		return sb.toString().trim();
	}

	/** Result of checking one plan entry: the step, or the error text for the model. */
	record Checked(AiGoals.Step step, String error)
	{
	}

	/**
	 * ADR-0037: one entry of the model's plan to a step. {@code power_<verb>} - only with {@code powers} (the owner's right): the power's
	 * own check {@link AiPowers#check} on the raw count (not cut to {@value #MAX_COUNT}; 0 = "not given" where the range starts above 0),
	 * the step POWER with {@link AiPowers#pack}; any {@code power_*} without the right or with a verb not in the catalog - "no such
	 * action". The other actions - {@link #toStep}.
	 * @param entry one object of the answer's {@code plan}
	 * @param player who asked
	 * @param powers the right to powers ({@code AiCompanion.powersFor})
	 * @param facts (verb, target) -> the world facts of the power
	 * @return the step or the error for the model ("action: why"), or {@code null} - an empty action (skipped)
	 */
	static Checked fromPlan(Object entry, String player, boolean powers, BiFunction<String, String, AiPowers.Facts> facts)
	{
		final String name = AiData.getString(entry, "action", null);
		final String item = AiData.getString(entry, "item", "");
		final int count = AiData.getInt(entry, "count");
		final String target = AiData.getString(entry, "target", "");
		final String verb = powers ? AiPowers.verbOf(name) : null;
		if (verb != null)
		{
			final AiPowers.Checked checked = AiPowers.check(verb, item, count, target, facts.apply(verb, target));
			if (!checked.ok())
			{
				return new Checked(null, name.trim().toLowerCase(Locale.ROOT) + ": " + checked.error());
			}
			final AiPowers.Call call = checked.call();
			return new Checked(new AiGoals.Step(AiGoals.Action.POWER, player, call.id(), call.count(), AiPowers.pack(call), null), null);
		}
		final AiGoals.Action action = AiGoals.Action.parse(name);
		if ((action == AiGoals.Action.POWER) || (action == AiGoals.Action.BODY) || ((name != null) && name.trim().toLowerCase(Locale.ROOT).startsWith(AiPowers.ACTION_PREFIX)))
		{
			return new Checked(null, name.trim().toLowerCase(Locale.ROOT) + ": такого действия нет");
		}
		if (action == AiGoals.Action.NONE)
		{
			return null;
		}
		final Checked checked = toStep(action, item, count, target, player);
		return checked.step() != null ? checked : new Checked(null, action.name().toLowerCase(Locale.ROOT) + ": " + checked.error());
	}

	/**
	 * Builds a step from the model's plan entry and checks its arguments against the KB.
	 * @param action parsed action
	 * @param itemText the model's "item"
	 * @param count the model's "count"
	 * @param target the model's "target"
	 * @param player who asked
	 */
	static Checked toStep(AiGoals.Action action, String itemText, int count, String target, String player)
	{
		final String item = itemText == null ? "" : itemText.trim();
		final String tgt = target == null ? "" : target.trim();
		final int n = Math.max(0, Math.min(MAX_COUNT, count));
		switch (action)
		{
			case BUY:
			{
				if (item.isEmpty())
				{
					return new Checked(null, "buy без item: напиши точное название предмета (или используй restock, если просят просто закупиться)");
				}
				final AiKb.Item found = AiKb.resolveItem(item);
				if (found == null)
				{
					final String sug = suggestions(item);
					return new Checked(null, sug.isEmpty() ? "предмет «" + item + "» не найден в базе - уточни через kb или shop" : "«" + item + "» - непонятно, какой именно предмет" + sug + ". Выбери точное название (shop покажет, что продают рядом)");
				}
				if (AiKb.sellersOf(found.id()).isEmpty())
				{
					return new Checked(null, found.name() + " не продаётся у NPC (только дроп/крафт/рынок) - купить у торговца нельзя");
				}
				return new Checked(new AiGoals.Step(action, player, found.id(), Math.max(1, n), "", null), null);
			}
			case DEPOSIT:
			case WITHDRAW:
			{
				if (item.isEmpty() && (action == AiGoals.Action.DEPOSIT))
				{
					return new Checked(new AiGoals.Step(action, player, 0, 0, "", null), null);
				}
				if (item.isEmpty())
				{
					return new Checked(null, "withdraw без item: напиши, что взять со склада (точное название, см. status)");
				}
				final AiKb.Item found = AiKb.resolveItem(item);
				if (found == null)
				{
					return new Checked(null, "предмет «" + item + "» не найден в базе" + suggestions(item));
				}
				return new Checked(new AiGoals.Step(action, player, found.id(), n, "", null), null);
			}
			case GO_TO:
			{
				if (tgt.isEmpty())
				{
					return new Checked(null, "go_to без target: напиши ник игрока, имя NPC или город");
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, tgt, null), null);
			}
			case TELEPORT:
			{
				if (tgt.isEmpty())
				{
					return new Checked(null, "teleport без target: напиши город или место, куда лететь");
				}
				if (!AiErrand.isTeleportPlace(tgt))
				{
					return new Checked(null, "ни один телепортист не летает в «" + tgt + "» - напиши название города/места как в списке телепорта (Gludin, Dion, Giran, Elven Ruins...)");
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, tgt, null), null);
			}
			case TALK_NPC:
			{
				if (tgt.isEmpty())
				{
					return new Checked(null, "talk_npc без target: напиши имя NPC");
				}
				final List<AiKb.Npc> npcs = AiKb.findNpcs(tgt, 1);
				if (npcs.isEmpty())
				{
					return new Checked(null, "NPC «" + tgt + "» не найден в базе - уточни имя через kb");
				}
				if (AiSignsRules.riftNpc(npcs.get(0).id()))
				{
					// TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented.
					return new Checked(null, "к " + npcs.get(0).name() + " не пойду: это NPC Разлома между мирами, а туда боты пока не ходят (временно) - выбери другое дело");
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, tgt, null), null);
			}
			case CHOOSE:
			case ATTACK:
			case EMOTE:
			case REMEMBER_SKILL:
			{
				final String what = !tgt.isEmpty() ? tgt : item;
				if (what.isEmpty())
				{
					return new Checked(null, action.name().toLowerCase(Locale.ROOT) + " без target: " + switch (action)
					{
						case CHOOSE -> "напиши текст кнопки диалога или её номер";
						case ATTACK -> "напиши, кого атаковать (моб рядом или ник)";
						case EMOTE -> "напиши эмоцию (hello, bow, dance...)";
						default -> "напиши название навыка";
					});
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, what, null), null);
			}
			case EQUIP:
			case UNEQUIP:
			case USE_ITEM:
			{
				final String what = !item.isEmpty() ? item : tgt;
				if (what.isEmpty())
				{
					return new Checked(null, action.name().toLowerCase(Locale.ROOT) + " без item: напиши вещь (точное название - в status)");
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, what, null), null);
			}
			case USE_SKILL:
			{
				if (item.isEmpty())
				{
					return new Checked(null, "use_skill без item: напиши название умения");
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, item + AiGoals.ARG_SEP + tgt, null), null);
			}
			case SELL_BUFFS:
			case BUY_BUFFS:
			{
				// Phase 2: count = the player's price (adena, not items: up to millions), target = the town to meet in.
				if (!tgt.isEmpty() && (AiBuffs.townOf(tgt) < 0))
				{
					return new Checked(null, action.name().toLowerCase(Locale.ROOT) + ": «" + tgt + "» - не город; напиши город встречи (Gludin, Dion, Giran...) или оставь target пустым, если встреча здесь");
				}
				return new Checked(new AiGoals.Step(action, player, 0, Math.max(0, Math.min(9_999_999, count)), tgt, null), null);
			}
			case POWER:
			{
				return new Checked(null, "такого действия нет"); // ADR-0037: a power only through fromPlan (power_<verb>, the owner's right).
			}
			case DO_SKILL:
			{
				if (AiSkills.findLearned(tgt.isEmpty() ? item : tgt) == null)
				{
					return new Checked(null, "навыка «" + (tgt.isEmpty() ? item : tgt) + "» нет среди выученных - " + AiSkills.learnedLine());
				}
				return new Checked(new AiGoals.Step(action, player, 0, 0, tgt.isEmpty() ? item : tgt, null), null);
			}
			default:
			{
				return new Checked(new AiGoals.Step(action, player), null);
			}
		}
	}

	private static String suggestions(String text)
	{
		final List<String> names = new ArrayList<>();
		for (AiKb.Item i : AiKb.findItems(text, 4))
		{
			names.add(i.name());
		}
		return names.isEmpty() ? "" : " (подходят: " + String.join(", ", names) + ")";
	}
}
