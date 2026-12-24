import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ADR-0096: the engines stay ready. A piper.exe per voice and tempo keeps running with its model loaded (a new process per line loaded it
 * anew: 2.7 s before the first sound instead of 0.3 s), and the engines run above the normal priority: beside the game, the server and the
 * model of the chat they work a second or two and must not wait for a free core.
 */
final class VoiceEngine
{
	/** Voices kept loaded at once; the one not used for the longest time leaves. */
	static final int KEPT = 3;
	/** Piper prints it after the last sample of a line has gone out. */
	static final String LINE_DONE = "Real-time factor";
	private static final long LINE_TIMEOUT_MS = 60_000;
	private static final int ABOVE_NORMAL = 0x8000;
	private static final int SET_INFORMATION = 0x0200;

	/** Takes the PCM as it comes. */
	interface Sink
	{
		void pcm(byte[] data, int length);
	}

	private VoiceEngine()
	{
	}

	/** Above the normal priority; {@code false} - Windows refused, the engine works as before. */
	static boolean raise(Process process)
	{
		try (Arena arena = Arena.ofConfined())
		{
			final Linker linker = Linker.nativeLinker();
			final SymbolLookup kernel = SymbolLookup.libraryLookup("kernel32.dll", arena);
			final MethodHandle open = linker.downcallHandle(kernel.find("OpenProcess").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
			final MethodHandle set = linker.downcallHandle(kernel.find("SetPriorityClass").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
			final MethodHandle close = linker.downcallHandle(kernel.find("CloseHandle").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
			final MemorySegment handle = (MemorySegment) open.invokeExact(SET_INFORMATION, 0, (int) process.pid());
			if (handle.address() == 0)
			{
				return false;
			}
			final int done = (int) set.invokeExact(handle, ABOVE_NORMAL);
			final int closed = (int) close.invokeExact(handle);
			return (done != 0) && (closed != 0);
		}
		catch (Throwable e)
		{
			return false;
		}
	}

	/**
	 * Stops the processes of this very exe whose parent is gone: a recogniser that outlived a closed window of the helper kept the port, its
	 * old settings and the normal priority (21.12: one of 11 days before). One with a living parent (a harness, another program) is left alone.
	 * @return how many were stopped
	 */
	static int clearLeftovers(Path exe)
	{
		int stopped = 0;
		for (ProcessHandle p : ProcessHandle.allProcesses().toList())
		{
			final String command = p.info().command().orElse("");
			if (command.equalsIgnoreCase(exe.toString()) && p.parent().isEmpty() && p.destroyForcibly())
			{
				stopped++;
			}
		}
		return stopped;
	}

	/** The piper processes. One line at a time (the helper reads aloud in one thread). */
	static final class Piper
	{
		private record Voice(String model, String scale)
		{
		}

		private static final class Running
		{
			Process process;
			OutputStream in;
			InputStream out;
			final AtomicInteger done = new AtomicInteger();
			int asked;
		}

		private final Path _exe;
		private final Path _espeak;
		private final Map<Voice, Running> _running = new LinkedHashMap<>(8, 0.75f, true);

		Piper(Path exe, Path espeak)
		{
			_exe = exe;
			_espeak = espeak;
		}

		/** One line of text into the sink, sentence after sentence, as piper makes them. */
		synchronized void line(Path model, double lengthScale, String text, Sink sink) throws IOException
		{
			final String line = text.replaceAll("[\r\n]+", " ").trim();
			if (line.isEmpty())
			{
				return;
			}
			final Voice voice = new Voice(model.toString(), String.format(Locale.ROOT, "%.3f", lengthScale));
			final Running r = ready(voice);
			try
			{
				r.asked++;
				r.in.write((line + "\n").getBytes(StandardCharsets.UTF_8));
				r.in.flush();
				final byte[] buffer = new byte[8192];
				int carry = 0;
				long quietSince = System.currentTimeMillis();
				while (true)
				{
					// The order matters: "done" is read before "is there more", else the tail of the line is lost.
					final boolean last = r.done.get() >= r.asked;
					if (r.out.available() <= 0)
					{
						if (last)
						{
							return;
						}
						if (!r.process.isAlive())
						{
							throw new IOException("piper вышел с кодом " + r.process.exitValue());
						}
						if ((System.currentTimeMillis() - quietSince) > LINE_TIMEOUT_MS)
						{
							throw new IOException("piper молчит");
						}
						VoiceHelper.sleep(5);
						continue;
					}
					final int n = r.out.read(buffer, carry, Math.min(buffer.length - carry, r.out.available()));
					if (n < 0)
					{
						throw new IOException("piper закрылся");
					}
					quietSince = System.currentTimeMillis();
					final int have = carry + n;
					final int whole = have - (have % 2);
					sink.pcm(buffer, whole);
					carry = have - whole;
					if (carry > 0)
					{
						buffer[0] = buffer[whole];
					}
				}
			}
			catch (IOException e)
			{
				_running.remove(voice);
				r.process.destroyForcibly();
				throw e;
			}
		}

		private Running ready(Voice voice) throws IOException
		{
			final Running known = _running.get(voice);
			if ((known != null) && known.process.isAlive())
			{
				return known;
			}
			final Running r = new Running();
			final ProcessBuilder builder = new ProcessBuilder(List.of(_exe.toString(), "--model", voice.model(), "--output_raw", "--length_scale", voice.scale(), "--espeak_data", _espeak.toString()));
			builder.directory(_exe.getParent().toFile());
			r.process = builder.start();
			raise(r.process);
			r.in = r.process.getOutputStream();
			r.out = r.process.getInputStream();
			VoiceHelper.daemon(() -> watch(r), "piper").start();
			_running.put(voice, r);
			final Iterator<Running> oldest = _running.values().iterator();
			while (_running.size() > KEPT)
			{
				final Running gone = oldest.next();
				oldest.remove();
				gone.process.destroy();
			}
			return r;
		}

		/** Its log is only counted, never kept: it may hold the text of the line. */
		private static void watch(Running r)
		{
			try (BufferedReader reader = new BufferedReader(new InputStreamReader(r.process.getErrorStream(), StandardCharsets.UTF_8)))
			{
				String line;
				while ((line = reader.readLine()) != null)
				{
					if (line.contains(LINE_DONE))
					{
						r.done.incrementAndGet();
					}
				}
			}
			catch (IOException e)
			{
				// the process is gone
			}
		}

		synchronized int running()
		{
			return (int) _running.values().stream().filter(r -> r.process.isAlive()).count();
		}

		synchronized void stop()
		{
			_running.values().forEach(r -> r.process.destroy());
			_running.clear();
		}
	}
}
