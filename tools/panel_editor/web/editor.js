'use strict';
// Panel mock-up editor. Pages are client (Interlude) HTML; in the browser the client-only tags live as <l2-button>,
// <l2-edit>, <l2-combobox>, <l2-img>, and what the owner wants is kept in attributes the agent reads later:
//   mark="new|edit"   added / changed by the owner          note="..."   free note for the agent
//   act="page|window|same|do"  goto="<page id>"  does="..."  what a button must do and where it leads
const $ = (selector) => document.querySelector(selector);
const canvas = $('#canvas');
const SELECTABLE = 'l2-button,l2-edit,l2-combobox,l2-img,l2-note,a,font,span,b,td,th,tr,table,center,p,div';
const CONTAINER = 'td,th,div,center';
const PLAIN_TEXT = 'span,font,b,a,l2-note';
const NAMES = { 'l2-button': 'Кнопка', 'l2-edit': 'Поле ввода', 'l2-combobox': 'Выпадающий список', 'l2-img': 'Картинка / линия', 'l2-note': 'Заметка-стикер',
  a: 'Ссылка', font: 'Цветной текст', span: 'Текст', b: 'Жирный текст', td: 'Ячейка', th: 'Ячейка', tr: 'Строка таблицы', table: 'Таблица', center: 'Блок по центру', p: 'Абзац', div: 'Блок-строка' };
const ACTS = { '': 'как сейчас / не задано', page: 'открыть страницу', window: 'открыть отдельное окно', same: 'остаться на этой странице (пагинация, обновление)', do: 'только выполнить действие' };
const FACES = [[49, 23, 'smallbutton1'], [66, 21, 'smallbutton2'], [96, 23, 'bigbutton'], [136, 23, 'bigbutton3']];
const COLORS = [['', 'обычный'], ['LEVEL', 'золотой (заголовок)'], ['00FF00', 'зелёный'], ['FF0000', 'красный'], ['808080', 'серый'], ['66CCFF', 'голубой'], ['FFFF00', 'жёлтый']];

let lib = new Map();
let libOrder = [];
let commands = {};
let work = { notes: '', pages: {} };
let cur = null;
let sel = null;
let mode = 'edit';
let dirty = false;
let saveTimer = null;
const undo = {};
const trail = [];

// ---------- helpers ----------
function h(tag, props, ...children) {
  const el = document.createElement(tag);
  for (const [key, value] of Object.entries(props || {})) {
    if (key.startsWith('on')) el.addEventListener(key.slice(2), value);
    else if (key === 'class') el.className = value;
    else if (key in el && key !== 'list') el[key] = value;
    else el.setAttribute(key, value);
  }
  for (const child of children) if (child != null) el.append(child);
  return el;
}
function toast(text) {
  const box = $('#toast');
  box.textContent = text;
  box.classList.add('on');
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => box.classList.remove('on'), 3500);
}
const short = (text, max) => { text = (text || '').replace(/\s+/g, ' ').trim(); return text.length > max ? text.slice(0, max) + '…' : text; };
const exists = (id) => lib.has(id) || !!work.pages[id];
function page(id) {
  const base = lib.get(id);
  const mine = work.pages[id];
  if (!base && !mine) return null;
  return Object.assign({ id, title: id, group: 'Новые страницы', window: 'board', html: '', notes: '', refs: [], source: '', bypass: '', desc: '' }, base, mine);
}
function face(label) {
  const letters = label.trim().length;
  return FACES[letters <= 3 ? 0 : letters <= 10 ? 1 : letters <= 15 ? 2 : 3];
}

