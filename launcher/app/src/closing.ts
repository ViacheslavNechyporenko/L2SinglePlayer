// The question before the window closes, in words: what becomes of the world and of a work without the launcher. Whether it is asked is
// decided by the core (src-tauri\src\closing.rs). No DOM and no React here: tests\closing.test.ts runs it.
import { asideNow, ASIDES, comes, type Aside } from "./aside";
import type { WordKey } from "./i18n";
import type { Busy, ProjectState, World } from "./project";
import { closingJob, serverJob } from "./setup";
import { closingStuck } from "./sleep";
import { stopOf } from "./stopping";

export interface ClosingWords {
	title: WordKey;
	text: WordKey[];
}

const WORKS: ClosingWords = { title: "close.title", text: ["close.lives", "close.howToStop"] };
/** The world can be put to sleep from here: how to do it in the window of the server is of no use then. */
const SLEEPS: ClosingWords = { title: "close.title", text: ["close.lives", "close.sleep"] };
/** The launcher follows a world that falls asleep: without it the neighbours of the server stay open. */
const FALLS: ClosingWords = { title: "close.stopping.title", text: ["close.stopping.followed"] };
const WORDS: Partial<Record<World, ClosingWords>> = {
	databaseLost: { title: "close.title", text: ["close.databaseLost.lives"] },
	starting: { title: "close.starting.title", text: ["close.starting.lives", "close.starting.howToStop"] },
	stopping: { title: "close.stopping.title", text: ["close.stopping.lives"] },
	restarting: { title: "close.restarting.title", text: ["close.restarting.lives"] },
	gameStopped: { title: "close.login.title", text: ["close.login.lives"] },
};
/** What the question was asked for has ended while it stood open. */
const OVER: ClosingWords = { title: "close.over.title", text: ["close.over"] };

/** A server works, or it is not known whether it does. */
function lives({ verdict: { world }, running: { gameServer, loginServer } }: ProjectState): boolean {
	const works = [gameServer, loginServer].some(({ activity }) => activity === "running" || activity === "starting");
	return works || world === "running" || world === "loginStopped" || world === "unknown" || WORDS[world] !== undefined;
}

function ofWorld({ sleep, verdict }: ProjectState): ClosingWords {
	return WORDS[verdict.world] ?? (sleep?.canSleep ? SLEEPS : WORKS);
}

const ASIDE: Record<Aside, { title: WordKey; line: WordKey }> = {
	llm: { title: "close.llm.title", line: "close.llm" },
	client: { title: "close.client.title", line: "close.client" },
	voice: { title: "close.voice.title", line: "close.voice" },
};

/** A step at work comes to its end without the launcher, and the next one is not begun. */
function ofAside(setup: ProjectState["setup"]): { title: WordKey; line: WordKey } | null {
	const now = asideNow(setup);
	if (!now) {
		return null;
	}
	if (setup?.job?.stopping) {
		return { title: ASIDE[now.stage].title, line: "close.stops" };
	}
	const next = ASIDES.filter((one) => one !== now.stage && comes(setup?.job, one));
	if (next.length === 0) {
		return ASIDE[now.stage];
	}
	return { title: "close.both.title", line: now.stage === "llm" && next.length === 1 && next[0] === "client" ? "close.both" : "close.more" };
}

/** The answers beside "stay". */
export interface ClosingAnswers {
	/** "Close the launcher", or what it means for the download when nothing else is asked about. */
	go: "close.close" | "close.goesOn";
	/** "Stop and close": only of what comes beside the world, and only while it can be broken off; null - it is not offered. Beside a world that
	 * lives it is said what is stopped. */
	stop: "close.stop" | "close.stopLoad" | null;
}

export function closingAnswers(state: ProjectState | null, busy: Busy | null = null): ClosingAnswers {
	const world = state !== null && worldLine(state) !== null;
	const alone = state !== null && !world && !state.client?.work && ofAside(state.setup) !== null;
	// Another press closes the answers for a moment and does not take them away.
	const at = stopOf(state?.setup?.job, busy)?.state;
	return { go: alone && !serverJob(state.setup) && !state.setup?.job?.stopping ? "close.goesOn" : "close.close", stop: at === "open" || at === "closed" ? (world ? "close.stopLoad" : "close.stop") : null };
}

/** Step 37 in the folder of the player: the launcher does not stop it, and only the launcher asks Windows for the way in after it. */
function ofFolder(client: ProjectState["client"] | undefined): ClosingWords | null {
	const work = client?.work;
	if (!client || !work) {
		return null;
	}
	const later = work === "taking" && client.entry.kind !== "open";
	return { title: "close.folder.title", text: [`close.folder.${work}`, ...(later ? (["close.folder.entry"] as const) : [])] };
}

/** What is said of the world; null - nothing of it lives. */
function worldLine(state: ProjectState): ClosingWords | null {
	const { sleep } = state;
	const falls = sleep?.busy && sleep.kind === "stop";
	return sleep?.question ? closingStuck(sleep.question, sleep.kind) : falls ? FALLS : lives(state) ? ofWorld(state) : null;
}

export function closingWords(state: ProjectState | null): ClosingWords {
	if (!state) {
		return WORKS;
	}
	const { sleep, setup, client } = state;
	const job = serverJob(setup);
	// The world that falls asleep before the work may be stuck: what that means is more important than the work that has not begun.
	if (job && !sleep?.question) {
		return closingJob(job);
	}
	const world = worldLine(state);
	const aside = ofAside(setup);
	const beside = ofFolder(client) ?? (aside && { title: aside.title, text: [aside.line] });
	if (!beside) {
		return world ?? OVER;
	}
	return world ? { ...world, text: [...world.text, ...beside.text] } : beside;
}
