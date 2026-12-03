# Приложение 2. Игровой сервер, база данных, сохранения

К разделам 3 и 4 основного отчёта [LAUNCHER_PROJECT_AUDIT.md](../LAUNCHER_PROJECT_AUDIT.md).
Пути ядра — от `L2J_Mobius\L2J_Mobius_CT_0_Interlude\`. Файлы `Database.ini` не открывались (секрет): всё о базе
взято из скриптов и исходников ядра.

## 2.1. Сборка и происхождение

| Факт | Статус | Источник |
|---|---|---|
| Сервер — L2J Mobius, ветка `L2J_Mobius_CT_0_Interlude` (GPLv3), sparse-клон с `gitlab.com/MobiusDevelopment/L2J_Mobius` | ПОДТВЕРЖДЕНО | `README.md:7, 132`; `setup\01_setup.ps1:76-86` |
| Автор проекта проверял крючки на коммите `a4c31517` (2026-10-27); на этой машине собрана голова `3e98dd3b` (2026-11-30). Коммит скриптом **не закреплён** | ПОДТВЕРЖДЕНО | `CLAUDE.md`, `docs\STATUS.md:3269`, `docs\CHANGELOG.md` |
| Java: `source="27" target="27"`, требуется JDK ≥ 27; JDK — Eclipse Temurin 27, переносной, в `tools\jdk-27.0.1.1+4` (скачивает шаг 01, в систему не ставится) | ПОДТВЕРЖДЕНО | `java\..\build.xml:57, 70`; `setup\01_setup.ps1:43-50` |
| Система сборки — Apache Ant 1.10.15 (переносной, `tools\apache-ant-1.10.15`); команда `ant -f build.xml`, цель по умолчанию `cleanup` (цепочка `checkRequirements → init → compile → jar → adding-core → adding-datapack → adding-readme → cleanup`) | ПОДТВЕРЖДЕНО | `build.xml:3, 47-138`; `setup\01_setup.ps1:99`; `setup\09_build_bots.ps1:162` |
| Итог сборки — `L2J_Mobius\build\L2J_Mobius_CT_0_Interlude.zip` с `LoginServer.jar`, `GameServer.jar`, `DatabaseInstaller.jar`, конфигами и датапаком; шаг 02 распаковывает его в `server\` | ПОДТВЕРЖДЕНО | `build.xml:92, 107, 127`; `setup\02_database.ps1:16, 48` |
| Модуль ботов встраивается в ядро на этапе сборки (шаг 09): исходники копируются в `java\org\l2jmobius\gameserver\aibots`, в ядро вставляются крючки H1–H14 | ПОДТВЕРЖДЕНО | `setup\09_build_bots.ps1:37-127` |

## 2.2. Запуск

Login Server и Game Server — два отдельных процесса Java. Запускатели пишет шаг 02
(`setup\02_database.ps1:169-191`); в git их нет (`.gitignore`: «запускатели с путями конкретного ПК»).

```bat
:: run\game.bat (run\login.bat — то же с LoginServer.jar и папкой server\login)
@echo off
title L2 Game Server
cd /d "%~dp0..\server\game"
set /p JAVA_OPTS=<java.cfg
:start
"D:\L2Offline\tools\jdk-27.0.1.1+4\bin\java.exe" %JAVA_OPTS% -jar ..\libs\GameServer.jar
if %ERRORLEVEL%==2 goto start
echo.
echo Server stopped with exit code %ERRORLEVEL%. Logs: %CD%\log
pause
```

| Параметр | Значение | Источник |
|---|---|---|
| Рабочая папка | `server\game` / `server\login` (обязательно: все пути сервера и модуля ботов относительные — `./config`, `data/aibots/…`, `log/`) | `run\game.bat:3`; `AiBotManager.java:49` |
| Главный класс | `org.l2jmobius.gameserver.GameServer` / `org.l2jmobius.loginserver.LoginServer` (в манифесте jar) | `build.xml:89, 104` |
| Аргументы JVM, игра | `-server -Dfile.encoding=UTF-8 -Djava.util.logging.manager=org.l2jmobius.log.ServerLogManager -Dorg.slf4j.simpleLogger.log.com.zaxxer.hikari=warn -XX:+UseZGC -Xmx12g -Xms2g` | `server\game\java.cfg:1` |
| Аргументы JVM, логин | `-server -Dfile.encoding=UTF-8 -Dorg.slf4j.simpleLogger.log.com.zaxxer.hikari=warn -XX:+UseZGC -Xms128m -Xmx256m` | `server\login\java.cfg:1` |
| Код выхода 2 | перезапуск: `.bat` возвращается на метку `:start` | `run\game.bat:7`; `java\..\gameserver\Shutdown.java:158` |
| Общий запуск | `start_server.bat`: модели (если установлены) → `run\login.bat` → пауза 5 с → `run\game.bat` | `start_server.bat:2-5` |
| Окно сервера | кроме консоли у обоих серверов открывается **окно Swing** (`EnableGUI = True`), в нём меню Shutdown / Restart / Abort | `server\game\config\Interface.ini:8`, `server\login\config\Interface.ini:8`; `java\..\gameserver\ui\Gui.java:130-182` |

Все строки таблицы — ПОДТВЕРЖДЕНО.

## 2.3. Порты и интерфейсы

| Порт | Кто слушает | Интерфейс | Ключ | Источник |
|---|---|---|---|---|
| 2106 | Login Server — вход клиентов | `0.0.0.0` (все интерфейсы) | `LoginserverHostname`, `LoginserverPort` | `server\login\config\Server.ini:19, 22`; лог: `Login client listener started on 0.0.0.0:2106` |
| 9014 | Login Server — связь с Game Server | `127.0.0.1` | `LoginHostname`, `LoginPort` | `server\login\config\Server.ini:28, 32`; `server\game\config\Server.ini:19, 23` |
| 7777 | Game Server — игровые клиенты | все интерфейсы (сокет привязан только по порту) | `GameserverHostname = 0.0.0.0`, `GameserverPort` | `server\game\config\Server.ini:29, 32`; `java\..\gameserver\GameServer.java:445` |
| 8787 | редактор карты дорог (HTTP, внутри Game Server) | только loopback | `MapPort` в `life.ini` (0 = выключен) | `src\aibots\AiMap.java:88`; `server\game\data\aibots\life.ini:39` |
| 8080 | модель чата (`llama-server`) | `127.0.0.1` | `--port` в `llm\run_4b.bat`, `ChatUrl` в `life.ini` | `llm\run_4b.bat:20` |
| 8081 | фоновая модель (`llama-server`) | `127.0.0.1` | `--port` в `llm\run_8b.bat`, `LifeUrl` в `life.ini` | `llm\run_8b.bat:17` |
| 3306 / 3307 | MariaDB | по настройке службы | строка `URL` в `Database.ini` | `setup\02_database.ps1:98-103, 158-160`; `setup\18_db_port.ps1` |

ПОДТВЕРЖДЕНО. **Замечание безопасности:** порты 2106 и 7777 слушают на всех интерфейсах, а логин-сервер создаёт
аккаунт по первому входу (`AutoCreateAccounts = True`, `server\login\config\Server.ini:77`). `SECURITY.md:13`
утверждает, что наружу ничего не открыто, — для сервера игры это неверно. ПРЕДЛОЖЕНИЕ: для одиночной игры ставить
`LoginserverHostname = 127.0.0.1` и проверить привязку игрового порта — ТРЕБУЕТ ПРОВЕРКИ (сокет игры создаётся без
адреса).

## 2.4. Готовность сервера

Фактическая последовательность из `server\game\log\java0.log` (запуск 2026-12-01, 436 ботов):

| Время | Строка лога | Смысл |
|---|---|---|
| 10:28:22 | первая строка (`Network Config …`) | процесс стартовал |
| 10:28:26–27 | `Database: HikariCP pool initialized successfully.` / `Database: Initialized with a valid connection.` | база доступна |
| 10:29:55 | `GeoEngine: Loaded 139 regions.` | геодата загружена (~28 с) |
| 10:30:33 | `SevenSignsGuides: spawned …`, `LiveServer: spawned 64 service NPCs …` | скрипты датапака загружены |
| 10:30:51 | `AiMap: the route map editor is at http://127.0.0.1:8787/ …` | редактор карты поднят |
| 10:30:57 | `AiBotManager: initialized, restored 436 bot(s).` | боты в мире |
| 10:30:58 | `GameServer: Started, using 2346 of 12288 MB total memory.` / `GameServer: Server loaded in 161 seconds.` | загрузка завершена |
| 10:30:58 | `LoginServerThread: Registered on login as Server 2: …` | **сервер виден клиенту** |

