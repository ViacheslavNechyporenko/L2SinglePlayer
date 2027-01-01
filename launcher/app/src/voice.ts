// The voice of the companions in words: whether it is downloaded with the server, what the button of Home does, why it cannot be turned on
// now. What is true is decided by the core (ProjectState.voice, Setup.install.voice). No DOM and no React here: tests\voice.test.ts runs it.
import { asideNow, comes, elsewhere, leftAt } from "./aside";
import { roomFor, roomWord, type ClientView, type Room, type Word } from "./client";
import type { WordKey } from "./i18n";
import type { Busy, InstallPlan, Order, ProjectState, Setup, StepFailure } from "./project";
import type { Line } from "./sleep";

/** The programs of the voice as the launcher would download them: bytes - of the download, disk - what they take in their place, needed -
 * what has to be free before it, seconds - about how long it takes. */
export interface VoiceOffer {
	bytes: number;
	disk: number;
	needed: number;
	seconds: number;
}

/** src-tauri\src\voice*.rs */
export interface VoiceView {
	/** partial - an unfinished download or some of the files. */
	engines: "ready" | "partial" | "none";
	/** works - the helper of this folder is at work; asking - Windows asks for the rights, or the helper is being built. */
	helper: { kind: "off" | "asking" | "works" | "refused" } | { kind: "failed"; failure: StepFailure };
	/** Why it cannot be turned on now. */
	locked: "noFile" | "updating" | "loading" | "notReady" | "asleep" | null;
	/** docs\companion_guide.pdf is there. */
	guide: boolean;
}

const CHOICE_KEY = "l2sp.withVoice";
const OFF = "off";

/** The voice comes with the server unless the player said no. */
export function storedVoiceChoice(): boolean {
	return localStorage.getItem(CHOICE_KEY) !== OFF;
}

export function saveVoiceChoice(takes: boolean): void {
	if (takes) {
		localStorage.removeItem(CHOICE_KEY);
	} else {
		localStorage.setItem(CHOICE_KEY, OFF);
	}
}

/** Whether the disk has room for the voice and for what comes before it: it is the last one. */
export function roomForVoice(install: Pick<InstallPlan, "client" | "llm" | "voice" | "needed">, client: Pick<ClientView, "free"> | null, before: { server: boolean; llm: boolean; client: boolean }): Room {
	const { needed, free } = roomFor(before.client ? install : { ...install, client: null }, client, before);
	const all = needed + (install.voice?.needed ?? 0);
	return { needed: all, free, enough: free === null || free >= all };
}

/** What step 25 says in English, and the same for the player; its own words stand beside. tests\voice.test.ts looks them up in the step. */
export const REASONS = [
	["no source gave", "client.reason.net"],
	["SHA-256 mismatch", "client.reason.pinned"],
	["curl.exe is not found", "voice.reason.noCurl"],
	["not enough space on the disk", "client.reason.space"],
	["an antivirus", "voice.reason.antivirus"],
] as const satisfies readonly (readonly [string, WordKey])[];

/** null - these words are not known: only what the step says is shown. */
export function voiceReason(details: string | null): WordKey | null {
	return REASONS.find(([said]) => details?.includes(said))?.[1] ?? null;
}

/** Only the voice, beside whatever the world does. */
export const ALONE = { server: false, llm: false, client: false } as const;

/** Whether "Install" brings the voice too. */
export function takesVoice(offer: VoiceOffer | null, room: Room, choice: boolean): boolean {
	return offer !== null && room.enough && choice;
}

type Seen = Pick<ProjectState, "voice" | "setup" | "client">;

/** The step works at it now: this launcher's, or somebody else's. */
export function voiceComes(setup: Setup | null): boolean {
	return comes(setup?.job, "voice") || elsewhere(setup) === "voice";
}

/** Nothing stands in the way of its download. The world is not asked: it lives on beside it. */
export function mayGetVoice({ setup, client }: Pick<Seen, "setup" | "client">, busy: Busy | null): boolean {
	return setup !== null && busy === null && getClosed({ setup, client }) === null && setup.install.voice !== null;
}

/** Why the download cannot be begun now; null - it can. */
export function getClosed({ setup, client }: Pick<Seen, "setup" | "client">): Word | null {
	if (!setup) {
		return null;
	}
	const { job, closed } = setup;
	if (job) {
		return { word: job.background ? "voice.waitsLoad" : "voice.locked.updating" };
	}
	if (closed && closed !== "world" && closed !== "unknown") {
		return { word: `setup.closed.${closed}` };
	}
	return roomWord(roomForVoice(setup.install, client, ALONE));
}

