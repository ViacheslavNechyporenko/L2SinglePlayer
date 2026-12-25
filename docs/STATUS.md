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
- Ядро проекта — коммит Mobius `a4c31517cd0c428783650e008e199f2ac42a8434` (27.10.2026; закреплён в `setup\01_core_pin.ps1`,
  ADR-0060). 13.12.2026 `master` Mobius — `164c4bb4` (лог пользователя `01_setup.log`): в нём изменён
  `network\clientpackets\RequestJoinParty.java`, якорь крючка H2 не находится (`09_build_bots.log` двух пользователей). Что ещё
  изменилось в ядре, датапаке и схеме между этими коммитами — **не проверено** (сеть агенту не разрешена).
- git (13.12, пробы на временных репо, git 2.54): HEAD дерева читать `git --git-dir=<папка>\.git rev-parse` — `git -C <папка>`
  в папке без `.git` внутри git-копии проекта отдаёт коммит самого проекта; коммит по идентификатору из локального bare-репо
  отдаётся при `uploadpack.allowAnySHA1InWant` (GitLab коммит ядра по идентификатору отдаёт — проба 13.12:
  `git fetch --depth 1 --filter=blob:none origin a4c31517…`, `FETCH_HEAD` = полный идентификатор); повторный первый `checkout` при sparse-checkout
  поверх недописанного файла пишет предупреждение «already present and thus not updated», но файл переписывает верно.
- Среда этой машины (13.12): `%TEMP%` — короткий путь 8.3 (`C:\Users\VIACHE~1\AppData\Local\Temp`), `Get-ChildItem` отдаёт
  длинные имена — сравнение путей по длине префикса врёт (`UpdateTest`); 572 из 754 файлов рабочего дерева — с LF, свежая копия
  и ZIP дают CRLF. Наборы `tools\setup_test` сверять на чистой копии коммита с длинным `%TEMP%`.
- `Add-Content` в Windows PowerShell 5.1 (13.12, замер на этой машине): если в момент дозаписи файл читает другой процесс,
  команда отвечает `Stream was not readable`, строка не пишется, и **до конца этого процесса не пишется ни одна следующая**
  (оставленный поток держит файл; после `[GC]::Collect()` дозапись снова проходит). Проба из 1000 дозаписей в цикле вечером
  13.12: 2–8 чужих чтений на любой папке диска (`%TEMP%`, папка проекта); кто читает, Windows не назвал (Restart Manager —
  пусто; похоже на проверку файла «на лету»), в журнале Defender событий нет. `[IO.File]::AppendAllText` в тех же условиях не
  упал ни разу. Функция `Log` всех шагов `setup\` пишет через `Add-Content` — задача в разделе «Закрепление ядра Mobius».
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
- Клиент и ядро (12.12, ADR-0053; тот же `engine.dll`): уровень проклятого меча уходит клиенту только последним числом `CharInfo`
  (network/serverpackets/CharInfo.java:227) и `UserInfo` (:262); `FakePlayerInfo.java:199` пишет 0. Ядро: `CursedWeapon#getLevel()` =
  убийства / `stageKills` (10 у 8190 и 8689, `CursedWeapons.xml`) — первые 10 убийств 0; скилл меча — `giveSkill`: 1 + убийства / 10.
  Клиент: `APawn::UpdateAbnormalState` (не экспорт; вызовы на 0x104b9de5 / 0x104b9e04) при признаке `[pawn+0x1820] & 4` создаёт
  `FNCursedWeaponEffect` (конструктор → `Init`, 0x104b90c0), иначе `DeleteAllCursedWeaponEffect`; `CheckState` (0x104b4150) зовёт `Init`
  заново только при смене стадии; `GetEffectLevel` (0x104b1070): 1–4 → 1, 5–8 → 2, 9–10 → 3, иначе 0; `Init` по id оружия
  (0x1ffe = 8190, 0x21f1 = 8689) и стадии берёт `it_zariche_sword_a/b/c` либо `e_u540_aka_*` + `e_u540_manaf_*`, `StaticLoadClass(…,
  0x2000)`, создаёт актёра, масштабирует `Emitters` (`+0x3bc`, счёт `+0x3c0`), `AttachToBone`; при стадии 0 имена пустые — ничего не
  создаётся. `lineageeffect.u` владельца (версия пакета 123 / 30): все 9 классов ауры и 2 класса подъёма наследуют `Emitter`. Какой
  инструкцией `Init` падает клиент пользователя — не установлено.
- Нагрузка на процессор (12.12, ADR-0054; 201 бот, 6 ядер / 12 потоков). Срез 5 минут 01:53:51–01:58:51 по процессам: игровой сервер
  26,9 % машины (3,22 ядра), 8B 23,3 % (2,79 ядра), 4B 3,3 %. Профиль сервера (JFR, `jdk.ExecutionSample`): код модуля 90,2 %, ядро
  9,8 %; `AiRoutes` 50 % (`dijkstra` 27,7, `edgeCost` 8,0, `offroad` 6,6, очередь 4,7, `zoneCost` 2,7; в минутном срезе 01:33 — 42 %),
  `AiSocial.findNpc` 13,9 % (в минутном 22 %), `AiPath` 14 %; входы: `AiGroup.slowTick → AiSocial.snapshot` (запас на дорогу от
  городов) 26,5 %, `AiTrip.tick` 17 %, `huntTick` 14,8 %, `AiErrand` 4,1 %, `AiBazaarBot` 3,1 %; лист `ImmutableCollections$SetN.probe`
  (поиск в пустом `Set.of()` на каждое ребро) 14,5 %. Отладочный журнал (~200 строк / с) — не причина. Граф дорог: 21 731 узел,
  137 023 направленных ребра, 2 181 ребро над ловушкой, 20 городов, 802 зоны. 8B за 16,3 ч (журналы 10–12.12): занята 93 % (910 из
  980 мин), 341 история — легенды 298 (524 мин), главы 25 (288 мин), биографии 18 (97 мин), то есть 21 в час; 4B читает ~1 460 т / с,
  пишет ~30 т / с. Решения ботов (стратегия 2 947, помощь квесту 320, шмот 90) занимали чат-модель на 86 % тиков `AiLife`;
  воспоминание о разговоре — 1 раз за 16 ч. Потолки историй по коду: BIO 600 токенов, MEMORY 260, CHRONICLE 900, LEGEND 450.
  Замер харнесса `tools\perf_test`: поле старым поиском 16,5 мс, новым 2,7 мс, из кэша ~0,0001 мс.
- Куда возвращает SoE / `/unstuck` (12.12, ADR-0055). Точку выбирает ядро: `MapRegionData#getTeleToLocation(TOWN)` →
  `getNearestTownRespawn` — **зона `RespawnZone`, в которой стоит игрок, главнее плитки карты** (`zones\respawn.xml`, 145 зон), точка —
  случайная из региона возврата (`mapregion\*.xml`, 42 региона с точками). У стартовых полян свои регионы без плиток: Cedric's Training
  Hall (зона 1 216 × 1 228 вокруг `-71338,258271`), Einhovant's School of Magic, Mothertree Glade, Temple of Shilen, Temple of Paagrio,
  Quarry — побег внутри зоны возвращает на эту же поляну. То же у Колизея, ипподрома, оракулов Рассвета / Заката (зоны ~8 000 × 6 500),
  Spirit Cave, Royal Family's Catacomb, Border of Nightmare, комнат ГМа. Замер по датапаку против 20 городов `kb\travel.json`: точки
  возврата городов — не дальше 5 180 от точки города модуля (Аден 5 180, Гномы 5 086, Дион / Флоран 4 823), прочих регионов — 7 596 и
  дальше (школа магов 7 596, каменоломня 7 635, поляна эльфов 10 295, храм Паагрио 11 462, зал Седрика 18 649, храм Шилен 19 154);
  у Академии Хардина (телепортёр 30836) своего региона нет. Журнал 12.12: из 254 «прилётов в город» 10 сдвинули бота меньше чем на
  2 500; в журнале до ADR-0054 — 58 из 305 (правка ADR-0054 ни при чём).
- Ядро, запрос вступления в клан (12.12, ADR-0055): `RequestPartner.REQUEST_TIMEOUT` = 15 с (network/holders/RequestPartner.java:31),
  таймер ставится на каждый запрос (`setOnRequestTimer`, :124–128) и гасит и более поздний запрос; `RequestAnswerJoinPledge` при пустом
  `getPartner()` выходит молча (network/clientpackets/RequestAnswerJoinPledge.java:56). Сообщение «истекло» в модуле не найдено (два
  поиска) — текст клиента или ядра, **не проверено**; нужна ли клиенту видимость пригласившего для окна `AskJoinPledge` — **не проверено**.
- Ядро, проклятое оружие (12.12, ADR-0055): держателю `Player#useMagic` отказывает во всех умениях, кроме `VOID_BURST` / `VOID_FLOW`
  (entity/actor/Player.java:8631); запрет менять оружие и щит (`R_HAND`, `L_HAND`, `LR_HAND`) стоит только в пакете клиента
  (network/clientpackets/UseItem.java:230) — `Player#useEquippableItem` и инвентарь его не проверяют.
- Ядро, автоплей (12.12, ADR-0055): цель, которую уже держит игрок, автоплей ведёт, только пока моб целит в него или ни в кого
  (`AutoPlayTaskManager`, ветка `creature.getTarget() == player || == null`), иначе выбирает новую; атаку переиздаёт, только когда
  игрок не атакует, не кастует и **не движется** — приказ ходьбы модуля (`setIntentionMoveTo`) он не перебивает до остановки.

## Проверенные API
Формат: `Класс#метод(параметры) — файл — назначение`. Пути от `java/org/l2jmobius/`. Проверено по коммиту a4c31517.
- ADR-0127 (25.12), квесты при входе: `Quest#playerEnter(Player)` (static) — gameserver/mechanics/script/Quest.java:1262; ядро зовёт его только
  в gameserver/network/clientpackets/EnterWorld.java:363. Предел начатых квестов — больше 25 (dist/game/data/scripts/handlers/bypass/npc/ScriptLink.java:189).
- ADR-0120 (25.12), вход в Круму: `CrumaTower` (событие ENTER, `MAX_LEVEL` 55, `TELEPORT_LOC1` 17776, 113968, −11671) — dist/game/data/scripts/ai/areas/CrumaTower/CrumaTower.java:38–56; Mozella 30483.
- ADR-0119 (25.12), сидящий бот (`AiBot.startEscape / riseTick`): `Player#isSitting()` — entity/actor/Player.java:2907, `Player#standUp()` — :2969.
  Факт: сидящий игрок `isParalyzed()` (`SitDownTask`), стоя — через 2,5 с после `standUp()` (`StandUpTask`); пока он садится или встаёт, `standUp()`
  ничего не делает.
- ADR-0118 (25.12), свита по шаблону босса (`AiRaidGuards.curseLevel`; строки — по рабочему дереву ядра этой машины):
  `StatSet#getMinionList(String)` — gameserver/util/StatSet.java:828 (ключ `Privates` — data/xml/NpcData.java:765); `NpcData#getTemplate(int)` —
  data/xml/NpcData.java:828; `MinionHolder#getId()` — entity/actor/holders/npc/MinionHolder.java:53; `RaidBoss#giveRaidCurse()` —
  entity/actor/instance/RaidBoss.java:133.
- ADR-0117 (25.12; отагр монстра, уязвимые саппорты): `NpcConfig.AGGRO_DISTANCE_CHECK_ENABLED / _RANGE / _RESTORE_LIFE` —
  gameserver/config/NpcConfig.java:58, :59, :63 (чтение `:104–105`; `NPC.ini` False / 2000 / True; у рейдов свои `_RAIDS / _RAID_RANGE`);
  правило — `AttackableAI#thinkAttack` → `hasStrayedFromSpawn(Attackable, Spawn)` — gameserver/ai/AttackableAI.java:829, :865
  (сброс агра, лечение, путь на спавн, свита тоже); `Npc#getSpawn()` — entity/actor/Npc.java:1362; `Spawn extends Location` —
  entity/spawns/Spawn.java:55; `Npc#isAggressive()` :369 (у `Monster` — instance/Monster.java:97), `Npc#getAggroRange()` :377;
  `Creature#isParalyzed()` — entity/actor/Creature.java:2933, `isRooted()` :2958, `isSleeping()` :3023, `isStunned()` :3028;
  `Player#startTrade(Player)` — entity/actor/Player.java:5958, `getActiveTradeList()` :5909 (в `TradeList` проверок «мёртв» нет —
  трейд от павшего проходит); класс пати — gameserver/entity/groups/Party.java. Сверено ведущим 25.12 по рабочему дереву ядра.
- ADR-0101 (23.12), кристаллизация гномом (`AiSocial.crystallizeOwn` / `mayBreak`, правила пакета `network/clientpackets/RequestCrystallizeItem.java`):
  `CommonSkill.CRYSTALLIZE` (248) — gameserver/mechanics/skill/CommonSkill.java:52, `#getId()` — :65; `TradeItem#getObjectId()` —
  gameserver/network/holders/TradeItem.java:81 (трейд переносит неделимую вещь с тем же objectId — `ItemContainer#transferItem` :356);
  `ItemTemplate#getCrystalCount()` — gameserver/entity/item/ItemTemplate.java:414. Сверено ведущим 23.12 по рабочему дереву ядра.
  Дополнено по ревью 23.12: `Creature#getSkillLevel(int)` — gameserver/entity/actor/Creature.java:5582; `Player#isInStoreMode()` — entity/actor/Player.java:1161;
  `TradeList#isConfirmed()` — network/holders/TradeList.java:94, `#getItems()` — :112 (`Collection<TradeItem>`), `#getItemCount()` — :138;
  `Item#isHeroItem()` — entity/item/instance/Item.java:868, `#isShadowItem()` — :1067, `#isTimeLimitedItem()` — :1600;
  `ItemContainer#getInventoryItemCount(int, int)` — entity/itemcontainer/ItemContainer.java:182 (`int`), `(int, int, boolean)` — :194.
- ADR-0101 (23.12), свита боссов (`AiRaidGuards`; строки — по рабочему дереву ядра этой машины): `NpcTemplate#getAISkills(AISkillScope)` —
  gameserver/entity/actor/templates/NpcTemplate.java:513, `#getSkills()` — :503, `#getId()` — :262; `AISkillScope.HEAL` — entity/actor/enums/npc/AISkillScope.java
  (списки наполняет data/xml/NpcData.java:610–690: HEAL — только мгновенный `EffectType.HEAL`, лечение со временем `HealOverTime` туда не попадает);
  `CreatureTemplate#getBasePAtk()` — entity/actor/templates/CreatureTemplate.java:349, `#getBaseMAtk()` — :357, `#getBasePAtkSpd()` — :381, `#getBaseMAtkSpd()` — :389
  (у NPC всегда 333: NpcData его не задаёт), `#getBaseAttackRange()` — :608; `Skill#isPassive()` — mechanics/skill/Skill.java:794, `#getEffects(EffectScope)` — :1202,
  `#hasEffectType(EffectType, EffectType...)` — :1618, `#getPower()` — :405, `#getHitTime()` — :766, `#getReuseDelay()` — :756; `EffectType.HEAL / HP_DRAIN /
  MAGICAL_ATTACK / DEATH_LINK` — mechanics/effects/EffectType.java:41 / :42 / :43 / :35; `Monster#hasMinions()` — entity/actor/instance/Monster.java:159 (без создания
  списка), `#getMinionList()` — :164 (создаёт список, если его нет — звать только после `hasMinions()`), `MinionList#getSpawnedMinions()` — entity/actor/holders/npc/MinionList.java:84
  (живые, `ConcurrentHashMap.newKeySet` :63; смерть убирает :180, появление добавляет :125); `Creature#isRaid()` — entity/actor/Creature.java:2770 (у миньона РБ — истина,
  `Attackable#setIsRaidMinion` :1859), `#giveRaidCurse()` — :6759 (миньон — как его босс, Monster.java:205); проклятие рейда в ядре — Creature.java:5120 (удар) и :6063
  (умение): уровень атакующего > уровня цели + 8 — окаменение 4515 / немота 4215, `abortAttack`, `abortCast`, `setIntentionIdle`; `NpcConfig.RAID_DISABLE_CURSE` —
  gameserver/config/NpcConfig.java:77; `AbstractAI#getIntention()` — ai/AbstractAI.java:106, `Intention.IDLE / ACTIVE` — ai/Intention.java; `Creature#isMovementDisabled()` —
  Creature.java:2907, `#isAttackingNow()` — :4038, `#isMoving()` — :3934; `Npc#getTemplate()` — entity/actor/Npc.java:336; `ThreadPool.scheduleAtFixedRate(Runnable, long, long)`
  — commons/threads/ThreadPool.java:137.
- ADR-0095 (21.12), агент и рейд: `Creature#getPAtk(Creature)` — entity/actor/Creature.java:6475, `#getPDef(Creature)` — :6485, `#getMAtk(Creature, Skill)` — :6430,
  `#getMDef(Creature, Skill)` — :6465, `#isFlying()` — :3080, `#isStunned()` — :3030, `getPAtkSpd()` / `getMAtkSpd()` — там же; `Skill#getTargetType()` —
  mechanics/skill/Skill.java:339, `#getAffectRange()` — :779; `World.getNearestVisibleObjectInRange(WorldObject, Class, int[, Predicate])` — entity/World.java:1368, :1483;
  `Player#getAllActiveQuests()` — entity/actor/Player.java:1346. Квест #212: предмет `OLD_KNIGHT_SWORD` = 3027 (`Q00212_TrialOfDuty.java`, `quest_plan.json`).
- ADR-0093 (21.12), движения и «глаза»: `StopRotation(int objectId, int degree, int speed)` — gameserver/network/serverpackets/StopRotation.java:31
  (как `FinishRotating`: `setHeading` + рассылка); `WorldObject#setHeading(int)` — entity/WorldObject.java:795, `#getHeading()` — :718;
  `LocationUtil.calculateHeadingFrom(ILocational, ILocational)` — util/LocationUtil.java:71 (65 536 на круг, 0 — +x);
  `GeoEngine#getValidLocation(int x, int y, int z, int tx, int ty, int tz, int instanceId)` — geoengine/GeoEngine.java:686 (докуда можно пройти прямо);
  `CreatureAI#setIntentionMoveTo(ILocational)` — ai/CreatureAI.java:398; `Skill#getEffectPoint()` — mechanics/skill/Skill.java:819, `#isDebuff()` — :624, `#isDamage()` — :362.
- ADR-0090 (20.12), свита босса и перерождение спутницы; строки — по рабочему дереву ядра этой машины.
  `Monster#getLeader()` — gameserver/entity/actor/instance/Monster.java:144 (возвращает `Monster`: лидер свиты; у самого босса —
  `null`). Перерождение спутницы новых вызовов ядра не вводит: те же, что у вайпа (`Disconnection#storeAndDelete`,
  `GameClient.deleteCharByObjId`, `ThreadPool.execute`), `PlayerClass#isMage()` — записан выше.
- ADR-0089 (20.12), комплект спутницы, ассист, сбор рейда; строки — по рабочему дереву ядра этой машины.
  `Player#destroyItem(ItemProcessType, Item, WorldObject reference, boolean sendMessage)` — gameserver/entity/actor/Player.java:3450
  (вещь целиком; факт: `Inventory#removeItem(Item)` — entity/itemcontainer/Inventory.java:824 — сначала снимает надетую вещь,
  `unEquipItemInSlot`, :827–833); `Player#destroyItemByItemId(ItemProcessType, int itemId, int count, WorldObject, boolean)` —
  :3552; `PlayerInventory#addItem(ItemProcessType, int itemId, int count, Player actor, Object reference)` —
  entity/itemcontainer/PlayerInventory.java:463; `ItemTemplate#isTradeable()` — entity/item/ItemTemplate.java:543 (имя метода —
  с «e»: `isTradable` в ядре нет); `#isDestroyable()` — :535; `Player#isSubClassActive()` — Player.java:10362; `#isInOlympiadMode()` — :9926;
  `#isOnEvent()` — :13715; `Creature#isAttackingNow()` — entity/actor/Creature.java:4036; `#isAlikeDead()` — :2859; `#isRaid()` —
  :2768; `WorldObject#isAttackable()` — entity/WorldObject.java:381; `#isPlayable()` — :471; `#asPlayer()` — :343;
  `AbstractPlayerGroup#isLeader(Player)` — entity/groups/AbstractPlayerGroup.java:86. Факт для вайпа: `GameClient.deleteCharByObjId(int)`
  — network/GameClient.java:335 — первым делом зовёт `CharInfoTable#removeName(int)` (data/sql/CharInfoTable.java:82): имя удалённого
  персонажа свободно сразу, спутницу можно создать заново тем же именем в том же вызове вайпа.
- ADR-0107 (24.12), теневое оружие: `Item#isShadowItem()` / `#getMana()` / `#decreaseMana(boolean)` — entity/item/instance/Item.java:1067, :1076,
  :1095 (мана — минуты, тратится только на надетом); `Inventory#unEquipItemInSlot(int)` — entity/itemcontainer/Inventory.java:1113.
- ADR-0105 (24.12), страница «Рейтинг», только чтение: `World.getPlayers()` — entity/World.java:264; `ClanTable#getClans()` / `#getClan(int)` —
  data/sql/ClanTable.java:118, :136; `Clan#getLeaderName()` / `#getName()` / `#getMembersCount()` / `#getLevel()` / `#getReputationScore()` —
  entity/clan/Clan.java:318, :332, :559, :746, :2145; `AdminData#getAccessLevel(int)` — data/xml/AdminData.java:117; `AccessLevel#isGm()` —
  data/holders/AccessLevel.java:130; `PlayerClass#getRace()` / `#level()` / `#getParent()` — entity/actor/enums/player/PlayerClass.java:263, :357,
  :371; `Player#getPkKills()` / `#getPvpKills()` / `#getPlayerClass()` / `#getWarehouse()` / `#isGM()` — entity/actor/Player.java:1774, :2272,
  :2326, :2994, :6593; `DatabaseFactory.getConnection()` — commons/database/DatabaseFactory.java:259.
- ADR-0087 (19–20.12), роспуск пустого клана; строки — по рабочему дереву ядра этой машины. `ClanTable#getClans()` —
  gameserver/data/sql/ClanTable.java:118; `ClanTable#destroyClan(int clanId)` — :236 (снимает осадные заявки и ставку аукциона,
  чистит склад клана, убирает членов, удаляет строки `clan_data` / `clan_privs` / `clan_skills` / `clan_subpledges` /
  `clan_wars` / `clan_notices`; владельца замка и аукционного холла не меняет — обнуляет налог замка и освобождает сиджевый
  холл клана, :318–334);
  `Clan#getLeaderName()` — gameserver/entity/clan/Clan.java:318 (без главы пишет предупреждение в лог), `Clan#getMembers()` —
  :540, `#getMembersCount()` — :559, `#getSubPledgeMembersCount(int)` — :564, `#getMaxNrOfMembers(int pledgeType)` — :582
  (основной состав 10 / 15 / 20 / 30 / 40 по уровням 0 / 1 / 2 / 3 / 4+), `#getCastleId()` — :775; `ClanMember#getObjectId()` —
  gameserver/entity/clan/ClanMember.java:197; `Castle#removeOwner(Clan)` — gameserver/mechanics/siege/Castle.java:556 (скиллы
  резиденции у членов в сети, `setCastleId(0)`, владелец в базе — `null`, идущая осада — `midVictory`, функции замка сняты);
  `CastleManager#getCastleById(int)` — gameserver/managers/CastleManager.java:99; `ClanHallTable#getClanHallByOwner(Clan)` —
  gameserver/data/sql/ClanHallTable.java:273 (возвращает `AuctionableHall`), `ClanHallTable#setFree(int chId)` — :163;
  `ClanHallAuctionManager#initNPC(int id)` — gameserver/managers/ClanHallAuctionManager.java:154 (холл снова на аукционе; так
  ядро забирает холл за неуплату — `AuctionableHall.FeeTask`: `initNPC`, затем `setFree`).
- ADR-0086 (19.12), карма и Семь Печатей; строки — по рабочему дереву ядра этой машины (с крючками). `RatesConfig.RATE_KARMA_LOST`,
  `RatesConfig.RATE_XP` (`public static float`) — gameserver/config/RatesConfig.java:71, :46 (чтение :114, :139–142: `RateKarmaLost =
  -1` → равен `RateXp`); `Formulas#calculateKarmaLost(Player, long finalExp)` — gameserver/mechanics/stats/Formulas.java:1916
  (опыт / `RATE_KARMA_LOST` / `KarmaLossData#getModifier(level)` / 30; зовётся только из `PlayerStat#addExp` — не у держателя
  проклятого оружия и не в зоне PVP); смерть — `Player#doDie`, `setKarma(karma < 200 ? 0 : karma − karma / 4)` —
  gameserver/entity/actor/Player.java:5225–5228; `Player#setKarma(int)` — :2003; `Player#checkItemRestriction()` — :12588 (зовётся
  при ПК, :5434: снимает надетое, чьё условие шаблона больше не выполняется). `SevenSigns#getCurrentPeriod()` — gameserver/mechanics/
  sevensigns/SevenSigns.java:498, `#getCurrentCycle()` — :493, `#getMilliToPeriodChange()` — :514, `#getCurrentPeriodName()` — :562,
  `#isCompetitionPeriod()` — :596; константы `PERIOD_COMP_RECRUITING` 0, `PERIOD_COMPETITION` 1, `PERIOD_COMP_RESULTS` 2,
  `PERIOD_SEAL_VALIDATION` 3 — :82–85; `PERIOD_START_DAY` понедельник, `PERIOD_START_HOUR` 18, `PERIOD_MINOR_LENGTH` 15 минут —
  :87–93; смена периода — `SevenSignsPeriodChange#run` :1520 (конец подтверждения печатей: `resetPlayerData`, `resetSeals`,
  цикл + 1), календарь — `setCalendarForNextPeriodChange` :519.
- Core 12.12d (ADR-0056), порог. `Creature#setSyncedXYZ(int, int, int)` — gameserver/entity/actor/Creature.java:7286;
  `ValidateLocation(Player)` — network/serverpackets/ValidateLocation.java (так `ValidatePosition` :141–144 принимает место
  игрока от клиента); `GeoEngine#checkNearestNswe(geoX, geoY, worldZ, nswe)` — :232, `#getNearestZ(geoX, geoY, worldZ)` — :304,
  `GeoEngine.getGeoX / getWorldX` — :338 / :358.
- Core 12.12d (ADR-0056). `Skill#checkCondition(Creature, WorldObject, boolean)` — gameserver/mechanics/skill/Skill.java:898 (поля
  `_preCondition` / `_itemPreCondition` — :177–178, приватные; модуль читает `_preCondition` рефлексией в `AiTactics.fitsWeapon`);
  `Condition#testImpl(Creature, Creature, Skill, ItemTemplate)` — mechanics/conditions/Condition.java:137 (public abstract),
  `Condition#test(Creature, Creature, Skill)` — :107; `ConditionUsingItemType` (маска вида оружия / брони; в датапаке
  `<using kind="SWORD,BLUNT"/>`, 251 употребление), `ConditionLogicAnd.conditions` (public-массив);
  `CursedWeaponsManager#isCursed(int)` — managers/CursedWeaponsManager.java:386, `#getCursedWeapons()` — :391,
  `#getCursedWeapon(int)` — :401; `CursedWeapon#getWorldPosition()` (место держателя или предмета, иначе null), `#isDropped()`,
  `#isActivated()`; `Quest.giveItems(Player, int, int, int)` — mechanics/script/Quest.java:4773: каждый квестовый предмет
  (`template.isQuestItem()`) × `RatesConfig.QUEST_ITEM_DROP_AMOUNT_MULTIPLIER` (× крючок H12a, :4790) — **и выдача из рук NPC**;
  `GeoEngine#canMoveToTarget(x, y, z, tx, ty, tz, instanceId)` — в обратную сторону может дать другой ответ, чем в прямую
  (`AiPath.oneWayHop`); `AutoPlayTaskManager` сам подбирает предметы (:231–262) и раз в цикл шлёт пета на цель хозяина (:143–147).
- Core 12.12c (ADR-0055). `MapRegionData#getTeleToLocation(Creature, TeleportWhereType)` — gameserver/data/xml/MapRegionData.java:420
  (точка побега; зовёт и `Creature#teleToLocation(TeleportWhereType)`), `MapRegionData#getNearestTownRespawn(Creature)` — :593 (зона
  `RespawnZone` — `ZoneManager#getZone(creature, RespawnZone.class)`, :597; модуль не зовёт); `Player#isCursedWeaponEquipped()` —
  entity/actor/Player.java:12395; `ItemTemplate#getBodyPart()` — entity/item/ItemTemplate.java:479; `BodyPart.R_HAND / L_HAND /
  LR_HAND` — entity/item/enums/BodyPart.java:47, 48, 54; `AbstractAI#getIntention()` — ai/AbstractAI.java:106;
  `CreatureAI#setIntentionMoveTo(ILocational)` — ai/CreatureAI.java:398 (у игрока — `PlayerAI`, :276); `Creature#isMoving()` —
  entity/actor/Creature.java:3932, `isCastingNow()` — :3990, `isAttackingNow()` — :4036, `isMovementDisabled()` — :2905,
  `isAlikeDead()` — :2859; `Player#isAutoPlaying()` — entity/actor/Player.java:14187, `Player#isSitting()` — :2907;
  `GeoEngine#hasGeo(int, int)` — geoengine/GeoEngine.java:874, `getHeight(int, int, int)` — :380, `canMoveToTarget(int fromX, fromY,
  fromZ, toX, toY, toZ, instanceId)` — :772. Новых вызовов для вступления в клан нет — `AiClanCore.join` (как было).
- Core 12.12 (ADR-0053). `CursedWeaponsManager#getLevel(int itemId)` — gameserver/managers/CursedWeaponsManager.java:313 (зовут только
  `CharInfo` и `UserInfo`; модуль не зовёт), поле `_cursedWeapons` — :62 (якорь H20a), `#getCursedWeapons()` — :388;
  `CursedWeapon#getLevel()` — gameserver/entity/actor/holders/player/CursedWeapon.java:603, `#giveSkill()` — :286, `#isActivated()`,
  `#getPlayer()` (уже в `AiCursed.dispatch`); `Player#broadcastUserInfo()` — gameserver/entity/actor/Player.java:4179 (`updateUserInfo` +
  `broadcastCharInfo`). Розетка H20a: `CursedWeaponsManager.AIBOTS_CURSED_AURA` (`java.util.function.IntUnaryOperator`) — после шага 09.
- Core 11.12c (ADR-0052). Свип: `Attackable#isSweepActive()` — gameserver/entity/actor/Attackable.java:1242, `#takeSweep()` — :1268,
  `#isOldCorpse(Player, int, boolean)` — :1288 (игрок читается только при sendMessage), `#checkSpoilOwner(Player, boolean)` — :1308 (споивший или его
  пати), `#isSpoiled()` — :1615, `#getSpoilerObjectId()` — :1624; `Npc#isDecayed()` — entity/actor/Npc.java:1367;
  `NpcConfig.CORPSE_CONSUME_SKILL_ALLOWED_TIME_BEFORE_DECAY` — config/NpcConfig.java:55 (NPC.ini: 2000 мс; `SpoiledCorpseExtendTime` 10 с);
  `PlayerAI#setIntentionMoveTo(ILocational)` — ai/PlayerAI.java:276; `Player#useMagic(Skill, boolean, boolean)` — entity/actor/Player.java:8523 (при
  `isCastingNow()` кладёт скилл в очередь `setQueuedSkill`); событие смерти раньше наград — entity/actor/Creature.java:2473 против :2487.
  `AutoPlayTaskManager` (taskmanagers/AutoPlayTaskManager.java): тик 700 мс (:54), пропускает сидящего / кастующего / со скиллом в очереди (:89),
  мёртвую цель сбрасывает `setTarget(null)` (:132), сам свипает только при Spoil 254 в авто-скиллах (:105). Sweeper 42 — `stats/skills/00000-00099.xml`:
  CORPSE_MOB, castRange 20, hitTime 500, reuse 500, MP 3, условие `canSweep` (`mechanics/conditions/ConditionPlayerCanSweep.java:42`), эффекты
  `Sweeper` + `ConsumeBody` (`dist/game/data/scripts/handlers/skill/effects/Sweeper.java`: в пати — `distributeItem`).
  Предметы в стане: `Creature#isControlBlocked()` — entity/actor/Creature.java:2817, `#isAlikeDead()` — :2859 (у Player — Player.java:3969),
  `#isParalyzed()` — :2933, `#isSleeping()` — :3023, `#isStunned()` — :3028; условие игрока — network/clientpackets/UseItem.java:120, авто-использования —
  taskmanagers/AutoUseTaskManager.java:85; обработчики `IItemHandler#onItemUse` стан сами не проверяют. `Item#isStackable()` —
  entity/item/instance/Item.java:738; стрелы лука в левую руку — entity/itemcontainer/Inventory.java:206–209 (`findArrowForBow` — :1437).
  ГМ-шоп: `MultisellData.getInstance()` — data/xml/MultisellData.java:467, приватное поле `_entries` (Map<Integer, ListContainer>) — :56 (публичного
  перечисления нет — рефлексия); `ListContainer#getEntries()` — mechanics/multisell/ListContainer.java:42, `#getListId()` — :47, `#isNpcAllowed(int)` —
  :97 (список без `<npcs>` — false); `Entry#getProducts()` — mechanics/multisell/Entry.java:67, `#getIngredients()` — :77; `Ingredient#getEnchantLevel()` —
  mechanics/multisell/Ingredient.java:85, `#getItemId()` — :95, `#getItemCount()` — :105, `#isTaxIngredient()` — :115. Множители bypass `multisell N`
  ГМ-шопа — **не проверено** (обработчик в исходниках ядра не найден; кнопки `src\datapack\html\merchant\50100-*.htm` — обычный `multisell`).
  `PlayerClass#name()` / `getPlayerClass(int)` — entity/actor/enums/player/PlayerClass.java:227 (имена вторых профессий: 30 — `ELDER`).
  Скиллы глада: 1 Triple Slash, 5 Double Sonic Slash, 261 Triple Sonic Slash, 451 Sonic Move, 297 Duelist Spirit, 144 Dual Weapon Mastery —
  `<using kind="DUAL">`; 6 Sonic Blaster, 7 Sonic Storm, 9 Sonic Buster, 8 Sonic Focus — `DUAL,SWORD,BLUNT` (`WeaponType` без BIGSWORD).
- Core 11.12b (карта, ADR-0048): `ZoneManager#getAllZones(Class<T>)` — gameserver/managers/ZoneManager.java:526, `ZoneManager.getInstance()` — :907;
  `ZoneType#getId()` — gameserver/entity/zone/ZoneType.java:83, `#getZone()` — :301 (возвращает ZoneForm), `#getName()` — :319;
  `ZoneNPoly#getX()` — gameserver/entity/zone/form/ZoneNPoly.java:176 (int[]), `#getY()` — :181, `#getLowZ()` — :128, `#getHighZ()` — :134;
  классы `entity/zone/type/PeaceZone`, `entity/zone/form/ZoneNPoly`. `ZoneCuboid` прямоугольник держит в приватном `_r` (java.awt.Rectangle, без геттеров x/y) —
  потому мирные зоны берём только NPoly (в peace.xml все 103 — NPoly). `ZoneManager.getInstance()` готов до H1 (GameServer.java:290 против :413) — `AiMapZones.peace()` безопасен.
- Core 11.12: `WorldObject#isAttackable()` — gameserver/entity/WorldObject.java:381 (прецедент AiBotManager:243), `#getHeading()` — :718, `#isPlayable()` — :471,
  `#asPlayer()` — :343; `AbstractPlayerGroup#containsPlayer(Player)` — entity/groups/AbstractPlayerGroup.java:168 (Party наследует); `Intention.CAST` — ai/Intention.java:41;
  `PlayerConfig.ALT_PARTY_RANGE` — config/PlayerConfig.java:463 (AutoPlayTaskManager берёт ×2) — ходьба 11.12 (ADR-0046: веер, ассист `AiHunt.assistPick`).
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
- 12.12 (подбор дальников, ADR-0057): `WorldObject#calculateDistance2D(int x, int y, int z)` — `entity/WorldObject.java` :903; автоплей ядра подбирает
  только в 200 и до выбора цели (`taskmanagers/AutoPlayTaskManager.java` :231–264, `World.getFirstVisibleObjectInRange(player, Item.class, 200, …)`).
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
- Итерация 1 плана 12.12e, 13.12 (ADR-0058; пути — от `java\org\l2jmobius\gameserver\`). **Академия и подразделения** (`AiClanCore`):
  `RequestJoinPledge#getPledgeType()` — `network\clientpackets\RequestJoinPledge.java:81`; `RequestPartner#getRequestPacket()` —
  `network\holders\RequestPartner.java:82`; `Clan.SUBUNIT_ACADEMY` (−1) — `entity\clan\Clan.java:101`;
  `Clan#checkClanJoinCondition(Player player, Player target, int pledgeType)` — `Clan.java:2190` (академия: уровень ≤ 40 и
  `getPlayerClass().level() < 2`); `Clan#getSubPledge(int pledgeType)` — `Clan.java:1812`; `Clan#getSubPledgeMembersCount(int)` —
  `Clan.java:564`; `Clan#getMaxNrOfMembers(int pledgeType)` — `Clan.java:582` (академия — 20); `Clan#getClanMember(String)` —
  `Clan.java:397`; `ClanMember#getPledgeType()` — `entity\clan\ClanMember.java:215`; `Player#setPledgeType(int)` —
  `entity\actor\Player.java:9528`; `Player#getPledgeType()` — `Player.java:9534`; `Player#setLvlJoinedAcademy(int)` —
  `Player.java:10089`; `Player#getPlayerClass()` — `Player.java:2326`; `PlayerClass#level()` —
  `entity\actor\enums\player\PlayerClass.java:357`. Факты: вступление по пакету — `RequestAnswerJoinPledge.java:79–97` (академик —
  ранг 9 и `setLvlJoinedAcademy(level)` до `addClanMember`, остальные — ранг 5); выпуск делает ядро само в `Player#setPlayerClass`
  (`Player.java:2335–2373`: репутация клану, `removeClanMember`, предмет 8181) — модуль зовёт `setPlayerClass` в `AiReflex.java`
  (смена класса бота), отдельного вызова выпуска нет; академик вне вара — `Player.java:1026`, `:5405`.
  **Манор** (`AiManor`, `AiManorTown`): `CastleManorManager#getSeedIds()` — `managers\CastleManorManager.java:880`; `#getCropIds()` —
  `:885`; `#getSeed(int seedId)` — `:896`; `#getSeedsForCastle(int castleId)` — `:866`; `#getSeedByCrop(int cropId, int castleId)` — `:901`;
  `#getSeedProduct(int, int, boolean)` — `:642`; `#getCropProcure(int, boolean)` — `:655`; `MapRegionData#getAreaCastle(Creature)` —
  `data\xml\MapRegionData.java:407`; `Npc#isWarehouse()` — `entity\actor\Npc.java:491`; `Item#getCount()` —
  `entity\item\instance\Item.java:437` (int); `SeedProduction#getPrice()` — `mechanics\siege\manor\SeedProduction.java:49` (int);
  `ItemTemplate#getReferencePrice()` — `entity\item\ItemTemplate.java:511` (int). **Рынок, квесты** (`AiBazaar.topUp / planMerge /
  mergeStacks`, `AiQuestWork.noteStuck / troubleSignal`): новых вызовов ядра нет.
- **Итерация 2 плана 12.12e (13.12, ADR-0059).** Ядро зовёт только тело `AiQuestLab`; остальные десять новых файлов ядро не
  импортируют (проверено поиском `import org.l2jmobius`). **Лаборатория квестов** (`AiQuestLab`): `PlayerClass#getPlayerClass(int)` —
  `entity\actor\enums\player\PlayerClass.java:227`; `#getId()` — `:236`; `#isMage()` — `:245`; `#getRace()` — `:263`; `#level()` — `:357`;
  `#getParent()` — `:371`; `#getNextClasses()` — `:394`; `Player#getRace()` — `entity\actor\Player.java:2761`; константы `Race` —
  `entity\actor\enums\creature\Race.java:25–29`; создание, как в `AiCraftLab` (те же вызовы, записаны выше):
  `CharInfoTable#getIdByName`, `ExperienceData#getExpForLevel`, `Player#setPlayerClass / setBaseClass / addExpAndSp /
  giveAvailableSkills / rewardSkills / addItem / addAdena / storeMe / broadcastUserInfo`, `ThreadPool#schedule / scheduleAtFixedRate`.
  **Харнесс покрытия** (`tools\coverage_test`, не модуль): `GeoEngine#hasGeoPos(int geoX, int geoY)` — `geoengine\GeoEngine.java:219`;
  `#getNextLowerZ(int geoX, int geoY, int worldZ)` — `:316`; `IRegion#hasGeo()` — `geoengine\geodata\IRegion.java:54`;
  `GeoEngine#canMoveToTarget / getNearestZ` — записаны выше. **Стены, журнал квестов, горячие точки, ручки редактора**
  (`AiWalls`, `AiRouteEdits`, `AiQuestLog`, `AiHotspots`, `AiMapApi`, врезки в `AiPath` / `AiMove` / `AiRoutes`): новых вызовов ядра нет.
- **Очередь разборов, дороги целей, крафт D / C и ГМ-шоп (14.12, ADR-0061 – ADR-0063).** Ядро зовут только тела `AiGmShopBody`,
  `AiBotManager`, `AiSocial`; остальные новые файлы ядро не зовут (`AiTraders`, `AiTripGear`, `AiFarmAsk`, `AiSignsParty` — только
  типы и геттеры Player / Npc / WorldObject; проверено поиском `import org.l2jmobius`). **Выключатель ГМ-шопа** (`AiGmShopBody`):
  `World.getVisibleObjects()` — `entity\World.java:250`; `World.getPlayers()` — `:264`; `Npc#getId()` — `entity\actor\Npc.java:346`;
  `#deleteMe()` — `:1338`; `#getSpawn()` — `:1362`; `#getName()` — `:1867`; `Spawn(NpcTemplate)` — `entity\spawns\Spawn.java:113`;
  `#setAmount(int)` — `:202`; `#init()` — `:294`; `#stopRespawn()` — `:322`; `#getLastSpawn()` — `:636`; `Location#setXYZ` —
  `entity\Location.java:149`; `#setHeading` — `:181`; `NpcData#getTemplate(int)` — `data\xml\NpcData.java:828`;
  `Player#getMultiSell()` — `entity\actor\Player.java:4718`; `#setMultiSell(PreparedListContainer)` — `:4723`;
  `ListContainer#isNpcAllowed(int)` — `mechanics\multisell\ListContainer.java:97`; `ThreadPool#execute(Runnable)` —
  `commons\threads\ThreadPool.java:180`. **Рейт адены и правило выпадения** (`AiBotManager.adenaRate / farmLevelGap` — только чтение
  полей): `RatesConfig.RATE_DROP_AMOUNT_BY_ID` (`Map<Integer, Float>`) — `config\RatesConfig.java:95` (заполняется `:167–193`);
  `RATE_DEATH_DROP_AMOUNT_MULTIPLIER` (float) — `:87` / `:159`; `DROP_ITEM_MIN_LEVEL_DIFFERENCE` (int, по умолчанию 5) — `:102` /
  `:226`; `DROP_ITEM_MAX_LEVEL_DIFFERENCE` (int, 10) — `:103` / `:227`; `DROP_ITEM_MIN_LEVEL_GAP_CHANCE` (double, 10) — `:104` /
  `:228`. Факты: правило разницы уровней — `entity\actor\templates\NpcTemplate.java:925–949` и `MathUtil.scaleToRange` — `util\MathUtil.java:273–277`;
  число выпавшего — `NpcTemplate.java:1040–1061` (нет записи предмета в `RATE_DROP_AMOUNT_BY_ID` — общий
  `RATE_DEATH_DROP_AMOUNT_MULTIPLIER`). **Прочее**: `Player#getAdena()` — `entity\actor\Player.java:3044`;
  `Creature#getKnownSkill(int)` — `entity\actor\Creature.java:5584`; `ItemContainer#getInventoryItemCount(int, int)` —
  `entity\itemcontainer\ItemContainer.java:182`; `ItemTemplate#getCrystalItemId()` и `Item#getCrystalCount()` — записаны выше
  (`AiSocial.junkCrystals`). **Скрипт `LuxuryGoods`** (оверлей датапака, не модуль) — факты: событие окна идёт
  `dist\game\data\scripts\handlers\bypass\npc\ScriptLink.java:82` → `Player#processScriptEvent` (`Player.java:1369–1391`) →
  `Quest#notifyEvent(String, Npc, Player)` (`mechanics\script\Quest.java:677`) → `showResult` (`:1232`);
  `ScriptEngine.executeScriptList` обходит всю папку скриптов (`scripting\ScriptEngine.java:139–156`, `189–204`) — отдельной регистрации скрипту не нужно; `AiBotManager.init` (крючок H1) выполняется
  ПОСЛЕ скриптов датапака. **Очередь разборов** (`AiCoach`), **дороги целей** (`AiGoalRoads*`, врезки в `AiPath` / `AiMove` /
  `AiRoutes` / `AiJourney` / `AiQuest` / `AiHunt` / `AiRaid`), **целевой фарм и просьба** (`AiFarm`, `AiFarmAsk`), **набор зарядов**
  (`AiShotKit`), **катакомбы пачкой** (`AiSignsParty`): новых вызовов ядра нет.

- ADR-0091 (21.12), исходники ядра `a4c31517`: `BypassHandler#getHandler(String)` — `handler\BypassHandler.java:53`, `IBypassHandler#onCommand(String,
  Player, Creature)`; `FestivalGuide` — `entity\actor\instance\FestivalGuide.java`; `Monster#getLeader()` — `entity\actor\instance\Monster.java:144`;
  `Creature#getCurrentHpPercent()` — `entity\actor\Creature.java:6629`. Крючок H22a–c — `Creature.java` (`_aibotsNextSearch`), модуль его не зовёт.

- ADR-0108 (24.12), рабочее дерево ядра с крючками шага 09 (номера строк — его): `Player#removeSkill(Skill, boolean store)` —
  `entity\actor\Player.java:7680` (при `store = false` база не пишется); `Player#giveAvailableAutoGetSkills()` — `:2728`;
  `Player#sendSkillList()` — `:10136`; `Player#getRace()` — `:2761`; `Player#isOnline()` — `:7557`; `Player#isAutoPlaying()` — `:14187`;
  `Player#isOnEvent()` — `:13715`; `Player#isInOlympiadMode()` — `:9926`; `Creature#getSkillLevel(int)` — `entity\actor\Creature.java:5582`;
  `Creature#getKnownSkill(int)` — `:5592`; `Creature#stopMove(Location)` — `:4392`; `Creature#isMovementDisabled()` — `:2907`;
  `World.getPlayers()` (static) — `entity\World.java:264`; `World.SHIFT_BY = 11` — `:60` (клетка мира 2 048; `getVisibleObjectsInRange`
  `:690`, `:791` смотрит только соседние клетки — около 2 000 наверняка, до 4 000 самое большее); `Race.DWARF` —
  `entity\actor\enums\creature\Race.java:29`; `EventType.ON_PLAYER_LOGIN` — `mechanics\events\EventType.java:211`;
  `OnPlayerLogin#getPlayer()` — `mechanics\events\holders\actor\player\OnPlayerLogin.java:35`; `AutoPlayConfig.AUTO_PLAY_LONG_RANGE`
  (ключ `LongRange`, 1400) — `config\custom\AutoPlayConfig.java:45`, `:62`; `SevenSigns#getMilliToPeriodChange()` —
  `mechanics\sevensigns\SevenSigns.java:514`; `SevenSigns.PERIOD_MINOR_LENGTH` (900 000 мс) — `:93`; `ThreadPool.schedule(Runnable, long)`
  — `commons\threads\ThreadPool.java:117`, `scheduleAtFixedRate(Runnable, long, long)` — `:137`, `execute(Runnable)` — `:180`. Факты:
  крючок H17b зовётся и с пустым выбором ядра (`taskmanagers\AutoPlayTaskManager.java:313–314`); `SevenSigns#setCalendarForNextPeriodChange`
  (`:518–558`) прибавляет срок к ПРЕЖНЕМУ `_nextPeriodChange`, а не к текущему времени: после шага вручную следующая смена по календарю
  может стоять через неделю и больше (из «Проверки печатей» открытая запись идёт до второго понедельника; «подсчёт итогов» после шага из
  состязания — до понедельника 18:15); после перезапуска сервера срок пересчитывается на ближайший понедельник 18:00.
- ADR-0108, второй раунд (24.12; уровни над именем и окно дропа): `NpcConfig.ALT_GAME_VIEWNPC`, `SHOW_NPC_LEVEL`,
  `SHOW_NPC_AGGRESSION` (public static boolean; ключи `NPC.ini` `AltGameViewNpc`, `ShowNpcLevel`, `ShowNpcAggression`, все False) —
  `config\NpcConfig.java:45–47`, чтение `:91–93`; `Npc#sendInfo(Player)` — `entity\actor\Npc.java:1445`; `World.findObject(int)`
  (static) — `entity\World.java:245`. Факты: титул «Lv N [A][G]» пишет в пакет `AbstractNpcInfo.NpcInfo#writeImpl` только для
  `isMonster()` (рейд-боссы — тоже монстры) — `network\serverpackets\AbstractNpcInfo.java:214–255`; [A] — `Monster#isAggressive()`,
  [G] — у шаблона есть кланы и `getClanHelpRange() > 0`; Shift+клик не-ГМа по NPC доходит до обработчика только при
  `ALT_GAME_VIEWNPC` — `network\clientpackets\Action.java:131`; обработчик датапака `handlers\actions\shiftclick\NpcShiftClick.java`
  ГМу всегда открывает `data/html/admin/npcinfo.htm` (`:58–177`; в нём кнопка `bypass NpcViewMod view <objectId>`), не-ГМу —
  `NpcViewMod.sendNpcView(player, npc)` (`:179–192`, только живой NPC); `NpcViewMod` (`handlers\bypass\npc\NpcViewMod.java`, назван в
  `handlers\MasterHandler.java:422`) — команды `view`, `dropList DROP|SPOIL <objectId> [страница]`, `skills`, `aggroList`; шансы и
  количества — с рейтами сервера (`:447–552`); стоковая вёрстка списка — таблицы трёх уровней с пустыми ячейками (`:560–601`).
  Стоковый `NpcViewMod.java` закреплённого коммита `a4c31517`: SHA-256 (концы строк LF)
  `3766aff852059aab2fa6126397b0346f9c894000aee1ae6b539c3e5cd73fc125` — сторож в `tools\npc_view_test`. Вар и пары:
  `Creature#getTarget()` — `entity\actor\Creature.java:4467`, `Creature#isAttackingNow()` — `:4038`, `Creature#isCastingNow()` —
  `:3992`; `World#getVisibleObjectsInRange(WorldObject, Class<T>, int)` — `entity\World.java:690`. Оверлей шага 10 (раздел 3)
  кладёт `src\datapack\*` поверх `server\game\data\`, оригинал заменённого файла один раз сохраняется в
  `server\game\data_backup_l2bot\`.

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

## Архив

<!-- dev-docs:status begin -->
Записи журнала и разделы старше 14 дней лежат в архиве по месяцам — `docs/status/ГГГГ-ММ.md`. Переносит их
`python tools/dev_docs_test/dev_docs.py status` (он же пересобирает этот блок и `docs/status/open.md`; руками не править). Раздел, названный в правилах
(`STATUS «…»`), ищется сначала в этом файле, потом в архиве.

| Месяц | Файл | Записей журнала | Разделов | Открытых `[ ]` |
|---|---|---|---|---|
| октябрь 2026 | [2026-10.md](status/2026-10.md) | 65 | 24 | 41 |
| ноябрь 2026 | [2026-11.md](status/2026-11.md) | 108 | 76 | 39 |
| декабрь 2026 | [2026-12.md](status/2026-12.md) | 82 | 26 | 72 |

Открытых пунктов на решение: 152 — `docs/status/open.md`.
<!-- dev-docs:status end -->

## Журнал решений
- 2026-12-25 — Прибытие бота — только на этаже цели (800 по высоте, `AiMove.atGoal`): 24 из 25 ботов квеста #343 стояли над подвалом Башни
  Слоновой Кости (ADR-0126, слово пользователя участника «да, исправь»). [~] в игре не проверено
- 2026-12-25 — Бота не поднимают под ударом мобов, кроме «все бойцы мертвы», рейда, осады, Фестиваля и живого игрока (ADR-0126, слово
  пользователя участника; исключения рейд / осада / Фестиваль / игрок — допущение агента). [~] в игре не проверено
- 2026-12-25 — Потолок дебафов сервера 25 % не поднимать, Root — до 5 попыток на моба (ADR-0126, слово пользователя участника).
- 2026-12-25 — Первая реплика бота боту — с прежнего расстояния, к ответу он подходит на 300, на угрозу за место — на 600; дуэли как были; жадный уступает в торге о лоте меньше
  (слово пользователя участника, ADR-0123). [~] не собрано; после сборки проверить в игре.
- 2026-12-25 — В локальную сборку перенесены банки HP на бегу (ADR-0121, ветка `fix/potions-while-fleeing`, коммит `38a6434`). [~] в игре не проверено
- 2026-12-25 — Квесты на вторую профессию (ADR-0122, слово и квиз пользователя участника): смертями не закрываются; «3–4 смерти пусть пробует
  сам, потом подключает помощь других»; звать всех по очереди (тот же шаг, соклан, прохожий), в городе до 15 минут; каждый бьёт своего. [~] в игре не проверено
- 2026-12-25 — **Вопрос владельцу:** правило 03.12 «квест на профессию важнее пати» получило исключение — пати ради этого же квеста (ADR-0122).
  Согласны? И снимать ли общий запрет `AiCoach.noteDeadly` с остальных квестов (вопрос открыт с 14.12)?
- 2026-12-25 — Правки по прогону 25.12 (ADR-0120, слово пользователя участника): группа без опыта 10 минут распускается; команда фестиваля
  находит гида и расходится; сидящий встаёт перед дорогой; пустое место охоты не «своё»; в Круму — через Mozella, не сквозь этаж. [~] в игре
  не проверено. Открыто: красные у стражи Heine, «cannot summon» у 185 ботов, шаги квестов 213, 214, 217–221, 327, 345, 355
- 2026-12-25 — **Вопрос владельцу:** бот фестиваля, которого подняли в Оракуле далеко от арены, теряет ману ниже нуля (`Nezzar` −434; в базу
  `curMp` не пишется) — `Formulas.calcFestivalRegenModifier` ядра. Нужен ли крючок ядра (ADR-0120)?
- 2026-12-25 — Сидящий бот сначала встаёт, потом читает SoE / `/unstuck`; пауза 120 минут на вещь — только в городе, где её не продают
  (ADR-0119, квиз 25.12: «да» на обе правки). [~] в игре не проверено. Открыто: шаг `SHOP` уводит из города за банками раньше покупки шмота
- 2026-12-25 — Рейд клана: уровень бойца — от низшего в свите босса, цель босса — `AiBot.victimOf`, бой ждёт 90 % маны лекарей (ADR-0118,
  слово пользователя участника 25.12). [~] в игре не проверено. Открыто: Tirak «out of sight»; порог уровней босса — вопрос владельцу
- 2026-12-25 — Лекарь, у которого из боевых умений только «по нежити», остальных мобов бьёт рукой (ADR-0124, квиз 25.12): Wind Strike не
  берётся — мана нужна на лечение. [~] в игре не проверено
- 2026-12-25 — Физы без лука предпочитают мобов x2–x4 в целом, до 5 уровней ниже рабочего (ADR-0116, квиз 25.12): приоритеты мест
  пользователь менять отказался. [~] в игре не проверено
- 2026-12-25 — Боевая стойка ядра (15 с после удара) больше не держит здорового бота на месте: мобов он ищет через 3–6 с, раненый ждёт и
  садится (ADR-0115, квиз 25.12). [~] в игре не проверено
- 2026-12-25 — Монстр гонится не дальше 10 000 от спавна (`MobChaseRange`, поля ядра, без крючка), лечится на возврате;
  поводок отхода бота убран (слово владельца 25.12 «плохая реализация» и второй квиз: «убрать поводок», «восстанавливать»;
  ADR-0117).
- 2026-12-25 — «Уязвимый саппорт» — Cleric / Bishop / Cardinal, Prophet / Hierophant, Elven Oracle / Elder / Eva's Saint,
  Shillien Oracle / Elder / Saint (слово владельца во втором квизе; Warlock, Elemental Summoner, Blade Dancer, Sword Singer,
  Warcryer, Overlord и их первые профессии — самостоятельные). Один уходит «когда проигрывает» (третий квиз): HP < 50 %,
  < 70 % при двух монстрах, и перед свитком под монстрами — умение остановки, бег от спавна, релог через 90 с. В пати —
  кайт и рес бойца под ударом. Ожидание реса — 2 минуты (второй квиз), свитков воскрешения — до 20 на походе, павший
  отдаёт свитки живому (ADR-0117).
- 2026-12-25 — Шаги не ближе 2000 к краю мира, бот у края — в город; умения против нежити не трогать (первый квиз 25.12:
  «оба замка», «не менять»; ответ «поводок 1500» отменён вторым квизом; ADR-0117; Ulanor ушёл за край).
- 2026-12-24 — Пати берёт мобов по своей силе (средний уровень + бонус размера − среднее отставание шмота, не ниже «старший −3»), а
  не по худшему шмоту: семеро 26–31 час били мобов 20–22 без опыта (квиз 24.12, ADR-0108).
- 2026-12-24 — Моба выбирает сам бот в тике охоты, розетка автоплея только спрашивает за O(1): ядро давало всем рядом одного
  ближайшего в 1 400, а выбор в розетке (каждые 700 мс) стоил бы обхода мира у сотен ботов (квиз 24.12, записка архитектора, ADR-0108).
- 2026-12-24 — Моб живого игрока и его стороны (бот из его пати, служащая спутница) закрыт для всех ботов, и для «наглых»: владелец
  говорил о чужих группах ботов; допущение агента, на решение владельца (ADR-0108). **Отменено в тот же день** словом владельца
  («наглые могут и к игрока мобам лезть»): моб игрока — `Held.PLAYER`, его берёт наглый.
- 2026-12-24 — Наглый бот иногда бьёт не моба, а одиночку, который его занял (бота или живого игрока), — решение в одном месте,
  в тике охоты, а не в выборщике и не в розетке автоплея: розетка зовётся каждые 700 мс и случайность в ней дала бы удар
  почти наверняка (квиз 24.12, третий; записка архитектора; ADR-0108).
- 2026-12-24 — Пати ботов от 4 бойцов охотится парами «ближник + дальник»; план пар считает только лидер и публикует доску, а
  участники читают её одним методом (`AiHunt.pairMob`): участника пати ведёт режим ассиста, цель он получает в четырёх
  местах, и без общего читателя пары стягивались бы на моба лидера (квиз 24.12, третий; записка архитектора; ADR-0108).
- 2026-12-24 — Уровень и значки над именем монстра — штатные поля ядра (`NpcConfig`), их пишет модуль по ключам `life.ini`:
  крючок ядра и правка `NPC.ini` не нужны, включается со страницы без перезапуска (квиз 24.12, третий; ADR-0108).
- 2026-12-24 — Окно дропа и спойла — копия штатного обработчика `NpcViewMod` в оверлее датапака с переписанной вёрсткой, а не
  сток: стоковое окно — таблицы трёх уровней с пустыми ячейками, рисунок вылета клиента 07.11 (`NCHtmlTable::Align`)
  (записка архитектора; ADR-0108).
- 2026-12-24 — «Живой игрок — враг как любой бот» сделано правкой общих правил вара, без ветки для игрока: первым бьют
  варовца, который уже дерётся с нашими; смерть от варовца не подписывает перемирие; клан зовётся на убийцу. Причина —
  игрока били редко из-за общих правил (одна смерть кончала вар для бота, нападали только при перевесе); вары ботов между
  собой тоже изменились (квиз 24.12, третий; ADR-0108).
- 2026-12-24 — Работа перенумерована из ADR-0106 в ADR-0108: номера 0106 и 0107 раньше ушли в `origin` с другими ветками
  (CLAUDE.md, раздел 9 п. 4).
- 2026-12-24 — Походка — чистые функции зерна бота и зерна похода (`AiWalkStyle`), без случайности в тике: ответ на каждом тике тот
  же, поэтому бот не дёргается, а харнесс проверяет без игры (ADR-0108).
- 2026-12-24 — Spoil и Sweeper у не-гномов снимаются из памяти (`removeSkill(skill, false)`) после каждой выдачи ядром, датапак и
  правило C1 шага 10 не тронуты: нужен выключатель без перезапуска для ботов и живых игроков, крючка ядра не надо (квиз 24.12, ADR-0108).
- 2026-12-24 — Класс нового бота — по наибольшей нехватке против долей `Mix…`, считая ботов мира: состав выравнивается сам между
  `roster`, `dynamic`, `add` и перезапусками; формат `dynamic.json` не менялся. Гномов 15 % (квиз 24.12); доли остальных ролей —
  оценка агента, перепись живых серверов Interlude не найдена (ADR-0108).
- 2026-12-24 — Семь Печатей: календарь ядра не чинится, запись держит открытой хранитель модуля (`SignsAlwaysOpen`, по умолчанию
  выключен — он отменяет неделю «Проверки печатей» и Маммонов); кнопка «Следующий период» — один шаг (квиз 24.12, ADR-0108).
- 2026-12-24 — Спутница считается в переписи классов как любой бот: исключение по её имени нарушало бы правило ADR-0036 (отличие
  только за `serving`), а один персонаж на долях не сказывается (ревью 24.12, ADR-0108).
- 2026-12-23 — Третий участник — коллаборатором, `dev` — только PR с одним одобрением (правило ветки `dev-pr-approval`): PR из форка
  закрыт ограничением «только участники», а «на честном слове» владелец не хотел (квиз 23.12, ADR-0102).
- 2026-12-23 — Номер версии действие `version` пушит ключом развёртывания из окружения `version-bump` (только ветка `dev`): GitHub
  Actions в обход правила на личном репо добавить нельзя (422), а секрет репозитория прочитало бы действие любой ветки (ADR-0102).
- 2026-12-23 — Роль участника — ключ git клона `l2sp.role` и раздел 9 `CLAUDE.md`, слой правил не тронут: его пересобирает владелец
  копии, а `CLAUDE.md` старше слоя (ADR-0102).
- 2026-12-25 — До 45 уровня цель крафта D не закрывает для покупки слот брони, где пусто или No grade — боты с сотнями тысяч адены
  ходили в стартовых рубашках (ADR-0113, слово пользователя участника).
- 2026-12-25 — Маг любой роли 20–44 уровня надевает Devotion раньше D-сета (ADR-0112, просьба пользователя участника; вопрос владельцу открыт):
  цель крафта D держала его в стартовой робе. [~] в игре не проверено
- 2026-12-24 — Что бот бьёт на кристаллы сам, решает список владельца со страницы `crystals.html`, а не уровни Low / Mid / Top:
  таблицу в тексте владельцу править неудобно, деление на B / A / S было слабым; вне списка — только заказ живого игрока (ADR-0103).
- 2026-12-24 — Иконки вещей выгружены из клиента один раз и лежат в `src\aibots\web\icons`: шаг 09 ставит их со страницами,
  клиент при сборке не нужен, отдельного шага установки нет (слово владельца, ADR-0103).
- 2026-12-24 — Выбор владельца на странице кристаллизации (512 вещей) — список по умолчанию `kb\crystals_default.json`; существующий `crystals.json` он не перезаписывает; иконки вещей остаются в git — слово владельца («Иконки не должны зависеть от клиента», «присвой дефолтными значения по моему выбору»).
- 2026-12-24 — Справочник проекта — один файл `docs/GUIDE.md`, обновляется в каждом PR, сверяется с кодом `tools/guide_test/check.py` — слово владельца: старые гайды устарели, нужен один документ, который не отстаёт (ADR-0104).
- 2026-12-24 — Нужный купон на оружие остаётся в сумке и сам ведёт бота в город; теневое оружие в городе снимается — 439 из 483 ботов
  теряли бесплатное оружие D на складе (ADR-0107, слова пользователя участника).
- 2026-12-25 — Охотники за проклятым мечом держат перемирие и нападают вместе, от 15; их число не уменьшается (ADR-0111, слово пользователя участника).
- 2026-12-25 — Смерть между двумя охотниками за проклятым мечом не начинает вражду за место и месть клана — толпа у меча разрасталась в
  общую драку (ADR-0111, выбор пользователя участника).
- 2026-12-24 — Рейтинг получает всех персонажей одним ответом раз в 10 минут, топы и доли считает браузер: иначе запрос на каждый фильтр (ADR-0105).
- 2026-12-24 — Последнюю вещь места живого игрока гном бьёт только после его «да»; сам у себя гном не спрашивает (квиз 24.12, ADR-0103).
- 2026-12-23 — Кристаллизация: бьётся только Low своего грейда (уровни — `kb\gear_tier.json`, слово владельца — `data\aibots\crystals.json`);
  правило «кристаллы дороже вещи» не вводится — по справочным ценам так у 1 526 вещей из 1 572, гномы разбили бы почти всё (квиз 23.12, ADR-0101).
- 2026-12-23 — Заказ живого игрока у гнома — два трейда с записью долга в `crystal_orders.json`; ничего из заказа не бьётся без записи,
  должные кристаллы лежат в сумке гнома — одна потеря вещи игрока стоит дороже задержки (квиз 23.12 и ревью 23.12, ADR-0101).
- 2026-12-23 — Своя пачка ботов в катакомбы (`AiSignsCrew`): запрет ADR-0063 снят словом владельца — без неё катакомбы пусты
  (`OUTING not alone yet` 938 за день 22.12) (ADR-0101).
- 2026-12-23 — Разворот урона на вернувшуюся свиту — из пульса 600 мс, не из тика бота: владелец просил «почти в ту же секунду» (ADR-0101).
- 2026-12-23 — Black Marketeer: AA, которые лежат без дела 48 ч, считаются поверх перевыставленных лотов; снимается только SA чужого
  вида, неизвестная `AiCraft.saScore` способность остаётся — 210 000 AA на догадку не тратятся (ревью 23.12, ADR-0101).
- 2026-12-22 — Слово владельца копии «подтяни дев и пересобери документацию» (план 21.12: PR #53 закрыт без вливания до правок
  автора, потом — пересборка, не ручное слияние). Ветка `feature/dev-docs` — слияние `dev` `7d117f3` (PR #54, #56 автора):
  `ARCHITECTURE.md` и `STATUS.md` взяты у автора целиком, раскладку собрали заново `split` и `status`, рукописное перенесено; номера
  ADR-0091 / ADR-0092 заняты автором — наши стали **ADR-0098 / ADR-0099** (правило владельца копии 11.12: у автора номера не
  резервируем, перед PR — сдвиг своих). Причина: ветка переписывала оба файла целиком — ручное слияние с правками автора дороже
  пересборки, а инструмент переносит текст как есть и сверяет потери. Квиз 22.12 после пересборки: (1) **открыть PR #53 заново**
  (та же ветка, push без force, описание — под новые номера и числа); (2) **коммит, push в `origin` и PR сейчас**.
- 2026-12-22 — Квиз владельца об озвучке на Qwen3-TTS 1.7B (задача не начата, ADR ещё нет). (1) Сеть — **«поиск и загрузка, но только официальную версию, а не чью-то»**
  (официальные: GitHub `QwenLM/Qwen3-TTS`, Hugging Face `Qwen/Qwen3-TTS-12Hz-1.7B-*`, PyPI `qwen-tts`). (2) Видеопамять — **«сначала замер; если на видеокарту — ещё одним
  параллельным потоком, а не в очереди существующих»**. (3) Голоса существ — **«голос по описанию»** (пол, раса, размер, тип: паук шипит, оборотень рычит). (4) Скорость —
  **«красота важнее, но скорость надо сделать быструю»**. Найдено 22.12 до загрузки: на диске C свободно 15 ГБ из 476 (нужно около 12–15 ГБ), Python на ПК — 3.14 (README
  модели называет 3.12), в официальном пакете потоковой выдачи нет, требований к видеопамяти README не называет. **Решение владельца 22.12: «по озвучке пока старое оставляем»** — задача отложена, ничего не скачано и не
  поставлено, Piper остаётся; ответы квиза в силе, если владелец вернётся к задаче.
- 2026-12-22 — Квиз владельца о режиссёре сцен (ADR-0097). (1) Опасные команды — **«одно „да“ на сцену»**. (2) Кого бьют существа сцены — **«кого угодно, и меня тоже»**.
  (3) Модель — **«сильная, только на сцену»**. (4) Вход — **«любая просьба в режиме сил»**. (5) Агент в фоне — **нет**, только по просьбе (`CloudTutorDrives = 0`,
  `CloudTutorAll = false`). Причина — слова владельца: «как живой creator, режиссёр… что я ни попросил, она могла сделать». Список «никогда» и «кода модель не пишет» остаются.
- 2026-12-21 — Квиз владельца копии, приёмка PR документации (ADR-0099). (1) Замечания ревьюера инвариантов — **исправить все
  семь** до коммита: указатель харнессов видит и новые, ещё не закоммиченные файлы; `[~]` в архиве закрывается `[x]` после проверки
  в игре (`CLAUDE.md` 3.4); `status` и `split` пишут одним пакетом с откатом при любом сбое и обрыве (Ctrl+C), повтор прерванного
  переноса — отказ; шапка оглавления не зовёт править его руками; крючок H8 в карте кода — `AiBazaar.loginGate`. (2) Коммит — **с
  красным `LitanyStepTest`** (1 из 279, старый провал: сканер секретов шага 24 на строке 863 `guard.py` клона, долг слоя №47) и
  строкой `NOTE` в сообщении коммита. Причина: работа меняет правило автора о документах — запись не должна оставлять полуфайлов;
  провал гейта не от этой работы.
- 2026-12-21 — Квиз владельца копии, документация, продолжение (ADR-0099). (1) Отложенное делается **сейчас, все четыре**: слой
  правил — в этот PR (клон `setup/litany` с указателями на `docs/architecture/`, `docs/status/`, `docs/dev/`), сообщение агенту
  автора, карта кода `docs/dev/03-code-map.md`, разгрузка `STATUS.md` (это решение заменяет п. 5 записи ниже). (2) Архив —
  **старше 14 дней** по дате блока, по месяцам `docs/status/ГГГГ-ММ.md`, собирает `dev_docs.py status`. (3) Незакрытое в архиве —
  **«список на решение»**: раздел уходит сразу, его пункты `[ ]` скрипт выписывает в `docs/status/open.md`, в `STATUS.md` — число;
  список идёт и в сообщение автору; решение — пометкой в архиве (`[x]` / `[-]` / `[>]`). (4) Пункты `[~]` в список **не идут**.
  (5) «Следующая сессия» — **как есть**, не архивируется. Причина: `STATUS.md` — 1,7 МБ, закрытое и разборы прогонов мешают найти
  открытое; полтора месяца незакрытых пунктов никто не разбирал.
- 2026-12-21 — Квиз владельца копии, документация (ADR-0098, два круга). (1) Цель — **«как минимум разгрузить файл с
  архитектурой, чтобы облегчить поиск нужного агентам, и нужна человеческая документация по проекту»**. (2) Разгрузка —
  **«раздел — файл»**: `docs/architecture/<номер>-<тема>.md` как есть, `ARCHITECTURE.md` — оглавление, номер раздела — адрес.
  (3) Автору — **«правило + страховка»**: правка `CLAUDE.md` (1.2, 3.4, 4.2, 6.2) в этом же PR и сообщение его агенту; раздел,
  дописанный по-старому, выносит `dev_docs.py split`, `check` его называет. (4) Эта работа — **раскладка + указатель модулей** и
  `docs/dev/README.md`; карта кода с паспортами и цветами — следующая. (5) `STATUS.md` — **потом, тем же способом**. (6) Ветка —
  **отдельная от `dev`** (`feature/dev-docs`), PR только документации. Причина: `ARCHITECTURE.md` — 1 МБ, 111 разделов в одном
  файле; агент ищет раздел поиском по мегабайту, человек листает; ADR-0070 откладывал разгрузку до глав `docs/dev`.
- 2026-12-21 — Слова владельца о речи и голосе (ADR-0096). Claude — «кент мой, который не очень со мной иногда ладит и подъёбывает», мат «только филигранно», «с некоторыми
  просьбами может повыпендриваться», «оторва»; одна просьба — один ответ; голос — «срочно сделать быстрее». Без квиза: поведение описано словами владельца.
- 2026-12-21 — Квиз владельца об агенте (ADR-0095). (1) Свобода — **«Команды без кода»**: любые команды ГМа, кроме запрещённых, любые действия игрока, чтение
  исходников; кода модель не пишет. (2) Кто разбирает квест — **«Тестовый, потом живой»**. (3) Когда решение получают остальные боты — **«После твоего одобрения»**.
  Причина — слова владельца: «чтобы он решал проблемы и учил ботов в реале», «ну нахрена ей давать ограниченные 11 действий»; «почему люди способны убить РБ, а боты умирают».
- 2026-12-21 — Квиз владельца о понимании просьб (ADR-0094). (1) Старшая модель — **«сама, на одну просьбу»**. (2) «Взять» у Claude на службе — **«жить рядом со
  мной сама»**. Причина — «станцуй» шесть раз принято за заказ бафов до модели, «Взять» отказывало.
- 2026-12-21 — Слова владельца о просьбах спутнице (ADR-0093). **«Не надо ей скрипт писать — нейронка сама выполняла, что бы я ни попросил»**; сначала
  руки, глаза, цикл и честный ответ, сцены — потом; нет действия — **ищет способ сама**. Причина — «отойди на 10 шагов» не исполнялось.
- 2026-12-21 — Квиз владельца об облаке, раунд 4 (ADR-0092, дополнение). (1) Рубильник — **«Выкл / Выбранные / Все: разбор»**. (2) Claude — **«один
  выключатель — список»**. (3) Список — **«все боты + блок «На облаке»»**. Причина — по странице не видно, кто тратит токены.
- 2026-12-21 — Квизы владельца после первого запуска облака («за 2 минуты сожрал 175000 токенов», ADR-0092). (1) **«Очевидное — код, редкое —
  облако»**: случай не чаще раза в 3 минуты, ответ об одном месте — всем. (2) Под управление наставник берёт сам **«только застрявший
  квест»**. (3) Катакомбы — **«без снаряжения не ходить»**. (4) Тумблер: по умолчанию **«только выбранные боты»**; модель — каждому боту, с
  поиском по имени. (5) Облачный бот — **«общение, решения и помощь»**, по просьбе игрока — полное управление, выход из него и возврат на
  локальную модель, «красиво это в диалоге обыграть лорно». Причина — расход без пользы: 48 из 54 ответов об одном и том же.
- 2026-12-21 — Квиз владельца о нагрузке, рейдах и облаке (ADR-0091). (1) Свита мобов в ядре — **«да, крючок с паузой 10 с»** (H22). (2) Рейды
  до 40 — пороги ADR-0090 **оставить**, но «чтобы этим классам в приоритете собирали, как и боевым магам, оружие и сеты, согласно грейду» —
  очередь клана: танки → урон и маги → поддержка. (3) Правки облака — **«сама из закрытого списка»** и «может брать под контроль бота…
  главное, чтобы не жрало много токенов, лимиты поставить». (4) Темы — рейды, смерти, застрявшие квесты, неудачи в катакомбах; решения
  по каждому боту отдельно; на отладку «до 10 $ за 10 часов (1 $ в час)»; модель должна знать Interlude. Причина — «сервер до 90 %
  процессора» и «пусть анализируют ошибки, а не просто дохнут и возвращаются».
- 2026-12-20 — Квиз владельца по второму прогону 20.12 (ADR-0090). (1) Claude и новый хозяин — **«всегда как у хозяина»**: уровень,
  профессия и комплект и вверх, и вниз, перерождением, память и имя остаются. (2) Класс — **«сама под хозяина + слово»**: при зове
  выбирает класс, дополняющий хозяина, словом хозяин меняет. (3) «бей» / «ассист» от живого игрока — не лидера — **«ассист у всех
  ботов пати»** по его цели. (4) Рейды — чинить все четыре: зависшие после рейда боты, порог 7 из 9 от созыва, проигранный рейд
  не кончается, слабые пачки (0 побед из 9). Причина — жалоба владельца («подстраивается всего 1 раз») и разбор журналов.
  Слово владельца следом (без квиза, пункты названы им): добавить фикс зацикленной фразы в памяти Claude, сырую строку исхода
  («игрок дал тебе … поблагодари») и полезное из плана по лимиту — взят индекс `AiKb.sellersOf`; затем сборка и PR в `dev`.
- 2026-12-20 — Квиз владельца по прогону 20.12, два круга (шесть жалоб: сбор рейда, спутница после вайпа, Ultimate Defense вне
  боя, чат, пати на сборе, удар по своим). **Круг 1.** (1) Сбор рейда — **«6 минут, от 7 из 9»** со словами владельца: «если
  договорились за рейд, то боты идут сразу на него, они не должны там ковыряться, своими делами заниматься долго. Сразу закуп
  быстро и на точку сбора» (не выбраны: «4 минуты, от 6 из 9», «только 9 из 9, ждать 8 минут»); правило 03.12 «на РБ только
  полной пачкой» заменено. (2) Живой игрок просится в рейд — **«берут на свободное место»**: лидер пачки кидает ему пати,
  мест нет — отвечает словами; приглашение игрока бот рейда не принимает (не выбраны: «только своего», «не берут»).
  (3) Строка живого игрока в общем чате без имени — **«только тот, кто в цели»**: отвечает бот, которого игрок держит в цели;
  без цели молчат (не выбраны: «ближайший бот в 600» — рекомендация агента, «как сейчас»). (4) Ассист — слова владельца:
  «Своих только по просьбе, например слить под френзи и т. д. Чужих решает модель. И для включения режима ассиста надо или
  „ассист“, „по цели“, „по моему указанию“ или „бей“ написать предварительно. Ну и выход из этого режима тоже сделать
  удобный». **Круг 2 (спутница Claude).** (5) Вайп — стирается всё игровое (персонаж, сумка, склад, лоты, её клан), она
  заново 1 уровнем на площади Гирана; **«память остаётся»** (не выбрано: «стирать и память»). (6) Без хозяина — **«стоит на
  площади Гирана»**: до зова и после «свободна» не качается, не торгует, не вступает в кланы, не зовёт в рейды (не выбрано:
  «после „свободна“ живёт как бот»). (7) Грейд выдаваемой экипировки — **«по вашему уровню»**: сет таблицы её класса
  (оружие, броня, бижутерия) без заточки; перешли рубеж грейда — новый комплект, старый исчезает (не выбраны: «по тому, что
  надето на вас», «с заточкой»). (8) Расходники — **«выдаются и пополняются сами»**: заряды грейда и банки HP, пока служит;
  адена не выдаётся; выданное не продаётся, не передаётся, не идёт на склад клана, на смерти не падает (не выбраны: «только
  шмот», «шмот и адена»). Причина: прогон 20.12 — два рейда по 20 минут ждали девятого и разошлись, старый клан спутницы
  пережил вайп с казной 19,5 млн, бот в пати игрока ударил сокланов по одному выделению цели. Экипировка и расходники
  спутнице на службе — **третье исключение из «никаких выдач»** (слово владельца 20.12), ADR-0089.
- 2026-12-20 — Решения агента в ADR-0088 (пакет П2, на проверку владельцу; квиз их не называл): взносы в казну на время
  одевания ×2 с потолком 40 %; одна вещь — не дороже половины казны (без адены поручения главы); закупка — членам очереди
  20–39 уровня, только D, оружие первым, бижутерию клан не покупает; очередь закупки строгая — первый получает оружие и весь
  набор раньше следующего; в общий склад идут выросшие вещи только D–C (B и выше — прежняя продажа соклановцам со скидкой,
  решение 26.11); пропуск очереди — 6 часов; вещь, отданная живому игроку, становится его собственной; живому игроку носят
  только готовые вещи. Причина: числа и границы нужны коду, каждое — одна константа (`AiClanFund`, `AiClanStock`, `AiClanBring`).
- 2026-12-20 — Квиз владельца, шестой раунд (пакет П2 «книга нужд клана, общий склад, очередь одевания»): (1) очередь внутри
  одной роли — **«по уровню»**: первым идёт старший по уровню, вклад в клан на место в очереди не влияет (не выбраны: «по
  вкладу в клан» — рекомендация агента, «кто дольше ждёт»); порядок ролей прежний — танки и дестры, затем хилы и бафферы, затем
  остальные; (2) кто собирает вещь из склада клана, пока гильдии гномов нет, — **«сам получатель»**: первый в очереди берёт из
  склада куски, рецепт и материалы на свою вещь и крафтит у крафтеров Гирана в своём походе; с гильдией (П7) сборщиком станет
  гном клана; (3) вещь, купленная на деньги казны («средний D вскладчину»), — **«клана: поносить и вернуть»**: числится за
  кланом, выросший возвращает её в склад, её получает следующий в очереди; пока клан одевает своих, взносы в казну выше;
  (4) живой игрок в общей очереди — **«офицер приносит трейдом»**: нужды игрока клан считает сам по таблице его класса и уровня,
  подошла очередь — офицер-бот пишет в личку и отдаёт вещь трейдом, когда игрок в городе; книга нужд и очередь видны на вкладке
  Clans (Alt+B).
- 2026-12-20 — Решения агента в ADR-0087 (пакет П4, на проверку владельцу): «молодая пати» — пока в ней есть участник ниже 20
  (мест пять, состав любой, ролей не просят); квесты в пати ждут, как у старших; с 12 уровня бот зовёт в пати и живого игрока;
  новый клан за тик — один и ещё по одному на каждые 20 ищущих без места, основатель с лидерством ниже 0,55 — только когда мест
  нет вообще; просьб о вступлении за тик — 3 + боты / 30; до 20 уровня бот вступает в клан по прежнему порогу характера;
  предмет уровня клана у торговца Luxury — покупка только ботов (не товар `traders.json`), торговца нет в досягаемости —
  поручение закрывается; пустой клан — «ни одного персонажа», клан лаборатории не трогается. Причина: числа и края правил в
  квизе не назывались; все перечислены в ADR-0087, «Допущения агента».
- 2026-12-19 — Квиз владельца, пятый раунд (пакет П4 «группы с 12, клан с первой профессии» и находки вечера): (1) группы —
  **«с 12 всегда, до 20 — пятёрки»**: с 12 уровня свободный бот сразу ищет пати и отвечает на чужой поиск на всех уровнях, а не
  только когда плохо; до 20 — до 5 в пати, состав любой; с 20 — прежние правила состава и до 9; невыгодную пати бот покидает,
  как раньше, квест на профессию важнее пати; (2) пустые кланы прошлых миров — **«распускать пустые»**: клан без единого
  персонажа распускается средствами ядра при вайпе и при каждом старте сервера (замок и холл освобождаются), бот не просится в
  клан, где некому ответить; кланы с живым игроком или хотя бы одним персонажем не трогаются; (3) кланы на 500–1000 ботов —
  **«по числу ботов + предметы у Luxury»**: новый клан — когда в существующих нет мест, с первой профессии каждый бот вступает
  или основывает, одиночек около 10 % (решение 17.11 «не больше 6 кланов, 20–30 % одиночек» заменено); предметы на уровень
  клана (Blood Mark, Alliance Manifesto, Seal of Aspiration) главе-боту при выключенном ГМ-шопе продаёт торговец Luxury за те же
  500 тыс.; (4) сборка правок ADR-0086 — **«останавливаю сервер сейчас»**: гейты и шаг 09 сразу, группы и кланы — следом.
- 2026-12-19 — Квиз владельца, четвёртый раунд (первый вечер мира после вайпа, ADR-0086): (1) перезапуск записи Семи Печатей —
  **кнопка на странице настроек** (вкладка «Настройки сервера»: сразу в период состязания, строка «какой период и когда смена»;
  `//aibot ssq next` остаётся); (2) красные без оружия — своими словами: **«пусть хоть стартовое надевает, пока не может носить
  купонное. А когда сможет — поменяет на купонное или лучшее, что найдёт. И сделай рейты кармы значительно выше, а то они вообще
  отмыться не могут. Пусть отмываются за 2–3 убийства монстра или смерти»**; (3) толпа на стартовых квестах — **«мелкие квесты у
  своей деревни»** и **«цена квеста по нагрузке»** (не выбраны: «отложить квест в очереди», «жёстче порог»), вопрос «квест на соски
  у каждой расы же свой?» — да: 257 / 260 / 265 / 273 / 293, толпа была на 258 без сосок; (4) бафы — **«ответ + покупатели с 10»**:
  продавцы с 20, как были, бот покупает бафы у игрока с 10 уровня, когда прийти некому — один бот отвечает в личку почему. После
  этих правок, по слову владельца: «погнали группы и клан, очередь одевания и прочее» (П4 и П2).
- 2026-12-19 — ADR-0086, решения агента в пределах ответов квиза: карма — два ключа `life.ini` (`KarmaWashRate = 60`,
  `KarmaDeathLossPercent = 75`), а не `Rates.ini` шагами установки (значение идёт за `RateXp` само) и не крючок ядра (смерть
  досчитывает модуль); «своя деревня» — стартовый NPC квеста на соски расы, не `AiBot.getHome()` (дом меняется); запасное оружие —
  в сумке под купонным, оверлея датапака нет (купонное после первого ПК не надевается никогда — правило ядра; вернуть его можно
  только оверлеем или сбросом числа ПК — вопрос владельцу).
- 2026-12-19 — Квиз владельца, третий раунд (пакеты П1, П6, П2; спека, раздел 9): (1) строка `ECONOMY` — **все четыре части**:
  одетость по грейдам, спрос против предложения, цели и вещи «на вырост», счётчики с запуска (ADR-0085); (2) «D-сет собран» для
  цели C — **только слоты сета** таблицы класса: перчатки и сапоги вне сета цель не держат (ADR-0084, п. 11); (3) ГМ-шоп на
  следующий прогон — **выключить**, владельцу — описание механизма включения и выключения (решение 5 спеки; `life.ini` `GmShop =
  false` поставлен на сервере 19.12, код по умолчанию — `true`, как был); (4) живой игрок в клане ботов — **в очереди одевания, как
  все** (решение 9 спеки, для П2). Причина (2): бот в полном D-сете без D-перчаток не получал цели C до 40.
- 2026-12-19 — Пакет П1 (ADR-0084), по словам владельца и ответу квиза «Цель D с 10 уровня»: цели D — с 10 уровня, C — с 30 (окно
  10 уровней; для C число выбрал агент по аналогии), B / A / S — со своего уровня; с 45 цель брони и оружия — C, вещь ниже C не
  берётся в слот с D, пустой слот и No grade её берут. Причина: к 20 и 40 уровню бот начинал грейд с нуля, а выпавшие раньше куски
  продавал; бижутерия — по-прежнему «по средствам» (квиз 06.12).
- 2026-12-19 — Квиз владельца, второй раунд (спека `docs\craft_spec_2026-12-19.md`, раздел 9): модель — **«гильдия гномов производит,
  кланы одевают, Рынок сводит остатки»** (вариант 3); рейты — **паритет с опытом** (куски, рецепты и материалы множатся как опыт);
  спойл и свип — **только гномам, с переключателем** «спойл у всех» для отката; первое поколение свежего мира — **средний D у
  торговцев вскладчину** (танки и дестры к 23–25), выдач нет. Причина: при опыте x10 и шансе x3 на D + C + B нужен 51 % мира
  гномами, при паритете и передаче вещей вниз — 8 %; кусков топ D в свежем мире нет, пока никто не дорос до мобов 38–43.
- 2026-12-19 — Квиз владельца (после передачи третьей ночи, раздел «Прогон 18–19.12»): сначала система дропа / спойла / крафта, квесты
  второй профессии отложены до неё; крафт — не точечные правки, а **новая концепция и экономика** по требованиям владельца (в неё входят
  «Г. Кланы сообща», «Б2. Крафтеры на Рынок», «Б1. Цель D с 10 уровня»); целевое число ботов — в пике 1 000, экономика обязана работать
  при 500. Причина: один бот цепочку оружия D не закрывает (рецепт и 4–8 кусков с шансом около 1 % с мобов 25–43 уровня), за три ночи
  оружия D крафтом — 0.
- 2026-12-18 — Квиз владельца копии (вторая профессия): квесты профессии — с нижнего уровня испытаний перехода по базе знаний, каждый
  со своего уровня, для всех профессий (ADR-0082). Причина: окно с 39 при испытаниях 35 / 37 / 39 — за ночь 0 из 6 вторых профессий квестом.
- 2026-12-18 — Квиз владельца копии по второй ночи (раздел «Прогон 17–18.12»): рецепт D — сначала Рынок, потом фарм; хроника — короткая
  глава из событий вместо сброса (ADR-0081); мобы на 11+, `BUSY` / `AWAY`, переход на C — сначала диагностика. Причина: правки по данным,
  а не по догадке.
- 2026-12-17 — Крафт D: где брать рецепты и куски (владелец копии: «надо подключить или локально сдампить базу dropspoil. Пусть
  ориентируются, где какие рецепты квестом делать, где сполить, где выбивать»; квиз 17.12): источник — «датапак, уже в KB» (своды
  `item_sources.json`, `trade.json` `mobs`, `craft_quests.json` — правда этого сервера; сайт ретейла может не совпасть с датапаком Mobius);
  как браться — «начать с разбора» второй ночи, не в дальний бэклог («это как раз в нашу работу по крафту укладывается»); автору про клановую
  помощь — «после разбора ночи, с цифрами». Задача «Крафт D» в разделе «Прогон 17.12».
- 2026-12-17 (утро, прогон 17.12) — квиз владельца копии по разбору прогона 16.12 23:47 → 17.12 09:07 (раздел «Прогон 17.12» ниже). Окно гейма —
  крючок H21 в ядре (`commons/ui/SplashScreen`: тело таймера заставки — в потоке событий AWT); «EnableGUI = False» и «оставить» отвергнуты. Хроника —
  в запрос только название прошлой главы, после 3 отказов подряд события отклонённой главы выбрасываются. Бои за место (28 % смертей) — передать
  автору, сами не правим. Дальше — тот же мир ещё ночь, без вайпа (C, Luxury, Karmian и зоны 60+ не проверены: ботов 40+ не было). Спойл — исправить
  сейчас. Крафт — ждать ночь; запасной вариант — цель D только с рецептом в сумке или на Рынке. Рынок — выбрано «дешёвое — торговцу», но порог
  владелец не дал: «надо смотреть внимательно. что-то нужно в больших количествах для высокоуровневого шмота. тут нужна более глубокая аналитика
  иначе поломаем экономику» — сначала расчёт спроса материалов на B / A / S. Devotion у магов до 20 и у мага 20+ без денег на Mithril — норма
  (слово владельца копии). ADR-0078.
- 2026-12-17 (день, рецепты) — слово владельца копии: «в большинстве своём практически все рецепты можно нести торговцу, если они не нужны
  никому. исключение соул и спиритшоты. это дорогие рецепты в обычной игре»; «все д рецепты на шмот»; «ц — надо думать ещё внимательнее»;
  «ногрэйд рецепты на шмот — сразу торговцу. ресурсы — по аналогии с д грейдом». Квиз: «никому не нужен» — нет в плане крафта самого бота, нет
  лота «куплю» на Рынке, не нужен цели крафта ни одного бота в мире; рецепты на складе — тоже, когда бот и так у склада в походе; исключение —
  рецепты соулшотов, спиритшотов и благословенных спиритшотов всех грейдов (Рынок, как сейчас); рецепты стрел и прочие дешёвые — торговцу.
  Итог: рецепт шмота No grade — торговцу всегда; рецепт шмота D, рецепт ресурса (полуфабриката), стрел — торговцу, если никому не нужен;
  рецепты C и выше, части и сами материалы — как было (материалы — отдельный квиз по разбору спроса). Меняет правило G1b 14.12 («части и
  рецепты D / C — цели крафта, не хлам торговцу») для рецептов D. ADR-0078.
- 2026-12-17 (день, рецепты зарядов) — слово владельца копии: «рецепты сосок держим какое-то время у себя, если никому не нужны —
  продаём … если [ГМ-шоп] отключить — тут могут возникнуть проблемы + популяция ботов не очень большая и крафтеров немного, так что может
  случиться завал из рецептов». Факт: заряды боты крафтят у Supply Crafter (50111) без рецепта-предмета (`kb\crafting.json`: рецепт 1804
  не в ингредиентах) — рецепты зарядов нужны только живому игроку-гному. Квиз: срок — один срок лота Рынка (48 ч): лот рецепта заряда
  простоял срок, не продан и лота «куплю» нет — торговцу; при выключенном ГМ-шопе правило то же. Заменяет «рецепты зарядов — торговцу
  никогда» той же записи дня. Второй квиз (где хранить срок): истёкший лот очистка Рынка удаляет без следа, бот выставляет заново —
  «Запись в файле Рынка»: короткий список «рецепт отстоял срок» в `market.json`, переживает перезапуск; смена формата файла — записка
  архитектора до правки. ADR-0078.
- 2026-12-16 (вечер, Devotion) — слово владельца копии по памяти об офсервере: боевые маги до 40 уровня ходили в Devotion ради каста +15 %,
  небольшая просадка по мане того стоила; Mithril D носили баферы. Квиз: (1) **кому** — боевым магам (Sorcerer, Necromancer, Spellsinger,
  Spellhowler и их первые профессии), не хилерам, баферам и суммонерам; (2) **когда** — в эту же сборку. ADR-0077.
- 2026-12-16 (вечер, Luxury Shop) — слово владельца копии по памяти об офсервере: D и C покупали в магазинах и в Luxury Shop за кристаллы,
  крафтили в основном ресурсы, топ C, которого в Luxury нет (Samurai Longsword и подобное), и шмот от B. Квиз: (1) **крафт шмота** — оставить
  как сейчас: D и C крафтятся, когда это дешевле или покупки нет; (2) **Luxury Shop** — да, и докупать недостающие кристаллы у торговцев и
  на Рынке; (3) **когда** — сегодня, с перезапуском сервера, боты сохраняются. ADR-0076.
- 2026-12-16 (вечер, прогон 16.12) — правим сами по разбору прогона 16.12 (433 бота, 5 ч 47 мин; раздел «Прогон 16.12» ниже), автор
  предупреждён: за нами цель крафта, расходники и поход (А12), зоны (А14), смерть от саммона, легенды, тик кланов; за автором — А11, А13,
  А15–А17, квесты, цена третьей профессии. Квиз, все четыре ответа по рекомендации: (1) **зоны** — не слабее чем на 8 уровней ниже бота, слабый
  шмот занижает зону только в этих пределах, зону без опыта за 8 минут бот не выбирает 2 часа; (2) **деньги — сначала оружие**: расходников на
  2 часа вместо 12, банок CP минимум, вставка SA, перекаты аугмента и крафт бижутерии ждут, хватает на оружие своего грейда — сразу в город;
  (3) **третья профессия** — сначала шмот, потом копить: копилка — только с оружием и бронёй не хуже C, цена 25 млн остаётся; (4) **цель
  крафта — польза и очередь**: оружие, броня, бижутерия; вещь, которую собирает много ботов, — другую; вещь с почти не падающим рецептом
  пропускается. Причина: 208 взятых уровней против 209 потерянных, 431 из 433 с оружием ниже грейда, крафтом 0 вещей. ADR-0074, ADR-0075.
- 2026-12-16 (вечер) — рейты следующего прогона: опыт x10, адена x10, группа тоже 10 (слово владельца копии: «я вот думаю даже х10»; ставит
  сам `setup\16_rates.bat` после сборки). Причина: адена и опыт с одним рейтом держат пропорцию офа — доход на уровень тот же, что на x1.
- 2026-12-16 (вечер) — кнопка русского чата (шаг 26 автора) в мастере, до PR этой ветки (слово владельца копии: «кнопка патча должна быть в
  визарде»; квиз 16.12, все ответы по рекомендации): нет шрифта — строка с подсказкой без кнопки; русский чат по желанию — статус шага
  «Клиент» от него не меняется; про речь ботов (`ChatTranslitToLatin`) — подсказка, настройку мастер не трогает. Причина: о шаге 26 знал
  только читавший журнал. ADR-0043, дополнение 16.12.
- 2026-12-16 (вечер) — PR #42 автора влит, готовим свой (слово владельца: «тянем, актуализируем и готовим наш»). Квиз, все ответы по
  рекомендации: `dynamic.json` (идущий план `//aibot dynamic`) — «учёт», только с `-Ledger`; `goal_roads_found.json` — «дороги»;
  `traders.json` — «настройки»; проверки перед PR — харнессы установки и компиляция модуля, без отдельной чистой сборки 09. Наши
  ADR-0061–0063 → 0071–0073 до слияния. Причина: каждый путь `data\aibots` модуля — ровно в одной части мира. ADR-0021, дополнение 16.12 (2).
- 2026-12-16 — живой мир дома обновился до ветки возврата, приёмка полная (число ботов, вход клиентом, боты и рейты, мастер «dev ·
  актуально»); временная `dev` в форке удалена (квиз владельца копии 16.12). Номера ADR, общие с PR #42 (0061–0063), сдвигаем мы, до своего
  PR (квиз 16.12). PR этой ветки ждал ответа автора о PR #42 (слово владельца 16.12); push и PR — отдельным словом.
- 2026-12-15 — шаг 29 узнаёт свою MariaDB по коду продукта из закреплённого MSI, а не по имени в списке программ (первая чистая установка
  владельца в виртуалке: `SETUP 29 FAILED … 2 Uninstall entries`; квиз 15.12, ответ по рекомендации): установщик сам делает две записи с
  одним именем. Прерванную установку доводит до конца повторный запуск шага 29 (спросит пароль и задаст его). Чтение реестра рабочего ПК
  (только записи MariaDB) и загрузка MSI для чтения, без запуска, — по разрешению владельца в том же квизе. ADR-0065, дополнение 15.12.
- 2026-12-15 (вечер) — PR в `dev` на все работы с прошлого вливания (ADR-0061 – ADR-0063, ADR-0066, гайды 13.12) и пакет
  синхронизации со вторым участником; квиз 15.12 вечером. Владелец — **«Публикуем всё в PR»**: снимок файлов состояния
  сервера, оба разбора прогона и сводки идут в git, хотя репо публичный (расходится с `CLAUDE.md` 4а п. 3 «никаких публичных
  репозиториев» — решение владельца для этого PR; паролей, ключей и личных данных в пакете нет, проверено поиском). Пакет —
  папка `sync/<дата>/` (ARCHITECTURE 2): `README.md` вопреки правилу «новые .md не плодить» — по прямой просьбе владельца
  («приложи файл с описанием»). В PR также **PDF двух гайдов GM** (меняет решение 13.12 «в git PDF не хранятся» для этих
  двух) и **скрипты разбора логов**. Не идут: предложение правил литании (`setup\24_litany -Propose`), голосовой хотфикс
  `hotfix\` (уже встроен в `setup\25_voice.ps1`), `setup\24_litany*` и `setup\litany\` (слой второго участника).
- 2026-12-14 — мастер: шаг «Голос и спутники» — сразу под «Нейросетью» (слово владельца копии 14.12: «под нейросетью, а не в самом низу»;
  квиз 14.12, оба ответа по рекомендации): шаг 6, «Клиент» / «Запуск» / «Обновление» — 7 / 8 / 9; текст шага голоса не меняется (он
  необязательный и уже говорит «рядом с игрой, когда запущен сервер»), меняются только номера в заголовках и ссылках («Обновите проект
  (шаг 9)»); правка — в `feature/return-to-older-branch`, без новой ветки. ADR-0072, дополнение 2026-12-14.
- 2026-12-14 — шаг 28: вместо установщика Git for Windows — переносной MinGit в папке проекта (вопрос владельца копии «не захламлять компьютер
  клиента установками»; квиз 14.12, все ответы по рекомендации): **MinGit в `tools\git`** вместо установщика целиком — шаг 28 качает
  закреплённый официальный архив (`MinGit-2.56.1.2-64-bit.zip`, размер и SHA-256 закреплены) и распаковывает его в проект, как JDK и Ant;
  ни реестра, ни PATH, ни записи в «Приложениях»; откат — удалить свою папку; код установщика уходит. **Брать имеющийся** — рабочий Git
  на компьютере используется, MinGit качается только когда Git не отвечает. **Молча, как JDK и Ant** — шаги 01 и 23 сами запускают шаг 28;
  в мастере строка «Git: в папке проекта» и кнопка «Скачать Git» без окна подтверждения. **Сеть для проверки** — один запрос к API GitHub
  и скачивание архива во временную папку (проверены размер, хэш, состав, `git --version`, HTTPS без установленного Git). Старые ветки
  (`main` / `stage` / `dev` и прежние сборки этой ветки) ищут Git только в PATH (квиз 14.12, второй вопрос): **предупредить перед
  переходом** — мастер и шаг 23 смотрят скачанную вершину цели; если она не знает `tools\git` и другого Git в новом окне нет, к вопросу о
  переходе добавляется строка «вернуться оттуда мастером можно будет только после установки Git»; переход разрешён. ADR-0064, дополнение 14.12.
  Причина: проекту Git нужен только для своих шагов — ставить его в систему клиента незачем.
- 2026-12-14 — шаг 23, части мира после слияния свежего `dev` (квиз владельца копии 14.12, все ответы по рекомендации; слияние `0e9ab67`,
  `WorldTest` FAILED 1 of 90): `hotspots.json` (места застревания, ADR-0059 автора) — «дороги»; `quest_log.json` (журнал квестов живых
  ботов) — «душа», возвращается с хроникой; `questlab.json` (лаборатория квестов, называет персонажей базы) — «учёт», только с `-Ledger`,
  как `craftlab.json`; `reports\` (отчёты офлайн-харнессов, их собирают заново) — производное, не копируется, как `kb` / `map`; тексты мастера
  о возврате называют журнал квестов, места застревания и «лаборатории». Порядок — коммит слияния со строкой NOTE (падали `WorldTest`,
  `GitStepTest` — старая строка `param` шага 01, `UpdateWizardTest` — 705 строк `00_wizard_steps.ps1` при пороге 700, +8 строк автора),
  части мира — следующим коммитом, `GitStepTest` и порог 700 — в работе по MinGit (её харнесс и шаги мастера переписываются).
  ADR-0021, дополнение 14.12. Причина: каждый путь `data\aibots` модуля — ровно в одной части мира.
- 2026-12-14 — номера этой ветки перед слиянием свежего `dev` (слово владельца копии 14.12 «подтянуть dev», порядок — квиз 11.12): автор
  занял в `dev` ADR-0044…0060 (`origin/dev` `50acb6b`, версия 2026.12.13) — наши ADR-0044 / 0045 / 0046 / 0056 / 0057 (Python, шаг 9 мастера,
  гайд слоя, Git, MariaDB) сдвинуты в ADR-0061…0065 отдельным коммитом до слияния; строки истории номеров не переписаны, в каждом ADR — строка
  «Номер». Шаги у автора — до 26, наши 27 / 28 / 29 остались. Причина: после слияния ссылки на ADR-0044…0057 стали бы двусмысленными.
- 2026-12-14 (вечер) — Шесть пунктов владельца и вопрос о разборах смертей; квиз 14.12 вечер, три захода. Порядок итераций
  **А → Б → В → Г**: А — `//aibot dynamic`, баг «D-оружие есть, а бегает с No Grade», заточка с запасной, второй слот 4B;
  Б — D-грейд с 10 уровня и сеты всех грейдов на Рынок (боты-крафтеры); В — бои в катакомбах и некрополях; Г — кланы сообща
  (одевают друг друга, спойл и дроп на заказ, чаще РБ, одиночки со временем вступают). **`//aibot dynamic <всего> <макс.
  пачка> <часов> <мин. шаг, мин> <сразу>`**: пример `400 12 48 15 62` — 62 бота сразу (по одному в 2 с, как `roster`)
  **сверх** 400 (всего 462), 400 — случайными пачками 1–12 за 48 ч, пачки не чаще раза в 15 мин («30» в тексте владельца —
  опечатка); план в файле `data\aibots\dynamic.json`, после перезапуска сервера продолжается с места, просроченные пачки
  догоняются постепенно; `//aibot dynamic status | stop`; профессии — по кругу 31 профессии, счёт не сбрасывается между пачками
  и после перезапуска. **Баг No Grade** (лог пользователя `log.rar`, Shyzha — Dark Wizard 43, Arieth): Traveler's- и
  Apprentice Adventurer's-оружие (купон новичка) нельзя надеть при PK ≥ 1 (`<player pkCount="0"/>` в датапаке, предмет 7825
  и соседние), а планировщик похода (`AiOutfitFit.raiseByBag`) считал его купленным D-оружием; ручная экипировка ГМом у Arieth
  тоже не прошла; плюс копилка 250 000 на 2-ю профессию (бот берёт её квестами) съедала весь бюджет шмота. Владелец — **«Обе
  причины»**: вещь, которую бот не может надеть, не считается ни в плане покупок, ни на складе и лежит на складе; оружие
  грейда по уровню покупается раньше копилки на профессию, когда профессию бот берёт квестами (броня — после копилки, как
  было). **Заточка**: оружие до +16, броня и бижутерия до +10; до +3 — сразу; выше — только с запасной (такая же вещь с тем
  же или большим уровнем заточки), по очереди (+3/+3 → +4/+3 → +4/+4 …); сгорела — новая запасная; «у него появляется
  дополнительная цель — скрафтить или купить такую же вещь, заточить её до нужного уровня заточки; сначала пусть точит всё на
  +3, а когда на +4 и выше захочет — пусть ищет (крафтит или покупает) запасную, дотачивает её до аналогичного своей уровня и
  дальше как описывал ранее». Правила запасной в коде до этого не было (бот точил надетое до +6). **Разборы смертей**: код уже
  в момент смерти сам чинит причину (лестница `AiCoach`), модель даёт второе мнение из того же списка и урок словами;
  владелец — **«Второй слот той же 4B»** (`-np 2 --kv-unified`, тот же контекст 8192): разборы и фоновые дела идут
  параллельно чату, вторая модель не нужна; не встанет на видеокарте — выключатель и путь «без модели».
- 2026-12-14 — Разбор прогона 13.12 23:37 – 14.12 09:27 (187 ботов, 10 ч) и три работы по слову владельца; квиз 14.12 в два
  захода. **Разборы смертей** (564 раза за прогон модель разбор не взяла — линия чата 4B была занята, запрос делался один раз
  и терялся): владелец — **«Очередь ожидания»**: отказанный разбор ждёт до 10 мин, не больше одного на бота, спрашивается
  снова, когда чат свободен; вторую модель (8B) ради этого не возвращать (ADR-0061). **Дороги до целей (E10)**: владелец —
  **«Оба способа»**: оффлайн-расчёт дорог до всех известных целей (NPC квестов, места охоты квестов, рейд-боссы) в KB + сервер
  дописывает то, чего оффлайн не покрыл; «меня не устраивают провальные квесты или отказ от них по причине "не нашёл что-то
  или кого-то"» (ADR-0062). **Крафт D / C и ГМ-шоп** (ADR-0063): (1) настройка **«Включить / выключить ГМ-шоп»** тогглом на
  UI — «в зависимости от включённого или выключенного ГМ-шопа они крафтят шмотки или покупают их в ГМ-шопе; некоторые сеты
  продаются в NPC (D, C), но для них часто какой-то части не хватает; если в ГМ-шопе шмоток нет или дорого — можно всегда
  пойти наспойлить, выбить рецепт, куски и скрафтить»; (2) выключается **весь ГМ-шоп** (и заряды, и кристаллы, и расходники),
  **для всех — ботов и игрока**; (3) переключатель — на **новой странице «Настройки сервера»** в браузере с вкладками
  «Настройки сервера», «Настройки ботов», «Настройки фантомов», «Настройки ИИ» (ИИ — переключение облачных и локальных
  моделей; «постепенно буду добавлять разные настройки»); (4) **«дорого» — сравнением цен** с учётом ресурсов, рецептов и
  кусков на Рынке; «пусть активнее спойлят и крафтят куски на вещи, желательно с запасом — и на продажу, и на неудачную
  попытку крафта; хочу, чтобы они все спойлили и выбивали себе куски»; (5) за рецептом / куском — **«любые посильные мобы, с
  пределом»**: туда, где вещь падает или спойлится, даже если мобы ниже уровня бота, но не опаснее его обычной охоты; не
  больше 1 часа подряд на предмет, потом назад качаться и повторить позже; (6) **катакомбы и некрополи — группами** («открой
  им катакомбы и некрополи, пусть туда тоже группами ходят фармить»; обмен печатных камней на AA у ботов уже есть —
  `AiSignsTrade.exchangeStones`, выходы в подземелья пока только соло — `AiSignsDungeon`). Третий заход квиза (по записке
  архитектора): (7) **рецепт для крафта вещей D и C у крафтеров Гирана — «нужен и сгорает»**, как у B / A / S (сейчас D и C
  делаются без рецепта; правило общее — для ботов и игрока); (8) чего при выключенном ГМ-шопе взять негде (Mana Potion,
  Greater CP Potion, кристаллы D–S): **«если ГМ-шоп выключен — продавать в Luxury Shop, но дороговато и подстраивать цены под
  рейты сервера, чтобы не было сильно дёшево никогда; продажу каждого и цену — включить / выключить и поменять через вкладку
  "Торговцы" на странице настроек сервера»** (пятая вкладка страницы); (9) повтор фарма предмета — **«через 2 часа и только
  если уровень всё ещё подходит под дроп или спойл и он его не перерос; иначе ищет более подходящих мобов; если нигде уже по
  уровню его не заспойлить, не выбить и не добыть квестом — не возвращается к его добыче, а просит кого-то, кто более
  подходящего уровня (за плату, торгуются)»**; (10) запас кусков — **+25 % на продажу и второй комплект** при шансе рецепта
  ниже 100 %. Четвёртый заход квиза (по второй записке архитектора): (11) авто-цена товара Luxury Shop — **справочная цена
  × 1,5 × √(рейт адены)**, вверх до трёх значащих цифр (при рейте 25: Mana Potion 22 500, кристалл D 4 880 … S 188 000);
  (12) готовые заряды в Luxury Shop не продаются — **«только крафт; но их могут крафтить и крафтеры (боты) согласно
  профессии; крафтеры тоже могут на таком зарабатывать денежку — крафтя расходники, разбивая плохие вещи на кристаллы и
  продавая их; + крафтер как класс может тоже крафтить на заказ вещи механиками игры (чуть позже реализуем)»** — заработок
  крафтеров и крафт на заказ записаны задачами, в эту работу не входят; (13) своя цена товара ниже справочной — **страница
  отказывает** с причиной.
- 2026-12-13 — Два гайда для GM по вопросу пользователя («есть ли описание логики маршрутов, завязано ли на ЛЛМ, как управлять
  дорогами; гайд на лаборатории квестов и крафта»): `docs\routes_guide.html` и `docs\labs_guide.html`, PDF печатаются рядом
  (14 и 10 страниц; в git не хранятся, как гайд спутника). Код не менялся, квиза не было — содержание взято из кода. В игре
  описанное 13.12 (лаборатория квестов, стены, горячие точки, «Отчёты», страница «Квесты») не проверено — так и сказано в
  шапке гайдов. Найдено при сверке: ARCHITECTURE 18zzt — «не подобрать персонажа — SKIP `CAST`», код — `FAIL` `CAST`
  (`AiQuestLabRun`); код `CROWDED` есть в списке `AiQuestLog.CODES`, но причиной отказа нигде не ставится. Оба — на решение
  владельца (ARCHITECTURE 18zzt «Гайды для GM»).
- 2026-12-13 — Ядро Mobius закреплено (ADR-0060, квиз 13.12 вечер). Причина: шаг 01 брал последний `master`, 13.12 Mobius
  изменил файл с якорем H2 — установка с нуля падала на любой ветке. Владелец: **закрепить `a4c31517`**; **рабочие установки с
  другим коммитом не трогать** (переводить только после упавшей на их ядре сборки ботов); **сломанные чинит мастер** (шаг 4
  советует шаг 1; шаг 1 берёт нужное ядро, `server\` чужого ядра без ботов переименовывает в `backup\`, шаг 2 перезаливает
  схему, при персонажах — по слову REIMPORT). Слово владельца о порядке: PR в `dev` — после этой правки, одним PR с итерациями
  1 и 2. Решения агента без вопроса (ADR, «Допущения»): метка `setup\logs\09_core_unfit.txt` как журнал переключения; свежий
  путь без метки `server\` не откладывает (только предупреждение); `checkout --force` на нечитаемом HEAD; правка не трогает
  шаг 02 (используется его же метка «схема не долита»).
- 2026-12-13 — Итерация 2 плана 12.12e (ADR-0059, квиз 13.12). Владелец: коммит итерации 1 отложить, «делать следующий этап и
  только тогда новый PR» → обе итерации в одной ветке, один PR. **Лаборатория квестов** — «быстрый честный» бот (шмот и
  расходники по уровню выдаются, квестовые предметы — как на сервере), матрица пачками по 10 с пределом 40 минут, результат —
  страница редактора + слой карты. **Детектор дёрганья** — только подсказка, стену ставит владелец. **Стена** — правка поверх
  геодаты. **Выученные дороги** — «пока не убирать и без потолков, просто отмечать потенциально мусорные в отдельный фильтр»,
  удаление руками (Shift + клик). Сверх названного взято всё: категория `RAID`, команды ГМа для живых ботов, аудит квестов без
  игры, проверка всех рёбер графа. Решения агента без вопроса (в ADR, «Допущения»): потолки тупиков и ловушек не тронуты;
  «удаление вершины» — вершина ломаной, не узел графа; `AiQuestLabRun` и `AiLearned` разделены по лимиту строк (архитектор);
  числа набора тестового бота. По ревью: тестовый бот отрезан от обмена, пати, кланов, дуэлей и рейдов живых ботов; неудалённый
  тестовый персонаж остаётся «лабораторным» и после перезапуска; файлы дорог и горячих точек пишет фоновый поток, не бот.
- 2026-12-13 — Итерация 1 плана 12.12e (ADR-0058, квиз 13.12 в два захода). **Академия**: академик — «ученик, как на офе»; после
  выпуска — «просится обратно в тот же клан»; набор — «только по приглашению игрока». **Рейд**: отмена — «живой Глава / офицер и ГМ
  (+ сделать отдельную возможность не просто скипнуть, а выбрать другого РБ)»; участники расходятся на месте. **Чёрный список
  босса — отказ**: «зачем чёрный список? почему нельзя придумать механизм, чтобы пробить дорогу до каждого вида монстра, РБ, НПЦ
  один раз и запомнить её… вокруг такой дороги сделать альтернативные пути по графу, чтобы паровозом не бегать… игроки же как-то
  добегают» → задача E10. **Семена**: «инструмент манора + чистка, только продаются лишние семена на рынок». **Лоты**: «только
  склейка лотов» (порога и потолка нет). **Квесты**: «не надо их закрывать. Пусть деребанят как-то монстров… на реальном сервере
  же, когда тысячи людей заходят делать квест, они ж делают» → общий запрет квеста убран целиком, N3 снят. Причина всех пяти —
  прогон 12.12 19:30–23:30 (план 12.12e). Решения агента без вопроса (в ADR, «Допущения»): лишние Harvester — торговцу; боты
  берут семена с Рынка раньше замковых; `AiManor` разделён на два файла (архитектор); русские команды главы в клан-чате получили
  флаг Unicode (не срабатывали никогда) и приказы рейда понимают транслит.
- 2026-12-12 — Git при чистой установке ставит проект, а не пользователь (квиз владельца 12.12, все ответы по рекомендации; ADR-0064):
  повод — мастер на чистой системе отправлял за Git на git-scm.com. (1) Официальный установщик Git for Windows с закреплёнными версией,
  размером и SHA-256 (v2.56.1.windows.2, `Git-2.56.1.2-64-bit.exe`, 75 244 576 байт), тихо, «только для меня», без прав администратора,
  настройки по умолчанию; Git виден в PATH всем (шагам, VS Code, Claude Code). Отвергнуты: переносной MinGit в `tools` (его не видят VS
  Code, Claude Code и шаг 24), winget (нет на части Windows 10, просит UAC, версия не закреплена). (2) Новый шаг 28: кнопка «Установить Git»
  в шагах мастера «Сборка» и «Обновление», а шаг 01 без Git сам запускает шаг 28 (как шаг 12 — шаг 27). (3) Откат `28_git_undo` — только
  Git, поставленный шагом 28 (запись этого пользователя и отпечаток `git.exe`), чужой Git не трогается. (4) Данные выпуска прочитаны
  одним запросом к GitHub по разрешению владельца (API выпуска и `install.iss`), установщик не скачивался.
  Записка архитектора 12.12 (триггер 5): общий поиск `setup\28_git_find.ps1` (PATH процесса, запись шага 28, PATH машины и пользователя из
  реестра — только чтение, ключи GitForWindows / Uninstall, известные папки; Git засчитан, только если ответил `git --version`; в начало PATH
  процесса — только папка `cmd`) — зовут мастер, шаги 01, 23 и 28; явная папка `/DIR` (`%LOCALAPPDATA%\Programs\Git`) и `/o:PathOption=Cmd`;
  запуск с правами администратора — отказ до скачивания; Git for Windows зарегистрирован, но не отвечает, — отказ; шаг 01 зовёт шаг 28 только
  когда других проблем нет; PATH и реестр шаг 28 не пишет никогда; правка мастера без новых строк в `00_wizard_steps.ps1` (696 из 700).
- 2026-12-12 — находки ревью инвариантов шага 28 (квиз владельца 12.12, все ответы по рекомендации; ADR-0064): (1) чинить все подтверждённые
  кодом: установщик с кодом ≠ 0, оставивший `git.exe`, не становится «установлено» при следующем запуске; живой установщик прошлого
  запуска проверяется раньше ответа `git.exe`; номер процесса после перезагрузки не держит шаг вечно; шаги 28 и 01 решают «Git есть»
  одним правилом; мастер не строит весь список кандидатов, пока отвечает git из PATH; харнесс не зависит от концов строк; копии
  `Invoke-L2Git` называют шаг 28 вместо git-scm.com; лишняя правка пробела в харнессе убирается. (2) Откат: ждать исчезновения `git.exe` до
  3 мин; не дождался — повторный откат при своей записи, без `git.exe` и деинсталлятора сам убирает запись и установщик (`UNDO FINISHED`).
  (3) Глобальный конфиг git: шаг только читает `~\.gitconfig` и `%PROGRAMDATA%\Git\config` (есть ли, SHA-256) до и после установщика,
  изменился — `WARNING` в логе; ответ — проверка в виртуалке. (4) Замок шага 28 `setup\logs\28_git.lock` на время шага, как у 09 / 23:
  второй запуск — отказ «шаг 28 уже идёт», ничего не меняет.
- 2026-12-12 — MariaDB при чистой установке тоже ставит проект — временно, до варианта со встроенной базой (квиз владельца 12.12, все ответы
  по рекомендации; ADR-0065): (1) официальный MSI x64 с mariadb.org, закреплённые версия и SHA-256 (размер в байтах источник не дал — не
  закреплён), тихая установка службой Windows,
  один вопрос прав администратора (UAC); отвергнуты winget и переносная ZIP (это и есть вариант со встроенной базой — не временный); (2) версия —
  последняя LTS; (3) пароль root вводит пользователь в окне шага дважды скрытым вводом; он не попадает ни в командную строку, ни в лог, ни на
  диск после шага; шаг 02 спрашивает его потом как обычно; (4) порт — первый свободный из 3306, 3307, 3308…; дальше порт видит мастер, а шаг 02
  пишет его в `Database.ini`, как уже делает с 3307; (5) кнопка «Установить MariaDB» только в шаге мастера «База данных», когда подходящей
  базы нет (или только старые); шаг 02 сам ничего не ставит, в отказе называет новый шаг вместо сайта; (6) откат удаляет только MariaDB,
  поставленную шагом (программа и служба), папка данных с базой мира остаётся, её путь — в лог; (7) данные выпуска — чтением mariadb.org по
  разрешению владельца, без скачивания установщика. Выпуск: MariaDB 12.3.4 (серия 12.3 LTS до 2029-06-12), `mariadb-12.3.4-winx64.msi`,
  SHA-256 `5defb68d…88ecac` (REST API = `sha256sums.txt` архива), размер в байтах источник не дал — решает SHA-256.
  Записка архитектора 12.12 (триггер 5): права только у `msiexec` (`Start-Process -Verb RunAs`), `PASSWORD` не передаётся; пароль — после
  установки входом root с пустым паролем по TCP и `ALTER USER` через stdin клиента, проверка новым паролем (файл входа в `setup\tmp\29_<PID>_<старт>`,
  удаляется сразу) и отказом пустого; пустой вход отказан — `FAILED` «запустите 02a, затем 02», запись годна для отката; служба — первое
  свободное имя из `MariaDB`, `MariaDB_12.3`, `MariaDB_L2`; порт — первый из 3306…3315 без слушателя и не записанный за сервером шага 19;
  откат — документированное `REMOVE=ALL CLEANUPDATA=""`, папку данных не трогает никогда.
- 2026-12-12 — находки ревью инвариантов шага 29 (квиз владельца 12.12, все ответы по рекомендации; ADR-0065): (1) чинить все подтверждённые
  кодом: совет «Параметры — Приложения» везде с предупреждением о папке данных; харнесс ищет пароль и в экранированном виде (JSON, файл
  входа); шаг 19 при одном найденном сервере называет шаг 29 (`@()` вокруг списка, заметка у старого сервера); пароль, заданный `ALTER USER`,
  записывается сразу (`root: set`), частичный `ALTER` — проверкой пустого входа; харнесс проверяет «без сети» после слияния всех
  аргументов; запись хранит путь MSI от папки проекта (как шаг 28) — перенос проекта её не ломает; 32-битный PowerShell на 64-битной
  Windows — отказ до любых изменений. (2) Откат: любой `java.exe` с нечитаемой командной строкой считается сервером — отказ «закройте окна
  Login / Game». (3) Замок `setup\logs\29_mariadb.lock` на время установки и отката, как у шага 28. (4) Кнопка «Лог» шага мастера «База
  данных» — более свежий из логов 02 и 29 (при неверном порте — как было, лог шага 18).
- 2026-12-12 (ночь) — Дальники подбирают дроп (ADR-0057, квиз 12.12: «окно подбора после убийства» и «соло + ведущий охоты пати») —
  автоплей ядра берёт предметы только в 200, дальник убивает с 600–900: после дальнего убийства 15 с автоплей без новой цели
  (как свип), бот идёт к трупу и подбирает `AiHunt.loot/farLoot`; рядовой член пати ассистирует как раньше. Продажа мусора NPC
  уже была (`Use.SELL`). Запуск: НЕ ПРОВЕРЕНО — в игре за владельцем.
- 2026-12-12 (вечер) — «Свежий мир» (ADR-0056, квиз 12.12 в три захода: квесты — «выяснить причину… и фиксить причину, а не
  блочить квесты»; дальник без заклинания — «бьёт оружием»; умения — «по оружию в руках»; меч на земле — «трое ближайших 20+»;
  маг с петом — «пет первым»; пауза квеста — «не дольше 30 минут»; множитель квестовых предметов — «вернуть ×1»; переполненный
  квест — брать другой подходящий и показывать отдельно от сломанных). Причины: мир с 1 уровня показал дефекты начала игры —
  ×3 ломал квесты с точным счётом, таймер без прогресса и «трое застрявших» закрывали рабочие квесты, шаги с убийством без
  смены cond, умения под чужое оружие, кайт без дальней атаки. Сборка и модель исправны.
- 2026-12-12 (день) — Пять правок по прогону 12.12 (ADR-0055, квиз 12.12: слипание — «только шаг в сторону» + подход к мобу разными
  траекториями и без ссор в мирной зоне; проклятое оружие — «бьёт мечом, руки заперты»; `/unstuck` — автоплей не стартует при чтении,
  сорванное чтение повторяется, до 12 уровня место не делят, побег судить по тому, куда он вернёт, — для всех локаций; клан —
  «согласен = сразу в клане»). Причины: одна прямая к одному мобу; ядро запрещает держателю умения, а модуль — руку; запрет смены
  оружия стоит только в пакете клиента; режим, применённый заново через 1,5 с после боя, включал автоплей во время чтения; на
  стартовой поляне SoE / `/unstuck` возвращают на неё же (`RespawnZone`); запрос вступления в ядре живёт 15 с. Решение: шаг по дуге
  вокруг моба и свой путь подхода (`AiTacticsPos.huntSpread`), `AiSocial.mayChange` во всех путях переодевания, `AiHunt.mayStart`,
  `AiTrip.readAgain`, `AiBot.escapeLandsInTown` (6 400 от точки города), `AiRival.dividesPlace / quarrelHere`, `AiClanRecruit.onWord`.
  Новых файлов модуля, настроек и крючков нет.
- 2026-12-12 (ночь) — Нагрузка на процессор (ADR-0054, квиз 12.12: 8B — «выключить по умолчанию»; глубина — «только точные правки»;
  дальние боты реже — «решить позже по замерам»). Причина: процессор 95 %, лаги; замер показал, что первая причина — игровой сервер
  (3,2 ядра: `AiRoutes` 50 %, `findNpc` 14–22 %), вторая — 8B (2,8 ядра, занята 93 % ради 21 истории в час). Решение: кэш полей дорог
  со штампом цен + точный поиск на простых массивах + индекс NPC по клеткам (результаты те же; NPC вдали находится до 3 с позже);
  8B запускается только при `llm\use_8b.txt`, истории пишет 4B в свои ходы (каждый 4-й тик `AiLife` при ждущей истории). Отклонено:
  «примерные» кэши и редкий пересчёт (меняют решения ботов — отдельный квиз), перенос 8B на видеокарту (нет памяти). Идея владельца о
  ~2 000 готовых биографиях — отдельной задачей (качество разговора, не процессор). План фантомов и рыбаков записан (ADR-0054).
- 2026-12-12 — Аура проклятого меча выключена настройкой (ADR-0053, квиз 12.12: «убрать у обоих мечей», «настройка в life.ini»,
  «клиент другого пользователя»). Причина: клиент пользователя падает в `FNCursedWeaponEffect::Init`, когда впервые рисует ауру (меч
  набрал 10 убийств — ядро начинает слать клиенту уровень 1). Крючок H20a–c — розетка уровня в `CharInfo` / `UserInfo`; `life.ini`
  `CursedAura = false` — клиенту всегда 0. Скилл и убийства меча те же. Причина в клиенте не установлена; решение 04.12b «аура
  остаётся» отменено.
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
- 2026-12-11 (ночь) — Отчёт владельца, 6 пунктов (ADR-0052, квиз 11.12 ночь). Свип — очередью трупов у споившего до результата (разовый приказ
  срывался уводом бота, дальностью 20 и чужим убийством); при HP < 40 % с мобом на боте — сначала отбиться. Стрелы — надетая пачка считается
  в сумке (ядро держит её в левой руке; лучники скупали стрелы на все деньги), излишки оставить. Предметы в стане — один запрет
  `AiAct.canUseItems` по условию пакета UseItem. Цены — всё из ГМ-шопа бот продаёт за 75–95 % его живой цены (мультиселлы сервера, не KB:
  «ГМ-шоп каждый наполняет сам»), покупает ≤ 95 %; доля — допущение агента. `//aibot add <профа> [N]`. Глады — без правок (датапак).
  Крафт (за сутки ни одной вещи) — отдельной задачей. Гейты — после остановки сервера, уже в PR #32: компиляция и 9 харнессов ALL OK.
- 2026-12-11 (вечер, 2) — Лаг-инцидент (ADR-0050). Разбор логов: на одной базе работали два игровых сервера (второй `start_server.bat` без защиты),
  клики по 3 с — в этом окне; там же ядро поймало настоящий перекрёстный дедлок модуля: `AiGoals.tick` (synchronized) бота A через
  `AiSignsDungeon.prepStep → AiBuffs.shopNow → … → freeToSell` зовёт `hasStep()` чужого бота B (тоже synchronized), и симметрично. До второго
  запуска разрывов в debug.log нет; «долгий логин» — 92 с загрузки нового графа, куча 2332 из 4096 MB. Квиз: (1) дедлок — «чтение без замка»
  (`_current` volatile, `_plan` ConcurrentLinkedDeque, `hasStep`/`stepPlayer` без synchronized, порядок записи: новое раньше снятия старого);
  (2) замок от второго старта — ставить (порты 2106/7777 LISTENING → отказ; шаблон генератора шага 02 обновлён тем же текстом); (3)
  `RestartOnDeadlock` — оставить True; (4) память — `-Xmx6g -Xms3g` в `server\game\java.cfg` (переживает пересборки: шаг 02 существующий server\
  не трогает; при установке с нуля — шаг 21). Приёмка: GOALS LOCK TEST ALL OK 38 (на старом коде — FAILED 9 из 38, кресты виснут), route_links 73,
  SetupFilesTest 226. Долг: AiGoals 1772 строки — за лимитом ~800, делить по домену отдельной задачей; на заметку исполнителя: `AiTrip._trip` и
  `AiGoals._assistResting` читаются для чужого бота без volatile (дедлока нет, возможна устаревшая видимость) — поправить при ближайшей правке этих файлов.
- 2026-12-11 (вечер, 1) — Карта, жалоба «областей не видно» (ADR-0051): на сервере была сборка 13:05 без волны карты — лечится пересборкой 09 и
  Ctrl+F5. Квиз: подсветка области под курсором — «заливка + имя у курсора» (12 % цветом контура, индекс квадратов, имя в div у мыши); подписи
  зон охоты — отдельный слой «Мобы зон охоты (подписи)», включён; слой «Подписи» теперь только города и подземелья. Только map.js/map.css.
- 2026-12-11 (день, 3, приёмка) — NPC-входы реализованы и приняты (ADR-0049): нога ENTER терминальна; условие при планировании зовётся с null-Player
  (пять потребителей `reach` игрока не передают — настоящая проверка в `advance`); из точки высадки повторный вход не предлагается (нет петли
  «SoE наружу → войти снова»); условие и исполнитель регистрируются статическим блоком AiSignsDungeon (до первого тика бота условие открыто,
  исполнителя нет — нога падает с причиной). Харнесс поймал и исправил ранний выход `reach()` без телепортёров и SoE, пропускавший входы.
  Долг: AiJourney 1186 и AiSignsDungeon 805 строк — за лимитом ~800, делить по домену отдельной задачей.
- 2026-12-11 (день, 3) — Квиз «типизированные рёбра»: (1) первая волна — только NPC-входы (катакомбы/некрополи Печатей и скриптовые
  телепорты-NPC); корабли и нырок — следующей волной; (2) связи-переходы — отдельным файлом KB поверх графа (без пересборки routes.json);
  (3) зоны с этажами (ToI, Forge, Imperial Tomb, Giants Cave, Mithril Mines) — отдельной задачей, и владелец просит «красиво и удобно
  проработать механизм просмотра этажей и лестниц на карте» (как выбирать — 3D-клик или иначе — открытый вопрос, «подумаем вместе»).
- 2026-12-11 (день, 2) — Квиз «границы зон на карте»: (1) рисовать области мира из клиентского `zonename-e.dat` (границы по квадратам карты — ровно там,
  где в игре всплывает название) И точные полигоны мирных зон из peace.xml/ZoneManager; круги зон охоты остаются отдельным слоем; (2) данные областей — в KB
  новым файлом `kb\zone_names.json` (архитектор, триггеры №2/№3: отдельный генератор `kb_zone_names.py` — полный `kb_client.py` недетерминирован из-за
  `_meta.built`; новое «тело» `AiMapZones.java` — AiMap уже за лимитом строк; сырые записи, слияние квадратов в браузере); (3) следующее после карты —
  типизированные рёбра графа (NPC-вход / корабль / нырок). Находка ревью: порог поверхности 10000 пропускал этажи 13–14 Tower of Insolence (zTop 10048 / 12000) —
  поднят до 25000 (поверхность 29998/30000). ADR-0048.
- 2026-12-11 (день) — Квиз «человечная ходьба + карта»: (1) ходьба и карта параллельно; (2) граф пока НЕ уплотнять (квадратность лечит походка,
  не плотность; точечное уплотнение — после взгляда в игре); (3) разброс — владелец уточнил: не «полоса», а боты берут левее/правее и держат личную
  дистанцию 5–10 «шагов» (приняли ~200–300 юнитов между ботами, веер ±150–250); (4) карта, этап 1 — подписи + контуры зон «как на контурной карте» +
  слой графа (непроходимость/рельеф — следующим этапом; редактирование квестов на карте — отклонено ранее). `AssistLeader = False` переключён в
  источнике (`setup\09_build_bots.ps1:303`) — ляжет вместе с follow модуля при следующем шаге 09. ADR-0046 (ходьба), ADR-0047 (карта) — после приёмки.
- 2026-12-11 (ночь → утро) — Плотный граф дорог собран и проверен (ADR-0045; квиз: сетка 2000 + узлы квестовых NPC + привязка спотов; «-Prune с бэкапом»;
  вода — отдельно). RouteGen: 114 259 пар, 77 262 соединено, 4 ч 36 мин; `assemble` с ночными фильтрами (безрёберные quest-узлы 64 и чисто-сеточные
  островки 76 комп. / 2 402 узла отравляли вход `bandField` — 13 квест-пар ломались, механизм в ADR-0045 «Регрессия») → `kb\routes.json`
  **21 727 узлов / 69 410 рёбер, 31 компонента, главная 92 %** (старый граф — `backup\routes_20261211\`). Verifier на тех же 2 689 парах:
  ok 2 469 → 2 545, fail 220 → 144, зоны 150 → 87, квестовые NO_GRAPH_WAY 31 → 19 (новых 0), GEO_FAIL_NO_WAY 0. Остаток 87 зон — «особые входы»
  (катакомбы ~35 через гидов, Primeval корабль, Eva нырок, Закен) и этажные подземелья (ToI, Imperial Tomb, Giants Cave, Mithril Mines — сетка липнет
  не к тому z); подозрительные наземные: Шутгарт (8), эльфийская стартовая (5). BROKEN выученных дорог ужесточён (сегмент перепроверяется AiPath):
  было 327/400 ложных → **3 настоящих из 397**; тупики 200 — все устарели; ловушки: 208 настоящих / 92 нет.
  Утром 11.12 по ревью исправлено (ADR-0045): z сеточных узлов из точек рёбер (было z=0 у всех 17 425 — сетка не работала как вход в граф и была
  невидима редактору карты; farthest 33), сбой/бюджет AiPath в фазе 3 → UNCHECKED (не чистится), `_meta.oneway` по итоговому набору (1805),
  страховка «id хабов/спотов неподвижны», откат чистки `tools\reach_test\run_prune_undo.ps1`. **Установлено на сервер** (сервер был остановлен)
  и прогнан `-Prune`: подтверждение ok 2545 / fail 144; удалено 199 тупиков (остался 1 настоящий) и 92 ловушки (208 настоящих оставлены),
  выученные дороги не тронуты (395 OK, 5 UNCHECKED); бэкап чистки — `server\game\data\aibots\backup_reach\20261211_102723`. В игре НЕ ПРОВЕРЕНО.
- 2026-12-11 — Стратегия движения и геодаты (квиз 11.12 ночью; разбор debug.1.log: 2 675 из 3 568 STUCK — follow ядра, intention FOLLOW; NO WAY всего 23
  за 30 мин на 151 боте). Решения владельца: (1) первым — «очень плотный граф + оффлайн-верификатор» (этап 2 плана), с условиями: разобраться с этажами /
  катакомбами, перформансом, проверкой без игры, на карте показать граф, подписи городов и зон, этажи; (2) follow ядра отключить через `AssistLeader = False`
  (Custom/AutoPlay.ini — кастом Мобиуса, retail его не имеет; делать только вместе со своим следованием модуля с веером, иначе пати-боты встанут);
  (3) геодату не покупать вслепую — сначала измерить верификатором (сделано, см. ниже: настоящая дыра геодаты одна на 1 085 пар — покупка почти ничего
  не даст); (4) лимиты AiLearned (400/300/200) поднять с индексом по регионам, в записях ловушек писать причину. Сделан и прогнан `tools\reach_test`
  (оффлайн-верификатор достижимости, ADR ниже): 2 689 проверок за ~5 мин без игры — квест-пары 1 085 (GEO_FAIL_NO_WAY 1, GEO_FAIL_GRAPH_SAVES 38,
  NO_GRAPH_WAY 31 — почти все «особые входы»: Primeval Isle корабль, Imperial Tomb, Swamp of Screams; WAY_OVER_60K 147), зоны 802: ZONE_NO_GRAPH_WAY 142
  (из них подземелий с гидом 20; у прочих две причины: 283 спот-узла без рёбер — 13 зон отрезаны совсем, и крюки графа — Gremlin у Talking Island
  cost 314 760 при 14 046 по прямой). Вывод: виновата редкость графа и недостающие рёбра «через NPC/корабль», не геодата. Найден дефект: кривой выученный
  маршрут блокирует запрос AiPath (`AiMove.java` ~510–521, `_routeTried`) — все боты повторяют одну кривую линию («паровозик» и вне пати).

## Разбор ночного прогона 30.10 20:17 → 31.10 11:23 (debug.log 7 файлов, 19 ботов × 15 ч; разбор Claude 2026-11-05)
### Git ставит проект — шаг 28 (2026-12-12, квиз 12.12, ADR-0064) [~]

Повод — владелец 12.12: на чистой установке мастер отправлял за Git на git-scm.com, нужна кнопка «Установить». Решения — «Журнал решений»
12.12 (две записи: квиз и находки ревью); устройство — ARCHITECTURE 2 (`setup\28_git*`).

- [~] `setup\28_git.ps1` / `.bat` / `_undo.bat` + `28_git_find.ps1`: Git for Windows 2.56.1 (закреплённые версия, размер, SHA-256) для пользователя
  Windows, без прав администратора (окно администратора — отказ до скачивания), `/DIR` в `%LOCALAPPDATA%\Programs\Git`, `/o:PathOption=Cmd`;
  запись `setup\logs\28_git_state.json` до запуска установщика (installing / installed / failed); замок `28_git.lock`; глобальный конфиг git —
  SHA-256 до и после в лог; откат — только своё, ждёт до 180 с, повтор доделывает уборку.
- [~] Шаг 01 без Git (и без других проблем пути) сам зовёт шаг 28 отдельным `powershell.exe` и ищет снова; шаг 23 ищет Git тем же поиском;
  мастер — кнопка «Установить Git» в шагах «Сборка» (больше не блокирует) и «Обновление» (блокирует), лог «Сборки» — свежий из 01 и 28;
  копии `Invoke-L2Git` называют шаг 28.
- [x] Ревью инвариантов 12.12 — 11 находок; все исправлены по квизу 12.12 (журнал решений): «failed» вместо «installed» после кода ≠ 0, живой
  установщик раньше ответа `git.exe`, чужой номер процесса после перезагрузки, одно правило «Git есть» для 28 и 01, мастер без 1,4 с на «Проверить»
  (стало ~0,13 с), харнесс без зависимости от концов строк, тексты, замок, ожидание отката, лог конфигов git.
- [~] Харнессы 12.12 (финальный прогон тестировщика, оба шага): `GitStepTest` — ALL OK, 246 (новый); `MariaDbStepTest` — 174 (новый);
  `UpdateWizardTest` — 504 (было 473); `SetupFilesTest` — 605 (было 580); `UpdateTest` — 319; `PythonStepTest` — 172; `WorldTest` — 90.
- Снято 14.12: установщик Git for Windows заменён переносным MinGit (раздел ниже) — проверка установщика в виртуалке больше не нужна.

### MinGit в папке проекта — шаг 28 (2026-12-14, квиз 14.12, ADR-0064 «Дополнение 2026-12-14») [~]

Повод — владелец копии 14.12: «не захламлять комп клиента новыми установками». Решения — «Журнал решений» 14.12; устройство — ARCHITECTURE 2
(`setup\28_git*`).

- [~] `setup\28_git.ps1` / `.bat` / `_undo.bat`: MinGit 2.56.1 (`MinGit-2.56.1.2-64-bit.zip`, 52 686 313 байт, закреплённый SHA-256) в
  `tools\git`; архив через `backup\git\…zip.part`, проверка выхода за папку у каждого элемента до записи, распаковка в
  `backup\git\MinGit-2.56.1.2-64-bit.unpack`, `git --version` распакованного, перенос в `tools\git`, запись формата 2 в
  `setup\logs\28_git_state.json`; ответил любой Git — ничего не качает; свой молчащий `tools\git` — в `backup\git\broken_<время>` и заново,
  чужой молчащий — отказ; откат — только своя папка. В систему ничего не пишет.
- [~] `setup\28_git_find.ps1`: источник `project` (`tools\git\cmd\git.exe`) вторым после PATH процесса; `Test-L2GitInNewWindow`,
  `Test-L2GitTipKnowsProject`; убраны функции установщика (`Get-L2GitStatePath`, `Read-L2GitRecord`, `Get-L2GitRegistered`,
  `Get-L2GitPathLeftovers`).
- [~] Шаги 01 и 23 без Git сами зовут шаг 28; шаг 23 — строка `WARNING` перед переходом на ветку без метки `tools\git` (при MinGit проекта и без
  Git в новом окне); `tools\git` не считается остатком при переходе ZIP → git; `.gitignore` — `tools/git/`; шаги 07 и `00_check` ищут Git поиском.
- [~] Мастер: кнопка «Скачать Git» без вопроса (шаги «Сборка» и «Обновление»), строка «Git: в папке проекта (tools\git)» в «Сборке»; шаг
  «Обновление» без Git — «info» с кнопкой (без Git ветки не прочитать); абзац о старой ветке в вопросе о переходе; `00_wizard_steps.ps1` — 675 строк
  (`Get-L2UpdateState` перенесена в `00_wizard_world.ps1`).
- [~] Без установки (14.12, рабочее дерево поверх `a882146`): `GitStepTest` ALL OK 146, с `-RealArchive` (настоящий zip) — 149; `UpdateWizardTest`
  527, `UpdateTest` 322, `SetupFilesTest` 605; регресс `WorldTest` 91, `RulesKeepTest` 147, `CorePinTest` 74, `MariaDbStepTest` 174, `PythonStepTest`
  172, `RatesTest` 60, `LitanyStepTest` 276 + 4 пропуска. Ревью инвариантов — блокеров нет; исправлено до коммита: харнесс брал «поиск без
  метки» из `HEAD`; MinGit проекта первым в PATH (второе «Проверить» мастера) считался `path`; забытый архив удаляет следующий прогон.
- [ ] **Проверка (владелец, виртуалка VMware, снимок «чистая система», без установленного Git):** (1) мастер → «1. Сборка» — строка
  «Git на этом компьютере не найден…», кнопка «Скачать Git» → окно шага 28 без вопроса → `SETUP 28 FINISHED` в `setup\logs\28_git.log`,
  папка `tools\git` есть, в «Приложениях» Windows Git нет; «Проверить» — строка «Git: в папке проекта (tools\git)»; (2) «Собрать сервер» —
  шаг 01 проходит клон ядра с GitLab этим Git (HTTPS: проверено 14.12 только `ls-remote` к GitHub); (3) откат к снимку → сразу «Собрать
  сервер» без кнопки: в `01_setup.log` — `Git not found - running step 28`, сборка доходит до конца; (4) «Обновление» → ветка `dev` /
  `main`: абзац «В ветке … Git из папки проекта (tools\git) не виден…» в вопросе, в `23_update.log` — строка `WARNING`; (5)
  `setup\28_git_undo.bat` → `SETUP 28 UNDO FINISHED`, папки `tools\git` нет. Не проверено без виртуалки: клон ядра с GitLab через MinGit,
  окно мастера и абзац в настоящем диалоге, переход на старую ветку и возврат с неё.
- [~] Мастер (14.12, квиз 14.12): шаг «Голос и спутники» — шестой, под «Нейросетью» (`Get-L2Steps`); заголовки 6–9 и подсказка
  `h_anchor` (ru, en), README, ARCHITECTURE. `UpdateWizardTest` сверяет порядок шагов целиком и номера заголовков 1–9 с порядком списка —
  ALL OK, 529 (дым-тест: 9 шагов, 136 кнопок); `SetupFilesTest` — 605.
  В окне — НЕ ПРОВЕРЕНО: тестовая машина (шаг 6 «Голос и спутники» под «5. Нейросеть», шаг 9 «Обновление» внизу).
- [ ] Шаг 24 (слой) ищет `git` только в PATH (`$GitExe = 'git'`, `setup\24_litany.ps1:415`): на компьютере только с MinGit проекта он не
  сливает правленые файлы и не правит `.git\info\exclude` (пишет об этом в лог). Подключить поиск `28_git_find.ps1`, как у шагов 07 и `00_check`,
  не ломая `-GitExe` харнесса `LitanyStepTest`.

### MariaDB ставит проект — шаг 29, временно до встроенной базы (2026-12-12, квиз 12.12, ADR-0065) [~]

Повод — владелец 12.12: «то же самое нужно для марии, пока мы не доделали вариант со встроенной бд». Решения — «Журнал решений» 12.12 (квиз,
записка архитектора, находки ревью); устройство — ARCHITECTURE 2 (`setup\29_mariadb*`). Шаг временный — долг слоя №36.

- [~] `setup\29_mariadb.ps1` / `.bat` / `_undo.bat`: MariaDB 12.3.4 LTS (закреплённые версия и SHA-256; размер не закреплён) службой Windows,
  `C:\Program Files\MariaDB 12.3`, первое свободное имя службы и порт 3306…3315; права — только у `msiexec` (один вопрос UAC), без `PASSWORD`;
  пароль root — в окне шага дважды до `msiexec`, задаётся `ALTER USER` после установки, проверяется новым паролем и отказом пустого; запись
  `setup\logs\29_mariadb_state.json` (root: open / set / unknown); замок `29_mariadb.lock`; 32-битный PowerShell — отказ; откат — только своё,
  `REMOVE=ALL CLEANUPDATA=""`, папка данных остаётся, при запущенном Login / Game или нечитаемом `java.exe` — отказ.
- [~] Мастер: кнопка «Установить MariaDB» в шаге «2. База данных», когда подходящего сервера нет (статус «Нужно ваше действие»); лог шага —
  свежий из 02 и 29; тексты `db_none` / `db_only_old` / `db_old`, отказы шагов 19 и 02 называют шаг 29; шаг 19 при одном найденном сервере
  считал «0» (`@()`) — исправлено.
- [~] 15.12 — первая установка в виртуалке: MariaDB встала (`msiexec` код 0, служба работает), шаг упал на двух записях Uninstall, пароль
  root задан не был. Исправлено: код продукта — из MSI (`Property.ProductCode`), запись Uninstall ищется по нему, повтор шага доводит
  прерванную установку. По ревью (квиз 15.12 «исправить сейчас»): MariaDB, чья папка данных создана не во время установки шага, он за свою
  не принимает; устаревшая запись при чужой службе убирается; законченный `msiexec` по PID не ждёт. Поддельный установщик харнесса теперь пишет обе записи, MSI-заглушка — настоящий файл базы MSI.
  `MariaDbStepTest` — ALL OK, 223 (было 174), `SetupFilesTest` — ALL OK, 605.
- [x] Ревью инвариантов 12.12 — 11 находок; все исправлены по квизу 12.12 (журнал решений).
- [~] Харнессы 12.12 — в разделе шага 28 (общий прогон); `MariaDbStepTest` — ALL OK, 174.
- [ ] **Проверка (владелец, виртуалка VMware «чистая система»; на рабочем ПК не запускать — там своя MariaDB):** (1) мастер → «2. База данных»
  — «Установить MariaDB» → вопрос → окно шага 29 → дважды пароль → один вопрос UAC → `SETUP 29 FINISHED` в `setup\logs\29_mariadb.log`;
  (2) в логе: пустой вход root после установки пускал (иначе — FAILED «02a, затем 02»: записать — это ответ на главный вопрос ADR-0065),
  `SELECT @@port` = выбранный порт, служба `MariaDB` запущена; (3) мастер → «База данных» — «готово к запуску», кнопка «Создать базу» → шаг 02
  с этим паролем → `SETUP 02 FINISHED`; (4) по желанию: на 3306 только старый сервер без utf8mb4 (MySQL 5.1, как у тестера) → шаг 29
  ставит рядом на 3307, имя службы — первое свободное; стоит подходящая MariaDB 12 → шаг 29 `FINISHED` «ставить нечего»;
  (5) `setup\29_mariadb_undo.bat` (сервер выключен) → один вопрос UAC → `SETUP 29 UNDO FINISHED`, службы нет, папка `C:\Program Files\MariaDB 12.3\data`
  на месте, её путь — в итоговой строке. Не проверено без настоящего MSI: пустой root после тихой установки без `PASSWORD`, учёт `PORT` и
  `SERVICENAME`, `CLEANUPDATA=""`, имя ключа Uninstall «MariaDB 12.3…», коды 1603 / 1638, код `msiexec` под RunAs.
  15.12 в виртуалке подтверждено: загрузка и SHA-256, ввод пароля, UAC, код 0, служба `MariaDB` работает. Осталось: (а) на снимке с
  прерванной установкой — архив поверх той же папки (в ней запись шага), `setup\29_mariadb.bat` вручную (мастер кнопку не покажет: сервер
  уже найден): спросит пароль, `SETUP 29 FINISHED`, без второго запроса UAC — **15.12 прошёл** на `3f91865` (слова владельца: «шаг прошёл
  успешно»; лога агент не видел): вход root с пустым паролем и `ALTER USER` на настоящей MariaDB работают; (б) на чистом снимке — весь
  путь (1)–(3) заново; (в) откат (5).

### План 12.12e — разбор прогона 12.12 19:30–23:30 и девять жалоб владельца [~] волна 0 (итерация 1, ADR-0058) и волна 1 «инструменты» (итерация 2, ADR-0059) сделаны 13.12, остальное не начато
Повод (владелец, 12.12 ночь): «проанализируй логи последнего запуска… составь детальный план» по 9 пунктам (Фринтеза, академия,
рейды без пати, рейд без клана, пути к РБ и отмена рейда, покрытие графа, выученные дороги и перила, мусор на Рынке и складах, квесты
и отладчик). Кода в этой сессии не менялось — только разбор и план. Каждая задача ниже = отдельный диалог, начинается с квиза
(вопросы названы), ветка от свежего `dev`, ADR + CHANGELOG + харнесс. Факты кода — разведка 12.12 (файл:строка), выборочно сверены.

**Что показал прогон** (сервер жив с 19:29:53; `java0.log` + `debug.5 … debug.1 + debug.log`, 110 ботов, ~4 ч):
- `java0.log`: SEVERE 0, WARNING 11 — `AiManor: seed N of castle #X has no item template` × 6 (замки 4 и 9; семена 17087 / 17088 /
  15328 / 15332 / 15335 / 15339); `SpawnData: Spawn 30080 … could not be removed from the spawn XML files` (20:58:59, после силы
  «призвать Clarissa» 20:55 и её уборки — уборка призванного идёт путём ядра, который правит XML спавнов; по коду НЕ ПРОВЕРЕНО);
  `AiLlm: request failed: JSON: unterminated string` × 1.
- **Рейды: 4 сбора, 0 побед.** BonePact → Madness Beast «не собрали полную группу (5 из 9)»; ValorEagle → Zombie Lord Farakelsus
  (20 ур.) «отряд разбит (8 погибли)» за 26–60 с при ботах 23–26 ур. (в бою все 9 в пати — флаг `party` в STATE); StormSpider →
  снова Madness Beast (7 из 9); ShieldsOfWillow → снова Farakelsus (6 из 9). Дорога: бесплатный телепорт в Глудио + пешком 65 479
  (дорога `30256.xml`, 96 точек) вместо платного Spider Nest за 1 000; нога «Teleportation Cubic → Cruma Core» у 3 ботов (239
  строк `no road from 15671,142994,-2699 to 17719,115430,-6582`); качели «идёт за бафами» ↔ «место сбора рейда»; участники стоят
  у точки сбора до 20 мин (верх списка IDLE — участники рейда). Отдельной категории `RAID` в debug.log нет.
- **Квесты: взято 533, сдано 309 (58 %), брошено 62, событий PROBLEM 185; затронуто 68 квестов.** Худшие (взято / сдано): 162 —
  46 / 0 (23 бота взяли и через 3 с бросили: «cond 1 is where 3+ bots got stuck» — проверка стоит ПОСЛЕ взятия, поездка впустую);
  330 — 18 / 0; 407 — 6 / 0; 408 — 6 / 0 (Thalia); 164 — 8 / 0 (Kirunak, толпа 23 раза); 412 — 6 / 0; 401 / 402 / 403 — 0 сдано;
  158 — 15 / 3; 102 — 20 / 1; 276 — 12 / 1; 161 — 3 / 0; 38, 106, 103 — 0. Все расы идут на одни и те же квесты (телепорты между
  деревнями бесплатны, счёт = ценность / минуты): 257 — 66 ботов, 167 — 63, 162 — 46.
- **«Орчиха» — Tokuna (ORC_SHAMAN).** 19:48–19:56 Miner's Favor в Dwarven Village (сдан); 19:57 один Longtail Keltir — это была
  не квестовая охота, а охота «для уровня» между квестами; уровень 4 → сразу `CHOSE quest #258 Bring Wolf Pelts` на Talking Island;
  19:58 квест взят, до 20:09 — `OSCILLATION between "hunt" and "quest Bring Wolf Pelts"` (4 переключения за 180 с) + 26 ботов на тех
  же волках; дальше бьёт волков, сдан в 20:32 (34 мин). Те же качели hunt ↔ quest — у 29 ботов.
- **Застревания (STUCK 2 547 строк):** Dark Elven Village, к Carlon (квест 167) — 237 строк / 33 бота, `stands at 13464,17256,-4568 …
  distance 386`; Water Undine (Глудио) — 238 / 7, `-58120,123656,-3080`; `-14968,121320,-2984` на дороге `30256.xml` (рейд и
  охотники); Thalia `31928,71848`; Blood Fiend `-10535,75804`; `frozen in the closed door null` у `-52248,92951`; WATCHDOG «нет
  опыта 8 мин» — 121 / 49 ботов; спутник Claude `wants to move … moved 0` — 298 строк.
- **Рынок: 1 330 лотов за 4 ч, сделок 64 (4,8 %).** 76 разных предметов; ~90 % — базовые материалы лотами по 2–7 штук за 118–257
  адены: Stem 540 лотов, Thread 416, Coal 403, Varnish 400, Iron Ore 359, Animal Skin 350, Animal Bone 290, Charcoal 237, Suede 198,
  Silver Nugget 165; дальше дешёвые рецепты (Leather Boots 49 лотов …).
- **Склады: 180 разных предметов.** Те же материалы; **семена манора ~20 000 штук** (7 видов Coda, 105–173 взноса каждого) и
  Harvester — 180 взносов при 221 покупке Harvester по 500 адены у 89 ботов: петля «купил у Manor Manager → сдал на склад как
  незнакомое → купил снова»; Antidote 670, Bandage 582, заряды новичка 272 444, купоны D 1 134, стартовый шмот, Tutorial Guide × 41,
  дешёвые рецепты и части.
- **Выученные дороги:** за 4 ч в `java0` 1 821 «route to … learned» и 249 «dead end» при потолках 400 / 200 / 300 — постоянное
  вытеснение (306 раз «route to Mirella»); мусорные дороги из 2 точек (`length 207 (straight 2884)` → `stuck on the learned route`).
- Смерти 344 (3,1 на бота; главная причина по AiCoach — «оружие ниже грейда по уровню»); 6 смертей от городской стражи;
  пати распадаются на 18–20 ур. («пора делать квест на профессию», 1 745 отказов «иду за профессией»). ЛЛМ в норме (HTTP 200 ~1,4 с;
  ECHO 46). PERF: полей дорог 112 233 посчитано / 130 155 из кэша.

**Задачи (номер — жалоба владельца; N — найдено разбором).** Причина → что делать → проверка → вопросы квиза.
- [ ] **E1. Вылет клиента у Фринтезы** (`APawn::UpdateMovementAnimation`, чужая машина, 10.12 23:58). Причина НЕ УСТАНОВЛЕНА: журналов
  того сервера нет. Факты: телепорт ГМа — `admin_move_to 174238 -88011 -5115` (`html\admin\grandboss\grandboss_frintezza.htm:32`,
  `teleports\raid\raid_special.htm:36`); в зале по скрипту стоят неподвижные Frintezza 29045 и «куклы» 29052 / 29053, Evil Spirit
  29048 / 29049 (run 1); двойник 50207 (`EpicDoubles.xml:204`, `displayId` 29045, тип Monster, без `canMove="false"`) умеет ходить —
  у модели Фринтезы анимации ходьбы может не быть (гипотеза 1). Шаги: (1) владелец воспроизводит: один; со спутником; после силы
  «воплощение Фринтезы» — `client\system\l2.log`; (2) у второго участника — `java*.log`, `debug*.log`, `powers.log` за 23:50–23:59
  10.12; (3) разбор `engine.dll` (`pefile` + `capstone`, как для ауры меча): что разыменовывает `UpdateMovementAnimation`; (4) фикс
  по причине: двойнику неподвижного босса `canMove="false"` (таблица `epic_doubles_table.txt` → генератор → `epic_double_test`) и
  запрет приказов движения «оживлённому» без анимаций; либо запрет прыжка спутника в зону GrandBoss.
- [~] **E2. Академия.** (Сделано 13.12 — раздел «Итерация 1 плана 12.12e» ниже; в игре не проверено.) Причина: крючка нет, бот сам находит запрос (`AiClanCore.pendingClanInvite` :383), `answerClanInvite`
  проверяет `checkClanJoinCondition(inviter, bot, 0)` (:408), `join` ставит `setPledgeType(0)` и ранг члена (:255–256);
  `RequestJoinPledge.getPledgeType()` не читается нигде; модуль подразделений не знает (`getSubPledgeMembersCount(0)` в 4 местах).
  Делать как `RequestAnswerJoinPledge` ядра (:82–97): тип из пакета → проверка → `setPledgeType(type)`, академия — `setPowerGrade(9)`
  + `setLvlJoinedAcademy`, лимит подразделения по типу; решение бота (до 40 ур. и без 2-й профы — правило ядра); выпуск при 2-й
  профе (найти, где ядро выпускает, и проходит ли там смена класса бота); гвардии / рыцари — тем же параметром; вкладка Clans
  показывает подразделение. Харнесс `tools\clan_academy_test`. Квиз: взносы и рейды академика; что после выпуска; зовут ли
  боты-главы в академию сами.
- [ ] **E3. РБ в пати, с балансом.** Причины: `party()` зовётся один раз (GATHER → BUFF), результат `AiSocial.invite` не читается
  (`AiRaid.java:1398`), FIGHT не смотрит членство (:2423–2490), CC — только при Clan Imperium (391) или Strategy Guide (8871), иначе
  пачки дерутся порознь (:1425–1459), помощники — отдельной второй пачкой, поддержка по пачкам не раскладывается. Делать: пати —
  условие входа в бой (повтор приглашений, причина в лог, не в пати — не бьёт; замена из резерва); состав пачек по ролям из
  `kb\class_combat.json` (хил, сонги / денсы, речардж в каждой, танк в первой); CC обязателен при 2+ пачках (Strategy Guide покупается
  по обычным правилам до сбора, иначе рейд одной пачкой); оценка силы и для РБ ниже 40 (N1: 20-й РБ вынес 9 ботов 23–26 ур.), свита
  первой. Категория `RAID` в debug.log. Харнесс `tools\raid_test`. Квиз: размер рейда по уровню РБ; что без права на CC.
- [ ] **E4. Рейд без клана.** Причина: созыв только из клан-чата — `AiClanTalk.onPlayerChat` выходит при `clan == null` (:233), нужен
  глава / офицер; `AiRaid.call` берёт `willing` только из ботов клана (минимум 3), `RAIDS_OF` — по id клана (:355). Делать: рейд
  с владельцем «клан или игрок»; слова созыва в любом чате, который слышит бот (разбор кодом по исходной строке, имя босса —
  `AiNpcNames`); набор — свободные боты любых кланов (не в варе между собой) и без клана, по уровню / шмоту / характеру / доле;
  ответ игроку «кто идёт, где сбор, чего не хватает»; делёж — существующий жребий. Квиз: кто собирает пати и CC (игрок или боты),
  доля игрока, зовут ли рейды сами боты без клана.
- [ ] **E5. Пути к РБ, отмена, «тот же босс».** (13.12: пункт (5) «отмена» и команда «другой РБ» сделаны — итерация 1 ниже; (3) «чёрный список» снят квизом; остальное открыто.) Причины: точка сбора — случайная на круге 1 200 по Z босса без геодаты
  (`AiRaid.java:1200–1209`); дорога — `AiClanDuty.travel` по графу, которого там нет (E6); недошедший молча выпадает (:2278–2282),
  через 20 мин «не собрали»; памяти о недоступном боссе нет — `candidates` даёт того же (сортировка по уровню, :608–625); цель
  живёт только в памяти (`RAIDS_OF`), в `clans.json` — лишь таймеры; отмены нет ни у игрока, ни у ГМа. Координаты из
  `raidboss_spawnlist.sql` (порядок полей не сверен): Malex 25373 — 9649,77467,-3808; Kael 25060 — -60428,188264,-4512; Rashkos
  25127 — -47552,219232,-2413. Делать: (1) таблица доступа РБ `kb\raid_access.json` харнессом `tools\raid_reach_test` (196 спавнов:
  открыт / вход через NPC / квест / закрыт; точка сбора на этаже босса, проверенная геодатой; город подхода); (2) `candidates`
  по таблице; (3) «чёрный список» босса после провала по дороге (файл состояния, виден и сбрасывается ГМом); (4) не тот же босс
  дважды подряд, случай среди лучших трёх; (5) **отмена**: слова созвавшего («отмена рейда», «отбой») и `//aibot raid` (список,
  `cancel`, `ban` / `unban`), вкладка панели; (6) N4 — планировщик пути для сбора: время важнее адены, предел пешей ноги, участник
  без плана не зовётся; разобрать ногу «Teleportation Cubic → Cruma Core» (`kb_teleports.py`).
- [ ] **E6. Покрытие графа.** Причины (ADR-0045, `kb_routes.py`, `RouteGen.java`): сетка 2 000 только вне мирных зон и воды (города
  и замки пусты); споты — только из зон охоты (≤ 6, dz ≤ 1 500); сетка липнет к одному Z (этажи); чисто-сеточные компоненты без
  якоря выброшены (76 компонент, 2 402 узла); двери при сборке не учитываются; внутри катакомб графа нет (есть только вход ENTER);
  вода глубже 60 не ходится. Проверка 11.12: недостижимых зон 87, пар 144 из 2 689. Делать: (0) **инструмент покрытия**
  `tools\coverage_test` + слой карты — по клеткам геодаты и областям `zone_names.json`: доля проходимых клеток рядом с главной
  компонентой, причина дыры (NO_GRID / NOPATH / DROPPED / FLOOR / DOOR / ENTRANCE) — список владельца (Iris Lake, замок и город
  Гиран, замок Глудио, Field of Silence, Pirate Tunnel, катакомбы / некрополи, Шутгарт, Plunderous Plains, эпики, Frozen Labyrinth,
  Immortal Plateau) станет измеримым; (1) узлы на каждом слое геодаты; (2) плотность по тесноте (1 000 / 500 в городах, замках,
  подземельях); (3) сетка внутри городов и замков, двери — типизированные рёбра; (4) якоря для отрезанных компонент (NPC, РБ,
  квест, телепорт); (5) типизированные связи `route_links.json` (нутро катакомб, корабли, нырок, Pagan Temple, этажи ToI, логова
  эпиков с условиями); (6) пересборка на этой машине при остановленном сервере, затем `reach_test` и coverage; размер `routes.json`
  (24,6 МБ, загрузка 92 с) — возможна смена формата. Квиз: плавание, порог приёмки, порядок областей; вопрос владельца 13.12 —
  бежать и плыть ко входам катакомб и некрополей (сейчас только через гида Семи Печатей), нутро подземелий.
- [ ] **E7. Выученные дороги, правка, перила.** Факты: учатся не меньше (см. выше), линий «мало» из-за потолков и вытеснения; учёба —
  только после 2+ неудач или к забаненному NPC (`AiMove.java:1375–1378`); выученную дорогу можно только удалить целиком; ребро
  графа — перерисовать (концы заперты) или закрыть в обе стороны; узел не двигается; выбор линии — допуск 6 px, слои выключены по
  умолчанию, при открытом черновике выбор заблокирован; автодетектора «дёргается / сквозь перила» нет; `reach_test` рёбра графа
  геодатой не проверяет. Делать: (1) счётчики в редакторе, потолки с индексом по регионам, дедуп, чистка мусорных 2-точечных;
  (2) «сделать дорогой» — выученная → правка; (3) редактор: точки выученной дороги, сдвиг узла, запрет одного направления,
  удаление вершины, **правка «стена»** (линия / полигон; её учитывают `AiPath` и рёбра графа) — инструмент для перил; удобный
  выбор; (4) автодетектор дёрганья (развороты в радиусе 150 за 10 с без продвижения) → горячие точки с причиной на слое карты,
  подтверждение в один клик либо мягкая цена после N случаев; (5) проверка всех рёбер графа и выученных отрезков в обе стороны;
  (6) точечно — горячие точки прогона (N5), первая — Dark Elven Village `13464,17256,-4568`. Квиз: авто-стена или только
  подсказка; править ли геодату.
- [ ] **E8. Мусор: оценка вещей по рейтам.** (13.12: из пункта (0) сделаны семена / Harvester и «один лот на предмет» — итерация 1 ниже; порог ценности и потолок лотов сняты квизом; остальное открыто.) Причины: цены — статический KB «для x25» (`gen_market_prices.py`), рейты и флаги книг
  модуль не читает (`AiReflex.java:1053` — `giveAvailableSkills(false, true, true)`); книги всегда NPC (`AiBag.java:706`);
  незнакомое → склад (`AiBag.java:718`); части и рецепты торговцу почти не идут (правило 16.11, `AiBrain.java:851–854`); у стаков
  нет минимальной ценности лота, число лотов не ограничено (`AiBazaarBot.java:613`), переоценки нет, лот 48 ч и снова;
  урожай сдаётся только из сумки (`AiManor.java:385–397`). Делать: (0) **срочно**: семена и Harvester — инструмент манора (в сумке,
  не на склад, не докупать при запасе на складе), стартовый мусор — продать / уничтожить, урожай со склада — менеджеру, минимальная
  ценность лота, один лот на предмет, потолок лотов на бота; (1) единая функция ценности (новый файл логики — триггер
  архитектора): рейты из `RatesConfig` (шанс и количество дропа / спойла, адена, манор, награды квестов) → «редкость» предмета;
  книги — `AUTO_LEARN_SKILLS && AUTO_LEARN_SKILLS_WITHOUT_ITEMS`; спрос — желания ботов и клана, план крафта, история сделок;
  итог KEEP / STORE / MARKET / NPC / CRYSTAL / DESTROY; рецепт и часть ценны только при плане, грейде и крафтере; (2) ревизия
  личных и клановых складов и разовая чистка с сухим прогоном; (3) правила Рынка и чистка лотов; (4) ключи `life.ini` с единицами;
  (5) харнесс `tools\worth_test` (x1 / x5 / x25, книги вкл / выкл; прогон этого журнала: из 1 330 лотов должно остаться < 150).
  Квиз: уничтожать ли; менять ли правило 16.11; поддерживать ли сервер «книги включены» целиком (покупка и изучение).
- [ ] **E9. Квесты: все проходимы + отладчик.** Факты: в плане 240 из 342 квестов журнала (пропущено 102: 63 мини-игры и «не тот
  вид», 7 `NOT_FOR_BOTS` …); баны и «закрыт для всех» — только в памяти JVM; команды ГМа и слоя карты по квестам нет; харнесса,
  который проводит бота по шагам, нет. Делать: (1) **лаборатория квестов** (по образцу `AiCraftLab`, тело только для теста):
  `//aibot quest <бот> take <id> / drop / status / reset`, `//aibot questlab <id>` и `all` — бот нужной расы / класса / уровня
  проходит ровно этот квест, итог PASS / FAIL (шаг, код причины, координата); матрица по всем квестам; (2) журнал квестов по
  событиям и файл состояния (сдано / брошено / причина — переживает перезапуск), страница редактора и слой «Квесты» (цепочка, шаг
  бота, место провала, телепорт ГМа); (3) аудит без игры `tools\quest_audit_test` для ВСЕХ квестов датапака: NPC и мобы есть и
  достижимы, уровни, источники предметов по `addKillId`, скриптовые спавны, раса / класс из скрипта, пред-квесты (274 требует
  ожерелье из 271), вместимость (мобов против ботов); (4) системные фиксы: N3 — не брать квест, чей шаг закрыт (проверка до поездки);
  качели hunt ↔ quest; выбор с учётом толпы, родины и цепочек; следующий квест не после одного убийства; (5) по матрице — квесты
  162, 330, 407, 408, 164, 412, 401–403, 158, 102, 276, 161, 38, 106, 103, 324, 169; (6) приёмка: все квесты в области —
  PASS в лаборатории, в живом прогоне сдано / взято ≥ 85 %. Квиз: какие виды в области (саги, Кетра / Варка, клановые, петы).
- [ ] **N7. Шмот 20–26 ур.**: оружие ниже грейда при 50–160 тыс. адены — главная причина смертей и побегов; разобрать `AiOutfit` /
  поход за D-оружием. [ ] **N8.** Стража убивает ботов (6): красный в городе / у стартовых полян. [ ] **N9.** Уборка призванного
  NPC силой не должна трогать XML спавнов ядра. [ ] **N10.** Семена манора без шаблона предмета — список пропуска. [ ] **N11.**
  Не собирать пати с ботом, которому пора за профессией. [ ] **N12.** Спутник: `moved 0` при следовании.

**Порядок (рекомендация).** Волна 0 — малые и безопасные: E2, отмена и «чёрный список» из E5, срочная часть E8, N3 из E9. Волна 1 —
инструменты: лаборатория и журнал квестов (E9), покрытие (E6 шаг 0), правки редактора и детектор (E7), категория `RAID`. Волна 2 —
большие: пересборка графа (E6), рейды (E3 + E4 + остаток E5), ценность вещей (E8). Волна 3 — квесты по матрице. E1 — как только
придут данные воспроизведения. Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем (в этой сессии кода нет).

**Изменения плана по квизу 13.12 (итерация 1, ADR-0058).** (1) **Чёрного списка РБ не будет** (владелец: «зачем чёрный список?
почему нельзя пробить дорогу до каждого вида монстра, РБ, НПЦ один раз и запомнить её… вокруг такой дороги сделать альтернативные
пути, чтобы паровозом не бегать… игроки же как-то добегают») — пункт (3) задачи E5 снят, вместо него новая задача **E10** ниже.
(2) **Квесты для всех не закрываются** (владелец: «не надо их закрывать, пусть делят монстров, как на настоящем сервере») — N3 из
E9 («не брать квест с закрытым шагом») снят: закрытого шага больше нет; формулировка плана «23 бота взяли и через 3 с бросили»
неверна — по логу 22 бота бросили квест 162 в момент закрытия, после закрытия его взяла одна Tokuna. (3) Потолка и порога лотов
нет — только «один лот на предмет» (решение 16.11 «без лимита лотов» в силе).
- [ ] **E10. Пробивка дорог до каждой цели (идея владельца 13.12; следующая итерация, большая — свой квиз, архитектор).** Для
  каждого РБ, NPC и вида монстра (группы спавна) один раз найти путь от ближайшего узла главной компоненты графа / города
  (`AiPath` без лимита ядра, геодата, этажи, двери), проверить каждый хоп и записать как постоянную дорогу (не вытесняется, в
  отличие от выученных); точка сбора рейда — на этой дороге, а не на случайном круге 1 200; вокруг дороги — параллельные полосы /
  обходы, чтобы боты не шли «паровозом» (сейчас есть только смещение полос ADR-0046). Инструмент без игры на этой машине при
  остановленном сервере + отчёт «цель — есть дорога / нет и почему»; поглощает E5 (1) (таблица доступа РБ), E6 (4) (якоря) и
  часть E7. Квиз: где считать (оффлайн-инструмент в KB или сервер лениво при первом походе), что делать с целями за NPC-входом
  и квестовыми дверями, порядок (РБ → NPC квестов → мобы).

### Итерация 1 плана 12.12e — академия, отмена рейда и «другой РБ», семена и лоты, квесты не закрываются (квиз 13.12, ADR-0058) [~] в игре не проверено
Ветка `fix/wave0-1213` (от `dev` 2026.12.12.4; не закоммичено — коммит по команде владельца). Ответы квиза — «Журнал решений» 13.12.
Устройство — ARCHITECTURE 18zzs; что было → что стало — `docs\CHANGELOG.md` 13.12.
- [~] **E2. Академия** (`AiClanCore`, `AiClan`, `AiClanLife`, `AiClanRecruit` + врезки): бот вступает в подразделение из приглашения
  (`join(clan, p, pledgeType)`, как `RequestAnswerJoinPledge`); ученик — таблица `AiClanCore.partOpen` (только чат и помощь);
  `AiClan.bots` — полноправные, `everyBot` — с учениками; вар — `warFoes`; выпуск замечает `AiClanLife.academyWatch`, бот просится
  обратно (`AiClanRecruit.askBack`). Боты-главы академий не создают (не делалось — квиз).
- [~] **E5 (5). Отмена рейда и «другой РБ»** (`AiRaid.cancel / switchBoss`, слова — `AiClanTalk.raidOrder`, ГМ — `//aibot raid`,
  кнопки Cancel / Other RB на вкладке Clans). Остальное из E5 (точка сбора по геодате, таблица доступа, планировщик пути сбора) —
  не делалось; пункт (3) «чёрный список» снят, пункт (4) «не тот же босс дважды» закрыт командой «другой РБ» только вручную.
- [~] **E8 (0). Семена, Harvester, лоты** (`AiManor`, новый `AiManorTown`, `AiBag`, `AiBazaar`, `AiBazaarBot`): «предметы манора»
  (нужное — в сумке, норма 25; лишние семена — на Рынок; сумка + склад считаются вместе; семена с Рынка раньше замковых;
  Harvester один); один лот на предмет (`mergeStacks`, `topUp`). Не делалось из E8 (0): стартовый мусор продать / уничтожить,
  урожай со склада клана, минимальная ценность лота и потолок лотов (два последних сняты квизом).
- [~] **Квесты для всех не закрываются** (`AiQuest`, `AiQuestWork`): стоп-лист Core 18.11 убран, осталась строка журнала `TROUBLE`.
- [~] **Найдено и исправлено по ходу**: русские команды живого главы в клан-чате не срабатывали (регэксп `\b` у кириллицы на
  JDK 19+ без флага `U`; восемь шаблонов `AiClanTalk` → `(?iuU)`); та же ошибка в `AiBazaarBot` (слово покупателя «лот» / «трейд»
  кириллицей, `(?U)`); пустая ячейка заголовка списка кланов на вкладке Clans.
- [~] **По ревью инвариантов (12 находок)**: исправлено — ученик чужого клана не берётся помощником в рейд (`AiRaid.free`);
  «смени цель» / «change target» — приказ только при идущем рейде (`RaidOrderKind.OTHER_SOFT`); `switchBoss` перечитывает фазу
  перед заменой рейда; условие мира «вернуть члена» не называет ученика (`AiClanWar.conditions`); полезность кланового шмота
  считается и по ученикам (`AiClanLife.usefulForClan`); вкладка Clans — «полноправные+ученики» (`AiClanBoard.people`) и строка
  «Academy» на странице клана. Остальное — задачи ниже и «Остаточные риски» ADR-0058.
- Проверки без игры (13.12, сервер остановлен; модуль собран JDK 27 против `server\libs\*`, 153 файла; дерево — `9112777` + дифф ветки):
  - ГОТОВО: `clan_academy_test` — CLAN ACADEMY TEST ALL OK (146); `raid_orders_test` — RAID ORDERS TEST ALL OK (552);
    `manor_seed_test` — MANOR SEED TEST ALL OK (123); `lot_merge_test` — LOT MERGE TEST ALL OK (75); `quest_work_test` — QUEST WORK
    TEST ALL OK (140), THRESHOLD TEST ALL OK (36).
  - ГОТОВО, регрессия: `hunt_fixes_test` 295, `companion_test` 756, `wiring_test` 123, `gm_price_test` 41, `sweep_test` 46,
    `add_cmd_test` 175, `goals_lock_test` 38, `conflict_test` 38, `pvp_karma_test` 43, `feud_test` 119, `bag_test` 78,
    `party_prof_test` 20, `press_test` 69, `signs_test` 70, `supply_test` 147, `craft_chain_test` 100, `mana_rest_test` 82,
    `trip_seller_test` 19 — все ALL OK; `python tools\html_layout_test\check_layout.py` — 159 файлов, 217 проверок, 0 проблем.
  - ГОТОВО: `setup\09_build_bots` — `BUILD SUCCESSFUL`, `SETUP 09 FINISHED` (13.12 01:32; H19a–c и H20a–c — already present).
  - НЕ ГОТОВО: `clan_trial_test` — `ClanTrialTest` 233 ALL OK, блок H19 — 4 из 61 упали (задача ниже; не из этой правки).
  - НЕ ОЦЕНЕНО: `enchant_test` (`BagEnchantTest`) — нужен датапак из git-паков, на этой машине не разложен.
  - Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.
- **Найдено по ходу, не сделано (задачи):**
  - [ ] `tools\clan_trial_test\run.ps1`: блок H19 в варианте «[tree]» ждёт дерево ядра без крючка и падает на 4 проверках, когда
    шаг 09 на этой машине уже ставил H19 (`ClanTrialTest` при этом 233 ALL OK). Сделать, как в `cursed_aura_test`: «крючок уже
    стоит» — не провал.
  - [ ] `AiManorTown.managerVisit` двигает адену и предметы прямыми вызовами `Player` (с Core 19.11b, «как
    `RequestProcureCropList` / `RequestBuySeed`») — мимо `AiSocial`; привести к правилу или записать исключением.
  - [ ] Файлы выше лимита ~800 строк, выросшие этой работой: `AiRaid` 3 441, `AiCombat` 2 335, `AiClan` 1 876, `AiSiege` 1 811,
    `AiClanCore` 1 238, `AiClanWar` 1 222, `AiClanRecruit` 1 038, `AiBazaar`, `AiQuest`, `AiBotManager` — деление отдельными
    задачами (архитектор). Следующий шов манора назначен: замки → `AiManorCastle`, правила → `AiManorRules`.
  - [ ] Боты-главы не набирают академию сами (квиз: «только по приглашению игрока») — если понадобится, отдельный квиз.
  - [ ] Рынок на доске покупает «по номеру строки лота» без сверки предмета: склейка лотов (`mergeStacks`) или пустая строка,
    убранная сделкой (`take0`), между показом страницы и нажатием сдвигают строки — покупатель может получить соседний предмет
    (цена и наличие перепроверяются). Слать в команде кнопки id предмета и сверять его в `AiBazaar.take`.
  - [ ] Урожай в сумке всегда KEEP (`AiManor.bagUse`): урожай, который местный замок не закупает, копится — на Рынок он идёт
    только визитом к Manor Manager (`listLeftCrops`), без долива. Правило «лишний урожай» — отдельный квиз.
  - [ ] Отмена рейда в тот же тик, что и смерть босса, снимет победивший рейд без дележа (фаза читается под `ORDERS`, путь
    смерти босса замок не берёт); `carry` читает живых помощников без замка. Окно — один тик; чинить вместе с делением `AiRaid`.
  - [ ] Вопрос владельцу: правило `AiCoach` «смертельный уровень» (Core 16.11 — квест закрыт боту ниже «сильнейший убийца − 2»
    на 6 ч) — личное, по своим смертям; оставлено. Снять, если «не надо их закрывать» относилось и к нему.
- **Проверить в игре** — «Следующая сессия», первый пункт.

### Итерация 2 плана 12.12e — инструменты: лаборатория и журнал квестов, покрытие графа, правки редактора и детектор (квиз 13.12, ADR-0059) [~] в игре не проверено
Повод (владелец, 13.12 ночь, после итерации 1): «Не надо пока [коммитить]. Давай делать следующий этап и только тогда новый PR
подготовим: Инструменты: лаборатория квестов, покрытие графа, правки редактора и детектор». Ветка та же — `fix/wave0-1213`, один
PR на обе итерации. Задачи плана: E9 (1)–(3), E6 (0), E7, категория `RAID`.

**Квиз 13.12 (ответы владельца).**
1. Лаборатория квестов, бот — **«быстрый честный»**: тестовый бот нужной расы / класса / уровня со шмотом и расходниками по
   уровню (как в лаборатории крафта), телепорт в город стартового NPC, дальше сам; квестовые предметы падают как на сервере
   (без множителя крючка H12). Выдачи — только в лаборатории.
2. Матрица `//aibot questlab all` — **пачками по 10**: каждому свой квест, предел 40 минут на квест → FAIL TIMEOUT с шагом и
   координатой.
3. Результат — **страница «Квесты» в редакторе карты + слой карты**: таблица PASS / FAIL, шаг, причина; клик — место провала и
   телепорт ГМа; журнал квестов живых ботов в файле состояния (переживает перезапуск).
4. Детектор дёрганья — **только подсказка**: горячая точка на слое карты с причиной и числом случаев; стену ставит владелец.
5. «Стена» — **правка поверх геодаты** (файл правок дорог; геодата не меняется; учитывают поиск пути ботов и рёбра графа).
6. Выученные дороги — своими словами: «Я не понимаю пока, как отличить мусорную дорогу от полезной, которая ведёт до моба
   нужного, РБ или ещё чего-то полезного, да и просто в качестве разведки они полезные. Давай пока не убирать и без потолков,
   просто отмечать потенциально мусорные в отдельный фильтр, по которому их можно будет руками выделять и удалять (Shift + клик —
   добавить в выбор для массового удаления)». Чтение агента: потолок дорог (400) снимается, авто-удаления нет; потолки тупиков
   (200) и ловушек (300) не тронуты — это другой механизм (ловушка закрывает место для ботов).
7. Сверх названного — взято всё: **категория `RAID`** в debug.log, **команды ГМа для живых ботов**
   (`//aibot quest <бот> take / drop / status / reset`), **аудит квестов без игры**, **проверка всех рёбер графа** геодатой.
8. Вопрос владельца: «А катакомбы мы будем дополнять с некрополями и как до них бежать + плыть под низом там? Или боты уже знают,
   как в них заплыть?» — ответ по коду: не знают. Сейчас бот попадает в катакомбу / некрополь только через гида Семи Печатей в
   городе (нога `ENTER`, ADR-0049, `AiJourney.java:7`), пешком и вплавь ко входу не ходит; вода глубже 60 в графе не ходится
   (`RouteGen.java:46` `WADE_DEPTH = 60`); внутри подземелий графа нет. Это задача E6 (волна 2: плавание, нутро катакомб,
   типизированные связи) — в её квиз добавлен вопрос «плыть ко входам некрополей»; инструмент покрытия этой итерации покажет
   каждое подземелье дырой с причиной.

**Сделано** (устройство — ARCHITECTURE 18zzt; что было → что стало — `docs\CHANGELOG.md` 13.12; не закоммичено — коммит по
команде владельца, один PR на обе итерации).
- [~] **E9 (1). Лаборатория квестов** (`AiQuestLab` — тело только для теста; `AiQuestLabRun`, `AiQuestLabFile`, `AiQuestLabCast`):
  `//aibot questlab <id> | all | status | stop | end | clear | report`; бот `Ql…` нужной расы / класса / уровня (`min + 2`) со
  шмотом плана класса и расходниками, у гейткипера города стартового NPC, квест навязан строго; пачка 10, предел 40 минут;
  вердикт PASS / FAIL (код, шаг, место) / SKIP; `questlab.json` переживает перезапуск (идущие — обратно в очередь, боты — в
  уборку). Множитель H12 и ускорение лаборатории крафта на него не действуют. От живых ботов отрезан (пати, обмен, клан,
  дуэль, PvP, рейд, общий запрет места).
- [~] **E9 (2). Журнал квестов живых ботов** (`AiQuestLog`, семь точек в `AiQuest`): взят / шаг / сдан / брошен / проблема /
  отказ NPC / таймаут с кодом причины и местом; счётчики по квесту навсегда, кольцо 2 000 событий; `quest_log.json`.
- [~] **Команды ГМа для живых ботов**: `//aibot quest <бот> take <id> | drop | status | reset` (`AiQuest.force / gmDrop /
  status / resetBans`; заявку применяет тик квеста самого бота).
- [~] **E9 (3). Аудит квестов без игры** (`tools\quest_audit_test`, Python): план против KB, скриптов датапака и отчёта
  достижимости → `quest_audit.json`.
- [~] **E6 (0). Покрытие графа и проверка рёбер** (`tools\coverage_test`): решётка 128 по всем слоям геодаты, заливка от
  главной компоненты графа, причина каждой дыры; все рёбра графа и выученные дороги — `canMoveToTarget` с перепроверкой
  `AiPath` → `coverage.json`, `edges.json`.
- [~] **E7. Стена и правки редактора** (`AiWalls`, `AiRouteEdits`, врезки `AiRoutes` / `AiPath` / `AiMove`; `map_tools.js`):
  правка `wall` поверх геодаты (A*, хопы, прямые проверки ходьбы, рёбра графа); сдвиг узла `move`; запрет одного направления
  (`block` + `oneway`); удаление вершины ломаной; «сделать дорогой»; допуск клика шире; выбор не блокируется черновиком.
- [~] **E7. Детектор дёрганья — подсказка** (`AiHotspots`): горячие точки по клетке 256 из сигналов `AiMove` и детектора
  разворотов; слой карты, снятие точки; `hotspots.json`. На ходьбу не влияет.
- [~] **Выученные дороги** (`AiLearned` + `AiLearnedJunk`, `AiLearnedProblems`): потолок 400 снят, авто-удаления нет; фильтр
  «мусор» (`SHORT` / `ON_GRAPH` / `WALL`), Shift + клик и массовое удаление; файл пишет фоновый поток.
- [~] **Страница «Квесты» и слои карты** (`AiMapApi`, `quests.html` / `quests.js` / `quests.css`, `map_tools.js`): матрица,
  журнал, аудит; слои «Покрытие», «Битые рёбра», «Горячие точки», «Квесты»; вкладка «Отчёты».
- [~] **Категория `RAID`** в debug.log (`AiRaid`): созыв, состав, отряды, сбор, фазы, пати, отмена, смена босса, исход.
- [~] **По ревью инвариантов (15 находок, блокеров нет)**: исправлено — адена и предметы не ходят между тестовым и обычным
  ботом (`AiSocial.giveAdena / giveItem`); тестовый бот не вступает в клан; неудалённый тестовый персонаж остаётся в списке
  уборки и после перезапуска, `clear` до уборки отказывает, повтор удаления раз в 5 минут; файлы дорог и горячих точек пишет
  поток-демон, сбой записи не теряет данные; дорога сквозь стену не считается «дорогой есть» (`leadsTo`); `_nextChoose`
  volatile; слово `report` принимает и страница. Остальное — задачи ниже и «Остаточные риски» ADR-0059.
- **Первые замеры инструментов** (13.12, сервер остановлен; отчёты лежат в `server\game\data\aibots\reports` — видны на
  странице редактора):
  - Покрытие (`COVERAGE DONE regions=139 sites=9579905 linked=8015881 near=4404469 pct=46.0 holes=5175436`): из 9,58 млн мест
    мира в 3 000 пешком от узла графа лежит 46,0 % (без подводных мест — 57,2 %); достижимо от графа в обе стороны 83,7 %.
    Дыры по причинам: WATER 1 884 395, NO_GRID (графа рядом нет) 1 593 313, ONEWAY 880 613, ISLAND 299 058, DROPPED (кусок
    графа, отрезанный от главного) 259 866, NOPATH 165 277, FLOOR 91 321, ENTRANCE 1 593. Граф: 21 731 узел, 137 023
    направленных ребра, 207 компонент, в главной 19 934 узла, ещё 300 — в компонентах, куда ведёт телепорт (Talking Island).
    Хуже всего из областей владельца: катакомбы и некрополи 0,2 %, Pirate Tunnel 4,6 %, Schuttgart 17,3 %, Frozen Labyrinth
    20,2 %, Iris Lake 25,2 %, Field of Silence 28,4 %; из 196 областей клиента — 19 ниже 10 %, 54 выше 80 %, медиана 60,4 %.
  - Рёбра (`EDGES DONE edges=137023 broken=0 detour=23 learned=400 learnedBroken=2`): непроходимых рёбер графа нет; 23 ребра
    проходятся только обходом; из 400 выученных дорог 2 непроходимы (обе у Глудио, около −15 000, 124 400 — причина не
    разобрана), 289 — с обходом; 288 928 отказов на шагах не длиннее 100 не судятся (счётчик `near`), 13 рёбер не проверены.
  - Аудит квестов (`QUEST AUDIT DONE quests=345 ok=90 warn=113 fail=37 skip=105`): находки — `MOB_NO_SPAWN` 48,
    `KILL_ID_MISMATCH` 51, `UNREACHABLE` 57, `REACH_FAR` 96, `SCRIPT_SPAWN` 35, `LOW_CAPACITY` 22, `MOB_DANGEROUS` 10,
    `COND_MISMATCH` 9; SKIP — 63 мини-игры и не-квесты, 27 с проблемами плана, 7 «не для ботов», 5 без спавна стартового NPC.
    Список FAIL и находки по каждому квесту — на странице «Квесты» (вкладка аудита) и в `quest_audit.json`.
  - Достижимость (`REACH DONE pairs=2689 ok=2524 fail=143 viaEntrance=22`) — без ухудшения против 11.12.
- Проверки без игры (13.12, сервер остановлен; модуль собран JDK 27 против `server\libs\*`; дерево — `9112777` + дифф ветки):
  - ГОТОВО, новые: `quest_lab_test` — QUEST LAB TEST ALL OK (2417); `quest_log_test` — QUEST LOG TEST ALL OK (82); `walls_test` —
    WALLS TEST ALL OK (185); `hotspot_test` — HOTSPOT TEST ALL OK (1105); `map_api_test` — MAP API TEST ALL OK (126);
    `coverage_test -SelfTest` — COVERAGE SELFTEST ALL OK (74); `quest_audit_test -SelfTest` — QUEST AUDIT SELFTEST ALL OK (29);
    страницы под Node — QUESTS PAGE CHECK ALL OK (150), MAP TOOLS CHECK ALL OK (122), `node --check` трёх скриптов.
  - ГОТОВО, изменённые: `raid_orders_test` — RAID ORDERS TEST ALL OK (567); `quest_work_test` — QUEST WORK TEST ALL OK (141),
    THRESHOLD TEST ALL OK (36).
  - ГОТОВО, регрессия: `walk_test` 112, `perf_test` 525, `hunt_fixes_test` 295, `goals_lock_test` 38, `route_links_test` 73,
    `wiring_test` 123, `companion_test` 756, `clan_academy_test` 146, `lot_merge_test` 75, `manor_seed_test` 123, `gm_price_test`
    41, `sweep_test` 46, `add_cmd_test` 175, `cursed_aura_test` 184, `puppet_test` 556, `powers_test` 571, `quick_test` 236,
    `banter_test` 283, `witness_test` 104, `temper_test` 1752, `translit_test` 182, `outfit_test` (61 / 77 / 56 / 25 и сверка
    оценок), `conflict_test` 38, `pvp_karma_test` 43, `feud_test` 119, `bag_test` 78, `party_prof_test` 20, `press_test` 69,
    `signs_test` 70, `effect_watch_test` 28, `supply_test` 147, `craft_chain_test` 100, `mana_rest_test` 82, `trip_seller_test`
    19, `world_health_test` 74 — все ALL OK; `python tools\html_layout_test\check_layout.py` — 170 файлов, 217 проверок,
    0 проблем.
  - ГОТОВО: `setup\09_build_bots` — `BUILD SUCCESSFUL`, `SETUP 09 FINISHED` (13.12 18:12; все крючки — already present;
    страницы `quests.*` и `map_tools.js` на сервере совпадают с исходниками; `route_edits.json` и `learned_routes.json` сборкой
    не тронуты).
  - НЕ ГОТОВО: `console_test` — FAILED 1 из 273: «white list: ChatTranslitToLatin is in it» (ключ настроек не внесён в белый
    список страницы с коммита `8221626`, ADR-0043; не из этой работы — задача ниже). Вторая упавшая проверка того же харнесса
    («9 вкладок карты») была от этой работы — вкладок стало 10 («Отчёты»), харнесс поправлен.
  - НЕ ГОТОВО: `clan_trial_test` — блок H19, 4 из 61 (задача итерации 1; `ClanTrialTest` 233 ALL OK).
  - НЕ ОЦЕНЕНО: страницы редактора в браузере — расширение браузера у агента не подключено; `enchant_test` — нужен датапак из
    git-паков.
  - Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.
- **Найдено по ходу, не сделано (задачи):**
  - [ ] `tools\console_test`: ключ `ChatTranslitToLatin` (`life.ini`, ADR-0043) не внесён в белый список страницы «ИИ и
    спутники» — проверка красная с коммита `8221626`. Внести ключ в список `AiConsole` либо убрать ожидание из харнесса.
  - [ ] Инструмент покрытия, уточнения первого замера (сделаны ведущим в `CoverageTest` / `CoverageEdges`, самопроверкой не
    покрыты): компоненты графа, куда ведёт телепорт, — семена; шаг не длиннее 100 — `NEAR`, не судится. Дописать случаи в
    `CoverageSelfTest`. Знаменатель включает морское дно (WATER — 20 % мест): отдельный показатель «по суше» в отчёте. Шаги
    короче 100 судить поиском с малой дистанцией «прибыл». Двери не грузятся.
  - [ ] Две непроходимые выученные дороги у Глудио (ключи `1797118110478:-12736:122816`, `1797120723479:-12641:122761`) —
    посмотреть на слое «Битые рёбра»; вероятно, порог лавки Harmony (не проверено).
  - [ ] Боты лаборатории крафта не отрезаны от `AiSocial.giveAdena / giveItem` так, как боты лаборатории квестов (у них —
    закрытый клан и свой Рынок): выровнять одним правилом.
  - [ ] `AiQuestLog` пишет `quest_log.json` из потока отметки события (не чаще раза в минуту, файл мал) — перевести на
    поток-демон, как `AiLearned` / `AiHotspots`. Тупики (`AiLearnedProblems`) при сбое записи теряют запись до следующего
    изменения — завести признак «грязно».
  - [ ] `//aibot routes reload` в первые 30 с после новой выученной дороги теряет её (файл ещё не записан) — перед
    перезагрузкой звать `AiLearned.flush`.
  - [ ] Команда ГМа `quest … take` держит живого бота вне походов в город и дел Семи Печатей, пока квест не кончится
    (навязанный квест идёт раньше режимов `AiGoals`) — решить, нужен ли предел времени.
  - [ ] Тестовый бот лаборатории входит в счёт толпы квеста (`AiQuestWork.noteHunting`) и может выучить дорогу, ловушку или
    тупик, как живой; страница `/api/questlab` и `status` не показывают список уборки (`remove`).
  - [ ] Категория `RAID`: приход каждого бота на сбор и качели «баф ↔ сбор» не пишутся — нужно новое состояние участника.
  - [ ] Квесты стартовых деревень названы числами в двух местах (`AiQuest.FIRST_SHOT_QUESTS` и `AiQuestLabCast.VILLAGE_QUESTS`):
    завести в `AiQuest` одну карту «раса → квест».
  - [ ] Файлы выше лимита ~800 строк после этой работы: `AiLearned` 891 (шов назначен: отложенный писатель и `write` — в
    отдельный помощник), `AiQuest` 2 478, `AiMove` 2 518, `AiRoutes` 1 845, `AiPath` 1 066, `AiMap` 1 050, `AiRaid` 3 617,
    `AiBotManager` 3 178, `AiCraftLab` 1 251, `AiGoals` 1 782; страницы `map.js` 2 396, `quests.js` 1 179, `map_tools.js` 925.
  - [ ] Стена не действует на бой: `canMoveToTarget` в `AiHunt`, `AiCombat`, `AiTactics*`, `AiSiegeDefence` и погоня автоплея
    ядра стен не знают — если боты будут лезть сквозь стену в бою, отдельный квиз.
- **Проверить в игре** — «Следующая сессия», первый пункт.

### Core 12.12d — «свежий мир»: квесты до конца, умения по оружию, пет первым, проклятый меч с земли (квиз 12.12, ADR-0056) [~] в игре не проверено
Повод (владелец, 12.12, прогон 14:24–16:53 с миром с нуля, ~280 ботов 1 уровня): «ситуация всецело очень плохая… сборка сломалась
после перехода на одну нейронку?» + наблюдения: Garka (орк 5 ур.) кидает Spoil и убегает; брошенные квесты; PvP без умений (Vraula /
Fenina); проклятый меч лежит на земле; Alira, Galrik, Rolira не нашли мобов квеста; дуэль без боя; что с задачей модели при реплике
игрока; Yaznyr «танковал не петом, а лицом». Разбор причин — ADR-0056 (таблица) и «Проверенные факты» ниже.
Квиз 12.12 (ответы владельца): квесты — «Я хочу выяснить причину по которой они не находят или бросаются и фиксить причину а не
блочит квесты. Я хочу чтобы квесты работали и проходились, пойми»; дальник без атакующего заклинания — «Бьёт оружием»; умения
бойцов — «По оружию в руках»; меч на земле — «Трое ближайших 20+»; маг с живым боевым петом — «Пет первым»; пауза квеста после
смерти — «Не дольше 30 минут»; множитель квестовых предметов ×3 — «Вернуть ×1»; толпа на квесте — «А почему не искать другой
подходящий по классу и рассе и текущему уровню квест? Если такого нет а квест переполнен, то можно посмотреть следующий доступный
квест в пределахнескольких уровней выше и проходить его, скипнув переполненный. Но если бот скипнул квест из-за переполненности -
это должно быть отдельно отображено я не хочу поломанные квесты мешать с переполненными».
- [~] **Квесты** (`AiQuest`, новый `AiQuestWork`, `AiKb`): множитель квестовых предметов ×1 (шаг 10; подпись в шаге 16); прогресс
  вместо таймера; «закрыт для всех» — только если шаг никто не прошёл за 6 ч, проход снимает запрет; переполненный квест
  (ботов ≥ max(4, мобов × 2)) не берётся — строки `CROWDED` / `QUESTS CROWDED`; проба мобов скрипта после круга по NPC (12 убийств
  без предмета — следующий вид, до 40 у дающего); источник предмета по факту убийства, сбор у мобов недостающего; частичная сдача
  открытой охоты = сдано; пауза ≤ 30 мин и ≤ +2 уровня.
- [~] **Дороги** (`AiJourney`, `AiPath`, `AiBot`, `AiData`, `AiHunt`): телепорт «туда, где стою» в план не входит; односторонний порог
  (арка лавки Harmony: по геодате войти можно, выйти нельзя) бот переходит так же, как вошёл, — `AiPath.threshold` +
  `AiMove.crossThreshold`, строка `THRESHOLD` (квиз 12.12: «Выходить, как вошёл»; первая версия «путь в карман не ведёт»
  снята — владелец: «Зачем обрывать им магазин?»); место, где бот тонул, — ловушка; «на месте» — только на своём этаже (±800).
- [~] **Бой** (`AiTactics`, `AiTacticsFight`, `AiTacticsKite`, `AiHunt`, `AiBot`, `AiPvp`): в ротации только умения под оружие в
  руках (Power Strike вернулся); без дальней атаки бот не кайтит, бьёт оружием; мистик с боевым петом — пет первым (4 с), моб на
  хозяине — хозяин за пета; дуэль раньше остальных дел, занятый рейдом / осадой / фестивалем вызов не принимает.
- [~] **Проклятое оружие** (`AiCursed`, `AiHunt.loot`): к мечу на земле — трое ближайших свободных 21+; ниже 21 не поднимают.
- [ ] **Не сделано, вынесено**: (1) геодата лавки Harmony (`19_21`) не правилась — порог переходит правило модуля;
  (2) дорога к Thalia (квест 408) в обход озера — ручная дорога 16.11 в `route_edits.json` сервера идёт по дну, провести новую в
  редакторе карты на работающем сервере; (3) спуск к Kirunak (квест 164) — дорога в редакторе карты; (4) квест 20 (ферма зверей);
  (5) жалоба на дуэль — нужен `debug.log` с машины пользователя, причина не подтверждена; (6) деление `AiQuest.java` (2 270 строк) и
  `AiCursed.java` (908); (7) выбор троих к мечу — по прямой, а не по дороге с телепортами; (8) порог «21+» вместо «20+» (правило
  ядра о держателе до 20 ур.) и порог толпы «мобов × 2» — подтвердить у владельца; (9) «квест на несколько уровней выше» взять
  нельзя — уровень проверяет скрипт квеста: при переполненных подходящих бот качается, список пересматривается раз в минуту.
Проверенные факты 12.12 (журналы прогона, код ядра): java0 — 26 WARNING, 0 SEVERE; модель — 657 запросов, p50 2,36 с, p90 8,96 с,
таймаутов 0, 2 прерывания — обе задачи вернулись в очередь (`AiLlm.requeue`, до 6 прерываний; реплика бот ↔ бот при прерывании
теряется); 261 `GIVEN UP`, из них 205 — «3+ bots stuck»; закрыто 17 квестов; паузы: 132 × 25–30 мин, 20 × 180 мин, 20 × ~6 ч; 53
побега из воды, 41 — в озере у 47 000, 74 000; четверо самых отсталых ботов — орки-мистики; 46 % сторон боёв бот — бот без каста;
Zariche упал 16:36:39, через ~20 с поднят ботом 13 ур. обычным лутом, 30 убийств без смерти; Akamanah не появлялся; Kirunak (27021) —
один спавн 8837, 78441, −3727; лавка Harmony: из −15009, 124441, −3120 обратный поиск замыкается на 77 клетках; шаг 10 ставил
`QuestItemDropAmountMultiplier = 3` (в ядре по умолчанию 1).
Гейты 12.12 (сервер остановлен): компиляция модуля JDK 27 — проходит; QUEST WORK TEST ALL OK (94) и THRESHOLD TEST ALL OK (36, геодата `19_21`); HUNT FIXES TEST 295; WALK TEST 112;
ROUTE LINKS TEST 73; GOALS LOCK TEST 38; SWEEP TEST 46; COMPANION TEST 756; CURSED AURA TEST 184; WIRING TEST 123; PERF TEST 525;
RulesKeepTest 147; RatesTest 60. Шаг 09 собран на сервер 12.12 18:18 (`SETUP 09 FINISHED`, шаг 10 внутри — `SETUP 10 FINISHED`;
в `server\game\config\Rates.ini` `QuestItemDropAmountMultiplier = 1`). Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.

### Core 12.12c — пять правок по прогону 12.12: не кучей, проклятое оружие, `/unstuck` на месте, «согласен» = в клане (квиз 12.12, ADR-0055) [~] в игре не проверено
Повод (владелец, 12.12, со скриншотом): 1) вне пати боты слипаются и стоят друг в друге; 2) маги с проклятым оружием не бьют монстров
с руки; 3) с проклятым оружием пару раз переодевали своё оружие; 4) новые боты зациклились на поляне гремлинов и читают `/unstuck`
внутри неё; 5) приглашение в клан: «согласен» не срабатывает, «истекло», с другой локации — никогда. Разбор причин — ADR-0055 и
«Проверенные факты» 12.12 (ни одна не от кэша ADR-0054).
Квиз 12.12 (ответы владельца дословно): слипание — «Только шаг в сторону. Пртом подход к мобу желательно, тоже с разных траекторий
делать, потому что бегут они к нему тоже "друг в друге". Ну и это проблема когда они ругаются за монстров и пытаются подраться в мирной
зоне. Кстати, » (фраза оборвана — продолжение спросить); проклятое оружие — «Бьёт мечом, руки заперты»; `/unstuck` — «То же, и до 12
уровня не делят место. + пожалуйста посмотри чтобы они SoE /unstuck делали правильно относительно дистанции до места куда хотят
сделать /unstuck, SoE … Так надо со всеми локациями, если оно глобально сломалось»; клан — «"Согласен" = сразу в клане».
- [~] **Не кучей** — `AiTacticsPos.huntSpread` (из `AiBot.pump`, раз в 1,2 с; только охотящийся бот вне пати, не в касте, не сидя, не в
  осаде): стоит со «старшим» игроком ближе 30 (живой игрок — всегда старший, из ботов — меньший id) — у моба шаг на своё место по дуге
  на том же расстоянии (`heapRank`, `arcSlot`, `arcStep`, `arcSpot`, `roomAt`; места через 70, свободно при 55, прямой проход), не у
  моба — `AiMove.sideStep`; бежит к мобу дальше 250 со старшим ближе 45 — раз на моба бежит к своему месту (`approachRadius`: 60 ближний
  бой, 400 дальний). Цель не меняется. Строка debug `HUNT not in a heap: …`.
- [~] **Проклятое оружие** — рука: `AiMana.hand(…, cursed)`, `manaMatters`, `mysticOnMana` (лестница маны держателю не нужна),
  `AiTacticsFight.pveTick` (не кайтит), `AiCombat` (бьёт с руки раньше плана умений). Руки заперты: `AiSocial.handsLocked / handPiece /
  mayChange` в `equipBest`, `dressSet`, `AiAct.equip / unequip`, `AiEnchant.target / wantsStone / augment`, `AiGearGift` (ждёт),
  `AiSignsTrade.buyAll`, `AiPkDrop.unequip`. Броня и бижутерия — как обычно.
- [~] **Побег в город** — `AiHunt.mayStart` (автоплей не стартует при чтении; строка `HUNT autoplay NOT started: the bot reads …`),
  `AiTrip.readAgain` + `ESCAPE_READS` = 3 и `AiBot.escapeBroken` (сорванное чтение повторяется), `AiBot.escapeLandsInTown` +
  `LANDING_TOWN` = 6 400 (читать только там, откуда вернёт в город; иначе сначала пешком к городу): `AiTrip.escapeStep` (строка
  `TRIP ESCAPE: SoE / unstuck at … lands on this same ground …`), `AiHunt.townReplan`, повторный заход к месту квеста, `AiErrand.toTown`.
  Аварийные побеги (паника, вода, «застрял», сторож) не менялись.
- [~] **Споры за место** — `AiRival.PLACE_MIN_LEVEL` = 12, `dividesPlace` (`onSteal`, `AiFeud.onBotKilled`), `quarrelHere` (обе стороны
  вне мирной зоны: `onWarned`, `refused`, `attack`), `AiCombat.peaceBars` (бой с игроком кончается, когда в мирной зоне сам бот).
- [~] **Клан** — `AiClanRecruit.onWord` (заменил `onWhisper`): согласие шёпотом вербовщику или любому боту клана (любое расстояние),
  либо вслух рядом с вербовщиком (1 250) → `AiClanCore.invite(…, true)` → `join` сразу, без окна; отказ со словом согласия и вопрос —
  не согласие (`NOT_NOW`); `AiClanTrial` — «прими в клан» после испытания так же. Строка debug `CLAN CONSENT of …`.
- [x] Проверки (12.12 день, сервер остановлен): `tools\hunt_fixes_test\run.ps1` — HUNT FIXES TEST ALL OK, 295 (правила; точки возврата
  настоящего датапака против городов `kb\travel.json`: 22 региона «в город», самая дальняя точка 5 180, 20 «не в город», самая ближняя
  7 596; врезки по тексту); «порчи» — 14 из 14 пойманы; компиляция модуля JDK 27 — EXIT 0 (150 файлов); регресс — `walk_test` 112,
  `goals_lock_test` 38, `companion_test` 756, `sweep_test` 46, `outfit_test` (все пять частей), `wiring_test` 123, `PressTest` 69,
  `FeudTest` 119, `SignsWindowTest` 70, `PvpKarmaTest` 43, `ConflictTest` 38, `PartyProfTest` 20, `BagRoomTest` 78, `ManaRestTest` 82,
  `SupplyTest` 147, `TripSellerTest` 19 — все ALL OK; `clan_trial_test` — `ClanTrialTest` 233 ALL OK, часть H19 — **FAILED 4 из 61**
  (вариант `[tree]` ждёт рабочее дерево ядра без крючка H19, а после сборки он там стоит; к правке не относится, не чинилось — задача
  ниже). Сборка `setup\09_build_bots` 12.12 14:18 — `BUILD SUCCESSFUL`, `SETUP 09 FINISHED`. Чеки слоя — OK (карта модулей
  пересобрана). Ревью ролью-хранителем инвариантов — НЕ ОЦЕНЕНО (роли не запускались). Запуск: НЕ ПРОВЕРЕНО — за владельцем.
- [ ] **Проверить в игре** — список в «Следующая сессия», п. «Core 12.12c».
- [ ] **`tools\clan_trial_test` — вариант `[tree]` H19** падает на рабочем дереве ядра после сборки (4 проверки «крючка ещё нет»);
  сделать как в `tools\cursed_aura_test` (после сборки крючок уже стоит — проверять «стоит ровно один раз»).
- [ ] **Шаг в сторону в пати** (допущение 1 ADR-0055): сейчас только вне пати — по слову владельца расширить.
- [ ] **Оборванная фраза квиза** («…в мирной зоне. Кстати, ») — спросить владельца, что он хотел добавить.
- [ ] **Замер `huntSpread` на 500–1000 ботах** (допущение 3): раз в 1,2 с на бота — `World.getVisibleObjectsInRange` в 250.
- Мелочи: `AiTacticsPos.java` — 500+ строк (было 303, в пределах лимита); `AiHunt.java`, `AiBot.java`, `AiSocial.java`, `AiCombat.java` —
  выше лимита 800 были и до правки.

### Core 12.12b — нагрузка на процессор: кэш полей дорог, индекс NPC, истории на 4B, 8B по желанию (квиз 12.12, ADR-0054) [~] собрано на сервер, в игре не проверено
Повод: владелец — процессор 95 %, память 85 %, лаги; «8B грузит, 4B простаивает»; «глубоко продуманные решения и уже сейчас сделанные
фиксы», «не хочу, чтобы боты тупили, стояли или всплыли траблы с кэшем». Замер — «Проверенные факты» 12.12 (первая причина — игровой
сервер, вторая — 8B). Квиз 12.12: 8B — «выключить по умолчанию»; глубина — «только точные правки» (результаты те же, NPC вдали
находится до 3 с позже); дальние боты реже — «решить позже по замерам»; сервер на время работ — «отключил».
- [~] **`AiRoutes`**: штамп цен `COSTS_STAMP` и `costsChanged()` (зовут `load`, `trapAdded`, `setDanger`, `townsChanged`); кэш полей
  `FIELDS` (до 256, со второго запроса места — `FIELD_SEEN`); таблица цен рёбер на диапазон уровня `edgeCosts` (`EdgeCosts`, по позиции
  в `Flat`); поиск поля по простым массивам `searchFlat` + куча `Heap`; план дороги `plan` — прежняя очередь, цена из таблицы, пустой
  список запрещённых узлов не опрашивается; `offroad` — целочисленный отказ дальних точек; `Field._towns` — `volatile`.
  `AiData.loadKb` после замены городов зовёт `AiRoutes.townsChanged()`.
- [~] **`AiSocial.findNpc`**: промах ближнего поиска — по клеткам индекса `npcIndex()` (клетка 4 096, перестройка не чаще 3 с и только
  при поиске, запас радиуса 2 048) вместо перебора `World.getVisibleObjects()` на каждый поиск. `findNpcs` не менялся.
- [~] **Истории на 4B**: `llm\start_llm.bat` — окно 8B только при `llm\use_8b.txt` и файле модели (шаг 11 метку не создаёт);
  `AiLife.storyTurn / storyDue / chapterDue` — каждый 4-й тик при ждущей истории решение бота не ставится; отказанный запрос главы не
  считается попыткой. `life.ini` и таймауты не менялись.
- [~] **Измеритель**: строка `SYS - | PERF walking fields: N built, M from the cache (K kept); NPC index: …` в debug.log раз в 5 минут
  (`AiRoutes.fieldStats`, `AiSocial.npcIndexStats`, `AiLife.PERF_EVERY`).
- [x] Проверки (12.12 ночь, сервер остановлен): `tools\perf_test\run.ps1` — PERF TEST ALL OK, 525 (поля, планы, `offroad`, цены —
  бит в бит со старым поиском на настоящем графе; кэш; устаревшая запись не выдаётся; клетки NPC; ход историй; запускатель);
  «порчи» — 11 из 11 пойманы (первая попытка 8 из 9: добавлен тест устаревшей записи); компиляция модуля JDK 27 — EXIT 0;
  регресс — `walk_test` 112, `route_links_test` 73, `goals_lock_test` 38, `companion_test` 756, `sweep_test` 46, `gm_price_test` 41,
  `PressTest` 69, `FeudTest` 119, `SupplyTest` 147, `TripSellerTest` 19, `SignsWindowTest` 70, `SetupFilesTest` 226 — все ALL OK.
  Сборка `setup\09_build_bots` 12.12 02:44 — `BUILD SUCCESSFUL`, `SETUP 09 FINISHED` (встали и крючки H20a–c ADR-0053). Ревью
  ролью-хранителем инвариантов — НЕ ОЦЕНЕНО (не запускалось; сверка ведущего по диффу). `tools\reach_test` (полный, десятки минут) и
  `tools\llm_lane_test` (нет запускателя) — НЕ ОЦЕНЕНО. Запуск: НЕ ПРОВЕРЕНО — за владельцем; выигрыш на живом сервере — оценка
  (сервер ~40–50 % прежнего, минус 2,8 ядра и ~4–5 ГБ памяти 8B) до повторного замера.
- [ ] **Повторный замер на живом сервере** (после `start_server.bat`, 10+ минут игры): по процессам и JFR (рецепт — CLAUDE.md раздел 7,
  «Замер нагрузки»); строки `PERF` в debug.log (доля полей из кэша); `STORY` в debug.log и `llm\logs\llm_4b.log` — пишутся ли истории
  на 4B, нет ли таймаутов глав; счёт `NO ANSWER`.
- [ ] **Слой 2 системы — «решил раз — иди много тиков»** (квиз): `AiTrip.tick`, охота и `AiErrand` считают поле от точки идущего бота
  каждый тик; после правки это в ~6 раз дешевле, но всё ещё поиск по всему графу. Решать по повторному замеру.
- [ ] **Слой 4 — «интерес игрока»** (квиз 12.12: «позже по замерам»): дальние боты думают реже; общий механизм с паузой фантомов.
- [ ] **Встроенный измеритель нагрузки** по подсистемам (слой 0): время тиков `AiBot`, `AiGroup.slowTick`, `AiTrip`, очередь
  историй по типам — строкой в debug.log, чтобы «срез за 5 минут» не требовал JFR.
- [ ] **`AiPath` и ядро** — следующие по профилю после этой правки (оценка); разбирать после повторного замера.
- [ ] **Готовые биографии** (идея владельца 12.12): ~2 000 подробных структурированных биографий заранее (дешёвая облачная модель
  по шаблону), выдача ботам, архив ушедших / вайпнутых, генерация новых при исчерпании, команда «достать из архива». Про качество
  разговора (лор и сам бот), не про процессор. Квиз перед работой.
- [ ] **Ленивые легенды / без задачи BIO / `StrategyMinutes`** — рычаги слоя 5 на случай, если 4B не будет успевать (по замеру).
- [ ] **Фантомы** (план владельца 12.12, не сейчас; полный текст — ADR-0054): не боты; города (свои дела) и локации (бегают, фармят);
  активны только в радиусе видимости игрока, вне его — пауза; модель подключена, редкие разговоры друг с другом, с игроком и с NPC
  (NPC отвечает); мобы агрятся только на удар, при паузе отагриваются; боты фантомов не трогают; смерть — встаёт рядом в той же
  локации; бесконечные заряды, экипировка по уровню локации, городские — в случайных сетах; часть — рыбаки (настоящая рыбалка там,
  где она возможна, тоже только на глазах игрока). Ботов позже — 500–1000.
- [ ] Найдено по ходу, не чинилось: `tools\setup_test\UpdateWizardTest.ps1` — FAILED 8 из 203, те же 8 и на текстах мастера из
  HEAD (три «`.bat` — только CRLF»: в этой рабочей копии `00_wizard.bat`, `23_update.bat`, `23_update_undo.bat` на диске с LF; пять
  «порч» теста). Тексты мастера про 8B (`setup\00_wizard_text.json`, ru и en) поправлены: «запускается, только если есть
  `llm\use_8b.txt`».
- Мелочи, не сделано: `llm\ngl_8b.txt` — файл не используется; `AiRoutes.java` 1 811 строк, `AiSocial.java` 2 672, `AiLife.java` 1 156
  (все были выше лимита 800 до правки) — деление по домену отдельной задачей (новый файл модуля — через архитектора).

### Core 12.12 — аура проклятого меча выключена настройкой (вылет клиента пользователя, квиз 12.12, ADR-0053)
Повод: скриншот владельца 12.12 — у пользователя проекта на ветке `dev` `General protection fault`, `FNCursedWeaponEffect::Init <-
APawn::UpdateAbnormalState`, «когда ПК-оружие 2 уровня, там есть эффект». Квиз 12.12: аура — «убрать у обоих мечей»; выключатель —
«настройка в life.ini» (по умолчанию выключена); чей клиент — «у другого пользователя». Разбор — «Проверенные факты» 12.12.
- [~] **Крючок H20a–c** (`setup\09_build_bots.ps1`): розетка `CursedWeaponsManager.AIBOTS_CURSED_AURA`, через неё идёт уровень меча в
  `CharInfo` и `UserInfo`; пустая — уровень ядра. Классов модуля не называет.
- [~] **Модуль**: `AiBotManager.plugCursedAura` (в `init`), `AiLife.cursedAura / cursedAuraLevel`, ключ `life.ini` `CursedAura = false`
  (страница настроек — `AiConsole`), `AiCursed.auraSync` (после `//aibot reload` и раз в 30 с из `dispatch`: при смене значения
  держатели шлют `broadcastUserInfo`).
- [x] Проверки (12.12, сервер остановлен): `tools\cursed_aura_test\run.ps1` — CURSED AURA TEST ALL OK, 177; компиляция модуля JDK 27 —
  EXIT 0; регресс `FeudTest` 119, `SetupFilesTest` 226 — ALL OK. Ревью ролью-хранителем инвариантов — НЕ ОЦЕНЕНО (не запускалось).
  Запуск: НЕ ПРОВЕРЕНО — за владельцем.
- [ ] Найдено по ходу, не из этой работы и не чинилось (есть на `dev` без правки): `tools\console_test` — FAILED 1 из 273
  (`ChatTranslitToLatin` — ключ `life.ini` с ADR-0043 — нет в белом списке страницы настроек `AiConsole`); `tools\clan_trial_test` —
  H19 failed 4 из 61 (проверка по рабочему дереву ядра ждёт «H19 ещё нет», а после сборки он там стоит; `ClanTrialTest` 233 — ALL OK).
- [ ] Не сделано: причина вылета в клиенте пользователя (нужны его `engine.dll`, `lineageeffect.u` и `l2.log`); окно при старте до
  `AiBotManager.init`.

### Core 11.12c — свип до результата, стрелы, предметы в стане, цена ниже ГМ-шопа, `//aibot add` (отчёт владельца и квиз 11.12 ночь, ADR-0052) [~] написано, НЕ скомпилировано (сервер работал), в игре не проверено
Отчёт владельца, 6 пунктов; разбор по коду и суточному debug.log (36 файлов). Квиз 11.12 (ночь), ответы:
свип при мобах на боте — «свипать сразу, при HP < 40 % с мобом на боте сначала отбиться»; свип в пати — «тот, кто споил»; излишки стрел —
«оставить; проверить остальные расходники на ту же ошибку»; стан — «всё, как у игрока»; глады — «оставить как есть»; цены — «Crystal D по 781
при 650 в ГМ-шопе — бред; продавать дешевле ГМ-шопа, не по фиксированным ценам, а по ГМ-шопу: его каждый наполняет на своём сервере сам»;
крафт — «отдельной задачей»; команда — «`//aibot add <профа> [N]`».
- [~] **Свип**: очередь трупов у споившего (`AiBotManager` → `AiBot.onSpoiledCorpse` → `AiHunt` → `AiReflex.onSpoiledCorpse`; убийца — любой:
  сам, сопартиец, пет, саммон), свой таймер 300 мс вне автоплея, чистое решение `AiReflex.sweepStep` (WAIT / WALK / ORDER / LATER / DROP / DONE),
  бот сам идёт к трупу, приказ повторяется до 4 раз (пауза 1,2 с), результат — `isSweepActive()`; `sweeping()` держит бота в `AiBot.tick / pump`,
  `AiHunt.autoPlayTarget`, `AiHunt.focusPress`, `AiReflex.spoilReflex`. Числа: HP 40 % (квиз), 20 с на труп, 1 500 дальности, нет пути — 10 с ходьбы
  или 2,5 с без сближения (допущения). Лог: `SWEEP queued`, `SWEEP walks to`, `Sweeper on … order n/4`, `SWEEP later`, `SWEPT …`, `SWEEP dropped: …`.
- [~] **Стрелы**: `AiSocial.bagCounts` считает надетую стакаемую пачку (ядро кладёт стрелы лука в левую руку — `Inventory.java:206–209`).
  По логу: Halia 883 425 стрел за сутки (155 покупок), 12 лучников по 350–880 тыс., всего ≈ 6,9 млн; у остальных расходников 1–5 покупок на бота.
- [~] **Стан**: `AiAct.canUseItems` (условие `UseItem.java:120`) перед каждым прямым `onItemUse` (AiAct.useItem, AiCombat.drinkCp, AiRaid.drinkMana
  и свиток реса, AiRevive, AiSiegeWar, AiManor.use, AiBot.useRecoveryScrolls) и перед `AiBot.startEscape` (SoE / `/unstuck`).
- [~] **Цена ниже ГМ-шопа**: `AiMultisell.gmPrice` — живой индекс из загруженных мультиселлов NPC 50100 (рефлексия на `MultisellData._entries`,
  кэш 5 мин, сброс `//aibot reload`); потолок `AiBazaar.gmCap / underGm / gmCapped / gmWorth`: продавец 75–95 % по жадности, покупатель ≤ 95 %,
  бартер ≤ цены ГМ-шопа; точки — `AiBazaarBot` (лоты, обмены, покупки, WTB), `AiBrain.askPrice / maxBuyPrice`, `AiMarket.haggle`,
  `AiSocial.openSellStore`; пометка лога `(GM cap N)`.
- [~] **Команда**: `//aibot add <профа> [N]` (`AiCareer.rosterClass / rosterName / rosterText`, `AiBotManager.addOfClass`), `//aibot classes` — и вторые
  профессии, `//aibot` — все команды четырьмя строками; `docs\aibot_guide.md`.
- [x] **Глады** — правок нет: по датапаку Sonic Blaster / Storm / Buster / Focus — `DUAL,SWORD,BLUNT`, Triple Slash / Double и Triple Sonic Slash /
  Sonic Move / Duelist Spirit — только `DUAL` (ядро без дуалов не даёт); Claymore и Berserker Blade — запасные в таблице шмота владельца.
- [ ] **Крафт и цены крафта — отдельная задача** (квиз): за сутки `CRAFT SUCCESS` только материалы и заряды (Leather 202, Cokes 146, Braided Hemp
  139, …), ни одной вещи; цели (Adamantite Ring, Phoenix Ring, Stockings of Zubei) стоят: «Recipe … (no merchant sells it)», сотни материалов;
  боты отдают рецепты бижи довеском в обменах («+ Recipe: Adamantite Ring (70%)»). Начать с разбора лога аналитиком, затем квиз по цифрам.
- [x] Проверки (11.12 ночь, сервер остановлен): компиляция модуля JDK 27 — EXIT 0; `tools\sweep_test\run.ps1` — SWEEP TEST ALL OK, 46;
  `tools\gm_price_test\run.ps1` — GM PRICE TEST ALL OK, 41; `tools\add_cmd_test\run.ps1` — ADD CMD TEST ALL OK, 175; регресс —
  `companion_test` 756, `walk_test` 112, `goals_lock_test` 38, `PressTest` 69, `FeudTest` 119, `SupplyTest` 147, все ALL OK. Ревью
  ролью-хранителем инвариантов — НЕ ОЦЕНЕНО (не запускалось; сверка ведущего по диффу). Запуск: НЕ ПРОВЕРЕНО — за владельцем.
Найдено по ходу, не сделано: покупки у NPC бот считает по ценам KB (`AiData.Gear#gmPrice`, `AiBrain.gmBotPrice`) — при правке цен ГМ-шопа владельцем
сервера план разойдётся с живой ценой; `AiShots` (заряды игроку) и `AiTrip._salePrice` потолком ГМ-шопа не закрыты; `AiReflex.java` 1 079 строк.

### Закрепление ядра Mobius — шаг 1 ставит один и тот же коммит, сломанную установку чинит мастер (отчёты двух пользователей и квиз 13.12, ADR-0060) [~] шаг 1 целиком в чистой папке и мастер глазами не проверены
Повод (владелец, 13.12 вечер, перед PR итераций 1 и 2): «Перед тем как делать PR нужно проверить что у людей всё обновится нормально
на какой бы ветке они сейчас не находились. Потому что там и так ДО последних правок вылезло вот это» — два отчёта за 13.12:
снимки мастера (ветка `main`, `6e72430`, папка из ZIP) и архив логов (ветка `stage`, свежая папка): шаг 4 —
`SETUP 09 FAILED: [H2] anchor not found in …\RequestJoinParty.java (Mobius changed?) - tell Claude.`

**Причина** (по логам второго пользователя): `01_setup.log` — `HEAD commit: 164c4bb4_2026-12-13`. Шаг 01 клонировал последний
`master` Mobius, проект собран на `a4c31517` (27.10). 13.12 Mobius изменил `RequestJoinParty.java` — якорь H2 пропал. Шаг 01
одинаков на `main` / `stage` / `dev` → с 13.12 **любая установка с нуля падала на любой ветке**; уже работающие установки не
задеты (дерево ядра скачано раньше и не перекачивается), но стоят на любом коммите между 27.10 и 12.12.

**Квиз 13.12 (ответы владельца — все три рекомендованные).**
1. Ядро — **закрепить `a4c31517`**: шаг 1 всегда берёт ровно то ядро, на котором собран проект; переход на новый Mobius —
   отдельная задача.
2. Рабочие ПК с другим коммитом ядра — **не трогать**; на закреплённое их переводит шаг 1, только если сборка ботов на их ядре
   упала.
3. Сломанные установки — **мастер ведёт сам**: шаг 4 говорит «ядро не то — запустите шаг 1»; шаг 1 берёт нужное ядро и
   откладывает `server\` чужого ядра (переименование, не удаление; только если боты на нём ни разу не собирались); шаг 2
   распаковывает заново и перезаливает схему (при персонажах в базе — слово REIMPORT, как и раньше).

**Сделано** (устройство — ADR-0060 и ARCHITECTURE разделы 2 и 7; не закоммичено на момент записи).
- [~] `setup\01_core_pin.ps1` (новый, только функции и две константы) — единственное место с коммитом и адресом ядра;
  `Sync-L2Core` — машина состояний шага 01: нет дерева → скачать ровно закреплённый коммит (`fetch --depth 1 --filter=blob:none
  origin <коммит>`, sparse-checkout папки Interlude; запасного пути «последний master» нет); закреплённый → ничего; другой без
  метки → не трогать; другой с меткой → переключение.
- [~] Метка «ядро не подошло» `setup\logs\09_core_unfit.txt`: пишет шаг 09, упавший на крючках (`anchor not found`) или на Ant
  на незакреплённом ядре, вместе с советом «запустите шаг 1» перед строкой итога; снимают шаг 01 и удачный шаг 09.
- [~] Переключение: «сервер не запущен» → скачать → `server\` без ботов переименовать в `backup\server_other_core_<время>` →
  метка базы `server\setup_state\db_schema_incomplete.txt` (вид шага 02: он распакует сервер и перезальёт схему, при
  персонажах — по слову REIMPORT) → убрать старый zip сборки и копию модуля в дереве ядра → `checkout --force` → метка
  снимается последней (обрыв на любом шаге доводится повторным запуском). `server\`, где боты уже собирались
  (`server\game\data\aibots`), и база не трогаются. Метка есть, а папку `L2J_Mobius` человек удалил сам — тот же конец
  (отложить, метка базы, снять метку).
- [~] Мастер: метка → шаг 1 «Исправить» с кнопкой сборки; подсказки по логу — новая «другая версия ядра: шаг 1, затем этот
  шаг», прежняя «место для вставки не найдено» теперь советует обновить проект и повторить.
- [~] Харнесс `tools\setup_test\CorePinTest.ps1`: настоящие шаги 01 и 09 на временном «Mobius» (bare-репо с закреплённым и
  новым коммитом), без сети — 24 сценария, сверка исходников, 9 порч.
- [x] Проверки (13.12, сервер остановлен; «чистая копия» — снимок будущего коммита, выложенный `git` во временную папку: CRLF,
  длинный `%TEMP%`): `CorePinTest` — CORE PIN TEST ALL OK (74) на чистой копии и в рабочем дереве; на чистой копии —
  `SetupFilesTest` ALL OK (381), `UpdateWizardTest` ALL OK (203); в рабочем дереве — `VersionTest` 99, `RatesTest` 60,
  `cursed_aura_test` 184, все ALL OK; `clan_trial_test` — блок H19, 4 из 61, как до правки. **`RulesKeepTest` и `UpdateTest` —
  НЕ ГОТОВО как гейты, не из этой правки**: вечером 13.12 нестабильны (до правок по ревью ALL OK, 147 и 214; на финальном
  снимке FAILED 2 of 147 и 4 of 214, проверки каждый раз другие; на нетронутом `dev` `RulesKeepTest` «красный» 7 раз из 7) —
  шаг теряет строки лога на `Add-Content` (задача ниже); с дозаписью лога, не зависящей от `Add-Content` (замена в обёртке
  харнесса), на финальном снимке оба зелёные: `RulesKeepTest` ALL OK (147) три раза из трёх, `UpdateTest` ALL OK (214).
  Ревью диффа до коммита — блокирующих находок нет (22 файла, около 90 мест), четыре находки приняты, четыре —
  задачами ниже. Настоящий GitLab — ГОТОВО пробой (13.12, по разрешению владельца): коммит по идентификатору с
  `--depth 1 --filter=blob:none` отдаётся. НЕ ОЦЕНЕНО: окно мастера глазами. Запуск: НЕ ПРОВЕРЕНО — за владельцем.

**Что будет у людей** (по коду и харнессу; на живых ПК не проверено).
- Установка с нуля на ветке, где есть правка: шаг 1 ставит `a4c31517` — шаг 4 проходит. **На `main` и `stage` правки нет, пока
  `dev` не выпущен дальше**: до выпуска ставить с нуля можно только из `dev`.
  **16.12 — третий отчёт** (папка `L2SinglePlayer-main`, тот же отказ H2 на шаге 4; в логе нет строки «Run step 1 again» — значит, файлы не из
  `dev`, хотя человек назвал `dev`). Пока `dev` (`b047c99`) не выпущена в `stage` и `main`, так падает каждая новая установка с этих веток.
- Работающая установка (любая ветка, ядро 27.10–12.12): обновление как раньше, шаг 09 собирает на её ядре и пишет строку
  `NOTE`. Новых крючков после H20a–c в итерациях 1 и 2 нет. Установка на `main` при выпуске впервые получит H20a–c: если на её
  ядре якорь не найдётся — совет «шаг 1», шаг 1 переведёт ядро на закреплённое, сервер и база останутся.
- Сломанная 13.12 установка, та же папка: обновить проект (шаг 8 либо ZIP поверх) → шаг 4 падает один раз, уже с советом →
  шаг 1 «Исправить» → шаг 2 → шаг 3 → шаг 4.
- Сломанная 13.12 установка, **новая папка**: всё ставится чисто, но в MariaDB осталась схема, залитая из ядра 13.12, а шаг 02
  на установленной базе схему не перезаливает — запустить `setup\02_database.bat -Reimport` (персонажей нет — без вопроса).

**Найдено по ходу, не сделано (задачи).**
- [ ] **Лог шагов теряет строки: `Add-Content` → `Stream was not readable`** (найдено 13.12 вечером, дефект старше этой
  работы, на всех ветках). Функция `Log` шагов `setup\` (26 скриптов `setup\*.ps1`) дописывает лог через `Add-Content`;
  в Windows PowerShell 5.1 он падает, если свежий файл в этот момент читает другой процесс (проверка «на лету», индексатор),
  и до конца шага не пишет ни одной следующей строки — пропадает и `SETUP NN FINISHED` (мастер и `.bat` читают итог по
  логу), а шаг с остановкой на ошибке обрывается (`14_craftlab_rates` — `ERROR: Stream was not readable.`). Замер на этой
  машине: 2–8 сбоев на 1000 дозаписей, в харнессе задет каждый третий запуск шага; раньше — редко (задача 10.12
  «`RulesKeepTest.ps1` нестабилен: один прогон из шести» — тот же след). Что сделать (нужен квиз): общий способ дозаписи лога с
  повтором (`[IO.File]::AppendAllText` в пробе не упал ни разу) во всех шагах; харнесс с чужим читателем лога; харнессам
  `RulesKeepTest` / `UpdateTest` — не глотать вывод шага при упавшей проверке. До починки: случайный «красный» этих наборов
  с разными проверками на каждом прогоне — не дефект правки; сверка — прогон с заменой дозаписи в обёртке (ADR-0060,
  «Нестабильные наборы»). Владельцу: шаг в окне написал `Stream was not readable` либо мастер показывает шаг незаконченным,
  хотя он отработал, — запустить шаг ещё раз.
- [x] **Проверка на настоящем GitLab**: отдаёт ли он `a4c31517…` по идентификатору с `--depth 1 --filter=blob:none` —
  **отдаёт** (проба 13.12 по разрешению владельца, временная папка, git 2.54: `git fetch --depth 1 --filter=blob:none origin
  a4c31517cd0c428783650e008e199f2ac42a8434` → `FETCH_HEAD` тот же идентификатор). Пробой не покрыто: шаг 1 целиком в чистой
  папке (выкладка файлов по sparse-checkout, сборка Ant) — [ ] один запуск за владельцем.
- [ ] Вопрос владельцу: свежий путь **без метки** (человек сам удалил `L2J_Mobius` до первого упавшего шага 4 новой версии) не
  откладывает `server\` чужого ядра — только строка WARNING: записи «из какого ядра распакован сервер» нет. Расширять ли
  случай 3 квиза.
- [ ] Вопрос владельцу: шаг 02 в новой папке при базе без персонажей — перезаливать схему самому (сейчас «уже установлена»)?
  Меняет поведение шага 02 для всех — нужен квиз.
- [ ] Будущая смена закреплённого коммита: дерево «на прежнем закреплённом» сейчас считалось бы «другим без метки» и не
  переключалось — при переходе на новый Mobius нужно своё правило.
- [ ] По ревью — текст мастера для работающего мира: метку ставит любой сбой Ant на незакреплённом ядре (и ошибка компиляции
  модуля тоже); текст `build_core_unfit` зовёт «Собрать сервер», но не говорит, что у мира с ботами датапак и схема останутся
  от прежнего ядра, а jar станут от закреплённого. Дописать текст и проверить, что он влезает в окно.
- [ ] По ревью — шаг 02 показывает метку закрепления как «прошлая заливка не завершилась», а при отказе от REIMPORT советует
  «удалите метку руками, если база полная» — для схемы чужого ядра совет неверен. Печатать строку `reason` метки (правка
  шага 02 — вместе с его харнессом).
- [ ] По ревью — `UpdateWizardTest` не строит состояние мастера `CoreUnfit` (статус и кнопка шага 1, случай «сервер
  запущен», порядок подсказок, длина текста в окне): сейчас это проверено только разбором текста.
- [ ] По ревью — `Get-CimInstance` не прочитал список процессов → шаги 01 и 09 считают сервер остановленным (шаг 02 в этом
  случае отказывает). Страхует отказ переименования на занятых jar; выровнять с шагом 02.
- [ ] `tools\setup_test\UpdateTest.ps1`: `Get-TreeHash` режет пути неверно, когда `%TEMP%` — короткий путь 8.3
  (`C:\Users\VIACHE~1\…`): 42 ложных провала на этой машине; с длинным путём — ALL OK, 214. Привести `$env:TEMP` к длинному
  виду в начале харнесса.
- [ ] Рабочее дерево этой машины: 572 из 754 файлов лежат с LF (взяты до `.gitattributes`), свежая копия даёт CRLF —
  `UpdateWizardTest` падает здесь на 8 проверках, на чистой копии зелёный; `SetupFilesTest` здесь молча проверяет меньше
  `.bat` (ALL OK, 226 против 381 на чистой копии — блок «.bat шагов» берёт не все файлы). Перевыложить дерево (решение
  владельца: операция git с рабочим деревом); харнессу — не зависеть от концов строк либо говорить, сколько файлов пропущено.
- [ ] Ветка коллеги `feature/return-to-older-branch` (не влита) правит те же `01_setup.ps1`, `09_build_bots.ps1`, мастер и
  тесты установки и занимает номера ADR-0056 / 0057 — при вливании сводить руками.

## Прогон 13–14.12 и три работы: очередь разборов смертей, дороги до целей, крафт D / C и ГМ-шоп (2026-12-14, ADR-0061 – ADR-0063)

Ветка `fix/wave0-1213`, не закоммичено. Квиз 14.12 в четыре захода — «Журнал решений», запись 2026-12-14.

### Разбор прогона 13.12 23:37 – 14.12 09:27 (187 ботов, ~10 ч; `java0.log` целиком и 25 файлов `debug*.log`, ~1,3 ГБ)

Сервер шёл ровно: ни одного исключения ядра, `error0.log` пуст; нагрузка — сервер 1,8 ядра, чат-модель 0,3 ядра, память 6,6 ГБ.

- **Рейды: 0 побед из 19.** 15 раз «не собрали полную группу» (6 раз у точки сбора 0 из 9: `gave up the road to the rally: no
  way`), 3 раза отряд разбит за 2–3 минуты (Eye of Beleth дважды, Leader of Cat Gang), 1 раз не одолели за 25 минут (Tirak, 4 из 9).
- **Квесты второй профессии: 0 завершённых из ~130 взятых** (Trial of the Challenger 28, Seeker 23, Scholar 22, Testimony of
  Fate 13 …); `TROUBLE` — на 9 из них. Места: Triff (Scholar) недостижим; Cave of the Shyslassys (Challenger) — 35 тупиков;
  Trial of Vokian (Testimony of Glory) — `NO WAY`; Trial of the Seeker — трое погибли от Blood Queen Lv 60 (место охоты в плане,
  возможно, не то — не проверено).
- **Обычные квесты, которые берут и не сдают**: 660 Aiding the Floran Village — 93 / 0 (35 `hand-in refused`); 330 Adept of
  Taste — 81 / 0 (54 таймаута на cond 1); 162 — 54 / 4; 102 — 20 / 0; 164 Blood Fiend — 18 / 0 (Creamees' Revenge — 25 тупиков).
  Всего взято 896, завершено 380, брошено 201; стартовые и квесты первой профессии идут (32 смены класса через квест).
- **Дороги: 739 тупиков.** Сбор рейда на Revenant of Sir Calibus (20) и Agent of Beres (12), зоны Enchanted Monstereye / Stone
  Golem и Iron Golem у Орена, Catherok / Excuro, Karul Bugbear / Tamlin Orc; 145 раз `MOVEMENT DISABLED` по дороге за бафами,
  134 раза — на выученной дороге к Mirella. По коду: 12 180 поисков `AiPath` оборвались по бюджету (~2,9 ч работы поиска
  впустую), 1 256 «cannot get onto the road», 1 692 `REPEATED … BLOCKED`.
- **Крафт**: крафтила только Claude (43 удачных крафта у Grent); у остальных цель крафта пустая (`PRIORITY … first goal (NG)`) —
  на 30–45 уровнях покупают D у торговцев, ресурсы несут на склад и Рынок.
- **Разборы смертей**: 564 раза «model analysis not queued (background busy)».
- **Идёт нормально**: уровень (медиана 22 → 39), ~9 тыс. убийств в час, адена 16,7 → 75,3 млн; ~2 200 смертей (80–90 % от
  мобов); Spoil 92 % удач, очередь свипа; 3 018 походов в город, 1 928 сдач на склад; 6 кланов, 15 уровней клана из казны;
  Рынок; Семь Печатей (103 записи, 52 входа в подземелья — чаще кончаются смертью) и манор.
- **Мелочи**: Claude трижды по 8–9 минут каждые 24 с писала «Innocentin unreachable»; 6 сбоев разбора JSON модели, 15
  отклонённых глав хроники; 16 предупреждений манора «seed … has no item template» (замки 4, 5, 6, 8, 9); на диске C:
  6,1 ГБ (debug-лог — ~54 МБ каждые 24 минуты, потолок 40 файлов).
- **Вопрос владельцу (открыт)**: `AiCoach.deadlyLevel` — в `CLAUDE.md` «личное правило бота», в коде (`AiCoach.noteDeadly`) —
  общий запрет: три смерти разных ботов закрывают квест всем ботам ниже уровня на 6 ч; за ночь сработал трижды (403, 401, 213).
  Править код или документ — не решено.

### Что сделано

- [~] **Очередь разборов смертей** (ADR-0061, ARCHITECTURE 18zzu): отказанный разбор ждёт до 10 мин, один на бота, повтор
  раз в 15 с. `AiCoach`, `AiBot` (одна строка тика). Харнесс `tools\coach_wait_test` — COACH WAIT TEST ALL OK (35).
- [~] **Дороги до целей, E10, шаги 1–5** (ADR-0062, ARCHITECTURE 18zzu): оффлайн-расчёт `kb\goal_roads.json`, семья
  `AiGoalRoads` / `AiGoalRoadsFile` / `AiGoalRoadsPierce`, выход с графа через проверенную дорогу, эпизоды остановок, кэш
  отказа по бюджету, сбор рейда на дороге босса, дозапись сервером (`data\aibots\goal_roads_found.json`), ключ `GoalRoads`.
  **Полный расчёт 14.12 13:13–14:35** (сервер остановлен, 82 мин): `GOAL ROADS DONE goals=1650 road=826 none=152 (door=3
  water=30 budget=104 nogeo=0 island=9 other=6) ongraph=672 roads=1646 hops=17502 badHops=0 time=4936s` — `kb\goal_roads.json`
  (822 КБ, 1 646 дорог). С дорогой: места квестов 518, рейд-боссы 155, NPC 150, эпики 3; на графе и без дороги — 672. Три
  приёмочных случая из лога прогона получили дорогу: место квеста 211 от Swampland (31 765), NPC 30371 квеста 218 от
  Asterios (40 853), Revenant of Sir Calibus (25383) от Tanor Canyon (14 060).
- [~] **Выключатель ГМ-шопа** (ADR-0063, ARCHITECTURE 18zzv): ключ `GmShop`, `AiGmShop` / `AiGmShopBody`, ворота в
  `AiBrain` / `AiMultisell` / `AiOutfit` / `AiCraftChain` / `AiTrip` / `AiClan` / `AiClanLife`, скрипт `LiveServer`; для ботов
  и для живого игрока, без перезапуска.
- [~] **Страница «Настройки сервера»** — `http://127.0.0.1:8787/settings.html`: вкладки «Настройки сервера», «Торговцы»,
  «Настройки ботов», «Настройки фантомов» (пустая), «Настройки ИИ» (`AiConsole`, `AiConsoleTraders`, `settings.html`,
  `settings.js`).
- [~] **Крафт D и C**: цель крафта от D на уровнях 20–51 (`AiCraftGrade`), «купить или скрафтить» с одним путём на слот
  (`AiGearDeal`), шмот у торговца города в походе (`AiTripGear`), рецепт D / C нужен и сгорает (`kb\crafting.json`,
  `GiranCrafters`), мобы предмета в базе знаний (`kb\trade.json`, ключ `mobs`).
- [~] **Целевой фарм куска и рецепта** (`AiFarm`, врезки в `AiHunt`): любые посильные мобы по правилу ядра о разнице
  уровней, сессия 60 мин, пауза предмета 2 ч, запас «+25 % и второй комплект»; **«просьба»** боту подходящего уровня через
  закреплённый BUY-лот Рынка с торгом (`AiFarmAsk`).
- [~] **Товары Luxury Shop** при выключенном ГМ-шопе (`AiTraders`, `data\aibots\traders.json`, скрипт `LuxuryGoods`, окно
  `30098.htm`): Mana Potion, Greater CP Potion, кристаллы D–S; авто-цена × 1,5 × √рейта адены; вкладка «Торговцы» включает,
  выключает и меняет цену каждого.
- [~] **Заряды без ГМ-шопа** (`AiShotKit`): набор руды и кристаллов → крафт у Supply Crafter в Гиране; кристаллы цели крафта
  — у Luxury Shop.
- [~] **Катакомбы и некрополи пачкой** (`AiSignsParty`): собранная пати входит по приказу лидера.

Проверки 14.12 (сервер остановлен, прогон в основной сессии) — запись `docs\CHANGELOG.md` от 2026-12-14.
`Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.`

### Следующие задачи (по этой работе)

- [ ] **E10, шаг 6**: вторые нитки дороги цели (`alts`) с выбором по полосе бота; слой дорог целей в редакторе карты; отчёт
  расчёта в белом списке `AiMapApi` (вкладка «Отчёты»).
- [ ] **Цели без дороги** из отчёта `tools\goal_roads_test\out\goal_roads_report.json` (`BEHIND_DOOR`, `WATER`, `BUDGET`):
  по каждой — что делать с квестом (квиз владельца): дверь, которую открывает квест; путь вплавь; правка графа в редакторе.
- [ ] **Общий запрет `AiLearned.ban`** (место закрыто всем ботам на 3 часа) остался для целей без дороги — расходится со
  словом владельца 13.12 «общих запретов не вводить»; решить квизом.
- [ ] **Цели без дороги — разбор 152** (отчёт расчёта 14.12): NPC 15 (этажи Ivory Tower 30715 / 30717 / 30718 / 30721 /
  31149 и Primeval Isle 32105 / 32106 / 32113–32119 — нужны связи «NPC впускает внутрь» в `kb\route_links.json`; 30622,
  31095, 31334); места охоты 93 в 42 квестах (BUDGET 63, WATER 21, ISLAND 5; больше всего — квест 111 (10) и 217 (6));
  рейд-боссы 39 (BUDGET 27, WATER 5, BEHIND_DOOR 3, ISLAND 3); эпики 5. `BUDGET` — пересчёт с бóльшим `-Cells` либо правка
  графа рядом с целью.
- [ ] **Перезамер после дорог целей** (сервер остановлен): `tools\reach_test\run.ps1`, `tools\coverage_test\run.ps1 -Mode all
  -Publish`, `tools\quest_audit_test\run.ps1 -Publish`; цифры — сюда.
- [ ] **Закупки клана при выключенном ГМ-шопе**: поручения в ГМ-шоп и цель «мана Бишопам» при закрытом шопе просто не
  создаются — Mana Potion клан мог бы брать в Luxury Shop (`AiTraders.buy`); Gemstone C и Strategy Guide взять негде.
- [ ] **Закрепление лота «просьбы» для живого игрока**: закрепление живёт в памяти и действует на ботов; живой игрок
  такой лот может закрыть раньше исполнителя. Настоящее закрепление в `AiBazaar` (поле лота) — смена формата лота.
- [ ] **Исполнитель «просьбы» через квест**: бот, у которого источник предмета — ресурсный квест, просьбу не берёт
  (`AiFarmAsk.canServe` — только `MOBS`): квест ради чужого предмета никто не выбирает.
- [ ] **Заряды при выключенном шопе — остатки**: заряды под только что купленное оружие старшего грейда (ветка `planTrip`
  набор не ставит), заряды питомцев, стрелы «только ГМ-шопа»; разовый отказ от похода (осада) набор на паузу не ставит.
- [ ] **`AiHunt.avoidCurrentZone` не знает о зоне фарма** — после смерти в зоне фарма сессия закрывается (`AiFarm.onDeath`),
  но зона в обычный «избегать» идёт прежним правилом; проверить в игре, не возвращается ли бот туда же следующей сессией.
- [ ] **`tools\class_gear_table_test`**: база сравнения по умолчанию — HEAD, а проверка написана под коммит до появления
  таблицы: на любом дереве даёт `FAIL, 1 of 9102` («old key _meta changed»); с `--base 723b93a~1` — `ALL OK, 9097`.
  Поправить значение по умолчанию либо строку в `CLAUDE.md`, раздел 7.
- [ ] **Деление файлов сверх лимита**: `AiPath.java` (~1 390 строк), `AiData.java` (~1 400), `AiLife.java` (~1 190),
  `AiClanLife.java` (808), `AiSignsDungeon.java` (842); `AiTrip.java` вырос до 2 590, `AiHunt.java` — до 3 880.
- [ ] **Заработок крафтеров** (квиз 14.12, заход 4): боты-крафтеры по профессии крафтят расходники (заряды) на продажу,
  разбивают плохие вещи на кристаллы и продают; **крафт на заказ** механиками игры (общий крафт класса) — «чуть позже».
- [ ] **Квесты, которые берут и не сдают** (660, 330, 162, 102, 164) — разбор причин после перезамера с дорогами целей.
- [ ] **Диск C:** — 6,1 ГБ свободно на 14.12; debug-лог до потолка займёт ещё ~0,6 ГБ — следить.

## Шесть пунктов владельца 14.12 (вечер): итерации А–Г
Квиз и решения — «Журнал решений», 2026-12-14 (вечер). Порядок А → Б → В → Г; каждая итерация — свой квиз деталей в начале.
- **А. Быстрые правки и баги.**
  - [~] А1 `//aibot dynamic` — постепенное добавление ботов (план в `data\aibots\dynamic.json`, `status` / `stop`).
    Сделано 14.12 вечер (ADR-0066, ARCHITECTURE 18zzw): `AiDynamic.java`, команда в `AiBotManager`; `tools\dynamic_test`.
  - [~] А2 баг «D-оружие есть, а бегает с No Grade» — ненадеваемое не считается; оружие раньше копилки на профессию.
    Причина по логу пользователя: Traveler's / Apprentice Adventurer's (7816–7831) с условием `pkCount="0"` после PK ядро
    снимает, а план похода считал посох в сумке закрытым слотом; копилка 250 000 съедала бюджет шмота. Сделано:
    `AiSocial.countsAsGear`, `AiGearDeal.weaponFirst`, `AiQuest.profByQuestNow`; `tools\gear_fix_test`.
  - [~] А3 заточка с запасной — оружие +16, броня / бижа +10, до +3 сразу, выше — с запасной по очереди; запасная — цель
    купить / скрафтить. Сделано: `AiEnchantLadder.java`, `AiEnchantSpare.java` (вынесено из `AiEnchant`, 930 → 766 строк),
    врезки в `AiSocial`, `AiGearDeal`, `AiCraft`, `AiTrip`, `AiBazaarBot`; `tools\gear_fix_test`, `hunt_fixes_test`.
  - [~] А4 второй слот 4B — фоновые дела модели (разборы смертей и др.) параллельно чату. Сделано: `llm\run_4b.bat`
    (`-np` из `llm\slots_4b.txt`, по умолчанию 2, `--kv-unified`), `AiLlmSlots.java`, `Lane.PARALLEL` в `AiLlm`, ключ
    `life.ini` `ParallelJobs` (вкладка «ИИ»); `tools\llm_lane_test\run.ps1`.
  - [~] А5 запасная в займах и подарках клана: `AiClanLife.gear` (шаг 2 — подарок / «поносить» в склад клана) не
    спрашивал `AiEnchantSpare.spareObjects` и мог отдать запасную — бот покупал новую, клан забирал снова. По ревью 14.12
    запасная не отдаётся (как и при продаже); там же — запасная на Рынке только сверх копилки на профессию. Отдавать ли
    запасную сокланцу с пустым слотом — вопрос итерации Г.
  - [ ] А10 `tools\traders_test` красный после любой сборки шагом 09 / 10 (1 из 229, «the overlay 30098.htm is the stock
    file plus the one link - differs»): «стоковое» окно харнесс читает из `server\game\data\html\merchant\30098.htm`, а
    шаг 10 кладёт туда оверлей (14.12 вечер: файлы совпадают байт в байт). Правило верно на настоящем стоке — сверено с
    `git -C L2J_Mobius show HEAD:…/dist/game/data/html/merchant/30098.htm`. Починка харнесса — брать сток из git ядра
    или `kb\source\datapack.zip` (как блок H19 `clan_trial_test`, задача выше).
  - [ ] А9 `//aibot dynamic`: план засчитывает бота до `newBotOf`; не нашлось имени или `spawnBot` упал — бот потерян, а
    `status` пишет «N of M created» (след — только `AiBotManager: roster - …` в `java0.log`). Починка — счёт после
    удачного создания (правка `AiDynamic.takeOne` и `tools\dynamic_test`). Найдено ревью 14.12.
  - [ ] А6 видеокарта при `-np 2`: на ПК владельца проверить, что 4B со вторым слотом стартует (в `llm\logs\llm_4b.log`
    нет `failed to allocate`, `/props` отдаёт `"total_slots":2`) и чат не стал заметно медленнее. Поле `total_slots` в этой
    сборке llama.cpp найдено только обрывками строк в бинарнике — **не проверено** на живом сервере модели. Не влезло —
    `llm\slots_4b.txt` = 1. Риск из ревью: общий контекст 8 192 на два длинных запроса разом может переполниться — тогда
    реплика игрока уходит в заготовленный ответ (в `debug.log` у ответа игрока `NO ANSWER` / ошибка контекста рядом со
    строкой `(parallel slot)`); код этот случай отдельно не обрабатывает. Если видно — `ParallelJobs = false` или
    `slots_4b.txt` = 1.
  - [ ] А7 номера ADR: ADR-0061 – ADR-0063 этой ветки совпали с номерами ветки `origin/feature/return-to-older-branch`
    (там 14.12 12:24 свои ADR перенумерованы в 0061–0065: install guide, git step, MariaDB step). Вопрос владельцу —
    чьи перенумеровать при слиянии; новый ADR этой ветки — 0066.
  - [ ] А8 деление файлов сверх лимита (~800 строк) после итерации А: `AiBotManager` 3 427, `AiLlm` 2 166, `AiLife` 1 218,
    `AiCraft` 944 и `AiSocial` — были сверх лимита и до правки; делить по домену отдельной работой.
- **Б. D-грейд с 10 уровня и сеты на Рынок.**
  - [ ] Б1 бот с 10 уровня знает свою D-цель (таблица `kb\class_gear.json`), не продаёт её куски и рецепты, выбирает охоту, где
    они падают со посильных мобов, покупает дешёвое на Рынке; крафт и надевание — с 20, как сейчас.
  - [ ] Б2 сеты каждого грейда крафтятся и идут на Рынок: боты-крафтеры (Warsmith / Maestro и общий крафт) скупают куски и
    рецепты, крафтят ходовые вещи и выставляют лоты; заработок крафтеров (задача «Заработок крафтеров» выше) и крафт на
    заказ.
- **В. Катакомбы и некрополи.** Осторожный бой: тянуть по одному, отдых до полного HP / MP, мана в расчёт, отход при 2+
  мобах; группой — танк или дестр агрит, хил лечит; соло — только тем, кому по силам.
- **Г. Кланы сообща.** Список нужд членов клана, раздача заданий (спойл и дроп нужного, крафт для своих), склад клана, чаще
  РБ (сейчас пауза клана 150 мин и только полная пачка 9), одиночки со временем вступают или «мутятся сами».
- Найдено в логе пользователя попутно (не в плане А): Shyzha не призывает Summon Shadow каждые 5 мин при MP и кристаллах
  с запасом («cannot summon Summon Shadow: MP 1019/60, Crystal: D-Grade 287/3»); у Dark Wizard строки «Spoil on …, order
  1/8, casts 0/3» (приказ спойла классу без спойла); Dark Wizard 43 без 2-й профессии (квесты класса идут медленно).
- **Прогон 15.12 00:31 – 09:19** (сборка 14.12 20:31; разбор лога 15.12 утром: 31 файл `debug*.log`, 7,4 млн строк, `java0.log`,
  `llm\logs\llm_4b.log`). Сервер жив 8 ч 45 мин, исключений в `java0` нет (28 WARNING), процессор игрового сервера в среднем
  1,5 ядра на 307 ботов, память 6,7 ГБ. Ботов 208 → 307, уровней +4 301 (новички 1 → 38), адена 82 → 177 млн, смен профессии
  ~170, квестов сдано 292. Смертей 4 545 (~2 на бота в час; цель ≤ 1), из них от ботов 984; с 06:00 смертей и PvP втрое меньше.
  По пунктам А (по логу; в игре — за владельцем):
  - А4 второй слот: окно 4B — `n_slots = 2, kv_unified = 'true'`, ошибок памяти нет; 1 499 разборов смертей прошли во втором
    слоте, ответ модели p50 3,5 с, p90 6,4 с. 1 480 раз разбор ждал свободную модель, 147 сброшены через 10 мин (~9 %);
    9 ответов обрезаны (`JSON: unterminated string`). Реплик живого игрока в прогоне 4 — скорость чата не оценена.
  - А1 `dynamic`: владелец запустил `//aibot dynamic 100 12 8 10 20` в 00:42 — к 07:58 «120 of 120 bot(s) created»;
    перезапуск посреди плана не проверялся.
  - А3 заточка: 33 заточки, все +0 → +1 (одна +1 → +2), 11 обменов «higher copy is worn, the other one is the spare»; до +4
    никто не дошёл — правило запасной выше +3 не проверено.
  - А2 No Grade — **в игре не исправлено**: посох уходит на склад (93 бота сдали Traveler's / Apprentice Adventurer's), но
    грейдового оружия взамен нет. Итог к 09:19: из 307 ботов 42 бота 40+ — с оружием NG, 108 — с D, 11 ботов 52+ — с D / C;
    модель в разборах смертей 1 002 раза из ~1 500 назвала причину «оружие ниже грейда по уровню». Строка плана «a D / C
    weapon before the saving for it» — 12 669 раз у 232 ботов, а шаг `GEAR_SHOP` выполнен 31 раз, грейдового оружия куплено
    единицы. Цепочка (пример — Ithion, 02:00–02:37): задачи А11 и А12 ниже.
  - [ ] А11 **бой за место делает PK из отказавшегося**: `AiRival.attack` (`AiRival.java:560–561`) сразу поднимает обе стороны,
    сторона B — с причиной «отбивается от … - на нас напали за место охоты», хотя удара ещё не было. Ithion отказался уйти, ударил
    предупредившего Meldir первым (Meldir успел кастовать только Sprint и Elemental Heal на себя), убил белого — карма 720, PK ≥ 1.
    Красных в прогоне 16 (`KARMA CLOCK: red now`); PK копится между прогонами. Решение — квиз (вариант: сторона B отвечает только
    после настоящего удара, то есть по слушателю урона `AiCombat`, а первый удар по белому — только у бота, который готов стать
    красным).
  - [~] А12 (16.12 — ADR-0074, раздел «Прогон 16.12») **деньги не доходят до оружия**: бот с PK теряет Traveler's (условие ядра `pkCount="0"`), берёт со склада
    Apprentice's Wand (NG, «TAKE useful from the warehouse») и закупает заряды NG на 12 ч (Ithion, Lv 39: 8 275 Blessed
    Spiritshot NG за 289 625 из 580 392); раньше в том же прогоне — 290 Crystal: D-Grade за 188 500 под крафт ожерелья. Всего на
    заряды NG ушло 16,2 млн (635 покупок), на D / C — 15,0 млн. Решение — квиз (порядок трат при оружии ниже грейда уровня:
    заряды на 1–2 ч, крафт / кристаллы / заточка ждут, деньги — в оружие с Рынка или у торговца).
  - [ ] Квесты `TROUBLE` (шаг, который никто не проходит; на поведение не влияет): 162 Curse of the Underground Fortress cond 1 —
    16 ботов; 212 Trial of Duty cond 2 — 10; 215 Trial of the Pilgrim cond 3 — 9; 660 Aiding the Floran Village cond 2 — 9;
    211 Trial of the Challenger cond 6 — 6; ещё 15 квестов по 3 бота (401, 402, 403, 408, 214, 216, 217, 218, 219, 220, 330,
    345, 355, 365, 646). Under the Shadow of the Ivory Tower — 643 строки `NO WAY` к Nebulite Orb.
  - Мелочь: `AiClan: tick failed` один раз (05:56:57) — стека нет ни в `java0.log`, ни в `error0.log` (файловый лог ядра печатает
    только текст сообщения); 16 семян манора без шаблона предмета (замки 4–9) при каждом старте; спутница Claude (Lv 77, свободна)
    ходит с оружием D и чаще всех стоит (263 строки `STUCK`, NPC Innocentin в Rune).
- **Тот же прогон, продолжение 09:19 – 17:57** (разбор 15.12 вечером: 40 файлов `debug*.log` за 07:54–17:57, 9,7 млн строк;
  `java0.log` за весь день; `data\aibots\goal_roads_found.json`). Сервер без перезапуска 17,5 ч, исключений нет. За 10 ч:
  уровней +2 540, адена 159 → 214 млн; к концу 7 ботов в 20-х, 51 в 30-х, 164 в 40-х, 84 в 50-х. Смертей на бота в час 1,0 в 08 ч →
  2,0–2,5 после обеда, смерти от ботов 19 → 140–200 в час; 125 ботов умерли 20+ раз (Vaethir — 105). Убийств на бота в час 57 → 37.
  - **Профессии (весь день, `java0`)**: куплено 202 (76 первых на Lv 20–25, 126 вторых на Lv 40–45), квестом — 44, все первые
    (404 / 405 / 406 / 407 / 409 / 410 / 411). **Квестов второй профессии (211–233) не сдано ни одного**; 101 бот 40+ ещё на первой
    и купит её на Lv 45 (`PROF_QUEST_GRACE`). У орков первой профессии квеста нет совсем («no class change data for ORC_FIGHTER /
    ORC_MAGE»), у 11 — «a proof quest of N is not in the plan».
  - [ ] А13 **таймер шага квеста съедают паузы и дела вне квеста**: `AiQuest.tick` берёт `dt = min(10 s, …)` (`AiQuest.java:438`) —
    пауза AiCoach, поход в город, рейд, пати, смерть дольше 10 с идут шагу в зачёт (25 мин, после 90 мин квеста — 12,5 мин:
    `AiQuestWork.timedOut`). Из 1 031 истечения шага 497 — в первые 10 мин после `RESUMED`; пауз «weaker monsters first» — 3 334
    у 302 ботов. Пример: Korkul, #215 cond 2 — 10 мин работы, 30 мин паузы, через 3 мин после снятия — timeout.
  - [~] А14 (16.12 — ADR-0075, раздел «Прогон 16.12») **«сначала мобы послабее» уводит на 10+ уровней ниже и по кругу**: из 35 147 выборов зоны 7 405 (155 ботов) — на 10+
    уровней ниже бота, ещё 8 372 — на 7–9; сторож «no exp for 8 min» — 2 113 раз (~200 в час). Пример: Zugga Lv 44, Giggling Wind
    27–30 → сторож → город → та же зона, час подряд; квестовый моб в 100 тыс. от неё.
  - [ ] А15 **помощник рейда, позванный посреди похода, замирает навсегда**: Lorwen, Mellas (`trip WAREHOUSE_OUT`), Balruna,
    Malzar (`trip GM_SHOP`) — с 00:33 стоят в Гиране 17,5 ч (`idle 63000 s`, autoplay false): позваны на рейд Hellion в 00:34, отряд
    разбит в 00:45, поход не продолжился, сторож не срабатывает.
  - [ ] А16 **рейды: 36 за день, удачных 0** (26 — «не собрали полную группу», 10 — «отряд разбит»); Leader of Cat Gang — 11
    попыток, 171 смерть у 20 ботов, рес союзников 1 133 раза — поднятый умирает снова (Tokuna: ~10 смертей за 10 мин); каждая смерть
    ставит квесту паузу AiCoach (А13, А14).
  - [ ] А17 **уникальные квестовые мобы**: Baraham (#211 cond 6) — 0 приходов на место за 10 ч при 944 строках пути по дороге цели;
    Gorr (cond 4) — 30 ботов приходили 268 раз, убит 8 раз (один моб на всех, появление 3 мин); Lava Salamander (#215 cond 3, 4 точки
    по 60 с, шанс 20 %) — 18 ботов приходили 47 раз, убийств 0 (почему — не проверено). Сбор 10–20 предметов с 3–5 видов мобов в
    разных зонах (#214 cond 28, #218 cond 4, #219 cond 6, #220 cond 1) упирается в А13.
  - А12 уточнено: покупку оружия отменяет «trip possible (… weapon before the saving for it …) but NOT NEEDED (potions/shots enough,
    bag not full) - … gear and the bank wait for a real trip» — у 174 ботов; `GEAR_SHOP` почти всегда в «skipped»; «nobody in reach
    sells item N - not planned again for 120 min» — 86 раз. Рынок за 10 ч: броня D 234, C 68, NG 60 — оружия 19 (NG 12, D 6, C 1).
    Итог к 17:57 по правилу грейда проекта (оружие из `equip check`): по уровню — 35 из 299; NG у 103 (25 нужно D, 78 нужно C).
    Сет брони (строки `PRIORITY`, 128 ботов): нужно C — 73 без сета, 22 в D; нужно B — 27 в D.
  - Крафт: 274 бота, ~6 900 крафтов полуфабрикатов (Cord, Leather, Cokes, Steel, Metallic Fiber, 2 100 BSpS D); готовых вещей
    — 77 бижутерии (Elven Ring 49, Tiger's Eye Earring 28) и 10 брони, оружия 0. Цель встаёт 800 раз на «no merchant sells it»:
    Silver Mold (66 ботов), Recipe: Ring of Ages (37), Recipe: Adamantite Ring 70 % (30), Elven Ring Piece (29). SA — 7, аугмент —
    17 (все «stats only», перекаты по 95 000).
  - Дороги целей: из `kb\goal_roads.json` за день использовано 111 дорог — 5 733 прихода, 13 неудач, 2 выключены; сервер дописал
    618 (71 подтверждена приходом, 2 неудачи) — по ним 2 156 приходов. `NO WAY` 420–620 в час, `STUCK` 2,2–3,4 тыс. в час без роста
    к утру (прошлый замер в этом файле: 2–4 тыс. и 4,9 → 31 тыс. в час; вклад только дорог не выделен). Хуже всего: Ivory Tower
    (Nebulite Orb) — 1 269 строк `STUCK`, Alvess — 2 254, сбор рейда на Leader of Cat Gang — 307.

## Прогон 16.12 и правки по нему (ADR-0074, ADR-0075, ARCHITECTURE 18zzx)

Сборка — `dev` `b047c99` на ПК владельца копии, 433 бота (410 из них 60–79 уровня), 5 ч 47 мин, рейт опыта x25, чат-модель 4B в два слота.
Логи и снимок мира — `backup\run_2026-12-16\` (вне git).

- **Опыт.** 208 взятых уровней и 209 потерянных. 41 194 из 70 496 убийств (58 %) — мобы на 11 и более уровней ниже: ядро за них опыта не
  даёт. 77 % — зона, выбранная по уровню, 17 % — место квеста, 5 % — мобы мимо зоны.
- **Шмот.** Оружие ниже грейда у 431 из 433. Потрачено: расходники 310 млн (банки CP — 106 млн), шмот 80 млн, вставка SA 49 млн. Крафтом
  сделано 0 вещей: цели — самые дорогие, у половины рецептов B / A шанс выпадения сотые доли процента.
- **Смерти.** 2,06 на бота в час. 703 смерти от саммонов игроков считались смертями от мобов.
- **Легенды.** 385 ботов без единой: очередь встала на боте Ralis с 520 главами (133 неудачи).
- **Рейды.** 162 созыва, собрано 0 (А16, у автора).
- **На что уходит время бота**: стоит 38 %, идёт 31 %, дерётся 23 %, сидит 6 %, мёртв 1,5 %. Около 27 % времени — член пати ждёт
  лидера, который сам стоит, сидит, дерётся или далеко.

Исправлено (проверка в игре — следующий прогон):
- [~] А14, зоны: предел «уровень − 8», память о зоне без опыта; ADR-0075, `tools\hunt_zone_test`.
- [~] Смерть от саммона, очередь легенд, тик кланов; ADR-0075, `tools\run_fixes_test`.
- [~] А12, деньги и цель крафта: сначала оружие, копилка после шмота, польза и очередь в цели; ADR-0074, `tools\money_order_test`.

- [~] Luxury Shop: вещь C за кристаллы C и D, недостающие бот докупает на Рынке и у торговца; ADR-0076, ARCHITECTURE 18zzy,
  `tools\luxury_test`.
- [~] Devotion боевым магам до C-грейда: таблица шмота по классам и правило «вещь No grade из строки D считается D»; ADR-0077,
  ARCHITECTURE 18zzz, `tools\outfit_test`.

Новые задачи:
- [ ] **Пати простаивает** (`AiGroup`): член пати ждёт лидера ~27 % времени. Решить квизом, что делает член, пока лидер стоит, сидит или
  далеко.
- [ ] **Третья профессия мимо копилки** (`AiReflex`, покупка профессии по уровню): бот с 25 млн в сумке покупает её, даже если шмот не
  готов. Копилка этого не даёт накопить намеренно, но крупная продажа может.
- [ ] **Первый аугмент** (`AiEnchant`): бесплатный первый аугмент может потянуть платную перекрутку, пока оружие ниже грейда.
- [ ] **Luxury Shop, остаток ревью 16.12** (ADR-0076; мелочи, сначала посмотреть в логах прогона). (1) ГМ-шоп открыт, в походе есть крафт — бот с
  деньгами купит оружие C за полную цену, а не за свои кристаллы (`AiBrain.planTrip`, `gearOf`). (2) Бот в C копит на лучшее оружие C — слот
  брони ни крафтится, ни покупается (`AiGearDeal.slotMoney` против `pickBuys`, `savingFor`). (3) Предел шага `LUXURY` — все деньги, без копилки
  на профессию и дороги (`AiTripGear.luxuryStep`). (4) Без набора зарядов до трёх партий крафтятся из отложенных кристаллов (`AiTrip`,
  `PLAIN_CRAFTS`). (5) Маг 17–19 уровня может купить на Рынке часть Knowledge «на вырост» (`AiBazaarBot`, `nearNext`).
- [~] **Окно игрового сервера не появилось** (16.12, 23:42; сервер при этом работал; 17.12 — крючок H21, раздел «Прогон 17.12»). Снимок потоков: взаимная блокировка в стоке Mobius —
  `commons/ui/SplashScreen` показывает окно из потока `Timer` (держит замок дерева AWT, ждёт текст консоли), а поток окна дописывает в консоль
  строку лога (`Gui.updateTextArea`: держит текст, ждёт дерево). Случайно, зависит от старта. Без окна сервер гасить Ctrl+C в консоли
  `L2 Game Server`. Правка — в ядре (показать окно через `SwingUtilities.invokeLater`), сначала квиз.
- [ ] **Живые разговоры ботов** (слово владельца копии 16.12; следующая сессия, сначала квиз). Прогон 16.12: 33 176 реплик за 5 ч 46 мин, 30
  шаблонных фраз — 52 % из них, свободных разговоров бот с ботом (`AMBIENT talk`) — 0. Причина: `AiLife.tick` доходит до разговора, только
  когда ни одному боту не нужна биография, хроника или легенда; очередь легенд не пустела ни разу. ADR-0075 пустил её по кругу, но разговор
  по-прежнему ждёт её конца. Варианты: свой ход для разговора; пары рядом с живым игроком — первыми; весь диалог одним запросом, как
  `BANTER`; темы — из событий бота; больше вариантов шаблонных фраз и запрет повтора; плата «останусь за N адены» (857 реплик) — реже.
- [ ] **Деление файлов модуля** (лимит 800 строк): `AiHunt.java` — 4 065, `AiCraft.java` — 1 167, `AiSupply.java` — 821, `AiGearDeal.java` — 932,
  `AiBrain.java` — 1 771, `AiOutfitFit.java` — 808.
- [ ] **Две вещи бижутерии за поход** (`AiTrip` `CRAFT_BUY`, `AiGearDeal.jewelWaits`): правило «после неё хватает на оружие» проверяет каждую
  вещь отдельно, а не обе вместе.
- [ ] **Ловушка игрока** (`AiBotManager.killerOf`): убийца теперь назван верно, но в `AiFeud` / `AiConflict` такая смерть не попадает (ревью 16.12).
- [ ] `IndexOutOfBounds` в `AiBazaarBot.java` — один раз за прогон, причина не найдена (прогон 17.12: не повторилось).

## Прогон 17.12 и правки по нему (ADR-0078)

Сборка `3672f2f` (ветка `feature/integration-2026-11-30`: ADR-0074 – ADR-0077) на ПК владельца копии; мир с 1 уровня (вайп 16.12 21:47), опыт / SP /
адена x10, шанс дропа и спойла x3; окно 16.12 23:47:25 → 17.12 09:07:36 (9 ч 20 мин), 354 бота (план `dynamic`: 353 из 400, осталось 9 пачек —
47 ботов). Логи и снимок мира — `backup\run_2026-12-17\` (вне git), разборы — `out\analyst_a`, `out\analyst_b`. Выше 31 уровня никто (медиана 23):
всё, что начинается с 40-го, не оценено.

- **Зоны.** Убийства на 11+ уровней ниже — 2,8 % из 120 557 (16.12: 58,4 %); `NO EXP` — 2 строки за прогон (16.12: ~200 в час); `FLOOR … LIFTED`
  — 0. На уровнях 60+ правка ADR-0075 не проверена.
- **Оружие.** Ниже грейда — 162 из 242 ботов 20+ (16.12: 431 из 433); оружие D купил 91 бот, через 1,7 ч после 20-го уровня (медиана); остальные
  копят 409 000 (самое дешёвое оружие D справочника), денег у них — медиана 47 тыс. Расходники 43 млн, банок CP нет.
- **Крафт.** Целей 39 у 239 ботов (16.12: одно кольцо у 432); готовых вещей 0 — все цели D ждут рецепт, который NPC не продают (`CRAFT_BUY … no
  merchant sells it`); целевой фарм идёт (268 стартов); 6 131 крафт полуфабрикатов (Cord 4 740).
- **Смерти.** 1,54 на бота в час (16.12: 2,06); ботов с 20+ смертями 8,5 % (30 %); `GEAR` в разборах 34,1 % (98,8 %); саммонов среди убийц нет.
  855 из 3 027 смертей (28 %) — от ботов, почти все — бои за место охоты (4 220 строк `ENGAGE`: отбивается, бьётся за место, новый раунд, месть).
- **Легенды.** 93 бота из 354 с легендой (16.12: 48 из 433), не больше 6 на бота; `clan tick failed` — 0. **Хроника стоит с 16.12 22:02**: 14 из
  15 глав отклонены — модель начинала новую главу словами прошлой (в запросе было её начало, 240 знаков).
- **Luxury Shop** — покупок 0 (ботов 40+ нет), не оценено. **Devotion** — 8 из 48 нюкеров 20–39 надели части (Stockings, одна Tunic); нюкеров в
  Knowledge / Mithril нет, воинов в Devotion нет; смертей на бота в час на 20–39: нюкеры 0,95, хилеры 0,67, воины 1,71. Хилер Zhazha (Shillien
  Oracle 29) в Tunic of Devotion — строка No grade его таблицы, копит на Mace of Prayer: норма (слово владельца копии).
- **Первая профессия** — 171 бот (91 квестом, 80 купили); 71 бот 20+ без неё.
- **Время бота** — стоит 33 %, идёт 33 %, дерётся 27 %, сидит 5,5 % (16.12: 38 / 31 / 23 / 6).
- **Чат** — 13 453 реплики, 4,1 на бота в час (16.12: 13,3); `AMBIENT talk` — 0; «останусь за N адены» — 0.
- **Рынок** — 1 961 лот дешёвых материалов (Stem, Coal, Thread, Varnish, Iron Ore, кости, шкуры, дешёвые рецепты), 9 483 доливки, 39 покупок.
- **Ошибки** — `NullPointerException` в `AiReflex.spoilReflex` (1, 05:52), 5 сбоев разбора JSON ответа модели, 8 предупреждений манора о семени без
  шаблона; `IndexOutOfBounds` в `AiBazaarBot` — нет.

Ответы квиза 17.12 — «Журнал решений».

Исправлено (проверка в игре — следующая ночь того же мира):
- [~] **Окно игрового сервера** — крючок H21 (`commons/ui/SplashScreen`, общий класс гейма и логина): если таймер заставки вызван не в потоке
  событий AWT, он ставит себя в очередь событий и выходит; тело (скрыть заставку, показать окно, поднять, `dispose`) идёт в потоке событий.
  ADR-0078, ARCHITECTURE 7, `tools\splash_hook_test`.
- [~] **Хроника** — в запросе главы только название прошлой главы; три отказа подряд выбрасывают события отклонённой главы (`AiChronicle.dropEvents`,
  счётчик только в памяти, формат `chronicle.json` прежний). `tools\run_fixes_test` — ALL OK (96).
- [~] **Спойл** — `AiReflex.spoilReflex` читает цель моба (`AiBot.victimOf`) один раз.
- [~] **Рецепты — торговцу** (квиз 17.12, день) — одно правило `AiMarket.toMerchant`: рецепт шмота No grade всегда, шмота D, ресурса, стрел,
  зелий No grade / D — если никому не нужен (свой план — сам бот, `AiMarket.needs`; живые лоты «куплю» и цели крафта ботов без лабораторий —
  кэш 60 с); «Дорогие» — никогда; со склада — только на визитах до `SHOP` (`SUPPLY_BANK`, визит перед `SHOP`; `AiTrip.recipesOut`);
  рецепт заряда — после одного срока лота на Рынке (48 ч, запись `stood` в `market.json` от `AiBazaar.sweep`), если нет спроса; «дешёвым при
  полном складе» — никогда; рецепт из своего лота ждёт лот. KB: 741 рецепт — top 304, заряды 45, C+ 237, «торговцу, если не нужен» 155,
  шмот No grade 0. `tools\recipe_fate_test` — числа в CHANGELOG, 17.12.

Задачи:
- [~] **Рынок: рецепты торговцу** — сделано (выше, «Исправлено»). В прогоне 17.12 на Рынке 4 033 рецепта No grade / D (46 видов), куплено 0;
  в следующем прогоне смотреть строки `WH` «RECIPES out of the warehouse» и продажу рецептов в шаге `SHOP`, число лотов рецептов;
  ключ `stood` в `market.json` растёт после первых истёкших лотов с рецептами зарядов (17.12 их 141 пара у 99 ботов), первые продажи
  таких рецептов торговцу — не раньше 48 ч после выставления.
- [ ] **Рынок: сами материалы** — порог не выбран (квиз 17.12: «надо смотреть внимательно»). Разбор спроса и добычи — `backup\run_2026-12-17\
  out\economy\final_report.txt`: NPC материалы не продают (список 3175601 у тестового NPC 31756 — его нет в спавнах), сданное торговцу не
  вернуть; на оружие A / S — тысячи–десятки тысяч Thread, Iron Ore, Animal Bone, Varnish на вещь, весь прогон (≈ 2 000 бот-часов) закрыл бы
  1–2 оружия A по ним; Mithril / Oriharukon / Stone of Purity / Adamantite / Asofe / Thons / Enria / Mold — с мобов 45+, в прогоне почти 0.
  Кандидаты «торговцу» по расчёту — только Stem и Suede. Следующий шаг — квиз порога с этими числами.
- [ ] **Бои за место охоты** — 28 % смертей от ботов на уровнях 20–30; передать автору (`AiRival` и рядом), сами не правим.
- [ ] **Крафт D — первая работа следующей сессии** (слово владельца копии 17.12: «далеко не закапываем в бэклог — это как раз в нашу работу
  по крафту укладывается»; «они так никогда не скрафтят иначе»). Квиз 17.12: (1) где рецепт квестом, где спойл, где дроп — **датапак этого
  сервера, уже в KB**, внешнюю базу не тянем: `kb\item_sources.json` (предмет → дроп / спойл / магазин / мультиселл / квест / крафт, шанс),
  списки мобов `kb\trade.json` `mobs` (у 94 из 102 рецептов D-шмота и 132 из 173 C; кусков D — 418 из 669 строк, остальное — материалы
  магазина), квестовые рецепты `kb\craft_quests.json`; читает целевой фарм `AiFarm` (ADR-0063). 8 рецептов D и 41 C без мобов — разобрать
  отдельно (магазин, мультиселл, квест). (2) Начать с **разбора второй ночи** по цепочке «цель → рецепт → куски → крафт» на каждого бота с
  целью D: вердикты `AiFarm`, фарм-сессии, просьбы `AiFarmAsk`, где рвётся; затем квиз на правку (запасной вариант «цель D только с
  рецептом в сумке или на Рынке» — один из кандидатов). (3) **Автору — после разбора, одним сообщением с цифрами**: клановая помощь
  (итерация «Г. Кланы сообща» не начата; слово владельца 17.12: «я прописывал так, чтобы сокланы помогали выбивать, сполить куски и рецепты и
  крафтить шмотки друг другу») и «Б1» (бот с 10 уровня знает свою D-цель и охотится там, где она падает). Сейчас в коде — только подарки и
  займы скрафченного ниже B (`AiClanLife`) и «соклану первым» на Рынке (`AiBazaarBot.clanFirst`); помощи в фарме под цель соклана нет.
- [ ] **Хлам шмота: No grade — торговцу, ненужное D и C — на кристаллы** (слово владельца копии 17.12: «ещё по мусору заметки - ногрейд бижу и
  шмот можно тоже в магазин продавать. надо одумать критерии на продажу магазину»; «с д та же картина. ц дить на кристалы»; «д кстати роже на
  кристалы бить» — «ненужное»; «это на завтра когда разгребём логи.»). Критерии и квиз — после разбора второй ночи, вместе с «Крафтом D».
  Что в коде сейчас (17.12, проверено чтением): шмот, который бот не наденет, No grade и D — `Use.SELL` (`AiBrain.use`); вещь дороже 20 000 по
  справочной цене (`AiBazaarBot.MIN_GEAR_LOT`) сначала ждёт Рынка (`AiBazaarBot.holdForMarket`: до 3 ч до выставления, лот 48 ч), потом идёт
  торговцу в шаге `SHOP`; дешевле — сразу торговцу. C+ оружие, бижутерия, куски топ-сетов и всё A / S — `AiBrain.keptGear` → `Use.TRADE`: Рынок
  с наценкой, между лотами склад, торговцу никогда (слово владельца 16.11); C-броня вне топ-сетов — как D. Кристаллизация есть только заодно:
  шаг похода `CRYSTALLIZE` у Supply Crafter в Гиране бьёт из `AiSocial.junk` (то есть SELL) всё, что проходит `AiSocial.canCrystallize` (D+), а
  ставится шаг только под крафт зарядов (`AiShotKit`); правила «ненужное D / C — на кристаллы» нет, вещи TRADE туда не попадают. Живой Рынок
  17.12 18:01: 4 964 лота «продам», шмота в них — 28 оружий No grade и 4 оружия D, брони и бижутерии нет; в истории сделок (15,7 ч) боты
  получили 43 оружия No grade, 12 брони No grade, 11 брони D, 1 оружие D. Черновик квиза: (1) No grade — оставить Рынок для дорогого или сразу
  торговцу; (2) что такое «ненужное» D / C: бот перерос, ни один соклан не наденет по своему плану шмота, лот отстоял срок; (3) где бить —
  заодно в походе через Гиран или свой поход по порогу; (4) правило 16.11 для C-оружия, бижутерии и топ-кусков (вечный склад) — **слово
  владельца 17.12 (к обсуждению завтра):** «лежат на складе бессрочно. на кристалы если это не топ грейда.» Прочтение агента: что из C лежит на складе бессрочно, —
  на кристаллы, кроме топа своего грейда (топ-оружие и куски топ-сетов: `AiData.isTopGear`, `AiData.isTopSetPiece`); второе возможное
  прочтение — «кроме A / S», тогда на кристаллы и топ C. Какое верно — первым вопросом завтрашнего квиза.
- [ ] Мелочи прогона 17.12 — 71 бот 20+ без первой профессии, сбои JSON ответа модели, семена манора без шаблона: смотреть в следующем прогоне.
- [ ] **Хроника: пустой или короткий ответ модели** — не считается отказом (как до ADR-0078): если модель раз за разом не отвечает
  (тайм-аут) или пишет меньше 80 знаков, очередь глав снова стоит. Ревью ADR-0078 17.12; смотреть по строкам `STORY` следующего прогона.
- [ ] **`AiLife.java` за лимитом строк** (1 323 при ~800; ADR-0078 добавил 48) — делить по домену вместе с задачей «Файлы сверх лимита строк выросли» (выше в STATUS).

## Прогон 17–18.12 и правки по нему (ADR-0081)

Вторая ночь мира ADR-0078. Разбор и квиз владельца копии 18.12 вёл Codex; файлы разбора — `backup\run_2026-12-18\`,
`backup\run_2026-12-18-pre-farm-market\` (вне git).

Квиз 18.12, решения:
1. **Рецепты D** — перед новым фармом попробовать купить на Рынке в пределах бюджета бота; нет сделки — прежний фарм.
2. **Хроника** — после серии отказов короткая глава из самих событий; события в хронике — ровно один раз.
3. **Мобы на 11+ ниже** — разложить по охоте, квестам и фарму, править только самый крупный источник.
4. **`BUSY` / `AWAY`** — разобрать причины по ботам, затем быстрый повтор при безопасном прерывании.
5. **Топ своего грейда** — сохранять; оружие оценивать по характеристикам и SA (например, Acumen у магов).
6. **Хлам шмота:**
   - No grade — сразу торговцу;
   - D / C — на кристаллы, если вещь не подходит боту и сокланам (и офлайн) и отстояла один срок лота;
   - бить заодно в походе, а при полной сумке — отдельным походом в Гиран.
7. **Остальное — наблюдать:** экономика (рецепты зарядов после 48 ч, спрос на материалы B / A / S), переход на C у 40+, бои за место,
   сбои JSON, манор, окно.

Задачи:
- [x] **Рецепт D с Рынка перед фармом, короткая глава хроники, диагностика** (ADR-0081). По логам третьей ночи все пять строк есть —
  цифры в разделе «Прогон 18–19.12» ниже. Харнессы зелёные, в мире — смотреть:
  - `FARM D_RECIPE PRE_FARM` — `BOUGHT` против `NO DEAL` и причины;
  - `CHRONICLE` — короткие главы без повторов;
  - `KILL` с контекстом;
  - `blocker=` у `BUSY`;
  - поход за C у 40–51.
- [ ] **Мобы на 11+ ниже** — по контексту `KILL` следующего прогона найти квесты и этапы с наибольшим вкладом, затем квиз на правку.
  Данные 18–19.12 (ночь, 13 826 убийств): `quest_other_mob` 7 483, `quest_target` 2 532, `quest_travel` 972, `ordinary` 2 138,
  `farm_other_mob` 417, `manual_zone` 284 — квестовый контекст 79,5 %. Крупнейшие группы — посторонние мобы в зоне Testimony of Trust
  (-300217, 1 818) и Testimony of Fate (-300219, 796). Дальше — квиз.
- [ ] **Быстрый повтор фарма после безопасного `BUSY` / `AWAY`** — порог по логам следующего прогона.
  Данные 18–19.12: `BUSY` с `blocker=` — 456 (`quest_zone` 379, `manual_zone` 57, `karma` 20); `AWAY` — 521, у всех
  `townTripAtCheck=none`, разрыв тиков: медиана 186 с, 95-й процентиль около 19 мин. Чем бот занят весь разрыв — по полю не видно.
- [ ] **Хлам шмота** (задача выше, «Прогон 17.12») — решения квиза 18.12 пп. 5–6.
- [ ] Мелочь: строки журнала покупки рецепта собираются и при выключенном `AiDebugLog`; `AiBazaarBot.java` — 2 019 строк.

Вторая профессия по логам того же мира (с 16.12 21:47): получили 6 ботов, все покупкой (4 — на 40, 2 — на 45), квестом — 0; 53 бота 40+
ещё на первой профессии, 49 из них в окне квестов, у 44 есть 250 000. Причина: окно квестов открывалось на 39, а испытания второй профессии
по базе знаний — с 35, 37 и 39 (22 квеста: 6 / 5 / 11).

Квиз 18.12 (вторая профессия), решения:
1. **Начало окна** — с нижнего уровня испытаний этого перехода по базе знаний, каждый квест — со своего уровня; не позже прежнего
   (профессия −1). Конец окна прежний — профессия +5, потом покупка.
2. **Охват** — все профессии по базе знаний (вторая — 35; первая и третья по нынешней базе не меняются).
3. **Когда** — сейчас, до запуска сервера: харнессы, шаг 09.

- [x] **Квесты профессии с уровня самих квестов** (ADR-0082): `AiQuest.proofStart` в `proofPick`, `choose` и снимке `AiSocial`. Харнессы
  зелёные (`gear_fix_test` 210, `quest_work_test` 141 + 36, `party_prof_test` 20). В мире — смотреть `PROFESSION … EARN by quest` у
  35–39, `CHOSE profession quest` на 35 / 37 / 39, меньше покупок второй профессии на 45.
  По логам 18–19.12: окно открывается с 35 (ночью 52 принятия на 35, 38 на 37); класс квестом не получил никто, покупок на 45 больше
  (2 → 47 за ночь) — правка сделала своё, цели нет: задача 1 раздела «Прогон 18–19.12».

## Прогон 18–19.12 (третья ночь, ADR-0081 и ADR-0082) и задачи по нему

Третья ночь того же мира, без вайпа: сборка 18.12 11:49 от `0b25cd6` (ADR-0081 `f4356c4`, ADR-0082 `7cea492`), штатная остановка
19.12 12:07:44. Разбор вёл Codex на ПК владельца копии; отчёт и логи — `backup\run_2026-12-19\REPORT.md` (вне git — нужные числа и
строки ниже). Сравнение ночей — по одному окну 23:47:25–09:07:36 (9 ч 20 мин); уровень и адена — последний `STATE` бота в окне.
Не оценено (данных в логах нет): уровень бота в строках Java о принятии квеста и смене класса; дневные `STATE` до 20:24 (их вытеснила
ротация debug); источник израсходованного рецепта D (дроп, спойл, квест, покупка); очередь модели и задержка ответа игроку;
Dimensional Fragment в сумках.

Итоги (прошлая ночь → эта):
- боты 401 → 461 (+60 пачки `dynamic`); медиана уровня 37 → 39, максимум 48 → 56; 40+ — 49 → 212, 52+ — 0 → 7;
- **смерти на бот-час 1,64 → 3,51 (×2,14)**; в зонах испытаний второй профессии 194 → 600 (#214 — 143, #211 — 79, #220 — 76);
  Wasp Worker 436 → 778, Lienrik Lad 96 → 383, Cursed Seer 76 → 288;
- убийства мобов на 11+ уровней ниже — 8,0 % → 9,6 %;
- адена у ботов: медиана 223 511 → 133 142; на вторую профессию потрачено 1,5 → 13,0 млн;
- готовые вещи D 54 → 99 (у 57 ботов): бижутерия 81, броня 17, щит 1, **оружие 0**;
- `error*.log` и стектрейсы в `java0.log` — 0; ошибки JSON модели 6 → 12; `failed to allocate` у 4B — 0.

**Вторая профессия** (весь запуск): испытание приняли 378 ботов (756 принятий), **сдали — 0, класс квестом — 0** (в прошлом запуске
тоже 0 / 0); купили 92, из них 82 на 45; к остановке 290 ботов без второй профессии. Принятия ночью по уровням: 35 — 52, 37 — 38,
38 — 9, 39 — 6 (прошлой ночью — 139 на 39). Где останавливаются:
- `TIMEOUT` — 855 у 339 ботов: `#213 cond 2` (115), `#217 cond 2` (97), `#219 cond 6` (75; `TROUBLE` — 21 бот, никто не прошёл),
  `#218 cond 4` (68);
- `NO_PATH` — 222 у 133 ботов (#211: монстры квеста недостижимы); `NO_MONEY` — 88 у 33; `DIED` — 44 у 36; `TROUBLE` — 9 → 49;
- старт: 42 `PREREQ`, 4 `NPC_REFUSED`; #216 Trial of the Guildsman — отказ Harni и Hodgar, после него общий пропуск до 37 на 24 ч;
- `still no proof items at Lv 45 - buys it after all` — 2 → 47 за ночь;
- счётчика `CROWDED` на ветке квестов профессии нет: выбор профессии идёт раньше проверки толпы (`AiQuest`, выбор квеста).

Строки `java0.log` третьего запуска:
```
AiBot: Jarith gives up quest 213 Trial of the Seeker: timeout at cond 2 [TIMEOUT].
AiBot: quest 219 Testimony of Fate TROUBLE at cond 6: 21 bots [Alvrak, Ghenyr, ...] timed out, nobody passed (check the plan).
AiBot: Bakrug gives up quest 211 Trial of the Challenger: quest monsters unreachable / absent / too far [NO_PATH].
AiBot: Halnis gives up quest 218 Testimony of Life: quest monsters too strong (2 deaths) [DIED].
AiBot: Hodgar gives up quest 216 Trial of the Guildsman: start refused (level / race / class / already done), state created [PREREQ].
AiBot: quest 216 Trial of the Guildsman was refused at the start to [Harni, Hodgar] - every bot up to Lv 37 skips it for 24 h.
AiBot: Arithas gives up quest 408 Path to an Elven Wizard: asked every quest NPC and hunted every quest monster at cond 1, nothing changed [STUCK_STEP].
```

**Первая профессия** (новая пачка, 60 ботов): квест приняли 50, сдали 30, купили 28 (на 25 — 13), без профессии 2. Остановки: по три
`TIMEOUT` у `#401 cond 5`, `#402 cond 1`, `#403 cond 2`; четыре из пяти `STUCK_STEP` — `#408 cond 1`.

**Правки 18.12 по логам.** ADR-0081: `D_RECIPE PRE_FARM` — 2 `BOUGHT` / 349 `NO DEAL` за ночь (причины пересекаются: `BOT_BUSY` 167,
`BUDGET_LIMIT` 175, `UNAVAILABLE` 163; пример — `sellLots=37 … BUDGET_LIMIT=lot=72557 … price=5479 budget=0`); глав хроники 9, из них
короткие 3, сбросов 0; `KILL` с контекстом — 13 826; `blocker=` у 456 `BUSY`; `townTripAtCheck` у 521 `AWAY`; `C_GRADE` у 213 ботов,
одна покупка Luxury (после окна). ADR-0082 — старт с 35 / 37 есть, класса квестом нет.

**Спорные места с автором — цифры этой ночи** (слово владельца копии 18.12; созвон):
- **D на масштабе:** 99 вещей D у 57 из 461 бота, оружия 0; удачный фарм рецептов D — 5 сессий из 354 (1,4 %, 7 рецептов), кусков D —
  7 из 349 (2,0 %); откуда рецепты (дроп / спойл / Рынок / квест) — не оценено;
- **Рынок против кланов:** `PRE_FARM` — 2 покупки на 349 отказов (за весь запуск 4 / 575); `FARM ASK` — 2 заявки, ни одной `filled`;
  исполненных `FILL … Done` 1 690 → 3 919 (3,37 → 8,29 млн); лоты `SELL` 9 856 → 14 690, `BUY` 63 → 193; доля сокланов и группового
  спойла — не оценено;
- **опасные зоны:** смертность ×2,14, 600 смертей в зонах испытаний, вторая профессия — 0 сдач (выше);
- **параллельные слоты 4B:** завершений на слотах 0 / 1 — 5 278 / 5 248 (около 439 в час), запусков при занятом другом слоте 926,
  `failed to allocate` 0; ночью `DEATH ANALYSIS` через второй слот 1 677, `LEGEND` 503, `HTTP 200` 4 112 со средним ответом 1,69 с;
  за запуск 60 биографий;
- **катакомбы и Разлом:** входов 0 (`OUTING PARTY ENTER`, `OUTING PICK`, `GUEST ENTER` нет ни в одном окне);
- **целевое число ботов** — вопрос автору; в мире сейчас 461.

Квиз 19.12 (владелец копии), решения:
1. **Передача** — этот раздел и готовое сообщение агенту коллеги; решения по задачам ниже — за автором, каждая с квиза.
2. **PR** — ветка возврата целиком со свежим `dev` и клоном слоя.
3. **Логи ботов** — хранить около 48 ч: `server\game\data\aibots\debug.ini` `MaxFiles = 320` на ПК владельца копии (запись
   ~335 МБ/ч, файл 50 МБ; в git не меняется); архивация логов — в бэклог (место и трафик пользователей).

Задачи (порядок — владельца копии; каждая начинается с квиза):
- [ ] **1. Вторая профессия квестом — 0 сдач.** На шагах `#213 cond 2`, `#217 cond 2`, `#219 cond 6`, `#218 cond 4`: бьёт ли бот нужного
  моба, растёт ли квестовый предмет, меняется ли `cond` (план `kb\quest_plan.json`, `AiQuestWork`); `NO_PATH` у #211; `DIED` в зонах
  #214, #211, #220, #218; отказ #216 на старте (`state created` после `PREREQ`); счётчик `CROWDED` на ветке профессий. Удобно начать с
  лаборатории квестов (`AiQuestLab`) на одном шаге.
- [ ] **2. Смертность ×2,14.** 600 смертей в зонах испытаний — вместе с задачей 1 (вход на 35 против силы мобов шага); затем Wasp Worker,
  Lienrik Lad, Cursed Seer.
- [ ] **3. Первая профессия:** `#401 cond 5`, `#402 cond 1`, `#403 cond 2`, `#408 cond 1` (`STUCK_STEP`).
- [ ] **4. Оружие D — 0 из 143 готовых вещей** (весь сохранённый интервал); `FARM ASK` без `filled`; `PRE_FARM` упирается в `budget=0`
  при 37 лотах.
- [ ] **5. Катакомбы пачкой — 0 входов:** проверка в игре — вход собранной пати через гида, кто из пати вошёл.
- [ ] **6. Логи прогона:** уровень бота в строках Java о принятии и смене класса; счётчик `CROWDED` для квестов профессии; связь
  «рецепт — источник»; шаги квестов профессии и причины застревания одной строкой.

Сверка задач 1 и 3 с кодом, планом и скриптами датапака (19.12, автор; чтение, без логов — поведение ботов на шагах **не проверено**):
- **#216, отказ на старте** — скрипт `Q00216_TrialOfTheGuildsman` на событии `30103-06.htm` требует 2 000 адены в сумке
  (`getQuestItemsCount(player, 57) >= 2000`), иначе квест не стартует; бот пишет это как `PREREQ` (уровень / класс) и закрывает квест
  всем до 37 уровня на 24 ч. Адену на шаге требует и #221 (`Q00221_TestimonyOfProsperity`).
- **#213 cond 2** — один предмет (Mysterious Runestone) с шансом 10 % с одного вида моба (20198, в плане 4 точки, 15 мобов);
  промежуточного прогресса нет, таймер шага 25 мин идёт и в дороге от Терри.
- **#217 cond 2** — предмет даёт мини-босс (27120 / 27121), которого скрипт призывает на 200 с с шансом 33 % после убийства дриады /
  лирейна (мобы 13–20 уровня); дриады дают только Seed of Verdure, лирейны — только Breath of Winds, план называет всех мобов для обоих.
- **#219 cond 6, #218 cond 4** — по 50 предметов с 5 и 3 групп мобов в разных зонах (одна точка #219 — в другом регионе).
- **А13 открыта**: `_condSince` сдвигается только в трёх ветках паузы `AiQuest.tick`; поход в город, рейд, смена режима идут шагу в зачёт.
- **CROWDED** — подтверждено: квест профессии выбирается раньше проверки толпы (`AiQuest.choose`, ветка 1 против блока `crowded`).
- **#660** — у квеста нет конечного шага: обмен на адену (`30291-05.htm`) оставляет `cond 2`, выход — отдельным событием
  (`30291-06.htm` / `30291-17.htm`); «0 сдач» — свойство квеста, план его не знает.
Квесты отложены до работы по экономике (квиз 19.12, «Журнал решений»).

## Экономика сообща — новая концепция крафта (19.12, спека `docs\craft_spec_2026-12-19.md`)

Слова владельца, расчёт на базе знаний, требования Т1–Т23, три варианта, план пакетов П0–П13 и девять решений владельца — в спеке.
Состояние: спека написана, решения владельца (раздел 9 спеки) — квизом; кода нет. Главные числа расчёта:
- при опыте x10 и шансе дропа x3 мир даёт на уровень 0,3 кусков, рецептов и материалов от официального сервера (ПК автора: 0,24);
- куски грейда падают с мобов конца грейда: топ D — 38–43, C — 44–55, B — 57–74; полезных кусков D с мобов до 25 уровня нет;
- комплект D таблицы владельца: 23 куска, 3 рецепта, 626 кристаллов, 199 гемов, 590 тыс. платы NPC, 4 400 материалов; денежная часть
  крафта — 1,2 млн при 1,9 млн дохода за весь грейд;
- 95 % спойла без цели — куски вещей, которых нет ни в одном плане; торговцы продают низ и середину D, топ D и C — нет.
Расчёт воспроизводится скриптом по `kb\*.json` (в проект не положен — задача ниже).
- [ ] Положить расчёт экономики в `tools\economy_calc` (чтение KB, без записи), чтобы числа спеки пересчитывались при смене рейтов и KB.
- [~] **П0. Паритет рейтов (ADR-0083)** — четыре множителя дропа и спойла идут за `RateXp` сервера: спойл — всё в количество
  (x25: 1 × 25), дроп — поровну (x25: 5 × 5; x10: 3,3333 × 3). Шаг 10 считает от рейта опыта самого сервера (набранное руками в
  шаге 16 остаётся), шаг 16 спрашивает «Поставить паритет?». `RatesTest` ALL OK (112), `RulesKeepTest` ALL OK (148),
  `SetupFilesTest` ALL OK (445). Сборка 19.12 19:56 (шаг 09 → 10, рабочее дерево ветки): `SETUP 09 FINISHED`, `BUILD SUCCESSFUL`,
  в `setup\logs\10_server_rules.log` — `drop and spoil follow the experience rate x25 of this server (ADR-0083): drop chance x5
  amount x5, spoil chance x1 amount x25`, четыре множителя записаны. В игре не проверено: сколько кусков и материалов на деле
  падает и спойлится (сверить с ночью 18–19.12).
  Проверено по ядру (`NpcTemplate#calculateUngroupedDrop / calculateGroupDrops`): шанс выше 100 % теряется; поштучные множители
  `Drop…MultiplierByItemId` действуют только на дроп; `DropMaxOccurrencesNormal` ограничивает и спойл (редкий предмет вытесняет
  частый). У материалов спойла базовый шанс: медиана 22 %, четверть строк выше 49 %.
- [ ] П0, вопросы на потом: `RateDropManor` (3) и `RateQuestReward` (1) в паритет не входят — решать в пакете П11 (манор и квесты
  на ресурсы).
- [~] **П1. Цель на грейд вперёд, «D не носим после 45» (ADR-0084, ARCHITECTURE 18zzzb)** — правила в `AiCraftGrade`: `planGrade`
  (цели D с 10 уровня, C с 30 — когда D-сет собран; B / A / S со своего уровня), `armorGrade` + `setSlots` («сет собран» — только
  слоты, которые называет сет таблицы класса: квиз 19.12, третий раунд; перчатки и сапоги рядом с Brigandine цель не держат), `planLevel` (уровень оценки вещи «на
  вырост»), `floorAt` (с 45 цель брони и оружия не ниже C; до 44 D-сет доделывается), `dStopped` (с 45 вещь ниже C не берётся в
  слот с D — поход и Рынок), `overNoGrade` (цель C над слотом ниже D слот для покупки не закрывает — дешёвый D «по дороге» ещё
  берётся), `nearNext` и `aheadHeld` (Рынок «на вырост»: D / C за 10 уровней, одна вещь на место слота). Цель «на вырост» слот не
  закрывает и траты не зажимает (`weaponBehind` — по грейду уровня). Вопрос модели о комплекте — с начала планового окна.
  Гейты на итоговом коде 19.12 (сервер остановлен): `gear_deal_test` ALL OK (187; было 97), `gear_fix_test` (211), `outfit_test`
  (61, 77, 56, 122, 28, `ScoreDump`), `money_order_test` (187), `luxury_test` (185), `farm_test` (119), `shot_kit_test` (604),
  `recipe_fate_test` (228), `farm_ask_test` (106), `CraftLabTest` (66), `CraftChainTest` (100), `PartyProfTest` (20). В игре не проверено: в debug.log `PRIORITY Lv 1x … -> D` у ботов 10–19, `-> C` у ботов 30–39 в полном D;
  у ботов 45+ нет `buy <вещь D>` в слот, где уже D.
- [ ] П1, найдено по ходу (решать квизом): (а) — решено квизом 19.12 (третий раунд): только слоты сета, сделано; (б) вещь,
  скрафченная «на вырост», лежит в сумке до своего уровня (вес) — возможно, на склад; (в) бот в D с 30 уровня «запасную» D для
  заточки не крафтит (у плана цели C) — так ли нужно; (г) бижутерия правилом «D после 45» не тронута (квиз 06.12 «по средствам»);
  (д) «только слоты сета» применено ко всем грейдам (боец 52 в Full Plate без перчаток C получает цель B) — допущение агента.
- [~] **П6. Строка `ECONOMY` (ADR-0085, ARCHITECTURE 18zzzb)** — новый файл логики `AiEconomy` (ядро не вызывает, поведение ботов
  не меняет): раз в 10 минут (`AiLife.tick`, 40 тиков) в debug.log строка `ECONOMY bots N | dress … | ahead … | need … | made since
  start …`: доля ботов с оружием и с собранным сетом грейда по полосам уровней (в скобках — от отметки Т5: D с 25, C с 45, B с
  56), цели и вещи «на вырост» у ботов 10–19 и 30–39, пять предметов, которых не хватает целям наибольшего числа ботов, против
  числа на продажу, шмот с запуска по пути (крафт, ГМ-шоп, торговец, Luxury, Рынок) и грейду. Счётчики — врезки
  `AiEconomy.made` в `AiTrip` (крафт), `AiTripGear` (три покупки), `AiBazaarBot` (три покупки на Рынке). Боты лабораторий не
  считаются. Гейты 19.12: `economy_test` ALL OK (81: 63 проверки и 18 порч),
  `lot_merge_test` (75), `run_fixes_test` (97), `hunt_fixes_test` (296), `perf_test` (525). В игре не проверено: строка в debug.log, её числа против мира, время тика рядом с ней.
  **Наблюдал в живом логе 19.12 22:27** (`server\game\log\aibots\debug.log`, мир владельца, 101 бот, 2 ч 20 мин после вайпа):
  `ECONOMY bots 101 | dress D 20-39: 57 bots, weapon 12%, set 11% (25+: 5 bots, weapon 20%, set 20%) … | ahead D 10-19: 43 bots,
  goal 43, hold 0 | need Crystal: D-Grade: 100 bots, 45501 pcs, 215 on sale; Gemstone D: 100 bots, 15192 pcs, 0 on sale; item
  1870: 70 bots … | made since start craft -; gm shop -; merchant NG 1074, D 19; luxury -; market NG 9`. Строка пишется; числа
  против мира не сверены. Найдено: материалы без имён («item 1870» — Coal) — поправлено 19.12 (`AiEconomy.nameOf`: шмот → товар
  `trade.json` → расходник), не скомпилировано, вместе с гейтами ADR-0086.
- [~] **ГМ-шоп выключен на следующий прогон** (квиз 19.12): в `server\game\data\aibots\life.ini` стоит `GmShop = false`. Механизм
  (ADR-0063, сверено с кодом 19.12): страница `http://127.0.0.1:8787/settings.html`, вкладка «Сервер», переключатель «ГМ-шоп
  включён» — действует сразу на живом сервере (`AiLife` перечитывает файл, `AiGmShopBody.sync` убирает или возвращает NPC 50100 и
  закрывает открытые окна шопа); либо строка `GmShop = false` / `GmShop = true` в `life.ini` руками и `//aibot reload` (или
  перезапуск). Выключает только слово `false`. Шаг 10 ключ не трогает. При выключенном: товары Luxury Shop у NPC 30098, заряды
  только крафтом. В игре не проверено: NPC ГМ-шопа нет у телепортеров, в java0 строка `AiGmShop: life.ini GmShop = false`.
- [ ] Долг размера файлов (раздел 3 п. 3 `CLAUDE.md`, ~800 строк): `AiCraft.java` — 1 199 строк (до П1 — 1 167), `AiGearDeal.java` —
  943 (было 932), `AiBazaarBot.java` — 2 040 (было 2 019; 13 строк из них — счётчик П6), `AiTrip.java` — 2 703, `AiLife.java` — 1 333. Делить по домену отдельной задачей (кандидаты: журнал и запас S из `AiCraft`,
  «оружие сначала» из `AiGearDeal`).
- [ ] Мелочь после «только слоты сета»: строка журнала `AiCraft.journal` «the set of <грейд> is complete» берёт грейд из `setGrade`
  (все слоты брони) — у бота в D-сете без D-перчаток напишет «No grade», хотя цель считается по `armorGrade`. На решения не
  влияет; поправить слово при следующей правке `AiCraft`.
- [ ] П6, на потом: (а) замер — сколько занимает сбор строки `ECONOMY` на 500–1 000 ботах (лёгкий снимок на каждого в потоке
  `AiLife`); (б) подарки, займы и будущий склад клана в `made` не входят — у склада клана (П2) будет своя часть строки; (в) страница
  редактора поверх тех же функций — если строки в логе окажется мало.
- [ ] У `tools\craftlab_test`, `tools\craft_chain_test`, `tools\party_prof_test` нет `run.ps1` — 19.12 собирались вручную против
  классов модуля из `tools\gear_deal_test\build`; дать каждому свой `run.ps1` с ключом `-DepsRoot`.

## Первый вечер нового мира (19.12, ADR-0086, ARCHITECTURE 18zzzc)

Мир после вайпа 19.12 20:08, 101 бот, сборка с П0 / П1 / П6. Слова владельца после двух часов игры и квиз 19.12 (четвёртый раунд,
«Журнал решений»). Причины найдены по логам и коду — в ADR-0086, «Контекст». Код написан 19.12 при работающем сервере;
**20.12 00:00–00:40 при остановленном сервере модуль собран и гейты пройдены** (пункт «Гейты ADR-0086» ниже), сборка шагом 09 —
вместе с ADR-0087.
- [~] **Запись Семи Печатей кнопкой.** Страница настроек, вкладка «Настройки сервера», блок «Семь Печатей»: строка периода и
  кнопка «Открыть запись» (`POST /api/ai/signs/open` → `AiConsoleSigns` → `AiSigns.openRegistration`: нужное число смен периода
  через крючок H9 до состязания); команда `//aibot ssq open`. Идущая неделя закрывается, как в ядре (стороны, печати и счёт
  обнуляются). В игре не проверено: строка периода на странице, после кнопки — `java0` `AiSigns: … opened the Seven Signs
  registration: … -> … (2 period change(s))`, период состязания, жрецы записывают, боты 20+ записываются в городе, дата следующей
  смены (по коду — понедельник 18:00).
- [~] **Красные с запасным оружием.** Причина бага — правило ядра: 16 предметов оружия за купоны новичка (7816–7831) нельзя носить
  при числе ПК ≥ 1 (`Player#checkItemRestriction`), стартовое к тому времени продано. `AiBrain.pkLimited`, `AiSocial.pkSpare`
  (лучшее не купонное оружие сумки под купонным — KEEP в `sortBag`), `AiBot.karmaClock` (красный с пустыми руками —
  `equipBestNow` в тот же тик). В игре не проверено: у бота с купонным оружием в сумке остаётся стартовое; после ПК в debug.log
  нет минут с пустыми руками.
- [~] **Карма сходит за 2–3 монстра или две смерти.** `life.ini` `KarmaWashRate = 60` (1 — как в ядре), `KarmaDeathLossPercent =
  75` (25 — как в ядре); `AiKarma.washDivisor / afterDeath`, тело — `AiPkDrop.plugKarmaWash / karmaAtDeath`; оба ключа — на
  странице настроек. Для ботов и живых игроков. В игре не проверено: `java0` `AiPkDrop: life.ini KarmaWashRate = 60 - a monster
  kill washes the karma off 60 times faster than the core`, у красного бота карма 720
  сходит за 2–3 монстров своего уровня, после смерти — строка `KARMA after the death`, у живого игрока — то же.
- [~] **Толпа на стартовом квесте.** `AiQuestWork.loadFactor` (минуты квеста × нагрузка: 3 монстра на бота, предел × 6),
  `awayFromHome` (до 10 уровня квест без сосок — только в 30 000 от деревни расы), отметка «у монстров» сразу при выборе;
  `AiQuest.raceShotQuest / homeVillage / shotsFarFromHome`. В игре не проверено: строки `CHOSE quest … load x…`, квест 258 берут
  люди, а не все расы; боты расходятся по своим деревням; время сдачи мелких квестов.
- [~] **Бафы: покупатели с 10, ответ в личку.** `AiBuffs.BUYER_MIN_LEVEL` = 10 (только покупка у живого игрока), `AiBuffsWhy`
  (причина словами кода, один бот, не чаще раза в 90 с). В игре не проверено: на «WTS баф» в мире ботов до 20 приходит либо
  покупатель 10+, либо личка «нет адены / все заняты»; на «WTB баф» — «бафферов пока нет: старший из нас N уровня».
- [x] **Гейты ADR-0086 — пройдены 20.12 при остановленном сервере** (модуль собран JDK 27): KARMA BUFFS TEST ALL OK (66), QUEST
  WORK TEST ALL OK (173) + THRESHOLD TEST ALL OK (36), ConsoleTest ALL OK 522 + SETTINGS CHECK ALL OK (94); соседние — HUNT
  FIXES TEST ALL OK (296), GEAR FIX TEST ALL OK (211), ECONOMY TEST ALL OK (81), SIGNS PARTY TEST ALL OK (98), `pvp_karma_test`
  ALL OK, 43, COMPANION TEST ALL OK (756), WIRING TEST ALL OK (123), GM SHOP TEST ALL OK (138), MONEY ORDER TEST ALL OK (187).
  `gear_fix_test` на первом прогоне поймал свою ошибку: `AiSocial.pkSpare` звал `wearable` напрямую, мимо правила
  `countsAsGear` (ADR-0066), — исправлено, перепрогон зелёный. `traders_test` — 1 из 229, причина не в этой работе (задача в
  разделе ADR-0087 ниже). Сборка — шаг 09 20.12 00:25: `SETUP 09 FINISHED` (внутри — `SETUP 10 FINISHED`), вместе с ADR-0087; первая попытка упала на выкладке — jar держал фоновый харнесс.
- [ ] **Вопрос владельцу: купонное оружие после ПК.** Ядро не даёт надеть его никогда (число ПК не падает). «Отмылся — надел
  обратно» — только оверлеем датапака (16 предметов без `pkCount`) или сбросом числа ПК вместе с кармой; оба — отход от
  офсервера (по Mobius), решает владелец.
- [ ] Запасное оружие тем, кто его уже продал: бот этого мира, оставшийся с одним купонным оружием, запасного не имеет, пока не
  получит другое (покупки «впрок» нет). Вариант — покупка самого дешёвого оружия торговца в ближайшем походе; квизом.
- [ ] Кошелёк на бафы у ботов 10–19 (`AiBuffs.walletFor`) не менялся: покупают при 5 000 свободной адены. Если по прогону
  покупателей не окажется — квиз о доле кошелька.
- [ ] `//reload config` ядра возвращает `RateKarmaLost` к значению ядра до `//aibot reload` — при жалобе перечитывать ключ в тике
  `AiLife`.
- [ ] Долг размера файлов, добавка: `AiPkDrop.java` — ровно 800 строк (карма смерти и рейт просятся в свой файл-тело при
  следующей правке), `AiQuest.java` — 2 568, `AiSocial.java` — 2 823, `AiBuffs.java` — 6 122, `AiBotManager.java` — 3 451,
  `AiLife.java` — 1 372.
- [ ] У `tools\karma_buffs_test` нет «порч» исходников (проверки врезок — по тексту); добавить при следующей правке.
- [~] **Найдено 19.12 при подготовке квиза П4 — пустые кланы прошлых миров** (сделано 20.12, ADR-0087: распускаются при вайпе и старте, раздел ниже). `//aibot wipe` удаляет персонажей
  (`GameClient.deleteCharByObjId`), кланы в базе остаются: `java0` 19.12 20:06 `ClanTable: Restored 9 clans`, в `clans.json` —
  SwornHand, ValorEagle, BonePact (12.12), FangOfTusk, SpiderPact, DrumHost, ValorHounds (15.12) без единого члена. По коду
  (`AiClan.joinTick` → `fit`: уровень клана, умения, замок, казна) такой клан для большинства ботов «лучший», а
  `AiClanRecruit.askToJoin` без главы молча возвращается — попытка тика (`asked`) потрачена. По логу: за 55 минут после первых
  основателей 11 просьб с ответом (9 «да») при 101 боте. Ещё один клан с ботом-главой — ShieldsOfWillow спутницы (вайп её
  хранит): вместе с пятью новыми выходит `MAX_CLANS` = 6 — после 21:53 основателей в логе нет (связь по коду, в мире не
  проверено). Решение квиза 19.12 (пятый раунд) — распускать.
- [~] **Найдено 19.12 — при выключенном ГМ-шопе клан ботов не растёт выше 2 уровня** (сделано 20.12, ADR-0087: предмет уровня у торговца Luxury, раздел ниже) (20 мест): предметы 3–5 уровня (Blood
  Mark, Alliance Manifesto, Seal of Aspiration) глава покупал только в ГМ-шопе ботов (`AiClanLife.shopWork` за `AiGmShop.open()`).
  Шесть кланов × 20 = 120 мест на мир в 500 ботов. Решение квиза 19.12 (пятый раунд) — предметы у торговца Luxury, кланов — по числу ботов.

## Группы с 12, клан с первой профессии (19–20.12, ADR-0087, ARCHITECTURE 18zzzd)

Пакет П4 спеки `docs\craft_spec_2026-12-19.md` (Т6, Т7). Квиз 19.12, пятый раунд («Журнал решений»). Собрано шагом 09 вместе с
ADR-0086 (20.12). Новых файлов модуля, крючков и файлов состояния нет.
- [~] **Группы с 12.** `AiGroup.MIN_LEVEL` 20 → 12; `wish` — с 12 уровня причина искать пати есть всегда («вместе быстрее»);
  молодая пати (есть участник ниже 20; `young`, `capOf`, `roomOf`): пять мест, любой состав, без просьб о ролях; с 20 — как
  было. В игре не проверено: в debug.log объявления и ответы ботов 12–19, пати по 2–5 до 20 уровня, после 60–90 минут
  невыгодная пати распадается; не задерживает ли пати квесты на соски (квесты ждут, пока бот в пати).
- [~] **Пустые кланы распускаются.** `AiClanCore.dissolveEmpty` (альянс → замок → холл → `ClanTable#destroyClan`), зовут конец
  `//aibot wipe` и `AiClan.init`; `AiClanRecruit.answerable` — в клан, где ответить некому, бот не просится. В игре не
  проверено: при первом старте — `java0` `AiClanCore: 7 clan(s) without a single character dissolved (ADR-0087): …` (семь кланов
  миров 12.12 и 15.12; число — по `clans.json` 19.12), `ClanTable: Restored …` на следующем старте меньше на столько же; клан
  спутницы ShieldsOfWillow остаётся; после следующего `//aibot wipe` — строка «Clans left without a character, dissolved: …».
- [~] **Кланы по числу ботов.** `MAX_CLANS` убран; `AiClan.seekers / foundNow / joinNeed / joinAsks`; одиночек около 10 %
  (`ALONE_MIN` 0,10). В игре не проверено: кланов ботов больше шести, когда ботов 20+ больше, чем мест; доля ботов 20+ без
  клана идёт к 10 %; просьб о вступлении за час заметно больше 11.
- [~] **Предмет на уровень клана у торговца Luxury** (ГМ-шоп закрыт). `AiClanCore.isLevelItem`, `AiClanLife.luxuryPart /
  luxuryWork / doLuxury / luxuryMissed`, `AiBrain.TripPlan.toGiran`, шаги `AiTrip` `CLAN_LUXURY` и `CLAN_GIRAN`. В игре не
  проверено: у главы клана 2 уровня с казной на цель — поход «дела клана … за предметом на уровень клана - к торговцу Luxury»,
  в журнале клана «купил для клана у торговца Luxury Blood Mark x1 за 500 000», затем «поднял клан … до 3 уровня».
- [x] **Гейты (20.12, сервер остановлен, модуль собран JDK 27):** GROUP CLAN TEST ALL OK (101; новый `tools\group_clan_test`);
  `party_prof_test` ALL OK, 20; CLAN ACADEMY TEST ALL OK (146); RAID ORDERS TEST ALL OK (567); LOT MERGE TEST ALL OK (75);
  RECIPE FATE TEST ALL OK (228; список шагов похода дополнен `CLAN_LUXURY`, `CLAN_GIRAN`); LUXURY TEST ALL OK (185);
  `press_test` 69, `feud_test` 119, `conflict_test` 38, `pvp_karma_test` 43 — ALL OK; WALK TEST ALL OK (112); GOALS LOCK TEST
  ALL OK, 38. Не зелёные, причина не в этой работе: `clan_trial_test` — блок H19, 4 из 61 (известное: шаг 09 уже ставил
  крючок в дерево ядра; `ClanTrialTest` — код 0); `traders_test` — 1 из 229 (задача ниже).
- [ ] **`tools\traders_test`: «сток» 30098.htm берётся с сервера.** Проверка «оверлей = сток + одна ссылка» читает сток из
  `server\game\data\html\merchant\30098.htm`; шаг 10 ещё 14.12 положил туда оверлей (файлы равны побайтно) — проверка падает
  на любом дереве этой машины. Против стока из `kb\source\datapack.zip` (`html/merchant/30098.htm`) правило держится (сверено
  20.12). Фикс харнесса: брать сток из архива датапака.
- [ ] Допущения ADR-0087 на проверку прогоном: (1) бот 12–19 в пати откладывает мелкие квесты до распада пати — если квесты
  на соски встанут, квиз «квесты в молодой пати»; (2) бот 22 в пати с 19-м живёт по правилам молодой пати; (3) с 12 уровня
  бот зовёт в пати и живого игрока рядом; (4) приём в клан по-прежнему решает глава (35–85 %) — «каждый вступает» идёт не с
  первой просьбы; (5) основатель с лидерством ниже 0,55 — только когда мест нет вообще.
- [ ] Места клана растут уровнем: 10 / 15 / 20 / 30 / 40 (уровни 0 / 1 / 2 / 3 / 4+). Уровни 1 и 2 — SP и адена главы; если по
  прогону главы не набирают SP на уровень (`AiClanCore.levelSp`) и ищущие стоят без мест — квиз (ещё кланы вместо роста).
- [ ] Долг размера файлов, добавка: `AiGroup.java` — 1 956, `AiClan.java` — 1 959, `AiClanCore.java` — 1 310,
  `AiClanRecruit.java` — 1 057, `AiClanLife.java` — 876 (20.12, ADR-0088: 764 — правило готовых вещей вынесено в
  `AiClanStock`), `AiTrip.java` — 2 743, `AiBrain.java` — 1 803.

## Клан одевает своих (20.12, ADR-0088, ARCHITECTURE 18zzze)

Пакет П2 спеки `docs\craft_spec_2026-12-19.md` (Т1, Т8, Т9, Т11). Квиз 20.12, шестой раунд, и решения агента — «Журнал
решений». Собрано шагом 09 20.12 02:58. Новые файлы модуля: `AiClanNeeds.java`, `AiClanStock.java`, `AiClanFund.java`,
`AiClanBring.java` (логика); новый шаг похода `CLAN_GEAR`; крючков, новых вызовов ядра и файлов состояния нет.
- [~] **Книга нужд и общий склад кусков / рецептов / материалов.** `AiCraft.bill` (счёт цели), `AiClanNeeds.book / above /
  toGive / allot`, `AiClanStock.visit → parts` (из `AiClanLife.doWh`, шаг `CLAN_WH`). В игре не проверено: в debug.log у ботов
  кланов строки `CLAN` `STOCK gave …` и `STOCK took … by the queue`; в журнале бота — «сдал в общий склад клана: …», «взял
  из общего склада клана на свою вещь: …»; раз в 10 минут — `CLAN STOCK parts in N out N; …` (числа растут); вещей D / C
  крафтом в строке `ECONOMY` становится больше, чем в прогоне 19.12.
- [~] **Очередь одевания.** `AiClanNeeds.queue / rankOf` (танки и линия Destroyer → лекари и бафферы → остальные; внутри —
  старший по уровню), `AiClanStock.roll` (боты клана с учениками + живые игроки в игре). В игре не проверено: вкладка Alt+B →
  Clans → My clan — порядок очереди; страница клана у ГМа — строка `Dress queue`.
- [~] **Готовые вещи вниз по линии.** `AiClanStock.gear / assign / view` (правило вынесено из `AiClanLife.gear`): выросшая
  вещь D–C обязательно идёт в склад клана, берёт названный очередью, пропуск — 6 часов. В игре не проверено: в журнале клана —
  «… взял из склада клана … по очереди одевания»; у бота — «передал клану … - вырос из неё», «взял из склада клана …».
- [~] **Закупка из казны «средний D вскладчину».** `AiClanFund.plan / offers / choose / budget / bought`, шаг `AiTrip`
  `CLAN_GEAR` → `AiTripGear.clanStep` (казна платит у прилавка), взносы ×2 — `AiClanFund.share`. В игре не проверено: в
  debug.log — `FUND order: …`, `FUND bought … adena of the treasury`; в журнале клана — «казна купила … для … по очереди
  одевания: …»; первыми одеты танки и дестры 20+; казна не уходит в ноль (не больше половины на вещь).
- [~] **Живой игрок в очереди.** `AiClanBring.pick / carry / tick` (тик из `AiBot` после `AiPkDrop.tick`). В игре не
  проверено: игрок в клане ботов видит себя в очереди на вкладке My clan; когда очередь дошла — шёпот «Твоя очередь в клане:
  … Зайди в любой город - я приду и отдам трейдом», бот приходит в городе и открывает трейд; после перезапуска сервера бот
  помнит, что несёт; игрок 6 часов не в городе — вещь вернулась в склад.
- [x] **Гейты (20.12, сервер остановлен, модуль собран JDK 27):** CLAN NEEDS TEST ALL OK (171; новый `tools\clan_needs_test`,
  35 порч); GEAR FIX TEST ALL OK (211) и GEAR DEAL TEST ALL OK (187) — после правки якорей в харнессах (до правки 1 из 211 и
  3 из 187: правило переехало в `AiClanStock`, строка `countsAsGear` дополнена, вызовов `buyFromNpc` в `AiTripGear` стало 4);
  CLAN ACADEMY TEST ALL OK (146); RECIPE FATE TEST ALL OK (228; в списке шагов — `CLAN_GEAR`); GROUP CLAN TEST ALL OK (101);
  HUNT FIXES TEST ALL OK (296); ECONOMY TEST ALL OK (81); KARMA BUFFS TEST ALL OK (66); LUXURY TEST ALL OK (185); OUTFIT
  TEST ALL OK; COMPANION TEST ALL OK (756); WIRING TEST ALL OK (123); RAID ORDERS TEST ALL OK (567); SHOT KIT TEST ALL OK
  (604); MONEY ORDER TEST ALL OK (187); GM SHOP TEST ALL OK (138); FARM TEST ALL OK (119); RUN FIXES TEST ALL OK (97);
  вёрстка `check_layout.py` — 197 файлов, 221 проверка, 0 проблем. Не запускались: `clan_trial_test`, `traders_test` (не
  зелёные по прежним причинам, их файлы не менялись).
- [x] **Прогон 20.12 с 10:27 (сборка 02:58, мир 19.12 без вайпа, 101 бот) — первые минуты по логу.** Запуск: НАБЛЮДАЛ —
  `server\game\log\aibots\debug.log`, `java0.log`: старт без ошибок (`error0.log` пуст); `AiPkDrop: life.ini KarmaWashRate =
  60 …`; `AiGmShop: … GmShop = false - the GM shop is closed`; `CLAN … | STOCK gave {…} (the book asked …)` и `STOCK took {…}
  by the queue (seat 6 of 10)`; `FUND order: item 376 for Kyrmir (seat 1 из 10), 52200 of the treasury's 149930` → `SHOP …
  bought Iron Plate Gaiters(376) x1 for 52200 (… clan paid 52200)` → `FUND bought … (left 97730)`; основаны кланы SteelBanner
  (10:30) и BannerOfEinhasad (10:34) — кланов стало больше шести. Строк `ECONOMY` и `CLAN STOCK` на 10:36 ещё не было.
- [~] **Старый клан спутницы в новом мире (найдено 20.12).** Решено ADR-0089 (квиз 20.12, круг 2): вайп удаляет спутницу
  вместе со всеми, её клан распускается общим путём — раздел «Правки по прогону 20.12» ниже; проверка — после вайпа. Было:
  ShieldsOfWillow основан 12.12, 5 уровень, глава — Claude; вайп
  его не трогает (спутница не удаляется, клан не пуст). В казне 19 558 355 адены прошлого мира (у новых кланов 60–230 тыс.);
  за первые 7 минут прогона принял 17 из 21 просившихся (остальные кланы — 2). По правилам ADR-0088 его казна оденет в D
  всех своих 20–39 на старые деньги — строка `ECONOMY dress D` вырастет не от новой экономики. Нужен квиз: что делать с
  казной и складом клана, пережившего вайп (обнулять при вайпе; не пускать в него ботов; оставить). Руками сейчас — только
  ГМ-команда `//pledge dismiss` с главой в цели (`AdminPledge`: `ClanTable.destroyClan` — склад уничтожается, члены выходят,
  необратимо).
- [ ] **Поправка к ADR-0087 (найдено 20.12).** Кланы без лидера и без персонажей ядро удаляет само при каждом старте вместе
  со складами (`DatabaseIdManager`: `DELETE FROM clan_data WHERE leader_id NOT IN …`, `… clan_id NOT IN (SELECT clanid FROM
  characters)`; 20.12 — `Cleaned 35 elements`: из 14 кланов — 9 на старте 19.12 и 5 основанных вечером — в базе осталось 7).
  `AiClanCore.dissolveEmpty` при старте 20.12
  не нашёл ни одного: он нужен только в конце вайпа, до перезапуска. Тексты ADR-0087, CHANGELOG и CLAUDE.md («распускается
  при каждом старте») поправить; в `clans.json` остались записи 7 удалённых кланов (`AiClan: 13 clan(s) known` при 7 в базе) —
  проверить, не мешают ли они счёту мест.
- [ ] **Старт мира этим прогоном не проверяется (20.12).** Ботов ниже 12 уровня нет (98 — 20–39, 2 — 12–19): «мелкие
  квесты у своей деревни», нагрузка квеста и пати-пятёрки 12–19 (ADR-0086, ADR-0087) увидят только новые боты —
  `//aibot dynamic <всего> <в пачке> <часов> <шаг, минут> [сразу]` либо `//aibot add <профессия> [число]`.
- [ ] **Залежавшееся на складе клана.** Куски, рецепты, материалы и вещи клана, которые уже никому в клане не нужны, обратно
  на Рынок не выходят. Нужен путь «глава или офицер выставляет лишнее склада на Рынок, выручка — в казну» (квиз: кто
  выставляет и через сколько).
- [ ] **Поход в Гиран ради собранного набора.** Материалы, взятые на визите к складу клана, доводят крафт в том же походе,
  только если поход и так идёт через Гиран; иначе крафт ждёт следующего. Если по строке `CLAN STOCK` выдача идёт, а крафта
  D / C в `ECONOMY` нет — добавить причину похода «набор собран» (как `toGiran` у предмета уровня клана).
- [ ] **Бот уходит из клана с вещью клана.** Вещь `CLAN_OWNER` остаётся у ушедшего (запись в `State.lent` висит). Нужно:
  вернуть вещь перед уходом либо списать (квиз).
- [ ] **Очередь закупки строгая — проверить прогоном.** Первый по очереди получает оружие и весь набор раньше, чем казна
  начнёт одевать следующего. Если по вкладке My clan первый одет целиком, а остальные долго голые — квиз «сначала всем
  оружие, потом броня».
- [ ] **Страница My clan сдвигает отсчёт ожидания.** `AiClanBoard.mine` и строка `Dress queue` зовут `AiClanStock.assign`,
  который ставит метку «вещь ждёт» — 6 часов могут начаться от просмотра страницы, а не от визита бота. Развести чтение и
  запись меток.
- [ ] **`State.lent` без общего замка.** Новый код пишет карту под монитором состояния клана; старые читатели
  (`AiClanRecruit`, один цикл `AiClan`) — без него. Перевести карту на `ConcurrentHashMap` либо читать под монитором.
- [ ] Допущения ADR-0088 на проверку прогоном: взносы ×2 (потолок 40 %) не оставляют ботов без денег на расходники;
  половины казны хватает на D-оружие (в больших городах до 1,5 млн) раньше 30 уровня первых танков; что происходит с вещью
  жадного бота, сданной «поносить», когда её вернули в склад (кто её забирает), — **не проверено**, посмотреть по журналу клана.

## Правки по прогону 20.12: шесть пунктов владельца (ADR-0089, ARCHITECTURE 18zzzf)

Сообщение владельца 20.12 (шесть пунктов) и квиз в два круга — «Журнал решений», запись 20.12. Причины по журналу прогона
и коду — ADR-0089, «Контекст». Ветка `fix/run-1220` от `dev` `f13e38f`. Новые файлы модуля: `AiAssist.java`,
`AiNameMatch.java`, `AiRaidGather.java` (логика), `AiCompanionKit.java` (тело). Крючков ядра, шагов установки и новых файлов
состояния нет. После сборки владелец делает полный вайп (`//aibot wipe confirm`) и запускает мир с чистого листа.
Проверки 20.12 12:25–13:15 (сервер остановлен): RUN 1220 TEST ALL OK (313), COMPANION TEST ALL OK (754), WALK TEST ALL OK
(112), RAID ORDERS TEST ALL OK (567), CLAN ACADEMY TEST ALL OK (146) — в четырёх последних ожидания и якоря обновлены под
квиз и новые места кода (список — CHANGELOG 20.12); пачка из 52 соседних харнессов — 47 с кодом 0, три красных — те же
якоря (после правки зелёные), два красных не от этой работы (`clan_trial_test` H19 — 4 из 61, `traders_test` — 1 из 229);
`WorldTest` ALL OK, 91 (один прогон из восьми — `FAILED 4 of 91`, не воспроизведён, какие проверки — не снято); шаг 09 —
`SETUP 09 FINISHED` 20.12 13:24. По находке харнесса запись `companion.json` повторяется при отказе «доступ запрещён»
(`AiCompanionState.replace`, до 5 раз). Запуск: НЕ ПРОВЕРЕНО — проверка в игре за владельцем.
- [~] **1. Сбор рейда: 6 минут, от 7 из 9; договорились — идут сразу.** `AiRaidGather.rule / need / drop / tick / party / go`,
  окно покупок 3 минуты (`prepTime`, `AiRevive.prepStop`), удержание ходьбы `AiClanDuty.keep` (90 с). Правило Core 03.12
  «только полной пачкой» отменено. В игре не проверено: в debug.log строки `RAID` — `phase GATHER -> BUFF: N of M at the rally after S s` (с хвостом `- goes without the absent`, если пришли не все) не позже 6 минут от созыва
  при 7+ на месте; `OUT of the raid in GATHER: …` у не дошедших; `IN on a freed seat`; пати у ботов на точке сбора до выхода;
  в журнале бота — «время на закупку вышло - иду на сбор с тем, что есть».
- [~] **2. Спутница Claude с чистого листа.** `AiBotManager.wipe` удаляет её вместе со всеми и создаёт заново
  (`AiCompanion.onWipe`, `ensureCompanion`); без хозяина стоит на площади Гирана (`AiCompanionState.release`,
  `AiCompanion.park`); комплект по уровню хозяина и расходники — `AiCompanionKit.serve`; выданное не товар —
  `AiCompanion.keeps / kitObjects`. В игре не проверено: после вайпа в ответе команды строка `Companion Claude: born again
  (…), waits on the square of Giran for a call; her memory is kept`, её клан в списке `Clans left without a character,
  dissolved`; Claude 1 уровня стоит на площади и никуда не уходит; после кодовой фразы службы — уровень хозяина, профессия,
  шёпот «Оделась по твоему уровню: D-грейд.» (ниже 20 — без грейда), в `java0` строка `AiCompanionKit: Claude (…) dressed for
  …`; заряды и банки HP появляются и пополняются; после 40 / 52 / 61 / 76 уровня хозяина — новый комплект, старого в сумке
  нет; после «свободна» идёт на площадь и стоит; `//aibot bio Claude` — память прежняя.
- [~] **3. Ultimate Defense только в бою.** `AiTacticsPlan.situationalOf / situational`, `AiReflex.lastingSelfBuff`. В игре не
  проверено: танк у рейд-босса вне боя Ultimate Defense не кастует; под боссом или игроком при низком HP — кастует.
- [~] **4. Имена в чате и место в рейде живому игроку.** `AiNameMatch` (звучание, падеж, одна неверная буква),
  `AiBotManager.heard` (строка без имени — боту в цели), `AiRaid.liveAsk` → `AiRaidGather.liveJoin` / `inviteLive`. В игре не
  проверено: «Берира, привет», «Haldr можно с вами?» (бот Haldir) — отвечает названный; строка без имени при боте в цели —
  отвечает он; у пачки на сборе «можно с вами на РБ? дайте пати» — шёпот «Место есть, идём на …» и окно пати от лидера
  пачки; при полной пачке — «Пачка полная…» и место того, кто не дошёл.
- [~] **5. Бот рейда не уходит в пати живого игрока.** `AiRaid.liveInvite` в `AiBotManager.onPartyInvite`. В игре не
  проверено: приглашение боту пачки на сборе отклоняется, в ответ — шёпот о месте в рейде и приглашение от лидера пачки.
- [~] **6. Ассист по слову, своих не бьют.** `AiAssist` (`word`, `heard`, `monster`, `strike`, `refusal`, вопрос модели
  `ASSIST`), врезки в `AiHunt.assistPick`, `AiBot.findThreat`, `AiGoals` (тик ASSIST), `AiAct.attack`. В игре не проверено: бот
  в пати игрока и Claude на службе не бьют выделенного игроком монстра и игрока, пока не сказано «ассист» / «по цели» / «бей»;
  после слова — ответ «Есть, бью по твоей цели…», монстров бьют сразу; своего (пати, клан, альянс) — «… — свой, по своим не
  бью»; чужого — строка debug.log `ASSIST VERDICT on … : STRIKE | REFUSED by the model` и реплика; «стоп» / «не бей» —
  «Понял, без твоего слова не бью».
- [ ] **Дорога у восточного выхода Глудина (найдено 20.12).** Созвавший рейд 20 минут стоял в Глудине: план дороги к точке
  сбора менялся каждые 15 секунд «пешком ↔ к телепорту». Удержание ходьбы (ADR-0089) убирает качание, но саму дорогу не
  чинит — посмотреть место в редакторе карты (ребро графа у выхода, `route_problems.json`).
- [ ] **Автоплей у бота, который ждёт на сборе рейда (найдено 20.12).** По журналу прогона у стоящих на точке сбора автоплей
  был включён — проверить, не бьют ли они мобов вокруг точки сбора и не уводит ли это их от неё.
- [ ] **Клан с живым игроком после вайпа.** Вайп удаляет главу-бота (и спутницу), а клан, в котором остался живой игрок, не
  распускается (`dissolveEmpty` его не трогает) — клан остаётся с главой, которого нет. Квиз: передавать главенство живому
  игроку либо распускать.
- [ ] Допущения ADR-0089 на проверку прогоном: 3 минуты на покупки хватает боту в городе; 2 минут досбора хватает замене;
  танк и лекарь среди пришедших — не слишком ли часто отменяет рейд; вердикт модели `ASSIST` на 2 минуты; опечатка в имени
  от 5 букв не цепляет обычные слова; расходники любого грейда у Claude считаются выданными (не продаёт и свои).

## Второй прогон 20.12: спутница под хозяина, ассист участника пати, рейд (ADR-0090)

Разбор журналов прогона 20.12 (16:13–23:14, 701 бот) и квиз владельца; подробности — ADR-0090, CHANGELOG 20.12. Ветка
`fix/companion-raid-1220` от `dev` `478f7ff` (PR #51 с ADR-0089 влит). Новый файл модуля `AiCompanionFit.java`, харнесс `tools\fit_test`.

По журналам ADR-0089: `Запуск: НАБЛЮДАЛ` — вайп (101 бот, 7 кланов, Claude 1 уровня на площади), комплект A по зову хозяина 64,
сбор рейда 389–419 с при 7–8 из 9 и сразу при 9 из 9, Ultimate Defense 6 раз только в бою, отказ бить своего
(`server\game\log\java0.log`, `server\game\log\aibots\debug*.log`).

- [~] Claude под каждого хозяина: уровень вниз и класс — перерождением (`AiCompanionFit.round`, `AiCompanionBody.reborn`).
- [~] Класс по слову хозяина («стань …», «будь …», «сама выбери класс») и дополняющий роль хозяина по умолчанию.
- [~] «Клод» = Claude (`AiNameMatch.said`).
- [~] Слова ассиста от живого участника пати (не лидера): режим у всех ботов пати, его монстр первым.
- [~] Поход не ждёт в пати дольше 2 минут; неудачный рейд распускает пачки.
- [~] Порог сбора рейда — от состава созыва.
- [~] Разбитый рейд кончается: меньше половины у босса 3 минуты.
- [~] Молодой босс (до 40): на 5 ниже среднего, участники на 3 выше, оружие D у танка и урона; урон сначала по свите.
- [x] Сборка и харнессы (сервер остановлен): шаг 09 — `SETUP 09 FINISHED`; 18 наборов зелёные, числа — CHANGELOG 20.12. Не
  гонялись `money_order_test`, `supply_test` (нет `run.ps1`) и наборы из перечня CHANGELOG.
- [~] Память без эха (слово владельца 20.12): заметка-петля и заметка-повтор не сохраняются, при чтении файла памяти повторы
  склеиваются (`AiEcho`, `AiPersona.adjust`, `AiLife.memory`). Если Claude продолжит повторять фразу — чистить `talk` и `facts`.
- [~] Строка для чата вместо сырого исхода (слово владельца 20.12): `AiLlm.requestReport(…, plain, …)`, `AiEcho.plain`; за подарок —
  «Спасибо за подарок: …».
- [~] Нагрузка: `AiKb.sellersOf` — один поиск на загрузку базы знаний (было 5 % процессора сервера).
- [ ] Рейд: лекарь входит в бой с 37 % маны после фазы бафов — ждать ману перед `FIGHT`.
- [ ] Рейд: к Malex Herald of Dagoniel отряд стоит в 2 700–4 000 от точки сбора (4 сбора по 0–1 из 9) — дорога к точке сбора.
- [ ] Нагрузка (замер 20.12, 701 бот, JFR 60 с; сервер 3,9 ядра из 12): кэш `AiRoutes.travelReserve` на бота (≈ 10 % — зовут
  `AiBazaarBot.budget` и `AiGroup.contract` → `AiSocial.snapshot`; результат зависит от адены — сначала замер попаданий), поиск пути
  свиты к лидеру в ядре (`AttackableAI.thinkActive` → `Creature.moveToLocation`, 23 % — решение владельца о крючке).
- [ ] `debug.log` при 700 ботах — 8 МБ в минуту, 40 файлов хватает на 4,3 часа (строки `STATE` — 35 %).
- [ ] Экономика (строка `ECONOMY` 21:04): ноль крафтов за 4,8 часа; Crystal D и Gemstone D нужны 660 ботам, на продаже 0.
- [~] Гайд спутницы `docs\companion_guide.html`, раздел 7: перерождение и слова класса (`.pdf` не перепечатан — печать ARCHITECTURE 18zzh).
- [ ] Допущения ADR-0090 на проверку прогоном: таблица «роль хозяина → класс», пороги молодого босса 5 / 3 / D, 2 минуты ожидания похода.

## Документация: `ARCHITECTURE.md` по разделам, указатель модулей (21.12, ADR-0098)

Квиз владельца копии 21.12 (журнал решений); подробности — ADR-0098, CHANGELOG 21.12. Ветка `feature/dev-docs` от `dev` `e22c37f`; 22.12 пересобрана на `dev` `7d117f3` (журнал решений 22.12).
План папки `docs/dev` — ADR-0070 (перенесён в `dev` этой работой).

- [x] Раскладка: 111 разделов → `docs/architecture/<номер>-<тема>.md`, `docs/ARCHITECTURE.md` — вступление и оглавление; без потерь
  (независимая сверка с `e22c37f`: 111 из 111, 5 598 строк); 267 ссылок на разделы целы.
- [x] `tools/dev_docs_test/dev_docs.py` — `split` / `index` / `check` / `selftest`; `DEV DOCS SELFTEST ALL OK (62)`, `DEV DOCS CHECK ALL OK`.
- [x] `docs/dev/README.md` и указатель модулей `docs/dev/module-index.md` (194 файла).
- [x] Правило автора: `CLAUDE.md` 1.2, 3.4, 4.2, 6.2.
- [ ] Агент автора работает по новому правилу: новый раздел — файлом или через `split`; первый PR автора после раскладки — `check` зелёный.
- [x] Карта кода `docs/dev/03-code-map.md` (21.12): папки, кто может вызывать ядро, 18 паспортов подсистем с цветом, расхождения
  заголовков файлов с `CLAUDE.md` 2.3; ссылка из `docs/dev/README.md`. Дальше — главы 01, 04, 05, 06, 07; глава 02 — после ветки возврата.
- [x] `STATUS.md` по месяцам (21.12, ADR-0099, квиз 21.12): команда `dev_docs.py status`; 119 разделов и 238 записей журнала старше
  14 дней — в `docs/status/2026-10.md` / `2026-11.md` / `2026-12.md`, STATUS 1 704 450 → 824 523 байт, без потерь (независимая
  сверка); `DEV DOCS SELFTEST ALL OK (141)`, `DEV DOCS CHECK ALL OK`. Правило — `CLAUDE.md` 1.1, 3.4, 6.1.
- [x] Приёмка 21.12 (журнал решений): семь замечаний ревьюера исправлены — запись `status` / `split` / `index` пакетом с откатом,
  отказ на повтор, новая шапка архива, `[~]` → `[x]` в `CLAUDE.md` 3.4; `DEV DOCS SELFTEST ALL OK (221)` (8 мутантов пойманы),
  `DEV DOCS CHECK ALL OK (1183)`.
- [x] Пересборка 22.12 на `dev` `7d117f3` (PR #54, #56 автора; журнал решений 22.12): `ARCHITECTURE.md` и `STATUS.md` — у автора,
  раскладка собрана заново — 118 разделов (новые 18zzzh – 18zzzn), указатель — 211 файлов, архив — 121 раздел и 240 записей (с 08.12),
  `open.md` — 125; независимая сверка с файлами автора — пропавших строк 0; отметка «Этап 0а» `[~]` → `[x]` перенесена в
  `docs/status/2026-12.md`; номера ADR-0091 / ADR-0092 заняты автором — наши ADR-0098 / ADR-0099; карта кода дополнена файлами
  ADR-0091 – ADR-0097 (19 паспортов); `DEV DOCS SELFTEST ALL OK (221)`, `DEV DOCS CHECK ALL OK (1224)`.
- [~] PR в `dev`: PR #53 открыт и закрыт владельцем копии 21.12 без вливания до правок автора; 22.12 после пересборки — открыт заново
  (квиз 22.12, журнал решений), ждёт вливания.
- [ ] Разобрать `docs/status/open.md` — 125 незакрытых пунктов из архива (владелец копии и автор): `[x]` / `[-]` / `[>]` в архивном
  файле, затем `status`.
- [ ] Расхождения, найденные картой кода (её последний раздел): `AiLimits`, `AiSignsRules` — заголовок против `CLAUDE.md` 2.3;
  `AiBotManager` вызывает ядро, телом не назван; семь файлов без пометки «тело / логика» — решить с автором, что правится.
- [~] Слой правил (21.12): указатели правил слоя и профилей ролей — на оглавление и файлы разделов, `docs/status/`, `docs/dev/`;
  клон `setup/litany` пересобран в эту ветку (`clone_build.py build` / `check` — OK; 22.12 — снова, после пересборки). Правило ADR-0070 «поменял механику — обнови
  страницу `docs/dev`» — когда появятся страницы механик.

## Кристаллы, гемы, Маммоны, катакомбы, бижа, свита боссов (23.12, ADR-0101, ветка `feature/crystals-gems-bosses`)

Разбор живого лога 22.12 (701 бот, `debug*.log` 07:51–23:25), до квиза:
- C 40–51: 560 ботов, оружие C 0 %, сет C 0 %; у ~1 500 целей крафта «no source yet: Crystal: C-Grade» — `AiCraftChain.source` не видит
  прилавок Luxury (`AiTraders`, кристаллы D–S в `traders.json`), поход не ставится (`NO TRIP` 2 413 против `TRIP` 540).
- Кристаллизация у Supply Crafter есть (`AiTrip` шаг `CRYSTALLIZE`), за день не разбито ни одной вещи: лишнее уходит торговцу и на Рынок.
- Гемы D/C/B продают Mineral Trader и бакалейщики (KB `shops.json`: 30063, 30081, 30893, 31263, 31274, 31307, 31319, 31442, 31443, 31952,
  31963); куплено за день 11 раз; гемы A / S у NPC не продаются.
- Катакомбы: `OUTING not alone yet` 938, `POSTPONED - no buffs` 115 — выходов почти нет.
- Рейд на Pastu 22.12 22:34–23:00: урон брал свиту, но ~1 600 снимков «AI IDLE target Pastu's Shadow» — цель взята, удара нет
  (`AiRaid`: повторный `engage` только при `!isFighting()` либо смене цели).
- Бижа: в коде запрета на бижу D не найдено (`AiBrain.score`, `AiOutfitFit.mayWear`); надевание идёт только из `AiBot.equipBestNow`.

Квиз владельца 23.12 (два раунда, ответы дословно по смыслу):
1. **Кристаллизация**: лишнее + по заказу. Топовые оружие, броню и бижу не бить — на Рынок; хорошее, потенциально дорогое (даже не топ) —
   тоже на Рынок. Бить только то, что считается Low своего грейда. Отличать — таблица по источникам + цена; гномы бьют шмот, если кристаллы
   дороже вещи; топ-сеты защищены. По заказу — и боты, и живой игрок (гном Artisan / Warsmith рядом или Supply Crafter; игрок — трейдом за
   плату; топовую вещь игрок может принести сам).
2. **Luxury**: гемы D–S в продажу, тумблер на каждый, по умолчанию включены, авто-цена как у кристаллов; починить «нет источника» у
   кристаллов C (правило видит Luxury и Mineral Trader).
3. **Катакомбы**: боты сами собирают пачку (от 5, хил и танк), бафаются перед входом, тянут по 1–2 моба, в толпу комнаты не лезут. Запрет
   ADR-0063 «новой пати под подземелье не собирать» снят словом владельца 23.12. Смену недели делает владелец (кнопка / страница).
4. **Маммоны**: весь ассортимент Merchant of Mammon под план бота; продавать излишек гемов и кристаллов за АА, если выгоднее Рынка;
   Black Marketeer — когда выгодно, а не только при нехватке адены.
5. **Бижа**: видели у ботов 20–39 (у подписчика; логов нет) — строка лога причины и проверка бижи при получении вещи и подъёме уровня.
6. **Свита боссов**: сначала хилы свиты, потом самый опасный по урону (маг или стража); при респавне свиты сразу переключаться с РБ на неё
   (почти в ту же секунду). Стояние «с целью без удара» чинится в любом случае.
Третий раунд квиза 23.12 (после записки архитектора): **бить только Low** — правило цены «кристаллы дороже вещи» не вводится (по
справочным ценам кристаллы дороже продажи торговцу у 1 526 вещей из 1 572); плюс конфиг уровней, который удобно править руками и
перечитывать из браузера (страница настроек). Пункт «гемы и кристаллы за АА» **убран** (ни один мультиселл датапака не производит 5575).
Заказ живого игрока у гнома-бота — **два трейда с записью** (вещь → кристаллы обратно; долг гнома в файле, возврат после перезапуска).
План файлов (записка архитектора 23.12): `kb\gear_tier.json` + `kb\tools\gen_gear_tier.py` (загрузка — `AiData.loadKb` → `AiCrystal.load`),
`AiCrystal` + `AiCrystalDeal` (логика, фасад `AiCrystal.*`), `AiSignsMammon` (логика), `AiSignsCrew` (логика), `AiRaidGuards` (тело, зовёт
только `AiRaid.firstTarget`); раздел архитектуры 18zzzo.
Источники уровня вещей: поиск по сайтам 23.12 надёжных списков Low / Mid / Top Interlude не дал (strategywiki, l2db.net — без таблиц) —
основа: таблица классов владельца `kb\class_gear.json` (лучшее на грейде по ролям), признак `top` и цены датапака.

Итог 23.12 (ADR-0101, ARCHITECTURE 18zzzo, CHANGELOG 23.12):
- [~] Кристаллизация Low: гном бьёт своё, боты — через гнома рядом или Supply Crafter в Гиране, живой игрок — два трейда с записью;
  конфиг `crystals.json` и кнопка на странице настроек. Харнесс `tools\crystal_test`.
- [~] Гемы D–S в Luxury (12 товаров, тумблеры), «нет источника» у кристаллов / гемов C — источник `luxury`. `traders_test`, `luxury_test`.
- [~] Маммоны: план Merchant of Mammon (свитки заточки, A / S кристаллы и гемы, Blessed SoR), Black Marketeer по простою AA, снятие SA
  (спит — случаев в базе знаний нет). `tools\mammon_test`.
- [~] Своя пачка в катакомбы, осторожный пулл, отдых лидера. `tools\signs_crew_test`, `signs_test`, `group_clan_test`.
- [~] Бижа: строка `EQUIP` о лучшей биже в сумке и причине, переодевание после изменения сумки. Причина не найдена.
- [~] Свита: лекари → опасные → меньше HP, проклятие рейда учтено, «стоит без удара», пульс респавна. `tools\raid_guards_test`.
- Ревью хранителя инвариантов 23.12: 15 находок, исправлены 13 (таблица — ADR-0101), по одной — вопрос в игре (порог пулла), одна — долг ниже.
- [ ] Долг (CLAUDE.md 3.3): `AiSocial.java` 3 367 строк, `AiRaid.java` 3 816 — выше лимита 800 и до этой работы; `AiCrystalDeal.java` 831 (на
  грани). Поделить по доменам (механика трейдов гнома и `jewelWatch` — отдельный файл тела; файл заказов игрока — из `AiCrystalDeal`; разбор
  харнессов, прибитых к тексту) — отдельная задача, сначала квиз.
- [ ] `tools\craft_kb_test` красный на любом дереве (23.12: 6 + 2 проверки): сравнивает `kb\crafting.json` / `trade.json` с HEAD, а писался под
  коммит до ADR-0063 («the HEAD trade.json has no "mobs"»); у этой работы оба файла = HEAD. Чинить базу сравнения, как у `class_gear_table_test`.
- Вопросы владельцу (квиз в следующей сессии): (1) предел урону в рейде «нижний уровень свиты + 8» (участник на босс + 8 проклят на свите);
  (2) научить `AiCraft.saScore` Wild Blow / Blessed Body / Critical Slow / HP Regeneration / Miser — иначе снятие SA не работает;
  (3) Red Crescent Earring (847) — Low по таблице (только строка No grade), защитить строкой `847 = Top` в `gear_tier_overrides.txt`?

## Третий участник: `dev` с одобрением, раздел 9 `CLAUDE.md` (23.12, ADR-0102, ветка `feature/participants-flow`)

Квиз владельца 23.12: (1) как пустить третьего разработчика при ограничении «только участники» → «добавить коллаборатором, с правом
мерджить в дев только если есть хоть один апрув»; (2) коммит, push и PR в `dev`, когда готово → «да, сделай PR для него».

- [x] GitHub: правило `dev-pr-approval`, ключ и окружение `version-bump`, приглашение — сделано 23.12, сверено ответами API; обход
  ключом проверен живым push на тестовой ветке (ADR-0102 «Проверка»).
- [x] `VersionTest` — ALL OK, 113.
- [~] Действие `version` под правилом — после вливания PR: в `dev` появился коммит `version: …`, второго запуска на нём нет.
- [~] Первый PR третьего участника: кнопка «Merge» недоступна до одобрения автора или владельца копии.
- [ ] Владельцу копии: нужна ли роль участника в самом слое правил (`setup\litany\`) — строка «владелец этой машины — автор
  проекта», одна папка `proposals\`. До решения действует `CLAUDE.md` 9 п. 5.

## Список кристаллизации страницей, иконки вещей (24.12, ADR-0103, ARCHITECTURE 18zzzp, ветка `feature/crystal-list-page`)

Слова владельца 24.12: таблицу «что бить на кристаллы» в текстовом виде править неудобно — нужна отдельная страница: по грейдам,
категории «Оружие», «Броня», «Бижутерия», названия и иконки; вне списка боты бьют только по запросу игрока.

Квиз 24.12 (ответы владельца):
1. С чего начать список — «Я выставлю сам список предметов какие можно бить на кристаллы, а потом ещё отдельно тебя попрошу
   сделать его списком по умолчанию, но который можно будет редактировать». Список пуст до первого сохранения.
2. Заточенное / аугментированное / с SA — «С одобрения владельца … Если нету у владельца оружия лучше грейдом или по силе, то
   переспрашивать точно ли он хочет разбить эту вещь, ведь запасной нет … Сам у себя гном не спрашивает, он сам должен понимать
   есть у него запаска или нет».
3. Строки — «Безымянные не надо, СА есть или нету не особо важно … Если предмет выбран то какое б там СА не стояло — он может
   биться на кристаллы».
4. Иконки — отдельного шага не надо: выгрузить один раз, ставить существующим шагом (09); у кого сервер стоит — запустить 09.

Сделано 24.12:
- [~] Правило: бот сам бьёт только вещи списка (`AiCrystal.refusal`), оружие с SA — за базой; уровни Low / Mid / Top, `kb\gear_tier.json`,
  генератор и файл правок удалены. `crystals.json` — формат 2 (`enabled`, `list`); формат 1 читается как «только `enabled`».
- [~] Страница `http://127.0.0.1:8787/crystals.html` (`crystals.html`, `crystals.js`), ручки `POST /api/ai/crystals/list`, `/save`;
  блок «Кристаллизация» на `settings.html` ведёт на неё.
- [~] Иконки: `kb\tools\gen_item_icons.py` → `src\aibots\web\icons` (820 PNG, `index.json`; 1 572 вещи из 1 572 с иконкой).
- [~] Живой игрок: последнюю вещь места гном не берёт без «да» (`AiCrystalAsk`, врезки в `AiCrystalDeal.onWord / onTradeRequest`).
- Проверки 24.12: CRYSTAL TEST ALL OK (215), CRYSTALS CHECK ALL OK (43), ConsoleTest ALL OK 542 + SETTINGS CHECK ALL OK (94),
  RECIPE FATE TEST ALL OK (229); вид страницы — Chrome без окна на подставном сервере. Шагом 09 не собрано.

Проверенные факты 24.12: `client\systextures\Icon.utx` — пакет `Lineage2Ver121`, после 28 байт заголовка XOR ключом
`байт[28] ^ 0xC1`; у текстуры после свойств 4 байта L2, затем число мипов; форматы DXT1 / DXT3 / DXT5, 32 × 32 (у 21 иконки
`time_*` — 4 мипа, берётся первый). Имя иконки вещи — атрибут `icon` датапака (`stats\items`).

Открыто:
- [x] Владелец заполнил список на странице (24.12, 512 вещей) и сказал: «присвой теперь дефолтными значения по моему выбору» — сделано:
  `kb\crystals_default.json`, первый `crystals.json` пишется с него, кнопка «По умолчанию» на странице; существующий файл не
  перезаписывается. В игре не проверено.
- [ ] Долг: `AiCrystalDeal.java` 867 строк (лимит около 800).
- [x] Иконки — в git (слово владельца 24.12: «Иконки не должны зависеть от клиента»).
- [~] **Справочник проекта `docs/GUIDE.md` (ADR-0104, слово владельца 24.12):** один документ — устройство, установка, все настройки и
  где они меняются, экономика (ГМ-шоп, торговцы, крафт, Рынок, кристаллы), команды `//aibot`, общение с ботами, спутники, модели,
  файлы данных, логи. Собран по коду; обновляется в каждом PR (`CLAUDE.md` раздел 6 п. 2а, шаблон PR), сверка с кодом —
  `python tools/guide_test/check.py` (24.12: GUIDE CHECK ALL OK (209)). `docs/aibot_guide.md` — указатель на него. В игре по
  справочнику всё подряд не проверялось: расхождение — повод править справочник.
- [ ] «Не хуже» для живого игрока считается по грейду и справочной цене, без заточки — допущение агента.

## Прогон 24.12: пати на слабых мобах, паровозики, Семь Печатей, спойл только гномам, доли классов (ADR-0108, ветка `feature/human-hunt-walk`)

Слова владельца 24.12: «Мне очень не нравится то, как они сейчас качаются… Loria, Aelanna, Vellyth, Ilznia, Rolton, Casela бегают
огромной толпой 25–30 уровнями и бьют глазики 22 и 20 уровня… Очень много ботов бегают паровозиками друг за другом даже не в пати…
бегут исключительно к ближайшему… милишники постоянно бегут к мобу, который уже труп… В городах они чётко бегут по траекториям…
прям одинаково бегают и прям под линейку, что очень палит их как неживых»; «открой катакомбы, обнови неделю… после перезапуска
сервака каты опять были закрыты и духи в городах»; «какое приемлемое количество крафтеров и спойлеров… если отключить всем спойл
и свип и оставить его только гномам? Мне нужна такая настройка. И мне надо так распределять генерацию ботов в правильном
соотношении как через roster, так и через dynamic».

Разбор (debug.log 24.12 16:00–17:53, java0–java19.log, код):
- **Пати на слабых мобах.** Пачка Aelanna (31) — семеро 26–31 — стояла в зонах #207 Hungry Eye и #280 Ol Mahum Raider (27), моб живёт
  около 6 с. Причина — правило, а не сбой: `AiHunt.workLevel` у лидера = уровень старшего минус отставание шмота ХУДШЕГО участника
  (`partyLag`), до −6 (`WORK_BELOW_MAX`), окно зоны начинается ещё на 2 ниже (`zoneFloor` = старший −8); бонуса за размер пати нет.
  Сами боты это видят: `GROUP … вышел из группы: невыгодно (в пати 333.2%/ч, соло 780.4%/ч)` через 74 минуты.
- **Паровозики.** Новую цель автоплею даёт ядро — ближайший моб (`AutoPlayTaskManager`, `LongRange` 1400), один на всех, кто рядом;
  «уважительная охота» ядра смотрит `getTarget()` моба, а у моба ближнего боя он пуст. На дорогах — пять постоянных полос по 130
  (ADR-0046): та же ломаная со сдвигом, без пауз.
- **Семь Печатей.** `java11.log` 20.12 16:56 — кнопка открыла запись («Next period change set to Mon Dec 28»); после перезапуска
  21.12 ядро пересчитало конец периода на ближайший понедельник («…set to Mon Dec 21 18:00»), в 18:00 — итоги, в 18:15 — «Проверка
  печатей» (проповедники в городах, каты закрыты). Это календарь ядра (`SevenSigns.setCalendarForNextPeriodChange`), запись в базу
  шла верно. 24.12 запись открыта агентом по слову владельца (`POST /api/ai/signs/open` → Competition, цикл 6).
- **Статистика классов живых серверов.** Опубликованной переписи Interlude не найдено (поиск на русском и английском; архив
  официального форума — только просьбы игроков). Единственная выборка — топ-40 одного сервера x3 (27 онлайн): гномов 11 из 40 —
  топы, а не население. **Не проверено источником:** доли по ролям ниже — оценка агента, принятая владельцем как значения по
  умолчанию. Опора для гномов — расчёт спеки `docs\craft_spec_2026-12-19.md` (раздел «Вариант 2»): при паритете рейтов ~8 % гномов,
  если вещь переходит 4 хозяевам, ~33 % — если не переходит. До правки `roster` / `dynamic` давали каждому из 31 класса поровну
  (гномов 6,5 %).
- Попутно замечено, не исправлялось: `GROUP Aelanna | Nimlia (Elven wizard 25) вступил в группу` раз в минуту час подряд
  (16:12–16:44) — петля входа в пати; задача ниже.

Квиз 24.12, первый раунд (ответы владельца):
1. Пати и мобы — «По силе пачки»: уровень мобов = средний уровень пати + бонус за размер (3–4 бойца +2, 5–6 +3, 7–9 +4); отставание
   шмота — среднее по пати, а не худшего; ниже уровня старшего −3 пати не идёт; с лекарем и от 5 бойцов — катакомбы, когда открыты.
2. Выбор моба — «Как человек, только продумай, чтобы не грузило систему сильно сотни ботов и их вычисления „свободной цели“. Плюс
   некоторые могут помогать по ассисту, некоторые могут принципиально наплевательски дальше бить даже того, на кого напали (самые
   наглые, если из чужой группы или вне группы). Ну и в целом я смотрю, что у них прям очень маленькая дистанция таргета сейчас и
   поиска монстра. Я бы раза в 3–4 увеличил от текущей».
3. Ходьба — все три пункта: разброс на дорогах; паузы и «тыканье» в городах; разный темп в поле.
4. Семь Печатей — «И выключатель, и кнопка»: ключ «запись открыта всегда» и кнопка «Следующий период» (при включённом выключателе
   кнопка недоступна).

Квиз 24.12, второй раунд (ответы владельца):
5. Спойл только гномам — «На ботов и на живого игрока»; по умолчанию — «только гномы».
6. Доля гномов — 15 % (Bounty Hunter 10, Warsmith 5).
7. Остальные классы — «По ролям как на живом сервере + пусть помогают гномам спойлить, это в их же интересах».

Слова владельца 24.12, второе сообщение (после первого раунда правок): «Да, наглые могут и к игрока мобам лезть. И игрока сейчас редко
атакуют, особенно в масс-файтах это заметно, даже если он в клане, то вары игрока редко бьют. Это тоже дополни»; о выборе моба —
«тут надо поменять. Другие могут на него побежать рандомно тоже, но чаще предпочитают этого не делать и свободного искать, либо
наглеют и валят этого одинокого выскочку»; «Ближник в группе может бежать, если дальник бьёт. Прикинь ситуацию: маг в пати с
ближником бьёт монстра, и тут у него не хватает маны или его убили — что делать воину? Плюс моб может быть плотный и тяжело
убиваемый, помощь не помешает. Просто плохо именно то, что они как-то паровозиком бегают и бьют одну цель вместе всегда на охоте,
хотя пара человек может агрить и бить одного моба, а пара человек другого (ну, кроме хила, разумеется)»; «И добавь уровни монстров,
чтобы над их именами отображались, и рейд-боссов, а то сейчас этой инфы нету. И инфы про дроп и спойл с моба тоже нету, увы.
Неудобно, надо показывать»; «Как всё сделаешь — общим PRом в дев».

Квиз 24.12, третий раунд (ответы владельца):
8. «Наглеют и валят выскочку» — «Нападает на самого одиночку»: наглый бот иногда бьёт не моба, а того, кто его занял: только
   одиночку вне пати и не сильнее себя, вне мирной зоны, с 12 уровня. Флаг, карма, стража — как в игре. Против живого игрока — так
   же. В остальных случаях наглый просто бьёт того же моба.
9. Пати ботов и мобы — «Парами: ближник + дальник»: бойцы делятся на пары (танк или ближник с магом или лучником), у каждой пары
   свой моб рядом с лидером; закончили — помогают соседней паре, если её моб жив и тяжёлый, иначе берут нового. Лекарь и баффер — с
   лидером, лечат всех. В катакомбах, на рейд-боссе и когда пати давят мобы — все в одну цель, как сейчас. Делятся от 4 бойцов.
10. Над именем монстра — «Уровень и значки»: «Lv 25 [A]» — агрессивный, «[G]» — зовёт своих; выключатели на странице настроек.
    Дроп и спойл — отдельное окно по Shift+клику по мобу (список с шансами по рейтам сервера, кнопки Show Drop / Show Spoil; на
    английском).
11. Живой игрок как враг (война кланов, массовая драка, спор за место, осада) — «Как любой бот-враг»: никаких поблажек, тот же
    порядок целей и те же пороги атаки; найти и убрать всё, из-за чего игрока выбирают реже; остаётся только старое правило о ПК
    «белого» без причины.

Сделано 24.12 (ARCHITECTURE 18zzzu; не закоммичено, шагом 09 не собрано, в игре не проверено):
- [~] **Сила пати** (`AiHunt.partyWork`, `partyZoneFloor`, `aimLevel`): средний уровень + бонус размера (3–4: +2, 5–6: +3, 7+: +4) −
  среднее отставание шмота, не ниже «старший −3», зона — не ниже «старший −5». Пати прогона (26–31, семеро): рабочий уровень 32.
- [~] **Выбор моба** (`AiHuntPick`, `AiHunt.findTarget / ownPick / followPick`; ключи `HumanTargets`, `HuntSearchRange`): бот вне пати
  берёт свободного моба, заявки «бегу к мобу» 25 с; ближайший занят — сразу ищет до `HuntSearchRange` и берёт одного из трёх лучших
  (60 / 25 / 15 %); «наглые» (~13 %) берут чужого моба бота, «общительные» (~треть) помогают своим; ближник не бежит к мобу с HP
  ниже 40 % дальше 300. Строки debug.log — `COMBAT … PICK: …`.
- [~] **Ходьба** (`AiWalkStyle`, `AiMove`; ключ `HumanWalk`): своя линия до ±340 волной, свой срез углов; город — остановки 1–4 с,
  перебежки, подход к NPC со своей стороны; поле — остановки 1–3 с у 65 % ботов. Строки MOVE: `stands for`, `own line`, `a short
  dash`, `the own side of the goal`.
- [~] **Семь Печатей** (`AiSigns.keepOpen / nextPeriod / change`, `AiConsoleSigns.next`): ключ `SignsAlwaysOpen` и кнопка «Следующий
  период» (`POST /api/ai/signs/next`); один меняющий за раз, за минуту до смены по календарю модуль период не трогает.
- [~] **Spoil только гномам** (`AiSpoilRule`; ключ `SpoilDwarvesOnly`, по умолчанию включён): боты и живые игроки; вход, уровень,
  профессия, обход онлайна раз в 45 с; `AiBrain.wishZones` и `AiFarm` спрашивают `AiSpoilRule.canSpoil`.
- [~] **Доли классов** (`AiClassMix`; десять ключей `Mix…`): `roster` и `dynamic` — по нехватке против долей, `//aibot mix`.
- [~] Страница настроек: кнопки «Открыть запись» и «Следующий период», блок «Доли классов новых ботов», 15 ключей; справочник
  `docs/GUIDE.md` (раздел 4.8, ключи, команды); `kb\class_guides.json` — строка о спойле у всех классов исправлена.
- Проверки первого раунда 24.12 (игровой сервер работал — **лёгкий режим**: 15 изменённых файлов модуля собраны одним потоком против `server\libs`,
  харнессы запущены на этих классах, не штатными `run.ps1`): HUNT PICK TEST ALL OK (87), WALK STYLE TEST ALL OK (77), WALK TEST ALL OK
  (124), CLASS MIX TEST ALL OK (112), SPOIL RULE TEST ALL OK (29), DYNAMIC TEST ALL OK (95), HUNT ZONE TEST ALL OK (90), PressTest ALL
  OK, 68, ConsoleTest ALL OK, 633, FARM TEST ALL OK (120), CompanionTest ALL OK, 761; под Node — SETTINGS CHECK ALL OK (130), CRYSTALS
  CHECK ALL OK (45); GUIDE CHECK и DEV DOCS CHECK зелёные. Ревью инвариантов по диффу — блокеров нет, шесть находок исправлены
  (ADR-0108, «Проверка»).

Сделано 24.12, второй раунд (квиз 24.12, третий; ARCHITECTURE 18zzzu; шагом 09 не собрано, в игре не проверено):
- [~] **Занятый моб** (`AiHuntPick.access / drawn`, `AiHunt.heldBy / livingSide`): моб живого игрока и его стороны — `Held.PLAYER`,
  берёт только «наглый»; к четверти чужих мобов ботов обычного бота «тянет» как к свободным, остальные — только когда свободных нет.
- [~] **Удар по одиночке** (`AiHunt.strikesUpstart` → `AiHuntPick.strikes` → `AiRival.upstart`): наглый в 15 % случаев бьёт не
  моба, а одиночку, который его держит (вне пати, не выше уровнем, с 12 уровня, вне мирной зоны; бот или живой игрок). Строка
  debug.log — `UPSTART …`.
- [~] **Пати парами** (`AiPartyPairs`, `AiHunt.pairTick / pairMob`; ключ `PartyPairs`): от 4 бойцов рядом с лидером — пары
  «ближник + дальник», у каждой свой моб в 900 от лидера; свободная пара помогает с «плотным» (15 с боя и больше 30 % HP);
  лекарь и баффер с лидером; подземелье Семи Печатей, рейд, живой игрок в пати, «прижали» — все в одну цель. Строки
  `COMBAT PAIRS: …`.
- [~] **Уровень и значки над именем** (`AiMobInfo`; ключи `ShowMobLevel`, `ShowMobAggro`): «Lv 25 [A][G]» у монстров и
  рейд-боссов — штатные поля ядра `NpcConfig`, включаются со страницы без перезапуска.
- [~] **Окно дропа и спойла** (ключ `MobDropInfo`; оверлей `scripts\handlers\bypass\npc\NpcViewMod.java`, `html\mods\NpcView\`,
  `html\admin\npcinfo.htm`): Shift+клик по монстру — окно с кнопками Show Drop / Show Spoil; у ГМа — кнопки Drop и Spoil в
  окне ГМа. Вёрстка переписана по разделу 4б (сток — таблицы трёх уровней с пустыми ячейками). Ставит шаг 10.
- [~] **Вар и живой игрок** (`AiClanWar.choose`, `AiConflict.warDeath`, `AiClanRecruit.answerWarDeath`): первым бьют варовца,
  который уже дерётся с нашими (без перевеса и паузы, поверх перемирия); смерть от варовца — уход с места на час без
  перемирия; клан зовётся на убийцу по вару (раз в 15 минут на пару). Правила общие — изменились и вары ботов между собой.
- [~] `AiCombat.peel` не уводит бойца на моба другой пары; `AiClanWar.scan` не возвращает в драку бегущего бота.
- [~] Исправлено из первого раунда: порядок путей в `AiConsole.PATHS` (его сверяет по тексту `agent_test` — после добавления
  `SIGNS_NEXT_PATH` харнесс падал на 1 из 148).
- [~] **Ревью инвариантов второго раунда (25.12): блокеров нет, восемь замечаний — исправлены все.** (1) Кнопка Spoil окна
  ГМа на NPC без спойла бросала исключение стока — теперь пустой список (`NpcViewMod.sendEmptyDropList`); (2) клан звался и
  на убийцу по одностороннему вару — теперь только взаимный (`AiClanCore.warFoes` в `AiClanRecruit.onMemberKilled`);
  (3) участник пары, ждущей нового моба, мог уйти на моба чужой пары — сторожа `AiHunt.otherPair` в `AiBot.findThreat` и
  `AiHunt.unshared`; (4) лидер пар мог взять себе моба, до которого пара не дошла (`_pickIgnore` в его поиске);
  (5) дуэль, ивент и Олимпиада считались «дракой по вару» (`AiClanWar.fightOn`); (6) фраза ADR об окне ГМа;
  (7) `AiRival._lastDispute` — `volatile`; (8) пробел в строке журнала выбора. В харнессы добавлены сторожа и порчи на (1)–(5).
- Проверки второго раунда 24–25.12, числа — после правок ревью (**лёгкий режим**, сервер работал: 27 изменённых и новых файлов модуля и семья `AiCrystal*`
  собраны одним потоком против `server\libs`, харнессы — на этих классах, не штатными `run.ps1`): HUNT PICK TEST ALL OK (125),
  PARTY PAIRS TEST ALL OK (74), WAR TEST ALL OK (59), ConflictTest ALL OK, 45, PressTest ALL OK, 68, HUNT ZONE TEST ALL OK (90),
  FARM TEST ALL OK (120), WALK TEST ALL OK (124), CompanionTest ALL OK, 761, ConsoleTest ALL OK, 669, DYNAMIC TEST ALL OK (95),
  CLASS MIX TEST ALL OK (112), SPOIL RULE TEST ALL OK (29), FeudTest ALL OK, 119, RUN 1220 TEST ALL OK (315), HUNT FIXES TEST
  ALL OK (296), FIT TEST ALL OK (103), SIGNS CREW TEST ALL OK (83), CLAN ACADEMY TEST ALL OK (146), CLAN NEEDS TEST ALL OK
  (171), CRYSTAL TEST ALL OK (223), GROUP CLAN TEST ALL OK (101), KARMA BUFFS TEST ALL OK (66), AGENT TEST ALL OK, 148, HANDS
  TEST ALL OK, 506, QUEST LAB TEST ALL OK (2417), QUEST LOG TEST ALL OK (82), GOAL ROADS PLAN TEST ALL OK (67); оверлей
  `NpcViewMod` собран против `server\libs`, NPC VIEW TEST ALL OK (269) — второй шаг харнесса, первый («все обработчики как
  сервер») не запускался; `python tools\html_layout_test\check_layout.py` — 0 проблем; под Node — SETTINGS CHECK ALL OK (134).

Открыто:
- [ ] **Штатные гейты при остановленном сервере**: полная сборка модуля и `run.ps1` всех харнессов, читающих изменённые файлы
  (`hunt_pick`, `walk_style`, `class_mix`, `hunt_zone`, `press`, `walk`, `dynamic`, `console`, `farm`, `companion`, `feud`, `fit`,
  `hunt_fixes`, `run1220`, `signs`, `signs_crew`, `wiring`, `move_stuck`, `walls`, `hotspot`, `goal_roads_load / plan / pierce`,
  `closed_place`, `sweep`, `recipe_fate`, `money_order`, `outfit`, `reach`, `clan_trial`, `cursed_aura`, `director`, `gm_shop`,
  `group_clan`, `hands`, `karma_buffs`, `powers`, `puppet`, `quest_lab`, `raid_orders`, `run_fixes`, `traders`, `voice`, `agent`,
  `clan_needs`, `cloud`, `economy`, `llm_lane`, `perf`, `tutor`, `party_prof`, `quest_work`, `add_cmd`, `pvp_karma`, `crystal`,
  `RulesKeepTest`), затем шаг 09.
- [ ] **Замер нагрузки** профилем на живом сервере (ADR-0054) после сборки: выбор цели ищет до 4 500 и проверяет путь до трёх удач.
- [x] **Вопрос владельцу:** «наглые» боты и моб живого игрока — ответ владельца 24.12: «Да, наглые могут и к игрока мобам
  лезть» — сделано во втором раунде (`Held.PLAYER`).
- [ ] **Вопрос владельцу (второй раунд):** оставлено как было — (а) `AiClanRecruit.press`: живой игрок как жертва давления
  клана весит на 0,3 меньше бота; (б) `AiClanWar.raceEnmity`: вражда народов не объявляет вар клану с живым лидером;
  (в) `AiRival.onSteal`: после 10 минут спора без смертей перемирие подписывается и с варовцем; (г) помощник по поручению
  клана с личным перемирием сразу бросает поручение (`AiClanDuty.tick`). Убрать и это («никаких поблажек»)?
- [ ] **Числа второго раунда — допущения агента**: «тянет» к четверти чужих мобов, удар по одиночке 15 %, пара в 1 500 от
  лидера, новый моб в 900, «плотный» — 15 с и больше 30 % HP. Поправить по игре.
- [ ] Вылазки варовцев на рейд живого игрока (`AiRaid`) — проверить в игре, ходят ли; отдельно не менялись.
- [ ] `tools\npc_view_test\run.ps1` целиком (первый шаг — все обработчики датапака «как сервер») — при остановленном сервере.
- [ ] **Катакомбы для охотничьей пати** (квиз 24.12, п. 1: «с лекарем и от 5 бойцов — катакомбы, когда открыты») — не сделано: сама
  пати туда не идёт (`AiSigns.tick` — только в мирной зоне города, лидер пати проходит жребий 1 из 3, `AiSignsParty.order` ждёт всех у
  гида, `AiSignsCrew` берёт одиночек). Нужен путь: лидер пати от 5 с лекарем ведёт всех в город гида и зовёт `AiSignsParty.order`.
- [ ] **Гном-спойлер в пати и гильдия гномов** (квиз 24.12, п. 7: «пусть помогают гномам спойлить»; спека 19.12, П7) — сейчас только
  «просьба» на Рынке (`AiFarmAsk`).
- [ ] `AiCraftChain.source(itemId, level)` называет зоны спойла, не зная, умеет ли бот спойлить (зовут `AiCraft`, `AiFarm`).
- [ ] Ближайший свободный моб берётся первым (розетка), жребий — когда ближайший занят: если на пустой поляне боты всё ещё выглядят
  одинаково — добавить жребий и туда (нужен замер).
- [ ] Долг: `AiHunt.java` 4 809 строк, `AiMove.java` 3 107 (лимит около 800) — делить на семьи с фасадом; `AiConsole.java` 797,
  `AiRival.java` 781.
- [ ] Петля входа в пати: `GROUP Aelanna | Nimlia … вступил в группу` раз в минуту 16:12–16:44 24.12 — разобрать.
- [x] Номера: работа начиналась как ADR-0106; 0106 и 0107 заняли ветки `feature/launcher` и `fix/bot-weapon-coupons`, 0110 и
  0111 — `feature/rating-inventory` и `fix/cursed-hunters-no-feud`; эта работа — **ADR-0108** (24.12). Раздел архитектуры —
  **18zzzu** (25.12): 18zzzr и 18zzzt заняла ветка `feature/party-composition`, 18zzzs — `fix/armor-before-d-craft`, обе ушли
  в `origin` раньше этой.
- [ ] **Пересечение с веткой `feature/party-composition`** (второй участник; ADR-0109, 0114, 0116 — популярные места охоты,
  состав пати на спотах, «жирные» мобы бойцам; в `dev` на 25.12 не влита): обе работы правят `AiHunt`, `AiBot`,
  `AiBotManager`, `AiMove`, `FarmTest`, `HuntZoneTest`. Конфликт решает тот, чей PR вливается позже; после слияния обеих —
  прогнать `hunt_zone_test`, `farm_test`, `hunt_pick_test`, `party_pairs_test`, `press_test` и сверить по смыслу: зону и
  уровень мобов пати считает `AiHunt.partyWork` (эта работа), состав и место — их правила.

## Страница «Рейтинг» (24.12, ADR-0105, ARCHITECTURE 18zzzq, ветка `feature/bots-sort-by-level`)

Просьба пользователя участника 24.12; его ответы — таблица в ADR-0105.

- [x] Топы по уровню, PvP, PK, адене и кланы, сортировка, фильтры, вкладка «Статистика», запись истории за день — на живом сервере, по
  странице и логам (24.12: 774 персонажа, 71 клан, ошибок нет).
- [x] Список ботов на карте — по уровню или по имени.
- [~] «Недоделанные» боты (не в игре, 1 уровень, без адены) не идут в рейтинг — написано после сборки, на сервере не проверено.
- [~] Графики истории: линии видны со второго дня; на живом сервере есть одна запись.
- [ ] Живой игрок (не ГМ) в топе — выделение голубым не видели: таких персонажей в этом мире нет.
- [ ] Вопросы владельцу (ADR-0105): место `rank_history.jsonl` в копии мира; порядок списка ботов по умолчанию.
- Проверка без игры: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\rank_test\run.ps1` (24.12: RANK TEST ALL OK (408)).
- Замечено: `tools\map_api_test\run.ps1` берёт JDK только из `tools\jdk-27+35`; при другой сборке JDK 27 (`jdk-27.0.1.1+4`) не запускается.

## Купоны на оружие (24.12, ADR-0107, ARCHITECTURE 18n, ветка `fix/bot-weapon-coupons`)

- [~] Нужный купон — в сумке, сданные возвращаются со склада, в городе всегда целое запасное, тратится начатое; вне города —
  поход, только когда в последнем меньше 20 минут; теневое снимается в городе; «сначала броня» — по рейту опыта (6 / 12 / 24 часа).
  Собрано компиляцией, на сервере нет.
- [ ] Сверить debug.log через 1–2 часа после сборки с 24.12: 336 из 595 ботов с профессией ходили без грейда; опыт в час на охоте — около 1,23 млн.
- [ ] Другие потери времени на x25, решений нет: дорога и город (29 % времени — мирные зоны), бои за место охоты, квесты, которые боты
  берут и не завершают (Adept of Taste, Curse of the Underground Fortress).
- Проверка без игры: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\coupon_test\run.ps1` (24.12: COUPON TEST ALL OK (155)).
## Охотники за проклятым мечом (25.12, ADR-0111, ARCHITECTURE 18zz, ветка `fix/cursed-hunters-no-feud`)

- [~] Смерть охотника от другого охотника — не вражда, не месть клана, не уход с места. На сервере нет.
- [~] Перемирие между охотниками и общая атака от 15 человек; уменьшать число охотников пользователь отказался (25.12). На сервере нет.
- [ ] `AiCursed.java` — 1 093 строки при лимите около 800: вынести охотников (`truce`, сбор, `hunterTick`) в свой файл.
- [ ] Фон боёв за место — около 40 смертей за 10 минут; боты сходятся на квестах «Adept of Taste» и «Aiding the Floran Village».
- Проверка без игры: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\cursed_hunt_test\run.ps1` (25.12: CURSED HUNT TEST ALL OK (49)).
## Рейтинг: инвентарь и склад клана (24.12, ADR-0110, ARCHITECTURE 18zzzq, ветка `feature/rating-inventory`)

- [x] Последняя колонка рейтинга открывает окно: надетое, сумка, склад; у клана — склад во вкладках «Шмот» и «Остальное». 25.12
  проверено на живом сервере: 772 персонажа в игре, 71 склад клана, ошибок нет (RANK TEST ALL OK (413)).
- [~] Вещи персонажа не в игре (чтение из базы) — на живом сервере не видели: все боты были в мире.
- Проверенные API: `ItemContainer#getItems()` — entity/itemcontainer/ItemContainer.java; `Item#getEnchantLevel() / getCount() / isShadowItem() /
  getMana() / isEquipped()` — entity/item/instance/Item.java; `ItemTemplate#getName() / getIcon() / getCrystalType() / getBodyPart() / getItemType() /
  getDefaultAction() / isQuestItem()` — entity/item/ItemTemplate.java; `ItemData#getTemplate(int)`; `ClanTable#getClanByName(String)`;
  `World.getPlayer(int)`.
## Популярные места охоты (24.12, ADR-0109, ARCHITECTURE 18zzzr, ветка `fix/popular-hunting-places`)

Просьба пользователя участника 24.12; ответы квиза — таблица в ADR-0109.

- [~] 25 популярных мест: 23 по 25–30 ботов, Orc Barracks и Partisan's Hideaway по 50–60; общий запрет зоны — только после неудачной ходьбы; точка горной дороги — `AiMove.passes`.
  25.12 — час на сервере (21 место), цифры в ADR-0109: места заполнились, у пришедших опыта больше.
- [~] 25.12: Cruma Tower — физы по 6–9, Sea of Spores — до двух магов с заливкой; занятый профессией бот не зовёт и не вступает в группы. В игре не проверено, как и Field of
  Silence, Plains of the Lizardmen, Alligator Island, Maille.
- [~] 25.12: числа мест следуют за числом ботов сервера (`bots` в `popular_places.json`). В игре не проверено — нужен сервер на 100 или 1 700 ботов.
- Решение: 25.12 — Bee Hive остаётся 25–30 ботов, несмотря на смерти (слово пользователя участника).
- [ ] В игре: второй час замера с этими местами; рост смертей вне мест — причина не найдена.
- [ ] Вопросы владельцу (ADR-0109): сужение общего запрета; список мест — для всех копий или только для этого сервера; группы для ботов 35–39, занятых профессией.
- Проверенные API: `Party#getLeader()`, `Party#getMemberCount()` — уже в модуле (`AiBot.java`); новых вызовов ядра нет.
- [~] 25.12: места с мобами х2 (`kb\fat_zones.json`) — физы и группы 3–6, до трёх одинаковых физов; ручной `priority` места. Ответы квиза — ADR-0109.
- [ ] В игре: собираются ли группы в Orc Barracks и Partisan's Hideaway, выживают ли без хила; раз в час — разбор мест с пользователем («Корректировка спотов»).
- Решение: 25.12 — приоритет места задаёт человек в `kb\popular_places.json` — логика не знает, какие места игроки привыкли видеть людными.
- Решение: 24.12 — популярные места тянут ботов числом мест, а не ослаблением штрафа за дорогу всем — иначе сдвинется расселение мира.

## Состав пати на спотах (25.12, ADR-0114, ARCHITECTURE 18zzzt, ветка `feature/party-composition`)

Просьба пользователя участника 25.12; его слова и таблица — ADR-0114. Итог ветки — PR в `dev` после прогона в игре.

- [~] Маги качаются с заливкой, физы — с хилом; свои дела до пати; ШЕ одна не качается; Empower по дороге. Проверено без игры.
- [~] `data\aibots\party_stats.jsonl` и `tools\party_mix_test\report.py` — данные о составах при равных условиях.
- [ ] Прогон в игре (3–5 часов), затем `report.py --log …`: 2+ мага без заливки < 20 % (было 69), маги с физами < 10 % (было 52), выходы за 2 минуты < 20 %
  (было 70), ШЕ одна — 0 кроме квеста профессии; строка `PERF` — не вырос ли расход (сводка сумки раз в минуту у ищущих пати).
- [ ] После прогона — PR в `dev`; ветка стоит на `fix/popular-hunting-places` (ADR-0109).
- [ ] Следующая работа: поправки по данным (от 8 отрезков, 5 ботов, 3 часов; не больше ±30 %; против правил пользователя — только сообщить).
- [~] При слиянии с купонами (ADR-0107): «оружие кончается» в `AiGroup.affairs` — есть в локальной сборке; в ветке задачи — нет, пока купоны не в `dev`.
- [ ] Вопросы владельцу (ADR-0114): две одинаковые профессии в пати с 20 уровня; `party_stats.jsonl` — производное.
- Проверенные API: `Creature#getSkillLevel(int)` — gameserver/entity/actor/Creature.java; `Player#getClanId()`, `Player#isSitting()` —
  gameserver/entity/actor/Player.java; `EffectList#getBuffCount()`, `RatesConfig.RATE_XP` — уже в модуле.
- Решение: 25.12 — составы ограничивает терпение, а не запрет: пользователь просил правила «в среднем», с исключениями.
- Решение: 25.12 — опыт пачек считает код и пишет в файл, поведение по нему не меняется, пока нет прогона: иначе поправка пойдёт по шуму.

## Броня, пока крафтится D (25.12, ADR-0113, ARCHITECTURE 18zzzb)

- [~] До 45 уровня цель крафта D не закрывает для покупки слот брони, где пусто или No grade.
- [ ] Сверить с 25.12: в стартовой рубашке или тунике 282 из 771 бота 22–44 уровня, из них 208 с аденой от 100 тыс.

## Общая ветка с `dev` (25.12, ADR-0125, ветка `feature/joined-with-dev`)

`dev` с PR #69 (ADR-0108) и PR #70 (ADR-0117) влит в ветку участника со всеми его работами (ADR-0107 – ADR-0124); один PR в `dev`.

**Решения пользователя участника 25.12** (квиз по стыкам):
- уязвимый саппорт в пати — правило ADR-0117 (кайтит); вне пати — ADR-0124 (бьёт рукой, если нечем кастовать);
- свитки воскрешения — после первого сета мага («с сетом быстрее соберёт адену на свитки»);
- предел зоны пати в популярных и жирных местах — «−8», как планировалось в работах участника; в остальных зонах — ADR-0108;
- заявки на моба и Spoil только гномам — как в ADR-0108;
- пары для отряда на квест второй профессии выключены.

**Сделано:** [~] слияние, перенумерация (ADR-0124, раздел 18zzzw), компиляция, харнессы (ADR-0125, «Проверка»).

**Открыто:**
- [ ] Шаг 09 и 3–5 часов игры на общей ветке; затем PR в `dev`, прежние PR участника закрыть со ссылкой.
- [ ] `luxury_test` 1 из 160 красный и на `dev` без этой ветки («a craft first, 500000 above the price of the weapon») — сказать владельцу.
- [ ] Восемь `run.ps1` зовут `tools\jdk-27+35\bin` по имени (`walk_test`, `edge_test`, `frail_test`, `console_test`, `companion_test`,
  `dynamic_test`, `farm_test`, `hunt_fixes_test`): на машине с другим именем папки JDK не стартуют. Нужен поиск `tools\jdk-27*`, как у остальных.
- [ ] **Пати на мобах x2–x4 — новая схема (слово пользователя участника 25.12, не начато; отдельная задача после PR):**
  мобы x1 — соло (маги, лучники) и мини-группы до 3–4; x2 и выше — только группы: бойцы ближнего боя без лука, от 4 бойцов и 2 лекарей;
  лучник — не больше одного на четырёх бойцов; маги крайне нежелательны; танки приветствуются всегда; саппортов больше (лекари, заливка,
  Warcryer, Overlord, Bladedancer, Swordsinger, Warlock с кошкой). Уровень мобов — по силе пачки (хорошо одетая малая — до +3–4, слабо
  одетая большая — свой уровень или −1–2). Группа стоит на месте кучного респауна (комната, загон по 4–8 мобов) и ждёт респаун 5–10 с, а не
  бежит за одним мобом — нужно научиться находить такие места по точкам спавна. На поверхности: маг ищет заливку (сначала Shillien Elder,
  потом Elven Elder), спойлер-одиночка — тоже; крафтер и танк ищут группу; суммонеры — по ситуации. Размеры по местам пользователь даёт
  сам: Cruma Tower, Lair of Antharas, Giants Cave — стараться 9. Катакомбы — не водить, пока охотничья пати в катакомбах не сделана.
- [ ] `learned_routes.json`, `route_problems.json`, `quest_log.json` писать через временный файл с заменой: 25.12 ПК выключился на записи —
  все три файла остались из нулей (выученные дороги потеряны, журнал квестов отложен как `.bad`). В общий PR не идёт.

**Прогон общей ветки 25.12, первый час (16:43–17:47; сборка `204a527`, 772 бота; по логам, 13 файлов debug без дыр).**
Подход к ответу — 100 вместо 300 (слово пользователя участника 25.12 после первого запуска: «300 много, надо 100»; коммит `204a527`).
- Работает: торг о бафах вплотную (11 сделок из 11 — 10–100 после первой реплики; сделок 1 477, DONE 1 178, FAILED 295: разошлись 130,
  напали мобы 76, не дошёл 35, продавец занят 33, не сторговались 11); подход на угрозу 600 (223: дошли 190, бросили 33); уязвимые лекари
  одни — `PANIC` 181, `RELOG` 84; отряды на квест второй профессии — 14 зовов, 13 отрядов по 4; первый сет магов — 5 магов купили,
  7 раз сет собран; `PAIRS:` 488; `FAT FIRST` 271; больного мира и дедлоков нет; SEVERE и исключений модуля нет.
- Цифры: смертей 1 367 (лекари 149, 10,9 % при доле 12 %); вступлений в пати 429, выходов 318 (расходники 139 из 295, «лидер долго не
  возвращается» 42, «долго догоняю» 30, «нет дороги» 21, «3 смерти за час» 18, «10 мин без опыта» 15, «маги без заливки» 13), распадов
  105; `NO PATH` 4 680, `NO WAY` 281; `TROUBLE` — квесты 216, 213, 365, 212; стояли ≥ 5 мин 212 ботов.
  `ECONOMY` 17:43: D 20–39 — 71 бот, оружие 87 %, сет 37 %; C 40–51 — 665 ботов, оружие 1 %, сет 0 %; B 52–60 — 35 ботов, 0 %;
  нужны Varnish (467 ботов), Gemstone C (433), Iron Ore (399), Crystal C (374), Animal Bone (337).
- Проблемы первого часа (разбор — второй срез, ниже по мере готовности):
  - [ ] подход на 100 в болтовне и торге о месте в пати: строк `APPROACH … up to 100` за час 0 (и `up to 300` до пересборки — 0);
  - [ ] остановка монстров умением у уязвимого лекаря (`support alone: <умение> on <моб>`): 0 строк при 181 `PANIC`;
  - [ ] `Out of range value for column 'curMp'` при автосохранении: 11 раз у 7 ботов (Borgra, Galaeth, Saesha, Halrik, Sterik, Urdnyr,
    Henton), 17:14–17:34; кадров модуля в стектрейсе нет;
  - [ ] боты стоят у жреца Фестиваля Тьмы (26 ботов, до 37 мин) и у гида Семи Печатей «собирается пачка» (44 бота, до 16 мин);
  - [ ] Fenril (лекарь) — 13 смертей в одном месте (Zaken's Seer, Pit Archer, Fiend Archer; x 45–48 тыс., y 209–215 тыс.), возвращается;
  - [ ] Devotion продан торговцу за полцены (Jarena, Margar, Quavax; Margar в том же часу покупал сет);
  - [ ] `RELOG` лекарей: 49 из 84 в одном подземелье (x −53 000…−70 000, y ≈ 18x xxx, z ≈ −4 800);
  - [ ] один моб за 5 минут выбран 14 ботами (Leto Lizardman Warrior, 17:20–17:25) — одновременность не доказана.
- Не оценено по логам: остаётся ли пати в популярных и жирных местах (выбор зоны строкой не пишется); кайт лекаря в пати; лекарь вне
  пати бьёт рукой.

**Тот же прогон, второй срез (16:44–18:50, два часа; файлы debug 0–24 без дыр).** Первый час → второй час (17:47–18:46):
смерти 1 381 → 1 565 (от игроков 479 → 421); вступления / выходы / распады пати 330 / 297 / 102 → 313 / 366 / 111; `PANIC` / `RELOG`
181 / 82 → 215 / 91; зовы / отряды на квест 14 / 13 → 26 / 23; `FAT FIRST` 263 → 310; `PAIRS:` 432 → 1 290; `NO PATH` 4 648 → 4 783;
`NO WAY` 280 → 671; `TROUBLE` — 212, 213, 365, 216 → 219, 215, 220, 355, 218; стояли ≥ 5 мин 215 → 209 ботов. Сделки бафов по
получасам: 564 / 676 / 358 / 163 / 80 (16 мин). `ECONOMY` 18:43: C 40–51 — 653 бота, оружие 1 %, сет 0 %; B 52–60 — 52 бота, 0 %;
сделано с начала: крафт D 70, C 35; ГМ-шоп D 131, C 126; Luxury C 34; Рынок D 32, C 22.
- Смерти за два часа — 3 062 (от игроков и ботов 921, 30 %); 4 раза и больше умерли 372 бота из 730. Причины разборов (`COACH`): PACK
  1 286, GEAR 716, TOO_STRONG 389. Моб на 10+ уровней выше бота — 327 смертей.
- Проблемы, найденные вторым срезом (к первым восьми):
  - [ ] **MP уходит в минус** у 13 кастеров (до −4 957), начинается в залах Оракула (`-78900,111300,-4891`, `-80000,86500,-5147`): бот
    стоит («идёт к жрецу (Фестиваль Тьмы)»), MP падает 1,5–7 в секунду. Это и есть причина `curMp` при автосохранении (уже 20 записей,
    12 ботов). Что списывает ману — не установлено;
  - [ ] **квесты второй профессии с мобами на 15+ уровней выше**: Trial of the Seeker (Cave Maiden 59, Drake 57, Blood Queen 60 — боты
    39–44; 257 смертей на трёх мобах), Trial of the Scholar (Hellena 35 со свитой — 10 ботов, 45 смертей), Trial of the Pilgrim (лекари
    одни в Forgotten Temple — половина всех `PANIC` / `RELOG`). Отряд из 4 собирается и гибнет так же; `failure #N` растёт, решение
    («квест на профессию не откладываю») не меняется; `QUEST MATES: death 8 of 3 alone` без зова (Aldmar);
  - [ ] **поднятый на месте бот сразу бьёт того же моба и умирает снова** (Aldmar, Ulena — через 35–50 с);
  - [ ] **«идёт подобрать своё выпавшее»** возвращает бота туда, где его убили (Fenril: 12 смертей за 30 минут, Devil's Isle);
  - [ ] **драки за место**: 330 смертей из 921 «от игроков»; два очага — у Zaken (46 000, 206 000: 136 смертей) и 88 000, 82 000 (50);
  - [ ] **стоят у телепортистов** (Flauen 37 ботов, Clarissa 33, Trisha 23, Bella 23, Valentina 22; до 60 минут): строка
    `ZONE journey to …` повторяется раз в 30 с, телепорта нет; сторож города сработал 51 раз;
  - [ ] **пачка в катакомбы**: 128 записей, 65 ждали, 43 раза «no crew of 5 with a healer and a tank in 12 min»; ждут до 19 минут при пределе 12;
  - [ ] **выход из пати из-за зарядов**: 287 из 789 выходов (Soulshot C 105, BSpS C 55);
  - [ ] **Devotion**: 19 продаж торговцу у 12 ботов; Margar продал чулки и через 84 с купил такие же вдвое дороже; Jarena продала
    туник, поднятый с убитого Margar;
  - [ ] **болтовня ботов через модель не идёт вовсе** (0 строк разговора бот–бот за два часа) — подход на 100 в ней не проверен; в торге
    о бафах 21 сделка из 21 — не дальше 100;
  - [ ] дорога к NPC Sorint (`115311,76441 → 115271,76705`): `NO WAY` у 29 ботов; Draula — 205 одинаковых `NO PATH` к Ionlan;
  - [ ] `AiDebugLog: write failed … файл занят другим процессом` при ротации (18:46, 18:51) — вероятно, чтение логов при разборе.
- Остановка умением у лекарей (0): `AiFrail` берёт умение сна / паралича / стана с шансом от 50 %; `PANIC` — у Cleric и Shillien
  Oracle 35–37, есть ли у них такое умение — не проверено.

**Разбор причин и решения пользователя участника (25.12, вечер; квиз — отчёт по 11 пунктам, ответ «работай»).**
- Причины (логи + код): у Cave Maiden / Drake / Blood Queen боты — транзитом (90 %: телепорт Antharas' Lair → пешком 24 000 к квестам с
  мобами 30–36); агр в дороге — «мягкая цена» (моб +20 весит как +3, опасный участок ×8, нет обхода — «walks on»). Forgotten Temple —
  лекари-одиночки на Trial of the Pilgrim: на боте 2 моба — 40 смертей, 3 — 39, 4 — 32, 5+ — 37; паровоз собирают на бегу (136 из
  151 бежали). Hellena — клановый рейд (отдельная тема). У телепортистов: «шаг из толпы» уводит на 201–250 от NPC при пределе
  телепорта 200 (196 из 203 эпизодов; ни одного успешного телепорта дальше 200). Devotion: для мага он «без грейда», одиночная D
  вытесняет часть, продажа раньше покупки. Болтовня ботов: шаг — последний в тике `AiLife`, до него не доходит. После реса на месте
  ничего не проверяется; смерть «в дороге» — всегда `failure #1`. `AiPkDrop` смотрит только убийцу-игрока.
- Решения: (1) смертельный моб (+8 уровней и выше) — запрет, а не цена: «убери понижение веса моба»; нет обхода — другой маршрут, не
  напролом; лекари на квест — группой из клана («объяснять сокланам, что нужно 2–3 ДД под хил»); рейд-босс — не сейчас. (2) Залы
  Оракула и мана в минус — Славе, не трогаем. (3) После поднятия — проверка HP / MP / бафов / зарядов, память смертей, моб, убивший
  дважды, не берётся, разбор моделью — да. (4) Подбор выпавшего: сначала зачистить; звать сокланов только за готовой вещью («пушка,
  шмот — хоть 10 штук»), адена или одна шкурка — забить. (5) Драки за спот — позже. (6) К телепортисту шаг в сторону не делать вовсе:
  «подбежал в толпу — улетел». (7) Катакомбы, Разлом, Фестиваль — выключить локально ключами (по умолчанию — как у владельца).
  (8) Вступать в пати с запасом на час; можно занять у соклана на расходники и возвращать по мере фарма. (9) Devotion — да. (10)
  Болтовню ботов оставить как есть («чат живой»). (11) Root первым, Sleep из остановок убрать; маги урона Sleep не используют ни в
  PvE, ни в PvP (за полчаса 109 кастов Sleep бот по боту, 19 отказов ядра, повторы по одной цели); массовый сон и Trance саппортов — не трогать.
- [~] 25.12 (ADR-0126, ARCHITECTURE 18zzzx): решения 1, 3, 4, 6, 7, 8, 9, 11 сделаны семью работами и сведены в ветке: смертельный моб —
  стена; телепортист без шага из толпы; подбор по вердикту и созыв сокланов; после поднятия и память смертей (`AiAfterRes`,
  `AiDeathMemory`); ключи `SignsDungeons` / `Festival`; час расходников и заём; Devotion держится; уход саппорта Root → релог; Sleep у
  магов убран. Харнессы на сведённом дереве зелёные (числа — CHANGELOG 25.12). В игре не проверено.
- [ ] После прогона посчитать: смерти на бото-час против 3 062 за два часа; строки `BLOCKED`, `AFTER RES TOWN` (не слишком ли часто в
  город за бафами), `DEATH MEMORY`, `FRAIL` / `RELOG at`, стоящих у телепортистов (было 203 эпизода), займы (`в долг на расходники`).
- [ ] `flee_potion_test`: проверка «it was running and runs on» плавает и на коде до правок — найти причину (время шага движения).
- [ ] Замечено и не исправлено (вне решений 25.12): `AiTrip.marketBuyStep` (порог 200 при подходе 170 — та же петля, что у
  телепортистов); покупка до визита к складу (`AiGearDeal.pickBuys`); `AiHunt.loot` поднимает обычный дроп без оценки мобов; дорогу
  через клетку повторных смертей память не закрывает; полный прогон `perf_test` и `money_order_test` при остановленном сервере.
  Devotion; лекари и Root + Sleep магов; подбор выпавшего; расходники, заём и отряд лекаря. Затем — «после поднятия и память смертей».

**Срезы прогонов 25.12 после правок ADR-0126** (первые 26,5 минуты каждого прогона, 772 бота; числа за отрезок, не «в час»):

| | `204a527` (16:43) | `987f60b` (21:48) | `e2b392e` (22:41) |
|---|---|---|---|
| смерти от мобов | 333 | 269 | 276 |
| из них от мобов на 8+ уровней выше | 48 | 3 | 12 (часть — стража 80 уровня) |
| смерти от ботов и игроков | 236 | 259 | 307 |
| опыт всех ботов, млн | — | 928 | 981 |
| саппорт один: погиб за 5 минут после нападения | — | 19 из 29 | 10 из 34 |
| подняты и погибли за 5 минут | — | 41 из 99 | 34 из 82 |
| стояли 5+ минут, ботов | — | 16 | 34 |

За первые 20 минут: в пати 21 % → 43 % → 43 % времени; у телепортиста 5+ минут стояли 28 → 1 → 0. Root в прогоне `e2b392e` — 167 кастов, удержание видно не
меньше чем в 35. В журнале последнего прогона дыра около минуты (22:47: файл не переименовался), числа чуть занижены.
- [~] Собрано шагом 09 (25.12, 23:18), в игре не проверено: «не поднимать под ударом» (`RES WAITS`), прибытие по этажу, ADR-0127.
- [ ] Смерти ботов от ботов растут (вражда за место, помощь, вары) — пользователь участника отложил («пока пропустить»).
- [ ] Займы на расходники: просьбы есть, ни одной выдачи — у сокланов нет свободных денег.

**Квесты при входе и зал Cruma Tower (25.12, ADR-0127, ARCHITECTURE 18zzzy; слово пользователя участника «сделай оба исправления в новой ветке»).** Влито в общую ветку, собрано 25.12 23:18.
- [~] Ветка `fix/quests-on-login-cruma-loop` от `feature/joined-with-dev`: `AiBot.spawn` загружает квесты; `AiJourney.reach` не выходит из зала,
  чтобы вернуться. Проверено без игры, шагом 09 не собрано.
- [ ] В игре: ложных `DONE` после `RELOG` нет; боты поднимаются на второй этаж Cruma Tower; настоящие сдачи квестов второй профессии.
- [ ] `perf_test` при остановленном сервере (правлен `AiJourney.reach`).
- [ ] Мана в минус после Фестиваля Тьмы (ADR-0126 — выключен ключом) не исправлена.

**Быстрая охота (25.12, ADR-0129, ARCHITECTURE 18zzzza; слово пользователя участника «делаем быструю охоту», дизайн согласован им же).** Ветка
`feature/fast-hunt` поверх общей ветки, отдельный PR.
- [~] `AiLoot`, `AiLootRules`, ключ `FastHunt`; проверено без игры (`tools\fast_hunt_test`, 111).
- [x] Прогон 26.12 по логу: маги 14,6 → 11,3 с между убийствами, убийств +14 %, адены +14 %, нагрузка не выросла (таблицы — ADR-0129).
- [ ] В игре глазами: бег к добыче, сбор хилером в пати. Смерти саппортов 25 → 36 за 20 минут — сверить на длинном прогоне.
- [ ] Вопрос владельцу: маг-одиночка сначала бьёт моба рядом, а не идёт за добычей — это меняет его правило 12.12.

## Следующая сессия
00000000000000000000. [~] **Быстрая охота (ADR-0129) — отдельный PR в `dev`, вливать после общего PR #72.** Раздел «Быстрая охота» выше.
0000000000000000000. [~] **Общая ветка с `dev` (ADR-0125) — собрана 25.12 23:18, прогон, один PR в `dev` (ADR-0107 – ADR-0127).** Ветка `feature/joined-with-dev`; раздел «Общая ветка с `dev`» выше.
   Затем отдельной задачей — «Пати на мобах x2–x4» из того же раздела. Следующий свободный ADR — 0130 (0128 занят никами ботов).
000000000000000000. [~] **Спутники на квест второй профессии (ADR-0122, ARCHITECTURE 18zzzw) — собрано шагом 09 (25.12), нужны 3–5 часов игры.** Локальная ветка
   `local/coupons-and-sword-build`, не закоммичено. Смотреть в debug.log `QUEST MATES:`: сколько отрядов собралось, дошло и сдало шаг; кто не
   пришёл; сколько стоят в городе. Затем разбор дороги к Casian (30612, квест 214). Следующий свободный ADR — 0124.
00000000000000000. [~] **Край мира, отагр монстра, уязвимые саппорты (ADR-0117, ARCHITECTURE 18zzzv) — гейты, шаг 09, игра.** Ветка `fix/world-edge`, PR #70 в `dev`.
   25.12 при работающем сервере прошли: `frail_test`, `edge_test`, `console_test` и соседние (числа — `docs\CHANGELOG.md`, 25.12).
   Не гонялись: `supply_test`, `mana_test` (запуск из `server\game`), `money_order_test`, `perf_test`, шаг 09. В игре: отагр на
   10 000 с лечением (и у живого игрока), уход и релог саппорта-одиночки, кайт саппорта в пати и рес бойца под ударом,
   ожидание реса 2 минуты, передача свитков от павшего, 20 свитков в походе, нет `pump exception` с `oldZoneRegion`.
   Открыто: свитки от павшего бота живому игроку не передаются (нужен трейд с окном); после релога монстр рядом может
   взять бота на агр снова — смотреть по строкам `RELOG` в debug.log.
0000000000000000. [~] **Охота, ходьба, спойл, доли классов, Семь Печатей (ADR-0108, ARCHITECTURE 18zzzu) — штатные гейты, шаг 09, игра.**
   Ветка `feature/human-hunt-walk`: закоммичено 25.12, влит `dev` `c9f05dc`, один общий PR в `dev` (слово владельца 24.12);
   шагом 09 не собрано. Сначала при остановленном сервере — штатные `run.ps1`
   из списка «Открыто» раздела «Прогон 24.12» (до сих пор были только лёгкие запуски), затем `setup\09_build_bots`. В игре:
   (1) debug.log — строки `COMBAT … PICK:` (кто какого моба выбрал и почему отпустил), нет ли «паровозиков» к одному мобу; мистик с
   петом — пет идёт первым; (2) пати 5–7 ботов стоит на мобах своего уровня и выше (строки `ZONE`, `work`); (3) город и дорога —
   свои линии, остановки, перебежки (строки MOVE `stands for`, `a short dash`); никто не встал «подумать» в бою или в пати за
   лидером; (4) страница настроек: «Следующий период» — один шаг; `SignsAlwaysOpen` — запись открыта после перезапуска (строка
   java0 хранителя), кнопка недоступна; (5) `SpoilDwarvesOnly`: у не-гнома бота и у живого игрока Spoil и Sweeper пропали, у гнома
   есть; выключить — вернулись; (6) `//aibot mix`, затем `//aibot roster 20` — состав идёт к долям (на мире с 6 % гномов первые
   новые — в основном гномы); (7) замер нагрузки профилем (строка `PERF`, JFR). Второй раунд: (8) после шага 09 — **шаг 10**
   (оверлей окна монстра и окна ГМа); над монстрами и рейд-боссами «Lv N [A][G]»; Shift+клик по монстру ГМом — кнопки Drop и
   Spoil, обычным персонажем — окно с Show Drop / Show Spoil; клиент не падает на длинном списке (листать страницы);
   (9) пати от 4 бойцов — строки `COMBAT PAIRS:`: пары на разных мобах рядом с лидером, лекарь с лидером, «плотного»
   добивают вместе; в катакомбах и на рейде — одна цель; (10) наглый бот берёт моба живого игрока; строка `UPSTART` — удар
   по одиночке; (11) вар с кланом ботов: живого игрока бьют наравне с ботами, после смерти от игрока бот через час снова
   нападает, клан приходит на убийцу. Вопросы владельцу — четыре оставленных «поблажки» и числа второго раунда (раздел
   «Прогон 24.12», «Открыто»). Следующие задачи — катакомбы для охотничьей пати, гном-спойлер в пати. Свободные номера на
   25.12: ADR-0115 (пропуск между ветками — возможно, занят у второго участника локально) и с 0117; раздел архитектуры — с
   18zzzv (сверять `git fetch` и открытые PR). Пересечение с `feature/party-composition` — раздел «Прогон 24.12», «Открыто».
000000000000000. [~] **Список кристаллизации страницей (ADR-0103, ARCHITECTURE 18zzzp) — шаг 09, затем страница и игра.** Ветка
   `feature/crystal-list-page` от `dev` `2726e2d`, не закоммичено (чужое в дереве: `L2FileEditor\`, `hotfix\`, `setup\litany\proposals\` — в
   коммит не брать). Сборка: `setup\09_build_bots` (он же кладёт страницу и иконки). Проверить: (1) `http://127.0.0.1:8787/crystals.html` —
   вкладки грейдов, три категории, иконки, отметки, «Сохранить», после перезапуска список на месте; (2) с пустым списком боты сами
   ничего не бьют, с отмеченной вещью — строки `crystallized with its own skill` / `CRYSTALLIZE` в debug.log только по ней и её
   вариантам с SA; (3) гному-боту шёпотом «разбей», в трейд — единственное оружие: трейд отменён, вопрос шёпотом, «да», второй
   трейд берёт; вещь при запасной не хуже — без вопроса; (4) кнопка «По умолчанию» ставит 512 отметок владельца; на сервере без
   `crystals.json` первый файл — список по умолчанию. Справочник `docs/GUIDE.md` (ADR-0104) — прочитать владельцу, неточности — в правку.
   Пункт ниже (ADR-0101) проверять уже с этим правилом: «вещь Low» в нём = «вещь из списка». Следующий свободный ADR — 0105.
00000000000000. [~] **Кристаллы, гемы, Маммоны, катакомбы, бижа, свита (ADR-0101, ARCHITECTURE 18zzzo) — шаг 09, затем проверка в игре.** Ветка
   `feature/crystals-gems-bosses` от `dev` `30f51db`, не закоммичено (чужое в дереве: `L2FileEditor\`, `hotfix\`, `setup\litany\proposals\` — в коммит не
   брать). Харнессы — CHANGELOG 23.12. Сборка: `setup\09_build_bots` (когда ни один харнесс не идёт). В игре: (1) гном-бот Artisan / Warsmith — шёпотом
   «разбей», трейд с вещью Low, второй трейд — кристаллы минус 10 %; перезапуск между трейдами — долг жив (`crystal_orders.json`); (2) debug.log —
   строки `crystallized with its own skill`, `CRYSTALLIZE`, `MAMMON buy … because …`; (3) Luxury — гемы в окне 30098, страница `settings.html` блок
   «Кристаллизация»; (4) неделю Семи Печатей сменить, катакомбы — `OUTING`, пулл по 1–2 моба, не стоит ли лидер без цели; (5) рейд — строки
   `RAID … a guard is back`, бьют ли лекарей свиты первыми, нет ли «AI IDLE target»; (6) бижа — строки `EQUIP jewel … not put on`. Затем квиз по трём
   вопросам раздела «Кристаллы, гемы…» и долг деления `AiSocial` / `AiRaid`. Следующий свободный ADR — 0102.
0000000000000. **Документация (ADR-0098, ADR-0099) — PR в `dev`, затем первый PR автора после раскладки.** Раздел «Документация:
   `ARCHITECTURE.md` по разделам» выше. 22.12 ветка `feature/dev-docs` пересобрана на `dev` `7d117f3`, PR #53 открыт заново (квиз
   22.12) — ждёт вливания; после — первый PR автора, `check` зелёный. Агенту автора — сообщение владельца копии (раскладка, архив STATUS, список
   `docs/status/open.md`, клон слоя). В конце каждой сессии — `dev_docs.py status`, затем `check` (`CLAUDE.md` 6.1). Дальше по
   документации — главы `docs/dev` 01, 04–07 (ADR-0070). Следующий свободный ADR — 0100.
000000000000. [~] **Режиссёр сцен (ADR-0097, ARCHITECTURE 18zzzn) — собрано шагом 09 22.12 (431 файл); проверка в игре.** Ветка `feature/cloud-agent-voice`, не закоммичено.
   В режиме сил («Каин — единственный истинный Бог») сказать Claude: (1) обычной речью «устрой драку двух волков передо мной»; (2) «Сцена: заяц дерётся с Клариссой в Гиране»;
   (3) «открой запись Печатей» — спросит «да»; (4) «бафни <имя пета>», «наколдуй мне бафы», голосом «забафай меня». Смотреть: строки `DIRECTOR takes`, `AGENT … BEGINS`,
   `SCENE: hits` в debug.log, `log\aibots\powers.log`, расход сильной модели на странице `ai.html`. Не проверено: удар NPC по NPC и по игроку в мирной зоне, выбирает ли
   модель разговора режиссёра с первого раза. Предел — три управляемых актёра на хозяина (поднять — отдельный квиз). Настройки на ПК владельца: `CloudAgent = true`,
   `CloudTutorUsdPerHour = 1`, `CloudAgentSteps = 40`, `CloudTutorDrives = 0`, `CloudTutorAll = false`. Озвучка на другом движке и свой голос каждому существу — **отложена словом
   владельца 22.12** (Piper остаётся; квиз и находки — в «Журнале решений» 22.12), без его слова не начинать. Следующий свободный ADR — 0098.
00000000000. **Один ответ, характер Claude, быстрый голос (ADR-0096) — собрано шагом 09 21.12 вечером (429 файлов); проверка в игре.** В PR ветки `feature/cloud-agent-voice`. (1) Голосом:
   «Клод, поздоровайся со зрителями», «станцуй», «иди за мной» — один ответ, без «как ты просил». (2) Тон: подколы, редкий мат, иногда выпендривается, но делает; не то — править
   `kb\tempers.json`, запись `claude`, и `//aibot reload` (файл сервера — `server\game\data\aibots\kb`, его кладёт шаг 09). (3) Задержка: в `voice\logs\helper.log` строки
   «распознано за N мс» и «первый звук через N мс»; осталось медленно — следующий шаг: whisper на видеокарте (загрузка и место в её памяти — квиз). (4) Стоя рядом под «Взять», не
   повторяет просьбу сама. Следующий свободный ADR — 0097. Номера 0091 и 0092 есть и в закрытом PR №53 (`feature/dev-docs`, другие темы): откроют его снова — перенумеровать там.
0000000000. **Облачный агент (ADR-0095) — собран шагом 09 21.12 (428 файлов), проверка в игре.** В PR ветки `feature/cloud-agent-voice`. (1) `http://127.0.0.1:8787/ai.html`, раздел «Агент»:
   поставить квест 212 первым — смотреть журнал: нашёл ли агент меч 3027 сам, прошёл ли квест пробный персонаж, прошли ли трое живых, кнопка «Одобрить». (2) Claude в режиме
   сил: «дай мне виверну, себе тоже и лети за мной». (3) Рейд: строки `AGENT … tactic`, стоят ли лекари и маги вне ауры, инструкция после боя. (4) Расход: стоимость одного
   квеста и одного рейда не замерена. Следующие шаги: остальные восемь квестов с проверкой руки агент берёт сам. Следующий свободный ADR — 0096.
000000000. **Один разум облачного бота (ADR-0094) — проверка в игре.** Собрано шагом 09 21.12 13:55 (420 файлов); в PR ветки `feature/cloud-agent-voice`. Сказать Claude: «станцуй»; «встань за мной и станцуй»; что-нибудь двусмысленное, потом
   «я не про это» (должно прозвучать «Погоди, спрошу старшую», строка `SENIOR called`, урок `LESSON from`); «возьми управление» и кнопка «Взять»; «отпусти». Смотреть расход
   на странице: старшая — около 4 центов за просьбу, жизнь рядом — несколько центов в час (оценки). Старая запись памяти Claude о хозяине («велеть меня как игрушка»)
   осталась. Следующий свободный ADR — 0095.
00000000. **Руки облачного бота (ADR-0093) — проверка в игре.** Собрано шагом 09 21.12 11:30 (420 файлов); в PR ветки `feature/cloud-agent-voice`. Claude отмечена облачной, рубильник «Выбранные». Сказать ей:
   «отойди на 10 шагов левее», «встань у меня за спиной», «обойди меня кругом и поклонись», «подойди к ближайшему NPC и спроси, что он умеет», что-нибудь
   необычное; во время дела — «нет, правее» и «стой». Смотреть: делает ли, говорит ли после дела, `HANDS` в debug.log, `log\aibots\wishes.log`,
   расход на странице. Дальше — вторая часть: режиссёр сцен (несколько персонажей по описанию игрока), сначала квиз.
0000000. **Модель у каждого бота и полное управление (ADR-0092) — проверка в игре.** Собрано шагом 09 21.12 (418 файлов), в PR ветки `feature/cloud-agent-voice` (ждёт
   слова владельца; ветка `fix/companion-raid-1220` уже влита PR #52 — для коммита нужна новая ветка от `dev`). Проверить: (1) `http://127.0.0.1:8787/ai.html`: рубильник
   из трёх положений, «Сейчас на облаке», полный список с фильтром; никто не отмечен — в «Последних запросах» ничего нового (дополнение про рубильник собрано шагом 09 21.12 10:42); (2) облачный бот: разговор, строка debug.log `cloud answered`, решения
   в журнале наставника; (3) в игре: «<имя>, да ведёт тебя Эйнхасад: <просьба>» → «Эйнхасад, отпусти его» → «Спустись с небес на землю»;
   (4) расход за час на странице — ожидание 5–15 центов при 1–3 ботах, полное управление дороже (оценка, не замер); (5) строки `OUTING not alone yet` —
   не опустели ли катакомбы совсем. Следующий свободный ADR — см. выше.
000000. **Нагрузка, разбор рейдов, облачный наставник (ADR-0091) — проверка в игре.** Собрано шагом 09 21.12 01:55, в PR ветки `feature/cloud-agent-voice` (ждёт слова
   владельца). Чужое для этой работы в дереве: `L2FileEditor\`, `hotfix\`, `setup\litany\proposals\`. Проверить: (1) нагрузку — было 7 ядер из 12 при
   701 боте; в debug.log строки `ORACLE left` и `LEAVES`; профиль — раздел 7 CLAUDE.md «Замер нагрузки»; следующие места, если тяжело, —
   `AiJourney.entered` (4 %), объём строк `STATE`. (2) Рейд до 40: строки `RAID … REVIEW: LOST` / `LESSON`, обсуждение в клан-чате через 10–60 с
   после боя, файл `raid_lessons.json`, второй поход по новому плану. (3) Наставник: `http://127.0.0.1:8787/ai.html` — ключ вводит владелец, включить
   облако; блок «Наставник ботов», журнал `log\aibots\tutor.log`; по журналу сверить пользу мер и расход, затем подправить `KNOW` в `AiTutor`.
   Не начато: H22 на мобов, идущих домой; тема «экономика» для наставника. Замер после сборки: 3,35 ядра из 12 через 8 минут после старта (было 7).
00000. **Второй прогон 20.12 (ADR-0090) — собрать, прогнать харнессы, проверить в игре.** Раздел «Второй прогон 20.12» выше. Модуль
   собран (шаг 09 20.12, ночь), харнессы зелёные (CHANGELOG 20.12), PR в `dev` открыт по слову владельца. В игре: позвать Claude
   персонажем ниже уровнем — перерождение и комплект; «Клод, стань Spellsinger»; «бей» в чате пати, которую ведёт бот; рейд на
   босса до 40 — строки `RAID`; говорит ли Claude после чистки памяти; «Спасибо за подарок» после трейда.
0000. **Правки по прогону 20.12 (ADR-0089) — вайп и проверка в игре.** Раздел «Правки по прогону 20.12» выше. Ветка
   `fix/run-1220` от `dev` `f13e38f`, **PR в `dev`** открыт 20.12 по слову владельца (один коммит; вне коммита остались
   чужие для этой работы `L2FileEditor\`, `hotfix\`, `setup\litany\proposals\`). Модуль собран (шаг 09 20.12 13:24), гейты пройдены (числа —
   CHANGELOG 20.12; красные `clan_trial_test` H19 и `traders_test` — известные, не от этой работы). Владелец:
   `//aibot wipe confirm` → в ответе строка про Claude и распущенные кланы → новый мир (`//aibot dynamic …` либо `//aibot
   add …`) → шесть пунктов раздела. Следующий свободный ADR — 0090.
000. **Первый вечер нового мира (ADR-0086), группы / кланы (ADR-0087) и «клан одевает своих» (ADR-0088) — проверка в игре.**
   Разделы «Первый вечер нового мира», «Группы с 12, клан с первой профессии» и «Клан одевает своих» выше. Ветка
   `fix/quests-craft-1219`, коммит `58f2773`, **PR #50 в `dev`** (открыт 20.12 по слову владельца; ADR-0083 – ADR-0088 одним
   PR; вне коммита остались чужие для этой работы `L2FileEditor\`, `hotfix\`, `setup\litany\proposals\`). 20.12 при остановленном сервере модуль
   собран, гейты пройдены (числа — в разделах и в CHANGELOG 20.12), последняя сборка — шаг 09 20.12 02:58 (в ней все три ADR).
   Владелец запускает мир и смотрит: (1) `java0` при старте — `AiClanCore: N clan(s) without a single character dissolved
   (ADR-0087)` и `AiPkDrop: life.ini KarmaWashRate = 60 …`; (2) страница настроек — блок «Семь Печатей», кнопка «Открыть
   запись»; (3) пати у ботов 12–19; (4) кланов больше шести, когда ботов 20+ много; (5) красные с оружием, карма за 2–3
   монстра; (6) ответ на крик о бафах; (7) **П2**: строка `CLAN STOCK …` в debug.log раз в 10 минут (числа растут), в журнале
   клана — «взял из общего склада», «казна купила … по очереди одевания», вкладка Alt+B → Clans → My clan, шёпот офицера живому
   игроку клана и трейд в городе. После прогона — разбор по строкам `ECONOMY` и `CLAN STOCK`. Дальше по спеке: П3 (задания
   соклану на фарм дроп-кусков), П5 (Разлом), П7–П13 — каждый пакет со своим квизом. Следующий свободный ADR — 0089.
00. **Экономика сообща (19.12)** — раздел «Экономика сообща» выше и спека `docs\craft_spec_2026-12-19.md`. Ветка
   `fix/quests-craft-1219` от `dev` `db44c48`, коммит `58f2773`, PR #50 в `dev` (20.12). Решения 1–4 раздела 9 спеки
   приняты (вариант 3, паритет рейтов, спойл только гномам с переключателем, первое поколение — средний D вскладчину); решения 5
   (ГМ-шоп на прогон выключен) и 9 (живой игрок — в очереди клана, как все) — квиз 19.12, третий раунд. Сделаны и не проверены в
   игре: **П0** (ADR-0083, паритет рейтов — шаги 10 и 16), **П1** (ADR-0084, цель на грейд вперёд, D после 45, «сет собран» —
   только слоты сета) и **П6** (ADR-0085, строка `ECONOMY` раз в 10 минут). Сервер собран из рабочего дерева 19.12 19:56
   (`SETUP 09 FINISHED`, паритет x25 записан шагом 10), ГМ-шоп выключен (`life.ini` `GmShop = false`) — владельцу осталось
   запустить сервер. После прогона — разбор по строкам `ECONOMY` (первая мерка Т5) и `PRIORITY`.
   Дальше по порядку, каждый пакет со своим квизом деталей: П3, **П5** (П2 сделан 20.12, ADR-0088; П4 сделан 20.12,
   ADR-0087; Разлом:
   нужен фрагмент лога, где бот застрял внутри), П7–П8 (гильдия гномов, спойл только гномам). Открытые решения владельца 6–8
   раздела 9 спеки — квизами своих пакетов. Проверка владельцем: в мире — пункты «В игре не проверено» у П0, П1, П6 и ГМ-шопа.
   Следующий свободный ADR — 0089 (0086 — первый вечер нового мира, 0087 — группы и кланы, 0088 — клан одевает своих, пункт 000). Квесты второй профессии (пункт 0) — после экономики.
0. **Третья ночь разобрана (18–19.12)** — раздел «Прогон 18–19.12» выше: итоги, ответы на спорные места цифрами, шесть задач.
   Первой — задача 1 (вторая профессия квестом: 0 сдач при 756 принятиях), с квиза. Харнессы ADR-0081 / ADR-0082 на этой ветке со
   свежим `dev`: `run_fixes_test` ALL OK (97), `gear_fix_test` ALL OK (210).
0000000000000000000. **Прогон с ADR-0081 и ADR-0082 (18.12)** — прошёл, см. пункт 0. Сборка шагом 09 в рабочей папке, мир без вайпа,
   поднимает владелец копии. Логи — `backup\run_<дата>`; смотреть задачи раздела «Прогон 17–18.12» (там же — вторая профессия).
000000000000000000. **Прогон 17.12 (ADR-0078) → тот же мир ещё ночь.** Раздел «Прогон 17.12» выше. Собрано 17.12 12:06 на ПК владельца копии
   (локальный merge `5e40910` в `feature/integration-2026-11-30`, шаг 09 — H21 вставлен), без вайпа; мир поднимает владелец; план `dynamic`
   досоздаст 47 ботов. Логи снять в `backup\run_<дата>` и сравнить с `backup\run_2026-12-17\`. Смотреть: окно гейма появляется при каждом
   старте; в `debug.log` — `CHRONICLE chapter` без `rejected` подряд, `CHRONICLE dropped …` редко; нет `spoil reflex failed`; рецепты D уходят
   торговцу (`WH` «RECIPES out of the warehouse», продажа в шаге `SHOP`), лотов рецептов No grade / D на Рынке меньше (было 4 033); в
   `market.json` появился ключ `stood`, рецепты зарядов — торговцу не раньше 48 ч после выставления; боты 40+ — оружие C, Luxury (`bought … in
   the Luxury Shop`), Karmian у нюкеров с 40, зоны 40+; крафт D — готовые вещи; **первым делом — разбор цепочки «цель → рецепт → куски → крафт»** (задача «Крафт D» в разделе
   «Прогон 17.12», квиз 17.12), затем правка и сообщение автору о клановой помощи с цифрами. Затем — квиз порога Рынка по аналитике экономики (`backup\run_2026-12-17\out\economy\final_report.txt`) и живые
   разговоры ботов. Ничего не запушено: PR в `dev` с ADR-0074 – ADR-0078 — по отдельному слову владельца копии.
00000000000000000. **Правки по прогону 16.12 (ADR-0074, ADR-0075) — проверка в игре.** Порядок: сборка `setup\09_build_bots` при остановленном
   сервере → `setup\16_rates.bat` (опыт, адена и группа по 10) → старт → `//aibot wipe confirm` → новые боты с 1 уровня → вечер. Затем
   сравнить с `backup\run_2026-12-16\`:
   (1) **зоны** — доля убийств на 11+ уровней ниже (было 58 %); строки `ZONE … NO EXP`, `keeps zone`, `FLOOR … LIFTED`;
   (2) **деньги** — грейд оружия по уровням (было 431 из 433 ниже грейда), расходники против шмота (было 310 против 80 млн), частота походов;
   (3) **крафт** — строки `PRIORITY`: какие цели и почему; готовые вещи (было 0); одна вещь — не у всех ботов;
   (4) **смерти** — доля `GEAR` (риск ADR-0075: плохо одетый бот ходит на мобов сильнее прежнего); смерти от саммонов не в `AiCoach`;
   (5) **легенды** — строки `STORY LEGEND` у разных ботов, `clan tick failed` нет;
   (6) **Luxury Shop** (ADR-0076) — в java0.log строки `bought … in the Luxury Shop for … crystals`: кто, на каком уровне и сколько доплатил; в
   debug.log — `LUXURY: … no Luxury Shop for this bot` (отказы и причины) и `the step timed out`. Вещь должна быть надета в том же походе.
   (7) **Devotion** (ADR-0077) — маги-нюкеры 20–39 уровня в Devotion (Alt+B, инвентарь бота), с 40 — в Karmian; суммонеры, хилеры и баферы — как
   раньше. Смотреть долю смертей магов 20–39: защита у Devotion ниже, чем у Knowledge.
   **Затем — живые разговоры ботов** (слово владельца копии 16.12: «давай на следующую сессию»). Факты и варианты — задача «Живые разговоры
   ботов» в разделе «Прогон 16.12». Начать с квиза; предложено: свой ход для разговора, пары рядом с игроком, темы из событий бота. Плата за
   пати — `AiGroup`, зона автора: согласовать с ним.
   **И окно игрового сервера, которое зависало при старте** — 17.12 крючок H21 (ADR-0078, задача «Окно игрового сервера» в разделе
   «Прогон 17.12»); проверить окно при каждом старте.
14.12 вечер: все работы пунктов ниже — от «Итерации А» до «Спутник игрока, этап 1» (ADR-0036 – ADR-0066) — в истории ветки
`fix/wave0-1213` (коммит итерации А и работ 14.12 — `8bc5c50`) и в сборке 14.12 20:31; пометки «не закоммичено» в старых
пунктах устарели. Сводный список проверок в игре по всем этим пунктам выдан владельцу в чате 14.12 вечером.
00000000000000. **Итерация А по шести пунктам 14.12 (ADR-0066) — проверка в игре, затем итерация Б.** Ветка `fix/wave0-1213`,
   коммит `8bc5c50`. Раздел «Шесть пунктов владельца 14.12 (вечер)» выше. Собрано на
   сервер 14.12 20:31 (`setup\09_build_bots` — `SETUP 09 FINISHED`, внутри `SETUP 10 FINISHED`); на другой машине после
   обновления — `setup\09_build_bots.bat`. Модель чата запускать заново (`start_llm.bat`), чтобы `run_4b.bat` взял
   `-np 2`. После `start_llm.bat` и `start_server.bat` смотреть:
   (1) **второй слот** — окно 4B стартует без ошибок памяти (`llm\logs\llm_4b.log`: нет `failed to allocate` / `out of
   memory`), в `java0.log` строка `AiLlm: chat model …: 2 slots (/props: total_slots) - background jobs … run in the
   second slot …`; в `debug.log` разборы смертей — `request …/PARALLEL … (parallel slot)` и `DEATH ANALYSIS` через
   секунды после смерти, а не через минуты; чат игрока не стал заметно медленнее. Не влезло — в `llm\slots_4b.txt`
   написать `1` и перезапустить модель (поведение как до правки);
   (2) **`//aibot dynamic 400 12 48 15 62`** — 62 бота входят по одному раз в 2 с, `//aibot dynamic status` пишет «70 of
   462 … Next: …» и время следующей пачки; профессии идут по кругу; перезапуск сервера посреди плана — в `java0.log`
   `AiBotManager: dynamic plan goes on - …`, план продолжается; `//aibot dynamic stop` — план снят, файл
   `data\aibots\dynamic.json` удалён;
   (3) **No Grade** — бот с PK и Traveler's / Apprentice Adventurer's оружием (как Shyzha / Arieth): в `debug.log` в
   строке похода `… (the profession by the class quests - a D weapon before the saving for it)` и покупка оружия грейда;
   строка «weapon grade 0» у бота 20+ с деньгами больше не висит часами; ненадеваемый посох уходит на склад;
   (4) **заточка** — категория `ENCHANT`: до +3 точится сразу; на +4 и выше — только при копии: строки `… (spare in the
   bag) +N -> +N+1`, `puts on … instead of … (the higher copy is worn, the other one is the spare)`; провал копии —
   `the worn copy stays, a new spare is a goal again`; в строке похода `buy … (запасная для заточки)`; запасная не
   выставляется на Рынок.
   Затем — итерация Б (D с 10 уровня, сеты на Рынок): квиз деталей в начале. Открытый вопрос владельцу — А7 (номера ADR);
   долг — А9 (не созданный бот плана `dynamic` засчитан).
   15.12 утром: разбор прогона 15.12 00:31–09:19 — блок «Прогон 15.12» в разделе «Шесть пунктов…» выше. Второй слот,
   `dynamic` и заточка до +1 / +2 по логу работают; **No Grade не исправлен** — до итерации Б квиз и правка А11 (бой за место
   делает PK из отказавшегося) и А12 (деньги не доходят до оружия).
   15.12 вечером: продолжение разбора 09:19–17:57 — там же. Вторую профессию квестом не получил никто (202 куплены, 44 первые
   квестом); причины — А13 (таймер шага съедают паузы), А14 (зоны на 10+ уровней ниже по кругу), А16 (рейды 0 из 36, петля
   смертей на Cat Gang), А17 (уникальные квестовые мобы); замёрзшие в походе помощники рейда — А15. Квиз — по всем пяти и А11 / А12.
0000000000000. **Дороги целей, очередь разборов, крафт D / C и выключатель ГМ-шопа (ADR-0061 – ADR-0063) — проверка в игре.**
   Ветка `fix/wave0-1213`, коммит `8bc5c50` (вместе с итерацией А). Собрано на сервер 14.12 17:00 (`setup\09_build_bots` — `SETUP 09 FINISHED`, внутри шаг 10 —
   `SETUP 10 FINISHED`: оверлей датапака с `LuxuryGoods`, `30098.htm`, `LiveServer`, `GiranCrafters`; `goal_roads.json`,
   новые `crafting.json` / `trade.json` и страница `settings.html` — на сервере); на другой машине после обновления —
   `setup\09_build_bots.bat`. Раздел «Прогон 13–14.12 и три
   работы» выше. После `start_server.bat` смотреть:
   (1) **старт** — в `java0.log` строки `AiGoalRoads: …` (сколько дорог прочитано из `kb\goal_roads.json`), `AiTraders: N
   good(s) of the Luxury Shop, adena rate x…`, `AiGmShop: …`; предупреждений `AiGoalRoads: … has format` и `AiTraders:` нет;
   (2) **дороги** — через 1–2 часа игры в `debug.log`: боты доходят до Triff (Trial of the Scholar), Cave of the Shyslassys
   (Trial of the Challenger), до сбора рейда на Revenant of Sir Calibus; строк `REPEATED … BLOCKED`, `cannot get onto the
   road`, `gave up the road to the rally: no way` заметно меньше, чем в прогоне 13–14.12 (1 692 / 1 256 / 6 случаев); в
   `java0.log` — `GOAL ROAD found …` / `proved …` (сервер дописывает дороги сам); рейды — хоть одна победа; квесты второй
   профессии — завершённые. Выключатель для сравнения — вкладка «Настройки ботов», `GoalRoads`;
   (3) **разборы смертей** — в `debug.log` `model analysis waits for a free chat model…` и следом `DEATH ANALYSIS` того же
   бота в пределах 10 минут; `model analysis dropped after 10 min` — заметно меньше 564 за ночь;
   (4) **страница** `http://127.0.0.1:8787/settings.html`: пять вкладок, тогглы сохраняются; **«ГМ-шоп» выключить** — NPC
   ГМ-шопа исчезает из городов сразу (открытое у игрока окно шопа перестаёт продавать), включить — возвращается на те же
   места; после перезапуска сервера с выключенным шопом NPC не появляется;
   (5) **Luxury Shop** при выключенном шопе: Alexandria в Гиране (NPC 30098) — строка «Buy supplies for adena.», список из
   7 товаров, покупка за адену; при включённом шопе строка есть, вместо списка — «These goods are sold by the GM Shop now.»; вкладка «Торговцы» — выключить товар, своя
   цена, «Авто», цена ниже справочной — отказ с текстом, добавить / убрать товар;
   (6) **крафт D / C** — в `debug.log` у ботов 20–51 уровня строки `PRIORITY …` с целью крафта D или C (не `first goal
   (NG)`), `CRAFT SUCCESS …` не только у Claude; у крафтеров Гирана вещь D / C без рецепта-предмета не делается (и у
   игрока); категория `FARM` — сессия за куском / рецептом, её конец, пауза; «просьба» — BUY-лот на Рынке и сдача;
   (7) **заряды при выключенном шопе** — категория `SHOTS`: `SHOTS kit …` и `… done`, бот летит в Гиран за кристаллами и
   крафтит заряды у Supply Crafter; без зарядов дольше одного похода не остаётся;
   (8) **катакомбы пачкой** — категория `SIGNS`, строки `OUTING PARTY ORDER …`, `OUTING PARTY ENTER …` (члены по одному,
   лидер последним), `OUTING PARTY LEAVE …` (выходят вслед за лидером).
   Перезамер при остановленном сервере — задача «Перезамер после дорог целей» раздела. Открытые вопросы владельцу: общий
   запрет `AiLearned.ban` для целей без дороги; правило `AiCoach` «смертельный уровень»; что делать с 152 целями без дороги.
   Хук слоя правил пишет «you edited 1 installed rule file(s)» — шаг владельца `setup\24_litany.bat -Propose`.
000000000000. **Закрепление ядра Mobius (ADR-0060) — проверка на живом ПК и выпуск.** Ветка `fix/wave0-1213`, один PR в `dev` с
   итерациями 1 и 2. Раздел «Закрепление ядра Mobius» выше. (1) **Шаг 1 целиком на настоящем GitLab** (пробой 13.12 проверено только то, что
   GitLab отдаёт коммит по идентификатору; выкладка файлов и сборка — нет):
   в чистой папке (копия проекта без `L2J_Mobius`, `server`, `tools\jdk-27*`, `tools\apache-ant-*` либо свежий ZIP ветки)
   запустить `setup\01_setup.bat` — в `setup\logs\01_setup.log` должно быть `downloading the server core a4c31517`,
   `core a4c31517 downloaded and checked out`, `HEAD commit: a4c31517_2026-10-27`, `SETUP 01 FINISHED`; ошибка
   `could not be downloaded` — GitLab не отдаёт коммит по идентификатору, нужен другой способ взять его (сказать агенту, в
   `stage` / `main` не выпускать). (2) Мастер на той же папке: шаги 2, 3, 4 — шаг 4 `SETUP 09 FINISHED`. (3) По желанию —
   сломанный путь глазами: в чистой папке руками поставить в `L2J_Mobius` последний `master`, шаги 1–3, шаг 4 → совет «another
   version of the Mobius core», в мастере шаг 1 «Исправить» → кнопка → `server` уехал в `backup\server_other_core_…`, шаги 2–4
   проходят. (4) **Выпуск**: пока `dev` не выпущен в `stage` и `main`, установка с нуля на них падает — людям давать ZIP `dev`
   либо выпускать сразу после проверки (1). (5) Пострадавшим 13.12: обновить проект → шаг 4 (упадёт один раз с советом) → шаг 1
   → шаг 2 → шаг 3 → шаг 4; кто начал в новой папке — после шага 2 один раз `setup\02_database.bat -Reimport`. Открытые вопросы
   владельцу — два пункта «Вопрос владельцу» раздела. Наборы `tools\setup_test` гонять на чистой копии коммита с длинным
   `%TEMP%` (CLAUDE.md, раздел 7). (6) **Лог шагов и `Add-Content`** (задача раздела): вечером 13.12 на этой машине шаги
   теряли строки лога (`Stream was not readable`) — шаг, который в окне отработал, а в мастере «не закончен», запустить ещё
   раз; починка для всех шагов — отдельная работа с квизом, до неё `RulesKeepTest` и `UpdateTest` могут давать случайное
   «красное».
00000000000. **Итерация 2 плана 12.12e (ADR-0059) — проверка инструментов в игре и в браузере.** Ветка `fix/wave0-1213` (обе
   итерации — коммит `b6e2988`, один PR в `dev` вместе с закреплением ядра). Собрано на сервер 13.12 18:12 (`setup\09_build_bots`
   — `SETUP 09 FINISHED`; в сборке обе итерации); на другой машине после обновления — `setup\09_build_bots.bat`. Раздел
   «Итерация 2 плана 12.12e» выше. После `start_server.bat`:
   (1) **страница «Квесты»** — `http://127.0.0.1:8787/quests.html` (ссылка «Квесты →» на карте): открывается, вкладки матрицы,
   журнала и аудита; аудит уже заполнен отчётом 13.12 (345 квестов); клик по строке ведёт на карту;
   (2) **лаборатория, один квест**: `//aibot questlab 257` (или любой id из плана) — в мире появляется бот `Ql257…` у
   гейткипера города стартового NPC, одет по уровню, сам идёт к NPC и проходит квест; `//aibot questlab status`; по концу —
   строка PASS / FAIL с кодом в `log\aibots\questlab.log` и на странице, бот удалён. Пати и трейд с ним не идут;
   (3) **матрица**: `//aibot questlab all` — пачки по 10, до ~16 часов в худшем случае (243 квеста × 40 минут / 10); лучше на
   мире без обычных ботов или ночью: 10 тестовых ботов входят в пороги «больного мира». `stop` — новых не начинать, `end` —
   закрыть идущие и убрать ботов, `report` — сводка по кодам, `clear` — стереть результаты (откажет, пока есть неудалённые боты);
   перезапуск сервера посреди матрицы — идущие квесты возвращаются в очередь, их боты удаляются;
   (4) **журнал живых ботов**: после часа игры на странице «Квесты» — счётчики взят / сдан / брошен и последние провалы с кодом
   и местом; `//aibot quest <бот> status`, `take <id>`, `drop`, `reset`;
   (5) **карта**: слои «Покрытие» (плитка по причинам дыр), «Битые рёбра» (2 выученные дороги у Глудио и 23 ребра с обходом),
   «Горячие точки» (копятся по ходу игры), «Квесты»; вкладка «Отчёты»; **стена**: режим «Стена» → ломаная кликами → сохранить —
   в списке правок запись с числом закрытых рёбер, бот это место обходит (в debug.log нет прохода сквозь), удалить правку —
   дорога возвращается; сдвиг узла, запрет одного направления, удаление вершины ломаной, «сделать дорогой» у выученной дороги;
   фильтр «мусор» у выученных дорог, Shift + клик — выбор нескольких, «удалить выбранные»;
   (6) **debug.log**: строки категории `RAID` при сборе рейда («все на рб»); строки `QUEST …` с кодами причин.
   Перезамер после правок дорог (сервер остановлен): `tools\coverage_test\run.ps1 -Mode all -Publish` (40 с),
   `tools\reach_test\run.ps1`, затем `tools\quest_audit_test\run.ps1 -Publish`. Не зелёные гейты, не из этой работы:
   `console_test` (1 из 273, белый список `ChatTranslitToLatin`), `clan_trial_test` (блок H19). Открытые вопросы владельцу:
   правило `AiCoach` «смертельный уровень» (итерация 1); решения агента без вопроса — один PR на обе итерации, «удаление
   вершины» = вершина ломаной, потолки тупиков и ловушек не тронуты, числа набора тестового бота (ADR-0059, «Допущения»).
0000000000. **Итерация 1 плана 12.12e (ADR-0058) — проверка в игре.** Ветка `fix/wave0-1213` (не закоммичено — коммит по команде
   владельца). Собрано на сервер 13.12 01:32 (`setup\09_build_bots` — `SETUP 09 FINISHED`); на другой машине после обновления —
   `setup\09_build_bots.bat`. Раздел «Итерация 1 плана 12.12e» выше. Смотреть после `start_server.bat`:
   (1) **академия**: создать академию в своём клане, пригласить бота до 40 уровня без 2-й профессии окном приглашения «в академию» —
   в окне клана он в академии (ранг 9), взносов не платит, на рейд и осаду не зовётся, в клан-чате отвечает; после 2-й профессии
   ядро выпускает его, бот шепчет «Возьмёте обратно в клан…» и принимает следующее приглашение в основной состав; бота в гвардию /
   рыцари — тем же окном; (2) **рейд**: собрать рейд («все на рб» / «vse na rb» в клан-чате), затем «отмена рейда» / «отбой» /
   «otmena reida» — боты расходятся на месте, в город не улетают, в клан-чате «Сбор на … отменён»; снова собрать и «другой рб» /
   «drugoi rb» / «другой рб <имя>» — те же боты идут к другому владыке; `//aibot raid`, `//aibot raid cancel <клан>`,
   `//aibot raid other <клан> [босс]`; Alt+B → Clans → блок «Raids now» — кнопки Cancel и Other RB (клиент не падает), столбец
   Ppl вида «12+3» у клана с академией и строка «Academy» на странице клана; «смени цель» / «smeni cel» без рейда — обычная
   реплика (ответит модель), при идущем сборе — смена босса; после начала боя «другой рб» — ответ «бой уже идёт»;
   (3) **русские команды главы** в клан-чате кириллицей (голосом или с клавиатуры): «казна», «все на рб», «кик <Имя>» — раньше
   работали только латиницей; (4) **манор**: в debug.log (категория `MANOR`) бот забирает семена со склада перед Manor Manager,
   покупает не больше нормы 25, Harvester один; на складах семена не копятся; лишние семена — лотами на Рынке; (5) **Рынок**: у
   бота один лот на предмет, в debug.log `MARKET` строки `TOPPED UP` и `MERGED`; число лотов за час заметно меньше 300;
   (6) **квесты**: в java-логе нет «got stuck at cond … (fix the plan)», вместо него редкая строка `TROUBLE at cond …`; боты не бросают квест
   разом; покупок профессии «все квесты закрыты» нет. Не зелёный гейт: `tools\clan_trial_test` (блок H19 — крючок уже стоит в
   дереве ядра; к этой работе не относится, задача записана).
000000000. **План 12.12e — девять жалоб владельца и находки разбора прогона 12.12 19:30–23:30.** Раздел «План 12.12e» выше: задачи
   E1–E10 и N7–N12 с причинами (файл:строка), шагами, проверкой и вопросами квиза; порядок — волны 0–3. **Волна 0 и волна 1 сделаны 13.12**
   (два пункта выше: волна 1 — инструменты: лаборатория и журнал квестов E9, покрытие E6 шаг 0, правки редактора и детектор E7,
   категория `RAID` в debug.log). Дальше — по одной задаче на диалог, первым квиз: **E10 «пробивка дорог до каждой цели»** (идея
   владельца 13.12, вместо чёрного списка; большая — архитектор) — теперь с цифрами: отчёты покрытия, рёбер и аудита квестов
   лежат в `server\game\data\aibots\reports`, список FAIL аудита и дыры покрытия — входные данные. Для E1 нужны данные:
   воспроизведение владельцем и журналы второго участника за 10.12 23:50–23:59.
00000000. **Core 12.12d (ADR-0056) — проверка «свежего мира» в игре.** Ветка `fix/fresh-world-1212` (не закоммичено — коммит по
   команде владельца). Собрано на сервер 12.12 18:18 (шаги 09 и 10 пройдены, множитель квестовых предметов на сервере — 1); на
   другой машине после обновления — `setup\09_build_bots.bat` (сам вызовет шаг 10; своё значение множителя шаг не тронет, тогда
   `setup\16_rates`). Смотреть после `start_server.bat` на
   новых ботах: (1) **орк-мистик до профессии** бьёт моба оружием, не бегает от него; (2) **бойцы** кастуют Power Strike и умения
   под своё оружие в PvE и PvP; (3) **маг с петом**: `PET FIRST: sends the pet at …` в debug.log, первый спелл после вступления пета
   или через 4 с; моб на хозяине — хозяин за петом; (4) **квесты**: строки `PROBE: hunts the quest's monster …`, `cond N PASSED`,
   `CROWDED` (отдельно от `GIVEN UP`), `quest items changed … by a talk`; квесты 156 / 159 / 168 / 412 / 170 / 405 / 402 / 162 / 258 /
   291 — доходят ли до `DONE`; счёт `GIVEN UP` против 261 за 2,5 ч; пауз длиннее 30 мин (`PAUSED until +N min`) быть не должно;
   (5) **Эльфийская деревня**, квест 260: нет строк «идёт к Mirabel, чтобы улететь» по кругу; (6) **Глудио**: боты заходят в лавку
   Harmony и выходят из неё — в debug.log строка `THRESHOLD`, никто не стоит там с `NO WAY`; (7) **проклятый меч**: меч на земле (смерть держателя) —
   `AiCursed` шлёт троих 21+, бот ниже 21 его не поднимает; (8) дуэль с ботом — дерётся сразу. После прогона — тот же разбор
   журналов и сравнение с цифрами раздела «Core 12.12d». Вынесенное — пункт «Не сделано» того же раздела.
0000000. **Core 12.12c (ADR-0055) — проверка пяти правок в игре.** Ветка `fix/cpu-hotspots` (в ней же ADR-0054; не закоммичено —
   коммит по команде владельца). Гейты пройдены 12.12 при остановленном сервере (HUNT FIXES TEST 295, порчи 14 / 14, регресс — раздел
   «Core 12.12c»; сборка шага 09 — там же). Смотреть в игре после `start_server.bat`:
   (1) **новички на стартовых полянах** (гремлины у зала Седрика, школа магов, поляны эльфов / тёмных эльфов / орков / гномов): двое-трое
   у одного моба стоят вокруг него, а не в одной точке; к мобу бегут не «паровозом»; в debug.log — `HUNT not in a heap: …`;
   (2) новичок, которому нужен город (кончились банки): выходит с поляны пешком и читает `/unstuck` уже за её краем — в debug.log
   `TRIP ESCAPE: SoE / unstuck at … lands on this same ground` и затем `to nearest town … -> …` с точкой в деревне; строки
   `autoplay START` между `starts /unstuck` и прилётом быть не должно (вместо неё — `autoplay NOT started: the bot reads …`);
   новички (до 12) не предупреждают друг друга и не дерутся за гремлинов; (3) в городе никто не «бьёт» из мирной зоны;
   (4) **проклятое оружие** у мага: бьёт мобов мечом, не садится из-за маны, своё оружие и щит не надевает до потери меча (в debug.log
   нет `EQUIP equips <оружие>` у держателя); броню менять может; (5) **клан**: бот-вербовщик делает предложение → шёпот ему или
   любому боту его клана «согласен» / «да» / «ок» (хоть из другой локации) либо «согласен» вслух рядом → сразу в клане, ответ «Добро
   пожаловать в …», в debug.log `CLAN CONSENT of … JOINED …`; «не хочу», «да нет», «давай потом», вопрос — не принимают. После
   клан-испытания «прими в клан» — тоже сразу. Не сделано и спросить: оборванная фраза квиза («Кстати, …»); шаг в сторону в пати.
000000. **Core 12.12b (ADR-0054) — повторный замер нагрузки на живом сервере и проверка историй на 4B.** Ветка `fix/cpu-hotspots`
   (от `fix/cursed-aura-off`: в ней же H20 и ADR-0053). Гейты пройдены 12.12 при остановленном сервере (PERF TEST 525, 11 харнессов
   регресса — раздел «Core 12.12b»). Порядок: `start_server.bat` (окно 8B больше не открывается; вернуть — создать `llm\use_8b.txt`)
   → 10+ минут игры → замер: по процессам и JFR 300 с (рецепт — CLAUDE.md раздел 7, «Замер нагрузки»); в debug.log строки
   `PERF walking fields: N built, M from the cache` (ждём большую долю «из кэша») и `STORY …` (биографии, легенды, главы, воспоминания
   пишет 4B); в `llm\logs\llm_4b.log` — нет ли обрывов по таймауту. Смотреть в игре: боты не стоят (ходят в город и обратно, находят
   торговцев и кладовщиков — это `findNpc`), охотятся там же, где раньше; лаги ушли. Если 4B не успевает истории или главы хроники
   обрываются по таймауту — рычаги в разделе «Core 12.12b» (ленивые легенды, `LlmTimeoutSeconds`). Дальше по замеру: слой 2 («решил раз
   — иди много тиков») либо `AiPath`. План фантомов и готовых биографий — там же и в ADR-0054 (не начинать без квиза).
00000. **Core 12.12 (ADR-0053) — сборка и проверка ауры меча в игре.** Ветка `fix/cursed-aura-off` (в ней же — числа гейтов ADR-0052).
   После слияния в `dev`: `setup\09_build_bots.bat` (ставит H20a–c) → `start_server.bat`. В java0: «the cursed weapon aura socket (core
   hook H20) is plugged in»; в `server\game\data\aibots\life.ini` появился `CursedAura = false`. В игре: держатель Zariche / Akamanah с
   10+ убийствами — без ауры, клиент пользователя рядом с ним не падает; `CursedAura = true` + `//aibot reload` — аура появляется без
   перезахода (в java0 строка `AiCursed: life.ini CursedAura is now true - N holder(s)…`), обратно `false` — пропадает. Если клиент
   падает и при `false` — прислать `client\system\l2.log` того клиента. Долги по ходу: `console_test` (`ChatTranslitToLatin`),
   `clan_trial_test` (H19 по рабочему дереву) — см. раздел «Core 12.12».
0000. **Core 11.12c (ADR-0052) — сборка и проверка в игре; затем крафт.** PR #32 в `dev` (ветка `fix/sweep-arrows-stun-gm-cap`). Гейты пройдены
   11.12 ночью при остановленном сервере: компиляция JDK 27 — EXIT 0; `sweep_test` 46, `gm_price_test` 41, `add_cmd_test` 175; регресс
   `companion_test` 756, `walk_test` 112, `goals_lock_test` 38, `PressTest` 69, `FeudTest` 119, `SupplyTest` 147. Ревью ролью-хранителем
   инвариантов не запускалось (сверка ведущего: новые импорты ядра только в телах, все 8 мест `onItemUse` за `AiAct.canUseItems`). Порядок:
   слияние PR → `setup\09_build_bots.bat` → `start_server.bat`. В игре: `SWEPT …` в debug.log и причины `SWEEP dropped: …` (счётчики: сколько споенных убийств
   обобрано); лучник в пати идёт к трупу и возвращается к лидеру; лучники не ездят за стрелами каждые 2–3 мин; в стане бот не пьёт банки;
   Crystal D и прочее из ГМ-шопа на Рынке дешевле ГМ-шопа, `(GM cap N)` в логе; смена цены в мультиселле ГМ-шопа → `//reload multisell` +
   `//aibot reload` → новые лоты от новой цены; `//aibot add hawkeye 3`, `//aibot classes`, `//aibot`. Подтвердить у владельца допущения
   ADR-0052 (доля 75–95 %; свип ждёт при любом бое AiCombat). Затем **задача «Крафт»** (квиз 11.12: отдельно): разбор суточного лога аналитиком
   (цели и чего им не хватает, рецепты бижи — откуда берутся и куда уходят, цены материалов против дохода бота), квиз по цифрам. Долги: покупки
   у NPC по ценам KB против живого ГМ-шопа; `AiShots` и `AiTrip._salePrice` без потолка ГМ-шопа; `AiReflex.java` 1 079 строк — делить.
000. **Границы зон на карте + NPC-входы — сборка и проверка; очередь улучшений** (ADR-0045/0046/0047/0048/0049). Сделано и УЖЕ У ВЛАДЕЛЬЦА:
   граф установлен, `-Prune` прогнан (откаты: `backup\routes_20261211\`, `tools\reach_test\run_prune_undo.ps1`), ходьба + карта этапа 1 собраны
   владельцем 11.12 днём (гейты: walk 112, press 69, feud 119, companion 756) — проверка в игре по списку ниже ещё ЗА НИМ. НОВОЕ, на сервер НЕ
   собрано: (а) ADR-0048 (день 2) — области мира из `zonename-e.dat` (`kb\zone_names.json`, генератор `kb\tools\kb_zone_names.py`, харнесс
   `tools\map_zones_test\check.py` — ALL OK 3861) + мирные зоны из ZoneManager (`AiMapZones.java`, `/api/regions`, `/api/peace`) + слои
   «Области (контуры мира)» и «Мирные зоны» (вкл. по умолчанию); (б) ADR-0049 (день 3) — NPC-входы в планировщике: нога ENTER (154 встроенные
   связи гидов Печатей), `kb\route_links.json`, гость `AiSignsDungeon.guestEnter`/`guestWatch`, вердикт `VIA_ENTRANCE` верификатора (гейты:
   route_links 73, signs 70, map_zones 3861, компиляции EXIT 0; находки ревью исправлены на приёмке — ADR-0049; CHANGELOG день 3);
   (в) ADR-0051 (вечер 1) — карта: подсветка области под курсором (заливка 12 % + имя у мыши) и отдельный слой «Мобы зон охоты (подписи)»
   (только map.js/css; жалоба «областей не видно» была из-за сборки 13:05 на сервере — лечится этой же пересборкой и Ctrl+F5);
   (г) ADR-0050 (вечер 2) — лаг-инцидент: дедлок AiGoals починен чтением без замка (GOALS LOCK TEST 38; на старом коде FAILED 9 из 38),
   `start_server.bat` отказывается от второго запуска (живой файл уже заменён, шаблон — в шаге 02; SetupFilesTest 226), `java.cfg` → 6g/3g.
   Порядок: при остановленном сервере `setup\09_build_bots.bat`
   → `start_server.bat`; после — ОДИН полный `tools\reach_test\run.ps1` на свободной машине (записать `viaEntrance=N` и новый fail; меньше
   87 зон) и один `--prune` при остановленном сервере (тупики внутри катакомб законно станут STALE).
   Проверка лаг-фиксов: игра на ОДНОМ сервере — логин и клики без задержек (92 с загрузки мира — норма нового графа); второй запуск
   `start_server.bat` при живом сервере — отказ «SERVER IS ALREADY RUNNING»; в окне сервера «using … of 6144 MB»; сумки персонажа Admin
   проверить после коллизии двух серверов 11.12 (SEVERE Duplicate entry при сохранении предметов).
   Смотреть в игре (ходьба, с первой сборки): пати веером, не паровозиком; боты не стоят друг в друге (шаг вбок); траектории без прямых
   углов, два бота на одном ребре — разными нитками; боты у Руны (регион 21_16); дороги в Giran Harbor; меньше «NO WAY» в debug.log;
   загрузка `routes.json` 24,6 МБ при старте. В браузере (`http://127.0.0.1:8787/`): подписи и контуры, слой «Граф дорог» на зумах
   (счётчик «N из M»); после новой сборки — контуры и подписи областей (Dragon Valley и т.д.), полигоны мирных зон у всех городов,
   выключение слоёв галочками; после пересборки вечера — наведение на область: лёгкая заливка и имя у курсора, чекбокс «Мобы зон охоты
   (подписи)» гасит только подписи зон. NPC-входы в игре: бот с квестовым шагом внутри катакомбы идёт к гиду и входит (лог
   `AiSigns: … entered … as a guest`), при смене периода гость выходит сам; смотреть особо (ADR-0049 «Известное
   ограничение»): бот, которому вход закрыт (не та сторона), не должен крутиться у гида в петле «план → FAILED» —
   если видно, чинить квизом. Долг: `AiMove` 2 377 / `AiHunt` 3 561 / `AiGroup` 1 895 /
   `AiMap` 1 037 / `map.js` ~2 300 / `AiJourney` 1 186 / `AiSignsDungeon` 805 / `AiGoals` 1 772 строк — за лимитом ~800, делить по доменам отдельной задачей;
   `AiTrip._trip` и `AiGoals._assistResting` читаются для чужого бота без volatile (дедлока нет, устаревшая видимость) — поправить при ближайшей правке
   (`AiMapZones` — первый отрезанный кусок карты); документы прототипа лаунчера ссылаются на сдвинувшиеся строки `AiMap.java` (±6).
   Затем очередь: связи корабль/нырок в `route_links.json` (Primeval, Devil's Isle, Eva — типы в формате уже есть), Pagan Temple (вход по
   Visitor's Mark — квестовое условие), лимиты AiLearned с индексом по регионам и причиной в ловушках, разбор наземных дыр: Шутгарт (8 зон),
   эльфийская стартовая (5); вода/кислород — отдельный квиз; карта, этап 2 — непроходимость/рельеф из геодаты («блюрчик»), этажи-срезы
   (владелец 11.12: механизм просмотра этажей и лестниц проработать «красиво и удобно», способ выбора — 3D-клик или иначе — обсудить с ним),
   подземные области (zTop < 25000 из `zone_names.json` — катакомбы, некрополи, этажи ToI), слой провалов верификатора, слой квестовых
   цепочек (просмотр, без редактирования), подложка мини-карт городов (`towns` в `zone_names.json`; у Rune Township точка в соседнем
   квадрате — рисовать по x/y, не по квадрату); точечное уплотнение сетки 1000 в проблемных местах — после взгляда в игре.
00a. [x] **Русский чат (шаг 26) — проверено в игре владельцем копии 16.12** («чат заработал»): новый мир, `ChatTranslitToLatin = False`, боты
   пишут кириллицей. Не проверены отдельно: пустоты в русских окнах сервера, выключение кнопкой. Как проверялось (ADR-0043, ARCHITECTURE
   18zzm, ветка `fix/26-client-ru`): клиент уже пропатчен — зайти, русская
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
   закрыты; клон пересобирается из закоммиченных исходников слоя (`source_dirty: false`) перед push ветки. 10.12 (пятый заход, ADR-0073):
   шаг 24 сам зовёт шаг 27, когда нет Python 3.10+; памятка говорит, где смотреть версию расширения; гайд `docs\layer_guide.pdf` — проверка
   у автора на машине без Python и с ним (пункт [~] «10.12 — инструкция по установке» и «Проверка (автор)» в разделе «Слой правил»).
   11.12 (ADR-0029, дополнение): Claude Code в VS Code сам предлагает поставить слой (`CLAUDE.md` раздел 1, п. 0а, и раздел 7) и обновить его
   по строке старта сессии, предложения автора собирает его `/close-session` (`-Propose`) — проверка: первая сессия коллеги в VS Code после
   вливания ветки в `dev` либо чистая копия `dev` в виртуалке владельца (пункт [~] «11.12 — установка и синхронизация» в разделе «Слой правил»).
0. **Python для шага 12 — шаг 27 (ADR-0071)** — проверка на ПК без Python (раздел «Python для шага 12», «Проверка»): владелец или тестер.
0. [ ] **Обновление и возврат в виртуалке без старой сборки** (план 15.12; чистая установка `main` / `stage` падает на шаге 4 — в них нет
   закрепления ядра, а рабочая старая сборка только у владельца дома). Старую установку делает сам мастер: (1) стоит ветка возврата, мир
   хотя бы раз запускался — снимок; (2) мастер → «9. Обновление» → «Стабильная»: файлы и сборка `main` на уже закреплённом ядре (набор
   крючков 09 у `main` и ветки возврата одинаков, сверено 15.12), старт мира — снимок «стоит main»; (3) из `main` её же старым шагом 23 на
   ветку возврата — этим путём пойдёт игрок после вливания: шаг 23 принимает только `main` / `stage` / `dev`, поэтому на время проверки в форке
   лежит ветка `dev` = ветка возврата, в `cmd`: `set PATH=<проект>\tools\git\cmd;%PATH%` (старый шаг ищет Git только в PATH), затем
   `setup\23_update.bat -Branch dev -RepoUrl <адрес форка>`; (4) ещё раз «Стабильная» — теперь это git-копия, мастер обязан показать окно
   «более старая версия» и сделать копию мира. На каждом переходе: `SETUP 23 FINISHED`, `SETUP 09 FINISHED`, `Server loaded`, число в строке
   `restored N bot(s)` не уменьшилось. Большой живой мир и вход клиентом проверены дома 16.12 (ниже).
   **15.12, шаг (2) — переход прошёл** (слова владельца: «сервер пересобрался без ошибок», «сервер запустился, но там чистое и пустое»;
   логов агент не видел). Мир пуст, кроме спутницы Claude: её создаёт первый старт сервера и в `main`, и в ветке возврата
   (`AiBotManager.ensureCompanion`), других ботов без ГМа в игре не завести. Поэтому сохранность мира здесь проверяется на ней одной: со
   второго старта — `restored 1 bot(s)`, и после переходов число то же. После перехода мастер `main` просит установить Git и не показывает кнопок веток — ожидаемо: `main` ищет Git только в PATH, а MinGit
   лежит в `tools\git` (ADR-0064, «Компромисс»). Найдено по коду: предупреждение об этом (`q_upd_nogit`) мастер не показывает как раз новичку —
   при установке из ZIP `Add-L2GitLost` выходит сразу (`$Upd.Zip`), а вершины веток ещё не скачаны; остаётся только строка `WARNING` в
   `23_update.log`. Пробел закрывается сам, когда шаг 28 дойдёт до `stage` и `main`: выпускать их сразу вслед за вливанием в `dev`. Чинить ли
   текст до этого — решение владельца (квиз).
   **16.12 — обновление живого мира на домашнем ПК владельца прошло** (слова владельца; логов агент не видел; командой
   шага 23 или через ZIP — не уточнялось): цель — временная `dev` форка `45fe00f` (= `83a88da` ветки возврата + служебный коммит номера
   `2026.12.15`), без PR #42.
   Отмечено владельцем: `restored N bot(s)` равно числу строк `active.txt` до обновления; вход клиентом, мир прежний; боты ходят и
   отвечают, рейты и цены прежние; мастер показывает «dev · актуально», кнопки MariaDB нет. Временная `dev` в форке удалена 16.12 (квиз).
   **Не проверено:** шаги (3) и (4) в виртуалке — возврат на старую версию и обратно; после вливания ветки в `dev` шаг (3) идёт без
   `-RepoUrl`, из основного репо. Живой мир на «Стабильную» не переводить.
   **Домашний ПК до вливания этой ветки в `dev` не обновлять:** PR #42 влит 16.12, мастер сверяется с `dev` основного репо и уже предлагает
   «обновление» без ветки возврата — шаги 27–29 и части мира из неё пропадут с диска. Коммита `45fe00f` в основном репо не будет: следующий
   переход напишет в лог «return to an older (or another) version: 1 commit(s)» — это он, норма.
   **PR #42 автора влит 16.12** (`306ae26`, `origin/dev` `04f551a`, версия `2026.12.16`) и взят в эту ветку: (а) наши ADR-0061–0063 сдвинуты в
   0071–0073 отдельным коммитом (`fa4c393`); (б) слияние `00b7ef1`, конфликты — только `docs\CHANGELOG.md` и `docs\STATUS.md`; (в) три новых
   файла мира разложены по частям (квиз 16.12, ADR-0021, дополнение 16.12 (2)); (г) проверки и их числа — `docs\CHANGELOG.md`, запись 16.12.
   Чистая сборка шагом 09 на слитом дереве — НЕ ПРОВЕРЕНО (квиз 16.12: компиляция модуля и харнессы; сборка — при первом обновлении
   домашнего ПК или в виртуалке). Папку `sync\2026-12-15` (данные сервера автора) на живой мир владельца не ставить: сотрёт его дороги.
   Дальше: push и PR в `dev` — отдельным словом владельца; после вливания — домашний ПК и шаги (3), (4) в виртуалке.
0. [~] **Русский чат (шаг 26) — кнопка в мастере** (слово владельца копии 16.12; ADR-0043, дополнение; `docs\CHANGELOG.md`). Сделано: шаг
   «Клиент» показывает состояние и кнопку «Включить русский чат» / «Выключить русский чат». **Проверить:** закрыть игру → мастер → шаг 7 →
   кнопка → `SETUP 26 FINISHED` → войти, русская раскладка, писать в чат (пункт 00a). На рабочем ПК владельца копии патч ещё не стоит:
   `nwindow.dll` стоковый, `l2font-r.utx` в клиенте есть. Откуда брать `l2font-r.utx` —
   ответ автора 16.12: он есть в русификаторе и уже вшит в клиент. **Открыто, решает автор:** порядок проверок шага 26 — `Localization.ini` сверяется и пишется после правки `nwindow.dll`; копии в
   `client\backups\ru_font` шаг не проверяет (мастер проверяет их сам).
0. [ ] **Шаг 23: повтор после сорванного обновления может отказать** (найдено чтением кода 16.12, запуском не проверено).
   `Test-L2OwnCommits` (`setup\23_update.ps1`) не считает своими коммиты прошлой скачанной вершины, но помнит её только до следующей
   загрузки. Если прежней вершины нет в новой (ветку переписали; `dev` была из форка) и запуск сорвался уже после загрузки (правки в
   файлах, запущенный сервер), повтор видит старую вершину «своей работой»: «Local branch dev has commits of its own». Файлы целы.
   Чинить — квизом: сверять и с записью `23_update_before.txt` (`after=`); проверка — случай в `UpdateTest`.
0. **Git и MariaDB ставит проект — шаги 28 и 29 (12.12, ADR-0064, ADR-0065)** — проверка в виртуалке VMware со снимком «чистая система»
   (клиент игры в виртуалке не запускается — владелец 15.12: там проверяется установка и старт мира, строка `Server loaded in … seconds`;
   вход в игру — на обычном ПК. Шаги клиента и код сервера ветка возврата не меняла, сверено с `dev` 15.12)
   (разделы «Git ставит проект — шаг 28» и «MariaDB ставит проект — шаг 29», «Проверка»); на рабочем ПК владельца шаги 28 / 29 не запускать.
   Главный открытый вопрос — пускает ли root MariaDB с пустым паролем после тихой установки без `PASSWORD` (иначе основной путь — шаг 02a,
   вопрос возвращается владельцу, ADR-0065 «Компромисс»). 14.12: шаг 28 больше не ставит Git в систему — переносной MinGit 2.56.1 в
   `tools\git` (раздел «MinGit в папке проекта — шаг 28», его «Проверка» (1)–(5) заменяет проверку Git раздела 12.12; коммит `f01c243`).
   Перед PR: номера ADR и шагов сверить со свежим `dev` и сдвинуть свои (квиз 11.12). Сверка при закрытии 12.12 (`origin/dev` `9112777`,
   версия 2026.12.12.4): у автора ADR-0044…0057 — заняты наши 0044, 0045, 0046 (Python, шаг 9 мастера, гайд слоя) и 0056, 0057 (Git, MariaDB);
   шаги у автора — до 26, наши 27, 28, 29 свободны. 14.12 (`origin/dev` `50acb6b`, версия 2026.12.13; у автора ADR-0044…0060) — наши
   сдвинуты в ADR-0061…0065 отдельным коммитом до слияния `dev`; шаги у автора — по-прежнему до 26.
0. **Мастер, шаг «Голос и спутники» (ADR-0072; с 14.12 — шестой, под «5. Нейросеть», коммит `e69a464`)** — проверка в окне мастера
   и в игре (раздел «Мастер: шаг 9», «Проверка»; 14.12 — и порядок шагов: «6. Голос и спутники» под «5. Нейросеть», «9. Обновление» внизу): движки,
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
0. **Порядок работ в ветке `feature/return-to-older-branch` (05.12, обновлено 14.12; в `origin` — `e69a464` от 14.12, в форке — `47c4152` от 12.12;
   14.12 в ветку влит свежий `dev` `50acb6b` — слияние `0e9ab67`, затем части мира `a882146`, MinGit `f01c243`, порядок шагов мастера `e69a464`):**
   (1) владелец — проверка возврата дома (пункт «Возврат на старую ветку» ниже, «Проверка дома»; шаг 1 — последний коммит ветки на 11.12 или
   новее; перед шагом 0 — какая версия стоит дома: переход «старая версия → `dev`» со сборкой до 03.12 не проверялся; план 11.12 — чистая
   установка и обновление в виртуалке VMware со снимками «чистая система» и «стоит старая ветка», заодно время шагов на старом железе), тестер —
   шаги ADR-0027 (пункт выше); (2) после проверки — PR ветки в `dev` (перед ним — свежий `dev` в ветку, сверка своих номеров ADR и шагов
   с занятыми в `dev` — квиз 11.12, «Журнал решений»; харнессы); в PR коллега подтверждает ответы ADR-0022 (10.12) и ставит слой (Claude Code
   в VS Code предложит сам, п. 0а; ручной путь — `docs\layer_guide.pdf`); (2а) после вливания — этап 1а номеров формата отдельным
   PR (пункт «Этап 1а», первым шагом — разведка писателей `data\aibots`); (3) настройки
   сервера в мастере, первая версия (квиз 05.12, «Журнал решений»: рейты опыта и SP, адена и дроп, цены профессий; окно в мастере,
   чтение и запись — отдельным шагом `setup\NN_*`, номер 30 или дальше: 24 — слой правил, ADR-0029, 25 — голос спутников, ADR-0037, 26 — русский чат, ADR-0043, 27 — Python, ADR-0071, 28 — Git, ADR-0064, 29 — MariaDB, ADR-0065), телепорты — второй версией. Крючок H17
   сборку 09 при переходе собранной `dev` на `main` / `stage` больше не ломает: в `dev` он стал розеткой H17a–b без имён модуля (Core 04.12c,
   PR #14); общий фикс долга #17 (шаг 09 / 23 возвращает файлы ядра с крючками к исходным) — пункт «Долг #17» ниже.
0. **Спутники, правки по второму запуску — проверка в игре** (блок «Правки по второму запуску — сделано 10.12»; ADR-0039; ARCHITECTURE 18zzk; ветка
   `feature/companion`, не закоммичено на 10.12; гайд — `docs\companion_guide.html`, разделы 5, 6, 9, 11, 12, 14). Порядок: шаг 09 выполнен 10.12 в 09:29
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
   `docs\companion_guide.html`, разделы 13, 14). Сборка — см. пункт выше (шаг 09 от 09:29 включает этап 3). В java0 при старте — нет WARNING о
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
   `docs\companion_guide.html`, раздел «первый вечер по шагам»). Порядок: шаг 09 (выполнен 09.12 в 21:43 — `SETUP 09 FINISHED`, в `server\` новый jar,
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
0. (12.12: закрыто решением ADR-0054 — 8B выключена по умолчанию, истории на 4B; рычаг (в) принят целиком. Остаётся счётчик очереди
   историй по типам — см. п. «Core 12.12b» в начале списка.) **Очередь фоновой модели (8B) при 436 ботах** — замер 01.12 по `llm\logs` (последние 1 / 3 ч прогона с 15:27): 4B (чат) ~400 ответов/ч, занята 17 %, 1,6 с на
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
