// ADR-1004 (owner quiz 28.12): the page "Buffer" - what the NPC buffer of the server gives. Categories on the left (each with its
// switch and "for the bots"), the buffs of the chosen category as tiles: on / off, "for the bots", the price in the buffer's currency, the level.
// Above them - the level the buffer casts (1, 2, the highest) and the price of a full set of 20 buffs for each of the three: a buff
// with no price of its own costs the set's price by 20 (the buff places of a character).
// GET /api/buffer - the switches and the lines, GET /api/buffer/catalog - every buff, POST /api/buffer - only what was changed
// (header X-AiMap); the server gives the new list to the NPC at once.
'use strict';

const BufferPage = (function () {
	const PRICE_MAX = 2000000000;
	const AUTO = -1; // The price of a buff "by the level".
	const TIERS = [{ id: 1, key: '1', ru: '1-й уровень' }, { id: 2, key: '2', ru: '2-й уровень' }, { id: 0, key: 'max', ru: 'Максимальный' }];

	/** The price of one buff of a full set: the set by the slots, to a hundred. */
	function unit(set, slots) {
		return Math.round(set / (slots || 20) / 100) * 100;
	}

	/** The currencies of the quick buttons; any other item - by its id. */
	const CURRENCIES = [{ id: 57, ru: 'Адена' }, { id: 5575, ru: 'Древняя адена' }];

	/** The tier a level is paid as: 1, 2, else the highest (0). */
	function tierOf(level) {
		return level === 1 || level === 2 ? level : 0;
	}

	/** The three prices of a full set the page accepts: {1, 2, max}; a bad one - the default. */
	function setsOf(o) {
		const def = { 1: 100000, 2: 240000, max: 350000 };
		const out = {};
		for (const k of ['1', '2', 'max']) {
			const n = o ? priceOf(o[k]) : null;
			out[k] = n === null ? def[k] : n;
		}
		return out;
	}

	/** The price of a buff now: its own, or by the level it is cast at - its own level, else the buffer's tier. */
	function priceFor(line, tier, sets, slots) {
		if (line.price >= 0) {
			return line.price;
		}
		const t = line.level > 0 ? tierOf(line.level) : tier;
		return unit(sets[t === 0 ? 'max' : String(t)], slots);
	}

	/** The level a buff is cast at: its own, else the buffer's tier; never over the highest. */
	function levelFor(line, tier, max) {
		return Math.min(line.level > 0 ? line.level : tier === 0 ? max : tier, max);
	}

	/** A buff of the catalog the page accepts: {id, n, c, max, d}; anything else - null. */
	function buffOf(o) {
		if (!o || !Number.isInteger(o.id) || o.id <= 0 || typeof o.n !== 'string' || !o.n || typeof o.c !== 'string') {
			return null;
		}
		return { id: o.id, n: o.n, c: o.c, max: Number.isInteger(o.max) && o.max > 0 ? o.max : 1, i: typeof o.i === 'string' ? o.i : '', d: typeof o.d === 'string' ? o.d : '' };
	}

	function buffsOf(list) {
		return (Array.isArray(list) ? list : []).map(buffOf).filter(Boolean);
	}

	/** A line of the stock the page accepts: {id, on, bots, price, level}; anything else - null. */
	function lineOf(o) {
		if (!o || !Number.isInteger(o.id) || o.id <= 0) {
			return null;
		}
		return { id: o.id, on: o.on === true, bots: o.bots === true, price: priceOf(o.price) === null ? AUTO : priceOf(o.price), level: Number.isInteger(o.level) && o.level > 0 ? o.level : 0 };
	}

	function linesOf(list) {
		const m = new Map();
		for (const o of Array.isArray(list) ? list : []) {
			const l = lineOf(o);
			if (l) {
				m.set(l.id, l);
			}
		}
		return m;
	}

	/** The price typed: a whole number 0..PRICE_MAX (spaces allowed), else null. */
	function priceOf(v) {
		const s = String(v === null || v === undefined ? '' : v).replace(/[\s\u00a0]/g, '');
		if (!/^\d{1,10}$/.test(s)) {
			return null;
		}
		const n = Number(s);
		return n <= PRICE_MAX ? n : null;
	}

	/** The line of a buff now: the unsaved one over the saved. */
	function lineFor(id, lines, pending) {
		return pending.get(id) || lines.get(id) || { id, on: false, bots: false, price: AUTO, level: 0 };
	}

	function same(a, b) {
		return a.on === b.on && a.bots === b.bots && a.price === b.price && a.level === b.level;
	}

	/** The owner changed a line: the new set of unsaved lines (equal to the saved - no change). */
	function edit(pending, lines, id, patch) {
		const next = new Map(pending);
		const line = Object.assign({}, lineFor(id, lines, pending), patch, { id });
		const saved = lines.get(id) || { id, on: false, bots: false, price: AUTO, level: 0 };
		if (same(line, saved)) {
			next.delete(id);
		} else {
			next.set(id, line);
		}
		return next;
	}

	/** The switches of a category now: the unsaved ones over the saved. */
	function flagFor(id, cats, pendingCats) {
		const c = cats.find((x) => x.id === id) || { on: true, bots: true };
		return pendingCats.get(id) || { on: c.on === true, bots: c.bots === true };
	}

	function editCat(pendingCats, cats, id, patch) {
		const next = new Map(pendingCats);
		const flag = Object.assign({}, flagFor(id, cats, pendingCats), patch);
		const c = cats.find((x) => x.id === id) || { on: true, bots: true };
		if (flag.on === (c.on === true) && flag.bots === (c.bots === true)) {
			next.delete(id);
		} else {
			next.set(id, flag);
		}
		return next;
	}

	/** The buffs to show: of the category, or - with a search - of every category, by a part of the name or the id. */
	function view(buffs, cat, query) {
		const q = String(query || '').trim().toLowerCase();
		if (!q) {
			return buffs.filter((b) => b.c === cat);
		}
		return buffs.filter((b) => b.n.toLowerCase().includes(q) || String(b.id) === q);
	}

	/** Category id - {all, on}: how many buffs it has and how many are on now. */
	function counts(buffs, lines, pending) {
		const out = {};
		for (const b of buffs) {
			const c = out[b.c] || (out[b.c] = { all: 0, on: 0 });
			c.all++;
			if (lineFor(b.id, lines, pending).on) {
				c.on++;
			}
		}
		return out;
	}

	/** The file of a buff's icon, or '' when the name is not a plain file name. */
	function iconSrc(icon) {
		return /^[a-z0-9_]+$/.test(icon || '') ? 'icons/' + icon + '.png' : '';
	}

	/** What is typed as the currency: an item id, or null. */
	function curOf(text) {
		const t = String(text).trim();
		return /^\d{1,9}$/.test(t) && Number(t) > 0 ? Number(t) : null;
	}

	/** The unsaved level of the buffer, prices of a full set and currency: {tier?, sets?, cur?}; equal to the saved - left out. */
	function editBase(base, saved, patch) {
		const next = { tier: base.tier, sets: Object.assign({}, base.sets || {}), cur: base.cur };
		if (patch.tier !== undefined) {
			next.tier = patch.tier;
		}
		if (patch.cur !== undefined) {
			next.cur = patch.cur;
		}
		if (patch.sets) {
			Object.assign(next.sets, patch.sets);
		}
		const out = {};
		if (next.tier !== undefined && next.tier !== saved.tier) {
			out.tier = next.tier;
		}
		if (next.cur !== undefined && next.cur !== saved.cur) {
			out.cur = next.cur;
		}
		const sets = {};
		for (const k of Object.keys(next.sets)) {
			if (next.sets[k] !== saved.sets[k]) {
				sets[k] = next.sets[k];
			}
		}
		if (Object.keys(sets).length) {
			out.sets = sets;
		}
		return out;
	}

	function baseCount(base) {
		return (base.tier !== undefined ? 1 : 0) + (base.cur !== undefined ? 1 : 0) + (base.sets ? Object.keys(base.sets).length : 0);
	}

	/** The body of the save POST: only the changed switches, lines, level, set prices and currency; nothing changed - null. */
	function saveBody(pending, pendingCats, base) {
		const b = base || {};
		if (!pending.size && !pendingCats.size && !baseCount(b)) {
			return null;
		}
		const cats = {};
		for (const [id, f] of pendingCats) {
			cats[id] = { on: f.on, bots: f.bots };
		}
		const body = { cats, buffs: [...pending.values()].map((l) => ({ id: l.id, on: l.on, bots: l.bots, price: l.price, level: l.level })) };
		if (b.tier !== undefined) {
			body.tier = b.tier;
		}
		if (b.sets) {
			body.sets = b.sets;
		}
		if (b.cur !== undefined) {
			body.cur = b.cur;
		}
		return body;
	}

	function money(n) {
		return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
	}

	function dirtyText(pending, pendingCats, base) {
		const n = pending.size + pendingCats.size + baseCount(base || {});
		return n ? 'Несохранённых изменений: ' + n : 'Изменений нет';
	}

	/** What the tile says about who gets the buff. */
	function whoText(line, flag) {
		if (!line.on) {
			return 'не бафается';
		}
		if (!flag.on) {
			return 'категория выключена';
		}
		return line.bots && flag.bots ? 'игрокам и ботам' : 'только игрокам';
	}

	const api = { AUTO, TIERS, CURRENCIES, iconSrc, curOf, unit, tierOf, setsOf, priceFor, levelFor, editBase, baseCount, PRICE_MAX, buffOf, buffsOf, lineOf, linesOf, priceOf, lineFor, edit, flagFor, editCat, view, counts, saveBody, money, dirtyText, whoText };

	// ---------------------------------------------------------------- the page part

	if (typeof document !== 'undefined') {
		const $ = (id) => document.getElementById(id);
		const make = (tag, cls, text) => {
			const e = document.createElement(tag);
			if (cls) {
				e.className = cls;
			}
			if (text !== undefined) {
				e.textContent = text;
			}
			return e;
		};
		let buffs = [];
		let cats = [];
		let lines = new Map();
		let pending = new Map();
		let pendingCats = new Map();
		let cat = '';
		let query = '';
		let tier = 0;
		let sets = setsOf(null);
		let slots = 20;
		let cur = 57;
		let curName = 'Adena';
		let base = {};
		const tierNow = () => (base.tier !== undefined ? base.tier : tier);
		const curNow = () => (base.cur !== undefined ? base.cur : cur);
		const curText = () => (curNow() === cur ? curName : (CURRENCIES.find((c) => c.id === curNow()) || { ru: 'предмет ' + curNow() }).ru);
		const setsNow = () => Object.assign({}, sets, base.sets || {});

		async function get(path) {
			const r = await fetch(path, { cache: 'no-store' });
			if (!r.ok) {
				throw new Error('HTTP ' + r.status);
			}
			return r.json();
		}

		async function post(path, body) {
			const r = await fetch(path, { method: 'POST', headers: { 'X-AiMap': '1', 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
			if (!r.ok) {
				throw new Error('HTTP ' + r.status);
			}
			return r.json();
		}

		function takeState(st) {
			cats = Array.isArray(st.cats) ? st.cats : [];
			lines = linesOf(st.lines);
			tier = st.tier === 1 || st.tier === 2 ? st.tier : 0;
			sets = setsOf(st.sets);
			slots = Number.isInteger(st.slots) && st.slots > 0 ? st.slots : 20;
			cur = Number.isInteger(st.cur) && st.cur > 0 ? st.cur : 57;
			curName = typeof st.curName === 'string' && st.curName ? st.curName : 'предмет ' + cur;
			$('closedNote').hidden = st.open === true;
			$('firstNote').hidden = st.saved === true;
			$('hoursNote').textContent = st.hours2 === true ? 'Бафы держатся 2 часа (переключатель «Бафы по 2 часа» включён).' : 'Время бафов как на официальном сервере: бафы 20 минут, танцы и песни 2 минуты; боты за танцами и песнями не ходят.';
			if (!cats.some((c) => c.id === cat)) {
				cat = cats.length ? cats[0].id : '';
			}
		}

		function renderCats() {
			const box = $('cats');
			box.textContent = '';
			const cnt = counts(buffs, lines, pending);
			for (const c of cats) {
				const f = flagFor(c.id, cats, pendingCats);
				const row = make('div', 'cat' + (c.id === cat && !query ? ' on' : '') + (f.on ? '' : ' off'));
				const sw = make('input', 'switch');
				sw.type = 'checkbox';
				sw.checked = f.on;
				sw.setAttribute('aria-label', 'Категория «' + c.ru + '» включена');
				sw.addEventListener('change', () => {
					pendingCats = editCat(pendingCats, cats, c.id, { on: sw.checked });
					render();
				});
				const pick = make('button', 'pick');
				pick.type = 'button';
				pick.append(make('span', 'nm', c.ru), make('span', 'cnt', ((cnt[c.id] || {}).on || 0) + ' / ' + ((cnt[c.id] || {}).all || 0)));
				pick.addEventListener('click', () => {
					cat = c.id;
					query = '';
					$('search').value = '';
					render();
				});
				const bots = make('label', 'bots');
				const cb = make('input');
				cb.type = 'checkbox';
				cb.checked = f.bots;
				cb.addEventListener('change', () => {
					pendingCats = editCat(pendingCats, cats, c.id, { bots: cb.checked });
					render();
				});
				bots.append(cb, document.createTextNode('ботам'));
				row.append(sw, pick, bots);
				box.append(row);
			}
		}

		function renderBase() {
			const box = $('tiers');
			box.textContent = '';
			const now = tierNow();
			const prices = setsNow();
			for (const t of TIERS) {
				const card = make('div', 'tier' + (t.id === now ? ' on' : ''));
				const pick = make('button', 'pick', t.ru);
				pick.type = 'button';
				pick.setAttribute('aria-pressed', t.id === now ? 'true' : 'false');
				pick.title = 'Бафер накладывает бафы этого уровня';
				pick.addEventListener('click', () => {
					base = editBase(base, { tier, sets, cur }, { tier: t.id });
					render();
				});
				const row = make('label', 'setprice');
				const inp = make('input', 'price');
				inp.type = 'text';
				inp.inputMode = 'numeric';
				inp.value = money(prices[t.key]);
				inp.setAttribute('aria-label', 'Цена полного бафа, ' + t.ru);
				inp.addEventListener('change', () => {
					const n = priceOf(inp.value);
					if (n === null) {
						inp.value = money(prices[t.key]);
						return;
					}
					base = editBase(base, { tier, sets, cur }, { sets: { [t.key]: n } });
					render();
				});
				row.append(document.createTextNode('полный баф (' + slots + ') '), inp);
				card.append(pick, row, make('div', 'muted', 'один баф: ' + money(unit(prices[t.key], slots))));
				box.append(card);
			}
			const cbox = $('currency');
			cbox.textContent = '';
			for (const c of CURRENCIES) {
				const b = make('button', 'pick' + (c.id === curNow() ? ' on' : ''), c.ru);
				b.type = 'button';
				b.setAttribute('aria-pressed', c.id === curNow() ? 'true' : 'false');
				b.addEventListener('click', () => {
					base = editBase(base, { tier, sets, cur }, { cur: c.id });
					render();
				});
				cbox.append(b);
			}
			const lab = make('label', 'setprice');
			const inp = make('input', 'price');
			inp.type = 'text';
			inp.inputMode = 'numeric';
			inp.value = String(curNow());
			inp.setAttribute('aria-label', 'Валюта бафера: id предмета');
			inp.addEventListener('change', () => {
				const n = curOf(inp.value);
				if (n === null) {
					inp.value = String(curNow());
					return;
				}
				base = editBase(base, { tier, sets, cur }, { cur: n });
				render();
			});
			lab.append(document.createTextNode('или id любого предмета '), inp);
			cbox.append(lab, make('span', 'muted', 'сейчас платят: ' + curText() + (base.cur !== undefined ? ' (не сохранено)' : '')));
		}

		function renderTiles() {
			const box = $('tiles');
			box.textContent = '';
			const list = view(buffs, cat, query);
			const title = query ? 'Поиск: «' + query + '»' : ((cats.find((c) => c.id === cat) || {}).ru || '');
			$('viewTitle').textContent = title;
			$('viewCount').textContent = 'Показано бафов: ' + list.length;
			if (!list.length) {
				box.append(make('div', 'empty', 'Ничего не найдено.'));
				return;
			}
			for (const b of list) {
				const line = lineFor(b.id, lines, pending);
				const flag = flagFor(b.c, cats, pendingCats);
				const tile = make('div', 'tile' + (line.on ? ' on' : '') + (pending.has(b.id) ? ' dirty' : '') + (flag.on ? '' : ' catoff'));
				const head = make('div', 'head');
				const sw = make('input', 'switch');
				sw.type = 'checkbox';
				sw.checked = line.on;
				sw.setAttribute('aria-label', 'Бафать «' + b.n + '»');
				sw.addEventListener('change', () => {
					pending = edit(pending, lines, b.id, { on: sw.checked });
					render();
				});
				const what = make('div', 'what');
				what.append(make('div', 'nm', b.n), make('div', 'id', 'id ' + b.id + ' · ' + whoText(line, flag)));
				const src = iconSrc(b.i);
				if (src) {
					const img = make('img', 'ico');
					img.src = src;
					img.alt = '';
					img.width = 32;
					img.height = 32;
					img.loading = 'lazy';
					img.addEventListener('error', () => img.remove());
					head.append(sw, img, what);
				} else {
					head.append(sw, what);
				}
				tile.append(head);
				if (b.d) {
					tile.append(make('div', 'desc', b.d));
				}
				const ctl = make('div', 'ctl');
				const bots = make('label', 'bots');
				const cb = make('input');
				cb.type = 'checkbox';
				cb.checked = line.bots;
				cb.addEventListener('change', () => {
					pending = edit(pending, lines, b.id, { bots: cb.checked });
					render();
				});
				bots.append(cb, document.createTextNode('ботам'));
				const price = make('input', 'price');
				price.type = 'text';
				price.inputMode = 'numeric';
				price.value = line.price >= 0 ? money(line.price) : '';
				price.placeholder = 'по уровню: ' + money(priceFor(line, tierNow(), setsNow(), slots));
				price.title = 'Своя цена в валюте бафера: ' + curText() + ' (0 — бесплатно). Пусто — цена по уровню: цена полного бафа, делённая на ' + slots;
				price.setAttribute('aria-label', 'Цена «' + b.n + '» в валюте бафера');
				price.addEventListener('change', () => {
					const n = price.value.trim() === '' ? AUTO : priceOf(price.value);
					if (n === null) {
						price.value = line.price >= 0 ? money(line.price) : '';
						return;
					}
					pending = edit(pending, lines, b.id, { price: n });
					render();
				});
				const level = make('select');
				level.title = 'Уровень бафа';
				level.setAttribute('aria-label', 'Уровень «' + b.n + '»');
				const top = make('option', '', 'как у бафера (ур. ' + levelFor({ level: 0 }, tierNow(), b.max) + ')');
				top.value = '0';
				level.append(top);
				for (let i = b.max; i >= 1; i--) {
					const o = make('option', '', 'ур. ' + i + (i === b.max ? ' (макс.)' : ''));
					o.value = String(i);
					level.append(o);
				}
				level.value = String(line.level > b.max ? b.max : line.level);
				level.addEventListener('change', () => {
					pending = edit(pending, lines, b.id, { level: Number(level.value) });
					render();
				});
				ctl.append(bots, price, make('span', 'muted', curText()), level);
				tile.append(ctl);
				box.append(tile);
			}
		}

		function render() {
			renderBase();
			renderCats();
			renderTiles();
			const dirty = pending.size + pendingCats.size + baseCount(base) > 0;
			$('dirty').textContent = dirtyText(pending, pendingCats, base);
			$('dirty').className = dirty ? 'warn' : 'muted';
			$('saveBtn').disabled = !dirty;
			$('undoBtn').disabled = !dirty;
		}

		function bulk(on) {
			for (const b of view(buffs, cat, query)) {
				pending = edit(pending, lines, b.id, { on });
			}
			render();
		}

		async function save() {
			const body = saveBody(pending, pendingCats, base);
			if (!body) {
				return;
			}
			$('saveBtn').disabled = true;
			$('saveRes').textContent = 'сохраняю…';
			try {
				const st = await post('/api/buffer', body);
				if (!st || st.ok !== true) {
					throw new Error((st && st.error) || 'сервер не принял');
				}
				pending = new Map();
				pendingCats = new Map();
				base = {};
				takeState(st);
				$('saveRes').textContent = st.open === true ? 'Сохранено — бафер в игре уже бафает по-новому.' : 'Сохранено. Бафер выключен — список применится, когда его включат.';
			} catch (e) {
				$('saveRes').textContent = 'Не сохранилось: ' + e.message;
			}
			render();
		}

		async function start() {
			try {
				const [st, cat0] = await Promise.all([get('/api/buffer'), get('/api/buffer/catalog')]);
				buffs = buffsOf(cat0.buffs);
				takeState(st);
				$('conn').textContent = 'бафов в списке: ' + buffs.length;
				render();
			} catch (e) {
				$('conn').textContent = 'сервер не отвечает: ' + e.message;
			}
		}

		$('search').addEventListener('input', () => {
			query = $('search').value;
			render();
		});
		$('allOn').addEventListener('click', () => bulk(true));
		$('allOff').addEventListener('click', () => bulk(false));
		$('saveBtn').addEventListener('click', save);
		$('undoBtn').addEventListener('click', () => {
			pending = new Map();
			pendingCats = new Map();
			base = {};
			$('saveRes').textContent = '';
			render();
		});
		window.addEventListener('beforeunload', (e) => {
			if (pending.size + pendingCats.size + baseCount(base) > 0) {
				e.preventDefault();
				e.returnValue = '';
			}
		});
		start();
	}

	return api;
})();

if (typeof module !== 'undefined') {
	module.exports = BufferPage;
}
