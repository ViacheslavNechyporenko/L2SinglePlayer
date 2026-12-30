@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 38: the characters in the database and their administrator rights, without questions.
echo   38_admin_rights.bat              - the list, it goes to setup\logs\38_admin_rights.json
echo   38_admin_rights.bat -Give Name   - make the character an administrator
echo   38_admin_rights.bat -Take Name   - take the rights back
echo The character must be out of the game.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp038_admin_rights.ps1" %*
if errorlevel 1 (
  echo.
  echo ==== FAILED - the reason is at the end of setup\logs\38_admin_rights.log ====
) else (
  echo.
  echo ==== FINISHED. Tell Claude "gotovo". ====
)
pause
