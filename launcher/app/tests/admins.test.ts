// The administrator of the world: who is in the list, what the buttons ask for, why it did not come out (src\admins.ts).
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { AdminView, Character } from "../src/admins.ts";
import type { ProjectState, StepFailure } from "../src/project.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { adminShown, BOTS_COMMAND, mayAsk, NAME, REFUSALS, refusalOf, rowOf } = await import("../src/admins.ts");
const { demoVoice, VOICE_DEMOS, adminsOf } = await import("../src/demoVoice.ts");
const { translate, isWordKey } = await import("../src/i18n/index.ts");
const { adminRu } = await import("../src/i18n/adminRu.ts");
const { adminEn } = await import("../src/i18n/adminEn.ts");

const project = (path: string) => readFileSync(new URL(`../../../${path}`, import.meta.url), "utf8");
const page = (path: string) => readFileSync(new URL(`../src/ui/${path}`, import.meta.url), "utf8");

const KAIN: Character = { name: "Kain", level: 40, admin: true, online: false, banned: false };
const AELIS: Character = { name: "Aelis", level: 0, admin: false, online: true, banned: false };
const VIEW: AdminView = { known: "unknown", list: null, work: null, failure: null, done: null, locked: null };
const failed = (details: string | null, kind: StepFailure["kind"] = "failed"): StepFailure => ({ kind, details });
const words = (view: AdminView) => adminShown(view).lines.map(({ word }) => word);

test("nobody has looked: only the button that asks for the list", () => {
	assert.deepEqual(adminShown(VIEW), { rows: [], lines: [], refusal: null, look: { word: "admin.look", goes: false }, command: false });
	assert.equal(mayAsk(VIEW, null), true);
	assert.equal(mayAsk(VIEW, "wake"), false);
});

test("the list keeps the order of the step; each row has its marks and the one button it needs", () => {
	const { rows, look } = adminShown({ ...VIEW, known: "yes", list: [AELIS, KAIN, { ...AELIS, name: "Old", online: false, banned: true }] });
	assert.deepEqual(rows, [
		{ name: "Aelis", level: 0, marks: ["admin.mark.online"], button: { word: "admin.give", kind: "giveRights", goes: false }, note: null },
		{ name: "Kain", level: 40, marks: ["admin.mark.admin"], button: { word: "admin.take", kind: "takeRights", goes: false }, note: null },
		// The step does not give rights to a banned one.
		{ name: "Old", level: 0, marks: ["admin.mark.banned"], button: null, note: null },
	]);
	assert.equal(look?.word, "admin.again");
	assert.deepEqual(words({ ...VIEW, known: "no", list: [] }), ["admin.empty"]);
});

test("a name the step does not take stands in the list with a word why it has no button; the rest keep theirs", () => {
	const odd = ["Ведьмак", "Dark_Elf", "Каin", "a b", "", "a".repeat(36), "Kain\n"];
	assert.deepEqual(["Kain", "0", "a".repeat(35), ...odd].map((name) => NAME.test(name)), [true, true, true, ...odd.map(() => false)]);
	const list = [{ ...KAIN, name: "Ведьмак" }, KAIN, { ...AELIS, name: "Dark_Elf", banned: true }];
	const { rows, look } = adminShown({ ...VIEW, known: "yes", list });
	assert.deepEqual(rows.map(({ name, button, note }) => [name, button?.word ?? null, note]), [["Ведьмак", null, "admin.strangeName"], ["Kain", "admin.take", null], ["Dark_Elf", null, "admin.strangeName"]]);
	assert.deepEqual(rows[0]?.marks, ["admin.mark.admin"]);
	assert.equal(look?.word, "admin.again");
	assert.match(page("AdminCard.tsx"), /\{note && <span[^>]*>\{t\(note\)\}<\/span>\}/);
	// The pattern is the one of the step, and nobody else on the pages has it.
	assert.ok(project("setup/38_admin_rights.ps1").includes(NAME.source.replace("$", "\\z")));
	assert.match(project("launcher/app/src-tauri/src/admin_rights.rs"), /const NAME_LENGTH: usize = 35;/);
});

