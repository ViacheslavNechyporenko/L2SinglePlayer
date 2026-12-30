// The language models that stayed at work while the world sleeps (src\models.ts): the line, the button and the way to the core.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

// The sources import each other without the extension, as Vite does.
registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { modelsStop } = await import("../src/models.ts");
const { MODELS_DEMOS } = await import("../src/demoModels.ts");
const { translate } = await import("../src/i18n/index.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { en } = await import("../src/i18n/en.ts");

const LIST = ["llama-server.exe (1234)", "cmd.exe (5678)"];
const LEFT = { list: LIST, failed: false };
const source = (path: string) => readFileSync(new URL(`../src/${path}`, import.meta.url), "utf8");

test("nothing to stop - nothing is said", () => {
	assert.equal(modelsStop(null, null), null);
	assert.equal(modelsStop(null, "wake"), null);
});

test("they work while the world sleeps: the line names them, the button is open", () => {
	const stop = modelsStop(LEFT, null)!;
	assert.deepEqual(stop, { word: "home.modelsLeft", args: { list: LIST }, tone: "quiet", button: "open" });
	assert.equal(translate("ru", stop.word, stop.args), "Игровой сервер не работает, а нейросети ещё работают: llama-server.exe (1234), cmd.exe (5678). Они занимают память и видеокарту.");
	// A login server may still be at work beside them: the line does not call that a sleeping world.
	assert.doesNotMatch(ru["home.modelsLeft"] + en["home.modelsLeft"], /Мир спит|world is asleep/i);
	// One press at a time.
	assert.equal(modelsStop(LEFT, "wake")?.button, "closed");
});

test("while they are being stopped the button waits, also when a quiet check has found them gone", () => {
	const stopping = { word: "home.modelsStop", tone: "quiet", button: "stopping" };
	for (const left of [LEFT, { ...LEFT, failed: true }, null]) {
		assert.deepEqual(modelsStop(left, "stopModels"), stopping);
	}
});

test("they did not stop: the button can be pressed again, and there is another way", () => {
	const stop = modelsStop({ ...LEFT, failed: true }, null)!;
	assert.deepEqual(stop, { word: "home.modelsStuck", args: { list: LIST }, tone: "attention", button: "open" });
	assert.match(translate("ru", stop.word, stop.args), /llama-server\.exe \(1234\).*«Остановить нейросети» ещё раз.*Ctrl\+Shift\+Esc/);
});

test("the button, the line of the icon and what is said of them have one name", () => {
	for (const [words, quoted] of [[ru, "«Остановить нейросети»"], [en, "“Stop the language models”"]] as const) {
		assert.equal(quoted.slice(1, -1), words["home.stopModels"]);
		assert.equal(words["tray.stopModels"], words["home.stopModels"]);
		for (const key of ["home.modelsStuck", "sleep.left", "setup.notAsleep.left", "windows.servers.models"] as const) {
			assert.ok(words[key].includes(quoted), key);
		}
	}
});

test("the page asks the core by the name of the contract, without arguments", () => {
	assert.match(source("project.ts"), /\tstopModels: "stop_models",/);
	assert.match(source("project.ts"), /\| \{ kind: "stopModels" \}/);
	assert.match(source("ui/StopModels.tsx"), /perform\(\{ kind: "stopModels" \}\)/);
	assert.match(source("ui/Home.tsx"), /<StopModels check=\{check\} \/>/);
});

test("the demos show each of the states", () => {
	const words = Object.entries(MODELS_DEMOS).map(([name, { modelsLeft }]) => [name, modelsStop(modelsLeft, null)?.word]);
	assert.deepEqual(Object.fromEntries(words), { modelsLeft: "home.modelsLeft", modelsStuck: "home.modelsStuck", noticed: undefined, asleepLeft: "home.modelsLeft" });
	assert.equal(MODELS_DEMOS.noticed?.sleep?.noticed, true);
});
