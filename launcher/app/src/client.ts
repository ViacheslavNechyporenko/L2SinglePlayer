// The game itself in words (ADR-2012): whether it is downloaded with the server, what "Play" lacks, what may be done with the folder of
// the player, why the step refused. What is true is decided by the core (src-tauri\src\client_plan.rs, client_entry.rs). No DOM and no
// React here: tests\client.test.ts runs it.
import { comes, elsewhere } from "./aside";
import type { WordArgs, WordKey } from "./i18n";
import type { Busy, InstallPlan, ProjectState, Setup, StageId, StepFailure } from "./project";
import type { Line } from "./sleep";

/** The game as the launcher would download it: bytes - of the download, disk - what it takes in its place, needed - what has to be free
 * before it, seconds - about how long it takes. */
export interface ClientOffer {
	bytes: number;
	disk: number;
	needed: number;
	seconds: number;
}

/** The line that lets the game into the server of this computer. */
export type Entry =
	/** closed - it is not there, and nobody was asked; asking - Windows asks the player; slow - he has answered long ago, and the step still
	 * works; refused - he said no. */
	{ kind: "open" | "closed" | "asking" | "slow" | "refused" } | { kind: "failed"; failure: StepFailure };

export type Place =
	/** here - in the folder of the project. */
	| { place: "none" | "here" }
	/** The folder of the player; lost - it is not there now: a disk that is not connected, for one. */
	| { place: "own" | "lost"; path: string };

export type FixId = "temple" | "board" | "chat";
export type FolderWork = "taking" | "returning";

/** src-tauri\src\client_plan.rs */
export type ClientView = Place & {
	entry: Entry;
	/** Why the folder can be neither shown nor let go now. */
	locked: "noStep" | "updating" | "loading" | "gameOpen" | null;
	/** Of the disk of the project; null - Windows did not tell. */
	free: number | null;
	/** What the game has of the fixes of the project, whoever has put them there; put false - it could not be done. */
	fixes: { id: FixId; put: boolean }[];
	/** The step works in the folder of the player for this launcher: the game is made ready, or its files are put back. */
	work: FolderWork | null;
	/** Why the last such work did not come out. */
	failure: StepFailure | null;
};

export interface Word {
	word: WordKey;
	args?: WordArgs;
}

const CHOICE_KEY = "l2sp.withClient";
const OFF = "off";

/** Whether the player has not untied the game from the server: it comes with it unless he said no. */
export function storedClientChoice(): boolean {
	return localStorage.getItem(CHOICE_KEY) !== OFF;
}

export function saveClientChoice(takes: boolean): void {
	if (takes) {
		localStorage.removeItem(CHOICE_KEY);
	} else {
		localStorage.setItem(CHOICE_KEY, OFF);
	}
}

const TENTH = 1e8;

/** Of a size, to a tenth: 3.9 GB of the download, as the browsers count it. */
export function sizeGb(bytes: number): number {
	return Math.round(bytes / TENTH) / 10;
}

/** Of the room a work needs: up, so that a disk with that much is never too small. */
export function needGb(bytes: number): number {
	return Math.ceil(bytes / TENTH) / 10;
}

export interface Room {
	needed: number;
	free: number | null;
	enough: boolean;
}

/** Whether the disk has room for the game and for what comes before it. A disk nobody could look at is no reason to say no: the step
 * looks once more. */
export function roomFor({ client: offer, llm, needed }: Pick<InstallPlan, "client" | "llm" | "needed">, client: Pick<ClientView, "free"> | null, before: { server: boolean; llm: boolean }): Room {
	const all = (offer?.needed ?? 0) + (before.server ? needed : 0) + (before.llm ? (llm?.needed ?? 0) : 0);
	const free = client?.free ?? null;
	return { needed: all, free, enough: free === null || free >= all };
}

/** null - there is room. What is needed goes up and what is there goes down: the two never look the same. */
export function roomWord({ needed, free, enough }: Room): Word | null {
	return enough || free === null ? null : { word: "client.room", args: { need: needGb(needed), free: Math.floor(free / TENTH) / 10 } };
}

/** Whether "Install" brings the game too. */
export function takesClient(offer: ClientOffer | null, room: Room, choice: boolean): boolean {
	return offer !== null && room.enough && choice;
}

