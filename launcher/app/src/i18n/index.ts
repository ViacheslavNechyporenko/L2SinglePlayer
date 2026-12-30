import { createContext, useContext } from "react";
import { en } from "./en";
import { hiddenEn } from "./hiddenEn";
import { hiddenRu } from "./hiddenRu";
import { ru } from "./ru";

export type Lang = "ru" | "en";
export type WordKey = keyof typeof ru;
export type WordArgs = Record<string, unknown>;
export type Translate = (key: WordKey, args?: WordArgs) => string;

const WORDS: Record<Lang, Record<WordKey, string>> = { ru, en };
/** Instead of the same key while the windows of the servers are hidden; most keys have no line here. */
const HIDDEN: Record<Lang, Partial<Record<WordKey, string>>> = { ru: hiddenRu, en: hiddenEn };
const STORAGE_KEY = "l2sp.lang";

export function isWordKey(key: string): key is WordKey {
	return Object.hasOwn(ru, key);
}

const NUMBERS: Record<Lang, Intl.NumberFormat> = {
	ru: new Intl.NumberFormat("ru", { maximumFractionDigits: 1, useGrouping: false }),
	en: new Intl.NumberFormat("en", { maximumFractionDigits: 1, useGrouping: false }),
};

/**
 * Puts the arguments into {places}; a number gets the decimal sign of the language; a list is joined with commas, its known part ids ("part.*") become words.
 * hidden - the windows of the servers are hidden: the key is said by its other line if it has one.
 */
export function translate(lang: Lang, key: WordKey, args: WordArgs = {}, hidden = false): string {
	const word = (value: unknown): string => {
		if (Array.isArray(value)) {
			return value.map(word).join(", ");
		}
		if (typeof value === "number") {
			return NUMBERS[lang].format(value);
		}
		const part = `part.${String(value)}`;
		return isWordKey(part) ? WORDS[lang][part] : String(value);
	};
	const text = (hidden ? HIDDEN[lang][key] : undefined) ?? WORDS[lang][key];
	return text.replace(/\{(\w+)\}/g, (place, name: string) => (name in args ? word(args[name]) : place));
}

function isLang(value: string | null): value is Lang {
	return value === "ru" || value === "en";
}

/** The language chosen before, else the one of the system. */
export function initialLang(): Lang {
	if (import.meta.env.DEV) {
		const asked = new URLSearchParams(location.search).get("lang");
		if (isLang(asked)) {
			return asked;
		}
	}
	const saved = localStorage.getItem(STORAGE_KEY);
	if (isLang(saved)) {
		return saved;
	}
	return navigator.language.toLowerCase().startsWith("ru") ? "ru" : "en";
}

export function saveLang(lang: Lang): void {
	localStorage.setItem(STORAGE_KEY, lang);
}

export const LangContext = createContext<Lang>("ru");
/** The windows of the servers are hidden (windows.ts showsServerWindows). */
export const HiddenWindowsContext = createContext(false);

/** The only way of a page to its words, so what is said of the windows is chosen for all of them here. */
export function useWords(): { lang: Lang; t: Translate } {
	const lang = useContext(LangContext);
	const hidden = useContext(HiddenWindowsContext);
	return { lang, t: (key, args) => translate(lang, key, args, hidden) };
}
