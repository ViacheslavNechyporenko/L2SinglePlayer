// The live world on the screens "Settings" and "Intelligence" (ADR-2001): one action at a time, what the page may ask, and the
// readers of the parts. The core has the other half: src-tauri\src\world_action.rs and its tests.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { mock, test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const {
	Actor,
	botsOf,
	cloudMode,
	countOf,
	guideActs,
	helperState,
	isOn,
	lineOf,
	modelsOf,
	modeValues,
	nextPeriod,
	priceProblem,
	priceText,
	shareOf,
	signsCan,
	spanOf,
} = await import("../src/worldState.ts");
const { demoWorld } = await import("../src/demoWorld.ts");
type World = typeof import("../src/worldState.ts");
type Action = import("../src/worldState.ts").WorldAction;
type Answer = import("../src/worldState.ts").WorldAnswer;
type Guide = Parameters<World["guideActs"]>[0];

const SAVED: Answer = { outcome: { kind: "saved" }, warning: null, data: null };

function actor(send: (action: Action) => Promise<Answer>) {
	const busy: (string | null)[] = [];
	let looks = 0;
	const one = new Actor({ send, onBusy: (kind) => busy.push(kind), changed: () => looks++ });
	return { act: (action: Action) => one.act(action), busy, looks: () => looks };
}

test("one action at a time: the second is refused at once and not sent; the next one goes", async () => {
	const sent: string[] = [];
	let finish = (_: Answer) => {};
	const { act, busy, looks } = actor((action) => {
		sent.push(action.kind);
		return new Promise((done) => (finish = done));
	});
	const first = act({ kind: "cloudTest", strong: true });
	assert.deepEqual(await act({ kind: "powers", on: true }), { kind: "rejected", reason: "busy" });
	assert.deepEqual([sent, busy, looks()], [["cloudTest"], ["cloudTest"], 0]);
	finish({ ...SAVED, data: { line: "OK" } });
	assert.deepEqual(await first, { kind: "answered", ...SAVED, data: { line: "OK" } });
	assert.deepEqual([busy, looks()], [["cloudTest", null], 1]);
	const next = act({ kind: "powers", on: true });
	finish(SAVED);
	assert.equal((await next).kind, "answered");
	assert.deepEqual(sent, ["cloudTest", "powers"]);
});

test("a new look after what may have changed the world, refused and unknown too; not after a read or what was not sent", async () => {
	for (const [action, outcome, looks] of [
		[{ kind: "botsLocal" }, "saved", 1],
		[{ kind: "botsLocal" }, "refused", 1],
		[{ kind: "botsLocal" }, "unknown", 1],
		[{ kind: "bots" }, "saved", 0],
		[{ kind: "cloudModels" }, "saved", 0],
	] as const) {
		const answer = { ...SAVED, outcome: outcome === "refused" ? { kind: outcome, text: "no" } : { kind: outcome } } as Answer;
		const one = actor(async () => answer);
		assert.deepEqual(await one.act(action), { kind: "answered", ...answer });
		assert.equal(one.looks(), looks, `${action.kind} ${outcome}`);
	}
	const one = actor(() => Promise.reject("notAnAction"));
	assert.deepEqual(await one.act({ kind: "signsOpen" }), { kind: "rejected", reason: "notAnAction" });
	assert.deepEqual([one.busy, one.looks()], [["signsOpen", null], 0], "it is not busy for ever");
	// The command that breaks at once does not throw either.
	const broken = actor(() => {
		throw new Error("no core");
	});
	assert.deepEqual(await broken.act({ kind: "signsOpen" }), { kind: "rejected", reason: "Error: no core" });
});

