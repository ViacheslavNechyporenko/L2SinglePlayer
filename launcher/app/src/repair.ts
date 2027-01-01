// "Repair" of the page "Diagnostics" in words and buttons (ADR-2011): what each of its works does, why it is closed, what is asked before
// it and how it ended. What is true is decided by the core (src-tauri\src\repair_plan.rs). No DOM and no React here:
// tests\repair.test.ts runs it.
import { serverReason } from "./client";
import type { WordArgs, WordKey } from "./i18n";
import type { Busy, JobEnd, JobKind, Order, PhaseId, ProjectState, RepairKind, RepairOffer, Repairs, RepairWork, Setup, StageId, WorldCopy } from "./project";
import { clientLeft, wholeMinutes, type End, type Seen } from "./setup";
import type { Line } from "./sleep";

const KINDS: readonly JobKind[] = ["access", "reset", "return", "rebuild"] satisfies RepairKind[];

export function isRepair(kind: JobKind): kind is RepairKind {
	return KINDS.includes(kind);
}

/** The world is moved: until such a work is done there is no whole one in the folder. */
function movesTheWorld(kind: RepairKind): kind is "reset" | "return" {
	return kind === "reset" || kind === "return";
}

function offerOf({ access, reset, return: back, rebuild, rebuildFresh }: Repairs, work: RepairWork): RepairOffer | null {
	return { access, reset, return: back, rebuild, rebuildFresh }[work];
}

/** The old world and the passwords need no tables made: the same step only lets the server in. */
export function stageWord(kind: JobKind, stage: StageId): WordKey {
	return stage === "schema" && (kind === "access" || kind === "return") ? "repair.stage.login" : `setup.stage.${stage}`;
}

export function phaseWord(kind: JobKind, phase: PhaseId): WordKey {
	return phase === "dbImport" && (kind === "access" || kind === "return") ? "repair.phase.login" : `setup.phase.${phase}`;
}

/** What stands in the way of every work at once. */
export type Way =
	| { kind: "open" }
	/** The player can put the world to sleep from here. */
	| { kind: "sleep" }
	| { kind: "closed"; word: WordKey };

export function wayOf({ setup, sleep }: Pick<ProjectState, "sleep"> & { setup: Setup }): Way {
	if (sleep && sleep.stage !== "idle") {
		return { kind: "closed", word: "repair.falls" };
	}
	return setup.closed ? { kind: "closed", word: `setup.closed.${setup.closed}` } : { kind: setup.needsSleep ? "sleep" : "open" };
}

/** Why "Repeat" of a repair is closed for now; null - it is not. */
export function repairClosed({ closed, needsSleep }: Setup): WordKey | null {
	return closed ? `setup.closed.${closed}` : needsSleep ? "repair.sleepFirst" : null;
}

/** What "Repeat" and "Continue" begin. A download anew that did not come to its end is begun anew too. */
export function workOf({ kind, stages }: Pick<JobEnd, "stages"> & { kind: RepairKind }): RepairWork {
	return stages.some(({ id, state }) => id === "coreFresh" && state !== "done") ? "rebuildFresh" : kind;
}

export function offersRepair(last: JobEnd, { repair }: Setup): boolean {
	return isRepair(last.kind) && offerOf(repair, workOf({ ...last, kind: last.kind }))?.closed === null;
}

export interface CopyWords {
	/** A date and a size, as far as they are known, in the words of the page. */
	date: (time: number) => string;
	size: (word: "repair.size.gb" | "repair.size.mb", size: number) => string;
}

const MB = 2 ** 20;
const GB = 2 ** 30;

/** The date and the size of a copy; null - its record says neither. */
export function copyParts({ time, bytes }: Pick<WorldCopy, "time" | "bytes">, { date, size }: CopyWords): string | null {
	const weight = bytes === null ? null : bytes >= GB ? size("repair.size.gb", bytes / GB) : size("repair.size.mb", Math.max(1, Math.round(bytes / MB)));
	return [time === null ? null : date(time), weight].filter((part) => part !== null).join(", ") || null;
}

