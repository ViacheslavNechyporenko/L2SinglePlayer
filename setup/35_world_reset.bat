@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 35: a NEW WORLD. The characters, the accounts and the GM rights of the present world go to backup\reset_..., one copy is kept:
echo an earlier copy is deleted at the end. The roads and the settings of the bots stay. Back again: 35_world_reset_undo.bat.
echo Close the Login and Game server windows first. A run that was stopped is finished by the same file.
set "L2_ANSWER="
set /p "L2_ANSWER=Type NEWWORLD to go on (anything else cancels): "
if not "%L2_ANSWER%"=="NEWWORLD" (
  echo Cancelled - nothing was changed.
  goto end
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp035_world_reset.ps1" -Reset
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\35_world_reset.log ====
  goto end
)
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp032_local_db.ps1" -NewWorld
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\32_local_db.log ====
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
