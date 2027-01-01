@echo off
setlocal
title L2 LLM launcher
rem Starts the local models, EACH IN ITS OWN VISIBLE WINDOW, then checks that they answer:
rem  1. "L2 LLM chat 4B (GPU :8080)"        - llm\run_4b.bat: players' lines, bots talking, decisions and, when it is free,
rem     the stories too - biographies, memories, chronicle, legends, death analysis (a player's line interrupts them);
rem  2. "L2 LLM background 8B (CPU :8081)"  - llm\run_8b.bat: the stories on the CPU. OFF by default since 12.12 (ADR-0054: it took
rem     a quarter of the whole CPU and wrote 21 stories an hour; the 4B writes one in seconds). To turn it on create the file
rem     llm\use_8b.txt (any content) next to this script; the model file comes from setup\11_llm_8b.bat.
rem A model that already runs (its port is busy) is not started twice. Logs: llm\logs\llm_4b.log, llm\logs\llm_8b.log.
rem GPU layers of the 4B: llm\ngl_4b.txt (default 99); CPU threads: llm\threads_4b.txt (default 2), llm\threads_8b.txt (default 3).
rem Slots of the 4B: llm\slots_4b.txt (default 2 - death analyses and memories run beside the chat, life.ini ParallelJobs; 1 - one slot as before).
rem Switched off: llm\off.txt (setup\34_llm_off.bat or the launcher writes it) - this window says so and closes itself, nothing is started.
cd /d "%~dp0"
if exist "%~dp0off.txt" (
  echo The local AI model of the bots is switched off - nothing is started.
  echo To switch it on: the launcher, section Intelligence, or setup\34_llm_off_undo.bat.
  goto close
)
if not exist "%~dp0bin\llama-server.exe" goto absent
set HAS4=0
if exist "%~dp0models\Qwen3-4B-Q4_K_M.gguf" set HAS4=1
set HAS8=0
if exist "%~dp0use_8b.txt" if exist "%~dp0models\Qwen3-8B-Q4_K_M.gguf" set HAS8=1
if "%HAS4%%HAS8%"=="00" goto absent
if not exist "%~dp0logs" mkdir "%~dp0logs"

if "%HAS4%"=="0" echo The chat model 4B is not installed: setup\08_llm.bat or the launcher. Only the background model 8B is started.
set START4=%HAS4%
netstat -ano | findstr /c:":8080 " | findstr /c:"LISTENING" >nul && set START4=0
if "%START4%"=="1" (
  echo Starting the chat model 4B in its own window...
  start "L2 LLM chat 4B (GPU :8080)" "%~dp0run_4b.bat"
) else (
  if "%HAS4%"=="1" echo Port 8080 is already in use - the chat model runs already, not starting a second one.
)

set START8=%HAS8%
netstat -ano | findstr /c:":8081 " | findstr /c:"LISTENING" >nul && set START8=0
if "%HAS8%"=="0" echo The background model 8B is off - the chat model writes the stories too. To turn it on: llm\use_8b.txt and the model file of setup\11_llm_8b.bat.
if "%START8%"=="1" (
  echo Starting the background model 8B in its own window...
  start "L2 LLM background 8B (CPU :8081)" "%~dp0run_8b.bat"
) else (
  if "%HAS8%"=="1" echo Port 8081 is already in use - the background model runs already.
)

where curl >nul 2>nul
if errorlevel 1 (
  echo curl.exe not found - cannot check the models. Look at their windows.
  goto end
)
echo.
echo Waiting for the models to load (up to 3 minutes)...
set /a WAITED=0
:wait
timeout /t 5 /nobreak >nul
set /a WAITED+=5
call :health 8080 C4
set C8=off
if "%HAS8%"=="1" call :health 8081 C8
if "%HAS4%"=="1" if not "%C4%"=="200" goto again
if "%HAS8%"=="1" if not "%C8%"=="200" goto again
goto ready
:again
if %WAITED% LSS 180 goto wait
:ready
echo.
echo ===== %DATE% %TIME% =====
if "%HAS4%"=="0" echo   chat 4B        :8080  not installed
if "%HAS4%"=="1" if "%C4%"=="200" (echo   chat 4B        :8080  OK) else (echo   chat 4B        :8080  NOT READY [%C4%] - see its window and llm\logs\llm_4b.log)
if "%HAS8%"=="1" (
  if "%C8%"=="200" (echo   background 8B  :8081  OK) else (echo   background 8B  :8081  NOT READY [%C8%] - see its window and llm\logs\llm_8b.log)
) else (
  echo   background 8B  :8081  off - the chat model writes the stories too
)
echo.
echo This window can be closed; the model windows must stay open while you play.
:end
pause
exit /b

:absent
echo The local AI model of the bots is not installed - nothing is started.
echo To install it: the launcher, section Intelligence, or setup\08_llm.bat.
:close
echo This window closes itself in 10 seconds.
rem ping, not timeout: timeout refuses to wait without a keyboard. exit, not exit /b: a window of "start" stays open after exit /b.
ping -n 11 127.0.0.1 >nul
exit

:health
set %2=---
for /f %%c in ('curl -s -m 3 -o nul -w "%%{http_code}" http://127.0.0.1:%1/health 2^>nul') do set %2=%%c
exit /b
