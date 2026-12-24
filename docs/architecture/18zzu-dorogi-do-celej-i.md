## 18zzu. Дороги до целей (E10) и очередь разборов смертей (2026-12-14, разбор прогона 13–14.12 и квиз, ADR-0061, ADR-0062)

**Повод.** Прогон 13.12 23:37 – 14.12 09:27 (187 ботов): 0 побед в 19 рейдах, 0 завершённых квестов второй профессии из ~130,
739 тупиков; 12 180 поисков `AiPath` оборвались по бюджету, 1 256 раз «cannot get onto the road», 1 692 раза `REPEATED … BLOCKED`;
564 разбора смертей модель не взяла. Цели достижимы — ломались выбор пути и ходьба (шесть причин — ADR-0062, «Контекст»).

**Очередь разборов смертей (ADR-0061).** Разбор (`DEATH ANALYSIS`) идёт на линии чата 4B, только когда она свободна (18zu).
Раньше запрос делался один раз и при занятой линии терялся. Теперь у бота один ждущий разбор (`AiCoach._pending`): повтор раз в
15 с (`ANALYSIS_RETRY_MS`) до 10 мин (`ANALYSIS_WAIT_MS`), новый отчёт заменяет ждущий; чистая функция шага —
`AiCoach.waitStep(pendingSince, lastTryAt, now)` → `NONE | WAIT | RETRY | DROP`; тик — `AiCoach.tick()` из `AiBot.tick()`.
Исправления кодом работают сразу, как раньше; вторая модель (8B) не нужна.

**Дороги целей — данные.** «Дорога цели» — проверенный по геодате путь от узла графа (якоря) до цели, которая узлом графа не
является: NPC квеста, место охоты квестового шага, рейд-босс.

- `kb\goal_roads.json` (`"format": 1`; в git; сервер не пишет): `roads[]` — `id`, `key` (`npc:<id>@x,y,z`,
  `spot:q<квест>/<cond>#<i>`, `rb:<id>`, `gb:<id>`), `kind`, `ref`, `name`, `to [x,y,z]`, `from {kind: arrival | town | node |
  hubfar | nodefar, name, xyz}`, `len`, `pts`, `lanes` (маска пяти полос); `none[]` — цели без дороги с причиной `why`
  (`BEHIND_DOOR:<id>`, `WATER`, `BUDGET`, `NO_GEODATA`, `ISLAND`, `NO_ANCHOR`). Каждый хоп ≤ `AiMove.HOP` и проходит правило
  живой ходьбы. Дорога односторонняя — к цели. Незнакомый `format` — файл не читается, предупреждение, поведение прежнее.
- `data\aibots\goal_roads_found.json` (`"format": 1`; пишет только сервер, отложенно): `roads[]` — та же запись + `state`
  (`found | proved | failed`), `by`, `time`, `walked`, `failed`, `failedBy`; `stats` — счётчики дорог KB по ключу.
- Якорь хранится координатами, при загрузке и после правок дорог переводится в узел (`AiRoutes.nodeNear`; `AiGoalRoads.load`
  из `AiData.loadKb` после `AiRoutes.load`, `AiGoalRoads.reanchor` из `AiData.reloadRoutes`). Граф после `AiRoutes.load` не
  меняется; `kb\routes.json` и `route_edits.json` не тронуты. Дорога, пересекающая стену (`AiWalls`), не используется. Дорога
  KB перекрывает найденную сервером с тем же ключом.

**Файлы модуля** (логика, ядро не вызывают; семья с фасадом — вне трёх файлов зовётся только `AiGoalRoads.*`):

- `AiGoalRoads.java` — снимок дорог, индекс по цели (совпадение 150 по плоскости, 200 по высоте — `MATCH_XY`, `MATCH_Z`),
  `on()`, `has / hasAny / byKey / roads`, выходы `exits / exitCost / exitTable / bestExit`, точки для ходьбы `walkPoints /
  appendTo`, точка сбора `rally(bossId)` (`RALLY_BACK` 1 200), заявка `request(...)` и приход `arrived(...)`;
- `AiGoalRoadsFile.java` — чтение обоих файлов, проверка формата, отложенная запись (признак «грязно», поток-демон, хук
  остановки; неудачная запись признак не снимает);
- `AiGoalRoadsPierce.java` — дозапись: очередь заявок в памяти, один поток-демон низкого приоритета, `AiPath.searchNow` с
  лимитом 4 000 000 клеток, пауза втрое длиннее поиска, состояния `found → proved | failed`, повтор цели не раньше 6 ч; в
  «больном мире» и от ботов лабораторий заявки не принимаются.

**Правила ходьбы и цены.**

1. Цель с дорогой: выход с графа — только узел-якорь, цена — `len` дороги без множителя бездорожья (`AiRoutes.Field#cost`,
   `AiRoutes.plan`, `AiJourney.exitTable`); ни один якорь недостижим — прежнее слепое правило (`blindExits`).
2. `AiRoutes.plan` дописывает точки дороги цели — бот идёт одной `ROAD` до цели, полосы ADR-0046 включены. Смена состояния
   дорог → `AiRoutes.goalRoadsChanged()` (сброс кэша полей; не чаще раза в минуту).
