// The rules of the screen "Settings" (src\authorPages.ts). The Russian lines are held against the author's own functions: his page
// settings.js is run here as Node runs it, in a context that has nothing but `module`.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { registerHooks } from "node:module";
import { test } from "node:test";
import vm from "node:vm";

registerHooks({
	resolve: (specifier, context, next) => next(/^\.{1,2}\/[\w/]+$/.test(specifier) ? `${specifier}.ts` : specifier, context),
});
const {
	BLOCK_PAGES,
	blockPages,
	blocksOf,
	blockTitle,
	crystalsLine,
	goodName,
	itemId,
	keyLine,
	mixShares,
	pageLook,
	pageTabs,
	PAGE_TABS,
	pieces,
	priceFits,
	priceHint,
	priceKind,
	priceOrDash,
	rateLine,
	resultLine,
	settingTitle,
	settingWords,
	shareText,
	signsLine,
	signsNextAsk,
	signsNextNote,
	spanText,
	tradersHead,
} = await import("../src/authorPages.ts");
const { ru } = await import("../src/i18n/ru.ts");
const { en } = await import("../src/i18n/en.ts");
type Row = import("../src/authorSettings.ts").Row;
type Signs = import("../src/worldState.ts").SignsPart;
type Result = import("../src/worldState.ts").ActionResult;

const SOURCE = readFileSync(new URL("../../../src/aibots/web/settings.js", import.meta.url), "utf8");
type Blocks = { title: string; keys: string[] }[];
interface AuthorPage {
	LABELS: Record<string, { title: string; hint: string }>;
	SERVER_BLOCKS: Blocks;
	blocksOf: (list: { key: string }[], blocks: Blocks) => { title: string; items: { key: string }[] }[];
	spanOf: (minutes: unknown) => string;
	signsLine: (signs: unknown) => string;
	signsNextAsk: (signs: unknown) => string;
	signsNextButton: (signs: unknown) => { disabled: boolean; note: string };
	headOf: (traders: unknown) => { text: string; cls: string };
	rateOf: (traders: unknown) => string;
	goodCells: (good: unknown) => Record<string, string>;
	priceHint: (raw: string, ref: number) => string;
	crystalsLine: (crystals: unknown) => string;
	money: (price: unknown) => string;
}
const context = vm.createContext({ module: { exports: {} } });
vm.runInContext(SOURCE, context, { timeout: 5000 });
const author = (context as { module: { exports: AuthorPage } }).module.exports;
/** As data of this context: deepEqual tells the arrays of another one apart. */
const HIS_BLOCKS = JSON.parse(JSON.stringify(author.SERVER_BLOCKS)) as Blocks;

/** The launcher groups the digits with no-break spaces. */
const same = (mine: string | null, his: string, about: unknown) => assert.equal((mine ?? "").replaceAll("\u00a0", " "), his.replaceAll("\u00a0", " "), JSON.stringify(about));

const NO_CYRILLIC = /^[^а-яё]*$/i;

function rowOf(key: string, more: Partial<Row> = {}): Row {
	return { key, known: true, kind: "number", value: "1", switch: null, note: "A comment.", tab: "bots", choices: [], bounds: null, unit: null, ...more };
}

test("the tabs of the author, \"Other\" only with a key of a tab the launcher does not know", () => {
	assert.deepEqual(pageTabs([]), PAGE_TABS);
	assert.deepEqual(pageTabs([rowOf("A", { tab: "ai" })]), PAGE_TABS, "the keys of the AI are on another screen");
	assert.deepEqual(pageTabs([rowOf("A", { tab: "other" })]), [...PAGE_TABS, "other"]);
});

