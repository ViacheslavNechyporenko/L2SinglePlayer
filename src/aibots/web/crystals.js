// ADR-0103 (owner quiz 24.12): the page "what the bots break into crystals by themselves". The owner marks pieces of gear by grade
// (D, C, B, A, S) and category (weapons, armor, jewels); a piece outside the list is broken only by the order of a live player.
// POST /api/ai/crystals/list - the rows with the marks, POST /api/ai/crystals/save - the whole list at once, POST
// /api/ai/crystals/reload - the file read again; every request carries the header X-AiMap. The icons are the files of the project
// (icons\<name>.png, icons\index.json: item id -> name; kb\tools\gen_item_icons.py).
// Server values go into the page as text only (textContent), never as markup. The pure part runs under Node
// (tools\map_page_test\crystals_check.js); the page part starts only in a browser.
'use strict';

const CrystalsPage = (function () {
	const LIST_PATH = '/api/ai/crystals/list';
	const SAVE_PATH = '/api/ai/crystals/save';
	const RELOAD_PATH = '/api/ai/crystals/reload';
	const ICONS_INDEX = 'icons/index.json';
	const GRADES = ['D', 'C', 'B', 'A', 'S'];
	const CATS = ['weapon', 'armor', 'jewel'];
	const CAT_TITLES = { weapon: 'Оружие', armor: 'Броня', jewel: 'Бижутерия' };
	// The groups inside a category, in the order of the page: a weapon by its kind, armor and jewels by the slot.
	const GROUPS = {
		weapon: [['SWORD1H', 'Мечи'], ['SWORD2H', 'Двуручные мечи'], ['BLUNT1H', 'Дубины'], ['BLUNT2H', 'Двуручные дубины'], ['DAGGER', 'Кинжалы'], ['BOW', 'Луки'], ['POLE', 'Копья'], ['FIST', 'Кастеты'], ['DUAL', 'Парные мечи'], ['MAGIC', 'Оружие магов'], ['', 'Прочее']],
		armor: [['head', 'Шлемы'], ['chest', 'Верх и цельные'], ['legs', 'Низ'], ['gloves', 'Перчатки'], ['feet', 'Сапоги'], ['shield', 'Щиты'], ['', 'Прочее']],
		jewel: [['neck', 'Ожерелья'], ['ear', 'Серьги'], ['finger', 'Кольца'], ['', 'Прочее']]
	};

	/** A row of the server as the page keeps it; a row without a whole id, a name, a known grade or category - null. */
	function rowOf(r) {
		if (!r || typeof r !== 'object') return null;
		const id = Number(r.id);
		if (!Number.isInteger(id) || id <= 0 || typeof r.name !== 'string' || !r.name) return null;
		if (!GRADES.includes(r.grade) || !CATS.includes(r.cat)) return null;
		return { id, name: r.name, grade: r.grade, cat: r.cat, slot: typeof r.slot === 'string' ? r.slot : '', kind: typeof r.kind === 'string' ? r.kind : '', on: r.on === true };
	}

	function rowsOf(items) {
		return (Array.isArray(items) ? items : []).map(rowOf).filter((r) => r !== null);
	}

	/** The key of a row's group inside its category: the weapon kind or the slot; an unknown one - '' ("the rest"). */
	function groupKey(row) {
		const key = row.cat === 'weapon' ? row.kind : row.slot;
		return GROUPS[row.cat].some((g) => g[0] === key) ? key : '';
	}

	/** Does the row pass the search line (a part of the name in any case, or the id)? An empty line passes all. */
	function matches(row, query) {
		const q = String(query || '').trim().toLowerCase();
		return !q || row.name.toLowerCase().includes(q) || String(row.id) === q;
	}

	/** The rows of one grade as the page shows them: [{cat, title, groups: [{key, title, rows}]}], empty groups and categories left out. */
	function sections(rows, grade, query) {
		const out = [];
		for (const cat of CATS) {
			const groups = [];
			for (const [key, title] of GROUPS[cat]) {
				const list = rows.filter((r) => r.grade === grade && r.cat === cat && groupKey(r) === key && matches(r, query));
				if (list.length) groups.push({ key, title, rows: list });
			}
			if (groups.length) out.push({ cat, title: CAT_TITLES[cat], groups });
		}
		return out;
	}

	/** How many rows of a grade (and of a category, when given) there are and how many are marked: {all, on}. */
	function count(rows, marked, grade, cat) {
		let all = 0;
		let on = 0;
		for (const r of rows) {
			if (r.grade !== grade || (cat && r.cat !== cat)) continue;
			all++;
			if (marked.has(r.id)) on++;
		}
		return { all, on };
	}

	/** The ids the server holds as marked. */
	function markedOf(rows) {
		return new Set(rows.filter((r) => r.on).map((r) => r.id));
	}

	/** The default marks of the server's answer: the ids of its "defaults" that are rows of the page. */
	function defaultsOf(rows, defaults) {
		const known = new Set(rows.map((r) => r.id));
		return new Set((Array.isArray(defaults) ? defaults : []).map(Number).filter((id) => Number.isInteger(id) && known.has(id)));
	}

	/** How many marks differ from the saved ones (plus one for the main switch). */
	function changes(saved, marked, savedEnabled, enabled) {
		let n = savedEnabled === enabled ? 0 : 1;
		for (const id of marked) if (!saved.has(id)) n++;
		for (const id of saved) if (!marked.has(id)) n++;
		return n;
	}

	/** The body of the save POST: the main switch and the whole list, sorted. */
	function saveBody(enabled, marked) {
		return { enabled: enabled === true, list: Array.from(marked).sort((a, b) => a - b) };
	}

	/** The state of the server in one Russian line. */
	function stateLine(c) {
		if (!c || typeof c !== 'object') return 'Состояние неизвестно: сервер его не отдал.';
		const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : '—');
		let line = (c.enabled === true ? 'Боты бьют вещи из списка сами' : 'Боты сами ничего не бьют') + '. В списке: ' + num(c.listed) + '. Заказов игроков в работе: ' + num(c.orders) + '.';
		if (c.read) line += ' Файл прочитан ' + String(c.read) + '.';
		if (c.error) line += ' Ошибка файла: ' + String(c.error) + '.';
		return line;
	}

	/** The address of a row's icon by icons\index.json ({icons: {id: name}}); no icon - '' (the page shows a grey square). */
	function iconOf(index, id) {
		const name = index && typeof index === 'object' && index.icons && typeof index.icons === 'object' ? index.icons[String(id)] : null;
		return typeof name === 'string' && /^[a-z0-9_.'-]+$/.test(name) && !name.includes('..') ? 'icons/' + encodeURIComponent(name) + '.png' : '';
	}

	const api = { LIST_PATH, SAVE_PATH, RELOAD_PATH, ICONS_INDEX, GRADES, CATS, CAT_TITLES, GROUPS, rowOf, rowsOf, groupKey, matches, sections, count, markedOf, changes, saveBody, stateLine, iconOf, defaultsOf };

	// ------------------------------------------------------------ the page (browser only)

	function startPage() {
		const $ = (id) => document.getElementById(id);
		let rows = [];
		let defaults = new Set();
		let icons = null;
		let saved = new Set();
		let marked = new Set();
		let savedEnabled = true;
		let enabled = true;
		let grade = GRADES[0];
		let busy = false;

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

		function result(ok, line) {
			const res = $('saveRes');
			res.className = 'res' + (ok === true ? ' ok' : ok === false ? ' bad' : '');
			text(res, line);
		}

		function conn(ok, line) {
			const el = $('conn');
			el.className = ok ? '' : 'err';
			text(el, line);
		}

		// ---------------------------------------------------- what depends on the marks (no rebuild of the tiles)

		function renderCounts() {
			for (const g of GRADES) {
				const c = count(rows, marked, g, null);
				text($('tabCount' + g), c.on + ' из ' + c.all);
			}
			for (const el of document.querySelectorAll('[data-count-cat]')) {
				const c = count(rows, marked, grade, el.dataset.countCat);
				text(el, 'выбрано ' + c.on + ' из ' + c.all);
			}
			const n = changes(saved, marked, savedEnabled, enabled);
			$('saveBtn').disabled = busy || n === 0;
			$('undoBtn').disabled = busy || n === 0;
			text($('dirty'), n === 0 ? 'Изменений нет.' : 'Не сохранено изменений: ' + n + '.');
			$('dirty').className = n === 0 ? 'muted' : 'warn';
			$('enabled').checked = enabled;
			text($('enabledWord'), enabled ? 'Боты бьют вещи из списка сами' : 'Боты сами ничего не бьют (список сохраняется)');
		}

		function paint(tile, on) {
			tile.classList.toggle('on', on);
			tile.setAttribute('aria-pressed', on ? 'true' : 'false');
		}

		function setMark(id, on) {
			if (on) marked.add(id);
			else marked.delete(id);
		}

		// ---------------------------------------------------- the tiles of the chosen grade

		function tileOf(row) {
			const tile = make('button', 'tile');
			tile.type = 'button';
			tile.dataset.id = String(row.id);
			tile.title = row.name + ' (id ' + row.id + ')';
			const src = iconOf(icons, row.id);
			if (src) {
				const img = make('img', 'ico');
				img.alt = '';
				img.width = 32;
				img.height = 32;
				img.loading = 'lazy';
				img.addEventListener('error', () => img.replaceWith(make('span', 'ico none')), { once: true });
				img.src = src;
				tile.appendChild(img);
			} else {
				tile.appendChild(make('span', 'ico none'));
			}
			tile.appendChild(make('span', 'nm', row.name));
			paint(tile, marked.has(row.id));
			tile.addEventListener('click', () => {
				setMark(row.id, !marked.has(row.id));
				paint(tile, marked.has(row.id));
				renderCounts();
			});
			return tile;
		}

		function massButton(label, box, on) {
			const btn = make('button', 'small', label);
			btn.type = 'button';
			btn.addEventListener('click', () => {
				for (const tile of box.querySelectorAll('.tile')) {
					setMark(Number(tile.dataset.id), on);
					paint(tile, on);
				}
				renderCounts();
			});
			return btn;
		}

		function renderGrade() {
			const host = $('list');
			host.textContent = '';
			for (const g of GRADES) $('tab' + g).classList.toggle('on', g === grade);
			const parts = sections(rows, grade, $('search').value);
			if (!parts.length) {
				host.appendChild(make('p', 'muted', rows.length ? 'По этой строке поиска в грейде ' + grade + ' ничего нет.' : 'Список вещей пуст: сервер его не отдал.'));
			}
			for (const part of parts) {
				const sec = make('section', 'card wide cat');
				const head = make('div', 'cathead');
				head.appendChild(make('h2', null, part.title + ' · ' + grade));
				const cnt = make('span', 'muted');
				cnt.dataset.countCat = part.cat;
				head.appendChild(cnt);
				head.appendChild(massButton('Выбрать показанное', sec, true));
				head.appendChild(massButton('Снять показанное', sec, false));
				sec.appendChild(head);
				for (const group of part.groups) {
					const box = make('div', 'group');
					const gh = make('div', 'grouphead');
					gh.appendChild(make('h3', null, group.title + ' (' + group.rows.length + ')'));
					gh.appendChild(massButton('все', box, true));
					gh.appendChild(massButton('ни одного', box, false));
					box.appendChild(gh);
					const grid = make('div', 'tiles');
					for (const row of group.rows) grid.appendChild(tileOf(row));
					box.appendChild(grid);
					sec.appendChild(box);
				}
				host.appendChild(sec);
			}
			renderCounts();
		}

		// ---------------------------------------------------- the server

		function take(j) {
			rows = rowsOf(j.items);
			saved = markedOf(rows);
			defaults = defaultsOf(rows, j.defaults);
			$('defBtn').disabled = defaults.size === 0;
			marked = new Set(saved);
			savedEnabled = !j.crystals || j.crystals.enabled !== false;
			enabled = savedEnabled;
			text($('stateLine'), stateLine(j.crystals));
			text($('fileErr'), j.crystals && j.crystals.error ? 'Ошибка файла списка: ' + j.crystals.error : '');
			renderGrade();
		}

		async function load(note) {
			busy = true;
			renderCounts();
			try {
				if (icons === null) {
					try {
						const r = await fetch(ICONS_INDEX, { cache: 'no-store' });
						icons = r.ok ? await r.json() : {};
					} catch (e) {
						icons = {};
					}
				}
				const j = await post(LIST_PATH, {});
				busy = false;
				take(j);
				conn(true, 'сервер на связи');
				if (note) result(true, note);
			} catch (e) {
				busy = false;
				renderCounts();
				conn(false, 'нет связи с сервером');
				result(false, 'Список не получен: ' + e.message);
			}
		}

		async function save() {
			if (busy) return;
			busy = true;
			renderCounts();
			result(null, 'Сохраняю…');
			try {
				const j = await post(SAVE_PATH, saveBody(enabled, marked));
				if (j.ok !== true) throw new Error(j.error || 'сервер отказал');
				const warn = j.error ? ' Замечание сервера: ' + j.error + '.' : '';
				busy = false;
				await load('Сохранено. Боты уже работают по новому списку.' + warn);
			} catch (e) {
				busy = false;
				renderCounts();
				result(false, 'Не сохранено: ' + e.message);
			}
		}

		async function reload() {
			if (busy) return;
			if (changes(saved, marked, savedEnabled, enabled) > 0 && !window.confirm('Несохранённые отметки пропадут. Перечитать файл?')) return;
			busy = true;
			renderCounts();
			try {
				const j = await post(RELOAD_PATH, {});
				busy = false;
				await load(j.error ? 'Файл прочитан с ошибкой: ' + j.error : 'Файл перечитан.');
			} catch (e) {
				busy = false;
				renderCounts();
				result(false, 'Не перечитано: ' + e.message);
			}
		}

		for (const g of GRADES) {
			$('tab' + g).addEventListener('click', () => {
				grade = g;
				renderGrade();
				window.scrollTo(0, 0);
			});
		}
		$('search').addEventListener('input', renderGrade);
		$('enabled').addEventListener('change', () => {
			enabled = $('enabled').checked;
			renderCounts();
		});
		$('saveBtn').addEventListener('click', save);
		$('undoBtn').addEventListener('click', () => {
			marked = new Set(saved);
			enabled = savedEnabled;
			result(null, '');
			renderGrade();
		});
		$('defBtn').addEventListener('click', () => {
			if (busy || defaults.size === 0) return;
			if (!window.confirm('Поставить отметки как в списке по умолчанию (' + defaults.size + ' вещей)? Ваши отметки заменятся; на сервер это уйдёт только после «Сохранить».')) return;
			marked = new Set(defaults);
			result(null, 'Отметки — как по умолчанию. Нажмите «Сохранить».');
			renderGrade();
		});
		$('reloadBtn').addEventListener('click', reload);
		window.addEventListener('beforeunload', (e) => {
			if (changes(saved, marked, savedEnabled, enabled) > 0) {
				e.preventDefault();
				e.returnValue = '';
			}
		});
		load('');
	}

	if (typeof window !== 'undefined' && typeof document !== 'undefined') startPage();
	return api;
})();

if (typeof module !== 'undefined' && module.exports) module.exports = CrystalsPage;
