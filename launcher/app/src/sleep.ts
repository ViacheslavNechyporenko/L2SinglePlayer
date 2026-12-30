// Putting the world to sleep and restarting it in words and buttons. What is true and what may be pressed is decided by the core
// (src-tauri\src\sleep_view.rs). No DOM and no React here: tests\sleep.test.ts runs it.
import type { WordArgs, WordKey } from "./i18n";
import type { Busy, ProjectState, Sleep, SleepOutcome, SleepQuestion, SleepRefusal } from "./project";

export interface Line {
	word: WordKey;
	args?: WordArgs;
	tone: "quiet" | "ok" | "attention" | "error";
}

/** A button: open, or shown and closed while something else is done. */
export type Press = "open" | "closed" | null;

export interface Buttons {
	sleep: Press;
	restart: Press;
	cancel: Press;
}

export function sleepButtons(sleep: Sleep | null, busy: Busy | null): Buttons {
	const press = (can: boolean | undefined): Press => (can ? (busy === null ? "open" : "closed") : null);
	return { sleep: press(sleep?.canSleep), restart: press(sleep?.canRestart), cancel: press(sleep?.canCancel) };
}

const STAGES = {
	cancelling: { word: "sleep.cancelling", tone: "quiet" },
	saving: { word: "sleep.saving", tone: "attention" },
	broken: { word: "sleep.broken", tone: "error" },
	loading: { word: "sleep.loading", tone: "quiet" },
	forcing: { word: "sleep.forcing", tone: "attention" },
	rest: { word: "sleep.rest", tone: "quiet" },
} as const satisfies Record<Exclude<Sleep["stage"], "idle" | "countdown">, Line>;

/** The player has not pressed anything: why the launcher closes the rest. */
const NOTICED: Line = { word: "sleep.noticed", tone: "quiet" };

/** What goes on now; empty - nothing does. */
export function courseOf({ stage, kind, by, left, busy, canSleep, noticed }: Sleep): Line[] {
	if (stage === "idle") {
		return [];
	}
	const lines: Line[] = noticed && stage === "rest" ? [NOTICED] : [];
	if (stage === "countdown") {
		const of = kind ?? "stop";
		// A countdown that was asked for and not seen yet has no owner: it is ours.
		lines.push({ word: by === "other" ? `sleep.other.${of}` : `sleep.countdown.${of}`, args: { left: left ?? 0 }, tone: "quiet" });
	} else {
		lines.push(STAGES[stage]);
	}
	if (!busy && canSleep && kind === "stop") {
		// Nobody follows it: the neighbours of the game server would stay open.
		lines.push({ word: "sleep.join", tone: "quiet" });
	} else if (busy && stage === "countdown" && kind === "stop" && by === "other") {
		lines.push({ word: "sleep.joined", tone: "quiet" });
	}
	return lines;
}

const SAVED = {
	yes: { word: "sleep.asleep", tone: "ok" },
	unknown: { word: "sleep.asleepUnknown", tone: "attention" },
	forced: { word: "sleep.asleepForced", tone: "attention" },
} as const satisfies Record<string, Line>;

/** How the last one ended. */
export function outcomeOf(outcome: SleepOutcome | null, noticed = false): Line[] {
	if (!outcome) {
		return [];
	}
	if (outcome.kind !== "asleep") {
		const { kind } = outcome;
		const tone = kind === "restarted" ? "ok" : kind === "cancelled" ? "quiet" : "attention";
		return [{ word: `sleep.end.${kind}`, tone }];
	}
	const lines: Line[] = noticed ? [NOTICED, SAVED[outcome.saved]] : [SAVED[outcome.saved]];
	if (outcome.left.length > 0) {
		lines.push({ word: "sleep.left", args: { list: outcome.left }, tone: "attention" });
	}
	if (outcome.unread.length > 0) {
		lines.push({ word: "sleep.unread", args: { list: outcome.unread }, tone: "attention" });
	}
	return lines;
}

function refusalOf(refusal: SleepRefusal | null): Line[] {
	if (!refusal) {
		return [];
	}
	if (refusal.kind === "server") {
		return [{ word: "sleep.refused.server", args: { text: refusal.text }, tone: "attention" }];
	}
	return [{ word: `sleep.refused.${refusal.kind}`, tone: "attention" }];
}

/** Why a button is not there though the world works. */
export function closedOf({ closed, restartClosed }: Sleep): Line[] {
	if (closed?.kind === "foreign") {
		return [{ word: "sleep.closed.foreign", args: { home: closed.home }, tone: "attention" }];
	}
	if (closed?.kind === "blind" && closed.why !== null) {
		return [{ word: "sleep.closed.why", args: { why: closed.why }, tone: "attention" }];
	}
	if (closed) {
		return [{ word: `sleep.closed.${closed.kind}`, tone: "quiet" }];
	}
	return restartClosed ? [{ word: `sleep.restartClosed.${restartClosed}`, tone: "quiet" }] : [];
}

/** Everything the Home page says about it, the news first. */
export function sleepLines({ sleep, verdict }: Pick<ProjectState, "sleep"> & { verdict: Pick<ProjectState["verdict"], "world"> }): Line[] {
	if (!sleep) {
		return [];
	}
	const works = verdict.world === "running" || verdict.world === "loginStopped";
	return [...refusalOf(sleep.refusal), ...outcomeOf(sleep.outcome, sleep.noticed), ...courseOf(sleep), ...(works ? closedOf(sleep) : [])];
}

export interface QuestionWords {
	title: WordKey;
	lines: Line[];
}

const STUCK = {
	slow: { title: "sleep.slow.title", text: "sleep.slow.text" },
	slowStart: { title: "sleep.slowStart.title", text: "sleep.slowStart.text" },
	broken: { title: "sleep.brokenOff.title", text: "sleep.brokenOff.text" },
} as const satisfies Record<SleepQuestion["why"], { title: WordKey; text: WordKey }>;

/** The question "wait more or end it by force": what has happened and what a forced end costs. */
export function questionOf({ why, forceFailed }: SleepQuestion, kind: Sleep["kind"]): QuestionWords {
	const lines: Line[] = forceFailed ? [{ word: "sleep.forceFailed", tone: "error" }] : [];
	lines.push({ word: STUCK[why].text, tone: "quiet" });
	// The old server has written the world already, and the new one had little time to have something to lose.
	lines.push({ word: why === "slowStart" ? "sleep.forceWarningStart" : "sleep.forceWarning", tone: "attention" });
	if (kind === "restart") {
		lines.push({ word: "sleep.forceEndsRestart", tone: "attention" });
	}
	lines.push({ word: "sleep.afterForce", tone: "quiet" });
	return { title: kind === "restart" && why === "slow" ? "sleep.slowRestart.title" : STUCK[why].title, lines };
}

/** The question before the window closes while the one above waits for its answer: nobody can say that the world will end by itself. */
export function closingStuck({ why }: SleepQuestion, kind: Sleep["kind"]): { title: WordKey; text: WordKey[] } {
	const title = kind === "restart" ? "close.restarting.title" : "close.stopping.title";
	return { title, text: [`close.stuck.${why}`, "close.stuck.windows"] };
}

/** Whether the question before the window closes offers to put the world to sleep first, also a world that falls asleep already.
 * At the very end of it the core takes no such wish any more. */
export function offersSleep(sleep: Sleep | null): boolean {
	return sleep !== null && (sleep.canSleep || (sleep.busy && sleep.kind === "stop" && sleep.stage !== "rest" && !sleep.closing));
}
