// The bots that settle the world: the paces and their time, the numbers of the player, what is offered and said, which order goes to the core
// (src\population.ts).
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { Choice, PopulationView, Waves } from "../src/population.ts";
import type { Busy, JobEnd, ProjectState, Setup } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const population = await import("../src/population.ts");
const { argsOf, BOTS, botsOf, choiceOf, counts, fieldsOf, FIRST_CHOICE, homePopulation, howOf, installChoice, isShort, LIMITS, mayAdd, mayOrder, mayStop, minutesOf, notPlaced, numberOf, offers, offersPopulation, paced, populationReason, REASONS, savePopulationChoice, spanOf, storedPopulationChoice, wavesFor, wavesOf, withInstall } = population;
const { beside, FRESH, INSTALLED, IN_PLACE, SETUP_READY, stages } = await import("../src/demoSetup.ts");
const { demoPopulation, POPULATION_DEMOS, populationOf } = await import("../src/demoPopulation.ts");
const { saysItself } = await import("../src/button.ts");
const { pauseAfter, JOB_POLL_MS, LOADING_POLL_MS, POLL_MS } = await import("../src/schedule.ts");
const { endOf, orderOf, repeatOf } = await import("../src/setup.ts");
const { isWordKey, translate } = await import("../src/i18n/index.ts");
const { populationRu } = await import("../src/i18n/populationRu.ts");
const { populationEn } = await import("../src/i18n/populationEn.ts");

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	value: {
		getItem: (key: string) => kept.get(key) ?? null,
		setItem: (key: string, value: string) => kept.set(key, value),
		removeItem: (key: string) => kept.delete(key),
	},
});

const project = (path: string) => new URL(`../../../${path}`, import.meta.url);
const page = (path: string) => readFileSync(new URL(`../src/ui/${path}`, import.meta.url), "utf8");
const LANGS = ["ru", "en"] as const;
/** The name of a page as it stands inside a sentence: in Russian its end changes. */
const inside = (lang: "ru" | "en", key: Parameters<typeof translate>[1]) => (lang === "ru" && key.startsWith("nav.") ? translate(lang, key).slice(0, -2) : translate(lang, key));

const EMPTY: PopulationView = { state: { kind: "empty" }, adds: true, there: 0, above: 0, refused: null, most: null, work: null, failure: null, locked: null };
const ORDER: Waves = { bots: 60, first: 15, wave: 4, pause: 7 };
const OWN: Choice = { bots: 60, pace: "own", own: { first: "0", wave: "20", pause: "1" } };
const TO_INSTALL: Setup = { ...SETUP_READY, install: FRESH };

const seen = (view: Partial<PopulationView>, world = "running", setup: Setup | null = SETUP_READY, ready = true) => ({ population: { ...EMPTY, ...view }, setup, verdict: { ready, world } }) as Pick<ProjectState, "population" | "setup" | "verdict">;
const settled = (bots: number) => ({ state: { kind: "settled", bots }, there: bots, above: bots }) as const;
/** 17 of the 60 bots of an order from here have come. */
const COMES = { state: { kind: "goes", created: 17, all: 60, end: 1, ours: true }, there: 17, above: 60 } as const;
const words = (...args: Parameters<typeof homePopulation>) => homePopulation(...args)?.lines.map(({ word }) => word);
const acts = (...args: Parameters<typeof homePopulation>) => homePopulation(...args)?.buttons.map(({ act }) => act);
const time = (minutes: number, lang: "ru" | "en" = "ru") => spanOf(minutes, lang).map(({ word, args }) => translate(lang, word, args)).join(" ");

test("the number of waves is that of the server: tools\\population_test\\waves_table.txt", () => {
	const table = project("tools/population_test/waves_table.txt");
	assert.ok(existsSync(table), "tools\\population_test\\waves_table.txt is not there: the formula of the launcher is held against nothing (it comes with the module of the bots)");
	const rows = readFileSync(table, "utf8").split(/\r?\n/).filter((line) => /^\d/.test(line));
	assert.equal(rows.length, 500 * 20);
	const met = new Set<string>();
	for (const row of rows) {
		const [rest, wave, waves] = row.trim().split(/\s+/).map(Number);
		assert.equal(wavesFor(rest!, wave!), waves, row);
		met.add(`${rest} ${wave}`);
	}
	assert.equal(met.size, 500 * 20);
	assert.ok(met.has("1 1") && met.has("500 20"));
});

