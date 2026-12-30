import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { StoredRelease } from "../src/launcherRelease.ts";
import type { Folder, LauncherAnswer } from "../src/project.ts";

// The modules import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	configurable: true,
	value: { getItem: (key: string) => kept.get(key) ?? null, setItem: (key: string, value: string) => void kept.set(key, value) },
});

const { atStart, compareVersions, lastTriedRelease, launcherNews, launcherWord, offerOf, readStoredRelease, releaseToStore, saveRelease, saveTriedRelease, skippedVersion, skipVersion, storedRelease, takesTrials } =
	await import("../src/launcherRelease.ts");
const { CHECK_PAUSE_MS } = await import("../src/setup.ts");

const source = (file: string) => readFileSync(new URL(`../src/${file}`, import.meta.url), "utf8").replace(/\r\n/g, "\n");
const branch = (name: string): Folder => ({ kind: "git", branch: name, sha: "a".repeat(40), channel: true });
const said = (release: string | null, trial: string | null): StoredRelease => ({ at: 5, release, trial });
const answer = (change: Partial<LauncherAnswer>): LauncherAnswer => ({ kind: "answered", release: null, trial: null, details: null, ...change });
/** What the window would say; null - there is none. */
const offered = (folder: Folder | null, own: string, stored: StoredRelease | null, skipped: string | null = null) => offerOf(launcherNews(folder, own, stored), skipped)?.version ?? null;

test("the versions go in their order: a trial one before its release, numbers by value", () => {
	const order = ["0.1.0-beta.1", "0.1.0-beta.2", "0.1.0-beta.10", "0.1.0", "0.1.1-beta.1", "0.1.1", "0.2.0", "0.10.0", "1.0.0"];
	for (const [index, version] of order.entries()) {
		assert.equal(compareVersions(version, version), 0);
		for (const later of order.slice(index + 1)) {
			assert.equal(compareVersions(version, later), -1, `${version} < ${later}`);
			assert.equal(compareVersions(later, version), 1, `${later} > ${version}`);
		}
	}
	for (const wrong of ["", "1.0", "v1.0.0", "launcher-v1.0.0", "1.0.0-beta.0", "1.0.0-beta", "1.0.0-alpha.1", "01.0.0", "1.0.0-beta.01", "1.0.0 ", "1.0.0\n", "1.0.0.0", "1234567890.0.0"]) {
		assert.equal(compareVersions(wrong, "1.0.0"), null, JSON.stringify(wrong));
	}
});

test("the list of changes: the newest version first, this launcher at the head, the same lines in both languages", () => {
	const read = (file: string) => JSON.parse(readFileSync(new URL(`../${file}`, import.meta.url), "utf8"));
	const list: { version: string; ru: string[]; en: string[] }[] = read("whats_new.json");
	assert.equal(list[0].version, read("package.json").version);
	for (const [index, { version, ru, en, ...rest }] of list.entries()) {
		assert.deepEqual(Object.keys(rest), [], version);
		assert.equal(compareVersions(version, version), 0, version);
		assert.ok(index === 0 || compareVersions(version, list[index - 1].version) === -1, version);
		assert.ok(ru.length > 0 && ru.length === en.length, version);
		for (const line of [...ru, ...en]) {
			assert.ok(line === line.trim() && /^[^\n]{10,200}\.$/.test(line), line);
		}
	}
});

test("main is told of releases only; every other branch - of trial versions too", () => {
	for (const own of ["0.1.0", "0.1.0-beta.1"]) {
		assert.equal(takesTrials(branch("main"), own), false, own);
		for (const name of ["stage", "dev", "feature/launcher"]) {
			assert.equal(takesTrials(branch(name), own), true, name);
		}
	}
	const both = said("0.2.0", "0.3.0-beta.1");
	assert.equal(offered(branch("main"), "0.1.0", both), "0.2.0");
	assert.equal(offered(branch("stage"), "0.1.0", both), "0.3.0-beta.1");
	assert.equal(offered(branch("dev"), "0.1.0", both), "0.3.0-beta.1");
	// The trial versions of 0.3.0 are over: it is out.
	assert.equal(offered(branch("stage"), "0.1.0", said("0.3.0", "0.3.0-beta.2")), "0.3.0");
	assert.equal(offered(branch("main"), "0.1.0", said(null, "0.3.0-beta.1")), null);
});

test("without a branch the launcher itself tells what the player takes", () => {
	for (const folder of [null, { kind: "zip" }, { kind: "own" }] as (Folder | null)[]) {
		assert.equal(takesTrials(folder, "0.1.0"), false);
		assert.equal(takesTrials(folder, "0.1.0-beta.1"), true);
		assert.equal(offered(folder, "0.1.0", said(null, "0.2.0-beta.1")), null);
		assert.equal(offered(folder, "0.1.0-beta.1", said(null, "0.2.0-beta.1")), "0.2.0-beta.1");
	}
});

