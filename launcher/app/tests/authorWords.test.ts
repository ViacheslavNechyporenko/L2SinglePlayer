// The author's words in src\i18n\author.ru.json against his page settings.js, and against the launcher's own words.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
// @ts-ignore: a script without types
const { authorWords, PAGE, WORDS } = await import("../tools/author-words.mjs");
const { ru } = await import("../src/i18n/ru.ts");

const plain = (text: string) => text.replaceAll("\r\n", "\n");
const page = readFileSync(PAGE, "utf8");
const file = plain(readFileSync(WORDS, "utf8"));

test("author.ru.json is what the page of the author says now", () => {
	assert.equal(file, authorWords(page), "the author changed his words: npm run author-words, then look at the words of the launcher");
});

test("a block of the tab \"server\" renamed, moved or with other keys is another file", () => {
	const blocks = /const SERVER_BLOCKS = \[\n([^]*?)\n\t\];/.exec(plain(page))?.[1];
	assert.ok(blocks, "SERVER_BLOCKS is not found on the page of the author: mend this test");
	const lines = blocks.split("\n").map((line) => line.replace(/,?$/, ","));
	const changed = {
		renamed: blocks.replace("title: 'Осады'", "title: 'Замки'"),
		moved: [...lines.slice(1), lines[0]].join("\n"),
		"a key gone": blocks.replace("'ClassManager', ", ""),
	};
	for (const [what, other] of Object.entries(changed)) {
		assert.notEqual(other, blocks, what);
		assert.notEqual(authorWords(plain(page).replace(blocks, () => other)), file, what);
	}
});

test("the ends of the lines of the page change nothing", () => {
	const lf = plain(page);
	assert.equal(authorWords(lf), authorWords(lf.replaceAll("\n", "\r\n")));
});

test("a page without the words is an error, not an empty file; a page reaches neither files nor the process", () => {
	const made = (words: string) => `'use strict'; module.exports = ${words};`;
	const good = `LABELS: { A: { title: "a", hint: "b" } }, MIX_GROUPS: { B: ["c", "d"] }`;
	const periods = `SIGNS_PERIODS: ["1", "2", "3", "4"]`;
	assert.ok(authorWords(made(`{ ${good}, ${periods}, SERVER_BLOCKS: [{ title: "e", keys: ["A"] }] }`)));
	for (const blocks of ["", "SERVER_BLOCKS: []", `SERVER_BLOCKS: [{ title: "e" }]`, `SERVER_BLOCKS: [{ title: " ", keys: ["A"] }]`, `SERVER_BLOCKS: [{ title: "e", keys: [] }]`, "SERVER_BLOCKS: [null]"]) {
		assert.throws(() => authorWords(made(`{ ${good}, ${periods}, ${blocks} }`)), /SERVER_BLOCKS/, blocks);
	}
	assert.throws(() => authorWords(made(`{ ${good}, SIGNS_PERIODS: ["1", "2", "3"] }`)), /SIGNS_PERIODS/);
	assert.throws(() => authorWords(made("{}")), /LABELS/);
	assert.throws(() => authorWords(made(`{ LABELS: { A: { title: "a" } } }`)), /LABELS/);
	assert.throws(() => authorWords(made(`{ LABELS: { A: { title: "a", hint: "b" } } }`)), /MIX_GROUPS/);
	for (const reach of ["require('fs')", "process.exit()", "fetch('/')", "document.body"]) {
		assert.throws(() => authorWords(`${reach};`), { name: "ReferenceError" }, reach);
	}
});

test("the launcher has no Russian words of its own for a key the author names", () => {
	const { LABELS, MIX_GROUPS } = JSON.parse(file) as { LABELS: Record<string, unknown>; MIX_GROUPS: Record<string, unknown> };
	assert.ok(Object.keys(LABELS).length >= 23);
	for (const group of Object.keys(MIX_GROUPS)) {
		assert.ok(`Mix${group}` in LABELS, group);
	}
	for (const key of Object.keys(LABELS)) {
		assert.ok(!(`setting.${key}.title` in ru) && !(`setting.${key}.hint` in ru), `${key}: take it out of settingsRu.ts and settingsEn.ts, its English goes to authorEn`);
	}
});