test("the paces of the contract and about how long each takes", () => {
	const contract: [number, "fast" | "usual" | "smooth", [number, number, number], number][] = [
		[30, "fast", [30, 5, 2], 0],
		[30, "usual", [15, 3, 15], 105],
		[30, "smooth", [5, 2, 15], 240],
		[60, "fast", [30, 8, 4], 24],
		[60, "usual", [15, 4, 7], 119],
		[60, "smooth", [5, 3, 9], 243],
		[100, "fast", [30, 12, 3], 30],
		[100, "usual", [15, 6, 5], 120],
		[100, "smooth", [5, 3, 5], 235],
		[150, "fast", [30, 20, 3], 33],
		[150, "usual", [15, 8, 4], 116],
		[150, "smooth", [5, 4, 4], 228],
		[200, "fast", [30, 20, 2], 32],
		[200, "usual", [15, 8, 3], 123],
		[200, "smooth", [5, 4, 3], 231],
		[300, "fast", [30, 20, 2], 50],
		[300, "usual", [15, 12, 3], 129],
		[300, "smooth", [5, 4, 2], 234],
		[500, "fast", [50, 20, 2], 84],
		[500, "usual", [15, 20, 3], 138],
		[500, "smooth", [5, 10, 3], 267],
	];
	assert.deepEqual([...BOTS], [30, 60, 100, 150, 200, 300, 500]);
	assert.deepEqual([...new Set(contract.map(([bots]) => bots))], [...BOTS]);
	for (const [bots, pace, [first, wave, pause], minutes] of contract) {
		const order = paced(bots, pace);
		assert.deepEqual(order, { bots, first, wave, pause }, `${bots} ${pace}`);
		// And two seconds for each bot of the first wave.
		assert.equal(Math.round((minutesOf(order) - (Math.min(first, bots - 1) * 2) / 60) * 1000) / 1000, minutes, `${bots} ${pace}`);
	}
	assert.equal(time(minutesOf(paced(60, "usual"))), "2 часа");
	assert.equal(time(minutesOf(paced(30, "fast"))), "1 минуту");
	assert.equal(time(minutesOf(paced(30, "usual")), "en"), "1 hour 45 minutes");
	assert.equal(time(minutesOf({ bots: 1, first: 0, wave: 1, pause: 60 })), "1 минуту");
});

test("the time is rough, as the waves are, and its words agree with the number", () => {
	assert.deepEqual([0, 2.4, 9.9, 24, 33, 57.4, 57.5, 62, 119, 300, 1260].map((minutes) => time(minutes)), ["1 минуту", "2 минуты", "10 минут", "25 минут", "35 минут", "55 минут", "1 час", "1 час", "2 часа", "5 часов", "21 час"]);
	assert.deepEqual([1, 5, 60, 240].map((minutes) => time(minutes, "en")), ["1 minute", "5 minutes", "1 hour", "4 hours"]);
	assert.equal(translate("ru", "population.sum", { bots: 60, time: time(119) }), "60 ботов примерно за 2 часа");
});

test("the tick: on from the start, and a player who said no is remembered", () => {
	assert.equal(storedPopulationChoice(), true);
	savePopulationChoice(false);
	assert.deepEqual([storedPopulationChoice(), kept.size], [false, 1]);
	savePopulationChoice(true);
	assert.deepEqual([storedPopulationChoice(), kept.size], [true, 0]);
});

test("only the numbers the memory of the server carries are offered", () => {
	const at = (most: number | null, bots: number | null = null) => counts({ ...FIRST_CHOICE, bots }, most);
	assert.deepEqual([at(0), at(29), at(30), at(150), at(210), at(330), at(510)], [[], [], [30], [30, 60, 100, 150], [30, 60, 100, 150, 200], [30, 60, 100, 150, 200, 300], [...BOTS]]);
	assert.deepEqual([0, 30, 150, 499].map(isShort), [true, true, true, true]);
	assert.deepEqual([500, 510].map(isShort), [false, false]);
	// Nobody knows the memory: as much as a new server carries, and nothing is said of the rest.
	assert.deepEqual([at(null), isShort(null), botsOf({ ...FIRST_CHOICE, bots: 500 }, null)], [[30, 60, 100, 150], false, 500]);
	// A number that was ordered past them stands among them while the memory carries it.
	assert.deepEqual([at(210, 45), at(null, 300), at(210, 120)], [[30, 45, 60, 100, 150, 200], [30, 60, 100, 150, 300], [30, 60, 100, 120, 150, 200]]);
	assert.deepEqual([at(30, 45), at(150, 300), at(150, 100)], [[30], [30, 60, 100, 150], [30, 60, 100, 150]]);
	// The one that is chosen is always on the page.
	for (const most of [null, 30, 90, 150, 210, 330, 510]) {
		for (const bots of [null, 1, 30, 45, 200, 300, 500]) {
			const now = botsOf({ ...FIRST_CHOICE, bots }, most);
			assert.ok(now === null || at(most, bots).includes(now), `${most} ${bots}`);
		}
	}
	const { most } = POPULATION_DEMOS.botsMany!.population!;
	assert.deepEqual(at(most!), [...BOTS]);
});