/** The game is a tick of the card "Server"; else it has a card of its own. */
export function comesWithServer(setup: Setup): boolean {
	const { stages, closed, client } = setup.install;
	return client !== null && stages.length > 0 && closed === null && elsewhere(setup) === null;
}

/** What "Play" lacks. */
export type Lack =
	/** The launcher downloads it now, or somebody else does. */
	| { kind: "loads" }
	/** The folder of the player is being taken or let go. */
	| { kind: "works"; work: FolderWork }
	| { kind: "none"; offer: ClientOffer }
	| { kind: "lost"; path: string }
	| { kind: "entry"; entry: Entry }
	/** This version of the project leaves the game to the wizard. */
	| { kind: "wizard" };

export type Seen = Pick<ProjectState, "client" | "setup"> & { verdict: Pick<ProjectState["verdict"], "clientReady"> };

/** null - nothing: the game is ready. */
export function lackOf({ verdict: { clientReady }, client, setup }: Seen): Lack | null {
	if (clientReady) {
		return null;
	}
	if (client?.work) {
		return { kind: "works", work: client.work };
	}
	if (comes(setup?.job, "client") || elsewhere(setup) === "client") {
		return { kind: "loads" };
	}
	switch (client?.place) {
		case "lost":
			return { kind: "lost", path: client.path };
		case "own":
		case "here":
			return client.locked === "noStep" ? { kind: "wizard" } : { kind: "entry", entry: client.entry };
		default:
			return setup?.install.client ? { kind: "none", offer: setup.install.client } : { kind: "wizard" };
	}
}

/** The question of Windows, before it and after it. */
export function entryLine(entry: Entry): Line | null {
	switch (entry.kind) {
		case "open":
			return null;
		case "asking":
			return { word: "client.entry.asking", tone: "attention" };
		default:
			return { word: `client.entry.${entry.kind}`, tone: "attention" };
	}
}

/** Why the question of Windows came to nothing, when it was not the answer of the player; null - only the words of the step say it. */
export function entryWhy(entry: Entry): WordKey | null {
	const kind = entry.kind === "failed" ? entry.failure.kind : null;
	return kind === "notStarted" ? "memory.notStarted" : null;
}

/** Windows asks right now, or the step after its question still works: two of them must not write the same file. */
export function entryGoes(entry: Entry | undefined): boolean {
	return entry?.kind === "asking" || entry?.kind === "slow";
}

/** The player may be asked: the answer is needed, and nobody waits for one already. */
export function mayAllow(entry: Entry, busy: Busy | null): boolean {
	return entry.kind !== "open" && !entryGoes(entry) && busy === null;
}

/** The button "Let the game in": the game is here or on its way, and the line is not there. */
export function offersEntry({ client, setup }: Pick<ProjectState, "client" | "setup">): Entry | null {
	if (!client || client.locked === "noStep" || client.entry.kind === "open") {
		return null;
	}
	const isHere = client.place === "here" || client.place === "own";
	// Nobody is troubled about it before he has asked for the game.
	const asked = comes(setup?.job, "client") || (client.place === "none" && client.entry.kind !== "closed");
	return isHere || asked ? client.entry : null;
}

/** The step takes a folder only while there is no game and no other link. */
export function offersOwn(client: ClientView | null): boolean {
	return client?.place === "none" && client.locked !== "noStep";
}

export function mayUseOwn(client: ClientView | null, busy: Busy | null): boolean {
	return offersOwn(client) && client?.locked === null && busy === null;
}

export function offersForget(client: ClientView | null): client is Extract<ClientView, { path: string }> {
	return (client?.place === "own" || client?.place === "lost") && client.locked !== "noStep";
}

export function mayForget(client: ClientView | null, busy: Busy | null): boolean {
	return offersForget(client) && client.locked === null && busy === null;
}

/** Why the folder cannot be shown or let go now; null - it can, or there is no such button. */
export function lockWord(client: ClientView | null): WordKey | null {
	if (client?.work) {
		return `client.work.${client.work}`;
	}
	return client?.locked && client.locked !== "noStep" ? `client.locked.${client.locked}` : null;
}

