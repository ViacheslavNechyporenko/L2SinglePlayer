import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import type { Sleep } from "../src/project.ts";
import { closedOf, closingStuck, courseOf, offersSleep, outcomeOf, questionOf, sleepButtons, sleepLines } from "../src/sleep.ts";

const NOTHING: Sleep = {
	stage: "idle",
	kind: null,
	by: null,
	left: null,
	busy: false,
	closing: false,
	noticed: false,
	canSleep: false,
	canRestart: false,
	canCancel: false,
	closed: null,
	restartClosed: null,
	question: null,
	outcome: null,
	refusal: null,
};
const AWAKE: Sleep = { ...NOTHING, canSleep: true, canRestart: true };
const FALLS: Sleep = { ...NOTHING, stage: "countdown", kind: "stop", by: "console", left: 9, busy: true, canCancel: true };

const words = (lines: { word: string }[]) => lines.map(({ word }) => word);
const home = (sleep: Sleep | null, world: "running" | "loginStopped" | "stopping" | "ready" = "running") => words(sleepLines({ sleep, verdict: { world } }));

test("a button is there only when the core allows it, and is closed while a command goes", () => {
	assert.deepEqual(sleepButtons(AWAKE, null), { sleep: "open", restart: "open", cancel: null });
	assert.deepEqual(sleepButtons(AWAKE, "sleep"), { sleep: "closed", restart: "closed", cancel: null });
	// Our own countdown: "put to sleep" becomes "cancel".
	assert.deepEqual(sleepButtons(FALLS, null), { sleep: null, restart: null, cancel: "open" });
	assert.deepEqual(sleepButtons(NOTHING, null), { sleep: null, restart: null, cancel: null });
	assert.deepEqual(sleepButtons(null, null), { sleep: null, restart: null, cancel: null });
});

test("our own countdown and the one of somebody else have different words", () => {
	assert.deepEqual(courseOf(FALLS), [{ word: "sleep.countdown.stop", args: { left: 9 }, tone: "quiet" }]);
	assert.deepEqual(words(courseOf({ ...FALLS, kind: "restart" })), ["sleep.countdown.restart"]);
	const other: Sleep = { ...AWAKE, canRestart: false, stage: "countdown", kind: "stop", by: "other", left: 47 };
	assert.deepEqual(words(courseOf(other)), ["sleep.other.stop", "sleep.join"]);
	assert.deepEqual(words(courseOf({ ...other, busy: true, canSleep: false })), ["sleep.other.stop", "sleep.joined"]);
	assert.deepEqual(words(courseOf({ ...other, kind: "restart", canSleep: false })), ["sleep.other.restart"]);
});

test("the launcher opened in the middle of its own countdown says how to follow it", () => {
	assert.deepEqual(words(courseOf({ ...FALLS, busy: false, canSleep: true })), ["sleep.countdown.stop", "sleep.join"]);
	assert.deepEqual(words(courseOf({ ...FALLS, by: null })), ["sleep.countdown.stop"]);
});

test("every stage after the countdown has words, and nothing is said when nothing goes on", () => {
	assert.deepEqual(home(AWAKE), []);
	assert.deepEqual(home(null), []);
	for (const stage of ["cancelling", "saving", "broken", "loading", "forcing", "rest"] as const) {
		assert.deepEqual(home({ ...FALLS, stage, by: null, left: null }, "stopping"), [`sleep.${stage}`]);
	}
});

test("a world that sleeps: what the server confirmed and what stayed open", () => {
	const asleep = { kind: "asleep", saved: "yes", left: [], unread: [] } as const;
	assert.deepEqual(outcomeOf({ ...asleep, left: [], unread: [] }), [{ word: "sleep.asleep", tone: "ok" }]);
	assert.deepEqual(words(outcomeOf({ ...asleep, saved: "unknown", left: ["a.exe (1)"], unread: ["b.exe (2)"] })), ["sleep.asleepUnknown", "sleep.left", "sleep.unread"]);
	assert.deepEqual(outcomeOf({ ...asleep, saved: "forced", left: [], unread: [] }), [{ word: "sleep.asleepForced", tone: "attention" }]);
	assert.deepEqual(outcomeOf({ kind: "cancelled" }), [{ word: "sleep.end.cancelled", tone: "quiet" }]);
	assert.deepEqual(outcomeOf(null), []);
});

