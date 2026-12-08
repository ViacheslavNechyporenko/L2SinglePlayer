'use strict';
/*
 * U4 route map editor (ARCHITECTURE 18o). The page of AiMap.java: talks only to the game server that served it (127.0.0.1).
 * World coordinates: Leaflet CRS.Simple with lng = world X, lat = -world Y (north up), zoom 0 = one pixel per 16 units.
 */
(() => {
	// ------------------------------------------------------------------ helpers
	const $ = (s) => document.querySelector(s);
	const ll = (x, y) => L.latLng(-y, x);
	const toXY = (latlng) => [Math.round(latlng.lng), Math.round(-latlng.lat)];
	const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
	const fmt = (n) => (n === null || n === undefined ? '?' : Math.round(n).toLocaleString('ru-RU'));
	const store = {
		get(k, d) {
			try {
				const v = localStorage.getItem('aimap.' + k);
				return v === null ? d : JSON.parse(v);
			} catch (e) {
				return d;
			}
		},
		set(k, v) {
			try {
				localStorage.setItem('aimap.' + k, JSON.stringify(v));
			} catch (e) {
				// No storage here: the setting lives until the page is closed.
			}
		},
	};

	function h(tag, attrs, ...kids) {
		const el = document.createElement(tag);
		for (const [k, v] of Object.entries(attrs || {})) {
			if (v === undefined || v === null || v === false) continue;
			if (k === 'class') el.className = v;
			else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
			else el.setAttribute(k, v === true ? '' : v);
		}
		for (const kid of kids.flat(3)) {
			if (kid === null || kid === undefined || kid === false) continue;
			el.append(kid instanceof window.Node ? kid : document.createTextNode(String(kid)));
		}
		return el;
	}

	async function api(path, body) {
		// X-AiMap: the server takes changes only with it (a page of another site cannot add it without asking the server first).
		const opts = body === undefined ? {} : { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-AiMap': '1' }, body: JSON.stringify(body) };
		const r = await fetch(path, opts);
		const t = await r.text();
		let j;
		try {
			j = JSON.parse(t);
		} catch (e) {
			throw new Error(path + ': ' + t.slice(0, 200));
		}
		if (!r.ok) throw new Error(j.error || path + ' ' + r.status);
		return j;
	}

	let statusText = '';
	function status(text, err) {
		const el = $('#status');
		el.textContent = text;
		el.classList.toggle('err', !!err);
		if (!err) statusText = text;
	}

	let toastTimer = 0;
	function toast(text, err) {
		const el = $('#toast');
		el.textContent = text;
		el.classList.toggle('err', !!err);
		el.classList.remove('hidden');
		clearTimeout(toastTimer);
		toastTimer = setTimeout(() => el.classList.add('hidden'), err ? 9000 : 5000);
	}

	/** A button; with confirmText the first click arms it and only a second click within 4 s acts. */
	function btn(label, fn, cls, confirmText) {
		const b = h('button', { class: cls || '' }, label);
		let armed = 0;
		b.addEventListener('click', async (ev) => {
			ev.stopPropagation();
			if (confirmText && Date.now() - armed > 4000) {
				armed = Date.now();
				b.textContent = confirmText;
				b.classList.add('danger');
				setTimeout(() => {
					if (Date.now() - armed >= 4000) {
						b.textContent = label;
						b.classList.remove('danger');
					}
				}, 4100);
				return;
			}
			armed = 0;
			b.disabled = true;
			try {
				await fn();
			} catch (e) {
				toast(e.message, true);
			} finally {
				b.disabled = false;
			}
		});
		return b;
	}

	function parseXY(text) {
		const m = String(text || '').match(/-?\d+/g);
		if (!m || m.length < 2) return null;
		return m.slice(0, 3).map(Number);
	}

	// ------------------------------------------------------------------ state
	const S = {
		meta: null,
		nodes: new Map(),
		edges: [],
		tps: [],
		zones: [],
		learned: { routes: [], traps: [] },
		problems: [],
		disputed: { sick: {}, dropped: 0, traps: [], problems: [] },
		dispSel: new Set(),
		doors: [],
		edits: [],
		bots: [],
		players: [],
		mode: 'select',
		draft: null,
		sel: null,
		follow: null,
		level: store.get('level', 20),
	};
	const KIND_RU = { town: 'город (гейткипер)', arrival: 'прилёт телепорта', spot: 'точка охоты', edit: 'узел из правки' };
	const EDIT_RU = { road: 'Новая дорога', block: 'Закрыта дорога', reshape: 'Перерисована дорога' };
	const LAYERS = [
		{ id: 'roads', name: 'Дороги (граф)', on: true },
		{ id: 'nodes', name: 'Узлы графа', on: true, minZoom: -4 },
		{ id: 'edits', name: 'Закрытые правкой дороги', on: true },
		{ id: 'tps', name: 'Телепорты (гейткиперы)', on: true },
		{ id: 'zones', name: 'Зоны охоты', on: false },
		{ id: 'learned', name: 'Выученные пути', on: true },
		{ id: 'traps', name: 'Ловушки (бот не выбрался)', on: true },
		{ id: 'problems', name: 'Тупики ботов (не дошёл)', on: true },
		{ id: 'disputed', name: 'Спорные (больной мир)', on: true },
		{ id: 'doors', name: 'Двери', on: true, minZoom: -2 },
		{ id: 'siege', name: 'Осада (ворота, флаги, отряды)', on: true },
		{ id: 'bots', name: 'Боты', on: true },
		{ id: 'players', name: 'Игроки', on: true },
		{ id: 'npcs', name: 'Найденные NPC', on: true },
	];
	const savedLayers = store.get('layers', {});
	for (const l of LAYERS) if (savedLayers[l.id] !== undefined) l.on = savedLayers[l.id];

	let map;
	const G = {};
	const R = {};

	// ------------------------------------------------------------------ map
	function createMap(meta) {
		const crs = L.extend({}, L.CRS.Simple, { transformation: new L.Transformation(1 / 16, 0, -1 / 16, 0) });
		map = L.map('map', { crs, minZoom: meta.minZoom, maxZoom: meta.maxZoom, zoomSnap: 1, attributionControl: false, doubleClickZoom: false, keyboard: false });
		const b = meta.bounds;
		const bounds = L.latLngBounds(ll(b[0], b[3]), ll(b[2], b[1]));
		L.tileLayer('tiles/{z}/{x}/{y}.png', { tileSize: meta.tile, minZoom: meta.minZoom, maxZoom: meta.maxZoom, minNativeZoom: meta.minZoom, maxNativeZoom: meta.maxNativeZoom, noWrap: true, bounds, keepBuffer: 3 }).addTo(map);
		map.setMaxBounds(bounds.pad(0.1));
		// One canvas takes the clicks (a canvas above another would swallow them): every clickable vector is on R.main, kept in
		// layer order by restack(). The other canvases only draw (pointer-events: none). DOM markers sit above all of them.
		const pane = (name, z, clicks) => {
			const el = map.createPane(name);
			el.style.zIndex = z;
			if (!clicks) el.style.pointerEvents = 'none';
			return L.canvas({ pane: name, tolerance: 6, padding: 0.3 });
		};
		R.under = pane('p-under', 402, false);
		R.main = pane('p-main', 406, true);
		R.sel = pane('p-sel', 420, false);
		R.plan = pane('p-plan', 425, false);
		R.draft = pane('p-draft', 450, false);
		R.zones = R.under;
		R.learned = R.roads = R.nodes = R.bots = R.main;
		for (const l of LAYERS) G[l.id] = L.layerGroup();
		G.sel = L.layerGroup().addTo(map);
		G.plan = L.layerGroup().addTo(map);
		G.draft = L.layerGroup().addTo(map);
		const v = store.get('view', null);
		if (v) map.setView(ll(v[0], v[1]), v[2]);
		else map.setView(ll(-14000, 123000), -3);
		map.on('moveend zoomend', () => {
			const c = toXY(map.getCenter());
			store.set('view', [c[0], c[1], map.getZoom()]);
		});
		map.on('zoomend', () => {
			applyLayers();
			drawBots();
			if (S.draft) drawDraft();
		});
		map.on('mousemove', (ev) => {
			const p = toXY(ev.latlng);
			$('#coords').textContent = 'x ' + p[0] + '   y ' + p[1] + '   масштаб ' + map.getZoom();
		});
		map.on('click', (ev) => mapClick(ev.latlng));
		map.on('dragstart', () => {
			if (!S.follow) return;
			S.follow = null; // The user looks elsewhere: stop following the bot.
			$('#botFollow').checked = false;
			toast('Слежение за ботом выключено');
		});
		map.on('dblclick', () => {
			if (S.draft && S.draft.drawing) finishDrawing();
		});
		applyLayers();
	}

	function applyLayers() {
		const z = map.getZoom();
		let changed = false;
		for (const l of LAYERS) {
			const show = l.on && (l.minZoom === undefined || z >= l.minZoom);
			const g = G[l.id];
			if (show && !map.hasLayer(g)) {
				map.addLayer(g);
				changed = true;
			} else if (!show && map.hasLayer(g)) {
				map.removeLayer(g);
			}
		}
		if (changed) restack();
	}

	/** The clickable canvas draws in the order layers were added: put them back as zones < learned < roads < ... < players. */
	const STACK = ['learned', 'roads', 'edits', 'zones', 'nodes', 'doors', 'siege', 'npcs', 'bots', 'players'];
	function restack() {
		for (const id of STACK) {
			if (!map.hasLayer(G[id])) continue;
			G[id].eachLayer((l) => {
				if (l.options && l.options.renderer === R.main && l.bringToFront) l.bringToFront();
			});
		}
	}

	function renderLayerList() {
		const box = $('#layerList');
		box.innerHTML = '';
		for (const l of LAYERS) {
			const cb = h('input', { type: 'checkbox', checked: l.on });
			cb.addEventListener('change', () => {
				l.on = cb.checked;
				const saved = {};
				for (const x of LAYERS) saved[x.id] = x.on;
				store.set('layers', saved);
				applyLayers();
			});
			const hint = l.minZoom !== undefined ? ' (крупнее ' + l.minZoom + ')' : '';
			box.append(h('label', {}, cb, l.name + hint, h('span', { class: 'n', id: 'n-' + l.id }, '')));
		}
	}

	function setCount(id, n) {
		const el = document.getElementById('n-' + id);
		if (el) el.textContent = n;
	}

	const upp = () => 16 / Math.pow(2, map.getZoom()); // world units per screen pixel

	// ------------------------------------------------------------------ names
	function nearTp(x, y, within) {
		let best = null;
		let bd = within;
		for (const t of S.tps) {
			const d = Math.hypot(t.x - x, t.y - y);
			if (d <= bd) {
				bd = d;
				best = t;
			}
		}
		return best;
	}

	function nearDest(x, y, within) {
		for (const t of S.tps) for (const d of t.dests) if (Math.hypot(d.x - x, d.y - y) <= within) return d;
		return null;
	}

	function nodeLabel(n) {
		if (!n) return '?';
		if (n.kind === 'town') {
			const t = nearTp(n.x, n.y, 600);
			return t ? t.name + ' (' + t.where + ')' : 'гейткипер города';
		}
		if (n.kind === 'arrival') {
			const d = nearDest(n.x, n.y, 400);
			return d ? 'прилёт: ' + d.label : 'прилёт телепорта';
		}
		return n.name;
	}

	function nearestNode(x, y, z, within) {
		let best = null;
		let bd = within;
		for (const n of S.nodes.values()) {
			if (z !== null && z !== undefined && Math.abs(n.z - z) > 400) continue;
			const d = Math.hypot(n.x - x, n.y - y);
			if (d <= bd) {
				bd = d;
				best = n;
			}
		}
		return best;
	}

	// ------------------------------------------------------------------ road graph
	function edgeXY(e) {
		if (e.xy) return e.xy;
		const a = S.nodes.get(e.a);
		const b = S.nodes.get(e.b);
		const pts = [];
		const push = (x, y, z) => {
			const last = pts[pts.length - 1];
			if (!last || last[0] !== x || last[1] !== y) pts.push([x, y, z]);
		};
		if (a) push(a.x, a.y, a.z);
		for (let i = 0; i + 2 < e.pts.length; i += 3) push(e.pts[i], e.pts[i + 1], e.pts[i + 2]);
		if (b) push(b.x, b.y, b.z);
		e.xy = pts; // [x, y, z] from the node of a through the road to the node of b
		return pts;
	}

	function edgeStyle(e) {
		let color = '#f2d36b';
		let weight = 2;
		let dashArray = null;
		if (e.danger > S.level + 3) color = '#ef4444';
		else if (e.danger >= S.level - 7 && e.danger > 0) color = '#f59e0b';
		if (e.flags & 1) {
			color = '#d946ef';
			dashArray = '7 5';
		}
		if (e.flags & 2) {
			color = '#22d3ee';
			weight = 3;
		}
		if (e.flags & 4) dashArray = '2 5';
		return { color, weight, opacity: 0.9, dashArray };
	}

	async function loadGraph() {
		const g = await api('api/graph');
		S.nodes = new Map(g.nodes.map((n) => [n[0], { id: n[0], kind: n[1], x: n[2], y: n[3], z: n[4], name: n[5], edit: n[6] === 1 }]));
		S.edges = g.edges.map((e, i) => ({ i, a: e[0], b: e[1], len: e[2], flags: e[3], danger: e[4], pts: e[5] }));
		drawRoads();
		drawNodes();
		if (map.hasLayer(G.roads)) restack();
	}

	function drawRoads() {
		G.roads.clearLayers();
		for (const e of S.edges) {
			const line = L.polyline(edgeXY(e).map((p) => ll(p[0], p[1])), { renderer: R.roads, bubblingMouseEvents: false, ...edgeStyle(e) });
			line.on('click', (ev) => pick(ev, () => selectEdge(e)));
			e.line = line;
			G.roads.addLayer(line);
		}
		setCount('roads', S.edges.length);
	}

	function restyleRoads() {
		for (const e of S.edges) if (e.line) e.line.setStyle(edgeStyle(e));
	}

	const NODE_STYLE = {
		town: { radius: 6, color: '#ffffff', fillColor: '#2563eb' },
		arrival: { radius: 4, color: '#f5f3ff', fillColor: '#a855f7' },
		spot: { radius: 3, color: '#1f2937', fillColor: '#a3e635' },
		edit: { radius: 5, color: '#083344', fillColor: '#22d3ee' },
	};

	function drawNodes() {
		G.nodes.clearLayers();
		for (const n of S.nodes.values()) {
			const st = NODE_STYLE[n.kind] || NODE_STYLE.spot;
			const m = L.circleMarker(ll(n.x, n.y), { renderer: R.nodes, weight: 1, fillOpacity: 0.95, bubblingMouseEvents: false, ...st });
			m.on('click', (ev) => pick(ev, () => selectNode(n)));
			G.nodes.addLayer(m);
		}
		setCount('nodes', S.nodes.size);
	}

	/** A click on a map object: in the drawing / A-B modes it is a click on the map there. */
	function pick(ev, select) {
		L.DomEvent.stop(ev);
		if (S.mode !== 'select' || (S.draft && S.draft.drawing)) {
			mapClick(ev.latlng);
			return;
		}
		if (S.draft) return;
		select();
	}

	// ------------------------------------------------------------------ other layers
	async function loadTps() {
		S.tps = await api('api/teleporters');
		G.tps.clearLayers();
		for (const t of S.tps) {
			const m = L.marker(ll(t.x, t.y), { icon: L.divIcon({ className: 'tpi' + (t.town ? ' town' : ''), html: '<i></i>', iconSize: null }), bubblingMouseEvents: false });
			m.bindTooltip(t.name + ' — ' + t.where, { className: 'lbl', direction: 'top', offset: [0, -6] });
			m.on('click', (ev) => pick(ev, () => selectTp(t)));
			G.tps.addLayer(m);
		}
		setCount('tps', S.tps.length);
	}

	async function loadZones() {
		S.zones = await api('api/zones');
		G.zones.clearLayers();
		for (const z of S.zones) {
			const color = z.aggro > 0.3 ? '#f87171' : '#60a5fa';
			G.zones.addLayer(L.circle(ll(z.x, z.y), { radius: Math.max(300, z.r), renderer: R.under, color, weight: 1, fillOpacity: 0.06, interactive: false }));
			const c = L.circleMarker(ll(z.x, z.y), { renderer: R.main, radius: 5, color: '#0b1220', weight: 1, fillColor: color, fillOpacity: 1, bubblingMouseEvents: false });
			c.bindTooltip(z.name + ' (' + z.min + '–' + z.max + ')', { className: 'lbl', direction: 'top' });
			c.on('click', (ev) => pick(ev, () => selectZone(z)));
			G.zones.addLayer(c);
		}
		setCount('zones', S.zones.length);
	}

	async function loadLearned() {
		S.learned = await api('api/learned');
		G.learned.clearLayers();
		G.traps.clearLayers();
		for (const r of S.learned.routes) {
			const parts = learnedParts(r);
			if (!parts.length) continue;
			const line = L.polyline(parts, { renderer: R.learned, color: '#4ade80', weight: 2, opacity: 0.75, bubblingMouseEvents: false });
			line.on('click', (ev) => pick(ev, () => selectLearned(r)));
			G.learned.addLayer(line);
		}
		for (const t of S.learned.traps) {
			const m = L.marker(ll(t[0], t[1]), { icon: L.divIcon({ className: 'trap', html: '✕', iconSize: null }), bubblingMouseEvents: false });
			m.on('click', (ev) => pick(ev, () => selectTrap(t)));
			G.traps.addLayer(m);
		}
		setCount('learned', S.learned.routes.length);
		setCount('traps', S.learned.traps.length);
	}

	/** A learned trail cut where it jumps (a teleport or a Scroll of Escape on the way): no straight lines across the map. */
	function learnedParts(r) {
		const parts = [];
		let cur = [];
		for (let i = 0; i + 1 < r.pts.length; i += 2) {
			const p = [r.pts[i], r.pts[i + 1]];
			const last = cur[cur.length - 1];
			if (last && Math.hypot(p[0] - last.lng, p[1] + last.lat) > 2500) {
				if (cur.length > 1) parts.push(cur);
				cur = [];
			}
			cur.push(ll(p[0], p[1]));
		}
		if (cur.length > 1) parts.push(cur);
		return parts;
	}

	async function loadProblems() {
		S.problems = (await api('api/problems')).problems || [];
		G.problems.clearLayers();
		for (const p of S.problems) {
			const m = L.marker(ll(p.x, p.y), { icon: L.divIcon({ className: 'prob', html: '!', iconSize: null }), bubblingMouseEvents: false });
			m.bindTooltip((p.bot || '?') + ' не дошёл: ' + (p.target || ''), { className: 'lbl', direction: 'top', offset: [0, -8] });
			m.on('click', (ev) => pick(ev, () => selectProblem(p)));
			G.problems.addLayer(m);
		}
		setCount('problems', S.problems.length);
	}

	// Core 07.12 (user quiz 07.12): traps and dead ends noted while the world was sick - the bots do not use them until confirmed.
	async function loadDisputed() {
		S.disputed = await api('api/disputed');
		G.disputed.clearLayers();
		const ids = new Set();
		for (const t of S.disputed.traps) {
			ids.add(t.id);
			const m = L.marker(ll(t.x, t.y), { icon: L.divIcon({ className: 'trap disputed', html: '✕', iconSize: null }), bubblingMouseEvents: false });
			m.bindTooltip('Спорная ловушка #' + t.id + ' (' + t.why + ', x' + t.n + ')', { className: 'lbl', direction: 'top', offset: [0, -8] });
			m.on('click', (ev) => pick(ev, () => selectDisputed(t)));
			G.disputed.addLayer(m);
		}
		for (const p of S.disputed.problems) {
			ids.add(p.id);
			const m = L.marker(ll(p.x, p.y), { icon: L.divIcon({ className: 'prob disputed', html: '?', iconSize: null }), bubblingMouseEvents: false });
			m.bindTooltip('Спорный тупик #' + p.id + ': ' + (p.bot || '?') + ' - ' + (p.target || ''), { className: 'lbl', direction: 'top', offset: [0, -8] });
			m.on('click', (ev) => pick(ev, () => selectDisputed(p)));
			G.disputed.addLayer(m);
		}
		for (const id of [...S.dispSel]) if (!ids.has(id)) S.dispSel.delete(id);
		setCount('disputed', S.disputed.traps.length + S.disputed.problems.length);
		renderDisputed();
	}

	function disputedAll() {
		return [...S.disputed.traps, ...S.disputed.problems];
	}

	function renderDisputed() {
		const box = $('#dispList');
		if (!box) return;
		const sick = S.disputed.sick || {};
		$('#dispState').textContent = sick.now ? 'Мир: БОЛЕН (' + sick.why + ', с ' + when(sick.since) + ') - новые ловушки и тупики пишутся спорными' : 'Мир: здоров - новые ловушки и тупики сразу настоящие';
		$('#dispState').classList.toggle('err', !!sick.now);
		$('#dispDropped').textContent = S.disputed.dropped > 0 ? 'Не записано (список полон): ' + S.disputed.dropped : '';
		const all = disputedAll();
		if (!all.length) {
			box.replaceChildren(h('div', { class: 'item' }, h('div', { class: 's' }, 'Спорных записей нет.')));
			return;
		}
		box.replaceChildren(...all.map((d) => {
			const cb = h('input', { type: 'checkbox', checked: S.dispSel.has(d.id) });
			cb.addEventListener('change', () => {
				if (cb.checked) S.dispSel.add(d.id);
				else S.dispSel.delete(d.id);
			});
			const trap = d.target === undefined;
			const title = (trap ? 'Ловушка #' : 'Тупик #') + d.id + ' - ' + (d.bot || '?') + (trap ? '' : ': ' + (d.target || ''));
			const sub = d.x + ', ' + d.y + ', ' + d.z + ' - ' + d.why + ', x' + d.n + ' - ' + when(d.time);
			const row = h('div', { class: 'item' }, h('label', { class: 'chk' }, cb, h('span', { class: 't' }, title)), h('div', { class: 's' }, sub));
			row.addEventListener('click', (ev) => {
				if (ev.target === cb || ev.target.tagName === 'LABEL' || ev.target.parentNode.tagName === 'LABEL') return;
				map.setView(ll(d.x, d.y), Math.max(map.getZoom(), -2));
				selectDisputed(d);
			});
			return row;
		}));
	}

	async function disputedAct(action, ids) {
		if (!ids.length) throw new Error('Ничего не выбрано');
		const r = await api('api/disputed/' + action, { ids });
		if (action === 'confirm') toast('Подтверждено ' + r.confirmed + (r.skipped ? ', уже настоящих ' + r.skipped : '') + (r.missing.length ? ', не найдено ' + r.missing.length : ''));
		else toast('Удалено ' + r.deleted + (r.missing.length ? ', не найдено ' + r.missing.length : ''));
		for (const id of ids) S.dispSel.delete(id);
		closeCard();
		await loadDisputed();
		if (action === 'confirm') await Promise.all([loadLearned(), loadProblems(), loadGraph()]);
	}

	function selectDisputed(d) {
		closeCard();
		S.sel = { kind: 'disputed', d };
		const trap = d.target === undefined;
		if (!trap) {
			const walked = (d.path || []).map((q) => ll(q[0], q[1]));
			if (walked.length > 1) highlight(walked, '#38bdf8', 3);
		}
		card((trap ? 'Спорная ловушка #' : 'Спорный тупик #') + d.id, [
			['bot', d.bot],
			trap ? null : ['target', d.target],
			['where', d.x + ', ' + d.y + ', ' + d.z],
			['why disputed', d.why],
			['times', d.n],
			['first', when(d.time)],
			d.last ? ['last', when(d.last)] : null,
		], [
			btn('Подтвердить', () => disputedAct('confirm', [d.id]), 'primary'),
			btn('Удалить', () => disputedAct('delete', [d.id]), '', 'Удалить?'),
			...gmButtons([['GM here', d.x, d.y, d.z]]),
		]);
	}

	async function loadDoors() {
		S.doors = await api('api/doors');
		G.doors.clearLayers();
		for (const d of S.doors) {
			const m = L.circleMarker(ll(d.x, d.y), { renderer: R.nodes, radius: 4, weight: 1, color: '#000', fillColor: d.open ? '#4ade80' : '#ef4444', fillOpacity: 1, bubblingMouseEvents: false });
			m.on('click', (ev) => pick(ev, () => selectDoor(d)));
			G.doors.addLayer(m);
		}
		setCount('doors', S.doors.length);
	}

	async function loadEdits() {
		S.edits = (await api('api/edits')).edits;
		$('#editCount').textContent = S.edits.length || '';
		G.edits.clearLayers();
		for (const e of S.edits) {
			if (e.type !== 'block' || e.pts.length < 2) continue;
			const a = e.pts[0];
			const b = e.pts[e.pts.length - 1];
			const line = L.polyline([ll(a[0], a[1]), ll(b[0], b[1])], { renderer: R.main, color: '#ef4444', weight: 3, dashArray: '4 6', bubblingMouseEvents: false });
			line.bindTooltip('закрыто правкой: ' + (e.note || e.id), { className: 'lbl', sticky: true });
			line.on('click', (ev) => pick(ev, () => showEdit(e)));
			G.edits.addLayer(line);
		}
		setCount('edits', S.edits.filter((e) => e.type === 'block').length);
		renderEditList();
	}

	// ------------------------------------------------------------------ the card
	function card(title, rows, buttons, extra) {
		const el = $('#card');
		el.innerHTML = '';
		el.append(h('button', { class: 'x', title: 'Закрыть (Esc)', onclick: closeCard }, '×'));
		el.append(h('h3', {}, title));
		if (rows && rows.length) {
			el.append(h('table', {}, rows.filter(Boolean).map((r) => h('tr', {}, h('td', {}, r[0]), h('td', {}, r[1])))));
		}
		if (extra) el.append(extra);
		if (buttons && buttons.length) el.append(h('div', { class: 'btns' }, buttons.filter(Boolean)));
		el.classList.remove('hidden');
	}

	function closeCard() {
		$('#card').classList.add('hidden');
		G.sel.clearLayers();
		S.sel = null;
	}

	function gmButtons(points) {
		return points.map(([label, x, y, z]) => btn(label, () => gmTo(x, y, z)));
	}

	async function gmTo(x, y, z) {
		const r = await api('api/gm/teleport', { at: z === undefined || z === null ? [x, y] : [x, y, z], name: $('#gmSel').value });
		if (!r.ok) throw new Error(r.why === 'no GM in the game' ? 'В игре нет GM-персонажа (зайдите GM и обновите список)' : r.why);
		toast('GM ' + r.gm + ' → ' + x + ', ' + y + ', ' + r.z);
	}

	function highlight(latlngs, color, weight) {
		G.sel.addLayer(L.polyline(latlngs, { renderer: R.sel, color: color || '#ffffff', weight: weight || 6, opacity: 0.55, interactive: false }));
	}

	function editOfEdge(e) {
		const a = S.nodes.get(e.a);
		const b = S.nodes.get(e.b);
		if (!a || !b) return null;
		const near = (n, p) => Math.hypot(n.x - p[0], n.y - p[1]) <= 650;
		return S.edits.find((x) => x.type !== 'block' && x.pts.length > 1 && ((near(a, x.pts[0]) && near(b, x.pts[x.pts.length - 1])) || (near(b, x.pts[0]) && near(a, x.pts[x.pts.length - 1])))) || null;
	}

	function selectEdge(e) {
		closeCard();
		S.sel = { kind: 'edge', e };
		const a = S.nodes.get(e.a);
		const b = S.nodes.get(e.b);
		const xy = edgeXY(e);
		highlight(xy.map((p) => ll(p[0], p[1])));
		const mid = xy[Math.floor(xy.length / 2)];
		const flags = [];
		if (e.flags & 1) flags.push('проходит через ловушку — боты её избегают');
		if (e.flags & 2) flags.push('сделана правкой');
		if (e.flags & 4) flags.push('в одну сторону (' + (a ? a.id : '?') + ' → ' + (b ? b.id : '?') + ')');
		const edit = e.flags & 2 ? editOfEdge(e) : null;
		const out = h('div', { class: 'out muted' });
		card('Дорога', [
			['от', '#' + e.a + ' ' + nodeLabel(a) + ' · ' + (KIND_RU[a && a.kind] || '')],
			['до', '#' + e.b + ' ' + nodeLabel(b) + ' · ' + (KIND_RU[b && b.kind] || '')],
			['длина', fmt(e.len) + ' (' + xy.length + ' точек)'],
			['опасность', e.danger > 0 ? 'агрессивные мобы до ' + e.danger + ' ур.' : 'агрессивных мобов нет'],
			flags.length ? ['особое', flags.join('; ')] : null,
			edit ? ['правка', (edit.note || edit.id) + ' · ' + edit.time] : null,
		], [
			btn('Перерисовать', () => startReshape(e), 'primary'),
			btn('Проверить по геодате', () => checkEdge(e, out)),
			btn('Закрыть дорогу', () => blockEdge(e), '', 'Точно закрыть?'),
			edit ? btn('Удалить правку', () => deleteEdit(edit), '', 'Удалить?') : null,
			...gmButtons([['GM к началу', a.x, a.y, a.z], ['GM к середине', mid[0], mid[1], mid[2]], ['GM к концу', b.x, b.y, b.z]]),
		], out);
	}

	async function checkEdge(e, out) {
		const a = S.nodes.get(e.a);
		const b = S.nodes.get(e.b);
		const pts = edgeXY(e).map((p) => [p[0], p[1], p[2]]);
		out.textContent = 'проверяю…';
		const r = await api('api/check', { pts });
		drawCheck(G.sel, r);
		out.textContent = checkText(r) + (r.bad ? ' «Перерисовать» → «Исправить по геодате».' : '');
	}

	/** Words for a check: how many stretches the core walks straight, round (its own path search) and not at all. */
	function checkText(r) {
		const n = r.segs.length;
		const straight = n - r.bad - r.core;
		if (r.bad === 0 && r.core === 0) return 'Все ' + n + ' отрезков бот пройдёт прямо (зелёные).';
		let t = 'Из ' + n + ' отрезков: прямо ' + straight;
		if (r.core) t += ', с обходом поиском пути ядра ' + r.core + ' (жёлтые — обычно ступеньки и склоны, проходят)';
		if (r.bad) t += ', непроходимо ' + r.bad + ' (красные; красная точка — где бот упрётся)';
		return t + '.';
	}

	const SEG_COLOR = { ok: '#4ade80', core: '#facc15', bad: '#ef4444' };

	function drawCheck(group, r) {
		for (let i = 0; i < r.segs.length; i++) {
			const a = r.pts[i];
			const b = r.pts[i + 1];
			group.addLayer(L.polyline([ll(a[0], a[1]), ll(b[0], b[1])], { renderer: R.draft, color: SEG_COLOR[r.segs[i].s] || '#ef4444', weight: 4, opacity: 0.95, interactive: false }));
			if (r.segs[i].s === 'bad' && r.segs[i].bad) {
				group.addLayer(L.circleMarker(ll(r.segs[i].bad[0], r.segs[i].bad[1]), { renderer: R.draft, radius: 7, color: '#fff', weight: 2, fillColor: '#ef4444', fillOpacity: 1, interactive: false }));
			}
		}
	}

	async function blockEdge(e) {
		const a = S.nodes.get(e.a);
		const b = S.nodes.get(e.b);
		const r = await api('api/edits/add', { type: 'block', pts: [[a.x, a.y, a.z], [b.x, b.y, b.z]], note: nodeLabel(a) + ' — ' + nodeLabel(b) });
		if (!r.ok) throw new Error(r.why);
		toast('Дорога закрыта: ' + r.edit.result);
		closeCard();
		await afterEdit(r);
	}

	async function afterEdit(r) {
		if (r && r.graph) {
			S.meta.graph = r.graph;
			$('#graphInfo').textContent = r.graph;
		}
		await Promise.all([loadGraph(), loadEdits()]);
	}

	function selectNode(n) {
		closeCard();
		S.sel = { kind: 'node', n };
		G.sel.addLayer(L.circleMarker(ll(n.x, n.y), { renderer: R.sel, radius: 12, color: '#fff', weight: 2, fill: false, interactive: false }));
		let roads = 0;
		for (const e of S.edges) if (e.a === n.id || e.b === n.id) roads++;
		card('Узел #' + n.id, [
			['что', KIND_RU[n.kind] || n.kind],
			['имя', nodeLabel(n)],
			['где', n.x + ', ' + n.y + ', ' + n.z],
			['дорог', roads],
		], [
			btn('Новая дорога отсюда', () => startDraw([n.x, n.y, n.z]), 'primary'),
			btn('A отсюда', () => setAB('a', n.x, n.y, n.z)),
			btn('B сюда', () => setAB('b', n.x, n.y, n.z)),
			...gmButtons([['GM сюда', n.x, n.y, n.z]]),
		]);
	}

	function selectTp(t) {
		closeCard();
		S.sel = { kind: 'tp', t };
		for (const d of t.dests) {
			G.sel.addLayer(L.polyline([ll(t.x, t.y), ll(d.x, d.y)], { renderer: R.sel, color: '#a855f7', weight: 2, dashArray: '6 6', opacity: 0.8, interactive: false }));
			G.sel.addLayer(L.circleMarker(ll(d.x, d.y), { renderer: R.sel, radius: 4, color: '#f5f3ff', weight: 1, fillColor: '#a855f7', fillOpacity: 1, interactive: false }));
		}
		const list = h('div', { class: 'dests' }, t.dests.map((d) => h('div', { title: 'Показать на карте', onclick: () => map.setView(ll(d.x, d.y), Math.max(map.getZoom(), -2)) }, d.label + (d.fee > 0 ? ' — ' + fmt(d.fee) + ' а.' : ' — бесплатно'))));
		card(t.name, [
			['где', t.where],
			['NPC', t.npc],
			['коорд.', t.x + ', ' + t.y + ', ' + t.z],
			['направлений', t.dests.length],
		], [...gmButtons([['GM к нему', t.x, t.y, t.z]]), btn('A отсюда', () => setAB('a', t.x, t.y, t.z))], list);
	}

	function selectZone(z) {
		closeCard();
		S.sel = { kind: 'zone', z };
		for (const s of z.spots) G.sel.addLayer(L.circleMarker(ll(s[0], s[1]), { renderer: R.sel, radius: 3 + Math.min(6, s[2] / 3), color: '#fff', weight: 1, fillColor: '#60a5fa', fillOpacity: 0.9, interactive: false }));
		card(z.name, [
			['уровни', z.min + '–' + z.max + ' (медиана ' + z.med + ')'],
			['агрессивных', Math.round(z.aggro * 100) + '%'],
			['центр', z.x + ', ' + z.y],
			['точек спавна', z.spots.length],
		], [...gmButtons([['GM в центр', z.x, z.y]]), btn('B сюда', () => setAB('b', z.x, z.y))]);
	}

	function selectDoor(d) {
		closeCard();
		S.sel = { kind: 'door', d };
		card('Дверь ' + d.id, [
			['имя', d.name],
			['сейчас', d.open ? 'открыта' : 'закрыта'],
			d.hall ? ['', 'дверь кланхолла'] : null,
			['коорд.', d.x + ', ' + d.y + ', ' + d.z],
		], gmButtons([['GM к двери', d.x, d.y, d.z]]));
	}

	function when(t) {
		if (!t) return '?';
		const ms = typeof t === 'number' ? (t > 1e12 ? t : t * 1000) : Date.parse(t);
		return isNaN(ms) ? String(t) : new Date(ms).toLocaleString('ru-RU');
	}

	function selectLearned(r) {
		closeCard();
		S.sel = { kind: 'learned', r };
		const pts = [];
		for (let i = 0; i + 1 < r.pts.length; i += 2) pts.push([r.pts[i], r.pts[i + 1]]);
		for (const part of learnedParts(r)) highlight(part, '#bbf7d0');
		card('Выученный путь', [
			['куда', r.to + (r.npc ? ' (NPC ' + r.npc + ')' : '')],
			['кто показал', r.by],
			['как', r.how],
			['когда', when(r.time)],
			['точек', pts.length],
		], [
			btn('Удалить путь', async () => {
				const x = await api('api/learned/delete', { i: r.i, time: r.time });
				if (!x.ok) throw new Error(x.why || 'не удалось');
				toast('Путь удалён');
				closeCard();
				await loadLearned();
			}, '', 'Удалить?'),
			...gmButtons([['GM к началу', pts[0][0], pts[0][1]], ['GM к концу', r.end[0], r.end[1], r.end[2]]]),
		]);
	}

	function selectTrap(t) {
		closeCard();
		S.sel = { kind: 'trap', t };
		card('Ловушка', [
			['где', t[0] + ', ' + t[1] + ', ' + t[2]],
			['что это', 'бот здесь застрял и не выбрался; дороги рядом помечены и обходятся'],
		], [
			// Core 07.12 (user quiz 07.12): a false trap (a sick world) is deleted; the server builds the road graph again.
			btn('Удалить ловушку', async () => {
				const x = await api('api/traps/delete', { x: t[0], y: t[1], z: t[2] });
				if (!x.deleted) throw new Error('Ловушка уже удалена');
				toast('Ловушка удалена');
				closeCard();
				await Promise.all([loadLearned(), loadGraph()]);
			}, '', 'Удалить ловушку?'),
			...gmButtons([['GM сюда', t[0], t[1], t[2]]]),
		]);
	}

	function selectProblem(p) {
		closeCard();
		S.sel = { kind: 'problem', p };
		const walked = (p.path || []).map((q) => ll(q[0], q[1]));
		if (walked.length > 1) highlight(walked, '#f59e0b', 3);
		for (const s of p.stuck || []) G.sel.addLayer(L.circleMarker(ll(s[0], s[1]), { renderer: R.sel, radius: 5, color: '#000', weight: 1, fillColor: '#ef4444', fillOpacity: 1, interactive: false }));
		const from = p.from || [p.x, p.y, p.z];
		G.sel.addLayer(L.circleMarker(ll(from[0], from[1]), { renderer: R.sel, radius: 6, color: '#fff', weight: 2, fillColor: '#0ea5e9', fillOpacity: 1, interactive: false }));
		const st = (p.stuck || [])[0];
		card('Тупик: ' + (p.bot || '?'), [
			['цель', p.target],
			['где цель', p.x + ', ' + p.y + ', ' + p.z],
			['шёл', p.minutes + ' мин, ' + (p.path || []).length + ' точек (оранжевый след)'],
			['застревал', (p.stuck || []).length + ' раз (красные точки)'],
			['когда', when(p.time)],
		], [
			btn('Как пойдёт бот (A → B)', async () => {
				setAB('a', from[0], from[1], from[2]);
				setAB('b', p.x, p.y, p.z);
				await planAB();
			}, 'primary'),
			btn('Удалить отчёт', async () => {
				const x = await api('api/problems/delete', { time: p.time, x: p.x, y: p.y });
				if (!x.ok) throw new Error('отчёт уже удалён');
				toast('Отчёт удалён');
				closeCard();
				await loadProblems();
			}, '', 'Удалить?'),
			...gmButtons([['GM к цели', p.x, p.y, p.z]]),
			st ? btn('GM где застрял', () => gmTo(st[0], st[1], st[2])) : null,
		]);
	}

	async function pointCard(x, y) {
		closeCard();
		S.sel = { kind: 'point' };
		G.sel.addLayer(L.circleMarker(ll(x, y), { renderer: R.sel, radius: 6, color: '#fff', weight: 2, fillColor: '#0ea5e9', fillOpacity: 1, interactive: false }));
		let r = { z: null, geo: false, area: '' };
		try {
			r = await api('api/height?x=' + x + '&y=' + y);
		} catch (e) {
			toast(e.message, true);
		}
		card('Точка', [
			['x, y', x + ', ' + y],
			['z', r.geo ? r.z + ' (верхний слой геодаты)' : 'нет геодаты'],
			['район', r.area],
		], [
			btn('Новая дорога отсюда', () => startDraw([x, y, r.geo ? r.z : null]), 'primary'),
			btn('A отсюда', () => setAB('a', x, y, r.geo ? r.z : null)),
			btn('B сюда', () => setAB('b', x, y, r.geo ? r.z : null)),
			btn('Копировать', () => navigator.clipboard.writeText(x + ', ' + y + (r.geo ? ', ' + r.z : '')).then(() => toast('Скопировано'))),
			...gmButtons([['GM сюда', x, y, r.geo ? r.z : null]]),
		]);
	}

	// ------------------------------------------------------------------ edits list
	function renderEditList() {
		const box = $('#editList');
		box.innerHTML = '';
		if (!S.edits.length) {
			box.append(h('div', { class: 'muted' }, 'Правок пока нет. Выберите дорогу на карте или режим «Новая дорога».'));
			return;
		}
		for (const e of [...S.edits].reverse()) {
			box.append(h('div', { class: 'item' },
				h('div', { class: 't clickable', onclick: () => showEdit(e) }, EDIT_RU[e.type] || e.type, e.oneway ? ' (в одну сторону)' : ''),
				e.note ? h('div', {}, e.note) : null,
				h('div', { class: 's' }, e.time + ' · ' + e.pts.length + ' точек'),
				h('div', { class: 's' }, e.result || 'не применена (перезагрузите граф)'),
				h('div', { class: 'btns' }, btn('Показать', () => showEdit(e)), btn('Удалить', () => deleteEdit(e), '', 'Точно удалить?'))));
		}
	}

	function showEdit(e) {
		closeCard();
		S.sel = { kind: 'edit', e };
		const pts = e.pts.map((p) => ll(p[0], p[1]));
		highlight(pts, e.type === 'block' ? '#ef4444' : '#22d3ee', 6);
		if (pts.length) map.fitBounds(L.latLngBounds(pts).pad(0.4), { maxZoom: 0 });
		card(EDIT_RU[e.type] || e.type, [
			['заметка', e.note || '—'],
			['когда', e.time],
			['точек', e.pts.length + (e.oneway ? ', в одну сторону' : '')],
			['результат', e.result || '—'],
		], [btn('Удалить правку', () => deleteEdit(e), '', 'Точно удалить?'), ...gmButtons([['GM к началу', ...e.pts[0]]])]);
	}

	async function deleteEdit(e) {
		const r = await api('api/edits/delete', { id: e.id });
		if (!r.ok) throw new Error(r.why);
		toast('Правка удалена, граф пересобран');
		closeCard();
		await afterEdit(null);
		S.meta = await api('api/meta');
		$('#graphInfo').textContent = S.meta.graph;
	}

	// ------------------------------------------------------------------ the draft (a new or redrawn road)
	function startDraw(first) {
		cancelDraft();
		closeCard();
		S.draft = { type: 'road', pts: first ? [first] : [], drawing: true, lockEnds: false, oneway: false, note: '', check: null, msg: '', force: false };
		setMode('draw', true);
		drawDraft();
	}

	function startReshape(e) {
		cancelDraft();
		const a = S.nodes.get(e.a);
		const b = S.nodes.get(e.b);
		const pts = edgeXY(e).map((p) => [p[0], p[1], p[2]]);
		closeCard();
		S.draft = { type: 'reshape', pts, drawing: false, lockEnds: true, oneway: !!(e.flags & 4), note: nodeLabel(a) + ' — ' + nodeLabel(b), check: null, msg: 'Тяните точки; клик по точке на середине отрезка — новая точка; правый клик — удалить точку.', force: false, edge: e };
		if (e.line) e.line.setStyle({ opacity: 0.25 });
		drawDraft();
	}

	function cancelDraft() {
		if (S.draft && S.draft.edge && S.draft.edge.line) S.draft.edge.line.setStyle(edgeStyle(S.draft.edge));
		S.draft = null;
		G.draft.clearLayers();
		$('#draftBar').classList.add('hidden');
		if (S.mode === 'draw') setMode('select', true);
	}

	function addDraftPoint(x, y) {
		const d = S.draft;
		const near = nearestNode(x, y, null, 12 * upp());
		const p = near ? [near.x, near.y, near.z] : [x, y, null];
		const last = d.pts[d.pts.length - 1];
		if (last && dist(last, p) < 3 * upp()) return; // the second click of a double click
		d.pts.push(p);
		d.check = null;
		d.force = false;
		drawDraft();
	}

	function finishDrawing() {
		const d = S.draft;
		if (!d) return;
		if (d.pts.length < 2) {
			toast('Нужно хотя бы 2 точки', true);
			return;
		}
		d.drawing = false;
		setMode('select', true);
		drawDraft();
		checkDraft().catch((e) => toast(e.message, true));
	}

	function draftLength(d) {
		let len = 0;
		for (let i = 1; i < d.pts.length; i++) len += dist(d.pts[i - 1], d.pts[i]);
		return len;
	}

	function endInfo(d) {
		if (d.type !== 'road' || d.pts.length < 2) return '';
		const say = (p, word) => {
			const n = nearestNode(p[0], p[1], p[2], S.meta.snap);
			return word + (n ? ': присоединится к узлу #' + n.id + ' ' + nodeLabel(n) : ': станет новым узлом');
		};
		return say(d.pts[0], 'Начало') + '\n' + say(d.pts[d.pts.length - 1], 'Конец');
	}

	function drawDraft() {
		const d = S.draft;
		G.draft.clearLayers();
		if (!d) return;
		const lls = d.pts.map((p) => ll(p[0], p[1]));
		if (d.check && d.check.segs.length === d.pts.length - 1) drawCheck(G.draft, d.check);
		else if (lls.length > 1) G.draft.addLayer(L.polyline(lls, { renderer: R.draft, color: '#ffffff', weight: 3, dashArray: '8 6', opacity: 0.95, interactive: false }));
		if (d.type === 'road') {
			for (const p of [d.pts[0], d.pts[d.pts.length - 1]]) {
				if (!p) continue;
				const n = nearestNode(p[0], p[1], p[2], S.meta.snap);
				if (n) G.draft.addLayer(L.circle(ll(n.x, n.y), { radius: S.meta.snap, renderer: R.draft, color: '#22d3ee', weight: 1, dashArray: '3 4', fill: false, interactive: false }));
			}
		}
		const showMid = !d.drawing && map.getZoom() >= -3;
		d.pts.forEach((p, i) => {
			const end = i === 0 || i === d.pts.length - 1;
			const locked = d.lockEnds && end;
			const m = L.marker(lls[i], { icon: L.divIcon({ className: 'vx' + (end ? ' end' : ''), iconSize: null }), draggable: !locked, zIndexOffset: 1000, keyboard: false });
			m.bindTooltip(locked ? 'конец привязан к узлу' : 'тяните; правый клик — удалить', { className: 'lbl', direction: 'top', offset: [0, -8] });
			m.on('dragend', () => {
				const q = toXY(m.getLatLng());
				d.pts[i] = [q[0], q[1], null];
				d.check = null;
				d.force = false;
				drawDraft();
			});
			m.on('contextmenu', (ev) => {
				L.DomEvent.stop(ev);
				if (locked || d.pts.length <= 2) return;
				d.pts.splice(i, 1);
				d.check = null;
				drawDraft();
			});
			G.draft.addLayer(m);
		});
		if (showMid) {
			for (let i = 0; i + 1 < d.pts.length; i++) {
				const a = d.pts[i];
				const b = d.pts[i + 1];
				if (dist(a, b) < 40 * upp()) continue;
				const m = L.marker(ll((a[0] + b[0]) / 2, (a[1] + b[1]) / 2), { icon: L.divIcon({ className: 'vx mid', iconSize: null }), draggable: true, keyboard: false });
				const insert = (q) => {
					d.pts.splice(i + 1, 0, [q[0], q[1], null]);
					d.check = null;
					drawDraft();
				};
				m.on('click', (ev) => {
					L.DomEvent.stop(ev);
					insert([Math.round((a[0] + b[0]) / 2), Math.round((a[1] + b[1]) / 2)]);
				});
				m.on('dragend', () => insert(toXY(m.getLatLng())));
				G.draft.addLayer(m);
			}
		}
		renderDraftBar();
	}

	function renderDraftBar() {
		const d = S.draft;
		const bar = $('#draftBar');
		bar.innerHTML = '';
		if (!d) {
			bar.classList.add('hidden');
			return;
		}
		const title = d.type === 'road' ? 'Новая дорога' : 'Перерисовка дороги';
		const oneway = h('input', { type: 'checkbox', checked: d.oneway });
		oneway.addEventListener('change', () => (d.oneway = oneway.checked));
		const note = h('input', { type: 'text', value: d.note, placeholder: 'заметка (что это за дорога)' });
		note.addEventListener('input', () => (d.note = note.value));
		const checked = d.check ? (d.check.bad === 0 ? 'проходима ✓' + (d.check.core ? ' (обходов ядром ' + d.check.core + ')' : '') : 'непроходимых отрезков: ' + d.check.bad) : 'не проверена';
		bar.append(h('div', { class: 'row1' },
			h('b', {}, title),
			h('span', { class: 'muted' }, d.pts.length + ' точ., ' + fmt(draftLength(d)) + ' · ' + checked),
			h('label', { class: 'chk', title: 'Только в сторону рисования (спрыгнуть с уступа)' }, oneway, 'в одну сторону'),
			note));
		bar.append(h('div', { class: 'row1' },
			d.drawing ? btn('Готово (Enter)', async () => finishDrawing(), 'primary') : null,
			d.drawing && d.pts.length ? btn('Убрать последнюю', async () => {
				d.pts.pop();
				d.check = null;
				drawDraft();
			}) : null,
			!d.drawing ? btn('Проверить', () => checkDraft()) : null,
			!d.drawing ? btn('Исправить по геодате', () => fixBad()) : null,
			!d.drawing && d.pts.length >= 2 && dist(d.pts[0], d.pts[d.pts.length - 1]) <= 14000 ? btn('Проложить целиком по геодате', () => fixWhole()) : null,
			!d.drawing ? btn(d.force ? 'Сохранить всё равно' : 'Сохранить', () => saveDraft(), d.force ? 'danger' : 'primary') : null,
			btn('Отмена (Esc)', async () => cancelDraft())));
		const msg = [d.msg, endInfo(d)].filter(Boolean).join('\n');
		if (msg) bar.append(h('div', { class: 'msg' }, msg));
		if (d.drawing && d.pts.length === 0) bar.append(h('div', { class: 'msg' }, 'Кликайте по карте точки дороги по порядку. Клик рядом с узлом цепляет к узлу.'));
		bar.classList.remove('hidden');
	}

	async function checkDraft() {
		const d = S.draft;
		if (!d || d.pts.length < 2) return;
		d.msg = 'проверяю…';
		renderDraftBar();
		const r = await api('api/check', { pts: d.pts });
		if (S.draft !== d) return;
		d.pts = r.pts;
		d.check = r;
		d.msg = checkText(r) + (r.bad ? ' «Исправить по геодате» проложит красные обходом.' : '');
		drawDraft();
	}

	/** Replaces every bad stretch by a path of the geodata search between its ends. */
	async function fixBad() {
		const d = S.draft;
		if (!d.check) await checkDraft();
		if (!d.check || d.check.bad === 0) return;
		const out = [d.pts[0]];
		let fixed = 0;
		const failed = [];
		for (let i = 0; i + 1 < d.pts.length; i++) {
			const a = d.pts[i];
			const b = d.pts[i + 1];
			if (d.check.segs[i].s === 'bad') {
				d.msg = 'ищу путь по геодате: отрезок ' + (i + 1) + '…';
				renderDraftBar();
				const r = await api('api/fix', { a, b });
				if (r.ok) {
					for (const p of r.pts) if (dist(p, a) > 40 && dist(p, b) > 40) out.push(p);
					fixed++;
				} else {
					failed.push((i + 1) + ': ' + r.why);
				}
			}
			out.push(b);
		}
		if (S.draft !== d) return;
		d.pts = out;
		d.check = null;
		await checkDraft();
		d.msg = 'Исправлено отрезков: ' + fixed + (failed.length ? '. Не нашёл пути: ' + failed.join('; ') + ' — поставьте точку в обход сами.' : '') + '\n' + d.msg;
		renderDraftBar();
	}

	async function fixWhole() {
		const d = S.draft;
		if (d.pts.some((p) => p[2] === null)) await checkDraft();
		const a = d.pts[0];
		const b = d.pts[d.pts.length - 1];
		d.msg = 'ищу путь по геодате…';
		renderDraftBar();
		const r = await api('api/fix', { a, b });
		if (!r.ok) {
			d.msg = 'Не нашёл: ' + r.why;
			renderDraftBar();
			return;
		}
		const mid = r.pts.filter((p) => dist(p, a) > 40 && dist(p, b) > 40);
		d.pts = [a, ...mid, b];
		d.check = null;
		await checkDraft();
	}

	async function saveDraft() {
		const d = S.draft;
		if (d.pts.length < 2) throw new Error('Нужно хотя бы 2 точки');
		if (!d.check) await checkDraft();
		if (d.check && d.check.bad > 0 && !d.force) {
			d.force = true;
			d.msg = 'Есть непроходимые отрезки (' + d.check.bad + '): боты на них застрянут. Исправьте или нажмите «Сохранить всё равно».';
			renderDraftBar();
			return;
		}
		const r = await api('api/edits/add', { type: d.type, pts: d.pts, oneway: d.oneway, note: d.note });
		if (!r.ok) throw new Error(r.why);
		toast('Сохранено: ' + r.edit.result);
		cancelDraft();
		await afterEdit(r);
	}

	// ------------------------------------------------------------------ A -> B
	const AB = { a: null, b: null, ma: null, mb: null };

	function setAB(which, x, y, z) {
		AB[which] = [x, y, z === undefined ? null : z];
		$(which === 'a' ? '#abA' : '#abB').value = x + ', ' + y + (z !== undefined && z !== null ? ', ' + z : '');
		drawABMarkers();
	}

	function drawABMarkers() {
		for (const k of ['a', 'b']) {
			const mk = 'm' + k;
			if (AB[mk]) {
				G.plan.removeLayer(AB[mk]);
				AB[mk] = null;
			}
			if (!AB[k]) continue;
			const m = L.marker(ll(AB[k][0], AB[k][1]), { draggable: true, title: k.toUpperCase() });
			m.bindTooltip(k.toUpperCase(), { permanent: true, className: 'lbl', direction: 'right', offset: [8, -20] });
			m.on('dragend', () => {
				const q = toXY(m.getLatLng());
				setAB(k, q[0], q[1], null);
				if (AB.a && AB.b) planAB().catch((e) => toast(e.message, true));
			});
			AB[mk] = m;
			G.plan.addLayer(m);
		}
	}

	async function planAB() {
		const a = parseXY($('#abA').value);
		const b = parseXY($('#abB').value);
		if (!a || !b) throw new Error('Задайте A и B (x, y)');
		AB.a = [a[0], a[1], a[2] === undefined ? null : a[2]];
		AB.b = [b[0], b[1], b[2] === undefined ? null : b[2]];
		const level = Number($('#abLevel').value) || 20;
		const adena = Number($('#abAdena').value) || 0;
		$('#abOut').textContent = 'считаю…';
		const r = await api('api/plan', { a: AB.a, b: AB.b, level, adena });
		G.plan.clearLayers();
		AB.ma = AB.mb = null;
		const all = [];
		for (const part of r.parts || []) {
			if (part.kind === 'walk') {
				const pts = [];
				for (let i = 0; i + 1 < part.pts.length; i += 2) pts.push(ll(part.pts[i], part.pts[i + 1]));
				all.push(...pts);
				G.plan.addLayer(L.polyline(pts, { renderer: R.plan, color: '#60a5fa', weight: 5, opacity: 0.85, interactive: false }));
			} else {
				const p = [ll(part.from[0], part.from[1]), ll(part.to[0], part.to[1])];
				all.push(...p);
				G.plan.addLayer(L.polyline(p, { renderer: R.plan, color: '#c084fc', weight: 3, dashArray: '10 8', opacity: 0.95, interactive: false }));
				const tip = L.marker(ll((part.from[0] + part.to[0]) / 2, (part.from[1] + part.to[1]) / 2), { icon: L.divIcon({ className: 'tpi', html: '<i></i>', iconSize: null }), interactive: true });
				tip.bindTooltip(part.label, { className: 'lbl', direction: 'top', permanent: false });
				G.plan.addLayer(tip);
			}
		}
		drawABMarkers();
		$('#abOut').textContent = (r.ok ? '' : 'Пути нет. ') + r.describe + (r.ok ? '\nцена пути ' + fmt(r.cost) + ', адены за телепорты ' + fmt(r.fee) : '');
		if (all.length) map.fitBounds(L.latLngBounds(all).pad(0.15));
	}

	// ------------------------------------------------------------------ NPC search
	async function findNpc() {
		const q = $('#npcQ').value.trim();
		if (!q) return;
		const list = await api('api/npcs?q=' + encodeURIComponent(q));
		G.npcs.clearLayers();
		const box = $('#npcOut');
		box.innerHTML = '';
		box.append(h('div', { class: 'muted' }, 'Найдено: ' + list.length + (list.length >= 300 ? ' (первые 300)' : '')));
		for (const n of list) {
			const m = L.circleMarker(ll(n.x, n.y), { renderer: R.bots, radius: 5, color: '#000', weight: 1, fillColor: n.monster ? '#fb7185' : '#f9a8d4', fillOpacity: 1, bubblingMouseEvents: false });
			m.bindTooltip(n.name + (n.title ? ' «' + n.title + '»' : ''), { className: 'lbl', direction: 'top' });
			m.on('click', (ev) => pick(ev, () => selectNpc(n)));
			G.npcs.addLayer(m);
			box.append(h('div', { class: 'item clickable', onclick: () => selectNpc(n, true) },
				h('div', { class: 't' }, n.name, n.title ? ' «' + n.title + '»' : ''),
				h('div', { class: 's' }, 'id ' + n.id + ' · ' + n.x + ', ' + n.y + ', ' + n.z + (n.monster ? ' · монстр' : ''))));
		}
		setCount('npcs', list.length);
		if (list.length) map.fitBounds(L.latLngBounds(list.map((n) => ll(n.x, n.y))).pad(0.2), { maxZoom: -1 });
	}

	function selectNpc(n, center) {
		closeCard();
		S.sel = { kind: 'npc', n };
		if (center) map.setView(ll(n.x, n.y), Math.max(map.getZoom(), -1));
		G.sel.addLayer(L.circleMarker(ll(n.x, n.y), { renderer: R.sel, radius: 11, color: '#fff', weight: 2, fill: false, interactive: false }));
		card(n.name, [
			n.title ? ['титул', n.title] : null,
			['id', n.id],
			['коорд.', n.x + ', ' + n.y + ', ' + n.z],
		], [...gmButtons([['GM к нему', n.x, n.y, n.z]]), btn('B сюда', () => setAB('b', n.x, n.y, n.z)), btn('A отсюда', () => setAB('a', n.x, n.y, n.z))]);
	}

	// ------------------------------------------------------------------ sieges (Core 26.11, user quiz 26.11: the castle map in the browser)
	const SQUAD_COLORS = ['#f97316', '#facc15', '#a3e635', '#22d3ee', '#818cf8', '#f472b6', '#fb7185', '#2dd4bf', '#c084fc', '#fbbf24'];
	let siegeBusy = false;
	let siegeTicks = 0;
	async function refreshSiege() {
		const layer = LAYERS.find((l) => l.id === 'siege');
		const tabOn = $('#tab-siege') && $('#tab-siege').classList.contains('on');
		if (siegeBusy || !map || (!(layer && layer.on) && !tabOn)) return;
		siegeBusy = true;
		try {
			const r = await api('api/siege' + ($('#siegeAll') && $('#siegeAll').checked ? '?all=1' : ''));
			S.siege = r.castles;
			if (tabOn && siegeTicks++ % 4 === 0) await loadPosts();
			drawSiege();
			if (tabOn) {
				renderSiegeList();
				spCastles();
				renderPosts();
			}
		} catch (e) {
			// The game server may be older than the page (no /api/siege): the layer stays empty.
		} finally {
			siegeBusy = false;
		}
	}

	function drawSiege() {
		G.siege.clearLayers();
		let n = 0;
		const dot = (x, y, color, radius, tip) => {
			const m = L.circleMarker(ll(x, y), { renderer: R.main, radius, weight: 1, color: '#000', fillColor: color, fillOpacity: 1, bubblingMouseEvents: false });
			if (tip) m.bindTooltip(tip, { className: 'lbl' });
			G.siege.addLayer(m);
			return m;
		};
		for (const c of S.siege || []) {
			const p = c.plan;
			if (p) {
				if (p.line && p.line.length > 1) G.siege.addLayer(L.polyline(p.line.map((q) => ll(q[0], q[1])), { renderer: R.main, color: '#fde047', weight: 2, dashArray: '6 6', interactive: false }));
				if (p.wallLine && p.wallLine.length > 1) G.siege.addLayer(L.polyline(p.wallLine.map((q) => ll(q[0], q[1])), { renderer: R.main, color: '#fb923c', weight: 2, dashArray: '2 6', interactive: false }));
				if (p.art) dot(p.art[0], p.art[1], '#fbbf24', 8, c.name + ': артефакт');
				if (p.seal) dot(p.seal[0], p.seal[1], '#fef08a', 4, 'место печати');
				if (p.hq) dot(p.hq[0], p.hq[1], '#60a5fa', 6, 'штаб (зона HQ)');
				if (p.camp) dot(p.camp[0], p.camp[1], '#93c5fd', 4, 'лагерь у внешних ворот');
				if (p.rally) dot(p.rally[0], p.rally[1], '#9ca3af', 6, 'сбор (вне поля боя)');
				if (p.courtyard) dot(p.courtyard[0], p.courtyard[1], '#4ade80', 5, 'куда переносит Mass Gatekeeper');
				if (p.respawn) dot(p.respawn[0], p.respawn[1], '#16a34a', 5, 'комната защитников (воскрешение)');
			}
			for (const d of c.doors || []) {
				const color = d.dead ? '#6b7280' : d.open ? '#4ade80' : d.wall ? '#b45309' : '#ef4444';
				const poly = L.polygon(d.pts.map((q) => ll(q[0], q[1])), { renderer: R.main, color, weight: d.wall ? 5 : 4, fillOpacity: 0.6, bubblingMouseEvents: false });
				poly.bindTooltip((d.wall ? 'стена ' : 'ворота ') + d.name + ': ' + (d.dead ? 'сломаны' : d.open ? 'открыты' : d.hp + '%'), { className: 'lbl', sticky: true });
				G.siege.addLayer(poly);
			}
			for (const f of c.flags || []) dot(f.x, f.y, f.dead ? '#6b7280' : '#dc2626', 7, 'флаг ' + f.clan + ' ' + f.hp + '%');
			for (const t of c.towers || []) dot(t.x, t.y, t.dead ? '#6b7280' : '#a855f7', 5, t.name + (t.dead ? ' (сломана)' : ''));
			let i = 0;
			for (const q of c.squads || []) {
				const color = SQUAD_COLORS[i++ % SQUAD_COLORS.length];
				let head = null;
				for (const m of q.members) {
					n++;
					const fill = m.dead ? '#374151' : color;
					const post = c.defence && (c.defence.posts || []).find((x) => x.bot === m.name.toLowerCase());
					const mk = dot(m.x, m.y, fill, m.head ? 6 : 4, q.label + ' ' + m.name + ' (' + m.role + ') ' + (m.dead ? 'мёртв' : m.hp + '%') + (m.st ? ' · ' + m.st : '') + (post ? ' · ' + post.what : ''));
					mk.setStyle({ color: q.attack ? '#7f1d1d' : '#14532d', weight: m.st ? 3 : 1 });
					if (m.head) head = m;
				}
				if (head && map.getZoom() >= -2) {
					G.siege.addLayer(L.marker(ll(head.x, head.y), { interactive: false, icon: L.divIcon({ className: 'slbl', html: '<span style="color:' + color + '">' + q.label + ' ' + q.task + '</span>', iconSize: null }) }));
				}
			}
		}
		const LINE_COLORS = { tank: '#f87171', melee: '#fb923c', ranged: '#c084fc', support: '#4ade80' };
		for (const c of S.siege || []) {
			const d = c.defence;
			if (!d) continue;
			for (const sp of d.spots || []) {
				dot(sp.x, sp.y, sp.kind === 'high' ? (sp.bad ? '#6b7280' : '#c084fc') : '#94a3b8', sp.kind === 'high' ? 6 : 4, (sp.kind === 'high' ? 'снайперская высота ' : 'глубина зала за ') + sp.gate + ' (z ' + sp.z + ')' + (sp.bad ? ' — недоступна, стрелки в глубине' : ''));
			}
			if (map.getZoom() >= -1) {
				for (const po of d.posts || []) {
					G.siege.addLayer(L.circleMarker(ll(po.x, po.y), { renderer: R.main, radius: 2, weight: 0, fillColor: LINE_COLORS[po.line] || '#e5e7eb', fillOpacity: 0.9, interactive: false }));
				}
			}
			for (const dj of d.doors || []) {
				const txt = 'ключ: ' + (dj.keeper || 'нет') + ' · ждут ' + dj.waiting + (dj.open ? ' · ОТКРЫТО' : '') + (dj.why ? ' · ' + dj.why : '');
				G.siege.addLayer(L.marker(ll(dj.x, dj.y), { interactive: false, icon: L.divIcon({ className: 'slbl', html: '<span style="color:#fde047">' + txt.replace(/</g, '&lt;') + '</span>', iconSize: null }) }));
			}
		}
		for (const p of S.sposts || []) {
			const color = p.shared ? '#14b8a6' : '#f59e0b';
			const m = L.circleMarker(ll(p.x, p.y), { renderer: R.main, radius: 8, weight: 3, color, dashArray: p.shared ? null : '3 3', fillColor: color, fillOpacity: p.shared ? 0.45 : 0.12, bubblingMouseEvents: false });
			m.bindTooltip('пост ' + (p.side === 'def' ? 'защиты' : 'атаки') + ': ' + (SP_KIND[p.kind] || p.kind) + (p.who ? ' · ' + p.who : ' · группа ' + p.size) + ' · z ' + p.z + (p.shared ? ' · расшарен' : ' · черновик') + (p.taken.length ? ' · стоят: ' + p.taken.join(', ') : '') + (p.note ? ' · ' + p.note : ''), { className: 'lbl' });
			G.siege.addLayer(m);
		}
		setCount('siege', n || '');
	}

	// ------------------------------------------------------------------ siege posts set by hand (Core 27.11c)
	const SP_KIND = { ranged: 'стрелки', melee: 'ближний бой', support: 'поддержка', any: 'любой' };
	S.sposts = [];
	async function loadPosts() {
		try {
			const r = await api('api/siege/posts');
			S.sposts = r.posts || [];
		} catch (e) {
			// An older game server (no /api/siege/posts): no posts.
		}
	}
	async function refreshPosts() {
		await loadPosts();
		drawSiege();
		renderPosts();
	}
	function spCastles() {
		const sel = $('#spCastle');
		if (!sel) return;
		const cur = sel.value || String(store.get('spCastle', ''));
		const ids = (S.siege || []).map((c) => String(c.id));
		if (sel.dataset.ids === ids.join(',')) return;
		sel.dataset.ids = ids.join(',');
		sel.innerHTML = '';
		if (!ids.length) sel.append(h('option', { value: '' }, 'нет планов — отметьте «планы всех замков»'));
		for (const c of S.siege || []) sel.append(h('option', { value: c.id, selected: String(c.id) === cur }, c.name));
	}
	function spBody(extra) {
		return Object.assign({ castle: +$('#spCastle').value || 0, side: $('#spSide').value, kind: $('#spKind').value, who: $('#spWho').value.trim(), size: +$('#spSize').value || 1, note: $('#spNote').value.trim() }, extra);
	}
	async function addPost(extra) {
		const r = await api('api/siege/posts/add', spBody(extra));
		if (!r.ok) {
			toast(r.why || 'пост не поставлен', true);
			return;
		}
		$('#spLayers').innerHTML = '';
		store.set('spCastle', $('#spCastle').value);
		toast('Пост поставлен (черновик: только тестовая осада) — z ' + r.post.z);
		await refreshPosts();
	}
	async function spPlace(x, y) {
		setMode('select');
		const castle = +$('#spCastle').value || 0;
		if (!castle) {
			toast('Сначала выберите замок', true);
			return;
		}
		const r = await api('api/siege/layers?castle=' + castle + '&x=' + x + '&y=' + y);
		const ls = r.layers || [];
		if (ls.length <= 1) {
			await addPost({ x, y, z: ls[0] || 0 });
			return;
		}
		const low = ls[ls.length - 1];
		const box = $('#spLayers');
		box.innerHTML = '';
		box.append(h('div', { class: 't' }, 'Здесь несколько этажей (' + x + ', ' + y + ') — куда поставить пост?'));
		box.append(h('div', { class: 'btns' }, ls.map((z) => h('button', { onclick: () => addPost({ x, y, z }).catch((e) => toast(e.message, true)) }, z === low ? 'низ, z ' + z : '+' + (z - low) + ' (z ' + z + ')')), h('button', { onclick: () => (box.innerHTML = '') }, 'Отмена')));
		showTab('siege');
	}
	function renderPosts() {
		const box = $('#spList');
		if (!box) return;
		box.innerHTML = '';
		const names = Object.fromEntries((S.siege || []).map((c) => [c.id, c.name]));
		for (const p of S.sposts || []) {
			let armed = false;
			const del = h('button', {
				onclick: () => {
					if (!armed) {
						armed = true;
						del.textContent = 'Точно удалить?';
						return;
					}
					api('api/siege/posts/delete', { id: p.id }).then(refreshPosts).catch((e) => toast(e.message, true));
				},
			}, 'Удалить');
			box.append(h('div', { class: 'item' },
				h('div', { class: 't' }, (names[p.castle] || 'замок #' + p.castle) + ' · ' + (p.side === 'def' ? 'защита' : 'атака') + ' · ' + (SP_KIND[p.kind] || p.kind) + (p.who ? ' · ' + p.who : ' · группа ' + p.size)),
				h('div', { class: 's' }, (p.shared ? 'расшарен ботам (все осады)' : 'черновик (только тестовая осада)') + ' · ' + p.x + ', ' + p.y + ', z ' + p.z + (p.note ? ' · ' + p.note : '') + (p.taken.length ? ' · стоят: ' + p.taken.join(', ') : '')),
				h('div', { class: 'btns' },
					h('button', { onclick: () => map.setView(ll(p.x, p.y), Math.max(map.getZoom(), -1)) }, 'Показать'),
					h('button', { onclick: () => api('api/siege/posts/share', { id: p.id, shared: !p.shared }).then(refreshPosts).catch((e) => toast(e.message, true)) }, p.shared ? 'В черновик' : 'Расшарить ботам'),
					del)));
		}
		if (!box.children.length) box.append(h('div', { class: 'muted' }, 'Постов пока нет.'));
	}

	function renderSiegeList() {
		const box = $('#siegeList');
		if (!box) return;
		box.innerHTML = '';
		for (const c of S.siege || []) {
			const sq = c.squads || [];
			const it = h('div', { class: 'item' },
				h('div', { class: 't' }, c.name + ' — ' + c.owner + (c.on ? ' · ИДЁТ ОСАДА' : ' · осада ' + c.start)),
				h('div', { class: 'muted' }, c.plan ? c.plan.state : 'план не построен'),
				sq.map((q) => h('div', {}, q.label + ' ' + q.clan + ' — ' + q.task + ' (' + q.members.filter((m) => !m.dead).length + '/' + q.members.length + '): ' + (q.doing || '—'))),
				h('div', { class: 'btns' }, h('button', { onclick: () => {
					const p = c.plan && c.plan.art ? c.plan.art : null;
					if (p) map.setView(ll(p[0], p[1]), -1);
				} }, 'К замку')));
			box.append(it);
		}
		if (!box.children.length) box.append(h('div', { class: 'muted' }, 'Осад и отрядов сейчас нет. Отметьте «планы всех замков», чтобы увидеть пути штурма.'));
	}

	// ------------------------------------------------------------------ live bots and players
	let botBusy = false;
	async function refreshBots() {
		if (botBusy) return;
		botBusy = true;
		try {
			const r = await api('api/bots');
			S.bots = r.bots;
			S.players = r.players;
			$('#botCount').textContent = S.bots.length || '';
			drawBots();
			if ($('#tab-bots').classList.contains('on')) renderBotList();
			if (S.sel && S.sel.kind === 'bot') {
				const b = S.bots.find((x) => x.name === S.sel.name);
				if (b) selectBot(b, false);
			}
			if (S.follow) {
				const b = S.bots.find((x) => x.name === S.follow);
				if (b) map.panTo(ll(b.x, b.y), { animate: true });
			}
			if ($('#status').classList.contains('err')) status(statusText);
		} catch (e) {
			status('Сервер не отвечает: ' + e.message, true);
		} finally {
			botBusy = false;
		}
	}

	function drawBots() {
		if (!map) return;
		G.bots.clearLayers();
		G.players.clearLayers();
		const labels = map.getZoom() >= -1;
		const roads = $('#botRoads').checked;
		const selName = S.sel && S.sel.kind === 'bot' ? S.sel.name : null;
		for (const b of S.bots) {
			const sel = b.name === selName;
			if (roads || sel) {
				if (b.road.length >= 2) {
					const pts = [ll(b.x, b.y)];
					for (let i = Math.max(0, b.idx) * 2; i + 1 < b.road.length; i += 2) pts.push(ll(b.road[i], b.road[i + 1]));
					const color = ROAD_KIND_COLOR[b.roadKind] || '#60a5fa';
					if (pts.length > 1) G.bots.addLayer(L.polyline(pts, { renderer: R.plan, color, weight: sel ? 4 : 2, opacity: sel ? 0.95 : 0.6, interactive: false }));
				}
				if (b.goal) G.bots.addLayer(L.circleMarker(ll(b.goal[0], b.goal[1]), { renderer: R.plan, radius: 3, color: '#60a5fa', weight: 1, fillColor: '#bfdbfe', fillOpacity: 1, interactive: false }));
				for (let i = 0; i + 1 < b.stuck.length; i += 2) G.bots.addLayer(L.circleMarker(ll(b.stuck[i], b.stuck[i + 1]), { renderer: R.plan, radius: 3, color: '#000', weight: 1, fillColor: '#ef4444', fillOpacity: 1, interactive: false }));
			}
			const m = L.circleMarker(ll(b.x, b.y), { renderer: R.bots, radius: sel ? 8 : 5, color: sel ? '#fff' : '#052e16', weight: sel ? 2 : 1, fillColor: b.dead ? '#6b7280' : '#22c55e', fillOpacity: 1, bubblingMouseEvents: false });
			m.bindTooltip(b.name + ' ' + b.lvl, { className: 'lbl', direction: 'right', permanent: labels, offset: [6, 0] });
			m.on('click', (ev) => pick(ev, () => selectBot(b, true)));
			G.bots.addLayer(m);
		}
		for (const p of S.players) {
			const m = L.circleMarker(ll(p.x, p.y), { renderer: R.bots, radius: 6, color: '#000', weight: 1, fillColor: p.gm ? '#fde047' : '#f8fafc', fillOpacity: 1, bubblingMouseEvents: false });
			m.bindTooltip(p.name + (p.gm ? ' (GM)' : ''), { className: 'lbl', direction: 'right', permanent: labels, offset: [6, 0] });
			m.on('click', (ev) => pick(ev, () => selectPlayer(p)));
			G.players.addLayer(m);
		}
		setCount('bots', S.bots.length);
		setCount('players', S.players.length);
	}

	const ROAD_KIND_COLOR = { road: '#60a5fa', geo: '#22d3ee', learned: '#4ade80' };
	const ROAD_KIND_RU = { road: 'по графу дорог', geo: 'путь по геодате', learned: 'выученный путь' };

	function selectBot(b, fresh) {
		if (fresh) closeCard();
		S.sel = { kind: 'bot', name: b.name };
		const following = S.follow === b.name;
		card(b.name + ' · ' + b.lvl + ' ур.', [
			['класс', b.cls],
			['HP', b.dead ? 'мёртв' : b.hp + '%'],
			b.adena !== undefined ? ['адена', fmt(b.adena)] : null,
			['режим', b.mode],
			['зачем идёт', b.why || '—'],
			['идёт', b.road.length ? (ROAD_KIND_RU[b.roadKind] || b.roadKind) + ', точка ' + (b.idx + 1) + ' из ' + b.road.length / 2 + (b.roadName && b.roadKind === 'road' ? ' (' + b.roadName + ')' : '') : 'без дороги (прямо или стоит)'],
			['цель', b.goal ? b.goal.join(', ') : '—'],
			['застревал', b.stuck.length / 2 + ' раз недавно'],
			['где', b.x + ', ' + b.y + ', ' + b.z],
		], [
			btn(following ? 'Не следить' : 'Следить', async () => {
				S.follow = following ? null : b.name;
				$('#botFollow').checked = !!S.follow;
				selectBot(b, false);
			}),
			btn('GM к боту', () => gmTo(b.x, b.y, b.z)),
			b.goal ? btn('Как дойдёт (A → B)', async () => {
				setAB('a', b.x, b.y, b.z);
				setAB('b', b.goal[0], b.goal[1], b.goal[2]);
				$('#abLevel').value = b.lvl;
				if (b.adena !== undefined) $('#abAdena').value = b.adena;
				await planAB();
			}) : null,
		]);
		if (fresh) drawBots();
	}

	function selectPlayer(p) {
		closeCard();
		S.sel = { kind: 'player', p };
		card(p.name + (p.gm ? ' (GM)' : ''), [['где', p.x + ', ' + p.y + ', ' + p.z]], [btn('A отсюда', () => setAB('a', p.x, p.y, p.z)), btn('B сюда', () => setAB('b', p.x, p.y, p.z))]);
	}

	function renderBotList() {
		const box = $('#botList');
		const top = box.scrollTop;
		box.innerHTML = '';
		if (!S.bots.length) box.append(h('div', { class: 'muted' }, 'Ботов в мире нет.'));
		const selName = S.sel && S.sel.kind === 'bot' ? S.sel.name : null;
		for (const b of [...S.bots].sort((x, y) => x.name.localeCompare(y.name))) {
			box.append(h('div', { class: 'item clickable' + (b.name === selName ? ' sel' : ''), onclick: () => {
				selectBot(b, true);
				map.setView(ll(b.x, b.y), Math.max(map.getZoom(), -2));
			} },
			h('div', { class: 't' }, b.name + ' · ' + b.lvl + (b.dead ? ' · мёртв' : '')),
			h('div', { class: 's' }, b.cls + ' · ' + b.mode + (b.why ? ' · ' + b.why : ''))));
		}
		box.scrollTop = top;
	}

	async function refreshMeta() {
		try {
			S.meta = await api('api/meta');
			$('#graphInfo').textContent = S.meta.graph;
			fillGm();
		} catch (e) {
			status('Сервер не отвечает: ' + e.message, true);
		}
	}

	function fillGm() {
		const sel = $('#gmSel');
		const cur = sel.value || store.get('gm', '');
		sel.innerHTML = '';
		if (!S.meta.gms.length) sel.append(h('option', { value: '' }, 'нет в игре'));
		for (const g of S.meta.gms) sel.append(h('option', { value: g, selected: g === cur }, g));
	}

	// ------------------------------------------------------------------ modes, clicks, keys
	function setMode(m, keepDraft) {
		if (!keepDraft && S.draft && S.draft.drawing && m !== 'draw') cancelDraft();
		S.mode = m;
		for (const b of document.querySelectorAll('#modes button')) b.classList.toggle('on', b.dataset.mode === m);
		$('#map').classList.toggle('drawing', m !== 'select');
	}

	function mapClick(latlng) {
		const [x, y] = toXY(latlng);
		if (S.draft && S.draft.drawing) {
			addDraftPoint(x, y);
			return;
		}
		if (S.mode === 'spost') {
			spPlace(x, y).catch((e) => toast(e.message, true));
			return;
		}
		if (S.mode === 'ab') {
			if (!AB.a || (AB.a && AB.b)) {
				AB.b = null;
				$('#abB').value = '';
				G.plan.clearLayers();
				AB.ma = AB.mb = null;
				setAB('a', x, y, null);
				toast('A задана — кликните B');
			} else {
				setAB('b', x, y, null);
				showTab('ab');
				planAB().catch((e) => toast(e.message, true));
			}
			return;
		}
		if (S.draft) return;
		pointCard(x, y).catch((e) => toast(e.message, true));
	}

	function showTab(id) {
		for (const b of document.querySelectorAll('.tabs button')) b.classList.toggle('on', b.dataset.tab === id);
		for (const s of document.querySelectorAll('.tab')) s.classList.toggle('on', s.id === 'tab-' + id);
		if (id === 'bots') renderBotList();
		if (id === 'siege') {
			refreshSiege();
			refreshPosts();
		}
		if (id === 'keep') loadKeep().catch((e) => toast(e.message, true));
		if (id === 'disputed') loadDisputed().catch((e) => toast(e.message, true));
	}

	// Core 03.12: the dear items (never sold to a merchant) - data\aibots\keep_items.json through /api/keepitems.
	function renderKeep(j) {
		$('#keepIds').value = (j.ids || []).join(', ');
		const list = $('#keepList');
		list.replaceChildren(...(j.items || []).map((it) => h('div', { class: 'item' }, h('div', { class: 't' }, String(it.id)), h('div', { class: 's' }, it.name))));
		if (!(j.items || []).length) list.replaceChildren(h('div', { class: 'item' }, h('div', { class: 's' }, 'Список пуст — боты продают в NPC всё, что им не нужно.')));
	}

	async function loadKeep() {
		renderKeep(await api('/api/keepitems'));
	}

	async function saveKeep() {
		const j = await api('/api/keepitems', { ids: $('#keepIds').value });
		renderKeep(j);
		toast('Сохранено: ' + (j.ids || []).length + ' предмет(ов)');
	}

	function bindUi() {
		for (const b of document.querySelectorAll('.tabs button')) b.addEventListener('click', () => showTab(b.dataset.tab));
		if ($('#keepSave')) {
			$('#keepSave').addEventListener('click', () => saveKeep().catch((e) => toast(e.message, true)));
			$('#keepReload').addEventListener('click', () => loadKeep().catch((e) => toast(e.message, true)));
		}
		if ($('#dispList')) {
			const selected = () => disputedAll().map((d) => d.id).filter((id) => S.dispSel.has(id));
			const all = () => disputedAll().map((d) => d.id); // Every id the page shows: the server has no "all" flag.
			$('#dispButtons').replaceChildren(
				btn('Подтвердить выбранные', () => disputedAct('confirm', selected()), 'primary'),
				btn('Удалить выбранные', () => disputedAct('delete', selected()), '', 'Удалить выбранные?'),
				btn('Подтвердить все', () => disputedAct('confirm', all()), '', 'Подтвердить все?'),
				btn('Удалить все', () => disputedAct('delete', all()), '', 'Удалить все?'),
				btn('Обновить', () => loadDisputed()),
			);
		}
		for (const b of document.querySelectorAll('#modes button')) {
			b.addEventListener('click', () => {
				const m = b.dataset.mode;
				if (m === 'draw') startDraw(null);
				else setMode(m);
			});
		}
		$('#dangerLevel').value = S.level;
		$('#dangerLevel').addEventListener('change', () => {
			S.level = Number($('#dangerLevel').value) || 20;
			store.set('level', S.level);
			restyleRoads();
		});
		$('#reloadAll').addEventListener('click', () => loadAll().catch((e) => toast(e.message, true)));
		$('#abGo').addEventListener('click', () => planAB().catch((e) => toast(e.message, true)));
		$('#abSwap').addEventListener('click', () => {
			const a = $('#abA').value;
			$('#abA').value = $('#abB').value;
			$('#abB').value = a;
			planAB().catch((e) => toast(e.message, true));
		});
		$('#abClear').addEventListener('click', () => {
			G.plan.clearLayers();
			AB.a = AB.b = AB.ma = AB.mb = null;
			$('#abA').value = $('#abB').value = '';
			$('#abOut').textContent = '';
		});
		$('#npcGo').addEventListener('click', () => findNpc().catch((e) => toast(e.message, true)));
		$('#npcQ').addEventListener('keydown', (ev) => {
			if (ev.key === 'Enter') findNpc().catch((e) => toast(e.message, true));
		});
		$('#npcClear').addEventListener('click', () => {
			G.npcs.clearLayers();
			$('#npcOut').innerHTML = '';
			setCount('npcs', 0);
		});
		$('#gotoXY').addEventListener('keydown', (ev) => {
			if (ev.key !== 'Enter') return;
			const p = parseXY($('#gotoXY').value);
			if (!p) return toast('Формат: x, y', true);
			map.setView(ll(p[0], p[1]), Math.max(map.getZoom(), -1));
			pointCard(p[0], p[1]).catch((e) => toast(e.message, true));
		});
		$('#botRoads').addEventListener('change', drawBots);
		$('#botFollow').addEventListener('change', () => {
			S.follow = $('#botFollow').checked && S.sel && S.sel.kind === 'bot' ? S.sel.name : null;
			if ($('#botFollow').checked && !S.follow) {
				$('#botFollow').checked = false;
				toast('Сначала выберите бота', true);
			}
		});
		$('#gmSel').addEventListener('change', () => store.set('gm', $('#gmSel').value));
		document.addEventListener('keydown', (ev) => {
			const typing = ev.target && (ev.target.tagName === 'INPUT' || ev.target.tagName === 'SELECT' || ev.target.tagName === 'TEXTAREA');
			if (ev.key === 'Escape') {
				if (S.draft) cancelDraft();
				else {
					closeCard();
					setMode('select');
				}
			} else if (typing) {
				return;
			} else if (ev.key === 'Enter' && S.draft && S.draft.drawing) {
				finishDrawing();
			} else if (ev.key === 'Backspace' && S.draft && S.draft.drawing && S.draft.pts.length) {
				ev.preventDefault();
				S.draft.pts.pop();
				S.draft.check = null;
				drawDraft();
			}
		});
	}

	async function loadAll() {
		status('загрузка…');
		S.meta = await api('api/meta');
		$('#graphInfo').textContent = S.meta.graph;
		fillGm();
		await loadTps(); // first: the town nodes are named by their gatekeepers
		await Promise.all([loadGraph(), loadZones(), loadLearned(), loadProblems(), loadDisputed(), loadDoors(), loadEdits()]);
		restack();
		await refreshBots();
		status('готово · правок ' + S.edits.length + ' · выученных путей ' + S.learned.routes.length + ' · тупиков ' + S.problems.length);
	}

	async function main() {
		bindUi();
		renderLayerList();
		try {
			S.meta = await api('api/meta');
		} catch (e) {
			status('Нет связи с сервером: ' + e.message, true);
			return;
		}
		createMap(S.meta);
		try {
			await loadAll();
		} catch (e) {
			status('Ошибка загрузки: ' + e.message, true);
		}
		setInterval(refreshBots, 3000);
		setInterval(refreshSiege, 3000);
		const all = $('#siegeAll');
		if (all) all.addEventListener('change', refreshSiege);
		if ($('#spClick')) {
			$('#spClick').addEventListener('click', () => {
				setMode('spost');
				toast('Кликните точку поста на карте');
			});
			$('#spHere').addEventListener('click', () => addPost({ at: $('#spAt').value.trim() || 'gm' }).catch((e) => toast(e.message, true)));
			$('#spCastle').addEventListener('change', () => store.set('spCastle', $('#spCastle').value));
		}
		setInterval(refreshMeta, 20000);
		setInterval(() => loadDisputed().catch(() => {}), 30000); // Core 07.12: the world's state and new disputed records.
	}

	window.aimap = { S, G, get map() {
		return map;
	} }; // for the browser console (F12): aimap.S.edges, aimap.map ...
	main();
})();
