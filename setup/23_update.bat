@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 23: update the project from the main repository - 23_update.bat -Branch main / stage / dev.
echo Close the Login and Game server windows first. The bots' data is copied to backup\ first, step 09 runs at the end.
echo Undo: 23_update_undo.bat
rem The update replaces this .bat too, and cmd reads a .bat as it goes: everything from here to the end is one block.
(
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp023_update.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\23_update.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
exit /b
)
