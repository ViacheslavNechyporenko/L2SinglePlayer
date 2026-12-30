import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Harness of the voice helper (src\voice): pure functions (WAV header, recognition filter, voice.ini, key names, joining of lines,
 * voice of a speaker), the engines end to end without a microphone (piper says a phrase, it is resampled to 16 kHz, whisper-server
 * recognizes it), the helper in test mode against a stub of the bot server, and the step 25 reference hashes against the files on disk.
 * Args: project root, work folder, no-engines (without everything that needs the files of step 25 in voice\). Prints ok / FAIL lines and ALL OK, N or FAILED: k of N; exit code 0 / 1.
 */
public final class VoiceTest
{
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

	public static void main(String[] args) throws Exception
	{
		final Path root = Path.of(args[0]).toAbsolutePath().normalize();
		final Path work = Path.of(args[1]).toAbsolutePath().normalize();
		try
		{
			wavHeader();
			filter();
			ini();
			keys();
			lines();
			voices();
			resample();
			sources(root);
			win32();
			diag(work);
			if ((args.length < 3) || !args[2].equals("no-engines"))
			{
				voiceConfigs(root);
				stepHashes(root);
				engines(root);
			}
			testMode(work);
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			check("no exception in the harness: " + e, false);
		}
		System.out.println((_failed == 0) ? ("ALL OK, " + _total) : ("FAILED: " + _failed + " of " + _total));
		System.exit((_failed == 0) ? 0 : 1);
	}

