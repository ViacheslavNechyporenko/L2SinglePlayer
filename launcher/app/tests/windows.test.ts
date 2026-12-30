// Where the launcher goes when it is minimized, which windows the world shows, the words of the icon by the clock and what did not
// start (src\windows.ts), with the places of the page that use them.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { beforeEach, test } from "node:test";
import type { WordKey } from "../src/i18n/index.ts";
import type { TrayHint } from "../src/windows.ts";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const {
	hideToClock,
	minimizesToClock,
	saveMinimizesToClock,
	saveShowsServerWindows,
	showsServerWindows,
	trayHint,
	trayWords,
	troubleLine,
	wakeFailure,
	wakeOrder,
} = await import("../src/windows.ts");
const { argsOf } = await import("../src/population.ts");
const { translate } = await import("../src/i18n/index.ts");

const kept = new Map<string, string>();
Object.defineProperty(globalThis, "localStorage", {
	value: {
		getItem: (key: string) => kept.get(key) ?? null,
		setItem: (key: string, value: string) => kept.set(key, value),
		removeItem: (key: string) => kept.delete(key),
	},
});
beforeEach(() => kept.clear());

const LANGS = ["ru", "en"] as const;
const source = (path: string) => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8").replace(/\r\n/g, "\n");
const words = (lang: (typeof LANGS)[number]) => (key: WordKey, args?: Record<string, unknown>) => translate(lang, key, args);

/** Every value of the type World, from its own text. */
function worlds(): string[] {
	const type = /export type World =\n([\s\S]*?);\n/.exec(source("project.ts"))![1]!;
	const found = [...type.matchAll(/^\t\| "(\w+)"/gm)].map(([, world]) => world!);
	assert.ok(found.length >= 22, `only ${found.length} states found`);
	return found;
}

test("minimizing to the clock is on until it is switched off, and can be brought back", () => {
	assert.equal(minimizesToClock(), true);
	saveMinimizesToClock(false);
	assert.equal(minimizesToClock(), false);
	assert.equal(kept.get("l2sp.minimizeToClock"), "off");
	saveMinimizesToClock(true);
	assert.equal(minimizesToClock(), true);
	assert.equal(kept.size, 0);
});

test("the windows of the servers are hidden until they are asked for, and can be hidden again", () => {
	assert.equal(showsServerWindows(), false);
	saveShowsServerWindows(true);
	assert.equal(showsServerWindows(), true);
	assert.equal(kept.get("l2sp.serverWindows"), "on");
	// The two settings do not touch each other.
	assert.equal(minimizesToClock(), true);
	saveShowsServerWindows(false);
	assert.equal(showsServerWindows(), false);
	assert.equal(kept.size, 0);
});

test("the hint is given once, with the first hiding that came off", async () => {
	const hint = trayHint(words("ru"));
	assert.equal(hint.title, "L2 Single Player");
	assert.match(hint.text, /свёрнут к часам.*стрелку «\^».*возвращает окно/);
	const given: (TrayHint | null)[] = [];
	const answers = (hidden: boolean) => async (one: TrayHint | null) => {
		given.push(one);
		return hidden;
	};
	// The core failed, or there is no icon and the window went to the taskbar: the player has seen nothing yet.
	await assert.rejects(hideToClock(hint, () => Promise.reject(new Error("no core"))));
	await hideToClock(hint, answers(false));
	await hideToClock(hint, answers(false));
	assert.equal(kept.size, 0);
	await hideToClock(hint, answers(true));
	assert.equal(kept.get("l2sp.clockHint"), "given");
	await hideToClock(hint, answers(true));
	await hideToClock(hint, answers(false));
	assert.deepEqual(given, [hint, hint, hint, null, null]);
	assert.equal(kept.size, 1);
});

test("the world wakes with the choice of the player", () => {
	assert.deepEqual(wakeOrder(false, false), { kind: "wake", anyway: false, showWindows: false });
	assert.deepEqual(wakeOrder(true, true), { kind: "wake", anyway: true, showWindows: true });
	// No start goes past it: neither the one from the button nor the one after the question about the memory.
	const app = source("App.tsx");
	assert.doesNotMatch(app, /kind: "wake"/);
	assert.equal(app.match(/wakeOrder\([^)]*, serverWindows\)/g)?.length, 2);
	// What is left of the order without its kind goes to the command as it is.
	assert.deepEqual(argsOf(wakeOrder(false, true)), { anyway: false, showWindows: true });
	assert.match(source("project.ts"), /load\(COMMANDS\[kind\], argsOf\(order\)\)/);
	assert.match(source("project.ts"), /wake: "wake_world"/);
});

