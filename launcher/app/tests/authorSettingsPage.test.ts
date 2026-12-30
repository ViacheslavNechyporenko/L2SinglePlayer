// The guard of the author's page src\aibots\web\settings.html (ADR-2001): its tabs, headings, columns, buttons, fields, links and
// paths, and every text of it, against what the screen "Settings" repeats. Something new, gone or said in other words fails here and
// says what to do. The lists below are the page as the launcher knows it, in the order of the page.
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";

registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/[\w/]+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const { ru } = await import("../src/i18n/ru.ts");
const { BLOCK_PAGES, PAGE_TABS } = await import("../src/authorPages.ts");

const read = (path: string) => readFileSync(new URL(path, import.meta.url), "utf8").replaceAll("\r\n", "\n");
const HTML = read("../../../src/aibots/web/settings.html");
const SCRIPT = read("../../../src/aibots/web/settings.js");

/** Ids and paths -> the file of src\ui that has it. */
const KNOWN = {
	tab: { server: "AuthorSettings", traders: "settings/Traders", bots: "AuthorSettings", phantoms: "AuthorSettings" },
	button: { signsOpenBtn: "settings/SevenSigns", signsNextBtn: "settings/SevenSigns", tradersAddBtn: "settings/Traders", crystalsReloadBtn: "settings/Crystals" },
	field: { tradersAddId: "settings/Traders", tradersAddPrice: "settings/Traders" },
	/** The places his script fills: the lists, the lines of a state, the results. */
	place: {
		serverErr: "settings/SettingRows",
		serverList: "settings/SettingRows",
		signsLine: "settings/SevenSigns",
		signsRes: "settings/SevenSigns",
		signsNextNote: "settings/SevenSigns",
		tradersHead: "settings/Traders",
		tradersRate: "settings/Traders",
		tradersErr: "settings/Traders",
		tradersList: "settings/Traders",
		tradersAddRes: "settings/Traders",
		botsErr: "settings/SettingRows",
		botsList: "settings/SettingRows",
		mixErr: "settings/SettingRows",
		mixList: "settings/SettingRows",
		crystalsLine: "settings/Crystals",
		crystalsRes: "settings/Crystals",
	},
	/** Without the menu of the site: it has a list of its own. */
	link: { "crystals.html": "settings/Crystals", "ai.html": "Mind" },
	path: {
		"/api/ai/settings": "settings/SettingRows",
		"/api/ai/state": "Settings",
		"/api/ai/traders": "settings/Traders",
		"/api/ai/signs/open": "settings/SevenSigns",
		"/api/ai/signs/next": "settings/SevenSigns",
		"/api/ai/crystals/reload": "settings/Crystals",
	},
} as const;

/** The pages of the menu of the author's site -> the file of src\ui whose button opens each. */
const MENU: Record<string, string> = {
	"index.html": "WebPage",
	"settings.html": "Settings",
	"rank.html": "WebPage",
	"gmshop.html": "AuthorSettings",
	"buffer.html": "AuthorSettings",
	"quests.html": "WebPage",
	"dlab.html": "WebPage",
	"rlab.html": "WebPage",
	"ai.html": "Mind",
	"crystals.html": "settings/Crystals",
};

/** The cards of "My world" bear the names of his menu. */
const CARDS: Record<string, string> = { "rank.html": "page.rank.name", "quests.html": "page.quests.name", "dlab.html": "page.dungeonLab.name", "rlab.html": "page.raidLab.name" };

/** The texts of the page -> the words of the launcher, in the order of the page. */
const TEXTS = {
	heading: ["authorTab.server", "signs.title", "authorTab.traders", "traders.add.title", "authorTab.bots", "mix.title", "crystals.title", "authorTab.phantoms"],
	column: ["good", "on", "live", "auto", "ref", "own", "remove", "result"].map((name) => `traders.col.${name}`),
	label: ["traders.add.id", "traders.add.price"],
	buttonText: ["signs.open", "signs.next", "traders.add.button", "crystals.reload"],
	paragraph: ["pane.server", "signs.about", "traders.about", "pane.bots", "mix.about", "crystals.about", "pane.phantoms"],
	/** Made by his script: "Save" of a key and of a price, "Auto", "Remove". */
	madeButton: ["author.save", "author.save", "traders.toAuto", "traders.col.remove"],
};

