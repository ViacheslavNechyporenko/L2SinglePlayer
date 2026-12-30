/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The bot's hands (R5-S): NPC dialogs as a player's click (hook H5), equip / use items / skills / attack / pickup / emotes.
 * Body file: calls the Mobius core.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.data.xml.RecipeData;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.item.recipe.RecipeList;
import org.l2jmobius.gameserver.handler.BypassHandler;
import org.l2jmobius.gameserver.handler.IBypassHandler;
import org.l2jmobius.gameserver.handler.IItemHandler;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.RecipeManager;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.network.serverpackets.SocialAction;

/**
 * R5-S (ARCHITECTURE 18e): the bot's hands - what any player can do with the mouse and the keyboard, through the same core calls the
 * client packets make. Body file (calls the core): the NPC click ({@code WorldObject#onAction}, twice: select, then talk - the
 * datapack NpcClick handler), the dialog buttons ({@code Npc#onBypassFeedback} for {@code npc_<id>_...}, a "link" page through
 * NpcHtmlMessage like RequestLinkHtml, other bypasses through {@code BypassHandler} like RequestBypassToServer), equip / unequip
 * ({@code Player#useEquippableItem}), item use ({@code IItemHandler#onItemUse}), skills ({@code Player#useMagic}), attack (AI
 * intention / {@code onForcedAttack} on a player), pickup ({@code Player#doPickupItem}), emotes ({@code SocialAction}).
 * <p>
 * Dialogs: a bot has no client, so the NPC's html window is caught by the core hook H5 ({@code Player#sendPacket}: a client-less
 * player's NpcHtmlMessage -> {@link #onHtml}); the window is parsed into text and buttons, which the model sees in its state
 * («Открыт диалог с ...») and chooses from with the action {@code choose}.
 * <p>
 * Every method returns an honest outcome sentence (it goes to the journal and to the player who asked).
 */
final class AiAct
{
	/** A dialog button: number as shown to the model, label, raw action (bypass / link). */
	record Option(int n, String label, String action)
	{
	}

	/** The last NPC window a bot got. */
	record Dialog(int npcObjectId, String npcName, String text, List<Option> options, long time)
	{
		String forPrompt()
		{
			final StringBuilder sb = new StringBuilder("Открыт диалог с ").append(npcName).append(": «").append(text).append("»");
			if (!options.isEmpty())
			{
				sb.append(" Кнопки:");
				for (Option o : options)
				{
					sb.append(' ').append(o.n()).append(") ").append(o.label()).append(';');
				}
				sb.append(" (выбрать: plan choose, target = текст кнопки)");
			}
			return sb.toString();
		}
	}

	/** Dialogs older than this are closed (a player's window closes when he walks away / does something else). */
	static final long DIALOG_TTL = 3 * 60_000L;
	private static final int TEXT_MAX = 400;
	private static final int PICKUP_RANGE = 600;
	private static final int ATTACK_RANGE = 1500;

