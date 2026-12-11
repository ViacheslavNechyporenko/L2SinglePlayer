package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.function.IntSupplier;

/**
 * Core 10.12 (owner quiz 10.12): the socket of core hook H19. Arg "patched" - the TradeRequest on the class path is the one step 09's
 * H19a-c made (run.ps1 compiled it first on the class path): the field is there, AiBotManager.plugTradeRange plugs AiSocial.TRADE_RANGE
 * into it. Arg "stock" - the server's own core: the plug answers exactly whether the field is there (no field - false, the core's 150).
 */
public class TradeSocketTest
{
	public static void main(String[] args)
	{
		int fails = 0;
		int checks = 0;
		try
		{
			final boolean patched = "patched".equals(args[0]);
			final Class<?> trade = Class.forName("org.l2jmobius.gameserver.network.clientpackets.TradeRequest");
			Field field = null;
			try
			{
				field = trade.getField("AIBOTS_TRADE_RANGE");
			}
			catch (NoSuchFieldException e)
			{
				field = null;
			}
			if (patched)
			{
				checks++;
				if (field == null)
				{
					fails++;
					System.out.println("FAIL: the patched TradeRequest has no AIBOTS_TRADE_RANGE");
				}
				else
				{
					checks++;
					final int mod = field.getModifiers();
					if (!Modifier.isPublic(mod) || !Modifier.isStatic(mod) || !Modifier.isVolatile(mod) || (field.getType() != IntSupplier.class))
					{
						fails++;
						System.out.println("FAIL: AIBOTS_TRADE_RANGE is not public static volatile IntSupplier");
					}
					checks++;
					if (field.get(null) != null)
					{
						fails++;
						System.out.println("FAIL: the socket is not empty before the module plugs in (the core's 150 by default)");
					}
				}
			}
			final boolean plugged = AiBotManager.plugTradeRange();
			checks++;
			if (plugged != (field != null))
			{
				fails++;
				System.out.println("FAIL: plugTradeRange " + plugged + ", field " + (field != null));
			}
			if (field != null)
			{
				checks++;
				final Object value = field.get(null);
				if (!(value instanceof IntSupplier supplier) || (supplier.getAsInt() != 300) || (AiSocial.TRADE_RANGE != 300))
				{
					fails++;
					System.out.println("FAIL: the socket does not give 300");
				}
			}
			System.out.println("socket (" + args[0] + "): field " + (field != null) + ", plugged " + plugged + "; checks " + checks + ", failed " + fails);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.exit(2);
		}
		System.exit(fails == 0 ? 0 : 1);
	}
}