export interface Row {
	work: RepairWork;
	title: WordKey;
	/** What it does and what stays, in a sentence or two. */
	about: WordKey[];
	/** null - it is not the launcher that does it. */
	time: { word: "repair.time" | "repair.timeNet"; minutes: number } | null;
	/** ask - a question first; window - a step of the wizard in its window. */
	press: "begin" | "ask" | "window";
	button: WordKey;
	closed: WordKey | null;
	/** A second, quieter button of the row. */
	second: { button: WordKey; work: "rebuildFresh" } | null;
	/** `about` speaks of the version of the copy. */
	version: string | null;
	/** What the work takes away, to be read before the press. */
	warning: WordKey | null;
}

const downloads = (stages: readonly StageId[]) => stages.some((stage) => stage === "core" || stage === "coreFresh" || stage === "database");

/** The rows of the block, in the order of the page. The work that is not done to its end speaks of itself. */
export function rowsOf(repair: Repairs, projectVersion: string | null): Row[] {
	const { pending, copy, buildFailed, rebuildFresh, rebuildLosesCopy, freshLosesCopy } = repair;
	const row = (work: RepairKind, offer: RepairOffer): Row => ({
		work,
		title: `repair.${work}`,
		about: [`repair.${work}.about`],
		time: { word: downloads(offer.stages) ? "repair.timeNet" : "repair.time", minutes: wholeMinutes(offer.seconds) },
		press: "begin",
		button: `repair.${work}.go`,
		closed: offer.closed && `repair.closed.${offer.closed}`,
		second: null,
		version: null,
		warning: null,
	});
	const goesOn = (one: Row): Row => ({ ...one, about: ["repair.half"], button: "setup.continue" });

	const access = row("access", repair.access);
	const byWindows = repair.access.closed === "system";
	const reset = row("reset", repair.reset);
	const back = repair.return && row("return", repair.return);
	const rebuild = row("rebuild", repair.rebuild);
	const old = copy?.version && copy.version !== projectVersion ? copy.version : null;
	const fresh = buildFailed && rebuildFresh.closed === null && !repair.rebuild.stages.includes("coreFresh");
	const rows: (Row | null)[] = [
		byWindows ? { ...access, about: ["repair.access.system", "repair.access.after"], time: null, press: "window", button: "repair.access.window", closed: null } : access,
		pending === "reset" ? goesOn(reset) : { ...reset, press: "ask" },
		back &&
			(pending === "return"
				? goesOn(back)
				: { ...back, about: [pending === "reset" ? "repair.return.instead" : "repair.return.about", ...(old ? (["repair.return.version"] as const) : [])], press: "ask", version: old }),
		{
			...rebuild,
			about: ["repair.rebuild.about", ...(downloads(repair.rebuild.stages) ? (["repair.rebuild.download"] as const) : [])],
			second: fresh ? { button: "repair.rebuild.fresh", work: "rebuildFresh" } : null,
			warning: rebuild.closed ? null : rebuildLosesCopy ? "repair.rebuild.version" : fresh && freshLosesCopy ? "repair.rebuild.fresh.version" : null,
		},
	];
	return rows.filter((one) => one !== null);
}

/** Whether a button of a row does something: the world sleeps, nothing is on its way, and the work itself is open. */
export function mayBegin(way: Way, busy: Busy | null, closed: WordKey | null = null): boolean {
	return way.kind === "open" && busy === null && closed === null;
}

/** What a button of a row asks of the core. */
export function orderOfRow({ work, press }: Pick<Row, "work" | "press">): Order {
	return press === "window" ? { kind: "databaseWindow", window: "access" } : { kind: "repair", work };
}

export interface RepairQuestion {
	title: WordKey;
	go: WordKey;
	lines: { word: WordKey; args?: WordArgs; tone: "quiet" | "attention" }[];
}

