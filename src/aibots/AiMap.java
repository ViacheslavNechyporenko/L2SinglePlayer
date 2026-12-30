/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * U4: the route map editor - a small web server inside the game server, on this computer only (127.0.0.1, life.ini MapPort).
 * Part of the bot body: reads the world (bots, players, NPCs, doors, geodata) and teleports the GM on request.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.data.xml.DoorData;
import org.l2jmobius.gameserver.entity.Location;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;

/**
 * The map editor (U4, ARCHITECTURE 18o): {@code http://127.0.0.1:<MapPort>/} in a browser on the server's computer.
 * <ul>
 * <li>Page: {@code data/aibots/map/} (index.html, map.js, map.css, Leaflet; copied by setup\09 from src\aibots\web).</li>
 * <li>Tiles: {@code /tiles/z/x/y.png} from the geodata ({@link AiMapTiles}).</li>
 * <li>Data ({@code GET /api/...}): meta, graph (road nodes and edges with danger, traps, edits; 11.12 - also the nodes alone and the
 * edges of a box, straight or with their hops, for the graph layer), labels (towns, Seven Signs dungeons), learned routes and traps, dead ends,
 * teleporters, doors, hunting zones, NPC search, live bots and players, edits; Core 26.11 - the sieges (castle plans, gates and walls
 * with HP, flags, towers, squads with their tasks and members).</li>
 * <li>Actions ({@code POST /api/...}): check a drawn line with the geodata (the bots' own move check), fix a stretch by the geodata
 * path search (AiPath), plan A -> B like a bot (walk + teleports), add / delete a road edit (saved to route_edits.json and applied
 * to the road graph at once - AiData.reloadRoutes), delete a learned route or a dead-end report, teleport the GM.</li>
 * </ul>
 * Only the loopback address is bound: nobody else on the network reaches it; requests must name 127.0.0.1 / localhost as the host, and
 * changes (POST) must carry the header {@code X-AiMap: 1} the page sends - so a page of another site open in the same browser cannot
 * change roads or teleport the GM.
 */
final class AiMap
{
	private static final Logger LOGGER = Logger.getLogger(AiMap.class.getName());
	private static final Path WEB = Path.of("data", "aibots", "map");
	/** The core walks straight if the move check stops at most this short of the point (Creature.moveToLocation). */
	private static final int ARRIVE = 30;
	/** Farther than this the core's path search is not tried (its buffers end at ~3500; a bot's long move is not checked at all). */
	private static final int CORE_PATH_SPAN = 3000;
	private static final long FIX_WAIT_MS = 8000;
	private static final int NPC_LIMIT = 300;

	private static HttpServer _server;
	private static ExecutorService _pool;
	private static int _port;

	private AiMap()
	{
	}

