@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 18 undo: put the database address of the Login and Game server back as it was before step 18.
echo Close the Login and Game server windows first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp018_db_port.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\18_db_port.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
