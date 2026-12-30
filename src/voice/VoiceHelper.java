import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.TargetDataLine;

/**
 * Voice helper next to the Lineage 2 Interlude client.<br>
 * Push to talk: while the key is held in the game window the microphone is recorded into memory, the phrase is recognized by a local
 * whisper-server (child process) and sent to the bot server as a line of text - by Key to the general chat, by WhisperKey as a whisper
 * (ADR-0039; {@link VoiceDiag.Talk}: the key pressed first wins). The companions' lines are polled from the server and read
 * aloud by piper. Nothing of the player's voice is written to disk: the WAV is built in memory.<br>
 * Run: {@code java --enable-native-access=ALL-UNNAMED -cp voice\helper VoiceHelper <project root>} (start_voice.bat compiles and starts it).<br>
 * Test mode (no microphone, key, engines or sound): {@code VoiceHelper <root> --test-seconds N} sends the line read from stdin, prints the
 * name hint and the lines heard for N seconds. One helper at a time, rights, the journal of events: {@link VoiceDiag}.
 */
public final class VoiceHelper
{
	static final int POLL_KEY_MS = 20;
	static final int POLL_HEARD_MS = 100;
	static final int SERVER_RETRY_MS = 2000;
	static final int HINT_EVERY_MS = 60_000;
	static final int MAX_RECORD_MS = 30_000;
	static final int SAMPLE_RATE = 16_000;
	static final int SEND_ATTEMPTS = 3;

	static final String BUILTIN_HINT = "Claude, Клод, Гиран, Аден, Дион, Глудио, Орен, Годдард, Руна, Шутгарт, адена, бафф, пати, Валар Моргулис, Каин, Эйнхазад.";

	/** Settings in file order: key, default value, comment for the player. */
	static final String[][] DEFAULTS =
	{
		// @formatter:off
		{ "Server", "http://127.0.0.1:8787", "Адрес сервера ботов (страница карты): туда уходит распознанная речь, оттуда приходят реплики спутников." },
		{ "Key", "MouseMiddle", "Кнопка «сказать в общий чат» (слышат все рядом) - держать, пока говорите. Можно: MouseMiddle, MouseX1, MouseX2, RightCtrl, CapsLock, NumpadAdd, F1 ... F12." },
		{ "WhisperKey", "NumpadAdd", "Кнопка «шепнуть» (личка) - держать, пока говорите: фраза уйдёт боту, чьё имя названо, без имени - тому, кому шептали в прошлый раз. NumpadAdd - «+» цифровой клавиатуры; имена кнопок - как у Key, но не та же кнопка." },
		{ "GameProcess", "l2", "Имена программы игры без .exe через запятую: кнопка работает, только когда активно её окно. Пусто - в любом окне." },
		{ "WhisperPort", "8791", "Порт распознавания речи на этом компьютере (3306, 8080, 8081, 8787, 8790 заняты другими программами проекта)." },
		{ "WhisperThreads", "6", "Сколько потоков процессора отдать распознаванию." },
		{ "Language", "ru", "Язык речи (код whisper: ru, en, ...)." },
		{ "MinMs", "400", "Миллисекунды: фраза короче не распознаётся (случайное нажатие)." },
		{ "SettleMs", "100", "Миллисекунды: сколько ждать продолжения реплики одного говорящего, прежде чем читать её вслух." },
		{ "Speak", "true", "true - читать реплики спутников вслух, false - только печатать их здесь." },
		{ "Listen", "true", "true - распознавать речь по кнопке, false - кнопка не работает." },
		{ "Format", "2", "Номер вида этого файла - помощник ставит его сам, не менять." },
		// @formatter:on
	};

