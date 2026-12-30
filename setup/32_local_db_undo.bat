@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 32 undo: removes tools\mariadb that step 32 made; database\ with the data is never touched.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp032_local_db.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\32_local_db.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\32_local_db.log ====
)
pause
