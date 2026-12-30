import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { Job, JobEnd, JobKind, LlmOffer, LlmSwitch, PhaseId, ProjectState, Setup, StageId, StageView, StepFailure, UpdateAnswer, Verdict } from "../src/project.ts";
import type { News, Stored } from "../src/setup.ts";

// The words import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const {
	channelWord,
	CHECK_PAUSE_MS,
	clock,
	closedFor,
	closingJob,
	consentOf,
	dueCheck,
	endOf,
	geodataHint,
	helpOf,
	installClosed,
	isRebuild,
	jobTitle,
	lastTried,
	loadedOf,
	mainButton,
	mayInstall,
	mayInstallLlm,
	mayRepeat,
	mayUpdate,
	megabytes,
	needsNewLauncher,
	newsOf,
	notReady,
	offersRepeat,
	offersUpdate,
	orderOf,
	partsOf,
	readStored,
	readTried,
	repeatClosed,
	repeatOf,
	repeatWord,
	saveTried,
	serverBeyondPlan,
	serverJob,
	toStore,
	updateClosed,
	updatedBy,
	updateWord,
	wasTried,
	wholeMinutes,
	wholePercent,
	worldWord,
} = await import("../src/setup.ts");
const { compareProjects, isProjectVersion } = await import("../src/projectVersion.ts");
const { likelyChannel } = await import("../src/launcherRelease.ts");
const { isWordKey, translate } = await import("../src/i18n/index.ts");
const { llmRu } = await import("../src/i18n/llmRu.ts");
const { llmEn } = await import("../src/i18n/llmEn.ts");
const { clientRu } = await import("../src/i18n/clientRu.ts");
const { clientEn } = await import("../src/i18n/clientEn.ts");
const { setupRu } = await import("../src/i18n/setupRu.ts");
const { setupEn } = await import("../src/i18n/setupEn.ts");
const { voiceRu } = await import("../src/i18n/voiceRu.ts");
const { populationRu } = await import("../src/i18n/populationRu.ts");

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	configurable: true,
	value: { getItem: (key: string) => kept.get(key) ?? null, setItem: (key: string, value: string) => void kept.set(key, value) },
});

const ZIP: Setup["folder"] = { kind: "zip" };
const SHA = "a".repeat(40);
const TIP = "b".repeat(40);
const ON_MAIN: Setup["folder"] = { kind: "git", branch: "main", sha: SHA, channel: true };
const DONE = { stages: [], seconds: 0, closed: null };
const READY: Setup = {
	job: null,
	last: null,
	install: { stages: [], seconds: 0, geodata: null, closed: null, needed: 0, llm: null, client: null, voice: null },
	repair: { access: DONE, reset: DONE, return: null, rebuild: DONE, rebuildFresh: DONE, buildFailed: false, copy: null, copyFolder: null, nowHalf: false, pending: null },
	folder: ON_MAIN,
	unfinished: false,
	needsSleep: false,
	closed: null,
};
const JOB: Job = { kind: "update", background: false, percent: 1, asidePercent: null, stages: [], now: { phase: "fetch", bytes: null, total: null, slow: false }, canStop: false, stopping: false, stopFailed: null, seconds: 1 };
const STORED: Stored = { at: 1_000_000, branch: "main", sha: SHA, tip: TIP, kind: "newer", count: 14 };
const UNKNOWN: News = { kind: "unknown" };
const NEWER: News = { kind: "newer", count: 14, at: 1 };
const LATEST: News = { kind: "latest", count: null, at: 1 };

function withStages(...stages: StageId[]): Setup {
	return { ...READY, install: { ...READY.install, stages, seconds: 100 } };
}

const OFFER: LlmOffer = { card: null, memory: null, build: "cpu", weak: "noCard", bytes: 2_521_689_955, needed: 3_045_977_955, seconds: 378 };

function offers(setup: Setup): Setup {
	return { ...setup, install: { ...setup.install, llm: OFFER } };
}

/** The plan is there, and this folder cannot have it. */
function shut(why: NonNullable<Setup["install"]["closed"]>): Setup {
	const plan = withStages("core", "database", "schema", "bots");
	return { ...plan, install: { ...plan.install, closed: why } };
}

function state(setup: Setup | null, verdict: Partial<Verdict> = {}, on = true): Pick<ProjectState, "verdict" | "setup" | "llm"> {
	const calm: Verdict = {
		world: "ready",
		tone: "quiet",
		action: null,
		wakeFailed: false,
		ready: true,
		clientReady: true,
		blocking: [],
		remarks: [],
		partsReady: 3,
		partsTotal: 3,
		occupied: null,
		missingFiles: [],
	};
	const llm: LlmSwitch = { installed: setup?.install.llm === null, on, locked: null };
	return { setup, llm, verdict: { ...calm, ...verdict } };
}

const views = (...ids: StageId[]): StageView[] => ids.map((id) => ({ id, state: "done", seconds: 1 }));
const ended = (kind: JobKind, result: JobEnd["result"], ...ids: StageId[]): JobEnd => ({ kind, result, also: [], stages: views(...ids), seconds: 9 });
/** The ticks of the bot AI model, of the game and of the voice. */
const takes = (llm: boolean, client = false, voice = false) => ({ llm, client, voice });
const words = (lines: { word: string }[]) => lines.map(({ word }) => word);

test("the time, the megabytes, the minutes and the percent", () => {
	assert.deepEqual([0, 5.9, 65, 600, 3725].map(clock), ["0:00", "0:05", "1:05", "10:00", "1:02:05"]);
	assert.equal(clock(-3), "0:00");
	assert.equal(megabytes(106_623_921), 102);
	assert.deepEqual([0, 59, 60, 61, 549].map(wholeMinutes), [1, 1, 1, 2, 10]);
	// 100 only of what is over.
	assert.deepEqual([-1, 0, 41.6, 99.9, 100, 104].map(wholePercent), [0, 0, 41, 99, 100, 100]);
});

test("a download: with its size, without it, and before the first byte", () => {
	const mb = 2 ** 20;
	assert.deepEqual(loadedOf({ bytes: 34 * mb, total: 106_623_921 }), { word: "setup.loadedOf", args: { done: 34, total: 102 } });
	assert.deepEqual(loadedOf({ bytes: 34 * mb, total: null }), { word: "setup.loaded", args: { done: 34 } });
	// Nothing yet is a number too; "not a download" is not.
	assert.deepEqual(loadedOf({ bytes: 0, total: null }), { word: "setup.loaded", args: { done: 0 } });
	assert.equal(loadedOf({ bytes: null, total: null }), null);
	assert.equal(translate("ru", "setup.loadedOf", { done: 34, total: 102 }), "скачано 34 из 102 МБ");
});

test("only the bots are built anew: other words, whether the world falls asleep first or not", () => {
	assert.equal(isRebuild(["bots"]), true);
	assert.equal(isRebuild(["asleep", "bots"]), true);
	assert.equal(isRebuild(["schema", "bots"]), false);
	assert.equal(isRebuild([]), false);
	assert.equal(isRebuild(["asleep"]), false);
	const title = (kind: JobKind, ...ids: StageId[]) => jobTitle({ kind, stages: views(...ids), background: false, asidePercent: null });
	assert.equal(title("install", "asleep", "bots"), "setup.job.rebuild");
	assert.equal(title("install", "core", "bots"), "setup.job.install");
	// The bots are one of the stages of an update: it is an update.
	assert.equal(title("update", "bots"), "setup.job.update");
	// The model beside the bots changes nothing in that; alone, it is a work of its own.
	assert.equal(isRebuild(["bots", "llm"]), true);
	assert.equal(isRebuild(["llm"]), false);
	assert.equal(title("install", "bots", "llm"), "setup.job.rebuild");
	assert.equal(jobTitle({ kind: "install", stages: views("bots", "llm"), background: true, asidePercent: 100 }), "setup.job.llm");
});

