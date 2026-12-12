package org.l2jmobius.gameserver.aibots;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.IntUnaryOperator;

/**
 * Core 12.12 (owner quiz 12.12): the aura of a cursed sword is off by life.ini CursedAura (a client fell in
 * FNCursedWeaponEffect::Init drawing it) - the socket of core hook H20 and the setting behind it.
 * <ul>
 * <li>arg "rule" - no core class is touched: the default (no aura), the value read from life.ini (true / false / garbage / a missing
 * key), the level the client is told at every core level 0-10, the "tell the holders again" decision;</li>
 * <li>arg "patched" - the CursedWeaponsManager on the class path is the one step 09's H20a made (run.ps1 compiled it first on the
 * class path): the field is there and empty, AiBotManager.plugCursedAura plugs AiLife.cursedAuraLevel into it;</li>
 * <li>arg "stock" - the server's own core: the plug answers exactly whether the field is there (no field - false, the core's level).</li>
 * </ul>
 * Run from an empty folder: writes data\aibots\life.ini there.
 */
public class CursedAuraTest
{
	private static int _checks;
	private static int _fails;

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (ok)
		{
			System.out.println("ok   " + what);
		}
		else
		{
			_fails++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		try
		{
			final String mode = args[0];
			if ("rule".equals(mode))
			{
				rule();
			}
			else
			{
				socket("patched".equals(mode));
			}
			System.out.println("CursedAuraTest (" + mode + "): checks " + _checks + ", failed " + _fails);
		}
		catch (Throwable t)
		{
			t.printStackTrace(System.out);
			System.exit(2);
		}
		System.exit(_fails == 0 ? 0 : 1);
	}

	private static void rule() throws Exception
	{
		final Path ini = Path.of("data", "aibots", "life.ini");
		check(!Files.exists(ini), "the run folder has no life.ini yet");
		// Before any read: no aura (a start or a read that failed leaves the clients safe).
		check(!AiLife.cursedAura(), "before life.ini is read the aura is off");
		check(AiLife.cursedAuraLevel(1) == 0, "before life.ini is read level 1 is told as 0");

		// The first write makes the file from the defaults: the key is there, with false.
		check(AiLife.setValue("ClanCrests", "true"), "a setting written - life.ini made from the defaults");
		final String made = Files.readString(ini, StandardCharsets.UTF_8);
		check(made.contains("CursedAura = false"), "the default life.ini carries CursedAura = false");
		check(!AiLife.cursedAura(), "the default: the aura is off");
		for (int level = 0; level <= 10; level++)
		{
			check(AiLife.cursedAuraLevel(level) == 0, "aura off: the core's level " + level + " is told as 0");
		}

		check(AiLife.setValue("CursedAura", "true"), "CursedAura = true written");
		check(AiLife.cursedAura(), "true: the aura is on");
		check(AiLife.cursedAuraLevel(0) == 0, "aura on: level 0 stays 0 (no sword / the first 10 kills)");
		for (int level = 1; level <= 10; level++)
		{
			check(AiLife.cursedAuraLevel(level) == level, "aura on: the core's level " + level + " is told as it is");
		}
		check(AiLife.cursedAuraLevel(-3) == 0, "aura on: a negative level is told as 0");

		check(AiLife.setValue("CursedAura", "TRUE"), "CursedAura = TRUE written");
		check(AiLife.cursedAura(), "TRUE (any case): the aura is on");
		check(AiLife.setValue("CursedAura", "false"), "CursedAura = false written");
		check(!AiLife.cursedAura() && (AiLife.cursedAuraLevel(5) == 0), "false again: the aura is off, level 5 is told as 0");
		for (String junk : new String[]
		{
			"yes",
			"1",
			"on",
			"",
			"tru"
		})
		{
			check(AiLife.setValue("CursedAura", "true") && AiLife.cursedAura(), "(on before the garbage value '" + junk + "')");
			check(AiLife.setValue("CursedAura", junk), "CursedAura = '" + junk + "' written");
			check(!AiLife.cursedAura() && (AiLife.cursedAuraLevel(1) == 0), "a garbage value '" + junk + "' is 'no aura'");
		}

		// The key taken out of the file by hand: the next read puts it back with the default - off, even if it was on before.
		check(AiLife.setValue("CursedAura", "true") && AiLife.cursedAura(), "(on before the key is taken out)");
		final StringBuilder kept = new StringBuilder();
		for (String line : Files.readString(ini, StandardCharsets.UTF_8).split("\r?\n"))
		{
			if (!line.trim().toLowerCase().startsWith("cursedaura"))
			{
				kept.append(line).append("\r\n");
			}
		}
		Files.writeString(ini, kept.toString(), StandardCharsets.UTF_8);
		check(AiLife.setValue("ClanCrests", "true"), "another setting written - life.ini read again");
		check(!AiLife.cursedAura(), "a missing key: the aura is off (not the value of the last read)");
		check(Files.readString(ini, StandardCharsets.UTF_8).contains("CursedAura = false"), "a missing key is appended with false");

		// The settings page knows the key (its white list must be a key of the defaults).
		check(AiLife.setValue("cursedaura", "false"), "the key is found in any case");

		// Telling the holders again: only on a change while the server runs.
		check(!AiCursed.auraChanged(null, false), "first look, aura off: nobody is told again");
		check(!AiCursed.auraChanged(null, true), "first look, aura on: nobody is told again");
		check(!AiCursed.auraChanged(Boolean.FALSE, false), "off -> off: nobody is told again");
		check(!AiCursed.auraChanged(Boolean.TRUE, true), "on -> on: nobody is told again");
		check(AiCursed.auraChanged(Boolean.FALSE, true), "off -> on: the holders send their info again");
		check(AiCursed.auraChanged(Boolean.TRUE, false), "on -> off: the holders send their info again");
	}

