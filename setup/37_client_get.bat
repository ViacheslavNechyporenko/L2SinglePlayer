@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 37: the game client. Downloads 3.7 GB, needs 11 GB of free space. Do not close this window.
echo Your own client instead: 37_client_get.bat -Own "D:\Games\Lineage 2". Undo of that: 37_client_get_undo.bat.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp037_client_get.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\37_client_get.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