test("an installation that is done says what is left", () => {
	const done = { kind: "done", changed: true } as const;
	const end = endOf(ended("install", done, "core", "bots"), state(READY, { clientReady: false, remarks: ["llm"] }));
	assert.equal(end.title, "setup.done.install");
	assert.equal(end.tone, "ok");
	assert.equal(end.retry, false);
	assert.deepEqual(words(end.lines), ["setup.left.client", "setup.left.llm"]);
	assert.deepEqual(words(endOf(ended("install", done, "core"), state(READY, { remarks: ["llm"] })).lines), ["setup.left.llm"]);
	// A project whose step is only for the wizard; and a model that comes by somebody else's step.
	assert.deepEqual(words(endOf(ended("install", done, "core"), state(READY, { remarks: ["llmWizard"] })).lines), ["setup.left.llmWizard"]);
	assert.deepEqual(endOf(ended("install", done, "core"), state({ ...READY, closed: "llmElsewhere" }, { remarks: ["llm"] })).lines, []);
	assert.deepEqual(endOf(ended("install", done, "core"), state(READY)).lines, []);
	// The wizard has not finished the database: "the server is installed" would not be true.
	const half = endOf(ended("install", done, "core"), state(READY, { blocking: ["database", "bots"] }));
	assert.equal(half.title, "setup.unfinished.install");
	assert.deepEqual(words(half.lines), ["setup.failed.wizardDatabase"]);
	assert.equal(half.retry, false);
	assert.equal(endOf(ended("install", done, "bots"), state(READY)).title, "setup.done.rebuild");
});

test("an update that is done: another version or the same", () => {
	assert.equal(endOf(ended("update", { kind: "done", changed: true }, "bots"), state(READY)).title, "setup.done.update");
	assert.equal(endOf(ended("update", { kind: "done", changed: false }), state(READY)).title, "setup.done.same");
});

test("a failure names the stage and gives the words of the step as they are", () => {
	const failure: StepFailure = { kind: "failed", details: "SETUP 02 FAILED: own words" };
	const install = endOf(ended("install", { kind: "failed", stage: "schema", failure }), state(withStages("schema", "bots")));
	assert.deepEqual([install.title, install.tone, install.stage, install.details, install.retry], ["setup.unfinished.install", "error", "schema", failure.details, true]);
	assert.deepEqual(words(install.lines), ["setup.failed.stage", "setup.failed.goesOn"]);
	const update = endOf(ended("update", { kind: "failed", stage: "download", failure }), state(READY));
	assert.deepEqual(words(update.lines), ["setup.failed.stage", "setup.failed.back", "setup.failed.wizardBack"]);
	for (const kind of ["notStarted", "timedOut", "busy", "closed"] as const) {
		const other = endOf(ended("update", { kind: "failed", stage: "replace", failure: { kind, details: null } }), state(READY));
		assert.equal(other.lines[1]!.word, `setup.failed.${kind}`);
		assert.equal(other.details, null);
	}
	// Everything has come into its place meanwhile: nothing to repeat, and no words about it.
	const over = endOf(ended("install", { kind: "failed", stage: "schema", failure }), state(READY));
	assert.equal(over.retry, false);
	assert.deepEqual(words(over.lines), ["setup.failed.stage"]);
	assert.match(translate("ru", "setup.failed.goesOn"), /«Повторить».*журнале/);
});

test("an update that fell at the bots: the files are new, and nobody puts the old ones back", () => {
	const failure: StepFailure = { kind: "failed", details: "SETUP 09 FAILED" };
	const at = (stage: StageId) => endOf(ended("update", { kind: "failed", stage, failure }), state(READY));
	assert.deepEqual(words(at("bots").lines), ["setup.failed.stage", "setup.failed.botsLeft", "setup.failed.wizardBack"]);
	assert.equal(at("bots").retry, true);
	for (const stage of ["download", "replace"] as const) {
		assert.deepEqual(words(at(stage).lines), ["setup.failed.stage", "setup.failed.back", "setup.failed.wizardBack"], stage);
	}
	// The bots of an installation are no such case.
	assert.deepEqual(words(endOf(ended("install", { kind: "failed", stage: "bots", failure }), state(withStages("bots"))).lines), ["setup.failed.stage", "setup.failed.goesOn"]);
});

test("no file of the step, and the database of the wizard", () => {
	const fell = (kind: StepFailure["kind"], setup: Setup) =>
		endOf(ended("install", { kind: "failed", stage: "database", failure: { kind, details: kind === "noStep" ? "setup\\32_local_db.ps1" : null } }), state(setup));
	// The plan is closed for the same reason: there is no "Repeat", and nothing is said of it.
	const noStep = fell("noStep", shut("noStep"));
	assert.deepEqual([noStep.retry, noStep.details], [false, "setup\\32_local_db.ps1"]);
	assert.deepEqual(words(noStep.lines), ["setup.failed.stage", "setup.installClosed.noStep"]);
	const wizard = fell("wizardDatabase", withStages("schema", "bots"));
	assert.equal(wizard.retry, true);
	assert.deepEqual(words(wizard.lines), ["setup.failed.stage", "setup.failed.wizardDatabase", "setup.failed.goesOn"]);
	// The step as the wizard calls it.
	const { s_db } = JSON.parse(readFileSync(new URL("../../../setup/00_wizard_text.json", import.meta.url), "utf8").replace(/^\uFEFF/, "")).ru;
	assert.equal(s_db, "2. База данных");
	assert.match(translate("ru", "setup.failed.wizardDatabase", { file: "" }), /шаг «База данных»/);
});

test("the new version does not fit the folder: nothing to repeat; it is not known: once more", () => {
	const end = (why: "noLocalDb" | "oldLauncher" | "older" | "unknown") => endOf(ended("update", { kind: "notFit", why }), state(READY));
	for (const why of ["noLocalDb", "oldLauncher", "older", "unknown"] as const) {
		assert.deepEqual([end(why).title, end(why).tone, end(why).stage, end(why).details], ["setup.notBegun.update", "attention", null, null]);
		assert.deepEqual(words(end(why).lines), [`setup.notFit.${why}`]);
		assert.ok(isWordKey(`setup.notFit.${why}`));
	}
	assert.equal(end("noLocalDb").retry, false);
	assert.equal(end("oldLauncher").retry, false);
	assert.equal(end("older").retry, false);
	assert.equal(end("unknown").retry, true);
});

