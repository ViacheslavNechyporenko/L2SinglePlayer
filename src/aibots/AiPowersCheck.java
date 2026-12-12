/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Storyteller powers (ADR-0037, section 7): the check of the model's arguments of a power against the KB - items, NPCs, places,
 * classes, counts, who; the words "yes" / "no" and the journal - split from AiPowers by the file size limit. Logic only: no Mobius
 * core calls (KB, JDK, module data).
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.l2jmobius.gameserver.aibots.AiPowers.Call;
import org.l2jmobius.gameserver.aibots.AiPowers.Checked;
import org.l2jmobius.gameserver.aibots.AiPowers.ClassInfo;
import org.l2jmobius.gameserver.aibots.AiPowers.ClassMatch;
import org.l2jmobius.gameserver.aibots.AiPowers.Facts;
import org.l2jmobius.gameserver.aibots.AiPowers.Point;
import org.l2jmobius.gameserver.aibots.AiPowers.Power;
import org.l2jmobius.gameserver.aibots.AiPowers.Range;
import org.l2jmobius.gameserver.aibots.AiPowers.Who;
import org.l2jmobius.gameserver.aibots.AiPowers.WhoKind;

/**
 * The check of a power's arguments (AiPowers is the facade: {@link AiPowers#check}): a miss or several close names come back as an
 * error with the variants, so the model can correct itself; the numbers stay inside the catalog's range; a class of another race
 * makes the call dangerous (the owner's "yes").
 */
final class AiPowersCheck
{
	private static final Logger LOGGER = Logger.getLogger(AiPowersCheck.class.getName());
	/** The NPC type of the epic bosses (kb\npcs.json "type", the core's {@code GrandBoss} instance). */
	static final String GRAND_BOSS = "GrandBoss";
	/** ADR-0037: an epic boss is never summoned or killed by a power (its script keeps its fate in the world's base). */
	static final String EPIC_REFUSED = "эпик-босса силой не тронуть: его судьба записана в хрониках мира";
	/** ADR-0038: an epic with a double comes as its incarnation (AiPuppet#incarnate), one only; the real boss is never spawned. */
	static final String ONE_INCARNATION = "воплощение — только одно";
	/** The word before the epic's name in the shown call: «призвать воплощение Antharas». */
	static final String INCARNATION = "воплощение";
	private static final List<String> YES = List.of("да", "ага", "давай", "точно", "уверен", "подтверждаю", "yes", "da", "davai", "tochno", "uveren", "podtverzhdayu");
	/** Compared after normalisation (Cyrillic -> Latin); the English "no" separately - normalised Russian «но» ("but") is "no" too. */
	private static final List<String> NO = List.of("нет", "не надо", "отмена", "отмени", "стой", "net", "ne nado", "otmena", "otmeni", "stoy");
	private static final Pattern LATIN_NO = Pattern.compile("(?i)(?<![\\p{L}])no(?![\\p{L}])");
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
	/** Words of the owner himself in the model's target (normalised: Cyrillic -> Latin). */
	private static final Set<String> OWNER_WORDS = Set.of("ya", "mne", "menya", "moy", "moya", "hozyain", "hozyainu", "hozyaina", "ty", "tebe", "tebya", "me", "owner", "master");
	/** «цель»: the owner's target. */
	private static final Set<String> TARGET_WORDS = Set.of("tsel", "tseli", "target");
	/** «сама»: the companion herself. */
	private static final Set<String> SELF_WORDS = Set.of("sama", "sebya", "sebe", "self", "herself");
	/** «пати»: the owner's party. */
	private static final Set<String> PARTY_WORDS = Set.of("pati", "party", "gruppa", "gruppe", "gruppu");
	/** Words of the owner's place in a teleport destination. */
	private static final Set<String> HERE_WORDS = Set.of("mne", "menya", "hozyainu", "hozyain", "hozyaina", "syuda", "tebe", "me", "here", "owner");

	private AiPowersCheck()
	{
	}

