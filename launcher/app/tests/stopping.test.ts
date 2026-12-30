// Stopping a download beside the world: when it is offered, how it ends, how it goes on, the answers before the window closes
// (src\stopping.ts, asideEnd.ts, closing.ts).
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { Job, JobEnd, ProjectState, Setup, SetupFailure, StageId, StageView, World } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { keepsFailure, stopFailure, stopOf } = await import("../src/stopping.ts");
const { closingAnswers, closingWords } = await import("../src/closing.ts");
const { endOf, mayRepeat, orderOf, repeatOf, repeatWord } = await import("../src/setup.ts");
const { asideLeft, endedAside, leftAt } = await import("../src/aside.ts");
const { ASLEEP, beside, GAME_OFFER, IN_PLACE, SETUP_READY, stages, STRONG, VOICE_OFFER } = await import("../src/demoSetup.ts");
const { demoVoice, VOICE_DEMOS } = await import("../src/demoVoice.ts");
const { translate } = await import("../src/i18n/index.ts");
const { stopRu } = await import("../src/i18n/stopRu.ts");
const { stopEn } = await import("../src/i18n/stopEn.ts");

const NO = { llm: false, client: false, voice: false };
const view = (id: StageId, state: StageView["state"]): StageView => ({ id, state, seconds: null });
const LOADS: Job = beside("llm", 21, 50, 237, stages(["llm", "running", 237], ["client", "waiting", null], ["voice", "waiting", null]));
const left = (offers: Partial<Setup["install"]>, last: JobEnd | null = null): Setup => ({ ...SETUP_READY, install: { ...IN_PLACE, ...offers }, last });
const stoppedAt = (stage: StageId, ...views: StageView[]): JobEnd => ({ kind: "install", result: { kind: "stopped", stage }, also: [], stages: views, seconds: 9 });

function state(setup: Setup, world: World = "ready", changes: object = {}): ProjectState {
	const service = { activity: world === "running" ? "running" : "stopped" };
	return { ...{ setup, verdict: { ...ASLEEP, world }, llm: null, client: null, sleep: null, running: { gameServer: service, loginServer: service } }, ...changes } as unknown as ProjectState;
}

test("the button: only beside the world, and only while it can be broken off", () => {
	assert.equal(stopOf(null, null), null);
	assert.equal(stopOf({ ...LOADS, background: false }, null), null);
	assert.equal(stopOf(LOADS, null)?.state, "open");
	assert.equal(stopOf(LOADS, "play")?.state, "closed");
	assert.equal(stopOf({ ...LOADS, canStop: false }, null)?.state, "locked");
	assert.equal(stopOf(LOADS, "stopLoading")?.state, "stopping");
	assert.equal(stopOf({ ...LOADS, canStop: false, stopping: true }, null)?.state, "stopping");
	const words = readFileSync(new URL("../src/ui/StopLoading.tsx", import.meta.url), "utf8");
	assert.equal(words.match(/perform\(\{ kind: "stopLoading", close: false \}\)/g)?.length, 2);
	assert.equal(translate("ru", "stop.goes"), "Останавливаем…");
});

test("it did not stop: it is said while the download goes on, and no longer", () => {
	const press: SetupFailure = { kind: "closed", details: null, of: "stopLoading" };
	const ofCore = { ...LOADS, stopFailed: { kind: "timedOut", details: "10 seconds" } as const };
	const said = (job: Job | null, setupFailure: SetupFailure | null = null) => stopFailure({ refused: null, setupFailure, job });
	assert.equal(said(LOADS), null);
	assert.deepEqual(said(ofCore), { details: "10 seconds" });
	assert.equal(said({ ...ofCore, stopping: true }), null);
	assert.deepEqual(said(LOADS, press), { details: null });
	assert.equal(said(LOADS, { ...press, of: "installLlm" }), null);
	assert.deepEqual(stopFailure({ refused: { order: { kind: "stopLoading", close: true }, details: "fell" }, setupFailure: null, job: LOADS }), { details: "fell" });
	assert.deepEqual([keepsFailure(press, LOADS), keepsFailure(press, null)], [true, false]);
	assert.deepEqual([keepsFailure({ ...press, of: "installLlm" }, LOADS), keepsFailure({ ...press, of: "installLlm" }, null)], [false, true]);
});

