// Whether the launcher itself has a newer version: which of the two numbers from GitHub is news for this folder, what is kept of the
// answer, when to ask again and when the window about it opens. The numbers come from the core (src-tauri\src\launcher_release.rs), and
// nothing is downloaded here. No DOM and no React here: tests\launcherRelease.test.ts runs it.
import type { WordKey } from "./i18n";
import type { Folder, LauncherAnswer } from "./project";
import { compareParts } from "./projectVersion";
import { askedLongAgo, readTried, type Channel } from "./setup";

const PART = "(0|[1-9]\\d{0,8})";
const NUMBER = new RegExp(`^${PART}\\.${PART}\\.${PART}(?:-beta\\.([1-9]\\d{0,8}))?$`);

/** The parts of "0.2.0" or "0.2.0-beta.1" in the order they are compared; the release goes after all its trial versions. */
function partsOf(version: string): number[] | null {
	const found = NUMBER.exec(version);
	return found && [found[1], found[2], found[3], found[4] ?? Number.POSITIVE_INFINITY].map(Number);
}

/** Below zero - `a` goes before `b`; null - one of them is no version. */
export function compareVersions(a: string, b: string): number | null {
	return compareParts(partsOf(a), partsOf(b));
}

/** Whether this player is told of the trial versions. "main" is for those who want none of them; without a branch the launcher itself tells
 * which of the two he has taken. */
export function takesTrials(folder: Folder | null, own: string): boolean {
	return folder?.kind === "git" ? folder.branch !== "main" : Number.isFinite(partsOf(own)?.[3]);
}

/** The channel whose number is news for a folder from an archive while the player has not said which one it is from. It is never picked for him. */
export function likelyChannel(own: string): Channel {
	return takesTrials(null, own) ? "stage" : "main";
}

/** The last answer of GitHub, kept between the runs of the launcher: both numbers, for the folder may go to another branch. */
export interface StoredRelease {
	/** Date.now() of it. */
	at: number;
	release: string | null;
	trial: string | null;
}

/** null - GitHub said nothing: there is nothing to keep. */
export function releaseToStore({ kind, release, trial }: LauncherAnswer, at: number): StoredRelease | null {
	return kind === "answered" ? { at, release, trial } : null;
}

export interface NewLauncher {
	version: string;
	trial: boolean;
}

export type LauncherNews = { kind: "unknown" } | { kind: "latest"; at: number } | ({ kind: "newer"; at: number } & NewLauncher);

/** What the kept answer says to the launcher that works now: it may have been set up anew since. */
export function launcherNews(folder: Folder | null, own: string | null, stored: StoredRelease | null): LauncherNews {
	if (own === null || stored === null || !partsOf(own)) {
		return { kind: "unknown" };
	}
	const { at, release } = stored;
	const trial = takesTrials(folder, own) ? stored.trial : null;
	const isTrial = trial !== null && (release === null || (compareVersions(release, trial) ?? 0) < 0);
	const version = isTrial ? trial : release;
	return version !== null && (compareVersions(own, version) ?? 0) < 0 ? { kind: "newer", at, version, trial: isTrial } : { kind: "latest", at };
}

/** What the start of the launcher does: asks GitHub, looks at the kept answer because it is fresh, or nothing at all. */
export function atStart(enabled: boolean, tried: number | null, now: number): "ask" | "kept" | null {
	return !enabled ? null : askedLongAgo(tried, now) ? "ask" : "kept";
}

/** What the window tells of; null - there is nothing new, or the player does not want to hear of this version any more. */
export function offerOf(news: LauncherNews, skipped: string | null): NewLauncher | null {
	return news.kind === "newer" && news.version !== skipped ? { version: news.version, trial: news.trial } : null;
}

/** The line of the settings. */
export function launcherWord(news: LauncherNews): WordKey {
	return news.kind === "newer" && news.trial ? "launcher.news.newerTrial" : `launcher.news.${news.kind}`;
}

const ANSWER_KEY = "l2sp.launcher";
const TRIED_KEY = "l2sp.launcherTried";
const SKIPPED_KEY = "l2sp.launcherSkipped";

/** null - there is none, or it is spoiled. */
export function readStoredRelease(text: string | null): StoredRelease | null {
	let kept: Partial<Record<keyof StoredRelease, unknown>> | null;
	try {
		kept = JSON.parse(text ?? "null");
	} catch {
		return null;
	}
	const { at, release, trial } = kept ?? {};
	const isVersion = (value: unknown): value is string | null => value === null || (typeof value === "string" && partsOf(value) !== null);
	return typeof at === "number" && Number.isFinite(at) && isVersion(release) && isVersion(trial) ? { at, release, trial } : null;
}

export function storedRelease(): StoredRelease | null {
	return readStoredRelease(localStorage.getItem(ANSWER_KEY));
}

export function saveRelease(stored: StoredRelease): void {
	localStorage.setItem(ANSWER_KEY, JSON.stringify(stored));
}

export function lastTriedRelease(): number | null {
	return readTried(localStorage.getItem(TRIED_KEY));
}

export function saveTriedRelease(at: number): void {
	localStorage.setItem(TRIED_KEY, String(at));
}

/** The version the player does not want to hear of. */
export function skippedVersion(): string | null {
	return localStorage.getItem(SKIPPED_KEY);
}

export function skipVersion(version: string): void {
	localStorage.setItem(SKIPPED_KEY, version);
}
