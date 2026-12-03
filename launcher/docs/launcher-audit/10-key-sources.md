# Приложение 10. Ключевые исходники

К разделу 14 основного отчёта [LAUNCHER_PROJECT_AUDIT.md](../LAUNCHER_PROJECT_AUDIT.md). Номера строк — на коммите
`0e09e7b` (2026-12-01). Содержимое небольших скриптов приведено целиком или существенными фрагментами.

## 10.1. Запуск и остановка — тексты целиком

### `start_server.bat` (корень проекта; создаёт шаг 02, в git нет)

```bat
@echo off
if exist "%~dp0llm\start_llm.bat" if exist "%~dp0llm\bin\llama-server.exe" start "L2 LLM launcher" "%~dp0llm\start_llm.bat"
start "" "%~dp0run\login.bat"
timeout /t 5 >nul
start "" "%~dp0run\game.bat"
```

### `run\game.bat` (создаёт шаг 02, в git нет; `run\login.bat` отличается заголовком, папкой и jar)

```bat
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

Что учесть: абсолютный путь к Java; аргументы JVM — первая строка `java.cfg`; код выхода 2 — перезапуск;
рабочая папка обязательна.

### `server\game\java.cfg` и `server\login\java.cfg` (по одной строке)

```text
-server -Dfile.encoding=UTF-8 -Djava.util.logging.manager=org.l2jmobius.log.ServerLogManager -Dorg.slf4j.simpleLogger.log.com.zaxxer.hikari=warn -XX:+UseZGC -Xmx12g -Xms2g
-server -Dfile.encoding=UTF-8 -Dorg.slf4j.simpleLogger.log.com.zaxxer.hikari=warn -XX:+UseZGC -Xms128m -Xmx256m
```

### `llm\start_llm.bat` (в git) — существенные фрагменты

```bat
set START4=1
netstat -ano | findstr /c:":8080 " | findstr /c:"LISTENING" >nul && set START4=0
if "%START4%"=="1" (
  start "L2 LLM chat 4B (GPU :8080)" "%~dp0run_4b.bat"
) else (
  echo Port 8080 is already in use - the chat model runs already, not starting a second one.
)

set HAS8=0
if exist "%~dp0models\Qwen3-8B-Q4_K_M.gguf" set HAS8=1
set START8=%HAS8%
netstat -ano | findstr /c:":8081 " | findstr /c:"LISTENING" >nul && set START8=0
if "%START8%"=="1" start "L2 LLM background 8B (CPU :8081)" "%~dp0run_8b.bat"

