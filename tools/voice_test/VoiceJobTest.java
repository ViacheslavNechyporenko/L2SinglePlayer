import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.tools.ToolProvider;

/**
 * Harness of VoiceEngine.tieToHelper (29.12): the programs of the voice helper end with the helper, however it ends. No engines, microphone,
 * sound or network: a parent (a java of this harness, with the real class of the project) starts a harmless long child (a java that sleeps),
 * writes its number, and is ended - by force, by its own exit, by the close of its console window. Only processes started here are stopped.<br>
 * Without the tie the child must outlive the parent - else the harness would prove nothing; copies of the sources spoiled in one place must
 * fail the same way. A refusal is a real one of Windows: the parent already sits as deep in jobs as Windows allows.<br>
 * Args: project root, work folder. Prints ok / FAIL lines and ALL OK, N or FAILED: k of N; exit code 0 / 1.
 */
public final class VoiceJobTest
{
	/** Every process of the harness ends by itself after this time, whatever happens to the harness. */
	private static final int LIFE_MS = 90_000;
	private static final int START_MS = 30_000;
	private static final int GONE_MS = 8_000;
	/** How long a child that must outlive its parent is watched. */
	private static final int STAYS_MS = 3_000;
	private static final int EXIT_CODE = 5;
	private static final String CHILD_FILE = "child.txt";
	private static final String HOOK_FILE = "hook.txt";
	private static final String CLOSED = "attached 1, window true, visible 0, WM_CLOSE posted 1";
	private static final String REFUSED = "Windows не привязал движки голоса к помощнику (";

	private static int _total;
	private static int _failed;

	private static void check(String name, boolean ok)
	{
		_total++;
		if (!ok)
		{
			_failed++;
		}
		System.out.println((ok ? "ok   " : "FAIL ") + name);
	}

	public static void main(String[] args) throws Throwable
	{
		switch (args[0])
		{
			case "parent":
				parent(args[1], args[2], Path.of(args[3]));
				return;
			case "child":
				if (args[1].equals("alone"))
				{
					call("kernel32.dll", "FreeConsole", FunctionDescriptor.of(ValueLayout.JAVA_INT));
				}
				Thread.sleep(LIFE_MS);
				return;
			case "close":
				closeConsole(Integer.parseInt(args[1]));
				return;
		}
		final Path root = Path.of(args[0]).toAbsolutePath().normalize();
		final Path work = Path.of(args[1]).toAbsolutePath().normalize();
		final String classes = System.getProperty("java.class.path");
		try
		{
			ends(work, classes);
			console(work, classes);
			refusal(work, classes);
			sources(root, work, classes);
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			check("no exception in the harness: " + e, false);
		}
		System.out.println((_failed == 0) ? ("ALL OK, " + _total) : ("FAILED: " + _failed + " of " + _total));
		System.exit((_failed == 0) ? 0 : 1);
	}

	// ---------------------------------------------------------------- the checks

	private static void ends(Path work, String classes) throws Exception
	{
		System.out.println("== the helper ends - its programs end with it");
		check("tied, the parent ended by force: the child is gone", Family.start(work, "tied_killed", classes, "tied", "wait").kill().childGone());
		final Family exited = Family.start(work, "tied_exit", classes, "tied", "exit");
		check("tied, the parent exits by itself: the child is gone", exited.childGone());
		check("and the exit code of the parent stays its own (" + EXIT_CODE + ")", exited._parent.waitFor(GONE_MS, TimeUnit.MILLISECONDS) && (exited._parent.exitValue() == EXIT_CODE));
		check("and its shutdown hook ran - the usual stop is as before", Files.exists(exited._dir.resolve(HOOK_FILE)));
		check("the real VoiceHelper.main (test mode) ended by force: the child is gone", Family.start(work, "main_killed", classes, "main", "wait").kill().childGone());
		check("not tied, the parent ended by force: the child outlives it (the harness sees the difference)", Family.start(work, "plain_killed", classes, "plain", "wait").kill().childStays());
		check("not tied, the parent exits by itself: the child outlives it", Family.start(work, "plain_exit", classes, "plain", "exit").childStays());
	}

