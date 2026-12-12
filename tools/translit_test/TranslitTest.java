/*
 * L2_Bot_Build - harness of the translit reader (09.12, ADR-0038 sections 3, 5).
 * AiTranslit: the lines of the owner from the log of 09.12 come out in Cyrillic, English lines stay the same string, names and capitalized
 * words stay Latin inside a converted line, Cyrillic / empty / null / digits are not touched, the switch works, and 40+ Russian phrases
 * written by the table of AiSocial.transliterate (written out by hand below) come back. JDK only: no server, no model.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

public class TranslitTest
{
	private static int _checks;
	private static int _fails;

	private static final Set<String> NAMES = Set.of("claude", "orard", "zarek52");
	private static final Predicate<String> IS_NAME = word -> NAMES.contains(word.toLowerCase(Locale.ROOT));

	/** Lines of the owner (log 09.12) -> the Cyrillic expected for the model. */
	private static final String[][] OWNER =
	{
		{
			"ko mne",
			"ко мне"
		},
		{
			"idi za mnoi",
			"иди за мной"
		},
		{
			"skol'ko adeny tebe nado?",
			"сколько адены тебе надо?"
		},
		{
			"ty stoish na meste",
			"ты стоишь на месте"
		},
		{
			"bafni nas",
			"бафни нас"
		},
		{
			"dai mne 1000000 adeny",
			"дай мне 1000000 адены"
		},
		{
			"Mne nado Adena",
			"Мне надо Adena"
		},
		{
			"dai deneg",
			"дай денег"
		},
		{
			// A capital letter after the end of a sentence is a sentence start, not a name.
			"Privet. Kak dela? Idi za mnoi",
			"Привет. Как дела? Иди за мной"
		},
		{
			"da",
			"да"
		},
		{
			"ko mne tp",
			"ко мне tp"
		},
		{
			"sdelai tp",
			"сделай tp"
		},
		{
			"Privet",
			"Привет"
		},
		{
			"ty gde?",
			"ты где?"
		},
		{
			"uhodi",
			"уходи"
		},
		{
			"bej mobov",
			"бей мобов"
		},
		{
			"Kain istinny bog",
			"Каин истинный бог"
		},
		{
			"idi k Gatekeeper",
			"иди к Gatekeeper"
		},
		{
			"dai mne buff",
			"дай мне buff"
		},
	};

	/** English and game lines: never touched (the same string object comes back). */
	private static final String[] ENGLISH =
	{
		"hello",
		"come here",
		"follow me",
		"buff pls",
		"wtb soulshots",
		"the party is full",
		"where are you?",
		"Claude come",
		"stop",
		"wait",
		"lol",
		"gg wp",
		"i need help",
		"can you buff me",
		"go to town",
		"nice to meet you",
		"where is the gatekeeper",
		"x5 server",
		"lf party",
		"wts sword",
		"ty",
		"ok",
		"no",
		"to",
		"my bad",
		"on my way",
		"thanks bro",
		"let's go",
		"i'm here",
		"don't stop",
		"Valor Morgulis",
	};

	/**
	 * Round trip: a Russian phrase and its translit by the table of AiSocial.transliterate (AiSocial.java:62-63, 873), written by hand:
	 * а a, б b, в v, г g, д d, е e, ё yo, ж zh, з z, и i, й y, к k, л l, м m, н n, о o, п p, р r, с s, т t, у u, ф f, х h, ц ts, ч ch, ш sh,
	 * щ sch, ъ ', ы y, ь ', э e, ю yu, я ya; the first capital stays capital.
	 * TOLERANCE (the forward table loses these letters): е = ё = э and ъ = ь everywhere; и / й / ы - only inside the words of RARE_IY.
	 */
	private static final String[][] ROUND =
	{
		{
			"привет, как дела?",
			"privet, kak dela?"
		},
		{
			"иди за мной",
			"idi za mnoy"
		},
		{
			"стой здесь",
			"stoy zdes'"
		},
		{
			"сколько тебе надо?",
			"skol'ko tebe nado?"
		},
		{
			"дай мне денег",
			"day mne deneg"
		},
		{
			"ты где?",
			"ty gde?"
		},
		{
			"я тут",
			"ya tut"
		},
		{
			"пойдём в город",
			"poydyom v gorod"
		},
		{
			"уходи отсюда",
			"uhodi otsyuda"
		},
		{
			"помоги мне",
			"pomogi mne"
		},
		{
			"бей мобов",
			"bey mobov"
		},
		{
			"жди меня здесь",
			"zhdi menya zdes'"
		},
		{
			"я устал, давай отдохнём",
			"ya ustal, davay otdohnyom"
		},
		{
			"хорошо, иду",
			"horosho, idu"
		},
		{
			"спасибо за бафы",
			"spasibo za bafy"
		},
		{
			"где ты сейчас?",
			"gde ty seychas?"
		},
		{
			"мне нужны банки",
			"mne nuzhny banki"
		},
		{
			"купи мне заряды",
			"kupi mne zaryady"
		},
		{
			"сколько стоит этот меч?",
			"skol'ko stoit etot mech?"
		},
		{
			"почему ты стоишь?",
			"pochemu ty stoish'?"
		},
		{
			"я не знаю",
			"ya ne znayu"
		},
		{
			"давай быстрее",
			"davay bystree"
		},
		{
			"кто там?",
			"kto tam?"
		},
		{
			"иди сюда быстро",
			"idi syuda bystro"
		},
		{
			"это мой друг",
			"eto moy drug"
		},
		{
			"хочешь пойти со мной?",
			"hochesh' poyti so mnoy?"
		},
		{
			"можно мне тоже?",
			"mozhno mne tozhe?"
		},
		{
			"у меня нет банок",
			"u menya net banok"
		},
		{
			"подожди немного",
			"podozhdi nemnogo"
		},
		{
			"ты меня слышишь?",
			"ty menya slyshish'?"
		},
		{
			"спасибо, друг",
			"spasibo, drug"
		},
		{
			"куда ты идёшь?",
			"kuda ty idyosh'?"
		},
		{
			"мы идём на босса",
			"my idyom na bossa"
		},
		{
			"это отличная работа",
			"eto otlichnaya rabota"
		},
		{
			"сегодня хорошая погода",
			"segodnya horoshaya pogoda"
		},
		{
			"я хочу новый меч",
			"ya hochu novyy mech"
		},
		{
			"мне нужна броня",
			"mne nuzhna bronya"
		},
		{
			"пошли вместе",
			"poshli vmeste"
		},
		{
			"где здесь кузнец?",
			"gde zdes' kuznets?"
		},
		{
			"давай вместе убьём босса",
			"davay vmeste ub'yom bossa"
		},
		{
			"он ушёл в город",
			"on ushyol v gorod"
		},
		{
			"вставай, пора идти",
			"vstavay, pora idti"
		},
		{
			"у меня щит и меч",
			"u menya schit i mech"
		},
		{
			"мне нужен хил",
			"mne nuzhen hil"
		},
		{
			"съешь ещё немного",
			"s'esh' eschyo nemnogo"
		},
		{
			"Привет, ты готов?",
			"Privet, ty gotov?"
		},
		{
			"что ты делаешь?",
			"chto ty delaesh'?"
		},
		{
			"я тебя не понял",
			"ya tebya ne ponyal"
		},
		{
			"дай мне банки, пожалуйста",
			"day mne banki, pozhaluysta"
		},
		{
			"держись, я иду",
			"derzhis', ya idu"
		},
		{
			"почему ты молчишь?",
			"pochemu ty molchish'?"
		},
		{
			"уровень у меня маленький",
			"uroven' u menya malen'kiy"
		},
		{
			"выходи из города быстро",
			"vyhodi iz goroda bystro"
		},
		{
			"ещё раз",
			"eschyo raz"
		},
	};

	/** Words where и / й / ы may differ after the round trip (rare words the letter table cannot tell). Empty: none is needed now. */
	private static final Set<String> RARE_IY = Set.of();

	private static void check(String what, boolean ok)
	{
		_checks++;
		if (!ok)
		{
			_fails++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void same(String what, Object expected, Object actual)
	{
		final boolean ok = (expected == null) ? (actual == null) : expected.equals(actual);
		check(what + " (expected " + expected + ", got " + actual + ")", ok);
	}

	public static void main(String[] args)
	{
		try
		{
			owner();
			english();
			names();
			untouched();
			switchOff();
			roundTrip();
			examples();
		}
		catch (Throwable e)
		{
			e.printStackTrace(System.out);
			_fails++;
		}
		if (_fails == 0)
		{
			System.out.println("ALL OK, " + _checks);
			System.exit(0);
		}
		System.out.println("FAILED " + _fails + " of " + _checks);
		System.exit(1);
	}

	private static void owner()
	{
		for (String[] pair : OWNER)
		{
			check("looks Russian: " + pair[0], AiTranslit.looksRussian(pair[0], IS_NAME));
			same("read: " + pair[0], pair[1], AiTranslit.read(pair[0], IS_NAME));
		}
		// A typo of the owner: the meaning ("... за мной") must survive.
		final String typo = AiTranslit.read("iidi za mnoy", IS_NAME);
		check("typo 'iidi za mnoy' ends with 'за мной' (got " + typo + ")", typo.endsWith("за мной"));
		// A code phrase: not required to convert, must not be spoiled - kept as is.
		same("code phrase kept", "Valor Morgulis", AiTranslit.read("Valor Morgulis", IS_NAME));
	}

	private static void english()
	{
		for (String line : ENGLISH)
		{
			check("not Russian: " + line, !AiTranslit.looksRussian(line, IS_NAME));
			check("same object back: " + line, AiTranslit.read(line, IS_NAME) == line);
		}
	}

	private static void names()
	{
		same("name first", "Orard иди сюда", AiTranslit.read("Orard idi suda", IS_NAME));
		same("name in the middle", "Claude, иди ко мне", AiTranslit.read("Claude, idi ko mne", IS_NAME));
		same("lower-case name", "orard иди сюда", AiTranslit.read("orard idi suda", IS_NAME));
		same("name with digits", "Zarek52 бей мобов", AiTranslit.read("Zarek52 bej mobov", IS_NAME));
		same("word with digits", "дай мне x5 банки", AiTranslit.read("dai mne x5 banki", IS_NAME));
		same("capitalized word stays", "иди к Orard и Zarek", AiTranslit.read("idi k Orard i Zarek", null));
		same("null isName works", "ко мне", AiTranslit.read("ko mne", null));
		same("first word all capitals", "ИДИ сюда", AiTranslit.read("IDI suda", null));
	}

	private static void untouched()
	{
		final String cyrillic = "привет, иди сюда";
		check("Cyrillic same object", AiTranslit.read(cyrillic, IS_NAME) == cyrillic);
		final String mixed = "idi сюда";
		check("any Cyrillic letter - same object", AiTranslit.read(mixed, IS_NAME) == mixed);
		final String empty = "";
		check("empty same object", AiTranslit.read(empty, IS_NAME) == empty);
		check("null stays null", AiTranslit.read(null, IS_NAME) == null);
		check("null not Russian", !AiTranslit.looksRussian(null, IS_NAME));
		same("toCyrillic null", null, AiTranslit.toCyrillic(null, IS_NAME));
		for (String line : new String[]
		{
			"1000000",
			"123 456",
			"!!!",
			"?",
			"   ",
			"tp",
			"ok tp"
		})
		{
			check("no words / only shorthand - same object: '" + line + "'", AiTranslit.read(line, IS_NAME) == line);
		}
	}

	private static void switchOff()
	{
		AiTranslit.setEnabled(false);
		try
		{
			final String line = "ko mne";
			check("switched off - same object", AiTranslit.read(line, IS_NAME) == line);
			check("switched off - looksRussian is still pure", AiTranslit.looksRussian(line, IS_NAME));
			same("switched off - toCyrillic is still pure", "ко мне", AiTranslit.toCyrillic(line, IS_NAME));
		}
		finally
		{
			AiTranslit.setEnabled(true);
		}
		same("switched on again", "ко мне", AiTranslit.read("ko mne", IS_NAME));
	}

	private static void roundTrip()
	{
		check("40+ round-trip phrases (" + ROUND.length + ")", ROUND.length >= 40);
		for (String[] pair : ROUND)
		{
			final String back = AiTranslit.read(pair[1], IS_NAME);
			check("round trip: " + pair[1] + " -> " + back + " (want " + pair[0] + ")", tolerant(pair[0]).equals(tolerant(back)) || rareOnly(pair[0], back));
		}
	}

	/** е = ё = э, ъ = ь (the forward table writes them the same). */
	private static String tolerant(String text)
	{
		return text.replace('ё', 'е').replace('э', 'е').replace('Ё', 'Е').replace('Э', 'Е').replace('ъ', 'ь');
	}

	/** и / й / ы differ only inside the words of RARE_IY. */
	private static boolean rareOnly(String want, String got)
	{
		final String[] a = tolerant(want).split(" ");
		final String[] b = tolerant(got).split(" ");
		if (a.length != b.length)
		{
			return false;
		}
		for (int i = 0; i < a.length; i++)
		{
			if (a[i].equals(b[i]))
			{
				continue;
			}
			if (!RARE_IY.contains(a[i]) || !iy(a[i]).equals(iy(b[i])))
			{
				return false;
			}
		}
		return true;
	}

	private static String iy(String word)
	{
		return word.replace('й', 'и').replace('ы', 'и');
	}

	/** Prints the examples "was -> became" for the report (not checks). */
	private static void examples()
	{
		for (String line : new String[]
		{
			"skol'ko adeny tebe nado?",
			"iidi za mnoy",
			"Mne nado Adena",
			"ty stoish na meste",
			"Kain istinny bog",
			"Orard idi suda",
			"dai mne buff",
			"vyhodi iz goroda bystro",
			"uroven' u menya malen'kiy",
			"s'esh' eschyo nemnogo",
			"come here",
			"Valor Morgulis"
		})
		{
			System.out.println("EXAMPLE: " + line + " -> " + AiTranslit.read(line, IS_NAME));
		}
	}
}
