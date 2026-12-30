// The voice of the companions: what is offered, what is closed and why, which order goes to the core (src\voice.ts).
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { ProjectState, Setup } from "../src/project.ts";
import type { VoiceView } from "../src/voice.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { ALONE, homeVoice, mayGetVoice, REASONS, roomForVoice, saveVoiceChoice, storedVoiceChoice, takesVoice, voiceFailureWord, voiceReason, voiceShown } = await import("../src/voice.ts");
const { beside, GAME_OFFER, IN_PLACE, SETUP_READY, stages, STRONG, VOICE_OFFER } = await import("../src/demoSetup.ts");
const { demoVoice, VOICE_DEMOS, voiceOf } = await import("../src/demoVoice.ts");
const { endOf, orderOf, repeatOf } = await import("../src/setup.ts");
const { translate, isWordKey } = await import("../src/i18n/index.ts");
const { voiceRu } = await import("../src/i18n/voiceRu.ts");
const { voiceEn } = await import("../src/i18n/voiceEn.ts");

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	value: {
		getItem: (key: string) => kept.get(key) ?? null,
		setItem: (key: string, value: string) => kept.set(key, value),
		removeItem: (key: string) => kept.delete(key),
	},
});

const project = (path: string) => readFileSync(new URL(`../../../${path}`, import.meta.url), "utf8");
const page = (path: string) => readFileSync(new URL(`../src/ui/${path}`, import.meta.url), "utf8");

const HERE: VoiceView = { engines: "ready", helper: { kind: "off" }, locked: null, guide: true };
const NONE: VoiceView = { ...HERE, engines: "none", locked: "notReady" };
const OFFERED: Setup = { ...SETUP_READY, install: { ...IN_PLACE, voice: VOICE_OFFER } };

type Seen = Pick<ProjectState, "voice" | "setup" | "client"> & { verdict: { ready: boolean } };
const seen = (voice: VoiceView | null, setup: Setup = SETUP_READY, ready = true): Seen => ({ voice, setup, client: null, verdict: { ready } });
const words = (state: Seen, busy: Parameters<typeof voiceShown>[1] = null) => voiceShown(state, busy)?.lines.map(({ word }) => word);
const button = (state: Seen, busy: Parameters<typeof voiceShown>[1] = null) => voiceShown(state, busy)?.button;

test("the tick: on from the start, and a player who said no is remembered", () => {
	assert.equal(storedVoiceChoice(), true);
	saveVoiceChoice(false);
	assert.deepEqual([storedVoiceChoice(), kept.size], [false, 1]);
	saveVoiceChoice(true);
	assert.deepEqual([storedVoiceChoice(), kept.size], [true, 0]);
	const room = { needed: 1, free: 2, enough: true };
	assert.equal(takesVoice(VOICE_OFFER, room, true), true);
	assert.equal(takesVoice(VOICE_OFFER, room, false), false);
	assert.equal(takesVoice(VOICE_OFFER, { ...room, enough: false }, true), false);
	assert.equal(takesVoice(null, room, true), false);
});

test("the room on the disk is counted with what comes before the voice, and without what does not", () => {
	const plan = { needed: 5e9, llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER };
	const needed = (server: boolean, llm: boolean, client: boolean) => roomForVoice(plan, null, { server, llm, client }).needed;
	assert.equal(roomForVoice(plan, null, ALONE).needed, VOICE_OFFER.needed);
	assert.ok(needed(true, false, false) >= VOICE_OFFER.needed + 5e9);
	assert.ok(needed(true, true, false) > needed(true, false, false));
	assert.ok(needed(true, true, true) > needed(true, true, false));
	const alone = (free: number | null) => roomForVoice(plan, { free }, ALONE).enough;
	// Zero is a full disk, null - nobody knows.
	assert.deepEqual([alone(VOICE_OFFER.needed), alone(VOICE_OFFER.needed - 1), alone(0), alone(null)], [true, false, false, true]);
});