	/** A console of its own, never shown: its window gets WM_CLOSE, as from the cross of the window. The child has no part in that console. */
	private static void console(Path work, String classes) throws Exception
	{
		System.out.println("== the console window of the helper is closed (its own hidden window)");
		final Family tied = Family.startHidden(work, "tied_console", classes, "main");
		final Family plain = Family.startHidden(work, "plain_console", classes, "plain");
		check("the window of the real VoiceHelper.main (test mode) is closed, it was hidden: " + tied.closeWindow(classes), tied.closed() && tied.parentGone());
		check("tied: the child is gone", tied.childGone());
		check("the window of a parent that is not tied is closed: " + plain.closeWindow(classes), plain.closed() && plain.parentGone());
		check("not tied: the child outlives it", plain.childStays());
		// Not a check: Windows does not wait for the hooks of java here, they are cut or not begun at all - the reason for the tie.
		System.out.println("     the shutdown hook of java when its window is closed: " + (Files.exists(tied._dir.resolve(HOOK_FILE)) ? "ran" : "did not run") + " (tied), " + (Files.exists(plain._dir.resolve(HOOK_FILE)) ? "ran" : "did not run") + " (not tied); \"стоп\" in the journal of the helper: " + (Files.readString(journal(tied._dir), StandardCharsets.UTF_8).trim().endsWith("стоп") ? "yes" : "no"));
	}

	private static void refusal(Path work, String classes) throws Exception
	{
		System.out.println("== Windows refuses - the helper works as before");
		final Path dir = fresh(work, "refused");
		final Process helper = java(dir, classes, List.of("parent", "refused", "wait", dir.toString()));
		final boolean ended = helper.waitFor(START_MS, TimeUnit.MILLISECONDS);
		helper.destroyForcibly();
		final String journal = Files.readString(journal(dir), StandardCharsets.UTF_8);
		System.out.println("     journal:\n" + journal.replaceAll("(?m)^", "     | ").stripTrailing());
		check("the helper (test mode) works to its end: exit code 0", ended && (helper.exitValue() == 0));
		check("one line about it, with the call and the code of Windows", (journal.split(java.util.regex.Pattern.quote(REFUSED), -1).length == 2) && journal.matches("(?s).*" + java.util.regex.Pattern.quote(REFUSED) + "AssignProcessToJobObject, код [1-9]\\d*\\).*"));
		check("the lines after it are there: the settings and the stop", (journal.indexOf("Голосовой помощник: сервер") > journal.indexOf(REFUSED)) && journal.trim().endsWith("стоп"));
		check("no such line when Windows did it", !Files.readString(journal(work.resolve("main_killed")), StandardCharsets.UTF_8).contains(REFUSED));
	}

