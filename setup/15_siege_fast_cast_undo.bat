@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 15 undo: siege machines cast 5 min again (skills from the backup). Server stopped.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp015_siege_fast_cast.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\15_siege_fast_cast.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
