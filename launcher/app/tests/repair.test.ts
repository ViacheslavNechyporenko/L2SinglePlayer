import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { JobEnd, JobKind, ProjectState, RepairKind, RepairOffer, Repairs, RepairWork, Setup, StageId, StageView, StepFailure, World } from "../src/project.ts";

// The words import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { copyParts, isRepair, mayBegin, orderOfRow, phaseWord, questionOfRepair, rowsOf, stageWord, wayOf, workOf } = await import("../src/repair.ts");
const { closingJob, endOf, installClosed, jobTitle, lastSetup, mainButton, mayRepeat, mayUpdate, offersRepeat, repeatClosed, repeatWord, updateClosed, worldWord } = await import("../src/setup.ts");
const { buttonOf, startsJob } = await import("../src/button.ts");
const { closingWords } = await import("../src/closing.ts");
const { isWordKey, translate } = await import("../src/i18n/index.ts");
const { repairRu } = await import("../src/i18n/repairRu.ts");
const { repairEn } = await import("../src/i18n/repairEn.ts");
const { SETUP_DEMOS, SETUP_READY, demoRepair } = await import("../src/demoSetup.ts");

const KINDS: RepairKind[] = ["access", "reset", "return", "rebuild"];
const WORKS: RepairWork[] = [...KINDS, "rebuildFresh"];
const CLOSED: NonNullable<RepairOffer["closed"]>[] = ["unfinished", "strange", "halfWorld", "notInstalled", "system", "noData", "accessFirst", "copyBroken", "copyHalf", "copyMariadb", "copyCore", "copyNewer", "path", "noStep"];
const READY = SETUP_READY;
const REPAIRS = READY.repair;
const HALF = SETUP_DEMOS.repairHalf!.setup.repair;
const FAILURE: StepFailure = { kind: "failed", details: "SETUP 35 FAILED: x" };

const withRepair = (changes: Partial<Repairs>): Setup => ({ ...READY, repair: { ...REPAIRS, ...changes } });
const stagesOf = (...rows: [StageId, StageView["state"]][]): StageView[] => rows.map(([id, state]) => ({ id, state, seconds: null }));
const ended = (kind: JobKind, result: JobEnd["result"], stages: StageView[] = []): JobEnd => ({ kind, result, stages, seconds: 1 });
const failed = (stage: StageId, failure = FAILURE): JobEnd["result"] => ({ kind: "failed", stage, failure });
const seen = (setup: Setup, clientReady = true) => ({ setup, verdict: { clientReady } as ProjectState["verdict"], llm: null });
const rows = (repair: Repairs) => Object.fromEntries(rowsOf(repair, "2026.12.28").map((row) => [row.work, row]));

test("four rows, each says what it does, how long it takes and what its button is", () => {
	const all = rowsOf(REPAIRS, "2026.12.28");
	assert.deepEqual(all.map(({ work, press, button }) => [work, press, button]), [
		["access", "begin", "repair.access.go"],
		["reset", "ask", "repair.reset.go"],
		["return", "ask", "repair.return.go"],
		["rebuild", "begin", "repair.rebuild.go"],
	]);
	for (const { about, time, title, second, work } of all) {
		assert.ok([title, ...about, time!.word].every(isWordKey), work);
		assert.equal(second, null);
	}
	assert.deepEqual(rows(REPAIRS).access!.time, { word: "repair.time", minutes: 3 });
	// Without a copy there is nothing to bring back, and nothing is said of it.
	assert.deepEqual(rowsOf({ ...REPAIRS, return: null, copy: null }, null).map(({ work }) => work), ["access", "reset", "rebuild"]);
});

test("a copy of another version of the project says so, a copy that does not fit is closed with its reason", () => {
	assert.deepEqual(rows(REPAIRS).return!.about, ["repair.return.about", "repair.return.version"]);
	assert.equal(rows(REPAIRS).return!.version, "2026.12.20");
	assert.deepEqual(rowsOf(REPAIRS, "2026.12.20")[2]!.about, ["repair.return.about"]);
	assert.deepEqual(rows({ ...REPAIRS, copy: { ...REPAIRS.copy!, version: null } }).return!.about, ["repair.return.about"]);
	const row = rows({ ...REPAIRS, return: { ...REPAIRS.return!, closed: "copyCore" } }).return!;
	assert.equal(row.closed, "repair.closed.copyCore");
	assert.equal(mayBegin({ kind: "open" }, null, row.closed), false);
});

