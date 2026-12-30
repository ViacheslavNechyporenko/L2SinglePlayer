'use strict';
/*
 * ADR-1004 (owner quiz 28.12): self-check of the page "Buffer" (src\aibots\web\buffer.js) under Node - the syntax, then the pure part
 * on made-up rows of /api/buffer and /api/buffer/catalog: the buffs and the lines the page accepts, a price, the line of a buff now,
 * the owner's changes and what leaves them, the switches of a category, the view (category, search), the counters, the body of the
 * save POST, the words; the text of buffer.html (the ids the script uses, no inline script, the menu) and the menu link of every
 * other page - right after "ГМ-шоп". No browser, no server.
 * Run from the project root: node tools\map_page_test\buffer_check.js (tools\buffer_test\run.ps1 runs it too).
 * The last line is "BUFFER CHECK ALL OK (N)" or "BUFFER CHECK FAILED (k of N)"; the exit code 0 / 1.
 */
const fs = require('fs');
const path = require('path');
const childProcess = require('child_process');

let total = 0;
let failed = 0;
function check(ok, what) {
	total++;
	if (!ok) {
		failed++;
		console.log('FAIL: ' + what);
	}
}
function eq(got, want, what) {
	const a = JSON.stringify(got);
	const b = JSON.stringify(want);
	check(a === b, what + (a === b ? '' : ' - got ' + a + ', want ' + b));
}

const web = path.join(__dirname, '..', '..', 'src', 'aibots', 'web');
const file = path.join(web, 'buffer.js');
let syntax = true;
try {
	childProcess.execFileSync(process.execPath, ['--check', file], { stdio: 'pipe' });
} catch (e) {
	syntax = false;
}
check(syntax, 'buffer.js: the syntax (node --check)');
const B = require(file);

// The catalog and the lines.
eq(B.buffOf({ id: 1068, n: 'Might', c: 'buffs', max: 3, i: 'skill1068', d: 'P. Atk.' }), { id: 1068, n: 'Might', c: 'buffs', max: 3, i: 'skill1068', d: 'P. Atk.' }, 'a buff of the catalog is taken');
eq(B.buffOf({ id: 1068, n: 'Might', c: 'buffs' }), { id: 1068, n: 'Might', c: 'buffs', max: 1, i: '', d: '' }, 'no level, no words, no icon - level 1, empty words');
check(B.buffOf({ id: 0, n: 'x', c: 'buffs' }) === null && B.buffOf({ id: 5, n: '', c: 'buffs' }) === null && B.buffOf(null) === null && B.buffOf({ id: 5, n: 'x' }) === null, 'a row without an id, a name or a category is left out');
eq(B.buffsOf([{ id: 1, n: 'a', c: 'x' }, 'junk', { id: 2 }]).length, 1, 'buffsOf keeps only the good rows');
eq(B.buffsOf('nothing'), [], 'not a list - no buffs');
eq(B.lineOf({ id: 7, on: true, bots: false, price: 500, level: 2 }), { id: 7, on: true, bots: false, price: 500, level: 2 }, 'a line is taken');
eq(B.lineOf({ id: 7, on: 'yes', price: -1 }), { id: 7, on: false, bots: false, price: -1, level: 0 }, 'only true is on; no price of its own is "by the level" (-1)');
check(B.lineOf({ id: 'x' }) === null, 'a line without an id is left out');
check(B.linesOf([{ id: 1, on: true }, null, { id: 2 }]).size === 2, 'linesOf: a map by the id');

// The price.
eq(B.priceOf('1 500'), 1500, 'a price with a space');
eq(B.priceOf(0), 0, 'zero is a price (free)');
eq(B.priceOf('2000000000'), 2000000000, 'the top price');
check(B.priceOf('2000000001') === null && B.priceOf('-5') === null && B.priceOf('1.5') === null && B.priceOf('') === null && B.priceOf('abc') === null, 'too much, a negative, a fraction, nothing, words - no price');

// The owner's changes.
const lines = B.linesOf([{ id: 1068, on: true, bots: true, price: 0, level: 0 }, { id: 395, on: false, bots: false, price: 0, level: 0 }]);
let pending = new Map();
eq(B.lineFor(1068, lines, pending).on, true, 'the saved line shows');
eq(B.lineFor(9, lines, pending), { id: 9, on: false, bots: false, price: -1, level: 0 }, 'a buff with no line is off, priced by the level');
pending = B.edit(pending, lines, 1068, { price: 300 });
eq(B.lineFor(1068, lines, pending).price, 300, 'the unsaved price shows over the saved');
check(pending.size === 1, 'one change waits');
pending = B.edit(pending, lines, 1068, { price: 0 });
check(pending.size === 0, 'back to the saved value - no change left');
pending = B.edit(pending, lines, 395, { on: true });
pending = B.edit(pending, lines, 395, { bots: true });
eq(pending.get(395), { id: 395, on: true, bots: true, price: 0, level: 0 }, 'two edits of one line are one change');

