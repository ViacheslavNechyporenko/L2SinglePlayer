package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * E10 step 3 (live walk fixes in AiMove): the pure rules on their own clock and coordinates - stuck episodes
 * ({@link AiMove#stuckEpisodes} / {@link AiMove#stuckWalked}), the STUCK line tail ({@link AiMove#hopText}), the road point a way round
 * aggressive monsters comes back to ({@link AiMove#detourJoin}) - and the wiring by the text of src\aibots\AiMove.java, with damaged
 * copies of that text the sentinels must catch. No game, no database, no KB, no geodata.
 * Argument: the project root. The last line: "MOVE STUCK TEST ALL OK (N)" or "MOVE STUCK TEST FAILED (k of N)".
 */
public class MoveStuckTest
{
	private static int _checks;
	private static int _failed;

	static void check(boolean c, String what)
	{
		_checks++;
		if (!c)
		{
			_failed++;
			System.out.println("FAIL: " + what);
		}
	}

	private static final long T0 = 1_000_000L;
	private static final int PX = 10_000;
	private static final int PY = 20_000;
	private static final int GX = 15_000;
	private static final int GY = 25_000;

	public static void main(String[] args) throws Exception
	{
		try
		{
			constants();
			episodes();
			hopText();
			detourJoin();
			wiring(Paths.get(args.length > 0 ? args[0] : "."));
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			_failed++;
		}
		if ((_failed == 0) && (_checks > 0))
		{
			System.out.println("MOVE STUCK TEST ALL OK (" + _checks + ")");
			System.exit(0);
		}
		System.out.println("MOVE STUCK TEST FAILED (" + _failed + " of " + _checks + ")");
		System.exit(1);
	}

	private static void constants()
	{
		check(AiMove.MAX_FAILURES == 5, "MAX_FAILURES stays 5 (the memo: it remains the limit)");
		check(AiMove.REPEAT_STUCK == 3, "REPEAT_STUCK stays 3");
		check(AiMove.REPEAT_STUCK_RADIUS == 500, "REPEAT_STUCK_RADIUS stays 500");
		check(AiMove.REPEAT_STUCK_MS == (20 * 60_000L), "REPEAT_STUCK_MS stays 20 min");
		check(AiMove.SAME_GOAL == 400, "SAME_GOAL stays 400");
	}

	private static List<Integer> run(Deque<long[]> places, int[][] stalls)
	{
		final List<Integer> out = new ArrayList<>();
		for (int[] s : stalls)
		{
			// {x, y, goal x, goal y, seconds from T0}
			out.add(AiMove.stuckEpisodes(places, s[0], s[1], s[2], s[3], T0 + (s[4] * 1000L)));
		}
		return out;
	}

	private static void episodes()
	{
		// The log of 14.12 (A: 01:37:34 / :39 / :44 at one goal, one place) - was REPEATED ... BLOCKED, now one episode.
		Deque<long[]> places = new ArrayDeque<>();
		List<Integer> r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX + 30, PY - 20, GX, GY, 5 }, { PX + 10, PY + 40, GX, GY, 10 } });
		check(r.equals(List.of(1, 0, 0)), "three stalls in a row at one goal and place = one episode: " + r);
		check(places.size() == 1, "one entry for the episode: " + places.size());
		check(places.peekLast()[AiMove.STUCK_STALLS] == 3, "the episode holds 3 stalls: " + places.peekLast()[AiMove.STUCK_STALLS]);
		check(places.peekLast()[AiMove.STUCK_OPEN] == 1, "the episode is open");
		check(places.peekLast()[2] == T0, "the episode keeps the time of its first stall");

		// The raid case (Elkvyr 04:43:02 / :06 / :11): the same.
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { 56712, 161416, 50797, 154811, 0 }, { 56712, 161416, 50797, 154811, 4 }, { 56720, 161410, 50797, 154811, 9 } });
		check(!r.contains(AiMove.REPEAT_STUCK) && r.equals(List.of(1, 0, 0)), "raid gather stalls do not reach REPEAT_STUCK: " + r);

		// One episode holds at most MAX_FAILURES stalls: standing for good at one goal still ends in REPEATED (11th stall).
		places = new ArrayDeque<>();
		final int[][] eleven = new int[11][];
		for (int i = 0; i < 11; i++)
		{
			eleven[i] = new int[] { PX, PY, GX, GY, i * 5 };
		}
		r = run(places, eleven);
		check(r.equals(List.of(1, 0, 0, 0, 0, 2, 0, 0, 0, 0, 3)), "episodes are capped at MAX_FAILURES stalls: " + r);
		check(places.size() == 3, "three entries after 11 stalls: " + places.size());
		check(r.indexOf(AiMove.REPEAT_STUCK) == 10, "REPEAT_STUCK is reached on the 11th stall, not the 3rd");

		// Other goals at one place are separate events (the old rule stays for them).
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX, PY, GX + 1000, GY, 5 }, { PX, PY, GX, GY + 1000, 10 } });
		check(r.equals(List.of(1, 2, 3)), "three goals at one place = three episodes: " + r);
		check(places.peekFirst()[AiMove.STUCK_OPEN] == 0, "an older episode is closed by a new one");

		// Goal A, goal B, goal A again at one place - three episodes (REPEATED on the third).
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX, PY, GX, GY, 5 }, { PX, PY, GX + 900, GY, 10 }, { PX, PY, GX + 900, GY, 15 }, { PX, PY, GX, GY, 20 } });
		check(r.equals(List.of(1, 0, 2, 0, 3)), "A, A, B, B, A at one place: " + r);

		// A goal moved less than SAME_GOAL is the same goal (a walking player).
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX, PY, GX + 300, GY, 5 }, { PX, PY, GX + 300 + 450, GY, 10 } });
		check(r.equals(List.of(1, 0, 2)), "goal moved 300 - same episode, then 450 more - a new one: " + r);
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX, PY, GX + AiMove.SAME_GOAL, GY, 5 }, { PX, PY, GX + (2 * AiMove.SAME_GOAL) + 1, GY, 10 } });
		check(r.equals(List.of(1, 0, 2)), "goal moved exactly SAME_GOAL - same; SAME_GOAL + 1 from the episode's goal - new: " + r);

		// The bot walked farther than the radius and came back: a new episode.
		places = new ArrayDeque<>();
		r = new ArrayList<>();
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0));
		AiMove.stuckWalked(places, PX + 600, PY);
		check(places.peekLast()[AiMove.STUCK_OPEN] == 0, "walked 600 away - the episode is over");
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0 + 60_000));
		check(r.equals(List.of(1, 2)), "back at the place after walking away = another episode: " + r);

		// Within the radius the episode goes on.
		places = new ArrayDeque<>();
		r = new ArrayList<>();
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0));
		AiMove.stuckWalked(places, PX + 400, PY);
		AiMove.stuckWalked(places, PX + AiMove.REPEAT_STUCK_RADIUS, PY);
		check(places.peekLast()[AiMove.STUCK_OPEN] == 1, "within the radius (400, exactly 500) the episode stays open");
		r.add(AiMove.stuckEpisodes(places, PX + 300, PY, GX, GY, T0 + 5000));
		check(r.equals(List.of(1, 0)), "a stall 300 off within the open episode: " + r);
		AiMove.stuckWalked(places, PX + AiMove.REPEAT_STUCK_RADIUS + 1, PY);
		check(places.peekLast()[AiMove.STUCK_OPEN] == 0, "501 away - over");
		AiMove.stuckWalked(new ArrayDeque<>(), PX, PY); // Empty: nothing to do, no exception.
		check(true, "stuckWalked on no entries");

		// Radius boundary of a stall: exactly 500 from the episode's place goes on it, 501 opens another (and does not count it).
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX + 500, PY, GX, GY, 5 } });
		check(r.equals(List.of(1, 0)), "a stall exactly 500 off goes on the episode: " + r);
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX + 501, PY, GX, GY, 5 } });
		check(r.equals(List.of(1, 1)), "a stall 501 off: a new episode, the old place (501 away) not counted: " + r);
		places = new ArrayDeque<>();
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX + 1200, PY, GX, GY, 5 }, { PX, PY, GX, GY, 10 } });
		check(r.equals(List.of(1, 1, 2)), "place, another place 1 200 off, the first place again: " + r);

		// The window: an episode older than REPEAT_STUCK_MS is forgotten (strictly older).
		places = new ArrayDeque<>();
		final long w = AiMove.REPEAT_STUCK_MS / 1000;
		r = run(places, new int[][] { { PX, PY, GX, GY, 0 }, { PX, PY, GX + 1000, GY, (int) w } });
		check(r.equals(List.of(1, 2)), "an episode exactly REPEAT_STUCK_MS old is still counted: " + r);
		places = new ArrayDeque<>();
		r = new ArrayList<>();
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0));
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX + 1000, GY, T0 + AiMove.REPEAT_STUCK_MS + 1));
		check(r.equals(List.of(1, 1)), "older than REPEAT_STUCK_MS - dropped: " + r);
		check(places.size() == 1, "the old entry is gone: " + places.size());
		places = new ArrayDeque<>();
		r = new ArrayList<>();
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0));
		r.add(AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0 + AiMove.REPEAT_STUCK_MS + 1));
		check(r.equals(List.of(1, 1)), "same goal and place after the window - a new episode of its own: " + r);

		// At most STUCK_KEEP entries.
		places = new ArrayDeque<>();
		for (int i = 0; i < (AiMove.STUCK_KEEP + 10); i++)
		{
			AiMove.stuckEpisodes(places, PX + (i * 2000), PY, GX, GY, T0 + i);
		}
		check(places.size() == AiMove.STUCK_KEEP, "at most STUCK_KEEP entries: " + places.size());
		check(places.peekFirst()[0] == (PX + (10 * 2000)), "the oldest are dropped first");

		// The new entry layout.
		places = new ArrayDeque<>();
		AiMove.stuckEpisodes(places, PX, PY, GX, GY, T0);
		final long[] e = places.peekLast();
		check((e.length == 7) && (e[0] == PX) && (e[1] == PY) && (e[2] == T0) && (e[3] == GX) && (e[4] == GY) && (e[AiMove.STUCK_OPEN] == 1) && (e[AiMove.STUCK_STALLS] == 1), "entry [x, y, time, gx, gy, open, stalls]");
	}

	private static void hopText()
	{
		check(AiMove.hopText(null, PX, PY, "direct", false).equals(", hop none"), "no hop yet");
		final int[] hop = { PX + 300, PY + 400, -3000 };
		check(AiMove.hopText(hop, PX, PY, "direct", false).equals(", hop 10300,20400,-3000 (len 500): direct"), "direct hop: " + AiMove.hopText(hop, PX, PY, "direct", false));
		check(AiMove.hopText(hop, PX, PY, null, false).equals(", hop 10300,20400,-3000 (len 500): NO PATH"), "no path");
		check(AiMove.hopText(hop, PX, PY, "path 7 nodes", true).equals(", hop 10300,20400,-3000 (len 500): path 7 nodes, through a wall"), "path round a wall");
		check(AiMove.hopText(hop, PX, PY, "no geodata", false).endsWith(": no geodata"), "no geodata");
		check(AiMove.hopText(hop, PX + 300, PY + 400, "direct", false).contains("(len 0)"), "standing on the hop: len 0");
	}

	private static void detourJoin()
	{
		// A road along x every 1 000, the bot at 0, a camp at 3 000 with clear 800.
		final List<int[]> pts = new ArrayList<>();
		for (int i = 0; i <= 10; i++)
		{
			pts.add(new int[] { i * 1000, 0, 0 });
		}
		check(AiMove.detourJoin(pts, 1, 0, 0, 3000, 0, 800, 13_500) == 1, "point 1 is clear of the camp: 1");
		check(AiMove.detourJoin(pts, 2, 0, 0, 3000, 0, 800, 13_500) == 2, "from 2: point 2 (1 000 from the camp, > 800): 2");
		check(AiMove.detourJoin(pts, 3, 0, 0, 3000, 0, 800, 13_500) == 4, "from 3 (inside the circle): the first point past it, 4");
		check(AiMove.detourJoin(pts, 3, 0, 0, 3000, 0, 1000, 13_500) == 5, "clear exactly 1 000 is not enough at 4: 5");
		check(AiMove.detourJoin(pts, 3, 0, 0, 3000, 0, 800, 3500) == -1, "the clear point 4 is beyond the span: -1");
		check(AiMove.detourJoin(pts, 3, 0, 0, 3000, 0, 20_000, 13_500) == -1, "every point inside the circle: -1");
		check(AiMove.detourJoin(pts, 11, 0, 0, 3000, 0, 800, 13_500) == -1, "from past the end: -1");
		check(AiMove.detourJoin(pts, -3, 5000, 0, 9000, 0, 800, 13_500) == 0, "a negative index is clamped to 0");
		// Never behind: the bot stands at 6 000, walking to point 7; the camp at 7 500. Points 0..6 are clear and near, but behind.
		for (int from = 0; from <= 10; from++)
		{
			final int k = AiMove.detourJoin(pts, from, 6000, 0, 7500, 0, 900, 13_500);
			check((k == -1) || (k >= from), "never a point behind index " + from + ": " + k);
		}
		check(AiMove.detourJoin(pts, 7, 6000, 0, 7500, 0, 900, 13_500) == 9, "from 7 (the point walked to), camp at 7 500: point 9, not 6 behind");
	}

	// ---------------------------------------------------------------- wiring by the source text

	/** The body of the first method whose declaration contains {@code signature} (braces counted outside strings, chars, comments). */
	static String body(String src, String signature)
	{
		final int at = src.indexOf(signature);
		if (at < 0)
		{
			return "";
		}
		int i = src.indexOf('{', at + signature.length());
		if (i < 0)
		{
			return "";
		}
		final int start = i;
		int depth = 0;
		while (i < src.length())
		{
			final char c = src.charAt(i);
			if ((c == '/') && ((i + 1) < src.length()) && (src.charAt(i + 1) == '/'))
			{
				final int nl = src.indexOf('\n', i);
				i = nl < 0 ? src.length() : nl;
				continue;
			}
			if ((c == '/') && ((i + 1) < src.length()) && (src.charAt(i + 1) == '*'))
			{
				final int end = src.indexOf("*/", i + 2);
				i = end < 0 ? src.length() : end + 2;
				continue;
			}
			if ((c == '"') || (c == '\''))
			{
				i++;
				while ((i < src.length()) && (src.charAt(i) != c))
				{
					i += src.charAt(i) == '\\' ? 2 : 1;
				}
				i++;
				continue;
			}
			if (c == '{')
			{
				depth++;
			}
			else if (c == '}')
			{
				depth--;
				if (depth == 0)
				{
					return src.substring(start, i + 1);
				}
			}
			i++;
		}
		return "";
	}

	/** The source line containing {@code marker}, "" without one. */
	static String line(String src, String marker)
	{
		final int at = src.indexOf(marker);
		if (at < 0)
		{
			return "";
		}
		final int s = src.lastIndexOf('\n', at) + 1;
		final int e = src.indexOf('\n', at);
		return src.substring(s, e < 0 ? src.length() : e);
	}

	static boolean before(String text, String first, String second)
	{
		final int a = text.indexOf(first);
		final int b = text.indexOf(second);
		return (a >= 0) && (b >= 0) && (a < b);
	}

	/** @return the names of the sentinels that fail on this text of AiMove.java (empty = all hold) */
	static List<String> sentinels(String src)
	{
		final List<String> bad = new ArrayList<>();
		final String repeated = body(src, "private boolean repeatedStuck(Player player, long now)");
		if (!repeated.contains("stuckEpisodes(_stuckPlaces, player.getX(), player.getY(), _gx, _gy, now)"))
		{
			bad.add("repeatedStuck counts by stuckEpisodes");
		}
		if (!repeated.replaceAll("\\s+", " ").contains("if (times == 0) { return false;"))
		{
			bad.add("repeatedStuck: an episode that goes on is not another event");
		}
		if (repeated.contains("int times = 1;"))
		{
			bad.add("repeatedStuck: the old per-stall count is gone");
		}
		if (!repeated.contains("dbg(\"STUCK\", _why + \": REPEATED - stuck within "))
		{
			bad.add("the REPEATED line keeps its beginning");
		}
		final String go = body(src, "private Result go(int x, int y, int z, int arrive, String why, Npc npc)");
		if (!before(go, "_why = why;", "stuckWalked(_stuckPlaces, player.getX(), player.getY());") || !before(go, "stuckWalked(_stuckPlaces", "if (frozen(player, now))"))
		{
			bad.add("go() ends the episode when the bot walked away, before the watchdogs");
		}
		if (!go.contains("_hop = null;"))
		{
			bad.add("go() forgets the hop of the old goal");
		}
		for (String marker : new String[] { "\": stands at \"", "\": BOUNCES within \"", "\": FROZEN - wants to walk" })
		{
			final String l = line(src, marker);
			if (!l.contains("dbg(\"STUCK\"") || !l.trim().endsWith("+ hopCheck(player));"))
			{
				bad.add("the STUCK line " + marker + " ends with the hop check");
			}
		}
		if (!body(src, "private void order(Player player, int x, int y, int z, String what)").contains("noteHop(x, y, z);"))
		{
			bad.add("order() notes the hop");
		}
		if (!body(src, "private boolean step(Player player, double dist)").contains("noteHop(hop.x(), hop.y(), hop.z());"))
		{
			bad.add("step() notes the hop");
		}
		final String request = body(src, "private boolean requestGeo(Player player, int join, String reason, boolean forDanger)");
		if (!before(request, "_geoDangerFor = forDanger ? t : null;", "if (t.done)"))
		{
			bad.add("requestGeo marks the danger search before a cached answer is applied");
		}
		final String apply = body(src, "private void applyGeo(Player player, long now)");
		final String noPath = body(apply, "if ((t.pts == null) || t.pts.isEmpty())");
		if (!apply.contains("final boolean forDanger = !forDeadly && (t != null) && (t == _geoDangerFor);") || !noPath.replaceAll("\\s+", " ").contains("if (forDanger) {") || !noPath.contains("_dangerKnown.add(_geoDangerCamp);"))
		{
			bad.add("a danger search with no path keeps the road (the camp is not searched round again)");
		}
		final String danger = body(src, "private boolean dangerAhead(Player player, long now)");
		if (!danger.contains("detourJoin(_route.pts(), segment, player.getX(), player.getY(), camp[0], camp[1], camp[2] + DANGER_JOIN_CLEAR, AiPath.MAX_SPAN - 500)"))
		{
			bad.add("dangerAhead comes back onto the road from the point walked to (detourJoin from segment)");
		}
		if (!danger.contains("if (onRoad && !_geoRoad && (ahead >= 0))"))
		{
			bad.add("dangerAhead: on a road the way round returns to the road ahead");
		}
		if (danger.contains("for (int k = segment;"))
		{
			bad.add("dangerAhead: the old inline loop is gone");
		}
		if (!before(danger, "_geoDangerCamp = camp[4];", "requestGeo(player, join, \"aggressive monsters ahead\", true)"))
		{
			bad.add("dangerAhead notes the camp before the request");
		}
		if (!body(src, "private void dropGeo()").contains("_geoDangerFor = null;"))
		{
			bad.add("dropGeo forgets the danger search");
		}
		if (!src.contains("static final int MAX_FAILURES = 5;"))
		{
			bad.add("MAX_FAILURES = 5 in the source");
		}
		return bad;
	}

	private static void wiring(Path project) throws Exception
	{
		final String src = new String(Files.readAllBytes(project.resolve("src").resolve("aibots").resolve("AiMove.java")), StandardCharsets.UTF_8).replace("\r\n", "\n");
		final List<String> bad = sentinels(src);
		check(bad.isEmpty(), "AiMove.java wiring: " + bad);
		check(!sentinelCount(src).isEmpty(), "the sentinels found their methods");

		// Damaged copies: each must be caught.
		spoil(src, "\t\tstuckWalked(_stuckPlaces, player.getX(), player.getY()); // E10: walked away from the last stuck place - its episode is over.\n", "", "the episode end call removed from go()");
		spoil(src, "if (times == 0)", "if (times < 0)", "the 'same episode' answer ignored");
		spoil(src, "\t\t\t\t_dangerKnown.add(_geoDangerCamp);\n", "", "the camp not noted after a danger NO PATH");
		spoil(src, "(_route != null ? \", \" + roadText() : \"\") + hopCheck(player));\n\t\t\t}\n\t\t\tif ((dist > NEAR_GOAL)", "(_route != null ? \", \" + roadText() : \"\"));\n\t\t\t}\n\t\t\tif ((dist > NEAR_GOAL)", "the hop check dropped from the 'stands at' line");
		spoil(src, "detourJoin(_route.pts(), segment,", "detourJoin(_route.pts(), 0,", "the way round may come back to a point behind");
		spoil(src, "_geoDangerFor = forDanger ? t : null;\n", "", "the danger search not marked");
	}

	/** The methods the sentinels read are found (a renamed method would make every "contains" check vacuous). */
	private static List<String> sentinelCount(String src)
	{
		final List<String> found = new ArrayList<>();
		for (String sig : new String[] { "private boolean repeatedStuck(Player player, long now)", "private Result go(int x, int y, int z, int arrive, String why, Npc npc)", "private void applyGeo(Player player, long now)", "private boolean dangerAhead(Player player, long now)", "private boolean requestGeo(Player player, int join, String reason, boolean forDanger)" })
		{
			if (body(src, sig).length() > 50)
			{
				found.add(sig);
			}
			else
			{
				check(false, "method found: " + sig);
			}
		}
		return found;
	}

	private static void spoil(String src, String from, String to, String what)
	{
		check(src.contains(from), "spoil applies (" + what + ")");
		final String damaged = src.replace(from, to);
		check(!damaged.equals(src) && !sentinels(damaged).isEmpty(), "spoil caught: " + what);
	}
}