test("the voice is not here: one button downloads it, and says why it cannot", () => {
	assert.deepEqual(words(seen(NONE, OFFERED)), ["voice.none"]);
	assert.deepEqual(button(seen(NONE, OFFERED)), { word: "voice.get", order: { kind: "installVoice" }, mark: "none" });
	assert.equal(voiceShown(seen(NONE, OFFERED), null)?.offer, VOICE_OFFER);
	const partial = seen({ ...NONE, engines: "partial" }, OFFERED);
	assert.deepEqual([words(partial), button(partial)?.word], [["voice.partial"], "voice.getRest"]);
	// The world lives on beside the download: neither its work nor an unknown state closes it.
	for (const closed of ["world", "unknown"] as const) {
		assert.equal(mayGetVoice(seen(NONE, { ...OFFERED, closed }), null), true, closed);
	}
	for (const closed of ["busy", "llmElsewhere", "clientElsewhere", "ownFolder"] as const) {
		const state = seen(NONE, { ...OFFERED, closed });
		assert.equal(mayGetVoice(state, null), false, closed);
		assert.deepEqual([words(state), button(state)?.order, button(state)?.mark], [["voice.none", `setup.closed.${closed}`], null, "lock"], closed);
	}
	const model = seen(NONE, { ...OFFERED, closed: "busy", job: beside("llm", 5, 5, 9, stages(["llm", "running", 9])) });
	assert.deepEqual([words(model), button(model)?.order], [["voice.none", "voice.waitsLoad"], null]);
	const full = { ...seen(NONE, OFFERED), client: { free: 0 } as ProjectState["client"] };
	assert.deepEqual([button(full)?.order, button(full)?.mark, words(full)?.length], [null, "lock", 2]);
	// Another press is on its way, and this one.
	assert.deepEqual([button(seen(NONE, OFFERED), "wake")?.order, button(seen(NONE, OFFERED), "installVoice")], [null, { word: "setup.begins", order: null, mark: "wait" }]);
	// A project whose step the launcher does not know: the wizard.
	assert.deepEqual([words(seen(NONE)), button(seen(NONE))], [["voice.none", "voice.noStep"], null]);
});

test("while it comes it is said so, whoever brings it", () => {
	const at = (setup: Setup) => seen({ ...NONE, locked: "loading" }, setup);
	const mine = at({ ...OFFERED, closed: "busy", job: beside("voice", 37, 37, 48, stages(["voice", "running", 48])) });
	assert.deepEqual([words(mine), button(mine)?.order, button(mine)?.mark], [["voice.comes"], null, "wait"]);
	assert.deepEqual(words(at({ ...OFFERED, closed: "busy", job: beside("llm", 5, 5, 9, stages(["llm", "running", 9], ["voice", "waiting", null])) })), ["voice.waits"]);
	assert.deepEqual(words(at({ ...OFFERED, closed: "voiceElsewhere" })), ["voice.comes"]);
});

test("the voice is here: the button turns it on, and it cannot be turned off from here", () => {
	assert.deepEqual([words(seen(HERE)), button(seen(HERE))], [["voice.off"], { word: "voice.start", order: { kind: "startVoice" }, mark: "none" }]);
	assert.deepEqual(button(seen(HERE), "wake")?.order, null);
	for (const state of [seen({ ...HERE, helper: { kind: "asking" } })]) {
		assert.deepEqual([words(state), button(state)?.order, button(state)?.mark], [["voice.asking"], null, "wait"]);
	}
	assert.deepEqual(words(seen(HERE), "startVoice"), ["voice.asking"]);
	const works = seen({ ...HERE, helper: { kind: "works" }, locked: "updating" });
	assert.deepEqual([words(works), button(works)], [["voice.works"], null]);
	const refused = seen({ ...HERE, helper: { kind: "refused" } });
	assert.deepEqual([words(refused), button(refused)?.order], [["voice.refused"], { kind: "startVoice" }]);
	const failed = seen({ ...HERE, helper: { kind: "failed", failure: { kind: "timedOut", details: "own words" } } });
	assert.deepEqual([words(failed), voiceShown(failed, null)?.details, button(failed)?.order], [["voice.failed.timedOut"], "own words", { kind: "startVoice" }]);
	assert.deepEqual((["notStarted", "timedOut", "failed"] as const).map((kind) => voiceFailureWord({ kind, details: null })), ["voice.failed.notStarted", "voice.failed.timedOut", "voice.failed"]);
	for (const locked of ["updating", "notReady", "asleep"] as const) {
		const state = seen({ ...HERE, locked });
		assert.deepEqual([words(state), button(state)?.order, button(state)?.mark], [[`voice.locked.${locked}`], null, "lock"], locked);
	}
	assert.deepEqual([words(seen({ ...HERE, locked: "noFile" })), button(seen({ ...HERE, locked: "noFile" }))], [["voice.noStep"], null]);
	assert.equal(voiceShown(seen(null), null), null);
});