// ---------- client HTML <-> DOM ----------
const ATTRS = '((?:"[^"]*"|\'[^\']*\'|[^>"\'])*)';
function toDom(html) {
  let text = (html || '').replace(/<!--[\s\S]*?-->/g, '');
  const body = text.match(/<body[^>]*>([\s\S]*)/i);
  if (body) text = body[1];
  text = text.replace(/<\/?(html|body|head)[^>]*>|<title>[\s\S]*?<\/title>/gi, '')
    .replace(/<\/(button|edit|combobox|multiedit|img)\s*>/gi, '')
    .replace(/<multiedit\b/gi, '<edit multi="1"')
    .replace(new RegExp('<(button|edit|combobox|img)\\b' + ATTRS + '>', 'gi'), (all, tag, attrs) => '<l2-' + tag.toLowerCase() + attrs.replace(/\/\s*$/, '') + '></l2-' + tag.toLowerCase() + '>')
    .replace(/<br1\s*\/?>/gi, '<br class="br1">');
  const holder = document.createElement('template');
  holder.innerHTML = text;
  const root = document.createElement('div');
  root.append(holder.content);
  root.querySelectorAll('script,style,iframe,object,embed,link,meta').forEach((el) => el.remove());
  root.querySelectorAll('*').forEach((el) => {
    for (const attr of [...el.attributes]) if (attr.name.startsWith('on')) el.removeAttribute(attr.name);
  });
  // Bare text becomes a <span>, so every run of text can be selected, dragged and annotated.
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  const bare = [];
  while (walker.nextNode()) {
    const node = walker.currentNode;
    if (node.nodeValue.trim() && !node.parentElement.closest('font,a,span,b,i,u,l2-note,l2-button,l2-combobox,l2-edit,l2-img')) bare.push(node);
  }
  for (const node of bare) {
    const span = document.createElement('span');
    node.replaceWith(span);
    span.append(node);
  }
  decorate(root);
  return root;
}
function decorate(root) {
  const size = (el, minHeight) => {
    const width = parseInt(el.getAttribute('width'), 10);
    const height = parseInt(el.getAttribute('height'), 10);
    el.style.width = width ? width + 'px' : '';
    el.style.height = height ? Math.max(height, minHeight) + 'px' : '';
  };
  root.querySelectorAll('l2-button').forEach((el) => { el.textContent = el.getAttribute('value') || ''; size(el, 15); });
  root.querySelectorAll('l2-edit').forEach((el) => { el.textContent = el.getAttribute('var') || ''; size(el, 14); if (el.hasAttribute('multi') && !el.style.height) el.style.height = '60px'; });
  root.querySelectorAll('l2-combobox').forEach((el) => { el.textContent = (el.getAttribute('list') || '').split(';')[0] + ' ▾'; size(el, 14); });
  root.querySelectorAll('l2-img').forEach((el) => {
    const src = el.getAttribute('src') || '';
    const width = parseInt(el.getAttribute('width'), 10) || 32;
    const height = parseInt(el.getAttribute('height'), 10) || 32;
    el.className = /square(gray|white|black)|\.squaregr/i.test(src) ? 'line' : /squareblank|blank|spacer/i.test(src) ? 'blank' : '';
    el.style.width = width + 'px';
    el.style.height = height + 'px';
    el.title = src;
    el.textContent = !el.className && width >= 24 && height >= 16 ? src.split('.').pop() : '';
  });
  root.querySelectorAll('[goto]').forEach((el) => {
    const target = el.getAttribute('goto');
    if (target && !/^(altb|admin|cb|dp|new)\//.test(target)) el.setAttribute('goto', 'altb/' + target);
  });
}
function serialize(root) {
  const copy = root.cloneNode(true);
  copy.querySelectorAll('*').forEach((el) => {
    el.classList.remove('sel', 'hover', 'drop-before', 'drop-after', 'drop-in', 'dead');
    if (!el.className) el.removeAttribute('class');
    el.removeAttribute('draggable');
    el.removeAttribute('contenteditable');
    if (el.localName.startsWith('l2-') && el.localName !== 'l2-note') {
      el.removeAttribute('style');
      el.removeAttribute('title');
      el.textContent = '';
    }
  });
  return copy.innerHTML;
}
function describe(el) {
  const attr = (name) => el.getAttribute(name) || '';
  switch (el.localName) {
    case 'l2-button': return 'кнопка «' + attr('value') + '»' + (attr('action') ? ' [' + attr('action') + ']' : '');
    case 'a': return 'ссылка «' + short(el.textContent, 50) + '»' + (attr('action') ? ' [' + attr('action') + ']' : '');
    case 'l2-edit': return 'поле ввода «' + attr('var') + '»';
    case 'l2-combobox': return 'список «' + attr('var') + '»: ' + attr('list');
    case 'l2-img': return 'картинка ' + attr('src') + ' ' + attr('width') + '×' + attr('height');
    case 'l2-note': return 'СТИКЕР: ' + el.textContent.trim();
    case 'table': return 'таблица ' + el.rows.length + ' строк: ' + short(el.textContent, 80);
    case 'tr': return 'строка таблицы: ' + short(el.textContent, 80);
    case 'td': case 'th': return 'ячейка: ' + short(el.textContent, 60);
    case 'div': case 'center': case 'p': return 'блок: ' + short(el.textContent, 60);
    default: return 'текст «' + short(el.textContent, 70) + '»';
  }
}

// ---------- where a button leads ----------
function resolve(el) {
  const target = el.getAttribute('goto');
  if (target && exists(target)) return { id: target, guess: false };
  const action = (el.getAttribute('action') || '').replace(/^bypass\s+/i, '').replace(/^-h\s+/i, '').trim();
  if (!action) return null;
  const words = action.split(/\s+/);
  if (words[0] === 'admin_html' && words[1] && exists('admin/' + words[1])) return { id: 'admin/' + words[1], guess: false };
  if (commands[words[0]] && exists(commands[words[0]].page)) return { id: commands[words[0]].page, guess: commands[words[0]].guess };
  if (words[0].startsWith('_bbs')) {
    let best = null;
    for (const id of libOrder) {
      const shown = lib.get(id).bypass;
      if (shown && (action === shown || action.startsWith(shown + ' ')) && (!best || shown.length > lib.get(best).bypass.length)) best = id;
    }
    if (best) return { id: best, guess: true };
  }
  return null;
}

// ---------- work data ----------
function ensureWork(id) {
  if (!work.pages[id]) {
    const base = lib.get(id);
    work.pages[id] = { title: base.title, group: base.group, window: base.window, html: id === cur ? serialize(canvas) : serialize(toDom(base.html)), notes: '', refs: [], deleted: [] };
    renderTree();
  }
  return work.pages[id];
}
function setDirty() {
  dirty = true;
  $('#status').textContent = 'есть несохранённое…';
  $('#status').className = 'dirty';
  clearTimeout(saveTimer);
  saveTimer = setTimeout(save, 2000);
}
function touch(el) {
  if (el.getAttribute('mark') !== 'new') el.setAttribute('mark', 'edit');
}
function commit() {
  const mine = ensureWork(cur);
  const html = serialize(canvas);
  if (html === mine.html) return;
  mine.html = html;
  const stack = undo[cur];
  stack.list.splice(stack.at + 1);
  stack.list.push(html);
  if (stack.list.length > 80) stack.list.shift();
  stack.at = stack.list.length - 1;
  setDirty();
  buttons();
}
function step(delta) {
  const stack = undo[cur];
  if (!stack || !stack.list[stack.at + delta]) return;
  stack.at += delta;
  ensureWork(cur).html = stack.list[stack.at];
  draw();
  setDirty();
}
function buttons() {
  const stack = undo[cur] || { list: [], at: 0 };
  $('#undo').disabled = stack.at <= 0;
  $('#redo').disabled = stack.at >= stack.list.length - 1;
  $('#back').disabled = trail.length < 2;
  const isNew = !lib.has(cur);
  $('#delPage').style.display = isNew ? '' : 'none';
  $('#resetPage').style.display = isNew ? 'none' : '';
  $('#resetPage').disabled = !work.pages[cur];
}

// ---------- save ----------
function summary() {
  const lines = ['МАКЕТЫ ПАНЕЛЕЙ - что владелец изменил в макетнике (tools\\panel_editor). Полные страницы - work\\panels.json.', 'Сохранено: ' + new Date().toLocaleString('ru-RU'), ''];
  if (work.notes.trim()) lines.push('ОБЩИЕ ПОЖЕЛАНИЯ:', work.notes.trim(), '');
  for (const [id, mine] of Object.entries(work.pages)) {
    const full = page(id);
    lines.push('=== ' + id + ' | ' + full.title + ' | ' + (lib.has(id) ? 'ИЗМЕНЕНА' : 'НОВАЯ СТРАНИЦА') + ' | ' + (full.window === 'npc' ? 'окно NPC' : 'доска Alt+B') + ' | раздел: ' + full.group);
    if (mine.base) lines.push('сделана копией: ' + mine.base);
    if (full.source) lines.push('источник: ' + full.source + (full.bypass ? ' | показывается по: ' + full.bypass : ''));
    if ((mine.notes || '').trim()) lines.push('ЗАМЕТКИ СТРАНИЦЫ: ' + mine.notes.trim());
    for (const ref of mine.refs || []) lines.push('РЕФЕРЕНС: tools\\panel_editor\\work\\refs\\' + ref.file + (ref.caption ? ' - ' + ref.caption : ''));
    const root = id === cur ? canvas : toDom(mine.html);
    root.querySelectorAll('[mark],[note]').forEach((el) => {
      const tag = el.localName;
      const inNew = el.parentElement.closest('[mark=new]');
      if (inNew && !el.hasAttribute('note') && !el.hasAttribute('does') && !el.hasAttribute('goto') && tag !== 'l2-button' && tag !== 'l2-note') return;
      let line = '  [' + (el.getAttribute('mark') === 'new' ? 'НОВОЕ' : el.getAttribute('mark') === 'edit' ? 'ИЗМЕНЕНО' : 'ЗАМЕТКА') + '] ' + describe(el);
      const act = el.getAttribute('act');
      const target = el.getAttribute('goto');
      if (act || target) line += ' -> ' + (ACTS[act || 'page'] || act) + (target ? ': ' + target + ' (' + (page(target) || { title: '?' }).title + ')' : '');
      if (el.getAttribute('does')) line += ' | ДЕЛАЕТ: ' + el.getAttribute('does');
      if (el.getAttribute('note')) line += ' | ЗАМЕТКА: ' + el.getAttribute('note');
      lines.push(line);
    });
    for (const gone of mine.deleted || []) lines.push('  [УДАЛЕНО] ' + gone);
    lines.push('');
  }
  if (!Object.keys(work.pages).length) lines.push('(изменений нет)');
  return lines.join('\n');
}
async function save() {
  clearTimeout(saveTimer);
  finishText();
  try {
    const reply = await fetch('/api/work', { method: 'POST', headers: { 'X-PanelEditor': '1', 'Content-Type': 'application/json' },
      body: JSON.stringify({ version: 1, saved: new Date().toISOString(), notes: work.notes, pages: work.pages, summary: summary() }) });
    if (!reply.ok) throw new Error('HTTP ' + reply.status);
    dirty = false;
    $('#status').textContent = 'сохранено в ' + (await reply.json()).time;
    $('#status').className = '';
  } catch (error) {
    $('#status').textContent = 'НЕ СОХРАНЕНО: ' + error.message + ' (запущен ли start.bat?)';
    $('#status').className = 'err';
  }
}

// ---------- list of pages ----------
function renderTree() {
  const filter = $('#filter').value.trim().toLowerCase();
  const onlyChanged = $('#onlyChanged').checked;
  const ids = libOrder.concat(Object.keys(work.pages).filter((id) => !lib.has(id)));
  const groups = new Map();
  for (const id of ids) {
    const item = page(id);
    if (onlyChanged && !work.pages[id]) continue;
    if (filter && !(item.title + ' ' + id + ' ' + item.group).toLowerCase().includes(filter)) continue;
    if (!groups.has(item.group)) groups.set(item.group, []);
    groups.get(item.group).push(item);
  }
  const closed = JSON.parse(localStorage.getItem('pe.closed') || '{}');
  const tree = $('#tree');
  const scroll = tree.scrollTop;
  tree.replaceChildren();
  for (const [name, items] of groups) {
    const changed = items.filter((item) => work.pages[item.id]).length;
    const box = h('details', { class: 'group', open: filter || onlyChanged ? true : !(name in closed ? closed[name] : !/Alt\+B|Shift|Главные|Нов/.test(name)) },
      h('summary', {}, name + ' ', h('small', {}, '(' + items.length + (changed ? ', изменено ' + changed : '') + ')')));
    box.addEventListener('toggle', () => { const state = JSON.parse(localStorage.getItem('pe.closed') || '{}'); state[name] = !box.open; localStorage.setItem('pe.closed', JSON.stringify(state)); });
    for (const item of items) {
      box.append(h('div', { class: 'page' + (item.id === cur ? ' cur' : '') + (!lib.has(item.id) ? ' new' : work.pages[item.id] ? ' changed' : ''), title: item.id + (item.desc ? '\n' + item.desc : ''), onclick: () => show(item.id) }, item.title));
    }
    tree.append(box);
  }
  tree.scrollTop = scroll;
  $('#pageList').replaceChildren(...ids.map((id) => h('option', { value: id }, page(id).title + ' - ' + page(id).group)));
  $('#groups').replaceChildren(...[...new Set(ids.map((id) => page(id).group))].map((name) => h('option', { value: name })));
}

// ---------- showing a page ----------
function draw() {
  const item = page(cur);
  select(null);
  canvas.replaceChildren(...toDom(item.html).childNodes);
  if (mode === 'view') deadLinks();
  const board = item.window !== 'npc';
  const widths = board ? [[987, 'большая доска 987'], [633, 'родная доска 633']] : [[294, 'окно NPC 294'], [330, 'окно NPC 330']];
  const wanted = localStorage.getItem('pe.width.' + item.window);
  $('#width').replaceChildren(...widths.map(([value, label]) => h('option', { value, selected: String(value) === wanted }, label)));
  canvas.style.width = $('#width').value + 'px';
  $('#win').className = item.window;
  $('#winTitle').textContent = item.title;
  $('#pTitle').value = item.title;
  $('#pGroup').value = item.group;
  $('#pWindow').value = item.window;
  $('#pNotes').value = item.notes || '';
  const info = $('#pageInfo');
  info.replaceChildren();
  if (item.desc) info.append(item.desc, h('br'));
  if (item.source) info.append('Источник: ', h('code', {}, item.source), h('br'));
  if (item.bypass) info.append('Показывается по: ', h('code', {}, item.bypass), h('br'));
  if (item.id.startsWith('altb/')) info.append('Образец по коду: структура и кнопки настоящие, данные условные.');
  renderRefs();
  buttons();
}
function show(id, remember = true) {
  if (!exists(id)) return toast('Нет такой страницы: ' + id);
  finishText();
  cur = id;
  if (remember && trail[trail.length - 1] !== id) trail.push(id);
  localStorage.setItem('pe.cur', id);
  draw();
  if (!undo[cur]) undo[cur] = { list: [work.pages[cur] ? work.pages[cur].html : serialize(canvas)], at: 0 };
  buttons();
  renderTree();
  $('#stage').scrollTo(0, 0);
}
function deadLinks() {
  canvas.querySelectorAll('l2-button,a').forEach((el) => el.classList.toggle('dead', !resolve(el)));
}

// ---------- selection and the element form ----------
function select(el) {
  if (sel) { sel.classList.remove('sel'); sel.removeAttribute('draggable'); }
  sel = el && canvas.contains(el) && el !== canvas ? el : null;
  if (sel) { sel.classList.add('sel'); sel.setAttribute('draggable', 'true'); }
  renderElement();
}
function changed(el, redraw) {
  touch(el);
  decorate(canvas);
  commit();
  if (redraw) renderElement();
}
function attrField(el, label, name, options = {}) {
  const input = options.area ? h('textarea', { rows: options.rows || 3 }) : h('input', { type: options.type || 'text' });
  input.value = options.get ? options.get() : el.getAttribute(name) || '';
  if (options.placeholder) input.placeholder = options.placeholder;
  input.addEventListener('input', () => {
    const value = input.value;
    if (options.set) options.set(value);
    else if (value === '') el.removeAttribute(name);
    else el.setAttribute(name, value);
    decorate(canvas);
  });
  input.addEventListener('change', () => changed(el, options.redraw));
  return h('label', {}, label, input);
}
function selectField(label, pairs, value, onchange) {
  const input = h('select', {}, ...pairs.map(([key, text]) => h('option', { value: key, selected: String(key) === String(value) }, text)));
  input.addEventListener('change', () => onchange(input.value));
  return h('label', {}, label, input);
}
function renderElement() {
  const box = $('#element');
  box.replaceChildren();
  if (!sel) return box.append(h('p', { class: 'hint' }, 'Кликни элемент на странице. Двойной клик по тексту - править прямо на месте. Delete - удалить, Ctrl+D - копия.'));
  const el = sel;
  const tag = el.localName;
  const crumbs = h('div', { class: 'crumbs' });
  const chain = [];
  for (let node = el; node && node !== canvas; node = node.parentElement) if (node.matches(SELECTABLE)) chain.unshift(node);
  for (const node of chain) crumbs.append(h('button', { class: node === el ? 'on' : '', title: 'Выбрать: ' + describe(node), onclick: () => select(node) }, NAMES[node.localName] || node.localName));
  box.append(crumbs);

  if (tag === 'l2-button') {
    box.append(attrField(el, 'Подпись', 'value', { set: (value) => { el.setAttribute('value', value); if (el.getAttribute('autosize')) autoSize(el); } }));
    const isAuto = !!el.getAttribute('autosize');
    const current = isAuto ? 'auto' : FACES.findIndex((f) => String(f[0]) === el.getAttribute('width') && String(f[1]) === el.getAttribute('height'));
    box.append(selectField('Размер', [['auto', 'авто по длине подписи'], ...FACES.map((f, index) => [index, f[0] + ' × ' + f[1] + ' (' + f[2] + ')']), [-1, 'свой (как есть)']], current, (value) => {
      el.removeAttribute('autosize');
      if (value === 'auto') { el.setAttribute('autosize', '1'); autoSize(el); } else if (value >= 0) { el.setAttribute('width', FACES[value][0]); el.setAttribute('height', FACES[value][1]); }
      changed(el, true);
    }));
  }
  if (el.matches(PLAIN_TEXT) && !el.firstElementChild) {
    box.append(attrField(el, 'Текст', '', { area: true, get: () => el.textContent, set: (value) => { el.textContent = value; } }));
  }
  if (tag === 'font' || tag === 'span') {
    box.append(selectField('Цвет текста', COLORS.concat(COLORS.some((c) => c[0] === (el.getAttribute('color') || '')) ? [] : [[el.getAttribute('color'), el.getAttribute('color')]]), el.getAttribute('color') || '', (value) => {
      let target = el;
      if (tag === 'span' && value) {
        target = document.createElement('font');
        for (const attr of [...el.attributes]) if (attr.name !== 'class' && attr.name !== 'draggable') target.setAttribute(attr.name, attr.value);
        target.append(...el.childNodes);
        el.replaceWith(target);
      }
      if (value) target.setAttribute('color', value); else target.removeAttribute('color');
      touch(target);
      commit();
      select(target);
    }));
  }
  if (tag === 'l2-edit') {
    box.append(attrField(el, 'Имя поля (что вводят)', 'var'), h('div', { class: 'two' }, attrField(el, 'Ширина', 'width', { type: 'number' }), attrField(el, 'Высота', 'height', { type: 'number' })));
    box.append(selectField('Что вводят', [['', 'текст'], ['number', 'число']], el.getAttribute('type') || '', (value) => { if (value) el.setAttribute('type', value); else el.removeAttribute('type'); changed(el); }));
  }
  if (tag === 'l2-combobox') {
    box.append(attrField(el, 'Имя списка', 'var'), attrField(el, 'Варианты (по одному в строке)', 'list', { area: true, rows: 5, get: () => (el.getAttribute('list') || '').split(';').join('\n'), set: (value) => el.setAttribute('list', value.split('\n').map((s) => s.trim()).filter(Boolean).join(';')) }), attrField(el, 'Ширина', 'width', { type: 'number' }));
  }
  if (tag === 'l2-img') {
    box.append(attrField(el, 'Текстура / иконка (или опиши словами)', 'src'), h('div', { class: 'two' }, attrField(el, 'Ширина', 'width', { type: 'number' }), attrField(el, 'Высота', 'height', { type: 'number' })));
  }
  if (tag === 'td' || tag === 'th' || tag === 'table') {
    box.append(h('div', { class: 'two' }, attrField(el, 'Ширина', 'width'), selectField('Выравнивание', [['', 'как есть'], ['left', 'влево'], ['center', 'по центру'], ['right', 'вправо']], el.getAttribute('align') || '', (value) => { if (value) el.setAttribute('align', value); else el.removeAttribute('align'); changed(el); })));
  }
  if (el.closest('table') && el.closest('table') !== canvas && canvas.contains(el.closest('table'))) {
    box.append(h('div', { class: 'row' },
      h('button', { onclick: () => tableOp('row+') }, '+ строка'), h('button', { onclick: () => tableOp('col+') }, '+ колонка'),
      h('button', { onclick: () => tableOp('row-') }, '− строка'), h('button', { onclick: () => tableOp('col-') }, '− колонка')));
  }
  if (tag === 'l2-button' || tag === 'a') box.append(actionBox(el));
  box.append(attrField(el, 'Заметка для Claude об этом элементе', 'note', { area: true, placeholder: 'Что с ним не так, каким он должен быть…' }));
  box.append(h('div', { class: 'row' },
    h('button', { title: 'Передвинуть раньше', onclick: () => move(-1) }, '← раньше'), h('button', { title: 'Передвинуть позже', onclick: () => move(1) }, 'позже →'),
    h('button', { onclick: duplicate }, 'Копия'), h('button', { class: 'danger', onclick: remove }, 'Удалить')));
}
function autoSize(el) {
  const size = face(el.getAttribute('value') || '');
  el.setAttribute('width', size[0]);
  el.setAttribute('height', size[1]);
  el.setAttribute('fore', 'L2UI_ch3.' + size[2]);
  el.setAttribute('back', 'L2UI_ch3.' + size[2] + '_over');
}
function actionBox(el) {
  const box = h('div', { class: 'action' }, h('b', {}, 'Что делает и куда ведёт'));
  const now = resolve(el);
  if (el.getAttribute('action')) box.append(h('div', { class: 'code', title: 'Команда, которую кнопка шлёт серверу сейчас' }, el.getAttribute('action')));
  if (now) box.append(h('div', { class: 'hint' }, 'Сейчас ведёт на' + (now.guess ? ' (предположительно)' : '') + ': ', h('span', { class: 'link', onclick: () => show(now.id) }, page(now.id).title)));
  box.append(selectField('По нажатию', Object.entries(ACTS), el.getAttribute('act') || '', (value) => { if (value) el.setAttribute('act', value); else el.removeAttribute('act'); changed(el, true); }));
  const target = h('input', { list: 'pageList', placeholder: 'начни печатать название страницы…', value: el.getAttribute('goto') || '' });
  target.addEventListener('change', () => {
    const value = target.value.trim();
    if (value && !exists(value)) return toast('Нет страницы «' + value + '». Выбери из списка или создай новую.');
    if (value) { el.setAttribute('goto', value); if (!el.getAttribute('act') || el.getAttribute('act') === 'do') el.setAttribute('act', 'page'); } else el.removeAttribute('goto');
    changed(el, true);
  });
  box.append(h('label', {}, 'Страница или окно, куда ведёт', target));
  box.append(h('div', { class: 'row' },
    h('button', { disabled: !now, onclick: () => now && show(now.id) }, 'Перейти →'),
    h('button', { onclick: () => {
      const title = prompt('Название новой страницы (окна), которую открывает кнопка:', el.getAttribute('value') || el.textContent.trim());
      if (!title) return;
      const asWindow = el.getAttribute('act') === 'window';
      const id = createPage(title, page(cur).group, asWindow ? 'npc' : page(cur).window, '');
      el.setAttribute('goto', id);
      if (!asWindow) el.setAttribute('act', 'page');
      changed(el, true);
      toast('Страница «' + title + '» создана и привязана к кнопке. «Перейти →» откроет её.');
    } }, 'Создать новую страницу…')));
  box.append(attrField(el, 'Что должна делать (своими словами)', 'does', { area: true, placeholder: 'Например: выдать боту 1 000 000 адены и обновить страницу' }));
  return box;
}

// ---------- editing operations ----------
function fresh(node) {
  node.setAttribute('mark', 'new');
  return node;
}
function clean(node) {
  [node, ...node.querySelectorAll('*')].forEach((el) => { for (const name of ['note', 'does', 'goto', 'act', 'mark', 'draggable']) el.removeAttribute(name); el.classList.remove('sel'); });
  return fresh(node);
}
function insert(node) {
  if (mode !== 'edit') setMode('edit');
  if (!sel) canvas.append(node);
  else if (sel.matches(CONTAINER)) sel.append(node);
  else if (sel.matches('tr')) sel.closest('table').after(node);
  else sel.after(node);
  decorate(canvas);
  commit();
  select(node.matches(SELECTABLE) ? node : node.querySelector(SELECTABLE));
}
const html = (text) => { const holder = toDom(text); return holder.firstElementChild; };
const PALETTE = [
  ['Кнопка', () => fresh(html('<button value="Кнопка" autosize="1" width=66 height=21 back="L2UI_ch3.smallbutton2_over" fore="L2UI_ch3.smallbutton2">'))],
  ['Текст', () => fresh(html('<span>Текст</span>'))],
  ['Заголовок', () => fresh(html('<font color="LEVEL">Заголовок</font>'))],
  ['Поле ввода', () => fresh(html('<edit var="поле" width=120 height=14>'))],
  ['Список', () => fresh(html('<combobox var="список" width=120 list="Вариант 1;Вариант 2;Вариант 3">'))],
  ['Иконка', () => fresh(html('<img src="иконка предмета" width=32 height=32>'))],
  ['Линия', () => fresh(html('<div><img src="L2UI.SquareGray" width=' + Math.min(600, parseInt($('#width').value, 10) - 30) + ' height=1></div>'))],
  ['Блок-строка', () => fresh(html('<div><span>Новая строка</span></div>'))],
  ['Таблица…', () => {
    const size = (prompt('Таблица: строк × колонок', '3x3') || '').match(/(\d+)\D+(\d+)/);
    if (!size) return null;
    const row = '<tr>' + '<td><span>текст</span></td>'.repeat(Math.min(12, +size[2])) + '</tr>';
    return fresh(html('<table width="100%" cellpadding=2>' + row.repeat(Math.min(40, +size[1])) + '</table>'));
  }],
  ['Ряд вкладок', () => fresh(html('<table><tr>' + [1, 2, 3, 4].map((n) => '<td><button value="Вкладка ' + n + '" act="page" width=96 height=23 back="L2UI_ch3.bigbutton_over" fore="L2UI_ch3.bigbutton"></td>').join('') + '</tr></table>'))],
  ['Пагинация', () => fresh(html('<table><tr><td><button value="<" act="same" does="предыдущая страница списка" width=49 height=23 back="L2UI_ch3.smallbutton1_over" fore="L2UI_ch3.smallbutton1"></td><td><span>Стр. 1 / 5</span></td><td><button value=">" act="same" does="следующая страница списка" width=49 height=23 back="L2UI_ch3.smallbutton1_over" fore="L2UI_ch3.smallbutton1"></td></tr></table>'))],
  ['Стикер', () => fresh(html('<l2-note>Заметка: что здесь должно быть</l2-note>'))],
];
function gone(el) {
  if (el.getAttribute('mark') !== 'new') ensureWork(cur).deleted.push(describe(el));
}
function remove() {
  if (!sel) return;
  const el = sel;
  const next = el.nextElementSibling || el.previousElementSibling || el.parentElement;
  gone(el);
  el.remove();
  commit();
  setDirty();
  select(next && next.matches(SELECTABLE) ? next : null);
}
function duplicate() {
  if (!sel) return;
  const copy = clean(sel.cloneNode(true));
  sel.after(copy);
  commit();
  select(copy);
}
function move(delta) {
  if (!sel) return;
  const other = delta < 0 ? sel.previousElementSibling : sel.nextElementSibling;
  if (!other) return toast('Дальше двигать некуда: это край своего блока. Перетащи мышью в другой блок.');
  if (delta < 0) other.before(sel); else other.after(sel);
  touch(sel);
  commit();
}
function tableOp(op) {
  const table = sel.closest('table');
  const row = sel.closest('tr') || table.rows[table.rows.length - 1];
  const cell = sel.closest('td,th') || (row && row.cells[row.cells.length - 1]);
  if (!row || !cell) return;
  const index = cell.cellIndex;
  if (op === 'row+') { const copy = clean(row.cloneNode(true)); row.after(copy); select(copy.cells[Math.min(index, copy.cells.length - 1)]); }
  if (op === 'row-') { gone(row); select(null); row.remove(); }
  if (op === 'col+') for (const each of table.rows) { const base = each.cells[Math.min(index, each.cells.length - 1)]; if (base) base.after(clean(base.cloneNode(true))); }
  if (op === 'col-') { select(null); for (const each of table.rows) if (each.cells[index]) { if (each === row) gone(each.cells[index]); each.cells[index].remove(); } ensureWork(cur).deleted.push('колонка ' + (index + 1) + ' таблицы'); }
  decorate(canvas);
  commit();
  setDirty();
}

// ---------- text right on the page ----------
let editing = null;
function startText(el) {
  finishText();
  editing = el;
  el.removeAttribute('draggable');
  el.setAttribute('contenteditable', 'plaintext-only');
  if (el.contentEditable !== 'plaintext-only') el.setAttribute('contenteditable', 'true');
  el.dataset.before = el.textContent;
  el.focus();
  document.getSelection().selectAllChildren(el);
}
function finishText() {
  if (!editing) return;
  const el = editing;
  editing = null;
  el.removeAttribute('contenteditable');
  const before = el.dataset.before;
  delete el.dataset.before;
  if (el.firstElementChild) el.textContent = el.textContent;
  if (el.textContent !== before) { touch(el); commit(); }
  if (el === sel) { el.setAttribute('draggable', 'true'); renderElement(); }
}

// ---------- pages ----------
function createPage(title, group, windowType, content, base) {
  const id = 'new/' + (title.toLowerCase().replace(/[^a-zа-я0-9]+/gi, '_').replace(/^_|_$/g, '').slice(0, 30) || 'page') + '_' + Date.now().toString(36);
  work.pages[id] = { title, group: group || 'Новые страницы', window: windowType || 'board', html: content || '', notes: '', refs: [], deleted: [] };
  if (base) work.pages[id].base = base;
  setDirty();
  renderTree();
  return id;
}
function pageField(name, value) {
  ensureWork(cur)[name] = value;
  setDirty();
  if (name !== 'notes') { draw(); renderTree(); }
}

// ---------- references ----------
function renderRefs() {
  const refs = (work.pages[cur] && work.pages[cur].refs) || [];
  $('#refs').replaceChildren(...refs.map((ref) => {
    const caption = h('textarea', { placeholder: 'Что на картинке важно: «сделать как здесь вкладки», «такой список»…', value: ref.caption || '' });
    caption.addEventListener('change', () => { ref.caption = caption.value; setDirty(); renderRefColumn(); });
    return h('div', { class: 'ref' }, h('img', { src: '/refs/' + ref.file, onclick: () => zoom(ref.file) }), caption,
      h('button', { class: 'danger', title: 'Убрать референс', onclick: async () => {
        refs.splice(refs.indexOf(ref), 1);
        await fetch('/api/ref/delete', { method: 'POST', headers: { 'X-PanelEditor': '1' }, body: JSON.stringify({ file: ref.file }) });
        setDirty();
        renderRefs();
      } }, '×'));
  }));
  renderRefColumn();
}
function renderRefColumn() {
  const refs = (work.pages[cur] && work.pages[cur].refs) || [];
  $('#refColumn').replaceChildren(...(refs.length ? refs.map((ref) => h('figure', {}, h('img', { src: '/refs/' + ref.file, onclick: () => zoom(ref.file) }), h('figcaption', {}, ref.caption || ''))) : [h('p', { class: 'hint' }, 'У этой страницы нет референсов. Добавь картинку справа, в разделе «Страница».')]));
}
function zoom(file) {
  $('#overlay img').src = '/refs/' + file;
  $('#overlay').classList.add('on');
}
async function addRefs(files) {
  for (const file of files) {
    if (!file.type.startsWith('image/')) continue;
    const name = file.name && /\.\w+$/.test(file.name) ? file.name : 'paste.' + (file.type.split('/')[1] || 'png').replace('jpeg', 'jpg');
    try {
      const reply = await fetch('/api/ref?name=' + encodeURIComponent(name), { method: 'POST', headers: { 'X-PanelEditor': '1' }, body: file });
      if (!reply.ok) throw new Error('HTTP ' + reply.status);
      ensureWork(cur).refs.push({ file: (await reply.json()).file, caption: '' });
      setDirty();
      toast('Референс приложен к странице «' + page(cur).title + '»');
    } catch (error) {
      toast('Картинка не сохранена: ' + error.message);
    }
  }
  renderRefs();
}

// ---------- modes ----------
function setMode(next) {
  finishText();
  mode = next;
  document.body.classList.toggle('edit', mode === 'edit');
  document.body.classList.toggle('view', mode === 'view');
  document.querySelectorAll('#mode button').forEach((button) => button.classList.toggle('on', button.dataset.mode === mode));
  select(null);
  canvas.querySelectorAll('.dead').forEach((el) => el.classList.remove('dead'));
  if (mode === 'view') deadLinks();
}

// ---------- events ----------
canvas.addEventListener('click', (event) => {
  const el = event.target.closest(SELECTABLE);
  if (mode === 'view') {
    const button = event.target.closest('l2-button,a');
    if (!button || !canvas.contains(button)) return;
    const target = resolve(button);
    const does = button.getAttribute('does');
    if (target && target.id !== cur) { show(target.id); if (target.guess) toast('Переход угадан по коду команды - в игре может открыться другое.'); return; }
    return toast('«' + (button.getAttribute('value') || button.textContent.trim()) + '»' + (target ? '\nостаётся на этой странице' : '\nстраница не привязана') +
      (does ? '\nделает: ' + does : '') + (button.getAttribute('action') ? '\nкоманда: ' + button.getAttribute('action') : ''));
  }
  if (editing && editing.contains(event.target)) return;
  finishText();
  select(el && canvas.contains(el) ? el : null);
});
canvas.addEventListener('dblclick', (event) => {
  if (mode !== 'edit') return;
  const el = event.target.closest(SELECTABLE);
  if (!el || !canvas.contains(el)) return;
  if (el.matches(PLAIN_TEXT) && !el.firstElementChild) return startText(el);
  const input = $('#element input, #element textarea');
  if (input) { input.focus(); input.select(); }
});
canvas.addEventListener('keydown', (event) => {
  if (editing && (event.key === 'Escape' || (event.key === 'Enter' && !event.shiftKey))) { event.preventDefault(); finishText(); }
});
canvas.addEventListener('focusout', (event) => { if (editing && event.target === editing) finishText(); });
canvas.addEventListener('mouseover', (event) => {
  if (mode !== 'edit') return;
  canvas.querySelectorAll('.hover').forEach((el) => el.classList.remove('hover'));
  const el = event.target.closest(SELECTABLE);
  if (el && canvas.contains(el) && el !== canvas) el.classList.add('hover');
});
canvas.addEventListener('mouseleave', () => canvas.querySelectorAll('.hover').forEach((el) => el.classList.remove('hover')));

let dropAt = null;
function clearDrop() {
  canvas.querySelectorAll('.drop-before,.drop-after,.drop-in').forEach((el) => el.classList.remove('drop-before', 'drop-after', 'drop-in'));
  dropAt = null;
}
canvas.addEventListener('dragstart', (event) => {
  if (mode !== 'edit' || event.target !== sel || editing) return event.preventDefault();
  event.dataTransfer.setData('text/plain', 'element');
  event.dataTransfer.effectAllowed = 'move';
});
canvas.addEventListener('dragover', (event) => {
  if (!sel || event.dataTransfer.types.includes('Files')) return;
  let target = event.target.closest(SELECTABLE);
  const tag = sel.localName;
  if (tag === 'td' || tag === 'th') target = event.target.closest('td,th');
  else if (tag === 'tr') target = event.target.closest('tr');
  else if (target && target.matches('tr')) target = target.closest('table');
  clearDrop();
  if (!target || !canvas.contains(target) || target === canvas || sel.contains(target)) return;
  const box = target.getBoundingClientRect();
  let where;
  if (tag === 'tr') where = event.clientY < box.top + box.height / 2 ? 'before' : 'after';
  else if (tag !== 'td' && tag !== 'th' && target.matches(CONTAINER)) where = 'in';
  else if (target.matches('table') || box.width > 320) where = event.clientY < box.top + box.height / 2 ? 'before' : 'after';
  else where = event.clientX < box.left + box.width / 2 ? 'before' : 'after';
  target.classList.add('drop-' + where);
  dropAt = { target, where };
  event.preventDefault();
});
canvas.addEventListener('drop', (event) => {
  if (!dropAt || !sel) return;
  event.preventDefault();
  const { target, where } = dropAt;
  clearDrop();
  if (where === 'in') target.append(sel); else if (where === 'before') target.before(sel); else target.after(sel);
  touch(sel);
  commit();
});
canvas.addEventListener('dragend', clearDrop);

document.addEventListener('keydown', (event) => {
  const typing = event.target.matches('input,textarea,select,[contenteditable]');
  const ctrl = event.ctrlKey || event.metaKey;
  if (ctrl && event.code === 'KeyS') { event.preventDefault(); save(); return; }
  if (typing) return;
  if (ctrl && event.code === 'KeyZ') { event.preventDefault(); step(event.shiftKey ? 1 : -1); }
  else if (ctrl && event.code === 'KeyY') { event.preventDefault(); step(1); }
  else if (ctrl && event.code === 'KeyD') { event.preventDefault(); duplicate(); }
  else if (event.key === 'Delete' && sel && mode === 'edit') remove();
  else if (event.key === 'Escape') { select(null); $('#overlay').classList.remove('on'); }
});
document.addEventListener('paste', (event) => {
  const files = [...(event.clipboardData ? event.clipboardData.files : [])].filter((file) => file.type.startsWith('image/'));
  if (files.length) { event.preventDefault(); addRefs(files); }
});
const dropBox = $('#drop');
['dragenter', 'dragover'].forEach((name) => dropBox.addEventListener(name, (event) => { event.preventDefault(); dropBox.classList.add('over'); }));
['dragleave', 'drop'].forEach((name) => dropBox.addEventListener(name, () => dropBox.classList.remove('over')));
dropBox.addEventListener('drop', (event) => { event.preventDefault(); addRefs([...event.dataTransfer.files]); });
$('#refFile').addEventListener('change', (event) => { addRefs([...event.target.files]); event.target.value = ''; });
$('#overlay').addEventListener('click', () => $('#overlay').classList.remove('on'));

$('#palette').append(...PALETTE.map(([label, make]) => h('button', { onclick: () => { const node = make(); if (node) insert(node); } }, label)));
$('#mode').addEventListener('click', (event) => event.target.dataset.mode && setMode(event.target.dataset.mode));
$('#undo').addEventListener('click', () => step(-1));
$('#redo').addEventListener('click', () => step(1));
$('#save').addEventListener('click', save);
$('#back').addEventListener('click', () => { if (trail.length > 1) { trail.pop(); show(trail[trail.length - 1], false); } });
$('#grid').addEventListener('change', (event) => document.body.classList.toggle('grid', event.target.checked));
$('#marks').addEventListener('change', (event) => document.body.classList.toggle('marks', event.target.checked));
$('#refSide').addEventListener('change', (event) => document.body.classList.toggle('refside', event.target.checked));
$('#width').addEventListener('change', (event) => { localStorage.setItem('pe.width.' + page(cur).window, event.target.value); canvas.style.width = event.target.value + 'px'; });
$('#filter').addEventListener('input', renderTree);
$('#onlyChanged').addEventListener('change', renderTree);
$('#globalNotes').addEventListener('change', (event) => { work.notes = event.target.value; setDirty(); });
$('#pTitle').addEventListener('change', (event) => pageField('title', event.target.value.trim() || page(cur).title));
$('#pGroup').addEventListener('change', (event) => pageField('group', event.target.value.trim() || 'Новые страницы'));
$('#pWindow').addEventListener('change', (event) => pageField('window', event.target.value));
$('#pNotes').addEventListener('change', (event) => pageField('notes', event.target.value));
$('#newPage').addEventListener('click', () => {
  const title = prompt('Название новой страницы или вкладки:');
  if (title) show(createPage(title, cur ? page(cur).group : '', cur ? page(cur).window : 'board', ''));
});
$('#dupPage').addEventListener('click', () => {
  finishText();
  const item = page(cur);
  const title = prompt('Название копии:', item.title + ' (вариант)');
  if (title) show(createPage(title, item.group, item.window, serialize(canvas), cur));
});
$('#resetPage').addEventListener('click', () => {
  if (!work.pages[cur] || !confirm('Вернуть страницу «' + page(cur).title + '» к тому, что сейчас в игре? Твои правки, заметки и референсы этой страницы пропадут.')) return;
  delete work.pages[cur];
  delete undo[cur];
  setDirty();
  show(cur, false);
});
$('#delPage').addEventListener('click', () => {
  if (lib.has(cur) || !confirm('Удалить страницу «' + page(cur).title + '»?')) return;
  delete work.pages[cur];
  delete undo[cur];
  setDirty();
  trail.length = 0;
  show(libOrder[0]);
});
window.addEventListener('beforeunload', (event) => { if (dirty) { save(); event.preventDefault(); event.returnValue = ''; } });

// ---------- start ----------
(async function start() {
  document.body.classList.add('edit', 'marks');
  try {
    const [library, saved] = await Promise.all([fetch('/api/library').then((r) => r.json()), fetch('/api/work').then((r) => r.json())]);
    for (const item of library.pages) { lib.set(item.id, item); libOrder.push(item.id); }
    commands = library.commands || {};
    work = { notes: saved.notes || '', pages: saved.pages || {} };
    for (const mine of Object.values(work.pages)) { mine.refs = mine.refs || []; mine.deleted = mine.deleted || []; }
    $('#globalNotes').value = work.notes;
    $('#status').textContent = 'страниц: ' + lib.size + ', изменено: ' + Object.keys(work.pages).length;
    const last = localStorage.getItem('pe.cur');
    const first = exists(last) ? last : libOrder.find((id) => id === 'altb/panel/00_home.htm') || libOrder.find((id) => id === 'admin/main_menu.htm') || libOrder[0];
    if (first) show(first); else renderTree();
  } catch (error) {
    $('#status').textContent = 'Нет связи с сервером макетника: ' + error.message;
    $('#status').className = 'err';
  }
})();
