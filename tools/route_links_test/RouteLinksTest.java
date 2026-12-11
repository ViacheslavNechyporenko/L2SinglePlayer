/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * 11.12 (owner quiz 11.12c): the journey planner's NPC entrances (AiJourney Kind.ENTER) without the game - the built-in Seven Signs
 * dungeon links, the ENTER leg is terminal (a goal inside - the last leg; behind the dungeon, above it, through a teleporter inside - no
 * way; a bot already inside does not go out to enter again), the conditions, kb\route_links.json over the built-in links (unknown type /
 * condition, "off", file wins), its format, an ENTER leg without a doorman. No database, no geodata, no KB: a synthetic road graph.
 * Run from an empty folder (AiRoutes reads data\aibots\route_edits.json from there); args[0] - the project root (its kb\route_links.json).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

public class RouteLinksTest
{
	private static final List<String> WARNINGS = new ArrayList<>();
	/** Kept: the module's parent logger with the capturing handler (a logger without a reference may be collected). */
	private static Logger _moduleLogger;
	private static int _checks;
	private static int _fails;

	/** The priest of Giran (SevenSignsGuides.PRIESTS) - the guides stand there. */
	private static final int[] GIRAN = {83369, 149273, -3400};
	private static final int[] GLUDIN = {-80555, 150387, -3040};
	/** The Saint's Necropolis, its spot inside (AiSignsRules.DUNGEONS). */
	private static final int[] SAINTS = {83000, 209213, -5443};

	public static void main(String[] args)
	{
		int code = 1;
		try
		{
			code = run(args);
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			System.out.println("ROUTE LINKS TEST FAILED: " + e);
		}
		finally
		{
			System.out.flush();
			System.exit(code);
		}
	}

	private static void check(boolean ok, String what)
	{
		_checks++;
		if (!ok)
		{
			_fails++;
		}
		System.out.println((ok ? "  ok   " : "  FAIL ") + what);
	}

	private static int warnings()
	{
		synchronized (WARNINGS)
		{
			final int n = WARNINGS.size();
			WARNINGS.clear();
			return n;
		}
	}

	private static int onCount()
	{
		int n = 0;
		for (AiJourney.Link l : AiJourney.links())
		{
			n += l.on() ? 1 : 0;
		}
		return n;
	}

	private static AiJourney.Plan plan(int[] from, int[] to, int[] soe)
	{
		final AiJourney.Reach r = AiJourney.reach(AiRoutes.field(from[0], from[1], from[2]), Long.MAX_VALUE, soe);
		return AiJourney.toPoint(r, to[0], to[1], to[2]);
	}

	private static boolean hasEnter(AiJourney.Plan p)
	{
		for (AiJourney.Leg l : p.legs())
		{
			if (l.kind() == AiJourney.Kind.ENTER)
			{
				return true;
			}
		}
		return false;
	}

	private static AiJourney.Leg lastLeg(AiJourney.Plan p)
	{
		return p.legs().isEmpty() ? null : p.legs().get(p.legs().size() - 1);
	}

	private static int[] at(int[] p, int dx, int dy, int dz)
	{
		return new int[]
		{
			p[0] + dx,
			p[1] + dy,
			p[2] + dz
		};
	}

	private static String link(int npc, int[] from, int[] to, String extra)
	{
		return "{\"type\": \"npc\", \"from\": {\"npc\": " + npc + ", \"x\": " + from[0] + ", \"y\": " + from[1] + ", \"z\": " + from[2] + "}, \"to\": {\"x\": " + to[0] + ", \"y\": " + to[1] + ", \"z\": " + to[2] + ", \"label\": \"test\"}" + extra + "}";
	}

