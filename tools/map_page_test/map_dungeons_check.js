'use strict';
/*
 * ADR-1001: self-check of the pure functions of the dungeons' inside on the route map editor (src\aibots\web\map_dungeons.js)
 * under Node, on made-up data - no browser, no server, no Leaflet. Run from the project root:
 * node tools\map_page_test\map_dungeons_check.js
 * The last line is "MAP DUNGEONS CHECK ALL OK (N)" or "MAP DUNGEONS CHECK FAILED (k of N)"; the exit code 0 / 1.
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
const file = path.join(web, 'map_dungeons.js');
check(childProcess.spawnSync(process.execPath, ['--check', file]).status === 0, 'map_dungeons.js parses');
let D;
try {
	D = require(file);
} catch (e) {
	console.log('FAIL: map_dungeons.js does not load under Node: ' + e.message);
	console.log('MAP DUNGEONS CHECK FAILED (load)');
	process.exit(1);
}

const mobs = [
	{ id: 21208, name: 'Hallowed Watchman', level: 20, aggr: false, count: 2 },
	{ id: 21209, name: 'Hallowed Seer', level: 22, aggr: true, count: 2 },
	{ id: 21166, name: 'Lith Scout', level: 21, aggr: false, count: 3 },
];
const room = { n: 7, name: 'ssq01_1824_ssq02', x: 1, y: 2, z: -5046, o: [0, 0, 1000, 0, 1000, 400, 0, 400], mobs };

eq(D.levels(mobs), '20–22', 'the levels of a room');
eq(D.levels([mobs[0]]), '20', 'one level');
eq(D.levels([]), '', 'no monsters - no levels');
eq(D.levels(undefined), '', 'no list - no levels');
eq(D.count(mobs), 7, 'how many monsters');
eq(D.count(undefined), 0, 'no list - nobody');
eq(D.aggressive(mobs), true, 'a room with an aggressive monster');
eq(D.aggressive([mobs[0], mobs[2]]), false, 'a quiet room');
eq(D.mobLines(mobs), ['Hallowed Seer — 22 ур., агр. ×2', 'Lith Scout — 21 ур. ×3', 'Hallowed Watchman — 20 ур. ×2'], 'the lines of the card, the strongest first');
eq(D.label(room), '7 · 20–22 ур. · ×7', 'the label inside the room');
eq(D.label({ n: 3, mobs: [] }), '3 · ×0', 'the label of an empty room');
eq(D.title({ name: 'Necropolis of Sacrifice', min: 20, max: 30, necro: true }), 'Necropolis of Sacrifice (20–30) — некрополь', 'the line of a necropolis');
eq(D.title({ name: 'Catacomb of the Heretic', min: 30, max: 40, necro: false }), 'Catacomb of the Heretic (30–40) — катакомбы', 'the line of a catacomb');
eq(D.pairs(room.o), [[0, 0], [1000, 0], [1000, 400], [0, 400]], 'the outline as pairs');
eq(D.pairs([1, 2, 3]), [[1, 2]], 'an odd tail is dropped');
eq(D.pairs(undefined), [], 'no outline');
eq(D.summary({ rooms: [room, { n: 8, mobs: [{ level: 30, count: 1, aggr: false, name: 'x' }] }] }), '2 комнат, монстров 8, уровни 20–30', 'the dungeon in a few words');

eq(D.seats({ inside: 5, seats: 76 }), 'ботов внутри 5 из 76', 'how full the dungeon is');
eq(D.seats({}), 'ботов внутри 0 из 0', 'no numbers - zeros');

const sq = [[0, 0], [1000, 0], [1000, 400], [0, 400]];
eq(D.insidePairs(sq, 950, 380), true, 'a corner of a long room is inside');
eq(D.insidePairs(sq, 1001, 200), false, 'a step out is not');
const labRooms = [{ id: 'far', x: 5000, y: 5000, z: 0 }, { id: 'sacrifice_07', x: 500, y: 200, z: -5046, fixed: false, camp: [1, 2, 3] }];
eq(D.labRoomIn(room, labRooms).id, 'sacrifice_07', "the lab's room inside a room of the plan");
eq(D.labRoomIn(room, [labRooms[0]]), null, 'no lab room there');
eq(D.labRoomIn(room, undefined), null, 'the lab has no rooms yet');
eq(D.campText(labRooms[1]), 'точку отвода группа нашла сама', 'a point a group found');
eq(D.campText({ fixed: true, camp: [1, 2, 3] }), 'точка отвода закреплена владельцем', "the owner's point");
eq(D.campText({ fixed: false }), 'точки отвода нет', 'no point yet');
eq(D.campText(null), 'точки отвода нет', 'no lab room - no point');

// ---------------------------------------------------------------- the page: reads only, wired into the map
const js = fs.readFileSync(file, 'utf8');
check(!/method:\s*'POST'/.test(js) && !js.includes('X-AiMap') && !js.includes('fetch('), 'the script sends nothing by itself - only through the page helper');
check((js.match(/P\.api\('api\/dlab\/room'/g) || []).length === 2 && !/P\.api\('api\/(?!dlab\/room'|height|dungeons)/.test(js), 'the only writes are the two buttons of a pull point');
check(js.includes("page.api('api/dungeons')") && js.includes("'api/dungeon/plan?name=' + encodeURIComponent(d.name)"), 'it asks the list and the plan');
const html = fs.readFileSync(path.join(web, 'index.html'), 'utf8');
check(html.includes('<script src="map_dungeons.js"></script>') && html.indexOf('map_dungeons.js') < html.indexOf('src="map.js"'), 'the map page loads it before map.js');
check(html.includes('id="dungeonPick"') && html.includes('id="dungeonInfo"'), 'the list of the dungeons and its line are on the page');
check(fs.readFileSync(path.join(web, 'map.js'), 'utf8').includes('if (window.AiMapDungeons) window.AiMapDungeons.attach(window.AiMapPage);'), 'map.js starts it');

console.log(failed ? 'MAP DUNGEONS CHECK FAILED (' + failed + ' of ' + total + ')' : 'MAP DUNGEONS CHECK ALL OK (' + total + ')');
process.exit(failed ? 1 : 0);
