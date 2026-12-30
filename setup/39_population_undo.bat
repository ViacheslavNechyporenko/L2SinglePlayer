@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 39 undo: no new bots. The bots that are in the world already stay.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp039_population.ps1" -Cancel
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\39_population.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
