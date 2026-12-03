@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 19: find the MariaDB / MySQL servers of this PC (read-only, changes nothing).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp019_find_mariadb.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\19_find_mariadb.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