	private static void sources(Path root, Path work, String classes) throws Exception
	{
		System.out.println("== sources, and copies spoiled in one place");
		final Path voice = root.resolve("src").resolve("voice");
		final StringBuilder all = new StringBuilder();
		try (var files = Files.list(voice))
		{
			for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList())
			{
				all.append(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		// Whatever the helper starts ends with it: a program that must outlive it cannot be started from here.
		check("the helper starts two programs only, whisper-server and piper", (all.toString().split("new ProcessBuilder\\(", -1).length == 3) && !all.toString().contains(".exec(") && !all.toString().contains("java.awt.Desktop"));
		check("spoiled (no KILL_ON_JOB_CLOSE): the child outlives the parent", Family.start(work, "spoiled_flag", spoiled(voice, work, "flag", "VoiceEngine.java", "JOB_KILL_ON_CLOSE = 0x2000;", "JOB_KILL_ON_CLOSE = 0;", classes), "tied", "wait").kill().childStays());
		check("spoiled (the helper does not call it): the child outlives the helper", Family.start(work, "spoiled_call", spoiled(voice, work, "call", "VoiceHelper.java", "= VoiceEngine.tieToHelper();", "= null;", classes), "main", "wait").kill().childStays());
	}

	/** Compiles a copy of the helper with one place changed; the class path that has it first. */
	private static String spoiled(Path voice, Path work, String name, String file, String was, String now, String classes) throws IOException
	{
		final Path dir = work.resolve("spoiled_" + name + "_classes");
		Files.createDirectories(dir);
		final List<String> command = new ArrayList<>(List.of("-encoding", "UTF-8", "-nowarn", "-d", dir.toString()));
		try (var files = Files.list(voice))
		{
			for (Path source : files.filter(f -> f.toString().endsWith(".java")).toList())
			{
				String text = Files.readString(source, StandardCharsets.UTF_8);
				if (source.getFileName().toString().equals(file))
				{
					if (text.split(java.util.regex.Pattern.quote(was), -1).length != 2)
					{
						throw new IOException("not once in " + file + ": " + was);
					}
					text = text.replace(was, now);
				}
				final Path copy = dir.resolve(source.getFileName());
				Files.writeString(copy, text, StandardCharsets.UTF_8);
				command.add(copy.toString());
			}
		}
		if (ToolProvider.getSystemJavaCompiler().run(null, null, null, command.toArray(String[]::new)) != 0)
		{
			throw new IOException("the spoiled copy does not compile: " + name);
		}
		return dir + ";" + classes;
	}

	// ---------------------------------------------------------------- a parent and its child, seen from the harness

	private static final class Family
	{
		private final String _name;
		private final Path _dir;
		private final Process _parent;
		private final ProcessHandle _parentHandle;
		private final ProcessHandle _child;

		private Family(String name, Path dir, Process parent) throws Exception
		{
			_name = name;
			_dir = dir;
			_parent = parent;
			final Path file = dir.resolve(CHILD_FILE);
			final long deadline = System.currentTimeMillis() + START_MS;
			while (!Files.exists(file) && (System.currentTimeMillis() < deadline))
			{
				Thread.sleep(50);
			}
			if (!Files.exists(file))
			{
				throw new IOException(name + ": the parent did not start its child, see " + dir.resolve("out.txt"));
			}
			final String[] numbers = Files.readString(file).trim().split(" ");
			_parentHandle = ProcessHandle.of(Long.parseLong(numbers[0])).orElse(null);
			// Null: gone already (the parent has exited and Windows has ended the child).
			_child = ProcessHandle.of(Long.parseLong(numbers[1])).orElse(null);
		}

		static Family start(Path work, String name, String classes, String kind, String end) throws Exception
		{
			final Path dir = fresh(work, name);
			return new Family(name, dir, java(dir, classes, List.of("parent", kind, end, dir.toString())));
		}

		/** The parent in a new console of its own whose window is hidden. */
		static Family startHidden(Path work, String name, String classes, String kind) throws Exception
		{
			final Path dir = fresh(work, name);
			final String arguments = "--enable-native-access=ALL-UNNAMED -cp \"" + classes + "\" VoiceJobTest parent " + kind + " alone \"" + dir + "\"";
			final String script = "Start-Process -WindowStyle Hidden -FilePath '" + exe().toString().replace("'", "''") + "' -ArgumentList '" + arguments.replace("'", "''").replace("\"", "\\\"") + "'";
			final ProcessBuilder builder = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", script);
			builder.redirectErrorStream(true).redirectOutput(dir.resolve("out.txt").toFile());
			if (builder.start().waitFor() != 0)
			{
				throw new IOException("Start-Process failed: " + Files.readString(dir.resolve("out.txt")));
			}
			return new Family(name, dir, null);
		}

		Family kill()
		{
			if ((_child == null) || !_child.isAlive() || !_parentHandle.isAlive())
			{
				throw new IllegalStateException(_name + ": the parent and the child must both live before the parent is ended");
			}
			_parentHandle.destroyForcibly();
			return this;
		}

		/** Asks another process to do it: a process has one console at a time. */
		String closeWindow(String classes) throws Exception
		{
			if ((_child == null) || !_child.isAlive() || !_parentHandle.isAlive())
			{
				throw new IllegalStateException(_name + ": the parent and the child must both live before the window is closed");
			}
			final Path out = _dir.resolve("close.txt");
			final ProcessBuilder builder = new ProcessBuilder(exe().toString(), "--enable-native-access=ALL-UNNAMED", "-cp", classes, "VoiceJobTest", "close", String.valueOf(_parentHandle.pid()));
			builder.redirectErrorStream(true).redirectOutput(out.toFile());
			builder.start().waitFor();
			return Files.readString(out).trim();
		}

		boolean closed() throws IOException
		{
			return Files.readString(_dir.resolve("close.txt")).trim().equals(CLOSED);
		}

		boolean parentGone() throws Exception
		{
			final boolean gone = (_parentHandle == null) || gone(_parentHandle, "the parent");
			if (!gone)
			{
				_parentHandle.destroyForcibly();
			}
			return gone;
		}

		boolean childGone() throws Exception
		{
			if (_child == null)
			{
				System.out.println("     " + _name + ": the child was gone at once");
				return true;
			}
			final boolean gone = gone(_child, "the child");
			_child.destroyForcibly();
			return gone;
		}

		/** The parent has ended and the child lives on; then the harness ends the child. */
		boolean childStays() throws Exception
		{
			if (_child == null)
			{
				return false;
			}
			final boolean parentGone = (_parentHandle == null) || gone(_parentHandle, "the parent");
			Thread.sleep(STAYS_MS);
			final boolean stays = _child.isAlive();
			_child.destroyForcibly();
			return parentGone && stays;
		}

		private boolean gone(ProcessHandle process, String who) throws Exception
		{
			final long since = System.currentTimeMillis();
			try
			{
				process.onExit().get(GONE_MS, TimeUnit.MILLISECONDS);
				System.out.println("     " + _name + ": " + who + " gone after " + (System.currentTimeMillis() - since) + " ms");
				return true;
			}
			catch (TimeoutException e)
			{
				System.out.println("     " + _name + ": " + who + " still lives after " + GONE_MS + " ms");
				return false;
			}
		}
	}

	private static Path exe()
	{
		return Path.of(System.getProperty("java.home"), "bin", "java.exe");
	}

	private static Path fresh(Path work, String name) throws IOException
	{
		final Path dir = work.resolve(name);
		Files.createDirectories(dir);
		return dir;
	}

	private static Process java(Path dir, String classes, List<String> arguments) throws IOException
	{
		final List<String> command = new ArrayList<>(List.of(exe().toString(), "--enable-native-access=ALL-UNNAMED", "-Dstdout.encoding=UTF-8", "-cp", classes, "VoiceJobTest"));
		command.addAll(arguments);
		final Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(dir.resolve("out.txt").toFile()).start();
		process.getOutputStream().close();
		return process;
	}

	// ---------------------------------------------------------------- the parent

	/**
	 * @param kind tied - the call of the project, plain - without it, main - VoiceHelper.main in its test mode, refused - the same where Windows
	 *            must refuse
	 * @param end wait - lives until it is ended, exit - exits by itself, alone - lives, and its child has no console
	 */
	private static void parent(String kind, String end, Path dir) throws Throwable
	{
		Runtime.getRuntime().addShutdownHook(new Thread(() ->
		{
			try
			{
				Files.writeString(dir.resolve(HOOK_FILE), "hook");
			}
			catch (IOException e)
			{
				// The harness sees that the file is missing.
			}
		}));
		switch (kind)
		{
			case "tied":
				final String refused = VoiceEngine.tieToHelper();
				if (refused != null)
				{
					throw new IllegalStateException("refused: " + refused);
				}
				break;
			case "main":
				VoiceHelper.daemon(() -> helper(dir, LIFE_MS / 1000), "main").start();
				while (!Files.exists(journal(dir)) || !Files.readString(journal(dir), StandardCharsets.UTF_8).contains("Голосовой помощник: сервер"))
				{
					Thread.sleep(50);
				}
				break;
			case "refused":
				nestJobs();
				helper(dir, 2);
				return;
		}
		final Process child = new ProcessBuilder(exe().toString(), "--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"), "VoiceJobTest", "child", end).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
		Thread.sleep(1000); // The child leaves the console, when it has to.
		final Path part = dir.resolve(CHILD_FILE + ".part");
		Files.writeString(part, ProcessHandle.current().pid() + " " + child.pid());
		Files.move(part, dir.resolve(CHILD_FILE));
		Thread.sleep(end.equals("exit") ? 1000 : LIFE_MS);
		System.exit(EXIT_CODE);
	}

	/** The real start of the helper in its test mode: no microphone, key, engines or sound; nothing listens on the port of its server. */
	private static void helper(Path dir, int seconds)
	{
		try (ServerSocket socket = new ServerSocket())
		{
			socket.bind(new InetSocketAddress("127.0.0.1", 0));
			final int port = socket.getLocalPort();
			socket.close();
			Files.createDirectories(dir.resolve("voice"));
			Files.writeString(dir.resolve("voice").resolve("voice.ini"), "Server = http://127.0.0.1:" + port + "\r\n", StandardCharsets.UTF_8);
			VoiceHelper.main(new String[]
			{
				dir.toString(),
				"--test-seconds",
				String.valueOf(seconds)
			});
		}
		catch (Exception e)
		{
			e.printStackTrace();
		}
	}

	private static Path journal(Path dir)
	{
		return dir.resolve("voice").resolve("logs").resolve(VoiceDiag.JOURNAL_FILE);
	}

	// ---------------------------------------------------------------- Windows

	private static Object call(String library, String name, FunctionDescriptor type, Object... arguments) throws Throwable
	{
		return Linker.nativeLinker().downcallHandle(SymbolLookup.libraryLookup(library, Arena.global()).find(name).orElseThrow(), type).invokeWithArguments(arguments);
	}

	/** Puts this process into one job after another until Windows allows no more (error 50 here, after about a hundred). */
	private static void nestJobs() throws Throwable
	{
		final MemorySegment self = (MemorySegment) call("kernel32.dll", "GetCurrentProcess", FunctionDescriptor.of(ValueLayout.ADDRESS));
		for (int jobs = 0; jobs < 5000; jobs++)
		{
			final MemorySegment job = (MemorySegment) call("kernel32.dll", "CreateJobObjectW", FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS), MemorySegment.NULL, MemorySegment.NULL);
			if ((int) call("kernel32.dll", "AssignProcessToJobObject", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS), job, self) == 0)
			{
				return;
			}
		}
		throw new IllegalStateException("Windows never refused");
	}

	/** Posts WM_CLOSE to the console window of the process (one started by this harness, hidden). */
	private static void closeConsole(int pid) throws Throwable
	{
		final FunctionDescriptor noArguments = FunctionDescriptor.of(ValueLayout.JAVA_INT);
		call("kernel32.dll", "FreeConsole", noArguments);
		final int attached = (int) call("kernel32.dll", "AttachConsole", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT), pid);
		final MemorySegment window = (MemorySegment) call("kernel32.dll", "GetConsoleWindow", FunctionDescriptor.of(ValueLayout.ADDRESS));
		final int visible = (int) call("user32.dll", "IsWindowVisible", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS), window);
		// Out of that console first: it takes along everybody who is in it.
		call("kernel32.dll", "FreeConsole", noArguments);
		final int posted = (int) call("user32.dll", "PostMessageW", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG), window, 0x10, 0L, 0L);
		System.out.println("attached " + attached + ", window " + (window.address() != 0) + ", visible " + visible + ", WM_CLOSE posted " + posted);
	}
}
