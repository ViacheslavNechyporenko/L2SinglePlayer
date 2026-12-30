/* The page "Rating": /api/rank gives all the characters (online or not) and the clans, counted once in 10 minutes; the tops and the
   filters are made here, the tab "Statistics" - in rank_stat.js, the window with the things - in rank_inv.js. The tab, the filters and the open clan live in the address: #level&race=DWARF, #clans&clan=Name. */
(() => {
	'use strict';
	const $ = (id) => document.getElementById(id);
	const fmt = (n) => Number(n || 0).toLocaleString('ru-RU');
	const className = (c) => String(c || '').toLowerCase().split('_').map((w) => w.charAt(0).toUpperCase() + w.slice(1)).join(' ');
	const el = (tag, cls, ...kids) => {
		const e = document.createElement(tag);
		if (cls) e.className = cls;
		e.append(...kids);
		return e;
	};

	// One character of a race / the race; the order gives the colours of the charts and never changes.
	const RACES = {
		HUMAN: ['Человек', 'Люди'],
		ORC: ['Орк', 'Орки'],
		ELF: ['Эльф', 'Эльфы'],
		DWARF: ['Гном', 'Гномы'],
		DARK_ELF: ['Тёмный эльф', 'Тёмные эльфы'],
	};
	const ROLES = {
		tank: 'Танки',
		melee: 'Воины ближнего боя',
		rogue: 'Разбойники',
		dagger: 'Кинжальщики',
		archer: 'Лучники',
		mage: 'Маги',
		summoner: 'Призыватели',
		healer: 'Лекари',
		support: 'Поддержка',
		spoiler: 'Спойлеры',
		crafter: 'Крафтеры',
		none: 'Без профессии',
	};
	// The places in a clan, the highest first (AiMapRank.post).
	const POSTS = { leader: 'Глава', officer: 'Офицер', captain: 'Капитан', member: 'Рядовой', academy: 'Ученик академии' };
	const postOf = (r) => (Object.keys(POSTS).indexOf(r.post) + 1) || 99;
	const WHO = { all: 'Все', bots: 'Боты', live: 'Живые' };
	const ofWho = (who) => (r) => who === 'all' || r.human === (who === 'live');

	// A column: the title, the text, is it a number, what to sort by (the field of the same name if not given).
	const COLS = {
		lvl: ['Уровень', (r) => fmt(r.lvl), true],
		cls: ['Класс', (r) => className(r.cls), false, (r) => className(r.cls)],
		race: ['Раса', (r) => (RACES[r.race] || ['—'])[0], false, (r) => (RACES[r.race] || ['—'])[0]],
		clan: ['Клан', (r) => (r.clan ? clanLink(r.clan) : '—'), false, (r) => r.clan],
		post: ['Звание', (r) => POSTS[r.post] || '—', false, postOf],
		pvp: ['PvP', (r) => fmt(r.pvp), true],
		pk: ['PK', (r) => fmt(r.pk), true],
		kills: ['PvP / PK', (r) => fmt(r.pvp) + ' / ' + fmt(r.pk), true, (r) => r.pvp * 1e6 + r.pk],
		adena: ['Адена', (r) => fmt(r.adena), true],
		leader: ['Глава', (r) => r.leader || '—'],
		members: ['Людей', (r) => fmt(r.members), true],
		rep: ['Репутация', (r) => fmt(r.rep), true],
	};
	// A rating: the button, the columns after the name, the main column, the hint.
	const PEOPLE = 'Боты и живые игроки, в том числе не в игре. Живые выделены голубым. Нажмите на имя, чтобы увидеть персонажа на карте.';
	const TABS = {
		level: ['Уровень', ['lvl', 'kills', 'race', 'cls', 'clan'], 'lvl', PEOPLE],
		pvp: ['PvP', ['pvp', 'lvl', 'race', 'clan'], 'pvp', PEOPLE],
		pk: ['PK', ['pk', 'lvl', 'race', 'clan'], 'pk', PEOPLE],
		clans: ['Кланы', ['lvl', 'leader', 'members', 'rep', 'pvp', 'pk', 'adena'], 'lvl', 'Обычный порядок: уровень, затем репутация, число людей, адена. Адена — казна клана, PvP и PK — сумма всех участников. Нажмите на клан, чтобы увидеть его людей.'],
		adena: ['Адена', ['adena', 'lvl', 'race', 'clan'], 'adena', PEOPLE + ' Адена — сумка и склад вместе.'],
		stats: ['Статистика'],
	};

	// The people of one clan, opened from the tab "Clans".
	const MEMBERS = ['Кланы', ['post', 'lvl', 'cls', 'race', 'pvp', 'pk', 'adena'], 'post', 'Обычный порядок: звание, затем уровень. Капитан — командир гвардии или рыцарей. ' + PEOPLE + ' Адена — сумка и склад вместе.'];

	const TOP = 100;
	const SORT_HINT = ' Нажмите на заголовок колонки, чтобы отсортировать по ней, на «Место» — чтобы вернуть обычный порядок.';
	let rank = null;
	let sort = null; // { col, desc } - null is the order of the rating itself
	let next = 0;
	let tab;
	let clan; // the clan opened in the tab "Clans", '' - the list of the clans
	let f; // the filters: who, race, role, cls ('' - any)

	function readHash() {
		const q = new URLSearchParams(location.hash.slice(1).replace(/^([^&]*)/, 'tab=$1'));
		const was = tab + ' ' + clan;
		tab = Object.hasOwn(TABS, q.get('tab')) ? q.get('tab') : 'level';
		clan = (tab === 'clans' && q.get('clan')) || '';
		f = { who: Object.hasOwn(WHO, q.get('who')) ? q.get('who') : 'all', race: q.get('race') || '', role: q.get('role') || '', cls: q.get('cls') || '' };
		return was !== tab + ' ' + clan;
	}

	function link(id, set) {
		const q = new URLSearchParams();
		for (const [k, v] of Object.entries({ ...f, ...set })) if (v && v !== 'all') q.set(k, v);
		return '#' + id + (q.size ? '&' + q : '');
	}

	function clanLink(name) {
		const a = el('a', 'pick1', name);
		a.href = link('clans', { clan: name });
		a.title = 'Люди клана';
		return a;
	}

	const matches = () => rank.people.filter((r) => ofWho(f.who)(r) && (!f.race || r.race === f.race) && (!f.role || r.role === f.role) && (!f.cls || r.cls === f.cls));

	// The rows of the open rating in its own order: by the main number, then level, then name; PvP and PK - without zeros.
	function usualRows() {
		if (clan) return rank.people.filter((r) => r.clan === clan).sort((x, y) => postOf(x) - postOf(y) || y.lvl - x.lvl || (x.name < y.name ? -1 : 1));
		if (tab === 'clans') return [...rank.clans];
		const by = TABS[tab][2];
		return matches().filter((r) => (by !== 'pvp' && by !== 'pk') || r[by] > 0).sort((x, y) => y[by] - x[by] || y.lvl - x.lvl || (x.name < y.name ? -1 : 1));
	}

	function sorted() {
		const rows = usualRows();
		if (!sort) return rows;
		const by = sort.col === 'name' ? (r) => r.name : COLS[sort.col][3] || ((r) => r[sort.col]);
		const compare = (a, b) => (typeof a === 'string' ? a.localeCompare(b, 'ru') : a - b);
		return rows.sort((x, y) => (sort.desc ? -1 : 1) * compare(by(x), by(y))); // equal ones keep the usual order
	}

	function options(id, any, list) {
		const value = f[{ fRace: 'race', fRole: 'role', fCls: 'cls' }[id]];
		if (value && !list.some(([v]) => v === value)) list.push([value, id === 'fCls' ? className(value) : value]);
		$(id).replaceChildren(new Option(any, ''), ...list.map(([v, t]) => new Option(t, v)));
		$(id).value = value;
	}

	function filters() {
		for (const b of $('who').children) {
			b.classList.toggle('on', b.dataset.who === f.who);
			b.setAttribute('aria-pressed', b.dataset.who === f.who);
		}
		options('fRace', 'все', Object.entries(RACES).map(([k, v]) => [k, v[1]]));
		options('fRole', 'все', Object.entries(ROLES));
		// only the classes that somebody has, of the race and the role chosen
		const classes = new Set((rank ? rank.people : []).filter((r) => (!f.race || r.race === f.race) && (!f.role || r.role === f.role)).map((r) => r.cls));
		options('fCls', 'все', [...classes].map((c) => [c, className(c)]).sort((x, y) => x[1].localeCompare(y[1])));
		$('reset').disabled = !f.race && !f.role && !f.cls && f.who === 'all';
		$('found').textContent = rank ? 'Персонажей: ' + fmt((tab === 'stats' ? rank.people.filter(ofWho(f.who)) : matches()).length) : '';
	}

	function head(col, cls, title) {
		const on = sort && sort.col === col;
		const b = el('button', 'sort', title + (on ? (sort.desc ? ' ▼' : ' ▲') : ''));
		b.type = 'button';
		b.addEventListener('click', () => {
			const number = col !== 'name' && col && COLS[col][2];
			sort = !col ? null : { col, desc: on ? !sort.desc : !!number }; // numbers: the biggest first
			render();
		});
		const th = el('th', cls, b);
		if (on) th.setAttribute('aria-sort', sort.desc ? 'descending' : 'ascending');
		return th;
	}

	// The last column: the bag of a character or the warehouse of a clan (rank_inv.js).
	function things(r, clans) {
		const pic = el('img');
		pic.src = 'icons/' + (clans ? 'etc_treasure_box_i03' : 'etc_pouch_yellow_i00') + '.png';
		pic.alt = '';
		const b = el('button', 'inv', pic);
		b.type = 'button';
		b.title = clans ? 'Склад клана' : 'Инвентарь и склад';
		b.setAttribute('aria-label', b.title + ': ' + r.name);
		b.addEventListener('click', () => window.RANK.things(r, clans));
		return b;
	}

	function render() {
		const clans = tab === 'clans' && !clan; // the list of the clans, not of the people
		const [, all, usual, hint] = clan ? MEMBERS : TABS[tab];
		// a server built before the places in a clan does not send them
		const posts = rank && rank.people.some((r) => r.post);
		const cols = all.filter((c) => c !== 'post' || posts);
		const main = sort ? sort.col : usual;
		for (const b of $('tabs').children) {
			b.classList.toggle('on', b.dataset.tab === tab);
			b.href = link(b.dataset.tab);
		}
		const page = document.querySelector('.rankpage').classList;
		page.toggle('stats', tab === 'stats');
		page.toggle('clans', tab === 'clans');
		filters();
		if (tab === 'stats') {
			if (rank) window.RANK.stats(rank, f.who);
			return;
		}
		const chosen = tab === 'clans' ? [] : [f.race && (RACES[f.race] || [0, f.race])[1], f.role && (ROLES[f.role] || f.role), f.cls && className(f.cls), f.who !== 'all' && WHO[f.who]].filter(Boolean);
		$('allClans').hidden = !clan;
		$('title').textContent = clan ? 'Клан ' + clan : 'Топ-' + TOP + ': ' + [TABS[tab][0], ...chosen].join(' · ');
		$('hint').textContent = (clan && !posts ? hint.replace(/^.*?рыцарей\./, 'Обычный порядок: уровень.') : hint) + SORT_HINT;
		if (!rank) return;
		const medals = !sort ? !clan : (sort.desc && sort.col !== 'name' && COLS[sort.col][2]);
		$('head').replaceChildren(head('', 'place', 'Место'), head('name', '', clans ? 'Клан' : 'Имя'), ...cols.map((c) => head(c, COLS[c][2] ? 'num' : '', COLS[c][0])), el('th', '', clans ? 'Склад' : 'Вещи'), el('th', 'fill'));
		const rows = sorted();
		if (clan) {
			const c = rank.clans.find((r) => r.name === clan);
			if (c) $('title').textContent += ' · уровень ' + c.lvl + ' · людей: ' + fmt(rows.length);
		}
		$('body').replaceChildren(...rows.slice(0, clan ? rows.length : TOP).map((r, i) => {
			const medal = medals && i < 3;
			const who = el('a', 'who', r.name);
			who.href = clans ? link('clans', { clan: r.name }) : 'index.html?who=' + encodeURIComponent(r.name);
			return el('tr', (medal ? 'm' + (i + 1) : '') + (r.human ? ' human' : ''), el('td', 'place', medal ? el('span', 'medal', String(i + 1)) : String(i + 1)), el('td', '', who),
				...cols.map((c) => el('td', (COLS[c][2] ? 'num' : '') + (c === main ? ' main' : ''), COLS[c][1](r))), el('td', 'inv', things(r, clans)), el('td', 'fill'));
		}));
		if (!rows.length) {
			const td = el('td', 'empty', clan ? 'В этом клане никого нет, или клан распущен.' : 'Никого нет.');
			td.colSpan = cols.length + 4;
			$('body').append(el('tr', '', td));
		}
	}

	async function load() {
		if (Date.now() < next) return;
		next = Date.now() + 30000; // a failed answer is asked again in half a minute
		try {
			const a = await fetch('api/rank');
			const r = await a.json();
			if (!a.ok || r.error) throw new Error(r.error || 'код ' + a.status);
			if (!r.people) throw new Error('сервер ещё не обновлён');
			rank = r;
			next = Math.max(Date.now() + 5000, r.updated + r.keep + 1000);
			$('conn').className = '';
			$('conn').textContent = 'Обновлено в ' + new Date(r.updated).toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' }) + ' · раз в ' + Math.round(r.keep / 60000) + ' минут';
			render();
		} catch (e) {
			$('conn').className = 'err';
			$('conn').textContent = 'Рейтинг не загрузился: ' + e.message;
		}
	}

	window.RANK = { $, fmt, className, el, link, RACES, ROLES, WHO, ofWho }; // for rank_stat.js and rank_inv.js

	for (const [id, t] of Object.entries(TABS)) {
		const a = el('a', '', t[0]);
		a.dataset.tab = id;
		$('tabs').append(a);
	}
	for (const [id, t] of Object.entries(WHO)) {
		const b = el('button', '', t);
		b.type = 'button';
		b.dataset.who = id;
		b.addEventListener('click', () => { location.hash = link(tab, { who: id }); });
		$('who').append(b);
	}
	// another race or role may have no such class: the class is chosen anew
	$('fRace').addEventListener('change', () => { location.hash = link(tab, { race: $('fRace').value, cls: '' }); });
	$('fRole').addEventListener('change', () => { location.hash = link(tab, { role: $('fRole').value, cls: '' }); });
	$('fCls').addEventListener('change', () => { location.hash = link(tab, { cls: $('fCls').value }); });
	$('reset').addEventListener('click', () => { location.hash = link(tab, { who: '', race: '', role: '', cls: '' }); });
	window.addEventListener('hashchange', () => {
		if (readHash()) {
			sort = null;
			scrollTo(0, 0);
		}
		render();
	});
	readHash();
	window.addEventListener('DOMContentLoaded', () => { // rank_stat.js is loaded by then
		render();
		load();
		setInterval(load, 5000);
	});
})();