- Порт игры открывается **после** строки `Server loaded in …` (`GameServer.java:441-447`). ПОДТВЕРЖДЕНО.
- Признак готовности для лаунчера: строка `Registered on login as Server` в логе игры (или успешное TCP-соединение
  с 7777 после неё). Логин готов раньше: `Login client listener started on 0.0.0.0:2106` (через ~8 с после старта).
- Время загрузки с 436 ботами — 161 с (замер один); README называет «минуту-две» для первого запуска без ботов.
- Сбой порта логина — строка `FATAL: Login client listener could not be started …` и выход
  (`java\..\loginserver\LoginServer.java:230, 246-247`).

## 2.5. Корректная остановка

| Способ | Что происходит | Статус | Источник |
|---|---|---|---|
| Команда GM в игре `//server_shutdown <сек>` (`//server_restart`, `//server_abort`) | обратный отсчёт с объявлениями → сохранение → выход с кодом 0 (рестарт — код 2) | ПОДТВЕРЖДЕНО | `dist\game\data\scripts\handlers\chat\commands\admin\AdminShutdown.java:42-81`; `Shutdown.java:150-158, 175-229` |
| Меню окна сервера (Swing): Shutdown / Restart / Abort; закрытие этого окна — вопрос «Shutdown server immediately?» → отсчёт 1 с | то же | ПОДТВЕРЖДЕНО | `gameserver\ui\Gui.java:130-182, 347-349` |
| Завершение процесса штатно (сигнал) | JVM запускает shutdown hook → те же действия сохранения | ПОДТВЕРЖДЕНО кодом | `GameServer.java:400`; `Shutdown.java:126-132` |
| Закрытие окна консоли крестиком | hook зарегистрирован, но Windows даёт процессу консоли ограниченное время на завершение, а сохранение включает `Thread.sleep(5000)` — успеет ли оно, неизвестно | ТРЕБУЕТ ПРОВЕРКИ | `Shutdown.java:538` |
| `taskkill /F`, `Stop-Process -Force`, завершение Job Object | hook **не выполняется**: данные с последнего автосохранения теряются | ПРЕДПОЛОЖЕНИЕ (общее поведение JVM) | — |
| Telnet или иной внешний канал управления | нет | НЕ РЕАЛИЗОВАНО | поиск `Telnet` по ядру — 0 совпадений |

