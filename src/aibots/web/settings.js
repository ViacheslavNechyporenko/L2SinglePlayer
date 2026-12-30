// 14.12 (owner): the page "server settings" - the tabs "server", "traders", "bots" and "phantoms"; the tab "AI" is ai.html (the same tab
// strip of plain links). Reads GET /api/ai/state every 5 s (the part "settings": every life.ini key with its tab; the part "traders": the
// goods of the Luxury Shop); every change is a POST with the header X-AiMap - /api/ai/settings for a life.ini key, /api/ai/traders for a
// good (T2), /api/ai/signs/open for the button "open the Seven Signs registration" (ADR-0086; the part "signs" of the state),
// /api/ai/signs/next for the button "next period" (ADR-0108; off while SignsAlwaysOpen is on - "keeper" of the part "signs"),
// /api/ai/crystals/reload for the button "read crystals.json again" (ADR-0101; the part "crystals" of the state).
// A switch is saved at once by its click, a number / text by its button or Enter.
// Server values go into the page as text only (textContent / value), never as markup. The pure part runs under Node
// (tools\map_page_test\settings_check.js); the page part starts only in a browser.
'use strict';

const SettingsPage = (function () {
	const PANES = ['server', 'traders', 'bots', 'phantoms'];
	const SETTINGS_PATH = '/api/ai/settings';
	const STATE_PATH = '/api/ai/state';
	const TRADERS_PATH = '/api/ai/traders';
	const SIGNS_OPEN_PATH = '/api/ai/signs/open';
	const SIGNS_NEXT_PATH = '/api/ai/signs/next';
	const CRYSTALS_RELOAD_PATH = '/api/ai/crystals/reload';
	const DASH = '—';

	// Russian words for the keys that have them (the rest show the key and the comment of life.ini - its unit is there).
	const LABELS = {
		NpcBuffer: {
			title: 'Бафер включён',
			hint: 'Включено: в каждом городе рядом с местом торговца ГМ-шопа стоит NPC-бафер — для игроков и ботов. Что он бафает, за сколько и что доступно ботам — на странице «Бафер». Выключено: бафера в мире нет. Действует сразу.'
		},
		Buffs2Hours: {
			title: 'Бафы по 2 часа',
			hint: 'Включено: все бафы, танцы, песни, малярия и флу держатся 2 часа. Выключено: как на официальном сервере — бафы 20 минут, танцы и песни 2 минуты; боты за танцами и песнями к баферу не бегают. Действует сразу (скиллы перечитываются, это несколько секунд).'
		},
		EpicsLevel80: {
			title: 'Малые эпики 80-го уровня, без проклятия',
			hint: 'Королева муравьёв, Ядро, Орфен, Закен и вся их охрана. Включено: все они 80-го уровня, и проклятие рейда на них не срабатывает ни у кого. Выключено: у каждого свой уровень (40 / 50 / 50 / 60, у охраны свой), и персонажа на 9 уровней старше босса или его охранника проклятие превращает в камень. Действует сразу, и на боссах, которые уже стоят в мире.'
		},
		ClassManager: {
			title: 'Класс-менеджер продаёт профессии',
			hint: 'Включено: профессию можно купить за адену — и игроку, и боту (боты сначала пробуют классовый квест). Выключено: никто ничего не покупает, профессия берётся только классовыми квестами; цены ниже не действуют.'
		},
		ProfessionFee1: {
			title: 'Стоимость первой профессии, адена',
			hint: 'Сколько игрок платит класс-менеджеру за первую профессию (с 20 уровня). Цена для ботов задаётся отдельно, на вкладке «Настройки ботов».'
		},
		ProfessionFee2: {
			title: 'Стоимость второй профессии, адена',
			hint: 'Сколько игрок платит класс-менеджеру за вторую профессию (с 40 уровня).'
		},
		ProfessionFee3: {
			title: 'Стоимость третьей профессии, адена',
			hint: 'Сколько игрок платит класс-менеджеру за третью профессию (с 76 уровня).'
		},
		SiegeHour: {
			title: 'Час начала осады',
			hint: 'Осада идёт каждый день, замки по очереди. Начинается в этот час по часам сервера и длится два часа. От 0 до 23.'
		},
		CursedAura: {
			title: 'Аура проклятого меча',
			hint: 'Свечение вокруг владельца Зарича или Акаманаха (с 10 убийств). Выключено — ауры нет: у части клиентов игра падает, когда её рисует. Сила меча, его умение и счёт убийств от этого не зависят.'
		},
		ClanCrests: {
			title: 'Значки кланов ботов',
			hint: 'Клан, которым руководит бот, с основания получает нарисованный значок. Выключите, если клиент показывает значки битыми. На кланы игроков не влияет.'
		},
		ClanAnnounce: {
			title: 'Объявления о кланах для всех',
			hint: 'Сообщения всему серверу: создан новый клан, объявлена война, взят замок, сменился лидер PvP. Выключено — объявлений нет.'
		},
		PanelWidth: {
			title: 'Ширина панели ГМа (Alt+B), пикселей',
			hint: '950 — под большое окно доски, которое ставит шаг 13; 620 — под родное окно клиента. Это ширина содержимого, а не самого окна: размер окна задаёт клиент. Кнопка «Узко / Широко» в самой панели действует сильнее до перезапуска сервера.'
		},
		GmShop: {
			title: 'ГМ-шоп включён',
			hint: 'Выключено: торговец ГМ-шопа убран из мира для всех — ботов и игроков; боты добывают и крафтят вещи сами.'
		},
		KarmaWashRate: {
			title: 'Отмыв кармы убийством монстра, во сколько раз быстрее ядра',
			hint: '1 — как в ядре (первое ПК отмывается примерно за 150 монстров своего уровня); 60 — за 2–3 монстра. От 1 до 1000. Для ботов и игроков.'
		},
		KarmaDeathLossPercent: {
			title: 'Сколько кармы снимает смерть, %',
			hint: '25 — как в ядре; 75 — первое ПК сходит за две смерти. От 25 до 100. Для ботов и игроков.'
		},
		SignsAlwaysOpen: {
			title: 'Запись Семи Печатей открыта всегда',
			hint: 'Выключено — по календарю ядра, как на официальном сервере. Включено — сервер сам снова открывает запись после каждой смены периода: стороны и печати обнуляются при каждой такой смене по календарю ядра, недель «Проверки печатей» и Маммонов нет.'
		},
		SignsDungeons: {
			title: 'Походы ботов в катакомбы и некрополи',
			hint: 'Выключено — боты не ходят туда ни в одиночку, ни группой и не собирают пачки у гида; кто уже внутри — выйдет сам. Городские дела Семи Печатей и манор работают как обычно. Действует сразу.'
		},
		Festival: {
			title: 'Походы ботов на Фестиваль Тьмы',
			hint: 'Выключено — боты не собирают команды на Фестиваль, собранные расходятся; уже начатый Фестиваль доигрывают. Действует сразу.'
		},
		SpoilDwarvesOnly: {
			title: 'Spoil и Sweeper только у гномов',
			hint: 'Для ботов и живых игроков. Выключено — у всех классов.'
		},
		HumanTargets: {
			title: 'Выбор моба как у человека',
			hint: 'Бот берёт свободного моба, не всегда ближайшего. Выключено — ближайший, как раньше.'
		},
		HuntSearchRange: {
			title: 'Радиус поиска моба, игровых единиц',
			hint: 'От 1400 до 6000, по умолчанию 4500; 1400 — как у ядра.'
		},
		HumanWalk: {
			title: 'Человечная ходьба',
			hint: 'У каждого бота личный сдвиг от дороги, паузы в городах, редкие остановки в поле. Выключено — как раньше, без пауз.'
		},
		FastHunt: {
			title: 'Быстрая охота',
			hint: 'После убийства бот сразу бежит к добыче и к следующему мобу, без остановок; маг-одиночка сначала бьёт ближнего моба и собирает с трёх трупов разом; в пати добычу собирает лекарь или заливка, гербы берёт тот, кому они нужны. Выключено — как раньше, с паузами.'
		},
		PartyPairs: {
			title: 'Пати ботов охотится парами',
			hint: 'От четырёх бойцов пати делится на пары (ближник с дальником), у каждой пары свой моб рядом с лидером; тяжёлого добивают вместе. Лекарь и баффер остаются с лидером. В катакомбах, на рейде, с живым игроком в пати и когда пати прижали — все бьют одну цель. Выключено — вся пати бьёт одного моба, как раньше.'
		},
		ShowMobLevel: {
			title: 'Уровень над именем монстра',
			hint: 'Над монстрами и рейд-боссами видно «Lv 25». Действует сразу, для всех игроков.'
		},
		ShowMobAggro: {
			title: 'Значки [A] и [G] над именем монстра',
			hint: '[A] — нападает первым, [G] — зовёт своих на помощь. Видно и у рейд-боссов. Действует сразу, для всех игроков.'
		},
		MobChaseRange: {
			title: 'Как далеко монстр преследует, игровых единиц',
			hint: 'Дальше этого расстояния от своего спавна монстр бросает цель, возвращается на место и восстанавливает HP и MP. Одинаково для ботов и игроков. По умолчанию 10000; 0 — как в NPC.ini ядра (там ограничения нет); иначе от 1000 до 50000. Рейд-боссов не касается. Действует сразу.'
		},
		DebugLabs: {
			title: 'Инструменты отладки: лаборатории подземелий и рейдов',
			hint: 'Страницы «Катакомбы» и «Рейды»: тестовые боты, тестовые боссы, команды ботам. Выключено — страницы только показывают: ничего не создаётся, не двигается и не запускается, группы стоят, строки чата с «-» и «=» — обычный чат. Действует сразу.'
		},
		MobDropInfo: {
			title: 'Дроп и спойл по Shift+клику',
			hint: 'Shift+клик по монстру открывает окно с его параметрами, кнопки Show Drop и Show Spoil — списки с шансами (на английском). У ГМа Shift+клик открывает окно ГМа — в нём кнопки Drop и Spoil (работают всегда). Выключено — Shift+клик у обычного игрока только выбирает цель.'
		}
	};

	// ADR-0108: the weights of the classes of the new bots (life.ini Mix<group>), [the Russian word of the group, its 2nd professions].
	const MIX_PREFIX = 'Mix';
	const MIX_GROUPS = {
		Spoilers: ['спойлеры', 'Bounty Hunter'],
		Crafters: ['крафтеры', 'Warsmith'],
		Nukers: ['маги', 'Sorcerer, Necromancer, Spellsinger, Spellhowler'],
		Archers: ['лучники', 'Hawkeye, Silver Ranger, Phantom Ranger'],
		Fighters: ['бойцы', 'Gladiator, Warlord, Destroyer, Tyrant'],
		Buffers: ['бафферы', 'Prophet, Warcryer, Overlord, Bladedancer, Swordsinger'],
		Healers: ['лекари', 'Bishop, Elven Elder, Shillien Elder'],
		Daggers: ['кинжальщики', 'Treasure Hunter, Plains Walker, Abyss Walker'],
		Tanks: ['танки', 'Paladin, Dark Avenger, Temple Knight, Shillien Knight'],
		Summoners: ['суммонеры', 'Warlock, Elemental Summoner, Phantom Summoner']
	};
	for (const [group, words] of Object.entries(MIX_GROUPS)) {
		LABELS[MIX_PREFIX + group] = {
			title: 'Доля новых ботов: ' + words[0],
			hint: words[1] + '. Вес: доля группы = вес / сумма весов; действует на //aibot roster и //aibot dynamic.'
		};
	}

	/**
	 * Owner 28.12 ("make this tab of blocks where I see everything ... everything in Russian"): the blocks of the tab "server", in
	 * the order of the page - the title and the keys of each, in their order. A key of the tab that no block names goes to the
	 * last block, so a new setting of the server is never lost from the page.
	 */
	const SERVER_BLOCKS = [
		{ title: 'Класс-менеджер', keys: ['ClassManager', 'ProfessionFee1', 'ProfessionFee2', 'ProfessionFee3'] },
		{ title: 'ГМ-шоп', keys: ['GmShop'] },
		{ title: 'Бафер', keys: ['NpcBuffer', 'Buffs2Hours'] },
		{ title: 'Осады', keys: ['SiegeHour'] },
		{ title: 'Катакомбы и рейды', keys: ['SignsAlwaysOpen', 'SignsDungeons', 'Festival', 'EpicsLevel80'] },
		{ title: 'Дроп, спойл, квесты', keys: ['SpoilDwarvesOnly'] },
		{ title: 'Интерфейс в игре', keys: ['MobDropInfo', 'ShowMobLevel', 'ShowMobAggro'] },
		{ title: 'Монстры', keys: ['MobChaseRange'] },
		{ title: 'Карма и проклятое оружие', keys: ['KarmaWashRate', 'KarmaDeathLossPercent', 'CursedAura'] },
		{ title: 'Второстепенное', keys: ['ClanCrests', 'ClanAnnounce', 'DebugLabs', 'PanelWidth'] }
	];

	/** The settings of a tab put into blocks: [{ title, items }], empty blocks left out; unnamed keys join the last block, before its own. */
	function blocksOf(list, blocks) {
		const byKey = new Map(list.map((s) => [s.key, s]));
		const named = new Set();
		for (const b of blocks) for (const k of b.keys) named.add(k);
		const rest = list.filter((s) => !named.has(s.key));
		const out = [];
		blocks.forEach((b, i) => {
			let items = b.keys.filter((k) => byKey.has(k)).map((k) => byKey.get(k));
			if (i === blocks.length - 1) items = rest.concat(items);
			if (items.length) out.push({ title: b.title, items });
		});
		return out;
	}

	/** The settings of one tab, in the order of the answer; a row without a key is skipped. */
	function forTab(list, tab) {
		if (!Array.isArray(list)) return [];
		return list.filter((s) => s && typeof s.key === 'string' && s.key !== '' && s.tab === tab);
	}

	/** The settings of one list of the page: "mix" - the class shares of the tab "bots" in their own block, "bots" - the rest of that tab. */
	function forList(list, name) {
		const mix = (s) => s.key.startsWith(MIX_PREFIX);
		if (name === 'mix') return forTab(list, 'bots').filter(mix);
		return name === 'bots' ? forTab(list, 'bots').filter((s) => !mix(s)) : forTab(list, name);
	}

	/** life.ini may say True / FALSE: only the word true (any case) is on. */
	function boolOf(value) {
		return String(value === null || value === undefined ? '' : value).trim().toLowerCase() === 'true';
	}

	/** The title and the explanation of a setting: the Russian words of LABELS, else the key and the comment of life.ini. */
	function labelOf(s) {
		const own = s && Object.prototype.hasOwnProperty.call(LABELS, s.key) ? LABELS[s.key] : null;
		if (own) return { title: own.title, hint: own.hint };
		return { title: s && s.key ? String(s.key) : '', hint: s && s.note ? String(s.note) : '' };
	}

	/** The pane of an address hash ("#bots"); anything else - the first tab. */
	function paneOf(hash) {
		const h = String(hash || '').replace(/^#/, '').trim().toLowerCase();
		return PANES.includes(h) ? h : PANES[0];
	}

	/** What the rows are built from: a new key, kind, comment, tab or "no value in life.ini" rebuilds them; a new value only updates them. */
	function shapeOf(list) {
		return JSON.stringify((Array.isArray(list) ? list : []).map((s) => (s ? [s.key, s.kind, s.note, s.tab, s.choices, s.value === ''] : null)));
	}

	/** The body of the POST that saves one setting (a switch sends "true" / "false"). */
	function bodyOf(key, kind, raw) {
		return { key: String(key), value: kind === 'bool' ? String(raw === true || boolOf(raw)) : String(raw === null || raw === undefined ? '' : raw).trim() };
	}

	// ------------------------------------------------------------ the tab "Traders" (T2): pure part

	/** Adena a piece with groups of three ("12 500"); a number below 1 (the server's -1: not sold / no reference price) or none - a dash. */
	function money(n) {
		if (typeof n !== 'number' || !isFinite(n) || n < 1) return DASH;
		return String(Math.round(n)).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
	}

	/** The status line of the tab: the GM shop on - the goods are not sold; off - sold in the Luxury Shop; no block - the server gave none. */
	function headOf(t) {
		if (!t || typeof t !== 'object') return { text: 'Сервер не отдал список товаров.', cls: 'err' };
		return t.open === true
			? { text: 'ГМ-шоп выключен — товары продаются в Luxury Shop (Гиран, Alexandria)', cls: 'okline' }
			: { text: 'ГМ-шоп включён — эти товары сейчас НЕ продаются, их продаёт ГМ-шоп', cls: 'warnline' };
	}

	/** The line of the adena rate the auto prices follow. */
	function rateOf(t) {
		const r = t && typeof t.adenaRate === 'number' && isFinite(t.adenaRate) ? t.adenaRate : null;
		return r === null ? 'Рейт адены: неизвестен' : 'Рейт адены: x' + String(r).replace('.', ',') + ' — от него считаются авто-цены';
	}

	/** The texts of one good's row: the title with the id, the switch, the price now, auto, reference, the own price (or ""), its kind. */
	function goodCells(g) {
		const id = g && typeof g.id === 'number' ? g.id : 0;
		const name = g && typeof g.name === 'string' && g.name !== '' ? g.name : 'предмет';
		const own = g && typeof g.price === 'number' ? g.price : null;
		return {
			id: id,
			title: name,
			idLine: 'id ' + id,
			on: !!g && g.on === true,
			live: money(g ? g.live : null),
			auto: money(g ? g.auto : null),
			ref: money(g ? g.ref : null),
			own: own === null ? '' : String(own),
			kind: own === null ? 'авто' : 'своя'
		};
	}

	/** A hint while the own price is typed ('' - looks fine); the server checks it again and its refusal is what counts. */
	function priceHint(raw, ref) {
		const s = String(raw === null || raw === undefined ? '' : raw).trim();
		if (s === '') return 'введите цену';
		if (!/^[+-]?\d{1,10}$/.test(s)) return 'нужно целое число адены';
		const n = Number(s);
		if (n < 1) return 'цена — от 1 адены';
		if (typeof ref === 'number' && ref >= 1 && n < ref) return 'ниже справочной (' + money(ref) + ') — сервер откажет';
		return '';
	}

	/** The body of POST /api/ai/traders: op, id and - for "price" and a priced "add" - the price as typed (the server reads the number). */
	function traderBody(op, id, price) {
		const body = { op: String(op), id: typeof id === 'number' ? id : String(id === null || id === undefined ? '' : id).trim() };
		const p = String(price === null || price === undefined ? '' : price).trim();
		if (op === 'price' || (op === 'add' && p !== '')) body.price = p;
		return body;
	}

	/** What the rows of the goods are built from: a new id, name or order rebuilds them; new prices / switches only update them. */
	function tradersShape(t) {
		const goods = t && Array.isArray(t.goods) ? t.goods : [];
		return JSON.stringify(goods.map((g) => (g ? [g.id, g.name] : null)));
	}

	// ------------------------------------------------------------ the Seven Signs (ADR-0086): pure part

	const SIGNS_PERIODS = ['Набор перед состязанием — запись ещё закрыта', 'Состязание — запись у жрецов открыта', 'Подсчёт итогов — запись закрыта', 'Подтверждение печатей — запись закрыта'];

	/** Minutes as "2 д 3 ч" / "3 ч 15 мин" / "15 мин"; not a number or below 0 - a dash. */
	function spanOf(minutes) {
		const m = Number(minutes);
		if (!Number.isFinite(m) || m < 0) return DASH;
		const whole = Math.floor(m);
		if (whole >= 1440) return Math.floor(whole / 1440) + ' д ' + Math.floor((whole % 1440) / 60) + ' ч';
		if (whole >= 60) return Math.floor(whole / 60) + ' ч ' + (whole % 60) + ' мин';
		return whole + ' мин';
	}

	/** The week in one Russian line; no part "signs" in the state - "not known". */
	function signsLine(s) {
		if (!s || typeof s !== 'object') return 'Период Семи Печатей неизвестен: сервер его не отдал.';
		const p = Number(s.period);
		const name = Number.isInteger(p) && p >= 0 && p < SIGNS_PERIODS.length ? SIGNS_PERIODS[p] : 'Период ' + String(s.name || s.period);
		return 'Сейчас: ' + name + '. Цикл ' + (Number.isFinite(Number(s.cycle)) ? Number(s.cycle) : DASH) + ', смена периода через ' + spanOf(s.minutes) + '.';
	}

	/** The button: off without the state and while the registration is open already. */
	function signsButton(s) {
		if (!s || typeof s !== 'object') return { label: 'Открыть запись', disabled: true };
		if (s.open === true) return { label: 'Запись открыта', disabled: true };
		return { label: 'Открыть запись', disabled: false };
	}

	/** ADR-0108, the button "next period": off without the state and while life.ini SignsAlwaysOpen keeps the registration open (note - why). */
	function signsNextButton(s) {
		if (!s || typeof s !== 'object') return { disabled: true, note: '' };
		if (s.keeper === true) return { disabled: true, note: '«Следующий период» недоступен: включено «Запись Семи Печатей открыта всегда» — сервер сам держит запись открытой. Сначала выключите этот параметр.' };
		return { disabled: false, note: '' };
	}

	/** The question before the next period: the period that comes, what it resets. */
	function signsNextAsk(s) {
		const p = s && typeof s === 'object' ? Number(s.period) : NaN;
		let line = 'Перевести Семь Печатей в следующий период сейчас?';
		if (Number.isInteger(p) && p >= 0 && p < SIGNS_PERIODS.length) {
			line += ' Будет: ' + SIGNS_PERIODS[(p + 1) % SIGNS_PERIODS.length] + '.';
			if (p === SIGNS_PERIODS.length - 1) line += ' Стороны, печати и счёт прошлой недели обнулятся.';
		}
		return line;
	}

	// ------------------------------------------------------------ the crystallization (ADR-0101, ADR-0103): pure part

	/** The owner's list of data\aibots\crystals.json (ADR-0103) in one Russian line; no part "crystals" in the state - "not known". */
	function crystalsLine(c) {
		if (!c || typeof c !== 'object') return 'Настройки кристаллизации неизвестны: сервер их не отдал.';
		const num = (v) => (Number.isFinite(Number(v)) ? Number(v) : DASH);
		let line = (c.enabled === true ? 'Включена' : 'Выключена') + '. Вещей в списке владельца: ' + num(c.listed) + '. Заказов игроков в работе: ' + num(c.orders) + '.';
		if (c.read) line += ' Файл прочитан ' + String(c.read) + '.';
		if (c.error) line += ' Ошибка файла: ' + String(c.error) + '.';
		return line;
	}

	const api = { SERVER_BLOCKS, blocksOf, PANES, SETTINGS_PATH, STATE_PATH, TRADERS_PATH, SIGNS_OPEN_PATH, SIGNS_NEXT_PATH, CRYSTALS_RELOAD_PATH, SIGNS_PERIODS, spanOf, signsLine, signsButton, signsNextButton, signsNextAsk, crystalsLine, LABELS, MIX_GROUPS, forTab, forList, boolOf, labelOf, paneOf, shapeOf, bodyOf, money, headOf, rateOf, goodCells, priceHint, traderBody, tradersShape };

	// ------------------------------------------------------------ the page (browser only)

	function startPage() {
		const REFRESH_MS = 5000;
		const $ = (id) => document.getElementById(id);
		const shapes = { server: '', bots: '', mix: '', traders: null };
		let timer = 0;
		let signsState = null;
		let signsBusy = false;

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

		function result(res, ok, line) {
			res.className = 'res' + (ok === true ? ' ok' : ok === false ? ' bad' : '');
			text(res, line);
		}

		// ---------------------------------------------------- tabs

		function showPane(pane) {
			for (const sec of document.querySelectorAll('[data-pane]')) sec.hidden = sec.dataset.pane !== pane;
			for (const a of document.querySelectorAll('.pagetabs a[data-tab]')) {
				const on = a.dataset.tab === pane;
				a.classList.toggle('on', on);
				if (on) a.setAttribute('aria-current', 'page');
				else a.removeAttribute('aria-current');
			}
		}

		// ---------------------------------------------------- rows

		function keyLine(s) {
			return s.key + (s.value === '' ? ' — значения нет в life.ini' : '');
		}

		async function saveBool(el, s, res) {
			const want = el.checked;
			el.disabled = true;
			el.dataset.busy = '1';
			result(res, null, 'сохраняю…');
			try {
				const j = await post(SETTINGS_PATH, bodyOf(s.key, 'bool', want));
				if (!j.ok) throw new Error(j.error || 'не сохранено');
				result(res, true, 'сохранено: ' + (want ? 'включено' : 'выключено'));
				refresh();
			} catch (e) {
				el.checked = !want;
				result(res, false, 'ошибка: ' + (e && e.message ? e.message : String(e)));
			} finally {
				el.disabled = false;
				delete el.dataset.busy;
			}
		}

		async function saveField(el, s, btn, res) {
			btn.disabled = true;
			result(res, null, 'сохраняю…');
			try {
				const j = await post(SETTINGS_PATH, bodyOf(s.key, s.kind, el.value));
				if (!j.ok) throw new Error(j.error || 'не сохранено');
				delete el.dataset.dirty;
				el.classList.remove('dirty');
				result(res, true, 'сохранено');
				refresh();
			} catch (e) {
				result(res, false, 'ошибка: ' + (e && e.message ? e.message : String(e)));
			} finally {
				btn.disabled = false;
			}
		}

		function rowFor(s, id) {
			const row = make('div', 'opt');
			row.dataset.key = s.key;
			const ctl = make('div', 'ctl');
			const what = make('div', 'what');
			const res = make('div', 'res');
			res.setAttribute('role', 'status');
			const label = labelOf(s);
			const title = make('label', 't', label.title);
			title.htmlFor = id;
			what.appendChild(title);
			if (label.title !== s.key) what.appendChild(make('div', 'k', keyLine(s)));
			else if (s.value === '') what.appendChild(make('div', 'k', 'значения нет в life.ini'));
			if (label.hint) what.appendChild(make('div', 's', label.hint));
			let field;
			if (s.kind === 'bool') {
				field = document.createElement('input');
				field.type = 'checkbox';
				field.className = 'switch';
				field.setAttribute('role', 'switch');
				field.addEventListener('change', () => saveBool(field, s, res));
				ctl.appendChild(field);
			} else {
				if (s.kind === 'choice') {
					field = document.createElement('select');
					for (const c of Array.isArray(s.choices) ? s.choices : []) {
						const o = document.createElement('option');
						o.value = String(c);
						o.textContent = String(c);
						field.appendChild(o);
					}
				} else {
					field = document.createElement('input');
					field.spellcheck = false;
					field.autocomplete = 'off';
					if (s.kind === 'number') field.inputMode = 'decimal';
				}
				const btn = make('button', '', 'Сохранить');
				btn.type = 'button';
				const dirty = () => {
					field.dataset.dirty = '1';
					field.classList.add('dirty');
				};
				field.addEventListener('input', dirty);
				field.addEventListener('change', dirty);
				btn.addEventListener('click', () => saveField(field, s, btn, res));
				if (field.tagName === 'INPUT') {
					field.addEventListener('keydown', (ev) => {
						if (ev.key === 'Enter') saveField(field, s, btn, res);
					});
				}
				ctl.appendChild(field);
				ctl.appendChild(btn);
			}
			field.id = id;
			field.dataset.key = s.key;
			field.dataset.kind = s.kind;
			row.appendChild(ctl);
			row.appendChild(what);
			row.appendChild(res);
			return row;
		}

		function setValue(field, s) {
			if (field.dataset.busy === '1' || field.dataset.dirty === '1') return;
			if (field.type === 'checkbox') {
				const on = boolOf(s.value);
				if (field.checked !== on) field.checked = on;
				return;
			}
			if (document.activeElement === field) return;
			const v = s.value === null || s.value === undefined ? '' : String(s.value);
			if (field.value !== v) field.value = v;
		}

		function renderTab(tab, all) {
			const box = $(tab + 'List');
			const err = $(tab + 'Err');
			if (!box) return;
			if (!Array.isArray(all)) {
				text(err, 'Сервер не отдал параметры.');
				return;
			}
			text(err, '');
			const list = forList(all, tab);
			const shape = shapeOf(list);
			if (shape !== shapes[tab]) {
				shapes[tab] = shape;
				let rows;
				if (tab === 'server') {
					// The tab "server" is drawn by blocks (SERVER_BLOCKS): a title, then the rows of the block.
					rows = [];
					let n = 0;
					for (const block of blocksOf(list, SERVER_BLOCKS)) {
						const part = make('section', 'block');
						part.appendChild(make('h3', 'blocktitle', block.title));
						for (const item of block.items) part.appendChild(rowFor(item, tab + 'Opt' + n++));
						rows.push(part);
					}
				} else {
					rows = list.map((s, i) => rowFor(s, tab + 'Opt' + i));
				}
				if (!rows.length) rows.push(make('div', 'empty', 'Сервер не отдал ни одного параметра этой вкладки.'));
				box.replaceChildren(...rows);
			}
			const byKey = new Map(list.map((s) => [s.key, s]));
			for (const field of box.querySelectorAll('[data-key][data-kind]')) {
				const s = byKey.get(field.dataset.key);
				if (s) setValue(field, s);
			}
		}

		// ---------------------------------------------------- the tab "Traders" (T2)

		function errText(e) {
			return e && e.message ? e.message : String(e);
		}

		/** One POST of /api/ai/traders: the buttons wait, the server's refusal is shown in res by its own text; done - the new list. */
		async function traderAct(body, res, controls) {
			for (const c of controls) c.disabled = true;
			result(res, null, 'сохраняю…');
			try {
				const j = await post(TRADERS_PATH, body);
				if (!j.ok) throw new Error(j.error || 'не сохранено');
				result(res, true, 'сохранено');
				if (j.traders) renderTraders(j.traders);
				return true;
			} catch (e) {
				result(res, false, 'отказ: ' + errText(e));
				return false;
			} finally {
				for (const c of controls) c.disabled = false;
			}
		}

		function goodRow(g, index) {
			const c = goodCells(g);
			const row = make('tr');
			row.dataset.id = String(c.id);
			const res = make('td', 'res');
			res.setAttribute('role', 'status');

			const what = make('td');
			what.appendChild(make('div', 'gname', c.title));
			what.appendChild(make('div', 'muted', c.idLine));

			const sw = document.createElement('input');
			sw.type = 'checkbox';
			sw.className = 'switch';
			sw.setAttribute('role', 'switch');
			sw.setAttribute('aria-label', 'Продаётся: ' + c.title);
			sw.dataset.role = 'on';
			sw.addEventListener('change', async () => {
				const want = sw.checked;
				sw.dataset.busy = '1';
				const done = await traderAct(traderBody(want ? 'on' : 'off', c.id), res, [sw]);
				if (!done) sw.checked = !want;
				delete sw.dataset.busy;
			});
			const swCell = make('td');
			swCell.appendChild(sw);

			const live = make('td', 'num');
			live.dataset.role = 'live';
			const auto = make('td', 'num');
			auto.dataset.role = 'auto';
			const ref = make('td', 'num');
			ref.dataset.role = 'ref';

			const own = make('td', 'own');
			const field = document.createElement('input');
			field.id = 'tradersOwn' + index;
			field.inputMode = 'numeric';
			field.autocomplete = 'off';
			field.spellcheck = false;
			field.dataset.role = 'own';
			field.setAttribute('aria-label', 'Своя цена: ' + c.title);
			const save = make('button', '', 'Сохранить');
			save.type = 'button';
			const back = make('button', '', 'Авто');
			back.type = 'button';
			back.title = 'Вернуть авто-цену';
			const hint = () => {
				const h = priceHint(field.value, Number(row.dataset.ref));
				result(res, h === '' ? null : false, h);
			};
			field.addEventListener('input', () => {
				field.dataset.dirty = '1';
				field.classList.add('dirty');
				hint();
			});
			const saveOwn = async () => {
				if (await traderAct(traderBody('price', c.id, field.value), res, [save, back, field])) {
					delete field.dataset.dirty;
					field.classList.remove('dirty');
					refresh();
				}
			};
			save.addEventListener('click', saveOwn);
			field.addEventListener('keydown', (ev) => {
				if (ev.key === 'Enter') saveOwn();
			});
			back.addEventListener('click', async () => {
				if (await traderAct(traderBody('auto', c.id), res, [save, back, field])) {
					delete field.dataset.dirty;
					field.classList.remove('dirty');
					field.value = '';
					refresh();
				}
			});
			own.appendChild(field);
			own.appendChild(save);
			own.appendChild(back);

			const drop = make('button', 'danger', 'Убрать');
			drop.type = 'button';
			drop.addEventListener('click', async () => {
				if (await traderAct(traderBody('remove', c.id), res, [drop])) refresh();
			});
			const dropCell = make('td');
			dropCell.appendChild(drop);

			for (const cell of [what, swCell, live, auto, ref, own, dropCell, res]) row.appendChild(cell);
			return row;
		}

		/** The values of a row without rebuilding it: the switch and the own price stay while they are busy / typed / focused. */
		function updateRow(row, g) {
			const c = goodCells(g);
			row.dataset.ref = String(typeof g.ref === 'number' ? g.ref : -1);
			for (const el of row.querySelectorAll('[data-role]')) {
				const role = el.dataset.role;
				if (role === 'on') {
					if (el.dataset.busy !== '1' && el.checked !== c.on) el.checked = c.on;
				} else if (role === 'own') {
					el.placeholder = 'авто ' + c.auto;
					if (el.dataset.dirty !== '1' && document.activeElement !== el && el.value !== c.own) el.value = c.own;
				} else if (role === 'live' || role === 'auto' || role === 'ref') {
					text(el, c[role] + (role === 'live' && c.live !== DASH ? ' (' + c.kind + ')' : ''));
				}
			}
		}

		function renderTraders(t) {
			const head = headOf(t);
			const headEl = $('tradersHead');
			headEl.className = head.cls;
			text(headEl, head.text);
			const list = $('tradersList');
			if (!t || typeof t !== 'object') {
				text($('tradersRate'), '');
				text($('tradersErr'), '');
				return;
			}
			text($('tradersRate'), rateOf(t));
			text($('tradersErr'), t.error ? 'Файл товаров: ' + t.error : '');
			const goods = Array.isArray(t.goods) ? t.goods.filter((g) => g && typeof g.id === 'number') : [];
			const shape = tradersShape({ goods: goods });
			if (shape !== shapes.traders) {
				shapes.traders = shape;
				const rows = goods.map((g, i) => goodRow(g, i));
				if (!rows.length) {
					const row = make('tr');
					const cell = make('td', 'empty', 'Список пуст — добавьте товар ниже.');
					cell.colSpan = 8;
					row.appendChild(cell);
					rows.push(row);
				}
				list.replaceChildren(...rows);
			}
			const byId = new Map(goods.map((g) => [String(g.id), g]));
			for (const row of list.querySelectorAll('tr[data-id]')) {
				const g = byId.get(row.dataset.id);
				if (g) updateRow(row, g);
			}
		}

		function startAdd() {
			const idField = $('tradersAddId');
			const priceField = $('tradersAddPrice');
			const btn = $('tradersAddBtn');
			const res = $('tradersAddRes');
			const add = async () => {
				if (await traderAct(traderBody('add', idField.value, priceField.value), res, [btn, idField, priceField])) {
					idField.value = '';
					priceField.value = '';
					refresh();
				}
			};
			btn.addEventListener('click', add);
			for (const f of [idField, priceField]) {
				f.addEventListener('keydown', (ev) => {
					if (ev.key === 'Enter') add();
				});
			}
		}

		// ---------------------------------------------------- the Seven Signs (ADR-0086, ADR-0108)

		function renderSigns(s) {
			signsState = s;
			const open = $('signsOpenBtn');
			const next = $('signsNextBtn');
			text($('signsLine'), signsLine(s));
			if (open) {
				const b = signsButton(s);
				text(open, b.label);
				open.disabled = signsBusy || b.disabled;
			}
			if (next) {
				const n = signsNextButton(s);
				next.disabled = signsBusy || n.disabled;
				text($('signsNextNote'), n.note);
			}
		}

		/** One press: the question, the POST (both buttons wait), the new week or the server's refusal. */
		async function signsPress(question, send, done) {
			if (!window.confirm(question)) return;
			const res = $('signsRes');
			signsBusy = true;
			renderSigns(signsState);
			result(res, null, 'переключаю…');
			try {
				const j = await send();
				if (!j.ok) throw new Error(j.error || 'не переключено');
				result(res, true, done);
				signsState = j.signs;
			} catch (e) {
				result(res, false, 'ошибка: ' + errText(e));
			} finally {
				signsBusy = false;
				renderSigns(signsState);
				refresh();
			}
		}

		function startSigns() {
			const open = $('signsOpenBtn');
			const next = $('signsNextBtn');
			if (open) {
				open.addEventListener('click', () => signsPress('Перевести Семь Печатей в период состязания сейчас? Идущий период закроется: стороны, печати и счёт прошлой недели обнулятся.', () => post(SIGNS_OPEN_PATH, {}), 'запись открыта'));
			}
			if (next) {
				next.addEventListener('click', () => signsPress(signsNextAsk(signsState), () => post(SIGNS_NEXT_PATH, {}), 'период сменён'));
			}
		}

		// ---------------------------------------------------- the crystallization (ADR-0101)

		function renderCrystals(c) {
			const btn = $('crystalsReloadBtn');
			text($('crystalsLine'), crystalsLine(c));
			if (btn && btn.dataset.busy !== '1') btn.disabled = !c || typeof c !== 'object';
		}

		function startCrystals() {
			const btn = $('crystalsReloadBtn');
			const res = $('crystalsRes');
			if (!btn) return;
			btn.addEventListener('click', async () => {
				btn.disabled = true;
				btn.dataset.busy = '1';
				result(res, null, 'читаю файл…');
				try {
					const j = await post(CRYSTALS_RELOAD_PATH, {});
					if (!j.ok) throw new Error(j.error || 'не прочитано');
					result(res, !j.error, j.error ? 'прочитан с ошибкой: ' + j.error : 'перечитано');
					delete btn.dataset.busy;
					renderCrystals(j.crystals);
				} catch (e) {
					result(res, false, 'ошибка: ' + errText(e));
				} finally {
					if (btn.dataset.busy === '1') delete btn.dataset.busy;
					btn.disabled = false;
				}
			});
		}

		async function refresh() {
			clearTimeout(timer);
			const conn = $('conn');
			try {
				const r = await fetch(STATE_PATH, { cache: 'no-store' });
				if (!r.ok) throw new Error('сервер ответил ' + r.status);
				const s = await r.json();
				renderTab('server', s.settings);
				renderTab('bots', s.settings);
				renderTab('mix', s.settings);
				renderTraders(s.traders);
				renderSigns(s.signs);
				renderCrystals(s.crystals);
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

		window.addEventListener('hashchange', () => showPane(paneOf(location.hash)));
		showPane(paneOf(location.hash));
		startAdd();
		startSigns();
		startCrystals();
		refresh();
	}

	if (typeof window !== 'undefined' && typeof document !== 'undefined') startPage();
	return api;
})();

if (typeof module !== 'undefined' && module.exports) module.exports = SettingsPage;
