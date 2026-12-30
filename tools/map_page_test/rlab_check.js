'use strict';
/*
 * Self-check of the raid lab's page (src\aibots\web\rlab.html, rlab.js) under Node: the syntax; the pure part; the texts (the ids the
 * script uses, which path goes through get() and which through post(), no markup from server values, the 7 steps of the help); the page
 * part on a small stand-in for the browser (elements, fetch) - a server that does not know the paths yet, no GM, a fight with hostile
 * names, the buttons and the bodies they send. No real browser, no server: how the page looks is not checked here.
 * Run from the project root: node tools\map_page_test\rlab_check.js
 * The last line is "RLAB CHECK ALL OK (N)" or "RLAB CHECK FAILED (k of N)"; the exit code 0 / 1.
 */
const fs = require('fs');
const path = require('path');
const vm = require('vm');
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
const jsFile = path.join(web, 'rlab.js');
check(childProcess.spawnSync(process.execPath, ['--check', jsFile]).status === 0, 'rlab.js parses');
const page = require(jsFile);
const js = fs.readFileSync(jsFile, 'utf8').replace(/\r\n/g, '\n');
const html = fs.readFileSync(path.join(web, 'rlab.html'), 'utf8').replace(/\r\n/g, '\n');

// ---------------------------------------------------------------- the pure part

