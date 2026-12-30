// The rules of the screen "Intelligence" (ADR-2001): the author's page ai.html laid out on five tabs. What a tab needs, the search
// in the list of the bots, who spends the tokens, the settings of the cloud, how a number and a moment are shown. No DOM and no
// words of the player here: tests\mind.test.ts; the words are in i18n\mindRu.ts and mindEn.ts.
import type { ScreenState, View } from "./authorSettings";
import { cloudMode, countOf, type AgentGuide, type BotLine, type BotList, type CloudPart, type Companion, type WorldParts } from "./worldState";

export const MIND_TABS = ["bots", "cloud", "mentor", "companions", "local"] as const;
export type MindTab = (typeof MIND_TABS)[number];

// ------------------------------------------------------------------------------------------------------- what a tab stands on

/** The parts of the state on a tab. "bots" asks the server for its list itself, "local" works without the server. */
const TAB_PARTS: Record<MindTab, (keyof WorldParts)[]> = {
	bots: [],
	cloud: ["cloud"],
	mentor: ["tutor", "agent"],
	companions: ["modes", "companions", "puppets", "banter", "voice"],
	local: [],
};

export type Need =
	| { kind: "loading" }
	| { kind: "failed"; details: string }
	/** What stands in the way of the live world. */
	| { kind: Exclude<ScreenState, "live">; port: number | null }
	/** The server knows none of the parts of the tab: it is older than the launcher. */
	| { kind: "old" };

/** Why a tab of the live world has nothing to show; null - it has. */
export function needOf(view: View | null, failure: string | null, tab: MindTab): Need | null {
	if (tab === "local") {
		return null;
	}
	if (!view) {
		return failure === null ? { kind: "loading" } : { kind: "failed", details: failure };
	}
	const { state, port, parts } = view.settings;
	if (state !== "live") {
		return { kind: state, port };
	}
	if (!parts) {
		return { kind: "noSettings", port };
	}
	const names = TAB_PARTS[tab];
	return names.length > 0 && names.every((name) => parts[name] === undefined) ? { kind: "old" } : null;
}

// ------------------------------------------------------------------------------------------------------------------- the bots

export type ModelFilter = "all" | "cloud" | "local";
export const MODEL_FILTERS: ModelFilter[] = ["all", "cloud", "local"];

/** A part of the name in any case, and the model. */
export function fitsSearch(bot: BotLine, query: string, filter: ModelFilter): boolean {
	const model = filter === "all" || (bot.cloud === true) === (filter === "cloud");
	return model && bot.name.toLowerCase().includes(query.trim().toLowerCase());
}

/**
 * The rows of a list. `held` - the rows on view while the mouse or the keyboard is on them: they keep their places and only say
 * what is new of them, because a second press must not fall on another bot. null - a fresh list.
 */
export function steadyRows(held: BotLine[] | null, all: BotLine[], fits: (bot: BotLine) => boolean): BotLine[] {
	if (!held) {
		return all.filter(fits);
	}
	const now = new Map(all.map((bot) => [bot.name, bot]));
	return held.map((bot) => now.get(bot.name) ?? bot);
}

/** The height of a row of the list of all bots, in pixels: mind.css ".mind-all" keeps to it. */
export const ROW_HEIGHT = 36;
/** Rows drawn beyond both edges, and the step in which the drawn part moves: a small scroll draws nothing anew. */
const ROWS_SPARE = 10;

/** Which rows are drawn: [first, end). `above` - pixels of the list over the upper edge of the panel (below 0 - none yet). */
export function drawnRows(above: number, height: number, count: number): [number, number] {
	const first = Math.floor(above / ROW_HEIGHT / ROWS_SPARE) * ROWS_SPARE - ROWS_SPARE;
	const end = Math.ceil((above + height) / ROW_HEIGHT / ROWS_SPARE) * ROWS_SPARE + ROWS_SPARE;
	const from = Math.min(Math.max(0, first), Math.max(0, count - ROWS_SPARE));
	return [from, Math.max(from, Math.min(count, end))];
}

export interface RestSpent {
	/** The biggest first, up to 10. */
	bots: BotLine[];
	more: number;
	/** The tests of the connection and the bots that are gone. */
	tokens: number;
	usd: number;
}