	private static final Pattern LINK = Pattern.compile("<a\\s[^>]*action=\"(bypass(?:\\s+-h)?\\s+[^\"]+|link\\s+[^\"]+)\"[^>]*>(.*?)</a>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
	private static final Pattern BUTTON = Pattern.compile("<button\\s[^>]*?(?:value=\"([^\"]*)\"[^>]*?action=\"(bypass(?:\\s+-h)?\\s+[^\"]+|link\\s+[^\"]+)\"|action=\"(bypass(?:\\s+-h)?\\s+[^\"]+|link\\s+[^\"]+)\"[^>]*?value=\"([^\"]*)\")[^>]*>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
	private static final Pattern TAG = Pattern.compile("<[^>]+>");

	private static final Map<String, Dialog> DIALOGS = new ConcurrentHashMap<>();

	/** Core 06.12 (owner quiz 06.12): the last button a bot pressed - when, at which NPC, its label and command (the RIFT debug line). */
	record Choice(long time, String npcName, String label, String command)
	{
	}

	private static final Map<String, Choice> CHOICES = new ConcurrentHashMap<>();

	/** Social actions of RequestSocialAction (ids 2..13): words a player uses -> id. */
	private static final Object[][] EMOTES =
	{
		{"hello|privet|zdravstv|greet|helo|hi", 2},
		{"victory|pobed|ura", 3},
		{"charge|v boy|vboy|vpered|ataka|advance", 4},
		{"no|net|ne soglas", 5},
		{"yes|da|soglas|kivn", 6},
		{"bow|poklon|klanyay", 7},
		{"unaware|pozhm|plech|hz|ne znayu", 8},
		{"waiting|razmin|zhdu|skuch", 9},
		{"laugh|smeh|smeys|rzhu|lol|haha", 10},
		{"applause|aplod|hlop", 11},
		{"dance|tanc|tanec|tants|tanets|stanc|stants|potanc|potants|plyas|plyash", 12},
		{"sad|plach|grust|sorrow|slez", 13}
	};

	private AiAct()
	{
	}

	// ---------------------------------------------------------------- dialogs

	/** Core hook H5 (through AiBotManager): an NPC window sent to a client-less bot. */
	static void onHtml(AiBot bot, NpcHtmlMessage msg)
	{
		final String html = msg.getHtml();
		if ((bot == null) || (html == null))
		{
			return;
		}
		final int npcObjectId = msg.getNpcObjId();
		final WorldObject obj = npcObjectId > 0 ? World.findObject(npcObjectId) : null;
		final Dialog old = DIALOGS.get(bot.getName());
		final String npcName = obj instanceof Npc npc ? npc.getName() : (old != null ? old.npcName() : "окно");
		final Dialog dialog = parse(npcObjectId > 0 ? npcObjectId : (old != null ? old.npcObjectId() : 0), npcName, html);
		DIALOGS.put(bot.getName(), dialog);
		if (AiDebugLog.on(bot.getName()))
		{
			AiDebugLog.log(bot.getName(), "NPC", "DIALOG " + dialog.forPrompt());
		}
	}

	static Dialog parse(int npcObjectId, String npcName, String html)
	{
		final List<Option> options = new ArrayList<>();
		final Matcher m = LINK.matcher(html);
		while (m.find())
		{
			addOption(options, clean(m.group(2)), m.group(1));
		}
		final Matcher b = BUTTON.matcher(html);
		while (b.find())
		{
			addOption(options, clean(b.group(1) != null ? b.group(1) : b.group(4)), b.group(2) != null ? b.group(2) : b.group(3));
		}
		String text = clean(LINK.matcher(html).replaceAll(" ").replaceAll("(?is)<button[^>]*>", " "));
		if (text.length() > TEXT_MAX)
		{
			text = text.substring(0, TEXT_MAX - 1) + "…";
		}
		return new Dialog(npcObjectId, npcName, text, List.copyOf(options), System.currentTimeMillis());
	}

	private static void addOption(List<Option> options, String label, String action)
	{
		if ((label == null) || label.isBlank() || (action == null))
		{
			return;
		}
		for (Option o : options)
		{
			if (o.action().equals(action.trim()))
			{
				return;
			}
		}
		options.add(new Option(options.size() + 1, label, action.trim()));
	}

	private static String clean(String html)
	{
		return html == null ? "" : TAG.matcher(html.replace("<br>", " ").replace("<br1>", " ")).replaceAll(" ").replace("&nbsp;", " ").replace("&quot;", "\"").replaceAll("\\s+", " ").trim();
	}

	/** The bot's open dialog (null if none or too old). */
	static Dialog dialog(AiBot bot)
	{
		final Dialog d = DIALOGS.get(bot.getName());
		return (d == null) || ((System.currentTimeMillis() - d.time()) > DIALOG_TTL) ? null : d;
	}

	/** A dialog that came at or after {@code since} (the answer to a click). */
	static Dialog dialogSince(AiBot bot, long since)
	{
		final Dialog d = DIALOGS.get(bot.getName());
		return (d == null) || (d.time() < since) ? null : d;
	}

	static void closeDialog(AiBot bot)
	{
		DIALOGS.remove(bot.getName());
	}

	/**
	 * Core 06.12 (owner quiz 06.12): the last button the bot pressed in a dialog, short - "«label» at NPC (command) N s ago" - or "-" (the
	 * RIFT debug line: how the bot got into the Dimensional Rift).
	 */
	static String lastChoice(AiBot bot)
	{
		final Choice c = CHOICES.get(bot.getName());
		if (c == null)
		{
			return "-";
		}
		return "«" + c.label() + "» at " + c.npcName() + " (" + c.command() + ") " + ((System.currentTimeMillis() - c.time()) / 1000) + " s ago";
	}

	/**
	 * Clicks the NPC like a player: the first click selects it, the second one talks (NpcClick: first-talk event of a script or
	 * the NPC's chat window). The window comes back through the hook H5 - sometimes a moment later (scripts answer async).
	 * @return {@code null} if clicked, else why not
	 */
	static String click(AiBot bot, Npc npc)
	{
		final Player me = bot.getPlayer();
		if ((me == null) || (npc == null))
		{
			return "не в игре";
		}
		if (me.isSitting())
		{
			me.standUp();
		}
		if (!npc.isInsideRadius3D(me, Npc.INTERACTION_DISTANCE))
		{
			return "до " + npc.getName() + " далеко (" + (int) me.calculateDistance3D(npc) + " шагов) - говорить можно только вплотную";
		}
		if (me.getTarget() != npc)
		{
			npc.onAction(me, true); // Select.
		}
		npc.onAction(me, true); // Talk.
		return null;
	}

	/**
	 * Presses a button of the open dialog, like a player's click: by its number or text ("Teleport into the ruins", "2").
	 * @return honest outcome
	 */
	static String choose(AiBot bot, String what)
	{
		final Player me = bot.getPlayer();
		final Dialog d = dialog(bot);
		if (me == null)
		{
			return "не в игре";
		}
		if (d == null)
		{
			return "не выбрал «" + what + "»: никакой диалог не открыт - сначала поговори с NPC (talk_npc)";
		}
		final Option o = findOption(d, what);
		if (o == null)
		{
			final List<String> labels = new ArrayList<>();
			for (Option x : d.options())
			{
				labels.add(x.label());
			}
			return "не выбрал «" + what + "»: в диалоге с " + d.npcName() + " нет такой кнопки (есть: " + String.join(", ", labels) + ")";
		}
		final WorldObject obj = d.npcObjectId() > 0 ? World.findObject(d.npcObjectId()) : null;
		final Npc npc = obj instanceof Npc n ? n : null;
		if ((npc != null) && !npc.isInsideRadius3D(me, Npc.INTERACTION_DISTANCE))
		{
			return "не выбрал «" + o.label() + "»: отошёл от " + npc.getName() + " (" + (int) me.calculateDistance3D(npc) + " шагов) - нужно подойти снова";
		}
		final long before = System.currentTimeMillis();
		final String from = AiBot.pos(me);
		final int adena = me.getAdena();
		final String action = o.action();
		if (!action.startsWith("link ") && AiSignsRules.riftEntry(action))
		{
			// TEMPORARY (owner quiz 06.12): remove when the Dimensional Rift is implemented.
			final String command = action.replaceFirst("^bypass\\s+(-h\\s+)?", "").trim();
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "RIFT", "refused «" + o.label() + "» at " + d.npcName() + " (" + command + ")");
			}
			return "не выбрал «" + o.label() + "»: в Разлом между мирами боты пока не ходят (временно)";
		}
		CHOICES.put(bot.getName(), new Choice(before, d.npcName(), o.label(), action.startsWith("link ") ? action : action.replaceFirst("^bypass\\s+(-h\\s+)?", "").trim()));
		if (action.startsWith("link "))
		{
			final NpcHtmlMessage msg = new NpcHtmlMessage(d.npcObjectId());
			msg.setFile(me, "data/html/" + action.substring(5).trim());
			me.sendPacket(msg); // A client-less bot: the hook H5 hands the page to onHtml.
		}
		else
		{
			final String command = action.replaceFirst("^bypass\\s+(-h\\s+)?", "").trim();
			if (command.startsWith("npc_"))
			{
				final int end = command.indexOf('_', 5);
				if ((npc == null) || (end < 0))
				{
					return "не выбрал «" + o.label() + "»: NPC этого окна больше нет рядом";
				}
				npc.onBypassFeedback(me, command.substring(end + 1));
			}
			else
			{
				final IBypassHandler handler = BypassHandler.getInstance().getHandler(command);
				if (handler == null)
				{
					return "не выбрал «" + o.label() + "»: такую кнопку игра не обрабатывает (" + command + ")";
				}
				handler.onCommand(command, me, npc);
			}
		}
		bot.finishTeleportIfNeeded();
		final StringBuilder out = new StringBuilder("выбрал «" + o.label() + "» у " + d.npcName());
		final int paid = adena - me.getAdena();
		if (paid > 0)
		{
			out.append(", заплатил ").append(paid).append(" адены");
		}
		else if (paid < 0)
		{
			out.append(", получил ").append(-paid).append(" адены");
		}
		final String to = AiBot.pos(me);
		if (!to.equals(from) && (Math.hypot(me.getX() - parseX(from), me.getY() - parseY(from)) > 1000))
		{
			bot.getMove().reset();
			closeDialog(bot);
			final String area = AiRoutes.areaName(me.getX(), me.getY());
			out.append(" - меня перенесло").append(area.isEmpty() ? "" : " (" + area + ")");
			return out.toString();
		}
		final Dialog next = dialogSince(bot, before);
		if (next != null)
		{
			out.append(". ").append(next.forPrompt());
		}
		return out.toString();
	}

