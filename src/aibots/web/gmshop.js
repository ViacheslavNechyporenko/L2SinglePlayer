// ADR-1002 (owner quiz 28.12): the page "GM shop" - what the GM shop sells. Categories on the left (each with its switch and
// "for the bots too"), the grade tabs and the parts of a category, the items as tiles with the client's icons, the parameters
// and the description; at every item: sell or not, to the bots too or not, the price and the currency. The search goes over
// every item of the server. GET /api/gmshop - the switches and the lines of the stock, GET /api/gmshop/catalog - every item,
// POST /api/gmshop - only what was changed (header X-AiMap); the server rebuilds the shop in the game at once.
// Server values go into the page as text only (textContent), never as markup. The pure part runs under Node
// (tools\map_page_test\gmshop_check.js); the page part starts only in a browser.
'use strict';

const GmShopPage = (function () {
	const STATE_PATH = '/api/gmshop';
	const CATALOG_PATH = '/api/gmshop/catalog';
	const ADENA = 57;
	const PRICE_MAX = 2147483647;
	/** The most tiles drawn at once; "show more" adds as many. */
	const PAGE = 120;
	const GRADE_WORDS = { NONE: 'Без грейда', D: 'D', C: 'C', B: 'B', A: 'A', S: 'S' };
	/** The currencies the list offers before "another item": adena and ancient adena. */
	const CURRENCIES = [ADENA, 5575];
	const STAT_WORDS = {
		pAtk: 'Физ. атака', mAtk: 'Маг. атака', pDef: 'Физ. защита', mDef: 'Маг. защита', critRate: 'Крит', pAtkSpd: 'Скорость атаки',
		pAtkRange: 'Дальность', randomDamage: 'Разброс урона', sDef: 'Защита щитом', rShld: 'Шанс блока', maxMp: 'MP', maxHp: 'HP',
		accCombat: 'Точность', rEvas: 'Уклонение', mAtkSpd: 'Скорость каста', runSpd: 'Скорость бега'
	};
	/** The parameters shown first, in this order; the rest after them by the name. */
	const STAT_ORDER = ['pAtk', 'mAtk', 'pDef', 'mDef', 'sDef', 'rShld', 'pAtkSpd', 'critRate', 'maxMp', 'maxHp'];

	// ---------------------------------------------------------------- the pure part

	/** An item of the catalog as the page keeps it; a row without a whole id or a name - null. */
	function itemOf(r) {
		if (!r || typeof r !== 'object') return null;
		const id = Number(r.id);
		if (!Number.isInteger(id) || id <= 0 || typeof r.n !== 'string' || !r.n) return null;
		const stats = {};
		if (r.st && typeof r.st === 'object') {
			for (const k of Object.keys(r.st)) if (Number.isFinite(Number(r.st[k]))) stats[k] = Number(r.st[k]);
		}
		return {
			id, name: r.n, icon: typeof r.i === 'string' ? r.i : '', cat: typeof r.c === 'string' ? r.c : 'other', sub: typeof r.s === 'string' ? r.s : 'all',
			grade: GRADE_WORDS[r.g] ? r.g : 'NONE', ref: Number.isFinite(Number(r.p)) && Number(r.p) > 0 ? Math.floor(Number(r.p)) : 0,
			desc: typeof r.d === 'string' ? r.d : '', stats, low: r.n.toLowerCase(),
			// The review of 29.12: the least adena price (the core raises a lower one to half of the reference price) and the greatest
			// price (a stackable item: price x amount must fit the core's number).
			lo: Number.isFinite(Number(r.lo)) && Number(r.lo) > 0 ? Math.floor(Number(r.lo)) : 0,
			hi: Number.isFinite(Number(r.hi)) && Number(r.hi) >= 0 && r.hi !== undefined && r.hi !== null ? Math.min(PRICE_MAX, Math.floor(Number(r.hi))) : PRICE_MAX
		};
	}

	/** The review of 29.12: a price of this item as the server will keep it - inside the item's bounds (the least one is for adena only). */
	function bound(item, price, cur) {
		const lo = cur === ADENA ? item.lo || 0 : 1; // Another currency: one piece at least; "free" is adena 0 only.
		const hi = item.hi === undefined ? PRICE_MAX : item.hi;
		return Math.min(hi, Math.max(lo, priceOf(price)));
	}

	/** An item nobody saved: "not sold" at the reference price. */
	function blank(item) {
		return { id: item.id, on: false, bots: false, cur: ADENA, price: bound(item, item.ref, ADENA) };
	}

	function itemsOf(rows) {
		return (Array.isArray(rows) ? rows : []).map(itemOf).filter((r) => r !== null);
	}

	/** A line of the stock: {id, on, bots, cur, price}; a broken one - null. */
	function lineOf(r) {
		if (!r || typeof r !== 'object') return null;
		const id = Number(r.id);
		if (!Number.isInteger(id) || id <= 0) return null;
		return { id, on: r.on === true, bots: r.bots === true, cur: Number.isInteger(Number(r.cur)) && Number(r.cur) > 0 ? Number(r.cur) : ADENA, price: priceOf(r.price) };
	}

	/** The lines of the server's answer as a Map by item id. */
	function linesOf(rows) {
		const out = new Map();
		for (const r of Array.isArray(rows) ? rows : []) {
			const line = lineOf(r);
			if (line) out.set(line.id, line);
		}
		return out;
	}

	/** A price as the server takes it: a whole number 0 .. 2 147 483 647; anything else - 0. */
	function priceOf(value) {
		const n = Math.floor(Number(String(value === null || value === undefined ? '' : value).replace(/[\s_,]/g, '')));
		return Number.isFinite(n) ? Math.max(0, Math.min(PRICE_MAX, n)) : 0;
	}

	/** The line of an item as the page shows it now: the owner's unsaved one, else the saved one, else "not sold" at the reference price. */
	function lineFor(item, saved, pending) {
		return pending.get(item.id) || saved.get(item.id) || blank(item);
	}

	function sameLine(a, b) {
		return !!a && !!b && a.on === b.on && a.bots === b.bots && a.cur === b.cur && a.price === b.price;
	}

	/**
	 * The owner changed a line: the new set of unsaved lines. A line equal to the saved one (or, for an item never saved, to "not
	 * sold" at the reference price) is no change and leaves the set.
	 */
	function edit(item, saved, pending, patch) {
		const next = new Map(pending);
		const now = Object.assign({}, lineFor(item, saved, pending), patch, { id: item.id });
		now.price = bound(item, now.price, now.cur);
		const base = saved.get(item.id) || blank(item);
		if (sameLine(now, base)) next.delete(item.id);
		else next.set(item.id, now);
		return next;
	}

	/** The switches of a category now: the unsaved ones over the saved. */
	function flagFor(cat, pendingCats) {
		const p = pendingCats.get(cat.id);
		return { on: p && typeof p.on === 'boolean' ? p.on : cat.on, bots: p && typeof p.bots === 'boolean' ? p.bots : cat.bots };
	}

	/** The owner changed a switch of a category: the new set of unsaved switches (equal to the saved - no change). */
	function editCat(cat, pendingCats, patch) {
		const next = new Map(pendingCats);
		const now = Object.assign({}, flagFor(cat, pendingCats), patch);
		if (now.on === cat.on && now.bots === cat.bots) next.delete(cat.id);
		else next.set(cat.id, now);
		return next;
	}

	/** Does the item pass the search line (a part of the name in any case, or the id)? */
	function matches(item, query) {
		const q = String(query || '').trim().toLowerCase();
		return !q || item.low.includes(q) || String(item.id) === q;
	}

	/**
	 * The items of the view. With a search line - every item of the server that passes it; else the items of the category, of
	 * the grade (a graded category) and of the part ('' - every part). only: 'on' - only what is sold, 'off' - only what is not.
	 * The sold ones first, then by the grade's order of the catalog (the price), then by the name.
	 */
	function view(items, saved, pending, f) {
		const q = String(f.query || '').trim();
		const list = items.filter((it) => {
			if (q) {
				if (!matches(it, q)) return false;
			} else {
				if (it.cat !== f.cat) return false;
				if (f.graded && it.grade !== f.grade) return false;
				if (f.sub && it.sub !== f.sub) return false;
			}
			if (f.only === 'on') return lineFor(it, saved, pending).on;
			if (f.only === 'off') return !lineFor(it, saved, pending).on;
			return true;
		});
		return list.sort((a, b) => {
			const ao = lineFor(a, saved, pending).on ? 0 : 1;
			const bo = lineFor(b, saved, pending).on ? 0 : 1;
			return ao - bo || a.ref - b.ref || a.low.localeCompare(b.low) || a.id - b.id;
		});
	}

	/** How many items of a category are sold now and how many it has: {on, all}; by grade when the grade is given. */
	function counts(items, saved, pending, cat, grade) {
		let on = 0;
		let all = 0;
		for (const it of items) {
			if (it.cat !== cat || (grade && it.grade !== grade)) continue;
			all++;
			if (lineFor(it, saved, pending).on) on++;
		}
		return { on, all };
	}

	/** The body of the save POST: only the changed switches and the changed lines; nothing changed - null. */
	function saveBody(pending, pendingCats) {
		if (!pending.size && !pendingCats.size) return null;
		const cats = {};
		for (const [id, f] of pendingCats) cats[id] = { on: f.on, bots: f.bots };
		const items = [];
		for (const line of pending.values()) items.push({ id: line.id, on: line.on, bots: line.bots, cur: line.cur, price: line.price });
		items.sort((a, b) => a.id - b.id);
		return { cats, items };
	}

	/** 1234567 - "1 234 567". */
	function money(n) {
		return String(Math.floor(Number(n) || 0)).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
	}

	/** The parameters of an item in words: [[word, value]], the known ones first. */
	function statLines(stats) {
		const keys = Object.keys(stats || {});
		const order = (k) => (STAT_ORDER.includes(k) ? STAT_ORDER.indexOf(k) : STAT_ORDER.length);
		keys.sort((a, b) => order(a) - order(b) || a.localeCompare(b));
		return keys.map((k) => [STAT_WORDS[k] || k, String(stats[k])]);
	}

	/** The file of an icon, or '' when the name is not a plain file name. */
	function iconSrc(icon) {
		return /^[a-z0-9_.'-]+$/.test(icon || '') ? 'icons/' + encodeURIComponent(icon) + '.png' : '';
	}

	/** The line under the title: how many changes wait for "Save". */
	function dirtyText(pending, pendingCats) {
		const n = pending.size + pendingCats.size;
		return n ? 'Несохранённых изменений: ' + n : 'Изменений нет';
	}

	/** The currencies of the list: adena, ancient adena, then every other one the stock or the unsaved lines use. */
	function currencies(saved, pending) {
		const out = CURRENCIES.slice();
		for (const m of [saved, pending]) for (const line of m.values()) if (!out.includes(line.cur)) out.push(line.cur);
		return out;
	}

	const api = { ADENA, PRICE_MAX, PAGE, GRADE_WORDS, itemOf, itemsOf, lineOf, linesOf, priceOf, bound, lineFor, edit, flagFor, editCat, matches, view, counts, saveBody, money, statLines, iconSrc, dirtyText, currencies };

	// ---------------------------------------------------------------- the page part

	function startPage() {
		const $ = (id) => document.getElementById(id);
		let items = [];
		let byId = new Map();
		let cats = [];
		let grades = [];
		let saved = new Map();
		let pending = new Map();
		let pendingCats = new Map();
		let cat = 'weapon';
		let grade = 'NONE';
		let sub = '';
		let only = '';
		let shown = PAGE;
		let busy = false;

		function make(tag, cls, text) {
			const el = document.createElement(tag);
			if (cls) el.className = cls;
			if (text !== undefined && text !== null) el.textContent = String(text);
			return el;
		}

		async function get(path) {
			const r = await fetch(path, { cache: 'no-store' });
			if (!r.ok) throw new Error('сервер ответил ' + r.status);
			return r.json();
		}

		async function post(path, body) {
			const r = await fetch(path, { method: 'POST', headers: { 'X-AiMap': '1', 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
			if (!r.ok) throw new Error('сервер ответил ' + r.status);
			return r.json();
		}

		function conn(text, bad) {
			$('conn').textContent = text;
			$('conn').className = bad ? 'err' : '';
		}

		function takeState(state) {
			cats = Array.isArray(state.cats) ? state.cats.filter((c) => c && typeof c.id === 'string') : [];
			grades = Array.isArray(state.grades) ? state.grades : Object.keys(GRADE_WORDS);
			saved = linesOf(state.lines);
			if (!cats.some((c) => c.id === cat) && cats.length) cat = cats[0].id;
			$('closedNote').hidden = state.open !== false;
			$('firstNote').hidden = state.saved !== false;
		}

		function nameOf(id) {
			const it = byId.get(id);
			return id === ADENA ? 'Адена' : id === 5575 ? 'Древняя адена' : it ? it.name : 'предмет ' + id;
		}

		function currentCat() {
			return cats.find((c) => c.id === cat) || { id: cat, ru: cat, graded: false, subs: [], on: true, bots: true };
		}

		// ---------------------------------------------------- the categories

		function drawCats() {
			const box = $('cats');
			const rows = [];
			for (const c of cats) {
				const f = flagFor(c, pendingCats);
				const n = counts(items, saved, pending, c.id, '');
				const row = make('div', 'cat' + (c.id === cat ? ' on' : '') + (f.on ? '' : ' off'));
				const pick = make('button', 'pick');
				pick.type = 'button';
				pick.appendChild(make('span', 'nm', c.ru));
				pick.appendChild(make('span', 'cnt', n.on + ' / ' + n.all));
				pick.addEventListener('click', () => {
					cat = c.id;
					sub = '';
					shown = PAGE;
					$('search').value = '';
					drawAll();
				});
				row.appendChild(pick);
				const sw = make('input', 'switch');
				sw.type = 'checkbox';
				sw.checked = f.on;
				sw.title = 'Категория продаётся';
				sw.setAttribute('aria-label', c.ru + ': категория продаётся');
				sw.addEventListener('change', () => {
					pendingCats = editCat(c, pendingCats, { on: sw.checked });
					drawAll();
				});
				row.appendChild(sw);
				const bots = make('label', 'bots');
				const bx = make('input');
				bx.type = 'checkbox';
				bx.checked = f.bots;
				bx.addEventListener('change', () => {
					pendingCats = editCat(c, pendingCats, { bots: bx.checked });
					drawAll();
				});
				bots.title = 'Продавать вещи этой категории ботам (у каждой вещи есть и своя отметка)';
				bots.appendChild(bx);
				bots.appendChild(make('span', '', 'ботам'));
				row.appendChild(bots);
				rows.push(row);
			}
			box.replaceChildren(...rows);
		}

		// ---------------------------------------------------- the bar of a category

		function drawTabs() {
			const c = currentCat();
			const searching = $('search').value.trim() !== '';
			$('viewTitle').textContent = searching ? 'Поиск по всем предметам' : c.ru;
			const tabs = [];
			if (!searching && c.graded) {
				for (const g of grades) {
					const n = counts(items, saved, pending, c.id, g);
					const b = make('button', g === grade ? 'on' : '');
					b.type = 'button';
					b.appendChild(make('b', '', GRADE_WORDS[g] || g));
					b.appendChild(make('span', '', n.on + ' / ' + n.all));
					b.addEventListener('click', () => {
						grade = g;
						shown = PAGE;
						drawAll();
					});
					tabs.push(b);
				}
			}
			$('grades').replaceChildren(...tabs);
			const chips = [];
			if (!searching && c.subs.length > 1) {
				for (const s of [{ id: '', ru: 'Все' }].concat(c.subs)) {
					const b = make('button', 'chip' + (s.id === sub ? ' on' : ''), s.ru);
					b.type = 'button';
					b.addEventListener('click', () => {
						sub = s.id;
						shown = PAGE;
						drawAll();
					});
					chips.push(b);
				}
			}
			$('subs').replaceChildren(...chips);
		}

		// ---------------------------------------------------- the tiles

		function filter() {
			const c = currentCat();
			return { query: $('search').value, cat, graded: c.graded, grade, sub, only };
		}

		function tile(it) {
			const line = lineFor(it, saved, pending);
			const c = cats.find((x) => x.id === it.cat);
			const catOn = !c || flagFor(c, pendingCats).on;
			const el = make('div', 'tile' + (line.on ? ' on' : '') + (pending.has(it.id) ? ' dirty' : '') + (line.on && !catOn ? ' catoff' : ''));
			const head = make('div', 'head');
			const src = iconSrc(it.icon);
			if (src) {
				const img = make('img', 'ico');
				img.src = src;
				img.alt = '';
				img.loading = 'lazy';
				img.addEventListener('error', () => img.classList.add('none'));
				head.appendChild(img);
			} else {
				head.appendChild(make('span', 'ico none'));
			}
			const what = make('div', 'what');
			const nm = make('div', 'nm', it.name);
			if (it.grade !== 'NONE') nm.appendChild(make('span', 'grade', it.grade));
			what.appendChild(nm);
			what.appendChild(make('div', 'id', 'id ' + it.id + (c ? ' · ' + c.ru : '') + (it.ref ? ' · базовая цена ' + money(it.ref) : '') + (it.lo > 0 ? ' · за адену не ниже ' + money(it.lo) : '') + (it.hi < PRICE_MAX ? ' · не выше ' + money(it.hi) : '')));
			head.appendChild(what);
			const sw = make('input', 'switch');
			sw.type = 'checkbox';
			sw.checked = line.on;
			sw.title = 'Продавать';
			sw.setAttribute('aria-label', it.name + ': продавать');
			sw.addEventListener('change', () => change(it, { on: sw.checked }));
			head.appendChild(sw);
			el.appendChild(head);
			const stats = statLines(it.stats);
			if (stats.length) {
				const st = make('div', 'stats');
				for (const [word, value] of stats.slice(0, 6)) {
					const s = make('span', '', word + ' ');
					s.appendChild(make('b', '', value));
					st.appendChild(s);
				}
				el.appendChild(st);
			}
			if (it.desc) {
				const d = make('div', 'desc', it.desc);
				d.title = it.desc;
				el.appendChild(d);
			}
			const ctl = make('div', 'ctl');
			const price = make('input', 'price');
			price.type = 'text';
			price.inputMode = 'numeric';
			price.value = money(line.price);
			price.setAttribute('aria-label', it.name + ': цена');
			price.addEventListener('change', () => change(it, { price: priceOf(price.value) }));
			ctl.appendChild(price);
			const cur = make('select', 'cur');
			cur.setAttribute('aria-label', it.name + ': валюта');
			const list = currencies(saved, pending);
			if (!list.includes(line.cur)) list.push(line.cur);
			for (const id of list) {
				const o = make('option', '', nameOf(id));
				o.value = String(id);
				o.selected = id === line.cur;
				cur.appendChild(o);
			}
			const more = make('option', '', 'другой предмет…');
			more.value = 'other';
			cur.appendChild(more);
			cur.addEventListener('change', () => {
				if (cur.value !== 'other') {
					change(it, { cur: Number(cur.value) });
					return;
				}
				const typed = window.prompt('Валюта: id предмета или его точное название (например 5575 или Ancient Adena)', '');
				const q = String(typed || '').trim().toLowerCase();
				const found = q ? items.find((x) => String(x.id) === q || x.low === q) : null;
				if (!found) {
					if (q) $('saveRes').textContent = 'Такого предмета нет: ' + typed;
					drawTiles();
					return;
				}
				change(it, { cur: found.id });
			});
			ctl.appendChild(cur);
			const bots = make('label', 'bots');
			const bx = make('input');
			bx.type = 'checkbox';
			bx.checked = line.bots;
			bx.addEventListener('change', () => change(it, { bots: bx.checked }));
			bots.title = line.cur === ADENA ? 'Продавать ботам тоже' : 'Боты покупают только за адену';
			bots.appendChild(bx);
			bots.appendChild(make('span', '', 'ботам'));
			ctl.appendChild(bots);
			el.appendChild(ctl);
			if (line.on && !catOn) el.appendChild(make('div', 'warn', 'Категория выключена — не продаётся'));
			else if (line.on && line.price === 0) el.appendChild(make('div', 'warn', 'Цена 0 — отдаётся даром'));
			if (line.cur === ADENA && it.lo > 0) price.title = 'Не ниже ' + money(it.lo) + ' — половина базовой цены: дешевле сервер не продаёт';
			if (it.hi < PRICE_MAX) price.title = (price.title ? price.title + '. ' : '') + 'Не выше ' + money(it.hi) + ' — предмет покупают пачкой';
			return el;
		}

		function drawTiles() {
			const list = view(items, saved, pending, filter());
			const box = $('tiles');
			const nodes = list.slice(0, shown).map(tile);
			if (!nodes.length) nodes.push(make('div', 'empty', $('search').value.trim() ? 'Ничего не найдено.' : 'В этом разделе предметов нет.'));
			box.replaceChildren(...nodes);
			$('more').hidden = list.length <= shown;
			$('more').textContent = 'Показать ещё (' + (list.length - shown) + ')';
			$('viewCount').textContent = 'Показано ' + Math.min(shown, list.length) + ' из ' + list.length;
			$('allOn').disabled = !list.length;
			$('allOff').disabled = !list.length;
		}

		function drawDirty() {
			const n = pending.size + pendingCats.size;
			$('dirty').textContent = dirtyText(pending, pendingCats);
			$('dirty').className = n ? 'warn' : 'muted';
			$('saveBtn').disabled = busy || !n;
			$('undoBtn').disabled = busy || !n;
		}

		function drawAll() {
			drawCats();
			drawTabs();
			drawTiles();
			drawDirty();
		}

		function change(it, patch) {
			pending = edit(it, saved, pending, patch);
			$('saveRes').textContent = '';
			drawAll();
		}

		function bulk(on) {
			const list = view(items, saved, pending, filter());
			for (const it of list) pending = edit(it, saved, pending, { on });
			$('saveRes').textContent = (on ? 'Включено: ' : 'Выключено: ') + list.length + ' — нажмите «Сохранить»';
			drawAll();
		}

		async function save() {
			const body = saveBody(pending, pendingCats);
			if (!body || busy) return;
			busy = true;
			drawDirty();
			$('saveRes').textContent = 'сохраняю…';
			try {
				const state = await post(STATE_PATH, body);
				if (!state || state.ok !== true) throw new Error(state && state.error ? state.error : 'сервер не принял');
				takeState(state);
				pending = new Map();
				pendingCats = new Map();
				const refused = Array.isArray(state.refused) ? state.refused.length : 0;
				$('saveRes').textContent = 'Сохранено. Окон торговца: ' + (state.lists || 0) + (refused ? '. Не принято строк: ' + refused : '') + '. В игре действует сразу.';
			} catch (e) {
				$('saveRes').textContent = 'Не сохранено: ' + (e && e.message ? e.message : e);
			}
			busy = false;
			drawAll();
		}

		async function load() {
			try {
				const [state, catalog] = await Promise.all([get(STATE_PATH), get(CATALOG_PATH)]);
				items = itemsOf(catalog.items);
				byId = new Map(items.map((it) => [it.id, it]));
				takeState(state);
				conn('предметов: ' + items.length, false);
				drawAll();
			} catch (e) {
				conn('нет связи с сервером: ' + (e && e.message ? e.message : e), true);
			}
		}

		let typing = 0;
		$('search').addEventListener('input', () => {
			clearTimeout(typing);
			typing = setTimeout(() => {
				shown = PAGE;
				drawTabs();
				drawTiles();
			}, 150);
		});
		$('only').addEventListener('change', () => {
			only = $('only').value;
			shown = PAGE;
			drawTiles();
		});
		$('more').addEventListener('click', () => {
			shown += PAGE;
			drawTiles();
		});
		$('allOn').addEventListener('click', () => bulk(true));
		$('allOff').addEventListener('click', () => bulk(false));
		$('saveBtn').addEventListener('click', save);
		$('undoBtn').addEventListener('click', () => {
			pending = new Map();
			pendingCats = new Map();
			$('saveRes').textContent = 'Изменения отменены';
			drawAll();
		});
		window.addEventListener('beforeunload', (e) => {
			if (pending.size + pendingCats.size) {
				e.preventDefault();
				e.returnValue = '';
			}
		});
		load();
	}

	if (typeof window !== 'undefined' && typeof document !== 'undefined') startPage();
	return api;
})();

if (typeof module !== 'undefined' && module.exports) module.exports = GmShopPage;
