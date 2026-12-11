/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * What all bots learned about the ways of the world (R4-fix): learned routes, shared bans of unreachable places, dead-end reports.
 * No Mobius core API here: positions come from the body (AiMove, AiBotManager).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Shared knowledge of the ways (R4-fix P1, P2, U2, U3, U5), the same for every bot:
 * <ul>
 * <li><b>Learned routes</b> {@code data\aibots\learned_routes.json}: a walked trail that ends at a target (NPC, monster, place).
 * Sources: a player led a bot ("иди за мной, покажу" ... "вот он"), a player walked to an NPC some bot could not reach and talked to
 * him, a bot found the way itself after failures. {@link AiMove} walks a learned route when it ends at its goal.</li>
 * <li><b>Shared bans</b> (in memory): an NPC or a zone one bot could not reach is avoided by every bot for {@value #BAN_HOURS} h;
 * a learned route to it lifts the ban.</li>
 * <li><b>Dead ends</b> {@code data\aibots\route_problems.json}: a goal not reached in {@value #PROBLEM_MINUTES} min - bot, target,
 * start, the walked path and where it stood still - for the user (route editor, U4) or to lead the bot himself.</li>
 * <li><b>Traps</b> (N1, in learned_routes.json): places a bot could not walk out of; the road edges over them are avoided.</li>
 * </ul>
 * Core 07.12 (user quiz 07.12): a trap or a dead end noted while the world is sick ({@link AiWorldHealth#sick}: a deadlock, many bots
 * frozen at once, the shutdown) is <b>disputed</b> - it goes to {@link AiDisputed} (route_disputed.json), the bots do not use it; the user
 * confirms it in the map editor ({@link #confirmTrap}, {@link #confirmProblem}) or deletes it. A real trap can be deleted there too
 * ({@link #removeTrap}). In a healthy world the records are real at once.
 */
final class AiLearned
{
	private static final Logger LOGGER = Logger.getLogger(AiLearned.class.getName());
	private static final Path ROUTES_FILE = Path.of("data", "aibots", "learned_routes.json");
	private static final Path PROBLEMS_FILE = Path.of("data", "aibots", "route_problems.json");
	static final int BAN_HOURS = 3;
	static final int PROBLEM_MINUTES = 10;
	/** A route counts as leading to a goal (and a dead end as being at a goal) when it ends this close to it. */
	static final int END_NEAR = 350;
	/** A trap counts as the same place within {@value AiRoutes#TRAP_RADIUS} and this height difference. */
	static final int TRAP_DZ = 400;
	/** The bot joins a route at a point this close to it (farther = the route does not help from here). */
	private static final int JOIN_NEAR = 3000;
	/** Trail points are kept this far apart. */
	private static final int POINT_STEP = 250;
	private static final int MAX_POINTS = 240;
	private static final int MAX_ROUTES = 400;
	private static final int MAX_PROBLEMS = 200;

	/** One learned route. {@code npcId} 0 = not an NPC (a monster or a place). */
	record Route(String to, int npcId, int x, int y, int z, String by, String how, long time, List<int[]> pts)
	{
		int[] start()
		{
			return pts.get(0);
		}
	}

	record Ban(String what, long until, String by)
	{
	}

	private static final List<Route> ROUTES = new CopyOnWriteArrayList<>();
	private static final Map<String, Ban> BANS = new ConcurrentHashMap<>();
	private static final List<Map<String, Object>> PROBLEMS = new CopyOnWriteArrayList<>();
	/** N1: places a bot could not walk out of (watchdog, then /unstuck): [x, y, z, time / 1000]; saved in learned_routes.json. */
	private static final List<int[]> TRAPS = new CopyOnWriteArrayList<>();
	private static final int MAX_TRAPS = 300;
	/**
	 * Traps known from the logs, always added on load (a server running an older build rewrites learned_routes.json without
	 * "traps" - 05.11 night). The pit on the Gludio - lizardmen road: Ulion 12 h and Alex 7.5 h on 31.10.
	 */
	private static final int[][] SEED_TRAPS =
	{
		{
			-18808,
			120152,
			-3568,
			1793445600
		}
	};
	private static volatile boolean _loaded;

	private AiLearned()
	{
	}

	// ---------------------------------------------------------------- load / save

	static synchronized void load()
	{
		ROUTES.clear();
		PROBLEMS.clear();
		TRAPS.clear();
		try
		{
			if (Files.exists(ROUTES_FILE))
			{
				final Object json = AiData.parseJson(Files.readString(ROUTES_FILE, StandardCharsets.UTF_8));
				for (Object t : AiData.getList(json, "traps"))
				{
					if ((t instanceof List<?> l) && (l.size() >= 3))
					{
						TRAPS.add(new int[]
						{
							((Number) l.get(0)).intValue(),
							((Number) l.get(1)).intValue(),
							((Number) l.get(2)).intValue(),
							l.size() > 3 ? ((Number) l.get(3)).intValue() : 0
						});
					}
				}
				for (Object r : AiData.getList(json, "routes"))
				{
					final List<int[]> pts = new ArrayList<>();
					for (Object p : AiData.getList(r, "pts"))
					{
						if ((p instanceof List<?> l) && (l.size() >= 3))
						{
							pts.add(new int[]
							{
								((Number) l.get(0)).intValue(),
								((Number) l.get(1)).intValue(),
								((Number) l.get(2)).intValue()
							});
						}
					}
					if (pts.size() >= 2)
					{
						ROUTES.add(new Route(AiData.getString(r, "to", "?"), AiData.getInt(r, "npc"), AiData.getInt(r, "x"), AiData.getInt(r, "y"), AiData.getInt(r, "z"), AiData.getString(r, "by", "?"), AiData.getString(r, "how", "?"), (long) AiData.getDouble(r, "time"), pts));
					}
				}
			}
			if (Files.exists(PROBLEMS_FILE))
			{
				final Object json = AiData.parseJson(Files.readString(PROBLEMS_FILE, StandardCharsets.UTF_8));
				for (Object p : AiData.getList(json, "problems"))
				{
					if (p instanceof Map<?, ?> m)
					{
						final Map<String, Object> copy = new LinkedHashMap<>();
						m.forEach((k, v) -> copy.put(String.valueOf(k), v));
						PROBLEMS.add(copy);
					}
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiLearned: cannot read " + ROUTES_FILE.toAbsolutePath() + " / " + PROBLEMS_FILE + ": " + e.getMessage());
		}
		for (int[] seed : SEED_TRAPS)
		{
			boolean known = false;
			for (int[] t : TRAPS)
			{
				known |= (Math.hypot(t[0] - seed[0], t[1] - seed[1]) <= AiRoutes.TRAP_RADIUS) && (Math.abs(t[2] - seed[2]) <= TRAP_DZ);
			}
			if (!known)
			{
				TRAPS.add(seed.clone());
			}
		}
		_loaded = true;
		LOGGER.info("AiLearned: " + ROUTES.size() + " learned route(s), " + TRAPS.size() + " trap(s), " + PROBLEMS.size() + " dead-end report(s).");
	}

	private static void ensureLoaded()
	{
		if (!_loaded)
		{
			load();
		}
	}

	private static void saveRoutes()
	{
		final List<Object> list = new ArrayList<>();
		for (Route r : ROUTES)
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("to", r.to());
			m.put("npc", (double) r.npcId());
			m.put("x", (double) r.x());
			m.put("y", (double) r.y());
			m.put("z", (double) r.z());
			m.put("by", r.by());
			m.put("how", r.how());
			m.put("time", (double) r.time());
			final List<Object> pts = new ArrayList<>();
			for (int[] p : r.pts())
			{
				pts.add(List.of((double) p[0], (double) p[1], (double) p[2]));
			}
			m.put("pts", pts);
			list.add(m);
		}
		final List<Object> traps = new ArrayList<>();
		for (int[] t : TRAPS)
		{
			traps.add(List.of((double) t[0], (double) t[1], (double) t[2], (double) t[3]));
		}
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("comment", "Learned routes of the AI bots (R4-fix): a trail [x,y,z]... that ends at the target. traps (N1): [x,y,z,unix time] - places a bot could not walk out of; road edges over them are avoided. Edited by the server; the route editor (U4) will read it.");
		root.put("routes", list);
		root.put("traps", traps);
		write(ROUTES_FILE, root);
	}

	/** N1: the saved traps ([x, y, z, time]), for AiRoutes. */
	static List<int[]> traps()
	{
		ensureLoaded();
		return new ArrayList<>(TRAPS);
	}

	/**
	 * N1: a bot stood at (x, y, z) unable to walk out (AiBot watchdog). Saved once per place ({@value AiRoutes#TRAP_RADIUS}); the
	 * road edges over it are avoided by every bot. Core 07.12: in a sick world it is disputed (AiDisputed) and not used.
	 * @return {@code true} if it is a new real trap
	 */
	static boolean addTrap(int x, int y, int z, String bot)
	{
		ensureLoaded();
		if (hasTrap(x, y, z))
		{
			return false;
		}
		if (AiWorldHealth.sick())
		{
			AiDisputed.trap(x, y, z, bot, AiWorldHealth.why()); // Core 07.12 (user quiz 07.12): not used until the user confirms it.
			return false;
		}
		return storeTrap(x, y, z, (int) (System.currentTimeMillis() / 1000), bot + " could not walk out");
	}

	/**
	 * Core 07.12 (user quiz 07.12): a disputed trap confirmed in the map editor becomes real, the usual way.
	 * @param time when it was noted, unix seconds
	 * @return {@code false} if a real trap is already there
	 */
	static synchronized boolean confirmTrap(int x, int y, int z, int time, String bot)
	{
		ensureLoaded();
		if (hasTrap(x, y, z))
		{
			return false;
		}
		return storeTrap(x, y, z, time, "confirmed in the map editor, noted by " + bot);
	}

	/** @return {@code true} if a real trap is within {@value AiRoutes#TRAP_RADIUS} and {@value #TRAP_DZ} in height */
	static boolean hasTrap(int x, int y, int z)
	{
		ensureLoaded();
		for (int[] t : TRAPS)
		{
			if ((Math.hypot(t[0] - x, t[1] - y) <= AiRoutes.TRAP_RADIUS) && (Math.abs(t[2] - z) <= TRAP_DZ))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean storeTrap(int x, int y, int z, int time, String how)
	{
		TRAPS.add(new int[]
		{
			x,
			y,
			z,
			time
		});
		while (TRAPS.size() > MAX_TRAPS)
		{
			TRAPS.remove(0);
		}
		saveRoutes();
		final int edges = AiRoutes.trapAdded(x, y, z);
		LOGGER.info("AiLearned: TRAP at " + x + "," + y + "," + z + " (" + how + ") - " + edges + " road edge(s) over it avoided from now on.");
		return true;
	}

	/**
	 * Core 07.12 (user quiz 07.12): the user deleted a real trap in the map editor (the trap at exactly this point). The caller builds the
	 * road graph again (AiData.reloadRoutes) so the edges over it are no longer avoided. A seed trap comes back at the next load.
	 * @return {@code true} if one was removed
	 */
	static synchronized boolean removeTrap(int x, int y, int z)
	{
		ensureLoaded();
		int[] found = null;
		for (int[] t : TRAPS)
		{
			if ((t[0] == x) && (t[1] == y) && (t[2] == z))
			{
				found = t;
				break;
			}
		}
		if ((found == null) || !TRAPS.remove(found))
		{
			return false;
		}
		saveRoutes();
		LOGGER.info("AiLearned: trap at " + x + "," + y + "," + z + " deleted in the map editor.");
		return true;
	}

	private static void write(Path file, Map<String, Object> root)
	{
		try
		{
			Files.createDirectories(file.getParent());
			AiChronicle.writeAtomic(file, AiLlm.toJsonText(root));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiLearned: cannot write " + file.toAbsolutePath() + ": " + e.getMessage());
		}
	}

	// ---------------------------------------------------------------- learned routes

	/**
	 * Saves a trail that ends at a target, for every bot. A shorter route to the same target from about the same start replaces
	 * the older one; a ban of the target is lifted.
	 * @param trail walked points, oldest first (sampled by the caller; thinned here)
	 * @param how "follow" (a player led a bot), "player" (a player walked there himself), "bot" (a bot found the way)
	 * @return the saved route, or {@code null} (too short)
	 */
	static Route addRoute(String to, int npcId, int x, int y, int z, List<int[]> trail, String by, String how)
	{
		ensureLoaded();
		final List<int[]> pts = new ArrayList<>();
		for (int[] p : trail)
		{
			if (pts.isEmpty() || (Math.hypot(p[0] - pts.get(pts.size() - 1)[0], p[1] - pts.get(pts.size() - 1)[1]) >= POINT_STEP))
			{
				pts.add(new int[]
				{
					p[0],
					p[1],
					p[2]
				});
			}
		}
		final int[] end = new int[]
		{
			x,
			y,
			z
		};
		if (pts.isEmpty() || (Math.hypot(pts.get(pts.size() - 1)[0] - x, pts.get(pts.size() - 1)[1] - y) > 60))
		{
			pts.add(end);
		}
		while (pts.size() > MAX_POINTS)
		{
			pts.remove(0); // The end near the target matters most.
		}
		if ((pts.size() < 3) || (length(pts) < 500))
		{
			return null;
		}
		final Route route = new Route(to, npcId, x, y, z, by, how, System.currentTimeMillis(), pts);
		ROUTES.removeIf(r -> (Math.hypot(r.x() - x, r.y() - y) < END_NEAR) && (Math.hypot(r.start()[0] - route.start()[0], r.start()[1] - route.start()[1]) < 1500));
		ROUTES.add(route);
		while (ROUTES.size() > MAX_ROUTES)
		{
			ROUTES.remove(0);
		}
		if (npcId > 0)
		{
			BANS.remove("npc:" + npcId);
		}
		saveRoutes();
		LOGGER.info("AiLearned: route to " + to + " learned (" + how + " by " + by + "): " + pts.size() + " points, " + (int) length(pts) + " long.");
		return route;
	}

	private static double length(List<int[]> pts)
	{
		double len = 0;
		for (int i = 1; i < pts.size(); i++)
		{
			len += Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
		}
		return len;
	}

	/**
	 * A learned way from (px, py) to the goal: the rest of a route that ends at the goal, from its point nearest to the bot.
	 * @return the points to walk (first = where to join), or {@code null}
	 */
	static List<int[]> wayTo(int px, int py, int gx, int gy)
	{
		ensureLoaded();
		List<int[]> best = null;
		double bestCost = Double.MAX_VALUE;
		for (Route r : ROUTES)
		{
			if (Math.hypot(r.x() - gx, r.y() - gy) > END_NEAR)
			{
				continue;
			}
			final List<int[]> pts = r.pts();
			// Core 06.11b: only the walk after the last teleport (06.11 Bezique: Admin's trail went TI gatekeeper -> Gludin -> Bezique;
			// joining it on Talking Island meant "walking" across the sea).
			for (int i = lastLeg(pts); i < (pts.size() - 1); i++)
			{
				final double join = Math.hypot(pts.get(i)[0] - px, pts.get(i)[1] - py);
				if (join > JOIN_NEAR)
				{
					continue;
				}
				final double cost = join + length(pts.subList(i, pts.size()));
				if (cost < bestCost)
				{
					bestCost = cost;
					best = new ArrayList<>(pts.subList(i, pts.size()));
				}
			}
		}
		// A learned route helps only when it is not much longer than the straight line (otherwise it is from somewhere else).
		return (best != null) && (bestCost < (Math.hypot(gx - px, gy - py) * 4 + 2000)) ? best : null;
	}

	/** A jump between two trail points longer than this is a teleport (gatekeeper, SoE, a teleporting NPC). */
	private static final int JUMP = 1500;

	/** Index of the first point after the last teleport jump of a trail (0 without jumps). */
	static int lastLeg(List<int[]> pts)
	{
		int start = 0;
		for (int i = 1; i < pts.size(); i++)
		{
			if (Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]) > JUMP)
			{
				start = i;
			}
		}
		return start;
	}

	/**
	 * Core 06.11b (user: "I showed one bot the way to Bezique, 5-10 min later another bot asked for help with Bezique"): where a
	 * learned way to this goal begins (the first point after its last teleport) - a bot far away travels there first (road,
	 * gatekeeper), then walks the learned way. The shortest such walk wins.
	 * @return [x, y, z, walk length], or {@code null} if no learned route ends here
	 */
	static int[] entryTo(int gx, int gy)
	{
		ensureLoaded();
		int[] best = null;
		for (Route r : ROUTES)
		{
			if ((Math.hypot(r.x() - gx, r.y() - gy) > END_NEAR) || r.pts().isEmpty())
			{
				continue;
			}
			final int leg = lastLeg(r.pts());
			final int[] p = r.pts().get(leg);
			final int len = (int) length(r.pts().subList(leg, r.pts().size()));
			if ((best == null) || (len < best[3]))
			{
				best = new int[]
				{
					p[0],
					p[1],
					p[2],
					len
				};
			}
		}
		return best;
	}

	/** Who taught the way to this goal ("Admin", "Kirek") - for the chat persona; {@code null} if nobody. */
	static String taughtBy(int gx, int gy)
	{
		ensureLoaded();
		for (Route r : ROUTES)
		{
			if (Math.hypot(r.x() - gx, r.y() - gy) <= END_NEAR)
			{
				return r.by();
			}
		}
		return null;
	}

	/** @return {@code true} if some learned route ends at this point */
	static boolean hasRouteTo(int x, int y)
	{
		ensureLoaded();
		for (Route r : ROUTES)
		{
			if (Math.hypot(r.x() - x, r.y() - y) <= END_NEAR)
			{
				return true;
			}
		}
		return false;
	}

	static int routeCount()
	{
		ensureLoaded();
		return ROUTES.size();
	}

	/** Snapshot of every learned route (route debugger, U4a). */
	static List<Route> routes()
	{
		ensureLoaded();
		return new ArrayList<>(ROUTES);
	}

	/**
	 * Replaces a route by an edited one in place (route debugger: save and undo).
	 * @return {@code false} if {@code current} is no longer in the list (the server replaced it meanwhile)
	 */
	static synchronized boolean swap(Route current, Route replacement)
	{
		ensureLoaded();
		final int i = ROUTES.indexOf(current);
		if (i < 0)
		{
			return false;
		}
		ROUTES.set(i, replacement);
		saveRoutes();
		LOGGER.info("AiLearned: route to " + replacement.to() + " edited by " + replacement.by() + ": " + replacement.pts().size() + " points, " + (int) length(replacement.pts()) + " long.");
		return true;
	}

	/** Deletes a route (route debugger). */
	static synchronized boolean removeRoute(Route route)
	{
		ensureLoaded();
		if (!ROUTES.remove(route))
		{
			return false;
		}
		saveRoutes();
		LOGGER.info("AiLearned: route to " + route.to() + " deleted.");
		return true;
	}

	/** Short list for //aibot routes. */
	static List<String> describeRoutes(int max)
	{
		ensureLoaded();
		final List<String> out = new ArrayList<>();
		for (int i = ROUTES.size() - 1; (i >= 0) && (out.size() < max); i--)
		{
			final Route r = ROUTES.get(i);
			out.add(r.to() + " at " + r.x() + "," + r.y() + " - " + r.pts().size() + " pts, " + (int) length(r.pts()) + " long, " + r.how() + " by " + r.by());
		}
		return out;
	}

	// ---------------------------------------------------------------- shared bans (P2)

	/** Every bot avoids this NPC / zone for {@value #BAN_HOURS} hours (unless a learned route leads there). */
	static void ban(String key, String what, String bot, int x, int y)
	{
		if (hasRouteTo(x, y))
		{
			return; // A learned way exists: the bot should take it, not give up for everyone.
		}
		BANS.put(key, new Ban(what, System.currentTimeMillis() + (BAN_HOURS * 3_600_000L), bot));
		LOGGER.info("AiLearned: " + what + " is unreachable (" + bot + ") - every bot avoids it for " + BAN_HOURS + " h.");
	}

	static boolean isBanned(String key)
	{
		final Ban ban = BANS.get(key);
		if (ban == null)
		{
			return false;
		}
		if (ban.until() < System.currentTimeMillis())
		{
			BANS.remove(key);
			return false;
		}
		return true;
	}

	static boolean isNpcBanned(int npcId)
	{
		return isBanned("npc:" + npcId);
	}

	/** Zone ids every bot avoids now. */
	static java.util.Set<Integer> bannedZones()
	{
		final java.util.Set<Integer> out = new java.util.HashSet<>();
		for (String key : new ArrayList<>(BANS.keySet()))
		{
			if (key.startsWith("zone:") && isBanned(key))
			{
				out.add(Integer.parseInt(key.substring(5)));
			}
		}
		return out;
	}

	/** Lifts every ban (//aibot routes clearbans). */
	static void clearBans()
	{
		BANS.clear();
	}

	static List<String> describeBans()
	{
		final List<String> out = new ArrayList<>();
		final long now = System.currentTimeMillis();
		BANS.forEach((k, b) ->
		{
			if (b.until() > now)
			{
				out.add(b.what() + " (" + k + ", by " + b.by() + ", " + ((b.until() - now) / 60_000) + " min left)");
			}
		});
		return out;
	}

	// ---------------------------------------------------------------- dead ends (U3)

	/**
	 * A goal not reached in {@value #PROBLEM_MINUTES} minutes: one record in route_problems.json.
	 * @param path walked points, oldest first
	 * @param stuckAt points where the bot stood still
	 */
	static void reportProblem(String bot, String target, int tx, int ty, int tz, int[] from, List<int[]> path, List<int[]> stuckAt, long ms)
	{
		ensureLoaded();
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("time", java.time.LocalDateTime.now().withNano(0).toString());
		m.put("bot", bot);
		m.put("target", target);
		m.put("x", (double) tx);
		m.put("y", (double) ty);
		m.put("z", (double) tz);
		m.put("from", List.of((double) from[0], (double) from[1], (double) from[2]));
		m.put("minutes", Math.round(ms / 6000.0) / 10.0);
		final List<Object> walked = new ArrayList<>();
		for (int[] p : path)
		{
			walked.add(List.of((double) p[0], (double) p[1], (double) p[2]));
		}
		m.put("path", walked);
		final List<Object> stuck = new ArrayList<>();
		for (int[] p : stuckAt)
		{
			stuck.add(List.of((double) p[0], (double) p[1], (double) p[2]));
		}
		m.put("stuck", stuck);
		if (AiWorldHealth.sick())
		{
			// Core 07.12 (user quiz 07.12): noted in a sick world - disputed, not used until the user confirms it.
			final String why = AiWorldHealth.why();
			AiDisputed.problem(m, why);
			LOGGER.info("AiLearned: dead end (disputed: " + why + ") - " + bot + " could not reach " + target + " at " + tx + "," + ty + "," + tz + " in " + (ms / 60_000) + " min (route_disputed.json).");
			return;
		}
		PROBLEMS.add(m);
		while (PROBLEMS.size() > MAX_PROBLEMS)
		{
			PROBLEMS.remove(0);
		}
		saveProblems();
		LOGGER.info("AiLearned: dead end - " + bot + " could not reach " + target + " at " + tx + "," + ty + "," + tz + " in " + (ms / 60_000) + " min (route_problems.json).");
	}

	/**
	 * Core 07.12 (user quiz 07.12): a disputed dead end confirmed in the map editor becomes a real record (without id, why, n, last).
	 * @return {@code false} if the same record (time, bot, target point) is already real
	 */
	static synchronized boolean confirmProblem(Map<String, Object> disputed)
	{
		ensureLoaded();
		final Map<String, Object> m = new LinkedHashMap<>(disputed);
		m.remove("id");
		m.remove("why");
		m.remove("n");
		m.remove("last");
		for (Map<String, Object> p : PROBLEMS)
		{
			if (String.valueOf(p.get("time")).equals(String.valueOf(m.get("time"))) && String.valueOf(p.get("bot")).equals(String.valueOf(m.get("bot"))) && (AiData.getInt(p, "x") == AiData.getInt(m, "x")) && (AiData.getInt(p, "y") == AiData.getInt(m, "y")))
			{
				return false;
			}
		}
		PROBLEMS.add(m);
		while (PROBLEMS.size() > MAX_PROBLEMS)
		{
			PROBLEMS.remove(0);
		}
		saveProblems();
		LOGGER.info("AiLearned: dead end of " + m.get("bot") + " at " + AiData.getInt(m, "x") + "," + AiData.getInt(m, "y") + " confirmed in the map editor.");
		return true;
	}

	private static void saveProblems()
	{
		final Map<String, Object> root = new LinkedHashMap<>();
		root.put("comment", "Dead ends of the AI bots (R4-fix U3): a goal not reached in " + PROBLEM_MINUTES + " min. Fix the way in the route editor or lead the bot there yourself (\"иди за мной, покажу\" ... \"вот он\").");
		root.put("problems", new ArrayList<Object>(PROBLEMS));
		write(PROBLEMS_FILE, root);
	}

	/** @return {@code true} if some bot reported a dead end at this point (a player walking there teaches the way) */
	static boolean isProblem(int x, int y)
	{
		ensureLoaded();
		for (Map<String, Object> p : PROBLEMS)
		{
			if (Math.hypot(AiData.getInt(p, "x") - x, AiData.getInt(p, "y") - y) <= END_NEAR)
			{
				return true;
			}
		}
		return false;
	}

	static int problemCount()
	{
		ensureLoaded();
		return PROBLEMS.size();
	}

	/** U4 (map editor): the dead-end reports, oldest first (copies). */
	static List<Map<String, Object>> problems()
	{
		ensureLoaded();
		return new ArrayList<>(PROBLEMS);
	}

	/**
	 * U4 (map editor): the user fixed the way - the dead-end report at this target (its time and point) is removed from
	 * route_problems.json. @return {@code true} if one was removed
	 */
	static synchronized boolean removeProblem(String time, int x, int y)
	{
		ensureLoaded();
		Map<String, Object> found = null;
		for (Map<String, Object> p : PROBLEMS)
		{
			if (String.valueOf(p.get("time")).equals(time) && (AiData.getInt(p, "x") == x) && (AiData.getInt(p, "y") == y))
			{
				found = p;
				break;
			}
		}
		if ((found == null) || !PROBLEMS.remove(found))
		{
			return false;
		}
		saveProblems();
		LOGGER.info("AiLearned: dead end at " + x + "," + y + " (" + time + ") removed in the map editor.");
		return true;
	}
}
