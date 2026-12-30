## 18zzzzg. Лаборатория подземелий (25.12, ADR-0143)

Тестовые персонажи для катакомб и некрополей, которых создаёт и ведёт только страница `http://127.0.0.1:8787/dlab.html`;
ничего само не запускается. Семья с фасадом: вне неё зовётся только `AiDungeonLab.*` (вход страницы и чата —
`AiDungeonLabApi.handle / heard`).

**Файлы.**
- `AiDungeonLab.java` (тело) — `is`, `init` (чтение записи, пульс 500 мс), `tick` (держит бота вместо его жизни), `onDeath`,
  `create` → `make` (персонаж, класс, уровень, `dress`), `give`, `remove`, `start` (единственное место, где группа становится
  запущенной), `stop`, `reset` («на старт»: воскресить, HP / MP / CP, место, пати), `fact`, `stateJson`, `metaJson`.
- `AiDungeonLabDrive.java` (тело) — `order` / `pump` (ручные команды: `AiAgentRun` с правом `LAB`), `botTick` (раз в 3 с:
  `stand` / `room` / `train` / `auto`), `groupTick` → `sweep` / `trainTick` (фазы `REST → PULL → BACK → FIGHT`, `DOWN`) /
  `autoTick` (ADR-1001: `MOVE`, `DONE`; `enter`, `finish`; память похода `Walk` — только в памяти, заново с каждым «Старт»).
- `AiDungeonLabTactic.java` (логика, только JDK; ADR-1001) — числа тактики режима `AUTO`: `corridor`, `packSize`,
  `roomLevel`, `fits`, `nextFit`, `end`, `manaNeed`, `waitsMana`, `puller`, `fan`.
- `AiDungeonLabOwner.java` (тело) — живой ГМ: `gm`, `showcase` + `keep`, `roomHere`, `mobsAround`, `nearestDungeon`, `bring`,
  `placeOf`, `mark`, `say`.
- `AiDungeonLabState.java` (логика) — `Spec` (бот), `Group` (подземелье, старт, режим, комнаты, параметры, тягач, итог
  похода `report`), `Room`, точки отвода владельца `camp` / `setCamp`, `Instruction`; пределы `MAX_BOTS` 27, `MAX_GROUPS` 9,
  `GROUP_SIZE` 9, `MAX_ROOMS` 600; таблица `PARAMS`.
- `AiDungeonLabLog.java` (логика, только JDK) — лента: `add`, `since`, `tail`, `flush`; `KEEP` 30 000, страница 2 000.
- `AiDungeonLabApi.java` (логика) — пути `READS` / `WRITES`, `handle`, мост чата `heard`, слова `word` / `roomWords`.
- Страница `src\aibots\web\dlab.html`, `dlab.js`; ссылка «Катакомбы» в шапке карты.

**План подземелий** (28.12, ADR-1001). `AiDungeonPlan.java` (логика, только JDK) читает один раз файлы спавна сервера
`data\spawns\Catacombs\*.xml` и отдаёт по имени подземелья (`AiSignsRules.DUNGEONS`) его комнаты — `Area`: имя территории,
контур, высоты, монстры `{id, число}`; `at` (комната точки), `inside` / `near` (точка в контуре, `EDGE` 150), `room` (точка в
комнате любого подземелья), `box`, `seats` / `full` (вместимость, `SEATS_PER_ROOM` 2). Кто спрашивает: лаборатория
(`AiDungeonLabOwner.roomsFromSpawns`, `fillMobs`, `AiDungeonLabDrive.shape` / `holds` / `leashOf` → `AiHunt.labShape`),
охота живого бота на вылазке (`AiHunt.dungeonRoom`), выбор подземелья (`AiSignsParty.candidates` → `AiSignsRules.hasSeat`,
`inside`), карта. `AiMapDungeons.java` (тело) — `GET /api/dungeons` (14 подземелий: уровни, вход, рамка плана, боты внутри и
мест, комнаты с контуром и монстрами) и `GET /api/dungeon/plan?name=` (PNG: пол, стены и скала по геодате на высоте
подземелья, клетка 16, рисуется один раз); страница — `web\map_dungeons.js` (список «Подземелье изнутри» на вкладке
«Слои»), проверка `tools\map_page_test\map_dungeons_check.js`. В ответе `/api/dungeons` у подземелья — `lab`: комнаты
лаборатории с точкой отвода (`camp`, `fixed`): закреплённая владельцем (`AiDungeonLabState.camp`) или найденная группой
(`found`, пишет `AiDungeonLabDrive` в фазе `MOVE`). Карта читает; пишет только по кнопке точки отвода — `POST /api/dlab/room`
с `camp` (точка мышью, высота из `/api/height`) или `"camp": "none"`.

