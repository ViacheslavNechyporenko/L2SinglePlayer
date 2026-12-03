@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 21: memory limit of the Game server (12 GB by default; other: 21_server_memory.bat -Gb 16).
echo Close the Game server window first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp021_server_memory.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\21_server_memory.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
