// The author's page ai.html / ai.js against the screen "Intelligence" (ADR-2001, 8): its titles, buttons, fields, tables, columns,
// settings, choices, acts and paths, and every text of it. The launcher repeats that page by hand, so a new or a gone piece must stop the build and say what it is.
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/\w+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { CLOUD_FIELDS, MODEL_FILTERS } = await import("../src/mind.ts");
const { mindRu } = await import("../src/i18n/mindRu.ts");
const { mindEn } = await import("../src/i18n/mindEn.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { guideActs, modeValues } = await import("../src/worldState.ts");

const read = (path: string) => readFileSync(new URL(path, import.meta.url), "utf8").replaceAll("\r\n", "\n");
const page = read("../../../src/aibots/web/ai.html");
const script = read("../../../src/aibots/web/ai.js");
const core = read("../src-tauri/src/world_action.rs");

type Word = keyof typeof mindRu;

// ------------------------------------------------------------------------------------- where the pieces are in the launcher

/** h2 and h3 of the page: the launcher's word with the same text. */
const TITLES: Record<string, Word> = {
	"Облачная модель": "mind.cloud.title",
	"Сейчас на облаке": "mind.on.title",
	"Все боты": "mind.all.title",
	"Настройки": "mind.form.title",
	"Ключ": "mind.key.title",
	"Проверка связи": "mind.test.title",
	"Расход": "mind.usage.title",
	"Наставник ботов": "mind.tutor.title",
	"Агент": "mind.agent.title",
	"Что агент выяснил": "mind.agent.guides",
	"На очереди": "mind.agent.queue",
	"Журнал агента": "mind.agent.journal",
	"Последние запросы": "mind.recent.title",
	"Режимы": "mind.powers.title",
	"Спутники": "mind.comp.title",
	"Оживлённые": "mind.pup.title",
	"Болтовня": "mind.banter.title",
	"Голос": "mind.voice.title",
	"Локальные модели": "mind.local.title",
	"Параметры моделей, транслита и болтовни": "mind.set.title",
};

/** Buttons, fields, lists and tables by their id, without the settings of the cloud (data-ini): the file and what stands for them. */
const PIECES: Record<string, [file: string, needle: string]> = {
	onTable: ["mind/BotsTab.tsx", '"mind.col.lead"'],
	onBody: ["mind/BotsTab.tsx", 'className="mind-on"'],
	onClear: ["mind/BotsTab.tsx", 'kind: "botsLocal"'],
	bQuery: ["mind/BotsTab.tsx", 'type="search"'],
	bFilter: ["mind/BotsTab.tsx", "MODEL_FILTERS.map"],
	bBody: ["mind/BotsTab.tsx", "mind-all"],
	cModels: ["mind/CloudTab.tsx", 'kind: "cloudModels"'],
	modelOptions: ["mind/CloudForm.tsx", "<datalist"],
	cSave: ["mind/CloudForm.tsx", 'kind: "cloudSettings"'],
	cKey: ["mind/KeyCard.tsx", 'type="password"'],
	cKeySave: ["mind/KeyCard.tsx", 'kind: "cloudKey",'],
	cKeyClear: ["mind/KeyCard.tsx", 'kind: "cloudKeyClear"'],
	cTestFast: ["mind/CloudTab.tsx", "test(false)"],
	cTestStrong: ["mind/CloudTab.tsx", "test(true)"],
	cReset: ["mind/CloudTab.tsx", 'kind: "usageReset"'],
	tutorRows: ["mind/MentorTab.tsx", "tutor.journal"],
	agentQuest: ["mind/MentorTab.tsx", "mind-quest"],
	agentWant: ["mind/MentorTab.tsx", 'act: "quest"'],
	agentQueue: ["mind/MentorTab.tsx", "queue.map"],
	agentRows: ["mind/MentorTab.tsx", "agent.journal"],
	recentTable: ["mind/CloudTab.tsx", '"mind.col.why"'],
	recentBody: ["mind/CloudTab.tsx", "cloud.recent"],
	mPowers: ["mind/CompanionsTab.tsx", 'kind: "powers"'],
	compBody: ["mind/CompanionsTab.tsx", 'kind: "companionRelease"'],
	pupBody: ["mind/CompanionsTab.tsx", 'kind: "puppetRelease"'],
	banBody: ["mind/CompanionsTab.tsx", "owners.map"],
};

/** Every other id of the page: a block or a line that ai.js fills. */
const LINES: Record<string, [file: string, needle: string]> = {
	conn: ["Mind.tsx", "mind.stale"],
	cloudCard: ["mind/CloudTab.tsx", "mind.cloud.title"],
	cloudTitle: ["mind/CloudTab.tsx", "mind.cloud.title"],
	cloudReady: ["mind/CloudTab.tsx", "mind-big"],
	cloudReason: ["mind/CloudTab.tsx", "cloud.reason"],
	cloudNotes: ["mind/CloudTab.tsx", "cloud.priceNote"],
	cloudErr: ["mind/acts.tsx", "wordsOf"],
	cloudMode: ["mind/CloudTab.tsx", 'role="radiogroup"'],
	cloudWho: ["mind/CloudTab.tsx", "whoText"],
	modeErr: ["mind/CloudTab.tsx", 'place="mode"'],
	onEmpty: ["mind/BotsTab.tsx", "mind.on.nobody"],
	onOut: ["mind/BotsTab.tsx", 'place="bots"'],
	bErr: ["mind/BotsTab.tsx", "mind.bot.failed"],
	onRest: ["mind/BotsTab.tsx", "restText"],
	bFound: ["mind/BotsTab.tsx", "mind.all.found"],
	cloudForm: ["mind/CloudTab.tsx", 'group="cloud"'],
	cModelsOut: ["mind/CloudTab.tsx", "mind.models.found"],
	cEffortBox: ["mind/CloudForm.tsx", "fieldsOf(group"],
	cPriceHint: ["mind/CloudForm.tsx", "mind.price.now"],
	cSPriceHint: ["mind/CloudForm.tsx", "mind.price.unknown"],
	cSaveOut: ["mind/CloudForm.tsx", "mind.saved"],
	cKeyState: ["mind/KeyCard.tsx", "cloud.keySet"],
	cKeyOut: ["mind/KeyCard.tsx", 'place="key"'],
	cTestOut: ["mind/CloudTab.tsx", 'place="test"'],
	usageBars: ["mind/CloudTab.tsx", "mind.usage.hour"],
	usageNotes: ["mind/CloudTab.tsx", "cloud.usageBroken"],
	cResetOut: ["mind/CloudTab.tsx", 'place="reset"'],
	tutorState: ["mind/MentorTab.tsx", "mind.tutor.chosen"],
	tutorBars: ["mind/MentorTab.tsx", "mind.tutor.hour"],
	tutorDrives: ["mind/MentorTab.tsx", "mind.tutor.drives"],
	agentState: ["mind/MentorTab.tsx", "mind.agent.on"],
	agentNow: ["mind/MentorTab.tsx", "mind.agent.now"],
	agentOut: ["mind/MentorTab.tsx", 'place="agent"'],
	agentGuides: ["mind/MentorTab.tsx", "guides.map"],
	recentEmpty: ["mind/CloudTab.tsx", "mind.recent.none"],
	modesCard: ["mind/CompanionsTab.tsx", "mind.powers.title"],
	modesTitle: ["mind/CompanionsTab.tsx", "mind.powers.title"],
	modesErr: ["mind/CompanionsTab.tsx", 'place="powers"'],
	compCard: ["mind/CompanionsTab.tsx", "mind.comp.title"],
	compTitle: ["mind/CompanionsTab.tsx", "mind.comp.title"],
	compEmpty: ["mind/CompanionsTab.tsx", "mind.comp.none"],
	compOut: ["mind/CompanionsTab.tsx", "mind.comp.released"],
	compErr: ["mind/CompanionsTab.tsx", "mind.none.companions"],
	pupEmpty: ["mind/CompanionsTab.tsx", "mind.pup.none"],
	pupOut: ["mind/CompanionsTab.tsx", "mind.pup.released"],
	pupErr: ["mind/CompanionsTab.tsx", "mind.none.puppets"],
	banLine: ["mind/CompanionsTab.tsx", "mind.banter.on"],
	banEmpty: ["mind/CompanionsTab.tsx", "mind.banter.none"],
	banErr: ["mind/CompanionsTab.tsx", "mind.none.banter"],
	voiceCard: ["mind/CompanionsTab.tsx", "mind.voice.title"],
	voiceTitle: ["mind/CompanionsTab.tsx", "mind.voice.title"],
	vHelper: ["mind/CompanionsTab.tsx", "mind.voice.helper"],
	vQueue: ["mind/CompanionsTab.tsx", "mind.voice.queue"],
	vHeard: ["mind/CompanionsTab.tsx", "mind.voice.heard"],
	vTo: ["mind/CompanionsTab.tsx", "mind.voice.to"],
	vSaid: ["mind/CompanionsTab.tsx", "mind.voice.said"],
	voiceErr: ["mind/CompanionsTab.tsx", "mind.none.voice"],
	localCard: ["mind/LocalTab.tsx", "mind.local.title"],
	localTitle: ["mind/LocalTab.tsx", "mind.local.title"],
	lChat: ["mind/LocalTab.tsx", "local.chatUrl"],
	lLife: ["mind/LocalTab.tsx", "local.lifeUrl"],
	setCard: ["mind/LocalTab.tsx", "mind.set.title"],
	setTitle: ["mind/LocalTab.tsx", "mind.set.title"],
	setErr: ["mind/LocalTab.tsx", "mind.set.none"],
	setGroups: ["mind/LocalTab.tsx", "<SettingRows"],
};

/** The columns of the tables, by their words. */
const COLUMNS = Object.fromEntries(Object.entries(mindRu).flatMap(([key, text]) => (key.startsWith("mind.col.") ? [[text, key as Word]] : [])));

/** The texts of the page the launcher says in its own words: the text of the author, as it is there now, and the word. */
const OTHERWISE: Record<string, Word> = {
	"Только боты, отмеченные в списке ниже. Никто не отмечен — ни одного запроса.": "mind.mode.chosen.about",
	"Облачный бот отвечает игрокам и принимает решения через облако, в беде ему помогает наставник. Слова боту в игре: «Да ведёт тебя Эйнхасад» или «возьми полное управление» — облако ведёт каждый его шаг (просьбу можно сказать той же строкой); «Эйнхасад, отпусти его» или «верни управление» — снова живёт сам; «Спустись с небес на землю» или «вернись на локальную модель» — локальная модель. Claude и другим вашим спутникам облачную модель даёт и фраза «Посмотри, какие прекрасные облака».":
		"mind.all.about.lead",
	"0 — наставник выключен. Работает, пока включено облако; считается отдельно от лимитов выше": "mind.field.CloudTutorUsdPerHour.hint",
	"Ключ доступа (хранится зашифрованным в Windows, на страницу не возвращается)": "mind.key.promise",
	"Сейчас: …": "mind.key.now",
	"Помощник запускается файлом start_voice.bat рядом с клиентом. Кнопка разговора — колёсико мыши; меняется в voice\\voice.ini.": "mind.voice.note",
	"Адреса задаются в data\\aibots\\life.ini (ChatUrl, LifeUrl); на этой странице только показ.": "mind.local.note",
};

/** What the owner may say to the agent: the acts of a guide and the quest to take first. */
const ACTS = [...new Set([...guideActs({ state: "READY" } as never), "quest"])];

/** The choices of the lists: the setting or the id of the list, and the value. */
const CHOICES = [
	...MODEL_FILTERS.map((filter) => `bFilter: ${filter === "all" ? "" : filter}`),
	...CLOUD_FIELDS.flatMap(({ key, choices = [] }) => choices.map((choice) => `${key}: ${choice}`)),
];

/** The paths of ai.js: the actions of the launcher that go there. */
const PATHS: Record<string, string[]> = {
	"/api/ai/agent": ["agent"],
	"/api/ai/bots": ["bots"],
	"/api/ai/bots/set": ["botCloud", "botLead", "botsLocal"],
	"/api/ai/cloud/key": ["cloudKey", "cloudKeyClear"],
	"/api/ai/cloud/models": ["cloudModels"],
	"/api/ai/cloud/settings": ["cloudSettings"],
	"/api/ai/cloud/test": ["cloudTest"],
	"/api/ai/cloud/usage/reset": ["usageReset"],
	"/api/ai/companions/release": ["companionRelease"],
	"/api/ai/modes": ["powers"],
	"/api/ai/puppets/release": ["puppetRelease"],
	// Not actions: the look at the server and a key of life.ini (useWorldState, SettingRows).
	"/api/ai/settings": [],
	"/api/ai/state": [],
};

// ---------------------------------------------------------------------------------------------------------- what the page has

const all = (text: string, pattern: RegExp) => [...text.matchAll(pattern)].map(([, found]) => found!.trim());

/** Without the marks. */
const plain = (html: string) => html.replace(/<[^>]*>/g, "").replace(/\s+/g, " ").trim();

const titlesOf = (html: string) => all(html, /<h[2-6]\b[^>]*>(.*?)<\/h[2-6]>/gs).map(plain);
const columnsOf = (html: string) => all(html, /<th\b[^>]*>(.*?)<\/th>/gs).map(plain);
/** The choices of the lists that stand in the page. */
const choicesOf = (html: string) =>
	[...html.matchAll(/<select\b([^>]*)>(.*?)<\/select>/gs)].flatMap(([, tag, list]) => {
		const name = /\bdata-ini="(\w+)"/.exec(tag!) ?? /\bid="(\w+)"/.exec(tag!);
		return all(list!, /<option\b([^>]*)>/g).map((option) => `${name?.[1]}: ${/\bvalue="([^"]*)"/.exec(option)?.[1] ?? option}`);
	});
/** Every Russian text of the page; a mark inside a sentence does not cut it. */
const textsOf = (html: string) =>
	html
		.slice(html.indexOf("<main"))
		.replace(/<script\b.*?<\/script>|<!--.*?-->/gs, "")
		.replace(/<\/?(?:code|b|i|em|strong|a)\b[^>]*>|<\/?span id=[^>]*>(?:<\/span>)?/g, "")
		.split(/<[^>]*>/)
		.map(plain)
		.filter((text) => /[а-яё]/i.test(text));
/** The buttons ai.js makes, by their words. */
const madeOf = (js: string) => [
	...all(js, /\bbutton\('([^']+)', '\w+'/g),
	...all(js, /make\('button', (.*)\);/g).flatMap((rest) => all(rest, /'([^']*[а-яё][^']*)'/gi)),
];
const actsOf = (js: string) => [...all(js, /\bbutton\('[^']+', '(\w+)'/g), ...all(js, /\bact: '(\w+)'/g)];
const settingsOf = (html: string) => all(html, /data-ini="(\w+)"/g);
const modesOf = (html: string) => all(html, /name="cloudMode" value="(\w+)"/g);
const pathsOf = (js: string) => all(js, /'(\/api\/[\w/]+)'/g);
/** Every id but the ones of the settings of the cloud. */
const idsOf = (html: string) => [...html.matchAll(/<[a-z]\w*\b[^>]*\bid="(\w+)"[^>]*>/g)].filter(([tag]) => !tag.includes("data-ini=")).map(([, id]) => id!);

/** What differs, in words that say what to do. */
function differs(what: string, found: string[], known: string[], where: string): string[] {
	if (found.length === 0) {
		return [`${what}: nothing found on the page of the author - the look of the page changed, mend this test`];
	}
	const page = new Set(found);
	const ours = new Set(known);
	return [
		...[...page].filter((one) => !ours.has(one)).map((one) => `${what} "${one}" is new on the page of the author: add it to ${where}, then name it in this test`),
		...[...ours].filter((one) => !page.has(one)).map((one) => `${what} "${one}" is gone from the page of the author: take it out of ${where} and of this test`),
	];
}

/** The words of the launcher that are the author's. */
const SAID = new Set([...Object.values(mindRu), ...Object.values(ru)] as string[]);

/** Texts the launcher does not say, and its own words for a text that is not there any more. */
function unsaid(texts: string[]): string[] {
	if (texts.length === 0) {
		return ["the text: nothing found on the page of the author - the look of the page changed, mend this test"];
	}
	return [
		...texts.filter((text) => !SAID.has(text) && !(text in OTHERWISE)).map((text) => `the text "${text}" is new on the page of the author: say it in ${WORDS}, or name the word that stands for it in OTHERWISE of this test`),
		...Object.keys(OTHERWISE).filter((text) => !texts.includes(text)).map((text) => `the text "${text}" is gone from the page of the author: look at ${OTHERWISE[text]} and at OTHERWISE of this test`),
	];
}

const SCREEN = "src/ui/mind";
const WORDS = "src/i18n/mindRu.ts and mindEn.ts";

function problems(html: string, js: string): string[] {
	return [
		...differs("the title", titlesOf(html), Object.keys(TITLES), `${SCREEN} and ${WORDS}`),
		...differs("the column", columnsOf(html), Object.keys(COLUMNS), `the table in ${SCREEN} and "mind.col." of ${WORDS}`),
		...differs("the element", idsOf(html), [...Object.keys(PIECES), ...Object.keys(LINES)], SCREEN),
		...differs("the setting", settingsOf(html), CLOUD_FIELDS.map(({ key }) => key), `CLOUD_FIELDS of src/mind.ts and "mind.field." of ${WORDS}`),
		...differs("the mode of the cloud", modesOf(html), ["off", "chosen", "all"], "cloudMode and modeValues of src/worldState.ts"),
		...differs("the choice", choicesOf(html), CHOICES, "CLOUD_FIELDS or MODEL_FILTERS of src/mind.ts"),
		...differs("the act", actsOf(js), ACTS, "GuideAct of src-tauri/src/world_action.rs and guideActs of src/worldState.ts"),
		...unsaid([...textsOf(html), ...madeOf(js)]),
		...differs("the path", pathsOf(js), Object.keys(PATHS), "src-tauri/src/world_action.rs, src/worldState.ts and the screen"),
	];
}

// ------------------------------------------------------------------------------------------------------------------ the tests

test("the screen has all that the page of the author has, and nothing that is gone", () => {
	assert.deepEqual(problems(page, script), []);
	const counts = [titlesOf(page), idsOf(page), settingsOf(page), columnsOf(page), pathsOf(script), textsOf(page), madeOf(script)].map((found) => found.length);
	assert.ok(counts[0]! >= 20 && counts[1]! >= 90 && counts[2]! >= 19 && counts[3]! >= 30 && counts[4]! >= 13 && counts[5]! >= 120 && counts[6]! >= 9, String(counts));
	// Buttons are found by their id: one without it would pass unseen.
	const buttons = [...page.matchAll(/<(button|input|select|textarea)\b[^>]*>/g)].map(([tag]) => tag);
	const nameless = buttons.filter((tag) => !/\bid="/.test(tag) && !tag.includes('name="cloudMode"'));
	assert.deepEqual(nameless, [], "an element without an id: name it in this test by hand");
});

test("the titles are the author's words", () => {
	for (const [title, key] of Object.entries(TITLES)) {
		assert.equal(mindRu[key], title);
		assert.ok(mindEn[key]);
	}
});

test("every piece is where this test says", () => {
	for (const [id, [file, needle]] of Object.entries({ ...PIECES, ...LINES })) {
		const url = new URL(`../src/ui/${file}`, import.meta.url);
		assert.ok(existsSync(url) && readFileSync(url, "utf8").includes(needle), `${id}: no ${needle} in ${file}`);
	}
	const screen = ["BotsTab", "CloudTab", "CloudForm", "KeyCard", "MentorTab", "CompanionsTab", "acts"].map((name) => read(`../src/ui/mind/${name}.tsx`)).join("\n");
	for (const kinds of Object.values(PATHS)) {
		for (const kind of kinds) {
			assert.ok(new RegExp(`kind: "${kind}"[ ,}]`).test(screen), `nothing on the screen does "${kind}"`);
		}
	}
	const known = all(core, /pub const \w+: &str = "(\/api\/ai\/[\w/]+)";/g);
	for (const [path, kinds] of Object.entries(PATHS)) {
		assert.ok(kinds.length === 0 || known.includes(path), `the core does not know ${path}`);
	}
	// The switch and the checkbox of the page write these two through the modes.
	assert.deepEqual(Object.keys(modeValues("all")).sort(), ["CloudEnabled", "CloudTutorAll"]);
});

test("a corrupted page is caught and named", () => {
	const caught = (html: string, js: string, ...words: string[]) => {
		const found = problems(html, js);
		// A new title is a new text too: one of the lines says it all.
		assert.ok(found.some((line) => words.every((word) => line.includes(word))), `no line with ${words}: ${found.join("\n")}`);
	};
	const swap = (from: string, to: string, text = page) => {
		assert.ok(text.includes(from), from);
		return text.replace(from, to);
	};
	caught(swap("<h3>Ключ</h3>", "<h3>Ключ</h3>\n<h3>Новое</h3>"), script, "the title", "Новое", "is new", "mindRu.ts");
	caught(swap("<h3>Журнал агента</h3>", ""), script, "Журнал агента", "is gone");
	caught(swap('<button type="button" id="cReset"', '<button type="button" id="cExport">x</button><button type="button" id="cReset"'), script, "cExport", "is new", "src/ui/mind");
	caught(swap('id="agentWant"', ""), script, "agentWant", "is gone");
	caught(swap('data-ini="CloudUrl"', 'data-ini="CloudUrl"><input id="cNew" data-ini="CloudNew"'), script, "CloudNew", "is new", "CLOUD_FIELDS");
	caught(swap("<th>мс</th>", "<th>мс</th><th>Цена</th>"), script, "the column", "Цена", "is new");
	caught(swap('value="chosen"', 'value="chosen"><input type="radio" name="cloudMode" value="night"'), script, "night", "is new");
	caught(swap("<h3>Ключ</h3>", '<h3>Ключ</h3>\n<h4 class="k"><b>Но</b>вое</h4>'), script, "the title", "Новое", "is new");
	caught(swap("<th>мс</th>", '<th>мс</th><th class="n"><i>Цена</i></th>'), script, "the column", "Цена", "is new");
	caught(swap('<option value="max">max</option>', '<option value="max">max</option><option value="ultra">ultra</option>'), script, "the choice", "CloudEffort: ultra", "is new");
	caught(swap('<option value="openai">', '<option value="google">'), script, "the choice", "CloudKind: openai", "is gone");
	caught(swap(">Лимит токенов в час<", ">Предел токенов в час<"), script, "the text", "Предел токенов в час", "is new", "OTHERWISE");
	caught(swap(">Сбросить учёт<", ">Обнулить<"), script, "the text", "Обнулить", "is new");
	caught(swap("на этой странице только показ", "здесь только показ"), script, "the text", "на этой странице только показ", "is gone", "mind.local.note");
	caught(page, swap("button('Одобрить', 'approve', '');", "button('Одобрить', 'approve', '');\n\t\tbutton('Отложить', 'later', '');", script), "the act", "later", "is new", "GuideAct");
	caught(page, swap("make('button', '', 'Отпустить')", "make('button', '', 'Прогнать')", script), "the text", "Прогнать", "is new");
	caught(page, `${script}\npost('/api/ai/cloud/balance', {});`, "/api/ai/cloud/balance", "is new", "world_action.rs");
	caught(page, script.replaceAll("'/api/ai/cloud/test'", "''"), "/api/ai/cloud/test", "is gone");
	const empty = problems("", "");
	assert.equal(empty.length, 9);
	assert.ok(empty.every((problem) => problem.includes("nothing found")));
});
