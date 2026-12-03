@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
rem Stopping/starting the MariaDB service needs admin rights (Windows will ask to confirm).
net session >nul 2>&1
if %errorlevel% neq 0 (
  powershell -NoProfile -Command "Start-Process -FilePath '%~f0' -Verb RunAs"
  exit /b
)
echo Step 02a: reset forgotten MariaDB root password. Databases are NOT touched.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp002a_reset_root.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\02a_reset_root.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