	private static int run(String[] args) throws Exception
	{
		final Path project = Path.of(args.length > 0 ? args[0] : "..\\..\\..");
		_moduleLogger = Logger.getLogger("org.l2jmobius.gameserver.aibots");
		_moduleLogger.addHandler(new Handler()
		{
			@Override
			public void publish(LogRecord r)
			{
				if (r.getLevel().intValue() >= Level.WARNING.intValue())
				{
					synchronized (WARNINGS)
					{
						WARNINGS.add(r.getMessage());
					}
					System.out.println("  (warning) " + r.getMessage());
				}
			}

			@Override
			public void flush()
			{
			}

			@Override
			public void close()
			{
			}
		});
		AiJourney.load(AiData.parseJson("{\"teleporters\": []}"));
		AiRoutes.load(null);
		final int towns = 11;
		final int all = AiSignsRules.DUNGEONS.size() * towns;

		System.out.println("--- 1. built-in links: every Seven Signs dungeon from the guides of its kind");
		warnings();
		AiJourney.loadLinks(null, "none");
		check(AiSignsRules.DUNGEONS.size() == 14, "14 dungeons in AiSignsRules.DUNGEONS (" + AiSignsRules.DUNGEONS.size() + ")");
		check(AiJourney.links().size() == all, "links = dungeons x " + towns + " guide towns (" + AiJourney.links().size() + " of " + all + ")");
		int covered = 0;
		boolean right = true;
		final Set<String> froms = new HashSet<>();
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			int n = 0;
			for (AiJourney.Link l : AiJourney.links())
			{
				froms.add(l.fx() + "," + l.fy());
				if ((l.tx() == d.x()) && (l.ty() == d.y()) && (l.tz() == d.z()))
				{
					n++;
					right &= l.on() && (l.npc() == (d.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE)) && AiJourney.COND_SEVEN_SIGNS.equals(l.cond()) && (l.fee() == 0) && AiJourney.TYPE_NPC.equals(l.type());
				}
			}
			covered += n == towns ? 1 : 0;
		}
		check(covered == 14, "each of 14 dungeons has a link from each guide town (" + covered + ")");
		check(right, "every built-in link: on, guide of its kind (50130 / 50131), cond seven_signs, fee 0, type npc");
		check(froms.size() == towns, "from points = " + towns + " towns (" + froms.size() + ")");
		check(warnings() == 0, "no warning for the built-in links");

