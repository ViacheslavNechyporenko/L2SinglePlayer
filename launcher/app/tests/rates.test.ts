// The rates of the world (src\rates.ts). The rule of the drop is held against the function of the setup itself, the numbers of the
// preset "project" against step 10, the list of the keys against the core.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import {
	isBlank,
	NO_DRAFT,
	PARITY_KEYS,
	parityOf,
	PRESET_NAMES,
	presetDraft,
	presetOf,
	problemOf,
	RATE_KEYS,
	roundRate,
	settled,
	switchParity,
	typeRate,
	viewRates,
	type RatesDraft,
	type RateValues,
} from "../src/rates.ts";

const read = (path: string) => readFileSync(new URL(`../${path}`, import.meta.url), "utf8").replaceAll("\r\n", "\n");
const STEP_10 = read("../../setup/10_server_rules.ps1");

/** What step 10 writes on a new server. */
const PROJECT: RateValues = {
	RateXp: "25",
	RateSp: "25",
	RatePartyXp: "1",
	RatePartySp: "1",
	PetXpRate: "1",
	ADENA: "25",
	...parityOf(25),
	DropMaxOccurrencesNormal: "2",
	RateQuestRewardXP: "2",
	RateQuestRewardSP: "2",
	RateQuestRewardAdena: "2",
	RateQuestReward: "1",
	RaidDropChanceMultiplier: "2",
	RaidDropAmountMultiplier: "1",
	RateDropManor: "3",
};
const type = (values: RateValues, draft: RatesDraft, pairs: RateValues) =>
	Object.entries(pairs).reduce((last, [key, text]) => typeRate(values, last, key as keyof RateValues, text), draft);
/** What the rule changes in the file of the project: a number that stays the same does not go into the step. */
const byRule = (experience: number) =>
	Object.fromEntries(Object.entries(parityOf(experience)).filter(([key, value]) => PROJECT[key as keyof RateValues] !== value));
/** The file after the step has written the changes. */
const saved = (values: RateValues, draft: RatesDraft): RateValues => ({ ...values, ...viewRates(values, draft).changes });

test("the keys of the core", () => {
	const core = /pub const KEYS: \[&str; \d+\] = \[([^\]]+)\]/.exec(read("src-tauri/src/server_rates.rs"))![1]!;
	const keys = [...core.matchAll(/"(\w+)"|\bADENA\b/g)].map(([word, key]) => key ?? word);
	assert.equal(keys.length, 18);
	assert.deepEqual([...RATE_KEYS].sort(), keys.sort());
});

test("the drop and the spoil by the rule of the setup itself", () => {
	const source = /^function Get-L2ParityRates \{\n[\s\S]+?\n\}\n/m.exec(STEP_10)![0];
	const rates = [0.0001, 0.5, 1, 1.5, 2, 2.4, 3, 5, 6.25, 7, 10, 12.34, 25, 30.25, 50, 99.9999, 100, 777, 1000, 10_000];
	const folder = mkdtempSync(join(tmpdir(), "l2sp-rates-"));
	try {
		const file = join(folder, "parity.ps1");
		writeFileSync(file, `${source}\nforeach ($one in '${rates.join(",")}'.Split(',')) { (Get-L2ParityRates $one).Values -join ' ' }\n`);
		const answer = execFileSync("powershell.exe", ["-NoProfile", "-ExecutionPolicy", "Bypass", "-File", file], { encoding: "utf8" });
		const mine = rates.map((rate) => PARITY_KEYS.map((key) => parityOf(rate)[key]).join(" "));
		assert.deepEqual(answer.trim().split(/\r?\n/), mine);
	} finally {
		rmSync(folder, { recursive: true });
	}
});