**Режим `AUTO`** (28.12, ADR-1001; квиз 28.12 и слова владельца 26–27.12). При «Старт» по числу живых: до трёх — отвод
(`MOVE`: группа идёт к комнате и встаёт в 400 перед её краем, место первого дошедшего — точка отвода с поводком 350, метка
владельца у комнаты важнее; дальше фазы паровоза, тянущего выбирает код, пачка 1 / 2 при составе 1 / 2–3), больше трёх —
зачистка комнаты на месте. Комнаты — только вперёд по списку и только по уровню (поле `mobs` комнаты, «Lv N»: от −3 до +2 к
среднему уровню группы, у большой до +4; комната без уровня подходит; пустой состав при «Старт» и при записи комнаты
запросом заполняет `AiDungeonLabOwner.fillMobs` из таблицы спавнов ядра, снятое владельцем не трогает). Комнат не осталось — итог похода в `Group.report` и в
ленту, группа стоит. Отдых перед пачкой (и в `TRAIN`): HP — только у тянущего, мана — `AiDungeonLabTactic.waitsMana`.
«На старт» — веером (`AiDungeonLab.startOf` → `AiDungeonLabTactic.fan`).

**Данные.** `data\aibots\dungeon_lab.json` (боты, группы с итогом похода, инструкции; часть мира «учёт»),
`data\aibots\dungeon_rooms.json` (комнаты владельца и его точки отвода `camp`; «дороги»), `log\aibots\dungeon_lab.log` (лента). Запущенные группы, режим показа и ручные команды —
только в памяти: после перезапуска все стоят.

**Врезки в модуль.**
- `AiBot.tick` — `AiDungeonLab.tick` сразу после `AiAgent.tick`; медленные дела мира и окно припасов бот лаборатории не
  ведёт; `AiBot.onDeath` — `AiDungeonLab.onDeath` раньше ожидания воскрешения.
- `AiHunt` — рычаг комнаты: `labRoom(имя, x, y, z, поводок, строго)`, `labStay`, `labRoomOff`, `labDeath`, фильтр `labOk` в
  `findTarget` и в `autoPlayTarget` (обёртка над `autoPlayPick`); `panicDue` / `panic` молчат при `labStay`; `onDeath` бота
  лаборатории в `AiCoach` не идёт.
- `AiDebugLog.log` — строки бота лаборатории идут в ленту (`INTENT`); `on(who)` для него всегда истина.
- `AiCraftLab.isLab` включает ботов лаборатории; `AiSocial.labApart` — пати лабораторного с рядовым ботом нет;
  `AiSocial.labLine` — шёпот ГМу от имени «Claude».
- `AiBotManager.init` — `AiDungeonLab.init()`; `heard` — мост чата раньше остальных слушателей; `AiMap` — первым в разборе
  путей.
- `AiQuestLab.kitFor(profile, level, grade)` — комплект заданного грейда; `forgetMemory` — для удаления.

**Лента.** Виды: `INTENT` (что бот собирался), `FACT` (что замерено в мире), `MARK` и `OWNER` (слова владельца), `CLAUDE`,
`CMD` (ручные команды и итоги), `SYS` (фазы групп, режим показа). `GET /api/dlab/log?since=N&kinds=…&who=…`;
`/api/dlab/inbox` — только `MARK` и `OWNER` (их ждёт Claude).

**Мост чата** (строка живого ГМа, разбор по исходной строке): `-текст` → `OWNER`; `=текст` → `MARK`; `=room имя | слова`
(«комната», «komnata») → комната на его месте. После знака — буква, цифра или пробел.

**Ручки** (`/api/dlab/…`; запись — только POST с `X-AiMap: 1`): чтение — `state`, `meta`, `log`, `inbox`; запись — `create`,
`remove`, `give`, `regroup`, `group`, `start`, `stop`, `reset`, `showcase`, `room`, `room/delete`, `bring`, `command`, `say`,
`mark`, `owner`, `instruction`, `instruction/settle`. `room` с полем `camp` (`"here"`, `[x, y, z]`, `"none"`) — точка отвода
владельца у комнаты `id` (ADR-1001), сама комната при этом не меняется. `room` с `"spawns": true` (и `"dungeon"` — одно
подземелье, иначе все 14) — `AiDungeonLabOwner.roomsFromSpawns`: комнаты из плана `AiDungeonPlan` (середина контура, радиус
до дальнего угла, имя и радиус — `AiDungeonLabTactic.roomName` / `roomRadius`), территория с записанной комнатой внутри
пропускается; ответ `{"ok":true,"made":N}`.

**Инструменты.** `tools\dungeon_lab\dlab.ps1` — клиент ручек (`-Get`, `-Post`, `-Wait -Since N -Seconds S`: ждать слов
владельца; код 3 — нового нет). `tools\hotswap\run.ps1 -Classes "A,B" | -Classes ALL | -SelfTest` — подмена тел методов в
работающем сервере (Attach API, `Instrumentation.redefineClasses`); новое поле, метод, класс, лямбда — только шаг 09.

**Проверка без игры.** `tools\dungeon_lab_test\run.ps1` (+ `tools\map_page_test\dlab_check.js`),
`tools\hotswap\run.ps1 -SelfTest`.
