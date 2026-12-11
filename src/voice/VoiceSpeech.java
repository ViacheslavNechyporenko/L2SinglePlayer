import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;

/**
 * Speech side of the voice helper: WAV and PCM helpers, the voice of each speaker, the queue that joins a speaker's lines and piper
 * synthesis streamed (--output_raw) straight into the sound card. No sound file is written.
 */
final class VoiceSpeech
{
	static final double TEMPO_MIN = 0.92;
	static final double TEMPO_SPAN = 0.12;
	static final double PITCH_MIN = 0.94;
	static final double PITCH_SPAN = 0.125;
	static final double FEMALE_PITCH = 0.03;

	private final Path _piper;
	private final Path _espeak;
	private final Path _voices;
	private final Consumer<String> _log;
	private final Map<String, Integer> _rates = new ConcurrentHashMap<>();

	VoiceSpeech(Path piper, Path espeak, Path voices, Consumer<String> log)
	{
		_piper = piper;
		_espeak = espeak;
		_voices = voices;
		_log = log;
	}

	// ---------------------------------------------------------------- PCM and WAV

	/** A RIFF/WAVE file (PCM, mono, 16-bit) around the samples - built in memory. */
	static byte[] wav(byte[] pcm, int rate)
	{
		final byte[] out = new byte[44 + pcm.length];
		putText(out, 0, "RIFF");
		putInt(out, 4, 36 + pcm.length);
		putText(out, 8, "WAVE");
		putText(out, 12, "fmt ");
		putInt(out, 16, 16);
		putShort(out, 20, 1);
		putShort(out, 22, 1);
		putInt(out, 24, rate);
		putInt(out, 28, rate * 2);
		putShort(out, 32, 2);
		putShort(out, 34, 16);
		putText(out, 36, "data");
		putInt(out, 40, pcm.length);
		System.arraycopy(pcm, 0, out, 44, pcm.length);
		return out;
	}

	private static void putText(byte[] out, int at, String text)
	{
		final byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
		System.arraycopy(bytes, 0, out, at, bytes.length);
	}

	private static void putInt(byte[] out, int at, int value)
	{
		out[at] = (byte) value;
		out[at + 1] = (byte) (value >>> 8);
		out[at + 2] = (byte) (value >>> 16);
		out[at + 3] = (byte) (value >>> 24);
	}

	private static void putShort(byte[] out, int at, int value)
	{
		out[at] = (byte) value;
		out[at + 1] = (byte) (value >>> 8);
	}