Порядок сохранения при остановке (`Shutdown.java:340-441`, ПОДТВЕРЖДЕНО): оффлайн-торговцы → все персонажи
(`disconnectAllCharacters` — боты тоже обычные `Player`) → остановка таймеров и пула потоков → отключение от логина →
`saveData()` (Семь Печатей, рейд- и гранд-боссы, Олимпиада, герои, кланы, проклятое оружие, манор, переменные
скриптов, предметы на земле) → пауза 5 с → закрытие пула базы → (если включено) дамп базы → строка
`The server has been successfully shut down in N seconds.`

Модуль ботов своего обработчика остановки **не имеет** (поиск `shutdown` в `src\aibots` — только остановка
HTTP-пула карты, `AiMap.java:114`). Его файлы пишутся по ходу работы (приложение 3, раздел 3.5): при убийстве
процесса теряется до 60 с изменений памяти ботов. ПОДТВЕРЖДЕНО.

Периодическое сохранение: `CharacterDataStoreInterval = 15` (минут; `server\game\config\General.ini:187`),
`UpdateItemsOnCharStore = True` (`:197`). То есть при жёстком завершении игрок теряет до 15 минут прогресса.
ПОДТВЕРЖДЕНО (значение), ПРЕДПОЛОЖЕНИЕ (объём потери).

