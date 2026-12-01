@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 02: database + server unpack. You will be asked for the MariaDB ROOT password (input is hidden).
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp002_database.ps1" %*
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
