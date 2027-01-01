// The settings of the bots (life.ini) on the screen "Settings" (ADR-0100, package 2; ADR-2001): what the core says of them
// (src-tauri\src\author_settings.rs), when the page asks again, and the pure rules of a row. The core makes the rows ready: their
// kind, bounds and unit; the tab, the comment and the order are the ones of the server. The words are in the dictionaries
// ("setting.<Key>.*"), the author's own Russian ones in i18n\author.ru.json.
// The hook that asks is in worldState.ts: one look for the settings and for the parts of the state. No DOM here:
// tests\authorSettings.test.ts runs it on a clock of its own.
import { POLL_MS } from "./schedule";
import type { WorldAction, WorldAnswer, WorldParts } from "./worldState";

export type ScreenState =
	| "live"
	| "foreign"
	| "notServed"
	| "noSettings"
	| "noAnswer"
	| "notUnderstood"
	| "asleep"
	| "waking"
	| "noFile"
	| "unreadable"
	| "off"
	| "occupied"
	| "silent"
	| "unknown"
	| "noRoot";
export type Kind = "number" | "bool" | "choice" | "text";
/** The tabs of the author (AiConsole.TABS); "other" - a tab the launcher does not know. */
export type Tab = "server" | "bots" | "ai" | "other";
export type Unit =
	| "seconds"
	| "minutes"
	| "hours"
	| "hourOfDay"
	| "perHour"
	| "perMinute"
	| "adena"
	| "percent"
	| "pixels"
	| "times"
	| "gameUnits";

/** What the server will use: a value out of them is put into them. */
export interface Bounds {
	min: number;
	max: number | null;
	/** The fraction is cut, and nothing goes over 2 147 483 647. */
	integer: boolean;
	/** 0 is a value of its own beside the bounds ("without a limit"), and so is everything below 1. */
	zero: boolean;
}

export interface Row {
	key: string;
	/** The launcher has its words, bounds and unit for it; otherwise its name and the comment of the server are shown. */
	known: boolean;
	kind: Kind;
	/** As in the file; null - not in the file (the world sleeps). */
	value: string | null;
	/** For "bool": true / false; null - a value of its own. */
	switch: boolean | null;
	/** The comment of life.ini above the key, in English; null - there is none. */
	note: string | null;
	tab: Tab;
	choices: string[];
	bounds: Bounds | null;
	unit: Unit | null;
}

export interface AuthorSettings {
	state: ScreenState;
	/** Only "live": a change goes to the server. */
	editable: boolean;
	port: number | null;
	occupiedBy: string | null;
	/** The kind of the trouble and the HTTP code, never a body. */
	failure: string | null;
	/** In the order of the server. */
	rows: Row[];
	/** The other parts of the state; null - not "live": only the server of this folder gives them. */
	parts: WorldParts | null;
}

export type Outcome =
	| { kind: "saved" }
	/** The words of the server as they are. */
	| { kind: "refused"; text: string }
	| { kind: "unknown" }
	| { kind: "closed" }
	/** The server did not take the connection in time: nothing was sent, a second try may go. */
	| { kind: "notSent" }
	| { kind: "foreign" }
	| { kind: "failed" };

export interface SettingAnswer {
	outcome: Outcome;
	settings: AuthorSettings;
}

/** The commands of the core for the settings (src-tauri\src\main.rs). */
export interface SettingsCore {
	settings: () => Promise<AuthorSettings>;
	setSetting: (key: string, value: string) => Promise<SettingAnswer>;
	/** Rejects with a code of its reason ("notAnAction", "busy"). */
	worldAction: (action: WorldAction) => Promise<WorldAnswer>;
}

/** The tabs of the author that are always there, in their order. */
export const TABS: Tab[] = ["server", "bots", "ai"];

/** The three of the author always (before the first answer too), "other" only with a key of a tab the launcher does not know. */
export function authorTabs(rows: Row[]): Tab[] {
	return rows.some((row) => row.tab === "other") ? [...TABS, "other"] : TABS;
}

/** The keys of one tab, in the order of the server. */
export function rowsOfTab(rows: Row[], tab: Tab): Row[] {
	return rows.filter((row) => row.tab === tab);
}

const MIX = "Mix";

/** The shares of the classes of the new bots ("Mix<group>"): the author's page has them in a block of their own on the tab "bots". */
export function isMix(row: Row): boolean {
	return row.tab === "bots" && row.key.startsWith(MIX);
}

const INT_MAX = 2_147_483_647;

/** "1,5", " 2 ", "1e3": as the server reads a number (AiConsole.problem: "," is ".", NaN and infinity are not numbers). */
export function parseNumber(text: string): number | null {
	const plain = text.trim().replace(",", ".");
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(plain)) {
		return null;
	}
	const value = Number(plain);
	return Number.isFinite(value) ? value : null;
}

/** What the server uses of a number it takes (AiLife.readConfig: (int) cuts, then the bounds). */
export function usedNumber(value: number, bounds: Bounds): number {
	let used = bounds.integer ? Math.min(Math.trunc(value), INT_MAX) : value;
	if (bounds.zero && used <= 0) {
		return 0;
	}
	used = Math.max(bounds.min, used);
	return bounds.max === null ? used : Math.min(bounds.max, used);
}

