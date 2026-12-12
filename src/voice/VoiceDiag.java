import java.io.BufferedWriter;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Diagnostics of the voice helper: administrator rights (the game client runs elevated, and a helper without rights neither sees the
 * key in its window nor the program of that window), one helper at a time (a lock on voice\tmp\helper.lock), the journal
 * voice\logs\helper.log and the throttled "key pressed outside the game" line.<br>
 * The journal holds events only: never the recognized words, never the companions' lines.
 */
final class VoiceDiag
{
	/** Journal size in bytes after which it starts anew; the previous one is kept as helper.1.log. */
	static final long JOURNAL_LIMIT_BYTES = 1L << 20;
	/** Milliseconds between two "key pressed, but the active window is ..." lines. */
	static final long KEY_HINT_EVERY_MS = 30_000;
	/** Exit code of a second helper started next to a running one. */
	static final int EXIT_ALREADY_RUNNING = 3;

	static final String LOCK_FILE = "helper.lock";
	static final String JOURNAL_FILE = "helper.log";
	static final String JOURNAL_OLD_FILE = "helper.1.log";
	static final String ALREADY_RUNNING = "помощник уже запущен - этот выходит: первый работает в другом окне (закройте его, если нужен перезапуск)";

	private static final Object HOLD = new Object();
	/** Kept reachable for the life of the process: an unreachable channel may be closed and the lock released. */
	private static Instance _instance;
	private static volatile Journal _journal;

	private VoiceDiag()
	{
	}

	// ---------------------------------------------------------------- administrator rights

