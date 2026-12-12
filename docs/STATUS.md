# STATUS — L2 Interlude AI Bots

Главный файл передачи контекста между диалогами. Обновляется в конце КАЖДОЙ сессии.
Отметки: `[x]` — проверено (в игре или по логу скрипта), `[~]` — сделано, но не проверено, `[ ]` — не начато.

---

## Как начинать новый диалог

1. Одна задача из «Следующие задачи» = один диалог.
2. Первое сообщение в новом диалоге (шаблон):
   > Проект L2 боты, папка `Desktop\L2_Bot_Build`. Прочитай `CLAUDE.md` и `docs/STATUS.md`. Задача: <номер и название задачи из STATUS>.
3. В конце диалога Claude обязан: обновить этот файл, при изменении устройства проекта — `docs/ARCHITECTURE.md`,
   при изменении правил/окружения — `CLAUDE.md`. Без этого задача не считается закрытой.

---

## Текущий этап: 0 — Окружение

### Сделано
- [x] Документация: `CLAUDE.md`, `docs/ARCHITECTURE.md`, `docs/STATUS.md`.
- [x] Проверка окружения (`setup\00_check`): Win10, 32 ГБ RAM, RTX 3050 Ti 4 ГБ, MariaDB 12.0 служба на 3306, свободно 51 ГБ.
- [x] JDK 27 (Temurin 27+35) и Ant 1.10.15 — переносные в `tools\` (`setup\01_setup`).
- [x] Sparse-клон Mobius, только `L2J_Mobius_CT_0_Interlude`, коммит `a4c31517` от 2026-10-27.
- [x] Сборка: `BUILD SUCCESSFUL`, 1617 файлов, `L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip`.
- [x] Сервер распакован в `server\` (`setup\02_database`, шаг 1).
- [x] 0.1 БД: пароль root сброшен (`02a`), база `l2jmobiusinterlude` + пользователь `l2bot`, импорт 101/101 SQL, 101 таблица, лаунчеры созданы (`02`).
- [x] 0.3 Клиент в `client\` (`l2.ini` оригинальный, Ver413). Скрипт `03_client` не смог записать `hosts` (Access denied) — пользователь добавил строку вручную через Блокнот от администратора.
- [x] Архив datapack для KB: `kb\source\datapack.zip` (12.5 МБ, `04_kb_export`).

### Следующие задачи этапа 0 (по порядку)
- [x] 0.1 **БД.** Пользователь: `setup\02a_reset_root.bat` (новый пароль root) → `setup\02_database.bat`.
      Claude: проверить `setup\logs\02_database.log` (импорт SQL без ошибок, есть таблицы, созданы `start_server.bat` и `run\`).
- [x] 0.2 **Первый запуск сервера** (2026-10-28: старт за 27 с, 0 ошибок, зарегистрирован на логине как Server 2 «Sieghardt»). Пользователь: `start_server.bat`. Claude: прочитать логи `server\login\log\`, `server\game\log\`
      (НЕ открывать `config\Database.ini`), исправить ошибки старта.
- [x] 0.3 **Клиент.** (hosts вручную: `127.0.0.1 l2authd.lineage2.com`; `client\system` заменён на NoGG, оригинал — в `client\system_orig`, если пользователь сделал копию) Пользователь кладёт оригинальный клиент Interlude (протокол 746, без чужого патча) в `client\`
      → `setup\03_client.bat`. Claude: проверить `setup\logs\03_client.log`; если `l2.ini` не оригинальный — другой способ перенаправления.
- [~] 0.4 **Первый вход в игру.** 2026-10-28: вход работает, персонаж создан. Оригинальный NA-клиент 2007 с GameGuard не запускался
      на Win10 — пользователь поставил system без GameGuard (NoGG); `asiahm-medium.ttf` держит служба шрифтов Windows — пропускать при замене.
      Осталось: выйти персонажем → `setup\05_admin.bat` → зайти, проверить `//admin`.
- [x] 0.5 **Геодата.** 2026-10-29: `GeoEngine: Loaded 139 regions`, PathFinding не отключился (в логе нет «Pathfinding is disabled»).
      - Формат сервера (проверено по `geoengine/GeoEngine.java`): `%d_%d.l2j` (L2J, little-endian), регионы X=16..26, Y=10..25 (`World.TILE_*`), папка `./data/geodata/`.
      - Источник: пак «L2JAcis Interlude Geodata from L2Eola» (athena-project.eu), 139 файлов `.l2d` в `geodata_src\`, `geo_bugs.txt` пустой.
      - Конвертер `setup\L2dToL2j.java` (+ `06b_convert_l2d.bat`): L2D 0xD0/0xD1/0xD2 → L2J 0/1/2, ячейка `((h<<1)&0xFFF0)|(nswe&0x0F)`,
        диагональные флаги L2D отбрасываются. Проверено: 139/139 без ошибок, 0 округлённых высот; 3 региона сверены побайтно независимым парсером.
        Блоков: flat 5 793 208, complex 2 698 909, multilayer 617 387. Результат: `geodata_src\l2j\` → `server\game\data\geodata\` (`06_geodata`).
      - [ ] Проверка в игре: моб/персонаж обходит стены (пользователь).
- [~] 0.10 **Сторонний toolkit** `external\l2j-interlude-toolkit` (github.com/elberacasa/l2j-interlude-toolkit, GPLv3, коммит 91ba4e1 от 2026-02-09).
      Скрипт `setup\07_external_toolkit.bat` (sparse: `tools/`, README, 2 admin-хендлера). Его серверная часть (старый Mobius, Java 21, L2D) НЕ используется.
      Пригодится: (1) headless-клиент на Python (логин/протокол 746/создание персонажа/вход в мир/чат/админ-команды) — для автотестов
      и нагрузочных прогонов «живой игрок рядом с ботами»; (2) веб-редактор/рендер геодаты `.l2d` — смотреть проблемные места карты;
      (3) идея `AdminTerrainScan`/`AdminGeoExport` — образец админ-команды для отладки ботов. Нужен Python 3.10+ (`pycryptodome`, `flask`) — ставить только когда понадобится.
- [~] 0.6 **Локальная LLM.** 2026-10-29: установлено и работает (`setup\08_llm.bat`, лог `setup\logs\08_llm.log`).
      - llama.cpp b11972 (CUDA 12.4) в `llm\bin\`; модель `llm\models\Qwen3-4B-Q4_K_M.gguf` (официальный Qwen/Qwen3-4B-GGUF, 2.33 ГБ).
      - Запуск: `llm\start_llm.bat` → `llama-server --host 127.0.0.1 --port 8080 -c 4096 -ngl 99 --jinja -t 6`. Старт ~4 с.
      - Замер (без клиента игры): генерация 33–38 ток/с, промпт 470–1040 ток/с, ответ 2–3 с. VRAM занято 3406 из 4096 МиБ.
      - JSON-схема (`response_format: json_schema`) работает: ответ валидный JSON с полями из схемы.
      - Качество (выводы для этапа 4):
        1. Модель НЕ знает игру: выдумывает («качайся в мобилке», «лутники»). Все игровые факты — только из KB в промпте; модель лишь формулирует.
        2. Мат РАЗРЕШЁН (решение пользователя 2026-10-29): где уместно, по характеру бота (`profanity: never|sometimes|often` в профиле). Фильтра нет.
        3. Длинные реплики обрезаются по `max_tokens` (обрыв JSON). В схеме задать `maxLength` для `say` (~150 символов), просить 1–2 предложения.
        4. Намерение не совпало с репликой (`intent: none`, а в тексте «могу присоединиться»). Решение принимает код, LLM только формулирует.
      - [ ] Замер вместе с запущенным клиентом игры. Если VRAM не хватит: `-ngl 28` (часть слоёв на CPU) или `-c 2048`.
      - [ ] A/B-тест (этап 4): Qwen3-4B vs Qwen3-4B-Instruct-2507 vs 8B с частичной выгрузкой — на 20 типовых репликах.
- [x] 0.7 **Разведка API ядра** (2026-10-29, исходники из git-паков, коммит a4c31517). Итог — «Проверенные API» ниже. Главное:
      - Игрок без клиента уже поддерживается ядром: режим **offline play** (`Player.setOfflinePlay(true)`) + встроенный
        **AutoPlayTaskManager** (поиск цели по геодате, атака, подбор дропа, ассист лидера пати) + **AutoUseTaskManager** (банки/скиллы/бафы).
        Боты используют этот путь (как `OfflinePlayTable.restoreOfflinePlayers`), бой писать с нуля не нужно.
      - Встроенные FakePlayers — NPC (`FakePlayerData`, `FakePlayerInfo`), не используем.
      - События без правки ядра: `EventDispatcher` + `Containers.Global()` — ON_CREATURE_DEATH, ON_PLAYER_CHAT (с target для привата),
        ON_PLAYER_LEVEL_CHANGED, ON_PLAYER_PROFESSION_CHANGE, ON_PLAYER_SKILL_LEARN, ON_PLAYER_PVP_KILL, ON_PLAYER_CLAN_*, ON_CASTLE_SIEGE_* и др.
        Приглашение в пати/трейд/клан к боту событий не имеют — для них понадобятся крючки (этап 5).
      - Админ-команды: `AdminCommandHandler.registerHandler(IAdminCommandHandler)`; уровень 100 (Master) — максимальный, команды без записи в AdminCommands.xml ему разрешаются автоматически.
      - Конфиги: `Custom/AutoPlay.ini` `EnableAutoPlay = False` по умолчанию → включаем (setup\09). `OfflinePlay.ini` `OfflinePlayLogoutOnDeath = True` → бот разлогинится через 10 с после смерти, поэтому AiBot воскрешает через 4 с.
- [ ] 0.8 Уборка: удалить `tools\jdk-25*` (не нужен, Mobius требует 27).
- [~] 0.9 **База знаний (KB)** — ARCHITECTURE раздел 10. 2026-10-29: генератор `kb\tools\build_kb.py` (+ `kb_load.py`, `kb_quests.py`, `kb_common.py`)
      собрал 10 файлов `kb\*.json` (~22 МБ) из `datapack.zip` (sha1 в `_meta`). Счётчики — `kb\build_kb.log`.
      Самопроверка: 300 случайных предметов/мобов сверены с сырым XML другим способом (regex) — 0 расхождений.
      Квесты: 344 разобрано, 92 полностью, у остальных флаги `unresolved` (сводка в логе; дополняются руками на этапе 6).
      **Осталось — проверка пользователем в игре** (шифт-клик по мобу под `//admin`, магазины, ГК, квест):
      1. Wolf (20120), окрестности Talking Island: ур. 4, HP 68, не агрессивный.
      2. Elder Wolf (20442): ур. 5, HP 80.
      3. Young Keltir (20545): ур. 1, HP 40.
      4. Katerina (30004, торговец, Talking Island): Lesser Healing Potion — 90 адены.
      5. Katerina: Soulshot: No Grade — 7 адены; Wooden Arrow — 2 адены.
      6. Silvia (30003, Talking Island): Spellbook: Blaze — 800 адены.
      7. Roxxy (30006, ГК Talking Island): Gludin — 18000, Elven Ruins — 830, Obelisk of Victory — 470.
      8. Квест 258 «Bring Wolf Pelts» у Lector (30001): с 3 ур., 40 Wolf Pelt с Wolf/Elder Wolf.
      9. Квест 1 «Letters of Love» у Darin (30048, Talking Island): с 2 ур., награда Necklace of Knowledge.
      10. Квест 2 «What Women Want» у Arujien (30223, Elven Village): только эльфы и люди, с 2 ур.
      Числа HP в KB — из XML; в игре HP моба может отличаться из-за бонусов CON (тогда это не ошибка KB, записать факт).

---

## Дорожная карта (этапы 1–8)

Подробности и критерии готовности — `docs/ARCHITECTURE.md`, раздел 9. Каждая строка ниже — кандидат на отдельный диалог.

### Этап 1 — Тело бота (AiBot, AiBotManager, AiData)
- [ ] 1.0 Чтение JSON в `AiData`: в `server\libs` нет JSON-библиотеки (есть только HikariCP, mysql-connector, slf4j). Решить: свой парсер (~150 строк) или Gson в libs. Плюс скрипт деплоя `kb\*.json` → `server\game\data\aibots\kb\`.
- [~] 1.1 Бот без клиента: создание, вход, выход, охота, смерть → город → домой. Код: `src\aibots\AiBot.java`, `AiBotManager.java`
      (компилируется против исходников Mobius — проверено в облаке javac 21 --enable-preview). Сборка/деплой: `setup\09_build_bots.bat`.
      Команды: `//aibot spawn <имя> [classId]`, `despawn <имя>|all`, `list`, `goto`, `recall`, `classes`. Список онлайн-ботов: `server\game\data\aibots\active.txt`.
      Аккаунты ботов `aibot_<имя>` (без строки в accounts → войти за бота нельзя). Проверка в игре — пользователь.
      - 2026-10-29 тест 1: персонажи создаются и входят в мир (лог: «AiBot: Grimli entered the world»), но после `relocate` бот невидим.
        Причина (проверено, Creature.java:766): `teleToLocation` делает decayMe и ждёт пакет клиента `Appearing` → `onTeleported()`;
        сам вызывает onTeleported только для detached-клиента, а у бота client == null. Исправлено: после каждого телепорта
        `if (player.isTeleporting()) player.onTeleported();` (AiBot.teleport/finishTeleport). Нужен повторный `setup\09` + тест.
      - 2026-10-29 тест 2 (пользователь): бот стоит в деревне и не бьёт; личка и пати → «Player is in offline mode»; не отвечает в чате.
        Исправлено (код собран и проверен компиляцией в облаке, в игре — ждёт теста):
        1. `AiBot.seekTick` (каждые 3 с): нет цели ~6 с → идти к ближайшему монстру (≤ ур.+4, не РБ, не в мирной зоне, радиус 4000)
           по геодате; нет монстров → прогулка на 1500 в случайную сторону. (Встроенный автобой смотрит только 600/1400 вокруг.)
        2. Чат: `AiBotManager.onPlayerChat` (событие ON_PLAYER_CHAT) → `AiLlm` (llama-server :8080, одна очередь, память диалога 8 строк,
           задержка «набора» ~15 симв/с) → ответ: личка → личка; общий чат с именем бота (≤1500) → общий; крик/торг с именем → туда же;
           чат пати → иногда/по имени. Если LLM не запущена — короткие заготовки (RU/EN).
        3. Пати: бот принимает приглашение через 1.5–4 с (отказ, если разница уровней > 10). `AiSocial.acceptPartyInvite` повторяет
           RequestAnswerJoinParty(1). В пати бот ассистит лидера (AutoPlay.ini `AssistLeader = True`).
        4. Крючки: H2 `RequestJoinParty` (приглашение боту), H3 `ChatWhisper` (датапак: личка боту доставляется). H1 переименован.
        5. Конфиги: `GlobalChat = GLOBAL`, `TradeChat = GLOBAL` (крик «!» и торг «+» слышат все).
        Для чата с LLM нужно запустить `llm\start_llm.bat` до/после сервера.
      - 2026-10-29 тест 3 (пользователь): бот бегает, но не бьёт мобов ни один, ни в пати (в пати только следует); отвечает
        только заготовками; в пати нет окошка с HP; после выхода из пати продолжает следовать.
        Причины (проверено по логу и коду) и исправления:
        1. Не бьёт: `AutoPlayTaskManager.isMageCaster()` = «нет auto action 2» → игрок считается магом и никогда не атакует сам.
           → `AiBot.startHunting` добавляет action 2 в AutoUse + все известные активные damage-скиллы (`refreshAutoSkills`), запускает AutoUseTaskManager.
        2. Заготовки: в логе «AiLlm: llama-server is not running» — модель не была запущена. → `start_server.bat` теперь сам
           запускает `llm\start_llm.bat` (свернуто), если llama-server ещё не работает.
        3. Нет окошка пати: NPE в `PartySmallWindowAdd` — тип распределения лута null (его ставит createNewParty, который хук H2 пропускает).
           → `AiSocial.acceptPartyInvite` ставит FINDERS_KEEPERS, если не задан.
        4. Следует после выхода из пати: ассист автобоя оставляет AI в FOLLOW. → `seekTick` сбрасывает FOLLOW вне пати; в пати бот сам не бродит.
        5. Подбирает чужой лут — поведение встроенного автобоя; оставлено (позже: уважать владельца дропа).
- [~] 1.6 **Разговор и команды через чат** (2026-10-29, код собран и проверен компиляцией; в игре — ждёт теста):
      - Фокус разговора (`AiBotManager.Conversation`): бот, названный по нику, входит в разговор; дальше 3 мин он получает реплики
        игрока без ника, а LLM по контексту решает, ему ли это (`addressed`). Остальные боты молчат, пока их не назовут.
        Бот назвал другого бота рядом → тот может ответить (бот-бот, до 3 реплик подряд). Общий чат слышат в радиусе 1500.
      - Команды: LLM возвращает JSON {addressed, say, plan[до 4 шагов]} (json_schema); шаги — `AiGoals.Action`:
        assist, follow, hunt_here, stay, sit, stand, come, unstuck, go_home, leave_party. Выполняет `AiGoals` (режимы HUNT/ASSIST/FOLLOW/STAY/SIT + план).
        Команды принимаются только от живых игроков.
      - Русский: модель отвечает на языке собеседника (понимает транслит). Клиент NA не показывает кириллицу → ответы ботов
        транслитерируются (`AiSocial.transliterate`, `//aibot translit on|off`).
      - Новые файлы: `AiData.java` (JSON-парсер без библиотек), `AiGoals.java`.
      - [ ] Кириллица в клиенте: в NA-клиенте нет русских шрифтов (*.gly) и секции Russia в Localization.ini (Ver111, XOR 0xAC — расшифровывается).
        Нужен русифицированный system/шрифты Interlude (пользователь добывает), тогда `//aibot translit off`.
      - Дальше по командам: buy (закупка у NPC — нужна KB магазинов и диалог с NPC), обход агро-мобов при переходе, телепорт через ГК, «найди меня» на больших расстояниях.
- [ ] 1.2 Движение по геодате к точке, обход препятствий, детект застревания.
- [ ] 1.3 Бой: базово — встроенный AutoPlay (цели, атака, подбор). Доработать: скиллы класса через AutoUse, соски, банки, выбор целей по уровню.
- [ ] 1.4 Выживание: сесть отдохнуть, банки, смерть → в город → назад в зону.
- [ ] 1.5 Тест: 1 бот 30 минут качается у стартовой деревни без застреваний; затем 5 ботов.

### Этап 2 — Мозг и прокачка (AiBrain, AiGoals)
- [ ] 2.1 Utility-AI: потребности и выбор цели, переключение без «дребезга».
- [ ] 2.2 `world.json`: зоны охоты по уровням (ID мобов только из datapack).
- [ ] 2.3 Переезды: гейткиперы, телепорты, маршруты.
- [ ] 2.4 Изучение скиллов, смена профессии (1-я, 2-я), выбор ветки по профилю бота.
- [ ] 2.5 Книги скиллов: если скиллу нужна книга — найти самый дешёвый источник по `item_sources.json` (магазин → игроки/боты → дроп/спойл) и добыть.
- [ ] 2.6 Выбор квестов параллельно с качем: по уровню/расе/классу, награде за время и совпадению целей с зоной охоты (ARCHITECTURE раздел 12).

### Этап 3 — Экономика (AiGoals, AiSocial)
- [ ] 3.0 **Кастомное правило C1: Spoil + Sweeper всем классам всех рас** (боты и игроки), прогрессия как у гнома-спойлера.
      ARCHITECTURE раздел 11. Сначала проверить, можно ли сделать только данными (деревья скиллов), иначе — крючок в ядре.
- [ ] 3.1 Закупка расходников (соски, банки, стрелы), продажа дропа NPC, склад.
- [ ] 3.2 Спойл (гномы-спойлеры), крафт (гномы-крафтеры), рецепты.
- [ ] 3.3 Личные магазины и оффлайн-трейд ботов; оценка цен (простая модель рынка).

### Этап 4 — Разговорный слой (AiLlm, AiMemory)
- [ ] 4.1 `AiLlm`: HTTP-клиент, очередь с приоритетами, JSON-схема ответа, таймауты.
- [ ] 4.2 Характеры в `bots.json`, промпт, память `memory\<name>.json`.
- [ ] 4.3 Крючки чата: whisper/say/shout/party/clan → ответ бота. Ограничение частоты.
- [ ] 4.4 Болтовня ботов между собой (низкий приоритет).

### Этап 5 — Социум и групповой контент (AiSocial)
- [ ] 5.1 Пати: создание, приглашение игрока, роли, распределение лута.
- [ ] 5.2 Трейд бот↔игрок и бот↔бот через намерения LLM с проверкой кодом.
- [ ] 5.3 Сбор на рейд-боссов, Rift, манор.

### Этап 6 — Квесты
- [ ] 6.1 Движок квестов из `quests.json`.
- [ ] 6.2 Квесты на профессию, потом остальные партиями.

### Этап 7 — Кланы, альянсы, осады
- [ ] 7.1 Создание клана ботом-лидером, приём, повышение уровня клана.
- [ ] 7.2 Альянсы. 7.3 Регистрация и участие в осадах (тактика).

### Этап 8 — Ивенты
- [ ] 8.1 TvT, CTF (встроенные ивенты Mobius — сначала разведать их API). 8.2 Олимпиада.

---

## «Живой сервер» — порядок работ v2 (2026-10-29, ARCHITECTURE раздел 14)

Пожелание пользователя: полностью самостоятельные боты всех классов (кач, квесты, закупка, торговля, WTS/WTB, встречи
по просьбе с SOE/ГК, спойл/крафт, РБ пачками, роли в бою, бафы друзьям бесплатно / продажа бафов). Порядок:
- [ ] Проверить в игре 1.6 (разговор/команды), затем:
- [~] A. Самостоятельная прокачка: зона по уровню, дорога (SOE → ГК → пешком), город: закупка/продажа/скиллы/профа.
      Сделано 2026-10-29 (код собран, в игре — ждёт теста): `AiBrain.chooseZone` по `kb\hunting_zones.json` (802 зоны; уровень ±, близость,
      новички избегают агро) — проверено на реальных данных для 5 стартовых деревень и уровней 1–30; бот идёт в зону пешком (хопы по геодате),
      по дороге отбивается, в зоне охотится и бродит только внутри неё; после смерти идёт из города обратно сам.
      Уровень: `onLevelUp` (ON_PLAYER_LEVEL_CHANGED) — учит все доступные скиллы без книг (`giveAvailableSkills(false,true,true)`, правило C4),
      профа: 1-я и 2-я покупаются по цене Менеджера профессий (`AiBrain.professionFee`, адена списывается), 3-я — только квестом (блок F, пока нет);
      самобафы в AutoUse (`refreshAutoBuffs`). KB копируется на сервер шагом 7 в `setup\09`. Нет пока: SOE/ГК, закупка, продажа, книги.
- [ ] B. Роли классов: боевые профили, ребаф по таймеру, хил/самохил, речардж, перехват агро.
- [~] C. Состав мира: `bots.json`, пачка ботов всех классов, расписание онлайна.
      Сделано: `//aibot populate <1-5>` — N ботов каждого из 9 базовых классов с случайными именами, в стартовых деревнях своих рас
      (по одному раз в 2 с). Нет пока: bots.json, расписание онлайна.
- [ ] D. Экономика: цены, WTS/WTB, торг в личке (LLM), трейд бот↔бот/игрок (крючок H4), приват-магазины.
- [ ] E. Встречи по просьбе: справочник мест, маршрут с ценой, «не могу — давай там».
- [ ] F. Квесты параллельно с качем. G. Спойл/крафт. H. Пати и РБ. I. Кланы/осады/ивенты.
- [~] S. Правила сервера (2026-10-29, ARCHITECTURE раздел 11, C1–C6; код собран и проверен компиляцией, в игре — ждёт теста):
      `setup\10_server_rules.bat` (его же вызывает `09` в конце): рейты x25, автоизучение без книг, Spoil/Sweeper всем (C1),
      ГМ-шоп NG–C, платный Менеджер профессий (1-я/2-я), Менеджер ивентов (TvT 19:00, CtF 20:00, DM 21:00, ур. 40+) — у ГК 16 городов.
      Файлы: `src\datapack\` (оверлей datapack), `kb\tools\gen_gmshop.py`, `setup\10_server_rules.ps1`. Проверить в игре:
      48 NPC у ГК (лог `LiveServer: spawned 48`), покупка в шопе, смена профы за адену, 3-я профа не продаётся,
      у мага/воина есть Spoil+Sweeper с 1 ур., скиллы учатся сами при апе, x25 опыта, страница Менеджера ивентов.
- [~] D/G. Экономика v1 и крафтеры (2026-10-29, ARCHITECTURE 11 C7 и 14a; код собран и проверен компиляцией и прогоном решений
      на реальных данных, в игре — ждёт теста): 12 крафтеров на площади Гирана (698 рецептов, кристаллизация); боты сами ходят в город
      (SOE/unstuck → лавки → ГМ-шоп → ГК-прыжки до Гирана → кристаллизация → крафт → переодеться), покупают банки/SOE/соски/стрелы/руду,
      продают хлам, носят лучшее по классу и уровню, спойлят и свипают. Нет пока: квесты, охота за частями/рецептами, WTS/WTB, обмен.
      Проверить в игре: лог `GiranCrafters: spawned 12`, крафт у NPC (успех/провал), кристаллизация, у ботов в логе
      `goes to town`, `bought`, `sold junk`, `teleports to`, `put on N better item(s)`, `at <крафтер>: Success/failed`.
- [~] D2. Склад, цели крафта, рынок (2026-10-29, ARCHITECTURE 14a v2; собран, решения проверены прогоном на реальных данных, в игре — ждёт теста):
      склад (кладёт ресурсы/части/рецепты/ТОП-товары, достаёт под крафт), распределение вещей KEEP/STORE/TRADE/SELL, цель крафта
      (ТОП оружие + тело своего грейда) и список недостающего, зоны охоты под нужные части, рекурсивный крафт промежуточных ресурсов,
      рынок в Гиране: покупка из чужих лавок, своя лавка + WTS, WTB в чат. Проверить: в логе `now works towards`, `stored N item(s)`,
      `opened a store`, `bought N wished item(s)`, бот сидит в лавке на площади Гирана, `//aibot list` показывает склад/цель.
- [ ] F. Квесты — СЛЕДУЮЩИЙ (пожелание пользователя): разведка по l2wiki (выгодные квесты на рецепты/ресурсы/адену/соски по расам и классам), движок прохождения диалогов NPC и kill/collect-целей.
- [ ] J. Память и развитие (ARCHITECTURE раздел 15): `AiMemory` (журнал, отношения, рефлексия), подстановка в промпт,
      цели и цепочки, статистика зон/цен. Следующая крупная задача после проверки S.
Старые этапы 1–8 ниже — детализация этих блоков (2.x ≈ A, 3.x ≈ D/G, 4.x — частично сделано в 1.6, 5.x ≈ H, 6.x ≈ F, 7–8 ≈ I).

## Пути проекта
| Что | Путь |
|---|---|
| Корень | `C:\...\L2_Bot_Build` |
| Исходники сервера | `L2J_Mobius\L2J_Mobius_CT_0_Interlude\` (`java\`, `dist\`) |
| Собранный архив | `L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip` |
| Рабочий сервер | `server\` (`login\`, `game\`, `libs\`, `db_installer\`) |
| JDK 27 / Ant | `tools\jdk-27+35\`, `tools\apache-ant-1.10.15\` |
| Скрипты установки / логи | `setup\`, `setup\logs\` |
| Запуск сервера | `start_server.bat` (`run\login.bat`, `run\game.bat`) — создаётся шагом 02 |
| Клиент | `client\` (оригинальный Interlude, system NoGG) |
| LLM | `llm\` (ещё нет) |
| Корневой пакет gameserver | `org.l2jmobius.gameserver` (проверено по логу GameServer) |
| База знаний | `kb\*.json`, лог `kb\build_kb.log`, генератор `kb\tools\*.py`, источник `kb\source\datapack.zip` |

## Проверенные факты
- Mobius `build.xml` требует Java 27 (`source="27"`), Ant ≥ 1.9.10.
- Клиентский протокол: `AllowedProtocolRevisions = 746` (`dist\game\config\Server.ini`).
- БД: имя `l2jmobiusinterlude`; конфиги `login\config\Database.ini`, `game\config\Database.ini`; драйвер MySQL Connector/J 9.5.
- БД не на 3306 (30.11, установка с нуля на втором ПК): порт 3306 занят другим сервером баз → установщик MariaDB 12.3.4 ставит новую на **3307**, её `mysql.exe` ходит туда сам,
  `setup\02_database` создаёт базу и `l2bot` на 3307, а `URL` в `Database.ini` остаётся `jdbc:mysql://localhost/…` = 3306. Оба сервера падают на старте:
  `Database: Problem initializing connection pool` ← `Unable to load authentication plugin 'auth_gssapi_client'` (чужой сервер на 3306 просит GSSAPI у любого имени, которого у него
  нет). Проверка без пароля: вход `l2bot` с заведомо неверным паролем — на 3307 «Access denied for user 'l2bot'» (пользователь есть), на 3306 — gssapi (нет). Лечится
  `setup\18_db_port.bat` (порт в `URL` обоих `Database.ini`, пароль не читается; откат `18_db_port_undo.bat`; лог `setup\logs\18_db_port.log`). [x] 30.11 20:45 запущен владельцем копии (`localhost` → `localhost:3307`
  в обоих файлах); 20:46 сервер поднялся: `error0.log` пуст, `GeoEngine: Loaded 139 regions`, `AiBotManager: initialized, restored 0 bot(s)`, `Server loaded in 31 seconds`.
- **Эталонные контрольные суммы (30.11, сняты на втором ПК; SHA-256, формат `sha256sum`) — `setup\reference\`:** `geodata_l2eola_l2d.sha256` — 139 файлов пака «L2JAcis
  Interlude Geodata from L2Eola» (сумма от списка сумм `47432174…67629298`); `geodata_l2eola_l2j.sha256` — те же 139 после `L2dToL2j` (`3ccfac0c…29ee334e`; число блоков
  совпало с записью 0.5); `client_key_files.sha256` — клиент из архива автора: `system\l2.exe` (491 540 байт, `790d9068…`), `engine.dll` (`508974c7…`), `core.dll`
  (`d83449b1…`), `interface.xdat` **родной** 646 × 530 (`ee755d98…`, из `client\backups\system`; увеличенный шагом 13 — `18191b8b…`); `l2.ini` начинается с `Lineage2Ver413`.
  Проверки по этим суммам в мастере **ещё нет** (квиз: какие файлы клиента считать «сборкой», предупреждать или запрещать). Сами клиент и геодата проектом не раздаются.
- Свежая установка (30.11): `start_server.bat` из `setup\02_database` запускает только Login и Game — запускатель моделей `llm\start_llm.bat` он не вызывает (в отличие от
  описанного в CLAUDE.md «Окружение»); модели — отдельным запуском `llm\start_llm.bat`. Исправлено 30.11 в `02_database`: `start_server.bat` сначала вызывает `llm\start_llm.bat`, если есть запускатель и `llm\bin\llama-server.exe` (раздел «Мастер установки»).
- Логин-сервер: порт 2106, `AutoCreateAccounts = True`. Gameserver ↔ login: 127.0.0.1:9014.
- Геодата: `GeoEngine.ini` → `GeoDataPath = ./data/geodata/`, `PathFinding = 2`; файлов геодаты в сборке нет.
- Первый старт: `server\game\log\java0.log` — `GeoEngine: Loaded 0 regions`, `Pathfinding is disabled` (нет геодаты), единственный WARNING — нет папки `data\buylists\custom` (безвредно).
- Классы из лога, полезные для 0.7: `org.l2jmobius.gameserver.data.sql.OfflineTraderTable` (оффлайн-трейдеры — образец Player без клиента),
  `org.l2jmobius.gameserver.geoengine.GeoEngine`, `org.l2jmobius.gameserver.managers.DimensionalRiftManager`, `org.l2jmobius.gameserver.mechanics.olympiad.Olympiad`.
- Логи сервера: `server\login\log\java0.log`, `server\game\log\java0.log`, `error0.log`.
- Память GameServer: `java.cfg` → `-XX:+UseZGC -Xmx4g -Xms2g`.
- Исходники ядра лежат глубже 7 папок — `device_stage_files` их не берёт. Claude читает их из git-паков
  `L2J_Mobius\.git\objects\pack\*` (3 пака, ~21 МБ): в облаке `git init` + паки + `git checkout a4c31517 -- L2J_Mobius_CT_0_Interlude/java` → все 1617 .java.
- Дроп (`NpcTemplate#calculateGroupDrops`): в группе один бросок; шанс предмета = шанс группы × шанс предмета / 100 (при x1).
  Не больше `DropMaxOccurrencesNormal = 2` случайных предметов с моба; штраф за разницу уровней `DropItemMin/MaxLevelDifference = 5/10`.
- Спойл (`calculateUngroupedDrops`): каждый предмет бросается отдельно. С засеянного (манор) моба падают только адена и печати.
- Rates.ini по умолчанию x1 (`RateXp/Sp = 1`, `DeathDropChanceMultiplier = 1`, `SpoilDropChanceMultiplier = 1`).
- Цены: `Product#getPrice` — нет `price` в buylist → референсная цена; `CorrectPrices = True` поднимает цену до ref/2;
  NPC покупает предмет за ref/2 (`RequestSellItem`). Buylist без `<npcs>` недоступен у торговца (`isNpcAllowed`).
- Регион по координатам (`MapRegionData`): тайл = (x >> 15) + 20, (y >> 15) + 18. Семя сеется только в регионе своего замка (`Seed.java`).
- Телепорт: `feeId` по умолчанию 57 (адена), `feeCount` по умолчанию 0 (`TeleportLocation`).
- Деревья скиллов наследуются по `parentClassId` (`SkillTreeData._parentClassMap`). Книги — `<item>` у скилла в дереве.
- Клиент (2026-10-29): `client\l2text\*.htm` — Lineage2Ver111 (XOR 0xAC, UTF-16LE, русская справка); `client\system\*-e.dat` —
  Lineage2Ver413 с ключом l2encdec «-s» (оригинальный ключ не подходит — клиент модифицирован), строки ASCF, у itemname имя =
  u32 длина + UTF-16, хвост 13 байт «SafePackage». questname-e: 2050 шагов 342 квестов — все id есть в datapack сервера.
- A/S броня на сервере не продаётся и не крафтится напрямую — только мультиселл (Маммон/обмен); B и ниже — магазин/крафт.
- Скрипты: `Scripts.xml` ничего не исключает, кроме handlers — все 344 квеста загружаются. Custom NPC/скиллы/мультиселлы/buylist включены (`General.ini`).
- В `server\libs` нет JSON-библиотеки.
- Клиент (07.11f): `client\system\interface.xdat` не шифрован (формат xdat_editor ct0, 534 267 байт). BoardWnd: окно 646 × 530 (якорь CENTER/CENTER), texBackTop 646 × 28 (y 20, `board_back1`, Normal),
  texBackBottom 646 × 482 (y 48, `board_back2`, Normal), btnBookmark 66 × 21 (574, 25), HtmlViewer «BBS» 633 × 474 (8, 51), TabCtrl 538 × 23 (12, 25). `WindowsInfo.ini` [BoardWnd] хранит только posX/posY.
- Клиент (07.11f): текстуры `client\systextures\*.utx` — Lineage2Ver121 = XOR одним байтом (ключ = 1-й байт после заголовка ^ 0xC1), пакет UE2 ver 123 / lic 27, текстуры DXT3. Есть `l2ui.HTML.SquareGray/SquareBlack/SquareBlank/SquareWhite`
  (8 × 8; SquareGray — (63,62,63) альфа 204), `Icon.etc_i.NOIMAGE`; `board_back2` — 1024 × 512, нарисовано 646 × 482.
- Клиент (2026-12-01, баг #2): `client\system\Fire.dll` (319 488 байт, sha256 `ad75c6bc…`) статически импортирует `nosleep.dll` (одна `DllEntryPoint`, код её не вызывает —
  импорт вписан ради загрузки заплатки FPS, таблица импорта — в хвосте секции `.reloc`); в `client\system` его нет (копия — `client\backups\system`), поэтому `Fire.dll`
  не грузится и нативные классы `Fire` (`WetTexture`, `WaterTexture`, `FractalTexture`, `IceTexture`) не связываются — вылет в Forgotten Temple (`maps\18_23.unr`, единственная
  из 157 карт с `WetTexture`). Карты — `Lineage2Ver111` (XOR 0xAC), пакет UE2 после 28 байт заголовка. Лечение — `setup\22_client_fire_dll` (ADR-0007).
- MariaDB на этом ПК (01.12): 12.3.4 — служба `MariaDB_12.3`, папка `C:\Program Files\MariaDB 12.0`, порт 3307, база игры; 13.1.2 — служба `MariaDB`, порт 3306, чистая.
- Датапак (07.11f): родные страницы доски `html/CommunityBoard/*.html` — ширина 630; кнопки-иконки 32 × 32 — `value=" "` (`Custom/buffer/main.html`). Самая длинная иконка предмета — 44 знака.
- Клиент (04.12b, разбор `client\system\engine.dll` 30 704 468 байт, pefile + capstone): `UGameEngine::OnSocialAction(User*, int)` (экспорт → 0x10488e40): 15 →
  `APawn::SpawnNTransientEffect(20002)`, 16 → 20004, 17 → 20005, 2–14 — анимации, ≥ 20 — ничего. `SpawnNTransientEffect` 20005 (0x104f1af3): оружие пешки 8190 →
  `LineageEffect.it_zariche_levelup`, 8689 → `LineageEffect.e_u540_levelup`, иначе ничего; `StaticLoadClass(AActor, …, 0x2000)`. Аура держателя — `FNCursedWeaponEffect::Init`
  (`it_zariche_sword_a/b/c`; `e_u540_aka_a/b/c`, `e_u540_manaf_a/b/c`). В `lineageeffect.u` владельца все эти классы есть (`Lineage2Ver111`, XOR 0xAC после 28 байт).

## Проверенные API
Формат: `Класс#метод(параметры) — файл — назначение`. Пути от `java/org/l2jmobius/`. Проверено по коммиту a4c31517.
- Core 10.12: `Creature#isRunning()` — gameserver/entity/actor/Creature.java:2966, `#setRunning()` — :3018, `#setWalking()` — :3174 (ядро само шлёт ChangeMoveType) — бег/шаг спутника (`AiBot.pace`).
- Core 10.12: `Player#teleToLocation(Location)` — телепорт живого игрока (прецедент AiPowersWorld.java:267) — `AiClanCore.toArena`.
- Core 10.12: `PlayableAI#setIntentionAttack/Cast` — gameserver/ai/PlayableAI.java:69–118 — атака по держателю проклятого меча запрещена игроку ≤ 20 ур., каст по держателю ≤ 20 ур. — всем (причина лимита `AiCursed.MIN_LEVEL = 21`).
- Core 10.12: дистанция трейда в ядре дважды: `TradeRequest.java:148` (`> 150`, отказ) и `TradeDone.java:95` (`> 150`, молчаливая `cancelActiveTrade`) — оба под крючком H19; `RequestJoinPledge` резолвит цель `World.getPlayer(objectId)` без проверки дистанции — клан-инвайт глобален; `RequestJoinParty` ограничен только `isVisibleFor` на стороне живого игрока.
- Core 10.12: `Party#getMembers()` — gameserver/entity/groups/Party.java:1048 — `AiHunt.workLevel` (старший член).
- `Player#create(PlayerTemplate, String account, String name, PlayerAppearance)` — gameserver/entity/actor/Player.java:952 — новый персонаж (createDb).
- `Player#load(int objectId)` — Player.java:1051 — загрузка персонажа из БД.
- `Player#setOnlineStatus(boolean, boolean updateDb)`, `#setOfflinePlay(boolean)`, `#isOfflinePlay()`, `#isInOfflineMode()` (= client == null || detached) — Player.java.
- `Player#sendPacket(ServerPacket)` — безопасен при client == null — Player.java:4320.
- `Player#getAutoPlaySettings()` → `AutoPlaySettingsHolder` (setNextTargetMode: 0 любой, 1 монстры, 2 игроки, 3 NPC; setPickup; setShortRange; setRespectfulHunting; setAutoPotionPercent) — entity/actor/holders/player/.
- `Player#getAutoUseSettings()` → `AutoUseSettingsHolder` (getAutoSkills/getAutoBuffs/getAutoSupplyItems/getAutoActions, setAutoPotionItem); `Player#addAutoSoulShot(int)`.
- ВАЖНО: `Creature#teleToLocation(...)` для игрока без клиента оставляет его невидимым — после телепорта вызывать `Player#onTeleported()` (если `isTeleporting()`).
- `Player#restoreEffects()`, `#doRevive()` (снимает decay), `Creature#setRunning()`, `#setCurrentHpMp(double,double)`, `#teleToLocation(ILocational)`, `#teleToLocation(TeleportWhereType.TOWN)`, `WorldObject#spawnMe(int,int,int)`.
- `AutoPlayTaskManager#startAutoPlay(Player)` / `#stopAutoPlay(Player)` — taskmanagers/ — пул, тик 700 мс; бот должен иметь isOfflinePlay() == true.
- `AutoUseTaskManager#startAutoUseTask(Player)` / `#stopAutoUseTask(Player)` — taskmanagers/.
- `Disconnection.of(Player)#storeAndDelete()` — network/Disconnection.java — сохранить и убрать из мира (client может быть null).
- `CharInfoTable#doesCharNameExist(String)`, `#getIdByName(String)` (с запросом в БД) — data/sql/CharInfoTable.java.
- `PlayerTemplateData#getTemplate(int classId)`, `PlayerTemplate#getCreationPoint()`, `InitialEquipmentData#getClassEquipment(PlayerClass)`, `SkillTreeData#getAvailableSkills(Player, PlayerClass, false, true)`, `InitialShortcutData#registerAllShortcuts(Player)` — как в CharacterCreate.initNewChar.
- `World.addObject(WorldObject)`, `World.getPlayer(String)` — static — gameserver/entity/World.java.
- `AdminCommandHandler#registerHandler(IAdminCommandHandler)`; `IAdminCommandHandler#onCommand(String, Player)`, `#getCommandList()` — handler/.
- `Containers.Global().addListener(new ConsumerEventListener(container, EventType, Consumer<? extends IBaseEvent>, owner))` — mechanics/events/.
- `OnCreatureDeath#getAttacker()/#getTarget()`; `OnPlayerChat#getPlayer()/#getTarget()/#getText()/#getChatType()` (из Say2.java:205, target — получатель привата).
- `ThreadPool.schedule(Runnable, long)` — commons/threads; `Rnd.get(int bound)` (0..bound-1), `Rnd.get(origin, bound)` (включительно) — commons/util.
- `DatabaseFactory.getConnection()` — commons/database.
- `Player#reduceAdena(ItemProcessType, int, WorldObject, boolean)`, `#getAdena()` (int в CT0), `#giveAvailableSkills(boolean fs, boolean autoGet, boolean withItems)` → int, `#store(boolean)`, `#sendSkillList()`, `#getActiveClass()` — Player.java.
- `PlayerClass#level()` (0 база, 1–3 профы), `#getNextClasses()`, `#equalsOrChildOf(PlayerClass)`, `PlayerClass.getPlayerClass(int)` — entity/actor/enums/player/PlayerClass.java.
- Скрипты datapack (`extends Script`): `addStartNpc/addTalkId/addFirstTalkId(int...)`, `onFirstTalk/onEvent` возвращают имя .htm, готовый `<html>` или текст; `static addSpawn(npcId, x, y, z, heading, randomOffset, despawnDelay)` — mechanics/script/Quest.java.
- Bypass `Script <Имя> <событие>` из HTML → `Player#processScriptEvent` → `onEvent` скрипта с последним NPC, если игрок рядом (любой NPC!) — поэтому опасные события в скриптах надо проверять по `npc.getId()`.
- `ScriptManager.getInstance().getScript(String)` → `Quest#notifyEvent(String, Npc, Player)` (показывает результат игроку) — managers/ScriptManager.java.
- Экономика: `ItemContainer#getInventoryItemCount(id, enchant, includeEquipped)`, `#getItemByObjectId`, `#getItems()`; `PlayerInventory#validateCapacityByItemId(int)`, `#validateWeight(long)`; `Inventory#getPaperdollItem(int)` + `PAPERDOLL_*`; `Player#addItem(ItemProcessType,int,int,WorldObject,boolean)`, `#destroyItem(...)`, `#destroyItemByItemId(...)`, `#addAdena`, `#useEquippableItem(Item,boolean)`, `#addAutoSoulShot/#removeAutoSoulShot/#getAutoSoulShot`, `#rechargeShots(boolean,boolean)`, `#isInventoryUnder80(boolean)`, `Creature#getKnownSkill(int)`, `Player#useMagic(Skill,boolean,boolean)`; `Item#getCrystalCount()`; `ItemTemplate#getReferencePrice/#getCrystalItemId/#isCrystallizable/#getCrystalType().getLevel()`; `Attackable#isSpoiled/#getSpoilerObjectId`; `AutoPlaySettingsHolder#setAutoPotionPercent`, `AutoUseSettingsHolder#setAutoPotionItem` (AutoUseTaskManager пьёт банку вне мирной зоны); ON_CREATURE_DEATH через Global приходит и для мобов.
- Отладка (2026-10-29, AiDebugLog): `WorldObject#getName()` (WorldObject.java:238), `Skill#getName()`/`#getLevel()` (mechanics/skill/Skill.java:748/676), `Creature#getXdestination()/#getYdestination()/#getZdestination()` (Creature.java:3882, = текущая позиция, если не идёт), `#isMovementDisabled()` (2905), `#isImmobilized()`, `#isRooted()`, `#isAttackingNow()`, `#getCurrentLoad()/#getMaxLoad()`; `AbstractAI#getIntention()` → `Intention` (IDLE, ACTIVE, REST, ATTACK, CAST, MOVE_TO, FOLLOW, PICK_UP...); `GeoEngine#canMoveToTarget(int x,y,z,tx,ty,tz,instanceId)` (GeoEngine.java:772).
- I9 (2026-10-29): `Item#getEnchantLevel()` (entity/item/instance/Item.java:913), `Item#getCount()` (437), `Npc#isWarehouse()` (entity/actor/Npc.java:491), `Creature#isMoving()` (Creature.java:3932), `#isCastingNow()` (3990), `#isAttackingNow()` (4036), `Player#sitDown()` (Player.java:2933), `Player#setTarget(WorldObject)` (4734).
- `GeoEngine#hasGeo(x,y)`, `#getHeight(x,y,z)`, `#canMoveToTarget(x,y,z,tx,ty,tz,instanceId)`; `SchedulingPattern(String)#nextFromNow()` — commons/time.
- R1 (2026-10-29): `Creature#isSkillDisabled(Skill)` (Creature.java:2382, учитывает откат), `Creature#isAffectedBySkill(int)` (3484), `Player#getQueuedSkill()` (Player.java:12290),
  `Player#useMagic(Skill,boolean,boolean)` (8518: при касте — в очередь, иначе `setIntentionCast`), `Player#isNewbie()` (1137, = первый персонаж аккаунта, Player.java:967),
  `Skill#getMpConsume()/#getMpInitialConsume()` (mechanics/skill/Skill.java:724/732), `BypassHandler.getInstance()#getHandler(String)` (handler/BypassHandler.java:53),
  `IBypassHandler#onCommand(String, Player, Creature)` (handler/IBypassHandler.java:38), `ThreadPool.scheduleAtFixedRate(Runnable,long,long)` (commons/threads/ThreadPool.java:137),
  `ScheduledFuture#cancel`. Для генератора дорог (вне сервера): `GeoEngine#getNearestZ(geoX,geoY,z)`, `#checkNearestNswe`, `#checkNearestNsweAntiCornerCut`, `#hasGeoPos`,
  `GeoEngine.getGeoX/getWorldX`, `GridLineIterator2D`, `GeoUtils.computeNswe`, `GeoEngineConfig.GEODATA_PATH` (статическое поле, задаётся до `getInstance()`).
- R3 (2026-10-30, квесты): `Quest#onTalk(Npc, Player)` (mechanics/script/Quest.java:937) и `#onEvent(String, Npc, Player)` (916) — возвращают имя .htm,
  `<html>` или текст; `#getHtm(Player, String)` (2338), `#getStartConditionHtml(Player)` (2438), `#getName()` (343, = простое имя класса скрипта);
  `#notifyTalk` (697: стартовое условие → onTalk → `setLastQuestNpcObject` → окно) — бот повторяет его без окна; `ScriptManager#getScript(String)`
  (managers/ScriptManager.java:153, квесты и скрипты, в т.ч. village_master); `Player#getQuestState(String)` (Player.java:1309), `#hasQuestState` (1328),
  `#setLastQuestNpcObject(int)` (1300), `#getVariables()` (13748, `PlayerVariables` сохраняются в `Player#storeMe`, 7263), `#getInventory()` (2890);
  `QuestState#getCond()` (mechanics/script/QuestState.java:483), `#isStarted()` (137), `#isCompleted()` (146); `StatSet#getString(String,String)` (util/StatSet.java:700),
  `#set(String,String)` (AbstractVariables.java:103); `ItemContainer#getInventoryItemCount(id, -1)` (-1 = любая заточка, 182); `Skill#getCastRange()` (Skill.java:590);
  `CreatureTemplate#getCollisionRadius()` (455); `World.findObject(int)` (World.java:245, static); `PlayerClass#getId()` (236).
  Факты: ссылки диалогов квестов — `bypass [-h] Script <ИмяКвеста> <событие>`; смена класса у мастера — `onEvent` с id класса (ElfHuman/Orc/Dwarf)
  или номером строки таблицы `CLASSES` (DarkElf); условие — уровень 20/40 и предметы-доказательства; даёт 15 Shadow-купонов D (1-я профа).
  `Formulas.calcMagicSuccess` (mechanics/stats/Formulas.java:1463): rate = 100 − round(1.3^(ур. цели − magicLevel) × MAGIC_SUCCESS_RES).
  `AutoPlayTaskManager` (taskmanagers, 160): если бот не идёт, не бьёт и не кастует, а намерение не ATTACK — ставит ATTACK (перебивает дошедший CAST).
- Факты R1: путь ядра (`NodeBuffer`) останавливается после 7000 клеток (MAX_ITERATIONS) — отсюда ~3500 ед.; `canMoveToTarget` ограничивает только подъём (40 на клетку),
  спуск с уступа он пропускает; Spoil (254): castRange 40, hitTime 1800, reuseDelay 10000, шанс `Formulas.calcMagicSuccess` (`handlers/skill/effects/Spoil.java`),
  ставит спойл на любого монстра; Newbie Guides 30598–30602 бафают ур. 8–25 (`handlers/bypass/npc/SupportMagic.java`).

- Движение (2026-10-29, I1): `Creature#moveToLocation` (Creature.java:4500): игрок, приказ ≤3000 → `getValidLocation`, затем при обрезке >30
  `PathFinding.findPath` к исходной точке (4614–4720); приказ >3000 и ATTACK (directMove) — без поиска пути.
  `PathFinding.getInstance()#findPath(int x,y,z,tx,ty,tz,int instanceId, boolean playable)` → `List<GeoLocation>` или null (geoengine/pathfinding/PathFinding.java:157; буфер ≤500 клеток ≈ 3500 по оси);
  `GeoEngine#canSeeTarget(WorldObject, WorldObject)` (GeoEngine.java:424), `#getValidLocation(x,y,z,tx,ty,tz,instanceId)` (686);
  `CreatureAI#setIntentionActive()` (ai/CreatureAI.java:156), `#setIntentionMoveTo(ILocational)` (398).
- `World.getVisibleObjects()` — все объекты мира (World.java:250); `World.getNearestVisibleObjectInRange/getVisibleObjectsInRange(obj, Class, range, Predicate)`
  ищут только в 3×3 регионах вокруг (регион 2048, World.java:1483/791). `WorldObject#isSpawned()` (228), `Creature#getTitle()` (3150), `Party#getMembers()` (Party.java:1048).
- Автобой (`AutoPlayTaskManager`, 700 мс): без цели берёт БЛИЖАЙШЕГО моба в 600 (short range) без фильтра уровня; живую цель, которая
  не бьёт другого, оставляет и атакует; цель за препятствием (canSeeTarget false) сбрасывает.
- R4 (2026-10-30, коммит a4c31517): `Creature#onForcedAttack(Player)` — entity/actor/Creature.java:5314 — атака как Ctrl+клик (её же зовёт AttackRequest);
  `Player#useMagic(Skill, boolean forceUse, boolean dontMove)` — Player.java:8518; `OnCreatureDamageReceived` (getAttacker/getTarget/getDamage/getSkill) —
  mechanics/events/holders/actor/creature/, шлётся `notifyEventAsync` в контейнер цели (Creature.java:6970) → свой слушатель на объекте бота:
  `WorldObject extends ListenersContainer#addListener/removeListener`, `ConsumerEventListener(container, EventType, Consumer, owner)`;
  `Player#isOnEvent()`, `#isRegisteredOnEvent()` (Player.java:13699–13713), `#isInOlympiadMode()`, `Creature#isInDuel()`, `#isRaid()` (2768),
  `#isInsideZone(ZoneId.SIEGE|PEACE)`, `#getKarma()`, `Player#getPvpFlag()`, `#getPkKills()`, `#getPvpKills()`, `#getRace()`, `#getAppearance().isFemale()`;
  `Skill#hasEffectType(EffectType.HEAL)` (так ядро ищет хил: SiegeGuardAI:531, AttackableAI:1603), `#isDebuff()`, `#isDamage()`, `#getTargetType()`,
  `#getMpConsume()`, `#getCastRange()`; `Creature#isSkillDisabled(Skill)` (2382), `#isAffectedBySkill(int)` (3484), `#getCurrentHpPercent()` (6621);
  `Summon#asPlayer()` = хозяин; `PlayerClass#getNextClasses/level/getParent/equalsOrChildOf`. Конфиг: `AltKarmaPlayerCanUseGK = False`, `AltKarmaPlayerCanShop = True`.
  AutoUseTaskManager без автобоя продолжает банки и самобафы, автоскиллы — нет (AutoUseTaskManager.java:150, 267).

- R4-fix (2026-10-30, коммит a4c31517): `CreatureAI#setIntentionInteract(WorldObject)` (ai/CreatureAI.java:547, moveToPawn 60 → `Player#doInteract`;
  так ядро ведёт к NPC, как клик игрока); `PlayerAI#setIntentionActive()` (ai/PlayerAI.java:260 = setIntentionIdle → `clientStopMoving`, остановка);
  `Player#doPickupItem(WorldObject)` (Player.java:4426), `#isInventoryUnder90(boolean)` (13521) — так подбирает автобой (AutoPlayTaskManager:228);
  `World.getFirstVisibleObjectInRange(obj, Class, range, Predicate)` (World.java:1071), `World.getPlayers()` (264); `Item#isProtected()` (entity/item/instance/Item.java:1562),
  `#getOwnerId()` (358); `Npc#isAggressive()` (entity/actor/Npc.java:369), `WorldObject#isMonster()` (444); трейд: `Player#startTrade(Player)` (5953),
  `#getActiveTradeList()` (5904), `#cancelActiveTrade()` (5959), `#isProcessingTransaction()` (5843), `TradeList#confirm()/#isConfirmed()/#getItems()/#getItemCount()`
  (network/holders/TradeList.java:373/94/112/138: второй confirm делает обмен), `TradeItem#getItem()/#getCount()` (network/holders/TradeItem.java:86/121);
  `TradeRequest#runImpl` — все проверки до `player.onTransactionRequest(partner)` (network/clientpackets/TradeRequest.java:154) → место крючка H4.
  JDK: `HttpClient.sendAsync(...).cancel(true)` прерывает обмен (JDK 16+), `BodyHandlers.ofInputStream()` + `close()` — обрыв потока.
- R4-fix2 (2026-10-30): `Player#getDeathPenaltyBuffLevel()` (Player.java:12405), `#reduceDeathPenaltyBuffLevel()` (12472, его зовёт эффект
  Recovery: dist/game/data/scripts/handlers/skill/effects/Recovery.java:47); `ItemHandler.getInstance()#getHandler(EtcItem)` (handler/ItemHandler.java:64),
  `IItemHandler#onItemUse(Playable, Item, boolean)` (handler/IItemHandler.java:42), `Item#getEtcItem()` (entity/item/instance/Item.java:641) — так же
  пьёт банки `AutoUseTaskManager` (taskmanagers/AutoUseTaskManager.java:141); `AutoUseSettingsHolder#getAutoSupplyItems()` — ядро само использует
  предмет, если эффекта его скилла нет (`isAffectedBySkill`), вне мирной зоны, при `EnableAutoItem = True` (config/Custom/AutoPlay.ini — True);
  `Inventory.PAPERDOLL_RHAND` (7), `PAPERDOLL_CHEST` (10) — entity/itemcontainer/Inventory.java:87/90.

- R4-fix3 (2026-10-30): `Player#broadcastCharInfo()` (Player.java:4194, выходит при `isOnlineInt() == 0` — у бота без клиента всегда),
  `Player#isOnlineInt()` (7557), `CharInfo(Player, boolean)` (network/serverpackets/CharInfo.java:57), `WritablePacket#sendInBroadcast()`
  (commons/network/packet/WritablePacket.java:123), `World#forEachVisibleObject(WorldObject, Class, Consumer)` (World.java:839),
  `WorldObject#isVisibleFor(Player)` (1003), `Player#getRelation(Player)` (988), `Player#isAutoAttackable(Creature)` (8344),
  `Creature#getKnownRelations()` (7190), `RelationChanged(Playable, int, boolean)` (RelationChanged.java:45), `RelationCache(int, boolean)`,
  `#getRelation()`, `#isAutoAttackable()` (cache/RelationCache.java), `MoveToLocation(Creature)` (MoveToLocation.java:38),
  `CreatureStat#getMoveSpeed()` (524), `Creature#isRunning()` (2966), `#getAbnormalVisualEffects()` (3183), `#getKarma()` (7253),
  `#getTitle()` (3150), `#isMovementDisabled()` (2905), `Player#getPvpFlag()` (1611), `Inventory#getPaperdollItemId(int)` (896),
  `Inventory.PAPERDOLL_TOTALSLOTS` (97), `AbstractAI#getIntention()` (ai/AbstractAI.java:106), `ai.Intention` {IDLE, ACTIVE, REST, ATTACK,
  CAST, MOVE_TO, FOLLOW, PICK_UP, INTERACT}.

- R5 (2026-10-30, проверено по исходникам a4c31517): `MapRegionData#getTeleToLocation(Creature, TeleportWhereType)` — data/xml/MapRegionData.java:420 — куда перенесёт SoE (TOWN; одна из точек региона случайно);
  `WorldObject#onAction(Player, boolean)` — entity/WorldObject.java:113 — клик (ActionClickHandler → датапак NpcClick: 1-й клик — цель, 2-й — разговор/`showChatWindow`/OnNpcFirstTalk async);
  `Npc#onBypassFeedback(Player, String)` (633), `Npc.INTERACTION_DISTANCE` = 250 (129), `Npc#canInteract(Player)` (514, 3D) — entity/actor/Npc.java;
  `AbstractHtmlPacket#getHtml()` (161), `#getNpcObjId()` (156), `#setFile(Player, String)` (93) — network/serverpackets/AbstractHtmlPacket.java; `NpcHtmlMessage(int npcObjId)` (37);
  `BypassHandler#getHandler(String)` (handler/BypassHandler.java:53), `IBypassHandler#onCommand(String, Player, Creature)` (38); `RequestBypassToServer` — npc_ → onBypassFeedback (140–163), иначе BypassHandler (238);
  `RequestLinkHtml` — `link <path>` = NpcHtmlMessage.setFile("data/html/"+path); `TeleportHolder#doTeleport(Player, Npc, int)` (entity/teleporter/TeleportHolder.java:163) — плата и `teleToLocation` синхронно;
  `Player#useEquippableItem(Item, boolean)` (2168, на надетой — снимает), `Player#useMagic(Skill, boolean, boolean)` (8518), `Creature#getAllSkills()` (5556), `Skill#isPassive()` (794),
  `Player#doPickupItem(WorldObject)` (4426), `CreatureAI#setIntentionPickUp(WorldObject)` (ai/CreatureAI.java:490), `Player#standUp()` (2969), `Item#getReferencePrice()` (688),
  `SocialAction(int objectId, int actionId)` (network/serverpackets/SocialAction.java:34; ids 2–13 как RequestSocialAction), `World.findObject(int)` (245), `World.getPlayer(String)` (284).

- U4a: `ServerPacket#writeImpl(GameClient, WriteBuffer)` (abstract, network/serverpackets/ServerPacket.java:63), `ServerPackets.SPAWN_ITEM` (0x0B) + `#writeId(ServerPacket, WriteBuffer)` (network/ServerPackets.java:40, 318), формат SpawnItem — serverpackets/SpawnItem.java; `DeleteObject(int objectId)` (serverpackets/DeleteObject.java); `AbstractHtmlPacket#setHtml(String)` (73); `WriteBuffer#writeInt(int)` (commons/network/buffer/WriteBuffer.java:193).

- Core 06.11: `Player#isNewbie()` (entity/actor/Player.java:1137), `Player#getVariables()` (13748) → `PlayerVariables` `getInt(String, int)`, ключ `NEWBIE_SHOTS_RECEIVED`
  (mechanics/variables/PlayerVariables.java:56); `Race` (entity/actor/enums/creature/Race.java: HUMAN, ELF, DARK_ELF, ORC, DWARF); `Player#startTrade(Player)` (5953),
  `Player#getActiveTradeList()` (5904), `Player#cancelActiveTrade()` (5959), `Player#isProcessingTransaction()` (5843); `TradeList#addItem(int objectId, int count)` (network/holders/TradeList.java:170),
  `TradeList#confirm()` (373; оба подтвердили → `doExchange`); `PlayerInventory#getAdenaInstance()` (entity/itemcontainer/PlayerInventory.java:98);
  `GeoEngine#getHeight(int, int, int)` (geoengine/GeoEngine.java:380), `GeoEngine#hasGeo(int, int)` (874); `PlayerConfig.UNSTUCK_INTERVAL` ← `Player.ini UnstuckInterval` (config/PlayerConfig.java:498).
- Датапак: квесты 257/260/265/273/293 дают 6000 SS (5789) / 3000 SpS (5790; маг не-орк) при `NEWBIE_SHOTS_RECEIVED < 1`; 101–108 — 7000 SS / 3000 SpS при `< 2` (Q00104: строки 148–165);
  T0Tutorial — 200 SS / 100 SpS у гида и у Grand Master, только при состоянии Q255 (события клиента). Предметы 5789/5790 — без ограничения уровня, хэндлер SoulShots (05700-05799.xml).

- Core 06.11b: `GeoEngine#getNearestZ(int geoX, int geoY, int worldZ)` (geoengine/GeoEngine.java:304), `#checkNearestNswe(int, int, int, int)` (232), `#hasGeoPos(int, int)` (219),
  `#getGeoX/getGeoY(int)` (338/348), `#getWorldX/getWorldY(int)` (358/368), `#canMoveToTarget(int x7)` (770; двери и заборы внутри), `Cell.NSWE_*` (geoengine/geodata/Cell.java:25–43);
  `DoorData#getDoors()` (data/xml/DoorData.java:157), `#checkIfDoorsBetween(int x, y, z, tx, ty, tz, instanceId, boolean doubleFace)` (172; только закрытые двери с collision);
  `Door#getX(int)/getY(int)` (entity/actor/instance/Door.java:501/506, 4 узла), `#getZMin()/getZMax()` (511/516), `#isOpen()` (218), `#checkCollision()` (640);
  `Creature#moveToLocation` (entity/actor/Creature.java:4500): путь ядра `PathFinding#findPath` (буферы до 500 клеток ≈ 3500, дверей не знает), `#updatePosition` (4125) останавливает игрока
  у закрытой двери региона (проверка на 10·speed/100 вперёд) — бот на линии двери больше не может сдвинуться; `Creature#stopMove(Location)` (4390), `#isMoving()` (3932, `_move != null`);
  `MagicSkillUse(Creature, Creature, int skillId, int level, int hitTime, int reuse)` (network/serverpackets/MagicSkillUse.java:53); скилл 2013 SoE `hitTime 20000` (stats/skills/02000-02099.xml:147),
  /unstuck — анимация 1050 (handlers/chat/commands/user/Unstuck.java:120);
  `ZoneManager#getZone(ILocational, Class)` (managers/ZoneManager.java:627), `ClanHallZone` (entity/zone/type/ClanHallZone.java:30), `ClanHallManager`, `ClanHallDoorman` (entity/actor/instance);
  `Monster#isAggressive()` (entity/actor/instance/Monster.java:97), `Npc#isTargetable()` (1419), `Creature#isInCombat()` (3924), `Creature#getCurrentHpPercent()/getCurrentMpPercent()` (6621/6641, int);
  `Skill#getAbnormalTime()` (mechanics/skill/Skill.java:448), `#hasEffectType(EffectType, EffectType...)` (1618), `EffectType.HEAL/CPHEAL/MANAHEAL_BY_LEVEL/MANAHEAL_PERCENT/DISPEL/DISPEL_BY_SLOT`;
  `Player#getAllActiveQuests()` (1346), `#getQuestState(String)` (1309), `QuestState#getCond()` (mechanics/script/QuestState.java:483); `EffectList#getEffects()` (entity/actor/holders/creature/EffectList.java:158),
  `BuffInfo#getSkill()/getTime()` (mechanics/skill/BuffInfo.java:131/167, оставшиеся секунды); `Creature#stopSkillEffects(SkillFinishType, int)` (3371), `SkillFinishType.REMOVED`;
  `Inventory#getPaperdollItem(int)` (entity/itemcontainer/Inventory.java:851), `#unEquipItemInSlot(int)` (1113), `PAPERDOLL_*` 0–16, `PAPERDOLL_TOTALSLOTS = 17`; `Player#useEquippableItem(Item, boolean)` (2168),
  `#addItem(ItemProcessType, int, int, WorldObject, boolean)` (3323), `#destroyItem(ItemProcessType, int objectId, int, WorldObject, boolean)` (3526); `ItemData#getTemplate(int)` (data/xml/ItemData.java:193);
  `Creature#getCurrentLoad()/getMaxLoad()` (6689/6663).
- Датапак: 547 дверей (Doors.xml), клан-холлы Gludio/Gludin — двери `gludio_castle_agit_00N_00M`, `gludin_agit_00N_00M` (полоса 2×38); NPC 35384 Black, 35400 Horner — `type="ClanHallManager"`.
- Фаза 2b 06.11d: `Player#canDuel()` (10002: не в бою 15 с, HP/MP ≥ 50%, не в мирной/PvP/осадной зоне), `#isInDuel/getDuelId/getDuelState` (9931–9952), `Duel.DUELSTATE_*` (0–4),
  `Duel#getPlayerA/B/isPartyDuel`, `DuelManager#addDuel(a, b, 0)` (46, отказ при PvP-флаге), `#getDuel(int)`; `RequestDuelStart` — `onTransactionRequest` + `ExDuelAskStart(name, 0)`,
  ответ `RequestDuelAnswerStart` → `addDuel(requestor, player)`; `SystemMessageId.S1_HAS_CHALLENGED_YOU_TO_A_DUEL / S1_HAS_DECLINED_YOUR_CHALLENGE_TO_A_DUEL`; агро-скиллы 28/400/401 (ONE), 18 (AURA).
- Фаза 2 06.11c: `Party#changePartyLeader(String)` (entity/groups/Party.java:526, через `setLeader`: не в дуэли, член пати), `AbstractPlayerGroup#containsPlayer/isLeader/getMemberCount` (168/86/105);
  `ExperienceData#getExpForLevel(int)` (data/xml/ExperienceData.java:106); `BuffInfo#getTime()` (секунды осталось), `#getEffector()`, `#getSkill()`; `EffectList#getEffects()` (158);
  `Skill#getAbnormalType()` (429), `#getTargetType()`, `#getMpConsume()/getMpInitialConsume()` (724/732), `#isDebuff()` (624); `SkillData#getSkill(int, int)` (223);
  `PlayerClass#isMage()`, `#getId()`; `ArmorType.SHIELD`; `Creature#getRunSpeed()` (6492, double); `ItemContainer#getInventoryItemCount(int itemId, int enchant)` (182, int);
  `PlayerConfig` `EnableModifySkillDuration` / `SkillDurationList` (config/PlayerConfig.java:247, «id,сек;…», в Player.ini многострочное значение с «\»).

- Core 06.11e: `AbstractAI#getIntention()` (ai/AbstractAI.java:106), `#getAttackTarget()` (550 — жертва моба ближнего боя; `Creature#getTarget()` моб ставит только для каста,
  ai/AttackableAI.java:1297/1312, удар — `_actor.doAttack(getAttackTarget())` 1351), `Creature#hasAI()` (entity/actor/Creature.java:2760), `#getAI()` (2717, создаёт ИИ, если нет);
  `Npc#getAggroRange()` (entity/actor/Npc.java:377), агр без порога уровня (`AttackableAI#isAggressiveTowards` 121: только радиус, невидимость, GM-неуязвимость);
  `Creature#teleToLocation(...)` (766: `setTeleporting(true)`, `decayMe`, ждёт `onTeleported` от `Appearing` клиента), `Creature#onTeleported()` (547), `Player#onTeleported()` (10970: стоп автобоя),
  `Creature#isTeleporting()` (3038); `Player#isGM()` (6588); `HtmlUtil#sendCBHtml(Player, String)` (util/HtmlUtil.java:293 — доска 3 × 4 090 знаков, кэш bypass COMM_BOARD_HTML с источником 0),
  `ShowBoard()` (network/serverpackets/ShowBoard.java:53 — скрыть доску); `RequestBypassToServer` — `admin_` первым, проверка по кэшу действий (`$` — префикс);
  `AdminData#hasAccess(String, AccessLevel)` (data/xml/AdminData.java:152 — незаписанную команду добавляет с `confirmDlg = true`), `AdminCommandHandler#onCommand(Player, String, boolean)`
  (handler/AdminCommandHandler.java:83 — `ConfirmDlg` «Are you sure…»); `AutoPlayTaskManager` (taskmanagers: цель с чужой целью бросает, 131), `AutoUseTaskManager` (скиллы на текущую цель, 289–362).
- Core 15.11b: `Skill#getAffectRange()` (mechanics/skill/Skill.java:779), `#isActive()` (:789), `#isToggle()` (:799), `#isContinuous()` (:804 — A2/DA2 и self-continuous), `#isDamage()` (:362 —
  MAGICAL_ATTACK / HP_DRAIN / PHYSICAL_ATTACK…), `#isDebuff()` (:624 — только тег isDebuff: Turn/Banish Undead не дебафы и не урон), `#checkCondition(Creature, WorldObject, boolean)` (:898 —
  `ConditionTargetRace`; отказ шлёт сообщение — боту без клиента ничего, `Player#sendPacket` :4320 проверяет client); цель `AURA` (data/scripts/handlers/skill/targets/Aura.java — все
  Attackable/Playable в affectRange, фильтр `Skill.checkForAreaOffensiveSkills` :1036 — без Ctrl не бьёт неперекрашенных игроков, `checkPvpSkill`); эффект `Lethal` (effects/Lethal.java — fullLethal %:
  монстру HP = 1, не выше magicLevel цели +6); `TargetType.ENEMY_SUMMON` / `AREA_SUMMON` (targets/TargetType.java:40/27).
- Core 15.11: `Player#setPrivateStoreType(PrivateStoreType)` (entity/actor/Player.java:6051 — при `OfflineTradeConfig.OFFLINE_DISCONNECT_FINISHED` и client == null → `Disconnection.storeAndDelete`);
  `OfflineTradeConfig.OFFLINE_DISCONNECT_FINISHED` (config/custom/OfflineTradeConfig.java:48, не final); `Player#getDeathPenaltyBuffLevel()` (:12405), `#reduceDeathPenaltyBuffLevel()` (:12472, −1 ур.),
  эффект `Recovery` (data/scripts/handlers/skill/effects/Recovery.java:43 → reduce); `PlayerConfig.ALT_WEIGHT_LIMIT` (`AltWeightLimit`, Creature#getMaxLoad ×), `Player#refreshOverloaded` (:2065,
  штраф веса с 50 %); `AskJoinParty(String, PartyDistributionType)` (network/serverpackets/AskJoinParty.java:37), `Player#onTransactionRequest(Player)` (:5852 — ставит партнёру activeRequester),
  `#setPartyDistributionType` (:6574), `RequestAnswerJoinParty` (requestor = activeRequester, 1 → joinParty / new Party); `Party#getPendingInvitation()` (:109), `#setPendingInvitation` (:119),
  `#isInvitationRequestExpired()` (:130), `#removePartyMember(Player, PartyMessageType)` (:385), `#getDistributionType()` (:985), `#getLeader()` (:1024); `PartyMessageType.EXPELLED`;
  `Skill#getItemConsumeId()` (mechanics/skill/Skill.java:668), `#getItemConsumeCount()` (:660), `#getAbnormalTime()` (:448 — уже с `SkillDurationList`), `#getTargetType()` (:339);
  `TargetType.PARTY_CLAN` (Pa'agrio); `TradeList#isConfirmed()` (network/holders/TradeList.java:94), `#getItems()` (:112), `TradeItem#getItem()` / `#getCount()`; `Spawn` extends `Location` (`getX/getY`).
- Core 14.11: `Item#getEnchantLevel()` / `#isEquipped()`, `Player#addItem(ItemProcessType, int itemId, int count, int enchantLevel, WorldObject, boolean)` (Player.java:3338),
  `Player#destroyItem(ItemProcessType, Item, WorldObject, boolean)` (:3450), `Inventory#unEquipItemInBodySlot(BodyPart)` (:1148) + `ItemTemplate#getBodyPart()`, `TradeList#addItem(int objectId, int count)`
  (network/holders/TradeList.java:170) + `#confirm()`; квесты: Q631 события «0»–«5», Q627 «adena/asofe/thon/enria/mold», Q640 «0»–«8» (повторно, пока хватает клыков), Q647 «32069-06.htm».
- Core 08.11: `Item#isSellable()`, `#isDepositable(boolean isPrivateWareHouse)` (entity/item/instance/Item.java:814/838 — в личный склад и Shadow-вещи), `ItemTemplate#getWeight()` (:362),
  `Item#isQuestItem()`; `Party#getLeaderObjectId()`, `#getMemberCount()`.
- Core 07.11b: `TeleportHolder#calculateFee(Player, TeleportLocation)` (entity/teleporter/TeleportHolder.java:247 — бесплатно до `PlayerConfig.MAX_FREE_TELEPORT_LEVEL` (Player.ini `MaxFreeTeleportLevel`)
  и −50% в пн/вт с 20:00 (крючок H7 гасит), `#shouldPayFee`, `#doTeleport` (163)); `TeleportLocation` `feeId`/`feeCount` (data/teleporters/**); `NpcData` `isAggressive` по умолчанию true
  (data/xml/NpcData.java, `ai` → `isAggressive`, `aggroRange`); `AiBot.startEscape(false, …)` — /unstuck 20 с (`UNSTUCK_CAST_MS`) → `teleToLocation(TOWN)`, та же точка, что `escapeArrival`.
- Core 07.11: `Creature#isInsideZone(ZoneId)` (entity/actor/Creature.java:416), `#setInsideZone(ZoneId, boolean)` (446 — счётчик, не флаг); `Player#stopWaterTask()` (Player.java:10620),
  `#isInWater()` (10655 = идёт задача дыхания), `#revalidateZone(boolean)` (1645 → `checkWaterState`); `WaterTask#run` (entity/actor/tasks/player/WaterTask.java:38 — 1% max HP в секунду,
  убийца — сам игрок); `ZoneManager#getZone(ILocational, Class)` (managers/ZoneManager.java:627, с z); `WaterZone` (entity/zone/type/WaterZone.java: onEnter/onExit ±счётчик WATER).
  `ItemTemplate#isForNpc()` (entity/item/ItemTemplate.java:808 — `for_npc`: вещи петов и мобов), `#checkCondition(Creature, WorldObject, boolean)` (713 — категория класса WOLF/HATCHLING…),
  `#getIcon()` (868 — `icon.*` из XML предмета). `PlayerClass#getPlayerClass(int)`, `#childOf(PlayerClass)` (entity/actor/enums/player/PlayerClass.java:273).
  `CommunityBoardHandler#getHandler(String)` (handler/CommunityBoardHandler.java:65 — первый по префиксу среди значений), `#removeHandler(IParseBoardHandler)` (56), `#registerHandler` (47);
  `IParseBoardHandler#onCommand(String, Player)`, `#getCommandList()` (handler/IParseBoardHandler.java); `RequestShowBoard` (Alt+B) → `GeneralConfig.BBS_DEFAULT` (`_bbshome`);
  `HtmlUtil#sendCBHtml` — жёсткий предел 12 270 знаков (дальше «HTML was too long»). `Inventory.PAPERDOLL_*` (entity/itemcontainer/Inventory.java:80–97).- U4 (07.11e, редактор карты): JDK `com.sun.net.httpserver.HttpServer#create(InetSocketAddress, int)`, `#createContext`, `#setExecutor`, `HttpExchange` (модуль jdk.httpserver);
  `GeoEngine#getValidLocation(int, int, int, int, int, int, int)` (geoengine/GeoEngine.java:686 — последняя точка до стены), `#canMoveToTarget(int×6, int)` (772 — в конце требует тот же слой, что у цели),
  `#getNextLowerZ(geoX, geoY, worldZ)` (316), `#checkNearestNswe(geoX, geoY, z, nswe)` (232), `#hasGeoPos(geoX, geoY)` (219), `#getGeoX/Y(world)` (338, static), `#getHeight(x, y, z)` (380), `#hasGeo(x, y)` (874),
  `HEIGHT_INCREASE_LIMIT` 40 (79); `PathFinding#findPath(x, y, z, tx, ty, tz, instanceId, playable)` (geoengine/pathfinding/PathFinding.java:157 — буферы `PathFindBuffers`, до ~500 клеток);
  `Creature.moveToLocation` (entity/actor/Creature.java ~4640: `getValidLocation`, и если не дошёл больше 30 — `PathFinding`; игроку дальше 3000 проверка не делается); `Creature#teleToLocation(ILocational)` (901);
  `DoorData#getDoors()` (data/xml/DoorData.java:157), `Door#getId()` (entity/actor/instance/Door.java:210), `#isOpen()` (218), `#getClanHall()` (295); `World.getVisibleObjects()` (entity/World.java:250),
  `World.getPlayers()` (264), `World.WORLD_X_MIN…WORLD_Y_MAX` (71–75); `WorldObject#isSpawned()` (228), `#isMonster()` (444), `#getInstanceId()` (728); `Creature#getTitle()` (3150); `Player#getAdena()` (3044),
  `#isGM()` (6588), `#isOnline()` (7552), `#getPlayerClass()` (2326).

- Core 15.11c (рынок бафов по профессии): `Skill#getAbnormalLevel()` (mechanics/skill/Skill.java:438), `#getAbnormalTime()` (448 — уже с `SkillDurationList`, Skill.java:231), `#isDance()` (708);
  `EffectList#getBuffCount()` (entity/actor/holders/creature/EffectList.java:488), `#getDanceCount()` (498); стак `EffectList#add` (1334: тот же AbnormalType заменяется только при abnormalLevel ≥,
  слабее — не ложится; 1383: бафы + сонги/денсы вместе против `getMaxBuffCount`, полный список — снимается самый старый); `CreatureStat#getMaxBuffCount()` (entity/actor/stat/CreatureStat.java:845,
  + Divine Inspiration); `PlayerConfig.DANCES_MAX_AMOUNT` (config/PlayerConfig.java:68); `AbnormalType#isNone()` (mechanics/skill/AbnormalType.java:377); `BuffInfo#setAbnormalTime(int)` (mechanics/skill/BuffInfo.java:149 — только харнесс).
- Core 15.11e (пет, Рынок): `Player#getSummon()` (entity/actor/Player.java:5731), `#hasSummon()` (5707), `#getCubics()` (9340), `#getCubicById(int)` (9350), `#addAutoSoulShot(int)` (9389),
  `#getAutoSoulShot()` (9399), `#getWarehouse()` (2994, восстанавливается при загрузке 7024), `#sendItemList(boolean)` (14002), `#getActiveTradeList()` (5904), `#getPrivateStoreType()` (6071),
  `#getActiveEnchantItemId()` (2479, `ID_NONE` = −1, 394), `#isOnline()` (7552), `#setOnlineStatus(boolean, boolean)` (6700); `PlayerStat#getMaxCubicCount()` (entity/actor/stat/PlayerStat.java:340);
  `Summon#followOwner()` (entity/actor/Summon.java:304), `#rechargeShots` (1145: авто-соски хозяина SUMMON_SOULSHOT / SUMMON_SPIRITSHOT); `Servitor#getExpMultiplier()` (instance/Servitor.java:107 —
  доля опыта хозяину, Attackable.java:524); хэндлер датапака `handlers/skill/effects/Summon` (поля `_npcId`, `_expMultiplier`, `_consumeItem`), `SummonCubic` (`_cubicId`; лимит `getMaxCubicCount`, лишний
  вытесняет первый); `Skill#getEffects(EffectScope)` (mechanics/skill/Skill.java:1202), `#getItemConsumeId()` (668), `#getItemConsumeCount()` (660), `#getMagicLevel()` (511); `TargetType.SERVITOR / SUMMON /
  CORPSE_MOB`; `CreatureTemplate#getBasePAtk()` (entity/actor/templates/CreatureTemplate.java:349), `#getBaseMAtk()` (357), `#getBasePAtkSpd()` (381), `#getBaseMAtkSpd()` (389);
  `ItemContainer#transferItem(ItemProcessType, int, int, ItemContainer, Player, Object)` (entity/itemcontainer/ItemContainer.java:326; `PlayerInventory` 519 — NPE при null-результате, поэтому план до
  переноса), `#getOwnerId()` (68, переопределяется), `#restore()` (591: `owner_id` + `loc`), `#deleteMe()` (549: пишет только у владельца — `OfflineBox.drop` пишет сам), `#getItemByObjectId(int)` (163),
  `#validateCapacity(long)` (633), `#getAdena()` (507); `Item#isTradeable()` (instance/Item.java:790; аугментированное — по `PlayerConfig.ALT_ALLOW_AUGMENT_TRADE`), `#updateDatabase(boolean)` (1255),
  `#getAugmentation()` (955), `Augmentation#getAugmentationId()` / `#removeBonus` (mechanics/options/Augmentation.java: не активна — ничего), `OptionData#getOptions(int)` (data/xml/OptionData.java:206),
  `Options#getStatFuncs(Item, Creature)` (60, null-безопасно), `#getActiveSkill/#getPassiveSkill/#getActivationSkills`; `CharInfoTable#getNameById(int)` (data/sql/CharInfoTable.java:136);
  `CharacterSelect#runImpl` (network/clientpackets/CharacterSelect.java:179 — `client.load(_charSlot)`, `info` в области видимости) — H8; `EventType.ON_PLAYER_LOGIN` (Player.java:10742, асинхронно);
  `CommunityBoardHandler#getHandler` (по префиксу команды), `HomeBoard` команды `_bbshome` / `_bbstop`; `ExShowScreenMessage(String, int)` (network/serverpackets/ExShowScreenMessage.java:64);
  `SkillTreeData#getCompleteClassSkillTree(PlayerClass)` (data/xml/SkillTreeData.java:340), `SkillLearn#getGetLevel()` (mechanics/skill/holders/SkillLearn.java:125).

- Core 16.11: `Player#getKarma()` (entity/actor/Player.java), `Player#getWareHouseLimit()` (Player.java:12189), `ItemContainer#getSize()` (entity/itemcontainer/ItemContainer.java:76),
  `Skill#checkCondition(Creature, WorldObject, boolean itemOrWeapon)` (mechanics/skill/Skill.java:898 — `false` = условия скилла, в т.ч. оружие; сообщение об отказе шлёт персонажу), `PlayerConfig.ALT_GAME_KARMA_PLAYER_CAN_USE_GK` (AltKarmaPlayerCanUseGK, по умолчанию false).

- Core 16.11b: новых вызовов ядра нет (ItemContainer / Player — те же).

- Core 16.11c: новых вызовов ядра нет (только kb/market_prices.json).

- Core 16.11d: новых вызовов ядра нет (`EtcItem#getItemType`, `World.getPlayer`, `ItemContainer#getItems` — уже использовались); харнесс — `Inventory#destroyItem(ItemProcessType, Item, Player, Object)`.

- Core 16.11e: `Player#transferItem(ItemProcessType, int objectId, int count, Inventory target, WorldObject reference)` (entity/actor/Player.java:3623 — перенос адены бота в сумку игрока при вайпе, InventoryUpdate обоим),
  `Player#getAppearance()` (Player.java:1090) → `PlayerAppearance#isFemale()` (entity/actor/appearance/PlayerAppearance.java:133), `Player#sendMessage(String)` (Player.java:9555), `Player#isOnline()` (Player.java:7552);
  харнесс — `ConfigLoader.init()` (gameserver/config/ConfigLoader.java:75), `DatabaseFactory.init()` (commons/database/DatabaseFactory.java:57), `World.getPlayer(String)` (entity/World.java:284 — через CharInfoTable, нужна БД).
- Core 18.11: `EffectList#getBuffInfoByAbnormalType(AbnormalType)` (entity/actor/holders/creature/EffectList.java; проверено javap по GameServer.jar сборки 17.11 22:20 — пет: тот же
  эффект сильнее / равный уже лежит), `BuffInfo#getSkill()` (mechanics/skill/BuffInfo.java), `AbnormalType.NONE` (mechanics/skill/AbnormalType.java); остальное уже было
  (`World.getNearestVisibleObjectInRange`, `Monster#isRaid`, `Creature#isInCombat`, `Skill#getAbnormalType/getAbnormalLevel`).
- Core 18.11c (javap по GameServer.jar 17.11): `ClanTable.createClan/getClans/getClanByName/storeClanWars/deleteClanWars/destroyClan/getClanAllies/isAllyExists`;
  `Clan.levelUpClan/addReputationScore/takeReputationScore/addNewSkill/getAllSkills/getWarehouse/getRankPrivs/setRankPrivs/setNewLeader/removeClanMember/
  addClanMember/checkClanJoinCondition/checkAllyJoinCondition/createAlly/dissolveAlly/setAllyId/setAllyName/setAllyPenaltyExpiryTime/isAtWarWith/getWarList/
  getAttackerList/getAuctionBiddedAt/changeClanCrest/getCrestId`; `SkillTreeData.getAvailablePledgeSkills`, `SkillLearn.getLevelUpSp/getRequiredItems`;
  `CrestTable.createCrest(byte[], CrestType.PLEDGE)`; `RequestPartner.setRequest/getPartner/getRequestPacket/onRequestResponse/isProcessingRequest`,
  `RequestJoinPledge()`/`RequestJoinAlly()` (public), `AskJoinPledge(int,String,int,String)`; `FeatureConfig.CLAN_LEVEL_6_COST…/CLAN_LEVEL_6_REQUIREMENT…/
  TAKE_CASTLE_POINTS/CH_*_FEE`, `PlayerConfig.ALT_CLAN_MEMBERS_FOR_WAR`; `RaidBossSpawnManager.getBosses/getRaidStatus`, `GrandBossManager.getBoss`;
  `Siege.getSiegeDate/getTimeRegistrationOverDate/saveSiegeDate/startAutoTask/registerAttacker(Player,boolean)/registerDefender(Player,boolean)/checkIsAttacker/
  checkIsDefender/getSiegeGuardManager().getSiegeGuardSpawn()/hireMerc/getAttackersInZone/checkIfInZone`; `Castle.getArtefacts/getDoors/getOwnerId/setTaxPercent/
  getTreasury/addToTreasuryNoTax`; `CastleManager.getCastles/getCastleById/getCastleByOwner`; `ClanHallAuctionManager.getAuctions`, `ClanHallAuction.setBid(Player,int)`
  (берёт со склада клана), `ClanHallTable.getClanHallByOwner/getAuctionableHallById`, `ClanHall.updateFunctions`; `World.getPlayer(String)`; `ChatType.CLAN/ALLIANCE`.
- Core 20.11: `Player#getClanId()` (entity/actor/Player.java:2829, 0 без клана), `Player#getClan()` (6111, null без клана) → `Clan#getName()` — клан стороны драки и смена клана для стратегии.

- Core 26.11 (осады): `ClanMember#setPlayer(Player)` (entity/clan/ClanMember.java:113 — клан-скиллы, скиллы осады главе при ур. > 3, как `EnterWorld`),
  `ClanMember#isOnline()` (:161, `!isInOfflineMode()` → крючок H10), `Clan#getClanMember(int)`, `Clan#getOnlineMembers(int)`; `Siege#updatePlayerSiegeStateFlags`,
  `#getAttackersInZone`, `#teleportPlayer(NotOwner, TOWN)` на старте, `#midVictory` (стороны меняются, ворота 50 %), `Siege#getFlag(Clan)` (:1689),
  `#getControlTowerCount()` (:1713), `#getAttackerClan(Clan)`; `Castle#getZone()` (SiegeZone, :389), `#getResidenceZone()` (CastleZone, :417), `#getTeleZone()`
  (ResidenceTeleportZone, :422), `#getDoors()`, `#getArtefacts()`, `Castle#engrave` — одного артефакта хватает; `ZoneRespawn#getSpawnLoc()`;
  `ZoneManager#getAllZones(HqZone.class)` (managers/ZoneManager.java:526; HqZone не хранит castleId), `ZoneType#isInsideZone(int,int)` / `(ILocational)`,
  `ZoneType#getZone()` → `ZoneForm#getRandomPoint()`; `Door#getTemplate()` → `DoorTemplate#isWall()/getName()`, `Door#openMe()/closeMe()` (:415/431),
  `Door#isAutoAttackable` (в осаду — все, кроме владельца, стены тоже), `DoorData#getDoor(int)`; `SpawnTable#getSpawns(int)` → `Spawn#getLastSpawn()`;
  `Party#isInCommandChannel()/getCommandChannel()`, `new CommandChannel(Player)`, `#addParty(Party)`; `Summon#unSummon(Player)` (:424); `Creature#getLastSkillCast()`;
  `Player#getSiegeState()/getSiegeSide()/getClanCrestId()/getAllyCrestId()`; `GeoEngine#getHeight(int,int,int)`; `Skill#getHitTime()/getCastRange()`;
  `ConditionPlayerCanTakeCastle` (печать: глава, атакующий, ≤ 200 до артефакта 3D, z игрока ≥ z артефакта, |dz| ≤ 45), `ConditionPlayerCanCreateBase`
  (штаб: атакующий глава, флагов < MaxFlags, `ZoneId.HQ`), `ConditionPlayerCanSummonSiegeGolem` (атакующий в осаде замка, условия СП);
  датапак `ScriptLink` («Script <скрипт> <событие>» → `Player#processScriptEvent`, нужен последний NPC рядом), `ai/others/CastleTeleporter`
  (Mass Gatekeeper 35095…35547: `TELEPORT_START` → 30 с, 480 с без контрольных башен → `castle.oustAllPlayers()` — из комнаты защитников во двор).
  `World.getVisibleObjectsInRange` смотрит только соседние регионы (2048, `SHIFT_BY` 11) — дальние объекты (башни) искать перебором `World.getVisibleObjects()`.

- Core 26.11b: `Player#setPremiumStatus(boolean)` / `#hasPremiumStatus()` (= `PREMIUM_SYSTEM_ENABLED && _premiumStatus`) — Player.java:13575; `PremiumManager` ставит статус
  только при входе (`OnPlayerLogin`, таблица `account_premium`) — у бота без строки модуль ставит сам; `PremiumSystemConfig.PREMIUM_RATE_*` (XP / SP в
  `Attackable` :567, шанс / кол-во дропа `NpcTemplate` :783 / :1067 / :1151 / :1204 — для предмета из `PremiumRateDrop*ByItemId` вместо общего, спойл :1247 / :1263);
  `Player#addExpAndSp(double, double)` — Player.java:11086; `ExperienceData#getExpForLevel(int)` — data/xml/ExperienceData.java:106; `Player#setPlayerClass(int)` :2335,
  `#setBaseClass(int)` :1151, `#giveAvailableSkills(boolean, boolean, boolean)`, `#rewardSkills()` :2578; `ClanTable#getClan(int)` :136, `#getClanByName(String)` :141,
  `#destroyClan(int)` :236 — data/sql/ClanTable.java; `QuestState#isStarted()` :137, `#isCompleted()` :146, `#getCond()` :483 — mechanics/script/QuestState.java;
  `Quest.giveItems(Player, int, int, int)` (квестовый предмет × `QuestItemDropAmountMultiplier`, :4790) и `giveItemRandomly` (min / max × множитель, :4863–4864) — крючок H12.
  Дроп и спойл режутся разницей уровней одинаково (`calculateUngroupedDrops`: `DropItemMin/MaxLevelDifference` 5 / 10, на 10+ ниже — 10 %); `DropMaxOccurrencesNormal`
  — не больше N разных вещей с моба (лишняя вытесняет самую частую).

- Core 27.11f: `Creature#resetTimeStamps()` :2293, `#resetDisabledSkills()` :2372, `#setCurrentHpMp(double, double)` :6631, `#setCurrentCp(double)` :6611,
  `#getMaxCp()` :6412 — entity/actor/Creature.java; `Player#doRevive()` :10775, `#inObserverMode()` :9799, `#isJailed()` :12315, `#isInOlympiadMode()` :9921 —
  entity/actor/Player.java; `new SkillCoolTime(Player)` — network/serverpackets/SkillCoolTime.java:40 (так же делает `//reset_skill_reuse`, AdminBuffs.java:305);
  `Clan#getOnlineMembers(int)` — entity/clan/Clan.java:678; `SiegeClan#getClanId()` — mechanics/siege/SiegeClan.java:63.

- Core 28.11b: `PlayerInventory#getNonQuestSize()` :771, `#validateCapacity(long[, boolean])` :905 / :910 (при `AutoLootSlotLimit = True` и 0 ячеек — тоже проверка
  `nonQuest + 0 <= getInventoryLimit()`: сумка сверх лимита не принимает даже в стопку), `#validateCapacityByItemId(int)` :892, `#destroyItem(ItemProcessType, int objectId,
  int count, Player, Object)` :598, `#destroyItem(ItemProcessType, Item, Player, Object)` :551, `#addItem(ItemProcessType, int itemId, int count, Player, Object)` :463 —
  entity/itemcontainer/PlayerInventory.java; `Player#getInventoryLimit()` :12174, `#destroyItem(ItemProcessType, Item, int, WorldObject, boolean)` :3464 и `(…, Item,
  WorldObject, boolean)` :3450, `#reduceAdena(ItemProcessType, int, WorldObject, boolean)` :3125, `#addSkill(Skill, boolean)` :7660, `#sendSkillList()` :10131,
  `#isEnchanting()` :2499, `#isProcessingTransaction()` :5843, `#getActiveTradeList()` :5904; `Inventory#unEquipItemInSlotAndRecord(int)` :1124, `#equipItem(Item)` :1196,
  `PAPERDOLL_*` :80–97; `Item#setEnchantLevel(int)` :929, `#updateDatabase()` :1246, `#isEnchantable()` :512 (только INVENTORY / PAPERDOLL), `#getCrystalCount()` :680,
  `#isShadowItem()` :1067, `#isHeroItem()` :868, `#isCommonItem()` :873, `#isTimeLimitedItem()` :1600, `#isPvp()` :882, `#isAugmented()` :946, `#getAugmentation()` :955,
  `#setAugmentation(Augmentation)` :965 (пишет item_attributes), `#removeAugmentation()` :996; `ItemTemplate#getCrystalType()` :388, `#getCrystalItemId()` :397,
  `#isCrystallizable()` :371, `#getCrystalCount()` :414, `#getBodyPart()` :479, `#getReferencePrice()` :511, `#getEnchant4Skill()` :890, `#isMagicWeapon()` :281;
  `CrystalType#isLesser(CrystalType)` :78. Заточка: `EnchantItemData#getEnchantScroll(Item)` :117 (data/xml), `EnchantScroll#isValid(Item)` :100, `#getChance(Player, Item)`
  :132, `#calculateSuccess(Player, Item)` :161, `#isBlessed()`, `#isSafe()` — entity/item/enchant/EnchantScroll.java; `AbstractEnchantItem#isValid` :121 (грейд
  `getCrystalTypePlus`, тип: оружие / броня+бижа, `maxEnchantLevel`). Шаги игрока — network/clientpackets/RequestEnchantItem.java. Аугмент:
  `AugmentationData#generateRandomAugmentation(int lsLevel, int lsGrade, BodyPart, int lifeStoneId, Item)` :388 (data/AugmentationData.java; `RetailLikeAugmentation`,
  файлы data/stats/augmentation/), `Augmentation#getAugmentationId()` (два набора: id & 0xFFFF и id >> 16), `OptionData#getOptions(int)` :206, `Options#hasPassiveSkill /
  getPassiveSkill / hasActiveSkill / getActiveSkill / hasActivationSkills / getActivationSkills` (mechanics/options/Options.java :85–138), `OptionSkillHolder#getSkill()`;
  проверки, камни, гемы и плата снятия — network/clientpackets/AbstractRefinePacket.java, RequestRefine.java, RequestRefineCancel.java (protected — в боте повторены).
- Core 27.11j: `Inventory#unEquipItemInSlot(int)`, `ItemContainer#transferItem(ItemProcessType, objectId, count, ItemContainer, Player, Object)` на
  `Player#getWarehouse()` (лимит `getWareHouseLimit()`), `ItemTemplate#getBodyPart()` (`BodyPart.NECK / LR_EAR / LR_FINGER`); `GeoEngine#canSeeTarget(x, y, z, tx, ty, tz)`
  (без высот — +40 к z вручную), `DoorData#checkIfDoorsBetween(…, instance, false)`; `CreatureAI#setIntentionActive()`.
- Core 27.11i: `Player#setKarma(int)` + `broadcastUserInfo()` — снятие кармы; скилл с целью PARTY / PARTY_CLAN (песни, танцы, чанты) кастуется на себя и
  ложится только на пати (PARTY_CLAN — и на клан): союзнику из чужой пати его не выбирают (`AiBuffs.castOnSelf`).
- Core 27.11h: `CreatureAI#maybeMoveToPawn` :1305 (дистанция до двери — от её позиции + радиусы коллизий атакующего и двери); `DoorData#insertCollisionData`
  :107 (радиус двери = min(|Δx|, |Δy|) узлов, не меньше 20), `#checkIfDoorsBetween(x, y, z, tx, ty, tz, inst, doubleFace)` :172; `Summon#useMagic` :699
  (физический скилл — отказ, если `PathFinding.findPath` до цели null), `SummonAI#setIntentionAttack` :71 (так же); `Summon#doCast(Skill)` :848, `Creature#doCast`
  :1573 → `beginCast` (без проверки пути); `Door#reduceCurrentHp` :552 (стену бьют только сервиторы расы SIEGE_WEAPON); `Door#getX(int) / getY(int)` :501 / :506,
  `#getZMin()` :511; `GeoEngine#canSeeTarget(WorldObject, WorldObject)` :424 (до двери видно всегда).
- Core 01.12b / 01.12c (ревью 01.12: использовались в модуле и раньше, в список не были записаны): `Player#setIn7sDungeon(boolean)` — `entity/actor/Player.java` :6726;
  `Player#isAutoPlaying()` — `Player.java` :14194; `ItemTemplate#isStackable()` — `entity/item/ItemTemplate.java` :495; `ItemContainer#getItemByItemId(int)` —
  `entity/itemcontainer/ItemContainer.java` :94. Дроп ядра при переполнении: `Player#addItem` :3310–3314 и :3422–3426 (только `isDropable()`, новый стак или нестакаемое,
  `!validateCapacity(0, …)`), `PlayerInventory#validateCapacity(long, boolean)` :910–913, `#getNonQuestSize()` :771 (все стаки). Купоны профессии 8869 / 8870 —
  `is_dropable = false` (`stats/items/08800-08899.xml`), ядро их не роняет.
- Core 02.12 (замер эффектов, `AiBuffs.watchEffects`): `Skill#hasNegativeEffect()` — `mechanics/skill/Skill.java` :893 (`effectPoint < 0 && targetType != SELF`; им, а не
  `#isDebuff()` :624 — флаг XML, у NPC-скиллов часто не задан), `Skill#isPassive()` :794, `#isToggle()` :799; `World.getVisibleObjectsInRange(WorldObject, Class<T>, int,
  Predicate<T>)` — `entity/World.java` :791; `WorldObject#calculateDistance2D(ILocational)` — `entity/WorldObject.java` :915; `Creature#getLastSkillCast()` —
  `entity/actor/Creature.java` :2813 (пишется при касте :1863, **не сбрасывается** — это последний каст за всё время); `EffectList#getEffects()` :158 — копия списка.
  Механика мобов (разбор 02.12, только чтение): ИИ моба — тик 1 с (`AttackableThinkTaskManager` :38), шанс скилла `Npc#hasSkillChance()` :237 = `Rnd.get(100) <
  Rnd.get(min, max)`, по умолчанию 7..15 (`NpcTemplate` :200–201); MAGE берёт случайный скилл дальнего боя (`AttackableAI` :1304–1309); эффект `DispelAll` при
  `CancelReturn = False` (`config\Custom\CancelReturn.ini`) → `Creature#stopAllEffects()` → `EffectList#stopAllEffects()` (бафы, сонги / денсы, тогглы, дебафы), броска
  нет (`AbstractEffect#calcSuccess` :171 → true); урон по мане `Formulas#calcManaDam` = `√M.Atk × power × (макс. MP цели / 97) / M.Def`, крит ×3, спиритшот моба ×2 M.Atk
  (`<shots spiritChance>`, `Npc` :1661).
- Core 03.12 (ядро сборки 03.12, сверено по исходникам `L2J_Mobius\…\java` и `javap` GameServer.jar): `Player#dropItem(ItemProcessType, Item, WorldObject, boolean,
  boolean protectItem)` — `entity/actor/Player.java` :3745 (`dropMe(this, …)`; `DestroyPlayerDroppedItem` — в таймер ядра и `setProtected(экипировка && !DestroyEquipableItem)`,
  иначе `setProtected(true)`); `Player#onKillUpdatePvPKarma(Creature)` :5341 (олимпиада, дуэль, оба в SIEGE, PVP-зона — без кармы; флаг жертвы — PvP; вар в обе стороны — PvP;
  иначе карма); `Player#isInLooterParty(int)`, `Player#getPvpFlag()` (byte); `Item#getDropTime() / setDropTime(long)` — `entity/item/instance/Item.java` :578–585
  (`dropMe` :1401 ставит время и `_dropperObjectId` :1402, геттера нет — рефлексия), `Item#decayMe()` :1716, `Item#getItemLocation()`, `Item#getDropProtection()` →
  `DropProtection#tryPickUp(Player)` (`entity/item/holders/DropProtection.java`: свободно, владелец или его пати; защита 15 с); `ItemsAutoDestroyTaskManager#run`
  (`taskmanagers/`, раз в 5 с): вещь с `getDropTime() == 0` или не на земле (`ItemLocation.VOID`) — из списка без удаления, иначе `decayMe` через `AutoDestroyDroppedItemAfter`
  (травы — `HerbAutoDestroyTime`); `World.findObject(int)` (static); `Guard` — `entity/actor/instance/Guard.java` (Attackable; бьёт красного как агр), `Attackable#getAggroRange()`;
  `ZoneId.PVP`, `ZoneId.SIEGE`; `Npc#showChatWindow` :837–866 — красному: торговец (`AltKarmaPlayerCanShop`), ГК (`…CanUseGK`), склад (`…CanUseWareHouse`), рыбак.
- Core 04.12 (исходники `L2J_Mobius\…\java` сборки 03.12): `CursedWeapon` (`entity/actor/holders/player/CursedWeapon.java`) — `isActivated()` :538, `isDropped()` :543,
  `getName()` :553, `getItemId()` :558, `getPlayer()` :573, `getNbKills()` :588, `getLevel()` :603, `getTimeLeft()` :613, `getWorldPosition()` :641;
  `CursedWeaponsManager` (`managers/`) — `isCursed(int)` :383, `getCursedWeapons()` :388 (Collection), `getCursedWeapon(int)` :398; `CursedWeapons.xml` сервера —
  `duration` 300 мин, `durationLost` 3, `disapearChance` 50, `stageKills` 10. `Player#setKarma(int)` :2003; `#isCursedWeaponEquipped()` :12395,
  `#getCursedWeaponEquippedId()` :12405; `#doPickupItem(WorldObject)` :4430 — проклятое оружие (:4542) → `addItem(PICKUP …)` → `CursedWeaponsManager#activate` (:3307–3309):
  поднял — держатель; смерть держателя — `drop` (:5136); убийство держателем игрока — `increaseKills` и выход (:5357–5360) — **кармы нет**; смерть с кармой —
  `setKarma(karma < 200 ? 0 : karma − karma / 4)` (:5227). `CreatureAI#setIntentionAttack(WorldObject)`, `#setIntentionMoveTo(ILocational)`; `Guard extends Attackable`.
- Core 04.12b (исходники `L2J_Mobius\…\java` коммита a4c31517): `CursedWeapon#activate` :339 — :390 `ThreadPool.schedule(() -> _player.broadcastPacket(new SocialAction(_player.getObjectId(), 17)), 300)`
  (крючок H16); `SocialAction.LEVEL_UP = 15` (`network/serverpackets/SocialAction.java`:29); `Hero` шлёт 20016 (клиент Interlude ≥ 20 не играет — не вылет).
  `AutoPlayTaskManager` (`taskmanagers/`): `TASK_DELAY = 700` :54; цель годна и `creature.getTarget()` — игрок или пусто — бьёт (:131), иначе — поиск; «Find target» :264 —
  член пати при `AssistLeader` — цель лидера (:268), иначе ближайший в `LongRange` (1 400) с «вежливой охотой»; :310 `// New target was assigned.` — крючок H17 перед ним.
  `Creature#isRaidMinion()` :2784, `#isRaid()` :2768; `Npc#isTargetable()` :1419; `Summon#getOwner()` :269; `AbstractPlayerGroup#containsPlayer(Player)` :168; `Party#getLeader()` :1024.

- Core 05.12 (javap GameServer.jar сборки 05.12 22:20): `Skill#getReuseDelay()` (int, мс), `#getItemConsumeId()`, `#getItemConsumeCount()`, `#isContinuous()`, `#isActive()`,
  `#isToggle()`, `#getTargetType()` — `mechanics/skill/Skill.java`; `TargetType` (`mechanics/skill/targets/TargetType.java`): `SELF`, `GROUND`, `UNLOCKABLE`, `ENEMY_SUMMON`,
  `AREA_SUMMON`, `AREA`, `FRONT_AREA`, `ONE`, `AURA`, `PARTY`. Остальное (`Player#reduceAdena`, `#addItem`, `ItemContainer#getInventoryItemCount`) — уже в списке.
- Core 06.12 (`AiSocial.summons`; запись добавлена 06.12b по ревью): `EffectType.SUMMON`, `SUMMON_PET`, `SUMMON_NPC` — `mechanics/effects/EffectType.java:61–63`,
  через `Skill#hasEffectType(EffectType, EffectType...)` (`mechanics/skill/Skill.java:1618`). Кубик своего типа эффекта не имеет — узнаётся по имени класса хэндлера
  датапака (`SummonCubic`, `getClass().getSimpleName().startsWith("Summon")`): переименование хэндлера тихо сломает оценку расхода кристаллов кубиков.
- Core 06.12b (`AiSocial.buyFromNpc(..., Clan clan, int fromClan)` — покупка с долей казны): `Player#addAdena(ItemProcessType, int, WorldObject, boolean)` —
  `entity/actor/Player.java:3064`; `ItemProcessType.REFUND` — `entity/item/enums/ItemProcessType.java:40`. Казна клана читается через `AiClanCore.treasury(clan)` (не напрямую).
- Core 07.12: `WorldRegion#setActive(boolean)` — synchronized, зовёт приватный `switchAI(boolean)`; `addVisibleObject` / `removeVisibleObject` — synchronized — `gameserver/entity/WorldRegion.java`. `ThreadPool.execute(Runnable)` — `commons/threads/ThreadPool.java`. `CursedWeapon#activate(Player player, Item item)`, поле `_player` обнуляет `endOfLife` — `gameserver/entity/actor/holders/player/CursedWeapon.java`. `Shutdown`: приватные `_shutdownMode` (static volatile int), `GM_SHUTDOWN` = 1, `GM_RESTART` = 2, `ABORT` = 3 — читаются только рефлексией (`AiBotManager.coreStopping`); `run()` выкидывает игроков до `System.exit` — `gameserver/Shutdown.java`. `Server.ini`: `RestartOnDeadlock`, `DeadlockWatcher`, `DeadlockCheckInterval`.
- Core 07.12b (пути от `java/org/l2jmobius/gameserver/`; сверено разведкой, архитектором и ревью 07.12 — 32 сигнатуры): `Summon#useMagic(Skill, boolean forceUse,
  boolean dontMove)` — `entity/actor/Summon.java:613` (прежняя запись :699 устарела); `Summon#unSummon(Player)` — `:424` (`Servitor#unSummon` —
  `entity/actor/instance/Servitor.java:352`); `Summon#getTemplate()` — `:184`; `Summon#isInCombat()` — `:865` (бой хозяина); `Summon#getParty()` — `:577`.
  `NpcTemplate#getParameters()` : StatSet — `entity/actor/templates/NpcTemplate.java:307`; `#getSoulShot()` — `:467`; `#getSpiritShot()` — `:472`; `#getSkills()` — `:503`
  (не null). `StatSet#getSkillHolder(String)` — `util/StatSet.java:805`; `SkillHolder#getSkillId()` / `#getSkill()` — `mechanics/skill/holders/SkillHolder.java:46 / :56`.
  `Player#removeAutoSoulShot(int)` — `entity/actor/Player.java:9399` (`addAutoSoulShot` :9394, `getAutoSoulShot` :9404); `Player#isInOlympiadMode()` — `:9926` (прежняя
  запись :9921 устарела); `Player#getAutoUseSettings()` — `:14172`; `AutoUseSettingsHolder#getAutoActions()` / `#getAutoSkills()` —
  `entity/actor/holders/player/AutoUseSettingsHolder.java:50` (живые конкурентные коллекции). `Creature#setTarget(WorldObject)` — `entity/actor/Creature.java:4438`;
  `#isMovementDisabled()` — `:2905`; `#isAttackingNow()` — `:4036`; `#isCastingNow()` — `:3990`. `PlayerClass#isMage()` — `entity/actor/enums/player/PlayerClass.java:245`
  (орки-шаманы — `true`, :102-104).
- Core 07.12b, факты ядра: без действия автоплея «авто-атака» игрок — «маг» (`AutoPlayTaskManager#isMageCaster` — `taskmanagers/AutoPlayTaskManager.java:338-341`): только
  подходит на дальность (:151-160); `AutoUseTaskManager` молча пропускает скилл без маны (:415-418). Опыт: моб даёт `exp × RateXp` (`Npc.java:1102`); в пати от 2 человек
  сверху `× RatePartyXp` / `RatePartySp` (`entity/groups/Party.java:971 / 976`); пет получает `(1 − get_exp_type / 100)` опыта хозяина `× PetXpRate`
  (`stat/PlayerStat.java:132-151`, `instance/Pet.java:1218`); урон пета идёт хозяину (`Attackable.java:399`). Клич сокланов моба — `AttackableAI#notifyActionAttacked`
  (`ai/AttackableAI.java:2450-2612`): радиус `clanHelpRange` от побитого, только при `canSeeTarget(соклан, атакующий)` (:2584), соклан в IDLE / ACTIVE (:2554).
  Действия пета игрока — `RequestActionUse` (`network/clientpackets/RequestActionUse.java`): 1007 / 1008 / 1010 / 1011 → `useSkill(player, "Buff1" | "Buff2", …)` (:684-719),
  отзыв — действие 52 (:350-368). `SkillDurationList` подменяет `abnormalTime` по id в конструкторе `Skill` (`mechanics/skill/Skill.java:231-241`) — кастер не важен.
- Core 08.12 (пути от `java/org/l2jmobius/gameserver/`; оверлей `AggroRule`, сверено исполнителем и ревью 08.12 — 21 сигнатура): `WorldObject#asPlayer()` —
  `entity/WorldObject.java:343` (у саммона — хозяин, `entity/actor/Summon.java:871`); `Creature#isInsideZone(ZoneId)` — `entity/actor/Creature.java:416`
  (`ZoneId.PEACE / PVP / SIEGE`; осадная зона ставит и PVP, и SIEGE — `SiegeZone.java:168-169`); `Creature#getKarma()` — `:7253`. `Player` (`entity/actor/Player.java`):
  `#isInDuel()` :9932, `#getDuelId()` :9943, `#isInOlympiadMode()` :9926, `#getOlympiadGameId()` :9776, `#isInParty()` :6529, `#getParty()` :6574,
  `#isSiegeFriend(WorldObject)` :1558 (сообщений не шлёт), `#getClan()` :6116, `#getClanId()` :2829, `#getAllyId()` :4309, `#getPvpFlag()` :1611,
  `#checkPvpSkill(WorldObject, Skill)` :9024 (для скилла-не-дебафа возвращает `true`). `Party#getLeader()` — `entity/groups/Party.java:1024`, `#getCommandChannel()` —
  `:995`; `CommandChannel#containsPlayer(Player)` — `entity/groups/CommandChannel.java:225`; `Clan#getId()` — `entity/clan/Clan.java:187`, `#isAtWarWith(int)` — `:1605`.
  `Skill#getId()` — `mechanics/skill/Skill.java:615` (`AiEnchant`). Факты датапака: эффекты компилируются одним `EffectMasterHandler.java` с `-sourcepath data/scripts`
  (`scripting/engine/ScriptExecutor.java:60`) — файл без регистрации (`AggroRule`) подтягивается сам; ошибка компиляции одного эффекта = не регистрируется ни один.
- Спутник игрока 09.12 (пути от `java/org/l2jmobius/gameserver/`; открыты разведчиком и исполнителями 09.12): `ExperienceData#getExpForLevel(int)`,
  `#getMaxLevel()` — `data/xml/ExperienceData.java:120` (потолок уровня игрока — `getMaxLevel() - 1`, `PlayerStat.java:222, :394`); `Player#addExpAndSp(double, double)` —
  `entity/actor/Player.java:11091` (уровень доступа без права на опыт — молча ничего, `PlayerStat.java:111`; пету уходит доля — `:131–152`),
  `#giveAvailableSkills(boolean, boolean, boolean)` :2680, `#rewardSkills()` :2578, `#setPlayerClass(int)` :2335, `#setBaseClass(int)` :1151, `#isIn7sDungeon()` :7644,
  `#inObserverMode()` :9804, `#isInBoat()` :11285, `#isJailed()` :12320, `#getLevel()` :1128; `PlayerClass#getNextClasses()` (Set) —
  `entity/actor/enums/player/PlayerClass.java:394`, `#getId()` :236; `WorldObject#getHeading()` — `entity/WorldObject.java:718`, `#getInstanceId()` :728,
  `#calculateDistance3D(ILocational)` :945; `Creature#isDead()` — `entity/actor/Creature.java:2867`, `#isInCombat()` :3924; `ZoneId.SIEGE` :27, `NO_SUMMON_FRIEND` :36 —
  `entity/zone/ZoneId.java`; `Location(int, int, int)` — `entity/Location.java:48`. Heading ядра: 0..65535, 0 = +x, растёт к +y (`util/LocationUtil.java:84–92`,
  `calculateHeadingFrom`). NPC-баффер: `entity/actor/instance/SchemeBuffer.java` — `onBypassFeedback` :403–407 → `applyAutoBuff` :616–656 (без платы, без проверки уровня
  и клиента; набор — по `isMageClass()`); `%objectId%` в окне подставляет `Npc` (`Npc.java:1066 / 1084`). Профессия у бота: `AiBrain.chooseNextClass` → `AiCareer.preferredNextClass`
  идёт по цели персоны (`presetCalling`); роль — из `AiCareer.ROLE_BY_CLASS` (только 2-е профессии).
- Спутники, этап 2, 09.12 (ADR-0037; пути от `java/org/l2jmobius/gameserver/`; открыты разведчиком и исполнителями 09.12).
  **Силы** (`AiPowersBody`, `AiPowersWorld`): `AdminCommandHandler#getHandler(String)` — `handler/AdminCommandHandler.java:72`; `IAdminCommandHandler#onCommand(String, Player)` —
  `handler/IAdminCommandHandler.java:33`; `SchemeBufferTable#getSkillsIdsByType(String)` — `data/SchemeBufferTable.java:274`, `#getAvailableBuff(String, int)` :314;
  `BuffSkillHolder#getLevel()` — `entity/actor/holders/npc/BuffSkillHolder.java:48`; `SkillData#getSkill(int, int)` — `data/xml/SkillData.java:223`;
  `Skill#applyEffects(Creature, Creature)` — `mechanics/skill/Skill.java:1255`; `Creature#isAffectedBySkill(int)` — `entity/actor/Creature.java:3484`,
  `#teleToLocation(ILocational, int)` :886, `#teleToLocation(ILocational)` :901, `#isTeleporting()` :3038; `Spawn(NpcTemplate)` — `entity/spawns/Spawn.java:113`,
  `#setAmount(int)` :202, `#init()` :294, `#stopRespawn()` :322, `#getLastSpawn()` :636; `Location#setXYZ` — `entity/Location.java:149`, `#setHeading` :181;
  `NpcData#getTemplate(int)` — `data/xml/NpcData.java:828`; `NpcTemplate#isType(String)` — `entity/actor/templates/NpcTemplate.java:282`, `#getTitle()` :297, `#getSex()` :317;
  `Npc#getSpawn()` — `entity/actor/Npc.java:1362`; `World.getPlayers()` — `entity/World.java:264`, `#findObject(int)` :245, `#getPlayer(String)` :284,
  `#getVisibleObjectsInRange(WorldObject, Class<T>, int)` :690; `Player#isMageClass()` — `entity/actor/Player.java:9120`, `#getRace()` :2761, `#getAppearance()` :1090,
  `#isOnline()` :7557, `#getClient()` :3977, `#sendPacket` :4320, `#sendMessage(String)` :9560; `PlayerAppearance#isFemale()` — `entity/actor/appearance/PlayerAppearance.java:133`;
  `GameClient#isDetached()` — `network/GameClient.java:231`; `CreatureSay(Creature, ChatType, String, String)` — `network/serverpackets/CreatureSay.java:44`; `ChatType.GENERAL /
  WHISPER / PARTY / NPC_GENERAL` — `network/enums/ChatType.java`; `ScriptManager#getScript(String)` — `managers/ScriptManager.java:153`, `#getScripts()` :247;
  `Event#eventStart(Player)` — `mechanics/script/Event.java:31`, `#eventStop()` :33; `ExperienceData#getMaxLevel()` — `data/xml/ExperienceData.java:120`;
  `ItemData#getTemplate(int)` — `data/xml/ItemData.java:193`; `ItemContainer#getInventoryItemCount(int, int)` — `entity/itemcontainer/ItemContainer.java:182`;
  `ClassListData#getClass(PlayerClass)` — `data/xml/ClassListData.java:85`; `ClassInfoHolder#getClassName()` — `entity/actor/holders/player/ClassInfoHolder.java:70`;
  `PlayerClass#getId()` — `entity/actor/enums/player/PlayerClass.java:236`, `#getRace()` :263, `#level()` :357.
  **«Оживлённые»** (`AiPuppet`, `AiPuppetBrain`): конструкторы `AttackableAI(Attackable)` — `ai/AttackableAI.java:110`, `CreatureAI(Creature)` — `ai/CreatureAI.java:76`;
  переопределяются `AttackableAI#setIntentionIdle()` :314, `#notifyActionThink()` :2314, `#notifyActionAttacked(WorldObject)` :2450, `#notifyActionAggression(WorldObject, int)`
  :2626 и `CreatureAI#notifyActionAttacked` :91, `#notifyActionThink()` :590, `#notifyActionAggression` :599; `CreatureAI#setIntentionActive()` :156,
  `#maybeMoveToPawn(WorldObject, int)` :1291; `AbstractAI#moveToPawn` — `ai/AbstractAI.java:202`, `#moveTo(ILocational)` :280, `#clientStopMoving(Location)` :317,
  `#clientStopAutoAttack()` :406, `#stopFollow()` :514, `#setAttackTarget(Creature)` :545, `#stopAITask()` :558; `Creature#getAI()` — `entity/actor/Creature.java:2717`,
  `#setAI` :2745, `#doAttack(Creature)` :995, `#isMovementDisabled()` :2905 (у `Npc` — `Npc.java:1555`), `#setRunning()` :3018, `#setWalking()` :3174, `#isMoving()` :3932,
  `#abortAttack()` :4052, `#setTarget` :4438, `#getTarget()` :4465, `#getPhysicalAttackRange()` :6482; `Npc#getTemplate()` — `entity/actor/Npc.java:336`, `#getId()` :346,
  `#getLevel()` :361, `#setRandomWalking` :300, `#isRandomWalkingEnabled()` :305, `#isDecayed()` :1367, `#isWalker()` :1599, `#getName()` :1867,
  `#broadcastSay(ChatType, String)` :2020; `Attackable#canReturnToSpawnPoint()` — `entity/actor/Attackable.java:161`, `#setCanReturnToSpawnPoint` :166, `#clearAggroList()` :1228,
  `#isRaidMinion()` :1866; `WorldObject#isSpawned()` — `entity/WorldObject.java:228`, `#asCreature()` :283, `#asSummon()` :363, `#isPlayable()` :471, `#isPlayer()` :480,
  `#isSummon()` :498, `#getHeading()` :718, `#setHeading` :795; `Summon#getOwner()` — `entity/actor/Summon.java:269`; `WalkingManager.getInstance()` —
  `managers/WalkingManager.java:478`, `#isTargeted(Npc)` :221; `ThreadPool.scheduleAtFixedRate` — `commons/threads/ThreadPool.java:137`; `Rnd.get(int)` — `commons/util/Rnd.java:57`.
  Сторона хозяина «оживлённого» (`AiPuppetBrain.striker`): `Player#getParty()` — `entity/actor/Player.java:6574` (объявлен в `Creature.java:5432`), `Party#getMembers()`
  (`List<Player>`) — `entity/groups/Party.java:1048`, `WorldObject#asPlayer()` — `entity/WorldObject.java:343`. `Creature#setAI` сам зовёт `stopAITask()` у прежнего ИИ
  (`Creature.java:2745–2754`) — поэтому возврат родного ИИ стоит в `finally` со своим `catch`. Пет и саммон — `Playable` (`Summon extends Playable`, `Summon.java:79`).
  Факты ядра: сообщения обработчика команд ГМа идут пакетами клиенту — у бота без клиента пропадают, результат силы проверяется кодом; положение эпик-босса (`GrandBoss`)
  пишется в базу и читается скриптами при старте — поэтому эпики спутниками не становятся.
  **«Убей» без убийцы** (`AiPowersWorld.slay`): `Creature#doDie(Creature)` — `entity/actor/Creature.java:2451` (переопределения: `Npc.java:1135`, `Attackable.java:313`,
  `instance/RaidBoss.java:66`, `instance/GrandBoss.java:62`); `killer == null` безопасен: награду считает `Attackable#calculateRewards(Creature)` :373 по списку агрессии —
  никто не бил → ни опыта, ни дропа, били → получает `getMainDamageDealer()` :709; `doItemDrop(NpcTemplate, Creature)` :1116 при `null` выходит; `ON_ATTACKABLE_KILL`
  (квестовый `onKill`) срабатывает только с убийцей; неуязвимость `doDie` не проверяет (только `_isDead`, :2461). `AdminKill.kill` бьёт
  `target.reduceCurrentHp(maxHp + 1, activeChar, null)` — урон пишется на вызвавшего (поэтому `admin_kill` силой не зовётся). `World.findObject(int)` — статический,
  `entity/World.java:245`. `RaidBoss#doDie` зовёт `RaidBossSpawnManager#updateStatus(RaidBoss, boolean)` (`managers/RaidBossSpawnManager.java:150`; запись в базу — только
  при задержке респавна > 0); эпик пишет статус `DEAD` скриптом босса (`Orfen.java:436`). Команды ГМа с записью на диск, сверенные ревью: `admin_script_load`
  (`AdminQuest.java:104`, исполняет файл), `admin_spawn` (`AdminSpawn.java:493 / :667 / :871`, постоянный спавн), `admin_changename` (`AdminEditChar.java:436–437`),
  `admin_geosave*` (`AdminGeodata.java:225–263`); всего обработчики датапака объявляют 444 команды (`dist/game/data/scripts/handlers/chat/commands/admin/*.java`).
- Спутники, нравы и воплощения, 10.12 (ADR-0038; пути от `java/org/l2jmobius/gameserver/`; открыты исполнителями, строки сверены ведущим поиском 10.12).
  **Умения «оживлённого»** (`AiPuppetSkills`): `NpcTemplate#getAISkills(AISkillScope)` — `entity/actor/templates/NpcTemplate.java:513`; `AISkillScope` (`BUFF`, `HEAL`,
  `SHORT_RANGE`, `LONG_RANGE`; не читаются `GENERAL`, `SUICIDE`, `UNIVERSAL`) — `entity/actor/enums/npc/AISkillScope.java:22`, списки наполняет `data/xml/NpcData.java:610–704`;
  `Skill#getTargetType()` — `mechanics/skill/Skill.java:339`, `#isAOE()` :344, `#isSuicideAttack()` :372, `#getCastRange()` :590, `#getId()` :615, `#isMagic()` :692,
  `#isStatic()` :700, `#getMpConsume()` :724, `#getName()` :748, `#isToggle()` :799, `#isSimultaneousCast()` :1543; `TargetType.ONE / SELF` —
  `mechanics/skill/targets/TargetType.java`; `Creature#doCast(Skill)` — `entity/actor/Creature.java:1573`, `#isSkillDisabled(Skill)` :2382, `#isMuted()` :2887,
  `#isPhysicalMuted()` :2892, `#isAffectedBySkill(int)` :3484, `#isCastingNow()` :3990, `#getMaxHp()` :6442, `#getCurrentHp()` :6616, `#getCurrentMp()` :6636;
  `Npc#hasSkillChance()` — `entity/actor/Npc.java:235`, `#onRandomAnimation(int)` :264 (жесты 2–3, как `RandomAnimationTaskManager.java:63`), `#deleteMe()` :1338.
  **Помощь в бою и цели** (`AiPuppetBrain`): `GeoEngine#canSeeTarget(WorldObject, WorldObject)` — `geoengine/GeoEngine.java:424`; `World#getVisibleObjectsInRange(WorldObject,
  Class<T>, int)` — `entity/World.java:690`; `WorldObject#isMonster()` — `entity/WorldObject.java:444`; `Attackable#isInAggroList(Creature)` — `entity/actor/Attackable.java:1220`;
  `CreatureTemplate#getBasePAtk()` — `entity/actor/templates/CreatureTemplate.java:349` («умеет бить»: `Attackable` либо базовая физ. атака шаблона > 0).
  **Воплощение эпика** (`AiPuppetEpic`): `GeoEngine#getValidLocation(int, int, int, int, int, int, int)` — `geoengine/GeoEngine.java:686` (как `AttackableAI.java:1021`);
  `CreatureTemplate#getCollisionRadius()` — `entity/actor/templates/CreatureTemplate.java:455`; `Player#getTemplate()` — `entity/actor/Player.java:1107`;
  `Location#setInstanceId(int)` — `entity/Location.java:201`; спавн — та же последовательность `Spawn`, что в `AiPowersWorld` (строка выше). Двойник — шаблон оверлея
  с `displayId` (`data/xml/NpcData.java:113`), тип `Monster`: `instanceof GrandBoss` для него ложно, состояние в базу не пишется.
  `ThreadPool.execute(Runnable)` — `commons/threads/ThreadPool.java:180`; `Rnd.get(int, int)` — `commons/util/Rnd.java:67`.
  По ревью 10.12 (вызовы были в коде без записи здесь): `Location(int x, int y, int z, int heading, int instanceId)` — `entity/Location.java:90` (возврат «оживлённого»
  на спавн, `AiPuppetBrain`); `Creature#getTemplate()` → `CreatureTemplate` — `entity/actor/Creature.java:3126` (радиус цели умения, `AiPuppetSkills`).
  Факт: `GrandBoss extends Monster` (`entity/actor/instance/GrandBoss.java:38`) — `isMonster()` у настоящего эпика истинно, отличать только `instanceof GrandBoss`;
  скрипт эпика пишет `STATUS_DEAD` только в `onKill(Npc, Player killer, …)` (`QueenAnt.java:453–459`) — смерть от NPC состояние в базе не меняет.
  Пассивки 4494 «Raid Boss» и 5029 «Raid Boss - Level 52» (у двойника Голема) — метки без эффектов (`stats/skills/04400-04499.xml:1760`, `05000-05099.xml:541`).
  **Зов и подземелья** (`AiCompanionCall`, `AiSignsRules.inDungeon`): новых вызовов ядра нет. Факт: `Player#isIn7sDungeon` ставит только `DungeonGatekeeper.java:108, 156`,
  снимают `:162`, `RequestRestartPoint.java:271`, `SevenSigns.java:1500, 1509` и `Player.java:10686, 10695` (с `!isGM()`): у ГМа, ушедшего из подземелья телепортом,
  флаг остаётся до перезахода — поэтому запрет прыжка смотрит ещё и на место.
- **Правки по второму запуску (10.12, ADR-0039; сверено по исходникам ядра 10.12).**
  **Массовый удар и приказ умения** (`AiPuppetSkills`): `Skill#activateSkill(Creature caster, Collection<WorldObject> targets)` — `mechanics/skill/Skill.java:1352`
  (тело `:1373`: для каждой цели `applyEffects(caster, target)`; в конце `doDie` кастера у самоубийственного умения — такие не берутся); `Skill#isAOE()` — `:344`;
  `Skill#isDamage()` — `:362`; `Skill#getDisplayId()` — `:638`; `Skill#getDisplayLevel()` — `:643`; `Skill#getReuseDelay()` — `:756`; `Skill#getHitTime()` — `:766`;
  `Skill#getCoolTime()` — `:774`; `Skill#getAffectRange()` — `:779`; `Skill#getAffectLimit()` — `:784` (0 — без предела);
  `Creature#broadcastPacket(ServerPacket)` — `entity/actor/Creature.java:581`; `Creature#disableSkill(Skill, long delay)` — `:2359` (задержка ≤ 0 выключает умение
  насовсем — зовётся только при `reuse > 0`); `Creature#reduceCurrentMp(double)` — `:6585`;
  `MagicSkillLaunched(Creature, int skillId, int skillLevel, Collection<WorldObject> targets)` — `network/serverpackets/MagicSkillLaunched.java:39`;
  `ThreadPool.schedule(Runnable, long delay)` — `commons/threads/ThreadPool.java:117`.
  Факт (записка архитектора 10.12): обычный каст умения по площади от NPC (`Skill.checkForAreaOffensiveSkills` — `Skill.java:1036`, обработчик целей `Aura.java:41–57`)
  других мобов не задевает, игроков и ботов — задевает; поэтому цели массового удара собирает код.
  **«Бей <имя>»** (`AiCompanionOrders`): `Creature#getTarget()` — `entity/actor/Creature.java:4465`; `WorldObject#getName()` — `entity/WorldObject.java:238`;
  `WorldObject#isPlayer()` — `entity/WorldObject.java:480` (геттеры). Факты для списка исключённых типов призыва: `Artefact#onSpawn` → `getCastle().registerArtefact(this)`
  (`entity/actor/instance/Artefact.java:44–47`), `ControlTower` при смерти → `getSiege().killedCT()` (`ControlTower.java:51–55`), `FlameTower` → `enableZones`
  (`FlameTower.java:50–61`), `Defender` вне замка — WARNING (`Defender.java:134`).
  **Системная строка игроку** (`AiSocial.note`): `Player#sendMessage(String)` — `entity/actor/Player.java:9560`.
  **Имена существ** (`AiNpcNames`, ядро не зовёт). Факт: `Spawn#doSpawn` не создаёт шаблоны типов Pet, Decoy, Trap (`entity/spawns/Spawn.java:369`); конструктор берётся
  `asSubclass(Npc.class)` (`:125`) — Servitor, BabyPet (наследники `Summon`), EffectPoint, TamedBeast (нет конструктора `(NpcTemplate)`) не подходят.
  **Зов** (`AiCompanionCall`): новых вызовов ядра нет — `AiMove.reach` (`AiMove.java:1830`), `AiMove.groundZ` (`:1824`).

## Проверенные ID
- Спутники, нравы и воплощения, 10.12 (ADR-0038): двойники эпик-боссов — NPC оверлея `src\datapack\stats\npcs\custom\EpicDoubles.xml`, id 50200–50209 (свободны на 09.12;
  пишет `kb\tools\gen_epic_doubles.py` из `kb\source\datapack.zip`): 50200 Queen Ant ← 29001, 50201 Core ← 29006, 50202 Orfen ← 29014, 50203 Antharas ← 29019 (тёзки
  29066–29068), 50204 Baium ← 29020, 50205 Zaken ← 29022, 50206 Valakas ← 29028, 50207 Frintezza ← 29045, 50208 Scarlet van Halisha ← 29046 (тёзка 29047),
  50209 Gigantic Chaos Golem ← 25512. Активные умения двойников из ручной таблицы генератора: Orfen 4067, Zaken 4219 / 4220, Scarlet 5014, Golem 4726; пассивные
  невосприимчивости 4122 (Antharas) и 4679 (Valakas) — от образца. Подземелья Семи Печатей — точки входа `AiSignsRules.DUNGEONS` (z от −4743 до −9585); цилиндр
  `inDungeon`: радиус 16 000, от −300 до +500 (спавны `server\game\data\spawns\Catacombs\*.xml` лежат в 15 332 и от −63 до +191).
- Спутники, этап 2, 09.12 (ADR-0037): адена — `Inventory.ADENA_ID = 57` (`entity/itemcontainer/Inventory.java:75`); наборы бафов NPC-баффера — группы `MAGE_GROUP` и
  `FIGHTER_GROUP` (`dist/game/data/SchemeBufferSkills.xml:106`, `:130`), сила `buff` берёт их, а не свой список скиллов; сила землетрясения — интенсивность 20 (как у
  `Antharas.java:618`) и 40; события датапака для сил `event_start / event_stop` — TvT, CtF, Race, Elpies, Deathmatch (имена скриптов, `ScriptManager#getScript`);
  16 шаблонов команд ГМа в `kb\powers.json` (`run: admin:…`) сверены со списками команд обработчиков датапака. Остальные id (предметы, NPC, классы) сила берёт из
  `kb\items.json`, `kb\npcs.json` и `ClassListData` по имени, которое назвал хозяин, — своих id в каталоге сил нет.
- Спутник игрока 09.12: классы `PlayerClass` ELVEN_FIGHTER 18, ELVEN_KNIGHT 19, TEMPLE_KNIGHT 20 (`entity/actor/enums/player/PlayerClass.java:65–67`), EVA_TEMPLAR 99 (:124).
  NPC 50008 «Thiago», тип `SchemeBuffer` — `dist/game/data/stats/npcs/custom/SchemeBuffer.xml:3`; окно `data/html/mods/SchemeBuffer/50008.htm`, кнопка «Auto Buff» —
  `bypass npc_%objectId%_autobuff;me` (:29). В файлах спавнов датапака 50008 нет — его ставит ГМ (не проверено, стоит ли он на сервере владельца).
- Core 08.12 (датапак `dist/game/data/stats`): скиллы с эффектами агра по игрокам — 18 Aura of Hate (AURA 200; `GetAgro` с `affectPlayers`, `range` 500 + `TargetMe`),
  28 Aggression (ONE; то же), 400 Tribunal / 401 Judgment (`GetAgro` без `affectPlayers`), 368 Vengeance (AURA 200, `TargetMeProbability`, не дебаф), предметные 3080 /
  3108 / 3149, 5115 Cubic Hate, NPC 4383 / 4663 / 4705 / 4706. Сеты: Karmian — сет 14 (439 Tunic, 471 Stockings, 2454 Gloves; `armorsets/c_grade.xml`); вне ГМ-шопа,
  но у городских торговцев — 2447 Gloves of Knowledge, 2422 Reinforced Leather Boots; сеты академии Clan Oath 59 / 60 / 61 ботам недоступны.
- Core 07.12b (датапак `dist/game/data/stats`, сверено ревью 07.12 — 21 id): скиллы призыва 1276 Kai / 1277 Merrow / 1278 Soulless (кристаллы C 1459), 1331 Feline Queen
  (NPC 14251–14260) / 1332 Unicorn Seraphim (14435–14444) — откат 20 с, каст 15 с, C 1459; 1406 Feline King (14836) / 1407 Magnus (14837) / 1408 Spectral Lord (14838) —
  2 × кристалл A 1461, откат 5 мин. Бафы саммона (PARTY, радиус 1000, каст 4 с, откат 8 с): 4699 Blessing of Queen, 4700 Gift of Queen (`BUFF_QUEEN_OF_CAT`), 4702 Blessing
  of Seraphim, 4703 Gift of Seraphim (`BUFF_UNICORN_SERAPHIM`). Recharge 1013 (ONE, 400, каст 6 с, откат 12 с; нельзя на цель с Recharge). Банка маны 728. Заряды пета:
  6645 Beast Soulshot, 6646 Beast Spiritshot, 6647 Blessed Beast Spiritshot. Квест 344 — стартовый NPC Gilmore 30754 (73211, 118492, −3696). Dragon Bearer Chief 20758
  (миньоны 20759 Warrior, 20760 Archer; клан `CAVE_SERVANT`, `clanHelpRange` 300).
- U4a маркеры (kb\items.json, stackable): 1458 Crystal D, 1461 Crystal A, 1462 Crystal S, 57 Adena, 2132 Gemstone B.
Формат: `тип id — название — источник (xml)`.
- Core 05.12 (kb\items.json, kb\skills.json, kb\skill_learn.json, kb\shops.json): item 2508 Cursed Bone — 240, продаёт только Cema (Magic Trader, Гиран, NPC 30834);
  тратят Death Spike 1148 (1, Necromancer / Spellhowler с 44) и Mass Gloom 1382 (4–5, Necromancer с 58); Summon Cursed Bones 1387 делает 25–100 костей за 40–160 Spirit Ore (боты
  не кастуют). item 5589 Energy Stone — 100 (бакалейщики 26 NPC, Mr. Cat 200): Sonic Storm 7 / Sonic Buster 9 (3, Gladiator с 43 / 49), Force Burst 17 / Force Storm 35
  (2, Tyrant). item 8874 Einhasad's Holy Water — 20 000: Cleanse 1409 (Cardinal 78) / Salvation 1410 (79) — у паладина воды нет, у него Soul Ore (Banish Undead 405).
  item 8873 Phoenix Blood — 20 000 (Soul of the Phoenix 438, Phoenix Knight 79); 8615 Summoning Crystal — 35 000 (Gate Chant 1429, Doom Cryer 78); кристаллы A 1461 — 15 000,
  S 1462 — 25 000 (Summon Feline King / Magnus / Spectral Lord 79 — A x2; Quiver of Arrow A 323 / S 324 — лучники 66 / 72); 3936 Blessed Scroll of Resurrection — 400 000;
  Greater CP Potion 5592 — 500, GHP 1539 — 900, Mana Potion 728 — 2 000 (ботам и игрокам — 3 000 по решению 27.11). Справочные цены зарядов: SS NG–S 7 / 10 / 15 / 50 /
  80 / 100, SpS 15 / 18 / 35 / 100 / 120 / 150, BSpS 35 / 45 / 90 / 245 / 290 / 350; стрелы 2 / 3 / 5 / 7 / 8 / 10; Beast SS 20, Beast SpS 40, Blessed Beast SpS 100.
- Core 28.11b: лайфстоуны 8723–8762 (AbstractRefinePacket: грейд (id − 8723) / 10 — обычный / Mid / High / Top, уровень (id − 8723) % 10 → ур. игрока 46, 49, 52, 55,
  58, 61, 64, 67, 70, 76), не стопкуются (kb\items.json), цена 5 000 – 4 800 000; Gemstone D 2130 / C 2131 (аугмент C / B — D ×20 / ×30, A / S — C ×20 / ×25); свитки
  заточки 729 / 730 (A), 6569 (благословлённый EW A), 951 (EW C) — не стопкуются; клан-яйца 8160, 8163, 8166, 8169, 8172, 8175, 8176 (pledgeSkillTree.xml, stack);
  Lunargent 6029 (квест #241 берёт 5), Moonstone Shard 6013 (квест #373); заряды NG–S: SS 1835, 1463–1467, SpS 2509–2514, BSpS 3947–3952, стрелы 17, 1341–1345, новичковые
  5789 / 5790 (не продаются, на склад — да). Кузнецы городов с «Augment Item» (common/augmentation_01.htm) — NPC мультиселла 1005: 30298, 30300, 30317, 30458, 30471, 30678,
  30688, 30846, 30898, 31271, 31316, 31583, 31960, 31990. Шанс заточки (EnchantItemGroups.xml): оружие / броня / бижа A +0…+2 — 100 %, +3…+6 — 66 %.
- Core 27.11h: двери Глудио (Doors.xml): 19210001 outter_001 pos -18481,113065 (петля у западного края створки -18481…-18351, y 113059–113071, низ -2799,
  633 000 HP), 19210002 outter_002 pos -18219,113065 (петля у восточного края); стены 19210003 (-19912,111381, центр, 1 357 680 HP), 19210004 (-16586,111382).
  Скилл 4230 Wild Cannon: ONE, castRange 2500, effectRange 3000, hitTime 10 с, reuse 10,5 с, power 1 330 120, PhysicalDamage.
- Core 27.11f: item 728 Mana Potion — stats/items/00700-00799.xml (ItemSkills, for_npc, вес 180, цена 2000) → скилл 10001 «Mana Potion» — ManaHeal 100, reuseDelay
  500, static — stats/skills/custom/10000-10099.xml:19; ботам в ГМ-шопе 50100 по 3 000 (не в supplies.json). Mana Drug 726 (скилл 10000, 15 с, нельзя с PvP-флагом) — не используется.
- item 734 Haste Potion (скилл 2011, бег), 735 Potion of Alacrity (2012, скорость атаки), 6035 Magic Haste Potion — stats/items/00700-00799.xml, 06000-06099.xml;
  продают бакалейщики (buylists 30xxxxx, 25–27 NPC), цена 1200 / 2400 / 2400.
- Core 15.11: Blessed Spiritshot 3947–3952 (NG–S), Soulshot 1835, 1463–1467 — бесплатно ботам в ГМ-шопе 50100; Spiritshot 2509–2511 — на странице ГМ-шопа для игроков. Spirit Ore 3031 —
  расход бафов: Greater Might 1388 / Greater Shield 1389 / Clarity 1397 (1–3), War Chant 1390 / Earth Chant 1391 (4/8/12), пророчества 1355–1357 (5), Chant of Victory 1363 / Magnus' Chant 1413 /
  Victories of Pa'agrio 1414 (40). Свитки восстановления по городам (buylists): C/B — 30063 Lara (Dion), 30081 Helvetia (Giran), 30180 Sara (Oren), 30254 Harmony (Gludin), 30301 Hally (Hunters),
  30315 Poesia (Gludio), 30839 Holly (Aden), 30893 Payel (Heine), 31263 Liesel (Goddard), 31307 Weber / 31386 Violet (Rune), 31952 Pele (Schuttgart); A — 30063, 30081, 30839, 31263, 31307, 31952,
  32105 Dinn; S — 30063, 30839, 31263, 32105. Скилл 5076 Death Penalty: P.Atk/Atk.Spd/M.Atk ×0,9 … ×0,25, P.Def/M.Def ×0,91 … ×0,4, бег ×0,95 … ×0,6 (ур. 1 … 15). Денсеры: классы 21, 34, 100, 107.
- Core 15.11b: Soul Ore 1785 / Spirit Ore 3031 — продавцы 34 NPC (бакалейщики всех городов, supplies.json), цена игроку 250 / 400. Расход в бою (stats/skills): Aura Flash 1417 (AURA 200,
  2–4 Spirit, Sorcerer 12 / Spellsinger 27 / Spellhowler 40, с 58 ур.), Major Heal 1401 (1) / Major Group Heal 1402 (4) / Turn Undead 1400 (3–5, UNDEAD, fullLethal 25) — Bishop 16 / Elder 30;
  Banish Undead 405 (5–10 Soul, UNDEAD) — Paladin 5; Banish Seraph 450 (5–10 Soul, ANGEL) — Dark Avenger 6 / Shillien Knight 33 (с 55 ур.); Mana Regeneration 1047 (A2, 7–15) — Spellsinger.
  Не кастуются ботами: Summon Cursed Bones 1387 (40–160), Summon CP Potion 1324 (50 Soul), Erase 1395, Betray 1380, Mass Surrender 1383–1385.
- item 8594–8599 Scroll: Recovery No Grade/D/C/B/A/S (2000/4800/14000/28000/48000/80000) — stats/items/08500-08599.xml; скилл 2286 (levelRange
  1-19, 20-39, 40-51, 52-60, 61-75, 76-85; не для хаотиков) — stats/skills/02200-02299.xml:3999; продавцы: 17/17/12/12/7/4 NPC.
- npc 30981 Black Judge (снятие штрафа за адену 3600–144000) — только Floran, Giran и -18960,209834 (spawns) → боты используют свитки.
- Орк-мистик (StartingClass/OrcMystic.xml): первые атакующие заклинания (Chill Flame 1100 и др.) — с 7 ур.; до этого бьёт рукой.

## Журнал решений
- 2026-12-11 — слой правил: установка и синхронизация без ручного запуска (квиз владельца копии 11.12 по его вопросу 05.12, все ответы
  по рекомендации; ADR-0029, дополнение 11.12): (1) установка — строка в `CLAUDE.md` раздела 7: слоя нет — Claude Code раз за сессию
  предлагает и после «да» запускает шаг 24 (Python шага 27 — в том же вопросе); кнопки мастера нет; триггер продублирован в раздел 1
  (п. 0а, слово владельца копии 11.12: указание в середине длинного файла модель может пропустить); в условии и «нет
  `.claude\rules\litany.md`» — у владельца копии правила слоя лежат исходником, клон поверх них не предлагать; (2) обновление у автора — Claude
  предлагает и ставит по «да», без git-хуков; конфликт — стоп, `-Force` только по слову; после — новая сессия; (3) правки автора —
  его `/close-session` сам делает `-Propose` и кладёт `proposals\` в коммит; (4) у владельца копии — его `/close-session` пересобирает
  клон после коммита слоя. Шаг 24 и хук старта не менялись. Причина: хук и так пишет, что разошлось, — делать по строкам может агент;
  охранник не меняется без ведома автора; коммит, push и PR — руками.
- 2026-12-11 — шаг 23, части мира (квиз владельца копии 11.12; после слияния `dev` `WorldTest` FAILED 1 of 90 — падал с 10.12, слияние PR #22
  `3b66913`): `cloud_usage.json` (учёт облака) — «настройки»: копируется, не возвращается (старый счётчик спрятал бы траты от лимитов облака);
  `companion.json` (кто кому служит) — «учёт», только с `-Ledger`, как `active.txt` (называет персонажей базы, база не откатывается), подпись
  галочки учёта в мастере называет спутников; `WorldTest` берёт и имя `…FILE… = "<имя>"` из класса с голой папкой `Path.of("data", "aibots")`
  (так задан `companion.json` — харнесс его не видел); порядок — коммит слияния со строкой NOTE, фикс отдельным коммитом. ADR-0021, дополнение 11.12.
  Причина: каждый путь `data\aibots` модуля — ровно в одной части мира.
- 2026-12-11 — свежий `dev` (PR #23–#26 автора: фиксы по жалобам и клан-испытание ADR-0040, пин голосов ADR-0041, свой выпуск голосов ADR-0042,
  русский чат в клиенте — шаг 26 `setup\26_client_ru`, ADR-0043; квиз владельца копии 11.12): (1) **номера** — второй раз совпали с нашими, ещё не
  влитыми в `dev`: наш шаг Python 26 → **27** (`setup\27_python*`, лог и запись `setup\logs\27_python*`, строки итога `SETUP 27 …`), ADR-0040 → **0044**
  (шаг Python), ADR-0041 → **0045** (шаг 9 мастера), ADR-0042 → **0046** (установка слоя и гайд); сдвиг — отдельным коммитом до слияния `dev`, чтобы ни
  одна ссылка автора на его 0040…0042 не задевалась; на ПК шаг Python не запускался — старых записей `26_python*` нет; резерв настроек сервера в мастере
  и шага записи файлов мира — 28 или дальше; (2) **впредь** — номера не резервируем у автора: перед каждым PR наша ветка сверяет свои номера ADR и шагов
  со свежим `dev` и сдвигает свои; (3) `dev` влит во все пять веток (эта, `feature/launcher`, `fix/db-root-password`, рабочая ветка слоя, ветка слоя),
  локальные коммиты — после зелёных проверок, push — отдельным «да». Причина: одинаковые номера путают человека и ломают ссылки «шаг 26» / ADR-0040;
  шаг автора уже у игроков, наш — ещё нет.
- 2026-12-10 — номер формата в файлах модуля, ответы на 10 вопросов ADR-0022 (квиз владельца копии 10.12, шестой заход; повод — «как
  только коллега засинхронит наши правила — беремся за версифицирование файлов движка ботов?»). Все ответы — предложенные записки:
  - (1) файл мира новее кода — по виду: память — в теневой файл, правки человека — честный отказ, находки ботов — до рестарта;
  - (2) kb новее кода — не грузить, сказать ГМу (так уже читаются `powers` / `tempers` / `npc_aliases` / `epic_doubles` коллеги);
  - (3) kb старее — перевести, если есть переводчик, иначе не грузить;
  - (4) навык с неизвестным действием — отключить и хранить;
  - (5) битый — `.bad-<время>` и пустое;
  - (6) копия перед переводом — модулем в `data\aibots\archive\`;
  - (7) общий номер мира выводится из частных строк `setup\world_format.txt`;
  - (8) номер kb — только при ломающих изменениях;
  - (9) этапами, у каждого свой PR;
  - (10) охват — **все** файлы мира, которые пишет модуль (не 9 из записки 03.12; `companion.json` формат 2 и `cloud_usage.json` формат 1 —
    в реестр как есть).

  Довести до коллеги — только ADR-0022 и этот журнал (едут в PR ветки возврата), без отдельного письма. Код этапа 1 — **после вливания**
  `feature/return-to-older-branch` в `dev` (проверка ветки, PR, подтверждение коллеги). Синхронизация слоя правил коллегой — не условие:
  правило номера — `CLAUDE.md` 8.6, ловит его проверка PR на GitHub. ADR-0022 — «принято владельцем копии, ждёт подтверждения коллеги».
- 2026-12-10 — инструкция по установке слоя правил (квиз владельца копии 10.12, пятый заход; повод — «займёмся инструкцией по установке слоя
  синхронизации работы»): (1) **формат** — освежить памятку `setup\litany\README.md` (источник — у владельца копии, приходит сборкой клона)
  **и** отдельный гайд `docs\layer_guide.html` → `.pdf` по шагам со схемами, как гайд спутника; (2) **Python** — шаг 24 сам запускает шаг 27,
  когда команда `python` — не Python 3.10+ (нет, заглушка Store, старый, не запускается), и продолжает; после шага 27 PATH своего процесса
  собирает как у нового окна (переменные среды не пишет) и пишет строку «закрыть все окна VS Code»; (3) **путь** — только VS Code: Claude
  Code во вкладке Code у Claude Desktop не проверялся, не описываем; (4) **версия Claude Code** — строкой в памятке и гайде, где её смотреть
  (панель расширений), шаг 24 её не читает, долг слоя 29 остаётся. Причина: памятка велела ставить Python руками с python.org, хотя шаг 27 уже
  есть; где смотреть версию 2.1.295, нигде не сказано. ADR-0046.
- 2026-12-10 — голос и спутники (PR #22 коллеги) — в мастер (квиз владельца копии 10.12, четвёртый заход): (1) **новый шаг 9 «Голос и
  спутники»** после «Обновления» (en «9. Companions»: «Voice & companions» — 132 из 132 px колонки списка, впритык); (2) код шага — **свой файл**
  `setup\00_wizard_voice.ps1`, подключается точкой, как `00_wizard_world.ps1` (в `00_wizard_steps.ps1` 690 строк из 700 — только вызовы);
  (3) скачивание движков (`setup\25_voice`, ~640 МБ) — **с вопросом** перед запуском (докачка прерванного — без вопроса); (4) кнопки — все
  четыре: «Запустить голосового помощника» (`start_voice.bat`), «Страница «ИИ и спутники»» (`http://127.0.0.1:<MapPort>/ai.html`),
  «Гайд спутников (PDF)» (`docs\companion_guide.pdf`), «Убрать движки голоса» (`25_voice_undo`, с вопросом). Причина: движки, помощник и
  страница ставятся и открываются только руками из `setup\` и корня, мастер о них молчит. ADR-0045.
  Вдогонку, тот же квиз: (5) **замок шагов** `Test-L2StepLock` (одна функция в мастере и шагах 09 / 12 / 23) в Windows PowerShell 5.1 после
  ~57 вызовов в одном процессе отвечал «свободно» на занятый замок (`New-Object` бросает `MethodInvocationException`, а типизированный `catch`
  скомпилированной функции его не разворачивает) — **чинить сейчас, все четыре копии**; (6) кнопка вида `open` открывает файл, только если
  это `.pdf` или `.html` (программы — никогда). Причина: долго открытое окно мастера переставало ждать идущие шаги 23 / 09.
- 2026-12-10 — свежий `dev` (PR #22 автора, спутники игрока; квиз владельца копии 10.12, третий заход): (1) **номера** — PR #22 занял ADR-0036…0039
  и шаг 25 (`setup\25_voice`); наш шаг Python, ещё не влитый в `dev`, перенумерован в **шаг 26, ADR-0040** (файлы, лог, запись, строки итога, харнессы,
  документы; 11.12 — снова, в шаг 27, ADR-0044, запись 11.12), резерв настроек сервера в мастере — «27 или дальше» (с 11.12 — 28 или дальше); (2) `dev` влит в `feature/return-to-older-branch` и в рабочую ветку слоя, коммиты
  слияния локально, push — отдельным «да»; журналы — обе стороны, записи этой ветки за 10.12 сверху (та же дата, новые выше); (3) ключ облачной модели
  спутника (`cloud_key.bin` / `cloud_key.url` в `%LOCALAPPDATA%\L2SinglePlayer`, `AiCloudKey`) — в охранник слоя правил: чтение, команда с именем,
  поиск по папке. Причина: дубли номера путают человека и ломают ссылки «шаг 25» / ADR-0036; ключ — секрет, как `Database.ini` (CLAUDE.md 4а.1).
- 2026-12-10 — Python для шага 12 (квиз владельца копии 10.12; повод — у тестера `12_l2db_import.bat` сразу падал без Python, мастер шаг 12 не
  показывает): (1) **откуда** — классический установщик python.org «для пользователя» (тихо, `InstallAllUsers=0`, `PrependPath=1`; годится и шагу 24);
  (2) **кто ставит** — отдельный шаг `setup\NN_python` с откатом `_undo`, шаг 12 зовёт его сам, когда Python нет; (3) **мастер** — необязательная кнопка
  «справка квестов l2db.ru» в шаге «Боты» (строка: сколько квестов в `kb\l2db_quests.json` — в репо 111, полный импорт ~343; есть ли Python), статус шага
  «Боты» от неё не зависит; (4) **проверка** — версия и SHA-256 закреплены в шаге, не совпало — отказ. Сверено 10.12: Python 3.15.3,
  `python-3.15.3-amd64.exe`, 35 859 152 байт, SHA-256 `fe13ff24929b14629d05df373260205465162c847e940ecd00afe7a30b182403` (страница релиза = скачанный
  файл), подпись Authenticode — Valid, Python Software Foundation; классический установщик выпускается для 3.14 и 3.15, для 3.16 — нет (PEP 773).
  Записка архитектора (триггер 5): шаг **27** (`27_python.ps1` / `.bat` / `_undo.bat`, функции поиска — `27_python_find.ps1`; номер 26 до 11.12; настройкам сервера в
  мастере — «27 или дальше», с 11.12 — 28 или дальше), `TargetDir` явно — `%LocalAppData%\Programs\Python\Python315`, `Include_launcher=0`, запись «ставил шаг 27» —
  `setup\logs\27_python_state.json` до запуска установщика, установщик — `backup\python\`, откат — только своё (запись, тот же пользователь, версия; по ревью инвариантов 10.12 — и отпечаток
  `python.exe`, а адрес, хэш и размер установщика — константы шага, не поля записи).
  Второй заход квиза 10.12: (5) шаг 12 после удачной копии на сервер **обновляет строку записи сборки** `kb\l2db_quests.json` — «Боты» остаётся
  «готово» (иначе мастер просил бы пересборку: `kb\*.json` — входы записи, `09_build_record.ps1`); (6) Python 3.0–3.9 в PATH при отдельном запуске
  шага 27 — **отказ**, ставит рядом только с ключом `-BesideOld` (иначе `python` у человека сменится и в чужих проектах).
- 2026-12-10 — слияние свежего `dev` и доработки шага 24 (квиз владельца копии 10.12, повод — «dev убежала далеко вперёд» и ревью
  шага 24 Claude коллеги: 10 находок, критичных 0): (1) `dev` (PR #14–#21) влит в `feature/return-to-older-branch` и в рабочую ветку,
  коммиты слияния локально, push — отдельным «да»; журналы — обе стороны, записи `dev` первыми; (2) новый файл мира `route_disputed.json`
  (Core 07.12) — к «дорогам» шага 23 (копируется и возвращается вместе с `learned_routes` / `route_problems`), `route_disputed.json.bad` —
  к производному (копия как улика, не возвращается); (3) все 10 находок — сейчас, в ветке клона, у каждой проверка харнессом с порчей;
  (4) охранник: сбой внутри проверки — отказ (раньше — `exit 1`, клиент пропускал действие); охранник, который не запустился, —
  `"onFailure": "block"` у его хука (по документации Claude Code — поле обработчика, v2.1.295+; поведение старых версий с незнакомым
  полем в документации не описано). Причина: слой правил ставится автору — дыра «упал = разрешено» обесценивает охранник.
- 2026-12-10 (вечер) — Русский чат в клиенте (квизы 10.12: объём — «только чат и кириллица», тексты игры — «пока без перевода»; сеть — «качай, но
  учитывай безопасность»; архив русификатора с троянами — «подсмотреть решение, не занося вредоносное»). Причина: `NCEditBox::OnChar` (`nwindow.dll`)
  пускает коды только `0x20..0x81`, выше — лишь при корейской/тайской раскладке; символы в UI — UTF-16 (`п` = 0x43F). Решение = дифф рабочего патча
  (ровно 4 байта): `cmp ebx,0x81 → cmp ebx,0xFFFFFFFF` (смещение 0x18FCB) + `[English]` → `L2Font-r.SmallFont-r` / `SmallFont-r.gly` + текстура
  `l2font-r.utx`. Шаг 26 переписан (DLL+ini+глифы, откат, -Check); раздача — `client_ru_patch\` (вне git); транслит ботов — `life.ini`
  `ChatTranslitToLatin = False` (ждёт `setup\09`); озвучка не менялась (текст до транслита). Чужие exe/dll не заносились (их `Core.dll` упакован
  протектором — вероятный троян). `Language=7` в Localization.ini — GPF (таблица языков 0–6, не трогать). Поле логина — латиница намеренно.
  ADR-0043; ARCHITECTURE 18zzm. В игре НЕ ПРОВЕРЕНО.
- 2026-12-10 — Шаг 25 не должен зависеть от чужих серверов (квиз 10.12, поздний вечер: «выпуск в нашем репо» / «всё, что качает шаг» / «наш адрес, потом авторский»):
  все 7 файлов — в выпуске voice-assets-1 репозитория проекта, шаг качает оттуда, запасной — пришпиленный адрес автора; чужой SHA-256 = источник пропущен; сверяются
  и архивы, и конфиги голосов; модель whisper на запасном адресе пришпилена к коммиту 5359861c (долг ADR-0041 закрыт). Выпуск не менять — новый набор = voice-assets-2.
  Лицензии: ruslan CC BY-NC-SA 4.0, irina — «Unknown» в карточке автора. Проверено настоящими запусками на временном корне; у игрока — НЕ ПРОВЕРЕНО. ADR-0042.
- 2026-12-10 — Шаг 25 (голоса) падал у всех игроков по SHA-256 Руслана: rhasspy заменили файл в main piper-voices (квиз 10.12 вечер) — закачка голосов пришпилена
  к коммиту 375a0fe (тег v1.0.0, там проверенный файл 72A5F88E…, сверено LFS-указателем — один сетевой запрос одобрен владельцем); эталонные хэши не менялись;
  игрокам до PR — hotfix\25_voice_hotfix.bat (вне git: положить в setup\ и запустить). ADR-0041. Долг: ggml-small.bin whisper так же качается из main.
- 2026-12-10 — Фиксы по жалобам игроков и клан-испытание (квиз 10.12 день, 3 раунда). (1) Релиз dev→stage→main отложен («не уверен, что они на main») — фиксы идут в dev.
  (2) Проклятые мечи: меч с земли поднимает только бот 21+, охотник волны — тоже 21+ — причина: ядро (PlayableAI) не даёт кастовать по держателю ≤ 20 ур. и бить его
  игрокам ≤ 20 ур. — держатель-бот 10 ур. был «неуязвим», а охотники ≤ 20 молча стояли (их атаку ядро режет без лога). (3) Держатель спрятался в мирной зоне: охотники
  5 мин ходят вокруг случайными точками (не строем), привселюдно провоцируют (общий чат, раз в 30–80 с на бота, пул 20–30 фраз), через 5 мин называют трусом и уходят;
  вышел из зоны — волна объявляется немедленно. (4) Рифт: проверка «бот в Разломе» поднята выше боя в тике, в Разломе бой бросается — причина: комнаты респаунят
  агрессивных мобов, дерущийся бот до выхода не доходил никогда (0 строк RIFT за 08–10.12 при жалобах «стоят в Рифте»). (5) Кач: ориентир пати — старший член (не лидер),
  штрафы вниз (шмот худшего и пр.) остаются; целевая медиана зоны = уровень+2 (была +1); в зоне предпочитаются цели не ниже своего уровня; правило для пати и одиночек;
  РБ — по старым правилам. (6) Спутники: веер за спиной хозяина на 2–4 шага (60–100 ед.), свой слот у каждого, бег/шаг как у хозяина, без переназначения точки каждый
  тик (старый баг «рывки как с пингом»). (7) Клан-испытание для живого игрока: 30 убийств варовцев целевого клана (любые, включая ПК, повторы одной жертвы без
  ограничений) ИЛИ дуэль с клан-лидером (КЛ по запросу бросает дела → Аден к телепорту, ждёт ≤ 10 мин → «Готов?» → телепорт обоих в центр Колизея → игрок кидает
  обычную дуэль, КЛ принимает всегда → победа = клан-приглашение сразу; поражение — «Хорошая попытка…», КЛ улетает). Право бессрочно, в clans.json; пользоваться —
  словами лидеру/офицеру или через доску (вкладка Clans, там же прогресс N/30); отказ только если нет мест. Приглашения в клан/пати от бота — глобальные (ядро
  дистанцию клан-инвайта не проверяет — RequestJoinPledge, проверено); дистанция трейда ×2 (ядро TradeRequest 150 → крючок-«розетка» H19). Координаты из датапака:
  центр Колизея — респауны `mapregion/colosseum.xml` (147232–147696 × 46352–47051, z −3350), «у телепорта Адена» — 146705, 25840, −2000 (travel.json).
- 2026-12-10 — Спутники, правки по второму запуску (квиз 10.12 ночь + уточнение; ADR-0039; ARCHITECTURE 18zzk). Приказ силы с глагола разбирает код, исполняет
  тот же `powerStep` — причина: локальная 4B плана не даёт, облако выключено; три замка остаются одним путём. Имена существ — словарь корней и согласные по всем NPC
  базы знаний — причина: перевод моделью ненадёжен, словарь проверяется харнессом. Зов — сразу прыжок к хозяину, точка от его места в момент прыжка, запреты и
  перед прыжком — причина: устаревшая точка и была «сваливает». Голос — режим задаёт кнопка (колёсико — общий чат, «+» — личка) — причина: имя на слух
  ненадёжно («Валар» → Valor46). Массовый удар «оживлённых» — цели собирает код, только чужие, применяет ядро (`Skill#activateSkill`); обычный каст по
  площади не используется — причина: от NPC он бьёт игроков и ботов, а мобов не задевает; `MASS` — только слово хозяина самому «оживлённому». По ревью без
  квиза: быстрый «бей» не берёт игроков и ботов (PvP — решение модели), осадные постройки и стража замков не призываются, корень быстрого приказа — целое слово.
- 2026-12-10 — Спутники, этап 3: характеры, болтовня, действия и умения «оживлённых», воплощения эпиков, транслит, правки зова и голоса (квиз 09.12 ночь, 2 раунда;
  ADR-0038; ARCHITECTURE 18zzj). Эпик приходит двойником-`Monster` оверлея с `displayId` — причина: состояние настоящего `GrandBoss` живёт в базе и скриптах, а
  двойник его не касается и крючка не требует. Действие «оживлённого» выбирает модель из закрытого списка, исполняет тот же код, что и команду словом — причина:
  «любая просьба ± доступна» без новых путей в обход проверок сторон. Отказ эпика (треть) решает код до запроса модели — причина: модель не должна решать, что
  исполнять. Умения — свой выбор вместо родной мысли `AttackableAI` — причина: она сама перевыбирает цель из агр-листа и ударила бы своих; массовые не применяются.
  Транслит переводится только для промпта, код разбирает исходную строку — причина: кодовые фразы и право на силы нельзя ставить в зависимость от догадки перевода.
  Нрав не сохраняется и на послушание не влияет — причина: формат `companion.json` не меняется, «характер» остаётся словами. Болтовня — один запрос на весь обмен,
  локальная модель — причина: полоса чата одна, реплика игрока важнее. По ревью без квиза: настоящий `GrandBoss` «оживлённому» не цель (правило «силами не
  убиваются»); `//aibot reload` перечитывает нравы, карту двойников и каталог сил.
- 2026-12-09 — Спутники, этап 2: голос, облачная модель, силы рассказчика, «оживлённые» NPC, свидетели, страница «ИИ и спутники» (квиз 09.12 вечер, 3 раунда;
  ADR-0037; ARCHITECTURE 18zzi). Семьи файлов с фасадом (`AiCompanion.*`, `AiCloud.*`, `AiPuppet.*`) — причина: старые файлы выше лимита строк и получают только
  строки-делегаты. Силы — действие плана `POWER` за тремя замками (грамматика, отдельный блок промпта, повтор проверки на исполнении), каталог — данные
  `kb\powers.json` — причина: «почти что угодно» должно расширяться без кода, а запреты — оставаться в коде. Режим сил не переживает перезапуск — причина: действия
  ГМа по случайному слову после рестарта. Облако — прямые HTTP-запросы JDK, только реплика хозяина служащему спутнику, ключ вне проекта под DPAPI — причина: сборка
  сервера не меняется, секрет не попадает в git и логи. «Оживлённые» — свой ИИ-наследник `AttackableAI` / `CreatureAI` вместо крючка — причина: правило «новых
  крючков ради фич не делать». Эпик-боссы спутниками не становятся, силами не призываются и не убиваются (отклонение от «любого босса» из квиза) — причина: их
  состояние пишется в базу. По ревью сужено без квиза (владелец может ослабить): `gm` не пропускает команды с записью в файлы сервера / базу мира и запуском
  скриптов; «убей» не даёт исполнителю опыта и добычи; приказ через спутницу не открывает получателю силы; «оживлённый» не бьёт живых игроков и своих.
- 2026-12-09 — Спутник игрока Claude, этап 1 (квиз 09.12, 3 раунда; ADR-0036; раздел «Спутник игрока Claude»). Все отличия от рядового бота — за одним признаком
  `AiCompanion.serving` и именованными врезками — причина: «свободна = рядовой бот без единого отличия» должно проверяться, а не обещаться. Уровень и профессии —
  единственное исключение из «никаких выдач», только для неё на службе; шмот она просит у игрока — причина: спутник 1 уровня игроку бесполезен, а даровой шмот ломает
  экономику. На зов издалека — прыжок в скрытую точку с дорогой, а не к игроку — причина: «чтобы он не увидел этот чит». Призвание — Temple Knight (20), не Eva's
  Templar (99) — причина: роль бота берётся из `AiCareer.ROLE_BY_CLASS`, где есть только 2-е профессии. Слив под лимиты на службе оставлен — причина: другие боты её
  не выбирают, просит только живой игрок в пати / личке. Крючков ядра нет.
- 2026-12-08 — Core 08.12 (шмот по классам и агр-скиллы; квиз 08.12). Вход — таблица владельца `kb\tools\class_gear_table.txt` (31 класс 2-й / 3-й профы, базовые
  и 1-е профы, бижутерия, эпик, СА, LS). Слова владельца: приоритеты брони и оружия + СА — по таблице, по убыванию; «чтобы все в одинаковом не бегали» — часть ботов
  берёт альтернативные сеты; нейронка выбирает снаряжение по характеру; сеты не ломать («нет полного сета получше — носит тот, что хуже»; вещь в слот вне сета — можно,
  пример: шлем Full Plate при полном Karmian); не мешать типы брони одного семейства (Blue Wolf Robe + heavy / light части — нельзя). Квиз: (1) **доля альтернатив** —
  «около 30 %», выбор закреплён за ботом и переживает рестарт; (2) **нейронка** — «выбирает из списка кода» (2–4 допустимых варианта при переходе на грейд; нет ответа
  или ответ вне списка — код по чертам характера); (3) **агр по игрокам** — «волну оставить, но по тем же правилам»: агр действует на мобов и РБ, на игрока — только
  флагнутого (фиолетовый / красный), врага по взаимному клан-вару (даже белого), соперника в дуэли / на Олимпиаде; никогда — сопартийцы, сокланы, союзники, белые;
  соседи цели в 500 проходят то же правило; (4) **ветка** — новая от `dev`, один PR, убедиться, что `dev` после слияния не ломается. Без вопроса (число агента): надетая
  «солянка» переодевается по новым правилам сразу после сборки. Второй заход квиза (допущения архитектора): (5) **«чужая» вещь** — владелец: «перчатки / ботинки /
  штаны (низ, если не составной армор) / шлем запрещены, если они входят только в сеты другого типа брони, а у того же семейства есть вариант своего типа; касается
  всех сетов и классов. Общие части (шлем Blue Wolf, шлем Full Plate при Karmian) и вещи вне сетов — можно»; (6) **волна агра** — только от законной цели: цель
  правило не прошла — нет ни её агра, ни волны; (7) **черты** — шанс альтернативы = 30 % × (0,5 + любопытство), в среднем 30 %. Архитектор: агр — заменой трёх
  скриптов эффектов оверлеем датапака + общий `AggroRule` (крючка ядра нет); шмот — новые разделы `kb\class_gear.json`, логика `AiOutfit` / `AiOutfitFit`, выбор
  бота — в карте `career` его памяти (нового файла состояния нет). Допущения агента без вопроса: дуэль / Олимпиада первой проверкой (агр действует и на соклана —
  как в ядре), мирная зона — нет, односторонний вар — нет; модель спрашивается один раз на грейд, до первой купленной части выбора.
- 2026-12-07 — Core 07.12b (жалобы игроков, квиз 07.12 — 3 захода; ADR-0033). (1) **Социальный агр мобов** (Dragon Bearer не всегда агрятся на далёкого) — «оставь как
  есть», вместо этого суммонеры. (2) **Мана** — не бьют с руки «все мистики и орки (кроме Олимпиады — там правило не должно работать)»; садятся при 15 %, встают на
  случайных 50–70 %; банки маны — «по расходу, как прочие расходники, но тратить на охоте мало, чаще регенить самим»; «EE могут помогать сопартийцам регеном маны,
  особенно магам или хилеру на РБ». (3) **Рейты** — «пет такой же, как основной рейт, групповой тоже; множители в батнике поменяй на рейты: ×3 соло и ×5 в пати — это
  именно 3 и 5, а не умножать». (4) **Петля SoE / unstuck** — «только петля» (причина «8 минут без опыта» — позже). (5) **Квест 344** — «временно закроем для ботов,
  потом будем квесты прорабатывать отдельно». (6) **Профессии** — 2-я и 3-я вдвое дешевле «всем». (7) **Суммонеры** — должны вызывать и сильных саммонов, продавать баф
  саммона, покупать баф себе (магический) и саммону (по типу), бафы кошки и коня — 2 часа, петовские заряды — по типу саммона; нет кристаллов — «саммон попроще,
  кристаллы докупить»; какой саммон — «боец, баффер — только для бафа». Причина каждого решения — слова владельца в квизе.
- 2026-12-07 — Core 07.12 (квиз 07.12, 3 захода; повод — разбор прогона коллеги 06–07.12 и NPE `CursedWeapon` у владельца). (1) **Дедлок ядра** — «крючок H18 +
  авторестарт»: `switchAI` региона вне его замка, `RestartOnDeadlock = True` страховкой. (2) **HP-банки 20–39** — «лучшая из тех, что тут продают», запас — все HP-банки
  вместе; владелец: до 20 ур. хватает малых (так и есть). (3) **Нет продавца в городе** — владелец: «у сервака прописано, кто что продаёт, с ценами — не вижу проблемы
  полететь к нужному торговцу»; расходник скилла покупается только когда скилл есть (проверено: так и было). Страховка от петли — 2 ч без своей поездки за некупленным
  (число агента). (4) **Обмен расходниками** — владелец: «может поделиться один разок процентов 10–30 от своего текущего запаса рандомно»; «один разок» = пауза 30 мин
  (число агента). (5) **Мусор дорог** — владелец: скрипта чистки не надо; записи писать отдельно как спорные, боты их не учитывают, только подтверждённые; разбор
  (подтвердить / удалить все, по одной, несколько) — в редакторе карты в браузере. Критерий спорной — «больной мир»: дедлок потоков JVM, либо за 5 мин застыли ≥ 20 % ботов
  и ≥ 10, либо сервер выключается; в здоровом мире записи сразу настоящие. (6) **`MaxFiles = 40`** по умолчанию. (7) **Баланс** (3-я профа, доля расходников) — отложить до
  чистого прогона. Без квиза (ошибки кода): H16a — вспышка меча на параметре `player`; NPE отладочной строки `AiBuffs.shop`; без релогина при выключении. Архитектор: H18 —
  весь `switchAI` из пула (а не один телепорт: порядок шагов ядра по мобу сохраняется), спорные — отдельный файл `route_disputed.json` (старые сборки его не видят). Ревью:
  переключения региона — по очереди и по состоянию на момент выполнения; пауза за некупленной банкой — на всю линию HP; флаг выключения — по режиму отсчёта ядра. ADR-0032.
- 2026-12-06 — Core 06.12c (квиз 06.12, 2 раунда; повод — 4 пункта владельца и подписчиков). (1) **Разлом между мирами** — «не пускать + выводить»: боты не входят
  (ни одна кнопка входа в окне NPC, ни разговор с NPC Разлома), а попавший внутрь выходит сам; **ограничение временное** — снять, когда будем делать Разлом
  (владелец: «пропиши, что надо будет это ограничение убрать, — напомни»; «Следующая сессия»). (2) **Бижа — «грейд по средствам»**: ячейки бижи входят в цель крафта
  наравне с бронёй и оружием; грейд не выше грейда уровня; ступень вниз, пока набор стоит больше, чем адена + банк + 10 ч дохода; пол — B («76+, денег мало — и B, и A уже
  хорошо»); эпик — мечта: носить, купить на Рынке по средствам, но не цель крафта. (3) **Шмот по классам — две задачи**: сейчас черновик таблицы «класс → грейд → оружие + СА,
  сеты, бижа; главное и замены» по гайдам из сети («Интернет + сверка со мной»: в запросах только имена классов и предметов) со сверкой с датапаком — на правку владельцу
  до кода; следующая задача — логика одевания по утверждённой таблице; вещи вне гайда — «обсудим во второй задаче»; олимпиаду не смотреть. (4) **Ресурсы — цепочка до
  базовых**: бот понимает, из чего делаются промежуточные (кости → CBP, VoP), сырьё под свой план **держит в нужном количестве** (на Рынок — только излишек: «пусть чутка
  меньше продают ресурсов»), перерабатывает у Грента в походе, промежуточное с Рынка — только если дешевле листьев с комиссией; крафтят обильнее. Причина: боты
  бегали по Разлому без цели; бижа и ресурсы не входили в цель крафта; оценка шмота по одной М.Атк / П.Защ давала «посох с Mana Up» вместо Хомы с Acumen.
- 2026-12-06 — Core 06.12b (квиз 06.12b по ревью диффа перед PR): исправить до PR все четыре группы — порядок денег казны на осаде, донор расходников только рядом
  (≤ 150), пустая ячейка ГМ-шопа (в генераторе), мелочи текста; PR — обычный (не черновик), в описании «в игре не проверено»; один ADR на Core 05.12 + 06.12 (ADR-0030).
  Остальные замечания ревью — задачи в «Core 06.12b». Причина: ошибки денег и молчаливый уход в город ломают то, ради чего делались 05.12 / 06.12.
- 2026-12-06 — Core 06.12 (вопросы владельца 06.12 по Core 05.12 + квиз 06.12; владелец: «не принимай решения от себя — советуйся»): (1) **Благословенные свитки на
  осаду — не брать вовсе**: перед осадой только обычные 20–25, как перед РБ; Blessed — только свои, если есть (было: до 50 покупкой по 400 000, до 05.12 — даром).
  (2) **Расход считается только за часы боя** — «время считается, только пока бот охотится или в бою; квест, город, дорога и АФК не разбавляют, как и моменты, пока
  он где-то застрял или тупит, стоит на месте без сражения больше двух минут». (3) **Реагенты до первого замера**: «Spirit Ore, Soul Ore и Energy Stone надо
  нормально, тоже минимум 500 стараться покупать, лучше больше, когда есть возможность, но не переусердствовать»; вода — «очень дорогая, от нескольких штук до пары
  десятков в зависимости от рейтов и финансов — сам смотри». (4) **Воскрешение — бронь на тело**: первый начавший (или живой игрок, который ресает) бронирует тело,
  остальные не трогают; сорвался каст — бронь снимается; умение раньше свитка, хил раньше, ближний раньше; несколько тел — каждый своё; Mass Resurrection бронирует все
  рядом. Причина (4): «группа толпой ресает одного — бред». Найдено при разборе (мои ошибки 05.12, исправлены без отдельного решения — баги): оценка бафов без отката
  (Salvation 12 воды в час вместо 2), призывы считались атакой (Mass Summon Cubic ~2 300 кристаллов D в час), окно без предмета давало расход 0 — реагент больше не
  покупался. Сделано — «Core 06.12» ниже, ARCHITECTURE 18zzb.
- 2026-12-05 — Core 05.12 (квиз владельца 05.12, 3 раунда; повод — «научить некров покупать кости», ответ: навыками ИИ так не сделать — условия, класс, повторение):
  (1) «Убери скидки в ГМ-шопе все и бесплатности. Всё платно» — **всё, включая бот-скидки**: заряды, стрелы, заряды петов, кристаллы, руда (была 1 адена), банки GHP / CP,
  Gemstone C, свитки на осаду — по справочной цене; шмот NG–C в ГМ-шопе — по справочной (было ½); профы ботам — 1-я / 2-я как игрокам (50 000 / 500 000), 3-я — 50 000 000
  (у игроков 1 000 000 000 = «только квестами Saga», которые боты не умеют); комиссия крафтеров Гирана ботам 100 %. (2) «Покупают на рынке и, если есть, в ГМ-шопе за деньги»;
  ГМ-шоп — **один прайс для всех** (игроку те же расходники по справочной). (3) Закупка **рационально, не по толщине кошелька**: до 50 % денег сумки, но не больше нужды
  («есть 50 миллионов на x1 — не спускать 25 на расходники»); числа владельца по костям некра: x1–10 — 500–1 500 на выход, пополнять при < 50; x25–100 — 2–3 тыс., при < 300;
  выше x100 — ~5 тыс., при < 500. (4) **Кто решает — код + точка для модели**: закупка — арифметика, код считает для 2 000 ботов без видеокарты; решение оформлено как «меню
  + выбор кода», модель подключится к нему позже (задача «Директор ИИ»). (5) **Расчёт — авто по доходу и расходу** бота: запас 2–12 ч своего замеренного расхода (чем
  дешевле относительно дохода — тем больше), отдельный поход — ниже 1/8 запаса (не меньше 10 мин), заодно — ниже трети. (6) **Не уходит в город**: РБ и сбор на него,
  ведёт / помогает игроку, Рифт, Фестиваль, ивенты; перед ними — закупиться (за 5–10 мин, на сборе РБ — до «готов»). (7) **В пати**: просит у пати и клана продать по
  справочной или подарить; никто — пишет в пати, уходит по SoE, когда пати не в серьёзной опасности, закупается и возвращается как можно скорее. Причина: бесплатное
  ломало экономику (нет смысла торговать расходниками, у некров не было костей вообще); числа — по замеру java1.log 03.12–04.12 (~150 ботов): соски D / C ~1 350 / ч,
  BSpS ~800 / ч, стрелы ~6 000 / ч, заряды пета ~1 000 / ч, кристаллы D ~85 / ч, C ~40 / ч; свободный доход медиана ~63 тыс. / ч (x25). Сделано — «Core 05.12» ниже,
  ARCHITECTURE 18zza.
- 2026-12-05 — Core 04.12c (квиз владельца 05.12; повод — проверка PR коллегой 04.12: после сборки `dev` переход на `main` / `stage` ломает сборку ядра — первый H17
  звал `AiBotManager.autoPlayTarget`, которого в модуле старых веток нет, а шаг 09 крючки только добавляет, долг #17): (1) «Крючок через „розетку“ ядра»: поле
  `AutoPlayTaskManager.AIBOTS_TARGET` (H17a) и вызов, если оно задано (H17b); модуль вставляет себя при старте рефлексией; первый H17 шаг 09 вынимает сам;
  (2) «Только через розетку»: новый крючок не называет классы модуля — правило CLAUDE.md 4.5, H1–H16 не трогаем; общий фикс долга #17 — отдельной задачей
  (слова владельца: «+ записать отдельной задачей сделать общий фикс потом»); (3) PR Core 04.12b уже влит в `dev` — фикс новой веткой от свежего `dev`.
- 2026-12-05 — слой правил для Claude Code автору (квизы владельца копии 05.12; «подготовь клон наших правил работы в слое так чтобы коллега смог их
  применить себе на связке вскод+ты», «он будет переходить на взрослую среду»): клон — коммитом в общий репо, сборкой скриптом слоя владельца копии
  (генератор в репо не идёт), веткой в основном репо (тем же днём квизом — в `feature/return-to-older-branch`:
  одна ветка и один PR в `dev` вместе с возвратом); сверх ядра слоя — снимок грабель, литания с ADR-0001 / 0005 слоя,
  договорённости «ADR + CHANGELOG», «не выходить за папку проекта», «механики как на офсервере». Синхронизация («нужен ещё будет механизм
  синхронизации правил»): в обе стороны; сигнал — хук старта у обеих сторон (без сети, по хэшам); правки автора — файлами (`setup\24_litany.bat
  -Propose` → `setup\litany\proposals\`, коммит и PR); правленое автором при обновлении сливается трёхсторонне (`git merge-file`, база — копия прошлой
  установки). Причина: в чате Claude Desktop папку `.claude` никто не читает, а правило, которое не грузится само, не работает. Сделано —
  «Слой правил для Claude Code» ниже, ADR-0029.
- 2026-12-05 — настройки сервера в мастере (квиз; владелец: «а мы можем вынести настройки цен на телепорты рейты на опыт адену и
  прочие базовые настройки в визард?»; лаунчер целиком у владельца копии — параллельного интерфейса настроек у автора нет):
  (1) окно «Настройки» в мастере сейчас — поля с текущими значениями, сохранение с копией файлов; чтение и запись — отдельным
  неинтерактивным шагом `setup\NN_*`, его потом зовёт и лаунчер (план Ф4); (2) первая версия — рейты опыта и SP, адена и дроп (дроп,
  спойл, РБ, квестовые предметы, манор), цены профессий игрока и бота (`life.ini`); рейты лаборатории крафта остаются в шаге 16;
  (3) цены телепортов — второй версией (в первую не отмечены), три режима: «как на офсервере» (цены датапака), «города бесплатно,
  остальное N» (сейчас N = 1000), «множитель к ценам офсервера»; файлы телепортистов пересобирает шаг на ПК (генератор
  `kb\tools\teleport_fees.py` переписать на PowerShell), без нового крючка; (4) новая установка ставит значения проекта, как сейчас
  (опыт x25, адена x25 — экономика ботов на них настроена), в окне — наборы «как на офсервере» (числа Mobius «retail-like», с
  настоящим офсервером не сверены) и «как в проекте», каждое поле правится руками. Порядок — после фикса ADR-0027 в этой же ветке.
- 2026-12-05 — установка у тестера, квиз по второму ревью (ADR-0027; ответы — рекомендованные): (1) очистка «файлы старше часа»
  удаляла рабочий файл шага, который ждёт ответа человека дольше часа (02 — `l2tables.sql` до вопроса REIMPORT, 05 — файл l2bot до
  вопроса имени), если в другом окне запустить 02 / 02a / 05 — **своя подпапка на запуск** `setup\tmp\<шаг>_<PID>`; очистка удаляет
  только папки завершившихся процессов (номер сверяется со временем старта процесса; нет доступа к процессу — считать живым), файл
  из закрытого окна уходит при следующем запуске сразу; (2) зависший клиент на `--version` шаг 19 гасит **без `/T`** — только сам
  процесс (у `mysql.exe` / `mariadb.exe` потомков нет), харнесс — на поддельном exe-клиенте; `taskkill /T` в мастере, `00_version` и
  `23_update_tree` — долгом литании; (3) тексты: клиент с неизвестной версией без utf8mb4 при годном сервере в списке — шаги 02 и 05
  называют годный (а не «поставьте MariaDB 12»), 02a при годной MariaDB без службы Windows — «нет годного сервера со службой»; мастер
  пишет «найденные слишком старые» только когда старые — все найденные.
- 2026-12-05 — установка у тестера, квиз по третьему ревью (ADR-0027; ответ — рекомендованный): подпапка запуска с паролем могла
  застрять, если номер завершившегося процесса достался службе Windows (время старта не читается — «жив») — **живым считается только
  `powershell.exe` с этим номером** (имя читается у любого процесса), под номером служба или другая программа — подпапка удаляется.
  Без квиза (ошибки): 02 с `-MariaDbDir` читает список серверов для текста стопа, как 05; путь `-MariaDbDir` в 05 сравнивается
  полным; порчи к ветке «время не читается» и к заголовку текста 02a; имена переменных в `19` без совпадений по регистру.
- 2026-12-04 — установка у тестера, квиз по ревью (ADR-0027; ответы — рекомендованные): (1) остатки `setup\tmp` после закрытого
  посреди работы окна (файл с паролем root / l2bot) — шаги 02, 02a, 05 при запуске удаляют там файлы старше часа (свежие не трогают —
  может работать другой шаг), шаг 23 не считает `setup\tmp` остатками установки и не переносит в `backup\` (как `setup\logs`);
  (2) шаг 02a на старом сервере (без utf8mb4, у MySQL 5.1 нет и `ALTER USER`) — отказ до остановки службы, ничего не трогая;
  список помечает старые, как шаг 02; (3) тексты: на ПК только старые серверы — шаг 02 номер не спрашивает и сразу
  останавливается с советом, мастер вместо «MariaDB не найдена» пишет «подходящей нет: найденные слишком старые»; старый выбран
  номером при наличии подходящего — текст называет подходящий («запустите снова и нажмите Enter: будет выбрана …»). Без квиза
  (ошибки, выбора нет): `-LiteralPath` у командлетов временных файлов (скобки `[` `]` в пути проекта), шаг 05 распознаёт ошибку
  utf8mb4, у каждой новой проверки харнесса — порча.
- 2026-12-04 — установка у тестера (квиз по логам `02_database` тестера 04.12): (1) временная папка Windows пришла коротким путём
  `C:\Users\C3E0~1\…` (папка профиля `ЗС`), шаг 02 упал «An object at the specified path C:\Users\C3E0~1 does not exist» (с `TEMP=C:\L2Temp`
  прошёл; на этом ПК не воспроизвелось) — временные файлы шагов **02, 02a, 05** — в своей папке `setup\tmp\` внутри проекта (в git не идёт);
  мастер, номер версии и движок 23 временную папку берут только рабочим каталогом git (файлов не пишут, git должен стоять вне репо) — не
  меняются; (2) старый MySQL (у тестера 5.1, нет `utf8mb4`, нужен 5.5+) — шаг 19 его не рекомендует и пишет «слишком старый, поставьте
  MariaDB 12», шаг 02 на таком сервере останавливается до вопроса о пароле, а на ошибке `Character set 'utf8mb4' is not a compiled
  character set` пишет «сервер слишком старый» и не спрашивает пароль снова (было — трижды «Root login failed»). Ответы — рекомендованные.
- 2026-12-04 — лаунчер, вопросы 1, 4–10 раздела 13 плана фундамента (квиз 04.12; `launcher\docs\LAUNCHER_FOUNDATION_PLAN.md`
  0.2): 1 — одно «да» на первую загрузку пакетов прототипа, lock-файлы в репо; 4 — тексты дизайн-пакета в `launcher\design\`,
  картинки с логотипом — у владельца; 5 — «Укажите папку клиента»; 6 — «Интеллект» без профилей (профили — после E7); 7 — ветка
  «Да»: папка прошлой установки (`Database.ini` лаунчер берёт сам), запасной путь — root; 8 — без «Остановить сейчас», с живым
  игроком всегда 30 с; 9 — `unmanaged`: показать и объяснить; 10 — копия мира раз в сутки перед запуском, 7 последних. Открыты
  2, 3, 11 (с автором). Rust владелец поставил 04.12; Build Tools 2019, SDK 10.0.19041, WebView2 — были, пробная сборка прошла.
- 2026-12-04 — готовый мир биографий ботов (предложение из чата проекта 04.12: заранее сгенерировать биографии, опция «готовый мир /
  свой») — в бэклог Б4 `launcher\docs\LAUNCHER_FOUNDATION_PLAN.md` (владелец: «давай всё это в бэклог. всё равно у нас не готова база
  под это»): ждёт номеров формата файлов (ADR-0022, этапы 1 ADR-0025); там же разбор по коду, камни и обходы, быстрый вариант
  (биографии на 4B строкой `ChatLaneJobs`) — тоже не решён.
- 2026-12-04 — мастер со старым кодом после смены своих файлов (квиз: «Закройте и откройте мастер»; найдено при разборе проверки
  возврата: мастер грузит код один раз, после перехода шагом 23 на ветку без возврата открытое окно предлагает «Вернуть данные
  ботов из копии» и галочку копии, а шаг 23 целевой ветки `-RestoreWorld` / `-WorldCopy` не знает — ошибка PowerShell): отпечаток
  файлов мастера при запуске; сменились — кнопки шагов скрыты, первой строкой каждого шага — открыть мастер заново; до PR, с харнессом.
- 2026-12-04 — проверка возврата на старую ветку (ADR-0021): клоном ветки, не из ZIP (квиз: «Клон ветки в тестовой папке»; мастер
  переключает только `main` / `stage` / `dev`, установка из ZIP окна «более старая версия» не покажет — нет коммита). Владелец
  проверяет дома (git-копия `dev`, сделанная мастером из ZIP): ветка открывается одной командой `git switch`, инструкция — в пункте
  возврата «Следующей сессии» (квиз: «В STATUS ветки, читать на GitHub»); commit и push ветки — спросить перед ними (квиз).
- 2026-12-04 — откатыватель: сначала проверка возврата (квиз: «Сначала проверка возврата»); темы 3а (порядок этапов: учёт мира
  и терпимые читатели раньше показа номера) и 3б (вопросы ADR-0022 с коллегой) — после неё.
- 2026-12-04 — Core 04.12b (квиз владельца 04.12 22:0x; повод — вылет клиента у пользователя проекта, «выбило крит, когда рядом с ним Акаманахи подняли»,
  и «боты держат на себе пачку мобов, те их лупашат, а они идут бить следующего»): (1) вылет — «Обычная вспышка уровня»: при подъёме проклятого меча ядро шлёт
  SocialAction 15 (левел-ап) вместо 17, оба меча, аура на мече остаётся (крючок H16); (2) порядок — «Цель лидера, если она из бьющих»: лидер (и одиночка) берёт
  из бьющих того, у кого меньше всего HP, группа бьёт его вместе; член группы бьёт своего, только если цель лидера — не из бьющих (тогда: на себе, свой пет,
  хил / маг, остальные, их петы; меньше HP); пока жив хоть один бьющий бота, его пета, сопартийца рядом или пета сопартийца — новых мобов не брать и к ним не
  идти (крючок H17 в автоплее ядра); (3) хилы и бафферы группы ботов — «Нет, как сейчас»: бьют только тех, кто бьёт их самих; (4) недостижимый — «30 с без урона —
  на 2 мин»: цель, у которой за 30 с не убавилось HP, 2 минуты не считается. Причина п. 2: тик бота — 3 с, автоплей ядра — 700 мс и после убийства берёт
  ближайшего моба (член пати — цель лидера), поэтому выбор цели должен быть в автоплее. Сделано — «Core 04.12b» ниже, ARCHITECTURE 7 (H16, H17), 18zz.
- 2026-12-04 — закрыть этап 0а отдельным PR документов сейчас (квиз; владелец: «продолжаем этап 0а»): его слияние в тот же день по UTC
  даёт `2026.12.04.2` — проверка «второго вливания за день» на настоящем GitHub; лишний номер здесь нужен. Меняет ответ «отметка — со
  следующим PR». Этап 0б — после вливания возврата на старую ветку, как в ADR-0025 (квиз: «только 0а»).
- 2026-12-04 — пакет версий в `dev` — PR #10 (квиз): ветка `feature/version-rules` от `0628f96` (поверх `dev` `2127538`), push в origin и
  форк, PR открыл Claude через `gh`, описание — памятка коллеге; влил владелец (`5115827`), ветка удалена в обоих репо. Действие `version`
  отработало: `5b34a6c version: 2026.12.04` от `github-actions[bot]`; ZIP `dev` с GitHub — все 461 текстовых файла с CRLF.
- 2026-12-04 — в `dev` только через PR, у обоих (квиз; владелец — коллеге: «как закончишь — слей всё своё в дев — я подтяну, актуализирую у
  себя и запушу и дальше через пр»; владелец: «пока что не пушим, а то всё поломаем»): пакет версий (один коммит поверх `dev` `2e3edb4`)
  ждёт, пока коллега вольёт свои правки; затем перенос на новый `dev`, харнессы заново, PR; памятка коллеге —
  описанием PR. С этого момента прямой push в `dev` не делает никто (договорённость; правило ветки — этап 1). Заменяет «до этапа 1 прямой push
  остаётся» записи ниже.
- 2026-12-04 — пропуск номера формата: отказ в слиянии (квиз; владелец: «то есть если Claude коллеги или ты забудешь поднять версию
  файла — GitHub это покажет и откажет в мерже?»): с этапа 1 в `dev` — только через PR, проверка форматов обязательна (красная — кнопка
  слияния не работает), прямой push в `dev` закрыт, служебный коммит номера — в обходе правила ветки; правило включает коллега (владелец
  репо); до этапа 1 прямой push остаётся. Обход для GitHub Actions — не проверено. ADR-0025 п. 3.
- 2026-12-04 — «всегда» и для номеров формата файлов (квиз; владелец: «то есть и версию проекта, и файлы тоже?»): номер формата и
  переводчик — решение того, кто меняет устройство файла (GitHub их не поднимет); пропуск ловит GitHub — слепок устройства каждого вида
  (ключи, типы) рядом с номером в репо, на каждый PR в `dev` сверка «устройство изменилось, номер нет» → красная проверка с именем вида;
  kb — по json в репо, файлы сервера — по слепку харнесса `format_test`. Делается в этапе 1 (после вопросов ADR-0022); сейчас — только
  требование (ADR-0025 п. 3, `CLAUDE.md` 8.6).
- 2026-12-04 — версии: номер поднимает GitHub (квиз; владелец: «надо сделать так, чтобы они применялись всегда»; коллега, со слов владельца,
  делает `git pull` / `git push` сам в PowerShell, его Claude git не запускает, PR вливает кнопкой на GitHub): действие
  `.github\workflows\version.yml` на каждый push в `dev` коммитит следующий номер (`tools\version_bump.ps1 -Push`, база — наибольший номер
  `dev` до push и сейчас, дата UTC); людям и агентам `VERSION` руками не трогать, push в `dev` отклонён — `git pull` и снова push; `-ForDev`
  и «вливающий поднимает помощником» отменены; файла `VERSION` в коммите нет — его создаст первый push. Пакет переделан до отправки в `dev`
  (коллега не выучит правило, которое завтра сменится). Заменяет решение «проверки на GitHub нет» второго квиза 04.12 и устройство помощника
  из записи «квиз по ревью этапа 0а» (теперь: база — наибольший номер `dev` до push и сейчас; «уже под подъёмом» — ничего не делать). ADR-0025.
- 2026-12-04 — доставка правил версий коллеге (квиз): в `dev` — только пакет версий и концов строк одним коммитом поверх `dev`, без новой
  ветки (`.gitattributes`, функции и помощник, действие GitHub, харнессы с исправлениями ADR-0023, ADR-0023 / 24 / 25, раздел 8 `CLAUDE.md`,
  строки журналов); возврат на старую ветку (ADR-0021) ждёт проверки чистой установкой и обновлением; памятка коллеге — текстом от владельца.
  Причина: правила нужны коллеге сейчас, ADR-0021 не проверен.
- 2026-12-04 — версии, квиз по ревью этапа 0а: помощник `version_bump` всегда ставит «следующий от `dev`» (повтор в тот же день — без
  изменений, на следующий день — новая дата, при конфликте `VERSION` — счёт заново; «already bumped» и `-Force` убраны), иначе номер мог уйти
  со старой датой или не подняться при конфликте; агент без терминала на ПК пользователя номер сам не считает — даёт пользователю команды
  помощника и `-ForDev` и ждёт вывода. Причина: ревью нашло, что раздел 8 `CLAUDE.md` неисполним в облачной среде автора. ADR-0025.
- 2026-12-04 — версии, второй квиз (по записке архитектора; владелец: «нужно эти правила донести до коллеги так, чтобы с его стороны Claude их
  применял постоянно»): доставка — раздел 8 `CLAUDE.md` + помощник `tools\version_bump.ps1` и харнесс `VersionTest` (`-ForDev` перед push),
  проверки на GitHub нет; учётный файл новее кода — копия в `archive\`, работа в своём формате, несовместимый — боты не стартуют с командой
  возврата, шаг 23 заранее предупреждает и предлагает вернуть учёт из копии ухода; `main` / `stage` — только через `dev`; все прочие файлы
  `data\aibots` — в реестр форматов, строчные списки и кэши — «формат заморожен, смена — новым именем», `keep_items.json` без поля номера;
  По умолчанию (не спрашивалось): смена значения по
  умолчанию настроек — по принципу ADR-0011, версия в логе сервера — штамп шага 09. ADR-0025.
- 2026-12-04 — концы строк и версии (квиз; владелец: «нам надо синхронизировать гитатрибуты и продумать механизм версифицирования
  проекта и файлов»): (1) `.gitattributes` — один файл в `dev`, на диске CRLF (`* text=auto eol=crlf`, бинарные — `binary`), в репо
  по-прежнему LF; слой берёт тот же файл (свой `eol=lf` убрать) — ZIP с GitHub тоже отдаёт CRLF (`.bat` с LF в ZIP — закрыто);
  (2) версия проекта — файл `VERSION` в корне, номер по дате (`2026.12.04`, второй за день — `2026.12.04.2`): мастер / лаунчер
  показывают, запись сборки хранит, шаг 23 сравнивает «новее / старее» и для ZIP; (3) номер поднимается при каждом вливании в
  `dev` (вливающий; проверка — при закрытии сессии), `stage` / `main` получают номер вместе с кодом; (4) номер формата файлов
  (ADR-0022) — сверх kb поведения и выученного в игре ещё учётные файлы мира (долги, кланы, Рынок, подарки, кузнецы, лаборатория),
  настройки (`life.ini`, `debug.ini`, `agent.ini`, `synonyms.txt`) и состояние установки (`server\setup_state`, метки шагов, память
  правок шага 10). Дизайн — записка архитектора (триггеры 2, 3, 4), затем ADR.
- 2026-12-04 — `keep_items.json` (Core 03.12, «дорогие» предметы вкладки карты) — часть мира «Настройки» шага 23: в копию идёт,
  из копии не возвращается (квиз 04.12; `WorldTest` падал 1 из 90). ADR-0021.
- 2026-12-04 — харнессы установки после слияния `dev` (квиз; владелец: «после того как проверишь — подтяни изменения в нашу временную
  ветку»): `dev` влить во временную ветку и в ней же поправить харнессы — `RulesKeepTest` ждёт 6 вызовов `Protect-L2Edit` (раздел 13
  шага 10 добавил два, оба по ADR-0011); `SetupFilesTest` — без привязки к CRLF: текст шагов 09 / 02 при чтении приводится к CRLF (в
  копии с `.ps1` в LF три порчи шага 02 не применялись). Причина: шаги исправны, устарели проверки. ADR-0023.
- 2026-12-04 — проклятое оружие, красные у стражи, бои за место раундами, вдогонку — пет, SoE под мобом, бег, квесты профы (квиз владельца 04.12, 5 раундов;
  по разбору прогона 03.12 → 04.12, проект `claude/run_2026-12-04.md`): (1) держатель Zariche / Akamanah «охотится рядом»: бьёт всех игроков (боты и живые) в 3 000,
  кроме пати, клана, альянса и друзей, никого нет — качается на мобах; за мечом идёт «часть сильных» — ~25 % подходящих (не слабее держателя на 5+ уровней) по
  характеру (смелость, агрессия, жадность), своими пати, бьются 15–30 мин (случайно), потом расходятся; меч на земле поднимает «любой рядом» — ближайший охотник
  или убийца, он и становится держателем; живой держатель — «да, как на любого»; дроп с ПК меч не трогает никогда; (2) красный: нет пути к мобам своего уровня
  (до −6) 5 мин (нет зоны, нет дороги, дальше 20 000, остров) — идёт к ближайшей страже города и бьёт её, пока красный (ядро: смерть снимает четверть кармы, < 200 — 0);
  место смерти проверяет «всегда», без предела дальности — красный пешком, белый с ГК: поднял или запомнил «подобрали / исчезло»; карма обнуляется силой через
  30 мин «с получения кармы» (не у держателя меча); возврат вещей другу: «Повторять до успеха 20 минут, потом оставить себе» (живому — час, как было); (3) бой за
  место: убит одним — «мстит сам, если не слабее», слабее — как группой; убит группой — «пати + свободные сокланы»: сбор в городе возрождения до 5 мин, бафают свои
  баферы, недостающее докупают у баферов, летят вместе (ГК), бьют обидчиков; «Раунд 5 минут, вражда не более 20 минут. Без победителя 10 минут -ничья. Сторона с
  большими потерями уходит. 70+ в A/S общая длительность боя рандомно от 20 до 60 минут»; раунд проигран — у своей стороны больше смертей или легли все, ничья не в
  счёт; «2 проигрыша подряд» — уход с локации на час, победители остаются; потери поровну — «уходит пришедший»; (4) вдогонку: бег в панике (бот стоял, пока точка
  бегства сбрасывалась каждый тик); закрытые для всех квесты профессии не брать и из пати ради них не выдёргивать, закрыты все — покупка сразу; меч из дропа не
  удалять; пет — «как пет, так и владелец и группа (если есть) должны давать отпор нападающему, не важно моб это, бот или человек»; SoE / unstuck под мобом — «по
  шансам»: добить моба, если по силам, иначе бежать, пока не отстанет (до ~60 с), читать — только когда на боте никого; вход в каты агро-точкой — «Нет, отложить»
  (к квизу по Семи Печатям). Убрано Claude: «очень низкий HP — SoE сразу» (противоречит «по шансам»). Сделано — «Core 04.12» ниже, ARCHITECTURE 18zz.
- 2026-12-03 — 8 пунктов вдогонку (квиз владельца 03.12b): (1) ГМ-шоп — дуалы D и C (их берут BD, Гладиатор / Дуэлист; Спеллсингер — 1H + щит);
  (2) Варсмиты — только на тестовых осадах, после теста удаляются, старых постоянных — убрать; (3) аугментированное оружие с ПК не падает никогда (бот или
  живой); (4) сумка: всегда ≥ 20 свободных слотов — ниже ни спойла, ни подбора, срочная разгрузка; ресурсы без места на складе и не нужные для своего крафта —
  торговцу, кроме частей / рецептов B / A / S; на карте (8787) — вкладка с ID «дорогих» предметов через запятую: торговцу никогда, на глобальный Маркет — можно;
  (5) кенсел мобов — 1–3 случайных бафа, РБ — 1–5 (а не всё, с сонгами и денсами); (6) Cancellation (Sorcerer / Spellsinger) — ~50 % по формуле (разница уровней,
  сопротивление кенселу), 1–5 случайных бафов; Touch of Death — на успехе (свой ролл) 1–10 случайных; (7) маг без профессии: «Лучший нюк, который бот знает,
  никогда не считается слабым — руками маг не бьёт. Пока профы нет, рабочий уровень на 5 ниже. Деньги на профу — в первую очередь, со склада тоже. На 19 уровне
  забывать про все остальные квесты и дела и идти делать квест на профессию, до 25 стремиться её получить. Не получилось — покупать, копить деньги» (так же на
  39–45 и 75–81); (8) отказы эльф ↔ тёмный эльф — редко, ~1 из 6, вражда словами; пати до полной 9; РБ — только фулл пати (9). Сделано — «Core 03.12b» ниже,
  ARCHITECTURE 18zy.
- 2026-12-03 — PvP, красные и дроп с ПК (квиз владельца, 3 раунда; по разбору прогона 01.12–02.12): (1) за бота вступаются только пати и клан и только
  если свой проигрывает (HP < 50 % или врагов больше), зов — один раз на бой; «такие бои надо сделать короче, не пол часа или час за локацию»; (2) красных
  бьют редко и с расчётом — DEFENSIVE / PREDATOR, красный один и не сильнее, не чаще раза в 30 мин на бота, PEACEFUL — никогда; (3) бой обрывается, как только
  враг «побелел»; месть, помощь и бой за место — только против флагнутых и красных; белого бьёт лишь хищник решением ПК и враг по вару; первый удар по белому
  можно — ответил: бой по правилам, не ответил и побежал: бой обрывается, место — спорщику, месть свершилась, кармы нет; (4) бой за место 5 мин, 1 смерть от
  стороны — уход на час, вражда до 10 мин (70+ в A / S — как было); (5) Семь Печатей и Кенсел — следующим квизом, после прогона с замером Core 02.12; (6) дроп
  с ПК — по отношениям и характеру: своё — сам по возвращении, пати / соклан / друг поднимает и честный возвращает, жадный оставляет; чужое — кто нашёл, того и;
  живому игроку друзья-боты возвращают всегда; (7) всё выпавшее из игрока исчезает через 30 мин (дроп мобов — 5 мин, как был); (8) отмыв — на мобах своего
  рабочего уровня, серых никогда; (9) красным как в Interlude — закрыты ГК, торговцы, склад (SoE и трейд — можно), боты-красные в город не ходят; (10) красный
  без банок / зарядов просит своих принести, пока ждёт — мобы на 3–5 слабее. Сделано — «Core 03.12» ниже, ARCHITECTURE 18zx.
- 2026-12-03 — уточнение правила 02.12 «мастер правится только по багам, новые функции — в лаунчер» (владелец: «эту работу всё равно
  пришлось бы делать рано или поздно»): то, что нужно людям до появления лаунчера, идёт в шаги `setup\` и в мастер; логика живёт в
  шагах (лаунчер зовёт те же шаги), окна мастера — временные, лаунчер делает их заново. Причина: обновление, переход веток и мир ботов
  (ADR-0016 … ADR-0021) понадобились при проверке у коллеги раньше лаунчера.
- 2026-12-03 — предупреждение при уходе на менее стабильную ветку (квиз; владелец: «предупреждение при переходе на дев ветку и стэйдж,
  что откат с них на стабильную может повлечь потерю прогресса»): когда — main → stage, main → dev, stage → dev и неизвестная текущая
  ветка (ZIP, рабочая ветка, коммит) с целью stage / dev; dev → stage — нет (там окно «более старая версия»); текст — коротко: персонажи,
  вещи и адена останутся (база не откатывается), данные ботов с новой версии старая может прочитать не полностью — часть памяти и
  выученного пропадёт, копия мира перед переходом — в backup\; подтверждение — тот же вопрос «Да / Нет», абзацем в начале; где — мастер и
  README (сегодня на dev приходят по README: в main мастера с шагом 23 ещё нет).
- 2026-12-03 — версии файлов поведения ботов (квиз; владелец: «надо продумать версифицирование ai файлов поведения ботов»): номер
  формата в каждом файле — у навыков ИИ и тактики в kb (`actions.json`, `class_combat.json`, `class_tactics.json`, `class_guides.json`)
  и у выученного в игре (`learned_skills.json`, память ботов `memory\`, выученные дороги); модуль сверяет: файл новее кода — читает,
  но не перезаписывает, старее — переводит в свой формат. Настройки (`life.ini` и др.) — не в этой задаче. Отдельная задача: сейчас
  разведка и записка архитектора (триггеры 2 и 4), по ней квиз и ADR; реализация — после возврата на старую ветку (шаг 23 + мастер),
  общий номер `setup\world_format.txt` из неё — первый шаг.
- 2026-12-03 — возврат на старую ветку, мир ботов (квиз после разведки архитектора, ADR-0021): форматы мира у `main` и `dev` сегодня
  одинаковы, база при возврате не откатывается, учётные файлы мира связаны с базой — поэтому вопрос перехода на более старую версию
  предлагает «мир оставить как есть» (по умолчанию) или «вернуть память ботов из копии ухода (дата, версия)» — второе только если копия
  ухода с этой ветки есть; из копии возвращаются память (`memory\` с объединением: у ботов, которых в копии нет, — нынешняя), хроника,
  наследие и дороги / посты ГМа (`learned_routes`, `route_problems`, `route_edits`, `siege_posts`, `learned_skills`); учётные файлы
  (`active.txt`, `retired.txt`, долги, кланы, Рынок, подарки, кузнецы, лаборатория) — только кнопкой шага 8 «Вернуть данные ботов из
  копии» отдельной галочкой с предупреждением (по умолчанию выкл.); настройки и производное — никогда. Заодно: лишний оверлей датапака
  (файлов нет в целевой версии) шаг 23 переносит в `backup\`; новые копии мира — без `kb\`, `map\`, `map_cache\`, `agent.ini`; номер
  формата мира в репо (шаг 23 сравнивает и пишет в копию); копия базы — позже, отдельной задачей (реестр долгов слоя).
- 2026-12-03 — механика отката на стабильную ветку (квиз; владелец: «текущий dev скоро уйдёт в main, но механику отката надо делать
  всё равно»): возврат — той же кнопкой «Перейти: Стабильная (main)»; если ветка старше текущей версии, вопрос перехода предупреждает
  о возврате на старую версию и спрашивает про мир ботов; склоняемся к выбору в вопросе — «оставить мир как есть» или «вернуть мир на
  момент ухода со стабильной» (копия шага 23), текущий мир сначала в `backup\` — **но сначала разведка подводных камней** (решение после
  неё); отдельная кнопка шага 8 «Вернуть данные ботов из копии» — да, со списком копий (дата, с какой версии), при выключенном сервере,
  текущий мир сначала в `backup\`. Заменяет «пока не решать» записи ниже.
- 2026-12-03 — возврат на стабильную ветку (квиз; коллега-тестировщик нажал «Перейти: Стабильная (main)» — шаг 23 отказал: в `main`
  `da522a2` нет шага обновления; владелец: «вернуться на мэйн нужно, когда кому-то надоест быть альфатестером»): пока в ветке нет мастера
  обновлений — в шаге 8 вместо её кнопки строка «старше мастера — вернуться кнопкой можно будет, когда мастер выйдет в этой ветке» (мастер
  узнаёт это после первой загрузки ветки; до неё — кнопка и честный отказ шага 23). Когда мастер придёт в `main`, кнопка работает сама.
  Данные ботов при возврате на более старую ветку (копия + предупреждение или вернуть копию, сделанную при переходе на `dev`) — **пока не
  решать**, вернуться к вопросу, когда мастер дойдёт до `main` (реестр долгов слоя, №15).
- 2026-12-03 — шаг 23, «ваши правки» (квиз; у коллеги владельца ZIP новой `dev` распаковали поверх git-копии на `da522a2`, шаг 23
  остановился: 215 файлов «Local changes», из них ~137 в `main` и `dev` побайтно одинаковы): файл, который уже совпадает с загружаемой
  веткой, — не правка, шаг обновляет дальше; разница только в концах строк (CRLF / LF) — не правка; настоящие правки по-прежнему
  останавливают шаг. README — дописать выход «ZIP уже распакован поверх папки, которую обновлял мастер». Причина: шаг сравнивал с коммитом
  папки по настройкам git компьютера; пользователь без git выйти не мог.
- 2026-12-03 — инструкции установки и обновления (квиз, владелец: «нужны все инструкции и по установке с ноля и по апдейту»): в README
  (переписать «Установка с нуля» и «Обновление»: ZIP и git); ветка — только `dev` (для `main` / `stage` — строка «замените dev»); первое
  обновление со сборки без шага 23 — отдельным подразделом; ручные шаги без мастера — оставить, каждую фразу сверить со скриптами. Причина:
  README писал «запустите 09 сами» после ZIP (с ADR-0016 мастер это видит) и «09 возвращает рейты» (с ADR-0011 — нет); пути «ZIP → git» и
  «старая сборка → апдейтер» описаны только в STATUS.
- 2026-12-03 — мастер, текущая ветка (квиз, владелец: «нужно в обновлении где-то указывать, на какой мы ветке сейчас»): все четыре места —
  колонка «Состояние» шага 8 в списке («dev · актуально», «dev · новее: 3», «из ZIP»; при «Нужно ваше действие» — ветка и это слово),
  заголовок окна («… · ветка dev · 132a23f»), заголовок шага 8 справа («сейчас dev · …»), кнопка текущей ветки «Обновить: … — текущая»;
  в коротких местах — код ветки (dev / stage / main), полное имя — в тексте шага и на кнопках. Причина: ветка была только первой строкой
  текста шага 8, а у шага 8 в состоянии `info` стояло непонятное «Запуск».
- 2026-12-03 — Fire.dll в мастере, шаг 6 «Клиент» (квиз; открытое с 01.12 «проверка `-Check` в мастере установки», ADR-0007): (1) разбор PE
  переезжает из шага 22 в общий `setup\22_client_fire_pe.ps1` (подключают шаг 22 и мастер; состояние то же, что у `22 -Check`); не
  выбраны копия функций в мастере (две копии) и запуск `22 -Check` из мастера (процесс на каждое обновление окна, переписывает лог 22);
  (2) нужен шаг 22 — статус «Исправить», строка о вылете, кнопка «Исправить Fire.dll», лог шага 6 — лог 22; (3) исправлен шагом 22 —
  строка и **кнопка «Вернуть оригинал Fire.dll» с вопросом** (выбор владельца; рекомендован был вариант без кнопки — откат нужен редко);
  (4) игра этого клиента запущена — вместо кнопок строка «закройте игру». Причина: владелец 03.12 пропустил шаг 22 — мастер о нём молчал.
- 2026-12-03 — мастер, находки второго ПК (квиз, все ответы — рекомендованные; ADR-0016): (1) «нужна пересборка» — по записи шага 09
  `server\setup_state\bots_built.txt` (входы: `src\`, `kb\*.json`, скрипты 09 / 10 — путь, размер, время, SHA-256; другое время — хэш,
  пересборка только при другом содержимом); не выбраны запись без хэша (любой ZIP — пересборка) и сравнение времени (ZIP ставит время
  коммита — случай владельца); (2) записи нет — «пересоберите один раз»; (3) шаг 7 — строка-предупреждение, кнопка сервера остаётся;
  (4) полоса кнопок растёт по рядам, `-SmokeTest` проверяет видимость каждой кнопки. Причина: после ZIP шаг 4 показал «Готово», в RU
  не было кнопки dev (второй ряд кнопок обрезан полосой 42 px).
- 2026-12-03 — встроенная MariaDB в лаунчере, вопрос пользователю (владелец, заменяет строку ниже): один конкретный вопрос «Вы ранее
  устанавливали нашу базу данных?» — нет: установка встроенной в выбранную папку, путь запоминается; да: полный путь к `mariadb.exe` /
  `mysql.exe` и логин / пароль для подключения к существующей базе. Причина: вопрос должен звучать конкретно — о нашей базе, а не о
  СУБД. Открыто для квиза Ф7 (план лаунчера, раздел 8): какой логин (root или прежний `Database.ini` — пароль `l2bot` человек не видел),
  проверка до использования, предупреждение о мире в папке, нужен ли поиск по ПК.
- 2026-12-03 — встроенная MariaDB в лаунчере (владелец, объединив свой вариант и предложение коллеги): базу игрока не заменяет;
  поиск по ПК — нашлась сторонняя СУБД, она; не нашлась — окно «[Установить встроенную (рекомендуется)] / [У меня есть MariaDB /
  MySQL — указать путь]», путь проверяется до использования (файл, версия, сервер отвечает). Не выбрано: молча ставить встроенную
  (промах поиска — вторая СУБД и старый мир в другой базе) и только вопрос «есть ли MariaDB» (лишний шаг новичку). Причина: новичок —
  одна кнопка, опытный — свой путь. Открыто для квиза Ф7: СУБД есть, нашей базы нет. План лаунчера 0.2 и 8.
- 2026-12-03 — изменение схемы базы (колонки, таблицы) установщиком / обновлением: сейчас не умеет ни шаг 02, ни шаг 23 (К6);
  механизм миграций записан в план лаунчера этапом Ф8 (`LAUNCHER_FOUNDATION_PLAN.md` 7.8), строго после копий мира (Ф5), не
  спроектирован, квиз перед началом. Причина: вопрос владельца; без копии мира миграция необратима, а фиксы логики (дроп с ПК) схему
  не трогают.
- 2026-12-03 — защита шага 02 (квиз): сервер запущен — отказ до первого вопроса; число таблиц не прочитано — стоп без заливки (три
  состояния, читаются под root до смены пароля); частичная заливка — FAILED со списком и советом `-Reimport`; `-Reimport` при персонажах —
  числа и ввод `REIMPORT`; `Database.ini` пишется сразу после смены пароля. Причина: К3–К5 плана фундамента и И4.5 — потеря аккаунтов
  и сервер со старым паролем (ADR-0015).
- 2026-12-03 — шаг 02, квиз по ревью: «повтор сам перезаливает» — метка `server\setup_state\db_schema_incomplete.txt` ставится в начале
  заливки и снимается после полной; следующий запуск (и кнопкой мастера) ведёт себя как `-Reimport` с тем же подтверждением. Не выбрано:
  отказ и новая кнопка мастера «Перезалить схему». Причина: без правки мастера, частичная схема лечится тем же шагом (ADR-0015).
- 2026-12-03 — вещи с ЛС (аугмент), квиз: по умолчанию как у Mobius (retail) — шаг 09 ставит `AltAllowAugmentTrade = False` (было
  `True` с Core 15.11e ради Рынка); флаг (дроп с ПК + выбросить + передать + продать + Рынок) — настройка лаунчера с `False` по
  умолчанию; крючка «не падают, но торгуются» не делаем. Причина: механики по умолчанию — retail, отклонение — выбор пользователя
  (ADR-0014; `launcher\docs\launcher-audit\07-settings.md`, 7.2).
- 2026-12-02 — пакет И1, честный итог шагов (квиз): провал = `exit 1`; окно `.bat` по коду пишет FAILED с именем лога; шаг 06 без
  `.l2j` — провал с подсказкой про `06b`; шаг 12 при частичной загрузке — провал «повторите» (скачанное копируется); шаги 14–16 — строки
  итога. Причина: мастер и будущий лаунчер должны отличать провал от успеха, человек у окна — тоже (ADR-0013).
- 2026-12-02 — лаунчер (квиз): порядок — пакет И1 (честный итог шагов установки) → защита шага 02 (К3–К5 плана фундамента) →
  API `AiControl` (Ф3), всё без Rust; Rust и Build Tools владелец ставит к прототипу; работа — одна ветка `feature/launcher` от `dev`,
  PR в `dev` частями; мастер `00_wizard` остаётся запасным (правки только по багам). Причина: эти три пункта полезны и без лаунчера.
- 2026-12-02 — замер эффектов (квиз 02.12): строка debug `EFFECT`, когда с бота разом сняты 2+ бафа (с остатком > 30 с, не заменённые тем же слотом), и на каждый новый
  дебаф моба; раз в 3 с в тике бота, во всех режимах, только с отладкой; код — в `AiBuffs` (без нового файла); сборка 09 сразу. Причина: Cancel мобов (DispelAll) снимает всё,
  ни модуль, ни ядро этого не пишут — в прогоне 01.12–02.12 посчитать было нечем.
- 2026-12-02 — разбор прогона 01.12 15:27 → 02.12 18:46 (Core 01.12b + 01.12c, 436 ботов): сумка — ГОТОВО по логу; подземелья, петля стражи, массовое PvP, дроп с ПК,
  дуалы — НЕ ГОТОВО, задачи в «Следующая сессия» (каждая — квиз); владелец обсуждает порядок с коллегой.
- 2026-12-02 — ветки (квиз): работа во временных ветках feature / fix → PR в `origin/dev` основного репо → `stage` (второй ПК: чистая установка + обновление) →
  `main` после всех тестов; каждая ветка дублируется в форк — у владельца появился доступ к основному репо, `main` сброшен 01.12 после сломанного обновления
- 2026-12-02 — шаги 09 / 10 помнят, что записали сами, и не трогают значения пользователя (квиз, раунды 6–7; записка архитектора): автор спросил, не затрёт ли
  обновление конфиги, — сам 23 их не трогает, но запускаемая им пересборка ставила ×25 и цены проекта поверх `16_rates` (ADR-0011).
- 2026-12-02 — шаг 23 переделан (квиз, раунды 4–5; записка архитектора): git рабочую папку не пишет, дерево ставится переносами по журналу, сбой — возврат снимка
  одной функцией; ZIP уносит всё лишнее неигнорируемое; общий замок 09 / 23; мастер → `setup\00_wizard.*` — три раунда заплаток давали новые потери файлов (ADR-0010).
- 2026-12-02 — обновление из git (квиз): новый шаг `setup\23_update` (ветка основного репо `main` / `stage` / `dev` — Стабильная / Предрелизная / Экспериментальная;
  ZIP-установка становится git-копией; свои правки — стоп; бэкап данных ботов; сразу 09; откат `_undo`) и шаг мастера «8. Обновление» — копирование ZIP поверх
  ломало сборку, обновление должно ставить ровно дерево ветки (ADR-0009).
- 2026-12-02 — обновление сборки (квиз): шаг 09 зеркалит папку модуля в дереве ядра, для ZIP-обновления README велит удалить `src\` — копирование поверх оставило
  файлы прошлой установки и сломало компиляцию на втором ПК; ветки основного репо feature → `dev` → `stage` → `main`, фикс — отдельным PR после #2 (ADR-0008).
- 2026-12-02 — мастер установки — `setup\00_wizard` (первым в папке); движок шага 23 — каркас обновлений будущего лаунчера, записан в его бэклог (Б1)
- 2026-12-01 — очередь 8B (фон упёрся в 13 задач/ч): сначала счётчик очереди по типам, потом выбор рычага (боты кучками по 50, часть фона на 4B, короче задачи) —
  по цифрам, а не наугад. Рейты: тестируем сборку на x25; когда станет играбельной — вайп и x5 (олдскульный дух) — до этого рейты не трогать.
- 2026-12-01 — баг #2, вылет клиента в Forgotten Temple (квиз): из `client\system\Fire.dll` убирается импорт отсутствующего `nosleep.dll` шагом `setup\22_client_fire_dll`
  с бэкапом и откатом — чужой код не запускается и папка бэкапов не нужна; возврат `nosleep.dll` — ручной совет в README; отдельный PR; `-Check` в мастере — позже (ADR-0007).
- 2026-12-01 — шаг 05 (квиз): адрес базы — только из строки `URL = jdbc:…` (как шаги 02, 18 и мастер), функцией с харнессом; правка — в PR установки и в рабочую копию.
- 2026-12-01 — подземелья Семи Печатей (квиз): бот ждёт окно гида на следующих тиках (до 6 с, второй клик), а не жмёт кнопку в тике клика — окно скрипта приходит из
  другого потока (`notifyEventAsync`); прямой вызов команды скрипта отклонён — бот должен видеть отказ гида. Манор (квиз): семя без шаблона предмета пропускается, id — в
  лог; только `AiManor`. Ботов не вайпать: правки вайпа не требуют, прокачанные нужны для проверки подземелий.
- 2026-12-01 — установка на втором ПК (квиз): мастер читает занятые файлы с разделением доступа и не показывает окно .NET; `03_client` пишет hosts байтами через .NET
  с копией и повтором (причина «Stream was not readable» не установлена, второй запуск прошёл); `05_admin` и `02a_reset_root` берут MariaDB из шага 19 — путь был зашит.
- 2026-12-01 — ночной прогон на 436 ботах разобран: правила Core 30.11 по логу работают (0 разборов смерти от игрока, 0 повторных боёв после уступки), бои за место
  389 → ~10 в час; найдено и только записано — подземелья Семи Печатей (0 входов из 387), 13 ботов стоят в городе часами, `farm_gear` продлевает «мобов послабее».
- 2026-11-30 — debug-лог на 436 ботах: `debug.ini` `MaxFiles` 10 → 100 (квиз; STATE остаётся каждый тик) — 10 файлов по 50 МБ хватало на ~95 мин, ночной прогон
  не разобрать; очереди модуля (строки лога 20 000, реплики ЛЛМ 20) за ночь не переполнялись, тики не опаздывают. NPE манора (5 ботов) — только записан.
- 2026-11-30 — Core 30.11c (баг-репорт п. 9, квиз): имена новых ботов — по расе и полу (`AiNames`), при занятости — срединный слог, цифр и `Bot1234` нет, не нашлось — бот не
  создаётся; живущих ботов не переименовываем (на имя завязаны память, кланы, хроника). Отказ от общего большого пула и от «ников как у игроков». Решение владельца копии.
- 2026-11-30 — Core 30.11b (скриншоты, квиз): `bgcolor` убран со всех страниц доски и окон NPC; кнопка объявляется в родном размере текстуры, текстура — по длине подписи
  (49 / 66 / 96 / 136) — причина: клиент не растягивает текстуры и заливает таблицы с `bgcolor` серым. Отказ от «все кнопки одной ширины» и от «только убрать серое».
  Решение владельца копии (квиз), автору на проверку.
- 2026-11-30 — мастер установки (квиз, два раунда): окно Windows на PowerShell `setup\20_wizard` поверх шагов автора — само ничего не ставит, кнопки
  запускают те же .bat; MariaDB находит шаг 19 (несколько — список и выбор); повторный `02_database` не заливает схему, если таблицы уже есть (заливка стирала
  аккаунты), заново — `-Reimport`; память Game-сервера — шаг 21 (12 ГБ по умолчанию: `OutOfMemoryError` на 231 боте при 4 ГБ); шаг 01 проверяет путь и git до
  загрузок. Решение владельца копии, автору на проверку.
- 2026-11-30 — MariaDB не на 3306: новый шаг `setup\18_db_port` (правит только порт в `URL` обоих `Database.ini`, запускает пользователь, откат `_undo`) вместо ручной
  правки и вместо переноса базы на 3306 — причина: при занятом 3306 установщик MariaDB берёт 3307, `02_database` этого не видит, серверы падают на старте
  (`auth_gssapi_client`). Решение владельца копии (квиз), автору на проверку; предложение — спрашивать порт (`SELECT @@port`) прямо в `02_database`.
- 2026-11-30 — Core 30.11 (баг-репорт 29.11 п. 5, квиз): смерть от игрока — не провал места (без «мобов послабее» и разбора моделью); ниже 70 ур. или без оружия A / S
  (пати — по слабейшему) конфликт кончается после 2 смертей от стороны за 30 мин или 20 мин вражды — уход в другую зону на час, первым не трогать; месть — один круг;
  бой за место без победителя — уходит сторона с большим числом смертей; вар — бой «на вид» только с перевесом и раз в 15 мин на врага, отряд мести слабого клана раз в час,
  обида за убийство в драке за место 3 вместо 6. Причина: затяжные конфликты и штрафы разбора смертей съедали прокачку. Отказ от «запретить вары до порога» и от «только
  уровень» / «только грейд». Решение владельца копии (квиз), автору на проверку.
- 2026-11-28 — Core 28.11b (квиз по разбору лаборатории 28.11): цель 61+ в C без B-частей — оставить «сразу A»; сумка — только полезное: спеллбуки и расходники не по
  уровню — NPC, лайфстоуны — в своё оружие (ловить полезный скилл), лишние — Рынок, незнакомое — склад, клан-яйца / Lunargent / Moonstone Shard — Рынок; заточка оружия,
  шмота и бижи до +6, сгоревшее — замена со склада / покупка / крафт / клан. Без ответа (взято по умолчанию): защиты от полной сумки — все три; лабораторию — с нуля.
  Решение пользователя (квиз).
- 2026-11-28 — Core 28.11 (квиз «вариант 2»): разбор смертей и воспоминания о разговорах — на 4B (GPU) вместо 8B, без вреда остальному: только когда
  чат свободен, не раньше 60 с после реплики игрока, ≤ 3 в минуту, по одному, реплика игрока обрывает; легенды, хроника, биографии — на 8B. Отказ от
  «больше потоков 8B» (+30–40 %, ЦП ~95 %, тормозит сервер) и от «8B читает промпт на GPU» (VRAM занята 4B). Решение пользователя (квиз).
- 2026-11-27 — Core 27.11j (квиз, раунд 10): разовый подарок ботам 61+ — A / S-грейд по роли, 5 000 сосок, 2 000 стрел лучникам, 500 банок CP; дальники
  на 90–70 % досягаемости, с видимостью цели, врозь; атака заходит волной всей коалицией после пролома, главу ведут его отряд и ещё один, остальные
  отвлекают; бафы — по нужде (голые, хилы, ДД), ПП / EE / SE на осаде не бьют. Решение пользователя (квиз).
- 2026-11-27 — Core 27.11i (квиз, раунд 9): глава атаки с открытым путём не дерётся и бежит к печати, свита кольцом бьёт только тех, кто бьёт его или
  стоит на пути, остальные пачки идут в зал первыми; пачка артефакта зовёт 1–2 пачки ворот, когда проигрывает; порядок целей хил → маг → баффер →
  лучник → даггер / тиран вблизи → воин → дестр → танк, дестров дебаффают и кайтят, хил под ударом отбегает и лечит, бьющего хила фокусят; карма 0 до и
  после тестовой осады (боты и игроки сторон), после любой осады — SoE и дальше по делам. Решение пользователя (квиз).
- 2026-11-27 — Core 27.11h (квиз, раунд 8): гномы с машинами — первый на ворота, остальные на стены (вторая — другая стена, дальше снова ворота
  в других местах); ближники без места у петли створки охраняют машины и ломающих. Решение пользователя (квиз).
- 2026-11-27 — Core 27.11f (квиз, раунд 7): TP-старт тестовой осады (TP 30m / 1h / 2h) — все поставленные фуловые (HP / MP / CP), мёртвые участники
  поднимаются и тоже на места, откаты скиллов сброшены, живые игроки записанных кланов — так же; банки маны (Mana Potion) — всем ботам по 3 000 в ГМ-шопе,
  пьют любые классы при MP < 20 % только в бою с игроками, на осаде и на РБ (на охоте — нет); обычный запас 20 (в любом походе, ≤ 10 % наличных похода),
  перед настоящей (не тестовой) осадой — маги до 500, воины до 200, только деньгами из сумки, сколько хватит, резерв банка не трогать; разово — 500 банок
  каждому боту сервера. Решение пользователя (квиз).
- 2026-11-27 — Core 27.11e (квиз, раунд 6): рес на осаде — правила Interlude (крючок H14: защитника — пока стоит контрольная башня, атакующего — пока
  стоит флаг его клана), главы следят за флагом и ставят новый, если снесли; альянс никогда не записывается против своего альянса — встаёт за него
  (панель ГМ оставлена как есть: стравить союзников можно только руками); машины: Siege Golem идёт к следующей цели, Wild Hog отзывается и вызывается
  заново у цели; свитки — 50 Blessed бесплатно на любой осаде.
- 2026-11-27 — Core 27.11d (квиз, раунд 5): незаписанные кланы в идущую осаду не лезут (провокация словами / действиями — позже); маги, лучники, саммонеры
  атаки добивают ворота с 10 %; каст осадных машин на время тестов — 30 с правкой данных скиллов с откатом (setup 15); ворота клиенту — как ворота
  (крючок H13, переключатель `//aibot doorpacket`); лестницу к главе на печати держат 2–3 (танки, потом ближники), КЛа убили — лежит, ресают; на осаде без
  автоохоты ядра, без ожидания «за укрытием», поручения бьют по пути, свита главы бьёт всех вокруг; защитники держатся группы и ассистят её фокус, пост
  не обязателен. Решение пользователя (квиз).
- 2026-11-27 — Core 27.11c (квиз «оборона внутри», раунд 4): стрелки на высоте у ворот или в глубине зала, к дверям не подходят; проходы держат танк и ближники,
  дестров кайтят стрелки, ближники с дестром не меняются (держит танк); двери между залами открывает только КЛ / офицер владельца — наружу в зал без врага,
  внутрь «по ситуации» (врагов меньше наших — ждёт, больше — закрывает), сразу закрывает; вылазки — только при двойном перевесе и редко; посты вручную на карте
  (черновик — тестовая осада, расшарить — все осады). Решение пользователя (квиз).
- 2026-11-26 — Core 26.11b, первый запуск лаборатории: стрелы всех грейдов ботам бесплатно в ГМ-шопе на время теста (Silver / Mithril — только Дион и Годдард, Shining — никто;
  B+ лучники ходили за стрелами по кругу); после теста все расходники — крафтом. Перенос лаб-ботов — без места охоты «как сказал игрок». Решение пользователя (квиз).
- 2026-11-26 — Core 26.11b (квиз «крафт за час», 3 раунда): проверка крафта — лаборатория из 31 тест-бота (по профессии) у порогов 51 / 60 / 69 / 75, рейты только
  им через Premium ядра (дроп / спойл ×100 / ×200, адена ×50, опыт ×1 — иначе перерастают зону рецепта), без выдачи рецептов / кусков / материалов; сет доводится
  целиком перед следующим грейдом; один сет плана (по гайдам: маги — Dark Crystal, хилы — Tallum); A / S броня — Sealed + Маммон за AA; с 70 — копилка S;
  старое после апгрейда — соклановцу со скидкой, потом Рынок; журнал смены приоритетов каждого бота. Решения пользователя (кроме чисел адены старта — допущение Claude).
- 2026-11-26 — Core 26.11 (квиз «осады», 4 раунда): боты — члены клана в сети (крючок H10 + привязка при спавне), мана Shadow у ботов тратится (H11),
  вид бота — флаг осады / клан / герб в `syncLook`; 39 проверок «бот или человек» в модуле оставлены, список — в разделе Core 26.11; тест-осада — выбор телепорт /
  марш; пачки по 9 с ролями и задачами, CC у главы; кланы с 10+ бойцами 40+ копят на 5 ур. «к осадам», голос за сутки; штурм по пути, стена — при 2+ пачках;
  защита слоями + вылазка; голем и пушки (кристаллы ботам бесплатно), Mass Gatekeeper, наёмники в тесте (без денег — без них); печать — когда путь открыт и со
  свитой; смерть — расчёт «рес против подъёма» с перевесом в пользу реса, эскорт вставшим, перехваты; быстрый тест, отряды и карта замка. Решения пользователя.
- 2026-11-16 — Core 16.11e (пользователь: «Orard взял ~40 000 и не дал ни бафа, ни денег»; выбрал «сначала бафы, потом оплата» и «вышел до бафа — при входе бот предлагает вернуть деньги или набафать на сумму»): живой игрок платит после бафа и только за легшие бафы; неотработанные деньги сделки — долг в `data/aibots/debts.json` (бот их не тратит), при входе игрока — вопрос «1) верну 2) набафаю»; не заплативший — в следующий раз деньги вперёд. Причина: 15.11 23:24 выход игрока закрыл сделку без возврата, деньги ушли на свиток в том же походе; фразы о деньгах уходили в модель.
- 2026-11-16 — Core 16.11d (пользователь: «пусть крафтятся, ходят на квесты на рецепты A и S, продают ненужное, покупают нужное; бартер ±равный, разница — ресурсами, аденой, заточками»): обмен — предложение к лоту на Рынке (вещи + адена), а не отдельный рынок; боты предлагают и решают сами, игрок — Accept / Decline в Alt+B. Причина: сделка идёт тем же `take` (проверки, откат, оффлайн), без нового пути предметов.
- 2026-11-16 — Core 16.11c (пользователь: «по ценам ты промахнулся»): цены Рынка — шкала x25 от якорей пользователя (DC Robe 90–120кк, перчатки 70–110кк, сапоги 15–20кк, шлем 15–25кк; Arcana Mace 300–400кк, с СА ~750кк), а не reference price × 1,1–1,4. Таблица — данные (kb/market_prices.json из gen_market_prices.py), коэффициенты правятся в одном месте.
- 2026-11-16 — Core 16.11b (пользователь): оружие, бижа и куски топ-сетов с C, всё A+ — ботами никогда в NPC и не по fair, только премиальная цена на Рынке, не продалось — склад; лотов без ограничения. Топ-сеты C — 2 самых дорогих сета каждого вида (данные, не список в коде).
- 2026-11-16 — Core 16.11 (пользователь): части / рецепты / ресурсы — никогда NPC (склад и Рынок; клапан — дешёвые ниже B при полном складе), шмот A+ — только Рынок; кристаллы суммонера ботам бесплатно, запас 2 000, поход срочно < 300. Причина: просьба пользователя, 6 суммонеров без пета 30–45 мин.
- 2026-11-16 — Core 16.11: с кармой — без города / ГК / SoE, охота у ближайших мобов. Причина: PK Dimeth — 130 /unstuck подряд (ГК не пускает, unstuck — хаотичная точка за городом).
- 2026-11-16 — Core 16.11: смертельное место квеста — общее для всех ботов (3 разных бота, моб +3, на 6 ч). Причина: #106 — 29 из 75 смертей, каждый бот учился на своей смерти.
- 2026-11-15 — Core 15.11e (пользователь, квиз): пет суммонера — сильнейший бьющий по шаблону NPC × (0,25 + 0,75 × доля опыта, что остаётся хозяину), некр — свои мертвецы на трупе; кристаллы
  призыва ботам по 1 адене, соски пета бесплатно (ГМ-шоп); хил / MP / бафы пету, кубики, Dark Panther, Mechanic Golem; бафферы бафают и петов (сделка и пати). Причина: 7 суммонеров ни разу не призвали пета.
- 2026-11-15 — Core 15.11e (пользователь, квиз): лавок нет — Рынок (NPC 50103 у ГК каждого города + Alt+B): лоты «отдаю — хочу» (адена и бартер, комплект или поштучно, мин. заточка), вкладка WTB,
  48 ч / 10 лотов / без комиссии, оффлайн-лоты игрока продаются через БД (вход ждёт сделки — крючок H8), извещение на экран + история. Причина: «бесполезно тратят время в лавках», лавка за 12 мин почти
  никогда не встречала покупателя (4 из 9 пустые), а продавец «исчезал» после выкупа.
- 2026-11-15 — Core 15.11e: `OfflineDisconnectFinished = False` и `AltAllowAugmentTrade = True` (setup\09). Причина: распроданная лавка выкидывала бота из мира (Valeth 15:34); аугментированное — на Рынок (пользователь).
- 2026-11-15 — Core 15.11e (пользователь): объявления бафферов «профа, уровень, цена фулл бафа» раз в ~10 мин, боты понимают набор по дереву класса и идут до 12 000; объявления лотов WTS / WTT / WTB
  раз в ~10 мин несколькими сообщениями; канал торга — строка раз в 15 с на сервер (было 120 с). Причина: «спам лучше, чем мёртвая торговля».
- 2026-11-15 — Core 15.11e (пользователь): комиссия крафтеров Гирана ÷3 (`crafting.json`, `gen_economy.py` FEE_DIVISOR = 3).
- 2026-11-15 — Core 15.11d (пользователь): игроку — вопрос, что кинуть: Greater Might или Greater Shield (входит в цену, молчание — обычный для профы), Victory / Magnus / пророчества
  и Berserker — один вопрос в конце (молчание — ничего); боты и пати — без вопросов. Цены бафов ×10, деньги ботов на бафы в сумке ×10.
- 2026-11-15 — Core 15.11c (пользователь): баф продаётся набором профессии покупателя (его шпаргалка «24 бафа»), на каждый эффект (AbnormalType) — сильнейший скилл продавца; в продаже бафы
  обновляются, если осталось < 85 % времени; доп. бафы — только в свободные слоты. Причина: Overlord 52 дал воину 5 бафов (Chant of Fire 1 при Glory 2), щит не кастовался из-за своей ауры покупателя.
- 2026-11-15 — Core 15.11 (пользователь): штраф смерти снимается свитками целиком (сумка + склад, первая необходимость), за свитком — в город, где его продают. Причина: прогон 15.11 —
  штраф 7–10 при смерти, 10 свитков за 410 походов, смерти 3,75/ч.
- 2026-11-15 — Core 15.11 (пользователь): SS / BSpS NG–S ботам бесплатно в ГМ-шопе (запас 10 000), игроку в ГМ-шопе не продаются — покупает у ботов (`AiShots`, трейд-окно) или крафтит. Маги — на BSpS.
- 2026-11-15 — Core 15.11 (пользователь): вес выключен — `AltWeightLimit = 100`.
- 2026-11-15 — Core 15.11b (пользователь): Soul / Spirit Ore — запас 500 (руда бафов) и 2 000 (руда боевых скиллов: Aura Flash, Major Heal, Turn / Banish Undead), ботам по 1 адене, людям по цене
  магазина; поход за рудой не начинается — докупается в любом походе при < 90 %. Без руды скилл пропускается. Боты кастуют Aura Flash и Turn / Banish Undead.
- 2026-11-15 — Core 15.11 (пользователь): бафы продаются полным набором (воин / маг) за одну цену «уровень + фулл баф»; каталог 81 баф из датапака (чанты, Pa'agrio, сонги, денсы, 3-я профа);
  пати для бафов на пати бот кидает сам; Berserker / пророчества / Magnus / Victory — по согласию; продажа ≤ 5 % времени (окно 2 ч), занятый баффер зовёт к себе на спот. Источник списка
  бафов — деревья классов датапака и `SchemeBufferSkills.xml` Mobius (поиск в сети дал только SEO-тексты без списков).
- 2026-11-15 — Core 15.11: лавка бота закрывается с выключенной на этот вызов `OfflineDisconnectFinished` (иначе ядро удаляет бота из мира) + страховка `relogin`. Причина: 10 ботов
  простояли до утра «призраками».
- 2026-11-14 — Core 14.11 (пользователь): шмот B+ боты делают сами у крафтеров Гирана — сет и оружие своей роли; ресурсы — спойл, квесты (631, 627, 640, 647), рынок между ботами.
- 2026-11-14 — Core 14.11: боты платят крафтерам 25 % комиссии (`BotCraftFeePercent`, как скидка на профы ботам). Причина: B-оружие 3,9 кк при доходе 60–250 к/ч.
- 2026-11-14 — Core 14.11: ГМ-шоп продаёт кристаллы D/C/B по справочной цене и кристаллы душ всех цветов и стадий (пользователь — SA). Причина: B-рецепты требуют кристаллы C/B, их не продаёт никто.
- 2026-11-14 — Core 14.11: торговля ресурсами между ботами — встречей, как бафы (продавец приносит в город покупателя), а не личными лавками. Причина: лавки 29.10 не встретили ни одного покупателя.
- 2026-11-14 — Core 08.11: расходники (заряды, банки, SoE) покупаются и из склада; копилка — после них; в сумке — кошелёк на бафы Lv × 1000. Причина: прогон 08.11 — всё уходило в склад, боты ходили в город за 1–2 зарядами.
- 2026-11-14 — Core 08.11: пока Shadow-оружия на 3+ ч, броня раньше оружия (не копить на оружие). Причина: 55–66 ур. в броне D, 458 из 679 смертей на 45+ — от мобов ниже на 5+.
- 2026-11-14 — Core 08.11: запрос бафов от игрока (личка, крик, торг, общий) распознаётся кодом и отвечается ценой без модели. Причина: модель ни разу не выбрала sell_buffs, крик не слышал никто.
- 2026-11-14 — Core 08.11: сторож пати 10 мин и только когда группа собрана; вступление ≤ 5 мин пути. Причина: пати жили 0–9 мин, хотя давали в 3–5 раз больше опыта.
- 2026-11-07 — Core 07.11f: окно доски Alt+B увеличено правкой чисел BoardWnd в `interface.xdat` клиента (setup\13: 1000 × 760, HTML 987 × 704; проверка смещений, откат), панель — по `life.ini` `PanelWidth` и кнопке Narrow / Wide.
  Причина: пользователь — панель не помещалась; доска клиента фиксированная (HTML 633 px), растягивание мышкой у неё не предусмотрено.
- 2026-11-07 — Core 07.11f: правила HTML для клиента Interlude — таблицы не глубже 2 уровней, без пустых ячеек и таблиц без строк, у кнопок непустой `value`, длинная страница режется по строке с закрытием тегов.
  Причина: вылет клиента (GPF в `NCHtmlTable::Align`) на инвентаре бота — пустая ячейка в таблице 3-го уровня.
- 2026-11-07 — U4: редактор карты дорог встроен в сервер (веб-страница на 127.0.0.1:MapPort, Leaflet локально), правки дорог — отдельный файл `route_edits.json` поверх `routes.json`, по координатам концов.
  Причина: пользователь — править пути мышкой на карте, видеть телепорты, двери, NPC и линии ботов; отдельный файл правок переживает пересборку графа (N2 б).
- 2026-11-07 — U4: «проходимость» отрезка в редакторе — как ядро ведёт бота (`getValidLocation`, затем `PathFinding`), а не голый `canMoveToTarget`. Причина: 12,7 % хопов сгенерированного графа
  (лестницы) не проходят `canMoveToTarget`, но бот их проходит поиском пути ядра — иначе редактор красил бы рабочие дороги.
- 2026-11-07 — Core 07.11d: доступность квеста решает скрипт стартового NPC (сухой onTalk без похода), а не данные плана; квесты чужих рас/зон берутся, если NPC даёт. Причина: пользователь — «если доступен, почему бы и нет».
- 2026-11-07 — Core 07.11d: Менеджер профессий даёт 15 купонов Shadow D / C при 1-й / 2-й смене класса (как мастера датапака), боты меняют их на Shadow-оружие роли и носят своё запасным. Причина: пользователь.
- 2026-11-07 — Core 07.11c: SoE / /unstuck как нога пути — только дальше 8 000 от города и не чаще раза в 10 мин; аварийные побеги не трогаются. Причина: 1 214 /unstuck + 316 SoE за 2 ч, петля у ворот (Kalek и др.).
- 2026-11-07 — Core 07.11c: 3 застревания в одном месте (500) за 20 мин — цель BLOCKED сразу, место — в отчёт тупиков. Причина: телепорт обнулял счётчик неудач, бот вечно возвращался на тот же уступ.
- 2026-11-07 — Core 07.11c: квесты 118, 123 (спонсор академии), 333 (Black Lion Mark), 505 (Семь печатей) убраны из плана; отказ старта 2 ботам — квест пропускают все на 24 ч. Причина: 36 из 68 брошенных квестов.
- 2026-11-07 — Core 07.11b: цены проф раздельно (игроки 50 000 / 500 000 / 1 000 000 000, боты 50 000 / 100 000 / 5 000 000), 3-я профа продаётся с 76. Причина: решение пользователя.
- 2026-11-07 — Core 07.11b: телепорты в города 0, в остальные места 1000 (оверлей датапака + KB), `MaxFreeTeleportLevel = 0`, крючок H7 убирает скидку пн/вт. Причина: пользователь («ровно 1000»); бот и игрок платят одинаково.
- 2026-11-07 — Core 07.11b: путь бота = путь игрока: /unstuck — нога плана, дорога мимо агрессивных мобов сильнее бота дороже (по полосам 5 уровней), зона с другими ботами — хуже. Причина: пользователь (Гиран → Floran через Dion и Bee Hive / Plains of Dion по уровню), бесплатные ГК стягивали ботов в одну зону.
- 2026-11-07 — KB: моб без `isAggressive` — агрессивный (как в ядре Mobius), нужен `aggroRange` > 0. Причина: было 3 агрессивные зоны из 802 — опасность дорог и выбор зон новичков не работали.
- 2026-11-07 — Core 07.11: флаг «в воде» бота сверяется с геометрией WaterZone каждый тик и сбрасывается, если воды нет; в настоящей воде > 35 с — SoE/unstuck. Причина: 349 смертей «убит сам собой» (утопление) за ночь, Coror 67 раз подряд в Дионе; источник утечки счётчика в ядре не найден — лечится в теле бота, ядро не трогаем.
- 2026-11-07 — Шмот по плану класса (`kb\class_gear.json`: 14 ролей, 31 профа, 6 ступеней NG–S): оружие по P.Atk/M.Atk роли, а не по цене; сет роли грейда — бонус; до 2-й профы роль — по призванию. Причина: пользователь («маги — магическое, воины — воинское, по профе»), маги покупали Priest Sword.
- 2026-11-07 — Вещи петов и мобов (`for_npc`) убраны из gear.json и ГМ-шопа, бот их не надевает и снимает. Причина: Canine/Wolf's/Hatchling's надевались сотни раз.
- 2026-11-07 — 2-я профа копится только после оружия грейда уровня; 1-я — покупается, как только взнос в сумке (квесты профы — пока денег нет). Цены проф — в `life.ini` (ProfessionFee1/2), по умолчанию 50 000 / 1 000 000. Причина: 1 636 походов «копит на профу» при оружии NG на 40+, 1-я профа на 30–44.
- 2026-11-07 — Уровень зоны охоты = уровень − отставание шмота (оружие −5 за грейд, броня −2, до −12); у лидера пати — по худшему в пати. Место, где умер 2 раза (не квест), бросается на час. Причина: GEAR в 75% смертей, 2 976 смертей за 10 ч.
- 2026-11-07 — Пати ботов: вступают только те, кто в 3 мин дороги; взаимный ассист разрывается сразу; пати/ассист без опыта 5 мин — бот уходит из группы. Причина: Kirek↔Elos 77 мин, Fenard↔Dimix 60 мин, 109 «не смог добраться до группы».
- 2026-11-07 — Окно ГМа — домашняя страница Alt+B для ГМа (обёртка обработчика Home доски, без правки ядра), инвентарь — сетка иконок как Alt+V (клик снимает/надевает). Причина: пользователь.
- 2026-11-06 — Core 06.11e: «кто кого бьёт» — по цели атаки ИИ моба, не по `getTarget()`. Причина: моб ближнего боя таргет себе не ставит — отпор, паника и «не красть мобов» молчали.
- 2026-11-06 — Встреча двух ботов — один объект `AiMeet` на обоих (оба идут, бой и помощь по дороге, трейд только вне боя), донор занят до конца. Причина: Peros стоял, Iska умер у него на глазах.
- 2026-11-06 — Обход агра — мягкая цена в A* (+3 клетки за клетку в круге), не стена. Причина: где обхода нет, бот всё равно должен пройти (и отбиться).
- 2026-11-06 — Окно ГМа — на Community Board, подписи английские, тексты ботов транслитом; `admin_aibot` записан в AdminCommands.xml без подтверждения. Причина: окно 280, нет кириллицы, попап на каждый клик.
- 2026-11-06 — Фаза 2b (пользователь + квиз): злые боты (PREDATOR) могут PK любого игрока (`PkPlayers = any`); PvP по договорённости — до смерти; дуэли и PvP — редко, по характеру. Вызов игрока на дуэль боту — крючок H6 (бот без клиента не ответит на окно).
- 2026-11-06 — Реагр в пачке: воины (агро-скилл, иначе урон) первыми бьют моба на саппорте/маге; в PvP пачка смелее (трусы тоже отвечают). Маги и саппорты не тянут агро.
- 2026-11-06 — Фаза 2 (пользователь): с 20 ур. боты сами собираются в пати, когда соло плохо (смерти/побеги, медленные убийства), по характеру и выгоде; держатся 1–3 ч и торгуются за продление. Код решает и считает (подбор, выгоду, торг), модель только говорит. Причина: торг и подбор в 4B давали бы выдуманные числа и циклы (урок R4-fix3: факты говорит код).
- 2026-11-06 — Бафы 2 ч — через `EnableModifySkillDuration` ядра, а не правкой XML скиллов (обратимо, одна строка в Player.ini). Песни/танцы — без изменений.
- 2026-11-06 — Встреча с игроком — у телепортиста названного города, ≤ 10 мин по планировщику; не успевает — честная причина, город ближе и предложение от другого бота.
- 2026-11-06 — Core 06.11b: путь по геодате ищет сам модуль (`AiPath`, A* генератора дорог без лимита ядра, с закрытыми дверями) — для любой цели до 14 000, хоп-планировщик и дороги остаются запасом. Причина: прогон 06.11 — 1 266 «NO WAY», 1 492 «cannot get onto the road», 88 брошенных квестов; харнесс на реальной геодате нашёл путь в 192 из 204 таких случаев (94%).
- 2026-11-06 — NPC клан-холлов (менеджеры, дверники, всё в ClanHallZone) не ищутся ботами. Причина: «склады» Black/Horner за закрытыми дверями — 7 ботов стояли в дверях до 85 мин.
- 2026-11-06 — SoE 10 с, /unstuck 20 с — настоящее чтение (бот стоит, игроки видят каст), в город далеко (> 2 500) — только SoE / /unstuck, не пешком (пользователь). Убегающий от мобов читает SoE, когда отстали (до 45 с бега).
- 2026-11-06 — Самохил только при HP < 65% и не чаще 6 с (ниже 30% — без паузы); лечилки и крафт убраны из авто-бафов. Причина: Self Heal в авто-бафах кастовался каждые 10 с (662 старта автоплея).
- 2026-11-06 — Навыки ИИ (пользователь): модель пишет программу из 16 действий игрока (`AiBehavior`), код проверяет и исполняет; хранится в `learned_skills.json` для всех. Кода модель не пишет.
- 2026-11-06 — Ядро (пользователь: комплексно): одна цель за раз + детектор качелей, квест не бросается (лестница помощи с разведкой, деньгами от ботов и разбором моделью), решения на быстрой модели, траты по роли. Причина: прогон 06.11 — циклы на мосту, 10 брошенных квестов, 0 стратегий от модели, маги без SpS.
- 2026-11-06 — Брокер сообщений (RabbitMQ/Kafka) и NoSQL не нужны: узкое место — скорость модели, а не передача задач; вместо этого приоритеты и отдельная «дорожка решений» в AiLlm. Причина: один процесс Java на ноутбуке.
- 2026-11-06 — Характер (route QUESTS/GRIND) влияет только на мелкие квесты; выгодные и квесты новичка делают все (пользователь).
- 2026-11-06 — N1c (пользователь): старые боты — не только архив, а «предки»: новый бот знает 1–2 из них как родню/знакомых по рассказам; в промпт — одна строка всегда, рассказы — только при упоминании. Причина: живая память мира без раздувания промпта у каждой реплики.
- 2026-11-06 — N1b: новое поколение ботов вместо старых (пользователь: проверить с 1 ур., не теряя выученного); общее знание (дороги, ловушки, навыки, хроника) отделено от личного (память персонажа — в архив); 31 вторая профессия по кругу, чтобы был каждый класс. Причина: старые боты застряли на разных стадиях, по ним не видно, справляется ли бот с начала.
- 2026-11-05 — Работу ведёт Claude Opus (вместо Sonnet); сначала надёжность (N1–N6: бот сам развивается ночь без присмотра), потом новые системы. Причина: ночь 30–31.10 — 13 из 19 ботов стояли 7–15 ч, профа у 4 из 19.
- 2026-11-05 — N1: страховка от застревания общая (сторож прогресса в AiBot), а не в каждом модуле; ловушки на дорогах — данные для всех ботов. Причина: застревания были в походе, охоте, квесте и падении в яму — частные проверки каждый раз что-то пропускали.
- 2026-10-30 — R5-W/S/K одним диалогом (пользователь: «сделаем всё»): граф мира со всеми телепортистами и цепочками вместо «одного ГК в 10 000»; действия игрока — примитивы ядра (клик NPC, кнопки окна через крючок H5, надеть/использовать/скилл/атака/подбор/эмоции), навыки — файлом `kb\actions.json` (индекс в промпте, карточки по реплике), выученные навыки — цепочки тех же действий (модель не пишет код); l2db.ru — разовая выгрузка прохождений квестов на ПК, веб — запасной вариант. Причина: Ignos не смогла ни надеть меч, ни зайти в Elven Ruins, а телепорт туда был в данных.
- 2026-10-30 — R4-fix3: CharInfo ботам шлёт модуль (ядро не шлёт игроку без клиента); факты в просьбах и про квест — кодом, модель только «голос»; уроки — только из учащих слов; STAY с концом; квесты со спавном от скрипта — бить «родителей». Причина: рывки, враньё про квест/дорогу, «стоит как дура».
- 2026-10-30 — R4-fix2b (пользователь): побег — сначала бег от мобов, потом SoE, без SoE — /unstuck; смерть сначала разбирается (AiCoach: причина → исправление → мобы послабее → только потом бросить), фоновая модель разбирает только бота, который не справляется; банки/заряды срочно — только если умер без них; копилка тратится на шмот (NG → D → C, B+ — R5); ГМ-шоп NG–C за полцены + заряды NG–C; адена x25, квесты x2.
- 2026-10-30 — R4-fix2: выживание кодом, а не моделью (атакующий первым, начатого моба не бросать, +2 ур. вместо +4, паника с SoE, смерти на месте квеста, осторожность). Причина: 119 смертей за 40 мин; модель 4B не может управлять боем.
- 2026-10-30 — Штраф смерти снимается свитками Scroll: Recovery у бакалейщика, а не у Black Judge. Причина: Judge только в 3 местах, свитки — в каждом городе.
- 2026-10-30 — Нужды бота считает код («Нужна помощь» в промпте), модель только формулирует просьбу; сам просит в крике не чаще раза в 20 мин. Причина: пользователь хочет, чтобы боты просили помощи конкретно (деньги / проводить / пати), а модель сама этого не делала.
- 2026-10-30 — Один запрос модели на бота по репликам игрока; новые реплики ждут и отвечаются вместе. Причина: три одинаковых ответа Oleok и ответы через 40–200 с.
- 2026-10-30 — R4-fix: две модели (чат 4B GPU :8080, фон 8B CPU :8081), ответы потоком (SSE) — чтобы реплика игрока могла оборвать фон. Причина: прогон R4 — 8B на всё = 53–105 с на ответ, фон 11 мин держал очередь; пользователь — «приоритет игрока абсолютный». Решение по моделям пользователь не дал — взят план из STATUS.
- 2026-10-30 — R4-fix: короткие команды распознаёт код (без модели), модель только отвечает. Причина: «стой»/«иди за мной» не выполнялись из-за очереди.
- 2026-10-30 — R4-fix: новый файл `AiLearned` (выученные дороги, общий бан, тупики) — данные без ядра; координаты даёт AiMove. Причина: знание дорог общее для всех ботов, а AiMove (тело) уже 570+ строк.
- 2026-10-30 — R4-fix: бот учится дороге только к NPC (после 2+ неудач или из бана) и к тупикам, не на каждом заборе. Причина: иначе маршрутов тысячи, и они хуже графа дорог.
- 2026-10-30 — R4-fix: свой поход в город — только по нужде (банки/заряды/сумка), остальное попутно. Причина: лог R4 — походы ради «Soulshot x3» и кольца.
- 2026-10-30 — R4-fix: крючок H4 (трейд к боту) — бот только принимает подарки, сам через окно трейда ничего не отдаёт. Причина: U6 «дать денег на телепорт»; торговля бот↔игрок — по-прежнему лавками.
- 2026-10-30 — R3: квест бот проходит как игрок — шаги из журнала клиента, мобы из скриптов, диалог «кликами» по ссылкам через `Quest#onTalk/onEvent`, без кода под каждый квест. Причина: 344 квеста, модель игру не знает; журнал клиента официальный и даёт цель/точку/счётчики по cond.
- 2026-10-30 — R3: `AiQuest` — файл «тела» (вызывает API скриптов ядра), данные отдельно в `AiQuestPlan`. Причина: диалог и смена класса возможны только через ядро; правило 2.3 расширено.
- 2026-10-30 — R3: профа «заработать или купить» — по сравнению цены с аденой, которую бот наохотил бы за время квестов (и хватает ли адены с резервом); решение раз на ступень, через 4 уровня без доказательств — покупка. Причина: C3 (платный менеджер) + пожелание «квест vs купить по времени/адене».
- 2026-10-30 — R3: спойл — попытка считается по откату скилла (настоящий каст), а не по приказу. Причина: лог R1 — 4 приказа за 1,2 с на бегу, ни одного каста; гипотеза про magicLevel не подтвердилась (шанс ~98%).
- 2026-10-29 — Копилка: 40% свободной адены (после резерва на дорогу) на склад при каждом походе в город, трата — только на крафт. Причина: пользователь — с 70% на соски бот никогда не соберёт на крафт.
- 2026-10-29 — Серия R3–R5 + боёвка отдельно (C); 10 бафферов — с 1 уровня, с призванием; котовод/коневод целятся в 56 ур. (Feline Queen / Unicorn Seraphim). Рефлексия и память уроков — позже.
- 2026-10-29 — R1: дороги — данными (`kb\routes.json`, A* по геодате в облаке без лимита ядра), а не поиском пути в игре. Причина: путь ядра ~3500 ед., граф — 4071 узел, Дейкстра на ходу <1 мс.
- 2026-10-29 — R1: «в зоне» = рядом со стоянкой мобов (реальные спавны вне городов), а не в круге зоны. Причина: круг #21 накрывал Орк-таун, 11 мин простоя.
- 2026-10-29 — R1: сначала резерв на ГК до следующей зоны, потом расходники; соски — на 2 часа охоты. Причина: Jorka потратила 6712 из 6715 на соски и не смогла заплатить 960.
- 2026-10-29 — R1: спойл — отдельный рефлекс 300 мс (`AiReflex`), а не тик 3 с. Причина: 6% заспойленных; у Spoil откат 10 с, повтор — после отката.
- 2026-10-29 — R1: плата ГК в выборе пути = 1 ед. пути за 1 адену. Причина: без неё «богатый» бот летел бы за 18 000 ради чуть более удобной зоны.
- 2026-10-29 — Знания R2 берутся из клиента пользователя (`l2text` + `*-e.dat`), а не из скачанных вики: официальные тексты Interlude, лежат у пользователя, совпадают с хроникой; сайты из облака недоступны, а цифры дропа/спойла для сервера точнее в datapack. Вики — только сленг и названия квестов.
- 2026-10-29 — Сленг: словарь руками (`glossary_src.txt`) + генератор, который ставит id только из KB; неоднозначные термины («мифрил», «спс», «ДК») не расширяют поиск, модель видит все значения.
- 2026-10-29 — Отдельного `learned_terms.txt` нет: «выученное» = общий `web_cache.txt` (уже ищется kb); Claude переносит проверенное в словарь.
- 2026-10-29 — Гайд классу — данными: скиллы из дерева класса, шмот только «реально достать» (магазин/крафт/мультиселл), зоны клиента проверяются уровнем мобов datapack.
- 2026-10-29 — План v3 (R1–R8): знания (гайды, сленг, квесты, дороги) готовит Claude в облаке как данные, модель выбирает из вариантов кода и объясняет. Причина: 4B/8k не прочтёт вики и не знает игру; пользователь хочет меньше итераций и большой прирост в каждой.
- 2026-10-29 — Гайды классов допускаются из вики (решение пользователя), но в KB — пересказ и структура, не копия страниц; все ID — только из datapack.
- 2026-10-29 — Каждый релиз меряется `scorecard.py` по debug.log, цифры пишутся в STATUS.
- 2026-10-29 — I9: решения в разговоре принимает ЛЛМ (агент с инструментами kb/shop/status/web, план с аргументами), код только проверяет и исполняет, итог возвращается модели и игроку. Заменяет «LLM — речь и намерения из белого списка» (28.10). Причина: пользователь хочет, чтобы через ЛЛМ шло всё, а «хп банки» понимались по уровню и магазину, без жёсткой привязки к Lesser Healing Potion.
- 2026-10-29 — I9: сленг никогда сам не превращается в конкретный предмет — код отдаёт модели кандидатов, точное имя выбирает модель (shop/kb). Веб-поиск — DuckDuckGo HTML из Java (Docker у пользователя нет, SearXNG без Docker на Windows не поддерживается), запасной — Brave API; кэш в `web_cache.txt`.
- 2026-10-29 — I9: llama-server `-c 8192 -np 1 -fa on -ctk q8_0 -ctv q8_0`: агенту нужно ~3.5k токенов, KV q8 при 8k = столько же VRAM, сколько f16 при 4k. Модель остаётся 4B (VRAM 4 ГБ, 8B не влезает).
- 2026-10-28 — Сервер: L2J Mobius, хроника Interlude. В репозитории она называется `L2J_Mobius_CT_0_Interlude` (C6 = CT0). Бесплатный aCis не обновлялся более 2 лет.
- 2026-10-28 — Боты = настоящие `Player` без клиента, не встроенные FakePlayers Mobius (NPC в облике игрока).
- 2026-10-28 — LLM: llama.cpp + Qwen3-4B Q4_K_M целиком в VRAM (RTX 3050 Ti 4 ГБ). Решения в игре — код, LLM — речь и намерения из белого списка.
- 2026-10-28 — Документация ровно в 3 файлах; модуль ровно из 8 Java-файлов (лимит ~800 строк, деление по домену).
- 2026-10-28 — Всё ставится переносно в `tools\` (JDK 27, Ant), без прав администратора и без влияния на системные Java 8/17/21.
- 2026-10-28 — Установка ведётся скриптами в `setup\`, которые запускает пользователь; у Claude нет терминала на ПК, управление мышью ограничено.
- 2026-10-28 — БД: существующая MariaDB 12.0, отдельный пользователь `l2bot` с правами только на свою базу. Пароль генерируется локально, Claude его не видит.
- 2026-10-28 — Клиент не патчим: оригинальный клиент + запись в `hosts` (`l2authd.lineage2.com → 127.0.0.1`). Клиент пользователь добывает сам.
- 2026-10-28 — Работа по задачам в отдельных диалогах; передача контекста только через `docs/STATUS.md`.
- 2026-10-28 — База знаний генерируется только из datapack сервера (не из вики): совпадает с сервером, без авторских проблем.
- 2026-10-29 — KB: генератор на Python (stdlib) в облаке, JSON «запись на строку»; руками KB не правится — только генератор и `data/aibots/quests.json`.
- 2026-10-29 — Зоны охоты хранят значения на одно убийство; опыт/час считает AiBrain по скорости убийства бота.
- 2026-10-29 — Квесты разбираются эвристикой; что не извлеклось — флаги `unresolved`, ручная доработка только для нужных ботам квестов (этап 6).
- 2026-10-28 — Кастомное правило C1: Spoil и Sweeper у всех классов всех рас с самого начала, прокачка как у гнома. Для ботов и игроков.
- 2026-10-29 — Мат у ботов разрешён к месту, уровень задаётся в профиле бота. Концепция «живого» бота — ARCHITECTURE раздел 13.
- 2026-10-29 — Правила сервера C2–C6 (пользователь): ГМ-шоп до C без расходников, платный менеджер проф (3-я — только квестом), менеджер ивентов у каждого ГК, автоизучение без книг для всех, рейты x25 (адена x8, дроп/спойл ≈x5, квесты x3–x10). Штатный ClassMaster Mobius не используем (бесплатные ноблесс/клан/3-я профа через bypass).
- 2026-10-29 — Крафт у NPC (C7) идёт строго по `Recipes.xml`: у B/A/S рецепт — ингредиент и расходуется (так в датапаке Mobius), шанс — рецепта, провал = потеря материалов; комиссия падает с грейдом (якоря пользователя: ДБ/Аркана ~15 кк, части S ~2 кк, D ~200 к). NPC-код и боты используют одну функцию `AiSocial.craft`.
- 2026-10-29 — Торговля ботов — через личные лавки (механика игры, работает и с игроками, и бот↔бот), а не через трейд-окно; ТОП = 2 самых дорогих крафтовых предмета группы; мусорные части/рецепты продаются NPC сразу.
- 2026-10-29 — «Обучение» ботов = память + статистика + рефлексия на той же локальной модели (дообучение на ноутбуке невозможно) — ARCHITECTURE раздел 15.
- 2026-10-29 — Отладочный журнал ботов — отдельный файл и класс `AiDebugLog` (9-й файл модуля), включается/выключается без пересборки (`debug.ini`, `//aibot debug on|off`): подробный лог в основной лог сервера постоянно ел бы память/диск.

- 2026-10-29 — Свой поход бота в город — не чаще раза в час (правило пользователя); исключения: команда игрока, полная сумка/перегруз.
- 2026-10-29 — Зона, где бот умер 2 раза за 10 мин, запрещена на 30 мин. Причина: Oleok 16 смертей подряд на одном месте.
- 2026-10-29 — Агент I3: 3 слоя (рефлексы — код, цели — код, стратегия — LLM раз в 3–5 мин + события); знания через `kb_lookup`, а не дамп вики. Причина: 4 ГБ VRAM, ~8k контекста, одна очередь на 19 ботов.
- 2026-10-29 — Ходьба ботов только через `AiMove` (хоп ≤2500, проверка путём ядра, точка не обрезается заранее); `/unstuck` — не способ ходить в город. Причина: лог I1 (стены, вечный unstuck).
- 2026-10-29 — Модуль поделён: `AiMove`, `AiHunt` (тело, ядро разрешено), `AiTrip`, `AiMemory`. Причина: лимит строк и разделение «тело/решения».
- 2026-10-29 — LLM получает только факты (состояние словами + журнал событий) и правило «не утверждать несделанное»; план чистится кодом. Причина: «купил банки» без покупки.
- 2026-10-30 — R4 «Жизнь» одним диалогом вместе с C (пользователь: «всё вместе»); бафферы, торг бафами, бафы 2 ч и петы — R4b. Причина: личность и карьера нужны бафферам как основа.
- 2026-10-30 — Мир и сага пишутся Claude в `kb\world_lore.json` (имена богов — как в справке клиента), хроника и биографии растут через LLM на сервере. Причина: пользователь хочет единую фэнтезийную историю, а модель 8B не знает лора сама.
- 2026-10-30 — Очередь LLM с приоритетами (игрок → боты → фон, фон по одной задаче). Причина: 8B отвечает 10–25 с, игрок не должен ждать за фоном.
- 2026-10-30 — Промпт: общее (мир, правила, инструменты) сверху, персонаж снизу. Причина: кэш префикса llama.cpp при -np 1.
- 2026-10-30 — PK по умолчанию: только боты и игроки, которых бот ненавидит (`PkPlayers = grudge`, life.ini). Причина: ПК пользователя без повода может мешать игре; меняется одной строкой.
- 2026-11-17 — Сохранённый при выключении пет бота восстанавливает сам модуль (CharSummonTable), петы с откатом 6 ч, переросшие на 10+ ур., боты не зовут. Причина: 20 суммонеров 2 ч без петов; Kat 4 у Sorcerer ест 30 % опыта.
- 2026-11-17 — В ASSIST участник отдыхает рядом с лидером, бот-лидер ждёт уставших. Причина: пати магов без MP погибла целиком.
- 2026-11-17 — Любая фича и фикс — сначала квиз с пользователем (вопросы с вариантами), реализация сразу следом (правило пользователя, CLAUDE.md раздел 5).
- 2026-11-17 — GHP ботам бесплатно с 40 ур. (запас 1000, срочно < 50), игроку 2000 в ГМ-шопе; вес ×10000, 250 ячеек. Причина: пользователь, квиз.
- 2026-11-17 — Опыт в пати считается только в минуты общей охоты; без опыта бот просит 30 × адена моба за час, боты платят по роли и скорости, игрок — половину. Причина: Corix «выгодно» при 0 %/ч.
- 2026-11-17 — Пати ботов: лут «по очереди + спойл»; с игроком — его тип (хук H2b). Работа по квизу 17.11 разбита на 3 сборки: пати/банки → PvP за мобов → речь по лору.
- 2026-11-18 — Квест, на котором застряли 3 разных бота (тайм-аут шага / всех NPC спросил) за 6 ч, закрывается для всех на 24 ч, застрявший на этом шаге бросает его сразу. Причина: прогон 18.11 — 36 % времени ботов на квестах, сдано 5; #115 — 19 %, 0 сдач.
- 2026-11-18 — Цены B на Рынке = 2× соседнего C (множитель B как у C, 0,8 от справочной); A / S — по якорям x25. Решение пользователя (квиз 18.11).
- 2026-11-18 — Член пати бота-лидера, который минуту не в бою, бьёт свободного моба рядом (не хил/баффер, не уставший). Причина: пати стояла 22 % времени.
- 2026-11-18 — Порядок по квизу 18.11: ремонт по прогону (Core 18.11) → речь и память персонажей («живые разговоры») → кланы и войны кланов. Спеки пользователя — в разделе Core 18.11.
- 2026-11-18 — Прошлое бота — досье из библиотеки Claude (`kb\bio_library.json`), не текст модели: факты правдивы и разные у всех, модель только озвучивает. Причина: 8B писала однообразную муть с выдуманными местами; пользователь выбрал «я пишу основу».
- 2026-11-18 — Беседа и дело — разные промпты: болтовня без инструментов и действий (4B не делит внимание), просьба — агент. Решение пользователя (квиз 18.11).
- 2026-11-18 — Реплика бота — сообщения по 105 знаков (лимит строки игрока в Say2), до 5, с паузой набора. Решение пользователя.
- 2026-11-18 — «Клан-яйца» — предметы, нужные клану для нового клан-скилла (пользователь 18.11).
- 2026-11-20 — Core 20.11 «ЛЛМ легче» (квиз 20.11): 100 % ЦП — от хроники: каждая глава 8B (промпт ~11 тыс. знаков, чтение ~7,7 ток/с)
  не успевала за 600 с, бросалась и сразу просилась снова — с 19.11 06:00 ни одной главы, разбор смертей стоял («background busy»). Решения
  пользователя: хронику починить и замедлить (драка = одно событие, глава не чаще 30 мин, промпт вдвое меньше, без повтора названий, без глав без героев);
  стратегия по событию (раз в 2 ч, на старте разнести по часу); 8B — 3 потока и «ниже среднего», 4B — 2 потока (обычный приоритет: ответ игроку не ждёт ЦП),
  кэш промптов 4B 2 ГБ (было 8, окно ~9 ГБ ОЗУ); таймаут фона 1200 с. Запуск ЛЛМ батником — не трогать (утром стартовали обе).
- 2026-11-19/20 — Core 19.11c «бой по гайдам» (квиз 19.11): шанс дебафа / нюка — по формуле ядра на эту цель, пробовать от 5 %, сильный контроль —
  разок за бой; цель в Трансе / сне не бьют — другие вешают дебафы без урона; Транс только PvP и NPC осады; потолок шанса 25 % в Player.ini оставлен;
  хил под атакой — к своим + контроль, своих нет и враг сильнее — бег / SoE; тактики — файл `kb\class_tactics.json` + исполнитель; кайт по дальности и
  скорости (Dash, укрытие от лучника для ближних); фокус по гайдам (Бишоп, после реса снова; хилы; Овер; …); в сборку — роли на осаде, сон / корни на аддов
  в PvE, CP-банки ботам (бесплатно в ГМ-шопе), даггеры: спина и сброс таргета, Овер ныряет в толпу с печатями, Бишоп его хилит; проигрыш — оценка сил +
  характер, часть ботов не отступает вовсе, хилы всегда осторожны, за спинами, большая часть группы — в радиусе масс-хила.
- 2026-11-19 (день) — Core 19.11b по спеке квиза: гиды у жрецов, Mammon в Гиране, запись / камни / АА / подземелья ботов, Фестиваль Тьмы, манор;
  кнопка смены периода — через хук ядра H9 (смена вручную без хука оставила бы вторую цепочку смен периода). Краш клиента на странице сторон осады
  (`<tr bgcolor>`) — строки отдельными таблицами.
- 2026-11-19 — Квиз «бой и Семь Печатей» (6 раундов, спека `claude/combat_sevensigns_spec_2026-11-19.md`): бой — списки скиллов по классам + правило силы
  (без «нубских»), маги держат дистанцию и в упор бьют быстрым ближним (Aura Flare / Flash), кайт в PvP и PvE, ближники — рывки и контроль без вечной погони,
  даггеры — со спины, пет главный (физ. пету — бафы воина, маг. — мага; «баф» = фулл с сонгами / денсами), некр — Transfer Pain в бою, фокус пати хил → маг →
  … → танк и защита своего хила, убитый лежит и ждёт реса, свитки реса 20–30 перед осадой / РБ (сокланы скидываются), заряды бесплатно до 10 000, игроку — очень
  дорого; списки — «делай сразу + таблицу, потом поправлю»; порядок — сначала бой. Семь Печатей и манор (Core 19.11b): цикл как в игре + кнопка ГМа, сторона по
  характеру с перевесом проигравшим, без ограничений, все с 20 ур. часть времени; телепорты бесплатно у жрецов (некрополи / катакомбы — разные НПЦ, доступ по
  правилам печатей); выход SoE или unstuck; Merchant / Blacksmith / Black Marketeer of Mammon в Гиране всем всегда; АА — распечатка A → заточки и кристаллы →
  расходники жреца → услуги кузнеца, лишнее на Рынок ×3 (через сутки ×1,5); камни по характеру, себе ≥ 50 %; Фестиваль Тьмы — в этом блоке; манор — лорды-боты
  сами, у NPC-замков стандарт, сеют все с семенами своих земель, урожай — манору / на награду / на Рынок / крафтерам клана. Решения пользователя.
- 2026-11-18 (вечер) — Квиз по прогону 18.11 (2 раунда): торговый чат — на каждого бота по одному WTS (самый дорогой лот Рынка) и одному WTB (самое
  нужное) не чаще раза в 15 мин, лавок в Гиране больше нет, «Куплю бафы» — не чаще раза в 5 мин; гербы кланов ботов — сразу при основании, герб альянса — когда
  он есть; SoE / unstuck — по ситуации (бежит от смерти — дочитывает, иначе бой сбивает чтение); пока часть пати сидит — все бодрые бойцы и маги тянут по 1–2 моба
  к лагерю, сидит хил — по одному и осторожно; панель — setup 13 + проверка окна в сборке 09; отладка осады — старт сейчас, владелец и стороны по выбору,
  короткая осада + лог. РБ — по уровневым группам клана (одобрено). Решения пользователя.
- 2026-11-18 — Кланы, квиз №2 (6 раундов): на РБ 40+ — полный C с бижутерией, 52+ — B, 62+ — A (танк и урон; хилы на грейд ниже); пачки по силе РБ в
  настоящем CC; эпики — всеми кланами (зовёт сильнейший, перемирие на бой, дроп без защиты, драка); помощь — без клана, союз, друзья, живые, доля по жребию,
  помощники всегда отдают; варовцы на ~1 из 4 рейдов (увидели / слухи), план каждый раз свой; холл — бафы, телепорт, сбор; наёмники — как в игре; Gemstone C
  ботам бесплатно, не продают, ≥ 500 у главы; живым сокланам бафы бесплатно; гербы по эталону клиента, по нраву и народу, герб альянса, смена при событиях;
  тактики 4 эпиков + 11 РБ; квесты 508 / 509 — как есть. Решения пользователя.
- 2026-11-18 — Кланы (10 квизов, спека `docs/clans_spec_2026-11-18.md`): 4–6 кланов растут сами, 20–30 % ботов без клана; вход / выход / создание без интервала;
  6/7/8 уровень — 15/25/35 человек; репутация ×5 везде, замок 5000, Аден и Годдард 25 000; клан-яйца и предметы уровня 1→5 — бот-шоп по 500к; взносы 5–20 % по
  характеру, каждое накопление с целью; офицеров ≥ 2, голос у каждого, ничья — глава; вары с 7 человек, мир — переговорами в общем чате; альянс ≤ 2 клана;
  осада — каждый день один замок в 20:00, стража под атакующих; РБ всей пати по гайдам, Бишопам зелья маны 20к (только РБ / осада); мелкие эпики — уровень 80;
  холлы — аукцион; английские имена; PvP / PK таблица. Решения пользователя.

## Итерации по отзыву пользователя (2026-10-29, после игры с ботами)
Правило: одна итерация = один диалог; в начале читать только этот раздел + нужные файлы модуля; минимум лишних действий.
Гипотезы причин — проверить в начале итерации по логу, не чинить вслепую.

- [~] I0. **Отладочный журнал** (2026-10-29, сделано, не проверено в игре): `AiDebugLog.java` + обёрнутые вызовы во всех файлах модуля.
      Файл `server\game\log\aibots\debug.log` (каждый запуск — новый, прошлые `debug.1.log`...). Включён по умолчанию (`debug.ini` Enabled = True).
      Категории: STATE (каждый тик 3 с), MOVE (точка, хоп, точка геодаты, CLIPPED/BLOCKED), STUCK (хочет идти, но стоит ≥2 тиков), IDLE (стоит без цели ≥15 с),
      ZONE, HUNT, COMBAT, KILL, DEATH, TELEPORT (откуда→куда и причина), LEVEL, EQUIP, MODE, PLAN, TRIP (каждый шаг похода, пауза из-за боя/пати), NPC (найден/НЕ найден),
      SHOP, WH, CRAFT, MARKET, CHAT (вход/выход, кто слышал), LLM (полный промпт, сырой ответ, время, заготовки), PARTY.
      Выключить: `//aibot debug off` (сохраняется) или `Enabled = False` в `server\game\data\aibots\debug.ini`.
      Файлы модуля переросли лимит 800 строк (AiBot ~1320, AiGoals ~1150, AiBrain ~930, AiBotManager ~830) — делить по домену в одной из ближайших итераций (I1 трогает AiBot/AiGoals — там же).
- [~] I1. **Движение и «тупняк»** (2026-10-29, сделано по debug.log игры 15:53–16:15; код собран javac в облаке, движение проверено
      симуляцией `GeoSim` на реальной геодате — 14 из 14 маршрутов из лога доходят; в игре — ждёт теста). Причины по логу:
      1. «Мигает/тпшится» (Jorka, Ralard, Galus, Perka — 250+ телепортов каждый): шаг похода ESCAPE без SoE делал `/unstuck` каждые 3 с,
         а ближайшая точка рестарта — та же стартовая площадка новичков (не город, `nearestTown` < 0) → вечный цикл 150 с.
         → SoE один раз, иначе пешком до ближайшего города; `/unstuck` только если дороги нет.
      2. «Упёрся в стену / смотрит в стену» (Rusos, Alex, Ignos 20 мин, Kirok, Silion, Valar, Silok): `moveTo` обрезал точку хопа
         `getValidLocation` ДО приказа → ядро шло к стене и не искало путь («CLIPPED, NO PROGRESS POSSIBLE» 5496 строк).
         → `AiMove`: точка не обрезается, хоп проверяется `PathFinding`, обходы, кольцо вокруг NPC, сторож с `BLOCKED`.
      3. «Не находит торговца» (Kirok: Herbiel в 2698): поиск видимых объектов ядра охватывает ~2000–4000 → `findNpc` ищет по всему миру.
         Manor Manager принимался за торговца → хлам продаётся только NPC из списка продавцов расходников.
      4. «Бьёт гремлинов 1 ур.» (Jorka 10 ур.): в ASSIST автобой бил всё вокруг; Admin телепортировался — Jorka 2 мин «догоняла» его
         за 356 000. → ASSIST дерётся только с угрозами, игрок дальше 6000 = вернуться к своим делам; в HUNT бот сам выбирает цели
         −5…+4 от своего уровня (слабые — только если бьют).
      5. «Ignos исчезла» — не исчезла: LLM дала план [ASSIST, HUNT_HERE], бот вышел из магазина бить Elder Keltir за 1700.
      6. Поход в город теперь ждёт, пока бот отбивается (раньше в бою стоял без автобоя), и пока бот в ASSIST/FOLLOW (таймеры не истекают).
      Файлы: новые `AiMove`, `AiHunt` (из AiBot), `AiTrip` (из AiGoals), `AiMemory`; правки `AiBot`, `AiGoals`, `AiBrain` (исключения зон,
      `nearestTownAnyDistance`), `AiData.isSupplySeller`, `AiSocial.findNpc`. Проверить в игре (debug.log): нет серий `TELEPORT ... unstuck`;
      строки `MOVE ... -> hop ... (path N nodes)`; `ARRIVED`; `STUCK ... BLOCKED` редко и после них `UNREACHABLE`/новая зона;
      боты из стартовых площадок доходят до деревни и покупают (`SHOP ... bought`); после «подойди» бот не бьёт мобов, пока на тебя не напали.
- [~] I2 (часть, 2026-10-29). Найдено по логу: модель отвечала (не заготовки), но в промпте было «режим: HUNT» → «я тут охочусь»,
      хотя бот стоял у стены; Rusos «купил 2 банки» — не покупал (действия «купить» не было, а модель не знала, что в сумке);
      повторы одних и тех же фраз; к каждому ответу план ASSIST/FOLLOW/SIT; Alex отвечал на реплики, адресованные Rusos.
      Сделано: состояние словами (`AiMemory`: что делает, «застрял», NPC и игроки рядом, сумка) + журнал реальных событий; правило правды
      в промпте; новое действие `buy_supplies` (поход за покупками, в журнал — что купил или «ничего не нужно»); чистка плана (`AiGoals.setPlan`);
      анти-повтор (повторная генерация); фокус разговора (реплика без ника — названным последними). Остальное из I2 (характер, память
      разговоров, длинный контекст) — в I2 / J.
- [~] I8. **Тест I1 по debug.log 16:59–17:14 (19 ботов) и починка** (2026-10-29; модуль собран javac 21 в облаке против Mobius a4c31517 — 0 ошибок; в игре — ждёт теста).
      Тест 17:30–17:35 не в счёт: `setup\09` последний раз запускался в 16:54, сервер работал со старым кодом (SHOP по-прежнему падал молча).
      Итог теста: серий unstuck-телепортов больше нет (17 телепортов за 14 мин против 250+), ходьба по хопам работает. Но время ботов:
      поход SHOP 47%, ходьба 17%, бой 12%, ESCAPE 8%, склад 7%. 0 покупок за весь лог; 44 таймаута SHOP, 7 — WAREHOUSE_IN.
      Причины (проверено по коду):
      1. `AiTrip.find(me, filter)` вызывал сам себя → StackOverflowError на каждом тике шагов SHOP/GM_SHOP/WAREHOUSE/CRYSTALLIZE/CRAFT/TRAVEL(ГК).
         Это `Error`, а `AiBot.tick` ловит только `Exception` → в логе пусто, бот стоит 150 с до таймаута, потом новый поход через 90 с.
         → `find` вызывает `AiSocial.findNpc(me, NPC_SEARCH_RANGE, ...)`; радиус 4000 → 9000 («рядом с городом» = до 6000 от ГК).
      2. Правило пользователя: свой поход в город — не чаще раза в час (`TRIP_MIN_INTERVAL_MS`). Исключения: команда игрока (`buy_supplies`)
         и полная сумка / перегруз (`snap.full()`). В логе: `trip wanted (...) but the last one started N min ago`.
      3. Oleok (ур. 1) 16 раз умер от Kasha Wolf в одной зоне, Rusos 3 раза от Werewolf Hunter. → `AiHunt.onDeath`: 2 смерти в зоне
         за 10 мин → зона запрещена на 30 мин (`ZONE ... DEADLY`); двойной отчёт ядра об одной смерти (<3 с) считается одной.
      4. Боты 10+ уходят пешком за 20–37 тыс. (Jorka, Rusos, Ignos): проверено на `hunting_zones.json` — у стартовых деревень нет зон 10+;
         вес расстояния менять бесполезно (с 1/3000 Jorka ушёл бы бить мобов 7 ур.). Нужны переезды через ГК → задача A2.
      5. LLM работала (Qwen3-4B, 2–6 с на ответ), но только в чате; три одинаковых ответа подряд, путает ники (Valra/Valar) — в I2.
      Проверить в игре: строки `SHOP at ...`, `bought`, `WAREHOUSE_IN: N item(s)`, нет `TIMEOUT step SHOP`; походы раз в час; `DEADLY`.
- [~] A2. **Переезды через ГК к месту охоты** (2026-10-29; собрано javac в облаке, решения проверены на `travel.json` + `hunting_zones.json`; в игре — ждёт теста).
      Факт (travel.json): прыжки город→город стоят 18 000–46 000 (у ботов 150–6700), но ГК продаёт дешёвые прыжки к местам охоты
      (Talking Island: Obelisk of Victory 470, Elven Ruins 830). `AiBrain.bestWay`: пешком напрямую или «дойти до ГК ближайшего города
      (≤8000) + один прыжок (оценка 2000) + пешком от точки», если хватает адены с запасом 100 (`TRAVEL_RESERVE`).
      `chooseZone(..., adena)` сравнивает зоны по этой цене пути; `AiHunt.gatekeeperTravel` идёт к ГК и платит (`payAndTeleport`).
      ГК недостижим / не смог заплатить → 10 мин пешком. Прогон на данных лога: Rusos 22 366 → 13 464 (Obelisk of Victory 470),
      Ralard 25 720 → 8 923 (Dark Forest 890); Kalion (576 адены) — Obelisk 470. Многоходовые маршруты город→город для ботов
      с большой аденой — позже (дорого на низких уровнях). Проверить в логе: `ZONE ... at gatekeeper ...: teleport to`, `TELEPORT gatekeeper`.
- [ ] I2. **Разговор = настоящая LLM** (6): проверить, что отвечает модель, а не заготовки (`AiLlm: llama-server is not running` в логе → заготовки); переписать промпт: характер, память последних разговоров, состояние, контекст места; длиннее контекст; без шаблонных фраз.
- [ ] I3. **ИИ-агент с инструментами и обучением** — подробный план v2 (2026-10-29) ниже, после списка итераций.
      Старая формулировка (7, 13, главное пожелание): вместо 11 фиксированных действий — инструменты, которые LLM вызывает по шагам (план → действие → результат → следующий шаг):
      `go_to(npc|player|place по имени)`, `invite_party`, `follow`, `attack`, `talk_npc`, `take_quest`, `kb_lookup(квест/предмет/NPC)`, `buy`, `trade`, `say`;
      после выполнения бот спрашивает «получилось?», при «нет» — спрашивает что не так и запоминает поправку;
      `data/aibots/memory/skills.md` (общий, по категориям) + уроки по ботам — подставляются в промпт; поиск NPC/мест по имени через KB (npcs.json) + синонимы/транслит.
- [ ] I4. **Бой как у игрока** (9, 10): самозащита и PvP-режим при нападении; зов на помощь ближайших ботов (помогают по характеру/отношениям); дуэли; хил с ≤60% HP с перерывами на контратаку, отступление от сильного; дебафы; роли (блок B).
- [ ] I5. **Трейд и дуэль с игроком** (8): крючки ядра на запрос трейда/дуэли к боту (H4/H5), решение принимает бот (LLM + цены AiBrain).
- [ ] I6. **Проверка экономики** (11, 12): уже в коде (крафтеры, цели крафта, склад, рынок) — проверить по логу, что после пересборки боты это делают (`now works towards`, `goes to town`, `at <крафтер>`); если нет — чинить.
- [ ] I7. **Квесты** (блок F): разведка l2wiki → `kb\quest_plan.json` → движок (использует инструменты I3).

- [~] I9. **Агент с инструментами + починка по debug.log 17:52–18:07** (2026-10-29; собрано javac 21 против Mobius a4c31517 — 0 ошибок;
      поиск KB проверен на реальных kb\*.json; цикл агента проверен с имитацией llama-server (lookup → ошибка плана со списком
      кандидатов → исправленный план → отчёт); в игре — ждёт теста). Что было в логе (проверено):
      1. Ignos «купила» хп — неправда: шаг `BUY_SUPPLIES` без аргументов запустил обычный поход, она купила SoE x2 + 431 соску на 3017 из 3022 адены,
         зелья не покупала; модель не знала итога. 2. Склад `deposited 0/1` — не хватило 30 адены на сбор. 3. `HUNT_HERE` перезаписал дом → `GO_HOME` вёл на точку охоты.
      4. Valar/Serra 11 мин стояли в Орк-тауне «внутри» зоны #21 (радиус 6553 накрывает город, мобы внизу недостижимы), Jorka бегала по городу, Zarard 14 мин «шёл» в свою же точку (MP 2/102). 0 убийств у всех четверых.
      Сделано: агент-цикл (ARCHITECTURE 16: `AiKb`, `AiTools`, `AiWeb`, `AiErrand` + правки `AiLlm`, `AiGoals`, `AiBotManager`); действия buy/restock/deposit/withdraw/go_to/go_town с аргументами;
      итог поручения → журнал + сообщение игроку; бюджет похода (соски ≤70% свободной адены после резерва на склад/ГК); лог причины отказа склада;
      HUNT_HERE не трогает дом, GO_HOME → текущее место охоты; пустая зона 90 с → бан 15 мин; «замёрзший» приказ движения сбрасывается; маг без MP садится.
      `//aibot kb <текст>`, `//aibot web <текст>` — проверить базу и поиск прямо в игре. `llm\start_llm.bat`: 8k контекста.
      Проверить в игре (debug.log): `TOOL SHOP/KB(...)`, `PLAN ERRORS`, `step START BUY(Lesser Healing Potion x2)`, `errand BUY: DONE купил ...`,
      `report to Admin`, в чате бот сообщает настоящий итог; `deposit STOPPED ... adena`; `EMPTY for this bot`; `FROZEN`; `out of MP - sits`; `//aibot kb хп банки`, `//aibot web <вопрос>`.
      Не сделано: пути из Орк-тауна (зоны недостижимы по геодате — теперь бот уходит из пустой зоны, но может перебирать недостижимые), стратегия ЛЛМ для всех ботов (I3.1b), гайды (I3.2).

### I3 v2 — бот как самостоятельный игрок (пожелание пользователя 2026-10-29: «не бегающий скрипт, а думающий персонаж»)
Ограничения железа (проверено): Qwen3-4B Q4 в 4 ГБ VRAM, одна очередь, ~2–3 с на ответ → ~20–25 запросов/мин на ВСЕХ ботов;
окно контекста ~8k токенов. Поэтому l2wiki целиком «в память» модели не влезет (это миллионы токенов) и модель не может управлять
боем покадрово. Решение — 3 слоя:
1. **Рефлексы (код, каждые 3 с, без LLM):** бой, скиллы, банки, хил, отступление, ходьба, лут. Так же играет и настоящий игрок «руками».
2. **Цели (код):** выполняет одну текущую цель из набора инструментов и сообщает результат («дошёл», «умер 2 раза», «не хватило адены»).
3. **Стратегия (LLM):** раз в 3–5 мин на бота и по событию (ап уровня, 20/40 ур., смерти, просьба/совет игрока, цель выполнена/провалена)
   получает: состояние, гайд своего класса, уроки из памяти, ответы `kb_lookup` → выбирает следующую цель и говорит, почему.
   Бюджет: чат — приоритет 1, стратегия — 2 (19 ботов × раз в 4 мин ≈ 5 запросов/мин).
Шаги (каждый — отдельный диалог, по порядку):
- [~] I3.1 (часть сделана в I9: kb_lookup/shop/status/web, buy/deposit/withdraw/go_to/go_town с аргументами и отчётом; осталось — цикл стратегии для всех ботов, I3.1b) Инструменты-цели + цикл стратегии: `hunt_zone(id)`, `go_town(buy/sell)`, `learn_skills`, `change_class(ветка)`, `go_to(npc|place|player)`,
      `follow/assist(player)`, `party_invite`, `quest(id)` (после I7), `trade/store`, `rest`; `kb_lookup(тема, запрос)` по kb\*.json → 5–10 строк фактов.
      Модель отвечает JSON {think, goal, args, say}; код проверяет допустимость (уровень, адена, дорога) и при отказе возвращает причину модели.
- [ ] I3.2 Гайды классов `kb\class_guides.json` (все профессии Interlude: путь проф, ветка по характеру, ключевые скиллы, броня/оружие, роль,
      зоны по уровням, частые ошибки). Источник фактов — KB из datapack; советы по игре — разведка l2wiki вручную (не дамп вики).
- [ ] I3.3 Память уроков `data\aibots\memory\<бот>.json`: советы игрока («запомни: до 5 ур. не ходи к волкам») — с приоритетом над гайдом;
      статистика своих зон (опыт/час, смерти, адена/час), отношения с игроками. Подстановка 5–8 лучших уроков в промпт стратегии.
- [ ] I3.4 Рефлексия раз в 30 мин: модель сжимает журнал в 1–3 урока («Werewolf Hunter бьёт сильно — магу одному туда рано»).
- [ ] Затем I4 (PvP, дуэли, роли в бою), I5 (трейд/дуэль с игроком), H (пати, РБ) — используют инструменты I3.1.
Решения в журнал: «обучение» = память + статистика + рефлексия (уже записано); LLM не управляет боем покадрово.

## Дорожная карта v3 — релизы R1–R8 (2026-10-29, ARCHITECTURE раздел 17)
Пожелание пользователя: меньше итераций, каждая — заметный скачок; бот — самостоятельный игрок (кач, все профы, ноблесс, квесты,
спойл каждого моба, шмот и заточка своими руками, гайды класса и сленг, Семь печатей, РБ/эпики, кланы/осады).
Правила релиза: 1 релиз = 1–2 диалога; в начале — прогон `scorecard.py` по прошлому debug.log, в конце — новые цифры и сравнение;
каждый релиз собирается вместе с непроверенными прошлыми правками (сейчас I9 ещё не собран и не проверен в игре).

### Разбор: почему орки застряли (debug.log 17:52–18:07, до сборки I9; проверено по логу и KB)
1. **Нет дороги вниз с плато Орк-тауна.** Все зоны 10+ рядом (#72, #69, #87 у Jorka; #25 у Valar/Serra) помечены `UNREACHABLE`:
   до них 26–37 тыс., `PathFinding` ядра видит ~3500 по оси, а графа дорог у бота нет. После 3 недостижимых зон Jorka 7 мин
   «охотилась» в городе. Обычный игрок спускается по дороге или берёт ГК.
2. **Адена ушла на соски — на ГК не осталось.** Jorka: 6712 → 3 адены за один поход (587 сосок, 20 банок, 2 SoE). А ГК Орк-тауна
   (travel.json, NPC 30576) за 960 везёт на Immortal Plateau (-10983,-117484) — в ~7 тыс. от зоны #87 (ур. 9–14). Valar 416 → 0, Serra 272 → 2.
   (Бюджет «≤70% после резерва» сделан в I9, но не собран.)
3. **Зона накрывает город.** Valar/Serra «внутри» зоны #21 (радиус 6553 захватывает мирную зону) → 11 мин `AI IDLE`, 0 убийств.
4. **Квестов нет вообще.** В KB 11 квестов Орк-тауна до 20 ур. (Nakusin #4, Petukai #9 — SoE в Гиран + Mark of Traveler,
   Livina #272 — 1500 адены, Tantus #275 — 4200, Tamil #277 — Gatekeeper Charm, Hatos #107, Livina #112 — заточка D...),
   движка квестов (блок F) пока нет — боты их не видят.
5. **Спойл почти не работает.** 138 попыток Spoil → 13 заспойленных из 204 убийств (6%), у орков 1. Причины в коде (`AiHunt.trySpoil`):
   одна попытка на моба, только из тика раз в 3 с, только при HP моба ≥50% — автобой убивает слабых мобов быстрее; каст
   перебивается автоатакой; при неудаче повтора нет.
6. Zarard (TI, ур. 1) 212 строк `STUCK` на одном месте за 15 мин — тот же класс проблем движения.

### R1 — «Новичок выходит в мир» (дороги, деньги на дорогу, спойл, зоны по спавнам)
Сделано 2026-10-29 (код собран javac 21 против ядра a4c31517 — 0 ошибок; дороги и выбор зон проверены харнессом на реальных kb\*.json и геодате;
в игре — ждёт теста). Сборка I9 + R1 одним заходом — `setup\09_build_bots.bat` (копирует и `kb\routes.json`).
- [x] **Scorecard «до»** (`kb\tools\scorecard.py`, debug.log 17:52–18:07, 19 ботов × 14.3 мин, до сборки I9):
      убийств 204 (45/ч на бота), смертей 2.2/ч, **спойл 6.4%** (13 из 204; кастов Spoil 138), время: бой 26%, ходьба 48%, простой 19%,
      застревание 7%; самый длинный простой в мирной зоне **11.1 мин** (Serra), 0 убийств у Jorka/Serra/Valar/Zarard. Таблица по ботам — запуск скрипта.
- [~] **Граф дорог `kb\routes.json`** (ARCHITECTURE 17a; `kb\tools\kb_routes.py` + `kb\tools\routegen\RouteGen.java`): 4071 узел (20 ГК городов,
      75 точек прибытия ГК, 3976 стоянок мобов 802 зон), 5569 рёбер из 6257 пар (53 односторонних — со спрыгиванием), 35 компонент
      (материк 3247 узлов, острова отдельно; вода глубже 60 не проходится). Хопы ≤2000, каждый проходит копию `canMoveToTarget` (без дверей).
      Выборочная проверка 300 рёбер другим кодом (EdgeCheck): все хопы проходят, кроме ~4% крошечных «швов» между слоями (22 ед.) — их бот
      проходит ядром (точки ближе 350 пропускаются, ядро ищет путь на коротком отрезке).
      `AiMove`: цель дальше 3500 (или за обрывом) — по дороге: до узла входа хоп-планировщиком, дальше от точки к точке без остановок; узел, до
      которого не дойти, пропускается, 2 застревания на дороге — остаток хоп-планировщиком; `BLOCKED` — только если нет ни дороги, ни обхода.
- [~] **Зоны по стоянкам мобов** (`Zone.spots`, до 6 на зону, из территорий спавна `npcs.json`, без PeaceZone/TownZone): «в зоне» = ≤1800 от стоянки,
      цели — ≤2200 от стоянки, бродит вокруг стоянок, пустая стоянка 90 с → следующая стоянка, все пусты → зона в бан. Пример: зона #21 Орк-тауна —
      стоянки на z ≈ −1900 под плато, а не круг r 6553 вокруг города.
- [~] **Деньги: сначала дорога.** `AiRoutes.travelReserve` — плата ГК по тому пути, который бот выберет со своей аденой из города покупок к лучшей
      зоне, + 100; `planTrip` тратит только адену сверх резерва; соски/стрелы — на 2 часа охоты (воин 600, маг 300, стрелы 800 вместо 1000/2000).
      Проверено: Jorka (Ур. 11, 6712 адены, Орк-таун) — резерв 1060 (ГК → The Immortal Plateau 960); с 3 аденой — резерв 100, идёт пешком по дороге.
- [~] **ГК-хабы для всех городов.** `AiRoutes.bestWay`: пешком по графу или ГК любого города, до которого ≤10000 пути, + его телепорт (плата
      считается как 1 ед. пути за 1 адену, телепорт = 2000). Харнесс (5 стартовых деревень + Глудин/Глудио, ур. 1–40): у всех есть зона; орки 5–7 —
      по дороге вниз (Valar: путь 16 082 по пандусу вместо «прямо» 5008 через обрыв), орки 10–16 — ГК 960/1600, TI 7–28 — ГК 470–1000, DE 7–13 — 890–1100.
- [~] **Спойл как у спойлера** (`AiReflex`, раз в 300 мс при автобое): Spoil — первым действием по новой цели, повтор после отката (у Spoil 10 с)
      пока HP моба >30%, до 4 кастов; Sweeper после убийства; цели со спойл-листом считаются на 400 ближе. Факты: Spoil (254) — castRange 40, каст
      1.8 с, откат 10 с, шанс `Formulas.calcMagicSuccess`, работает на любом монстре (спойл-лист нужен только для добычи).
- [~] **Бафы новичкам** — в CT0 есть: Newbie Guide 30598 (TI), 30599 (эльфы), 30600 (ТЭ), 30601 (гномы), 30602 (орки), bypass `supportmagic`
      (`handlers/bypass/npc/SupportMagic.java`): ур. 8–25, только `isNewbie()` (первый персонаж аккаунта — у ботов свои аккаунты `aibot_*`), Wind Walk,
      Shield, Bless the Body/Soul, Vampiric Rage/Acumen, Regeneration/Concentration, Haste/Empower, Life Cubic по уровням. Бот в своей деревне
      (≤4500 от Гида) без Wind Walk подходит и вызывает тот же обработчик, что клик игрока; не дали — новая попытка через 20 мин.
- [ ] **Проверка в игре** (пользователь: закрыть `llama-server`, `setup\09_build_bots.bat`, `start_server.bat`, 20 мин игры, «готово»; Claude: scorecard
      по новому debug.log и сравнение): в логе `ROAD ... points`, `road point N/M`, `road done`, `walks to spot`, `at gatekeeper ...: teleport to ... (walk to the
      gatekeeper N)`, `(N kept for the road)` в TRIP START, `Spoil on ... try 1/4`, `spoiled kills N/M`, `newbie buffs at ...: BUFFED`; в лог-сервере
      `AiData: KB loaded - 4071 road nodes, 11085 directed road edges, spots for 802 zones`.
      Цель: орки 10+ уходят на ГК/по дороге и убивают; нет простоя в городе >2 мин (`townIdle`); простой <15%; `spoil%` ≥70.
- Не сделано в R1 (дальше): двери в генераторе дорог не учитываются (ворота замков — ребро может упереться, бот уйдёт хоп-планировщиком);
  рёбра «город ↔ город» только ≤22000 по прямой; стоимость пути в зону не учитывает агрессивных мобов по дороге.

### R2 — «Знает свой класс и сленг» (гайды, глоссарий, поиск непонятного)
Сделано 2026-10-29 (пользователь назвал задачу «R1»: «найти и скачать хорошую базу знаний по Interlude + словарь сленга»):
- [~] Источник знаний — сам клиент пользователя: `client\l2text` (русская справка: профы по шагам, квесты рас, сеты, спойл, SA,
      кристаллы, 7 печатей, кланы, петы, манор) и `client\system\*-e.dat` (официальный журнал квестов, описания скиллов, сеты,
      зоны охоты). Расшифровка и разбор — `kb\tools\kb_client.py` (ARCHITECTURE 10a); кэш текста — `kb\source\client_text\`.
      l2db.ru / linedia.ru / l2-servera.com: из облака сайты недоступны, и дроп/спойл/крафт для этого сервера точнее из datapack;
      взяты только сленг (l2db.ru/articles/24, пересказ) и названия полезных/новичковых квестов (ссылки на id из KB).
- [~] `kb\glossary.json`: 420 значений, 1242 термина RU/EN (чат, торговля и числа, расходники, ресурсы, сеты D–S, бижа, эпики,
      оружие по имени, NPC, города и зоны, все классы, бафы/скиллы, механики, полезные квесты); 431 ссылка на реальные id.
- [~] `kb\class_guides.json`: 89 классов × диапазоны уровней (150), `excerpt` ≤900 знаков; `kb\lore.json`, `quest_journal.json`,
      `skill_desc.json`, `armor_sets.json`, `hunting_areas.json`.
- [~] `AiLore.java` (17-й файл): kb = сленг → AiKb → справка/журнал/скилл; новый инструмент модели `guide`; сленг расширяет
      synonyms (однозначный, synonyms.txt главнее); `//aibot kb` через AiLore; `//aibot guide <бот> [уровень]`.
      Сборка в облаке: javac весь модуль + ядро a4c31517 — без ошибок. Харнесс на реальных json: «тт бижа» → Tateossian
      (3 id, мультиселл Маммона), «ДК перчи» → `Dark Crystal Gloves`, «квест на ушки» → шаги An Obvious Lie, «как спойлить» →
      справка «Собирательство», «хп банки» → Lesser/обычная/Greater + продавцы, guide Warlord «на 40» → C-гайд (копьё, сеты, зоны).
- [ ] Проверка в игре: `09_build_bots` → в игре `//aibot kb тт бижа`, `//aibot kb квест на ушки`, `//aibot guide <бот> 40`,
      спросить бота «что тебе носить на 40?» / «где взять ДК перчи?» — ответ по гайду/сленгу (в debug.log `TOOL GUIDE`/`TOOL KB`).
- [ ] Боевые профили (блок B): порядок скиллов, ребаф по таймеру, пороги хила/банок, лук — дистанция, саммонер — пет
      (данные уже есть: `attacks`, `self_buffs`, `toggles` в class_guides.json; кода нет).
- [ ] Перенос проверенных терминов из `web_cache.txt` в `glossary_src.txt` (Claude, при следующей генерации).

### R1 — первый прогон после сборки (debug.log 22:15–22:21, пользователь: «вроде всё хорошо»)
Всего 5.5 мин (боты в основном шли на охоту) — для сравнения мало, нужен прогон ≥20 мин. Уже видно: простой в городе 11.1 → 0.2 мин,
застревание 7% → 1.9%; дороги работают (38 `ROAD`), 7 ГК-телепортов, баф новичка получили 11 ботов (0 отказов), исключений 0.
**Спойл 21%** (6 из 28): в 12 убийствах 4 каста Spoil и ни одного попадания — гипотеза (не проверено): Spoil 1 ур. (магуровень низкий) против мобов 9–12 ур.
у ботов 10–13 ур. → `calcMagicSuccess` мал. Проверить по `skills/00200-00299.xml` (#magicLevel Spoil) и правилу C1 (уровни Spoil у всех классов) — в начале R3.
**Проверено в R3 — гипотеза неверна.** Шанс `Formulas.calcMagicSuccess` = 100 − 1.3^(ур. моба − magicLevel скилла) (magicLevel Spoil 1 = 10)
→ против моба 12 ур. ≈ 98%. Настоящая причина (по логу): рефлекс отдавал 4 приказа за 1,2 с, пока бот ещё бежал к мобу (d 500→300 при
castRange 40), MP не менялся — каста не было; дойдя, бот попадал под автобой (намерение CAST → ATTACK), а лимит попыток уже исчерпан.
Все 6 удачных спойлов — когда бот уже стоял вплотную (d 0–50).

### Пожелания пользователя 2026-10-29 (вечер) — входят в R3–R5
- [~] **Копилка на крафт** (сделано 2026-10-29, собрано, в игре — ждёт теста): при каждом походе в город 40% свободной адены (после резерва
      на дорогу) — на склад (`AiBrain.SAVE_SHARE`, `TripPlan.saveAdena`, шаг `WAREHOUSE_IN` → `AiTrip.saveAdena`); расходники и шмот — из остатка.
      Меньше 200 не откладывается (комиссия склада 30). В логе: `(N to the bank)` в TRIP START, `WH ... SAVE N adena ... bank now M`.
      Тратится копилка только на крафт (R5).
- [ ] **10 новых ботов-бафферов с 1 уровня**, у каждого призвание (целевая профессия): Prophet, Bishop, Elven Elder, Shillien Elder, Swordsinger,
      Bladedancer, Warcryer, Overlord, Warlock, Elemental Summoner. Проверено по `skill_learn.json`: **Summon Feline Queen** (Warlock) и
      **Summon Unicorn Seraphim** (Elemental Summoner) — с 56 ур.; до этого кошки Kat/Kai/Mew и единороги Merrow/Boxer/Mirage — с 40.
      Котовод и коневод стремятся к 56 ур. как можно раньше, чтобы продавать баф крита / отката. Петов надо призывать и водить (API Summon — разведать).
- [ ] **Бафы бафферских проф на 2 часа** (правило C8): все бафы, песни и танцы этих классов (+ баф Feline Queen / Unicorn Seraphim) — 2 ч, как на
      большинстве серверов. Список скиллов — генератором из деревьев классов, правка `abnormalTime` в datapack шагом `setup\10` (формат — разведать).
- [ ] **Экономика бафов**: когда баф новичка кончился (ур. > 25), боты ищут баф у бафферов. Бафферы зарабатывают: сидят у ГК / на площади,
      «WTS бафы» в торговый чат, торгуются в чате с клиентом (LLM обеих сторон, цена гибкая: нижняя граница баффера — из кода (MP, время, отношения),
      бюджет клиента — из кода (копилка не трогается)); баффер может уступить, а может и нет. Оплата — честно (трейд бот↔бот), баф — кастом скиллов.

### R3 — «Квесты и профессии» (диалог 1 из 4 серии R3–R5)
Сделано 2026-10-30 (модуль собран javac 21 против ядра a4c31517 — 0 ошибок; план и выбор ссылок проверены харнессом на реальных данных; в игре — ждёт теста).
- [~] **Spoil починен** (`AiReflex`): попытка = настоящий каст (Spoil ушёл в откат после нашего приказа), а не приказ; приказ не чаще 1,5 с,
      бот далеко — один приказ и ждёт, пока дойдёт; до 3 кастов и 8 приказов на моба. В логе: `Spoil on ... order N/8, casts K/3, walks into range|in range`,
      `Spoil cast K/3 on #id: SPOILED|failed`. Scorecard `spoilCast` теперь считает настоящие касты.
- [~] **`kb\quest_plan.json`** (`kb\tools\kb_quest_plan.py`, лог `kb\build_quest_plan.log`, ARCHITECTURE 17b): 248 квестов из 342 (новичковых 76, на 1-ю профу 14,
      на 2-ю 22, остальные по уровню), шаги 1145 (talk 838 / hunt 271 / kill 9 / ask 27); пропущено 94 (мини-игры, Saga, кланы, «принеси руду/адену»,
      нет спавна). Смен класса 46 (1-я 15, 2-я 31), с полным набором квестов на доказательства — 41. Без квеста (только покупка): Scavenger,
      Bishop, Elder, Paladin, Temple Knight.
- [~] **Движок квестов** (`AiQuest` + `AiQuestPlan`, 20-й и 21-й файлы): диалог как клик игрока (`onTalk` → ссылки `bypass Script` → `onEvent`), охота за
      предметами через `AiHunt.setQuestTarget`, дорога к далёкому NPC — как к зоне (дорога/ГК), бросает квест с баном 3 ч. Харнесс по 5595 HTML
      248 квестов: ссылка выбрана на 2220 из 2230 страниц со ссылками; где есть «принять/сдать», выбрано оно (остальные случаи — «бросить квест»,
      его бот намеренно не жмёт).
- [~] **Профы: заработать или купить** (`AiQuest.prefersQuest`, вызывает `AiReflex.onLevelUp`): квест, если адены < цена + резерв или наохоченное за время
      квестов < цены; доказательства в сумке → мастер гильдии, событие класса (бесплатно, +15 купонов Shadow как у игрока); 4 уровня без доказательств
      или все квесты профы брошены — покупка. 3-я профа (Saga) — не в R3.
- Выбор по данным (без игры, по старту 5 рас): TI ур. 6 — Bring Wolf Pelts, ур. 10 — Spirit of Mirrors; орк ур. 2 — Long Live the Pa'agrio Lord,
  ур. 15 — Totem of the Hestui / Merciless Punishment; ДЭ ур. 10 — Forgotten Truth; гном ур. 2 — Miner's Favor.
- [ ] **Проверка в игре** (пользователь: закрыть `llama-server` → `setup\09_build_bots.bat` → `start_server.bat` → 30+ мин игры → «готово»;
      Claude: scorecard + разбор `QUEST` в debug.log). Смотреть в логе: `CHOSE quest`, `talked to ... cond 0 -> cond 1, clicks [...]`, `accepted quest` (в логе
      сервера), `cond a -> b`, `DONE`, `GIVEN UP`, `PROFESSION ... EARN|BUY`, `Spoil cast`. Цели: `spoil%` ≥ 60, у каждого бота ≥1 сданный квест за час,
      орк 1→20 сдал ≥3 квеста и получил профу (квестом или покупкой — с причиной в логе).
- Не сделано в R3 (дальше): квесты «принеси предмет, который надо купить/скрафтить» (руда, ткань) — R5 (крафт); квесты, где моба спавнит скрипт
  (Ring of Raven — Scavenger); 3-я профа (Saga, ур. 76); квесты в пати; `//aibot quest <бот>` (смотреть квест бота из игры).

### Пожелания пользователя 2026-10-30 (ночь) — к R4, C, R7 (дословно по смыслу, ещё не разложено по задачам)
- Бот осознаёт свою цель в игре: раскачаться, одеться в топ-шмот, PvP, рейды, собираться в группы, сражаться группа на группу / команда на команду.
- PK иногда — «не стесняться»; если бота оскорбили или атаковали — постоять за себя (ответная атака, зов своих).
- Бой полноценный: дебафы, атакующие скиллы, свои ассистят своих, хилят союзника с низким HP (→ блок C, боевые профили классов).
- **Правило:** на рейде, ивенте или осаде бот НЕ уходит в город (поход в город, SoE, «полная сумка») — только после окончания (→ C/R7, флаг «занят групповым делом» в AiTrip/AiErrand).
- Ролевая игра: модель отыгрывает персонажа своей расы по лору Interlude (орки, люди, эльфы, тёмные эльфы, гномы), говорит «по-живому», а не
  пересказывает, что делает. Мир — одна бесконечная история: модель сама развивает сюжет и записывает его (хроника мира), персонажи помнят события
  и друг друга. Источник лора — справка клиента (`kb\source\client_text\help_history.txt` и др., `kb\lore.json`).
- Превышение лимита ~800 строк в файлах пользователь считает некритичным (2026-10-30).

### R4 — «Понимание своей природы: призвание и карьера» (диалоги 2–3)
- [ ] `AiCareer`: у бота призвание (роль: баффер / хил / танк / ДД / спойлер / крафтер; целевая ветка проф), дерево долгих целей с прогрессом
      (уровень → профа → ключевой скилл/пет, напр. Warlock 56 Feline Queen → комплект грейда → копилка → заточка → ноблесс) и 2–5 вариантов
      с ценой во времени/адене/риске (квест vs кач, купить vs скрафтить, ГК vs пешком).
- [ ] Стратегия LLM для всех ботов (I3.1b): раз в 3–5 мин и по событию — состояние, гайд класса (R2), призвание и цели, варианты → выбор и «зачем»;
      бюджет GPU. Бот в чате объясняет, кто он и к чему идёт («я будущий Warlock, качаюсь к коту-королеве, чтобы продавать крит»).
- [ ] 10 ботов-бафферов (см. выше): профили в `bots.json`/populate, призвание задаёт `AiBrain.chooseNextClass`.
- [ ] Экономика бафов и бафы на 2 ч (C8), торг в чате бот↔бот, оплата трейдом (крючок H4 / бот↔бот без клиента), пет-бафы Warlock/ES, управление петом.
- Проверка: в логе `CAREER goal / options / chosen (почему)`; бафферы продали ≥5 бафов, видно торг в чате; ответы в чате совпадают с действиями.

### R4 «Жизнь» — сделано 2026-10-30 (вместе с C; модуль 26 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; логика проверена харнессом; в игре — ждёт теста)
Ответы пользователя на вопросы перед R4: проверку R3 пропускаем; R4 и C — вместе; модель 8B — пробуем; лор пишет Claude, все боты и
все диалоги (новые и старые) идут по нему, биография каждого растёт с каждой встречей, модель развивает сюжет и персонажей.
- [~] **Лор и сага** `kb\world_lore.json`: канон (боги как в справке клиента: Эйнхазад, Грэн Каин, Шилен, Паагрио, Мафр, Сэйя, Ева), 5 рас
      (природа, ценности, речь, отношения, 5–7 зёрен происхождения), места, фракции, сага «Хроника Пробуждённых» (боты — Пробуждённые,
      проснувшиеся в деревнях со сном о песне над тёмной водой), 7 нитей (Тайна Пробуждения, Семь Печатей, Сон Антараса, Шёпот Шилен,
      Кровь и честь, Золото гильдий, Братства), стиль летописца (без игровых слов).
- [~] **AiPersona**: черты от имени и расы; биография барда (LLM) + главы + легенда; отношения ко всем (обида, убийства, заметки);
      память; всё в `data\aibots\memory\<бот>.json`. Харнесс: сохранение/загрузка, блок персонажа ~1340 знаков (~520 токенов).
- [~] **AiChronicle + AiLife**: события с весом → главы хроники (LLM), нити саги, строки в биографии героев; память разговоров; легенды;
      разговоры двух ботов рядом (раз в 4 мин). Хроника переживает перезапуск (харнесс).
- [~] **AiCareer**: призвание и целевая 2-я профа по чертам (распределение проверено: 60 имён × 9 базовых классов), цели с прогрессом,
      стратегия LLM раз в 15 мин (раньше — после событий) по 5 осям, у каждой реальное действие в коде; «зачем» — в промпт чата.
- [~] **AiCombat** (C): ответ на атаку по характеру, крик и зов друзей, бой скиллами (хил себя, дебафы, нюки, Ctrl-атака), хил союзников,
      защита друга, охота на красных, PK у хищников (`PkPerHour`, `PkPlayers`), правило «занят» (ивент/осада/РБ/бой — не в город),
      карма → не в город; оскорбление в чате → `fight` от модели → драка (с проверками).
- [~] **Чат**: роль персонажа своего народа, мир и сага в каждом промпте (сверху — для кэша), `feeling` меняет симпатию, реплики идут в память.
- [~] **8B**: `setup\11_llm_8b.bat` (скачать ~5 ГБ, llama-bench -ngl 12…28 → `llm\ngl_8b.txt`, MaxLookups = 1), `llm\start_llm.bat` сам берёт 8B,
      `start_llm_4b.bat` — быстрый запасной.
- [ ] **Проверка в игре** (пользователь): закрыть `llama-server` → `setup\11_llm_8b.bat` → `setup\09_build_bots.bat` → `llm\start_llm.bat` →
      `start_server.bat` → 30–40 мин игры: поговорить с 2–3 ботами (о них самих, о мире, обидеть одного), постоять рядом с ботами,
      `//aibot bio <бот>`, `//aibot career <бот>`, `//aibot chronicle 3`, `//aibot talk <бот> <бот>`, ударить бота / `//aibot fight <бот> <бот>` → «готово».
      Claude: debug.log (`STORY`, `LIFE`, `CAREER`, `PVP`, время ответов `HTTP 200 after`), scorecard, memory\*.json, chronicle.json.
      Цели: у каждого бота есть биография за первые 15–20 мин; ≥1 глава хроники; ответы в роли расы, с историей и памятью о собеседнике;
      боты разговаривают сами; бот отвечает на удар (или бежит и зовёт), друзья вступаются; время ответа игроку ≤30 с.
- Не сделано в R4 (→ R4b): 10 ботов-бафферов (призвание задаётся при создании), бафы бафферских проф на 2 ч (C8), продажа бафов с торгом
  бот↔бот и оплатой трейдом, пет-бафы Warlock/ES и управление петом; поиск группы под цели; боевые профили классов точнее (порядок скиллов
  по гайду, ребаф по таймеру, дистанция лучника, танк держит агро) — C2.

### R4-fix — по первому прогону R4 (debug.log 09:37–10:00, 19 ботов × 23 мин, отзыв пользователя 2026-10-30)
Scorecard: убийств 22.9/ч на бота (было 45), ходьба 53%, простой 25%, застревание 5%, квестов сдано 3, брошено 12, спойл 56%.
Модель 8B (-ngl 24, клиент запущен): биография 33–37 с, ответ в чат 53 с, с lookup — 74–105 с; глава хроники — тайм-аут 90 с.
Пока фон занят (19 биографий подряд ~11 мин), реплики игрока ждут; «стой» и «иди за мной» Kalion не выполнил (очередь).
Найдено по логу:
1. NPC в здании (Gallint 30017, -91008,248016,-3560, «школа» на TI): бот 1.5 мин кружит в 300–400 от NPC за стеной → BLOCKED → квест брошен.
   Ignos, Rusos, Kalion повторили ту же ошибку — бан недостижимого NPC только у одного бота. Дорога к TI-зонам идёт через реку (мелководье разрешено генератором).
2. Походы в город из-за мелочей («Soulshot x3», «Lesser Healing Potion x2», «buy Magic Ring»); SoE — 3 раза за 23 мин: ESCAPE пропускается «рядом с городом».
3. Jorka (Lv11, 3 адены): квест брошен → «NO hunting zone fits Lv 11» → запасное место без мобов, 18 мин простоя (пустое место каждые 90 с заново).
   Oleok (Lv6 маг, 0 банок, 0 сосок, 14 адены): 4 смерти, зоны в 20 тыс. пешком, бегал туда-сюда.
4. Лут не подбирается вне автобоя (дорога к квесту): herb/Coal оставлены.
5. Kalion: вернулся после смерти с половиной HP, пошёл к Gallint по дороге через зону оборотней с 200/364 HP → убит. Сказал «убил Stone Golem» —
   в журнале только Werewolf Chieftain ×2 (модель взяла имя из квеста).
6. Ответы 50–100 с, просьбы не выполняются вовремя.
План R4-fix — **сделано 2026-10-30** (модуль 27 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; крючок H4 вставлен регэкспом
09 в настоящий TradeRequest.java и собран; очередь LLM проверена харнессом с имитацией llama-server: реплика игрока прерывает фон на общей
модели, фон доделывается после; с :8081 фон идёт параллельно; разбор мгновенных команд — харнесс на 23 фразах; в игре — ждёт теста).
Устройство — ARCHITECTURE 18a. Решение по моделям: пользователь его не дал → взят план: чат 4B на GPU, фон 8B на CPU.
- [~] U1+P1. Две модели: чат — 4B на GPU (:8080), фон — 8B на CPU (:8081, `--device none`, 4 потока, своё окно); `start_llm.bat` поднимает оба
      (без файла 8B — только чат). Без :8081 фон в общей очереди, реплика игрока **обрывает** фоновую/бот-бот генерацию (поток SSE закрывается),
      задача возвращается в очередь. Таймаут — на всю генерацию: чат 60 с, фон 300 с (`life.ini`). `//aibot list` показывает полосы и очередь.
      **Не проверено:** что llama.cpp b11972 останавливает генерацию при закрытии потока (по коду llama-server должен); скорость 8B на CPU.
- [x] P1. Мгновенные команды без модели (≤1 с): стой/stop/stoi/жди, за мной/za mnoi/follow, ко мне/сюда/come, сядь/отдохни, встань,
      иди качайся/свободен, «иди за мной, покажу», «вот он/пришли». Код сразу, модель только отвечает. «Стой» останавливает шаг (`setIntentionActive`).
- [x] P1. Обучение дороге: «иди за мной, покажу» (LEAD) → «вот он» (FOUND) — след игрока = маршрут к NPC/мобу/месту рядом для всех,
      бот продолжает своё дело; пассивно — игрок сам подошёл к NPC из бана/тупика и взял его в цель → его 90 с пути; бот сам дошёл до NPC после
      2+ неудач → его след. AiMove берёт выученный маршрут, если он кончается у цели. `data\aibots\learned_routes.json`, `//aibot routes`.
- [x] P1. Уроки словами: поля ответа `lesson` + `lever` → память (5 последних в каждом промпте) и рычаги avoid_place (зона в бан 3 ч),
      rest_more (90% / сесть при 55%), careful/bolder (risk SAFE/BOLD).
- [~] P2. Недостижимый NPC/зона — общий бан для всех на 3 ч (снимается выученной дорогой); финальный подход к NPC — `setIntentionInteract`
      (путь ядра + диалог, как клик игрока). `//aibot routes clearbans` — снять все.
- [~] P2. Квест: не брать, если стартовый NPC в общем бане или путь > 15 000; побочные квесты ≤40% времени онлайн.
- [~] P3. Город только по нужде (`AiBrain.tripNeed`): банок < 5, зарядов/стрел < 15% двухчасового запаса, полная сумка; остальное попутно.
      SoE, если до города > 2500. Срочно (ни банок, ни зарядов / полная сумка) — без часового лимита.
- [~] P3. Отдых до 80% HP/MP перед дорогой и после воскрешения; в поле — сесть при HP < 40% без агро-мобов в 500.
- [~] P3. Цель по одному: моб с ≥2 агрессивными соседями в 350 — штраф 900; при двух атакующих новую цель не берёт.
- [x] P3. Подбор лута (своё/ничьё, в 500) после убийств и в дороге.
- [~] P3. Нет зоны по уровню → ближайшая зона с мобами ниже уровня (`AiRoutes.easierZone`); маг без банок и зарядов — зона на 2 ниже.
- [~] P4. Журнал убийств по именам за час («Убито за час: …» в Состоянии) и правило «называть только убитых из журнала».
- [ ] Вода в дорогах — штраф рёбрам через воду (пересборка `routes.json`, ~40 мин в облаке) — позже, если после R4-fix останется.

Дополнения пользователя к R4-fix (2026-10-30, 10:38):
- [~] U1. Приоритет игрока абсолютный (см. U1+P1 выше). Бой (РБ/PvP/дуэль) — код, команды ждут конца боя.
- [~] U2. Не упираться: стоит 4 с (было 8) = неудача; у цели 25 с без продвижения = неудача (было 90 с кругами); каждая неудача — другой подход
      (кольцо шире и с другой стороны, назад по своему следу, «клик» по NPC). Нашёл путь к NPC сам — маршрут для всех.
- [~] U3. Отчёт о тупике: цель не достигнута за 10 мин (с повторами) → `data\aibots\route_problems.json` (бот, цель, x/y/z, откуда, путь, где стоял).
- [~] U4a. **Отладчик маршрутов в игре** (2026-10-30, `AiRouteDebug.java`, `//aibot rdbg`): выученные маршруты рисуются фейковыми предметами на земле только у ГМа (пакет SpawnItem со своими objectId от 0x7E000000, DeleteObject; в мире объектов нет). Панель HTML: показать/скрыть, список маршрутов рядом (6000), выбрать, «записать участок отсюда» → пройти → «закончить здесь» (снап к ближайшим точкам ≤1500) → предпросмотр → сохранить / отмена / откат последнего сохранения / удалить. Компилируется в облаке, в игре не проверено.
- [ ] U4. **Редактор путей с картой** (отдельный релиз после R4-fix): HTML-страница с картой мира (рельеф из геодаты сервера, тайлы
      генерирует Claude в облаке), слои: граф дорог `routes.json`, выученные пути `learned_routes.json`, тупики `route_problems.json`, NPC и ГК.
      Правка: двигать/добавлять/удалять точки, рисовать путь, помечать точку как дверь, лестницу, NPC-телепорт внутрь/наружу (катакомбы,
      некрополи), ГК. Сохранение — `data\aibots\route_edits.json`, сервер подхватывает по `//aibot reload`. Как показать страницу (артефакт / файл в браузере) — решить в релизе.
- [~] U5. «Иди за мной, покажу» … «вот он» — см. P1 (обучение дороге).
- [x] U6. «Тпшнись в <город>» → действие `teleport` (ГК ближайшего города, цена, «не хватает N адены»); долетел — там и охотится.
      Деньги трейдом: крючок **H4** (TradeRequest) — бот принимает трейд, подтверждает, если сам ничего не отдаёт, благодарит (+симпатия).
- [x] U7. Приглашение в пати не обрывает квест (таймеры стоят); бот спрашивает группу словами модели; ответ → `quest_together` / `hunt_together`
      (25 мин вместе) / `leave_party`; вышел из группы — свои дела.
- [ ] **Проверка в игре** (пользователь): `setup\09_build_bots.bat` (новый крючок H4) → `llm\start_llm.bat` (2 окна; 8B — свёрнуто) → `start_server.bat`
      → 30–40 мин: «Kalion стой» / «за мной» / «ко мне» / «иди качайся» (реакция ≤1 с); «иди за мной, покажу» — довести до NPC — «вот он»;
      «не ходи туда больше» / «сначала отдохни»; пригласить бота с квестом в пати и ответить «да»/«нет»; «тпшнись в Глудин», дать адены трейдом;
      `//aibot list`, `//aibot routes`. Claude: debug.log (`INSTANT`, `PREEMPTED`, `ABORTED`, `LEARNED ROUTE`, `way FOUND`, `TRIP ... NOT NEEDED`,
      `ROAD REST`, `LOOT`, `EASIER zone`, `LESSON`, `TRADE`), время ответов `HTTP 200 after` (цель ≤10 с), scorecard (цели: убийств ≥35/ч,
      простой ≤12%, брошено квестов ≤4, походов в город ≤1/ч на бота), `learned_routes.json`, `route_problems.json`.
      Если игра дёргается — `llm\ngl_4b.txt` = 28; если фон слишком медленный — `llm\threads_8b.txt` = 5.

Итог проверки R4-fix (debug.log 11:21–12:01, 19 ботов × 40 мин, отзыв пользователя 2026-10-30 12:09): `[x]` — мгновенные команды
(«idi kachaisya» → GO_HOME, «idi za mnoi pokazhu» → LEAD, «Vot on» → FOUND, маршрут к Alberius 40 точек), уроки (9 LESSON), отдых перед
дорогой (23), лут (17), трейд H4 (10 000 адены), просьба к пати о квесте. Плохо (→ R4-fix2): 119 смертей (Ulion 25 — 13 раз на мобах квеста
22–23 ур. с оружием без грейда и 0 банок; часовой лимит не пустил за банками), убийств 24.5/ч (цель ≥35), ходьба 48%, простой 26%;
Silok/Perka/Ignus 40 мин «нет зоны» (подземная деревня тёмных эльфов), бросают недобитого моба ради квестового, Ulion продал Gladius за
27 050 и купил шапку, штраф смерти никто не снимал, баффов банками нет, Oleok (орк-мистик 6 ур.) бил кулаками и умирал; чат — одна фраза
трижды (запросы в очереди с одним снимком разговора), ответы 25–200 с, на «кому нужна помощь» никто не ответил, бот не просил помощи.
Модель FOUND второй раз «запомнила» случайную дорогу после телепорта.

### R4-fix2 — «Умнее в бою, в городе и в разговоре» (2026-10-30, модуль 27 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; в игре — ждёт теста)
Устройство — ARCHITECTURE 18b. Харнессом на настоящем KB проверено: зона из подземной деревни ТЭ и эльфийского леса находится
(раньше NONE), план похода: Lv20 без брони и банок, штраф 2 → «банок 0» срочно, Healing Potion x20, SoE, Scroll: Recovery (D) x2,
кожаный сет; Lv6 с подаренными 10 000 → банки, заряды, Tunic/Stockings; богатый Lv15 → оружие, бафф-банки, копилка.
- [x] Бой: атакующий — первая цель; начатого моба не бросать; мобы до +2 (квест +1), «слабый» бот — до своего уровня; отдых при HP < 55% / MP < 25%.
- [~] Паника: HP < 30% (или < 50% и 2+ моба) → SoE (держит 4); смерти на месте квеста → квест брошен «слишком сильные»; осторожность после 2 смертей за 20 мин.
- [~] Нападение в дороге / в городском походе / в поручении → `fightBack` (паника или атакующий первым).
- [~] Дороги: вход в граф без проверки уклона, если иначе никак (подземная деревня ТЭ) — проверено харнессом.
- [~] Город: 0 банок — срочно; шмот в пустой слот / оружие вдвое лучше — повод для похода; в городе после смерти — закупка (раз в 15 мин);
      подарок денег — закупка без лимита 10 мин; без оружия/брони копилка ждёт; пересчёт шмота после продажи хлама; банка HP при 60%.
- [~] Бафф-банки Haste / Alacrity / Magic Haste (по 4, бюджет ≥15 000) в автоиспользовании ядра.
- [~] Штраф смерти: Scroll: Recovery по уровню у бакалейщика (до 3 за поход), читается сразу и раз в минуту. `kb\supplies.json` дополнен.
- [~] Нужды: «Нужна помощь» в каждом промпте; сам просит в крике (квест брошен / 3 смерти / нет банок и денег); на «кому нужна помощь» без ника
      отвечают до 2 ботов с нуждами; названный издалека отвечает в личку; подарок / показанная дорога снимают бан квестов.
- [~] Квест дальше 25 000 без денег на ГК не идётся пешком — нужда «на телепорт нужно N».
- [~] Чат: один запрос на бота, новые реплики ждут и отвечаются вместе; свои 6 последних реплик — в «не повторяй»; lookup только за фактами; FOUND только после LEAD.
- [x] **Проверка в игре** (30.10, итог — «Итог проверки R4-fix2 + R4-fix2b» ниже) (пользователь): `setup\09_build_bots.bat` (новые Java-файлы и `kb\supplies.json`) → `llm\start_llm.bat` → `start_server.bat` → 30–40 мин:
      написать в крик «кому нужна помощь?»; спросить бота «нужна помощь?» (и издалека по нику); засыпать одного бота 3 репликами подряд;
      «иди за мной, покажу» … «вот он»; дать бедному боту адены трейдом. Claude: debug.log — `PANIC`, `fights the attacker first`, `DEADLY`,
      `NEEDS HELP`, `ASKS FOR HELP`, `help offer`, `line WAITS`, `answers the N line(s)`, `Scroll: Recovery`/`read Scroll`, `GM gear planned again`,
      `TRIP START ... NEED`, scorecard. Цели: смертей ≤1/ч на бота, убийств ≥35/ч, ни одного бота без зоны > 5 мин, у бота 20+ нет пустых слотов
      брони, штраф смерти снят, ответ игроку один на пачку реплик и без повторов.

### R4-fix2b — правки пользователя к R4-fix2 (2026-10-30, модуль 28 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; в игре — ждёт теста)
Устройство — ARCHITECTURE 18c. Харнессом на настоящем KB: план похода с копилкой (Lv22, 40 000 + 150 000 на складе → D-шмот: Puma Skin
Shirt, Lion Skin Gaiters, Bone Helmet, Leather Gauntlets по полцены, 144 340 со склада, вклада нет); генератор ГМ-шопа воспроизводит
текущие мультиселлы один в один до правки (проверено), после — цены ×0.5 и `9100401.xml` (заряды).
- [~] Побег: бег 1800 от мобов (до 15 с, пока не отстанут / HP < 12%) → SoE → без SoE /unstuck.
- [~] AiCoach: разбор каждой смерти/побега, лестница исправить → подкачаться (квест на паузе) → бросить; анализ 8B только у бота со 2-й неудачей.
- [~] Агр в дороге: моб, целящий бота в 1200, — стоп и бой с ним.
- [~] Банки/заряды срочно только после смерти без них; без смерти — обычный часовой лимит.
- [~] Копилка = фонд шмота (шаг BANK_OUT), одевание по грейду уровня; заряды нового грейда сразу.
- [~] ГМ-шоп: NG–C за полцены (`kb\tools\gen_gmshop.py`, 46 мультиселлов), заряды NG–C (SS/SpS/BSpS); `kb\supplies.json` + `gen_economy.py` (GM_SHOTS).
- [~] Рейты: адена x25, квесты EXP/SP/адена x2 (`setup\10_server_rules.ps1`).
- [x] **Проверка в игре** (30.10, итог ниже): `setup\09_build_bots.bat` (новый AiCoach.java, мультиселлы, kb, рейты через 10) → `llm\start_llm.bat` → `start_server.bat` →
      30–40 мин + шаги проверки R4-fix2. Посмотреть ГМ-шоп глазами (цены вдвое меньше, кнопка Shots). Claude: debug.log — `COACH failure`,
      `MODEL ANALYSIS`, `PANIC … RUNS AWAY`, `FLEE`, `ESCAPE after running`, `fights the attacker first`, `PAUSED`/`RESUMED`, `BANK_OUT`/`withdraw Adena`,
      `купил в ГМ-шопе`, scorecard (смертей ≤1/ч, убийств ≥35/ч, адена/ч выросла), у ботов 20+ — D-шмот.

### Итог проверки R4-fix2 + R4-fix2b (debug.log 16:23–16:53, 19 ботов × 30 мин, отзыв пользователя 2026-10-30 17:00)
Scorecard: убийств **37.9/ч** (цель ≥35 — `[x]`), смертей **1.7/ч** (было ~9/ч; цель ≤1 — почти: Belvin 14/ч, Valar 8/ч), ходьба 39.5%,
простой 31.6% (Silion 100% — зашёл в игру мёртвым; Kirok 86% — сидел в воде эльфийской деревни, HP падало), квестов брошено **36** (цель ≤4),
ответ в чат 4.6 с в среднем (цель ≤10 с — `[x]`), фон 8B 50–570 с. `fights the attacker first` 26, побег `RUNS AWAY` 3, BANK_OUT 191;
`COACH failure` / `MODEL ANALYSIS` / `line WAITS` / `help offer` / `PREEMPTED` / `ABORTED` — 0 (не было случая). Пользователь: «одеваться начали».
Плохо (→ R4-fix3): 1) бегают рывками, «тпшатся как при пинге»; 2) Jorka не пошла «tp v gorod», сказала, что ищет «путь к тотему» (тотем —
квестовый предмет); 3) Ulion просил провести к Sorius, на «тебя провести?» отвечал «иди за мной, я знаю дорогу» и стоял; 4) Zarard после
«Zarard stoi» и 5000 адены трейдом простоял 5+ мин, «idi za teleportom» не услышал; кричал «у меня 100 адены», имея 2783; 5) боты мало
пытаются сами — сразу зовут на помощь.
Причины по логу и коду:
1. **Рывки**: ядро не шлёт CharInfo игроку без клиента (`Player#broadcastCharInfo`: `isOnlineInt() == 0` → return) — клиент рисует бота
   со старой скоростью (до Wind Walk / банки / нового шмота), каждый новый приказ движения дёргает его к серверной точке. Плюс «стоп-старт»:
   хоп/точку дороги бот проходил за 1–2 с и стоял до следующего тика 3 с. Плюс «топтание»: Jorka 2 мин бегала между двумя точками
   (узел дороги под обрывом), сторож ловил это только через 90 с.
2. **Квест 276 в плане неверный**: «добыть Kasha Crystal с Kasha Bear Totem Spirit (27044)» в одной точке — а дух появляется, только когда
   бьёшь Kasha Bear (20479). То же у 212, 217, 220, 414 (генератор помечал `quest_spawned`, но не знал, кого бить).
3. Нужда «квест «Totem of the Hestui»: не нашёл туда дорогу» — без шага, мобов и места → модель додумала «тотем».
4. «Zarard stoi» → STAY навсегда (без срока); разговор шёл в личке, поэтому реплики без ника в общем чате → «NOBODY ANSWERS».
   «idi», «tp v gorod», «/unstuck», «poshli pokazhu gde …», «tebya provesti?» не были мгновенными командами.
5. Модель 4B писала «урок» почти в каждый ответ: «Zarard stoi» → урок avoid_place → зона в бан на 3 ч (у Jorka и Ignos так же).
6. Нужда «на телепорт нужно N (у меня M)» писалась один раз и не обновлялась; текст крика — целиком модель (стихи, эхо инструкции).

### R4-fix3 — «Плавно, честно, послушно» (2026-10-30, модуль 28 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; разбор команд и регэкспы проверены харнессом на репликах из лога; в игре — ждёт теста)
Устройство — ARCHITECTURE 18d.
- [~] Движение: `AiBot.pump` раз в 0.6 с — (а) CharInfo + RelationChanged видящим игрокам при смене скорости/бега/шмота/кармы/флага/эффектов/титула
      (и раз в 30 с на стоянке), на ходу сразу MoveToLocation — клиент рисует бота с настоящей скоростью; (б) `AiMove.pump` продолжает ходьбу,
      как только бот встал (нет «стоп-старт» между тиками 3 с). Топтание в радиусе 650 за 30 с без продвижения = неудача (узел дороги пропускается).
- [~] Квесты, где моб появляется от скрипта: генератор `kb_quest_plan.py` (`spawners_of`) добавляет мобов-«родителей» (addSpawn в скрипте):
      276 Kasha Bear 20479 → дух 27044, 212, 217, 220, 414 (417 — тоже найдено). `kb\quest_plan.json` пересобран (248 квестов, 46 проф).
- [~] Честная нужда: «квест «X» брошен: шаг «…», нужно добыть … 0/1: не нашла дорогу к мобам Kasha Bear (Frozen Waterfall) - нужен кто-то,
      кто проведёт»; место — `AiRoutes.areaName` (ближайшая точка ГК). Деньги считаются в момент чтения (`{adena}`), набрал на телепорт сам —
      нужда снята, квест снова доступен. «Сейчас ты» по квесту — шаг, мобы, место. Правило промпта: квестовые предметы — не NPC.
- [~] Крик о помощи: модель даёт только обращение (2–6 слов), факты — кодом слово в слово.
- [~] Самостоятельнее: место квеста не найдено → вторая попытка из ближайшего города (SoE, если далеко; нет дороги ни туда, ни в город —
      /unstuck один раз), только потом просьба о помощи. Отдых, который не лечит 45 с, — встать и идти (3 мин без отдыха). Бот, зашедший мёртвым, —
      воскрешение в городе.
- [~] Команды без модели: «tp v gorod / тп в город / soe / /unstuck» → SoE (нет — /unstuck), ведомый остаётся за игроком; «иди / idi dalshe /
      можешь идти / продолжай / … иди» → RESUME (своё дело с того места); LEAD шире («poshli pokazhu где …», «провожу», «отведу», «доведу»).
      Боту с нуждой «проведите» любое предложение провести («тебя провести?», «пошли», «за мной») → LEAD сразу.
- [~] STAY/SIT по просьбе игрока кончаются сами: игрок молчит 3 мин, ушёл дальше 3000 на 45 с или вышел из игры.
- [~] Адресат: реплика без ника рядом с ботом, который стоит/идёт за этим игроком или говорил с ним (в любом канале) за 3 мин, — ему.
- [~] Ведомый не врёт: пока бот ищет проводника или его ведут — «иди за мной / я знаю дорогу / могу провести» заменяется кодом на «Веди, я за тобой -
      мне нужно к …»; в «Состоянии» — «Тебя ВЕДЁТ X … дорогу ты НЕ знаешь». Довели до места нужды (1200) — дорога запомнена сама, без «вот он».
- [~] За игроком через телепорт: FOLLOW/LEAD, игрок вдруг далеко — до 20 000 догоняет пешком, дальше — хоп ГК ближайшего города, который
      садит в 5000 от игрока (SoE в город, если далеко), 5 мин; при LEAD дорога пишется от точки прилёта.
- [~] Уроки только из учащих слов (`не ходи/не лезь/сначала/в следующий раз/запомни/…`), avoid_place — только если сказано «туда/там/это место».
- [ ] **Проверка в игре**: `setup\09_build_bots.bat` (Java + `kb\quest_plan.json`) → `llm\start_llm.bat` → `start_server.bat` → 30 мин:
      смотреть, как бегают боты рядом (без рывков, в т.ч. после баффа Newbie Guide); «<бот> стой» → «иди» / просто уйти (через 45 с бот пойдёт сам);
      боту с нуждой «проведите» написать «тебя провести?» → он идёт следом → довести до места → он сам скажет, что запомнил; «<бот> tp v gorod»;
      взять бота «иди за мной, покажу» и улететь через ГК — бот должен прилететь следом; спросить «на каком ты этапе квеста?».
      Claude: debug.log — `look/speed changed`, `BOUNCES`, `SECOND TRY`, `rest DOES NOT HEAL`, `unnamed line ... taken as addressed`,
      `LESSON IGNORED`, `FALSE GUIDE CLAIM`, `catch-up`, `LEAD arrived`, `help need solved by itself`, scorecard (простой ≤15%, брошено квестов ≤10).

### Запуск моделей (2026-10-30, отзыв пользователя: «запускается одно окно, 4B открываю сам, в окне start_llm пусто»)
Причина: `start_llm.bat` запускал 8B в **свёрнутом** окне, а 4B — в своём же окне; `start_server.bat` запускал весь `start_llm.bat` **свёрнутым**,
поэтому второе окно было не видно, а лишний ручной 4B упирался в занятый порт 8080. По debug.log фон 8B на :8081 работал (MEMORY 55–268 с),
но главы хроники упирались в таймаут 300 с.
- [~] `llm\start_llm.bat` — запускатель: два видимых окна `run_4b.bat` / `run_8b.bat`, без повторного запуска на занятом порту, проверка
      `/health` и итог `OK` / `NOT READY`; логи `llm\logs\llm_4b.log`, `llm_8b.log` (`--log-file`, проверено по строкам llama-common.dll);
      `start_llm_4b.bat` — только чат; `start_server.bat` — запускатель видимым, если 8080 свободен.
- [~] `life.ini`: добавлены ChatUrl / LifeUrl, `LifeTimeoutSeconds = 600` (и в умолчаниях AiLife).
- [ ] Проверка: закрыть все окна llama-server → `llm\start_llm.bat` → 3 окна (запускатель с OK/OK, чат 4B, фон 8B); в игре реплика боту
      → строки запроса в окне 4B; через 5–10 мин — запрос в окне 8B.

### R5 — «Шмот своими руками и заточка» (диалог 4)
- [ ] Цель-комплект из гайда на грейд; для каждой вещи план: купить (NPC/рынок) vs скрафтить (рецепт + части + ресурсы) vs квест.
      Недостающее → зоны дропа/спойла → ресурсы → крафтеры Гирана (C7) → надеть. Деньги на крафт — из копилки (снимается со склада только под крафт).
- [ ] Заточка: до безопасного уровня (значение — из конфига Mobius, проверить); выше безопасного — только если есть запасная вещь.
      Сгорело → цель «сделать заново» сама встаёт в карьеру. Свитки заточки — покупка/квест/дроп.
- Проверка: бот 20+ сам собрал хотя бы одну D-вещь из спойла/копилки и заточил; после «сгорело» в логе новая цель на ту же вещь.

### C — «Боёвка» (основа сделана в R4 — AiCombat: ответ на атаку, зов друзей, хил союзников, дебафы/нюки, PK, красные имена, «занят»; осталось C2 ниже)
- [ ] Бой как у игрока: роли (танк/хил/ДД/баффер), боевые профили классов (порядок скиллов, ребаф, пороги банок, лук — дистанция, саммонер — пет).
- [ ] Поведение в дуэлях (крючок H5), PvP (флаг, ответ на атаку, зов друзей по отношениям), PK (карма, кто становится ПК и почему, охота на ПК),
      на ивентах (TvT/CtF/DM — регистрация у Менеджера ивентов, тактика команды).
- Позже (не в этой серии): рефлексия и память уроков (I3.3, I3.4).

### R6 — «Семь печатей»
- [ ] `kb\seven_signs.json`; регистрация у жреца Рассвета/Заката (условия — по datapack), сбор камней, сдача → АА.
- [ ] Катакомбы и некрополисы: вход по правилам периода, кач там 40+; поиск Маммона (торговец/кузнец), распечатка sealed-вещей за АА.
- Проверка: в логе `SEVEN_SIGNS registered / stones → AA / unsealed`.

### R7 — «Группы, РБ, эпики»
- [ ] Пати по ролям (танк/хил/баффер/ДД), групповой кач (катакомбы), приглашение игрока и ботов (блок H, I4).
- [ ] РБ: `kb\raids.json`, отслеживание респа, сбор группы под РБ, тактика лидера; эпики — когда будут боты 70+.
- Проверка: 5 ботов сами собрались и убили РБ своего уровня.

### R8 — «Кланы, альянсы, осады, ноблесс»
- [ ] Боты-лидеры создают кланы, принимают ботов/игроков, качают клан; альянсы; регистрация на осады и поведение на осаде.
- [ ] Ноблесс (цепочка квестов, РБ для неё — после R7). Олимпиада — после ноблесса.
- Проверка: клан ботов зарегистрировался и участвовал в осаде.

### R5-W / R5-S / R5-K — «Дорога куда угодно, руки игрока, навыки файлами» (2026-10-30, по разбору лога R4-fix3: Ignos; модуль 31 файл + крючок H5 собраны javac 21 против ядра a4c31517 — 0 ошибок; планировщик, поиск, карточки, разбор окон NPC — харнессом на реальных kb; в игре — ждёт теста)
Устройство — ARCHITECTURE 17c, 18e, 10b. Каталог действий игрока (110 шт., что сделано / что нет) — документ проекта claude.ai `player_actions_catalog.md`.
- [~] R5-W граф мира: `kb\teleports.json` (32 телепортиста, 244 точки, `kb\tools\kb_teleports.py`), `AiJourney` — цепочки пешком + телепорты + SoE,
      любая дистанция, плата в пределах адены; AiHunt/AiQuest/AiErrand (GO_TO, TELEPORT, TALK) идут по нему; ограничение «ГК в 10 000» убрано.
- [~] Поиск в базе: категория «место» (телепорты, зоны, города, русские формы «в круму», «эльфийские руины») с дорогой от бота; вопрос о месте/пути
      распознаётся — предметы тогда только по полному имени (30.10: «путь к Elven Ruins» → Elven Sword ×6); «где качаться» — по реальной дороге; инструмент `route`.
- [~] R5-S руки: talk_npc / choose (окно NPC через крючок H5, «Открыт диалог с … Кнопки: …» в Состоянии), equip / unequip (+30 мин без автосмены),
      use_item, use_skill, attack, pickup, emote, remember_skill / do_skill (`data\aibots\learned_skills.json`); «В руках: …» в Состоянии; plan до 6 шагов.
- [~] Навыки файлами: `kb\actions.json` (9 категорий, 33 карточки, 7 инструментов, 3 правила), индекс в системном промпте, карточки к реплике, инструмент `skill`;
      системная часть промпта ~8.4k → ~6.2k символов.
- [~] R5-K l2db.ru: `setup\12_l2db_import.bat` → `kb\l2db_quests.json` (прохождения квестов по-русски) → AiLore «прохождение (l2db.ru)». Разбор страницы проверен
      на модельной разметке; на настоящих страницах — при первом запуске (лог `setup\logs\12_l2db_import.log`).
- [ ] **Проверка в игре**: `setup\09_build_bots.bat` (вставит крючок H5, скопирует kb\teleports.json и actions.json) → `llm\start_llm.bat` → `start_server.bat`.
      1) Боту без оружия: «надень меч, который я дал» → в руках меч. 2) У Siff: «открой диалог с Siff и выбери Teleport into the ruins» → бот внутри руин.
      3) «запомни это как зайти в руины» → `learned_skills.json`; другому боту: «зайди в руины, как я учил». 4) «как добраться до Elven Ruins?» → честный путь.
      5) Боту 21+ на TI: квест Seed of Evil — сам идёт к Siff (debug.log `JOURNEY`). 6) «тпшнись в Elven Ruins» из другого места острова.
      Claude: debug.log — `JOURNEY`, `DIALOG`, `TOOL ROUTE/SKILL`, `PLAN ERRORS`, `learn`, scorecard.
- [ ] Не сделано из каталога (следующие задачи): трейд игроку (предложить/положить), личная лавка/скупка/мастерская, крафт по команде, заточка по команде,
      группа (пригласить/кикнуть/лут/лидер), друзья/игнор/рекомендация, питомцы, дуэли/олимп/ивенты, рыбалка, манор, клан/альянс.
- [ ] «Нужна помощь: нет» при брошенном квесте (30.10 Ignos кричала о помощи, а в Состоянии — «нет»): строка нужды должна брать брошенный квест.

## Разбор ночного прогона 30.10 20:17 → 31.10 11:23 (debug.log 7 файлов, 19 ботов × 15 ч; разбор Claude 2026-11-05)
Итог: за ночь **+50 уровней на всех**, убийств **8.8/ч на бота** (было 37.9), смертей **2.4/ч** (Jorka ~135, Zarard ~127), квестов сдано **12**, брошено **109**,
профессию получили 4 (Ignus, Rusos, Serra, Lorys). **13 из 19 ботов** простояли 7–15 ч в одном месте. Уровни вниз: Jorka 28→19, Zarard 16→13, Silok 19→17.
Причины (каждая — по логу и коду):
1. **`AiHunt.setQuestTarget(null)` при пустом месте квеста** (квестовый движок зовёт его раз в минуту) сбрасывал `_spot`, `_failedSpots`, `_inZone` →
   `_lastPrey` обновлялся, «запасное место» никогда не считалось пустым (90 с), зона в яме не банилась (Ulion: одни и те же 2 точки 1 200 раз).
   Belvin и Perka — 906 мин на запасном месте, Kirok/Silok/Zarard/Ignos/Kalion/Ignus/Rusos — 4–10 ч.
2. **Дыры в дорожном графе**: узлы только у стоянок мобов и ГК; дальше 8000 от узла — «зон нет нигде» (юг Глудио -14000,112000; запад Гирана 75000,148000;
   окраина Глудина -85000,143000; Аден без денег). Запасное место бессрочно.
3. **Яма на дороге Глудио → ящеры** (-18808,120152,-3568, на ребре дороги): Ulion 12 ч, Alex 7.5 ч. Общего «застрял → SoE → /unstuck» не было
   (есть только в походе в город и у квеста).
4. **Смерти «в дороге» — всегда «неудача #1»** (`AiCoach`, место = координаты): Jorka 28 ур., 152 адены, без банок, ходила к зоне через бандитов 35–40 ур.
5. **Профессия покупалась только в момент левел-апа** (`AiReflex.onLevelUp`), копилки на неё не было — к 20 ур. всё уходило на шмот
   («wants the next profession but has 152/50000» ×30). У орков нет данных смены класса в `quest_plan.json` (только покупка).
6. **Кольца/серьги пинг-понгом**: 143 000 строк EQUIP (ядро ставит кольцо не в худший слот, Belvin надевал Ring of Knowledge 15 раз каждые 30 с).
7. `route_problems.json`: 151 из 200 записей — «бродит по месту охоты» (шум). Поход в город с края города: «no merchant within 9000» (Galus ×286).

### N1 — «Не застревать» (2026-11-05, модуль 31 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс на настоящем KB; в игре — ждёт теста)
Устройство — ARCHITECTURE 18f.
- [~] `setQuestTarget(null)` при отсутствии места квеста ничего не сбрасывает.
- [~] Нет дороги ни к одной зоне / 3 зоны подряд недостижимы / запасное место > 8 мин → **переплан из города**: идёт в ближайший город (SoE, если > 8000;
      нет пути — /unstuck один раз; 10 мин не дошёл — /unstuck), там выбирает зону заново; из города — «лёгкая зона» на любом расстоянии.
      Харнесс: Belvin из дыры — null, из Глудио — зона #168 Bugbear Raider (17–20); Rusos из Адена — #244 Ol Mahum (23–27).
- [~] **Сторож прогресса** (`AiBot.progressWatch`, режим HUNT без просьб игрока/пати/лавки/боя): нет опыта и не отошёл на 4000 за 8 мин → переплан;
      ещё 6 мин → SoE, без него /unstuck; не сдвинулся на 600 за всё окно (не в городе) → **ловушка** для всех (`learned_routes.json → traps`).
- [~] Ловушки: рёбра дороги в 450 от ловушки стоят ×20 + 30 000 (используются, только если иначе никак). Яма Глудио внесена заранее.
      Харнесс: дорога Глудио → #246 шла через яму (19 710), после — в обход (41 247), 10 рёбер помечено; повторная ловушка в том же месте не пишется.
- [~] Смерть по дороге к зоне засчитывается этой зоне (лестница AiCoach растёт: 3-я смерть — зона на час в бан).
- [~] Профессия: проверка покупки раз в минуту; **копилка на профу** — с 17 ур. (2-я — с 38): взнос не тратится на шмот и бафф-банки, вклада в банк нет,
      недостающее берётся со склада (BANK_OUT и без шмота). Харнесс: Lv19, 60 000 → шмота 0; Lv19, 10 000 + 100 000 на складе → шмот 55 755 и 49 000 на профу.
- [~] Надеть лучшее: каждая вещь — одна попытка за вызов, для колец/серёг сначала снимается худшая; ядро не надело — пропуск.
- [~] «бродит по месту охоты» не пишется в `route_problems.json`.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` → `llm\start_llm.bat` → `start_server.bat` → ночь (или 2–3 ч). Claude: debug.log —
      `TOWN REPLAN`, `WATCHDOG 1/2`, `TRAP`, `from the bank for the profession`, `bought profession`, `failure #2/#3 at по дороге к`, scorecard.
      Цели: ни одного бота > 20 мин на месте без опыта; профессия у всех 20+; смертей ≤ 1/ч; квестов сдано > брошено; EQUIP < 2 000 строк за ночь.

### N1b — «Новое поколение» (2026-11-06; собрано javac 21 вместе с N1 — 0 ошибок; в игре — ждёт)
Зачем: проверить с 1 уровня (первые квесты, профа, баланс денег) без потери выученного. Ночь 05→06.11 сервер работал на **старой сборке**
(в `route_problems.json` снова «бродит», в `learned_routes.json` нет `traps`) — N1 ещё не собран.
- [~] `//aibot wipe confirm`: все боты выходят из мира, удаляются **все** персонажи на аккаунтах `aibot_` (удаление ядра `GameClient.deleteCharByObjId`:
      уровень, вещи, склад, квесты, скиллы, переменные), личная память `data/aibots/memory/*.json` → `data/aibots/archive/<время>/memory/`
      (биографии, отношения, воспоминания, карьера, уроки — можно вернуть), имена → `retired.txt` (новым ботам не даются). Хроника получает событие «ушло поколение».
      **Остаётся**: `learned_routes.json` (37 дорог: Siff/Elven Ruins, Alberius, Adventure Guildsman и 32 выученных ботами), ловушки, `learned_skills.json`,
      `route_problems.json`, `chronicle.json` (старые боты — легенды мира), KB, все *.ini.
- [~] `//aibot roster [n]` (по умолчанию 31): n ботов 1 ур., каждому — призвание из всех 31 вторых профессий по кругу (`AiCareer.ROSTER`), базовый класс
      этой профессии, стартовая деревня расы, по одному в 2 с. Призвание сохраняется до первого входа — `ensureCalling` его не меняет, выбор профы на 20/40 идёт к нему.
      `roster 50` → каждая профа минимум 1, база: Human Fighter 9, Human Mystic 7, Elf F 6, Elf M 5, DE F 6, DE M 5, Orc F 4, Orc M 4, Dwarf 4.
- [~] Яма Глудио — встроенная ловушка (`AiLearned.SEED_TRAPS`), добавляется при загрузке, даже если старая сборка стёрла `traps`.
- [~] **N1c «Память предков»** (пользователь 06.11): при `wipe` каждый бот с файлом памяти становится **предком** в `data/aibots/legacy.json` (`AiLegacy`):
      раса, пол, класс и уровень из БД, происхождение, биография, легенда, 3 последние главы, 6 воспоминаний, 4 главные связи (игроки/боты: друг/враг, кто кого убил,
      2 заметки), судьба («ушла из мира на 34 уровне, Artisan (дата)»). Каждый **новый** персонаж (roster и `//aibot spawn`) получает 1–2 предков (50/50):
      первый — своей расы (3 из 4 — родня: мать/отец, старшие сестра/брат, бабушка/дед, тётя/дядя, двоюродные), второй — любой расы (друг/подруга, сосед, сослуживец,
      наставник, знакомый по таверне, побратим/спутница); раздаются тем, кого помнят меньше всех (`given`). Хранится в `memory/<бот>.json → heritage`.
      Промпт: всегда 1 строка «Из прошлого поколения ты знаешь по рассказам: …»; рассказы целиком (~1 200 знаков на предка) — только если в реплике/последних 4 строках
      его имя (и кириллицей), слово родства («мама», «дед», «сосед»…), «предки/семья/легенды/поколение», или собеседник есть в его связях (тогда — что предок говорил о нём,
      «чужой опыт — судишь сам»); указание пересказывать «как предание у очага, можно приукрасить, но не жил их жизнью». Бард вплетает предков в биографию нового бота.
      Харнесс на 19 настоящих файлах: 50 ботов → каждый предок у 3–5; «как дела?» — 0 знаков; «расскажи про двоюродного брата» — только он, 1 282 знака; «privet» от Admin —
      только связь с Admin; кириллица «Алекс» — находится; `heritage` сохраняется.
- Уроки старых ботов **не переносятся**: 11 ботов, 22 строки, в основном ошибки разбора 4B («bolder», «avoid_place», повторы); полезные «из опыта»
  (запас банок, оружие по грейду) уже делает код. Лежат в архиве.
- [ ] Проверка: стоп сервера → `09_build_bots.bat` → старт → в игре `//aibot wipe confirm` → `//aibot roster 50` → ночь. Claude: N1 по шагам выше + первые квесты
      (сдано/брошено по классам), профа 20 у всех, деньги (копилка на профу, шмот, банки, вклад в банк).

### Проверка N1 + N1b — прогон 06.11 09:54–10:26 (35 ботов roster 35, ~32 мин; разбор Claude 06.11, полный — проект `claude/n1_test_2026-11-06.md`)
- [x] wipe 09:49: 19 ботов → предки, 21 персонаж удалён; roster 35 в 09:50–09:51. N1: WATCHDOG 7 раз, TOWN REPLAN, /unstuck — работают; пинг-понга колец нет.
- Итог: +уровней люди-воины 10.1, тёмные воины 10.0, люди-маги 9.8, гномы 8.5, эльфы 8.4/7.8, тёмные маги 5.3, орки 7.0/**4.5**; квестов сдано 27, брошено 10 (все — «нет дороги»).
- Причины (по логу и коду): (A) две цели по очереди — квест и баф гида (порог 4500 без гистерезиса) + вход на дорогу всегда с 1-й точки → мост у эльфов (Torard, Pervin, Iseth, Zarin);
  (B) траты: банки и SoE раньше зарядов, слоты по цене → 10 из 15 магов без SpS, поход «за зарядами» покупал бижу; (C) квесты новичка на заряды (257/260/265/273/293) с ценой 0,
  15 из 35 с `route GRIND` (стратегию не получил ни один: фон 8B на CPU писал биографии по 112 с, стратегия стояла 5-й) и лимит 40%; (D) орки: дороги плато не связаны (N2).

### Ядро (Core) 06.11 — «одна цель, квест не бросается, ИИ решает, траты по роли» (модуль 35 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс; в игре — ждёт)
Пользователь 06.11: «комплексно; характер не влияет на выгодные квесты; бот пытается квест выполнить, модель помогает (прохождение, другие боты, разведка, деньги в глобал-чате)».
- [~] **Одна цель за раз** (`AiIntent`, новый): заявки с приоритетом и бюджетом; **детектор качелей** — 4 смены цели между двумя «хозяевами» за 3 мин, а бот в радиусе 3500 →
      слабая цель на 20 мин в остывание (баф гида), две главные — переплан сразу (а не через 8 мин сторожа). Баф гида: начатый ход держится (гистерезис ×2 радиуса, бюджет 3 мин).
      Харнесс: последовательность Torard (мост) — качели на 4-й смене, гид в остывании; те же цели вдали — качелей нет.
- [~] **Вход на дорогу по пути** (`AiMove.entryPoint`): точка дороги с наименьшим остатком пути до цели среди достижимых за один хоп, а не 1-я.
- [~] **Квесты без характера**: выгодные (очки ≥ 150) и вехи новичка — для всех, лимит 40% и `route GRIND` отключают только мелкие. Награда считается с зарядами для новичка
      (6000 SS / 3000 SpS по 7/15 адены, только если ещё не получены: `NEWBIE_SHOTS_RECEIVED`); сначала квест на заряды своей деревни (257/260/265/273/293, награда при счётчике < 1),
      потом расовый 101–108 (при < 2) — иначе первая награда сгорает. Открытые шаги («любой из предметов, сдать когда угодно»): копит 10 (бонус +1000), сдаёт, квест закрыт.
      Харнесс: открытых шагов 42 (257, 260, 265, 273, 293, 267, 292 и высокоуровневые повторяемые).
- [~] **Лестница помощи** (`AiRescue`, новый) вместо «GIVEN UP, бан 3 ч»: разведка (точки на кольцах 1200/2500/4000 вокруг цели, к которым геодата ведёт; дошёл — путь
      в `learned_routes.json` для всех) → деньги на ТП (ближайший бот с адена ≥ нужно + 3000 в 15 000: крик в глобал, подходит, настоящий трейд `AiSocial.giveAdena`; нет — крик игрокам и
      копит, квест ждёт) → **разбор моделью** (факты + прохождение l2db + что пробовал → scout / money / guide / later) → ждёт проводника 10 мин → «позже» (уровень или 30 мин).
      Пока квест ждёт, бот охотится. 2 полных круга без успеха — квест бросается (бан NPC для всех — только тогда). Мобы сильные — ждёт +2 уровня или 60 мин.
- [~] **Решения — на быстрой модели** (`AiLlm.requestDecision`: чат-модель 4B на GPU, приоритет «бот» — выше фона, ниже игрока): стратегия (сначала тем, у кого её не было) и разбор
      застрявшего квеста идут каждый тик своей дорожкой, биографии и хроника остаются на 8B и их не держат.
- [~] **Траты по роли** (`AiBrain.planTrip`): 6 банок → заряды (до 70%) → остальные банки → SoE; заряды для новичка считаются как магазинные и ставятся в авто-заряды первыми;
      оружие может взять весь фонд; маг копит на следующее оружие (не покупает броню в занятые слоты); части сетов с «Casting Spd» (Devotion, Clan Oath, Karmian, Avadon…) для мага
      дороже любой вещи того же грейда, берут остаток фонда, маг копит на них. Харнесс: маг 9000 адены и 3000 SpS — SpS не покупает, рог, «saving for Tunic of Devotion»;
      маг 40 000 + 20 000 в банке — Cedar Staff + Tunic/Stockings of Devotion + Leather Helmet (сет полный).
- [~] `/unstuck` у игрока — 20 с вместо 5 мин (`Player.ini UnstuckInterval = 20`, ставит `setup\09`).
- Не сделано (следующие задачи): **туториал** (2 × 200 SS / 100 SpS: квест Q255 ведётся событиями клиента, у бота его состояния нет — нужна эмуляция шагов),
  **статы вещей в KB** (P.Atk/M.Atk/скорость каста из датапака вместо цены), **N2 для стартовых деревень** (пересборка дорог, геодата ~600 МБ, ~40 мин).
- [x] **Проверка** — прогон 06.11 12:07–14:55, разбор ниже («Проверка Ядра»); найденное исправлено в Core 06.11b. Было: стоп сервера → `setup\09_build_bots.bat` → `start_server.bat` → (боты уже 1–16 ур.; для чистой проверки — `//aibot wipe confirm` и
      `//aibot roster 35`) → 2–3 ч. Claude: debug.log — `INTENT OSCILLATION`, `RESCUE START/SCOUT/ASK/ANALYSE/RESUME`, `TRADE gave`, `incl. N beginner shots`, `items handed in`,
      `saving for`, `STRATEGY -> answer ... (chat model, decision)`, `joins at point`. Цели: ни одного цикла > 3 мин; брошено < 1/3 от сданных; у всех 6+ ур. — квест на заряды сдан;
      у каждого бота стратегия от модели за первые 15 мин.

### Проверка Ядра — прогон 06.11 12:07–14:55 (~50 ботов, 2 ч 48 мин; debug.2/1/debug.log, 476 тыс. строк; разбор Claude 06.11)
- [x] Сделано по Ядру: RESCUE работает (START 111 / SCOUT / ANALYSE 104 / RESUME), трейд денег между ботами — 28 передач, заряды новичка в оценке — 112, «saving for» — 1 288,
      стратегии от модели — 442 (4–5 с, решения на 4B), вход на дорогу по пути — 987. Квестов сдано 145, брошено 88 (цель «< 1/3» не достигнута).
- [ ] Не так: (1) **7 ботов стояли в закрытых дверях клан-холлов** (Ulvin 85 мин, Peros 57, Ulan 45, Belix/Valka/Perna/Isus 20–26): склад искался среди всех NPC,
      а Black (35384) и Horner (35400) — менеджеры клан-холлов; путь ядра до них шёл сквозь дверь, ядро остановило бота на линии двери, оттуда не принимается ни один шаг;
      сторож в городе только перепланировал. (2) Ходьба: 1 266 «NO WAY», 1 492 «cannot get onto the road», 262 unreachable — хоп-планировщик угадывает, путь ядра ≤ 3 500 и без дверей.
      (3) **Все 27 «качелей» ложные** («идёт к мобу Wolf» ↔ «идёт к мобу Elder Wolf») — каждая отправляла бота в город. (4) Self Heal в авто-бафах — маги лечились каждые 10 с.
      (5) Выученная дорога к Bezique (Admin, 14:37) включала телепорт TI→Gludin; бот из Gludio (14:44) не «присоединялся» (дальше 3 000) и кричал «не могу найти дорогу».
      (6) Разведка шла хопами за 160 000 (Kirek из Elven Ruins к Gludin). (7) Смертей 588 за 2.8 ч (~4/ч на бота) — отдельная задача N6.

### Core 06.11b — «дорога всегда находится», двери клан-холлов, SoE 10 с, хил, окно отладки и навыки ИИ (модуль 38 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс на геодате; в игре — ждёт)
Устройство — ARCHITECTURE 18h.
- [~] **`AiPath`** (новый, тело: геодата + двери): A* генератора дорог (те же клетки, слои, NSWE) без лимита ядра, 600 тыс. клеток (~0.5 с), 2 фоновых потока, кэш 10 мин;
      закрытые двери — стены (30 вокруг линии двери), точки, где бот застрял, — стены для повторного поиска; путь режется на хопы ≤ 1 200, каждый проходит `canMoveToTarget` ядра.
      Цель-NPC: допуск до (arrive−20)/16 клеток, NPC «под крышей» (геодата выше спавна) — ищется на его высоте.
      Харнесс (реальная геодата 18 регионов, все «NO WAY» ≤ 14 000 из лога): найдено 163 из 173, «cannot get onto the road» — 29 из 31; среднее 48–83 мс, максимум 654 мс; ни одного хопа, который ядро бы не прошло.
      Не найдено: подъёмы на плато/горы длиннее бюджета (c90 нашёлся с 400 тыс. клеток, путь 19 600) и закрытые карманы (бот в кармане из 22 клеток — его ловит «замёрз»).
- [~] **`AiMove`**: цель ≤ 9 000 не по прямой → сразу путь `AiPath` (как дорога «GEO PATH»); вход на дорогу и «застрял на дороге» → путь до точки дороги (остаток дороги приклеивается);
      каждая неудача (стоит 4 с, топчется, нет хопа, 90 с без продвижения, у цели без прогресса) → новый поиск с обходом места (до 4 на цель), потом старые способы;
      путь ядра через закрытую дверь больше не считается проходом. **Замёрз**: хочет идти, не занят, 10 с не сдвинулся на 25 → в закрытой двери или второй раз за 90 с — /unstuck, иначе шаг в сторону и план заново.
- [~] **NPC клан-холлов** (`AiSocial.isPrivateNpc`: ClanHallManager, ClanHallDoorman, всё в ClanHallZone) не находятся ни одним поиском NPC. Сторож N1 в городе: не сдвинулся на 600 за 14 мин — /unstuck.
- [~] **Качели**: хозяин цели — дело, а не текст («идёт к мобу …», «бродит по месту охоты», «идёт на охоту» = охота; всё «… квест «Q» …» = квест Q); если одна из целей — квест или поход в город,
      вторая остывает, переплана охоты нет. **Граница 1 800 у NPC квеста**: подошёл сам — держит до 2 700.
- [~] **Выученные дороги**: часть до последнего телепорта отбрасывается; `AiLearned.entryTo` — где начинается дорога к цели: квест едет туда (дорога/ГК), потом идёт ею; NPC с выученной дорогой никогда не «нет дороги»;
      нужда «проведи меня» и спасение квеста закрываются, как только кто-то научил любого бота. Разведка — только ближе 15 000; фраза модели в общий чат — если рядом настоящий игрок (1 500) и не чаще 10 мин.
- [~] **SoE 10 с / /unstuck 20 с** (`AiBot.startEscape`): бот стоит, игроки видят каст (2013 / 1050), телепорт и свиток — в конце; поход в город, переплан из города, поручение «в город» дальше 2 500 —
      SoE, без него /unstuck (пешком — только ближе). Паника: бежит, пока мобы гонятся (до 45 с), читает, когда отстали. `setup\10_server_rules.ps1` шаг 6 — SoE 10 с и для игроков.
- [~] **Хил**: из авто-бафов убраны лечилки, крафт, Bandage (только эффекты с длительностью); самохил (Self Heal / Heal / Battle Heal) — при HP < 65%, не чаще 6 с (ниже 30% — сразу); в PvP тоже.
- [~] **Окно отладки** `//aibot panel` (`AiPanel`, новый): вкладки Боты (имя, уровень, место, HP, что делает, [ТП]) → Бот (состояние, квест, нужда, путь, [Позвать]/[Стоп]/[Своё дело]) → Инвентарь
      (надето [Снять], сумка [Надеть]/[Исп.]/[Удалить], добавить по id или имени) → Квесты (cond, шаг, нужда, спасение) → Эффекты (бафы/дебафы, время, [Снять]) → Навыки ИИ ([Выполнить]/[Забыть]/[Стоп], «Новый навык»).
- [~] **Навыки ИИ** (`AiBehavior`, новый, без ядра): модель (4B, приоритет игрока) пишет программу из 16 действий (find_mob, find_player, go, hit, attack, wait, assist, follow, say, emote, use_skill, use_item,
      rest, pickup, stop_if, go_town) с повтором; код проверяет шаги; навык — всем ботам (`learned_skills.json`, поле `program`); в чате — по названию или ключам (do_skill), «новый навык: …» в чате — то же, что кнопка.
      Режим BEHAVIOR: любая команда игрока прерывает; лидер ушёл > 4 000, HP < 20%, 45 мин — конец; итог шёпотом лидеру. Харнесс: разбор/сериализация программы, схема — валидный JSON. Модель в облаке не проверялась.
- [ ] **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (шаг 8 запускает `10_server_rules`) → `start_server.bat` → 1–2 ч. В игре: `//aibot panel`; «Новый навык: собрать пачку - бей мобов в радиусе 1000 от меня,
      не по ассисту, и подводи их ко мне по одному» → «собери пачку»; «бей по ассисту». Claude: debug.log — `geodata search`, `GEO PATH`, `FROZEN`, `starts reading`, `BEHAVIOUR`, `HEAL self`,
      число «NO WAY» / «cannot get onto the road» (было 1 266 / 1 492 за 2.8 ч), боты > 10 мин на одном месте (было 7 по 20–85 мин), брошенные квесты «нет дороги».

### Фаза 2 06.11c — «вместе с 20 уровня»: группы ботов и рынок бафов (модуль 40 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; полная сборка ядро+модуль 1 657 файлов — 0 ошибок; харнесс торга/подбора; в игре — ждёт)
Устройство — ARCHITECTURE 18i. Ответы пользователя (квиз 06.11): бафы 2 ч; повод — 2 смерти и/или 2 побега, медленные убийства, иногда просто так; ±5 ур., маги/бафферы/хилы до ±9;
двух одинаковых проф в пати нет; бафферы после 45–50 соло не качаются; скидка/бесплатно, если качают на мобах своего уровня; откликаются не все (дела, характер), но обычно кто-то; в пати 1–3 ч по выгоде и делам, за продление — торг.
- [~] **`AiGroup`** (новый, решения): с 20 ур. бот сначала соло; просит пати при 2 смертях/побегах за 30 мин, медиане убийства > 35 с (6 последних соло-убийств мобов своего уровня), иногда просто так
      (каждые ~20 мин шанс 12% × общительность), баффер/хил с 45 — всегда. Доска «ищу пати» (10 мин; крик в шаут — только если онлайн настоящий игрок, не чаще 2 мин на сервер).
      Свободный бот (охота, нет команды игрока, не в походе, не в сделке) откликается по характеру: 0.3 + 0.4 × общительность, +0.25 если сам мучается, +0.35 баффер 45+, +0.15 друг, −0.6 недруг, −0.25 свой квест;
      отказ помнится 10 мин; дальше 10 мин дороги — «далеко». Подбор: ±5, с магом/баффером/хилом ±9, без дублей профы, до 5 человек. Лидер — лучший дамагер (баффер, собравший пати, отдаёт лидерство).
      Лидер качается своей логикой зон (окно мобов: +1..+3 уровня сверху, снизу не ниже «самый высокий воин − 6»), остальные — ASSIST; бафферы/хилы не бьют, а лечат и бафают с места.
      Далёкие идут к лидеру планировщиком дорог (≤ 10 мин), лидер в городе / мёртв — ждут на споте 6 мин. Контракт 60–90 мин → оценка: %уровня/ч в пати против соло до пати, смерти в пати (3 за час — уход),
      дела (нет банок и сосок, перегруз — уход с билетом вернуться через город, 20 мин); выгодно (≥ 1.1) — +30–60 мин, до 3 ч; так себе (0.8–1.1) — просит за продление: банки, помощь с квестом
      (пати полчаса идёт на его квест, он лидер), бафф от того, кто умеет, или адену (торг 3 раунда; ~8×ур² × жадность в час: Lv30 ~7 900); плохо — уходит. После пати 15 мин без поиска, 10 мин без откликов.
- [~] **`AiBuffs`** (новый, решения): каталог 39 бафов Interlude (по датапаку: воинам — Haste, Might, Guidance, Death Whisper, Focus, Vampiric Rage...; магам — Acumen, Empower, Concentration,
      Wild Magic, Clarity...; всем — Wind Walk, Shield, Magic Barrier, Blessed Body...; чанты и PARTY_MEMBER — только в пати: продавец делает пати на время продажи). Похожие эффекты (Might / Chant of Battle) — один.
      **Бот ↔ бот**: с 20 ур. раз в ~75 с — нехватка (нет или < 10 мин) → продавец-бот ближе 3 500 (или оба в одном городе); торг кодом (цена ×(1 + ур./20) × жадность; продавец не ниже пола, покупатель
      не выше лимита из свободной адены (30% сверх запаса ур.×400); до 3 раундов, реплики — шаблоны вслух/шёпотом), друг (≥ 60) и сопартиец — бесплатно, приятель (≥ 30) — −30%.
      Подходит → платит трейдом → продавец кастует; не дошло — возврат доли. Таймауты: дойти 90 с, вся сделка 4 мин; кулдаун пары 30 мин (неудача) / 20 мин (успех).
      В пати бафферы бафают всех сами (`AiCombat.partyBuff`, раз в 2.5 с, 35% MP на хил). Баффер в городе иногда пишет в торговый чат «Бафаю: …» (если онлайн игрок); покупатель без продавца-бота — «Куплю бафы…».
      **С игроками** (действия модели `sell_buffs` / `buy_buffs`, карточки в `kb\actions.json`): count = цена игрока, target = город встречи. Код держит цену, пол/лимит и раунд (строка «Бафы:» в промпте),
      встреча — у телепортиста города: время дороги по планировщику (ходьба +20%, телепорт 20 с, SoE 14 с) ≤ 10 мин и деньги на телепорт; не успевает / нет денег / нет дороги — пишет причину и город ближе,
      а другой бот, который успеет, шепчет игроку своё предложение. На месте: продаёт — ждёт трейд с адена (крючок H4), потом кастует; покупает — считает бафы от игрока и платит долю. Ждёт 10 мин.
- [~] **Бафы 2 часа**: `setup\10_server_rules.ps1` шаг 7 — `EnableModifySkillDuration = True`, `SkillDurationList` = 86 бафов классов по 20 мин → 7200 с (своё средство ядра, XML не трогаются);
      песни/танцы остаются 2 мин (только в пати, не продаются).
- [~] **Окно отладки**: карточка бота — строки «Группа» и «Бафы»; `[Группы и сделки]` — доска LFG, пати ботов, сделки.
- [x] **Харнесс** (`harness/p2/GroupBuffTest`): 20 000 торгов — цена всегда между полом продавца и лимитом покупателя, ≤ 9 реплик, сделка в 64% платных, средняя цена 80% от первой;
      подбор — 10 случаев (±5/±9, дубль профы, полная пати); цены (Lv25, 3 бафа: 2 300–3 600; Lv40, 8 бафов: 6 050–9 450); пороги контракта; триггеры (медиана 40 с, смерть + побег).
- [ ] **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (шаг 8 запускает `10_server_rules`: бафы 2 ч) → `start_server.bat` → 1–2 ч с ботами 20+.
      В игре: `//aibot panel` → `[Группы и сделки]`; шёпотом баферу-боту «бафнешь?» → «давай за N» → «встретимся в Гиране»; боту «могу бафнуть за 2к». Claude: debug.log — `GROUP`, `BUFFS`,
      «вступил в группу», «остаюсь в группе», «вышел из группы», «купил бафы», «не сторговались»; сколько пати, сколько держатся, XP в пати против соло, сделки и их срывы.

### Фаза 2b 06.11d — «пачка прикрывает своих», дуэли, PvP по флагу, PK (модуль 41 файл + крючок H6 собраны javac 21 против ядра a4c31517 — 0 ошибок; полная сборка 1 658 файлов — 0 ошибок; в игре — ждёт)
Устройство — ARCHITECTURE 18j. Квиз 06.11: PK — любые игроки; PvP по договорённости — до смерти; частота — редко (≈ раз в 2–3 ч на бота, драчливые чаще).
- [~] **Реагр**: моб на баффере/хиле/маге пачки — воины бьют его первыми; рыцари тянут агро-скиллом (Aggression, Tribunal, Judgment, Aura of Hate), остальные — уроном; маги и саппорты не тянут.
- [~] **Отпор пачкой**: на сопартийца напали — смелость +0.25…+0.45, трусы тоже отвечают; бот-«друг» обидчика всё равно защищает своего сопартийца.
- [~] **`AiPvp`**: встречный в 600 (±5 ур., не на мобе) — дуэль (общительным чаще) или PvP «пвп по флагу?» (агрессивным чаще), бот отвечает по характеру; игроку — окно дуэли / его первый удар;
      флагнутый прохожий — цель для агрессивного (15%); вызов игрока на дуэль боту — крючок **H6** (`setup\09_build_bots` вставит сам), бот отвечает по характеру. После дуэли — «gg», отношения +.
- [~] **PK**: `PkPlayers = any` (по умолчанию; `10_server_rules` шаг 8 правит существующий `server\game\data\aibots\life.ini`); `DuelPerHour 0.5`, `PvpPerHour 0.25` — новые ключи life.ini (дописываются сами).
- [ ] **Проверка** (пользователь): как у Фазы 2 (одна сборка). В игре: встать рядом с ботом 20+ своего уровня в поле — подождать вызов (редко; для теста `DuelPerHour = 20` в life.ini и `//aibot reload`);
      кинуть боту дуэль (/duel), ударить бота, вызвавшего на PvP; в пачке ботов подвести моба к хилу. Claude: debug.log — `PVP`, `PEEL`, `DUEL`, «вызвал на дуэль», «принял», «дуэль с … победил».

### Core 06.11e — «встреча двух ботов, бой по дороге, обход агра, ТП ГМа, окно ГМа на доске» (модуль 42 файла собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс пути на геодате; в игре — ждёт)
Разбор прогона 06.11 22:01–22:11 (≈50 ботов, debug.log 28 743 строки) и отзыва пользователя (Iska / Peros, ТП ГМа, панель, ГМ-шоп). Устройство — ARCHITECTURE 18k.
- Причины (по логу и коду): (1) Peros согласился дать Iska 1 700 (22:07:55, 8 509 далеко) и стоял: в `AiRescue` у донора не было роли — шёл только просящий; к тому же Peros сам
  застрял — `AiHunt.engage` каждый тик делал `move.reset()`, путь к мобу из кэша только планировался, а «насос» при включённом автобое не работает (4 мин «stands idle, autoplay true»).
  (2) Iska шёл через лагерь скелетов (путь в 32–70 от мобов), его били, а `isUnderAttack()` молчал: моб ближнего боя не ставит себе `getTarget()`, жертва — только `getAI().getAttackTarget()`;
  нет отпора, нет паники, спасение квеста вело дальше — умер в 300 от Peros. Тот же баг ломал «отбиваюсь по дороге» (AiErrand/AiTrip/AiQuest) и «не красть чужих мобов».
  (3) Помогать встречному боту не умел никто; во время спасения они торговались о бафах (22:09), а в 22:10:43 Peros вступил в пати к Kirek и улетел SoE в Дион — обещание его не держало.
  (4) «poshli vmeste» — ответ Peros на крик Kirek «кто в пати?» (AiGroup), сказан в общий чат рядом с ГМом. (5) ТП ГМа (22:10:37, Iska -14312,126472 → -43815,114529): `teleToLocation`
  ядра ждёт пакет `Appearing` от клиента — у бота клиента нет, он невидим и «move-disabled» навсегда (свои телепорты боты доводят сами, чужие — нет). (6) Панель: окно 280, подписи по-русски
  (у NA-клиента нет кириллицы — пустые кнопки), каждое нажатие — «Are you sure?»: `admin_aibot` нет в AdminCommands.xml, Mobius сам добавляет такую команду с confirmDlg = true.
  (7) ГМ-шоп: текстуры `bigbutton` не из Interlude — клиент рисовал маленькую кнопку под длинной надписью (то же у Class Manager и крафтеров Гирана).
- [~] **Кто кого бьёт** (`AiBot.victimOf/onMe`): цель атаки ИИ моба (пока он в ATTACK), иначе его таргет; все проверки «моб на мне / на нём» (8 файлов: отпор и паника, фокус на обидчике, «не воровать чужих мобов» —
      `AiHunt.freeOrMine`, реагр, ассист, навыки ИИ, PvP «моб на нём»).
- [~] **Встреча двух ботов** (`AiMeet`, 42-й файл, без ядра): деньги на ТП из `AiRescue` — общая встреча; оба идут навстречу (донор останавливается в 600 и ждёт), на бота напали — отбивается
      (`fightBack`: обидчик с меньшим HP, паника/SoE), на партнёра напали в 1 800 — помогает (`AiCombat.engage`, из города сначала выходит), трейд — только когда никого не бьют и стойка боя
      прошла (или 20 с тишины). Конец: трейд, смерть/выход, у донора нет денег, 3 раза нет дороги, 6 мин. Бот во встрече занят: не берёт бафы/пати/дуэли; команда игрока — первая.
      Неудачный донор не просится повторно в этой ступени, ступень денег — 12 мин (2 встречи). Реплики «держись, помогу», «держи N», память обоим. Окно ГМа: «Meeting», вкладка Groups/Deals.
- [~] **Обход агра** (`AiPath` + `AiMove`): круги агрессивных мобов (агро-радиус + 150; вес ×0.3 моб на 10+ ур. ниже, ×2 на 3+ выше) — мягкая цена в A* (+3 клетки за клетку внутри),
      хоп не срезает лагерь, который обошла клеточная тропа; такие пути не кэшируются. Прямая дорога через лагерь → путь по геодате; на ходу — «впереди агро» (следующая точка и после неё):
      новый путь в обход (к цели, а для далёкой — к точке дороги за лагерем), не чаще 5 с и 6 раз на цель; лагерь вокруг самой цели и мобы, сквозь которых обхода нет, не обходятся.
      Только на «дорожных» целях (не «идёт к мобу» и не «бродит по месту охоты»). Харнесс (геодата 18_21, мобы из лога): путь Iska → Peros без обхода пересекал 4–5 кругов, с обходом — 0,
      длина 8 974 вместо 9 546, 86–123 тыс. клеток, 158–214 мс, все хопы проходят `canMoveToTarget`.
- [~] **Бой с мобом под AiCombat** (помощь партнёру): паника охоты всё равно работает (`AiHunt.panicDue` → `AiCombat.abandon` без возврата режима → бегство/SoE).
- [~] **ТП ГМа** (`AiBot.watchTeleport`, насос 0.6 с и тик): телепорт висит > 1.2 с — чужой (//recall, //teleport, панель ГМа, скрипт, ивент) — бот доводит его сам (`onTeleported`), путь
      строится заново, событие в память («ГМ X перенёс меня к себе»), ГМу рядом — «Опа, я тут. Спасибо!». Панель: [Summon] — к ГМу без смены дома (`//aibot recall` по-прежнему меняет дом).
- [~] **Охота: путь к мобу**: `engage` не сбрасывает ход к тому же мобу; путь из кэша `AiPath` сразу заказывает первую точку (`requestGeo` → `roadStep`).
- [~] **Чат группы**: «го вместе» / «я пошёл, спасибо за пати» — в чат пати, не в общий.
- [~] **Окно ГМа** `//aibot panel` — на Community Board (большое окно, 760 шириной): шапка с кнопками Bots / Groups/Deals / Refresh / Close, у бота — вкладки-кнопки Card / Inventory / Quests /
      Effects / AI skills; список ботов — таблица (имя, ур., класс, HP, где, что делает, Go / Summon) по 15; карточка — слева состояние, справа кнопки действий; инвентарь — надето + добавить
      слева, сумка по 14 справа. Все подписи английские, тексты ботов — транслитом (как в чате). Кнопки — текстуры стандартной админки (`L2UI_ch3.smallbutton2`). Страница ≤ 12 000 знаков.
      `setup\10_server_rules.ps1` **шаг 9**: `<admin command="aibot" accessLevel="100" />` в AdminCommands.xml (сервер и dist) — без попапа подтверждения. Справка `//aibot` — по-английски.
- [~] **ГМ-шоп** (`src\datapack\html\merchant\50100*.htm`, генератор `kb\tools\gen_gmshop.py`): шапка, две колонки кнопок 130 (smallbutton2), короткие подписи, кнопка Back;
      `LiveServer.java` (Class Manager) и `GiranCrafters.java` — те же текстуры вместо `bigbutton`.
- [ ] **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (шаг 8 → `10_server_rules`, шаг 9 — AdminCommands) → `start_server.bat` → 30–60 мин. В игре: `//aibot panel`
      (большое окно, кнопки с текстом, без «Are you sure?»), Summon/Go, `//recall <бот>` (бот виден, говорит «спасибо»), ГМ-шоп у NPC 50100. Claude: debug.log — `MEET` (START/HELP/END OK|FAILED),
      `keeping out of N aggressive monster(s)`, `aggressive monsters ahead`, `fights the attacker first`, `moved by GM`, `FIGHT END`; число смертей «по дороге» (`help:`, `идёт к NPC`, `идёт на охоту`).

### Ночь 07.11 00:20–10:25 (50 ботов, 10 ч; debug.8…debug.log, 1,85 млн строк; разбор Claude 07.11) — проверка Core 06.11b/e + Фаза 2/2b
- Уровни: от −8 (Ulvin 15→10, Dimen 18→11, Halor 17→12 — откат опыта от смертей) до +33 (Rusok 15→48); у 14 ботов к утру < 20. Профа: 1-я — 21 бот, на Lv 22–44 (не на 20);
  2-я — ни у кого (Lv 40–48: 15 ботов). Квесты: брошено 207, «NPC 32053 не на месте» — 1 026 проверок (квест 117).
- **2 976 смертей** (~6/ч на бота). Причины AiCoach: GEAR ~2 800 из ~3 700 разборов (оружие NG на 30–48), NO_POTIONS, TOO_STRONG, PACK. **349 — «убит самим собой»**: утопление ядра
  (`WaterTask`, 1% HP/с после шкалы дыхания) — у ботов «залипал» флаг воды и в городе (Coror 67 смертей подряд в Дионе, Halion 54, Kirek 50, Perna 47, Oleka 45), бот ещё и ходил «вплавь».
- Время: ходьба 54%, стоит 26% (в поле 13.5, в городе 12.3), бой 15% — **8.5 убийств/ч** на бота. Деньги: телепорты ГК **4.35 млн** (1 464 полёта: смерть → в город → снова туда же),
  все покупки 4.5 млн (банки 0.88 млн, свитки восстановления 0.78 млн, вещи петов, Priest Sword магам). «Копит на профу» — 1 636 планов похода (2-я — 1 000 000) → шмот не покупался.
- Стояли ≥ 10 мин: 109 эпизодов, 2 605 мин. **Isus — 10 ч** (квест к началу выученной дороги, телепорт 10 700, адены 385 — ни охоты, ни помощи); **взаимный ассист**: Kirek↔Elos 77 мин
  (Хейне, Kirek ещё и тонул, Elos лечил его 77 мин), Fenard↔Dimix 60, Orix↔Perna 83, Serka/Coror 64. Пати: 902 вступления, распад через 6 мин («лидер не возвращается», «не смог добраться»);
  сделки бафов: 683, из них ~566 «не сторговались» (бюджет покупателя 0).
- Вещи петов: 104 «чужих» предмета в gear.json (Canine, Wolf's/Hatchling's броня, «Monster Only»), 45 из них — в ГМ-шопе; Serar надевал Iron Canine 281 раз.

### Core 07.11 — «Стабильность»: вода, шмот по классу, профы вовремя, пати без тупиков, Alt+B (модуль 42 файла собран javac 21 против ядра a4c31517 — 0 ошибок; скрипты LiveServer/GiranCrafters — 0 ошибок; харнесс плана шмота на настоящем KB; в игре — ждёт)
Устройство — ARCHITECTURE 18l. Пользователь 07.11: 8 пунктов (профы, вещи петов, Kirek/Elos на мосту, отставание уровней, пати не рядом и смерти магов в Ant Nest, панель в Alt+B и инвентарь как Alt+V,
квесты не проходятся, шмот по классу и профе для 31 профы по ступеням <20 / 20+ / 40+ / 52+ / 76+).
- [~] **Вода** (`AiBot.waterGuard`, каждый тик): флаг WATER без WaterZone на месте — сброс счётчика (`setInsideZone(WATER,false)` до нуля) и `stopWaterTask`; в настоящей воде > 35 с — SoE / unstuck.
- [~] **Вещи петов** (п. 2): `kb\tools\kb_class_gear.py` убирает из gear.json 105 предметов (`for_npc`, «Only for wolves/hatchlings/striders», Monster Only); ГМ-шоп 9100101 (−22) и 9100111 (−23);
      `gen_gmshop.py` / `gen_economy.py` пропускают `for_npc`; `AiSocial.wearable` (isForNpc + условия предмета) — бот не надевает и снимает надетое; `AiData` отбрасывает их и из старого gear.json.
- [~] **Шмот по классу** (п. 8): `kb\class_gear.json` — 14 ролей (TANK, WARRIOR, DUELIST, POLEARM, DESTROYER, DAGGER, ARCHER, FIST, DWARF_LIGHT/HEAVY, NUKER, SUMMONER, HEALER, BUFFER),
      роль каждого из 89 классов (31 вторая профа, 3-я и база — по ней), план по грейдам NG/D/C/B/A/S: оружие (лучшее по P.Atk/M.Atk вида роли), 1-й и 2-й сет брони, бижа по M.Def, щит.
      `AiBrain.score`: грейд → вид оружия роли → стат → цена (а не цена); часть сета роли — +500/300 млн; до 2-й профы роль — по призванию (`AiCareer.targetClass`). Таблица — ARCHITECTURE 18l.
      Харнесс: Sorcerer Lv25 — Atuba Hammer + Tunic/Stockings of Knowledge; Lv45 — Deadman's Staff + Karmian; Bishop — Mithril → Divine; Warlord — Glaive/Orcish Poleaxe + Brigandine/Full Plate;
      Hawkeye — Light Crossbow (лук) + Manticore → Plated; маг Lv25 с 400 000 в походе берёт посох D + D-спириты.
- [~] **Профы** (п. 1): взнос в сумке и профа положена — покупка (не «квест за 0 адены/мин»); квест профы — пока денег нет; 2-я копится только после оружия грейда уровня (C на 40);
      цены — `life.ini` (Core 07.11b ниже: игрокам и ботам разные, есть 3-я профа).
- [~] **Зона по силе** (п. 4, 5): `AiHunt.gearLag` — уровень зоны ниже на 5 за грейд оружия и 2 за грейд брони позади уровня (до 12; новый грейд — через 3 уровня); лидер пати — по худшему в пати; место, где умер 2 раза
      (не квест), — на час прочь (`AiCoach`); бег из паники сбрасывается смертью и мирной зоной (Elos читал /unstuck сразу после воскрешения).
- [~] **Пати** (п. 3, 5, 7): вступают только боты в 3 мин дороги (было 10), догонять — до 4 мин, ждать лидера — 5; `AiBot.assistLoop` — двое ассистят/ходят друг за другом → лидер
      (или лучший дамагер) охотится сам; сторож: пати ботов / ассист бота без опыта 5 мин — бот уходит из группы и охотится (раньше пати сторож не смотрел).
- [~] **Квесты** (п. 7): недоступное место квеста (нет денег на ГК / дороги) — бот охотится и копит, с деньгами пробует снова (Isus 10 ч); начало выученной дороги недоступно — лестница помощи;
      NPC нет на месте 5 раз подряд — квест бросается, NPC в бан для всех; сторож-1 ставит квест на паузу 30 мин. Сделка бафов не начинается, если покупатель не потянет и самый дешёвый.
- [~] **Траты**: свитки восстановления — со штрафа 2+ и не больше 1/6 свободной адены.
- [~] **Окно ГМа** (п. 6): Alt+B у ГМа открывает панель (обёртка `HomeBoard` — `AiPanel.installBoard`, ядро не правится; кнопка «Server home» — обычная главная, игроки видят Alt+B как раньше;
      `_bbsaibot <вкладка> [бот]`). Инвентарь как Alt+V: кукла (серьги, шея, кольца, шлем, оружие, грудь, щит, перчатки, ноги, сапоги, волосы, лицо, бельё) и сумка сеткой 8×3 иконками предметов
      (`ItemTemplate#getIcon`); клик по надетому — снять, по сумке — надеть/использовать; режимы Info (имя, грейд, статы, цена) и Delete; страницы; Add item остался.
- [x] **Проверка по логу** (прогон 07.11 16:33–18:42, разбор ниже): вода — 0 смертей «убит самим собой» (было 349), вещи петов — 0 надеваний, смертей 1,1/ч на бота (было ~6), 1-я профа куплена у 25 ботов
      (все 50 000), уровни 12–34 за 2 ч. Alt+B и инвентарь иконками — в игре пользователем ещё не подтверждены.
- [ ] (было) **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (копирует kb\*.json с новым gear.json и class_gear.json, модуль, скрипты, мультиселлы) → `start_server.bat` → ночь.
      В игре: Alt+B (панель), вкладка Inventory (клик по оружию — снимает, по вещи в сумке — надевает), ГМ-шоп без Canine/Wolf's. Claude: debug.log — `WATER`, `ASSIST LOOP`, `WATCHDOG GROUP`,
      «takes off … pet», «the fee is in the bag», `blocked (` у квеста, число смертей «killed by <сам бот>» (было 349), смертей в час (было ~6), уровни утром (было 14 ботов < 20), профы на 20/40.

### Core 07.11b — «Цены и путь как у игрока»: профы, телепорты 0 / 1000, /unstuck, обход сильных агро (модуль 42 файла собран javac 21 против ядра a4c31517 — 0 ошибок; скрипт LiveServer — 0; крючок H7 — 0; харнесс пути и выбора зон на настоящем KB; в игре — ждёт)
Пользователь 07.11 12:18: 2-я профа — 100 000 боту / 500 000 игроку, 3-я — 5 000 000 боту / 1 000 000 000 игроку; телепорты в города бесплатно, в остальные места ровно 1000;
бот думает о дороге как игрок (из окрестностей Гирана во Floran: /unstuck → Гиран → ГК Дион → Bee Hive или Plains of Dion по уровню мобов → пешком, а не бегом из Диона). Боты пересоздаются.
- [~] **Цены проф**: `life.ini` `ProfessionFee1/2/3` (игроки: 50 000 / 500 000 / 1 000 000 000) и `BotProfessionFee1/2/3` (боты: 50 000 / 100 000 / 5 000 000); `AiLife.professionFee(tier, bot)`,
      `AiBrain.professionFee(tier)` — боту, `(tier, false)` — игроку. Менеджер профессий (NPC 50101, `LiveServer`) продаёт и 3-ю профу с 76 (раньше — только квестом). `setup\10` шаг 8 ставит цены
      в уже существующий life.ini; новый файл сервер пишет сам с теми же значениями.
- [~] **Телепорты**: `kb\tools\teleport_fees.py` — точка в TownZone датапака = 0, иначе 1000 (бесплатные остаются бесплатными, плата предметом не трогается); 145 файлов телепортистов, 76 изменено,
      оверлей `src\datapack\teleporters\**` (CRLF как в датапаке) + `kb\teleports.json`, `kb\travel.json`. `Player.ini MaxFreeTeleportLevel = 0` (было 40 — до 40 игрок летал бесплатно,
      а бот платил по KB; теперь одно правило). Крючок **H7** (`TeleportHolder`): нет скидки 50% в пн/вт после 20:00 — ровно 1000 всегда. Giran Harbor — не город (1000), Floran Village — город.
- [~] **/unstuck как нога пути** (`AiJourney.Kind.UNSTUCK`, `AiBot.castUnstuck`): без SoE план может начаться с /unstuck (20 с, стоимость 3000 шагов); `escapeArrival` = [x, y, z, 1 SoE / 0 unstuck],
      null — в городе или мёртв. Учтено в `AiBuffs.etaSeconds` (+24 с) и в описании пути.
- [~] **Обход сильных агро** (N2 а): `AiData` считает уровень агрессивных мобов зоны (его достигает пятая часть агрессивных, ≥ 3 шт.), `AiRoutes.setDanger` — уровень у каждого отрезка дороги
      (споты таких зон в 1000); для бота уровня L отрезок с мобами выше L+3 дороже на 60% длины за уровень, выше L+8 — в 8 раз (только если другой дороги нет). Поля по полосам в 5 уровней
      (кэш точек прибытия ~134 точки × полосы, ≤ 3000 полей), `field(x, y, z, level)`, `plan(..., level)` в AiMove, уровень передают AiHunt, AiErrand, AiQuest, AiBuffs, chooseZone/easierZone.
- [~] **KB: агрессия мобов** — `kb_load.py` считал моба без `isAggressive` мирным, а ядро Mobius — агрессивным (по умолчанию true + `aggroRange`): было 3 агрессивные зоны из 802, стало 719;
      npcs.json и hunting_zones.json пересобраны (отличаются только `aggro` / `aggro_share`; споты и id зон те же, routes.json не меняется). Новички (< 20) сильнее избегают агрессивных зон.
- [~] **Толпа в зоне**: с бесплатными ГК между городами все боты одного уровня шли в одну зону (харнесс: из 10 городов — одна и та же); теперь со 2-го другого бота в зоне (сопартийцы не в счёт)
      +0.75 уровня несовпадения за бота: 12 ботов Lv18 → 5 зон по 2–3.
- Харнесс (облако, KB с новыми ценами): окрестности Гирана → Floran, 5000 адены, без SoE: Lv12–18 — «/unstuck → Clarissa (Гиран) → Dion → Bee Hive 1000 → пешком»,
  Lv24–45 — «… → Plains of Dion 1000 → пешком»; с 300 адены — «/unstuck → Гиран → Dion (0) → пешком»; из Диона Lv12–18 — Bee Hive, Lv21+ — Plains. План 2–5 мс, первый на полосу ~200 мс, куча +48 МБ.
- [x] **Проверка по логу** (прогон 07.11 вечер): телепорты в города 0, в места 1000 — да; `cast /unstuck (` — 1 181 раз, из них ~1 050 у ворот города (**петля, исправлено в Core 07.11c**);
      «Plains of Dion» в планах — 76; разброс по зонам — да (кроме петель). Менеджер профессий в игре — не подтверждён.
- [ ] (было) **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (крючок H7, модуль, скрипты, kb\*.json; сам запускает 10: оверлей телепортов, Player.ini, life.ini) → старт →
      `//aibot wipe confirm` → `//aibot roster N` → ночь. В игре: Менеджер профессий (цены 50 000 / 500 000 / 1 000 000 000), ГК Диона: Гиран 0, Bee Hive 1000. Claude: debug.log —
      `cast /unstuck (`, «Bee Hive» / «Plains of Dion» в планах, `heads to hunting zone` — разброс по зонам.

### Прогон 07.11 16:33–18:42 (wipe 16:37, roster 50 новых ботов с 1 ур., ~2 ч 03 мин; debug.1 + debug.log, 337 тыс. строк; разбор Claude 07.11 вечер) — проверка Core 07.11 + 07.11b
Полный разбор — проект `claude/run_2026-11-07_evening.md`. Метрика `scorecard.py` по новому поколению:
- **Хорошо:** 44 убийства/ч на бота (ночь 07.11 — 8.5), смертей 1.1/ч (было ~6), утоплений 0 (было 349), вещи петов не надевались. За 2 ч уровни 12–34, медиана 20; 27 ботов ≥ 20,
  у 25 куплена 1-я профа (50 000). Квестов сдано 179 (Bring Wolf Pelts 42 — почти все расы летают на TI; Dwarven Kinship 21; квесты на заряды #257/#260/#265/#273/#293 — 44). LLM без сбоев (2 «NO ANSWER» хроники).
- **Плохо — петля «выбежал из города → SoE / /unstuck → снова»** (пользователь: Kalek и др. у Глудио): 1 214 /unstuck + 316 SoE от планировщика пути, ~1 050 из них в 1–5 тыс. от города.
  У 14 ботов 140–208 телепортов, 12–28 убийств/ч; Kalek, Norok, Loror, Ulka, Dimys, Elan — 1.5 ч на Lv 12–14 (медиана 20). Причина (харнесс на настоящем KB): из поля бота граф дорог
  входится только в 5000 от точки, а из точки воскрешения — по другим узлам; у ворот «от города» выходило на 5–10 тыс. дешевле, чем «отсюда», а /unstuck стоил 3 000 → каждый тик ~3 с
  и при случайной точке возрождения — снова /unstuck. У Ulka (уступ над Hidden Veins) и Kalek (край плато орков) ещё и одно и то же место застревания: после телепорта счётчик 5 неудач начинался заново.
- **Брошено 68 квестов:** 36 — «не дал квест» (#118, #123 — нужен спонсор академии клана; #333 — нужен Black Lion Mark, которого не даёт ни один скрипт; #505 — помощник Семи печатей, не квест),
  16 — «NPC слишком далеко, а телепорта нет» (#362 Woodrow в Giran Harbor ×9, #127 Klaus в Орене ×5, #161 Thalia ×2: квестовое место как «зона» без узла дороги в 5000 без обрыва
  считалось недостижимым, хотя план до точки находил Глудио → Орен), 11 — «мобы квеста недостижимы» (#107 Cave of Trials ×7 — та же причина, #106 ×2, #257, #164), 5 — тайм-ауты и «нет изменений» (#159 — ошибка шага в плане).
- **Смерти:** 50 из 118 — Venomous Spider / Prowler (Lv 18, агро) у места квеста Forgotten Truth (#106, Lv 10–15): квест ждал только «следующего уровня» и бот возвращался умирать (Perus, Haliel по 6).

### Core 07.11c — «Без петли SoE/unstuck у ворот, квесты не бросаются зря» (модуль 42 файла собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс планировщика и достижимости квестов на настоящем KB; в игре — ждёт)
Устройство — ARCHITECTURE 18m.
- [~] **Побег в пути только издалека** (`AiBot.escapeArrival`): SoE / /unstuck как нога плана (AiJourney) не предлагается ближе 8 000 к городу (точка воскрешения или ГК ближайшего города)
      и 10 мин после такого побега (`noteJourneyEscape` из `AiJourney.advance`). Аварийные побеги (паника, поход в город, «замёрз», N1) не затронуты. Харнесс: у ворот Глудио и плато орков
      план был «/unstuck → пешком» — теперь «пешком» (или ГК при деньгах).
- [~] **Одно место застревания 3 раза за 20 мин = дорога закрыта** (`AiMove.repeatedStuck`): стоит / топчется / «замёрз» в 500 от прежних точек застревания (любая цель, после телепортов) —
      цель сразу BLOCKED (место охоты / квеста — другое место, зона — другая), место пишется в `route_problems.json` для редактора путей (U4). Лог `STUCK … REPEATED`.
- [~] **Квестовое место достижимо, если достижим NPC** (`AiRoutes.Field.cost`): нет узла дороги в 5000 без обрыва — выход из узлов в 8000 по 2.5 за единицу (как начало поля и `AiJourney.exits`).
      Харнесс: Klaus (Орен), Woodrow (Giran Harbor), Baranka's Messenger (Cave of Trials) — теперь через ГК; по всему плану квестов недостижимых шагов 127 → 75, квестов с таким шагом 46 → 23.
- [~] **Далёкое место квеста** (`AiHunt.travel`): «далеко и нет денег» — только когда помог бы телепорт; если телепорта туда нет вовсе, а пешком дорога есть — бот идёт пешком.
- [~] **Квесты, которые бот не может взять:** `kb\tools\kb_quest_plan.py` — `NOT_FOR_BOTS` (118, 123, 333, 505 с причиной по скрипту), `kb\quest_plan.json` — 248 → 244 квеста (те же записи убраны);
      `AiQuest.noteRefused`: старт отказан 2 разным ботам — все боты до уровня отказанных пропускают квест 24 ч (лог `REFUSED to N bots`).
- [~] **Сильные мобы у места квеста** (`AiCoach.retreat`): убийца на 2+ уровня выше (TOO_STRONG) и выше бота больше чем на 3 — квест ждёт до уровня «убийца − 2» (до 3 ч), а не до следующего уровня.
- [ ] **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (модуль + kb\quest_plan.json) → `start_server.bat` → 2 ч или ночь (боты не пересоздаются: можно продолжить это поколение).
      Claude: debug.log — `JOURNEY cast /unstuck` / `JOURNEY read SoE` (было 1 214 / 316 за 2 ч) и расстояние до города при них (должно быть ≥ 8 000), `STUCK … REPEATED`, `REFUSED to`, «TOO FAR … no teleport chain at all»
      (было 16), смерти от Venomous Spider (было 50), уровни отстающих (Kalek, Norok, Loror, Ulka, Dimys, Elan).
- Осталось (не в этом блоке): 23 квеста с местами без узлов дороги (Thalia — #161, #218; Path to an Elven Oracle #409; Path to an Assassin #411 шаг 5; Path to an Orc Shaman #416 шаг 18; Primeval Isle #110/#125/#126)
  — это N2 (б) «уплотнить граф» или выученные дороги (провести бота). #159 Protect the Water Source — шаг cond 1 в плане «поговорить», а нужно охотиться (ошибка `kb_quest_plan.py`).

### Core 07.11d — «Квест — если NPC его даст; купоны на оружие» (07.11 вечер, по ответам пользователя; модуль 42 файла + LiveServer собраны javac 21 против ядра a4c31517 — 0 ошибок; в игре — ждёт)
Пользователь 07.11 19:28: (1) у квестов (не только начальных) есть условия — уровень, раса, класс и т.д.: смотреть, доступен ли квест этому персонажу, и если доступен — почему бы и нет (Bring Wolf Pelts на TI можно);
(2) деньги на профу у него (воин AnnaFrey) были к 20 сами: 600 сосок, ~45 банок, квест на соски (меч, эхо-кристаллы, 7000 NG), хлам продал; (3) Shadow-оружие боты тоже могли бы брать на купон, подходящее
классу, носить запасное. Поправка к разбору прогона: профы куплены вовремя — 23 из 25 ровно на 20-м, двое через 3–6 мин (раньше в разборе было «на 22–29» — ошибка чтения лога).
Устройство — ARCHITECTURE 18n.
- [~] **Доступность квеста** (`AiQuest.offered`): перед выбором бот «спрашивает» скрипт стартового NPC без похода к нему — тот же `onTalk`, что у клика игрока (`SpawnTable#getAnySpawn` → NPC, `Quest#getStartConditionHtml`,
      `Quest#onTalk`); страница со ссылкой квеста = даст, без ссылки («только для тёмных эльфов», «с 25 уровня», «принеси Black Lion Mark», «только академия клана») = нет. Созданное при этом состояние CREATED
      удаляется (`Player#delQuestState`, в БД не пишется). Кэш на бота 10 мин / до смены уровня. Только для квестов с `"probe": true` в плане: `kb_quest_plan.py` проверяет, что ветка State.CREATED
      в onTalk ничего не меняет (227 из 244; 17 «нет» — 22, 25, 115, 120, 242, 246, 334, 335, 343, 350, 504, 604, 620, 625, 636, 650, 655 — для них остаются отказ 2 ботам и NOT_FOR_BOTS). То же — для квестов на профу.
- [~] **Купоны на оружие** — данные из датапака (`kb_class_gear.py --datapack kb\source\datapack.zip`): 4 купона (7832 / 7833 Miss Queen, 8869 / 8870 Shadow D / C), 35 вещей в gear.json с полями `coupon`, `temp`
      (минуты носки у Shadow: D 90, C 120), в class_gear.json — `coupons` (NPC мультиселла и товары), `class_change_coupons` (1: 8869×15, 2: 8870×15 — как у мастеров village_master), `coupon_givers`
      (Miss Queen 31760: newbie_coupon — без профы, Lv 6–25; traveller_coupon — 1-я профа, Lv ≤ 25). В планы ролей купонные вещи не входят (их не купить).
- [~] **Купоны при смене класса:** Менеджер профессий (`LiveServer`, игрокам) и покупка профы ботом (`AiReflex.buyProfession`) дают 15 купонов Shadow D / C, как мастера в датапаке.
- [~] **Шаг похода COUPON** (`AiTrip`, перед EQUIP): купон Miss Queen своей ступени и уровня, ещё не взятый (событие её скрипта, `AiSocial.takeCoupon`); купон в сумке — у торговца из списка мультиселла
      обменять на лучшую вещь роли (`AiBrain.score`: вид оружия роли, стат, грейд по уровню), если она лучше своего постоянного оружия; Shadow — держит до 2 (носит + запасное), прочие — 1 (`AiSocial.exchangeCoupon`:
      купон FEE, вещь BUY — как MultiSellChoose). Остальные купоны лежат до следующего похода.
- [~] **Своё оружие — запасное** (`AiSocial.lastingScores`): под Shadow-оружием для продажи и планов покупок считается лучшее постоянное оружие из сумки — его не продают, бот копит и покупает настоящее
      оружие грейда; купонные вещи не продаются (KEEP). Надевание — по настоящей силе (`equipBest`), Shadow кончилось — надевает следующее / своё.
- [ ] **Проверка** (пользователь): `kb\tools\kb_class_gear.py` уже прогнан в облаке (gear.json, class_gear.json в kb), `setup\09_build_bots.bat` (модуль, kb, скрипт LiveServer) → старт → 2 ч.
      В игре: Менеджер профессий — после смены класса 15 купонов Shadow D. Claude: debug.log — `would not give it now`, `COUPON MissQueen`, `exchanged … Exchange Coupon for`, «Shadow Item» в EQUIP, отказы старта (было 36).

### U4 07.11e — «Карта дорог в браузере» (07.11 вечер, по просьбе пользователя; модуль 44 файла собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс MapTest + Chrome/Playwright; в игре — ждёт)
Пользователь 07.11: «как нормализовать и отлаживать пути удобно, чтобы я мог прям на карте в тулзе их редактировать — учитывались телепорты, двери, NPC, видно линии, по которым бегут боты, кликнуть
на отрезок и перерисовать». Решено (пользователь: «давай с редактора»): редактор встроен в сервер, страница в браузере на этом же ПК. Устройство — ARCHITECTURE 18o, план — проект `claude/route_editor_plan.md`.
- [~] **Сервер карты** (`AiMap.java`, новый): `http://127.0.0.1:8787/` (`life.ini` `MapPort`, 0 = выкл.), только этот компьютер; `//aibot map` и кнопка **Map** в панели ГМа (Alt+B) открывают страницу
      в браузере этого ПК (`rundll32 url.dll,FileProtocolHandler`; сама игра веб-страницу показать не может — 07.11 21:43 пользователь ждал окно в игре), `//aibot map reload` — граф заново.
      Проверено 07.11 21:47 на ПК пользователя (встроенный браузер Claude): страница грузится, 50 ботов, 547 дверей, 1 игрок, GM Admin, граф, тайлы.
- [~] **Карта из геодаты** (`AiMapTiles.java`, новый): высота цветом, тени, стены на крупном масштабе; кэш `data\aibots\map_cache\v2` (первый показ района — доли секунды на тайл).
- [~] **Слои:** граф дорог (цвет — опасность агро-мобов для уровня из панели, ловушки, правки, «в одну сторону»), узлы, телепорты с направлениями и ценой, двери (открыта / закрыта), зоны охоты,
      выученные пути, ловушки, тупики ботов со следом и местами застреваний, боты вживую (раз в 3 с, их дорога: граф / путь по геодате / выученный), игроки, поиск NPC по имени / id.
- [~] **Правка дорог:** клик по дороге → «Перерисовать» (тянуть точки, вставка, удаление) / «Закрыть дорогу» / «Проверить»; режим «Новая дорога» — точки кликами, концы цепляются к узлам (600);
      «Проверить» — как ядро ведёт бота (зелёный прямо, жёлтый обходом ядра, красный — встанет); «Исправить по геодате» — красные отрезки путём AiPath; сохранение — сразу в граф (`route_edits.json`,
      `AiData.reloadRoutes`), вкладка «Правки» — список с итогом каждой и удалением. Выученные пути и отчёты тупиков удаляются из карточки.
- [~] **A → B:** как бот пойдёт из точки в точку (уровень, адена: пешком по графу + телепорты), в т.ч. из карточки бота («Как дойдёт») и тупика («откуда шёл → цель»).
- [~] **GM сюда:** любой точкой / объектом — телепорт GM-персонажа в игре (выбор GM в шапке).
- [~] `setup\09_build_bots.ps1` шаг 7b копирует `src\aibots\web` → `server\game\data\aibots\map`; `AiMove.mapState` (что бот идёт сейчас), `AiLearned.problems/removeProblem`, `AiRoutes` правки.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` → старт сервера → в логе `AiMap: the route map editor is at http://127.0.0.1:8787/` → открыть адрес в браузере. В игре зайти GM — в шапке
      появится имя; «GM сюда» по точке. Попробовать: перерисовать дорогу у Глудио и сохранить; закрыть дорогу; новая дорога к месту тупика; A → B. Сказать Claude, что неудобно или не так.
      Claude: debug.log / java0.log — `AiMap:` (правки, ошибки страниц), что боты пошли по новой дороге (`road … -> …` в состоянии бота).

### Core 07.11f — «Alt+B большое, инвентарь бота без вылета» (07.11 ночь, по сообщению пользователя 21:57; модуль 44 файла собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `PanelHtmlTest` + `check_html.py`; в игре — ждёт)
Пользователь 07.11 21:57: «Панель Alt+B слишком маленькая, не растягивается, элементы вылазят за пределы доступной области — сделай её большой или растягиваемой»; «критическая ошибка выбивает из игры,
когда я админом открываю через панель инвентарь бота» (General protection fault: `NCHtmlTable::Align` ← `NCHtmlFrame::Align` ×3 ← `NCHtmlViewer::AnalyzeHtml` ← `BoardWnd.HandleShowBoardPacket`). Устройство — ARCHITECTURE 18p.
- [~] **Причина размера:** доска клиента Interlude фиксированная — окно BoardWnd 646 × 530, HTML-область 633 × 474 (`client\system\interface.xdat`; родные страницы доски датапака — ширина 630), а панель была 760:
      правая часть (Map, Server home, Close, кнопки карточки, сумка) за краем.
- [~] **Окно доски больше** — `setup\13_board_window.bat` (новый): меняет только числа в `interface.xdat` (длина файла та же, 9 полей BoardWnd): окно 1000 × 760, тёмный фон растянут (Stretch, кусок 646 × 482
      текстуры `board_back2`), HTML-область 987 × 704; окно — в середину экрана игры (`WindowsInfo.ini` [BoardWnd], размер экрана из `Option.ini`). Сначала проверяет длину файла и имена полей по смещениям
      (чужой клиент не трогает), игра должна быть закрыта; оригинал → `client\backups\board\interface.xdat`; `13_board_window_undo.bat` — назад 646 × 530. Другой размер: `13_board_window.bat -Width 1200 -Height 900`.
      Растягивание мышкой не сделано: у окна доски клиента нет режима «тянется вместе с HTML-областью», флаги размера окна в xdat без игры не проверить, ошибка в xdat ломает весь интерфейс.
- [~] **Панель по ширине доски:** `life.ini` `PanelWidth` (950 — большая доска, 620 — родная; дописывается в старый life.ini сам), кнопка **Narrow / Wide** первой в шапке (видна, даже если панель шире окна) —
      до перезапуска сервера. Все вкладки раскладываются по ширине (на узкой у списка ботов нет колонки Class), шапка — две строки без вложенных таблиц.
- [~] **Причина вылета** (по стеку и разнице с работающими вкладками; в игре не проверено): пустой слот куклы был таблицей 3-го уровня с пустой ячейкой (`<table width=34 height=34 bgcolor=333333><tr><td></td></tr></table>`) —
      стек клиента ровно 3 уровня `NCHtmlTable::Align`; плюс обрезка страницы на 12 000 знаков посреди тега оставляла незакрытые таблицы, у кнопок-иконок был `value=""`.
      Исправлено: таблицы не глубже 2 уровней (и в шапке), ни одной пустой ячейки (`&nbsp;`), пустой слот — `<img src="L2UI.SquareGray" width=32 height=32>`, иконки — `<button value=" " ...>` как на страницах
      доски датапака (`CommunityBoard/Custom/buffer`), количество / заточка — в строке под иконкой; длинная страница режется после целой строки таблицы с закрытием table/tr/td (`AiPanel.finish/cutClosed`).
      Кнопки иконок короткие (`ic <ячейка>`, `iw <слот>`; бот, страница и id предметов страницы — в памяти панели у ГМа): сумка 8 × 3 (узкая) / 10 × 3 (широкая), худший случай 11 088 знаков из 12 000;
      клик не сбрасывает страницу сумки.
- [~] 07.11 23:07 первый запуск `13_board_window` упал до записи («Cannot index into a null array»: в PowerShell `$f` и `$F` — одна переменная, ошибка Claude) — исправлено, файлы клиента не тронуты.
- [ ] **Проверка** (пользователь): закрыть игру → `setup\13_board_window.bat` → `setup\09_build_bots.bat` → старт сервера → Alt+B ГМом: окно большое, всё видно; Bots → бот → Inventory (вылета нет),
      клик по оружию — снять, по вещи в сумке — надеть, Info, Delete, страницы сумки; Narrow / Wide. Если тёмный фон окна не растянулся / странный — сказать Claude; вылет — текст ошибки и вкладку.

### Прогон 07.11 23:25 → 08.11 07:55 и 12:53 → 16:38 (то же поколение, 50 ботов; debug.9…debug.log, 2,07 млн строк; разбор Claude 14.11) — проверка Core 07.11c/d/f + U4
Полный разбор — проект `claude/run_2026-11-08.md`. Уровни: с 3–12 до 50–66 (медиана 57; Kalard 17, Rusor 23, Norix 38, Halys/Kirra 42 — застряли).
- **Стена на 45–50+:** убийств в час на бота 45–58 (средний Lv 19–41) → 22 (Lv 50) → 7–3 (Lv 54); смертей 1 → 3,9 в час. Днём (12:53–16:38) бой 11% времени, ходьба 44%,
  стоит 27%, в городе 18%; 1 941 убийство и 636 смертей на 50 ботов. На 45+ 458 из 679 смертей — от мобов на 5+ уровней ниже; причины разбора: GEAR 1 421, PACK 1 091, NO_SHOTS 163.
- **Шмот:** на 55–66 у всех броня D (Brigandine, Mithril, часть Karmian / Plated Leather C), оружие — Shadow C с купонов 8870 (временное) или NG/D своё; B не продаёт никто
  (ГМ-шоп до C, B+ — R5). Доход на 50+ ~5,7 тыс. адены за убийство, т.е. 57–250 тыс./ч; на складах по 30–500 тыс. (всего 8,2 млн на 50 ботов); оружие C за полцены ~2 млн —
  копили на него, броню не брали (Core 06.11: «пока копишь на оружие — только мелочь»).
- **«Тупят»:** (1) 1 594 похода «сумка полная» — тяжело по весу, а сдать нечего (несдаваемые вещи Miss Queen, «хлам», который NPC не покупает): Halys 201 поход и стоит с 01:54,
  Kalard с 01:43, Kirra с 03:18, Vlays с 05:03; (2) заряды/банки только на наличные из сумки — всё уходит в склад: Olena (Lv 64) с 373 тыс. на складе и 188 в сумке ходила в город
  за 1–2 зарядами каждые 1,5 мин (161 поход за < 50 зарядов); (3) точка 142 552, 26 056 на дороге ГК Адена → Vanor Silenos: 3 364 «REPEATED» (всего 9 375), Torra 05:32–07:23
  стояла там — BLOCKED от `AiMove.pump` никто не получал.
- **Пати:** 512 вступлений; живут 0–9 мин (медиана 5). Рабочая пати даёт в 3–5 раз больше опыта (476 %/ч против 72 %/ч соло), но 296 выходов «группа стоит на месте 5 мин без опыта»
  (107 из них — рабочие пати), баг: вступивший уходил в ту же секунду (окно сторожа считалось с соло); 2 505 отказов «свои дела (квест)», 944 «далеко (~6–11 мин)».
- **Бафы:** между ботами 168 сделок за 17 ч на 50 ботов; бюджет = 30% адены в сумке сверх резерва (Lv × 400), а в сумке на 50+ медиана 17 тыс. при резерве 20+ тыс. — бюджет 0.
  Игрок AnnaFrey (00:33–00:37): личка Aran'у («kuplyu bafy Might Shield», «pochem baf?», «dam 10000 za Might i Shield») — ответы модели без цены, `sell_buffs` модель не выбрала ни разу;
  Aran в тот момент — Dark Mage 20 без Might/Shield (Shillien Oracle взял в 00:38); крик «Kuplyu bafy na voina» не услышал ни один бот (крик без имени бота никому не шёл).

### Core 08.11 — «Деньги из склада, пати держатся, бафы по запросу, без петель» (модуль 44 файла собран javac 21 против ядра a4c31517 — 0 ошибок; харнессы `BuffTalkTest` (22 строки из лога), `TripPlanTest`; в игре — ждёт)
Устройство — ARCHITECTURE 18q.
- [~] **Заряды, банки, SoE — и из склада** (`AiBrain.planTrip`, шаг похода `SUPPLY_BANK` перед лавкой): нужное на 2 ч считается от «сумка + склад», недостающее в сумке берётся у кладовщика
  (`TripPlan.supplyFromBank`); копилка — после этого и не из денег, взятых из склада; в сумке остаётся «кошелёк на бафы» Lv × 1000 (`AiBuffs.walletFor`). Харнесс: Olena-подобная (188 в сумке,
  373 тыс. в складе, 1 заряд) — «Soulshot C x599, банки, SoE x4 (26 082 from the bank for supplies)».
- [~] **Броня раньше оружия, пока есть Shadow** (`AiBrain.shadowHours`): Shadow-оружие грейда ГМ-шопа в сумке и купоны к нему на 3+ ч — на оружие не копится, оружие берёт не больше трети фонда,
  остальное — броня (лог: «weapon: Shadow ~N h - armor first»).
- [~] **Сумка «полная»** (`AiSocial.sortBag`, `AiTrip`): вещи, которые NPC не покупает, — в склад (если склад берёт), иначе остаются (не «хлам»); вещи Miss Queen, которые бот не носит, — в склад;
  после похода сумка всё ещё полная — 30 мин она не повод для похода, в лог — 6 самых тяжёлых стопок (`bag STILL FULL ... heaviest:`).
- [~] **Пати:** сторож пати — 10 мин без опыта (было 5), окно — с момента вступления / смены состава, не считается время «иду к лидеру / жду лидера» (`AiGroup.isGathering`);
  вступают, если дойти ≤ 5 мин (было 3), догонять — до 7 мин (было 4); квест снижает охоту вступить на 0,15 (было 0,25).
- [~] **Застревание:** BLOCKED из `AiMove.pump` передаётся следующему `go()` того же места (место охоты помечается недоступным, после 5 — зона); два REPEATED на одном месте за 2 мин — «яма»:
  ловушка в `learned_routes` (дороги через неё дороже для всех), бот уходит SoE / /unstuck (`AiBot.escapeTrap`, лог `CAUGHT at`).
- [~] **Бафы игроку — кодом, без модели** (`AiBuffs.playerBuffLine` / `buffRequest`, `AiBotManager.ask`): строка о бафах боту (личка / рядом с именем: «куплю бафы», «почём баф», «дам 10000 за
  Might и Shield», «кинь шилд», «продам бафы», «бафну за 3000») → шаг сделки сразу; бот сам пишет список и цену («Might, Shield - 2400 адены, бафну прямо тут. Ок?»), торг по числу, «ок» —
  согласие на его цену, город в строке — место встречи. Не баффер / нечем — честно и до 2 ботов, которые могут, пишут игроку сами. **Крик / торговый чат / общий чат без имени** с запросом
  бафов — до 2 ботов, которые успеют в ближайший к игроку город (или рядом), пишут ему список и цену (`AiBuffs.answerMarket`, лог `buff request in SHOUT`).
- [ ] **Решение пользователя (экономика шмота 50+):** см. «Следующая сессия», пункт 0.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` → старт → ночь (боты те же). В игре: игроком написать баферу «куплю бафы» / «почём баф?», крикнуть «куплю бафы на воина» — ответ
  с ценой ≤ 15 с; «ок» — сделка. Claude: debug.log — `player BUFF line`, `buff request in SHOUT`, `SUPPLY_BANK`, `from the bank for supplies`, `armor first`, `bag STILL FULL` (было 1 594 похода),
  `CAUGHT at`, пати: «стоит на месте» (было 296), длительность пати, убийств/смертей в час на 50+.

### Core 14.11 — «Крафт своими руками: сет и оружие профы, SA, ресурсы из спойла, квестов и у ботов» (ответ пользователя 14.11 на вопрос об экономике шмота; модуль 46 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `CraftPlanTest` на реальном kb; в игре — ждёт)
Пользователь: «Я крафтеров нахрена добавил в Гиране? Пусть крафтят сеты под профу и оружие. Добавь все уровни и цвета СА в ГМ-шоп — пусть покупают и вставляют сами. Ресурсы — спойл,
квесты (молды на ферме, стакато-квест на хай-лвл), покупка/продажа между собой — как бафы или отдельной механикой». Разбор прогона 08.11: 505 крафтов — только промежуточные ресурсы;
цель крафта («ТОП» B: Great Sword, Blue Wolf, Avadon) не дошла до вещи ни разу — рецепт оружия 0,001–0,05 % с дропа, комиссия 1,4–3,9 кк, кристаллов B нет нигде, на рынок не ходил никто
(«minutes since market never»), походы — только когда кончились банки. Устройство — ARCHITECTURE 18r.
- [~] **Цель крафта = сет и оружие роли** (`AiCraft.wish`, `kb\class_gear.json` plan): слот за слотом, на грейд выше надетого, с B (52+); перчатки/сапоги B — крафт Sealed и
  распечатка у кузнеца в свой тип брони (мультиселл 1002). Первой идёт вещь, у которой всё недостающее имеет источник на уровне бота (магазин/ГМ-шоп, Resource Crafter, квест, зона спойла,
  запас другого бота), потом — меньше недостающего по цене + комиссия; цель держится, пока не сделана. Харнесс: Warlord 57 в D → Zubei's Helmet (рецепт — спойл, части — спойл);
  Sorcerer 60 → Avadon Gloves (Sealed → кузнец). Лог: `now works towards`, `craft goal [...]`.
- [~] **Комиссия крафтеров для ботов** — `life.ini` `BotCraftFeePercent = 25` (игроки платят 100 %): B-оружие 3,9 кк → ~1 кк.
- [~] **Кристаллы D/C/B в ГМ-шопе** по справочной цене (650 / 3 000 / 9 000; страница «Crystals D/C/B», мультиселл 9100403): каждый B-рецепт требует кристаллы C или B, их не продаёт никто.
- [~] **SA**: в ГМ-шопе страница «Soul Crystals» (мультиселл 9100402): красные/зелёные/синие Stage 0–12 и Grade 13 — 42 штуки, цена 5 000 × 1,6^стадия (Stage 5 ~52 к, 8 ~215 к,
  10 ~550 к, 12 ~1,4 кк, 13 ~2,25 кк). Бот с C/B-оружием (не Shadow) выбирает SA роли (воин: Haste/Focus/Crit. Damage/Health, лучник: Cheap Shot/Focus/Guidance, маг: Acumen/Empower/
  Mana Up...), когда банк + сумка платят кристалл + гемы + плату кузнеца с запасом 300 к; шаг похода `SMITH`: кристалл — ГМ-шоп, гемы — торговец, обмен у кузнеца (как мультиселл 1005,
  заточка сохраняется). A/S — только у Blacksmith of Mammon (боты не ходят). Лог: `SMITH`, «вставил SA».
- [~] **Квесты на ресурсы** (`kb\craft_quests.json`, `AiQuest`): 631 Delicious Top Choice Meat (ферма, 65+: 120 мяса → Mold Glue / Asofe / Thons x15, Mold Lubricant / Enria x10,
  Mold Hardener x5), 627 Heart in Search of Power (60+: 300 бусин → Asofe/Thons x13, Enria/Mold Hardener x6 или 100 к), 640 The Zero Hour (стакато, 66+, мобы 72+: клыки → Enria, Asofe,
  Thons, Varnish of Purity, Synthetic Cokes, Compound Braid, Durable Metal Plate, Mithril Alloy, Oriharukon), 647 Influx of Machines (46+: 500 осколков → случайный рецепт B-оружия 60 %).
  Ценность квеста — по цели бота (недостающее x3), награда выбирается по цели; в 640 клыки копятся до нужного обмена и меняются, пока хватает.
- [~] **Рынок ресурсов между ботами — «как бафы»** (`AiMarket`, `AiMeet` продажа, шаг `BOT_MARKET`): запас бота = материалы, части, рецепты, кристаллы в сумке и на складе, которые его цели
  не нужны (части и рецепты B+ больше не продаются NPC за копейки — в склад, это запас рынка). Покупатель в городе находит свободного бота (охотится один, не в пати/сделке/походе),
  который успеет за 8 мин; шёпот: просит — продавец называет цену (ценность × 1,1–1,4 по жадности) — встречная (× 0,8–1,0) — середина (≤ 1,6×); продавец летит к ГК этого города,
  берёт товар со склада там и приносит, покупатель ждёт; трейд-окно: товар против адены. Поход «у ботов есть ... — куплю» — раз в 40 мин. Лог: `BOT_MARKET`, `SALE START`, `TRADE sold`.
- [~] **Поход ради крафта**: «всё на цель собрано» (недостаёт только того, что продают NPC/ГМ-шоп, и адены хватает) / работа кузнеца / сделка с ботом — сами по себе причина похода
  (раньше — только кончились банки). В Гиране шаг `CRAFT_BUY`: материалы цели со склада, докупка кристаллов/гемов, адена на комиссию из копилки.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` (KB и оверлей ГМ-шопа) → старт → ГМ-шоп: страницы «Soul Crystals» и «Crystals D/C/B» → ночь (боты те же). Claude по логу:
  `craft goal`, `CRAFT_BUY`, `SUCCESS <B-вещь>`, `unseal`, `special ability`, `BOT_MARKET`, `SALE`, `QUEST #631/#627/#647 ... reward`, сколько B-вещей надето к утру.

### Прогон 14.11 21:20 → 15.11 02:58 (то же поколение, 50 ботов, 5,6 ч; debug.4…debug.log, 890 тыс. строк; разбор Claude 15.11) — проверка Core 14.11 + Core 08.11
Полный разбор — проект `claude/run_2026-11-15.md`. Уровни: медиана 57 → 59 (всего +133 на 50 ботов). Убийств 2 599 (9,3/ч на бота), смертей 1 050 (3,75/ч; 02:00–03:00 — 5,1/ч).
- **Штраф смерти — спираль смертей:** при смерти штраф в среднем 7,1 → 10,2 к утру (уровень 15 у 147 смертей; на 10 P.Atk ×0,41, P.Def ×0,53, бег ×0,66). 409 походов «штраф смерти»
  купили и прочитали 10 свитков: ≤ 3 за поход и ≤ 1/6 денег сумки, а свиток B 28 000, A 48 000; склад (30–500 тыс.) не трогался; поход не нужен, если «нет денег в сумке».
- **10 ботов «замёрзли» до утра:** каждый, кто закрыл личную лавку (Wiliel 21:35, Marion, Silvin, Ralna, Ulix, Valeth, Ralan, Orka, Darix, Serok) — 0 убийств после; `setPrivateStoreType(NONE)`
  с `OfflineDisconnectFinished` удаляет игрока без клиента из мира, модуль тикал «мёртвый» объект: FROZEN, /unstuck «в ту же точку», 1 095 из 1 124 «CAUGHT», 712 NPE в error0.log.
- **Бафы игроку (Admin Lv 27, 02:45–02:58):** крик «Kuplyu bafy na voina» — ответили Fenin (Spellsinger: «Might, Shield» за 3 300) и Kaleth (Overlord: «Soul Shield» за 500 — продал, бафнул);
  «u tebya est' drugie bafy?» — у Kaleth нет (Pa'agrio — PARTY_CLAN, не в каталоге); Seran (Warcryer 65) — «у тебя уже есть всё» (чанты требуют пати — для игрока отсекались); Kalus
  (Bladedancer 58, Frozen Labyrinth) — «я не баффер» дважды, приглашение в пати — «разница уровней > 10»; «ok go» / «ok go hunter village» Vlaar'у и Zarek'у стали командой RESUME.
- **Frozen Labyrinth («два типа стояли»):** Kalus стал лидером пати с Fenek и полетел на место квеста #115 («начало дороги к Rafforty», travel only); в пати квест ждёт, а место квеста осталось
  у охоты — лидер и Fenek простояли 7+ мин у входа.
- **Пати-баф по кругу:** Orar (Elder) кастовал Clarity на себя 3 025 раз, Seran — War Chant 2 814 и Earth Chant 1 980 (бафы на Spirit Ore, руды нет — ядро отменяет каст, через 3 с снова).
- **Core 08.11 работает:** склад на расходники (695 походов), «броня раньше оружия» (2 041), «сумка полная» — 35 походов (было 1 594), `bag STILL FULL` 282. Пати: 454 вступления; уходы —
  221 «кончились банки и сосы», 78 «погиб 3 раза за час», 54 «лидер долго не возвращается»; 18 «перегруз».
- **Core 14.11:** цели крафта есть (Avadon/Zubei/Blue Wolf — 3 586 строк), но крафтов 85 — только Leather/Steel/Cord; B-вещей 0, SA 0, квесты 631/627/640 — 0, #647 — 39 строк;
  BOT_MARKET 60 продаж начато, «нет свободного бота» 112. Между ботами бафы: 88 сделок, 177 срывов (чаще «покупатель занят»).

### Core 15.11 — «Штраф снимается, заряды бесплатно, бафы полным набором через пати, лавка без вылета» (модуль 47 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1511Test` — ALL OK; в игре — ждёт)
Пользователь 15.11: «убери вес — все с перевесом бегают»; «пусть покупают Scroll of Recovery по уровню и снимают Death Penalty — свитки в разных городах»; «SS и BSpS всех грейдов
бесплатно ботам в ГМ-шопе, человеку недоступны — пусть покупает у ботов или крафтит; минимум 10 000, на ~300 — за новыми»; «БД и СВС не понимают, что они бафферы и что нужно кинуть пати;
бафы — все воинские / маговские, что есть; цену не по бафу — уровень и фулл баф; сонги и денсы — если спрашивают; не больше 5 % времени, занятый баффер говорит, куда прилететь;
берсерк, пророчества, Magnus, Victory — с согласия; боты тоже — весь набор». Устройство — ARCHITECTURE 18s, правила C9/C10.
- [~] **Вес** — `AltWeightLimit = 100` (`setup\09` шаг 4), правило C10.
- [~] **Свитки восстановления** — весь штраф = первая необходимость (сумка + склад, до 80 % остатка), поход при штрафе ≥ 1, срочно при ≥ 2; шаг `RECOVERY`: читать по одному, нет в городе —
  лететь через ГК в ближайший город с продавцом грейда (A: Dion, Giran, Aden, Goddard, Rune, Schuttgart). Лог: `RECOVERY:`, `read Scroll: Recovery`, «лечу за ними в».
- [~] **Заряды** — SS / BSpS NG–S ботам бесплатно в ГМ-шопе (запас 10 000, поход при < 300, срочно < 50), маги — на BSpS; руда на крафт зарядов не планируется; запас руды — Core 15.11b ниже (было 150 Spirit Ore бафферам).
  ГМ-шоп игрокам: страница «Spiritshots» (обычные SpS NG–C), SS/BSpS убраны (`gen_gmshop.py`, мультиселл 9100401, `50100.htm`). Игрок покупает у ботов: `AiShots` («куплю соски C 5000»,
  «WTB BSPS B 3k», личка/имя/вслух/крик) — до 2 ботов с запасом > 2 000 шепчут цену и где они, игрок подходит и кидает трейд. Лог: `took ... in the GM shop`, `SHOTS`, `player SHOTS line`.
- [~] **Бафы — каталог 81 баф** (чанты, Pa'agrio, сонги, денсы, 3-я профа), весь набор, цена набора (×0,6, сонги ×0,25, + руда), продавцы — бафферы, денсеры, 5+ бафов.
- [~] **Бафы игроку** — «Prophet 58 ур.: фулл баф воина (13 бафов на 2 ч) — 9 150 адены», пати для чантов/Pa'agrio/сонгов/денсов (бот приглашает сам; H2 — приглашение покупателя при любой
  разнице уровней), согласие на Berserker/пророчества/Magnus/Victory вопросом в конце, «ok go hunter village» = согласие; бот в пати / без 5 % — «прилетай ко мне: <точка ГК>, <спот>».
- [~] **5 % времени** на продажу (2 ч окно, 6 мин), реклама в торговом чате — уровень и цены фулл бафа воину/магу.
- [~] **Пати-баф:** сонги/денсы в пати (денсеры тоже бафают), без руды не кастуется, не лёг за 8 с — 3 мин пауза.
- [~] **Лавка без вылета** (`AiSocial.closeStore`) + `AiBot.relogin` (объект не online → вход через 10 с). Квест в пати не держит лидера на месте квеста. NPE `_spot`.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` → старт → ГМ-шоп (страница Spiritshots, SS/BSpS нет) → игроком: крикнуть «куплю бафы на воина», «куплю денсы», написать BD «дай денсы»
  (должен кинуть пати), Warcryer/Overlord (пати, чанты), «ок» с названием города; спросить «куплю соски C 3000» → трейд → ночь. Claude по логу: `death penalty` при смертях (было 7–10),
  `RECOVERY`, `read Scroll: Recovery`, `took Soulshot`, `NOT IN THE WORLD`, `CAUGHT` (было 1 124), `party buff ... did not land`, `spot offer`, `consent of`, `deal end DONE` (полные наборы).

### Core 15.11b — «Руда: 500 / 2000 по 1 адене, без отдельных походов; боевые скиллы на руде» (модуль 47 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1511Test` — ALL OK, 40 проверок; в игре — ждёт)
Пользователь 15.11: «пусть боты покупают Soul Ore и Spirit Ore по 500 штук; когда заканчиваются — не лететь сразу в город, пополнять при следующем важном походе; ботам по 1 адене,
людям по прежней цене»; «у Spellsinger и Года есть важные атакующие скиллы на этих ресурсах — должны закупать больше, по паре тысяч». Устройство — ARCHITECTURE 18s (Core 15.11b), правило C11.
- [~] **Запас руды** по своим скиллам (`AiSocial.oreStock`): руда только бафов (A2: Greater Might/Shield, Clarity, чанты, Mana Regeneration, пророчества, сервиторам) — 500; руда скилла боя
  (A1 на ONE / AURA / PARTY: Aura Flash — Sorcerer/Spellsinger/Spellhowler; Major Heal / Major Group Heal / Turn Undead — Bishop/Elder; Banish Undead — Paladin, Banish Seraph — DA/SK, Soul Ore) — 2 000.
  Не считаются: Summon Cursed Bones / Summon CP Potion (на себя), Erase / Betray / Mass Surrender (на чужих петов) — боты их не кастуют. Нет скиллов на руде — руда не покупается.
- [~] **Без отдельных походов:** `tripNeed` руду не смотрит; любой поход докупает до запаса, если осталось < 90 % (`ORE_REFILL_PCT`). Цена для бота — 1 адена у любого продавца руды
  (бакалейщики, `AiBrain.botPrice`: магазин, крафт, кузнец, поручение ИИ); игрок платит цену магазина (данные не менялись: Soul Ore 250, Spirit Ore 400). В цене фулл бафа руда — по 1 адене.
- [~] **Без руды** скилл пропускается (`AiCombat.bestSkill`, баф-сделки и пати-бафы — `AiBuffs.hasReagents`): бишоп хилит Greater Heal вместо Major Heal, а не крутит отказ ядра; команда ИИ
  «примени X» отвечает «нет Spirit Ore (нужно N), докуплю в следующий заход в город».
- [~] **Скиллы на руде в бою:** Turn Undead / Banish Undead / Banish Seraph — на моба своей расы (условие скилла), пока у него ≥ 50 % HP: страх + 25 % летал (HP → 1); танк пати их не кастует.
  Aura Flash (и другие AURA-удары) — когда враг в радиусе (200) и рядом нет ни одного «спокойного» моба и чужого игрока; без Ctrl (не бьёт неперекрашенных игроков).
- [ ] **Проверка** (вместе с Core 15.11): лог `bought Spirit Ore x... at 1 (bot price)`, `bought Soul Ore`, `cast Aura Flash`, `cast Turn Undead` / `Banish Undead`, нет `REFUSED by the core` для
  Major Heal / Clarity / чантов; поход «за рудой» не появляется (причины походов — как раньше).

### Core 15.11c — «Фулл баф по профессии: сильнейший скилл на каждый эффект, бафы обновляются, кто добавит недостающее» (модуль 47 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1511cTest` на настоящих скиллах датапака — ALL OK, 277 проверок; в игре — ждёт)
Пользователь 15.11 (купил баф у бота): «бафают не полноценно — неужели у варкраера не было бега, скорости атаки, щита? Кастспид воину не надо, а ускорения надо; аналогичные чанты с тем же
эффектом — давать все, исходя из профессии того, на кого баф» + шпаргалка «Lineage 2 Interlude — 24 бафа по классам» (txt); «не только по силе эффекта, но и по длительности — бафы надо обновлять».
Устройство — ARCHITECTURE 18t.
Разбор лога 15.11 15:17–15:21: на «WTB Warrior buff» ответил один бот — **Overlord** Kaleth 52 (Warcryer Kalis 53 был в Гиране, 64 000 от Диона при пределе 60 000). По датапаку у Оверлорда
скорости атаки нет вообще, бег (Pa'agrian Haste) — с 58; у Варкраера бега нет никогда, Chant of Fury — с 48: полный баф воина = орк + Prophet/Elder. Щит не кастовался: Soul Shield / Chant
of Shielding отсекались, потому что на игроке был эффект слота PD_UP (вероятно, своя Defense Aura ур. 2 — она у всех воинов эльфов и тёмных эльфов) — код считал любой эффект того же типа
«уже есть», а ядро кладёт ур. 3 поверх. Kaleth кинул Chant of Battle 2 и Chant of Fire 1, хотя знал Pa'agrian Gift 3 и The Glory of Pa'agrio 2.
- [~] **Слоты** `AiBuffs.Slot` (52): эффект игры = AbnormalType (Might / Chant of Battle / Pa'agrian Gift вытесняют друг друга — `EffectList#add`), в слоте все скиллы каталога этого эффекта.
  «Все аналогичные чанты» = на каждый эффект профессии сильнейший скилл продавца (abnormal level, при равенстве — дольше, затем обычный баф раньше чанта — без пати).
- [~] **Профили** `AiBuffs.Profile` по шпаргалке: воин (ДД), копейщик, танцор/певец, танк, даггер, лучник, маг, саммонер, хил, саппорт; все 89 классов (база и 1–3 профы линии — один профиль).
  Отличия от шпаргалки (данные сервера): Greater Might и Greater Shield — один слот (PA_PD_UP) — ДД берёт GM/War Chant, танк GS/Earth Chant; магам нет Dance of Fire / Warrior / Fury
  (физические); Resist Shock / Resist Wind в каталоге нет; Wind Walk магам добавлен; «пророчество» саппортам — Magnus / Prophecy of Water. Воину никогда: Acumen/Flame Chant/Wisdom
  (каст), Empower, Wild Magic, Concentration, Clarity, магические денсы/сонги; лучнику — вампиризм; танку — Berserker / Rage of Pa'agrio.
- [~] **Сила и время.** Баф на покупателе «есть», только если он не слабее (abnormal level ≥) и в продаже свежий — ≥ 85 % времени (`FRESH_SHARE`; 2 ч → 102 мин); иначе баф обновляется.
  Сильнее нашего — не кастуется (ядро откажет). Своя аура / Sprint покупателя не считается бафом. Пати-баф ботов — по-прежнему при < 10 мин (MP не жжётся).
- [~] **Лимит бафов** 20 (`MaxBuffAmount`; сонги/денсы считаются туда же, ≤ 12 `MaxDanceAmount`): нужное по профе кастуется всегда, доп. (Agility, Regeneration, Holy Weapon, Prayer,
  Chant of Revenge…) — только в свободные слоты, чужие бафы покупателя не выталкиваются.
- [~] **Рынок** (`offerBots`): первым — продавец, покрывающий больше всего набора профы (потом ближе), вторым — тот, кто добавляет больше недостающего первому. Бафферы до 120 000 от
  города предлагают свой спот («прилетай ко мне»), ехать сами — по-прежнему ≤ 60 000 и ≤ 10 мин.
- [~] **Сообщения:** «Overlord 52 ур.: фулл баф танка (5 бафов на 2 ч) - 2400 адены (с Core 15.11d — ×10), …» и отдельной строкой «нет у меня: Haste, Wind Walk, Greater Shield, … - добавит Orard (Prophet), он тоже
  написал» (или «- есть у Prophet, Elder»). Денсер/певец недостающие бафы не перечисляет. Сделка закрыта ботом — «у тебя уже есть всё, что я умею для танка; нет у меня: …».
- [~] **Логи** BUFFS: `offer to X (Class, set of танка): cast [...]; has [...]; seller lacks [...]; cannot now (ore / party) [...]; free slots N`, `set for ...` (прямой запрос), `cast plan for ...` (у игрока).
- [ ] **Проверка** (пользователь): сборка 09 → крикнуть «WTB full buff» / «куплю баф на воина» → 2 ответа (у первого «нет у меня: … - добавит …»); у Overlord/Warcryer щит (Soul Shield) кастуется
  и при своей Defense Aura; через 20–30 мин купить ещё раз — бафы обновляются. Claude по логу: `offer to`, `cast plan for` (has / seller lacks), `deal end DONE`, `party buff ... did not land` (не растёт).

### Core 15.11d — «Игрок выбирает: Greater Might или Greater Shield, Victory / Magnus / пророчества; цены бафов ×10» (модуль 47 файлов собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1511cTest` — ALL OK, 303 проверки; в игре — ждёт)
Пользователь 15.11: «Greater Might и Greater Shield — в таких случаях, как и с Victory, Magnus и разными пророчествами, — всегда спрашивать, что именно бафнуть. И цены на баф сделай в 10 раз дороже».
Устройство — ARCHITECTURE 18t (Core 15.11d).
- [~] **Выбор** (`AiBuffs.Choice` / `Option`): GREATER — Greater Might / War Chant (+P.Atk) или Greater Shield / Earth Chant (+P.Def); SPIRIT — Chant of Victory, Victories of Pa'agrio,
  Prophecy of Fire / Wind (воину), Prophecy of Water, Magnus' Chant (магу). Игроку предлагается то, что есть у продавца для его рода (магу GM не предлагается), «обычный» по профе — первым.
- [~] **GREATER** — входит в цену набора («фулл баф воина (13 бафов на 2 ч; на выбор Greater Might / Greater Shield)»). После оплаты: «что кинуть: 1) Greater Might (+P.Atk) или 2) Greater
  Shield (+P.Def)? напиши номер (для воина обычно Greater Might)» — бот бафает остальное, ответ ждёт до 1 мин; молчание — обычный для профы (магу — ничего).
- [~] **SPIRIT + Berserker** — в конце одним вопросом: «ещё могу: 1) Chant of Victory (заменит часть твоих бафов), 2) Berserker Spirit (+атака и скорость, но режет P.Def/M.Def) - что кинуть?
  номера / нет»; одно пророчество/чант из нескольких; «да» — обычный + Berserker, молчание и «нет» — ничего. Один вариант — «кинуть? да / нет», как раньше.
- [~] **Ответ:** номера («2», «1 и 3»), названия и сленг («гс», «шилд», «майт», «pof», «pow» — ветер, «powtr» — вода, «виктори», «магнус», «берс»), «да» / «нет»; другая фраза — не ответ (идёт модели).
  Названо в самом запросе («фулл баф + гс», «с виктори», «PoW», «с берсом») — без вопроса; «щит/шилд» в запросе — это обычный Shield, не GS. Боты между собой и пати-баф — без вопросов, по профе.
- [~] **Цены ×10:** база 1 500 / 2 500 / 4 000 (было 150 / 250 / 400), минимум 1 000; набор из 5 бафов продавца 52 ур. — 30 900 (было 3 100). Боты: в сумке на бафы `walletFor` = ур. × 10 000
  (было × 1 000 — иначе бот-бот рынок встал бы), порог «есть деньги на бафы» 5 000.
- [~] **Логи** BUFFS: `asked <игрок>: <вопрос>`, `answer of <игрок>: "<текст>" -> <выбор> / NONE`, `<игрок> chose <...> (silence)`; в плане — `ask [GREATER: ...; SPIRIT: ...]`.
- [ ] **Проверка** (вместе с 15.11c): купить фулл баф у Prophet 58+ / Warcryer 58+ — вопрос GM/GS после оплаты, ответить «гс» — ляжет Greater Shield / Earth Chant; купить «фулл баф + гм» — без вопроса;
  у Doomcryer / Hierophant / Saint 78+ в конце — вопрос с номерами. Цена в шёпоте — ×10.

### Core 15.11e — «Пет суммонера, бафы пету, объявления бафферов, Рынок вместо лавок, крафт ÷3» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; LiveServer и крючок H8 — 0 ошибок; харнессы `BazaarTest` (MariaDB в облаке, 48 проверок) и `PetTest` (настоящие скиллы и хэндлеры эффектов) — ALL OK; в игре — ждёт)
Пользователь 15.11 (вечер): «пользуются ли суммоны котами / единорогами, некр скелетом, соски, баф пету, покупка бафа пету, хил, контроль?»; «что с крафтом и торговлей?»; «цены на крафт в Гиране в 3 раза
ниже»; «купил у одного 2 куска — он исчез; не нравится, что бесполезно тратят время в лавках — пусть торгуют в чате, несколько сообщений; бафферы — профа и уровень, остальные понимают, что есть у класса;
а лучше NPC Рынок…» (+ квиз: проект `claude/plan_2026-11-15_pets_market.md`). Разбор лога 15:15–15:35 — ниже. Устройство — ARCHITECTURE 18u, правила C12–C14, крючок H8.
**Лог 15.11 15:15–15:35:** суммонеры (Torra, Ulen, Valus, Corek, Rusor, Fenek, Ignis) — 0 призывов: скилл призыва не урон и не долгий баф на себя → в автоприменение не попадал, кода не было; бьют Wind Strike /
Aura Burn 1-й профы. Кубики, Dark Panther, Mechanic Golem — тоже 0. Крафт: 13 походов в Гиран, все цели B (перчатки / сапоги) встали на «нет рецепта» (рецепт и части — только с мобов, у ботов 0);
скрафчено 8 ресурсов. Лавки: 9 открыто, 4 закрыты пустыми через 12 мин; Valeth: игрок выкупил Zubei's Gaiter Material ×2 (17 160) → ядро закрыло пустую лавку → `OfflineDisconnectFinished` удалил
бота → relogin через 10 с. BOT_MARKET: 29 «нет свободного бота», 14 «продавцов нет».
- [~] **Пет** (`AiPet`, из `AiCombat.support` раз в 1 с): хил пета < 55 % HP в бою / < 80 % вне, MP пету-магу < 30 %; вне города и похода — кубики до лимита, призыв (никто не бьёт; кристаллы, MP; некр —
  на свежий труп ≤ 600, ждёт до 2 мин), бафы пету вне боя, отставший пет — к хозяину; соски пета в авто-список. Выбор (харнесс): Warlock → Kai the Cat, ES → Merrow, PS → Soulless, Necro → Reanimated
  Man, DA → Dark Panther, Warsmith → Mechanic Golem. Лог: категория `PET` («summon: …», «heal: …», «buff: …», «cubic: …», «cannot summon …»), событие «призвал …».
- [~] **Запасы пета:** кристаллы D/C (призыв + содержание) 300 — ГМ-шоп по 1 адене ботам; Beast Soulshot 10 000 / Blessed Beast Spiritshot 3 000 — бесплатно; поход при < 300 сосок пета или < 20 кристаллов.
- [~] **Бафы пету:** сделка бот-бот добавляет бафы пету (+½ цены их списка), пати-баффер бафает петов членов пати. Игроку бафы на его пета — не сделано (следующая задача, если нужно).
- [~] **Объявления бафферов:** «WTS баф: Prophet 58 ур., фулл баф воину X, магу Y адены - я в Giran / я у <место>, пм» раз в ~10–15 мин (город или спот); боты читают доску объявлений, понимают набор по дереву
  класса (≥ 2 нужных бафа) и идут до 12 000 («по объявлению: …»). Канал торга — раз в 15 с на сервер.
- [~] **Рынок** (`AiBazaar`, `AiBazaarBoard`, NPC 50103 «Bazaar / Market» у ГК каждого города, Alt+B Home игрока, кнопка «Market» в панели ГМа): Sell / Buy (WTB) / My lots / New lot; лот — комплект или
  поштучно, адена и бартер (мин. заточка), вещи остаются у владельца (сумка или склад) до сделки; купленное — в сумку; «Not enough means (ne dostatochno sredstv)»; товара нет — лот снимается / не показывается;
  оффлайн-лоты игрока продаются через БД, вход персонажа ждёт сделки (H8); 48 ч, 10 лотов, без комиссии; извещение на экран + история, оффлайн — при входе. Харнесс `BazaarTest`: поштучно из сумки + склада,
  комплект с бартером (+3 аугментированный меч со склада), WTB поштучно, оффлайн-продавец (стопка из инвентаря, +5 топор со склада — строка БД переходит покупателю, адена — в БД продавца),
  ворота входа, сохранение количества и ни одного object_id дважды, 11 страниц доски по правилам 4б.
- [~] **Боты на Рынке** (`AiBazaarBot`, раз в ~10–13 мин вне боя): покупают недостающее цели (≤ 1,6×), исполняют WTB излишком (≥ 0,8×), выставляют излишки поштучно и Sealed/топ-шмот (треть — с бартером),
  WTB-заявки на то, чего не продают NPC; чат «WTS / WTT / WTB … - na rynke (Alt+B)» несколькими сообщениями. Торг в личке о лоте («#12 za 15k»): пол 85 %, «1) личный лот или 2) трейд при встрече».
  Лог: `MARKET` («lot #N POSTED», «BUY lot», «FILL order», «LIST», «ORDER», «DEAL», «bargain with …»), события памяти «купил на рынке», «продал по заявке».
- [~] **Без лавок:** шаги `MARKET_SELL` / `MARKET_BUY` / `BOT_MARKET` не выполняются, поход ради рынка не планируется; `OfflineDisconnectFinished = False`, `AltAllowAugmentTrade = True` (setup\09; с 03.12 — `False`, ADR-0014).
- [x] **Крафт ÷3:** `kb\crafting.json` (741 рецепт; медиана 620 000 → 210 000), `gen_economy.py` `FEE_DIVISOR = 3` — записано на ПК 15.11.
- [ ] **Не сделано (следующие задачи):** встреча «кто свободнее — тот летит» с походом на склад для сделок из рук в руки (сейчас: игрок подходит к боту, товар со склада — личным лотом); бафы игроку на его пета;
  крафт B по-прежнему упирается в рецепты (Рынок даёт игроку и ботам продавать их друг другу — проверить ночью).
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` (H8, конфиги, NPC 50103, kb) → старт → у ГК любого города NPC «Market» и Alt+B (у ГМа — кнопка Market): выставить лот (сумка / склад, поштучно,
  бартер), купить у бота, WTB; выйти из игры с лотом — бот купит, при входе — сообщение; поторговаться с ботом в личке «#N za …» → «1» / «2»; суммонеры — пет рядом, соски, бафы пету → ночь.
  Claude по логу: `PET`, `MARKET` (POSTED / BUY / FILL / DEAL), `AiBazaar:` в java0.log, «WTS баф», `по объявлению`, нет `NOT IN THE WORLD` после продаж, кристаллы `at 1 (bot price)`, `took Beast Soulshot`.

### Core 15.11f — «Сонги / денсы и все бафы 2 ч; бафферы сами идут к живому игроку (SoE → цепочка ГК); макет нового Рынка» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1511fTest` — ALL OK, 24 проверки; в игре — ждёт)
Пользователь 15.11 (поздний вечер): «денсы БД и сонги СВСа — по 2 часа (кроме Медузы), все бафы тоже по 2 часа»; «что не так с профетом — почему так и не пришёл ко мне под ГК»; «бафферы — поддатливее
для человека: живых игроков бафать приоритетней и идти к ним самим, наверное, всегда; если надо — ТП в город и по цепочке ТП туда, где ждёт человек»; про Рынок: «белый фон у окна, не все категории кликабельны,
боты не продают оружие / броню / бижу, из которых выросли, и ничего не ставят в покупку; чтобы удобно выбирать предмет — поле, где начинаешь печатать название и подтягиваются все предметы игры
(кроме непередаваемых квестовых), с иконкой; перед внедрением — кликабельный HTML-макет». Устройство — ARCHITECTURE 18v.
**Профет (лог 15.11 20:11–20:26, AnnaFrey ↔ Orard 53, Prophet, в пати с Areth, режим ASSIST):** 20:11:20 Orard: «прилетай ко мне: Hunters Village - бафну на месте» (спот-оффер: баффер в пати
«стоит на месте» и не летает) → 20:11:48 «Ok» → шаг SELL_BUFFS закрылся за 0 с («договорился, он прилетит ко мне») — бот ничего не ждал → 20:12:03 ушёл к Esmeralda и улетел в Oren за Areth (квест
#344 пати). 20:13:53 «ya vozle GK ty idesh baf prodavat'?» — сделка началась заново: «прилетай ко мне: Town of Oren» (уже другое место). «Gde ty???», «ya zhdu tebya v Hunter Village vozle GK»,
«skolko mozhno tebya zhdat'» ушли модели → бред и GO_TO «Oren Castle Town» → поиск NPC нашёл «Blacksmith» → «нет дороги ни пешком, ни телепортами». Крики «WTB Baf na voina» у ГК Oren — 5 раз
«NO bot can come now»: на рынок отвечали только свободные боты в режиме HUNT, не дальше 120 000 и в пределах 5 % времени; Orard (ASSIST), Silen (160 000 от Гирана) не считались. Silen (BD) встречу
в Aden у ГК провёл честно (SoE → ГК → пати → 5 денсов), но денсы — на 2 мин; на «WTB Songi» снова предложил денсы (Swordsinger не спрашивали).
- [~] **2 ч всем бафам:** `setup\10_server_rules.ps1` шаг 7 — `SkillDurationList` 86 → 125 скиллов: + 14 сонгов, 13 денсов (Dance of Medusa — дебафф, не входит), Prophecy of Water / Fire / Wind, Chant of
  Victory, Magnus' Chant, Victories / Emblem / Fist of Pa'agrio, Warrior / Wizard / Assassin / Final Servitor (5 мин). Не трогали: хил по времени, сиды, неуязвимость (Celestial Shield, Flames of Invincibility,
  Mystic Immunity), Salvation, короткие скиллы на себя (Ultimate Defense, Dash…). Сонги / денсы сохраняются при выходе (`AltStoreDances = True` — по умолчанию). Цена сонга = цене бафа
  (`SONG_PRICE` 0,25 → 1,0), в словах «… сонгов/денсов на 2 ч», «(2 ч, через пати)».
- [~] **Баффер идёт к живому игроку сам, всегда:** ответ на рынок (крик / трейд) — любой баффер мира: в пати и ASSIST, в походе, между боями, в сделке с ботом (она снимается), без лимита 5 %; не идёт
  только в рейде / осаде / ивенте / PvP (`AiCombat.isGroupBusy`), на олимпиаде и в сделке или по просьбе другого живого игрока. Спот-офферов («прилетай ко мне») больше нет. Предложение: «Prophet 53 ур.:
  фулл баф … - X адены, приду к тебе сам: SoE в Town of Oren -> ГК: Hunters Village, ~4 мин. Ок?»; при равном наборе выигрывает ближний (4 мин дороги = 1 балл). «Ок» → дорога к игроку (`AiErrand`
  GO_TO игрока: SoE, ГК по цепочке, пешком; план пересчитывается каждый тик — улетел игрок, бот за ним; моб на боте — сначала добивает, «добиваю моба - и сразу к тебе»), рядом — трейд / пати / касты.
  Город назван игроком — встреча у ГК того города без лимита 10 мин. Сделка — до 40 мин (было 27), `DEAL_TIMEOUT_MS` 42.
- [~] **«Где ты?» во время сделки — ответ кодом:** «иду к тебе: SoE в … -> ГК: …, ещё ~N мин» / «я у телепортиста в …, жду» / «я рядом - кидай трейд, X адены» / «кинул пати - прими»
  (`AiBuffs.dealStatusLine`, до модели); сделка заново не начинается, модель план не ломает.
- [~] **Сонги ≠ денсы:** «songi / сонги / свс» — только Swordsinger, «densy / денсы / бд» — только Bladedancer, оба или ничего — оба (`singsAsked`).
- [~] **В пати бафает сначала живых:** `nextPartyBuff` — живой член пати раньше ботов.
- [~] **GO_TO города:** «Oren Castle Town» / «Town of Oren» — город (его ГК), а не NPC из поиска по имени (`AiErrand.exactTown`).
- [~] **Вайп чистит Рынок** (пользователь: «вайп рынок очищает? после вайпа не будет ботов, которые выставляли лоты»): раньше — нет; лоты ушедших ботов лежали в `market.json` до 48 ч
  (скрыты: бот не в игре), история — навсегда, а освободившиеся object id ядро (`IdManager`) может выдать новым персонажам — чужой лот продал бы их вещи. Теперь `//aibot wipe` → `AiBazaar.forget`:
  лоты ботов, приватные лоты для них и их история удаляются (в итоге вайпа — «N market lot(s) removed»); лоты игрока остаются. Страховка: свип (через 30 с после старта, потом раз в 5 мин) и сделка
  снимают лот, если его object id теперь у персонажа с другим именем. Харнесс `WipeMarketTest` — ALL OK (4 проверки).
- [x] **Рынок — разбор:** (1) белый фон — не проверено; подозрение — растянутая текстура фона доски (`setup\13_board_window`, 07.11 23:22: Stretch куска 646 × 482 `board_back2`) или пустоты
  между таблицами страницы; вопрос пользователю — белая ли и ГМ-панель Alt+B (скриншот). (2) категории — ссылки `<a action=bypass>` по 67 px в одну строку; в новом виде — только кнопки.
  (3) боты не выставляют шмот: `AiBrain.use` отдаёт выросший шмот NG–C (не Sealed / не топ) в `SELL` → сдаётся NPC; на Рынок идут только излишки ресурсов / частей, Sealed и топ B+. (4) WTB ботов —
  только части / ресурсы для цели крафта, которых не продают NPC (Joreth #37, Marion #40); шмот боты берут в ГМ-шопе (NG–C за ½) и крафтом B.
- [x] **Макет нового Рынка (по просьбе — до внедрения):** `docs\market_mockup.html` (+ артефакт «Рынок (Alt+B) — кликабельный макет»): поле названия + Find → выпадающий список всех передаваемых
  предметов игры (5 497 из датапака: без квестовых / непередаваемых / castle guard) с иконками; кнопки категорий и грейдов сужают список; Sell — только свои вещи (сумка + склад, не надетое); карточка
  предмета (продавцы и скупщики, подсказки цены: магазин NPC, скупка NPC ½, самая низкая, средняя по сделкам), лот (поштучно / целиком, бандл, бартер — то же поле поиска), WTB (мин. заточка), мои лоты
  (цена меняется), история. В клиенте Interlude список выпадает по кнопке Find, а не на каждую букву — окно доски не реагирует на ввод текста (сказано пользователю и в макете).
- [x] **Макет: обмен предметов на предметы** (пользователь: «почему нельзя цену в предметах вместо адены — несколько чего-то на несколько чего-то?»): сервер умеет с Core 15.11e (лот: до 8 вещей —
  хочу адену и / или до 6 предметов с мин. заточкой; поштучно — цена каждой вещи в предметах), а в первом макете адена была обязательной — ошибка макета. Исправлено: цена — адена (0 = не нужна),
  предметы или оба; поштучно — свои предметы на 1 штуку; «целиком» — несколько за несколько; заявка с оплатой «My items» = лот обмена (вещи владельца + адена из его кошелька — нет: в лоте ядро не
  отдаёт адену владельца); в карточке предмета блок «They give items for it» (обмены, где этот предмет хотят); примеры ботов (Kalis: Dark Screamer +2 за Samurai Longsword + Crystal C ×150 + 200 000,
  Areth: шлем / перчатки / сапоги Brigandine за Mithril Gloves +1 + Elven Necklace, Joreth: Varnish поштучно за Stem ×2).
- [ ] **Ждёт ответа пользователя по макету**, затем — внедрение: страницы `AiBazaarBoard` по макету (поиск по `ItemData` с теми же фильтрами, иконки `getIcon`), боты — выросший шмот на Рынок
  (½ цены + 12 % за заточку, NG–C; B+ — ~цена), не продали за 48 ч — NPC; WTB на следующий шмот плана (`class_gear`) и части крафта, покупка где дешевле (Рынок / ГМ-шоп); заход в заявки игрока.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` (запустит 10 — новый `SkillDurationList`) → старт → купить бафы (крик «WTB баф» в любом месте, в т. ч. далеко от бафферов) — баффер пишет
  «приду к тебе сам: …», летит, «где ты?» — ответ с минутами; BD / SWS — денсы / сонги на 2 ч; бафер в пати бафает тебя первым. Claude по логу: `BUFFS` «иду к нему», «deal status», `ERRAND` GO_TO игрока,
  нет «NO bot can come now» при живых бафферах, длительность сонгов в `skill durations`.

### Core 15.11g — «Рынок в игре по макету (тёмный, кнопки, поиск предмета с иконками); боты продают выросший шмот и ставят WTB» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнессы `BoardTest` (MariaDB в облаке, 138 страниц, 15 916 проверок правил 4б и сценариев) и `GearMarketTest` (10 проверок) — ALL OK; в игре — ждёт)
Пользователь 15.11 23:04–23:06 (скриншоты Рынка в игре): «посмотри, как всрато выглядит в игре, можно же красиво»; «создание поста — ужас, вообще непонятно, что где». Устройство — ARCHITECTURE 18w.
- [x] **Причина «белого» вида:** по пикселям скриншотов любая `<table bgcolor=…>` клиент рисует одной светло-серой полупрозрачной заливкой (~RGB 141) при любом цвете (111111, 222222, 333333) —
  текст на ней не читается; без bgcolor фон — тёмная доска (~26). Ссылки `<a>` категорий — мелкий синий текст. Поля «n», «+» без подписей и без текущих значений.
- [~] **Новые страницы `AiBazaarBoard` (переписан):** ни одного bgcolor и ни одной ссылки — тёмная доска, строки разделены линией 1 px `L2UI.SquareGray`, любой выбор — кнопка (`L2UI_CH3.smallbutton2`,
  выбранная — нажатой `_down`, вкладки — `bigbutton2`), иконки предметов везде, грейд цветом `[C]`, заточка золотом. Вкладки Home / Buy / Sell / Want to buy / My lots (n) / History (+ Server home,
  у ГМ — Bots panel). **Поле предмета** (как в макете): «Item name» + Find / Clear, рядом — что сейчас ищется; кнопки Category (All, Weapon, Armor, Jewelry, Consumables, Materials, Other) и Grade
  (Any, NG–S) сужают сразу; список — иконка + имя + вид (Sword, Heavy armor, Ring, Part…) + продавцы и самая низкая цена + скупщики / обмены + цена NPC; страницы по 8 (меньше, если форма выше
  занимает место); пусто из-за фильтров — «Search everywhere». Buy и WTB — все передаваемые предметы игры (без квестовых, castle guard, лото, «Monster Only»), Sell — свои вещи (сумка + склад, не
  надетое; кнопки Bag + warehouse / Bag / Warehouse), Buy — переключатель «On sale now». **Карточка предмета:** NPC shop / NPC buys / lowest now, Back to the list, Post WTB for it, Sell mine;
  Sellers (дешёвые сверху, поле количества + Buy / Trade), They give items for it, Buyers for adena (Sell to him). **New lot:** сверху «Post the lot / Save fields / Cancel» (не уходят за лимит
  страницы), у каждой строки — «count N» и «a piece N adena» с текущим значением и полем, быстрые цены (= NPC, lowest −1 %, fair price), «+ item for 1 piece», «How it is sold» (Per piece / Only all
  together: цена за всё — адена и / или до 6 предметов с количеством и мин. заточкой), «Sell right now — buyers are waiting»; лот больше 3 вещей — строки свёрнуты, поля у одной (Edit).
  **WTB:** How many, Min. enchant (any, +1…+6), I pay with Adena / My items (trade = лот обмена), I pay a piece + «= lowest seller», «−10 %», «There is a lot for … already». **My lots:** цена меняется
  (поле + Price; `AiBazaar.reprice`: лот одной вещи поштучно — за штуку, целиком — за всё; обмен и лот нескольких вещей поштучно — снять и выставить заново), Open, Remove; History.
  Числа: 15000, 15k, 1.5kk, «1 500 000» (слова поля склеиваются). Страница < 11 600 символов (`BUDGET`, `room()` в каждом списке).
- [~] **Боты продают выросший шмот** (`AiSocial.sortBag` → `AiBazaarBot.holdForMarket`): шмот, который раньше шёл NPC (`Use.SELL`), со справедливой ценой ≥ 20 000 — в сумке ждёт Рынка, пока лот
  висит (48 ч) или пока его не выставили (до 3 ч; не больше 1/5 макс. веса); выставлен один раз и лот кончился — NPC, как раньше. Со склада — выставляется всегда. Цена (`AiBazaar.fair`):
  NG–C — ½ цены магазина + 12 % за уровень заточки, B+ — 95 % + 12 %; лот поштучно за адену (одна кнопка Buy).
- [~] **Боты покупают шмот на Рынке** (`AiBazaarBot.buyGear`, раз в тик до прочего): то, что надели бы сейчас (лучше надетого в слоте) или следующего грейда за ≤ 3 уровня, за адену, не дороже
  ГМ-шопа (NG–C — ½, B+ — цена) + 12 % за заточку; по выгоде — лучший.
- [~] **WTB ботов на шмот** (`order`): за 3 уровня до грейда (до C) — оружие плана роли (`class_gear`) за 90 % цены ГМ-шопа; крафтер B+ — предмет цели за 85–95 % цены магазина (по жадности);
  как и раньше — части / ресурсы цели, которых не продают NPC; всего ≤ 2 заявок.
- [x] **Сборка 15.11 23:41 не дошла до сервера:** Ant собрал jar-ы, но упал на «Problem reading build\L2J_Mobius_CT_0_Interlude.zip» (битый zip и `zip*.tmp` от прерванной сборки ~23:39) —
  шаг 6 не выполнился, в `server\libs` остался GameServer.jar 22:59 (Core 15.11f), в игре — старый Рынок. `setup\09_build_bots.ps1` шаг 5 теперь сначала удаляет `build\*.zip` и `build\zip*.tmp`.
- Ответы на вопросы макета (пользователь не ответил — взяты варианты по умолчанию): категории / грейды — оставлены; NG–C — ½ + 12 % за заточку; цена по умолчанию — самая низкая −1 %.
- [ ] **Проверка** (пользователь): `setup\09_build_bots.bat` → Alt+B (Home игрока) → Buy: «storm» + Find, Weapon / C, карточка Stormbringer, Buy; Sell: свой предмет → New lot, цена, «+ item for 1 piece»,
  Post; WTB: предмет, количество, Adena / My items; My lots — Price. Скриншоты, если где-то съехало. Claude по логу: `MARKET` «LIST … (outgrown)», «BUY GEAR», «ORDER gear».

### Дорожная карта N (надёжность) → дальше R/U/C — порядок работ с Claude (2026-11-05)
Принцип: сначала боты сами развиваются ночь без присмотра (N1–N6), потом «живость» и новые системы. Одна задача = один диалог; после каждой — ночной прогон.
- [~] **N1** «Не застревать» — выше.
- [ ] **N2** «Дороги без дыр и без смерти»: (а) [~] сделано в Core 07.11b — опасность отрезка = уровень агрессивных мобов в 1000 от точек, выше уровня +3 дороже, +8 — почти запрет; (б) уплотнить граф: узлы сеткой ~3000 по проходимой земле и в городах (пересборка `routes.json`, геодата ~600 МБ,
      ~40 мин в облаке); (в) вход в граф дальше 8000 — хоп-планер к ближайшему узлу, а не «нет дороги».
- [ ] **N3** «Деньги на жизнь»: неприкосновенный запас (2 SoE + 20 банок + телепорт к зоне + свиток штрафа) до шмота; поход, начатый с края города,
      сначала входит в город; ГМ-шоп не ищется как бакалея; штраф смерти снимается до шмота.
- [ ] **N4** «Квесты сдаются»: разобрать 109 брошенных (43 — мобы недостижимы/нет, 24 — NPC далеко/недостижим, 16 — «старт отклонён», 10 — таймаут);
      смена класса орков в `kb_quest_plan.py`; квесты на профу — до 20 ур. в приоритете.
- [ ] **N5** «Ночной отчёт»: `kb\tools\scorecard.py` для ночи (по ботам: уровни, проф, убийств/смертей в час, минут без прогресса, причины), `StateEvery = 5`
      в `debug.ini` для ночи (15 ч = 315 МБ лога сейчас).
- [ ] **N6** «Бой без глупых смертей»: убегать раньше, не брать моба при 2+ агро рядом в дороге, разбор 5 самых смертоносных мест ночи.
- Затем (как было в «Следующая сессия»): проверка R5-W/S/K в игре (говорить с ботом, учить) → **U4** редактор путей с картой ([~] U4 07.11e выше) → **R4b** бафферы → **R5** крафт/заточка
  → **C2** боевые профили → **R7** группы/РБ → **R6** Семь печатей → **R8** кланы/осады → итерация 3 «живость» (лор, биографии) и блоки каталога действий.

### Прогон 16.11 00:13 → 02:00 (новое поколение, 100 ботов с 1 ур.; вайп 00:13:28; debug.2 / debug.1 / debug.log, 540 тыс. строк; разбор Claude 16.11 02:00) — подробно: проект `claude/run_2026-11-16.md`
- Итог: медиана 19 (14–37), 40 ботов ≥ 20, профа у 36; 48 убийств/ч, 0,4 смерти/ч (75); квестов выбрано 449, сдано 344, брошено 18; java0 — 0 ошибок; модель 481 запрос, все OK.
- Хорошо: магазины и ГМ-шоп, купоны Miss Queen (83), бафы гида (201), 28 из 28 встреч «деньги на телепорт», Рынок — 556 лотов ресурсов и 5 сделок шмотом. Объявлений в чат нет — живого игрока онлайн не было (`realPlayerOnline`).
- [~] **#105 Skirmish with the Orcs — 0 из 23** (→ Core 16.11): засчитывается только вождь по приказу из сумки (1836–1839 → 27059–27062; 1840–1843 → 27064 / 27065 / 27067 / 27068, скрипт `npcId - 25223/25224/25225`),
      план даёт всех четырёх — боты бьют ближайшего Uoph (10 убийств, 0 торков). Исправление: шаг hunt с выбором моба и спота по предмету в сумке (`kb_quest_plan.py` + `AiQuest`).
- [~] **PK в петле /unstuck** (→ Core 16.11): Dimeth (карма 535) — нет походов с кармой, после /unstuck «ни одна зона не доступна» → снова /unstuck: 130 раз, ~1 ч из 1 ч 45. С кармой — охота у текущей точки; до исправления шанс PK 0.
- [~] **#106 Forgotten Truth — 29 из 75 смертей** (→ Core 16.11) (Venomous Spider 18 / Prowler 17, квест 10–15; сдано 8 из 22): место, где 3 разных бота умерли от моба на 3+ выше, закрыть для всех до «убийца − 2».
- [~] **Суммонеры без кристаллов D 30–45 мин** (→ Core 16.11) (Zarys, Corix, Toran, Galka, Silan, Oleos): «кристаллов 0» ждёт кулдаун похода 30 мин — сделать срочным.
- [~] **Скилл, отказанный ядром** (→ Core 16.11): Dimar (меч) 316 × Power Shot по PK за 2,5 мин — после 2 отказов не кастовать до смены оружия, бить обычной атакой.
- [ ] **#156 Millennium Love:** у Lilith на cond 2 первая попытка не срабатывает в 78 из 108 разговоров (сдано 30 из 41 со 2–3-го круга) — причина не найдена, нужен харнесс со скриптом.
- [ ] Уникальные квестовые мобы: #107 (2 из 13), #164 (0 из 4) — не больше 3 ботов на такой квест одновременно. Бафы бот–бот: 2 сделки, обе сорваны мобами.
- Тупики после вайпа (77): -45760,-110170 (выход из Orc Village к Rakeclaw Imp, 5 ботов ×2); 40600,52550 (выученная дорога к Rayen, 8); 25190,34820 (3); 25750,10600 (Imp Elder, 3); -113270,232180 (TI, Spider's Poison Sac, 3).
- **Достижимость квестов** (харнесс `QuestReach2` в облаке: `AiData.loadKb()` из `data/aibots/kb` + `AiRoutes.bestWay(field, zone, Integer.MAX_VALUE, SoE в ближайший город)` для каждого шага от предыдущего места):
      244 квеста, 1 101 шаг, недостижимых шагов 44, квестов с таким шагом 23. Стартовых (мин. ур. ≤ 20) 106, из них 3: #161 (Thalia 51210,82474), #409 (Allana -92310,154223), #411 шаг 5 (-50872,40816).
      Быстрее всего — дороги в редакторе U4 (без пересборки) + удалить выученную дорогу к Rayen.
      16.11 02:33–02:40 Claude провёл 4 дороги через API редактора на сервере пользователя (см. Core 16.11) — стартовых с недостижимым шагом 0 из 106, всего 19 из 244 (32 шага).

### Core 16.11 — «Кристаллы 2 000 бесплатно, ресурсы и куски не в NPC, карма отмывается без петли, вождь по приказу, общее смертельное место, скилл без оружия» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1611Test` — ALL OK, 109 проверок; `QuestReach2` с правками дорог — стартовых без пути 0; в игре — ждёт)
Пользователь 16.11 02:19: «Исправь найденные ошибки. Если лот не продался — бот не должен продавать ресурсы в магазин. Куски и рецепты топовых сетов и оружия — тоже. Особенно, начиная с А грейда и выше.
Исправь петлю с кармой, пусть чистится. Суммонеры пусть запасаются кристаллами больше — по паре тысяч, и чтобы для них бесплатные были». Устройство — ARCHITECTURE 18x.
- [~] **Кристаллы суммонера** (`AiPet.CRYSTAL_STOCK` 300 → 2 000, `CRYSTAL_REFILL_AT` 20 → 300): ботам бесплатно в ГМ-шопе (`AiBrain.planTrip` — цена 0, весь запас без бюджета; `AiTrip` SHOP — цена 0;
      игроку — прежняя цена); `tripNeed` — без условия «есть 300 адены»; `AiBrain.petSuppliesLow` → `tripUrgent`: кристаллов < 300 или сосок пета < 300 — поход сразу, без 30 мин паузы между походами.
      На любом походе докупаются до 2 000, если осталось < 90 %.
- [~] **Ресурсы, куски, рецепты — не в NPC** (`AiBrain.use`): часть / рецепт — никогда `SELL`: топ — TRADE, прочее — STORE (склад + Рынок, лот выставляется снова); материалы / кристаллы / самоцветы / руда —
      STORE, как было. Шмот A / S (`NO_MERCHANT_GRADE` = 4) — TRADE (Рынок поштучно по fair, между лотами — склад; `AiBazaarBot.list`). Клапан: склад заполнен (< 10 свободных ячеек, `AiSocial.WH_FREE_SLOTS`)
      — только самые дешёвые части / рецепты (`AiBrain.cheapGood`: не топ, все продукты ниже B — 664 из 1 193) могут уйти NPC, если такой стопки на складе нет. Шмот NG–C — как было (Рынок, потом NPC).
- [~] **Карма отмывается** (`AiHunt.karmaHunt`): с кармой — ни города, ни ГК, ни SoE / unstuck: `startTownReplan` / `townReplan` → ближайшая точка мобов своего уровня (медиана ≤ ур. + 1, макс. ≥ ур. − 8,
      ≤ 25 000 по прямой, не пробованная 20 мин; цена — пешком по графу, без дороги — прямая × 2, AiMove идёт по геодате) как запасное место; нет — мобы вокруг. Место с мобами держится (не 8 мин),
      пустое — следующее. Выбор зоны и путь — с аденой 0 (ГК отказывает), `AiBot.escapeArrival` = null, зона, не достигнутая с кармой, не банится для всех; «мобы отстали» — отдых на месте, не SoE;
      WATCHDOG 2 — без побега в город; квест ждёт (новые не берутся). Каждое убийство снижает карму (ядро).
- [~] **#105 вождь по приказу:** `kb_quest_plan.py` (`kill_picks`: в onKill `hasQuestItems(player, npc.getId() - N)`) пишет шагу hunt `picks` [{have, mobs, spots}] (Q105: 1836–1839 → 27059–27062, 1840–1843 →
      27064 / 27065 / 27067 / 27068); `AiQuestPlan.Pick`, `Step.pickFor`; `AiQuest.huntFor` — моб и споты приказа из сумки. quest_plan.json пересобран — изменился только #105.
- [~] **Смертельное место квеста — общее** (`AiCoach.noteDeadly` / `deadlyLevel`): 3 разных бота погибли на месте охоты квеста (зона −1000 − id) от моба на 3+ ур. выше за 2 ч — место закрыто для всех ниже
      «сильнейший убийца − 2» на 6 ч: квест не выбирается, бот на этом шаге ждёт уровня (`pause`). Лог `AiBot: quest N - 3 bots [...] died at its hunting place`.
- [~] **Скилл, который ядро отказало** (`AiCombat`): в бою (дебафф, урон) — только скиллы, чьи условия (`Skill#checkCondition`, оружие) выполнены; отказ ядра — пауза скилла 15 с, 30 с, … до 10 мин,
      удачный каст сбрасывает. Лог `REFUSED by the core, not cast again for N s`.
- [x] **Дороги (U4, через API редактора на сервере пользователя, 16.11 02:33–02:40)**, `route_edits.json`: Gludin GK → Allana (−92310,154223) 13,6 тыс. и Allana → Girl's Request (−93275,147654) 10 тыс. (#409);
      спот Kaboo (41197,64482) → Thalia у Mother Tree (51210,82474) 26,9 тыс. (#161, #218); спот Skeleton Hunter (−50117,53338) → место Shilen's Tears (−50872,40816) 32,8 тыс. (#411 шаг 5). Каждая — путь AiPath
      и «Проверить» без красных отрезков; A → B: Andellia → Thalia пешком ~88 тыс., Gludio → Allana через ГК Gludin, ДЭ → место #411 через ГК Spider Nest. Удалить — вкладка «Правки».
- Не сделано: #156 Millennium Love (Lilith на cond 2 не засчитывает в 78 из 108 разговоров — причина не найдена, сдаётся со 2–3-го круга); тупик 40600,52550 у Elven Village (8 ботов на 0,4 мин, проходят —
      не блокирует); уникальные квестовые мобы (#107, #164) — лимит ботов на квест.
- [ ] **Проверка** (пользователь): стоп сервера → `setup\09_build_bots.bat` (модуль + kb\quest_plan.json) → старт → 2 ч или ночь (боты те же). Claude: debug.log — `KARMA` (ни одного `/unstuck` подряд у PK),
      `Crystal: D-Grade x…` за 0 у суммонеров и `cannot summon` (было 6 ботов по 30–45 мин), `QUEST #105 … DONE`, `closed for every bot below`, `REFUSED by the core, not cast again`, в SHOP `sold` — ни одной части /
      рецепта / вещи A+.

### Core 16.11b — «Оружие, бижа и топ-сеты с C — никогда NPC и не по обычной цене; лотов без ограничения» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1611Test` — ALL OK, 132 проверки; в игре — ждёт, вместе с Core 16.11)
Пользователь 16.11 07:21: «Части топовых сетов, бижа и оружие даже начиная с C грейда не должны ботами продаваться в магазин или по обычной цене. Если они не продались — не страшно.
Ограничение по лотам давай снимем, наверное». Устройство — ARCHITECTURE 18x (дополнение 16.11b).
- [~] **`AiBrain.keptGear`** → `Use.TRADE` (Рынок по премиальной цене, между лотами — склад, NPC — никогда): A / S — всё; C и B — оружие (slot weapon), бижа (finger / ear / neck), части топ-сетов
      (`AiData.isTopGear` — B+ из gear.json; `isTopSetPiece` — C, см. ниже), Sealed B+. Остальное (No grade, D, броня C / B вне топ-сетов) — как было: Рынок по fair, потом NPC.
      Харнесс по gear.json: в NPC не идёт ни одна вещь C+ оружия (328 + 171 + 173 + 53), бижи (15 + 40 + 21 + 10), топ-сетов (24 C + 44 B + 26 A + 14 S); броня C вне топа — 56, B — 189 (идут).
- [~] **Топ-сеты C** (`AiData.loadTopSets`, gear.json метит топ только с B): сеты armor_sets.json грейда C + все куски брони того же начала имени («Full Plate …»), по сумме reference price в каждом виде
      (heavy / light / robe; без вида — по именам) 2 самых дорогих (`TOP_SETS_PER_KIND`): heavy Full Plate, Composite; light Drake Leather, Theca Leather; robe Divine, Demon's — 24 вещи; лог при старте
      `AiData: top sets without a gear.json mark`. Не топ: Chain Mail, Mithril, Plated Leather, Karmian.
- [~] **Цена** (`AiBazaarBot.premium`): reference price × (1,1 + 0,3 × жадность) × (1 + 0,12 × заточка) — для C это 2,2–2,8 × цены ГМ-шопа; не продалось — лот снова через 48 ч. Убрано правило 16.11
      «A / S не топ — по fair». Сумка: на Рынок только то, что `sortBag` решил TRADE (`AiSocial.tradeGear`) — запасное оружие под Shadow и вещи следующего грейда, в которые бот растёт, не выставляются
      (раньше `list()` спрашивал `AiBrain.use` без этой проверки).
- [~] **Лотов без ограничения:** `AiBazaar.MAX_LOTS` (10) убран (игроки и боты); 48 ч, 8 строк в лоте, 6 желаемых, без комиссии — как было. `AiBazaarBot.list` — без счётчика места: ресурсы — по одному
      лоту (до 8 строк) за вызов, шмот — всё невыставленное. Доска: заголовок «any number of lots», My lots — по 7 на страницу (Prev / Next, команда `minepg n`).
- Риск: невыставленные/непроданные C+ вещи занимают склад (не стопка — по ячейке); при полном складе остаются в сумке. Вес выключен.
- [ ] **Проверка** — вместе с Core 16.11 (сборка 09). Claude: в SHOP `sold` нет ни оружия / бижи C+, ни кусков топ-сетов; `LIST … ` по премиальной цене; у ботов > 10 лотов; Alt+B → My lots листается.

### Core 16.11c — «Цены Рынка x25 по якорям пользователя» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1611Test` — ALL OK, 144 проверки; в игре — ждёт, вместе с Core 16.11 / 16.11b)
Пользователь 16.11 08:09: «по ценам ты промахнулся … ДК роба сет ~200–300кк: Robe 90–120кк (~45%), Gloves 70–110кк (~35%, самая дефицитная), Boots 15–20кк (~12%), Helmet 15–25кк (~8%) …
можешь иксануть и все остальные цены. Аркана без СА — 300–400 миллионов, с СА где-то 750». Устройство — ARCHITECTURE 18x (дополнение 16.11c).
- [~] **Таблица цен** `kb/market_prices.json` (`kb/tools/gen_market_prices.py <kb>` из gear.json + trade.json): 1319 вещей C+ и 875 кусков / рецептов C+ → [low, mid, high] без заточки.
      mid = reference × K[грейд][вид] × слот × особые; low / high = mid × 0,85 / 1,15. K: оружие C 0,8 / B 3 / A 5 / **S 7,2** (Arcana); броня C 0,8 / B 5 / **A 20,7** (DC Robe) / S 25;
      бижа C 0,8 / B 5 / A 12 / S 15. Слот (броня B+, от верха сета): перчатки ×3,7, сапоги ×0,73, шлем и щит ×0,56. СА (« - » в имени оружия) ×2,14, Sealed ×0,6, C не из ГМ-шопа ×1,5.
      Эпик-бижа — своя цена (оценка Claude, правится в `EPIC`): QA 150кк, Core / Orfen 100кк, Zaken 400кк, Frintezza 1ккк, Baium 1,2ккк, Antharas 2ккк, Valakas 2,5ккк.
      Куски / рецепты — value из trade.json × K × слот самого дорогого продукта (куски перчаток дефицитны, как перчатки). Материалы, кристаллы, No grade / D — как было.
      Якоря (харнесс): DC Robe 105кк, DC Gloves 88,8кк, Boots 17,5кк, Helmet 20,2кк, Arcana Mace 351кк, Arcana Mace - Acumen 752кк — все в диапазонах пользователя.
- [~] **Где применяется** (`AiBazaar.marketRange` — B+ шмот, `keptGear` C, куски / рецепты C+; остальное — null, старая цена): `AiBazaar.fair` (подсказка доски, выросший B+) = mid × (1 + 0,12 × заточка);
      `AiBazaarBot.value` = mid (покупка стопок до 1,6 × mid, WTB кусков 0,9–1,2 × mid, приём WTB от 0,8 × mid, цель крафтера 0,85–0,95 × mid); `premium` (просит бот) = low + (high − low) × жадность,
      × заточка; стопки кусков / рецептов на Рынке — тоже `premium`; `buyGear` B+ — не дороже mid × заточка (было reference — в 20 раз ниже рынка A).
- Риск: адены у ботов может не хватать на A / S по новым ценам (105кк за верх DC) — такие лоты будут висеть; это нормально для x25 (пользователь: «не продалось — не страшно»).
- [ ] **Проверка** — вместе с Core 16.11 (сборка 09 — копирует kb\market_prices.json). Лог старта: `AiData: market prices of 2194 items`. Alt+B: лоты ботов A / S — сотни кк, B — десятки кк.

### Core 16.11d — «Бартер: боты предлагают обмен ±равной ценности; квесты на рецепты A / S» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнессы `Core1611dTest` с настоящей БД — ALL OK, 88 проверок; `Core1611Test` — ALL OK, 144; в игре — ждёт, вместе с Core 16.11–16.11c)
Пользователь 16.11 10:24: «хочу, чтобы они крафтились, сполили рецепты на шмотки, выполняли квесты на A рецепты оружия и брони и на рецепты S, на ресурсы, больше продавали ненужное и
покупали нужное. И бартер: денег может не быть, но они могут предлагать ± равный обмен — у бота часть на Tallum, я продаю Dark Crystal, ему надо DC, мне Tallum — он предлагает поменяться.
И между собой. Иногда с меньшей выгодой, иногда с большей, но не сильно; разницу — ресурсами, аденой, заточками». Устройство — ARCHITECTURE 18x (дополнение 16.11d).
- [~] **Предложение обмена** (`AiBazaar.Offer`): к SELL-лоту (целиком или N штук поштучного) — вещи (до 6 видов, заточка как у вещи) + адена; одно от персонажа на лот, до 5 на лот, 24 ч (или пока жив лот);
      игроку от ботов — не больше 6 в час. Ничего не резервируется: средства проверяются при предложении и при сделке. Владелец принимает — сделка `AiBazaar.take` с ценой из предложения (те же
      проверки, перенос `transferItem`, откат, владелец оффлайн — нет: принимает только онлайн). Нет вещей у предлагающего — предложение пропадает. Хранится в market.json (`offers`).
      Свитки заточки (не стопкой) теперь можно выставлять строкой по id (без objectId).
- [~] **Бот предлагает** (`AiBazaarBot.propose`, раз в тик Рынка ~10–13 мин, ≤ 3 открытых): лот с тем, что нужно цели крафта, или шмот лучше надетого / на следующий грейд, если обычная покупка
      не берёт (нет адены или цена в вещах). Цель — 0,82–1,06 цены лота по жадности, потолок 1,12; сначала то, что хочет владелец (бот — его цель; игрок — его WTB и вещи в бартере его лотов), потом
      шмот / куски / рецепты / свитки заточки, потом ресурсы; недостающее — аденой; вещей ≥ 25 % (иначе это покупка). Игроку онлайн — шёпот («за твой лот #… предлагаю обмен: … у тебя спрос на … — как раз есть»),
      оффлайн — история (покажется при входе). Отказ — к этому лоту 6 ч не лезет.
- [~] **Бот решает** (`AiBazaarBot.judge`, через 15–90 с): ценность = вещи по средней рыночной цене, нужное цели (или шмот лучше надетого) ×1,15, ликвидное (шмот, куски, рецепты, свитки) ×0,95,
      прочие ресурсы ×0,8 + адена; согласен при ≥ (0,86 + 0,12 × жадность ± 0,03) цены, другу — на 5 % меньше. Лот с тем, что теперь нужно самому, — отказ.
- [~] **Alt+B**: вкладка «My lots (N, offers M)», на главной — «N swap offer(s)», в My lots у лота — «N offers», в лоте — «Swap offers»: кто, что даёт, ~ценность и % от цены (зелёный ≥ 95,
      жёлтый ≥ 85, красный ниже), Accept / Decline; своё предложение на чужом лоте — Take back. Правила 4б проверены харнессом на 620 и 950.
- [~] **Свитки заточки** (боты их не читают, лежали в сумке): на Рынок поштучными лотами и в обмены. Цены x25 — kb/market_prices.json (оценка Claude: EWA 4кк, EAA 600к, EWS 12кк, EAS 2кк,
      благословенные — 25кк / 4кк / 70кк / 12кк; D–B — дешевле) — поправить в `gen_market_prices.py` (`SCROLLS`).
- [~] **Квесты на рецепты** (`kb_craft_quests.py` → craft_quests.json, из скриптов датапака): 358 Illegitimate Child of a Goddess (108 Snake Scale → рецепт A: бижа Phoenix / Majestic, щиты DC /
      Nightmare; Lv 63–67), 617 Gather the Flames (1000 Torch → рецепт S оружия, Lv 74–80), 619 Relics of the Old Empire (1000 Broken Relic Part → рецепт S оружия), 623 The Finest Food (300 продуктов →
      33 % рецепт Tateossian). План квестов: 617 — счётчик факелов из журнала клиента был 4 294 966 296 (беззнаковое −1000) → открытая охота; 619 — в журнале только разговор → охота на реликвии
      по `addKillId` скрипта (39 мобов Imperial Tomb); заодно 169 Offspring of Nightmares (−1 → 1); 662 A Game of Cards — мини-игра, убран. Ценность награды — по рыночной цене (рецепт S ~7кк),
      нужное цели ×3. Охота 617 / 619: копит до 1000 и сдаёт, пока хватает на рецепт; ссылка выхода «stop collecting» (619) никогда не жмётся.
- Не взяты: 375 (нужен камень из 374 по удаче), 376 / 377 (наборы книг), 620 (Four Sepulchers), 642 (150 тканей + яйцо 1 %, 75+, разовый). Рецепты S брони в этом датапаке ни один квест не даёт —
  только дроп / спойл (источник «зона» в `AiCraft.source` уже есть). Крафт своих вещей (с B), спойл ресурсов и квесты на ресурсы — как в Core 14.11.
- Риск: бот может предложить вещь, которую тут же продаст / обменяет в другом месте — тогда предложение при принятии пропадёт («средств нет»). Игрок пока не может сам составить предложение боту
  (только торг шёпотом за адену) — следующий шаг, если нужно.
- [ ] **Проверка** — вместе с Core 16.11 (сборка 09 копирует KB). Claude по логу: `MARKET` «OFFER lot #… (ask …): … = … (N%)», «OFFER #… of … -> ACCEPT / decline», события «предложил(а) … обмен»,
      «обменялся»; `AiBazaar: … offers #…`; квесты 617 / 619 / 358 у ботов 63+ (`CHOSE quest #617`). Игрок: выставить вещь A и WTB на кусок — дождаться предложения в Alt+B, принять.

### Core 16.11e — «Сначала бафы, потом оплата; деньги игрока не пропадают» (модуль 51 файл собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `Core1611eTest` с настоящей БД — ALL OK, 103 проверки; в игре — ждёт, вместе с Core 16.11–16.11d)
Разбор 16.11: 15.11 23:20–23:24 AnnaFrey ↔ Orard (Prophet 56), фулл баф за 82 900. Игрок отдал трейдом ~40 000 — код считал это частью оплаты и ждал полную;
«u menya vsego 40000 smozhesh skidku», «U menya bolshe netu(», «vyshel kidai», «verni den'gi», «U menya netu bolshe Adeny!» код не знал — ушли в модель (1 раз цена, 4 раза пустой ответ).
23:24:23 игрок вышел → `finish("вышел из игры")` без возврата; через 4 с Orard улетел в город и потратил деньги (Recovery B, банки, Haste; адена после похода 13 294).
Источник: `java2.log` (debug.log за 23:00–23:38 перезаписан ночным прогоном), `accounting0.log`, `legacy.json`. 00:13 Orard ушёл в предки — вернуть от него нельзя.
Пользователь 16.11 13:32: «Давай на первый вариант (сначала бафы, потом оплата). И если вышел до того как получил бафы, то бот предложит вернуть деньги или набафать на сумму при перезаходе».
Устройство — ARCHITECTURE 18y. Проектный документ — `claude/buff_refund_2026-11-16.md`.
- [~] **Оплата после бафа** (`PlayerDeal`: MEET → CAST → PAY): живому покупателю бот кастует сразу, без денег; после — «готово. с тебя N адены - кидай трейд» (раз в минуту, до 5 мин). Платит только
      за легшие бафы набора (`earnedNow` = цена × легло / в цене; Berserker, пророчества и прочие «с согласия» — не в цене). Переплатил (легло не всё, долг больше набора) — бот подходит и отдаёт лишнее (REFUND).
- [~] **Бюджет** (`moneyWord` = BUDGET: «у меня всего N», «только N», «скидку?», «дам N», «на N», «больше нет, только 30к»; сумма ≥ 1 000): до каста — набор обрезается до N (по порядку набора,
      цена — доля веса от договорной, `fit`), бот пишет список и цену; во время каста — обрезается хвост (уже кинутое остаётся); после (PAY) — «ладно, кидай N - остальные за тобой».
      Суммы с разделителем тысяч теперь читаются: «40 000», «1.250.000».
- [~] **«верни деньги»** (REFUND) — кодом: неотработанное возвращается сразу (бот идёт к игроку: дорогой, если > 1500; трейд в 120), за легшие бафы деньги остаются; ничего не платил — сделка отменяется.
      **«нет больше денег»** (NO_MONEY): после бафов — «ладно, N взял, остальное за тобой»; заплатил вперёд часть — бафы на эту часть; до каста — «сколько есть? напиши сумму». **«кидай»** после части вперёд — бафы на неё.
- [~] **Долги** (`AiBuffs.Debt`, файл `data/aibots/debts.json`): любой конец продажи (`close` → `settle`, один раз) пишет неотработанное — деньги игрока (вышел, ушёл, тайм-аут, бот не дошёл,
      новый план) = долг бота; легшие бафы без оплаты = долг игрока. Встречные суммы сворачиваются. Свой долг бот откладывает: снимок для походов (`AiSocial`), покупки в лавке, свитки, копилка
      (`AiTrip.spendable`) и покупка бафов у ботов (`budget`) его не тратят.
- [~] **При входе игрока** (`AiBazaar.onLogin` → через 12 с `AiBuffs.onPlayerLogin`): бот-должник шепчет «у меня твои N адены - бафнуть тогда не вышло. как лучше: 1) верну деньги 2) набафаю на N -
      ответь 1 или 2» (если игрок ещё в игре, когда долг возник, — сразу). Ответ (`debtLine`, до модели): «1» / «верни» — бот приходит и отдаёт; «2» / «бафай» — приходит и бафает на сумму (набор
      дороже — обрезан, дешевле — лишнее вернёт). Занят (рейд, осада, другая сделка) — «освобожусь и сразу к тебе» (`debtTick`). Новая продажа ему засчитывает долг как оплату («твои N у меня - засчитаю»).
- [~] **Не заплатил после бафа** (5 мин тишины или вышел): долг игрока, отношение −8 / доверие −15 («больше нет» — мягче); при входе бот напоминает «ты мне должен N - кинь трейд»; трейд адены
      этому боту без сделки гасит долг; пока долг есть — следующая продажа с деньгами вперёд («в прошлый раз ты не заплатил»).
- [~] **Вайп** (`//aibot wipe`): бот до удаления отдаёт долги игрокам онлайн прямо в сумку (`AiSocial.payOut`, перенос адены ядром, строка в выводе команды); оффлайн — при входе системное сообщение
      «X left the world owing you N adena», долг снимается; долги игроков ушедшим ботам — снимаются.
- [~] Модель видит долги в строке сделок («Ты должен AnnaFrey 40000 адены …»), ГМ-панель — «должен X N». Фразы о деньгах в сделке модель больше не получает.
- Не сделано: 40 000 из сделки 15.11 (Orard уже предок) в долги не попали — журнала долгов тогда не было; вернуть ГМ-командой.
- [ ] **Проверка** — сборка 09 (вместе с 16.11–16.11d). Игроком: (1) купить фулл баф — бот бафает до оплаты, потом «с тебя N»; (2) «у меня всего 40000» — список и цена ≤ 40 000;
      (3) кинуть часть вперёд и выйти до бафа → зайти: «1) верну 2) набафаю», ответить 2; (4) «верни деньги» во время сделки; (5) после бафа не платить 5 мин — в следующий раз «деньги вперёд».
      Claude по логу: `BUFFS` «PAID by», «DEBT bot owes / … owes», «DEBT asked», «DEBT answer», «deal money line»; файл `server\game\data\aibots\debts.json`.

### Core 17.11 — петы суммонеров, отдых в пати, спойл, банки (прогон 17.11 11:22–13:44)
Разбор: 100 ботов, медиана Lv 61, ошибок Java 0, LLM 549/549 OK. Смертей 270 (85 в ASSIST).
- [~] **Призыв петов (AiPet).** 20 ботов «REFUSED by the core» каждые 20 с все 2 ч (кристаллов ~2000, MP полная). Причина: условие ядра
  `canSummon` (ConditionPlayerCanSummon) отказывает, пока в `CharSummonTable` лежит пет, сохранённый при выключении сервера; игроку его
  возвращает `Player.onActionRequest` (первое действие клиента), бот его не шлёт. Теперь бот сам вызывает `restoreServitor` / `restorePet`
  (или удаляет пустую запись), ждёт конца защиты после телепорта, при отказе пробует следующего пета (отказанный — 5 мин пауза), в лог пишет причину отказа.
  Не призывает «перерос»: пет с откатом > 10 мин на 10+ ур. ниже бота (Kat/Boxer/Shadow 1–4 у Sorcerer, Necro, SpS, SPH — откат 6 ч, ест 30–90 % опыта).
- [~] **Отдых в пати (AiGoals.assistRest, AiHunt.tiredMember).** 12:56 Devil's Isle: Corix (PS без пета) + Norus (Sorc) + Kalix (SpS) — без хила,
  MP 1–9 %, погибли все трое за 15 с; ASSIST не отдыхал никогда. Теперь участник в ASSIST садится рядом с лидером (HP < 55 % или мана мага < 25 %, без боя),
  встаёт на 80 % HP / 70 % MP, при атаке или если лидер ушёл; бот-лидер не тянет нового моба, пока участник в 1500 устал или сидит (до 3 мин).
- [~] **Спойл (AiReflex):** не кастует при своём HP < 60 % (Norus 12:16: 2 спойла на 42 % HP, умер).
- [~] **Банка HP (AiBot.refreshSupplies):** в автоиспользование первой ставится Greater Healing Potion (1539), если есть в сумке.
  Покупают боты по-прежнему только Healing Potion (1061, ~360 HP за 15 с): 1539 (~750 HP) в Interlude продаёт только NPC 31756 — ждёт решения пользователя.
- Проверено: модуль компилируется против ядра a4c31517 (javac 21). В игре — не проверено.
- Найдено, не исправлено: Corix «остаюсь в группе: выгодно» при 0 %/ч в пати; пати из одних магов без хила/баффа; Norus один ходит по зонам 55–65
  (16 смертей, 14 — соло по квесту «1000 years, the End of Lamentation»); Kalan 1318 STUCK «цель = своя точка».
- **Проверка:** сборка 09 → перезапуск сервера → через 1–2 ч в debug.log: `saved servitor of the last shutdown: restored`, у Aris/Isiel/Galka/Vlaor/Corix
  есть пет (PET buff on <пет>), нет «REFUSED» по 300 раз; `ASSIST REST` / «жду <имя> - пусть отдохнёт»; смертей в ASSIST меньше.

### Core 17.11b — сборка 1 из 3 по квизу 17.11: банки, вес, пати (плата, лут, состав, тепло к игроку)
Квиз 17.11 (ответы пользователя дословно по смыслу):
- GHP (Greater Healing Potion 1539) — с 40 ур.; в ГМ-шопе ботам бесплатно, игроку 2000; в каждом походе добирать до 1000, срочный поход при < 50.
- Вес убрать совсем; ячеек сумки 250 всем.
- Бот без опыта в пати просит 30 × адена с одного моба зоны пати за каждый час. Боты решают «по роли и скорости»: платят поровну,
  если он единственный хил/баффер/танк или без него убивают на 30 %+ медленнее; иначе отпускают.
- «Без опыта» — только когда это невыгодно: не считать время, когда он далеко, бежит к споту или после смерти.
- С игрока — половина цены, мягко; не заплатил — ещё 30 мин бесплатно, потом снова спросит и уйдёт.
- Лут/спойл в пати из одних ботов — поровну: «по очереди + спойл». В пати с игроком тип выбирает игрок (создаёт сам или просит поменять).
- Тепло к игроку: чаще всего (не всегда) идут в его пати; сами зовут — если он пробегает рядом с ботом на споте его уровня, 50 % написать в обычный чат
  предложение (не спамить); баф в пати бесплатно.
- Состав: по ролям; хилу/бафферу не отказывают, если такого нет и уровень позволяет; без хила не идут в агр-зоны; можно без танка,
  не выходит — зовут танка.
Сделано [~] (компилируется против ядра a4c31517, в игре не проверено):
- [~] GHP: `AiBrain.potionFor` (1060 < 20, 1061 < 40, 1539 с 40), `GHP_STOCK` 1000 в каждом походе (ГМ-шоп, бесплатно — `isGmFree`, AiTrip),
  `tripNeed`/`tripUrgent` при < 50; автобанка 1539 первой (AiBot). Игроку — мультиселл 9100404 (2000 за штуку), кнопка в 50100.htm.
- [~] Вес/ячейки: `09_build_bots.ps1` — `AltWeightLimit` 10000 (было 100), `MaximumSlotsForNoDwarf/Dwarf` 250.
- [~] Опыт в пати (AiGroup.sample): считаются только минуты, когда бот жив и кто-то из пати в 1500 в бою (`_fightSeen`); так же в пати игрока.
- [~] Плата (AiGroup.askParty / askHuman / onPaid / humanPartyTick): `hourPrice` = 30 × `AiData.zoneAdenaPerKill` зоны лидера (запасной: ур.² × 4);
  `needed` — единственный хил/баффер/танк или ДД при ≤ 3 ДД; доли переводятся сразу (transferItem). Игрок платит обменом (хук H4 → `onPaid`, ≥ 80 % суммы).
- [~] Лут: пати бота — BY_TURN_INCLUDING_SPOIL (`AiSocial.lootFor`); пати игрока — его тип; бот, зовущий игрока, берёт тип его последней пати.
  Новый хук **H2b** (RequestJoinParty): тип из приглашения игрока сохраняется до ответа бота (раньше всегда FINDERS_KEEPERS). «Попросить поменять тип»
  в уже созданной пати — нет (в Interlude тип не меняется); сделать в сборке 3 через диалог (бот пересоздаёт пати).
- [~] Состав: роли healer/buffer/tank (`TANKS` — рыцари и их 3-и профы), пост «нужен лекарь / баффер / танк (после смертей)», ответ на пост — нужная роль
  первой (+0.35 и как будто на 20 000 ближе), третий маг-ДД в пати без хила −0.3; хил/баффер, которого нет, проходит до 7 человек (`MAX_WITH_SUPPORT`).
  Лидер без хила: агрессивность зоны +6 ур. несоответствия, зону с aggroShare > 0.5 выбирает заново (AiRoutes.chooseZone, AiHunt).
- [~] Тепло: приглашение игрока бот принимает ~70–95 % по общительности (рейд/осада/ивент/бой — нет); бот на споте зовёт проходящего игрока
  своего уровня: 50 %, бот раз в 30 мин, игрока не чаще раза в 5 мин; лидер пати ботов тоже зовёт. Фразы новых функций — уже языком мира.
- **Проверка:** сборка 09 (новый хук H2b) → ГМ-шоп: кнопка GHP, 2000 за штуку → вес в Alt+V ~0 %, 250 ячеек → лог: «Greater Healing Potion x… (GM shop, free)»,
  у ботов 40+ `potion item 1539`; «без опыта в группе - отряд заплатил» / «платить отказались»; «позвал AnnaFrey в группу»; пати ботов с лутом «по очереди + спойл».

### Core 17.11c — СБОРКА 2 [~] сделана (компилируется, не проверена; ARCHITECTURE 18z): PvP за мобов (квиз 17.11, ответы пользователя)
- Повод — любые мобы. Шанс начать спор: 5 % после 1–2 отнятых мобов, +1 % за каждого следующего; максимум 20 % до 40 ур., 30 % с 40 ур.
  Не срабатывает: несколько групп по договорённости бьют РБ/эпика; одна клан/альянс.
- Сначала предупреждение тому, кто отбирает (по роли, в чат); он может отказаться уйти (если не испугается) → нападающий пишет, что убьёт, и атакует.
  Атакованный сразу понимает, что угрожавший начал, бьёт в ответ и зовёт свою пати; пати сразу атакует вражескую пати/бота.
- Хилы держат HP товарищей ≥ 50 % (выхиливают); WC/OL — то же с CP. Параллельно дамажат. SE/EE (Зилы) кидают сильные дебафы, пока никто из своих
  не в смертельной опасности. Бафферы — корни, замедления, дебафы скорости атаки/бега; у кого есть — выжиг маны.
- Сначала добить мобов, уже сагрившихся на них, потом PvP (иначе недобитый моб бьёт в спину).
- Карма как в L2: ударил первым — фиолетовый; убил не ответившего — PK, смывает на мобах.
- До последнего, не бегут (кроме разницы 10+ ур.); вся пати вписывается; победитель забирает спот (проигравшие после воскрешения уходят на час).
- Обида и месть — шансовые: проигравшие голосуют, возвращаться ли. Нет — лидер предлагает другое место по уровню; большинство за — идут, нет —
  пати распускается, боты ищут новую.
- Игрока тоже атакуют за мобов, но сначала предупреждают (по роли); ударил первым — бьют сразу.
- Боты в целом менее трусливые: больше дерутся друг с другом и с игроком, особенно если на них напали (повод — характер или отнятые мобы).
- Сделано [~]: новый `AiRival.java` (отнятые мобы, шанс, предупреждение, ответ бота, `Feud`, бой обеих сторон, «сначала мобы», конец боя, голосование,
  месть / другое место / роспуск); AiCombat (смелость 0.4, `engageFeud`, следующий враг, хил < 50 %, CP WC/OL, дебафы саппорта, выжиг маны, 10 мин боя),
  AiHunt.revengeAt, AiBot (поле, `_rival.tick`), AiBotManager (смерть моба / игрока). Допущение Claude: спор не чаще раза в 10 мин на бота-решающего.
- **Проверка:** лог `PVP`: «monster … taken by … chance …», «WARNING to», «WARNED by … -> LEAVES / REFUSES», «FIGHT OVER THE PLACE», «LOST the fight - vote»,
  `COMBAT`: «ENGAGE … бьётся за место охоты», «CP … with The Honor of Pa'agrio»; общий чат — предупреждения и угрозы; ни одного бегства в таких боях.

### Core 17.11d — СБОРКА 3 [~] сделана (компилируется, не проверена; ARCHITECTURE 18z): речь по лору (квиз 17.11)
Квиз 17.11 (вечер): словарь — да (пати→отряд, лидер→глава отряда, баф→благословение / танец / песнь / напев, хил→исцеление / целитель, банки→зелья,
соски→заряды души/духа, моб→тварь, спот→угодья, кач→охота, РБ→владыка, ПК→убийца; адена, уровни, предметы, классы, WTS/WTB — как в игре);
ответы модели — тоже языком мира; смена лута — словами главе отряда; манера — по расе и роли.
Сделано [~]: новый `AiSpeech.java` — `lore()` (фразы с падежами, затем формы слов; проверено на 526 строках шаблонов: 120 изменены, ошибки согласования
исправлены), `flavor()` (25 % шаблонных строк ≥ 25 знаков — слово народа или ремесла); `AiSocial.say / whisper` — через фильтр (кроме канала TRADE),
`sayModel / whisperModel` — ответы модели без `flavor`; промпт `AiLlm.RULES_PERSON` — язык мира и манера народа и ремесла; парсеры AiBuffs понимают
«благословляй / благослови / накладывай / наложи / напев / благослов…» (боты теперь так подсказывают игроку); `AiSocial.lootRequest` — «давай лут по
очереди / по жребию / кто нашёл, со спойлом» главе-боту → тип пати меняется на месте (поле `_distributionType`, рефлексия), запоминается для следующих.
Допущения Claude: «танк»→«страж», «трейд»→«обмен», «шмот»→«снаряжение», «лут»→«добыча», «го»→«давай», «ок»→«хорошо» (кроме «жми ок»).
- **Проверка:** сборка 09 → в общем / пати / личке ботов нет «пати, баф, банки, мобы, спс»; объявления WTS/WTB как раньше; иногда «Слава Паагрио!» и т. п.;
  в своей пати с ботом-главой написать «давай лут по очереди со спойлом» → ответ главы, `PARTY loot of the party set to …` в логе.

- Вся коммуникация ботов — языком мира: «отряд» вместо «пати», «благословение» вместо «баф», манера по расе и классу, отыгрывают свою роль в мире,
  а не как игроки. Торговые объявления WTS/WTB — как есть. Шаблоны в коде (AiGroup, AiBuffs, AiSocial, AiBotManager, AiPvp, AiCombat, AiTrip…) переписать.
- Там же: игрок просит бота-лидера поменять тип лута → бот пересоздаёт пати с его типом.

### Прогон 18.11 00:05 → 01:47 — проверка Core 17.11–17.11d (разбор Claude 18.11; полный разбор — проект `claude/run_2026-11-18.md`)
Сборка 09 от 17.11 22:20 (Core 17.11–17.11d). 100 ботов Lv 23–70 (медиана 61), игрока онлайн не было. Java — 0 ошибок; модель — 421 / 421 OK (медиана 5 с, p90 9,5 с).
- Итог: медиана 61 → 64, рост у 78 из 100; убийств 4 538 (~27 / ч на бота), смертей 139 (0,82 / ч; 17.11 — 1,17), из них 19 от ботов.
  Время: бой 34 %, ходьба 24 %, стоит в пати 22 %, стоит соло 9 %, город 6 %, отдых 4 %. Квесты: выбрано 97, сдано 5, тайм-аутов 25.
- [x] 17.11: петы после рестарта (20 × «saved servitor … restored»), отдых в пати (58). 17.11b: GHP у 82 из 100, «отряд заплатил» 26. 17.11c: споры — 264 «отнят»,
  6 предупреждений → 2 ушли / 4 боя, месть, ПК отмывает карму без петли. 17.11d: речь языком мира, сленг 6 из 563 строк (все от модели). Бафы бот ↔ бот 50 DONE / 22 FAILED.
  Рынок: 434 сделки, 73 обмена. Не проверено: лут «по очереди + спойл» (в лог не пишется), тепло к игроку и смена лута словами (игрока не было).
- Найдено → Core 18.11: #115 (19 % времени, 0 сдач), #371 (10 %, 0), пати стоит 22 %, B недостижим (99 из 100 в C), Hawkeye под Snipe (~35 мин из 102 каждый),
  бафф пету по кругу (Arus 422 раза), 2 против 5 сами начинают спор и гибнут, модель повторяет чужие реплики и выдумывает места.
- Не исправлено: «моб отнят» засчитывают все боты рядом (до 9) — так по квизу 17.11 («повод — любые мобы»), оставлено; Jorion — Whirlwind (полеарм) без полеарма
  в PvP 63 отказа ядра (пауза растёт до 600 с, но сбрасывается между боями); квесты на этажах ToI — `spot d=` считается в 2D (83 при Δz 4 500).

### Core 18.11 — ремонт по прогону 18.11 (квиз 18.11: «ремонт по прогону», «B дешевле, но в 2 раза дороже C») [~] компилируется, не проверено
Модуль 53 файла собран javac 21 против GameServer.jar сборки 17.11 22:20 (классы ядра — версия 71, для проверки понижены до 65) — 0 ошибок. Харнесс `Core1811EchoTest`
(реплики Oror → Fenan из прогона) — ALL OK, 6 проверок. Изменены: AiQuest, AiGoals, AiBot, AiPet, AiReflex, AiRival, AiLlm, AiChronicle; kb: quest_plan.json, market_prices.json,
tools/kb_quest_plan.py, tools/gen_market_prices.py. Устройство — ARCHITECTURE 18za.
- [~] **Стоп-лист квестов** (`AiQuest.noteStalled / stalledToAll / stalledAt`): 3 разных бота застряли (тайм-аут шага или «всех NPC спросил») за 6 ч → квест не выбирается
  никем 24 ч, бот на этом шаге бросает сразу («этот квест сейчас никому не даётся»), без лестницы помощи; в java-лог: «quest N … got stuck at cond [..] … (fix the plan)».
- [~] **#115 и #371 убраны из плана** (`NOT_FOR_BOTS`, quest_plan.json 243 → 241): #115 — на cond 7 нужна скульптура 32021 (ссылка Sculpture-04.htm), потом другая (32077,
  Sculpture-04a.htm), в плане один разговор; #371 — мобы 20818 / 20820 / 20824 на верхних этажах Tower of Insolence (z −592 … 988), боты стояли внизу (z −5096).
- [~] **Пати не стоит** (`AiGoals.idleHunt`, `AiBot.idleTarget`): участник ASSIST у бота-лидера, который ≥ 60 с не в бою, бьёт свободного моба рядом (в 900 от себя, в 1000
  от лидера, тот же этаж ±400, уровень −12 … +3, не РБ, не чужой); не хил / баффер (`supportOnly`), не уставший (`partyTired`); у живого игрока — как было.
- [~] **Snipe (313) не авто-баф** (`AiReflex.lastingSelfBuff`) — лучник не стоит столбом.
- [~] **Бафф пету** (`AiPet.coveredOrMissed`): не кастуется, если на пете тот же AbnormalType уровнем ≥ (Shield от баффера и т. п.); не лёг — повтор через 2 мин, в лог одна строка
  «did not land».
- [~] **Спор за мобов с оценкой сил** (`AiRival.outnumbered`): их больше, чем нас, и смелость (как у предупреждённого) < 0,45 — молчит («too many of them, keeps quiet»).
- [~] **Цены B = 2× C** (`gen_market_prices.py` K: B 0,8 как у C; было 3 / 5 / 5): Damascus 10,5кк (было 39,3), Doom Plate 3,8кк (23,6), BW Breastplate 2,6кк (16,1),
  перчатки Avadon / Zubei 1,5кк (9,6), BO Necklace 1кк (6,2); C, A, S — без изменений; изменилось 692 из 2 214 цен. Висящие лоты B — по старой цене до перевыставления.
- [~] **Эхо и выдуманные места** (`AiLlm`): ответ, совпадающий со своей ИЛИ чужой репликой (транскрипт + строка, на которую отвечает), — второй запрос «не повторяй, ответь своими
  словами»; снова эхо — бот молчит (в лог «ECHO again … nothing said»); то же у первой фразы разговора (opener). В промпт — «Земли Адена (других мест нет): …» из world_lore.json
  `places` и правило «не повторяй и не пересказывай чужую реплику».
- **Проверка:** сборка 09 → 1–2 ч. В debug.log: нет «CHOSE quest #115 / #371»; «STALLED for 3 bots» / «got stuck at cond» в java-логе — по каким квестам (чинить план);
  «ASSIST IDLE HUNT» и доля «стоит в пати» < 10 %; у Hawkeye нет Snipe в «auto buffs» и STUCK по ним — единицы; «buff: … did not land» вместо сотен «buff: Servitor …»;
  «keeps quiet» при меньшинстве; «ECHO of another's line» / «ECHO again» вместо одинаковых реплик; Рынок — лоты B по 1–10кк, у ботов 55+ появляется B.

### Спеки пользователя на следующие сборки (квиз 18.11, дословно по смыслу)
**Живые разговоры (сборка после Core 18.11).** «Попробуй сделать живее разговоры… Эхо убрать 100 %. Неужели такая модель не может выполнять роль простого чат-бота? Научи её
общаться с игроком, отыгрывая ролеплей за конкретного персонажа. Должен быть объёмный лор мира и у каждого персонажа своя биография с родословной, хотя бы на несколько страниц,
своя цель в жизни, мечта и прочее, что добавляет характера. Пусть помнят и записывают каждого, с кем общались и о чём, и при следующей встрече узнают, спрашивают, как дела,
о себе пару новых фактов рассказывают (исходя из характера и лора). Лор Линейки можно прям текстом книги давать модели отсылками.»
Заметка Claude: лор уже есть (kb/world_lore.json 20 КБ — канон Claude по справке клиента; kb/lore.json 1,4 МБ — тексты справки клиента); память отношений — memory/<бот>.json
(`relations[].talk / notes`), биографии — `bio / legend / chapters / heritage`. Не хватает: длинной биографии по главам (детство, семья, учитель, первая потеря, мечта, страх,
тайна), «что я узнал о собеседнике» по встречам, поиска по лору под тему реплики (как KB), и коротких фактов «о себе» для новой встречи. Книгу целиком в модель не копировать
(чужой текст) — опорные статьи справки клиента и свой пересказ.

**Кланы и войны кланов (сборка после речи).** «Игрок тоже может создать свой клан или вступить в клан к ботам. 20–30 % ботов остаются вне клана — их по итогу будет убеждать
вступить к себе игрок; вступать или нет — веса по расе, характеру и т. д.; ботов можно подкупить чем-то, чтобы вступили. Переманивать из клана в клан — боты сами переманивают
друг друга за деньги, шмотки, ресурсы, помощь. Малая часть охотится на тех, кто без клана или в клан-варе, — нападает, чтобы замучить, и обещает перестать, если тот выйдет из
клана или перейдёт в их клан; боты борются, не сдаются, кто-то переметнётся, а кто-то до конца верен, и от них со временем отстают. Клан-яйца пытаются мутить и клан-скиллы.
Делятся с соклановцами охотней (вещи, адена), скидываются в клан-сундук полезным, понемногу копят на клан-холл, записываются и участвуют в осадах — и в атаке, и в защите.
Клан-лидеры правильно отыгрывают роль и правильно действуют на осадах.»
Открытый вопрос Claude к пользователю: «клан-яйца» — что именно (очки репутации клана с РБ по квестам 508–510, Clan Hall с боссом-«яйцом» или другое).

### Core 18.11b — живые разговоры (квизы 18.11: «я пишу основу», «отдельный режим», «как живой игрок, дели на сообщения», «встреча: узнаёт,
### вспоминает, о себе — 5 %», «вспоминают по кускам», «часть — родня», «тайна — близким», «цель — перевес», «каждому новому — красивая и не одинаковая»,
### «приветствие по характеру», «боты меж собой — тоже», «досье — только админу во вкладке Alt+B», «досье — правда») [~] компилируется, не проверено
Модуль 54 файла собран javac 21 против GameServer.jar 17.11 22:20 — 0 ошибок. Харнессы: `Core1811TalkTest` — ALL OK (34 проверки: 5 досье из настоящей
библиотеки, без остатков разметки, забытое по уровню, возврат памяти, сдвиг черт ≤ 0,1, темы кириллицей и латиницей, тайна чужому не идёт, просьба ≠ беседа,
деление на сообщения ≤ 105, предания о богах находятся, на болтовню — нет); `Core1811EchoTest` — ALL OK; `Core1811UniqTest` — 100 досье: 100 разных, 12 пар родни.
Новое: `AiDossier.java`, `kb\bio_library.json` (426 кусков, 81 КБ; источник — `kb\tools\bio_lib_races.py`, `bio_lib_common.py`, сборщик `gen_bio_library.py`).
Изменены: AiPersona, AiBot, AiCareer, AiLife, AiLlm, AiSocial, AiLore, AiPanel, AiBotManager. Устройство — ARCHITECTURE 18zb.
- [~] **Досье** (`AiDossier`): при первом входе бота (и у всех нынешних — при первом входе после сборки) из библиотеки Claude собирается прошлое на 2–3 страницы:
  родина, отец, мать, старшие, братья/сёстры, привычки, вкусы, взгляд на народы, цель, мечта, детство, наставник (по призванию), вера, друг юности, потеря,
  страх, тайна. Куски — самые редкие среди всех сохранённых ботов (счёт по `memory\*.json` при старте). Предки прошлого поколения встают на свои места
  («мать», «отец», «дед», «старшая сестра»…). Имена — только в именительном падеже, места — готовыми формами («в Гиране»), пол — разметкой.
- [~] **Память по кускам**: родина, семья, привычки, вкусы, взгляды, цель, мечта — сразу; детство 10, наставник 20, вера 25, друг юности 35, потеря 45, страх 55,
  тайна 70 ур.; раньше — с шансом при смерти 15 %, профессии 35 %. Вспомнил — воспоминание «вспомнил(а) из прошлого…», строка летописи, 48 ч «свежее».
  Нынешние боты выше порога вспоминают молча (без объявлений).
- [~] **Родня**: 12 % новых досье связывают бота с живым ботом его народа (брат/сестра/двоюродные) — оба досье и отношения (симпатия и доверие +70, заметка «родная кровь»).
- [~] **Цель — перевес**: сдвиг черт характера до 0,1 (`AiPersona.traits()`), склонность — в окне Alt+B; в стратегию идёт через черты и персону.
- [~] **Режим беседы** (`AiLlm.converse`): реплика без слов просьбы (`looksLikeRequest`: купи, иди, баф, хил, квест, где купить… и то же латиницей) идёт в свой
  промпт без инструментов: мир, правила беседы (`RULES_TALK`), персона с досье, «Вспоминается к разговору» (кусок прошлого по теме вопроса; не вспомнил —
  «не помню»; тайна — только при доверии ≥ 60), встреча после 2 ч (узнать, назвать, вспомнить прошлую встречу; 5 % — рассказать новое о себе или похвастаться /
  пожаловаться), предания из «Истории мира Lineage 2» клиента по теме (боги, Гиганты, Элмореден, Баюм…). Ответ JSON: addressed, request (true — отвечает агент),
  feeling, say (до 460 знаков), learned (что собеседник сказал о себе → память), topic. Эхо своей / чужой реплики — переспрос, потом молчит.
- [~] **Память о собеседнике** (`AiPersona.Relation`): факты с его слов (до 12), что из прошлого уже рассказано (не повторяется), прошлая встреча (когда, где, о чём).
- [~] **Сообщения по 105 знаков** (`AiSocial.parts`): длинная реплика — несколько сообщений (по предложению / запятой / пробелу, до 5), пауза 1,5–4 с, как набор.
- [~] **Приветствие первым** (`AiBotManager.greetTick`, каждые 5 с): живой игрок в 600 от бота, который с ним говорил и не видел 2 ч — шанс по характеру
  (друзья, родня, общительные — чаще; враги — колкость / угроза без драки), раз в 2 ч на пару, один бот на игрока в минуту; ответ игрока идёт этому боту.
- [~] **Боты между собой** (`openerSeed`): начало беседы — свой кусок прошлого (35 %), вопрос о прошлом другого (25 %), похвальба / жалоба (20 %), свободно (20 %);
  родня говорит как родня; ответы — тем же режимом беседы.
- [~] **Вкладка Biography** в Alt+B (только ГМ): все части прошлого (жёлтым — свежее, серым — ещё не вспомнил, с уровнем), склонность цели, что бот знает о ГМе
  и что ему рассказал. Игроки досье не видят.
- [~] Старые био от 8B в разговор не идут, если есть досье («досье — правда»); новый бот получает био от 8B уже по досье (без новой родни и мест).
- **Проверка:** сборка 09 → вход: в java-логе «AiDossier: library loaded, N saved dossier(s)», у каждого бота «dossier assembled (home …)», пары «are kin».
  Игроком: 1) Alt+B → бот → Biography; 2) «привет, откуда ты?», «кто твой отец?», «есть тайна?», «расскажи о себе», «во что веришь?», «что знаешь о Гигантах?» —
  в debug.log `TALK mode: topic …`, ответы по досье, длинные — несколькими сообщениями; 3) скажи о себе («я из Глудио, ищу Damascus») — в Biography «Knows about you»;
  4) отойди на 2 ч+ и подойди — `GREET roll`; 5) боты рядом — `AMBIENT talk` с вопросами о прошлом. Искать в логе: `TALK`, `LEARNED`, `RECALLED`, `GREET`, `ECHO`.

### Core 18.11c — кланы, альянсы, вары, РБ-походы, холлы, осады, PvP-таблица (квизы 18.11, 10 раундов) [~] компилируется, не проверено
Модуль 67 файлов собран javac 21 против GameServer.jar 17.11 — 0 ошибок (280 классов). `ClanTest` (имена, девизы, герб) — ALL OK. Устройство — ARCHITECTURE 18zc,
спека — `docs/clans_spec_2026-11-18.md`. Новые: AiClan, AiClanCore, AiClanLife, AiClanTalk, AiClanRecruit, AiClanWar, AiClanDuty, AiClanNames, AiCrest, AiRaid,
AiSiege, AiClanHall, AiClanBoard. Изменены: AiBot, AiBotManager, AiSocial, AiPersona, AiPanel, AiBazaarBoard, AiCombat, AiPvp, AiTrip, AiBuffs, AiShots, AiLife.
`setup\10_server_rules.ps1` шаги 10 (Feature.ini / Player.ini) и 11 (эпики 80 ур.); оверлей квестов 508 / 509 / 510 — репутация ×5.
- [~] **Рост кланов**: основатели по лидерству, 4–6 кланов, имя по нраву и народу (англ.), девиз, герб 16×16 (DXT1, `life.ini ClanCrests`), крик и объявление.
- [~] **Вступление / выход** без штрафов; выбор клана — нрав, глава, друзья / родня / враги, народ, сила и богатство; живой зовёт бота — вес + разговор + 10 % испытание.
- [~] **Казна и цель**: взнос 5–20 % дохода, вступительный в молодой клан; глава копит на цель (уровень, клан-скилл, зелья Бишопам, фонд шмота, вар, холл,
  наёмники) и идёт в город: склад клана → бот-шоп (яйца / Blood Mark / Manifesto / Seal 500к) → мастер (уровень, скиллы).
- [~] **Шмот в клане**: лишнее — в склад (подарком / «поносить»), лучшее — себе, вернуть, займы адены; скидки сокланам / союзникам, бафы бот↔бот бесплатно.
- [~] **Офицеры, голоса, переворот / раскол**; титулы (Leader, Officer, Treasurer, War Veteran, Avenger, Raider, Lord, Siege Hero…).
- [~] **Клан-чат** живой (модель 4B / шаблон), команды живого главы: отчёт, рб, сбор, вар, мир, осада, офицер, кик.
- [~] **Вербовка, подкуп, давление** (жестокие), сопротивление, зов клана, отряды мести; боты прочнее (смелость +).
- [~] **Вары**: обиды → голос → вар; бой с врагом, счёт, охотники; переговоры на площади Гирана в общем чате с условиями; альянсы ≤ 2, разрыв, переманивание.
- [~] **РБ-походы**: пачка 7–9 по ролям, свитки воскрешения, сбор, бафы, бой по ролям (танк, хилы, Destroyer, зелья маны Бишопа), квесты 508/509 ×5, добыча в склад клана.
- [~] **Холлы**: ставки на аукционе из склада клана, функции. **Осады**: каждый день один замок 20:00, регистрация, защита своего, стража под атакующих,
  артефакт, налоги, наёмники; репутация 5000 / 25 000.
- [~] **Доска**: `_bbsclans` (PvP, PK, кланы, замки), кнопка на Рынке; ГМу — вкладка Clans (клан, казна, журнал, кнопки «осада через 30 мин», «мир», «распустить»).
- **Не сделано / допущения**: боты не ходят в холл за бафами / ТП; цена наёмника — 50 000 (не проверено); формат герба на клиенте — не проверено (если герб
  ломает клиент — `ClanCrests=false`); живым сокланам бафы ×0,3 (не бесплатно); нет командного канала и флага штаба; «дрейн» Destroyer — приблизительно;
  тактика РБ общая + первыми хилы / Нянь; квесты 508/509 для кланов ботов эмулируются при убийстве РБ.
- **Проверка:** `setup\10_server_rules.ps1` (шаги 10–11) → `setup\09_build_bots.bat` → старт. В java-логе: `AiClan: N clan(s) known`, `AiClanCore: … founded the clan`,
  `… is now level`, `… learned`, `AiSiege: <замок> - N attackers`, и весь журнал кланов строками `AiClan [<клан>]: …` (вступил, взнос, цель, рейд, вар,
  переговоры, альянс, осада, холл); в debug.log бота — `CLAN` (просьба о вступлении, приглашение, переманивание, долг DUTY). Игроком: Alt+B → «Clans / PvP» (`_bbsclans`); ГМом — вкладка Clans, кнопка «Siege in 30m»;
  позвать бота в клан (Invite), попроситься в клан бота (шёпот главе), клан-чат с ботами, `/clanwarstart` против клана ботов → переговоры в общем чате.

### Core 18.11d — РБ пачками, допуск по грейду, CC, помощь и жребий, эпики всеми кланами, варовцы, холл, наёмники, штаб, гербы (квиз 18.11 №2) [~] компилируется, не проверено
Модуль 67 файлов собран javac 21 против GameServer.jar 17.11 — 0 ошибок. `CrestTest2` — ALL OK (5 раскладок клиента угаданы по тест-BMP: сверху, по центру, снизу,
вверх ногами, с повтором краёв; герб клана 256 байт, альянса 192; 18 подписей из 18 разные). Устройство — ARCHITECTURE 18zd, спека — раздел «Квиз 18.11 №2».
- [~] **Допуск по грейду**: полный сет + бижа; РБ 40+ C, 52+ B, 62+ A; хилы / бафферы на грейд ниже. Нет допуска — глава говорит, какого грейда не хватает.
- [~] **Пачки и CC**: 1 / 2 / до 4 пачек; канал от главы с Clan Imperium или Strategy Guide (бот-шоп), чат канала.
- [~] **Помощь**: союзники, друзья / родня из кланов не в варе, боты без клана (крик), живые игроки (шёпот, «иду»); дроп — поровну по жребию, отдают всегда.
- [~] **Эпики всеми кланами**: зов, решения глав, перемирие, общий канал, дроп без защиты, 3 мин драки за дроп.
- [~] **Варовцы**: ~1 из 4 рейдов; узнают сами или по слухам; бьют хилов / сбивают агро / крадут в конце / бьют после; рейд отбивается и зовёт своих, 2× — отход.
- [~] **Тактики**: умения РБ (снятие бафов, отражение, контроль, яд, ауры, сжигание маны) + 4 эпика по скриптам + 11 РБ квестов — строка тактики главы.
- [~] **Холл**: бафы управляющего, телепорт холла, сбор перед рейдом / осадой / переговорами; поддержка 4 / 6 и телепорт 2 у богатых.
- [~] **Наёмники как в игре**: билеты у Mercenary Manager по ценам buylist, раскладка у ворот и артефакта, только в период печатей.
- [~] **Штаб**: Build Headquarters у лагеря; Gemstone C — бот-шоп бесплатно, не продаются, ≥ 500 у главы.
- [~] **Бафы живым сокланам — бесплатно.**
- [~] **Гербы**: по нраву и народу, разные, корона лорда, новый при новом главе; герб альянса; формат — с клиента (тест-BMP).
- **Не сделано / допущения**: эпики (80 ур.) требуют A — до A-грейда их не будет; доля дропа — только вещи (адену делит пати ядра); Закен «днём» — по игровым
  часам; реплики помощников и варовцев — шаблоны (не модель); наёмников без периода печатей не купить (как в игре).
- **Проверка:** setup 10 → сборка 09 → старт. **Эталон герба (один раз):** персонажем-ГМом создай клан у Village Master → `//aibot clanlevel 3` → Alt+N → герб →
  `tools\crest_test\crest_test.bmp` (если есть альянс — `ally_test.bmp` как герб альянса) → `//aibot crestref`. В java-логе `AiCrest: learned … строки картинки по
  тест-BMP: …`, через 5 мин у кланов ботов `AiClan [<клан>]: новый герб клана`. После этого свой герб можно сменить на любой.
  В java-логе: `AiClan [<клан>]: рейд на … N пачк…, помогают: …`, `без командного канала`, `жребий по дропу`, `вылазка на рейд …`, `на рейд … напали варовцы`,
  `зовём все кланы на …`, `идём на … вместе со всеми`, `куплены билеты наёмников`, `наёмники расставлены`, `поставили штаб`, `глава идёт за припасами`.
  ГМу — Alt+B → Clans: внизу «Raids now» (пачки, помощники, вылазки, эпики). Игроком: дождаться шёпота «… есть место в пачке», ответить «иду».

### Core 18.11e — РБ по уровневым группам, тише торговый чат, гербы с основания, SoE по ситуации, пулл к отдыхающим, окно Alt+B в сборке, отладка осады (квиз 18.11 вечер) [~] компилируется, не проверено
Модуль 69 файлов (новые `AiPull`, `AiSiegeDebug`) собран javac 21 против GameServer.jar 17.11 — 0 ошибок. Устройство — ARCHITECTURE 18ze.
- [~] **РБ по уровневым группам** (прогон 18.11: при разбросе уровней в клане > ~9 окно выбора РБ было пустым — рейдов не было): желающие делятся на окна по 8
  уровней (окно не внутри другого, от 3 человек); РБ подбирается под группу, группы по очереди (прошлая группа — в конец), больше людей — раньше.
- [~] **Торговый чат** (прогон 18.11: «очень много спама»): каждый бот не чаще раза в 15 мин пишет одну строку WTS (или WTT) — только самый дорогой свой лот
  Рынка, и не чаще раза в 15 мин одну строку WTB — только самое нужное (предмет цели, затем чего цели не хватает больше всего по цене); плюс общий слот чата
  (одна строка в 15 с на сервер). «Куплю бафы» и так реже раза в 5 мин (раз в 30–50 мин, 25 %); объявления лавок Гирана не пишутся (шаги лавок выключены с 15.11e).
- [~] **Гербы с основания**: герб клана бота — с 0 уровня клана (у игрока по-прежнему с 3); герб альянса — как только есть альянс (альянс — с 5 уровня, правило игры).
- [~] **SoE / unstuck по ситуации**: читает «от смерти» (паника, вода, HP < 35 %) — удары не сбивают, дочитывает и улетает; иначе, если бот решил драться
  (игрок напал и бот отбивается, или монстр бьёт) — чтение сброшено (клиент видит отмену каста), телепорта нет, после боя бот решает заново; трус не дерётся —
  дочитывает (свиток — его способ уйти).
- [~] **Пулл к отдыхающим**: пати под ботом-лидером, кто-то сидит (HP / MP) — бодрые бойцы и маги (HP > 70 %, MP > 50 %, не хил / баффер, лидер тоже) берут моба
  до 800 от лагеря, на 1–2 (по агрессии), ведут к лагерю до 300 и бьют там; сидит хил или единственный баффер — по одному, без агрессивных рядом, ниже 50 % HP
  новых не тянут. Лидер не сидит в ожидании, если сам бодр. Пати живого игрока — как было (своих боёв нет).
- [~] **Окно Alt+B**: прогон 18.11 — `client\system\interface.xdat` снова оригинальный (646×530, байт в байт как бэкап), а панель 950 px; сборка 09 теперь
  шагом 9 проверяет окно и сама запускает `13_board_window.ps1` (игра должна быть закрыта, иначе предупреждение в логе 09).
- [~] **Отладка осады** (ГМ, Alt+B → Siege): замки (владелец, дата, стороны) → замок: Sides/Owner (любой клан ботов или свой — Attack / Defend / Remove / Owner /
  Lv 5), Owner NPC, Start 10m / 20m / 30m (через 1 мин, регистрация закрыта, долг осады сразу, при старте боты ставятся на места: атака — лагерь у внешних ворот,
  защита — у артефакта), End now, Bots to places, лог (события сразу: начало, конец, ворота, флаги, смена владельца; срез каждые 30 с: стороны по местам,
  ворота %, стража, башни, кто читает печать) — на странице и в `log\aibots\siege_<замок>.log` (обычные осады тоже, срез раз в минуту). В отладочной осаде
  на долг идут с 20 ур. (в обычной — с 40), ротация AiSiege и голосования кланов не трогают замок до конца прогона; смена владельца ГМом — без репутации и анонса.
- **Не сделано / допущения**: срезы и конец отладочной осады — с шагом тика кланов (30 с); клан с замком не может записаться на чужую осаду (правило ядра —
  сперва Owner NPC на его замке); у NPC-замка нет защитников-кланов (только стража); Seal of Ruler — у главы клана 4+ уровня (кнопка Lv 5).
- **Проверка:** игру закрыть → `setup\09_build_bots.bat` (в логе 09 «== 9. Client Alt+B window» → «OK» или «setup 13 makes it wide») → старт → Alt+B: панель
  широкая. В java-логе / debug.log ботов: `AiClan [<клан>]: рейд на …` у кланов с разными уровнями; `PULL start: …` (debug.log), строка STATE «тянет мобов
  к отдыхающим»; `TELEPORT … BROKEN` (сбитый SoE / unstuck); в чате — не больше одной WTS и одной WTB от бота за 15 мин; у кланов ботов — гербы через ~5 мин.
  Осада: Alt+B → Siege → замок → Sides/Owner → (вариант 1, против NPC) Owner NPC, 1–2 клана Attack (Lv 5 их главам) → Start 10m; (вариант 2, клан на клан)
  Owner = клан A, клан B — Attack, свой клан — Attack или Defend → Start 20m → смотреть лог на странице (Refresh).

### Core 19.11 — бой v2: скиллы класса по назначению, без «нубских», дистанция и кайт, рывки, удар в спину, пет главный, фокус пати и защита хила, ожидание реса, свитки и заряды перед осадой / РБ (квиз 19.11) [~] компилируется, не проверено
Модуль 72 файла (новые `AiTactics`, `AiTacticsFight`, `AiRevive`) собран javac 21 против GameServer.jar 17.11 — 0 ошибок; `kb\class_combat.json` (89 классов)
читается тестом (`AiTactics: 89 class combat profile(s) loaded`). Устройство — ARCHITECTURE 18zf. Таблица «класс → что использует» — `docs\class_combat_table.md`.
- [~] **Скиллы класса по назначению** (пользователь: «маги бьют низкоуровневой магией, большинство классов использует не все скиллы»): `kb\class_combat.json` —
  для каждого из 89 классов роль и списки id: в упор (Aura Flare / Aura Flash), атаки, замедление, стан, корни, ослабление (Surrender…), вортексы, ДоТ, страх,
  сон, молчание, паралич, снятие бафов, АоЕ, удар в спину, обманный (Bluff), агро, бурст, рывок (Dash / Sprint), заряды, тогглы боя, пет, «не использует».
  Сделан скриптом `kb\tools\gen_class_combat.py` из датапака, правится руками без сборки (`//aibot reload`). Плюс правило силы в игре: урон-скилл слабее 45 %
  (магия) / 30 % (физика) самого сильного своего вида на текущих уровнях бота — не в автоплее и не в бою; скилл из «не использует» отбрасывается, только
  когда у бота уже есть сильнее (свежий 2-й проф без новых нюков бьёт старыми). Ротация автоплея — только сильные (заряды первыми).
- [~] **Дистанция и кайт (PvP и PvE)**: маги, лучники, хилы, бафферы, саммонеры держат дистанцию — враг в упор → быстрый ближний скилл «истерично»
  (Aura Flare / Aura Flash), ближник бежит → замедлить / корни / стан (Frost Bolt, Slow, Surrender…), слишком близко → шаг назад по геодате в сторону своих бойцов
  (лучник между выстрелами 1,6 с, маг 2,5 с), раненый / лучник — Dash; не отойти — Fear (маг). В охоте (автоплей): моб на маге — ближний скилл, замедление на
  200–650, шаг назад; хил / баффер пати отходит от чужой свалки.
- [~] **Ближники**: рывок (Dash / Sprint) при > 400, замедление / стан с дальности, погоня не дольше 10 с — потом ближний враг или конец боя.
  **Даггеры**: Backstab со спины (обходят цель, которая бьёт другого), Bluff, удары спереди; в охоте — со спины моба, которого держат другие.
  **Заряды** (Sonic Focus / Focused Force) — копят до 2.
- [~] **Пет главный** (саммонеры, некр, голем Варсмита — PvE и PvP): пет натравлен на врага каждые 4 с и бьёт своими скиллами; саммонер сам только дебафит
  («пет бьёт»), свои атаки — пока пет мёртв; автоатака саммонера с петом выключена, скиллы пета — в ротации автоплея. Бафы пету — по виду: физический пет —
  бафы воина (Might, Haste, Focus, DW, Guidance, Vampiric…), магический (есть атакующий магический скилл — напр. Единорог бьёт водой) — бафы мага (Acumen, Empower, Concentration,
  Clarity…). Некр включает Transfer Pain в бою и выключает после.
- [~] **Фокус пати** (PvP группой: пати, осада, РБ, война): урон-классы пати бьют одну цель 4 с — хил → маг → лучник / даггер → баффер → воин → танк, при равенстве
  — меньше HP %; танки и воины снимают тех, кто бьёт хила своей пати.
- [~] **Ожидание реса**: бот умер, рядом союзник пати / клана с Resurrection или свитком (или идёт РБ / осада) → лежит до 3 мин (не в город за 4 с, как раньше;
  `OfflinePlayLogoutOnDeath` ботам выключен кодом — раньше мёртвый бот выходил через 10 с); рес принимает сам; на осаде через 30 с — у флага (атака) / в замке
  (защита). Союзники воскрешают вне боя (хил — и в бою): скилл или свиток (Blessed первым), подходят на 400.
- [~] **Свитки и заряды перед осадой / РБ**: перед РБ и за > 10 мин до осады у каждого 25 свитков воскрешения (минимум 20): покупает в магазине (737, 2400);
  нет денег — сокланы скидываются свитками или аденой; заряды своего грейда добираются до 10 000 бесплатно (ГМ-шоп). В обычных походах с 20 ур. — 5 свитков.
  Заряды игроку бот продаёт дорого: цена NPC × (3 + 1,5 × жадность) (было × 1–1,3).
- ГМ: `//aibot tactics <бот>` (или цель) — роль и скиллы по спискам, «(слабый - нет)» у отброшенных.
- **Не сделано / допущения / не проверено**: сонги и денсы на пета — через пати-цель ядра (не проверено, попадают ли на пета); шаг кайта может прервать каст
  автоплея (кайт идёт между кастами); Transfer Pain в PvE включается при `isInCombat`; профиль класса без своей записи — роли AiGroup и правило силы; голем
  Варсмита — пет по `getSummon()` (не проверено на этом ядре); списки сгенерированы автоматически — правки пользователя по таблице.
- **Проверка:** сборка 09 → старт. В java-логе `AiTactics: 89 class combat profile(s) loaded`. ГМом `//aibot tactics <маг 60+>` — нет Wind Strike / Vampiric Touch
  в рабочих. Игроком напасть на мага-бота 40+: отходит, бьёт Aura Flare в упор, кидает Frost Bolt / Slow / Surrender; на лучника — отбегает и стреляет; даггер
  заходит со спины. Саммонер (кот / конь) в PvP: пет бьёт, хозяин дебафит. Пати ботов против игрока с хилом: бьют хила. Убить бота рядом с его пати с хилом —
  лежит («лежит и ждёт воскрешения»), через ~5–30 с его ресают. В debug.log бота строки `TACTICS в упор - …`, `держит дистанцию - …`, `удар в спину - …`,
  `TACTICS switch: фокус пати: …`; события «воскрешает …», «перед осадой покупает свитки воскрешения …», «… пополнил заряды до 10000».

### Core 20.11 — нагрузка ЛЛМ: хроника без вечного круга, драка = одно событие, стратегия по событию, потоки и кэш моделей (квиз 20.11) [~] компилируется, не проверено
Модуль 82 файла (правки `AiLife`, `AiChronicle`, `AiCareer`, `AiCombat`, `AiClanWar`) — javac 21 против GameServer.jar 19.11, 0 ошибок; склейка драк и
названия глав проверены тестом (5 смертей у Rune → одно событие веса 4). Плюс `llm\run_4b.bat`, `llm\run_8b.bat`, `llm\start_llm.bat`, `data\aibots\life.ini`.
Устройство — ARCHITECTURE 18zi.
- Повод (замер 20.11 ~10:00): ЦП 100 %. 8B читала промпт главы (~3,9 тыс. токенов) со скоростью 7,65 ток/с — 8,5 мин только чтение; все 6 попыток глав
  в debug.log — `CHRONICLE chapter (20 events) -> NO ANSWER in 600001 ms`, сразу новая попытка; в очереди 56 из 60 событий — «X пала от руки Y» клановой
  драки у Rune; последние 12 глав — «Имя, что зовёт, и имя, что зовётся: I…XII» (модель копировала прошлую главу из промпта), их строчки шли в биографии
  и в речь ботов. Разбор смертей (`AiCoach`) пропускался — «model analysis not queued (background busy)». 4B: 1600 ток/с чтение, 32–44 ток/с ответ на GPU,
  ~9 ГБ ОЗУ — кэш промптов llama.cpp (по умолчанию 8 ГБ). Бой, хил, бафы, пати, РБ, осады модель не вызывают (проверено по коду) — потоки им не мешают.
- [~] **Драка = одно событие** (`AiChronicle.noteDeath / noteAttack`): смерти и свежие нападения в одном месте копятся; 3 мин тишины (или 20 мин боя) —
  одно событие «бой у Rune Town: кланы A и B; пали 5 (…); больше всех сразил X (3)», вес 3 / 4 / 5 по числу павших; одна смерть / одно нападение — как раньше.
  Смерть бота от бота — одно событие (сообщает жертва). ПК — отдельное событие. Счёт вара — одно событие на войну (`noteLatest`).
- [~] **Глава** не чаще `ChronicleMinutes` (30) после прошлой главы **или попытки** (вес ≥ 8; с любым событием — через 60 мин). В промпте: 12 самых
  весомых событий (было 20), о героях — 6 по 140 знаков (было все по 220), прошлая глава — название и 240 знаков, «не повторяй названия» 5 последних,
  статичная часть (бард, канон, повороты нитей) первой — llama.cpp берёт её из кэша. Ответ короче (текст ≤ 1000, герои ≤ 6, нити ≤ 2). Глава без имени
  ни одного героя или копия прошлой — не сохраняется (события ждут); повтор названия — «Хроника Пробуждённых, глава N».
- [~] **Стратегия** (`AiCareer`): раз в `StrategyMinutes` = 120 (было 40); по событию не раньше 15 мин после прошлой (было 2): смерть от игрока, 2-я смерть
  от мобов за час, профессия, уровни 20 / 40 / 52 / 56 / 61 / 76 / каждые 10, новый клан, новый грейд оружия; убийство в драке — нет, ПК — да. После рестарта
  бот с сохранённой стратегией получает первую в случайный момент первого часа (не 100 сразу).
- [~] **Модели**: 4B `-t 2 --cache-ram 2048` (было `-t 6`, кэш 8 ГБ), обычный приоритет; 8B `-t 3 --prio -1` (было 4, обычный). Файлы-переопределения
  `llm\threads_4b.txt`, `llm\threads_8b.txt`. `life.ini`: `LifeTimeoutSeconds = 1200` (было 600; потолок 1800), `StrategyMinutes = 120`.
- **Не сделано / допущения**: скорость 8B на 3 потоках с приоритетом «ниже среднего» не мерялась — если глава всё равно не успевает за 1200 с, в логе
  будет NO ANSWER (тогда `llm\threads_8b.txt` = 4); 8B на GPU не рассматривалась — VRAM 4 ГБ занята 4B; старые «Имя, что зовёт…» строчки в биографиях
  вытеснятся новыми сами.
- **Проверка:** закрыть окна моделей → `setup\09_build_bots.bat` → `start_server.bat` (поднимет модели с новыми ключами). Окно 4B: «2 CPU threads, prompt
  cache 2 GB»; окно 8B: «3 threads, below-normal priority»; в Диспетчере задач у 8B приоритет «Ниже среднего», ОЗУ 4B ~3–4 ГБ. Java-лог: `strategy every
  120 min, chapter at weight 8, not sooner than 30 min after the last one`. Через 30–60 мин: `AiChronicle: chapter N «…»` с новым названием (не «Имя, что
  зовёт»), `//aibot chronicle 1` — в тексте имена героев; в debug.log `CHRONICLE chapter (… events) -> answer in …` (не NO ANSWER), `DEATH ANALYSIS ->
  answer`; при драке — `brawl at Rune Town: … fell to …`, после неё одно событие `бой у …`. В llm_4b.log запросов `STRATEGY` в первый час — ~100 растянуто,
  потом ~50 в час. ЦП в покое сервера — заметно ниже 100 %.

### Core 19.11c — бой по гайдам: шанс по формуле ядра, транс, хил к своим, кайт v2, фокус, отступление, адды, CP-банки, осада (квиз 19.11) [~] компилируется, не проверено
Справочник — проект `claude/combat_guides_2026-11-19.md` + `claude/combat_stages_2026-11-19.md`. Модуль 82 файла (новые `AiTacticsOdds`, `AiTacticsPlan`,
`AiTacticsKite`, `AiTacticsSupport`; правки `AiTactics`, `AiTacticsFight`, `AiCombat`, `AiSiege`, `AiBrain`) — javac 21 против GameServer.jar 19.11 11:41, 0 ошибок.
`kb\class_tactics.json` — 89 классов, 108 скиллов (`kb\tools\gen_class_tactics.py`). Устройство — ARCHITECTURE 18zh.
- Повод — бой Admin (даггер 78) с Oros (Бишоп 73) и Lorek (ЕЕ 75) 19.11 10:48–10:53: Curse: Weakness (маг. ур. 14), Curse: Poison (7), Dryad Root (35) —
  шанс 0 %; Vitalize / Greater Group Heal вместо быстрого хила; Benediction при полной МП (ядро отказывает).
- [~] Шанс: дебаф < 5 % — не кидается; контроль 1–3 попытки за бой по шансу; нюк с промахом > 30 % — нет; скиллы с маг. уровнем ниже уровня бота на 14+ —
  не используются (и в автоплее). Транс — только игрок / пет / NPC осады. Спящую цель не бьют: другая цель или дебаф без урона.
- [~] Хил: быстрый хил плана себе / союзнику; прижатого союзника (2+ врага, защитник, лидер на печати) — до 85 %; под милишником — за спину бойца;
  в групповом бою — за группой; один и враг сильнее — SoE / бег; контроль плана (Trance / Mana Burn / Erase / Root / Wind Shackle по классу).
- [~] Кайт: держит дистанцию за дальностью врага, уходит от тех, кто медленнее, Dash от равного / быстрого милишника, иначе бой на месте; ближние —
  укрытие от быстрого лучника / мага (геодата). Даггер: Trick / Switch / Veil / Bluff, потом спина.
- [~] Фокус: Бишоп → хилы → Овер → урон → бафферы → воины → танки; поднятый ресом Бишоп — сразу. Отступление: сила сторон + смелость; упрямые не уходят.
- [~] Овер ныряет в толпу с печатями (9 с, потом к своим), хилы держат прижатого. Адды в PvE — сон / корни. CP-банки ботам (5592) в ГМ-шопе, пьют в PvP.
- [~] Осада: прикрытие лидера на печати, хилы у него; башни — даггеры / лучники / воины; защита — читающий печать, флаги, осадные саммоны, лидеры.
- **Проверка:** сборка 09 → старт. Java-лог: `AiTacticsPlan: 89 class plan(s) loaded.` Игроком 75+ напасть на Бишопа / ЕЕ 70+ рядом с его пати: в debug.log
  бота нет Curse: Weakness / Curse: Poison / Dryad Root (у Бишопа и ЕЕ), есть `TACTICS прячется за …`, `лечит себя - Greater Battle Heal`, `связка (dagger) -
  Trance`, на 30 % — Celestial Shield. Один на один без своих — `читает SoE - один против сильного`. Попасть в Транс бота: другие боты не бьют спящего
  (`… спит - бьёт …` / `цель спит - дебаф без урона`). Маг / лучник против игрока-милишника: `кайт: держит …`, `рывок прочь от …`. Ближний бот против
  игрока-лучника, который кайтит: `прячется от … за укрытие`. Пати ботов против пати: `фокус пати: <Бишоп>`; Овер `врывается в толпу … с печатями`.
  CP-банки: в поездке `Greater CP Potion x200 (GM shop, free)`, в бою `CP potion …`. Охота мага / хила: `адд <моб> - Sleep`. Осада — Alt+B → Siege.

### Core 19.11b — Семь Печатей, НПЦ-гиды в некрополи / катакомбы, Mammon в Гиране, Ancient Adena, Фестиваль Тьмы, манор (квиз 19.11) [~] компилируется, не проверено
Модуль 78 файлов (новые `AiSignsRules`, `AiSigns`, `AiSignsTrade`, `AiMultisell`, `AiFestival`, `AiManor`) — javac 21 против GameServer.jar 17.11, 0 ошибок;
скрипт датапака `SevenSignsGuides` компилируется против того же jar; разбор мультиселлов Маммона / жреца проверен тестом (797 строк). Устройство — ARCHITECTURE 18zg.
- [~] **Гиды у жрецов** (оверлей датапака, ставит setup 10 — его запускает 09): в 11 больших городах рядом с Priest of Dawn два НПЦ — Necropolis Guide
  (50130) и Catacomb Guide (50131), вид Gatekeeper Ziggurat. Список подземелий с уровнями, телепорт **внутрь** (туда, куда ставит ГК входа), бесплатно,
  доступ по правилам печатей: неделя соревнования — все записанные; неделя печатей — победители, владеющие печатью места (Алчности — некрополи, Познания —
  катакомбы); ничья — все записанные. Для игроков так же. Выход — SoE или /unstuck.
- [~] **Mammon в Гиране навсегда**: Merchant, Blacksmith, Black Marketeer of Mammon у жреца Рассвета Гирана — всем, всегда (свои бродячие спавны ядра
  не тронуты).
- [~] **Запись ботов** (неделя соревнования, с 20 ур., без взноса и правила замка): сторона по характеру (Рассвет — жадность + честь, Закат — агрессия +
  смелость) с перевесом +0,35 стороне, проигравшей прошлый цикл; печать по характеру (Алчность — жадность, Познание — любопытство, Раздор — агрессия).
- [~] **Камни**: в неделю соревнования бот отдаёт своей стороне 0–50 % камней по характеру (≥ 50 % всегда себе), красные первыми; победители в неделю печатей
  забирают награду AA кнопкой жреца («SevenSigns 9»); свои камни меняют на AA у жреца («SevenSigns 18»), когда покупке не хватает (резерв на взнос фестиваля
  остаётся).
- [~] **Подземелья**: при заходе в город с гидами одна попытка из трёх (не чаще раза в 40 мин), только соло: подземелье своего уровня, к которому есть доступ →
  гид → внутри охота 40–80 мин (зона подземелья, без маршрутов поверху) → в тихий момент SoE, иначе /unstuck. Ушёл раньше (сумка, смерть, смена периода) —
  выход засчитан. Обычный выбор зон подземелья больше не берёт (туда не дойти пешком).
- [~] **Ancient Adena** — по порядку пользователя: 1) распечатка A-брони / бижутерии у Blacksmith of Mammon (перчатки / сапоги — вариант своей брони);
  2) у Merchant of Mammon свитки заточки своего грейда (с Blank Scroll из подземелий; боты сами не точат — продают на Рынке), кристаллы / гемы для цели крафта;
  3) у жреца (победители, неделя печатей) Greater Healing Potion до 40; 4) у Blacksmith of Mammon SA на A-оружие (кристалл + гемы в сумке) и обмен оружия
  на лучшее своего вида и грейда. Mammon нужен, а бот не в Гиране — дорога в Гиран (не чаще раза в 3 ч). Покупки — настоящие списки NPC (мультиселл бота
  как MultiSellChoose). Лишняя AA (сверх плана + 20 000) — на Рынок лотом до 50 000 AA за x3 адены, не купили за сутки — x1,5; к Black Marketeer
  (1:1) — только когда адены < 20 000.
- [~] **Фестиваль Тьмы**: координатор раз в минуту; за 7–25 мин до фестиваля цикла свободные боты одной стороны и одного уровня фестиваля (≥ мин. игроков
  сервера, до 9) с камнями на взнос — команда: жрец своей стороны → Оракул (кнопка жреца) → лидер собирает пати (и зовёт живого игрока своей стороны без
  пати рядом), члены отдают ему камни, запись у гида («festival 1» / «festival 2 <камень>») → арена (автоплей бьёт волны и подбирает подношения) →
  в Оракуле подношения лидеру, лидер сдаёт («festival 3»), пати распускается, SoE / /unstuck.
- [~] **Манор**: замки без владельца — стандартный манор сервера (все семена по лимиту и цене, закупка всех культур, награда 1) раз в день (ядро такие замки
  пропускает); замок лорда-бота — в период правки лорд ставит завтрашние семена / закупку по характеру (жадный: семена ×(0,8+0,6·жадность), закупка
  ×(1,2−0,5·жадность)), всё в пределах 70 % казны. Бот с Harvester и семенами земли места сеет свежего моба перед первым ударом и собирает урожай с трупа;
  у Manor Manager своего города: урожай — замку за награду (как RequestProcureCropList), материалы награды — крафтеру клана рядом (Create Item), остаток
  урожая — на Рынок ×1,3; Harvester и семена земли под мобов, которых бот бил (как RequestBuySeed, адена в казну).
- ГМ: Alt+B → Siege — строка «Seven Signs» (период, победитель, печати) и кнопка **Next SS period**, строка команд фестиваля; `//aibot ssq [next]`,
  `//aibot signs <бот>`. Смена периода — через хук ядра **H9** (09 вставляет в SevenSigns.java мягко: без якорей — предупреждение в логе, кнопка
  скажет, что хука нет).
- **Не сделано / допущения / не проверено**: всё в игре не проверено; подземелья и фестиваль только для ботов без пати / новой пати фестиваля; разбор
  кнопок жрецов («SevenSigns 9 / 18 / 7») сверен с html датапака, но их работа на боте без клиента не проверена; телепорт в Оракул — скрипт датапака
  OracleTeleport (не смотрел его правила); посев — только с Harvester в сумке; материалы награды замка уходят крафтеру клана только если он рядом.
- **Проверка:** сборка 09 (в логе `[H9] inserted into SevenSigns.java`, setup 10 копирует оверлей) → старт. В логе `SevenSignsGuides: spawned 22 dungeon
  guides near 11 town priests and 3 Mammon NPCs in Giran`, `AiSignsTrade: 797 Mammon / priest multisell line(s) loaded`. Игроком: гид у жреца Гирана —
  без записи пишет «только участники», после записи — переносит внутрь. Alt+B → Siege → Next SS period: период меняется, через 15 мин следующий.
  Боты: `AiSigns: <бот> joined the Lords of Dawn…`, `AiSigns: <бот> (Lv N) entered <подземелье>`, события «записался в Семь Печатей», «сдал за свою
  сторону печатные камни», «гид перенёс меня в …», «выхожу из …»; `//aibot signs <бот>`. Фестиваль: `AiFestival: team formed …`, `… signed up`.
  Манор: `AiManor: castle #N has no owner - the standard manor …`, в debug.log `MANOR SOW / HARVEST`.

### Core 26.11 — осады: боты «в сети» в клане, пачки и задачи, план замка, смерть по расчёту, эскорт и перехват, голем, Mass Gatekeeper, быстрый тест, карта (квиз 26.11, 4 раунда) [~] компилируется, не проверено
Модуль 84 файла (новые `AiSiegePlan`, `AiSiegeWar`) + ядро с крючками H1–H11 собраны javac 21 вместе (коммит a4c31517) — 0 ошибок. Устройство — ARCHITECTURE 18zj.
Харнесс `tools\siege_plan_test\SiegePlanTest.java` (Doors.xml и зоны из `kb\source\datapack.zip`, геодата 12 регионов): все 9 замков — путь штурма найден
(Gludio / Dion / Giran / Oren / Innadril / Rune: outer → inner; Aden: outer → right → inner; Goddard / Schuttgart: outer → side_door), 2–3 пути через стену
у каждого, HQ в зоне HQ, сбор вне поля боя, место печати по высоте ок (Dion: в 100 перед артефактом земля на 56 выше — найдено место на круге).

**Разбор до сборки (вопросы пользователя 26.11).** (1) запись была по коду (голос за 2 ч, клан 4+), но не работала: после рестарта бот не привязан к своей
строке клана → `AiClanCore.leader` = null; кланы ботов ниже 4 ур. (2) роли были (лагерь у «дальних ворот», ворота, артефакт, печать, башни), но печать
с 250–400 (ядро: ≤ 200), штаб вне зоны HQ, ворота — по расстоянию до артефакта, стены — никогда, маги / хилы у ворот стояли. (3) «телепорт-баннеров» в Interlude
нет: штаб-флаг (рес у флага), Mass Gatekeeper (из комнаты защитников во двор). (4) КЛ не мог: нет скилла (бот «не в сети») и дистанция. (5) пачек не было.
(6) тест: телепорт на места при старте; обычная осада — сбор за 30 мин, ядро на старте выкидывает всех, кроме владельца. (7) «Online 0»: `ClanMember.isOnline` =
`!isInOfflineMode()` (клиента нет) + нет привязки после рестарта.

**Ответы квиза (по смыслу).**
1. Фундамент: крючок H10 + привязка при спавне; «посмотри, где ещё бот отделён от человека — квизом покажешь места» → раунд 2.
2. Тест-осада: выбор на странице — телепорт или марш (боты идут сами).
3. Пачки по 9 + задачи (роли, CC у главы, фокус в пачке).
4. Обычные осады: цель клана «к осадам» (10+ бойцов 40+ → 5 ур.), запись с 4 ур., голос за сутки.
5. Мана Shadow у ботов — тратить как у людей (H11). 6. Вид бота — флаг осады / клан / герб в `syncLook`. 7. 39 проверок «бот или человек» — оставить, список
   сюда (ниже). 8. Штурм: по пути ворот + стена, когда пачек 2+.
9. Защита: слои + вылазка. 10. Осадные средства: голем и пушки, Mass Gatekeeper, наёмники в тесте («денег может не быть — нормально, они желательны»),
   свитки; смерть: «если биш пачки рядом и жив — ждать реса; если далеко — вставать; давай подумаем» → раунд 4.
11. Печать: когда путь открыт и со свитой; умершего главу — лучше рес бишопом / свитком, а не бежать; вставший — только с сопровождением; на пути вставших
   могут перехватывать — пусть пробуют и дерутся («интересные динамические ситуации, логично и живо»). 12. Страница теста: быстрый тест, пачки и задачи,
   карта замка в браузере.
13. Смерть: расчёт по времени, но приоритет чуть выше у реса, если рядом живые союзники со свитком / ресом. 14. Перехват + эскорт. 15. Кристаллы голема —
   бесплатно ботам.

**Сделано** [~]:
- [~] **Фундамент**: H10 (`ClanMember.isOnline` — бот в сети), H11 (`ItemManaTaskManager` — мана Shadow ботов), `AiBot.linkClan` при спавне; `AiClanCore.online /
  leader` — бот клана в мире всегда; `syncLook` — флаг осады, клан, герб, альянс. Страница сторон больше не пишет «Nobody online».
- [~] **План замка** (`AiSiegePlan`): путь штурма и ворота по порядку, путь через стену, лагерь, HQ в зоне, сбор вне поля боя, место печати по высоте,
  комната защитников, Mass Gatekeeper и двор.
- [~] **Пачки и задачи** (`AiSiegeWar`): SEAL / BREACH / WALL / TOWERS / FLAG у атаки, ARTIFACT / GATE / SORTIE у защиты; пати и CC; хилы и бафферы за
  спинами; маги жгут ворота нюками; страж (`Defender`) на тебе — сперва он; игрок рядом — сперва он; в бою — читающий печать / угроза своему главе /
  враг, что ресает своего.
- [~] **Печать**: глава ждёт пролома за отрядом, путь открыт — со свитой к месту печати, Seal of Ruler (3 мин), прерван — снова, не та высота — следующая сторона.
- [~] **Смерть**: лежит, пока рес выгоднее подъёма (×0,7, главе / хилу / бафферу ×0,85), рес-диспетчер (приоритет: глава, хил, баффер), ресающий с 1–2
  эскортами; вставший ждёт группу 3+ у флага / в замке, главе и хилу — 2 эскорта навстречу; глава один не идёт (только после 3 мин).
- [~] **Вылазка и перехват**: ресающие враги, вставшие у флага, сам флаг, голем, одиночки; защитники вне стен — охотятся снаружи; атака — охрана флага.
- [~] **Голем и пушки** Warsmith / Maestro у HQ; кристаллы / камни бесплатно в городе перед осадой (в отладке с телепортом — на месте).
- [~] **Mass Gatekeeper**: защитник в комнате воскрешения — к NPC, «Teleport», ждёт (30 с; 8 мин без башен).
- [~] **Владелец вне осады** открывает свои ворота по пути (посты перед осадой, лорд к Mercenary Manager и на места билетов), закрываются через 2 мин.
- [~] **AiSiege**: голос за сутки; до старта — атака и союзники в точку сбора вне поля боя, владелец — на посты; штаб в зоне HQ (не дошёл за 3 мин — без флага);
  быстрый тик 3 с; конец осады — война и долг снимаются. Цель клана «к осадам».
- [~] **Отладка**: March 5m / 10m (боты идут сами), Quick TP 10m / Quick march 5 (все кланы ботов, главы 5 ур.), Squads (отряды), Mercs (наёмники
  без периода СП, по казне), строка плана на странице замка; лог `siege_<замок>.log` — отряды, смена задач, штаб, рес, подъём, эскорт, печать, Mass GK, голем.
- [~] **Карта** (127.0.0.1:8787): слой «Осада» и вкладка «Осада» (`/api/siege`): путь штурма и через стену, ворота / стены по HP, артефакт, место печати,
  лагерь, HQ, сбор, двор, комната защитников, флаги, башни, бойцы отрядов.

**Проверки «бот или человек» в модуле** (решение 26.11: оставить все — бот должен понимать, с кем имеет дело; номера строк — до Core 26.11):
- `AiBotManager`: `onCreatureDeath` ×2 (смерть / убийство бота → его ИИ), `onPlayerLevelChanged` (левел-ап бота), `onPartyInvite` (приглашение боту — ответ ИИ, H2),
  `realPlayerOnline` (есть ли живые игроки), `onDuelRequest` / `onTradeRequest` (боту — ИИ, бот боту — нет), `onPlayerChat` ×4 (реплики ботов не читаются как
  команды; личка боту — вербовка, РБ, разговор).
- `AiSocial`: `realPlayerNear` (говорить на публику, когда рядом живой), `lootRequest` (лут — правило живого лидера), `lootFor` ×2 (тип лута живого игрока),
  `acceptPartyInvite` ×2 (тип лута у живого), `invite` (боту — сразу, живому — окно `AskJoinParty`), `craftFee` (плата за крафт ботам — своя).
- `AiGroup`: `humanIn` (живой в пати), `tick` (ассист бота-лидера), `realPlayerOnline`, `join` (зовёт бот / живой), `fixLeader` (лидер пати — бот, не живой),
  `askParty` (позвать ботов-сопати), `inviteHuman` (позвать живого рядом).
- `AiCombat`: `onDamage` (бьёт бот или живой — разные ответы), `onKilledPlayer` (хроника: убил живого / бота), `huntRedOrPk` (красный — живой / бот).
- `AiClanCore`: `invite` (в клан бота — сразу, живого — окно), `announce` / `tell` (сообщения — только живым); Core 26.11: `online` — бот клана в сети всегда.
- `AiBot`: `botsOnly` (пати из одних ботов), `onExternalTeleport` (ГМ — живой). `AiRevive.resTick` (бот ушёл в город — не ресать), `AiRaid.askLive`
  (позвать на РБ живых), `AiMove.samplePlayers` (живые рядом — для обхода), `AiGoals.idleHunt` (лидер — бот: охотиться самим).

**Не сделано / допущения**: харнесс проверил план (геодата, ворота, зоны), но не бой — поведение пачек проверяется только в игре; вылазка наружу —
только когда внешние ворота пали (в осаду ворота не открываются никому) или отрядом союзника, оставшимся снаружи; у Goddard / Schuttgart 2 артефакта —
боты читают печать у первого (ядру хватает любого); голем кастуется 5 мин, пушка Wild Hog — 5 мин (в 10-минутном тесте почти не успевает), Swoop — 10 с;
кристаллы голема, оставшиеся после осады, бот может потратить на крафт; наёмники в тесте с телепортом (старт через 1 мин) не успеют встать — для них
«March 10m» (лорд идёт к Mercenary Manager и ставит билеты; наёмники выходят на старте).

**Проверка** (пользователь): `setup\09_build_bots.bat` (в логе `[H10] inserted`, `[H11] inserted`) → старт → Alt+B → Siege → замок:
1. Sides/Owner — у кланов ботов Online больше 0; Owner = клан ботов (например HostOfEmber) → назад → **Quick TP 10m** (или Quick march 5).
2. Через минуту: Squads — отряды A (атака) / D (защита), задачи (печать, ворота, стена, башни / артефакт, у ворот, вылазка), «что делают».
3. Лог (страница замка и `log\aibots\siege_<замок>.log`): «отряды …», «штаб: … ставит флаг», «рес: X идёт поднять Y», «смерть: … встаёт», «группа из N идёт»,
   «ПЕЧАТЬ: … начал читать», «*** ворота сломаны», «*** ВЛАДЕЛЕЦ».
4. Карта 127.0.0.1:8787 → вкладка «Осада» → «К замку»: путь, ворота с HP, бойцы отрядов.
5. Против NPC: Owner NPC → Quick TP 10m. Наёмники: Owner = клан с деньгами в казне → Mercs → March 10m.
Что прислать: `siege_<замок>.log`, `debug.log` за время осады, скрин Squads и карты.

### Core 26.11b — лаборатория крафта, сет целиком, копилка S с 70, A / S через Маммона, старое — соклановцу со скидкой (квиз 26.11, 3 раунда) [~] компилируется, не проверено
Модуль 85 файлов (новый `AiCraftLab`) собран javac 21 против ядра a4c31517 — 0 ошибок; `Quest.java` с крючком H12 — 0 ошибок. Устройство — ARCHITECTURE 18zk.
Харнесс `tools\craftlab_test\CraftLabTest.java` (настоящий kb + мультиселлы датапака в `data/multisell`) — ALL OK, 39 проверок.

**Ответы квиза (по смыслу).** 1) Проверять за 1–2 ч «лабораторией» (тест-боты), рейты поднять только им; смотреть по каждому боту, менялся ли приоритет
крафта; бот нацелен на полный комплект; рецепты — по-настоящему: квесты, спойл, дроп там, где падает (ДК-перчатки — трудно, но надо). 2) Выдача не должна
влиять на поведение — сами добывают и покупают, не ждут подачек → крафтового не даём. 3) С 70 — копят на S (квесты #623 с 71, #617 / #619 с 74, ресурсы
и куски S — в склад). 4) Рейты — «сжатое время» (дроп / спойл шанс ×100, кол-во ×200, адена ×50; опыт как у всех — иначе бот перерастает зону своего
рецепта: дроп и спойл режутся разницей уровней). 5) Старый грейд: довести сет целиком и бегать в нём, пока не скрафтишь грейд выше; потом спросить клан —
соклановцу со скидкой в первую очередь, иначе Рынок. 6) Финальные сеты — по гайдам: у большинства магов Dark Crystal, у Бишопа (хилы) — Tallum. 7) Состав —
по 1 боту каждой профессии (31).

**Разбор до правок (код 14.11–16.11d).** (а) Цель шла «на грейд выше надетого» по каждому слоту отдельно — сет мешался (A-перчатки при B-шлеме), сеты 1 и 2
вперемешку. (б) **A и S броня никогда не становилась целью:** распечатка была известна только для B (мультиселл 1002, 24 строки) — у A / S предметов
(`Dark Crystal Robe`, `Major Arcana Robe`…) нет рецепта, есть рецепт Sealed-версии, распечатка — у Blacksmith of Mammon за Ancient Adena (311262506 — A,
55 строк, 87 000 – 772 500 AA; 311262504 — S, 14 строк, 268 500 – 1 072 500 AA); AiSignsTrade S не знал. До правки цели A / S были только оружием.
(в) Расчёт по KB (убийств на полный сет у «худшего» предмета цепочки, без дороги): сейчас (x3 / x2) B 1 800–2 900, A 5 600–7 000, S 13 000–16 600 при 30–50
убийствах в час; главное — горы материалов (S-оружие: 7–15 тыс. Thread / Animal Bone), плюс кристаллы / гемы у NPC: B-сет 3–4 кк, A 8–10 кк, S ~15 кк при
доходе ~86 к/ч (прогон 18.11). Это и есть «B недостижим». (г) Источник вещи для бота — мобы от уровня −10 до +3 (рецепт BW Breastplate 60 % — спойл моба 61 ур.,
боту 56 его нет).

- [~] **Сет целиком** (`AiCraft.craftGrade`): грейд крафта = самый низкий надетый грейд по слотам сета (оружие, грудь, ноги, шлем, перчатки, сапоги, щит у танка)
  + 1, с B, не выше грейда уровня (B 52, A 61, S 76). Бот 61 с недособранным B — добивает B; 76 с половиной A — добивает A, потом S. Полная роба закрывает ноги.
- [~] **Один сет плана** (`chosenSet`): сет 1 из `kb\class_gear.json` (по гайдам), сет 2 — только если его вещей надето / лежит больше; второй сет — лишь для слота,
  который первый скрафтить не может. Хилы (Bishop, Elven / Shillien Elder): A — **Tallum Tunic** первым (было Majestic) — `kb_class_gear.py` и class_gear.json.
- [~] **A / S броня**: цель — Sealed-вещь, распечатка — Blacksmith of Mammon за AA (`AiCraft.sealedOf`, `AiSignsTrade.sealedOf / unsealedFrom`, список S 311262504
  добавлен в загрузку и в шаг «распечатать»). В цели: «Sealed -> Blacksmith of Mammon, Ancient Adena». **Не проверено:** хватит ли ботам AA (Семь Печатей, 19.11b).
- [~] **Копилка S с 70** (`AiCraft.stock`): пока бот не крафтит S (и на 76+, пока добивает A) — рецепты и ключевые куски S-сета и S-оружия плана, которых нет, в
  `Wish.stock`; все ингредиенты этих вещей — в `keep` (склад, не продаются и не предлагаются ботам). Квесты: награда из копилки — «нужное» (×3, `AiQuest.optionValue`).
  Рынок: при 3 кк+ (сумка + склад) бот покупает и вещи копилки (`AiBazaarBot.needs(wish, p)`).
- [~] **Журнал приоритетов** (`AiCraft.journal`): строка на каждую смену цели — `PRIORITY Lv N: <было> -> <стало> [set ...] - <почему>` (первая цель / вещь сделана /
  грейд X -> Y / сет / вещь проще / сет грейда собран). Debug-лог, категория CRAFT; у лаборатории — в её журнал.
- [~] **Старое — клану** (`AiBazaarBot.clanFirst`): B+ вещь, которую бот больше не носит, — сначала соклановцу онлайн, для которого она лучший апгрейд: лот только для
  него (15 мин) за цену −15…40 % (честь +, жадность −); бот с деньгами забирает сразу, живому — строка в клан-чате с номером лота. Никому — вопрос «кому надо?»
  в клан-чат (один за раз) и Рынок. Одна вещь — раз в 6 ч. Подарки / займы в склад клана (`AiClanLife`) — теперь только D–C.
- [~] **Лаборатория** (`AiCraftLab`, `//aibot craftlab start | status | report | level <бот> <ур> | end confirm`, Alt+B → **Lab**): 31 бот (по 1 на 2-ю профессию),
  уровни по кругу **51 / 60 / 69 / 75** (на 1 ниже порогов 52 / 61 / 70 / 76), имена `Lb<ур><класс>`, Гиран, клан **CraftLab** (ур. 4, 40 мест).
  Старт: уровень, профа, скиллы, шмот плана на грейд ниже (C на 51, B на 60 / 69, A на 75; каждый второй 75 — A только оружие и грудь, остальное B), адена
  1,5 / 4 / 8 / 15 кк (**допущение**, не замер). Рецептов, кусков, материалов — нет. Premium ядра — только им (рейты — setup 14), квестовые предметы ×20 (H12),
  Рынок / рынок ботов / вопрос клану — ×4 чаще. Проверки (тик 60 с): GOAL, FARM, BUY, CRAFT, WEAR, SELL, CLAN, STEP, STOCK, QUEST; журнал каждого бота;
  `log\aibots\craftlab.log`; отчёт `log\aibots\craftlab_report.txt` (по кнопке и сам на 60 и 120 мин). `end confirm` — отчёт, клан распущен, персонажи
  удалены с лотами и памятью. После рестарта лаборатория продолжается (`data\aibots\craftlab.json`).
- [~] **Рейты лаборатории** `setup\14_craftlab_rates.bat` (сервер выключен; бэкап в `server\backup\craftlab`): PremiumSystem.ini — `EnablePremiumSystem = True`,
  шанс дропа / спойла ×100, кол-во ×200, адена ×50 (`PremiumRateDropAmountByItemId 57,50`), опыт / SP ×1; Rates.ini — `DropMaxOccurrencesNormal = 5` (ядро оставляет
  с моба не больше 2 вещей — при ×100 материалы вытеснялись бы рецептами). Откат — `setup\14_craftlab_rates_undo.bat`.
- [~] **Крючок H12** (09): `Quest.giveItems` и `giveItemRandomly` — квестовые предметы × `AiBotManager.questItemBonus(player)` (20 лаборатории, 1 остальным).

**Первый запуск 26.11 20:37–20:51 (пользователь: «по Гирану бегают туда-сюда как идиоты»), разбор по debug.log / craftlab.log / error0.log → правки:**
- 28 из 31 лаб-бота «охотились» на пустой площади Гирана: перенос делал `AiBot.relocate` — это «охоться здесь» от игрока (место держится и пустое:
  `manual spot (asked by a player) EMPTY for 90 s ... - stays`). Ушли только Warlock (квест в Rune), Overlord, Destroyer (пати). **Исправлено:** `AiBot.placeAt` —
  перенос и точка дома без места охоты, зону бот выбирает по уровню (`AiHunt.forgetZone`); лаборатория — через него.
- Лучники B+ (Hawkeye, Silver / Phantom Ranger) без стрел ходили в город снова и снова: Silver / Mithril Arrow продают только Lara в Дионе (30063) и Liesel
  в Годдарде (31263), Shining (S) — никто; поиск торговца — 9000 от бота. До этого B-лучников не было (18.11: 99 из 100 с оружием C). Квиз 26.11: **для теста —
  стрелы всех грейдов ботам бесплатно в ГМ-шопе, как соски** (`AiBrain.isFreeArrow` в `isGmFree`, запас `ARROW_STOCK` 3 000, пополнение ниже половины, поход
  ниже 15 % без проверки денег); **потом — стрелы, соски и прочие расходники крафтят** (задача ниже). Supply Crafter Гирана (Lunna) крафтит все стрелы:
  Silver — Braided Hemp + Silver Nugget ×5, Mithril / Shining — Braided Hemp ×4 + Mithril Ore.
- error0: `AiGroup.askParty` — NPE каждые ~20 с у Elard (пати распалась между проверкой и вопросом) — проверка на null.
- Харнесс `CraftLabTest` — ALL OK, 42 проверки (+ лучник 69 с 0 стрел и 0 адены: поход за стрелами, Silver Arrow ×3000 бесплатно).
- Квиз «что с текущей лабораторией»: начать заново — `//aibot craftlab end confirm`, сборка 09, старт, `//aibot craftlab start`.

**Побочные эффекты теста.** Лаб-боты на ×100 / ×200 выставят на Рынок много лишнего (материалы, свитки заточки, A / S вещи) — купленное основными ботами
и игроком после `end` останется у них. Клан CraftLab — закрытый и мирный (Core 26.11c). На 76 лаб-ботам нужна 3-я профа — как у всех ботов.

**Проверка** (пользователь):
1. Сервер выключен → `setup\09_build_bots.bat` (в логе `[H12a] inserted`, `[H12b]`, `[H12c]`) → `setup\14_craftlab_rates.bat`.
2. Старт → в игре `//aibot craftlab start` (или Alt+B → Lab → Start lab): за ~2 мин 31 строка «Lb.. Lv .. класс».
3. 1–2 ч игры (ничего не трогать). Alt+B → Lab — таблица: `+` прошло, `x` провал, `.` пока нет; кнопка Report.
4. Прислать Claude: `log\aibots\craftlab_report.txt`, `log\aibots\craftlab.log`, `debug.log` (категория CRAFT / MARKET / TRIP).
5. После: `//aibot craftlab end confirm` → сервер выключить → `setup\14_craftlab_rates_undo.bat`.
Claude по отчёту: у кого и почему не случилось CRAFT / WEAR (рецепт без источника, деньги, AA на распечатку), смена приоритетов на порогах 52 / 61 / 70 / 76,
копилка S, продажи и клан; затем — темп для живой игры (доход против цен) и правки.

### Разбор первой лаборатории 26.11 20:37–21:00 (`end confirm` 21:00:44; craftlab_report.txt, craftlab.log, debug.log)
**Хорошо.** ~90 покупок лаб-ботов на Рынке у основных ботов: 2 рецепта (Carnage Bow 60 % — Hawkeye у Peror, Sealed DC Shield 60 % — Paladin у Darar), куски
(Carnage Bow Stave ×2, Sealed DC Leggings Design ×2, Majestic Boots Lining ×4, DC Shield Fragment ×2, BW Stockings Pattern ×4), материалы (Metallic Fiber ~200,
Compound Braid ~60, Enria ~20, High Grade Suede ~22). Первая SA у кузнеца: Lb69TempleKnight — Blue SC Stage 10 (550 к) + Gemstone B ×339 → Haste в Sword
of Damascus, надел. A-броня стала целью (Sealed → Маммон): DC Robe, DC Leggings, DC Shield, Majestic Boots; Carnage Bow. GOAL 10 из 10 (69 / 75).
**Плохо.** CRAFT / WEAR / SELL / CLAN / STEP / STOCK / QUEST / FARM = 0. Spellsinger в Dark Crystal — это стартовый набор 75, не крафт. Основной бот Norus
вступил в CraftLab (20:38, свободные места), в 20:46 позвал клан к Forest of the Dead (Rune) — цепочка помощь / месть: лаб-боты убили ~15 основных, 8 лаб-ботов
умерли и потеряли уровень (69→68 ×4, 75→74 ×4) — до порогов 70 / 76 никто не дошёл. Shillien Elder взял соклановцев фокусом пати, Tyrant его убил.
Смешанный набор 75 без штанов (SE, Tyrant: C-штаны → грейд сета C → цель B). Бесплатные соски на Рынке (TK 9 999 SS B по 66; основные — D / C). Все 80 основных
ботов с целью — B, из них 17 на 76–79 (Fenos 78 — Doom Shield).

### Core 26.11c — свои не цель, слив Дестра под лимиты, закрытый клан лаборатории, отставшие боты, бесплатное не продаётся (квиз 26.11 по разбору) [~] компилируется, не проверено
Модуль 86 файлов (новый `AiLimits`) собран javac 21 против ядра a4c31517 — 0 ошибок. Харнесс `CraftLabTest` — ALL OK, 65 проверок. Устройство — ARCHITECTURE 18zl.

**Ответы квиза (по смыслу).** 1) Клан лаборатории — закрытый и мирный: никого не принимает, без варов и союзов, на «помогите» и месть не летает, отбивается
на месте. 2) «Все свои» (пати, клан, союз) — никогда не цель, кроме дуэли; бот не кидает пати тому, кто его бьёт; исключение — Дестр просит слить под лимиты;
боты и сами сливают Дестра (бота или живого), если он просит: аккуратно, только когда доступны Frenzy / Zealot; Guts — если Frenzy в откате. 3) Бесплатное из
ГМ-шопа — не продавать. 4) Отставшие: в C, но уже есть части B — доделать B-сет, а оружие уже A; ступень A обязательна (S сразу — дорого); B пропущен и нет
ни одной его части — сразу A; 10 % ботов обязательно идут через B (чтобы B, в том числе топ-оружие B, было на Рынке).

- [~] **Свои не цель** (`AiCombat.own`): бой со своим не начинается ни по какой причине, идущий кончается, фокус пати своих не берёт (относительно себя).
  Свой ударил — без ответа и зова, реплика, ниже 50 % — уходит.
- [~] **Пати после удара**: 30 мин бот не зовёт и не принимает в пати того, кто его бил (живому — отказ и шёпот).
- [~] **Под лимиты** (`AiLimits`): живой Дестр пишет в пати / шёпотом / в общий с именем бота «слей меня под лимиты» (или «стоп»). Бот-Дестр сам просит в пати с
  хилом: перед пуллом РБ (если босс не отражает) и в охоте пати, раз в 10 мин. Сливает бот пати (танк / воин / лучник первыми, даггер последним) простыми
  ударами без сосок до 27 %, удар, который может увести ниже 10 %, — не берёт; хил ждёт. Бот-Дестр жмёт Frenzy (Guts, если Frenzy в откате) и Zealot; под
  лимитами — банки на 15 %, не садится отдыхать, пати его не ждёт.
- [~] **Клан лаборатории**: вне жизни кланов (нет состояния клана) — ни варов, ни альянсов, ни набора, ни долгов; чужих не принимает, лаб-боты — в чужие.
- [~] **Отставшие** (`AiCraft.armorTarget / weaponTarget`): броня — на грейд выше надетой; ниже B при уровне 61+: есть B-часть — доделать B, нет — сразу A;
  оружие ниже A — сразу A (с 61); S-оружие — вместе с S-бронёй. 10 % ботов (по имени) — по-старому, грейд за грейдом с оружием B. Журнал: «B, weapon A» и причина.
- [~] **Бесплатное не продаётся**: соски, стрелы, GHP / CP, Gemstone C — не в лоты, бартер и ботам; старые лоты бот снимает сам. «Куплю соски» живому — как было.
- [~] **Лаборатория**: смешанный 75 со штанами B, если A-грудь не цельная; отчёт — копилка S и без целей, метка «B path».

**Проверка** (пользователь): сборка 09 (сервер выключен; рейты setup 14 уже стоят) → старт → `//aibot craftlab start` → 1–2 ч → отчёт и логи, как в 26.11b.
Отдельно, игроком-Дестром в пати с ботом: «слей меня под лимиты» (Frenzy готов) — бот бьёт до ~27 %, хил ждёт; с Frenzy и Zealot в откате — отказ.
Ударить бота и позвать его в пати — отказ. В debug.log: LIMITS, `ENGAGE REFUSED ... own side`, `OWN SIDE`, `WITHDRAW lot`, `PRIORITY ... (B, weapon A; behind ...)`.

### Тест осады Gludio 27.11 00:30–00:42 (пользователь: «это не осада, это небольшое ПВП возле ворот») — разбор (проект `claude/siege_rework_2026-11-27.md`)
Быстрый тест сам записал 4 атакующих клана (ГМ записал 1); 10 мин — длина отладочной кнопки; 9 дверей на 100 % до конца, удар по воротам — 0 (правило BREACH
«враг в 700 — сначала бой»); атакующие дрались между собой (врагом считался любой записанный чужой клан) и по варам — из ~755 вступлений в бой по задачам
осады 91; штаба не было (у глав не было 300 Gemstone C), голема не было (ни одного Варсмита у атаки); часть ботов пришла сама к середине; глава защиты
ушёл в город за билетами наёмников; глава атаки «ждал пролома» до конца; после осады защитники шли к воротам пешком через весь мир (один — в воде под мостом).

### Core 27.11 — осада как в Interlude: одна сторона атаки, ворота важнее людей, оборона слоями, башни, Варсмит в каждом клане, тест сторон ГМа (квиз 27.11, 3 раунда) [~] компилируется, не проверено
Модуль 87 файлов (новый `AiSiegeSmith`) собран javac 21 против ядра a4c31517 — 0 ошибок; харнесс `CraftLabTest` — ALL OK, 65 (регресс). Устройство — ARCHITECTURE 18zm.

**Ответы квиза (по смыслу).** Р1: 1) обе кнопки — обычная осада: сбор в городе и марш; отладка — телепорт к старту; 2) атакующие — как в Interlude: одна
сторона, вары в осаде на паузе, после перехода — новый владелец против всех; 3) ворота важнее людей, цель атаки и её КЛ — дойти до трона и скастовать
печать, цель защиты — остановить продвижение и убивать; 4) оборона слоями. Р2: 1) башни — после первых ворот; 2) клан без Варсмита ломает руками и ищет
Варсмита в наборе; 3) защитники внутри раньше, чем атака соберётся под стенами (тест-телепорт — все сразу на местах); Варсмита 76 каждому клану, одетого
по гайду, на тестовой осаде — кристаллы и гемы для голема на всё время; 4) идут бойцы 40+. Р3: 1) Варсмит — всем кланам сейчас, ЛЛМ пишет биографию;
2) голем или кабан (каст 5 мин под прикрытием), потерян — Swoop; 3) длина теста — выбор на странице.

- [~] **Стороны**: атакующие кланы — одна сторона, защита — другая; бот на осаде бьёт только врага по осаде (или того, кто бьёт его); до старта — без драк.
- [~] **Штурм**: ломающие бьют ворота и отвечают только тем, кто бьёт их; танки и даггеры прикрывают; хилы сзади; свита главы ломает, пока путь закрыт,
  хил — при главе; путь открыт — зал артефакта и печать под свитой.
- [~] **Штаб**: главам атаки — 300 Gemstone C на флаг; причины «без флага» — в логе осады.
- [~] **Машины**: Wild Hog / Siege Golem (5 мин каста за воротами), потеряли — Swoop Cannon; на тестовой осаде ресурсы — на всё время.
- [~] **Башни**: после падения внешних ворот — одна пачка атаки на контрольные башни; у защиты два бойца у башен.
- [~] **Оборона слоями**: стрелки и маги на стене над воротами (по геодате; не дошёл за 90 с — двор), ближники во дворе, хилы глубже, глава — у артефакта;
  вылазка — только при перевесе ×1,3.
- [~] **Сбор**: защита — в замок с 45 мин, атака — с 30 мин в городе замка, за 6 мин — марш; наёмники — не позже 45 мин до старта; бойцы 40+.
- [~] **Тест**: стороны — как записал ГМ; TP 30m / 1h / 2h, March 30m / 1h / 2h (старт через 20 мин); кнопка Warsmiths.
- [~] **Варсмит в каждом клане** (`AiSiegeSmith`): через 3 мин после старта сервера — каждому клану ботов без Варсмита — дварф 76 с A-набором, 15 кк,
  в клан; биографию пишет ЛЛМ; в наборе Варсмит клану без него в приоритете.
- [~] **После осады**: к воротам замка пешком — только в 5000 от него (дальше телепорты).

**Тест 27.11 01:33 (Gludio, TP 30m, атака RavensOfShilen + WarmVeil против WildLegion + PearlRavens + MerryPact) — что работает и правки 27.11b.**
Работает: стороны как записал ГМ, оба штаба поставлены (главам выданы гемы), Wild Hog Cannon призван (5 мин каста), отказы драк по осаде в логе
(«одна сторона осады» 329, «не враг по осаде» 132). Не работает: ворота почти целы (одна створка 88 %) — бот получает «бей ворота» с 1000–1200, ядро
его к двери не ведёт («lost the enemy (distance 1206) after 180 s»); кабан стоит у ворот и бьёт обычной атакой (камню она ничего не делает); единственная
ломающая пачка клана то и дело уходит «на защиту флага» (флаги у самых ворот, союзники защиты делают вылазки к ним); стена над внешними воротами для стрелков
недоступна (Silan не дошёл за 90 с → двор). HostOfEmber (не записан) дрался с WarmVeil по вару — бот на осаде отвечал только на удары.
- [~] **27.11b** — ломающий сначала идёт к «лицу» створки (`doorFace`: ближник в 75 от створки снаружи, дальник в 350, пять дорожек по имени), потом бьёт;
  в бою со створкой ближник дальше 140 — снова к лицу (`approachDoor` в `AiCombat.structureTick`).
- [~] **27.11b** — осадная машина бьёт своим скиллом: Wild Hog 4230, Siege Golem — Siege Hammer 4079, Swoop — Big Bang 5111 / Cannon Fodder 5110
  (`AiSiegeWar.machineHit`, как действие пета у игрока).
- [~] **27.11b** — на флаг уходит целая пачка, только если у клана кроме главной их 2+; иначе флаг защищает прикрытие (танки, даггеры) ломающей пачки.

**Проверка** (пользователь): сборка 09 → старт → через 3–4 мин в логе сервера `AiSiegeSmith: ... Warsmith -> <клан>` (или Alt+B → Siege → замок → Warsmiths)
→ Sides: записать атаку (1–2 клана) → TP 1h (или March 1h) → смотреть Squads, лог осады, карту. В `siege_<замок>.log`: «штаб: ... ставит флаг»,
«осадное орудие: ... призывает», ворота < 100 %, «внешние ворота пали - отряд ... на контрольные башни», «стена над ... недоступна» (если стрелкам не дойти).
В debug.log: `ENGAGE REFUSED ... siege duty`, «отвечает ... у ворот», «прикрывает ломающих», «со стены по ...».

### Core 27.11c — оборона внутри замка слоями: снайперы на высотах, проходы держат ближники, дестров кайтят, КЛ / офицеры открывают двери между залами, посты вручную на карте (квиз 27.11, раунд 4) [~] компилируется, не проверено
Пользователь 27.11: «боты внутри хаотично бегают по залу, на крышах нет снайперов; маги, лучники и суппорты дальних ренжей всегда держат дистанцию и к дверям
не подходят, проходы охраняют танки, свордсингеры и милишные воины и выкашивают вражеских хилов, магов, лучников, но кайтят дестров; у офицеров и КЛа владельцев —
открывать и закрывать двери между холлами, без лишней надобности не открывают, только если в соседнем зале нет врага и надо сменить позицию, и сразу закрывают».
Квиз: «дальники кайтят», «любая подходящая высота рядом или глубина зала + посты персонажей и групп вручную для тестовых осад, удачные — расшарить ботам»,
двери «по ситуации», смена зала: «ворота пали — отход, подкрепление, вылазка и возврат; вылазки крайне редкие, только при значительном перевесе».
- [~] **Линии** (`AiSiegeDefence`, ARCHITECTURE 18zn): танк — в самом проходе за воротами (поводок 260); ближний бой (воины, даггеры, Swordsinger / Bladedancer —
  баферы-воины считаются ближниками) — вокруг прохода (поводок 450); стрелки (лучники, маги, саммонеры) — **высота** у ворот, иначе **глубина зала**; поддержка
  (хилы, баферы-маги) — глубина, чуть дальше. Стрелки и поддержка к дверям не подходят (поводок ~220 вокруг поста), враг-ближник ближе 360 — шаг назад к глубине.
- [~] **Высота для снайперов**: клетки на 150–900 выше земли ворот, 40–700 внутрь, ±700 вбок, с видом на подход к воротам или пролом; шесть лучших проверяются
  поиском пути со двора по порядку, первая достижимая — пост (в лог: «снайперская высота над …», на карте — фиолетовая точка). Не дошёл за 90 с — «недоступна»,
  все стрелки в глубину. **Глубина зала**: 650–350 внутрь от ворот (±40°), на полу зала, без двери между, прямой проход от поста прохода.
- [~] **Цели**: стрелок — только враги в своей дальности от поста; дестр (Destroyer / Titan, Tyrant / Grand Khavatari, любой в Frenzy / Zealot), бегущий на него
  или на нашего хила, — первым (бой контролит: root / slow / sleep, шаг назад к глубине — `AiTactics.away`, снова урон), иначе по фокусу гайдов (хил, маг,
  лучник…). Ближник — в поводке по фокусу; дестра не берёт, пока рядом держит наш танк (и если дестр бьёт его — отходит за танка). Танк — тот, кто бьёт наших
  стрелков / хилов, потом дестр, потом ближайший. В бою (`inFight`) — переключение по тем же правилам.
- [~] **Поводок** (`AiCombat`): `engage` отказывает в цели за дальностью поста («держит пост …» в debug.log), бой, уводящий с поста, заканчивается
  («не гонится за …»); ближник рвёт размен с дестром, когда его держит танк. Ждущие у двери и ключник дерутся у двери без поводка.
- [~] **Двери между залами** (`AiSiegeDoors`): защитник, чей пост за закрытыми воротами маршрута (не стена), ждёт у них со своей стороны (и дерётся там).
  Ключник — КЛ или офицер клана-владельца (бот, жив, ближайший) — подходит к воротам (на 140, с любой стороны) и открывает: своим **наружу** — только если у
  ворот снаружи нет врага; своим **внутрь** — если врагов у двери нет или их меньше, чем наших («по ситуации»). Закрывает сразу, как все прошли; сразу, когда
  врагов у двери больше наших; через 25 с в любом случае (остальные ждут следующего раза). Без ключника-бота дверь закрыта: ждущие держат её со своей стороны.
  За внешними воротами и врагов больше — ждущий охотится снаружи (вылазка), пока не станет чище. В логе осады: «… открыл …», «… закрыл …: все прошли / врагов
  больше / 25 с», «не открывает …: у двери врагов N», «открыть некому». На карте у ворот — «ключ: имя · ждут N · почему».
- [~] **Смена зала**: ворота пали — отход (отряд держит следующие ворота, проход открывает ключник); **подкрепление** — передние ворота ≤ 50 %, атакующих у них
  ≥ 3 и в 1,5 раза больше наших, двор за ними чист → самый глубокий отряд выходит к ним (до падения ворот, ухода атакующих, 5 мин; не чаще раза в 3 мин);
  **вылазка** — только при защите вдвое сильнее атаки (сумма уровней живых), не чаще раза в 15 мин, на 3 мин; конец — время, перевес < 1,5, половина отряда
  мертва, ворота наружу не открыли за минуту → назад (было: ×1,3 и без ограничений).
- [~] **Посты вручную** (`AiSiegePosts`, `data\aibots\siege_posts.json`, карта → вкладка «Осада» → «Посты на осаде»): замок, сторона, кто (стрелки / ближний бой /
  поддержка / любой), персонаж (пост одного) или группа (1–9 мест, места по кругу в 70), заметка. Ставится кликом на карте (несколько этажей — выбор высоты кнопкой)
  или «по персонажу» (где стоит бот или ГМ — встаньте сами на крышу, впишите gm). **Черновик** — только в тестовой осаде ГМа, **расшарить ботам** — во всех
  осадах замка. Пост держится, пока стоят ближайшие к нему ворота; свой пост бота важнее группового; у атаки посты берут только стрелки и поддержка.
- [~] Заодно: правки 27.11b (`AiCombat`, `AiSiegeWar`, STATUS) в прошлый раз ушли на диск в старой версии (снимок файлов не успел обновиться) — теперь
  уходят вместе с 27.11c. Модуль 90 файлов собран javac 21 против ядра — 0 ошибок; харнесс `SiegeDefenceTest` (стороны ворот, закрытые ворота между точками,
  стена — не дверь, посты: файл, API, черновик / расшарить / удалить) — ALL OK 19, `CraftLabTest` — ALL OK 65.

**Проверка** (пользователь): сборка 09 → старт → Alt+B → Siege → Gludio → Sides (1–2 клана в атаке) → TP 30m. Карта → «Осада»: фиолетовые точки снайперских высот
и серые — глубины, у ботов в подсказке пост («снайпер над …», «держит проход …»). В `siege_gludio.log`: «снайперская высота над …» или «нет доступной высоты»,
после падения внешних — «… открыл ворота inner: свои заходят …» и «… закрыл …». В debug.log: `ENGAGE REFUSED ... держит пост`, «не гонится за», «кайт».
Посты: на карте поставить 2–3 поста (черновик) → тестовая осада → боты на них (в списке «стоят: …») → удачные — «Расшарить ботам».

### Тест 27.11c 10:16–10:31 (Gludio, TP 30m, атака RavensOfShilen + WarmVeil + MerryPact против WildLegion + PearlRavens) — разбор
Пользователь: «уже лучше, но всё равно дичь» (ворота помог сломать сам). По логу: снайперская высота над внешними воротами найдена (+392, проверена путём),
ключник Ulard открывал / закрывал inner для своих («свои выходят ... врагов 0»), внешние ворота пали в 10:24, вторые — в 10:25.
- «Замес между атакующими»: между записанными кланами одной стороны ударов не было ни одного (1154 отказа «одна сторона осады») — дрался **HostOfEmber**
  (не записан, вар с RavensOfShilen): его отряд охотников пришёл к штабу за Kiris.
- Внутри после падения ворот в 45 % моментов с врагом ближе 500 бот не дрался: нет прямой видимости у лестницы трона — «за укрытием ждёт» до 4 мин
  (Perar 150 от Oleys и Oros); 2021 каст «REFUSED by the core» за 14 мин, каждый выключал скилл на 60–120 с; автоохота ядра включалась 710 раз и дёргала
  цели; поручения (рес со свитком, свита к печати) проходили мимо врагов в 100–300; поводок поста («не гонится, 1128 от поста»).
- Печать: точка — на полу под балконом (кольцо 90–160 мимо маленького балкона, запасная точка на высоте артефакта), Wilix стоял под ней («FROZEN, 79»).
- Анимации ударов по воротам нет ни у игрока, ни у ботов, ни у машин: Mobius шлёт двери клиенту как StaticObjectInfo 0x99, классические ядра — DoorInfo 0x4C.
- КЛ защиты Rusys посреди осады собрался в Гиран на переговоры с HostOfEmber.

### Core 27.11d — бой активнее, печать по лестнице, добивание ворот, чужие кланы вне осады, каст машин 30 с, ворота как ворота (квиз 27.11, раунд 5) [~] компилируется, не проверено
Квиз: чужие кланы — «не лезут в осаду (их можно спровоцировать словами или действиями — потом); пока просто чтобы не лезли»; добивание — «≤ 10 %»;
каст машин — «правка данных скиллов + откат»; анимации — «крючок ядра H13»; лестница — «2–3: танки, потом ближники»; активнее — все четыре пункта
(автоохота выкл, нет видимости — не ждать, поручения — бить по пути, свита главы — всех вокруг немедленно); пост или бой — «ближники, стрелки и хилы пост
могут не держать, но держатся рядом со своей группой и помогают: хилы — хилом и бафами, воины и маги — ассистом, бафферы — бафами и важными дебафами».
- [~] **Чужие кланы** (`AiSiege.siegeAt / outsider`): бот клана, не записанного на идущую осаду, не вступает в бой с тем, кто в её зоне (или когда сам в ней) —
  вар (`AiClanWar.scan`), отряд охотников (цели в чужой осаде отбрасываются, поручение HUNT заканчивается «цель на осаде»), месть, зов помощи
  (`AiCombat.engage`: «ENGAGE REFUSED ... чужая осада ... - не лезет»); тому, кто его бьёт, отвечает. Переговоры о мире ждут конца осады (оба главы не на ней).
- [~] **Добивание ворот** (`AiSiegeWar.finishGate`): створка ворот (маршрут и стены) на 10 % и меньше в 1500 — маги, лучники и саммонеры атаки бросают людей
  и бьют её (шаг 5b в `act`, и в бою — `inFight`); пет саммонера идёт за хозяином.
- [~] **Каст машин 30 с** (setup `15_siege_fast_cast.bat`, откат `15_siege_fast_cast_undo.bat`): в данных скиллов 13 (Siege Golem) и 299 (Wild Hog Cannon)
  `hitTime` 300000 → 30000 для всех (бэкап в `server\backup\siege_fast_cast`). Модуль берёт время каста из данных скилла (сбитый каст, фраза в клан).
- [~] **Ворота как ворота** (крючок H13a-b в сборке 09, `AiDoorPacket`): дверь уходит клиенту пакетом DoorInfo 0x4C (порядок полей классических ядер
  Interlude: «можно бить» по зоне осады / атакуемости для этого игрока, HP, полоска HP, стадия повреждения) вместо StaticObjectInfo 0x99. Вернуть как было
  без пересборки: `//aibot doorpacket mobius` (назад — `classic`), двери переотправляются. Помогло ли с анимацией — видно только в игре.
- [~] **Печать по лестнице** (`AiSiegeClimb`, `sealCast`): точка печати — на полу артефакта 30–180 от него (сначала ближние кольца, проба пола от +40 над
  артефактом); в 1500 от артефакта глава идёт путём по этажам (поиск пути AiPath до самой точки, его точки по одной, прибыл — в 60 по плоскости и 50 по
  высоте); нет пути / пришёл, а высота не та — другая сторона артефакта. Правило ядра: в 200, не ниже артефакта, не выше 45.
- [~] **Свита главы**: бьёт того, кто бьёт главу (в 900), иначе ближайшего врага в 600 от главы (700 после пролома) — немедленно; хил идёт за главой и по
  лестнице. Глава наверху у артефакта или читает печать — **2–3 бойца** его пачки (танки, потом ближники; мало — ближники его клана рядом) встают у подножия
  лестницы (последняя точка его пути на нижнем полу) и бьют всех в 350 оттуда (в лог: «лестницу к артефакту перекрывают ...»). Глава убит у артефакта —
  лежит до 3 мин и ждёт реса (рес главы первым в очереди), свита бьёт всех у тела.
- [~] **Активнее** (`AiCombat`, `AiHunt`, `AiTacticsKite`, `AiSiegeWar.act`): (1) автоохота ядра на осаде не включается — только автобафы, банки, сосы
  (ядро бьёт авто-скиллами только при автоохоте); (2) нет прямой видимости — каст не делается и не считается отказом, бот идёт к цели путём ядра; в бою на
  осаде 5 с без видимости — другой враг (этого — 20 с не берёт, если не бьёт его); «за укрытием ждёт» на осаде выключено; (3) поручения (рес со свитком,
  эскорт, ожидание группы) — враг в 300 бьётся по пути (не хилы, не глава на пути к печати).
- [~] **Группа вместо поводка поста** (`AiSiegeDefence`): цели защитника — враги в 900 от центра его пачки (стрелки — плюс дальность), **фокус пачки**
  (враг, которого бьёт большинство, раз в 2 с) первым — ассист; бафер-маг берёт фокус (бафы и дебафы бой ставит сам), хил лечит; отказ / конец боя — «далеко
  от своей группы» (не поста); стоит без дела, а пачка дерётся дальше 500 от поста (без закрытой двери между) — к ней: ближники в 150 от центра, стрелки и
  поддержка — в 300 позади. Правило «ближник с дестром не меняется, его держит танк» осталось.
- [x] **Пауза автоохоты и квестов** — только у ботов на дежурстве осады (`AiSiege.assign`: бойцы записанных кланов; остальные боты живут как жили); дежурство
  снимается концом осады (`fastTick`) или отменой (дата далеко) — следующий `setHunting(true)` режима бота включает автоохоту, квесты идут дальше. По логу
  27.11: после конца в 10:31:14 Perar, Marna, Wilix в течение 2–20 с — «autoplay START», «quest place cleared».
- Модуль 92 файла собран javac 21 против ядра — 0 ошибок; Door.java с H13 собран отдельно — 0 ошибок; харнесс `SiegeDefenceTest` ALL OK 22 (+ печать на
  балконе радиуса 70, подножие лестницы, один этаж), `CraftLabTest` ALL OK 65.

**Проверка** (пользователь): сервер остановлен → `setup\15_siege_fast_cast.bat` → сборка 09 (в логе `[H13a] / [H13b] inserted into Door.java`) → старт →
Alt+B → Siege → Gludio → Sides → TP 30m. Смотреть: замах при ударе по воротам (у себя и у ботов; нет — `//aibot doorpacket mobius` и сказать мне);
каст Wild Hog / Golem 30 с; маги на воротах при ≤ 10 %; глава атаки поднимается по лестнице, 2–3 у подножия; внутри бьются группами. В `siege_gludio.log`:
«печать: лестницу к артефакту ... перекрывают», «ПЕЧАТЬ: ... начал читать». В debug.log: «нет прямой видимости 5 с», «далеко от своей группы», «по пути»,
«добивает ворота», «чужая осада». После тестов — `setup\15_siege_fast_cast_undo.bat`.

### Разбор теста Core 27.11d (Глудио, 27.11 11:38–11:46; siege_gludio.log, debug.log)
- Работает: стороны и отряды как записал ГМ; ключник Ulard открывает внутренние ворота своим и закрывает, когда у двери врагов больше; снайперские высоты
  (+392 внешние, +160 внутренние); каст Wild Hog 30 с и запасной Swoop после сбитого каста; отряды меняют задачу по падению ворот; фокус пати (Isvin за 7 с);
  автоохота и квесты на паузе только у участников осады.
- **Постамент Глудио** (геодата 19_21 разобрана по клеткам): артефакт (-18113,107972,-2480) стоит на полоске за перилами; наверх — лестница в 3 клетки
  (48) от пола зала (-2576) к круглой площадке (-2448), на лестнице два прохода в 1 клетку; правило ядра проходит только на площадке — 32 клетки, 105–200 от
  артефакта. Кольцо точек брало полоску за перилами (-18118,108051,-2456) — пути туда нет: главы стояли под постаментом.
- **13 атакующих простояли всю осаду на старте** (Galion, Dimis, Olear, Valna, Olein, Noror, Jorus, Fenan...): шаг 1 `act` («дальше 6500 от артефакта —
  назад к замку») — старт / HQ Глудио в 6510–6620 от артефакта, а `travel` к HQ «уже пришёл» — ни шага, ни задачи.
- Глава WarmVeil Wilix отдыхал сидя, когда пришло дежурство: просидел 6,5 мин («sitting ... MOVEMENT DISABLED»).
- Флагов не было: у Wilix Build HQ в откате с прошлого теста; Kalix и Oros дошли до зоны HQ, каст не начался (были заняты баффом) — а попытка записана
  на 30 мин. Без флага атакующие встают в городе.
- **Рес на осаде запрещён ядром**: Mobius CT0 (`ConditionPlayerCanResurrect`) в зоне идущей осады отказывает всем, кроме скилла 2393 (свиток более поздней
  хроники, в Interlude его нет) — рескьюеры доходили до тел, тела вставали через 3 мин.
- MerryPact (атака) и RavensOfShilen (защита) — один альянс EagleCirclePact: ядро не даёт союзникам бить друг друга, наш `sameSide` (клан или альянс) слал
  защитника Arys ресать атакующего Oros, Arix — Galka.
- Возврат из Глудио: путь через телепорт в Ruins of Agony / Gludin и 37 000–108 000 пешком (Oris, Wilis, Corna, Fenion); до замка напрямую ≈ 10 000.
- Машины: Perar (11:40), Noror, Jorus (11:45) вызвали Wild Hog после падения всех ворот; машина бьёт цель гнома (игроков) — «выстрел назад». Скорость
  Wild Hog 10, Siege Golem 40, Swoop 40; дальность: Wild Cannon 2500, Big Bang 2000, Siege Hammer 600.
- Многим нечем было ресать («рядом нечем воскресить»); поездки SHOP / CLAN_WH / BANK_OUT висели у участников осады, после смерти в городе — проверка поездки;
  ребаф только своей пати и вне боя; кучи — пачка шла к своим точкам с запасом 100–200 и вставала с одной стороны; ближники — в одну точку у цели.
- ПК-боты встают в «хаотичной» точке замка у Глудина (правило ядра) — путь назад длинный (не трогал).

### Core 27.11e — печать с площадки по геодате, никто не стоит на старте, рес по правилам Interlude (H14), флаги, машины по стенам, ребаф, не кучей (квиз 27.11, раунд 6) [~] компилируется, не проверено
Квиз: рес — «правила Интерлюда + пусть следят и ставят флаг, если его снесли»; союзники на разных сторонах — «моя ошибка, пусть так и остаётся; альянс
никогда не записывается в противоположную команду от своего альянса, а помогает ему и записывается за него»; машины — «Golem идёт, Hog вызывается заново»;
свитки — «Blessed, бесплатно, любая осада».
- [~] **Печать с площадки** (`AiSiegeSeal`, новый): поиск по клеткам геодаты (ходы, которые разрешает игра: флаг NSWE клетки, подъём до 40, спуск до 400) от
  пола перед артефактом (точка линии плана в 250–800 от него) — все достижимые клетки, где ядро примет печать (не ниже артефакта, до 42 выше, до 185 по 3D);
  лучшие — ближе к артефакту и не у перил, через 28; подножие лестницы — нижняя точка пути к лучшей. План (`AiSiegePlan.sealSpots / sealFoot`, `seal` = лучшая);
  нет точек — один поиск от главы в 1500 (раз в 30 с). Глава идёт к своей точке (у каждого клана атаки своя), хил — на свободную клетку площадки рядом,
  стражи лестницы — у подножия по геодате. Путь `AiSiegeClimb` годен, только если кончается в 60 по плоскости и 40 по высоте (было 120 / 80).
  Харнесс `SealGeoTest` на настоящей геодате 19_21: от пола зала, от пандуса и от двери холла — лучшая точка (-18120,108088,-2448) в 120 от артефакта,
  ни одной на полоске, подножие (-18120,108360,-2576); старое кольцо давало (-18118,108051,-2456) за перилами.
- [~] **Никто не стоит на старте** (`AiSiegeWar.act` шаг 1): «далеко» — дальше 6500 от артефакта **и** дальше 1200 от HQ **и** вне зоны осады; из города
  в пределах поиска пути (14 000) — напрямую по геодате (`AiSiegeClimb.walk` к HQ), нет пути — путешествие как раньше. Дежурство осады поднимает сидящего.
- [~] **Рес по правилам Interlude** (крючок **H14** в сборке 09, `ConditionPlayerCanResurrect`): последняя ветка «в осаде нельзя» → можно; остались проверки
  ядра «защитник — пока есть контрольная башня», «атакующий — пока стоит флаг клана», «без клана — нельзя». Модуль: `AiSiegeWar.raisable` — тела, которые
  нельзя поднять, не получают рескьюера и встают сразу («флага клана нет — рес невозможен»).
- [~] **Свои ресают своих** (`AiSiegeWar.sameSide`): в идущей осаде решает сторона (атака — атака, защита — защита), вне осады — клан или альянс.
- [~] **50 Blessed** (`AiRevive.siegeScrolls`): при назначении дежурства (тест и настоящая осада) — до 50 благословенных свитков (3 с, опыт назад) бесплатно.
  **06.12 убрано** (квиз 06.12): Blessed на осаду не берутся; обычные 20–25 — подготовкой (`AiRevive.prep`).
- [~] **Флаги** (`AiSiege.headquarters`): следующая попытка — через 5 с, если каст не начался, через 15 с после начатого; оба скилла флага (Build
  Headquarters 30 мин, Build Advanced Headquarters 60 мин) в откате — проверка раз в минуту; флаг снесли — «штаб: флаг ... снесли», глава ставит новый (не
  во время печати и не когда путь к артефакту открыт рядом с ним). Тестовая осада ГМ сбрасывает откат флага у глав атаки.
- [~] **Машины** (`AiSiegeWar.machineTarget / engine / guardMachine`): цель — внешние ворота → стена маршрута в обход (2 или 3 на карте) → ворота замка
  (4); ломать нечего — машину не вызывают, гном дерётся. Вызов — у цели (Golem в 120 от поста ворот, Swoop 350, Hog 600). Цель вне досягаемости: Golem /
  Swoop идут к ней (гном рядом), Wild Hog отзывается и вызывается у новой цели (не считается «уничтожен»). Машина с приказом бьёт только сооружение
  (`AiTactics.petAttack` не уводит её на людей); гном у машины: враг в 700 от неё → бой, иначе бьёт ту же стену / ворота (ближник подходит и к стене).
- [~] **Ребаф** (`AiCombat.partyBuff`, `AiBuffs.nextPartyBuff`): на осаде бафер бафает пати, затем своих по стороне осады в 700 (меньше бафов — первым), и
  между ударами в бою. **Поездки**: дежурство осады снимает поездку, смерть на осаде не запускает проверку поездки.
- [~] **Не кучей**: в бою на осаде бот, у которого свой ближе 30, шагает на свободную сторону цели на том же расстоянии (не чаще 2,5 с; ближник — через 35°,
  дальний — через 15°); ходьба отряда к своим точкам `ring` — с запасом 45 (было 100–200).
- [~] **Альянс** (`AiSiege.registerVotes`): союзник уже записан — клан записывается на ту же сторону без голосования; голосование «за атаку» перед записью
  смотрит, не встал ли союзник в защиту; бот-владелец сразу утверждает защиту своих союзников (и союзников защитников).
- Модуль 93 файла собран javac 21 против ядра — 0 ошибок; H14 проверен регулярным выражением на исходнике ядра (1 совпадение, итог — «canResurrect = true»);
  харнесс `SealGeoTest` 14 ok, `SiegeDefenceTest` ALL OK 22, `CraftLabTest` ALL OK 65.

**Проверка** (пользователь): сервер остановлен → сборка 09 (в логе `[H14] inserted into ConditionPlayerCanResurrect.java`) → старт → Alt+B → Siege → Gludio
→ Sides (союзников — на одну сторону) → TP 30m. В `siege_gludio.log`: «штаб: ... ставит флаг», «рес: ... идёт поднять» только свои, «рес: ... на ногах»,
«осадное орудие: ... на ворота / стена», «... не достаёт до ..., отзывает». В game-логе сервера: «AiSiegePlan: Gludio - печать по геодате ... подножие
лестницы». В игре: глава атаки поднимается на круглую площадку и читает, 2–3 у подножия; у старта никто не стоит. Перед выключением — **End now** в панели
осады. После тестов — `setup\15_siege_fast_cast_undo.bat`.

### Core 27.11f — TP-старт тестовой осады фуловым, банки маны всем ботам (квиз 27.11, раунд 7) [~] компилируется, не проверено
Пользователь 27.11 13:17: «все участники тестовой осады, телепортированные кнопкой TP30, TP1h и т. д., — фуловые (фулл мана, ЦП, ХП)»; «выдай каждому боту на
сервере разово 500 банок маны, сделай их доступными к покупке всем ботам, а не только бишопам — кумарит, когда два мага руками дерутся полчаса; пусть
периодически пополняют (не на осаде), экономят и не тратят много; только перед осадой (не тестовой) покупают побольше». Квиз: при TP-старте — поднять
мёртвых, сбросить откаты, живых игроков тоже; цена — 3 000; пьют — бой с людьми, осада, РБ (MP < 20 %), на охоте нет; запас — 20 обычно, к осаде маги до 500,
воины до 200, не хватает — резерв из банка не тратить, сколько хватит.
- [~] **TP-старт** (`AiSiege.placeDuty`): дежурные боты замка — мёртвые встают (`doRevive`), все на местах получают полные HP / MP / CP и сброс откатов скиллов;
  живые игроки записанных кланов и владельца (онлайн) — телепорт (атака — зона HQ, защита — у артефакта), подъём мёртвых, фулл, откаты, сообщение в чат.
  Лог осады: «телепорт на места: N bot(s) at their places, raised M, players ... - full HP / MP / CP, skills' reuse reset». Кнопка `pos` делает то же.
- [~] **Цена и покупка**: Mana Potion 728 — всем ботам в ГМ-шопе по 3 000 (было 20 000 и только для Бишопов; заказ клана для Бишопов — тоже 3 000).
  В любом походе в город — до 20, не больше 10 % наличных этого похода после обязательного, банк не трогается; ради банок поход не начинается.
- [~] **Перед настоящей осадой** (`AiRevive.siegeMana`, не тестовая, больше 10 мин до старта, после свитков воскрешения): маги / хилы / бафферы-маги / саммонеры —
  до 500, воины — до 200; только из сумки (оставляет 20 000 на дорогу), сколько хватит; поход в ГМ-шоп поручением (debug: «перед осадой покупает банки маны»).
- [~] **Пьют** при MP < 20 %, по одной банке (откат 0,5 с), любой класс: бой с игроком (`AiCombat`), идущая осада, РБ; Бишопы на РБ — как было (30 % / 45 %).
  На охоте не пьют. В debug.log: «mana potion (MP x/y, left n)».
- [~] **Склад клана**: не-Бишопы свои банки больше не сдают в склад клана.
- [~] **Подарок 500** (`data\aibots\mana_gift.json`): на первом старте после сборки — каждому боту сервера, кто в мире (кто не вошёл — при входе); новые боты
  потом не получают. Лог сервера: «AiRevive: N bot(s) got 500 mana potions (one-time gift)».
- Модуль 93 файла собран javac 21 против GameServer.jar (сборка 27.11 12:58) — 0 ошибок; харнесс `Core2711fTest` (план похода по реальному kb) — ALL OK, 18.

**Проверка** (пользователь): сервер остановлен → сборка 09 → старт. В логе сервера — «AiRevive: N bot(s) got 500 mana potions»; Alt+B → бот → инвентарь:
Mana Potion 500. Тестовая осада: Alt+B → Siege → Gludio → Sides → TP 30m → в бою боты фуловые, мёртвые до старта стоят на местах; если ты в записанном
клане — тебя тоже перенесёт, фулл и без откатов. В `siege_gludio.log`: «телепорт на места: ...». В debug.log у магов в PvP / на осаде — «mana potion».
Поход в город: «Mana Potion xN (GM shop, 3000 for bots)» в плане, «купил в ГМ-шопе Mana Potion xN по 3000 адены».

### Core 27.11g — крафтер без маленького голема, маги на воротах только с 10 % (пользователь 27.11 16:50, без квиза — две точные правки) [~] компилируется, не проверено
- [~] **Крафтер на осаде** (`AiPet`): бот, знающий осадную машину (13 Siege Golem, 299 Wild Hog, 448 Swoop), на дежурстве осады не вызывает обычного
  слугу (Summon Mechanic Golem) и не восстанавливает сохранённого — машины вызывает только `AiSiegeWar.engine`; осадные машины исключены из
  `servitorSkills` всегда. Было: в 11:46 Jorus — «summon: Summon Mechanic Golem» по откату, `engine` его отзывал, `AiPet` звал снова.
- [~] **Маги и ворота** (`AiSiegeWar.breach / finishing`, `AiCombat.structureTick`): NUKER бьёт створку только при ≤ 10 % её HP; выше — бьёт врагов в
  1200 от ворот («маг бьёт ... ворота ещё выше 10 %»), иначе ждёт в 350 от створки («бережёт ману»); бой с дверью выше 10 % маг сразу бросает. Саммонер
  выше 10 % не кастует в ворота — бьёт его пет.
- Модуль собран javac 21 — 0 ошибок (на файлах 27.11f с ПК); харнесс `SiegeDefenceTest` 22, `CraftLabTest` 65, `SealGeoTest` 14 — ALL OK.

### Разбор теста Core 27.11g (Глудио, 27.11 17:58–18:03; siege_gludio.log, debug.log) — скриншот пользователя «три кабана друг на друге, ворота никто не бьёт»
- Работает: TP-старт — 69 ботов на местах, подняты мёртвые, фулл HP / MP / CP, откаты сброшены; три флага за 12 с; 500 банок маны выданы всем (mana_gift.json).
- **Ворота 19210001 / 19210002 — 100 % все 5 минут** при 35 атакующих «у ворот». Ядро меряет дистанцию до двери от её позиции — это угол створки у стены
  (петля, `pos` в Doors.xml), а не створка: ближник достаёт с ~65 (оружие 40 + радиусы). Боты стояли в 100–115 от петли посреди створки (Dimus: «ENGAGE door
  d=115 … lost the enemy (distance 103) after 180 s»), а ближе ядро не ведёт (`getValidLocation`: «дверь между»). `doorFace` ставил точку от петли к посту
  ворот с дорожками ±90 — часть дорожек в арке, остальные вне досягаемости.
- **Кабаны не стреляли**: `Summon#useMagic` отказывает физическому скиллу, если `PathFinding` не нашёл пути до цели, а до закрытой двери пути нет никогда.
- **Три кабана в одной точке**: у всех гномов одна цель (`machineTarget` — внешние ворота) и одно место (`machineSpot`).
- **Гномы и защита «дрались» через закрытые ворота**: защита D5 стояла за створкой (y 113046), гномы — перед ней (y 113101), 35–45 друг от друга, а дверь
  между («… у нашей машины»).

### Core 27.11h — петля створки, гномы по разным целям, выстрел машины по двери, без драк через ворота (квиз 27.11, раунд 8) [x] проверено 27.11 18:33 (пользователь: «уже гораздо лучше»)
Квиз: гномы — «1 на ворота, остальные на стены»; ближники без места — «охранять машины и ломающих».
- [~] **Петля** (`AiSiegeSeal.hitSpots`, `AiSiegeWar.hitSlot`): места ближников у створки ищутся по геодате один раз — клетки, куда можно дойти от поста ворот
  снаружи, не сквозь створку, не ближе 12 к её лицу и в 56 от петли; до 5 на створку. Глудио (харнесс на 19_21): западная створка — 3 места (петля в арке),
  восточная — 5. Ближник-ломающий занимает место (створка, где свободнее), идёт точно на него (8) и бьёт; мест нет — охрана. В логе осады: «петля ворота
  outter #19210001 (…): мест для ближников N […]».
- [~] **Охрана** (`guardWorks`): ближник без места и вся пачка у стены — бьют врага у своей машины (машины делятся по имени, у стены — свои машины первыми),
  у любой нашей машины (500), у ломающих (700), стражу; иначе стоят у машины (160) или за ломающими.
- [~] **Стены — только машинам** (`Door#reduceCurrentHp`): у стены никто кроме машин её не бьёт; маги стены не добивают (`weakGate`).
- [~] **Гномы врозь** (`machineTargetOf`, `machineLane`, `AiSiegePlan.Plan.walls`): гномы атаки по имени — первый на ворота (`machineTarget`), второй — стена
  кратчайшего обхода, третий — другая стена, дальше — снова ворота; стена пала — следующая стоящая стена, потом ворота. Несколько машин у одной цели —
  в 220 в стороны (вправо, влево, дальше). План помнит все стены: «стены для машин: …». В логе: «осадное орудие: … призывает … на стена wall #19210003 (место 2) у …».
- [~] **Выстрел по двери** (`machineHit`): скилл машины по двери — `doCast` в обход проверки пути `useMagic` (дальность, MP, откат проверяются). В логе
  осады на каждый выстрел: «осадное орудие: Wild Hog Cannon (Wilin) бьёт ворота outter #19210001 (N%)».
- [~] **Не через ворота** (`AiSiegeWar.doorBetween`): враг за закрытой дверью / стеной — не цель (`nearestFoe`, `nearestFoeTo`, `hitter`, `AiSiegeDefence.pick`,
  `AiSiege.fightBlock`: «ENGAGE REFUSED … за закрытыми воротами»). Гном у машины на воротах бьёт створку со свободного места у петли.
- Слито с параллельной 27.11g (маги на воротах с 10 %, крафтер без малого голема): ветка стены в `breach` — перед правилом магов, их «маг бьёт … у ворот»
  теперь не берёт защиту за закрытой створкой.
- Модуль 93 файла собран javac 21 против GameServer.jar — 0 ошибок; харнессы `tools\siege_hinge_test`: `HingeGeoTest` (геодата 19_21: места у обеих петель,
  все в 56, снаружи, на полу моста; стена — без мест) ALL OK 10, `MachineSpreadTest` (ворота / стена / другая стена / ворота; 5 гномов — 5 мест; 220 в сторону)
  ALL OK 8.

**Проверка** (пользователь): сервер остановлен → сборка 09 → старт → Alt+B → Siege → Gludio → Sides → TP 30m. В игре: у створок ближники стоят у краёв
(западный — в арке, восточный — у правого края), створки теряют HP; кабаны в разных местах — у ворот и у стен. В `siege_gludio.log`: «петля …: мест для
ближников 3 / 5», «осадное орудие: … на стена wall #…», «… бьёт ворота outter #… (N%)», ворота < 100 %. В debug.log: «ломает … у петли», «охраняет машину»,
«ENGAGE REFUSED … за закрытыми воротами».

### Разбор теста Core 27.11h (27.11 18:33–18:43, Gludio, TP-старт; siege_gludio.log, debug.log)
Хорошо: места у петель (внешние ворота 3 + 5, внутренние 5 + 5); кабаны врозь (Jorus — ворота, Noror и Wilin — восточная стена); внешние ворота пали
18:36:20, внутренние 19210005 — 18:37:20; флаги у трёх кланов; TP-старт — 66 ботов фуловыми; банки маны пьются (785 раз за 10 мин); драк сквозь ворота нет.
Плохо:
- **Печати не было ни одной за 6 мин после пролома.** Kiris (глава атаки) бежал к артефакту, но 4 раза влезал в бои рефлексов AiCombat («охотится на
  убийцу Jorvin», «защищает Vlaok от Dimor»); Oros застрял в толпе у ворот — AiMove счёл это ямой («CAUGHT»), сохранил ловушку и ушёл в город по /unstuck.
- **Пачки артефакта ушли из зала** (в отчётах «артефакт 0» у WildLegion и HostOfEmber с 18:37:32): «защищает X от Y» тянул их на 1000+ к воротам.
- **Красные ники**: 294 «охотится на убийцу» и 314 «ENGAGE REFUSED … одна сторона осады» — свои охотились на своих (Oran на Vlaos), баф союзника
  читался как нападение (Rusna «защищает Orion от Fenan»).
- **Песни / танцы / чанты по кругу**: союзнику из чужой пати выбирался баф с целью PARTY — он кастуется на себя и до союзника не доходит, бот повторял
  (Arys — 37 раз Dance of the Mystic); банки: Rusys 122, Kiris 98, Ulard 85, Arys 77.
- **Стены**: «стены для машин: wall #19210004, wall #19210004» — путь «через западную стену» шёл сквозь восточную (другие стены не закрыты в его плане).
- **Гном ворот** после падения внешних ворот ушёл на стену (`machineTarget` предпочитал стену внутренним воротам) — «не достаёт до стена wall».
- 104 смерти и 68 ресов за 10 мин: бьют ближайшего (танки / воины спереди), а не хилов и магов.
- Не тронуто: «Mass Gatekeeper — нет такой кнопки», «ворота inner открыты, а закрыть некому».

### Core 27.11i — прорыв главы к печати, зов на помощь у артефакта, приоритет целей, карма и SoE после осады (квиз 27.11, раунд 9) [x] проверено 27.11 19:30 (пользователь: «лучше»)
Просьба пользователя (27.11 18:51) + квиз: прорыв — «глава не дерётся, свита кольцом»; защита артефакта — «при проигрыше, 1–2 пачки»; цели — «дестр перед
танками; хил, на которого напали, отбегает и лечит, а того, кто бьёт хила, фокусят»; после осады — «карма всем, SoE после любой».
- [~] **Прорыв к печати** (`AiSiegeWar.sealRun`): глава атакующего клана, у которого путь открыт (или он уже в 400 от места печати), не бьёт и не отвечает
  на удары (`AiCombat.engage` / `decide` — только зов на помощь своим), никому не помогает (`protectFriend`, `helpFriend`), не лечит других, не ресает и не бафает
  по дороге, бой, если был, бросает (`inFight`). Свита: бьёт только того, кто бьёт главу или стоит на его пути (в 250 от линии глава → печать, до 700 вперёд,
  `wayBlocker`), иначе бежит кольцом 180 вокруг главы; глава ушёл дальше 600, а её враг не на главе — бросает бой и догоняет (`escortLost`). Хил свиты — при
  главе, лестницу держат 2–3 (как было). В логе осады: «прорыв: Kiris бежит к печати (… до артефакта), свита кольцом, остальные отряды - в зал».
- [~] **Остальные пачки атаки** (`breach`, путь открыт): сначала тот, кто бьёт бегущего главу (своего клана первым, потом союзного), враги в 700 от него,
  потом защитники зала (900 от печати), потом рядом; иначе в зал (кольцо 350 у печати). В debug.log: «прикрывает прорыв Kiris к печати», «связывает
  защитников зала».
- [~] **Зов на помощь у артефакта** (`AiSiegeWar.artHelp`, каждый такт войны): пачки артефакта не уходят из зала (подтягиваются к группе только внутри
  зала, `AiSiegeDefence.hold`; на осаде помогают только своей пати или другу в 600, `helpFriend`). Зовут, когда глава атаки читает печать (в 400),
  атакующих в зале (900) ≥ 3 и в 1,5 раза больше защитников там, или пол-отряда артефакта мертвы; идёт ближайшая пачка ворот (две — при печати или
  перевесе в 2,5 раза), держит зал как пачка артефакта; назад к воротам после 30 с без атакующих в зале. В логе: «зов на помощь к артефакту (…): идут D4»,
  «помощь артефакту окончена: зал чист 30 с - D4 назад к воротам».
- [~] **Приоритет целей** (`AiTactics.killOrder`): хил 0 → маг / саммонер 1 → баффер 2 → лучник 3 → даггер / тиран в 500 от бота 4 → воин (дальний даггер /
  тиран) 5 → дестр (Orc Raider / Destroyer / Titan) 6 → танк 7. Везде: фокус пати (`AiTacticsFight.focus`, ушёл от файла class_tactics «focus»), цели
  осады (`nearestFoe`, `nearestFoeTo`, `leaderThreat`, `AiSiege.nearestEnemy`: порядок × 400 + дистанция — хил в 1000 раньше танка в 100), посты
  защиты (`AiSiegeDefence.pick`). Тот, кто бьёт нашего хила (пати / клан / альянс), — фокус всей пати, у всех ролей, кроме хилов (было: танки и воины).
- [~] **Дестры** (`AiTacticsFight.destroyerControl`): дестр врага в 600 без нашего дебафа — все, кроме хилов, сначала вешают контроль / ослабление из
  плана класса («control») и профиля («weaken») — слоу, рут, сон, хамстринг — по шансам ядра, раз в 1,5 с; дальники (kite-роли) от дестра в 350, который не
  держится, отходят на 350 и бьют с дистанции. Ближники бьют дестра последним перед танками (на постах защиты — как было, его держит танк).
- [~] **Хил под ударом** (`AiTacticsSupport.support`): ближник в 350 бьёт хила — шаг прочь (за своего танка, если он в 900, иначе от врага на 350) раз в 2,5 с,
  между шагами — лечение. В debug.log: «отбегает от X за Y и лечит дальше».
- [~] **Карма** (`AiSiege.clearKarma`): старт тестовой осады (TP и марш) и её конец — карма 0 у ботов дежурства и живых игроков сторон (атака, защита,
  владелец). В логе осады: «debug: карма снята до 0 у N …», «debug: после прогона карма снята до 0 у N».
- [~] **После любой осады** (`AiBot.afterSiege`, из `AiSiege.fastTick` при конце): бот дежурства бросает бой, охота строит план заново; живой вне города —
  SoE (нет свитка — /unstuck), мёртвый перестаёт ждать реса и встаёт в городе. В логе: «осада окончена: N бот(ов) осады - SoE в город и дальше по своим делам».
- [~] **Баги по логу**: песни / танцы / чанты (цель PARTY, PARTY_CLAN) союзникам из чужой пати не выбираются (`AiBuffs.nextPartyBuff`); на дежурстве осады
  нет охоты на красных (`huntRedOrPk`) и «защиты» от своей стороны (`protectFriend`, `helpFriend` — по `fightBlock`); застревание на дежурстве — не яма
  (`AiMove`: ни ловушки, ни /unstuck), сторож прогресса N1 дежурство не трогает (`AiBot.progressWatch`); план стены закрывает все другие стены, в список
  машин — стена, ради которой путь, один раз (`AiSiegePlan`); гном ворот после падения ворот — на следующие ворота пути, стена — когда ворот нет
  (`machineTarget`).
- Модуль 93 файла собран javac 21 против GameServer.jar — 0 ошибок; харнессы: `MachineSpreadTest` ALL OK 11 (+ внешние пали → гном 1 на внутренние,
  гном 2 на стене; обе пали → стена), `HingeGeoTest` ALL OK 10, `Core2711fTest` ALL OK 18.

**Проверка** (пользователь): сервер остановлен → сборка 09 → старт → Alt+B → Siege → Gludio → Sides → TP 30m. В логе осады: «debug: карма снята до 0»,
«стены для машин: стена wall #19210003, стена wall #19210004» (или одна, если путь только один), после внутренних ворот — «прорыв: … бежит к печати»,
«ПЕЧАТЬ: … начал читать Seal of Ruler», «зов на помощь к артефакту», в конце «осада окончена: N бот(ов) …». В debug.log: «ENGAGE REFUSED … прорыв к печати»,
«свита главы - …», «прикрывает прорыв», «фокус пати: <хил / маг>», «дестр … близко - сначала …», «отбегает от …»; нет «охотится на убийцу» на осаде;
банок маны заметно меньше (нет круга песен). После конца — боты читают SoE и уходят по делам.

### Разбор теста Core 27.11i (27.11 19:30–19:40, Gludio, TP-старт; siege_gludio.log, debug.1.log, скрины пользователя)
Хорошо: «стены для машин: стена wall #19210004, стена wall #19210003» (обе); кабаны врозь (Dimiel — ворота, Noror — западная, Jorus — восточная стена);
внешние пали 19:32:18, внутренние 19210005 — 19:34:12, восточная стена — 19:36:42; карма снята; в конце «осада окончена: 56 бот(ов) - SoE», Wilix
после осады ушёл к Manor Manager и дальше по делам.
Плохо:
- **Главы рванули в 19:32:22 в открытые ворота**: ключник защиты открыл inner для своих, `Gate.down()` считал открытую створку проломом → `p.open()` →
  «прорыв» трёх глав (5 450 до артефакта), их разбили у ворот.
- **Печати нет**: Wilix после пролома встал в 900 от артефакта (-18392,108984) и 3 мин стоял — путь по этажам из двора не находился («не находит пути»
  6 раз).
- **Пользователь (скрины)**: атакующие идут маленькими пачками и их блокируют у входа; лучник защиты стоит в нише у стены и не стреляет, хотя мог выйти
  на дистанцию и найти, откуда видно; маги атаки кучей у двери рядом со своими ближниками — дестр влетел и разобрал.
- Бафов мало: песни / танцы в бою не обновлялись (SWS / BD бафают только вне боя), порядок бафа — «живые сначала», не по нужде.
- error0.log: NPE в `AiChronicle.close` (гонка двух потоков) — не от осады.

### Core 27.11j — подарок A / S, позиция дальников, волна атаки, отряд сопровождения, бафы по нужде (квиз 27.11, раунд 10) [~] компилируется, не проверено
Квиз: экипировка — «разово всем 61+ сейчас»; дальники — «макс. дальность, видимость, врозь»; атака — «волна всей коалицией, но пачка КЛа и ещё одна пачка
сопровождают его, чтобы он кастанул, остальные отвлекают, кайтят и дерутся»; бафы — «ДД и хилы первыми, без кругов».
- [~] **Подарок** (`AiGearGift`, `data\aibots\gear_gift.json`): на первом старте после сборки все боты сервера в списке; бот в мире и 61–75 ур. — A-грейд
  роли его класса (kb\class_gear.json: оружие, весь сет, бижа без эпиков — Majestic, щит у танка), 76+ — S (Tateossian); старое снаряжение — на склад;
  5 000 сосок грейда (магам — Blessed Spiritshot), лучникам 2 000 стрел грейда (Mithril / Shining), всем 500 Greater CP Potion. Ниже 61 — без подарка.
  Лог сервера: «AiGearGift: N bot(s) got …», по боту — что надето и вес.
- [~] **Позиция дальников** (`AiTacticsPos`, групповой бой и осада): лучники, маги, саммонеры встают на 90 / 80 / 70 % своей досягаемости от цели со
  стороны своих, где цель видна по геодате и нет закрытой двери, нет вражеского ближника в 500 и врага в 300; врозь (150 от пятна другого дальника,
  не у своей кучи ближников); раз в 1,5 с; цель не видна ни откуда — видимая по приоритету. В debug.log: «позиция: N от X, видит цель», «X не видно - бьёт
  видимого Y». У ворот дальники атаки — на краю досягаемости (400–800) от створки, 110 врозь. Дальники защиты берут цель и невидимую с поста — и выходят
  на видимость.
- [~] **Волна** (`AiSiegeWar.wave`): створка сломана (не открыта ключником) — вся атака собирается у пролома снаружи, пока там не 70 % живых (без гномов у
  машин) или 40 с; потом заходит разом. Глава бежит к печати только после волны. Поднятые на флаге атакующие ждут группу из 4 до 30 с. В логе осады:
  «волна: … пали - атака собирается у пролома …», «волна: у пролома … N из M - заходят разом».
- [~] **Отряд сопровождения**: у клана атаки второй отряд (больше живых) при прорыве держит внешнее кольцо 280 вокруг главы — бьёт бьющего главу и
  стоящего на пути, бросает бой, если глава ушёл на 600; свита главы — внутреннее кольцо; остальные отряды — в зал, отвлекают. В debug.log: «отряд
  сопровождения - …», «сопровождает … к печати».
- [~] **Бафы**: порядок — почти голый (бафов < 4, только что поднятый) → хилы → урон → танки → бафферы, живой игрок раньше бота того же ранга, союзники
  осады после пати; на осаде баф раз в 1,5 с, в бою — и у SWS / BD (песни, танцы); Prophet, Hierophant, EE, Eva's Saint, SE, Shillien Saint на осаде не
  бьют (баф, дебаф, хил); TP-старт — ребаф сразу. Без кругов: песни только своей пати (27.11i), «не легло» — 3 мин блок (как было).
- [~] **Баги**: открытая ключником створка — не пролом (`Gate.broken`, `Plan.breached`); глава идёт к подножию лестницы обычным ходом, по этажам — от
  подножия (`sealCast`); лог «прорыв» повторяется после закрытия пути; NPE `AiChronicle.close`.
- Модуль 95 файлов собран javac 21 против GameServer.jar — 0 ошибок; харнессы `MachineSpreadTest` ALL OK 11, `HingeGeoTest` ALL OK 10,
  `Core2711fTest` ALL OK 18.

**Проверка** (пользователь): сервер остановлен → сборка 09 → старт (в логе сервера «AiGearGift: … got the A / S gear gift») → в игре боты 61+ в A / S →
Alt+B → Siege → Gludio → Sides → TP 30m. В логе осады: «волна: … пали», «волна: у пролома … заходят разом», «прорыв: … бежит к печати» только после
внутренних ворот, «ПЕЧАТЬ: …». В игре: лучники и маги стоят далеко и врозь, выходят из-за стен на видимость; ПП / EE / SE не бьют; на ДД и хилах полный
баф, песни и танцы.

### Core 28.11 — разбор смертей и воспоминания на 4B, когда чат свободен (квиз «вариант 2») [~] компилируется, не проверено
Повод (сессия 27.11 20:32–23:31, 138 ботов, логи моделей): 8B занята 99 % (легенды 51 по ~83 с, разбор смертей 17, воспоминания 8, главы 5),
241 разбор смерти не поставлен («background busy»); 4B занята 33 %. Квиз: «вариант 2, чтобы не повлияло на процессы и на скорость ответа в чате».
- [~] **Маршрут**: `life.ini` `ChatLaneJobs = DEATH ANALYSIS, MEMORY` — эти задачи идут на 4B (чат :8080); легенды, хроника, биографии — на 8B. Пусто — всё
  на 8B, как раньше. Упала 4B — тоже на 8B.
- [~] **Не мешает**: старт только когда на 4B ничего не идёт и не ждёт (игрок, речь ботов, решения), не раньше `ChatJobQuietSeconds` 60 с после реплики
  игрока, не чаще `ChatJobsPerMinute` 3 в минуту, по одной; реплика игрока обрывает идущую (задача ждёт конца тишины и идёт снова). Решение / речь бота
  ждут её конца — до ~5 с.
- Модуль: правки `AiLlm`, `AiLife` — javac 27 против GameServer.jar 27.11 20:28, 0 ошибок; харнесс `tools\llm_lane_test\ChatLaneJobsTest` (поддельный
  llama-server `fake_llm.py`) ALL OK 26: реплика игрока при идущей задаче — ответ 1 511 мс при модели 1 500 мс.
Устройство — ARCHITECTURE 18zu.

**Проверка** (пользователь): сервер остановлен → сборка 09 → старт. В логе сервера: `AiLife: … on the chat model: DEATH ANALYSIS, MEMORY (3/min, quiet 60 s
after a player)`; в `life.ini` — три новых ключа. Через 1–2 ч в debug.log: `DEATH ANALYSIS -> answer … (chat model, background)` десятками в час,
«model analysis not queued» — заметно меньше 80 в час; `MEMORY … (chat model, background)`; ответы ботов игроку — как раньше (~5 с); окно 4B — запросы чаще,
окно 8B — только LEGEND / CHRONICLE / BIO. Не понравится — `ChatLaneJobs =` (пусто) и `//aibot reload`.

### Разбор лаборатории 28.11 11:48–18:04 и прогона 13:51–18:22 — «боты до сих пор в C, крафт не доходит до вещи» (разбор Claude 28.11 вечер)
Логи: `craftlab_report.txt` (375 мин, 31 лаб-бот), `craftlab.log`, `debug.9 … debug.1` + `debug.log` (13:51–18:22, ~2,3 млн строк).
**Итог.** За 4,5 ч — **ни одной вещи B / A / S**: CRAFT SUCCESS только промежуточные материалы (Crafted Leather 108, Leather 84, Steel 36, Compound
Braid 36 …). Лаборатория: CRAFT 0, WEAR 0, FARM 1, CRAFT_BUY — один раз за 375 мин (Lb51TreasureHunt). Основные боты 61–66 ур. — оружие C (weapon grade 2).
- **Причина 1 — сумки упёрлись в лимит 250 ячеек** (Player.ini `MaximumSlotsForNoDwarf = 250`, `AutoLootSlotLimit = True`: при nonQuestSize > 250 ядро не даёт
  даже добавить к существующей стопке). Всё, чего нет в KB, `AiBrain.use` держал в сумке навсегда (KEEP): **лайфстоуны, свитки заточки и спеллбуки — не
  стопкуются** (одна ячейка на штуку; kb\items.json: 40 / 30 / 338 таких id), бесплатные заряды и стрелы старых грейдов, краски, ключи. Подборы: Life Stone
  ~590 за 4,5 ч, спеллбуки ~200. Сумки 200–640 ячеек у ~половины ботов. Следствия: **3 376 сделок Рынка «Your bag is full»** (рецепты целей: Blue Wolf Gloves 268,
  Doom Gloves 136, Sealed Majestic Boots 132 — на Рынке они были: у Lb60Bishop 370 рецептов Doom Gloves), **753 покупки у NPC «no inventory slot»**
  (кристаллы / гемы цели), **911 выемок со склада «took 0/»**, 346 «bag STILL FULL after the trip». Пример: Lb51TreasureHunt 18:11 — всё на Doom Gloves собрано, CRAFT_BUY
  «withdraw Doom Gloves Part: took 0/13», «CANNOT buy Crystal: B-Grade x8: no inventory slot».
- **Причина 2 — правило 26.11c «61+ в C без B-частей — сразу A»** (`AiCraft.armorTarget / weaponTarget`). Цели основных ботов 61–66 — Sealed DC / Majestic / Tallum,
  Carnage Bow, Tallum Blade: Sealed-рецепт, 13 частей, Maestro Anvil Lock, 40–140 Crafted Leather, 22–49 кристаллов B, 43–112 гемов B (Carnage Bow — 219 / 143),
  распечатка у Маммона за AA. **Majestic Boots — кристаллы и гемы A без источника вовсе** («no source yet: Crystal: A-Grade, Gemstone A»). Лаб-боты 51→61 бросали
  почти готовую B-цель ради A (Lb51Gladiator: 13 частей BW Gloves, кожа, Asofe — не хватало рецепта; на 62 — Majestic Boots). Квиз 28.11: **оставить «сразу A»** (решение пользователя).
- **Причина 3 — ошибка SMITH:** выемка адены со склада не удалась → шаг повторял её каждые 3 с без конца (`_stepStarted` сбрасывался). Lb51BountyHunter (624 ячейки)
  простоял в Гиране 25+ мин, 397 попыток «withdraw Adena: took 0/643887».
- Прочее: флип цели при потере уровня (Oleeth 61 → A, умер → 60 → B) — по правилу; основные боты 61+, не бывшие 61+ при подарке 27.11j, подарка не получили (по правилу «разово»).

### Core 28.11b — сумка не забивается, заточка до +6, лайфстоуны в оружие, замена сгоревшего (квиз 28.11) [~] компилируется, не проверено
**Ответы квиза (по смыслу; №1–2 — ответы пользователя, №3–4 без ответа — взято по умолчанию).** 1) Цель 61+ в C без B-частей — **оставить сразу A** (как 26.11c).
2) Сумка: «спеллбуки — NPC; лайфстоуны — вставлять самому в своё оружие, если оно подходящего грейда, и ловить полезный скилл; поймал — пользоваться; лишние лайфстоуны —
на Рынок; незнакомое — на склад; стрелы и прочие расходники не по уровню — NPC; разгружать инвентарь, мусор — NPC или Рынок, оставлять только полезное; клан-яйца и вещи
вроде Lunargent, Moonstone Shard — если самому не нужны, на Рынок; попадается заточка — точить оружие до +6, шмот и бижу тоже до +6, не больше; сгорело оружие —
купить, попросить, надеть со склада или из сумки; часть сета — так же (купить, скрафтить, попросить в клане)». 3) (без ответа) — все три защиты: кузнец не зацикливается,
Рынок не покупает без места, крафт освобождает место заранее. 4) (без ответа) — лабораторию **перезапустить с нуля** после сборки.

- [~] **Сумка** (`AiBag`, логика): `AiSocial.sortBag` → то, что `AiBrain.use` держал (неизвестное KB и запасы), решает `AiBag.refine`: квестовое — KEEP (ядро не считает
  его в лимите); **лайфстоуны** — 2 лучших доступных по уровню KEEP для своего оружия (пока на нём нет полезного скилла), до 20 (сумка + склад, дорогие первыми) — TRADE
  (Рынок), остальное — NPC; **свитки заточки** — KEEP, если их берёт надетая вещь ниже +6, до 20 — на склад (Рынок их выставляет, как с 16.11d), остальное — NPC;
  **спеллбуки** (Spellbook / Amulet / Blueprint / Ancient … — боты учат скиллы без книг) — NPC; **клан-яйца** — главе KEEP, остальным TRADE; **Lunargent** — 5 KEEP
  (Noblesse #241), лишнее TRADE; **Moonstone Shard** — TRADE; **заряды / стрелы ниже грейда оружия** (стрелы без лука — все; новичковые при грейде D+) — NPC, ничего
  не продаётся, пока оружие не надето (сгорело); запасы своего грейда — KEEP; **прочее незнакомое** (краски, ключи…) — склад, при полном складе — NPC.
  Выросший шмот ждёт лот Рынка в сумке, только пока свободно ≥ 40 ячеек (`AiBag.ROOM_HOLD`). Новичковые заряды (не продаются и не на склад) — уничтожаются в WAREHOUSE_IN.
- [~] **Рынок** (`AiBazaarBot`): при < 3 свободных ячеек не покупает (лог раз в 10 мин); выставляет лайфстоуны, клан-яйца, Lunargent / Moonstone Shard по цене предмета
  ×(1,1 + 0,3 × жадность); свитки, которые бот читает сам, не выставляет.
- [~] **Крафт** (`AiTrip` CRAFT_BUY): у кладовщика сначала место — STORE / TRADE сумки на склад до ≥ 10 свободных (`AiSocial.makeRoom`, ингредиенты цели не трогает);
  нет места — цель ждёт (лог).
- [~] **Кузнец** (`AiTrip` SMITH): адена со склада не вышла — работа снимается (лог «job dropped»), без вечного повтора.
- [~] **Заточка** (`AiEnchant`, тело): в медленном тике бота вне боя / осады / РБ / торговли — свиток из сумки на надетую вещь ниже +6 (оружие первым, потом с наименьшей
  заточкой), один раз в 6 с; шаги и шанс — как `RequestEnchantItem` ядра (`EnchantItemData`, группы датапака: +0…+2 — 100 %, +3…+6 — 66 %); провал обычного — вещь
  кристаллизуется (кристаллы в сумку), благословлённого — +0 и снова надета. Debug-лог: категория ENCHANT; на +6 — «+6 <вещь>!» в общий чат.
- [~] **Сгорело** — бот сразу надевает лучшее из сумки; поход за заменой — срочный 15 мин (`burntRecently`) или при пустом слоте оружия / груди: со склада лучшая вещь
  слота (`AiSocial.warehouseGear` → WAREHOUSE_IN `takeUseful`, потом EQUIP), иначе ГМ-шоп (до C, как было), цель крафта, клан (D–C, как было). Со склада заодно
  забираются свитки, которые берёт надетая вещь.
- [~] **Лайфстоун в оружие** (`AiEnchant.augmentJob / augment`, у кузнеца города — те же NPC, что SA мультиселла 1005; у них «Augment Item»): надето C+ оружие без
  полезного скилла и есть камень своего уровня → поход «к кузнецу»; гемы покупаются как для SA (C / B — Gemstone D ×20 / ×30, A / S — Gemstone C ×20 / ×25);
  без полезного скилла — переброс следующим камнем, если в сумке ≥ плата за снятие (C 95–210 к, B 240–270 к, A 330–420 к, S 480 к) + 1 кк; ≤ 2 броска за визит.
  Полезный — пассивный или шансовый скилл, или активный бафф на себя (идёт в автобафы, `AiReflex.refreshAutoBuffs`); магу не нужны Might / Focus / крит / Guidance / Duel,
  воину — Empower / Acumen / mana / magic / Prayer / Clarity; Weight Limit — никому. Лог SMITH «AUGMENT … USEFUL: …», в общий чат «LS <скилл>!».
- Харнесс `tools\enchant_test\BagEnchantTest.java` (датапак a4c31517 + Player.ini пользователя): ALL OK, 58 проверок — решения сумки на настоящих шаблонах предметов,
  свитки A (валидность, благословлённый / обычный), шансы по уровням, плата за снятие. **Замер аугмента** (3 000 бросков, RetailLikeAugmentation = True): скилл —
  ~10 % бросков при любом грейде камня, полезный — ~5 % → в среднем ~20 камней и столько же плат за снятие на один полезный скилл.
- Модуль: javac 21 против распакованного GameServer.jar (major 71 → 65) — 0 ошибок. Новые файлы: `AiBag` (логика), `AiEnchant` (тело). Изменены: AiSocial, AiTrip,
  AiBazaarBot, AiBot, AiBrain, AiData, AiCraft. Устройство — ARCHITECTURE 18zv.

**Не сделано / открыто.** (а) Цели 61+ остаются «сразу A» (квиз) — для основных ботов с доходом прогона это месяцы; **Majestic-сет недостижим** (Crystal A / Gemstone A
никто не продаёт) — нужна правка KB / ГМ-шопа или выбор другого сета, если A-цели не пойдут. (б) Шмот, который «не продаётся NPC» (C+ оружие, бижа, топ-сеты), при
полном складе остаётся в сумке — следить в прогоне. (в) Квестовые предметы чужих квестов (кроме Lunargent / Moonstone Shard) — не трогаются. (г) setup\16_rates и
17_report (28.11) в документации не описаны.

**Проверка** (пользователь): сервер остановлен → `setup\09_build_bots.bat` → старт → `//aibot craftlab end confirm` → `//aibot craftlab start` → 1–2 ч → прислать
`craftlab_report.txt`, `craftlab.log`, `debug*.log`. Что смотреть (Claude): «Your bag is full» / «no inventory slot» / «took 0/» — единицы вместо тысяч; размеры
сумок («bag N stacks» в EQUIP) < 200; SHOP «sold Spellbook…/Life Stone…»; WH «ROOM: deposited…»; CRAFT_BUY → CRAFT SUCCESS вещи B; ENCHANT «-> +N», «FAILED -
crystallized» и замена; SMITH «AUGMENT … USEFUL»; лаборатория CRAFT / WEAR > 0. В игре: у ботов оружие с «+N» и свечением ЛС, на Рынке — лайфстоуны и свитки.

### Core 30.11 — конфликт не дольше, чем он того стоит: PvP-смерть не провал места, выход из вражды, месть в один круг, вар с оценкой (баг-репорт 29.11 п. 5, квиз 30.11) [~] по логу ночи 01.12 правила работают (раздел «Разбор ночного прогона 30.11 → 01.12»), вар не оценён, в игре не проверено
**Повод.** Автор: «после последнего апдейта они чаще стали воевать и меньше развиваться». Баг-репорт 29.11, п. 5: «слишком долго дерутся за локацию, файт может затянуться
на несколько часов; на 70+ в A / S — норм, пока бомжи — плохо». Правка сделана в копии владельца репозитория (ветка `fix/pvp-conflict-limits`), не в чате автора.

**Разбор — только по коду** (логов прогона и истории сборок в той копии нет; какое обновление «последнее» — **не установлено**):
- `AiRival`: бой за место дольше 10 мин закрывался без итога (`end(f, null)`) — обе стороны оставались, следующий спор разрешён сразу; месть — без числа кругов
  (`revengeWill` до 0,9, проиграл месть — снова голосование); уровень экипировки, смерти и длительность не учитывались.
- `AiClanWar.scan`: враг по вару в 2 500 — бой при каждой встрече, без паузы после смерти; мир — только переговоры, не чаще раза в 4 ч.
- `AiClanRecruit.onMemberKilled`: +6 обиды за каждое убийство, в том числе в драке за место (порог вара WAR 18, CRUEL 16 — три убийства); отряд мести 35–80 % на убийство,
  до 5 ботов на час.
- `AiHunt.onDeath` → `AiCoach.onFailure`: смерть от игрока разбиралась как смерть от моба — `levelCap` 30 мин, `retreat` (мобы на 2 ур. слабее) 25 мин, уход с места на час,
  DEATH ANALYSIS. **Гипотеза, не проверено:** с Core 28.11 разборы смертей идут на 4B и выполняются (раньше большинство не ставилось: 241 отказ за сессию 27.11) — каждый
  может добавить `weaker_mobs` / `farm_gear`; это единственная найденная связь «последнее обновление → меньше развиваются».

**Ответы квиза (30.11, все четыре — рекомендованный вариант).** 1) PvP-смерть — не считать провалом места: без «мобов послабее», без «не выше уровня», без разбора моделью.
2) Выход из конфликта — 2 смерти от одной стороны за 30 мин или конфликт дольше 20 мин: уйти в другую зону на час, первым сторону не трогать, на удар отвечать; месть — не
больше одного круга; бой без победителя (10 мин) — уходит тот, у кого больше смертей. 3) Без ограничений — только 70+ ур. **и** оружие A / S; пати — по слабейшему.
4) Вары — вар есть, бой «на вид» только с перевесом и не чаще раза в 15 мин на одного врага; после 2 смертей от клана за 30 мин — уход из зоны; отряд мести — не чаще раза в
час на клан; обида за убийство в драке за место +3 вместо +6.

- [~] **PvP-смерть** (`AiHunt.onDeath`): убийца — игрок и это смерть — отчёт в `AiCoach` не строится. Допущение Claude: срочный поход «кончились банки» после PvP-смерти
  тоже не ставится (поход по обычной нужде остаётся).
- [~] **Журнал конфликтов** (новый `AiConflict`, логика): сторона = клан и пати противника; `tired` — 2 смерти за 30 мин или 20 мин конфликта; `giveWay` — перемирие 60 мин,
  месть снята, зона закрыта на час; `truce` — без ухода. Смерть считает `AiBotManager.onCreatureDeath` → `AiConflict.onKilled`.
- [~] **Бой за место** (`AiRival`): счёт смертей сторон; лимит 10 мин — больше смертей уступает, поровну — перемирие обеих; проигравший бой мести не мстит; после
  2 смертей / 20 мин — без голосования, уход; уступивший не спорит и на предупреждение уходит. Допущения Claude: сторона без потерь при затянувшемся споре не уходит, а
  только перестаёт задирать; ручная точка и место квеста при уходе не закрываются; в пати живого игрока бот по смерти не уступает.
- [~] **Вар** (`AiClanWar.scan`): несвободный бот бьёт «на вид» только с перевесом и раз в 15 мин на врага; уступивший клану — не бьёт. Допущение Claude: «перевес» — нас
  больше, чем врагов, либо враг один и на 5+ ур. ниже.
- [~] **Отряды и обиды** (`AiClanRecruit`, `AiClanDuty`): обида в драке за место 3; слабый клан (свободных ≤ половины онлайна) — отряд мести раз в час (`squadAt`);
  уступившие в отряд не идут, их долг снимается. Отряд охотников вара (`huntTick`) не тронут — только фильтр в `AiClanDuty`.
- Харнесс `tools\conflict_test\ConflictTest.java` (журнал на своих часах, `free`, `superior`, числа квиза) — 30.11: **ALL OK, 38**.
- Модуль: 98 файлов, `javac` JDK 27.0.1 против классов ядра (`L2J_Mobius\build\bin` после `setup\01_setup`) — **0 ошибок**. Ядро — голова Mobius **`3e98dd3b`** от 30.11
  (не `a4c31517`, на котором проверены крючки) и **без крючков**: `setup\09_build_bots` (крючки, Ant, установка в `server\`) не запускался — `server\` в этой копии нет,
  а шаг 6 создал бы неполный `server\game`, после чего `setup\02_database` не распакует сервер («server\ already exists»). Якоря крючков на `3e98dd3b` проверены «всухую»
  (чтение дерева, без записи; шаблоны из `09_build_bots.ps1`, поиск регулярками Python): **18 из 18 найдены** — H1, H2, H2b, H3, H4–H8, H9 (заголовок класса и 2 строки
  `ThreadPool.schedule(`), H10, H11, H12a–c, H13a–b, H14.
- **Полная сборка 30.11 20:1x** (после `setup\02_database`: MariaDB 12.3.4, схема 101 таблица, 0 ошибок): `setup\09_build_bots` на ядре `3e98dd3b` — все крючки H1–H14
  **вставлены** (H3 — в копию репозитория и в `server\`), Ant: 1 715 файлов, **BUILD SUCCESSFUL**, GameServer.jar 5,64 МБ и LoginServer.jar установлены, 35 файлов KB, страница
  карты 11 файлов; `setup\10_server_rules` — SETUP 10 FINISHED (оверлей датапака 139 файлов). Лог `setup\logs\09_build_bots.log`. Сервер ещё не запускался; геодаты и клиента
  в копии нет.
  Все вызовы ядра и модуля в правке — только те, что уже есть в модуле (сверено поиском): `World.getPlayer(String)`, `Player#getLevel / getClanId / isInParty /
  getParty().getMembers() / getLeader()`, `AiSocial.weaponGrade`, `AiClanCore.online`, `AiSiege.busy`, `AiRaid.busy`, `AiHunt.avoidPlace / currentZone`,
  `AiClan.State#num / set`. AiRival — 836 строк (выше ~800).
Устройство — ARCHITECTURE 18zw.

**Проверка** (автор / владелец): `setup\09_build_bots.bat` (0 ошибок) → харнесс `ConflictTest` → старт → 2–3 ч, боты до 70 ур. В debug.log: `DEATH` «killed by the player …
- not a failure of the place» и **нет** `COACH` «failure #» с убийцей-игроком; `PVP` «GIVES WAY to the side of», «TRUCE with the side of», «FIGHT OVER THE PLACE timed out:
deaths», «not worth going on»; один и тот же бой за место одних и тех же сторон — не больше двух подряд (бой + месть); `COMBAT` «бьёт врага по вару» у бота ниже 70 / A —
не чаще раза в 15 мин на одного врага; в логе клана «отряд мести» — не чаще раза в час на клан. В игре: после двух смертей от одной пати боты уходят в другую зону, а не
возвращаются; у 70+ в A / S — как раньше. Метрика: убийств мобов в час и уровней за прогон против прогона до правки.

### Мастер установки — окно с подсказками вместо набора .bat (квиз 30.11, владелец копии; повод — установка с нуля на втором ПК) [~] начат: шаг 19 сделан
**Что болело** (установка 30.11 по README): шаги идут не по номерам; `09` до `02` создаёт неполный `server\game`, и `02` потом сервер не распаковывает; `08` шагом 4
затирает `llm\start_llm.bat`; порт 3306 занят → MariaDB на 3307, серверы не входят в базу (`auth_gssapi_client`); путь `C:\Program Files\MariaDB 12.0` зашит в
`02_database` — другая версия или папка = «mysql.exe not found» (владелец: «с 13 версией накололся, а 12.3 пришлось руками при установке указывать 12.0»);
`start_server.bat` из `02` не запускает модели; геодату, клиент и модели пользователь ищет и раскладывает сам; итог шага виден только в логах.

**Ответы квиза (два раунда).** 1) На чём — **окно Windows** на PowerShell (работает на чистом ПК, без загрузок и портов). 2) Первая версия — **мастер установки**
(запуск и светофор — следом). 3) Скрипты автора — **чиним найденные ловушки и оборачиваем**, «и надо ещё, чтобы он сам находил машку [MariaDB]». 4) Настройки в окне
(после мастера) — порты и база, нейросеть, рейты и цены, боты (боты — нужен канал команд в модуле). 5) Найдено несколько баз или ни одной — **список с подсказкой**
(версия, папка, порт, служба), рекомендованная помечена, выбор за пользователем, есть «указать папку вручную». 6) MariaDB 13 — «скрипт её не нашёл» (не несовместимость).
7) Язык окна — **русский и английский**, переключатель.

- [x] **Шаг 19 — поиск MariaDB** (`setup\19_find_mariadb.ps1` + `.bat`, только чтение): службы Windows (`mysqld` / `mariadbd`: путь программы и `--defaults-file`),
  ключи установщика в реестре (`HKLM\SOFTWARE\MariaDB *` → `INSTALLDIR`), `Program Files`; по каждой установке — версия (из файла программы), папка, клиент
  (`mariadb.exe` / `mysql.exe`), служба и её состояние, порт (первый `port=` в секции сервера `my.ini`, иначе 3306), отвечает ли порт; «рекомендуется» — можно
  использовать → порт отвечает → MariaDB 12 (проверенная) → новее. Запуск отдельно — список в консоль и `setup\logs\19_find_mariadb.log`; с точкой
  (`. .\19_find_mariadb.ps1`) — только функция `Get-L2MariaDb` для `02` и мастера. Проверено 30.11 на ПК с двумя установками: найдены MariaDB 12.3.4
  (`C:\Program Files\MariaDB 12.0`, служба `MariaDB_12.3`, порт 3307 — рекомендована) и MariaDB 13.1.2 (служба `MariaDB`, порт 3306).
- [~] `02_database` (30.11, **написано, не запускалось** — сервер занят прогоном, скрипт запускает только владелец): зашитый путь `C:\Program Files\MariaDB 12.0` убран;
  шаг «1b» берёт MariaDB из шага 19 — одна найдена → она, несколько → список в окне и номер (Enter = рекомендованная), ни одной → стоп с подсказкой; вручную —
  `02_database.bat -MariaDbDir "C:\...\MariaDB"`; клиент — `mariadb.exe` или `mysql.exe` выбранной установки, вызывается с `--protocol=TCP --port=N`; после входа root порт
  сверяется с самой базой (`SELECT @@port`) и пишется в `URL` обоих `Database.ini` (`jdbc:mysql://host:PORT/…`) — шаг 18 остаётся для уже установившихся;
  `start_server.bat` теперь сначала запускает `llm\start_llm.bat`, если есть запускатель и `llm\bin\llama-server.exe`. Проверено: новые блоки разбираются без ошибок
  (как текст), замена `URL` — на 2 строках-образцах; сам файл разбором не проверен (шаг запускает только владелец копии).
- [x] **`02_database` с шагом 19 — запущен владельцем 30.11 21:55** (`setup\logs\02_database.log`): «1b» показал обе базы, взял MariaDB 12.3.4
  (`…\MariaDB 12.0\bin\mariadb.exe`, порт 3307), вход root OK, `Database port: 3307`, в оба `Database.ini` записан порт, запускатели написаны, `SETUP 02 FINISHED`.
- **Ловушка повторного запуска `02` (30.11, найдена на деле):** шаг каждый раз заново заливал схему, а 15 её файлов начинаются с `DROP TABLE` — `accounts`,
  `account_data`, `accounts_ipauth`, `gameservers`, `account_premium`, `character_offline_play` (+ `_group`), `item_variables`, `fishing_championship` и шесть справочных
  (перезаполняются). При повторе 30.11 21:55 таблица аккаунтов пересоздана пустой (персонажи, вещи, квесты целы: их файлы — `CREATE TABLE IF NOT EXISTS`, 8 из них упали
  на «Duplicate key name» при создании индекса — безвредно). Аккаунт игрока создаётся заново при входе (`AutoCreateAccounts = True`), Game-сервер регистрируется заново
  (`AcceptNewGameServer = True`). [~] Исправлено: в базе уже есть таблицы — схема **не** импортируется (строка в логе), обновляются только пароль `l2bot`, порт и
  запускатели; залить заново — `02_database.bat -Reimport`. Не запускалось после правки.
- **Память Game-сервера (30.11):** `java.cfg` из сборки — `-Xmx4g`. Прогон 30.11: 131 бот с 21:06, ещё 100 в 21:43–21:47 (всего 231, `New maximum connected count of 232`);
  **21:51:51 `OutOfMemoryError: Java heap space`** — сначала `AiPath: search failed`, затем `Could not store char effect data` (автосохранение). У автора на 4 ГБ работало до
  138 ботов. [x] Новый шаг `setup\21_server_memory.bat -Gb N` (по умолчанию 12; откат `_undo`; меняет только `-Xmx` в `server\game\java.cfg`, прежняя строка — в
  `server\backup\server_memory\`; при запущенном сервере отказывается; N от 2 до «ОЗУ − 8»). 30.11 21:5x выполнен: `4g -> 12g` (ПК владельца: 64 ГБ ОЗУ). Грубая оценка в
  шаге и в мастере (по двум прогонам, **не измерение**): ~1,5 ГБ на мир и геодату и ~60 ботов на ГБ — 4 ГБ ≈ 150, 8 ≈ 390, 12 ≈ 630, 16 ≈ 870. В мастере (шаг «Запуск»):
  текущий лимит и «на сколько ботов», пояснение, кнопки 8 / 12 / 16 ГБ (сервер остановлен), предупреждение, если в `error0.log` / `error1.log` есть `OutOfMemoryError`.
  Старт 30.11 22:04 после сброса аккаунтов и с 12 ГБ: `error0.log` пуст, `AiBotManager: initialized, restored 231 bot(s)`, `AiClan: 2 clan(s) known`, `Server loaded in
  19 seconds`, `Registered on login as Server 2` — боты восстанавливаются из списка модуля, строки аккаунтов им не нужны.
  **Замер 30.11 22:13** (`jcmd <pid> GC.heap_info`, через минуту после создания последнего бота): 431 бот (`New maximum connected count of 434`), `ZHeap used 5002M,
  capacity 11706M, max capacity 12288M`, процесс 12,5 ГБ, `error0.log` пуст. Один замер в один момент: ~5 ГБ на 431 бота первых уровней; как растёт за часы — не измерено.
- **Очереди и лимиты модуля на 436 ботах (замер по логам прогона 30.11 22:46–23:53, владелец: «бот может упереться в ограничения, там очередь … 200 по-моему»).** Очереди
  ровно на 200 в модуле нет; ограниченные очереди и что с ними за первый час: (1) строки debug-лога `AiDebugLog.QUEUE_LIMIT` 20 000 — «debug line(s) dropped» 0;
  (2) реплики к чат-модели `AiLlm.MAX_QUEUE` 20 — «QUEUE FULL» 0, глубина в строках `request … (queue N)`: 1 — 33 раза, 2 — 415, 3 — 2; (3) события хроники
  `AiChronicle.MAX_PENDING` 60 — в лог не пишется, не оценено; (4) поиск пути `AiPath` — очередь без лимита, 2 потока, запрос старше 20 с бросается («stale, dropped») —
  причина в лог не попадает, не оценено; «NO WAY / NO PATH» 290–475 за файл (≈ 9,5 мин), без роста; `AiPath: search failed` 0. Тики: в `debug.1.log` (571 с) у всех 436
  ботов 180–199 строк STATE (в среднем 190,5 при ожидаемых 190) — тики не опаздывают. Списки на 200 записей (не очереди): `AiLearned.MAX_PROBLEMS` (тупики дорог),
  `AiSkills.MAX_LEARNED`. **Во что упёрлись на деле — хранение debug-лога:** 52 МБ за ~9,5 мин (STATE — 27 МБ из 52), `MaxFiles = 10` → ~95 мин истории; ночной
  прогон к утру оставил бы только хвост. [x] Квиз 30.11 23:55: `server\game\data\aibots\debug.ini` `MaxFiles = 100` (~16 ч, до 5 ГБ; на D: свободно 311 ГБ), STATE по-прежнему
  каждый тик; файл правлен в 23:56. Владелец перезапустил сервер (выключение 23:58:45, старт 23:58:57, сборка та же — 30.11 22:42) — настройка прочитана при старте:
  01.12 08:42 в папке 59 файлов, 2,9 ГБ, оба прогона (22:46–23:58 и с 23:59) целы. Значение по умолчанию в `AiDebugLog.DEFAULT_CONFIG` (10) не менялось.
  **Те же счётчики за ночь (01.12 08:50, один проход по 58 файлам с 22:46, 76 с):** «debug line(s) dropped» 0, «QUEUE FULL» 0; глубина очереди чат-модели в
  `request … (queue N)`: 1 — 283, 2 — 3 852, 3 — 17, 4 — 2 (лимит 20); «NO WAY / NO PATH» 28 300, на файл от 55 (текущий, неполный) до 1 052, в среднем 488 — вечером было
  290–475, рост в отдельных файлах не разобран. Тики: `debug.3.log` 01.12 08:16:00–08:27:07 (666 с) — у всех 436 ботов 220–239 строк STATE, в среднем 222,1 при ожидаемых
  222. Память (`jcmd 17816 GC.heap_info`, 08:48, 437 подключений, 8 ч 50 мин работы): `ZHeap used 6690M, capacity 11938M, max capacity 12288M` — один замер, против 5 002M
  через минуту после создания ботов; `OutOfMemoryError` в `error0.log` нет. Не оценено: `AiChronicle.MAX_PENDING` и «stale, dropped» у `AiPath` — в лог не пишутся.
- [ ] **Манор: NPE в тике бота (прогоны 30.11 → 01.12, `error1.log`, `error0.log`).** `AiBot: tick failed` — `NullPointerException` в
  `PlayerInventory.validateCapacityByItemId` (:901) из `AiManor.managerVisit` (:501, покупка семян): `ItemData.getTemplate(seedId)` вернул null — у семени из продукции
  замка нет шаблона предмета; исключение обрывает весь тик бота (`AiSigns.jobTick` → `AiGoals.tick`). Id семени в лог не попал. Прогон 22:46: Fenok 137 раз, 23:08–23:43.
  Прогон с 23:59 (до 08:03): 751 раз у пяти ботов — Vlaek 295 (01:38–05:08, полный стек тот же), Oran 97 (02:51–02:56), Fenok 75 (05:27–05:30), Perna 96 (06:06–06:11),
  Vlaus 188 (06:42–08:03); у четырёх последних JVM стек не печатает (`NullPointerException` без текста) — то же ли место, не проверено. Квиз 30.11: только записать, код
  не трогать. К исправлению: пропускать семя без шаблона (со строкой в debug-лог с его id), выяснить, какое это семя.
- [~] **Проверка до загрузок (30.11, лог скачавшего: нет git → «'git' is not recognized», проект в `C:\Program Files (x86)\Lineage 2\L2SinglePlayer-main`).** `01_setup.ps1`,
  шаг «Checks» перед JDK: пробел в пути, не-ASCII в пути, папка внутри `Program Files`, нет `git` — список проблем словами и стоп до любых загрузок («Nothing was
  downloaded»). Мастер: в шаге 1 те же проверки («Нужно ваше действие», кнопки «Собрать сервер» нет), подсказки по логу `h_nogit`, `h_path`. Проверено: разбор — 0 ошибок;
  правило пути — 5 образцов (путь скачавшего, `D:\L2Offline`, кириллица, `C:\L2SinglePlayer`, `D:\Program Files\L2`); тексты — по 94 строки. Запуском `01` не проверено.
  Квиз: проверки сейчас; убрать саму зависимость от git (качать ядро архивом с закреплённым коммитом) — вместе с закреплением версий.
- MVP мастера (владелец 30.11: «нам нужно получить работающий mvp, а потом уже будем делать человеческое — с нормальным билдом в виде exe»): окно + починенные шаги;
  «человеческая» версия и сборка в .exe — после MVP (к квизу: .exe в публичном репозитории против правила «бинарников в репозитории нет»).
- [~] `09_build_bots`: без `server\game\config` останавливается сразу, ничего не трогая («run setup\02_database.bat first»). `08_llm`, шаг 4: `llm\start_llm.bat` пишется,
  только если запускателя нет вовсе (существующий — оставлен, строка в логе). Разбор PowerShell — 0 ошибок; запуском не проверено (сервер занят прогоном).
- [~] **Окно мастера** (`setup\20_wizard.bat` / `.ps1`, тексты `setup\20_wizard_text.json` — `ru` и `en`, по 87 строк): слева семь шагов по порядку README (сборка, база,
  геодата, боты, нейросеть, клиент, запуск) с состоянием «Готово / Можно запускать / Нужно ваше действие / Исправить / Запуск»; справа — что найдено и чего не хватает,
  кнопки (запускают .bat автора в его собственном окне — пароль и права администратора спрашиваются там), конец лога шага и подсказка по нему (не найдена MariaDB, не
  подошёл пароль root, сервер запущен, якорь крючка не найден, сборка упала, не скачалось, нужен прошлый шаг). База: список из шага 19, порт из строки `URL` сверяется с
  портом базы — расходятся → «Исправить порт» (шаг 18). Боты: исходники новее `GameServer.jar` → «пересоберите». Сам мастер ничего не ставит и не правит. `-Check` — те же
  шаги текстом без окна; `-SmokeTest` — окно строится, показывает все шаги на обоих языках и закрывается само. Скрипт — только ASCII (кириллица в JSON, читается как UTF-8).
  Проверено: разбор — 0 ошибок; ключи текстов — 75 из скрипта есть в обоих языках, наборы `ru` и `en` совпадают. **Запуском не проверено**: агенту запуск отклонён
  (мастер читает `hosts`, службы и строку `URL` конфига базы) — запускает владелец.
- [ ] Затем: вкладка «Запуск» (база, модели, Login, Game, клиент; «работает / грузится / упал»), вкладка «Настройки».
Решения — `docs\adr\ADR-0004-setup-wizard.md`.

### Core 30.11b — вёрстка: без серых полос, кнопки в родном размере текстур (скриншоты владельца копии 30.11, квиз) [x] GM-шоп и Alt+B проверены в игре 30.11 22:5x («гмшоп норм, альт+б тоже»); Рынок — открыт
**Скриншоты.** Окно GM-шопа: серая полоса под заголовком, рамка кнопки короче подписи, справа у кнопок «||». Панель Alt+B: серые полосы под шапкой и рядом кнопок, подписи
«Groups/Deals» и «Server home» вылезают за рамку, заголовок подрезан вкладками доски.
**Причины** (измерено по клиенту): (1) `bgcolor` у таблицы клиент рисует светло-серой полупрозрачной заливкой любого цвета — на Рынке это убрано ещё 15.11g, в `AiPanel` (22),
`AiClanBoard` (8), `AiSiegeDebug` (13) и в 4 окнах GM-шопа осталось; (2) текстура кнопки не растягивается: `smallbutton2` нарисована 66 × 21 на полотне 128 × 32, при ширине
130 рамка остаётся 66, подпись центрируется по 130, а с 128-го пикселя начинается повтор полотна. Размеры (разбор `L2UI_CH3.utx`: UE2 ver 123, XOR, альфа mip 0 DXT3):
`smallbutton1` 49 × 23, `smallbutton2` 66 × 21, `Btn1_normal` 76 × 23, `bigbutton` 96 × 23, `bigbutton2` 116 × 31, `bigbutton3` 136 × 23, `msnbutton` 140 × 21 — у каждой есть
`_over` / `_down`. Запись 06.11 «текстур bigbutton в клиенте Interlude нет» **неверна**: они есть.
**Ответы квиза.** 1) Править всё: панель Alt+B со всеми вкладками, кланы, отладку осады, окна NPC. 2) Кнопки — по длине подписи. 3) В игру — после прогона (затем владелец
попросил пересобрать сразу и оставить сервер на ночь).
- [~] `AiPanel.face(label)`: ≤ 3 букв — `smallbutton1` 49 × 23, ≤ 10 — `smallbutton2` 66 × 21, ≤ 15 — `bigbutton` 96 × 23, длиннее — `bigbutton3` 136 × 23; `AiPanel.line` — линия
  1 px. `btn` в `AiPanel`, `AiSiegeDebug`, `AiCraftLab`, `abtn` и сырые кнопки `AiClanBoard` берут размер из `face`; ячейки расширены там, где кнопка стала шире («Clans»,
  «Siege», «Server home», «Sides/Owner», «Players view»). `bgcolor` убран из кода четырёх файлов (41 место), под шапкой и рядом кнопок панели — линии; страница начинается с
  `<br>` вместо `<br1>` (заголовок ниже вкладок). В `AiClanBoard` заодно закрыта пустая ячейка (`<td …></td>` → `&nbsp;`, правило 4б.1).
- [~] GM-шоп (`src\datapack\html\merchant\50100*.htm` и генератор `kb\tools\gen_gmshop.py` — правлены вместе; генератор не запускался, нет `kb\source`): без `bgcolor`, линия
  под заголовком, сетка 2 × N кнопок 96 × 23, подпись «Helm/Gloves/Boots» → «Head/Hands/Feet» (15 букв), пустая ячейка → `&nbsp;`, «Back» 66, «Greater Healing Potion» 136.
  `LiveServer.java` (кнопка класса у Class Manager), `GiranCrafters.java` (страницы, «Crystallize my items», «Craft») — своя копия `face`.
- Не тронут `AiBazaarBoard` (Рынок): его кнопки заданы вычисляемой шириной (`SMALL` до 100, `BIG` = `bigbutton2` 108 × 25 при нарисованных 116 × 31) — по тому же измерению
  они тоже не в родном размере; скриншота Рынка не было — посмотреть в игре.
  **Скриншоты Рынка 30.11 22:5x (владелец: «маркет надо будет потом ещё покрутить») — измерение подтвердилось:** «BUY - what others sell», «SELL - my items», «WANT TO BUY -
  requests» рисуются двумя полотнами `bigbutton2` с обрезком третьего («[» справа), подпись поверх стыка; «Clans / PvP», «Server home», «Bots panel» и категории
  («Weapon» … «Other», «Consumables», «Materials») — рамка 66, подпись вылезает вправо; «Post my request» / «Requests of others» — подпись поверх трёх коротких рамок;
  кнопки грейдов (Any, NG, D … S) — рамка обрезана справа (объявлены уже 66). В порядке: вкладки (Home … History), «Find», «Clear», «Open». Задача — отдельным заходом
  (квиз: какие текстуры для больших кнопок выбора — `bigbutton3` 136 × 23 или `msnbutton` 140 × 21; узкие кнопки грейдов — `smallbutton1` 49 × 23).
- Сборка 09 30.11 22:42 (BUILD SUCCESSFUL, 2 мин 49 с), старт 22:46: `error0.log` пуст, `GeoEngine: Loaded 139 regions`, `GiranCrafters: spawned 12`, `LiveServer: spawned
  64`, `AiBotManager: initialized, restored 433 bot(s)`, `Server loaded in 40 seconds` — ночной прогон на 433 ботах при 12 ГБ.
- Проверено: модуль `javac` (98 файлов) — 0 ошибок; скрипты `LiveServer`, `GiranCrafters` `javac` — 0 ошибок; `python tools\html_layout_test\check_layout.py` — 105 файлов,
  209 проверок, 0 проблем (на дереве до правки — 113 проблем). Допущение Claude: ~5,6 px на букву (по двум подписям со скриншота), пороги 3 / 10 / 15 букв.
**Проверка** (владелец): сборка 09 → старт → окно GM-шопа и его страницы, Class Manager, крафтер в Гиране; Alt+B: список ботов, карточка, инвентарь, квесты, AI skills, Clans,
Siege, Lab — нет серых полос, подписи внутри рамок, заголовок виден целиком; широкая и узкая доска (кнопка Narrow / Wide).

### Core 30.11c — имена ботов по расе и полу, без цифр (баг-репорт 29.11 п. 9, квиз 30.11) [~] компилируется, харнесс зелёный, в игре не проверено
**Было** (`AiBotManager.randomName`): 30 начал × 20 окончаний = 600 имён на всех; после 50 неудач подряд — две цифры в конце, после 200 — `Bot1234`. На 30.11 занято 436 имён;
имена стёртых ботов не выдаются повторно (`retired.txt`), так что после первого `//aibot wipe` свободных осталось бы ~170 — следующее поколение пошло бы с цифрами.
**Ответы квиза.** 1) Имена — по расе и полу. 2) Имя занято — удлинять слогом, цифр не бывает; не нашлось — бот не создаётся. 3) Живущих ботов не переименовывать.
- [~] Новый `AiNames` (данные и логика, ядро не вызывает): у каждого народа (HUMAN, ELF, DARK_ELF, ORC, DWARF) 40 начал, 12 срединных слогов, 14 мужских и 14 женских
  окончаний; `make(race, female, middles)` — начало + 0–2 срединных + окончание, только буквы, 3–16, одна заглавная; отбраковка нечитаемого (три одинаковые буквы, три гласные
  или четыре согласные подряд) → `null`, вызывающий тянет снова. `raceOf(baseClassId)`: 0 / 10 человек, 18 / 25 эльф, 31 / 38 тёмный эльф, 44 / 49 орк, 53 гном.
- [~] `AiBotManager.randomName(baseClassId)`: пол тянется здесь же; 80 попыток короткого имени, до 220-й — с одним срединным слогом, до 320-й — с двумя; занятость — как раньше
  (`CharInfoTable#doesCharNameExist`, `retired.txt`, файл памяти); не нашлось — `null`, строка в логе сервера, бот не создаётся (`roster`, `populate`, `AiSiegeSmith`).
  Пол уходит в персонажа: `AiNames.reserve(name, female)` → `AiBot.createCharacter`: `AiNames.sexOf(name, случайный)` — имя, набранное ГМом (`//aibot spawn`), как раньше.
- Харнесс `tools\names_test\NamesTest.java` (без игры и БД): по каждому народу и полу — форма имени, ≥ 350 разных коротких из 560, ≥ 3 000 с одним слогом, отказов < 40 %;
  мужские и женские короткие имена одного народа не пересекаются; `raceOf`; `reserve / sexOf`. 30.11: **ALL OK, 77**; всего имён без цифр — больше 40 000. Модуль `javac` —
  0 ошибок. Примеры из прогона: Henmar, Rolanne, Aridor, Ysaeth, Ilzvax, Gheene, Ogzag, Skartha, Hodvald, Kragda.
- Не тронуто: имена лаборатории крафта (`Lb51…` — служебные, с цифрами по замыслу), имена кланов (`AiClanNames`). В сборку попадёт со следующим запуском `setup\09`.
**Проверка** (владелец): после сборки `//aibot roster 10` — имена по народам, у женских персонажей женские имена, цифр нет.

### Разбор ночного прогона 30.11 → 01.12 (436 ботов, сборка 30.11 22:42: Core 30.11 + 30.11b, куча 12 ГБ; разбор Claude 01.12 утро)
Логи: `debug.log` + `debug.1 … debug.57` (два прогона: 22:46–23:58 и 23:59:42 → 09:00, сервер перезапущен владельцем в 23:58), `java0.log`, `error0.log`, `error1.log`.
Выжимка — 1 292 415 строк категорий PVP / DEATH / COACH / CLAN / SIGNS / LEVEL / KILL / STUCK; цифры ниже — прогон с 23:59 (9 ч), если не сказано иное.
**Развитие.** Уровни по строкам STATE: в 23:59–00:08 средний 24,2 (большинство 15–24), в 08:38 — 54,0 (50–64 у 325 из 436; пятеро 75–76 — Варсмиты кланов).
Убийств мобов в час: 26,1 → 24,9 → 18,6 → 18,2 → 18,0 → 16,6 → 17,3 → 16,1 тыс. (00–07 ч). Сравнить с прогоном до правки нечем — на таком числе ботов его не было.
**(а) Core 30.11 — конфликты.**
- [x] `DEATH` «killed by the player … not a failure of the place» — 2 257 из 6 820 смертей (33 %); `COACH` «failure #» со смертью от игрока — **0**. «Сбежал» с ботом в
  «убийце» — 127 (оба прогона): в 122 убийцей назван сам бот (ошибка подписи в отчёте о побеге), в 5 — другой бот (побег от игрока отчёт строит — по коду так и задумано).
- [x] Бои за место: 903 (оба прогона), из них месть — 11; пар сторон 887, по одному бою — 871, по два — 16, три и больше — 0. По часам: 389 (23 ч) → 256 → 49 → 15 →
  14 → 10 → 11 → 9 → 10 → 3. «timed out» 575, `GIVES WAY` 1 361 (383 бота; «бой затянулся, а потерь у нас больше» 456, остальное — «снова погиб от …»), `TRUCE` 367,
  «not worth going on» 7. После `GIVES WAY` (1 377) и `TRUCE` (379) боя за место тех же двоих в следующие 60 мин — **0**.
- [x] Отряды мести: 36 на 6 кланов за 9 ч (от 4 до 8 на клан), ни одного раньше чем через час после прошлого того же клана (`java0.log`).
- Не оценено: правило вара (войн не объявлено, строк «бьёт врага по вару» 0). **Открыто:** смертей от игроков 109–250 в час и после 02:00, когда боёв за место ~10 в час —
  откуда они (долг клана: `DUTY HELP` 434, `DUTY REVENGE` 147; ПК — 829 предупреждений ядра «has karma and dropped» за ночь), не разобрано.
**(в) Гипотеза Core 28.11 — подтверждена наполовину.** Отчётов о провале 7 410; разбор моделью выполнен 1 189 раз (~130 в час), «not queued» 1 226. Исправления модели (оба
прогона): `farm_gear` 957 (80 %; причина «оружие ни…» — 786), `buy_potions` 117, `weaker_mobs` 109, `pull_one` 20, `buy_shots` 7. По коду (`AiCoach.applyModelFix`) `farm_gear` —
это `markGearDeath` + `retreat` (мобы слабее на `RETREAT_MS`), то есть ~9 из 10 разборов продлевают «мобов послабее». Как это сказалось на скорости роста — не измерено.
**(г) Семь Печатей.** Запись работает: 331 бот записался (`java0.log`; «не нашёл Priest of Dawn в этом городе» — 51). **[ ] Подземелья не работают:** 387 попыток
(`JOB START в подземелье`), вошло **0** (`AiSigns: … entered` в `java0.log` нет) — у Catacomb Guide / Necropolis Guide всегда «не выбрал «… (Lv N-N)»: никакой диалог не
открыт». Манор: 2 832 выхода, семена и Harvester покупаются; NPE на семени без шаблона — задача выше.
**Найдено по дороге.**
- [ ] **13 ботов простояли в городе 3–5+ ч** (10 — больше 5 ч): намерение `FOLLOW` без цели, «moved 0 … N tick(s) in a row», место = точка назначения. Приказ — «идёт за
  бафами к Aris» (Perka 5 981 тик, Halek 6 207, Peran 5 793, Daros, Seriel, Ralard, Kalar) или манор (Rusis 5 566, Norix, Rusar, Kiris). В 09:03 Perka, Halek, Peran — 39–40 ур.
  при среднем 54, `mode HUNT | zone none | AI FOLLOW target none | auto party peace`. Всего таких строк STUCK 220 712 (от 4,9 тыс. в час в 00 ч до 31 тыс. к утру).
- «NO WAY / NO PATH» 2,0–4,1 тыс. в час, роста по часам нет (открытый вопрос замера снят). Куда не доходят: место квеста «Under the Shadow of the Ivory Tower» 1 817,
  NPC Mirella 2 381, Haprock 1 220, Ballin 1 128, зона Lakin / Karul Bugbear (Hunters Village) 1 162, Enchanted Monstereye / Stone Golem (Oren) 738.
- Тысячи строк `PVP` «cast Dance of Fire on … - REFUSED» (на одного Dimeth — 3 819) — не разобрано. `AiLlm`: одна ошибка разбора JSON за ночь.

### Находки владельца на второй машине (`I:\L2Offline`, получистая установка с git, 01.12 00:41–01:08) [~] исправлено 01.12, харнесс зелёный, запуском шагов не проверено
**Ответы квиза 01.12.** 1) Чинить всё: мастер, `05_admin` + `02a_reset_root`, `03_client`. 2) `03_client` — переписать запись hosts и добавить диагностику.
- [~] **Мастер падал на занятом файле** («Unhandled exception», окно .NET): `[IO.File]::ReadAllText` не открывает файл, в который кто-то пишет. (1) `setup\logs\01_setup.log`,
  пока шаг 01 работает — `Get-L2LogView` из выбора шага в списке; (2) `server\game\log\error0.log`, пока работает игровой сервер — `Get-L2State` по кнопке. Исправлено
  (`20_wizard.ps1`): `Read-L2Text` — чтение с разрешением другим писать (`FileShare.ReadWrite | Delete`, 3 попытки), не открылся — `$null`; через неё идут лог шага,
  `Test-L2LogHas`, строка `URL`, `hosts`, `java.cfg`, `error0.log` / `error1.log`; лог занят совсем — подсказка `h_busy`. Любая ошибка внутри нажатия — в строку состояния
  (`ThreadException` → `ui_error`), а не в окно .NET: окно вызывается внутри `try`, поэтому ошибка метода .NET в обработчике становилась завершающей. Строка «Идёт: …» при
  смене языка собирается заново (`$script:RunningAct`). Тексты — по 96 строк, наборы `ru` и `en` совпадают, все 84 ключа из скрипта есть в обоих.
- [~] **`03_client`: «SETUP 03 FAILED: Stream was not readable.»** на шаге «Hosts file» (администратор — да, атрибуты hosts — Archive); второй запуск у владельца прошёл.
  Какая команда упала (`Get-Content` или `Set-Content -Encoding ASCII`) и почему — **не установлено**; допущение Claude: файл был на момент занят другой программой.
  Исправлено: функция `Update-L2HostsFile` — чтение и запись байтами через .NET (Latin-1: байты чужих строк не меняются; раньше `Set-Content -Encoding ASCII`
  перекодировал весь файл), метка UTF-8 в начале и пустые строки в конце убираются, копия файла `setup\logs\hosts_before_<дата>.txt` перед записью, до 5 попыток записи
  с паузой 1 с, ошибка называет этап и тип исключения, в подсказке — строки для ручной правки. Откат прежний: `03_client.bat -Remove`.
- [~] **`05_admin`, `02a_reset_root` — зашитый путь** `C:\Program Files\MariaDB 12.0`. Исправлено: оба подключают `19_find_mariadb.ps1`. `05_admin` — адрес и порт из строки
  `URL` конфига базы (`--protocol=TCP --host --port`), клиент — установка с этим портом, иначе рекомендованная; вручную `05_admin.bat -MariaDbDir "…"` (в .bat добавлено `%*`);
  не читается список персонажей — стоп с текстом ошибки. `02a_reset_root` — шаг «0»: установки со службой, при нескольких — номер; служба, `my.ini`, порт, `mariadbd.exe` /
  `mysqld.exe`, `mariadb-admin.exe` / `mysqladmin.exe` — от выбранной (раньше — служба `MariaDB` и порт по умолчанию).
- [x] **Вечер 01.12 — `05_admin` шёл не в ту базу** (ПК с MariaDB 12.3.4 на 3307 — база игры, и 13.1.2 на 3306 — чистая): «ERROR 1045 Access denied for user 'l2bot'» на
  `localhost:3306`, хотя сервер работал с 3307. Причина: адрес брался первым `jdbc:…` в конфиге — адрес без порта выше строки `URL` давал 3306. **Квиз:** разбор как у
  шагов 02 / 18 / мастера, в функции с харнессом; в эту ветку и в рабочую копию. Исправлено: функция `Get-L2DbUrl` — только строка `URL = jdbc:…`. Харнесс +5 проверок
  (ошибка воспроизводится старым разбором) — **ALL OK, 24**. Владелец перезапустил шаг (лог 16:52): `localhost:3307`, клиент MariaDB 12.3.4, accesslevel 100, `SETUP 05 FINISHED`.
- Харнесс `tools\setup_test\SetupFilesTest.ps1` (функции берутся из скриптов разбором, шаги не запускаются, настоящий `hosts` не трогается): `Read-L2Text` — файл с пишущим
  (старое чтение падает, новое читает), захваченный целиком, отсутствующий, UTF-8; `Update-L2HostsFile` — добавление, повтор, удаление (исходные байты + перевод строки),
  байты выше 127, метка UTF-8, пустой файл, «занят 2,5 с» (записан с попытки, в логе «hosts is busy»), «занят всё время» (ошибка с этапом `write hosts` и `IOException`, файл цел),
  нет файла. 01.12: **ALL OK, 19**. Разбор PowerShell четырёх скриптов — 0 ошибок. Перехват ошибок окна проверен отдельным окном-образцом (ошибка в нажатии → строка состояния,
  лишних окон нет). **Не проверено запуском:** сам мастер, `03`, `05`, `02a` — запускает владелец.
**Проверка** (владелец, на второй машине): мастер открыт → запустить шаг и щёлкать по шагам, пока он идёт (окна .NET нет, в логе — текст или «лог занят»); «Обновить» при
работающем сервере; RU / EN во время шага; `05_admin.bat` при MariaDB не в `C:\Program Files\MariaDB 12.0`; `03_client.bat` — в логе «hosts: N line(s); copy …».
**Ревью диффа мастера 01.12 (`setup\20_wizard.ps1` целиком) — к исправлению, сначала квиз:**
- [ ] Непрочитанный файл выдаётся за состояние: `Read-L2Text` вернул `$null` → порт базы 0 (:58; шаг «База» получает `fix` «порт 0 вместо N» и кнопку `18_db_port.bat -Port N`),
  `hosts` «не настроен» (:98; шаг «Клиент» — `ready` с кнопкой `03_client.bat`), `HeapGb = 0` и `Oom = $false` (:105, :109). Нужно отличать «не прочитал» от «нет / ноль».
- [ ] Подпись «Идёт: …» остаётся на языке нажатия, когда шаг уже сделан и ждёт `pause`: кнопка шага к этому времени пропала, подпись ищется только среди кнопок (:422).
- [ ] `Read-L2Text` (:44) ловит любые исключения (в том числе «нет доступа») и возвращает `$null` → подсказка «лог занят» неверна; пауза 150 мс стоит и после последней попытки.
- Харнесс `SetupFilesTest.ps1` проверяет саму `Read-L2Text`, но не тех, кто получает от неё `$null`, и не подпись идущего шага. Нарушений И11, И12, И14 не найдено.

### Обновление на втором ПК ломало сборку: лишние файлы модуля (`I:\L2Offline`, вечер 01.12; логи `09_build_bots.log`, `01_setup.log`) [~] исправлено 02.12 (ветка `fix/update-stale-files`), харнесс зелёный, запуском не проверено
Решение и альтернативы — `docs\adr\ADR-0008-update-stale-files.md`, кратко — `docs\CHANGELOG.md`. После этого случая основной репо сброшен до исходного коммита, PR #1–#3 заливаются заново.
**Ответы квиза 02.12.** 1) Шаг 09 — зеркалить папку модуля в дереве ядра: лишние `.java` удаляются, каждый — строкой в лог. 2) README, обновление из ZIP — перед
копированием поверх удалить `src\`. 3) Ветки основного репо: feature / fix → PR в `dev` → `stage` (второй ПК: чистая установка + обновление с прошлой версии) → `main`
только после всех тестов; правки дублируются в форк. 4) Этот фикс — отдельный PR после PR #2 (мастер установки).
**Причина (лог + git).** 09 и 01 упали на компиляции: `AiConflict.java:346/347: cannot find symbol` — `AiRival.dropRevenge()`, `AiHunt.endRevenge()`. В `src\aibots` по
строкам шага 2 лога: 97 файлов байт в байт из ветки PR #2 / #3 (`b6ba1d2` / `ee1db0f`) + `AiConflict.java` 15 006 и `AiNames.java` 7 360 — из прошлой установки (архив
рабочей копии 30.11 с Core 30.11 / 30.11c, которых в ветках PR нет). Ветка PR — от исходного коммита: `AiHunt` 89 855, `AiRival` 30 411, методов нет. README велел
«скопировать ZIP поверх с заменой» — лишние файлы остались; шаг 09 копировал в дерево ядра и не удалял там ничего — лишний файл ломал бы сборку и после чистки `src\`.
Чистая установка той же ветки PR #2 на том же ПК прошла.
- [~] **`setup\09_build_bots.ps1`, шаг 2** — функция `Sync-L2BotSources($SrcDir, $DstDir)`: исходников нет → `No sources in src\aibots` до любого удаления; лишние `.java`
  верхнего уровня папки модуля дерева ядра удаляются (`removed stale <файл>` в лог; не удалился — ошибка с именем); имена сравниваются точно (`aifoo.java` при `AiFoo.java`
  тоже заменяется: javac требует имя файла public-класса буква в букву); не-`.java` не трогаются; не скопировался — ошибка с именем (раньше `Copy-Item` без
  `Stop` молчал, а строка лога писалась); строка копирования прежняя `<файл> (<N> bytes)` и пишется только после копирования.
- [~] **README**, «Обновление уже установленной сборки»: ZIP — сначала удалить `src\` (в ней нет игнорируемых git файлов, шаги туда не пишут; `kb\` не удалять —
  `kb\source`); шаг 09 сам убирает лишние файлы модуля. **`.gitignore`**: `logs_/` (логи с другого ПК для разбора).
- Харнесс `tools\setup_test\SetupFilesTest.ps1`, раздел `Sync-L2BotSources` (+19): случай второго ПК (AiConflict / AiNames удалены, строки в логе), обновление и новый файл,
  `notes.txt` цел, регистр имени, формат строки копирования, пустой и отсутствующий src (ошибка, дерево не тронуто), нет папки дерева, файл дерева захвачен — `Cannot copy`
  без строки копирования. 02.12: **ALL OK, 43**. Разбор `09_build_bots.ps1` — 0 ошибок. Ревью инвариантов: удаление только в папке модуля, переменные без совпадений
  по регистру, ASCII. **Не проверено запуском:** шаг 09 на настоящем дереве — за владельцем.
- [ ] (05.12: долг #17, P1 — задача в «Следующая сессия»; новые крючки — «розеткой», CLAUDE.md 4.5) Предложение автору (не исправлено): крючки шага 3 только добавляются — крючок с тем же номером «already present», даже если его текст в новой версии другой; при
  переходе на версию без крючка он остаётся в ядре.
**Проверка** (владелец, `I:\L2Offline`): удалить `src\` → распаковать эту ветку поверх → `setup\09_build_bots.bat` → в `setup\logs\09_build_bots.log` строки
`removed stale AiConflict.java`, `removed stale AiNames.java`, `SETUP 09 FINISHED` → старт сервера.
### Обновление из git: шаг `23_update` и шаг мастера «8. Обновление» (квиз 02.12, владелец: «чтобы не ломалось ничего при установке») [~] сделано 02.12, харнесс зелёный, окном и запуском не проверено
Решение и альтернативы — `docs\adr\ADR-0009-git-update.md`.
**Ответы квиза 02.12.** 1) Нет `.git` (установка из ZIP) — шаг сам делает папку git-копией основного репо. 2) Локальные правки отслеживаемых файлов — остановиться,
ничего не менять, список в лог. 3) После получения файлов — сам запускает шаг 09 (сервер остановлен, данные ботов — в бэкап; откат `23_update_undo`). 4) Мастер — шаг
«8. Обновление» в списке: ветка, коммит, есть ли новее, кнопки **Стабильная** (`main`), **Предрелизная** (`stage`), **Экспериментальная** (`dev`), переход на другую
ветку — с подтверждением; кнопка «Обновить» в углу → «Проверить».
**Ответы квиза 02.12, раунд 2 (по ревью):** 1) Откат ZIP-установки — вернуть всё как было: добавленные обновлением файлы — в бэкап, заменённые — обратно, `.git`
убрать, затем 09. 2) Ветку основного репо переписали принудительно (force-push), своих коммитов нет — идти за основным репо, в лог «ветка переписана»; стоп —
только при коммитах, которых нет ни в прежней, ни в новой вершине. 3) Запущенный сервер — ещё и по занятым `GameServer.jar` / `LoginServer.jar`.
**Ответы квиза 02.12, раунд 3 (по второму ревью):** 1) Файл держит программа (git переключил версию, файл остался старым) — повторить до 3 раз, потом стоп
со списком; следующий запуск доставляет эти файлы, а не стоит на «ваших правках». 2) ZIP-установка, сбой посередине — шаг сразу сам возвращает ZIP-установку
(не вышло — запись для отката остаётся). 3) Файлы, которые пишут шаги установки (`kb\l2db_quests.json`, шаг 12), — в бэкап и заменить, в лог «запустите шаг 12
снова». 4) «Свои коммиты» — только те, которых нет ни на одном удалённом репо (клон основного репо после его перезаписи не стоит). 5) Мастер: пока идёт шаг из
`setup\`, другие шаги и запуск сервера ждут его конца. 6) Откат ZIP возвращает и перенесённые файлы `src\` (вернуть всё как было).
**Ответы квиза 02.12, раунд 4 (третье ревью: 16 находок, 5 — потеря файлов без копии):** 1) Чинить не заплатками, а одним механизмом «снимок → переключение →
сверка»: перед любым изменением в бэкап — каждый файл, который переключение может тронуть (git и ZIP, столкновения «файл ↔ папка»), сбой — снимок целиком
обратно; обновление, откат, возврат ZIP и повтор — одна функция; сначала записка архитектора. 2) ZIP-установка: уносить всё лишнее неигнорируемое (нет в ветке и
не в `.gitignore`), откат возвращает. 3) Общий замок шагов 09 и 23 (09 не стартует во время 23, кроме сборки самого 23, и наоборот; мастер смотрит на замки).
**Записка архитектора (триггеры 5, 6) — `docs\adr\ADR-0010-update-snapshot-switch.md`:** git рабочую папку не пишет; дерево ветки выкладывается в бэкап,
ставится переносами по журналу, сверка, сбой — возврат снимка одной функцией.
**Ответы квиза 02.12, раунд 5 (по записке):** 1) Файл занят и не освободился за 3 попытки — вернуть всё как было, повтор начинает с чистого плана (заменяет
ответ 1 раунда 3 «следующий запуск доставляет файлы»). 2) ZIP: предохранитель — больше 2 000 лишних файлов или 1 ГБ — стоп до изменений. 3) Откат при
оборванном прошлом запуске — только вернуть оборванный и сказать нажать ещё раз. 4) Зеркало `kb\*.json` в шаге 09 — отдельной задачей (см. «Следующая сессия»).
5) Мастер — в начало списка: `setup\20_wizard.*` → `setup\00_wizard.*` (рядом с `00_check`), в этой ветке.
**Ответы квиза 02.12, раунд 6 (вопрос автора: «не будет ли перетирать людям конфиги» + ревью переделки).** Сам шаг 23 трогает только файлы из git (`src\`,
`kb\`, `setup\`, `tools\`, `docs\`, 5 файлов `llm\`, корневые README) — `.ini` / `.cfg` в git нет, `server\`, `client\`, `run\`, модели и их настройки — в `.gitignore`.
Конфиги переписывает сборка 09 / шаг 10, которую 23 запускает после каждого обновления (рейты ×25, `life.ini` — PkPlayers и цены проф, ключи `Player.ini` /
`Feature.ini` / `General.ini` / `Custom\*.ini`, оверлей датапака, `kb\*.json` на сервер). 1) Значения, изменённые пользователем (руками или `16_rates`), шаги 09 / 10 не
трогают — помнят, что записали сами; новые и нетронутые ключи ставят. 2) Оверлей датапака и `kb\*.json` на сервере — копия изменённого пользователем файла перед заменой.
3) Делать в этой ветке. 4) Предохранитель лишних файлов (2 000 / 1 ГБ) — и для git-установки. 5) Мастер разделить: окно — `00_wizard.ps1`, состояние и шаги —
`00_wizard_steps.ps1`.
**Записка архитектора (триггер 5) — `docs\adr\ADR-0011-keep-user-settings.md`.** **Ответы квиза 02.12, раунд 7:** 1) Сброс к значениям проекта — ключом
`setup\10_server_rules.bat -ResetRules` (копии конфигов — в `server\backup\user_edits_<время>\`, ключи шага 09 — при следующей сборке), кнопки в мастере нет.
2) Правки датапака на месте (уровень ивентов 40, SoE 10 с, эпики 80, спойл всем): файл, изменённый пользователем после прошлой сборки, **не трогать** — в лог
«оставлено ваше» (рекомендовалось «копия и замена»); `-ResetRules` возвращает и их, с копией.
**Ответ квиза 02.12, раунд 8 (7-й круг ревью, 11 редких находок, потерь без копии нет):** последний заход — 10 находок с харнесс-сценарием на каждую (ADR-0010 §10,
ADR-0011 §10), ложное «ваше» для старой правки проекта принято; затем прогон харнессов без нового полного ревью, коммит и проверка на втором ПК.
**Решения ведущего (по умолчанию, в ADR-0009):** ветка скачивается по адресу основного репо в `refs/remotes/l2sp/<ветка>` (ремоуты пользователя не трогаются);
ветка без `setup/23_update.ps1` — отказ (сейчас все три ветки основного репо — исходный коммит без мастера); мешающие файлы и лишние файлы `src\` переносятся в
`backup\update_<время>\files\`, не удаляются; `.bat` обновления — одним блоком в скобках (cmd дочитывает .bat по ходу, а обновление его заменяет).
- [~] **`setup\23_update.ps1`** (497 строк) + движок **`setup\23_update_tree.ps1`** (596: план, переключение, сверка) + **`setup\23_update_restore.ps1`** (314: возврат
  снимка; оба подключаются точкой; ADR-0010 §9) + `23_update.bat`, `23_update_undo.bat`:
  `-Branch main|stage|dev`, `-Undo`, `-RepoUrl` (по умолчанию основной репо), `-SkipBuild`, `-ExtraMaxFiles` / `-ExtraMaxMb` (предохранитель, 2 000 / 1 024).
  Порядок: замок `23_update.lock` (и проба замка 09) → проверки (git, сервер по командной строке java и занятым jar, имя ветки) → указатель незаконченной операции
  `setup\logs\23_update_pending.txt` — сначала возврат → нет `.git` — `git init` (битый `.git` — стоп) → `git fetch <url> +refs/heads/<b>:refs/remotes/l2sp/<b>` → в
  ветке нет `setup/23_update.ps1` (для ZIP — и `.gitignore`) — стоп → правки отслеживаемых файлов (кроме файлов шагов 08 / 12) / свои коммиты (нет ни на одном
  удалённом) — стоп → `Switch-L2Tree`: план по временному индексу (`replace` / `step` / `missing` / `remove` / `blocker` — столкновения «файл ↔ папка», игнорируемые
  на пути), выкладка `checkout-index --prefix=backup\…\new\`, копия данных ботов, открытие операции (`tx.txt`, `manifest.txt`, указатель), переносы «строка манифеста
  → старый в `files\` → новый на место» (занятый — до 3 попыток), лишние (ZIP — всё неигнорируемое, git — `src\`), сверка, метаданные git (`read-tree`, `update-ref`,
  `symbolic-ref`), запись «до», удаление указателя → 09 отдельным процессом с токеном замка (итог — по последней строке `SETUP 09 …`). Любой сбой после открытия —
  `Restore-L2Snapshot` (идемпотентный, мешающее — в `aside\`). Git рабочую папку не пишет: `checkout` / `reset` / `clean` / `-f` / `--hard` в шаге нет. `-Undo`: git-версия —
  тот же `Switch-L2Tree` к записанному коммиту (`backup\undo_<время>\`), ZIP — возврат снимка обновления и удаление `.git`; оборванный `rollback` — только возврат.
  Данные ботов не возвращаются (путь копии в логе). Лог `setup\logs\23_update.log`, конец — `SETUP 23 [UNDO] FINISHED / FAILED: …`.
- [~] **Шаг 09** — замок `setup\logs\09_build_bots.lock` до записи своего лога: идёт другая сборка или шаг 23 (без его токена `L2SP_UPDATE_TOKEN`) — отказ дозаписью
  `SETUP 09 FAILED: …`, лог идущего не затирается.
- [~] **Мастер `setup\00_wizard.*`** (до 02.12 — `20_wizard`; квиз, раунд 5: в начало списка, рядом с `00_check`; раунд 6: окно — `00_wizard.ps1`, 327 строк,
  состояние и шаги — `00_wizard_steps.ps1`, 529, подключается точкой): шаг «8. Обновление» (лог `23_update.log`) — где проект сейчас (ветка · коммит / рабочая ветка / из ZIP / битый `.git`), актуально или «есть новее (N)»,
  вершины трёх веток основного репо (пометка «без обновления через мастер, переход отменится»), «прошлый запуск оборвался»; статусы: сервер запущен / нет git /
  dubious ownership / битый `.git` — `blocked`. Кнопки «Обновить: <ветка>», «Перейти: <ветка>» (с подтверждением), «Откатить последнее обновление» (запись «до» или
  указатель, с подтверждением). Пока идёт шаг из `setup\` (память окна) или занят замок 23 / 09 (проба в момент клика) — другие шаги и запуск сервера не стартуют
  (`wait_running`). `git ls-remote` — не чаще раза в 10 мин, таймаут 20 с (окно может замереть до 20 с), «Проверить» сбрасывает кэш. Подсказки лога различают
  обновление и откат, совета «commit» у остановок отката нет. Окно, чей файл исчез после обновления, — «Мастер теперь setup\00_wizard.bat». Язык — `logs\00_wizard_lang.txt`
  (старый `20_wizard_lang.txt` читается). `00_wizard_text.json`: по 164 ключа в `ru` и `en`. `.gitignore`: `/backup/`.
- Харнессы (ADR-0010, «Проверка»): `UpdateTest.ps1` — настоящие запуски шага на временных git-репо, детерминированно (подмена `Start-Sleep` и `Add-Content`, действие
  по строке лога: `release`, `hold:`, `write:`, `die`; «как было» — хэш дерева): все 16 находок третьего ревью, обновление / переход / откат git и ZIP, столкновения,
  занятые файлы, обрывы на каждом этапе, предохранитель, замки, LF при `core.autocrlf=true`, кириллица и пробелы, связанный worktree, файлы шагов, свои коммиты,
  переписанная ветка, статическая проверка; по ревью переделки (ADR-0010 §8) — ссылки junction, ветка в другом worktree, возврат по частям, битый `.git`, `index.lock`,
  откат ZIP без `.git`, отказ в правах, обрывы после метаданных git и посреди возврата; по второму ревью (§9) — обрыв между строкой манифеста и переносом, переименование
  только регистром, пустой `tx.txt`, та же версия с непустым планом; последний заход (§10) — повтор возврата при регистре, ссылка на пути возврата, сбой записи
  `state`, пропавший `tx.txt`. 02.12: **ALL OK, 171** (два прогона подряд); `UpdateWizardTest.ps1` — **ALL OK, 91**; `SetupFilesTest` — ALL OK, 43; разбор скриптов — 0 ошибок; ASCII.
- [~] **Шаги 09 / 10 не затирают настройки пользователя** (ADR-0011; новый `setup\10_rules_keep.ps1`, подключается точкой): память `server\setup_state\rules_written.txt`
  (что проект записал в конфиги, хэши поставленных файлов); значение, отличное от записанного проектом, остаётся («your value … is kept»); без памяти свидетель — копия
  конфигов в дереве ядра; оверлей / kb / карта — копия изменённого пользователем файла в `server\backup\user_edits_<время>\` перед заменой; правки на месте (ивенты,
  SoE, эпики, спойл) — изменённый файл не трогается; `10_server_rules.bat -ResetRules`; значение `Rates.ini` зеркалится в бэкап лаборатории (откат 14). Харнесс
  `tools\setup_test\RulesKeepTest.ps1` — 17 сценариев ADR-0011 и находки ревью (§9: правки на месте без памяти — по стоку ядра, сбой 10 роняет 09, цепочка 09 → 10 с
  подменой Ant; §10: лог 10 этого прогона и код выхода, причина «held» только при занятом файле): **ALL OK, 136**. **Не проверено:** настоящая сборка 09 и игра — за владельцем; первая сборка на старой
  установке — в логе 10 шапка «No record of earlier runs» и строки «kept». `00_wizard.ps1 -Check` — все 8 шагов (на ПК владельца: шаг 8 `blocked`, сервер запущен; все три ветки — «без обновления через мастер»).
  **Не проверено:** окно мастера (кнопки шага 8, блокировка по замкам, MessageBox, «Мастер теперь …»), шаг 23 на настоящей установке и с настоящим 09, антивирус,
  сеть, «dubious ownership» настоящим git — за владельцем. Кнопки веток будут отказывать, пока мастер не войдёт в ветки основного репо (ожидаемо).
**Проверка** (владелец): `setup\00_wizard.bat` → шаг 8 → видны ветка, коммит, вершины трёх веток; кнопка ветки основного репо → отказ «has no setup/23_update.ps1»,
в папке ничего не изменилось. После вливания этой ветки в `dev`: на втором ПК «Перейти: Экспериментальная» → `SETUP 23 FINISHED`, в логе 09 `SETUP 09 FINISHED`,
сервер стартует; в `backup\update_<время>\` — `manifest.txt`, `files\`, `aibots_data\`; «Откатить последнее обновление» → прежняя версия.

### Core 01.12 — подземелья Семи Печатей: бот ждёт окно гида; манор: семя без шаблона не роняет тик (ночной прогон 30.11 → 01.12, квиз 01.12)
**Ответы квиза 01.12.** 1) Пробная правка исполнителю — NPE манора: пропускать семя без шаблона, id — в лог. 2) Только `AiManor`; остальные 7 вызовов
`validateCapacityByItemId` (`AiSocial` 5, `AiClanCore` 2) — отдельной задачей на проверку. 3) Основная задача сессии — подземелья Семи Печатей. 4) Чинить ожиданием окна,
как игрок (не прямым вызовом команды скрипта). 5) Сборка 09 — сразу после правки. 6) Ботов не вайпать (совет Claude, владелец: «ок»): правки не требуют вайпа, прокачанные
боты нужны для проверки подземелий; вайп — только ради имён Core 30.11c, отдельным шагом.
**Причина «0 входов из 387» (код + лог).** `AiSigns.jobTick` кликал по гиду (`AiAct.click`) и в том же тике жал кнопку (`enter` → `AiAct.choose`), затем снимал шаг. Окно
гида приходит из другого потока: `NpcClick.onAction` :123 → `EventDispatcher#notifyEventAsync` :159 → `ThreadPool.execute` :166 → `Quest#notifyFirstTalk` → `showResult` →
`NpcHtmlMessage` → крючок H5 → `AiAct.onHtml`. Лог (6 свежих `debug*.log`, 1 435 050 строк, 01.12 09:00–10:06): 63 строки `STOP Catacomb / Necropolis Guide` у 61 бота,
63 из 63 — «никакой диалог не открыт»; строка `DIALOG Открыт диалог с … Guide` с нужной кнопкой — через 0 мс (49) или +1 мс (14) ПОСЛЕ строки STOP, раньше — 0 раз.
«нет такой кнопки» — 0. `java0.log`: `SevenSignsGuides: spawned 22 dungeon guides near 11 town priests and 3 Mammon NPCs in Giran`, ошибок по скрипту нет, `AiSigns: … entered` — 0;
записались 333 (Рассвет 144, Закат 189). Жрецы, Маммон и манор работают: их действия окна не ждут (прямые вызовы). После прихода окна путь синхронный: `AiAct.choose` →
обработчик `Script` (`ScriptLink` :82) → `Player#processScriptEvent` :1369 → `Quest#notifyEvent` :677 → `onEvent` → `teleToLocation`.
- [~] **Манор: NPE в тике бота** (задача из раздела «Очереди и лимиты», 888 записей `AiBot: tick failed` за два прогона: 751 + 137, пять ботов — Vlaek 295, Fenok 212, Vlaus 188,
  Oran 97, Perna 96; со стеком 115, верхний кадр у всех 115 — `PlayerInventory.validateCapacityByItemId` :901). `AiManor.seedsToBuy`: семя, у которого
  `ItemData#getTemplate(seedId)` == null, в список не попадает (закрыты оба вызова — `pick` и `managerVisit`); при первой встрече id — строка
  `AiManor: seed N of castle #M has no item template, skipped.` в лог сервера и в debug (набор `NO_TEMPLATE_SEEDS`), дальше молча. Компиляция модуля — 0 ошибок.
  Харнесса нет: `CastleManorManager` без базы и датапака не поднимается. **Какое это семя — покажет строка лога после сборки.**
- [~] **Подземелья: бот ждёт окно гида** (`AiSigns.java`, 725 строк). `Stop` получил признак `window` (нужно окно NPC; трёхаргументный конструктор = `false`, вызовы в
  `AiManor` и `AiSignsTrade` не менялись; стоп гида в `outingJob` — `true`). `Job.clickedAt` / `clicks` сбрасывает `Job.nextStop` (он же — единственное место снятия стопа).
  Решение шага — чистая `AiSigns.windowStep(now, clickedAt, clicks, windowHere)`: не кликал → CLICK; окно этого NPC пришло после клика → ACT (и после срока); ждём не
  дольше `WINDOW_WAIT_MS` = 6 000 мс (как `AiErrand.TALK_WAIT_MS`; тик бота ~3 с) → WAIT; кликов меньше `WINDOW_CLICKS` = 2 → CLICK ещё раз (первый мог пропасть: бой
  прерывает дело); иначе FAIL — итог «<NPC> не ответил (окно не пришло)». В `jobTick`: окно ищется `AiAct.dialogSince(bot, clickedAt)` с тем же `npcObjectId`; перед кликом
  `closeDialog`, время клика ставится до клика. Стопы без окна — как раньше. `enter` не менялся. В debug: `CLICK <NPC>: waiting for the window (click N)`.
- Харнесс `tools\signs_test\SignsWindowTest.java` (пакет модуля; только `windowStep` и конструкторы `Stop`, без игры и базы): **ALL OK, 16**. Сборка и запуск:
  `javac -proc:none -encoding UTF-8 -d <mod> -cp L2J_Mobius/build/bin;<три jar dist/libs без -sources> src/aibots/*.java` (0 ошибок, 383 класса), `javac -d <t> -cp <mod>;L2J_Mobius/build/bin
  tools/signs_test/SignsWindowTest.java`, `java -cp <t>;<mod>;L2J_Mobius/build/bin org.l2jmobius.gameserver.aibots.SignsWindowTest`. Регрессия 01.12 на том же дереве:
  `ConflictTest` 38, `NamesTest` 77, `check_layout.py` 106 файлов / 209 проверок / 0 проблем, `SetupFilesTest.ps1` 19.
- Ревью инвариантов (9 файлов, И1–И3, И6–И8, И10, И13, И14): блокирующих находок нет. Низкие, не исправлялись: (1) `AiAct.dialogSince` не смотрит `DIALOG_TTL` (3 мин), а
  `choose` смотрит — окно пришло, бой дольше 3 мин, после боя ACT → «никакой диалог не открыт» без повторного клика (дело закроет `JOB_TIMEOUT_MS` 5 мин); (2) строка манора
  попадёт в debug только если отладка включена у бота, первым встретившего семя (в лог сервера — всегда); (3) у фикса манора нет проверки без игры.
- [ ] **К проверке (не падали в логах):** остальные 7 вызовов `PlayerInventory#validateCapacityByItemId` без проверки шаблона — `AiSocial` :997, :1110, :1220, :1301, :1901,
  `AiClanCore` :577, :589 (id из рецептов, магазинов, склада клана).
- [ ] **Наблюдение ревьюера (старый код, не правка 01.12):** `AiManor.managerVisit` двигает адену и семена прямыми `me.reduceAdena` / `me.addItem` (как `RequestBuySeed`), мимо
  `AiSocial` — сверить с правилом «адена и предметы только через `AiSocial` и `AiBazaar`», нужен ли метод в `AiSocial`.
- [ ] По дороге (лог 01.12 09:00–10:06): `AiLearned: NPC Catacomb Guide (50131) is unreachable (Aros) - every bot avoids it for 3 h` (03:02, Gludio, «in 0 min»); два дела
  кончились «не дошёл до Necropolis Guide» / «не смог подойти к Catacomb Guide»; у Fenra после дела — /unstuck по сторожу «10 min without reaching town».
**Сборка 09 — 01.12 10:23–10:24** (`setup\logs\09_build_bots.log`): `AiSigns.java` 28 693 байт и `AiManor.java` 23 346 байт скопированы в дерево ядра, крючки H1–H14 на
месте («already present», 19 строк), `BUILD SUCCESSFUL`, `GameServer.jar` 5,65 МБ и `LoginServer.jar` развёрнуты в `server\libs`, шаг 10 и окно Alt+B (1000 × 760) — OK.
В эту же сборку впервые вошли имена Core 30.11c.
**По логу после старта 01.12 10:28 (первые 3 мин; `AiBotManager: initialized, restored 436 bot(s)` в 10:30:57):**
- [x] Входы есть: 12 строк `AiSigns: <бот> (Lv N) entered …` за 10:31:03–10:31:23 (Catacomb of the Apostate, Necropolis of Worship, The Pilgrim's Necropolis, Catacomb of
  the Heretic; уровни 37–58); в `debug.log` — `CLICK … Guide: waiting for the window (click 1)` и следом `STOP … Guide (…): гид перенёс меня в … - охочусь там ~N мин`;
  «никакой диалог не открыт» — 0. До правки за ночь — 0 входов из 387.
- [x] Манор: `error0.log` пуст (0 `tick failed`); 8 строк `AiManor: seed N of castle #M has no item template, skipped.` — семена **15328, 15332, 15335, 15339** (замок 9)
  и **15331, 15333, 15338, 15340** (замок 8). Они есть в `dist\game\data\Seeds.xml` ядра (:232–235, :274–277; урожай 6545–6547, 6552–6554, уровни 79–85), а шаблонов
  предметов сервер для них не нашёл — ошибка данных датапака Mobius, пропуск остаётся. Какие ещё семена Seeds.xml без шаблона (замки без продукции сегодня) — не проверено.
- [ ] Не проверено: жизнь в подземельях за 1–2 ч (смерти, выход по времени / перерост, возврат), вид в игре. → разобрано ниже, «Прогон 01.12 10:28 → 13:59».
**Прогон 01.12 10:28 → 13:59** (разбор 01.12: `debug.19.log` … `debug.log` — 20 файлов, 4 758 281 строка, 10:30:47–13:59:10; `java0.log` — 45 718 строк; сборка 09 10:24):
- [x] **Входы работают.** 279 строк `AiSigns: … entered … for N min.` за 10:31–13:58 (216 ботов; к 14:05 — 287): Catacomb of the Apostate 86, Necropolis of Devotion 69,
  Catacomb of the Witch 61, The Patriot's Necropolis 33, прочие 30; уровни 37–76. Стопов «гид перенёс меня в …» — 279, «не ответил (окно не пришло)» — 0, «никакой диалог не
  открыт» — 0, второй клик — 1 раз (Haleth 10:33:35, вошёл через 3 с). Дел «в подземелье» 300: вошли 279, «не дошёл до <гид>» 12, «не нашёл <гид> в этом городе» 7.
- [x] **Манор.** `error0.log` 0 байт (на 14:05), `AiBot: tick failed` — 0. Строк `has no item template, skipped` — 16, по одной на семя: 15327–15340 (замки 5, 6, 8, 9) и
  17087, 17088 (замок 4) — список выше (8 семян) был неполным: семена встречаются по мере визитов. `STOP Manor Manager` 949: Harvester 713, семена 202, урожай 26.
- [ ] **НЕ ГОТОВО — жизнь в подземельях.** Все 279 заходов кончились досрочно: медиана внутри 1,65 мин при плане ~60 (время — до первого события выхода: смерть, свиток,
  /unstuck, `TRIP START`), заходов ≥ 30 мин — 0, выходов по сроку (teleport `Seven Signs dungeon outing over`) — 0, `OUTING end waits for a quiet moment` — 0. Первый выход:
  смерть 115 (только мобы подземелья: Sepulcher Guardian 14, Lilim Priest 13, Crypt Inquisitor 10, Purgatory Shadow 10), PANIC «still chased» 60, TOWN REPLAN «no zone has a
  way from here» 51, план путешествия 41, `TRIP START` 6, уход от сильного 3, /unstuck 1, не найдено 2. Повторных входов 63 (53 бота). Причины по коду 01.12:
  1. `AiHunt.emptyZone` :1785: зона подземелья лежит в `_manualZone` с `_manualByPlayer = false` и через 90 с без добычи (`EMPTY_ZONE_MS`) сбрасывается как запасное место
     (debug: `fallback spot EMPTY for 90 s … dropped, choosing a zone again`); выбор зоны из-под земли пути не находит → `TOWN REPLAN (no zone has a way from here)`.
     `_dungeonUntil` охраняет только сброс запасного места по сроку (:1019). Пример: Oleeth 10:31:18 вошёл в Apostate → 10:34:24 `fallback spot EMPTY` → 10:34:30 TOWN REPLAN.
  2. Добычи нет: `findTarget` :2117 берёт мобов не выше `level + levelAbove` (`levelAbove` :693 = 0 при отстающем оружии, штрафе смерти, отходе; иначе 2) и только у мест
     зоны. `AiSigns.outingJob` :592 выбирает подземелье по чистому уровню (медиана зоны ≈ уровень + 1), без `gearLag`: Oleeth Lv 57 с оружием D (`weapon grade 1` при
     нужном B) — зона #608 (мобы 53–60, агрессивных 56 из 112), цели только ≤ 57. Блуждание ±700 вокруг мест с `canReach` в коридорах катакомб не находит точки —
     `no monster within 4000 and no reachable wander point` 725 строк в окнах входивших (от входа до `OUTING over`).
  3. Агрессивные мобы старше бота нападают сами: PANIC (SoE / /unstuck) и смерти — 175 из 279 первых выходов.
  4. Лог: событие `bot.event("signs", "выхожу из …")` идёт только в память бота, в debug его нет; `OUTING over` пишется, когда тик заметит бота снаружи, — до 65 мин после
     выхода (Oleeth, Marna).
  **Ответы квиза 01.12 (жизнь в подземельях).** 1) Пусто 90 с — зона держится до срока, бот идёт по геодате к следующему месту зоны (в зонах подземелий по 6 мест, 8–24
  моба); пусто на всех — выход как по сроку (свиток в спокойный момент). 2) Подземелье выбирается по рабочему уровню охоты (отставание снаряжения, штраф смерти, риск
  карьеры — как `chooseZone`), цели внутри — по обычным правилам. 3) Паника и смерть — как у игрока, но выход закрывается сразу: зона снята, строка в debug с причиной
  (срок / пусто везде / паника / смерть / перерос) и минутами внутри; повторный вход — не раньше `OUTING_GAP_MS` (40 мин). 4) Отдельный PR после прогона 1–2 ч; PR
  `fix/signs-guide-window` — только про вход.
  **Предложение автора репозитория (01.12, через владельца, дословно по смыслу):** 1) в подземелье нет путей и выхода к другим зонам — бот «пугается», что застрял, и
  делает аварийное ТП в город; 2) бот плохо ориентируется в пространстве подземелий и в том, зачем туда идти; 3) ходить туда только на фулл бафе с сонгами и денсами,
  желательно группой; 4) научить работать с «паровозами» и правильным агром, чтобы не сливались быстро — на этой тактике потом строить поведение на Острове Динозавров.
  Сверка с разбором: п. 1 = причина 1 (`emptyZone` → TOWN REPLAN «no zone has a way from here», /unstuck «10 min without reaching town»), п. 2 = причина 2 (цели и
  блуждание), пп. 3–4 — новые задачи (баф перед выходом и группа; пулл по одному / паровоз и агр). Квиз выше покрывает пп. 1–2; **перед правкой — повторный квиз с
  учётом пп. 3–4** (одна задача или этапы, что первым).
  **Ответы квиза 01.12, раунд 2 (с предложением автора).** 1) Этапами, у каждого своя сборка, прогон и PR: **этап 1** — ответы раунда 1 (зона держится до срока, места
  зоны по геодате, рабочий уровень, честный выход сразу) + баф перед выходом; **этап 2** — группы; **этап 3** — агр и паровоз как общая тактика (потом и для Острова
  Динозавров). 2) Баф: набор по профессии обязателен (рынок бафов бот–бот, Core 15.11c), сонги и денсы — если в городе есть бот SWS / BD; набора нет и купить не у кого —
  выход откладывается до следующего визита в город. 3) Итог по группам: подземелье своего уровня — пачкой (лидер ведёт к гиду, каждый кликает гида сам, лидер ждёт всех
  внутри, охота и выход вместе), соло — только в подземелье заметно ниже рабочего уровня (порог — квиз этапа 2). 4) Агр: сначала не собирать (в подземелье всегда по
  одному, не заходить в круг агра второй кучки, 2+ моба — отход к стене / входу, танк пачки держит цель), потом водить паровоз (танк собирает, пачка бьёт по площади).
  По логу (для этапа 1): выходы «journey» (41) — квестовый планировщик ведёт к NPC квеста прямо из подземелья («quest place … TOO FAR», «journey to zone #-5307…»);
  на время выхода квестовые походы ждут. Геодата под подземельями есть (139 регионов, 19_10 — Apostate).
  **Этап 1, пп. A–D сделаны 01.12 (исполнитель; не собрано, в игре не проверено):** `AiHunt` 2166 → 2362 (`workLevel`, места подземелья `_dungeonFailed` / `dungeonWalk` по
  геодате через `AiMove.go`, «пусто везде», TOWN REPLAN / replan / сброс по перерасту не срабатывают при выходе), `AiSigns` 725 → 816 (`OutingEnd`, `dungeonFit`,
  единая точка `endOuting`, выбор по рабочему уровню), `AiBot` (+8: `endOuting` в `onDeath` и `teleportToTownNow`), харнесс `SignsWindowTest` 16 → 53 проверки, ALL OK;
  компиляция 0 ошибок (384 класса). Квесты и лестница помощи не тикают во время выхода (`AiSigns.tick` → `huntTick`, return true). П. E (баф) — не сделан: лимит файла и решение.
  **Ответы квиза 01.12, раунд 3 (баф перед выходом, файл).** 1) «Набор есть» = бот купил у ботов города всё, что они могут добавить (до 10 мин); не купил ничего и набора
  нет — выход откладывается (15 мин / следующий визит). 2) Сонги и денсы — включить только для покупки перед выходом (у бота SWS / BD в городе; обычный рынок бот–бот не
  меняется; временная пати для сонгов — проверить в прогоне по логу). 3) `AiSigns` (816, с бафом ~866) — выделить выходы в подземелья в `AiSignsDungeon.java` (тело, ядро
  разрешено), запись в ARCHITECTURE и список тел CLAUDE.md; архитектор — короткая записка.
  **Записка архитектора 01.12 (триггер 3, вариант D2):** в `AiSignsDungeon` — константы выхода, `OutingEnd`, `dungeonFit`, `outingJob`, `enter`, `outingEnd`, `endOf`,
  `endOuting`, `outingTick`, баф, бросок шага 4 (`pick`), ветка выхода из `AiSigns.tick` (`tick`), `busy`; своё состояние выхода (класс `Outing`, карта по имени бота, только в
  памяти) — из `AiSigns.State` поля выхода уходят. В `AiSigns` — движок дел, жрец, порядок `pick`, `describe`, смена периода. Тексты debug (`SIGNS`, `OUTING PICK`,
  `OUTING END <причина>`) и строки `AiSigns: … entered / left …` — прежние; в `java0.log` у двух строк сменится колонка имени логгера. Отклонено: оставить ~866 (квиз выбрал
  деление, этапы 2–3 растят домен), вынести движок дел или жреца (больше правок), перенести в `AiHunt` (2362 строки), поля в `AiSigns.State` (держал бы чужое).
  **Риск отката после сборки:** шаг 09 копирует `src\aibots\*.java` без чистки (`09_build_bots.ps1` :38–42) — при откате `AiSignsDungeon.java` останется в дереве ядра
  `L2J_Mobius\…\gameserver\aibots\` (мёртвый класс или ошибка компиляции), удалить руками — действие владельца.
  Попутно (архитектор): `Player#setIn7sDungeon(boolean)` (`Player.java` :6726) нет в «Проверенных API»; `contribCycle` / `contribAt` в `AiSigns.State` пишутся, но не
  читаются; 18zg (шаг 4 «lvlMax ≥ ур.−6», абзац «Выход») устарели относительно 01.12b — обновить при закрытии.
  **Сделано 01.12 (исполнитель; не собрано, в игре не проверено):** деление по D2 — `AiSigns` 816 → 596, новый `AiSignsDungeon` 386 (состояние `Outing` в памяти, `busy`,
  `tick`, `pick`, `prepStep`, `prepTick`; `JOB_GAP_MS` в `AiSigns` без `private`); поиск `AiSigns\.(endOuting|endOf|OutingEnd|dungeonFit|outingEnd)` — 0. Баф перед выходом:
  `AiBuffs` 5812 → 5849 — тело `slowTick` → `shop(p, now, outing)` (обычный рынок не меняется), режим выхода: без порога ценности, ≥ 1 скилл, сонги и денсы, без `askPlayers`;
  `shopNow`, `boughtCount`; `prepStep`: сделка идёт / начата → ждать, набор есть или что-то купил → идти, иначе отложить на 15 мин (`buffsDue`, следующая попытка без
  броска); 10 мин или ушёл из мирной зоны — решение сразу. `busy` = внутри **или** подготовка → `AiFestival` :186 не берёт такого бота. Debug: `OUTING BUFFS before …`,
  `OUTING BUFFS ready: … the set is on me | <n> of the set missing, nobody in town adds more, deals bought <k>`, `OUTING POSTPONED - no buffs: … - again in 15 min`, сделки —
  прежние `BUFFS deal start / end DONE|FAILED`. Харнесс `SignsWindowTest` 69 (prepStep 9, karmaWay 7), компиляция 0 ошибок (388 классов).
  **Петля стражи (баг №1, п. 1 до уточнения):** `AiBot.reviveAt` — карма и воскрешение в город → без `checkTripSoon`, `AiHunt.revivedWithKarma` → в ближайшем тике
  `karmaHunt`; `karmaHunt` предпочитает место, к которому прямая не идёт мимо ближайшего города (`KARMA_TOWN_CLEAR` 4000, штраф `KARMA_TOWN_PENALTY`). Походы и квесты при карме уже
  ждут (`AiTrip` :328, `AiQuest` :446 / :466). Debug: `DEATH revived with karma <k> at <x,y,z> - no town business, to monsters away from the guards first`, затем
  `ZONE KARMA <k> (revived with karma …): … walks to <zone> … (<d> away, away from <town>)` / `…, PAST <town> - no spot away from it)`.
  - [ ] **Отложено: круги стражи в пути красного имени.** Проверка «мимо города» — только по прямой; дальше 9000 `AiMove.go` идёт дорогами и может вести через город.
    Предложение исполнителя: в `AiMove.dangers` (:890) при карме добавлять круги не-`Monster` `Attackable` с `aggroRange > 0` (стража) с большим весом — нужна разведка
    поведения стражи в ядре и разрешение на `AiMove`. Решение — по прогону: если `killed by Patrol / Guard` у красных останется.
  **PR:** #1 `fix/signs-guide-window` открыт 01.12 13:17 (вход и манор, с итогами прогона), https://github.com/ViacheslavNechyporenko/L2SinglePlayer/pull/1.
- [x] **13 «стоящих» ботов** (ночь 30.11 → 01.12): в этом прогоне стоящих по счётчику STUCK нет — максимум 166 тиков (~8 мин, Serar и Noris, FOLLOW за лидером); 11 названных
  выросли на 4–21 уровень, Rusis и Norix без строк STUCK. Двух из 13 имён в разборе не было.
- Здоровье: `java0.log` SEVERE 0, `OutOfMemoryError` 0, WARNING 189 — потеря вещей с кармой 171 у 9 ботов (Wilos 34, Oriel 31, Ralor 27, Maran 26, Zarix 22), манор 16,
  `Directory not found … buylists\custom` 1, `AiLlm: request failed: JSON: unterminated string at 250` 1 (11:01:53). Фоновая модель UP в 10:31:21, «not running» / «took longer» — 0.
  Средний уровень 436 ботов 56,10 → 60,08 за 3,5 ч; смертей 2 545 (~733 в час), из них «killed by the player» 683 (боты и живые игроки вместе — по логу не разделить).
**Баг-репорт автора 01.12 №1 (High / High): «боты выбрасывают лут на землю, в том числе в городах»** (скриншот: вещи и сундучки-иконки на площади города). Ожидание
автора: мусор — в магазин NPC, хорошее — себе и клану, излишки хорошего — на Рынок; расчёт излишков и нужд клана продумать до фикса. Владелец: вживую не видел, баг не с
его сборки. **Разбор 01.12 (код + лог прогона 10:28 → 13:59):** модуль вещи на землю не бросает — вызовов `dropItem` в `src\aibots` нет, ненужное уничтожается
(`AiSocial` :1850, `AiBag.trash`). На земле — выпадение ядра при смерти с кармой: `java0.log` `Creature: <бот> has karma and dropped id = N` — 181 предмет за 35 смертей
у 9 ботов (Wilos 34, Oriel 31, Ralor 27, Maran 26, Zarix 22, Torys 20, Kiran 10, Maren 9, Norna 2). 11 из 35 смертей (51 предмет) — от **городской стражи** (`Patrol`
31671–31674, `Kosmos` 31985, `Sherring` 31984, `Stan` 30200 — тип Guard, 80 ур.): бот с кармой воскресает в городе, стража убивает его снова, он снова в городе — петля
(Wilos, Шуттгарт: 11:37:49 «rested in town» → 11:40:10 «killed by Patrol» → 11:40:34 в городе → 11:41:01 снова Patrol; Maran 10:41:49 → 10:41:54 Patrol → 10:42:30 Kosmos).
Остальные 24 — вне города (боты-игроки, мобы, пет). Вывод: «выбрасывают» = выпадение с кармой, а в городах — петля смертей от стражи. К фиксу — квиз (петля стражи, откуда
карма, и отдельно — ожидание автора про лут: что из него уже есть — `AiBag`, походы за продажей, Рынок, склад клана).
**Уточнение владельца и автора 01.12: «не PK и не стража — боты просто выбрасывают лишнее на землю вместо того, чтобы сдать в магазин или продать на Рынке».** Механизм
найден в ядре: `Player#addItem` (`Player.java` :3310–3314 и :3422–3426) — «If over capacity, drop the item»: бот с сумкой, полной по **ячейкам** (`validateCapacity(0, …)`),
получает предмет (покупка, награда квеста, подарок, трейд…) — ядро кладёт его под ноги (`dropItem(ItemProcessType.DROP, …)`), чаще в городе. Модуль сам не бросает
(0 вызовов `dropItem` в `src\aibots` и в `origin/main`), но допускает переполнение. Лог предметов сервера выключен (`General.ini` `LogItems = False`) — в логах прогона
следов нет, частота НЕ ОЦЕНЕНА. Петля стражи (ниже, квиз п. 1) — отдельная настоящая находка нашего лога, к багу автора не относится. Дальше: разведка — все пути
предмета в сумку и проверки ячеек, запас ячеек `AiBag`, когда поход разгружает сумку по ячейкам; затем квиз по фиксу (мусор — NPC, хорошее — себе / клану, излишки — Рынок).
**Разбор механизма (разведчик кода 01.12, ключевое сверено поиском):** лимит — `Player#getInventoryLimit` (`Player.ini` :346–347 `MaximumSlotsForNoDwarf /
ForDwarf = 250` в этой установке, дефолт ядра 80 / 100); `PlayerInventory#validateCapacity(slots, questItem)` :910–913 = `(slots == 0 && !AUTO_LOOT_SLOT_LIMIT) ||
getNonQuestSize() + slots <= limit`, `getNonQuestSize` :771 = все стаки сумки; `AutoLootSlotLimit = True` (`Player.ini` :688) — с ним дроп возможен. Дроп ядра — только в
`Player#addItem` (:3311, :3423): новый стак или нестакаемое в сумку, где стаков уже больше лимита. Пути, которые **молча превышают** лимит без дропа: `ItemContainer#transferItem`
(трейд, склад → сумка, Рынок), `Inventory#addItem` (мультиселл, подарки `AiGearGift`), награды квестов `Quest.giveItems` (`Quest.java` :4794). После этого любое следующее
`Player#addItem` роняет новое. Модуль зовёт `Player#addItem` **без проверки ячеек**: `AiRevive` :264 / :322 / :443 (заряды, свитки реса, мана), `AiSiege` :1435 / :1667,
`AiSiegeWar` :3958 / :3963, `AiManor` :475 (урожай → награда), `AiReflex` :477 (купоны профессии); с проверкой `validateCapacityByItemId` — покупки и крафт `AiSocial` :997 /
:1110 / :1220 / :1301, но для стакаемого, уже лежащего в сумке, она сводится к «size ≤ limit». Замер 28.11 в комментарии `AiBag` :25–30: **сумки 200–640 стаков при лимите
250**. Разгрузка: «bag full» (`AiSocial` :1681: > 80 % ячеек или > 70 % веса) → поход без часовой паузы (`AiBrain.tripUrgent` :1583 уже возвращал `s.full()` — поправка
ревью: фраза разведки «`urgent` без `full`» была неточна), но 30 мин игнора после неудачной разгрузки (`AiTrip` :354, :763, `FULL_RETRY_MS`); склад полон / нет адены на комиссию — депозит встаёт (`AiSocial` :1701–1708); KEEP-предметы не уходят
никуда. Что уже есть с лутом: мусор → NPC (`AiBrain` :843 `Use.SELL`), хорошее → Рынок (`Use.TRADE`, к NPC никогда), ресурсы / нужное для крафта → склад, D–C шмот, который
подходит соклановцу, → склад клана (`AiClanLife` :356–408, `usefulForClan` :464), B+ — соклановцу со скидкой на Рынке (`AiBazaarBot` :727 `clanFirst`). Чего нет: учёта
нужд клана для B+ и правила «излишек = сверх нужд клана → Рынок».
**Ответы квиза 01.12 (баг №1, после уточнения).** 1) Этапами: **А** — «не ронять» (запас ячеек, мусор — NPC, хорошее — склад и Рынок, как уже умеет); **Б** — записка
для автора с расчётом «нужды клана и излишки», затем квиз и код. 2) Оба способа: перед каждой выдачей предмета модулем — проверка настоящей свободной ячейки (новый стак или
нестакаемое), нет места — сначала освободить (продать мусор / склад) или отложить выдачу; поход «разгрузить сумку» при 80 %+ ячеек — срочный, без часовой паузы. 3) Сумки
сверх лимита — разгрузить как игрок при следующем визите в город до 80 %: мусор — NPC, ресурсы и хорошее — склад, склад полон — дешёвое NPC, хорошее — Рынок; что нельзя ни
продать, ни положить, — остаётся, строка в лог. 4) Замер — строки в debug ботов: `BAG N/limit` раз в 10 мин, `BAG OVER LIMIT`, строка на каждую отложенную выдачу; лог
предметов сервера не включать.
**Этап А сделан 01.12 (исполнитель; не собрано, в игре не проверено), Core 01.12c:** `AiBag` 434 → 607 (`UNLOAD_PCT = 80`, `stacks`, `mustUnload`, `unloadNow`, чистые
`newSlots` / `roomFor` / `mayHold` / `unloadTo`, `roomFor(p, id, count, freed, what)` и `roomForAll` — без места пишут «postponed»); проверка ячейки перед выдачей: `AiSocial`
craft / crystallize / smithExchange / buyFromNpc / exchangeCoupon, `AiManor` урожай (до списания урожая) и семена, `AiRevive` свитки реса / заряды / мана, `AiSiege`
билеты наёмников / Gemstone C, `AiSiegeWar`, `AiReflex` купоны профессии (профессия ждёт ячейку), `AiGearGift` (весь подарок разом); `AiTrip` — срочная разгрузка при ≥ 80 %
ячеек (`bagUrgent`), склад до магазина, если покупкам не хватает ячеек, повтор отложенных подарков в конце похода; `AiSocial.sortBag` — правило `unloadTo` (мусор — NPC,
STORE — склад пока есть ячейки, дешёвое при полном складе — NPC, TRADE — склад или в сумке под Рынок; при ≥ 80 % шмот под лот не держится), `deposit` при полном складе
идёт дальше. Debug (категория WH): `BAG N/limit` (10 мин), `BAG OVER LIMIT N/limit`, `BAG no slot for <item> (<what>) - postponed, bag N/limit`, `BAG unloaded: N -> M stacks
(sold A, stored B, market C, kept D)`, `BAG kept, nobody takes it …`, `BAG unload waits X min more …`, `SHOP: the list needs K new slot(s) …`. Компиляция 0 ошибок (385
классов), харнесс `tools\bag_test\BagRoomTest.java` ALL OK, 62. Не тронуты: `AiBot` :413 (стартовые вещи), `AiEnchant` :213, `AiMultisell` (не роняет, проверка есть),
`AiCraftLab`, `AiSiegeSmith` (тесты). Доработка сделана: `AiSocial.withdraw` — `AiBag.roomToTake` (стак в сумке — всегда; новый стак — настоящая ячейка, а если не
тратится в этом походе — сумка остаётся ниже 80 %; материалы крафта и адена — `spendNow`), `AiPanel` выдача ГМом — `roomFor`, нет места — «The bag is full (N/limit) - not
given.»; `BagRoomTest` 70. `AiErrand` :434 (поручение «взять со склада») получает правило с запасом 80 %. К решению ведущего: `AiBag` теперь
зовёт `ItemData.getInstance().getTemplate` (как логический `AiBazaarBot`) — описание `AiBag` в CLAUDE.md («только геттеры») поправить или ревью.
**Приёмка 01.12 (Core 01.12b + 01.12c, коммит не сделан).** Тестировщик: компиляция 0 ошибок (388 классов), `SignsWindowTest` 69, `BagRoomTest` 70, `ConflictTest` 38,
`NamesTest` 77, `check_layout.py` 107 файлов / 209 проверок / 0, `SetupFilesTest` 19, `test_guard` 49, `team_check` OK, `module_map` — устарела (новый файл), перегенерирована,
`--check` OK. Ревью инвариантов (16 файлов модуля + 2 харнесса; И1, И3, И4, И6–И8, И10, И13, И14): блокирующих нет. Исправлено по ревью: (1) `AiReflex` — проверка ячейки
для купонов профессии снята (8869 / 8870 не роняются, а полная сумка держала профессию); (2–4) подготовка бафа (`AiSignsDungeon` 386 → 442): `dropPrep` из `AiBot.onDeath` и
`teleportToTownNow` (`OUTING BUFFS dropped (death | escape to town: …)`), `busy()` снимает подготовку старше 10 + 5 мин (`… (stale, not ticked for N min)`), GO — только в мирной
зоне и с гидом рядом, сделка при timeUp → отсрочка (`OUTING POSTPONED - no buffs: … deals bought <k> (<причина>) - again in 15 min`), `endOuting` идемпотентен (synchronized на
`Outing`); `SignsWindowTest` 70; (7) CLAUDE.md — описание `AiBag`; (8) четыре API — в «Проверенные API». Принято без правки: (5) вещь с выставленным
лотом при ≥ 80 % уходит торговцу — лот остаётся «мёртвым» до срока, денег не теряет (`AiBazaar.available()` ищет по objectId); (6) файлы > 800 строк, бывшие и раньше
(`AiHunt` 2408, `AiTrip`, `AiSocial`, `AiBuffs`, `AiBot`) — делить отдельной задачей; (9) `BagRoomTest` повторяет счёт мест склада из `sortBag`, а не вызывает его;
(11) событие «гид перенёс меня…» попадает в память после выхода — так было и раньше.
**Ответы квиза 01.12 (баг №1, до уточнения — относятся к петле стражи).** 1) Бот с кармой после смерти не отдыхает в городе: первым делом выходит из круга агра стражи и идёт к мобам отмывать карму (режим
Core 16.11); дела в городе — после отмывания; точную причину, почему он оказывается среди стражи, — сначала найти по коду. 2) PK злых ботов оставить (часть мира, Фаза 2b),
чинить последствия; выпадение вещей при смерти с кармой — правило игры. 3) Про лут — сначала сверка по коду и логу (что уже делается с мусором / хорошим / кланом / Рынком)
и ответ автору: «выбрасывают» = карма и стража; расчёт излишков и нужд клана — отдельной задачей с квизом после сверки. 4) Фикс петли — в одну сборку 09 с этапом 1
подземелий (один прогон проверяет оба), коммиты и PR раздельные.
**Проверка** (1–2 ч, боты те же): в `java0.log` — строки `AiSigns: <бот> (Lv N) entered <подземелье> for N min.`; в debug —
`SIGNS … CLICK … Guide: waiting for the window (click 1)`, затем `STOP … Guide (…): гид перенёс меня в …`; «никакой диалог не открыт» у гидов — 0; `AiBot: tick failed` со
стеком `AiManor.managerVisit` — 0, одна строка `AiManor: seed N of castle #M has no item template, skipped.` на семя. Смотреть также, как боты живут в подземельях
(смерти, выход по времени — `outingTick`): до 01.12 этот код не выполнялся ни разу.
**Сборка 09 — 01.12 15:24 (Core 01.12b + 01.12c)** (`setup\logs\09_build_bots.log`): `AiSignsDungeon.java` 18 000 байт скопирован, крючки H1–H14 на месте, `BUILD
SUCCESSFUL` (1 717 файлов, 1 мин 28 с), jar — в `server\libs` (старые — `backup_20261201_152548`). Старые `debug*.log` (96 файлов, 4,8 ГБ, прогон 30.11 → 01.12 разобран)
удалены по слову владельца. Старт 15:27: `AiBotManager: initialized, restored 436 bot(s)`, `error0.log` пуст. Первые 5 мин: `OUTING BUFFS` начали 39, `ready` 15 (купили
сделку — к гиду), `POSTPONED` 17 (15 «никто в городе не продаёт», 2 «гид не рядом»). [ ] Разбор 1–2 ч — по «Проверке» выше и пунктам этапа 1 / этапа А.
- [x] **Шаг 05 шёл не в ту базу (вечер 01.12, PR установки `feature/setup-wizard-pr`, коммит `0b00a9f`; здесь — та же правка).** На этом ПК MariaDB 12.3.4 (служба `MariaDB_12.3`,
  папка `MariaDB 12.0`, порт 3307 — база игры; сервер держит 12 соединений `java` → 3307) и свежая 13.1.2 (служба `MariaDB`, 3306). Шаг брал первое `jdbc:…` в конфиге
  базы — адрес без порта выше строки `URL` давал 3306 → клиент и сервер 13.1 → «ERROR 1045 Access denied for user 'l2bot'». **Квиз:** как у шагов 02 / 18 / мастера,
  функцией с харнессом; в PR установки и сюда. `Get-L2DbUrl` — только строка `URL = jdbc:…`; `SetupFilesTest` **ALL OK, 24** (+5, ошибка воспроизводится старым разбором).
  Владелец перезапустил шаг (лог 16:52): `localhost:3307`, клиент MariaDB 12.3.4, accesslevel 100.
- [x] **Баг #2 (medium / medium): вылет клиента в Forgotten Temple** (`Can't bind to native class Fire.FractalTexture`, карта `18_23`) — PR `fix/client-fire-dll`, коммит
  `81fa492`; решение — `docs\adr\ADR-0007-client-fire-dll.md`, кратко — `docs\CHANGELOG.md`. Причина: `client\system\Fire.dll` статически импортирует `nosleep.dll`
  (заплатка FPS, код её не вызывает), а в `client\system` его нет (копия — `client\backups\system`) — `Fire.dll` не грузится. **Квиз:** патч `Fire.dll` (убрать импорт),
  отдельный PR, проверка в мастере — позже, ответ репортёру. Шаг `setup\22_client_fire_dll` (+ `_undo`, `-Check`), харнесс `tools\client_fire_test` **ALL OK, 47**
  (в 32-битном процессе оригинал — `ERROR 126`, после шага — загружен), ревью — 4 находки исправлены. В игре: вылет на исходном файле воспроизведён владельцем;
  17:04:57 `SETUP 22 FINISHED` (sha256 `ad75c6bc…` → `70e56e3d…`); в храме — без вылета. Открыто: в `client\system` нет и `lineageenv.dll` / `.u`, `orc.dll`,
  `clientdata.dat`; проверка `-Check` в мастере установки.

### Установка 02.12 — обновление из git (шаг 23), мастер `00_wizard`, шаги 09 / 10 не затирают настройки (ветка `fix/update-stale-files`)
- [~] **Влито 02.12 в ветку `fix/update-stale-files` вместе с работой Core 30.11–02.12** (подробно — разделы выше «Обновление на втором ПК ломало сборку» и «Обновление из git: шаг `23_update`»; коммит `81255ae`; push в `origin` и `fork` 02.12; PR в `origin/dev` не открыт — по слову
  владельца). Подробно — `docs\STATUS.md` этой ветки (квизы раундов 1–8, разделы шагов 23 / 09 / 10 и мастера), `docs\adr\ADR-0008` … `ADR-0011`, `docs\CHANGELOG.md`
  (две записи 2026-12-02). Кратко: шаг 09 убирает из дерева ядра файлы модуля прошлой установки — они сломали сборку на втором ПК (ADR-0008); шаг 23 + `23_update_undo` —
  обновление до `main` / `stage` / `dev` основного репо, git в рабочую папку не пишет: снимок ветки в `backup\`, перенос по журналу, сверка, любой сбой — возврат как было
  (ADR-0009, ADR-0010); мастер `20_wizard` → `00_wizard` (окно + шаги, шаг «8. Обновление», шаги 09 / 23 держат замки); шаги 09 / 10 помнят, что записали
  (`server\setup_state\rules_written.txt`), значения, изменённые пользователем, не трогают, копия — `server\backup\user_edits_<время>\`, возврат к значениям проекта —
  `10_server_rules.bat -ResetRules` (ADR-0011, вопрос автора 02.12). Проверено харнессами на `81255ae`: `UpdateTest` 171 (два прогона), `UpdateWizardTest` 91,
  `RulesKeepTest` 136, `SetupFilesTest` 43; разбор 33 скриптов — 0 ошибок. Сборка 09 с новым шагом 10, окно мастера, шаг 23 на настоящей установке, второй ПК — НЕ
  ПРОВЕРЕНО.
- Лаунчер: движок шага 23 записан как каркас обновлений будущего лаунчера — бэклог Б1 в `launcher\docs\LAUNCHER_FOUNDATION_PLAN.md` (ветка `feature/launcher-foundation`,
  коммит `09e27a3`, только локально).
- Сервер на 02.12 18:46 идёт без перезапуска со старта 01.12 15:27 (сборка 01.12 15:24, Core 01.12b + 01.12c): `error0.log` 0 байт; `debug*.log` — 100 файлов по ~50 МБ,
  держат 02.12 03:10 → сейчас (~340 МБ/ч, окно ~15 ч); `java0.log` (58 МБ) — весь прогон с 01.12 15:27.

### Разбор прогона 01.12 15:27 → 02.12 18:46 (Core 01.12b + 01.12c, 436 ботов) и Core 02.12 — замер Cancel и дебафов мобов (разбор 02.12)
Логи: `java0.log` — весь прогон (296 722 строки, остановка сервера 02.12 18:46 «successfully shut down»); `debug.99 … debug.log` — 100 файлов ~5,4 ГБ, 02.12 03:01 → 18:45
(15,7 ч); `error0.log` 0 байт. Счёт — аналитик прогона, ключевые цифры перепроверены по сырым логам (заходы / выходы / выпадение с кармой / PvP-строки — совпали).
- [ ] **Подземелья (Core 01.12b) — НЕ ГОТОВО.** Заходов 327 (211 ботов, ур. 40–79), отказов окна гида 0, один STOP без телепорта (Corek 11:06). Правила этапа 1 соблюдены: пар
  вход / выход 327 / 327, внутри `fallback spot EMPTY` 0 и `TOWN REPLAN` 0, повторный вход не раньше 47,7 мин, к следующему месту по геодате — 103 раза. Но медиана внутри
  **2,5 мин** (до правки 1,65), ≥ 30 мин — 0, по сроку — 0; выходы: смерть 217 (66 %), other 62, паника 44, поход 4. Все 42 «other» в окне debug — `journey: дойти до <бот>,
  Scroll of Escape used` (поход уводит бота свитком во время выхода — найти, кто зовёт). Рабочий уровень на 10–12 ниже уровня бота (700 из 918 `OUTING PICK`, 76 %). Внутри
  703 строки «no monster within 4000 and no reachable wander point» на 485 бот-мин. Бафы: из 918 попыток до входа 20 %, отложено 72 % («никто не продаёт» 629), полный
  набор — 4 из 207; сонги / денсы — 106 сделок DONE. Смертность от мобов: поверхность ~1,8 на бота в час, подземелья ~14,7 (×8 при том же оружии). Убийцы: Crypt Inquisitor,
  Crypt Archon, Nephilim Priest, Sepulcher Sage. Механика (датапак): у Lilim Magus / Priest и Nephilim Priest — 4094 NPC Cancel Magic (DispelAll: снимает всё, броска нет,
  каст 6 с, рвётся уроном), Sleep, Silence; у Inquisitor / Sage — агр 1000 и Berserk; множители HP ×4 и M.Atk. Моб MAGE кастует случайный дальний скилл ~11 % за тик
  1 с → Cancel ~раз в 36 с на моба (расчёт). После снятия бот возвращает только самобафы (автоюз ядра, 300 мс); тогглы (кроме Transfer Pain) и купленное — до города.
- [x] **Сумка (Core 01.12c) — ГОТОВО по логу.** `BAG N/limit` 13 128 строк у 436 ботов: максимум за окно 104 / 250, медиана последнего замера 36 (до: 200–640);
  `BAG OVER LIMIT` 0; разгрузок 4 058. Не оценено: «нет ячейки — отложить» не срабатывала (0). Попутно: `BAG kept, nobody takes it` 1 404 строки у 227 ботов (Cord, руда).
- [ ] **Петля стражи у красных — НЕ ГОТОВО.** `revived with karma` 4 142 (265 ботов) → `KARMA … away from` 2 439, `PAST` 12; смерти от стражи: Patrol 47, Sherring 2,
  **Eastan 74** (30876, Guard 80, Aden — `kb\npcs.json`), из них 96 — в 5 мин после воскрешения с кармой (было ~3 в час, стало ~6). Выпадение с кармой за прогон: 1 632
  смерти, 10 159 вещей, 154 бота (до: 35 / 181 / 9 за 3,5 ч).
- **PvP (Core 30.11).** [x] Бои за место 77 (ночь 30.11: 903 за 9 ч), пары — по разу (одна — дважды), повторов после `GIVES WAY` / `TRUCE` 0; `not a failure of the place`
  16 151 из 16 151, COACH с убийцей-игроком 0; отряды мести 297, у клана не чаще раза в час (минимум 60,0 мин). [ ] **Массовое PvP — НЕ ГОТОВО:** всего смертей 28 849, от
  игроков 16 151 (**56 %**; смерть от игрока пишется двумя строками — `killed by <X> at` и `killed by the player`), ~1 025 в час (ночь 30.11: 109–250). Причина у убийцы за
  120 с: помощь («защищает» / «идёт на помощь») 28 %, ответ на удар 24 %, месть («охотится на убийцу») 13 %, вар 3 %, ПК 27, бой за место 20, без объяснения 31 %.
  Пар 12 490, > 4 смертей — 45 (разбросаны на 4–15 ч): затяжное PvP — тысячи коротких цепочек «удар → помощь → месть». `GIVES WAY` 12 242 (было 1 361). Не оценено: вар
  (87 повторов на врага < 15 мин — свободны ли боты 70+ / A–S, не проверено), длительность боёв за место (окончание найдено у 19 из 77).
- [ ] **Дроп с ПК (баг-репорт 29.11 п. 3) — НЕ ГОТОВО.** Выпавшее с игрока получает владельца 0 (`Inventory#dropItem` :743) и `setProtected(true)` при
  `DestroyPlayerDroppedItem = False` (`Player#dropItem` :3774–3781 — это защита от автоудаления, не «дроп убийцы»); подбор бота `AiHunt.loot` :2282, `AiAct.pickup` :625 и
  автоплей ядра (`AutoPlayTaskManager` :243) берут только `!isProtected() || ownerId == я` — не поднимает никто, лежит до перезапуска. Лог: из 7 378 выпавших в окне ни
  одного кольца / свитка / банки / адены не поднято (20 совпадений по имени — дешёвые материалы и стрелы, как дроп мобов).
- [ ] **Дуалы — НЕ ГОТОВО.** BD 13 (ур. 63–78), Gladiator 14, Duelist 3: с DUAL 0 из 30 (двуручники C / D). План DUELIST ставит DUAL первым, но взять негде: в
  `kb\gear.json` у всех 119 DUAL `gm: false`, `craft: []`; кузнец датапака собирает дуал из двух мечей (мультиселл 1001), в модуле этого действия нет. SWS (13) — роль TANK
  (1H + щит), Sword Blunt Mastery (217) на DUAL не действует — по плану. Оружие у всех 30 на 60–79 ур. — C / D (B / A / S нет).
- **Мана в Antharas Lair (жалоба «шарики сжигают ману по фулу даже с бижутерией C / B»).** По STATE (525 тыс. строк, 388 ботов в прямоугольнике логова) провалов MP
  ≥ 50 % за ≤ 10 с — 8, частота как вне логова (0,015 против 0,016 на 1 000 строк), 6 из 8 — в драке с ботами. Death Wave (20621): 4039 NPC MP Drain (мощность 165,
  откат 8 с), M.Atk 356 × 1,21, спиритшот 30 %; расчёт — C-бижутерия ~10–13 % MP за удар, B ~8–10 %, крит ×3 (M.Def бота оценён без бонуса MEN — не проверено). Чья мана
  (игрок / боты) и какой моб — уточнить у владельца.
- [~] **Core 02.12 — замер эффектов** (квиз — «Журнал решений» 02.12). `AiBuffs` 5849 → 6020: `record Fx`, чистые `stripped` / `newMobDebuffs`, `watchEffects`
  (из `AiBot.tick` после `_group.sample(p)`, раз в 3 с, только при отладке бота; смерть и выключенная отладка сбрасывают снимок; исключение не роняет тик). Строки:
  `EFFECT STRIPPED <n> buff(s) at once[ - ALL, nothing left | , <k> left]: <имена> | near: <имя> Lv<ур.> (monster|player|npc) last <скилл>(<id>)…` и
  `EFFECT DEBUFF <скилл>(<id>) Lv<ур.> from <моб> for <с> s`. Харнесс `tools\effect_watch_test\EffectWatchTest.java` — ALL OK, 28; регрессия `SignsWindowTest` 70,
  `BagRoomTest` 70, `ConflictTest` 38; компиляция 0 ошибок; **сборка 09 — 02.12, `SETUP 09 FINISHED`**. Ревью инвариантов: блокирующих нет; известное ограничение — `near`
  берёт последний каст за всё время (ядро его не сбрасывает) и не видит уже убитого кастера; предложено: показывать мобов с dispel-скиллом в списке и «кастует сейчас».
  Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.

### Core 03.12 — цепочки PvP короче, белых не добивают, красные моются на своих мобах и не ходят в город, дроп со смерти поднимают и возвращают (квиз 03.12, 3 раунда) [~] компилируется, харнесс зелёный, в игре не проверено
**Повод.** Владелец 03.12: «каждый удар цепочку запускал, они не развивались, а только бились; всюду куча дропа с ПК, его никто не поднимает; ПК отмываются на лоу
лвл мобах и в город бегают об гвардов убиваются; для ПК недоступны телепорты, торговцы и многие квесты». Цифры — «Разбор прогона 01.12 15:27 → 02.12 18:46» выше. Ответы
квиза — «Журнал решений» 03.12. Устройство — ARCHITECTURE 18zx.
- [~] **Помощь** (`AiCombat`): зов — один раз на врага за бой и только если бот проигрывает; помогают пати и клан (знакомые — нет) и только пока союзник проигрывает; зов
  клана — по тому же правилу. Осада и РБ — как раньше.
- [~] **Белые** (`AiCombat.white / whiteStop`): флаг врага погас — бой окончен; белый с начала — 8 с на ответ, ниже 25 % HP — не добивать; не ответивший — 30 мин не бить
  первым (`engage`), долг клана снимается (`AiClanDuty`); бой за место — молчащая сторона уступает (`AiRival.noAnswer`). Исключения: ПК хищника, вар в обе стороны.
- [~] **Красные на виду**: DEFENSIVE / PREDATOR, красный один, не выше уровня, раз в 30 мин.
- [~] **Длина**: бой за место 5 мин (`AiRival.FEUD_MAX_MS`, `AiCombat.FEUD_FIGHT_MS`), 1 смерть (`AiConflict.DEATHS`), вражда 10 мин (`MAX_CONFLICT_MS`).
- [~] **Отмыв** (`AiKarma.washLevel / washZone`, `AiHunt.karmaHunt`): рабочий уровень, не ниже уровня −6, серых нет, мест в городе нет; кончаются банки — до уровня −4.
  Допущение Claude: «рабочий уровень» поднят до уровня −6, если отставание шмота опустило его ниже (разбор 02.12: у 700 из 918 он был на 10–12 ниже — это серые мобы).
- [~] **Город и стража** (`AiMove`, `AiRoutes`): красный не идёт к цели в городе (3 500 от точки города), его дороги не проходят через города, стража (тип `Guard`, Eastan
  тоже) — круги в обходе на любой ходьбе. Правила сервера — `setup\10_server_rules` раздел 12: `AltKarmaPlayerCanUseGK / CanShop / CanUseWareHouse = False`.
- [~] **Банки красному** (`AiKarma.askSupplies` из `AiTrip`, `AiMeet.startBring` SUPPLY): свой (пати / клан / друг по характеру) несёт из своей сумки (своего — половину),
  по цене бота. Допущение Claude: «покупает в городе» заменено на «несёт из своей сумки» — у ботов запас банок и зарядов на 2 ч, а покупка для другого потребовала бы
  второй поход в город; у кого нет лишнего — тот не идёт, красный моется на мобах послабее.
- [~] **Дроп со смерти** (`AiPkDrop`): учёт выпавшего у любого игрока, 30 мин на земле при любых `DestroyPlayerDroppedItem` / `DestroyEquipableItem` (таймер ядра
  отключается у этих вещей), подбор по владельцу и защите ядра (`free`), хозяин идёт за своим, друзья в 2 000 — за вещами друга, пока убийцы рядом нет; друга — живому
  всегда, боту — по характеру (`returns`), отдают встречей (`AiMeet` RETURN) или трейдом живому.
- Харнесс `tools\pvp_karma_test\PvpKarmaTest.java` — ALL OK, 43; `ConflictTest` (новые числа) — ALL OK, 38; регрессия `EffectWatchTest` 28, `NamesTest` 77, `SignsWindowTest`
  70, `BagRoomTest` 70. Модуль: 102 файла, `javac --release 21` против классов GameServer.jar сборки 03.12 (версия классов 71 → 65, только для проверки) — **0 ошибок**.
  Сборка 09 и шаг 10 — не запускались (за владельцем).

**Проверка** (владелец): `setup\09_build_bots.bat` → `setup\10_server_rules.bat` (лог: «== 12. Red names (karma) ==», три ключа False) → старт → 2–3 ч. В debug.log:
`HELP CALL vs` — не больше раза на врага за 3 мин; `FIGHT END vs … WHITE:`; `RED HUNT` — не чаще раза в 30 мин у бота; `KARMA … wash level`; `the goal … is in a town - a red
name`; `KARMA SUPPLIES`; `PK DROP`; `BRING START`. В java0.log: `AiPkDrop: N item(s) fell out of`, `… lay 30 min - removed`, `returned … to`. Метрики против прогона 01.12–02.12:
доля смертей от игроков (было 56 %, ~1 025 в час), смертей от стражи после воскрешения с кармой (было 96), выпавших с кармой вещей (было 10 159 за 27 ч), убийств мобов в час.
В игре: красный не идёт в город и не бегает через него; экипировка с ПК исчезает через 30 мин, если никто не поднял; живому игроку друг-бот приносит его выпавшее.

### Core 03.12b — дуалы в ГМ-шопе, Варсмиты только на тестах, аугмент не падает, 20 слотов, Кенсел — случайные бафы, маги и профессия, пати до 9 (квиз 03.12b) [~] компилируется, харнесс зелёный, в игре не проверено
**Повод.** Владелец 03.12 — 8 пунктов вдогонку к Core 03.12. Ответы квиза — «Журнал решений» 03.12b. Устройство — ARCHITECTURE 18zy.
- [~] **ГМ-шоп** (`kb\tools\gen_gmshop.py`): вкладка «Duals» после «Swords 2H» — D 25 (`9100216`), C 35 (`9100316`), только кованые в ваниле; прочие ID листов
  не сдвинулись; `kb\gear.json` — `gm: true` у 60 дуалов (боты видят их в магазине). Главная страница `50100.htm` не перегенерирована (ручная кнопка GHP).
- [~] **Варсмиты** (`AiSiegeSmith`): только `//aibot siege` (тест) — создаёт под тест, `endTest` удаляет в конце или отмене; `cleanup` через 3 мин после старта один раз
  удаляет старых (имена из строк `AiSiegeSmith: X Lv N Warsmith -> ` в `log\java*.log` и записи тестов `data\aibots\siege_smiths.json`). Удаление —
  `AiBotManager.deleteBot`: глава клана остаётся, персона — в `data\aibots\archive\<время>\memory`. **Необратимо** (персонаж из БД); `//aibot smiths` — то же вручную.
- [~] **Аугмент** — крючок H15 в `Player#onDieDropItem` (`itemDrop.isAugmented() ||` в списке «не ронять»), независимо от `AltAllowAugmentTrade`.
- [~] **Сумка** (`AiBag.RESERVE` 20): `mustUnload` — 80 % или свободно < 20; `lowRoom` — без спойла (`AiReflex`) и подбора (`AiHunt.loot`, автоплей); `npcWhenFull` —
  STORE-предмет торговцу, когда склад полон: не «дорогой», не цель бота, часть / рецепт — только дешёвые (ниже B, не топ), ресурс — не топ. «Дорогие» —
  `data\aibots\keep_items.json`, вкладка карты «Дорогие» (`/api/keepitems`), боты перечитывают за 10 с; в SELL такие идут на склад / Маркет.
- [~] **Кенсел** (шаг 10, раздел 13; эффект `DispelRandom` — оверлей `scripts\handlers\skill\effects`, регистрация в `EffectMasterHandler.java`): 4094 NPC Cancel
  Magic — 1–3, 4177 BOSS Cancel Magic — 1–5, 1056 Cancellation — шанс 50 / сопротивление × (1 + (маг. уровень − уровень цели) / 100), 5–95 %, 1–5; 342 Touch of Death —
  `Formulas.calcEffectSuccess` скилла, 1–10. Бафы — `getBuffs()` + `getDances()`, `canBeStolen`, перемешаны; РБ-цель не трогается. Правка файлов — `Protect-L2Edit`
  (правку пользователя не трогает).
- [~] **Профессия** (`AiQuest`): квест на профу с уровня −1 (`PROF_QUEST_BEFORE`), другой квест откладывается (`proofPick`), в пати не идёт и выходит раз в минуту
  (`AiGroup`, если пати не помогает с квестом); «адена в сумке — купить» отключено; на уровне профы +5 (`PROF_QUEST_GRACE`) без пруфов — покупка (`AiReflex`);
  копилка (`AiBrain.professionFund`) — при любом оружии, недостающее — со склада; пока профа просрочена — охота на 5 ниже (`AiHunt.PROF_LATE_LEVELS`);
  `AiTactics.weak` — лучший нюк своего вида не «устаревает» (`bestOfKind`).
- [~] **Пати и РБ** (`AiGroup.MAX_MEMBERS` / `MAX_WITH_SUPPORT` 9, пост на доске до полной; `AiRaid.MIN_PARTY` 9, сквад живого — 8 ботов + он; сбор — все боты
  сквадов у босса, иначе «не собрали полную группу»).
- [~] **Народы** (`AiChronicle.FEUD_REFUSAL` 1/6): приглашение живого (`AiBotManager.onPartyInvite`) и пост бота (`AiGroup`) — отказ за народ 1 из 6 со словами;
  вступил — половина раз ворчит в чате группы; в промпт чата (`AiPersona.chatPersona`) после текста народа — «вражда в словах, отказ — примерно раз из шести».
- Харнесс: `PartyProfTest` (новый) ALL OK, 20; `BagRoomTest` ALL OK, 78 (+8: резерв 20, `parseIds`, `npcWhenFull`); регрессия `PvpKarmaTest` 43, `ConflictTest` 38,
  `EffectWatchTest` 28, `NamesTest` 77, `SignsWindowTest` 70, `ManaTest` 18, `CraftLabTest` 65 (KB репозитория). Модуль: `javac --release 21` против классов
  GameServer.jar сборки 03.12 — 0 ошибок; `DispelRandom` — против классов ядра, 0 ошибок. Сборка 09 и шаг 10 — не запускались (за владельцем).

**Установка и обновление.** Отдельных действий нет: шаг 23 «Обновить» → 09 (крючок H15 вставляется в исходник ядра, ядро и модуль пересобираются) → 10 (оверлей
с `DispelRandom.java` и мультиселлами дуалов, раздел 13 правит 4 файла скиллов и `EffectMasterHandler.java`). Новая установка — то же через мастер.
`data\aibots\keep_items.json` создаётся вкладкой «Дорогие», в репозитории его нет.

**Проверка** (владелец): `setup\09_build_bots.bat` (лог: «[H15] inserted into Player.java») → `setup\10_server_rules.bat` (лог: «== 13. Cancel» — 1 регистрация и
4 скилла) → старт (GameServer: без ошибок компиляции скриптов, `DispelRandom` среди эффектов) → в игре: ГМ-шоп → «Duals»; моб с кенселом снимает 1–3 бафа;
Cancellation по мобу / боту — не каждый раз; карта 8787 → «Дорогие» → ID → «Сохранить». Через 3 мин после старта в java0.log: «AiBotManager: X deleted (the siege Warsmith of
before 03.12 …)» (старые Варсмиты). debug.log: «PROFESSION … quests first (quiz 03.12)», «CHOSE profession quest», «put aside - the profession quest comes first», «пора делать квест на
профессию», «не собрали полную группу», «the old feud of the races». Метрики: уровень первой / второй профессии у ботов (было 30–44 / позже), смерти магов 20–40.

### Core 04.12 — проклятое оружие, красные у стражи и сброс кармы, бои за место раундами со сбором своих, пет под защитой, SoE не под мобом, бег без стояния, закрытые квесты профы (квиз 04.12, 5 раундов) [~] компилируется, харнесс зелёный, в игре не проверено
**Повод.** Владелец 04.12: проклятые мечи (Zariche, Akamanah), красным некуда идти мыться, «слишком топорные стали бои за локацию», плюс вопросы — почему не вернули
поднятую вещь, почему не проходят квесты 2-й профессии, как умирали в катах. Разбор прогона 03.12 → 04.12 — проект `claude/run_2026-12-04.md`: долг возврата снимался в
начале встречи (Torys47 → Galin35: владелец умер по дороге, адена осталась у нашедшего); 14 из 22 квестов 2-й профы закрыты для всех, боты всё равно их брали и
стояли вне пати; 306 из 837 паник стояли на месте до смерти (точка бегства сбрасывалась каждый тик); Akamanah «удалён» дропом с ПК через 30 мин, хотя ядро держало
его брошенным. Ответы квиза — «Журнал решений» 04.12. Устройство — ARCHITECTURE 18zz.
- [~] **Проклятое оружие** (`AiCursed`, новый, тело): держатель бьёт ближайшего игрока в 3 000 (кроме своих и друзей), белые правила его не держат (`AiCombat.white`:
  убийство мечом кармы не даёт); волна охотников — ~25 % подходящих (уровень ≥ держателя −5, свободны) по характеру, целыми пати, 15–30 мин, следующая волна — через 45 мин
  (новый держатель — через 15); меч на земле поднимает ближайший свободный бот в 2 500 (`doPickupItem`). `AiPkDrop` меч не учитывает и не удаляет.
- [~] **Красные** (`AiKarma`, `AiHunt.guardTick`, `AiMove.setRedTownOk`): нет пути к зоне отмыва 5 мин (зона не найдена, без дороги, дальше 20 000, последний поход
  сорвался) — к ближайшей страже города, бьёт её, паники нет, город и стража не преграда; смерть снимает четверть кармы. Карма — 0 силой через 30 мин с получения
  (`AiBot.karmaClock`, не у держателя меча).
- [~] **Место смерти и вещи** (`AiPkDrop`): хозяин идёт к месту смерти с любой дальности (дальше 6 000 — красный пешком, белый — `AiJourney` с ГК), «проверил» — в 350;
  долг возврата другу снимается только по итогу встречи (`AiMeet.end` → `onReturnEnd`): сорвалась — снова через 2 мин, боту — 20 мин, живому — час, потом себе.
- [~] **Бой за место раундами** (`AiFeud` — раунды и конец, `AiFeudMuster` — сбор своих; оба новые, логика): вражда начинается спором за мобов (`AiRival.attack`) или
  смертью бота от игроков в поле (`AiFeud.onBotKilled`; не осада, РБ, фестиваль, олимпиада, дуэль, ивент, вар в обе стороны, держатель меча, красная жертва, пати живого,
  сторона, которой уступил). Раунд ≤ 5 мин: проиграл тот, у кого у места (3 000) никто не стоит, или — по времени — у кого больше смертей в раунде; поровну — ничья, не в
  счёт; сторона ушла — раунд ждёт её возвращения. Конец: 2 раунда подряд — уход на час (`AiConflict.giveWay` с зоной вражды), победители — перемирие и остаются; 10 мин боя
  без победителя раунда; вся вражда 20 мин (обе стороны 70+ в A / S — 20–60 случайно); после ничьей / времени уходит сторона с большими потерями, поровну — пришедшая
  (у спора — забравший мобов, у смерти — убийцы); одна сторона стоит у места, другая 3 мин не идёт — ушла. Павший, ожив вдали: враг один и не выше на 3+ уровня — один;
  иначе зовёт ботов своей пати не у места и свободных сокланов (без пати, не заняты, не ниже сильнейшего врага на 5+; столько, чтобы врагов было на одного меньше, ≤ 4),
  сбор там, где он ожил (все или 5 мин), бафы 20–90 с (баферы пати + `AiBuffs.shopForFight`), выход вместе, у места — охота там до конца вражды и ближайший враг. Звать
  некого против группы — сторона уступает. Смерть во вражде не уводит с места сама (`AiConflict.onKilled`), отряд мести клана не шлётся (`AiClanRecruit`). Голосование
  о мести после проигрыша (`afterLoss`) и `FEUD_MAX_MS` убраны.
- [~] **Пет** (`AiHunt.defendPets / watchPetAttackers / petThreat`, `AiCombat.petAttackedBy`, `AiBot.findThreat`): моб на пете своём / пати в 1 500 — бьют его первым
  (пати — через цель лидера); игрок, бьющий пета, — как напавший на хозяина.
- [~] **SoE / unstuck под мобом** (`AiBot.startEscape / clearTick`, `AiHunt.killFirst / clearChasers`): с мобом на боте не читает: добивает, если по силам (один моб — HP
  бота ≥ 35 % или моб слабее; два — ≥ 60 % и слабейший ≤ 50 %; моб на 6+ выше — нет), иначе бежит, пока не отстанут (60 с бега — бьётся с тем, что на нём); читает, когда никого.
- [~] **Бег** (`AiHunt.runFrom / newFleePoint / straightPoint`): точка держится, пока планируется путь; 3 с без движения — бег по прямой ядром (900 / 600 / 350 по
  геодате), не вышло — новая точка. Хил на себя во время бега — нет (`AiCombat.support`).
- [~] **Квесты профы** (`AiQuest.choose / proofPick`): закрытый для всех (`stalledToAll`) — как брошенный: не берётся и не держит бота вне пати; закрыты все — покупка.
- Харнессы: `tools\feud_test\FeudTest.java` (новый) — ALL OK, 86; `PvpKarmaTest` 43 (константа раунда вместо `FEUD_MAX_MS`), `ConflictTest` 38, `PartyProfTest` 20; регрессия
  `BagRoomTest` 78, `EffectWatchTest` 28, `Core2711fTest` 18, `NamesTest` 77, `SignsWindowTest` 70; `CraftLabTest` здесь не запускался (нужен KB репозитория). Модуль:
  105 файлов, `javac --release 21` против классов GameServer.jar сборки 03.12 (версия классов 71 → 65, только для проверки) — **0 ошибок**. Сборка 09 — за владельцем.

**Проверка** (владелец): `setup\09_build_bots.bat` → старт → 2–3 ч. В debug.log (PVP): `CURSED HOLDER … attacks`, `CURSED HUNT: … goes for him for N min`, `CURSED HUNT over`;
`FEUD STARTED by the death of`, `FEUD ROUND N starts / lost by … in a row`, `FEUD: fell, … calls … to <город>`, `FEUD GATHERING at …: all here / time up`, `FEUD GATHERING: sets off`,
`FEUD: back at the place`, `FEUD OVER (…)`; ZONE: `GUARD RUN: karma …`, `KARMA CLOCK: red now`, `KARMA RESET by force`; TELEPORT — `wants a Scroll of Escape … but N monster(s) on it - kills / runs off
first`, `nobody on it after N s - reads …` (без второго чтения под мобом). В java0.log: `AiCursed: … picked up …`, `AiCursed: … is held by … - N of M fitting bot(s) go for him`, `AiFeud: the feud over … is over
(…): … leave, … stay`, `AiBot: X karma K reset by force 30 min after it came`. Метрики против прогона 03.12 → 04.12: смерти в панике на месте (было 306 из 837), квесты профы,
взятые закрытыми, возвраты друзьям (успех / провал), смерти от стражи с кармой и время до белого имени, длина вражд и сколько раз сторона уходила после 2 раундов.
В игре: пет под мобом — пати бьёт моба; бот под мобом не читает SoE, пока моб на нём; держатель меча на карте — к нему едут охотники.

### Core 04.12b — вылет клиента от подъёма проклятого меча; сначала добить всех, кто бьёт бота, пета и группу (квиз 04.12b) [~] компилируется, харнесс зелёный, в игре не проверено
**Повод.** Владелец 04.12 22:0x: у пользователя проекта вылет клиента, когда рядом бот поднял Akamanah (`General protection fault`, история
`UObject::ResolveName <- StaticLoadObject <- StaticLoadClass <- APawn::SpawnNTransientEffect <- UNetworkHandler::Tick <- SocialActionPac`), «с Zariche может
быть та же проблема»; и «боты просто на себе пачку мобов держат, те их лупашат, а они их не замечая идут бить следующего» — пусть не бьют и не бегают рядом
с другими мобами, пока не добьют всех, кто бьёт их, включая сопартийцев. Ответы квиза — «Журнал решений» 04.12 (Core 04.12b).
- [~] **Вылет (крючок H16).** Разбор: `CursedWeapon#activate` (:390) через 300 мс шлёт всем рядом `SocialAction(…, 17)`. Клиент (`engine.dll` владельца, разбор кода):
  `UGameEngine::OnSocialAction` — 15 → эффект 20002 (левел-ап), 16 → 20004 (герой), 17 → `APawn::SpawnNTransientEffect(20005)`, ≥ 20 — ничего; 20005 по
  оружию пешки: 8190 (Zariche) — `LineageEffect.it_zariche_levelup`, 8689 (Akamanah) — `LineageEffect.e_u540_levelup` (два раза, на две кости), иначе ничего;
  класс грузится `StaticLoadClass`. У владельца оба класса в `client\system\lineageeffect.u` есть (пакет `Lineage2Ver111`, XOR 0xAC) — клиент того пользователя
  другой сборки, у него загрузка эффекта роняет клиент. Путь у обоих мечей один. Крючок H16: вместо 17 — `SocialAction.LEVEL_UP` (15), вспышка левел-апа есть
  у всех клиентов; аура меча (`FNCursedWeaponEffect`, по уровню в CharInfo / UserInfo: `it_zariche_sword_a/b/c`, `e_u540_aka_*`, `e_u540_manaf_*`) — как была.
  Если у того пользователя клиент падает и от ауры (увидел держателя — вылет без подъёма) — его клиенту не хватает эффектов мечей, это уже квиз «убрать ауру».
- [~] **Сначала бьющие (крючок H17 + `AiHunt`).** Причина: тик бота — 3 с, автоплей ядра (`AutoPlayTaskManager`, раз в 700 мс) при пустой / негодной цели берёт
  ближайшего моба (член пати — цель лидера); после каждого убийства бот шёл к следующему, а мобы на нём и на сопартийцах шли следом. Теперь «бьющие» —
  `AiHunt.pressing`: живые мобы в 1 500 от бота, которые бьют его, его пета, сопартийца в 1 500 или пета сопартийца (не РБ и не миньоны РБ, не в мирной зоне,
  которых можно бить, не в игноре); хил / баффер группы ботов (`AiGroup.supportOnly`) — только своих и своего пета. Выбор `AiHunt.pressTarget` (чистая часть —
  `choosePress`): член группы — цель лидера, если она из бьющих; иначе та, что уже бьёт (из бьющих); иначе по ряду (на себе, свой пет, хил / маг, остальные,
  их петы) и меньше HP; лидер и одиночка — та, что уже бьёт, иначе меньше HP; поровну — ближе. Цель, у которой за 30 с не убавилось HP (`pressStuck`), —
  2 мин не считается (строка debug `PRESS: … lost no HP in 30 s (out of reach?)`). Где действует: автоплей ядра — крючок H17 (`AiBotManager.autoPlayTarget` →
  `AiHunt.autoPlayTarget`: новую цель автоплея заменяет бьющий; выбранный игрок (PvP) и держатель меча — без замены); тик охоты (`focusAttacker` на всех бьющих,
  `hunt`: пока есть бьющие — ни новой цели, ни похода к мобу, ни брожения, ни смены на квестового); член пати в HUNT (`AiHunt.tick`) и в ASSIST (`AiBot.findThreat`:
  после «снять с хила» и пета — бьющие, потом цель лидера); отдых (`rest`: не садится и встаёт, пока бьют сопартийца — лидер садился ждать того, кого бьют);
  дорога (`travel`, `townReplan`, `dungeonWalk` — бьют сопартийца — останавливается); пулл к лагерю (`AiPull` не начинается, пока бьют кого-то из пати).
  `attackers()` (≥ 2 на боте) убран — его заменяет «есть бьющие».
- Харнесс: `tools\press_test\PressTest.java` (новый, пакет модуля) — числа квиза, `choosePress` (лидер, одиночка, член пати, ряды, ничья), `pressStuck` —
  ALL OK, 22; регрессия `FeudTest` — ALL OK, 86. Модуль (105 файлов) + `CursedWeapon.java` и `AutoPlayTaskManager.java` с крючками (вставлены теми же регэкспами,
  что в шаге 09) — `javac --release 21` против классов GameServer.jar сборки 03.12 (71 → 65) — **0 ошибок**. Сборка 09 — за владельцем.

**Проверка** (владелец): `setup\09_build_bots.bat` — в `setup\logs\09_build_bots.log` строки `[H16] inserted into CursedWeapon.java`,
`[H17a]` / `[H17b] inserted into AutoPlayTaskManager.java` (Core 04.12c; было `[H17]`) → старт → прогон. (1) Меч: `//create_item 8689` (или 8190) рядом с ботом, выбросить — бот поднимает (`AiCursed: … picked up`),
у клиента рядом — вспышка левел-апа, без вылета; лучше проверить и на клиенте того пользователя. (2) Бьющие: debug.log (COMBAT / HUNT) — `PRESS: the autoplay picked … - takes …`,
`PRESS: N monster(s) on me / the party - no new target`, `fights the attacker first: … on <имя>`; в игре — группа ботов не идёт к новому мобу, пока на ком-то висит моб;
одиночка с паровозом добивает его на месте. Метрики против прогона 03.12 → 04.12: смерти ботов в пати с 2+ мобами на себе, «паровозы» (`attackers` ≥ 3 в строках COMBAT).

### Core 04.12c — крючок H17 «розеткой»: ядро собирается с модулем любой ветки (квиз 05.12) [~] компилируется, харнесс зелёный, шагами 09 / 23 не проверено
**Повод.** Коллега 04.12, проверка PR Core 04.12b: обновление на `dev` — крючки добавляются, сборка зелёная; переход на тестовую ветку (`main` / `stage`) — модуль
заменяется версией без `AiBotManager.autoPlayTarget`, а H17 в ядре остаётся: компиляция ядра в шаге 09 падает, шаг 23 — FAILED, повтор тоже, назад —
`23_update_undo.bat`. Это долг #17 («крючки шага 3 только добавляются», записан 03.12 «до первого нового крючка» — ADR-0008, пункт ниже в разделе обновления из
git); коллега поднял его до P1. Касается любого, кто собрал `dev` и переключится в мастере на `main` или `stage`. Ответы — «Журнал решений» 05.12.
- [~] **H17a–b вместо H17** (`setup\09_build_bots.ps1`): H17a — поле ядра `public static volatile java.util.function.BiFunction<Player, Creature, Creature> AIBOTS_TARGET`
  (после `AUTO_ATTACK_ACTION`), H17b — перед `// New target was assigned.` копия поля и `creature = (копия == null) ? creature : копия.apply(player, creature)`. Классов
  модуля в ядре нет. Перед вставкой шаг 09 вынимает строку первого H17 (лог `[H17] the first H17 … taken out`).
- [~] **Модуль** (`AiBotManager.plugAutoPlayTarget`, из `init`): `getField("AIBOTS_TARGET").set(null, AiBotManager::autoPlayTarget)`; поля нет — предупреждение в java0.
  Модуль старых веток поле не трогает: `null` — автоплей как в Mobius.
- [~] **Правило** CLAUDE.md 4.5: новый крючок не называет классы модуля — только «розетка» ядра; сменился текст крючка — новый номер и вынуть старую строку в шаге 09.
- Проверка в облаке: регэкспы шага 09 (Python, те же выражения) на `AutoPlayTaskManager.java` коммита a4c31517 — чистый: H17a, H17b вставлены; с первым H17: вынут,
  итог = чистый + H17a–b; повтор: `already present`, файл тот же. `AutoPlayTaskManager.java` (H17a–b) + `CursedWeapon.java` (H16) собраны против GameServer.jar
  **без классов модуля** (как на `main` / `stage`) — 0 ошибок; модуль (105) + они — 0 ошибок. `PressTest` (+6 проверок розетки) — ALL OK, 28; `FeudTest` — ALL OK, 86.
  PowerShell-харнессы установки (`SetupFilesTest` и др.) здесь не запускались (нет PowerShell) — за владельцем / коллегой.

**Проверка** (владелец или коллега): (1) на `dev` с первым H17 в ядре — `setup\09_build_bots.bat`: в логе `[H17] the first H17 … taken out`, `[H17a] inserted`,
`[H17b] inserted`, BUILD SUCCESSFUL; в java0 при старте — `the autoplay target socket (core hook H17) is plugged in`. (2) Мастер → переход на `stage` (или `main`) —
шаг 23 `FINISHED`, сборка ядра зелёная; в java0 строки про розетку нет (модуль старый). (3) Назад на `dev` — `[H17a] / [H17b] already present`, строка розетки есть.
(4) `powershell -NoProfile -ExecutionPolicy Bypass -File tools\setup_test\SetupFilesTest.ps1` — ALL OK (шаг 09 изменён: блок H17). Кто уже стоит на `main` / `stage`
с упавшей сборкой — назад на `dev`, обновить его этим фиксом, потом переход; или `git -C L2J_Mobius checkout -- L2J_Mobius_CT_0_Interlude/java/org/l2jmobius/gameserver/taskmanagers/AutoPlayTaskManager.java`
и шаг 09.

### Версии и концы строк (квизы 04.12; ADR-0023, ADR-0024, ADR-0025) [~]

Владелец 04.12: «синхронизировать гитатрибуты и продумать механизм версифицирования проекта и файлов», «донести правила до коллеги так, чтобы с
его стороны Claude их применял постоянно», «надо сделать так, чтобы они применялись всегда». Решения — «Журнал решений» 04.12, ADR-0025
(записка архитектора, триггеры 2, 3, 4). ADR-0021 / 0022 и файлы возврата на старую ветку — в `feature/return-to-older-branch`; этапы 0б и
дальше — после её вливания в `dev`.

- [x] `.gitattributes` (ADR-0024): `* text=auto eol=crlf` + `binary`; в репо LF (перенормализация — 0 блобов), на диске и в `git archive` — CRLF.
  Харнессы с файлом на `dev` `2127538` (Core 04.12): `SetupFilesTest` 361, `UpdateWizardTest` 203, `UpdateTest` 214, `RulesKeepTest` 147, `VersionTest` 99 — ALL OK. ZIP `dev` с GitHub после PR #10 — все 461 текстовых файла
  с CRLF, ни одного с LF (04.12).
- [~] Этап 0а (ADR-0025): `setup\00_version.ps1`, `tools\version_bump.ps1` (помощник GitHub), `.github\workflows\version.yml` (подъём на каждый
  push в `dev`), `tools\setup_test\VersionTest.ps1`; `VERSION` пишет только GitHub (в коммите файла нет); правила — `CLAUDE.md` раздел 8 (+ пункт 6
  раздела 6). Число проверок `VersionTest` — `docs/CHANGELOG.md` 04.12. **Проверено на GitHub 04.12** (PR #10, влит `5115827`):
  действие `version` зелёное (лог: `VERSION: none -> 2026.12.04 … pushed 5b34a6c4`), коммит `version: 2026.12.04` от `github-actions[bot]`,
  в ZIP `dev` — `2026.12.04`. Второе вливание того же дня — PR закрытия 0а (`fix/version-0a-checked`, только документы): после слияния
  в `dev` должен прийти `version: 2026.12.04.2`; до этого — НЕ ПРОВЕРЕНО (харнесс — ALL OK).
- [ ] Этап 0б: направление «новее / старее» в шаге 23 и мастере по номеру + дереву + SHA (то же дерево — «та же версия»: сегодня `stage` ↔ `dev`
  мастер зовёт «старее»); номер в заголовке мастера, шаге 8, логе и `tx.txt` / `23_update_before.txt` / `world.txt`, копиях мира; запись сборки
  формата 2 (`VERSION` во входах, строка `version`) + штамп `data\aibots\kb\VERSION` и строка в `AiBotManager#init`; README, отчёт 17.
- [ ] Этап 1а: охрана kb поведения и выученного (номера 1); харнесс `tools\format_test`, файл `AiFormat.java`. Вопросы ADR-0022 — ответы владельца
  копии 10.12 («Журнал решений»), ждут подтверждения коллеги в PR ветки возврата; охват — все файлы мира модуля (ответ 10; первым шагом —
  разведка: полный список писателей `data\aibots`). Начинать после вливания `feature/return-to-older-branch` в `dev`, отдельным PR.
- [ ] Этап 1б: учёт мира — реестр, `"compat"`, НЕТ ≠ БИТЫЙ (подарки), атомарная запись, копия в `archive\`, стоп на несовместимом; выписка видов в
  `setup\world_format.txt`, шаг 23 предупреждает по видам и предлагает вернуть учёт из копии ухода.
- [ ] Этап 1в: настройки — `FormatVersion` в ini, `# format N` в `synonyms.txt`, порядок «перевод → номер → `appendMissing`».
- [ ] Этап 1 (а–в): слепок устройства каждого вида рядом с номером + проверка на GitHub («устройство изменилось, номер нет»; квиз 04.12,
  ADR-0025 п. 3) — на PR в `dev`, обязательная: `dev` только через PR, прямой push закрыт, служебный коммит номера в обходе правила
  (включает коллега; сначала сверить, что обход для GitHub Actions возможен).
- [ ] Этап 2: выученные навыки — «отключать, а не удалять». Этап 3: терпимые читатели записей установки. Этап 4: первый переводчик.
- [ ] Читатели `chronicle.json`, `legacy.json`, `siege_posts.json`, `crest_format.json`, `door_packet.txt` — терпимость к полю номера (первым шагом этапа 1).

### Core 05.12 — рациональная закупка расходников; всё платно, без скидок (квиз 05.12, 3 раунда) [~] компилируется, харнессы зелёные, в игре не проверено
**Повод.** Владелец: «научить некров покупать кости и пополнять». Навыки ИИ так не умеют (выученный навык — только по просьбе, без условий «≤ 500», без класса, общий
для всех). Разбор показал больше: всё, кроме руды, ботам давали бесплатно, руда — за 1 адену, реагенты (кости, камни) не покупались вовсе. Ответы квиза — «Журнал решений» 05.12.
- [~] **AiSupply** (новый файл, логика; ARCHITECTURE 18zza): каталог расходников бота (банка HP уровня, Greater CP с 40, заряды оружия, стрелы лука, что жгут его умения —
  `AiSocial.reagents`: руда, кости, камни, вода, кристаллы и заряды пета — `AiPet.stock`); **счётчик** на бота (`AiBot.getSupply()`): расход каждого предмета в час и доход в
  час по окнам ≥ 30 мин между походами (половина новое, половина старое; рост — лут — окно не портит); **запас** = расход × часы, часы = 4 × доход / цена расходников в час
  в пределах 2–12 (`life.ini` `SupplyHoursMin / Base / Max`); **заодно** — ниже трети запаса; **отдельный поход** — ниже 1/8 (≥ 10 мин расхода) для групп HP, заряды /
  стрелы, пет, реагенты атаки, и если денег хватит хотя бы на 10 мин; CP и руда бафов — только заодно; **срочно** (мимо часового лимита) — меньше 10 мин; **бюджет** —
  первый час HP / зарядов / пета из сумки, нехватку — со склада; остальное до запаса — из ≤ `SupplySharePercent` (50) % сумки, по порядку групп; не хватает — сколько хватит.
  По умолчанию (до замера) — медианы прогона 03.12–04.12; реагенты умений — оценка: атака 60 кастов / ч или ¼ отката, баф 6 / ч (замер поправит за первое окно).
- [~] **Где покупает** (`AiTrip.shopStep`): сначала Рынок — поштучные лоты дешевле лучшей цены города (`AiSupply.buyOnMarket`), потом у самого дешёвого продавца в городе:
  торговец по своей цене или ГМ-шоп по справочной. Бесплатного нет: `isGmFree` / `isFreeShot` / `isFreeArrow` / `BOT_ORE_PRICE` убраны (`isShot`, `isArrow`).
- [~] **ГМ-шоп** (`kb\tools\gen_gmshop.py` → мультиселлы `src\datapack\multisell\custom\910*.xml`, `html\merchant\50100*.htm`): шмот NG–C по справочной (было ½,
  `AiData.Gear.GM_PRICE_FACTOR` 1.0); новые страницы «Shots/Arrows» (9100401: SS / SpS / BSpS / стрелы всех грейдов, заряды петов) и «Ore/Potions» (9100404: руда, Cursed Bone,
  Energy Stone, вода, Phoenix Blood, Summoning Crystal, GHP, Greater CP, Mana Potion 3 000, Gemstone C), «Crystals D-S» (+A / S) — один прайс для ботов и игрока
  (`AiBrain.GM_CONSUMABLES`); `kb\supplies.json` — цены D / C зарядов справочные, ГМ-шоп в продавцах; `gen_economy.py` GM_SHOTS / GM_CRYSTALS — так же.
- [~] **Пати** (`AiGroup.urgentAffairs`): ниже порога похода — просит пати и клан (самый богатый на излишек бот продаёт по справочной, если просящий платит вдвое, иначе
  дарит; живой игрок — словами); никто — точка решения «сбегать / дотянуть»: пати в серьёзной опасности (кто-то < 50 % HP или бьют его) — остаётся; иначе «кончаются
  припасы — сбегаю в город, скоро вернусь», уход с билетом назад 30 мин (было 20) и походом сразу (`AiGoals.forceTrip`). С живым игроком в пати не уходит — только просит.
- [~] **Перед делом** (`AiRevive.prep`: РБ — до похода на место сбора, осада; `prepSupplies`: Фестиваль — до Оракула): свитки воскрешения, затем расходники ниже 75 %
  запаса, по поручению на предмет (ГМ-шоп / торговец). Было: соски до 10 000 бесплатно. В городе во время РБ / ивента / осады / помощи игроку поход не начинается (как было).
- [~] **Осада**: благословенные свитки (50) — покупка ≤ 50 % сумки (400 000 за штуку) — **06.12 убрано** (квиз 06.12: не брать вовсе), кристаллы и камни машин — покупка, недостающее платит казна клана
  (`AiSiegeWar.buyForSiege`); на **тестовой осаде ГМа** машины — бесплатно (инструмент теста, как TP-старт); Gemstone C на флаг — покупка с казной; поручение главы за камнями —
  по справочной с казны.
- [~] **Профы и крафтеры** (`life.ini`, шаг 10 раздел 8 с прежними значениями проекта в `$rulesWas`): `BotProfessionFee2 = 500000`, `BotProfessionFee3 = 50000000`,
  `BotCraftFeePercent = 100`; `AiBuffs` — руда набора по 400 (была 1); `AiShots` продаёт игроку только сверх 4 ч своего расхода.
- [~] **Точка решения** (`AiSupply.Decision`, `decide`, поле `director` = null): «поход за расходниками» и «в пати не хватает» — в debug строкой `SUPPLY DECISION ...`
  с вариантами и выбором кода; модель подключается к полю позже (задача ниже).
- Не тронуто: разовые подарки A / S и банок маны (Core 27.11f / 27.11j — уже розданы, новых ботов не касаются); навыки ИИ.
- Проверка в облаке: модуль (106 файлов) + GameServer.jar сборки 05.12 (major 71 → 65) — javac 0 ошибок; харнесс `tools\supply_test\SupplyTest.java` (пакет модуля, KB из
  `data/aibots/kb`) — ALL OK, 58 (цены, часы, числа владельца по костям: x1 — 600 / поход < 75, x25 — 2 400 / < 300, x100+ — 3 600 / < 450; бюджет и склад; счётчик;
  точка решения; планы без бесплатного); `Core2711fTest` — ALL OK, 18 (GHP теперь 900); `CraftLabTest` — ALL OK, 66 (стрелы без денег не планируются); генератор ГМ-шопа:
  прежний скрипт на `kb\source\datapack.zip` даёт ровно те же мультиселлы, новый — все цены = справочной (Mana Potion 3 000); `check_layout.py` — 113 файлов, 0 проблем.
  **НЕ ПРОВЕРЕНО**: `RulesKeepTest.ps1` / `SetupFilesTest.ps1` (нет PowerShell в облаке; счёт S17 поднят до 8 ключей life.ini), покупки на Рынке (нужна БД), игра.
- **Проверка (владелец):** ветка `fix/supply-0512` от свежего `dev` → `setup\09_build_bots.bat` (шаг 10 запускается сам; в `setup\logs\10_server_rules.log` — новые
  `BotProfessionFee2 / 3`, `BotCraftFeePercent`) → сервер на 2–3 ч. В java0: «AiBot: X bought … xN at P in the GM shop.» / «… on the Market.» вместо бесплатных; в debug.log ботов — `goes to town (…осталось N (~M мин))`,
  `[supplies X h, Y adena/h, income Z/h]`, `SUPPLY DECISION`. В игре: ГМ-шоп — страницы Shots/Arrows, Ore/Potions, цены шмота вдвое выше; некры с 44 покупают Cursed Bone и
  бьют Death Spike; бот в пати при нехватке просит в пати, потом «сбегаю в город». Метрика: походов «за зарядами» в час на бота ≤ 1, нет ботов с 0 зарядов дольше 10 мин при деньгах.

### Core 06.12 — расход за часы боя, реагенты (500 / дорогое 3–20), рес по брони, без Blessed на осаду (квиз 06.12) [~] компилируется, харнессы зелёные, в игре не проверено
**Повод.** Вопросы владельца по Core 05.12: как считают расход другие классы (вода дорогая — 300 не надо); кости впервые и при падении расхода; Blessed на осаду;
группа толпой ресает одного. Ответы квиза — «Журнал решений» 06.12.
- [~] **Часы боя** (`AiSupply.Meter.tick`, `AiBot` каждые 3 с; окно читает `AiBot.supplyWindow` раз в минуту — и для ботов в пати, раньше счётчик в пати не работал):
  считается время боя (`Player#isInCombat` или бой `AiCombat`) и паузы между мобами до 2 мин; пауза длиннее (квест, город, дорога, АФК, застрял) выбрасывается целиком.
  Окно — 30 мин боя (раньше — 30 мин по часам, с городом и квестами). Предмета не было на начало окна — окно о нём молчит (был баг: расход 0 → больше не покупал);
  кончился за окно — расход «не меньше» (берётся большее из старого и замера).
- [~] **Оценка до замера** (`AiSupply.skillUse`, `summonUse`, `AiSocial.summons`): баф — не чаще своего отката (Salvation 2 воды в час, а не 12; Soul of the Phoenix 1;
  Chant of Victory 120 руды, а не 240); призыв (слуга некра из трупа, массовые кубики) — 2 раза в час (было: как атака, 135–2 340 в час).
- [~] **Запас** (`AiSupply.stock`): Spirit Ore, Soul Ore, Energy Stone, Cursed Bone — не меньше 500, у богатого до 1 500 (500 × часы запаса / 4), если доля сумки
  позволяет; до первого замера — только это (оценка ситуативных умений не в счёт: паладин купил бы 1 800 Soul Ore вслепую); после — большее из этого и расход × часы.
  Дорогое (от 5 000 за штуку: святая вода, Phoenix Blood, Summoning Crystal, кристаллы B / A / S) — по замеру 3–20 штук (часы запаса от дохода), до замера — 3;
  своим походом не ходит — только заодно (поход ради 20 000-й воды для Cleanse не окупается). Числа: паладин до замера — 500 Soul Ore, поход ниже 75; Кардинал — 3 воды,
  при замере 2 в час — 4 (бедный) … 20 (богатый); Гладиатор — 500 Energy Stone, при замере 180 в час и 4 ч — 750.
- [~] **Blessed на осаду** — убрано (`AiRevive.siegeScrolls` и вызов в `AiSiege` удалены): только обычные 20–25 подготовкой.
- [~] **Воскрешение — бронь на тело** (`AiRevive.resTick`, `rank`, `book`, `bookedByOther`, `release`, `seen`, `beingRaised`, `betterNear`): тело, на которое кто-то
  кастует рес (живой игрок тоже — `getLastSkillCast` с эффектом RESURRECTION, цель — тело, или Mass Resurrection рядом), или забронированное другим, — не трогается;
  первые 4 с бот уступает лучшему свободному союзнику-боту рядом (умение раньше свитка, хил раньше, ближний раньше); бронь — время каста + 3 с (свиток — 6 с, путь к
  телу со свитком — 8 с, продлевается); бот, который ушёл в бой, снимает свои брони сразу; несколько тел — каждый берёт свободное; Mass Resurrection (CORPSE_CLAN) —
  если поднимет 2+ свободных тела клана, бронирует все (раньше боты Mass Resurrection не кастовали).
- [~] **Файлы**: `AiSupply` разделён по лимиту строк — пати, клан и Рынок вынесены в `AiSupplyShare` (логика; `askShare`, `spareOf`, `partyInDanger`, `buyOnMarket`).
- Проверка в облаке: модуль (107 файлов) + GameServer.jar сборки 05.12 — javac 0 ошибок; `SupplyTest` — ALL OK, 93 (P6 часы боя: пауза 1,5 мин в счёт, 40 мин — нет,
  окно по 30 мин боя, пустое окно, «кончился — не меньше», лут; P9 оценки; P10 запасы; P11 бронь); `Core2711fTest` — 18; `CraftLabTest` — 66.
  **НЕ ПРОВЕРЕНО**: игра (бронь ресов, Mass Resurrection, часы боя по живым ботам).
- **Проверка (владелец):** в debug.log бота — строка счётчика `fighting N h`, окна раз в ~30 мин боя; некр / гладиатор / паладин — 500 реагента после первого похода;
  Кардинал — 3 воды; бой с несколькими смертями: каждое тело ресает один (в логе событий «воскрешает» — по одному на тело), Mass Resurrection у Бишопа при 2+ телах клана.

### Core 06.12b — фиксы ревью перед PR (квиз 06.12b: все четыре — до PR) [~] компилируется, харнессы зелёные, в игре не проверено
**Повод.** Ревью всего диффа Core 05.12 + 06.12 перед PR (роль invariant-reviewer, 8 находок, блокеров нет); владелец выбрал исправить до PR четыре группы. ADR-0030.
- [~] **Осада — деньги казны** (`AiSiegeWar.buyForSiege` → новая перегрузка `AiSocial.buyFromNpc(player, itemId, count, unitPrice, npc, clan, fromClan)`): было — казна
  клана сжигалась (`AiClanCore.transferOut`) раньше списания доли сумки, без проверки ячейки и веса; сбой — казна потеряна, предмета нет (или стак падал под ноги). Стало —
  все проверки до движения денег (ячейка `AiBag.roomFor`, вес, адена сумки, адена казны), сначала платит сумка, потом казна; казна отказала — доля сумки возвращается
  (`addAdena`, REFUND); любой отказ — ветка «сколько оплатит доля сумки» (как в javadoc `buyForSiege`). Прямых `reduceAdena` / `addItem` / `transferOut` в `buyForSiege` нет.
- [~] **Просьба расходников в пати / клане** (`AiSupplyShare.askShare`, `donorOrder`, `HAND_OVER_RANGE` = 150 = дальность `AiSocial.giveItem`): было — донор с наибольшим
  излишком среди всей пати и клана без учёта расстояния, передача дальше 150 не шла, бот молча уходил в город. Стало — только боты в пределах 150, по убыванию излишка
  (равный — ближний, затем порядок списка); отказ передачи — следующий; никто — фраза в чат пати / клана, как раньше.
- [~] **ГМ-шоп — пустая ячейка** (`kb\tools\gen_gmshop.py`, `page`): нечётная последняя кнопка («Jewels» на 50100-1, «Crystals D-S» на 50100) — своя таблица из одной
  ячейки вместо `<td>&nbsp;</td>` (правило 4б.1); таблица сетки только при парах. Перегенерировано из `kb\source\datapack.zip`: 51 мультиселл — без изменений, 4 страницы
  `html\merchant\50100*.htm`. `check_layout.py` пустую ячейку не ловит — задача ниже.
- [~] **Текст**: «Проверенные API» — `EffectType.SUMMON*` (Core 06.12) и вызовы 06.12b; javadoc `AiGoals.forceTrip` / `dropTrip`; `setup\10_server_rules.ps1` —
  комментарий `$rulesWas` и строка лога «цены Core 05.12».
- Проверка: модуль (107 файлов) — javac 0 ошибок (JDK 27 локально, `--release 27 --enable-preview`, против `server\libs\*`); `SupplyTest` — ALL OK, 103 (+P12: донор рядом,
  порядок, порог, пусто); `Core2711fTest` 18, `CraftLabTest` 66; `RulesKeepTest.ps1` 147, `SetupFilesTest.ps1` 206 (впервые прогнаны на ПК — было НЕ ПРОВЕРЕНО);
  `check_layout.py` 114 файлов / 217 проверок / 0. **НЕ ПРОВЕРЕНО**: `askShare` целиком (нужны живые Player — проверен только `donorOrder`), покупка на осаду, игра.
- **Не исправлено (замечания ревью — задачи):**
  - [ ] `setup\10_server_rules.ps1` `$rulesWas['BotCraftFeePercent'] = @('25')`: значение владельца 25, выставленное шагом 16, неотличимо от прежнего значения проекта и
    перезаписывается на 100 сборкой 09 → 10, хотя шапка шага 16 обещает «steps 09 / 10 do not touch these values» (то же для `BotProfessionFee2 / 3` = 100000 / 5000000).
    Общее ограничение ADR-0011; квиз: уточнить обещание шага 16 или помечать запись шага 16.
  - [ ] `RulesKeepTest.ps1`: переход `$rulesWas` для трёх ключей life.ini (старое значение проекта → новое; значение владельца — остаётся) не проверяется — только счёт 8.
  - [ ] `check_layout.py` не ловит ячейку `<td>&nbsp;</td>` (правило 4б.1) — добавить проверку.
  - [ ] `AiRevive.PREP_BUY` (статическая карта): бот вышел / сменил дело посреди подготовки — старый список покупок остаётся и продолжится при следующем `prep` без пересчёта.
  - [ ] `AiSupply.price`: цена 0 в KB считается отсутствием (запасное — supplies или 1); по правилу «ноль законен» — явная проверка на отсутствие.
  - [ ] `AiSupplyShare.askShare`: донор из клана вне пати говорит в чат PARTY, если просящий в пати (было и до 06.12b).
  - [ ] Файлы модуля > 800 строк растут (AiTrip 2224, AiGroup 1871, AiSocial ~2355, AiSiegeWar ~4450, AiBot 2775, AiLife 915) — долг деления.
  - [ ] `AiSocial.buyFromNpc` (обе перегрузки): результат `player.addItem` не проверяется — вернёт `null`, деньги (и казны) уже списаны. Старый шаблон, в том же тике
    после проверок маловероятно (ревью 06.12b, догадка).
  - [ ] `AiSupplyShare.askShare`: результат `AiSocial.giveAdena` не проверяется — оплата сорвалась, а донор уже отдал предмет, говорит «с тебя X» и лог пишет «за X адены»
    (ревью 06.12b, догадка).

### Core 06.12c — Разлом закрыт для ботов (временно), бижа по средствам, цепочка ресурсов до базовых, черновик таблицы шмота по классам (квиз 06.12, 2 раунда) [~] компилируется, харнессы зелёные, в игре не проверено
**Повод.** Владелец 06.12: боты бегают по Разлому между мирами случайно; нет цели бижи (ТТ / Majestic не крафтят, будто ждут эпик). Подписчики: бот 45 ур. с Хомой Acumen через
2 мин купил посох с Mana Up; боты не крафтят ресурсы (кости → CBP, VoP), только WTB готового. Ответы квиза — «Журнал решений» 06.12. Ветка `fix/rift-jewels-resources-0612`.
- [~] **Разлом — ВРЕМЕННО не входят и выходят** (каждое место помечено `TEMPORARY (owner quiz 06.12)`; снять при реализации Разлома — «Следующая сессия»):
  - `AiSignsRules` (логика): короб Разлома и зала ожидания (`dimensional_rift.sql`, тип 0, комнаты 1 и 0) — `inRift`, `inRiftHall`; Rift Post 31488–31493 — `riftPost`;
    NPC Разлома 31488–31507 (с Dimensional Gate Keeper) — `riftNpc`; команды входа — `riftEntry`: `npc_<id>_EnterRift` у Rift Post, `Script OracleTeleport` с
    `Dimensional` / `5.htm` / `zigurratDimensional` (жрецы городов и зиккураты), `Script Q00635_IntoTheDimensionalRift teleport`; любой регистр, `bypass` / `-h`.
  - Не входят: `AiAct.choose` не нажимает кнопку входа ни у какого NPC (ответ «не выбрал …: в Разлом боты пока не ходят (временно)», строка debug `RIFT refused`);
    `AiTools` TALK_NPC не ведёт к NPC Разлома (ответ модели «выбери другое дело»). `AiAct.lastChoice` — последняя нажатая кнопка (для строки `RIFT FOUND`).
  - Выходят: `AiSignsDungeon.riftTick` (вызов из `AiBot` до `AiCursed.tick`): в комнате — Scroll of Escape, если тихо, иначе `/unstuck` (не чаще раза в 30 с);
    в зале — к ближайшему Rift Post (≤ 4 500), клик (ожидание окна `AiSigns.windowStep`), кнопка «I want to go back to my world.»; 3 неудачи подряд — к середине зала
    и снова. Строки debug `RIFT`: `FOUND inside … last choice …`, `ROOM …`, `HALL SPOT …`, `left the rift after N s`.
  - Харнесс `tools\rift_test\RiftTest.java` — короб и зал по краям, команды входа и не-входа (как их режет `AiAct.choose`), id NPC: ALL OK, 99.
- [~] **Черновик таблицы шмота по классам** `kb\tools\class_gear_guide.txt` (руками; код пока не читает — следующая задача): 17 семей, все 89 классов, грейды D–S —
  оружие + СА, сеты, щиты, бижа одной таблицей, эпики — «мечта»; у каждой строки `goal` (цель грейда) и `ok` (годится, пока нет цели), метки g / d / m (гайд / датапак /
  моё предложение) и 15 вопросов владельцу внизу файла. Факты (d): СА Acumen — каст ×1.15 (skill 3047), Mana Up — MP ×1.3, «M. Atk.» = Magic Power — +153..167 плоско
  при расходе MP ×1.15; в ядре плоская добавка идёт после INT² × уровень² (`FuncMAtkMod`, порядок 1) и бафов (`mul`, порядок 20) — `add` порядок 30
  (`StatFunction`); мастерства классов из `kb\skill_learn.json` (дуалы — только Gladiator / Duelist и BD / SpD; Sword Singer — меч + щит; гномы — дробящее и копья).
  Гайды из сети (19 запросов и страниц): pmfun (маги, бишоп, паладин, PK, Warlord), l2-servera (Bounty Hunter по уровням), Goha (Hawkeye), l2vika, l2.cl (СА копий).
  Проверка имён — скрипт (вне проекта): 688 имён и СА сверены с `gear.json` / `armor_sets.json` / `special_abilities.json`, проблем 0; порча 6 из 6 поймана.
  **Ждёт**: ответов владельца на ?1–?15 в файле.
- [~] **Бижа — «грейд по средствам»** (`AiCraft`):
  - шея, уши и пальцы входят в цель крафта наравне с бронёй и оружием (`JEWELS`, `candidatesAt`): худшее место слота ниже грейда бижи — кандидаты плана роли;
  - пара ушей и пара пальцев: второе место тоже в плане (`places`);
  - грейд бижи — `jewelTarget(s, bot, income)`: от грейда уровня вниз до B берётся первый, чей набор стоит ≤ адена + банк + `MEANS_HOURS` (10) ч дохода
    (`AiSupply.Rates.income`; неизвестен — 0); ничего не по карману — B, ниже B — 0 (вещи продаёт ГМ-шоп);
  - цена набора — `jewelSetCost`: каждое место ниже грейда — своя бижа плана из сумки или склада, иначе самый дешёвый рецепт через цепочку Грента + комиссия бота;
  - эпик (`AiGearGift.EPIC`, 8 шт.) — не цель крафта (`jewelsOf`), а мечта: `AiBrain.rawScore` + `EPIC_BONUS` (200 000 000) — выше любой бижи своего грейда,
    ниже ступени грейда (10⁹) и `PLAN_SET_BONUS_2` (3 × 10⁸); носится, покупается на Рынке по средствам;
  - S-бижа: Sealed Tateossian → Кузнец Маммоны (`AiSignsTrade.LIST_UNSEAL_JEWEL_S` = мультиселл 311262505: 6724 / 6725 / 6726 → 858 / 889 / 920 за Ancient Adena);
  - журнал целей: грейд бижи — пятое поле `LAST`, его смена пишется как смена грейда («B, weapon A, jewels A»).
- [~] **Цепочка ресурсов до базовых** — новый `AiCraftChain` (логика, ядро не вызывает):
  - `expand(need, holdings, level)`: сначала запасы (сумка + склад), остальное через рецепты Грента (NPC 50110) до листьев — нет рецепта или продаёт магазин;
    глубина ≤ `MAX_DEPTH` (4 — как в KB); полупродукт со своим источником (зона, квест, Рынок) остаётся листом, если его дерево требует вещь без источника;
  - цель `AiCraft.wish`: `missing` — листья цели (было — прямые ингредиенты), `make` — полупродукты цели и всего плана, `plan` — сколько план (цель, остальные
    части сета, оружие, бижа) берёт из запасов; `blockers` — только листья без источника на уровне бота;
  - сырьё «под план»: `AiMarket.surplusOf` — излишек по счёту (`AiCraftChain.surplus`: запасы − `Wish.plan`); на Рынок и в чужие BUY-заказы идёт только он;
    бартер (`AiBazaarBot.canPay`, правка приёмки) сырьё плана не отдаёт;
  - переработка в походе: `warehouseOutStep` — `AiCraftChain.make(wish.make, …)`: все полупродукты плана, цели — первыми; не больше `MAX_CRAFTS` (80) за поход;
    комиссии ≤ `AiCraftChain.tripBudget` — ¼ сумки + банка (правка приёмки; было ¼ сумки; банк — фонд шмота, сверх сумки комиссии снимаются с него);
    со склада берётся чистая нехватка — сделанное ранним крафтом похода не берётся;
  - `planTrip`: 5+ крафтов — только текст причины похода;
  - готовность цели — `AiCraftChain.readyCost`: листья продаёт торговец, остальное в запасах или делает Грент. Правка приёмки: вся цепочка цели должна делаться
    за один поход — ≤ `MAX_CRAFTS` крафтов (`crafts`) и комиссии ≤ `tripBudget`; длиннее — Грент доделывает её в обычных походах. Иначе бот с листьями на длинную
    цепочку ходил бы в поход на каждой проверке (раз в 90 с);
  - замер (скрипт по `gear.json`, от пустых запасов): у рецептов B в среднем 631 крафт Грента (максимум 2 574 — Bow of Peril), A — 2 048, S — 2 987 (максимум 8 529);
    154 из 160 рецептов B и все A / S длиннее одного похода. Вещь с нуля собирается за много походов;
  - CRAFT_BUY (правка приёмки) учитывает крафты похода (`AiCraftChain.afterCrafts`): цель с полупродуктами крафтится в том же походе, а не во втором;
    проверка денег и снятие с банка считают и комиссии крафтов похода, стоящих раньше цели;
  - Рынок: полупродукт плана покупается готовым, только если он не дороже цепочки (`AiBazaarBot.worth` = `min(value, unitCost / 1.6)`);
    WTB в торговый чат — не больше 5 листьев, дорогие первыми (`AiTrip.wtb`);
  - `source`, `unitValue`, `names`, `readyCost`, `resourceRecipe` перенесены из `AiCraft` / `AiBrain` в `AiCraftChain`, а `resourceCrafts` и `makeOnce` удалены.
- [~] Харнесс `tools\craft_chain_test\CraftChainTest.java` (пакет модуля; KB — `data\aibots\kb`, мультиселлы Маммоны — `data\multisell`, запуск из `server\game`), блоки C1–C14:
  - цепочки Грента (глубина, циклы, порядок, листья) и что держать / крафтить;
  - `unitCost`; блокеры — только листья; полупродукт со своим источником;
  - `jewelTarget`, кандидаты по ролям и грейдам без эпиков, пары ушей / пальцев, `Wish.make / plan`, излишек по счёту, эпик против Tateossian, S-бижа у Маммоны;
  - `afterCrafts` (C13), `crafts` / `tripBudget` / `readyCost` за один поход (C14).
- Проверка (06.12, ПК, HEAD 4b41bf1 + правки): модуль — 108 файлов, javac 0 ошибок (JDK 27, против `server\libs\*`); `RiftTest` — ALL OK, 99; `CraftChainTest` — ALL OK, 100;
  `CraftLabTest` — ALL OK, 66; `SupplyTest` — ALL OK, 103; `Core2711fTest` — ALL OK, 18. Копия KB на сервере = `kb\` (35 файлов байт в байт).
  **Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.**
- **Проверка (владелец):**
  - Разлом: в debug.log ботов, бывавших в Разломе, — `RIFT FOUND` и через минуты `left the rift`; новых входов нет (`RIFT refused` у жрецов / Rift Post,
    если бот туда шёл); ни одного бота подолгу в зале или комнатах Разлома;
  - бижа: у ботов 52+ в строках `CRAFT` есть цели шеи, ушей, пальцев; у 61+ грейд бижи по деньгам — в строке грейда «jewels A» / «jewels B», когда он не равен
    грейду брони; эпик целью не бывает;
  - цепочка: `WAREHOUSE_OUT: crafts planned […]` с полупродуктами Грента (Coarse Bone Powder, Compound Braid, Varnish of Purity…); после
    `CRAFT_BUY: … takes the materials out` в том же походе — «has everything for … - crafts it»; один бот не ходит в Гиран раз за разом за одной целью;
  - Рынок (Alt+B): стопок базовых ресурсов от ботов меньше, чем до правки; строки WTB — не больше 5 предметов.
- Хвосты приёмки (задачи):
  - [ ] `MAX_CRAFTS` (80 за поход) — параметр проекта, не менялся: цепочка вещи B с нуля — около 8 обычных походов, A — около 26. Поднять лимит или ввести отдельный
    поход «переработка у Грента» — квиз владельца по итогам прогона (сколько крафтов за поход, как часто Гиран);
  - [ ] `AiBrain.planTrip` считает цель через `wishlist(s)` без бота — без липкой цели и дохода (грейд бижи только по адене + банку). Число крафтов в тексте причины
    может расходиться с целью бота; на решение «идти / не идти» не влияет;
  - [ ] `AiCraft.jewelTarget(s, bot, income)`: параметр `bot` не используется;
  - [ ] `AiCraftChain.afterCrafts` не бросает шанс успеха: гир из `pickCrafts` с шансом < 100 % может не выйти — тогда запасы после похода меньше расчётных;
  - [ ] правило `readyCost` «комиссии > `tripBudget`» харнессом отдельно не поймано: у Great Sword плата за цель (1 300 000) больше трети комиссий цепочки
    (296 160), и раньше срабатывает общая проверка денег;
  - [ ] вес выноса материалов со склада на 80 крафтов не проверялся (перегруз сумки);
  - [ ] файлы > 800 строк выросли: `AiCraft` 1159, `AiTrip` 2317, `AiBazaarBot` ~1670 — долг деления (`AiBrain` уменьшился до 1618).

### Core 07.12 — фиксы по прогону 06–07.12: дедлок региона (H18), NPE меча (H16a), банки HP, поездка к продавцу, обмен 10–30 %, «спорные» тупики (квиз 07.12, 3 захода) [~] компилируется, харнессы зелёные, в игре не проверено

Повод — разбор прогона коллеги 06.12 19:41 → 07.12 08:22 (`dev` `4b41bf1`, 200 ботов; рабочих 5,4 ч из 12,7 — в 01:03 дедлок ядра) и NPE `CursedWeapon` у владельца.
Решение — `docs\adr\ADR-0032-run-0712-fixes.md`, устройство — ARCHITECTURE 18zzd. Ветка `fix/run-0712` поверх `fix/rift-jewels-resources-0612` (PR #16).

- [~] **H18** — `WorldRegion#setActive`: `switchAI` из пула, вне замка региона (по очереди на `_visibleObjects`, состояние `_active` на момент выполнения). Сухое
  наложение на исходник ядра и компиляция — ГОТОВО; ночь без строк `DeadlockWatcher` в java0 — за коллегой.
- [~] **`RestartOnDeadlock = True`** (шаг 10, `Server.ini`). **Не проверено:** сработает ли рестарт, если заперты мониторы регионов (отсчёт выкидывает игроков через
  `removeVisibleObject`); H18 убирает сам этот дедлок.
- [~] **H16a** — `CursedWeapon#activate`: вспышка на параметре `player`; шаг 09 вынимает старый H16. Сухое наложение на чистое дерево и на дерево с H16 — одинаковый результат.
- [~] **Банки HP** — одна линия (`AiSupply.HP_POTIONS`, `count`), замена `hpStandIn` / `AiTrip.standIns`. Найдено по ходу: счётчик расхода обнулял линию HP, когда бот пил
  не банку уровня (линия пропадала насовсем) — исправлено.
- [~] **Поездка к продавцу** — `AiTrip.travelForSupplies` (один полёт на поездку, `sellerTown`, `flightItems`), пауза 2 ч за некупленным (`Meter.unsold`, `pauseIds`),
  Рынок по эталонной цене. **Не проверено без игры:** сам полёт на живых спавнах. Известное ограничение: город ГМ-шопа — один (`AiSocial.townsWith` берёт один спавн NPC).
- [~] **Реагенты только при скилле** (вопрос владельца) — так и было: `AiSocial.reagents` идёт по `player.getAllSkills()` (AiSocial.java:1757–1779), пет — `AiPet.stock`. Код не менялся.
- [~] **Обмен** — `AiSupplyShare`: 10–30 % запаса донора случайно, пауза 30 мин (`mayGive`, `mayAsk`, `noteShare`).
- [~] **Спорные** — `AiWorldHealth` (дедлок JVM / ≥ 20 % и ≥ 10 ботов застыли за 5 мин / выключение), `AiDisputed` (`route_disputed.json`), `AiLearned.confirmTrap /
  confirmProblem / removeTrap`, редактор карты: вкладка и слой «Спорные», «Удалить ловушку». **Не проверено:** страница в браузере; сколько ботов дают `FROZEN` за 5 мин в
  здоровом мире (порог не калиброван — ложное срабатывание уводит записи в спорные, не теряет).
- [~] **Релогин при выключении** — `AiBotManager.coreStopping()` (рефлексия `Shutdown._shutdownMode`) + shutdown hook; `AiBot` не перелогинивает.
- [~] **NPE `AiBuffs.shop`** (отладочная строка), **`MaxFiles = 40`** (`AiDebugLog.DEFAULT_CONFIG`; существующий `debug.ini` со старым 10 — шаг 10).
- [ ] **Мусор ночи 07.12 у коллеги** — скриптом не чистится (решение владельца): ложные ловушки — «Удалить ловушку» в редакторе либо удалить `learned_routes.json` /
  `route_problems.json` до запуска.
- [ ] **Баланс** (3-я профа 50 млн: +34 тыс. за 5,4 ч у копящих; у 23 из 86 ботов расходники ≥ 50 % дохода) — отложено владельцем до чистого прогона, отдельный квиз.

Проверка без игры (07.12, `b169a1b` + дерево ветки): модуль `javac` JDK 27 против `server\libs\*` — 110 файлов, 0 ошибок; `SupplyTest` ALL OK, 147; `TripSellerTest` ALL OK, 19; `WorldHealthTest` ALL OK, 74; без регрессий — `Core2711fTest` 18, `BagRoomTest` 78, `CraftChainTest` 100, `ConflictTest` 38, `PressTest` 28, `FeudTest` 86, `SignsWindowTest` 70, `PartyProfTest` 20; крючки — сухое наложение блока шага 09 на исходники ядра (чистое дерево и дерево с H16: результат одинаков; H18 — одна строка; повтор ничего не меняет) и компиляция `CursedWeapon.java` + `WorldRegion.java` — 0 ошибок; разбор PowerShell шагов 09 и 10 — 0 ошибок; `RulesKeepTest` ALL OK, 147; `SetupFilesTest` ALL OK, 206; `node --check map.js` — код 0; `check_layout.py` — 117 файлов, 217 проверок, 0 проблем.
Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.

### Core 07.12b — жалобы игроков: мана мистиков, рейты пати и петов, петля SoE в городе, квест 344, цены профессий, суммонеры (квиз 07.12, 3 захода) [~] компилируется, харнессы зелёные, в игре не проверено

Повод — шесть жалоб игроков (владелец 07.12). Разведка: код ядра и модуля, логи 03–05.12 (`debug.9 … debug.log` — 2,3 млн строк, `java1.log`). Решение —
`docs\adr\ADR-0033-players-report-0712.md`, устройство — ARCHITECTURE 18zze. Ветка `fix/players-0712` поверх `fix/run-0712` (та — поверх PR #16): вливать после них.

- [ ] **Социальный агр мобов** — не менялся (решение владельца). Причина по коду: клич сокланам в 300 от побитого и только при прямой видимости до атакующего
  (`AttackableAI.java:2520-2584`); настройки нет, нужен крючок.
- [~] **Мистики не бьют с руки** — `AiMana` (новый, логика); шлюзы `AiHunt.syncHand` (действие автоплея) и `AiBot.attack`. Садятся при MP ≤ 15 % или когда не хватает
  на скилл, встают на случайных 50–70 %; не садятся, пока есть моб, с которым обязаны драться (`mustFight`); иначе банка (≤ 3 за бой) → рука. Сидящий больше не встаёт
  из-за моба на бойце — боец тянет мобов к сидящему (`AiPull`). Банки маны — линия `AiSupply` у мистиков; Recharge — `AiCombat.recharge` (охота и РБ).
- [~] **Рейты** — шаг 10: `RatePartyXp / RatePartySp / PetXpRate = 1` (было 25 / 25 / 10 поверх `RateXp` 25 — пати ×625, пет ×250); шаг 16 спрашивает итоговые рейты.
- [~] **Петля SoE / unstuck в городе** — `AiHunt.townReplan`: мирная зона = город, один свиток на перепланирование. Лог 04.12: 685 повторов (Дион 334, Аден 200).
- [~] **Квест 344** закрыт ботам временно (`NOT_FOR_BOTS`); в плане 240 квестов.
- [~] **Профессии** — 250 000 / 500 000 000 игрокам, 250 000 / 25 000 000 ботам.
- [~] **Суммонеры** — `AiPetBuffs` (новый, тело): основной саммон — боец (с 79 — King / Magnus / Spectral Lord), баффер (Queen / Seraphim) вызывается только наложить
  баф; бафы 4699 / 4700 / 4702 / 4703 — 2 часа, продаются через `AiBuffs`; заряды и набор бафов саммону — по типу.

Найдено по ходу и не сделано (задачи — в «Следующая сессия»): сторож «8 минут без опыта» — 1 052 перепланирования за 4,5 ч (бот 43 ур. на зоне мобов 30–34); красный
бот Beldar — 155 unstuck подряд «drowning» при отмыве кармы у воды; закрытие квеста «застряли трое» живёт только в памяти и не проверяется при возобновлении
отложенного квеста; дороги от Gilmore (Dragon Valley) в графе нет; `NO WAY` у Hardin's Academy (98155, 105946 → 96828, 109744); `_meta.quests` в `kb\quest_plan.json`
говорит 243 при 240 квестах (модуль поле не читает).

Проверка без игры (07.12, дерево поверх `1fc59d5`): модуль `javac` JDK 27 против `server\libs\*` — 112 файлов, 0 ошибок; `ManaRestTest` ALL OK, 82; `PetBuffsTest`
ALL OK, 106; `RatesTest` ALL OK, 60; без регрессий — `Core2711fTest` 19, `SupplyTest` 147, `PressTest` 28, `FeudTest` 86, `SignsWindowTest` 70, `PartyProfTest` 20,
`ConflictTest` 38, `BagRoomTest` 78, `CraftChainTest` 100, `TripSellerTest` 19, `PvpKarmaTest` 43; `RulesKeepTest` ALL OK, 147; `SetupFilesTest` ALL OK, 206; разбор
шагов 10 и 16 — 0 ошибок; `check_layout.py` — 0 проблем. Ревью инвариантов: 13 находок, поведенческие исправлены (мистик низкого уровня без маны на скилл; «сесть
нужно, но нельзя»; счётчик банок; смена саммона в бою и после смерти; шаг 16 при основном рейте 0). Шаги 10 и 16 настоящим запуском не проверялись.
Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.

### Core 08.12 — шмот по классам (таблица владельца, сеты целиком, альтернативы, выбор нейронки) и агр-скиллы по игрокам (квиз 08.12, 2 захода) [~] компилируется, харнессы зелёные, в игре не проверено

Решение — `docs\adr\ADR-0034-class-gear-aggro.md`, устройство — ARCHITECTURE 18zzf. Ветка `feature/gear-aggro-0812` от `dev` `942e08b`.

- [~] **Таблица → KB**: `kb\tools\class_gear_table.txt` (источник) → `kb_class_gear_table.py` + `kb_class_gear.py` → новые ключи `kb\class_gear.json`: `sets` (51),
  `piece_type` (69), `class_plan` (31 класс, `pre` для 1-й профы и «до профы»), `jewels_common`, `epic_order`. Не распознано 6 строк (`_meta.table_problems`,
  по броне — 0): 4 СА-версии без предмета в датапаке (Sprite's Staff — M. Atk. / Mana Up, Staff of Evil Spirits — M. Atk., Cursed Staff — Blessed Body) и 2 пометки
  «у дуалов СА нет»; правки владельца 08.12: Journeyman's Staff = предмет 176 (в датапаке — Apprentice's Staff), Blue Coral Ring, без «Leather Gloves», «Нюк-атрибут» = Prominence / Hydro Blast / Hurricane / Stone / Solar Flare / Shadow Flare / Aura Flare, Dark Legion's Edge — Rsk. Focus.
- [~] **Выбор бота** — `AiOutfit.pick`: сохранённый → чем владеет → жребий (30 % × (0,5 + любопытство), веса вдвое); «нежелательно» и недобываемое — никогда;
  хранение `career`, ключ `outfit.<ГРЕЙД>`. На 1 000 ботов: альтернатива у 30,2 % по броне и 29,6 % по оружию.
- [~] **Сеты целиком** — `AiOutfitFit.target / changes / upgrade`, `AiSocial.equipBest`; покупки — `AiBrain.slotOpen` (поездка, крафт, склад, клан, Рынок).
- [~] **Чужой тип** — вещь из `piece_type` не своего типа: оценка 0, надетая снимается. Тип — по выбранному варианту грейда (`Profile.armorFor`).
- [~] **Нейронка** — `AiOutfitAsk` (вопрос OUTFIT через `AiLlm.requestDecision`, очередь в `AiLife.decide`), строки `OUTFIT asked the model`, `OUTFIT DECISION`.
- [~] **СА / LS / бижа / эпик / подарок / Маммон** — `AiCraft.chooseSa`, `AiEnchant` (скилл из списка LS не перекатывается), `AiBrain.rawScore`, `AiGearGift`, `AiSignsTrade`.
- [~] **Агр** — оверлей `AggroRule` + `GetAgro` / `TargetMe` / `TargetMeProbability` (ставит шаг 10, раздел 3; крючка ядра нет).
- [ ] **Активные LS в бою** (Empower, Wild Magic, Spell Clarity…) — бот их не применяет; отдельная задача.

Проверка без игры (08.12): компиляция модуля — 0 ошибок; `tools\aggro_test\run.ps1` — ALL OK, 47; `python tools\class_gear_table_test\check.py` — ALL OK, 9097;
`tools\outfit_test\run.ps1` — OutfitFitTest 61, OutfitPickTest 77, OutfitWireTest 56, OutfitAskTest 25, ScoreDump 130 464 (профили без выбора: HEAD = дерево);
регрессии 18 из 18 (CraftLabTest 66, CraftChainTest 100, SupplyTest 147, BagRoomTest 78, BagEnchantTest 58, ManaRestTest 82, PetBuffsTest 106, FeudTest 86 и др.);
`RulesKeepTest` 147; `check_layout.py` 217 проверок, 0 проблем. Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.

### Слой правил для Claude Code (клон, синхронизация; квизы 05.12; ADR-0029) [~]

Владелец копии 05.12: «подготовь клон наших правил работы в слое так чтобы коллега смог их применить себе на связке вскод+ты», «нужен ещё будет
механизм синхронизации правил». Решения — «Журнал решений» 05.12, ADR-0029. Ветка `feature/return-to-older-branch` (квиз 05.12: один PR в `dev` вместе с возвратом); вливание — решение автора.

- [~] `setup\litany\` — сборка слоя владельца копии его генератором (в репо генератора нет): правила, охранник и хук старта, 6 ролей, скилл
  закрытия сессии, литания с ADR-0001 / 0005 слоя, реестр со снимком грабель, памятка `README.md`; `MANIFEST.json` формата 1 (хэш без учёта
  концов строк, `{{PROJECT_ROOT}}` вместо корня, `kind` rules / state / doc). Руками не правится, кроме `proposals\`.
- [~] Шаг `setup\24_litany` (`.bat` / `.ps1`, откат `24_litany_undo.bat`): сверка сборки, Python 3.10+ (не заглушка Store), отказ на дереве
  владельца копии; план → применение: новое ставится, непоправленное заменяется, правленое сливается `git merge-file` (база —
  `.claude\litany-base\`), конфликт — ничего не ставится, файл с пометками в `backup\litany\merge_<время>\`; чужой файл — только с `-Force`
  (бэкап); карта модулей, блок в `.git\info\exclude`, самотест охранника и чеки слоя; `.claude\litany-install.json` — для хука и отката.
  `-Propose` — правки автора в `setup\litany\proposals\` (`files\`, `PROPOSAL.json`, `changes.diff`). Харнесс
  `tools\setup_test\LitanyStepTest.ps1` (23 случая на временных git-репо) — числа в `docs\CHANGELOG.md` 05.12. В git worktree шаг
  `info/exclude` не пишет (файл общий); удалённый автором файл — правка (новая сборка его не меняла — остаётся удалённым).
- [~] Сигнал синхронизации — хук старта (без сети, по хэшам): у автора «newer build» / «you edited N», у владельца копии «layer source
  file(s) changed» / «proposals from the author».
- [~] 10.12 — 10 находок ревью Claude автора закрыты (квиз 10.12, «Журнал решений»; ADR-0029, «Дополнение 2026-12-10»): плейсхолдер
  корня — только в `.md` (в `.py` / `.json` отказ генератора и шага); охранник — отказ при сбое проверки, `"onFailure": "block"` у его хука
  (Claude Code v2.1.295+); `.claude\litany-install.json` проверяется целиком до любого действия; откат не ходит по ссылкам и убирает только
  опустевшие им папки; `changes.diff` без внешнего diff; `-Propose` ищет секреты и по тексту; stdin дочерних процессов закрыт; в сборке
  только `.md` / `.py` / `.json` строгим UTF-8; свой `settings.json` — совет перенести в `settings.local.json`; отслеживаемые git файлы
  слоя — предупреждение. Числа харнессов — `docs\CHANGELOG.md` 10.12.
- [~] 10.12 — инструкция по установке (квиз 10.12, пятый заход — «Журнал решений»; ADR-0046): шаг 24 сам зовёт шаг 27, когда `python` — не
  Python 3.10+ (нет, заглушка Store, старый, не запускается), затем PATH своего процесса — как у нового окна (не пишет), строка «закрыть все
  окна VS Code»; без `setup\27_python.ps1` рядом — прежние отказы. Шаг 27 — после всех отказов, которым Python не нужен (сборка, состояние,
  план, ссылки), перед проверкой занятых файлов и первой записью (ревью инвариантов 10.12). Памятка: где смотреть версию расширения, Python шагом 27, перезапуск,
  три строки неполадок, откат Python, ссылка на гайд; номер пункта Python — прежний (3). Гайд `docs\layer_guide.html` → `.pdf` (7 разделов,
  4 схемы). `LitanyStepTest` ALL OK, 281; `SetupFilesTest` ALL OK, 570.
- [~] 11.12 — установка и синхронизация без ручного запуска (квиз 11.12 — «Журнал решений»; ADR-0029, дополнение 11.12): `CLAUDE.md`
  раздел 7 — слоя нет, Claude предлагает его и запускает шаг 24 по «да»; правила клона — «newer build» → обновление по «да», конфликт —
  стоп; скилл закрытия клона — «you edited N» → `-Propose` и `proposals\` в коммит. Шаг 24 и хук старта не менялись. Проверка у автора:
  новая сессия без слоя — вопрос о слое (с Python, если его нет); «да» — `SETUP 24 FINISHED`; после правки правила «закрой сессию» —
  в предложенном коммите `setup\litany\proposals\`.
- [ ] **Проверка (автор):** VS Code + расширение Claude Code **2.1.295 или новее** (версия — панель расширений, гайд `docs\layer_guide.pdf`,
  шаг 2); Python заранее не ставить: на машине без Python 3.10+ шаг 24 поставит его шагом 27 — это заодно проверка нового пути (в логе
  `running step 27`, затем `… after step 27: close every VS Code window …` — закрыть все окна VS Code); свежий `dev` (до вливания — ветка `feature/return-to-older-branch`); `setup\24_litany.bat` →
  `SETUP 24 FINISHED` в `setup\logs\24_litany.log`; новая сессия Claude Code из корня — две строки `[litany]`; первое задание — «Пробный
  запуск» из `docs\litany\TEAM.md`. Затем — по желанию: правка правила → строка «you edited 1» → `setup\24_litany.bat -Propose` → PR.

### Python для шага 12 — шаг 27 (2026-12-10, квиз 10.12, ADR-0044) [~]

Повод — тестер: `12_l2db_import.bat` без Python сразу падал, мастер шаг 12 не показывал. Решения — «Журнал решений» 10.12; устройство —
ARCHITECTURE 2 (`setup\27_python*`) и 10b.

- [~] `setup\27_python.ps1` / `.bat` / `_undo.bat` + `27_python_find.ps1`: Python 3.15.3 (закреплённые версия, размер, SHA-256) для пользователя
  Windows, `PrependPath=1`, без py launcher; запись `setup\logs\27_python_state.json` до запуска установщика; отказы — чужой 3.15, 3.0–3.9 без
  `-BesideOld`, Windows старше 10 / 32 бита, нет сети, не тот файл; откат — только своё. Харнесс `tools\setup_test\PythonStepTest.ps1` —
  ALL OK, 172 (поддельные установщик и `python.exe`, 20 мутантов: 11 первых + 9 по ревью инвариантов).
- [~] Шаг 12: поиск через `27_python_find.ps1`, нет Python — шаг 27 (без пайпа вывода: иначе шаг 12 ждал бы потомков установщика) и
  повторный поиск; Python по полному пути (пробел и кириллица профиля); после копии json на сервер — строка записи сборки
  (`Update-L2BuildRecordFile`; не во время сборки 09, сохранение — только если запись не менялась с чтения). `SetupFilesTest` — ALL OK, 560; после слияния с PR #22 — 570.
- [x] Ревью инвариантов 10.12: 7 находок — 5 исправлены (отпечаток `python.exe`, сбой до лога, гонка с 09, зависание на канале вывода, доверие
  полям записи), 1 — число в `CLAUDE.md`, 1 — в «Компромиссе» ADR-0044.
- [~] Мастер: кнопка «справка квестов l2db.ru» в шаге «Боты» (число квестов, строка о Python; вопрос перед установкой Python) — числа
  `UpdateWizardTest` в `docs\CHANGELOG.md` 10.12.
- [ ] **Проверка (владелец / тестер, ПК без Python):** мастер → «Боты» → кнопка l2db → вопрос → `setup\logs\27_python.log` (`SETUP 27 FINISHED`,
  код установщика), `setup\logs\27_python_install.log`; в новом окне `python --version` → 3.15.3; шаг 12 доходит до `SETUP 12 FINISHED`; шаг
  «Боты» остаётся «готово»; затем `setup\27_python_undo.bat` → `SETUP 27 UNDO FINISHED`, Python 3.15 нет в «Приложениях», остатки PATH — по логу.
  Не проверено без настоящего установщика: коды выхода, PATH, PEP 514 / Uninstall, повторный запуск поверх частичной установки.

### Мастер: шаг 9 «Голос и спутники» (2026-12-10, квиз 10.12, ADR-0045) [~]

Повод — PR #22 коллеги (ADR-0036…0039): движки голоса, помощник и страница «ИИ и спутники» ставились и открывались только руками из
`setup\` и корня. Решения — «Журнал решений» 10.12 («голос и спутники … в мастер», пп. 1–6); устройство — ARCHITECTURE 2
(`setup\00_wizard_voice.ps1`), ADR-0045.

- [~] `setup\00_wizard_voice.ps1`: состояние (7 файлов движков, как у `start_voice.bat`; `*.part`; замок помощника `voice\tmp\helper.lock`;
  `whisper-server` / `piper` по имени; `MapPort` из `server\game\data\aibots\life.ini` по правилу `AiLife`; проба порта — только при запущенном
  сервере) и шаг 9: «Готово» — движки на месте, иначе «Можно запускать». Кнопки: «Поставить движки голоса» (вопрос, ~640 МБ) / «Докачать»
  (без вопроса) / «Запустить голосового помощника» / «Страница «ИИ и спутники»» / «Гайд спутников (PDF)» / «Убрать движки голоса» (вопрос;
  не при запущенном помощнике и работающих движках). Новый вид кнопки `open` — не ждёт шагов, только `http://127.0.0.1` и `.pdf` / `.html`.
- [~] Проба замка шагов `Test-L2StepLock` (мастер, 09, 12, 23): в Windows PowerShell 5.1 после ~57 вызовов в одном процессе занятый замок
  читался свободным — общий `catch` с разворотом обёртки; 200 + 200 вызовов на каждой из четырёх копий, старый текст ловится.
- [~] Харнессы: `UpdateWizardTest` — ALL OK, 473 (было 412); `SetupFilesTest` — 570; `UpdateTest` — 319; `PythonStepTest` — 172.
  Ревью инвариантов 10.12 — 9 находок: `CHANGELOG`, `MapPort` по правилу сервера, строка статуса при сбое `open`, цифра в STATUS —
  исправлены; три гонки и слепота отката шага 25 к процессам администратора — в «Компромиссе» ADR-0045; порог 700 строк — долг слоя 31.
- [ ] **Найдено по ходу (квиз — когда дойдём):** тот же приём «типизированный `catch` вокруг `New-Object` / вызова .NET» — в
  `setup\19_find_mariadb.ps1` (`Get-L2StampOf` / `Get-L2ProcessStamp`, зовутся в цикле: при промахе — «процесс жив» вместо «нет», очистка
  `setup\tmp` пропустит каталог — сторона безопасная), `23_update.ps1` `Get-L2BusyJars` и `09_build_record.ps1` `Save-L2BuildRecordIfSame`
  (по одному вызову за процесс — на деле не затронуты).
- [ ] **Проверка (владелец, окно мастера и игра):** (1) шаг «9. Голос и спутники» — «Можно запускать», кнопки «Поставить движки голоса» и
  «Гайд спутников (PDF)»; «Гайд» открывает PDF; (2) «Поставить» → вопрос → окно шага 25 → `SETUP 25 FINISHED` в `setup\logs\25_voice.log`;
  шаг — «Готово», кнопки «Запустить голосового помощника» и «Убрать движки голоса»; (3) запущен сервер → «Проверить» → кнопка «Страница «ИИ и
  спутники»» открывает `http://127.0.0.1:8787/ai.html`; (4) «Запустить» → UAC «Да» → окно помощника; через ~10 с «Проверить» — строка
  «помощник запущен», нет кнопок «Запустить» и «Убрать» (замок помощника с правами администратора виден окну без прав); (5) закрыть
  помощника → «Убрать» → вопрос → `SETUP 25 UNDO FINISHED`; (6) окно мастера открыто давно (60+ нажатий «Проверить») и идёт шаг 09 или
  23 — кнопки шагов ждут его.

## Макетник панелей (2026-12-09, ADR-0035, ARCHITECTURE 18zzg)

Квиз 09.12: (1) где живёт — **локально, сохраняет в проект** (`tools\panel_editor`, `start.bat`, `127.0.0.1:8790`); (2) страницы Alt+B —
**образцы по коду** с условными данными (запись страниц с живого сервера не делалась).

- [~] `tools\panel_editor`: сервер, редактор, 80 образцов Alt+B и окон модуля, 193 страницы `//admin` и Shift+клик, доска игрока датапака.
  Прогон в безголовом Edge — 17 проверок, 0 упало; ссылки образцов — 1 352, 0 битых. В браузере владельцем не проверено.
- Как пользоваться: владелец правит страницы, жмёт «Сохранить» и пишет «смотри макет»; агент читает `tools\panel_editor\work\summary.txt`,
  затем нужные страницы в `panels.json` и картинки `work\refs\`. Переделка панели в коде по макету — отдельная задача с квизом.
- [ ] Найдено исполнителями при съёме образцов, **не сверено и не исправлено**: страница сумки `AiPanel` на широкой доске ≈ 14 000 знаков
  при `MAX_HTML` 12 000 (третий ряд сумки и Prev / Next могут обрезаться); пустые `<td>` в `AiClanBoard` (200, 298) и `AiSiegeDebug` (723),
  `<a action>` в `AiSiegeDebug` (866) — против CLAUDE.md 4б; подписи `AiRouteDebug` — кириллицей.

## Спутник игрока Claude (2026-12-09, квиз владельца, ветка `feature/companion`)

Пожелание владельца 09.12: личный спутник — бот по имени Claude, который ждёт в Гиране, приходит по зову, сопровождает, выполняет
поручения и учится; позже — разговор голосом, страница настроек ИИ в браузере, облачная модель, «силы ГМа». Работает на локальной 4B.

**Этапы (порядок утверждён квизом 09.12):** 1 — спутник в Гиране (в конце — PDF-гайд по взаимодействию, дополняется после каждого
этапа); 2 — память планов (та же просьба второй раз без модели, журнал «не умею», подсказка после неудачи); 3 — страница настроек ИИ
в браузере (вкладка редактора 8787; остановка / запуск сервера — за API лаунчера Ф3, согласовать с коллегой); 4 — голос (скачивания —
по отдельному «да»); 5 — облачная модель и кодовые фразы для остальных ботов; 6 — «силы ГМа».

**Квиз 09.12, раунд 1 (общий):**
1. Уровень спутника **подтягивается к уровню игрока** (исключение из правила «без выдач» — только для неё). Шмот не выдаётся: она
   **просит у игрока вещи своего грейда** либо добывает сама, когда отпущена.
2. Два состояния. **Служит** — после слов «Валар Моргулис» (отвечает «Валар Дохаэрис»). **Свободна** — после «Живи долго и процветай»
   или «иди по своим делам»: живёт как рядовой бот, без единого отличия.
3. Модель — **только локальная 4B** (этапы 1–4). Облако — этап 5; правило уже сейчас: облако только на службе, в разговоре с игроком и
   в его поручении; разговоры ботов между собой — всегда локально. Те же две фразы на этапе 5 переводят на облако и обратно любого бота.
4. **«Жди» = стоять на месте до новой команды** (а не возвращаться в Гиран).
5. «Силы ГМа» — **отдельным этапом, только по включению**: «Каин — единственный истинный Бог» включает, «Всё во власти Эйнхазад»
   выключает; то же — переключателем в браузере.
6. В конце — **PDF-гайд** по взаимодействию со спутником.

**Квиз 09.12, раунд 2 (этап 1):**
1. До первой кодовой фразы она **стоит в Гиране на службе и ждёт**.
2. Дорога на зов: в пределах **1–2 тыс. шагов — идёт сама**; дальше, либо игрок в недоступном месте, либо она застряла — **телепорт
   в точку вне видимости игрока** (за укрытием), из которой до игрока есть проходимый путь, и оттуда добегает сама. Продумать
   помещения и закрытые места: точка, из которой к игроку не подойти, не годится.
3. Класс по умолчанию — **эльфийка, ветка Temple Knight**. Смена профессии и расы по просьбе — позже, через «силы ГМа» (этап 6).
4. Профессии при подтягивании уровня — **сразу и бесплатно** (часть того же исключения).
5. **NPC-баффер 50008**: если стоит поблизости — она умеет им пользоваться, чтобы набафаться.

**Квиз 09.12, раунд 3 (после записки архитектора):**
1. Нет точки «скрыта от игрока и с проходом к нему» (чистое поле) — **появиться как можно дальше**, пусть и на виду, и добежать.
2. Хозяин вышел из игры — она **возвращается на площадь Гирана и ждёт** на службе.
3. Хозяин вошёл в игру — она **пишет ему в личку и ждёт зова**, с места не сходит.

**Решение по устройству (записка архитектора 09.12, триггеры 3 и 4):** три новых файла — `AiCompanion` (логика: кто она, служит ли,
фразы, состояние), `AiCompanionCall` (логика: приход на зов), `AiCompanionBody` (тело: создание, уровень, NPC-баффер); примитивы в
существующих телах — `AiBot.jumpTo`, `AiMove.groundZ`, `AiTacticsPos.sees` по координатам, бесплатная профессия в `AiReflex`; все
отличия на службе — за одним признаком `AiCompanion.serving`; состояние — `data\aibots\companion.json` с `"format": 1`; аккаунт —
обычный аккаунт бота, вайп обходит её пятью фильтрами по имени; крючков ядра нет.

**Допущения Claude (сказаны владельцу 09.12, возражений не было):** голое «иди» со службы не отпускает (отпускают «свободна», «иди
по своим делам», «занимайся своими делами», кодовая фраза); вайп и ростер её не удаляют и не считают; имя Claude закрыто для обычных
ботов; служит одному игроку за раз; уровень равняется на игрока всё время, пока он в сети (уточнение при реализации: иначе она бежит к
игроку 1-м уровнем), вниз не опускается; фразы
принимаются русскими буквами (для голоса), транслитом и по-английски — клиент NA не показывает кириллицу; на службе её не уводят
дела рядовых ботов (кланы, осады, РБ, группы, вражда, рынок, походы за расходниками, Семь Печатей, проклятое оружие).

**Этап 1 — сделано 09.12, в игре не проверено** (ADR-0036, ARCHITECTURE 18zzh, `docs\CHANGELOG.md`; гайд — `docs\companion_guide.pdf`):
- [~] персонаж `Claude` создаётся при старте ботов на площади Гирана (`AiBotManager.ensureCompanion` → `AiCompanionBody.ensure`); вайп, удаление, имя, подарки;
- [~] состояния «служит / свободна» и кодовые фразы (`AiCompanion.phrase / onChat / onOrder`), файл `data\aibots\companion.json`;
- [~] приход на зов: пешком до 2 000, прыжок в скрытую точку с дорогой, запреты, ограничитель (`AiCompanionCall`, `AiBot.jumpTo`);
- [~] «жди» без таймера и на месте, ответ мобам в STAY, «за мной» с догоном, хозяин вышел / вошёл;
- [~] уровень вслед за хозяином и бесплатные профессии (`AiCompanionBody.levelTo`, `AiReflex.grantProfession`), просьба о шмоте, подарок трейдом надевается;
- [~] NPC-баффер 50008 по просьбе и раз в 55 мин; пати хозяина; команды только от хозяина;
- [~] ограждения: её тик на службе и 20 файлов, где другие боты выбирают напарника.
Проверено без игры: сборка модуля, `tools\companion_test` (ALL OK, 230), регресс 15 харнессов, ревью инвариантов (14 находок, 13 исправлено).
Уточнения при реализации: фраза службы рядом (до 2 000) = зов, издалека = ждать в Гиране; хозяин не в сети — другой живой игрок может её позвать и
стать хозяином; неудачный приход — ждёт там, где остановилась; «жди» посреди пути = стоять здесь; зона без призыва (замок, клан-холл) — только пешком;
призвание персонажа — Temple Knight (роль TANK берётся из таблицы 2-х профессий). Известные ограничения — в ADR-0036 и CHANGELOG.

**Пожелание владельца 09.12, вечер (после этапа 1; «так пока не интересно, она ничего не умеет толком делать» — делать остальные этапы всерьёз):**
1. **Голос по-русски**: говорить с ней в микрофон и слышать ответ.
2. **«Силы рассказчика»**: не только права ГМа, а возможность менять мир по ходу игры — «буквально почти что угодно»; мир должен реагировать.
   Образец — ИИ-моды к одиночным ролевым играм, где к любому NPC можно подойти, он станет спутником или сделает в мире то, что ему сказали.
3. **Облако кодовой фразой**: «Посмотри какие прекрасные облака» — перейти на облачную модель из настроек; «Спустись с небес на землю» — вернуться
   на локальную.
4. Силы включаются прежними фразами: «Каин — единственный истинный Бог» / «Всё во власти Эйнхазад» (квиз 09.12, раунд 1).
**Квиз 09.12, вечер (два раунда) — ответы владельца:**
1. **Силы** — «почти всё, кроме вреда»: предметы и адена, уровень, класс и раса, телепорт кого угодно, призыв мобов и NPC, бафы / хил / воскрешение,
   анонсы, приказы другим ботам, реплики NPC, события. Никогда: бан / кик / тюрьма, удаление персонажей и ботов, вайп, остановка сервера.
2. **Подтверждение** — только перед опасным (убить всех рядом, убрать NPC, сменить расу, забрать вещи): ждёт «да». Остальное — сразу.
3. **Реакция мира** — свидетели и слухи: свидетели — только боты в радиусе 300 от неё; слух распускает только свидетель; упоминать нечасто.
   Призванные NPC тоже говорят через модель, если к ним обратиться, и выполняют команды.
4. **Спутники** — «<ник>, Валар Моргулис»: спутником становится любой бот. Сверх того Claude по просьбе игрока может «убедить» монстра, NPC или
   другого бота идти с ними, выполнять команды, разговаривать; игрок и сам «активирует» и возвращает обратно любого NPC, моба, босса — **только
   при включённом режиме** «Каин — единственный истинный Бог». Выключение режима владелец назвал словами «На всё воля Эйнхазад» (раунд 1 утром —
   «Всё во власти Эйнхазад»): код принимает оба варианта, как и оба порядка слов во включающей фразе.
5. **Движки голоса** — взять копией с диска в `voice\` (вне git), без отсылок к источнику и без секретов внутри; для тех, кто ставит сборку с
   GitHub, — шаг установки, который всё ставит сам.
6. **Кнопка разговора** — зажатое колёсико мыши в окне игры (меняется в настройках).
7. **Озвучка** — только спутники (Claude, боты на службе, «оживлённые» NPC и мобы).
8. **Уровень других ботов-спутников** — свой: подъём уровня и бесплатные профессии остаются исключением только для Claude. У мобов и NPC нет
   профессий, шмота, расходников — код спутника не должен этого от них ждать (не падать).
9. **Облако** — прямые HTTP-запросы средствами JDK, без сторонних библиотек (сборка сервера не меняется). Модель по умолчанию — Claude Haiku 5.5;
   для сложной задачи, с которой быстрая модель не справилась, спутница **спрашивает подтверждение** на переход к Claude Opus 5.5 и после
   выполнения возвращается на быструю сама. OpenAI-совместимые облака (владелец назвал Groq) — тот же клиент, второй вид; список моделей
   берётся у самого сервиса, а не из кода. «Старейшины»: вопрос «а что говорят старейшины про …» — реплика-заминка, поиск в сети (`AiWeb`),
   пересказ в роли как слух.
Решения агента без вопроса (меняются настройкой): облако — общий переключатель для разговора спутников с хозяином и его поручений, разговоры
ботов между собой остаются на локальной модели; вид облака — Anthropic или OpenAI-совместимый, ключ вводится на странице настроек и лежит вне
папки проекта; спутников-ботов одновременно — до 3, не считая Claude.

**Этап 2 — сделано 09.12, в игре не проверено** (ADR-0037, ARCHITECTURE 18zzi, `docs\CHANGELOG.md`; гайд — `docs\companion_guide.pdf`, 16 разделов).
Прежние этапы 3–6 плана (страница, голос, облако, силы) сделаны одной работой по слову владельца «давай остальные пункты плана сделаем»:
- [~] **голос**: помощник `start_voice.bat` (`src\voice`, кнопка — колёсико мыши, микрофон в память, локальное распознавание на порту 8791, озвучка спутников),
  сервер голоса `AiVoice` (`/api/voice/say | heard | hint`), установка движков `setup\25_voice.bat` (+ откат) в `voice\` вне git;
- [~] **кодовые фразы режимов** (`AiCompanionWords`): силы — «Каин — единственный истинный Бог» / «На всё воля Эйнхазад», «Всё во власти Эйнхазад»; облако —
  «Посмотри, какие прекрасные облака» / «Спустись с небес на землю»; сильная модель — «позови старшую» / «хватит старшей»; отдельное «не» отменяет;
- [~] **облачная модель** (`AiCloud*`, 5 файлов): виды `anthropic` и `openai`, по умолчанию `claude-haiku-5-5`, сильная `claude-opus-5-5` после «да»; лимиты
  токенов и $, учёт `cloud_usage.json`, ключ под DPAPI вне проекта; в облако идёт только реплика хозяина служащему спутнику;
- [~] **силы рассказчика** (`AiPowers*`, 4 файла; `kb\powers.json`, 30 сил): предметы, адена, уровень, опыт, класс, пол, карма, дворянин, герой, лечение,
  воскрешение, баф по классу, телепорт, призыв / отзыв / убрать NPC, убить / убить вокруг, анонс, надпись на экране, небо, землетрясение, события, «позови на
  службу» / «отпусти» / «прикажи» / «скажи голосом NPC», команда ГМа напрямую; опасное — после «да»; журнал `log\aibots\powers.log`;
- [~] **спутники-боты**: «<ник>, Валар Моргулис» — до 3 сверх Claude, свой уровень; `companion.json` формат 2 (перенос с формата 1);
- [~] **«оживлённые»** NPC / мобы / рейд-боссы (`AiPuppet*`, 3 файла): «Валар Моргулис» с целью в режиме сил; за мной / стой / бей / ко мне / скажи / свободен;
  разговор через локальную модель; до 3 на хозяина, 1 рейд-босс;
- [~] **свидетели и слухи** (`AiWitness`), **«старейшины»** (`AiWeb.elders`), **страница «ИИ и спутники»** `http://127.0.0.1:8787/ai.html` (`AiConsole`,
  `web\ai.*`: облако, режимы, спутники, голос, 30 ключей `life.ini`); «охоться здесь» на службе.
Отклонения от квиза и допущения агента (сказать владельцу, ADR-0037 разделы 11.1–11.15): эпик-боссы — нельзя; пределы 3 / 3 / 1; режим сил гаснет при
перезапуске; рядовой бот-спутник отпускается при выходе хозяина; сужения по ревью (команды `gm`, «убей» без выгоды, приказ без сил, кого не бьёт «оживлённый»).
Проверено без игры (09.12, рабочее дерево поверх `a2d8eb1`): сборка модуля JDK 27 — 136 файлов, 0 ошибок; шаг 09 — `BUILD SUCCESSFUL`, `SETUP 09 FINISHED`
(в `server\` — jar, `kb\powers.json`, `map\ai.*`); харнессы этапа 2 — `companion_test` ALL OK 397, `cloud_test` 220, `powers_test` 507, `voice_test` 106 + 107,
`console_test` 221, `puppet_test` 235, `witness_test` 104, `wiring_test` 85; регресс — `conflict` 38, `feud` 86, `press` 28, `pvp_karma` 43, `party_prof` 20,
`signs` 70, `bag` 78, `effect_watch` 28, `names` 77, `supply` 147, `trip_seller` 19, `mana_rest` 82, `pet_buffs` 106, `craft_chain` 100, `world_health` 74,
`outfit` (61 / 77 / 56 / 25, оценки равны HEAD), `aggro` 47; `SetupFilesTest.ps1` 216; `check_layout.py` — 143 файла, 217 проверок, 0 проблем. Ревью инвариантов:
блокеров нет, 6 важных и 8 мелких находок исправлены, принятые риски — ADR-0037 п. 11.15. Не оценено (харнессы туда не ходят): настоящие облака, веб-поиск
«старейшин», микрофон и звук, ключ в настоящем хранилище, `setup\25_voice` (скачивание — за владельцем).

**Задачи, найденные по ходу этапа 2:**
- [ ] **Проверка в игре** — список в «Следующая сессия».
- [~] **Контрольные суммы шага 25** (10.12, ADR-0042): архивы whisper и piper скачаны, их SHA-256 закреплены в `$Downloads` шага 25, `whisper-server.exe` и
  `piper.exe` из них совпали с эталоном; файлы лежат в выпуске `voice-assets-1`. У игрока шаг не проверен.
- [ ] **Параметры ядра сервера на странице** (рейты, лимиты из `config\*.ini`): сейчас страница правит только 30 ключей `life.ini` модуля — квиз: какие ключи,
  кто пишет ini (сервер или шаг установки), нужен ли перезапуск.
- [ ] **Боты охотятся на «оживлённого» моба**: для автоплея ядра и `AiHunt` он остаётся `Monster` — после проверки в игре решить, исключать ли его из целей.
- [ ] **Файлы сверх лимита строк выросли** строками-делегатами: `AiLife` 1016, `AiMap` 834, `AiLlm` 2019, `AiGoals` 1745, `AiBotManager` 2867, `AiSocial` 2538 —
  деление по домену отдельной задачей (первые кандидаты: `AiLife` — шаблон ini в свой файл, `AiMap` — маршрутизатор путей).
- [ ] **Память планов** (прежний этап 2 плана: та же просьба второй раз без модели, журнал «не умею») — не делалась.
- [ ] **Облако для «оживлённых» и «старейшин»** — сейчас только локальная модель (первая версия).

**Первый запуск этапа 2 в игре — 09.12, 21:54–22:21 (владелец, персонаж Admin; логи `debug.1.log`, `java0.log`).** Работает: «Валар Моргулис» (и с опечаткой
«Valor Morgulis»), подъём Claude до 78 и профессии, «за мной», режим сил по фразе, «оживление» мобов (Road Scavenger, Guardian Basilisk, Wyrm), их ответы
через модель, озвучка (26 реплик в очереди). Найдено:
- **не прыгает на зов**: каждый раз `no jumps here (siege / Seven Signs dungeon / no summons)` — у хозяина-ГМа остался флаг ядра `isIn7sDungeon`
  (ставит только `DungeonGatekeeper`, снимают только он, точка возрождения и смена периода; ГМ-телепорт из подземелья флаг не трогает). В базу не
  заглядывали — вывод из кода и лога: запрет стоит и в Гиране, и в Долине Драконов, а при зове «к точке» (без хозяина) его нет;
- **ждёт в переулке**: зов проваливается через 20 с, она остаётся там, где остановилась (79629,148577 — западная улица Гирана; 66680,146572 — дорога
  за воротами), а после ГМ-переноса к хозяину идёт обратно на эту точку;
- **голос не слышит**: в `client\system\L2.exe` манифест `requireAdministrator`, помощник запущен без прав — `ProcessHandle.info().command()` окна игры пуст,
  `gameActive()` всегда ложь (одна строка-предупреждение в окне помощника); входящих строк `VOICE` в логе нет. Запущено два помощника сразу;
- **ответы невпопад**: модель получает транслит как есть («skol'ko adeny tebe nado?» → «Потянуло, но не в ту сторону…»);
- **«оживлённый»**: «bej mobov» с ним самим в цели → «Себя бить не стану»; «uhodi» не команда; свободные слова дают только реплику, без действия;
- силы включены в 22:10, ни одна не исполнялась (просьб о силе после включения не было), `powers.log` не создан.

**Квиз 09.12, ночь (два раунда, после первого запуска) — ответы владельца:**
1. Эпик-боссы в спутники — **воплощение босса**: по «Валар Моргулис» перед боссом или по «призови Антараса» рядом появляется двойник (тот же вид, имя,
   уровень, сила); настоящий босс остаётся в логове, его смерть, респ, добыча и скрипты не затрагиваются.
2. Нрав эпика: смотрит свысока, ругает игрока, напоминает, что того спасает только покровительство Каина; **случайно, треть приказов отказывается
   выполнять, бóльшую часть выполняет с руганью, осуждением, высокомерием или угрозами**; рабом себя не называет.
3. Случайный характер при вступлении — **всем, кроме Claude** (ботам, NPC, мобам, боссам; у бота — поверх его личности на время службы). Характеров много
   и разных: грубые и матерящиеся, весёлые, мирные и другие (слова владельца: «одни грубые, матюкливые, другие весёлые мирные и много разных»).
4. Болтовня между собой (спутники, «оживлённые», боты рядом: поговорить, поругаться, обсудить тему) — **раз в 3–6 минут**, реплика игрока важнее.
5. «Оживлённые» в бою без команды — **помогают сами**: бьют того, кто напал на хозяина, и того, кого бьёт он, своими умениями; «не лезь» / «помогай».
6. Зов не удался — **возвращается на площадь Гирана** и говорит об этом; перенесённая к хозяину ГМ-командой — остаётся с ним.
7. Голосовой помощник — **просит права администратора при каждом запуске** `start_voice.bat`.
8. Транслит игрока — **переводить в кириллицу перед моделью для всех ботов**; английские фразы не трогать.
Сверх квиза, слова владельца: «надо чтобы любая просьба была ± доступна» (у «оживлённых» модель выбирает действие, а не только реплику); в конце —
обновить PDF-гайд. Решение и раскладка — ADR-0038.

**Этап 3 — сделано 10.12, в игре не проверено** (ADR-0038, ARCHITECTURE 18zzj, `docs\CHANGELOG.md`; гайд — `docs\companion_guide.pdf`, 18 разделов).
Правки по первому запуску и квизу 09.12 (ночь); крючков ядра нет, форматы `companion.json` и `cloud_usage.json` не менялись:
- [~] **зов** (`AiCompanionCall`, `AiSignsRules.inDungeon`): запрет «подземелье Семи Печатей» = флаг ядра **и** место; провал зова у Claude — реплика и площадь
  Гирана; перенесённая к хозяину остаётся с ним; в журнале — причина запрета и чьё это место;
- [~] **голос** (`start_voice.bat`, `src\voice\VoiceDiag.java`): права администратора при каждом запуске, один экземпляр (замок), журнал `voice\logs\helper.log`
  без текста речи, строка «кнопка нажата, но активно окно …»;
- [~] **транслит → кириллица** перед моделью у всех ботов (`AiTranslit`; `TranslitToCyrillic`); код разбирает исходную строку;
- [~] **характеры** (`AiTemper`, `kb\tempers.json` — 22 нрава, мат у четырёх; `CompanionSwearing`): случайный каждому спутнику, кроме Claude; только в памяти;
- [~] **«оживлённые»** (`AiPuppetActs`, `AiPuppetChat`, `AiPuppetSkills`, `AiPuppetBrain`): свободная просьба → модель выбирает одно из 14 действий; новые слова
  («бей мобов», «охраняй», «не лезь» / «помогай», «уходи»); сам помогает хозяину в бою; умения шаблона по одной цели; настоящий `GrandBoss` — не цель;
- [~] **воплощения эпиков** (`AiPuppetEpic`, `kb\epic_doubles.json`, оверлей `EpicDoubles.xml` — 10 двойников 50200–50209): «Валар Моргулис» по эпику или сила
  `summon` с именем (английским, русским, транслитом); нрав «Древний», отказ в трети приказов (код), «свободен / уходи» — всегда; один на хозяина;
- [~] **болтовня** (`AiBanter`, `AiBanterTalk`; `BanterMinMinutes` 3, `BanterMaxMinutes` 6): раз в 3–6 мин и по просьбе; один запрос локальной модели на обмен;
  реплика хозяина обрывает;
- [~] **страница**: колонка «Нрав», блок «Болтовня», четыре ключа; **`//aibot reload`** перечитывает нравы, карту двойников и каталог сил.
Допущения агента (сказать владельцу) — ADR-0038 раздел 8, пп. 1–25; главное: массовых ударов у воплощений нет; против настоящего эпика «оживлённые» не
помогают; нрав не переживает перезапуск; «перенесли к хозяину» узнаётся по смещению; мат включён по умолчанию; просьба о болтовне ловится в любом канале.
Проверено без игры (10.12, рабочее дерево поверх `a2d8eb1`, модуль — 144 файла): шаг 09 — `BUILD SUCCESSFUL`, `SETUP 09 FINISHED` (10.12, 02:18; в `server\` — jar с
новыми классами, `kb\tempers.json`, `kb\epic_doubles.json`, оверлей `EpicDoubles.xml` — равны исходникам); новые харнессы — `translit_test` ALL OK 182, `temper_test` 1 752, `banter_test` 264,
`epic_double_test\check.py` 573 (XSD OK); дополненные — `companion_test` 499, `puppet_test` 420, `powers_test` 565, `wiring_test` 120, `console_test` 270, `voice_test`
245, `witness_test` 104, `cloud_test` 220 (с 10.12 собирает весь модуль — до того падал на сборке: `AiLife` зовёт классы, которых нет в старом jar); регресс —
`conflict` 38, `feud` 86, `press` 28, `pvp_karma` 43, `party_prof` 20, `signs` 70, `bag` 78, `effect_watch` 28, `names` 77, `rift` 99, `world_health` 74, `trip_seller`
19, `supply` 147, `mana_rest` 82, `pet_buffs` 106, `craft_chain` 100, `outfit` (оценки равны HEAD), `aggro` 47; `SetupFilesTest.ps1` 216; `RulesKeepTest.ps1` 147;
`check_layout.py` — 151 файл, 217 проверок, 0 проблем; `node --check` `ai.js`, `map.js`. Ревью инвариантов (13 инвариантов, ~30 файлов): блокеров нет; 2 важные находки
исправлены (настоящего эпика могли бить «оживлённые»; `reload` не перечитывал нравы и карту двойников), из мелких исправлены «отказ съедает уход» и две записи
«Проверенных API», остальные — в ADR-0038 пп. 22–25 и в задачах ниже. Не оценено: `tools\llm_lane_test` (нужны порты 8080 / 8081 — заняты моделями); окно прав
Windows, кнопка в окне игры, микрофон и звук, двойник в мире, болтовня в чате — только в игре.

**Задачи, найденные по ходу этапа 3:**
- [ ] **Проверка в игре** — список в «Следующая сессия».
- [ ] **Боты охотятся на «оживлённого» и на воплощение** (та же задача, что в этапе 2, плюс двойник): для автоплея ядра это `Monster`; на удар чужого бота
  «оживлённый» отвечает. После проверки в игре решить, исключать ли из целей ботов (`AiHunt`, H17).
- [ ] **`RulesKeepTest.ps1` нестабилен**: 10.12 один прогон из шести дал `FAILED 1 of 147` (остальные — ALL OK, 147); текст упавшей проверки не сохранён
  (прогон шёл одновременно с другим харнессом). Найти проверку, зависящую от времени или занятого файла; общий прогон — с полным логом.
- [ ] **Файлы у лимита и сверх лимита**: `AiCompanion` 799, `AiCompanionService` 798 (следующая правка — с деления); выросли `AiLlm` 2 108, `AiBotManager` 2 876,
  `AiLife` 1 047 — в общую задачу деления (этап 2).
- [ ] **`AiTemper.forgetOwner`** объявлен, но не вызывается (нравы забываются по `forget` при выходе со службы) — убрать либо звать при выходе хозяина.
- [ ] **Распознанная речь в `debug.log`** (`AiVoice`, строка `heard "…"` при включённом debug; этап 2): так же, как набранный чат; решить, нужна ли она там.
- [ ] **Единственность воплощения в мире** не проверяется (только один эпик на хозяина) — если игроков станет больше одного, решить, допустимы ли два Антараса.
- [ ] **Слова команд внутри обычной речи** («стоп», «come» посреди фразы «оживлённому») — ложные срабатывания не оценены, нужен прогон фраз из лога.

**Второй запуск в игре — 10.12, 02:30–02:45 (владелец; `debug.log`, `voice\logs\helper.log`).** Работает: голос (права администратора есть, 9 фраз распознано и
принято сервером), «Валар Моргулис», режим сил по фразе в торговом чате, «оживление» Guardian Basilisk с нравом и приказом «бей», мгновенные команды `ko mne`,
`stoi`, `idi za mnoi`. Найдено:
- **силы не исполняются**: «Призови Волка», «Призови 5 Валков», «Prizovi Wolf», «Сотвори мне Sword of Miracles» — код счёл строку болтовнёй (`TALK mode`: в
  `AiLlm.REQUEST` нет слов сил), модель ответила словами «Я призываю Волка»; «bej Rugar» дошла до планировщика на локальной 4B — он запросил справку
  `kb("power_killnear")`, получил мусор и плана не дал. Строки `POWER` в логе нет ни одной, `powers.log` не создан;
- **зов медленный и «сваливает»**: поиск скрытой точки — 18 и 21 с, за это время хозяин уходит (`RUN -> SEARCH (2017 away - a jump)`); перенесённая к хозяину
  ГМ-командой в 02:43:16 через секунду прыгнула на заранее выбранную точку в 2 010 от него (`JUMP -> RUN`) — зов не отменился;
- **голос уходит в личку чужому боту**: помощник всегда шлёт шёпот, получателя ищет по согласным имени — «Валар» = `vlr` = бот Valor46 (в 187 000 шагах), он
  и принял службу; фраза «Гвардиан Базилиск, Валар Моргулис» ушла ему же;
- **умения по команде**: «оживлённый» кастует сам по жребию ядра и только по одной цели; приказа «ударь умением / масухой» нет.

**Квиз 10.12, ночь (после второго запуска) — ответы владельца:**
1. Зов и «за мной», когда она дальше 2 000: **сразу телепорт рядом с хозяином** (100–200 шагов), без поиска скрытой точки; запреты (Олимпиада, осада,
   подземелье Семи Печатей) остаются.
2. Массовые умения «оживлённых», рейд-боссов и воплощений по команде («ударь масухой»): **как в игре — настоящий удар по площади, задевает всех вокруг**
   (владелец выбрал это вместо рекомендованного «только чужих мобов»; хозяин и его спутники тоже под ударом).
   **Уточнение того же дня** (архитектор сверил ядро: удар по площади от NPC бьёт игроков и ботов, а других мобов не задевает — выбранное било бы по
   хозяину, а не по мобам): владелец ответил **«только по чужим»** — цели собирает код в радиусе умения: чужие мобы и чужие боты; хозяин, его спутники,
   «оживлённые», живые игроки и настоящие эпики не задеваются; урон и эффекты считает ядро.
3. Голос: **колёсико — в общий чат**, зажатый **«+» цифровой клавиатуры — личка**. Личка без ника — **тому же, кому в прошлый раз**; такого нет — сообщение
   «чтобы шепнуть, укажите имя» (слова владельца: «сначала боту в личку надо руками написать, чтобы потом с ним говорить через +»).
4. Призыв по названию («волк», «5 волков», «кролик», «глазик», «Карик»), когда подходит несколько существ: **спросить «кого именно?»** (до трёх имён) и ждать ответа.
Сверх квиза, слова владельца: спутница должна понимать, кого призвать, по русскому названию и на слух; «бить NPC»; у рейд-босса и эпика — приказы «ударь
скиллом», «въеби скиллом», «ёбни масухой», «ударь масухой»; в конце — обновить гайд. Решение и раскладка — ADR-0039.

**Правки по второму запуску — сделано 10.12 (ADR-0039, ARCHITECTURE 18zzk; ветка `feature/companion`, не закоммичено; в игре не проверено):**
- [~] **силы по слову хозяина без модели**: `AiPowersQuick` (поле `quick` каталога, 10 сил), `AiCompanionOrders` раньше очереди модели, исполнение — тот же
  `powerStep`; корень — целое слово, начало слова только со `*`;
- [~] **имена существ**: `AiNpcNames` + `kb\npc_aliases.json` (160 записей) — по-русски, по-английски, на слух; все NPC базы знаний, и без спавна; вопрос «кого
  именно?» (60 с, до трёх имён); осадные постройки, стража замков, петы и слуги исключены;
- [~] **«бей <имя>»** спутнику-боту кодом — только по мобам и NPC;
- [~] **зов**: поиск скрытой точки убран, прыжок сразу к хозяину на 100–200, пересчёт дистанции и запреты прямо перед прыжком;
- [~] **голос**: `mode=general|whisper`, `WhisperKey` (`NumpadAdd`), память последнего адресата, отказ «Чтобы шепнуть, укажите имя», слова кодовых фраз — не имена;
- [~] **умения «оживлённых»**: приказы `SKILL` и `MASS` (только чужие; массовые умения у шести воплощений — пятая колонка таблицы двойников);
- [~] **гайд** `docs\companion_guide.html` / `.pdf` обновлён (разделы 2, 3, 5, 6, 9, 11, 12, 14, 18).
Допущения агента (сказать владельцу) — ADR-0039 раздел 5: лимитер прыжков не расходуется обычным зовом; быстрый «бей» не бьёт игроков и ботов; в личке ник
чужого бота — на любом расстоянии; радиус массового удара — от самого «оживлённого»; призванные силой и осадная стража под массовый удар не попадают.
Проверено без игры (10.12, рабочее дерево поверх `a2d8eb1`, модуль — 147 файлов; все прогоны после правок по ревью): шаг 09 — `BUILD SUCCESSFUL`, `SETUP 09
FINISHED` (10.12, 09:29; в jar 589 классов модуля; `npc_aliases.json`, `powers.json`, `epic_doubles.json`, `EpicDoubles.xml` на сервере равны исходникам); новый
`quick_test` ALL OK 236; `companion_test` 547, `voice_test` 344, `puppet_test` 556, `powers_test` 571, `wiring_test` 123, `epic_double_test\check.py` 624 (XSD OK);
`translit` 182, `temper` 1 752, `banter` 267, `console` 270, `witness` 104, `cloud` 220; регресс — `outfit` (оценки равны HEAD), `aggro` 47, `conflict` 38, `feud` 86,
`press` 28, `pvp_karma` 43, `party_prof` 20, `signs` 70, `bag` 78, `effect_watch` 28, `names` 77, `rift` 99, `world_health` 74, `trip_seller` 19, `supply` 147,
`mana_rest` 82, `pet_buffs` 106, `craft_chain` 100; `SetupFilesTest.ps1` 216; `RulesKeepTest.ps1` 147; `check_layout.py` — 154 файла, 217 проверок, 0 проблем;
`node --check` `ai.js`, `map.js`. Ревью инвариантов (11 инвариантов, 30 файлов): блокеров нет, 10 находок, 8 исправлено до сборки (ADR-0039 раздел 7). Не
оценено: `tools\llm_lane_test` (нет запускателя). «+» в клиенте, прыжок к хозяину, анимация и урон массового удара, вопрос «кого именно» в чате — только в игре.

**Задачи, найденные по ходу правок 10.12:**
- [ ] **Проверка в игре** — список в «Следующая сессия», п. 0.
- [ ] **Вопрос владельцу — Разлом между мирами и зов**: запреты зова Разлом не знают (как и на этапе 1), а прыжок «сразу рядом» приведёт спутницу к хозяину в
  комнату Разлома, хотя ботам Разлом временно закрыт (`TEMPORARY (owner quiz 06.12)`). Пускать, запретить прыжок или отказывать с причиной — квиз.
- [ ] **`voice_test` нестабилен**: сквозная проверка движков (озвучка → распознавание, «recognized text has 'привет' и 'мной'») 10.12 один раз упала и прошла при
  повторе — сделать сравнение терпимым к ошибке распознавания либо вынести в отдельный необязательный прогон.
- [ ] **Осиротевший `whisper-server.exe`** от запуска помощника 09.12 21:56 остался в памяти и держит порт 8791 (родительского окна нет) — закрыть владельцу;
  помощнику — убивать свой дочерний процесс при аварийном закрытии окна (Job Object) либо находить чужой на своём порту при старте.
- [ ] **Быстрый телепорт не склоняет ник** («телепортни Васю в Дион» — ник в винительном падеже не найдётся): искать игрока и по основе имени.
- [ ] **Право коротких команд при хозяине не в сети** (`AiCompanion.obeys`: любой живой игрок) распространяется и на быстрый «бей» — на сервере одного игрока
  неважно; при втором игроке решить квизом.
- [ ] **Двойник до взятия на службу** живёт с родным ИИ ядра и массовым умением в шаблоне (`aggroRange` 0) — посмотреть в игре, не кастует ли.
- [ ] **`tools\llm_lane_test` без запускателя** — написать `run.ps1` по образцу остальных, чтобы прогон входил в общий набор.
- [ ] **Файлы у лимита**: `AiCompanionService` 798, `VoiceHelper` 796, `AiPowers` 785 — следующая правка с деления (`AiCompanion` после переноса `mode` — 740).

**Дальше по плану (у каждого этапа свой квиз):** проверка в игре правок 10.12 и этапа 3 → память планов.

## Следующая сессия
00a. **Русский чат (шаг 26) — проверка в игре** (ADR-0043, ARCHITECTURE 18zzm, ветка `fix/26-client-ru`): клиент уже пропатчен — зайти, русская
   раскладка, писать в чат (вводится и видно); пустоты в русских окнах сервера исчезли; поле логина кириллицу не принимает — норма. Затем
   остановить сервер → `setup\09_build_bots.bat` → `start_server.bat` — боты и эхо голоса пишут кириллицей (`life.ini` `ChatTranslitToLatin = False`).
   Раздача другим людям — папка `client_ru_patch\` (5 файлов + ПРОЧТИ.txt). Отложено квизом: перевод текстов игры (.dat) — отдельная будущая задача.
00. **Фиксы 10.12 и клан-испытание — проверка в игре** (ADR-0040; ARCHITECTURE 18zzl; квиз — «Журнал решений» 10.12; код в рабочем дереве `feature/companion`,
   не закоммичено; сборка — `setup\09_build_bots` (ляжет новый крючок H19a–c), затем `start_server.bat`). Что смотреть:
   - **Мечи**: ГМ-ом дать Зарич боту 21+ (или дождаться дропа) — держателя бьют и маги, и охотники; охотники у мирной зоны кружат (не строем),
     провоцируют в общий чат раз в 30–80 с, через 5 мин называют трусом и уходят; держатель вышел — волна сразу. Подъём меча живым игроком — без вылета.
   - **Рифт**: бот, застрявший в комнате Разлома с агром, бросает бой и выходит (`RIFT FOUND` → `left the rift` в debug.log).
   - **Кач**: пати берёт зоны по старшему (медиана +2), в зоне бьют мобов не ниже своего уровня; смертность не выросла (DEATH в debug.log).
   - **Спутники**: веер за спиной 2–4 шага, без паровозика и «рывков»; идут шагом, когда хозяин идёт; на бегу допустимо отставание до ~3 с бега —
     если заметно, ускорить выдачу точки (AiCompanion.follow).
   - **Испытание**: «хочу испытание» КЛ-боту → он идёт в Аден к телепорту, «Готов?» → «да» → перенос обоих на арену Гирана, бой до смерти; победа —
     приглашение в клан; «прими в клан» офицеру при праве; строка Trial на вкладке Clans; трейд с ботом на ~250 (крючок H19); КЛ на осаде/рейде/
     Фестивале отвечает «напиши после».
   - Долг: право испытания пропадает с распадом клана (следствие «в clans.json») — если не устраивает, квиз. Если пет игрока добивает КЛ на арене,
     победа не засчитывается (убийца — саммон) — бой закроется по таймауту 5 с как «ушёл», можно повторить; заметит игрок — решить квизом.
0. **Слой правил для Claude Code (ADR-0029)** — в ветке `feature/return-to-older-branch`: проверка у автора (раздел выше, «Проверка»); его предложения
   (`setup\litany\proposals\`) разбирает владелец копии квизом. 10.12: свежий `dev` (PR #14–#21) влит в ветку, 10 находок ревью Claude автора
   закрыты; клон пересобирается из закоммиченных исходников слоя (`source_dirty: false`) перед push ветки. 10.12 (пятый заход, ADR-0046):
   шаг 24 сам зовёт шаг 27, когда нет Python 3.10+; памятка говорит, где смотреть версию расширения; гайд `docs\layer_guide.pdf` — проверка
   у автора на машине без Python и с ним (пункт [~] «10.12 — инструкция по установке» и «Проверка (автор)» в разделе «Слой правил»).
   11.12 (ADR-0029, дополнение): Claude Code в VS Code сам предлагает поставить слой (`CLAUDE.md` раздел 1, п. 0а, и раздел 7) и обновить его
   по строке старта сессии, предложения автора собирает его `/close-session` (`-Propose`) — проверка: первая сессия коллеги в VS Code после
   вливания ветки в `dev` либо чистая копия `dev` в виртуалке владельца (пункт [~] «11.12 — установка и синхронизация» в разделе «Слой правил»).
0. **Python для шага 12 — шаг 27 (ADR-0044)** — проверка на ПК без Python (раздел «Python для шага 12», «Проверка»): владелец или тестер.
0. **Мастер, шаг 9 «Голос и спутники» (ADR-0045)** — проверка в окне мастера и в игре (раздел «Мастер: шаг 9», «Проверка»): движки,
   помощник с UAC, страница, гайд, откат, долго открытое окно при идущем шаге 09 / 23. Найденное по ходу — типизированные `catch` в
   `19_find_mariadb.ps1` — квизом, когда дойдём.
0. [~] **Установка: временные файлы в `setup\tmp`, старый MySQL без utf8mb4** (сделано 04.12, доработано 05.12 по трём ревью —
   каталог на запуск, очистка только завершившихся `powershell`, тексты стопа; ADR-0027, `docs\CHANGELOG.md`; квизы — «Журнал
   решений» 04.12 и 05.12; повод — логи шага 02 тестера: TEMP коротким путём `C:\Users\C3E0~1`, единственный сервер MySQL 5.1).
   Харнессы 05.12 (тестировщик): SetupFilesTest 539, UpdateWizardTest 380, WorldTest 90, UpdateTest 319 — ALL OK; ревью — ГОТОВО.
   Ждёт владельца: шаги 02 / 02a / 05 / 19 на ПК тестера (MySQL 5.1 + MariaDB 13.1; без `set TEMP`) и обычная установка — строки
   лога: в списке у MySQL 5.1 «too old, no utf8mb4», рекомендована MariaDB; выбор MySQL номером — остановка до пароля; в
   `setup\tmp` после шага пусто. При слиянии с `fix/db-root-password` (ADR-0026) — конфликт в шаге 3 `02_database.ps1` и строка
   `CLAUDE.md` 4а.2 про `%TEMP%` (ADR-0027, «Слияние»).
0. **Порядок работ в ветке `feature/return-to-older-branch` (05.12, обновлено 11.12; ветка в `origin` и форке — последний коммит 11.12):**
   (1) владелец — проверка возврата дома (пункт «Возврат на старую ветку» ниже, «Проверка дома»; шаг 1 — последний коммит ветки на 11.12 или
   новее; перед шагом 0 — какая версия стоит дома: переход «старая версия → `dev`» со сборкой до 03.12 не проверялся; план 11.12 — чистая
   установка и обновление в виртуалке VMware со снимками «чистая система» и «стоит старая ветка», заодно время шагов на старом железе), тестер —
   шаги ADR-0027 (пункт выше); (2) после проверки — PR ветки в `dev` (перед ним — свежий `dev` в ветку, сверка своих номеров ADR и шагов
   с занятыми в `dev` — квиз 11.12, «Журнал решений»; харнессы); в PR коллега подтверждает ответы ADR-0022 (10.12) и ставит слой (Claude Code
   в VS Code предложит сам, п. 0а; ручной путь — `docs\layer_guide.pdf`); (2а) после вливания — этап 1а номеров формата отдельным
   PR (пункт «Этап 1а», первым шагом — разведка писателей `data\aibots`); (3) настройки
   сервера в мастере, первая версия (квиз 05.12, «Журнал решений»: рейты опыта и SP, адена и дроп, цены профессий; окно в мастере,
   чтение и запись — отдельным шагом `setup\NN_*`, номер 28 или дальше: 24 — слой правил, ADR-0029, 25 — голос спутников, ADR-0037, 26 — русский чат, ADR-0043, 27 — Python, ADR-0044), телепорты — второй версией. Крючок H17
   сборку 09 при переходе собранной `dev` на `main` / `stage` больше не ломает: в `dev` он стал розеткой H17a–b без имён модуля (Core 04.12c,
   PR #14); общий фикс долга #17 (шаг 09 / 23 возвращает файлы ядра с крючками к исходным) — пункт «Долг #17» ниже.
0. **Спутники, правки по второму запуску — проверка в игре** (блок «Правки по второму запуску — сделано 10.12»; ADR-0039; ARCHITECTURE 18zzk; ветка
   `feature/companion`, не закоммичено на 10.12; гайд — `docs\companion_guide.pdf`, разделы 5, 6, 9, 11, 12, 14). Порядок: шаг 09 выполнен 10.12 в 09:29
   (`SETUP 09 FINISHED`; после любой правки исходников — повторить при остановленном сервере) → закрыть старые окна голосового помощника и осиротевший
   `whisper-server.exe` (порт 8791) → запуск сервера → `start_voice.bat` (окно Windows «Да»; в первой строке окна — обе кнопки: «общий чат MouseMiddle, личка
   NumpadAdd»; в `voice\voice.ini` сам появится ключ `WhisperKey`). Облако выключено — всё ниже должно работать на локальной модели. Смотреть:
   (1) **силы по слову** (режим сил включён): «Призови волка», «призови 5 волков», `prizovi volka`, «призови кролика», «призови Карика», «сотвори мне Sword of
   Miracles», «убери призванных» — исполняются сразу; в `debug.log` строка `POWER`, в `log\aibots\powers.log` — запись; «призови глазика» → «Кого именно: Evil
   Eye, Hungry Eye или Magical Eye?» → ответ «первый» / именем / «никого»; обычная речь («вызов принят», `killer`) приказом не становится; без режима сил —
   отказ, как раньше;
   (2) **«бей»**: `bej` с мобом в цели и `bej <имя моба>` служащему боту-спутнику — бьёт сразу; с игроком или ботом в цели — как раньше, через модель;
   (3) **зов**: улететь в другой город, личка `"Claude ko mne` — появляется в 100–200 шагах за секунды; `debug.log` — `COMPANION call … CHECK -> JUMP`, `JUMP -> RUN
   (jumped to … : ring …, direct)`; перенести её к себе ГМ-командой посреди зова — остаётся рядом, прочь не прыгает; `za mnoi` и телепорт — догоняет прыжком;
   на Олимпиаде / в осаде / в подземелье Семи Печатей — причина и без прыжка;
   (4) **голос**: колёсико — фраза в ОБЩЕМ чате (не в личке), спутница отвечает; «Гвардиан Базилиск, Валар Моргулис» рядом с мобом — берёт моб, бот Valor46 не
   при чём; «+» цифровой клавиатуры с именем («Орард, как дела») — личка ему; «+» без имени — тому же; после перезапуска сервера «+» без имени — строка «Чтобы
   шепнуть, укажите имя» (в чате — транслитом, в окне помощника — как есть); **не занята ли «+» в клиенте и не печатает ли плюс в строку чата** — если мешает, сменить `WhisperKey`;
   (5) **умения «оживлённых»**: рейд-боссу или мобу-кастеру «ударь скиллом» — каст сразу (`PUPPET … SKILL … - the order of …`); «ударь масухой» среди мобов —
   анимация, урон по мобам, свои целы (`MASS … (N targets): …`); рядом одни свои — «Некого бить.»; у моба без массового — «Нет у меня удара по площади.»;
   воплощению Антараса / Баюма / Валакаса «ударь масухой» — бьёт (с третью отказов); через спутницу («прикажи ему ударить масухой») — отказ «только хозяин — сам».
   Смотреть особо: не роняет ли клиент анимация массового удара у двойника (пакеты `MagicSkillUse` / `MagicSkillLaunched` шлёт модуль); не кастует ли двойник
   массовое сам до взятия на службу; не подменяется ли голосом название существа ником бота. Открытый вопрос владельцу — Разлом между мирами (задача выше).
0. **Спутники, этап 3 — проверка в игре** (раздел «Спутник игрока Claude», «Этап 3»; ADR-0038; ветка `feature/companion`, не закоммичено на 10.12; гайд —
   `docs\companion_guide.pdf`, разделы 13, 14). Сборка — см. пункт выше (шаг 09 от 09:29 включает этап 3). В java0 при старте — нет WARNING о
   шаблонах 50200–50209. Смотреть (зов и голос — по пункту выше, устройство изменено ADR-0039):
   (1) **зов**: из Долины Драконов и из Гирана личка `"Claude ko mne` — прыгает; в `debug.log` `COMPANION call … JUMP → RUN → DONE`, нет `no jumps here`; заведомо
   недостижимое место → «Не дошла. Возвращаюсь на площадь Гирана…» и она на площади; перенести её к себе ГМ-командой — остаётся рядом, на старую точку не уходит;
   (2) **голос**: первая строка окна помощника «права администратора: есть», колёсико в окне игры → в логе сервера `VOICE`, ответ вслух; второй запуск
   `start_voice.bat` при работающем — «помощник уже запущен - этот выходит…»; `voice\logs\helper.log` — события без текста речи;
   (3) **транслит**: `skol'ko adeny tebe nado?`, `chto dumaesh pro Giran` — ответ по смыслу; в `debug.log` у модели строка кириллицей; `hello, how are you` и ники
   не переводятся; кодовые фразы транслитом работают как раньше;
   (4) **характеры**: `<ник> valar morghulis` трём разным ботам и двум мобам — на странице `ai.html` колонка «Нрав» разная; реплики взятия / «да» / «не могу» в духе
   нрава; у грубых — мат (выключатель `CompanionSwearing`); у Claude нрава нет;
   (5) **действия «оживлённого»**: `bej mobov`, `ohranyay`, `ne lez` / `pomogay`, `uhodi`; свободными словами — «иди к тому дереву», «поздоровайся с Клод», «напади на
   волка» → в `debug.log` `PUPPET … ACT <действие>`; в бою без команды вступается за хозяина (`helping …`); умения — моб-кастер кастует по одной цели; своих и
   игроков не трогает; рядом с настоящим эпиком — не нападает на него;
   (6) **болтовня**: двое спутников рядом, минуту молчать → через 3–6 мин обмен 2–4 реплик (`debug.log` — `BANTER`); «поговорите», «поругайтесь», «обсудите
   Антараса» — сразу; сказать что-нибудь посреди обмена — остаток не выдаётся; страница — блок «Болтовня»;
   (7) **воплощение**: режим сил, «призови Антараса» (и `prizovi antarasa`, и «призови Baium») → двойник рядом, на службе, первая реплика свысока; из ~10 приказов
   около трети — отказ; «свободен» — исчезает всегда; второй эпик — отказ «только одно»; настоящий босс в логове на месте, его состояние не изменилось;
   «Валар Моргулис» по настоящему эпику — приходит двойник; убить двойника — нет добычи и опыта;
   (8) **reload**: поправить реплику в `server\game\data\aibots\kb\tempers.json`, `//aibot reload` — новый спутник говорит по-новому.
   Смотреть особо: не вылетает ли клиент при появлении двойника Антараса / Валакаса (большая модель рядом с игроком); не нападают ли рядовые боты на двойника и
   «оживлённых» (задача ниже); не ловит ли болтовня «обсудите …» в клан-чате, когда она не нужна.
   Чего ждать не надо: ударов по площади у воплощений без приказа «ударь масухой»; помощи «оживлённых» против настоящего эпика; нрава, пережившего
   перезапуск сервера.
0. **Спутники, этап 2 — проверка в игре** (раздел «Спутник игрока Claude», «Этап 2»; ветка `feature/companion`, не закоммичено на 09.12; гайд игроку —
   `docs\companion_guide.pdf`, раздел «первый вечер по шагам»). Порядок: шаг 09 (выполнен 09.12 в 21:43 — `SETUP 09 FINISHED`, в `server\` новый jar,
   `kb\powers.json` и `map\ai.*`; после любой правки исходников — повторить), `setup\25_voice.bat`
   (владелец; ~640 МБ из сети, в логе пять строк `ok … sha256`), запуск сервера, игра, `start_voice.bat`. Смотреть:
   (1) **фразы режимов** в чате транслитом: `kain edinstvennyi istinnyi bog` → «Da budet tak…», `na vse volya einhasad` → «Volya Einhasad…»; в `debug.log` — `COMPANION`;
   (2) **силы**: «дай мне 1000 адены», «бафни нас», «подними меня до 40», «телепортируй нас в Аден», «призови Guard», «сделай ночь» — результат в мире и строка в
   `log\aibots\powers.log`; «убей всех мобов вокруг» → вопрос «Точно?» → «да»; «выполни команду admin_server_shutdown» → отказ; после перезапуска режим выключен;
   (3) **«оживлённые»**: моб в цели + `valar morghulis` → идёт следом, не нападает; «стой», «бей» (на другого моба), «скажи привет», «свободен» → вернулся на спавн;
   то же с городским NPC и с рейд-боссом; эпик-босс и осадный страж — отказ со строкой причины; `debug.log` — `PUPPET`; смотреть, не возвращает ли ядро мобу родной ИИ
   (строки сторожа), не нападают ли на него боты, что с ним в зоне босса;
   (4) **спутник-бот**: `<ник> valar morghulis` рядом с ботом → идёт следом, слушает «жди / за мной»; четвёртому — «У тебя уже трое спутников»; выход из игры — отпущен;
   (5) **голос**: колёсико в окне игры, «Клод, ко мне» → строка в чате и ответ вслух; в окне помощника — распознанный текст; имя бота по-русски («Орард, жди»);
   кнопка не ловится — помощник и игра запущены с разными правами;
   (6) **облако**: страница `http://127.0.0.1:8787/ai.html` — ключ, «Проверить связь», включить; `posmotri kakie prekrasnye oblaka` → «I pravda, krasivo…»; сложная
   просьба — ответ быстрее и точнее; расход на странице растёт; `spustis s nebes na zemlyu`; без ключа — «Oblaka zatyanulo: …»; `debug.log` — `CLOUD` (ключа в логах нет);
   (7) **свидетели**: сила рядом с чужими ботами (ближе 300) — реплика одного из них, позже запись в хронике; `debug.log` — `WITNESS`;
   (8) **старейшины**: «что говорят старейшины про Антараса» → заминка и пересказ (нужен `WebSearch` в `agent.ini`);
   (9) **страница**: режимы переключаются, «Отпустить» работает, правка ключа `life.ini` сохраняется (комментарии файла на месте).
   Чего ждать не надо: параметров ядра сервера на странице; облака у «оживлённых»; скиллов у «оживлённого» моба (бьёт рукой).
0. **Спутник игрока, этап 1 — проверка в игре** (раздел «Спутник игрока Claude»; ветка `feature/companion`, не закоммичено на 09.12): шаг 09 (сборка), запуск.
   В java0 при старте — строки `AiCompanionBody` (нет WARNING «is not spawned»); на площади Гирана стоит Claude 1 ур. Смотреть: (1) личка `"Claude ko mne` из
   другого города — уровень как у игрока, профессия по уровню, появляется вне видимости и добегает; в `debug.log` строки `COMPANION call … CHECK → SEARCH →
   JUMP → RUN → DONE`, «spot N/24 … hidden»; (2) `zhdi` — стоит дольше 3 минут, моб бьёт — отвечает и остаётся; `za mnoi` + гейткипер — догоняет; (3) выход
   из игры — она на площади Гирана; вход — шёпот через ~10 с, с места не сходит; (4) `valar morghulis` / `live long and prosper` / `svobodna` — ответы и смена
   состояния (`companion.json`), свободной уходит качаться; (5) трейд с вещами — надевает; просьба о шмоте не чаще раза в 30 мин; (6) `//spawn 50008` рядом,
   `bafnis` — подходит, бафы появились (`NPC … Auto Buff pressed`); (7) `//aibot wipe` — она осталась, строка `Companion Claude kept`; (8) в помещении и на
   этажах (Башня Слоновой Кости, катакомбы) — не появляется за стеной без прохода; (9) другие боты её не зовут в пати / клан / на рейд, пока служит.
   Чего ждать не надо: на службе поход за расходниками не работает («охоться здесь» с этапа 2 работает — держится до следующего приказа).
0. **Core 08.12 — проверка в игре** (раздел «Core 08.12»; ветка `feature/gear-aggro-0812`): шаг 09, шаг 10 (в логе четыре файла `handlers\skill\effects`: `AggroRule`
   new, три — replaced), перезапуск; в java0 при старте — `AiOutfit: class table - 31 classes`. Смотреть: (1) `debug.log` — `EQUIP takes off … another armor type`,
   `EQUIP set … complete - puts on N parts`, `EQUIP keeps …`; нет качелей «надел — снял» у одного бота; (2) бот в полном сете не носит одиночную вещь выше грейдом в
   слоте сета; (3) в одном классе разные сеты и оружие; Overlord / Prophet / Warcryer / Bounty Hunter в тяжёлом, Warlock / Phantom Summoner в лёгком; (4) `OUTFIT asked
   the model`, `OUTFIT DECISION … (model | code)`; (5) Aggression / Aura of Hate / Vengeance рядом с белыми и своими — их цель не меняется; флагнутый, варовец,
   соперник в дуэли — агрятся; (6) не копят ли боты части сетов без конца (сумка, строки поездок `buy …`).
0. **Core 07.12b — проверка в игре** (раздел «Core 07.12b»; ветка `fix/players-0712`): шаг 09 (сборка), шаг 10 (в логе `RatePartyXp`, `RatePartySp`, `PetXpRate` → 1,
   цены профессий, `129 buffs`), перезапуск. Смотреть: (1) маг без маны не бьёт посохом — садится, встаёт на 50–70 %; в пати боец качается рядом и тянет мобов к
   сидящему; маг 1–20 ур. не стоит без дела; (2) опыт в пати ≈ соло × бонус за размер, пет не обгоняет хозяина; `setup\16_rates.bat` — пункты «(итоговый рейт)»;
   (3) в Дионе / Адене нет серий SoE / unstuck — в `debug.log` строки `TOWN REPLAN: in …` сразу после приземления; (4) никто не берёт квест 344; (5) Class Manager —
   новые цены; (6) Warlock / Elemental Summoner 56+ ходит с бойцом, перед пати / продажей вызывает Queen / Seraphim, баф 2 часа, возвращает бойца; объявление «баф
   Королевы кошек / Серафима» в торговом чате; заряды пета по типу. Мелочь из ADR-0033 «Известные ограничения» — по итогам проверки.
0. **Сторож «8 минут без опыта»** (отложено владельцем 07.12): 1 052 перепланирования за 4,5 ч прогона 04.12; пример — Rualas 43 ур. на зоне #323 (мобы 30–34: часть
   опыта уже не даёт, `MonsterExpMaxLevelDifference` 11) после `AiCoach: weaker monsters first`. Квиз: нижняя граница уровня мобов при выборе зоны.
0. **Квесты — проработка (владелец 07.12: «потом отдельно»)**: вернуть 344 (снять `TEMPORARY (owner quiz 07.12)` в `kb_quest_plan.py`), дорога Gilmore → мобы квеста
   (редактор карты на живом сервере), закрытие «застряли трое» — проверять до поездки и при возобновлении отложенного квеста, пережить рестарт.
0. **Красный бот у воды** — Beldar: 155 unstuck подряд за 4,5 ч («KARMA … drowning in water», отмыв кармы рядом с озером у Talking Island) — квиз и фикс.
0. **Социальный агр мобов** (владелец 07.12: «оставь как есть») — если вернёмся: крючок в `AttackableAI` (клич без проверки прямой видимости, группа миньонов целиком).
0. **Core 07.12 — проверка в игре и ночной прогон** (раздел «Core 07.12»; ветка `fix/run-0712` поверх PR #16 — вливать после него): шаг 09 (в логе `[H16] … taken out`,
   `[H16a] inserted`, `[H18] inserted`), шаг 10 (`RestartOnDeadlock = True`; `MaxFiles = 40`), прогон ночь. Смотреть: java0 — нет строк `DeadlockWatcher`, нет NPE
   `CursedWeapon`, нет `AiBuffs.shop` NPE, при рестарте нет «logs in again»; поездок «за Healing Potion» — единицы, строки `buys Lesser Healing Potion instead of`,
   `could not buy … no trip of its own for it until`; обмен — нет пар «туда-обратно» за минуту; `AiWorldHealth: the world looks sick` — сколько раз и по какой причине в
   здоровую ночь (калибровка порога 20 % / 10); редактор карты — вкладка «Спорные», «Удалить ловушку». До прогона коллеге убрать мусор 07.12 (ложные ловушки / тупики).
0. **Баланс после чистого прогона (отложено владельцем 07.12)** — квиз: цена 3-й профы ботам (50 млн: копящие +34 тыс. за 5,4 ч, у 14 из 32 копилка уменьшилась) и доля
   расходников в доходе (23 из 86 ботов ≥ 50 %). Цифры снять заново — в прогоне 07.12 ~2 млн адены сгорело на петле поездок.
0. **Город ГМ-шопа для полёта за покупками** — `AiSocial.townsWith` берёт один спавн NPC: если ГМ-шоп стоит в нескольких городах, кандидат один (Core 07.12, «Не проверено»).
0. **НАПОМИНАНИЕ (владелец 06.12): Разлом между мирами — снять временный запрет, когда будем делать Разлом.** Всё, что снимать, помечено `TEMPORARY (owner quiz 06.12)`:
   `AiSignsRules` (`inRift`, `inRiftHall`, `riftPost`, `riftNpc`, `riftEntry`, константы `RIFT_*`), отказ в `AiAct.choose` и `AiAct.lastChoice`, отказ в `AiTools` (TALK_NPC),
   `AiSignsDungeon.riftTick` и его вызов в `AiBot`, харнесс `tools\rift_test`. Раздел «Core 06.12c».
0. **Шмот по классам, задача 2 (квиз 06.12): одевание по утверждённой таблице** — сначала ответы владельца на ?1–?15 в `kb\tools\class_gear_guide.txt` (раздел «Core 06.12c»),
   затем квиз по вещам вне гайда, затем генератор (таблица → `kb\class_gear.json`, проверка имён и СА как у скрипта черновика) и оценка в `AiCraft` / `AiBrain`
   (место в таблице вместо «М.Атк + СА-бонус»). Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: шмот по классам, задача 2 —
   одевание по таблице class_gear_guide.txt».
0. **Core 05.12 + 06.12 + 06.12b — проверка в игре** (разделы «Core 05.12», «Core 06.12», «Core 06.12b», «Проверка»): сборка 09, прогон 2–3 ч, java0 / debug.log; цифры — запас
   и пороги по классам, траты в час против дохода, походов «за расходниками» в час; ГМ-шоп — страницы 50100 / 50100-1 открываются без вылета. PR `fix/supply-0512` → `dev`
   открыт 06.12 (до проверки в игре; сверка вторым Claude на конфликты); вливать — после проверки.
0. **Директор ИИ: точки решений** (решение владельца 05.12: «код + точка для модели»): `AiSupply.director` — модель выбирает вариант меню у ботов рядом с игроком / в его
   пати / с кем он говорит, очередь с лимитом решений в минуту, ответ из кэша, без ожидания в тике; потом — другие точки (поход, пати, РБ). Квиз: какая модель, лимиты, кому.
0. **Квесты 3-й профессии (Saga) ботам** — пока 3-я ботам за 50 000 000 (квиз 05.12); когда боты пройдут Saga — цена как у игроков.
0. **Расходники на Рынке от ботов** (05.12: боты покупают на Рынке, но сами расходники не выставляют): излишки старого грейда вместо торговца; гномы варят заряды / стрелы
   (пожелание 26.11 «расходники — крафтом») — квиз.
0. **Core 04.12c — проверка шагами** (раздел «Core 04.12c», «Проверка»): `dev` → сборка 09 (первый H17 вынут, H17a–b) → мастер: переход на `stage` / `main` и назад —
   без FAILED; `SetupFilesTest`. Затем — PR в `dev` (ветка от свежего `dev`).
0. **Долг #17 — общий фикс (P1 у коллеги; решение владельца 05.12: «отдельной задачей»)**: шаг 09 (и 23 при переходе) перед вставкой крючков возвращает файлы ядра
   с `AIBOTS-HOOK` к чистому виду (git Mobius: `git -C L2J_Mobius checkout -- <файлы>` или сохранённые оригиналы) и вставляет крючки своей версии — тогда крючок, которого
   в версии нет, уходит, а изменённый текст заменяется. Квиз с владельцем и согласование с коллегой (шаг 23, его харнессы `UpdateTest`, `SetupFilesTest`); ADR.
0. **Core 04.12b — проверка в игре** (раздел «Core 04.12b»): сборка 09 (крючки H16, H17 в логе), подъём меча рядом с клиентом — без вылета (лучше и у того
   пользователя); группа ботов не берёт нового моба, пока на ком-то висит моб (`PRESS:` в debug.log). Вместе с проверкой Core 04.12 (пункт ниже).
0. **Core 04.12 — проверка в игре** (раздел выше): сборка 09, прогон 2–3 ч, логи debug и java0 — счёт по строкам «Проверка». Core 03.12 / 03.12b проверены прогоном
   03.12 → 04.12 (проект `claude/run_2026-12-04.md`). Затем — квиз по Семи Печатям, катакомбам (вход агро-точкой — отложен 04.12) и Кенселу (решение 03.12: после
   прогона с замером Core 02.12 — `EFFECT STRIPPED / DEBUFF` внутри подземелий).
0. **Лаунчер — где остановились 03.12 и что дальше.** Вечер 03.12: `dev` влит в `main` и `stage` (PR #5, #6 — шаг 23 и мастер
   теперь во всех трёх ветках); возврат на старую ветку (ADR-0021, пункт ниже) — отдельной веткой `feature/return-to-older-branch`
   от `dev` (`14fe21a`; владелец: «отдельной веткой от дев», коллега правит поведение ботов), в `dev` не влит; предложение ADR-0022 (10.12 — ответы владельца копии на 10 вопросов, «Журнал решений»; ждут
   подтверждения коллеги в PR ветки возврата; реализация — этапами после вливания, пункт «Этап 1а»). Уточнение правила мастера и бэклог Б3 (смена ветки в лаунчере — поглубже) — «Журнал решений» 03.12 и
   `launcher\docs\LAUNCHER_FOUNDATION_PLAN.md`. Ранее — ветка `feature/launcher` (папка `_worktrees\launcher`) = `origin/dev` (`7838ded`):
   план, И1, ЛС (ADR-0014), шаг 02 (ADR-0015) и документы ушли в `dev` прямым push (с 03.12 на `dev` только запрет удаления и
   force-push, PR не нужен; `stage` / `main` — по слову владельца). Ждёт владельца: проверка шага 02 (пункт ниже) и проверка `dev` на
   втором ПК (следующий пункт). Дальше по порядку квиза 02.12 — **Ф3, API управления Game Server** (`AiControl`, выключен по умолчанию;
   квиз + согласование с автором: новый файл модуля, ключи `life.ini`, порт в `SECURITY.md`). Записано в планы 03.12 (`launcher\docs\`):
   Ф8 — миграции схемы базы (после Ф5); Ф7 — вопрос «Вы ранее устанавливали нашу базу данных?» (открытые детали — раздел 8); бэклог
   Б2 — правки дорог от игроков (на обсуждении); И8 — установки из ZIP (первым кандидат И8.1: шаг 09 сверяет `src\aibots` со списком
   файлов выпуска). Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: лаунчер, Ф3 — API
   управления сервером (после проверки шага 02)».
0. [~] **Возврат на старую ветку: мир ботов, оверлей, формат; предупреждение о менее стабильной ветке** (сделано 03.12, ADR-0021,
   `docs\CHANGELOG.md`; четыре квиза — «Журнал решений» 03.12; случай — ПК коллеги: «Перейти: Стабильная (main)» → отказ шага 23, в `main`
   шага обновления нет). Мастер: ветка, в скачанной вершине которой нет шага 23, — без кнопки, строка «Пока без кнопок …»; переход на
   более старую версию (по скачанной вершине) — окно с выбором «мир оставить» / «вернуть память из копии ухода»; уход на менее стабильную
   ветку (`main` → `stage` / `dev`, `stage` → `dev`, неизвестная → `stage` / `dev`) — абзац-предупреждение; кнопка шага 8 «Вернуть данные
   ботов из копии» с галочкой учёта. Шаг 23: `-WorldCopy`, `-RestoreWorld <копия> [-Ledger]` (нынешний мир сначала в `backup\world_*`),
   копии без kb / map / map_cache (`.part` → целая), лишний оверлей датапака, долг сборки, `setup\world_format.txt`. Новые файлы:
   `setup\00_wizard_world.ps1`, `23_world.ps1`, `23_update_overlay.ps1`, `world_format.txt`, `tools\setup_test\WorldTest.ps1`. README —
   предупреждение у ссылки на `dev`, кнопка возврата. Харнессы (рабочее дерево поверх `14fe21a`, 03.12): `WorldTest` ALL OK 90 (новый),
   `UpdateTest` 316 (было 214), `UpdateWizardTest` 298 (было 203), `SetupFilesTest` 361, `RulesKeepTest` 147, `-SmokeTest` — 88 кнопок,
   20 окон мира (132 части); `ClientFireTest` — НЕ ОЦЕНЕНО (в рабочем дереве нет `Fire.dll`); чеки слоя чистые. Ревью: три раунда по
   шагу 23, три по мастеру; мелочи — долги слоя №13 (3) и №18. Не закоммичено. **04.12:** `dev` (Core 04.12, версия
   проекта — PR #10, #11) влит, харнессы зелёные; правка мастера «закройте и откройте» (квиз 04.12, «Журнал решений»): мастер
   запоминает отпечаток своих файлов при запуске, сменились (переход, обновление, откат) — кнопки шагов скрыты, первая строка шага —
   открыть мастер заново (и `setup\23_update_undo.bat`, если не открывается), в строке статуса — коротко; `UpdateWizardTest` — см.
   `docs\CHANGELOG.md` 04.12. **05.12:** закоммичен фикс установки ADR-0027 (`228c5ae`) и влит `dev` `7a9e29e` (PR #13, Core 04.12b:
   крючки H16, H17 и `AiBotManager.autoPlayTarget`) — без него сборка 09 после перехода `dev` → эта ветка падала бы: крючок H17 в
   ядре остаётся, метода в модуле нет (долг слоя №17). Чек-лист 03.12 «из ZIP `dev`» не годится: работы нет ни в одной ветке, ZIP-установка окна «старее» не
   покажет. **Проверка дома (владелец; квиз 04.12 — клон ветки; дома — git-копия `dev`, сделанная мастером из ZIP):**
   - *Время* ~40 мин (две пересборки делает шаг 23). Сервер выключен на всех шагах; база данных не меняется ни на одном. `<папка>` —
     папка проекта (где `setup\`).
   - **0. Подготовка.** Выключить Game и Login, закрыть мастер. Страховка: скопировать `<папка>\server\game\data\aibots` целиком ВНЕ
     папки проекта (например `D:\aibots_safe_0412`). PowerShell: `cd <папка>`, `git status --short` (пусто), `git branch --show-current`
     (`dev`). Не так — стоп, прислать вывод.
   - **1. Ветка возврата одной командой git:** `git fetch https://github.com/ViacheslavNechyporenko/L2SinglePlayer.git
     feature/return-to-older-branch`, затем `git switch -c return-test FETCH_HEAD`, `git log -1 --oneline` — тот же коммит, что
     последний у ветки на GitHub. Собирать сервер не нужно (проверки его не запускают; шаг 4 может просить сборку — норма).
   - **2.** `setup\00_wizard.bat`: в заголовке — `return-test` и коммит; шаг «8. Обновление»: «Сейчас: рабочая ветка return-test · …»,
     ветки основного репозитория, кнопки «Перейти: …» для main, stage, dev.
   - **3. (4) «более старая версия», main:** «Перейти: Стабильная (main)» → окно «Перейти с «return-test» на ветку «Стабильная (main)»?»,
     «В этой ветке нет части текущей версии (коммитов: N) — это возврат на более старую версию…», «Что делать с миром ботов?»,
     «Мир оставить как есть», строка «Копии, сделанной при уходе с этой ветки, нет…»; абзаца «менее стабильная ветка» нет. Скриншот,
     «Отмена».
   - **4. (1) «менее стабильная ветка», dev:** «Перейти: Экспериментальная (dev)» → то же окно и вторым абзацем «Внимание:
     «Экспериментальная (dev)» — менее стабильная ветка…». Скриншот; выбрать «Мир оставить как есть», подтвердить; шаг 23 скачает
     dev, скопирует мир, переключит папку и пересоберёт сервер — дождаться FINISHED в его окне.
   - **5. Мастер просит открыть его заново (правка 04.12):** в том же окне после FINISHED у шагов нет кнопок, первая строка —
     «Файлы мастера на диске сменились…», в строке статуса внизу — «Мастер устарел — закройте и откройте его заново.». Скриншот,
     закрыть окно.
   - **6. (2) копия мира и записи перехода:** самая новая `<папка>\backup\update_<дата_время>\`: в `aibots_data` нет `kb`, `map`,
     `map_cache`, размер меньше `server\game\data\aibots`; в `tx.txt` есть `overlay=…`, `build=…`, `world_format_from=…`,
     `world_format_to=…`. Прислать размер и `tx.txt`.
   - **7. (3) «Вернуть данные ботов из копии»:** мастер закрыт, сервер выключен — `git switch return-test`; мастер, шаг 8 → кнопка
     «Вернуть данные ботов из копии» → список копий (новые сверху), верхняя — «… — обновление: с return-test … на dev …»; галочку
     учётных файлов НЕ ставить; выбрать, подтвердить. Конец `setup\logs\23_update.log` — `SETUP 23 FINISHED - the bots' data is back
     from …`; новая `backup\world_<дата_время>\` — мир до возврата. Прислать 20 последних строк лога.
   - **8. Назад в обычное состояние:** шаг 8 → «Перейти: Экспериментальная (dev)» → «Мир оставить как есть» → FINISHED → закрыть и
     открыть мастер: «Сейчас: Экспериментальная (dev)». Ветку можно удалить: `git branch -D return-test`. Что-то не так с миром —
     сервер выключен, вернуть `D:\aibots_safe_0412` на место `server\game\data\aibots`.
   - *Прислать:* скриншоты шагов 3, 4, 5, 7; из 6 — размер и `tx.txt`; из 7 — конец лога. Любая ошибка — стоп: скриншот окна и
     30 последних строк лога шага (кнопка «Открыть лог»). После проверки — PR ветки в `dev`.
0. [x] **Шаг 23: не правки** (проверено 03.12 на ПК коллеги владельца — «правки помогли»; сделано 03.12, ADR-0020, `docs\CHANGELOG.md`; квиз — «Журнал решений» 03.12; случай — ПК коллеги владельца:
   ZIP `dev` поверх git-копии на `da522a2`, «Local changes (215)»): файл, уже совпадающий с загружаемой веткой, отличие только в концах строк,
   удалённый файл, которого нет в ветке, — не правки; правками остаются настоящая правка, правка в индексе, смена режима, ссылка, двоичный
   файл, удалённый файл ветки; то же правило — в откате и в проверке после переключения; лог называет каждый такой файл. Харнессы (рабочее
   дерево поверх `2575109`, 03.12, после правок по ревью): `UpdateTest` ALL OK 214 (было 171), `UpdateWizardTest` 203, `SetupFilesTest` 361,
   `RulesKeepTest` 147. Ревью: пути к потере правки нет (всё, что фильтр пропустил, план либо не трогает — уже версия ветки, — либо уносит в
   `backup\`); охрана индекса / режима / ссылки и послабление после переключения покрыты порчами. Почему у коллеги ~137 одинаковых файлов
   стали « M», точно не установлено (концы строк — предположение). **Проверка (владелец / коллега):** у коллеги — либо `.git` за пределы
   папки и «Перейти: Экспериментальная (dev)» (работает и без правки), либо новый ZIP `dev` поверх и «Обновить» — `23_update.log`: строка
   «N file(s) already match branch dev …» и `SETUP 23 FINISHED`.
0. [~] **README: установка и обновление** (сделано 03.12, ADR-0019, `docs\CHANGELOG.md`; квиз — «Журнал решений» 03.12): «Установка с нуля» —
   ZIP ветки `dev` (ссылка, папка `L2SinglePlayer-dev`) и `git clone -b dev`, куда класть клиент / геодату / модели, кнопки мастера шагов 4 / 6 / 8;
   ручные шаги сверены со скриптами (шаг 02 отказывает при запущенном сервере, `REIMPORT`, запись сборки 09, шаг 22); «Обновление» — ZIP →
   «Перейти: Экспериментальная (dev)», «пересобрать один раз», новый подраздел «Первое обновление со старой сборки»; убраны две устаревшие
   строки (ZIP и шаг 09; 16_rates и сброс рейтов); «Частые проблемы» — шаги по имени. Проверка фактов — разведка по скриптам 03.12 (19 групп,
   файл:строка) и ревью изменённых строк (55 фраз, 49 подтверждены; исправлено: в `main` / `stage` мастера и шага 23 пока нет — инструкция
   только для `dev`; папка, которую мастер уже перевёл из ZIP в git, — без `origin`: ни `git pull`, ни ZIP поверх, только кнопка; из ZIP старой
   сборки — сразу «Перейти» без лишней сборки; когда шаг 4 просит пересобрать). **Проверка (владелец):** чистая установка по README на втором ПК — из ZIP и из git; первое
   обновление со сборки без `23_update.bat` (у пользователя `main`) по подразделу. При переносе README в `stage` / `main` — поменять ветку в
   ссылке, `git clone -b` и строке о ветке.
0. [~] **Мастер: текущая ветка** (сделано 03.12, ADR-0018, `docs\CHANGELOG.md`; квиз — «Журнал решений» 03.12): у шага 8 в списке вместо
   «Запуск» — ветка и свежесть («dev · актуально», «dev · новее: 3», «из ZIP», имя рабочей ветки, «коммит …»; сервер запущен — «dev · Нужно
   ваше действие»); заголовок окна «… · ветка dev · 132a23f»; заголовок шага 8 «сейчас dev · актуально» (при «Нужно ваше действие» — без
   «сейчас»); кнопка текущей ветки «Обновить: … — текущая». Сверх квиза: колонки списка 140 / 198 px, наименьшее окно 860 × 600.
   Харнессы (рабочее дерево поверх `132a23f`, 03.12, после правок по ревью): `UpdateWizardTest` ALL OK 203 (было 162), `SetupFilesTest` 361,
   `ClientFireTest` 62, `RulesKeepTest` 147, `UpdateTest` 171; `-SmokeTest` — 84 кнопки, тексты списка и заголовки шагов в ширину (RU / EN,
   два размера окна); `-Check` — код 0. Ревью: гейт не зависит от состояния ПК (настоящий текст шага 8 не меряется); заголовок при «Нужно ваше
   действие» на наименьшей ширине помещался бы только без «сейчас». **Проверка (владелец):** `setup\00_wizard.bat` → заголовок окна с веткой и
   коммитом; в списке у шага 8 ветка и свежесть; справа «8. Обновление - сейчас …»; кнопка текущей ветки «— текущая»; сузить окно до
   минимума — кнопки и лог видны, заголовок справа не обрезан; переключить язык — заголовок окна по-английски. **Владелец 03.12 на
   основном ПК (рабочая ветка `feature/integration-2026-11-30`):** «вроде бы работает». Осталось: вид на ветке `dev` («dev · актуально» /
   «новее: N») — на втором ПК после пуша.
0. [~] **Мастер: Fire.dll в шаге 6** (сделано 03.12, ADR-0017, `docs\CHANGELOG.md`; квиз — «Журнал решений» 03.12): разбор PE — общий
   `setup\22_client_fire_pe.ps1` (шаг 22 и мастер); шаг 6 показывает состояние `Fire.dll`, кнопки «Исправить Fire.dll» / «Вернуть оригинал
   Fire.dll» (с вопросом), при запущенной игре — строка. Харнессы (рабочее дерево поверх `2f50714`, 03.12, после правок по ревью):
   `ClientFireTest` ALL OK 62 (было 47; 32-битная загрузка: оригинал — ERROR 126, исправленный — загружен), `UpdateWizardTest` 162,
   `SetupFilesTest` 361, `RulesKeepTest` 147, `UpdateTest` 171; `-Check` — код 0; `-SmokeTest` — 84 кнопки. Ревью: временный сбой чтения
   `Fire.dll` не запоминается; сбой проверки «игра запущена» роняет шаг 22, как до правки; текст «закройте игру и нажмите „Проверить“».
   README (файл автора) о кнопках шага 6 не пишет — не правился. **Проверка (владелец):** (1) `setup\00_wizard.bat` →
   шаг 6: на этом ПК `Fire.dll` уже исправлен (чтение 03.12 — `patched`) — строка «исправлен шагом 22» и кнопка «Вернуть оригинал»;
   (2) нажать её → вопрос → «Да» → окно шага 22 FINISHED (undo) → шаг 6 «Исправить» со строкой о вылете и кнопкой «Исправить Fire.dll», лог
   шага 6 — `22_client_fire_dll.log`; (3) нажать «Исправить Fire.dll» → FINISHED → снова «Готово» и строка «исправлен»; (4) при запущенной
   игре кнопок Fire.dll нет — строка «закройте игру». Запуск: НЕ ПРОВЕРЕНО — проверка в окне за владельцем.
0. [~] **Мастер: запись сборки и кнопки** (сделано 03.12, ADR-0016, `docs\CHANGELOG.md`; находки владельца на втором ПК, пункт ниже):
   шаг 09 пишет `server\setup_state\bots_built.txt` (снимок входов до сборки, старая запись снимается до первой правки, новая — перед
   `SETUP 09 FINISHED`), мастер сверяет по содержимому (новый `setup\09_build_record.ps1`); шаг 4 «Готово» только при совпадении, шаг 7 —
   предупреждение; полоса кнопок растёт по рядам, `-SmokeTest` проверяет каждую кнопку (RU / EN, обычный и минимальный размер окна).
   Харнессы (рабочее дерево поверх `2f50714`, 03.12): `UpdateWizardTest` ALL OK 138 (было 91), `RulesKeepTest` 147 (было 136),
   `SetupFilesTest` 361, `UpdateTest` 171; `00_wizard.ps1 -Check` — код 0; `-SmokeTest` — 76 кнопок на двух размерах окна (на минимальном
   худший русский набор шага 8 — три ряда, лог 36 px; порча «полоса 42 px» ловится). **Проверка (владелец):** (1) `setup\00_wizard.bat` → шаг 8 на русском: видны три
   кнопки «Перейти: …» (и «Откатить последнее обновление», если обновление уже было); сузить окно до минимума — кнопки переносятся в ряды,
   ни одна не пропадает; шаг 7 — видны все кнопки памяти. (2) Шаг 4 сразу после обновления — «Запуск» со строкой «собрано версией без
   записи — пересоберите один раз» (записи ещё нет); собрать → в `setup\logs\09_build_bots.log` раздел `== 10. Build record ==` и
   `build record: N files`, файл `server\setup_state\bots_built.txt`, шаг 4 «Готово». (3) Изменить любой файл в `kb\*.json` (например,
   добавить пробел в конец) → «Проверить» → шаг 4 «Запуск», «изменились файлы проекта (1): kb\…», шаг 7 — строка «сборка устарела»;
   вернуть как было → «Проверить» → «Готово» (хэш совпал). Запуск: НЕ ПРОВЕРЕНО — проверка в окне за владельцем.
0. [~] **Проверка `dev` на втором ПК (`I:\L2Offline`, MariaDB на 3307)** — итог владельца 03.12: ZIP `dev` поверх → сборка 09 руками
   (мастер не показал, что нужна пересборка — исправлено, пункт выше) → в мастере «Перейти: dev» (кнопка видна только в EN — исправлено) —
   шаг 23 отработал, папка стала git-копией; обновлять дальше было нечем. Не прислано: логи `23_update.log`, `09_build_bots.log`,
   `02_database.log`, проверка шага 02 (А.4) и вход в игру (А.5); Б (чистая установка рядом) — не начата. Исходный план:
   в `dev` 03.12 ушли И1, вещи с ЛС (ADR-0014), защита шага 02
   (ADR-0015) поверх PR #4. Сначала А, потом Б.
   **А. Первое обновление со сборки без апдейтера (мир должен остаться)** — второй ПК (сборка 01.12 из PR #1–#3, мастер ещё
   `20_wizard`) и `main` (у автора и у пользователей): шага 23 там нет, первый раз — руками, дальше — апдейтером. (0) Закрыть игру,
   остановить сервер; запомнить 2–3 имени своих персонажей и ботов; **скопировать `server\game\data\aibots` в папку вне проекта** (у
   ручного пути нет автоматической копии). (1) Есть ли в папке проекта скрытая `.git`: **git-клон без своих правок** (как `main` у
   автора) — `git fetch origin`, затем `git switch dev` (git сам откажет, если файлы правились, — тогда остановиться и написать);
   **установка из ZIP или git-папка, поверх которой уже распаковывали ZIP** (второй ПК) — `.git`, если есть, перенести **вне** проекта
   (внутри шаг 23 сочтёт её лишней и встанет), в папке проекта **удалить `src\`**, на GitHub ветка `dev` → Code → Download ZIP,
   распаковать поверх с заменой. (2) `setup\00_wizard.bat` (новый; старый `20_wizard.bat` не запускать — его уберёт шаг 23) → шаг 09 или
   `setup\09_build_bots.bat`: `SETUP 09 FINISHED` и `AltAllowAugmentTrade = False` (если не меняли руками; свои правки ini остаются —
   ADR-0011). (3) Мастер → «8. Обновление» → «Обновить: dev»: `setup\logs\23_update.log` — `SETUP 23 FINISHED` (из ZIP папка станет
   git-копией, остатки старой версии — в `backup\`; у git-клона — «новее нет»). (4) `setup\02_database.bat`: при запущенном сервере — сразу
   «SETUP 02 FAILED: Server is running», без вопросов, окно «==== FAILED … 02_database.log ====»; сервер остановлен — выбор MariaDB
   (на втором ПК — 3307), пароль root, «Tables in l2jmobiusinterlude: N (installed)», «the schema is NOT imported again», `SETUP 02
   FINISHED` (сборка `main` не писала порт в `URL`: если сервер баз не на 3306, этот запуск его впишет). (5) `start_server.bat`, вход: персонажи на месте, боты с прежними именами, `//aibot panel` открывается.
   **Б. Чистая установка рядом (файлы с нуля, мир тот же).** База на ПК одна: новая папка подключится к тому же миру, а её шаг 02
   сменит пароль `l2bot` — старая папка не войдёт в базу, пока в ней снова не запустить шаг 02; два сервера сразу не запускать.
   (1) Папка без пробелов и кириллицы: `git clone -b dev https://github.com/ViacheslavNechyporenko/L2SinglePlayer.git I:\L2Test`
   (или ZIP ветки `dev`). (2) `setup\00_wizard.bat` → шаги по порядку (01 качает JDK, ядро и Ant — нужен интернет); геодату —
   скопировать `geodata_src\` из старой папки; нейросеть 08 — по желанию. (3) Шаг 02 — «(installed)», схема не заливается →
   `start_server.bat` → те же персонажи. (4) Назад в `I:\L2Offline`: сначала там `setup\02_database.bat`, потом сервер.
   **Прислать:** последние ~20 строк `setup\logs\23_update.log`, `09_build_bots.log`, `02_database.log` (секретов в них нет) и что
   видно в игре; упавшее — скриншот окна.
0. [~] **Вещи с ЛС — retail по умолчанию** (ADR-0014, 03.12): шаг 09 ставит `AltAllowAugmentTrade = False`. Сборка проверена 03.12 00:05:
   в логе 09 `AltAllowAugmentTrade = False`, в `Player.ini` и `server\setup_state\rules_written.txt` — `False`; в игре — нет. **Проверка (владелец):**
   сборка `09_build_bots.bat` → в `setup\logs\09_build_bots.log` строка `  AltAllowAugmentTrade = False`, в `server\game\config\Player.ini`
   — `False`; в игре вещь с ЛС не передаётся и не выставляется на Рынок, при смерти ПК не падает. Уже выставленные лоты с ЛС не купить —
   снять их может владелец лота.
0. [~] **Лаунчер: защита шага 02 (база)** (сделано 03.12, ADR-0015, `docs\CHANGELOG.md`; коммит `7158d5a`, **в `origin/dev` с 03.12**
   прямым push — автор открыл push в `dev` без PR; в рабочей ветке — мерж `63d9b94`): сервер запущен — отказ до вопросов; число таблиц не прочитано — стоп без изменений; частичная схема или пустая
   часть `sql\login` / `sql\game` — провал; метка `server\setup_state\db_schema_incomplete.txt` (ставится в начале заливки) — следующий
   запуск перезаливает с тем же подтверждением; `-Reimport` при персонажах — ввод `REIMPORT`; `Database.ini` — сразу после смены пароля;
   пароль root не лежит на диске во время вопроса и заливки. `SetupFilesTest` ALL OK 361, регрессия 91 / 136 / 171. Шаг не запускался.
   **Проверка (владелец, в рабочей папке после переноса):** (1) при запущенном сервере `setup\02_database.bat` — сразу
   «SETUP 02 FAILED: Server is running …», без вопросов (мастер снимет с базы «готово» до следующего удачного запуска — известно);
   (2) сервер остановлен, `02_database.bat` — выбор сервера баз, пароль root, в логе `Tables in l2jmobiusinterlude: N (installed)` и
   «the schema is NOT imported again», `SETUP 02 FINISHED`; `start_server.bat` — вход в игру, персонажи на месте; (3) метка без
   перезаливки (только на базе с персонажами или ботами — без них шаг перезальёт схему без вопроса): создать пустой файл `server\setup_state\db_schema_incomplete.txt`, `02_database.bat` — «Found the mark …», числа
   персонажей и аккаунтов, вопрос; пока окно ждёт ответа, в `%TEMP%` нет файлов `l2cnf_*.cnf`; ответить Enter (не `REIMPORT`) —
   «… refused - nothing was changed …», метка на месте; удалить её руками, запустить ещё раз — обычный FINISHED. Лог
   `setup\logs\02_database.log` агент читает сам.
   **Входящий кейс 02.12 (от пользователя через владельца; у владельца не повторился):** «заливаю базу — создаётся пользователь l2bot,
   у моего root эта база тоже есть, но когда включаю сервер, вся информация пишется на пользователя l2bot». По коду (`02_database.ps1`
   :115–120, :157–163): шаг заводит `l2bot` с правами только на `l2jmobiusinterlude`, пишет его в оба `Database.ini`, сервер ходит
   под ним — так задумано; данные в MariaDB пользователю не принадлежат, root видит ту же базу. Гипотезы: (1) ожидание «сервер под root»
   — объяснить в README / мастере; (2) два сервера баз (3306 и 3307, как у владельца): шаг спрашивает номер (:71), а клиент БД пользователя
   под root смотрит другой сервер / порт; (3) ручная заливка под root в базу с другим именем. Спросить: где смотрит (программа, порт,
   имя базы), строки `Using … port N` и `Database port:` из `setup\logs\02_database.log`, вывод `19_find_mariadb.bat`. Решать вместе с
   установкой и обновлениями (владелец 02.12).
   **Уточнение владельца: у заявителя сборка `main`** (`da522a2` — установка автора до наших правок; сверено `git ls-tree` / `git grep`
   02.12): там нет шагов 18, 19, 21–23 и мастера `00_wizard`; шаг 02 там — клиент жёстко `C:\Program Files\MariaDB 12.0\bin\mysql.exe`,
   без `--port` (порт по умолчанию клиента), в URL `Database.ini` порт не пишет (только пользователя и пароль, :99–100). Повторять кейс —
   на `main`, не на `dev`. Наши правки дойдут до таких пользователей только выпуском `dev` → `stage` → `main`; обновиться с `main` можно
   лишь ZIP поверх (шага 23 там нет) — это и есть вопрос «установка и обновления».
0. [x] **Лаунчер: пакет И1 — честный итог шагов установки** (сделано 02.12, ADR-0013, `docs\CHANGELOG.md`; владелец 02.12: «проверку
   прошёл, всё как ожидалось» — `09_build_bots.bat` в рабочей папке, последний запуск по логу `SETUP 09 FINISHED` 23:46): провал = код 1, окно `.bat`
   пишет FAILED, шаги 01 / 03b / 06 / 12 / 14–16 по квизу и ревью; `SetupFilesTest` ALL OK 225, регрессия 91 / 136 / 171 / 47. **Проверка (владелец):**
   любой шаг с заведомым провалом — например `06_geodata.bat` при пустой `geodata_src` — окно пишет «==== FAILED … 06_geodata.log ====»,
   мастер показывает причину; обычная сборка `09_build_bots.bat` — «==== FINISHED ====». Открыто: шаг 06, когда все `.l2j` вне
   диапазона регионов (скопировано 0), и шаг 16 без установленного сервера — по-прежнему FINISHED (квиз не решал).
0. **Решение владельца с коллегой по разбору 02.12** (раздел выше): порядок задач — цепочки PvP «помощь → ответ → месть» и карма; подземелья (рабочий уровень, агр,
   поход со свитком изнутри, бафы, Cancel / Sleep / Silence жрецов); петля стражи (Eastan); дроп с ПК (`isProtected`); дуалы (кузнец, мультиселл 1001 или ГМ-шоп);
   ресурсы без места на складе. Каждое — квиз. После следующего прогона — счёт строк `EFFECT STRIPPED` / `EFFECT DEBUFF` (Core 02.12).
0. (сделано 02.12, раздел выше) **Разбор логов Семи Печатей — прогон Core 01.12b + 01.12c** (задача владельца на следующую сессию, 02.12; сборка 01.12 15:24, сервер идёт со старта 01.12 15:27).
   Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор логов Семи Печатей (Core 01.12b + 01.12c) по debug*.log и java0.log».
   Где что: `java0.log` — весь прогон (строки `AiSigns: <бот> (Lv N) entered <подземелье> for N min.` / `left`); `debug*.log` — только последние ~15 ч (на 02.12 18:46 —
   с 03:10; окно сдвигается на ~50 МБ за 10 мин; искать одним вызовом с несколькими шаблонами); `error0.log` пуст. Мерка «до правки» — раздел «Core 01.12», «Прогон 01.12
   10:28 → 13:59» (279 заходов, медиана внутри 1,65 мин, ≥ 30 мин — 0, выходов по сроку — 0); что должно быть после — «Этап 1», «Проверка», «Сборка 09 — 01.12 15:24»:
   `OUTING PICK` / `OUTING END <причина>` и минуты внутри, выходы по сроку, `OUTING BUFFS before / ready / dropped`, `OUTING POSTPONED` (никто не продаёт / гид не рядом),
   сонги и денсы перед выходом, смерти и PANIC внутри, `fallback spot EMPTY` у входивших (должно быть 0), повторный вход не раньше 40 мин; Core 01.12c — `BAG N/limit`,
   `BAG OVER LIMIT`, отложенные выдачи; петля стражи — `DEATH revived with karma`, `ZONE KARMA`, `killed by Patrol / Guard` у красных. Затем: PR этапа 1 подземелий и
   этапа А сумки — в `origin/dev` (не `main`), с ADR и записями `docs\CHANGELOG.md`; этап Б бага №1 (нужды клана) — записка автору и квиз. PR #1–#3 в основном репо —
   архивные (влиты и стёрты сбросом `main` 01.12): ветки форка заливать заново новыми PR в `dev`, по одному.
0. **Проверка обновления на втором ПК** (разделы «Обновление на втором ПК ломало сборку» и «Обновление из git: шаг `23_update`», «Проверка»; ADR-0008 – ADR-0011):
   `I:\L2Offline` — удалить `src\`, распаковать `dev` поверх (ветка `fix/update-stale-files` влита PR #4 02.12 и удалена), мастер `setup\00_wizard.bat` (до 02.12 — `20_wizard`) → шаг 4 (сборка 09).
   В `logs\10_server_rules.log` первой сборки — шапка «No record of earlier runs» и строки «kept» по значениям, отличным от копии в дереве ядра (ADR-0011 §2; если это
   значения прошлых версий проекта — `10_server_rules.bat -ResetRules`); `server\setup_state\rules_written.txt` создан. Мастер — шаг 8 (вид, отказ на ветках без
   обновлятора, «Проверить»). PR #4 влит в `dev` 02.12 (вместе с PR #1–#3 и разбором 02.12).
   После вливания — «Перейти: Экспериментальная» на втором ПК (ZIP-установка станет git-копией; в `backup\update_<время>\` — `manifest.txt`, `files\`,
   `aibots_data\`), затем «Откатить последнее обновление». Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор логов
   обновления на втором ПК (23_update.log, 09_build_bots.log, 10_server_rules.log)».
0. **Шаг 09: зеркало `kb\*.json`** (квиз 02.12, раунд 5: отдельной задачей). 09 копирует `kb\*.json` в `server\game\data\aibots\kb` без удаления лишних —
   удалённый в новой версии json остаётся на сервере (тот же класс, что лишние `.java`, ADR-0008; `setup\09_build_bots.ps1` — копирование `kb\*.json`).
   Сначала разведка: пишет ли в эту папку сам сервер или другие шаги (зеркало стёрло бы их файлы); затем квиз. Там же мелкое замечание архитектора:
   общий `catch` шага 09 не ставит код выхода.
0. **Очередь фоновой модели (8B) при 436 ботах** — замер 01.12 по `llm\logs` (последние 1 / 3 ч прогона с 15:27): 4B (чат) ~400 ответов/ч, занята 17 %, 1,6 с на
   ответ; **8B (фон) 13 задач/ч, занята 98 % (за 3 ч — 93 %), 4,5 мин на задачу (макс. 8,8)** — потолок ~300 задач в сутки; у llama-server отложенных 0 — очередь в Java,
   длину модуль не пишет (только FINE «queue full … dropped» у чата). Автор видел в очереди 50–60 задач (биографии и др.), переполнения нет. Его правки (хроника раз в 30 мин,
   стратегия раз в 2 ч, потоки и приоритеты моделей, таймаут фона 20 мин) у нас уже стоят (`life.ini`, Core 20.11). **План (владелец 01.12):** квиз → строка в debug раз в
   5 мин: длина очереди фона по типам задач → по цифрам одного прогона решить: (а) рейты — **не сейчас**: тесты сборки идут на x25; когда сборка станет играбельной — вайп и x5 (олдскульный дух),
   до этого рейты рычагом очереди не считать; (б) новые боты кучками по 50 раз в N часов (сейчас вручную — `//aibot roster 50`; автоподача — новая функция, квиз); (в) часть фона — на простаивающую 4B
   (`ChatLaneJobs`, как разбор смертей и воспоминания); (г) короче задачи 8B (сейчас ~2 000 токенов).
0. (этап 1 сделан 01.12 — Core 01.12b, разбор — первый пункт 0; этапы 2–3 — дальше) **Подземелья Семи Печатей: жизнь внутри** — прогон 01.12 10:28 → 13:59 разобран (раздел «Core 01.12», «Прогон 01.12 10:28 → 13:59»): входы и манор работают, но все 279
   заходов кончаются досрочно (медиана 1,65 мин): зона подземелья сбрасывается через 90 с без добычи, цели выбираются не выше уровня бота, агрессивные старше выгоняют и
   убивают. Квиз 01.12 пройден (пп. 1–4 там же), затем пришло предложение автора (пути и выход, ориентация, фулл баф и группа, паровозы и агр) — перед правкой
   повторный квиз с его учётом. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: жизнь ботов в подземельях Семи Печатей
   (Core 01.12, причины 1–4, предложение автора) — квиз, затем правка `AiHunt` / `AiSigns`».
0. **Ночной прогон 30.11 → 01.12 разобран** (раздел выше). Из него к работе, каждое — с квизом: 13 ботов, стоящих в городе
   часами («идёт за бафами», манор), источник смертей от игроков после 02:00, `farm_gear` как продление «мобов послабее», подпись убийцы в отчёте о побеге (122 раза —
   сам бот: `AiHunt` :502 берёт `player.getTarget()`). Подземелья и NPE манора — сделаны 01.12 (Core 01.12), ждут проверки. Там же — находки ревью мастера установки
   («Находки владельца на второй машине», три пункта `[ ]`).
0. **Проверка правок установки 01.12 на второй машине** (раздел «Находки владельца на второй машине», «Проверка»): мастер при работающем шаге и сервере, `03_client`,
   `05_admin`, `02a_reset_root`. Владелец 01.12: по второй машине пока всё; чистую установку сервера на виртуальную машину сделает позже — её находки дописывать в тот же раздел.
0. (было, сделано 01.12) **Разбор ночного прогона 30.11 22:46 → 01.12** (433 бота, сборка 30.11 22:42: Core 30.11 + 30.11b, лимит кучи 12 ГБ). Задача для нового диалога: «Проект L2 боты.
   Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор ночного прогона по debug*.log, java0.log, error0.log». Смотреть: (а) Core 30.11 — `PVP` «GIVES WAY», «TRUCE», «timed
   out», «not worth going on», `DEATH` «killed by the player», `COACH` «failure #» с убийцей-игроком (быть не должно), клановые войны и отряды мести; (б) память — `error0.log`
   на `OutOfMemoryError`, замер кучи (`jcmd <pid> GC.heap_info`) после часов игры против 5,0 ГБ на старте; (в) гипотеза Core 28.11 — сколько `MODEL ANALYSIS … fix
   weaker_mobs / farm_gear`; (г) Семь Печатей (п. 7 репорта) — пытаются ли боты идти к жрецам (`AiSigns`); (д) лимиты на 436 ботах — **сняты 01.12 08:50** (раздел «Очереди и лимиты модуля»: очереди не
   переполнялись, тики вовремя, куча 6,7 ГБ из 12); открыто — почему «NO WAY / NO PATH» в отдельных файлах до 1 052 при 290–475 вечером; (е) `error0.log` — NPE манора у
   пяти ботов (задача там же). **Сервер перезапущен 30.11 23:58:57** на той же сборке: ночной прогон — с 23:59, прогон 22:46–23:58 лежит в старших `debug.N.log`
   (всего до 100 файлов по 50 МБ; один проход поиска по ним — больше минуты, искать одним вызовом с несколькими шаблонами).
0. **Очередь работ (решения владельца 30.11):** закрепить версии и SHA-256 загрузок и убрать зависимость шага 01 от git; сверка клиента и геодаты в мастере по
   `setup\reference\*.sha256` (квиз); проверка мастера на второй машине из чистой копии; затем из бэклога — вёрстка Рынка, очередь на квестовых мобах, D-грейд рецепты и части
   (п. 4, 10 репорта — расходится с решением Core 16.11), переключатели GM-шопа и Рынка, кириллица в чате, раздача торрентом разрешённого к распространению.
0. **Проверка Core 30.11c (имена)** — раздел выше; нужна сборка 09 (ночной прогон 30.11 → 01.12 идёт на сборке без неё).
0. **Проверка Core 30.11b (вёрстка)** — раздел выше, «Проверка»; заодно посмотреть Рынок (`_bbsmarket`): его кнопки тоже не в родном размере текстур.
0. **Проверка Core 30.11 (конфликт не дольше, чем он того стоит)** (раздел «Core 30.11», «Проверка»): сборка 09 (модуль компилировался только `javac` против ядра `3e98dd3b` без
   крючков; харнесс `ConflictTest` — ALL OK 38), затем прогон 2–3 ч. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор прогона
   Core 30.11 по debug.log (PVP: GIVES WAY / TRUCE / timed out; DEATH: killed by the player; COACH: failure с убийцей-игроком — быть не должно)». Открыто: подтвердить или
   снять гипотезу «Core 28.11 → больше штрафов `weaker_mobs` от разбора смертей» — счёт `MODEL ANALYSIS … fix weaker_mobs / farm_gear` в debug.log до и после 28.11;
   остальные пункты баг-репорта 29.11 (2 — радиус поиска мобов и дроп, 3 — дроп с ПК, 4 — мусорные рецепты, 6 — тактика на РБ, 7 — Семь Печатей, 8 — управление в UI,
   9 — цифры в именах, 10 — автопродажа; п. 10 расходится с решением Core 16.11 «ресурсы и куски не в NPC» — нужен квиз).
0. **Проверка Core 28.11b (сумка, заточка, лайфстоуны, замена сгоревшего) — лаборатория с нуля** (раздел «Core 28.11b», «Проверка»): сборка 09 → `//aibot craftlab end
   confirm` → `//aibot craftlab start` → 1–2 ч. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор лаборатории Core 28.11b
   по craftlab_report.txt, craftlab.log и debug.log (сумки, крафт B, заточка, ЛС)». Если A-цели основных ботов 61+ так и не сдвинутся — квиз по Majestic-сету (кристаллы /
   гемы A без источника) и по правилу «сразу A».
0. **Проверка Core 28.11 (разбор смертей и воспоминания на 4B)** (раздел выше, «Проверка»): сборка 09 → 1–2 ч → `llm_4b.log`, `llm_8b.log`, debug.log
   («chat model, background», «not queued»). Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор нагрузки
   ЛЛМ после Core 28.11 по llm\logs и debug.log».
0. **Проверка Core 27.11j (подарок A / S, позиция дальников, волна, отряд сопровождения, бафы)** (раздел выше, «Проверка»). Задача для нового
   диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор осады Core 27.11j по siege_<замок>.log и debug.log».
   Прежний пункт (проверено 19:30): **Проверка Core 27.11i (прорыв к печати, зов у артефакта, приоритет целей, карма и SoE)**. Задача для нового диалога:
   «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор осады Core 27.11i по siege_<замок>.log и debug.log». Открыто с 27.11h:
   «Mass Gatekeeper — нет такой кнопки», «ворота inner открыты, а закрыть некому».
   Прежний пункт: **Проверка Core 27.11h (петля, гномы врозь, выстрел машин)** — проверено 27.11 18:33.
   Прежний пункт: **Проверка Core 27.11e + 27.11f (осада, банки маны)** (разделы выше, «Проверка»): сборка 09 (H14) → в логе сервера подарок 500 банок → тест TP 30m (все
   фуловые, мёртвые на местах, игроки кланов тоже) → лог осады, debug.log («mana potion»), лог сервера (печать по геодате). Задача для нового диалога:
   «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор осады Core 27.11e / 27.11f по siege_<замок>.log и debug.log».
0. **Позже**: ПК-боты встают в «хаотичной» точке замка (правило ядра) — путь назад длинный; анимация ударов по воротам (H13) — по отзыву.
0. **Позже (квиз):** незаписанные кланы можно втянуть в осаду словами или действиями (пользователь 27.11: «их при желании можно спровоцировать») — пока
   они просто не лезут.
0. **Перезапуск лаборатории с Core 26.11c** (раздел выше, «Проверка»): сборка 09 → старт → `//aibot craftlab start` → 1–2 ч → отчёт. Задача для нового диалога:
   «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор лаборатории крафта Core 26.11c по craftlab_report.txt, craftlab.log и debug.log».
0. **Проверка Core 26.11b (лаборатория крафта)** (раздел выше, шаг «Проверка»): сборка 09 (H12) → setup 14 → старт → `//aibot craftlab start` → 1–2 ч →
   отчёт. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: разбор лаборатории крафта Core 26.11b по
   craftlab_report.txt, craftlab.log и debug.log».
0. **После лаборатории — расходники крафтом** (квиз 26.11: «потом пусть все стрелы, соски и прочее крафтят»): стрелы (бесплатны ботам в ГМ-шопе только на время
   теста, Core 26.11b), соски, спиритшоты и прочее — крафт у Supply Crafter Гирана (Lunna) из материалов бота / Рынка; сначала квиз (что остаётся бесплатным).
0. **Проверка Core 26.11 (осады)** (раздел выше, шаг «Проверка»): сборка 09 (крючки H10, H11) → Quick TP 10m на замке с владельцем-кланом ботов и против NPC →
   Squads, лог осады, карта. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 26.11 (осады) по
   siege_<замок>.log и debug.log».
0. **Проверка Core 20.11 (нагрузка ЛЛМ)** (раздел выше, шаг «Проверка»): окна моделей с новыми ключами, ЦП и ОЗУ, глава хроники записывается
   (не NO ANSWER), драка у Rune — одно событие, стратегия не шквалом на старте. Если глава не успевает — `llm\threads_8b.txt` = 4.
0. **Проверка Core 19.11c (бой по гайдам)** (раздел выше, шаг «Проверка») вместе с 19.11 / 19.11b ниже — PvP игроком против хила / мага / лучника / даггера ботов,
   пати на пати, транс, адды в PvE, CP-банки, осада. Правки связок — `kb\class_tactics.json` (без сборки) или `kb\tools\gen_class_tactics.py`.
0. **Проверка Core 19.11 (бой v2) + 19.11b (Семь Печатей, манор)** (раздел выше, шаг «Проверка») вместе с 18.11e: сборка 09 → +50 ботов → PvP игроком с магом / лучником / даггером /
   саммонером, пати ботов против игрока, смерть рядом с хилом пати. Правки таблицы `docs\class_combat_table.md` пользователем → в `kb\class_combat.json`.
   И **Core 19.11b** (раздел выше, шаг «Проверка»): гиды у жрецов, Mammon в Гиране, запись ботов, подземелья, кнопка Next SS period, фестиваль, манор.
   Краш Alt+B → Siege → Sides/Owner (19.11 10:27, `<tr bgcolor>` в таблице) исправлен — проверить страницу сторон.
00. (вошло в пункт выше) **Проверка Core 18.11e + 18.11d + 18.11c** (разделы выше, шаги «Проверка»): сборка 09 с закрытой игрой (окно Alt+B) → +50 ботов (без вайпа) → вечер:
   РБ по группам, пулл к отдыхающим, тихий торговый чат, гербы; отладочная осада против NPC и клан на клан (Alt+B → Siege). Задача для нового диалога:
   «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 18.11e / 18.11d / 18.11c (РБ, пулл, чат, гербы, осада) по логу и siege_*.log».
00. (вошло в пункт выше) **Проверка Core 18.11d + 18.11c**: эталон герба снят 18.11 19:47 (`//aibot crestref`), гербов не было — кланы ботов 0–1 уровня (исправлено в 18.11e).
00. (вошло в пункт выше) **Проверка Core 18.11c — кланы** (раздел выше, шаг «Проверка»): `setup\10_server_rules.ps1` + сборка 09 → вечер с осадой 20:00 (или кнопка
   «Siege in 30m») → разбор лога. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 18.11c (кланы, вары,
   РБ, осады) и Core 18.11 / 18.11b по логу».
00. (вошло в пункт выше) **Проверка Core 18.11 + 18.11b** (разделы выше, шаги «Проверка»): `setup\09_build_bots.bat` → 1–2 ч → разбор лога; игроком — поговорить с 3–4 ботами
   (шаги 1–5 из 18.11b). Затем **квиз и сборка «кланы и войны кланов»** (спека выше; «клан-яйца» — предметы для клан-скиллов: проверить по датапаку, какие
   и где падают). Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 18.11 / 18.11b по логу, затем квиз по кланам».
00. (было) Проверка Core 17.11–17.11d — сделана по прогону 18.11 00:05–01:47 (разбор выше), найденное исправлено в Core 18.11.
00. (было) Проверка Core 17.11 — вошла в пункт выше; GHP решено: ГМ-шоп (Core 17.11b).
0. **Проверка Core 16.11** (раздел выше, шаг «Проверка»; с ним — Core 16.11e: игроком купить бафы, шаги 1–5 его «Проверки»): сборка 09 → 2 ч или ночь. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 16.11–16.11e по логу (карма, кристаллы, #105, смертельное место, продажи NPC, лоты, цены Рынка x25, обмены ботов, квесты на рецепты, оплата бафов после каста и долги)». Затем — Core 15.11e–g с живым игроком онлайн, #156 Millennium Love.
0. **Проверка Core 15.11g + 15.11f** (разделы выше, шаги «Проверка»): сборка 09 → Рынок в игре (вид, поиск, лот, WTB, мои лоты) → боты: выросший шмот на Рынке, WTB на шмот;
   бафферы идут к игроку, 2 ч сонгам / денсам. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 15.11g (Рынок, боты на Рынке) и 15.11f по логу
   и скриншотам». Открытый вопрос: ГМ-панель Alt+B тоже на bgcolor — светлые плашки там же (переделать так же, если мешает).
00. (было) **Ответ пользователя по макету Рынка** — внедрено в Core 15.11g (ответов на 3 вопроса не было — взяты варианты по умолчанию).
00. (было) **Проверка Core 15.11e + 15.11c/d** (раздел «Core 15.11e», шаг «Проверка»; 15.11c/d — их шаги): сборка 09 → Рынок (NPC / Alt+B), лоты, торг с ботом, оффлайн-продажа, петы суммонеров → ночь.
   Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 15.11e (пет суммонера, бафы пету, объявления бафферов, Рынок — лоты, бартер, оффлайн, торг,
   боты на Рынке, без лавок; крафт ÷3) и 15.11c/d по логу». Затем — «Не сделано» из Core 15.11e (встреча с походом на склад, бафы пету игрока).
00. (было) **Проверка Core 15.11 + 15.11b + 15.11c + 15.11d** (разделы выше, шаги «Проверка»): сборка 09 → игроком бафы (крик, BD, WC/OL), соски у бота → ночь (боты те же); руда — по 1 адене, без походов за ней. Задача для нового диалога: «Проект L2 боты. Прочитай
   CLAUDE.md и docs/STATUS.md. Задача: проверка Core 15.11 + 15.11b (штраф смерти и свитки, бесплатные заряды, бафы полным набором через пати, 5 % времени, лавка без вылета, руда 500 / 2000 и скиллы на ней, фулл баф по профессии и обновление бафов — Core 15.11c, выбор GM/GS и Victory/Magnus/пророчеств, цены ×10 — Core 15.11d) по логу».
   Открытые вопросы пользователю: сонги/денсы длятся 2 мин (на сервере бафы 2 ч) — сделать и им 2 ч?; убрать ли из ГМ-шопа и обычные Spiritshot; крафт B (Core 14.11) не дошёл ни до одной вещи.
00. (было) **Проверка Core 14.11 + Core 08.11** — сделана по прогону 14.11–15.11 (разбор выше), найденное исправлено в Core 15.11.
00. (было) **Проверка Core 14.11 + Core 08.11** (разделы выше, шаги «Проверка»): сборка 09 → ГМ-шоп в игре → ночь. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и
   docs/STATUS.md. Задача: проверка Core 14.11 (крафт сета и оружия, SA, квесты на ресурсы, рынок ботов) и Core 08.11 по логу».
00. (решено 14.11 → Core 14.11) **Решение пользователя — экономика шмота на 50+** (прогон 08.11: на 55–66 броня D, оружие — временное Shadow C; доход 57–250 тыс./ч, а B нет нигде, C-оружие за полцены ~2 млн).
   Варианты: (а) ГМ-шоп продаёт и B (за полцену; правило C2 «до C» меняется); (б) адена для ботов выше (например, x75 только ботам — `life.ini`); (в) боты качаются медленнее, когда шмот отстал
   на грейд (охота ради адены на мобах своего уровня −5 вместо опыта); (г) R5 — крафт и рынок (B+ из рецептов, продажа частей/ресурсов игрокам и ботам) — долго. Claude советует (в) сейчас + (а) или (г) потом.
   Затем — **проверка Core 08.11** (раздел выше, шаг «Проверка»): сборка 09 → ночь. Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 08.11
   (бафы игроку и рынок, заряды из склада, пати, сумка, ямы) по логу + решение по экономике шмота».
0. **Проверка Core 07.11f** (раздел выше): `setup\13_board_window.bat` (игра закрыта) → сборка 09 → Alt+B: размер окна, инвентарь бота без вылета, Narrow / Wide. Затем — пункт 0а (Core 07.11c/d + U4).
   Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 07.11f (Alt+B, инвентарь) и Core 07.11c/d по логу».
0а. **Проверка Core 07.11c + 07.11d + U4 07.11e** (разделы выше, шаги «Проверка»): одна сборка 09 → старт → карта в браузере (U4) → 2 ч или ночь. Затем **N2 (б)** уплотнение графа
   (узлы сеткой ~3000, пересборка `routes.json`; правки U4 переносятся сами — по координатам) и то, что пользователь нашёл на карте.
   Задача для нового диалога: «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 07.11c/d по логу и отзыв по редактору карты U4».
00. (было) **Проверка Core 07.11c** (раздел «Core 07.11c» выше, шаг «Проверка»): сборка 09 → старт → 2 ч или ночь (пересоздавать ботов не нужно). Задача для нового диалога:
   «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 07.11c (петля SoE/unstuck у ворот, повторное застревание, квестовые места через ГК, отказанные квесты, смерти у места квеста) по логу».
   Было: проверка Core 07.11 + 07.11b — сделана по прогону 07.11 16:33–18:42 (разбор выше), найденное исправлено в Core 07.11c.
00. (было) **Проверка Core 07.11 + 07.11b** (разделы «Core 07.11» и «Core 07.11b» выше, шаги «Проверка»): одна сборка (09, она же запускает 10), боты пересоздаются, ночной прогон. Задача для нового диалога:
   «Проект L2 боты. Прочитай CLAUDE.md и docs/STATUS.md. Задача: проверка Core 07.11 + 07.11b (вода, шмот по классу, профы и цены, телепорты 0/1000, /unstuck, обход агро, пати, Alt+B) по ночному логу».
   Было: проверка Core 06.11e + 06.11b + Фаза 2/2b — сделана ночью 07.11 (разбор «Ночь 07.11» выше), найденное исправлено в Core 07.11.
1. Затем: время в ходьбе (54%) — зоны ближе к дому/городу и N2 (стартовые деревни) → N6 «бой без глупых смертей» по ночи 07.11 → туториал (эмуляция Q255) → N3 → N5 (ночной отчёт).
2. Дальше — по «Дорожной карте N → R/U/C» выше; РБ, кланы и осады (R7/R8) опираются на роли `class_gear.json` (танк/хил/бафер/нюкер) и на сторожа групп.
