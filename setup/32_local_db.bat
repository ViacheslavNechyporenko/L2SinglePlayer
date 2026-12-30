@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 32: a local MariaDB 12.3.4 in this game folder - about 106 MB download, the program into tools\mariadb, the data into database\.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp032_local_db.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\32_local_db.log ====
) else (
  echo.
  echo ==== FINISHED - details in setup\logs\32_local_db.log ====
)
pause