/** What the button of the voice does; order null - it only waits or is locked. */
export interface VoiceButton {
	word: WordKey;
	order: Extract<Order, { kind: "installVoice" | "startVoice" }> | null;
	/** wait - something is on its way; lock - `lines` say why. */
	mark: "wait" | "lock" | "none";
}

export interface VoiceShown {
	lines: Line[];
	/** The words of the helper or of Windows as they are. */
	details: string | null;
	/** null - there is nothing to press: the voice works, or only the wizard can bring it. */
	button: VoiceButton | null;
	/** What stands beside the button "Download" is its size. */
	offer: VoiceOffer | null;
}

/** Why the helper did not start, in the words of the player. */
export function voiceFailureWord({ kind }: StepFailure): WordKey {
	return kind === "notStarted" ? "voice.failed.notStarted" : kind === "timedOut" ? "voice.failed.timedOut" : "voice.failed";
}

/** How the voice is and what can be done about it. */
export function voiceShown(state: Seen, busy: Busy | null): VoiceShown | null {
	const { voice, setup } = state;
	if (!voice) {
		return null;
	}
	const { engines, helper, locked } = voice;
	const shown = (lines: Line[], button: VoiceButton | null, more: Partial<VoiceShown> = {}): VoiceShown => ({ lines, button, details: null, offer: null, ...more });
	// What works goes first: nothing else is of use to the player then.
	if (helper.kind === "works") {
		return shown([{ word: "voice.works", tone: "ok" }], null);
	}
	if (voiceComes(setup) || locked === "loading") {
		// How far it is stands in the line of the downloads.
		return shown([{ word: asideNow(setup)?.stage === "voice" || elsewhere(setup) === "voice" ? "voice.comes" : "voice.waits", tone: "quiet" }], { word: "voice.get", order: null, mark: "wait" });
	}
	if (engines !== "ready") {
		const offer = setup?.install.voice ?? null;
		const failed = setup?.last && leftAt(setup.last, "voice") === "failed";
		const line: Line = failed ? { word: "voice.getFailed", tone: "attention" } : { word: engines === "partial" ? "voice.partial" : "voice.none", tone: "quiet" };
		if (!offer) {
			return shown([line, { word: "voice.noStep", tone: "quiet" }], null);
		}
		const begins = busy === "installVoice";
		const closed = begins ? null : getClosed(state);
		const word: WordKey = begins ? "setup.begins" : engines === "partial" ? "voice.getRest" : "voice.get";
		const may = mayGetVoice(state, busy);
		return shown([line, ...(closed ? [{ ...closed, tone: "quiet" } as const] : [])], { word, order: may ? { kind: "installVoice" } : null, mark: begins ? "wait" : closed ? "lock" : "none" }, { offer });
	}
	if (locked === "noFile") {
		return shown([{ word: "voice.noStep", tone: "quiet" }], null);
	}
	if (helper.kind === "asking" || busy === "startVoice") {
		return shown([{ word: "voice.asking", tone: "attention" }], { word: "voice.start", order: null, mark: "wait" });
	}
	if (locked) {
		return shown([{ word: `voice.locked.${locked}`, tone: "quiet" }], { word: "voice.start", order: null, mark: "lock" });
	}
	const button: VoiceButton = { word: "voice.start", order: busy === null ? { kind: "startVoice" } : null, mark: "none" };
	switch (helper.kind) {
		case "refused":
			return shown([{ word: "voice.refused", tone: "attention" }], button);
		case "failed":
			return shown([{ word: voiceFailureWord(helper.failure), tone: "attention" }], button, { details: helper.failure.details });
		default:
			return shown([{ word: "voice.off", tone: "quiet" }], button);
	}
}

/** The same for Home, beside "Play": not before there is a server, and not when only the wizard could help. The card of "Settings" says
 * the rest. */
export function homeVoice(state: Seen & { verdict: Pick<ProjectState["verdict"], "ready"> }, busy: Busy | null): VoiceShown | null {
	const shown = voiceShown(state, busy);
	const { job } = state.setup ?? {};
	const works = state.voice?.helper.kind === "works";
	if (!shown || !state.verdict.ready || (job && !job.background)) {
		return null;
	}
	return works || shown.button ? shown : null;
}