	/** Starts the web server on 127.0.0.1:port (0 = off). Called by AiBotManager.init. */
	static synchronized void start(int port)
	{
		if ((_server != null) || (port <= 0))
		{
			return;
		}
		try
		{
			final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 16);
			final ExecutorService pool = Executors.newFixedThreadPool(3, r ->
			{
				final Thread t = new Thread(r, "AiMap");
				t.setDaemon(true);
				return t;
			});
			server.setExecutor(pool);
			server.createContext("/", AiMap::handle);
			server.start();
			_server = server;
			_pool = pool;
			_port = port;
			AiMapRank.startHistory();
			LOGGER.info("AiMap: the route map editor is at http://127.0.0.1:" + port + "/ (this computer only).");
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiMap: cannot open the map editor on 127.0.0.1:" + port + " - " + e.getMessage() + " (life.ini MapPort)");
		}
	}

	static synchronized void stop()
	{
		if (_server != null)
		{
			_server.stop(0);
			_pool.shutdownNow();
			_server = null;
			_pool = null;
		}
	}

	/** @return the address of the editor, or "" when it is off */
	static String url()
	{
		return _server == null ? "" : "http://127.0.0.1:" + _port + "/";
	}

	/**
	 * Opens the editor in the default browser of this computer (the offline server and the game client run on one PC; the game itself
	 * cannot show a web page). Windows: {@code rundll32 url.dll,FileProtocolHandler} (works in a console server too); elsewhere
	 * {@code Desktop.browse} or {@code xdg-open}. In the background: a browser start may take seconds.
	 * @return the address, or "" when the editor is off
	 */
	static String openInBrowser()
	{
		final String url = url();
		if (url.isEmpty())
		{
			return "";
		}
		final Thread t = new Thread(() ->
		{
			try
			{
				if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win"))
				{
					new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
				}
				else if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE))
				{
					java.awt.Desktop.getDesktop().browse(URI.create(url));
				}
				else
				{
					new ProcessBuilder("xdg-open", url).start();
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("AiMap: cannot open the browser (" + e.getMessage() + ") - open " + url + " by hand.");
			}
		}, "AiMap-open");
		t.setDaemon(true);
		t.start();
		return url;
	}

	// ---------------------------------------------------------------- dispatch

	private static void handle(HttpExchange ex)
	{
		try
		{
			final URI uri = ex.getRequestURI();
			final String path = uri.getPath();
			// Only this computer's browser on this address: a page of another site cannot reach the editor through the user's browser
			// (a foreign Host = DNS rebinding; a POST without our header = a cross-site form or fetch, which the browser may send
			// without asking, while a custom header makes it ask first - and we do not answer that question).
			final String host = String.valueOf(ex.getRequestHeaders().getFirst("Host"));
			final String bare = host.endsWith(":" + _port) ? host.substring(0, host.length() - (":" + _port).length()) : (_port == 80 ? host : "");
			if (!bare.equals("127.0.0.1") && !bare.equals("localhost"))
			{
				send(ex, 403, "text/plain; charset=utf-8", ("Open http://127.0.0.1:" + _port + "/").getBytes(StandardCharsets.UTF_8));
				return;
			}
			if ("POST".equalsIgnoreCase(ex.getRequestMethod()) && !"1".equals(ex.getRequestHeaders().getFirst("X-AiMap")))
			{
				send(ex, 403, "application/json", "{\"error\":\"no X-AiMap header\"}".getBytes(StandardCharsets.UTF_8));
				return;
			}
			final Map<String, String> q = query(uri.getRawQuery());
			if (path.startsWith("/tiles/"))
			{
				tile(ex, path);
				return;
			}
			if (!path.startsWith("/api/"))
			{
				file(ex, path);
				return;
			}
			if (path.equals("/api/dungeon/plan")) // ADR-1001: the floor plan of a Seven Signs dungeon, a picture drawn from the geodata.
			{
				final byte[] png = AiMapDungeons.plan(q.get("name"));
				send(ex, (png == null) || (png.length == 0) ? 404 : 200, "image/png", png == null ? new byte[0] : png);
				return;
			}
			if (path.startsWith("/api/voice/")) // ADR-0037: the voice helper - its "say" body is plain text, not JSON.
			{
				final String voice = AiVoice.http(ex.getRequestMethod(), path, q, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				send(ex, (voice == null) ? 404 : 200, "application/json; charset=utf-8", ((voice == null) ? "{\"error\":\"unknown voice path\"}" : voice).getBytes(StandardCharsets.UTF_8));
				return;
			}
			final boolean post = "POST".equalsIgnoreCase(ex.getRequestMethod());
			final Object body = post ? AiData.parseJson(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)) : null;
			final String json = switch (path)
			{
				case "/api/meta" -> meta();
				case "/api/graph" -> graph();
				case "/api/graph/nodes" -> graphNodes(); // 11.12 (owner quiz 11.12): the graph layer asks the nodes once, the edges by the view.
				case "/api/graph/edges" -> graphEdges(q);
				case "/api/graph/edge" -> graphEdge(q);
				case "/api/dungeons" -> AiMapDungeons.json(); // ADR-1001: the inside of the 14 dungeons - the rooms and their monsters.
				case "/api/labels" -> labels(); // 11.12: town and Seven Signs dungeon names on the map.
				case "/api/regions" -> AiMapZones.regions(); // 11.12 (owner quiz 11.12b): named areas of the world (client zonename-e.dat via kb).
				case "/api/peace" -> AiMapZones.peace(); // 11.12 (owner quiz 11.12b): town peace zone polygons from the live ZoneManager.
				case "/api/learned" -> learned();
				case "/api/problems" -> "{\"problems\":" + AiBehavior.toJson(AiLearned.problems()) + "}";
				case "/api/teleporters" -> teleporters();
				case "/api/doors" -> doors();
				case "/api/zones" -> zones();
				case "/api/npcs" -> npcs(q.getOrDefault("q", ""));
				case "/api/bots" -> bots();
				case "/api/rank" -> AiMapRank.json(); // The page "Rating": all the characters and the clans.
				case "/api/rank/history" -> AiMapRank.historyJson(); // The totals of every day.
				case "/api/rank/items" -> AiMapRank.itemsJson(q.get("who"), q.get("clan")); // ADR-0110: the things of one character or one clan.
				case "/api/siege" -> AiSiegeWar.json("1".equals(q.get("all"))); // Core 26.11: castles, gates, flags, squads.
				case "/api/siege/posts" -> AiSiegePosts.json(); // Core 27.11c: the siege posts set by hand.
				case "/api/siege/layers" -> AiSiegePosts.layers(Integer.parseInt(q.getOrDefault("castle", "0")), Integer.parseInt(q.getOrDefault("x", "0")), Integer.parseInt(q.getOrDefault("y", "0")));
				case "/api/siege/posts/add" -> AiSiegePosts.add(body);
				case "/api/siege/posts/delete" -> AiSiegePosts.delete(body);
				case "/api/siege/posts/share" -> AiSiegePosts.share(body);
				case "/api/edits" -> edits();
				case "/api/height" -> height(q);
				case "/api/check" -> check(body);
				case "/api/fix" -> fix(body);
				case "/api/plan" -> plan(body);
				case "/api/edits/add" -> addEdit(body);
				case "/api/edits/delete" -> deleteEdit(body);
				case "/api/learned/delete" -> deleteLearned(body);
				case "/api/problems/delete" -> deleteProblem(body);
				case "/api/disputed" -> AiDisputed.json(); // Core 07.12 (user quiz 07.12): traps and dead ends noted in a sick world.
				case "/api/disputed/confirm" -> AiDisputed.confirm(body);
				case "/api/disputed/delete" -> AiDisputed.delete(body);
				case "/api/traps/delete" -> AiDisputed.deleteTraps(body); // Core 07.12: a real trap deleted (the road graph is built again).
				case "/api/gm/teleport" -> teleportGm(body);
				case "/api/gmshop" -> post ? AiGmStockBody.save(body) : AiGmStockBody.stateJson(); // ADR-1002: the owner's stock of the GM shop.
				case "/api/buffer" -> post ? AiBufferBody.save(body) : AiBufferBody.stateJson(); // ADR-1004: the owner's stock of the NPC buffer.
				case "/api/buffer/catalog" -> AiBufferBody.catalogJson(); // ADR-1004: every buff the page can switch.
				case "/api/textbook" -> post ? AiTextbook.post(body, System.currentTimeMillis()) : AiTextbook.json(); // ADR-1005: the draft of the labs and what is released to the bots.
				case "/api/gmshop/catalog" -> AiGmStockBody.catalogJson(); // ADR-1002: every item the page can put into the shop.
				case "/api/keepitems" -> post ? AiBag.saveKeep(body) : AiBag.keepJson(); // Core 03.12: the dear items (never to a merchant).
				default ->
				{
					final String raid = AiRaidLabApi.handle(path, post, q, body); // ADR-0144: the raid lab (bosses, squads, fight plans).
					if (raid != null)
					{
						yield raid;
					}
					final String lab = AiDungeonLabApi.handle(path, post, q, body); // ADR-0143: the dungeon lab (its page and Claude's control).
					final String api = lab != null ? lab : AiMapApi.handle(path, post, q, body); // ADR-0059: quests, quest lab, hot spots, reports, junk routes.
					yield api != null ? api : path.startsWith(AiConsole.PREFIX) ? AiConsole.handle(path, post, q, body) : null; // ADR-0037: the "AI and companions" page.
				}
			};
			if (json == null)
			{
				send(ex, 404, "application/json", ("{\"error\":" + AiLlm.jsonString("unknown " + path) + "}").getBytes(StandardCharsets.UTF_8));
				return;
			}
			send(ex, 200, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
		}
		catch (Throwable e)
		{
			LOGGER.log(Level.WARNING, "AiMap: " + ex.getRequestURI() + " failed", e);
			try
			{
				send(ex, 500, "application/json", ("{\"error\":" + AiLlm.jsonString(String.valueOf(e)) + "}").getBytes(StandardCharsets.UTF_8));
			}
			catch (IOException ignored)
			{
				// The browser went away.
			}
		}
		finally
		{
			ex.close();
		}
	}

	private static void send(HttpExchange ex, int code, String type, byte[] data) throws IOException
	{
		ex.getResponseHeaders().set("Content-Type", type);
		ex.getResponseHeaders().set("Cache-Control", type.startsWith("image/") ? "max-age=86400" : "no-store");
		ex.sendResponseHeaders(code, data.length == 0 ? -1 : data.length);
		if (data.length > 0)
		{
			try (OutputStream os = ex.getResponseBody())
			{
				os.write(data);
			}
		}
	}

	private static Map<String, String> query(String raw)
	{
		final Map<String, String> m = new HashMap<>();
		if (raw == null)
		{
			return m;
		}
		for (String part : raw.split("&"))
		{
			final int eq = part.indexOf('=');
			if (eq > 0)
			{
				m.put(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
			}
		}
		return m;
	}

	/** The page files of data/aibots/map (no way out of the folder). */
	private static void file(HttpExchange ex, String path) throws IOException
	{
		final String name = path.equals("/") ? "index.html" : path.substring(1);
		final Path file = WEB.resolve(name).normalize();
		if (!file.startsWith(WEB.normalize()) || !Files.isRegularFile(file))
		{
			send(ex, 404, "text/plain; charset=utf-8", ("Not found: " + name + " (the map files are copied to " + WEB.toAbsolutePath() + " by setup\\09_build_bots)").getBytes(StandardCharsets.UTF_8));
			return;
		}
		final String n = name.toLowerCase(Locale.ROOT);
		final String type = n.endsWith(".html") ? "text/html; charset=utf-8" : n.endsWith(".js") ? "application/javascript; charset=utf-8" : n.endsWith(".css") ? "text/css; charset=utf-8" : n.endsWith(".png") ? "image/png" : n.endsWith(".svg") ? "image/svg+xml" : "application/octet-stream";
		send(ex, 200, type, Files.readAllBytes(file));
	}

	private static void tile(HttpExchange ex, String path) throws IOException
	{
		final String[] p = path.substring("/tiles/".length()).replace(".png", "").split("/");
		if (p.length != 3)
		{
			send(ex, 404, "text/plain", new byte[0]);
			return;
		}
		send(ex, 200, "image/png", AiMapTiles.tile(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])));
	}

	// ---------------------------------------------------------------- data

	private static String meta()
	{
		final int[] b = AiMapTiles.bounds();
		final StringBuilder gms = new StringBuilder();
		for (Player p : World.getPlayers())
		{
			if ((p != null) && p.isOnline() && p.isGM() && !AiBotManager.getInstance().isBot(p))
			{
				gms.append(gms.length() > 0 ? "," : "").append(AiLlm.jsonString(p.getName()));
			}
		}
		return "{\"bounds\":[" + b[0] + "," + b[1] + "," + b[2] + "," + b[3] + "],\"minZoom\":" + AiMapTiles.MIN_ZOOM + ",\"maxNativeZoom\":" + AiMapTiles.MAX_NATIVE_ZOOM + ",\"maxZoom\":2,\"tile\":" + AiMapTiles.TILE + ",\"snap\":" + AiRoutes.SNAP + ",\"gms\":[" + gms + "],\"edits\":" + AiRoutes.edits().size() + ",\"graph\":" + AiLlm.jsonString(AiRoutes.describe()) + "}";
	}

	/**
	 * Road graph: nodes [id, kind, x, y, z, name, edit 0/1]; edges [a, b, len, flags, danger, [x, y, z, x, y, z, ...]] - one per pair
	 * (a road and its way back), flags 1 = over a trap, 2 = made by an edit, 4 = one way; danger = the highest level of aggressive
	 * monsters along it (0 = none).
	 */
	private static String graph()
	{
		final GraphIndex g = graphIndex();
		final StringBuilder sb = new StringBuilder(4_000_000);
		sb.append("{\"nodes\":[");
		boolean first = true;
		for (AiRoutes.Node n : g.nodes())
		{
			if (n == null)
			{
				continue;
			}
			sb.append(first ? "" : ",").append('[').append(n.id()).append(',').append(AiLlm.jsonString(n.kind())).append(',').append(n.x()).append(',').append(n.y()).append(',').append(n.z()).append(',').append(AiLlm.jsonString(n.name())).append(',').append(AiRoutes.isEditNode(n.id()) ? 1 : 0).append(']');
			first = false;
		}
		sb.append("],\"edges\":[");
		for (int i = 0; i < g.edges().length; i++)
		{
			sb.append(i > 0 ? "," : "");
			edgeJson(sb, g.edges()[i], g.back()[i], true);
		}
		return sb.append("]}").toString();
	}

	/**
	 * 11.12 (owner quiz 11.12, the graph layer of the map): the road graph cut for the page - one edge per pair of nodes (a road and its
	 * way back are drawn as one; {@code back} = the way back exists), the bounds of every edge [minX, minY, maxX, maxY] (its two nodes
	 * and its hops) and the number of roads at every node. Built once per loaded graph (AiRoutes.load makes a new node array).
	 */
	private record GraphIndex(AiRoutes.Node[] nodes, AiRoutes.Edge[] edges, boolean[] back, int[] box, int[] degree)
	{
	}

	private static volatile GraphIndex _graphIndex;
	/** Edges in one answer of {@code /api/graph/edges} when the page does not say (the longest are kept). */
	private static final int GRAPH_EDGES = 20_000;
	/** The most edges one answer of {@code /api/graph/edges} may carry. */
	private static final int GRAPH_EDGES_MAX = 80_000;

	private static GraphIndex graphIndex()
	{
		final AiRoutes.Node[] nodes = AiRoutes.nodes();
		final GraphIndex cached = _graphIndex;
		if ((cached != null) && (cached.nodes() == nodes))
		{
			return cached;
		}
		final List<AiRoutes.Edge> all = AiRoutes.allEdges();
		final Set<Long> pairs = new HashSet<>();
		for (AiRoutes.Edge e : all)
		{
			pairs.add(((long) e.from() << 32) | e.to());
		}
		final AiRoutes.Edge[] edges = new AiRoutes.Edge[all.size()];
		final boolean[] back = new boolean[all.size()];
		final int[] box = new int[all.size() * 4];
		final int[] degree = new int[nodes.length];
		int n = 0;
		for (AiRoutes.Edge e : all)
		{
			final boolean both = pairs.contains(((long) e.to() << 32) | e.from());
			if (both && (e.from() > e.to()))
			{
				continue; // The way back is drawn with the way there.
			}
			final int[] b = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE };
			for (int id : new int[] { e.from(), e.to() })
			{
				if ((id >= 0) && (id < nodes.length) && (nodes[id] != null))
				{
					grow(b, nodes[id].x(), nodes[id].y());
					degree[id]++;
				}
			}
			for (int[] p : e.pts())
			{
				grow(b, p[0], p[1]);
			}
			if (b[0] > b[2])
			{
				continue; // No place at all (a node of another graph during a reload).
			}
			edges[n] = e;
			back[n] = both;
			System.arraycopy(b, 0, box, n * 4, 4);
			n++;
		}
		final GraphIndex built = new GraphIndex(nodes, Arrays.copyOf(edges, n), Arrays.copyOf(back, n), Arrays.copyOf(box, n * 4), degree);
		if (AiRoutes.nodes() == nodes)
		{
			_graphIndex = built; // Not kept when the graph was reloaded meanwhile (the edges may be of the new one).
		}
		return built;
	}

	private static void grow(int[] b, int x, int y)
	{
		b[0] = Math.min(b[0], x);
		b[1] = Math.min(b[1], y);
		b[2] = Math.max(b[2], x);
		b[3] = Math.max(b[3], y);
	}

	/**
	 * One edge [a, b, len, flags, danger, [x, y, z, ...]]: flags 1 = over a trap, 2 = made by an edit, 4 = one way; danger = the highest
	 * level of aggressive monsters along it (0 = none); the hops only {@code withPts} (else an empty list: a straight a -> b on the page).
	 */
	private static void edgeJson(StringBuilder sb, AiRoutes.Edge e, boolean back, boolean withPts)
	{
		int danger = 0;
		final int[] d = AiRoutes.dangerOf(e);
		if (d != null)
		{
			for (int i = 0; i < d.length; i += 2)
			{
				danger = Math.max(danger, d[i]);
			}
		}
		final int flags = (AiRoutes.isTrapped(e) ? 1 : 0) | (AiRoutes.isEditEdge(e) ? 2 : 0) | (back ? 0 : 4);
		sb.append('[').append(e.from()).append(',').append(e.to()).append(',').append(e.len()).append(',').append(flags).append(',').append(danger).append(",[");
		if (withPts)
		{
			for (int i = 0; i < e.pts().length; i++)
			{
				final int[] p = e.pts()[i];
				sb.append(i > 0 ? "," : "").append(p[0]).append(',').append(p[1]).append(',').append(p.length > 2 ? p[2] : 0);
			}
		}
		sb.append("]]");
	}

	/** Road nodes [id, kind, x, y, z, name, edit 0/1, roads] - all of them (the page snaps drawn roads to them). */
	private static String graphNodes()
	{
		final GraphIndex g = graphIndex();
		final StringBuilder sb = new StringBuilder(1_500_000).append("{\"nodes\":[");
		boolean first = true;
		for (AiRoutes.Node n : g.nodes())
		{
			if (n == null)
			{
				continue;
			}
			sb.append(first ? "" : ",").append('[').append(n.id()).append(',').append(AiLlm.jsonString(n.kind())).append(',').append(n.x()).append(',').append(n.y()).append(',').append(n.z()).append(',').append(AiLlm.jsonString(n.name())).append(',').append(AiRoutes.isEditNode(n.id()) ? 1 : 0).append(',').append(n.id() < g.degree().length ? g.degree()[n.id()] : 0).append(']');
			first = false;
		}
		return sb.append("]}").toString();
	}

	/**
	 * The edges whose bounds cross the box {@code x1, y1, x2, y2} (a missing side = the world's edge): {@code pts=1} - with their hops;
	 * {@code min} - edges shorter than this (world units) are left out unless made by an edit or over a trap (far away they are a dot);
	 * {@code limit} - at most this many (default {@value #GRAPH_EDGES}, at most {@value #GRAPH_EDGES_MAX}): the edits and traps first,
	 * then the longest. {@code total} = how many crossed the box, {@code cut} = some were left out by the limit.
	 */
	private static String graphEdges(Map<String, String> q)
	{
		final GraphIndex g = graphIndex();
		final int x1 = q.containsKey("x1") ? Integer.parseInt(q.get("x1")) : Integer.MIN_VALUE;
		final int y1 = q.containsKey("y1") ? Integer.parseInt(q.get("y1")) : Integer.MIN_VALUE;
		final int x2 = q.containsKey("x2") ? Integer.parseInt(q.get("x2")) : Integer.MAX_VALUE;
		final int y2 = q.containsKey("y2") ? Integer.parseInt(q.get("y2")) : Integer.MAX_VALUE;
		final int min = q.containsKey("min") ? Integer.parseInt(q.get("min")) : 0;
		final int limit = q.containsKey("limit") ? Math.max(0, Math.min(GRAPH_EDGES_MAX, Integer.parseInt(q.get("limit")))) : GRAPH_EDGES;
		final boolean withPts = "1".equals(q.get("pts"));
		final int[] box = g.box();
		final List<Integer> hit = new ArrayList<>();
		for (int i = 0; i < g.edges().length; i++)
		{
			final int b = i * 4;
			if ((box[b] > x2) || (box[b + 2] < x1) || (box[b + 1] > y2) || (box[b + 3] < y1))
			{
				continue;
			}
			final AiRoutes.Edge e = g.edges()[i];
			if ((e.len() < min) && !AiRoutes.isEditEdge(e) && !AiRoutes.isTrapped(e))
			{
				continue;
			}
			hit.add(i);
		}
		final int total = hit.size();
		if (total > limit)
		{
			hit.sort((a, b) -> Integer.compare(edgeRank(g.edges()[b]), edgeRank(g.edges()[a])));
			hit.subList(limit, total).clear();
		}
		final StringBuilder sb = new StringBuilder(withPts ? 2_000_000 : 600_000).append("{\"edges\":[");
		for (int k = 0; k < hit.size(); k++)
		{
			sb.append(k > 0 ? "," : "");
			edgeJson(sb, g.edges()[hit.get(k)], g.back()[hit.get(k)], withPts);
		}
		return sb.append("],\"total\":").append(total).append(",\"cut\":").append(total > limit).append('}').toString();
	}

	private static int edgeRank(AiRoutes.Edge e)
	{
		return AiRoutes.isEditEdge(e) || AiRoutes.isTrapped(e) ? Integer.MAX_VALUE : e.len();
	}

	/** One edge between the nodes a and b (either direction) with its hops - the page asks it when a far-away edge is selected. */
	private static String graphEdge(Map<String, String> q)
	{
		if (!q.containsKey("a") || !q.containsKey("b"))
		{
			return "{\"edge\":null,\"why\":\"a and b are needed\"}";
		}
		final int a = Integer.parseInt(q.get("a"));
		final int b = Integer.parseInt(q.get("b"));
		final GraphIndex g = graphIndex();
		for (int i = 0; i < g.edges().length; i++)
		{
			final AiRoutes.Edge e = g.edges()[i];
			if (((e.from() == a) && (e.to() == b)) || ((e.from() == b) && (e.to() == a)))
			{
				final StringBuilder sb = new StringBuilder("{\"edge\":");
				edgeJson(sb, e, g.back()[i], true);
				return sb.append('}').toString();
			}
		}
		return "{\"edge\":null}";
	}

	/**
	 * Map labels (11.12): the towns of kb\travel.json (index = AiData town index, named like AiRoutes.areaName does - AiKb.townName)
	 * and the Seven Signs dungeons (AiSignsRules.DUNGEONS: the spot inside where the entrance gatekeeper puts a player).
	 */
	private static String labels()
	{
		final StringBuilder sb = new StringBuilder("{\"towns\":[");
		final List<AiData.Town> towns = AiData.getTowns();
		for (int i = 0; i < towns.size(); i++)
		{
			final AiData.Town t = towns.get(i);
			sb.append(i > 0 ? "," : "").append("{\"i\":").append(i).append(",\"gk\":").append(t.gk()).append(",\"name\":").append(AiLlm.jsonString(AiKb.townName(i))).append(",\"x\":").append(t.x()).append(",\"y\":").append(t.y()).append(",\"z\":").append(t.z()).append('}');
		}
		sb.append("],\"dungeons\":[");
		for (int i = 0; i < AiSignsRules.DUNGEONS.size(); i++)
		{
			final AiSignsRules.Dungeon d = AiSignsRules.DUNGEONS.get(i);
			sb.append(i > 0 ? "," : "").append("{\"name\":").append(AiLlm.jsonString(d.name())).append(",\"necro\":").append(d.necro()).append(",\"x\":").append(d.x()).append(",\"y\":").append(d.y()).append(",\"z\":").append(d.z()).append(",\"min\":").append(d.minLevel()).append(",\"max\":").append(d.maxLevel()).append('}');
		}
		return sb.append("]}").toString();
	}

	private static String learned()
	{
		final StringBuilder sb = new StringBuilder("{\"routes\":[");
		final List<AiLearned.Route> routes = AiLearned.routes();
		for (int i = 0; i < routes.size(); i++)
		{
			final AiLearned.Route r = routes.get(i);
			final String why = AiLearned.junkWhy(r); // ADR-0059: the editor's junk filter ("junk" = a reason is there, as AiLearned.junk).
			sb.append(i > 0 ? "," : "").append("{\"i\":").append(i).append(",\"key\":").append(AiLlm.jsonString(AiLearned.key(r))).append(",\"junk\":").append(!why.isEmpty()).append(",\"why\":").append(AiLlm.jsonString(why)).append(",\"to\":").append(AiLlm.jsonString(r.to())).append(",\"npc\":").append(r.npcId()).append(",\"by\":").append(AiLlm.jsonString(r.by())).append(",\"how\":").append(AiLlm.jsonString(r.how())).append(",\"time\":").append(r.time()).append(",\"end\":[").append(r.x()).append(',').append(r.y()).append(',').append(r.z()).append("],\"pts\":[");
			for (int k = 0; k < r.pts().size(); k++)
			{
				sb.append(k > 0 ? "," : "").append(r.pts().get(k)[0]).append(',').append(r.pts().get(k)[1]);
			}
			sb.append("]}");
		}
		sb.append("],\"traps\":[");
		final List<int[]> traps = AiLearned.traps();
		for (int i = 0; i < traps.size(); i++)
		{
			sb.append(i > 0 ? "," : "").append('[').append(traps.get(i)[0]).append(',').append(traps.get(i)[1]).append(',').append(traps.get(i)[2]).append(']');
		}
		return sb.append("]}").toString();
	}

	private static String teleporters()
	{
		final StringBuilder sb = new StringBuilder("[");
		boolean first = true;
		for (AiJourney.Teleporter t : AiJourney.teleporters())
		{
			sb.append(first ? "" : ",").append("{\"npc\":").append(t.npc()).append(",\"name\":").append(AiLlm.jsonString(t.name())).append(",\"where\":").append(AiLlm.jsonString(t.where())).append(",\"x\":").append(t.x()).append(",\"y\":").append(t.y()).append(",\"z\":").append(t.z()).append(",\"town\":").append(t.town() >= 0).append(",\"dests\":[");
			for (int i = 0; i < t.dests().size(); i++)
			{
				final AiJourney.Dest d = t.dests().get(i);
				sb.append(i > 0 ? "," : "").append("{\"label\":").append(AiLlm.jsonString(d.label())).append(",\"x\":").append(d.x()).append(",\"y\":").append(d.y()).append(",\"z\":").append(d.z()).append(",\"fee\":").append(d.fee()).append('}');
			}
			sb.append("]}");
			first = false;
		}
		return sb.append(']').toString();
	}

	private static String doors()
	{
		final StringBuilder sb = new StringBuilder("[");
		boolean first = true;
		for (Door d : DoorData.getInstance().getDoors())
		{
			if (d == null)
			{
				continue;
			}
			sb.append(first ? "" : ",").append("{\"id\":").append(d.getId()).append(",\"name\":").append(AiLlm.jsonString(String.valueOf(d.getName()))).append(",\"x\":").append(d.getX()).append(",\"y\":").append(d.getY()).append(",\"z\":").append(d.getZ()).append(",\"open\":").append(d.isOpen()).append(",\"hall\":").append(d.getClanHall() != null).append('}');
			first = false;
		}
		return sb.append(']').toString();
	}

	private static String zones()
	{
		final StringBuilder sb = new StringBuilder("[");
		boolean first = true;
		for (AiData.Zone z : AiData.getZones())
		{
			sb.append(first ? "" : ",").append("{\"id\":").append(z.id()).append(",\"name\":").append(AiLlm.jsonString(z.name())).append(",\"min\":").append(z.lvlMin()).append(",\"max\":").append(z.lvlMax()).append(",\"med\":").append(z.lvlMedian()).append(",\"aggro\":").append(Math.round(z.aggroShare() * 100) / 100.0).append(",\"x\":").append(z.x()).append(",\"y\":").append(z.y()).append(",\"r\":").append(z.radius()).append(",\"region\":").append(AiLlm.jsonString(z.region())).append(",\"spots\":[");
			for (int i = 0; i < z.spots().length; i++)
			{
				final int[] s = z.spots()[i];
				sb.append(i > 0 ? "," : "").append('[').append(s[0]).append(',').append(s[1]).append(',').append(s.length > 3 ? s[3] : 1).append(']');
			}
			sb.append("]}");
			first = false;
		}
		return sb.append(']').toString();
	}

	/** Spawned NPCs whose id is the text or whose name / title contains it (at most {@value #NPC_LIMIT}). */
	private static String npcs(String text)
	{
		final String t = text.trim().toLowerCase(Locale.ROOT);
		if (t.isEmpty())
		{
			return "[]";
		}
		final StringBuilder sb = new StringBuilder("[");
		int n = 0;
		for (WorldObject o : World.getVisibleObjects())
		{
			if (!(o instanceof Npc npc) || !npc.isSpawned() || (npc.getInstanceId() != 0) || (o instanceof Door))
			{
				continue;
			}
			final String name = String.valueOf(npc.getName());
			final String title = String.valueOf(npc.getTitle());
			if (!String.valueOf(npc.getId()).equals(t) && !name.toLowerCase(Locale.ROOT).contains(t) && !title.toLowerCase(Locale.ROOT).contains(t))
			{
				continue;
			}
			sb.append(n > 0 ? "," : "").append("{\"id\":").append(npc.getId()).append(",\"name\":").append(AiLlm.jsonString(name)).append(",\"title\":").append(AiLlm.jsonString(title)).append(",\"x\":").append(npc.getX()).append(",\"y\":").append(npc.getY()).append(",\"z\":").append(npc.getZ()).append(",\"monster\":").append(npc.isMonster()).append('}');
			if (++n >= NPC_LIMIT)
			{
				break;
			}
		}
		return sb.append(']').toString();
	}

	/** Live bots (position, level, class, mode, goal, the road they walk, recent stuck points) and the online players. */
	private static String bots()
	{
		final StringBuilder sb = new StringBuilder("{\"bots\":[");
		boolean first = true;
		for (AiBot bot : AiBotManager.getInstance().getBots())
		{
			final Player p = bot.getPlayer();
			if (p == null)
			{
				continue;
			}
			final AiMove.MapState m = bot.getMove().mapState();
			sb.append(first ? "" : ",").append("{\"name\":").append(AiLlm.jsonString(bot.getName())).append(",\"lvl\":").append(p.getLevel()).append(",\"cls\":").append(AiLlm.jsonString(String.valueOf(p.getPlayerClass()))).append(",\"x\":").append(p.getX()).append(",\"y\":").append(p.getY()).append(",\"z\":").append(p.getZ()).append(",\"dead\":").append(p.isDead()).append(",\"hp\":").append((int) ((100 * p.getCurrentHp()) / Math.max(1, p.getMaxHp()))).append(",\"adena\":").append(p.getAdena()).append(",\"mode\":").append(AiLlm.jsonString(String.valueOf(bot.getGoals().getMode()))).append(",\"why\":").append(AiLlm.jsonString(m.why())).append(",\"goal\":");
			sb.append(m.goal() == null ? "null" : "[" + m.goal()[0] + "," + m.goal()[1] + "," + m.goal()[2] + "]").append(",\"roadName\":").append(AiLlm.jsonString(m.roadName())).append(",\"roadKind\":\"").append(m.roadKind()).append("\",\"idx\":").append(m.roadIdx()).append(",\"road\":[");
			for (int i = 0; i < m.road().size(); i++)
			{
				sb.append(i > 0 ? "," : "").append(m.road().get(i)[0]).append(',').append(m.road().get(i)[1]);
			}
			sb.append("],\"stuck\":[");
			for (int i = 0; i < m.stuck().size(); i++)
			{
				sb.append(i > 0 ? "," : "").append(m.stuck().get(i)[0]).append(',').append(m.stuck().get(i)[1]);
			}
			sb.append("]}");
			first = false;
		}
		sb.append("],\"players\":[");
		first = true;
		for (Player p : World.getPlayers())
		{
			if ((p == null) || !p.isOnline() || AiBotManager.getInstance().isBot(p))
			{
				continue;
			}
			sb.append(first ? "" : ",").append("{\"name\":").append(AiLlm.jsonString(p.getName())).append(",\"x\":").append(p.getX()).append(",\"y\":").append(p.getY()).append(",\"z\":").append(p.getZ()).append(",\"gm\":").append(p.isGM()).append('}');
			first = false;
		}
		return sb.append("]}").toString();
	}

	/** The ground under a point (the top layer, or the one nearest to z when given). */
	private static String height(Map<String, String> q)
	{
		final int x = Integer.parseInt(q.getOrDefault("x", "0"));
		final int y = Integer.parseInt(q.getOrDefault("y", "0"));
		final int z = q.containsKey("z") ? Integer.parseInt(q.get("z")) : Short.MAX_VALUE;
		final boolean geo = GeoEngine.getInstance().hasGeo(x, y);
		return "{\"x\":" + x + ",\"y\":" + y + ",\"z\":" + (geo ? AiMapTiles.heightAt(x, y, z) : 0) + ",\"geo\":" + geo + ",\"area\":" + AiLlm.jsonString(AiRoutes.areaName(x, y)) + "}";
	}

	private static String edits()
	{
		final StringBuilder sb = new StringBuilder("{\"edits\":[");
		final List<AiRoutes.RouteEdit> list = AiRoutes.edits();
		for (int i = 0; i < list.size(); i++)
		{
			sb.append(i > 0 ? "," : "").append(editJson(list.get(i)));
		}
		return sb.append("]}").toString();
	}

	private static String editJson(AiRoutes.RouteEdit e)
	{
		final StringBuilder sb = new StringBuilder("{\"id\":").append(AiLlm.jsonString(e.id())).append(",\"type\":").append(AiLlm.jsonString(e.type())).append(",\"oneway\":").append(e.oneway()).append(",\"note\":").append(AiLlm.jsonString(e.note())).append(",\"time\":").append(AiLlm.jsonString(e.time())).append(",\"result\":").append(AiLlm.jsonString(AiRoutes.editResult(e.id()))).append(",\"pts\":[");
		for (int k = 0; k < e.pts().length; k++)
		{
			final int[] p = e.pts()[k];
			sb.append(k > 0 ? "," : "").append('[').append(p[0]).append(',').append(p[1]).append(',').append(p.length > 2 ? p[2] : 0).append(']');
		}
		return sb.append("]}").toString();
	}

	// ---------------------------------------------------------------- actions

	/** [[x, y(, z)], ...] of a request; a missing height is the geodata's: the layer nearest to the point before (the top one first). */
	private static List<int[]> points(Object body, String key, int zStart)
	{
		final List<int[]> out = new ArrayList<>();
		int z = zStart;
		for (Object o : AiData.getList(body, key))
		{
			final List<?> p = (List<?>) o;
			final int x = ((Double) p.get(0)).intValue();
			final int y = ((Double) p.get(1)).intValue();
			z = (p.size() > 2) && (p.get(2) != null) ? ((Double) p.get(2)).intValue() : AiMapTiles.heightAt(x, y, z);
			out.add(new int[] { x, y, z });
		}
		return out;
	}

	private static int[] point(Object body, String key)
	{
		final List<int[]> one = new ArrayList<>();
		final List<?> p = AiData.getList(body, key);
		if (p.size() < 2)
		{
			return null;
		}
		final int x = ((Double) p.get(0)).intValue();
		final int y = ((Double) p.get(1)).intValue();
		one.add(new int[] { x, y, (p.size() > 2) && (p.get(2) != null) ? ((Double) p.get(2)).intValue() : AiMapTiles.heightAt(x, y, Short.MAX_VALUE) });
		return one.get(0);
	}

	/**
	 * Checks a drawn line the way the core moves a bot along it (Creature.moveToLocation): for every stretch the straight move check
	 * ({@code getValidLocation}); if it stops more than {@value #ARRIVE} short, the core's own path search ({@code PathFinding}, up
	 * to {@value #CORE_PATH_SPAN}) takes over. Per stretch: {@code s} = "ok" (straight), "core" (the core walks round - usually
	 * stairs and slopes), "bad" (the bot stops at {@code bad} = where the straight move ends). @return the points with their heights
	 */
	private static String check(Object body)
	{
		final List<int[]> pts = points(body, "pts", AiData.getInt(body, "z") != 0 ? AiData.getInt(body, "z") : Short.MAX_VALUE);
		final GeoEngine geo = GeoEngine.getInstance();
		final StringBuilder sb = new StringBuilder("{\"pts\":[");
		for (int i = 0; i < pts.size(); i++)
		{
			sb.append(i > 0 ? "," : "").append('[').append(pts.get(i)[0]).append(',').append(pts.get(i)[1]).append(',').append(pts.get(i)[2]).append(']');
		}
		sb.append("],\"segs\":[");
		int bad = 0;
		int core = 0;
		for (int i = 1; i < pts.size(); i++)
		{
			final int[] a = pts.get(i - 1);
			final int[] b = pts.get(i);
			final double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
			String state = "ok";
			int[] stop = null;
			if (geo.hasGeo(a[0], a[1]) && geo.hasGeo(b[0], b[1]))
			{
				final Location v = geo.getValidLocation(a[0], a[1], a[2], b[0], b[1], b[2], 0);
				if (Math.hypot(b[0] - v.getX(), b[1] - v.getY()) > ARRIVE)
				{
					state = "bad";
					stop = new int[] { v.getX(), v.getY() };
					if (len <= CORE_PATH_SPAN)
					{
						try
						{
							final List<GeoLocation> path = PathFinding.getInstance().findPath(a[0], a[1], a[2], b[0], b[1], b[2], 0, true);
							if ((path != null) && (path.size() > 1))
							{
								state = "core";
							}
						}
						catch (Throwable e)
						{
							LOGGER.log(Level.FINE, "AiMap: core path search failed", e);
						}
					}
				}
			}
			if (state.equals("bad"))
			{
				bad++;
			}
			else if (state.equals("core"))
			{
				core++;
			}
			sb.append(i > 1 ? "," : "").append("{\"s\":\"").append(state).append("\",\"ok\":").append(!state.equals("bad")).append(",\"len\":").append((int) len).append(",\"bad\":").append(stop == null ? "null" : "[" + stop[0] + "," + stop[1] + "]").append('}');
		}
		return sb.append("],\"bad\":").append(bad).append(",\"core\":").append(core).append('}').toString();
	}

	/** A stretch by the geodata path search of the bots (AiPath: unlimited A*, closed doors are walls). */
	private static String fix(Object body) throws InterruptedException
	{
		final int[] a = point(body, "a");
		final int[] b = point(body, "b");
		if ((a == null) || (b == null))
		{
			return "{\"ok\":false,\"why\":\"a and b are needed\"}";
		}
		final AiPath.Ticket t = AiPath.request(a[0], a[1], a[2], b[0], b[1], b[2], 60, 0, List.of(), "map editor");
		if (t == null)
		{
			return "{\"ok\":false,\"why\":" + AiLlm.jsonString(Math.hypot(b[0] - a[0], b[1] - a[1]) > AiPath.MAX_SPAN ? "too long for one search (more than " + AiPath.MAX_SPAN + "): put a point in the middle" : "no geodata here") + "}";
		}
		final long until = System.currentTimeMillis() + FIX_WAIT_MS;
		while (!t.done && (System.currentTimeMillis() < until))
		{
			Thread.sleep(50);
		}
		final List<int[]> pts = t.done ? t.pts : null;
		if (pts == null)
		{
			return "{\"ok\":false,\"why\":" + AiLlm.jsonString(t.done ? "no way by the geodata (" + t.why + ")" : "the path search did not answer in " + (FIX_WAIT_MS / 1000) + " s") + "}";
		}
		final StringBuilder sb = new StringBuilder("{\"ok\":true,\"pts\":[");
		for (int i = 0; i < pts.size(); i++)
		{
			sb.append(i > 0 ? "," : "").append('[').append(pts.get(i)[0]).append(',').append(pts.get(i)[1]).append(',').append(pts.get(i)[2]).append(']');
		}
		return sb.append("]}").toString();
	}

	/**
	 * A -> B like a bot: the journey planner (walking over the road graph, teleports within the adena) - every walk drawn along the
	 * road the bot would take (AiRoutes.plan; straight where it walks off-road).
	 */
	private static String plan(Object body)
	{
		final int[] a = point(body, "a");
		final int[] b = point(body, "b");
		if ((a == null) || (b == null))
		{
			return "{\"ok\":false,\"why\":\"a and b are needed\"}";
		}
		final int level = Math.max(1, AiData.getInt(body, "level"));
		final long adena = Math.max(0, (long) AiData.getDouble(body, "adena"));
		final AiJourney.Plan plan = AiJourney.plan(a[0], a[1], a[2], level, adena, null, b[0], b[1], b[2]);
		final StringBuilder sb = new StringBuilder("{\"ok\":").append(plan.exists()).append(",\"describe\":").append(AiLlm.jsonString(plan.describe())).append(",\"cost\":").append(plan.exists() ? (long) plan.cost() : -1).append(",\"fee\":").append(plan.fee()).append(",\"parts\":[");
		if (plan.exists())
		{
			int[] from = a;
			boolean first = true;
			for (AiJourney.Leg leg : plan.legs())
			{
				if ((leg.tp() == null) || (leg.dest() == null))
				{
					continue; // SoE / unstuck legs are not planned here (no escape for a point on the map).
				}
				final int[] tp = { leg.tp().x(), leg.tp().y(), leg.tp().z() };
				sb.append(first ? "" : ",").append(walkPart(from, tp, level));
				sb.append(",{\"kind\":\"tp\",\"from\":[").append(tp[0]).append(',').append(tp[1]).append("],\"to\":[").append(leg.dest().x()).append(',').append(leg.dest().y()).append("],\"label\":").append(AiLlm.jsonString(leg.text())).append(",\"fee\":").append(leg.fee()).append('}');
				from = new int[] { leg.dest().x(), leg.dest().y(), leg.dest().z() };
				first = false;
			}
			sb.append(first ? "" : ",").append(walkPart(from, b, level));
		}
		return sb.append("]}").toString();
	}

	private static String walkPart(int[] from, int[] to, int level)
	{
		final AiRoutes.Route r = AiRoutes.plan(from[0], from[1], from[2], to[0], to[1], to[2], Set.of(), level);
		final StringBuilder sb = new StringBuilder("{\"kind\":\"walk\",\"road\":").append(AiLlm.jsonString(r == null ? "" : r.entry() + " -> " + r.exit())).append(",\"pts\":[").append(from[0]).append(',').append(from[1]);
		if (r != null)
		{
			for (int[] p : r.pts())
			{
				sb.append(',').append(p[0]).append(',').append(p[1]);
			}
		}
		return sb.append(',').append(to[0]).append(',').append(to[1]).append("]}").toString();
	}

	/**
	 * Saves a road edit and applies it to the graph at once: road / block (oneway - only pts[0] -> pts[last] closed) / reshape; ADR-0059 -
	 * wall (a line of 2+ points) and move (exactly 2 points: the old place of a node and the new one).
	 */
	private static String addEdit(Object body) throws IOException
	{
		final String type = AiData.getString(body, "type", "");
		if (!Set.of("road", "block", "reshape", "wall", "move").contains(type))
		{
			return "{\"ok\":false,\"why\":\"type must be road, block, reshape, wall or move\"}";
		}
		final List<int[]> pts = points(body, "pts", AiData.getInt(body, "z") != 0 ? AiData.getInt(body, "z") : Short.MAX_VALUE);
		if (pts.size() < 2)
		{
			return "{\"ok\":false,\"why\":\"at least 2 points\"}";
		}
		if (type.equals("move") && ((pts.size() != 2) || ((pts.get(0)[0] == pts.get(1)[0]) && (pts.get(0)[1] == pts.get(1)[1]))))
		{
			return "{\"ok\":false,\"why\":\"move needs exactly 2 different points: the old place of the node and the new one\"}";
		}
		final boolean oneway = !type.equals("wall") && !type.equals("move") && AiData.getBoolean(body, "oneway", false);
		final AiRoutes.RouteEdit edit = new AiRoutes.RouteEdit("e" + Long.toString(System.currentTimeMillis(), 36), type, pts.toArray(new int[0][]), oneway, AiData.getString(body, "note", ""), java.time.LocalDateTime.now().withNano(0).toString());
		final List<AiRoutes.RouteEdit> list = new ArrayList<>(AiRoutes.readEdits());
		list.add(edit);
		AiRoutes.writeEdits(list);
		AiData.reloadRoutes();
		LOGGER.info("AiMap: road edit " + edit.id() + " (" + type + ", " + pts.size() + " points) - " + AiRoutes.editResult(edit.id()));
		return "{\"ok\":true,\"edit\":" + editJson(edit) + ",\"graph\":" + AiLlm.jsonString(AiRoutes.describe()) + "}";
	}

	private static String deleteEdit(Object body) throws IOException
	{
		final String id = AiData.getString(body, "id", "");
		final List<AiRoutes.RouteEdit> list = new ArrayList<>(AiRoutes.readEdits());
		if (!list.removeIf(e -> e.id().equals(id)))
		{
			return "{\"ok\":false,\"why\":\"no edit " + id + "\"}";
		}
		AiRoutes.writeEdits(list);
		AiData.reloadRoutes();
		LOGGER.info("AiMap: road edit " + id + " deleted.");
		return "{\"ok\":true}";
	}

	/** Deletes a learned route (the one at index i of the last list, if its time still matches). */
	private static String deleteLearned(Object body)
	{
		final int i = AiData.getInt(body, "i");
		final long time = (long) AiData.getDouble(body, "time");
		final List<AiLearned.Route> routes = AiLearned.routes();
		if ((i < 0) || (i >= routes.size()) || (routes.get(i).time() != time))
		{
			return "{\"ok\":false,\"why\":\"the list changed - reload the layer\"}";
		}
		return "{\"ok\":" + AiLearned.removeRoute(routes.get(i)) + "}";
	}

	private static String deleteProblem(Object body)
	{
		return "{\"ok\":" + AiLearned.removeProblem(AiData.getString(body, "time", ""), AiData.getInt(body, "x"), AiData.getInt(body, "y")) + "}";
	}

	/** Teleports an online GM (the named one, or the first) to the point - to look at the place in the game. */
	private static String teleportGm(Object body)
	{
		final int[] p = point(body, "at");
		final String name = AiData.getString(body, "name", "");
		if (p == null)
		{
			return "{\"ok\":false,\"why\":\"at = [x, y] is needed\"}";
		}
		Player gm = null;
		for (Player pl : World.getPlayers())
		{
			if ((pl != null) && pl.isOnline() && pl.isGM() && !AiBotManager.getInstance().isBot(pl) && (name.isEmpty() || pl.getName().equalsIgnoreCase(name)))
			{
				gm = pl;
				break;
			}
		}
		if (gm == null)
		{
			return "{\"ok\":false,\"why\":\"no GM in the game\"}";
		}
		final Player target = gm;
		final Location loc = new Location(p[0], p[1], p[2] + 20);
		ThreadPool.execute(() -> target.teleToLocation(loc));
		return "{\"ok\":true,\"gm\":" + AiLlm.jsonString(gm.getName()) + ",\"z\":" + p[2] + "}";
	}
}
