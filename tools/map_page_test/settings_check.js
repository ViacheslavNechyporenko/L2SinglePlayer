'use strict';
/*
 * 14.12 (owner): self-check of the page "server settings" (src\aibots\web\settings.js) under Node - the syntax of settings.js and ai.js
 * (node --check), then the pure part of settings.js on made-up rows of /api/ai/state: the keys of a tab, the switch value of life.ini,
 * the Russian words of GmShop, the tab of an address hash, the body of the save POST. ADR-0086 (owner quiz 19.12): the line and the
 * button of the Seven Signs block, the words of the two karma keys. ADR-0108 (owner quiz 24.12): the button "next period" (off while
 * SignsAlwaysOpen is on), the words of the new keys, the block of the class shares. No browser, no server.
 * Run from the project root: node tools\map_page_test\settings_check.js (tools\console_test\run.ps1 runs it too).
 * The last line is "SETTINGS CHECK ALL OK (N)" or "SETTINGS CHECK FAILED (k of N)"; the exit code 0 / 1.
 */
const fs = require('fs');
const path = require('path');
const childProcess = require('child_process');

let total = 0;
let failed = 0;
function check(ok, what) {
	total++;
	if (!ok) {
		failed++;
		console.log('FAIL: ' + what);
	}
}
function eq(got, want, what) {
	const a = JSON.stringify(got);
	const b = JSON.stringify(want);
	check(a === b, what + ' - got ' + a + ', want ' + b);
}

const web = path.join(__dirname, '..', '..', 'src', 'aibots', 'web');

// ---------------------------------------------------------------- syntax (node --check)
for (const name of ['settings.js', 'ai.js']) {
	const r = childProcess.spawnSync(process.execPath, ['--check', path.join(web, name)], { encoding: 'utf8' });
	check(r.status === 0, 'node --check ' + name + (r.status === 0 ? '' : ': ' + String(r.stderr || r.error).trim()));
}

let S;
try {
	S = require(path.join(web, 'settings.js'));
} catch (e) {
	console.log('FAIL: settings.js does not load under Node: ' + e.message);
	console.log('SETTINGS CHECK FAILED (load)');
	process.exit(1);
}

// ---------------------------------------------------------------- exports
for (const name of ['forTab', 'forList', 'boolOf', 'labelOf', 'paneOf', 'shapeOf', 'bodyOf', 'money', 'headOf', 'rateOf', 'goodCells', 'priceHint', 'traderBody', 'tradersShape', 'spanOf', 'signsLine', 'signsButton', 'signsNextButton', 'signsNextAsk']) {
	check(typeof S[name] === 'function', 'exported function ' + name);
}
eq(S.PANES, ['server', 'traders', 'bots', 'phantoms'], 'the panes of settings.html in the order of the tab strip (Traders second)');
eq(S.SETTINGS_PATH, '/api/ai/settings', 'the save path is the one of ai.js');
eq(S.STATE_PATH, '/api/ai/state', 'the state path is the one of ai.js');
eq(S.TRADERS_PATH, '/api/ai/traders', 'the path of the goods (T2)');
eq(S.SIGNS_OPEN_PATH, '/api/ai/signs/open', 'the path of the button "open the Seven Signs registration" (ADR-0086)');
eq(S.SIGNS_NEXT_PATH, '/api/ai/signs/next', 'the path of the button "next period" (ADR-0108)');