test("a project that asks for a newer launcher closes every work but playing, and the way to the launcher is the main button", () => {
	const refused = ended("update", { kind: "notFit", why: "oldLauncher" });
	assert.deepEqual([needsNewLauncher(READY), needsNewLauncher({ ...READY, last: refused }), needsNewLauncher({ ...READY, closed: "oldLauncher" })], [false, true, true]);
	assert.equal(needsNewLauncher({ ...READY, closed: "busy", last: ended("update", { kind: "notFit", why: "noLocalDb" }) }), false);
	const all: Setup = { ...offers(withStages("bots")), closed: "oldLauncher" };
	const word = "setup.closed.oldLauncher";
	for (const kind of ["install", "update", "llm", "client", "voice"] as const) {
		assert.equal(closedFor(kind, all), word, kind);
		assert.equal(mayRepeat(kind, all, null, null, NEWER), false, kind);
	}
	assert.deepEqual([installClosed(all), updateClosed(all), mayInstall(all, null), mayUpdate(all, null, NEWER, null)], [word, word, false, false]);
	// The version that was refused does not close what the project of the folder can do.
	const open: Setup = { ...all, closed: null, last: refused };
	assert.deepEqual([installClosed(open), mayInstall(open, null)], [null, true]);
	for (const setup of [all, open, { ...READY, closed: "oldLauncher", unfinished: true } as Setup]) {
		assert.equal(mainButton(setup, NEWER), null);
	}
	for (const language of ["ru", "en"] as const) {
		assert.ok(translate(language, word).includes(translate(language, "launcher.old.title")), language);
		assert.ok(translate(language, word).includes(translate(language, "nav.setup")), language);
	}
});

test("what closes the installation leaves the update open", () => {
	for (const why of ["path", "noStep", "unfinished"] as const) {
		const setup = shut(why);
		assert.equal(mayInstall(setup, null), false);
		assert.equal(mayRepeat("install", setup, null, null), false);
		assert.equal(mayUpdate(setup, null, NEWER, null), true);
		assert.equal(mayRepeat("update", setup, null, null), true);
		assert.equal(installClosed(setup), `setup.installClosed.${why}`);
		assert.ok(isWordKey(`setup.installClosed.${why}`));
		// It would not pass by itself: to stop the world for it would be in vain.
		assert.equal(installClosed({ ...setup, closed: "world" }), `setup.installClosed.${why}`);
		assert.equal(endOf(ended("install", { kind: "notAsleep", why: "left" }), state(setup)).retry, false);
		assert.deepEqual(helpOf(state(setup, { blocking: ["core", "database", "bots"], clientReady: false })), {
			installs: [],
			closed: `setup.installClosed.${why}`,
			wizard: ["client"],
		});
	}
	assert.equal(installClosed(READY), null);
	assert.equal(installClosed({ ...READY, closed: "busy" }), "setup.closed.busy");
});

test("one main button, and that of an update that broke off before all others", () => {
	const main = (setup: Partial<Setup>, news: News = UNKNOWN) => mainButton({ ...READY, ...setup }, news);
	const bots = withStages("bots").install;
	const broken = { ...bots, closed: "unfinished" } as const;
	assert.deepEqual([main({}), main({}, LATEST), main({}, NEWER), main({ folder: { kind: "zip" } })], [null, null, "version", "version"]);
	assert.equal(main({ install: bots }, NEWER), "server");
	assert.equal(main({ install: bots, last: ended("install", { kind: "broken", stage: "bots" }) }, NEWER), "end");
	assert.equal(main({ last: ended("update", { kind: "done", changed: false }) }, NEWER), "version");
	// It would end in the same way again.
	assert.equal(main({ last: ended("update", { kind: "notFit", why: "noLocalDb" }) }, NEWER), null);

	// With its words, without them (the world was woken, the launcher was opened anew), and whatever GitHub says.
	const lasts: (JobEnd | null)[] = [null, ended("install", { kind: "broken", stage: "bots" }), ended("llm", { kind: "broken", stage: "llm" }), ended("install", { kind: "done", changed: true })];
	for (const news of [UNKNOWN, LATEST, NEWER]) {
		for (const last of lasts) {
			const setup: Setup = { ...READY, unfinished: true, install: { ...broken, llm: OFFER }, last };
			assert.equal(mainButton(setup, news), "version");
			assert.equal(updateWord(setup), "setup.continue");
			assert.equal(mayUpdate(setup, null, news, null), true);
			assert.equal(mayInstall(setup, null), false);
			assert.equal(installClosed(setup), "setup.installClosed.unfinished");
			assert.equal(mayInstallLlm(setup, null), true);
			assert.ok(last?.kind !== "install" || !offersRepeat(last, setup));
		}
		for (const result of [{ kind: "broken", stage: "replace" }, { kind: "failed", stage: "replace", failure: { kind: "failed", details: null } }] as const) {
			const last = ended("update", result);
			const setup: Setup = { ...READY, unfinished: true, install: broken, last };
			assert.deepEqual([mainButton(setup, news), repeatWord(last, setup)], ["end", "setup.continue"]);
			assert.equal(repeatWord(last, READY), result.kind === "broken" ? "setup.continue" : "setup.repeat");
		}
	}
	assert.equal(updateWord(READY), "setup.update");
	// The launcher does not update this folder: there is no such button.
	assert.equal(main({ unfinished: true, folder: { kind: "own" }, install: broken }), "server");
});

test("the page asks nobody else which button is the main one", () => {
	const text = (file: string) => readFileSync(new URL(`../src/ui/${file}`, import.meta.url), "utf8");
	const page = text("Setup.tsx");
	for (const card of ["end", "server", "version"]) {
		assert.ok(page.includes(`main={main === "${card}"}`), card);
	}
	const looks = `className={\`\${main ? "primary" : "secondary"} action\`}`;
	assert.equal(page.split(looks).length - 1, 1);
	assert.equal(text("Course.tsx").split(looks).length - 1, 1);
	assert.equal(text("SetupUpdate.tsx").split(looks).length - 1, 1);
});

test("the world did not fall asleep: every reason has words, and the work can be asked for again", () => {
	for (const why of ["unknown", "forced", "left", "cancelled", "refused"] as const) {
		const end = endOf(ended("update", { kind: "notAsleep", why }), state(READY));
		assert.equal(end.title, "setup.notBegun.update");
		assert.deepEqual(words(end.lines), [`setup.notAsleep.${why}`]);
		assert.ok(isWordKey(`setup.notAsleep.${why}`));
		assert.equal(end.retry, true);
	}
	assert.equal(endOf(ended("install", { kind: "notAsleep", why: "left" }), state(withStages("bots"))).title, "setup.notBegun.install");
});

test("Home: what the launcher does itself and what is left to the wizard", () => {
	const all = withStages("core", "database", "schema", "bots", "geodata");
	assert.deepEqual(partsOf(all.install.stages), ["core", "database", "bots", "geodata"]);
	assert.deepEqual(partsOf(["schema"]), ["database"]);
	const blocking: Verdict["blocking"] = ["core", "database", "bots"];
	const installs = ["core", "database", "bots", "geodata"];
	for (const clientReady of [false, true]) {
		const client = clientReady ? [] : ["client"];
		assert.deepEqual(helpOf(state(all, { action: "install", blocking, clientReady })), { installs, closed: null, wizard: client });
		// It would, but not now.
		assert.deepEqual(helpOf(state({ ...all, closed: "busy" }, { blocking, clientReady })), { installs: [], closed: "setup.closed.busy", wizard: client });
		assert.deepEqual(helpOf(state({ ...withStages("bots"), closed: "busy" }, { blocking: ["bots"], clientReady })), { installs: [], closed: "setup.closed.busy", wizard: client });
		// The launcher cannot help: the words about the wizard, as before.
		assert.deepEqual(helpOf(state({ ...READY, closed: "busy" }, { blocking: ["database"], clientReady })), { installs: [], closed: null, wizard: ["database", ...client] });
		assert.deepEqual(helpOf(state(null, { blocking, clientReady })), { installs: [], closed: null, wizard: [...blocking, ...client] });
		// A database the plan does not name is not "in place". The game is no part of the server.
		assert.deepEqual(serverBeyondPlan(state(withStages("bots"), { blocking: ["database", "bots"], clientReady })), ["database"]);
		assert.deepEqual(serverBeyondPlan(state(READY, { clientReady })), []);
	}
});

