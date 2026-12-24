## 18zy. Core 03.12b: дуалы в ГМ-шопе, Варсмиты только на тестах, аугмент не падает, резерв сумки и «дорогие» предметы, Кенсел — случайные бафы, профессия первой, пати до 9, вражда народов словами (2026-12-03, квиз владельца)

**ГМ-шоп.** `kb\tools\gen_gmshop.py`: тип `DUAL` — своя вкладка «Duals» (`ORDER` дописан в конец — ID прочих листов не сдвинулись: D `9100216`, C `9100316`;
`DISPLAY` — порядок кнопок: после «Swords 2H»); в лист — только дуалы, кованые в ванильных мультиселлах (`smithed`), без Shadow / Monster Only; `*`-дуалы (не
продаются) — тоже, если кованые. `kb\gear.json` — `gm: true` у 60 ID (AiBrain покупает их в ГМ-шопе). `50100.htm` не перегенерирован (кнопка GHP 9100404 — ручная).

**Варсмиты.** Раньше (18zl) — постоянный Варсмит 76 в каждом клане замка. Теперь `AiSiegeSmith.forTest(castle, gm)` из `AiSiegeDebug.start` (тест `//aibot siege`):
создаёт под кланы теста, запоминает (`data\aibots\siege_smiths.json` — `{"cleaned": bool, "test": ["castleId:name"]}`), `endTest(castleId)` удаляет в конце и при отмене.
`cleanup()` (через 180 с после старта, один раз — `cleaned`; вручную `//aibot smiths`): имена из `log\java*.log` по строке `AiSiegeSmith: X Lv N Warsmith -> ` и
оставшиеся тестовые → `AiBotManager.deleteBot(name, why)`: не бот / глава клана — остаётся; `AiClanCore.remove`, деспаун, `active.txt`, `storeAndDelete`,
`GameClient.deleteCharByObjId`, лоты Маркета (`AiBazaar.forget`), персона — в `data\aibots\archive\<время>\memory`.

**Аугмент.** Крючок H15 (09): `Player#onDieDropItem`, перед `itemDrop.isTimeLimitedItem() ||` — `itemDrop.isAugmented() ||`. Ядро роняло аугмент, когда
`AltAllowAugmentTrade = True` (`isDropable`); теперь — никогда, у бота и живого.

**Сумка.** `AiBag.RESERVE` 20 слотов (квест-награда, крафт, дроп РБ): `mustUnload(stacks, limit)` — 80 % или `limit − stacks < 20`; `lowRoom(p)` — `AiReflex` не
спойлит, `AiHunt.loot` выключает подбор автоплея и не идёт за вещами. `npcWhenFull(id, wish)` — последний аргумент `unloadTo` (`cheap`) в `AiSocial.sortBag`: STORE
без места на складе → торговцу, если не «дорогой», не цель, часть / рецепт `AiBrain.cheapGood` (ниже B, не топ), ресурс — не топ; иначе остаётся (Маркет / склад).
«Дорогие»: `keepIds()` — `data\aibots\keep_items.json` (`{"ids": [...]}`, перечитка по mtime, не чаще 10 с), `expensive(id)`; в `sortBag` SELL «дорогого» →
TRADE (экипировка) или STORE. Карта: `GET/POST /api/keepitems` (`AiMap` → `AiBag.keepJson / saveKeep`), вкладка «Дорогие» (`web\index.html`, `map.js`:
`loadKeep / saveKeep / renderKeep`) — текст с ID через запятую, список с названиями (`ItemData`). `parseIds` — числа до 6 цифр, > 0, без повторов.

**Кенсел.** Эффект `DispelRandom` (`src\datapack\scripts\handlers\skill\effects\DispelRandom.java`, оверлей шага 10 раздел 3; регистрация — раздел 13, строка
`DispelRandom.class,` после `DispelBySlotProbability.class,` в `EffectMasterHandler.java`; скрипты компилируются при старте). Мгновенный, `EffectType.DISPEL`.
Параметры — дочерние элементы `<effect>` (DocumentBase, без XSD): `max` (3), `chance` (−1 — всегда; иначе `chance / resMod × (1 + (магУр − урЦели) / 100)`, 5–95 %,
`resMod` — из `CANCEL_VULN` цели и `CANCEL_PROF` кастера, как `Formulas#calcCancelEffects`), `skillRate` (true — `Formulas.calcEffectSuccess` скилла, свой ролл:
у мгновенных эффектов ядро его не делает). Цель — не РБ; бафы `getBuffs()` + `getDances()` с `canBeStolen`, перемешаны, снимается `Rnd.get(1, max)`
(`stopSkillEffects(REMOVED, skill)`). Раздел 13 шага 10 (`Protect-L2Edit`, правку пользователя не трогает): 4094 `DispelAll` → `max 3`; 4177 → `max 5`;
1056 `DispelByCategory` (5 % на баф, до 5) → `max 5, chance 50`; 342 (25 %, до 5) → `max 10, skillRate`.

