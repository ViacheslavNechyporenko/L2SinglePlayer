@echo off
rem Panel mock-up editor. Opens http://127.0.0.1:8790/ ; everything you do is saved to tools\panel_editor\work.
cd /d "%~dp0"
where python >nul 2>nul
if errorlevel 1 (
  echo Python 3 is not found in PATH.
  pause
  exit /b 1
)
start "" "http://127.0.0.1:8790/"
python server.py 8790
if errorlevel 1 pause