test("what is not ready for playing: the game itself is named the last, and only when it is not ready", () => {
	assert.deepEqual(notReady({ blocking: ["core", "bots"], clientReady: false }), ["core", "bots", "client"]);
	assert.deepEqual(notReady({ blocking: ["core", "bots"], clientReady: true }), ["core", "bots"]);
	assert.deepEqual(notReady({ blocking: [], clientReady: false }), ["client"]);
	assert.deepEqual(notReady({ blocking: [], clientReady: true }), []);
	// The list of the core stays as it is.
	const blocking: Verdict["blocking"] = ["bots"];
	notReady({ blocking, clientReady: false });
	assert.deepEqual(blocking, ["bots"]);
});

test("a world that sleeps or works without the game says so on Home and in the footer", () => {
	// By the text of the pages: they have a DOM and React, which are not here.
	const page = (name: string) => readFileSync(new URL(`../src/ui/${name}.tsx`, import.meta.url), "utf8").replace(/\r\n/g, "\n");
	const home = page("Home");
	assert.match(home, /\{action === "wake" && <p>\{t\("home\.ready"\)\}<\/p>\}\n\s*\{action === "wake" && <GameLacks data=\{data\} \/>\}/);
	assert.match(home, /action === "play" \? <p>\{t\("home\.running"\)\}<\/p> : <GameLacks data=\{data\} \/>/);
	assert.match(home, /t\("home\.blocked", \{ list: names\(notReady\(data\.verdict\)\) \}\)/);
	assert.match(home, /const otherRepairs = repairs\.length > 0 \|\| blocking\.length > 0;/);
	// After the parts of the server and before the remarks.
	assert.match(page("Footer"), /if \(!ready\) \{[^}]*\}[^}]*\}[^}]*\}\n\tif \(!clientReady\) \{\n\t\treturn \{ word: "footer\.noClient", icon: "attention", tone: "attention" \};\n\t\}\n\treturn remarks/);
	for (const language of ["ru", "en"] as const) {
		assert.match(translate(language, "home.noClient", { file: "setup\\00_wizard.bat" }), /setup\\00_wizard\.bat$/);
	}
});

test("the geodata: only what the launcher cannot put in place itself needs words", () => {
	const hint = (geodata: Setup["install"]["geodata"]) => geodataHint({ ...READY.install, geodata });
	assert.deepEqual([null, "zip", "download", "none", "packed", "l2d"].map((one) => hint(one as Setup["install"]["geodata"])), [
		null,
		null,
		null,
		"setup.geodata.none",
		"setup.geodata.packed",
		"setup.geodata.l2d",
	]);
});

test("the channels: the names of three, and who updates the folder", () => {
	assert.deepEqual(["main", "stage", "dev", "feature/x", "constructor"].map(channelWord), [
		"setup.channel.main",
		"setup.channel.stage",
		"setup.channel.dev",
		"setup.channel.other",
		"setup.channel.other",
	]);
	assert.equal(updatedBy(ON_MAIN), "channel");
	assert.equal(updatedBy({ ...ON_MAIN, branch: "feature/x", channel: false }), "wizard");
	assert.equal(updatedBy({ kind: "zip" }), "pick");
	assert.equal(updatedBy({ kind: "own" }), "wizard");
});

test("the kept answer is good for the same folder only", () => {
	assert.deepEqual(newsOf(ON_MAIN, STORED), { kind: "newer", count: 14, at: STORED.at });
	// Updated since, by the launcher or by the wizard.
	assert.deepEqual(newsOf({ ...ON_MAIN, sha: TIP }, STORED), { kind: "latest", count: null, at: STORED.at });
	// Neither: nobody knows.
	assert.deepEqual(newsOf({ ...ON_MAIN, sha: "c".repeat(40) }, STORED), UNKNOWN);
	assert.deepEqual(newsOf({ ...ON_MAIN, branch: "stage" }, STORED), UNKNOWN);
	assert.deepEqual(newsOf({ kind: "zip" }, STORED), UNKNOWN);
	assert.deepEqual(newsOf(null, STORED), UNKNOWN);
	assert.deepEqual(newsOf(ON_MAIN, null), UNKNOWN);
	assert.equal(newsOf(ON_MAIN, { ...STORED, kind: "noBranch", tip: null }).kind, "noBranch");
});

test("only an answer of GitHub is kept, and a spoiled one is no answer", () => {
	const answer = (kind: UpdateAnswer["kind"]): UpdateAnswer => ({ kind, branch: "main", sha: SHA, tip: TIP, count: null, versions: null, details: null });
	assert.deepEqual(toStore(answer("newer"), 5), { at: 5, branch: "main", sha: SHA, tip: TIP, kind: "newer", count: null });
	for (const kind of ["noAnswer", "noGit", "noCurl", "refused", "closed", "versions"] as const) {
		assert.equal(toStore(answer(kind), 5), null, kind);
	}
	assert.equal(toStore({ ...answer("latest"), sha: null }, 5), null);
	assert.deepEqual(readStored(JSON.stringify(STORED)), STORED);
	assert.deepEqual(readStored(JSON.stringify({ ...STORED, count: 0 })), { ...STORED, count: 0 });
	for (const spoiled of [null, "", "{", "null", "7", "[]", "{}", JSON.stringify({ ...STORED, at: "now" }), JSON.stringify({ ...STORED, kind: "noAnswer" }), JSON.stringify({ ...STORED, sha: 1 })]) {
		assert.equal(readStored(spoiled), null, String(spoiled));
	}
});

test("GitHub is asked at the start: switched on, a folder it updates, six hours after the last try", () => {
	const tried = 1_000_000;
	const now = tried + CHECK_PAUSE_MS;
	assert.equal(CHECK_PAUSE_MS, 21_600_000);
	assert.equal(dueCheck(true, ON_MAIN, null, now), true);
	assert.equal(dueCheck(true, ON_MAIN, tried, now), true);
	assert.equal(dueCheck(true, ON_MAIN, tried, now - 1), false);
	assert.equal(dueCheck(false, ON_MAIN, null, now), false);
	assert.equal(dueCheck(false, ON_MAIN, tried, now), false);
	assert.equal(dueCheck(true, ZIP, null, now), true);
	assert.equal(dueCheck(true, ZIP, tried, now - 1), false);
	assert.equal(dueCheck(false, ZIP, null, now), false);
	assert.equal(dueCheck(true, { kind: "own" }, null, now), false);
	assert.equal(dueCheck(true, { ...ON_MAIN, channel: false }, null, now), false);
	assert.equal(dueCheck(true, null, null, now), false);
	// The clock was put back: the kept time says nothing.
	assert.equal(dueCheck(true, ON_MAIN, tried, tried - 1), true);
	// Zero is a time too.
	assert.equal(dueCheck(true, ON_MAIN, 0, 1), false);
});

