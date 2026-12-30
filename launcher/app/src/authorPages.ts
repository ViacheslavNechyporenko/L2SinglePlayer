// The rules of the author's page settings.html (src\aibots\web\settings.js) that the screen "Settings" repeats (ADR-2001): its tabs,
// the words of a key, the blocks of the tab "server", the lines of the Seven Signs, of the goods and of the crystallization, what an action came to. No React and no
// DOM: tests\authorPages.test.ts holds the Russian lines against the author's own functions, tests\authorSettingsPage.test.ts guards
// what his page has.
import { authorTabs, isMix, parseNumber, usedNumber, type Row } from "./authorSettings";
import author from "./i18n/author.ru.json" with { type: "json" };
import { isWordKey, translate, type Lang, type WordKey } from "./i18n/index";
import { authorEn } from "./i18n/settingsEn";
import type { Check, PageName, Pages } from "./project";
import {
	nextPeriod,
	priceProblem,
	priceText,
	signsCan,
	spanOf,
	type ActionResult,
	type CrystalsPart,
	type Good,
	type SignsPart,
	type TradersPart,
} from "./worldState";

export const DASH = "—";

// ------------------------------------------------------------------------------------------------------------------- the tabs

export type PageTab = "server" | "traders" | "bots" | "phantoms" | "other";

/** The tabs of the page in the order of the author; the keys of "ai" are on the screen "Intelligence". */
export const PAGE_TABS: PageTab[] = ["server", "traders", "bots", "phantoms"];

/** "Other" only with a key of a tab the launcher does not know. */
export function pageTabs(rows: Row[]): PageTab[] {
	return authorTabs(rows).includes("other") ? [...PAGE_TABS, "other"] : PAGE_TABS;
}

// ------------------------------------------------------------------------------------------------------------ the words of a key

export interface SettingWords {
	title: string;
	hint: string;
}

const MIX = "Mix";
const LABELS_RU: Record<string, SettingWords> = author.LABELS;
const LABELS_EN: Record<string, SettingWords> = authorEn.LABELS;
const GROUPS_RU: Record<string, string[]> = author.MIX_GROUPS;
const GROUPS_EN: Record<string, string> = authorEn.MIX_GROUPS;

function ownOf<T>(all: Record<string, T>, key: string): T | null {
	return Object.hasOwn(all, key) ? all[key]! : null;
}

/** The share of a group of classes: its name and its professions (the author makes his words the same way). */
function mixEn(key: string): SettingWords | null {
	const group = key.startsWith(MIX) ? key.slice(MIX.length) : "";
	const word = ownOf(GROUPS_EN, group);
	const professions = ownOf(GROUPS_RU, group)?.[1];
	return word && professions ? { title: `${authorEn.MIX_TITLE}${word}`, hint: `${professions}. ${authorEn.MIX_HINT}` } : null;
}

/** The author's words first, then the launcher's; null - nobody has any: the key and the comment of life.ini are shown. */
export function settingWords(lang: Lang, key: string): SettingWords | null {
	const words = lang === "ru" ? ownOf(LABELS_RU, key) : (ownOf(LABELS_EN, key) ?? mixEn(key));
	if (words) {
		return words;
	}
	const title = `setting.${key}.title`;
	const hint = `setting.${key}.hint`;
	return isWordKey(title) && isWordKey(hint) ? { title: translate(lang, title), hint: translate(lang, hint) } : null;
}

export function settingTitle(lang: Lang, key: string): string {
	return settingWords(lang, key)?.title ?? key;
}

/** Under the name: the key itself, and that life.ini has no value of it; null - the name is the key, and it has a value. */
export function keyLine(lang: Lang, row: Row): string | null {
	const none = row.value === null || row.value === "";
	if (settingWords(lang, row.key) === null) {
		return none ? translate(lang, "setting-key.noValue") : null;
	}
	return none ? `${row.key} — ${translate(lang, "setting-key.noValue")}` : row.key;
}

/** What part of the new bots each group of classes gets, in percent, of the values in the file; null - the sum is 0 or not known. */
export function mixShares(rows: Row[]): Map<string, number | null> {
	const weights = rows.filter(isMix).map((row): [string, number | null] => {
		const value = parseNumber(row.value ?? "");
		return [row.key, value === null ? null : row.bounds ? usedNumber(value, row.bounds) : value];
	});
	const sum = weights.reduce((all, [, weight]) => all + (weight ?? 0), 0);
	const known = sum > 0 && weights.every(([, weight]) => weight !== null);
	return new Map(weights.map(([key, weight]) => [key, known ? ((weight ?? 0) / sum) * 100 : null]));
}

