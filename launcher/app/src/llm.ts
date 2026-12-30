// The bot AI model on this computer in words: whether it is set up with the server, what the video card means for it, what the card of
// "Intelligence" shows. What is true is decided by the core (src-tauri\src\setup_plan.rs, llm_switch.rs). No DOM and no React here:
// tests\llm.test.ts runs it.
import { asideNow, comes, elsewhere, leftAt, maybeAwake } from "./aside";
import type { WordArgs, WordKey } from "./i18n";
import { roundGb, wholeGb } from "./memory";
import type { Busy, LlmOffer, LlmSwitch, ModelService, ProjectState, Setup } from "./project";

const CHOICE_KEY = "l2sp.withLlm";
const ON = "on";
const OFF = "off";

/** null - the player has not chosen: the video card decides. */
export function storedChoice(): boolean | null {
	const kept = localStorage.getItem(CHOICE_KEY);
	return kept === ON ? true : kept === OFF ? false : null;
}

export function saveChoice(takes: boolean): void {
	localStorage.setItem(CHOICE_KEY, takes ? ON : OFF);
}

/** Whether "Install" sets the model up too. */
export function takesLlm(offer: LlmOffer | null, choice: boolean | null): boolean {
	return offer !== null && (choice ?? offer.weak === null);
}

export interface Word {
	word: WordKey;
	args?: WordArgs;
}

/** What the launcher has found out about the video card. A weak one says its memory to a tenth: 3.4 is not 4. */
export function cardWord({ card, memory, weak }: LlmOffer): Word {
	const bytes = memory ?? 0;
	switch (weak) {
		case null:
			return { word: "llm.card.good", args: { card, gb: wholeGb(bytes) } };
		case "memory":
			return { word: "llm.card.memory", args: { card, gb: roundGb(bytes) } };
		default:
			return { word: `llm.card.${weak}` };
	}
}

/** The model is on its way beside the world: no advice to install it is needed. */
export function onTheWay(setup: Pick<Setup, "job" | "closed"> | null | undefined): boolean {
	return (setup?.job?.background === true && comes(setup.job, "llm")) || elsewhere(setup) === "llm";
}

/** What can be done with the server while something comes beside the world; null - nothing to promise: it is busy, or it is not for the launcher to set up. */
export function meanwhile({ verdict: { ready, clientReady, action }, setup }: Pick<ProjectState, "verdict" | "setup">): WordKey | null {
	if (!ready) {
		return setup && setup.install.stages.length > 0 && setup.install.closed === null ? "llm.can.later" : null;
	}
	return action === null ? null : clientReady ? "llm.can.play" : "llm.can.wake";
}

/** When a model that is being downloaded begins to work. */
export function worksFrom({ verdict }: { verdict: Pick<ProjectState["verdict"], "world"> }): WordKey {
	return maybeAwake(verdict) ? "llm.loads.next" : "llm.wakes";
}

/** What the card of the model shows. */
export type Place =
	/** percent null - the server comes first. The game comes after the model: while it does, the model is here or has failed. */
	| { kind: "loads"; percent: number | null }
	/** Step 08 of somebody else brings it. */
	| { kind: "elsewhere" }
	/** left - how the last try ended; installed - its files are here all the same, so the switch is too. */
	| { kind: "offer"; offer: LlmOffer; left: ReturnType<typeof leftAt>; installed: boolean }
	| { kind: "installed" }
	/** Not here, and the step of this version of the project is only for the wizard. */
	| { kind: "absent" };

export function placeOf(setup: Pick<Setup, "job" | "last" | "install" | "closed"> | null, { installed }: LlmSwitch): Place {
	if (comes(setup?.job, "llm")) {
		return { kind: "loads", percent: asideNow(setup)?.percent ?? null };
	}
	if (elsewhere(setup) === "llm") {
		return { kind: installed ? "installed" : "elsewhere" };
	}
	const offer = setup?.install.llm;
	if (offer) {
		return { kind: "offer", offer, left: setup.last && leftAt(setup.last, "llm"), installed };
	}
	return { kind: installed ? "installed" : "absent" };
}

export function mayUse({ locked }: LlmSwitch, busy: Busy | null): boolean {
	return locked === null && busy === null;
}

/** What the switch means now. A model at work is not touched by it. */
export function useWord({ on }: LlmSwitch, { activity }: Pick<ModelService, "activity">): WordKey {
	const works = activity === "running" || activity === "starting" || activity === "silent";
	return on ? "llm.use.on" : works ? "llm.use.offLater" : "llm.use.off";
}
