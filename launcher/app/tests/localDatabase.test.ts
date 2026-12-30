import assert from "node:assert/strict";
import { test } from "node:test";
import { databaseWord, failureAfter, stopOf } from "../src/localDatabase.ts";
import type { Activity, LocalDatabase, StepFailure, World } from "../src/project.ts";

const QUIET: LocalDatabase = { port: 3316, occupiedBy: null, ready: true, stuck: false };
const STUCK: LocalDatabase = { ...QUIET, stuck: true };

function state(activity: Activity, changes: { local?: LocalDatabase; game?: Activity; login?: Activity; world?: World } = {}) {
	const server = (activity: Activity = "stopped") => ({ activity, port: 1, occupiedBy: null });
	return {
		running: {
			database: { activity, processes: [], ports: null, local: changes.local ?? QUIET },
			gameServer: server(changes.game),
			loginServer: server(changes.login),
		},
		verdict: { world: changes.world ?? "ready" },
	};
}

test("the database of the folder sleeps, and only a world without it calls it stopped", () => {
	assert.equal(databaseWord(state("stopped")), "database.asleep");
	assert.equal(databaseWord(state("stopped", { world: "databaseLost", game: "running" })), "activity.stopped");
	for (const activity of ["running", "starting", "unknown", "occupied"] as const) {
		assert.equal(databaseWord(state(activity)), `activity.${activity}`);
	}
});

test("a database that is not made to the end does not sleep: it will not start with the world", () => {
	assert.equal(databaseWord(state("stopped", { local: { ...QUIET, ready: false }, world: "blocked" })), "activity.stopped");
});

test("the button is there only while the database is stuck", () => {
	assert.equal(stopOf(QUIET, null, null), null);
	assert.equal(stopOf(QUIET, "wake", null), null);
	assert.deepEqual(stopOf(STUCK, null, null), { stuck: true, button: "open", failure: null });
});

test("a folder without its own database has no button at all", () => {
	assert.equal(stopOf(null, null, "failed"), null);
	assert.equal(stopOf(null, "stopDatabase", null), null);
});

test("while the step runs the button says so, and another action closes it", () => {
	assert.deepEqual(stopOf(STUCK, "stopDatabase", null), { stuck: true, button: "stopping", failure: null });
	// A quiet check in between may find it stopped already: the button does not go away before the answer.
	assert.equal(stopOf(QUIET, "stopDatabase", null)?.button, "stopping");
	assert.equal(stopOf(STUCK, "wake", null)?.button, "closed");
});

test("how a failure is told", () => {
	assert.deepEqual(stopOf(STUCK, null, "failed"), { stuck: true, button: "open", failure: "database.failed" });
	assert.equal(stopOf(STUCK, null, "timedOut")?.failure, "database.timedOut");
	assert.equal(stopOf(STUCK, null, "notStarted")?.failure, "memory.notStarted");
	// The core counts its thirty seconds anew: the words stay, the button waits.
	assert.deepEqual(stopOf(QUIET, null, "timedOut"), { stuck: false, button: null, failure: "database.timedOut" });
	assert.equal(stopOf(STUCK, "stopDatabase", "failed")?.failure, null);
});

test("an old failure does not come back", () => {
	const failure: StepFailure = { kind: "failed", details: "PID 40 does not stop" };
	const after = (...states: Parameters<typeof failureAfter>[1][]) => states.reduce<StepFailure | null>(failureAfter, failure);
	const works = state("running", { local: STUCK });
	// It is true as long as the database works for nobody, and a check that failed says nothing.
	assert.equal(after(works, null, state("unknown"), state("starting")), failure);
	// Stopped after all, the world wakes, sleeps again, and the database is still going down.
	const wakes = state("starting", { game: "starting", login: "running", world: "starting" });
	assert.equal(after(works, state("stopped"), wakes, state("running")), null);
	assert.equal(after(state("stopped"), works), null);
	assert.equal(after(state("occupied"), works), null);
	assert.equal(after(state("running", { game: "running" }), works), null);
	assert.equal(after(state("running", { login: "running" }), works), null);
	assert.equal(after(state("running", { game: "unknown" }), works), null);
	// The world was first: the fresh state says it.
	assert.equal(failureAfter({ kind: "closed", details: null }, works), null);
});