export interface NumberHint {
	/** The server takes it: a number not below 0. */
	ok: boolean;
	/** The server will use another number: out of the bounds or with a fraction it cuts. null - the same. */
	uses: number | null;
}

/** Only a hint: the server decides. Not a number, or below 0 - "Save" is closed; out of the bounds - a warning, not a lock. */
export function numberHint(text: string, bounds: Bounds | null): NumberHint {
	const value = parseNumber(text);
	if (value === null || value < 0) {
		return { ok: false, uses: null };
	}
	const used = bounds ? usedNumber(value, bounds) : value;
	return { ok: true, uses: used === value ? null : used };
}

/** What is shown: the last good answer, kept with a mark when the live world stops answering for a while. */
export interface View {
	settings: AuthorSettings;
	/** When the shown list came (ms of Date.now). */
	at: number;
	/** The live world did not answer this time: the list is older, and nothing changes until it answers again. */
	stale: boolean;
}

const SILENT: ScreenState[] = ["noAnswer", "notUnderstood"];

export function afterPoll(previous: View | null, next: AuthorSettings, at: number): View {
	const wasLive = previous?.settings.state === "live";
	if (previous && wasLive && SILENT.includes(next.state)) {
		return { settings: { ...previous.settings, editable: false }, at: previous.at, stale: true };
	}
	return { settings: next, at, stale: false };
}

/** What stays in a field after a write: the typed text after a refusal, nothing after a save. */
export function draftAfter(outcome: Outcome, typed: string, fresh: string | null): string | null {
	switch (outcome.kind) {
		case "saved":
			return null;
		case "unknown":
			// Written after all: the list says so.
			return fresh !== null && fresh === typed.trim() ? null : typed;
		default:
			return typed;
	}
}

/** The drafts after a write of `typed`; `left` - draftAfter. What was typed into the field meanwhile stays. */
export function draftsAfter(drafts: Record<string, string>, key: string, typed: string, left: string | null): Record<string, string> {
	if (drafts[key] !== typed || left === typed) {
		return drafts;
	}
	const { [key]: _written, ...rest } = drafts;
	return left === null ? rest : { ...rest, [key]: left };
}

/** After a save: what the server wrote, if it is not what was typed ("1,5" -> "1.5", "TRUE" -> "true"). */
export function writtenOther(typed: string, fresh: string | null): string | null {
	return fresh !== null && fresh !== typed.trim() ? fresh : null;
}

/** "14:05" of a moment. */
export function clockOf(at: number): string {
	const time = new Date(at);
	const two = (value: number) => String(value).padStart(2, "0");
	return `${two(time.getHours())}:${two(time.getMinutes())}`;
}

export interface PollOptions {
	/** Never rejects. */
	load: () => Promise<void>;
	/** The screen of the settings is shown on a tab of the author, and the window is seen. */
	wanted: () => boolean;
	/** The world lives with its pages open, and the last answer is a live list: the page asks every POLL_MS itself. */
	live: () => boolean;
}

/**
 * When the page asks the core: at once when a tab of the author opens, the window gets the focus or is seen again; every POLL_MS
 * while the world lives; with the checks of the launcher while it does not (one look at the file per check). Never two at once,
 * nothing while the screen is not seen.
 */
export class SettingsPoll {
	private readonly options: PollOptions;
	private loading = false;
	private again = false;
	private timer: ReturnType<typeof setTimeout> | undefined;
	private stopped = false;

	constructor(options: PollOptions) {
		this.options = options;
	}

	/** A tab of the author is opened, the window has the focus or is seen again. */
	now(): void {
		if (this.options.wanted()) {
			this.run();
		}
	}

	/** The launcher checked the project: a world that does not live is read in its rhythm. */
	checked(): void {
		if (this.options.wanted() && !this.options.live()) {
			this.run();
		}
	}

	/** A write answered with a fresh list: the next look comes after the pause. */
	written(): void {
		this.arm();
	}

	stop(): void {
		this.stopped = true;
		clearTimeout(this.timer);
	}

	private run(): void {
		if (this.stopped) {
			return;
		}
		if (this.loading) {
			this.again = true;
			return;
		}
		clearTimeout(this.timer);
		this.loading = true;
		void this.options.load().then(() => {
			this.loading = false;
			if (this.again) {
				this.again = false;
				this.now();
				return;
			}
			this.arm();
		});
	}

	private arm(): void {
		clearTimeout(this.timer);
		if (this.stopped || this.loading || !this.options.live()) {
			return;
		}
		this.timer = setTimeout(() => {
			if (this.options.wanted() && this.options.live()) {
				this.run();
			}
		}, POLL_MS);
	}
}

/** Only a field keeps a draft: a switch and a list go to the server at once. */
export const TYPED: Kind[] = ["number", "text"];

/** The last write of a row and what came of it. */
export type RowNote =
	| { kind: "outcome"; outcome: Outcome; written: string | null }
	/** The core did not send it: the words of its refusal. */
	| { kind: "rejected"; details: string };

export interface AuthorScreen {
	view: View | null;
	/** The last look failed: the page is open outside the launcher, or the core broke. */
	failure: string | null;
	drafts: Record<string, string>;
	setDraft: (key: string, text: string | null) => void;
	/** The key being written; one at a time. */
	busy: string | null;
	notes: Record<string, RowNote>;
	write: (key: string, value: string) => void;
}
