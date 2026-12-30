// The settings of the bots on the screen "Settings" (ADR-0100, package 2): when the page asks the core, what stays in a field,
// the hint of a number, the tabs and the words. The clock is the test's own (mock.timers), no DOM is needed.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { afterEach, beforeEach, mock, test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { afterPoll, authorTabs, draftAfter, draftsAfter, isMix, numberHint, parseNumber, rowsOfTab, SettingsPoll, TABS, writtenOther } = await import(
	"../src/authorSettings.ts"
);
const { POLL_MS } = await import("../src/schedule.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { en } = await import("../src/i18n/en.ts");
type Settings = import("../src/authorSettings.ts").AuthorSettings;
type Row = import("../src/authorSettings.ts").Row;

/** How long a look at the settings takes here. */
const LOAD_MS = 100;

let shown = true;
let live = false;
let loads: number[] = [];
let atOnce = 0;
let worst = 0;
let poll: InstanceType<typeof SettingsPoll>;

/** Moves the clock in small steps and lets the promises run in between. */
async function wait(ms: number): Promise<void> {
	for (let passed = 0; passed < ms; passed += 50) {
		mock.timers.tick(50);
		await Promise.resolve();
		await Promise.resolve();
		await Promise.resolve();
	}
}

beforeEach(() => {
	mock.timers.enable({ apis: ["setTimeout", "Date"], now: 0 });
	shown = true;
	live = false;
	loads = [];
	atOnce = 0;
	worst = 0;
	poll = new SettingsPoll({
		load: () => {
			loads.push(Date.now());
			worst = Math.max(worst, ++atOnce);
			return new Promise((done) =>
				setTimeout(() => {
					atOnce--;
					done();
				}, LOAD_MS),
			);
		},
		wanted: () => shown,
		live: () => live,
	});
});

afterEach(() => {
	assert.ok(worst <= 1, "two looks at once");
	poll.stop();
	mock.timers.reset();
});

test("a live world: at once when the tab opens, then every 10 seconds after the answer", async () => {
	live = true;
	poll.now();
	await wait(3 * POLL_MS + 3 * LOAD_MS + 50);
	assert.deepEqual(loads, [0, POLL_MS + LOAD_MS, 2 * (POLL_MS + LOAD_MS), 3 * (POLL_MS + LOAD_MS)]);
});

test("a hidden screen is never asked: neither by a tab, the focus, a check of the launcher nor the clock", async () => {
	shown = false;
	live = true;
	poll.now();
	poll.checked();
	await wait(5 * POLL_MS);
	assert.deepEqual(loads, []);
});

test("the screen hidden during the pause: the clock comes and asks nothing", async () => {
	live = true;
	poll.now();
	await wait(LOAD_MS + 50);
	shown = false;
	await wait(3 * POLL_MS);
	assert.deepEqual(loads, [0]);
	shown = true;
	poll.now();
	await wait(50);
	assert.equal(loads.length, 2);
});

test("a sleeping world is read in the rhythm of the checks of the launcher, not on a clock of its own", async () => {
	poll.now();
	await wait(5 * POLL_MS);
	assert.deepEqual(loads, [0], "no timer of its own while the world sleeps");
	poll.checked();
	await wait(LOAD_MS + 50);
	poll.checked();
	await wait(LOAD_MS + 50);
	assert.equal(loads.length, 3);
});

test("a check of the launcher does not add looks to a live world: it has its own clock", async () => {
	live = true;
	poll.now();
	await wait(LOAD_MS + 50);
	poll.checked();
	poll.checked();
	await wait(LOAD_MS + 50);
	assert.deepEqual(loads, [0]);
});

test("never two looks at once: a reason during a look gives one more right after it", async () => {
	live = true;
	poll.now();
	poll.now();
	poll.now();
	await wait(LOAD_MS + 50);
	assert.deepEqual(loads, [0, LOAD_MS]);
});

test("after a write the next look waits the whole pause", async () => {
	live = true;
	poll.now();
	await wait(5000);
	poll.written();
	await wait(POLL_MS - 100);
	assert.deepEqual(loads, [0]);
	await wait(200);
	assert.equal(loads.length, 2);
});

test("stop: nothing more", async () => {
	live = true;
	poll.now();
	await wait(LOAD_MS + 50);
	poll.stop();
	poll.now();
	poll.checked();
	await wait(3 * POLL_MS);
	assert.deepEqual(loads, [0]);
});

function settings(state: Settings["state"], value = "60"): Settings {
	const row: Row = {
		key: "LlmTimeoutSeconds",
		known: true,
		kind: "number",
		value,
		switch: null,
		note: "Seconds of one answer.",
		tab: "ai",
		choices: [],
		bounds: { min: 10, max: 600, integer: true, zero: false },
		unit: "seconds",
	};
	return { state, editable: state === "live", port: 8787, occupiedBy: null, failure: null, rows: [row], parts: state === "live" ? { modes: { powers: true } } : null };
}

test("a live list that stops answering stays, marked and read only; a sleeping world shows what it says", () => {
	const first = afterPoll(null, settings("live"), 1000);
	assert.deepEqual(first, { settings: settings("live"), at: 1000, stale: false });
	for (const silent of ["noAnswer", "notUnderstood"] as const) {
		const kept = afterPoll(first, settings(silent, "x"), 2000);
		assert.equal(kept.stale, true);
		assert.equal(kept.at, 1000, "the time of the list that is shown");
		assert.equal(kept.settings.editable, false);
		assert.equal(kept.settings.rows[0]!.value, "60");
		assert.deepEqual(kept.settings.parts, { modes: { powers: true } }, "the parts stay with the list they came with");
		assert.equal(afterPoll(kept, settings(silent), 3000).at, 1000, "still the old one");
	}
	assert.deepEqual(afterPoll(first, settings("asleep", "75"), 2000), { settings: settings("asleep", "75"), at: 2000, stale: false });
	assert.equal(afterPoll(null, settings("noAnswer"), 5).stale, false, "nothing older to keep");
	const back = afterPoll(afterPoll(first, settings("noAnswer"), 2000), settings("live", "90"), 3000);
	assert.deepEqual(back, { settings: settings("live", "90"), at: 3000, stale: false });
});

test("a draft: gone after a save, kept after a refusal and when nobody knows", () => {
	assert.equal(draftAfter({ kind: "saved" }, "1,5", "1.5"), null);
	assert.equal(draftAfter({ kind: "refused", text: "нужно число не меньше 0" }, "-1", "60"), "-1");
	assert.equal(draftAfter({ kind: "closed" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "notSent" }, "90", "60"), "90", "nothing was sent: try again");
	assert.equal(draftAfter({ kind: "foreign" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "failed" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "unknown" }, " 90 ", "90"), null, "the list says it was written");
	assert.equal(draftAfter({ kind: "unknown" }, "90", "60"), "90");
	assert.equal(draftAfter({ kind: "unknown" }, "90", null), "90");
	assert.equal(writtenOther("1,5", "1.5"), "1.5");
	assert.equal(writtenOther(" 60 ", "60"), null);
	assert.equal(writtenOther("60", null), null);
});

test("what is typed while a write goes on stays", () => {
	const drafts = { PkPlayers: "7", MixNuker: "20" };
	assert.deepEqual(draftsAfter(drafts, "PkPlayers", "7", null), { MixNuker: "20" }, "saved: the field shows the list");
	assert.equal(draftsAfter(drafts, "PkPlayers", "7", "7"), drafts, "refused: the typed text stays");
	assert.equal(draftsAfter({ ...drafts, PkPlayers: "70" }, "PkPlayers", "7", null).PkPlayers, "70", "typed on after the press");
	assert.deepEqual(draftsAfter({ MixNuker: "20" }, "PkPlayers", "7", "7"), { MixNuker: "20" }, "taken back by Escape: it does not return");
});

test("a look never overwrites a draft: the list and the drafts live apart, and only a write changes a draft", () => {
	const source = readFileSync(new URL("../src/worldState.ts", import.meta.url), "utf8");
	const hook = source.slice(source.indexOf("export function useWorldState"));
	assert.ok(hook.length > 1000);
	const show = hook.slice(hook.indexOf("const show = useCallback"), hook.indexOf("useEffect("));
	assert.doesNotMatch(show, /setDraft/, "showing a list touches no draft");
	assert.equal([...hook.matchAll(/setDrafts\(/g)].length, 2, "only setDraft and a write change the drafts");
	const write = hook.slice(hook.indexOf("const write = useCallback"));
	assert.match(write, /setDrafts\(\(all\) => draftsAfter\(all, key, value, draftAfter\(/);
	assert.match(write, /TYPED\.includes\(row\.kind\)/, "a switch and a list keep no draft");
});

test("the hint of a number: what the server takes, and what it will use", () => {
	const bounds = { min: 10, max: 600, integer: true, zero: false };
	assert.deepEqual(numberHint("60", bounds), { ok: true, uses: null });
	assert.deepEqual(numberHint(" 60 ", bounds), { ok: true, uses: null });
	assert.deepEqual(numberHint("5", bounds), { ok: true, uses: 10 });
	assert.deepEqual(numberHint("5000", bounds), { ok: true, uses: 600 });
	assert.deepEqual(numberHint("60,7", bounds), { ok: true, uses: 60 }, "(int) cuts the fraction");
	assert.deepEqual(numberHint("1e2", bounds), { ok: true, uses: null });
	assert.deepEqual(numberHint("0", bounds), { ok: true, uses: 10 }, "0 is a number");
	for (const bad of ["", " ", "abc", "-1", "1,2,3", "NaN", "Infinity", "1e999", "0x10", "--1"]) {
		assert.deepEqual(numberHint(bad, bounds), { ok: false, uses: null }, bad);
	}
	assert.deepEqual(numberHint("0.4", { min: 0, max: 10, integer: false, zero: false }), { ok: true, uses: null });
	assert.deepEqual(numberHint("12.5", { min: 0, max: 10, integer: false, zero: false }), { ok: true, uses: 10 });
	assert.deepEqual(numberHint("0.2", { min: 0.5, max: 48, integer: false, zero: false }), { ok: true, uses: 0.5 });
	assert.deepEqual(numberHint("3000000000", { min: 0, max: 2_147_483_647, integer: true, zero: false }), { ok: true, uses: 2_147_483_647 });
	assert.deepEqual(numberHint("700", { min: 2, max: null, integer: false, zero: false }), { ok: true, uses: null });
	const chase = { min: 1000, max: 50_000, integer: true, zero: true };
	for (const none of ["0", "0,9", "0.0"]) {
		assert.deepEqual(numberHint(none, chase), { ok: true, uses: none === "0,9" ? 0 : null }, "0 is a value of its own");
	}
	assert.deepEqual(numberHint("1", chase), { ok: true, uses: 1000 });
	assert.deepEqual(numberHint("60000", chase), { ok: true, uses: 50_000 });
	assert.deepEqual(numberHint("10000", chase), { ok: true, uses: null });
	assert.deepEqual(numberHint("-1", chase), { ok: false, uses: null });
	assert.deepEqual(numberHint("7", null), { ok: true, uses: null }, "a key without bounds");
	assert.equal(parseNumber("1,5"), 1.5);
	assert.equal(parseNumber(".5"), 0.5);
	assert.equal(parseNumber("+3"), 3);
});

function rowOf(key: string, tab: Row["tab"]): Row {
	return { ...settings("live").rows[0]!, key, tab, known: false, kind: "text", bounds: null, unit: null };
}

test("a key stands on the tab of the server, in the order of the server, known or not", () => {
	const rows = [rowOf("B", "bots"), rowOf("Z", "server"), rowOf("MixTanks", "bots"), rowOf("A", "bots"), rowOf("Q", "other"), rowOf("Y", "server")];
	const keys = (tab: Row["tab"]) => rowsOfTab(rows, tab).map((row) => row.key);
	assert.deepEqual([keys("server"), keys("bots"), keys("ai"), keys("other")], [["Z", "Y"], ["B", "MixTanks", "A"], [], ["Q"]]);
	assert.equal(authorTabs(rows).flatMap(keys).length, rows.length, "no key is lost");
	assert.deepEqual(rows.filter(isMix).map((row) => row.key), ["MixTanks"]);
	assert.equal(isMix(rowOf("MixTanks", "ai")), false, "a block of the tab of the bots only");
});

test("the words of the reasons of the core and of the new outcomes are in both languages", () => {
	for (const key of [
		"author.reason.notOneLine",
		"author.reason.notAKey",
		"author.reason.noSuchKey",
		"author.reason.notAnAction",
		"author.reason.busy",
		"author.outcome.notSent",
		"author.outcome.refusedSilent",
	]) {
		assert.ok(key in ru && key in en, key);
	}
	// The code of a reason, not English words of the core: the page shows ru / en.
	const core = readFileSync(new URL("../src-tauri/src/author_settings.rs", import.meta.url), "utf8");
	for (const code of ["notOneLine", "notAKey", "noSuchKey", "notAnAction", "busy"]) {
		assert.ok(core.includes(`=> "${code}",`), code);
	}
});

/** The table of the core: key and tab of every row, in its order (src-tauri\src\author_settings.rs). */
function coreTable(): { key: string; tab: string }[] {
	const source = readFileSync(new URL("../src-tauri/src/author_settings.rs", import.meta.url), "utf8").replaceAll("\r\n", "\n");
	const from = source.indexOf("pub const TABLE");
	const table = source.slice(from, source.indexOf("\n];", from));
	const row = /\b(?:known\("(\w+)", Kind::\w+, (\w+),|switch\("(\w+)", (\w+),|mix\("(\w+)"\)|key: "(\w+)",\s*kind: Kind::\w+,\s*tab: (\w+),)/g;
	return [...table.matchAll(row)].map(([, a, aTab, b, bTab, mix, c, cTab]) => ({
		key: (a ?? b ?? mix ?? c)!,
		tab: (aTab ?? bTab ?? cTab ?? "Bots").toLowerCase(),
	}));
}

test("the tabs: the three of the author in their order, \"Other\" only with a key of a tab the launcher does not know", () => {
	assert.deepEqual(TABS, ["server", "bots", "ai"]);
	assert.deepEqual(authorTabs([]), TABS, "before the first answer too");
	assert.deepEqual(authorTabs(settings("live").rows), TABS);
	assert.deepEqual(authorTabs([rowOf("New", "server")]), TABS, "a new key of a known tab needs no other tab");
	assert.deepEqual(authorTabs([rowOf("New", "other")]), [...TABS, "other"]);
	const table = coreTable();
	assert.equal(table.length, 69, "the whole table of the core is read");
	assert.equal(new Set(table.map(({ key }) => key)).size, 69);
	const counts = Object.fromEntries(TABS.map((tab) => [tab, table.filter((row) => row.tab === tab).length]));
	assert.deepEqual(counts, { server: 24, bots: 33, ai: 12 });
	// The demo shows the same keys on the same tabs.
	const demo = readFileSync(new URL("../src/demo.ts", import.meta.url), "utf8");
	const rows = [...demo.matchAll(/^\t\["(\w+)", "\w+", "(\w+)", "/gm)].map(([, key, tab]) => ({ key: key!, tab: tab! }));
	assert.deepEqual(rows, table);
	for (const tab of ["launcher", "server", "traders", "bots", "phantoms", "other"]) {
		assert.ok(`authorTab.${tab}` in ru, tab);
	}
});

test("both languages have the same keys; the words of the states and the units", () => {
	// The words of the keys themselves: settingWords.test.ts.
	assert.deepEqual(Object.keys(en).sort(), Object.keys(ru).sort());
	assert.equal(ru["author.state.asleep"], "Менять можно, пока мир живой. На спящем мире — в следующей версии лаунчера.");
	assert.equal(ru["author.state.noFile"], "Сначала оживите мир один раз: сервер создаст файл настроек.");
	assert.equal(ru["author.notInFile"], "нет в файле");
	for (const unit of ["seconds", "minutes", "hours", "hourOfDay", "perHour", "perMinute", "adena", "percent", "pixels", "times", "gameUnits"]) {
		assert.ok(`unit.${unit}` in ru, unit);
	}
});