test("while the step works every button is closed, and the row it works at says so", () => {
	const work = { kind: "give", name: "Aelis" } as const;
	const view: AdminView = { ...VIEW, list: [KAIN, AELIS], work, done: { kind: "take", name: "Kain" }, failure: failed("no such character") };
	assert.equal(mayAsk(view, null), false);
	assert.deepEqual([rowOf(AELIS, work).button?.goes, rowOf(KAIN, work).button?.goes], [true, false]);
	// Neither the last success nor the last refusal stands beside it.
	assert.deepEqual([words(view), adminShown(view).refusal, adminShown(view).look?.goes], [[], null, false]);
	assert.equal(adminShown({ ...VIEW, work: { kind: "list" } }).look?.goes, true);
});

test("what came of it: come in again, and the command for the bots only as something that can be done", () => {
	const given = adminShown({ ...VIEW, known: "yes", list: [KAIN], done: { kind: "give", name: "Kain" } });
	assert.deepEqual([given.lines, given.command], [[{ word: "admin.given", args: { name: "Kain" }, tone: "ok" }], true]);
	const taken = adminShown({ ...VIEW, known: "no", list: [AELIS], done: { kind: "take", name: "Aelis" } });
	assert.deepEqual([taken.lines[0]?.word, taken.command], ["admin.taken", false]);
	assert.equal(adminShown({ ...VIEW, done: { kind: "give", name: "Kain" }, failure: failed("no such character") }).command, false);
	const guide = project("docs/GUIDE.md");
	assert.ok(guide.includes("//aibot roster"));
	assert.equal(BOTS_COMMAND, "//aibot roster 10");
	const said = translate("ru", "admin.command", { command: BOTS_COMMAND });
	assert.match(said, /\/\/aibot roster 10.*может добавить/);
	// The other way to the bots, without an administrator, is named first, by its button.
	for (const language of ["ru", "en"] as const) {
		const text = translate(language, "admin.command", { command: BOTS_COMMAND });
		assert.ok(text.indexOf(translate(language, "population.go")) < text.indexOf(BOTS_COMMAND) && text.includes(translate(language, "population.go")), language);
	}
});

test("every refusal of step 38 has its words, and an unknown one keeps those of the step", () => {
	// By the contract, letter by letter.
	const contract = [
		"the character is in the game",
		"no such character",
		"the character is banned",
		"the name is not a character name",
		"the database does not answer",
		"the server is not set up",
		"step 38 already runs",
		"the project is being set up",
	];
	assert.deepEqual(REFUSALS.map(([said]) => said), contract);
	const step = project("setup/38_admin_rights.ps1");
	for (const [said, name] of REFUSALS) {
		assert.ok(step.includes(said), said);
		assert.ok(isWordKey(`admin.refused.${name}`), name);
		assert.deepEqual(refusalOf(failed(`SETUP 38 FAILED: ${said}: more words`)), { word: `admin.refused.${name}`, details: null });
	}
	assert.deepEqual(refusalOf(failed("SETUP 38 FAILED: something new")), { word: "admin.refused.unknown", details: "SETUP 38 FAILED: something new" });
	assert.deepEqual(refusalOf(failed(null)), { word: "admin.refused.unknown", details: null });
	assert.deepEqual((["busy", "closed", "noStep", "notStarted", "timedOut"] as const).map((kind) => refusalOf(failed(null, kind)).word), ["admin.refused.busy", "admin.refused.closed", "admin.noStep", "admin.refused.notStarted", "admin.refused.timedOut"]);
	// The step that runs already: by the kind, and by its words, which are not shown once more.
	assert.deepEqual(refusalOf(failed("SETUP 38 FAILED: step 38 already runs", "busy")), { word: "admin.refused.busy", details: null });
	assert.deepEqual(adminShown({ ...VIEW, failure: failed(null, "busy") }).refusal, { word: "admin.refused.busy", details: null });
	// A press that was not begun goes before the older words of the step.
	assert.equal(adminShown({ ...VIEW, failure: failed("no such character") }, failed(null, "busy")).refusal?.word, "admin.refused.busy");
});