eq(page.parseCommands('go 1,2,3; attack Lith ;; look'), ['go 1,2,3', 'attack Lith', 'look'], 'commands by semicolons');
eq(page.parseCommands('  '), [], 'no commands');
const at = new Date(2026, 11, 27, 7, 8, 9, 42).getTime();
eq(page.lineOf({ at, kind: 'RAID', who: 'Boss', text: 'HP 50%', x: 1, y: 2, z: -3 }), '07:08:09.042 RAID   Boss           | HP 50%  @1,2,-3', 'a line with a place');
check(!page.lineOf({ at, kind: 'SYS', text: 'x', x: 0, y: 0, z: 0 }).includes('@'), 'a line without a place');
const all = new Set(page.KINDS);
check(page.shown('FACT', 'A', all, '') && page.shown('FACT', 'A', all, 'A') && !page.shown('FACT', 'B', all, 'A'), 'the filter by a bot');
check(page.shown('RAID', 'Boss', all, 'A') && !page.shown('RAID', 'Boss', new Set(['FACT']), ''), 'the raid events: seen with a bot chosen, hidden by their kind');
eq(page.nextSeq(-1, { last: 9, entries: [{ seq: 4 }, { seq: 7 }] }), 7, 'the number of the last entry');
eq(page.nextSeq(-1, { last: 0, entries: [] }), 0, 'an empty timeline');
eq(page.nextSeq(7, { last: 7, entries: [] }), 7, 'nothing new');
eq(page.nextSeq(70, { last: 3, entries: [] }), -1, 'the server was restarted - the tail anew');
eq([0, 55.4, 120, -5, 'x', undefined].map(page.percent), [0, 55, 100, 0, 0, 0], 'percents');
eq(page.className('ELEMENTAL_SUMMONER'), 'Elemental Summoner', 'a class name for the eyes');
const classes = [{ id: 2, name: 'GLADIATOR', tier: 2, race: 'HUMAN' }, { id: 16, name: 'BISHOP', tier: 2, race: 'HUMAN' }, { id: 43, name: 'SHILLIEN_ELDER', tier: 2, race: 'DARK_ELF' }, { id: 0, name: 'FIGHTER', tier: 0, race: 'HUMAN' }];
eq(page.classesByTier(classes, '')[2].map((c) => c.id), [16, 2, 43], 'the classes by name');
eq(page.classesByTier(classes, 'shil dark')[2].map((c) => c.id), [43], 'the search of a class');
eq(page.classesByTier(null, ''), { 1: [], 2: [], 3: [] }, 'no classes');
const bosses = [{ id: 3, name: 'Zed', level: 40, status: 'DEAD' }, { id: 1, name: 'Queen', level: 60, status: 'ALIVE' }, { id: 2, name: 'Alpha', level: 40 }];
eq(page.bossList(bosses, '').map((b) => b.id), [2, 3, 1], 'the bosses by level, then by name');
eq(page.bossList(bosses, 'QUE').map((b) => b.id), [1], 'the search of a boss');
eq(page.bossList(bosses, '40').map((b) => b.id), [2, 3], 'the search by level');
eq(page.bossList(null, ''), [], 'no bosses');
eq(bosses.map((b) => page.bossLabel(b, true)), ['40 ур. — Zed (убит)', '60 ур. — Queen (жив)', '40 ур. — Alpha (неизвестно)'], 'the labels of the bosses');
eq(page.scopeLabel('mages', bosses), 'босс со свитой магов', 'a scope');
eq(page.scopeLabel('boss:1', bosses), 'личное для босса Queen', 'a scope of one boss');
eq(page.scopeLabel('boss:77', bosses), 'личное для босса № 77', 'a scope of an unknown boss');
eq(Object.keys(page.SCOPES), ['all', 'fighters', 'mages', 'healers', 'mana'], 'the scopes of the contract');
eq(page.pickGroups({ pack: 1, reserve: 9 }, 'pack', 3), { pack: 3, reserve: 9 }, 'another group of the squad');
eq(page.pickGroups({ pack: 1, reserve: 9 }, 'pack', 9), { pack: 9, reserve: 1 }, 'the squad takes the reserve - they swap');
eq(page.pickGroups({ pack: 1, reserve: 9 }, 'reserve', 0), { pack: 1, reserve: 9 }, 'no such group');
eq([null, 'x', '{"pack":2,"reserve":2}', '{"pack":0,"reserve":2}'].map(page.readGroups), Array(4).fill({ pack: 1, reserve: 9 }), 'broken groups - the defaults');
eq(page.readGroups('{"pack":2,"reserve":3}'), { pack: 2, reserve: 3 }, 'the groups remembered');
eq(page.botDoing({ online: false }), 'нет в мире', 'a bot not in the world');
eq(page.botDoing({ online: true, dead: true, target: 'X' }), 'МЁРТВ', 'a dead bot');
eq(page.botDoing({ online: true, onIt: '0', note: '' }), 'стоит', 'a bot that stands');
eq(page.botDoing({ online: true, target: 'X', onIt: '2: Orc x2', doing: 'go 1,2,3', note: 'n' }), 'по команде: go 1,2,3 · цель: X · его бьют: 2: Orc x2', 'a bot in a fight');
const steps = page.cleanSteps([{ who: ' танк ', act: 'бьёт' }, { who: ' ', act: '' }, { check: 'x' }]);
eq(steps, [{ who: 'танк', act: 'бьёт', check: '', fail: '' }, { who: '', act: '', check: 'x', fail: '' }], 'the steps of the form');
check(page.planError({ title: 'a', bossId: 0, steps }).startsWith('Шаг 2'), 'a step without an action');
check(page.planError({ title: '', bossId: 0, steps }) && page.planError({ title: 'a', bossId: null, steps }) && page.planError({ title: 'a', bossId: 0, steps: [] }), 'a plan that cannot be saved');
eq(page.planError({ title: 'a', bossId: 0, steps: steps.slice(0, 1) }), '', 'a good plan');
eq(page.answerError(200, { ok: true }), '', 'a good answer');
eq(page.answerError(200, { classes: [] }), '', 'a good answer without "ok"');
eq(page.answerError(200, { ok: false, error: 'why' }), 'why', 'the words of the server');
check(page.answerError(404, { error: 'unknown' }).includes('404') && page.answerError(200, null) && page.answerError(500, {}) && page.answerError(200, { ok: false }), 'other bad answers');

// ---------------------------------------------------------------- the texts

