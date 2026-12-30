import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { ClientView, Entry } from "../src/client.ts";
import type { Job, JobEnd, LlmOffer, ProjectState, Setup, StageId, StageView, StepFailure, Verdict } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const {
	comesWithServer,
	entryLine,
	entryWhy,
	failureWord,
	fixWords,
	forgetWords,
	GAME_OPEN,
	lackLine,
	lackOf,
	lockWord,
	mayAllow,
	mayForget,
	mayUseOwn,
	needGb,
	offersEntry,
	offersForget,
	offersOwn,
	REASONS,
	reasonWord,
	roomFor,
	roomWord,
	saveClientChoice,
	sizeGb,
	storedClientChoice,
	takesClient,
} = await import("../src/client.ts");
const { wayOf } = await import("../src/repair.ts");
const { asideLeft, asideNow, comes, elsewhere, endedAside, notCome } = await import("../src/aside.ts");
const { clientLeft, closedFor, endOf, geodataHint, helpOf, isRebuild, jobTitle, mainButton, mayInstallClient, mayRepeat, orderOf, partsOf, repeatOf, repeatWord } = await import("../src/setup.ts");
const { CLIENT_DEMOS, clientPart, demoClient, GAME_HERE, gameOf, NO_GAME } = await import("../src/demoClient.ts");
const { ASLEEP, GAME_OFFER, SETUP_READY, STRONG } = await import("../src/demoSetup.ts");
const { isWordKey, translate } = await import("../src/i18n/index.ts");
const { clientRu } = await import("../src/i18n/clientRu.ts");
const { clientEn } = await import("../src/i18n/clientEn.ts");
const { setupRu } = await import("../src/i18n/setupRu.ts");
const { setupEn } = await import("../src/i18n/setupEn.ts");

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	value: {
		getItem: (key: string) => kept.get(key) ?? null,
		setItem: (key: string, value: string) => kept.set(key, value),
		removeItem: (key: string) => kept.delete(key),
	},
});

const text = (path: string) => readFileSync(new URL(path, import.meta.url), "utf8").replace(/\r\n/g, "\n");
const step = (name: string) => text(`../../../setup/${name}`);

type Own = Extract<ClientView, { path: string }>;

const GB = 1e9;
const OFFER = GAME_OFFER;
const OWN: Own = { ...GAME_HERE, place: "own", path: "D:\\Games\\L2" };
const LOST: Own = { ...OWN, place: "lost", fixes: [] };
const DRIVE: StepFailure = { kind: "failed", details: "SETUP 37 FAILED: Google Drive did not give the file client.zip: it answered with a page." };
const BUSY: StepFailure = { kind: "busy", details: null };

const view = (id: StageId, state: StageView["state"] = "done"): StageView => ({ id, state, seconds: null });
const ended = (kind: JobEnd["kind"], result: JobEnd["result"], stages: StageView[], also: JobEnd["also"] = []): JobEnd => ({ kind, result, also, stages, seconds: 9 });
const work = (stages: StageView[], changes: Partial<Job> = {}): Job => ({ kind: "install", background: true, percent: 50, asidePercent: 50, seconds: 9, now: { phase: "checks", bytes: null, total: null, slow: false }, canStop: true, stopping: false, stages, ...changes });

/** The server is in place; what is left to bring - by these offers. */
function setup(left: { llm?: LlmOffer; client?: typeof OFFER } = {}, changes: Partial<Setup> = {}): Setup {
	return { ...SETUP_READY, install: { ...SETUP_READY.install, llm: left.llm ?? null, client: left.client ?? null, voice: null }, ...changes };
}

function state(given: Setup, client: ProjectState["client"], verdict: Partial<Verdict> = {}): Pick<ProjectState, "verdict" | "setup" | "llm" | "client"> {
	const calm: Verdict = {
		world: "ready",
		tone: "quiet",
		action: "wake",
		wakeFailed: false,
		ready: true,
		clientReady: client?.entry.kind === "open" && (client.place === "here" || client.place === "own"),
		blocking: [],
		remarks: [],
		partsReady: 3,
		partsTotal: 3,
		occupied: null,
		missingFiles: [],
	};
	return { setup: given, client, llm: { installed: given.install.llm === null, on: true, locked: null }, verdict: { ...calm, ...verdict } };
}

const words = (lines: { word: string }[]) => lines.map(({ word }) => word);

