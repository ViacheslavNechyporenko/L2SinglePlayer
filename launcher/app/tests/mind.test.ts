// The rules of the screen "Intelligence" (src\mind.ts), and that the key of the cloud stays only in its field.
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const {
	changedValues,
	CLOUD_FIELDS,
	cloudValue,
	countText,
	draftsLeft,
	drawnRows,
	fieldsOf,
	fitsSearch,
	guideFacts,
	MIND_TABS,
	momentOf,
	needOf,
	questNumber,
	restSpent,
	ROW_HEIGHT,
	spendersOf,
	steadyRows,
	temperOf,
	usdText,
} = await import("../src/mind.ts");
const { mindRu } = await import("../src/i18n/mindRu.ts");
const { mindEn } = await import("../src/i18n/mindEn.ts");
type View = import("../src/authorSettings.ts").View;
type Bot = import("../src/worldState.ts").BotLine;

function view(state: View["settings"]["state"], parts: View["settings"]["parts"]): View {
	return { settings: { state, editable: state === "live", port: 8787, occupiedBy: null, failure: null, rows: [], parts }, at: 1, stale: false };
}

const bot = (name: string, more: Partial<Bot> = {}): Bot => ({ name, level: 20, class: "Gladiator", cloud: false, led: false, dayTokens: 0, dayUsd: 0, ...more });

test("what a tab needs: one reason, and the models on this PC need nothing", () => {
	assert.deepEqual(needOf(null, null, "bots"), { kind: "loading" });
	assert.deepEqual(needOf(null, "no core", "cloud"), { kind: "failed", details: "no core" });
	assert.deepEqual(needOf(view("asleep", null), null, "bots"), { kind: "asleep", port: 8787 });
	assert.deepEqual(needOf(view("foreign", null), null, "mentor"), { kind: "foreign", port: 8787 });
	assert.deepEqual(needOf(view("live", null), null, "bots"), { kind: "noSettings", port: 8787 });
	for (const one of [null, view("asleep", null), view("foreign", null), view("live", {})]) {
		assert.equal(needOf(one, "broken", "local"), null);
	}
	// An older server has none of the parts of a tab; one that failed (null) is told apart in its place.
	const old = view("live", { cloud: {}, companions: [] });
	assert.deepEqual(needOf(old, null, "mentor"), { kind: "old" });
	assert.equal(needOf(old, null, "cloud"), null);
	assert.equal(needOf(old, null, "companions"), null);
	assert.equal(needOf(old, null, "bots"), null);
	assert.equal(needOf(view("live", { cloud: null }), null, "cloud"), null);
});

test("every reason has its words", () => {
	const source = readFileSync(new URL("../src/authorSettings.ts", import.meta.url), "utf8").replaceAll("\r\n", "\n");
	const states = [...source.slice(source.indexOf("export type ScreenState"), source.indexOf("export type Kind")).matchAll(/"(\w+)"/g)].map(([, state]) => state!);
	assert.ok(states.length >= 15);
	for (const kind of [...states.filter((state) => state !== "live"), "loading", "failed", "old"]) {
		assert.ok(`mind.need.${kind}` in mindRu, kind);
	}
});

test("the search: any case, a part of the name, the model", () => {
	const all = [bot("Aldomar", { cloud: true }), bot("aldoRek"), bot("Brinwyn")];
	const found = (query: string, filter: "all" | "cloud" | "local" = "all") => all.filter((one) => fitsSearch(one, query, filter)).map((one) => one.name);
	assert.deepEqual(found(""), ["Aldomar", "aldoRek", "Brinwyn"]);
	assert.deepEqual(found(" ALDO "), ["Aldomar", "aldoRek"]);
	assert.deepEqual(found("wyn"), ["Brinwyn"]);
	assert.deepEqual(found("aldo", "local"), ["aldoRek"]);
	assert.deepEqual(found("", "cloud"), ["Aldomar"]);
	assert.deepEqual(found("nobody"), []);
	// A server that does not say the model: it is the local one.
	assert.equal(fitsSearch({ name: "X" }, "", "local"), true);
	assert.equal(fitsSearch({ name: "X" }, "", "cloud"), false);
});