const REST_SHOWN = 10;

/** What went today not to the bots with the cloud model; null - nothing. */
export function restSpent({ bots, restTokens, restUsd }: BotList): RestSpent | null {
	const past = bots.filter((bot) => bot.cloud !== true && (bot.dayTokens ?? 0) > 0).sort((a, b) => b.dayTokens! - a.dayTokens!);
	if (past.length === 0 && !(restTokens > 0)) {
		return null;
	}
	return { bots: past.slice(0, REST_SHOWN), more: Math.max(0, past.length - REST_SHOWN), tokens: restTokens, usd: restUsd };
}

export interface Spenders {
	kind: "off" | "notReady" | "chosen" | "nobody" | "all";
	/** The bots with the cloud model, up to 8. */
	names: string[];
	more: number;
	reason: string | null;
}

const NAMES_SHOWN = 8;

/** Who can spend the tokens now; null - not known yet. */
export function spendersOf(cloud: CloudPart | null | undefined, bots: BotLine[] | null): Spenders | null {
	const mode = cloudMode(cloud);
	if (!cloud || mode === null || !bots) {
		return null;
	}
	const on = bots.filter((bot) => bot.cloud === true).map((bot) => bot.name);
	const kind = mode === "off" ? "off" : cloud.ready !== true ? "notReady" : mode === "all" ? "all" : on.length > 0 ? "chosen" : "nobody";
	return { kind, names: on.slice(0, NAMES_SHOWN), more: Math.max(0, on.length - NAMES_SHOWN), reason: cloud.reason ?? null };
}

// -------------------------------------------------------------------------------------------------- the settings of the cloud

export interface CloudField {
	/** The key of life.ini; its words are "mind.field.<key>". */
	key: string;
	/** The tab it stands on: the cloud itself, or the mentor and the agent. */
	group: "cloud" | "mentor";
	/** "model" - a text with the loaded list of the models. */
	kind: "text" | "number" | "choice" | "switch" | "model";
	choices?: string[];
	/** It has a line under it: "mind.field.<key>.hint". */
	hint?: boolean;
	/** The price that works now stands in the hint. */
	price?: "price" | "strongPrice";
}

/** The form of the author's page, in his order (data-ini of ai.html: tests\authorAiPage.test.ts). */
export const CLOUD_FIELDS: CloudField[] = [
	{ key: "CloudKind", group: "cloud", kind: "choice", choices: ["anthropic", "openai"] },
	{ key: "CloudUrl", group: "cloud", kind: "text" },
	{ key: "CloudModel", group: "cloud", kind: "model" },
	{ key: "CloudStrongModel", group: "cloud", kind: "model", hint: true },
	{ key: "CloudEffort", group: "cloud", kind: "choice", choices: ["low", "medium", "high", "xhigh", "max"] },
	{ key: "CloudTimeoutSeconds", group: "cloud", kind: "number" },
	{ key: "CloudStrongMinutes", group: "cloud", kind: "number" },
	{ key: "CloudTokensPerHour", group: "cloud", kind: "number", hint: true },
	{ key: "CloudTokensPerDay", group: "cloud", kind: "number", hint: true },
	{ key: "CloudUsdPerDay", group: "cloud", kind: "number", hint: true },
	{ key: "CloudTutorUsdPerHour", group: "mentor", kind: "number", hint: true },
	{ key: "CloudTutorUsdPerDay", group: "mentor", kind: "number", hint: true },
	{ key: "CloudTutorDrives", group: "mentor", kind: "number", hint: true },
	{ key: "CloudAgent", group: "mentor", kind: "switch", hint: true },
	{ key: "CloudAgentSteps", group: "mentor", kind: "number", hint: true },
	{ key: "CloudPriceIn", group: "cloud", kind: "number", hint: true, price: "price" },
	{ key: "CloudPriceOut", group: "cloud", kind: "number", hint: true },
	{ key: "CloudStrongPriceIn", group: "cloud", kind: "number", hint: true, price: "strongPrice" },
	{ key: "CloudStrongPriceOut", group: "cloud", kind: "number", hint: true },
];

