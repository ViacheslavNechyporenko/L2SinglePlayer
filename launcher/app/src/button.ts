// The one button of the Home page. What it may do is decided by the core (src-tauri\src\verdict.rs), here is only how it looks.
// No DOM and no React here: tests\button.test.ts runs it.
import type { Action, Busy, Job, Verdict } from "./project";

export interface Button {
	word:
		| "home.wake"
		| "home.waking"
		| "home.asleep"
		| "home.restarts"
		| "home.play"
		| "home.opening"
		| "home.install"
		| "home.installCourse"
		| "home.updateCourse"
		| "home.repairCourse";
	/** wait - something is on its way; lock - the reason stands under the button; none - it can be pressed. */
	mark: "wait" | "lock" | "none";
	/** What a press does; null - nothing. "install" only opens the page of the work: "Setup", or "Diagnostics" for a repair. */
	action: Action | null;
}

/** The server reads its settings at the start: the world waits for the change of them. */
export function changesMemory(busy: Busy | null): boolean {
	return busy === "setMemory" || busy === "undoMemory";
}

/** The same for its rates. */
export function changesRates(busy: Busy | null): boolean {
	return busy === "setRates" || busy === "undoRates";
}

/** The files of the game are being changed in the folder of the player, or he shows that folder. */
export function changesClient(busy: Busy | null): boolean {
	return busy === "useOwnClient" || busy === "forgetClient";
}

/** An installation, an update or a repair of the server is being begun. The bot AI model, the game and the voice do not touch the world (getsAside). */
export function startsJob(busy: Busy | null): boolean {
	return busy === "install" || busy === "update" || busy === "switch" || busy === "repair" || busy === "databaseWindow";
}

/** A download beside the world is being begun. */
export function getsAside(busy: Busy | null): boolean {
	return busy === "installLlm" || busy === "installClient" || busy === "installVoice";
}

/** The card of the voice, of the administrator or of the bots that settle the world says itself why the press did nothing. */
export function saysItself(busy: Busy | null): boolean {
	return busy === "startVoice" || busy === "companionGuide" || busy === "listCharacters" || busy === "giveRights" || busy === "takeRights" || busy === "orderPopulation" || busy === "cancelPopulation";
}

/** The word for each work of the server: these three pages say it in their own words. */
export function ofJob<T>({ kind }: Pick<Job, "kind">, install: T, update: T, repair: T): T {
	return kind === "install" ? install : kind === "update" ? update : repair;
}

/** `job` - the work on the server that goes on (setup.ts serverJob). */
export function buttonOf(verdict: Pick<Verdict, "world" | "action"> | undefined, busy: Busy | null, job: Pick<Job, "kind"> | null = null): Button {
	if (job) {
		return { word: ofJob(job, "home.installCourse", "home.updateCourse", "home.repairCourse"), mark: "wait", action: "install" };
	}
	if (busy === "wake" || verdict?.world === "starting") {
		return { word: "home.waking", mark: "wait", action: null };
	}
	if (verdict?.world === "stopping") {
		return { word: "home.asleep", mark: "wait", action: null };
	}
	if (verdict?.world === "restarting") {
		return { word: "home.restarts", mark: "wait", action: null };
	}
	if (busy === "play") {
		return { word: "home.opening", mark: "wait", action: null };
	}
	// The world would come up on a database that goes down, or its new language models beside those that are being stopped. The way to the page "Setup" is open whatever goes on.
	if (verdict?.action && (verdict.action === "install" || (!changesMemory(busy) && !changesRates(busy) && !changesClient(busy) && !startsJob(busy) && busy !== "stopDatabase" && busy !== "stopModels"))) {
		return { word: `home.${verdict.action}`, mark: "none", action: verdict.action };
	}
	return { word: verdict?.world === "running" ? "home.play" : "home.wake", mark: "lock", action: null };
}
