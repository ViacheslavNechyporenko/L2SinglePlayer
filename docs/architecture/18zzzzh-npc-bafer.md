## 18zzzzh. NPC-бафер со своей страницей (28.12, ADR-1004)

NPC 50104 рядом с местом торговца ГМ-шопа в каждом городе: бафает игроков и ботов за плату. Что он даёт, цены, валюту и
уровень бафа владелец задаёт на странице `http://127.0.0.1:8787/buffer.html`. Включается ключом `NpcBuffer` (`life.ini`),
длительность бафов — ключом `Buffs2Hours`. Вне семьи зовётся только `AiBufferBody.*` (страница, окно NPC, визит бота) и
чистые функции `AiBufferStock.*`.

**Файлы.**
- `AiBufferStock.java` (логика, только JDK) — каталог (`CATEGORIES`, `skills`), запись владельца `Stock` (выключатели
  категорий, строки бафов, уровень `tier`, цены наборов `sets`, валюта), чтение и запись (`stock`, `parse`, `json`, `saved`,
  `set`, `reset`), что продаётся (`sold`, `forBot`, `fullSet`, `schemeSet` — не длиннее `SLOTS` = 20), деньги бота
  (`botAllowance` — адена по бюджету бафов и жадности; `otherAllowance` — другая валюта: не больше цены полного набора в час
  и за вычетом чужого; `left` — остаток предела часа), тексты окон NPC (`mainWindow`, `categoryWindow`, `schemesWindow`,
  `schemeWindow`; кнопки в родном размере текстур, CLAUDE.md 4б), место NPC рядом с торговцем (`beside`).
- `AiBufferSchemes.java` (логика, только JDK) — схемы игроков: до 4 на персонажа, по 20 бафов (`schemes`, `scheme`, `set`,
  `add`, `remove`, `delete`); запись через `AiLateWrite.later`.
- `AiBufferBody.java` (тело, ядро разрешено) — ключи (`settingRead` → `first` / `sync`), NPC в мире (`spawn`, `despawn`),
  `Buffs2Hours` (`durations`), страница (`stateJson`, `catalogJson`, `save`), окно NPC и его кнопки (`talk`), визит бота
  (`visitFor`, `visitTick`), оплата (`pay`, `purse`, `kept`).

**Порядок вызовов.**
1. Старт сервера: `AiBotManager.init` → `AiLife.init` читает `life.ini` → `AiBufferBody.settingRead`. Первое чтение
   (`_hours == null`) применяет `Buffs2Hours` сразу, в потоке старта (`first` → `durations`): ядро перечитывает умения
   (`SkillData.reload`) до входа ботов. Перезагрузка из пула потоков шла, пока боты входили: ядро сначала очищает таблицы
   умений, вошедший в этот миг бот «не имеет умения», и проверка умений ядра удаляет его из базы (ревью 29.12). Постановка
   NPC и переключение ключей на ходу — в пуле (`sync`).
2. `sync`: нет шаблона NPC 50104 (шаг 10 не запускали) — бафер не считается поставленным, предупреждение один раз,
   следующее чтение `life.ini` пробует снова. Иначе `spawn` ставит по NPC у каждого места ГМ-шопа (`AiGmShop.places`,
   сторона — `AiBufferStock.beside`, свободная от других NPC).
3. Игрок: клик по NPC → `AiBufferBody.talk` → окно из `AiBufferStock.*Window`; кнопка → та же `talk` с командой: сначала
   плата (`pay`), потом каст.
4. Бот: `AiBuffs.shop` → `visitFor` (бафер включён, стоит в этом городе, есть что купить на `purse`) → `visitTick` (подойти,
   взять по одному или набором, записать потраченное в предел часа `PAID`).
5. Страница: `GET /api/buffer`, `GET /api/buffer/catalog`, `POST /api/buffer` (`AiMap`) → `save` → `AiBufferStock.saved` →
   файл, `AiShopNews.tell` (что появилось и что пропало — одной строкой журнала сервера).

**Деньги бота.** Адена: часть бюджета бафов по достатку и жадности (`botAllowance`), один предел на час. Другая валюта
(ревью 29.12, ответ владельца «платят, но с пределом и сторожами»): не больше цены одного полного набора в час и только
своё — `kept` вычитает кристаллы, которые бот должен живому игроку (`AiCrystal.owes`, `AiCrystal.held`), кристаллы,
отложенные на вещь Luxury (`AiMarket.luxuryKept`), вещи клана (`AiClanStock.heldForClan`) и запас древней адены
(`AiSignsMammon.AA_RESERVE`).

**Замки.** `sync` и `first` — под монитором класса `AiBufferBody`; `settingRead` зовётся под замком `AiLife` и сам в мир
не ходит (кроме первого чтения на старте, когда ботов ещё нет). Запись владельца — `volatile` снимок `Stock`: визит бота
читает его без замка. Схемы — `synchronized` методы `AiBufferSchemes`.

**Файлы данных** (`server\game\data\aibots\`):
- `buffer.json` — `{"format", "tier", "sets": {"1", "2", "max"}, "cats": {id: {"on", "bots"}}, "buffs": [...], "cur"}`;
  пишет только страница. Нет файла — набор по умолчанию (всё, кроме геройских).
- `buffer_schemes.json` — `{"format": 1, "players": {"<id персонажа>": {"<имя>": [id бафов]}}}`.
- Файл, который не прочитался, откладывается как `<имя>.bad` (`AiLateWrite.aside`), сервер работает с набором по
  умолчанию; следующая запись его не стирает (ревью 29.12).

**Харнессы.** `tools\buffer_test` (каталог, запись, файл и `.bad`, окна, схемы, деньги бота, место NPC, связки по тексту),
под Node — `tools\map_page_test\buffer_check.js`; вёрстка окон — `python tools\html_layout_test\check_layout.py`.