test("the news: nothing known, the latest, a newer one, a newer trial one", () => {
	const main = branch("main");
	assert.deepEqual(launcherNews(main, "0.1.0", null), { kind: "unknown" });
	assert.deepEqual(launcherNews(main, null, said("0.2.0", null)), { kind: "unknown" });
	assert.deepEqual(launcherNews(main, "0.2.0", said("0.2.0", null)), { kind: "latest", at: 5 });
	assert.deepEqual(launcherNews(main, "0.3.0", said("0.2.0", null)), { kind: "latest", at: 5 });
	assert.deepEqual(launcherNews(main, "0.1.0", said(null, null)), { kind: "latest", at: 5 });
	assert.deepEqual(launcherNews(main, "0.2.0-beta.3", said("0.2.0", null)), { kind: "newer", at: 5, version: "0.2.0", trial: false });
	const trial = launcherNews(branch("stage"), "0.1.0", said(null, "0.2.0-beta.1"));
	assert.deepEqual(trial, { kind: "newer", at: 5, version: "0.2.0-beta.1", trial: true });
	assert.deepEqual([launcherWord(trial), launcherWord(launcherNews(main, "0.1.0", said("0.2.0", null)))], ["launcher.news.newerTrial", "launcher.news.newer"]);
});

test("the kept answer is silent once the new version is set up", () => {
	const old = said("0.2.0", "0.3.0-beta.1");
	assert.equal(offered(branch("main"), "0.1.0", old), "0.2.0");
	assert.equal(offered(branch("main"), "0.2.0", old), null);
	assert.equal(offered(branch("stage"), "0.3.0-beta.1", old), null);
	assert.equal(offered(branch("stage"), "0.3.0", old), null);
});

test("a skipped version is silent for good, the next one is not, and the settings name both", () => {
	const main = branch("main");
	assert.equal(offered(main, "0.1.0", said("0.2.0", null), "0.2.0"), null);
	assert.equal(offered(main, "0.1.0", said("0.2.1", null), "0.2.0"), "0.2.1");
	assert.equal(launcherNews(main, "0.1.0", said("0.2.0", null)).kind, "newer");
});

test("the start asks after the pause, looks at the kept answer within it, and does nothing when the checks are off", () => {
	const tried = 1_000;
	const over = tried + CHECK_PAUSE_MS;
	assert.equal(atStart(true, null, 0), "ask");
	assert.equal(atStart(true, tried, over), "ask");
	assert.equal(atStart(true, tried, over - 1), "kept");
	// The clock was put back.
	assert.equal(atStart(true, tried, tried - 1), "ask");
	for (const now of [tried, over]) {
		assert.equal(atStart(false, tried, now), null);
	}
});

test("only an answer is kept, and a spoiled one is no answer", () => {
	assert.deepEqual(releaseToStore(answer({ release: "0.2.0" }), 7), { at: 7, release: "0.2.0", trial: null });
	for (const kind of ["noCurl", "noAnswer", "refused"] as const) {
		assert.equal(releaseToStore(answer({ kind }), 7), null, kind);
	}
	for (const text of [null, "", "{", "null", "[]", "7", '{"at":1}', '{"at":"1","release":null,"trial":null}', '{"at":1,"release":"https://x","trial":null}', '{"at":1,"release":null,"trial":7}']) {
		assert.equal(readStoredRelease(text), null, String(text));
	}
	assert.equal(storedRelease(), null);
	saveRelease(said("0.2.0", "0.3.0-beta.1"));
	assert.deepEqual(storedRelease(), said("0.2.0", "0.3.0-beta.1"));
	assert.deepEqual([lastTriedRelease(), skippedVersion()], [null, null]);
	saveTriedRelease(0);
	skipVersion("0.2.0");
	assert.deepEqual([lastTriedRelease(), skippedVersion()], [0, "0.2.0"]);
	// The project keeps its own answer elsewhere: one must not overwrite the other.
	assert.deepEqual([...kept.keys()].sort(), ["l2sp.launcher", "l2sp.launcherSkipped", "l2sp.launcherTried"]);
	for (const key of kept.keys()) {
		assert.ok(!source("setup.ts").includes(`"${key}"`), key);
	}
});

test("the window: once a start, not over another question, and the later answer is the safe one", () => {
	const hook = source("ui/NewLauncher.tsx");
	assert.match(hook, /if \(data === null \|\| looked\.current\) \{\s*return;\s*\}\s*looked\.current = true;/);
	assert.match(hook, /switch \(atStart\(enabled, lastTriedRelease\(\), Date\.now\(\)\)\) \{\s*case "ask":\s*void check\(\)\.then\(tell\);\s*break;\s*case "kept":\s*tell\(stored\);/);
	// Whether it answered or not, GitHub was asked.
	assert.match(hook, /await checkLauncher\(\);\s*const now = Date\.now\(\);\s*saveTriedRelease\(now\);/);
	// The window opens in one place, and only the start gets there.
	assert.equal(hook.split("setOffers(").length - 1, 3);
	assert.equal(hook.split("setOffers(false)").length - 1, 2);
	assert.match(hook, /stay=\{t\("launcher\.new\.later"\)\}/);
	assert.match(hook, /givesWay\s+onClosed=\{later\}/);
	assert.match(source("App.tsx"), /\{launcher\.offer && data && !questionOpen && <NewLauncherWindow /);
	assert.match(source("ui/Question.tsx"), /if \(!givesWay\) \{\s*count\(1\);\s*return \(\) => count\(-1\);/);
});

test("the launcher is asked about even where the project is not", () => {
	const settings = source("ui/Settings.tsx");
	assert.match(settings, /<Unready check=\{check\} \/>[^]*?\{data && <UpdatesCard /);
	assert.match(source("ui/SetupUpdate.tsx"), /launcher\.check\(\);\s*if \(ofProject\) \{\s*updates\.check\(\);/);
	assert.match(source("App.tsx"), /useLauncherUpdates\(core, check\.data, updates\.enabled\)/);
});
