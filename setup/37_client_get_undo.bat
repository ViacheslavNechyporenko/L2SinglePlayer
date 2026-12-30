@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 37 undo: the link to your own client is removed and the files changed in it are put back.
echo Your folder with the game stays where it is. Close the game first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp037_client_get.ps1" -Forget
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\37_client_get.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
