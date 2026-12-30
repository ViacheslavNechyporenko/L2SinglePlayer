/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-1005 (owner 28.12: "every time I change the buffer, the GM shop, the Luxury shop - they must know what has appeared and what
 * is gone"): what a shop of the owner's pages sells now against what it sold a moment before.
 * Logic file: only the JDK - no core, no world.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.logging.Logger;

/**
 * The bots do not keep a list of a shop of their own: a price, a buff, a good is asked from the shop's live record at every
 * decision (AiBufferStock.stock, AiMultisell.gmPrice, AiTraders.price), so a thing the owner added is seen at the next look and a
 * thing he took away is not asked for any more. This file is the trace of it: at every save - one line of the server log with what
 * appeared and what is gone, the last {@value #KEEP} of them for the pages, and a counter the bots' own memories may watch.
 */
final class AiShopNews
{
	private static final Logger LOGGER = Logger.getLogger(AiShopNews.class.getName());
	static final int KEEP = 50;
	/** A line names this many things of each kind, the rest - by a count. */
	static final int NAMED = 8;

	private static final Deque<String> RECENT = new ArrayDeque<>();
	private static int _version;

	private AiShopNews()
	{
	}

	/**
	 * A shop was saved.
	 * @param shop "NPC buffer", "GM shop", "Luxury shop"
	 * @param before the ids it sold (to the bots) before the save
	 * @param after the ids it sells now
	 * @param name the name of an id for the line, {@code null} - the ids alone
	 * @return the line, {@code null} - nothing appeared and nothing is gone
	 */
	static synchronized String tell(String shop, Collection<Integer> before, Collection<Integer> after, IntFunction<String> name)
	{
		final TreeSet<Integer> added = new TreeSet<>(after == null ? List.of() : after);
		final TreeSet<Integer> gone = new TreeSet<>(before == null ? List.of() : before);
		if (before != null)
		{
			added.removeAll(before);
		}
		if (after != null)
		{
			gone.removeAll(after);
		}
		if (added.isEmpty() && gone.isEmpty())
		{
			return null;
		}
		final String line = shop + ": " + (added.isEmpty() ? "" : "appeared " + list(added, name)) + (added.isEmpty() || gone.isEmpty() ? "" : "; ") + (gone.isEmpty() ? "" : "gone " + list(gone, name));
		_version++;
		RECENT.addLast(line);
		while (RECENT.size() > KEEP)
		{
			RECENT.removeFirst();
		}
		LOGGER.info("AiShopNews: " + line + " - the bots see it at their next look at the shop.");
		return line;
	}

	private static String list(Collection<Integer> ids, IntFunction<String> name)
	{
		final StringBuilder sb = new StringBuilder();
		int n = 0;
		for (int id : ids)
		{
			if (n++ >= NAMED)
			{
				break;
			}
			final String text = name == null ? null : name.apply(id);
			sb.append(sb.length() == 0 ? "" : ", ").append((text == null) || text.isBlank() ? "#" + id : text + " (" + id + ")");
		}
		return ids.size() + ": " + sb + (ids.size() > NAMED ? " and " + (ids.size() - NAMED) + " more" : "");
	}

	/** The last lines, the oldest first. */
	static synchronized List<String> recent()
	{
		return new ArrayList<>(RECENT);
	}

	/** Grows by one at every save that changed what a shop sells. */
	static synchronized int version()
	{
		return _version;
	}

	static synchronized void forget()
	{
		RECENT.clear();
		_version = 0;
	}
}
