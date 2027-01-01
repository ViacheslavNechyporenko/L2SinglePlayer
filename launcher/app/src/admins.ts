// The administrator of the world in words: whose characters are there, who may be given the rights and what came of it. What is true is
// decided by the core and by step 38 (ProjectState.admins). No DOM and no React here: tests\admins.test.ts runs it.
import type { WordArgs, WordKey } from "./i18n";
import type { Busy, StepFailure } from "./project";
import type { Line } from "./sleep";

export interface Character {
	name: string;
	level: number;
	admin: boolean;
	online: boolean;
	banned: boolean;
}

/** src-tauri\src\admins*.rs */
export interface AdminView {
	/** yes, no - by the last answer of the step; unknown - nobody has looked in this world. */
	known: "yes" | "no" | "unknown";
	/** Of the last answer that counts, those who played last go first; null - there is none. */
	list: Character[] | null;
	/** What goes on now. */
	work: { kind: "list" } | { kind: "give" | "take"; name: string } | null;
	/** Why the last work did not come out; details - the words of the step. */
	failure: StepFailure | null;
	/** The last work that came out in this run of the launcher. */
	done: { kind: "give" | "take"; name: string } | null;
	/** Why nothing can be done now. */
	locked: "noStep" | "updating" | null;
}

/** The command of the game that calls ten bots (docs\GUIDE.md): it is shown as it is typed. */
export const BOTS_COMMAND = "//aibot roster 10";

/** What step 38 says in English, and the same for the player. tests\admins.test.ts holds the words of the contract. */
export const REFUSALS = [
	["the character is in the game", "online"],
	["no such character", "gone"],
	["the character is banned", "banned"],
	["the name is not a character name", "name"],
	["the database does not answer", "database"],
	["the server is not set up", "noServer"],
	["step 38 already runs", "busy"],
	["the project is being set up", "updating"],
] as const;

/** The names step 38 can be asked about: the same pattern is in setup\38_admin_rights.ps1 (Read-Request) and in the core (is_name in
 * src-tauri\src\admin_rights.rs). The list tells of all the characters, whatever their names are. */
export const NAME = /^[A-Za-z0-9]{1,35}$/;

export interface Refusal {
	word: WordKey;
	/** The words of the step: only when the launcher has none of its own for them. */
	details: string | null;
}

/** An unknown reason gets general words, and what the step said beside them. */
export function refusalOf({ kind, details }: StepFailure): Refusal {
	const known = REFUSALS.find(([said]) => details?.includes(said))?.[1];
	if (known) {
		return { word: `admin.refused.${known}`, details: null };
	}
	switch (kind) {
		case "busy":
			return { word: "admin.refused.busy", details };
		case "closed":
			return { word: "admin.refused.closed", details };
		case "noStep":
			return { word: "admin.noStep", details: null };
		case "notStarted":
			return { word: "admin.refused.notStarted", details };
		case "timedOut":
			return { word: "admin.refused.timedOut", details };
		default:
			return { word: "admin.refused.unknown", details };
	}
}

/** The buttons of the card can be pressed. */
export function mayAsk({ work, locked }: AdminView, busy: Busy | null): boolean {
	return work === null && locked === null && busy === null;
}

export interface Row {
	name: string;
	level: number;
	/** In the order they are read. */
	marks: Extract<WordKey, `admin.mark.${string}`>[];
	/** What its button asks for; null - there is none: the step does not give rights to a banned one and does not take every name. */
	button: { word: "admin.give" | "admin.take"; kind: "giveRights" | "takeRights"; goes: boolean } | null;
	/** Why there is none, when the marks do not say it. */
	note: "admin.strangeName" | null;
}

/** One who is in the game keeps his button: the list may be older than his way out of it, and the step looks for itself. */
export function rowOf({ name, level, admin, online, banned }: Character, work: AdminView["work"]): Row {
	const marks: Row["marks"] = [...(admin ? (["admin.mark.admin"] as const) : []), ...(online ? (["admin.mark.online"] as const) : []), ...(banned ? (["admin.mark.banned"] as const) : [])];
	const goes = work !== null && work.kind !== "list" && work.name === name;
	const strange = !NAME.test(name);
	return { name, level, marks, note: strange ? "admin.strangeName" : null, button: banned || strange ? null : admin ? { word: "admin.take", kind: "takeRights", goes } : { word: "admin.give", kind: "giveRights", goes } };
}

export interface AdminShown {
	rows: Row[];
	/** What the card says of now; the places of the words are in `args`. */
	lines: (Line & { args?: WordArgs })[];
	/** Why the last press did not come out. */
	refusal: Refusal | null;
	/** The button that asks for the list; null - this version of the project has no such step. */
	look: { word: "admin.look" | "admin.again"; goes: boolean } | null;
	/** The command for the bots is of use now: the rights have just been given. */
	command: boolean;
}

/** `failure` - of a press that was not begun at all. */
export function adminShown(view: AdminView, failure: StepFailure | null = null): AdminShown {
	const { list, work, done, locked } = view;
	const said = failure ?? view.failure;
	const refusal = work === null && said ? refusalOf(said) : null;
	const lines: AdminShown["lines"] = [];
	if (locked) {
		lines.push({ word: locked === "noStep" ? "admin.noStep" : "admin.updating", tone: "quiet" });
	}
	// What came out before does not stand beside a new refusal or a work that goes on.
	const over = work === null && refusal === null ? done : null;
	if (over) {
		lines.push({ word: over.kind === "give" ? "admin.given" : "admin.taken", args: { name: over.name }, tone: "ok" });
	}
	if (list?.length === 0) {
		lines.push({ word: "admin.empty", tone: "attention" });
	}
	return {
		rows: (list ?? []).map((one) => rowOf(one, work)),
		lines,
		refusal,
		look: locked === "noStep" ? null : { word: list ? "admin.again" : "admin.look", goes: work?.kind === "list" },
		command: over?.kind === "give",
	};
}