		System.out.println("--- 2. ENTER is terminal");
		final int[] start = at(GIRAN, 400, 0, 0);
		final int[] inside = at(SAINTS, 1500, 0, 0);
		AiJourney.Plan p = plan(start, inside, null);
		check(p.exists() && (lastLeg(p) != null) && (lastLeg(p).kind() == AiJourney.Kind.ENTER) && (p.legs().size() == 1), "Giran -> a point inside The Saint's Necropolis: one leg, ENTER (" + p.describe() + ")");
		check(p.exists() && (lastLeg(p).dest().x() == SAINTS[0]) && (lastLeg(p).dest().y() == SAINTS[1]) && (lastLeg(p).tp().npc() == AiSignsRules.NECRO_GUIDE), "the ENTER leg: Necropolis Guide -> the spot inside of The Saint's Necropolis");
		final AiData.Zone zoneIn = new AiData.Zone(-7, "inside", inside[0], inside[1], inside[2], 100, 1, 80, 40, 0, 0, "", new int[][]
		{
			inside
		});
		final AiJourney.Plan pz = AiJourney.toZone(AiJourney.reach(AiRoutes.field(start[0], start[1], start[2]), Long.MAX_VALUE, null), zoneIn);
		check(pz.exists() && (lastLeg(pz).kind() == AiJourney.Kind.ENTER), "Giran -> a zone inside: toZone ends with ENTER (" + pz.describe() + ")");
		check(!plan(start, at(SAINTS, 1500, 0, 1000), null).exists(), "a point 1000 above the spot inside (the ground over the dungeon): no way through the entrance");
		check(!plan(start, at(SAINTS, 5000, 0, 0), null).exists(), "a point inside the reach but no walk from the spot inside (5000, no road): no plan");
		// A road inside the dungeon leading 20 000 away (out of the place) and a teleporter inside it.
		final int[] n0 = at(SAINTS, 1000, 0, 0);
		final int[] n1 = at(SAINTS, 20000, 0, 0);
		AiRoutes.load(AiData.parseJson("{\"nodes\": [[0, \"road\", " + n0[0] + ", " + n0[1] + ", " + n0[2] + ", 0, \"\"], [1, \"road\", " + n1[0] + ", " + n1[1] + ", " + n1[2] + ", 0, \"\"]], \"edges\": [{\"a\": 0, \"b\": 1, \"len\": 19000, \"pts\": [], \"back\": []}]}"));
		final int[] far = {-50000, 100000, -3000};
		AiJourney.load(AiData.parseJson("{\"teleporters\": [{\"npc\": 99001, \"name\": \"Inner Gatekeeper\", \"x\": " + n0[0] + ", \"y\": " + n0[1] + ", \"z\": " + n0[2] + ", \"town\": -1, \"region\": \"inside\", \"dests\": [{\"name\": \"far\", \"label\": \"far\", \"x\": " + far[0] + ", \"y\": " + far[1] + ", \"z\": " + far[2] + ", \"fee\": 0, \"list\": \"NORMAL\", \"index\": 0}]}]}"));
		AiJourney.loadLinks(null, "none");
		final int[] behind = at(n1, 500, 0, 0);
		final AiJourney.Plan fromDrop = plan(SAINTS, behind, null);
		check(fromDrop.exists() && fromDrop.walkOnly(), "control: from the spot inside the road walks to the point 20 500 away (" + fromDrop.describe() + ")");
		check(!plan(start, behind, null).exists(), "Giran -> that point behind the dungeon: no way (no walk on from an ENTER arrival out of its place)");
		final AiJourney.Plan viaTp = plan(at(n0, 200, 0, 0), far, null);
		check(viaTp.exists() && (viaTp.first().kind() == AiJourney.Kind.TELEPORT), "control: from inside the teleporter there flies far (" + viaTp.describe() + ")");
		check(!plan(start, far, null).exists(), "Giran -> through the entrance and the teleporter inside: no way (no teleport after ENTER)");
		final AiJourney.Plan again = plan(at(SAINTS, 9000, -9000, 0), inside, new int[]
		{
			GIRAN[0],
			GIRAN[1],
			GIRAN[2],
			1
		});
		check(!hasEnter(again), "a bot inside (12 700 from the spot) with SoE to Giran: no 'SoE out and enter again' (" + again.describe() + ")");
		final AiJourney.Plan out = plan(start, inside, new int[]
		{
			GIRAN[0],
			GIRAN[1],
			GIRAN[2],
			1
		});
		check(out.exists() && hasEnter(out), "the same goal from Giran with SoE: through the entrance (" + out.describe() + ")");
		AiJourney.registerCond(AiJourney.COND_SEVEN_SIGNS, (who, l) -> false);
		check(!plan(start, inside, null).exists(), "a registered seven_signs test that says no: no entrance in the plan");
		AiJourney.registerCond(AiJourney.COND_SEVEN_SIGNS, null);
		check(plan(start, inside, null).exists(), "the test removed (unregistered = open): the entrance again");

		System.out.println("--- 3. unknown type / condition: off, one warning");
		warnings();
		AiJourney.loadLinks(AiData.parseJson("{\"format\": 1, \"links\": [" + link(99100, new int[] {0, 0, 0}, new int[] {1000, 1000, 0}, ", \"cond\": \"moon_phase\"") + ", " + link(99101, new int[] {5000, 0, 0}, new int[] {6000, 1000, 0}, ", \"type\": \"boat\"") + "]}"), "test3");
		int bad = 0;
		for (AiJourney.Link l : AiJourney.links())
		{
			if (((l.npc() == 99100) || (l.npc() == 99101)) && !l.on())
			{
				bad++;
			}
		}
		check(bad == 2, "unknown cond \"moon_phase\" and unknown type \"boat\": both links off (" + bad + ")");
		check(warnings() == 1, "one warning for the file");
		check(onCount() == all, "the built-in links stay on (" + onCount() + ")");
		check(!AiJourney.open(AiJourney.links().get(AiJourney.links().size() - 1), null), "an off link is not open");