	/** Little-endian 16-bit PCM to samples (an odd last byte is dropped). */
	static short[] samples(byte[] pcm)
	{
		final short[] out = new short[pcm.length / 2];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = (short) ((pcm[2 * i] & 0xFF) | (pcm[(2 * i) + 1] << 8));
		}
		return out;
	}

	static byte[] bytes(short[] samples)
	{
		final byte[] out = new byte[samples.length * 2];
		for (int i = 0; i < samples.length; i++)
		{
			out[2 * i] = (byte) samples[i];
			out[(2 * i) + 1] = (byte) (samples[i] >> 8);
		}
		return out;
	}

	/** Linear-interpolation resampling from one rate to another. */
	static short[] resample(short[] in, double from, double to)
	{
		if ((in.length == 0) || (from == to))
		{
			return in.clone();
		}
		final int length = (int) Math.max(1, Math.round((in.length * to) / from));
		final short[] out = new short[length];
		final double step = from / to;
		for (int i = 0; i < length; i++)
		{
			final double at = i * step;
			final int left = Math.min((int) at, in.length - 1);
			final int right = Math.min(left + 1, in.length - 1);
			final double part = at - left;
			out[i] = (short) Math.round((in[left] * (1 - part)) + (in[right] * part));
		}
		return out;
	}

	// ---------------------------------------------------------------- voices

	/** The piper model of a voice kind: "male" - ruslan, "claude" / "female" / anything else - irina. */
	static String modelFor(String voice)
	{
		return "male".equals(voice) ? "ruslan" : "irina";
	}

	/** {tempo, pitch} of a speaker: Claude 1.0 / 1.0, others constant per name (tempo 0.92-1.04, pitch 0.94-1.065, female +0.03). */
	static double[] voiceParams(String voice, String speaker)
	{
		if ("claude".equals(voice))
		{
			return new double[]
			{
				1.0,
				1.0
			};
		}
		final long hash = fnv(speaker.toLowerCase(Locale.ROOT));
		final double tempo = TEMPO_MIN + ((TEMPO_SPAN * (hash & 0xFFFF)) / 0xFFFF);
		double pitch = PITCH_MIN + ((PITCH_SPAN * ((hash >>> 16) & 0xFFFF)) / 0xFFFF);
		if ("female".equals(voice))
		{
			pitch += FEMALE_PITCH;
		}
		return new double[]
		{
			tempo,
			pitch
		};
	}

	/** FNV-1a 64 over UTF-8 with a final mix (names that differ in one last letter get far apart voices); the same on every start. */
	static long fnv(String text)
	{
		long hash = 0xcbf29ce484222325L;
		for (byte b : text.getBytes(StandardCharsets.UTF_8))
		{
			hash ^= (b & 0xFF);
			hash *= 0x100000001b3L;
		}
		hash ^= hash >>> 33;
		hash *= 0xff51afd7ed558ccdL;
		hash ^= hash >>> 33;
		hash *= 0xc4ceb9fe1a85ec53L;
		return hash ^ (hash >>> 33);
	}

	// ---------------------------------------------------------------- incoming lines

	/** Read position in the server's line list. The first answer and a smaller "last" (server restarted) only move the position. */
	static final class Cursor
	{
		private long _after;
		private boolean _started;

		long after()
		{
			return _after;
		}

		List<VoiceNet.Line> accept(long last, List<VoiceNet.Line> lines)
		{
			if (!_started || (last < _after))
			{
				_started = true;
				_after = last;
				return List.of();
			}
			final List<VoiceNet.Line> fresh = new ArrayList<>();
			long top = _after;
			for (VoiceNet.Line line : lines)
			{
				if (line.id() > _after)
				{
					fresh.add(line);
					top = Math.max(top, line.id());
				}
			}
			fresh.sort(Comparator.comparingLong(VoiceNet.Line::id));
			_after = fresh.isEmpty() ? Math.max(_after, last) : top;
			return fresh;
		}
	}

	static boolean sameSpeaker(VoiceNet.Line a, VoiceNet.Line b)
	{
		return a.speaker().equals(b.speaker()) && a.voice().equals(b.voice());
	}

	/** How many first lines form a run of one speaker ready to be read: the run is over (another speaker follows) or quiet for settleMs. */
	static int readyRun(List<VoiceNet.Line> lines, List<Long> times, long now, long settleMs)
	{
		if (lines.isEmpty())
		{
			return 0;
		}
		int run = 1;
		while ((run < lines.size()) && sameSpeaker(lines.get(0), lines.get(run)))
		{
			run++;
		}
		if (run < lines.size())
		{
			return run;
		}
		return ((now - times.get(run - 1)) >= settleMs) ? run : 0;
	}

	/** One line of a speaker's run: texts joined by a space, empty texts skipped. */
	static VoiceNet.Line merge(List<VoiceNet.Line> run)
	{
		final StringBuilder sb = new StringBuilder();
		for (VoiceNet.Line line : run)
		{
			final String text = VoiceNet.clean(line.text());
			if (!text.isEmpty())
			{
				sb.append((sb.length() > 0) ? " " : "").append(text);
			}
		}
		final VoiceNet.Line first = run.get(0);
		return new VoiceNet.Line(run.get(run.size() - 1).id(), first.speaker(), first.voice(), sb.toString());
	}

	/** Lines waiting to be read; a speaker's lines in a row are joined after a pause. */
	static final class Settle
	{
		private final List<VoiceNet.Line> _lines = new ArrayList<>();
		private final List<Long> _times = new ArrayList<>();

		synchronized void add(List<VoiceNet.Line> fresh, long now)
		{
			for (VoiceNet.Line line : fresh)
			{
				_lines.add(line);
				_times.add(now);
			}
		}

		/** The next joined line ready to be read, or null; a run with no text is dropped. */
		synchronized VoiceNet.Line take(long now, long settleMs)
		{
			while (true)
			{
				final int run = readyRun(_lines, _times, now, settleMs);
				if (run == 0)
				{
					return null;
				}
				final VoiceNet.Line merged = merge(new ArrayList<>(_lines.subList(0, run)));
				_lines.subList(0, run).clear();
				_times.subList(0, run).clear();
				if (!merged.text().isEmpty())
				{
					return merged;
				}
			}
		}
	}

	// ---------------------------------------------------------------- piper

	Path model(String name)
	{
		return _voices.resolve("ru_RU-" + name + "-medium.onnx");
	}

	/** audio.sample_rate of the voice's .onnx.json. */
	int sampleRate(String name) throws IOException
	{
		final Integer known = _rates.get(name);
		if (known != null)
		{
			return known;
		}
		final Path config = _voices.resolve("ru_RU-" + name + "-medium.onnx.json");
		final Object audio;
		try
		{
			audio = VoiceNet.asMap(VoiceNet.parseJson(Files.readString(config, StandardCharsets.UTF_8))).get("audio");
		}
		catch (IllegalArgumentException e)
		{
			throw new IOException(config + ": " + e.getMessage());
		}
		if (!(audio instanceof Map<?, ?> map) || !(map.get("sample_rate") instanceof Number rate))
		{
			throw new IOException("в " + config + " нет audio.sample_rate");
		}
		_rates.put(name, rate.intValue());
		return rate.intValue();
	}

	private Process piper(String name, double lengthScale, String text) throws IOException
	{
		final ProcessBuilder builder = new ProcessBuilder(_piper.toString(), "--model", model(name).toString(), "--output_raw", "-q", "--length_scale", String.format(Locale.ROOT, "%.3f", lengthScale), "--espeak_data", _espeak.toString());
		builder.directory(_piper.getParent().toFile());
		builder.redirectError(ProcessBuilder.Redirect.DISCARD);
		final Process process = builder.start();
		try (OutputStream in = process.getOutputStream())
		{
			in.write((text.replaceAll("[\r\n]+", " ").trim() + "\n").getBytes(StandardCharsets.UTF_8));
		}
		return process;
	}

	/** Whole PCM (16-bit mono at the voice's sample rate) of a text. */
	byte[] synth(String text, String name, double lengthScale) throws IOException
	{
		final Process process = piper(name, lengthScale, text);
		final byte[] pcm;
		try (InputStream out = process.getInputStream())
		{
			pcm = out.readAllBytes();
		}
		final int code = waitFor(process);
		if (code != 0)
		{
			throw new IOException("piper вышел с кодом " + code);
		}
		return pcm;
	}

	private static int waitFor(Process process)
	{
		try
		{
			return process.waitFor();
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			process.destroyForcibly();
			return -1;
		}
	}

	/**
	 * Reads a line aloud. Pitch is the playback rate (rate x pitch), so piper makes the speech longer by pitch / tempo and the result is
	 * heard at the speaker's tempo. A sound card that refuses that rate gets the same sound resampled to the voice's own rate.
	 */
	void speak(VoiceNet.Line line)
	{
		final double[] params = voiceParams(line.voice(), line.speaker());
		final String name = modelFor(line.voice());
		try
		{
			final int rate = sampleRate(name);
			final double lengthScale = params[1] / params[0];
			final AudioFormat shifted = new AudioFormat((float) (rate * params[1]), 16, 1, true, false);
			SourceDataLine out;
			try
			{
				out = AudioSystem.getSourceDataLine(shifted);
				out.open(shifted);
			}
			catch (LineUnavailableException | IllegalArgumentException e)
			{
				out = null;
			}
			if (out == null)
			{
				final short[] heard = resample(samples(synth(line.text(), name, lengthScale)), rate * params[1], rate);
				play(bytes(heard), new AudioFormat(rate, 16, 1, true, false));
				return;
			}
			final Process process = piper(name, lengthScale, line.text());
			out.start();
			try (InputStream pcm = process.getInputStream())
			{
				final byte[] buffer = new byte[8192];
				int carry = 0;
				int n;
				while ((n = pcm.read(buffer, carry, buffer.length - carry)) > 0)
				{
					final int have = carry + n;
					final int whole = have - (have % 2);
					out.write(buffer, 0, whole);
					carry = have - whole;
					if (carry > 0)
					{
						buffer[0] = buffer[whole];
					}
				}
				out.drain();
			}
			finally
			{
				out.close();
			}
			final int code = waitFor(process);
			if (code != 0)
			{
				_log.accept("озвучка: piper вышел с кодом " + code);
			}
		}
		catch (IOException | LineUnavailableException | IllegalArgumentException e)
		{
			_log.accept("озвучка не удалась: " + e.getMessage());
		}
	}

	private static void play(byte[] pcm, AudioFormat format) throws LineUnavailableException
	{
		final SourceDataLine out = AudioSystem.getSourceDataLine(format);
		out.open(format);
		out.start();
		out.write(pcm, 0, pcm.length);
		out.drain();
		out.close();
	}
}