	private final Path _root;
	private final Config _cfg;
	private final VoiceNet.ServerLink _link;
	private final VoiceSpeech.Settle _queue = new VoiceSpeech.Settle();
	private final ExecutorService _recognizer = Executors.newSingleThreadExecutor(r -> daemon(r, "recognize"));
	private volatile String _hint = BUILTIN_HINT;
	private volatile boolean _recording;
	private volatile boolean _serverDown;
	private VoiceNet.Whisper _whisper;
	private VoiceSpeech _speech;
	private Win32 _win;

	VoiceHelper(Path root, Config cfg)
	{
		_root = root;
		_cfg = cfg;
		_link = new VoiceNet.ServerLink(cfg.server);
	}

	public static void main(String[] args) throws Exception
	{
		if (args.length < 1)
		{
			print("usage: VoiceHelper <project root> [--test-seconds N]");
			System.exit(2);
		}
		final Path root = Path.of(args[0]).toAbsolutePath().normalize();
		int testSeconds = -1;
		for (int i = 1; i < args.length; i++)
		{
			if (args[i].equals("--test-seconds") && ((i + 1) < args.length))
			{
				testSeconds = Integer.parseInt(args[++i]);
			}
		}
		final Path voice = root.resolve("voice");
		if (!VoiceDiag.claim(voice))
		{
			System.exit(VoiceDiag.EXIT_ALREADY_RUNNING);
		}
		VoiceDiag.openJournal(voice);
		VoiceDiag.log("старт" + ((testSeconds >= 0) ? (" (проверка, " + testSeconds + " с)") : "") + ": " + root);
		for (String line : VoiceDiag.rightsLines(VoiceDiag.isAdmin()))
		{
			note(line);
		}
		final String untied = VoiceEngine.tieToHelper();
		if (untied != null)
		{
			note("Windows не привязал движки голоса к помощнику (" + untied + ") - работаю дальше; если помощник прервётся, whisper-server может остаться");
		}
		final Config cfg = loadConfig(voice.resolve("voice.ini"));
		for (String warning : cfg.warnings)
		{
			note("настройки: " + warning);
		}
		note("Голосовой помощник: сервер " + cfg.server + ", " + VoiceDiag.keysLine(cfg.keyName, cfg.whisperKeyName, cfg.whisperKeyCode >= 0) + ", окно: " + (cfg.games.isEmpty() ? "любое" : String.join(", ", cfg.games)) + ", распознавание " + (cfg.listen ? "вкл" : "выкл") + ", озвучка " + (cfg.speak ? "вкл" : "выкл"));
		final VoiceHelper helper = new VoiceHelper(root, cfg);
		if (testSeconds >= 0)
		{
			helper.selfTest(testSeconds);
			System.exit(0);
		}
		helper.run();
	}

	/** A line on the screen only: the recognized words and the companions' lines go here. */
	static synchronized void print(String line)
	{
		System.out.println(line);
		System.out.flush();
	}

	/** An event: on the screen and in the journal voice\logs\helper.log. Never the recognized words or a companion's line. */
	static void note(String line)
	{
		print(line);
		VoiceDiag.log(line);
	}

	static Thread daemon(Runnable body, String name)
	{
		final Thread thread = new Thread(body, "voice-" + name);
		thread.setDaemon(true);
		return thread;
	}