test("the launcher closes the rest by itself: why is said first", () => {
	const rest: Sleep = { ...FALLS, stage: "rest", by: null, left: null, canCancel: false };
	assert.deepEqual(home({ ...rest, noticed: true }, "stopping"), ["sleep.noticed", "sleep.rest"]);
	assert.deepEqual(home(rest, "stopping"), ["sleep.rest"]);
	const outcome = { kind: "asleep", saved: "unknown", left: ["a.exe (1)"], unread: ["b.exe (2)"] } as const;
	const asleep: Sleep = { ...NOTHING, outcome: { ...outcome, left: [...outcome.left], unread: [...outcome.unread] } };
	assert.deepEqual(home({ ...asleep, noticed: true }, "ready"), ["sleep.noticed", "sleep.asleepUnknown", "sleep.left", "sleep.unread"]);
	assert.deepEqual(home(asleep, "ready"), ["sleep.asleepUnknown", "sleep.left", "sleep.unread"]);
	// It is said of a world that sleeps or closes, and of nothing else.
	assert.deepEqual(home({ ...FALLS, noticed: true }, "stopping"), ["sleep.countdown.stop"]);
	assert.deepEqual(home({ ...AWAKE, noticed: true, outcome: { kind: "wokeAgain" } }), ["sleep.end.wokeAgain"]);
});

test("why there are no buttons is said only of a world that works", () => {
	assert.deepEqual(closedOf({ ...NOTHING, closed: { kind: "foreign", home: "D:\\Other" } })[0]!.args, { home: "D:\\Other" });
	assert.deepEqual(words(closedOf({ ...NOTHING, closed: { kind: "blind", why: "no field" } })), ["sleep.closed.why"]);
	assert.deepEqual(words(closedOf({ ...NOTHING, closed: { kind: "blind", why: null } })), ["sleep.closed.blind"]);
	const old: Sleep = { ...NOTHING, closed: { kind: "notServed" } };
	assert.deepEqual(home(old), ["sleep.closed.notServed"]);
	assert.deepEqual(home(old, "ready"), []);
	assert.deepEqual(home({ ...AWAKE, canRestart: false, restartClosed: "noLogin" }, "loginStopped"), ["sleep.restartClosed.noLogin"]);
	assert.deepEqual(home({ ...AWAKE, canRestart: false, restartClosed: "rights" }), ["sleep.restartClosed.rights"]);
});

test("a refusal comes first, the server in its own words", () => {
	const refused = sleepLines({ sleep: { ...AWAKE, refusal: { kind: "server", text: "own words" } }, verdict: { world: "running" } });
	assert.deepEqual(refused, [{ word: "sleep.refused.server", args: { text: "own words" }, tone: "attention" }]);
	assert.deepEqual(home({ ...AWAKE, refusal: { kind: "noAnswer" } }), ["sleep.refused.noAnswer"]);
});

test("the question about a server that does not end: what a forced end costs", () => {
	const asks = (why: "slow" | "slowStart" | "broken", kind: "stop" | "restart", forceFailed = false) => {
		const { title, lines } = questionOf({ why, forceFailed }, kind);
		return [title, ...words(lines)];
	};
	assert.deepEqual(asks("slow", "stop"), ["sleep.slow.title", "sleep.slow.text", "sleep.forceWarning", "sleep.afterForce"]);
	assert.deepEqual(asks("broken", "stop", true), ["sleep.brokenOff.title", "sleep.forceFailed", "sleep.brokenOff.text", "sleep.forceWarning", "sleep.afterForce"]);
	// A restart: the world will not come up after it.
	assert.deepEqual(asks("slow", "restart"), ["sleep.slowRestart.title", "sleep.slow.text", "sleep.forceWarning", "sleep.forceEndsRestart", "sleep.afterForce"]);
	// The old server has saved the world already.
	assert.deepEqual(asks("slowStart", "restart"), ["sleep.slowStart.title", "sleep.slowStart.text", "sleep.forceWarningStart", "sleep.forceEndsRestart", "sleep.afterForce"]);
});

test("the cross while that question is open: nothing is said to end by itself", () => {
	assert.deepEqual(closingStuck({ why: "slow", forceFailed: false }, "stop"), { title: "close.stopping.title", text: ["close.stuck.slow", "close.stuck.windows"] });
	assert.deepEqual(closingStuck({ why: "slowStart", forceFailed: false }, "restart"), { title: "close.restarting.title", text: ["close.stuck.slowStart", "close.stuck.windows"] });
	// The question the player asked for is drawn before the other one: the core takes it for shown.
	const app = readFileSync(new URL("../src/App.tsx", import.meta.url), "utf8");
	const [close, stuck] = ["asked = <CloseQuestion", "asked = <StuckQuestion"].map((mark) => app.indexOf(mark));
	assert.ok(close! > 0 && close! < stuck!);
});

test("before the window closes: sleep is offered when the core allows it and while the world falls asleep", () => {
	assert.equal(offersSleep(AWAKE), true);
	assert.equal(offersSleep(FALLS), true);
	assert.equal(offersSleep({ ...FALLS, closing: true }), false);
	assert.equal(offersSleep({ ...FALLS, stage: "rest" }), false);
	assert.equal(offersSleep({ ...FALLS, kind: "restart" }), false);
	assert.equal(offersSleep({ ...NOTHING, closed: { kind: "notServed" } }), false);
	assert.equal(offersSleep(null), false);
});