/** What stands on Home under the button of the world. `running` - the world works, and only the game is missing. */
export function lackLine(lack: Lack, running: boolean, file: string): Line | null {
	switch (lack.kind) {
		case "loads":
			return { word: "client.home.loads", tone: "quiet" };
		case "works":
			return { word: `client.work.${lack.work}`, tone: "quiet" };
		case "none":
			return { word: running ? "client.home.noneNow" : "client.home.none", tone: "quiet" };
		case "lost":
			return { word: "msg.client.lost", args: { path: lack.path }, tone: "attention" };
		case "entry":
			return entryLine(lack.entry);
		case "wizard":
			return { word: running ? "home.runningNoClient" : "home.noClient", args: { file }, tone: "quiet" };
	}
}

/** What the steps 36 and 37 say in English, and the same for the player. The words of the step stand beside: they have the numbers and the
 * address of the file. tests\client.test.ts looks them up in the steps. */
export const REASONS = [
	["Google Drive did not give the file", "drive"],
	["not enough space on the disk", "space"],
	["cannot download", "net"],
	["is not the pinned file twice in a row", "pinned"],
	["an antivirus", "antivirus"],
	["cannot unpack", "unpack"],
	["is on a network drive", "network"],
	["there is no game in the folder", "noGame"],
	["is inside this project", "inside"],
	["is the link of this project itself", "inside"],
	["this project is inside the folder", "around"],
	["has a client already", "already"],
	["did not make the link", "link"],
	["were not put back", "notBack"],
	["is damaged or of another version of this project", "listDamaged"],
	["this Windows has no curl.exe", "noCurl"],
] as const;

/** The same for a game that was opened after the look of the launcher. */
export const GAME_OPEN = "the game is open";

/** null - these words are not known: only what the step says is shown. */
export function reasonWord(details: string | null, stage: StageId | null): WordKey | null {
	if (details?.includes(GAME_OPEN)) {
		return "setup.failed.gameOpen";
	}
	const reason = REASONS.find(([said]) => details?.includes(said))?.[1];
	// Where the file goes is another place for each of the two.
	if ((reason === "drive" || reason === "noCurl") && stage === "geodataGet") {
		return `client.reason.${reason}Geodata`;
	}
	return reason ? `client.reason.${reason}` : null;
}

/** The same of a stage of the server, for whichever work it has failed in. Of the stages that bring the programs (steps 01 and 32) only the
 * net is named: the other reasons speak of the game and of the maps. */
export function serverReason(details: string | null, stage: StageId): WordKey | null {
	if (stage === "geodataGet") {
		return reasonWord(details, stage);
	}
	return (stage === "core" || stage === "coreFresh" || stage === "database") && details?.includes("cannot download") ? "client.reason.net" : null;
}

/** Why the folder was not taken or was not let go. */
export function failureWord({ kind, details }: StepFailure): WordKey {
	switch (kind) {
		case "failed":
			return reasonWord(details, null) ?? "client.reason.unknown";
		case "gameOpen":
		case "strangePath":
			return `setup.failed.${kind}`;
		case "busy":
			return "setup.refusal.busy";
		case "timedOut":
			return "client.reason.timedOut";
		case "notStarted":
			return "memory.notStarted";
		default:
			return "setup.refusal.closed";
	}
}

export interface ForgetWords {
	title: WordKey;
	go: WordKey;
	lines: Line[];
}

/** The question before the folder of the player is let go: what changes in it and what stays. `file` takes the way into the server back. */
export function forgetWords(client: Extract<ClientView, { path: string }>, file: string): ForgetWords {
	const { place, path } = client;
	const lost = place === "lost";
	// What goes is not listed: a fix the game had before the launcher stays, and `fixes` does not tell whose it is.
	const changes: Line = lost ? { word: "client.forget.lost", tone: "attention" } : { word: "client.forget.back", tone: "quiet" };
	return {
		title: "client.forget.title",
		go: lost ? "client.forget.goLost" : "client.forget.go",
		lines: [{ word: "client.forget.stays", args: { path }, tone: "quiet" }, changes, { word: "client.forget.entry", args: { file }, tone: "quiet" }],
	};
}

/** What the game has and what could not be put into it: two lists of words. */
export function fixWords({ fixes }: Pick<ClientView, "fixes">): { put: WordKey[]; not: WordKey[] } {
	const words = (put: boolean) => fixes.filter((fix) => fix.put === put).map(({ id }): WordKey => `client.fix.${id}`);
	return { put: words(true), not: words(false) };
}