test("locked: by the work on the server for a while, by an older project for good", () => {
	const updating = adminShown({ ...VIEW, list: [KAIN], locked: "updating" });
	assert.deepEqual([updating.lines[0]?.word, updating.look?.word, mayAsk({ ...VIEW, locked: "updating" }, null)], ["admin.updating", "admin.again", false]);
	const old = adminShown({ ...VIEW, locked: "noStep" });
	assert.deepEqual([old.lines[0]?.word, old.look], ["admin.noStep", null]);
});

test("the administrator is only in Settings: nothing of it on Home", () => {
	assert.match(page("Settings.tsx"), /<AdminCard /);
	for (const file of ["Home.tsx", "VoiceCard.tsx", "StopLoading.tsx", "SleepWorld.tsx"]) {
		assert.doesNotMatch(page(file), /admin|giveRights|listCharacters/i, file);
	}
	// The step is run only by a press.
	assert.doesNotMatch(page("AdminCard.tsx"), /useEffect/);
});

test("the words are for a beginner", () => {
	assert.deepEqual(Object.keys(adminRu).sort(), Object.keys(adminEn).sort());
	for (const [key, said] of [...Object.entries(adminRu), ...Object.entries(adminEn)]) {
		assert.doesNotMatch(said, /accesslevel|\bGM\b|\bГМ\b|процесс|шаг|\bstep\b|sql|mariadb/i, key);
	}
	assert.match(translate("ru", "admin.about"), /рейды.*рейтинге/);
	assert.match(translate("ru", "admin.outside"), /не в игре/);
	assert.match(translate("ru", "admin.empty"), /войдите в игру, создайте персонажа и выйдите к выбору персонажа/);
});

test("the demo: nobody, a list, a refusal; its buttons work", async (t) => {
	const view = (name: string) => adminsOf(VOICE_DEMOS[name]!)!;
	assert.deepEqual([view("adminUnknown").list, view("adminEmpty").list, view("adminList").list?.length], [null, [], 4]);
	assert.equal(adminShown(view("adminOnline")).refusal?.word, "admin.refused.online");
	assert.equal(adminShown(view("adminOdd")).refusal?.word, "admin.refused.unknown");
	assert.deepEqual(adminShown(view("adminNames")).rows.map(({ note }) => note !== null), [true, true, false, false, false, false]);
	assert.equal(adminsOf(VOICE_DEMOS.loadsFresh!), null);
	const real = Date.now;
	let late = 0;
	Date.now = () => real() + late;
	t.after(() => (Date.now = real));
	const press = async (command: "give_rights" | "take_rights" | "list_characters", name: string, who?: string) => {
		late = 0;
		const began = await demoVoice(command, { name: who }, name, { admins: view(name) } as ProjectState);
		const goes = (await began!.next("project_state")).admins!;
		late = 60_000;
		return { goes, after: (await began!.next("project_state")).admins! };
	};
	const given = await press("give_rights", "adminList", "Bramblewood");
	assert.deepEqual(given.goes.work, { kind: "give", name: "Bramblewood" });
	assert.deepEqual([given.after.done, given.after.list?.find(({ name }) => name === "Bramblewood")?.admin], [{ kind: "give", name: "Bramblewood" }, true]);
	assert.equal((await press("take_rights", "adminList", "Kain")).after.known, "no");
	assert.equal(refusalOf((await press("give_rights", "adminList", "Aelis")).after.failure!).word, "admin.refused.online");
	assert.equal((await press("list_characters", "adminUnknown")).after.list?.length, 4);
});