	private static int parseX(String pos)
	{
		return Integer.parseInt(pos.split(",")[0].trim());
	}

	private static int parseY(String pos)
	{
		return Integer.parseInt(pos.split(",")[1].trim());
	}

	static Option findOption(Dialog d, String what)
	{
		final String w = what == null ? "" : what.trim();
		if (w.matches("\\d+"))
		{
			final int n = Integer.parseInt(w);
			for (Option o : d.options())
			{
				if (o.n() == n)
				{
					return o;
				}
			}
		}
		final String q = AiKb.norm(w);
		Option best = null;
		int bestScore = 0;
		for (Option o : d.options())
		{
			final String label = AiKb.norm(o.label());
			int s = 0;
			if (label.equals(q))
			{
				s = 1000;
			}
			else if (!q.isEmpty() && (label.contains(q) || q.contains(label)))
			{
				s = 500 + Math.min(label.length(), q.length());
			}
			else
			{
				for (String word : q.split(" "))
				{
					if ((word.length() >= 3) && (" " + label + " ").contains(" " + word))
					{
						s += 10;
					}
				}
			}
			if (s > bestScore)
			{
				bestScore = s;
				best = o;
			}
		}
		return best;
	}

	// ---------------------------------------------------------------- items

	/** Words players use for "a weapon" / "armor" when they do not name the item. */
	private static boolean meansWeapon(String q)
	{
		return q.matches(".*\\b(oruzh\\w*|orujie|weapon|mech\\w*|sword|kinzhal|dagger|luk|bow|posoh|staff|dubin\\w*|blunt|kopy\\w*|pole|kastet\\w*|fist)\\b.*");
	}

