/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * ADR-0143: tools\hotswap - attaches to the running game server (the same user, the same machine) and loads HotSwapAgent into it.
 */
import java.nio.file.Files;
import java.nio.file.Path;

import com.sun.tools.attach.VirtualMachine;
import com.sun.tools.attach.VirtualMachineDescriptor;

/** Arguments: the agent jar, the classes folder, the report file, the package prefix, the names, the word of the JVM's main class (or a pid). */
public final class HotSwap
{
	private HotSwap()
	{
	}

	public static void main(String[] args) throws Exception
	{
		if (args.length < 6)
		{
			System.out.println("HOTSWAP FAILED: arguments");
			System.exit(2);
		}
		final String who = args[5];
		String pid = who.matches("\\d+") ? who : null;
		if (pid == null)
		{
			int found = 0;
			for (VirtualMachineDescriptor d : VirtualMachine.list())
			{
				if (d.displayName().contains(who) && !d.displayName().contains("HotSwap"))
				{
					pid = d.id();
					found++;
				}
			}
			if (found != 1)
			{
				System.out.println("HOTSWAP FAILED: " + (found == 0 ? "no running JVM whose main class has \"" + who + "\" - is the server started?" : found + " JVMs match \"" + who + "\" - give the pid"));
				System.exit(1);
			}
		}
		final Path report = Path.of(args[2]);
		Files.deleteIfExists(report);
		final VirtualMachine vm = VirtualMachine.attach(pid);
		try
		{
			vm.loadAgent(Path.of(args[0]).toAbsolutePath().toString(), Path.of(args[1]).toAbsolutePath() + "|" + report.toAbsolutePath() + "|" + args[3] + "|" + args[4]);
		}
		finally
		{
			vm.detach();
		}
		if (!Files.isRegularFile(report))
		{
			System.out.println("HOTSWAP FAILED: the agent wrote no report");
			System.exit(1);
		}
		boolean ok = false;
		boolean refused = false;
		for (String line : Files.readAllLines(report))
		{
			System.out.println(line);
			ok |= line.startsWith("HOTSWAP DONE");
			refused |= line.startsWith("REFUSED") || line.startsWith("MISSING");
		}
		System.exit(ok && !refused ? 0 : 1);
	}
}
