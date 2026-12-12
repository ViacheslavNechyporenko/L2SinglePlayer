/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Companion (09.12, ADR-0037 section 6): the key of the cloud model, encrypted by Windows for the current user (DPAPI).
 * No Mobius core API here (JDK only).
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * The key of the cloud service lives in {@code %LOCALAPPDATA%\L2SinglePlayer\cloud_key.bin} (the folder - system property
 * {@code aibots.vault}, for the harness), encrypted by DPAPI of the current Windows user in a child {@code powershell}; the key and the
 * blob go through its stdin (base64), never as arguments. {@code cloud_key.url} keeps the address the key was saved for: another
 * {@code CloudUrl} - no key. Encryption fails - nothing is saved (never in plain text). The decrypted key stays in memory after the
 * first read. The key never leaves this class except to {@link AiCloud} for the request header, and is never logged.
 */
final class AiCloudKey
{
	private static final Logger LOGGER = Logger.getLogger(AiCloudKey.class.getName());
	private static final String BLOB = "cloud_key.bin";
	private static final String URL_FILE = "cloud_key.url";
	/** Seconds the child PowerShell may take. */
	private static final int TIMEOUT_SECONDS = 15;
	private static final int MAX_KEY = 512;
	/** Extra entropy of the blob (base64 of "L2SinglePlayer.cloud_key"): a plain DPAPI call of another program does not open it. */
	private static final String ENTROPY = Base64.getEncoder().encodeToString("L2SinglePlayer.cloud_key".getBytes(StandardCharsets.US_ASCII));
	/** Bumped by every save / clear: AiCloud lifts a "the key does not fit" block when it changes. */
	private static final AtomicInteger GENERATION = new AtomicInteger();
	private static String _key;
	private static String _keyUrl;
	/** Why the saved blob cannot be decrypted (until the key is saved again or cleared). */
	private static String _readError;

	private AiCloudKey()
	{
	}

	/** @return the folder of the key files, or {@code null} (no LOCALAPPDATA) */
	static Path dir()
	{
		final String forced = System.getProperty("aibots.vault");
		if ((forced != null) && !forced.isBlank())
		{
			return Path.of(forced);
		}
		final String local = System.getenv("LOCALAPPDATA");
		return (local == null) || local.isBlank() ? null : Path.of(local, "L2SinglePlayer");
	}

	static int generation()
	{
		return GENERATION.get();
	}

	/** @return the address the saved key belongs to, or {@code null} (no key saved) */
	private static String savedUrl()
	{
		final Path dir = dir();
		if ((dir == null) || !Files.isRegularFile(dir.resolve(BLOB)) || !Files.isRegularFile(dir.resolve(URL_FILE)))
		{
			return null;
		}
		try
		{
			return Files.readString(dir.resolve(URL_FILE), StandardCharsets.UTF_8).trim();
		}
		catch (IOException e)
		{
			return null;
		}
	}

	/** @return {@code null} when a key is saved for this address (not decrypted yet - cheap), else the reason in Russian */
	static synchronized String state(String url)
	{
		final String saved = savedUrl();
		if (saved == null)
		{
			return "ключ не задан";
		}
		if (!saved.equals(url))
		{
			return "ключ сохранён для другого адреса (" + saved + ")";
		}
		return _readError == null ? null : "ключ не читается: " + _readError;
	}

	/** @return the decrypted key for this address (cached after the first read), or {@code null} - see {@link #state(String)} */
	static synchronized String read(String url)
	{
		if ((_key != null) && url.equals(_keyUrl))
		{
			return _key;
		}
		if (state(url) != null)
		{
			return null;
		}
		try
		{
			final byte[] blob = Files.readAllBytes(dir().resolve(BLOB));
			final String plain = dpapi(false, Base64.getEncoder().encodeToString(blob));
			if (plain == null)
			{
				_readError = "Windows не расшифровал файл (другой пользователь или сбой PowerShell)";
				LOGGER.warning("AiCloudKey: the saved key cannot be decrypted by DPAPI - save the key again.");
				return null;
			}
			_key = new String(Base64.getDecoder().decode(plain), StandardCharsets.UTF_8);
			_keyUrl = url;
			return _key;
		}
		catch (IOException | IllegalArgumentException e)
		{
			_readError = "файл ключа не читается (" + e.getClass().getSimpleName() + ")";
			return null;
		}
	}

