// The words of the keys of life.ini. Russian: the author's own (author.ru.json) or the launcher's (settingsRu.ts), never both - the
// author's would hide the other. English: the launcher's for every key. The keys are the core's table (author_settings.rs, checked
// against the module by its own guard); no words of a key that is gone.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/[\w/]+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { settingsRu } = await import("../src/i18n/settingsRu.ts");
const { authorEn, settingsEn } = await import("../src/i18n/settingsEn.ts");
const { settingWords } = await import("../src/authorPages.ts");

const table = readFileSync(new URL("../src-tauri/src/author_settings.rs", import.meta.url), "utf8");
const rows = table.slice(table.indexOf("pub const TABLE: &[Known] = &["));
const keys = [...rows.matchAll(/\b(?:known\(|switch\(|mix\(|key: )"(\w+)"/g)].map(([, key]) => key!);
interface AuthorWords {
	LABELS: Record<string, { title: string; hint: string }>;
	MIX_GROUPS: Record<string, string[]>;
	SIGNS_PERIODS: string[];
	SERVER_BLOCKS: { title: string; keys: string[] }[];
}
const author = JSON.parse(readFileSync(new URL("../src/i18n/author.ru.json", import.meta.url), "utf8")) as AuthorWords;

/** What is wrong with the launcher's Russian words; the corruptions below go through it too. */
function problems(words: Record<string, string>, his: AuthorWords["LABELS"]): string[] {
	const wanted = keys.filter((key) => !(key in his)).flatMap((key) => [`setting.${key}.title`, `setting.${key}.hint`]);
	const have = Object.keys(words).filter((key) => key.startsWith("setting."));
	return [
		...wanted.filter((key) => !words[key]?.trim()).map((key) => `no words ${key}`),
		...have.filter((key) => !wanted.includes(key)).map((key) => (key.split(".")[1]! in his ? `the author says it himself: ${key}` : `words of no key: ${key}`)),
	];
}

test("Russian: every key has the words of the author or of the launcher, never of both", () => {
	assert.ok(keys.length >= 61 && new Set(keys).size === keys.length, `keys found: ${keys.length}`);
	assert.deepEqual(problems(settingsRu, author.LABELS), []);
	assert.deepEqual(Object.keys(settingsEn), Object.keys(settingsRu));
});

test("English: every key has the launcher's words, also those the author names", () => {
	const titles = new Set<string>();
	for (const key of keys) {
		const words = settingWords("en", key);
		assert.ok(words && words.title.trim() && words.hint.trim(), key);
		assert.doesNotMatch(`${words.title} ${words.hint}`, /[а-яё]/i, key);
		assert.ok(!titles.has(words.title), `two keys with one name: ${words.title}`);
		titles.add(words.title);
	}
});

test("the English of the author's words has exactly his keys", () => {
	const plain = Object.keys(author.LABELS).filter((key) => !key.startsWith("Mix"));
	assert.deepEqual(Object.keys(authorEn.LABELS), plain);
	assert.deepEqual(Object.keys(authorEn.MIX_GROUPS), Object.keys(author.MIX_GROUPS));
	assert.equal(authorEn.SIGNS_PERIODS.length, author.SIGNS_PERIODS.length);
	assert.deepEqual(Object.keys(authorEn.SERVER_BLOCKS), author.SERVER_BLOCKS.map(({ title }) => title), "say the new heading in authorEn.SERVER_BLOCKS (settingsEn.ts)");
	const titles = Object.values(authorEn.SERVER_BLOCKS);
	assert.ok(titles.every((title) => /^[^а-яё]+$/i.test(title)) && new Set(titles).size === titles.length, titles.join(" | "));
});

test("a missing, a spare and a double word are named", () => {
	const { "setting.PkPerHour.hint": _, ...less } = settingsRu;
	assert.deepEqual(problems(less, author.LABELS), ["no words setting.PkPerHour.hint"]);
	assert.deepEqual(problems({ ...settingsRu, "setting.Nope.title": "x" }, author.LABELS), ["words of no key: setting.Nope.title"]);
	assert.deepEqual(problems({ ...settingsRu, "setting.GmShop.title": "x" }, author.LABELS), ["the author says it himself: setting.GmShop.title"]);
	const { GmShop: __, ...his } = author.LABELS;
	assert.deepEqual(problems(settingsRu, his), ["no words setting.GmShop.title", "no words setting.GmShop.hint"], "the author dropped his words");
});
