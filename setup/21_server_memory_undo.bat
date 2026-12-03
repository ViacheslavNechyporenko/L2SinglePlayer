@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 21 undo: the Game server memory limit back as it was before step 21.
echo Close the Game server window first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp021_server_memory.ps1" -Undo
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\21_server_memory.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