	/**
	 * Who the model's target names: «я» / «мне» - the owner, «цель» - his target, «сама» - the companion, «пати» - his party, else a
	 * name; an empty target follows the power's rule ({@code who_default}: target / owner / self).
	 */
	static Who whoOf(String text, String whoDefault)
	{
		final String t = text == null ? "" : clean(text);
		if (t.isEmpty())
		{
			return switch (whoDefault == null ? "target" : whoDefault)
			{
				case "owner" -> new Who(WhoKind.OWNER, "");
				case "self" -> new Who(WhoKind.SELF, "");
				default -> new Who(WhoKind.OWNER_TARGET, "");
			};
		}
		// A nick is one word; the special words may come with others («моя цель», «вся пати»).
		final List<String> words = List.of(AiKb.norm(t).split(" "));
		if (words.stream().anyMatch(PARTY_WORDS::contains))
		{
			return new Who(WhoKind.PARTY, "");
		}
		if (words.stream().anyMatch(SELF_WORDS::contains))
		{
			return new Who(WhoKind.SELF, "");
		}
		if (words.stream().anyMatch(TARGET_WORDS::contains))
		{
			return new Who(WhoKind.OWNER_TARGET, "");
		}
		if (words.stream().anyMatch(OWNER_WORDS::contains))
		{
			return new Who(WhoKind.OWNER, "");
		}
		return new Who(WhoKind.NAMED, t);
	}

	/** The range of the power's count, or {@code null} if it has none; {@code maxlevel} becomes {@code maxLevel}. */
	static Range range(Power p, int maxLevel)
	{
		if (p.count().isEmpty())
		{
			return null;
		}
		final Matcher m = AiPowers.RANGE.matcher(p.count());
		if (!m.matches())
		{
			return null;
		}
		final int max = m.group(2).equals(AiPowers.MAX_LEVEL) ? maxLevel : Integer.parseInt(m.group(2));
		return new Range(Integer.parseInt(m.group(1)), max, m.group(3) != null, m.group(3) != null ? Integer.parseInt(m.group(3)) : 0);
	}

