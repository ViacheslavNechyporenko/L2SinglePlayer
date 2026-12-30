// What the launcher says while the windows of the servers are hidden (src\i18n\hiddenRu.ts, hiddenEn.ts): the other line of a key is
// said only then and only where there is one, and it promises no window that is not there.
import assert from "node:assert/strict";
import { readdirSync, readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import type { WordKey } from "../src/i18n/index.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { translate } = await import("../src/i18n/index.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { en } = await import("../src/i18n/en.ts");
const { hiddenRu } = await import("../src/i18n/hiddenRu.ts");
const { hiddenEn } = await import("../src/i18n/hiddenEn.ts");

const DICTIONARIES = [
	{ lang: "ru", base: ru as Record<string, string>, hidden: hiddenRu as Record<string, string> },
	{ lang: "en", base: en as Record<string, string>, hidden: hiddenEn as Record<string, string> },
] as const;
const source = (path: string) => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8");

test("the other line is said only while the windows are hidden, and only where there is one", () => {
	let others = 0;
	for (const { lang, base, hidden } of DICTIONARIES) {
		for (const key of Object.keys(base) as WordKey[]) {
			assert.equal(translate(lang, key), base[key], `${lang} ${key}`);
			assert.equal(translate(lang, key, {}, false), base[key], `${lang} ${key}`);
			assert.equal(translate(lang, key, {}, true), hidden[key] ?? base[key], `${lang} ${key}, hidden`);
			others += hidden[key] === undefined ? 0 : 1;
		}
	}
	assert.equal(others, 2 * Object.keys(hiddenRu).length);
	assert.equal(translate("ru", "home.ready", {}, true), "Мир загружается несколько минут. Серверы и нейросети работают без окон.");
	assert.equal(translate("ru", "home.ready"), "Откроются окна сервера и нейросетей. Мир загружается несколько минут.");
	assert.match(translate("ru", "sleep.closed.why", { why: "занят" }, true), /значка лаунчера у часов\. Ответ сервера: занят$/);
	// True both ways: a server is stopped from its window whether it was hidden or not.
	assert.equal(translate("ru", "sleep.end.stopGoes", {}, true), ru["sleep.end.stopGoes"]);
});

test("what the launcher could not close: the button for the language models, Task Manager for the rest, and nothing more is promised", () => {
	for (const { base, hidden } of DICTIONARIES) {
		for (const key of ["sleep.left", "setup.notAsleep.left"]) {
			for (const text of [base[key]!, hidden[key]!]) {
				assert.ok(text.includes(base["home.stopModels"]!), key);
			}
			assert.match(hidden[key]!, /[«“](Остановить нейросети|Stop the language models)[»”].*Ctrl\+Shift\+Esc.*java\.exe/, key);
			// Their windows are there: they are closed with the cross.
			assert.doesNotMatch(base[key]!, /Ctrl\+Shift\+Esc/, key);
			// The world does not wake beside a login server at work, and a launcher that has failed once may fail again.
			assert.doesNotMatch(hidden[key]!, /усыпите|оживите|лаунчер закроет|put the world to sleep|wake the world|launcher will close/i, key);
		}
	}
	assert.match(hiddenRu["setup.notAsleep.left"], /Потом нажмите «Повторить»\.$/);
});

test("without windows the language models close by themselves after both servers, and with them nobody closes them", () => {
	const both = /нейросети[^.]* закроются сами, когда закроются оба сервера|language models[^.]* close by themselves when both servers have closed/i;
	for (const { base, hidden } of DICTIONARIES) {
		for (const key of ["close.lives", "close.databaseLost.lives", "close.starting.lives", "close.restarting.lives", "close.stopping.followed", "close.stuck.windows"]) {
			assert.match(hidden[key]!, both, key);
		}
		for (const [key, text] of Object.entries(base)) {
			assert.doesNotMatch(text, both, key);
		}
	}
	// The launcher that is open closes the rest without a press.
	assert.match(hiddenRu["sleep.join"], /лаунчер сам закроет.*не нужно/);
	assert.match(ru["sleep.join"], /^Нажмите «Усыпить мир»/);
	// A world started with windows keeps its start files open, and the launcher does not close the rest over them without a press.
	assert.match(hiddenRu["sleep.join"], /запускали с окнами, нажмите/);
	assert.match(hiddenEn["sleep.join"], /started with windows, do press it/);
	assert.match(hiddenRu["home.databaseLost"], /запускали с окнами, закройте ещё и окно файла запуска игрового сервера/);
	assert.match(hiddenEn["home.databaseLost"], /started with windows, close the window of the start file of the game server too/);
});

test("a world that is still being written down is left alone, whatever has a window", () => {
	for (const key of ["home.stopping", "sleep.saving", "close.stuck.slow"] as const) {
		assert.match(hiddenRu[key], /не выключайте компьютер.*не закрывайте окна серверов, если открывали их/i, key);
		assert.match(hiddenEn[key], /do not switch the computer off.*do not close the windows of the servers if you have opened them/i, key);
	}
});

test("every other line has its key, differs from it and has the same places for the arguments", () => {
	assert.deepEqual(Object.keys(hiddenEn).sort(), Object.keys(hiddenRu).sort());
	const places = (text: string) => [...text.matchAll(/\{\w+\}/g)].map(String).sort();
	for (const { lang, base, hidden } of DICTIONARIES) {
		for (const [key, text] of Object.entries(hidden)) {
			assert.ok(Object.hasOwn(base, key), `${lang} ${key} has no base`);
			assert.notEqual(text, base[key], `${lang} ${key}`);
			assert.deepEqual(places(text), places(base[key]!), `${lang} ${key}`);
		}
	}
});

test("no other line speaks of windows that are not there", () => {
	const never = /в своих окнах|в своём окне|Откроются окна|чёрн[а-я]+ ок|трей|окна (сервер[а-я]* (входа )?и )?нейросетей/i;
	const neverEn = /windows of (the ([a-z]+ )?servers? and of )?the language models|\btray\b/i;
	// The rules do catch the lines that the others stand for.
	for (const key of ["home.ready", "home.stopping", "close.lives", "close.stuck.windows", "sleep.joined", "setup.ask.saved"] as const) {
		assert.match(ru[key], never, key);
		assert.match(en[key], key === "close.lives" ? /in their own windows/ : neverEn, key);
	}
	// The name of the setting has the windows of the models in it, and it is no promise.
	for (const [key, text] of Object.entries(hiddenRu)) {
		assert.doesNotMatch(text.replace(`«${ru["windows.servers"]}»`, ""), never, key);
	}
	for (const [key, text] of Object.entries(hiddenEn)) {
		assert.doesNotMatch(text.replace(`“${en["windows.servers"]}”`, ""), neverEn, key);
		assert.doesNotMatch(text, /in their own windows/, key);
	}
});

test("a promise of a window without another line is noticed", () => {
	const promises =
		/в своих окнах|Откроются окна|Закройте (их )?окна|в (его )?окн[ае]х|окна[^.]* закроются|закроет окна|в (его )?окне|окна (сервер[а-я]* (входа )?и )?нейросетей/i;
	// The windows of the models are noticed by themselves, whatever is said of them.
	assert.match("Не закрывайте окна сервера и нейросетей.", promises);
	// True both ways: a window of Windows, of a step, or of the game server after the launcher has closed; and the setting itself, by its
	// name and by what it does when it is on.
	const known = ["client.own.goes", "close.starting.howToStop", "home.updating", "windows.servers", "windows.servers.on"];
	const found = Object.entries(ru).filter(([key, text]) => promises.test(text) && !Object.hasOwn(hiddenRu, key));
	assert.deepEqual(found.map(([key]) => key).filter((key) => !known.includes(key)), []);
});

test("the names in the lines are the names on the screen", () => {
	const said = Object.values(hiddenRu).join("\n");
	const saidEn = Object.values(hiddenEn).join("\n");
	for (const key of ["tray.gameWindow", "tray.loginWindow", "windows.servers"] as const) {
		assert.ok(said.includes(`«${ru[key]}»`), key);
		assert.ok(saidEn.includes(`“${en[key]}”`), key);
	}
});

test("the line is chosen in one place, by the setting of the player", () => {
	assert.match(source("i18n/index.ts"), /t: \(key, args\) => translate\(lang, key, args, hidden\)/);
	assert.match(source("App.tsx"), /<HiddenWindowsContext value=\{!serverWindows\}>/);
	for (const folder of ["", "ui/", "ui/settings/", "ui/mind/"]) {
		for (const name of readdirSync(new URL(`../src/${folder}`, import.meta.url)).filter((one) => /\.tsx?$/.test(one))) {
			assert.doesNotMatch(source(folder + name), /hiddenRu|hiddenEn/, folder + name);
		}
	}
});
