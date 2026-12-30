// ADR-0143 (owner quiz 25.12): the page of the dungeon lab. Bots and groups are made and led only by its buttons; the timeline
// shows three sources on one clock: what a bot decided (INTENT), what the world showed (FACT), the owner's marks (MARK), plus the
// talk with Claude (OWNER / CLAUDE), the commands by hand (CMD) and the lab's own events (SYS).
// GET /api/dlab/state, /meta, /log - only show; everything else is a POST with the header X-AiMap.
// Server values go into the page as text only (textContent), never as markup. The pure part runs under Node
// (tools\map_page_test\dlab_check.js); the page part starts only in a browser.
'use strict';

const DlabPage = (function () {
	const KINDS = ['INTENT', 'FACT', 'MARK', 'OWNER', 'CLAUDE', 'CMD', 'SYS', 'RAID'];
	const KIND_TITLES = { INTENT: 'решил бот', FACT: 'факт', MARK: 'метка', OWNER: 'вы', CLAUDE: 'Claude', CMD: 'команды', SYS: 'лаборатория', RAID: 'рейд' };
	const MODE_TITLES = { HOLD: 'стоять', ROOM: 'фармить одну комнату', SWEEP: 'зачистил — в следующую', TRAIN: 'паровоз', MANUAL: 'только команды руками', AUTO: 'сама по составу и уровню' };
	const PARAM_TITLES = {
		radius: 'поводок комнаты (0 — её радиус)', emptySec: 'комната пуста, с', trainSize: 'паровоз: монстров', trainSec: 'паровоз: не дольше, с',
		pullerHp: 'паровоз: назад при HP <, %', waitHp: 'паровоз: ждать HP тягача, %', waitMp: 'ждать MP мага без замера, %', flee: 'убегать при смерти рядом (1 / 0)'
	};
	const TIER_TITLES = { 1: '1-я профессия', 2: '2-я профессия', 3: '3-я профессия' };
	const LOG_KEEP = 4000;

	/** "3031: 2000\n1061 100" -> {3031: 2000, 1061: 100}; a broken line - null. */
	function parseSupplies(text) {
		const out = {};
		for (const raw of String(text || '').split(/\r?\n|,/)) {
			const line = raw.trim();
			if (!line) continue;
			const m = /^(\d{1,6})\s*[:= x]\s*(\d{1,7})$/.exec(line);
			if (!m || Number(m[2]) <= 0) return null;
			out[m[1]] = (out[m[1]] || 0) + Number(m[2]);
		}
		return out;
	}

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

	/** What decides whether the group forms are drawn again: everything of the groups but the live numbers. */
	function formsSignature(state) {
		const groups = (state.groups || []).map((g) => [g.id, g.dungeon, g.start, g.mode, g.rooms, g.params, g.puller]);
		const bots = (state.bots || []).map((b) => [b.name, b.group]);
		const rooms = (state.rooms || []).map((r) => r.id);
		return JSON.stringify([groups, bots, rooms]);
	}

	function classesByTier(classes) {
		const out = { 1: [], 2: [], 3: [] };
		for (const c of classes || []) {
			if (out[c.tier]) out[c.tier].push(c);
		}
		for (const t of Object.keys(out)) out[t].sort((a, b) => a.name.localeCompare(b.name));
		return out;
	}

	function className(name) {
		return String(name || '').toLowerCase().split('_').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
	}

	const pure = { KINDS, parseSupplies, parseCommands, lineOf, formsSignature, classesByTier, className, timeOf };
	if (typeof document === 'undefined') return pure;

	// ---------------------------------------------------------------- the page

	const $ = (id) => document.getElementById(id);
	let meta = null;
	let state = null;
	let lastSeq = -1;
	let formsSig = '';
	const shownKinds = new Set(KINDS);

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

	async function get(path) {
		const r = await fetch(path, { cache: 'no-store' });
		if (!r.ok) throw new Error(path + ': ' + r.status);
		return r.json();
	}

	async function post(path, body, errId) {
		const box = errId ? $(errId) : null;
		if (box) box.textContent = '';
		try {
			const r = await fetch(path, { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-AiMap': '1' }, body: JSON.stringify(body || {}) });
			const j = await r.json();
			if (j.ok === false || j.error) {
				if (box) box.textContent = j.error || 'не вышло';
				return j.ok === true ? j : null;
			}
			refresh();
			return j;
		} catch (e) {
			if (box) box.textContent = 'нет связи с сервером: ' + e.message;
			return null;
		}
	}

	function gmName() {
		return state && state.gm ? state.gm.name : '';
	}

	function fillStatic() {
		const byTier = classesByTier(meta.classes);
		const sel = $('cClass');
		for (const t of [2, 3, 1]) {
			const group = el('optgroup', { label: TIER_TITLES[t] });
			for (const c of byTier[t]) group.appendChild(el('option', { value: String(c.id), text: className(c.name) + ' (' + className(c.race) + ')' }));
			sel.appendChild(group);
		}
		for (let g = 1; g <= meta.limits.groups; g++) $('cGroup').appendChild(el('option', { value: String(g), text: String(g) }));
		for (const k of KINDS) {
			const box = el('input', { type: 'checkbox', checked: true, on: { change: () => { if (box.checked) shownKinds.add(k); else shownKinds.delete(k); applyKinds(); } } });
			$('kinds').appendChild(el('label', {}, [box, el('span', { text: KIND_TITLES[k], class: k })]));
		}
	}

	function applyKinds() {
		for (const line of $('log').children) line.style.display = visible(line) ? '' : 'none';
	}

	function visible(line) {
		const who = $('logWho').value;
		return shownKinds.has(line.dataset.kind) && (!who || line.dataset.who === who || line.dataset.kind === 'MARK' || line.dataset.kind === 'OWNER' || line.dataset.kind === 'CLAUDE');
	}

	function drawTop() {
		$('gmLine').textContent = state.gm ? 'ГМ ' + state.gm.name + ' @ ' + state.gm.x + ', ' + state.gm.y + ', ' + state.gm.z + (state.gm.dungeon ? ' — ' + state.gm.dungeon : '') : 'ГМ не в игре';
		$('gmLine').className = state.gm ? '' : 'off';
		const b = $('banner');
		b.className = 'banner' + (state.showcase ? ' on' : '');
		b.textContent = state.showcase ? 'Режим показа включён (' + state.showcase + '): монстры вас не видят, группы стоят.' : '';
	}

	function option(value, text, selected) {
		return el('option', { value, text, selected: !!selected });
	}

	function botRow(b) {
		const live = b.online ? (b.dead ? 'МЁРТВ' : 'HP ' + b.hp + '% MP ' + b.mp + '%') : 'нет в мире';
		const move = el('select', { title: 'В другую группу', on: { change: () => post('/api/dlab/regroup', { name: b.name, group: Number(move.value) }, 'gErr') } });
		for (let g = 1; g <= meta.limits.groups; g++) move.appendChild(option(String(g), 'гр. ' + g, g === b.group));
		return el('tr', {}, [
			el('td', { text: b.name + (b.leader ? ' ★' : '') }),
			el('td', { text: className(b.class) + ' ' + b.level + (b.enchant ? ' +' + b.enchant : '') }),
			el('td', { text: live, class: b.online ? (b.dead ? 'dead' : '') : 'off' }),
			el('td', { text: b.online ? (b.target || '—') + ' / на нём ' + (b.onIt || '0') : '' }),
			el('td', { text: b.online ? (b.doing ? 'руками: ' + b.doing : b.note || '') : '' }),
			el('td', {}, [
				move,
				el('button', { type: 'button', class: 'small', text: 'ко мне', title: 'Телепорт ГМа к боту', disabled: !b.online, on: { click: () => post('/api/dlab/bring', { gm: gmName(), x: b.x, y: b.y, z: b.z }, 'gErr') } }),
				el('button', { type: 'button', class: 'small stop', text: '✕', title: 'Удалить бота навсегда', on: { click: () => { if (confirm('Удалить ' + b.name + ' навсегда?')) post('/api/dlab/remove', { name: b.name }, 'gErr'); } } })
			])
		]);
	}

	function drawLive() {
		for (const g of state.groups) {
			const body = $('live' + g.id);
			if (!body) continue;
			body.replaceChildren(...state.bots.filter((b) => b.group === g.id).map(botRow));
			const st = $('st' + g.id);
			st.textContent = g.started ? 'идёт: ' + (MODE_TITLES[g.mode] || g.mode) + (g.phase ? ' — ' + g.phase : '') + ((g.mode === 'SWEEP' || g.mode === 'AUTO') && g.rooms.length ? ' — комната ' + g.rooms[g.roomAt] : '') : g.report ? 'стоит — прогон записан' : 'стоит';
			st.title = g.report || '';
			st.className = g.started ? 'started' : 'off';
		}
	}

	function groupForm(g) {
		const members = state.bots.filter((b) => b.group === g.id);
		const dungeon = el('select', {}, [option('', '— не подземелье —', !g.dungeon)].concat(meta.dungeons.map((d) => option(d.name, d.name + ' (' + d.min + '–' + d.max + ')', d.name === g.dungeon))));
		const mode = el('select', {}, meta.modes.map((m) => option(m, MODE_TITLES[m] || m, m === g.mode)));
		const puller = el('select', {}, [option('', '— нет —', !g.puller)].concat(members.map((b) => option(b.name, b.name, b.name === g.puller))));
		const rooms = el('input', { type: 'text', size: 44, value: g.rooms.join(', '), placeholder: 'id комнат через запятую, по порядку' });
		const addRoom = el('select', { on: { change: () => { if (addRoom.value) { rooms.value = (rooms.value.trim() ? rooms.value.trim() + ', ' : '') + addRoom.value; addRoom.value = ''; } } } }, [option('', '+ комната', true)].concat(roomsOf(g.dungeon).map((r) => option(r.id, r.id + ' — ' + r.name, false))));
		const allRooms = el('button', { type: 'button', class: 'small', text: 'все комнаты подземелья', title: 'Все записанные комнаты выбранного подземелья, по порядку', on: { click: () => { rooms.value = roomsOf(dungeon.value).map((r) => r.id).join(', '); } } });
		const params = {};
		const paramRow = el('div', { class: 'row' });
		for (const key of Object.keys(meta.params)) {
			const range = meta.params[key];
			params[key] = el('input', { type: 'number', value: g.params[key], min: range[1], max: range[2], title: 'от ' + range[1] + ' до ' + range[2] + ', по умолчанию ' + range[0] });
			paramRow.appendChild(el('label', { text: (PARAM_TITLES[key] || key) + ' ' }, [params[key]]));
		}
		const save = () => {
			const p = {};
			for (const key of Object.keys(params)) p[key] = Number(params[key].value);
			return post('/api/dlab/group', { id: g.id, dungeon: dungeon.value, mode: mode.value, puller: puller.value, rooms: rooms.value.split(',').map((s) => s.trim()).filter((s) => s), params: p }, 'gErr');
		};
		const startText = g.start[0] || g.start[1] ? g.start.join(', ') : 'не задан';
		return el('div', { class: 'group' }, [
			el('div', { class: 'head' }, [
				el('b', { text: 'Группа ' + g.id }),
				el('span', { id: 'st' + g.id, class: 'off', text: 'стоит' }),
				el('button', { type: 'button', class: 'go', text: 'Старт', on: { click: async () => { if (await save()) post('/api/dlab/start', { group: g.id }, 'gErr'); } } }),
				el('button', { type: 'button', class: 'stop', text: 'Стоп', on: { click: () => post('/api/dlab/stop', { group: g.id }, 'gErr') } }),
				el('button', { type: 'button', class: 'reset', text: 'Всех на старт', title: 'Остановить, поднять мёртвых, восстановить, поставить на точку старта, собрать пати', on: { click: () => post('/api/dlab/reset', { group: g.id }, 'gErr') } }),
				el('button', { type: 'button', class: 'small stop', text: 'удалить группу', on: { click: () => { if (confirm('Удалить всех ботов группы ' + g.id + ' навсегда?')) post('/api/dlab/remove', { group: g.id }, 'gErr'); } } })
			]),
			el('table', { class: 't' }, [
				el('thead', {}, [el('tr', {}, ['Бот', 'Класс', 'Состояние', 'Цель / на нём', 'Что делает', ''].map((t) => el('th', { text: t })))]),
				el('tbody', { id: 'live' + g.id })
			]),
			el('div', { class: 'row' }, [
				el('label', { text: 'Подземелье ' }, [dungeon]),
				el('span', { text: 'Старт: ' + startText }),
				el('button', { type: 'button', class: 'small', text: 'старт = где я стою', on: { click: () => post('/api/dlab/group', { id: g.id, start: 'gm', gm: gmName() }, 'gErr') } }),
				el('button', { type: 'button', class: 'small', text: 'старт = вход подземелья', on: { click: () => post('/api/dlab/group', { id: g.id, dungeon: dungeon.value, start: 'dungeon' }, 'gErr') } }),
				el('button', { type: 'button', class: 'small', text: 'меня к старту', disabled: !(g.start[0] || g.start[1]), on: { click: () => post('/api/dlab/bring', { gm: gmName(), x: g.start[0], y: g.start[1], z: g.start[2] }, 'gErr') } })
			]),
			el('div', { class: 'row' }, [el('label', { text: 'Поведение ' }, [mode]), el('label', { text: 'Кто тянет паровоз ' }, [puller])]),
			el('div', { class: 'row' }, [el('label', { text: 'Комнаты ' }, [rooms]), addRoom, allRooms]),
			paramRow,
			el('div', { class: 'row' }, [el('button', { type: 'button', text: 'Сохранить настройки группы', on: { click: save } }), el('span', { class: 'hint', text: 'Первая комната — место группы; для «зачистил — в следующую» и «паровоза» нужны хотя бы две.' })])
		]);
	}

	function drawForms() {
		const sig = formsSignature(state);
		const box = $('groups');
		if (sig === formsSig || box.contains(document.activeElement)) return;
		formsSig = sig;
		const withBots = new Set(state.bots.map((b) => b.group));
		const shown = state.groups.filter((g) => withBots.has(g.id) || g.rooms.length || g.start[0] || g.start[1]);
		box.replaceChildren(...(shown.length ? shown.map(groupForm) : [el('p', { class: 'hint', text: 'Пока никого. Создайте бота — появится его группа.' })]));
		const to = $('cmdTo');
		const keep = to.value;
		to.replaceChildren(option('all', 'всем', false), ...state.groups.filter((g) => withBots.has(g.id)).map((g) => option('group:' + g.id, 'группе ' + g.id, false)), ...state.bots.map((b) => option(b.name, b.name, false)));
		if ([...to.options].some((o) => o.value === keep)) to.value = keep;
		const who = $('logWho');
		const keepWho = who.value;
		who.replaceChildren(option('', 'все', false), ...state.bots.map((b) => option(b.name, b.name, false)));
		who.value = [...who.options].some((o) => o.value === keepWho) ? keepWho : '';
	}

	/** The rooms of one dungeon ('' - all of them), in the order they were written. */
	function roomsOf(dungeon) {
		return dungeon ? state.rooms.filter((r) => r.dungeon === dungeon) : state.rooms;
	}

	function drawRooms() {
		const box = $('rooms');
		if (box.contains(document.activeElement)) return;
		const filter = $('roomFilter');
		const names = [...new Set(state.rooms.map((r) => r.dungeon))];
		const keepFilter = filter.value;
		if (document.activeElement !== filter) {
			filter.replaceChildren(...names.map((n) => option(n, (n || 'без подземелья') + ' (' + roomsOf(n).length + ')', false)));
			if (names.includes(keepFilter)) filter.value = keepFilter;
		}
		if (!state.rooms.length) {
			box.replaceChildren(el('p', { class: 'hint', text: 'Комнат пока нет. Включите режим показа, встаньте в комнате и запишите её.' }));
			return;
		}
		const rows = state.rooms.filter((r) => r.dungeon === filter.value).map((r) => {
			const note = el('textarea', { value: r.note });
			const radius = el('input', { type: 'number', value: r.radius, min: 150, max: 3000, step: 50 });
			return el('tr', {}, [
				el('td', {}, [el('b', { text: r.id }), el('div', { text: r.name }), el('div', { class: 'hint', text: r.dungeon })]),
				el('td', {}, [radius, el('div', { class: 'hint', text: r.x + ', ' + r.y + ', ' + r.z })]),
				el('td', {}, [note, el('div', { class: 'hint', text: r.mobs ? 'Монстры: ' + r.mobs : 'состав не записан' })]),
				el('td', {}, [
					el('button', { type: 'button', class: 'small', text: 'сохранить', on: { click: () => post('/api/dlab/room', { id: r.id, note: note.value, radius: Number(radius.value) }, 'roomErr') } }),
					el('button', { type: 'button', class: 'small', text: 'меня туда', on: { click: () => post('/api/dlab/bring', { gm: gmName(), x: r.x, y: r.y, z: r.z }, 'roomErr') } }),
					el('button', { type: 'button', class: 'small', text: 'точка = где стою', on: { click: () => post('/api/dlab/room', { id: r.id, here: true, gm: gmName() }, 'roomErr') } }),
					el('button', { type: 'button', class: 'small stop', text: '✕', on: { click: () => { if (confirm('Удалить комнату ' + r.id + '?')) post('/api/dlab/room/delete', { id: r.id }, 'roomErr'); } } })
				])
			]);
		});
		box.replaceChildren(el('table', { class: 't' }, [el('thead', {}, [el('tr', {}, ['Комната', 'Радиус, точка', 'Что тут и как себя вести', ''].map((t) => el('th', { text: t })))]), el('tbody', {}, rows)]));
	}

	function drawInstructions() {
		const box = $('instructions');
		if (!state.instructions.length) {
			box.replaceChildren(el('p', { class: 'hint', text: 'Записанных инструкций нет.' }));
			return;
		}
		box.replaceChildren(...state.instructions.map((i) => el('div', { class: 'ins' + (i.confirmed ? ' ok' : '') }, [
			el('b', { text: '#' + i.id + (i.confirmed ? ' — подтверждена' : ' — черновик, ждёт вашего слова') }),
			el('div', { text: i.text }),
			el('div', { class: 'row' }, [
				i.confirmed ? null : el('button', { type: 'button', class: 'go small', text: 'Подтверждаю', on: { click: () => post('/api/dlab/instruction/settle', { id: i.id, confirm: true }, 'lErr') } }),
				el('button', { type: 'button', class: 'small stop', text: i.confirmed ? 'Убрать' : 'Не так, убрать', on: { click: () => post('/api/dlab/instruction/settle', { id: i.id, confirm: false }, 'lErr') } })
			])
		])));
	}

	function addLog(entries) {
		const log = $('log');
		const frag = document.createDocumentFragment();
		for (const e of entries) {
			const line = el('div', { class: e.kind, text: lineOf(e) });
			line.dataset.kind = e.kind;
			line.dataset.who = e.who || '';
			line.style.display = visible(line) ? '' : 'none';
			frag.appendChild(line);
		}
		log.appendChild(frag);
		while (log.children.length > LOG_KEEP) log.removeChild(log.firstChild);
		if ($('logFollow').checked && entries.length) log.scrollTop = log.scrollHeight;
	}

	async function refresh() {
		try {
			state = await get('/api/dlab/state');
			$('conn').textContent = 'на связи';
			drawTop();
			drawForms();
			drawLive();
			drawRooms();
			drawInstructions();
		} catch (e) {
			$('conn').textContent = 'нет связи с сервером';
		}
	}

	async function pollLog() {
		try {
			const j = await get(lastSeq < 0 ? '/api/dlab/log?tail=500' : '/api/dlab/log?since=' + lastSeq);
			if (j.entries.length) {
				addLog(j.entries);
				lastSeq = j.entries[j.entries.length - 1].seq;
			} else if (lastSeq < 0 || j.last < lastSeq) {
				lastSeq = j.last; // An empty timeline, or the server was restarted: its numbers begin again.
			}
		} catch (e) {
			// The state line says it.
		}
	}

	function wire() {
		$('showOn').addEventListener('click', () => post('/api/dlab/showcase', { on: true, gm: gmName() }, 'roomErr'));
		$('showOff').addEventListener('click', () => post('/api/dlab/showcase', { on: false, gm: gmName() }, 'roomErr'));
		$('roomsSpawn').addEventListener('click', async () => {
			const done = await post('/api/dlab/room', { spawns: true }, 'roomErr');
			if (done) $('roomErr').textContent = 'Новых комнат: ' + done.made;
		});
		$('roomFilter').addEventListener('change', drawRooms);
		$('roomHere').addEventListener('click', async () => {
			const done = await post('/api/dlab/room', { here: true, gm: gmName(), name: $('roomName').value, radius: Number($('roomRadius').value), note: $('roomNote').value }, 'roomErr');
			if (done) { $('roomName').value = ''; $('roomNote').value = ''; }
		});
		$('cCreate').addEventListener('click', () => {
			const supplies = parseSupplies($('cSupplies').value);
			if (supplies === null) { $('cErr').textContent = 'Припасы: по строке «id: количество».'; return; }
			post('/api/dlab/create', { classId: Number($('cClass').value), level: Number($('cLevel').value), grade: Number($('cGrade').value), enchant: Number($('cEnchant').value), group: Number($('cGroup').value), count: Number($('cCount').value), supplies }, 'cErr');
		});
		$('allReset').addEventListener('click', () => post('/api/dlab/reset', { group: 0 }, 'gErr'));
		$('allStop').addEventListener('click', () => post('/api/dlab/stop', { group: 0 }, 'gErr'));
		$('allRemove').addEventListener('click', () => { if (confirm('Удалить ВСЕХ ботов лаборатории навсегда?')) post('/api/dlab/remove', { all: true }, 'gErr'); });
		const sendText = (path) => async () => {
			const text = $('ownerText').value.trim();
			if (text && await post(path, { text, gm: gmName() }, 'lErr')) $('ownerText').value = '';
		};
		$('ownerSend').addEventListener('click', sendText('/api/dlab/owner'));
		$('markSend').addEventListener('click', sendText('/api/dlab/mark'));
		$('ownerText').addEventListener('keydown', (e) => { if (e.key === 'Enter') sendText('/api/dlab/owner')(); });
		$('cmdSend').addEventListener('click', async () => {
			const cmds = parseCommands($('cmdText').value);
			if (cmds.length && await post('/api/dlab/command', { to: $('cmdTo').value, cmds, by: gmName() || 'page' }, 'lErr')) $('cmdText').value = '';
		});
		$('cmdText').addEventListener('keydown', (e) => { if (e.key === 'Enter') $('cmdSend').click(); });
		$('cmdDrop').addEventListener('click', () => post('/api/dlab/command', { to: $('cmdTo').value, cmds: [], by: gmName() || 'page' }, 'lErr'));
		$('giveSend').addEventListener('click', async () => {
			const supplies = parseSupplies($('giveText').value);
			if (supplies === null || !Object.keys(supplies).length) { $('lErr').textContent = 'Припасы: «id: количество» через запятую.'; return; }
			if (await post('/api/dlab/give', { to: $('cmdTo').value, supplies }, 'lErr')) $('giveText').value = '';
		});
		$('logWho').addEventListener('change', applyKinds);
		$('logClear').addEventListener('click', () => $('log').replaceChildren());
	}

	async function start() {
		try {
			meta = await get('/api/dlab/meta');
		} catch (e) {
			$('conn').textContent = 'нет связи с сервером';
			setTimeout(start, 3000);
			return;
		}
		fillStatic();
		wire();
		await refresh();
		await pollLog();
		setInterval(refresh, 1500);
		setInterval(pollLog, 1000);
	}

	document.addEventListener('DOMContentLoaded', start);
	return pure;
})();

if (typeof module !== 'undefined') module.exports = DlabPage;
