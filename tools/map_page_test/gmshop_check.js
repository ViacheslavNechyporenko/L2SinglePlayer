'use strict';
/*
 * ADR-1002 (owner quiz 28.12): self-check of the page "GM shop" (src\aibots\web\gmshop.js) under Node - the syntax, then the pure
 * part on made-up rows of /api/gmshop and /api/gmshop/catalog: the items and the lines the page accepts, a price, the line of an
 * item now, the owner's changes and what leaves them, the switches of a category, the view (category, grade, part, search,
 * "only sold"), the counters, the body of the save POST, the words; the text of gmshop.html (the ids the script uses, no inline
 * script, the menu) and the menu link of every other page. No browser, no server.
 * Run from the project root: node tools\map_page_test\gmshop_check.js (tools\gm_stock_test\run.ps1 runs it too).
 * The last line is "GMSHOP CHECK ALL OK (N)" or "GMSHOP CHECK FAILED (k of N)"; the exit code 0 / 1.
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
const file = path.join(web, 'gmshop.js');
let syntax = true;
try {
	childProcess.execFileSync(process.execPath, ['--check', file], { stdio: 'pipe' });
} catch (e) {
	syntax = false;
}
check(syntax, 'gmshop.js: the syntax (node --check)');
const G = require(file);

// ---- the catalog
const rows = [
	{ id: 1, n: 'Short Sword', i: 'weapon_small_sword_i00', c: 'weapon', s: 'sword1', g: 'NONE', p: 768, st: { pAtk: 8, mAtk: 6, junk: 'x' } },
	{ id: 2, n: 'Long Sword', i: 'w2', c: 'weapon', s: 'sword1', g: 'NONE', p: 136000, d: 'A long one.' },
	{ id: 3, n: 'Draconic Bow', i: 'w3', c: 'weapon', s: 'bow', g: 'S', p: 5000000 },
	{ id: 4, n: 'Iron Ore', i: 'e4', c: 'material', s: 'all', g: 'NONE', p: 500 },
	{ id: 5, n: 'Bone Arrow', c: 'shots', s: 'arrow', g: 'weird', p: -3 },
	{ id: 0, n: 'No id' }, { id: 7 }, null, 'junk'
];
const items = G.itemsOf(rows);
eq(items.map((i) => i.id), [1, 2, 3, 4, 5], 'catalog: a row without a whole id or a name is left out');
eq(items[0].stats, { pAtk: 8, mAtk: 6 }, 'catalog: only the numbers of the parameters');
eq([items[4].grade, items[4].ref, items[4].icon], ['NONE', 0, ''], 'catalog: an unknown grade - no grade, a bad price - 0, no icon - none');
eq(G.itemsOf(null), [], 'catalog: no rows - nothing');

// ---- the lines and a price
const saved = G.linesOf([{ id: 1, on: true, bots: true, cur: 57, price: 768 }, { id: 4, on: true, bots: false, cur: 5575, price: 9 }, { id: -1 }, 'x']);
eq([...saved.keys()], [1, 4], 'lines: a broken line is left out');
eq(G.linesOf(undefined).size, 0, 'lines: no rows - none');
eq(G.lineOf({ id: 9, on: 'yes', bots: 1, price: 'abc' }), { id: 9, on: false, bots: false, cur: 57, price: 0 }, 'line: only true is on; no currency - adena; a bad price - 0');
eq([G.priceOf('1 234 567'), G.priceOf('12,5'), G.priceOf(-5), G.priceOf(9e12), G.priceOf(''), G.priceOf(null), G.priceOf('7.9')], [1234567, 125, 0, G.PRICE_MAX, 0, 0, 7], 'price: spaces and commas dropped, 0 .. 2 147 483 647, whole');

// ---- the line of an item now and the owner's changes
let pending = new Map();
eq(G.lineFor(items[1], saved, pending), { id: 2, on: false, bots: false, cur: 57, price: 136000 }, 'now: an item never saved - not sold, the reference price, adena, players only');
eq(G.lineFor(items[0], saved, pending).price, 768, 'now: a saved item - its saved line');
pending = G.edit(items[1], saved, pending, { on: true });
eq(pending.get(2), { id: 2, on: true, bots: false, cur: 57, price: 136000 }, 'edit: switched on - a change; the bots are not let in by themselves');
pending = G.edit(items[1], saved, pending, { price: '200 000' });
eq(pending.get(2).price, 200000, 'edit: a typed price is read as a number');
eq(G.lineFor(items[1], saved, pending).on, true, 'now: the unsaved line is shown');
pending = G.edit(items[1], saved, pending, { on: false, price: 136000 });
check(!pending.has(2), 'edit: back to "not sold" at the reference price - no change left');
pending = G.edit(items[0], saved, pending, { price: 1000 });
pending = G.edit(items[0], saved, pending, { price: 768 });
check(!pending.has(1), 'edit: back to the saved line - no change left');
const before = new Map();
const after = G.edit(items[0], saved, before, { bots: false });
check(before.size === 0 && after.size === 1, 'edit: gives a new set, the old one is not touched');

// ---- the switches of a category
const cat = { id: 'weapon', ru: 'Оружие', graded: true, on: true, bots: true, subs: [] };
let pc = new Map();
eq(G.flagFor(cat, pc), { on: true, bots: true }, 'category: the saved switches');
pc = G.editCat(cat, pc, { bots: false });
eq(G.flagFor(cat, pc), { on: true, bots: false }, 'category: the unsaved switch over the saved');
pc = G.editCat(cat, pc, { bots: true });
check(pc.size === 0, 'category: back to the saved - no change left');

// ---- the view
const none = new Map();
const f = (o) => Object.assign({ query: '', cat: 'weapon', graded: true, grade: 'NONE', sub: '', only: '' }, o);
eq(G.view(items, saved, none, f({})).map((i) => i.id), [1, 2], 'view: a category and a grade; the sold first');
eq(G.view(items, saved, none, f({ grade: 'S' })).map((i) => i.id), [3], 'view: another grade tab');
eq(G.view(items, saved, none, f({ sub: 'bow' })).map((i) => i.id), [], 'view: a part of the category within the grade');
eq(G.view(items, saved, none, f({ cat: 'material', graded: false })).map((i) => i.id), [4], 'view: a category without grades ignores the grade tab');
eq(G.view(items, saved, none, f({ query: 'sword' })).map((i) => i.id), [1, 2], 'view: the search goes over every item, any case');
eq(G.view(items, saved, none, f({ query: 'o' })).map((i) => i.id), [4, 1, 5, 2, 3], 'view: a search over all categories - the sold first, then by the price');
eq(G.view(items, saved, none, f({ query: '3' })).map((i) => i.id), [3], 'view: the search by the id');
eq(G.view(items, saved, none, f({ only: 'on' })).map((i) => i.id), [1], 'view: only what is sold');
eq(G.view(items, saved, none, f({ only: 'off' })).map((i) => i.id), [2], 'view: only what is not sold');
const on2 = G.edit(items[1], saved, none, { on: true });
eq(G.view(items, saved, on2, f({ only: 'on' })).map((i) => i.id), [1, 2], 'view: an unsaved "on" counts as sold');
check(G.matches(items[0], '') && G.matches(items[0], ' SHORT ') && !G.matches(items[0], 'bow'), 'search: an empty line passes all; a part of the name in any case');

// ---- the counters
eq(G.counts(items, saved, none, 'weapon', ''), { on: 1, all: 3 }, 'counters: a category');
eq(G.counts(items, saved, none, 'weapon', 'S'), { on: 0, all: 1 }, 'counters: a grade of a category');
eq(G.counts(items, saved, on2, 'weapon', 'NONE'), { on: 2, all: 2 }, 'counters: an unsaved "on" is counted');

// ---- the save
eq(G.saveBody(new Map(), new Map()), null, 'save: nothing changed - nothing is sent');
let p2 = G.edit(items[2], saved, new Map(), { on: true, bots: true, cur: 5575, price: 12 });
p2 = G.edit(items[0], saved, p2, { on: false });
eq(G.saveBody(p2, G.editCat(cat, new Map(), { on: false })), { cats: { weapon: { on: false, bots: true } }, items: [{ id: 1, on: false, bots: true, cur: 57, price: 768 }, { id: 3, on: true, bots: true, cur: 5575, price: 12 }] }, 'save: only the changed switches and lines, the lines by the id');

// ---- the words
eq([G.money(0), G.money(999), G.money(1234567), G.money('x')], ['0', '999', '1 234 567', '0'], 'money: the thousands apart');
eq(G.statLines({ critRate: 8, pAtk: 8, zzz: 1, mAtk: 6 }), [['Физ. атака', '8'], ['Маг. атака', '6'], ['Крит', '8'], ['zzz', '1']], 'parameters: the known ones first, in Russian; an unknown one by its key');
eq(G.statLines(null), [], 'parameters: none');
eq([G.iconSrc('weapon_small_sword_i00'), G.iconSrc('../x'), G.iconSrc(''), G.iconSrc(null)], ['icons/weapon_small_sword_i00.png', '', '', ''], 'icon: only a plain file name of the folder icons');
eq([G.dirtyText(new Map(), new Map()), G.dirtyText(p2, new Map())], ['Изменений нет', 'Несохранённых изменений: 2'], 'the line of the unsaved changes');
eq(G.currencies(saved, p2), [57, 5575], 'currencies: adena, ancient adena, then the others in use - each once');
eq(G.currencies(G.linesOf([{ id: 1, on: true, cur: 1458, price: 1 }]), new Map()), [57, 5575, 1458], 'currencies: another one in use is offered');

// ---- the texts
const html = fs.readFileSync(path.join(web, 'gmshop.html'), 'utf8');
const js = fs.readFileSync(file, 'utf8');
const ids = new Set();
for (const m of js.matchAll(/\$\('([A-Za-z0-9_]+)'\)/g)) ids.add(m[1]);
check(ids.size >= 15, 'gmshop.js asks for its elements by id (' + ids.size + ')');
for (const id of ids) check(new RegExp('id="' + id + '"').test(html), 'gmshop.html has the element #' + id);
check(!/<script(?![^>]*\bsrc=)[^>]*>/i.test(html), 'gmshop.html: no inline script');
check(/<script src="gmshop\.js"><\/script>/.test(html) && /href="ai\.css"/.test(html) && /href="nav\.css"/.test(html), 'gmshop.html: its script and the stylesheets');
check(/<a href="gmshop\.html" class="item on" aria-current="page">ГМ-шоп<\/a>/.test(html), 'gmshop.html: its own menu item is the current one');
check(!/innerHTML|insertAdjacentHTML|document\.write/.test(js), 'gmshop.js: server values go into the page as text only');
check(/'X-AiMap': '1'/.test(js), 'gmshop.js: the save carries the header X-AiMap');
const pages = fs.readdirSync(web).filter((n) => n.endsWith('.html'));
check(pages.length >= 9, 'the pages of the map server (' + pages.length + ')');
for (const name of pages) {
	const text = fs.readFileSync(path.join(web, name), 'utf8');
	check(/<a href="gmshop\.html" class="item[^"]*"[^>]*>ГМ-шоп<\/a>/.test(text), name + ': the menu has the link "ГМ-шоп"');
}

console.log(failed === 0 ? 'GMSHOP CHECK ALL OK (' + total + ')' : 'GMSHOP CHECK FAILED (' + failed + ' of ' + total + ')');
process.exit(failed === 0 ? 0 : 1);