test("a copy whose database was not filled to the end: where its files are, and the page puts the folder into the words", () => {
	const { repair } = SETUP_DEMOS.repairHalfCopy!.setup;
	assert.equal(rows(repair).return!.closed, "repair.closed.copyHalf");
	for (const language of ["ru", "en"] as const) {
		assert.match(translate(language, "repair.closed.copyHalf", { folder: repair.copyFolder }), /backup\\reset_20261228_101500\.$/);
	}
	assert.match(readFileSync(new URL("../src/ui/Repair.tsx", import.meta.url), "utf8"), /t\(closed, \{[^}]*folder: setup\.repair\.copyFolder/);
	// In the middle of a new world the way back is closed, and the new one goes on.
	const half = rows({ ...HALF, return: { ...HALF.return!, closed: "copyHalf" } });
	assert.deepEqual([half.return!.closed, half.reset!.closed, half.reset!.button], ["repair.closed.copyHalf", null, "setup.continue"]);
});

test("every reason has words, and only its own work is closed by it", () => {
	for (const closed of CLOSED) {
		const word = `repair.closed.${closed}`;
		assert.ok(isWordKey(word), word);
		const all = rows({ ...REPAIRS, reset: { ...REPAIRS.reset, closed } });
		assert.equal(all.reset!.closed, word);
		assert.equal(all.rebuild!.closed, null);
	}
});

test("a database that is a service of Windows: the step of the wizard in its window", () => {
	const row = rows({ ...REPAIRS, access: { ...REPAIRS.access, closed: "system" } }).access!;
	assert.deepEqual([row.press, row.closed, row.time, row.button], ["window", null, null, "repair.access.window"]);
	assert.deepEqual(row.about, ["repair.access.system", "repair.access.after"]);
	assert.deepEqual(orderOfRow(row), { kind: "databaseWindow", window: "access" });
	assert.deepEqual(orderOfRow(rows(REPAIRS).access!), { kind: "repair", work: "access" });
});

test("the source files anew: longer, said so, and offered beside a build that failed", () => {
	const row = (changes: Partial<Repairs>) => rows({ ...REPAIRS, ...changes }).rebuild!;
	assert.deepEqual([row({}).about, row({}).time!.word], [["repair.rebuild.about"], "repair.time"]);
	const anew = row({ rebuild: { stages: ["coreFresh", "bots"], seconds: 309, closed: null }, buildFailed: true });
	assert.deepEqual(anew.about, ["repair.rebuild.about", "repair.rebuild.download"]);
	assert.deepEqual(anew.time, { word: "repair.timeNet", minutes: 6 });
	assert.equal(anew.second, null, "the button does it already");
	assert.deepEqual(row({ buildFailed: true }).second, { button: "repair.rebuild.fresh", work: "rebuildFresh" });
	assert.equal(row({ buildFailed: true, rebuildFresh: { ...REPAIRS.rebuildFresh, closed: "noStep" } }).second, null);
});

test("a rebuild after which the world of the copy cannot come back says so at the button that does it", () => {
	const warning = (changes: Partial<Repairs>) => rows({ ...REPAIRS, ...changes }).rebuild!.warning;
	assert.equal(warning({}), null);
	assert.equal(warning({ rebuildLosesCopy: true, freshLosesCopy: true }), "repair.rebuild.version");
	// The second button is there only after a build that failed.
	assert.equal(warning({ freshLosesCopy: true }), null);
	assert.equal(warning({ freshLosesCopy: true, buildFailed: true }), "repair.rebuild.fresh.version");
	assert.equal(warning({ rebuildLosesCopy: true, rebuild: { ...REPAIRS.rebuild, closed: "path" } }), null);
	for (const words of [repairRu, repairEn]) {
		assert.ok(words["repair.rebuild.fresh.version"].includes(words["repair.rebuild.fresh"]), "it names the button");
	}
	assert.ok(rowsOf(REPAIRS, null).every(({ warning }) => warning === null));
});

test("a work that is not done to its end goes on without a question", () => {
	const reset = rows(HALF);
	assert.deepEqual([reset.reset!.press, reset.reset!.button, reset.reset!.about], ["begin", "setup.continue", ["repair.half"]]);
	assert.deepEqual([reset.return!.press, reset.return!.about[0], reset.return!.closed], ["ask", "repair.return.instead", null]);
	assert.deepEqual([reset.access!.closed, reset.rebuild!.closed], ["repair.closed.halfWorld", "repair.closed.halfWorld"]);
	const back = rows({ ...HALF, pending: "return", reset: { ...HALF.reset, closed: "halfWorld" } });
	assert.deepEqual([back.return!.press, back.return!.button], ["begin", "setup.continue"]);
	assert.equal(back.reset!.closed, "repair.closed.halfWorld");
});

test("the way: the world is put to sleep first, and nothing else is offered meanwhile", () => {
	const way = (setup: Partial<Setup>, stage: "idle" | "saving" = "idle") => wayOf({ setup: { ...READY, ...setup }, sleep: { stage } as ProjectState["sleep"] });
	assert.deepEqual(way({}), { kind: "open" });
	assert.deepEqual(way({ needsSleep: true }), { kind: "sleep" });
	assert.deepEqual(way({ needsSleep: true }, "saving"), { kind: "closed", word: "repair.falls" });
	for (const closed of ["world", "unknown", "busy", "llmElsewhere"] as const) {
		assert.deepEqual(way({ closed }), { kind: "closed", word: `setup.closed.${closed}` });
		assert.equal(mayBegin(way({ closed }), null), false);
	}
	assert.equal(mayBegin({ kind: "sleep" }, null), false);
	assert.equal(mayBegin({ kind: "open" }, "logs"), false);
	assert.equal(mayBegin({ kind: "open" }, null), true);
});

test("the date and the size of a copy, as far as they are known", () => {
	const words = { date: (time: number) => `<${time}>`, size: (word: string, size: number) => `${size} ${word}` };
	assert.equal(copyParts({ time: 5, bytes: 1.5 * 2 ** 30 }, words), "<5>, 1.5 repair.size.gb");
	assert.equal(copyParts({ time: null, bytes: 300 * 2 ** 20 }, words), "300 repair.size.mb");
	assert.equal(copyParts({ time: 0, bytes: null }, words), "<0>");
	assert.equal(copyParts({ time: null, bytes: 0 }, words), "1 repair.size.mb");
	assert.equal(copyParts({ time: null, bytes: null }, words), null);
	assert.equal(translate("ru", "repair.size.gb", { size: 1.24 }), "1,2 ГБ");
});

test("the question: what goes, what stays, and the copy that is replaced stands apart", () => {
	const reset = questionOfRepair("reset", REPAIRS, "28.12, 1 GB");
	assert.deepEqual(reset.lines.map(({ word, tone }) => [word, tone]), [
		["repair.ask.reset.goes", "quiet"],
		["repair.ask.reset.stays", "quiet"],
		["repair.ask.reset.kept", "quiet"],
		["repair.ask.reset.copy", "attention"],
	]);
	assert.deepEqual(reset.lines.at(-1)!.args, { what: "28.12, 1 GB" });
	assert.equal(questionOfRepair("reset", REPAIRS, null).lines.at(-1)!.word, "repair.ask.reset.copyAny");
	assert.equal(questionOfRepair("reset", { ...REPAIRS, copy: null }, null).lines.length, 3);
	const back = (repair: Repairs) => questionOfRepair("return", repair, "x").lines.map(({ word }) => word);
	assert.deepEqual(back(REPAIRS), ["repair.ask.return.copy", "repair.ask.return.swap"]);
	assert.deepEqual(back(HALF), ["repair.ask.return.instead", "repair.ask.return.left"]);
	// Set aside, a database that was never finished cannot be brought back: neither question promises it.
	const asks = (work: "reset" | "return") => questionOfRepair(work, { ...REPAIRS, nowHalf: true }, "x").lines.map(({ word, tone }) => [word, tone]);
	assert.deepEqual(asks("reset").slice(2), [["repair.ask.half", "attention"], ["repair.ask.reset.copyStays", "quiet"]]);
	assert.deepEqual(asks("return"), [["repair.ask.return.copy", "quiet"], ["repair.ask.half", "attention"]]);
	// The new copy replaces the earlier one only when it can come back itself, or when the earlier one could not either.
	const ofCopy = (closed: RepairOffer["closed"], what: string | null, nowHalf = true) =>
		questionOfRepair("reset", { ...REPAIRS, nowHalf, return: { ...REPAIRS.return!, closed } }, what).lines.at(-1)!;
	assert.deepEqual(ofCopy(null, "x"), { word: "repair.ask.reset.copyStays", args: { what: "x" }, tone: "quiet" });
	assert.deepEqual(ofCopy("copyCore", null), { word: "repair.ask.reset.copyStaysAny", tone: "quiet" });
	for (const closed of ["copyHalf", "copyBroken"] as const) {
		assert.deepEqual([ofCopy(closed, "x").word, ofCopy(closed, null).word], ["repair.ask.reset.copy", "repair.ask.reset.copyAny"]);
	}
	assert.equal(ofCopy("copyCore", "x", false).word, "repair.ask.reset.copy");
	// The files of the new world may stay in the folder of the copies, and nothing brings them back from here.
	assert.match(repairRu["repair.ask.return.left"], /вернуть из лаунчера будет нельзя.*могут остаться.*backup/);
	assert.match(repairEn["repair.ask.return.left"], /not be able to bring.*may stay.*backup/);
	const says = (words: Record<string, string>) => `${words["repair.ask.reset.goes"]} ${words["repair.ask.reset.stays"]} ${words["repair.ask.reset.kept"]}`;
	assert.match(says(repairRu), /персонажи.*аккаунты.*ГМа.*боты.*дороги.*настройки.*копии/s);
	assert.match(says(repairEn), /Characters.*accounts.*GM.*bots.*roads.*settings.*copy/s);
});

test("the course and the stages are said by the kind of the work", () => {
	for (const kind of KINDS) {
		assert.equal(jobTitle({ kind, stages: [], background: false }), `repair.job.${kind}`);
	}
	assert.equal(stageWord("reset", "schema"), "setup.stage.schema");
	for (const kind of ["access", "return"] as const) {
		assert.equal(stageWord(kind, "schema"), "repair.stage.login");
		assert.equal(phaseWord(kind, "dbImport"), "repair.phase.login");
	}
	assert.equal(phaseWord("install", "dbImport"), "setup.phase.dbImport");
	assert.deepEqual((["install", "update", "llm"] as const).filter(isRepair), []);
	assert.deepEqual(KINDS.filter(isRepair), KINDS);
});

test("how a repair ended: titles for each kind and what to do next", () => {
	const titles = { access: "Доступ починен", reset: "Мир создан заново", return: "Прежний мир возвращён", rebuild: "Собрано" };
	for (const kind of KINDS) {
		const done = endOf(ended(kind, { kind: "done", changed: true }), seen(READY));
		assert.equal(translate("ru", done.title), titles[kind]);
		assert.deepEqual([done.tone, done.retry], ["ok", false]);
		const fell = endOf(ended(kind, failed("schema")), seen(READY));
		assert.deepEqual([fell.title, fell.tone, fell.details, fell.retry], [`repair.unfinished.${kind}`, "error", FAILURE.details, true]);
		const broke = endOf(ended(kind, { kind: "broken", stage: "schema" }), seen(READY));
		assert.deepEqual([broke.title, broke.lines[0]!.word], [`repair.interrupted.${kind}`, "setup.interrupted.goesOn"]);
	}
	const words = (setup: Setup, last: JobEnd, clientReady?: boolean) => endOf(last, seen(setup, clientReady)).lines.map(({ word }) => word);
	const made = ended("reset", { kind: "done", changed: true });
	assert.deepEqual(words(READY, made, false), ["repair.done.reset.next", "repair.done.copyAny", "setup.left.client"]);
	const back = ended("return", { kind: "done", changed: true });
	assert.deepEqual([words(READY, back), words(withRepair({ copy: null }), back)], [["repair.done.copyAny"], []]);
	// The copy may be older than the world that has just gone: its own date is named, and nothing is said of "the earlier world".
	assert.deepEqual(endOf(back, seen(READY), "1.12, 1 GB").lines, [{ word: "repair.done.copy", args: { what: "1.12, 1 GB" }, tone: "quiet" }]);
	for (const closed of ["copyHalf", "copyCore", "copyBroken"] as const) {
		const lost = withRepair({ return: { ...REPAIRS.return!, closed } });
		assert.deepEqual([words(lost, made), words(lost, back)], [["repair.done.reset.next"], []]);
	}
});

test("a world that is not whole says so, and the way back is named only while it is open", () => {
	const half = { ...READY, repair: HALF };
	const words = (setup: Setup, last: JobEnd) => endOf(last, seen(setup)).lines.map(({ word }) => word);
	const last = ended("reset", failed("newDatabase"));
	assert.deepEqual(words(half, last), ["setup.failed.stage", "repair.failed.half", "repair.failed.orReturn"]);
	const closed = { ...half, repair: { ...HALF, return: null } };
	assert.deepEqual(words(closed, last), ["setup.failed.stage", "repair.failed.half"]);
	// It fell before anything was moved.
	assert.deepEqual(words(READY, last), ["setup.failed.stage", "repair.failed.again"]);
	assert.deepEqual([repeatWord(last, half), repeatWord(last, READY)], ["setup.continue", "setup.repeat"]);
	const bots = ended("rebuild", failed("bots"));
	assert.deepEqual(words(withRepair({ buildFailed: true }), bots), ["setup.failed.stage", "repair.failed.again", "repair.failed.fresh"]);
	const refused = ended("access", failed("schema", { kind: "noStep", details: null }));
	assert.equal(words(READY, refused)[1], "repair.closed.noStep");
	for (const kind of ["notStarted", "timedOut", "busy", "closed"] as const) {
		assert.equal(words(READY, ended("access", failed("schema", { kind, details: null })))[1], `setup.failed.${kind}`);
	}
});

test("a repair did not download its file: it is said so as in an installation", () => {
	const net = "SETUP 01 FAILED: cannot download jdk.zip: the remote name could not be resolved.";
	const words = (kind: JobKind, stage: StageId, details: string) => endOf(ended(kind, failed(stage, { kind: "failed", details })), seen(READY)).lines.map(({ word }) => word);
	for (const stage of ["core", "coreFresh"] as const) {
		assert.deepEqual(words("rebuild", stage, net).slice(0, 2), ["setup.failed.stage", "client.reason.net"], stage);
		assert.ok(words("install", stage, net).includes("client.reason.net"), stage);
		for (const details of ["SETUP 01 FAILED: not enough space on the disk", "SETUP 01 FAILED: the server runs"]) {
			assert.deepEqual(words("rebuild", stage, details), ["setup.failed.stage", "repair.failed.again"], details);
		}
	}
	const base = "SETUP 32 FAILED: cannot download mariadb.zip: the remote name could not be resolved.";
	assert.ok(words("install", "database", base).includes("client.reason.net"));
	assert.ok(!words("install", "database", "SETUP 32 FAILED: not enough space on the disk").includes("client.reason.net"));
	assert.ok(!words("rebuild", "bots", net).includes("client.reason.net"));
});

test("the same once more: only an open work, in a world that sleeps", () => {
	const last = ended("reset", failed("newDatabase"));
	const closed = withRepair({ reset: { ...REPAIRS.reset, closed: "accessFirst" } });
	assert.deepEqual([offersRepeat(last, READY), offersRepeat(last, closed), offersRepeat(last, null)], [true, false, false]);
	assert.equal(offersRepeat(ended("return", failed("swap")), withRepair({ return: null })), false);
	assert.equal(mayRepeat("reset", READY, null, null), true);
	assert.equal(mayRepeat("reset", READY, "logs", null), false);
	assert.deepEqual([mayRepeat("reset", { ...READY, needsSleep: true }, null, null), repeatClosed(last, { ...READY, needsSleep: true }, null)], [false, "repair.sleepFirst"]);
	assert.equal(repeatClosed(last, { ...READY, closed: "world" }, null), "setup.closed.world");
	// A download anew that broke off is begun anew; one that is done is not.
	const work = (state: StageView["state"]) => workOf({ kind: "rebuild", stages: stagesOf(["coreFresh", state], ["bots", "waiting"]) });
	assert.deepEqual([work("failed"), work("waiting"), work("done")], ["rebuildFresh", "rebuildFresh", "rebuild"]);
	assert.equal(workOf({ kind: "reset", stages: stagesOf(["aside", "failed"]) }), "reset");
});

test("the page Setup: a repair is not its work, and a world that is not whole closes the update", () => {
	const last = ended("rebuild", failed("bots"));
	assert.equal(lastSetup({ last }), null);
	assert.equal(mainButton({ ...READY, last }, { kind: "unknown" }), null);
	const news = { kind: "newer", count: 1, at: 1 } as const;
	const half: Setup = { ...READY, install: { ...READY.install, stages: ["schema"], closed: "halfWorld" } };
	assert.deepEqual([updateClosed(half), installClosed(half)], ["setup.installClosed.halfWorld", "setup.installClosed.halfWorld"]);
	assert.deepEqual([mayUpdate(half, null, news, null), mayUpdate(READY, null, news, null)], [false, true]);
	assert.ok(isWordKey("setup.installClosed.noData"));
});

test("Home, the footer and the question before the window closes know the repairs", () => {
	const job = { ...SETUP_DEMOS.repairing!.setup.job! };
	assert.deepEqual(buttonOf({ world: "repairing", action: null }, null, job), { word: "home.repairCourse", mark: "wait", action: "install" });
	assert.equal(buttonOf({ world: "ready", action: "wake" }, "repair").action, null);
	assert.deepEqual([startsJob("repair"), startsJob("databaseWindow"), startsJob("logs")], [true, true, false]);
	for (const world of ["repairing", "halfWorld"] satisfies World[]) {
		assert.equal(worldWord({ verdict: { world } as ProjectState["verdict"], setup: READY }), `world.${world}`);
	}
	const now = job.now;
	const text = (kind: JobKind, state: StageView["state"]) => closingJob({ kind, now, stages: stagesOf(["schema", state]) }).text;
	assert.deepEqual(text("reset", "waiting"), ["close.repair.goes", "close.repair.world"]);
	assert.deepEqual(text("access", "waiting"), ["close.repair.goes"]);
	assert.deepEqual(text("reset", "running"), ["close.repair.last"]);
	const state = { setup: SETUP_DEMOS.repairing!.setup, sleep: null } as ProjectState;
	assert.equal(closingWords(state).title, "close.repair.title");
	const text2 = (file: string) => readFileSync(new URL(`../src/ui/${file}`, import.meta.url), "utf8");
	assert.match(text2("Footer.tsx"), /"footer\.repairing"/);
	assert.match(text2("Home.tsx"), /"home\.jobRepair"[\s\S]*world === "halfWorld"/);
});

test("the course and the end are one component for both pages, and the block stands under the parts", () => {
	const text = (file: string) => readFileSync(new URL(`../src/ui/${file}`, import.meta.url), "utf8");
	for (const file of ["Setup.tsx", "Repair.tsx"]) {
		assert.match(text(file), /import \{[^}]*CourseCard, EndCard[^}]*\} from "\.\/Course"/);
		assert.doesNotMatch(text(file), /setup-track|function (Stages|EndCard|CourseCard)/);
	}
	assert.match(text("Diagnostics.tsx"), /<MainPanel check=\{check\} \/>\s*\{!repairs && !isEnd && repair\}/);
	assert.match(text("Diagnostics.tsx"), /section-fill diagnostics/);
	// A part that is being set up now is not a reason to worry.
	assert.match(text("Diagnostics.tsx"), /state === "installing"\) \{\s*return \{ icon: "checking", tone: "quiet" \}/);
});

test("the words are for a player: no steps by number and no words of the trade", () => {
	for (const [key, words] of [...Object.entries(repairRu), ...Object.entries(repairEn)]) {
		assert.doesNotMatch(words, /\broot\b|journal|шаг \d|step \d|\.ps1|\.bat/i, key);
	}
	assert.deepEqual(Object.keys(repairEn), Object.keys(repairRu));
});

test("the demo shows the block, and its buttons work", () => {
	for (const name of ["repairReady", "repairNoCopy", "repairBadCopy", "repairAwake", "repairSystem", "repairBuildFailed", "repairing", "repairDone", "repairFailed", "repairHalf", "repairStrange"]) {
		assert.ok(SETUP_DEMOS[name], name);
	}
	const before = { setup: READY, verdict: { clientReady: true, remarks: [] }, sleep: null, running: {} } as unknown as ProjectState;
	for (const work of WORKS) {
		const { setup, verdict } = demoRepair(work, before)();
		assert.equal(setup!.job!.kind, work === "rebuildFresh" ? "rebuild" : work);
		assert.deepEqual(setup!.job!.stages.map(({ id }) => id), REPAIRS[work]!.stages);
		assert.equal(verdict.world, "repairing");
	}
});
