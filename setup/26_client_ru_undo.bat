@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 26 UNDO: put the original English-only client files back. Close the game first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp026_client_ru.ps1" -Undo %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\26_client_ru.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
