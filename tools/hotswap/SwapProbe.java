/*
 * ADR-0143: the self-test of tools\hotswap - a small JVM that answers with a number once a second (the "server" of the test).
 * Version 1 of the test prints 1; the run.ps1 self-test compiles the same class with another body and swaps it in.
 */
package probe;

public final class SwapProbe
{
	private SwapProbe()
	{
	}

	static int answer()
	{
		return 1;
	}

	public static void main(String[] args) throws Exception
	{
		final java.nio.file.Path out = java.nio.file.Path.of(args[0]);
		for (int i = 0; i < 120; i++)
		{
			java.nio.file.Files.writeString(out, String.valueOf(answer()));
			Thread.sleep(250);
		}
	}
}