// The categories.
const cats = [{ id: 'buffs', ru: 'Бафы', on: true, bots: true }, { id: 'hero', ru: 'Геройские', on: false, bots: false }];
let pc = new Map();
eq(B.flagFor('hero', cats, pc), { on: false, bots: false }, 'the saved switches of a category');
pc = B.editCat(pc, cats, 'hero', { on: true });
eq(B.flagFor('hero', cats, pc), { on: true, bots: false }, 'the category switched on, "for the bots" untouched');
pc = B.editCat(pc, cats, 'hero', { on: false });
check(pc.size === 0, 'switched back - no change left');

// The view and the counters.
const buffs = B.buffsOf([{ id: 1068, n: 'Might', c: 'buffs', max: 3 }, { id: 1086, n: 'Haste', c: 'buffs', max: 2 }, { id: 395, n: 'Heroic Miracle', c: 'hero', max: 1 }]);
eq(B.view(buffs, 'buffs', '').map((b) => b.id), [1068, 1086], 'a category shows its buffs');
eq(B.view(buffs, 'buffs', 'hero').map((b) => b.id), [395], 'a search goes over every category');
eq(B.view(buffs, 'hero', '1086').map((b) => b.id), [1086], 'a search by the id');
eq(B.view(buffs, 'hero', '  MIGHT ').map((b) => b.id), [1068], 'a search ignores case and spaces around');
eq(B.counts(buffs, lines, new Map()), { buffs: { all: 2, on: 1 }, hero: { all: 1, on: 0 } }, 'the counters: all and on');
eq(B.counts(buffs, lines, pending).hero, { all: 1, on: 1 }, 'the counters follow the unsaved changes');

// The save.
check(B.saveBody(new Map(), new Map()) === null, 'nothing changed - nothing to save');
pc = B.editCat(new Map(), cats, 'hero', { on: true });
eq(B.saveBody(pending, pc), { cats: { hero: { on: true, bots: false } }, buffs: [{ id: 395, on: true, bots: true, price: 0, level: 0 }] }, 'the save carries only what changed');

// The level of the buffer and the price of a full set (owner 28.12).
const sets = B.setsOf(null);
eq(sets, { 1: 100000, 2: 240000, max: 350000 }, 'the default prices of a full set');
eq(B.setsOf({ 1: 50000, 2: 'x', max: -1 }), { 1: 50000, 2: 240000, max: 350000 }, 'a bad set price falls back to the default');
eq([B.unit(100000, 20), B.unit(240000, 20), B.unit(350000, 20)], [5000, 12000, 17500], 'one buff: the set by 20 (the buff places of a character), to a hundred');
eq(B.unit(350000), 17500, 'no slots from the server - 20');
eq([B.tierOf(1), B.tierOf(2), B.tierOf(3), B.tierOf(0)], [1, 2, 0, 0], 'a level is paid as 1, 2 or the highest');
eq(B.priceFor({ price: -1, level: 0 }, 0, sets, 20), 17500, 'the highest tier: 17 500 a buff');
eq(B.priceFor({ price: -1, level: 0 }, 1, sets, 20), 5000, 'tier 1: 5 000');
eq(B.priceFor({ price: -1, level: 2 }, 0, sets, 20), 12000, 'its own level 2 is paid as level 2');
eq(B.priceFor({ price: 0, level: 0 }, 0, sets, 20), 0, 'its own price 0 is free');
eq([B.levelFor({ level: 0 }, 0, 3), B.levelFor({ level: 0 }, 2, 3), B.levelFor({ level: 0 }, 2, 1), B.levelFor({ level: 5 }, 1, 3)], [3, 2, 1, 3], 'the level cast: the tier or its own, never over the top');
const savedBase = { tier: 0, sets };
let base = B.editBase({}, savedBase, { tier: 2 });
eq(base, { tier: 2 }, 'the tier changed');
base = B.editBase(base, savedBase, { sets: { max: 400000 } });
eq(base, { tier: 2, sets: { max: 400000 } }, 'a set price changed too');
eq(B.baseCount(base), 2, 'two changes of the base');
eq(B.editBase(base, savedBase, { tier: 0, sets: { max: 350000 } }), {}, 'back to the saved - no change left');
eq(B.saveBody(new Map(), new Map(), base), { cats: {}, buffs: [], tier: 2, sets: { max: 400000 } }, 'the save carries the tier and the changed set price');
check(B.saveBody(new Map(), new Map(), {}) === null, 'no change of the base - nothing to save');
const savedCur = { tier: 0, sets: { 1: 100000, 2: 240000, max: 350000 }, cur: 57 };
let cb = B.editBase({}, savedCur, { cur: 5575 });
eq(cb, { cur: 5575 }, 'another currency is a change');
eq(B.baseCount(cb), 1, 'the currency counts as one change');
eq(B.saveBody(new Map(), new Map(), cb), { cats: {}, buffs: [], cur: 5575 }, 'the save carries the currency');
eq(B.editBase(cb, savedCur, { tier: 1 }), { tier: 1, cur: 5575 }, 'the currency stays when the level changes');
eq(B.editBase(cb, savedCur, { cur: 57 }), {}, 'back to the saved currency - no change left');
check(B.curOf(' 5575 ') === 5575 && B.curOf('0') === null && B.curOf('abc') === null && B.curOf('') === null && B.curOf('1.5') === null, 'the currency is typed as an item id');
check(B.CURRENCIES.length === 2 && B.CURRENCIES[0].id === 57 && B.CURRENCIES[1].id === 5575, 'quick buttons: adena and Ancient Adena');
check(B.iconSrc('skill1204') === 'icons/skill1204.png' && B.iconSrc('') === '' && B.iconSrc('../x') === '' && B.iconSrc(undefined) === '', 'the picture of a buff is a plain file of the icons folder');
check(fs.existsSync(path.join(web, 'icons', 'skill1204.png')) && fs.existsSync(path.join(web, 'icons', 'skill0271.png')), 'the icons of the buffs lie beside the pages');
eq(B.dirtyText(new Map(), new Map(), base), 'Несохранённых изменений: 2', 'the base changes are counted');