// ---------------------------------------------------------------- the keys of a tab
const rows = [
	{ key: 'GmShop', value: 'true', note: '', group: 'Общие', tab: 'server', kind: 'bool', choices: null },
	{ key: 'ProfessionFee1', value: '50000', note: 'Class Manager fees', group: 'Общие', tab: 'server', kind: 'number', choices: null },
	{ key: 'PkPlayers', value: 'any', note: 'never | grudge | any', group: 'Общие', tab: 'bots', kind: 'choice', choices: ['never', 'grudge', 'any'] },
	{ key: 'GoalRoads', value: 'True', note: 'goal roads', group: 'Общие', tab: 'bots', kind: 'bool', choices: null },
	{ key: 'BanterMinMinutes', value: '3', note: 'minutes', group: 'Общие', tab: 'ai', kind: 'number', choices: null },
	{ value: '1', tab: 'server', kind: 'number' }, // no key: skipped
	null,
];
eq(S.forTab(rows, 'server').map((s) => s.key), ['GmShop', 'ProfessionFee1'], 'tab server: its keys in the order of the answer');
eq(S.forTab(rows, 'bots').map((s) => s.key), ['PkPlayers', 'GoalRoads'], 'tab bots: its keys');
eq(S.forTab(rows, 'phantoms'), [], 'tab phantoms: no keys');
eq(S.forTab(rows, 'ai').map((s) => s.key), ['BanterMinMinutes'], 'tab ai keys are not on settings.html tabs (only ai)');
eq(S.forTab(null, 'server'), [], 'no settings - nothing');
eq(S.forTab([{ key: 'X', value: '1', kind: 'number' }], 'server'), [], 'a row without a tab is on no tab of settings.html');

// ---------------------------------------------------------------- the switch value
eq(['true', 'True', 'TRUE', ' true ', 'false', 'False', '', null, undefined, '1', 'yes'].map(S.boolOf), [true, true, true, true, false, false, false, false, false, false, false], 'only the word true (any case) is on');

// ---------------------------------------------------------------- words
eq(S.labelOf(rows[0]), { title: 'ГМ-шоп включён', hint: 'Выключено: торговец ГМ-шопа убран из мира для всех — ботов и игроков; боты добывают и крафтят вещи сами.' }, 'GmShop: the Russian title and explanation');
eq(S.labelOf({ key: 'SomeNewKey', note: 'A comment of life.ini' }), { title: 'SomeNewKey', hint: 'A comment of life.ini' }, 'a key without Russian words: the key and the comment of life.ini');
check(/[А-я]/.test(S.labelOf(rows[1]).title), 'the profession fee has Russian words now (owner 28.12)');
eq(S.labelOf({ key: 'X' }), { title: 'X', hint: '' }, 'no comment - empty explanation');

// ---------------------------------------------------------------- the tab of the address
eq(['', '#server', '#traders', '#bots', '#phantoms', '#BOTS', '#Traders', '#ai', '#nope', null].map(S.paneOf), ['server', 'server', 'traders', 'bots', 'phantoms', 'bots', 'traders', 'server', 'server', 'server'], 'hash -> pane (ai is another file, anything else - the first tab)');

// ---------------------------------------------------------------- rebuild or update
check(S.shapeOf(rows) === S.shapeOf(rows.map((s) => (s && s.key === 'ProfessionFee1' ? Object.assign({}, s, { value: '1' }) : s))), 'a new value does not rebuild the rows');
check(S.shapeOf(rows) !== S.shapeOf(rows.map((s) => (s && s.key === 'GmShop' ? Object.assign({}, s, { value: '' }) : s))), 'a value gone from life.ini rebuilds (the "no value" line)');
check(S.shapeOf(rows) !== S.shapeOf(rows.map((s) => (s && s.key === 'GmShop' ? Object.assign({}, s, { tab: 'bots' }) : s))), 'a new tab rebuilds');

// ---------------------------------------------------------------- the save body
eq(S.bodyOf('GmShop', 'bool', false), { key: 'GmShop', value: 'false' }, 'switch off -> "false"');
eq(S.bodyOf('GmShop', 'bool', true), { key: 'GmShop', value: 'true' }, 'switch on -> "true"');
eq(S.bodyOf('ProfessionFee1', 'number', ' 0 '), { key: 'ProfessionFee1', value: '0' }, 'a number is trimmed; 0 is a value');
eq(S.bodyOf('ChatLaneJobs', 'text', ''), { key: 'ChatLaneJobs', value: '' }, 'an empty text is a value');