	/** shell32!IsUserAnAdmin: true when the helper runs elevated, false when not, null when Windows cannot be asked. */
	static Boolean isAdmin()
	{
		try
		{
			final SymbolLookup shell32 = SymbolLookup.libraryLookup("shell32.dll", Arena.global());
			final MethodHandle isUserAnAdmin = Linker.nativeLinker().downcallHandle(shell32.find("IsUserAnAdmin").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT));
			return ((int) isUserAnAdmin.invokeExact()) != 0;
		}
		catch (Throwable e)
		{
			return null;
		}
	}

	/** The start lines about the rights; without them a warning of several lines. */
	static List<String> rightsLines(Boolean admin)
	{
		if (admin == null)
		{
			return List.of("права администратора: не удалось узнать (shell32 не ответил) - если кнопка в игре не работает, запустите помощник через start_voice.bat и ответьте «Да» в окне Windows");
		}
		if (admin)
		{
			return List.of("права администратора: есть");
		}
		return List.of("права администратора: НЕТ", //
			"!!! Игра (L2.exe) всегда запускается от администратора. Помощник без этих прав не видит кнопку в окне игры -", //
			"!!! говорить не получится (озвучка реплик работает).", //
			"!!! Закройте это окно и запустите start_voice.bat снова, ответив «Да» в окне Windows «Разрешить этому приложению...?».");
	}

	// ---------------------------------------------------------------- one helper at a time

	/** The lock of the running helper: held while the process lives; Windows releases it when the process ends in any way. */
	static final class Instance implements AutoCloseable
	{
		private final FileChannel _channel;
		private final FileLock _lock;

		private Instance(FileChannel channel, FileLock lock)
		{
			_channel = channel;
			_lock = lock;
		}

		/** Takes the lock file in the folder; null when another helper holds it. IOException when the file cannot be opened. */
		static Instance acquire(Path dir) throws IOException
		{
			Files.createDirectories(dir);
			final FileChannel channel = FileChannel.open(dir.resolve(LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
			FileLock lock;
			try
			{
				lock = channel.tryLock();
			}
			catch (OverlappingFileLockException e)
			{
				// Held by this very process (a second acquire in the harness).
				lock = null;
			}
			catch (IOException e)
			{
				channel.close();
				throw e;
			}
			if (lock == null)
			{
				channel.close();
				return null;
			}
			return new Instance(channel, lock);
		}

		@Override
		public void close() throws IOException
		{
			try
			{
				_lock.release();
			}
			finally
			{
				_channel.close();
			}
		}
	}

	/** Takes the lock in voice\tmp for the life of the process; false (and the line said) when another helper runs. */
	static boolean claim(Path voice)
	{
		final Instance instance;
		try
		{
			instance = Instance.acquire(voice.resolve("tmp"));
		}
		catch (IOException e)
		{
			VoiceHelper.print("не проверить, запущен ли второй помощник (" + voice.resolve("tmp").resolve(LOCK_FILE) + ": " + e.getMessage() + ") - работаю дальше");
			return true;
		}
		if (instance == null)
		{
			VoiceHelper.print(ALREADY_RUNNING);
			try (Journal journal = new Journal(voice.resolve("logs"), JOURNAL_LIMIT_BYTES, false))
			{
				journal.write("второй помощник не запущен: первый уже работает", LocalDateTime.now());
			}
			catch (IOException e)
			{
				// The line on the screen is enough.
			}
			return false;
		}
		synchronized (HOLD)
		{
			_instance = instance;
		}
		return true;
	}

	// ---------------------------------------------------------------- journal

	/** voice\logs\helper.log: one line per event, a time stamp in front, flushed at once. */
	static final class Journal implements AutoCloseable
	{
		private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

		private final Path _file;
		private final Path _old;
		private final long _limit;
		private final boolean _rotate;
		private BufferedWriter _out;
		private long _size;

		/** Opens the journal for appending; with rotate a journal over the limit is moved to helper.1.log first (here and later). */
		Journal(Path dir, long limit, boolean rotate) throws IOException
		{
			Files.createDirectories(dir);
			_file = dir.resolve(JOURNAL_FILE);
			_old = dir.resolve(JOURNAL_OLD_FILE);
			_limit = limit;
			_rotate = rotate;
			_size = Files.exists(_file) ? Files.size(_file) : 0;
			if (_rotate && (_size > _limit))
			{
				Files.move(_file, _old, StandardCopyOption.REPLACE_EXISTING);
				_size = 0;
			}
			_out = Files.newBufferedWriter(_file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		}

		Path file()
		{
			return _file;
		}

		/** Writes one event; null when written, otherwise the reason (the journal is closed then). */
		synchronized String write(String event, LocalDateTime when)
		{
			if (_out == null)
			{
				return null;
			}
			final String line = STAMP.format(when) + "  " + event.replaceAll("[\r\n]+", " ") + "\r\n";
			try
			{
				_out.write(line);
				_out.flush();
				_size += line.getBytes(StandardCharsets.UTF_8).length;
				if (_rotate && (_size > _limit))
				{
					_out.close();
					_out = null;
					Files.move(_file, _old, StandardCopyOption.REPLACE_EXISTING);
					_size = 0;
					_out = Files.newBufferedWriter(_file, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
				}
				return null;
			}
			catch (IOException e)
			{
				close();
				return "журнал не пишется (" + _file + "): " + e.getMessage();
			}
		}

		@Override
		public synchronized void close()
		{
			if (_out == null)
			{
				return;
			}
			try
			{
				_out.close();
			}
			catch (IOException e)
			{
				// Nothing more to write anyway.
			}
			_out = null;
		}
	}

	/** Opens voice\logs\helper.log for this helper (a journal over the limit starts anew); "стоп" is written when the helper ends. */
	static void openJournal(Path voice)
	{
		try
		{
			_journal = new Journal(voice.resolve("logs"), JOURNAL_LIMIT_BYTES, true);
		}
		catch (IOException e)
		{
			VoiceHelper.print("журнал не открывается (" + voice.resolve("logs").resolve(JOURNAL_FILE) + "): " + e.getMessage() + " - работаю без него");
			return;
		}
		Runtime.getRuntime().addShutdownHook(new Thread(() ->
		{
			log("стоп");
			final Journal journal = _journal;
			if (journal != null)
			{
				journal.close();
			}
		}, "voice-journal"));
	}

	/** One event into the journal (nothing when it is not open). Never pass the recognized words or a companion's line here. */
	static void log(String event)
	{
		final Journal journal = _journal;
		if (journal == null)
		{
			return;
		}
		final String problem = journal.write(journalSafe(event), LocalDateTime.now());
		if (problem != null)
		{
			_journal = null;
			VoiceHelper.print(problem);
		}
	}

	/** The event without the output of a stopped whisper-server: that output may hold what was recognized. */
	static String journalSafe(String event)
	{
		final int at = event.indexOf(VoiceNet.OUTPUT_MARK);
		return (at < 0) ? event : event.substring(0, at);
	}

	// ---------------------------------------------------------------- the key outside the game

	/** True at most once in everyMs. */
	static final class Throttle
	{
		private final long _everyMs;
		private boolean _fired;
		private long _last;

		Throttle(long everyMs)
		{
			_everyMs = everyMs;
		}

		synchronized boolean due(long now)
		{
			if (_fired && ((now - _last) < _everyMs))
			{
				return false;
			}
			_fired = true;
			_last = now;
			return true;
		}
	}

	/** Program path of a window's process: "" for pid 0 (no active window), null when Windows does not tell (a program with higher rights). */
	static String program(long pid)
	{
		if (pid == 0)
		{
			return "";
		}
		return ProcessHandle.of(pid).flatMap(handle -> handle.info().command()).orElse(null);
	}

	/**
	 * Is the program of the active window the game? games - names from voice.ini without .exe, lower case (empty - any window); program -
	 * the path of the active window's program, "" when no window is active, null when Windows does not tell it.
	 */
	static boolean isGame(Set<String> games, String program)
	{
		if (games.isEmpty())
		{
			return true;
		}
		return (program != null) && !program.isEmpty() && games.contains(VoiceHelper.exeName(program));
	}

	// ---------------------------------------------------------------- the two keys (ADR-0039: Key - the general chat, WhisperKey - a whisper)

	/** Virtual-key code of a key name from voice.ini, -1 for an unknown name. */
	static int keyCode(String name)
	{
		final String key = name.trim().toLowerCase(Locale.ROOT);
		switch (key)
		{
			case "mousemiddle":
				return 0x04; // VK_MBUTTON
			case "mousex1":
				return 0x05; // VK_XBUTTON1
			case "mousex2":
				return 0x06; // VK_XBUTTON2
			case "rightctrl":
				return 0xA3; // VK_RCONTROL
			case "capslock":
				return 0x14; // VK_CAPITAL
			case "numpadadd":
				return 0x6B; // VK_ADD, "+" of the numeric keypad
		}
		if (key.matches("f([1-9]|1[0-2])"))
		{
			return (0x70 + Integer.parseInt(key.substring(1))) - 1; // VK_F1 ... VK_F12
		}
		return -1;
	}

	/** The warning for WhisperKey set to the same key as Key: whispers are off. */
	static String sameKeys(String keyName)
	{
		return "WhisperKey = Key (" + keyName + "): личка выключена - назначьте WhisperKey другую кнопку";
	}

	/** The keys in the start line: the general chat by Key, a whisper by WhisperKey (or off). */
	static String keysLine(String keyName, String whisperKeyName, boolean whisperOn)
	{
		return "кнопки: общий чат " + keyName + ", личка " + (whisperOn ? whisperKeyName : "выкл");
	}

	/** The mode of a phrase started by key {@code index} of {@link Talk}: 0 - Key, the general chat; 1 - WhisperKey, a whisper. */
	static String modeOf(int index)
	{
		return (index == 1) ? VoiceNet.MODE_WHISPER : VoiceNet.MODE_GENERAL;
	}

	/**
	 * Push to talk with several keys: hold, say, release. The key pressed first starts the phrase and holds it until it is released; the
	 * other keys are ignored meanwhile (of keys pressed in the same poll the first in order wins); a key held already when the phrase ended
	 * starts nothing until it is pressed again.
	 */
	static final class Talk
	{
		private final boolean[] _was;
		private int _held = -1;

		Talk(int keys)
		{
			_was = new boolean[keys];
		}

		/** One poll with the keys down now: {@code k + 1} - key k starts a phrase, {@code -(k + 1)} - key k that started it is released, 0 - nothing. */
		int poll(boolean[] down)
		{
			int change = 0;
			if (_held >= 0)
			{
				if (!down[_held])
				{
					change = -(_held + 1);
					_held = -1;
				}
			}
			else
			{
				for (int k = 0; k < down.length; k++)
				{
					if (down[k] && !_was[k])
					{
						_held = k;
						change = k + 1;
						break;
					}
				}
			}
			System.arraycopy(down, 0, _was, 0, _was.length);
			return change;
		}
	}

	/** The line for a key pressed while the active window is not the game (program as in {@link #isGame}). */
	static String notGameLine(String program)
	{
		if (program == null)
		{
			return "кнопка нажата, но активно окно недоступно (программа с правами администратора - игра? запустите помощник через start_voice.bat с правами)";
		}
		if (program.isEmpty())
		{
			return "кнопка нажата, но активного окна нет";
		}
		return "кнопка нажата, но активно окно " + VoiceHelper.exeName(program) + " - не игра (GameProcess в voice\\voice.ini)";
	}
}
