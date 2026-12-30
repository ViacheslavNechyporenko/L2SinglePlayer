import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { Job, JobEnd, LlmOffer, LlmSwitch, Setup, StageId, Verdict } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { cardWord, mayUse, meanwhile, onTheWay, placeOf, saveChoice, storedChoice, takesLlm, useWord, worksFrom } = await import("../src/llm.ts");
const { asideNow, elsewhere: comesFrom, leftAt } = await import("../src/aside.ts");
const { translate } = await import("../src/i18n/index.ts");
const { llmRu } = await import("../src/i18n/llmRu.ts");

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	value: {
		getItem: (key: string) => kept.get(key) ?? null,
		setItem: (key: string, value: string) => kept.set(key, value),
		removeItem: (key: string) => kept.delete(key),
	},
});

const GB = 2 ** 30;
const STRONG: LlmOffer = { card: "GeForce", memory: 7.98 * GB, build: "cuda", weak: null, bytes: 3_168_488_623, needed: 5_200_000_000, seconds: 467 };
const HERE: LlmSwitch = { installed: true, on: true, locked: null };
const FAILED: JobEnd = {
	kind: "install",
	result: { kind: "failed", stage: "llm", failure: { kind: "failed", details: null } },
	also: [],
	stages: [],
	seconds: 9,
};

const BROKEN: JobEnd = { ...FAILED, result: { kind: "broken", stage: "llm" } };

function job(changes: Partial<Job>, ...ids: StageId[]): Job {
	const stages = ids.map((id) => ({ id, state: "waiting", seconds: null }) as const);
	return { kind: "install", background: false, percent: 55, asidePercent: null, seconds: 1, now: { phase: "checks", bytes: null, total: null, slow: false }, canStop: false, stopping: false, stages, ...changes };
}

function setup(llm: LlmOffer | null, changes: Partial<Pick<Setup, "job" | "last" | "closed">> = {}): Pick<Setup, "job" | "last" | "install" | "closed"> {
	return { job: null, last: null, closed: null, install: { stages: [], seconds: 0, geodata: null, closed: null, needed: 0, llm, client: null, voice: null }, ...changes };
}

test("the tick: by the video card until the player has chosen, and then by the player", () => {
	assert.equal(takesLlm(STRONG, null), true);
	for (const weak of ["noCard", "memory", "unknown"] as const) {
		assert.equal(takesLlm({ ...STRONG, weak }, null), false, weak);
		assert.equal(takesLlm({ ...STRONG, weak }, true), true, weak);
	}
	assert.equal(takesLlm(STRONG, false), false);
	// Nothing is offered: nothing is ordered, whatever was chosen once.
	assert.equal(takesLlm(null, true), false);
});

test("the choice outlives the launcher", () => {
	assert.equal(storedChoice(), null);
	saveChoice(false);
	assert.equal(storedChoice(), false);
	saveChoice(true);
	assert.equal(storedChoice(), true);
	kept.set("l2sp.withLlm", "spoiled");
	assert.equal(storedChoice(), null);
	// The page keeps it at every press.
	const page = readFileSync(new URL("../src/ui/Setup.tsx", import.meta.url), "utf8");
	assert.match(page, /saveChoice\(takes\);\s*setChoice\(takes\);/);
	assert.match(page, /useState\(storedChoice\)/);
});

test("the words about the video card", () => {
	const said = (offer: LlmOffer) => {
		const { word, args } = cardWord(offer);
		return translate("ru", word, args);
	};
	assert.match(said(STRONG), /^Видеокарта GeForce, 8 ГБ памяти — подходит/);
	// Its number must not look like enough.
	assert.match(said({ ...STRONG, weak: "memory", memory: 3.4 * GB }), /памяти 3,4 ГБ, а нужно 4 ГБ/);
	// Nothing of its own is a number too.
	assert.match(said({ ...STRONG, weak: "memory", memory: 0 }), /памяти 0 ГБ/);
	assert.equal(cardWord({ ...STRONG, card: null, memory: null, weak: "noCard" }).word, "llm.card.noCard");
	assert.equal(cardWord({ ...STRONG, card: null, memory: null, weak: "unknown" }).word, "llm.card.unknown");
	assert.equal(translate("ru", "llm.weak"), "Без подходящей видеокарты нейросеть работает на процессоре: боты отвечают медленно, игра может тормозить.");
});