test("the end is calm: what is downloaded is kept, and one button goes on with all that is left", () => {
	const last = stoppedAt("llm", view("core", "done"), view("llm", "waiting"), view("client", "waiting"), view("voice", "waiting"));
	const setup = left({ llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER }, last);
	const end = endOf(last, state(setup));
	assert.deepEqual([end.title, end.tone, end.stage, end.details, end.retry, end.also], ["setup.stopped.title", "quiet", null, null, true, []]);
	assert.equal(end.lines[0]?.word, "setup.stopped.kept");
	assert.ok(end.lines.every(({ tone }) => tone === "ok" || tone === "quiet"));
	assert.match(translate("ru", "setup.stopped.kept"), /Скачанное сохранено/);
	assert.deepEqual([repeatWord(last, setup), repeatOf(last, setup), mayRepeat("llm", setup, null, null)], ["setup.continueLoad", "llm", true]);
	assert.equal(translate("ru", "setup.continueLoad"), "Продолжить загрузку");
	assert.deepEqual(orderOf("llm", setup, null, false, NO), { kind: "installLlm", client: true, voice: true });
	assert.deepEqual([endedAside(last, setup), leftAt(last, "llm"), leftAt(last, "voice")], ["stopped", "stopped", null]);
});

test("only what is left goes on: a step that came to its end in time counts as done", () => {
	const last = stoppedAt("client", view("llm", "done"), view("client", "waiting"), view("voice", "waiting"));
	const setup = left({ client: GAME_OFFER, voice: VOICE_OFFER }, last);
	assert.deepEqual(asideLeft(last, setup), { llm: false, client: true, voice: true });
	assert.ok(endOf(last, state(setup)).lines.some(({ word }) => word === "setup.failed.llmCame"));
	assert.deepEqual(orderOf(repeatOf(last, setup) as "client", setup, null, false, NO), { kind: "installClient", voice: true });
	const voice = left({ voice: VOICE_OFFER }, stoppedAt("voice", view("llm", "done"), view("client", "done"), view("voice", "waiting")));
	assert.deepEqual(orderOf(repeatOf(voice.last!, voice) as "voice", voice, null, false, NO), { kind: "installVoice" });
	// All of it has come since: there is nothing to go on with.
	const over = endOf(last, state(left({}, last)));
	assert.deepEqual([over.retry, over.lines[0]?.word], [false, "setup.stopped.over"]);
});

test("three failures at once: each is named with its own reason, and all of them are repeated", () => {
	const failure = { kind: "busy", details: null } as const;
	const last: JobEnd = {
		kind: "install",
		result: { kind: "failed", stage: "llm", failure },
		also: [{ stage: "client", failure }, { stage: "voice", failure: { kind: "failed", details: "SETUP 25 FAILED: no source gave x" } }],
		stages: [view("llm", "failed"), view("client", "failed"), view("voice", "failed")],
		seconds: 9,
	};
	const setup = left({ llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER }, last);
	const end = endOf(last, state(setup));
	assert.deepEqual([end.title, end.also?.map(({ stage }) => stage)], ["setup.unfinished.more", ["client", "voice"]]);
	assert.deepEqual(end.also?.[1]?.lines.map(({ word }) => word), ["setup.failed.stage", "client.reason.net"]);
	assert.deepEqual(orderOf(repeatOf(last, setup) as "llm", setup, null, false, NO), { kind: "installLlm", client: true, voice: true });
});