/** "12,5 %"; null - the key is not a share. */
export function shareText(lang: Lang, shares: Map<string, number | null>, key: string): string | null {
	const share = shares.get(key);
	return share === undefined ? null : share === null ? DASH : translate(lang, "mix.share", { share });
}

// ------------------------------------------------------------------------------------------------- the blocks of the tab "server"

export interface Block {
	/** The heading of the author: blockTitle says it. */
	title: string;
	rows: Row[];
}

const BLOCKS_EN: Record<string, string> = authorEn.SERVER_BLOCKS;

/**
 * The keys of the tab "server" under the headings of the author (blocksOf of his page): a block has its keys in his order, one without
 * a key is left out, and a key no block names goes to the last block, before its own.
 */
export function blocksOf(rows: Row[], blocks: { title: string; keys: string[] }[] = author.SERVER_BLOCKS): Block[] {
	const named = new Set(blocks.flatMap(({ keys }) => keys));
	const rest = rows.filter((row) => !named.has(row.key));
	return blocks
		.map(({ title, keys }, index) => {
			const own = keys.flatMap((key) => rows.find((row) => row.key === key) ?? []);
			return { title, rows: index === blocks.length - 1 ? [...rest, ...own] : own };
		})
		.filter((block) => block.rows.length > 0);
}

/** The blocks with a page of their own, by the key of the block: the server fills it, the launcher opens it in the browser. */
export const BLOCK_PAGES: Record<string, { page: PageName; word: WordKey }> = {
	GmShop: { page: "gmShop", word: "gmShop.page" },
	NpcBuffer: { page: "buffer", word: "buffer.page" },
};

export function blockPages(rows: Row[]): { page: PageName; word: WordKey }[] {
	return rows.flatMap(({ key }) => ownOf(BLOCK_PAGES, key) ?? []);
}

/** First the world has to be woken: the button says so itself. */
const SLEEPS: Pages["state"][] = ["asleep", "neverStarted"];

/** A button that opens a page of the server: only the pressed one says "Opening", and a closed one gives the true reason. No state - it is not known yet. */
export function pageLook(state: Pages["state"] | null, { busy, opening }: Pick<Check, "busy" | "opening">, page: PageName): { open: boolean; opens: boolean; sleeps: boolean; why: WordKey } {
	const waits = state === "open" && busy !== null && busy !== "page";
	return {
		open: state === "open" && busy === null,
		opens: opening === page,
		sleeps: state !== null && SLEEPS.includes(state),
		why: waits ? "author.reason.busy" : `page.state.${state ?? "unknown"}`,
	};
}

/** A heading the launcher has no English for is shown as the author writes it. */
export function blockTitle(lang: Lang, title: string): string {
	return lang === "ru" ? title : (ownOf(BLOCKS_EN, title) ?? title);
}

// ------------------------------------------------------------------------------------------------------------- the Seven Signs

const PERIODS: Record<Lang, string[]> = { ru: author.SIGNS_PERIODS, en: authorEn.SIGNS_PERIODS };

/** "2 д 3 ч", "3 ч 15 мин", "15 мин". */
export function spanText(lang: Lang, minutes: number | null | undefined): string {
	const span = spanOf(minutes);
	if (!span) {
		return DASH;
	}
	return translate(lang, span.days > 0 ? "span.days" : span.hours > 0 ? "span.hours" : "span.minutes", { ...span });
}

/** The week in one line; no part of it - "not known". */
export function signsLine(lang: Lang, signs: SignsPart | null | undefined): string {
	if (!signs) {
		return translate(lang, "signs.unknown");
	}
	const known = nextPeriod(signs) === null ? null : PERIODS[lang][signs.period!]!;
	return translate(lang, "signs.now", {
		period: known ?? translate(lang, "signs.period", { name: signs.name || String(signs.period ?? DASH) }),
		cycle: signs.cycle ?? DASH,
		span: spanText(lang, signs.minutes),
	});
}

/** The question before the next period: what comes, and what it resets. */
export function signsNextAsk(lang: Lang, signs: SignsPart | null | undefined): string {
	const next = nextPeriod(signs);
	const lines = [translate(lang, "signs.askNext")];
	if (next !== null) {
		lines.push(translate(lang, "signs.askNext.will", { period: PERIODS[lang][next]! }));
		if (next === 0) {
			lines.push(translate(lang, "signs.askNext.reset"));
		}
	}
	return lines.join(" ");
}

/** Why "next period" is closed; null - it is not, or the state is not known. */
export function signsNextNote(lang: Lang, signs: SignsPart | null | undefined): string | null {
	return signsCan(signs).keeper ? translate(lang, "signs.keeper") : null;
}

// ---------------------------------------------------------------------------------------------------------------- the traders