	private static int le32(byte[] b, int at)
	{
		return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8) | ((b[at + 2] & 0xFF) << 16) | ((b[at + 3] & 0xFF) << 24);
	}

	private static int le16(byte[] b, int at)
	{
		return (b[at] & 0xFF) | ((b[at + 1] & 0xFF) << 8);
	}

	private static String ascii(byte[] b, int at)
	{
		return new String(b, at, 4, StandardCharsets.US_ASCII);
	}

	private static void wavHeader()
	{
		System.out.println("== WAV in memory");
		final byte[] pcm = new byte[3200];
		pcm[0] = 7;
		pcm[3199] = 9;
		final byte[] wav = VoiceSpeech.wav(pcm, 16000);
		check("length = 44 + data", wav.length == 3244);
		check("RIFF, size 36 + data, WAVE", ascii(wav, 0).equals("RIFF") && (le32(wav, 4) == 3236) && ascii(wav, 8).equals("WAVE"));
		check("fmt chunk 16 bytes, PCM 1, mono", ascii(wav, 12).equals("fmt ") && (le32(wav, 16) == 16) && (le16(wav, 20) == 1) && (le16(wav, 22) == 1));
		check("16000 Hz, 32000 bytes/s, block 2, 16 bits", (le32(wav, 24) == 16000) && (le32(wav, 28) == 32000) && (le16(wav, 32) == 2) && (le16(wav, 34) == 16));
		check("data chunk with the samples as they are", ascii(wav, 36).equals("data") && (le32(wav, 40) == 3200) && (wav[44] == 7) && (wav[3243] == 9));
	}

	private static void filter()
	{
		System.out.println("== recognition filter");
		check("clean: whitespace runs to one space", VoiceNet.clean("  привет \n\t мир ").equals("привет мир"));
		check("clean(null) is empty", VoiceNet.clean(null).isEmpty());
		// ADR-0096: the hint given back is not speech; a phrase with names of the hint is.
		final String hint = "Claude, Клод, Гиран, Аден, Дион, Руна, Шутгарт, Хейн, Охотничья деревня, адена";
		check("echo: a run of the hint's words", VoiceNet.echo("Руна, Шутгарт, Хейн, Охотничья деревня…", hint) && VoiceNet.echo(" гиран аден дион руна", hint));
		check("echo: speech is not", !VoiceNet.echo("Клод, Гиран", hint) && !VoiceNet.echo("Клод, иди в Гиран, потом в Аден", hint) && !VoiceNet.echo("", hint) && !VoiceNet.echo(null, null));
		check("audio_ctx: 512 for a short phrase, the length for a long one, 1500 at most", (VoiceNet.Whisper.audioCtx(44 + 32000) == 512) && (VoiceNet.Whisper.audioCtx(44 + (32000 * 10)) == 628) && (VoiceNet.Whisper.audioCtx(44 + (32000 * 30)) == 1500) && (VoiceNet.Whisper.audioCtx(0) == 512));
		for (String junk : new String[]
		{
			"",
			"   ",
			"а",
			"...",
			"[музыка]",
			" [BLANK_AUDIO]",
			"(смеётся)",
			"Продолжение следует...",
			"Субтитры сделал DimaTorzok",
			"Редактор субтитров А.Синецкая",
			"Корректор А.Егорова",
			"Спасибо за просмотр!",
			"ПОДПИСЫВАЙТЕСЬ на канал",
		})
		{
			check("junk: '" + junk + "'", VoiceNet.junk(junk));
		}
		for (String good : new String[]
		{
			"да",
			"Клод, иди за мной",
			"Пойдём в Гиран.",
			"бафни меня (пожалуйста)",
		})
		{
			check("kept: '" + good + "'", !VoiceNet.junk(good));
		}
	}

	private static void ini()
	{
		System.out.println("== voice.ini");
		final String fresh = VoiceHelper.ensureIni("");
		final Map<String, String> values = VoiceHelper.parseIni(fresh);
		check("a new file has all 12 settings", values.size() == 12);
		check("defaults: Server, Key, GameProcess, WhisperPort", values.get("Server").equals("http://127.0.0.1:8787") && values.get("Key").equals("MouseMiddle") && values.get("GameProcess").equals("l2") && values.get("WhisperPort").equals("8791"));
		check("defaults: WhisperKey NumpadAdd (numpad +, the whisper key)", values.get("WhisperKey").equals("NumpadAdd"));
		check("defaults: WhisperThreads 6, Language ru, MinMs 400, SettleMs 100, Speak / Listen true", values.get("WhisperThreads").equals("6") && values.get("Language").equals("ru") && values.get("MinMs").equals("400") && values.get("SettleMs").equals("100") && values.get("Speak").equals("true") && values.get("Listen").equals("true"));
		check("every setting has a comment line above it", fresh.split("\r\n#").length >= 12);
		check("the new file is idempotent", VoiceHelper.ensureIni(fresh).equals(fresh));
		final String partial = "# mine\r\nserver = http://10.0.0.5:9000/\r\nKey = F5";
		final String filled = VoiceHelper.ensureIni(partial);
		check("missing keys appended, the user's text kept at the start", filled.startsWith(partial + "\r\n") && (VoiceHelper.parseIni(filled).size() == 12));
		// ADR-0096: the old default pause and threads become the new ones once; the player's own values stay.
		final String slow = "WhisperThreads = 4\r\n# SettleMs = 1500\r\nSettleMs = 1500\r\nMinMs = 1500\r\n";
		final String quick = VoiceHelper.ensureIni(slow);
		check("an ini of the first kind: SettleMs 1500 -> 100, WhisperThreads 4 -> 6, a comment and MinMs untouched, Format 2", quick.startsWith("WhisperThreads = 6\r\n# SettleMs = 1500\r\nSettleMs = 100\r\nMinMs = 1500\r\n") && VoiceHelper.parseIni(quick).get("Format").equals("2"));
		check("the player's own SettleMs 800 and WhisperThreads 8 stay", VoiceHelper.ensureIni("SettleMs = 800\nWhisperThreads = 8\n").startsWith("SettleMs = 800\nWhisperThreads = 8\n"));
		check("with Format 2 the player's 1500 stays", VoiceHelper.ensureIni("Format = 2\r\nSettleMs = 1500\r\n").contains("SettleMs = 1500\r\n"));
		check("user values kept (case-insensitive keys)", VoiceHelper.parseIni(filled).get("Server").equals("http://10.0.0.5:9000/") && VoiceHelper.parseIni(filled).get("key").equals("F5"));
		check("filled once - nothing more to append", VoiceHelper.ensureIni(filled).equals(filled));
		final VoiceHelper.Config user = VoiceHelper.config(VoiceHelper.parseIni(filled));
		check("config: trailing / dropped from Server, F5 = 0x74, WhisperKey NumpadAdd = 0x6B", user.server.equals("http://10.0.0.5:9000") && (user.keyCode == 0x74) && (user.whisperKeyCode == 0x6B) && user.whisperKeyName.equals("NumpadAdd") && user.warnings.isEmpty());
		// An ini of the step before ADR-0039: all ten old settings, no WhisperKey - it is appended with its comment, nothing else changes.
		final StringBuilder old = new StringBuilder("# old\r\n");
		for (String[] entry : VoiceHelper.DEFAULTS)
		{
			if (!entry[0].equals("WhisperKey"))
			{
				old.append(entry[0]).append(" = ").append(entry[0].equals("Key") ? "MouseX1" : entry[1]).append("\r\n");
			}
		}
		final String upgraded = VoiceHelper.ensureIni(old.toString());
		final String added = upgraded.substring(Math.min(old.length(), upgraded.length()));
		check("an existing ini without WhisperKey: only it is appended, with its comment above", upgraded.startsWith(old.toString()) && added.equals("\r\n# " + defaultComment("WhisperKey") + "\r\nWhisperKey = NumpadAdd\r\n") && added.contains("личка"));
		final VoiceHelper.Config upgradedCfg = VoiceHelper.config(VoiceHelper.parseIni(upgraded));
		check("the upgraded ini: Key MouseX1 kept, WhisperKey NumpadAdd, no warning", (upgradedCfg.keyCode == 0x05) && (upgradedCfg.whisperKeyCode == 0x6B) && upgradedCfg.warnings.isEmpty());
		final VoiceHelper.Config same = VoiceHelper.config(VoiceHelper.parseIni("Key = F5\r\nWhisperKey = f5\r\n"));
		check("WhisperKey = Key: one warning (личка выключена), whispers off (-1), Key works", (same.keyCode == 0x74) && (same.whisperKeyCode == -1) && (same.warnings.size() == 1) && same.warnings.get(0).equals(VoiceDiag.sameKeys("F5")) && same.warnings.get(0).contains("личка выключена"));
		final VoiceHelper.Config sameDefault = VoiceHelper.config(VoiceHelper.parseIni("Key = NumpadAdd\r\n"));
		check("Key = NumpadAdd and WhisperKey by default - the same key: whispers off with a warning", (sameDefault.keyCode == 0x6B) && (sameDefault.whisperKeyCode == -1) && (sameDefault.warnings.size() == 1));
		final VoiceHelper.Config badWhisper = VoiceHelper.config(VoiceHelper.parseIni("WhisperKey = Bogus\r\n"));
		check("WhisperKey unknown - a warning and NumpadAdd", (badWhisper.whisperKeyCode == 0x6B) && badWhisper.whisperKeyName.equals("NumpadAdd") && (badWhisper.warnings.size() == 1) && badWhisper.warnings.get(0).startsWith("WhisperKey = Bogus"));
		check("the start line names both keys", VoiceDiag.keysLine("MouseMiddle", "NumpadAdd", true).equals("кнопки: общий чат MouseMiddle, личка NumpadAdd") && VoiceDiag.keysLine("F5", "F5", false).equals("кнопки: общий чат F5, личка выкл"));
		final VoiceHelper.Config odd = VoiceHelper.config(VoiceHelper.parseIni("\uFEFFKey = Bogus\r\nMinMs = 0\r\nSettleMs = 0\r\nSpeak = false\r\nListen = no\r\nWhisperPort = 70000\r\nGameProcess = l2, L2Patched.exe , \r\n"));
		check("unknown key name - warning and MouseMiddle", (odd.keyCode == 0x04) && odd.keyName.equals("MouseMiddle"));
		check("zero is legal: MinMs 0, SettleMs 0", (odd.minMs == 0) && (odd.settleMs == 0));
		check("Speak false, Listen no", !odd.speak && !odd.listen);
		check("port out of range - warning and 8791", odd.whisperPort == 8791);
		check("two warnings exactly (Key, WhisperPort)", odd.warnings.size() == 2);
		check("GameProcess: l2, l2patched (no .exe, lower case, empty parts dropped)", List.copyOf(odd.games).equals(List.of("l2", "l2patched")));
		check("GameProcess empty - any window", VoiceHelper.config(VoiceHelper.parseIni("GameProcess =\r\n")).games.isEmpty());
		check("exeName of a full path", VoiceHelper.exeName("C:\\Games\\L2\\system\\L2.EXE").equals("l2"));
	}

	private static void keys()
	{
		System.out.println("== key names");
		check("MouseMiddle 0x04", VoiceDiag.keyCode("MouseMiddle") == 0x04);
		check("MouseX1 0x05", VoiceDiag.keyCode("MouseX1") == 0x05);
		check("MouseX2 0x06", VoiceDiag.keyCode("MouseX2") == 0x06);
		check("RightCtrl 0xA3", VoiceDiag.keyCode("RightCtrl") == 0xA3);
		check("CapsLock 0x14", VoiceDiag.keyCode("CapsLock") == 0x14);
		check("NumpadAdd 0x6B (VK_ADD), any case", (VoiceDiag.keyCode("NumpadAdd") == 0x6B) && (VoiceDiag.keyCode(" numpadadd ") == 0x6B));
		check("F1 0x70, F12 0x7B, f5 0x74", (VoiceDiag.keyCode("F1") == 0x70) && (VoiceDiag.keyCode("F12") == 0x7B) && (VoiceDiag.keyCode("f5") == 0x74));
		check("F0, F13, empty, LeftCtrl, Plus - unknown", (VoiceDiag.keyCode("F0") < 0) && (VoiceDiag.keyCode("F13") < 0) && (VoiceDiag.keyCode("") < 0) && (VoiceDiag.keyCode("LeftCtrl") < 0) && (VoiceDiag.keyCode("Plus") < 0));

		System.out.println("== two keys: hold, say, release; the first pressed wins");
		check("key 0 (Key) - general, key 1 (WhisperKey) - whisper", VoiceDiag.modeOf(0).equals(VoiceNet.MODE_GENERAL) && VoiceDiag.modeOf(1).equals(VoiceNet.MODE_WHISPER) && VoiceNet.MODE_GENERAL.equals("general") && VoiceNet.MODE_WHISPER.equals("whisper"));
		final VoiceDiag.Talk talk = new VoiceDiag.Talk(2);
		check("nothing down - nothing", talk.poll(new boolean[] { false, false }) == 0);
		check("Key pressed - phrase by key 0 (+1)", talk.poll(new boolean[] { true, false }) == 1);
		check("Key held - nothing more", talk.poll(new boolean[] { true, false }) == 0);
		check("WhisperKey pressed while Key held - ignored", talk.poll(new boolean[] { true, true }) == 0);
		check("Key released (WhisperKey still held) - phrase of key 0 ends (-1)", talk.poll(new boolean[] { false, true }) == -1);
		check("WhisperKey held over from before - starts nothing", talk.poll(new boolean[] { false, true }) == 0);
		check("WhisperKey released - nothing (it started nothing)", talk.poll(new boolean[] { false, false }) == 0);
		check("WhisperKey pressed - phrase by key 1 (+2)", talk.poll(new boolean[] { false, true }) == 2);
		check("Key pressed while WhisperKey held - ignored", talk.poll(new boolean[] { true, true }) == 0);
		check("WhisperKey released - phrase of key 1 ends (-2)", talk.poll(new boolean[] { true, false }) == -2);
		check("then Key released - nothing", talk.poll(new boolean[] { false, false }) == 0);
		check("both pressed in the same poll - the first in order (Key)", (talk.poll(new boolean[] { true, true }) == 1) && (talk.poll(new boolean[] { false, false }) == -1));
		final VoiceDiag.Talk off = new VoiceDiag.Talk(2);
		check("whispers off (key 1 never down) - Key works alone", (off.poll(new boolean[] { true, false }) == 1) && (off.poll(new boolean[] { false, false }) == -1));
	}

	private static String defaultComment(String key)
	{
		for (String[] entry : VoiceHelper.DEFAULTS)
		{
			if (entry[0].equals(key))
			{
				return entry[2];
			}
		}
		return "?";
	}

	private static VoiceNet.Line line(long id, String speaker, String voice, String text)
	{
		return new VoiceNet.Line(id, speaker, voice, text);
	}

	private static void lines()
	{
		System.out.println("== heard lines: position and joining");
		final VoiceSpeech.Cursor cursor = new VoiceSpeech.Cursor();
		check("first answer only sets the position", cursor.accept(5, List.of(line(4, "A", "male", "old"), line(5, "A", "male", "old"))).isEmpty() && (cursor.after() == 5));
		final List<VoiceNet.Line> fresh = cursor.accept(7, List.of(line(7, "A", "male", "b"), line(6, "A", "male", "a"), line(5, "A", "male", "old")));
		check("new lines in id order, the known one skipped", (fresh.size() == 2) && (fresh.get(0).id() == 6) && (fresh.get(1).id() == 7) && (cursor.after() == 7));
		check("server restarted (last < after) - only the position moves", cursor.accept(2, List.of(line(1, "B", "male", "x"), line(2, "B", "male", "y"))).isEmpty() && (cursor.after() == 2));
		check("after the restart the next line is read", (cursor.accept(3, List.of(line(3, "B", "male", "z"))).size() == 1) && (cursor.after() == 3));
		check("no lines but a higher last - the position follows", cursor.accept(9, List.of()).isEmpty() && (cursor.after() == 9));

		final VoiceSpeech.Settle settle = new VoiceSpeech.Settle();
		settle.add(List.of(line(1, "Claude", "claude", "Иду.")), 1000);
		settle.add(List.of(line(2, "Claude", "claude", " Держись  рядом. ")), 1500);
		check("same speaker still talking - not ready before SettleMs", settle.take(2900, 1500) == null);
		final VoiceNet.Line joined = settle.take(3000, 1500);
		check("joined after SettleMs of quiet: 'Иду. Держись рядом.'", (joined != null) && joined.text().equals("Иду. Держись рядом.") && joined.speaker().equals("Claude") && (joined.id() == 2));
		check("nothing left", settle.take(10_000, 1500) == null);
		settle.add(List.of(line(3, "Борис", "male", "Привет."), line(4, "Анна", "female", "Здравствуй."), line(5, "Анна", "female", "Как ты?")), 5000);
		final VoiceNet.Line boris = settle.take(5001, 1500);
		check("another speaker follows - the run is read at once", (boris != null) && boris.text().equals("Привет."));
		check("the last speaker waits for SettleMs", settle.take(6000, 1500) == null);
		final VoiceNet.Line anna = settle.take(6500, 1500);
		check("then joined: 'Здравствуй. Как ты?'", (anna != null) && anna.text().equals("Здравствуй. Как ты?"));
		settle.add(List.of(line(6, "Ник", "male", "  "), line(7, "Claude", "claude", "Да.")), 7000);
		final VoiceNet.Line skip = settle.take(7001, 0);
		check("a run with no text is dropped, the next one comes", (skip != null) && skip.speaker().equals("Claude"));
		settle.add(List.of(line(8, "Claude", "claude", "раз"), line(9, "Claude", "female", "два")), 8000);
		check("same name, another voice - not joined", settle.take(8001, 1500).text().equals("раз"));
		check("SettleMs 0 reads at once", settle.take(8001, 0).text().equals("два"));
	}

	private static void voices()
	{
		System.out.println("== voice of a speaker");
		final double[] claude = VoiceSpeech.voiceParams("claude", "Claude");
		check("claude: tempo 1.0, pitch 1.0", (claude[0] == 1.0) && (claude[1] == 1.0));
		check("models: claude / female - irina, male - ruslan", VoiceSpeech.modelFor("claude").equals("irina") && VoiceSpeech.modelFor("female").equals("irina") && VoiceSpeech.modelFor("male").equals("ruslan"));
		boolean inRange = true;
		boolean stable = true;
		final Set<Long> tempos = new HashSet<>();
		final Set<Long> pitches = new HashSet<>();
		for (int i = 0; i < 300; i++)
		{
			final String name = ((i % 2) == 0 ? "Боец" : "Hunter") + i;
			final double[] male = VoiceSpeech.voiceParams("male", name);
			final double[] female = VoiceSpeech.voiceParams("female", name);
			inRange &= (male[0] >= 0.92) && (male[0] <= 1.04) && (male[1] >= 0.94) && (male[1] <= 1.065);
			inRange &= (female[0] == male[0]) && (Math.abs(female[1] - male[1] - 0.03) < 1e-9);
			stable &= java.util.Arrays.equals(male, VoiceSpeech.voiceParams("male", name)) && java.util.Arrays.equals(female, VoiceSpeech.voiceParams("female", name.toUpperCase(Locale.ROOT)));
			tempos.add(Math.round(male[0] * 1000));
			pitches.add(Math.round(male[1] * 1000));
		}
		check("300 names: tempo 0.92-1.04, pitch 0.94-1.065, female +0.03", inRange);
		check("the same name always gives the same voice (case-insensitive)", stable);
		check("names differ: at least 60 tempos and 60 pitches of 300 (" + tempos.size() + " / " + pitches.size() + ")", (tempos.size() >= 60) && (pitches.size() >= 60));
		check("FNV of a fixed name is fixed (from one run to the next)", VoiceSpeech.fnv("claude") == VoiceSpeech.fnv("claude") && (VoiceSpeech.fnv("claude") != VoiceSpeech.fnv("Claude")));
	}

	private static void resample()
	{
		System.out.println("== resampling");
		final short[] flat = new short[22050];
		java.util.Arrays.fill(flat, (short) 1234);
		final short[] down = VoiceSpeech.resample(flat, 22050, 16000);
		check("22050 -> 16000: 1 s stays 1 s", down.length == 16000);
		boolean same = true;
		for (short s : down)
		{
			same &= (s == 1234);
		}
		check("a constant stays constant", same);
		final short[] ramp = { 0, 100, 200, 300 };
		final short[] up = VoiceSpeech.resample(ramp, 1, 2);
		check("1 -> 2: linear in between (0 50 100 150 200 ...)", (up.length == 8) && (up[1] == 50) && (up[3] == 150));
		check("samples / bytes round trip", java.util.Arrays.equals(VoiceSpeech.samples(VoiceSpeech.bytes(new short[] { -2, 32767, -32768, 5 })), new short[] { -2, 32767, -32768, 5 }));
	}

	private static void sources(Path root) throws IOException
	{
		System.out.println("== sources: the voice is never written to disk");
		final StringBuilder all = new StringBuilder();
		final Map<String, String> byFile = new java.util.TreeMap<>();
		try (var files = Files.list(root.resolve("src").resolve("voice")))
		{
			for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList())
			{
				final String source = Files.readString(file, StandardCharsets.UTF_8);
				byFile.put(file.getFileName().toString(), source);
				all.append(source);
			}
		}
		final String text = all.toString();
		check("no AudioSystem.write, FileOutputStream, Files.write (bytes), createTempFile", !text.contains("AudioSystem.write") && !text.contains("FileOutputStream") && !text.contains("Files.write(") && !text.contains("createTempFile"));
		check("exactly one Files.writeString: voice.ini", (count(text, "Files.writeString(") == 1) && text.contains("Files.writeString(ini, full"));
		final String diag = byFile.getOrDefault("VoiceDiag.java", "");
		check("the only other writer: the journal (Files.newBufferedWriter twice, both in VoiceDiag)", (count(text, "Files.newBufferedWriter(") == 2) && (count(diag, "Files.newBufferedWriter(") == 2) && (count(text, "FileChannel.open(") == 1) && diag.contains("FileChannel.open(dir.resolve(LOCK_FILE)"));
		check("whisper-server output kept in memory only (no redirectOutput to a file)", !text.contains("redirectOutput(") && !text.contains("Redirect.to(") && !text.contains("Redirect.appendTo("));
		check("no global hook (SetWindowsHookEx)", !text.contains("SetWindowsHookEx"));
		// Every line that reaches the journal: note(...), VoiceDiag.log(...) and the engines' log consumers.
		final Pattern words = Pattern.compile("\\b(text|phrase|heard)\\b|\\.text\\(\\)|\\.lines\\(\\)");
		final List<String> leaks = new ArrayList<>();
		int journaled = 0;
		for (Map.Entry<String, String> file : byFile.entrySet())
		{
			for (String row : file.getValue().split("\r?\n"))
			{
				final String code = row.trim();
				if (!(code.startsWith("note(") || code.startsWith("VoiceDiag.log(") || code.startsWith("_log.accept(")))
				{
					continue;
				}
				journaled++;
				final String bare = code.replace("text.length()", "").replace("phrase.trim().length()", "").replaceAll("\"[^\"]*\"", "\"\"");
				if (words.matcher(bare).find())
				{
					leaks.add(file.getKey() + ": " + code);
				}
			}
		}
		check("journal lines (" + journaled + ") carry no recognized text or companion line, only its length " + leaks, (journaled >= 25) && leaks.isEmpty());
		check("the speech itself goes to the screen only: print(\"Вы: \" + text), print(line.speaker() ...)", text.contains("print(\"Вы: \" + text);") && text.contains("print(line.speaker() + \": \" + line.text());"));
		check("two keys polled (WhisperKey only when on), the phrase keeps the mode of its key, a refusal's tell printed as it is", text.contains("down[0] = _win.down(_cfg.keyCode);") && text.contains("down[1] = (_cfg.whisperKeyCode >= 0) && _win.down(_cfg.whisperKeyCode);") && text.contains("mode = VoiceDiag.modeOf(change - 1);") && text.contains("recognize(pcm, phraseMode)") && text.contains("send(text, mode);") && text.contains("print(said.tell().isEmpty() ? (\"сервер не принял: \" + said.why()) : said.tell());"));
		check("a stopped whisper-server's output is cut off the journal (OUTPUT_MARK)", text.contains("OUTPUT_MARK + String.join(\" | \", _tail)") && diag.contains("event.indexOf(VoiceNet.OUTPUT_MARK)"));
	}

	private static int count(String text, String part)
	{
		int n = 0;
		for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1))
		{
			n++;
		}
		return n;
	}

	private static void win32()
	{
		System.out.println("== user32 through java.lang.foreign");
		final VoiceHelper.Win32 win = new VoiceHelper.Win32();
		win.down(0x04);
		check("GetAsyncKeyState answers, GetForegroundWindow + GetWindowThreadProcessId give a pid >= 0", win.foregroundPid() >= 0);
	}

	private static void diag(Path work) throws Exception
	{
		System.out.println("== diagnostics: rights, one helper at a time, journal, the key outside the game");
		final List<String> yes = VoiceDiag.rightsLines(true);
		check("rights: one line 'права администратора: есть'", (yes.size() == 1) && yes.get(0).equals("права администратора: есть"));
		final List<String> no = VoiceDiag.rightsLines(false);
		final String warning = String.join("\n", no);
		check("no rights: a warning of 3+ lines - the game runs as administrator, the key is not seen, close and run start_voice.bat, answer Yes", (no.size() >= 3) && no.get(0).equals("права администратора: НЕТ") && warning.contains("L2.exe") && warning.contains("от администратора") && warning.contains("кнопку") && warning.contains("Закройте это окно") && warning.contains("start_voice.bat") && warning.contains("«Да»"));
		check("rights unknown: one line that says so", (VoiceDiag.rightsLines(null).size() == 1) && VoiceDiag.rightsLines(null).get(0).startsWith("права администратора: не удалось узнать"));
		final Boolean admin = VoiceDiag.isAdmin();
		check("shell32!IsUserAnAdmin answers through java.lang.foreign (here: " + admin + ")", admin != null);

		final Path lockDir = work.resolve("diag").resolve("tmp");
		try (VoiceDiag.Instance first = VoiceDiag.Instance.acquire(lockDir))
		{
			check("the first helper takes voice\\tmp\\helper.lock", (first != null) && Files.exists(lockDir.resolve(VoiceDiag.LOCK_FILE)));
			check("a second one in the same folder does not get it", VoiceDiag.Instance.acquire(lockDir) == null);
		}
		try (VoiceDiag.Instance again = VoiceDiag.Instance.acquire(lockDir))
		{
			check("the first one gone - the lock is free again", again != null);
		}
		check("exit code of a second helper is 3, its line says 'помощник уже запущен'", (VoiceDiag.EXIT_ALREADY_RUNNING == 3) && VoiceDiag.ALREADY_RUNNING.startsWith("помощник уже запущен"));

		final Path logs = work.resolve("diag").resolve("logs");
		Files.createDirectories(logs);
		final Path file = logs.resolve(VoiceDiag.JOURNAL_FILE);
		final Path old = logs.resolve(VoiceDiag.JOURNAL_OLD_FILE);
		check("journal limit ~1 MB, files helper.log / helper.1.log", (VoiceDiag.JOURNAL_LIMIT_BYTES == 1_048_576) && VoiceDiag.JOURNAL_FILE.equals("helper.log") && VoiceDiag.JOURNAL_OLD_FILE.equals("helper.1.log"));
		final java.time.LocalDateTime when = java.time.LocalDateTime.of(2026, 12, 9, 23, 5, 7);
		Files.writeString(file, "a".repeat(101));
		Files.writeString(old, "older");
		try (VoiceDiag.Journal journal = new VoiceDiag.Journal(logs, 100, true))
		{
			check("over the limit at start: the journal becomes helper.1.log (the older one replaced), a new one begins", Files.readString(old).equals("a".repeat(101)) && (Files.size(file) == 0));
			check("write returns null when written", journal.write("старт", when) == null);
		}
		check("a line: time stamp, two spaces, the event, CRLF", Files.readString(file, StandardCharsets.UTF_8).equals("2026-12-09 23:05:07  старт\r\n"));
		try (VoiceDiag.Journal journal = new VoiceDiag.Journal(logs, 1000, true))
		{
			journal.write("второе\r\nсобытие", when);
		}
		check("under the limit: appended; a line break inside an event becomes a space; helper.1.log untouched", Files.readString(file, StandardCharsets.UTF_8).equals("2026-12-09 23:05:07  старт\r\n2026-12-09 23:05:07  второе событие\r\n") && Files.readString(old).equals("a".repeat(101)));
		try (VoiceDiag.Journal journal = new VoiceDiag.Journal(logs, 200, true))
		{
			for (int i = 0; i < 20; i++)
			{
				journal.write("событие " + i, when);
			}
		}
		final String now = Files.readString(file, StandardCharsets.UTF_8);
		check("during the run too: over the limit it starts anew (" + Files.size(file) + " bytes, limit 200)", (Files.size(file) <= 240) && now.contains("событие 19") && !now.contains("старт") && Files.readString(old, StandardCharsets.UTF_8).contains("событие"));
		Files.writeString(file, "b".repeat(300));
		try (VoiceDiag.Journal journal = new VoiceDiag.Journal(logs, 100, false))
		{
			journal.write("второй", when);
		}
		check("the journal of a second helper (no rotation) only appends", Files.readString(file, StandardCharsets.UTF_8).equals("b".repeat(300) + "2026-12-09 23:05:07  второй\r\n"));
		check("the output of a stopped whisper-server is cut off the journal line", VoiceDiag.journalSafe("whisper-server остановился (код 1)" + VoiceNet.OUTPUT_MARK + "привет мир | x").equals("whisper-server остановился (код 1)") && VoiceDiag.journalSafe("сервер снова на связи").equals("сервер снова на связи"));

		final VoiceDiag.Throttle throttle = new VoiceDiag.Throttle(VoiceDiag.KEY_HINT_EVERY_MS);
		check("'key outside the game' at most once in 30 s: 0 yes, 29.999 s no, 30 s yes, 30.001 s no", (VoiceDiag.KEY_HINT_EVERY_MS == 30_000) && throttle.due(1000) && !throttle.due(30_999) && throttle.due(31_000) && !throttle.due(31_001));
		final VoiceHelper.Config cfg = VoiceHelper.config(VoiceHelper.parseIni(""));
		check("GameProcess l2 matches L2.exe of the client (any case, full path)", VoiceDiag.isGame(cfg.games, "C:\\Games\\Lineage II\\system\\L2.exe") && VoiceDiag.isGame(cfg.games, "l2.EXE") && VoiceDiag.isGame(cfg.games, "L2"));
		check("GameProcess = L2.exe in voice.ini is the same as l2", VoiceHelper.config(VoiceHelper.parseIni("GameProcess = L2.exe\r\n")).games.equals(cfg.games) && VoiceDiag.isGame(VoiceHelper.config(VoiceHelper.parseIni("GameProcess = L2.exe\r\n")).games, "c:\\l2\\system\\l2.exe"));
		check("not the game: notepad, l2walker, no window (\"\"), unknown program (null)", !VoiceDiag.isGame(cfg.games, "C:\\Windows\\notepad.exe") && !VoiceDiag.isGame(cfg.games, "C:\\x\\l2walker.exe") && !VoiceDiag.isGame(cfg.games, "") && !VoiceDiag.isGame(cfg.games, null));
		check("GameProcess empty - any window, even an unknown one", VoiceDiag.isGame(Set.of(), null) && VoiceDiag.isGame(Set.of(), ""));
		check("the line names the program, or 'недоступно', or no window", VoiceDiag.notGameLine("C:\\Windows\\notepad.exe").startsWith("кнопка нажата, но активно окно notepad") && VoiceDiag.notGameLine(null).startsWith("кнопка нажата, но активно окно недоступно") && VoiceDiag.notGameLine("").equals("кнопка нажата, но активного окна нет"));
		final String self = VoiceDiag.program(ProcessHandle.current().pid());
		check("program of a pid: this java (" + self + "), \"\" for pid 0", (self != null) && VoiceHelper.exeName(self).equals("java") && VoiceDiag.program(0).isEmpty());
	}

	private static void voiceConfigs(Path root) throws IOException
	{
		System.out.println("== voice configs on disk (after step 25)");
		for (String name : new String[] { "irina", "ruslan" })
		{
			final Path config = root.resolve("voice").resolve("voices").resolve("ru_RU-" + name + "-medium.onnx.json");
			final Map<String, Object> map = VoiceNet.asMap(VoiceNet.parseJson(Files.readString(config, StandardCharsets.UTF_8)));
			final Map<String, Object> phonemes = VoiceNet.asMap(map.get("phoneme_id_map"));
			final long bad = phonemes.keySet().stream().filter(k -> k.codePointCount(0, k.length()) != 1).count();
			check(name + ": phoneme_id_map has " + phonemes.size() + " keys, none longer than one character (" + bad + ")", (phonemes.size() > 100) && (bad == 0));
			final VoiceSpeech speech = new VoiceSpeech(root.resolve("voice\\piper\\piper.exe"), root.resolve("voice\\piper\\espeak-ng-data"), root.resolve("voice\\voices"), s -> {});
			check(name + ": audio.sample_rate 22050", speech.sampleRate(name) == 22050);
		}
	}

	private static String sha256(Path file) throws Exception
	{
		final MessageDigest digest = MessageDigest.getInstance("SHA-256");
		try (InputStream in = Files.newInputStream(file))
		{
			final byte[] buffer = new byte[1 << 20];
			int n;
			while ((n = in.read(buffer)) > 0)
			{
				digest.update(buffer, 0, n);
			}
		}
		return HexFormat.of().withUpperCase().formatHex(digest.digest());
	}

	private static void stepHashes(Path root) throws Exception
	{
		System.out.println("== step 25: reference SHA-256 = the files on disk");
		final String step = Files.readString(root.resolve("setup").resolve("25_voice.ps1"), StandardCharsets.UTF_8);
		final Matcher m = Pattern.compile("(?m)^\\s*@\\{\\s*Path\\s*=\\s*'([^']+)'\\s*;\\s*Sha256\\s*=\\s*'([0-9A-Fa-f]{64})'").matcher(step);
		int found = 0;
		while (m.find())
		{
			found++;
			final Path file = root.resolve("voice").resolve(m.group(1));
			final String actual = Files.exists(file) ? sha256(file) : "missing";
			check("step 25: " + m.group(1) + " = " + m.group(2).substring(0, 12) + "... (disk " + actual.substring(0, Math.min(12, actual.length())) + "...)", actual.equalsIgnoreCase(m.group(2)));
		}
		check("step 25 names 5 reference hashes (" + found + ")", found == 5);
		check("step 25 does not check the .onnx.json files by hash", !Pattern.compile("Path\\s*=\\s*'[^']*\\.onnx\\.json'").matcher(step).find());
	}

	private static int freePort() throws IOException
	{
		try (ServerSocket socket = new ServerSocket())
		{
			socket.bind(new InetSocketAddress("127.0.0.1", 0));
			return socket.getLocalPort();
		}
	}

	private static void engines(Path root) throws Exception
	{
		System.out.println("== engines end to end: piper -> 16 kHz -> whisper-server");
		final Path voice = root.resolve("voice");
		final VoiceSpeech speech = new VoiceSpeech(voice.resolve("piper\\piper.exe"), voice.resolve("piper\\espeak-ng-data"), voice.resolve("voices"), s -> {});
		final byte[] pcm = speech.synth("Привет, Клод, иди за мной.", "irina", 1.0);
		final int rate = speech.sampleRate("irina");
		final double seconds = pcm.length / (2.0 * rate);
		check(String.format(Locale.ROOT, "piper (raw stdout) gave %.2f s of speech", seconds), (seconds > 0.8) && (seconds < 8));
		final byte[] male = speech.synth("Иду за тобой.", "ruslan", 1.05);
		check("piper with the male voice and length_scale 1.05", male.length > rate);
		// ADR-0096: the loaded voice stays: the next line starts at once and comes whole.
		final long asked = System.currentTimeMillis();
		final byte[] again = speech.synth("Привет, Клод, иди за мной.", "irina", 1.0);
		final long took = System.currentTimeMillis() - asked;
		check("the same voice again: " + took + " ms, whole (" + again.length + " bytes, before " + pcm.length + ")", (took < 1500) && (Math.abs(again.length - pcm.length) < (pcm.length / 4)));
		final byte[] two = speech.synth("Привет, Клод, иди за мной. Привет, Клод, иди за мной.", "irina", 1.0);
		check("two sentences - both came (" + two.length + " bytes)", two.length > (pcm.length * 1.6));
		speech.stop();
		check("after a stop the voice loads again", speech.synth("Иду.", "irina", 1.0).length > 4000);
		speech.stop();
		final short[] at16 = VoiceSpeech.resample(VoiceSpeech.samples(pcm), rate, 16000);
		final byte[] wav = VoiceSpeech.wav(VoiceSpeech.bytes(at16), 16000);
		final int port = freePort();
		final List<String> log = new CopyOnWriteArrayList<>();
		final VoiceNet.Whisper whisper = new VoiceNet.Whisper(voice.resolve("whisper\\Release\\whisper-server.exe"), voice.resolve("whisper\\ggml-small.bin"), "ru", 4, port, log::add);
		try
		{
			whisper.start();
			final long deadline = System.currentTimeMillis() + 180_000;
			while (!whisper.ready() && (System.currentTimeMillis() < deadline))
			{
				Thread.sleep(250);
			}
			check("whisper-server is up on port " + port + " (log: " + log + ")", whisper.ready());
			// ADR-0096: only an orphan is a leftover; a copy of an exe started through a shell that has ended is one.
			check("a recogniser with a living parent is not a leftover", (VoiceEngine.clearLeftovers(whisper.process().info().command().map(Path::of).orElseThrow()) == 0) && whisper.process().isAlive());
			final Path own = Files.createTempDirectory("l2voice").resolve("ping.exe");
			Files.copy(Path.of(System.getenv("SystemRoot"), "System32", "PING.EXE"), own);
			new ProcessBuilder("cmd", "/c", "start", "/b", "\"\"", own.toString(), "-n", "30", "127.0.0.1").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor(10, TimeUnit.SECONDS);
			Thread.sleep(500);
			final int left = VoiceEngine.clearLeftovers(own);
			Thread.sleep(300);
			check("an orphan of this exe is stopped (" + left + ")", (left == 1) && (VoiceEngine.clearLeftovers(own) == 0));
			Files.deleteIfExists(own);
			Files.deleteIfExists(own.getParent());
			final long heardAt = System.currentTimeMillis();
			final String text = whisper.transcribe(wav, "ru", VoiceHelper.BUILTIN_HINT);
			System.out.println("     recognized in " + (System.currentTimeMillis() - heardAt) + " ms");
			// Lower case, and ё as е (whisper writes "Привёт" now and then).
			final String lower = text.toLowerCase(Locale.ROOT).replace('ё', 'е');
			System.out.println("     recognized: " + VoiceNet.clean(text));
			check("recognized text has 'привет' and 'мной' (case-insensitive, ё = е)", lower.contains("привет") && lower.contains("мной"));
			check("and passes the filter", !VoiceNet.junk(text));
			final byte[] quiet = VoiceSpeech.wav(new byte[32000], 16000);
			final String silence = VoiceNet.clean(whisper.transcribe(quiet, "ru", VoiceHelper.BUILTIN_HINT));
			System.out.println("     1 s of silence: '" + silence + "'");
			check("1 s of silence is not sent (filtered)", VoiceNet.junk(silence));
		}
		finally
		{
			final Process process = whisper.process();
			whisper.stop();
			check("whisper-server stopped with the helper", (process == null) || process.waitFor(5, TimeUnit.SECONDS));
			check("its port is free again", !whisper.portBusy());
		}
	}

	private static void testMode(Path work) throws Exception
	{
		System.out.println("== helper in test mode against a stub server");
		final Path root = work.resolve("root");
		Files.createDirectories(root.resolve("voice"));
		final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		final int port = server.getAddress().getPort();
		final Path ini = root.resolve("voice").resolve("voice.ini");
		final Path journal = root.resolve("voice").resolve("logs").resolve(VoiceDiag.JOURNAL_FILE);
		Files.writeString(ini, "Server = http://127.0.0.1:" + port + "/\r\nSettleMs = 500\r\n", StandardCharsets.UTF_8);
		final List<String> said = new CopyOnWriteArrayList<>();
		final List<String> heardAfter = new CopyOnWriteArrayList<>();
		final AtomicInteger hints = new AtomicInteger();
		final AtomicInteger at7 = new AtomicInteger();
		server.createContext("/api/voice/hint", exchange ->
		{
			hints.incrementAndGet();
			answer(exchange, "{\"hint\":\"Тестовая подсказка, Глудио\"}");
		});
		server.createContext("/api/voice/say", exchange ->
		{
			final String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			final String query = exchange.getRequestURI().getQuery();
			said.add(exchange.getRequestMethod() + "|" + exchange.getRequestHeaders().getFirst("X-AiMap") + "|" + exchange.getRequestHeaders().getFirst("Content-Type") + "|" + query + "|" + body);
			answer(exchange, "mode=whisper".equals(query) ? "{\"ok\":false,\"why\":\"Чтобы шепнуть, укажите имя\",\"tell\":\"Чтобы шепнуть, укажите имя\"}" : "{\"ok\":false,\"why\":\"спутник не на службе\"}");
		});
		server.createContext("/api/voice/heard", exchange ->
		{
			final String query = exchange.getRequestURI().getQuery();
			final String after = ((query != null) && query.startsWith("after=")) ? query.substring(6) : "?";
			heardAfter.add(after);
			final String reply;
			if (heardAfter.size() == 1)
			{
				reply = "{\"last\":5,\"lines\":[{\"id\":4,\"speaker\":\"Old\",\"voice\":\"male\",\"text\":\"старое\"},{\"id\":5,\"speaker\":\"Old\",\"voice\":\"male\",\"text\":\"старое\"}]}";
			}
			else if (after.equals("5"))
			{
				reply = "{\"last\":7,\"lines\":[{\"id\":6,\"speaker\":\"Claude\",\"voice\":\"claude\",\"text\":\"Иду.\"},{\"id\":7,\"speaker\":\"Claude\",\"voice\":\"claude\",\"text\":\"Держись рядом.\"}]}";
			}
			else if (after.equals("7"))
			{
				reply = (at7.incrementAndGet() < 4) ? "{\"last\":7,\"lines\":[]}" : "{\"last\":1,\"lines\":[{\"id\":1,\"speaker\":\"Old\",\"voice\":\"male\",\"text\":\"после рестарта старое\"}]}";
			}
			else if (after.equals("1"))
			{
				reply = "{\"last\":2,\"lines\":[{\"id\":2,\"speaker\":\"Борис\",\"voice\":\"male\",\"text\":\"Привет.\"}]}";
			}
			else
			{
				reply = "{\"last\":2,\"lines\":[]}";
			}
			answer(exchange, reply);
		});
		server.start();
		final List<String> output = new ArrayList<>();
		int code;
		int sentByHelper;
		VoiceNet.Said whisperSaid;
		VoiceNet.Said generalSaid;
		try
		{
			final Path java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
			final ProcessBuilder builder = new ProcessBuilder(java.toString(), "--enable-native-access=ALL-UNNAMED", "-Dstdout.encoding=UTF-8", "-cp", System.getProperty("java.class.path"), "VoiceHelper", root.toString(), "--test-seconds", "6");
			builder.redirectErrorStream(true);
			final Process helper = builder.start();
			try (OutputStream in = helper.getOutputStream())
			{
				in.write("  Клод, иди за мной  \n".getBytes(StandardCharsets.UTF_8));
			}
			secondHelper(root, journal);
			for (String row : new String(helper.getInputStream().readAllBytes(), StandardCharsets.UTF_8).split("\r?\n"))
			{
				output.add(row);
				System.out.println("     helper> " + row);
			}
			code = helper.waitFor(30, TimeUnit.SECONDS) ? helper.exitValue() : -1;
			sentByHelper = said.size();
			final VoiceNet.ServerLink link = new VoiceNet.ServerLink("http://127.0.0.1:" + port + "/");
			whisperSaid = link.say("Орард, привет", VoiceNet.MODE_WHISPER);
			generalSaid = link.say("привет", VoiceNet.MODE_GENERAL);
		}
		finally
		{
			server.stop(0);
		}
		check("the helper exits 0 after the test time", code == 0);
		check("hint asked and printed", (hints.get() >= 1) && output.contains("подсказка: Тестовая подсказка, Глудио"));
		check("one phrase sent: POST, X-AiMap 1, text/plain utf-8, ?mode=general (test mode = the wheel), body trimmed (" + said + ")", (sentByHelper == 1) && said.get(0).equals("POST|1|text/plain; charset=utf-8|mode=general|Клод, иди за мной"));
		check("the client: say(.., whisper) - ?mode=whisper, the body as is (" + said + ")", (said.size() == 3) && said.get(1).equals("POST|1|text/plain; charset=utf-8|mode=whisper|Орард, привет") && said.get(2).endsWith("|mode=general|привет"));
		check("the client: a refusal's \"tell\" read (whisper), \"\" without it (general)", !whisperSaid.ok() && whisperSaid.tell().equals("Чтобы шепнуть, укажите имя") && whisperSaid.why().equals("Чтобы шепнуть, укажите имя") && generalSaid.tell().isEmpty() && generalSaid.why().equals("спутник не на службе"));
		check("the refusal reason printed", output.contains("сервер не принял: спутник не на службе"));
		check("the first answer's old lines not read", output.stream().noneMatch(r -> r.startsWith("Old:")));
		check("Claude's two lines joined: 'Claude: Иду. Держись рядом.' once", output.stream().filter(r -> r.equals("Claude: Иду. Держись рядом.")).count() == 1);
		check("server restart: the old line not read, the new one read once", output.stream().filter(r -> r.equals("Борис: Привет.")).count() == 1);
		check("heard asked with after=0, 5, 7, 1, 2 in that order", String.join(",", heardAfter).matches("0,5,(7,)+1,(2,?)*"));
		check("the server stub never seen as down", output.stream().noneMatch(r -> r.startsWith("сервер не отвечает")));
		final Map<String, String> written = VoiceHelper.parseIni(Files.readString(ini, StandardCharsets.UTF_8));
		check("voice.ini completed on disk: 12 settings (WhisperKey NumpadAdd), the user's Server and SettleMs kept", (written.size() == 12) && written.get("SettleMs").equals("500") && written.get("Server").endsWith(":" + port + "/") && written.get("WhisperKey").equals("NumpadAdd"));
		final String rights = VoiceDiag.rightsLines(VoiceDiag.isAdmin()).get(0);
		check("the rights printed at start: '" + rights + "' (no elevation needed in test mode)", output.contains(rights));
		final String log = Files.exists(journal) ? Files.readString(journal, StandardCharsets.UTF_8) : "";
		System.out.println("     journal:\n" + log.replaceAll("(?m)^", "     | ").stripTrailing());
		check("journal: start, rights, settings with both keys, 'распознано, символов: 17', the mode and the server's answer, the second helper, stop", log.contains("старт (проверка, 6 с)") && log.contains(rights) && log.contains("Голосовой помощник: сервер http://127.0.0.1:" + port + ", кнопки: общий чат MouseMiddle, личка NumpadAdd, окно: l2") && log.contains("распознано, символов: 17") && log.contains("отправлено (general): сервер не принял: спутник не на службе") && log.contains("второй помощник не запущен") && log.trim().endsWith("стоп"));
		check("screen: the start line names both keys", output.stream().anyMatch(r -> r.contains("кнопки: общий чат MouseMiddle, личка NumpadAdd")));
		check("journal holds no words: neither the phrase sent nor the companions' lines", !log.contains("Клод") && !log.contains("иди за мной") && !log.contains("Иду") && !log.contains("Держись") && !log.contains("Привет") && !log.contains("старое"));

		// Server gone: the helper says so and keeps going.
		Files.writeString(ini, "Server = http://127.0.0.1:" + freePort() + "\r\n", StandardCharsets.UTF_8);
		final ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "--enable-native-access=ALL-UNNAMED", "-Dstdout.encoding=UTF-8", "-cp", System.getProperty("java.class.path"), "VoiceHelper", root.toString(), "--test-seconds", "4");
		builder.redirectErrorStream(true);
		final Process helper = builder.start();
		try (OutputStream in = helper.getOutputStream())
		{
			in.write("алло\n".getBytes(StandardCharsets.UTF_8));
		}
		final String text = new String(helper.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		final boolean ended = helper.waitFor(30, TimeUnit.SECONDS);
		check("no server: built-in hint, 'фраза не отправлена', 'сервер не отвечает' once, exit 0", ended && (helper.exitValue() == 0) && text.contains("подсказка: " + VoiceHelper.BUILTIN_HINT) && text.contains("фраза не отправлена") && (count(text, "сервер не отвечает") == 1));
		final String after = Files.readString(journal, StandardCharsets.UTF_8);
		check("the journal goes on in the next run: 'распознано, символов: 4', 'фраза не отправлена', no 'алло'", after.startsWith(log) && after.substring(log.length()).contains("распознано, символов: 4") && after.substring(log.length()).contains("фраза не отправлена") && !after.contains("алло"));
	}

	/** A second helper in the same folder while the first one runs: it says so and exits with code 3, the first one goes on. */
	private static void secondHelper(Path root, Path journal) throws Exception
	{
		final long deadline = System.currentTimeMillis() + 20_000;
		while ((!Files.exists(journal) || !Files.readString(journal, StandardCharsets.UTF_8).contains("старт")) && (System.currentTimeMillis() < deadline))
		{
			Thread.sleep(100);
		}
		final ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(), "--enable-native-access=ALL-UNNAMED", "-Dstdout.encoding=UTF-8", "-cp", System.getProperty("java.class.path"), "VoiceHelper", root.toString(), "--test-seconds", "1");
		builder.redirectErrorStream(true);
		final Process second = builder.start();
		second.getOutputStream().close();
		final String text = new String(second.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		for (String row : text.split("\r?\n"))
		{
			System.out.println("     second> " + row);
		}
		final boolean ended = second.waitFor(30, TimeUnit.SECONDS);
		check("a second helper next to the first: 'помощник уже запущен', exit code 3, nothing else done", ended && (second.exitValue() == VoiceDiag.EXIT_ALREADY_RUNNING) && text.startsWith(VoiceDiag.ALREADY_RUNNING) && !text.contains("подсказка"));
	}

	private static void answer(HttpExchange exchange, String json) throws IOException
	{
		final byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		exchange.sendResponseHeaders(200, bytes.length);
		try (OutputStream out = exchange.getResponseBody())
		{
			out.write(bytes);
		}
	}
}