const WORD_OF: Record<string, string> = {
	tab: "the tab",
	button: "the button",
	field: "the field",
	place: "the place",
	link: "the link",
	path: "the path",
	heading: "the heading",
	column: "the column",
	label: "the label",
	buttonText: "the text of a button",
	paragraph: "the paragraph",
	madeButton: "the button of settings.js",
};

function every(source: string, pattern: RegExp): string[] {
	return [...source.matchAll(pattern)].map(([, found]) => found!);
}

/** As the launcher keeps it: code between ` and `, no other marks. */
function plain(html: string): string {
	return html
		.replace(/<\/?code>/g, "`")
		.replace(/<[^>]+>/g, "")
		.replace(/\s+/g, " ")
		.trim();
}

interface Page {
	ids: Record<keyof typeof KNOWN, string[]>;
	texts: Record<keyof typeof TEXTS, string[]>;
	/** Buttons and fields nobody can name. */
	nameless: string[];
}

const TOPNAV = /<nav class="topnav"[^>]*>.*?<\/nav>/s;
const linksOf = (html: string) => [...new Set(every(html, /<a\b[^>]*\bhref="([^"#][^"]*)"/g))];

/** The menu of the site: a page the launcher knows nothing of, or one that is gone. */
function menuProblems(html: string): string[] {
	const have = linksOf(TOPNAV.exec(html)?.[0] ?? "");
	const known = Object.keys(MENU);
	if (have.length === 0) {
		return ["the menu: nothing found - the page of the author is built otherwise, mend this test"];
	}
	return [
		...have.filter((one) => !known.includes(one)).map((one) => `a new page of the author "${one}": ask the owner whether the launcher opens it, add it to src-tauri/src/pages.rs and src/ui, then name it in MENU of this test`),
		...known.filter((one) => !have.includes(one)).map((one) => `the page of the author "${one}" is gone from his menu: take it out of the launcher and of this test`),
	];
}

function pageOf(html: string, script: string): Page {
	const body = html.slice(html.indexOf("<main"));
	const id = /\bid="(\w+)"/;
	const tags = (names: string) => every(body, new RegExp(`(<(?:${names})\\b[^>]*>)`, "g"));
	const named = (names: string) => tags(names).flatMap((tag) => id.exec(tag)?.[1] ?? []);
	return {
		ids: {
			tab: every(body, /\bdata-pane="(\w+)"/g),
			button: named("button"),
			field: named("input|select|textarea"),
			place: named("div|span|table|tbody|ul|ol"),
			link: linksOf(html.replace(TOPNAV, "")),
			path: [...new Set(every(script, /["'`](\/api\/[\w/]+)/g))],
		},
		texts: {
			heading: every(body, /<h[2-6]\b[^>]*>(.*?)<\/h[2-6]>/gs).map(plain),
			column: every(body, /<th\b[^>]*>(.*?)<\/th>/gs).map(plain),
			label: every(body, /<label\b[^>]*>(.*?)<\/label>/gs).map(plain),
			buttonText: every(body, /<button\b[^>]*>(.*?)<\/button>/gs).map(plain),
			paragraph: every(body, /<p\b[^>]*>(.*?)<\/p>/gs).map(plain),
			madeButton: every(script, /make\('button', '[^']*', '([^']+)'\)/g),
		},
		nameless: tags("button|input|select|textarea").filter((tag) => !id.test(tag)),
	};
}

const WORDS: Record<string, string> = ru;

/** What the launcher does not repeat; the corruptions below go through it too. */
function problems({ ids, texts, nameless }: Page): string[] {
	const found: string[] = nameless.map((tag) => `a button or a field without an id on the page of the author: ${tag}`);
	const compare = (kind: string, have: string[], known: string[]) => {
		if (have.length === 0) {
			found.push(`${WORD_OF[kind]}: nothing found - the page of the author is built otherwise, mend this test`);
			return;
		}
		const extra = have.filter((one) => !known.includes(one));
		const gone = known.filter((one) => !have.includes(one));
		found.push(...extra.map((one) => `${WORD_OF[kind]} "${one}" is new on the page of the author: add it to src/ui/settings, then name it in this test`));
		found.push(...gone.map((one) => `${WORD_OF[kind]} "${one}" is gone from the page of the author: take it out of src/ui/settings and of this test`));
		if (extra.length === 0 && gone.length === 0 && have.join("\n") !== known.join("\n")) {
			found.push(`${WORD_OF[kind]}: another order or number on the page of the author: ${have.join(" | ")}`);
		}
	};
	for (const [kind, known] of Object.entries(KNOWN)) {
		const have = ids[kind as keyof typeof KNOWN];
		// The order says something of the tabs only.
		compare(kind, kind === "tab" ? have : [...have].sort(), kind === "tab" ? Object.keys(known) : Object.keys(known).sort());
	}
	for (const [kind, words] of Object.entries(TEXTS)) {
		compare(kind, texts[kind as keyof typeof TEXTS], words.map((word) => WORDS[word] ?? `no word ${word}`));
	}
	return found;
}

test("the screen has every block of the author's page, and says it in his words", () => {
	assert.deepEqual(problems(pageOf(HTML, SCRIPT)), []);
});

test("the tabs of the screen are the tabs of the page, in its order", () => {
	assert.deepEqual(PAGE_TABS, pageOf(HTML, SCRIPT).ids.tab);
	assert.deepEqual(PAGE_TABS, every(HTML, /\bdata-tab="(\w+)"/g));
	const strip = every(HTML, /<a\b[^>]*data-tab="\w+"[^>]*>(.*?)<\/a>/g);
	assert.deepEqual(PAGE_TABS.map((tab) => WORDS[`authorTab.${tab}`]), strip);
});

test("the menu of the author's site has no page the launcher does not know of", () => {
	assert.deepEqual(menuProblems(HTML), []);
	const added = HTML.replace('<a href="rank.html" class="item">', '<a href="weather.html" class="item">Погода</a>$&');
	assert.match(menuProblems(added).join("\n"), /^a new page of the author "weather\.html"[^\n]*$/);
	assert.match(menuProblems(HTML.replace(/<a href="rlab\.html".*?<\/a>/, "")).join("\n"), /^the page of the author "rlab\.html" is gone[^\n]*$/);
	assert.match(menuProblems(HTML.replace(TOPNAV, "")).join("\n"), /^the menu: nothing found/);
	const links = new Map([...TOPNAV.exec(HTML)![0].matchAll(/href="([^"]+)" class="item[^>]*>([^<]+)</g)].map(([, page, name]) => [page!, name!]));
	for (const [page, word] of Object.entries(CARDS)) {
		assert.equal(WORDS[word], links.get(page), page);
	}
	assert.ok(read("../../../src/aibots/web/textbook.html").includes(`<title>${WORDS["page.textbook.name"]} — `));
});

const PAGES_RS = read("../src-tauri/src/pages.rs");
const inWeb = (file: string) => existsSync(new URL(`../../../src/aibots/web/${file}`, import.meta.url));
/** The name the launcher's page sends -> the file of the author, as Page of the core has them. */
const addresses = (rust: string) => [...rust.matchAll(/Page::(\w+) => "([^"]*)"/g)].map(([, name, file]) => ({ name: name![0]!.toLowerCase() + name!.slice(1), file: file || "index.html" }));

/** A page the launcher opens has to be there: the browser would show an error of the server instead. */
function addressProblems(rust: string, has: (file: string) => boolean): string[] {
	const pages = addresses(rust);
	return pages.length === 0
		? ["the pages of the core: nothing found - pages.rs is built otherwise, mend this test"]
		: pages.filter(({ file }) => !has(file)).map(({ name, file }) => `the page "${name}": src/aibots/web/${file} is not there - the author has renamed or removed it, mend src-tauri/src/pages.rs and src/ui`);
}

test("every page the launcher opens is a file of the author and has its button", () => {
	assert.deepEqual(addressProblems(PAGES_RS, inWeb), []);
	assert.match(addressProblems(PAGES_RS, (file) => file !== "textbook.html" && inWeb(file)).join("\n"), /^the page "textbook": [^\n]*textbook\.html is not there[^\n]*$/);
	assert.match(addressProblems(PAGES_RS.replace('"rank.html"', '"rating.html"'), inWeb).join("\n"), /^the page "rank": [^\n]*rating\.html is not there[^\n]*$/);
	assert.match(addressProblems("", inWeb).join("\n"), /^the pages of the core: nothing found/);

	const pages = addresses(PAGES_RS);
	const sent = every(/export type PageName = ([^;]+);/.exec(read("../src/project.ts"))![1]!, /"(\w+)"/g);
	assert.deepEqual(sent, pages.map(({ name }) => name));
	assert.deepEqual(pages.map(({ file }) => file).sort(), [...Object.keys(MENU), "textbook.html"].sort());
	const blocks = Object.values(BLOCK_PAGES).map(({ page }) => page);
	for (const { name, file } of pages) {
		const shown = MENU[file] ?? "WebPage";
		if (shown === "AuthorSettings") {
			assert.ok(blocks.includes(name as (typeof blocks)[number]), `nobody opens ${file}`);
		} else {
			assert.match(read(`../src/ui/${shown}.tsx`), new RegExp(`page(: |=)"${name}"`), `nobody opens ${file}`);
		}
	}
});

test("every file named here is there and has what it is named for", () => {
	const files = new Set(Object.values(KNOWN).flatMap((all) => Object.values(all)));
	const own = [...files].filter((file) => file !== "Mind");
	const sources = own.map((file) => read(`../src/ui/${file}.tsx`)).join("\n");
	for (const kind of ["signsOpen", "signsNext", "crystalsReload", "trader"]) {
		assert.ok(sources.includes(`"${kind}"`), `nobody does ${kind}`);
	}
	for (const word of Object.values(TEXTS).flat().filter((word) => !word.startsWith("authorTab."))) {
		assert.ok(sources.includes(`"${word}"`), `nobody shows ${word}`);
	}
});

test("a new, a gone and a changed block are named; an empty page is a failure", () => {
	const after = (from: string, to: string, script = SCRIPT) => {
		assert.ok(HTML.includes(from), from);
		return problems(pageOf(HTML.replace(from, to), script));
	};
	const lines = (all: string[]) => all.join("\n");
	assert.match(lines(after("</main>", '<section data-pane="guilds"></section></main>')), /the tab "guilds" is new [^\n]*src\/ui\/settings/);
	assert.match(lines(after("</main>", "<h3>Погода</h3></main>")), /the heading "Погода" is new/);
	assert.match(lines(after("</main>", '<button type="button" id="rainBtn">Дождь</button></main>')), /the button "rainBtn" is new[^]*the text of a button "Дождь" is new/);
	assert.match(lines(after("</main>", '<input type="checkbox" id="snow"></main>')), /the field "snow" is new/);
	assert.match(lines(after("</main>", '<div id="rainLine"></div></main>')), /the place "rainLine" is new/);
	assert.match(lines(after("</main>", "<button>?</button></main>")), /without an id/);
	assert.match(lines(after('id="crystalsReloadBtn"', 'id="crystalsAgainBtn"')), /the button "crystalsAgainBtn" is new[^]*the button "crystalsReloadBtn" is gone/);
	assert.match(lines(after("Боты записываются с 20 уровня", "Боты записываются с 30 уровня")), /the paragraph "Жрецы[^\n]* is new[^]*the paragraph "[^\n]* is gone/);
	assert.match(lines(after("<th>Авто-цена</th><th>Справочная</th>", "<th>Справочная</th><th>Авто-цена</th>")), /another order/);
	assert.match(lines(after("<main", "<main", `${SCRIPT}\nfetch('/api/ai/weather');`)), /the path "\/api\/ai\/weather" is new/);
	assert.match(lines(after("<main", "<main", SCRIPT.replaceAll("make('button', '', 'Авто')", "null"))), /the button of settings\.js "Авто" is gone/);
	const empty = problems(pageOf("<main></main>", ""));
	assert.equal(empty.filter((line) => line.includes("nothing found")).length, Object.keys(KNOWN).length + Object.keys(TEXTS).length);
});

test("the ends of the lines of the page change nothing", () => {
	assert.deepEqual(pageOf(HTML.replaceAll("\n", "\r\n"), SCRIPT.replaceAll("\n", "\r\n")), pageOf(HTML, SCRIPT));
});
