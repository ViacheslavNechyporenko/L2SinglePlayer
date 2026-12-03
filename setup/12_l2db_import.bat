@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 12: quest walkthroughs from l2db.ru (about 12 minutes the first time, Ctrl+C is safe - run again to continue).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp012_l2db_import.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\12_l2db_import.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