test("the size of the game: to a tenth, and by the numbers of the step", () => {
	assert.deepEqual([sizeGb(OFFER.bytes), sizeGb(OFFER.disk), sizeGb(0)], [3.9, 6.6, 0]);
	assert.equal(translate("ru", "client.size", { get: 3.9, disk: 6.6 }), "Скачать 3,9 ГБ, на диске займёт 6,6 ГБ");
	const file = step("37_client_get.ps1");
	for (const bytes of [OFFER.bytes, OFFER.disk]) {
		assert.ok(file.includes(String(bytes)), String(bytes));
	}
});

test("the room on the disk: the sum of all that comes, and both numbers when it is short", () => {
	const plan = { client: OFFER, llm: STRONG, needed: 2 * GB };
	const room = (free: number | null, before = { server: false, llm: false }) => roomFor(plan, { free }, before);
	assert.equal(room(OFFER.needed).enough, true);
	assert.equal(room(OFFER.needed - 1).enough, false);
	assert.equal(room(null, { server: true, llm: true }).needed, OFFER.needed + 2 * GB + STRONG.needed);
	assert.equal(room(null, { server: true, llm: false }).needed, OFFER.needed + 2 * GB);
	// The model that is not wanted, or is here already, takes nothing.
	assert.equal(roomFor({ ...plan, llm: null }, { free: 0 }, { server: false, llm: true }).needed, OFFER.needed);
	// Nobody knows: the step looks once more. Nothing free is a number too.
	assert.equal(room(null).enough, true);
	assert.equal(roomFor(plan, null, { server: false, llm: false }).enough, true);
	assert.equal(room(0).enough, false);
	assert.deepEqual([roomWord(room(OFFER.needed)), roomWord(room(null))], [null, null]);
	// Never "needed 11 GB, free 11 GB".
	assert.deepEqual(roomWord({ needed: 11.01 * GB, free: 10.99 * GB, enough: false }), { word: "client.room", args: { need: 11.1, free: 10.9 } });
	assert.deepEqual(roomWord({ needed: 11 * GB, free: 0, enough: false })?.args, { need: 11, free: 0 });
	// The card of the server names the room by the plan of the core, and not by a number of its own.
	for (const [needed, said] of [[2_932_900_831, "3 ГБ"], [2_100_000_000, "2,1 ГБ"], [5_510_000_000, "5,6 ГБ"]] as const) {
		assert.ok(translate("ru", "setup.server.time", { minutes: 1, disk: needGb(needed) }).endsWith(`около ${said}.`), said);
	}
	for (const words of [setupRu, setupEn]) {
		assert.doesNotMatch(words["setup.server.time"], /\d/);
	}
	assert.match(text("../src/ui/Setup.tsx"), /disk: needGb\(install\.needed\)/);
});

test("the tick stands at once; without room it is off, and the choice outlives the launcher", () => {
	const room = { needed: 1, free: 2, enough: true };
	assert.equal(storedClientChoice(), true);
	assert.equal(takesClient(OFFER, room, storedClientChoice()), true);
	assert.equal(takesClient(OFFER, { ...room, enough: false }, true), false);
	assert.equal(takesClient(null, room, true), false);
	saveClientChoice(false);
	assert.equal(storedClientChoice(), false);
	assert.equal(takesClient(OFFER, room, storedClientChoice()), false);
	saveClientChoice(true);
	assert.equal(storedClientChoice(), true);
	const page = text("../src/ui/Setup.tsx");
	assert.match(page, /saveClientChoice\(takes\);\s*setWantsClient\(takes\);/);
	assert.match(page, /useState\(storedClientChoice\)/);
	// A tick that is off for want of room does not spoil the choice: a press on it does nothing.
	const tick = text("../src/ui/ClientCard.tsx");
	assert.match(tick, /const closed = check\.busy !== null \|\| !room\.enough;/);
	assert.match(tick, /onChange=\{\(\{ target \}\) => closed \|\| onTake\(target\.checked\)\}/);
});

test("the game goes with the server only where the server can be set up; else it has a card of its own", () => {
	const plan = setup({ client: OFFER });
	const withServer: Setup = { ...plan, install: { ...plan.install, stages: ["core", "bots"] } };
	assert.equal(comesWithServer(withServer), true);
	assert.equal(comesWithServer(plan), false);
	assert.equal(comesWithServer({ ...withServer, install: { ...withServer.install, client: null } }), false);
	assert.equal(comesWithServer({ ...withServer, install: { ...withServer.install, closed: "path" } }), false);
	for (const closed of ["llmElsewhere", "clientElsewhere"] as const) {
		assert.equal(comesWithServer({ ...withServer, closed }), false, closed);
	}
	assert.equal(comesWithServer({ ...withServer, closed: "world" }), true);
});

