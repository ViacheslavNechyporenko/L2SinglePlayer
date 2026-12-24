import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Network side of the voice helper: a small JSON reader, the bot server's voice API (hint / say / heard) and the whisper-server child
 * process with its /inference request. The recognition filter lives here too.
 */
final class VoiceNet
{
	static final int WHISPER_READY_MS = 180_000;
	static final int WHISPER_RESTART_MS = 5000;
	static final int INFERENCE_TIMEOUT_S = 120;
	static final int SERVER_TIMEOUT_S = 10;
	/** Separates a stopped whisper-server's last output lines in its log line; the journal keeps only the part before it. */
	static final String OUTPUT_MARK = "; последние строки: ";
	/** The mode of a phrase: the general chat around the player (the key Key, the mouse wheel by default). */
	static final String MODE_GENERAL = "general";
	/** The mode of a phrase: a whisper to the bot named, else to the one whispered last (the key WhisperKey, numpad "+" by default). */
	static final String MODE_WHISPER = "whisper";

	/** Typical texts whisper makes of silence or noise (lower case, matched as a part of the text). */
	static final String[] JUNK =
	{
		"продолжение следует",
		"субтитры",
		"редактор субтитров",
		"спасибо за просмотр",
		"подписывайтесь",
		"корректор",
	};

