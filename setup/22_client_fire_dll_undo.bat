@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist logs mkdir logs
echo Step 22 undo: the original Fire.dll (with the nosleep.dll import) again. Close the game first.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp022_client_fire_dll.ps1" -Undo
echo.
echo ==== FINISHED. Tell Claude "gotovo". ====
pause