**Профессия.** `AiQuest.prefersQuest`: при полном плане квестов — всегда квест (было: «адена на взнос в сумке — купить», Core 07.11, и стратегия карьеры BUY);
`PROF_QUEST_GRACE` 5 — на уровне профы +5 без пруфов `_profByQuest = false` → `AiReflex.professionCheck` покупает. `PROF_QUEST_BEFORE` 1 — `choose` берёт квест на
профу с уровня −1 (было −2); `proofPick(p)` — какой взял бы сейчас; `tick`: активный не-профный квест откладывается (`end()`, без бана), если `proofPick` есть.
18.12 (ADR-0082): начало окна — `AiQuest.proofStart(change, classId)`: наименьший `min` квестов-испытаний перехода по `quest_plan.json`, открытых классу,
но не позже профы −`PROF_QUEST_BEFORE` (вторая профа — 35 вместо 39); его зовут `proofPick`, `choose` и `AiSocial.snapshot` (`profByQuest`); каждый квест —
со своего `min`, конец окна прежний.
`professionFocus()` — `AiGroup`: не идёт в пати по постам и раз в минуту выходит из пати (если пати не помогает с квестом). `professionLate(p)` — уровень профы
достигнут, класс прежний, тир продаётся → `AiHunt.workLevel` −`PROF_LATE_LEVELS` 5. `AiBrain.professionFund(tier, level, grade)` — взнос копится при любом
оружии (было: 2-я — с оружием грейда уровня, 3-я — с A); склад — как в N1 (`plan`: недостающее — из банка в этот поход). `AiTactics.weak`: правило
`OBSOLETE_GAP` (маг. уровень на 14 ниже) не трогает нюк, сильнейший в своём виде (`bestOfKind` — `bestPower` магии / физики, цель ONE).

**Пати и РБ.** `AiGroup.MAX_MEMBERS` 5 → 9, `MAX_WITH_SUPPORT` 7 → 9; пост на доске снимается при полной пати (было 4), лидер ищет ещё до 9 (было — до 4).
`AiRaid.MIN_PARTY` 7 → 9: `compose(pool, level, seats)` — ровно `seats` ботов (`seats(r)`: 9, первый сквад живого зовущего — 8); сбор: старт, когда у босса все боты
сквадов (`r.roles.size()`), по таймеру `GATHER_MS` — неполный сбор → «не собрали полную группу (N из M)». Кланы-помощники — `fitCount ≥ 9`.

**Народы.** Отказы эльф ↔ тёмный эльф давала модель: в промпте чата текст народа («кровные враги», «ненавидят»). `AiChronicle.FEUD_RULE` — в `chatPersona` после
текста народа (после обрезки 520): вражда в словах, отказ — раз из шести. Код: `feud(a, b)`, `FEUD_REFUSAL` 1/6 — `AiBotManager.onPartyInvite` (живой зовёт; шёпот
`feudRefusal`), `AiGroup` (пост бота; заметка `feudReason`); вступил в пати с другим народом — `feudInParty` (половина раз) в чат группы.

**Лог.** LEVEL / QUEST: «PROFESSION … EARN by quest (quests first (quiz 03.12) …; the fee from Lv N)», «CHOSE profession quest …», «QUEST #… put aside - the profession
quest comes first»; GROUP: «не пошёл в группу к X - иду за профессией», «… - <вражда>», «пора делать квест на профессию»; RAID: «не собрали полную группу»;
PARTY: «declined X: the old feud of the races (1 in 6)»; java0.log: «AiBotManager: X deleted (…)», «AiSiegeSmith: test Warsmith X Lv N for Clan (castle id)».

**Харнесс** `tools\party_prof_test\PartyProfTest.java` (пакет модуля; без игры, БД и KB): пати до 9 (`fitFacts`), `feud`, 1/6 на 60 000 бросков, `FEUD_RULE`,
константы профессии, `professionFund` при No grade. 03.12: ALL OK, 20. `BagRoomTest` — резерв 20 (лимит 80: 60 нет, 61 да), `parseIds`, `npcWhenFull`: ALL OK, 78.

**Файлы.** Новые: `src\datapack\scripts\handlers\skill\effects\DispelRandom.java`, `src\datapack\multisell\custom\9100216.xml`, `9100316.xml`,
`tools\party_prof_test\PartyProfTest.java`. Изменены: AiSiegeSmith, AiSiegeDebug, AiBotManager (`deleteBot`, `onPartyInvite`), AiBag, AiSocial (`sortBag`), AiHunt (`loot`,
`workLevel`), AiReflex (спойл), AiMap, `web\index.html`, `map.js`, `map.css`, AiQuest, AiBrain, AiTactics, AiGroup, AiRaid, AiChronicle, AiPersona, `kb\tools\gen_gmshop.py`,
`kb\gear.json`, `50100-2.htm`, `50100-3.htm`, `setup\09_build_bots.ps1` (H15), `setup\10_server_rules.ps1` (раздел 13), `tools\bag_test\BagRoomTest.java`.