	/** @return {@code null} when saved, else the reason in Russian (then nothing is saved) */
	static synchronized String save(String key, String url)
	{
		final String k = key == null ? "" : key.trim();
		if (k.isEmpty() || (k.length() > MAX_KEY) || !k.chars().allMatch(c -> (c > 0x20) && (c < 0x7F)))
		{
			return "ключ — одна строка латиницы без пробелов, до " + MAX_KEY + " знаков";
		}
		final Path dir = dir();
		if (dir == null)
		{
			return "нет папки LOCALAPPDATA — ключ некуда сохранить";
		}
		final String blob = dpapi(true, Base64.getEncoder().encodeToString(k.getBytes(StandardCharsets.UTF_8)));
		if (blob == null)
		{
			return "Windows не зашифровал ключ (PowerShell / DPAPI) — ключ не сохранён";
		}
		final Path blobTmp = dir.resolve(BLOB + ".tmp");
		final Path urlTmp = dir.resolve(URL_FILE + ".tmp");
		try
		{
			Files.createDirectories(dir);
			Files.write(blobTmp, Base64.getDecoder().decode(blob));
			Files.writeString(urlTmp, url, StandardCharsets.UTF_8);
			Files.move(blobTmp, dir.resolve(BLOB), StandardCopyOption.REPLACE_EXISTING);
			Files.move(urlTmp, dir.resolve(URL_FILE), StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException | IllegalArgumentException e)
		{
			try
			{
				Files.deleteIfExists(blobTmp);
				Files.deleteIfExists(urlTmp);
			}
			catch (IOException ignored)
			{
				// The temp files stay - they hold only the encrypted blob and the address.
			}
			return "файл ключа не записан (" + e.getClass().getSimpleName() + ")";
		}
		_key = k;
		_keyUrl = url;
		_readError = null;
		GENERATION.incrementAndGet();
		LOGGER.info("AiCloudKey: a cloud key saved (encrypted by DPAPI) for " + url + ".");
		return null;
	}

	/** @return {@code true} when no key file is left */
	static synchronized boolean clear()
	{
		forget();
		_readError = null;
		GENERATION.incrementAndGet();
		final Path dir = dir();
		if (dir == null)
		{
			return true;
		}
		try
		{
			Files.deleteIfExists(dir.resolve(BLOB));
			Files.deleteIfExists(dir.resolve(URL_FILE));
			return true;
		}
		catch (IOException e)
		{
			LOGGER.warning("AiCloudKey: cannot delete the key files in " + dir + ": " + e.getClass().getSimpleName());
			return false;
		}
	}

	/** Drops the decrypted copy in memory (the next read decrypts the file again). */
	static synchronized void forget()
	{
		_key = null;
		_keyUrl = null;
	}

	/**
	 * One DPAPI call (CurrentUser scope) in a child PowerShell. The script with the data comes on stdin as one line; the answer is
	 * "OK:" + base64 on stdout.
	 * @param protect encrypt (else decrypt)
	 * @param base64 the input bytes
	 * @return the output bytes in base64, or {@code null} on any failure
	 */
	private static String dpapi(boolean protect, String base64)
	{
		final String root = System.getenv("SystemRoot");
		final Path standard = root == null ? null : Path.of(root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
		final String exe = (standard != null) && Files.isRegularFile(standard) ? standard.toString() : "powershell.exe";
		final String script = "$ErrorActionPreference = 'Stop'; try { Add-Type -AssemblyName System.Security; $d = [Convert]::FromBase64String('" + base64 + "'); $e = [Convert]::FromBase64String('" + ENTROPY + "'); $r = [System.Security.Cryptography.ProtectedData]::" + (protect ? "Protect" : "Unprotect") + "($d, $e, [System.Security.Cryptography.DataProtectionScope]::CurrentUser); [Console]::Out.Write('OK:' + [Convert]::ToBase64String($r)) } catch { [Console]::Out.Write('ERR') }\n";
		Process process = null;
		try
		{
			process = new ProcessBuilder(exe, "-NoProfile", "-NonInteractive", "-Command", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start();
			final InputStream out = process.getInputStream();
			final byte[][] read = new byte[1][];
			final Thread reader = new Thread(() ->
			{
				try
				{
					read[0] = out.readAllBytes();
				}
				catch (IOException e)
				{
					read[0] = new byte[0];
				}
			}, "AiCloudKey-dpapi");
			reader.setDaemon(true);
			reader.start();
			try (OutputStream in = process.getOutputStream())
			{
				in.write(script.getBytes(StandardCharsets.US_ASCII));
			}
			if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS))
			{
				LOGGER.warning("AiCloudKey: PowerShell (DPAPI) did not finish in " + TIMEOUT_SECONDS + " s.");
				return null;
			}
			reader.join(2_000);
			final String text = read[0] == null ? "" : new String(read[0], StandardCharsets.US_ASCII);
			final int at = text.indexOf("OK:");
			if (at < 0)
			{
				return null;
			}
			final String result = text.substring(at + 3).trim();
			return result.isEmpty() ? null : result;
		}
		catch (IOException e)
		{
			LOGGER.warning("AiCloudKey: PowerShell (DPAPI) cannot start: " + e.getClass().getSimpleName());
			return null;
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			return null;
		}
		finally
		{
			if ((process != null) && process.isAlive())
			{
				process.destroyForcibly();
			}
		}
	}
}
