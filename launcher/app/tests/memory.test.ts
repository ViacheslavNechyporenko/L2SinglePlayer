import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";
import { asksAboutMemory, currentVariant, neededGb, saveAsksAboutMemory, shortageArgs } from "../src/memory.ts";
import type { ServerMemory } from "../src/project.ts";

const GB = 2 ** 30;
const kept = new Map<string, string>();

beforeEach(() => {
	kept.clear();
	Object.assign(globalThis, {
		localStorage: {
			getItem: (key: string) => kept.get(key) ?? null,
			setItem: (key: string, value: string) => kept.set(key, value),
			removeItem: (key: string) => kept.delete(key),
		},
	});
});

test("the need is never shown smaller, the free part never larger", () => {
	assert.deepEqual(shortageArgs({ need: 14.98 * GB, free: 6.29 * GB, total: 15.9 * GB }), { need: 15, free: 6.2, total: 16 });
	assert.equal(neededGb(15 * GB), 15);
	// Short by a little: the two numbers must not look equal.
	assert.deepEqual(shortageArgs({ need: 15.02 * GB, free: 15 * GB, total: 32 * GB }), { need: 16, free: 15, total: 32 });
});

test("a size of its own is no variant", () => {
	const variants = [4, 6, 8, 12, 16].map((gb) => ({ gb, bots: 0, available: true, advised: false }));
	const current = (limit: ServerMemory["limit"]) =>
		currentVariant({ limit, variants, total: null, canUndo: false, outOfMemory: false, locked: null })?.gb;
	assert.equal(current({ kind: "set", bytes: 12 * GB }), 12);
	assert.equal(current({ kind: "set", bytes: 10 * GB }), undefined);
	assert.equal(current({ kind: "absent" }), undefined);
	assert.equal(current({ kind: "unknown" }), undefined);
});

test("the question is on until it is switched off, and can be brought back", () => {
	assert.equal(asksAboutMemory(), true);
	saveAsksAboutMemory(false);
	assert.equal(asksAboutMemory(), false);
	saveAsksAboutMemory(true);
	assert.equal(asksAboutMemory(), true);
	assert.equal(kept.size, 0);
});