	static void sleep(long ms)
	{
		try
		{
			Thread.sleep(ms);
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}

	// ---------------------------------------------------------------- settings

	static final class Config
	{
		String server;
		String keyName;
		int keyCode;
		String whisperKeyName;
		/** -1: whispers off (WhisperKey = Key). */
		int whisperKeyCode;
		final Set<String> games = new LinkedHashSet<>();
		int whisperPort;
		int whisperThreads;
		String language;
		int minMs;
		int settleMs;
		boolean speak;
		boolean listen;
		final List<String> warnings = new ArrayList<>();
	}

	static String defaultOf(String key)
	{
		for (String[] entry : DEFAULTS)
		{
			if (entry[0].equalsIgnoreCase(key))
			{
				return entry[1];
			}
		}
		throw new IllegalArgumentException("no setting " + key);
	}

	/** Key = value lines; # and ; start a comment. Keys are case-insensitive. */
	static Map<String, String> parseIni(String text)
	{
		final Map<String, String> values = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		final String body = text.startsWith("﻿") ? text.substring(1) : text;
		for (String row : body.split("\r?\n"))
		{
			final String line = row.trim();
			if (line.isEmpty() || line.startsWith("#") || line.startsWith(";"))
			{
				continue;
			}
			final int eq = line.indexOf('=');
			if (eq <= 0)
			{
				continue;
			}
			values.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
		}
		return values;
	}

	/** The ini text with every missing setting appended (with its comment); the text itself is kept as it is. */
	static String ensureIni(String text)
	{
		final Map<String, String> have = parseIni(text);
		final StringBuilder sb = new StringBuilder(have.containsKey("Format") ? text : faster(text));
		if (text.isBlank())
		{
			sb.setLength(0);
			sb.append("# Голосовой помощник Lineage 2 Interlude (start_voice.bat). Недостающие строки помощник дописывает сам.\r\n");
		}
		for (String[] entry : DEFAULTS)
		{
			if (have.containsKey(entry[0]))
			{
				continue;
			}
			if ((sb.length() > 0) && (sb.charAt(sb.length() - 1) != '\n'))
			{
				sb.append("\r\n");
			}
			sb.append("\r\n# ").append(entry[2]).append("\r\n").append(entry[0]).append(" = ").append(entry[1]).append("\r\n");
		}
		return sb.toString();
	}

	/** ADR-0096: a file of the first kind - the old default pause and threads become the new ones, once; a value the player chose stays. */
	private static String faster(String text)
	{
		return text.replaceAll("(?im)^([ \\t]*SettleMs[ \\t]*=[ \\t]*)1500(?=[ \\t]*\\r?$)", "$1" + defaultOf("SettleMs")).replaceAll("(?im)^([ \\t]*WhisperThreads[ \\t]*=[ \\t]*)4(?=[ \\t]*\\r?$)", "$1" + defaultOf("WhisperThreads"));
	}

	static Config config(Map<String, String> values)
	{
		final Config cfg = new Config();
		cfg.server = text(values, "Server", cfg).replaceAll("/+$", "");
		cfg.keyName = key(values, "Key", cfg);
		cfg.keyCode = VoiceDiag.keyCode(cfg.keyName);
		cfg.whisperKeyName = key(values, "WhisperKey", cfg);
		cfg.whisperKeyCode = VoiceDiag.keyCode(cfg.whisperKeyName);
		if (cfg.whisperKeyCode == cfg.keyCode)
		{
			cfg.warnings.add(VoiceDiag.sameKeys(cfg.keyName));
			cfg.whisperKeyCode = -1;
		}
		cfg.games.addAll(games(values.containsKey("GameProcess") ? values.get("GameProcess") : defaultOf("GameProcess")));
		cfg.whisperPort = number(values, "WhisperPort", 1, 65535, cfg);
		cfg.whisperThreads = number(values, "WhisperThreads", 1, 256, cfg);
		cfg.language = text(values, "Language", cfg);
		cfg.minMs = number(values, "MinMs", 0, MAX_RECORD_MS, cfg);
		cfg.settleMs = number(values, "SettleMs", 0, 600_000, cfg);
		cfg.speak = flag(values, "Speak", cfg);
		cfg.listen = flag(values, "Listen", cfg);
		return cfg;
	}

	private static String text(Map<String, String> values, String key, Config cfg)
	{
		final String value = values.get(key);
		if (value == null)
		{
			return defaultOf(key);
		}
		if (value.isBlank())
		{
			cfg.warnings.add(key + " пусто, беру " + defaultOf(key));
			return defaultOf(key);
		}
		return value.trim();
	}

	/** A key setting: its name, or the default with a warning for a name {@link VoiceDiag#keyCode} does not know. */
	private static String key(Map<String, String> values, String setting, Config cfg)
	{
		final String name = text(values, setting, cfg);
		if (VoiceDiag.keyCode(name) >= 0)
		{
			return name;
		}
		cfg.warnings.add(setting + " = " + name + ": такой кнопки нет, беру " + defaultOf(setting));
		return defaultOf(setting);
	}

	private static int number(Map<String, String> values, String key, int min, int max, Config cfg)
	{
		final String value = values.get(key);
		if (value == null)
		{
			return Integer.parseInt(defaultOf(key));
		}
		try
		{
			final int n = Integer.parseInt(value.trim());
			if ((n >= min) && (n <= max))
			{
				return n;
			}
		}
		catch (NumberFormatException e)
		{
			// reported below
		}
		cfg.warnings.add(key + " = " + value + ": нужно целое от " + min + " до " + max + ", беру " + defaultOf(key));
		return Integer.parseInt(defaultOf(key));
	}

	private static boolean flag(Map<String, String> values, String key, Config cfg)
	{
		final String value = values.get(key);
		final String word = (value == null) ? defaultOf(key) : value.trim().toLowerCase(Locale.ROOT);
		switch (word)
		{
			case "true", "yes", "on", "1":
				return true;
			case "false", "no", "off", "0":
				return false;
			default:
				cfg.warnings.add(key + " = " + value + ": нужно true или false, беру " + defaultOf(key));
				return Boolean.parseBoolean(defaultOf(key));
		}
	}

	/** Program names without .exe, lower case; an empty list means any window. */
	static List<String> games(String list)
	{
		final List<String> names = new ArrayList<>();
		for (String part : list.split(","))
		{
			final String name = exeName(part.trim());
			if (!name.isEmpty())
			{
				names.add(name);
			}
		}
		return names;
	}

	/** File name of a program path without .exe, lower case. */
	static String exeName(String path)
	{
		String name = path.replace('/', '\\');
		name = name.substring(name.lastIndexOf('\\') + 1).toLowerCase(Locale.ROOT);
		return name.endsWith(".exe") ? name.substring(0, name.length() - 4) : name;
	}

	/** Reads voice.ini (creates it, appends missing settings) and makes the settings. A failed write keeps the values read. */
	static Config loadConfig(Path ini)
	{
		String text = "";
		final List<String> problems = new ArrayList<>();
		try
		{
			if (Files.exists(ini))
			{
				text = Files.readString(ini, StandardCharsets.UTF_8);
			}
		}
		catch (IOException e)
		{
			problems.add("не читается " + ini + ": " + e.getMessage());
		}
		final String full = ensureIni(text);
		if (!full.equals(text) && problems.isEmpty())
		{
			try
			{
				Files.createDirectories(ini.getParent());
				Files.writeString(ini, full, StandardCharsets.UTF_8);
			}
			catch (IOException e)
			{
				problems.add("не записывается " + ini + ": " + e.getMessage());
			}
		}
		final Config cfg = config(parseIni(full));
		cfg.warnings.addAll(0, problems);
		return cfg;
	}

	// ---------------------------------------------------------------- Win32 (key and active window)

	/** GetAsyncKeyState / GetForegroundWindow / GetWindowThreadProcessId of user32 through java.lang.foreign; no hooks. */
	static final class Win32
	{
		private final MethodHandle _keyState;
		private final MethodHandle _foreground;
		private final MethodHandle _windowPid;

		Win32()
		{
			final Linker linker = Linker.nativeLinker();
			final SymbolLookup user32 = SymbolLookup.libraryLookup("user32.dll", Arena.global());
			_keyState = linker.downcallHandle(user32.find("GetAsyncKeyState").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_SHORT, ValueLayout.JAVA_INT));
			_foreground = linker.downcallHandle(user32.find("GetForegroundWindow").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
			_windowPid = linker.downcallHandle(user32.find("GetWindowThreadProcessId").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
		}

		boolean down(int virtualKey)
		{
			try
			{
				final short state = (short) _keyState.invokeExact(virtualKey);
				return (state & 0x8000) != 0;
			}
			catch (Throwable e)
			{
				return false;
			}
		}

		/** Process id of the active window, 0 when there is none. */
		long foregroundPid()
		{
			try (Arena arena = Arena.ofConfined())
			{
				final MemorySegment window = (MemorySegment) _foreground.invokeExact();
				if (window.address() == 0)
				{
					return 0;
				}
				final MemorySegment pid = arena.allocate(ValueLayout.JAVA_INT);
				final int thread = (int) _windowPid.invokeExact(window, pid);
				return (thread == 0) ? 0 : Integer.toUnsignedLong(pid.get(ValueLayout.JAVA_INT, 0));
			}
			catch (Throwable e)
			{
				return 0;
			}
		}
	}

	// ---------------------------------------------------------------- microphone

	/** One phrase: 16 kHz mono 16-bit from the default microphone into memory, at most MAX_RECORD_MS. */
	static final class Recorder
	{
		private final ByteArrayOutputStream _pcm = new ByteArrayOutputStream();
		private volatile boolean _on;
		private TargetDataLine _line;
		private Thread _thread;

		/** Starts recording; the reason in Russian when the microphone is not available, otherwise null. */
		String start()
		{
			final AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
			try
			{
				_line = AudioSystem.getTargetDataLine(format);
				_line.open(format);
				_line.start();
			}
			catch (LineUnavailableException | IllegalArgumentException | SecurityException e)
			{
				if (_line != null)
				{
					_line.close();
				}
				return "микрофон недоступен (" + e.getMessage() + ") - проверьте, что он подключён и разрешён в настройках Windows";
			}
			_on = true;
			_thread = daemon(this::read, "mic");
			_thread.start();
			return null;
		}

		private void read()
		{
			final byte[] buffer = new byte[3200];
			final int limit = (MAX_RECORD_MS * SAMPLE_RATE * 2) / 1000;
			while (_on && (_pcm.size() < limit))
			{
				final int n = _line.read(buffer, 0, buffer.length);
				if (n > 0)
				{
					_pcm.write(buffer, 0, n);
				}
			}
		}

		/** Stops and returns the PCM recorded (whole frames). */
		byte[] stop()
		{
			_on = false;
			_line.stop();
			try
			{
				_thread.join(2000);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
			_line.close();
			final byte[] pcm = _pcm.toByteArray();
			return ((pcm.length % 2) == 0) ? pcm : java.util.Arrays.copyOf(pcm, pcm.length - 1);
		}
	}

	// ---------------------------------------------------------------- the work

	private void run() throws InterruptedException
	{
		final Path voice = _root.resolve("voice");
		daemon(this::hintLoop, "hint").start();
		if (_cfg.speak)
		{
			final Path piper = voice.resolve("piper").resolve("piper.exe");
			if (Files.exists(piper))
			{
				_speech = new VoiceSpeech(piper, voice.resolve("piper").resolve("espeak-ng-data"), voice.resolve("voices"), VoiceHelper::note);
				Runtime.getRuntime().addShutdownHook(new Thread(_speech::stop, "voice-silent"));
				daemon(() -> _speech.warm("claude", "Claude"), "warm").start();
			}
			else
			{
				note("нет " + piper + " - реплики только печатаю (setup\\25_voice.bat)");
			}
		}
		else
		{
			note("озвучка выключена (Speak = false) - реплики только печатаю");
		}
		daemon(this::heardLoop, "heard").start();
		daemon(this::speakLoop, "speak").start();
		if (_cfg.listen)
		{
			startListening(voice);
		}
		else
		{
			note("распознавание выключено (Listen = false)");
		}
		new CountDownLatch(1).await();
	}

	private void startListening(Path voice)
	{
		final Path exe = voice.resolve("whisper").resolve("Release").resolve("whisper-server.exe");
		final Path model = voice.resolve("whisper").resolve("ggml-small.bin");
		if (!Files.exists(exe) || !Files.exists(model))
		{
			note("нет распознавания речи (" + (Files.exists(exe) ? model : exe) + ") - запустите setup\\25_voice.bat");
			return;
		}
		try
		{
			_win = new Win32();
		}
		catch (Throwable e)
		{
			note("кнопка недоступна (user32: " + e + ") - работаю только на озвучку");
			return;
		}
		_whisper = new VoiceNet.Whisper(exe, model, _cfg.language, _cfg.whisperThreads, _cfg.whisperPort, VoiceHelper::note);
		Runtime.getRuntime().addShutdownHook(new Thread(_whisper::stop, "voice-stop"));
		note("запускаю распознавание речи (порт " + _cfg.whisperPort + ")...");
		_whisper.start();
		daemon(this::keyLoop, "key").start();
	}

	private void keyLoop()
	{
		final VoiceDiag.Throttle outside = new VoiceDiag.Throttle(VoiceDiag.KEY_HINT_EVERY_MS);
		final VoiceDiag.Talk talk = new VoiceDiag.Talk(2);
		final boolean[] down = new boolean[2];
		String mode = VoiceNet.MODE_GENERAL;
		long pressedAt = -1;
		Recorder recorder = null;
		while (true)
		{
			sleep(POLL_KEY_MS);
			down[0] = _win.down(_cfg.keyCode);
			down[1] = (_cfg.whisperKeyCode >= 0) && _win.down(_cfg.whisperKeyCode);
			final int change = talk.poll(down);
			if (change > 0)
			{
				final String program = _cfg.games.isEmpty() ? "" : VoiceDiag.program(_win.foregroundPid());
				if (VoiceDiag.isGame(_cfg.games, program))
				{
					pressedAt = System.currentTimeMillis();
					mode = VoiceDiag.modeOf(change - 1);
					VoiceDiag.log("кнопка нажата: " + mode);
					recorder = startRecording();
				}
				else if (outside.due(System.currentTimeMillis()))
				{
					note(VoiceDiag.notGameLine(program));
				}
			}
			else if ((change < 0) && (pressedAt >= 0))
			{
				final long held = System.currentTimeMillis() - pressedAt;
				pressedAt = -1;
				if (recorder == null)
				{
					VoiceDiag.log("кнопка отпущена, " + held + " мс (не записывалось)");
				}
				else
				{
					final byte[] pcm = recorder.stop();
					recorder = null;
					_recording = false;
					final long ms = (pcm.length * 1000L) / (SAMPLE_RATE * 2);
					VoiceDiag.log("кнопка отпущена, " + held + " мс, записано " + ms + " мс");
					if (ms < _cfg.minMs)
					{
						note("(слишком коротко - не распознаю)");
					}
					else
					{
						final String phraseMode = mode;
						_recognizer.execute(() -> recognize(pcm, phraseMode));
					}
				}
			}
		}
	}

	/** Starts a phrase in the game window; null when recognition is not ready or the microphone fails (said on the screen). */
	private Recorder startRecording()
	{
		if (!_whisper.ready())
		{
			note("распознавание ещё запускается - скажите чуть позже");
			return null;
		}
		final Recorder recorder = new Recorder();
		final String problem = recorder.start();
		if (problem != null)
		{
			note(problem);
			return null;
		}
		_recording = true;
		print("слушаю…");
		return recorder;
	}

	private void recognize(byte[] pcm, String mode)
	{
		final byte[] wav = VoiceSpeech.wav(pcm, SAMPLE_RATE);
		final long released = System.currentTimeMillis();
		final String hint = _hint;
		String text = null;
		for (int attempt = 1; text == null; attempt++)
		{
			try
			{
				text = _whisper.transcribe(wav, _cfg.language, hint);
				if (VoiceNet.echo(text, hint))
				{
					VoiceDiag.log("распознана сама подсказка - повторяю без неё");
					text = _whisper.transcribe(wav, _cfg.language, null);
				}
			}
			catch (IOException e)
			{
				if (attempt >= 2)
				{
					note("распознавание не ответило: " + e.getMessage());
					return;
				}
				sleep(1000);
			}
		}
		text = VoiceNet.clean(text);
		if (VoiceNet.junk(text))
		{
			VoiceDiag.log("распознано, символов: " + text.length() + " - шум, не отправляю");
			print("не расслышала");
			return;
		}
		VoiceDiag.log("распознано за " + (System.currentTimeMillis() - released) + " мс, символов: " + text.length());
		print("Вы: " + text);
		send(text, mode);
	}

	/** Sends one phrase in the mode (VoiceNet.MODE_*); a few attempts while the server does not answer. A refusal's "tell" is printed as it is. */
	void send(String text, String mode)
	{
		for (int attempt = 1; attempt <= SEND_ATTEMPTS; attempt++)
		{
			try
			{
				final VoiceNet.Said said = _link.say(text, mode);
				serverUp();
				VoiceDiag.log("отправлено (" + mode + "): сервер " + (said.ok() ? "принял, кому: " : "не принял: ") + said.why());
				if (!said.ok())
				{
					print(said.tell().isEmpty() ? ("сервер не принял: " + said.why()) : said.tell());
				}
				return;
			}
			catch (IOException e)
			{
				if (attempt < SEND_ATTEMPTS)
				{
					sleep(1000);
				}
			}
		}
		serverDown();
		note("фраза не отправлена");
	}

	private void serverUp()
	{
		if (_serverDown)
		{
			_serverDown = false;
			note("сервер снова на связи");
		}
	}

	private void serverDown()
	{
		if (!_serverDown)
		{
			_serverDown = true;
			note("сервер не отвечает (" + _cfg.server + ") - пробую снова");
		}
	}

	private void hintLoop()
	{
		while (true)
		{
			final String hint = _link.hint();
			_hint = (hint != null) ? hint : BUILTIN_HINT;
			sleep(HINT_EVERY_MS);
		}
	}

	private void heardLoop()
	{
		final VoiceSpeech.Cursor cursor = new VoiceSpeech.Cursor();
		while (true)
		{
			try
			{
				final VoiceNet.Heard heard = _link.heard(cursor.after());
				serverUp();
				_queue.add(cursor.accept(heard.last(), heard.lines()), System.currentTimeMillis());
				sleep(POLL_HEARD_MS);
			}
			catch (IOException e)
			{
				serverDown();
				sleep(SERVER_RETRY_MS);
			}
		}
	}

	private void speakLoop()
	{
		while (true)
		{
			sleep(50);
			final VoiceNet.Line line = _queue.take(System.currentTimeMillis(), _cfg.settleMs);
			if (line == null)
			{
				continue;
			}
			while (_recording)
			{
				sleep(50);
			}
			print(line.speaker() + ": " + line.text());
			if (_speech != null)
			{
				_speech.speak(line);
			}
		}
	}

	/** Test mode: no microphone, key, engines or sound. One phrase from stdin is sent; the hint and the heard lines are printed. */
	private void selfTest(int seconds) throws IOException
	{
		final String hint = _link.hint();
		print("подсказка: " + ((hint != null) ? hint : BUILTIN_HINT));
		final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
		final String phrase = in.readLine();
		if ((phrase != null) && !phrase.isBlank())
		{
			VoiceDiag.log("распознано, символов: " + phrase.trim().length() + " (проверка: строка из stdin)");
			print("Вы: " + phrase.trim());
			send(phrase.trim(), VoiceNet.MODE_GENERAL);
		}
		daemon(this::heardLoop, "heard").start();
		daemon(this::speakLoop, "speak").start();
		sleep(seconds * 1000L);
	}
}