test("rows under the mouse keep their places and say what is new", () => {
	const local = (one: Bot) => one.cloud !== true;
	const before = steadyRows(null, [bot("A"), bot("B"), bot("C", { cloud: true })], local);
	assert.deepEqual(before.map((one) => one.name), ["A", "B"]);
	// A was given the cloud, B left the world, a new one came first.
	const after = [bot("0"), bot("A", { cloud: true, level: 21 }), bot("C", { cloud: true })];
	assert.deepEqual(steadyRows(before, after, local).map((one) => [one.name, one.cloud, one.level]), [["A", true, 21], ["B", false, 20]]);
	assert.deepEqual(steadyRows(null, after, local).map((one) => one.name), ["0"]);
});

test("the drawn rows cover the sight and move in steps", () => {
	assert.deepEqual(drawnRows(0, 500, 1000), [0, 30]);
	assert.deepEqual(drawnRows(-700, 500, 1000), [0, 10]);
	assert.deepEqual(drawnRows(0, 500, 3), [0, 3]);
	assert.deepEqual(drawnRows(0, 500, 0), [0, 0]);
	for (const count of [1, 9, 60, 1000]) {
		for (let above = -800; above < count * ROW_HEIGHT; above += 17) {
			const [first, end] = drawnRows(above, 565, count);
			assert.ok(first >= 0 && first <= end && end <= count, `${count} ${above}`);
			const from = Math.max(0, Math.floor(above / ROW_HEIGHT));
			const to = Math.min(count, Math.ceil((above + 565) / ROW_HEIGHT));
			assert.ok(to <= from || (first <= from && end >= to), `${count} ${above}: ${first}-${end} without ${from}-${to}`);
			assert.ok(end - first <= 565 / ROW_HEIGHT + 45, `${count} ${above}: too many`);
		}
	}
	// A list that became short while the panel is scrolled far: something is drawn.
	assert.deepEqual(drawnRows(30_000, 500, 12), [2, 12]);
	const css = readFileSync(new URL("../src/mind.css", import.meta.url), "utf8");
	assert.match(css, new RegExp(`\\.mind-table td \\{\\s*height: ${ROW_HEIGHT}px;`));
});

test("what the others spent today", () => {
	const list = (bots: Bot[], restTokens = 0) => ({ bots, clouds: 0, restTokens, restUsd: 0.5 });
	assert.equal(restSpent(list([bot("A"), bot("B", { cloud: true, dayTokens: 9 })])), null);
	const rest = restSpent(list([bot("A", { dayTokens: 1 }), bot("B", { dayTokens: 5 }), bot("C", { cloud: true, dayTokens: 9 })], 7));
	assert.deepEqual([rest?.bots.map((one) => one.name), rest?.more, rest?.tokens, rest?.usd], [["B", "A"], 0, 7, 0.5]);
	const many = restSpent(list(Array.from({ length: 13 }, (_, index) => bot(`N${index}`, { dayTokens: index + 1 }))));
	assert.deepEqual([many?.bots.length, many?.bots[0]!.name, many?.more], [10, "N12", 3]);
	assert.deepEqual(restSpent(list([], 3))?.bots, []);
});

test("who can spend the tokens", () => {
	const cloud = (enabled: boolean, all: boolean, ready = enabled) => ({ enabled, ready, reason: ready ? null : "нет ключа", ini: { CloudTutorAll: String(all) } });
	const on = [bot("A", { cloud: true }), bot("B")];
	const kinds = (...args: Parameters<typeof spendersOf>) => {
		const who = spendersOf(...args);
		return who && [who.kind, who.names.join(), who.more];
	};
	assert.deepEqual(kinds(cloud(false, true), on), ["off", "A", 0]);
	assert.deepEqual(kinds(cloud(true, true, false), on), ["notReady", "A", 0]);
	assert.deepEqual(kinds(cloud(true, false), on), ["chosen", "A", 0]);
	assert.deepEqual(kinds(cloud(true, false), [bot("B")]), ["nobody", "", 0]);
	assert.deepEqual(kinds(cloud(true, true), [bot("B")]), ["all", "", 0]);
	const crowd = Array.from({ length: 11 }, (_, index) => bot(`N${index}`, { cloud: true }));
	assert.deepEqual(kinds(cloud(true, false), crowd), ["chosen", "N0,N1,N2,N3,N4,N5,N6,N7", 3]);
	assert.equal(spendersOf(null, on), null);
	assert.equal(spendersOf(cloud(true, false), null), null);
	assert.equal(spendersOf(cloud(true, true, false), on)?.reason, "нет ключа");
});