**Вывод для лаунчера:** безопасного способа остановить сервер «снаружи» сейчас нет — только через игру (GM) или
окно Swing. Нужен канал команды остановки (см. приложение 8, раздел 8.3).

## 2.6. Административные интерфейсы

1. **Команды GM `//aibot …`** — обработчик `AiBotManager.AdminAiBot` (`src\aibots\AiBotManager.java:2111-2546`),
   справка — `docs\aibot_guide.md`. Подкоманды: `spawn`, `despawn`, `list`, `goto`, `recall`, `populate`, `roster`,
   `wipe confirm`, `reload`, `translit`, `debug …`, `kb`, `web`, `guide`, `bio`, `career`, `strategy`, `chronicle`,
   `talk`, `fight`, `routes`, `rdbg`, `map`, `panel`, `skill`, `classes`, `ssq`, `signs`, `tactics`, `crestref`,
   `clanlevel`, `doorpacket`, `smiths`, `craftlab …`. Доступ — уровень 100 (`AdminCommands.xml`, шаг 10). ПОДТВЕРЖДЕНО.
2. **Панель GM в игре** — домашняя страница доски Alt+B у персонажа с правами (`AiPanel`): боты, инвентарь, кланы,
   осады, Рынок. ПОДТВЕРЖДЕНО (`java0.log`: `AiPanel: the GM panel is the GMs' Alt+B home page …`).
3. **Веб-интерфейс редактора карты** `http://127.0.0.1:8787/` (`src\aibots\AiMap.java:179-233`): принимает только
   `Host: 127.0.0.1 / localhost`, запросы на изменение требуют заголовок `X-AiMap: 1`. Чтение: `/api/meta`,
   `/api/graph`, `/api/bots`, `/api/zones`, `/api/npcs`, `/api/doors`, `/api/teleporters`, `/api/learned`,
   `/api/problems`, `/api/edits`, `/api/height`, `/api/siege…`; изменение: `/api/check`, `/api/fix`, `/api/plan`,
   `/api/edits/add|delete`, `/api/learned/delete`, `/api/problems/delete`, `/api/gm/teleport`,
   `/api/siege/posts/…`. ПОДТВЕРЖДЕНО. Это единственный готовый программный интерфейс к работающему серверу;
   команд остановки, состояния сервера и управления ботами в нём нет.
4. **Команды ядра** `//reload <тип>` (в том числе `//reload config`), `//server_shutdown` — стандартные Mobius.

## 2.7. База данных

| Вопрос | Ответ | Статус | Источник |
|---|---|---|---|
| СУБД | MariaDB; проверено с 12.x (на этой машине 12.3.4). Любая другая версия и MySQL — «работает по протоколу, не проверялось» | ПОДТВЕРЖДЕНО | `setup\19_find_mariadb.ps1:82-91`; `docs\STATUS.md:3274` |
| Способ запуска | **системная служба Windows**, установленная пользователем из MSI. Проект СУБД не ставит и не запускает; portable-режима нет | ПОДТВЕРЖДЕНО | `setup\02_database.ps1:62`; `README.md:19` |
| Инициализация | шаг 02: `CREATE DATABASE IF NOT EXISTS l2jmobiusinterlude` (utf8mb4), пользователь `l2bot@localhost` с правами только на эту базу, импорт всех `server\db_installer\sql\{login,game}\*.sql` (101 таблица) | ПОДТВЕРЖДЕНО | `setup\02_database.ps1:18-19, 113-146` |
| Пароли | root вводит пользователь (не сохраняется); пароль `l2bot` — случайные 24 символа, хранится только в `server\{login,game}\config\Database.ini` (REDACTED) | ПОДТВЕРЖДЕНО | `setup\02_database.ps1:86-111, 153-163` |
| Файлы базы | каталог данных MariaDB вне проекта (по умолчанию `<папка MariaDB>\data`); скрипты его не определяют | ТРЕБУЕТ ПРОВЕРКИ | `setup\19_find_mariadb.ps1:76` |
| Пул соединений | HikariCP; ключи `Driver`, `URL`, `Login`, `Password`, `MaximumDatabaseConnections` (по умолчанию 10), `BackupDatabase`, `MySqlBinLocation`, `BackupPath`, `BackupDays` | ПОДТВЕРЖДЕНО | `java\..\commons\database\DatabaseFactory.java:66-95`; `commons\config\DatabaseConfig.java:49-58` |
| Остановка базы | проект базу не останавливает (служба живёт сама). При остановке сервера пул закрывается штатно | ПОДТВЕРЖДЕНО | `Shutdown.java:426` |

