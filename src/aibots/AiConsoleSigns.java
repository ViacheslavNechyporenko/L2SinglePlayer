/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0086 (owner quiz 19.12): the path POST /api/ai/signs/open of the settings page (settings.html, the tab "server") - the button
 * "open the Seven Signs registration" - and the part "signs" of the state. ADR-0108 (owner quiz 24.12): POST /api/ai/signs/next - the
 * button "next period". Logic only: no Mobius core API, no state of its own; the Seven Signs of the core are behind AiSigns (the body).
 * Called only from AiConsole (the POST check and the server's error are there).
 */
package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The page shows the week of the Seven Signs (the period, when it ends, whether the priests sign up) and two buttons: the registration
 * open now (the world of 19.12 was wiped in the Seal Validation week - no new bot could sign up for two days) and the next period now.
 * <ul>
 * <li>state: {@code {"period": 0-3, "name", "cycle", "minutes", "open": true / false, "steps", "line", "keeper": true / false}} or
 * {@code null} - not known; keeper - life.ini SignsAlwaysOpen is on: the button "next period" is refused;</li>
 * <li>done: {@code {"ok": true, "error": null, "signs": <state>}} (the registration already open - done too);</li>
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

		/** @return null - the period changed to the next one, else why not */
		String next(String by);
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

		@Override
		public String next(String by)
		{
			return AiSigns.nextPeriod(by);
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
			final Map<String, Object> m = new LinkedHashMap<>(SOURCE.state());
			m.put("keeper", AiLife.signsAlwaysOpen());
			return m;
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
		String why;
		try
		{
			why = SOURCE.open(AiConsole.BY);
		}
		catch (LinkageError e)
		{
			why = notLoaded("opening the registration", e);
		}
		return answer(why);
	}

	/** One request of POST /api/ai/signs/next (no arguments either); refused while life.ini SignsAlwaysOpen is on. @return the JSON answer */
	static String next()
	{
		String why;
		try
		{
			why = AiLife.signsAlwaysOpen() ? AiSigns.KEPT_OPEN : SOURCE.next(AiConsole.BY);
		}
		catch (LinkageError e)
		{
			why = notLoaded("the next period", e);
		}
		return answer(why);
	}

	private static String notLoaded(String what, LinkageError e)
	{
		LOGGER.log(Level.WARNING, "AiConsoleSigns: " + what + " failed", e);
		return "The Seven Signs of the core are not loaded (" + e.getClass().getSimpleName() + ").";
	}

	/** @param why null - done: the answer carries the new week */
	private static String answer(String why)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", why == null);
		m.put("error", why);
		if (why == null)
		{
			m.put("signs", state());
		}
		return AiConsole.json(m);
	}
}
