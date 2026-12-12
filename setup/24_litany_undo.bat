@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 24 undo: removes the litany layer put by step 24; edited files go to backup\litany, files from before come back.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp024_litany.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\24_litany.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\24_litany.log ====
)
pause