export interface Line {
	text: string;
	tone: "tone-ok" | "tone-attention" | "tone-error" | "tone-quiet";
}

/** Whether the goods are on sale now. */
export function tradersHead(lang: Lang, traders: TradersPart | null | undefined): Line {
	if (!traders) {
		return { text: translate(lang, "traders.none"), tone: "tone-error" };
	}
	return traders.open === true
		? { text: translate(lang, "traders.open"), tone: "tone-ok" }
		: { text: translate(lang, "traders.closed"), tone: "tone-attention" };
}

/** The rate of adena the prices of the server follow. */
export function rateLine(lang: Lang, traders: TradersPart): string {
	const rate = traders.adenaRate;
	if (typeof rate !== "number" || !Number.isFinite(rate)) {
		return translate(lang, "traders.rateUnknown");
	}
	// As text: a number would lose what follows its first decimal.
	return translate(lang, "traders.rate", { rate: String(rate).replace(".", lang === "ru" ? "," : ".") });
}

export function priceOrDash(price: number | null | undefined): string {
	return priceText(price) ?? DASH;
}

export function goodName(lang: Lang, good: Good): string {
	return good.name || translate(lang, "traders.item");
}

/** Under the price of now: counted by the server, or the owner's own; null - it has no price. */
export function priceKind(lang: Lang, good: Good): string | null {
	if (priceText(good.live) === null) {
		return null;
	}
	return translate(lang, typeof good.price === "number" ? "traders.kindOwn" : "traders.kindAuto");
}

/** What is wrong with a typed price; the server checks it again, and its refusal is what counts. null - looks fine. */
export function priceHint(lang: Lang, text: string, ref: number | undefined): string | null {
	const problem = priceProblem(text, ref);
	return problem && translate(lang, `traders.price.${problem}`, { ref: priceOrDash(ref) });
}

/** Such a price cannot be sent at all: the core of the launcher takes 1 to 10 digits. The rest is for the server to refuse. */
export function priceFits(text: string): boolean {
	const problem = priceProblem(text, undefined);
	return problem === null || problem === "zero";
}

/** The number of an item as typed; null - it is not one (world_action.rs ID_MAX). */
export function itemId(text: string): number | null {
	const plain = text.trim();
	const id = /^\d{1,10}$/.test(plain) ? Number(plain) : 0;
	return id > 0 && id <= 2_147_483_647 ? id : null;
}

// -------------------------------------------------------------------------------------------------------- the crystallization

/** The list of the owner in one line; no part of it - "not known". */
export function crystalsLine(lang: Lang, crystals: CrystalsPart | null | undefined): string {
	if (!crystals) {
		return translate(lang, "crystals.unknown");
	}
	const { enabled, listed, orders, read, error } = crystals;
	const lines = [
		translate(lang, enabled === true ? "crystals.on" : "crystals.off"),
		translate(lang, "crystals.counts", { listed: listed ?? DASH, orders: orders ?? DASH }),
	];
	if (read) {
		lines.push(translate(lang, "crystals.read", { time: read }));
	}
	if (error) {
		lines.push(translate(lang, "crystals.error", { error }));
	}
	return lines.join(" ");
}

// ----------------------------------------------------------------------------------------------------- what an action came to

export interface ActionWords {
	done: WordKey;
	/** Done, and the server says something against it: with the place {text}. */
	warning: WordKey;
}

export function resultLine(lang: Lang, result: ActionResult, words: ActionWords): Line {
	if (result.kind === "rejected") {
		const reason = `author.reason.${result.reason}`;
		return {
			text: isWordKey(reason) ? translate(lang, reason) : translate(lang, "acted.rejected", { details: result.reason }),
			tone: "tone-error",
		};
	}
	const { outcome, warning } = result;
	switch (outcome.kind) {
		case "saved":
			return warning
				? { text: translate(lang, words.warning, { text: warning }), tone: "tone-error" }
				: { text: translate(lang, words.done), tone: "tone-ok" };
		case "refused":
			return {
				text: outcome.text.trim() === "" ? translate(lang, "author.outcome.refusedSilent") : translate(lang, "author.outcome.refused", { text: outcome.text }),
				tone: "tone-error",
			};
		case "notSent":
			return { text: translate(lang, "author.outcome.notSent"), tone: "tone-attention" };
		default:
			return { text: translate(lang, `acted.${outcome.kind}`), tone: "tone-attention" };
	}
}

// ---------------------------------------------------------------------------------------------------------------------- texts

/** The parts of a text; what stands between ` and ` is code. */
export function pieces(text: string): { text: string; code: boolean }[] {
	return text
		.split("`")
		.map((piece, index) => ({ text: piece, code: index % 2 === 1 }))
		.filter((piece) => piece.text !== "");
}
