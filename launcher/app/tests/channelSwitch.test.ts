// The way of a folder to another channel, as the page shows it. That the core goes no other way is its own test (channel_switch_tests.rs).
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { Folder, Setup } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { maySwitch, offersSwitch, switchLeft, turnsOf, wayOf } = await import("../src/channelSwitch.ts");
const { mayRepeat } = await import("../src/setup.ts");
const { startsJob } = await import("../src/button.ts");
const { translate } = await import("../src/i18n/index.ts");

const on = (branch: string, channel = true): Folder => ({ kind: "git", branch, sha: "a".repeat(40), channel });
const READY = { folder: on("main"), unfinished: false, closed: null, job: null, install: { closed: null } } as unknown as Setup;
const states = (branch: string, own: string | null, main: string | null, stage: string | null) => turnsOf(branch, own, { main, stage }).map(({ state }) => state);

test("only forward, and the same number is no way back", () => {
	assert.deepEqual(turnsOf("main", "2026.12.24", { main: "2026.12.29", stage: "2026.12.25.2" }), [
		{ channel: "main", version: "2026.12.24", state: "now" },
		{ channel: "stage", version: "2026.12.25.2", state: "open" },
	]);
	assert.deepEqual(states("main", "2026.12.24", "2026.12.24", "2026.12.24"), ["now", "open"]);
	assert.deepEqual(states("stage", "2026.12.25.2", "2026.12.24", "2026.12.25.2"), ["older", "now"]);
	assert.deepEqual(states("stage", "2026.12.25.10", "2026.12.25.9", null), ["older", "now"]);
	assert.deepEqual(states("dev", "2026.12.24", "2026.12.24", "2026.12.25.2"), ["open", "open"]);
});

test("a number that is not known opens nothing", () => {
	assert.deepEqual(states("main", "2026.12.24", "2026.12.24", null), ["now", "unknown"]);
	assert.deepEqual(states("main", null, "2026.12.24", "2026.12.25"), ["now", "unknown"]);
	assert.deepEqual(states("main", "mine", "2026.12.24", "2026.12.25"), ["now", "unknown"]);
	assert.deepEqual(turnsOf("dev", "2026.12.24", null).map(({ state }) => state), ["unknown", "unknown"]);
});

test("the only way is taken by itself, of two the player picks one", () => {
	const one = turnsOf("main", "2026.12.24", { main: null, stage: "2026.12.25" });
	assert.equal(wayOf(one, null)?.channel, "stage");
	assert.equal(wayOf(one, "main")?.channel, "stage");
	const two = turnsOf("dev", "2026.12.24", { main: "2026.12.24", stage: "2026.12.25" });
	assert.equal(wayOf(two, null), null);
	assert.equal(wayOf(two, "main")?.channel, "main");
	assert.equal(wayOf(turnsOf("stage", "2026.12.25", { main: "2026.12.24", stage: null }), "main"), null);
});

test("where the button is, and when it works", () => {
	for (const [folder, offered] of [[on("main"), true], [on("dev"), true], [on("feature/x", false), false], [{ kind: "zip" }, false], [{ kind: "own" }, false]] as [Folder, boolean][]) {
		assert.equal(offersSwitch({ folder, unfinished: false }), offered);
		assert.equal(offersSwitch({ folder, unfinished: true }), false);
	}
	assert.equal(maySwitch(READY, null), true);
	assert.equal(maySwitch(READY, "wake"), false);
	// "main" of December 2026 cannot be put to sleep from here: the player stops it himself first.
	assert.equal(maySwitch({ ...READY, closed: "world" }, null), false);
	assert.equal(maySwitch({ ...READY, job: {} } as Setup, null), false);
	assert.equal(maySwitch({ ...READY, install: { ...READY.install, closed: "halfWorld" } }, null), false);
	assert.equal(startsJob("switch"), true);
});

test("a switch that did not come out is repeated as one", () => {
	assert.equal(switchLeft(on("main"), "stage"), "stage");
	// It has come there: what is left is an ordinary update.
	assert.equal(switchLeft(on("stage"), "stage"), null);
	assert.equal(switchLeft(on("main"), null), null);
	assert.equal(switchLeft({ kind: "zip" }, "stage"), null);
	assert.equal(switchLeft(null, "stage"), null);
	// Whatever is known of the channel the folder is still on.
	assert.equal(mayRepeat("update", READY, null, null, { kind: "latest", at: 1 }), true);
	const page = readFileSync(new URL("../src/ui/Setup.tsx", import.meta.url), "utf8");
	assert.match(page, /if \(kind === "update" && updates\.switching\) \{[^}]+setTurning\(\{ to: updates\.switching \}\)/);
	assert.match(page, /if \(kind === "update"\) \{\s+updates\.switchTo\(null\);/);
});

test("the names of the channels are the same everywhere", () => {
	for (const [language, stable, beta] of [["ru", "Стабильн", "Бет"], ["en", "Stable", "Beta"]] as const) {
		assert.ok(translate(language, "setup.channel.main").startsWith(stable) && translate(language, "setup.channel.stage").startsWith(beta));
		assert.ok(translate(language, "setup.switch.to.main").includes(stable));
		assert.ok(translate(language, "setup.switch.to.stage").includes(beta) && translate(language, "setup.switch.to.stage").includes(stable));
	}
});