3. Для цели с дорогой: `AiMove.go` не берёт выученную дорогу, `AiQuest` не уводит к «началу выученной дороги», общий запрет
   `AiLearned.ban` не ставится (`AiMove.givenUp`, `AiQuest`, `AiHunt`).
4. `AiMove.repeatedStuck`: остановки подряд на одном месте при одной цели — один эпизод (`stuckEpisodes`; запись эпизода
   `[x, y, time, gx, gy, open, stalls]`, `STUCK_STALLS` 6, `STUCK_OPEN` 5, `STUCK_KEEP` 40): `REPEATED` — на 11-й остановке,
   было на 3-й. Строки STUCK (`stands at`, `BOUNCES`, `FROZEN`) дописывают итог проверки текущего хопа:
   `hop x,y,z (len N): direct | path K nodes | NO PATH | no geodata[, through a wall]`.
5. Обход агра (`AiMove.detourJoin`): возврат только на точку дороги впереди (`DANGER_JOIN_CLEAR` 300); `NO PATH` обхода —
   идти дорогой.
6. `AiPath`: ответ «бюджет исчерпан» кэшируется на `CACHE_MS` (штамп стен, возраст, штамп закрытых дверей; не для запросов с
   avoid / danger / plan / pass); живые `MAX_EXPAND` и `MAX_SPAN` прежние. Новый пакетный `AiPath.searchNow(x, y, z, tx, ty,
   tz, arrive, limit, pass)` (+ перегрузки с формами дверей `DoorShape` и водными объёмами `NoGo`) — свой поиск на вызывающий
   поток, без предела дальности; им пользуются оффлайн-инструмент и поток дозаписи, живая ходьба — нет.
7. `AiRaid.rally`: сначала `AiGoalRoads.rally(boss.getId())` — точка дороги босса за 1 200 по длине до конца, одна для всех
   рейдов (Z — `AiMove.groundZ`); нет дороги — прежний круг.
8. Выключатель — `life.ini` `GoalRoads` (`true` / `false`, по умолчанию `true`; `AiLife.goalRoads()`, потребитель —
   `AiGoalRoads.on()`); `false` — поведение как до правки.

**Оффлайн-инструмент** (не часть модуля; только при остановленном сервере — отказывается, пока слушает порт 7777):
`powershell -NoProfile -ExecutionPolicy Bypass -File tools\goal_roads_test\run.ps1 -Mode build | check | selftest
[-Limit N] [-Threads N] [-Cells N] [-HeapGb N] [-Publish]`. `kb\tools\kb_goal_roads.py` (`prepare` — цели из
`kb\quest_plan.json` и SQL рейд-боссов закреплённого ядра, кандидаты-якоря, двери и вода из `kb\source\datapack.zip`;
`assemble` — итоговый json), `kb\tools\goalroads\GoalRoadGen.java` (поиск от якоря к цели, проверка хопов и полос; пути нет —
повтор с открытыми дверями → `BEHIND_DOOR`; сначала поиск в обход глубокой воды, затем без запрета → `WATER`). Цель в пределах
150 / 200 от узла графа — `ON_GRAPH`, дорога не нужна. `kb\goal_roads.json` пишется только полным расчётом после зелёной
проверки `check`; отчёт — `tools\goal_roads_test\out\goal_roads_report.json`; последняя строка — `GOAL ROADS DONE goals=N
road=N none=N (door=N water=N budget=N nogeo=N island=N other=N) ongraph=N roads=N hops=N badHops=0 time=Ns`. Пересчитывать
после смены геодаты, `kb\routes.json`, `kb\quest_plan.json`, датапака.

**Харнессы** (каждый `run.ps1` сам собирает модуль JDK 27 в свою `build`; числа — на 14.12):

| Харнесс | Что проверяет | Итог |
|---|---|---|
| `tools\coach_wait_test` | шаг ожидания разбора на своих часах, замена ждущего, врезка тика | COACH WAIT TEST ALL OK (35) |
| `tools\move_stuck_test` | эпизоды остановок, порог `REPEATED`, текст хопа в строке STUCK, возврат обхода на дорогу | MOVE STUCK TEST ALL OK (75) |
| `tools\goal_roads_test -Mode selftest` | генератор и `searchNow` на малом выдуманном мире: якоря, двери, вода, хопы, полосы, вердикты | GOAL ROADS SELFTEST ALL OK (299) |
| `tools\goal_roads_load_test` | чтение обоих файлов, формат, якоря, этажи, стены, перекрытие KB, ключ `GoalRoads` | GOAL ROADS LOAD TEST ALL OK (95) |
| `tools\goal_roads_plan_test` | цена и выходы, план до цели, запасное слепое правило, сбор рейда | GOAL ROADS PLAN TEST ALL OK (67) |
| `tools\goal_roads_pierce_test` | очередь дозаписи на своих часах, состояния, сбой записи, перезапуск | GOAL ROADS PIERCE TEST ALL OK (100) |

Не сделано (задачи в STATUS): вторые нитки `alts` и выбор по полосе, слой дорог целей в редакторе карты, отчёт расчёта в белом
списке `AiMapApi`; деление `AiPath.java`. В игре не проверено ничего из раздела — за владельцем.