	private static void socket(boolean patched) throws Exception
	{
		final Class<?> manager = Class.forName("org.l2jmobius.gameserver.managers.CursedWeaponsManager");
		Field field = null;
		try
		{
			field = manager.getField("AIBOTS_CURSED_AURA");
		}
		catch (NoSuchFieldException e)
		{
			field = null;
		}
		if (patched)
		{
			check(field != null, "the patched CursedWeaponsManager has AIBOTS_CURSED_AURA");
			if (field != null)
			{
				final int mod = field.getModifiers();
				check(Modifier.isPublic(mod) && Modifier.isStatic(mod) && Modifier.isVolatile(mod) && (field.getType() == IntUnaryOperator.class), "AIBOTS_CURSED_AURA is public static volatile IntUnaryOperator");
				check(field.get(null) == null, "the socket is empty before the module plugs in (the core's level by default)");
			}
		}
		final boolean plugged = AiBotManager.plugCursedAura();
		check(plugged == (field != null), "plugCursedAura answers whether the core has the socket: " + plugged + ", field " + (field != null));
		if (field != null)
		{
			final Object value = field.get(null);
			check(value instanceof IntUnaryOperator, "the socket holds a function after the plug");
			if (value instanceof IntUnaryOperator shown)
			{
				check(AiLife.setValue("CursedAura", "false"), "CursedAura = false written");
				check((shown.applyAsInt(1) == 0) && (shown.applyAsInt(5) == 0) && (shown.applyAsInt(10) == 0), "through the socket, aura off: levels 1 / 5 / 10 are told as 0");
				check(AiLife.setValue("CursedAura", "true"), "CursedAura = true written");
				check((shown.applyAsInt(1) == 1) && (shown.applyAsInt(5) == 5) && (shown.applyAsInt(10) == 10), "through the socket, aura on: levels 1 / 5 / 10 as they are");
				check(shown.applyAsInt(0) == 0, "through the socket, aura on: level 0 stays 0");
				check(AiLife.setValue("CursedAura", "false") && (shown.applyAsInt(7) == 0), "through the socket: off again without a new plug");
			}
		}
	}
}
