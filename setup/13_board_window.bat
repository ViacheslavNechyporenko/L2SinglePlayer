@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 13: a bigger Alt+B (Community Board) window in the game client. Close the game first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp013_board_window.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\13_board_window.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
