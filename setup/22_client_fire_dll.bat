@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 22: Fire.dll of the game client without the nosleep.dll import (crash in Forgotten Temple). Close the game first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp022_client_fire_dll.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\22_client_fire_dll.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