test("the preset \"project\" has the numbers of step 10", () => {
	// Every value of its table, the adena in the list of the items.
	const table = STEP_10.slice(STEP_10.indexOf("$rates = "), STEP_10.indexOf("$rates = ") + 3000);
	for (const [key, value] of Object.entries(PROJECT)) {
		if (key === "ADENA") {
			assert.ok(table.includes(`'DropAmountMultiplierByItemId' = "57,${value};`));
		} else if (key === "DropMaxOccurrencesNormal") {
			assert.ok(!STEP_10.includes(key), "the step leaves the default of the core");
		} else {
			assert.ok(table.includes(`'${key}' = '${value}'`), key);
		}
	}
	assert.equal(presetOf(PROJECT, NO_DRAFT), "project");
	assert.deepEqual(presetDraft(PROJECT, "project"), NO_DRAFT, "nothing to change");
});

test("the file alone", () => {
	const view = viewRates(PROJECT, NO_DRAFT);
	assert.deepEqual([view.parity, view.changes, view.wrong], [true, {}, []]);
	assert.equal(view.fields.PetXpRate.text, "25", "the total rate, not the multiplier");
	assert.ok(RATE_KEYS.every((key) => view.fields[key].was === null));
	assert.deepEqual(PARITY_KEYS.map((key) => view.fields[key].closed), Array(4).fill("parity"));
	const odd = viewRates({ RateXp: "3.", RateSp: "lots", RatePartyXp: "0.66666667", RatePartySp: "2", ADENA: "" }, NO_DRAFT);
	assert.deepEqual([odd.parity, odd.changes, odd.wrong], [null, {}, []], "what is not touched stops nobody");
	assert.deepEqual([odd.fields.RateXp.text, odd.fields.RateSp.text, odd.fields.RatePartyXp.text], ["3", "lots", "2"]);
	assert.equal(odd.fields.RatePartySp.closed, "base");
	assert.deepEqual([odd.fields.RateDropManor.closed, odd.fields.RateDropManor.text], ["absent", ""]);
	assert.equal(odd.fields.ADENA.closed, null, "an empty value can be put right");
	assert.deepEqual(viewRates({ RateSp: "lots" }, type({ RateSp: "lots" }, NO_DRAFT, { RateSp: "5" })).changes, { RateSp: "5" });
});

test("a typed number", () => {
	const problems: [string, string][] = [
		["", "number"],
		["x", "number"],
		["-1", "number"],
		["1e3", "number"],
		["1.", "number"],
		["1,2,3", "number"],
		["10000.1", "tooBig"],
		["99999999", "tooBig"],
		["1.12345", "digits"],
	];
	for (const [text, problem] of problems) {
		assert.equal(problemOf("RateXp", text), problem, text);
		const view = viewRates(PROJECT, typeRate(PROJECT, NO_DRAFT, "RateXp", text));
		assert.deepEqual([view.changes, view.wrong], [{}, ["RateXp"]], text);
		assert.equal(view.fields.PetXpRate.closed, "base");
	}
	for (const [key, text, problem] of [["RateDropManor", "1.5", null], ["RateDropManor", "0", null], ["DropMaxOccurrencesNormal", "0", null], ["RaidDropAmountMultiplier", "1.666666", null], ["RateXp", "0", null], ["ADENA", " 2,5 ", null], ["RateXp", "10000", null]] as const) {
		assert.equal(problemOf(key, text), problem, `${key} ${text}`);
	}
	assert.deepEqual(viewRates(PROJECT, type(PROJECT, NO_DRAFT, { ADENA: "0002,50" })).changes, { ADENA: "2.5" });
	// The same number in other letters is no change, and the old text again is no draft at all.
	assert.deepEqual(viewRates(PROJECT, type(PROJECT, NO_DRAFT, { ADENA: "25.0" })).changes, {});
	assert.deepEqual(type(PROJECT, NO_DRAFT, { ADENA: "2", RateXp: "7" }).typed, { ADENA: "2", RateXp: "7" });
	assert.ok(isBlank(type(PROJECT, type(PROJECT, NO_DRAFT, { ADENA: "2" }), { ADENA: "25" })));
});

