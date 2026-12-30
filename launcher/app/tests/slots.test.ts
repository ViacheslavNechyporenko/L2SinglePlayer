import assert from "node:assert/strict";
import { test } from "node:test";
import type { LlmSlots } from "../src/project.ts";
import { differsWord, fileChoice, mayApplySlots, nowWord, shortageWord, SLOTS_CHOICES } from "../src/slots.ts";

function slots(setting: LlmSlots["setting"], changes: Partial<LlmSlots> = {}): LlmSlots {
	return { setting, running: null, outOfMemory: false, failedWith: null, changedSince: false, differs: false, locked: null, ...changes };
}

const TWO = slots({ kind: "slots", slots: 2 });
const ONE = slots({ kind: "slots", slots: 1 });
const OWN = slots({ kind: "own", text: "3" });
const UNKNOWN = slots({ kind: "unknown" });

test("the faster choice comes first, and only 1 and 2 are offered", () => {
	assert.deepEqual(SLOTS_CHOICES, [2, 1]);
});

test("what the file says", () => {
	assert.equal(fileChoice(TWO), 2);
	assert.equal(fileChoice(ONE), 1);
	assert.equal(fileChoice(OWN), null);
	assert.equal(fileChoice(UNKNOWN), null);
	// The core sends only 1 and 2 as "slots"; anything else is no choice of the card.
	assert.equal(fileChoice(slots({ kind: "slots", slots: 3 })), null);
	assert.deepEqual([TWO, ONE, OWN, UNKNOWN].map(nowWord), ["slots.now.two", "slots.now.one", "slots.now.own", "slots.now.unknown"]);
});

test("Apply works only for another choice, with nothing in the way", () => {
	assert.equal(mayApplySlots(TWO, 2, null), false, "the file says it already");
	assert.equal(mayApplySlots(TWO, 1, null), true);
	assert.equal(mayApplySlots(ONE, 2, null), true);
	assert.equal(mayApplySlots(TWO, null, null), false);
	// An own value is not replaced unasked, and either choice replaces it when asked.
	assert.equal(mayApplySlots(OWN, null, null), false);
	assert.equal(mayApplySlots(OWN, 2, null), true);
	assert.equal(mayApplySlots(UNKNOWN, 1, null), true);
	assert.equal(mayApplySlots(TWO, 1, "setSlots"), false, "the step runs");
	assert.equal(mayApplySlots(TWO, 1, "wake"), false);
	assert.equal(mayApplySlots({ ...TWO, locked: "noStep" }, 1, null), false);
	assert.equal(mayApplySlots({ ...TWO, locked: "updating" }, 1, null), false);
});

test("the warning about the video memory goes by the start that fell, not by the file now", () => {
	assert.equal(shortageWord(TWO), null);
	assert.equal(shortageWord({ ...ONE, failedWith: 1 }), null, "the memory was enough");
	// That start had two slots, or it is not known: advise one slot.
	assert.equal(shortageWord({ ...TWO, outOfMemory: true, failedWith: 2 }), "slots.short");
	assert.equal(shortageWord({ ...TWO, outOfMemory: true }), "slots.short");
	assert.equal(shortageWord({ ...OWN, outOfMemory: true }), "slots.short");
	// That start had one slot: one slot does not help, whatever the file says now.
	assert.equal(shortageWord({ ...ONE, outOfMemory: true, failedWith: 1 }), "slots.shortOne");
	assert.equal(shortageWord({ ...TWO, outOfMemory: true, failedWith: 1 }), "slots.shortOne");
	// One slot was applied after the start with two fell: no advice, the next start tells.
	assert.equal(shortageWord({ ...ONE, outOfMemory: true, changedSince: true }), "slots.shortChanged");
	assert.equal(shortageWord({ ...ONE, outOfMemory: true }), "slots.short", "the file alone says nothing of that start");
	assert.equal(shortageWord({ ...TWO, outOfMemory: true, changedSince: true }), "slots.shortChanged");
});

test("the model at work with another number", () => {
	assert.equal(differsWord(TWO), null);
	assert.equal(differsWord({ ...TWO, running: 2 }), null, "the same number");
	assert.equal(differsWord({ ...TWO, running: 1, differs: true }), "slots.differs.one");
	assert.equal(differsWord({ ...ONE, running: 2, differs: true }), "slots.differs.two");
	assert.equal(differsWord({ ...TWO, running: 3, differs: true }), "slots.differs.other");
	assert.equal(differsWord({ ...TWO, running: null, differs: true }), null);
});
