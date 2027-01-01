@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Stops the local database of this game folder - run it before you delete the folder. The Login and Game servers must be closed.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp032_local_db_run.ps1" -Stop
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\32_local_db_run.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\32_local_db_run.log ====
)
pause