:: ожидание готовности: до 180 с, опрос раз в 5 с
:health
set %2=---
for /f %%c in ('curl -s -m 3 -o nul -w "%%{http_code}" http://127.0.0.1:%1/health 2^>nul') do set %2=%%c
exit /b
```

### `llm\run_4b.bat` (в git) — существенные строки

```bat
set NGL4=99
set T4=2
if exist "%~dp0threads_4b.txt" set /p T4=<"%~dp0threads_4b.txt"
if exist "%~dp0ngl_4b.txt" set /p NGL4=<"%~dp0ngl_4b.txt"
"%~dp0bin\llama-server.exe" -m "%~dp0models\Qwen3-4B-Q4_K_M.gguf" --host 127.0.0.1 --port 8080 -c 8192 -np 1 -fa on -ctk q8_0 -ctv q8_0 -ngl %NGL4% --jinja -t %T4% --cache-ram 2048 --log-file "%~dp0logs\llm_4b.log"
echo The chat model STOPPED - the reason is in the lines above and in llm\logs\llm_4b.log.
pause
```

### `llm\run_8b.bat` (в git) — существенные строки

```bat
set T8=3
if exist "%~dp0threads_8b.txt" set /p T8=<"%~dp0threads_8b.txt"
"%~dp0bin\llama-server.exe" -m "%~dp0models\Qwen3-8B-Q4_K_M.gguf" --host 127.0.0.1 --port 8081 -c 8192 -np 1 -fa on -ctk q8_0 -ctv q8_0 --device none -ngl 0 --jinja -t %T8% --prio -1 --log-file "%~dp0logs\llm_8b.log"
pause
```

**Скриптов остановки в проекте нет** — ни для сервера, ни для моделей.

## 10.2. Проверка состояния и управление процессами — фрагменты

### «Сервер запущен?» — одинаково в пяти скриптах (`setup\09_build_bots.ps1:30-31`)

```powershell
$running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
if ($running) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again." }
```

Путь к jar не сравнивается — чужой сервер L2J на той же машине тоже будет «нашим».

### «Порт отвечает?» (`setup\19_find_mariadb.ps1:24-30`)

```powershell
function Test-L2DbPort([int]$portNumber) {
  $probe = New-Object Net.Sockets.TcpClient
  try {
    $wait = $probe.BeginConnect('127.0.0.1', $portNumber, $null, $null)
    return ($wait.AsyncWaitHandle.WaitOne(1500) -and $probe.Connected)
  } catch { return $false } finally { $probe.Close() }
}
```

### Запуск действия мастером (`setup\20_wizard.ps1:251-261`)

```powershell
function Start-L2Action($act) {
  if ($act.Kind -eq 'folder') {
    New-Item -ItemType Directory -Force -Path $act.File | Out-Null
    Start-Process -FilePath 'explorer.exe' -ArgumentList "`"$($act.File)`""
    return $null
  }
  if (-not (Test-Path $act.File)) { return $null }
  $launch = @{ FilePath = $act.File; WorkingDirectory = (Split-Path -Parent $act.File); PassThru = $true }
  if ($act.Args) { $launch.ArgumentList = $act.Args }
  return (Start-Process @launch)
}
```

Окно видимое, ожидания и отмены нет; объект процесса живёт в памяти мастера.

### Чтение файла, в который кто-то пишет (`setup\20_wizard.ps1:35-47`)

```powershell
function Read-L2Text {
  param($file)
  if (-not $file -or -not (Test-Path -LiteralPath $file)) { return $null }
  for ($attempt = 0; $attempt -lt 3; $attempt++) {
    $stream = $null
    try {
      $stream = New-Object IO.FileStream($file, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
      $reader = New-Object IO.StreamReader($stream, [Text.Encoding]::UTF8, $true)
      return $reader.ReadToEnd()
    } catch { Start-Sleep -Milliseconds 150 } finally { if ($stream) { $stream.Dispose() } }
  }
  return $null
}
```

Логи сервера и шагов открыты на запись их процессами — читать их нужно именно так (с разделением доступа).

### Повышение прав (`setup\03_client.bat:6-11`, так же в `02a`, `03_undo`, `03b`)

```bat
net session >nul 2>&1
if errorlevel 1 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp003_client.ps1" %*
```

## 10.3. Крупные файлы: что в них и где

### Установка

| Файл | Строк | Назначение | Главное и строки |
|---|---|---|---|
| `setup\20_wizard.ps1` | 474 | окно мастера | `Read-L2Text` 35–47; `Get-L2UrlPort` 55–65; `Get-L2State` 67–112; `Get-L2Steps` 120–226; `Get-L2LogView` 229–249 (словарь ошибок 237–245); `Start-L2Action` 251–261; режим `-Check` 264–273; окно 275–474 |
| `setup\20_wizard_text.json` | 198 | тексты `ru` / `en` | ключи `s_*` (шаги), `st_*` (статусы), `a_*` (кнопки), `h_*` (подсказки) |
| `setup\19_find_mariadb.ps1` | 125 | поиск СУБД | `Get-L2DbPort` 14–22; `Test-L2DbPort` 24–30; `Get-L2MariaDb` 34–97 |
| `setup\01_setup.ps1` | 110 | JDK, Ant, ядро, сборка | проверки до загрузок 18–32; JDK 43–50; Ant 60–67; клон 76–90; сборка 98–104 (**нет проверки кода выхода Ant**) |
| `setup\02_database.ps1` | 199 | сервер, база, запускатели | параметры 11; имя базы 18–19; ввод пароля 86–96; SQL 113–122; импорт 131–146; запись `Database.ini` 153–163; запускатели 169–191 |
| `setup\09_build_bots.ps1` | 245 | сборка мира с ботами | проверка сервера 29–34; копия исходников 37–42; крючки 45–127 (`Apply-Hook` 46–50); конфиги 130–148; Ant 151–165; замена jar с копией 168–186; база знаний 189–212; вызов шага 10 — 215–217; окно Alt+B 221–240 |
| `setup\10_server_rules.ps1` | 226 | правила мира | `Set-Ini` 46–52; рейты 53–73; оверлей датапака 77–98; подшаги 4–11 — 100–220 |
| `setup\03_client.ps1` | 95 | `hosts` | `Update-L2HostsFile` 21–51; проверка клиента 53–72; запись 78–94 |
| `setup\13_board_window.ps1` | 137 | окно Alt+B клиента | проверки 24–31, 46–65; смещения 33–43; запись и сверка 89–98; `WindowsInfo.ini` 101–129 |
| `setup\08_llm.ps1` | 127 | движок и модель чата | выбор релиза 31–44; загрузка 49–52; модель 66–73; запускатель 76–86; самотест 91–126 |
| `setup\11_llm_8b.ps1` | 83 | вторая модель | загрузка 26–31; бенчмарк 39–61; правка `agent.ini` 69–79 |
| `setup\16_rates.ps1` | 95 | рейты вручную | группы ключей 21–42; `Get-Val` / `Set-Val` 44–52; копия и запись 79–91 |
| `setup\21_server_memory.ps1`, `18_db_port.ps1` | 53 / 90 | память сервера; порт базы | образец шага с откатом и файлом состояния в `server\backup\` |
| `setup\05_admin.ps1` | 69 | права GM | образец безопасного доступа к базе: учётные данные из конфига во временный файл параметров, удаление в `finally` (20–44, 68) |
| `tools\setup_test\SetupFilesTest.ps1` | — | проверка функций установки без запуска шагов | образец теста для backend лаунчера |

### Сервер и модуль ботов

| Файл | Строк | Назначение | Главное и строки |
|---|---|---|---|
| `L2J_Mobius\…\java\org\l2jmobius\gameserver\GameServer.java` | — | старт сервера | окно Swing 176; shutdown hook 400; крючок H1 (боты) 413; финальные строки 441–443; порт игры 445; связь с логином 447 |
| `…\gameserver\Shutdown.java` | — | остановка | hook 126–132; отсчёт 175–229; `startShutdownActions` 340–441; `saveData` 420, 472–538; коды выхода 150–158 |
| `…\gameserver\ui\Gui.java` | — | окно сервера | меню Shutdown / Restart / Abort 130–182; закрытие окна 347–349 |
| `…\loginserver\LoginServer.java` | — | сервер входа | слушатели 225–247; `shutdown` 360–367 |
| `…\commons\database\DatabaseFactory.java`, `DatabaseBackup.java`, `…\commons\config\DatabaseConfig.java` | — | база | пул 66–135; дамп 40–104; ключи конфига 49–58 |
| `…\dist\game\data\scripts\handlers\chat\commands\admin\AdminShutdown.java`, `AdminReload.java` | — | команды `//server_shutdown`, `//reload` | 42–81; 137–495 |
| `…\build.xml` | — | сборка Ant | цели 47–138; Java 27 — 57, 70; итоговый zip 127 |
| `src\aibots\AiBotManager.java` | 2567 | вход модуля, команды `//aibot` | `init` 111–174; `randomName` 263; `populate` 284; `roster` 317; `wipe` 379–520; `spawnBot` 1973; `despawnBot` 2022; `active.txt` 2044–2083; обработчик команд 2111–2546 |
| `src\aibots\AiBot.java` | 2578 | жизненный цикл бота | периоды тика 87, 98; вход в мир 500–516; сохранение при выходе 560, 605 |
| `src\aibots\AiLlm.java` | 1907 | обмен с моделями | очереди 164–171; запрос 1482–1508; SSE 1539–1558; `/health` 513–537; недоступность модели 270–293, 1599–1610; приоритеты и обрыв 403–438 |
| `src\aibots\AiLife.java` | — | настройки `life.ini`, фоновая жизнь | значения по умолчанию 43–177; `readConfig` 207–269; `appendMissing` 320 |
| `src\aibots\AiMap.java` | — | HTTP-сервер редактора карты | привязка к loopback 88; проверка заголовков и маршруты 179–233 — **образец для канала команд лаунчера** |
| `src\aibots\AiWeb.java` | — | веб-поиск, `agent.ini` | ключи 48–58; значения по умолчанию 86–106; адреса 338, 376 |
| `src\aibots\AiDebugLog.java` | — | отладочный лог | `debug.ini` 47–75; ротация 404–422 |
| `src\aibots\AiPersona.java`, `AiChronicle.java` | 1303 / 613 | память ботов, хроника | сохранение раз в 60 с — 48, 1199; атомарная запись — `AiChronicle.java:180-188` |

### Конфигурация и данные

| Файл | Назначение |
|---|---|
| `server\game\config\Rates.ini`, `Player.ini`, `General.ini`, `Server.ini`, `Threads.ini`, `GeoEngine.ini`, `Feature.ini`, `Interface.ini`, `Custom\AutoPlay.ini`, `Custom\PremiumSystem.ini` | настройки ядра (приложение 7) |
| `server\login\config\Server.ini`, `Interface.ini` | настройки сервера входа |
| `server\{login,game}\config\Database.ini`, `server\login\config\hexid.txt`, `server\game\data\aibots\agent.ini` | **секреты — не читать и не показывать** |
| `server\game\data\aibots\life.ini`, `debug.ini`, `synonyms.txt`, `active.txt` | настройки и список ботов |
| `setup\reference\*.sha256` | эталонные суммы клиента (4 файла) и геодаты (2 × 139 файлов) — готовы, не используются |
| `kb\*.json` (31 МБ) | база знаний ботов; источник — `kb\`, копия на сервере — `server\game\data\aibots\kb` |
| `.gitignore` | что не входит в репозиторий: `server\`, `run\`, `L2J_Mobius\`, `tools\jdk-*`, `tools\apache-ant-*`, `llm\bin`, `llm\models`, `client\`, `geodata_src\`, логи, секреты |

### Документы проекта

| Файл | Что в нём |
|---|---|
| `README.md` | установка с нуля, требования (местами устарел — приложение 1, 1.8) |
| `CLAUDE.md` | правила разработки проекта, окружение автора, перечень файлов модуля |
| `docs\ARCHITECTURE.md` (2818 строк) | архитектура модуля, таблица крючков ядра, контракт обмена с моделями |
| `docs\STATUS.md` (3639 строк) | состояние работ, проверенные факты и API, журнал решений |
| `docs\CHANGELOG.md`, `docs\adr\ADR-0002…0006` | журнал правок этой копии и решения; `ADR-0004` — мастер установки |
| `docs\aibot_guide.md` | команды `//aibot`, общение с ботами |
| `SECURITY.md` | что качают скрипты, где лежат пароли (неполон — приложение 1, 1.8) |