test("Home: beside Play, but not before there is a server and not when only the wizard could help", () => {
	assert.ok(homeVoice(seen(HERE), null));
	assert.ok(homeVoice(seen(NONE, OFFERED), null));
	assert.ok(homeVoice(seen({ ...HERE, helper: { kind: "works" } }), null));
	assert.equal(homeVoice(seen(HERE, SETUP_READY, false), null), null);
	assert.equal(homeVoice(seen(NONE), null), null);
	const update = { ...beside("install", 5, 5, 9, stages(["bots", "running", 9])), background: false };
	assert.equal(homeVoice(seen(HERE, { ...SETUP_READY, closed: "busy", job: update }), null), null);
	assert.match(page("Home.tsx"), /<VoiceBlock check=\{check\} \/>/);
	assert.match(page("Settings.tsx"), /<VoiceCard /);
	// The guide is offered only where its file is.
	assert.match(page("VoiceCard.tsx"), /\{guide && \(/);
});

test("why it did not come: the words of step 25 are in the step, and each has words for the player", () => {
	const steps = project("setup/25_voice.ps1") + project("setup/36_download_lib.ps1");
	for (const [said, reason] of REASONS) {
		assert.ok(steps.includes(said), said);
		assert.ok(isWordKey(reason), reason);
	}
	assert.equal(voiceReason("SETUP 25 FAILED: no source gave piper.zip: curl exit 28"), "client.reason.net");
	assert.deepEqual([voiceReason("SETUP 25 FAILED: something else"), voiceReason(null)], [null, null]);
	const { setup, verdict } = VOICE_DEMOS.voiceFailed!;
	const state = { setup, verdict, llm: null, client: null } as unknown as Parameters<typeof endOf>[1];
	const end = endOf(setup.last!, state);
	assert.deepEqual([end.title, end.stage, end.retry], ["setup.unfinished.voice", "voice", true]);
	assert.deepEqual(end.lines.map(({ word }) => word), ["client.reason.net", "setup.failed.voiceWithout", "setup.failed.voiceGoesOn"]);
	assert.equal(repeatOf(setup.last!, setup), "voice");
	assert.deepEqual(words(seen({ ...NONE, engines: "partial" }, setup)), ["voice.getFailed"]);
});

test("what goes to the core with the server, and after the other two", () => {
	const all: Setup = { ...SETUP_READY, install: { ...IN_PLACE, stages: ["bots"], llm: STRONG, client: GAME_OFFER, voice: VOICE_OFFER } };
	const takes = { llm: true, client: false, voice: true };
	assert.deepEqual(orderOf("install", all, null, false, takes), { kind: "install", sleep: false, ...takes, population: null });
	// It is here already.
	assert.deepEqual(orderOf("install", { ...all, install: { ...all.install, voice: null } }, null, false, takes), { kind: "install", sleep: false, llm: true, client: false, voice: false, population: null });
	assert.deepEqual(orderOf("voice", all, null, false, takes), { kind: "installVoice" });
});

test("the key, the words of the program and the guide are those of the project", () => {
	const helper = project("src/voice/VoiceHelper.java");
	assert.match(helper, /MouseMiddle/);
	assert.match(helper, /NumpadAdd/);
	assert.match(translate("ru", "voice.works"), /удерживая колёсико мыши.*закройте чёрное окно голоса/);
	assert.match(translate("en", "voice.works"), /mouse wheel/i);
	assert.match(translate("ru", "voice.how"), /«\+» на цифровой клавиатуре/);
	assert.match(translate("ru", "voice.gives"), /голосом.*Спутники работают и без него/);
	assert.deepEqual(Object.keys(voiceRu).sort(), Object.keys(voiceEn).sort());
	for (const [key, said] of [...Object.entries(voiceRu), ...Object.entries(voiceEn)]) {
		assert.doesNotMatch(said, /процесс|шаг 25|whisper-server|piper|curl|движ[ок]|помощник|\bprocess\b|step 25/i, key);
	}
});

test("the demo has every state of the voice, and its button works", async (t) => {
	const states = new Set(Object.values(VOICE_DEMOS).map((demo) => voiceShown(seen(voiceOf(demo), demo.setup), null)?.lines[0]?.word));
	for (const word of ["voice.none", "voice.partial", "voice.comes", "voice.waits", "voice.getFailed", "voice.off", "voice.locked.asleep", "voice.asking", "voice.refused", "voice.failed.timedOut", "voice.works"] as const) {
		assert.ok(states.has(word), word);
	}
	const real = Date.now;
	let late = 0;
	Date.now = () => real() + late;
	t.after(() => (Date.now = real));
	const began = await demoVoice("start_voice", undefined, "voiceOff", seen(HERE) as unknown as ProjectState);
	assert.equal((await began!.next("project_state")).voice?.helper.kind, "asking");
	late = 60_000;
	assert.equal((await began!.next("project_state")).voice?.helper.kind, "works");
	assert.equal(await demoVoice("wake_world", undefined, "voiceOff", seen(HERE) as unknown as ProjectState), null);
});
