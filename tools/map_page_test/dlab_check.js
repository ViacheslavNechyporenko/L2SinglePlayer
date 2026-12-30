'use strict';
/*
 * ADR-0143 (owner quiz 25.12): self-check of the dungeon lab's page (src\aibots\web\dlab.js) under Node - the syntax, then the pure
 * part: the supplies and the commands the owner types, a line of the timeline, what makes the group forms draw again, the classes by
 * tier; the text of dlab.html (the ids the script uses, no inline script). No browser, no server.
 * Run from the project root: node tools\map_page_test\dlab_check.js (tools\dungeon_lab_test\run.ps1 runs it too).
 * The last line is "DLAB CHECK ALL OK (N)" or "DLAB CHECK FAILED (k of N)"; the exit code 0 / 1.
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
const jsFile = path.join(web, 'dlab.js');
check(childProcess.spawnSync(process.execPath, ['--check', jsFile]).status === 0, 'dlab.js parses');
const page = require(jsFile);

eq(page.parseSupplies('3031: 2000\n1061 100'), { 1061: 100, 3031: 2000 }, 'supplies by lines');
eq(page.parseSupplies('57=5, 57:6'), { 57: 11 }, 'the same item twice is summed');
eq(page.parseSupplies(''), {}, 'no supplies');
eq(page.parseSupplies('  \n\n'), {}, 'blank lines');
eq(page.parseSupplies('1061x50'), { 1061: 50 }, 'id x count');
check(page.parseSupplies('potion: 5') === null, 'a name instead of an id is an error');
check(page.parseSupplies('57: 0') === null, 'a zero count is an error');
check(page.parseSupplies('57') === null, 'an id without a count is an error');
check(page.parseSupplies('57: -3') === null, 'a negative count is an error');
check(page.parseSupplies('57: 12345678') === null, 'a count too long is an error');

eq(page.parseCommands('go 1,2,3; attack Lith ;; look'), ['go 1,2,3', 'attack Lith', 'look'], 'commands by semicolons');
eq(page.parseCommands('  '), [], 'no commands');
eq(page.parseCommands('say hello, world'), ['say hello, world'], 'a comma stays inside a command');

const at = new Date(2026, 11, 25, 7, 8, 9, 42).getTime();
eq(page.timeOf(at), '07:08:09.042', 'the time of a line');
const line = page.lineOf({ at, kind: 'FACT', who: 'Dl1Bishop', text: 'HP 50%', x: 1, y: 2, z: -3 });
check(line.startsWith('07:08:09.042 FACT   Dl1Bishop') && line.endsWith('| HP 50%  @1,2,-3'), 'a line with a place: ' + line);
check(!page.lineOf({ at, kind: 'OWNER', who: 'Owner', text: 'why', x: 0, y: 0, z: 0 }).includes('@'), 'a line without a place');
check(page.lineOf({ at, kind: 'SYS', text: 'x' }).includes(' | x'), 'a line without a name');

const state = {
	groups: [{ id: 1, dungeon: 'Catacomb', start: [1, 2, 3], mode: 'ROOM', rooms: ['a'], params: { emptySec: 20 }, puller: '', started: false, roomAt: 0, phase: '' }],
	bots: [{ name: 'Dl1Bishop', group: 1, hp: 50, mp: 60 }],
	rooms: [{ id: 'a', note: 'x' }]
};
const sig = page.formsSignature(state);
const moved = JSON.parse(JSON.stringify(state));
moved.bots[0].hp = 10;
moved.groups[0].started = true;
moved.groups[0].phase = 'PULL';
moved.groups[0].roomAt = 1;
moved.rooms[0].note = 'other';
check(page.formsSignature(moved) === sig, 'live numbers do not draw the forms again');
for (const change of [(s) => { s.groups[0].mode = 'SWEEP'; }, (s) => { s.groups[0].rooms.push('b'); }, (s) => { s.bots[0].group = 2; }, (s) => { s.rooms.push({ id: 'b' }); }, (s) => { s.groups[0].params.emptySec = 5; }, (s) => { s.groups[0].puller = 'Dl1Bishop'; }, (s) => { s.groups[0].start = [9, 9, 9]; }, (s) => { s.bots.push({ name: 'Dl2Gladiator', group: 1 }); }]) {
	const s = JSON.parse(JSON.stringify(state));
	change(s);
	check(page.formsSignature(s) !== sig, 'a change of the settings draws the forms again: ' + change);
}
eq(page.formsSignature({}), '[[],[],[]]', 'an empty state');

const tiers = page.classesByTier([{ id: 2, name: 'GLADIATOR', tier: 2 }, { id: 16, name: 'BISHOP', tier: 2 }, { id: 1, name: 'WARRIOR', tier: 1 }, { id: 88, name: 'DUELIST', tier: 3 }, { id: 0, name: 'FIGHTER', tier: 0 }]);
eq(tiers[2].map((c) => c.name), ['BISHOP', 'GLADIATOR'], 'the second professions by name');
check(tiers[1].length === 1 && tiers[3].length === 1, 'the tiers');
eq(page.classesByTier(null), { 1: [], 2: [], 3: [] }, 'no classes');
eq(page.className('ELEMENTAL_SUMMONER'), 'Elemental Summoner', 'a class name for the eyes');
eq(page.className('DARK_ELF'), 'Dark Elf', 'a race for the eyes');
eq(page.KINDS, ['INTENT', 'FACT', 'MARK', 'OWNER', 'CLAUDE', 'CMD', 'SYS', 'RAID'], 'the kinds of the timeline');

const js = fs.readFileSync(jsFile, 'utf8');
const html = fs.readFileSync(path.join(web, 'dlab.html'), 'utf8');
const ids = new Set();
for (const m of js.matchAll(/\$\('([A-Za-z0-9]+)'\)/g)) ids.add(m[1]);
check(ids.size >= 30, 'the script names its elements (' + ids.size + ')');
for (const id of ids) check(html.includes('id="' + id + '"'), 'dlab.html has #' + id);
check(!/<script(?![^>]*\bsrc=)[^>]*>/.test(html), 'no inline script in dlab.html');
check(!/\son[a-z]+\s*=/.test(html), 'no inline handlers in dlab.html');
check(html.includes('href="ai.css"'), 'the common stylesheet');
check(!/innerHTML|insertAdjacentHTML|document\.write/.test(js), 'server values go in as text only');
for (const k of page.KINDS) check(html.includes('#log .' + k + ' '), 'a colour for ' + k);

console.log(failed === 0 ? 'DLAB CHECK ALL OK (' + total + ')' : 'DLAB CHECK FAILED (' + failed + ' of ' + total + ')');
process.exit(failed === 0 ? 0 : 1);
