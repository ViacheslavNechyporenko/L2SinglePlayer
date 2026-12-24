'use strict';
/*
 * ADR-0103 (owner quiz 24.12): self-check of the page "what the bots break into crystals by themselves" (src\aibots\web\crystals.js)
 * under Node - the syntax (node --check of crystals.js and settings.js), then the pure part on made-up rows of /api/ai/crystals/list:
 * the rows the page accepts, the grades and the three categories, the groups, the search, the counters, the unsaved changes, the body
 * of the save POST, the state line, the icon address; the text of crystals.html (the ids the script uses, no inline script, the
 * stylesheet) and the crystals line of settings.js. No browser, no server.
 * Run from the project root: node tools\map_page_test\crystals_check.js (tools\crystal_test\run.ps1 runs it too).
 * The last line is "CRYSTALS CHECK ALL OK (N)" or "CRYSTALS CHECK FAILED (k of N)"; the exit code 0 / 1.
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
	check(a === b, what + ' - got ' + a + ', want ' + b);
}

const web = path.join(__dirname, '..', '..', 'src', 'aibots', 'web');
for (const f of ['crystals.js', 'settings.js']) {
	const r = childProcess.spawnSync(process.execPath, ['--check', path.join(web, f)], { encoding: 'utf8' });
	check(r.status === 0, 'node --check ' + f + (r.status === 0 ? '' : ': ' + String(r.stderr).trim()));
}

const C = require(path.join(web, 'crystals.js'));
const S = require(path.join(web, 'settings.js'));

// the paths and the order of the page
eq([C.LIST_PATH, C.SAVE_PATH, C.RELOAD_PATH], ['/api/ai/crystals/list', '/api/ai/crystals/save', '/api/ai/crystals/reload'], 'the three paths of the server');
eq(C.GRADES, ['D', 'C', 'B', 'A', 'S'], 'the grades in the order of the tabs');
eq(C.CATS.map((c) => C.CAT_TITLES[c]), ['Оружие', 'Броня', 'Бижутерия'], 'the three categories in Russian');

// rows
const raw = [
	{ id: 1, name: 'Saber', grade: 'D', cat: 'weapon', slot: 'weapon', kind: 'SWORD1H', on: true },
	{ id: 2, name: 'Bone Staff', grade: 'D', cat: 'weapon', slot: 'weapon', kind: 'MAGIC', on: false },
	{ id: 3, name: 'Odd Rod', grade: 'D', cat: 'weapon', slot: 'weapon', kind: 'FISHINGROD', on: false },
	{ id: 4, name: 'Bone Helmet', grade: 'D', cat: 'armor', slot: 'head', kind: '', on: true },
	{ id: 5, name: 'Brigandine Shield', grade: 'D', cat: 'armor', slot: 'shield', kind: '', on: false },
	{ id: 6, name: 'Necklace of Devotion', grade: 'D', cat: 'jewel', slot: 'neck', kind: '', on: false },
	{ id: 7, name: 'Homunkulus\'s Sword', grade: 'C', cat: 'weapon', slot: 'weapon', kind: 'SWORD1H', on: 'yes' },
	{ id: 8, name: 'Ring of Ages', grade: 'C', cat: 'jewel', slot: 'finger', kind: '', on: true },
	{ id: 0, name: 'Zero', grade: 'D', cat: 'weapon' },
	{ id: 9, name: '', grade: 'D', cat: 'weapon' },
	{ id: 10, name: 'No Grade', grade: 'NG', cat: 'weapon' },
	{ id: 11, name: 'Pet Thing', grade: 'D', cat: 'pet' },
	{ id: 1.5, name: 'Half', grade: 'D', cat: 'weapon' },
	null,
	'x'
];
const rows = C.rowsOf(raw);
eq(rows.map((r) => r.id), [1, 2, 3, 4, 5, 6, 7, 8], 'rowsOf: a row without a whole id, a name, a grade D-S or a category is dropped');
eq(rows[6].on, false, 'rowOf: on is true only for the boolean true');
eq(C.rowsOf(null), [], 'rowsOf: no list - no rows');
eq(C.rowOf({ id: '12', name: 'X', grade: 'S', cat: 'jewel' }), { id: 12, name: 'X', grade: 'S', cat: 'jewel', slot: '', kind: '', on: false }, 'rowOf: the id as text, no slot / kind');

// groups and sections
eq([C.groupKey(rows[0]), C.groupKey(rows[2]), C.groupKey(rows[3]), C.groupKey(rows[5])], ['SWORD1H', '', 'head', 'neck'], 'groupKey: a weapon by its kind, the rest by the slot, an unknown kind - the rest');
const d = C.sections(rows, 'D', '');
eq(d.map((s) => s.title), ['Оружие', 'Броня', 'Бижутерия'], 'sections D: the three categories in order');
eq(d[0].groups.map((g) => [g.title, g.rows.map((r) => r.id)]), [['Мечи', [1]], ['Оружие магов', [2]], ['Прочее', [3]]], 'sections D: the weapon groups in the order of the page, empty ones left out');
eq(d[1].groups.map((g) => g.title), ['Шлемы', 'Щиты'], 'sections D: the armor groups');
eq(C.sections(rows, 'C', '').map((s) => s.cat), ['weapon', 'jewel'], 'sections C: a category without rows is left out');
eq(C.sections(rows, 'B', ''), [], 'sections B: nothing');
eq(C.sections(rows, 'D', 'bone').map((s) => s.groups.map((g) => g.rows.map((r) => r.id))), [[[2]], [[4]]], 'the search: a part of the name, any case');
eq(C.sections(rows, 'D', ' 6 ').map((s) => s.cat), ['jewel'], 'the search: the id');
check(C.matches(rows[0], '') && C.matches(rows[0], null) && !C.matches(rows[0], 'staff'), 'matches: an empty line passes all');
for (const cat of C.CATS) {
	check(C.GROUPS[cat][C.GROUPS[cat].length - 1][0] === '', 'the last group of ' + cat + ' is "the rest"');
}

// counters, changes, the save
const saved = C.markedOf(rows);
eq(Array.from(saved), [1, 4, 8], 'markedOf: the ids the server holds');
eq([C.count(rows, saved, 'D', null), C.count(rows, saved, 'D', 'weapon'), C.count(rows, saved, 'C', 'jewel'), C.count(rows, saved, 'S', null)], [{ all: 6, on: 2 }, { all: 3, on: 1 }, { all: 1, on: 1 }, { all: 0, on: 0 }], 'count: by the grade and by the category');
const now = new Set([1, 2, 5]);
eq(C.changes(saved, saved, true, true), 0, 'changes: nothing');
eq(C.changes(saved, now, true, true), 4, 'changes: two added, two removed');
eq(C.changes(saved, saved, true, false), 1, 'changes: only the main switch');
eq(C.saveBody(true, new Set([30, 4, 1200])), { enabled: true, list: [4, 30, 1200] }, 'saveBody: the whole list, sorted by number');
eq(C.saveBody('yes', new Set()), { enabled: false, list: [] }, 'saveBody: enabled is a boolean; an empty list is a list');

eq(Array.from(C.defaultsOf(rows, [2, 1, 999, 'x', 1.5])).sort(), [1, 2], 'defaultsOf: only the rows of the page');
eq(C.defaultsOf(rows, null).size, 0, 'defaultsOf: no defaults');

// the state line and the icons
eq(C.stateLine(null), 'Состояние неизвестно: сервер его не отдал.', 'stateLine: no state');
eq(C.stateLine({ enabled: true, listed: 12, orders: 1, read: '24.12 10:00:00', error: null }), 'Боты бьют вещи из списка сами. В списке: 12. Заказов игроков в работе: 1. Файл прочитан 24.12 10:00:00.', 'stateLine: on');
eq(C.stateLine({ enabled: false, listed: 0, orders: 0, error: 'not JSON' }), 'Боты сами ничего не бьют. В списке: 0. Заказов игроков в работе: 0. Ошибка файла: not JSON.', 'stateLine: off with the error');
const index = { format: 1, icons: { 1: 'weapon_saber_i00', 2: '../evil', 3: 5 } };
eq([C.iconOf(index, 1), C.iconOf(index, 2), C.iconOf(index, 3), C.iconOf(index, 4), C.iconOf(null, 1), C.iconOf({}, 1)], ['icons/weapon_saber_i00.png', '', '', '', '', ''], 'iconOf: the file of the project; a name that is not a plain file name - no icon');

// the real index of the project: every name is a plain file name and the file is there
const real = JSON.parse(fs.readFileSync(path.join(web, 'icons', 'index.json'), 'utf8'));
const names = new Set(Object.values(real.icons));
let plain = 0;
let files = 0;
for (const n of names) {
	if (C.iconOf({ icons: { 1: n } }, 1)) plain++;
	if (fs.existsSync(path.join(web, 'icons', n + '.png'))) files++;
}
check(names.size > 500 && plain === names.size && files === names.size, 'icons\\index.json: ' + names.size + ' names, plain ' + plain + ', files ' + files);

// the text of the page
const html = fs.readFileSync(path.join(web, 'crystals.html'), 'utf8');
const js = fs.readFileSync(path.join(web, 'crystals.js'), 'utf8');
const ids = new Set();
for (const m of js.matchAll(/\$\('([A-Za-z]+)'\)/g)) ids.add(m[1]);
for (const g of C.GRADES) {
	ids.add('tab' + g);
	ids.add('tabCount' + g);
}
const missing = Array.from(ids).filter((id) => !html.includes('id="' + id + '"'));
check(ids.size >= 20 && missing.length === 0, 'crystals.html has every id the script uses (' + ids.size + ')' + (missing.length ? ': no ' + missing.join(', ') : ''));
check((html.match(/<script/g) || []).length === 1 && html.includes('<script src="crystals.js"></script>'), 'crystals.html: one script, the file crystals.js');
check(html.includes('href="ai.css"') && html.includes('href="settings.html#bots"'), 'crystals.html: the shared stylesheet, the link back');
check(!/https?:\/\//.test(html) && !/https?:\/\//.test(js), 'the page asks nothing outside the server');
check(!js.includes('innerHTML') && !js.includes('insertAdjacentHTML') && !js.includes('document.write'), 'crystals.js: server values only as text, never as markup');
check(js.includes("post(LIST_PATH, {})") && js.includes('post(SAVE_PATH, saveBody(enabled, marked))') && js.includes('post(RELOAD_PATH, {})') && !/fetch\((LIST|SAVE|RELOAD)_PATH/.test(js), 'crystals.js: the three requests only through the POST helper');

// settings.js: the crystals line of the tab "bots" and the link to the page
eq(S.crystalsLine({ enabled: true, listed: 7, orders: 2, read: '24.12 10:00:00' }), 'Включена. Вещей в списке владельца: 7. Заказов игроков в работе: 2. Файл прочитан 24.12 10:00:00.', 'settings.js crystalsLine: the list');
eq(S.crystalsLine({ enabled: false, error: 'bad' }), 'Выключена. Вещей в списке владельца: —. Заказов игроков в работе: —. Ошибка файла: bad.', 'settings.js crystalsLine: off, the error, no numbers');
eq(S.crystalsLine(undefined), 'Настройки кристаллизации неизвестны: сервер их не отдал.', 'settings.js crystalsLine: no part of the state');
const settings = fs.readFileSync(path.join(web, 'settings.html'), 'utf8');
check(settings.includes('href="crystals.html"') && !settings.includes('gear_tier') && !settings.includes('always_low'), 'settings.html: the link to the page, no words of the old tiers');

console.log(failed === 0 ? 'CRYSTALS CHECK ALL OK (' + total + ')' : 'CRYSTALS CHECK FAILED (' + failed + ' of ' + total + ')');
process.exit(failed === 0 ? 0 : 1);