const READS = ['/api/rlab/state', '/api/rlab/meta', '/api/dlab/state', '/api/dlab/meta', '/api/dlab/log'];
const WRITES = ['/api/rlab/boss/spawn', '/api/rlab/boss/remove', '/api/rlab/boss/revive', '/api/rlab/boss/goto', '/api/rlab/squad/here', '/api/rlab/squad/fight', '/api/rlab/squad/stop', '/api/rlab/squad/mana', '/api/rlab/plan', '/api/rlab/plan/settle', '/api/rlab/plan/delete', '/api/rlab/rule', '/api/rlab/rule/settle', '/api/rlab/rule/delete',
	'/api/dlab/create', '/api/dlab/remove', '/api/dlab/regroup', '/api/dlab/command', '/api/dlab/mark'];

/** The texts of a script and a page -> what is wrong with them. */
function textFaults(script, markup) {
	const out = [];
	const ids = new Set([...script.matchAll(/\$\('([A-Za-z0-9]+)'\)/g)].map((m) => m[1]));
	for (const m of script.matchAll(/bossPicker\('(\w+)', '(\w+)'/g)) ids.add(m[1]).add(m[2]);
	for (const m of script.matchAll(/onEnter\('(\w+)'/g)) ids.add(m[1]);
	if (ids.size < 50) out.push('too few elements named: ' + ids.size);
	for (const id of ids) if (markup.split('id="' + id + '"').length !== 2) out.push('rlab.html must have one #' + id);
	const got = new Set();
	const posted = new Set();
	for (const m of script.matchAll(/(.{0,12})(['"`])(\/api\/[^'"`]*)\2/g)) {
		const call = /\b(get|post)\($/.exec(m[1]);
		if (!call) out.push('a path outside get() / post(): ' + m[3]);
		else (call[1] === 'get' ? got : posted).add(m[3]);
	}
	for (const p of got) if (!READS.includes(p)) out.push('get() asks ' + p);
	for (const p of posted) if (!WRITES.includes(p)) out.push('post() sends to ' + p);
	for (const p of READS) if (!got.has(p)) out.push('nobody reads ' + p);
	for (const p of WRITES) if (!posted.has(p)) out.push('nobody sends to ' + p);
	if ((script.match(/\bfetch\(/g) || []).length !== 2 || /XMLHttpRequest|sendBeacon/.test(script)) out.push('a request past get() / post()');
	if (!/method: 'POST', headers: \{[^}]*'X-AiMap': '1'/.test(script)) out.push('post() without its header');
	if (/innerHTML|outerHTML|insertAdjacentHTML|document\.write|\beval\(|new Function/.test(script)) out.push('markup from values');
	return out;
}
eq(textFaults(js, html), [], 'the texts of the page');
for (const [what, from, to] of [
	['a missing id', "$('packHere')", "$('packThere')"], ['a changing path read by GET', "post('/api/rlab/boss/goto'", "get('/api/rlab/boss/goto'"],
	['innerHTML', 'n.textContent = v', 'n.innerHTML = v'], ['no header', "'X-AiMap': '1'", "'X-Other': '1'"], ['a bare fetch', "post('/api/rlab/plan/delete'", "fetch('/api/rlab/plan/delete'"]
]) check(js.includes(from) && textFaults(js.replace(from, to), html).length > 0, 'the check catches: ' + what);

check(!/<script(?![^>]*\bsrc=)[^>]*>/.test(html), 'no inline script');
check(!/\son[a-z]+\s*=/.test(html), 'no inline handlers');
check(!/(?:src|href)="(?:https?:)?\/\//.test(html) && !/url\(|@import/.test(html), 'no resources from the network');
check(html.includes('href="ai.css"') && html.includes('src="rlab.js"') && !html.includes('dlab.js'), 'the common stylesheet and its own script');
check(html.includes('href="index.html"') && html.includes('href="dlab.html"'), 'the links to the map and to the dungeon lab');
check(html.includes('Claude действует только по подтверждённому плану'), 'the words about the confirmed plan');
const help = /<details[^>]*id="help"[^>]*\bopen\b[^>]*>([\s\S]*?)<\/details>/.exec(html);
check(!!help, 'the help is open at the first visit');
eq(help ? (help[1].match(/<li>/g) || []).length : 0, 7, 'the 7 steps of the help');
for (const word of ['Зайдите в игру ГМом', 'Соберите пачку', 'Пачку ко мне', 'Поставить рядом', 'нажмите «Подтвердить»', 'Скажите «начинай»', 'После боя']) check(!!help && help[1].includes(word), 'the help says: ' + word);
const order = ['id="help"', 'id="squad"', 'id="boss"', 'id="plan"', 'id="rules"', 'id="feed"'].map((s) => html.indexOf(s));
check(order.every((n, i) => n > (i ? order[i - 1] : 0)), 'the blocks go in the order of work');
for (const k of page.KINDS) check(html.includes('#log .' + k + ' '), 'a colour for ' + k);
check(fs.readFileSync(path.join(web, 'index.html'), 'utf8').includes('href="rlab.html"'), 'the map links to the page');

// ---------------------------------------------------------------- the page on a stand-in for the browser

class El {
	constructor(tag) {
		Object.assign(this, { tag, children: [], parent: null, listeners: {}, dataset: {}, style: {}, own: '', plain: '', selectedIndex: 0, hidden: false, disabled: false, checked: false });
	}
	get options() { return this.children.flatMap((c) => c.tag === 'option' ? [c] : c.options); }
	get value() {
		if (this.tag !== 'select') return this.plain;
		const o = this.options[this.selectedIndex];
		return o ? o.value : '';
	}
	set value(v) {
		if (this.tag === 'select') this.selectedIndex = this.options.findIndex((o) => o.value === String(v));
		else this.plain = String(v);
	}
	get textContent() { return this.own + this.children.map((c) => c.textContent).join(''); }
	set textContent(v) { this.replaceChildren(); this.own = String(v); }
	get firstChild() { return this.children[0] || null; }
	addEventListener(name, fn) { (this.listeners[name] = this.listeners[name] || []).push(fn); }
	fire(name, event) { for (const fn of this.listeners[name] || []) fn(event || {}); }
	remove() { if (this.parent) this.parent.children.splice(this.parent.children.indexOf(this), 1); this.parent = null; }
	removeChild(n) { n.remove(); }
	insertBefore(n, ref) {
		n.remove();
		this.children.splice(ref ? this.children.indexOf(ref) : this.children.length, 0, n);
		n.parent = this;
	}
	appendChild(n) { this.insertBefore(n, null); }
	replaceChildren(...kids) {
		for (const c of [...this.children]) c.remove();
		this.own = '';
		for (const k of kids) this.appendChild(k);
		this.selectedIndex = 0;
	}
	scrollIntoView() {}
	focus() {}
	/** Every element inside. */
	inside() { return this.children.flatMap((c) => [c, ...c.inside()]); }
	button(text) { return this.inside().find((n) => n.tag === 'button' && n.textContent === text && !n.hidden); }
}

function browser(serve) {
	const byId = {};
	for (const m of html.matchAll(/<(\w+)\b([^>]*)\bid="(\w+)"([^>]*)>/g)) {
		const n = byId[m[3]] = new El(m[1]);
		const attrs = m[2] + m[4];
		n.hidden = /\shidden\b/.test(attrs);
		n.checked = /\schecked\b/.test(attrs);
		n.open = /\sopen\b/.test(attrs);
		const value = /\bvalue="([^"]*)"/.exec(attrs);
		if (value) n.value = value[1];
		const inner = html.slice(m.index + m[0].length);
		if (m[1] === 'select') {
			for (const o of inner.slice(0, inner.indexOf('</select>')).matchAll(/<option value="([^"]*)">/g)) {
				const kid = new El('option');
				kid.value = o[1];
				n.appendChild(kid);
			}
		} else if (/^[^<]+/.test(inner)) n.own = /^[^<]*/.exec(inner)[0].trim();
	}
	const store = {};
	const timers = [];
	const calls = [];
	let ready = null;
	const world = {
		$: (id) => byId[id], store, calls, confirm: true,
		async settle() { for (let i = 0; i < 30; i++) await new Promise((r) => setImmediate(r)); },
		async tick() { timers.forEach((fn) => fn()); await world.settle(); },
		async press(button) { button.fire('click'); await world.settle(); },
		posts: () => calls.filter((c) => c.method === 'POST')
	};
	const context = {
		console,
		document: { getElementById: (id) => byId[id] || null, createElement: (tag) => new El(tag), addEventListener: (name, fn) => { ready = fn; }, activeElement: null },
		localStorage: { getItem: (k) => k in store ? store[k] : null, setItem: (k, v) => { store[k] = String(v); } },
		confirm: () => world.confirm,
		setInterval: (fn) => { timers.push(fn); },
		setTimeout: (fn) => { timers.push(fn); },
		fetch: async (url, init) => {
			const call = { path: url.split('?')[0], url, method: init.method || 'GET', headers: init.headers || {}, body: init.body ? JSON.parse(init.body) : null };
			calls.push(call);
			const [status, body] = serve(call);
			return { status, text: async () => typeof body === 'string' ? body : JSON.stringify(body) };
		}
	};
	vm.runInNewContext(js, context, { filename: 'rlab.js' });
	ready();
	return world;
}

const BAD = '<img src=x onerror=alert(1)>';

async function scenes() {
	// The server is older than the page: every path is unknown.
	const old = browser(() => [404, { error: 'unknown path' }]);
	await old.settle();
	check(old.$('stateErr').textContent.split('\n').length >= 4 && old.$('stateErr').textContent.includes('404'), 'an old server: the error line says what is missing');
	check(old.$('conn').textContent === 'нет связи с сервером' && old.$('gmBanner').hidden, 'an old server: no link, nothing said about the GM');
	const asked = old.calls.length;
	await old.tick();
	check(old.calls.length >= asked + 5, 'an old server: the polling goes on');
	check(old.calls.every((c) => c.method === 'GET'), 'nothing is sent by itself');

	// A new server; a fight.
	const step = { who: 'танк', act: 'держит ' + BAD, check: 'босс бьёт танка', fail: 'позвать второго' };
	const server = {
		raidDown: false, gm: null, refuse: '',
		bots: [{ name: 'Dl1Bishop', class: 'BISHOP', level: 40, enchant: 0, group: 1, online: true, dead: false, hp: 50, mp: 0, target: 'Boss', onIt: '0', party: 2, leader: true, doing: '', note: '' }, { name: 'Dl9Elder', class: 'SHILLIEN_ELDER', level: 40, enchant: 3, group: 9, online: false }, { name: 'Dl4Other', class: 'BISHOP', level: 40, enchant: 0, group: 4, online: false }],
		tests: [{ key: 5, id: 1, name: BAD, level: 60, alive: true, hp: 87, mp: 100, target: 'Dl1Bishop', minions: 3 }],
		near: [{ objectId: 11, id: 3, name: 'Zed', level: 40, alive: false, hp: 0, mp: 0, target: '', minions: 0, test: false }, { objectId: 12, id: 1, name: BAD, level: 60, alive: true, hp: 87, mp: 100, target: '', minions: 3, test: true }],
		plans: [{ id: 7, bossId: 1, boss: 'Queen', title: 'План', status: 'DRAFT', note: 'n', steps: [step] }],
		rules: [{ id: 8, scope: 'boss:3', text: BAD, status: 'DRAFT' }],
		log: [{ seq: 1, at, kind: 'RAID', who: 'Boss', text: BAD, x: 0, y: 0, z: 0 }, { seq: 2, at, kind: 'FACT', who: 'Dl9Elder', text: 't', x: 0, y: 0, z: 0 }]
	};
	const w = browser((c) => {
		if (c.method === 'POST') return server.refuse ? [200, { ok: false, error: server.refuse }] : [200, { ok: true, id: 1, names: ['Dl1New'] }];
		if (c.path.startsWith('/api/rlab/') && server.raidDown) return [500, 'oops'];
		switch (c.path) {
			case '/api/rlab/state': return [200, { ok: true, gm: server.gm, tests: server.tests, near: server.near, plans: server.plans, rules: server.rules, writeError: server.disk || '' }];
			case '/api/rlab/meta': return [200, { ok: true, bosses }];
			case '/api/dlab/state': return [200, { gm: server.gm, bots: server.bots, groups: [] }];
			case '/api/dlab/meta': return [200, { classes }];
			default: {
				const since = Number((/since=(\d+)/.exec(c.url) || [0, 0])[1]);
				return [200, { last: 2, entries: server.log.filter((e) => e.seq > since) }];
			}
		}
	});
	const last = () => w.posts()[w.posts().length - 1];
	await w.settle();
	check(!w.$('gmBanner').hidden && w.$('packHere').disabled && w.$('tSpawn').disabled, 'no GM: the banner, his buttons are off');
	server.gm = { name: 'Admin', x: 1, y: 2, z: 3, target: 'Queen' };
	await w.tick();
	check(w.$('gmBanner').hidden && !w.$('packHere').disabled && w.$('stateErr').textContent === '', 'the GM is in: no banner, no errors');
	check(w.$('status').textContent.includes('Admin') && w.$('status').textContent.includes('ботов: 3') && w.$('status').textContent.includes('боссов рядом: 2'), 'the state line: ' + w.$('status').textContent);
	check(w.$('packRows').children.length === 1 && w.$('reserveRows').children.length === 1 && w.$('others').textContent.includes('1'), 'the squad, the reserve and the others');
	check(w.$('packRows').textContent.includes('50%') && w.$('packRows').textContent.includes('0%') && w.$('packRows').textContent.includes('цель: Boss'), 'a bot of the squad');
	check(w.$('tests').textContent.includes(BAD) && w.$('tests').inside().every((n) => n.tag !== 'img'), 'a hostile name stays a text');
	check(w.$('near').children.length === 1 && w.$('near').textContent.includes('УБИТ'), 'the real bosses only');
	check(w.$('plans').textContent.includes('ЧЕРНОВИК') && w.$('plans').textContent.includes(step.act) && w.$('planWait').textContent.includes('1'), 'the draft of the plan');
	check(w.$('ruleList').textContent.includes('личное для босса Zed'), 'the rule of one boss');
	eq(w.$('log').children.map((n) => n.className), ['RAID', 'FACT'], 'the timeline once, by kinds');
	check(w.calls.some((c) => c.url.includes('since=2')), 'the timeline is asked from its last number');
	w.$('logWho').value = 'Dl1Bishop';
	w.$('logWho').fire('change');
	eq(w.$('log').children.map((n) => n.style.display), ['', 'none'], 'the filter by a bot leaves the raid events');

	const cmd = w.$('packRows').inside().find((n) => n.tag === 'input');
	cmd.value = 'attack Queen; look';
	server.bots[0].hp = 40;
	server.bots.unshift(server.bots.pop());
	await w.tick();
	check(w.$('packRows').inside().includes(cmd) && cmd.value === 'attack Queen; look' && w.$('packRows').textContent.includes('40%'), 'a poll does not eat the command being typed');
	cmd.fire('keydown', { key: 'Enter' });
	await w.settle();
	eq([last().path, last().body, last().headers['X-AiMap']], ['/api/dlab/command', { to: 'Dl1Bishop', cmds: ['attack Queen', 'look'], by: 'Admin' }, '1'], 'the quick command');
	eq(cmd.value, '', 'a sent command leaves the field');
	const acts = [
		[() => w.$('packRows').button('стоп'), '/api/dlab/command', { to: 'Dl1Bishop', cmds: [], by: 'Admin' }],
		[() => w.$('packRows').button('в резерв'), '/api/dlab/regroup', { name: 'Dl1Bishop', group: 9 }],
		[() => w.$('reserveRows').button('в пачку'), '/api/dlab/regroup', { name: 'Dl9Elder', group: 1 }],
		[() => w.$('packRows').button('удалить'), '/api/dlab/remove', { name: 'Dl1Bishop' }],
		[() => w.$('packHere'), '/api/rlab/squad/here', { group: 1, gm: 'Admin' }],
		[() => w.$('reserveHere'), '/api/rlab/squad/here', { group: 9, gm: 'Admin' }],
		[() => w.$('packFight'), '/api/rlab/squad/fight', { group: 1, gm: 'Admin' }],
		[() => w.$('packStop'), '/api/rlab/squad/stop', { group: 1 }],
		[() => w.$('packManaOff'), '/api/rlab/squad/mana', { group: 1, allowed: false }],
		[() => w.$('packManaOn'), '/api/rlab/squad/mana', { group: 1, allowed: true }],
		[() => w.$('tests').button('Убрать'), '/api/rlab/boss/remove', { key: 5 }],
		[() => w.$('tRemoveAll'), '/api/rlab/boss/remove', { all: true }],
		[() => w.$('near').button('Поднять сразу'), '/api/rlab/boss/revive', { id: 3 }],
		[() => w.$('plans').button('Подтвердить'), '/api/rlab/plan/settle', { id: 7, confirm: true, at: 0 }], // "at" - the version of the plan the owner saw (0 - the server told none).
		[() => w.$('plans').button('Удалить'), '/api/rlab/plan/delete', { id: 7 }],
		[() => w.$('ruleList').button('Подтвердить'), '/api/rlab/rule/settle', { id: 8, confirm: true }],
		[() => w.$('ruleList').button('Удалить'), '/api/rlab/rule/delete', { id: 8 }]
	];
	for (const [find, where, body] of acts) {
		await w.press(find());
		eq([last().path, last().body], [where, body], 'a button sends');
	}
	w.confirm = false;
	const before = w.posts().length;
	await w.press(w.$('packRows').button('удалить'));
	await w.press(w.$('plans').button('Удалить'));
	eq(w.posts().length, before, 'a deletion not confirmed sends nothing');
	w.confirm = true;
	await w.press(w.$('allStop'));
	eq(w.posts().slice(before).map((c) => c.body.to), ['group:1', 'group:9'], 'stop: the squad and the reserve');

	w.$('tFind').value = 'queen';
	w.$('tFind').fire('input');
	await w.press(w.$('tSpawn'));
	eq([last().path, last().body], ['/api/rlab/boss/spawn', { id: 1, gm: 'Admin' }], 'a test boss found by name');
	w.$('nBoss').value = '3';
	await w.press(w.$('nGoto'));
	eq([last().path, last().body], ['/api/rlab/boss/goto', { id: 3, gm: 'Admin' }], 'to the real boss');
	await w.press(w.$('nRevive'));
	eq([last().path, last().body], ['/api/rlab/boss/revive', { id: 3 }], 'the real boss is raised');
	w.$('nFind').value = 'nobody';
	w.$('nFind').fire('input');
	const quiet = w.posts().length;
	await w.press(w.$('nGoto'));
	check(w.posts().length === quiet && w.$('bErr').textContent.includes('выберите'), 'no boss chosen: nothing is sent');

	w.$('cClass').value = '43';
	w.$('cToReserve').checked = true;
	w.$('cCount').value = '2';
	await w.press(w.$('cCreate'));
	eq([last().path, last().body], ['/api/dlab/create', { classId: 43, level: 40, grade: -1, enchant: 0, group: 9, count: 2, supplies: {} }], 'bots for the reserve');
	check(w.$('cOk').textContent.includes('Dl1New'), 'the names of the new bots');

	await w.press(w.$('plans').button('Править'));
	check(!w.$('planForm').hidden && w.$('pTitle').value === 'План' && w.$('pBoss').value === '1' && w.$('pSteps').children.length === 1, 'the form of the plan');
	await w.press(w.$('pAdd'));
	const second = w.$('pSteps').children[1];
	second.inside().filter((n) => n.tag === 'textarea').forEach((n, i) => { n.value = ['маг', 'бьёт', '', ''][i]; });
	await w.press(second.button('↑'));
	await w.press(w.$('pSave'));
	eq([last().path, last().body], ['/api/rlab/plan', { id: 7, bossId: 1, boss: 'Queen', title: 'План', note: 'n', steps: [{ who: 'маг', act: 'бьёт', check: '', fail: '' }, step] }], 'the plan with a step put first');
	check(w.$('planForm').hidden, 'a saved plan closes its form');
	await w.press(w.$('planNew'));
	check(w.$('pBoss').value === '0' && w.$('pTitle').value === '', 'a new plan is for any boss');
	const drafts = w.posts().length;
	await w.press(w.$('pSave'));
	check(w.posts().length === drafts && w.$('pfErr').textContent.length > 0, 'a plan without a title is not sent');

	w.$('rScope').value = 'boss';
	w.$('rScope').fire('change');
	check(!w.$('rBossRow').hidden, 'the boss of a rule is asked');
	w.$('rBoss').value = '1';
	w.$('rText').value = ' лекарей первыми ';
	await w.press(w.$('rAdd'));
	eq([last().path, last().body], ['/api/rlab/rule', { id: 0, scope: 'boss:1', text: 'лекарей первыми' }], 'a rule of one boss');
	w.$('markText').value = 'тут';
	w.$('markText').fire('keydown', { key: 'Enter' });
	await w.settle();
	eq([last().path, last().body], ['/api/dlab/mark', { text: 'тут', gm: 'Admin' }], 'a note of the timeline');

	server.disk = 'cannot write';
	await w.tick();
	check(w.$('stateErr').textContent.includes('cannot write'), 'the plans are not written to the disk: it is said');
	server.disk = '';
	server.refuse = 'the group is empty';
	await w.press(w.$('packHere'));
	check(w.$('sErr').textContent.includes('the group is empty'), 'the refusal of the server is shown');
	server.refuse = '';
	server.raidDown = true;
	server.bots.find((b) => b.name === 'Dl1Bishop').hp = 33;
	await w.tick();
	check(w.$('stateErr').textContent.includes('500') && w.$('packRows').textContent.includes('33%') && w.$('plans').children.length === 1, 'the raid paths are down: an error line, the squad goes on');
	check(w.$('gmBanner').hidden && w.$('conn').textContent === 'на связи', 'the raid paths are down: the GM is known from the other lab');
	server.raidDown = false;
	server.plans[0].status = 'CONFIRMED';
	server.tests = [];
	await w.tick();
	check(w.$('stateErr').textContent === '' && w.$('plans').textContent.includes('ПОДТВЕРЖДЁН') && !!w.$('plans').button('Вернуть в черновик') && !w.$('testsEmpty').hidden, 'the raid paths are back');
	await w.press(w.$('plans').button('Вернуть в черновик'));
	eq([last().path, last().body], ['/api/rlab/plan/settle', { id: 7, confirm: false }], 'back to a draft');

	w.$('reserveGroup').value = '1';
	w.$('reserveGroup').fire('change');
	check(w.$('packGroup').value === '9' && w.$('packRows').textContent.includes('Dl9Elder') && w.store['rlab.groups'] === '{"pack":9,"reserve":1}', 'the groups swap and are remembered');
	w.$('help').open = false;
	w.$('help').fire('toggle');
	eq(w.store['rlab.help'], '0', 'the closed help is remembered');
	check(w.posts().every((c) => c.headers['X-AiMap'] === '1' && WRITES.includes(c.path)) && w.calls.filter((c) => c.method === 'GET').every((c) => READS.includes(c.path)), 'every request goes where it must');
}

scenes().catch((e) => check(false, 'the page fell: ' + (e.stack || e))).then(() => {
	console.log(failed === 0 ? 'RLAB CHECK ALL OK (' + total + ')' : 'RLAB CHECK FAILED (' + failed + ' of ' + total + ')');
	process.exit(failed === 0 ? 0 : 1);
});
