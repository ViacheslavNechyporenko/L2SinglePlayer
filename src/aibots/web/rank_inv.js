/* The page "Rating": the window with the things of a character (worn, bag, warehouse) or of a clan's warehouse. /api/rank/items is asked
   by the click and shows what is there now, not the 10-minute count. The pictures are the files of the folder icons. */
(() => {
	'use strict';
	const { $, fmt, className, el } = window.RANK;
	const ADENA = 57;
	const GRADES = ['S', 'A', 'B', 'C', 'D', 'NONE'];
	const KINDS = { gear: 'Шмот', supply: 'Расходники', res: 'Ресурсы и куски', recipe: 'Рецепты', quest: 'Квестовые', other: 'Прочее' };
	// The places of the worn things, in the order they are shown.
	const PARTS = {
		R_HAND: 'Оружие', LR_HAND: 'Оружие', L_HAND: 'Левая рука', HEAD: 'Голова', FULL_ARMOR: 'Верх и низ', ALLDRESS: 'Верх и низ', CHEST: 'Верх', LEGS: 'Низ',
		GLOVES: 'Перчатки', FEET: 'Сапоги', NECK: 'Ожерелье', LR_EAR: 'Серьга', R_EAR: 'Серьга', L_EAR: 'Серьга', LR_FINGER: 'Кольцо', R_FINGER: 'Кольцо', L_FINGER: 'Кольцо',
		UNDERWEAR: 'Бельё', BACK: 'Плащ', HAIR: 'Украшение', HAIR2: 'Украшение', HAIRALL: 'Украшение',
	};
	const PLACES = Object.keys(PARTS);
	let asked = 0;

	const nameOf = (t) => t.name || 'Предмет ' + t.id;
	const byGrade = (x, y) => GRADES.indexOf(x.grade) - GRADES.indexOf(y.grade) || nameOf(x).localeCompare(nameOf(y)) || y.ench - x.ench;
	const place = (t) => PLACES.indexOf(t.part) + 1 || 99;

	function item(t, worn) {
		const pic = el('span', 'pic');
		if (/^[a-z0-9_.'-]+$/.test(t.icon || '')) {
			const img = el('img');
			img.src = 'icons/' + encodeURIComponent(t.icon) + '.png';
			img.alt = '';
			img.addEventListener('error', () => img.remove()); // no picture - a grey square
			pic.append(img);
		}
		const name = el('span', 'nm', (t.ench > 0 ? '+' + t.ench + ' ' : '') + nameOf(t));
		const notes = [worn && (t.kind === 'gear' ? PARTS[t.part] : 'Стрелы'), t.mana >= 0 && 'теневое, осталось ' + fmt(t.mana) + ' мин'].filter(Boolean).join(' · ');
		const text = el('span', 'tx', name);
		if (notes) text.append(el('small', '', notes));
		const grade = t.grade && t.grade !== 'NONE' ? el('span', 'gr g' + t.grade, t.grade) : '';
		return el('li', '', pic, text, grade, t.n > 1 ? el('span', 'cnt', '× ' + fmt(t.n)) : '');
	}

	function group(title, list, worn) {
		return el('section', '', el('h3', '', title + ' · ' + list.length), el('ul', 'things', ...list.map((t) => item(t, worn))));
	}

	function groups(list, kinds) {
		const out = kinds.map((k) => [k, list.filter((t) => (Object.hasOwn(KINDS, t.kind) ? t.kind : 'other') === k).sort(byGrade)]).filter(([, l]) => l.length).map(([k, l]) => group(KINDS[k], l));
		return out.length ? out : [el('p', 'note', 'Здесь пусто.')];
	}

	// The buttons of the parts: only the chosen one is shown. parts: [title, number, make()].
	function tabs(parts) {
		const bar = el('span', 'seg');
		const pane = el('div');
		const choose = (i) => {
			[...bar.children].forEach((b, n) => {
				b.classList.toggle('on', n === i);
				b.setAttribute('aria-pressed', n === i);
			});
			pane.replaceChildren(...parts[i][2]());
		};
		parts.forEach(([title, n], i) => {
			const b = el('button', '', title + ' (' + n + ')');
			b.type = 'button';
			b.addEventListener('click', () => choose(i));
			bar.append(b);
		});
		choose(0);
		return [el('div', 'btns', bar), pane];
	}

	const all = Object.keys(KINDS);
	const adena = (list) => list.filter((t) => t.id === ADENA).reduce((sum, t) => sum + t.n, 0);
	const rest = (list) => list.filter((t) => t.id !== ADENA && !t.worn);

	function show(a, clan) {
		if (clan) {
			const list = rest(a.clan);
			const gear = list.filter((t) => t.kind === 'gear');
			$('invNote').textContent += ' · адена: ' + fmt(adena(a.clan));
			$('invBody').replaceChildren(...tabs([
				['Шмот', gear.length, () => groups(gear, ['gear'])],
				['Остальное', list.length - gear.length, () => groups(list, all.slice(1))],
			]));
			return;
		}
		const worn = a.bag.filter((t) => t.worn).sort((x, y) => place(x) - place(y) || byGrade(x, y));
		const bag = rest(a.bag);
		const wh = rest(a.wh);
		$('invNote').textContent += (a.online ? ' · в игре' : ' · не в игре') + ' · адена: ' + fmt(adena(a.bag)) + ' в сумке, ' + fmt(adena(a.wh)) + ' на складе';
		$('invBody').replaceChildren(worn.length ? group('Надето', worn, true) : el('p', 'note', 'Ничего не надето.'), ...tabs([
			['Сумка', bag.length, () => groups(bag, all)],
			['Склад', wh.length, () => groups(wh, all)],
		]));
	}

	window.RANK.things = async (r, clan) => {
		const my = ++asked; // an answer to an older click is dropped
		$('invName').textContent = r.name;
		$('invNote').textContent = clan ? 'Склад клана · уровень ' + r.lvl : className(r.cls) + ', уровень ' + r.lvl;
		$('invBody').replaceChildren(el('p', 'note', 'загрузка…'));
		if (!$('inv').open) $('inv').showModal();
		try {
			const q = await fetch('api/rank/items?' + (clan ? 'clan=' : 'who=') + encodeURIComponent(r.name));
			const a = await q.json();
			if (my !== asked) return;
			if (q.status === 404) throw new Error('сервер ещё не обновлён');
			if (!q.ok || a.error) throw new Error(a.error || 'код ' + q.status);
			show(a, clan);
			$('inv').scrollTop = 0;
		} catch (e) {
			if (my === asked) $('invBody').replaceChildren(el('p', 'err', 'Вещи не загрузились: ' + e.message));
		}
	};

	$('invClose').addEventListener('click', () => $('inv').close());
	$('inv').addEventListener('click', (e) => { // a click outside the window
		if (e.target === $('inv')) $('inv').close();
	});
	$('inv').addEventListener('close', () => { asked++; });
})();
