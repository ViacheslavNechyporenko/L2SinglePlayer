/* The tab "Statistics" of the page "Rating": races, roles, classes, averages, levels (counted from /api/rank) and the days of
   /api/rank/history - one record a day, the days without the server are a gap in the lines. */
(() => {
	'use strict';
	const { $, fmt, className, el, link, RACES, ROLES, ofWho } = window.RANK;
	const COLORS = { HUMAN: '#338ced', ORC: '#e76624', ELF: '#00a888', DWARF: '#d28e05', DARK_ELF: '#e24d8b' };
	const ONE = '#338ced';
	const LEVELS = [[1, 19], [20, 39], [40, 51], [52, 60], [61, 75], [76, 99]];
	const BLOCKS = { race: 'Расы', role: 'Роли', cls: 'Классы' };
	const num = (n, digits) => Number(n || 0).toLocaleString('ru-RU', { minimumFractionDigits: digits, maximumFractionDigits: digits });
	const pct = (part, all) => num(all ? part * 100 / all : 0, 1) + '%';
	const short = (n) => (n >= 1e9 ? num(n / 1e9, 1) + ' млрд' : n >= 1e6 ? num(n / 1e6, 1) + ' млн' : n >= 1e4 ? num(n / 1e3, 0) + ' тыс.' : num(n, 0));
	const title = { race: (k) => (RACES[k] || [0, '—'])[1], role: (k) => ROLES[k], cls: className };

	let last = null; // { rank, who }
	let days = [];
	let asked = 0;
	let cmp = 'race';
	let order = { col: 'n', desc: true };

	const groups = (people, key) => {
		const m = new Map();
		for (const r of people) {
			if (!m.has(r[key])) m.set(r[key], []);
			m.get(r[key]).push(r);
		}
		return [...m].sort((x, y) => y[1].length - x[1].length);
	};
	// The link opens the top of this group only (the filters chosen before are dropped).
	const open = (key, k) => {
		const a = el('a', 'pick1', title[key](k));
		a.href = link('level', { race: '', role: '', cls: '', [key]: k, who: last.who });
		return a;
	};
	const bar = (part, max) => {
		const i = el('i');
		i.style.width = (max ? part * 100 / max : 0) + '%';
		return el('td', 'share', i);
	};
	const cell = (t, cls = 'num') => el('td', cls, t);
	const row = (...c) => el('tr', '', ...c);
	const table = (id, heads, rows) => {
		const none = el('td', 'empty', 'Никого нет.');
		none.colSpan = heads.length;
		$(id).replaceChildren(el('thead', '', el('tr', '', ...heads.map((h) => (h instanceof Node ? h : el('th', h.startsWith('#') ? 'num' : '', h.replace('#', '')))))), el('tbody', '', ...(rows.length ? rows : [row(none)])));
	};

	function races(people) {
		const list = groups(people, 'race');
		table('tRace', ['Раса', '#Сколько', '#От всех', ''], list.map(([k, v]) => row(el('td', '', open('race', k)), cell(fmt(v.length)), cell(pct(v.length, people.length)), bar(v.length, list[0][1].length))));
	}

	function levels(people) {
		table('tLvl', ['Раса', ...LEVELS.map(([a, b]) => '#' + (b === 99 ? a + '+' : a + '–' + b))], groups(people, 'race').map(([k, v]) => row(el('td', '', open('race', k)), ...LEVELS.map(([a, b]) => {
			const n = v.filter((r) => r.lvl >= a && r.lvl <= b).length;
			if (!n) return cell('—', 'num zero');
			const td = el('td', 'num heat', fmt(n) + ' ', el('small', '', pct(n, v.length)));
			td.style.backgroundColor = 'rgba(51, 140, 237, ' + (0.08 + 0.5 * n / v.length).toFixed(2) + ')';
			return td;
		}))));
	}

	function roles(people) {
		const byRace = Object.fromEntries(groups(people, 'race'));
		const list = groups(people, 'role');
		const names = Object.keys(RACES).filter((r) => byRace[r]);
		table('tRole', ['Роль', '#Сколько', '#От всех', '', ...names.map((r) => '#' + RACES[r][1])], list.map(([k, v]) => row(el('td', '', open('role', k)), cell(fmt(v.length)), cell(pct(v.length, people.length)), bar(v.length, list[0][1].length), ...names.map((r) => {
			const n = v.filter((x) => x.race === r).length;
			return n ? cell(pct(n, byRace[r].length)) : cell('—', 'num zero');
		}))));
	}

	function classes(people) {
		const byRace = Object.fromEntries(groups(people, 'race'));
		const none = people.filter((r) => r.role === 'none');
		const list = groups(people.filter((r) => r.role !== 'none'), 'cls');
		const max = Math.max(none.length, list.length ? list[0][1].length : 0);
		const rows = list.map(([k, v]) => row(el('td', '', open('cls', k)), cell(title.race(v[0].race), ''), cell(fmt(v.length)), cell(pct(v.length, people.length)), cell(pct(v.length, byRace[v[0].race].length)), bar(v.length, max)));
		if (none.length) rows.unshift(row(el('td', '', open('role', 'none')), cell('все', ''), cell(fmt(none.length)), cell(pct(none.length, people.length)), cell('—', 'num zero'), bar(none.length, max)));
		table('tCls', ['Класс', 'Раса', '#Сколько', '#От всех', '#От своей расы', ''], rows);
	}

	const CMP = {
		name: ['Кто'],
		n: ['Сколько', (x) => fmt(x.n)],
		lvl: ['Уровень', (x) => num(x.lvl, 1)],
		adena: ['Адена', (x) => fmt(Math.round(x.adena))],
		pvp: ['PvP', (x) => num(x.pvp, 2)],
		pk: ['PK', (x) => num(x.pk, 2)],
	};

	function compare(people) {
		for (const b of $('cmp').children) {
			b.classList.toggle('on', b.dataset.key === cmp);
			b.setAttribute('aria-pressed', b.dataset.key === cmp);
		}
		const list = groups(people, cmp).map(([k, v]) => {
			const x = { k, name: title[cmp](k), n: v.length };
			for (const c of ['lvl', 'adena', 'pvp', 'pk']) x[c] = v.reduce((s, r) => s + r[c], 0) / v.length;
			return x;
		});
		list.sort((x, y) => (order.desc ? -1 : 1) * (order.col === 'name' ? x.name.localeCompare(y.name, 'ru') : x[order.col] - y[order.col]));
		const heads = Object.entries(CMP).map(([c, [t]]) => {
			const on = order.col === c;
			const b = el('button', 'sort', t + (on ? (order.desc ? ' ▼' : ' ▲') : ''));
			b.type = 'button';
			b.addEventListener('click', () => {
				order = { col: c, desc: on ? !order.desc : c !== 'name' };
				compare(people);
			});
			const th = el('th', c === 'name' ? '' : 'num', b);
			if (on) th.setAttribute('aria-sort', order.desc ? 'descending' : 'ascending');
			return th;
		});
		table('tCmp', heads, list.map((x) => row(el('td', '', open(cmp, x.k)), ...Object.entries(CMP).slice(1).map(([, [, text]]) => cell(text(x))))));
	}

	// ---------------------------------------------------------------- the history

	const svg = (tag, attrs, text) => {
		const e = document.createElementNS('http://www.w3.org/2000/svg', tag);
		for (const [k, v] of Object.entries(attrs)) e.setAttribute(k, v);
		if (text !== undefined) e.textContent = text;
		return e;
	};
	const time = (day) => Date.parse(day + 'T00:00:00Z');
	const date = (day) => day.slice(8, 10) + '.' + day.slice(5, 7);

	function step(max) {
		const p = 10 ** Math.floor(Math.log10(max / 2));
		return [1, 2, 5, 10].map((k) => k * p).find((s) => max / s <= 3) || max;
	}

	// One chart: series - [name, colour, the values of the days (null - no value)].
	function chart(name, series, text, H) {
		const W = H > 100 ? 460 : 250;
		const L = H > 100 ? 58 : 34;
		const box = el('div', 'chart', el('div', 't', name));
		const values = series.flatMap((s) => s[2]).filter((v) => v !== null);
		if (series.length > 1) {
			box.append(el('div', 'legend', ...series.map(([n, color, v]) => {
				const k = el('span', 'key');
				k.style.background = color;
				return el('span', '', k, n + ' ' + (v.at(-1) === null ? '—' : text(v.at(-1))));
			})));
		} else {
			box.firstChild.append(el('b', '', series[0][2].at(-1) === null ? '—' : text(series[0][2].at(-1))));
		}
		const s = svg('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': name });
		const high = Math.max(...values, 1);
		const st = step(high);
		const top = Math.ceil(high / st - 1e-9) * st;
		const t0 = time(days[0].day);
		const t1 = time(days.at(-1).day);
		const x = (d) => (t1 === t0 ? (L + W - 8) / 2 : L + (time(d.day) - t0) * (W - 8 - L) / (t1 - t0));
		const y = (v) => H - 20 - v * (H - 28) / top;
		for (let v = 0; v <= top + st / 2; v += st) {
			s.append(svg('line', { x1: L, x2: W, y1: y(v), y2: y(v), stroke: '#2f3a4a' }), svg('text', { x: L - 6, y: y(v) + 4, 'text-anchor': 'end' }, text(v)));
		}
		s.append(svg('text', { x: x(days[0]), y: H - 4, 'text-anchor': t1 === t0 ? 'middle' : 'start' }, date(days[0].day)));
		if (t1 !== t0) s.append(svg('text', { x: W - 8, y: H - 4, 'text-anchor': 'end' }, date(days.at(-1).day)));
		for (const [, color, v] of series) {
			let d = '';
			let from = null; // the day before, if the line goes on from it
			days.forEach((day, i) => {
				if (v[i] === null) {
					from = null;
					return;
				}
				d += (from !== null && time(day.day) - from <= 864e5 ? 'L' : 'M') + x(day).toFixed(1) + ' ' + y(v[i]).toFixed(1);
				from = time(day.day);
				const joined = [i - 1, i + 1].some((j) => days[j] && v[j] !== null && Math.abs(time(days[j].day) - from) <= 864e5);
				if (!joined || i === days.length - 1) s.append(svg('circle', { cx: x(day), cy: y(v[i]), r: 4, fill: color, stroke: '#1a212c', 'stroke-width': 2 }));
			});
			s.append(svg('path', { d, fill: 'none', stroke: color, 'stroke-width': 2, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' }));
		}
		const cross = svg('line', { y1: 8, y2: H - 20, stroke: '#8d99aa', visibility: 'hidden' });
		s.append(cross);
		s.addEventListener('pointermove', (e) => {
			const r = s.getBoundingClientRect();
			const at = (e.clientX - r.left) * W / r.width;
			const i = days.reduce((best, d, j) => (Math.abs(x(d) - at) < Math.abs(x(days[best]) - at) ? j : best), 0);
			for (const k of ['x1', 'x2']) cross.setAttribute(k, x(days[i]));
			cross.setAttribute('visibility', 'visible');
			$('tip').replaceChildren(el('div', 'muted', date(days[i].day)), ...series.map(([n, color, v]) => {
				const k = el('span', 'key');
				k.style.background = color;
				return el('div', '', k, el('b', '', v[i] === null ? '—' : text(v[i])), ' ' + n);
			}));
			$('tip').hidden = false;
			const w = $('tip').offsetWidth;
			$('tip').style.left = (e.clientX + 16 + w > innerWidth ? e.clientX - 16 - w : e.clientX + 16) + 'px';
			$('tip').style.top = Math.min(e.clientY + 12, innerHeight - $('tip').offsetHeight - 8) + 'px';
		});
		s.addEventListener('pointerleave', () => {
			cross.setAttribute('visibility', 'hidden');
			$('tip').hidden = true;
		});
		box.append(s);
		return box;
	}

	function history(who) {
		$('tip').hidden = true;
		$('histNote').textContent = !days.length ? 'Первая запись появится через минуту после запуска сервера.'
			: 'Сервер записывает итоги раз в день. ' + (days.length === 1 ? 'Пока записан один день, линии появятся со второго дня.' : 'Дни, когда сервер был выключен, — разрыв в линии.');
		if (!days.length) {
			for (const id of ['charts', 'roleCharts', 'tHist']) $(id).replaceChildren();
			return;
		}
		const of = days.map((d) => d[who]);
		const share = (key, k) => of.map((g) => (g.sum[0] ? ((g[key][k] || [0])[0]) * 100 / g.sum[0] : null));
		const mean = (i) => of.map((g) => (g.sum[0] ? g.sum[i] / g.sum[0] : null));
		const percent = (v) => num(v, v % 1 ? 1 : 0) + '%';
		$('charts').replaceChildren(
			chart('Доля рас, %', Object.keys(RACES).map((k) => [RACES[k][1], COLORS[k], share('race', k)]), percent, 200),
			chart('Средний уровень', [['уровень', ONE, mean(1)]], (v) => num(v, v % 1 ? 1 : 0), 200),
			chart('Средняя адена на персонажа', [['адена', ONE, mean(2)]], short, 200),
		);
		$('roleCharts').replaceChildren(...Object.keys(ROLES).map((k) => chart(ROLES[k], [[ROLES[k], ONE, share('role', k)]], percent, 90)));
		table('tHist', ['День', '#Всего', '#Уровень', '#Адена', '#PvP всего', '#PK всего', ...Object.values(RACES).map((r) => '#' + r[1]), ...Object.values(ROLES).map((r) => '#' + r)], days.map((d, i) => {
			const g = of[i];
			const n = g.sum[0];
			return row(cell(d.day.split('-').reverse().join('.'), ''), cell(fmt(n)), cell(num(n ? g.sum[1] / n : 0, 1)), cell(fmt(Math.round(n ? g.sum[2] / n : 0))), cell(fmt(g.sum[3])), cell(fmt(g.sum[4])),
				...Object.keys(RACES).map((k) => cell(pct((g.race[k] || [0])[0], n))), ...Object.keys(ROLES).map((k) => cell(pct((g.role[k] || [0])[0], n))));
		}).reverse());
	}

	async function loadDays() {
		if (Date.now() < asked + 60000) return;
		asked = Date.now();
		try {
			const a = await fetch('api/rank/history');
			const r = await a.json();
			if (!a.ok || r.error) throw new Error(r.error || 'код ' + a.status);
			days = r.days.sort((x, y) => (x.day < y.day ? -1 : 1));
			history(last.who);
		} catch (e) {
			$('histNote').textContent = 'История не загрузилась: ' + e.message;
		}
	}

	for (const [k, t] of Object.entries(BLOCKS)) {
		const b = el('button', '', t);
		b.type = 'button';
		b.dataset.key = k;
		b.addEventListener('click', () => {
			cmp = k;
			compare(last.rank.people.filter(ofWho(last.who)));
		});
		$('cmp').append(b);
	}

	window.RANK.stats = (rank, who) => {
		last = { rank, who };
		const people = rank.people.filter(ofWho(who));
		races(people);
		levels(people);
		roles(people);
		classes(people);
		compare(people);
		history(who);
		loadDays();
	};
})();