/** The question before a work that moves the world. `what` - the date and the size of the copy (copyParts). */
export function questionOfRepair(work: "reset" | "return", { copy, nowHalf, pending, return: back }: Repairs, what: string | null): RepairQuestion {
	const quiet = (word: WordKey) => ({ word, tone: "quiet" }) as const;
	const half = { word: "repair.ask.half", tone: "attention" } as const;
	if (work === "return") {
		const place = what ? ({ word: "repair.ask.return.copy", args: { what }, tone: "quiet" } as const) : quiet("repair.ask.return.copyAny");
		return {
			title: "repair.ask.return",
			go: "repair.return.go",
			lines: pending === "reset" ? [quiet("repair.ask.return.instead"), quiet("repair.ask.return.left")] : [place, nowHalf ? half : quiet("repair.ask.return.swap")],
		};
	}
	// Step 35 deletes the earlier copy for the sake of a new one that can come back, or when that copy could not come back either.
	const stays = nowHalf && back?.closed !== "copyHalf" && back?.closed !== "copyBroken";
	const ofCopy: RepairQuestion["lines"][number] = stays
		? { word: what ? "repair.ask.reset.copyStays" : "repair.ask.reset.copyStaysAny", tone: "quiet" }
		: { word: what ? "repair.ask.reset.copy" : "repair.ask.reset.copyAny", tone: "attention" };
	const old = copy && (what ? { ...ofCopy, args: { what } } : ofCopy);
	return {
		title: "repair.ask.reset",
		go: "repair.reset.go",
		lines: [quiet("repair.ask.reset.goes"), quiet("repair.ask.reset.stays"), nowHalf ? half : quiet("repair.ask.reset.kept"), ...(old ? [old] : [])],
	};
}

/** What to do after a work that came out. The copy is named by its date and not called "the earlier world": one that was not made to its
 * end is not offered, and then this is a copy of long ago. */
function doneLines(kind: RepairKind, state: Seen, what: string | null): Line[] {
	const repair = state.setup?.repair;
	const comesBack = repair?.copy != null && repair.return?.closed === null;
	const copy: Line[] = comesBack ? [what ? { word: "repair.done.copy", args: { what }, tone: "quiet" } : { word: "repair.done.copyAny", tone: "quiet" }] : [];
	switch (kind) {
		case "access":
			return [{ word: "repair.done.access.next", tone: "quiet" }];
		case "reset":
			return [{ word: "repair.done.reset.next", tone: "quiet" }, ...copy, ...clientLeft(state)];
		case "return":
			return copy;
		case "rebuild":
			return [{ word: "repair.done.rebuild.next", tone: "quiet" }];
	}
}

/** How a repair ended: of this run of the launcher, or of the one before that was closed in the middle of it. `what` - the date and the
 * size of the copy (copyParts). */
export function repairEnd(kind: RepairKind, last: JobEnd, state: Seen, what: string | null): End {
	const { result } = last;
	if (result.kind === "done") {
		return { title: `repair.done.${kind}`, tone: "ok", lines: doneLines(kind, state, what), stage: null, details: null, retry: false };
	}
	const repair = state.setup?.repair;
	const retry = state.setup !== null && offersRepair(last, state.setup);
	const half = movesTheWorld(kind) && repair?.pending === kind;
	const rest: Line[] = [];
	if (half) {
		rest.push({ word: "repair.failed.half", tone: "attention" });
		if (kind === "reset" && repair.return?.closed === null) {
			rest.push({ word: "repair.failed.orReturn", tone: "quiet" });
		}
	}
	if (result.kind !== "failed") {
		const lines: Line[] = [{ word: "setup.interrupted.goesOn", tone: "attention" }, ...rest];
		return { title: `repair.interrupted.${kind}`, tone: "attention", lines, stage: null, details: null, retry };
	}
	const { failure, stage } = result;
	const lines: Line[] = [{ word: "setup.failed.stage", tone: "error" }];
	if (failure.kind !== "failed") {
		lines.push({ word: failure.kind === "noStep" ? "repair.closed.noStep" : `setup.failed.${failure.kind}`, tone: "attention" });
	} else {
		const reason = serverReason(failure.details, stage);
		lines.push(...(reason ? [{ word: reason, tone: "attention" } as const] : []));
	}
	lines.push(...rest);
	if (retry && !half) {
		lines.push({ word: "repair.failed.again", tone: "quiet" });
	}
	if (kind === "rebuild" && stage === "bots" && repair?.buildFailed && repair.rebuildFresh.closed === null) {
		lines.push({ word: "repair.failed.fresh", tone: "quiet" });
	}
	return { title: `repair.unfinished.${kind}`, tone: "error", lines, stage, details: failure.details, retry };
}

/** The question before the window closes while a repair goes on. `lasts` - its last stage does. */
export function closingRepair(kind: RepairKind, lasts: boolean): { title: WordKey; text: WordKey[] } {
	return {
		title: "close.repair.title",
		text: lasts ? ["close.repair.last"] : ["close.repair.goes", ...(movesTheWorld(kind) ? (["close.repair.world"] as const) : [])],
	};
}
