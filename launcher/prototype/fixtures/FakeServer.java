/*
 * Launcher prototype fixture: imitation of the Game Server control API (launcher plan, section 3; files 5.2).
 * Not a game server. Run from source with the project JDK (read only):
 *
 *   java -XX:-UsePerfData -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 FakeServer.java --port N --marker PATH [keys]
 *
 *   --port N              loopback port of the API (required; 3306, 3307, 8080, 8081, 8787, 1420, 2106, 7777 refused)
 *   --marker PATH         file written by the shutdown hook after the fake save (required)
 *   --save-ms N           pause of the fake save in the shutdown hook, ms (default 5000, as Shutdown.java:538)
 *   --ready-after-ms N    "ready" after N ms of uptime (default 1500)
 *   --live-players N      live players for the default countdown: 30 s if N > 0, else 1 s (default 0)
 *   --tick-ms N           a stdout line every N ms, 0 = none (default 1000)
 *   --other-countdown N   start a countdown "by other" (like the Swing menu) at start, N seconds
 *   --gui                 Swing window with a "Shutdown 600" button (the server menu) - worst case of E1
 *   --hang-save           the shutdown hook never finishes (stop timeout test of E5)
 *
 * Environment: L2SP_CONTROL_TOKEN (base64url, at least 32 bytes; missing or bad = API off, one WARNING),
 * L2SP_INSTANCE_ID (UUID of the run; random if missing).
 * API: GET /api/launcher/v1/identity, GET .../status, POST .../shutdown {"seconds":1..3600,"replace":bool}, POST .../abort.
 * Request checks in order (plan 3.3): Host == 127.0.0.1:<port> (403 bad_host), no Origin (403 browser_origin),
 * GET or POST only (405), Authorization: Bearer <token> (401), POST: application/json (415), body <= 4096 bytes (413).
 * Exit: System.exit(0) after the countdown; the shutdown hook sleeps --save-ms, writes the marker and prints
 * "The server has been successfully shut down in N seconds." TerminateProcess skips the hook: no marker.
 */

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public final class FakeServer
{
	private static final String PREFIX = "/api/launcher/v1";
	private static final int[] RESERVED_PORTS =
	{
		3306,
		3307,
		8080,
		8081,
		8787,
		1420,
		2106,
		7777
	};
	private static final int MAX_BODY = 4096;
	private static final Object LOCK = new Object();
	private static final long STARTED_AT = System.currentTimeMillis();

	private static int _port;
	private static Path _marker;
	private static int _saveMs = 5000;
	private static int _readyAfterMs = 1500;
	private static int _livePlayers;
	private static int _tickMs = 1000;
	private static int _otherCountdown;
	private static boolean _gui;
	private static boolean _hangSave;

	private static byte[] _tokenHash;
	private static String _instanceId;
	private static Countdown _countdown;
	private static volatile boolean _saving;
	private static volatile long _lastRefusalLog;

	private FakeServer()
	{
	}

	/** Countdown thread, like Shutdown in the core: one tick per second, then System.exit(0). */
	private static final class Countdown extends Thread
	{
		final String by;
		final int seconds;
		final long deadline;
		volatile boolean aborted;

		Countdown(String by, int seconds)
		{
			super("countdown");
			setDaemon(true);
			this.by = by;
			this.seconds = seconds;
			deadline = System.currentTimeMillis() + (seconds * 1000L);
		}

		@Override
		public void run()
		{
			for (int left = seconds; left > 0; left--)
			{
				out("[fake] остановка через " + left + " с (by " + by + ")");
				try
				{
					Thread.sleep(1000);
				}
				catch (InterruptedException e)
				{
					return;
				}
				if (aborted)
				{
					return;
				}
			}
			synchronized (LOCK)
			{
				if (aborted)
				{
					return;
				}
				_saving = true;
			}
			out("[fake] countdown is over, saving");
			System.exit(0);
		}
	}

	private static void out(String line)
	{
		System.out.println(line);
		System.out.flush();
	}

	private static void err(String line)
	{
		System.err.println(line);
		System.err.flush();
	}

	private static int intArg(String[] args, int index, String key)
	{
		if (index >= args.length)
		{
			throw new IllegalArgumentException(key + " needs a value");
		}
		try
		{
			return Integer.parseInt(args[index]);
		}
		catch (NumberFormatException e)
		{
			throw new IllegalArgumentException(key + ": not a number: " + args[index]);
		}
	}

	private static void parseArgs(String[] args)
	{
		for (int i = 0; i < args.length; i++)
		{
			switch (args[i])
			{
				case "--port" -> _port = intArg(args, ++i, "--port");
				case "--marker" ->
				{
					if (++i >= args.length)
					{
						throw new IllegalArgumentException("--marker needs a path");
					}
					_marker = Path.of(args[i]);
				}
				case "--save-ms" -> _saveMs = intArg(args, ++i, "--save-ms");
				case "--ready-after-ms" -> _readyAfterMs = intArg(args, ++i, "--ready-after-ms");
				case "--live-players" -> _livePlayers = intArg(args, ++i, "--live-players");
				case "--tick-ms" -> _tickMs = intArg(args, ++i, "--tick-ms");
				case "--other-countdown" -> _otherCountdown = intArg(args, ++i, "--other-countdown");
				case "--gui" -> _gui = true;
				case "--hang-save" -> _hangSave = true;
				default -> throw new IllegalArgumentException("unknown argument: " + args[i]);
			}
		}
		if ((_port <= 0) || (_port > 65535))
		{
			throw new IllegalArgumentException("--port is required (1..65535)");
		}
		for (int reserved : RESERVED_PORTS)
		{
			if (_port == reserved)
			{
				throw new IllegalArgumentException("port " + _port + " is reserved for the project");
			}
		}
		if (_marker == null)
		{
			throw new IllegalArgumentException("--marker is required");
		}
		if ((_saveMs < 0) || (_readyAfterMs < 0) || (_tickMs < 0) || (_livePlayers < 0) || (_otherCountdown < 0))
		{
			throw new IllegalArgumentException("negative values are not allowed");
		}
	}

	private static byte[] sha256(byte[] data)
	{
		try
		{
			return MessageDigest.getInstance("SHA-256").digest(data);
		}
		catch (NoSuchAlgorithmException e)
		{
			throw new IllegalStateException(e);
		}
	}

	/** Only the SHA-256 of a valid token is kept (plan 3.2); null = API off. */
	private static byte[] tokenHashFromEnvironment()
	{
		final String token = System.getenv("L2SP_CONTROL_TOKEN");
		if (token == null)
		{
			return null;
		}
		try
		{
			if (Base64.getUrlDecoder().decode(token).length < 32)
			{
				return null;
			}
		}
		catch (IllegalArgumentException e)
		{
			return null;
		}
		return sha256(token.getBytes(StandardCharsets.US_ASCII));
	}

	public static void main(String[] args) throws Exception
	{
		try
		{
			parseArgs(args);
		}
		catch (IllegalArgumentException e)
		{
			err("[fake] " + e.getMessage());
			System.exit(2);
			return;
		}
		final String instance = System.getenv("L2SP_INSTANCE_ID");
		_instanceId = ((instance == null) || instance.isBlank()) ? UUID.randomUUID().toString() : instance;
		_tokenHash = tokenHashFromEnvironment();

		Runtime.getRuntime().addShutdownHook(new Thread(FakeServer::saveAndMark, "fake-save"));

		out("[fake] старт: pid " + ProcessHandle.current().pid() + ", порт " + _port + ", instanceId " + _instanceId);
		err("[fake] ошибка для проверки потока stderr — ёЁ");

		if (_tokenHash == null)
		{
			err("[fake] WARNING: control API is off: L2SP_CONTROL_TOKEN is missing or invalid");
		}
		else
		{
			startApi();
		}
		if (_tickMs > 0)
		{
			final Thread ticker = new Thread(FakeServer::tick, "ticker");
			ticker.setDaemon(true);
			ticker.start();
		}
		if (_otherCountdown > 0)
		{
			synchronized (LOCK)
			{
				_countdown = new Countdown("other", _otherCountdown);
				_countdown.start();
			}
		}
		if (_gui && !GraphicsEnvironment.isHeadless())
		{
			SwingUtilities.invokeLater(FakeServer::showWindow);
		}
		// The JVM lives until System.exit (countdown, window close, console close).
		Thread.currentThread().join();
	}

	private static void tick()
	{
		long n = 0;
		while (true)
		{
			try
			{
				Thread.sleep(_tickMs);
			}
			catch (InterruptedException e)
			{
				return;
			}
			n++;
			out("[fake] tick " + n + ": мир живёт — ёЁ");
		}
	}

	private static void saveAndMark()
	{
		final long begin = System.currentTimeMillis();
		out("[fake] saving the world (fake), " + _saveMs + " ms");
		try
		{
			if (_hangSave)
			{
				Thread.sleep(Long.MAX_VALUE);
			}
			Thread.sleep(_saveMs);
			if (_marker.getParent() != null)
			{
				Files.createDirectories(_marker.getParent());
			}
			Files.writeString(_marker, "instanceId=" + _instanceId + "\npid=" + ProcessHandle.current().pid() + "\nsavedAt=" + Instant.now() + "\n", StandardCharsets.UTF_8);
		}
		catch (InterruptedException | IOException e)
		{
			err("[fake] save failed: " + e);
			return;
		}
		out("The server has been successfully shut down in " + ((System.currentTimeMillis() - begin) / 1000) + " seconds.");
	}

	private static void showWindow()
	{
		final JFrame frame = new JFrame("FakeServer (Swing) :" + _port);
		final JPanel panel = new JPanel();
		panel.add(new JLabel("Fake Game Server, instance " + _instanceId));
		final JButton shutdown = new JButton("Shutdown 600 (server menu)");
		shutdown.addActionListener(e -> startOtherCountdown(600));
		panel.add(shutdown);
		frame.setContentPane(panel);
		frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
		frame.pack();
		frame.setLocationByPlatform(true);
		frame.setVisible(true);
	}

	private static void startOtherCountdown(int seconds)
	{
		synchronized (LOCK)
		{
			if (_saving || ((_countdown != null) && _countdown.isAlive()))
			{
				return;
			}
			_countdown = new Countdown("other", seconds);
			_countdown.start();
		}
	}

	private static void startApi() throws IOException
	{
		final HttpServer server;
		try
		{
			server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), _port), 0);
		}
		catch (IOException e)
		{
			err("[fake] WARNING: control API is off: port " + _port + " is busy (" + e.getMessage() + ")");
			return;
		}
		server.setExecutor(Executors.newFixedThreadPool(3, r ->
		{
			final Thread t = new Thread(r, "api");
			t.setDaemon(true);
			return t;
		}));
		server.createContext("/", FakeServer::handle);
		server.start();
		out("[fake] API на 127.0.0.1:" + _port + ", instanceId " + _instanceId);
	}

	private static void refusal(String code)
	{
		final long now = System.currentTimeMillis();
		if ((now - _lastRefusalLog) >= 60_000)
		{
			_lastRefusalLog = now;
			err("[fake] refused request: " + code);
		}
	}

	private static String quote(String text)
	{
		final StringBuilder sb = new StringBuilder("\"");
		for (char c : text.toCharArray())
		{
			switch (c)
			{
				case '"' -> sb.append("\\\"");
				case '\\' -> sb.append("\\\\");
				case '\n' -> sb.append("\\n");
				case '\r' -> sb.append("\\r");
				case '\t' -> sb.append("\\t");
				default ->
				{
					if ((c < 0x20) || (c > 0x7e))
					{
						sb.append(String.format("\\u%04x", (int) c));
					}
					else
					{
						sb.append(c);
					}
				}
			}
		}
		return sb.append('"').toString();
	}

	private static void send(HttpExchange ex, int status, String json) throws IOException
	{
		final byte[] body = json.getBytes(StandardCharsets.UTF_8);
		final Headers h = ex.getResponseHeaders();
		h.set("Content-Type", "application/json; charset=utf-8");
		h.set("Cache-Control", "no-store");
		ex.sendResponseHeaders(status, body.length);
		try (OutputStream os = ex.getResponseBody())
		{
			os.write(body);
		}
	}

	private static void error(HttpExchange ex, int status, String code, String message) throws IOException
	{
		if ((status == 401) || (status == 403) || (status == 405) || (status == 413) || (status == 415))
		{
			refusal(code);
		}
		send(ex, status, "{\"error\":" + quote(code) + ",\"message\":" + quote(message) + "}");
	}

	private static boolean authorized(String header)
	{
		if ((header == null) || !header.startsWith("Bearer "))
		{
			return false;
		}
		final byte[] hash = sha256(header.substring(7).getBytes(StandardCharsets.UTF_8));
		return MessageDigest.isEqual(hash, _tokenHash);
	}

	private static void handle(HttpExchange ex) throws IOException
	{
		try
		{
			final Headers h = ex.getRequestHeaders();
			if (!("127.0.0.1:" + _port).equals(h.getFirst("Host")))
			{
				error(ex, 403, "bad_host", "Host must be 127.0.0.1:" + _port);
				return;
			}
			if (h.containsKey("Origin"))
			{
				error(ex, 403, "browser_origin", "requests from a page are refused");
				return;
			}
			final String method = ex.getRequestMethod();
			if (!"GET".equals(method) && !"POST".equals(method))
			{
				error(ex, 405, "method_not_allowed", "GET or POST only");
				return;
			}
			if (!authorized(h.getFirst("Authorization")))
			{
				error(ex, 401, "unauthorized", "bearer token required");
				return;
			}
			String body = "";
			if ("POST".equals(method))
			{
				final String type = h.getFirst("Content-Type");
				if ((type == null) || !type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT).equals("application/json"))
				{
					error(ex, 415, "unsupported_media_type", "Content-Type must be application/json");
					return;
				}
				final byte[] data = ex.getRequestBody().readNBytes(MAX_BODY + 1);
				if (data.length > MAX_BODY)
				{
					error(ex, 413, "body_too_large", "body is limited to " + MAX_BODY + " bytes");
					return;
				}
				body = new String(data, StandardCharsets.UTF_8);
			}
			route(ex, method, ex.getRequestURI().getPath(), body);
		}
		finally
		{
			ex.close();
		}
	}

	private static void route(HttpExchange ex, String method, String path, String body) throws IOException
	{
		final String name = path.startsWith(PREFIX + "/") ? path.substring(PREFIX.length() + 1) : "";
		final String expected = switch (name)
		{
			case "identity", "status" -> "GET";
			case "shutdown", "abort" -> "POST";
			default -> null;
		};
		if (expected == null)
		{
			error(ex, 404, "not_found", "no such route");
			return;
		}
		if (!expected.equals(method))
		{
			error(ex, 405, "method_not_allowed", name + " takes " + expected);
			return;
		}
		switch (name)
		{
			case "identity" -> send(ex, 200, identity());
			case "status" -> send(ex, 200, status());
			case "shutdown" -> shutdown(ex, body);
			default -> abort(ex);
		}
	}

	private static String identity()
	{
		return "{\"api\":1,\"features\":[\"status\",\"shutdown\",\"abort\"],\"instanceId\":" + quote(_instanceId) + ",\"pid\":" + ProcessHandle.current().pid() + ",\"startedAt\":" + quote(Instant.ofEpochMilli(STARTED_AT).toString()) + ",\"module\":\"aibots\"}";
	}

	private static String shutdownJson(Countdown c)
	{
		return "{\"by\":" + quote(c.by) + ",\"seconds\":" + c.seconds + ",\"deadline\":" + quote(Instant.ofEpochMilli(c.deadline).toString()) + "}";
	}

	private static String status()
	{
		final long uptime = System.currentTimeMillis() - STARTED_AT;
		final boolean ready = uptime >= _readyAfterMs;
		final Countdown c;
		synchronized (LOCK)
		{
			c = ((_countdown != null) && _countdown.isAlive() && !_countdown.aborted) ? _countdown : null;
		}
		final String state = _saving ? "saving" : (c != null) ? "stopping" : ready ? "running" : "starting";
		final Runtime rt = Runtime.getRuntime();
		final long heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
		return "{\"state\":" + quote(state) + ",\"ready\":" + (ready && !_saving && (c == null)) + ",\"readiness\":{\"module\":" + ready + ",\"gamePort\":" + ready + ",\"loginRegistered\":" + ready + "},\"bots\":{\"inWorld\":0,\"roster\":0},\"players\":{\"live\":" + _livePlayers + ",\"inWorld\":" + _livePlayers + "},\"shutdown\":" + ((c == null) ? "null" : shutdownJson(c)) + ",\"heapUsedMb\":" + heapMb + ",\"uptimeSeconds\":" + (uptime / 1000) + "}";
	}

	/** Shutdown without a double countdown (plan 3.4, steps 1-6), under one lock. */
	private static void shutdown(HttpExchange ex, String body) throws IOException
	{
		final Map<String, Object> request;
		try
		{
			request = MiniJson.object(body.isBlank() ? "{}" : body);
		}
		catch (IllegalArgumentException e)
		{
			error(ex, 400, "bad_request", e.getMessage());
			return;
		}
		for (String key : request.keySet())
		{
			if (!"seconds".equals(key) && !"replace".equals(key))
			{
				error(ex, 400, "bad_request", "unknown field " + key);
				return;
			}
		}
		Integer seconds = null;
		final Object rawSeconds = request.get("seconds");
		if (rawSeconds != null)
		{
			if (!(rawSeconds instanceof Long) || ((Long) rawSeconds < 1) || ((Long) rawSeconds > 3600))
			{
				error(ex, 400, "bad_request", "seconds must be an integer 1..3600");
				return;
			}
			seconds = ((Long) rawSeconds).intValue();
		}
		final Object rawReplace = request.get("replace");
		if ((rawReplace != null) && !(rawReplace instanceof Boolean))
		{
			error(ex, 400, "bad_request", "replace must be true or false");
			return;
		}
		final boolean replace = Boolean.TRUE.equals(rawReplace);

		synchronized (LOCK)
		{
			if (_saving)
			{
				error(ex, 409, "too_late", "the world is being saved");
				return;
			}
			final Countdown running = ((_countdown != null) && _countdown.isAlive() && !_countdown.aborted) ? _countdown : null;
			if ((running != null) && !replace)
			{
				if ("other".equals(running.by))
				{
					send(ex, 409, "{\"error\":\"shutdown_in_progress\",\"message\":\"a countdown started elsewhere runs\",\"by\":\"other\",\"shutdown\":" + shutdownJson(running) + "}");
					return;
				}
				if ((seconds == null) || (seconds == running.seconds))
				{
					send(ex, 200, "{\"state\":\"stopping\",\"seconds\":" + running.seconds + ",\"deadline\":" + quote(Instant.ofEpochMilli(running.deadline).toString()) + ",\"livePlayers\":" + _livePlayers + "}");
					return;
				}
				send(ex, 409, "{\"error\":\"shutdown_in_progress\",\"message\":\"another countdown runs; send replace:true\",\"by\":\"launcher\",\"shutdown\":" + shutdownJson(running) + "}");
				return;
			}
			if (running != null)
			{
				running.aborted = true;
				running.interrupt();
				try
				{
					running.join(3000);
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
				}
				out("[fake] countdown replaced");
			}
			final int effective = (seconds != null) ? seconds : (_livePlayers > 0) ? 30 : 1;
			_countdown = new Countdown("launcher", effective);
			_countdown.start();
			out("[fake] shutdown requested by the launcher: " + effective + " s, live players " + _livePlayers);
			send(ex, 202, "{\"state\":\"stopping\",\"seconds\":" + effective + ",\"deadline\":" + quote(Instant.ofEpochMilli(_countdown.deadline).toString()) + ",\"livePlayers\":" + _livePlayers + "}");
		}
	}

	private static void abort(HttpExchange ex) throws IOException
	{
		synchronized (LOCK)
		{
			final Countdown running = ((_countdown != null) && _countdown.isAlive() && !_countdown.aborted && !_saving) ? _countdown : null;
			if (running == null)
			{
				send(ex, 200, "{\"aborted\":false}");
				return;
			}
			running.aborted = true;
			running.interrupt();
			try
			{
				running.join(3000);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
			_countdown = null;
			out("[fake] countdown aborted");
			send(ex, 200, "{\"aborted\":true}");
		}
	}

	/** Flat JSON object reader: string keys; values are integers (Long), fractions (Double), booleans, strings, null. */
	private static final class MiniJson
	{
		private final String _text;
		private int _pos;

		private MiniJson(String text)
		{
			_text = text;
		}

		static Map<String, Object> object(String text)
		{
			final MiniJson p = new MiniJson(text);
			final Map<String, Object> map = p.readObject();
			p.skipSpace();
			if (p._pos != text.length())
			{
				throw new IllegalArgumentException("trailing text after the object");
			}
			return map;
		}

		private void skipSpace()
		{
			while ((_pos < _text.length()) && Character.isWhitespace(_text.charAt(_pos)))
			{
				_pos++;
			}
		}

		private char next()
		{
			skipSpace();
			if (_pos >= _text.length())
			{
				throw new IllegalArgumentException("unexpected end of JSON");
			}
			return _text.charAt(_pos);
		}

		private void expect(char c)
		{
			if (next() != c)
			{
				throw new IllegalArgumentException("expected '" + c + "' at " + _pos);
			}
			_pos++;
		}

		private Map<String, Object> readObject()
		{
			final Map<String, Object> map = new LinkedHashMap<>();
			expect('{');
			if (next() == '}')
			{
				_pos++;
				return map;
			}
			while (true)
			{
				final String key = readString();
				expect(':');
				if (map.put(key, readValue()) != null)
				{
					throw new IllegalArgumentException("duplicate field " + key);
				}
				final char c = next();
				_pos++;
				if (c == '}')
				{
					return map;
				}
				if (c != ',')
				{
					throw new IllegalArgumentException("expected ',' or '}'");
				}
			}
		}

		private String readString()
		{
			expect('"');
			final StringBuilder sb = new StringBuilder();
			while (_pos < _text.length())
			{
				final char c = _text.charAt(_pos++);
				if (c == '"')
				{
					return sb.toString();
				}
				if (c == '\\')
				{
					if (_pos >= _text.length())
					{
						break;
					}
					final char e = _text.charAt(_pos++);
					switch (e)
					{
						case '"', '\\', '/' -> sb.append(e);
						case 'n' -> sb.append('\n');
						case 't' -> sb.append('\t');
						case 'r' -> sb.append('\r');
						case 'b' -> sb.append('\b');
						case 'f' -> sb.append('\f');
						case 'u' ->
						{
							if ((_pos + 4) > _text.length())
							{
								throw new IllegalArgumentException("bad \\u escape");
							}
							sb.append((char) Integer.parseInt(_text.substring(_pos, _pos + 4), 16));
							_pos += 4;
						}
						default -> throw new IllegalArgumentException("bad escape \\" + e);
					}
				}
				else
				{
					sb.append(c);
				}
			}
			throw new IllegalArgumentException("unterminated string");
		}

		private Object readValue()
		{
			final char c = next();
			if (c == '"')
			{
				return readString();
			}
			if (c == '{' || c == '[')
			{
				throw new IllegalArgumentException("nested values are not accepted");
			}
			for (String word : new String[]
			{
				"true",
				"false",
				"null"
			})
			{
				if (_text.startsWith(word, _pos))
				{
					_pos += word.length();
					return "null".equals(word) ? null : Boolean.valueOf(word);
				}
			}
			final int start = _pos;
			while ((_pos < _text.length()) && ("+-.eE0123456789".indexOf(_text.charAt(_pos)) >= 0))
			{
				_pos++;
			}
			final String number = _text.substring(start, _pos);
			if (number.isEmpty())
			{
				throw new IllegalArgumentException("unexpected character at " + start);
			}
			try
			{
				if (number.matches("-?(0|[1-9][0-9]*)"))
				{
					return Long.valueOf(number);
				}
				return Double.valueOf(number);
			}
			catch (NumberFormatException e)
			{
				throw new IllegalArgumentException("bad number " + number);
			}
		}
	}
}
