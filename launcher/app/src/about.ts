// The pages "About" and "Support the project": their addresses, the people and the ways to support them are in about.json, and the core opens an address by its id
// from the same file (src-tauri\src\links.rs). No DOM and no React here: tests\about.test.ts runs it.
import about from "./about.json" with { type: "json" };
import type { Lang } from "./i18n";

export type LinkId = "project" | "guide" | "telegram";

export interface Person {
	name: string;
	/** What he does in the project. */
	role: Record<Lang, string>;
}

/** Either a page that opens in the browser or a number to copy. */
export interface Support {
	id: string;
	name: Record<Lang, string>;
	note: Record<Lang, string>;
	url?: string;
	/** As the player reads it: a card has spaces between its fours. */
	number?: string;
}

export const LINKS = about.links as { id: LinkId; url: string }[];
export const PEOPLE = about.people as Person[];
export const SUPPORT = about.support as Support[];

/** Shown when the browser did not open: the player can type it himself. */
export function addressOf(id: string): string | null {
	return [...LINKS, ...SUPPORT].find((link) => link.id === id)?.url ?? null;
}

/** What goes to the clipboard: a bank or a wallet may take the number only without the spaces. */
export function toCopy(number: string): string {
	return number.replace(/\s/g, "");
}
