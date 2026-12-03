@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 23 undo: the project back to the commit from before the last update, then step 09.
echo Close the Login and Game server windows first. The bots' data copy is not put back by itself - the log says where it is.
rem The undo replaces this .bat too, and cmd reads a .bat as it goes: everything from here to the end is one block.
(
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp023_update.ps1" -Undo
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