// ---------------------------------------------------------------- the tab "Traders" (T2): made-up blocks "traders" of /api/ai/state
const goodAuto = { id: 728, name: 'Mana Potion', on: true, price: null, auto: 22500, ref: 3000, live: 22500 };
const goodOwn = { id: 1459, name: 'Crystal: C-Grade', on: true, price: 30000, auto: 22500, ref: 3000, live: 30000 };
const goodOff = { id: 1458, name: 'Crystal: D-Grade', on: false, price: null, auto: 4880, ref: 650, live: -1 };
const goodNoRef = { id: 9999, name: 'Odd Thing', on: true, price: 500, auto: -1, ref: -1, live: 500 };

// money: groups of three, a dash for "not sold" / no reference price
eq([22500, 999, 1000, 1234567, 1, -1, 0, null, undefined, NaN, '500'].map(S.money), ['22 500', '999', '1 000', '1 234 567', '1', '—', '—', '—', '—', '—', '—'], 'money: groups of three; -1 / 0 / none / not a number - a dash');

// the row of a good
eq(S.goodCells(goodAuto), { id: 728, title: 'Mana Potion', idLine: 'id 728', on: true, live: '22 500', auto: '22 500', ref: '3 000', own: '', kind: 'авто' }, 'row: auto price - the own field empty, kind "авто"');
eq(S.goodCells(goodOwn), { id: 1459, title: 'Crystal: C-Grade', idLine: 'id 1459', on: true, live: '30 000', auto: '22 500', ref: '3 000', own: '30000', kind: 'своя' }, 'row: own price - in the field as typed, kind "своя"');
eq(S.goodCells(goodOff).live, '—', 'row: a good switched off - the price now is a dash');
eq(S.goodCells(goodOff).on, false, 'row: a good switched off - the switch is off');
eq([S.goodCells(goodNoRef).auto, S.goodCells(goodNoRef).ref, S.goodCells(goodNoRef).live], ['—', '—', '500'], 'row: no reference price - auto and reference are dashes');
eq(S.goodCells({ id: 5, name: '', on: 'true' }).title, 'предмет', 'row: no name - a plain word, "true" as a string is not on');
eq(S.goodCells({ id: 5, name: '', on: 'true' }).on, false, 'row: the switch is on only for true');
eq(S.goodCells({ id: 5, name: 'X', price: 0 }).own, '0', 'row: a price 0 of the file is shown as 0 (not taken for auto)');

// the status line: the GM shop on / off, no block
eq(S.headOf({ open: false, goods: [] }), { text: 'ГМ-шоп включён — эти товары сейчас НЕ продаются, их продаёт ГМ-шоп', cls: 'warnline' }, 'head: the GM shop on - not sold now');
eq(S.headOf({ open: true, goods: [] }), { text: 'ГМ-шоп выключен — товары продаются в Luxury Shop (Гиран, Alexandria)', cls: 'okline' }, 'head: the GM shop off - sold in the Luxury Shop');
eq(S.headOf(null).cls, 'err', 'head: no block - an error line');
eq(S.headOf({ open: 'true' }).cls, 'warnline', 'head: open only for true');
eq(S.rateOf({ adenaRate: 25 }), 'Рейт адены: x25 — от него считаются авто-цены', 'rate: x25');
eq(S.rateOf({ adenaRate: 0.5 }), 'Рейт адены: x0,5 — от него считаются авто-цены', 'rate: x0,5 with a comma');
eq(S.rateOf({}), 'Рейт адены: неизвестен', 'rate: none');

// the hint "below the reference price" (the server checks again)
eq(S.priceHint('2999', 3000), 'ниже справочной (3 000) — сервер откажет', 'hint: below the reference price');
eq(S.priceHint('3000', 3000), '', 'hint: equal to the reference price - fine');
eq(S.priceHint(' 45000 ', 3000), '', 'hint: above, with spaces - fine');
eq(S.priceHint('0', 3000), 'цена — от 1 адены', 'hint: 0 - from 1 adena');
eq(S.priceHint('-5', 3000), 'цена — от 1 адены', 'hint: negative - from 1 adena');
eq(S.priceHint('12.5', 3000), 'нужно целое число адены', 'hint: not whole');
eq(S.priceHint('abc', 3000), 'нужно целое число адены', 'hint: garbage');
eq(S.priceHint('', 3000), 'введите цену', 'hint: empty');
eq(S.priceHint('100', -1), '', 'hint: no reference price - only from 1');