test("the icon has all its words and a line for every state of the world, in both languages", () => {
	for (const lang of LANGS) {
		const { states, ...rest } = trayWords(words(lang));
		assert.deepEqual(Object.keys(rest).sort(), ["close", "gameWindow", "loginWindow", "open", "play", "stopModels", "tooltip", "unknownState"]);
		assert.deepEqual(Object.keys(states).sort(), worlds().sort());
		for (const [name, text] of [...Object.entries(rest), ...Object.entries(states)]) {
			assert.match(text, /^\S[^\n]*\S$/, `${lang} ${name}`);
			// A line of a menu, not a paragraph; and "трей" says nothing to a newcomer.
			assert.ok(text.length <= 60, `${lang} ${name}: ${text}`);
			assert.doesNotMatch(text, /трей|\btray\b|[{}]/i, `${lang} ${name}`);
		}
	}
	const ru = trayWords(words("ru"));
	assert.deepEqual(
		[ru.open, ru.play, ru.gameWindow, ru.loginWindow, ru.stopModels, ru.close, ru.tooltip],
		["Открыть лаунчер", "Играть", "Окно игрового сервера", "Окно сервера входа", "Остановить нейросети", "Закрыть лаунчер", "L2 Single Player"],
	);
	assert.deepEqual([ru.states.running, ru.states.ready, ru.states.playable, ru.states.starting], ["Мир работает", "Мир спит", "Мир спит", "Мир просыпается"]);
});

test("what did not start is said by its kind", () => {
	const say = (trouble: Parameters<typeof troubleLine>[0], lang: (typeof LANGS)[number] = "ru") => {
		const line = troubleLine(trouble);
		return line && translate(lang, line.word, line.args);
	};
	assert.equal(say(null), null);
	assert.equal(
		say({ kind: "database", file: null }),
		"Мир не ожил: не запустилась база данных мира. Причина — в журнале setup\\logs\\32_local_db_run.log.",
	);
	assert.equal(
		say({ kind: "file", file: "java.exe" }),
		"Мир не ожил: Windows не запустила файл java.exe. Проверьте, что он на месте, и оживите мир ещё раз.",
	);
	assert.match(say({ kind: "file", file: "java.exe" }, "en")!, /did not start the file java\.exe\./);
	// The core does not know which one: no "null" on the screen.
	assert.equal(say({ kind: "file", file: null }), "Мир не ожил: Windows не запустила один из файлов мира. Оживите мир ещё раз.");
	// Each stands alone, so it begins as the common words do.
	for (const [lang, start] of [["ru", "Мир не ожил: "], ["en", "The world did not wake: "]] as const) {
		for (const word of ["home.wakeFailed", "home.trouble.database", "home.trouble.file", "home.trouble.unnamed"] as const) {
			assert.ok(translate(lang, word).startsWith(start), `${lang} ${word}`);
		}
	}
});

test("a known reason takes the place of the common words", () => {
	const known = [{ kind: "database", file: null }, { kind: "file", file: "java.exe" }, { kind: "file", file: null }] as const;
	for (const trouble of known) {
		for (const failed of [true, false]) {
			assert.deepEqual(wakeFailure(trouble, failed), troubleLine(trouble));
		}
		assert.notEqual(wakeFailure(trouble, true)?.word, "home.wakeFailed");
	}
	assert.deepEqual(wakeFailure(null, true), { word: "home.wakeFailed" });
	assert.equal(wakeFailure(null, false), null);
	// The page has no other way to the common words.
	const home = source("ui/Home.tsx");
	assert.doesNotMatch(home, /home\.wakeFailed|home\.trouble/);
	assert.match(home, /serverJob\(data\.setup\) \? null : wakeFailure\(data\.startTrouble, data\.verdict\.wakeFailed\)/);
});

test("the button and the icon ask the core by the names of the contract", () => {
	assert.match(source("ui/TitleBar.tsx"), /invoke<boolean>\("hide_to_tray", \{ hint: once \}\)/);
	assert.match(source("App.tsx"), /invoke\("set_tray", \{ words: [^\n]*, showServerWindows \}\);\n\t\t\}\n\t\}, \[lang, showServerWindows\]\);/);
});