test("the quiet line: only beside the game, and of the model alone", () => {
	assert.deepEqual(asideNow({ job: job({ background: true, asidePercent: 0 }, "llm") }), { stage: "llm", percent: 0 });
	assert.equal(asideNow({ job: job({}, "bots", "llm") }), null);
	assert.deepEqual([asideNow({ job: null }), asideNow(null), asideNow(undefined)], [null, null, null]);
	assert.equal(translate("ru", "llm.loads", { percent: 7 }), "Нейросеть скачивается: 7%");
});

test("what can be done while the model comes: by the state of the server and of the game itself", () => {
	const can = (verdict: Pick<Verdict, "ready" | "clientReady" | "action">, install: Partial<Setup["install"]> = {}) => {
		const given = setup(STRONG);
		return meanwhile({ verdict: verdict as Verdict, setup: { ...given, install: { ...given.install, ...install } } as Setup });
	};
	const ready = { ready: true, clientReady: true } as const;
	assert.equal(can({ ...ready, action: "wake" }), "llm.can.play");
	assert.equal(can({ ...ready, action: "play" }), "llm.can.play");
	assert.equal(can({ ...ready, clientReady: false, action: "wake" }), "llm.can.wake");
	// It wakes now, its database does not work, it works already without the game: nothing to promise.
	for (const clientReady of [true, false]) {
		assert.equal(can({ ready: true, clientReady, action: null }), null);
		// No server: not a word of the game, whether the game itself is here or not.
		assert.equal(can({ ready: false, clientReady, action: null }, { stages: ["bots"] }), "llm.can.later");
		assert.equal(can({ ready: false, clientReady, action: "install" }, { stages: ["bots"] }), "llm.can.later");
		// Nor of what the launcher cannot do.
		assert.equal(can({ ready: false, clientReady, action: null }, { stages: ["bots"], closed: "path" }), null);
		assert.equal(can({ ready: false, clientReady, action: null }), null);
	}
	assert.equal(meanwhile({ verdict: { ready: false } as Verdict, setup: null }), null);
	assert.equal(translate("ru", "llm.can.play"), "Играть можно уже сейчас.");
	assert.equal(translate("ru", "llm.can.wake"), "Мир можно оживить уже сейчас.");
	for (const language of ["ru", "en"] as const) {
		assert.doesNotMatch(translate(language, "llm.can.later"), /игра|play|мир|world/i);
	}
	// The pages ask for the word and have none of their own.
	for (const page of ["Course", "LlmCard"]) {
		const text = readFileSync(new URL(`../src/ui/${page}.tsx`, import.meta.url), "utf8");
		assert.match(text, /meanwhile\(/, page);
		assert.doesNotMatch(text, /llm\.can\./, page);
	}
});

test("when the model begins to work: a restart of the world does not touch it", () => {
	for (const language of ["ru", "en"] as const) {
		for (const key of ["llm.use.when", "llm.loads.next", "setup.done.llmNext"] as const) {
			const text = translate(language, key);
			assert.ok(text.includes(translate(language, "home.wake")) && text.includes(translate(language, "sleep.restart")), `${language} ${key}`);
		}
		// A world that sleeps has nothing to restart.
		assert.ok(!translate(language, "llm.wakes").includes(translate(language, "sleep.restart")), language);
	}
	assert.deepEqual((["running", "restarting", "ready", "stopping", "blocked"] as const).map((world) => worksFrom({ verdict: { world } })), ["llm.loads.next", "llm.loads.next", "llm.wakes", "llm.wakes", "llm.wakes"]);
	for (const page of ["Course", "LlmCard"]) {
		assert.match(readFileSync(new URL(`../src/ui/${page}.tsx`, import.meta.url), "utf8"), /worksFrom\(/, page);
	}
});

test("step 08 of somebody else: the model is on its way, and nothing is offered", () => {
	const elsewhere = setup(STRONG, { closed: "llmElsewhere" });
	assert.deepEqual([comesFrom(elsewhere), comesFrom(setup(STRONG, { closed: "busy" })), comesFrom(null)], ["llm", null, null]);
	assert.equal(placeOf(elsewhere, { ...HERE, installed: false }).kind, "elsewhere");
	// Its files are here already: the switch, closed; also after a failure of our own.
	assert.equal(placeOf(elsewhere, HERE).kind, "installed");
	assert.equal(placeOf({ ...elsewhere, last: FAILED }, HERE).kind, "installed");
	assert.equal(mayUse({ ...HERE, locked: "llmElsewhere" }, null), false);
	// The advice to install it.
	assert.equal(onTheWay(elsewhere), true);
	assert.equal(onTheWay(setup(STRONG, { closed: "busy", job: job({ background: true, asidePercent: 0 }, "llm") })), true);
	assert.deepEqual([onTheWay(setup(STRONG)), onTheWay(setup(STRONG, { closed: "world" })), onTheWay(null)], [false, false, false]);
});

test("the card on Intelligence", () => {
	const kind = (given: Parameters<typeof placeOf>[0], llm = HERE) => placeOf(given, llm).kind;
	assert.equal(kind(setup(null)), "installed");
	assert.equal(kind(setup(null), { ...HERE, installed: false }), "absent");
	assert.equal(kind(null), "installed");
	assert.deepEqual(placeOf(setup(STRONG), { ...HERE, installed: false }), { kind: "offer", offer: STRONG, left: null, installed: false });
	// Its files are here and the test of them has failed: "Repeat" is offered, and the switch stays with it.
	assert.deepEqual(placeOf(setup(STRONG, { last: FAILED }), HERE), { kind: "offer", offer: STRONG, left: "failed", installed: true });
	assert.deepEqual(placeOf(setup(STRONG, { last: BROKEN }), { ...HERE, installed: false }), { kind: "offer", offer: STRONG, left: "broken", installed: false });
	const card = readFileSync(new URL("../src/ui/LlmCard.tsx", import.meta.url), "utf8");
	assert.match(card, /left === "broken" \? "setup\.continue" : left \? "setup\.repeat" : "llm\.install"/);
	assert.match(card, /left === "broken" \? "llm\.interrupted"/);
	assert.match(card, /\(place\.kind === "installed" \|\| \(place\.kind === "offer" && place\.installed\)\) && <Use /);
	// It waits for the server, then it comes.
	assert.deepEqual(placeOf(setup(STRONG, { job: job({}, "bots", "llm") }), HERE), { kind: "loads", percent: null });
	assert.deepEqual(placeOf(setup(STRONG, { job: job({ background: true, asidePercent: 12 }, "llm") }), HERE), { kind: "loads", percent: 12 });
	// An installation without it: the offer stays.
	assert.equal(kind(setup(STRONG, { job: job({}, "bots") })), "offer");
});

test("a failure of the model is told from one of the server", () => {
	assert.equal(leftAt(FAILED, "llm"), "failed");
	assert.equal(leftAt(BROKEN, "llm"), "broken");
	// The game is told of first; the model fell too.
	assert.equal(leftAt({ result: { kind: "broken", stage: "client" }, also: [{ stage: "voice", failure: { kind: "busy", details: null } }, { stage: "llm", failure: { kind: "busy", details: null } }] }, "llm"), "failed");
	assert.equal(leftAt({ also: [], result: { kind: "failed", stage: "bots", failure: { kind: "failed", details: null } } }, "llm"), null);
	assert.equal(leftAt({ also: [], result: { kind: "broken", stage: "bots" } }, "llm"), null);
	assert.equal(leftAt({ also: [], result: { kind: "done", changed: true } }, "llm"), null);
});

test("the switch: closed while something goes on, and its words of now", () => {
	assert.equal(mayUse(HERE, null), true);
	assert.equal(mayUse(HERE, "useLlm"), false);
	assert.equal(mayUse({ ...HERE, locked: "noStep" }, null), false);
	assert.equal(mayUse({ ...HERE, locked: "updating" }, null), false);
	const off = { ...HERE, on: false };
	assert.equal(useWord(HERE, { activity: "running" }), "llm.use.on");
	for (const activity of ["running", "starting", "silent"] as const) {
		assert.equal(useWord(off, { activity }), "llm.use.offLater", activity);
	}
	for (const activity of ["stopped", "occupied", "unknown"] as const) {
		assert.equal(useWord(off, { activity }), "llm.use.off", activity);
	}
	assert.deepEqual(Object.keys(llmRu).filter((key) => key.startsWith("llm.locked.")).sort(), ["llm.locked.noStep", "llm.locked.updating"]);
});