test("the hook asks once for everything: one poll, one source of the parts, an action that changes is a command", () => {
	const source = readFileSync(new URL("../src/worldState.ts", import.meta.url), "utf8");
	const hook = source.slice(source.indexOf("export function useWorldState"));
	assert.equal([...hook.matchAll(/new SettingsPoll\(/g)].length, 1);
	assert.equal([...hook.matchAll(/core\.settings\(\)/g)].length, 1);
	assert.match(hook, /READS\.includes\(action\.kind\) \? ask\(\) : answers\.current\.ofCommand\(ask\)/);
	const uses = ["App.tsx", "ui/Settings.tsx", "ui/WebPage.tsx"].map((file) => readFileSync(new URL(`../src/${file}`, import.meta.url), "utf8"));
	assert.equal([...uses.join("\n").matchAll(/useWorldState\(/g)].length, 1, "one look for all the screens: App.tsx");
});

test("no look at the server while it encrypts the key; the clock starts again after it", () => {
	const source = readFileSync(new URL("../src/worldState.ts", import.meta.url), "utf8").replaceAll("\r\n", "\n");
	assert.match(source, /const HOLDS: [^=]+= \["cloudKey", "cloudKeyClear"\];/);
	assert.match(source, /wanted: \(\) => [^\n]*&& !HOLDS\.includes\(acting\.current\),/);
	assert.match(source, /if \(held\) \{[^}]*poll\.current\?\.written\(\);/);
});

test("the page asks for the actions of the core, all of them and no other", () => {
	const page = readFileSync(new URL("../src/worldState.ts", import.meta.url), "utf8");
	const union = page.slice(page.indexOf("export type WorldAction ="), page.indexOf("export type ActionKind"));
	const asked = new Set([...union.matchAll(/^\t\| \{ kind: "(\w+)"/gm)].map(([, kind]) => kind!));
	const core = readFileSync(new URL("../src-tauri/src/world_action.rs", import.meta.url), "utf8").replaceAll("\r\n", "\n");
	const from = core.indexOf("pub enum WorldAction {");
	const known = [...core.slice(from, core.indexOf("\n}", from)).matchAll(/^    ([A-Z]\w*)(?: \{|,)/gm)].map(([, name]) => name!);
	// Those of the sleep of the world have commands of their own (project.ts): the core refuses them here.
	const apart = [...core.slice(core.indexOf("pub fn is_of_the_sleep")).split("\n    }")[0]!.matchAll(/Self::(\w+)/g)].map(([, name]) => name!);
	assert.deepEqual(apart, ["WorldStop", "WorldRestart", "WorldCancel"]);
	assert.equal(known.length, 18 + apart.length);
	assert.deepEqual([...asked].sort(), known.filter((name) => !apart.includes(name)).map((name) => name[0]!.toLowerCase() + name.slice(1)).sort());
});

test("who may spend the cloud", () => {
	const cloud = (enabled: boolean, all: string) => ({ enabled, ini: { CloudTutorAll: all } });
	assert.equal(cloudMode(cloud(false, "true")), "off");
	assert.equal(cloudMode(cloud(true, " True ")), "all");
	assert.equal(cloudMode(cloud(true, "false")), "chosen");
	assert.equal(cloudMode({ enabled: true }), "chosen", "a server without the key");
	assert.equal(cloudMode({}), "off");
	assert.equal(cloudMode(null), null);
	for (const mode of ["off", "chosen", "all"] as const) {
		const values = modeValues(mode);
		assert.equal(cloudMode({ enabled: isOn(values.CloudEnabled), ini: values }), mode);
	}
	assert.deepEqual([isOn("TRUE"), isOn("1"), isOn(""), isOn(null), isOn(undefined)], [true, false, false, false, false]);
});

test("a spent limit: 0 is no limit, a warning from 80 percent", () => {
	assert.equal(shareOf(5, 0), null);
	assert.equal(shareOf(5, undefined), null);
	assert.deepEqual(shareOf(undefined, 10), { part: 0, level: "ok" });
	assert.deepEqual(shareOf(7.9, 10), { part: 0.79, level: "ok" });
	assert.deepEqual(shareOf(8, 10), { part: 0.8, level: "warn" });
	assert.deepEqual(shareOf(25, 10), { part: 1, level: "full" });
});

test("the voice helper, a time, the Seven Signs", () => {
	assert.deepEqual([null, {}, { helperSeenAgoSec: -1 }].map(helperState), ["never", "never", "never"]);
	assert.deepEqual([0, 10, 11].map((sec) => helperState({ helperSeenAgoSec: sec })), ["alive", "alive", "silent"]);
	assert.deepEqual(spanOf(3_125.9), { days: 2, hours: 4, minutes: 5 });
	assert.deepEqual(spanOf(0), { days: 0, hours: 0, minutes: 0 });
	assert.deepEqual([spanOf(-1), spanOf(null), spanOf(Number.NaN)], [null, null, null]);
	assert.deepEqual(signsCan(null), { open: false, next: false, keeper: false });
	assert.deepEqual(signsCan({ open: false }), { open: true, next: true, keeper: false });
	assert.deepEqual(signsCan({ open: true, keeper: true }), { open: false, next: false, keeper: true });
	assert.deepEqual([0, 1, 2, 3, 4, 1.5].map((period) => nextPeriod({ period })), [1, 2, 3, 0, null, null]);
	assert.equal(nextPeriod({}), null);
});

test("prices: -1 is no price and not a gift", () => {
	assert.deepEqual([-1, 0, null, undefined].map(priceText), [null, null, null, null]);
	assert.deepEqual([999, 12_500, 1_234_567].map(priceText), ["999", "12\u00a0500", "1\u00a0234\u00a0567"]);
	assert.equal(priceProblem(" ", 100), "empty");
	for (const bad of ["1.5", "-5", "x", "12345678901", "1 000"]) {
		assert.equal(priceProblem(bad, 100), "notWhole", bad);
	}
	assert.equal(priceProblem("0", -1), "zero");
	assert.equal(priceProblem("99", 100), "belowRef");
	assert.equal(priceProblem(" 100 ", 100), null);
	assert.equal(priceProblem("1", -1), null, "no price of reference");
	assert.equal(priceProblem("1", undefined), null);
});

test("the guides of the agent", () => {
	const guide = (state?: string): Guide => ({ kind: "quest", id: 1, state });
	assert.deepEqual(guideActs(guide("READY")), ["approve", "reject", "again"]);
	assert.deepEqual(guideActs(guide("APPROVED")), ["reject", "again"]);
	assert.deepEqual(guideActs(guide("REJECTED")), ["approve", "again"]);
	assert.deepEqual(guideActs(guide("DRAFT")), ["approve", "reject"]);
	assert.deepEqual(guideActs(guide()), ["approve", "reject", "again"]);
	assert.deepEqual([countOf(3), countOf(["a", "b"]), countOf(null), countOf(undefined)], [3, 2, 0, 0]);
});

test("the answers of the actions: what is not there is not made up", () => {
	assert.equal(botsOf(null), null);
	assert.equal(botsOf({ clouds: 2 }), null);
	const bots = botsOf({ bots: [{ name: "Aldo", cloud: true }, null, { level: 5 }], restUsd: 0.5 });
	assert.deepEqual(bots, { bots: [{ name: "Aldo", cloud: true }], clouds: 1, restTokens: 0, restUsd: 0.5 });
	assert.equal(botsOf({ bots: [], clouds: 0 })!.clouds, 0);
	assert.deepEqual([lineOf(null), lineOf({ line: " " }), lineOf({ line: 5 }), lineOf({ line: "OK: 1 s" })], [null, null, null, "OK: 1 s"]);
	assert.deepEqual([modelsOf(null), modelsOf({ models: "a" }), modelsOf({ models: ["a", 1, "b"] })], [[], [], ["a", "b"]]);
});

test("the demo has every part, enough of each, and answers every action", async () => {
	mock.timers.enable({ apis: ["setTimeout"] });
	const values: Record<string, string> = { GmShop: "true", SignsAlwaysOpen: "false" };
	const world = demoWorld(new URLSearchParams(), (key) => values[key] ?? null);
	const act = async (action: Action): Promise<Answer> => {
		const answer = world.act(action);
		mock.timers.tick(10_000);
		return answer;
	};
	const names = readFileSync(new URL("../src-tauri/src/module_api.rs", import.meta.url), "utf8");
	const list = names.slice(names.indexOf("pub const PARTS"));
	const parts = [...list.slice(0, list.indexOf(";")).matchAll(/"(\w+)"/g)].map(([, name]) => name!);
	assert.deepEqual(Object.keys(world.parts()).sort(), parts.sort());
	assert.deepEqual(world.parts().agent!.guides!.map(({ state }) => state), ["READY", "TRIAL", "APPROVED"]);
	const bots = botsOf((await act({ kind: "bots" })).data)!;
	assert.deepEqual([bots.bots.length, bots.clouds, bots.bots.filter((bot) => bot.led).length], [60, 2, 1]);
	assert.equal(new Set(bots.bots.map((bot) => bot.name)).size, 60);

	const actions: Action[] = [
		{ kind: "botCloud", name: "Brinmar", cloud: true },
		{ kind: "botLead", name: "Brinmar", lead: true },
		{ kind: "cloudTest", strong: false },
		{ kind: "cloudModels" },
		{ kind: "usageReset" },
		{ kind: "powers", on: true },
		{ kind: "companionRelease", name: "Claude" },
		{ kind: "puppetRelease", owner: "Hero", name: "Town Guard" },
		{ kind: "agent", act: "approve", id: 9001 },
		{ kind: "agent", act: "quest", id: 7 },
		{ kind: "trader", op: "off", id: 9201 },
		{ kind: "trader", op: "price", id: 9201, price: "500" },
		{ kind: "trader", op: "add", id: 5 },
		{ kind: "trader", op: "remove", id: 5 },
		{ kind: "signsOpen" },
		{ kind: "signsNext" },
		{ kind: "crystalsReload" },
		{ kind: "cloudSettings", values: modeValues("all") },
		{ kind: "botsLocal" },
		{ kind: "cloudKeyClear" },
		{ kind: "cloudKey", key: "demo" },
	];
	for (const action of actions) {
		assert.equal((await act(action)).outcome.kind, "saved", JSON.stringify(action));
	}
	const now = world.parts();
	assert.equal(cloudMode(now.cloud), "all");
	assert.deepEqual([now.modes!.powers, now.puppets!.length, now.agent!.guides![0]!.state, now.signs!.period], [true, 1, "APPROVED", 2]);
	assert.deepEqual(now.traders!.goods!.map(({ id, on, price }) => [id, on, price])[0], [9201, false, 500]);
	assert.equal((await act({ kind: "trader", op: "price", id: 9201, price: "1" })).outcome.kind, "refused");
	values.SignsAlwaysOpen = "true";
	values.GmShop = "false";
	assert.equal(world.parts().signs!.keeper, true);
	assert.equal(world.parts().traders!.open, true);
	assert.equal((await act({ kind: "signsNext" })).outcome.kind, "refused");
	const old = demoWorld(new URLSearchParams("world=old&action=refused"), () => null);
	assert.equal(old.parts().signs, undefined);
	mock.timers.reset();
});