	/**
	 * Parses and checks the model's arguments of a power.
	 * @param verb the power's verb ({@code AiPowers.verbOf} of the plan action {@code power_<verb>})
	 * @param what the model's {@code item}
	 * @param count the model's count, {@link AiPowers#NO_COUNT} if none
	 * @param who the model's {@code target}
	 * @param facts the world facts ({@code AiPowersBody.facts})
	 * @return the call, or the error (Russian) with the variants
	 */
	static Checked check(String verb, String what, int count, String who, Facts facts)
	{
		final Power p = AiPowers.power(verb);
		if (p == null)
		{
			return fail("нет силы «" + verb + "». Есть: " + String.join(", ", AiPowers.verbs()));
		}
		final Facts f = facts == null ? new Facts(0, List.of(), "", null, null, -1) : facts;
		if ((p.near() > 0) && (f.distance() >= 0) && (f.distance() > p.near()))
		{
			return fail("для силы «" + p.verb() + "» хозяин должен быть не дальше " + p.near() + " от спутницы (сейчас " + f.distance() + ") — сначала подойди");
		}
		final String whatText = what == null ? "" : clean(what);
		final String whoText = who == null ? "" : clean(who);
		// Count.
		int n = 0;
		if (p.count().contains(AiPowers.MAX_LEVEL) && (f.maxLevel() <= 0))
		{
			return fail("не знаю предела уровня сервера — сила «" + p.verb() + "» сейчас недоступна");
		}
		final Range r = range(p, f.maxLevel());
		if (r != null)
		{
			n = count;
			final boolean absent = (count == AiPowers.NO_COUNT) || ((count == 0) && (r.min() > 0));
			if (absent && r.hasDefault())
			{
				n = r.byDefault();
			}
			else if (absent)
			{
				return fail("сила «" + p.verb() + "»: назови число в count (" + r.min() + ".." + r.max() + ")");
			}
			else if ((n < r.min()) || (n > r.max()))
			{
				return fail("сила «" + p.verb() + "»: число " + n + " вне границ " + r.min() + ".." + r.max());
			}
		}
		Who w = p.who().equals("none") ? Who.NONE : whoOf(whoText, p.whoDefault());
		// What.
		int id = 0;
		String text = "";
		String label = "";
		String canonical = ""; // The "what" that checks again to the same call (pack / unpack).
		boolean danger = p.danger();
		Point at = null;
		switch (p.whatType())
		{
			case "item":
			{
				if (whatText.isEmpty())
				{
					return fail("сила «" + p.verb() + "»: назови вещь в item");
				}
				if (!AiKb.isReady())
				{
					return fail("справка ещё грузится — повтори чуть позже");
				}
				final AiKb.Item item = AiKb.resolveItem(whatText);
				if (item == null)
				{
					final List<AiKb.Item> near = AiKb.findItems(whatText, 5);
					if (near.isEmpty())
					{
						return fail("вещи «" + whatText + "» нет в справке — назови точное английское имя");
					}
					final List<String> names = new ArrayList<>();
					for (AiKb.Item i : near)
					{
						names.add(i.name());
					}
					return fail("«" + whatText + "» — несколько похожих: " + String.join("; ", names) + ". Назови одну точно");
				}
				id = item.id();
				label = item.name();
				canonical = item.name();
				break;
			}
			case "npc":
			{
				if (whatText.isEmpty())
				{
					return fail("сила «" + p.verb() + "»: назови NPC в item");
				}
				if (!AiKb.isReady())
				{
					return fail("справка ещё грузится — повтори чуть позже");
				}
				final List<AiKb.Npc> epics = epicsNamed(whatText);
				if (!epics.isEmpty() && (doubles(epics).size() > 1))
				{
					return fail("«" + whatText + "» — несколько разных эпиков: " + String.join("; ", npcIds(epics)) + ". Назови одного точно");
				}
				// The epic named exactly wins over a namesake (a statue, a folk of the same name): the owner means the boss. Else the name in
				// English, Russian or by ear, spawned or not (ADR-0039, AiNpcNames).
				final AiNpcNames.Found found = epics.isEmpty() ? AiNpcNames.find(whatText) : AiNpcNames.Found.NONE;
				final AiKb.Npc npc = epics.isEmpty() ? found.exact() : withDouble(epics);
				if (npc == null)
				{
					return fail(found.options().isEmpty() ? "NPC «" + whatText + "» нет в справке — назови имя точно" : "«" + whatText + "» — несколько похожих: " + String.join("; ", AiNpcNames.names(found.options())) + (found.total() > found.options().size() ? " (всего " + found.total() + ")" : "") + ". Назови одного точно");
				}
				final boolean incarnation = AiPuppet.epicDouble(npc.id()) > 0;
				if (incarnation)
				{
					if (n > 1)
					{
						return fail(npc.name() + ": " + ONE_INCARNATION);
					}
				}
				else if (GRAND_BOSS.equalsIgnoreCase(npc.type()))
				{
					return fail(EPIC_REFUSED);
				}
				else if (isBoss(npc.type()) && (n > 1))
				{
					return fail(npc.name() + " — босс, его можно призвать только одного");
				}
				id = npc.id();
				label = incarnation ? INCARNATION + " " + npc.name() : npc.name();
				canonical = npc.name();
				break;
			}
			case "class":
			{
				if (whatText.isEmpty())
				{
					return fail("сила «" + p.verb() + "»: назови класс в item");
				}
				if (f.classes().isEmpty())
				{
					return fail("список классов недоступен — сила «" + p.verb() + "» сейчас не работает");
				}
				final ClassMatch m = matchClass(whatText, f.classes());
				if (m.info() == null)
				{
					return fail(m.variants().isEmpty() ? "класса «" + whatText + "» нет — назови английское имя класса" : "«" + whatText + "» — несколько классов: " + String.join("; ", m.variants()) + ". Назови один");
				}
				id = m.info().id();
				label = m.info().name();
				canonical = m.info().name();
				if ((f.targetRace() != null) && !f.targetRace().equalsIgnoreCase(m.info().race()))
				{
					danger = true; // Another race: only after the owner's "yes".
					label += " (другая раса: " + m.info().race() + ")";
				}
				break;
			}
			case "place":
			{
				if (whatText.isEmpty())
				{
					return fail("сила «" + p.verb() + "»: назови, куда, в item");
				}
				if (here(whatText))
				{
					text = AiPowers.TO_OWNER;
					label = "к хозяину";
					canonical = "ко мне";
					break;
				}
				final Object place = findPoint(whatText);
				if (place instanceof String error)
				{
					return fail(error);
				}
				at = (Point) place;
				label = at.name();
				canonical = at.name();
				break;
			}
			case "text":
			{
				text = clean(whatText);
				canonical = text;
				if (text.isEmpty() && !p.whatOptional())
				{
					return fail("сила «" + p.verb() + "»: нужен текст в item");
				}
				if (text.length() > AiPowers.TEXT_MAX)
				{
					return fail("сила «" + p.verb() + "»: текст длиннее " + AiPowers.TEXT_MAX + " знаков — сократи");
				}
				if (p.verb().equals(AiPowers.GM_VERB))
				{
					text = AiPowers.normalizeCommand(text);
					if (AiPowers.denied(text))
					{
						return fail("команда «" + AiPowers.head(text) + "» запрещена навсегда");
					}
					if (viaPower(text) != null)
					{
						return fail("для «" + AiPowers.head(text) + "» есть своя сила: " + viaPower(text));
					}
					label = text;
					canonical = text;
				}
				else
				{
					label = "«" + text + "»";
					if (p.runBody().contains("{text}") && !p.builtin() && AiSocial.isTranslit())
					{
						text = AiSocial.transliterate(text); // The client shows no Cyrillic.
					}
				}
				break;
			}
			case "enum":
			{
				String value = null;
				for (String v : p.enumValues())
				{
					if (v.equalsIgnoreCase(whatText) || AiKb.norm(v).equals(AiKb.norm(whatText)))
					{
						value = v;
						break;
					}
				}
				if (value == null)
				{
					return fail("сила «" + p.verb() + "»: в item нужно одно из: " + String.join(", ", p.enumValues()));
				}
				text = value;
				label = value;
				canonical = value;
				break;
			}
			case "number":
			{
				try
				{
					id = Integer.parseInt(whatText.replace(" ", ""));
				}
				catch (NumberFormatException e)
				{
					return fail("сила «" + p.verb() + "»: в item нужно число");
				}
				label = String.valueOf(id);
				canonical = label;
				break;
			}
			default:
			{
				break;
			}
		}
		final String shown = shown(p, label, r != null ? n : AiPowers.NO_COUNT, w, f);
		if (danger && (f.targetName() != null) && !f.targetName().isEmpty() && ((w.kind() == WhoKind.OWNER) || (w.kind() == WhoKind.OWNER_TARGET) || (w.kind() == WhoKind.SELF)))
		{
			w = new Who(WhoKind.NAMED, f.targetName()); // Between the question and the "yes" the owner may change his target: the one shown.
		}
		// A dangerous call over an NPC keeps the very one shown (another NPC of the name may be nearer at the "yes").
		final int objectId = danger && (f.targetObjectId() > 0) && (w.kind() != WhoKind.NONE) && (w.kind() != WhoKind.PARTY) ? f.targetObjectId() : 0;
		return new Checked(new Call(p, id, canonical, text, n, w, shown, danger, at, objectId), null);
	}

