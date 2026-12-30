@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 33 undo: the rates of the server back as they were before step 33.
echo The old rates work from the next start of the server.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp033_server_rates.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\33_server_rates.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
