import assert from "node:assert/strict";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { Job, ProjectState, Service, World } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { closingWords } = await import("../src/closing.ts");
const { translate } = await import("../src/i18n/index.ts");

type Changes = { job?: Partial<Job>; sleep?: Partial<NonNullable<ProjectState["sleep"]>>; client?: { work: string | null; entry: { kind: string } }; game?: Service["activity"]; login?: Service["activity"] };

/** Only what the words are made of. */
function state(world: World, { job, sleep, client, game = "stopped", login = "stopped" }: Changes = {}): ProjectState {
	const now = { phase: "llmModel", bytes: null, total: null, slow: false } as const;
	const work: Job = { kind: "llm", background: true, percent: 40, asidePercent: 40, seconds: 9, now, stages: [{ id: "llm", state: "running", seconds: 9 }], ...job };
	const given = {
		verdict: { world },
		running: { gameServer: { activity: game }, loginServer: { activity: login } },
		setup: { job: job ? work : null },
		client,
		sleep: sleep ? { question: null, busy: false, kind: null, canSleep: false, ...sleep } : null,
	};
	return given as unknown as ProjectState;
}

const BESIDE = { job: {} };
const ALONE = { title: "close.llm.title", text: ["close.llm"] };

test("only the model is being set up: nothing is said of a world that does not work", () => {
	for (const world of ["ready", "playable", "blocked", "noStartFile", "databaseStopped", "databaseBusy", "occupied"] as const) {
		assert.deepEqual(closingWords(state(world, BESIDE)), ALONE, world);
	}
	for (const language of ["ru", "en"] as const) {
		assert.notEqual(translate(language, "close.llm.title"), translate(language, "close.title"));
	}
});

test("the world works beside the model: the question is about the world, with a line about the model", () => {
	assert.deepEqual(closingWords(state("running", { ...BESIDE, sleep: { canSleep: true } })), { title: "close.title", text: ["close.lives", "close.sleep", "close.llm"] });
	assert.deepEqual(closingWords(state("running", { ...BESIDE, game: "running" })).text, ["close.lives", "close.howToStop", "close.llm"]);
	// By the servers, whatever the world is called: another program may hold the port of the other one.
	assert.equal(closingWords(state("occupied", { ...BESIDE, login: "running" })).title, "close.title");
	assert.equal(closingWords(state("loginStopped", { ...BESIDE, game: "starting" })).title, "close.title");
	// It is not known whether it sleeps.
	assert.equal(closingWords(state("unknown", BESIDE)).title, "close.title");
	for (const [world, title] of [["starting", "close.starting.title"], ["restarting", "close.restarting.title"], ["gameStopped", "close.login.title"], ["databaseLost", "close.title"]] as const) {
		const { title: said, text } = closingWords(state(world, BESIDE));
		assert.deepEqual([said, text.at(-1)], [title, "close.llm"], world);
	}
	const falls = closingWords(state("stopping", { ...BESIDE, sleep: { busy: true, kind: "stop" } }));
	assert.deepEqual(falls.text, ["close.stopping.followed", "close.llm"]);
});

test("the game comes beside the world: alone, or after the model", () => {
	const stage = (id: "llm" | "client", state: "done" | "failed" | "running" | "waiting") => ({ id, state, seconds: null });
	const given = (...stages: ReturnType<typeof stage>[]) => ({ job: { stages } });
	assert.deepEqual(closingWords(state("ready", given(stage("client", "running")))), { title: "close.client.title", text: ["close.client"] });
	assert.deepEqual(closingWords(state("ready", given(stage("llm", "failed"), stage("client", "running")))).text, ["close.client"]);
	// The model comes to its end without the launcher, and the game is not begun.
	assert.deepEqual(closingWords(state("ready", given(stage("llm", "running"), stage("client", "waiting")))), { title: "close.both.title", text: ["close.both"] });
	assert.deepEqual(closingWords(state("running", { ...given(stage("client", "running")), game: "running" })).text, ["close.lives", "close.howToStop", "close.client"]);
	for (const language of ["ru", "en"] as const) {
		assert.equal(new Set((["close.llm", "close.client", "close.both"] as const).map((key) => translate(language, key))).size, 3);
	}
	assert.match(translate("ru", "close.both"), /«Продолжить»/);
});

test("the folder of the player: the step goes on without the launcher, and the question of Windows does not come", () => {
	const at = (world: World, work: string | null, kind: string, changes: Changes = {}) => closingWords(state(world, { client: { work, entry: { kind } }, ...changes }));
	assert.deepEqual(at("ready", "taking", "open"), { title: "close.folder.title", text: ["close.folder.taking"] });
	assert.deepEqual(at("ready", "taking", "closed").text, ["close.folder.taking", "close.folder.entry"]);
	assert.deepEqual(at("ready", "returning", "closed"), { title: "close.folder.title", text: ["close.folder.returning"] });
	assert.deepEqual(at("running", "returning", "open", { sleep: { canSleep: true } }), { title: "close.title", text: ["close.lives", "close.sleep", "close.folder.returning"] });
	assert.equal(at("ready", null, "open").title, "close.over.title");
});

test("without the model: the work, the world, or nothing any more", () => {
	const install = { kind: "install", background: false, asidePercent: null } as const;
	assert.deepEqual(closingWords(state("installing", { job: install })), { title: "close.install.title", text: ["close.install.last"] });
	assert.deepEqual(closingWords(state("running", { sleep: { canSleep: true }, game: "running" })), { title: "close.title", text: ["close.lives", "close.sleep"] });
	// A server that does not end is more important than the work that waits for it.
	const stuck = closingWords(state("stopping", { job: install, sleep: { busy: true, kind: "stop", question: { why: "slow", forceFailed: false } } }));
	assert.equal(stuck.title, "close.stopping.title");
	assert.ok(stuck.text.includes("close.stuck.slow"));
	// The download has ended while the question stood open.
	assert.deepEqual(closingWords(state("ready")), { title: "close.over.title", text: ["close.over"] });
	assert.equal(closingWords(state("unknown")).title, "close.title");
	assert.equal(closingWords(null).title, "close.title");
});
