import assert from "node:assert/strict";
import { test } from "node:test";
import { buttonOf } from "../src/button.ts";

test("the button does what the core allows", () => {
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, null), { word: "home.wake", mark: "none", action: "wake" });
	assert.deepEqual(buttonOf({ world: "running", action: "play" }, null), { word: "home.play", mark: "none", action: "play" });
});

test("locked: the name of what it will do one day", () => {
	for (const world of ["noRoot", "occupied", "unknown", "gameStopped", "loginStopped", "updating", "blocked", "noStartFile", "databaseStopped", "databaseBusy", "databaseLost"] as const) {
		assert.deepEqual(buttonOf({ world, action: null }, null), { word: "home.wake", mark: "lock", action: null });
	}
	assert.deepEqual(buttonOf({ world: "running", action: null }, null), { word: "home.play", mark: "lock", action: null });
	assert.deepEqual(buttonOf(undefined, null), { word: "home.wake", mark: "lock", action: null });
});

test("waiting: from the press to the end of the loading, and while the game opens", () => {
	const waking = { word: "home.waking", mark: "wait", action: null };
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, "wake"), waking);
	assert.deepEqual(buttonOf({ world: "starting", action: null }, null), waking);
	assert.deepEqual(buttonOf({ world: "stopping", action: null }, null), { word: "home.asleep", mark: "wait", action: null });
	assert.deepEqual(buttonOf({ world: "restarting", action: null }, null), { word: "home.restarts", mark: "wait", action: null });
	assert.deepEqual(buttonOf({ world: "running", action: "play" }, "play"), { word: "home.opening", mark: "wait", action: null });
});

test("Install is the way to the page Setup: open whatever goes on, and during the work it leads to its course", () => {
	const install = { word: "home.install", mark: "none", action: "install" };
	assert.deepEqual(buttonOf({ world: "blocked", action: "install" }, null), install);
	assert.deepEqual(buttonOf({ world: "blocked", action: "install" }, "setMemory"), install);
	assert.deepEqual(buttonOf({ world: "installing", action: null }, null, { kind: "install" }), { word: "home.installCourse", mark: "wait", action: "install" });
	assert.deepEqual(buttonOf({ world: "updating", action: null }, null, { kind: "update" }), { word: "home.updateCourse", mark: "wait", action: "install" });
	// The step of somebody else: no course to show.
	assert.deepEqual(buttonOf({ world: "updating", action: null }, null, null), { word: "home.wake", mark: "lock", action: null });
	for (const busy of ["install", "update"] as const) {
		assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, busy), { word: "home.wake", mark: "lock", action: null });
	}
});

test("the world waits for the change of the server memory", () => {
	for (const busy of ["setMemory", "undoMemory", "setRates", "undoRates"] as const) {
		assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, busy), { word: "home.wake", mark: "lock", action: null });
	}
	// The database of the folder goes down: the world would come up on it.
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, "stopDatabase"), { word: "home.wake", mark: "lock", action: null });
	// Its new language models would start beside those that are being stopped.
	assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, "stopModels"), { word: "home.wake", mark: "lock", action: null });
	// The files of the game are changed, or its folder is being shown.
	for (const busy of ["useOwnClient", "forgetClient"] as const) {
		assert.deepEqual(buttonOf({ world: "ready", action: "wake" }, busy), { word: "home.wake", mark: "lock", action: null });
		assert.deepEqual(buttonOf({ world: "running", action: "play" }, busy), { word: "home.play", mark: "lock", action: null });
	}
	// The download of the game and the question of Windows do not touch the world.
	for (const busy of ["installClient", "allowEntry"] as const) {
		assert.equal(buttonOf({ world: "ready", action: "wake" }, busy).action, "wake");
	}
	// The browser or a folder opens: nothing to wait for.
	assert.equal(buttonOf({ world: "ready", action: "wake" }, "page").action, "wake");
});
