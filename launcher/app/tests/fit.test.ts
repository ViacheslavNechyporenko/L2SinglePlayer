import assert from "node:assert/strict";
import { test } from "node:test";
import { heightToAsk } from "../src/fit.ts";

const FRAME = [56, 36];

test("the first answer is the frame and the higher page", () => {
	assert.equal(heightToAsk(FRAME, [470, 689], null), 781);
	assert.equal(heightToAsk(FRAME, [470, 200], null), 562);
});

test("the same height is not asked twice", () => {
	assert.equal(heightToAsk(FRAME, [470, 689], 781), null);
	// The lower page changed: nothing for the window.
	assert.equal(heightToAsk(FRAME, [510, 689], 781), null);
});

test("more and less are both asked", () => {
	assert.equal(heightToAsk(FRAME, [470, 707], 781), 799);
	assert.equal(heightToAsk(FRAME, [470, 598], 781), 690);
});

test("a part of a pixel is rounded up, and no new question for less than a pixel", () => {
	assert.equal(heightToAsk(FRAME, [470, 688.2], null), 781);
	assert.equal(heightToAsk(FRAME, [470, 688.8], 781), null);
});