/** The value of a field as the server has it; null - the server does not give it. */
export function cloudValue(cloud: CloudPart, key: string): string | null {
	const fallback: Record<string, string | number | undefined> = {
		CloudKind: cloud.kind,
		CloudUrl: cloud.url,
		CloudModel: cloud.model,
		CloudStrongModel: cloud.strongModel,
		CloudEffort: cloud.effort,
		CloudTimeoutSeconds: cloud.timeoutSeconds,
		CloudStrongMinutes: cloud.strongMinutes,
	};
	const value = cloud.ini?.[key] ?? fallback[key];
	return value === undefined ? null : String(value);
}

export type Drafts = Record<string, string>;

/** The fields of one form. The effort is only of Claude, whatever is written about it. */
export function fieldsOf(group: CloudField["group"], kind: string | null): CloudField[] {
	return CLOUD_FIELDS.filter((field) => field.group === group && (field.key !== "CloudEffort" || kind === "anthropic"));
}

/** What "Save" sends: only what differs from the server, without the spaces around. */
export function changedValues(cloud: CloudPart, fields: CloudField[], drafts: Drafts): Drafts {
	const changed: Drafts = {};
	for (const { key } of fields) {
		const draft = drafts[key]?.trim();
		if (draft !== undefined && draft !== (cloudValue(cloud, key) ?? "").trim()) {
			changed[key] = draft;
		}
	}
	return changed;
}

/** After a save: what was typed meanwhile stays. */
export function draftsLeft(drafts: Drafts, sent: Drafts): Drafts {
	return Object.fromEntries(Object.entries(drafts).filter(([key, text]) => sent[key] !== text.trim()));
}

// --------------------------------------------------------------------------------------------- the mentor, the agent, the rest

export type GuideFact =
	| { kind: "wins"; passed: number; tries: number }
	| { kind: "passed" | "failed"; count: number }
	| { kind: "lastFail"; text: string };

/** What is said of a guide besides its state. */
export function guideFacts(guide: AgentGuide): GuideFact[] {
	if (guide.kind === "raid") {
		return [{ kind: "wins", passed: countOf(guide.passed), tries: guide.tries ?? 0 }];
	}
	const facts: GuideFact[] = [];
	for (const kind of ["passed", "failed"] as const) {
		const count = countOf(guide[kind]);
		if (count > 0) {
			facts.push({ kind, count });
		}
	}
	if (guide.lastFail?.trim()) {
		facts.push({ kind: "lastFail", text: guide.lastFail });
	}
	return facts;
}

/** Java's int: the number of a quest. */
const QUEST_MAX = 2_147_483_647;

/** null - not a number of a quest. */
export function questNumber(text: string): number | null {
	const plain = text.trim();
	const id = /^\d{1,10}$/.test(plain) ? Number(plain) : 0;
	return id >= 1 && id <= QUEST_MAX ? id : null;
}

/** The main companion keeps her own character; one that serves nobody has none. */
export function temperOf({ main, serving, temper }: Companion): "own" | "none" | "notYet" | { name: string } {
	if (main) {
		return "own";
	}
	if (!serving) {
		return "none";
	}
	return temper?.trim() ? { name: temper } : "notYet";
}

// --------------------------------------------------------------------------------------------------- the numbers and the moments

const LOCALES = { ru: "ru-RU", en: "en-US" } as const;

/** "46 100" or "46,100"; a dash - the server does not say. */
export function countText(lang: keyof typeof LOCALES, value: number | null | undefined): string {
	return typeof value === "number" && Number.isFinite(value) ? value.toLocaleString(LOCALES[lang]) : "—";
}

/** "$0.0656". */
export function usdText(value: number | null | undefined): string {
	return typeof value === "number" && Number.isFinite(value) ? `$${value.toFixed(4)}` : "—";
}

export interface Moment {
	unit: "seconds" | "minutes" | "hours";
	count: number;
}

/** Seconds in their biggest whole unit; null - never, or not known (-1). */
export function momentOf(seconds: number | null | undefined): Moment | null {
	if (typeof seconds !== "number" || !Number.isFinite(seconds) || seconds < 0) {
		return null;
	}
	if (seconds < 60) {
		return { unit: "seconds", count: Math.floor(seconds) };
	}
	return seconds < 3600 ? { unit: "minutes", count: Math.floor(seconds / 60) } : { unit: "hours", count: Math.floor(seconds / 3600) };
}