test("the experience takes the party, the pet, the drop and the spoil with it", () => {
	const draft = type(PROJECT, NO_DRAFT, { RateXp: "10" });
	const { fields, changes } = viewRates(PROJECT, draft);
	assert.deepEqual([fields.RatePartyXp.text, fields.PetXpRate.text, fields.RatePartySp.text], ["10", "10", "25"]);
	assert.equal(fields.PetXpRate.was, "25", "it changes for the player, though its multiplier stays");
	assert.deepEqual(changes, { RateXp: "10", ...byRule(10) });
	assert.ok(isBlank(settled(saved(PROJECT, draft), draft)));
	// A party of its own keeps its share of the experience.
	const shares = { ...PROJECT, RateXp: "3", ...parityOf(3), RatePartyXp: "1.66666667" };
	assert.equal(viewRates(shares, NO_DRAFT).fields.RatePartyXp.text, "5");
	assert.equal(viewRates(shares, type(shares, NO_DRAFT, { RateXp: "6" })).fields.RatePartyXp.text, "10");
});

test("the total rate of a party and of a pet becomes a multiplier", () => {
	const both = type(PROJECT, NO_DRAFT, { RateXp: "3", RatePartyXp: "5", PetXpRate: "1" });
	assert.deepEqual(viewRates(PROJECT, both).changes, { RateXp: "3", RatePartyXp: "1.66666667", PetXpRate: "0.33333333", ...byRule(3) });
	// Typed before its base it stays what was typed.
	const other = type(PROJECT, NO_DRAFT, { RatePartyXp: "5", RateXp: "3" });
	assert.equal(viewRates(PROJECT, other).changes.RatePartyXp, "1.66666667");
	assert.ok(isBlank(settled(saved(PROJECT, both), both)));
	const half = { ...PROJECT, RateXp: "0.5" };
	assert.deepEqual(viewRates(half, type(half, NO_DRAFT, { RatePartyXp: "10000" })).wrong, ["RatePartyXp"], "the multiplier is too big");
	// 16.6667 on the page is 0.66666667 in the file: typed again, it changes nothing.
	const third = { ...PROJECT, RatePartyXp: "0.66666667" };
	assert.equal(viewRates(third, NO_DRAFT).fields.RatePartyXp.text, "16.6667");
	assert.deepEqual(viewRates(third, type(third, NO_DRAFT, { RatePartyXp: "16,6667" })).changes, {});
	// Any total comes back from the file as it was typed.
	for (const base of ["1", "1.3", "3", "7", "25", "77.7777", "999", "3333", "9999", "10000"]) {
		for (const typed of ["1", "1.0001", "1.6667", "2.3456", "49.9999", "1234.5678", "9999.9999"]) {
			const draft = type(PROJECT, NO_DRAFT, { RateXp: base, PetXpRate: typed });
			if (viewRates(PROJECT, draft).wrong.length === 0) {
				const after = saved(PROJECT, draft);
				assert.deepEqual([viewRates(after, NO_DRAFT).fields.PetXpRate.text, isBlank(settled(after, draft))], [typed, true], `${typed} over ${base}`);
			}
		}
	}
});

test("a part of a piece is nothing", () => {
	// A file somebody has put a fraction in: it is not touched, only told about.
	const brokenOf = (key: keyof RateValues, text: string) => viewRates({ ...PROJECT, SpoilDropAmountMultiplier: "7", [key]: text }, NO_DRAFT).fields[key].broken;
	for (const key of ["DeathDropAmountMultiplier", "SpoilDropAmountMultiplier", "RaidDropAmountMultiplier", "RateQuestReward"] as const) {
		assert.deepEqual(["1.5", "0.5", "2", "0"].map((text) => brokenOf(key, text)), [true, true, false, false], key);
	}
	assert.equal(brokenOf("RateQuestRewardAdena", "1.5"), false, "the adena comes in heaps");
	assert.ok(RATE_KEYS.every((key) => viewRates(PROJECT, NO_DRAFT).fields[key].broken === false));
});