test("the numbers the memory does not carry are on the page, closed, and say how much of it they need", () => {
	// The sizes and the estimate of the core (server_memory.rs).
	const sizes = [4, 6, 8, 12, 16].map((gb) => ({ gb, bots: gb * 60 - 90 }));
	const at = (most: number | null, above = 0, bots: number | null = null) => offers({ ...FIRST_CHOICE, bots }, most, above, sizes);
	const closed = (most: number | null, above = 0, bots: number | null = null) => at(most, above, bots).flatMap(({ bots, gb }) => (gb === null ? [] : [[bots, gb]]));
	assert.deepEqual([closed(150), closed(270), closed(390), closed(510)], [[[200, 6], [300, 8], [500, 12]], [[300, 8], [500, 12]], [[500, 12]], []]);
	assert.deepEqual(closed(0), BOTS.map((bots) => [bots, bots <= 150 ? 4 : bots === 200 ? 6 : bots === 300 ? 8 : 12]));
	// The world has as many as the memory carries: there is nothing to choose, and it is seen what for the memory is to be added.
	assert.deepEqual([at(150, 150), closed(150, 200)], [[{ bots: 200, gb: 6 }, { bots: 300, gb: 8 }, { bots: 500, gb: 12 }], [[300, 8], [500, 12]]]);
	// Nobody knows the memory: nothing is said to need more of it.
	assert.deepEqual(closed(null), []);
	// A size that carries it is not known: a number with no advice is not shown.
	assert.deepEqual([offers(FIRST_CHOICE, 150, 0, []).length, offers(FIRST_CHOICE, 150, 0, sizes.slice(0, 2)).at(-1)], [4, { bots: 200, gb: 6 }]);
	// What can be chosen is what it was, and the numbers grow.
	for (const most of [null, 0, 30, 150, 210, 270, 510]) {
		for (const above of [0, 17, 60, 150, 300]) {
			for (const bots of [null, 45, 120, 500]) {
				const shown = at(most, above, bots);
				const numbers = shown.map(({ bots }) => bots);
				assert.deepEqual(shown.filter(({ gb }) => gb === null).map(({ bots }) => bots), counts({ ...FIRST_CHOICE, bots }, most, above));
				assert.deepEqual(numbers, [...new Set(numbers)].sort((a, b) => a - b), `${most} ${above} ${bots}`);
			}
		}
	}
	assert.deepEqual([translate("ru", "population.needs", { gb: 8 }), translate("en", "population.needs", { gb: 8 })], ["от 8 ГБ", "from 8 GB"]);
	const source = page("PopulationChoice.tsx");
	assert.match(source, /const locked = closed \|\| gb !== null;/);
	assert.match(source, /aria-disabled=\{locked\} onChange=\{\(\) => locked \|\| onChoice/);
	// The way there: from Home and from Setup to the first card of "Launcher". Before the installation there is nothing to set yet.
	assert.match(source, /\{installed && \(\s*<button type="button" className="quiet-link" onClick=\{onMemory\}>/);
	assert.match(page("Setup.tsx"), /<PopulationTick view=\{state\.population\} memory=\{state\.serverMemory\} onMemory=\{onMemory\}/);
	assert.match(readFileSync(project("launcher/app/src/App.tsx"), "utf8"), /setMemoryAsked\(\(times\) => times \+ 1\);\s*setScreen\("settings"\);/);
	assert.match(page("Settings.tsx"), /if \(memoryAsked > 0\) \{\s*setPicked\(LAUNCHER\);/);
});

test("60 bots and the usual pace from the start; a number the memory does not carry gives way to a smaller one", () => {
	assert.deepEqual(wavesOf(FIRST_CHOICE, null), ORDER);
	assert.deepEqual([null, 390, 60, 59, 30, 29, 0].map((most) => botsOf(FIRST_CHOICE, most)), [60, 60, 60, 30, 30, null, null]);
	assert.deepEqual([botsOf({ ...FIRST_CHOICE, bots: 150 }, 120), botsOf({ ...FIRST_CHOICE, bots: 500 }, 390)], [100, 300]);
	assert.equal(wavesOf(FIRST_CHOICE, 0), null);
	for (const lang of LANGS) {
		// Where no button leads to the card it is named as it is called.
		for (const word of ["population.memory.new", "population.memoryNone"] as const) {
			assert.ok(translate(lang, word).includes(translate(lang, "memory.title")) && translate(lang, word).includes(inside(lang, "nav.settings")), `${lang} ${word}`);
		}
	}
});

test("own numbers begin with the usual ones; zero is a number, and a wrong one is not changed for another", () => {
	const own: Choice = { ...FIRST_CHOICE, pace: "own" };
	assert.deepEqual(fieldsOf(own, 60), { first: "15", wave: "4", pause: "7" });
	assert.deepEqual(wavesOf(own, null), ORDER);
	// Until he touches them they follow the number of bots, and after that they are his.
	assert.deepEqual(fieldsOf({ ...own, bots: 30 }, 30), { first: "15", wave: "3", pause: "15" });
	assert.deepEqual(fieldsOf({ ...OWN, bots: 30 }, 30), OWN.own);
	assert.deepEqual(wavesOf(OWN, null), { bots: 60, first: 0, wave: 20, pause: 1 });
	assert.deepEqual(LIMITS, { first: { min: 0, max: 50 }, wave: { min: 1, max: 20 }, pause: { min: 1, max: 60 } });
	assert.deepEqual(["0", "50", " 7 ", "007", "51", "-1", "1.5", "1,5", "", " ", "ten", "1e1"].map((typed) => numberOf("first", typed)), [0, 50, 7, 7, null, null, null, null, null, null, null, null]);
	assert.deepEqual([numberOf("wave", "0"), numberOf("wave", "20"), numberOf("wave", "21"), numberOf("pause", "0"), numberOf("pause", "60"), numberOf("pause", "61")], [null, 20, null, null, 60, null]);
	assert.equal(wavesOf({ ...OWN, own: { ...OWN.own!, pause: "" } }, null), null);
	// The bounds are those of step 39 and of the server.
	const step = readFileSync(project("setup/39_population.ps1"), "utf8");
	assert.match(step, /First = @\(0, 50\); Wave = @\(1, 20\); Pause = @\(1, 60\)/);
	const server = readFileSync(project("src/aibots/AiPopulation.java"), "utf8");
	assert.match(server, /MAX_FIRST = 50;[\s\S]*MAX_WAVE = 20;[\s\S]*MAX_PAUSE = 60;/);
});

test("Change opens the window with what is ordered", () => {
	assert.deepEqual(choiceOf(ORDER), { bots: 60, pace: "usual", own: null });
	assert.equal(choiceOf(paced(150, "smooth")).pace, "smooth");
	const own: Waves = { bots: 45, first: 0, wave: 10, pause: 20 };
	const choice = choiceOf(own);
	assert.equal(choice.pace, "own");
	// Whatever was ordered comes back the same, also by a number that is not on the page.
	for (const order of [ORDER, own, paced(30, "fast"), { ...ORDER, first: 0 }]) {
		assert.deepEqual(wavesOf(choiceOf(order), null), order);
	}
	assert.deepEqual([counts(choice, null), counts(FIRST_CHOICE, null)], [[30, 45, 60, 100, 150], [30, 60, 100, 150]]);
});

test("Setup: an installation that broke off gives its numbers back, and Continue orders the same", () => {
	const order: Waves = { bots: 100, first: 0, wave: 10, pause: 20 };
	const last: JobEnd = { kind: "install", result: { kind: "broken", stage: "schema" }, also: [], population: order, stages: [], seconds: 9 };
	const broken = (population: Waves | null): Setup => ({ ...TO_INSTALL, last: { ...last, population } });
	const view: PopulationView = { ...EMPTY, locked: "notInstalled" };
	assert.deepEqual(installChoice(null, broken(order)), { bots: 100, pace: "own", own: { first: "0", wave: "10", pause: "20" } });
	assert.deepEqual(withInstall(broken(order), view, true, installChoice(null, broken(order))).waves, order);
	// Numbers of a ready pace come back as that pace.
	for (const pace of ["fast", "usual", "smooth"] as const) {
		const ready = installChoice(null, broken(paced(150, pace)));
		assert.deepEqual([ready.bots, ready.pace, ready.own], [150, pace, null]);
	}
	// What he changes on the page goes before it, and without an order it is as from the start.
	assert.equal(installChoice(OWN, broken(order)), OWN);
	assert.deepEqual([installChoice(null, broken(null)), installChoice(null, TO_INSTALL), installChoice(null, null)], [FIRST_CHOICE, FIRST_CHOICE, FIRST_CHOICE]);
	assert.match(page("Setup.tsx"), /const bots = installChoice\(chosen, setup\);/);
	// The demo, on the page: the button is Continue, and the tick is offered.
	const { setup, population } = POPULATION_DEMOS.botsBroken!;
	assert.deepEqual([setup.last?.population, repeatOf(setup.last!, setup), offersPopulation(setup, { ...EMPTY, ...population })], [order, "install", true]);
});

test("Setup: the tick is there while the world has no bots, and Install takes the order", () => {
	const view: PopulationView = { ...EMPTY, locked: "notInstalled" };
	assert.equal(offersPopulation(TO_INSTALL, view), true);
	const no: [Setup, PopulationView | null][] = [
		[TO_INSTALL, null],
		[TO_INSTALL, { ...view, locked: "noStep" }],
		[TO_INSTALL, { ...view, state: { kind: "settled", bots: 1 } }],
		[TO_INSTALL, { ...view, state: { kind: "unknown" } }],
		[TO_INSTALL, { ...view, state: { kind: "waiting", order: ORDER } }],
		[{ ...SETUP_READY, install: IN_PLACE }, view],
		[{ ...TO_INSTALL, install: { ...FRESH, closed: "path" } }, view],
	];
	for (const [index, [setup, one]] of no.entries()) {
		assert.equal(offersPopulation(setup, one), false, String(index));
		assert.deepEqual(withInstall(setup, one, true, FIRST_CHOICE), { waves: null, wrong: false }, String(index));
	}
	assert.deepEqual(withInstall(TO_INSTALL, view, true, FIRST_CHOICE), { waves: ORDER, wrong: false });
	assert.deepEqual(withInstall(TO_INSTALL, view, false, FIRST_CHOICE), { waves: null, wrong: false });
	const wrong: Choice = { ...OWN, own: { ...OWN.own!, wave: "0" } };
	assert.deepEqual(withInstall(TO_INSTALL, view, true, wrong), { waves: null, wrong: true });
	// With the tick off nobody minds the numbers under it; and a server that carries nobody is installed without them.
	assert.deepEqual(withInstall(TO_INSTALL, view, false, wrong), { waves: null, wrong: false });
	assert.deepEqual(withInstall(TO_INSTALL, { ...view, most: 0 }, true, FIRST_CHOICE), { waves: null, wrong: false });
	const takes = { llm: false, client: false, voice: false };
	assert.deepEqual(orderOf("install", TO_INSTALL, null, false, takes, ORDER), { kind: "install", sleep: false, ...takes, population: ORDER });
	assert.deepEqual(argsOf(orderOf("install", TO_INSTALL, null, false, takes)), { sleep: false, ...takes, population: null });
	const setup = page("Setup.tsx");
	const orders = setup.match(/ orderOf\([^)]*\)|\(orderOf\([^)]*\)/g) ?? [];
	assert.ok(orders.length > 0 && orders.every((one) => one.endsWith("takes, population.waves)")), orders.join("; "));
	assert.match(setup, /mayInstall\(setup, check\.busy\) && !bots\.wrong/);
});

test("the numbers of an order go to the core one by one", () => {
	assert.deepEqual(argsOf({ kind: "orderPopulation", waves: { ...ORDER, first: 0 } }), { bots: 60, first: 0, wave: 4, pause: 7 });
	assert.deepEqual(argsOf({ kind: "cancelPopulation" }), {});
	assert.deepEqual(argsOf({ kind: "giveRights", name: "Kain" }), { name: "Kain" });
	assert.equal(saysItself("orderPopulation") && saysItself("cancelPopulation"), true);
	const source = readFileSync(new URL("../src/project.ts", import.meta.url), "utf8");
	assert.match(source, /orderPopulation: "order_population"/);
	assert.match(source, /cancelPopulation: "cancel_population"/);
});

test("Home: what is said of every state, and what can be done", () => {
	const all: [Partial<PopulationView>, string, string[] | undefined, string[] | undefined][] = [
		[{}, "running", ["population.empty"], ["choose"]],
		[{ state: { kind: "unknown" } }, "ready", ["population.unknown"], []],
		[{ state: { kind: "oldBuild" } }, "running", ["population.oldBuild"], []],
		[{ state: { kind: "ordered", order: ORDER, goes: false } }, "running", ["population.waits.server"], ["change", "cancel"]],
		[{ state: { kind: "ordered", order: ORDER, goes: false } }, "ready", ["population.waits.world"], ["change", "cancel"]],
		[{ state: { kind: "waiting", order: ORDER } }, "running", ["population.waits.player"], ["change", "cancel"]],
		[{ state: { kind: "waiting", order: ORDER } }, "ready", ["population.waits.world"], ["change", "cancel"]],
		[COMES, "running", ["population.goes"], ["more", "stop"]],
		[COMES, "ready", ["population.goes", "population.goes.asleep"], ["more", "stop"]],
		// The server of an older build cannot add to them, and past the last number there is nothing to add.
		[{ ...COMES, adds: false }, "running", ["population.goes"], ["stop"]],
		[{ ...COMES, state: { ...COMES.state, all: 500 }, above: 500 }, "running", ["population.goes"], ["stop"]],
		[settled(60), "running", ["population.there"], ["more"]],
		[settled(60), "ready", ["population.there"], ["more"]],
		[{ ...settled(60), adds: false }, "running", undefined, undefined],
		[settled(500), "running", undefined, undefined],
		// The memory carries no more: the window says so.
		[{ ...settled(150), most: 150 }, "running", ["population.there"], ["more"]],
		// More of them are ordered: over a settled world it can be taken back, over bots that still come a cancel would stop those.
		[{ ...settled(60), state: { kind: "ordered", order: ORDER, goes: false } }, "running", ["population.waits.server.more"], ["change", "cancel"]],
		[{ ...settled(60), state: { kind: "ordered", order: ORDER, goes: false } }, "ready", ["population.waits.world.more"], ["change", "cancel"]],
		[{ ...COMES, state: { kind: "ordered", order: ORDER, goes: true } }, "ready", ["population.waits.world.more"], ["change", "stop"]],
		[{ ...settled(60), state: { kind: "waiting", order: ORDER } }, "running", ["population.waits.soon"], ["change", "cancel"]],
		// Not ours: it is not stopped from here.
		[{ state: { kind: "goes", created: 17, all: 60, end: 1, ours: false } }, "running", ["population.goes", "population.goes.gm"], []],
		[{ state: { kind: "stopping" } }, "running", ["population.stopping"], []],
		[{ state: { kind: "stopping" } }, "ready", ["population.stopping.asleep"], []],
		// Of an order that has lost its meaning nothing is said over a settled world: its line would stand there for ever.
		[{ ...settled(60), refused: "bots" }, "running", ["population.there"], ["more"]],
		[{ ...settled(60), refused: "late" }, "running", ["population.there"], ["more"]],
		[{ ...settled(60), refused: "gm" }, "running", ["population.there"], ["more"]],
		[{ ...settled(60), refused: "numbers" }, "running", ["population.there", "population.refused.numbers"], ["more"]],
		[{ locked: "noStep" }, "running", undefined, undefined],
		[{ locked: "notInstalled" }, "blocked", undefined, undefined],
	];
	for (const [view, world, lines, buttons] of all) {
		const state = seen(view, world);
		assert.deepEqual([words(state, null), acts(state, null)], [lines, buttons], JSON.stringify([view, world]));
	}
	assert.equal(homePopulation({ ...seen({}), population: null }, null), null);
	assert.equal(homePopulation(seen({}, "ready", SETUP_READY, false), null), null);
	const update = { ...beside("install", 5, 5, 9, stages(["bots", "running", 9])), background: false };
	assert.equal(homePopulation(seen({}, "updating", { ...SETUP_READY, job: update }), null), null);
	// Beside a download it is there.
	assert.ok(homePopulation(seen({}, "running", { ...SETUP_READY, job: beside("llm", 5, 5, 9, stages(["llm", "running", 9])) }), null));
	assert.equal(translate("ru", "population.goes", { created: 17, all: 60 }), "Мир заселяется: 17 из 60.");
	assert.deepEqual(homePopulation(seen(settled(60)), null)?.lines[0]?.args, { bots: 60 });
	assert.deepEqual(homePopulation(seen({ state: { kind: "waiting", order: ORDER } }), null)?.order, ORDER);
	assert.match(page("Home.tsx"), /<PopulationBlock check=\{check\} onMemory=\{onMemory\} \/>/);
});

test("Home: while an order is written, why it was not, and why the server did not take it", () => {
	for (const [view, busy] of [[{ work: "order" }, null], [{}, "orderPopulation"]] as [Partial<PopulationView>, Busy | null][]) {
		const shown = homePopulation(seen(view), busy);
		assert.deepEqual([shown?.lines.at(-1)?.word, shown?.mark], ["population.writes.order", "wait"]);
	}
	assert.equal(words(seen({ work: "cancel", state: { kind: "waiting", order: ORDER } }), null)?.at(-1), "population.writes.cancel");
	const failure = { kind: "failed", details: "SETUP 39 FAILED: the world is being changed: step 09 runs now." } as const;
	const failed = homePopulation(seen({ failure }), null);
	assert.deepEqual([failed?.lines.map(({ word }) => word), failed?.details, failed?.mark], [["population.empty", "population.failed", "population.reason.changes"], failure.details, null]);
	// Words nobody has a translation for stand as they are.
	assert.deepEqual(words(seen({ failure: { kind: "failed", details: "odd" } }), null), ["population.empty", "population.failed"]);
	assert.deepEqual(words(seen({}), null, null, { kind: "busy", details: null }), ["population.empty", "population.failed", "population.failed.busy"]);
	assert.equal(homePopulation(seen({}), null, { details: "os error 2" })?.details, "os error 2");
	// A new press takes the old words away.
	assert.deepEqual(words(seen({ failure, work: "order" }), null), ["population.empty", "population.writes.order"]);
	for (const refused of ["format", "numbers", "bots", "late", "gm"] as const) {
		const shown = homePopulation(seen({ refused }), null);
		assert.deepEqual([shown?.lines.at(-1)?.word, shown?.mark], [`population.refused.${refused}`, null]);
	}
	const locked = homePopulation(seen({ locked: "updating" }), null);
	assert.deepEqual([locked?.lines.at(-1)?.word, locked?.mark], ["population.locked.updating", "lock"]);
	assert.equal(homePopulation(seen({}), "wake")?.mark, "closed");
	assert.deepEqual((["empty", "ordered", "waiting", "goes", "stopping", "unknown"] as const).map((kind) => mayOrder({ ...EMPTY, state: { kind, ours: false } as PopulationView["state"] })), [true, true, true, false, false, false]);
	assert.deepEqual([settled(60), COMES, { ...settled(60), adds: false }, settled(500)].map((view) => mayOrder({ ...EMPTY, ...view })), [true, true, false, false]);
	assert.equal(mayOrder(null), false);
	assert.deepEqual([COMES, settled(60), { state: { ...COMES.state, ours: false } }, { state: { kind: "ordered", order: ORDER, goes: true } }, { state: { kind: "ordered", order: ORDER, goes: false } }].map((view) => mayStop({ ...EMPTY, ...(view as Partial<PopulationView>) })), [true, false, false, true, false]);
	assert.equal(mayStop(null), false);
	assert.equal(mayAdd({ ...EMPTY, ...COMES, state: { ...COMES.state, ours: false } }), false);
});

test("more bots: only numbers above what is there, and the pace is that of the new ones", () => {
	const at = (most: number | null, above: number, bots: number | null = null) => counts({ ...FIRST_CHOICE, bots }, most, above);
	// The player stopped at 17 of 60, and the memory carries 150.
	assert.deepEqual([at(150, 17), at(150, 60), at(150, 150), at(null, 60), at(510, 150)], [[30, 60, 100, 150], [100, 150], [], [100, 150], [200, 300, 500]]);
	assert.deepEqual([at(150, 60, 60), at(150, 60, 120), at(150, 60, 300)], [[100, 150], [100, 120, 150], [100, 150]]);
	const chosen = (most: number | null, above: number, bots: number | null = null) => botsOf({ ...FIRST_CHOICE, bots }, most, above);
	assert.deepEqual([chosen(150, 17), chosen(150, 60), chosen(510, 150), chosen(150, 150), chosen(null, 150)], [60, 100, 200, null, null]);
	assert.deepEqual([chosen(150, 60, 150), chosen(150, 60, 30), chosen(150, 60, 300)], [150, 100, 150]);
	for (const most of [null, 90, 150, 510]) {
		for (const above of [1, 17, 60, 99, 150, 499, 500]) {
			for (const bots of [null, 30, 100, 500]) {
				const now = chosen(most, above, bots);
				assert.ok(now === null || (now > above && at(most, above, bots).includes(now)), `${most} ${above} ${bots}`);
			}
		}
	}
	// 40 new ones over 60 come as 60 do, and the time is of those 40.
	const over = { there: 60, above: 60 };
	const order = wavesOf(FIRST_CHOICE, 150, over)!;
	assert.deepEqual(order, { bots: 100, first: 15, wave: 4, pause: 7 });
	assert.equal(minutesOf(order, 60), minutesOf({ ...order, bots: 40 }));
	assert.equal(minutesOf({ bots: 61, first: 50, wave: 4, pause: 7 }, 60), 0);
	assert.deepEqual([howOf({ ...order, bots: 76 }, 60).word, howOf({ ...order, bots: 77 }, 60).word], ["population.how.once", "population.how"]);
	// Bots of the last order still come: a new one is for more than all of them, and brings what is missing now.
	assert.deepEqual(wavesOf({ ...FIRST_CHOICE, bots: 100 }, 150, { there: 17, above: 60 }), { bots: 100, first: 15, wave: 6, pause: 5 });
	assert.deepEqual(fieldsOf({ ...FIRST_CHOICE, pace: "own" }, 100, 60), { first: "15", wave: "4", pause: "7" });
	// "Change" gives the same back.
	for (const pace of ["fast", "usual", "smooth"] as const) {
		const one = wavesOf({ ...FIRST_CHOICE, bots: 150, pace }, 150, over)!;
		assert.deepEqual([choiceOf(one, 60), wavesOf(choiceOf(one, 60), 150, over)], [{ bots: 150, pace, own: null }, one]);
	}
	assert.equal(translate("ru", "population.sum.more", { bots: 100, more: 40, time: time(63) }), "100 ботов, из них новых — 40, примерно за 1 час");
	for (const lang of LANGS) {
		assert.ok(translate(lang, "population.ask.more").includes(inside(lang, "nav.home")), lang);
	}
	const window = page("Population.tsx");
	assert.match(window, /wavesOf\(choice, most, over\)/);
	assert.match(window, /adds \? "population\.ask\.more" : "population\.ask\.again"/);
	assert.match(page("PopulationChoice.tsx"), /offers\(choice, most, above, memory\?\.variants \?\? \[\]\)/);
});

test("every refusal of step 39 and of the server has its words", () => {
	const step = readFileSync(project("setup/39_population.ps1"), "utf8");
	// By the contract, letter by letter.
	assert.deepEqual(REASONS.map(([said]) => said), ["the server is not set up", "the bots are of an older build", "the world is being changed", "the numbers are out of range", "step 39 already runs"]);
	for (const [said, word] of REASONS) {
		assert.ok(step.includes(`'${said}'`), said);
		assert.ok(isWordKey(word), word);
		assert.equal(populationReason({ kind: "failed", details: `SETUP 39 FAILED: ${said}: more.` }), word);
	}
	assert.deepEqual((["notStarted", "timedOut", "busy", "closed", "noStep", "failed"] as const).map((kind) => populationReason({ kind, details: null })), ["population.failed.notStarted", "population.failed.timedOut", "population.failed.busy", "population.failed.closed", null, null]);
	const server = readFileSync(project("src/aibots/AiPopulation.java"), "utf8");
	const said = [...server.matchAll(/static final String WHY_\w+ = "(\w+)"/g)].map(([, why]) => `population.refused.${why}`);
	// "late" is said only by a server that cannot add to the bots that come.
	assert.deepEqual([...said, "population.refused.late"].sort(), Object.keys(populationRu).filter((key) => key.startsWith("population.refused.")).sort());
});

test("the installation without its last stage is still a good one, and it says what to press", () => {
	const failure = { kind: "failed", details: "SETUP 39 FAILED: the bots are of an older build" } as const;
	const last: JobEnd = { kind: "install", result: { kind: "done", changed: true }, also: [{ stage: "population", failure }], population: null, stages: [...INSTALLED, ...stages(["population", "failed", 2])], seconds: 9 };
	const state = { verdict: { remarks: [], blocking: [], clientReady: true, ready: true }, setup: { ...SETUP_READY, last }, llm: null } as unknown as Parameters<typeof endOf>[1];
	const end = endOf(last, state);
	assert.deepEqual([end.title, end.tone, end.retry], ["setup.done.install", "ok", false]);
	assert.deepEqual(end.also, [{ stage: "population", lines: [{ word: "population.notPlaced", tone: "attention" }, { word: "population.reason.oldBuild", tone: "attention" }], details: failure.details }]);
	// Beside a model that did not come too.
	const llm: JobEnd = { ...last, result: { kind: "failed", stage: "llm", failure: { kind: "failed", details: "x" } }, stages: [...last.stages, ...stages(["llm", "failed", 1])] };
	assert.deepEqual(endOf(llm, { ...state, setup: { ...SETUP_READY, last: llm } }).also, [notPlaced(last.also[0]!)]);
	assert.equal(endOf({ ...last, also: [] }, state).also, undefined);
	// Nor is it lost where the database is left for the wizard.
	const noBase = { ...state, verdict: { ...state.verdict, ready: false, blocking: ["database"] } } as typeof state;
	const without = endOf(last, noBase);
	assert.deepEqual([without.title, without.also, endOf({ ...last, also: [] }, noBase).also], ["setup.unfinished.install", end.also, undefined]);
	// The demo is what the core answers: the work is done, the stage has failed, and why is in `also`.
	const { setup } = POPULATION_DEMOS.botsNotPlaced!;
	assert.deepEqual([setup.last?.result, setup.last?.also, setup.last?.stages.at(-1)?.state], [{ kind: "done", changed: true }, last.also, "failed"]);
	assert.deepEqual(endOf(setup.last!, { ...state, setup }).also, end.also);
});

test("the launcher looks more often while an order is on its way", () => {
	const quiet = { activity: "stopped" } as const;
	const at = (view: { work: unknown; state: { kind: string } } | null, world = "running") =>
		pauseAfter({ running: { gameServer: quiet, loginServer: quiet, chatModel: quiet, memoryModel: quiet }, verdict: { world }, population: view } as unknown as Parameters<typeof pauseAfter>[0]);
	assert.equal(at({ work: "order", state: { kind: "empty" } }), JOB_POLL_MS);
	assert.deepEqual(["ordered", "stopping"].map((kind) => at({ work: null, state: { kind } })), [LOADING_POLL_MS, LOADING_POLL_MS]);
	// A sleeping server takes nothing: there is nothing to hurry to.
	assert.deepEqual([at({ work: null, state: { kind: "ordered" } }, "ready"), at({ work: null, state: { kind: "waiting" } }), at({ work: null, state: { kind: "goes" } }), at(null)], [POLL_MS, POLL_MS, POLL_MS, POLL_MS]);
});

test("the words: for a beginner, of the buttons as they are called, and nothing at once twice", () => {
	for (const text of [...Object.values(populationRu), ...Object.values(populationEn)]) {
		assert.doesNotMatch(text, /шаг 39|step 39|процесс|\bprocess\b|accesslevel|\bGM\b|\bГМ|json|\bid\b/i, text);
	}
	for (const lang of LANGS) {
		const has = (key: Parameters<typeof translate>[1], ...names: Parameters<typeof translate>[1][]) => {
			for (const name of names) {
				assert.ok(translate(lang, key).includes(inside(lang, name)), `${lang} ${key}: ${name}`);
			}
		};
		has("population.later", "population.go", "nav.home");
		has("population.notPlaced", "population.go", "nav.home");
		has("population.fix", "population.tick");
		has("population.oldBuild", "repair.rebuild", "repair.rebuild.go");
		has("population.reason.oldBuild", "repair.rebuild", "repair.rebuild.go");
		has("population.reason.notSetUp", "nav.setup");
		has("mind.voice.note", "voice.start", "nav.home");
		assert.doesNotMatch(translate(lang, "mind.voice.note"), /start_voice/);
	}
	assert.deepEqual([howOf(ORDER), howOf({ ...ORDER, first: 0 }), howOf({ ...ORDER, bots: 30, first: 30 })].map(({ word }) => word), ["population.how", "population.how.waves", "population.how.once"]);
	// The question says what stays, and the window is one for both pages.
	assert.match(translate("ru", "population.ask.stay"), /останутся.*не придут/);
	assert.match(page("Population.tsx"), /<PopulationChoice[\s\S]*<PopulationChoice/);
});

test("the demo: every state is there, and the buttons work", async (t) => {
	const kinds = new Set(Object.values(POPULATION_DEMOS).map((demo) => populationOf(demo).state.kind));
	assert.deepEqual([...kinds].sort(), ["empty", "goes", "oldBuild", "ordered", "settled", "stopping", "unknown", "waiting"]);
	const real = Date.now;
	let late = 0;
	Date.now = () => real() + late;
	t.after(() => (Date.now = real));
	const now = seen({}) as ProjectState;
	const began = demoPopulation("order_population", { ...ORDER }, now)!;
	const kindAt = async (passed: number) => {
		late = passed;
		const view = (await began.next("project_state")).population;
		return [view?.state.kind, view?.work];
	};
	assert.deepEqual([await kindAt(0), await kindAt(2000), await kindAt(4000)], [["empty", "order"], ["ordered", null], ["waiting", null]]);
	// More of them, and a cancel in a world that has some.
	const ends = async (view: Partial<PopulationView>, command: "order_population" | "cancel_population") => {
		late = 0;
		const press = demoPopulation(command, command === "order_population" ? { ...ORDER, bots: 100 } : undefined, seen(view) as ProjectState)!;
		late = 4000;
		const { state, there, above } = (await press.next("project_state")).population!;
		return [state.kind, there, above];
	};
	assert.deepEqual([await ends(settled(60), "order_population"), await ends(COMES, "order_population"), await ends(COMES, "cancel_population")], [["goes", 60, 100], ["goes", 17, 100], ["settled", 17, 17]]);
	assert.deepEqual(await ends({ ...settled(60), state: { kind: "ordered", order: ORDER, goes: false } }, "cancel_population"), ["settled", 60, 60]);
	assert.equal(demoPopulation("play", undefined, now), null);
});