/** The keys of the tab "server" as a world gives them, of the core's table (its guard holds it against AiConsole.TABS). */
const TABLE = readFileSync(new URL("../src-tauri/src/author_settings.rs", import.meta.url), "utf8");
const SERVER_KEYS = [...TABLE.matchAll(/\b(?:switch\("(\w+)"|known\("(\w+)", Kind::\w+), Server,/g)].map(([, one, other]) => (one ?? other)!);

test("the blocks of the tab \"server\": the headings, the keys and the order of the author", () => {
	assert.ok(SERVER_KEYS.length >= 24, `keys found: ${SERVER_KEYS.length}`);
	const mine = (keys: string[], blocks?: Blocks) => blocksOf(keys.map((key) => rowOf(key, { tab: "server" })), blocks).map(({ title, rows }) => ({ title, keys: rows.map(({ key }) => key) }));
	const his = (keys: string[], blocks: Blocks) =>
		Array.from(author.blocksOf(keys.map((key) => ({ key })), blocks), ({ title, items }) => ({ title, keys: Array.from(items, ({ key }) => key) }));
	const lists = [SERVER_KEYS, [...SERVER_KEYS].reverse(), ["Strange", ...SERVER_KEYS, "Stranger"], ["Strange"], ["GmShop", "SiegeHour"], []];
	for (const keys of lists) {
		assert.deepEqual(mine(keys), his(keys, HIS_BLOCKS), keys.join());
		assert.deepEqual(mine(keys).flatMap((block) => block.keys).sort(), [...keys].sort(), "no key is lost and none is there twice");
	}
	// All the keys: every block of his page is there, as he writes it.
	assert.deepEqual(mine(SERVER_KEYS), HIS_BLOCKS);
	const last = mine(["GmShop", "Strange", "ClanCrests", "Stranger"]);
	assert.deepEqual(last, [{ title: "ГМ-шоп", keys: ["GmShop"] }, { title: "Второстепенное", keys: ["Strange", "Stranger", "ClanCrests"] }]);
	// A list with a key taken out or two blocks changed about is seen by the comparison above.
	const [first, ...rest] = HIS_BLOCKS;
	for (const other of [[...rest, first!], [{ ...first!, keys: first!.keys.slice(1) }, ...rest], [{ ...first!, title: "Другое" }, ...rest]]) {
		assert.notDeepEqual(mine(SERVER_KEYS, other), mine(SERVER_KEYS));
		assert.deepEqual(mine(SERVER_KEYS, other), his(SERVER_KEYS, other));
	}
});

test("a block with a page of its own has its button; a key the author has renamed is named here", () => {
	/** The keys of the buttons that would silently not be there. */
	const lost = (blocks: Blocks) => Object.keys(BLOCK_PAGES).filter((key) => blocks.filter(({ keys }) => keys.includes(key)).length !== 1 || !SERVER_KEYS.includes(key));
	assert.deepEqual(lost(HIS_BLOCKS), [], "the author has taken the key out of his blocks: tie the button of BLOCK_PAGES to the key he has now");
	assert.deepEqual(lost(HIS_BLOCKS.map(({ title, keys }) => ({ title, keys: keys.map((key) => (key === "NpcBuffer" ? "TownBuffer" : key)) }))), ["NpcBuffer"]);
	const buttons = blocksOf(SERVER_KEYS.map((key) => rowOf(key, { tab: "server" }))).map(({ title, rows }) => [title, ...blockPages(rows).map(({ page }) => page)]);
	assert.deepEqual(buttons.filter((block) => block.length > 1), [["ГМ-шоп", "gmShop"], ["Бафер", "buffer"]]);
	assert.deepEqual(blockPages([rowOf("constructor", { tab: "server" })]), []);
});

test("a button of a page: only the pressed one opens, a closed one gives the true reason", () => {
	const free = { busy: null, opening: null };
	assert.deepEqual(pageLook("open", free, "rank"), { open: true, opens: false, sleeps: false, why: "page.state.open" });
	const map = { busy: "page", opening: "map" } as const;
	assert.deepEqual(pageLook("open", map, "map"), { open: false, opens: true, sleeps: false, why: "page.state.open" });
	assert.deepEqual(pageLook("open", map, "rank"), { open: false, opens: false, sleeps: false, why: "page.state.open" });
	assert.equal(pageLook("open", { busy: "setMemory", opening: null }, "rank").why, "author.reason.busy");
	assert.deepEqual(pageLook("asleep", { busy: "wake", opening: null }, "map"), { open: false, opens: false, sleeps: true, why: "page.state.asleep" });
	assert.equal(pageLook(null, free, "map").why, "page.state.unknown");
	assert.equal(pageLook("occupied", free, "map").open, false);
	assert.ok(ru["author.reason.busy"]);
});

test("a heading of a block: the author's in Russian, the launcher's in English, his own if it has none", () => {
	for (const { title } of HIS_BLOCKS) {
		assert.equal(blockTitle("ru", title), title);
		assert.match(blockTitle("en", title), NO_CYRILLIC);
	}
	assert.equal(blockTitle("en", "Осады"), "Sieges");
	assert.equal(blockTitle("en", "Погода"), "Погода");
	assert.equal(blockTitle("en", "constructor"), "constructor");
});

test("the Seven Signs: the lines and the question of the author", () => {
	for (const minutes of [0, 5, 59, 60, 61.9, 1439, 1440, 3125, 10_065, -1, NaN, undefined, null]) {
		// His page takes null for 0 (Number(null)); the launcher does not know it.
		same(spanText("ru", minutes), minutes === null ? "—" : author.spanOf(minutes), minutes);
	}
	const weeks: (Signs | null)[] = [null, ...[0, 1, 2, 3, 7].map((period) => ({ period, name: "Seal Validation", cycle: 4, minutes: 3_125 })), { period: 0, name: "x" }];
	for (const week of weeks) {
		same(signsLine("ru", week), author.signsLine(week), week);
		same(signsNextAsk("ru", week), author.signsNextAsk(week), week);
		assert.match(signsLine("en", week), NO_CYRILLIC);
		assert.match(signsNextAsk("en", week), NO_CYRILLIC);
	}
	assert.match(signsNextAsk("ru", { period: 3 }), /обнулятся/, "after the validation all is reset, and the question says so");
	assert.doesNotMatch(signsNextAsk("ru", { period: 1 }), /обнулятся/);
	for (const keeper of [true, false]) {
		same(signsNextNote("ru", { period: 1, keeper }), author.signsNextButton({ period: 1, keeper }).note, keeper);
	}
	const asked = /signsPress\('([^']+)', \(\) => post\(SIGNS_OPEN_PATH/.exec(SOURCE)?.[1];
	assert.equal(ru["signs.askOpen"], asked, "the question before the registration opens");
	// The note names the setting as its own line does.
	assert.ok(ru["signs.keeper"].includes(`«${settingTitle("ru", "SignsAlwaysOpen")}»`));
	assert.ok(en["signs.keeper"].includes(`"${settingTitle("en", "SignsAlwaysOpen")}"`));
	assert.ok(en["signs.about"].includes(`"${settingTitle("en", "SignsAlwaysOpen")}"`));
});

test("the traders: the state of the shop, the rate, the prices and the hint of the author", () => {
	for (const traders of [null, { open: true }, { open: false }, {}]) {
		const his = author.headOf(traders);
		const mine = tradersHead("ru", traders);
		same(mine.text, his.text, traders);
		assert.equal(mine.tone, { okline: "tone-ok", warnline: "tone-attention", err: "tone-error" }[his.cls]);
	}
	for (const adenaRate of [1, 10, 1.25, 0, undefined, NaN]) {
		same(rateLine("ru", { adenaRate }), author.rateOf({ adenaRate }), adenaRate);
	}
	assert.match(rateLine("en", { adenaRate: 1.25 }), /x1\.25/);
	for (const price of [-1, 0, 1, 999, 1000, 12_500, 500_000_000, undefined, null, NaN]) {
		same(priceOrDash(price), author.money(price), price);
	}
	for (const good of [{ id: 1, name: "", price: null, live: 5 }, { id: 2, name: "Thread", price: 750, live: 750 }]) {
		const his = author.goodCells(good);
		assert.equal(goodName("ru", good), his.title);
		assert.equal(priceKind("ru", good), his.kind);
	}
	assert.equal(priceKind("ru", { id: 3, price: null, live: -1 }), null, "without a price there is no kind of it");
	for (const typed of ["", " ", "abc", "1.5", "12345678901", "0", "99", "100", " 750 "]) {
		same(priceHint("ru", typed, 100), author.priceHint(typed, 100), typed);
		same(priceHint("ru", typed, -1), author.priceHint(typed, -1), typed);
	}
	assert.equal(priceHint("en", "99", 100), "below the reference price (100) - the server will refuse");
});

test("what the core cannot send is not sent; what the server may refuse is", () => {
	assert.deepEqual(["", "x", "-5", "1.5", "12345678901"].map(priceFits), [false, false, false, false, false]);
	assert.deepEqual(["0", "1", " 99 ", "1234567890"].map(priceFits), [true, true, true, true]);
	assert.deepEqual(["57", " 9201 ", "2147483647"].map(itemId), [57, 9201, 2_147_483_647]);
	assert.deepEqual(["", "0", "-1", "x", "1.5", "2147483648", "99999999999"].map(itemId), [null, null, null, null, null, null, null]);
});

test("the crystallization: the line of the author", () => {
	for (const crystals of [
		null,
		{ enabled: true, listed: 512, orders: 0, read: "20:31:05", error: null },
		{ enabled: false, listed: 0, orders: 2, read: null, error: "строка 3 не читается" },
		{ enabled: true },
	]) {
		same(crystalsLine("ru", crystals), author.crystalsLine(crystals), crystals);
	}
	assert.match(crystalsLine("en", { enabled: true, listed: 1, orders: 0, read: "20:31", error: "x" }), NO_CYRILLIC);
});

test("the words of a key: the author's, then the launcher's, then none", () => {
	for (const [key, words] of Object.entries(author.LABELS)) {
		assert.deepEqual(settingWords("ru", key), { title: words.title, hint: words.hint }, key);
	}
	assert.equal(settingTitle("ru", "PkPerHour"), "ПК ботами");
	assert.equal(settingTitle("en", "PkPerHour"), "PK by the bots");
	assert.equal(settingTitle("en", "SiegeHour"), "Hour the siege starts");
	assert.equal(settingTitle("en", "MixTanks"), "Share of new bots: tanks");
	assert.match(settingWords("en", "MixTanks")!.hint, /^Paladin, Dark Avenger, Temple Knight, Shillien Knight\. Weight:/);
	for (const strange of ["MysteryKnob", "MixNobody", "Mix", "constructor", "toString"]) {
		assert.equal(settingWords("ru", strange), null, strange);
		assert.equal(settingWords("en", strange), null, strange);
		assert.equal(settingTitle("en", strange), strange);
	}
	assert.equal(keyLine("ru", rowOf("GmShop")), "GmShop");
	assert.equal(keyLine("ru", rowOf("GmShop", { value: "" })), "GmShop — значения нет в life.ini");
	assert.equal(keyLine("en", rowOf("GmShop", { value: null })), "GmShop — life.ini has no value");
	assert.equal(keyLine("ru", rowOf("MysteryKnob")), null, "its name is the key already");
	assert.equal(keyLine("ru", rowOf("MysteryKnob", { value: "" })), "значения нет в life.ini");
	assert.equal(keyLine("ru", rowOf("GmShop", { value: "0" })), "GmShop", "0 is a value");
});

test("the shares of the classes: the weight of the sum; no sum and an unread weight give none", () => {
	const mix = (values: (string | null)[]) => values.map((value, index) => rowOf(`Mix${index}`, { value, bounds: { min: 0, max: 1000, integer: true, zero: false } }));
	assert.deepEqual([...mixShares([rowOf("PkPerHour", { value: "50" }), ...mix(["10", "30", "0"])])], [["Mix0", 25], ["Mix1", 75], ["Mix2", 0]]);
	assert.deepEqual([...mixShares(mix(["5000", "1000"])).values()], [50, 50], "as the server reads them: up to 1000");
	assert.deepEqual([...mixShares(mix(["0", "0"])).values()], [null, null], "all zeros - all professions evenly, not 0 %");
	assert.deepEqual([...mixShares(mix(["10", null])).values()], [null, null]);
	const shares = mixShares(mix(["1", "7"]));
	assert.equal(shareText("ru", shares, "Mix0"), "12,5 %");
	assert.equal(shareText("en", shares, "Mix0"), "12.5 %");
	assert.equal(shareText("ru", mixShares(mix(["0"])), "Mix0"), "—");
	assert.equal(shareText("ru", shares, "PkPerHour"), null);
});

test("what an action came to: every outcome has its words, a refusal the server's", () => {
	const words = { done: "crystals.done", warning: "crystals.doneBadly" } as const;
	const answered = (outcome: object, warning: string | null = null) => ({ kind: "answered", outcome, warning, data: null }) as Result;
	assert.deepEqual(resultLine("ru", answered({ kind: "saved" }), words), { text: "Перечитано.", tone: "tone-ok" });
	assert.deepEqual(resultLine("ru", answered({ kind: "saved" }, "строка 3"), words), { text: "Прочитан с ошибкой: строка 3", tone: "tone-error" });
	assert.deepEqual(resultLine("ru", answered({ kind: "refused", text: "цена ниже справочной" }), words), { text: "Сервер отказал: цена ниже справочной", tone: "tone-error" });
	assert.equal(resultLine("en", answered({ kind: "refused", text: " " }), words).text, en["author.outcome.refusedSilent"]);
	for (const kind of ["unknown", "closed", "notSent", "foreign", "failed"]) {
		const line = resultLine("ru", answered({ kind }), words);
		assert.ok(line.text.length > 10 && line.tone === "tone-attention", kind);
	}
	assert.equal(resultLine("ru", { kind: "rejected", reason: "busy" }, words).text, ru["author.reason.busy"]);
	assert.equal(resultLine("ru", { kind: "rejected", reason: "it broke" }, words).text, "Не сделано: it broke");
});

test("a text with code in it", () => {
	assert.deepEqual(pieces("после `//aibot reload` или"), [
		{ text: "после ", code: false },
		{ text: "//aibot reload", code: true },
		{ text: " или", code: false },
	]);
	assert.deepEqual(pieces("просто"), [{ text: "просто", code: false }]);
	for (const words of [ru, en] as Record<string, string>[]) {
		for (const [key, text] of Object.entries(words)) {
			assert.equal((text.split("`").length - 1) % 2, 0, `an odd number of marks: ${key}`);
		}
	}
});
