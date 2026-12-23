// ADR-0037: the settings page "AI and companions". Reads GET /api/ai/state every 5 s; every change is a POST with the header X-AiMap.
// 14.12: the tab "AI settings" of the page "server settings" (settings.html has the other tabs; the tab strip is plain links).
// Server values go into the page as text only (textContent / value), never as markup.
'use strict';

(function () {
	const REFRESH_MS = 5000;
	const HELPER_ALIVE_SEC = 10;
	const RESET_CONFIRM_MS = 5000;

	const $ = (id) => document.getElementById(id);
	let busyModes = false;
	let lastRecent = '';
	let lastComps = '';
	let lastPuppets = '';
	let lastBanter = '';
	let settingsShape = '';
	let resetArmed = 0;
	let timer = 0;

	// ------------------------------------------------------------ helpers

	function text(el, value) {
		const s = value === null || value === undefined ? '' : String(value);
		if (el && el.textContent !== s) el.textContent = s;
	}

	function make(tag, cls, value) {
		const el = document.createElement(tag);
		if (cls) el.className = cls;
		if (value !== undefined && value !== null) el.textContent = String(value);
		return el;
	}

	function num(n) {
		const v = Number(n);
		return Number.isFinite(v) ? v.toLocaleString('ru-RU') : '—';
	}

	function usd(n) {
		const v = Number(n);
		return Number.isFinite(v) ? '$' + v.toFixed(4) : '—';
	}

	function ago(sec) {
		const s = Number(sec);
		if (!Number.isFinite(s) || s < 0) return '';
		if (s < 60) return s + ' с назад';
		if (s < 3600) return Math.floor(s / 60) + ' мин назад';
		return Math.floor(s / 3600) + ' ч назад';
	}

	async function post(path, body) {
		const r = await fetch(path, {
			method: 'POST',
			headers: { 'X-AiMap': '1', 'Content-Type': 'application/json' },
			body: JSON.stringify(body || {}),
			cache: 'no-store'
		});
		let j = null;
		try {
			j = await r.json();
		} catch (e) {
			j = null;
		}
		if (!r.ok) throw new Error((j && j.error) || ('сервер ответил ' + r.status));
		if (!j) throw new Error('сервер ответил не JSON');
		return j;
	}

	function fail(el, e) {
		text(el, e && e.message ? e.message : String(e));
	}

	function editing(el) {
		return el.dataset.dirty === '1' || document.activeElement === el;
	}

	function markDirty(el) {
		el.dataset.dirty = '1';
		el.classList.add('dirty');
	}

	function clean(el) {
		delete el.dataset.dirty;
		el.classList.remove('dirty');
	}

	function setField(el, value) {
		if (editing(el)) return;
		if (el.type === 'checkbox') {
			const on = String(value).toLowerCase() === 'true';
			if (el.checked !== on) el.checked = on;
		} else {
			const s = value === null || value === undefined ? '' : String(value);
			if (el.value !== s) el.value = s;
		}
	}

	// ------------------------------------------------------------ the cloud

	const iniFields = () => Array.from(document.querySelectorAll('#cloudForm [data-ini]'));

	function showEffort() {
		$('cEffortBox').hidden = $('cKind').value !== 'anthropic';
	}

	function renderCloud(c) {
		if (!c) {
			text($('cloudReady'), 'нет данных');
			$('cloudReady').className = 'big bad';
			text($('cloudErr'), 'Сервер не отдал состояние облака — подробности в логе сервера.');
			return;
		}
		text($('cloudErr'), '');
		const ready = c.ready === true;
		text($('cloudReady'), ready ? 'готово' : c.enabled === false ? 'выключено' : 'не готово');
		$('cloudReady').className = 'big ' + (ready ? 'ok' : 'bad');
		text($('cloudReason'), ready || c.enabled === false ? '' : (c.reason || ''));
		const notes = [];
		if (c.priceNote) notes.push(c.priceNote);
		if (c.pauseUntil) notes.push('пауза после ошибок до ' + c.pauseUntil);
		text($('cloudNotes'), notes.join('\n'));

		const ini = c.ini || {};
		const fallback = {
			CloudEnabled: c.enabled, CloudKind: c.kind, CloudUrl: c.url, CloudModel: c.model, CloudStrongModel: c.strongModel,
			CloudEffort: c.effort, CloudTimeoutSeconds: c.timeoutSeconds, CloudStrongMinutes: c.strongMinutes
		};
		for (const el of iniFields()) {
			const key = el.dataset.ini;
			const v = Object.prototype.hasOwnProperty.call(ini, key) ? ini[key] : fallback[key];
			if (v !== undefined) setField(el, v);
		}
		showEffort();
		if (c.price) text($('cPriceHint'), '0 — взять из встроенной таблицы; сейчас ' + c.price.in + ' / ' + c.price.out + (c.price.known ? '' : ' (цена не задана)'));
		if (c.strongPrice) text($('cSPriceHint'), '0 — взять из встроенной таблицы; сейчас ' + c.strongPrice.in + ' / ' + c.strongPrice.out + (c.strongPrice.known ? '' : ' (цена не задана)'));
		text($('cKeyState'), c.key || '—');

		renderUsage(c);
		renderRecent(c.recent || []);
		cloudState = c;
		renderMode();
	}

	function bar(label, used, limit, fmt) {
		const box = make('div', 'bar');
		const lbl = make('div', 'lbl');
		lbl.appendChild(make('span', '', label));
		const lim = Number(limit);
		lbl.appendChild(make('span', 'muted', fmt(used) + ' из ' + (lim > 0 ? fmt(lim) : 'без лимита')));
		box.appendChild(lbl);
		const track = make('div', 'track');
		const fill = make('div', 'fill');
		const share = lim > 0 ? Math.min(1, Math.max(0, Number(used) / lim)) : 0;
		fill.style.width = (share * 100).toFixed(1) + '%';
		if (share >= 1) fill.classList.add('full');
		else if (share >= 0.8) fill.classList.add('warn');
		track.appendChild(fill);
		box.appendChild(track);
		return box;
	}

	function renderUsage(c) {
		const hour = c.hour || {};
		const day = c.day || {};
		const lim = c.limits || {};
		const hourTok = Number(hour.in || 0) + Number(hour.out || 0);
		const dayTok = Number(day.in || 0) + Number(day.out || 0);
		const shape = JSON.stringify([hourTok, dayTok, day.usd, lim, hour.requests, day.requests]);
		const box = $('usageBars');
		if (box.dataset.shape !== shape) {
			box.dataset.shape = shape;
			box.replaceChildren(
				bar('Токены за этот час (запросов: ' + num(hour.requests || 0) + ')', hourTok, lim.tokensPerHour, num),
				bar('Токены за сутки (запросов: ' + num(day.requests || 0) + ')', dayTok, lim.tokensPerDay, num),
				bar('Деньги за сутки', Number(day.usd || 0), lim.usdPerDay, usd)
			);
		}
		text($('usageNotes'), c.usageBroken ? 'Файл учёта cloud_usage.json испорчен: облако выключено до смены суток UTC или сброса учёта.' : '');
	}

	function renderTutor(t) {
		if (!t) {
			text($('tutorState'), 'нет данных');
			return;
		}
		text($('tutorState'), t.on ? (t.all ? 'разбирает беды всех ботов: рейды, смерти, застрявшие квесты и подземелья' : 'помогает только ботам, отмеченным в списке') : 'не работает: ' + (t.reason || ''));
		const shape = JSON.stringify(t);
		const box = $('tutorBars');
		if (box.dataset.shape === shape) return;
		box.dataset.shape = shape;
		box.replaceChildren(
			bar('Деньги наставника за этот час', Number(t.usdHour || 0), t.limitHour, usd),
			bar('Деньги наставника за сутки', Number(t.usdDay || 0), t.limitDay, usd)
		);
		text($('tutorDrives'), (t.drives || []).length ? 'Ведёт сейчас: ' + t.drives.join('; ') : '');
		$('tutorRows').replaceChildren(...(t.journal || []).map((row) => make('li', '', row)));
	}

	async function agentAct(body) {
		text($('agentOut'), '');
		try {
			const j = await post('/api/ai/agent', body);
			if (!j.ok) throw new Error(j.error || 'не принято');
			text($('agentOut'), 'принято');
			refresh();
		} catch (e) {
			fail($('agentOut'), e);
		}
	}

	const joined = (v) => Array.isArray(v) ? v.join(', ') : '';

	function guideCard(g) {
		const card = make('div', 'guide', '');
		card.appendChild(make('div', 'line', (g.kind === 'raid' ? 'Рейд: ' : 'Квест ' + g.id + ': ') + g.name + ' — ' + g.words));
		const facts = [];
		if (g.kind === 'raid') facts.push('побед ' + g.passed + ' из ' + g.tries);
		else {
			if (joined(g.passed)) facts.push('прошли: ' + joined(g.passed));
			if (joined(g.failed)) facts.push('не прошли: ' + joined(g.failed));
			if (g.lastFail) facts.push('последняя неудача: ' + g.lastFail);
		}
		if (facts.length) card.appendChild(make('div', 'note', facts.join('; ')));
		if (g.text) card.appendChild(make('div', 'note', g.text));
		if ((g.steps || []).length) card.appendChild(make('div', 'note', g.steps.join('\n')));
		const row = make('div', 'btns', '');
		const button = (label, act, cls) => {
			const b = make('button', cls, label);
			b.type = 'button';
			b.addEventListener('click', () => agentAct({ act: act, kind: g.kind, id: g.id }));
			row.appendChild(b);
		};
		if (g.state !== 'APPROVED') button('Одобрить', 'approve', '');
		if (g.state !== 'REJECTED') button('Отклонить', 'reject', 'danger');
		if (g.state !== 'DRAFT') button('Проверить заново', 'again', '');
		card.appendChild(row);
		return card;
	}

	function renderAgent(a) {
		if (!a) {
			text($('agentState'), 'нет данных');
			return;
		}
		text($('agentState'), a.on ? 'работает, до ' + a.steps + ' вопросов на одно дело' : 'не работает: ' + (a.reason || ''));
		text($('agentNow'), (a.now || []).length ? 'Сейчас: ' + a.now.join('\n') : 'Сейчас ничем не занят');
		const shape = JSON.stringify([a.guides, a.queue, a.journal]);
		const box = $('agentGuides');
		if (box.dataset.shape === shape) return;
		box.dataset.shape = shape;
		box.replaceChildren(...((a.guides || []).length ? a.guides.map(guideCard) : [make('div', 'note', 'Пока ничего.')]));
		$('agentQueue').replaceChildren(...(a.queue || []).map((q) => make('li', '', 'квест ' + q.id + ' ' + q.name + ': взяли ' + q.taken + ', сдали ' + q.done + ', бросили ' + q.dropped)));
		$('agentRows').replaceChildren(...(a.journal || []).map((row) => make('li', '', row)));
	}

	function renderRecent(list) {
		const shape = JSON.stringify(list);
		if (shape === lastRecent) return;
		lastRecent = shape;
		const body = $('recentBody');
		const rows = list.map((r) => {
			const tr = document.createElement('tr');
			tr.appendChild(make('td', 'num', r.time));
			tr.appendChild(make('td', '', r.bot === '-' ? 'страница' : r.bot));
			tr.appendChild(make('td', '', r.what));
			tr.appendChild(make('td', '', r.model));
			tr.appendChild(make('td', 'num', num(r.in)));
			tr.appendChild(make('td', 'num', num(r.out)));
			tr.appendChild(make('td', 'num', num(r.ms)));
			tr.appendChild(make('td', '', r.result));
			return tr;
		});
		body.replaceChildren(...rows);
		text($('recentEmpty'), list.length ? '' : 'Запросов в облако с последнего запуска сервера не было.');
	}

	async function saveCloud() {
		const out = $('cSaveOut');
		const settings = {};
		const changed = iniFields().filter((el) => el.dataset.dirty === '1');
		for (const el of changed) settings[el.dataset.ini] = el.type === 'checkbox' ? String(el.checked) : el.value.trim();
		if (!changed.length) {
			text(out, 'изменений нет');
			return;
		}
		text(out, 'сохраняю…');
		text($('cloudErr'), '');
		try {
			const j = await post('/api/ai/cloud/settings', settings);
			if (!j.ok) throw new Error(j.error || 'не сохранено');
			for (const el of changed) clean(el);
			text(out, 'сохранено');
			refresh();
		} catch (e) {
			text(out, '');
			fail($('cloudErr'), e);
		}
	}

	async function loadModels() {
		const out = $('cModelsOut');
		text(out, 'запрашиваю…');
		text($('cloudErr'), '');
		try {
			const j = await post('/api/ai/cloud/models', {});
			if (!j.ok) throw new Error(j.error || 'список не получен');
			const ids = Array.isArray(j.models) ? j.models : [];
			$('modelOptions').replaceChildren(...ids.map((id) => {
				const o = document.createElement('option');
				o.value = String(id);
				return o;
			}));
			text(out, ids.length ? 'найдено ' + ids.length + ' — выберите в поле «Модель» или «Сильная» (стрелка вниз)' : 'сервис не вернул ни одной модели');
		} catch (e) {
			text(out, '');
			fail($('cloudErr'), e);
		}
	}

	// ------------------------------------------------------------ who has the cloud

	let cloudState = null;
	let bots = null;
	let botsAsked = 0;
	let busyMode = false;
	let listFailed = false;

	const modeInputs = () => Array.from(document.querySelectorAll('#cloudMode input'));

	function cloudMode() {
		const ini = (cloudState && cloudState.ini) || {};
		if (!cloudState || cloudState.enabled !== true) return 'off';
		return String(ini.CloudTutorAll).toLowerCase() === 'true' ? 'all' : 'chosen';
	}

	// One line that answers "who can spend the tokens now".
	function renderMode() {
		if (!cloudState || busyMode) return;
		const mode = cloudMode();
		for (const el of modeInputs()) el.checked = el.value === mode;
		if (!bots) return;
		const on = bots.filter((b) => b.cloud).map((b) => b.name);
		const names = on.length > 8 ? on.slice(0, 8).join(', ') + ' и ещё ' + (on.length - 8) : on.join(', ');
		let line = '';
		if (mode === 'off') line = 'Облако выключено, запросов нет.' + (on.length ? ' Отмечены и начнут работать, когда включите: ' + names + '.' : '');
		else if (cloudState.ready !== true) line = 'Сейчас запросов нет: ' + (cloudState.reason || 'облако не готово') + '.';
		else if (mode === 'chosen') line = on.length ? 'Токены тратят только: ' + names + '.' : 'Никто не отмечен — запросов нет. Отметьте ботов в списке ниже.';
		else line = 'Токены тратит наставник на проблемных ботов' + (on.length ? ', а ещё отмеченные: ' + names : '') + '.';
		text($('cloudWho'), line);
	}

	async function setCloudMode(mode) {
		busyMode = true;
		text($('modeErr'), '');
		for (const el of modeInputs()) el.disabled = true;
		try {
			const j = await post('/api/ai/cloud/settings', { CloudTutorAll: String(mode === 'all'), CloudEnabled: String(mode !== 'off') });
			if (!j.ok) throw new Error(j.error || 'не сохранено');
		} catch (e) {
			fail($('modeErr'), e);
		} finally {
			for (const el of modeInputs()) el.disabled = false;
			busyMode = false;
			refresh();
		}
	}

	async function loadBots() {
		const mine = ++botsAsked;
		try {
			const j = await post('/api/ai/bots', {});
			if (mine !== botsAsked) return;
			if (!j.ok) throw new Error(j.error || 'список не получен');
			bots = j.bots;
			renderOn(j);
			renderAll();
			renderMode();
			if (listFailed) text($('bErr'), '');
			listFailed = false;
		} catch (e) {
			listFailed = true;
			fail($('bErr'), e);
		}
	}

	function modelButton(b) {
		const btn = make('button', b.cloud ? '' : 'primary', b.cloud ? 'Вернуть на локальную' : 'Дать облачную');
		btn.type = 'button';
		btn.setAttribute('aria-label', btn.textContent + ': ' + b.name);
		btn.addEventListener('click', () => setBot(btn, { name: b.name, cloud: !b.cloud }));
		return btn;
	}

	function cells(row) {
		const tr = document.createElement('tr');
		for (const [cls, value] of row) {
			const td = make('td', cls);
			if (value instanceof Node) td.appendChild(value);
			else td.textContent = String(value);
			tr.appendChild(td);
		}
		return tr;
	}

	// Redrawn only when something changed: a button must not vanish under the mouse.
	function redraw(body, rows, build) {
		const shape = JSON.stringify(rows);
		if (body.dataset.shape === shape) return;
		body.dataset.shape = shape;
		body.replaceChildren(...rows.map(build));
	}

	function renderOn(j) {
		const on = bots.filter((b) => b.cloud);
		redraw($('onBody'), on, (b) => {
			const lead = make('button', '', b.led ? 'Отпустить' : 'Взять');
			lead.type = 'button';
			lead.addEventListener('click', () => setBot(lead, { name: b.name, lead: !b.led }));
			return cells([['', b.name], ['num', b.level || ''], ['', b.class], ['num', num(b.hourTokens)], ['num', usd(b.hourUsd)], ['num', num(b.dayTokens)], ['num', usd(b.dayUsd)], ['', modelButton(b)], ['', lead]]);
		});
		$('onTable').hidden = !on.length;
		$('onClear').hidden = !on.length;
		text($('onEmpty'), on.length ? '' : 'Никого: у всех ботов локальная модель.');
		const past = bots.filter((b) => !b.cloud && b.dayTokens > 0).sort((a, b) => b.dayTokens - a.dayTokens);
		const parts = past.slice(0, 10).map((b) => b.name + ' — ' + num(b.dayTokens) + ' (' + usd(b.dayUsd) + ')');
		if (past.length > 10) parts.push('ещё ' + (past.length - 10));
		if (j.restTokens > 0) parts.push('проверка связи и удалённые боты — ' + num(j.restTokens) + ' (' + usd(j.restUsd) + ')');
		text($('onRest'), parts.length ? 'Ещё токены за сутки: ' + parts.join('; ') + '.' : '');
	}

	function renderAll() {
		if (!bots) return;
		const q = $('bQuery').value.trim().toLowerCase();
		const f = $('bFilter').value;
		const rows = bots.filter((b) => b.name.toLowerCase().includes(q) && (!f || b.cloud === (f === 'cloud')));
		text($('bFound'), 'Показано ' + num(rows.length) + ' из ' + num(bots.length));
		redraw($('bBody'), rows.map((b) => ({ name: b.name, level: b.level, class: b.class, cloud: b.cloud })), (b) => {
			const tr = cells([['', b.name], ['num', b.level || ''], ['', b.class], ['', b.cloud ? 'облачная' : 'локальная'], ['', modelButton(b)]]);
			if (b.cloud) tr.className = 'on';
			return tr;
		});
	}

	async function setBot(el, body) {
		el.disabled = true;
		text($('bErr'), '');
		try {
			const j = await post('/api/ai/bots/set', body);
			await loadBots();
			if (!j.ok) text($('bErr'), (body.name ? body.name + ': ' : '') + (j.error || 'не вышло'));
		} catch (e) {
			fail($('bErr'), e);
		} finally {
			el.disabled = false;
		}
	}

	async function saveKey() {
		const field = $('cKey');
		const out = $('cKeyOut');
		text($('cloudErr'), '');
		if (!field.value.trim()) {
			text($('cloudErr'), 'Введите ключ.');
			return;
		}
		text(out, 'сохраняю…');
		try {
			const j = await post('/api/ai/cloud/key', { key: field.value.trim() });
			if (!j.ok) throw new Error(j.error || 'ключ не сохранён');
			field.value = '';
			text(out, 'Ключ сохранён.');
			refresh();
		} catch (e) {
			text(out, '');
			fail($('cloudErr'), e);
		}
	}

	async function clearKey() {
		const out = $('cKeyOut');
		text($('cloudErr'), '');
		text(out, 'убираю…');
		try {
			const j = await post('/api/ai/cloud/key', { clear: true });
			if (!j.ok) throw new Error(j.error || 'ключ не убран');
			$('cKey').value = '';
			text(out, 'Ключ убран.');
			refresh();
		} catch (e) {
			text(out, '');
			fail($('cloudErr'), e);
		}
	}

	async function testCloud(strong) {
		const out = $('cTestOut');
		const buttons = [$('cTestFast'), $('cTestStrong')];
		for (const b of buttons) b.disabled = true;
		text($('cloudErr'), '');
		out.className = 'line';
		text(out, 'жду ответа ' + (strong ? 'сильной' : 'быстрой') + ' модели…');
		try {
			const j = await post('/api/ai/cloud/test', { strong: strong });
			out.className = j.ok ? 'okline' : 'err';
			text(out, j.line || j.error || '');
			refresh();
		} catch (e) {
			text(out, '');
			fail($('cloudErr'), e);
		} finally {
			for (const b of buttons) b.disabled = false;
		}
	}

	async function resetUsage() {
		const btn = $('cReset');
		const out = $('cResetOut');
		if (Date.now() > resetArmed) {
			resetArmed = Date.now() + RESET_CONFIRM_MS;
			text(btn, 'Точно сбросить? Нажмите ещё раз');
			text(out, 'учёт за сутки начнётся с нуля');
			setTimeout(() => {
				if (Date.now() >= resetArmed) {
					text(btn, 'Сбросить учёт');
					text(out, '');
				}
			}, RESET_CONFIRM_MS + 50);
			return;
		}
		resetArmed = 0;
		text(btn, 'Сбросить учёт');
		text($('cloudErr'), '');
		try {
			const j = await post('/api/ai/cloud/usage/reset', {});
			if (!j.ok) throw new Error(j.error || 'учёт не сброшен');
			text(out, 'учёт сброшен');
			refresh();
		} catch (e) {
			text(out, '');
			fail($('cloudErr'), e);
		}
	}

	// ------------------------------------------------------------ modes

	function renderModes(m) {
		if (!m) {
			text($('modesErr'), 'Сервер не отдал режимы.');
			return;
		}
		if (busyModes) return;
		text($('modesErr'), '');
		if ($('mPowers').checked !== (m.powers === true)) $('mPowers').checked = m.powers === true;
	}

	async function setMode(name, el) {
		busyModes = true;
		el.disabled = true;
		text($('modesErr'), '');
		const body = {};
		body[name] = el.checked;
		try {
			const j = await post('/api/ai/modes', body);
			if (!j.ok) throw new Error(j.error || 'режим не изменён');
			$('mPowers').checked = j.powers === true;
		} catch (e) {
			el.checked = !el.checked;
			fail($('modesErr'), e);
		} finally {
			el.disabled = false;
			busyModes = false;
		}
	}

	// ------------------------------------------------------------ companions

	// ADR-0038: the temper of a serving bot (memory only, a new one at every service); the main companion keeps her own character.
	function temperText(c) {
		if (c.main) return 'свой';
		if (!c.serving) return '—';
		return c.temper || 'ещё не выбран';
	}

	function renderCompanions(list) {
		if (!Array.isArray(list)) {
			text($('compErr'), 'Сервер не отдал список спутников.');
			return;
		}
		const shape = JSON.stringify(list);
		if (shape === lastComps) return;
		lastComps = shape;
		text($('compErr'), '');
		const rows = list.map((c) => {
			const tr = document.createElement('tr');
			tr.appendChild(make('td', '', c.name + (c.main ? ' (главная)' : '')));
			tr.appendChild(make('td', '', c.owner || '—'));
			tr.appendChild(make('td', '', !c.serving ? 'свободна' : c.wait ? 'ждёт' : 'служит'));
			tr.appendChild(make('td', 'temper', temperText(c)));
			const online = make('td', '');
			online.appendChild(make('span', 'dot ' + (c.online ? 'ok' : 'bad')));
			online.appendChild(document.createTextNode(c.online ? 'в сети' : 'нет'));
			tr.appendChild(online);
			const act = make('td', '');
			if (c.serving) {
				const b = make('button', '', 'Отпустить');
				b.type = 'button';
				b.addEventListener('click', () => release(c.name, b));
				act.appendChild(b);
			} else {
				act.appendChild(document.createTextNode('—'));
			}
			tr.appendChild(act);
			return tr;
		});
		$('compBody').replaceChildren(...rows);
		const owned = list.some((c) => c.serving && c.owner);
		text($('compEmpty'), owned ? '' : 'Никто не служит игроку. Чтобы бот стал спутником, напишите в игре: «<ник>, Валар Моргулис» (личкой боту — без ника).');
	}

	async function release(name, btn) {
		btn.disabled = true;
		text($('compErr'), '');
		text($('compOut'), '');
		try {
			const j = await post('/api/ai/companions/release', { name: name });
			if (!j.ok) throw new Error(j.error || 'не отпущен');
			text($('compOut'), name + ' отпущен(а).');
			refresh();
		} catch (e) {
			fail($('compErr'), e);
		} finally {
			btn.disabled = false;
		}
	}

	// ------------------------------------------------------------ animated NPCs (AiPuppet)

	const PUPPET_ORDERS = { follow: 'следует', stay: 'стоит', attack: 'бьёт цель' };
	const PUPPET_KINDS = { mob: 'моб', guard: 'стражник', merchant: 'NPC', raid: 'рейд-босс', epic: 'воплощение эпика' };

	function renderPuppets(list) {
		if (!Array.isArray(list)) {
			text($('pupErr'), 'Сервер не отдал список оживлённых.');
			return;
		}
		const shape = JSON.stringify(list);
		if (shape === lastPuppets) return;
		lastPuppets = shape;
		text($('pupErr'), '');
		const rows = list.map((p) => {
			const tr = document.createElement('tr');
			tr.appendChild(make('td', '', p.name));
			tr.appendChild(make('td', '', p.owner || '—'));
			tr.appendChild(make('td', '', PUPPET_ORDERS[p.order] || p.order || '—'));
			tr.appendChild(make('td', '', PUPPET_KINDS[p.kind] || p.kind || '—'));
			tr.appendChild(make('td', 'temper', p.temper || '—'));
			const act = make('td', '');
			const b = make('button', '', 'Отпустить');
			b.type = 'button';
			b.addEventListener('click', () => releasePuppet(p.owner, p.name, b));
			act.appendChild(b);
			tr.appendChild(act);
			return tr;
		});
		$('pupBody').replaceChildren(...rows);
		text($('pupEmpty'), list.length ? '' : 'Никого не оживили. В режиме сил выберите NPC или моба целью и скажите в общий чат «Валар Моргулис».');
	}

	async function releasePuppet(owner, name, btn) {
		btn.disabled = true;
		text($('pupErr'), '');
		text($('pupOut'), '');
		try {
			const j = await post('/api/ai/puppets/release', { owner: owner, name: name });
			if (!j.ok) throw new Error(j.error || 'не отпущен');
			text($('pupOut'), name + ' ушёл домой.');
			refresh();
		} catch (e) {
			fail($('pupErr'), e);
		} finally {
			btn.disabled = false;
		}
	}

	// ------------------------------------------------------------ the banter of the companions (AiBanter, ADR-0038)

	function after(sec) {
		const s = Number(sec);
		if (!Number.isFinite(s) || s < 0) return '—';
		if (s < 60) return 'через ' + s + ' с';
		if (s < 3600) return 'через ' + Math.floor(s / 60) + ' мин';
		return 'через ' + Math.floor(s / 3600) + ' ч';
	}

	function renderBanter(b) {
		if (!b || !Array.isArray(b.owners)) {
			text($('banErr'), 'Сервер не отдал состояние болтовни.');
			return;
		}
		const shape = JSON.stringify(b);
		if (shape === lastBanter) return;
		lastBanter = shape;
		text($('banErr'), '');
		text($('banLine'), b.enabled
			? 'Включена: спутники и оживлённые говорят между собой раз в ' + num(b.min) + '–' + num(b.max) + ' мин, пока хозяин молчит (life.ini BanterMinMinutes / BanterMaxMinutes).'
			: 'Выключена (BanterMaxMinutes = 0): сами не болтают, по просьбе хозяина («поговорите между собой») — говорят.');
		const rows = b.owners.map((o) => {
			const tr = document.createElement('tr');
			tr.appendChild(make('td', '', o.owner || '—'));
			tr.appendChild(make('td', '', o.running ? 'говорят' : 'тихо'));
			tr.appendChild(make('td', '', o.topic || '—'));
			tr.appendChild(make('td', '', Array.isArray(o.speakers) && o.speakers.length ? o.speakers.join(', ') : '—'));
			tr.appendChild(make('td', '', ago(o.last) || 'ещё не было'));
			tr.appendChild(make('td', '', b.enabled ? after(o.next) : '—'));
			return tr;
		});
		$('banBody').replaceChildren(...rows);
		text($('banEmpty'), b.owners.length ? '' : 'Пока некому: болтовня идёт у хозяина, которому служат спутники или оживлённые.');
	}

	// ------------------------------------------------------------ voice and local models

	function renderVoice(v) {
		if (!v) {
			text($('voiceErr'), 'Сервер не отдал состояние голоса.');
			return;
		}
		text($('voiceErr'), '');
		const seen = Number(v.helperSeenAgoSec);
		const helper = $('vHelper');
		const alive = Number.isFinite(seen) && seen >= 0 && seen <= HELPER_ALIVE_SEC;
		const line = seen < 0 || !Number.isFinite(seen) ? 'не подключался с запуска сервера' : (alive ? 'работает, опрашивал ' : 'молчит, последний раз опрашивал ') + ago(seen);
		const shape = (alive ? 'ok' : 'bad') + line;
		if (helper.dataset.shape !== shape) {
			helper.dataset.shape = shape;
			helper.replaceChildren(make('span', 'dot ' + (alive ? 'ok' : 'bad')), document.createTextNode(line));
		}
		text($('vQueue'), num(v.queue || 0));
		text($('vHeard'), v.lastHeard ? v.lastHeard + (ago(v.lastHeardAgoSec) ? ' (' + ago(v.lastHeardAgoSec) + ')' : '') : '—');
		text($('vTo'), v.lastTo || '—');
		text($('vSaid'), v.lastSaid || '—');
	}

	function renderLocal(l) {
		if (!l) {
			text($('lChat'), 'нет данных');
			text($('lLife'), 'нет данных');
			return;
		}
		text($('lChat'), l.chatUrl || '—');
		text($('lLife'), l.lifeUrl || 'нет — фон делит модель чата');
	}

	// ------------------------------------------------------------ settings of the bots

	function fieldFor(s, id) {
		let el;
		if (s.kind === 'bool' || s.kind === 'choice') {
			el = document.createElement('select');
			const choices = s.kind === 'bool' ? ['true', 'false'] : (Array.isArray(s.choices) ? s.choices : []);
			for (const c of choices) {
				const o = document.createElement('option');
				o.value = String(c);
				o.textContent = String(c);
				el.appendChild(o);
			}
		} else {
			el = document.createElement('input');
			el.spellcheck = false;
			el.autocomplete = 'off';
			if (s.kind === 'number') el.inputMode = 'decimal';
		}
		el.id = id;
		el.dataset.key = s.key;
		el.addEventListener('input', () => markDirty(el));
		el.addEventListener('change', () => markDirty(el));
		return el;
	}

	function buildSettings(list) {
		const box = $('setGroups');
		const groups = new Map();
		for (const s of list) {
			if (!groups.has(s.group)) groups.set(s.group, []);
			groups.get(s.group).push(s);
		}
		const parts = [];
		let n = 0;
		for (const [group, items] of groups) {
			if (groups.size > 1) parts.push(make('h3', '', group));
			const table = make('table', 'grid settings');
			const head = document.createElement('thead');
			const hr = document.createElement('tr');
			for (const h of ['Параметр', 'Значение', '', 'Итог', 'Описание']) hr.appendChild(make('th', '', h || ' '));
			head.appendChild(hr);
			table.appendChild(head);
			const body = document.createElement('tbody');
			for (const s of items) {
				const id = 'set' + (n++);
				const tr = document.createElement('tr');
				const k = make('td', 'key');
				const label = make('label', '', s.key);
				label.htmlFor = id;
				k.appendChild(label);
				tr.appendChild(k);
				const v = make('td', 'val');
				const field = fieldFor(s, id);
				v.appendChild(field);
				tr.appendChild(v);
				const a = make('td', 'act');
				const b = make('button', '', 'Сохранить');
				b.type = 'button';
				a.appendChild(b);
				tr.appendChild(a);
				const res = make('td', 'res');
				res.setAttribute('role', 'status');
				tr.appendChild(res);
				tr.appendChild(make('td', 'note', s.note || ''));
				b.addEventListener('click', () => saveSetting(field, b, res));
				if (field.tagName === 'INPUT') {
					field.addEventListener('keydown', (ev) => {
						if (ev.key === 'Enter') saveSetting(field, b, res);
					});
				}
				body.appendChild(tr);
			}
			table.appendChild(body);
			parts.push(table);
		}
		box.replaceChildren(...parts);
	}

	// 14.12: only the keys of the tab "AI" here; the tabs "server" and "bots" are drawn by settings.js (a server without tabs - every key).
	function renderSettings(all) {
		if (!Array.isArray(all)) {
			text($('setErr'), 'Сервер не отдал параметры.');
			return;
		}
		const list = all.filter((s) => s && (!s.tab || s.tab === 'ai'));
		text($('setErr'), '');
		const shape = JSON.stringify(list.map((s) => [s.key, s.group, s.kind, s.note]));
		if (shape !== settingsShape) {
			settingsShape = shape;
			buildSettings(list);
		}
		const byKey = new Map(list.map((s) => [s.key, s]));
		for (const el of document.querySelectorAll('#setGroups [data-key]')) {
			const s = byKey.get(el.dataset.key);
			if (s) setField(el, s.kind === 'bool' ? String(s.value).toLowerCase() : s.value); // life.ini may say True / FALSE
		}
	}

	async function saveSetting(field, btn, res) {
		btn.disabled = true;
		res.className = 'res';
		text(res, 'сохраняю…');
		try {
			const j = await post('/api/ai/settings', { key: field.dataset.key, value: field.value.trim() });
			if (!j.ok) throw new Error(j.error || 'не сохранено');
			clean(field);
			res.className = 'res ok';
			text(res, 'сохранено');
			refresh();
		} catch (e) {
			res.className = 'res bad';
			fail(res, e);
		} finally {
			btn.disabled = false;
		}
	}

	// ------------------------------------------------------------ the loop

	async function refresh() {
		clearTimeout(timer);
		const conn = $('conn');
		try {
			const r = await fetch('/api/ai/state', { cache: 'no-store' });
			if (!r.ok) throw new Error('сервер ответил ' + r.status);
			const s = await r.json();
			renderCloud(s.cloud);
			renderTutor(s.tutor);
			renderAgent(s.agent);
			renderModes(s.modes);
			renderCompanions(s.companions);
			renderPuppets(s.puppets);
			renderBanter(s.banter);
			renderVoice(s.voice);
			renderLocal(s.local);
			renderSettings(s.settings);
			await loadBots();
			conn.className = '';
			text(conn, 'обновлено ' + new Date().toLocaleTimeString('ru-RU'));
		} catch (e) {
			conn.className = 'err';
			text(conn, 'нет связи с сервером: ' + (e && e.message ? e.message : e));
		} finally {
			clearTimeout(timer);
			timer = setTimeout(refresh, REFRESH_MS);
		}
	}

	function init() {
		for (const el of iniFields()) {
			el.addEventListener('input', () => markDirty(el));
			el.addEventListener('change', () => markDirty(el));
		}
		$('cKind').addEventListener('change', showEffort);
		$('cSave').addEventListener('click', saveCloud);
		$('cModels').addEventListener('click', loadModels);
		$('cKeySave').addEventListener('click', saveKey);
		$('cKey').addEventListener('keydown', (ev) => {
			if (ev.key === 'Enter') saveKey();
		});
		$('cKeyClear').addEventListener('click', clearKey);
		$('cTestFast').addEventListener('click', () => testCloud(false));
		$('cTestStrong').addEventListener('click', () => testCloud(true));
		$('cReset').addEventListener('click', resetUsage);
		$('agentWant').addEventListener('click', () => agentAct({ act: 'quest', id: Number($('agentQuest').value) || 0 }));
		$('mPowers').addEventListener('change', () => setMode('powers', $('mPowers')));
		for (const el of modeInputs()) el.addEventListener('change', () => setCloudMode(el.value));
		$('bQuery').addEventListener('input', renderAll);
		$('bFilter').addEventListener('change', renderAll);
		$('onClear').addEventListener('click', () => setBot($('onClear'), { all: false }));
		refresh();
	}

	init();
})();