	/**
	 * An item of the bag by the player's words: the exact name, the name inside the words or the words inside the name, "оружие /
	 * меч" = a weapon (the best by price) - only among items that pass the filter.
	 */
	static Item findBagItem(Player me, String text, Predicate<Item> filter)
	{
		final String q = AiKb.norm(text);
		Item best = null;
		int bestScore = 0;
		for (Item item : me.getInventory().getItems())
		{
			if (!filter.test(item))
			{
				continue;
			}
			final String name = AiKb.norm(item.getName());
			int s = 0;
			if (name.equals(q))
			{
				s = 1000;
			}
			else if (!q.isEmpty() && (q.contains(name) || name.contains(q)))
			{
				s = 500 + name.length();
			}
			else
			{
				for (String w : q.split(" "))
				{
					if ((w.length() >= 3) && name.contains(w))
					{
						s += 20;
					}
				}
				if ((s == 0) && meansWeapon(q) && item.isWeapon())
				{
					s = 5 + Math.min(4, item.getTemplate().getReferencePrice() / 100_000);
				}
			}
			if (s > bestScore)
			{
				bestScore = s;
				best = item;
			}
		}
		return best;
	}

	static String equip(AiBot bot, String what)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final Item item = findBagItem(me, what, i -> i.isEquipable() && !i.isEquipped());
		if (item == null)
		{
			final Item worn = findBagItem(me, what, i -> i.isEquipable() && i.isEquipped());
			return worn != null ? worn.getName() + " уже на мне" : "не надел «" + what + "»: в сумке нет такой вещи, которую можно надеть";
		}
		if (!AiSocial.mayChange(me, item))
		{
			return "не надел " + item.getName() + ": в руках проклятое оружие, его не сменить"; // ADR-0055: the core's UseItem rule.
		}
		me.useEquippableItem(item, true);
		bot.manualGear();
		return item.isEquipped() ? "надел " + item.getName() : "не смог надеть " + item.getName() + " (игра не дала: класс, грейд или вес)";
	}

	static String unequip(AiBot bot, String what)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final Item item = findBagItem(me, what, i -> i.isEquipped());
		if (item == null)
		{
			return "не снял «" + what + "»: на мне такого нет";
		}
		if (!AiSocial.mayChange(me, item))
		{
			return "не снял " + item.getName() + ": в руках проклятое оружие, его не снять"; // ADR-0055: the core's UseItem rule.
		}
		me.useEquippableItem(item, true);
		bot.manualGear();
		return item.isEquipped() ? "не смог снять " + item.getName() : "снял " + item.getName();
	}

	/**
	 * Owner report 11.12 (quiz 11.12: "everything, like a player"): may the bot use an item now - the condition of the core's UseItem
	 * packet (stunned, paralyzed, sleeping, control blocked, dead). The item handlers do not check it themselves, so every direct
	 * {@code IItemHandler#onItemUse} of the module asks here first (the core's auto use has the same check of its own).
	 */
	static boolean canUseItems(Player me)
	{
		return (me != null) && !me.isStunned() && !me.isParalyzed() && !me.isSleeping() && !me.isControlBlocked() && !me.isAlikeDead();
	}

	/** Uses an item of the bag like a double click: potions, scrolls, elixirs, recipes, boxes (its item handler). */
	static String useItem(AiBot bot, String what)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		if (!canUseItems(me))
		{
			return "не использовал «" + what + "»: сейчас не могу (стан, сон, паралич или страх)";
		}
		final Item item = findBagItem(me, what, i -> !i.isEquipped());
		if (item == null)
		{
			return "не использовал «" + what + "»: в сумке такого нет";
		}
		if (item.isEquipable())
		{
			return equip(bot, item.getName());
		}
		if (item.getEtcItem() == null)
		{
			return "не использовал " + item.getName() + ": это нельзя использовать";
		}
		final IItemHandler handler = ItemHandler.getInstance().getHandler(item.getEtcItem());
		if (handler == null)
		{
			return "не использовал " + item.getName() + ": это нельзя использовать";
		}
		final int before = item.getCount();
		final boolean ok = handler.onItemUse(me, item, false);
		bot.finishTeleportIfNeeded();
		return ok ? "использовал " + item.getName() + (before > 1 ? " (осталось " + Math.max(0, item.getCount()) + ")" : "") : "не использовал " + item.getName() + " (игра не дала: откат, бой или условие)";
	}

	/**
	 * ADR-0146 (Q216 cond 6: seven Journeyman Rings, Q221 cond 8: the Key of Titan - the quest gives a recipe and waits for the thing made
	 * by it): one piece by a recipe of the bot's own book, as a player does - the recipe of the bag is written into the book first (the
	 * item's handler: Create Item, its level, a free line), then the core's "make" (materials, MP, the level are checked there).
	 * @param recipeItem the recipe as an item of the bag (3024 Recipe: Journeyman Ring)
	 * @return what happened; "сделал ..." - the piece is in the bag
	 */
	static String makeByRecipe(AiBot bot, int recipeItem)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final RecipeList list = RecipeData.getInstance().getRecipeByItemId(recipeItem);
		final AiKb.Item scroll = AiKb.getItem(recipeItem);
		if ((list == null) || (scroll == null))
		{
			return "не сделал: рецепта " + recipeItem + " нет";
		}
		if (!me.hasRecipeList(list.getId()))
		{
			final String said = useItem(bot, scroll.name());
			if (!me.hasRecipeList(list.getId()))
			{
				return "не сделал: " + scroll.name() + " не записался в книгу рецептов (" + said + ")";
			}
		}
		if (me.isInCombat() || me.isCrafting() || me.isInStoreMode() || me.isProcessingTransaction())
		{
			return "не сделал по " + scroll.name() + ": сейчас не могу (бой, торговля)";
		}
		final long before = me.getInventory().getInventoryItemCount(list.getItemId(), -1);
		RecipeManager.getInstance().requestMakeItem(me, list.getId());
		final long made = me.getInventory().getInventoryItemCount(list.getItemId(), -1) - before;
		return made > 0 ? "сделал по " + scroll.name() + " (" + made + " шт.)" : "не сделал по " + scroll.name() + " (игра не дала: материалы, MP или уровень Create Item; MP " + (int) me.getCurrentMp() + ")";
	}

	/** ADR-0147: puts on an item of the bag (a hair accessory from a quest); false - not in the bag, worn already or the game refused. */
	static boolean wear(AiBot bot, int itemId)
	{
		final Player me = bot.getPlayer();
		final Item item = me == null ? null : me.getInventory().getItemByItemId(itemId);
		if ((item == null) || item.isEquipped() || me.isDead())
		{
			return false;
		}
		me.useEquippableItem(item, true);
		return item.isEquipped();
	}

	/** What the bot holds in its hands (for the state: «почему без оружия?»). */
	static String weaponText(Player me)
	{
		final Item weapon = me.getActiveWeaponInstance();
		final Item fights = AiSocial.fightWeapon(me);
		if ((fights != null) && !fights.isEquipped())
		{
			return (weapon == null ? "ничего" : weapon.getName()) + "; моё оружие " + fights.getName() + " (теневое) в сумке: в городе снимаю, чтобы не тратить его минуты, на выходе надену"; // ADR-0107
		}
		if (weapon != null)
		{
			return weapon.getName();
		}
		final List<String> weapons = new ArrayList<>();
		for (Item item : me.getInventory().getItems())
		{
			if (item.isWeapon() && (weapons.size() < 3))
			{
				weapons.add(item.getName());
			}
		}
		return "нет (без оружия)" + (weapons.isEmpty() ? "" : "; в сумке оружие: " + String.join(", ", weapons));
	}

	// ---------------------------------------------------------------- skills, attack, pickup, emotes

	static String useSkill(AiBot bot, String skillName, String targetName)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final String q = AiKb.norm(skillName);
		Skill best = null;
		int bestScore = 0;
		for (Skill s : me.getAllSkills())
		{
			if (s.isPassive())
			{
				continue;
			}
			final String n = AiKb.norm(s.getName());
			final int score = n.equals(q) ? 1000 : (!q.isEmpty() && (n.contains(q) || q.contains(n))) ? 500 + n.length() : 0;
			if (score > bestScore)
			{
				bestScore = score;
				best = s;
			}
		}
		if (best == null)
		{
			return "не применил «" + skillName + "»: такого умения у меня нет";
		}
		final Creature target = findCreature(me, targetName);
		if ((targetName != null) && !targetName.isBlank() && (target == null))
		{
			return "не применил " + best.getName() + ": не вижу рядом «" + targetName + "»";
		}
		// Core 15.11b: the ore is topped up on the next town trip only - say what is missing instead of "on reuse or no MP".
		if (!AiBuffs.hasReagents(me, best))
		{
			return "не применил " + best.getName() + ": нет " + AiBrain.itemName(best.getItemConsumeId()) + " (нужно " + best.getItemConsumeCount() + ", докуплю в следующий заход в город)";
		}
		if (me.isSitting())
		{
			me.standUp();
		}
		me.setTarget(target != null ? target : me.getTarget() != null ? me.getTarget() : me);
		final boolean ok = me.useMagic(best, false, false);
		return ok ? "применил " + best.getName() + (target != null ? " на " + target.getName() : "") : "не применил " + best.getName() + " (откат, мало MP или нельзя на эту цель)";
	}

	/** A player online near by name, or a monster / NPC near by name (the nearest), or "себя/me". */
	static Creature findCreature(Player me, String name)
	{
		if ((name == null) || name.isBlank())
		{
			return null;
		}
		final String q = AiKb.norm(name);
		if (q.matches("(sebya|sebe|me|self|ya)"))
		{
			return me;
		}
		final Player p = World.getPlayer(name.trim());
		if ((p != null) && (me.calculateDistance2D(p) <= ATTACK_RANGE))
		{
			return p;
		}
		Creature best = null;
		double bestD = ATTACK_RANGE;
		for (Creature c : World.getVisibleObjectsInRange(me, Creature.class, ATTACK_RANGE))
		{
			final String n = AiKb.norm(c.getName());
			if (!c.isDead() && (n.equals(q) || n.contains(q) || q.contains(n)) && (me.calculateDistance2D(c) < bestD))
			{
				bestD = me.calculateDistance2D(c);
				best = c;
			}
		}
		return best;
	}

	static String attack(AiBot bot, String targetName)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final Creature target = findCreature(me, targetName);
		if ((target == null) || (target == me))
		{
			return "не напал: не вижу рядом «" + targetName + "»";
		}
		if (me.isSitting())
		{
			me.standUp();
		}
		if (target instanceof Player other)
		{
			// ADR-0089 (owner 20.12: "they must not attack their own"): an order never turns a bot on its party, clan or alliance.
			final String refusal = AiAssist.refusal(me, other);
			if (refusal != null)
			{
				return refusal;
			}
			me.setTarget(other);
			other.onForcedAttack(me); // Ctrl+click, the same call as the client's AttackRequest.
			return "напал на " + other.getName();
		}
		if (target instanceof Attackable mob)
		{
			bot.attack(mob);
			return "атакую " + mob.getName();
		}
		return "не напал на " + target.getName() + ": на него нельзя напасть";
	}

	static String pickup(AiBot bot)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final Item item = World.getFirstVisibleObjectInRange(me, Item.class, PICKUP_RANGE, i -> i.isSpawned() && AiPkDrop.free(i, me)); // Core 03.12
		if (item == null)
		{
			return "поднимать нечего - рядом на земле ничего моего нет";
		}
		if (me.calculateDistance2D(item) > 60)
		{
			me.getAI().setIntentionPickUp(item); // Walks there and picks it up, like a click on the item.
			return "иду поднимать " + item.getName();
		}
		final AiPkDrop.Drop drop = AiPkDrop.of(item);
		me.doPickupItem(item);
		if ((drop != null) && !item.isSpawned())
		{
			AiPkDrop.onPicked(bot, me, drop); // Core 03.12: a player's death drop - its own, a friend's (give back?), a stranger's.
		}
		return "поднял " + item.getName();
	}

	/** Pure: the social action of a word, 0 - none. The longest match wins (ADR-0094: "dance" begins with "da" - she nodded instead). */
	static int emoteId(String what)
	{
		final String q = AiKb.norm(what);
		int id = 0;
		int best = 0;
		for (Object[] e : EMOTES)
		{
			final Matcher m = Pattern.compile("\\b(" + e[0] + ")").matcher(q);
			while (m.find())
			{
				if ((m.end() - m.start()) > best)
				{
					best = m.end() - m.start();
					id = (Integer) e[1];
				}
			}
		}
		return id;
	}

	static String emote(AiBot bot, String what)
	{
		final Player me = bot.getPlayer();
		if (me == null)
		{
			return "не в игре";
		}
		final int id = emoteId(what);
		if (id == 0)
		{
			return "не понял, какую эмоцию показать («" + what + "»): hello, bow, yes, no, laugh, dance, victory, charge, applause, sad, unaware, waiting";
		}
		if (me.isSitting() || me.isMoving())
		{
			me.stopMove(null);
		}
		me.broadcastPacket(new SocialAction(me.getObjectId(), id));
		return "показал эмоцию (" + what.toLowerCase(Locale.ROOT) + ")";
	}

	// ---------------------------------------------------------------- Core 06.11b: hands for behaviour skills (AiBehavior) and the GM panel

	/**
	 * A monster around {@code center} for a behaviour step: {@code filter} free (fights nobody) / any / aggressive /
	 * attacking_leader (its target is {@code center}) / attacking_me; {@code name} a part of its name or empty; not one of
	 * {@code skip}; not more than 6 levels above the bot. The nearest to the bot.
	 */
	static org.l2jmobius.gameserver.entity.actor.instance.Monster findMonster(Player me, Player center, int radius, String filter, String name, java.util.Set<Integer> skip)
	{
		final String q = name == null ? "" : AiKb.norm(name);
		org.l2jmobius.gameserver.entity.actor.instance.Monster best = null;
		double bestD = Double.MAX_VALUE;
		for (org.l2jmobius.gameserver.entity.actor.instance.Monster m : World.getVisibleObjectsInRange(center, org.l2jmobius.gameserver.entity.actor.instance.Monster.class, radius))
		{
			if (m.isDead() || !m.isTargetable() || skip.contains(m.getObjectId()) || (m.getLevel() > (me.getLevel() + 6)))
			{
				continue;
			}
			if (!q.isEmpty() && !AiKb.norm(m.getName()).contains(q))
			{
				continue;
			}
			final WorldObject t = m.getTarget();
			final boolean engaged = m.isInCombat() || (t instanceof org.l2jmobius.gameserver.entity.actor.Playable);
			final boolean fits = switch (filter == null ? "free" : filter)
			{
				case "any" -> true;
				case "aggressive" -> m.isAggressive() && !engaged;
				case "attacking_leader" -> t == center;
				case "attacking_me" -> t == me;
				default -> !engaged;
			};
			if (!fits)
			{
				continue;
			}
			final double d = me.calculateDistance2D(m);
			if (d < bestD)
			{
				bestD = d;
				best = m;
			}
		}
		return best;
	}

	/** A player near the bot by name (empty = the nearest other one, not the leader and not a bot), or {@code null}. */
	static Player findPlayer(Player me, String name, int radius, String leader)
	{
		if ((name != null) && !name.isBlank())
		{
			final Player p = World.getPlayer(name.trim());
			return (p != null) && p.isOnline() && (me.calculateDistance2D(p) <= radius) ? p : null;
		}
		Player best = null;
		double bestD = radius;
		for (Player p : World.getVisibleObjectsInRange(me, Player.class, radius))
		{
			if ((p == me) || p.getName().equalsIgnoreCase(leader) || p.isDead())
			{
				continue;
			}
			final double d = me.calculateDistance2D(p);
			if (d < bestD)
			{
				bestD = d;
				best = p;
			}
		}
		return best;
	}

	/** Attacks a creature like a click (a monster) or Ctrl+click (a player - PvP), as {@link #attack(AiBot, String)}. */
	static void attackCreature(AiBot bot, Creature target)
	{
		final Player me = bot.getPlayer();
		if ((me == null) || (target == null) || (target == me) || target.isDead())
		{
			return;
		}
		if (me.isSitting())
		{
			me.standUp();
		}
		if (target instanceof Player other)
		{
			me.setTarget(other);
			other.onForcedAttack(me);
			return;
		}
		bot.attack(target);
	}

	/** Says a line on a channel: near (local), shout, party, whisper (to {@code to}). */
	static void speak(Player me, String channel, Player to, String text)
	{
		switch (channel == null ? "near" : channel)
		{
			case "shout" -> AiSocial.shout(me, text);
			case "party" -> AiSocial.say(me, org.l2jmobius.gameserver.network.enums.ChatType.PARTY, text);
			case "whisper" ->
			{
				if (to != null)
				{
					AiSocial.whisper(me, to, text);
				}
				else
				{
					AiSocial.sayNear(me, text);
				}
			}
			default -> AiSocial.sayNear(me, text);
		}
	}
}
