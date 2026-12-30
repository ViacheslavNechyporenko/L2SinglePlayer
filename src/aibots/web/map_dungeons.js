'use strict';
/*
 * ADR-1001 (owner 28.12: "open our map, choose a catacomb or a necropolis and see its inside - the whole inner map, where the
 * monsters stand and of which level"; quiz 28.12: "the real plan by the geodata"): the inside of the 14 Seven Signs dungeons on
 * the route map editor. Loaded before map.js.
 *
 * Two parts, as map_tools.js: the pure functions on top touch no document / window / L when the file loads
 * (tools\map_page_test\map_dungeons_check.js runs them under Node); the page part starts when map.js calls
 * attach(window.AiMapPage). GET api/dungeons and the picture api/dungeon/plan only read. One thing writes, and only from a button the owner pressed: a pull
 * point fixed or let go (POST api/dlab/room with camp - the dungeon lab's own path).
 */
(function (root) {
	// ------------------------------------------------------------------ pure

	/** The levels of a room's monsters: "20–22", "21", '' - none. */
	function levels(mobs) {
		if (!mobs || !mobs.length) return '';
		let lo = Infinity;
		let hi = -Infinity;
		for (const m of mobs) {
			lo = Math.min(lo, m.level);
			hi = Math.max(hi, m.level);
		}
		return lo === hi ? String(lo) : lo + '–' + hi;
	}

	/** How many monsters a room holds. */
	function count(mobs) {
		return (mobs || []).reduce((sum, m) => sum + m.count, 0);
	}

	/** Is any monster of the room aggressive? */
	function aggressive(mobs) {
		return (mobs || []).some((m) => m.aggr);
	}

	/** The lines of a room's card: "Hallowed Seer — 22 ур., агр. ×2", the strongest first. */
	function mobLines(mobs) {
		return (mobs || []).slice().sort((a, b) => b.level - a.level || a.name.localeCompare(b.name)).map((m) => m.name + ' — ' + m.level + ' ур.' + (m.aggr ? ', агр.' : '') + ' ×' + m.count);
	}

	/** The short label drawn inside a room: "7 · 20–22 ур. · ×8". */
	function label(room) {
		const lv = levels(room.mobs);
		return room.n + (lv ? ' · ' + lv + ' ур.' : '') + ' · ×' + count(room.mobs);
	}

	/** The line of the list: "Necropolis of Sacrifice (20–30) — некрополь". */
	function title(d) {
		return d.name + ' (' + d.min + '–' + d.max + ') — ' + (d.necro ? 'некрополь' : 'катакомбы');
	}

	/** The outline (x0, y0, x1, y1, ...) as pairs [[x, y], ...]. */
	function pairs(outline) {
		const out = [];
		for (let i = 0; i + 1 < (outline || []).length; i += 2) out.push([outline[i], outline[i + 1]]);
		return out;
	}

	/** What the dungeon holds in a few words: "38 комнат, 232 монстра, уровни 20–30". */
	function summary(d) {
		let all = [];
		let total = 0;
		for (const r of d.rooms || []) {
			all = all.concat(r.mobs || []);
			total += count(r.mobs);
		}
		const lv = levels(all);
		return (d.rooms || []).length + ' комнат, монстров ' + total + (lv ? ', уровни ' + lv : '');
	}

	/** Is the point inside the outline given as pairs [[x, y], ...]? The even-odd rule. */
	function insidePairs(pts, x, y) {
		let inside = false;
		for (let i = 0, j = pts.length - 1; i < pts.length; j = i++) {
			const xi = pts[i][0];
			const yi = pts[i][1];
			const xj = pts[j][0];
			const yj = pts[j][1];
			if ((yi > y) !== (yj > y) && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) inside = !inside;
		}
		return inside;
	}

	/** The lab's room that stands inside a room of the plan, or null (the rooms are not written to the lab yet). */
	function labRoomIn(room, lab) {
		const pts = pairs(room.o);
		return (lab || []).find((r) => insidePairs(pts, r.x, r.y)) || null;
	}

	/** What a pull point is: "закреплена владельцем" / "группа нашла сама". */
	function campText(lab) {
		return !lab || !lab.camp ? 'точки отвода нет' : lab.fixed ? 'точка отвода закреплена владельцем' : 'точку отвода группа нашла сама';
	}

	/** How full the dungeon is: "ботов внутри 5 из 76". */
	function seats(d) {
		return 'ботов внутри ' + (d.inside || 0) + ' из ' + (d.seats || 0);
	}

	const pure = { levels, count, aggressive, mobLines, label, title, pairs, summary, seats, insidePairs, labRoomIn, campText };
	if (typeof module !== 'undefined' && module.exports) {
		module.exports = pure;
		return;
	}

	// ------------------------------------------------------------------ the page
	let P = null;
	let data = null;
	let shown = null;
	let shownD = null;
	let dragging = false;

	function clear() {
		if (shown) {
			shown.remove();
			shown = null;
		}
		shownD = null;
	}

	/** Owner 29.12: is this point inside the dungeon shown now (its frame, its floor by z) - the map draws such a bot above the plan. */
	function inside(x, y, z) {
		const d = shownD;
		if (!d) return false;
		const f = d.frame;
		if (x < Math.min(f[0], f[2]) || x > Math.max(f[0], f[2]) || y < Math.min(f[1], f[3]) || y > Math.max(f[1], f[3])) return false;
		return z === undefined || z === null || Math.abs(z - d.rooms[0].z) < 2500;
	}

	/** Asks the server again and draws the same dungeon (after a pull point was fixed or let go). */
	async function redraw(name) {
		data = await P.api('api/dungeons');
		show(data.dungeons.find((d) => d.name === name) || null, true);
	}

	function button(text, onClick) {
		const b = document.createElement('button');
		b.type = 'button';
		b.textContent = text;
		b.style.margin = '4px 4px 0 0';
		b.addEventListener('click', onClick);
		return b;
	}

	/**
	 * Owner 28.12 ("let the points they make be shown, and if I need I move one and fix it ... the fixed one they must not
	 * change"): a pull point on the plan - yellow with a lock when the owner fixed it, blue when a group found it. It is dragged
	 * with the mouse; "Закрепить здесь" writes it as the owner's (POST api/dlab/room with camp), "Отпустить" takes the owner's away.
	 */
	function campMarker(d, lab, at, group) {
		const ll = P.ll;
		const icon = (fixed) => L.divIcon({ className: 'dungeon-camp' + (fixed ? ' fixed' : ''), html: fixed ? '&#128274;' : '&#9679;', iconSize: [22, 22], iconAnchor: [11, 11] });
		const marker = L.marker(ll(at[0], at[1]), { draggable: true, icon: icon(lab.fixed && !!lab.camp), pane: 'dungeonTip', title: 'Точка отвода комнаты ' + lab.id + ' — тяните мышью' });
		const box = document.createElement('div');
		const head = document.createElement('div');
		head.innerHTML = '<b>Точка отвода — ' + lab.id + '</b><br>';
		const state = document.createElement('span');
		state.textContent = campText(lab);
		head.appendChild(state);
		box.appendChild(head);
		box.appendChild(button('Закрепить здесь', async () => {
			const [x, y] = P.toXY(marker.getLatLng());
			try {
				const hgt = await P.api('api/height?x=' + x + '&y=' + y + '&z=' + lab.z);
				await P.api('api/dlab/room', { id: lab.id, camp: [x, y, hgt.geo ? hgt.z : lab.z] });
				P.toast('Точка отвода ' + lab.id + ' закреплена');
				await redraw(d.name);
			} catch (e) {
				P.toast('Не закрепилась: ' + e.message, true);
			}
		}));
		if (lab.fixed && lab.camp) {
			box.appendChild(button('Отпустить (группа решает сама)', async () => {
				try {
					await P.api('api/dlab/room', { id: lab.id, camp: 'none' });
					P.toast('Точка отвода ' + lab.id + ' отпущена');
					await redraw(d.name);
				} catch (e) {
					P.toast('Не вышло: ' + e.message, true);
				}
			}));
		}
		marker.on('dragstart', () => (dragging = true));
		marker.on('dragend', () => {
			dragging = false;
			marker.openPopup(); // The popup holds the round of the points off until the owner fixes it or closes it.
		});
		marker.bindPopup(box);
		marker.addTo(group);
		return marker;
	}

	function show(d, keepView) {
		clear();
		const info = document.getElementById('dungeonInfo');
		if (!d) {
			info.textContent = '';
			if (P.redrawBots) P.redrawBots();
			return;
		}
		if (!d.frame || !d.rooms.length) {
			info.textContent = 'Сервер не нашёл файлов спавна этого подземелья.';
			return;
		}
		const ll = P.ll;
		// Owner 28.12 ("a Langk Lizardman Shaman is drawn over the catacomb"): the dungeon lies under the ground, and what the map
		// draws of the surface above it (hunt zones, NPCs, labels) has the same x and y. The plan gets panes of its own above all
		// of that, so inside its frame only the dungeon is seen. The bots are never confused by it: they tell the floors by z.
		if (!P.map.getPane('dungeon')) {
			P.map.createPane('dungeon').style.zIndex = 660;
			P.map.createPane('dungeonTip').style.zIndex = 670;
		}
		const group = L.layerGroup();
		const bounds = L.latLngBounds(ll(d.frame[0], d.frame[1]), ll(d.frame[2], d.frame[3]));
		L.imageOverlay('api/dungeon/plan?name=' + encodeURIComponent(d.name), bounds, { opacity: 1, interactive: false, pane: 'dungeon' }).addTo(group);
		for (const r of d.rooms) {
			const aggr = aggressive(r.mobs);
			const poly = L.polygon(pairs(r.o).map((p) => ll(p[0], p[1])), { color: aggr ? '#f87171' : '#4ade80', weight: 2, dashArray: aggr ? '6 4' : null, fillColor: aggr ? '#f87171' : '#4ade80', fillOpacity: 0.18, pane: 'dungeon' });
			poly.bindTooltip(label(r), { permanent: true, direction: 'center', className: 'dungeon-room', pane: 'dungeonTip' });
			const lab = labRoomIn(r, d.lab);
			const card = document.createElement('div');
			card.innerHTML = '<b>Комната ' + r.n + '</b> <span style="opacity:.7">' + (lab ? lab.id : r.name) + '</span><br>' + mobLines(r.mobs).map((s) => s.replace(/[<>&]/g, '')).join('<br>') + '<br><span style="opacity:.7">' + r.x + ', ' + r.y + ', ' + r.z + '</span><br><span style="opacity:.7">' + (lab ? campText(lab) : 'в лаборатории этой комнаты нет — занесите комнаты на странице «Катакомбы»') + '</span><br>';
			card.append(...P.gmButtons([['GM сюда', r.x, r.y, r.z]])); // Owner 29.12: the GM goes into the room from the plan.
			if (lab && !lab.camp) {
				card.appendChild(button('Поставить точку отвода', () => {
					P.map.closePopup();
					campMarker(d, lab, [r.x, r.y, r.z], group).openPopup();
				}));
			}
			poly.bindPopup(card);
			poly.addTo(group);
		}
		for (const lab of d.lab || []) {
			if (lab.camp) campMarker(d, lab, lab.camp, group);
		}
		L.circleMarker(ll(d.x, d.y), { radius: 7, color: '#fbbf24', weight: 2, fillOpacity: 0.9, pane: 'dungeon' }).bindTooltip('Вход (куда ставит проводник)').addTo(group);
		group.addTo(P.map);
		shown = group;
		shownD = d;
		if (P.redrawBots) P.redrawBots();
		if (!keepView) P.map.fitBounds(bounds);
		info.textContent = summary(d) + ', ' + seats(d) + '. ' + (data.period || '') + ' Зелёный контур — охотничья зона комнаты, красный пунктир — в комнате есть агрессивные. Щёлкните по комнате — кто в ней стоит. Точка отвода: синяя — группа нашла сама, жёлтая с замком — закреплена вами; её можно тянуть мышью.';
	}

	async function attach(page) {
		P = page;
		const pick = document.getElementById('dungeonPick');
		if (!pick) return;
		try {
			data = await page.api('api/dungeons');
		} catch (e) {
			document.getElementById('dungeonInfo').textContent = 'Подземелья: ' + e.message;
			return;
		}
		for (const d of data.dungeons) {
			const o = document.createElement('option');
			o.value = d.name;
			o.textContent = title(d);
			pick.appendChild(o);
		}
		// Owner 29.12 ("the points must come in real time"): choosing a dungeon asks the server again, and the one shown is asked
		// every 10 s - a new or moved pull point is drawn by itself (not while a popup is open or a point is dragged).
		pick.addEventListener('change', async () => {
			try {
				data = await page.api('api/dungeons');
			} catch (e) {
				// The list read at the start is shown.
			}
			show(data.dungeons.find((d) => d.name === pick.value) || null);
		});
		const camps = (d) => JSON.stringify((d && d.lab ? d.lab : []).map((r) => [r.id, r.camp, r.fixed]));
		setInterval(async () => {
			if (!shownD || dragging || document.querySelector('.leaflet-popup')) return;
			try {
				const fresh = await page.api('api/dungeons');
				const d = fresh.dungeons.find((x) => x.name === shownD.name);
				if (d && shownD && !dragging && !document.querySelector('.leaflet-popup') && camps(d) !== camps(shownD)) {
					data = fresh;
					show(d, true);
				}
			} catch (e) {
				// The next round asks again.
			}
		}, 10000);
	}

	root.AiMapDungeons = Object.assign({ attach, inside }, pure);
})(typeof window !== 'undefined' ? window : globalThis);
