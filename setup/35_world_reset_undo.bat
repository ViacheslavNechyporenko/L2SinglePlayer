@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 35 undo: the last copy of the world comes back, the present world becomes the copy. Run again - they change places again.
echo Close the Login and Game server windows first. A run that was stopped is finished by the same file.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp035_world_reset.ps1" -Return
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\35_world_reset.log ====
  goto end
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp002_database.ps1"
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\02_database.log ====
  goto end
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp035_world_reset.ps1" -Seal
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\35_world_reset.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
:end
pause