test("an amount is rounded to the nearest whole number", () => {
	const own = { ...PROJECT, DeathDropAmountMultiplier: "7", SpoilDropAmountMultiplier: "7", RateQuestReward: "7", RaidDropAmountMultiplier: "7", DropMaxOccurrencesNormal: "7", RateDropManor: "7" };
	const whole = ["DeathDropAmountMultiplier", "SpoilDropAmountMultiplier", "RaidDropAmountMultiplier", "RateQuestReward", "DropMaxOccurrencesNormal", "RateDropManor"] as const;
	for (const key of whole) {
		for (const [text, number] of [["0", "1"], ["0.4", "1"], ["0,5", "1"], ["1.4999", "1"], ["1,5", "2"], ["2.5", "3"], ["24.5", "25"], ["9999.6", "10000"]] as const) {
			const draft = type(own, NO_DRAFT, { [key]: text });
			const { fields, changes, wrong } = viewRates(own, draft);
			assert.deepEqual([changes, wrong, fields[key].rounded, fields[key].broken, fields[key].was], [{ [key]: number }, [], number, false, "7"], `${key} ${text}`);
			assert.deepEqual(roundRate(own, draft, key).typed, { [key]: number }, "the field shows it when it is left");
			assert.ok(isBlank(settled(saved(own, draft), draft)), "saved with Enter, the fraction is no change any more");
		}
		// Rounded to what the file says: nothing to save.
		const same = type(own, NO_DRAFT, { [key]: "7.2" });
		assert.deepEqual([viewRates(own, same).changes, viewRates(own, same).fields[key].was, isBlank(roundRate(own, same, key))], [{}, null, true], key);
	}
	// The other rates keep their fraction, and what is wrong is left as it is typed.
	for (const [key, text] of [["RateXp", "1.5"], ["ADENA", "1,5"], ["DeathDropChanceMultiplier", "3.3333"], ["RateQuestRewardAdena", "1.5"], ["RateDropManor", "x"]] as const) {
		const draft = type(own, NO_DRAFT, { [key]: text });
		assert.deepEqual([viewRates(own, draft).fields[key].rounded, roundRate(own, draft, key)], [null, draft], key);
	}
	// The preset is told by the number that will be written.
	assert.equal(presetOf(PROJECT, type(PROJECT, NO_DRAFT, { RateDropManor: "2.7" })), "project");
});

test("no rate is below one", () => {
	const off = switchParity(PROJECT, NO_DRAFT, false);
	for (const key of RATE_KEYS) {
		for (const text of ["0", "0,0", "0.4", "0.9999"]) {
			const draft = type(PROJECT, off, { [key]: text });
			const view = viewRates(PROJECT, draft);
			assert.deepEqual([view.fields[key].rounded, view.wrong, roundRate(PROJECT, draft, key).typed[key] ?? PROJECT[key]], ["1", [], "1"], `${key} ${text}`);
			const after = saved(PROJECT, draft);
			assert.equal(viewRates(after, NO_DRAFT).fields[key].text, "1");
			assert.equal(settled(after, draft).typed[key], undefined, key);
		}
	}
	// What counts from the experience takes the number that will be written.
	const { fields, changes } = viewRates(PROJECT, type(PROJECT, NO_DRAFT, { RateXp: "0.5" }));
	assert.deepEqual([fields.RatePartyXp.text, changes], ["1", { RateXp: "1", ...byRule(1) }]);
	// A party with a share of the experience does not follow it below one either.
	const shares = { ...PROJECT, RatePartyXp: "0.4" };
	const low = type(shares, NO_DRAFT, { RateXp: "2" });
	assert.deepEqual([viewRates(shares, low).fields.RatePartyXp.text, viewRates(shares, low).changes.RatePartyXp], ["1", "0.5"]);
	assert.ok(isBlank(settled(saved(shares, low), low)));
	// Every number of the rule is a rate too.
	for (let experience = 1; experience <= 120; experience += 0.05) {
		assert.ok(Object.values(parityOf(experience)).every((value) => Number(value) >= 1), String(experience));
	}
	// The file of somebody who wants less is not touched.
	const less = { ...PROJECT, RateXp: "0.5", ADENA: "0" };
	assert.deepEqual([viewRates(less, NO_DRAFT).changes, viewRates(less, NO_DRAFT).fields.RateXp.text], [{}, "0.5"]);
});