test("what Play lacks, by the core", () => {
	const plan = setup({ client: OFFER });
	const kind = (given: Setup, client: ProjectState["client"], verdict: Partial<Verdict> = {}) => lackOf(state(given, client, verdict))?.kind ?? null;
	assert.equal(kind(setup(), GAME_HERE), null);
	assert.equal(kind(setup(), OWN), null);
	assert.deepEqual(lackOf(state(plan, NO_GAME)), { kind: "none", offer: OFFER });
	assert.deepEqual(lackOf(state(setup(), LOST)), { kind: "lost", path: OWN.path });
	assert.equal(kind(setup(), { ...GAME_HERE, entry: { kind: "refused" } }), "entry");
	// The step is not in this version of the project: the wizard, whatever is missing.
	assert.equal(kind(setup(), { ...NO_GAME, locked: "noStep" }), "wizard");
	assert.equal(kind(setup(), { ...GAME_HERE, locked: "noStep", entry: { kind: "closed" } }), "wizard");
	assert.equal(kind(setup(), null, { clientReady: false }), "wizard");
	// It comes now: nothing is offered, whoever brings it.
	assert.equal(kind({ ...plan, job: work([view("client", "waiting")]) }, NO_GAME), "loads");
	assert.equal(kind({ ...plan, closed: "clientElsewhere" }, NO_GAME), "loads");
	assert.equal(kind({ ...plan, job: work([view("client", "failed")]) }, NO_GAME), "none");
	assert.equal(kind({ ...plan, closed: "llmElsewhere" }, NO_GAME), "none");
	// The launcher works in the folder of the player: it is said what it does, and not that the game is missing.
	for (const [work, view] of [["taking", NO_GAME], ["returning", OWN]] as const) {
		const seen = state({ ...plan, closed: "ownFolder" }, { ...view, locked: "loading", work }, { clientReady: false });
		assert.deepEqual(lackOf(seen), { kind: "works", work });
		assert.deepEqual(lackLine(lackOf(seen)!, true, ""), { word: `client.work.${work}`, tone: "quiet" });
		assert.deepEqual(clientLeft(seen), []);
	}
});

test("while the step works in the folder of the player, all that it could spoil is closed and says why", () => {
	const plan: Setup = { ...setup({ client: OFFER }), closed: "ownFolder" };
	for (const [work, view] of [["taking", NO_GAME], ["returning", OWN]] as const) {
		const client: ClientView = { ...view, locked: "loading", work };
		assert.deepEqual([mayUseOwn(client, null), mayForget(client, null), lockWord(client)], [false, false, `client.work.${work}`]);
	}
	for (const kind of ["install", "llm", "client"] as const) {
		assert.equal(closedFor(kind, plan), "setup.closed.ownFolder", kind);
	}
	assert.equal(mayInstallClient(plan, null), false);
	assert.deepEqual(wayOf({ setup: plan, sleep: null }), { kind: "closed", word: "setup.closed.ownFolder" });
	assert.equal(elsewhere(plan), null, "it is no stranger");
	// How it ended is in the answer of the core: it is there after the page is loaded anew too.
	assert.match(text("../src/ui/ClientCard.tsx"), /\?\? data\?\.client\?\.failure \?\? null/);
});

