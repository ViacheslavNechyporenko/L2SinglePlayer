import assert from "node:assert/strict";
import { existsSync, readdirSync, readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { translate } = await import("../src/i18n/index.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { en } = await import("../src/i18n/en.ts");

test("a number has the decimal sign of the language and no groups", () => {
	assert.equal(translate("ru", "memory.now", { gb: 5.5 }), "Сейчас: 5,5 ГБ");
	assert.equal(translate("en", "memory.now", { gb: 5.5 }), "Now: 5.5 GB");
	assert.equal(translate("ru", "service.port", { port: 33060 }), "порт 33060");
	assert.equal(translate("ru", "service.ports", { processes: ["a.exe"], ports: [3306, 33060] }), "a.exe, порты: 3306, 33060");
});

test("both languages have the same places for the arguments", () => {
	const places = (text: string) => [...text.matchAll(/\{\w+\}/g)].map(String).sort();
	for (const key of Object.keys(ru) as (keyof typeof ru)[]) {
		assert.deepEqual(places(en[key]), places(ru[key]), key);
	}
});

test("every word is used somewhere", () => {
	const folders = ["src", "src/ui", "src/ui/settings", "src/ui/mind"].map((folder) => new URL(`../${folder}/`, import.meta.url));
	const files = folders.filter((folder) => existsSync(folder)).flatMap((folder) => readdirSync(folder).filter((name) => /\.tsx?$/.test(name)).map((name) => new URL(name, folder)));
	const sources = files.map((file) => readFileSync(file, "utf8")).join("\n");
	// `page.state.${state}` stands for every word that begins so.
	const made = [...sources.matchAll(/`([\w.]+\.)\$\{/g)].map(([, start]) => start!);
	const inIndex = ["part.", "app.lang"];
	for (const key of Object.keys(ru)) {
		const used = sources.includes(`"${key}"`) || [...made, ...inIndex].some((start) => key.startsWith(start));
		assert.ok(used, `nobody says ${key}`);
	}
});

test("the 4B model is the bot AI model everywhere (ADR-0100), the 8B one stays the model for memory", () => {
	assert.equal(ru["service.chatModel"], "Нейросеть ботов");
	assert.equal(en["service.chatModel"], "Bot AI model");
	assert.equal(ru["service.memoryModel"], "Нейросеть для памяти и хроники");
	for (const words of [ru, en]) {
		for (const [key, text] of Object.entries(words)) {
			assert.doesNotMatch(text, /для разговоров|for talks|chat model/i, key);
		}
	}
});
