/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143: the agent of tools\hotswap - loaded into a running JVM, it replaces the bodies of the methods of the named classes with
 * freshly compiled ones (java.lang.instrument). Only the JDK; no class of the server or of the module is named here.
 */
import java.io.IOException;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Arguments (one string, parts divided by "|"): the folder of the compiled classes, the report file, the package prefix
 * ("org.l2jmobius.gameserver.aibots."), the simple names of the classes divided by "," ("AiHunt,AiDungeonLabDrive"; "ALL" - every
 * loaded class of the package whose compiled bytes exist). A nested class goes with its outer one ("AiHunt$Pick").
 * <p>
 * The JVM replaces method bodies only: a class with a new, removed or changed method, field or parent is refused by it
 * ("needs a rebuild") and stays as it was. Each class is replaced on its own, so one refusal does not stop the others.
 */
public final class HotSwapAgent
{
	private HotSwapAgent()
	{
	}

	public static void agentmain(String args, Instrumentation inst)
	{
		final String[] a = (args == null ? "" : args).split("\\|");
		final List<String> report = new ArrayList<>();
		Path out = null;
		try
		{
			if (a.length < 4)
			{
				throw new IllegalArgumentException("arguments: classes folder|report file|package prefix|names");
			}
			final Path classes = Path.of(a[0]);
			out = Path.of(a[1]);
			final String prefix = a[2];
			final Set<String> names = new HashSet<>(Arrays.asList(a[3].split(",")));
			final boolean all = names.contains("ALL"); // Not "*": the java launcher of Windows expands a star into file names.
			if (!inst.isRedefineClassesSupported())
			{
				throw new IllegalStateException("this JVM does not replace classes");
			}
			int swapped = 0;
			int refused = 0;
			int same = 0;
			for (Class<?> c : inst.getAllLoadedClasses())
			{
				final String name = c.getName();
				if (!name.startsWith(prefix) || c.isArray())
				{
					continue;
				}
				final String simple = name.substring(prefix.length());
				final String outer = simple.indexOf('$') < 0 ? simple : simple.substring(0, simple.indexOf('$'));
				if (!all && !names.contains(outer))
				{
					continue;
				}
				final Path file = classes.resolve(name.replace('.', '/') + ".class");
				if (!Files.isRegularFile(file))
				{
					if (!all)
					{
						report.add("MISSING " + simple + ": no compiled file");
						refused++;
					}
					continue;
				}
				try
				{
					inst.redefineClasses(new ClassDefinition(c, Files.readAllBytes(file)));
					report.add("SWAPPED " + simple);
					swapped++;
				}
				catch (UnsupportedOperationException e)
				{
					report.add("REFUSED " + simple + ": its shape changed (a method, a field or a parent) - needs a rebuild and a restart");
					refused++;
				}
				catch (Throwable e)
				{
					report.add("REFUSED " + simple + ": " + e);
					refused++;
				}
			}
			if (!all)
			{
				for (String n : names)
				{
					final String full = prefix + n;
					boolean loaded = false;
					for (Class<?> c : inst.getAllLoadedClasses())
					{
						loaded |= c.getName().equals(full);
					}
					if (!loaded)
					{
						report.add("NOT LOADED " + n + ": the server has not used this class yet - nothing to replace");
						same++;
					}
				}
			}
			report.add("HOTSWAP DONE swapped=" + swapped + " refused=" + refused + " notLoaded=" + same);
		}
		catch (Throwable e)
		{
			report.add("HOTSWAP FAILED: " + e);
		}
		if (out != null)
		{
			try
			{
				Files.write(out, report, StandardCharsets.UTF_8);
			}
			catch (IOException e)
			{
				System.err.println("HotSwapAgent: cannot write the report: " + e);
			}
		}
	}
}