	/** @return the power to use instead of this GM command ({@link AiPowers#VIA_POWER}), or {@code null} - none */
	static String viaPower(String adminCommand)
	{
		final String h = AiPowers.head(adminCommand);
		if (!AiPowers.listed(h, AiPowers.VIA_POWER))
		{
			return null;
		}
		return h.startsWith("admin_spawn") || h.equals("admin_circlespawn") ? "summon" : "kill, killnear, remove";
	}

	/**
	 * The words the owner says himself (pure): a code phrase of the companions ({@link AiCompanion#phrase}: service, release, modes, the
	 * strong model) and «да» (it would confirm the bot's own dangerous power). The power {@code order} does not relay them to a bot in the
	 * owner's name. «стой» (a no-word: at worst it cancels a question) and «бафнись» are ordinary orders and pass.
	 */
	static boolean ownerOnly(String text, String botName)
	{
		if (text == null)
		{
			return false;
		}
		final var phrase = AiCompanion.phrase(text, botName);
		if (phrase != null)
		{
			switch (phrase)
			{
				case BUFF:
				{
					break;
				}
				default:
				{
					return true;
				}
			}
		}
		return isYes(text);
	}

	// ---------------------------------------------------------------- yes / no

	/** «да», «давай», «точно», «yes», «davai»... ("не уверен" is not a yes, a no-word wins). */
	static boolean isYes(String text)
	{
		if ((text == null) || isNo(text))
		{
			return false;
		}
		final String[] words = AiKb.norm(text).split(" ");
		for (int i = 0; i < words.length; i++)
		{
			if (isWordOf(words[i], YES) && ((i == 0) || !words[i - 1].equals("ne")))
			{
				return true;
			}
		}
		return false;
	}

