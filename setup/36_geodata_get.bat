@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 36: the geodata of the world, 139 maps. Downloads 265 MB. Do not close this window.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp036_geodata_get.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\36_geodata_get.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
