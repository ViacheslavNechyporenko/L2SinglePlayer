/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0086 (owner quiz 19.12): the path POST /api/ai/signs/open of the settings page (settings.html, the tab "server") - the button
 * "open the Seven Signs registration" - and the part "signs" of the state. Logic only: no Mobius core API, no state of its own; the
 * Seven Signs of the core are behind AiSigns (the body). Called only from AiConsole (the POST check and the server's error are there).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The page shows the week of the Seven Signs (the period, when it ends, whether the priests sign up) and one button: the registration
 * open now. The world of 19.12 was wiped in the Seal Validation week - no new bot could sign up for two days.
 * <ul>
 * <li>state: {@code {"period": 0-3, "name", "cycle", "minutes", "open": true / false, "steps", "line"}} or {@code null} - not known;</li>
 * <li>done: {@code {"ok": true, "error": null, "signs": <state>}} (already open - done too);</li>
 * <li>refused: {@code {"ok": false, "error": "<the reason in the body's English words>"}} (HTTP 200, as every path of AiConsole).</li>
 * </ul>
 */
final class AiConsoleSigns
{
	private static final Logger LOGGER = Logger.getLogger(AiConsoleSigns.class.getName());

	/** The Seven Signs of the core. */
	interface Source
	{
		/** @return the week as {@link AiSigns#pageState} gives it */
		Map<String, Object> state();

		/** @return null - the registration is open, else why not */
		String open(String by);
	}

	/** The body behind a seam: tools\console_test has no world (the Seven Signs of the core read the database when first touched). */
	static volatile Source SOURCE = new Source()
	{
		@Override
		public Map<String, Object> state()
		{
			return AiSigns.pageState();
		}

		@Override
		public String open(String by)
		{
			return AiSigns.openRegistration(by);
		}
	};

	private AiConsoleSigns()
	{
	}

	/** The part "signs" of GET /api/ai/state; {@code null} - not known (the page says so). Only reads. */
	static Object state()
	{
		try
		{
			return SOURCE.state();
		}
		catch (RuntimeException | LinkageError e)
		{
			LOGGER.log(Level.WARNING, "AiConsoleSigns: the Seven Signs state is not known", e);
			return null;
		}
	}

	/** One request of POST /api/ai/signs/open (the body is not read: the button has no arguments). @return the JSON answer */
	static String open()
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		String why;
		try
		{
			why = SOURCE.open(AiConsole.BY);
		}
		catch (LinkageError e)
		{
			LOGGER.log(Level.WARNING, "AiConsoleSigns: opening the registration failed", e);
			why = "The Seven Signs of the core are not loaded (" + e.getClass().getSimpleName() + ").";
		}
		m.put("ok", why == null);
		m.put("error", why);
		if (why == null)
		{
			m.put("signs", state());
		}
		return AiConsole.json(m);
	}
}