## 2.8. Где хранятся данные игры

**В базе MariaDB** (ПОДТВЕРЖДЕНО, `server\db_installer\sql\`): аккаунты (`accounts`, `account_data`), персонажи
(`characters`, `character_skills`, `character_quests`, `character_shortcuts`, `character_subclasses`,
`character_variables`, `character_hennas`, `character_recipebook`), предметы (`items`, `item_variables`), питомцы
(`pets`), кланы (`clan_data`, `clan_privs`, `clan_skills`, `clan_wars`, `crests`), замки и осады (`castle`,
`siege_clans`), холлы (`clanhall`, `auction`), Семь Печатей (`seven_signs*`), Олимпиада и герои (`olympiad_*`,
`heroes`), боссы (`grandboss_data`, `raidboss_spawnlist`), глобальные переменные (`global_variables`), предметы на
земле (`itemsonground`). Персонажи ботов лежат в тех же таблицах на аккаунтах `aibot_*`
(`src\aibots\AiBot.java:70`).

**В файлах `server\game\data\aibots\`** (ПОДТВЕРЖДЕНО, подробнее — приложение 3): личность и память ботов
(`memory\<бот>.json`, 436 файлов), хроника мира (`chronicle.json`), кланы ботов (`clans.json`), Рынок
(`market.json`), долги (`debts.json`), выученные дороги (`learned_routes.json`, `route_problems.json`,
`route_edits.json`), список ботов (`active.txt`), настройки (`life.ini`, `debug.ini`, `agent.ini`, `synonyms.txt`).

**Нельзя перезаписывать при обновлении** (ПОДТВЕРЖДЕНО / ПРЕДЛОЖЕНИЕ):

| Что | Почему |
|---|---|
| база `l2jmobiusinterlude` | весь прогресс игрока и ботов; шаг 02 с `-Reimport` стирает аккаунты |
| `server\{login,game}\config\Database.ini` | пароль базы; новая распаковка сервера его затрёт |
| `server\game\config\*.ini`, `server\game\java.cfg` | выставленные рейты, правила, память |
| `server\game\data\aibots\` целиком, кроме `kb\` и `map\` | память, кланы, рынок, настройки ботов |
| `server\login\config\hexid.txt` | идентификатор регистрации игрового сервера на логин-сервере (секрет) |
| `client\system\interface.xdat`, `WindowsInfo.ini`, копия в `client\backups\board\` | правка окна Alt+B и её оригинал |
| системный `hosts` | строки проекта с маркером `# L2_Bot_Build local server` |

Что обновлять **можно** (перезаписывается штатно шагом 09): `server\libs\GameServer.jar`, `LoginServer.jar`,
`server\game\data\aibots\kb\*.json`, `server\game\data\aibots\map\`, файлы датапака из `src\datapack`.

## 2.9. Резервные копии и восстановление

| Что есть | Статус | Источник |
|---|---|---|
| Копии jar при каждой сборке — `server\libs\backup_<дата_время>\` (не чистятся: сейчас три папки) | ПОДТВЕРЖДЕНО | `setup\09_build_bots.ps1:172-185` |
| Оригиналы перезаписанных файлов датапака — `server\game\data_backup_l2bot\` (однократно) | ПОДТВЕРЖДЕНО | `setup\10_server_rules.ps1:79-88` |
| Копии ini перед правкой рейтов — `server\backup\rates\<имя>_<время>.ini` | ПОДТВЕРЖДЕНО | `setup\16_rates.ps1:80-84` |
| Состояния откатов шагов 18 и 21 — `server\backup\db_port\`, `server\backup\server_memory\` | ПОДТВЕРЖДЕНО | `setup\18_db_port.ps1:14`, `setup\21_server_memory.ps1:14` |
| Копия `hosts` перед правкой — `setup\logs\hosts_before_<время>.txt` | ПОДТВЕРЖДЕНО | `setup\03_client.ps1:33-35` |
| Копия `interface.xdat` — `client\backups\board\interface.xdat` | ПОДТВЕРЖДЕНО | `setup\13_board_window.ps1:83-87` |
| Архив памяти ботов при вайпе — `server\game\data\aibots\archive\<время>\memory` | ПОДТВЕРЖДЕНО | `src\aibots\AiBotManager.java:496` |
| Дамп базы ядром при остановке (`BackupDatabase`, внешний `mysqldump`, `../backup/`, хранить 30 дней) | ПОДТВЕРЖДЕНО кодом; включён ли — не читалось (по умолчанию выключен). Недостатки: порт базы в команду не передаётся, ошибки молча глотаются, путь к `mysqldump` по умолчанию `C:/xampp/mysql/bin/` | `commons\database\DatabaseBackup.java:40-104`; `DatabaseConfig.java:55-58` |
| Резервная копия **мира целиком** (база + файлы ботов + конфиги) | НЕ РЕАЛИЗОВАНО | поиск по `setup\` |
| Восстановление из копии | НЕ РЕАЛИЗОВАНО | поиск по `setup\` |

ПРЕДЛОЖЕНИЕ. Резервная копия мира = при остановленном сервере: `mariadb-dump l2jmobiusinterlude` (клиент находится
шагом 19, учётные данные — как в `05_admin.ps1:20-44`, через временный файл параметров) + архив
`server\game\data\aibots\` (без `kb\`, `map\`, `map_cache\`) + `server\{login,game}\config\`. Восстановление —
обратный порядок, тоже при остановленном сервере. База и файлы ботов должны сниматься **одним моментом**: память
бота ссылается на персонажа в базе.

## 2.10. Вайп и несколько миров

- `//aibot wipe confirm` удаляет только ботов: персонажей на аккаунтах `aibot_%`, их лоты и долги; память уходит в
  архив, имена — в `retired.txt`. Игроки, их кланы и мир остаются (`src\aibots\AiBotManager.java:369-520`). ПОДТВЕРЖДЕНО.
- Сброс мира целиком: только `02_database.bat -Reimport` (перезаливает схему, стирает аккаунты); файлы ботов при
  этом не трогаются — их надо удалять отдельно. Единой операции «новый мир» нет. НЕ РЕАЛИЗОВАНО.
- Несколько независимых миров: НЕ РЕАЛИЗОВАНО. Жёстко зашиты имя базы и пользователь
  (`setup\02_database.ps1:18-19`), папки `server\game` / `server\login`, порты 2106 / 7777 / 9014 / 8787.
  ПРЕДЛОЖЕНИЕ: мир = пара «имя базы + папка `data\aibots`»; переключение мира = смена `URL` в `Database.ini` и
  подмена папки при остановленном сервере. Одновременная работа двух миров потребует ещё и разных портов.

## 2.11. Зависимости сервера

| Нет компонента | Поведение | Статус | Источник |
|---|---|---|---|
| MariaDB | в лог пишется `Database: Failed to initialize HikariCP pool.`, процесс не завершается сам; дальнейшая загрузка падает на первых запросах | ПОДТВЕРЖДЕНО кодом, итог — ТРЕБУЕТ ПРОВЕРКИ | `DatabaseFactory.java:95, 112-115, 249-252` |
| Нейросеть | сервер стартует и работает; боты играют, на реплики отвечают заготовками (приложение 4) | ПОДТВЕРЖДЕНО кодом | `src\aibots\AiLlm.java:1599-1610` |
| Геодата | `Pathfinding is disabled.`; сервер работает, боты застревают | ПОДТВЕРЖДЕНО кодом; поведение ботов — ТРЕБУЕТ ПРОВЕРКИ | `java\..\gameserver\geoengine\GeoEngine.java:128-132`; `README.md:111` |
| Login Server | Game Server ждёт и переподключается к `127.0.0.1:9014`; клиент войти не может | ПРЕДПОЛОЖЕНИЕ | `GameServer.java:447` |