	/** «нет», «не надо», «отмена», «стой», «no», «net», «otmena». */
	static boolean isNo(String text)
	{
		if (text == null)
		{
			return false;
		}
		if (LATIN_NO.matcher(text).find())
		{
			return true;
		}
		final String q = " " + AiKb.norm(text) + " ";
		for (String n : NO)
		{
			final String nn = AiKb.norm(n);
			if (!nn.isEmpty() && q.contains(" " + nn + " "))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean isWordOf(String word, List<String> list)
	{
		for (String s : list)
		{
			if (AiKb.norm(s).equals(word))
			{
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- journal

	/** One line of {@link AiPowers#journalFile}: time, owner, companion, the call, the outcome. Never throws. */
	static void journal(String owner, String companion, String shown, String outcome)
	{
		try
		{
			final String line = LocalDateTime.now().format(STAMP) + " | owner " + one(owner) + " | companion " + one(companion) + " | " + one(shown) + " | " + one(outcome) + System.lineSeparator();
			final Path file = AiPowers.journalFile;
			synchronized (AiPowers.class)
			{
				if (file.getParent() != null)
				{
					Files.createDirectories(file.getParent());
				}
				Files.writeString(file, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "AiPowers: cannot write the journal", e);
		}
	}

	private static String one(String s)
	{
		return s == null ? "-" : s.replace('\r', ' ').replace('\n', ' ').replace('|', '/');
	}

	private static Checked fail(String error)
	{
		return new Checked(null, error);
	}

	/** The phrase for the question and the journal: «сотворить Sword of Miracles × 1 для Vasya». */
	private static String shown(Power p, String label, int n, Who w, Facts f)
	{
		final StringBuilder sb = new StringBuilder(p.title());
		final String whoName = switch (w.kind())
		{
			case NONE -> "";
			case OWNER -> (f.owner() == null) || f.owner().isEmpty() ? "хозяина" : f.owner();
			case NAMED -> w.name();
			case OWNER_TARGET -> f.targetName() != null ? f.targetName() : "цель хозяина";
			case SELF -> f.targetName() != null ? f.targetName() : "себя";
			case PARTY -> "пати хозяина";
		};
		if (p.whatType().equals("place"))
		{
			return sb.append(' ').append(whoName.isEmpty() ? "" : whoName + " ").append("→ ").append(label).toString();
		}
		if (!label.isEmpty())
		{
			sb.append(' ').append(label);
		}
		if (n != AiPowers.NO_COUNT)
		{
			sb.append(label.isEmpty() ? " " : " × ").append(n);
		}
		if (!whoName.isEmpty())
		{
			sb.append(p.who().equals("player") ? " для " : ": ").append(whoName);
		}
		return sb.toString();
	}

	private static boolean isBoss(String npcType)
	{
		return "RaidBoss".equalsIgnoreCase(npcType) || "GrandBoss".equalsIgnoreCase(npcType);
	}

	/**
	 * The epics of the doubles' map the text names ({@link AiPuppet#epicsByName}: the exact English name or a Russian / transliterated
	 * root; a boss with its namesakes) that the KB knows, in the file's order; none - an empty list. Whether each has a double is asked of
	 * the facade.
	 */
	static List<AiKb.Npc> epicsNamed(String text)
	{
		final List<AiKb.Npc> out = new ArrayList<>();
		for (int id : AiPuppet.epicsByName(text))
		{
			final AiKb.Npc npc = AiKb.getNpc(id);
			if ((npc != null) && !out.contains(npc))
			{
				out.add(npc);
			}
		}
		return out;
	}

	/** The doubles these epics lead to (0 - none - left out): one double for all of them is no ambiguity, any of them is taken. */
	static Set<Integer> doubles(List<AiKb.Npc> epics)
	{
		final Set<Integer> out = new LinkedHashSet<>();
		for (AiKb.Npc npc : epics)
		{
			final int twin = AiPuppet.epicDouble(npc.id());
			if (twin > 0)
			{
				out.add(twin);
			}
		}
		return out;
	}

	/** The first of the epics that has a double, else the first of them (it is refused as an epic without one). */
	private static AiKb.Npc withDouble(List<AiKb.Npc> epics)
	{
		for (AiKb.Npc npc : epics)
		{
			if (AiPuppet.epicDouble(npc.id()) > 0)
			{
				return npc;
			}
		}
		return epics.get(0);
	}

	private static List<String> npcIds(List<AiKb.Npc> npcs)
	{
		final List<String> out = new ArrayList<>();
		for (AiKb.Npc npc : npcs)
		{
			out.add(npc.name() + " (" + npc.id() + ")");
		}
		return out;
	}

	/** «ко мне», «к хозяину», «сюда». */
	private static boolean here(String text)
	{
		for (String w : AiKb.norm(text).split(" "))
		{
			if (HERE_WORDS.contains(w))
			{
				return true;
			}
		}
		return false;
	}

	/** A destination: a place named whole, an NPC by exact name, the clear best place, the only NPC hit; else the error text. */
	private static Object findPoint(String text)
	{
		final List<AiJourney.Scored> places = AiJourney.findPlaces(text, 3);
		if (!places.isEmpty() && (places.get(0).score() >= 100))
		{
			return point(places.get(0).place());
		}
		final List<AiKb.Npc> npcs = AiKb.isReady() ? AiKb.findNpcs(text, 6) : List.of();
		final String q = AiKb.norm(text);
		for (AiKb.Npc npc : npcs)
		{
			if (AiKb.norm(npc.name()).equals(q))
			{
				return new Point(npc.x(), npc.y(), npc.z(), npc.name());
			}
		}
		if (!places.isEmpty() && ((places.size() == 1) || ((places.get(0).score() - places.get(1).score()) >= 10)))
		{
			return point(places.get(0).place());
		}
		if (places.isEmpty() && (AiNpcNames.names(npcs).size() == 1))
		{
			return new Point(npcs.get(0).x(), npcs.get(0).y(), npcs.get(0).z(), npcs.get(0).name());
		}
		final List<String> variants = new ArrayList<>();
		for (AiJourney.Scored s : places)
		{
			variants.add(s.place().name());
		}
		for (String name : AiNpcNames.names(npcs))
		{
			if (variants.size() < 6)
			{
				variants.add(name);
			}
		}
		return variants.isEmpty() ? "места «" + text + "» нет в справке — назови город, место или NPC точно" : "«" + text + "» — несколько мест: " + String.join("; ", variants) + ". Назови одно";
	}

	private static Point point(AiJourney.Place place)
	{
		return new Point(place.x(), place.y(), place.z(), place.name());
	}

	/**
	 * The class a text names (pure): an exact display or enum name, else the only class whose words start with every word of the text.
	 * @param text the model's class name ("Treasure Hunter", "treasure_hunter", "bishop")
	 * @param classes the core's classes
	 */
	static ClassMatch matchClass(String text, List<ClassInfo> classes)
	{
		final String q = AiKb.norm(text == null ? "" : text.replace('_', ' '));
		if (q.isEmpty())
		{
			return new ClassMatch(null, List.of());
		}
		for (ClassInfo c : classes)
		{
			if (AiKb.norm(c.name()).equals(q) || AiKb.norm(c.alias().replace('_', ' ')).equals(q))
			{
				return new ClassMatch(c, List.of());
			}
		}
		final List<ClassInfo> hits = new ArrayList<>();
		for (ClassInfo c : classes)
		{
			if (wordsStart(q, AiKb.norm(c.name())) || wordsStart(q, AiKb.norm(c.alias().replace('_', ' '))))
			{
				hits.add(c);
			}
		}
		if (hits.size() == 1)
		{
			return new ClassMatch(hits.get(0), List.of());
		}
		final List<String> names = new ArrayList<>();
		for (ClassInfo c : hits)
		{
			if (names.size() < 8)
			{
				names.add(c.name());
			}
		}
		return new ClassMatch(null, names);
	}

	/** Every word of {@code q} starts some word of {@code name}. */
	private static boolean wordsStart(String q, String name)
	{
		final String[] nameWords = name.split(" ");
		for (String w : q.split(" "))
		{
			boolean found = false;
			for (String nw : nameWords)
			{
				if (nw.startsWith(w))
				{
					found = true;
					break;
				}
			}
			if (!found)
			{
				return false;
			}
		}
		return true;
	}

	/** Control characters out (the plan step's separator among them), spaces collapsed. */
	static String clean(String text)
	{
		return text.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
	}
}