// the bodies of POST /api/ai/traders
eq(S.traderBody('on', 728), { op: 'on', id: 728 }, 'body: on - no price');
eq(S.traderBody('off', 728), { op: 'off', id: 728 }, 'body: off');
eq(S.traderBody('auto', 728, '5'), { op: 'auto', id: 728 }, 'body: auto - no price');
eq(S.traderBody('remove', 728), { op: 'remove', id: 728 }, 'body: remove');
eq(S.traderBody('price', 728, ' 30000 '), { op: 'price', id: 728, price: '30000' }, 'body: price - as typed, trimmed');
eq(S.traderBody('price', 728, ''), { op: 'price', id: 728, price: '' }, 'body: price empty - sent, the server refuses');
eq(S.traderBody('add', ' 4242 ', ''), { op: 'add', id: '4242' }, 'body: add without a price - auto (no price key)');
eq(S.traderBody('add', '4242', '700'), { op: 'add', id: '4242', price: '700' }, 'body: add with a price');

// rebuild or update the rows
const block = { open: true, goods: [goodAuto, goodOwn] };
check(S.tradersShape(block) === S.tradersShape({ open: false, goods: [Object.assign({}, goodAuto, { live: -1, on: false }), Object.assign({}, goodOwn, { price: 45000 })] }), 'traders: new prices / switches do not rebuild the rows');
check(S.tradersShape(block) !== S.tradersShape({ goods: [goodAuto] }), 'traders: a good removed rebuilds');
check(S.tradersShape(block) !== S.tradersShape({ goods: [goodOwn, goodAuto] }), 'traders: a new order rebuilds');
eq(S.tradersShape(null), '[]', 'traders: no block - no rows');

// ---------------------------------------------------------------- the Seven Signs (ADR-0086): made-up parts "signs" of /api/ai/state
eq([0, 15, 59, 60, 75, 1439, 1440, 2880 + 185, 12960].map(S.spanOf), ['0 мин', '15 мин', '59 мин', '1 ч 0 мин', '1 ч 15 мин', '23 ч 59 мин', '1 д 0 ч', '2 д 3 ч', '9 д 0 ч'], 'span: minutes, hours and minutes, days and hours');
eq([-1, null, undefined, 'abc', NaN].map(S.spanOf), ['—', '0 мин', '—', '—', '—'], 'span: below 0 / none / garbage - a dash (null counts as 0, the server never sends it)');
eq(S.SIGNS_PERIODS.length, 4, 'the four periods of the core (0 recruiting, 1 competition, 2 results, 3 seal validation)');
const validation = { period: 3, name: 'Seal Validation', cycle: 12, minutes: 2885, open: false, steps: 2, line: 'x' };
const competition = { period: 1, name: 'Competition', cycle: 13, minutes: 12960, open: true, steps: 0, line: 'x' };
eq(S.signsLine(validation), 'Сейчас: Подтверждение печатей — запись закрыта. Цикл 12, смена периода через 2 д 0 ч.', 'line: the Seal Validation week - closed');
eq(S.signsLine(competition), 'Сейчас: Состязание — запись у жрецов открыта. Цикл 13, смена периода через 9 д 0 ч.', 'line: the competition - open');
eq(S.signsLine({ period: 0, cycle: 13, minutes: 15 }), 'Сейчас: Набор перед состязанием — запись ещё закрыта. Цикл 13, смена периода через 15 мин.', 'line: the recruiting quarter of an hour');
eq(S.signsLine({ period: 2, cycle: 13, minutes: 15 }), 'Сейчас: Подсчёт итогов — запись закрыта. Цикл 13, смена периода через 15 мин.', 'line: the results');
eq(S.signsLine({ period: 7, name: 'Odd', cycle: 1, minutes: 5 }), 'Сейчас: Период Odd. Цикл 1, смена периода через 5 мин.', 'line: a period the page does not know - the name of the core');
eq(S.signsLine(null), 'Период Семи Печатей неизвестен: сервер его не отдал.', 'line: no part "signs" - not known');
eq(S.signsLine('text'), 'Период Семи Печатей неизвестен: сервер его не отдал.', 'line: not an object - not known');
eq(S.signsButton(validation), { label: 'Открыть запись', disabled: false }, 'button: closed - it may be pressed');
eq(S.signsButton(competition), { label: 'Запись открыта', disabled: true }, 'button: open already - off');
eq(S.signsButton({ period: 1, open: 'true' }), { label: 'Открыть запись', disabled: false }, 'button: open only for true');
eq(S.signsButton(null), { label: 'Открыть запись', disabled: true }, 'button: no state - off (nothing is switched blind)');