test("the form of the cloud: only what differs goes, zero is a value", () => {
	const cloud = { kind: "anthropic", model: "small", timeoutSeconds: 60, ini: { CloudUsdPerDay: "0", CloudAgent: "true", CloudModel: "from the file" } };
	const fields = [...fieldsOf("cloud", "anthropic"), ...fieldsOf("mentor", "anthropic")];
	assert.equal(cloudValue(cloud, "CloudUsdPerDay"), "0");
	assert.equal(cloudValue(cloud, "CloudTimeoutSeconds"), "60");
	assert.equal(cloudValue(cloud, "CloudModel"), "from the file");
	assert.equal(cloudValue(cloud, "CloudTokensPerDay"), null);
	assert.deepEqual(changedValues(cloud, fields, {}), {});
	const drafts = { CloudUsdPerDay: " 0 ", CloudTimeoutSeconds: "90 ", CloudAgent: "false", CloudTokensPerDay: "0", CloudStrongModel: "" };
	assert.deepEqual(changedValues(cloud, fields, drafts), { CloudTimeoutSeconds: "90", CloudAgent: "false", CloudTokensPerDay: "0" });
	// Each form sends only its own.
	assert.deepEqual(changedValues(cloud, fieldsOf("mentor", "anthropic"), drafts), { CloudAgent: "false" });
	// Typed after the press - stays.
	assert.deepEqual(draftsLeft({ CloudUrl: "b", CloudModel: " x " }, { CloudUrl: "a", CloudModel: "x" }), { CloudUrl: "b" });
	// A draft of a hidden field does not go.
	assert.ok(!fieldsOf("cloud", "openai").some((field) => field.key === "CloudEffort"));
	assert.ok(fieldsOf("cloud", "anthropic").some((field) => field.key === "CloudEffort"));
});

test("the settings of the mentor and the agent stand on their own tab, and every field has its words", () => {
	for (const { key, group, hint } of CLOUD_FIELDS) {
		assert.equal(group, /^Cloud(Tutor|Agent)/.test(key) ? "mentor" : "cloud", key);
		for (const words of [mindRu, mindEn] as Record<string, string>[]) {
			assert.ok(words[`mind.field.${key}`], key);
			assert.equal(`mind.field.${key}.hint` in words, hint === true, `${key}: the hint`);
		}
	}
	const fields = Object.keys(mindRu).filter((key) => /^mind\.field\.\w+$/.test(key));
	assert.equal(fields.length, CLOUD_FIELDS.length, "words of no field");
	for (const tab of MIND_TABS) {
		assert.ok(`mind.tab.${tab}` in mindRu);
	}
});

test("the English interface is English: Russian stands there only as words of the game", () => {
	const russian = Object.entries(mindEn).filter(([, text]) => /[а-яё]/i.test(text));
	assert.deepEqual(russian, []);
	assert.ok(Object.values(mindRu).filter((text) => /[а-яё]/i.test(text)).length > 200);
});

test("the facts of a guide, the number of a quest, the temper", () => {
	assert.deepEqual(guideFacts({ kind: "raid", id: 1, passed: 0, tries: 3, failed: 3 }), [{ kind: "wins", passed: 0, tries: 3 }]);
	assert.deepEqual(guideFacts({ kind: "quest", id: 1, passed: 2, failed: ["A"], lastFail: "A: late" }), [
		{ kind: "passed", count: 2 },
		{ kind: "failed", count: 1 },
		{ kind: "lastFail", text: "A: late" },
	]);
	assert.deepEqual(guideFacts({ kind: "quest", id: 1, passed: 0, failed: 0, lastFail: "" }), []);
	assert.deepEqual(["257", " 1 ", "0", "", "-5", "1.5", "2147483647", "2147483648", "x"].map(questNumber), [257, 1, null, null, null, null, 2147483647, null, null]);
	assert.equal(temperOf({ name: "Claude", main: true, serving: false }), "own");
	assert.equal(temperOf({ name: "A", serving: false, temper: "ворчун" }), "none");
	assert.equal(temperOf({ name: "A", serving: true, temper: "" }), "notYet");
	assert.deepEqual(temperOf({ name: "A", serving: true, temper: "ворчун" }), { name: "ворчун" });
});

