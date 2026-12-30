#!/usr/bin/env node
/*
 * ADR-1005 (owner's quiz 28.12): self-check of the page "Textbook" (src\aibots\web\textbook.js) under Node - the syntax, the pure
 * part (TextbookLogic: the words of every rule, what changed in the form, the bounds, what waits for the button), the text of
 * textbook.html (the ids the script uses, no inline script, the menu, the three buttons).
 * The last line: "TEXTBOOK CHECK ALL OK (N)" or "TEXTBOOK CHECK FAILED (...)".
 */
'use strict';
const fs = require('fs');
const path = require('path');
const { execFileSync } = require('child_process');

const web = path.join(__dirname, '..', '..', 'src', 'aibots', 'web');
let checks = 0;
let fails = 0;
function check(ok, what) {
	checks++;
	if (!ok) {
		fails++;
		console.log('FAIL ' + what);
	}
}

const file = path.join(web, 'textbook.js');
let syntax = true;
try {
	execFileSync(process.execPath, ['--check', file], { stdio: 'pipe' });
} catch (e) {
	syntax = false;
}
check(syntax, 'textbook.js: the syntax (node --check)');

const T = require(file);
const java = fs.readFileSync(path.join(__dirname, '..', '..', 'src', 'aibots', 'AiTextbook.java'), 'utf8');
const keys = Array.from(java.matchAll(/m\.put\("([a-zA-Z0-9]+)", new Key\(/g)).map(m => m[1]);
check(keys.length === 19, 'the textbook has 19 rules (' + keys.length + ')');
for (const k of keys) check(typeof T.LABELS[k] === 'string' && /[а-яё]/i.test(T.LABELS[k]), 'the page has Russian words for the rule ' + k);
check(Object.keys(T.LABELS).every(k => keys.includes(k)), 'the page names no rule the textbook does not have');
check(T.label('nothing') === 'nothing', 'an unknown rule is shown by its key');

const rules = [{ key: 'pack2', def: 2, min: 1, max: 4, draft: 2, released: 2 }, { key: 'gapMin', def: 30, min: 5, max: 240, draft: 45, released: 30 }];
check(JSON.stringify(T.changed(rules, { pack2: 2, gapMin: 45 })) === '{}', 'nothing typed - nothing to save');
check(JSON.stringify(T.changed(rules, { pack2: 3, gapMin: 45 })) === '{"pack2":3}', 'only the changed number goes to the server');
check(JSON.stringify(T.changed(rules, { pack2: NaN, gapMin: 45 })) === '{}', 'an empty field is not sent');
check(T.valid(rules[0], 4) && !T.valid(rules[0], 5) && !T.valid(rules[0], 0) && !T.valid(rules[0], 2.5) && !T.valid(rules[0], NaN), 'a number is inside the bounds of its rule');
check(!T.pendingKey(rules[0]) && T.pendingKey(rules[1]), 'a rule whose draft differs from what the bots have waits for the button');
const plan = { healers: 3, tanks: 2, waitMs: 7000, manaPct: 90, retreatDead: 4, margin: 1, bossFirst: true, from: 'a' };
check(T.samePlan(plan, Object.assign({}, plan, { from: 'b' })) && !T.samePlan(plan, Object.assign({}, plan, { tanks: 1 })) && !T.samePlan(plan, undefined), 'a raid plan is the same by its numbers, not by where it came from');

const js = fs.readFileSync(file, 'utf8');
const html = fs.readFileSync(path.join(web, 'textbook.html'), 'utf8');
const ids = new Set(Array.from(js.matchAll(/\$\('([A-Za-z0-9]+)'\)/g)).map(m => m[1]));
Array.from(js.matchAll(/n\('([A-Za-z0-9]+)'\)/g)).forEach(m => ids.add(m[1]));
check(ids.size >= 15, 'textbook.js asks for its elements by id (' + ids.size + ')');
for (const id of ids) check(new RegExp('id="' + id + '"').test(html), 'textbook.html has the element #' + id);
// The review of 29.12 (third look), owner 29.12: the plans the clans won with and the owner's own - two kinds, the won one first.
const rows = T.planRows({ draft: { 25010: plan }, released: { 25010: plan, 25020: plan } }, { draft: { 25010: plan, 25005: plan }, released: {} });
check(rows.length === 4 && rows.map(r => r.id + (r.hand ? 'h' : 'c')).join(' ') === '25005h 25010c 25010h 25020c', 'the table of raid plans: by the boss, a clan\'s plan before the owner\'s (' + rows.map(r => r.id + (r.hand ? 'h' : 'c')).join(' ') + ')');
check(rows[3].draft === undefined && rows[3].released === plan && rows[0].released === undefined, 'a row knows its draft and what the bots have');
check(T.planRows({ draft: {}, released: {} }, undefined).length === 0 && T.planRows(undefined, undefined).length === 0, 'no plans, an older server without the owner\'s plans - no rows, nothing is thrown');
check(/handDrop: Number\(id\)/.test(js) && /raidDrop: Number\(id\)/.test(js), 'the button of a row takes out the plan of its kind');
check(/send\(row\.hand \? \{ handDrop: Number\(id\) \} : \{ raidDrop: Number\(id\) \}, 'план убран из черновика', true\)/.test(js) && /'план записан в черновик', true\)/.test(js) && /show\(st, keepForm === true\)/.test(js), 'review 29.12 (3): the buttons of the raid plans keep the numbers typed into the rules and not saved yet');
check(!/<script(?![^>]*\bsrc=)[^>]*>/i.test(html), 'textbook.html: no inline script');
check(/id="releaseBtn"[^>]*>Выпустить ботам</.test(html) && /id="saveBtn"/.test(html) && /id="revertBtn"/.test(html), 'the three buttons: save the draft, take it back, release to the bots');
check(/'X-AiMap': '1'/.test(js) && /fetch\('\/api\/textbook'/.test(js), 'the page posts to /api/textbook with the header of the map pages');
check(/confirm\(/.test(js.slice(js.indexOf("$('releaseBtn')"))), 'the release asks before it changes the live bots');
const dlab = fs.readFileSync(path.join(web, 'dlab.html'), 'utf8');
const nav = s => (s.match(/<nav class="topnav"[\s\S]*?<\/nav>/) || [''])[0].replace(/ on" aria-current="page"/g, '"').replace(/class="item on"/g, 'class="item"');
check(nav(html) === nav(dlab) && nav(html).length > 200, 'the menu of the page is the menu of the other pages');
check(/href="textbook\.html"/.test(dlab) && /href="textbook\.html"/.test(fs.readFileSync(path.join(web, 'rlab.html'), 'utf8')), 'both lab pages lead to the textbook');

console.log(fails === 0 ? 'TEXTBOOK CHECK ALL OK (' + checks + ')' : 'TEXTBOOK CHECK FAILED (' + fails + ' of ' + checks + ')');
process.exit(fails === 0 ? 0 : 1);