test("before the window closes: three answers for a download alone", () => {
	const at = (job: Job | null, world: World = "ready", changes: object = {}) => closingAnswers(state({ ...left({}), job }, world, changes));
	assert.deepEqual(at(LOADS), { go: "close.goesOn", stop: "close.stop" });
	// What is being put in its place is not broken off.
	assert.deepEqual(at({ ...LOADS, canStop: false }), { go: "close.goesOn", stop: null });
	// The world lives: "close" is about it, and the download can still be stopped - its button says that it is the download.
	assert.deepEqual(at(LOADS, "running"), { go: "close.close", stop: "close.stopLoad" });
	assert.equal(translate("ru", "close.stopLoad"), "Остановить загрузку и закрыть");
	assert.deepEqual(at({ ...LOADS, canStop: false, stopping: true }), { go: "close.close", stop: null });
	assert.deepEqual(at({ ...LOADS, background: false }), { go: "close.close", stop: null });
	assert.deepEqual([at(null), closingAnswers(null)], [{ go: "close.close", stop: null }, { go: "close.close", stop: null }]);
	assert.deepEqual([translate("ru", "close.goesOn"), translate("ru", "close.stop"), translate("ru", "close.stay")], ["Докачать без лаунчера", "Остановить и закрыть", "Остаться"]);
	const question = readFileSync(new URL("../src/ui/CloseQuestion.tsx", import.meta.url), "utf8");
	assert.match(question, /stop \? \[answer\(stop, onStop\)\]/);
	assert.match(readFileSync(new URL("../src/App.tsx", import.meta.url), "utf8"), /onStop=\{\(\) => perform\(\{ kind: "stopLoading", close: true \}\)\}/);
});

test("the words of the question: what comes to its end without the launcher and what does not", () => {
	const at = (job: Job, world: World = "ready") => closingWords(state({ ...left({}), job }, world)).text;
	const only = (...views: Parameters<typeof stages>) => ({ ...LOADS, stages: stages(...views) });
	assert.deepEqual(at(only(["voice", "running", 1])), ["close.voice"]);
	assert.deepEqual(at(only(["llm", "running", 1], ["client", "waiting", null])), ["close.both"]);
	assert.deepEqual(at(LOADS), ["close.more"]);
	assert.deepEqual(at(only(["client", "running", 1], ["voice", "waiting", null])), ["close.more"]);
	assert.deepEqual(at({ ...LOADS, stopping: true }), ["close.stops"]);
	assert.equal(at(LOADS, "running").at(-1), "close.more");
});

test("the demo: it stops, or it does not, and the words are for a beginner", async (t) => {
	const real = Date.now;
	let late = 0;
	Date.now = () => real() + late;
	t.after(() => (Date.now = real));
	const press = async (name: string) => {
		late = 0;
		const began = await demoVoice("stop_loading", { close: false }, name, state(VOICE_DEMOS[name]!.setup));
		const goes = (await began!.next("project_state")).setup!;
		assert.equal(stopOf(goes.job, null)?.state, "stopping");
		late = 60_000;
		return (await began!.next("project_state")).setup!;
	};
	const ended = await press("loadsStop");
	assert.deepEqual([ended.job, ended.last?.result, ended.closed], [null, { kind: "stopped", stage: "llm" }, null]);
	const stuck = await press("loadsStuck");
	assert.equal(stopFailure({ refused: null, setupFailure: null, job: stuck.job })?.details, "The download programs have not gone in 10 seconds.");
	assert.equal(endOf(VOICE_DEMOS.loadsStopped!.setup.last!, state(VOICE_DEMOS.loadsStopped!.setup)).title, "setup.stopped.title");
	assert.deepEqual(Object.keys(stopRu).sort(), Object.keys(stopEn).sort());
	for (const [key, said] of [...Object.entries(stopRu), ...Object.entries(stopEn)]) {
		assert.doesNotMatch(said, /процесс|\bprocess\b|curl|powershell|ошибк|error/i, key);
	}
});
