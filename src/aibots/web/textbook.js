// ADR-1005: the page "Textbook" - the draft the labs work by and what is released to the live bots (GET / POST /api/textbook).
// The pure part (TextbookLogic) runs under Node in tools\map_page_test\textbook_check.js.
(function (root) {
	'use strict';

	/** What every number of the dungeon rules means, for the owner. */
	const LABELS = {
		corridorMax: 'Группа до стольких бойцов отводит монстров в коридор; больше — чистит комнату на месте',
		pack1: 'Монстров за один заход: один боец',
		pack2: 'Монстров за один заход: двое или трое',
		pack4: 'Монстров за один заход: четверо или пятеро',
		pack6: 'Монстров за один заход: шестеро и больше',
		levelBelow: 'Берём монстров не ниже уровня группы на столько уровней',
		levelAbove: 'Берём монстров не выше уровня группы на столько уровней',
		levelAboveBig: 'То же для большой группы (которая чистит на месте)',
		pullerHp: 'Тянущий идёт за новой пачкой, когда у него HP не меньше, %',
		healerMp: 'Группа ждёт ману лекаря, пока её меньше, %',
		soloAbove: 'Сильный ближний боец в сете своего грейда один берёт монстров выше себя на столько уровней',
		soloMageBelow: 'Маг в одиночку берёт только монстров ниже себя на столько уровней',
		soloMageOneIn: 'Маг идёт в одиночку один раз из стольких',
		soloFailMin: 'Погиб или сбежал один раньше стольких минут — «не вывез»: дальше зовёт пачку',
		quotaMin: 'Норма бота в катакомбах в день: от, минут',
		quotaMax: 'Норма бота в катакомбах в день: до, минут',
		outingMin: 'Один поход длится: от, минут',
		outingMax: 'Один поход длится: до, минут',
		gapMin: 'Перерыв между походами, минут'
	};

	function label(key) {
		return LABELS[key] || key;
	}

	/** The numbers of the form that differ from the draft of the server: {key: number}. */
	function changed(keys, form) {
		const out = {};
		for (const k of keys) {
			const v = form[k.key];
			if (Number.isInteger(v) && v !== k.draft) out[k.key] = v;
		}
		return out;
	}

	/** A number of the form is inside the bounds of its rule. */
	function valid(k, v) {
		return Number.isInteger(v) && v >= k.min && v <= k.max;
	}

	/** Does the draft of a rule differ from what the bots have? */
	function pendingKey(k) {
		return k.draft !== k.released;
	}

	function samePlan(a, b) {
		if (!a || !b) return false;
		return ['healers', 'tanks', 'waitMs', 'manaPct', 'retreatDead', 'margin', 'bossFirst'].every(f => a[f] === b[f]);
	}

	/**
	 * The rows of the table of raid plans: for every boss the plan a clan won with, then the owner's own.
	 * raid, hand - {draft: {id: plan}, released: {id: plan}}; hand may be missing (an older server).
	 */
	function planRows(raid, hand) {
		const out = [];
		const kinds = [[raid || {}, false], [hand || {}, true]];
		const ids = new Set();
		for (const [k] of kinds) for (const id of Object.keys(k.draft || {}).concat(Object.keys(k.released || {}))) ids.add(id);
		for (const id of Array.from(ids).sort((a, b) => Number(a) - Number(b))) {
			for (const [k, isHand] of kinds) {
				const d = (k.draft || {})[id];
				const rel = (k.released || {})[id];
				if (d || rel) out.push({ id, hand: isHand, draft: d, released: rel });
			}
		}
		return out;
	}

	const TextbookLogic = { LABELS, label, changed, valid, pendingKey, samePlan, planRows };
	if (typeof module !== 'undefined' && module.exports) {
		module.exports = TextbookLogic;
		return;
	}
	root.TextbookLogic = TextbookLogic;

	const $ = id => document.getElementById(id);
	let state = null;
	const form = {};

	function make(tag, cls, text) {
		const e = document.createElement(tag);
		if (cls) e.className = cls;
		if (text !== undefined) e.textContent = text;
		return e;
	}

	async function api(body) {
		const opt = body ? { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-AiMap': '1' }, body: JSON.stringify(body) } : {};
		const r = await fetch('/api/textbook', opt);
		if (!r.ok) throw new Error('сервер ответил ' + r.status);
		return r.json();
	}

	function show(st, keepForm) {
		state = st;
		$('conn').textContent = 'на связи';
		$('pending').hidden = !st.pending;
		$('version').textContent = 'Версия у ботов: ' + st.version + (st.at ? ' (выпущена ' + new Date(st.at).toLocaleString('ru-RU') + ')' : ' (исходная)');
		const body = $('rules');
		body.replaceChildren();
		for (const k of st.keys) {
			if (!keepForm || !Number.isInteger(form[k.key])) form[k.key] = k.draft;
			const tr = make('tr', pendingKey(k) ? 'changed' : '');
			tr.append(make('td', '', label(k.key)));
			const cell = make('td', 'num');
			const inp = document.createElement('input');
			inp.type = 'number';
			inp.min = k.min;
			inp.max = k.max;
			inp.value = form[k.key];
			inp.setAttribute('aria-label', label(k.key));
			inp.title = 'от ' + k.min + ' до ' + k.max;
			inp.addEventListener('input', () => {
				form[k.key] = inp.value === '' ? NaN : Number(inp.value);
				mark();
			});
			cell.append(inp);
			tr.append(cell, make('td', 'num', String(k.released)), make('td', 'num', String(k.def)));
			body.append(tr);
		}
		raids(st);
		mark();
	}

	function raids(st) {
		const body = $('raids');
		body.replaceChildren();
		// Owner 29.12: two kinds of plans - the ones the clans won with (they go first) and the owner's own (a crew the won plan
		// failed takes it; with no won plan the clans start from it).
		const rows = planRows(st.raid, st.hand);
		if (!rows.length) {
			const tr = make('tr');
			const td = make('td', 'hint', 'Планов пока нет: появятся после первой победы клана над боссом или запишите план ниже.');
			td.colSpan = 11;
			tr.append(td);
			body.append(tr);
			return;
		}
		for (const row of rows) {
			const id = row.id;
			const d = row.draft;
			const rel = row.released;
			const p = d || rel;
			const tr = make('tr', samePlan(d, rel) ? '' : 'changed');
			tr.append(make('td', '', id), make('td', 'num', String(p.healers)), make('td', 'num', String(p.tanks)), make('td', 'num', String(p.waitMs / 1000)), make('td', 'num', String(p.manaPct)));
			tr.append(make('td', 'num', p.retreatDead ? String(p.retreatDead) : 'половина'), make('td', 'num', String(p.margin)), make('td', '', p.bossFirst ? 'босса' : 'свиту'), make('td', 'hint', row.hand ? 'записан вручную — запасной, когда план клана не сработал' : 'победа клана — основной'));
			tr.append(make('td', '', !d ? 'есть, из черновика убран' : samePlan(d, rel) ? 'тот же' : rel ? 'другой' : 'нет'));
			const act = make('td');
			if (d) {
				const del = make('button', '', 'Убрать из черновика');
				del.type = 'button';
				del.addEventListener('click', () => send(row.hand ? { handDrop: Number(id) } : { raidDrop: Number(id) }, 'план убран из черновика', true));
				act.append(del);
			}
			tr.append(act);
			body.append(tr);
		}
	}

	function mark() {
		const diff = changed(state.keys, form);
		const bad = state.keys.filter(k => !valid(k, form[k.key]));
		$('saveBtn').disabled = !Object.keys(diff).length || bad.length > 0;
		$('res').textContent = bad.length ? 'Число вне границ: ' + label(bad[0].key) + ' (от ' + bad[0].min + ' до ' + bad[0].max + ')' : Object.keys(diff).length ? 'Изменено чисел: ' + Object.keys(diff).length + ' — не сохранено' : '';
	}

	/** keepForm - the numbers typed into the rules and not saved yet stay (the buttons of the raid plans do not touch them). */
	async function send(body, done, keepForm) {
		try {
			const st = await api(body);
			show(st, keepForm === true);
			$('res').textContent = st.ok ? done : 'Сервер отказал: ' + st.error;
		} catch (e) {
			$('res').textContent = 'Не получилось: ' + e.message;
		}
	}

	$('saveBtn').addEventListener('click', () => send({ set: changed(state.keys, form) }, 'черновик сохранён — лаборатории уже работают по нему'));
	$('revertBtn').addEventListener('click', () => {
		if (confirm('Вернуть черновик к тому, что сейчас у ботов? Несохранённое и невыпущенное пропадёт.')) send({ revert: true }, 'черновик снова такой же, как у ботов');
	});
	$('releaseBtn').addEventListener('click', () => {
		const diff = changed(state.keys, form);
		if (confirm('Выпустить черновик всем ботам? Обычные боты начнут жить по этим правилам сразу.')) send(Object.keys(diff).length ? { set: diff, release: true } : { release: true }, 'выпущено: боты живут по новой версии');
	});
	$('rAdd').addEventListener('click', () => {
		const n = id => Number($(id).value);
		if (!(n('rBoss') > 0)) {
			$('res').textContent = 'Укажите id босса';
			return;
		}
		send({ raid: { boss: n('rBoss'), healers: n('rHealers'), tanks: n('rTanks'), waitSec: n('rWait'), manaPct: n('rMana'), retreatDead: n('rRetreat'), margin: n('rMargin'), bossFirst: $('rBossFirst').checked } }, 'план записан в черновик', true);
	});

	api().then(st => show(st, false)).catch(e => {
		$('conn').textContent = 'нет связи с сервером: ' + e.message;
	});
})(typeof window !== 'undefined' ? window : globalThis);