test("numbers and moments", () => {
	assert.equal(countText("en", 46_100), "46,100");
	assert.equal(countText("ru", 46_100), "46\u00a0100");
	assert.equal(countText("en", 0), "0");
	assert.equal(countText("en", undefined), "—");
	assert.equal(usdText(0.06561), "$0.0656");
	assert.equal(usdText(0), "$0.0000");
	assert.equal(usdText(Number.NaN), "—");
	assert.deepEqual([0, 59.9, 60, 3599, 3600, 90_000].map(momentOf), [
		{ unit: "seconds", count: 0 },
		{ unit: "seconds", count: 59 },
		{ unit: "minutes", count: 1 },
		{ unit: "minutes", count: 59 },
		{ unit: "hours", count: 1 },
		{ unit: "hours", count: 25 },
	]);
	assert.deepEqual([-1, undefined, null, Number.NaN].map(momentOf), [null, null, null, null]);
});

const folder = new URL("../src/ui/mind/", import.meta.url);
const sources = new Map(readdirSync(folder).map((name) => [name, readFileSync(new URL(name, folder), "utf8").replaceAll("\r\n", "\n")]));

/** What is wrong with the way of the key; the corruptions below go through it too. */
function keyProblems(card: string): string[] {
	const field = card.slice(card.indexOf("<input"), card.indexOf("/>", card.indexOf("<input")));
	const save = card.slice(card.indexOf("const save"), card.indexOf("const remove"));
	return [
		!/type="password"/.test(field) && "not a password field",
		/\b(value|defaultValue|onChange|onInput)=/.test(field) && "the page follows the field",
		!/autoComplete="off"/.test(field) && "the browser may remember it",
		// The field is empty before anything is sent and before anything may stop the press.
		!/value\.trim\(\);\n\t\tclear\(\);\n/.test(save) && "the field is not cleared at once",
		/set\w+\([^)]*\bkey\b(?! ===)/.test(card) && "the key goes into a state",
		/console\.|localStorage|sessionStorage/.test(card) && "the key may be written down",
	].filter((problem) => problem !== false);
}

test("the key is only in its field: no state, no draft, no record; the field is cleared by the press", () => {
	const card = sources.get("KeyCard.tsx")!;
	assert.deepEqual(keyProblems(card), []);
	assert.deepEqual(keyProblems(card.replace('type="password"', 'type="password" value={text}')), ["the page follows the field"]);
	assert.deepEqual(keyProblems(card.replace("value.trim();\n\t\tclear();\n", "value.trim();\n")), ["the field is not cleared at once"]);
	assert.deepEqual(keyProblems(card.replace('setEmpty(key === "")', "setEmpty(key)")), ["the key goes into a state"]);
	// Nobody else touches it, and what is kept of an action is its kind and its answer.
	for (const [name, source] of sources) {
		assert.equal(source.includes('kind: "cloudKey",'), name === "KeyCard.tsx", name);
	}
	const acts = sources.get("acts.tsx")!;
	assert.ok(!/set\w+\([^;]*\baction\b/.test(acts), "an action goes into a state");
	assert.ok(!CLOUD_FIELDS.some((field) => /key/i.test(field.key)));
});

test("what is paid goes only by a press", () => {
	const cloud = sources.get("CloudTab.tsx")!;
	for (const kind of ["cloudTest", "cloudModels"]) {
		assert.equal([...sources.values()].join("\n").split(`kind: "${kind}"`).length, 2, kind);
		assert.ok(cloud.includes(`kind: "${kind}"`));
	}
	for (const effect of cloud.matchAll(/useEffect\(\(\) => \{[\s\S]*?\n\t\}, \[/g)) {
		assert.ok(!/acts\.run|ask\(|test\(/.test(effect[0]));
	}
});