// The words.
eq(B.money(1234567), '1 234 567', 'thousands apart');
eq(B.dirtyText(new Map(), new Map()), 'Изменений нет', 'no changes');
eq(B.dirtyText(pending, pc), 'Несохранённых изменений: 2', 'the count of changes');
eq(B.whoText({ on: false }, { on: true, bots: true }), 'не бафается', 'a buff that is off');
eq(B.whoText({ on: true, bots: true }, { on: false, bots: true }), 'категория выключена', 'a buff of a category that is off');
eq(B.whoText({ on: true, bots: true }, { on: true, bots: true }), 'игрокам и ботам', 'for everybody');
eq(B.whoText({ on: true, bots: true }, { on: true, bots: false }), 'только игрокам', 'the category is not for the bots');
eq(B.whoText({ on: true, bots: false }, { on: true, bots: true }), 'только игрокам', 'the buff is not for the bots');

// The page.
const js = fs.readFileSync(file, 'utf8');
check(/id="currency"/.test(fs.readFileSync(path.join(web, 'buffer.html'), 'utf8')) && /\$\('currency'\)/.test(js) && /make\('img', 'ico'\)/.test(js), 'the page has the currency block and draws the icons');
const html = fs.readFileSync(path.join(web, 'buffer.html'), 'utf8');
const ids = new Set();
for (const m of js.matchAll(/\$\('([A-Za-z]+)'\)/g)) ids.add(m[1]);
check(ids.size >= 12, 'buffer.js asks for its elements by id (' + ids.size + ')');
for (const id of ids) check(new RegExp('id="' + id + '"').test(html), 'buffer.html has the element #' + id);
check(!/<script(?![^>]*\bsrc=)[^>]*>/i.test(html), 'buffer.html: no inline script');
check(/<script src="buffer\.js"><\/script>/.test(html) && /href="ai\.css"/.test(html) && /href="nav\.css"/.test(html), 'buffer.html: its script and the stylesheets');
check(/<a href="buffer\.html" class="item on" aria-current="page">Бафер<\/a>/.test(html), 'buffer.html: its own menu item is the current one');
check(!/innerHTML|insertAdjacentHTML|document\.write/.test(js), 'buffer.js: server values go into the page as text only');
check(/'X-AiMap': '1'/.test(js), 'buffer.js: the save carries the header X-AiMap');
const pages = fs.readdirSync(web).filter((n) => n.endsWith('.html'));
check(pages.length >= 10, 'the pages of the map server (' + pages.length + ')');
for (const name of pages) {
	const text = fs.readFileSync(path.join(web, name), 'utf8');
	check(/<a href="gmshop\.html"[^>]*>ГМ-шоп<\/a>\s*<a href="buffer\.html" class="item[^"]*"[^>]*>Бафер<\/a>/.test(text), name + ': the menu has "Бафер" right after "ГМ-шоп"');
	const nav = (text.match(/<nav class="topnav"[\s\S]*?<\/nav>/) || [''])[0];
	check((nav.match(/aria-current="page"/g) || []).length === 1, name + ': one current item in the top menu');
}

console.log(failed === 0 ? 'BUFFER CHECK ALL OK (' + total + ')' : 'BUFFER CHECK FAILED (' + failed + ' of ' + total + ')');
process.exit(failed === 0 ? 0 : 1);
