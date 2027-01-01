// The slots of the bot AI model in words: what the file says, what may be applied, what to warn about. What is true is decided by
// the core (src-tauri\src\llm_slots.rs). No DOM and no React here: tests\slots.test.ts runs it.
import type { Busy, LlmSlots } from "./project";

export type SlotsChoice = 1 | 2;

/** The order on the card: the faster first. */
export const SLOTS_CHOICES: readonly SlotsChoice[] = [2, 1];

/** What the file says, when it is one of the choices; no file is two slots. */
export function fileChoice({ setting }: Pick<LlmSlots, "setting">): SlotsChoice | null {
	return setting.kind === "slots" && (setting.slots === 1 || setting.slots === 2) ? setting.slots : null;
}

/** "Apply" works: nothing stands in the way, nothing else is pressed, and the choice is not what the file says. */
export function mayApplySlots(slots: Pick<LlmSlots, "setting" | "locked">, picked: SlotsChoice | null, busy: Busy | null): boolean {
	return slots.locked === null && busy === null && picked !== null && picked !== fileChoice(slots);
}

/** The video memory was short at the last start: the number was changed after it - see from the next start; that start had one
 * slot - look into the log of the model; otherwise - put one slot. What the file says now does not decide it: the core tells
 * with what slots the start went (failedWith) and whether the file was changed after it (changedSince). */
export function shortageWord(
	slots: Pick<LlmSlots, "outOfMemory" | "failedWith" | "changedSince">,
): "slots.short" | "slots.shortOne" | "slots.shortChanged" | null {
	if (!slots.outOfMemory) {
		return null;
	}
	if (slots.changedSince) {
		return "slots.shortChanged";
	}
	return slots.failedWith === 1 ? "slots.shortOne" : "slots.short";
}

/** The model at work has another number than the file. */
export function differsWord(
	slots: Pick<LlmSlots, "running" | "differs">,
): "slots.differs.one" | "slots.differs.two" | "slots.differs.other" | null {
	if (!slots.differs || slots.running === null) {
		return null;
	}
	return slots.running === 1 ? "slots.differs.one" : slots.running === 2 ? "slots.differs.two" : "slots.differs.other";
}

/** What the file says, in a word of the card. */
export function nowWord(slots: Pick<LlmSlots, "setting">): "slots.now.one" | "slots.now.two" | "slots.now.own" | "slots.now.unknown" {
	const { setting } = slots;
	if (setting.kind === "unknown") {
		return "slots.now.unknown";
	}
	const choice = fileChoice(slots);
	return choice === 1 ? "slots.now.one" : choice === 2 ? "slots.now.two" : "slots.now.own";
}