test("Home: the words for each lack, and the wizard is named only where the launcher cannot help", () => {
	const at = (lack: NonNullable<ReturnType<typeof lackOf>>, running: boolean) => lackLine(lack, running, "WIZARD")!;
	assert.deepEqual([at({ kind: "none", offer: OFFER }, true).word, at({ kind: "none", offer: OFFER }, false).word], ["client.home.noneNow", "client.home.none"]);
	assert.deepEqual([at({ kind: "wizard" }, true).word, at({ kind: "wizard" }, false).word], ["home.runningNoClient", "home.noClient"]);
	assert.equal(at({ kind: "loads" }, true).word, "client.home.loads");
	const lost = at({ kind: "lost", path: OWN.path }, false);
	assert.ok(translate("ru", lost.word, lost.args).includes(OWN.path));
	assert.equal(lackLine({ kind: "entry", entry: { kind: "open" } }, true, ""), null);
	// The parts of the server that are not ready: the game is in the list of the wizard only then.
	const blocked: Partial<Verdict> = { action: "install", ready: false, blocking: ["core"] };
	const plan = setup({ client: OFFER });
	const whole: Setup = { ...plan, install: { ...plan.install, stages: ["core"] } };
	assert.deepEqual(helpOf(state(whole, NO_GAME, blocked)).wizard, []);
	assert.deepEqual(helpOf(state({ ...whole, install: { ...whole.install, client: null } }, { ...NO_GAME, locked: "noStep" }, blocked)).wizard, ["client"]);
	// The two buttons stand in the place of a closed "Play".
	const home = text("../src/ui/Home.tsx");
	assert.match(home, /data\?\.verdict\.world === "running" && setup && client && lackOf\(data\)\?\.kind === "none"/);
	assert.match(home, /\{gets \? <HomeGame check=\{check\} setup=\{setup\} client=\{client\} describedBy=\{REASON_ID\} \/> : <StartButton /);
});

test('the question of Windows: said before it, and "no" of the player is not an error', () => {
	const kinds: Entry[] = [{ kind: "open" }, { kind: "closed" }, { kind: "asking" }, { kind: "slow" }, { kind: "refused" }, { kind: "failed", failure: DRIVE }];
	assert.deepEqual(kinds.map((entry) => entryLine(entry)?.word ?? null), [null, "client.entry.closed", "client.entry.asking", "client.entry.slow", "client.entry.refused", "client.entry.failed"]);
	assert.ok(kinds.every((entry) => entryLine(entry)?.tone !== "error"));
	// The step that is late still writes the line: a second one is not begun beside it.
	assert.deepEqual(kinds.map((entry) => mayAllow(entry, null)), [false, true, false, false, true, true]);
	assert.equal(mayAllow({ kind: "refused" }, "allowEntry"), false);

	assert.equal(entryWhy({ kind: "failed", failure: { kind: "notStarted", details: null } }), "memory.notStarted");
	assert.deepEqual([entryWhy({ kind: "refused" }), entryWhy({ kind: "failed", failure: DRIVE })], [null, null]);
	for (const language of ["ru", "en"] as const) {
		// Why it asks stands in both: before the press, and while the window of Windows is open.
		assert.match(translate(language, "client.entry.why"), /Windows/);
		assert.match(translate(language, "client.entry.asking"), /Windows/);
		assert.doesNotMatch(translate(language, "client.entry.slow"), /не ответила|did not answer/);
	}
	const page = text("../src/ui/ClientCard.tsx");
	assert.match(page, /\{!asks && <p className="tone-quiet">\{t\("client\.entry\.why"\)\}<\/p>\}\s*<button/);
	assert.match(page, /\{takes && entry !== undefined && entry !== "open" && <p className="tone-quiet">\{t\("client\.entry\.why"\)\}<\/p>\}/);
	assert.match(page, /\{client\.entry\.kind !== "open" && <p className="tone-quiet">\{t\("client\.entry\.why"\)\}<\/p>\}/);
});

test("the button of the entry: for a game that is here or on its way, and nobody is troubled before he asked for it", () => {
	const kind = (given: Setup, client: ProjectState["client"]) => offersEntry({ setup: given, client })?.kind ?? null;
	const closed = { kind: "closed" } as const;
	assert.equal(kind(setup(), { ...GAME_HERE, entry: closed }), "closed");
	assert.equal(kind(setup(), { ...OWN, entry: closed }), "closed");
	assert.equal(kind(setup(), GAME_HERE), null);
	assert.equal(kind(setup(), { ...GAME_HERE, entry: closed, locked: "noStep" }), null);
	assert.equal(kind(setup(), { ...LOST, entry: closed }), null);
	assert.equal(kind(setup({ client: OFFER }), NO_GAME), null);
	assert.equal(kind(setup({ client: OFFER }, { job: work([view("core", "running"), view("client", "waiting")], { background: false }) }), NO_GAME), "closed");
	assert.equal(kind(setup({ client: OFFER }), { ...NO_GAME, entry: { kind: "refused" } }), "refused");
	assert.equal(kind(setup(), null), null);
});

test("the folder of the player: shown when there is no game, let go when it is his, and never while the game is open", () => {
	const views: (ClientView | null)[] = [NO_GAME, GAME_HERE, OWN, LOST, null];
	assert.deepEqual(views.map((one) => offersOwn(one)), [true, false, false, false, false]);
	assert.deepEqual(views.map((one) => offersForget(one)), [false, false, true, true, false]);
	assert.deepEqual([offersOwn({ ...NO_GAME, locked: "noStep" }), offersForget({ ...OWN, locked: "noStep" })], [false, false]);
	assert.deepEqual([mayUseOwn(NO_GAME, null), mayForget(OWN, null), mayForget(LOST, null)], [true, true, true]);
	assert.deepEqual([mayUseOwn(NO_GAME, "useOwnClient"), mayForget(OWN, "play")], [false, false]);
	for (const locked of ["updating", "loading", "gameOpen"] as const) {
		assert.deepEqual([mayUseOwn({ ...NO_GAME, locked }, null), mayForget({ ...OWN, locked }, null)], [false, false], locked);
		assert.equal(lockWord({ ...OWN, locked }), `client.locked.${locked}`);
		assert.ok(isWordKey(`client.locked.${locked}`));
	}
	assert.deepEqual([lockWord(OWN), lockWord({ ...OWN, locked: "noStep" }), lockWord(null)], [null, null, null]);
	// The page sends no path: the core opens the window for it itself.
	const page = text("../src/ui/ClientCard.tsx");
	assert.match(page, /perform\(\{ kind: "useOwnClient" \}\)/);
	assert.match(text("../src/project.ts"), /\| \{ kind: "useOwnClient" \}\n/);
	// It is let go only after the question.
	assert.match(page, /onClick=\{\(\) => may && setAsks\(true\)\}/);
	assert.equal(page.split('kind: "forgetClient"').length - 1, 1);
	assert.match(page, /onGo=\{\(close\) => \{\s*perform\(\{ kind: "forgetClient" \}\);/);
});

test("the question before the folder is let go: what changes and what stays", () => {
	const here = forgetWords(OWN, "UNDO");
	assert.deepEqual(words(here.lines), ["client.forget.stays", "client.forget.back", "client.forget.entry"]);
	assert.equal(here.go, "client.forget.go");
	const about = here.lines.map(({ word, args }) => translate("ru", word, args)).join("\n");
	for (const part of [OWN.path, "UNDO", "уйдёт только то, что он внёс сам"]) {
		assert.ok(about.includes(part), part);
	}
	// A fix may have been in the game before the launcher ("Fix N: already"), and it stays: none is promised to go, none is called ours.
	assert.ok(OWN.fixes.some(({ put }) => put));
	for (const fix of fixWords(OWN).put) {
		assert.ok(!about.includes(translate("ru", fix)), fix);
	}
	assert.doesNotMatch(`${clientRu["client.put"]} ${clientEn["client.put"]}`, /лаунчер|launcher/i);
	// The disk is not here: its files cannot be put back, and the button says so.
	const lost = forgetWords(LOST, "");
	assert.deepEqual([lost.go, words(lost.lines)[1], lost.lines[1]!.tone], ["client.forget.goLost", "client.forget.lost", "attention"]);
	assert.deepEqual(fixWords({ fixes: [{ id: "temple", put: false }] }), { put: [], not: ["client.fix.temple"] });
});

test("the words of the steps are in the steps, and each has words for the player", () => {
	const steps = ["36_download_lib.ps1", "36_geodata_get.ps1", "37_client_get.ps1"].map(step).join("\n");
	for (const [said, reason] of REASONS) {
		assert.ok(steps.includes(said), said);
		assert.ok(isWordKey(`client.reason.${reason}`), reason);
	}
	assert.ok(steps.includes(GAME_OPEN));
	assert.equal(reasonWord(DRIVE.details, "client"), "client.reason.drive");
	assert.equal(reasonWord(DRIVE.details, "geodataGet"), "client.reason.driveGeodata");
	const noCurl = "FAILED: this Windows has no curl.exe (C:\\Windows\\System32\\curl.exe). Download the file in a browser from https://x, save it as D:\\x and run this step again.";
	assert.deepEqual([reasonWord(noCurl, "client"), reasonWord(noCurl, "geodataGet")], ["client.reason.noCurl", "client.reason.noCurlGeodata"]);
	// The first thing the step says wins: the files that were not put back, whatever was in the way.
	const damaged = "the list of the files of the player D:\\x is damaged or of another version of this project";
	assert.deepEqual(
		[`${damaged}. The link stays.`, `the files of the game were not put back: ${damaged}. The link stays.`].map((said) => reasonWord(said, null)),
		["client.reason.listDamaged", "client.reason.notBack"],
	);
	assert.deepEqual([reasonWord("SETUP 37 FAILED: something else", "client"), reasonWord(null, "client"), reasonWord("", null)], [null, null, null]);
	assert.equal(reasonWord(`SETUP 37 FAILED: ${GAME_OPEN} - close it`, null), "setup.failed.gameOpen");
	// Where the player puts the file, by the names of the steps.
	for (const language of ["ru", "en"] as const) {
		assert.match(translate(language, "client.reason.drive"), /client\.zip/);
		assert.match(translate(language, "client.reason.driveGeodata"), /geodata_src.*geodata_src\.rar/);
		assert.match(translate(language, "client.reason.noCurl"), /client\.zip/);
		assert.match(translate(language, "client.reason.noCurlGeodata"), /geodata_src.*geodata_src\.rar/);
	}
	assert.match(translate("ru", "client.reason.drive"), /завтра.*браузере/);
	assert.ok(steps.includes("'client.zip'") && steps.includes("'geodata_src.rar'"));
	// A folder that was refused.
	assert.equal(failureWord({ kind: "failed", details: "SETUP 37 FAILED: there is no game in the folder D:\\x" }), "client.reason.noGame");
	assert.equal(failureWord({ kind: "failed", details: "who knows" }), "client.reason.unknown");
	assert.deepEqual((["gameOpen", "strangePath", "busy", "timedOut", "notStarted", "closed"] as const).map((kind) => failureWord({ kind, details: null })), [
		"setup.failed.gameOpen",
		"setup.failed.strangePath",
		"setup.refusal.busy",
		"client.reason.timedOut",
		"memory.notStarted",
		"setup.refusal.closed",
	]);
});

test("the two that come beside the world: which is at work, and what was not brought", () => {
	const at = (...stages: StageView[]) => asideNow({ job: work(stages) })?.stage;
	assert.equal(at(view("llm", "running"), view("client", "waiting")), "llm");
	assert.equal(at(view("llm", "failed"), view("client", "running")), "client");
	// Between the two, and after the last one.
	assert.equal(at(view("llm"), view("client", "waiting")), "client");
	assert.equal(at(view("llm"), view("client")), "client");
	assert.equal(asideNow({ job: work([view("client", "waiting")], { background: false }) }), null);
	assert.equal(asideNow({ job: work([view("client", "running")], { asidePercent: null }) }), null);
	assert.equal(asideNow({ job: work([view("client", "running")], { asidePercent: 0 }) })?.percent, 0);
	assert.deepEqual([comes(work([view("client", "skipped")]), "client"), comes(null, "client")], [false, false]);
	assert.deepEqual([elsewhere({ closed: "clientElsewhere" }), elsewhere({ closed: "busy" })], ["client", null]);

	const both = ended("install", { kind: "failed", stage: "llm", failure: BUSY }, [view("core"), view("llm", "failed"), view("client", "failed")], [{ stage: "client", failure: DRIVE }]);
	assert.deepEqual(notCome(both), { llm: true, client: true, voice: false });
	assert.deepEqual(asideLeft(both, setup({ llm: STRONG, client: OFFER })), { llm: true, client: true, voice: false });
	// The wizard has brought the model since.
	assert.deepEqual(asideLeft(both, setup({ client: OFFER })), { llm: false, client: true, voice: false });
	const came = ended("install", { kind: "failed", stage: "llm", failure: BUSY }, [view("llm", "failed"), view("client")]);
	assert.deepEqual(notCome(came), { llm: true, client: false, voice: false });
	assert.equal(endedAside(came, setup({ llm: STRONG })), "failed");
	const server = ended("install", { kind: "broken", stage: "bots" }, [view("bots", "waiting"), view("client", "waiting")]);
	const left = setup({ client: OFFER });
	assert.equal(endedAside(server, { install: { ...left.install, stages: ["bots"] } }), null);
	assert.equal(endedAside(server, left), "broken");
	assert.equal(endedAside(ended("install", { kind: "failed", stage: "bots", failure: BUSY }, [view("bots", "failed")]), left), null);
});

test("one of the two failed: the other one is named, and only the lost one is repeated", () => {
	const noGame = ended("install", { kind: "failed", stage: "client", failure: DRIVE }, [view("core"), view("llm"), view("client", "failed")]);
	const left = setup({ client: OFFER }, { last: noGame });
	const end = endOf(noGame, state(left, NO_GAME));
	assert.deepEqual([end.title, end.tone, end.stage, end.details, end.retry], ["setup.unfinished.client", "attention", "client", DRIVE.details, true]);
	assert.deepEqual(words(end.lines), ["setup.failed.llmServer", "llm.can.wake", "setup.failed.llmCame", "client.reason.drive", "setup.failed.clientWithout", "setup.failed.clientGoesOn"]);
	assert.equal(repeatOf(noGame, left), "client");
	assert.deepEqual(orderOf("client", left, null, false, { llm: true, client: true, voice: true }), { kind: "installClient", voice: false });
	assert.equal(mayRepeat("client", left, null, null), true);

	const noModel = ended("install", { kind: "failed", stage: "llm", failure: BUSY }, [view("core"), view("llm", "failed"), view("client")]);
	const model = setup({ llm: STRONG }, { last: noModel });
	const other = endOf(noModel, state(model, GAME_HERE));
	assert.equal(other.title, "setup.unfinished.llm");
	assert.ok(words(other.lines).includes("setup.failed.clientCame"));
	assert.equal(repeatOf(noModel, model), "llm");
	assert.deepEqual(orderOf("llm", model, null, false, { llm: true, client: true, voice: true }), { kind: "installLlm", client: false, voice: false });
});

test("both failed: both are named with their own reasons, and one button brings both", () => {
	const last = ended("install", { kind: "failed", stage: "llm", failure: BUSY }, [view("core"), view("llm", "failed"), view("client", "failed")], [{ stage: "client", failure: DRIVE }]);
	const given = setup({ llm: STRONG, client: OFFER }, { last });
	const end = endOf(last, state(given, NO_GAME));
	assert.equal(end.title, "setup.unfinished.both");
	assert.deepEqual(end.also?.map((one) => [one.stage, one.details, words(one.lines)]), [["client", DRIVE.details, ["setup.failed.stage", "client.reason.drive"]]]);
	assert.ok(words(end.lines).includes("setup.failed.bothGoesOn"));
	assert.equal(repeatOf(last, given), "llm");
	assert.deepEqual(orderOf("llm", given, null, false, { llm: false, client: false, voice: false }), { kind: "installLlm", client: true, voice: false });
	assert.match(text("../src/ui/Course.tsx"), /\balso\b/);
	// The wizard has brought the model since: only the game is left.
	assert.equal(repeatOf(last, setup({ client: OFFER })), "client");
});

test("the game that broke off goes on; one that came is said so with what it still lacks", () => {
	const broken = ended("client", { kind: "broken", stage: "client" }, [view("client", "waiting")]);
	const given = setup({ client: OFFER }, { last: broken });
	const end = endOf(broken, state(given, NO_GAME));
	assert.deepEqual([end.title, end.retry, repeatWord(broken, given)], ["setup.interrupted.client", true, "setup.continue"]);
	assert.equal(end.lines[0]!.word, "setup.interrupted.goesOn");
	// It has come meanwhile: there is nothing to repeat.
	assert.equal(endOf(broken, state(setup(), GAME_HERE)).retry, false);
	const done = ended("client", { kind: "done", changed: false }, [view("client")]);
	const good = endOf(done, state(setup(), GAME_HERE));
	assert.deepEqual([good.title, good.lines], ["setup.done.client", []]);
	assert.deepEqual(words(endOf(done, state(setup(), { ...GAME_HERE, entry: { kind: "refused" } })).lines), ["setup.left.entry"]);
	assert.equal(endOf(ended("llm", { kind: "done", changed: false }, [view("llm"), view("client")]), state(setup(), GAME_HERE)).title, "setup.done.both");
	// The server without the game.
	assert.deepEqual(words(endOf(ended("install", { kind: "done", changed: true }, [view("core")]), state(setup({ client: OFFER }), NO_GAME)).lines), ["setup.left.game"]);
});

test("the button of the game: the world is not asked, only its turn is", () => {
	const plan = setup({ client: OFFER });
	assert.deepEqual([mayInstallClient(plan, null), mayInstallClient(setup(), null), mayInstallClient(plan, "wake")], [true, false, false]);
	for (const closed of ["world", "unknown"] as const) {
		assert.deepEqual([mayInstallClient({ ...plan, closed }, null), closedFor("client", { ...plan, closed })], [true, null], closed);
	}
	for (const closed of ["busy", "clientElsewhere"] as const) {
		assert.deepEqual([mayInstallClient({ ...plan, closed }, null), closedFor("client", { ...plan, closed })], [false, `setup.closed.${closed}`], closed);
	}
	assert.equal(mayInstallClient({ ...plan, job: work([view("llm", "running")]) }, null), false);
	const unknown = { kind: "unknown" } as const;
	assert.deepEqual([mainButton(plan, unknown), mainButton(setup(), unknown)], ["client", null]);
	// The server goes first: the game is its tick.
	assert.equal(mainButton({ ...plan, install: { ...plan.install, stages: ["bots"] } }, unknown), "server");
	// Not without room for it.
	assert.match(text("../src/ui/ClientCard.tsx"), /const may = enough && mayInstallClient\(setup, busy\);/);
});

test("the card of the work: the model and the game do not turn an assembly of the bots into an installation", () => {
	assert.equal(isRebuild(["bots", "llm", "client"]), true);
	assert.equal(isRebuild(["client"]), false);
	assert.equal(jobTitle(work([view("llm", "failed"), view("client", "running")])), "setup.job.client");
	assert.equal(jobTitle(work([view("llm", "running"), view("client", "waiting")])), "setup.job.llm");
	assert.deepEqual(partsOf(["geodataGet"]), ["geodata"]);
	assert.equal(geodataHint({ ...SETUP_READY.install, geodata: "download" }), null);
});

test("the words are for a beginner, and both languages have the same", () => {
	assert.deepEqual(Object.keys(clientRu).sort(), Object.keys(clientEn).sort());
	for (const [key, said] of [...Object.entries(clientRu), ...Object.entries(clientEn)]) {
		assert.doesNotMatch(said, /junction|симлинк|symlink|hosts|патч|patch|powershell/i, key);
	}
	const family = (start: string) => Object.keys(clientRu).filter((key) => key.startsWith(start)).map((key) => key.slice(start.length)).sort();
	assert.deepEqual(family("client.fix."), ["board", "chat", "temple"]);
	assert.deepEqual(family("client.locked."), ["gameOpen", "loading", "updating"]);
	const reasons = new Set<string>([...REASONS.map(([, reason]) => reason), "driveGeodata", "noCurlGeodata", "timedOut", "unknown"]);
	assert.deepEqual(family("client.reason."), [...reasons].sort());
});

test("the demo has every kind of the game, and what it shows agrees with itself", () => {
	const lacks = new Set<string>();
	const entries = new Set<string>();
	const locks = new Set<string>();
	const ends = new Set<string>();
	for (const [name, demo] of Object.entries(CLIENT_DEMOS)) {
		const client = gameOf(demo);
		const seen = state(demo.setup, client, demo.verdict);
		lacks.add(lackOf(seen)?.kind ?? "ready");
		entries.add(client.entry.kind);
		locks.add(client.locked ?? "open");
		if (demo.setup.last) {
			ends.add(endOf(demo.setup.last, seen).title);
		}
		// "Play" is open only for a game that is here and may come in.
		const ready = client.entry.kind === "open" && !client.work && (client.place === "here" || client.place === "own");
		assert.equal(seen.verdict.clientReady, ready, name);
		assert.equal(clientPart(client, { kind: "client" }).state === "ok", ready, name);
	}
	assert.deepEqual([...lacks].sort(), ["entry", "loads", "lost", "none", "ready", "wizard", "works"]);
	assert.deepEqual([...entries].sort(), ["asking", "closed", "failed", "open", "refused", "slow"]);
	assert.deepEqual([...locks].sort(), ["gameOpen", "loading", "noStep", "open", "updating"]);
	for (const title of ["setup.unfinished.client", "setup.unfinished.llm", "setup.unfinished.both", "setup.unfinished.install", "setup.interrupted.client", "setup.done.client"]) {
		assert.ok(ends.has(title), title);
	}
});

test("the buttons of the demo work", async (t) => {
	const at = (client: ClientView) =>
		({ ...state(client.place === "none" ? setup({ client: OFFER }) : setup(), client, ASLEEP), components: [{ id: "client", state: "ok", messages: [] }] }) as unknown as ProjectState;
	const real = Date.now;
	let late = 0;
	Date.now = () => real() + late;
	t.after(() => (Date.now = real));
	const refused = await demoClient("use_own_client", "clientOwnRefused", at(NO_GAME));
	const goes = await refused!.next("inspect_project");
	assert.deepEqual([goes.client?.work, goes.setup?.closed, goes.verdict.clientReady], ["taking", "ownFolder", false]);
	late = 60_000;
	const { client: said, setup: open } = await refused!.next("inspect_project");
	assert.deepEqual([failureWord(said!.failure!), said!.work, open?.closed], ["client.reason.noGame", null, null]);
	late = 0;
	const forgotten = await demoClient("forget_client", "clientOwn", at(OWN));
	assert.equal((await forgotten!.next("inspect_project")).client?.work, "returning");
	late = 60_000;
	const after = await forgotten!.next("allow_entry");
	assert.deepEqual([after.client?.place, after.verdict.clientReady, after.setup?.install.client], ["none", false, OFFER]);
	const allowed = await demoClient("allow_entry", "clientRefused", at({ ...GAME_HERE, entry: { kind: "refused" } }));
	assert.equal((await allowed!.next("allow_entry")).client?.entry.kind, "asking");
	assert.equal(await demoClient("install_client", "clientOwn", at(OWN)), null);
});