		System.out.println("--- 4. the file over the built-in links: \"off\", file wins");
		AiJourney.loadLinks(AiData.parseJson("{\"format\": 1, \"links\": [" + link(AiSignsRules.NECRO_GUIDE, GLUDIN, new int[] {-41570, 209785, -5089}, ", \"cond\": \"seven_signs\", \"off\": true") + ", " + link(AiSignsRules.NECRO_GUIDE, at(GIRAN, 50, 0, 0), SAINTS, ", \"cond\": \"\", \"note\": \"file\"") + "]}"), "test4");
		check(AiJourney.links().size() == all, "matching links replace the built-in ones, none added (" + AiJourney.links().size() + ")");
		check(onCount() == (all - 1), "\"off\": true switches the built-in Gludin -> Necropolis of Sacrifice off (" + onCount() + " on)");
		AiJourney.Link gludin = null;
		AiJourney.Link giran = null;
		for (AiJourney.Link l : AiJourney.links())
		{
			if ((l.npc() == AiSignsRules.NECRO_GUIDE) && (l.fx() == GLUDIN[0]) && (l.tx() == -41570))
			{
				gludin = l;
			}
			if ((l.npc() == AiSignsRules.NECRO_GUIDE) && (Math.abs(l.fx() - GIRAN[0]) <= 50) && (l.tx() == SAINTS[0]))
			{
				giran = l;
			}
		}
		check((gludin != null) && !gludin.on() && "test4".equals(gludin.source()), "the Gludin link is the file's, off");
		check((giran != null) && giran.on() && "test4".equals(giran.source()) && giran.cond().isEmpty() && "file".equals(giran.note()), "the Giran -> Saint's link is the file's (no cond, its note)");
		check(warnings() == 0, "no warning for known links");
		AiRoutes.load(null);
		AiJourney.load(AiData.parseJson("{\"teleporters\": []}"));
		check(!plan(at(GLUDIN, 400, 0, 0), at(new int[] {-41570, 209785, -5089}, 1500, 0, 0), null).exists(), "Gludin -> inside Necropolis of Sacrifice: no way with that link off");
		final AiJourney.Plan fileWay = plan(start, inside, null);
		check(fileWay.exists() && (lastLeg(fileWay).link() == giran), "control: Giran -> inside The Saint's Necropolis goes through the file's link (" + fileWay.describe() + ")");

		System.out.println("--- 5. advance with an ENTER leg and no doorman");
		AiJourney.loadLinks(null, "none");
		final AiJourney.Plan enterPlan = plan(start, inside, null);
		check(enterPlan.exists() && (enterPlan.first().kind() == AiJourney.Kind.ENTER), "the plan starts with ENTER");
		AiJourney.Step step = null;
		String thrown = null;
		final AiBot bot = new AiBot("RouteLinksTest");
		try
		{
			step = AiJourney.advance(bot, null, enterPlan, "route links test");
		}
		catch (RuntimeException e)
		{
			thrown = String.valueOf(e);
		}
		check(thrown == null, "no exception" + (thrown == null ? "" : ": " + thrown));
		check(step == AiJourney.Step.FAILED, "the leg FAILED (" + step + ")");
		final String why = AiJourney.lastFailure(bot);
		check(why.contains("исполнителя входа"), "the reason says why: " + why);

		System.out.println("--- 6. the file's format");
		final Path dir = Files.createTempDirectory(Path.of("."), "links");
		final Path broken = dir.resolve("broken.json");
		Files.writeString(broken, "{\"format\": 1, \"links\": [", StandardCharsets.UTF_8);
		warnings();
		AiData.loadRouteLinks(broken);
		check((warnings() == 1) && (AiJourney.links().size() == all) && (onCount() == all), "broken JSON: one warning, the built-in links only");
		final Path noFormat = dir.resolve("no_format.json");
		Files.writeString(noFormat, "{\"links\": [" + link(99200, new int[] {0, 0, 0}, new int[] {1000, 0, 0}, "") + "]}", StandardCharsets.UTF_8);
		AiData.loadRouteLinks(noFormat);
		check((warnings() == 1) && (AiJourney.links().size() == all), "no \"format\": one warning, nothing from the file");
		final Path format2 = dir.resolve("format2.json");
		Files.writeString(format2, "{\"format\": 2, \"links\": [" + link(99200, new int[] {0, 0, 0}, new int[] {1000, 0, 0}, "") + "]}", StandardCharsets.UTF_8);
		AiData.loadRouteLinks(format2);
		check((warnings() == 1) && (AiJourney.links().size() == all), "\"format\": 2: one warning, nothing from the file");
		AiData.loadRouteLinks(dir.resolve("missing.json"));
		check((warnings() == 0) && (AiJourney.links().size() == all), "no file: quiet, the built-in links");
		final Path real = project.resolve("kb").resolve("route_links.json");
		AiData.loadRouteLinks(real);
		check(Files.exists(real) && (warnings() == 0) && (AiJourney.links().size() == all) && (onCount() == all), "the project's kb\\route_links.json: format 1, no warning, the built-in links on");

