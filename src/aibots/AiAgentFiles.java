/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0095 (owner quiz 21.12: "reading the sources"): what the cloud agent may read - the scripts of the quests and monsters, the datapack, the
 * knowledge base, the core and the module. Read only, only these folders, only text; no settings and no secrets. No core calls.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Paths look like {@code scripts/quests/Q00212_TrialOfDuty/Q00212_TrialOfDuty.java}: the first word is a root of {@link #ROOTS}. The real path
 * (links resolved) must stay inside the real root. The folders with settings, passwords and memories of the bots are not roots.
 */
final class AiAgentFiles
{
	/** Name -> folder, from the game server's own one; a harness puts its own here. */
	static final Map<String, Path> ROOTS = new LinkedHashMap<>();
	static
	{
		ROOTS.put("scripts", Path.of("data", "scripts"));
		ROOTS.put("stats", Path.of("data", "stats"));
		ROOTS.put("html", Path.of("data", "html"));
		ROOTS.put("spawns", Path.of("data", "spawns"));
		ROOTS.put("multisell", Path.of("data", "multisell"));
		ROOTS.put("buylists", Path.of("data", "buylists"));
		ROOTS.put("teleporters", Path.of("data", "teleporters"));
		ROOTS.put("zones", Path.of("data", "zones"));
		ROOTS.put("instances", Path.of("data", "instances"));
		ROOTS.put("kb", Path.of("data", "aibots", "kb"));
		ROOTS.put("java", Path.of("..", "..", "L2J_Mobius", "L2J_Mobius_CT_0_Interlude", "java"));
		ROOTS.put("bots", Path.of("..", "..", "src", "aibots"));
	}
	private static final List<String> TEXT = List.of(".java", ".xml", ".htm", ".html", ".json", ".txt");
	private static final long MAX_FILE = 8_000_000;
	private static final int MAX_LINES = 160;
	private static final int MAX_CHARS = 9000;
	private static final int MAX_HITS = 30;
	private static final int MAX_NAMES = 80;
	/** One search takes at most so long, ms. */
	private static final long FIND_MS = 4000;

	private AiAgentFiles()
	{
	}

	/** The real path of the agent's one, {@code null} - outside of the roots or not there. */
	static Path resolve(String path)
	{
		final String p = path == null ? "" : path.trim().replace('\\', '/').replaceAll("^/+", "");
		final int slash = p.indexOf('/');
		final Path root = ROOTS.get((slash < 0 ? p : p.substring(0, slash)).toLowerCase(Locale.ROOT));
		if (root == null)
		{
			return null;
		}
		try
		{
			final Path real = root.toRealPath();
			final Path at = slash < 0 ? real : real.resolve(p.substring(slash + 1)).toRealPath();
			return at.startsWith(real) ? at : null;
		}
		catch (IOException | IllegalArgumentException e)
		{
			return null;
		}
	}

	private static boolean text(Path f)
	{
		final String n = f.getFileName().toString().toLowerCase(Locale.ROOT);
		return TEXT.stream().anyMatch(n::endsWith);
	}

	/** The names in a folder; empty - the roots. */
	static String list(String path)
	{
		if ((path == null) || path.isBlank())
		{
			return "корни: " + String.join(", ", ROOTS.keySet());
		}
		final Path dir = resolve(path);
		if ((dir == null) || !Files.isDirectory(dir))
		{
			return "не вышло: нет папки «" + path + "» (корни: " + String.join(", ", ROOTS.keySet()) + ")";
		}
		try (Stream<Path> s = Files.list(dir))
		{
			final List<String> names = s.map(f -> f.getFileName() + (Files.isDirectory(f) ? "/" : "")).sorted().toList();
			return String.join(" ", names.subList(0, Math.min(MAX_NAMES, names.size()))) + (names.size() > MAX_NAMES ? " … ещё " + (names.size() - MAX_NAMES) : "");
		}
		catch (IOException e)
		{
			return "не вышло прочитать папку";
		}
	}

	/** The lines of a file with their numbers, {@value #MAX_LINES} from {@code from}. */
	static String read(String path, int from)
	{
		final Path f = resolve(path);
		if ((f == null) || !Files.isRegularFile(f) || !text(f))
		{
			return "не вышло: нет такого текстового файла «" + path + "»";
		}
		try
		{
			if (Files.size(f) > MAX_FILE)
			{
				return "не вышло: файл слишком большой, ищи в нём командой find";
			}
			final List<String> lines = new String(Files.readAllBytes(f), StandardCharsets.UTF_8).lines().toList();
			final int start = Math.max(1, from);
			final StringBuilder sb = new StringBuilder(path).append(", строк ").append(lines.size()).append(":\n");
			int i = start;
			for (; (i <= lines.size()) && (i < (start + MAX_LINES)) && (sb.length() < MAX_CHARS); i++)
			{
				sb.append(i).append(' ').append(AiChronicle.cut(lines.get(i - 1), 300)).append('\n');
			}
			return sb.append(i <= lines.size() ? "(дальше: read " + path + " | " + i + ")" : "(конец файла)").toString();
		}
		catch (IOException e)
		{
			return "не вышло прочитать «" + path + "»";
		}
	}

	/** The lines with the text (any case) in a folder or a file, and the files named so. */
	static String find(String what, String where)
	{
		final String q = what == null ? "" : what.trim().toLowerCase(Locale.ROOT);
		final Path at = resolve(where == null || where.isBlank() ? "scripts" : where);
		if ((q.length() < 3) || (at == null))
		{
			return q.length() < 3 ? "не вышло: ищи хотя бы три знака" : "не вышло: нет места «" + where + "» (корни: " + String.join(", ", ROOTS.keySet()) + ")";
		}
		final String root = where == null || where.isBlank() ? "scripts" : where.trim().replace('\\', '/').replaceAll("/+$", "");
		final List<String> hits = new ArrayList<>();
		final long end = System.currentTimeMillis() + FIND_MS;
		final boolean[] late = new boolean[1];
		try
		{
			Files.walkFileTree(at, new SimpleFileVisitor<>()
			{
				@Override
				public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException
				{
					if (System.currentTimeMillis() > end)
					{
						late[0] = true;
						return FileVisitResult.TERMINATE;
					}
					if (!a.isRegularFile() || !text(f) || (a.size() > MAX_FILE))
					{
						return FileVisitResult.CONTINUE;
					}
					final String shown = f.equals(at) ? root : root + "/" + at.relativize(f).toString().replace('\\', '/');
					if (f.getFileName().toString().toLowerCase(Locale.ROOT).contains(q))
					{
						hits.add(shown);
					}
					final String body = new String(Files.readAllBytes(f), StandardCharsets.UTF_8);
					if (body.toLowerCase(Locale.ROOT).contains(q))
					{
						int n = 0;
						for (String line : body.split("\n", -1))
						{
							n++;
							if ((hits.size() < MAX_HITS) && line.toLowerCase(Locale.ROOT).contains(q))
							{
								hits.add(shown + ":" + n + " " + AiChronicle.cut(line.trim(), 180));
							}
						}
					}
					return hits.size() >= MAX_HITS ? FileVisitResult.TERMINATE : FileVisitResult.CONTINUE;
				}

				@Override
				public FileVisitResult visitFileFailed(Path f, IOException e)
				{
					return FileVisitResult.CONTINUE;
				}
			});
		}
		catch (IOException e)
		{
			return "не вышло: поиск прерван";
		}
		return (hits.isEmpty() ? "не нашлось «" + what + "» в " + root : String.join("\n", hits)) + (late[0] ? "\n(искал не везде: времени не хватило - назови папку точнее)" : hits.size() >= MAX_HITS ? "\n(показано первое, уточни поиск)" : "");
	}
}
