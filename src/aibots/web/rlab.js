// The page of the raid lab: the squad and the reserve (bots of the dungeon lab), the test boss and the real one, the plan of the fight,
// the rules, the timeline. Nothing starts by itself: a plan or a rule waits for the owner's "confirm".
// get() only shows (the state and the meta of both labs, the timeline); everything else is post() with the header X-AiMap.
// Server values go into the page as text only (textContent), never as markup. A path that fails or is not on the server yet gives an
// error line, the polling goes on. The pure part runs under Node (tools\map_page_test\rlab_check.js); the page part - in a browser.
'use strict';

const RlabPage = (function () {
	const KINDS = ['RAID', 'INTENT', 'FACT', 'MARK', 'OWNER', 'CLAUDE', 'CMD', 'SYS'];
	const KIND_TITLES = { RAID: 'рейд', INTENT: 'решил бот', FACT: 'факт', MARK: 'заметка', OWNER: 'вы', CLAUDE: 'Claude', CMD: 'команды', SYS: 'лаборатория' };
	/** The kinds a filter by one bot does not hide: they are about the whole fight. */
	const COMMON_KINDS = ['RAID', 'MARK', 'OWNER', 'CLAUDE'];
	const TIER_TITLES = { 1: '1-я профессия', 2: '2-я профессия', 3: '3-я профессия' };
	const SCOPES = { all: 'все боссы', fighters: 'босс со свитой бойцов', mages: 'босс со свитой магов', healers: 'босс со свитой лекарей', mana: 'босс с маной / отменой бафов' };
	const STATUS_TITLES = { ALIVE: 'жив', DEAD: 'убит', UNKNOWN: 'неизвестно' };
	const GROUPS = 9;
	const LOG_KEEP = 4000;

	/** "go 1,2,3; attack Lith" -> ["go 1,2,3", "attack Lith"]. */
	function parseCommands(text) {
		return String(text || '').split(';').map((s) => s.trim()).filter((s) => s);
	}

	function timeOf(ms) {
		const d = new Date(ms);
		const p = (n, w) => String(n).padStart(w, '0');
		return p(d.getHours(), 2) + ':' + p(d.getMinutes(), 2) + ':' + p(d.getSeconds(), 2) + '.' + p(d.getMilliseconds(), 3);
	}

	/** One line of the timeline as text. */
	function lineOf(e) {
		const place = e.x || e.y ? '  @' + e.x + ',' + e.y + ',' + e.z : '';
		return timeOf(e.at) + ' ' + String(e.kind).padEnd(6) + ' ' + String(e.who || '').padEnd(14) + ' | ' + e.text + place;
	}

	function shown(kind, who, kinds, onlyWho) {
		return kinds.has(kind) && (!onlyWho || who === onlyWho || COMMON_KINDS.includes(kind));
	}

	/** The number to ask the timeline from; -1 - its tail anew (the server was restarted: its numbers begin again). */
	function nextSeq(lastSeq, answer) {
		const entries = answer.entries || [];
		if (entries.length) return entries[entries.length - 1].seq;
		return lastSeq < 0 ? answer.last || 0 : answer.last < lastSeq ? -1 : lastSeq;
	}

	function percent(v) {
		const n = Number(v);
		return Number.isFinite(n) ? Math.max(0, Math.min(100, Math.round(n))) : 0;
	}

	function className(name) {
		return String(name || '').toLowerCase().split('_').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
	}

	/** Every word of the query is in the text. */
	function matches(query, text) {
		const t = String(text).toLowerCase();
		return String(query || '').toLowerCase().split(/\s+/).every((w) => t.includes(w));
	}

	function classesByTier(classes, query) {
		const out = { 1: [], 2: [], 3: [] };
		for (const c of classes || []) {
			if (out[c.tier] && matches(query, className(c.name) + ' ' + className(c.race))) out[c.tier].push(c);
		}
		for (const t of Object.keys(out)) out[t].sort((a, b) => a.name.localeCompare(b.name));
		return out;
	}

	/** The bosses of a query ("ant", "40") by level, then by name. */
	function bossList(bosses, query) {
		return (bosses || []).filter((b) => matches(query, b.name + ' ' + b.level)).sort((a, b) => a.level - b.level || String(a.name).localeCompare(String(b.name)));
	}

	function bossLabel(boss, withStatus) {
		return boss.level + ' ур. — ' + boss.name + (withStatus ? ' (' + (STATUS_TITLES[boss.status] || STATUS_TITLES.UNKNOWN) + ')' : '');
	}

	function bossName(bosses, id) {
		const b = (bosses || []).find((x) => x.id === Number(id));
		return b ? b.name : '№ ' + id;
	}

	function scopeLabel(scope, bosses) {
		const s = String(scope || '');
		return s.startsWith('boss:') ? 'личное для босса ' + bossName(bosses, s.slice(5)) : SCOPES[s] || s;
	}

	/** The squad and the reserve are never one group: the one changed takes the group, the other gets the group it left. */
	function pickGroups(now, which, group) {
		const other = which === 'pack' ? 'reserve' : 'pack';
		const out = { pack: now.pack, reserve: now.reserve };
		if (!(group >= 1 && group <= GROUPS)) return out;
		if (out[other] === group) out[other] = out[which];
		out[which] = group;
		return out;
	}

	/** The groups remembered by the browser; anything broken - the squad 1, the reserve 9. */
	function readGroups(raw) {
		const def = { pack: 1, reserve: 9 };
		try {
			const g = JSON.parse(raw);
			const good = (n) => Number.isInteger(n) && n >= 1 && n <= GROUPS;
			return g && good(g.pack) && good(g.reserve) && g.pack !== g.reserve ? { pack: g.pack, reserve: g.reserve } : def;
		} catch (e) {
			return def;
		}
	}

	/** What a bot does, for the eyes. */
	function botDoing(b) {
		if (!b.online) return 'нет в мире';
		if (b.dead) return 'МЁРТВ';
		const parts = [];
		if (b.doing) parts.push('по команде: ' + b.doing);
		if (b.target) parts.push('цель: ' + b.target);
		if (b.onIt && b.onIt !== '0') parts.push('его бьют: ' + b.onIt);
		if (!b.doing && b.note) parts.push(b.note);
		return parts.join(' · ') || 'стоит';
	}

	/** The steps of the form: trimmed, the empty ones dropped. */
	function cleanSteps(steps) {
		const cut = (v) => String(v || '').trim();
		return (steps || []).map((s) => ({ who: cut(s.who), act: cut(s.act), check: cut(s.check), fail: cut(s.fail) })).filter((s) => s.who || s.act || s.check || s.fail);
	}

	/** Why the plan cannot be saved; '' - it can. */
	function planError(plan) {
		if (!plan.title) return 'Напишите название плана.';
		if (!Number.isInteger(plan.bossId)) return 'Выберите босса или «любой босс».';
		if (!plan.steps.length) return 'Добавьте хотя бы один шаг.';
		const at = plan.steps.findIndex((s) => !s.act);
		return at < 0 ? '' : 'Шаг ' + (at + 1) + ': напишите, что делать.';
	}

	/** The error of an answer; '' - it is good. */
	function answerError(status, body) {
		if (status === 404) return 'на сервере этого ещё нет (404) — нужна новая сборка сервера';
		if (body && typeof body === 'object') {
			if (body.error) return String(body.error);
			if (body.ok === false) return 'сервер отказал без объяснения';
			if (status >= 200 && status < 300) return '';
		}
		return 'сервер ответил непонятно (код ' + status + ')';
	}

	const pure = { KINDS, SCOPES, parseCommands, timeOf, lineOf, shown, nextSeq, percent, className, matches, classesByTier, bossList, bossLabel, bossName, scopeLabel, pickGroups, readGroups, botDoing, cleanSteps, planError, answerError };
	if (typeof document === 'undefined') return pure;

	// ---------------------------------------------------------------- the page

	const $ = (id) => document.getElementById(id);
	let classes = [];
	let bosses = [];
	let bots = null;
	let raid = null;
	let raidLive = false;
	let lastSeq = -1;
	let groups = readGroups(recall('groups'));
	const shownKinds = new Set(KINDS);
	const problems = {};
	const busy = new WeakSet();
	const switchedOff = new WeakMap();
	const pickers = [];

	function recall(key) {
		try {
			return localStorage.getItem('rlab.' + key);
		} catch (e) {
			return null;
		}
	}

	function remember(key, value) {
		try {
			localStorage.setItem('rlab.' + key, value);
		} catch (e) {
			// The browser keeps nothing: the page works with the defaults.
		}
	}

	function el(tag, props, kids) {
		const n = document.createElement(tag);
		for (const [k, v] of Object.entries(props || {})) {
			if (k === 'text') n.textContent = v;
			else if (k === 'class') n.className = v;
			else if (k === 'on') for (const [ev, fn] of Object.entries(v)) n.addEventListener(ev, fn);
			else n[k] = v;
		}
		for (const kid of kids || []) if (kid) n.appendChild(kid);
		return n;
	}

	function option(value, text) {
		return el('option', { value: String(value), text });
	}

	/** Writes only what changed: a poll does not break a selection of the text. */
	function setText(node, text) {
		if (node.textContent !== text) node.textContent = text;
	}

	/** A button that works once at a time: a second press waits for the answer of the first. */
	function guard(button, fn) {
		button.addEventListener('click', async () => {
			if (busy.has(button)) return;
			busy.add(button);
			button.disabled = true;
			try {
				await fn();
			} finally {
				busy.delete(button);
				button.disabled = !!switchedOff.get(button);
			}
		});
		return button;
	}

	function button(text, cls, fn, title) {
		return guard(el('button', { type: 'button', class: cls, text, title: title || '' }), fn);
	}

	function setOff(node, off, why) {
		switchedOff.set(node, !!off);
		node.disabled = !!off || busy.has(node);
		if (why !== undefined) node.title = off ? why : '';
	}

	async function answer(response) {
		const raw = await response.text();
		let body = null;
		try {
			body = JSON.parse(raw);
		} catch (e) {
			// Not JSON: answerError says it.
		}
		return { body, error: answerError(response.status, body) };
	}

	async function get(path) {
		const init = { cache: 'no-store' };
		if (typeof AbortSignal !== 'undefined' && AbortSignal.timeout) init.signal = AbortSignal.timeout(8000);
		const a = await answer(await fetch(path, init));
		if (a.error) throw new Error(a.error);
		return a.body;
	}

	/** @param add the error is added to the line instead of replacing it (one press - several requests) */
	async function post(path, body, errId, add) {
		const box = $(errId);
		if (!add) box.textContent = '';
		let a;
		try {
			a = await answer(await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-AiMap': '1' }, body: JSON.stringify(body) }));
		} catch (e) {
			a = { body: null, error: 'нет связи с сервером: ' + e.message };
		}
		if (a.error) box.textContent = (add && box.textContent ? box.textContent + '\n' : '') + 'Не вышло: ' + a.error;
		refreshBots();
		refreshRaid();
		return a.error && !(a.body && a.body.ok === true) ? null : a.body;
	}

	function gm() {
		return raidLive ? raid.gm : bots ? bots.gm : null;
	}

	function gmName() {
		const g = gm();
		return g ? g.name : '';
	}

	/** Draws a list without making its rows anew: what the owner types or presses in a row survives the poll. */
	function keyed(box, cache, items, keyOf, make) {
		const keys = new Set(items.map((item) => String(keyOf(item))));
		for (const [key, row] of [...cache]) {
			if (!keys.has(key)) {
				row.node.remove();
				cache.delete(key);
			}
		}
		items.forEach((item, i) => {
			const key = String(keyOf(item));
			let row = cache.get(key);
			if (!row) {
				row = make(item);
				cache.set(key, row);
			}
			row.update(item);
			if (box.children[i] !== row.node) box.insertBefore(row.node, box.children[i] || null);
		});
	}

	function bar(kind) {
		const fill = el('i');
		const text = el('span');
		const node = el('div', { class: 'pbar ' + kind, title: kind.toUpperCase() }, [fill, text]);
		return {
			node,
			set(value, known) {
				const v = known ? percent(value) : 0;
				fill.style.width = v + '%';
				setText(text, known ? v + '%' : '—');
			}
		};
	}

	/** A search field and a list of bosses. first - the text of the option "0" (no boss), it is there while nothing is searched. */
	function bossPicker(findId, selectId, first, withStatus) {
		const find = $(findId);
		const select = $(selectId);
		let sig = '';
		let extra = null;
		const draw = () => {
			const list = bossList(bosses, find.value).map((b) => [b.id, bossLabel(b, withStatus)]);
			if (extra && !find.value.trim() && !bosses.some((b) => b.id === extra.id)) list.unshift([extra.id, extra.name]);
			if (first && !find.value.trim()) list.unshift([0, first]);
			const next = JSON.stringify(list);
			if (next === sig) return;
			sig = next;
			const keep = select.value;
			select.replaceChildren(...(list.length ? list.map(([id, text]) => option(id, text)) : [option('', bosses.length ? 'никого не найдено' : 'список ещё не загружен')]));
			const at = list.findIndex(([id]) => String(id) === keep);
			select.selectedIndex = at < 0 ? 0 : at;
		};
		find.addEventListener('input', draw);
		const picker = {
			draw() {
				if (document.activeElement !== select) draw();
			},
			/** The boss chosen; null - none. */
			value() {
				return select.value === '' ? null : Number(select.value);
			},
			set(id, name) {
				extra = id ? { id, name } : null;
				find.value = '';
				draw();
				select.value = String(id);
			}
		};
		draw();
		pickers.push(picker);
		return picker;
	}

	// ---------------------------------------------------------------- the squad

	async function sendCommand(to, input, errId) {
		const cmds = parseCommands(input.value);
		if (cmds.length && await post('/api/dlab/command', { to, cmds, by: gmName() || 'page' }, errId)) input.value = '';
	}

	function botRow(first) {
		let bot = first;
		const name = el('b');
		const kind = el('td');
		const hp = bar('hp');
		const mp = bar('mp');
		const doing = el('td');
		const cmd = el('input', { type: 'text', maxLength: 2000, size: 22, placeholder: 'attack Имя', ariaLabel: 'Команда боту ' + first.name });
		cmd.addEventListener('keydown', (e) => { if (e.key === 'Enter') sendCommand(bot.name, cmd, 'sErr'); });
		const stop = button('стоп', 'small stop', () => post('/api/dlab/command', { to: bot.name, cmds: [], by: gmName() || 'page' }, 'sErr'), 'Бросить все команды');
		const move = button('', 'small', () => post('/api/dlab/regroup', { name: bot.name, group: bot.group === groups.pack ? groups.reserve : groups.pack }, 'sErr'));
		const drop = button('удалить', 'small', () => confirm('Удалить бота ' + bot.name + ' навсегда?') ? post('/api/dlab/remove', { name: bot.name }, 'sErr') : null);
		const party = el('div', { class: 'hint' });
		const node = el('tr', {}, [el('td', {}, [name, party]), kind, el('td', {}, [hp.node]), el('td', {}, [mp.node]), doing, el('td', {}, [cmd]), el('td', { class: 'acts' }, [stop, move, drop])]);
		return {
			node,
			update(b) {
				bot = b;
				setText(name, b.name + (b.leader ? ' ★' : ''));
				setText(party, !b.online ? '' : b.party ? 'в пати: ' + b.party : 'не в пати');
				setText(kind, className(b.class) + ', ' + b.level + (b.enchant ? ', +' + b.enchant : ''));
				hp.set(b.hp, b.online);
				mp.set(b.mp, b.online);
				setText(doing, botDoing(b));
				doing.className = !b.online ? 'off' : b.dead ? 'dead' : '';
				setText(move, b.group === groups.pack ? 'в резерв' : 'в пачку');
				setOff(stop, !b.online);
			}
		};
	}

	const packCache = new Map();
	const reserveCache = new Map();
	let whoSig = '';

	function membersOf(group) {
		return bots ? bots.bots.filter((b) => b.group === group) : [];
	}

	function drawSquad() {
		$('packGroup').value = String(groups.pack);
		$('reserveGroup').value = String(groups.reserve);
		if (!bots) return;
		const pack = membersOf(groups.pack);
		const reserve = membersOf(groups.reserve);
		keyed($('packRows'), packCache, pack, (b) => b.name, botRow);
		keyed($('reserveRows'), reserveCache, reserve, (b) => b.name, botRow);
		$('packEmpty').hidden = pack.length > 0;
		$('reserveEmpty').hidden = reserve.length > 0;
		setText($('packTitle'), 'Пачка: ' + pack.length + ' из ' + GROUPS);
		setText($('reserveTitle'), 'Резерв (вне пати): ' + reserve.length);
		const rest = bots.bots.length - pack.length - reserve.length;
		setText($('others'), rest ? 'Ещё ботов в других группах: ' + rest + ' (видны на странице «Лаборатория подземелий»).' : '');
		const sig = JSON.stringify(bots.bots.map((b) => b.name));
		if (sig !== whoSig) {
			whoSig = sig;
			const who = $('logWho');
			const keep = who.value;
			who.replaceChildren(option('', 'все'), ...bots.bots.map((b) => option(b.name, b.name)));
			who.value = bots.bots.some((b) => b.name === keep) ? keep : '';
			applyKinds();
		}
	}

	function drawClasses() {
		const select = $('cClass');
		const keep = select.value;
		const byTier = classesByTier(classes, $('cFind').value);
		const kids = [];
		let found = false;
		for (const t of [2, 3, 1]) {
			if (!byTier[t].length) continue;
			kids.push(el('optgroup', { label: TIER_TITLES[t] }, byTier[t].map((c) => option(c.id, className(c.name) + ' (' + className(c.race) + ')'))));
			found = found || byTier[t].some((c) => String(c.id) === keep);
		}
		select.replaceChildren(...(kids.length ? kids : [option('', classes.length ? 'не найдено' : 'загрузка…')]));
		if (found) select.value = keep;
		else select.selectedIndex = 0;
	}

	async function createBots() {
		$('cOk').textContent = '';
		if (!$('cClass').value) {
			$('sErr').textContent = 'Выберите класс.';
			return;
		}
		const done = await post('/api/dlab/create', {
			classId: Number($('cClass').value), level: Number($('cLevel').value), grade: Number($('cGrade').value), enchant: Number($('cEnchant').value),
			group: $('cToReserve').checked ? groups.reserve : groups.pack, count: Number($('cCount').value), supplies: {}
		}, 'sErr');
		if (done) $('cOk').textContent = 'Создаются: ' + (done.names || []).join(', ') + '. Появятся через несколько секунд.';
	}

	async function stopAll() {
		$('sErr').textContent = '';
		for (const group of [groups.pack, groups.reserve]) {
			if (membersOf(group).length) await post('/api/dlab/command', { to: 'group:' + group, cmds: [], by: gmName() || 'page' }, 'sErr', true);
		}
	}

	function setGroup(which, value) {
		groups = pickGroups(groups, which, Number(value));
		remember('groups', JSON.stringify(groups));
		draw();
	}

	// ---------------------------------------------------------------- the boss

	/** @param act makes the button of the row: {node, update(boss)} */
	function bossRow(act) {
		const name = el('b');
		const about = el('div', { class: 'hint' });
		const hp = bar('hp');
		const mp = bar('mp');
		const node = el('tr', {}, [el('td', {}, [name, about]), el('td', {}, [hp.node]), el('td', {}, [mp.node]), el('td', { class: 'acts' }, [act.node])]);
		return {
			node,
			update(b) {
				setText(name, b.name + ', ' + b.level + ' ур.');
				name.className = b.alive ? '' : 'dead';
				setText(about, (b.alive ? 'цель: ' + (b.target || 'нет') : 'УБИТ') + ' · свита: ' + (b.minions || 0));
				hp.set(b.hp, true);
				mp.set(b.mp, true);
				act.update(b);
			}
		};
	}

	function testRow(first) {
		return bossRow({ node: button('Убрать', 'small stop', () => post('/api/rlab/boss/remove', { key: first.key }, 'bErr')), update() {} });
	}

	function nearRow(first) {
		const revive = button('Поднять сразу', 'small go', () => post('/api/rlab/boss/revive', { id: first.id }, 'bErr'));
		return bossRow({ node: revive, update(b) { revive.hidden = !!b.alive; } });
	}

	const testCache = new Map();
	const nearCache = new Map();

	function drawBosses() {
		const tests = raid.tests || [];
		const near = (raid.near || []).filter((b) => !b.test);
		keyed($('tests'), testCache, tests, (b) => b.key, testRow);
		keyed($('near'), nearCache, near, (b) => b.objectId, nearRow);
		$('testsEmpty').hidden = tests.length > 0;
		$('nearEmpty').hidden = near.length > 0;
		$('tRemoveAll').hidden = tests.length < 2;
	}

	function withBoss(picker, fn) {
		return () => {
			const id = picker.value();
			if (id === null) {
				$('bErr').textContent = 'Сначала выберите босса в списке.';
				return null;
			}
			return fn(id);
		};
	}

	// ---------------------------------------------------------------- the plan and the rules

	/** A card that is built again only when its record changed. */
	function card(build) {
		const node = el('div');
		let sig = '';
		return {
			node,
			update(item) {
				const next = JSON.stringify(item) + '|' + bosses.length;
				if (next === sig) return;
				sig = next;
				node.className = 'card2' + (item.status === 'CONFIRMED' ? ' ok' : '');
				node.replaceChildren(...build(item));
			}
		};
	}

	function tag(item, confirmed) {
		const ok = item.status === 'CONFIRMED';
		return el('span', { class: 'tag' + (ok ? ' ok' : ''), text: ok ? confirmed : 'ЧЕРНОВИК' });
	}

	function planCard() {
		return card((p) => {
			const ok = p.status === 'CONFIRMED';
			const steps = p.steps || [];
			return [
				el('div', { class: 'head' }, [el('b', { text: p.title || 'План № ' + p.id }), el('span', { class: 'off', text: p.bossId ? 'босс: ' + (p.boss || bossName(bosses, p.bossId)) : 'для любого босса' }), tag(p, 'ПОДТВЕРЖДЁН')]),
				el('div', { class: 'scrollx' }, [el('table', { class: 't steps' }, [
					el('thead', {}, [el('tr', {}, ['№', 'Кто', 'Что делает', 'Что должно стать правдой', 'Если не вышло'].map((t) => el('th', { text: t })))]),
					el('tbody', {}, steps.map((s, i) => el('tr', {}, [String(i + 1), s.who, s.act, s.check, s.fail].map((t) => el('td', { text: t || '—' })))))
				])]),
				p.note ? el('div', { class: 'text', text: 'Заметка: ' + p.note }) : null,
				el('div', { class: 'row' }, [
					ok ? button('Вернуть в черновик', '', () => post('/api/rlab/plan/settle', { id: p.id, confirm: false }, 'pErr')) : button('Подтвердить', 'go', () => post('/api/rlab/plan/settle', { id: p.id, confirm: true, at: p.at || 0 }, 'pErr')),
					button('Править', '', () => openPlan(p)),
					button('Удалить', 'stop', () => confirm('Удалить план «' + (p.title || p.id) + '»?') ? post('/api/rlab/plan/delete', { id: p.id }, 'pErr') : null)
				])
			].filter((n) => n);
		});
	}

	function ruleCard() {
		return card((r) => [
			el('div', { class: 'head' }, [el('b', { text: scopeLabel(r.scope, bosses) }), tag(r, 'ПОДТВЕРЖДЕНО')]),
			el('div', { class: 'text', text: r.text }),
			el('div', { class: 'row' }, [
				r.status === 'CONFIRMED' ? null : button('Подтвердить', 'go small', () => post('/api/rlab/rule/settle', { id: r.id, confirm: true }, 'rErr')),
				button('Удалить', 'stop small', () => confirm('Удалить правило?') ? post('/api/rlab/rule/delete', { id: r.id }, 'rErr') : null)
			])
		]);
	}

	const planCache = new Map();
	const ruleCache = new Map();

	function drawRecords() {
		const plans = raid.plans || [];
		const rules = raid.rules || [];
		keyed($('plans'), planCache, plans, (p) => p.id, planCard);
		keyed($('ruleList'), ruleCache, rules, (r) => r.id, ruleCard);
		$('plansEmpty').hidden = plans.length > 0;
		$('rulesEmpty').hidden = rules.length > 0;
		const drafts = (list) => list.filter((x) => x.status !== 'CONFIRMED').length;
		setText($('planWait'), drafts(plans) ? 'Ждут вашего подтверждения: ' + drafts(plans) : '');
		setText($('ruleWait'), drafts(rules) ? 'Ждут вашего подтверждения: ' + drafts(rules) : '');
	}

	let planBoss = null;
	let ruleBoss = null;
	let editId = 0;
	let editSource = '';
	let editOpened = '';
	let stepRows = [];

	function numberSteps() {
		stepRows.forEach((row, i) => {
			setText(row.no, String(i + 1));
			setOff(row.up, i === 0);
		});
	}

	function addStep(step) {
		const field = (key, hint) => el('textarea', { value: step[key] || '', maxLength: 2000, placeholder: hint, ariaLabel: hint });
		const row = { fields: { who: field('who', 'Кто'), act: field('act', 'Что делает'), check: field('check', 'Что должно стать правдой'), fail: field('fail', 'Что делать при сбое') }, no: el('span', { class: 'no' }) };
		row.up = button('↑', 'small', () => {
			const i = stepRows.indexOf(row);
			stepRows.splice(i, 1);
			stepRows.splice(i - 1, 0, row);
			$('pSteps').insertBefore(row.node, stepRows[i].node);
			numberSteps();
		}, 'Выше');
		const drop = button('✕', 'small stop', () => {
			stepRows.splice(stepRows.indexOf(row), 1);
			row.node.remove();
			numberSteps();
		}, 'Убрать шаг');
		row.node = el('div', { class: 'step' }, [row.no, row.fields.who, row.fields.act, row.fields.check, row.fields.fail, el('div', {}, [row.up, drop])]);
		stepRows.push(row);
		$('pSteps').appendChild(row.node);
		numberSteps();
	}

	function formPlan() {
		const steps = stepRows.map((row) => ({ who: row.fields.who.value, act: row.fields.act.value, check: row.fields.check.value, fail: row.fields.fail.value }));
		const boss = bosses.find((b) => b.id === planBoss.value());
		return { id: editId, bossId: planBoss.value(), boss: boss ? boss.name : '', title: $('pTitle').value.trim(), note: $('pNote').value.trim(), steps: cleanSteps(steps) };
	}

	/** The plan as the server has it now; '' - a new one or a deleted one. */
	function planOnServer(id) {
		const p = raid && (raid.plans || []).find((x) => x.id === id);
		return p ? JSON.stringify([p.bossId, p.title, p.note, p.steps]) : '';
	}

	function openPlan(p) {
		if (!$('planForm').hidden && JSON.stringify(formPlan()) !== editOpened && !confirm('В форме есть несохранённые правки. Бросить их?')) return;
		editId = p ? p.id : 0;
		editSource = planOnServer(editId);
		$('planFormTitle').textContent = p ? 'Правка плана «' + (p.title || p.id) + '»' : 'Новый план';
		$('pTitle').value = p ? p.title || '' : '';
		$('pNote').value = p ? p.note || '' : '';
		planBoss.set(p ? p.bossId || 0 : 0, p ? p.boss || bossName(bosses, p.bossId) : '');
		stepRows = [];
		$('pSteps').replaceChildren();
		for (const s of p && p.steps && p.steps.length ? p.steps : [{}]) addStep(s);
		$('pfErr').textContent = '';
		$('planForm').hidden = false;
		editOpened = JSON.stringify(formPlan());
		$('planForm').scrollIntoView({ block: 'nearest' });
		$('pTitle').focus();
	}

	async function savePlan() {
		const plan = formPlan();
		const why = planError(plan);
		if (why) {
			$('pfErr').textContent = why;
			return;
		}
		if (editId && planOnServer(editId) !== editSource && !confirm('Пока вы правили, Claude изменил или удалил этот план. Записать вашу версию поверх?')) return;
		if (await post('/api/rlab/plan', plan, 'pfErr')) $('planForm').hidden = true;
	}

	async function addRule() {
		const text = $('rText').value.trim();
		const own = $('rScope').value === 'boss';
		const id = ruleBoss.value();
		if (!text || (own && id === null)) {
			$('rErr').textContent = text ? 'Выберите босса.' : 'Напишите текст правила.';
			return;
		}
		if (await post('/api/rlab/rule', { id: 0, scope: own ? 'boss:' + id : $('rScope').value, text }, 'rErr')) $('rText').value = '';
	}

	// ---------------------------------------------------------------- the timeline

	function applyKinds() {
		for (const line of $('log').children) line.style.display = shown(line.dataset.kind, line.dataset.who, shownKinds, $('logWho').value) ? '' : 'none';
	}

	function addLog(entries) {
		const log = $('log');
		for (const e of entries) {
			const line = el('div', { class: KINDS.includes(e.kind) ? e.kind : 'SYS', text: lineOf(e) });
			line.dataset.kind = KINDS.includes(e.kind) ? e.kind : 'SYS';
			line.dataset.who = e.who || '';
			line.style.display = shown(line.dataset.kind, line.dataset.who, shownKinds, $('logWho').value) ? '' : 'none';
			log.appendChild(line);
		}
		while (log.children.length > LOG_KEEP) log.removeChild(log.firstChild);
		if ($('logFollow').checked && entries.length) log.scrollTop = log.scrollHeight;
	}

	async function sendMark() {
		const text = $('markText').value.trim();
		if (text && await post('/api/dlab/mark', { text, gm: gmName() }, 'lErr')) $('markText').value = '';
	}

	// ---------------------------------------------------------------- the polling

	function draw() {
		const g = gm();
		const known = raidLive || !!bots;
		$('gmBanner').hidden = !known || !!g;
		const noGm = 'Зайдите в игру ГМом';
		setOff($('packHere'), !g || !membersOf(groups.pack).length, g ? 'В пачке никого' : noGm);
		setOff($('reserveHere'), !g || !membersOf(groups.reserve).length, g ? 'В резерве никого' : noGm);
		setOff($('tSpawn'), !g, noGm);
		setOff($('nGoto'), !g, noGm);
		setText($('status'), !known ? '' : (g ? 'ГМ ' + g.name + ' в игре' + (g.target ? ', цель: ' + g.target : '') : 'ГМа нет в игре') + ' · ботов: ' + (bots ? bots.bots.length : '?') + ' · боссов рядом: ' + (raidLive ? (raid.near || []).length : '?'));
		drawSquad();
		if (raid) {
			drawBosses();
			drawRecords();
		}
	}

	/** One line for everything the polling could not read; a part that answers again leaves it. */
	function problem(part, title, error) {
		if (error) problems[part] = title + ': ' + (error.message || error);
		else delete problems[part];
		setText($('stateErr'), Object.values(problems).join('\n'));
		const lost = !!(problems.bots && problems.raid);
		setText($('conn'), lost ? 'нет связи с сервером' : 'на связи');
		$('conn').className = lost ? 'err' : '';
	}

	/** One request of a kind at a time; a press during it asks once more after it. */
	function single(fn) {
		let running = false;
		let again = false;
		return async function run() {
			if (running) {
				again = true;
				return;
			}
			running = true;
			try {
				await fn();
			} finally {
				running = false;
				if (again) {
					again = false;
					run();
				}
			}
		};
	}

	const refreshBots = single(async () => {
		try {
			bots = await get('/api/dlab/state');
			problem('bots', '', null);
		} catch (e) {
			problem('bots', 'Пачка не обновляется', e);
		}
		draw();
	});

	const refreshRaid = single(async () => {
		try {
			raid = await get('/api/rlab/state');
			raidLive = true;
			problem('raid', '', null);
			problem('disk', 'Планы и правила не сохраняются на диск', raid.writeError || null);
		} catch (e) {
			raidLive = false;
			problem('raid', 'Боссы, планы и правила не обновляются', e);
		}
		draw();
	});

	const refreshBosses = single(async () => {
		try {
			bosses = (await get('/api/rlab/meta')).bosses || [];
			problem('meta', '', null);
			for (const picker of pickers) picker.draw();
		} catch (e) {
			problem('meta', 'Список боссов не загружен', e);
		}
	});

	const pollLog = single(async () => {
		try {
			const j = await get('/api/dlab/log' + (lastSeq < 0 ? '?tail=500' : '?since=' + lastSeq + '&max=1000'));
			addLog(j.entries || []);
			lastSeq = nextSeq(lastSeq, j);
			problem('log', '', null);
		} catch (e) {
			problem('log', 'Лента не обновляется', e);
		}
	});

	async function loadClasses() {
		try {
			classes = (await get('/api/dlab/meta')).classes || [];
			problem('classes', '', null);
			drawClasses();
		} catch (e) {
			problem('classes', 'Список классов не загружен', e);
			setTimeout(loadClasses, 3000);
		}
	}

	function onEnter(id, fn) {
		$(id).addEventListener('keydown', (e) => { if (e.key === 'Enter') fn(); });
	}

	function wire() {
		const help = $('help');
		if (recall('help') === '0') help.open = false;
		help.addEventListener('toggle', () => remember('help', help.open ? '1' : '0'));

		for (const id of ['packGroup', 'reserveGroup']) for (let g = 1; g <= GROUPS; g++) $(id).appendChild(option(g, String(g)));
		$('packGroup').addEventListener('change', () => setGroup('pack', $('packGroup').value));
		$('reserveGroup').addEventListener('change', () => setGroup('reserve', $('reserveGroup').value));
		$('cFind').addEventListener('input', drawClasses);
		guard($('cCreate'), createBots);
		guard($('packHere'), () => post('/api/rlab/squad/here', { group: groups.pack, gm: gmName() }, 'sErr'));
		guard($('reserveHere'), () => post('/api/rlab/squad/here', { group: groups.reserve, gm: gmName() }, 'sErr'));
		guard($('packFight'), () => post('/api/rlab/squad/fight', { group: groups.pack, gm: gmName() }, 'sErr'));
		guard($('packStop'), () => post('/api/rlab/squad/stop', { group: groups.pack }, 'sErr'));
		guard($('packManaOff'), () => post('/api/rlab/squad/mana', { group: groups.pack, allowed: false }, 'sErr'));
		guard($('packManaOn'), () => post('/api/rlab/squad/mana', { group: groups.pack, allowed: true }, 'sErr'));
		guard($('allStop'), stopAll);
		const sendPack = () => sendCommand('group:' + groups.pack, $('packCmd'), 'sErr');
		guard($('packSend'), sendPack);
		onEnter('packCmd', sendPack);

		const testBoss = bossPicker('tFind', 'tBoss', '', false);
		const realBoss = bossPicker('nFind', 'nBoss', '', true);
		planBoss = bossPicker('pFind', 'pBoss', 'любой босс', false);
		ruleBoss = bossPicker('rFind', 'rBoss', '', false);
		guard($('tSpawn'), withBoss(testBoss, (id) => post('/api/rlab/boss/spawn', { id, gm: gmName() }, 'bErr')));
		guard($('tRemoveAll'), () => post('/api/rlab/boss/remove', { all: true }, 'bErr'));
		guard($('nGoto'), withBoss(realBoss, (id) => post('/api/rlab/boss/goto', { id, gm: gmName() }, 'bErr')));
		guard($('nRevive'), withBoss(realBoss, async (id) => {
			await post('/api/rlab/boss/revive', { id }, 'bErr');
			refreshBosses();
		}));

		guard($('planNew'), () => openPlan(null));
		guard($('pAdd'), () => addStep({}));
		guard($('pSave'), savePlan);
		guard($('pCancel'), () => { $('planForm').hidden = true; });
		for (const [value, text] of Object.entries(SCOPES)) $('rScope').appendChild(option(value, text));
		$('rScope').appendChild(option('boss', 'личное для босса …'));
		$('rScope').addEventListener('change', () => { $('rBossRow').hidden = $('rScope').value !== 'boss'; });
		guard($('rAdd'), addRule);

		for (const k of KINDS) {
			const box = el('input', { type: 'checkbox', checked: true });
			box.addEventListener('change', () => {
				if (box.checked) shownKinds.add(k);
				else shownKinds.delete(k);
				applyKinds();
			});
			$('kinds').appendChild(el('label', {}, [box, el('span', { text: KIND_TITLES[k] })]));
		}
		$('logWho').addEventListener('change', applyKinds);
		guard($('logClear'), () => $('log').replaceChildren());
		guard($('markSend'), sendMark);
		onEnter('markText', sendMark);
	}

	function start() {
		wire();
		drawClasses();
		draw();
		loadClasses();
		refreshBosses();
		refreshBots();
		refreshRaid();
		pollLog();
		setInterval(refreshBots, 1500);
		setInterval(refreshRaid, 1500);
		setInterval(pollLog, 1000);
		setInterval(refreshBosses, 15000);
	}

	document.addEventListener('DOMContentLoaded', start);
	return pure;
})();

if (typeof module !== 'undefined') module.exports = RlabPage;
