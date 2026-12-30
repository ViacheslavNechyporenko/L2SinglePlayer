/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0103 (owner quiz 24.12: "if the owner has no better weapon by grade or by strength - ask again whether he really wants to break
 * this piece, there is no spare; and let him think"): a crystallizer bot asks a live player once before it takes his last piece of a
 * kind. A piece given while the player holds a better (or the same) one of the same place is taken without a question; the last one is
 * left in his hands, the bot names it and waits for his "yes" - the next trade takes it. A bot does not ask itself and another bot: their
 * pieces come out of AiCrystal.candidates (surplus only). Memory only. Logic only: no Mobius core API - KB data, the getters of
 * Player / Item. The family AiCrystal: reached from outside only through AiCrystalDeal.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.item.instance.Item;

final class AiCrystalAsk
{
	/** The player's "yes" to a doubted piece holds this long, ms (the wait of his trade - AiCrystalDeal.ASK_MS). */
	static final long SURE_MS = 5 * 60_000L;

	static final String SAY_SURE = "Погоди. %s - лучше или такой же вещи на это место я у тебя не вижу, запасной нет. Точно разбить? Напиши «да» и положи ещё раз.";
	static final String SAY_SURE_OK = "Как скажешь. Открой трейд и клади - разобью.";

	/** One piece of gear as the rule sees it (pure): where it is worn, its grade, its reference price (the strength inside a grade). */
	record Piece(String slot, boolean full, int grade, int price)
	{
	}

	/** The pieces a crystallizer doubted ({@code sure} - the player said "yes" at {@code at}). */
	private record Doubt(Set<Integer> objects, List<String> names, boolean sure, long at)
	{
	}

	private static final Map<String, Doubt> DOUBTS = new ConcurrentHashMap<>();

	private AiCrystalAsk()
	{
	}

	// ---------------------------------------------------------------- the rule (pure, tools\crystal_test)

	/** @return {@code other} is worn in the place of {@code piece} (a full body armor also covers the legs, and the other way round) */
	static boolean samePlace(Piece piece, Piece other)
	{
		if (piece.slot().equals(other.slot()))
		{
			return true;
		}
		return ("legs".equals(piece.slot()) && "chest".equals(other.slot()) && other.full()) || ("chest".equals(piece.slot()) && piece.full() && "legs".equals(other.slot()));
	}

	/** @return {@code other} is no worse than {@code piece}: a higher grade, or the same grade and not cheaper by the reference price */
	static boolean noWorse(Piece piece, Piece other)
	{
		return (other.grade() > piece.grade()) || ((other.grade() == piece.grade()) && (other.price() >= piece.price()));
	}

	/** @return the player keeps nothing for the place of {@code piece} that is no worse - breaking it leaves him without a spare */
	static boolean lastOne(Piece piece, List<Piece> others)
	{
		for (Piece o : others)
		{
			if (samePlace(piece, o) && noWorse(piece, o))
			{
				return false;
			}
		}
		return true;
	}

	// ---------------------------------------------------------------- a live player's pieces

	private static Piece pieceOf(int itemId)
	{
		final AiData.Gear g = AiData.getGear(AiCrystal.baseOf(itemId));
		return g == null ? null : new Piece(g.slot() == null ? "" : g.slot(), g.full(), g.grade(), g.price());
	}

	/**
	 * A piece the player put into the trade: is it his last one of its place?
	 * @param taken the object ids of this trade already looked at (they are leaving too - not a spare)
	 */
	static boolean lastOne(Player player, Item item, Set<Integer> taken)
	{
		final Piece piece = pieceOf(item.getId());
		if (piece == null)
		{
			return false; // Not gear of the knowledge base: nothing to compare with, no question.
		}
		final List<Piece> others = new ArrayList<>();
		for (Item i : player.getInventory().getItems())
		{
			final Piece o = (i.getObjectId() == item.getObjectId()) || taken.contains(i.getObjectId()) ? null : pieceOf(i.getId());
			if (o != null)
			{
				others.add(o);
			}
		}
		return lastOne(piece, others);
	}

	/** @return the player said "yes" to this very piece not long ago */
	static boolean sure(String key, int objectId, long now)
	{
		final Doubt d = DOUBTS.get(key);
		return (d != null) && d.sure() && ((now - d.at()) <= SURE_MS) && d.objects().contains(objectId);
	}

	/** The trade showed pieces that are the player's last ones: they wait for his word. */
	static void doubt(String key, Set<Integer> objects, List<String> names, long now)
	{
		DOUBTS.put(key, new Doubt(Set.copyOf(objects), List.copyOf(names), false, now));
	}

	/** @return the text of the question about the doubted pieces, {@code null} - none wait */
	static String question(String key)
	{
		final Doubt d = DOUBTS.get(key);
		return (d == null) || d.sure() ? null : String.format(SAY_SURE, String.join(", ", d.names()));
	}

	/** The player's line while a question waits: his "yes" lets the next trade take the pieces. @return the line was the answer */
	static boolean answer(String key, String text, long now)
	{
		final Doubt d = DOUBTS.get(key);
		if ((d == null) || d.sure() || ((now - d.at()) > SURE_MS))
		{
			if ((d != null) && ((now - d.at()) > SURE_MS))
			{
				DOUBTS.remove(key, d);
			}
			return false;
		}
		if (!AiBuffs.agrees(text))
		{
			return false; // Any other line goes on as usual; the question stays until it is old.
		}
		DOUBTS.put(key, new Doubt(d.objects(), d.names(), true, now));
		return true;
	}

	/** The order is over (the pieces came, the request went old): nothing waits. */
	static void forget(String key)
	{
		DOUBTS.remove(key);
	}
}
