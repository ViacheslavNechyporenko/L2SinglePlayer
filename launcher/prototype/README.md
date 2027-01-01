# Прототип лаунчера L2SinglePlayer

Стенд механизмов процессов из плана лаунчера (`launcher\docs\LAUNCHER_FOUNDATION_PLAN.md`, раздел 5). Это не первая
версия лаунчера: ни настоящего Game Server, ни базы, ни шагов установки, ни моделей пользователя здесь нет (план, 5.4).

- Часть A (04.12) — каркас: окно, значок в трее, один экземпляр, команда ядра `snapshot`, типы событий (план, 6.3),
  заглушка `fixtures\echo`.
- Часть B (04.12) — механизмы E1–E6: запуск без окон (`CreateProcessW`), Job Objects, корректная остановка через API
  заглушки сервера, реестр процессов и подхват после перезапуска, детектор окон, трей и режимы окна, заглушки
  `fixtures\FakeServer.java` и `fixtures\step.ps1`.
- E7 (замеры RAM / VRAM, `metrics\`, `MEASUREMENTS.md`) и E8 (пути с пробелом и кириллицей) — не делались (решение
  владельца 04.12).

## Что нужно на машине

| Что | Проверено 04.12 на |
|---|---|
| Rust stable `x86_64-pc-windows-msvc` (rustup) | rustc 1.100.1, cargo 1.100.1 |
| Visual Studio Build Tools (компилятор и компоновщик MSVC, Windows SDK) | Visual Studio 2019 (`Program Files (x86)\Microsoft Visual Studio\2019`), Windows SDK 10.0.19041.0 |
| Node.js и npm | Node 24.11.1, npm 11.6.4 |
| JDK проекта (только чтение, для `FakeServer.java`) | `tools\jdk-27.0.1.1+4` (Temurin 27.0.1.1+4) — ищется вверх от папки прототипа как `tools\jdk-27*\bin\java.exe` |
| Windows PowerShell 5.1 (для `step.ps1`) | 5.1.26100.9818 |
| WebView2 Runtime | для запуска окна; сборке не нужен |

Машина проверок 04.12: Windows 11 Pro 10.0.26200, кодовая страница OEM 866 (русская).

## Кэши — только в папке прототипа

Каждая команда, которая качает или собирает, — с переменными (папка `.cache\` в `.gitignore`). Пути — **абсолютные**:
относительный `CARGO_HOME` у `npx tauri build` разрешается от `src-tauri\` и даёт там вторую пустую папку `.cache`.

```powershell
$env:CARGO_HOME = "$PWD\.cache\cargo"         # из папки launcher\prototype; $PWD раскрывается в абсолютный путь
$env:npm_config_cache = "$PWD\.cache\npm"      # и логи npm (_logs) — тоже здесь, а не в %LocalAppData%
$env:CARGO_NET_OFFLINE = "true"                # всё нужное уже в .cache\cargo (в том числе крейт windows 0.62.2)
$env:Path = "$env:USERPROFILE\.cargo\bin;$env:Path"   # только если cargo нет в PATH; RUSTUP_HOME не меняется
```

## Сборка с нуля

Из папки `launcher\prototype`, с переменными выше:

```powershell
npm ci                                   # точные версии из package-lock.json (04.12 запускался только npm install)
npx tsc --noEmit                         # проверка типов интерфейса
npx tauri build --no-bundle              # релиз: сам вызывает npm run build, затем cargo build --release
                                         # -> src-tauri\target\release\l2sp-launcher-prototype.exe
cd fixtures\echo
cargo build --release                    # -> fixtures\echo\target\release\fixture-echo.exe (нужен E1, E2, E5, E6)
cd ..\..\src-tauri
cargo build                              # отладочная сборка (окно грузит http://localhost:1420 — нужен npm run dev)
cargo clippy --all-targets
cargo test                               # 37 тестов + 3 долгих #[ignore] (E1, E2, проба видимой консоли)
```

Релиз — только через `npx tauri build --no-bundle`: CLI включает у крейта `tauri` фичу `custom-protocol`, и страница
вшивается в exe (`tauri-2.13.0\build.rs:260-262`, `Cargo.toml:77`). Установщики не собираются (`bundle.active = false`).

## Состав

| Путь | Что |
|---|---|
| `src\App.tsx` | панель: кнопки E1–E6, таблица процессов с остановкой и вопросом «ждать / принудительно», хвост вывода, журнал событий со словарём ключей. Своего состояния процессов страница не держит: снимок ядра раз в секунду (E4) |
| `src\events.ts` | типы событий 6.3 и снимка ядра (процессы, отчёты E1 / E2, Job, окна) |
| `src-tauri\src\main.rs` | окно, трей (5 пунктов, щелчок — окно), крестик → трей при запущенном мире, режим «скрыто с уничтожением WebView» и обратное создание окна, уведомление при первом скрытии, команды Tauri |
| `src-tauri\src\launcher_core.rs` | ядро: пути, таблица процессов, журнал, отчёты, запись реестра, снимок (`core.rs` назвать нельзя — имя крейта `core`) |
| `src-tauri\src\launch.rs` | запуск заглушек как компонентов, поток наблюдения за процессом (хвост, события, готовность, код выхода, метка), остановка, подхват, «Завершить и выйти» |
| `src-tauri\src\experiments.rs` | автоматические части E1 и E2 |
| `src-tauri\src\proc\spawn.rs` | `CreateProcessW`: `CREATE_SUSPENDED \| CREATE_NO_WINDOW \| CREATE_UNICODE_ENVIRONMENT \| EXTENDED_STARTUPINFO_PRESENT`, рабочая папка, свой блок окружения, stdin = `NUL`, stdout / stderr в файлы, наследуются только эти три дескриптора (`PROC_THREAD_ATTRIBUTE_HANDLE_LIST`); Job до `ResumeThread`; чтение хвоста файлов (UTF-8 или OEM) |
| `src-tauri\src\proc\job.rs` | Job с `KILL_ON_JOB_CLOSE`, `IsProcessInJob`, список процессов Job, свой внешний Job и план для сервера (`plain` / `breakaway` / `silent_breakaway` / `inherits`) |
| `src-tauri\src\proc\stop.rs` | HTTP-клиент на `TcpStream` (Host `127.0.0.1:<порт>`, без Origin, Bearer), разбор ответа, решения «кого и как останавливать», цикл ожидания с вопросом |
| `src-tauri\src\proc\mod.rs` | `OpenProcess`, `GetProcessTimes`, `QueryFullProcessImageNameW`, `ProcessIdToSessionId`, ожидание, код выхода, `TerminateProcess` |
| `src-tauri\src\registry\mod.rs` | реестр 4.2, проверки 4.3 по порядку, атомарная запись |
| `src-tauri\src\watch\windows.rs` | детектор окон `SetWinEventHook` (создание и показ) |
| `src-tauri\src\win.rs` | помощники: дескриптор, BCrypt (случайные байты, SHA-256), DPAPI, ToolHelp (родители), кодовые страницы, base64url, UUID, время ISO (UTC) |
| `src-tauri\src\tests\` | модульные и живые тесты (ниже) |
| `fixtures\echo\` | `fixture-echo.exe` (часть A) |
| `fixtures\FakeServer.java` | заглушка Game Server (ниже) |
| `fixtures\step.ps1` | заглушка шага установки (ниже), только ASCII |
| `run\launcher\` | создаёт прототип: `registry.json`, `logs\`, `markers\`, `e1\`, `e2\`; тесты — `run\test\<имя>\`. В `.gitignore` |

Крейт `windows` 0.62.2 (та же версия, что у tauri, Cargo.lock), фичи: `Win32_Foundation`, `Win32_Globalization`,
`Win32_Security`, `Win32_Security_Cryptography`, `Win32_Storage_FileSystem`, `Win32_System_Diagnostics_ToolHelp`,
`Win32_System_JobObjects`, `Win32_System_RemoteDesktop`, `Win32_System_Threading`, `Win32_UI_Accessibility`,
`Win32_UI_Shell`, `Win32_UI_WindowsAndMessaging`.

## fixtures\FakeServer.java

```text
java -XX:-UsePerfData -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 FakeServer.java --port N --marker PATH
     [--save-ms 5000] [--ready-after-ms 1500] [--live-players 0] [--tick-ms 1000] [--other-countdown N] [--gui] [--hang-save]
окружение: L2SP_CONTROL_TOKEN (base64url, >= 32 байт; нет или плохой — API выключен, одна строка WARNING),
           L2SP_INSTANCE_ID (UUID запуска)
```

- Маршруты `/api/launcher/v1`: `GET /identity`, `GET /status`, `POST /shutdown {"seconds":1..3600,"replace":bool}`,
  `POST /abort`; `/reload`, `/bots`, `/events` — 404. Защита по порядку плана 3.3: `Host` ровно `127.0.0.1:<порт>`
  (403 `bad_host`), есть `Origin` (403 `browser_origin`), метод не GET / POST (405), токен (401, одинаково на «нет» и
  «не тот»; в памяти только SHA-256, сравнение `MessageDigest.isEqual`), POST не `application/json` (415), тело
  > 4096 байт (413). Отказы в stderr — не чаще строки в минуту, без заголовков.
- Остановка без двойного отсчёта (план 3.4, шаги 1–6): свой отсчёт с теми же секундами — 200 без нового отсчёта;
  другие секунды без `replace` — 409 `shutdown_in_progress`; чужой отсчёт (`--other-countdown`, кнопка окна Swing
  «Shutdown 600») — 409 `by: other`; идёт сохранение — 409 `too_late`; `replace` — отмена, ожидание старого потока до
  3 с, новый отсчёт. Без секунд — 30, если `--live-players` > 0, иначе 1.
- После отсчёта `System.exit(0)`; shutdown hook ждёт `--save-ms`, пишет метку `--marker` и строку «The server has been
  successfully shut down in N seconds.». `TerminateProcess` хук не запускает — метки нет. `--hang-save` — хук не
  кончается никогда (проверка таймаута E5). Порты 3306, 3307, 8080, 8081, 8787, 1420, 2106, 7777 — отказ с кодом 2;
  лаунчер берёт свободный эфемерный порт.
- stdout: строки с кириллицей, раз в `--tick-ms` «tick N: мир живёт — ёЁ»; stderr: одна строка с кириллицей.

## fixtures\step.ps1

```text
powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File step.ps1
    [-Phases 3] [-Lines 2] [-DelayMs 0] [-AskInput] [-ExitCode 0] [-Fail [-ErrorCode BUILD_FAILED]] [-Cyrillic] [-ComponentId step.99]
```

События `@@L2EV {json}` (план 6.3): одно `log` (`step.started`), по `phase` на фазу, при `-AskInput` — `need` и
`Read-Host`, ровно один `result` (`done` или `failed` с `errorCode`). `operationId` — из `L2SP_OPERATION_ID`.
`-Cyrillic` печатает строку `CYR: Привет, ёЁ`, собранную из кодов символов (сам скрипт — ASCII).

## Эксперименты: что проверено автоматически (04.12)

Запуск — тесты из `src-tauri` (команды выше). Долгие — по одному и по точному имени: счётчики окон общие на процесс,
параллельный тест подмешивает свои окна.

```powershell
cargo test -- --ignored --nocapture --exact tests::exp_tests::e1_no_console_windows      # E1, $env:L2SP_E1_RUNS = 50
cargo test -- --ignored --nocapture --exact tests::exp_tests::e2_streams_and_encodings   # E2
```

| № | Что проверено | Итог 04.12 |
|---|---|---|
| E1 | 50 запусков каждого вида так же, как запускает лаунчер (`CREATE_NO_WINDOW`, Job до `ResumeThread`): `fixture-echo --lines 3`; то же с `--child`; `java … FakeServer.java` (готовность по `/identity`, `POST /shutdown {"seconds":1}`, выход); `powershell.exe -NoProfile -NonInteractive -ExecutionPolicy Bypass -File step.ps1 -Phases 2`; `cmd.exe /d /c ""fixture-echo.exe" --lines 3"` | 250 запусков, 250 с кодом 0. Окон нашего дерева: консольных 0, видимых 0; создано 50 скрытых окон класса `OleMainThreadWndClass` (служебное окно COM; по числу — одно на запуск одного вида, вид по PID не установлен), событий показа 48 — в момент проверки ни одно не видимо; консольных окон у любых процессов за прогон 0. Средняя длительность: echo 57 мс, echo с дочерним 95 мс, FakeServer 2 587 мс, step.ps1 276 мс, cmd 95 мс |
| E1, детектор | скрытое окно WinForms у дочернего PowerShell нашего дерева засчитано как «создано», не как «видимое» (`detector_sees_a_hidden_window_of_the_tree`, в обычном `cargo test`) | проходит |
| E2 | `fixture-echo --lines 200 --child`: 400 + 400 строк, UTF-8, кириллица; `step.ps1 -Cyrillic`: 5 событий, ровно один `result`, способ чтения кириллицы; FakeServer: UTF-8 в обоих потоках через `-Dstdout.encoding=UTF-8`, код выхода 0, метка | 13 / 13. PowerShell 5.1 пишет перенаправленный вывод в кодовой странице OEM консоли: байты `8f e0 a8 a2 a5 e2 2c 20 f1 f0` → «Привет, ёЁ» только через OEM 866 (не UTF-8). Лаунчер читает вывод PowerShell через OEM (`Encoding::Oem`), Rust и Java — через UTF-8 |
| E2, хвост | поток наблюдения считает строки и показывает хвост (`step_events_reach_the_journal`, `fake_server_api_and_clean_stop`) | проходит |
| E5 | FakeServer через ядро лаунчера: `/identity` с токеном 200, без токена и с чужим 401, `PUT` 405, `/reload` 404; остановка: 202, выход с кодом 0, метка есть, в хвосте «successfully shut down» (`fake_server_api_and_clean_stop`); `--hang-save`: через 3 с вопрос, ответ «принудительно» → `TerminateProcess`, метки нет, в журнале `stop.forced_no_save_guarantee` (`fake_server_forced_after_timeout`); решения цикла ожидания на заготовках: «нет ответа» = ждать, «ждать» = новый таймаут и вопрос снова, «принудительно» (`wait_loop_decisions`) | проходит |
| E6 (а) | Job с `KILL_ON_JOB_CLOSE`: `fixture-echo --child --hang` и его дочерний в Job; закрытие Job → оба вышли; процесс «сервера» без Job жив (`closing_the_job_ends_parent_and_child_but_not_the_server`); кнопка «Остановить» у echo завершает его дерево внутри Job и не трогает другой echo (`stop_button_ends_the_echo_tree_only`) | проходит |
| E6 (б) | «авария» первого ядра (Job закрыт, реестр как в момент аварии) → второе ядро читает реестр: FakeServer — `owned` (совпал `instanceId` по `/identity`, токен из DPAPI), echo — `gone`; подхваченный сервер останавливается через API, метка есть, реестр пуст (`adoption_after_launcher_crash`) | проходит |
| E6 (в) | дочерний процесс рождается после `ResumeThread`; он в Job только если родитель был назначен до этого — тест видит его в списке Job и по ToolHelp как ребёнка echo | проходит |
| E6 (г) | свой внешний Job и план сервера | процесс тестов (запущен из среды агента) — **внутри чужого Job**, `LimitFlags 0x2000` (`KILL_ON_JOB_CLOSE`, без `BREAKAWAY_OK`) → план `inherits`: сервер, запущенный оттуда, умрёт вместе с этой средой; лаунчер пишет в журнал `job.server_inherits_outer_job`. Под терминалом и IDE владельца — не проверялось |
| 4.3 / 4.7 | порядок проверок на заготовках (`gone`, `stale`, мёртвый процесс, чужой путь, путь вне корня, чужой сеанс, `owned` / `unmanaged` по `/identity`); живые: свой процесс `owned`, неверный `createdAt` → `stale`, другой путь → `foreign`, несуществующий PID → `gone`, PID 4 — не `owned`; имена полей 4.2 | проходит |
| 4.7 атомарность | 300 замен файла реестра при непрерывном чтении: 210 068 чтений, ни одного битого | проходит; см. «Найдено» п. 4 |
| step.ps1 | события по одной строке JSON (`step_ps1_events_done`, `step_ps1_failed_with_code`), `Read-Host` под `-NonInteractive` (`step_ps1_read_host_fails_under_noninteractive`), события в журнале ядра | проходит |

Итог `cargo test` 04.12: 37 passed, 0 failed, 3 ignored. FakeServer проверялся и из консоли без лаунчера (`curl` на
127.0.0.1): `/identity` и `/status` с токеном — 200; без токена и с чужим — 401; `Host: localhost` — 403; `Origin` — 403;
`OPTIONS` — 405; `text/plain` — 415; тело 4097 байт — 413; `{"seconds":1.5}` — 400; `/abort` без отсчёта —
`{"aborted":false}`; `/shutdown {"seconds":3}` — 202, повтор — 200, другие секунды — 409; метка через 8,1 с после
команды (3 с отсчёта + 5 с сохранения), затем порт закрыт.

## Найдено (04.12)

1. **`CREATE_NO_WINDOW` не отменяет консоль**: у каждого консольного процесса свой `conhost.exe` без окна, и он тоже в
   Job (в тесте E6: 3 echo + 2 conhost = 5 процессов Job; дочерний echo делит консоль родителя). Считать процессы Job
   «по головам» нельзя — только по образу.
2. **PowerShell 5.1**: перенаправленный stdout — в OEM (866 на этой машине); сообщения об ошибках самого PowerShell
   локализованы и тоже в OEM. События 6.3 — ASCII, им кодировка не важна; текст для человека из шагов надо читать
   через OEM.
3. **`Read-Host` под `-NonInteractive`** не висит: ошибка `ReadHostCommand`, код выхода 1, события `result` нет —
   отсутствие `result` лаунчер обязан считать провалом (уровень 0, план 6.1 — подтверждено).
4. **`MoveFileExW(REPLACE_EXISTING)` отказывает (`ERROR_ACCESS_DENIED`), пока кто-то держит `registry.json`
   открытым** (POSIX-семантики переименования у него нет): 60 отказов на 300 записей при непрерывном читателе. В
   прототипе — до 100 попыток через 10 мс; читатель ни разу не увидел половину файла. Для плана 4.2: держатель файла
   (второй лаунчер, антивирус) задерживает запись.
5. **Среда, из которой запускают лаунчер, может быть Job без breakaway** (так у среды агента): сервер не уйдёт из него
   никак; остаётся только предупреждать (план 4.4).

## Эксперименты вручную (за владельцем)

Подготовка: собрать `fixtures\echo` (`cargo build --release`) и релиз (`npx tauri build --no-bundle`). Запуск —
двойным щелчком по `src-tauri\target\release\l2sp-launcher-prototype.exe` в Проводнике (не из терминала — кроме
E6 г). Всё видимое — только ваш вердикт: `Запуск: НЕ ПРОВЕРЕНО — проверка за владельцем`.

| № | Шаги | Успех |
|---|---|---|
| E1 | «Прогон E1» (50). Смотреть на экран весь прогон (~3 мин). Затем то же с галочкой «FakeServer с окном Swing» (окна Swing появятся 50 раз — это ожидаемо, они видимые, но не консольные). По `ACCEPTANCE.md` дизайна — 10 циклов, на Windows 10 и 11 | ни одной вспышки консоли или терминала; в итоге E1 «консольных 0»; с Swing — «видимых» = числу запусков FakeServer, «консольных 0» |
| E2 | «Проверка E2»; затем «FakeServer», выбрать его в «Хвост вывода» — строки с кириллицей; убить лаунчер в Диспетчере задач (`l2sp-launcher-prototype.exe` → «Снять задачу»); открыть `run\launcher\logs\game_server.*.out.log` — строки «tick N» продолжают прибавляться | 13 / 13; кириллица читается; после убийства лаунчера сервер пишет в свой файл дальше |
| E3 | правый щелчок по значку: «Открыть лаунчер», «Открыть игру (заглушка)» (в таблице строка `client`), «Состояние компонентов» (окно и подсказка значка с числом процессов), «Остановить мир» (при запущенном FakeServer: остановка, «метка есть»), «Завершить и выйти» (см. E5); левый щелчок — окно | все пункты делают своё; щелчок возвращает окно |
| E4 | запустить FakeServer → крестик: окно в трей, при первом разе — уведомление «Лаунчер работает в трее»; второй раз — без уведомления. «Остановить мир» → крестик: лаунчер закрылся. Снова запустить, «Скрыть с уничтожением WebView» → окна нет (в Диспетчере задач у лаунчера исчезают процессы `msedgewebview2.exe`); значок → «Открыть лаунчер» → окно создано заново, таблица и журнал на месте. Второй запуск exe → фокус на первом (и создание окна, если WebView уничтожен) | всё так; состояние после пересоздания — из ядра (таблица, журнал, отчёты E1 / E2) |
| E5 | FakeServer + «echo + дочерний, висит» → «Завершить и выйти»: в журнале команда остановки, выход сервера, «метка сохранения: true», Job закрыт; лаунчер вышел; в `run\launcher\markers\` метка; `fixture-echo` в Диспетчере нет. Таймаут: «FakeServer, сохранение зависает» → «Завершить и выйти» → через 20 с окно показывается с вопросом; не отвечать — ждёт; «Ждать» — ещё 20 с и вопрос снова; «Завершить принудительно» → «НЕТ метки — сохранение не гарантировано», лаунчер вышел | метка в 100 % штатных остановок; при принудительном — явная надпись |
| E6 (а) | «echo + дочерний, висит» и FakeServer; убить лаунчер в Диспетчере задач | оба `fixture-echo.exe` исчезли, `java.exe` FakeServer жив |
| E6 (б) | после (а) запустить лаунчер снова | в журнале «Реестр: echo PID … — gone», «game_server PID … — owned»; у сервера кнопка «Остановить», остановка — с меткой |
| E6 (в) | в журнале у `proc.started` echo — «в Job: true»; автоматический тест выше | — |
| E6 (г) | запустить exe из Windows Terminal, из терминала VS Code и из Проводника; строка E6 под таблицей процессов: «внутри чужого Job (LimitFlags 0x…)» и план сервера. Запустить FakeServer, закрыть терминал | записать для каждой среды: в Job ли, флаги, план; пережил ли FakeServer закрытие терминала |

## Отклонения от плана (до E8 и дальше)

- **Один экземпляр** — плагин single-instance 2.5.5 держит мьютекс по `identifier` (`{identifier}-sim`,
  `tauri-plugin-single-instance-2.5.5\src\platform_impl\windows.rs:81-93`): один лаунчер на пользователя, а не на
  папку проекта (план 4.6). В этом заходе не переделывалось (решение ведущего); до E8.
- **Реестр** лежит в `launcher\prototype\run\launcher\registry.json`, а не в `<root>\run\launcher\` (прототип не
  трогает рабочую сборку). `<root>` — папка над прототипом, где найден `tools\jdk-27*` (сейчас `D:\L2Offline`), путь
  образа обязан быть внутри неё.
- **Добавки к полям 4.2**: `tokenDpapi` (токен управления, защищённый DPAPI текущего пользователя, base64url — чтобы
  новый лаунчер мог спросить `/identity`; план 3.5 говорит «DPAPI», но не где) и `marker` (метка сохранения заглушки).
- **`unmanaged`** возникает только из реестра (запись прошла 1–4, а `instanceId` не совпал или API молчит). Сервер,
  запущенный вручную без записи в реестре, прототип не ищет: поиск по имени процесса запрещён (4.3), опрос порта —
  не входил в задание.
- **Уведомление** при первом скрытии — отдельный временный значок (`Shell_NotifyIconW`, `NIF_INFO`, 10 с): у
  значка Tauri (tray-icon 0.27) нет API всплывающего сообщения.
- Время в событиях ядра — UTC (`…Z`), а не местное со смещением (без крейта времени).
- Расходные процессы прототипа — `fixture-echo` и `step.ps1`; клиент («Открыть игру») — `fixture-echo` без Job.

## Что не проверено

- Окно, трей, меню, уведомление, пересоздание окна, второй запуск, кнопки панели — сборка и тесты не запуск:
  `Запуск: НЕ ПРОВЕРЕНО — проверка за владельцем`. Вся таблица «вручную» выше.
- Windows 10; другие кодовые страницы OEM (не 866).
- E6 (г) в терминалах и IDE владельца; что делает лаунчер, запущенный из Проводника (ожидается: не в Job).
- Детектор окон в живом окне прототипа (в тестах он работал в процессе тестов).
- E7, E8 — не делались.