	static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).proxy(HttpClient.Builder.NO_PROXY).build();

	private VoiceNet()
	{
	}

	// ---------------------------------------------------------------- recognition text

	/** One line: whitespace runs become one space, ends trimmed. */
	static String clean(String text)
	{
		return (text == null) ? "" : text.replaceAll("\\s+", " ").trim();
	}

	/** True for a text not worth sending: empty, shorter than 2 characters, no letter or digit, [..] / (..) or a typical silence text. */
	/**
	 * ADR-0096: noise or an unclear phrase gives back the hint itself («Диана, Руна, Шутгарт, Хейн») - four words or more that stand in the
	 * hint one after another. It is not speech.
	 */
	static boolean echo(String text, String hint)
	{
		final String said = words(text);
		return (said.split(" ").length >= 4) && (" " + words(hint) + " ").contains(" " + said + " ");
	}

	private static String words(String text)
	{
		return (text == null) ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim();
	}

	static boolean junk(String text)
	{
		final String line = clean(text);
		if ((line.length() < 2) || line.startsWith("[") || line.startsWith("("))
		{
			return true;
		}
		if (line.codePoints().noneMatch(Character::isLetterOrDigit))
		{
			return true;
		}
		final String lower = line.toLowerCase(Locale.ROOT);
		for (String phrase : JUNK)
		{
			if (lower.contains(phrase))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- JSON

	/** Parses JSON into Map (keys case-sensitive, order kept) / List / String / Long / Double / Boolean / null. */
	static Object parseJson(String text)
	{
		final JsonReader reader = new JsonReader(text);
		final Object value = reader.value();
		reader.space();
		if (reader._at != text.length())
		{
			throw new IllegalArgumentException("extra text at " + reader._at);
		}
		return value;
	}

	private static final class JsonReader
	{
		private final String _text;
		int _at;

		JsonReader(String text)
		{
			_text = text;
		}

		void space()
		{
			while ((_at < _text.length()) && Character.isWhitespace(_text.charAt(_at)))
			{
				_at++;
			}
		}

		private char next()
		{
			if (_at >= _text.length())
			{
				throw new IllegalArgumentException("unexpected end");
			}
			return _text.charAt(_at++);
		}

		private void expect(String word)
		{
			if (!_text.startsWith(word, _at))
			{
				throw new IllegalArgumentException("expected " + word + " at " + _at);
			}
			_at += word.length();
		}

		Object value()
		{
			space();
			if (_at >= _text.length())
			{
				throw new IllegalArgumentException("unexpected end");
			}
			final char c = _text.charAt(_at);
			switch (c)
			{
				case '{':
					return object();
				case '[':
					return array();
				case '"':
					return string();
				case 't':
					expect("true");
					return Boolean.TRUE;
				case 'f':
					expect("false");
					return Boolean.FALSE;
				case 'n':
					expect("null");
					return null;
				default:
					return number();
			}
		}

		private Map<String, Object> object()
		{
			final Map<String, Object> map = new LinkedHashMap<>();
			_at++;
			space();
			if ((_at < _text.length()) && (_text.charAt(_at) == '}'))
			{
				_at++;
				return map;
			}
			while (true)
			{
				space();
				if ((_at >= _text.length()) || (_text.charAt(_at) != '"'))
				{
					throw new IllegalArgumentException("expected a key at " + _at);
				}
				final String key = string();
				space();
				if (next() != ':')
				{
					throw new IllegalArgumentException("expected : at " + _at);
				}
				map.put(key, value());
				space();
				final char c = next();
				if (c == '}')
				{
					return map;
				}
				if (c != ',')
				{
					throw new IllegalArgumentException("expected , or } at " + _at);
				}
			}
		}

		private List<Object> array()
		{
			final List<Object> list = new ArrayList<>();
			_at++;
			space();
			if ((_at < _text.length()) && (_text.charAt(_at) == ']'))
			{
				_at++;
				return list;
			}
			while (true)
			{
				list.add(value());
				space();
				final char c = next();
				if (c == ']')
				{
					return list;
				}
				if (c != ',')
				{
					throw new IllegalArgumentException("expected , or ] at " + _at);
				}
			}
		}

		private String string()
		{
			_at++;
			final StringBuilder sb = new StringBuilder();
			while (true)
			{
				final char c = next();
				if (c == '"')
				{
					return sb.toString();
				}
				if (c != '\\')
				{
					sb.append(c);
					continue;
				}
				final char e = next();
				switch (e)
				{
					case 'n' -> sb.append('\n');
					case 't' -> sb.append('\t');
					case 'r' -> sb.append('\r');
					case 'b' -> sb.append('\b');
					case 'f' -> sb.append('\f');
					case 'u' ->
					{
						if ((_at + 4) > _text.length())
						{
							throw new IllegalArgumentException("bad \\u at " + _at);
						}
						sb.append((char) Integer.parseInt(_text.substring(_at, _at + 4), 16));
						_at += 4;
					}
					default -> sb.append(e);
				}
			}
		}

		private Object number()
		{
			final int start = _at;
			while ((_at < _text.length()) && ("+-0123456789.eE".indexOf(_text.charAt(_at)) >= 0))
			{
				_at++;
			}
			final String digits = _text.substring(start, _at);
			if (digits.isEmpty())
			{
				throw new IllegalArgumentException("unexpected " + _text.charAt(start) + " at " + start);
			}
			if (digits.matches("-?\\d+"))
			{
				try
				{
					return Long.parseLong(digits);
				}
				catch (NumberFormatException e)
				{
					// too long for a long: a double below
				}
			}
			return Double.parseDouble(digits);
		}
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> asMap(Object value) throws IOException
	{
		if (!(value instanceof Map))
		{
			throw new IOException("answer is not a JSON object");
		}
		return (Map<String, Object>) value;
	}

	static String asText(Object value)
	{
		return (value == null) ? "" : String.valueOf(value);
	}

	// ---------------------------------------------------------------- bot server

	/** A line said by a companion. */
	record Line(long id, String speaker, String voice, String text)
	{
	}

	/** Answer of /api/voice/say; {@code tell} - a line for the player printed as it is ("" - none). */
	record Said(boolean ok, String why, String tell)
	{
	}

	/** Answer of /api/voice/heard. */
	record Heard(long last, List<Line> lines)
	{
	}

	/** The voice API of the bot server (the map page server). */
	static final class ServerLink
	{
		private final String _base;

		ServerLink(String base)
		{
			_base = base.replaceAll("/+$", "");
		}

		private HttpResponse<String> call(HttpRequest.Builder request) throws IOException
		{
			try
			{
				return HTTP.send(request.header("X-AiMap", "1").timeout(Duration.ofSeconds(SERVER_TIMEOUT_S)).build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				throw new IOException("interrupted");
			}
			catch (IllegalArgumentException e)
			{
				throw new IOException("bad address " + _base + ": " + e.getMessage());
			}
		}

		private Map<String, Object> json(HttpResponse<String> response) throws IOException
		{
			if (response.statusCode() != 200)
			{
				throw new IOException("HTTP " + response.statusCode());
			}
			try
			{
				return asMap(parseJson(response.body()));
			}
			catch (IllegalArgumentException e)
			{
				throw new IOException("bad JSON: " + e.getMessage());
			}
		}

		/** The name hint, or null when the server does not answer or gives no "hint". */
		String hint()
		{
			try
			{
				final Map<String, Object> answer = json(call(HttpRequest.newBuilder(URI.create(_base + "/api/voice/hint")).GET()));
				final Object hint = answer.get("hint");
				return (hint instanceof String) ? (String) hint : null;
			}
			catch (IOException | IllegalArgumentException e)
			{
				return null;
			}
		}

		/**
		 * Sends a recognized phrase; IOException when the server does not answer.
		 * @param mode {@link #MODE_GENERAL} (the general chat) or {@link #MODE_WHISPER} (a whisper), sent as {@code ?mode=}
		 */
		Said say(String text, String mode) throws IOException
		{
			final HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(_base + "/api/voice/say?mode=" + URLEncoder.encode(mode, StandardCharsets.UTF_8))).header("Content-Type", "text/plain; charset=utf-8").POST(HttpRequest.BodyPublishers.ofString(text, StandardCharsets.UTF_8));
			final HttpResponse<String> response = call(request);
			if (response.statusCode() != 200)
			{
				return new Said(false, "HTTP " + response.statusCode(), "");
			}
			final Map<String, Object> answer = json(response);
			return new Said(Boolean.TRUE.equals(answer.get("ok")), asText(answer.get("why")), asText(answer.get("tell")));
		}

		/** Lines after the id; IOException when the server does not answer or answers nonsense. */
		Heard heard(long after) throws IOException
		{
			final Map<String, Object> answer = json(call(HttpRequest.newBuilder(URI.create(_base + "/api/voice/heard?after=" + after)).GET()));
			if (!(answer.get("last") instanceof Number))
			{
				throw new IOException("no \"last\" in the answer");
			}
			final List<Line> lines = new ArrayList<>();
			if (answer.get("lines") instanceof List<?> list)
			{
				for (Object item : list)
				{
					final Map<String, Object> row = asMap(item);
					if (!(row.get("id") instanceof Number))
					{
						continue;
					}
					lines.add(new Line(((Number) row.get("id")).longValue(), asText(row.get("speaker")), asText(row.get("voice")), asText(row.get("text"))));
				}
			}
			return new Heard(((Number) answer.get("last")).longValue(), lines);
		}
	}

	// ---------------------------------------------------------------- whisper-server

	/** whisper-server as a child process: started, kept alive (restart after a pause), stopped with the helper. */
	static final class Whisper
	{
		private final Path _exe;
		private final Path _model;
		private final String _language;
		private final int _threads;
		private final int _port;
		private final Consumer<String> _log;
		private final Deque<String> _tail = new ArrayDeque<>();
		private volatile Process _process;
		private volatile boolean _ready;
		private volatile boolean _stopping;
		private boolean _external;

		Whisper(Path exe, Path model, String language, int threads, int port, Consumer<String> log)
		{
			_exe = exe;
			_model = model;
			_language = language;
			_threads = threads;
			_port = port;
			_log = log;
		}

		boolean ready()
		{
			return _ready;
		}

		Process process()
		{
			return _process;
		}

		void start()
		{
			VoiceHelper.daemon(this::supervise, "whisper").start();
		}

		private void supervise()
		{
			boolean warnedBusy = false;
			while (!_stopping)
			{
				if (portBusy())
				{
					if (VoiceEngine.clearLeftovers(_exe) > 0)
					{
						_log.accept("остановлен whisper-server, оставшийся от прошлого запуска помощника");
						VoiceHelper.sleep(500);
						continue;
					}
					// Something listens on the port already (a whisper-server left by an earlier run, for example).
					_ready = answers();
					if (_ready && !_external)
					{
						_external = true;
						_log.accept("порт " + _port + " уже занят - распознаю через whisper-server, который на нём слушает");
					}
					else if (!_ready && !warnedBusy)
					{
						warnedBusy = true;
						_log.accept("порт " + _port + " занят другой программой - смените WhisperPort в voice\\voice.ini");
					}
					VoiceHelper.sleep(WHISPER_RESTART_MS);
					continue;
				}
				_external = false;
				final Process process;
				try
				{
					process = launch();
				}
				catch (IOException e)
				{
					_log.accept("whisper-server не запускается: " + e.getMessage());
					VoiceHelper.sleep(WHISPER_RESTART_MS * 2);
					continue;
				}
				final long deadline = System.currentTimeMillis() + WHISPER_READY_MS;
				while (process.isAlive() && !_ready && !_stopping && (System.currentTimeMillis() < deadline))
				{
					if (answers())
					{
						_ready = true;
						_log.accept("распознавание готово - держите кнопку и говорите");
					}
					else
					{
						VoiceHelper.sleep(500);
					}
				}
				if (!_ready && process.isAlive() && !_stopping)
				{
					_log.accept("whisper-server не ответил за " + (WHISPER_READY_MS / 1000) + " с - перезапускаю");
					kill(process);
				}
				try
				{
					process.waitFor();
				}
				catch (InterruptedException e)
				{
					Thread.currentThread().interrupt();
					return;
				}
				_ready = false;
				if (_stopping)
				{
					return;
				}
				synchronized (_tail)
				{
					_log.accept("whisper-server остановился (код " + process.exitValue() + ")" + OUTPUT_MARK + String.join(" | ", _tail));
				}
				VoiceHelper.sleep(WHISPER_RESTART_MS);
			}
		}

		private Process launch() throws IOException
		{
			final ProcessBuilder builder = new ProcessBuilder(_exe.toString(), "-m", _model.toString(), "-l", _language, "-t", String.valueOf(_threads), "--host", "127.0.0.1", "--port", String.valueOf(_port));
			builder.directory(_exe.getParent().toFile());
			builder.redirectErrorStream(true);
			final Process process = builder.start();
			_process = process;
			VoiceEngine.raise(process); // ADR-0096: beside the game and the server a phrase took 8 s at the normal priority, 1.7 s so.
			// Its output stays in memory (the last lines, for the reason of a stop); nothing goes to disk.
			VoiceHelper.daemon(() ->
			{
				try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8)))
				{
					String line;
					while ((line = reader.readLine()) != null)
					{
						synchronized (_tail)
						{
							_tail.addLast(line);
							while (_tail.size() > 6)
							{
								_tail.removeFirst();
							}
						}
					}
				}
				catch (IOException e)
				{
					// the process is gone
				}
			}, "whisper-out").start();
			return process;
		}

		boolean portBusy()
		{
			try (ServerSocket socket = new ServerSocket())
			{
				socket.bind(new InetSocketAddress("127.0.0.1", _port));
				return false;
			}
			catch (IOException e)
			{
				return true;
			}
		}

		/** Any HTTP answer below 500 on / means the server is up and its model is loaded. */
		boolean answers()
		{
			try
			{
				final HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + _port + "/")).timeout(Duration.ofSeconds(2)).GET().build();
				return HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() < 500;
			}
			catch (IOException e)
			{
				return false;
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				return false;
			}
		}

		/** The text of one phrase (WAV in memory); IOException when the server fails. */
		/**
		 * ADR-0096: how much of whisper's 30-second window is read (50 units a second). The whole window was read for a phrase of any
		 * length: 2.7 s of work for two words; with the length of the phrase - 1.0 s and no more mistakes (measured on 8 short phrases;
		 * at 384 one of them was lost).
		 */
		static int audioCtx(int wavBytes)
		{
			final double seconds = Math.max(0, wavBytes - 44) / (2.0 * VoiceHelper.SAMPLE_RATE);
			return Math.min(1500, Math.max(512, (int) Math.ceil(seconds * 50) + 128));
		}

		String transcribe(byte[] wav, String language, String prompt) throws IOException
		{
			final String boundary = "----l2voice" + Long.toHexString(System.nanoTime());
			final ByteArrayOutputStream body = new ByteArrayOutputStream(wav.length + 2048);
			field(body, boundary, "response_format", "json");
			field(body, boundary, "language", language);
			field(body, boundary, "temperature", "0");
			field(body, boundary, "temperature_inc", "0.4"); // ADR-0096: an unclear phrase is tried 3 times at most, not 6.
			field(body, boundary, "audio_ctx", String.valueOf(audioCtx(wav.length)));
			if ((prompt != null) && !prompt.isEmpty())
			{
				field(body, boundary, "prompt", prompt);
			}
			body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
			body.writeBytes(wav);
			body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
			final HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + _port + "/inference")).timeout(Duration.ofSeconds(INFERENCE_TIMEOUT_S)).header("Content-Type", "multipart/form-data; boundary=" + boundary).POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
			final HttpResponse<String> response;
			try
			{
				response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				throw new IOException("interrupted");
			}
			final String answer = response.body();
			if (response.statusCode() != 200)
			{
				throw new IOException("HTTP " + response.statusCode() + ": " + answer.substring(0, Math.min(200, answer.length())));
			}
			final Map<String, Object> map;
			try
			{
				map = asMap(parseJson(answer));
			}
			catch (IllegalArgumentException e)
			{
				throw new IOException("bad JSON: " + e.getMessage());
			}
			if (map.get("text") instanceof String text)
			{
				return text;
			}
			throw new IOException("no text in the answer: " + asText(map.get("error")));
		}

		private static void field(ByteArrayOutputStream body, String boundary, String name, String value)
		{
			body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
		}

		private static void kill(Process process)
		{
			process.descendants().forEach(ProcessHandle::destroy);
			process.destroy();
			try
			{
				if (!process.waitFor(3, java.util.concurrent.TimeUnit.SECONDS))
				{
					process.destroyForcibly();
				}
			}
			catch (InterruptedException e)
			{
				process.destroyForcibly();
				Thread.currentThread().interrupt();
			}
		}

		/** Stops the child process (shutdown hook). */
		void stop()
		{
			_stopping = true;
			_ready = false;
			final Process process = _process;
			if ((process != null) && process.isAlive())
			{
				kill(process);
			}
		}
	}
}