test("a try without an answer counts and does not lose the last answer", () => {
	for (const kind of ["latest", "newer", "noBranch", "noAnswer", "noGit", "versions", "noCurl", "refused"] as const) {
		assert.equal(wasTried(kind), true, kind);
	}
	// Nobody was asked.
	assert.equal(wasTried("closed"), false);
	assert.deepEqual([null, "", "x", "-5", "1.5", "0", "1782000000000"].map(readTried), [null, null, null, null, null, 0, 1_782_000_000_000]);
	// The time and the answer are kept apart: an answer is written over only by an answer.
	const hook = readFileSync(new URL("../src/ui/SetupUpdate.tsx", import.meta.url), "utf8");
	assert.match(hook, /if \(wasTried\(answer\.kind\)\) \{\s*saveTried\(archive, now\);\s*\}\s*const next = toStore\(answer, now\);\s*if \(next\) \{\s*saveAnswer\(next\);/);
	assert.match(hook, /dueCheck\(enabled, folder, lastTried\(archive\), Date\.now\(\)\)/);
});

/** The numbers of "main" and "stage", as they are kept. */
const channels = (main: string | null, stage: string | null): Stored => ({ at: 5, kind: "versions", main, stage });
const OWN = "2026.12.24.2";

test("the numbers of the project: their order, and what is none", () => {
	const order = ["2025.12.31.999", "2026.12.24", "2026.12.24.2", "2026.12.24.10", "2026.12.25", "2027.01.01"];
	for (const [at, version] of order.entries()) {
		assert.deepEqual(order.map((other) => Math.sign(compareProjects(version, other)!)), order.map((_, other) => Math.sign(at - other)), version);
	}
	// The first of the day has no suffix, and is read with it.
	assert.equal(compareProjects("2026.12.24", "2026.12.24.1"), 0);
	assert.ok(isProjectVersion("2028.02.29"));
	for (const wrong of ["", "2026.12", "2026.1.24", "2026.13.01", "2026.00.01", "2026.12.00", "2026.11.31", "2026.02.29", "0000.12.24", "2026.12.24.0", "2026.12.24.02", "2026.12.24.1000", "2026.12.24.2.3", "2026.12.24 ", "2026.12.24\n", "v2026.12.24", "<b>2026.12.24</b>", null, 7]) {
		assert.equal(isProjectVersion(wrong), false, String(wrong));
	}
	assert.equal(compareProjects("2026.12.24", "junk"), null);
	assert.equal(compareProjects("junk", "2026.12.24"), null);
});

test("an archive: its number against the one of the channel", () => {
	const news = (stored: Stored | null, own: string | null = OWN, channel: "main" | "stage" = "main") => newsOf(ZIP, stored, { own, channel });
	assert.deepEqual(news(channels("2026.12.24.10", null)), { kind: "newer", version: "2026.12.24.10", own: OWN, at: 5 });
	assert.deepEqual(news(channels(OWN, "2026.12.29")), { kind: "latest", count: null, at: 5 });
	assert.deepEqual(news(channels("2026.12.24", "2026.12.29")), { kind: "older", version: "2026.12.24", own: OWN, at: 5 });
	assert.equal(news(channels("2026.12.24", "2026.12.29"), OWN, "stage").kind, "newer");
	// This channel has no number, though the other one has; nobody was asked; the own number cannot be read.
	for (const nothing of [news(channels(null, "2026.12.29")), news(null), news(channels("2026.12.29", null), null), news(channels("2026.12.29", null), "0.1.0"), newsOf(ZIP, channels("2026.12.29", null))]) {
		assert.deepEqual(nothing, UNKNOWN);
	}
	// After the first update it is a folder on a channel, and the answer about the archive says nothing of it; and the other way round.
	assert.deepEqual(newsOf(ON_MAIN, channels("2026.12.29", "2026.12.29"), { own: OWN, channel: "main" }), UNKNOWN);
	assert.deepEqual(news(STORED), UNKNOWN);
	assert.deepEqual(newsOf({ kind: "own" }, channels("2026.12.29", null), { own: OWN, channel: "main" }), UNKNOWN);
});

test("an archive: until the player picks a channel, the launcher itself tells which number is news, and picks nothing", () => {
	assert.deepEqual(["0.1.0", "0.2.0-beta.1", "junk"].map(likelyChannel), ["main", "stage", "main"]);
	const hook = readFileSync(new URL("../src/ui/SetupUpdate.tsx", import.meta.url), "utf8");
	assert.ok(hook.includes("channel: picked ?? likelyChannel(data.version)"));
	assert.ok(hook.includes("useState<Channel | null>(null)"));
	assert.equal(hook.split("setPicked").length - 1, 2);
	assert.ok(hook.includes("pick: setPicked"));
});

test("an archive: the numbers of both channels are kept, and nothing that is no number", () => {
	const answer: UpdateAnswer = { kind: "versions", branch: null, sha: null, tip: null, count: null, versions: { main: "2026.12.24", stage: null }, details: null };
	assert.deepEqual(toStore(answer, 5), channels("2026.12.24", null));
	for (const stored of [channels("2026.12.24", null), channels(null, null)]) {
		assert.deepEqual(readStored(JSON.stringify(stored)), stored);
	}
	for (const spoiled of [{ at: 5, kind: "versions" }, { ...channels(null, null), at: "now" }, channels("https://example.com", null), channels(null, "2026.13.01")]) {
		assert.equal(readStored(JSON.stringify(spoiled)), null, JSON.stringify(spoiled));
	}
	kept.clear();
	assert.deepEqual([lastTried(true), lastTried(false)], [null, null]);
	saveTried(true, 7);
	// The first update has made it a folder on a channel: that one was not asked about yet.
	assert.deepEqual([lastTried(true), lastTried(false)], [7, null]);
	saveTried(false, 0);
	assert.deepEqual([lastTried(true), lastTried(false)], [7, 0]);
});

test("an archive: Update never goes back, and what broke off goes on whatever the numbers say", () => {
	const older: News = { kind: "older", version: "2026.12.24", own: OWN, at: 5 };
	const newer: News = { ...older, kind: "newer" };
	const all = [older, LATEST, newer, UNKNOWN];
	const zip = { ...READY, folder: ZIP };
	const half = { ...zip, unfinished: true };
	assert.deepEqual(all.map((news) => mayUpdate(zip, null, news, "main")), [false, true, true, true]);
	assert.deepEqual(all.map((news) => mayUpdate(half, null, news, "main")), [true, true, true, true]);
	for (const setup of [zip, half]) {
		assert.deepEqual(all.map((news) => mayUpdate(setup, null, news, null)), [false, false, false, false]);
	}
	assert.deepEqual(all.map((news) => mayRepeat("update", zip, null, "main", news)), [false, true, true, true]);
	assert.deepEqual(all.map((news) => mayRepeat("update", half, null, "main", news)), [true, true, true, true]);
	assert.deepEqual(all.map((news) => mainButton(zip, news)), [null, "version", "version", "version"]);
	assert.deepEqual(all.map((news) => mainButton(half, news)), ["version", "version", "version", "version"]);
	assert.deepEqual(all.map((news) => offersUpdate(zip, news)), [false, false, true, false]);
	assert.equal(offersUpdate({ ...zip, job: JOB }, newer), false);
	const broken = ended("update", { kind: "broken", stage: "download" });
	assert.deepEqual(all.map((news) => repeatClosed(broken, zip, "main", news)), ["setup.repeat.older", null, null, null]);
	assert.deepEqual(all.map((news) => repeatClosed(broken, half, "main", news)), [null, null, null, null]);
	assert.equal(repeatClosed(broken, zip, null, older), "setup.repeat.pick");
	// Of a folder on a channel nothing has changed.
	assert.deepEqual(all.map((news) => mayRepeat("update", READY, null, null, news)), [true, true, true, true]);
});

test("Update: open for news and for what broke off, closed for the latest version", () => {
	const may = (setup: Partial<Setup>, news: News, picked: "main" | null = null) => mayUpdate({ ...READY, ...setup }, null, news, picked);
	assert.equal(may({}, NEWER), true);
	assert.equal(may({}, LATEST), false);
	assert.equal(may({ unfinished: true }, LATEST), true);
	// Without Git or without an answer the step looks for itself.
	assert.equal(may({}, UNKNOWN), true);
	assert.equal(may({}, { ...LATEST, kind: "noBranch" }), false);
	assert.equal(may({ folder: { kind: "zip" } }, UNKNOWN), false);
	assert.equal(may({ folder: { kind: "zip" } }, UNKNOWN, "main"), true);
	assert.equal(may({ folder: { kind: "own" }, unfinished: true }, NEWER), false);
	assert.equal(may({ closed: "world" }, NEWER), false);
	assert.equal(may({ job: JOB }, NEWER), false);
	assert.equal(mayUpdate(READY, "wake", NEWER, null), false);
});

test("Install and Repeat", () => {
	assert.equal(mayInstall(withStages("bots"), null), true);
	assert.equal(mayInstall(withStages("bots"), "install"), false);
	assert.equal(mayInstall({ ...withStages("bots"), closed: "busy" }, null), false);
	assert.equal(mayInstall(READY, null), false);
	// An update that fell after the files were replaced: GitHub says "the latest", and it is to be repeated all the same.
	assert.equal(mayRepeat("update", { ...READY, folder: { ...ON_MAIN, sha: TIP } }, null, null), true);
	assert.equal(mayRepeat("update", { ...READY, folder: { kind: "zip" } }, null, null), false);
	assert.equal(mayRepeat("install", withStages("bots"), null, null), true);
});

test("what goes to the core: the channel only for an archive, the consent as it was given", () => {
	const full = offers(withStages("bots"));
	assert.deepEqual(orderOf("install", full, "stage", true, takes(true)), { kind: "install", sleep: true, llm: true, client: false, voice: false, population: null });
	assert.deepEqual(orderOf("install", full, "stage", false, takes(false)), { kind: "install", sleep: false, llm: false, client: false, voice: false, population: null });
	// There is nothing to add.
	assert.deepEqual(orderOf("install", READY, "stage", true, takes(true)), { kind: "install", sleep: true, llm: false, client: false, voice: false, population: null });
	assert.deepEqual(orderOf("llm", full, "stage", true, takes(true)), { kind: "installLlm", client: false, voice: false });
	assert.deepEqual(orderOf("update", READY, "stage", false, takes(true)), { kind: "update", sleep: false, channel: null });
	assert.deepEqual(orderOf("update", { ...READY, folder: { kind: "zip" } }, "stage", false, takes(true)), { kind: "update", sleep: false, channel: "stage" });
});

test("the question about the sleep names what comes after it", () => {
	assert.equal(consentOf("update", READY).title, "setup.ask.update");
	assert.equal(consentOf("install", withStages("bots")).title, "setup.ask.rebuild");
	assert.deepEqual(consentOf("install", withStages("core", "bots")), {
		title: "setup.ask.install",
		go: "setup.ask.install.go",
		lines: ["setup.ask.saved", "setup.ask.after"],
	});
	for (const kind of ["install", "update"] as const) {
		const { title, go } = consentOf(kind, withStages("bots"));
		assert.ok(isWordKey(title) && isWordKey(go));
	}
});

test("the model beside the game: nothing of the server is said to be at work", () => {
	const beside: Setup = { ...offers(READY), closed: "busy", job: { ...JOB, kind: "install", background: true, asidePercent: 7 } };
	assert.equal(serverJob(beside), null);
	assert.equal(serverJob({ ...READY, job: JOB }), JOB);
	assert.deepEqual([serverJob(READY), serverJob(null), serverJob(undefined)], [null, null, null]);
	// Another work waits for it all the same.
	assert.equal(mayInstall({ ...beside, install: withStages("bots").install }, null), false);
	assert.equal(offersUpdate(beside, NEWER), false);
	// Every page asks by it: a job looked at past it would close the game for the time of the download.
	for (const page of ["Home", "Footer", "CloseQuestion", "StopDatabase"]) {
		const text = readFileSync(new URL(`../src/ui/${page}.tsx`, import.meta.url), "utf8");
		assert.match(text, /serverJob\(/, page);
		assert.doesNotMatch(text, /setup\??\.job/, page);
	}
});

test("the model alone does not ask for the sleep of the world, only for its turn", () => {
	const plan = offers(READY);
	assert.equal(mayInstallLlm(plan, null), true);
	assert.equal(mayInstallLlm(READY, null), false);
	assert.equal(mayInstallLlm(plan, "wake"), false);
	assert.equal(mayInstallLlm({ ...plan, job: JOB }, null), false);
	for (const closed of ["world", "unknown"] as const) {
		assert.equal(mayInstallLlm({ ...plan, closed }, null), true, closed);
		assert.deepEqual([closedFor("llm", { ...plan, closed }), closedFor("install", { ...plan, closed })], [null, `setup.closed.${closed}`]);
	}
	for (const closed of ["busy", "llmElsewhere"] as const) {
		assert.equal(mayInstallLlm({ ...plan, closed }, null), false);
		assert.equal(closedFor("llm", { ...plan, closed }), `setup.closed.${closed}`);
	}
	assert.equal(closedFor("install", plan), null);
});

test("step 08 of somebody else closes the installation and the update too", () => {
	const elsewhere: Setup = { ...offers(withStages("bots")), closed: "llmElsewhere" };
	assert.equal(mayInstall(elsewhere, null), false);
	assert.equal(mayUpdate({ ...elsewhere, unfinished: true }, null, NEWER, null), false);
	assert.equal(offersUpdate({ ...READY, closed: "llmElsewhere" }, NEWER), false);
	assert.equal(installClosed(elsewhere), "setup.closed.llmElsewhere");
});

test("the server came out and the model did not: it is said so, and only the model is repeated", () => {
	const failure: StepFailure = { kind: "failed", details: "SETUP 08 FAILED: own words" };
	const last = ended("install", { kind: "failed", stage: "llm", failure }, "core", "llm");
	const end = endOf(last, state(offers(READY), { action: "wake" }));
	assert.deepEqual([end.title, end.tone, end.details, end.retry], ["setup.unfinished.llm", "attention", failure.details, true]);
	assert.deepEqual(words(end.lines), ["setup.failed.llmServer", "llm.can.play", "setup.failed.llmWithout", "setup.failed.llmGoesOn"]);
	assert.equal(repeatOf(last, offers(READY)), "llm");
	assert.equal(mayRepeat(repeatOf(last, offers(READY)), offers(READY), null, null), true);
	const unready = endOf(last, state(offers(READY), { clientReady: false, action: "wake" }));
	assert.deepEqual(words(unready.lines), ["setup.failed.llmServer", "llm.can.wake", "setup.failed.llmWithout", "setup.failed.llmGoesOn", "setup.left.client"]);
	// The server was spoiled meanwhile: nothing is said of it.
	assert.deepEqual(words(endOf(last, state(offers(withStages("bots")), { ready: false, action: "install" })).lines), ["setup.failed.llmWithout", "setup.failed.llmGoesOn"]);
	// The files of the model are here, only its test did not go well.
	const tried = state(offers(READY), { action: "wake" });
	assert.deepEqual(words(endOf(last, { ...tried, llm: { installed: true, on: true, locked: null } }).lines).slice(2), ["setup.failed.llmHere", "setup.failed.llmGoesOn"]);
	// Alone it promises nothing of a server that may not be here.
	const alone = ended("llm", { kind: "failed", stage: "llm", failure: { kind: "busy", details: null } }, "llm");
	assert.deepEqual(words(endOf(alone, state(offers(READY))).lines), ["setup.failed.busy", "setup.failed.llmWithout", "setup.failed.llmGoesOn"]);
	assert.equal(repeatOf(alone, offers(READY)), "llm");
	// It has come meanwhile, by the wizard.
	assert.equal(endOf(alone, state(READY)).retry, false);
	// A failure of the server is repeated whole.
	const server = ended("install", { kind: "failed", stage: "bots", failure }, "bots", "llm");
	assert.deepEqual([repeatOf(server, offers(withStages("bots"))), endOf(server, state(offers(withStages("bots")))).title], ["install", "setup.unfinished.install"]);
});

test("the work that broke off while the launcher was closed: what is left can be gone on with", () => {
	const broken = (kind: JobKind, stage: StageId, ...ids: StageId[]) => ended(kind, { kind: "broken", stage }, ...ids);
	const install = broken("install", "schema", "core");
	const left = withStages("schema", "bots");
	assert.deepEqual(endOf(install, state(left)), {
		title: "setup.interrupted.install",
		tone: "attention",
		lines: [{ word: "setup.interrupted.goesOn", tone: "attention" }],
		stage: null,
		details: null,
		retry: true,
	});
	assert.deepEqual([repeatOf(install, left), mayRepeat("install", left, null, null), repeatClosed(install, left, null)], ["install", true, null]);
	// The model that was wanted then is ordered again: the tick is kept.
	assert.deepEqual(orderOf(repeatOf(install, left), offers(left), null, false, takes(true)), { kind: "install", sleep: false, llm: true, client: false, voice: false, population: null });
	// A plan that cannot be done here is explained by the card "Server".
	assert.equal(endOf(install, state(shut("path"))).retry, false);
	const busy: Setup = { ...left, closed: "busy" };
	assert.deepEqual([mayRepeat("install", busy, null, null), repeatClosed(install, busy, null)], [false, "setup.closed.busy"]);

	// The server is in place: only the model is gone on with.
	const llm = broken("install", "llm", "core", "llm");
	const end = endOf(llm, state(offers(READY), { action: "wake" }));
	assert.deepEqual([end.title, end.tone, end.details, end.retry], ["setup.interrupted.llm", "attention", null, true]);
	assert.deepEqual(words(end.lines), ["setup.failed.llmServer", "llm.can.play", "setup.interrupted.goesOn", "setup.failed.llmWithout", "setup.interrupted.llmGoesOn"]);
	assert.deepEqual([repeatOf(llm, offers(READY)), mayRepeat("llm", offers(READY), null, null)], ["llm", true]);
	const alone = endOf(broken("llm", "llm", "llm"), state(offers(READY)));
	assert.deepEqual([alone.title, words(alone.lines)], ["setup.interrupted.llm", ["setup.interrupted.goesOn", "setup.failed.llmWithout", "setup.interrupted.llmGoesOn"]]);

	// An update goes from its beginning: nothing is said of what is not done again.
	const update = broken("update", "replace", "download");
	const again = endOf(update, state(READY));
	assert.deepEqual([again.title, words(again.lines), again.retry], ["setup.interrupted.update", ["setup.interrupted.again"], true]);
	assert.deepEqual(words(endOf(update, state({ ...READY, unfinished: true })).lines), ["setup.interrupted.again", "setup.interrupted.filesFirst"]);
	assert.equal(mayRepeat("update", READY, null, null), true);
	// The channel of an archive was known to the launcher that is closed: it is asked for, and it is said so.
	const zip: Setup = { ...READY, folder: { kind: "zip" } };
	assert.deepEqual([mayRepeat("update", zip, null, null), repeatClosed(update, zip, null)], [false, "setup.repeat.pick"]);
	assert.deepEqual([mayRepeat("update", zip, null, "stage"), repeatClosed(update, zip, "stage")], [true, null]);
	assert.equal(repeatClosed(update, { ...zip, closed: "busy" }, null), "setup.closed.busy");
	assert.equal(repeatClosed(install, { ...zip, install: left.install }, null), null);
	const page = readFileSync(new URL("../src/ui/Course.tsx", import.meta.url), "utf8");
	assert.match(page, /t\(repeatWord\(last, setup\)\)/);
});

test("a step of somebody else is not called an update: it may be an installation", () => {
	const updating = { world: "updating" } as const;
	assert.equal(worldWord(state({ ...READY, closed: "busy" }, updating)), "world.step");
	assert.equal(worldWord(state({ ...READY, closed: "busy", job: JOB }, updating)), "world.updating");
	assert.equal(worldWord(state(READY, { world: "blocked" })), "world.blocked");
});

test("the first stage did not download its file: it is said so, and nothing of the game or of the maps", () => {
	const failed = (stage: StageId, details: string) => words(endOf(ended("install", { kind: "failed", stage, failure: { kind: "failed", details } }, stage), state(withStages(stage))).lines);
	assert.deepEqual(failed("core", "SETUP 01 FAILED: cannot download jdk.zip: the remote name could not be resolved."), ["setup.failed.stage", "client.reason.net", "setup.failed.goesOn"]);
	for (const details of ["SETUP 01 FAILED: not enough space on the disk", "SETUP 01 FAILED: the server runs", "SETUP 01 FAILED: no source gave the file"]) {
		assert.deepEqual(failed("core", details), ["setup.failed.stage", "setup.failed.goesOn"], details);
	}
	assert.deepEqual(failed("bots", "SETUP 09 FAILED: cannot download x"), ["setup.failed.stage", "setup.failed.goesOn"]);
});

test("the model is in its place: it works from the next start of the world, or it is switched off", () => {
	const done = { kind: "done", changed: true } as const;
	const alone = endOf(ended("llm", { kind: "done", changed: false }, "llm"), state(READY));
	assert.deepEqual([alone.title, alone.tone, words(alone.lines)], ["setup.done.llm", "ok", ["llm.wakes"]]);
	assert.deepEqual(words(endOf(ended("llm", done, "llm"), state(READY, {}, false)).lines), ["setup.left.llmOff"]);
	const both = endOf(ended("install", done, "core", "llm"), state(READY));
	assert.deepEqual([both.title, words(both.lines)], ["setup.done.install", ["llm.wakes"]]);
	assert.deepEqual(words(endOf(ended("install", done, "core", "llm"), state(READY, {}, false)).lines), ["setup.left.llmOff"]);
	// Beside a world that is awake: it does not work in it yet, and a restart is not enough. The voice waits for no start.
	const more = ended("install", done, "core", "llm", "voice");
	for (const world of ["running", "loginStopped", "databaseLost", "starting", "restarting", "occupied", "unknown"] as const) {
		assert.deepEqual(words(endOf(more, state(READY, { world })).lines), ["setup.done.llmNext", "setup.done.voiceNext"], world);
	}
	for (const world of ["ready", "playable", "stopping", "gameStopped", "databaseStopped", "blocked"] as const) {
		assert.deepEqual(words(endOf(more, state(READY, { world })).lines), ["llm.wakes", "setup.done.voiceWakes"], world);
	}
	// Without its stage nothing is said of a model that was here before.
	assert.deepEqual(endOf(ended("install", done, "core"), state(READY, {}, false)).lines, []);
});

test("the news on Home: a new version for a folder the launcher updates, and not in the middle of the work", () => {
	assert.equal(offersUpdate(READY, NEWER), true);
	assert.equal(offersUpdate(READY, LATEST), false);
	assert.equal(offersUpdate({ ...READY, job: JOB }, NEWER), false);
	assert.equal(offersUpdate({ ...READY, folder: { kind: "own" } }, NEWER), false);
	assert.equal(offersUpdate(null, NEWER), false);
});

test("before the window closes: what happens to the work without the launcher", () => {
	const running = (...before: StageId[]): StageView[] => [...views(...before), { id: "bots", state: "running", seconds: 1 }];
	const waiting: StageView = { id: "geodata", state: "waiting", seconds: null };
	const at = (kind: JobKind, phase: PhaseId, stages = [...running("core"), waiting]) => closingJob({ kind, now: { phase, bytes: null, total: null, slow: false }, stages });
	assert.deepEqual(at("install", "build"), { title: "close.install.title", text: ["close.install.goes"] });
	// Nothing is left to begin after the last stage: nobody has to come back for it.
	assert.deepEqual(at("install", "compile", running("core")).text, ["close.install.last"]);
	assert.deepEqual(at("update", "compile", running("replace")).text, ["close.update.goes"]);
	for (const language of ["ru", "en"] as const) {
		assert.ok(translate(language, "close.install.goes").includes(translate(language, "setup.continue")), language);
	}
	assert.deepEqual(at("update", "asleep"), { title: "close.update.title", text: ["close.update.asleep", "close.stopping.followed"] });
	assert.deepEqual(at("update", "compile"), { title: "close.update.title", text: ["close.update.goes"] });
	assert.deepEqual(at("install", "asleep").text[0], "close.install.asleep");
	// The look comes before the sleep: the world is not touched yet.
	assert.deepEqual(at("update", "look"), { title: "close.update.title", text: ["close.update.look"] });
	// To put the world to sleep and to close is not offered in the middle of the work.
	const question = readFileSync(new URL("../src/ui/CloseQuestion.tsx", import.meta.url), "utf8");
	assert.match(question, /sleeps = !serverJob\(state\?\.setup\) && offersSleep/);
});

test("every stage, state and phase of the core has words", () => {
	// By hand: a word that is made of a name is seen neither by tsc nor by the test of the unused words.
	const stages: Record<StageId, true> = { look: true, asleep: true, download: true, replace: true, core: true, database: true, schema: true, bots: true, geodata: true, geodataGet: true, llm: true, client: true, voice: true, population: true };
	const states: Record<StageView["state"], true> = { waiting: true, running: true, done: true, skipped: true, failed: true };
	const phases: Record<PhaseId, true> = {
		look: true,
		asleep: true,
		checks: true,
		git: true,
		java: true,
		ant: true,
		mobius: true,
		build: true,
		dbDownload: true,
		dbUnpack: true,
		dbMake: true,
		unpackServer: true,
		dbRoot: true,
		dbImport: true,
		sources: true,
		hooks: true,
		compile: true,
		deploy: true,
		rules: true,
		geodata: true,
		fetch: true,
		snapshot: true,
		check: true,
		llmCard: true,
		llmEngine: true,
		llmLibraries: true,
		llmModel: true,
		llmTest: true,
		geoDownload: true,
		geoUnpack: true,
		geoInstall: true,
		clientDownload: true,
		clientUnpack: true,
		clientPlace: true,
		clientFiles: true,
		voiceEngine: true,
		voiceSpeech: true,
		voiceVoices: true,
		population: true,
	};
	const names = (start: string) => Object.keys({ ...setupRu, ...voiceRu, ...populationRu }).filter((key) => key.startsWith(start)).map((key) => key.slice(start.length)).sort();
	assert.deepEqual(names("setup.stage."), Object.keys(stages).sort());
	assert.deepEqual(names("setup.state."), Object.keys(states).sort());
	assert.deepEqual(names("setup.phase."), Object.keys(phases).sort());
	assert.deepEqual(names("setup.closed."), ["busy", "clientElsewhere", "llmElsewhere", "oldLauncher", "ownFolder", "unknown", "voiceElsewhere", "world"]);
	assert.deepEqual(names("setup.installClosed."), ["noStep", "path", "unfinished"]);
	assert.deepEqual(names("setup.notFit."), ["noLocalDb", "oldLauncher", "older", "unknown"]);
	assert.deepEqual(Object.keys(setupEn).sort(), Object.keys(setupRu).sort());
});

test("the model is got on Intelligence, not in the wizard", () => {
	for (const language of ["ru", "en"] as const) {
		const tab = translate(language, "mind.tab.local");
		for (const key of ["setup.left.llm", "setup.left.llmOff", "setup.failed.llmHere", "remark.llm", "diag.fixLocalAi", "service.llmOff", "llm.later"] as const) {
			assert.ok(translate(language, key).includes(`→ ${tab}`), `${language} ${key}`);
		}
		for (const key of ["setup.left.llm", "remark.llm", "diag.fixLocalAi"] as const) {
			assert.doesNotMatch(translate(language, key), /мастер|wizard|\{file\}/i, key);
		}
		// But for a project whose step the launcher does not know: there the wizard is named, with its step.
		for (const key of ["setup.left.llmWizard", "remark.llmWizard", "llm.absent"] as const) {
			assert.ok(translate(language, key).includes(translate(language, "step.llm")) && /мастер|wizard/.test(translate(language, key)), `${language} ${key}`);
		}
	}
});

test("the words are for a beginner", () => {
	for (const [key, text] of Object.entries({ ...setupRu, ...llmRu, ...clientRu })) {
		assert.doesNotMatch(text, /репозитор|коммит|ветк|cuda|vulkan|llama/i, key);
	}
	for (const [key, text] of Object.entries({ ...setupEn, ...llmEn, ...clientEn })) {
		assert.doesNotMatch(text, /repositor|commit|branch|cuda|vulkan|llama/i, key);
	}
});
