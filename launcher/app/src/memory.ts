// The memory of the computer in words, and whether the player wants to be asked about it before the world wakes.
// No DOM and no React here: tests\memory.test.ts runs it.
import type { MemoryQuestion, ServerMemory, Variant } from "./project";

const GB = 2 ** 30;

/** Up: "about 15" for 14.98 - the world needs no less. */
export function neededGb(bytes: number): number {
	return Math.ceil(bytes / GB);
}

/** Down, to a tenth: what is shown as free is there. */
export function freeGb(bytes: number): number {
	return Math.floor((bytes / GB) * 10) / 10;
}

/** The number on the box: Windows shows 15.9 of 16. */
export function wholeGb(bytes: number): number {
	return Math.round(bytes / GB);
}

/** To a tenth. */
export function roundGb(bytes: number): number {
	return Math.round((bytes / GB) * 10) / 10;
}

/** The places of the words about the shortage. */
export function shortageArgs({ need, free, total }: Pick<MemoryQuestion, "need" | "free" | "total">) {
	return { need: neededGb(need), free: freeGb(free), total: wholeGb(total) };
}

/** The variant the server has now; undefined - a size of its own, for example 10 GB. */
export function currentVariant({ limit, variants }: ServerMemory): Variant | undefined {
	return limit.kind === "set" ? variants.find(({ gb }) => gb * GB === limit.bytes) : undefined;
}

const STORAGE_KEY = "l2sp.memoryQuestion";
const OFF = "off";

export function asksAboutMemory(): boolean {
	return localStorage.getItem(STORAGE_KEY) !== OFF;
}

export function saveAsksAboutMemory(asks: boolean): void {
	if (asks) {
		localStorage.removeItem(STORAGE_KEY);
	} else {
		localStorage.setItem(STORAGE_KEY, OFF);
	}
}