test("the switch of the drop and the spoil", () => {
	const off = switchParity(PROJECT, NO_DRAFT, false);
	assert.deepEqual([viewRates(PROJECT, off).parity, viewRates(PROJECT, off).changes], [false, {}]);
	assert.deepEqual(viewRates(PROJECT, type(PROJECT, off, { RateXp: "10" })).changes, { RateXp: "10" }, "they stay behind now");
	assert.ok(isBlank(switchParity(PROJECT, off, true)));
	// Off after the experience was changed: the numbers that were seen stay.
	const later = switchParity(PROJECT, type(PROJECT, NO_DRAFT, { RateXp: "10" }), false);
	assert.deepEqual(viewRates(PROJECT, later).changes, { RateXp: "10", ...byRule(10) });
	assert.equal(viewRates(PROJECT, later).fields.SpoilDropAmountMultiplier.closed, null);
	// A file with its own numbers: off at first, on it takes the rule.
	const own = { ...PROJECT, SpoilDropAmountMultiplier: "7" };
	assert.equal(viewRates(own, NO_DRAFT).parity, false);
	const on = switchParity(own, NO_DRAFT, true);
	assert.deepEqual(viewRates(own, on).changes, { SpoilDropAmountMultiplier: "25" });
	assert.ok(isBlank(settled(saved(own, on), on)));
	assert.equal(viewRates(PROJECT, type(PROJECT, NO_DRAFT, { RateXp: "" })).fields.SpoilDropAmountMultiplier.text, "", "no experience - nothing to count from");
});

test("a preset fills all of the fields", () => {
	const own = { ...PROJECT, RateXp: "7", RatePartyXp: "2", PetXpRate: "0.5", SpoilDropAmountMultiplier: "3", RateDropManor: "9", DropMaxOccurrencesNormal: "5" };
	assert.equal(presetOf(own, NO_DRAFT), null);
	for (const name of PRESET_NAMES) {
		const draft = presetDraft(own, name);
		assert.equal(presetOf(own, draft), name);
		const after = saved(own, draft);
		assert.equal(presetOf(after, NO_DRAFT), name);
		assert.ok(isBlank(settled(after, draft)), name);
		// Every field may be changed after it.
		const changed = type(own, draft, { ADENA: "3" });
		assert.deepEqual([presetOf(own, changed), viewRates(own, changed).changes.ADENA], [null, "3"]);
	}
	const retail = saved(own, presetDraft(own, "retail"));
	assert.ok(RATE_KEYS.every((key) => retail[key] === (key === "DropMaxOccurrencesNormal" ? "2" : "1")));
	assert.deepEqual(saved(own, presetDraft(own, "project")), PROJECT);
	// A key the file does not have is never sent: the step would refuse all of them.
	const short: RateValues = { RateXp: "1", SpoilDropAmountMultiplier: "1" };
	const draft = presetDraft(short, "project");
	assert.deepEqual(viewRates(short, draft).changes, { RateXp: "25", SpoilDropAmountMultiplier: "25" });
	assert.ok(isBlank(settled(saved(short, draft), draft)));
});

test("somebody else has changed the file", () => {
	const draft = type(PROJECT, NO_DRAFT, { RateXp: "10", ADENA: "50" });
	const next = settled({ ...PROJECT, ADENA: "50" }, draft);
	assert.deepEqual(next.typed, { RateXp: "10" }, "what is typed stays until it is in the file");
	const wrong = type(PROJECT, NO_DRAFT, { RateXp: "abc" });
	assert.deepEqual(settled(PROJECT, wrong), wrong);
});