// the words of the two karma keys (ADR-0086)
for (const key of ['KarmaWashRate', 'KarmaDeathLossPercent']) {
	const label = S.labelOf({ key: key, note: 'the comment of life.ini' });
	check(label.title !== key && label.title.length > 10 && label.hint.includes('как в ядре') && label.hint.includes('Для ботов и игроков'), key + ': Russian words with the value of the core and "for bots and players"');
}

// ---------------------------------------------------------------- ADR-0108: the button "next period"
eq(S.signsNextButton(Object.assign({ keeper: false }, competition)), { disabled: false, note: '' }, 'next: the keeper is off - it may be pressed, no note');
eq(S.signsNextButton(validation), { disabled: false, note: '' }, 'next: no "keeper" in the state (an older server) - it may be pressed');
const kept = S.signsNextButton(Object.assign({}, competition, { keeper: true }));
check(kept.disabled === true && kept.note.includes('Запись Семи Печатей открыта всегда') && !kept.note.includes('\n'), 'next: the keeper is on - off, one line says why: ' + JSON.stringify(kept));
eq(S.signsNextButton({ period: 1, keeper: 'true' }).disabled, false, 'next: the keeper only for true');
eq(S.signsNextButton(null), { disabled: true, note: '' }, 'next: no state - off (nothing is switched blind)');
eq(S.signsNextAsk(competition), 'Перевести Семь Печатей в следующий период сейчас? Будет: Подсчёт итогов — запись закрыта.', 'ask: the competition -> the results');
eq(S.signsNextAsk(validation), 'Перевести Семь Печатей в следующий период сейчас? Будет: Набор перед состязанием — запись ещё закрыта. Стороны, печати и счёт прошлой недели обнулятся.', 'ask: the Seal Validation -> the recruiting, what is reset');
eq([null, { period: 7 }, { name: 'x' }].map(S.signsNextAsk), Array(3).fill('Перевести Семь Печатей в следующий период сейчас?'), 'ask: a period the page does not know - the bare question');

const page = fs.readFileSync(path.join(web, 'settings.html'), 'utf8');
const script = fs.readFileSync(path.join(web, 'settings.js'), 'utf8');
check(/<button[^>]*id="signsNextBtn"[^>]*\bdisabled\b[^>]*>Следующий период<\/button>/.test(page) && page.includes('id="signsNextNote"'), 'settings.html: the button "next period", off until the state comes, and its note');
check(script.includes('next.disabled = signsBusy || n.disabled;') && script.includes("text($('signsNextNote'), n.note);") && script.includes('post(SIGNS_NEXT_PATH, {})'), 'settings.js: the page draws the button and the note by signsNextButton, the press is a POST');

