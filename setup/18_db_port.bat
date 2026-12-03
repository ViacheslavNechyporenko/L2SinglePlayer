@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 18: point the Login and Game server at the MariaDB port (3307 by default; other port: 18_db_port.bat -Port 3308).
echo Close the Login and Game server windows first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp018_db_port.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\18_db_port.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