		System.out.println("--- 7. GUIDE_TOWNS = SevenSignsGuides.PRIESTS (the datapack script's text)");
		final Path script = project.resolve("src").resolve("datapack").resolve("scripts").resolve("custom").resolve("SevenSignsGuides").resolve("SevenSignsGuides.java");
		final String text = Files.readString(script, StandardCharsets.UTF_8);
		final int open = text.indexOf("PRIESTS =");
		final int close = open < 0 ? -1 : text.indexOf("};", open);
		check((open >= 0) && (close > open), "PRIESTS array found in " + script);
		final java.util.Map<String, int[]> priests = new java.util.LinkedHashMap<>();
		if ((open >= 0) && (close > open))
		{
			final java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*-?\\d+\\s*\\},?[ \\t]*//[ \\t]*([^\\r\\n(]+?)\\s*\\(\\d+\\)").matcher(text.substring(open, close));
			while (m.find())
			{
				priests.put(m.group(4).trim(), new int[]
				{
					Integer.parseInt(m.group(1)),
					Integer.parseInt(m.group(2)),
					Integer.parseInt(m.group(3))
				});
			}
		}
		check(priests.size() == towns, "the script lists " + towns + " priests (" + priests.size() + ")");
		final java.util.Map<String, int[]> guideFroms = new java.util.LinkedHashMap<>();
		final List<String> split = new ArrayList<>();
		for (AiJourney.Link l : AiJourney.builtInLinks())
		{
			final int[] old = guideFroms.putIfAbsent(l.town(), new int[]
			{
				l.fx(),
				l.fy(),
				l.fz()
			});
			if ((old != null) && ((old[0] != l.fx()) || (old[1] != l.fy()) || (old[2] != l.fz())))
			{
				split.add(l.town() + " (" + l.label() + ")");
			}
		}
		check(split.isEmpty(), "built-in links: one from point per town" + (split.isEmpty() ? "" : " - differs: " + split));
		check(guideFroms.size() == towns, "built-in links: " + towns + " unique from points (" + guideFroms.size() + ")");
		for (java.util.Map.Entry<String, int[]> e : priests.entrySet())
		{
			final int[] mine = guideFroms.get(e.getKey());
			final int[] theirs = e.getValue();
			check((mine != null) && (mine[0] == theirs[0]) && (mine[1] == theirs[1]) && (mine[2] == theirs[2]), "town " + e.getKey() + ": script " + theirs[0] + "," + theirs[1] + "," + theirs[2] + " = AiJourney " + (mine == null ? "missing" : mine[0] + "," + mine[1] + "," + mine[2]));
		}
		for (String t : guideFroms.keySet())
		{
			check(priests.containsKey(t), "AiJourney town " + t + " is in the script");
		}

		System.out.println("--- 8. AiSignsDungeon.dungeonOf (after the 'no doorman' block: its class load plugs the doorman)");
		int named = 0;
		final List<AiJourney.Link> builtIn = AiJourney.builtInLinks();
		for (AiJourney.Link l : builtIn)
		{
			final AiSignsRules.Dungeon d = AiSignsDungeon.dungeonOf(l);
			named += (d != null) && d.name().equals(l.label()) ? 1 : 0;
		}
		check(named == builtIn.size(), "every built-in link -> the dungeon named as its label (" + named + " of " + builtIn.size() + ")");
		int wrong = 0;
		int wrongNull = 0;
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			final int other = d.necro() ? AiSignsRules.CATA_GUIDE : AiSignsRules.NECRO_GUIDE;
			final AiJourney.Link l = new AiJourney.Link(AiJourney.TYPE_NPC, other, "wrong guide", "Town of Giran", GIRAN[0], GIRAN[1], GIRAN[2], d.name(), d.x(), d.y(), d.z(), 0, AiJourney.COND_SEVEN_SIGNS, "", true, "test8");
			wrong++;
			wrongNull += AiSignsDungeon.dungeonOf(l) == null ? 1 : 0;
		}
		check(wrongNull == wrong, "the guide of the other kind for each dungeon's spot -> null (" + wrongNull + " of " + wrong + ")");
		final AiSignsRules.Dungeon first = AiSignsRules.DUNGEONS.get(0);
		final int guide = first.necro() ? AiSignsRules.NECRO_GUIDE : AiSignsRules.CATA_GUIDE;
		final AiJourney.Link near = new AiJourney.Link(AiJourney.TYPE_NPC, guide, "guide", "Town of Giran", GIRAN[0], GIRAN[1], GIRAN[2], first.name(), first.x() + AiJourney.LINK_MATCH, first.y(), first.z(), 0, AiJourney.COND_SEVEN_SIGNS, "", true, "test8");
		check(AiSignsDungeon.dungeonOf(near) == first, "a spot " + AiJourney.LINK_MATCH + " from " + first.name() + " (the match limit) -> that dungeon");
		final AiJourney.Link off = new AiJourney.Link(AiJourney.TYPE_NPC, guide, "guide", "Town of Giran", GIRAN[0], GIRAN[1], GIRAN[2], first.name(), first.x() + AiJourney.LINK_MATCH + 1, first.y(), first.z(), 0, AiJourney.COND_SEVEN_SIGNS, "", true, "test8");
		check(AiSignsDungeon.dungeonOf(off) == null, "a spot " + (AiJourney.LINK_MATCH + 1) + " from " + first.name() + " -> null");
		boolean farAll = true;
		final AiJourney.Link nowhere = new AiJourney.Link(AiJourney.TYPE_NPC, guide, "guide", "Town of Giran", GIRAN[0], GIRAN[1], GIRAN[2], "nowhere", far[0], far[1], far[2], 0, AiJourney.COND_SEVEN_SIGNS, "", true, "test8");
		for (AiSignsRules.Dungeon d : AiSignsRules.DUNGEONS)
		{
			farAll &= Math.hypot(far[0] - d.x(), far[1] - d.y()) > AiJourney.LINK_MATCH;
		}
		check(farAll && (AiSignsDungeon.dungeonOf(nowhere) == null), "a spot far from every dungeon -> null");

		System.out.println("--- 9. a negative fee: a malformed link, the built-in one on its place stays");
		warnings();
		AiJourney.loadLinks(AiData.parseJson("{\"format\": 1, \"links\": [" + link(AiSignsRules.NECRO_GUIDE, GIRAN, SAINTS, ", \"cond\": \"\", \"fee\": -100, \"note\": \"negative\"") + "]}"), "test9");
		final List<String> said = new ArrayList<>(WARNINGS);
		check((warnings() == 1) && (said.size() == 1) && said.get(0).contains("malformed"), "one warning, \"malformed\" (" + (said.isEmpty() ? "none" : said.get(0)) + ")");
		AiJourney.Link kept = null;
		int negative = 0;
		for (AiJourney.Link l : AiJourney.links())
		{
			if ((l.npc() == AiSignsRules.NECRO_GUIDE) && (l.fx() == GIRAN[0]) && (l.fy() == GIRAN[1]) && (l.tx() == SAINTS[0]) && (l.ty() == SAINTS[1]))
			{
				kept = l;
			}
			negative += l.fee() < 0 ? 1 : 0;
		}
		check((kept != null) && kept.on() && "built-in".equals(kept.source()) && (kept.fee() == 0) && AiJourney.COND_SEVEN_SIGNS.equals(kept.cond()), "the built-in Giran -> The Saint's Necropolis is not replaced (" + (kept == null ? "missing" : kept.source() + ", fee " + kept.fee()) + ")");
		check((negative == 0) && (AiJourney.links().size() == all) && (onCount() == all), "no link with a negative fee, " + all + " links, all on");

		System.out.println(_fails == 0 ? "ROUTE LINKS TEST ALL OK, " + _checks : "ROUTE LINKS TEST FAILED: " + _fails + " of " + _checks);
		return _fails == 0 ? 0 : 1;
	}
}