// ---------------------------------------------------------------- ADR-0108: the words of the new keys, the block of the class shares
const words = { SignsAlwaysOpen: 'Запись Семи Печатей открыта всегда', SignsDungeons: 'Походы ботов в катакомбы и некрополи', Festival: 'Походы ботов на Фестиваль Тьмы',SpoilDwarvesOnly: 'Spoil и Sweeper только у гномов', HumanTargets: 'Выбор моба как у человека', HuntSearchRange: 'Радиус поиска моба, игровых единиц', HumanWalk: 'Человечная ходьба', PartyPairs: 'Пати ботов охотится парами', ShowMobLevel: 'Уровень над именем монстра', ShowMobAggro: 'Значки [A] и [G] над именем монстра', MobDropInfo: 'Дроп и спойл по Shift+клику' };
for (const key of Object.keys(words)) {
	const label = S.labelOf({ key: key, note: 'the comment of life.ini' });
	check(label.title === words[key] && label.hint.length > 20 && label.hint !== 'the comment of life.ini', key + ': the Russian title and explanation');
}
const groups = ['Spoilers', 'Crafters', 'Nukers', 'Archers', 'Fighters', 'Buffers', 'Healers', 'Daggers', 'Tanks', 'Summoners'];
eq(Object.keys(S.MIX_GROUPS), groups, 'the ten groups of the class shares in the order of life.ini');
for (const group of groups) {
	const label = S.labelOf({ key: 'Mix' + group, note: '' });
	check(label.title === 'Доля новых ботов: ' + S.MIX_GROUPS[group][0] && label.hint.startsWith(S.MIX_GROUPS[group][1] + '. Вес: доля группы = вес / сумма весов') && label.hint.includes('//aibot roster') && label.hint.includes('//aibot dynamic'), 'Mix' + group + ': the group, its classes, the weight');
}
eq(groups.reduce((n, g) => n + S.MIX_GROUPS[g][1].split(', ').length, 0), 31, 'the ten groups name the 31 second professions');
const mixed = [{ key: 'GoalRoads', tab: 'bots' }, { key: 'MixTanks', tab: 'bots' }, { key: 'HumanWalk', tab: 'bots' }, { key: 'MixSpoilers', tab: 'bots' }, { key: 'GmShop', tab: 'server' }, { key: 'MixOdd', tab: 'ai' }];
eq(S.forList(mixed, 'bots').map((s) => s.key), ['GoalRoads', 'HumanWalk'], 'list bots: without the class shares');
eq(S.forList(mixed, 'mix').map((s) => s.key), ['MixTanks', 'MixSpoilers'], 'list mix: only the class shares of the tab bots, in the order of the answer');
eq(S.forList(mixed, 'server').map((s) => s.key), ['GmShop'], 'list server: the tab server as before');
eq(S.forList(null, 'mix'), [], 'list mix: no settings - nothing');

// Owner 28.12: the tab "server" by blocks, everything in Russian.
{
	const k = (key) => ({ key, tab: 'server' });
	const got = S.blocksOf([k('GmShop'), k('KarmaWashRate'), k('ProfessionFee2'), k('ProfessionFee1'), k('PanelWidth'), k('BrandNew'), k('ClanCrests')], S.SERVER_BLOCKS);
	eq(got.map((b) => b.title), ['Класс-менеджер', 'ГМ-шоп', 'Карма и проклятое оружие', 'Второстепенное'], 'blocks: only those that have a setting, in the order of the page');
	eq(got[0].items.map((s) => s.key), ['ProfessionFee1', 'ProfessionFee2'], 'blocks: the keys in the order of the block, not of the answer');
	eq(got[3].items.map((s) => s.key), ['BrandNew', 'ClanCrests', 'PanelWidth'], 'blocks: a key no block names joins the last block; the panel width is the very last');
	eq(S.blocksOf([], S.SERVER_BLOCKS), [], 'blocks: no settings - no blocks');
	const all = [].concat(...S.SERVER_BLOCKS.map((b) => b.keys));
	check(new Set(all).size === all.length, 'blocks: every key stands in one block only');
	for (const key of all) check(S.LABELS[key] && /[А-Яа-я]/.test(S.LABELS[key].title) && /[А-Яа-я]/.test(S.LABELS[key].hint), 'blocks: ' + key + ' has a Russian title and explanation');
	check(S.SERVER_BLOCKS[S.SERVER_BLOCKS.length - 1].keys.slice(-1)[0] === 'PanelWidth', 'blocks: the panel width closes the page');
}
check(page.includes('id="mixList"') && page.includes('Доли классов новых ботов') && script.includes("renderTab('mix', s.settings)"), 'the block "shares of the classes" is on the page and drawn');

console.log(failed ? 'SETTINGS CHECK FAILED (' + failed + ' of ' + total + ')' : 'SETTINGS CHECK ALL OK (' + total + ')');
process.exit(failed ? 1 : 0);
